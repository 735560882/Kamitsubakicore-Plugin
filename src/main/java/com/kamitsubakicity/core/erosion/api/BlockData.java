package com.kamitsubakicity.core.erosion.api;

/** 街区状态，updatedAt 为 Unix 毫秒时间戳。 */
public record BlockData(String blockId, double erosion, long revivalFund, long updatedAt) {}
