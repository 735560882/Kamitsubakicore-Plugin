package com.kamitsubakicity.core.erosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.seeseemelk.mockbukkit.MockBukkit;
import com.kamitsubakicity.core.KamitsubakiCore;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.BlockRegistry.Block;
import com.kamitsubakicity.core.erosion.command.BlockCommand;
import java.io.File;
import java.util.List;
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
    var player = server.addPlayer();
    player.setOp(false);
    server.execute("kamitsubaki", player, "block", "list").assertResponse("暂无已加载的街区");
    server
        .executeConsole("kamitsubaki", "block")
        .assertResponse("用法：/kamitsubaki block list | info <街区ID>");
    server.execute("kamitsubaki", player, "block", "info", "zero").assertResponse("未找到街区：zero");
    server.execute("kamitsubaki", player, "db", "status").assertResponse("你没有权限执行此命令");
  }

  @Test
  void listsEachLoadedBlockWithItsActualErosion() {
    var server = MockBukkit.mock();
    var sender = server.getConsoleSender();
    var blocks =
        List.of(
            new Block("零番街", "world", "zero", 1, new BlockData("zero", 42.5, 0, 123)),
            new Block("东街", "world", "east", 0.25, new BlockData("east", 0, 0, 456)));
    var command = new BlockCommand(() -> new BlockRegistry(blocks));
    command.execute(sender, new String[] {"block", "list"});
    assertEquals("零番街 [zero] 侵蚀度：42.5", sender.nextMessage());
    assertEquals("东街 [east] 侵蚀度：0.0", sender.nextMessage());
    command.execute(sender, new String[] {"block", "info", "zero"});
    assertEquals("零番街 [zero] 侵蚀度：42.5，最近一次增长：暂无记录", sender.nextMessage());
  }
}
