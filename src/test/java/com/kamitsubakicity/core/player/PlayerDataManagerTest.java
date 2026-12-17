package com.kamitsubakicity.core.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.player.api.PlayerData;
import com.kamitsubakicity.core.player.api.PlayerDataManager;
import com.kamitsubakicity.core.player.storage.PlayerDao;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(15)
class PlayerDataManagerTest {
  private final DatabaseManager database = new DatabaseManager("jdbc:sqlite::memory:");
  private final PlayerDao dao = new PlayerDao(database);
  private final UUID uuid = UUID.randomUUID();
  private PlayerDataManager players;

  @BeforeEach
  void start() throws SQLException {
    database.open();
    new MigrationManager(database).migrate();
    players = PlayerDataManager.create(database, Logger.getAnonymousLogger());
  }

  @AfterEach
  void stop() {
    players.close();
    database.close();
  }

  @Test
  void createsDefaultsOnlyOnceAndPublishesThemAfterSuccessfulInsert() throws Exception {
    CompletableFuture<Void> first;
    CompletableFuture<Void> duplicate;
    // 占用唯一的连接，使加载确定停在查询之前，不依赖延时。
    try (var held = database.getConnection()) {
      first = players.loadPlayerData(uuid);
      duplicate = players.loadPlayerData(uuid);
      assertFalse(first.isDone());
      assertFalse(duplicate.isDone());
      assertFalse(players.isLoaded(uuid));
      assertTrue(players.getPlayerData(uuid).isEmpty());
      assertTrue(players.savePlayerData(uuid).isCompletedExceptionally());
      assertTrue(players.updatePlayerData(uuid, p -> p).isCompletedExceptionally());
    }
    await(first);
    await(duplicate);
    var row = dao.query(uuid).orElseThrow();
    assertNotNull(row.lastLogin());
    assertEquals(new PlayerData(uuid, "unset", 100, 0, row.lastLogin()), row);
    assertEquals(row, players.getPlayerData(uuid).orElseThrow());
    assertTrue(players.isLoaded(uuid));
  }

  @Test
  void existingPlayerSurvivesQuitWhileLoadingAndImmediateReconnect() throws Exception {
    dao.insert(new PlayerData(uuid, "A", 42, 5_000_000_000L, null));
    CompletableFuture<Void> reconnect;
    try (var held = database.getConnection()) {
      players.loadPlayerData(uuid);
      players.unloadPlayerData(uuid);
      reconnect = players.loadPlayerData(uuid);
      assertFalse(players.isLoaded(uuid));
      assertFalse(reconnect.isDone());
    }
    await(reconnect);
    var data = players.getPlayerData(uuid).orElseThrow();
    assertNotNull(data.lastLogin());
    assertEquals(new PlayerData(uuid, "A", 42, 5_000_000_000L, data.lastLogin()), data);
    await(players.unloadPlayerData(uuid));
    assertFalse(players.isLoaded(uuid));
    assertEquals(data, dao.query(uuid).orElseThrow());
  }

  @Test
  void updatesAndSavesUseLatestSnapshotAndShutdownDrainsQueue() throws Exception {
    await(players.loadPlayerData(uuid));
    var first = players.updatePlayerData(uuid, this::increment);
    var save = players.savePlayerData(uuid);
    var second = players.updatePlayerData(uuid, this::increment);
    players.close();
    assertEquals(0, await(first).fgBalance());
    await(save);
    assertEquals(1, await(second).fgBalance());
    assertEquals(2, dao.query(uuid).orElseThrow().fgBalance());
    assertFalse(players.isLoaded(uuid));
    assertTrue(players.loadPlayerData(uuid).isCompletedExceptionally());
  }

  @Test
  void failedFirstInsertLeavesNoFakePlayerAndCanBeRetried() throws Exception {
    sql("CREATE TRIGGER blocked BEFORE INSERT ON players BEGIN SELECT RAISE(ABORT,'error'); END");
    assertThrows(ExecutionException.class, () -> await(players.loadPlayerData(uuid)));
    assertTrue(players.getPlayerData(uuid).isEmpty());
    assertTrue(dao.query(uuid).isEmpty());
    sql("DROP TRIGGER blocked");
    await(players.loadPlayerData(uuid));
    assertTrue(players.isLoaded(uuid));
  }

  @Test
  void failedUpdateKeepsOriginalSnapshotAndFailedQuitCanBeRetried() throws Exception {
    await(players.loadPlayerData(uuid));
    var original = players.getPlayerData(uuid).orElseThrow();
    sql("CREATE TRIGGER blocked BEFORE UPDATE ON players BEGIN SELECT RAISE(ABORT,'error'); END");
    assertThrows(
        ExecutionException.class, () -> await(players.updatePlayerData(uuid, this::increment)));
    assertEquals(original, players.getPlayerData(uuid).orElseThrow());
    assertEquals(original, dao.query(uuid).orElseThrow());
    assertThrows(ExecutionException.class, () -> await(players.unloadPlayerData(uuid)));
    assertFalse(players.isLoaded(uuid));
    sql("DROP TRIGGER blocked");
    // 修改库中记录，验证重连时取的是保存失败后保留的快照，而不是重新查询的值。
    sql("UPDATE players SET fg_balance = 123");
    await(players.loadPlayerData(uuid));
    assertEquals(original.fgBalance(), players.getPlayerData(uuid).orElseThrow().fgBalance());
    await(players.unloadPlayerData(uuid));
    assertEquals(original.fgBalance(), dao.query(uuid).orElseThrow().fgBalance());
  }

  @Test
  void rejectsChangingPlayerIdentityAndMissingRows() throws Exception {
    await(players.loadPlayerData(uuid));
    var original = players.getPlayerData(uuid).orElseThrow();
    assertThrows(
        ExecutionException.class,
        () ->
            await(
                players.updatePlayerData(
                    uuid, p -> new PlayerData(UUID.randomUUID(), "A", 1, 0, null))));
    assertEquals(original, players.getPlayerData(uuid).orElseThrow());
    dao.delete(uuid);
    assertThrows(
        ExecutionException.class, () -> await(players.updatePlayerData(uuid, this::increment)));
    assertEquals(original, players.getPlayerData(uuid).orElseThrow());
    dao.insert(original);
  }

  private PlayerData increment(PlayerData data) {
    return new PlayerData(
        data.uuid(), data.covenant(), data.existence(), data.fgBalance() + 1, data.lastLogin());
  }

  private void sql(String sql) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private static <T> T await(CompletableFuture<T> future) throws Exception {
    return future.get(5, TimeUnit.SECONDS);
  }
}
