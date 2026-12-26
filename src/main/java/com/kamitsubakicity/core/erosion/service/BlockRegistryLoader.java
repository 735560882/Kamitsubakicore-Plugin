package com.kamitsubakicity.core.erosion.service;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.BlockRegistry.Block;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.logging.Level;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class BlockRegistryLoader {
  private BlockRegistryLoader() {}

  public static BlockRegistry load(JavaPlugin plugin, DatabaseManager database)
      throws SQLException {
    var file = new File(plugin.getDataFolder(), "blocks.yml");
    var config = new YamlConfiguration();
    try {
      if (!file.exists()) {
        plugin.saveResource("blocks.yml", false);
      }
      config.load(file);
    } catch (IOException | InvalidConfigurationException e) {
      plugin.getLogger().log(Level.WARNING, "读取 blocks.yml 失败，跳过街区加载", e);
      return new BlockRegistry(List.of());
    }
    if (!plugin.getServer().getPluginManager().isPluginEnabled("WorldGuard")) {
      plugin.getLogger().warning("WorldGuard 未启用，跳过街区加载");
      return new BlockRegistry(List.of());
    }
    return load(config, database, WorldGuardRegions::exists, plugin.getLogger()::warning);
  }

  public static BlockRegistry load(
      ConfigurationSection config,
      DatabaseManager database,
      BiPredicate<String, String> regionExists,
      Consumer<String> warn)
      throws SQLException {
    var entries = config.getConfigurationSection("blocks");
    if (entries == null) {
      warn.accept("blocks.yml 缺少 blocks 配置，跳过街区加载");
      return new BlockRegistry(List.of());
    }
    var dao = new BlockDao(database);
    var blocks = new ArrayList<Block>();
    for (String id : entries.getKeys(false)) {
      var entry = entries.getConfigurationSection(id);
      if (id.isBlank() || entry == null) {
        warn.accept("跳过街区 [" + id + "]，需要街区 ID 和配置项");
        continue;
      }
      String name = text(entry, "display-name");
      String world = text(entry, "world");
      String region = text(entry, "region");
      double rate = entry.getDouble("base-rate", Double.NaN);
      if (name.isEmpty()
          || world.isEmpty()
          || region.isEmpty()
          || !Double.isFinite(rate)
          || rate < 0) {
        warn.accept("跳过街区 [" + id + "]，请检查 display-name、world、region 和非负数 base-rate");
        continue;
      }
      if (!regionExists.test(world, region)) {
        warn.accept("跳过街区 [" + id + "]，WorldGuard 区域不存在或未加载：" + world + "/" + region);
        continue;
      }

      var data = dao.query(id).orElse(null);
      if (data == null) {
        data = new BlockData(id, 0, 0, System.currentTimeMillis());
        dao.insert(data);
      }
      blocks.add(new Block(name, world, region, rate, data));
    }
    return new BlockRegistry(blocks);
  }

  private static String text(ConfigurationSection entry, String key) {
    return entry.get(key) instanceof String value ? value.strip() : "";
  }
}
