package com.kamitsubakicity.core.erosion.service;

import java.util.Map;
import java.util.TreeMap;

/** 每一档从指定人数开始生效，直至下一档。 */
final class ErosionGrowth {
  private final TreeMap<Integer, Double> factors = new TreeMap<>();

  ErosionGrowth(Map<String, Object> thresholds) {
    for (var entry : thresholds.entrySet()) {
      int minimum = Integer.parseInt(entry.getKey());
      if (minimum < 0
          || !(entry.getValue() instanceof Number value)
          || !Double.isFinite(value.doubleValue())
          || value.doubleValue() < 0
          || factors.containsKey(minimum)) {
        throw new IllegalArgumentException("无效的在线人数档位或系数：" + entry.getKey());
      }
      factors.put(minimum, value.doubleValue());
    }
    if (!factors.containsKey(0)) {
      throw new IllegalArgumentException("缺少 0 人在线时的侵蚀度系数");
    }
  }

  double increment(double baseRate, int online) {
    double amount = baseRate * factors.floorEntry(online).getValue();
    if (!Double.isFinite(amount)) {
      throw new IllegalArgumentException("侵蚀度增量溢出");
    }
    return amount;
  }
}
