package com.kamitsubakicity.core.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import org.sqlite.SQLiteDataSource;

public final class DatabaseManager implements AutoCloseable {
  private final String jdbcUrl;
  private HikariDataSource pool;

  public DatabaseManager(String jdbcUrl) {
    this.jdbcUrl = jdbcUrl;
  }

  public synchronized void open() throws SQLException {
    if (pool != null) {
      return;
    }

    SQLiteDataSource sqlite = new SQLiteDataSource();
    sqlite.setUrl(jdbcUrl);

    HikariConfig config = new HikariConfig();
    config.setDataSource(sqlite);
    config.setPoolName("KamitsubakiCore-SQLite");
    // SQLite 同一时间只有一个写入者，单连接也能保留内存库的数据。
    config.setMaximumPoolSize(1);
    config.setMaxLifetime(0);

    HikariDataSource candidate = new HikariDataSource(config);
    try {
      try (Connection connection = candidate.getConnection();
          Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            "CREATE TABLE IF NOT EXISTS schema_version (version INTEGER PRIMARY KEY)");
      }
      pool = candidate;
    } finally {
      if (pool != candidate) {
        candidate.close();
      }
    }
  }

  public synchronized Connection getConnection() throws SQLException {
    if (pool == null) {
      throw new SQLException("数据库连接池未打开");
    }
    return pool.getConnection();
  }

  public synchronized Status status() throws SQLException {
    if (pool == null) {
      return new Status(false, 0);
    }
    try (Connection connection = getConnection();
        Statement statement = connection.createStatement();
        var tables =
            statement.executeQuery(
                "SELECT COUNT(*) FROM main.sqlite_schema WHERE type = 'table' AND name NOT GLOB 'sqlite_*'")) {
      tables.next();
      return new Status(true, tables.getInt(1));
    }
  }

  @Override
  public synchronized void close() {
    if (pool != null) {
      pool.close();
      pool = null;
    }
  }

  public record Status(boolean connected, int tableCount) {}
}
