package com.kamitsubakicity.core.player.api;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** 玩家存在值从正数变为 0 且持久化成功后，在主线程触发。玩家此时可能已离线。 */
public final class ExistenceDepletedEvent extends Event {
  private static final HandlerList HANDLERS = new HandlerList();
  private final UUID playerId;

  public ExistenceDepletedEvent(UUID playerId) {
    this.playerId = playerId;
  }

  public UUID getPlayerId() {
    return playerId;
  }

  @Override
  public HandlerList getHandlers() {
    return HANDLERS;
  }

  public static HandlerList getHandlerList() {
    return HANDLERS;
  }
}
