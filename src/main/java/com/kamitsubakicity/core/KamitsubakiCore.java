package com.kamitsubakicity.core;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.Objects;
import java.util.logging.Level;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public class KamitsubakiCore extends JavaPlugin {
  private DatabaseManager database;
  private MigrationManager migrations;

  @Override
  public void onEnable() {
    var dataDirectory = getDataFolder().toPath().toAbsolutePath();
    try {
      Files.createDirectories(dataDirectory);
      database = new DatabaseManager("jdbc:sqlite:" + dataDirectory.resolve("kamitsubaki.db"));
      database.open();
      migrations = new MigrationManager(database);
      var migration = migrations.migrate();
      getLogger().info("数据库迁移版本：" + migration.currentVersion());
    } catch (IOException | SQLException | RuntimeException e) {
      getLogger().log(Level.SEVERE, "数据库初始化失败", e);
      getServer().getPluginManager().disablePlugin(this);
      return;
    }

    getLogger().info("数据库已连接");
    Objects.requireNonNull(getCommand("kamitsubaki"))
        .setExecutor(
            (sender, command, label, args) -> {
              if (args.length != 2 || !args[0].equalsIgnoreCase("db")) {
                return false;
              }
              if (args[1].equalsIgnoreCase("status")) {
                showDatabaseStatus(sender);
                return true;
              }
              if (args[1].equalsIgnoreCase("migrate")) {
                migrateDatabase(sender);
                return true;
              }
              return false;
            });
  }

  private void migrateDatabase(CommandSender sender) {
    try {
      var result = migrations.migrate();
      String message =
          result.previousVersion() == result.currentVersion()
              ? "数据库已是最新版本：" + result.currentVersion()
              : "数据库迁移完成：" + result.previousVersion() + " → " + result.currentVersion();
      getLogger().info("手动迁移 [" + sender.getName() + "]：" + message);
      sender.sendMessage(message);
    } catch (SQLException e) {
      getLogger().log(Level.WARNING, "数据库迁移失败 [" + sender.getName() + "]", e);
      sender.sendMessage("数据库迁移失败，请查看服务器日志");
    }
  }

  private void showDatabaseStatus(CommandSender sender) {
    try {
      var status = database.status();
      sender.sendMessage(
          "数据库状态：" + (status.connected() ? "已连接" : "未连接") + "，表数量：" + status.tableCount());
    } catch (SQLException e) {
      getLogger().log(Level.WARNING, "查询数据库状态失败", e);
      sender.sendMessage("数据库状态：连接异常，表数量：未知");
    }
  }

  @Override
  public void onDisable() {
    if (database != null) {
      database.close();
    }
  }
}
