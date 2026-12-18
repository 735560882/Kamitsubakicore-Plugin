package com.kamitsubakicity.core.player.service;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.player.api.PlayerData;
import com.kamitsubakicity.core.player.api.PlayerDataManager;
import com.kamitsubakicity.core.player.storage.PlayerDao;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class SqlitePlayerDataManager implements PlayerDataManager {
  private final PlayerDao dao;
  private final Logger logger;
  // 单连接 SQLite：所有持久化和缓存写入都在同一队列执行，避免旧快照覆盖新值。
  private final ExecutorService queue =
      Executors.newSingleThreadExecutor(
          Thread.ofPlatform().name("KamitsubakiCore-players").factory());
  private final Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
  // 仅在实例锁内更新会话及提交任务。退出立即隐藏旧数据，即使旧会话仍在排队保存。
  private final Map<UUID, CompletableFuture<Void>> sessions = new HashMap<>();

  public SqlitePlayerDataManager(DatabaseManager database, Logger logger) {
    this.dao = new PlayerDao(database);
    this.logger = logger;
  }

  @Override
  public synchronized CompletableFuture<Void> loadPlayerData(UUID uuid) {
    if (queue.isShutdown()) {
      return CompletableFuture.failedFuture(new IllegalStateException("玩家数据服务已关闭"));
    }
    var current = sessions.get(uuid);
    if (current != null && !current.isCompletedExceptionally()) {
      return current.copy();
    }
    long login = System.currentTimeMillis();
    CompletableFuture<Void> loading =
        submit(
            uuid,
            "加载",
            () -> {
              // 上次退出保存失败时，保留的内存数据优先于数据库。
              var data = cache.get(uuid);
              if (data == null) {
                data = dao.query(uuid).orElse(null);
              }
              if (data == null) {
                data = new PlayerData(uuid, "unset", 100, 0, login);
                dao.insert(data);
              } else {
                data =
                    new PlayerData(
                        uuid, data.covenant(), data.existence(), data.fgBalance(), login);
              }
              cache.put(uuid, data);
              return null;
            });
    sessions.put(uuid, loading);
    return loading.copy();
  }

  @Override
  public synchronized Optional<PlayerData> getPlayerData(UUID uuid) {
    var loading = sessions.get(uuid);
    if (loading == null || !loading.isDone() || loading.isCompletedExceptionally()) {
      return Optional.empty();
    }
    return Optional.ofNullable(cache.get(uuid));
  }

  @Override
  public synchronized CompletableFuture<Void> savePlayerData(UUID uuid) {
    if (!isLoaded(uuid)) {
      return notLoaded();
    }
    return submit(
        uuid,
        "保存",
        () -> {
          write(cache.get(uuid));
          return null;
        });
  }

  @Override
  public synchronized CompletableFuture<PlayerData> updatePlayerData(
      UUID uuid, UnaryOperator<PlayerData> change) {
    if (!isLoaded(uuid)) {
      return notLoaded();
    }
    return submit(
        uuid,
        "更新",
        () -> {
          var before = cache.get(uuid);
          var after = change.apply(before);
          if (!uuid.equals(after.uuid())) {
            throw new IllegalArgumentException("玩家 UUID 不可更改");
          }
          write(after);
          cache.put(uuid, after);
          return before;
        });
  }

  @Override
  public synchronized CompletableFuture<Void> unloadPlayerData(UUID uuid) {
    if (sessions.remove(uuid) == null) {
      return CompletableFuture.completedFuture(null);
    }
    // 即使退出时尚未加载完毕，也会在该次加载后、下次进服前保存。
    return submit(
        uuid,
        "退出保存",
        () -> {
          saveAndEvict(uuid);
          return null;
        });
  }

  private void saveAndEvict(UUID uuid) throws SQLException {
    var data = cache.get(uuid);
    if (data != null) {
      write(data);
      cache.remove(uuid);
    }
  }

  private void write(PlayerData data) throws SQLException {
    if (!dao.update(data)) {
      throw new SQLException("数据库中不存在该玩家记录");
    }
  }

  private static <T> CompletableFuture<T> notLoaded() {
    return CompletableFuture.failedFuture(new IllegalStateException("玩家数据尚未加载"));
  }

  private <T> CompletableFuture<T> submit(UUID uuid, String action, Callable<T> operation) {
    // 不向调用方暴露队列任务本身，取消回调不能跳过已排队的保存。
    return CompletableFuture.supplyAsync(
            () -> {
              try {
                return operation.call();
              } catch (UpdateRejectedException e) {
                throw new CompletionException(e);
              } catch (Exception e) {
                logger.log(Level.SEVERE, action + "玩家数据失败：" + uuid, e);
                throw new CompletionException(e);
              }
            },
            queue)
        .copy();
  }

  @Override
  public void close() {
    synchronized (this) {
      if (!queue.isShutdown()) {
        sessions.clear();
        queue.execute(
            () -> {
              for (UUID uuid : cache.keySet()) {
                try {
                  saveAndEvict(uuid);
                } catch (SQLException | RuntimeException e) {
                  logger.log(Level.SEVERE, "停服保存玩家数据失败：" + uuid, e);
                }
              }
            });
        queue.shutdown();
      }
    }
    // 停服时确保所有数据库操作结束，再由插件关闭连接池。
    queue.close();
  }
}
