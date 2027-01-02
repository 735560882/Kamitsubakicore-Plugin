package com.kamitsubakicity.core.erosion.service;

import com.kamitsubakicity.core.erosion.api.ThresholdState;
import com.kamitsubakicity.core.erosion.api.ThresholdState.Phase;
import java.time.Duration;
import java.util.random.RandomGenerator;

/** 一次越线只排期一次。已排期事件的截止时间不受人数、侵蚀度波动和重启影响。 */
final class ThresholdRules {
  static final double THRESHOLD = 80;
  static final int DEFAULT_MIN_PLAYERS = 3;
  private static final long MIN_DELAY = Duration.ofMinutes(10).toMillis();
  private static final long MAX_DELAY = Duration.ofMinutes(30).toMillis();
  private final int minimum;
  private final RandomGenerator random;

  ThresholdRules(int minimum, RandomGenerator random) {
    if (minimum <= 0) {
      throw new IllegalArgumentException("最低在线人数必须为正整数");
    }
    this.minimum = minimum;
    this.random = random;
  }

  /** null 表示未排期，可在下一次达标时生成新排期。 */
  ThresholdState next(String id, double erosion, ThresholdState state, long now, int online) {
    if (state == null) {
      if (!Double.isFinite(erosion) || erosion < THRESHOLD) {
        return null;
      }
      long checkAt = now + random.nextLong(MIN_DELAY, MAX_DELAY + 1);
      return new ThresholdState(id, now, checkAt, Phase.PENDING);
    }
    if (state.phase() == Phase.READY) {
      return state;
    }
    if (!state.waiting()) {
      return erosion < THRESHOLD ? null : state;
    }
    if (now >= state.expiresAt()) {
      return state.withPhase(Phase.CANCELLED);
    }
    if (now < state.checkAt()) {
      return state;
    }
    return state.withPhase(online >= minimum ? Phase.READY : Phase.DEGRADED);
  }
}
