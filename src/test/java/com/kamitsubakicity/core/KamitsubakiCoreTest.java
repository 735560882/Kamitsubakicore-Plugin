package com.kamitsubakicity.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import be.seeseemelk.mockbukkit.MockBukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class KamitsubakiCoreTest {
  @AfterEach
  void stopServer() {
    MockBukkit.unmock();
  }

  @Test
  void reportsDatabaseStatusThroughRegisteredCommand() {
    var server = MockBukkit.mock();
    var plugin = MockBukkit.load(KamitsubakiCore.class);
    assertTrue(plugin.isEnabled());

    var result = server.executeConsole("kamitsubaki", "db", "status");
    result.assertSucceeded();
    result.assertResponse("数据库状态：已连接，表数量：5");

    var migration = server.executeConsole("kamitsubaki", "db", "migrate");
    migration.assertSucceeded();
    migration.assertResponse("数据库已是最新版本：4");
  }
}
