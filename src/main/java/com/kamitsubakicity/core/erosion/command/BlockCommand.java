package com.kamitsubakicity.core.erosion.command;

import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import org.bukkit.command.CommandSender;

public final class BlockCommand {
  private final BlockRegistry registry;

  public BlockCommand(BlockRegistry registry) {
    this.registry = registry;
  }

  public void execute(CommandSender sender, String[] args) {
    if (args.length != 2 || !args[1].equalsIgnoreCase("list")) {
      sender.sendMessage("用法：/kamitsubaki block list");
      return;
    }
    if (registry.blocks().isEmpty()) {
      sender.sendMessage("暂无已加载的街区");
      return;
    }
    for (var block : registry.blocks()) {
      sender.sendMessage(
          block.displayName() + " [" + block.id() + "] 侵蚀度：" + block.data().erosion());
    }
  }
}
