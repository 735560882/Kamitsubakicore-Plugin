package com.kamitsubakicity.core.player.api;

import java.util.UUID;

/** 玩家数据，lastLogin 为 Unix 毫秒时间戳，允许为空。 */
public record PlayerData(
    UUID uuid, String covenant, int existence, long fgBalance, Long lastLogin) {}
