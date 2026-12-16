package com.kamitsubakicity.core.event.api;

/** 一条事件日志，createdAt 为 Unix 毫秒时间戳。 */
public record Entry(String blockId, String type, String result, long createdAt) {}
