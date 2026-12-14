package com.kamitsubakicity.core.player.storage;

import com.kamitsubakicity.core.database.DatabaseManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

public final class PlayerDao {
  private final DatabaseManager database;

  public PlayerDao(DatabaseManager database) {
    this.database = database;
  }

  public void insert(PlayerData player) throws SQLException {
    String sql =
        """
        INSERT INTO players (covenant, existence, fg_balance, last_login, uuid)
        VALUES (?, ?, ?, ?, ?)
        """;
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, player);
      statement.executeUpdate();
    }
  }

  public boolean update(PlayerData player) throws SQLException {
    String sql =
        """
        UPDATE players SET covenant = ?, existence = ?, fg_balance = ?, last_login = ?
        WHERE uuid = ?
        """;
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, player);
      return statement.executeUpdate() == 1;
    }
  }

  private static void bind(PreparedStatement statement, PlayerData player) throws SQLException {
    statement.setString(1, player.covenant());
    statement.setInt(2, player.existence());
    statement.setLong(3, player.fgBalance());
    statement.setObject(4, player.lastLogin());
    statement.setString(5, player.uuid().toString());
  }

  public Optional<PlayerData> query(UUID uuid) throws SQLException {
    String sql = "SELECT covenant, existence, fg_balance, last_login FROM players WHERE uuid = ?";
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      statement.setString(1, uuid.toString());
      try (var rows = statement.executeQuery()) {
        if (!rows.next()) {
          return Optional.empty();
        }
        Long lastLogin = rows.getLong("last_login");
        if (rows.wasNull()) {
          lastLogin = null;
        }
        return Optional.of(
            new PlayerData(
                uuid,
                rows.getString("covenant"),
                rows.getInt("existence"),
                rows.getLong("fg_balance"),
                lastLogin));
      }
    }
  }

  public boolean delete(UUID uuid) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement("DELETE FROM players WHERE uuid = ?")) {
      statement.setString(1, uuid.toString());
      return statement.executeUpdate() == 1;
    }
  }

  /** lastLogin 为 Unix 毫秒时间戳，允许为空。 */
  public record PlayerData(
      UUID uuid, String covenant, int existence, long fgBalance, Long lastLogin) {}
}
