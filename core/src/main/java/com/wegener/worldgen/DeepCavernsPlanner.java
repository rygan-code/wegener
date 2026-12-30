package com.wegener.worldgen;

import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;

/**
 * 纯 Java 离线可测的 {@link DeepCaverns} 地下洞穴/喀斯特暗河/含水层体素动作规划器公开门面。
 *
 * <p>具体实现拆分至同包协作者：{@link CavernFieldPlanner}（3D 洞穴场/含水层/岩浆/天坑/远古城市）
 * 与 {@link KarstCavernPlanner}（喀斯特伏流/暗河管道/干燥喀斯特溶洞）。零 {@code net.minecraft.*} 类依赖。</p>
 */
public final class DeepCavernsPlanner {
    private DeepCavernsPlanner() {}

    public static final byte ACT_KEEP = 0;
    public static final byte ACT_AIR = 1;
    public static final byte ACT_WATER = 2;
    public static final byte ACT_LAVA = 3;
    public static final byte ACT_SEAL = 4;
    public static final byte ACT_KARST_SEAL = 5;
    public static final byte ACT_BAKED_ROCK = 6;
    public static final byte ACT_MAGMA_RIND = 7;
    public static final byte ACT_LAVA_TUBE_WALL = 8;
    public static final byte ACT_KARST_WALL = 9;
    public static final byte ACT_FISSURE_WALL = 10;
    public static final byte ACT_KARST_RIMSTONE = 11;
    public static final byte ACT_KARST_SHOAL = 12;
    public static final byte ACT_KARST_MOSS_FLOOR = 13;

    public static final int SURFACE_SHIELD = 12;
    static final int MIN_Y = -59;
    static final int Y_BASE = -60;
    static final int MAX_CAVE_Y = 380;
    static final int CACHE_MAX = 48_000;

    /** 释放地下洞穴/喀斯特格点、含水层与全部协作者静态缓存，供关服或测试切换调用。 */
    public static void clearState() {
        CavernFieldPlanner.clearState();
        KarstCavernPlanner.clearState();
    }

    /** 纯 Java 单区块体素动作网格，供区块写入与离线单测共同验证。 */
    public static final class ChunkPlan {
        public final int x0, z0, minY, maxY, ySpan;
        public final byte[] actions;
        public final int[] karstWaterY;

        ChunkPlan(int x0, int z0, int minY, int maxY) {
            this.x0 = x0;
            this.z0 = z0;
            this.minY = minY;
            this.maxY = maxY;
            this.ySpan = Math.max(0, maxY - minY + 1);
            int total = 256 * this.ySpan;
            this.actions = new byte[total];
            this.karstWaterY = new int[256];
            java.util.Arrays.fill(this.karstWaterY, Integer.MIN_VALUE);
        }

        public byte actionAt(int lx, int y, int lz) {
            if (y < minY || y > maxY) return ACT_KEEP;
            return actions[((lz << 4) | lx) * ySpan + (y - minY)];
        }
    }

    /** 远古城市周围穹顶大溶洞体素掩膜（20×20 覆盖本区块 [0..15] 及外围 2 格封水护壳，minY > maxY 表示不雕空）。 */
    public static final class AncientCityMask {
        public final int[] minY;
        public final int[] maxY;

        public AncientCityMask(int[] minY, int[] maxY) {
            this.minY = minY;
            this.maxY = maxY;
        }
    }

    // ===== 3D 洞穴场、含水层、岩浆系统与远古城市（委托 CavernFieldPlanner）=====

    /** 离线计算单区块纯体素动作计划，含完整洞穴网络、喀斯特水洞/暗河、含水层密封壳与岩浆隔离墙。 */
    public static ChunkPlan evaluateChunkActions(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        return CavernFieldPlanner.evaluateChunkActions(seed, x0, z0, surfFloor, minBuildY);
    }

    /** 判定 {@code (x, z)} 周围 {@code margin} 格内是否存在喀斯特暗河走廊，供地下结构避让。 */
    public static boolean isKarstUndergroundRiverNear(long seed, double x, double z, double margin) {
        return CavernFieldPlanner.isKarstUndergroundRiverNear(seed, x, z, margin);
    }

    /** 计算远古城市（Ancient City）周围的地下大溶洞清除与建筑拱穹空间掩膜。 */
    public static AncientCityMask computeAncientCityCavern(long seed, int x0, int z0, int[] surfFloor,
                                                           int minBuildY, int[] cityBox, int cityBaseY,
                                                           int[][] pieceBoxes) {
        return CavernFieldPlanner.computeAncientCityCavern(seed, x0, z0, surfFloor, minBuildY, cityBox, cityBaseY, pieceBoxes);
    }

    static double hash01(long s, int ax, int ay, int az, int salt) {
        return CavernFieldPlanner.hash01(s, ax, ay, az, salt);
    }

    // ===== 喀斯特伏流、暗河管道与干燥喀斯特溶洞（委托 KarstCavernPlanner）=====

    /** 检查给定喀斯特溶洞溪源是否成功斜通接入深层 {@code DeepCaverns} 地下暗河干廊。 */
    public static boolean hasDeepConnectedKarstResurgence(long seed, double hx, double hz,
                                                          double dx0, double dz0, double lv0, int minBuildY) {
        return KarstCavernPlanner.hasDeepConnectedKarstResurgence(seed, hx, hz, dx0, dz0, lv0, minBuildY);
    }

