package com.kamitsubakicity.core.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.database.MigrationManager;
import com.kamitsubakicity.core.player.api.ExistenceManager;
import com.kamitsubakicity.core.player.api.PlayerData;
import com.kamitsubakicity.core.player.api.PlayerDataManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(15)
class ExistenceManagerTest {
  private final DatabaseManager database = new DatabaseManager("jdbc:sqlite::memory:");
  private final UUID uuid = UUID.randomUUID();
  private final List<UUID> depleted = new ArrayList<>();
  private PlayerDataManager players;
  private ExistenceManager existence;

  @BeforeEach
  void start() throws Exception {
    database.open();
    new MigrationManager(database).migrate();
    players = PlayerDataManager.create(database, Logger.getAnonymousLogger());
    existence = ExistenceManager.create(players, depleted::add);
    await(players.loadPlayerData(uuid));
  }

  @AfterEach
  void stop() {
    players.close();
    database.close();
  }

  @Test
  void rejectsInvalidValuesBeforeSqliteConstraints() throws Exception {
    for (int value : new int[] {-1, 101, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
      assertFailure(IllegalArgumentException.class, existence.setExistence(uuid, value));
      assertFailure(IllegalArgumentException.class, existence.consumeExistence(uuid, value));
    }
    assertFailure(IllegalArgumentException.class, existence.consumeExistence(uuid, 0));
    assertEquals(100, existence.getExistence(uuid).orElseThrow());
    assertTrue(depleted.isEmpty());
  }

  @Test
  void notifiesOnlyOnTransitionsFromPositiveToZero() throws Exception {
    assertEquals(100, await(existence.setExistence(uuid, 0)));
    assertEquals(0, await(existence.setExistence(uuid, 0)));
    assertEquals(List.of(uuid), depleted);
    assertEquals(0, await(existence.setExistence(uuid, 100)));
    assertEquals(100, await(existence.consumeExistence(uuid, 99)));
    assertEquals(1, existence.getExistence(uuid).orElseThrow());
    assertEquals(List.of(uuid), depleted);
    assertEquals(1, await(existence.consumeExistence(uuid, 1)));
    assertEquals(0, existence.getExistence(uuid).orElseThrow());
    assertEquals(List.of(uuid, uuid), depleted);
  }

  @Test
  void queuedConsumptionUsesLatestBalanceAndRejectsOverdraft() throws Exception {
    CompletableFuture<Integer> first;
    CompletableFuture<Integer> second;
    // 占用唯一连接，确保两笔消耗都在第一笔提交之前入队。
    try (var held = database.getConnection()) {
      first = existence.consumeExistence(uuid, 60);
      second = existence.consumeExistence(uuid, 50);
    }
    assertEquals(100, await(first));
    assertFailure(PlayerDataManager.UpdateRejectedException.class, second);
    assertEquals(40, existence.getExistence(uuid).orElseThrow());
    assertTrue(depleted.isEmpty());
  }

  @Test
  void cancellingWaitDoesNotSuppressCommittedDepletion() throws Exception {
    try (var held = database.getConnection()) {
      assertTrue(existence.consumeExistence(uuid, 100).cancel(false));
    }
    await(players.savePlayerData(uuid));
    assertEquals(0, existence.getExistence(uuid).orElseThrow());
    assertEquals(List.of(uuid), depleted);
  }

  @Test
  void preservesOtherFieldsAndPersistsAcrossSessions() throws Exception {
    var login = players.getPlayerData(uuid).orElseThrow().lastLogin();
    await(players.updatePlayerData(uuid, p -> new PlayerData(uuid, "B", 100, 77, login)));
    await(existence.setExistence(uuid, 42));
    await(existence.consumeExistence(uuid, 2));
    assertEquals(
        new PlayerData(uuid, "B", 40, 77, login), players.getPlayerData(uuid).orElseThrow());
    await(players.unloadPlayerData(uuid));
    assertTrue(existence.getExistence(uuid).isEmpty());
    assertFailure(IllegalStateException.class, existence.setExistence(uuid, 0));
    assertFailure(IllegalStateException.class, existence.consumeExistence(uuid, 40));
    await(players.loadPlayerData(uuid));
    assertEquals(40, existence.getExistence(uuid).orElseThrow());
    assertTrue(depleted.isEmpty());
  }

  @Test
  void failedWriteDoesNotPublishZeroOrNotify() throws Exception {
    try (var connection = database.getConnection();
        var statement = connection.createStatement()) {
      statement.execute(
          "CREATE TRIGGER blocked BEFORE UPDATE ON players WHEN NEW.existence = 0 "
              + "BEGIN SELECT RAISE(ABORT,'error'); END");
    }
    assertFailure(SQLException.class, existence.consumeExistence(uuid, 100));
    assertEquals(100, existence.getExistence(uuid).orElseThrow());
    assertTrue(depleted.isEmpty());
  }

  private static void assertFailure(Class<? extends Throwable> type, CompletableFuture<?> future) {
    var failure = assertThrows(ExecutionException.class, () -> await(future));
    assertInstanceOf(type, failure.getCause());
  }

  private static <T> T await(CompletableFuture<T> future) throws Exception {
    return future.get(5, TimeUnit.SECONDS);
  }
}
