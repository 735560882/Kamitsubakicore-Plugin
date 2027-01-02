package com.kamitsubakicity.core.database;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;

/** 按版本执行插件自带的 SQLite 迁移脚本。 */
public final class MigrationManager {
  static final List<Migration> MIGRATIONS =
      List.of(
          new Migration(1, "V001__players.sql"),
          new Migration(2, "V002__blocks.sql"),
          new Migration(3, "V003__fg_transactions.sql"),
          new Migration(4, "V004__event_log.sql"),
          new Migration(5, "V005__block_growth.sql"),
          new Migration(6, "V006__erosion_thresholds.sql"));

  private final DatabaseManager database;
  private final List<Migration> migrations;

  public MigrationManager(DatabaseManager database) {
    this(database, MIGRATIONS);
  }

  MigrationManager(DatabaseManager database, List<Migration> migrations) {
    this.database = database;
    this.migrations =
        migrations.stream().sorted(Comparator.comparingInt(Migration::version)).toList();
    for (int i = 0; i < this.migrations.size(); i++) {
      if (this.migrations.get(i).version() != i + 1) {
        throw new IllegalArgumentException("迁移版本必须从 1 开始连续且唯一");
      }
    }
  }

  public synchronized Result migrate() throws SQLException {
    try (var connection = database.getConnection()) {
      connection.setAutoCommit(false);
      try {
        int previous = readVersion(connection);
        if (previous > migrations.size()) {
          throw new SQLException("数据库版本 " + previous + " 高于当前插件支持的版本 " + migrations.size());
        }
        int current = previous;
        try (var ddl = connection.createStatement();
            var record =
                connection.prepareStatement("INSERT INTO schema_version (version) VALUES (?)")) {
          for (var migration : migrations.subList(previous, migrations.size())) {
            // 一个脚本只包含一条 DDL，不按分号拆分 SQL。
            ddl.executeUpdate(loadScript(migration));
            record.setInt(1, migration.version());
            record.executeUpdate();
            current = migration.version();
          }
        }
        connection.commit();
        return new Result(previous, current);
      } catch (SQLException | RuntimeException error) {
        try {
          connection.rollback();
        } catch (SQLException rollbackError) {
          error.addSuppressed(rollbackError);
        }
        throw error;
      }
    }
  }

  private static int readVersion(Connection connection) throws SQLException {
    int version = 0;
    try (var statement = connection.createStatement();
        var rows = statement.executeQuery("SELECT version FROM schema_version ORDER BY version")) {
      while (rows.next()) {
        if (rows.getLong(1) != (long) version + 1) {
          throw new SQLException("schema_version 表中的版本历史不连续");
        }
        version++;
      }
    }
    return version;
  }

  private static String loadScript(Migration migration) throws SQLException {
    String path = "/db/migration/" + migration.filename();
    try (var input = MigrationManager.class.getResourceAsStream(path)) {
      if (input == null) {
        throw new SQLException("缺少迁移脚本：" + path);
      }
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException error) {
      throw new SQLException("无法读取迁移脚本：" + path, error);
    }
  }

  record Migration(int version, String filename) {}

  public record Result(int previousVersion, int currentVersion) {}
}
