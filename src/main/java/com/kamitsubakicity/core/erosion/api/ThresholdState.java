package com.kamitsubakicity.core.erosion.api;

import java.time.Duration;

/** 同一街区一次越线的排期，时间均为 Unix 毫秒。 */
public record ThresholdState(String blockId, long pendingAt, long checkAt, Phase phase) {
  public enum Phase {
    PENDING("待触发"),
    DEGRADED("降级检查"),
    // 已提交触发决定，主线程发送 Bukkit 事件后才改为 TRIGGERED。
    READY("触发"),
    TRIGGERED("已触发"),
    CANCELLED("取消");

    private final String label;

    Phase(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  public boolean waiting() {
    return phase == Phase.PENDING || phase == Phase.DEGRADED;
  }

  public long expiresAt() {
    return pendingAt + Duration.ofHours(24).toMillis();
  }

  public ThresholdState withPhase(Phase next) {
    return new ThresholdState(blockId, pendingAt, checkAt, next);
  }
}
