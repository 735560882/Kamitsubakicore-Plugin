package com.kamitsubakicity.core.erosion.api;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.service.BlockRegistryLoader;
import java.sql.SQLException;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

/** 按 blocks.yml 顺序排列的只读快照。 */
public record BlockRegistry(List<Block> blocks) {
  /** 通过 Bukkit 服务管理器获取此接口，每次查询时读取最新已提交的快照。 */
  public interface Provider {
    BlockRegistry snapshot();
  }

  public BlockRegistry {
    blocks = List.copyOf(blocks);
  }

  public record Block(
      String displayName, String world, String region, double baseRate, BlockData data) {
    public String id() {
      return data.blockId();
    }

    public Block withData(BlockData updated) {
      return new Block(displayName, world, region, baseRate, updated);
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
