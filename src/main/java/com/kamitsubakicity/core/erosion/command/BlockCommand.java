package com.kamitsubakicity.core.erosion.command;

import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.bukkit.command.CommandSender;

public final class BlockCommand {
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX").withZone(ZoneId.systemDefault());
  private final BlockRegistry.Provider registry;

  public BlockCommand(BlockRegistry.Provider registry) {
    this.registry = registry;
  }

  public void execute(CommandSender sender, String[] args) {
    var blocks = registry.snapshot().blocks();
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
      sender.sendMessage("用法：/kamitsubaki block list | info <街区ID>");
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
}
