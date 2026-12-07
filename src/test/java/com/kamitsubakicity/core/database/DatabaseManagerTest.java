package com.kamitsubakicity.core.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class DatabaseManagerTest {
  @Test
  void opensAndInitializesInMemoryDatabase() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      assertEquals(new DatabaseManager.Status(true, 1), database.status());

      try (var connection = database.getConnection();
          var statement = connection.createStatement();
          var rows = statement.executeQuery("SELECT COUNT(version) FROM schema_version")) {
        assertTrue(rows.next());
        assertEquals(0, rows.getInt(1));
      }
    }
  }

  @Test
  void openingAgainPreservesDataAndStatusCountsOnlyUserTables() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      database.open();
      try (var connection = database.getConnection();
          var statement = connection.createStatement()) {
        statement.executeUpdate("CREATE TABLE sample (id INTEGER PRIMARY KEY AUTOINCREMENT)");
        statement.executeUpdate("CREATE VIEW sample_view AS SELECT id FROM sample");
        statement.executeUpdate("INSERT INTO schema_version (version) VALUES (1)");
      }

      database.open();
      assertEquals(new DatabaseManager.Status(true, 2), database.status());
      try (var connection = database.getConnection();
          var statement = connection.createStatement();
          var rows = statement.executeQuery("SELECT version FROM schema_version")) {
        assertTrue(rows.next());
        assertEquals(1, rows.getInt(1));
      }
    }
  }

  @Test
  void closesPoolAndCanOpenNewInMemoryDatabase() throws SQLException {
    try (var database = new DatabaseManager("jdbc:sqlite::memory:")) {
      assertEquals(new DatabaseManager.Status(false, 0), database.status());

      database.open();
      try (var connection = database.getConnection();
          var statement = connection.createStatement()) {
        statement.executeUpdate("CREATE TABLE sample (id INTEGER PRIMARY KEY)");
      }
      assertEquals(new DatabaseManager.Status(true, 2), database.status());

      database.close();
      database.close();
      assertEquals(new DatabaseManager.Status(false, 0), database.status());
      assertThrows(SQLException.class, database::getConnection);
      database.open();
      assertEquals(new DatabaseManager.Status(true, 1), database.status());
    }
  }
}
