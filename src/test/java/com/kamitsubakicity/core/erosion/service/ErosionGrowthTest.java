package com.kamitsubakicity.core.erosion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ErosionGrowthTest {
  @Test
  void scalesEachBaseRateUsingInclusivePlayerThresholds() {
    var growth = new ErosionGrowth(Map.of("0", 0.5, "1", 1, "6", 1.5));
    assertEquals(0.125, growth.increment(0.25, 0));
    assertEquals(0.25, growth.increment(0.25, 1));
    assertEquals(0.25, growth.increment(0.25, 5));
    assertEquals(0.375, growth.increment(0.25, 6));
    assertEquals(0.375, growth.increment(0.25, 10));
    assertEquals(0.375, growth.increment(0.25, 11));
    assertEquals(0, growth.increment(0, 10));
  }

  @Test
  void supportsDifferentThresholdsAndPausedTiers() {
    var growth = new ErosionGrowth(Map.of("0", 0.25, "3", 0, "12", 2.5));
    assertEquals(0.5, growth.increment(2, 2));
    assertEquals(0, growth.increment(2, 11));
    assertEquals(5, growth.increment(2, 12));
    assertThrows(IllegalArgumentException.class, () -> growth.increment(Double.MAX_VALUE, 12));
  }

  @Test
  void rejectsInvalidOrIncompleteFactors() {
    assertThrows(IllegalArgumentException.class, () -> new ErosionGrowth(Map.of("1", 2)));
    for (var invalid : new Object[] {-1, Double.NaN, Double.POSITIVE_INFINITY, "1"}) {
      assertThrows(IllegalArgumentException.class, () -> new ErosionGrowth(Map.of("0", invalid)));
    }
    for (var key : new String[] {"-1", "abc", "00"}) {
      assertThrows(IllegalArgumentException.class, () -> new ErosionGrowth(Map.of("0", 1, key, 2)));
    }
  }
}
