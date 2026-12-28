package com.kamitsubakicity.core.erosion.service;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/** 主线程仅采样在线人数，计算、写库和快照发布由同一个后台线程按顺序完成。 */
public final class ErosionTicker implements AutoCloseable, BlockRegistry.Provider {
  private final ExecutorService queue =
      Executors.newSingleThreadExecutor(
          Thread.ofPlatform().name("KamitsubakiCore-erosion").factory());
  private final BlockDao dao;
  private final Logger logger;
  private volatile BlockRegistry registry;
  private BukkitTask timer;

  public ErosionTicker(JavaPlugin plugin, DatabaseManager database, BlockRegistry initial) {
    registry = initial;
    dao = new BlockDao(database);
    logger = plugin.getLogger();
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
                      queue.execute(() -> tick(growth, online));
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
    return registry;
  }

  private void tick(ErosionGrowth growth, int online) {
    try {
      var blocks = registry.blocks();
      var increments = new LinkedHashMap<String, Double>();
      for (var block : blocks) {
        double amount = growth.increment(block.baseRate(), online);
        if (amount > 0) {
          increments.put(block.id(), amount);
        }
      }
      if (increments.isEmpty()) {
        return;
      }
      var updated = dao.addErosion(increments, System.currentTimeMillis());
      registry =
          new BlockRegistry(
              blocks.stream()
                  .map(block -> block.withData(updated.getOrDefault(block.id(), block.data())))
                  .toList());
    } catch (SQLException | RuntimeException error) {
      logger.log(Level.SEVERE, "本轮侵蚀度增长失败，保留上次快照", error);
    }
  }

  @Override
  public void close() {
    if (timer != null) {
      timer.cancel();
    }
    // 停服时先排空已采样的轮次，再关闭数据库。
    queue.close();
  }
}
