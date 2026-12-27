package com.kamitsubakicity.core.event.storage;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.event.api.Entry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Optional;

public final class EventLogDao {
  private final DatabaseManager database;

  public EventLogDao(DatabaseManager database) {
    this.database = database;
  }

  /** 返回 SQLite 为本条日志分配的主键。 */
  public long insert(Entry entry) throws SQLException {
    try (var connection = database.getConnection()) {
      return insert(connection, entry);
    }
  }

  public static long insert(Connection connection, Entry entry) throws SQLException {
    String sql =
        """
        INSERT INTO event_log (block_id, type, result, created_at)
        VALUES (?, ?, ?, ?) RETURNING id
        """;
    try (var statement = connection.prepareStatement(sql)) {
      bind(statement, entry);
      try (var rows = statement.executeQuery()) {
        if (!rows.next()) {
          throw new SQLException("插入事件日志后未返回日志 ID");
        }
        return rows.getLong("id");
      }
    }
  }

  public boolean update(long id, Entry entry) throws SQLException {
    String sql =
        "UPDATE event_log SET block_id = ?, type = ?, result = ?, created_at = ? WHERE id = ?";
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, entry);
      statement.setLong(5, id);
      return statement.executeUpdate() == 1;
    }
  }

  private static void bind(PreparedStatement statement, Entry entry) throws SQLException {
    statement.setString(1, entry.blockId());
    statement.setString(2, entry.type());
    statement.setString(3, entry.result());
    statement.setLong(4, entry.createdAt());
  }

  public Optional<Entry> query(long id) throws SQLException {
    String sql = "SELECT block_id, type, result, created_at FROM event_log WHERE id = ?";
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      statement.setLong(1, id);
      try (var rows = statement.executeQuery()) {
        if (!rows.next()) {
          return Optional.empty();
        }
        return Optional.of(
            new Entry(
                rows.getString("block_id"),
                rows.getString("type"),
                rows.getString("result"),
                rows.getLong("created_at")));
      }
    }
  }

  public boolean delete(long id) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement("DELETE FROM event_log WHERE id = ?")) {
      statement.setLong(1, id);
      return statement.executeUpdate() == 1;
    }
  }
}
