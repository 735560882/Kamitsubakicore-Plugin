package com.kamitsubakicity.core.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MigrationManagerTest {
  @Test
  void createsBusinessTablesAndRecordsAllVersions() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      assertEquals(new MigrationManager.Result(0, 6), new MigrationManager(database).migrate());
      assertEquals(List.of(1, 2, 3, 4, 5, 6), versions(database));
      try (var connection = database.getConnection();
          var statement = connection.createStatement();
          var tables =
              statement.executeQuery(
                  "SELECT name FROM sqlite_schema WHERE type = 'table' ORDER BY name")) {
        var names = new ArrayList<String>();
        while (tables.next()) {
          names.add(tables.getString(1));
        }
        assertEquals(
            List.of(
                "blocks",
                "erosion_thresholds",
                "event_log",
                "fg_transactions",
                "players",
                "schema_version"),
            names);
      }
    }
  }

  @Test
  void repeatMigrationPreservesExistingRowsAndDefaults() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      var manager = new MigrationManager(database);
      manager.migrate();
      try (var connection = database.getConnection();
          var statement = connection.createStatement()) {
        statement.executeUpdate("INSERT INTO players (uuid, existence) VALUES ('player', 75)");
      }
      assertEquals(new MigrationManager.Result(6, 6), manager.migrate());
      assertEquals(List.of(1, 2, 3, 4, 5, 6), versions(database));
      try (var connection = database.getConnection();
          var statement = connection.createStatement();
          var rows =
              statement.executeQuery(
                  "SELECT covenant, fg_balance, existence FROM players WHERE uuid = 'player'")) {
        assertTrue(rows.next());
        assertEquals("unset", rows.getString(1));
        assertEquals(0, rows.getLong(2));
        assertEquals(75, rows.getInt(3));
      }
    }
  }

  @Test
  void upgradesFromVersionOneInNumericOrder() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      var scripts = MigrationManager.MIGRATIONS;
      assertEquals(
          new MigrationManager.Result(0, 1),
          new MigrationManager(database, scripts.subList(0, 1)).migrate());
      assertEquals(List.of(1), versions(database));
      assertEquals(
          new MigrationManager.Result(1, 4),
          new MigrationManager(
                  database, List.of(scripts.get(3), scripts.get(1), scripts.get(0), scripts.get(2)))
              .migrate());
      assertEquals(List.of(1, 2, 3, 4), versions(database));
    }
  }

  @Test
  void upgradingExistingBlocksDoesNotInventGrowthHistory() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      new MigrationManager(database, MigrationManager.MIGRATIONS.subList(0, 4)).migrate();
      try (var connection = database.getConnection();
          var statement = connection.createStatement()) {
        statement.executeUpdate("INSERT INTO blocks VALUES ('zero', 42.5, 5000000000, 123)");
      }
      assertEquals(new MigrationManager.Result(4, 6), new MigrationManager(database).migrate());
      try (var connection = database.getConnection();
          var statement = connection.createStatement();
          var rows = statement.executeQuery("SELECT * FROM blocks WHERE block_id = 'zero'")) {
        assertTrue(rows.next());
        assertEquals(42.5, rows.getDouble("erosion"));
        assertEquals(5_000_000_000L, rows.getLong("revival_fund"));
        assertEquals(123, rows.getLong("updated_at"));
        assertEquals(0, rows.getLong("last_growth_at"));
      }
    }
  }

  @Test
  void upgradingVersionFivePreservesGrowthAndDoesNotInventPendingEvents() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      new MigrationManager(database, MigrationManager.MIGRATIONS.subList(0, 5)).migrate();
      try (var connection = database.getConnection();
          var sql = connection.createStatement()) {
        sql.executeUpdate("INSERT INTO blocks VALUES ('zero', 80, 5000000000, 123, 100)");
        sql.executeUpdate("INSERT INTO event_log VALUES (1, 'zero', 'existing', 'ok', 123)");
      }
      assertEquals(new MigrationManager.Result(5, 6), new MigrationManager(database).migrate());
      try (var connection = database.getConnection();
          var sql = connection.createStatement();
          var row =
              sql.executeQuery(
                  "SELECT last_growth_at, revival_fund, (SELECT COUNT(*) FROM erosion_thresholds), "
                      + "(SELECT result FROM event_log WHERE id=1) FROM blocks WHERE block_id='zero'")) {
        assertTrue(row.next());
        assertEquals(100, row.getLong(1));
        assertEquals(5_000_000_000L, row.getLong(2));
        assertEquals(0, row.getInt(3));
        assertEquals("ok", row.getString(4));
      }
    }
  }

  @Test
  void failedMigrationRollsBackTablesAndVersionRecords() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      var scripts =
          List.of(
              MigrationManager.MIGRATIONS.getFirst(),
              new MigrationManager.Migration(2, "missing.sql"));
      var manager = new MigrationManager(database, scripts);
      assertThrows(SQLException.class, manager::migrate);
      assertEquals(List.of(), versions(database));
      assertEquals(new DatabaseManager.Status(true, 1), database.status());
    }
  }

  private static List<Integer> versions(DatabaseManager database) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.createStatement();
        var rows = statement.executeQuery("SELECT version FROM schema_version ORDER BY version")) {
      var versions = new ArrayList<Integer>();
      while (rows.next()) {
        versions.add(rows.getInt(1));
      }
      return versions;
    }
  }
}
