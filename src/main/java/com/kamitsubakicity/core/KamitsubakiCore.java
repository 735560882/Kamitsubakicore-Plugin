package com.kamitsubakicity.core;

import com.kamitsubakicity.core.database.DatabaseManager;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.Objects;
import java.util.logging.Level;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public class KamitsubakiCore extends JavaPlugin {
  private DatabaseManager database;

  @Override
  public void onEnable() {
    var dataDirectory = getDataFolder().toPath().toAbsolutePath();
    try {
      Files.createDirectories(dataDirectory);
      database = new DatabaseManager("jdbc:sqlite:" + dataDirectory.resolve("kamitsubaki.db"));
      database.open();
    } catch (IOException | SQLException | RuntimeException e) {
      getLogger().log(Level.SEVERE, "数据库初始化失败", e);
      getServer().getPluginManager().disablePlugin(this);
      return;
    }

    getLogger().info("数据库已连接");
    Objects.requireNonNull(getCommand("kamitsubaki"))
        .setExecutor(
            (sender, command, label, args) -> {
              if (args.length != 2
                  || !args[0].equalsIgnoreCase("db")
                  || !args[1].equalsIgnoreCase("status")) {
                return false;
              }
              showDatabaseStatus(sender);
              return true;
            });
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
