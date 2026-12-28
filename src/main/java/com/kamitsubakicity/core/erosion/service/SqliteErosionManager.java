package com.kamitsubakicity.core.erosion.service;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.ErosionManager;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import com.kamitsubakicity.core.event.api.Entry;
import com.kamitsubakicity.core.event.api.EventLog;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class SqliteErosionManager implements ErosionManager {
  private final DatabaseManager database;
  private final Logger logger;
  private final ExecutorService queue =
      Executors.newSingleThreadExecutor(
          Thread.ofPlatform().name("KamitsubakiCore-erosion").factory());
  private volatile BlockRegistry registry;

  public SqliteErosionManager(DatabaseManager database, BlockRegistry initial, Logger logger) {
    this.database = database;
    this.registry = initial;
    this.logger = logger;
  }

  @Override
  public BlockRegistry snapshot() {
    return registry;
  }

  @Override
  public synchronized CompletableFuture<Reduction> reduceErosion(
      String id, double amount, String reason) {
    if (queue.isShutdown()) {
      return CompletableFuture.failedFuture(new IllegalStateException("街区服务已关闭"));
    }
    if (id == null || registry.blocks().stream().noneMatch(block -> block.id().equals(id))) {
      return CompletableFuture.failedFuture(new IllegalArgumentException("未找到街区：" + id));
    }
    if (!ErosionManager.isValidAmount(amount) || reason == null || reason.isBlank()) {
      return CompletableFuture.failedFuture(new IllegalArgumentException("降幅须为有限正数且原因不能为空"));
    }
    // 排队写库及发布快照。调用方取消等待不应取消已排队的写入。
    return CompletableFuture.supplyAsync(
            () -> {
              try {
                var result = reduce(id, amount, reason);
                registry =
                    new BlockRegistry(
                        registry.blocks().stream()
                            .map(
                                block ->
                                    block.id().equals(id) ? block.withData(result.after()) : block)
                            .toList());
                return result;
              } catch (SQLException | RuntimeException error) {
                logger.log(Level.SEVERE, "降低街区侵蚀度失败：" + id, error);
                throw new CompletionException(error);
              }
            },
            queue)
        .copy();
  }

  private Reduction reduce(String id, double amount, String reason) throws SQLException {
    try (var connection = database.getConnection()) {
      connection.setAutoCommit(false);
      try {
        var before =
            BlockDao.query(connection, id).orElseThrow(() -> new SQLException("街区记录不存在：" + id));
        if (!Double.isFinite(before.erosion()) || before.erosion() < 0) {
          throw new SQLException("街区侵蚀度无效：" + id);
        }
        double next = Math.max(0, before.erosion() - amount);
        var after = before;
        if (next < before.erosion()) {
          long now = System.currentTimeMillis();
          BlockDao.setErosion(connection, id, next, now);
          String result = "侵蚀度：" + before.erosion() + " → " + next + "，原因：" + reason;
          EventLog.append(connection, new Entry(id, "erosion_reduced", result, now));
          after = BlockDao.query(connection, id).orElseThrow();
        }
        connection.commit();
        return new Reduction(before.erosion(), after);
      } catch (SQLException | RuntimeException error) {
        try {
          connection.rollback();
        } catch (SQLException rollbackError) {
          error.addSuppressed(rollbackError);
        }
        throw error;
      }
    }
  }

  synchronized void grow(ErosionGrowth growth, int online) {
    if (!queue.isShutdown()) {
      queue.execute(() -> tick(growth, online));
    }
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
      var updated = new BlockDao(database).addErosion(increments, System.currentTimeMillis());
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
    synchronized (this) {
      queue.shutdown();
    }
    queue.close();
  }
}
