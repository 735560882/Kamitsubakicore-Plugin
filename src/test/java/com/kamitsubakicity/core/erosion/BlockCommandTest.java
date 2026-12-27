package com.kamitsubakicity.core.erosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.seeseemelk.mockbukkit.MockBukkit;
import com.kamitsubakicity.core.KamitsubakiCore;
import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.BlockRegistry.Block;
import com.kamitsubakicity.core.erosion.api.ErosionManager;
import com.kamitsubakicity.core.erosion.command.BlockCommand;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BlockCommandTest {
  @AfterEach
  void stopServer() {
    MockBukkit.unmock();
  }

  @Test
  void savesDefaultConfigAndRegistersPublicListWithoutWorldGuard() throws Exception {
    var server = MockBukkit.mock();
    var plugin = MockBukkit.load(KamitsubakiCore.class);
    assertTrue(plugin.isEnabled());
    var config = new YamlConfiguration();
    config.load(new File(plugin.getDataFolder(), "blocks.yml"));
    assertEquals("零番街", config.getString("blocks.zero.display-name"));
    assertEquals("zero", config.getString("blocks.zero.region"));
    var registry = server.getServicesManager().load(BlockRegistry.Provider.class);
    assertTrue(registry.snapshot().blocks().isEmpty());
    config.load(new File(plugin.getDataFolder(), "config.yml"));
    assertEquals(5, config.getInt("erosion.interval-minutes"));
    assertEquals(0.5, config.getDouble("erosion.online-factors.0"));
    var erosion = server.getServicesManager().load(ErosionManager.class);
    assertNotNull(erosion);
    assertTrue(erosion.snapshot().blocks().isEmpty());
    var player = server.addPlayer();
    player.setOp(false);
    server.execute("kamitsubaki", player, "block", "list").assertResponse("暂无已加载的街区");
    server
        .executeConsole("kamitsubaki", "block")
        .assertResponse("用法：/kamitsubaki block list | info <街区ID> | reduce <街区ID> <数值>");
    server.execute("kamitsubaki", player, "block", "info", "zero").assertResponse("未找到街区：zero");
    server.execute("kamitsubaki", player, "db", "status").assertResponse("你没有权限执行此命令");
  }

  @Test
  void restrictsReduceAndRejectsNonPositiveOrNonFiniteAmounts() {
    var server = MockBukkit.mock();
    MockBukkit.load(KamitsubakiCore.class);
    var player = server.addPlayer();
    player.setOp(false);
    server
        .execute("kamitsubaki", player, "block", "reduce", "zero", "1")
        .assertResponse("你没有权限执行此命令");
    player.setOp(true);
    for (var invalid : new String[] {"bad", "-1", "0", "NaN", "Infinity", "1e309"}) {
      server
          .execute("kamitsubaki", player, "block", "reduce", "zero", invalid)
          .assertResponse("降幅必须为有限正数");
    }
    server
        .executeConsole("kamitsubaki", "block", "reduce")
        .assertResponse("用法：/kamitsubaki block reduce <街区ID> <数值>");
    server.execute("kamitsubaki", player, "block", "reduce", "zero", "1").assertSucceeded();
    server.getScheduler().performOneTick();
    assertEquals("未找到街区：zero", player.nextMessage());
  }

  @Test
  void auditsPlayerAndConsoleAndListsCommittedValue() throws Exception {
    var server = MockBukkit.mock();
    var player = server.addPlayer();
    player.setOp(true);
    var logger = Logger.getAnonymousLogger();
    var log = new ByteArrayOutputStream();
    var handler = new StreamHandler(log, new SimpleFormatter());
    handler.setEncoding(StandardCharsets.UTF_8.name());
    logger.addHandler(handler);
    var data = new BlockData("zero", 4.5, 100, 123);
    var initial = new BlockRegistry(List.of(new Block("零番街", "world", "z", 1, data)));
    try (var database = new DatabaseManager("jdbc:sqlite::memory:");
        var manager = ErosionManager.create(database, initial, logger)) {
      database.open();
      new MigrationManager(database).migrate();
      new BlockDao(database).insert(data);
      var replies = new LinkedBlockingQueue<Runnable>();
      var command = new BlockCommand(manager, replies::add, logger);
      command.execute(player, new String[] {"block", "reduce", "zero", "1.25"});
      deliver(replies);
      assertEquals("街区 [zero] 侵蚀度：4.5 → 3.25", player.nextMessage());
      var console = server.getConsoleSender();
      command.execute(console, new String[] {"block", "reduce", "zero", "5"});
      deliver(replies);
      assertEquals("街区 [zero] 侵蚀度：3.25 → 0.0", console.nextMessage());
      command.execute(player, new String[] {"block", "list"});
      assertEquals("零番街 [zero] 侵蚀度：0.0", player.nextMessage());
      handler.flush();
      var output = log.toString(StandardCharsets.UTF_8);
      assertTrue(output.contains(player.getUniqueId().toString()));
      assertTrue(output.contains("街区 [zero] 侵蚀度：3.25 → 0.0"));
      try (var connection = database.getConnection();
          var statement = connection.createStatement();
          var rows = statement.executeQuery("SELECT result FROM event_log ORDER BY id")) {
        assertTrue(rows.next());
        assertTrue(rows.getString(1).contains(player.getName() + "/" + player.getUniqueId()));
        assertTrue(rows.next());
        assertTrue(rows.getString(1).contains("[" + console.getName() + "]"));
      }
    } finally {
      handler.close();
    }
  }

  private static void deliver(LinkedBlockingQueue<Runnable> replies) throws InterruptedException {
    var reply = replies.poll(5, TimeUnit.SECONDS);
    assertNotNull(reply, "异步指令未在 5 秒内返回");
    reply.run();
  }

  @Test
  void listsEachLoadedBlockWithItsActualErosion() {
    var server = MockBukkit.mock();
    var sender = server.getConsoleSender();
    var blocks =
        List.of(
            new Block("零番街", "world", "zero", 1, new BlockData("zero", 42.5, 0, 123)),
            new Block("东街", "world", "east", 0.25, new BlockData("east", 0, 0, 456)));
    try (var database = new DatabaseManager("jdbc:sqlite::memory:");
        var erosion =
            ErosionManager.create(database, new BlockRegistry(blocks), server.getLogger())) {
      var command = new BlockCommand(erosion, Runnable::run, server.getLogger());
      command.execute(sender, new String[] {"block", "list"});
      assertEquals("零番街 [zero] 侵蚀度：42.5", sender.nextMessage());
      assertEquals("东街 [east] 侵蚀度：0.0", sender.nextMessage());
      command.execute(sender, new String[] {"block", "info", "zero"});
      assertEquals("零番街 [zero] 侵蚀度：42.5，最近一次增长：暂无记录", sender.nextMessage());
    }
  }
}
