package com.kamitsubakicity.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CovenantCommandTest {
  private ServerMock server;
  private KamitsubakiCore plugin;
  private PlayerMock player;

  @BeforeEach
  void join() throws Exception {
    server = MockBukkit.mock();
    plugin = MockBukkit.load(KamitsubakiCore.class);
    player = server.addPlayer();
    player.setOp(true);
    plugin.getPlayerDataManager().loadPlayerData(player.getUniqueId()).get(5, TimeUnit.SECONDS);
  }

  @AfterEach
  void stopServer() {
    MockBukkit.unmock();
  }

  @Test
  void persistsBindingsAndAuditsEachChangeIncludingSameGroup() throws Exception {
    var log = new ByteArrayOutputStream();
    var handler = new StreamHandler(log, new SimpleFormatter());
    handler.setEncoding(StandardCharsets.UTF_8.name());
    plugin.getLogger().addHandler(handler);
    try {
      assertInfo("unset");
      // 两次提交之间不等待，第二次审计的旧值必须是 A 而不是提交时的旧缓存。
      server.executePlayer("kamitsubaki", "covenant", "set", "A").assertSucceeded();
      server.executePlayer("kamitsubaki", "covenant", "set", "E").assertSucceeded();
      awaitResponse("已绑定盟约：A");
      awaitResponse("已绑定盟约：E");
      bind("E", "已绑定盟约：E");
      bind("F", "无效组别，请选择 A、B、C、D 或 E");
      assertInfo("E");
      assertStored("E");
      assertTrue(player.disconnect());
      assertTrue(player.reconnect());
      plugin.getPlayerDataManager().loadPlayerData(player.getUniqueId()).get(5, TimeUnit.SECONDS);
      assertInfo("E");
    } finally {
      plugin.getLogger().removeHandler(handler);
      handler.close();
    }
    String output = log.toString(StandardCharsets.UTF_8);
    String prefix = "盟约绑定 [" + player.getName() + "/" + player.getUniqueId() + "]：";
    assertTrue(output.contains(prefix + "unset → A"));
    assertTrue(output.contains(prefix + "A → E"));
    assertTrue(output.contains(prefix + "E → E"));
  }

  @Test
  void rejectsConsoleNonAdminMalformedAndUnloadedRequests() throws Exception {
    server.executeConsole("kamitsubaki", "covenant", "set", "A").assertResponse("请在游戏内为自己绑定盟约");
    player.setOp(false);
    bind("A", "你没有权限执行此命令");
    player.setOp(true);
    String usage = "用法：/kamitsubaki covenant set <A|B|C|D|E>";
    server.executePlayer("kamitsubaki", "covenant", "set").assertResponse(usage);
    server.executePlayer("kamitsubaki", "covenant", "set", "A", "B").assertResponse(usage);
    assertInfo("unset");

    plugin.getPlayerDataManager().unloadPlayerData(player.getUniqueId()).get(5, TimeUnit.SECONDS);
    bind("B", "玩家数据尚未加载，请稍后再试");
    assertStored("unset");
  }

  @Test
  void failedWriteDoesNotChangeDisplayedValueOrReportSuccess() throws Exception {
    bind("B", "已绑定盟约：B");
    try (var db = connect();
        var statement = db.createStatement()) {
      statement.executeUpdate(
          "CREATE TRIGGER reject_c BEFORE UPDATE OF covenant ON players WHEN NEW.covenant = 'C' "
              + "BEGIN SELECT RAISE(ABORT, 'test'); END");
    }
    bind("C", "盟约绑定失败，请稍后再试");
    assertInfo("B");
    assertStored("B");
    bind("D", "已绑定盟约：D");
    assertInfo("D");
    assertStored("D");
  }

  private void bind(String group, String expected) throws InterruptedException {
    server.executePlayer("kamitsubaki", "covenant", "set", group).assertSucceeded();
    awaitResponse(expected);
  }

  private void awaitResponse(String expected) throws InterruptedException {
    // 等待异步持久化完成并推进主线程回调，不假设数据库耗时。
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      server.getScheduler().performOneTick();
      String message = player.nextMessage();
      if (message != null) {
        assertEquals(expected, message);
        return;
      }
      Thread.sleep(1);
    }
    fail("等待盟约指令反馈超时：" + expected);
  }

  private void assertInfo(String group) {
    server
        .executePlayer("kamitsubaki", "player", "info")
        .assertResponse("组别：" + group + "，存在值：100，fG 余额：0");
  }

  private Connection connect() throws SQLException {
    return DriverManager.getConnection(
        "jdbc:sqlite:" + plugin.getDataFolder().toPath().resolve("kamitsubaki.db"));
  }

  private void assertStored(String group) throws SQLException {
    try (var db = connect();
        var statement = db.prepareStatement("SELECT covenant FROM players WHERE uuid = ?")) {
      statement.setString(1, player.getUniqueId().toString());
      try (var rows = statement.executeQuery()) {
        assertTrue(rows.next());
        assertEquals(group, rows.getString(1));
      }
    }
  }
}
