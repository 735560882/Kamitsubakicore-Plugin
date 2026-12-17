package com.kamitsubakicity.core.player.api;

import java.util.Arrays;
import java.util.Optional;

/** 工程阶段可绑定的五个盟约。未绑定标记 unset 不是有效的绑定目标。 */
public enum Covenant {
  A,
  B,
  C,
  D,
  E;

  public static Optional<Covenant> parse(String group) {
    return Arrays.stream(values()).filter(covenant -> covenant.name().equals(group)).findFirst();
  }

  /** 从管理器提供的最新快照创建新记录，只更新组别。 */
  public PlayerData bind(PlayerData player) {
    return new PlayerData(
        player.uuid(), name(), player.existence(), player.fgBalance(), player.lastLogin());
  }
}
