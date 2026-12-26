package com.kamitsubakicity.core.erosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BlockRegistryTest {
  private final DatabaseManager database = new DatabaseManager("jdbc:sqlite::memory:");
  private final YamlConfiguration config = new YamlConfiguration();
  private final List<String> warnings = new ArrayList<>();

  @BeforeEach
  void start() throws Exception {
    database.open();
    new MigrationManager(database).migrate();
    config.loadFromString(
        """
        blocks:
          zero: {display-name: 零番街, world: city, region: district_0, base-rate: 0.25}
          east: {display-name: 东街, world: city, region: district_e, base-rate: 0}
        """);
  }

  @AfterEach
  void stop() {
    database.close();
  }

  @Test
  void loadsInConfigOrderAndInitializesOnlyNewBlocks() throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.createStatement()) {
      statement.execute(
          "INSERT INTO blocks (block_id, erosion, revival_fund, updated_at)"
              + " VALUES ('east', 42.5, 5000000000, 123)");
    }
    var registry = BlockRegistry.load(config, database, (world, region) -> true, warnings::add);
    assertTrue(warnings.isEmpty());
    assertEquals(2, registry.blocks().size());
    var zero = registry.blocks().getFirst();
    assertEquals("zero", zero.id());
    assertEquals("零番街", zero.displayName());
    assertEquals("city", zero.world());
    assertEquals("district_0", zero.region());
    assertEquals(0.25, zero.baseRate());
    assertEquals("zero", zero.data().blockId());
    assertEquals(0, zero.data().erosion());
    assertEquals(0, zero.data().revivalFund());
    var east = registry.blocks().getLast();
    assertEquals(0, east.baseRate());
    assertEquals(new BlockData("east", 42.5, 5_000_000_000L, 123), east.data());
    assertEquals(List.of(east.data(), zero.data()), storedBlocks());
  }

  @Test
  void warnsAndSkipsMissingRegionBeforeCreatingItsRow() throws SQLException {
    var registry =
        BlockRegistry.load(
            config,
            database,
            (world, region) -> world.equals("city") && region.equals("district_e"),
            warnings::add);
    assertTrue(warnings.stream().anyMatch(s -> s.contains("zero") && s.contains("district_0")));
    assertEquals(1, registry.blocks().size());
    var east = registry.blocks().getFirst();
    assertEquals("east", east.id());
    assertEquals(List.of(east.data()), storedBlocks());
  }

  @Test
  void badEntriesDoNotPreventLoadingValidNeighbors() throws Exception {
    config.loadFromString(
        """
        blocks:
          blank: {display-name: ' ', world: city, region: a, base-rate: 1}
          missing: {display-name: 西街, world: city, base-rate: 1}
          negative: {display-name: 东街, world: city, region: b, base-rate: -1}
          infinite: {display-name: 南街, world: city, region: c, base-rate: .inf}
          zero: {display-name: 零番街, world: city, region: district_0, base-rate: 1}
        """);
    var registry = BlockRegistry.load(config, database, (world, region) -> true, warnings::add);
    assertEquals(1, registry.blocks().size());
    var zero = registry.blocks().getFirst();
    assertEquals("zero", zero.id());
    assertEquals(List.of(zero.data()), storedBlocks());
    assertFalse(warnings.isEmpty());
  }

  private List<BlockData> storedBlocks() throws SQLException {
    var blocks = new ArrayList<BlockData>();
    try (var connection = database.getConnection();
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                "SELECT block_id, erosion, revival_fund, updated_at FROM blocks ORDER BY block_id")) {
      while (rows.next()) {
        blocks.add(
            new BlockData(rows.getString(1), rows.getDouble(2), rows.getLong(3), rows.getLong(4)));
      }
    }
    return blocks;
  }
}
