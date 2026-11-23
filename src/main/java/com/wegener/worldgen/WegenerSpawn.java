package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.MiscOverworldFeatures;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * 0080t 出生点：在魏格纳地形上找陆地。
 *
 * <p>原版选出生点用的是噪声路由里的原版气候参数（大陆度等）——那是原版地形的"陆地"，与魏格纳的板块地形无关，
 * 种子 2115 的出生点 (16, 89) 落在寒带深海的冰山上（用户"出生点的相位叠加好像失败了"）。
 * 这里从原点按螺旋（步长 64 格）向外找、优先温和湿润处（气温 8–24 °C、降水 ≥0.3），找不到再用第一块合格陆地：解析宏观面先筛（高出海面 5–60 格），再用最终地形确认——高出海面 ≥3、
 * ±8 格内起伏 ≤3、本列与四邻都无河湖小溪水。找不到就交还原版。</p>
 */
public final class WegenerSpawn {
    private WegenerSpawn() {}

    static final int STEP = 64, MAX_RING = 96;   // 最远 ~6000 格

    public static void onCreateSpawn(LevelEvent.CreateSpawnPosition event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!(level.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return;
        WegenerClimateSync.setServerActive(true);
        long seed = level.getSeed();
        if (!MacroTerrain.isBoundTo(seed)) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed);
            MacroErosion.bindSeed(seed);
            WegenerStructureRules.bindSeed(seed);
        }
        int[] f = find();
        if (f == null) {
            Wegener.LOGGER.warn("Wegener: 出生点搜索未找到陆地，交还原版");
            return;
        }
        BlockPos pos = new BlockPos(f[0], f[1], f[2]);
        event.getSettings().setSpawn(pos, 0.0f);
        if (level.getServer().getWorldData().worldGenOptions().generateBonusChest()) {
            level.registryAccess().registry(Registries.CONFIGURED_FEATURE)
                .flatMap(reg -> reg.getHolder(MiscOverworldFeatures.BONUS_CHEST))
                .ifPresent(holder -> holder.value().place(
                    level, level.getChunkSource().getGenerator(), level.random, pos));
        }
        event.setCanceled(true);
        Wegener.LOGGER.info("Wegener: 出生点设在 {}", pos);
    }

    /** {x, y, z}；找不到 null（纯函数，离线可测）。 */
    public static int[] find() {
        int[] first = null;   // 第一块合格陆地（找不到温和处时用）
        // 0080z：从原点搜。纬度相位随种子后原点可以是任意气候带（原 z=0 恒为极地，搜索中心改到 12 °C 纬度绕开——出生点永远在同一纬度）
        int zc = 0;
        for (int ring = 0; ring <= MAX_RING; ring++) {
            int n = Math.max(1, ring * 8);
            for (int k = 0; k < n; k++) {
                int x, z;
                if (ring == 0) { x = 0; z = 0; }
                else {
                    int side = k / (2 * ring), off = k % (2 * ring) - ring;
                    x = side == 0 ? off : side == 1 ? ring : side == 2 ? -off : -ring;
                    z = side == 0 ? -ring : side == 1 ? off : side == 2 ? ring : -off;
                }
                x *= STEP; z = zc + z * STEP;
                double hm = MacroTerrain.height(x, z);
                if (hm < 68 || hm > 123) continue;
                int[] p = check(x, z);
                if (p == null) continue;
                if (com.wegener.terrain.macro.MacroTerrain.activeVolcanoWithin(x, z, 1000)) continue;   // 0082 出生点 1000 格内不要活火山
                if (first == null) first = p;
                // 偏好可居处：不在冰原/苔原（≥3 °C）、不在极端干旱（降水 ≥0.15）——热带、沙漠边缘、温带都可以，随种子相位变化
                double t = com.wegener.climate.MacroClimate.temperature(x, z), pr = com.wegener.climate.MacroClimate.precipitation(x, z);
                if (t >= 3 && pr >= 0.15) return p;
            }
        }
        return first;
    }

    private static int[] check(int x, int z) {
        double h = MacroErosion.finalHeight(x, z);
        if (h < 66 || h > 140) return null;
        for (int k = 0; k < 4; k++) {
            int dx = k == 0 ? 8 : k == 1 ? -8 : 0, dz = k == 2 ? 8 : k == 3 ? -8 : 0;
            double hn = MacroErosion.finalHeight(x + dx, z + dz);
            if (Math.abs(hn - h) > 3) return null;
            if (WaterFill.top(x + dx, z + dz) != WaterFill.NONE) return null;
        }
        if (WaterFill.top(x, z) != WaterFill.NONE) return null;
        return new int[]{x, (int) Math.ceil(h), z};
    }
}