    /** 计算单区块的喀斯特深层贯通伏流溶洞与伴生干燥溶道体素计划。 */
    public static ChunkPlan evaluateKarstResurgences(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        return KarstCavernPlanner.evaluateKarstResurgences(seed, x0, z0, surfFloor, minBuildY);
    }

    /** 查询喀斯特暗河管道主天窗信息。 */
    public static double[] conduitSkylightInfo(long seed, MacroHydro.KarstConduit kc) {
        return KarstCavernPlanner.conduitSkylightInfo(seed, kc);
    }

    /** 查询喀斯特暗河管道全部天窗信息。 */
    public static double[][] conduitSkylightsInfo(long seed, MacroHydro.KarstConduit kc) {
        return KarstCavernPlanner.conduitSkylightsInfo(seed, kc);
    }

    /** 查询喀斯特暗河管道溶腔统计信息。 */
    public static int[] conduitCavernStats(long seed, MacroHydro.KarstConduit kc) {
        return KarstCavernPlanner.conduitCavernStats(seed, kc);
    }

    /** 计算单区块喀斯特地下暗河管道体素动作计划。 */
    public static ChunkPlan evaluateKarstConduits(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        return KarstCavernPlanner.evaluateKarstConduits(seed, x0, z0, surfFloor, minBuildY);
    }

    /** 计算单区块喀斯特地下暗河管道体素动作计划（复用调用方预取的 {@code conduits} 列表）。 */
    public static ChunkPlan evaluateKarstConduits(long seed, int x0, int z0, int[] surfFloor, int minBuildY,
                                                  java.util.List<MacroHydro.KarstConduit> conduits) {
        return KarstCavernPlanner.evaluateKarstConduits(seed, x0, z0, surfFloor, minBuildY, conduits);
    }

    /** 只读地下喀斯特溶洞地貌探测（供地质锤与 /wegener info 使用）。 */
    public static String detectKarstCaveLandform(long seed, int x, int y, int z) {
        return KarstCavernPlanner.detectKarstCaveLandform(seed, x, y, z);
    }

    /** 查找区间内最近干燥喀斯特溶洞入口信息。 */
    public static double[] findDryKarstCaveNear(long seed, int minX, int minZ, int maxX, int maxZ, int minBuildY) {
        return KarstCavernPlanner.findDryKarstCaveNear(seed, minX, minZ, maxX, maxZ, minBuildY);
    }

    /** 计算单区块干燥喀斯特溶洞体素动作计划。 */
    public static ChunkPlan evaluateDryKarstCaves(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        return KarstCavernPlanner.evaluateDryKarstCaves(seed, x0, z0, surfFloor, minBuildY);
    }

    /** 只读出生点地下空洞/天坑/溶洞穿口净空判定（不改任何洞穴雕刻逻辑，供 {@link WegenerSpawn} 共用）。 */
    public static boolean isSpawnSafe(long seed, int x, int z) {
        int x0 = x & ~15, z0 = z & ~15;
        double[] sinkhole = CavernFieldPlanner.findKarstSinkhole(seed, x0, z0);
        if (sinkhole != null && Math.hypot(x - sinkhole[0], z - sinkhole[1]) <= sinkhole[2] + 3.0) {
            return false;
        }
        int[] surfFloor = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                surfFloor[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, wz)) - 1;
            }
        }
        int lx = x - x0, lz = z - z0;
        if (hasSurfaceBreach(evaluateChunkActions(seed, x0, z0, surfFloor, -64), surfFloor, lx, lz)) {
            return false;
        }
        if (hasSurfaceBreach(evaluateKarstResurgences(seed, x0, z0, surfFloor, -64), surfFloor, lx, lz)) {
            return false;
        }
        if (hasSurfaceBreach(evaluateKarstConduits(seed, x0, z0, surfFloor, -64), surfFloor, lx, lz)) {
            return false;
        }
        return !hasSurfaceBreach(evaluateDryKarstCaves(seed, x0, z0, surfFloor, -64), surfFloor, lx, lz);
    }

    private static boolean hasSurfaceBreach(ChunkPlan plan, int[] surfFloor, int lx, int lz) {
        if (plan == null || plan.ySpan <= 0) return false;
        int zMin = Math.max(0, lz - 2), zMax = Math.min(15, lz + 2);
        int xMin = Math.max(0, lx - 2), xMax = Math.min(15, lx + 2);
        for (int nlz = zMin; nlz <= zMax; nlz++) {
            for (int nlx = xMin; nlx <= xMax; nlx++) {
                int colIdx = (nlz << 4) | nlx;
                int sTop = surfFloor[colIdx];
                int yLo = Math.max(plan.minY, sTop - 6);
                int yHi = Math.min(plan.minY + plan.ySpan - 1, sTop);
                int baseOff = colIdx * plan.ySpan;
                for (int y = yLo; y <= yHi; y++) {
                    byte act = plan.actions[baseOff + (y - plan.minY)];
                    if (act == ACT_AIR || act == ACT_WATER || act == ACT_LAVA) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
