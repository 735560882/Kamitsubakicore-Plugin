package com.kamitsubakicity.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import com.kamitsubakicity.core.player.api.ExistenceDepletedEvent;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ExistenceCommandTest {
  private ServerMock server;
  private KamitsubakiCore plugin;
  private PlayerMock player;

  @BeforeEach
  void join() throws Exception {
    server = MockBukkit.mock();
    plugin = MockBukkit.load(KamitsubakiCore.class);
    player = server.addPlayer();
    plugin.getPlayerDataManager().loadPlayerData(player.getUniqueId()).get(5, TimeUnit.SECONDS);
  }

  @AfterEach
  void stopServer() {
    MockBukkit.unmock();
  }

  @Test
  void permitsSelfQueryButRejectsUnauthorizedInvalidAndUnloadedWrites() throws Exception {
    player.setOp(false);
    server.executePlayer("kamitsubaki", "existence", "get").assertResponse("存在值：100");
    server.executePlayer("kamitsubaki", "existence", "set", "0").assertResponse("你没有权限执行此命令");
    server.executeConsole("kamitsubaki", "existence", "set", "1").assertResponse("请在游戏中操作自己的存在值");
    player.setOp(true);
    for (String value : new String[] {"-1", "101", "3.5", "2147483648"}) {
      server
          .executePlayer("kamitsubaki", "existence", "set", value)
          .assertResponse("存在值必须是 0–100 之间的整数");
    }
    var players = plugin.getPlayerDataManager();
    players.unloadPlayerData(player.getUniqueId()).get(5, TimeUnit.SECONDS);
    server.executePlayer("kamitsubaki", "existence", "get").assertResponse("玩家数据尚未加载，请稍后再试");
    server.executePlayer("kamitsubaki", "existence", "set", "1").assertResponse("玩家数据尚未加载，请稍后再试");
    players.loadPlayerData(player.getUniqueId()).get(5, TimeUnit.SECONDS);
    server.executePlayer("kamitsubaki", "existence", "get").assertResponse("存在值：100");
  }

  @Test
  void auditsSetAndFiresSynchronousEventOnlyOnTransitionToZero() throws Exception {
    player.setOp(true);
    var uuid = player.getUniqueId();
    var log = new ByteArrayOutputStream();
    var handler = new StreamHandler(log, new SimpleFormatter());
    handler.setEncoding(StandardCharsets.UTF_8.name());
    plugin.getLogger().addHandler(handler);
    try {
      server.executePlayer("kamitsubaki", "existence", "set", "7").assertSucceeded();
      // 使用同一队列的保存作为屏障，等写入完成后再推进主线程。
      plugin.getPlayerDataManager().savePlayerData(uuid).get(5, TimeUnit.SECONDS);
      server.getScheduler().performOneTick();
      assertEquals("已设置存在值：7", player.nextMessage());
      server.executePlayer("kamitsubaki", "existence", "get").assertResponse("存在值：7");
      var events = server.getPluginManager();
      var existence = plugin.getExistenceManager();
      existence.consumeExistence(uuid, 7).get(5, TimeUnit.SECONDS);
      events.assertEventNotFired(ExistenceDepletedEvent.class);
      server.getScheduler().performOneTick();
      events.assertEventFired(
          ExistenceDepletedEvent.class,
          event -> !event.isAsynchronous() && uuid.equals(event.getPlayerId()));
      server
          .executePlayer("kamitsubaki", "player", "info")
          .assertResponse("组别：unset，存在值：0，fG 余额：0");
      events.clearEvents();
      existence.setExistence(uuid, 0).get(5, TimeUnit.SECONDS);
      server.getScheduler().performOneTick();
      events.assertEventNotFired(ExistenceDepletedEvent.class);
    } finally {
      plugin.getLogger().removeHandler(handler);
      handler.close();
    }
    String output = log.toString(StandardCharsets.UTF_8);
    assertTrue(output.contains("设置存在值 [" + player.getName() + "/" + uuid + "]：100 → 7"));
    assertTrue(output.contains("存在值归零：" + uuid));
  }
}
