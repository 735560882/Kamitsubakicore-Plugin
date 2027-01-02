package com.kamitsubakicity.core.erosion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import com.kamitsubakicity.core.KamitsubakiCore;
import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.ThresholdState;
import com.kamitsubakicity.core.erosion.api.ThresholdState.Phase;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import com.kamitsubakicity.core.erosion.storage.ThresholdDao;
import com.kamitsubakicity.core.event.api.EmergencyEventTriggeredEvent;
import com.kamitsubakicity.core.event.command.EventCommand;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(15)
class ThresholdTickerTest {
  private static final long NOW = 1_800_000_000_000L;
  private final Clock clock = Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC);
  private final DatabaseManager database = new DatabaseManager("jdbc:sqlite::memory:");
  private final ExecutorService queue = Executors.newSingleThreadExecutor();
  private final BlockData data = new BlockData("zero", 80, 0, 100);
  private final BlockRegistry registry =
      new BlockRegistry(List.of(new BlockRegistry.Block("零番街", "world", "zero", 0, data)));
  private final ThresholdState due = new ThresholdState("zero", NOW - 600_000, NOW, Phase.PENDING);
  private ServerMock server;
  private KamitsubakiCore plugin;

  @BeforeEach
  void start() throws Exception {
    server = MockBukkit.mock();
    plugin = MockBukkit.load(KamitsubakiCore.class);
    database.open();
    new MigrationManager(database).migrate();
    new BlockDao(database).insert(data);
    try (var c = database.getConnection()) {
      ThresholdDao.save(c, due);
    }
  }

  @AfterEach
  void stop() {
    queue.close();
    database.close();
    MockBukkit.unmock();
  }

  private void flush() throws Exception {
    queue.submit(() -> {}).get(5, TimeUnit.SECONDS);
  }

  @Test
  void registersPublicStatusAndRequiresNoWorldGuardForEmptyList() {
    assertEquals(3, plugin.getConfig().getInt("emergency.min-online-players"));
    var player = server.addPlayer();
    player.setOp(false);
    server.execute("kamitsubaki", player, "event", "status").assertResponse("暂无待触发事件");
    server.executeConsole("kamitsubaki", "event", "STATUS").assertResponse("暂无待触发事件");
    server
        .executeConsole("kamitsubaki", "event", "start")
        .assertResponse("用法：/kamitsubaki event status");
    server.executeConsole("kamitsubaki", "event").assertResponse("用法：/kamitsubaki event status");
  }

  @Test
  void publishesDegradedStatusThenFiresExactlyOnceOnMainThread() throws Exception {
    plugin.getConfig().set("emergency.min-online-players", 2);
    server.addPlayer();
    var events = server.getPluginManager();
    try (var ticker = new ThresholdTicker(plugin, database, registry, clock, queue)) {
      assertEquals(2, ticker.minimum());
      var command = new EventCommand(ticker::pending, ticker.minimum());
      var sender = server.getConsoleSender();
      String[] status = {"event", "status"};
      command.execute(sender, status);
      assertEquals("待触发事件：1，最低在线人数：2", sender.nextMessage());
      assertTrue(sender.nextMessage().contains("街区 [zero] 待触发"));
      try (var busy = database.getConnection()) {
        // 阻塞唯一连接，主线程只能读到最近一次已提交的状态。
        server.getScheduler().performTicks(61);
        assertEquals(List.of(due), ticker.pending());
      }
      flush();
      assertEquals(List.of(due.withPhase(Phase.DEGRADED)), ticker.pending());
      command.execute(sender, status);
      assertEquals("待触发事件：1，最低在线人数：2", sender.nextMessage());
      assertTrue(sender.nextMessage().contains("街区 [zero] 降级检查"));
      server.addPlayer();
      server.getScheduler().performTicks(20);
      flush();
      events.assertEventNotFired(EmergencyEventTriggeredEvent.class);
      assertTrue(ticker.pending().isEmpty());
      server.getScheduler().performTicks(20);
      flush();
      events.assertEventFired(
          EmergencyEventTriggeredEvent.class,
          e ->
              !e.isAsynchronous()
                  && e.getBlockId().equals("zero")
                  && e.getPendingAt() == due.pendingAt());
      events.clearEvents();
      server.getScheduler().performTicks(40);
      flush();
      events.assertEventNotFired(EmergencyEventTriggeredEvent.class);
    }
    try (var c = database.getConnection()) {
      assertEquals(
          Phase.TRIGGERED, ThresholdDao.read(c, Set.of("zero"), 80).getFirst().state().phase());
    }
  }

  @Test
  void restoresCommittedDecisionAfterShutdownBetweenCommitAndDispatch() throws Exception {
    plugin.getConfig().set("emergency.min-online-players", 1);
    server.addPlayer();
    try (var ticker = new ThresholdTicker(plugin, database, registry, clock, queue)) {
      server.getScheduler().performOneTick();
    }
    var events = server.getPluginManager();
    events.assertEventNotFired(EmergencyEventTriggeredEvent.class);
    try (var nextQueue = Executors.newSingleThreadExecutor();
        var restarted = new ThresholdTicker(plugin, database, registry, clock, nextQueue)) {
      server.getScheduler().performOneTick();
      nextQueue.submit(() -> {}).get(5, TimeUnit.SECONDS);
      server.getScheduler().performTicks(20);
      events.assertEventFired(EmergencyEventTriggeredEvent.class);
    }
  }

  @Test
  void invalidMinimumFallsBackToThreeAndDoesNotDisableMonitoring() throws SQLException {
    plugin.getConfig().set("emergency.min-online-players", 0);
    var ticker = new ThresholdTicker(plugin, database, registry, clock, queue);
    try (ticker) {
      assertEquals(3, ticker.minimum());
      server.getScheduler().performOneTick();
    }
    assertEquals(List.of(due.withPhase(Phase.DEGRADED)), ticker.pending());
  }
}
