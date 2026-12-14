package com.kamitsubakicity.core.economy.storage;

import com.kamitsubakicity.core.database.DatabaseManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

public final class FgTransactionDao {
  private final DatabaseManager database;

  public FgTransactionDao(DatabaseManager database) {
    this.database = database;
  }

  /** 返回 SQLite 为本笔交易分配的主键。 */
  public long insert(Transaction transaction) throws SQLException {
    String sql =
        """
        INSERT INTO fg_transactions (sender_uuid, receiver_uuid, amount, tax, created_at)
        VALUES (?, ?, ?, ?, ?) RETURNING id
        """;
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, transaction);
      try (var rows = statement.executeQuery()) {
        if (!rows.next()) {
          throw new SQLException("插入交易后未返回交易 ID");
        }
        return rows.getLong("id");
      }
    }
  }

  public boolean update(long id, Transaction transaction) throws SQLException {
    String sql =
        """
        UPDATE fg_transactions
        SET sender_uuid = ?, receiver_uuid = ?, amount = ?, tax = ?, created_at = ?
        WHERE id = ?
        """;
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      bind(statement, transaction);
      statement.setLong(6, id);
      return statement.executeUpdate() == 1;
    }
  }

  private static void bind(PreparedStatement statement, Transaction transaction)
      throws SQLException {
    statement.setString(1, transaction.senderUuid().toString());
    statement.setString(2, transaction.receiverUuid().toString());
    statement.setLong(3, transaction.amount());
    statement.setLong(4, transaction.tax());
    statement.setLong(5, transaction.createdAt());
  }

  public Optional<Transaction> query(long id) throws SQLException {
    String sql =
        """
        SELECT sender_uuid, receiver_uuid, amount, tax, created_at
        FROM fg_transactions WHERE id = ?
        """;
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement(sql)) {
      statement.setLong(1, id);
      try (var rows = statement.executeQuery()) {
        if (!rows.next()) {
          return Optional.empty();
        }
        return Optional.of(
            new Transaction(
                UUID.fromString(rows.getString("sender_uuid")),
                UUID.fromString(rows.getString("receiver_uuid")),
                rows.getLong("amount"),
                rows.getLong("tax"),
                rows.getLong("created_at")));
      }
    }
  }

  public boolean delete(long id) throws SQLException {
    try (var connection = database.getConnection();
        var statement = connection.prepareStatement("DELETE FROM fg_transactions WHERE id = ?")) {
      statement.setLong(1, id);
      return statement.executeUpdate() == 1;
    }
  }

  public record Transaction(
      UUID senderUuid, UUID receiverUuid, long amount, long tax, long createdAt) {}
}
