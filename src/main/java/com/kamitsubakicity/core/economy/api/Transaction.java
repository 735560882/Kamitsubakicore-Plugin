package com.kamitsubakicity.core.economy.api;

import java.util.UUID;

/** 一笔 fG 交易，createdAt 为 Unix 毫秒时间戳。 */
public record Transaction(
    UUID senderUuid, UUID receiverUuid, long amount, long tax, long createdAt) {}
