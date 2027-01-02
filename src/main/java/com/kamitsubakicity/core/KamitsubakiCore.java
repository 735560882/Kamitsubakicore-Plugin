package com.kamitsubakicity.core;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.command.BlockCommand;
import com.kamitsubakicity.core.erosion.service.ErosionTicker;
import com.kamitsubakicity.core.erosion.service.ThresholdTicker;
import com.kamitsubakicity.core.event.command.EventCommand;
import com.kamitsubakicity.core.player.api.Covenant;
import com.kamitsubakicity.core.player.api.ExistenceDepletedEvent;
import com.kamitsubakicity.core.player.api.ExistenceManager;
import com.kamitsubakicity.core.player.api.PlayerDataManager;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public class KamitsubakiCore extends JavaPlugin implements Listener {
  private DatabaseManager database;
  private MigrationManager migrations;
  private PlayerDataManager players;
  private ExistenceManager existence;
  private ErosionTicker erosion;
  private ThresholdTicker thresholds;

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
      erosion = new ErosionTicker(this, database, BlockRegistry.load(this, database));
      thresholds = new ThresholdTicker(this, database, erosion);
    } catch (IOException | SQLException | RuntimeException e) {
      getLogger().log(Level.SEVERE, "数据库或街区初始化失败", e);
      getServer().getPluginManager().disablePlugin(this);
      return;
    }

    getLogger().info("数据库已连接");
    getServer()
        .getServicesManager()
        .register(BlockRegistry.Provider.class, erosion, this, ServicePriority.Normal);
    players = PlayerDataManager.create(database, getLogger());
    var logger = getLogger();
    existence =
        ExistenceManager.create(
            players,
            uuid -> {
              logger.info("存在值归零：" + uuid);
              onMainThread(
                  () -> getServer().getPluginManager().callEvent(new ExistenceDepletedEvent(uuid)));
            });
    getServer().getPluginManager().registerEvents(this, this);
    getServer().getOnlinePlayers().forEach(this::loadPlayer);
    registerCommands();
  }

  private void registerCommands() {
    Map<String, BiConsumer<CommandSender, String[]>> commands =
        Map.of(
            "event", new EventCommand(thresholds::pending, thresholds.minimum())::execute,
            "player", this::showPlayerInfo,
            "existence", this::handleExistence,
            "block", new BlockCommand(erosion)::execute,
            "covenant", adminOnly(this::bindCovenant),
            "db", adminOnly(this::handleDatabase));
    Objects.requireNonNull(getCommand("kamitsubaki"))
        .setExecutor(
            (sender, command, label, args) -> {
              var handler =
                  args.length == 0 ? null : commands.get(args[0].toLowerCase(Locale.ROOT));
              if (handler == null) {
                return false;
              }
              handler.accept(sender, args);
              return true;
            });
  }

  private static BiConsumer<CommandSender, String[]> adminOnly(
      BiConsumer<CommandSender, String[]> handler) {
    return (sender, args) -> {
      if (sender.hasPermission("kamitsubaki.admin")) {
        handler.accept(sender, args);
      } else {
        sender.sendMessage("你没有权限执行此命令");
      }
    };
  }

  public PlayerDataManager getPlayerDataManager() {
    return players;
  }

  public ExistenceManager getExistenceManager() {
    return existence;
  }

  @EventHandler
  public void onJoin(PlayerJoinEvent event) {
    loadPlayer(event.getPlayer());
  }

  @EventHandler
  public void onQuit(PlayerQuitEvent event) {
    players.unloadPlayerData(event.getPlayer().getUniqueId());
  }

  private void loadPlayer(Player player) {
    var uuid = player.getUniqueId();
    players
        .loadPlayerData(uuid)
        .whenComplete(
            (ignored, error) -> {
              if (error != null) {
                onMainThread(
                    () -> {
                      if (getServer().getPlayer(uuid) == player) {
                        player.sendMessage("玩家数据加载失败，请重新进服或联系管理员");
                      }
                    });
              }
            });
  }

  private void onMainThread(Runnable task) {
    try {
      getServer().getScheduler().runTask(this, task);
    } catch (IllegalPluginAccessException e) {
      // 插件停用后不能再调度玩家提示，持久化结果已由后台任务记录。
      if (isEnabled()) {
        throw e;
      }
    }
  }

  private void handleExistence(CommandSender sender, String[] args) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage("请在游戏中操作自己的存在值");
      return;
    }
    var uuid = player.getUniqueId();
    if (args.length == 2 && args[1].equalsIgnoreCase("get")) {
      var value = existence.getExistence(uuid);
      player.sendMessage(value.isPresent() ? "存在值：" + value.getAsInt() : "玩家数据尚未加载，请稍后再试");
      return;
    }
    if (args.length != 3 || !args[1].equalsIgnoreCase("set")) {
      player.sendMessage("用法：/kamitsubaki existence get | set <0–100>");
      return;
    }
    if (!player.hasPermission("kamitsubaki.admin")) {
      player.sendMessage("你没有权限执行此命令");
      return;
    }
    int value;
    try {
      value = Integer.parseInt(args[2]);
    } catch (NumberFormatException e) {
      player.sendMessage("存在值必须是 0–100 之间的整数");
      return;
    }
    if (!ExistenceManager.isValid(value)) {
      player.sendMessage("存在值必须是 0–100 之间的整数");
      return;
    }
    if (!players.isLoaded(uuid)) {
      player.sendMessage("玩家数据尚未加载，请稍后再试");
      return;
    }
    String actor = player.getName() + "/" + uuid;
    var logger = getLogger();
    existence
        .setExistence(uuid, value)
        .whenComplete(
            (previous, failure) -> {
              if (failure == null) {
                logger.info("设置存在值 [" + actor + "]：" + previous + " → " + value);
              } else {
                logger.warning("设置存在值失败 [" + actor + "]：" + value);
              }
              onMainThread(
                  () -> {
                    if (getServer().getPlayer(uuid) == player) {
                      player.sendMessage(failure == null ? "已设置存在值：" + value : "设置存在值失败，请稍后再试");
                    }
                  });
            });
  }

  private void showPlayerInfo(CommandSender sender, String[] args) {
    if (args.length != 2 || !args[1].equalsIgnoreCase("info")) {
      sender.sendMessage("用法：/kamitsubaki player info");
      return;
    }
    if (!(sender instanceof Player player)) {
      sender.sendMessage("请在游戏中查询自己的玩家数据");
      return;
    }
    var data = players.getPlayerData(player.getUniqueId());
    if (data.isEmpty()) {
      sender.sendMessage("玩家数据尚未加载，请稍后再试");
      return;
    }
    var snapshot = data.get();
    sender.sendMessage(
        "组别："
            + snapshot.covenant()
            + "，存在值："
            + snapshot.existence()
            + "，fG 余额："
            + snapshot.fgBalance());
  }

  private void bindCovenant(CommandSender sender, String[] args) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage("请在游戏内为自己绑定盟约");
      return;
    }
    if (args.length != 3 || !args[1].equalsIgnoreCase("set")) {
      sender.sendMessage("用法：/kamitsubaki covenant set <A|B|C|D|E>");
      return;
    }
    var group = Covenant.parse(args[2]);
    if (group.isEmpty()) {
      sender.sendMessage("无效组别，请选择 A、B、C、D 或 E");
      return;
    }
    var uuid = player.getUniqueId();
    if (!players.isLoaded(uuid)) {
      sender.sendMessage("玩家数据尚未加载，请稍后再试");
      return;
    }

    var covenant = group.orElseThrow();
    String actor = player.getName() + "/" + uuid;
    var logger = getLogger();
    players
        .updatePlayerData(uuid, covenant::bind)
        .whenComplete(
            (previous, failure) -> {
              if (failure == null) {
                logger.info("盟约绑定 [" + actor + "]：" + previous.covenant() + " → " + covenant);
              } else {
                logger.warning("盟约绑定失败 [" + actor + "]：" + covenant);
              }
              onMainThread(
                  () -> {
                    if (getServer().getPlayer(uuid) == player) {
                      player.sendMessage(failure == null ? "已绑定盟约：" + covenant : "盟约绑定失败，请稍后再试");
                    }
                  });
            });
  }

  private void handleDatabase(CommandSender sender, String[] args) {
    if (args.length == 2 && args[1].equalsIgnoreCase("status")) {
      showDatabaseStatus(sender);
    } else if (args.length == 2 && args[1].equalsIgnoreCase("migrate")) {
      migrateDatabase(sender);
    } else {
      sender.sendMessage("用法：/kamitsubaki db <status|migrate>");
    }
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
    if (thresholds != null) {
      thresholds.close();
    }
    if (erosion != null) {
      erosion.close();
    }
    if (players != null) {
      players.close();
    }
    if (database != null) {
      database.close();
    }
  }
}
