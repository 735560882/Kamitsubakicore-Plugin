package com.kamitsubakicity.core.player.service;

import com.kamitsubakicity.core.player.api.ExistenceManager;
import com.kamitsubakicity.core.player.api.PlayerData;
import com.kamitsubakicity.core.player.api.PlayerDataManager;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;

public final class DefaultExistenceManager implements ExistenceManager {
  private final PlayerDataManager players;
  private final Consumer<UUID> onDepleted;

  public DefaultExistenceManager(PlayerDataManager players, Consumer<UUID> onDepleted) {
    this.players = players;
    this.onDepleted = onDepleted;
  }

  @Override
  public OptionalInt getExistence(UUID uuid) {
    return players
        .getPlayerData(uuid)
        .map(data -> OptionalInt.of(data.existence()))
        .orElseGet(OptionalInt::empty);
  }

  @Override
  public CompletableFuture<Integer> setExistence(UUID uuid, int value) {
    if (!ExistenceManager.isValid(value)) {
      return CompletableFuture.failedFuture(new IllegalArgumentException("存在值必须在 0–100 之间"));
    }
    return update(uuid, previous -> value);
  }

  @Override
  public CompletableFuture<Integer> consumeExistence(UUID uuid, int amount) {
    if (amount <= 0 || amount > 100) {
      return CompletableFuture.failedFuture(new IllegalArgumentException("消耗量必须在 1–100 之间"));
    }
    return update(uuid, previous -> previous - amount);
  }

  private CompletableFuture<Integer> update(UUID uuid, IntUnaryOperator change) {
    // 校验和扣减使用队列里的同一份快照，避免并发消耗透支。
    return players
        .updatePlayerData(
            uuid,
            data -> {
              int next = change.applyAsInt(data.existence());
              if (next < 0) {
                throw new PlayerDataManager.UpdateRejectedException("存在值不足");
              }
              return new PlayerData(
                  uuid, data.covenant(), next, data.fgBalance(), data.lastLogin());
            })
        .thenApply(
            before -> {
              int previous = before.existence();
              if (previous > 0 && change.applyAsInt(previous) == 0) {
                onDepleted.accept(uuid);
              }
              return previous;
            })
        // 即使调用方取消等待，已写入的归零仍须通知。
        .copy();
  }
}
