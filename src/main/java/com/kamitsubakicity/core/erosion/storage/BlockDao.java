package com.kamitsubakicity.core.erosion.storage;

import com.kamitsubakicity.core.database.DatabaseManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Optional;

public final class BlockDao {
  private final DatabaseManager database;

  public BlockDao(DatabaseManager database) {
    this.database = database;
  }

  public void insert(BlockData block) throws SQLException {
    String sql =
        """
        INSERT INTO blocks (erosion, revival_fund, updated_at, block_id)
        VALUES (?, ?, ?, ?)
        """;
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, block);
      statement.executeUpdate();
    }
  }

  public boolean update(BlockData block) throws SQLException {
    String sql =
        "UPDATE blocks SET erosion = ?, revival_fund = ?, updated_at = ? WHERE block_id = ?";
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, block);
      return statement.executeUpdate() == 1;
    }
  }

  private static void bind(PreparedStatement statement, BlockData block) throws SQLException {
    statement.setDouble(1, block.erosion());
    statement.setLong(2, block.revivalFund());
    statement.setLong(3, block.updatedAt());
    statement.setString(4, block.blockId());
  }

  public Optional<BlockData> query(String blockId) throws SQLException {
    String sql = "SELECT erosion, revival_fund, updated_at FROM blocks WHERE block_id = ?";
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      statement.setString(1, blockId);
      try (var rows = statement.executeQuery()) {
        if (!rows.next()) {
          return Optional.empty();
        }
        return Optional.of(
            new BlockData(
                blockId,
                rows.getDouble("erosion"),
                rows.getLong("revival_fund"),
                rows.getLong("updated_at")));
      }
    }
  }

  public boolean delete(String blockId) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement("DELETE FROM blocks WHERE block_id = ?")) {
      statement.setString(1, blockId);
      return statement.executeUpdate() == 1;
    }
  }

  public record BlockData(String blockId, double erosion, long revivalFund, long updatedAt) {}
}
