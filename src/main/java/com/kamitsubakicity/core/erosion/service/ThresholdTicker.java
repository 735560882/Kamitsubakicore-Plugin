package com.kamitsubakicity.core.erosion.service;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.ThresholdState;
import com.kamitsubakicity.core.event.api.EmergencyEventTriggeredEvent;
import java.sql.SQLException;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.random.RandomGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/** 主线程只采样人数和发送事件，检查不积压，不等待 SQLite。 */
public final class ThresholdTicker implements AutoCloseable {
  private final JavaPlugin plugin;
  private final ErosionThresholdMonitor monitor;
  private final Clock clock;
  private final int minimum;
  private final ExecutorService queue;
  private final Set<ThresholdState> delivered = new HashSet<>();
  private final BukkitTask timer;
  private CompletableFuture<List<ThresholdState>> scan;

  public ThresholdTicker(
      JavaPlugin plugin, DatabaseManager database, BlockRegistry.Provider registry)
      throws SQLException {
    this(
        plugin,
        database,
        registry.snapshot(),
        Clock.systemUTC(),
        Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("KamitsubakiCore-threshold").factory()));
  }

  ThresholdTicker(
      JavaPlugin plugin,
      DatabaseManager database,
      BlockRegistry registry,
      Clock clock,
      ExecutorService queue)
      throws SQLException {
    this.plugin = plugin;
    this.clock = clock;
    this.queue = queue;
    var configured = plugin.getConfig().get("emergency.min-online-players");
    if (configured instanceof Integer count && count > 0) {
      minimum = count;
    } else {
      minimum = ThresholdRules.DEFAULT_MIN_PLAYERS;
      if (configured != null) {
        plugin.getLogger().warning("emergency.min-online-players 须为正整数，使用默认值 " + minimum);
      }
    }
    monitor =
        new ErosionThresholdMonitor(
            database, registry, minimum, RandomGenerator.getDefault(), plugin.getLogger());
    timer =
        registry.blocks().isEmpty()
            ? null
            : plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 20L);
  }

  public int minimum() {
    return minimum;
  }

  public List<ThresholdState> pending() {
    return monitor.pending();
  }

  private void tick() {
    if (scan != null) {
      if (!scan.isDone()) {
        return;
      }
      try {
        var ready = scan.join();
        delivered.clear();
        for (var state : ready) {
          plugin
              .getServer()
              .getPluginManager()
              .callEvent(new EmergencyEventTriggeredEvent(state.blockId(), state.pendingAt()));
          delivered.add(state);
        }
      } catch (RuntimeException error) {
        plugin.getLogger().log(Level.SEVERE, "突发事件检查或发送失败，下轮重试", error);
      }
    }
    // 若数据库暂不可用，保留已发送标记，下轮重试确认而不重复发事件。
    var receipts = Set.copyOf(delivered);
    long now = clock.millis();
    int online = plugin.getServer().getOnlinePlayers().size();
    scan =
        CompletableFuture.supplyAsync(
            () -> {
              try {
                return monitor.check(now, online, receipts);
              } catch (SQLException error) {
                throw new CompletionException(error);
              }
            },
            queue);
  }

  @Override
  public void close() {
    if (timer != null) {
      timer.cancel();
    }
    // 等待最后一次事务。已决定但尚未发送的事件以 READY 状态留待下次启动。
    queue.close();
  }
}
