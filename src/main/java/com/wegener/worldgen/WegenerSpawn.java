package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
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
    static final int WOODED_PREF_MAX_RING = 24;  // ~1536 格内软偏好邻近 128 格有林地的温和出生点

    public static void onCreateSpawn(LevelEvent.CreateSpawnPosition event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!(level.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return;
        WegenerClimateSync.setServerActive(true);
        WegenerChunkGenerator.ensureAllBound(level.getSeed());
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

    private static final int[][] CHECK_RING = {
        {6, 0}, {-6, 0}, {0, 6}, {0, -6},
        {8, 8}, {8, -8}, {-8, 8}, {-8, -8},
        {12, 0}, {-12, 0}, {0, 12}, {0, -12}
    };

    private static final int[][] WOOD_RING = {
        {128, 0}, {-128, 0}, {0, 128}, {0, -128},
        {90, 90}, {90, -90}, {-90, 90}, {-90, -90}
    };

    /** 判断气候区是否属于可就近取材的林地/疏林群系。 */
    public static boolean isWoodedZone(ClimateZone zone) {
        if (zone == null) return false;
        return switch (zone) {
            case FOREST, FLOWER_FOREST, BIRCH_FOREST, OLD_GROWTH_BIRCH_FOREST, DARK_FOREST,
                 TAIGA, OLD_GROWTH_PINE_TAIGA, OLD_GROWTH_SPRUCE_TAIGA, REDWOOD_FOREST,
                 JUNGLE, SPARSE_JUNGLE, BAMBOO_JUNGLE, SAVANNA, CHERRY_GROVE,
                 SWAMP, MANGROVE_SWAMP, FOREST_TUNDRA, WOODED_BADLANDS, GROVE -> true;
            default -> false;
        };
    }

    /** 检查 (x, z) 处或其 128 格 8 方位环上是否存在林地群系。 */
    public static boolean hasNearbyWoodland(int x, int z) {
        if (isWoodedZone(MacroClimate.classify(x, z))) return true;
        for (int[] off : WOOD_RING) {
            if (isWoodedZone(MacroClimate.classify(x + off[0], z + off[1]))) {
                return true;
            }
        }
        return false;
    }

    /** {x, y, z}；找不到 null（纯函数，离线可测）。 */
    public static int[] find() {
        int[] first = null;              // 兜底合格陆地
        int[] warmFallback = null;       // 无冰原低温次优陆地（≥ -2 °C）
        int[] temperateFallback = null;  // 温和湿润但 128 格内无林地的次优陆地
        int zc = 0;
        for (int ring = 0; ring <= MAX_RING; ring++) {
            if (ring > WOODED_PREF_MAX_RING && temperateFallback != null) {
                return temperateFallback;
            }
            int n = Math.max(1, ring * 8);
            for (int k = 0; k < n; k++) {
                int x, z;
                if (ring == 0) { x = 0; z = 0; }
                else {
                    int side = k / (2 * ring), off = k % (2 * ring) - ring;
                    x = side == 0 ? off : side == 1 ? ring : side == 2 ? -off : -ring;
                    z = side == 0 ? -ring : side == 1 ? off : side == 2 ? ring : -off;
                }
                x = x * STEP + 8; z = zc + z * STEP + 8;
                double hm = MacroTerrain.height(x, z);
                if (hm < 68 || hm > 123) continue;
                int[] p = check(x, z);
                if (p == null) continue;
                if (MacroTerrain.activeVolcanoWithin(x, z, 1000)) continue;   // 0082 出生点 1000 格内不要活火山
                if (first == null) first = p;
                double t = MacroClimate.temperature(x, z), pr = MacroClimate.precipitation(x, z);
                if (t >= 3 && pr >= 0.15) {
                    if (ring > WOODED_PREF_MAX_RING) return p;
                    if (hasNearbyWoodland(x, z)) return p;
                    if (temperateFallback == null) temperateFallback = p;
                } else if (warmFallback == null && t >= -2.0) {
                    warmFallback = p;
                }
            }
        }
        return temperateFallback != null ? temperateFallback : (warmFallback != null ? warmFallback : first);
    }

    private static int[] check(int x, int z) {
        double h = MacroErosion.finalHeight(x, z);
        if (h < 66 || h > 140) return null;
        if (WaterFill.top(x, z) != WaterFill.NONE || WaterFill.lavaTop(x, z) != WaterFill.NONE) return null;
        if (MacroHydro.isRiverWetColumn(x, z)
                || MacroHydro.riverEdgeDistance(x, z) <= 10.0
                || Drainage.creekSignedEdgeDistance(x, z) <= 6.0) {
            return null;
        }
        long seed = MacroClimate.seed();
        if (VolcanicLavaFlows.sample(seed, x, z) != null
                || MacroTerrain.calderaAt(x, z) != null
                || MacroTerrain.inActiveVolcanoCore(x, z, 40.0)) {
            return null;
        }
        if (MacroErosion.saltPlayaInfo(x, z) != null
                || MacroErosion.glacialCirqueInfo(x, z) != null
                || MacroErosion.hasKarstTarnWithin(x, z, 16.0)) {
            return null;
        }
        for (int[] off : CHECK_RING) {
            int px = x + off[0], pz = z + off[1];
            double hn = MacroErosion.finalHeight(px, pz);
            if (Math.abs(hn - h) > 3.5
                    || WaterFill.top(px, pz) != WaterFill.NONE
                    || WaterFill.lavaTop(px, pz) != WaterFill.NONE
                    || VolcanicLavaFlows.sample(seed, px, pz) != null
                    || !WegenerBiomeLandforms.isSpawnSafe(seed, px, pz)) {
                return null;
            }
        }
        if (!WegenerBiomeLandforms.isSpawnSafe(seed, x, z)
                || !DeepCavernsPlanner.isSpawnSafe(seed, x, z)
                || !DeepCavernsPlanner.isSpawnSafe(seed, x + 8, z + 8)
                || !DeepCavernsPlanner.isSpawnSafe(seed, x + 8, z - 8)
                || !DeepCavernsPlanner.isSpawnSafe(seed, x - 8, z + 8)
                || !DeepCavernsPlanner.isSpawnSafe(seed, x - 8, z - 8)) {
            return null;
        }
        return new int[]{x, (int) Math.ceil(h), z};
    }
}
