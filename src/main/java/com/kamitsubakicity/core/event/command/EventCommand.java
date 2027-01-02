package com.kamitsubakicity.core.event.command;

import com.kamitsubakicity.core.erosion.api.ThresholdState;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Supplier;
import org.bukkit.command.CommandSender;

public final class EventCommand {
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX").withZone(ZoneId.systemDefault());
  private final Supplier<List<ThresholdState>> pending;
  private final int minimum;

  public EventCommand(Supplier<List<ThresholdState>> pending, int minimum) {
    this.pending = pending;
    this.minimum = minimum;
  }

  public void execute(CommandSender sender, String[] args) {
    if (args.length != 2 || !args[1].equalsIgnoreCase("status")) {
      sender.sendMessage("用法：/kamitsubaki event status");
      return;
    }
    var states = pending.get();
    if (states.isEmpty()) {
      sender.sendMessage("暂无待触发事件");
      return;
    }
    sender.sendMessage("待触发事件：" + states.size() + "，最低在线人数：" + minimum);
    for (var state : states) {
      sender.sendMessage(
          "街区 ["
              + state.blockId()
              + "] "
              + state.phase().label()
              + "，开始："
              + format(state.pendingAt())
              + "，首次检查："
              + format(state.checkAt())
              + "，截止："
              + format(state.expiresAt()));
    }
  }

  private static String format(long timestamp) {
    return TIME.format(Instant.ofEpochMilli(timestamp));
  }
}
