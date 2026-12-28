package com.kamitsubakicity.core.erosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.BlockRegistry.Block;
import com.kamitsubakicity.core.erosion.api.ErosionManager;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ErosionManagerTest {
  private final DatabaseManager database = new DatabaseManager("jdbc:sqlite::memory:");
  private final BlockDao dao = new BlockDao(database);
  private final BlockData zero = new BlockData("zero", 4.5, 5_000_000_000L, 123);
  private final BlockData east = new BlockData("east", 32, 99, 42);
  private ErosionManager manager;

  @BeforeEach
  void open() throws Exception {
    database.open();
    new MigrationManager(database).migrate();
    dao.insert(zero);
    dao.insert(east);
    var blocks =
        List.of(new Block("零番街", "world", "z", 1, zero), new Block("东街", "world", "e", 1, east));
    manager =
        ErosionManager.create(database, new BlockRegistry(blocks), Logger.getAnonymousLogger());
  }

  @AfterEach
  void close() {
    manager.close();
    database.close();
  }

  @Test
  void clampsToZeroPersistsReasonAndDoesNotLogANoOp() throws Exception {
    var initial = manager.snapshot();
    String reason = "净化任务 'A' 完成";
    var change = await(manager.reduceErosion("zero", 10, reason));
    assertEquals(4.5, change.before());
    assertEquals(4.5, change.actualAmount());
    assertEquals(0, change.after().erosion());
    assertEquals(zero.revivalFund(), change.after().revivalFund());
    assertEquals(zero, initial.blocks().getFirst().data());
    assertEquals(change.after(), manager.snapshot().blocks().getFirst().data());
    assertEquals(east, manager.snapshot().blocks().getLast().data());
    assertEquals(0, await(manager.reduceErosion("zero", 1, "已清零")).actualAmount());
    assertEquals(change.after(), dao.query("zero").orElseThrow());
    try (var connection = database.getConnection();
        var statement = connection.createStatement();
        var rows = statement.executeQuery("SELECT * FROM event_log")) {
      assertTrue(rows.next());
      assertEquals("zero", rows.getString("block_id"));
      assertEquals("erosion_reduced", rows.getString("type"));
      assertEquals("侵蚀度：4.5 → 0.0，原因：" + reason, rows.getString("result"));
      assertEquals(change.after().updatedAt(), rows.getLong("created_at"));
      assertFalse(rows.next());
    }
  }

  @Test
  void usesLatestPersistedValueAndDrainsQueuedWritesOnShutdown() throws Exception {
    var updated = new BlockData("zero", 12.75, 777, 555);
    dao.update(updated);
    CompletableFuture<ErosionManager.Reduction> first;
    CompletableFuture<ErosionManager.Reduction> second;
    try (var busy = database.getConnection()) {
      first = manager.reduceErosion("zero", 2.5, "净化");
      second = manager.reduceErosion("zero", 0.25, "限时副本");
      assertFalse(first.isDone());
      assertEquals(zero, manager.snapshot().blocks().getFirst().data());
    }
    manager.close();
    assertEquals(12.75, await(first).before());
    assertEquals(10.25, await(second).before());
    var data = dao.query("zero").orElseThrow();
    assertEquals(10, data.erosion());
    assertEquals(777, data.revivalFund());
    assertEquals(data, manager.snapshot().blocks().getFirst().data());
    assertEquals(2, countLogs());
    assertFailure(IllegalStateException.class, manager.reduceErosion("zero", 1, "已停服"));
  }

  @Test
  void rejectsInvalidInputAndUnloadedBlocksWithoutWriting() throws Exception {
    dao.insert(new BlockData("missing", 5, 0, 123));
    for (var invalid :
        new double[] {0, -0.5, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
      assertFailure(IllegalArgumentException.class, manager.reduceErosion("zero", invalid, "净化"));
    }
    assertFailure(IllegalArgumentException.class, manager.reduceErosion("missing", 1, "净化"));
    assertFailure(IllegalArgumentException.class, manager.reduceErosion(null, 1, "净化"));
    assertFailure(IllegalArgumentException.class, manager.reduceErosion("zero", 1, "  "));
    assertFailure(IllegalArgumentException.class, manager.reduceErosion("zero", 1, null));
    assertEquals(zero, dao.query("zero").orElseThrow());
    assertEquals(5, dao.query("missing").orElseThrow().erosion());
    assertEquals(0, countLogs());
  }

  @Test
  void logFailureRollsBackReductionAndKeepsQueueUsable() throws Exception {
    var initial = manager.snapshot();
    execute(
        "CREATE TRIGGER fail_log BEFORE INSERT ON event_log BEGIN SELECT RAISE(ABORT, 'test'); END");
    assertFailure(SQLException.class, manager.reduceErosion("zero", 2, "失败"));
    assertSame(initial, manager.snapshot());
    assertEquals(zero, dao.query("zero").orElseThrow());
    assertEquals(0, countLogs());
    execute("DROP TRIGGER fail_log");
    assertEquals(2.5, await(manager.reduceErosion("zero", 2, "重试")).after().erosion());
    assertEquals(1, countLogs());
  }

  @Test
  void cancellingTheCallersWaitDoesNotLoseAnAcceptedReduction() throws Exception {
    try (var busy = database.getConnection()) {
      var pending = manager.reduceErosion("zero", 0.5, "净化");
      assertTrue(pending.cancel(false));
    }
    var following = await(manager.reduceErosion("zero", 2, "副本"));
    assertEquals(4, following.before());
    assertEquals(2, following.after().erosion());
    assertEquals(2, countLogs());
  }

  @Test
  void unrepresentablySmallAmountPreservesTheTimestampAndDoesNotLog() throws Exception {
    var result = await(manager.reduceErosion("zero", Double.MIN_VALUE, "极小值"));
    assertEquals(0, result.actualAmount());
    assertEquals(zero, dao.query("zero").orElseThrow());
    assertEquals(0, countLogs());
  }

  @Test
  void deletedRowIsNotRecreatedOrLogged() throws Exception {
    dao.delete("zero");
    assertFailure(SQLException.class, manager.reduceErosion("zero", 1, "净化"));
    assertTrue(dao.query("zero").isEmpty());
    assertEquals(0, countLogs());
  }

  private int countLogs() throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.createStatement();
        var rows = statement.executeQuery("SELECT COUNT(*) FROM event_log")) {
      assertTrue(rows.next());
      return rows.getInt(1);
    }
  }

  private void execute(String sql) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private static <T> T await(CompletableFuture<T> future) throws Exception {
    return future.get(5, TimeUnit.SECONDS);
  }

  private static void assertFailure(
      Class<? extends Throwable> expected, CompletableFuture<?> future) {
    assertInstanceOf(
        expected, assertThrows(ExecutionException.class, () -> await(future)).getCause());
  }
}
