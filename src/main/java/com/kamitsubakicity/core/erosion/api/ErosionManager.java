package com.kamitsubakicity.core.erosion.api;

import com.kamitsubakicity.core.database.DatabaseManager;
import com.kamitsubakicity.core.erosion.service.SqliteErosionManager;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/** 通过 Bukkit 服务管理器获取。调用方须先验证净化或副本结算资格。 */
public interface ErosionManager extends AutoCloseable, BlockRegistry.Provider {
  static ErosionManager create(DatabaseManager database, BlockRegistry initial, Logger logger) {
    return new SqliteErosionManager(database, initial, logger);
  }

  /** 最近一次提交成功的只读街区快照。 */
  BlockRegistry snapshot();

  static boolean isValidAmount(double amount) {
    return Double.isFinite(amount) && amount > 0;
  }

  /** 仅接受已加载的街区、有限正数和非空原因。异步完成后需切回主线程再调用 Bukkit。 */
  CompletableFuture<Reduction> reduceErosion(String blockId, double amount, String reason);

  record Reduction(double before, BlockData after) {
    public double actualAmount() {
      return before - after.erosion();
    }
  }

  /** 停服时排空队列，再由插件关闭数据库。 */
  @Override
  void close();
}
