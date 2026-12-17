package com.kamitsubakicity.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.seeseemelk.mockbukkit.MockBukkit;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class KamitsubakiCoreTest {
  @AfterEach
  void stopServer() {
    MockBukkit.unmock();
  }

  @Test
  void reportsDatabaseStatusThroughRegisteredCommand() {
    var server = MockBukkit.mock();
    var plugin = MockBukkit.load(KamitsubakiCore.class);
    assertTrue(plugin.isEnabled());

    var result = server.executeConsole("kamitsubaki", "db", "status");
    result.assertSucceeded();
    result.assertResponse("数据库状态：已连接，表数量：5");

    var migration = server.executeConsole("kamitsubaki", "db", "migrate");
    migration.assertSucceeded();
    migration.assertResponse("数据库已是最新版本：4");
  }

  @Test
  void publicInfoTracksJoinAndQuitWithoutGrantingAdminCommands() throws Exception {
    var server = MockBukkit.mock();
    var plugin = MockBukkit.load(KamitsubakiCore.class);
    var player = server.addPlayer();
    player.setOp(false);
    var players = plugin.getPlayerDataManager();
    var uuid = player.getUniqueId();
    // 另一个 UUID 的加载作为同一数据库队列的屏障，确保只通过进服事件加载本玩家。
    players.loadPlayerData(UUID.randomUUID()).get(5, TimeUnit.SECONDS);
    assertTrue(players.isLoaded(uuid));
    server
        .execute("kamitsubaki", player, "player", "info")
        .assertResponse("组别：unset，存在值：100，fG 余额：0");
    server.execute("kamitsubaki", player, "db", "status").assertResponse("你没有权限执行此命令");
    server.execute("kamitsubaki", player, "db", "migrate").assertResponse("你没有权限执行此命令");
    assertTrue(player.disconnect());
    assertFalse(players.isLoaded(uuid));
    assertTrue(player.reconnect());
    players.loadPlayerData(uuid).get(5, TimeUnit.SECONDS);
    server
        .execute("kamitsubaki", player, "player", "info")
        .assertResponse("组别：unset，存在值：100，fG 余额：0");
  }
}
