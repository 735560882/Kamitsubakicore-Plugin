package com.kamitsubakicity.core.erosion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.ThresholdState.Phase;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import com.kamitsubakicity.core.event.api.Entry;
import com.kamitsubakicity.core.event.storage.EventLogDao;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ErosionThresholdMonitorTest {
  private static final long NOW = 1_800_000_000_000L;
  private final BlockData zero = new BlockData("zero", 80, 5_000_000_000L, 111, 100);
  private final BlockRegistry registry =
      new BlockRegistry(List.of(new BlockRegistry.Block("零番街", "world", "zero", 0, zero)));
  private final DatabaseManager db = new DatabaseManager("jdbc:sqlite::memory:");
  private final BlockDao blocks = new BlockDao(db);
  private final EventLogDao logs = new EventLogDao(db);

  @BeforeEach
  void start() throws SQLException {
    db.open();
    new MigrationManager(db).migrate();
    blocks.insert(zero);
  }

  @AfterEach
  void stop() {
    db.close();
  }

  private ErosionThresholdMonitor monitor(DatabaseManager db) throws SQLException {
    return new ErosionThresholdMonitor(
        db, registry, 3, new Random(12), Logger.getAnonymousLogger());
  }

  @Test
  void detectsManualChangesAndReArmsAfterDeliveryWithoutTouchingBlockData() throws SQLException {
    blocks.insert(new BlockData("not-loaded", 100, 0, NOW));
    var low = new BlockData("zero", 79, 10, NOW);
    blocks.update(low);
    var monitor = monitor(db);
    monitor.check(NOW, 9, Set.of());
    assertTrue(monitor.pending().isEmpty());
    blocks.update(zero);
    monitor.check(NOW + 1, 9, Set.of());
    var pending = monitor.pending().getFirst();
    assertEquals("zero", pending.blockId());
    assertEquals(NOW + 1, pending.pendingAt());
    assertEquals(1, monitor.pending().size());
    assertEquals("emergency_pending", logs.query(1).orElseThrow().type());
    assertTrue(monitor.check(pending.checkAt() - 1, 10, Set.of()).isEmpty());
    var ready = monitor.check(pending.checkAt(), 3, Set.of());
    assertEquals(List.of(pending.withPhase(Phase.READY)), ready);
    assertEquals("emergency_triggered", logs.query(2).orElseThrow().type());
    assertTrue(monitor.pending().isEmpty());
    assertEquals(zero, blocks.query("zero").orElseThrow());
    assertTrue(monitor.check(pending.checkAt() + 1, 10, Set.copyOf(ready)).isEmpty());
    var restarted = monitor(db);
    assertTrue(restarted.check(pending.expiresAt(), 10, Set.of()).isEmpty());
    assertTrue(restarted.pending().isEmpty());
    assertTrue(logs.query(3).isEmpty());
    blocks.update(low);
    restarted.check(pending.expiresAt() + 1, 0, Set.of());
    blocks.update(zero);
    restarted.check(pending.expiresAt() + 2, 0, Set.of());
    assertEquals(pending.expiresAt() + 2, restarted.pending().getFirst().pendingAt());
    assertEquals("emergency_pending", logs.query(3).orElseThrow().type());
  }

  @Test
  void persistsOriginalDeadlineAcrossRestartsAndCancelsOnlyOnce() throws SQLException {
    var first = monitor(db);
    first.check(NOW, 1, Set.of());
    var pending = first.pending().getFirst();
    var restarted = monitor(db);
    assertEquals(first.pending(), restarted.pending());
    restarted.check(pending.checkAt(), 2, Set.of());
    assertEquals(List.of(pending.withPhase(Phase.DEGRADED)), restarted.pending());
    restarted.check(pending.checkAt() + 1, 1, Set.of());
    assertEquals("emergency_degraded", logs.query(2).orElseThrow().type());
    var afterDowntime = monitor(db);
    assertEquals(restarted.pending(), afterDowntime.pending());
    assertTrue(afterDowntime.check(pending.expiresAt(), 10, Set.of()).isEmpty());
    assertTrue(afterDowntime.pending().isEmpty());
    Entry cancelled = logs.query(3).orElseThrow();
    assertEquals("zero", cancelled.blockId());
    assertEquals("emergency_cancelled", cancelled.type());
    assertEquals(pending.expiresAt(), cancelled.createdAt());
    assertTrue(cancelled.result().contains("24 小时"));
    monitor(db).check(pending.expiresAt() + 100, 20, Set.of());
    assertTrue(logs.query(4).isEmpty());
  }

  @Test
  void rollsBackTheWholeBatchAndDoesNotPublishWhenAuditFails() throws SQLException {
    var east = new BlockData("east", 81, 0, 0);
    blocks.insert(east);
    var both =
        new BlockRegistry(
            List.of(
                registry.blocks().getFirst(),
                new BlockRegistry.Block("东街", "world", "e", 1, east)));
    var monitor =
        new ErosionThresholdMonitor(db, both, 3, new Random(7), Logger.getAnonymousLogger());
    monitor.check(NOW, 0, Set.of());
    var pending = monitor.pending();
    assertEquals(2, pending.size());
    assertNotEquals(pending.getFirst().checkAt(), pending.getLast().checkAt());
    long due = Math.max(pending.getFirst().checkAt(), pending.getLast().checkAt());
    try (var c = db.getConnection();
        var s = c.createStatement()) {
      s.executeUpdate(
          """
          CREATE TRIGGER fail_log BEFORE INSERT ON event_log WHEN NEW.block_id = 'zero'
          BEGIN SELECT RAISE(ABORT, 'log unavailable'); END
          """);
    }
    assertThrows(SQLException.class, () -> monitor.check(due, 5, Set.of()));
    assertEquals(pending, monitor.pending());
    assertTrue(logs.query(3).isEmpty());
    try (var c = db.getConnection();
        var s = c.createStatement()) {
      s.executeUpdate("DROP TRIGGER fail_log");
    }
    assertEquals(2, monitor.check(due + 1, 5, Set.of()).size());
    assertEquals("emergency_triggered", logs.query(3).orElseThrow().type());
    assertEquals("emergency_triggered", logs.query(4).orElseThrow().type());
  }

  @Test
  void reopensFileWithUndeliveredDecisionAndAcknowledgesWithoutDuplicatingLog(@TempDir Path dir)
      throws SQLException {
    String url = "jdbc:sqlite:" + dir.resolve("events.db");
    try (var original = new DatabaseManager(url)) {
      original.open();
      new MigrationManager(original).migrate();
      new BlockDao(original).insert(zero);
      var monitor = monitor(original);
      monitor.check(NOW, 0, Set.of());
      var state = monitor.pending().getFirst();
      monitor.check(state.checkAt(), 2, Set.of());
      assertEquals(1, monitor.check(state.checkAt() + 1, 3, Set.of()).size());
    }
    try (var reopened = new DatabaseManager(url)) {
      reopened.open();
      var monitor = monitor(reopened);
      var ready = monitor.check(NOW + 3_600_000L, 0, Set.of());
      assertEquals(1, ready.size());
      assertEquals(NOW, ready.getFirst().pendingAt());
      assertTrue(monitor.check(NOW + 3_600_001L, 5, Set.copyOf(ready)).isEmpty());
      assertTrue(monitor(reopened).check(NOW + 3_600_002L, 5, Set.of()).isEmpty());
      var persisted = new EventLogDao(reopened);
      assertEquals("emergency_triggered", persisted.query(3).orElseThrow().type());
      assertTrue(persisted.query(4).isEmpty());
    }
  }
}
