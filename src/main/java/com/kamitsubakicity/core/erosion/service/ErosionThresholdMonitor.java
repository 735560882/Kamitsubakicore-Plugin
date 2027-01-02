package com.kamitsubakicity.core.erosion.service;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.api.BlockRegistry;
import com.kamitsubakicity.core.erosion.api.ThresholdState;
import com.kamitsubakicity.core.erosion.api.ThresholdState.Phase;
import com.kamitsubakicity.core.erosion.storage.ThresholdDao;
import com.kamitsubakicity.core.event.api.Entry;
import com.kamitsubakicity.core.event.api.EventLog;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/** 单个后台任务按顺序执行检查。事务提交后才发布状态和待发送的事件。 */
final class ErosionThresholdMonitor {
  private final DatabaseManager database;
  private final Set<String> loaded;
  private final ThresholdRules rules;
  private final int minimum;
  private final Logger logger;
  private volatile List<ThresholdState> pending = List.of();

  ErosionThresholdMonitor(
      DatabaseManager database,
      BlockRegistry registry,
      int minimum,
      RandomGenerator random,
      Logger logger)
      throws SQLException {
    this.database = database;
    this.loaded =
        registry.blocks().stream()
            .map(BlockRegistry.Block::id)
            .collect(Collectors.toUnmodifiableSet());
    this.rules = new ThresholdRules(minimum, random);
    this.minimum = minimum;
    this.logger = logger;
    if (!loaded.isEmpty()) {
      try (var connection = database.getConnection()) {
        pending =
            ThresholdDao.read(connection, loaded, ThresholdRules.THRESHOLD).stream()
                .map(ThresholdDao.Sample::state)
                .filter(Objects::nonNull)
                .filter(ThresholdState::waiting)
                .toList();
      }
    }
  }

  List<ThresholdState> pending() {
    return pending;
  }

  List<ThresholdState> check(long now, int online, Set<ThresholdState> delivered)
      throws SQLException {
    var waiting = new ArrayList<ThresholdState>();
    var ready = new ArrayList<ThresholdState>();
    var logs = new ArrayList<Entry>();
    try (var connection = database.getConnection()) {
      connection.setAutoCommit(false);
      try {
        for (var sample : ThresholdDao.read(connection, loaded, ThresholdRules.THRESHOLD)) {
          var previous = sample.state();
          var current = previous;
          if (previous != null && previous.phase() == Phase.READY && delivered.contains(previous)) {
            current = previous.withPhase(Phase.TRIGGERED);
          }
          var next = rules.next(sample.id(), sample.erosion(), current, now, online);
          if (next == null) {
            ThresholdDao.clear(connection, sample.id());
            continue;
          }
          if (!next.equals(previous)) {
            ThresholdDao.save(connection, next);
            if (next.phase() != Phase.TRIGGERED) {
              Entry log = transition(previous, next, now, online);
              EventLog.append(connection, log);
              logs.add(log);
            }
          }
          if (next.waiting()) {
            waiting.add(next);
          } else if (next.phase() == Phase.READY) {
            ready.add(next);
          }
        }
        connection.commit();
      } catch (SQLException | RuntimeException error) {
        try {
          connection.rollback();
        } catch (SQLException failure) {
          error.addSuppressed(failure);
        }
        throw error;
      }
    }
    pending = List.copyOf(waiting);
    for (var entry : logs) {
      logger.info("街区 [" + entry.blockId() + "] " + entry.result());
    }
    return ready;
  }

  private Entry transition(ThresholdState previous, ThresholdState next, long now, int online) {
    String type =
        switch (next.phase()) {
          case PENDING -> "emergency_pending";
          case DEGRADED -> "emergency_degraded";
          case READY -> "emergency_triggered";
          case CANCELLED -> "emergency_cancelled";
          case TRIGGERED -> throw new IllegalArgumentException("送达确认不重复记录触发");
        };
    String from = previous == null ? "" : previous.phase().label() + " → ";
    String reason =
        switch (next.phase()) {
          case PENDING -> "检查时间戳：" + next.checkAt();
          case CANCELLED -> "已达 24 小时上限";
          default -> "在线人数：" + online + "，最低人数：" + minimum;
        };
    return new Entry(
        next.blockId(),
        type,
        "事件" + from + next.phase().label() + "，" + reason + "，待触发时间戳：" + next.pendingAt(),
        now);
  }
}
