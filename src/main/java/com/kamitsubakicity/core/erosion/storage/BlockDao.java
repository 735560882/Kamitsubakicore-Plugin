package com.kamitsubakicity.core.erosion.storage;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.api.BlockData;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class BlockDao {
  private final DatabaseManager database;

  public BlockDao(DatabaseManager database) {
    this.database = database;
  }

  /** 只改侵蚀度和更新时间，避免覆盖其他业务字段。由调用方提交事务。 */
  public static void setErosion(Connection connection, String id, double erosion, long now)
      throws SQLException {
    try (var statement =
        connection.prepareStatement(
            "UPDATE blocks SET erosion = ?, updated_at = ? WHERE block_id = ?")) {
      statement.setDouble(1, erosion);
      statement.setLong(2, now);
      statement.setString(3, id);
      if (statement.executeUpdate() != 1) {
        throw new SQLException("街区记录不存在：" + id);
      }
    }
  }

  public void insert(BlockData block) throws SQLException {
    String sql =
        """
        INSERT INTO blocks (erosion, revival_fund, updated_at, last_growth_at, block_id)
        VALUES (?, ?, ?, ?, ?)
        """;
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, block);
      statement.executeUpdate();
    }
  }

  public boolean update(BlockData block) throws SQLException {
    String sql =
        "UPDATE blocks SET erosion = ?, revival_fund = ?, updated_at = ?, last_growth_at = ? WHERE block_id = ?";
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
    statement.setLong(4, block.lastGrowthAt());
    statement.setString(5, block.blockId());
  }

  public Optional<BlockData> query(String blockId) throws SQLException {
    try (var connection = database.getConnection()) {
      return query(connection, blockId);
    }
  }

  public static Optional<BlockData> query(Connection connection, String blockId)
      throws SQLException {
    String sql =
        "SELECT erosion, revival_fund, updated_at, last_growth_at FROM blocks WHERE block_id = ?";
    try (var statement = connection.prepareStatement(sql)) {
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
                rows.getLong("updated_at"),
                rows.getLong("last_growth_at")));
      }
    }
  }

  /** 在同一事务中基于库内最新值累加，不回写缓存中的基金。提交成功后才返回本轮新状态。 */
  public Map<String, BlockData> addErosion(Map<String, Double> increments, long now)
      throws SQLException {
    String sql =
        """
        UPDATE blocks SET
          erosion = erosion + ?1,
          updated_at = CASE WHEN erosion + ?1 > erosion THEN ?2 ELSE updated_at END,
          last_growth_at = CASE WHEN erosion + ?1 > erosion THEN ?2 ELSE last_growth_at END
        WHERE block_id = ?3
        RETURNING erosion, revival_fund, updated_at, last_growth_at
        """;
    var updated = new HashMap<String, BlockData>();
    try (var connection = database.getConnection()) {
      connection.setAutoCommit(false);
      try (var statement = connection.prepareStatement(sql)) {
        for (var entry : increments.entrySet()) {
          var id = entry.getKey();
          double amount = entry.getValue();
          if (!Double.isFinite(amount) || amount <= 0) {
            throw new IllegalArgumentException("侵蚀度增量必须是有限正数：" + id);
          }
          statement.setDouble(1, amount);
          statement.setLong(2, now);
          statement.setString(3, id);
          try (var rows = statement.executeQuery()) {
            if (!rows.next() || !Double.isFinite(rows.getDouble(1))) {
              throw new SQLException("街区不存在或侵蚀度溢出：" + id);
            }
            updated.put(
                id,
                new BlockData(
                    id, rows.getDouble(1), rows.getLong(2), rows.getLong(3), rows.getLong(4)));
          }
        }
        connection.commit();
      } catch (SQLException | RuntimeException error) {
        connection.rollback();
        throw error;
      }
    }
    return updated;
  }

  public boolean delete(String blockId) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement("DELETE FROM blocks WHERE block_id = ?")) {
      statement.setString(1, blockId);
      return statement.executeUpdate() == 1;
    }
  }
}
