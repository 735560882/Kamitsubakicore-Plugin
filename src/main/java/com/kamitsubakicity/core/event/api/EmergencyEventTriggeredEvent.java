package com.kamitsubakicity.core.event.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** 触发决定和日志提交后在主线程发送。消费者可用街区 ID 和首次待触发时间识别同一轮事件。 */
public final class EmergencyEventTriggeredEvent extends Event {
  private static final HandlerList HANDLERS = new HandlerList();
  private final String blockId;
  private final long pendingAt;

  public EmergencyEventTriggeredEvent(String blockId, long pendingAt) {
    this.blockId = blockId;
    this.pendingAt = pendingAt;
  }

  public String getBlockId() {
    return blockId;
  }

  /** 首次进入待触发状态的 Unix 毫秒时间戳。 */
  public long getPendingAt() {
    return pendingAt;
  }

  @Override
  public HandlerList getHandlers() {
    return HANDLERS;
  }

  public static HandlerList getHandlerList() {
    return HANDLERS;
  }
}
