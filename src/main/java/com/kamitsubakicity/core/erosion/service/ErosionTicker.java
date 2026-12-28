package com.kamitsubakicity.core.erosion.service;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.ErosionManager;
import java.io.File;
import java.io.IOException;
import java.util.logging.Level;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/** 主线程仅采样在线人数，计算、写库和快照发布由同一个后台线程按顺序完成。 */
public final class ErosionTicker implements AutoCloseable, BlockRegistry.Provider {
  private final SqliteErosionManager manager;
  private BukkitTask timer;

  public ErosionTicker(JavaPlugin plugin, DatabaseManager database, BlockRegistry initial) {
    var logger = plugin.getLogger();
    manager = new SqliteErosionManager(database, initial, logger);
    try {
      plugin.saveDefaultConfig();
      // 只读磁盘中实际配置的档位，避免默认档位混入服主自定义的分段。
      var config = new YamlConfiguration();
      config.load(new File(plugin.getDataFolder(), "config.yml"));
      if (!(config.get("erosion.interval-minutes") instanceof Integer minutes) || minutes <= 0) {
        throw new IllegalArgumentException("erosion.interval-minutes 必须为正整数");
      }
      var factors = config.getConfigurationSection("erosion.online-factors");
      if (factors == null) {
        throw new IllegalArgumentException("缺少 erosion.online-factors");
      }
      var growth = new ErosionGrowth(factors.getValues(false));
      if (!initial.blocks().isEmpty()) {
        long period = minutes * 60L * 20;
        var server = plugin.getServer();
        timer =
            server
                .getScheduler()
                .runTaskTimer(
                    plugin,
                    () -> {
                      int online = server.getOnlinePlayers().size();
                      manager.grow(growth, online);
                    },
                    period,
                    period);
      }
    } catch (IOException | InvalidConfigurationException | IllegalArgumentException e) {
      logger.log(Level.WARNING, "config.yml 读取失败，停用侵蚀度定时增长", e);
    }
  }

  @Override
  public BlockRegistry snapshot() {
    return manager.snapshot();
  }

  public ErosionManager manager() {
    return manager;
  }

  @Override
  public void close() {
    if (timer != null) {
      timer.cancel();
    }
    // 停服时先排空已采样的轮次，再关闭数据库。
    manager.close();
  }
}
