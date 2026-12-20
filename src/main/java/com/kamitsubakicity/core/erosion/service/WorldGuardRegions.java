package com.kamitsubakicity.core.erosion.service;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import org.bukkit.Bukkit;

/** 只在 WorldGuard 已启用时加载，避免其他模块依赖 WorldGuard 类。 */
final class WorldGuardRegions {
  private WorldGuardRegions() {}

  static boolean exists(String worldName, String region) {
    var world = Bukkit.getWorld(worldName);
    if (world == null) {
      return false;
    }
    var container = WorldGuard.getInstance().getPlatform().getRegionContainer();
    var manager = container.get(BukkitAdapter.adapt(world));
    return manager != null && manager.hasRegion(region);
  }
}
