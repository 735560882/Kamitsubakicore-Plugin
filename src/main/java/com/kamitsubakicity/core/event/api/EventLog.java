package com.kamitsubakicity.core.event.api;

import com.kamitsubakicity.core.event.storage.EventLogDao;
import java.sql.Connection;
import java.sql.SQLException;

/** 业务写入和对应事件共用调用方的事务，日志失败时由调用方一并回滚。 */
public final class EventLog {
  private EventLog() {}

  public static long append(Connection transaction, Entry entry) throws SQLException {
    return EventLogDao.insert(transaction, entry);
  }
}
