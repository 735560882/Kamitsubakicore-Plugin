package com.kamitsubakicity.core.erosion.api;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.service.BlockRegistryLoader;
import java.sql.SQLException;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

/** 启动时校验通过的街区，按 blocks.yml 中的顺序提供只读快照。 */
public record BlockRegistry(List<Block> blocks) {
  public BlockRegistry {
    blocks = List.copyOf(blocks);
  }

  public record Block(
      String displayName, String world, String region, double baseRate, BlockData data) {
    public String id() {
      return data.blockId();
    }
  }

  public static BlockRegistry load(JavaPlugin plugin, DatabaseManager database)
      throws SQLException {
    return BlockRegistryLoader.load(plugin, database);
  }

  /** 区域查询依次接收世界名、区域名。 */
  public static BlockRegistry load(
      ConfigurationSection config,
      DatabaseManager database,
      BiPredicate<String, String> regionExists,
      Consumer<String> warn)
      throws SQLException {
    return BlockRegistryLoader.load(config, database, regionExists, warn);
  }
}
