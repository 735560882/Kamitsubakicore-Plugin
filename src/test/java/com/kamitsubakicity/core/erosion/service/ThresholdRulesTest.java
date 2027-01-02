package com.kamitsubakicity.core.erosion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kamitsubakicity.core.erosion.api.ThresholdState;
import com.kamitsubakicity.core.erosion.api.ThresholdState.Phase;
import java.time.Duration;
import java.util.HashSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ThresholdRulesTest {
  private static final long START = 1_800_000_000_000L;
  private final ThresholdRules rules = new ThresholdRules(3, new Random(42));

  private ThresholdState start() {
    return rules.next("zero", 80, null, START, 10);
  }

  @Test
  void entersAtExactlyEightyAndDrawsOneDelayPerBlock() {
    assertNull(rules.next("zero", Math.nextDown(80.0), null, START, 10));
    assertNull(rules.next("zero", Double.NaN, null, START, 10));
    assertNull(rules.next("zero", Double.POSITIVE_INFINITY, null, START, 10));
    var delays = new HashSet<Long>();
    for (int i = 0; i < 200; i++) {
      var state = start();
      assertEquals(Phase.PENDING, state.phase());
      assertEquals(START, state.pendingAt());
      long delay = state.checkAt() - START;
      delays.add(delay);
      assertTrue(delay >= Duration.ofMinutes(10).toMillis());
      assertTrue(delay <= Duration.ofMinutes(30).toMillis());
      assertSame(state, rules.next("zero", 81, state, state.checkAt() - 1, 100));
    }
    assertTrue(delays.size() > 1);
  }

  @Test
  void checksAtDueTimeAndRechecksWithoutNewDelay() {
    var state = start();
    assertEquals(Phase.READY, rules.next("zero", 80, state, state.checkAt(), 3).phase());
    var degraded = rules.next("zero", 80, state, state.checkAt(), 2);
    assertEquals(state.withPhase(Phase.DEGRADED), degraded);
    assertEquals(degraded, rules.next("zero", 81, degraded, state.checkAt() + 1, 0));
    assertEquals(Phase.READY, rules.next("zero", 81, degraded, state.expiresAt() - 1, 3).phase());
  }

  @Test
  void cancelsAtOriginalDeadlineEvenIfServerWasOffline() {
    var state = start();
    long deadline = START + Duration.ofHours(24).toMillis();
    assertEquals(deadline, state.expiresAt());
    var degraded = state.withPhase(Phase.DEGRADED);
    assertEquals(Phase.CANCELLED, rules.next("zero", 90, degraded, deadline, 3).phase());
    assertEquals(Phase.CANCELLED, rules.next("zero", 90, state, deadline + 1, 50).phase());
  }

  @Test
  void reArmsOnlyAfterAFinishedEpisodeAndAnObservedDrop() {
    var state = start();
    assertSame(state, rules.next("zero", 79, state, START + 1, 0));
    for (var phase : new Phase[] {Phase.TRIGGERED, Phase.CANCELLED}) {
      var done = state.withPhase(phase);
      assertSame(done, rules.next("zero", 81, done, state.expiresAt() + 1, 4));
      assertNull(rules.next("zero", 79, done, state.expiresAt() + 2, 4));
    }
    var ready = state.withPhase(Phase.READY);
    assertSame(ready, rules.next("zero", 79, ready, state.expiresAt() + 1, 4));
  }

  @Test
  void respectsConfiguredMinimum() {
    assertThrows(IllegalArgumentException.class, () -> new ThresholdRules(0, new Random()));
    var custom = new ThresholdRules(5, new Random());
    var state = start();
    assertEquals(Phase.DEGRADED, custom.next("zero", 90, state, state.checkAt(), 4).phase());
    assertEquals(Phase.READY, custom.next("zero", 90, state, state.checkAt(), 5).phase());
  }
}
