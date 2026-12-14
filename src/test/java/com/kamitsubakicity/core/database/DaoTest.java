package com.kamitsubakicity.core.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kamitsubakicity.core.economy.storage.FgTransactionDao;
import com.kamitsubakicity.core.economy.storage.FgTransactionDao.Transaction;
import com.kamitsubakicity.core.erosion.storage.BlockDao;
import com.kamitsubakicity.core.erosion.storage.BlockDao.BlockData;
import com.kamitsubakicity.core.event.storage.EventLogDao;
import com.kamitsubakicity.core.event.storage.EventLogDao.Entry;
import com.kamitsubakicity.core.player.storage.PlayerDao;
import com.kamitsubakicity.core.player.storage.PlayerDao.PlayerData;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DaoTest {
  private static final long TIME = 1_800_000_000_123L;
  private final DatabaseManager database = new DatabaseManager("jdbc:sqlite::memory:");

  @BeforeEach
  void openDatabase() throws SQLException {
    database.open();
    new MigrationManager(database).migrate();
  }

  @AfterEach
  void closeDatabase() {
    database.close();
  }

  @Test
  void playerCrudPreservesNullableLoginAndLargeBalance() throws SQLException {
    var dao = new PlayerDao(database);
    var uuid = UUID.randomUUID();
    var player = new PlayerData(uuid, "unset", 0, 0, null);
    var other = new PlayerData(UUID.randomUUID(), "星", 35, 20, 0L);
    dao.insert(player);
    dao.insert(other);
    assertEquals(player, dao.query(uuid).orElseThrow());

    var updated = new PlayerData(uuid, "裏", 100, 5_000_000_000L, TIME);
    assertTrue(dao.update(updated));
    assertEquals(updated, dao.query(uuid).orElseThrow());

    assertTrue(dao.delete(uuid));
    assertTrue(dao.query(uuid).isEmpty());
    assertFalse(dao.update(player));
    assertFalse(dao.delete(uuid));
    assertEquals(other, dao.query(other.uuid()).orElseThrow());
  }

  @Test
  void failedWritesLeavePlayerAndConnectionUsable() throws SQLException {
    var dao = new PlayerDao(database);
    var uuid = UUID.randomUUID();
    var player = new PlayerData(uuid, "可", 75, 30, TIME);
    dao.insert(player);

    assertThrows(SQLException.class, () -> dao.insert(new PlayerData(uuid, "星", 0, 0, null)));
    assertThrows(SQLException.class, () -> dao.update(new PlayerData(uuid, "羽", 101, 10, null)));
    assertEquals(player, dao.query(uuid).orElseThrow());
  }

  @Test
  void blockCrudPreservesFractionalErosionAndLargeFund() throws SQLException {
    var dao = new BlockDao(database);
    var block = new BlockData("zero's district", 12.75, 100, TIME);
    var other = new BlockData("一番街", 0, 0, TIME);
    dao.insert(block);
    dao.insert(other);
    assertEquals(block, dao.query(block.blockId()).orElseThrow());

    var updated = new BlockData(block.blockId(), 79.125, 9_000_000_000L, TIME + 1);
    assertTrue(dao.update(updated));
    assertEquals(updated, dao.query(block.blockId()).orElseThrow());

    assertTrue(dao.delete(block.blockId()));
    assertTrue(dao.query(block.blockId()).isEmpty());
    assertFalse(dao.update(block));
    assertFalse(dao.delete(block.blockId()));
    assertEquals(other, dao.query(other.blockId()).orElseThrow());
  }

  @Test
  void transactionCrudUsesGeneratedId() throws SQLException {
    var dao = new FgTransactionDao(database);
    var sender = UUID.randomUUID();
    var receiver = UUID.randomUUID();
    var transaction = new Transaction(sender, receiver, 100, 2, TIME);
    var other = new Transaction(sender, receiver, 300, 6, TIME);
    long id = dao.insert(transaction);
    long otherId = dao.insert(other);
    assertNotEquals(id, otherId);
    assertEquals(transaction, dao.query(id).orElseThrow());

    var updated = new Transaction(receiver, sender, 250_000_000_000L, 5_000_000_000L, TIME + 1);
    assertTrue(dao.update(id, updated));
    assertEquals(updated, dao.query(id).orElseThrow());

    assertTrue(dao.delete(id));
    assertTrue(dao.query(id).isEmpty());
    assertFalse(dao.update(id, transaction));
    assertFalse(dao.delete(id));
    assertEquals(other, dao.query(otherId).orElseThrow());
  }

  @Test
  void eventLogCrudUsesGeneratedId() throws SQLException {
    var dao = new EventLogDao(database);
    var entry = new Entry("零番街", "突发事件", "等待中", TIME);
    var other = new Entry("零番街", "净化", "完成", TIME);
    long id = dao.insert(entry);
    long otherId = dao.insert(other);
    assertNotEquals(id, otherId);
    assertEquals(entry, dao.query(id).orElseThrow());

    var updated = new Entry("一番街", "侵蚀度下降", "原因：'净化'", TIME + 1);
    assertTrue(dao.update(id, updated));
    assertEquals(updated, dao.query(id).orElseThrow());

    assertTrue(dao.delete(id));
    assertTrue(dao.query(id).isEmpty());
    assertFalse(dao.update(id, entry));
    assertFalse(dao.delete(id));
    assertEquals(other, dao.query(otherId).orElseThrow());
  }
}
