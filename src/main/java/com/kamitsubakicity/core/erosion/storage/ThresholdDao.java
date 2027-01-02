package com.kamitsubakicity.core.erosion.storage;

import com.kamitsubakicity.core.erosion.api.ThresholdState;
import com.kamitsubakicity.core.erosion.api.ThresholdState.Phase;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 只读运行中已加载的街区，使用库内最新值，覆盖基础增速为零或手动调值的街区。 */
public final class ThresholdDao {
  private ThresholdDao() {}

  public record Sample(String id, double erosion, ThresholdState state) {}

  public static List<Sample> read(Connection connection, Set<String> loaded, double threshold)
      throws SQLException {
    var samples = new ArrayList<Sample>();
    String sql =
        """
        SELECT b.block_id, b.erosion, t.pending_at, t.check_at, t.phase
        FROM blocks b LEFT JOIN erosion_thresholds t ON b.block_id = t.block_id
        WHERE b.erosion >= ? OR t.phase IS NOT NULL
        ORDER BY b.block_id
        """;
    try (var statement = connection.prepareStatement(sql)) {
      statement.setDouble(1, threshold);
      try (var rows = statement.executeQuery()) {
        while (rows.next()) {
          String id = rows.getString("block_id");
          if (!loaded.contains(id)) {
            continue;
          }
          var phase = rows.getString("phase");
          var state =
              phase == null
                  ? null
                  : new ThresholdState(
                      id,
                      rows.getLong("pending_at"),
                      rows.getLong("check_at"),
                      Phase.valueOf(phase));
          samples.add(new Sample(id, rows.getDouble("erosion"), state));
        }
      }
    }
    return samples;
  }

  public static void save(Connection connection, ThresholdState state) throws SQLException {
    String sql =
        """
        INSERT INTO erosion_thresholds(block_id, pending_at, check_at, phase)
        VALUES (?, ?, ?, ?)
        ON CONFLICT(block_id) DO UPDATE SET phase = excluded.phase
        """;
    try (var statement = connection.prepareStatement(sql)) {
      statement.setString(1, state.blockId());
      statement.setLong(2, state.pendingAt());
      statement.setLong(3, state.checkAt());
      statement.setString(4, state.phase().name());
      statement.executeUpdate();
    }
  }

  public static void clear(Connection connection, String id) throws SQLException {
    try (var statement =
        connection.prepareStatement("DELETE FROM erosion_thresholds WHERE block_id = ?")) {
      statement.setString(1, id);
      statement.executeUpdate();
    }
  }
}
