package com.kamitsubakicity.core.erosion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import com.kamitsubakicity.core.KamitsubakiCore;
import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.command.BlockCommand;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import java.nio.file.Files;
import java.sql.SQLException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ErosionTickerTest {
  private final DatabaseManager database = new DatabaseManager("jdbc:sqlite::memory:");
  private final BlockDao dao = new BlockDao(database);
  private final YamlConfiguration blocks = new YamlConfiguration();
  private ServerMock server;
  private KamitsubakiCore plugin;

  @BeforeEach
  void start() throws Exception {
    server = MockBukkit.mock();
    plugin = MockBukkit.load(KamitsubakiCore.class);
    database.open();
    new MigrationManager(database).migrate();
    blocks.loadFromString(
        """
        blocks:
          zero: {display-name: 零番街, world: city, region: z, base-rate: 2}
          east: {display-name: 东街, world: city, region: e, base-rate: 0.25}
          west: {display-name: 西街, world: city, region: w, base-rate: 0}
        """);
  }

  @AfterEach
  void stop() {
    database.close();
    MockBukkit.unmock();
  }

  private BlockRegistry load() throws SQLException {
    return BlockRegistry.load(blocks, database, (world, id) -> true, message -> {});
  }

  @Test
  void samplesPlayersOnScheduleAndCommitsBeforePublishing() throws Exception {
    Files.writeString(
        plugin.getDataFolder().toPath().resolve("config.yml"),
        """
        erosion:
          interval-minutes: 1
          online-factors: {'0': 0.25, '2': 1.5}
        """);
    dao.insert(new BlockData("west", 3, 11, 999, 123));
    var initial = load();
    // 模拟缓存建立后发生的其他写入，定时增长不得覆盖它们。
    dao.update(new BlockData("zero", 10, 5_000_000_000L, 456));
    var ticker = new ErosionTicker(plugin, database, initial);
    var command = new BlockCommand(ticker.manager(), Runnable::run, server.getLogger());
    long start = System.currentTimeMillis();
    try (ticker;
        var busy = database.getConnection()) {
      // 占住唯一连接。主线程应能继续调度，且写入前看不到任何新值。
      server.getScheduler().performTicks(1200);
      server.addPlayer();
      server.getScheduler().performTicks(1200);
      server.addPlayer();
      server.getScheduler().performTicks(1200);
      assertSame(initial, ticker.snapshot());
    }
    // 0 人和 1 人都按 0.25，2 人按 1.5。关闭定时器会排空队列。
    var committed = ticker.snapshot();
    var zero = committed.blocks().getFirst().data();
    assertEquals(14, zero.erosion());
    assertEquals(5_000_000_000L, zero.revivalFund());
    assertTrue(zero.lastGrowthAt() >= start);
    assertEquals(zero.lastGrowthAt(), zero.updatedAt());
    assertEquals(0.5, committed.blocks().get(1).data().erosion());
    assertEquals(initial.blocks().getLast(), committed.blocks().getLast());
    assertEquals(0, initial.blocks().getFirst().data().erosion());
    server.getScheduler().performTicks(1200);
    assertEquals(committed, load());
    var sender = server.getConsoleSender();
    command.execute(sender, new String[] {"block", "info", "zero"});
    assertTrue(
        sender.nextMessage().matches("零番街 \\[zero\\] 侵蚀度：14.0，最近一次增长：\\d{4}-\\d{2}-\\d{2} .*"));
    command.execute(sender, new String[] {"block", "list"});
    assertEquals("零番街 [zero] 侵蚀度：14.0", sender.nextMessage());
  }

  @Test
  void firstDefaultTickRunsAtFiveMinutesEvenWithNobodyOnline() throws Exception {
    var initial = load();
    try (var ticker = new ErosionTicker(plugin, database, initial)) {
      server.getScheduler().performTicks(5999);
    }
    assertEquals(initial, load());
    try (var ticker = new ErosionTicker(plugin, database, initial)) {
      server.getScheduler().performTicks(6000);
    }
    assertEquals(1, dao.query("zero").orElseThrow().erosion());
    assertEquals(0.125, dao.query("east").orElseThrow().erosion());
    assertEquals(0, dao.query("west").orElseThrow().lastGrowthAt());
  }

  @Test
  void incrementsTooSmallToChangeTheStoredValueDoNotAdvanceTime() throws Exception {
    var existing = new BlockData("zero", 42, 11, 999, 123);
    dao.insert(existing);
    blocks.set("blocks.zero.base-rate", 1e-20);
    var ticker = new ErosionTicker(plugin, database, load());
    try (ticker) {
      server.getScheduler().performTicks(6000);
    }
    assertEquals(existing, ticker.snapshot().blocks().getFirst().data());
    assertEquals(existing, dao.query("zero").orElseThrow());
    assertEquals(0.125, dao.query("east").orElseThrow().erosion());
  }

  @Test
  void failedSecondWriteRollsBackFirstAndLeavesSnapshotUntouched() throws Exception {
    var initial = load();
    dao.delete("east");
    var ticker = new ErosionTicker(plugin, database, initial);
    try (ticker) {
      server.getScheduler().performTicks(6000);
    }
    assertSame(initial, ticker.snapshot());
    assertEquals(initial.blocks().getFirst().data(), dao.query("zero").orElseThrow());
    assertTrue(dao.query("east").isEmpty());
  }

  @Test
  void reductionsAndGrowthShareOneQueueAndKeepLastGrowthTime() throws Exception {
    var ticker = new ErosionTicker(plugin, database, load());
    try (ticker) {
      server.getScheduler().performTicks(6000);
      var reduction =
          ticker
              .manager()
              .reduceErosion("zero", 0.25, "净化")
              .get(5, java.util.concurrent.TimeUnit.SECONDS);
      assertEquals(1, reduction.before());
      assertEquals(0.75, reduction.after().erosion());
      assertTrue(reduction.after().lastGrowthAt() > 0);
      assertEquals(reduction.after(), ticker.snapshot().blocks().getFirst().data());
      server.getScheduler().performTicks(6000);
      var next =
          ticker
              .manager()
              .reduceErosion("zero", 0.5, "副本")
              .get(5, java.util.concurrent.TimeUnit.SECONDS);
      assertEquals(1.75, next.before());
      assertEquals(1.25, next.after().erosion());
      assertEquals(next.after(), dao.query("zero").orElseThrow());
      assertEquals(ticker.snapshot(), load());
    }
  }

  @Test
  void invalidIntervalDisablesGrowthButPreservesQueries() throws Exception {
    Files.writeString(
        plugin.getDataFolder().toPath().resolve("config.yml"),
        "erosion: {interval-minutes: 0, online-factors: {'0': 0.5}}");
    var initial = load();
    try (var ticker = new ErosionTicker(plugin, database, initial)) {
      server.getScheduler().performTicks(6000);
      assertSame(initial, ticker.snapshot());
    }
    assertEquals(initial, load());
  }
}
