package com.kamitsubakicity.core.erosion.command;

import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.ErosionManager;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class BlockCommand {
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX").withZone(ZoneId.systemDefault());
  private final ErosionManager erosion;
  private final Consumer<Runnable> onMainThread;
  private final Logger logger;

  public BlockCommand(ErosionManager erosion, Consumer<Runnable> onMainThread, Logger logger) {
    this.erosion = erosion;
    this.onMainThread = onMainThread;
    this.logger = logger;
  }

  public void execute(CommandSender sender, String[] args) {
    if (args.length >= 2 && args[1].equalsIgnoreCase("reduce")) {
      reduce(sender, args);
      return;
    }
    var blocks = erosion.snapshot().blocks();
    if (args.length == 3 && args[1].equalsIgnoreCase("info")) {
      for (var block : blocks) {
        if (block.id().equals(args[2])) {
          long last = block.data().lastGrowthAt();
          sender.sendMessage(
              describe(block)
                  + "，最近一次增长："
                  + (last == 0 ? "暂无记录" : TIME.format(Instant.ofEpochMilli(last))));
          return;
        }
      }
      sender.sendMessage("未找到街区：" + args[2]);
      return;
    }
    if (args.length != 2 || !args[1].equalsIgnoreCase("list")) {
      sender.sendMessage("用法：/kamitsubaki block list | info <街区ID> | reduce <街区ID> <数值>");
      return;
    }
    if (blocks.isEmpty()) {
      sender.sendMessage("暂无已加载的街区");
      return;
    }
    for (var block : blocks) {
      sender.sendMessage(describe(block));
    }
  }

  private static String describe(BlockRegistry.Block block) {
    return block.displayName() + " [" + block.id() + "] 侵蚀度：" + block.data().erosion();
  }

  private void reduce(CommandSender sender, String[] args) {
    if (!sender.hasPermission("kamitsubaki.admin")) {
      sender.sendMessage("你没有权限执行此命令");
      return;
    }
    if (args.length != 4) {
      sender.sendMessage("用法：/kamitsubaki block reduce <街区ID> <数值>");
      return;
    }
    double amount;
    try {
      amount = Double.parseDouble(args[3]);
    } catch (NumberFormatException error) {
      sender.sendMessage("降幅必须为有限正数");
      return;
    }
    if (!ErosionManager.isValidAmount(amount)) {
      sender.sendMessage("降幅必须为有限正数");
      return;
    }
    String id = args[2];
    String actor =
        sender instanceof Player player
            ? player.getName() + "/" + player.getUniqueId()
            : sender.getName();
    String reason = "管理员手动降低 [" + actor + "]，请求降幅：" + amount;
    erosion
        .reduceErosion(id, amount, reason)
        .whenComplete(
            (result, error) -> {
              String message;
              if (error == null) {
                message =
                    "街区 [" + id + "] 侵蚀度：" + result.before() + " → " + result.after().erosion();
                logger.info(reason + "，" + message);
              } else {
                logger.warning(reason + "，降低街区 [" + id + "] 侵蚀度失败");
                message =
                    error instanceof IllegalArgumentException
                        ? error.getMessage()
                        : "降低侵蚀度失败，请查看服务器日志";
              }
              onMainThread.accept(
                  () -> {
                    if (!(sender instanceof Player player) || player.isOnline()) {
                      sender.sendMessage(message);
                    }
                  });
            });
  }
}
