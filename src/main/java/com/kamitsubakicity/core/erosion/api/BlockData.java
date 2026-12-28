package com.kamitsubakicity.core.erosion.api;

/** 时间使用 Unix 毫秒。lastGrowthAt 为 0 表示尚无增长记录，不能用街区创建或基金更新时间代替。 */
public record BlockData(
    String blockId, double erosion, long revivalFund, long updatedAt, long lastGrowthAt) {
  public BlockData(String blockId, double erosion, long revivalFund, long updatedAt) {
    this(blockId, erosion, revivalFund, updatedAt, 0);
  }
}
