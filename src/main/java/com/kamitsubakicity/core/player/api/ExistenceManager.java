package com.kamitsubakicity.core.player.api;

import com.kamitsubakicity.core.player.service.DefaultExistenceManager;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** 写入成功后返回本次修改前的存在值。参数非法、数据未加载或写入失败时异步结果异常完成。 */
public interface ExistenceManager {
  /** 归零回调可能在数据库线程执行，调用 Bukkit 前需切回主线程。 */
  static ExistenceManager create(PlayerDataManager players, Consumer<UUID> onDepleted) {
    return new DefaultExistenceManager(players, onDepleted);
  }

  static boolean isValid(int value) {
    return value >= 0 && value <= 100;
  }

  /** 返回已加载的存在值，未加载时返回空。 */
  OptionalInt getExistence(UUID uuid);

  /** 设置为 0–100 范围内的值。 */
  CompletableFuture<Integer> setExistence(UUID uuid, int value);

  /** 消耗正整数点存在值，余额不足时拒绝整笔消耗。 */
  CompletableFuture<Integer> consumeExistence(UUID uuid, int amount);
}
