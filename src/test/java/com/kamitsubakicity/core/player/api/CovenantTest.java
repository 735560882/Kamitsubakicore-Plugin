package com.kamitsubakicity.core.player.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CovenantTest {
  @ParameterizedTest
  @ValueSource(strings = {"A", "B", "C", "D", "E"})
  void bindingOnlyChangesCovenant(String group) {
    var covenant = Covenant.parse(group).orElseThrow();
    var uuid = UUID.randomUUID();
    var player = new PlayerData(uuid, "unset", 37, 5_000_000_000L, null);
    assertEquals(new PlayerData(uuid, group, 37, 5_000_000_000L, null), covenant.bind(player));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"a", "F", "AA", " A", "A ", "unset", "可", "裏", "羽", "星", "狐"})
  void rejectsInvalidGroups(String group) {
    assertTrue(Covenant.parse(group).isEmpty());
  }
}
