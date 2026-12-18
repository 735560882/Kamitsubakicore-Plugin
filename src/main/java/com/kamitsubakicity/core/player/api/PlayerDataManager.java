package com.kamitsubakicity.core.player.api;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.player.service.SqlitePlayerDataManager;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;

/** 玩家数据的统一入口。读取返回不可变快照；异步任务的回调不保证在 Bukkit 主线程执行。 */
public interface PlayerDataManager extends AutoCloseable {
  static PlayerDataManager create(DatabaseManager database, Logger logger) {
    return new SqlitePlayerDataManager(database, logger);
  }

  CompletableFuture<Void> loadPlayerData(UUID uuid);

  Optional<PlayerData> getPlayerData(UUID uuid);

  default boolean isLoaded(UUID uuid) {
    return getPlayerData(uuid).isPresent();
  }

  CompletableFuture<Void> savePlayerData(UUID uuid);

  CompletableFuture<Void> unloadPlayerData(UUID uuid);

  /** 在数据库队列中对最新快照应用纯函数；写入成功才发布新值并返回更新前的数据。 */
  CompletableFuture<PlayerData> updatePlayerData(UUID uuid, UnaryOperator<PlayerData> change);

  /** 更新函数可用此异常拒绝不符合业务规则的修改，由调用方处理，不作为数据库故障记录。 */
  final class UpdateRejectedException extends IllegalArgumentException {
    public UpdateRejectedException(String message) {
      super(message);
    }
  }

  /** 仅在插件停用时由主线程调用；排空队列并保存剩余数据，禁止在队列回调中调用。 */
  @Override
  void close();
}
