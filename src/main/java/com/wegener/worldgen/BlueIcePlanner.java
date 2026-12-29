package com.wegener.worldgen;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wave 4F (Branch 4) 纯 Java 离线可测的写实冰川蓝冰区规划器（重置 {@code minecraft:ice_spikes}）：
 * <ul>
 *   <li><b>风蚀蓝冰基底与顺风雪浪脊（Sastrugi）</b>：采用全局无区块缝的极地东风/下降风坐标系（按半球恒定偏角 + 域扭曲，
 *       杜绝跨 16 格区块接缝），强吹蚀带裸露古老压实蓝冰与浮冰，过渡带铺展顺风波状雪浪脊；</li>
 *   <li><b>冰川拉张浅裂隙（Tension Crevasses）</b>：沿域扭曲后的横风拉伸带局部切出 1–2 格宽、2–3 格深蓝冰壁窄缝（安全封底）；</li>
 *   <li><b>剪切带非对称分层冰塔林（Grounded Asymmetric Serac Ridges）</b>：在风蚀/剪切带成群发育 2–4 座雁行排列的
 *       宽基非对称棱面冰塔（高 7–18 格，迎风陡峭蓝冰凿壁 + 背风缓坡雪冰脊尾 + 年层理微阶，严格单调实心接地零悬空残块），
 *       彻底取代原版随机卡通冰锥。</li>
 * </ul>
 */
public final class BlueIcePlanner {
    private BlueIcePlanner() {}

    public static final byte ACT_NONE = 0;
    public static final byte ACT_BLUE_ICE = 1;
    public static final byte ACT_PACKED_ICE = 2;
    public static final byte ACT_ICE = 3;
    public static final byte ACT_SNOW_BLOCK = 4;
    public static final byte ACT_SNOW_LAYER = 5;
    public static final byte ACT_AIR = 6;

    private static final int SITE_GRID = 48;
    private static final int CACHE_MAX = 8192;
    private static final SeracCluster NO_CLUSTER = new SeracCluster(new SeracBlade[0], 0, 0, 0, 0);

    // 全局连续无区块接缝的极地下降风/东风参考单位向量（南/北半球镜像对称，绝不随 chunk z0 离散跳变）
    private static final double POLAR_UX = -0.9238795325;
    private static final double POLAR_UZ_ABS = 0.3826834324;

    public static final class ChunkPlan {
        public final int x0, z0, minY, maxY, ySpan;
        public final byte[] actions;
        public final byte[] snowLayers = new byte[256];
        public final int[] topSolidY = new int[256];

        ChunkPlan(int x0, int z0, int minY, int maxY) {
            this.x0 = x0;
            this.z0 = z0;
            this.minY = minY;
            this.maxY = maxY;
            this.ySpan = maxY - minY + 1;
            this.actions = new byte[256 * this.ySpan];
        }

        public byte actionAt(int lx, int y, int lz) {
            if (y < minY || y > maxY) return ACT_NONE;
            return actions[((lz << 4) | lx) * ySpan + (y - minY)];
        }

        void set(int colIdx, int y, byte act) {
            if (y < minY || y > maxY) return;
            actions[colIdx * ySpan + (y - minY)] = act;
        }
    }

    private record SeracBlade(
        double cx, double cz,
        int baseY,
        double rx, double rz,
        double height,
        double cosA, double sinA,
        double downWindX, double downWindZ,
        double phase,
        double pad
    ) {
        boolean inBox(int wx, int wz) {
            return wx >= cx - pad && wx <= cx + pad && wz >= cz - pad && wz <= cz + pad;
        }
    }

    private record SeracCluster(
        SeracBlade[] blades,
        double minX, double maxX, double minZ, double maxZ
    ) {
        boolean overlaps(int x0, int z0) {
            return blades.length > 0 && maxX >= x0 && minX <= x0 + 15 && maxZ >= z0 && minZ <= z0 + 15;
        }
    }

    private static final class State {
        final long seed;
        final long epoch;
        final ConcurrentHashMap<Long, SeracCluster> clusters = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE;

    private static State stateFor(long seed) {
        long e = com.wegener.util.SeedEpoch.world();
        State st = STATE;
        if (st != null && st.seed == seed && st.epoch == e) return st;
        if (!com.wegener.terrain.macro.MacroTerrain.isBoundTo(seed)) {
            return new State(seed, e);
        }
        synchronized (BlueIcePlanner.class) {
            st = STATE;
            if (st == null || st.seed != seed || st.epoch != e) {
                st = new State(seed, e);
                STATE = st;
            }
            return st;
        }
    }

    public static void clearState() {
        STATE = null;
    }

    private static double polarUz(double z) {
        return z >= 0.0 ? POLAR_UZ_ABS : -POLAR_UZ_ABS;
    }

    private static double macroSlope32(double x, double z) {
        double gx = (MacroTerrain.heightMacro(x + 16.0, z) - MacroTerrain.heightMacro(x - 16.0, z)) * (1.0 / 32.0);
        double gz = (MacroTerrain.heightMacro(x, z + 16.0) - MacroTerrain.heightMacro(x, z - 16.0)) * (1.0 / 32.0);
        return Math.hypot(gx, gz);
    }

    private static double macroTempAt(double x, double z) {
        return MacroClimate.temperatureAtHeight(x, z, Math.max(63.0, MacroTerrain.heightMacro(x, z)));
    }

    /**
     * 供 Distant Horizons LOD 使用的单列快速采样：返回 {@code {topY, topAct}}（与 {@link #evaluateChunk} 同源），
     * 非蓝冰/冰塔列返回 {@code null}。
     */
    public static int[] sampleColumnForLod(long seed, int wx, int wz, int solidTop, double slope) {
        if (solidTop < 65 || solidTop > 270) return null;
        if (MacroClimate.temperatureAtHeight(wx, wz, solidTop) > -13.5) return null;
        State st = stateFor(seed);

        int gx = Math.floorDiv(wx, SITE_GRID), gz = Math.floorDiv(wz, SITE_GRID);
        int bestY = solidTop;
        byte bestAct = ACT_NONE;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                SeracCluster cl = getCluster(st, seed, gx + dx, gz + dz);
                if (cl.blades.length == 0) continue;
                for (SeracBlade b : cl.blades) {
                    if (!b.inBox(wx, wz)) continue;
                    int hAbove = evalSeracColumnHeight(b, wx, wz, seed);
                    if (hAbove > 0) {
                        int topB = Math.max(b.baseY, solidTop) + hAbove;
                        if (topB > bestY) {
                            bestY = topB;
                            bestAct = evalSeracMaterial(b, wx, wz, hAbove, hAbove, seed);
                        }
                    }
                }
            }
        }
        if (bestAct != ACT_NONE) {
            return new int[] {bestY, bestAct};
        }

        double tCol = MacroClimate.temperatureAtHeight(wx, wz, solidTop);
        double uz = polarUz(wz);
        double uW = wx * POLAR_UX + wz * uz;
        double vW = -wx * uz + wz * POLAR_UX;
        double scourCore = Math.max(sstep01((-18.4 - tCol) / 1.4), sstep01((slope - 0.055) / 0.065));
        double macroBiaRaw = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB1CE11L, uW * 0.42, vW * 1.15, 48.0, 2, 0.5)
            + 0.65 * Math.min(0.45, slope);
        double macroBia = 0.30 + (macroBiaRaw - 0.30) * (0.25 + 0.75 * scourCore);
        if (macroBia > 0.65) return new int[] {solidTop, ACT_BLUE_ICE};
        if (macroBia > 0.52) return new int[] {solidTop, ACT_PACKED_ICE};
        double sastrugi = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB1CE12L, uW * 0.24, vW * 1.38, 14.0, 2, 0.5);
        if (macroBia > 0.35 && sastrugi <= 0.50) return new int[] {solidTop, ACT_PACKED_ICE};
        return new int[] {solidTop, ACT_SNOW_BLOCK};
    }

    /**
     * 区块级蓝冰区/雪浪脊/浅裂隙/分层冰塔林规划；非极寒或无 {@code ICE_SPIKES} 极速返回 {@code null}。
     */
    public static ChunkPlan evaluateChunk(long seed, int x0, int z0, int[][] floorH,
                                          int[][] waterTop, boolean[][] lava, boolean[][] isIceSpikesCol) {
        boolean anyIceCol = false;
        int minF = Integer.MAX_VALUE, maxF = Integer.MIN_VALUE;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int fh = floorH[lz][lx];
                if (fh < minF) minF = fh;
                if (fh > maxF) maxF = fh;
                if (isIceSpikesCol[lz][lx] && waterTop[lz][lx] == WaterFill.NONE && !lava[lz][lx] && fh >= 65) {
                    anyIceCol = true;
                }
            }
        }
        if (maxF < 65 || minF > 275) return null;

        if (!anyIceCol) {
            double hCheck = Math.max(72.0, maxF);
            double tMin = Math.min(MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, hCheck),
                Math.min(Math.min(MacroClimate.temperatureAtHeight(x0, z0, hCheck),
                                  MacroClimate.temperatureAtHeight(x0 + 15.0, z0, hCheck)),
                         Math.min(MacroClimate.temperatureAtHeight(x0, z0 + 15.0, hCheck),
                                  MacroClimate.temperatureAtHeight(x0 + 15.0, z0 + 15.0, hCheck))));
            if (tMin > -9.5) return null;
        }

        State st = stateFor(seed);
        int gx0 = Math.floorDiv(x0 - 32, SITE_GRID);
        int gx1 = Math.floorDiv(x0 + 47, SITE_GRID);
        int gz0 = Math.floorDiv(z0 - 32, SITE_GRID);
        int gz1 = Math.floorDiv(z0 + 47, SITE_GRID);
        List<SeracBlade> blades = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                SeracCluster cl = getCluster(st, seed, gx, gz);
                if (!cl.overlaps(x0, z0)) continue;
                if (blades == null) blades = new ArrayList<>(8);
                for (SeracBlade b : cl.blades) {
                    if (b.cx + b.pad >= x0 && b.cx - b.pad <= x0 + 15
                            && b.cz + b.pad >= z0 && b.cz - b.pad <= z0 + 15) {
                        blades.add(b);
                    }
                }
            }
        }
        if (!anyIceCol && blades == null) return null;

        int planMinY = Math.max(60, minF - 5);
        int planMaxY = Math.min(310, maxF + 22);
        ChunkPlan plan = new ChunkPlan(x0, z0, planMinY, planMaxY);

        // 四角连续宏观坡度与气温双线性插值（跨区块共享角点逐位一致，彻底零区块接缝、零单格整数等高线伪影）
        double s00 = macroSlope32(x0, z0);
        double s10 = macroSlope32(x0 + 16, z0);
        double s01 = macroSlope32(x0, z0 + 16);
        double s11 = macroSlope32(x0 + 16, z0 + 16);
        double t00 = macroTempAt(x0, z0);
        double t10 = macroTempAt(x0 + 16, z0);
        double t01 = macroTempAt(x0, z0 + 16);
        double t11 = macroTempAt(x0 + 16, z0 + 16);

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            double uz = polarUz(wz);
            double fz = lz * (1.0 / 16.0);
            double sL = s00 + (s01 - s00) * fz;
            double sR = s10 + (s11 - s10) * fz;
            double tL = t00 + (t01 - t00) * fz;
            double tR = t10 + (t11 - t10) * fz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int fh = floorH[lz][lx];
                plan.topSolidY[colIdx] = fh;
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx] || fh < 65 || fh > 270) continue;

                double fx = lx * (1.0 / 16.0);
                double slope = sL + (sR - sL) * fx;
                double tCol = tL + (tR - tL) * fx;

                double uW = wx * POLAR_UX + wz * uz;
                double vW = -wx * uz + wz * POLAR_UX;
                double warpU = 9.0 * Relief.fbmPublic(seed ^ 0xB1CE10L, wx, wz, 56.0, 2, 0.5);
                double warpV = 9.0 * Relief.fbmPublic(seed ^ 0xB1CE14L, wx, wz, 56.0, 2, 0.5);
                // 下降风吹蚀强度随低温深度与地形坡度连续渐强，在蓝冰区边缘自然由雪原→压实浮冰→深蓝冰过渡
                double scourCore = Math.max(sstep01((-18.4 - tCol) / 1.4), sstep01((slope - 0.055) / 0.065));
                double macroBiaRaw = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB1CE11L, (uW + warpU) * 0.42, (vW + warpV) * 1.15, 48.0, 2, 0.5)
                    + 0.65 * Math.min(0.45, slope);
                double macroBia = 0.30 + (macroBiaRaw - 0.30) * (0.25 + 0.75 * scourCore);
                double sastrugi = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB1CE12L, uW * 0.24, vW * 1.38, 14.0, 2, 0.5);

                // A) 蓝冰基底 + 顺风雪浪脊 + 局域拉张浅裂隙
                int curTop = fh;
                if (isIceSpikesCol[lz][lx]) {
                    boolean nearRiverOrCoast = fh <= 68 || MacroHydro.riverEdgeDistance(wx, wz) < 7.0;
                    double crevPatch = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB1CE15L, wx, wz, 64.0, 2, 0.5);
                    double crevN = Math.abs(Relief.fbmPublic(seed ^ 0xB1CE13L, (uW + warpU * 1.4) * 1.15, (vW + warpV * 1.4) * 0.34, 22.0, 2, 0.5));
                    boolean hasSeracHere = false;
                    if (blades != null) {
                        for (SeracBlade b : blades) {
                            if (b.inBox(wx, wz)) {
                                hasSeracHere = true;
                                break;
                            }
                        }
                    }
                    // 仅在蓝冰剪切斑块核心内局部切出 1–2 格宽、2–3 格深蓝冰壁浅裂隙（远离群系边缘零截断）
                    if (!nearRiverOrCoast && !hasSeracHere && scourCore > 0.45 && crevPatch > 0.56 && crevN < 0.032
                            && macroBia > 0.50 && slope >= 0.025 && slope < 0.65) {
                        int depth = crevN < 0.014 ? 3 : 2;
                        for (int y = fh; y > fh - depth; y--) {
                            plan.set(colIdx, y, ACT_AIR);
                        }
                        plan.set(colIdx, fh - depth, ACT_BLUE_ICE);
                        plan.set(colIdx, fh - depth - 1, ACT_PACKED_ICE);
                        curTop = fh - depth;
                    } else if (macroBia > 0.52) {
                        byte topIce = macroBia > 0.65 ? ACT_BLUE_ICE : ACT_PACKED_ICE;
                        byte subIce = macroBia > 0.58 ? ACT_BLUE_ICE : ACT_PACKED_ICE;
                        plan.set(colIdx, fh, topIce);
                        plan.set(colIdx, fh - 1, subIce);
                        plan.set(colIdx, fh - 2, ACT_PACKED_ICE);
                        if (macroBia < 0.58 && sastrugi > 0.72) {
                            plan.set(colIdx, fh + 1, ACT_SNOW_LAYER);
                            plan.snowLayers[colIdx] = (byte) (1 + (int) Math.min(2, (sastrugi - 0.72) * 10.0));
                        }
                    } else if (macroBia > 0.35) {
                        plan.set(colIdx, fh - 1, ACT_PACKED_ICE);
                        plan.set(colIdx, fh - 2, ACT_PACKED_ICE);
                        if (sastrugi > 0.50) {
                            plan.set(colIdx, fh, ACT_SNOW_BLOCK);
                            int layers = 1 + (int) Math.min(5, (sastrugi - 0.50) * 14.0);
                            plan.set(colIdx, fh + 1, ACT_SNOW_LAYER);
                            plan.snowLayers[colIdx] = (byte) layers;
                        } else {
                            plan.set(colIdx, fh, sastrugi < 0.28 ? ACT_BLUE_ICE : ACT_PACKED_ICE);
                        }
                    } else {
                        plan.set(colIdx, fh, ACT_SNOW_BLOCK);
                        plan.set(colIdx, fh - 1, ACT_PACKED_ICE);
                    }
                }

                // B) 严格实心接地的非对称棱面冰塔林（Grounded Asymmetric Serac Ridges，彻底零悬空/零碎块）
                if (blades != null) {
                    int bestH = 0;
                    SeracBlade bestBlade = null;
                    int leeSnowH = 0;
                    for (SeracBlade b : blades) {
                        if (!b.inBox(wx, wz)) continue;
                        int hAbove = evalSeracColumnHeight(b, wx, wz, seed);
                        if (hAbove > bestH) {
                            bestH = hAbove;
                            bestBlade = b;
                        }
                        if (hAbove <= 0 && isIceSpikesCol[lz][lx]) {
                            int drift = evalLeewardSnowDrift(b, wx, wz, fh);
                            if (drift > leeSnowH) leeSnowH = drift;
                        }
                    }
                    if (bestBlade != null && bestH > 0) {
                        int topY = Math.min(planMaxY - 1, fh + bestH);
                        // 向下多嵌入 2 格蓝冰/浮冰地基，向上逐格填实到 topY，100% 实心无悬空残块
                        for (int y = Math.max(planMinY, fh - 2); y <= topY; y++) {
                            int dy = Math.max(0, y - fh);
                            byte mat = evalSeracMaterial(bestBlade, wx, wz, dy, bestH, seed);
                            plan.set(colIdx, y, mat);
                        }
                        curTop = topY;
                        // 冰塔缓肩/背风脊偶覆 1 层薄风吹雪帽（严禁覆盖锐利最高尖峰）
                        if (bestH < bestBlade.height * 0.78 && topY + 1 <= planMaxY
                                && isLeewardSide(bestBlade, wx, wz) && hash01(seed, wx, wz, 0xB1CE44L) < 0.45) {
                            plan.set(colIdx, topY + 1, ACT_SNOW_LAYER);
                            plan.snowLayers[colIdx] = (byte) (1 + (int) (2 * hash01(seed, wx, wz, 0xB1CE46L)));
                        }
                    } else if (leeSnowH > 0) {
                        int topY = Math.min(planMaxY - 1, fh + leeSnowH);
                        for (int y = fh + 1; y <= topY; y++) {
                            plan.set(colIdx, y, ACT_SNOW_BLOCK);
                        }
                        curTop = topY;
                        if (topY + 1 <= planMaxY) {
                            plan.set(colIdx, topY + 1, ACT_SNOW_LAYER);
                            plan.snowLayers[colIdx] = (byte) (2 + (int) (3 * hash01(seed, wx, wz, 0xB1CE45L)));
                        }
                    }
                }
                plan.topSolidY[colIdx] = curTop;
            }
        }
        return plan;
    }

    private static SeracCluster getCluster(State st, long seed, int gx, int gz) {
        long key = HashKeys.of(gx, gz);
        SeracCluster cached = st.clusters.get(key);
        if (cached != null) return cached;
        SeracCluster built = buildCluster(seed, gx, gz);
        if (st.clusters.size() > CACHE_MAX) st.clusters.clear();
        st.clusters.put(key, built);
        return built;
    }

    private static SeracCluster buildCluster(long seed, int gx, int gz) {
        double cx = (gx + 0.22 + 0.56 * hash01(seed, gx, gz, 0xB1CE20L)) * SITE_GRID;
        double cz = (gz + 0.22 + 0.56 * hash01(seed, gx, gz, 0xB1CE21L)) * SITE_GRID;
        double baseH = MacroErosion.finalHeight(cx, cz);
        if (baseH < 67.0 || baseH > 260.0) return NO_CLUSTER;
        if (MacroClimate.temperatureAtHeight(cx, cz, baseH) > -14.5) return NO_CLUSTER;
        ClimateZone czSite = MacroClimate.classifyCoarse(cx, cz, baseH);
        if (czSite != ClimateZone.ICE_SPIKES) return NO_CLUSTER;
        if (MacroHydro.riverEdgeDistance(cx, cz) < 10.0) return NO_CLUSTER;

        double hx = (MacroErosion.finalHeight(cx + 8.0, cz) - MacroErosion.finalHeight(cx - 8.0, cz)) / 16.0;
        double hz = (MacroErosion.finalHeight(cx, cz + 8.0) - MacroErosion.finalHeight(cx, cz - 8.0)) / 16.0;
        double slope = Math.hypot(hx, hz);
        if (slope > 0.55) return NO_CLUSTER;

        double shearPatch = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB1CE22L, cx, cz, 96.0, 2, 0.5);
        double spawnProb = 0.28 + 0.44 * sstep01((shearPatch + 1.2 * slope - 0.40) / 0.42);
        if (hash01(seed, gx, gz, 0xB1CE23L) >= spawnProb) return NO_CLUSTER;

        double uz = polarUz(cz);
        // 顺风背风向（冰塔长尾沿顺风伸展，迎风为峻峭蓝冰崖面）
        double downWindX = -POLAR_UX, downWindZ = -uz;
        // 刃脊走向近似垂直极地风向拉张带（±20° 微偏）
        double baseAngle = Math.atan2(uz, POLAR_UX) + Math.PI * 0.5 + (hash01(seed, gx, gz, 0xB1CE24L) - 0.5) * 0.65;
        double cosA = Math.cos(baseAngle), sinA = Math.sin(baseAngle);

        int nBlades = 2 + (int) (3 * hash01(seed, gx, gz, 0xB1CE25L)); // 2..4 座雁行宽基冰塔
        SeracBlade[] arr = new SeracBlade[nBlades];
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < nBlades; k++) {
            double sOff = k == 0 ? 0.0 : ((k % 2 == 1 ? 1.0 : -1.0) * (5.5 + 3.8 * k) + (hash01(seed, gx * 7 + k, gz, 0xB1CE26L) - 0.5) * 3.0);
            double nOff = k == 0 ? 0.0 : ((hash01(seed, gx, gz * 7 + k, 0xB1CE27L) - 0.5) * 12.0);
            double bx = cx + sOff * cosA - nOff * sinA;
            double bz = cz + sOff * sinA + nOff * cosA;
            int bBaseY = (int) Math.floor(MacroErosion.finalHeight(bx, bz));
            double scale = k == 0 ? 1.0 : (0.58 + 0.30 * hash01(seed, gx + k * 13, gz - k * 11, 0xB1CE28L));
            // 宽厚稳健冰塔基座（长轴 6–10 格、短轴 3.5–5.5 格），告别原版细长牙签锥
            double rx = (6.2 + 3.4 * hash01(seed, gx + k, gz, 0xB1CE29L)) * scale;
            double rz = (3.4 + 2.0 * hash01(seed, gx, gz + k, 0xB1CE2AL)) * scale;
            double height = (10.5 + 7.0 * hash01(seed, gx + k * 3, gz + k * 5, 0xB1CE2BL)) * scale;
            double phase = hash01(seed, gx * 5 + k, gz * 3, 0xB1CE2DL) * Math.PI * 2.0;
            double pad = Math.max(rx, rz) * 1.65 + 4.0;
            arr[k] = new SeracBlade(bx, bz, bBaseY, rx, rz, height, cosA, sinA, downWindX, downWindZ, phase, pad);
            if (bx - pad < minX) minX = bx - pad;
            if (bx + pad > maxX) maxX = bx + pad;
            if (bz - pad < minZ) minZ = bz - pad;
            if (bz + pad > maxZ) maxZ = bz + pad;
        }
        return new SeracCluster(arr, minX, maxX, minZ, maxZ);
    }

    /** 计算单列冰塔严格实心高度（非对称迎风陡崖 + 背风缓斜翼脊 + 棱面微阶，天然 100% 接地零悬空）。 */
    private static int evalSeracColumnHeight(SeracBlade b, int wx, int wz, long seed) {
        double dx = wx - b.cx;
        double dz = wz - b.cz;
        double u = dx * b.cosA + dz * b.sinA;     // 沿冰塔刃脊走向
        double v = -dx * b.sinA + dz * b.cosA;    // 垂直刃脊（接近风向）
        double leeDot = dx * b.downWindX + dz * b.downWindZ;
        // 迎风面陡峭压缩（×0.65）、背风面拉长形成风蚀流线尾脊（×1.45）
        double asymScale = leeDot >= 0.0 ? 1.45 : 0.65;
        double nu = Math.abs(u) / b.rx;
        double nv = Math.abs(v) / (b.rz * asymScale);
        if (nu >= 1.0 || nv >= 1.0) return 0;

        // 凿状棱面金字塔/冰脊包络（尖锐主脊线 + 微弱风蚀沟槽扰动）
        double q = Math.pow(nu, 1.32) + Math.pow(nv, 1.42);
        if (q >= 1.0) return 0;
        double ridge = Math.pow(1.0 - q, 1.18);
        double flute = 1.0 + 0.07 * Math.sin(u * 0.9 + b.phase) * (1.0 - ridge);
        double rawH = b.height * ridge * flute;
        // 细微冰川年层理台阶感（仅轻微塑形，绝不造成负斜率悬空）
        int ih = (int) Math.floor(rawH + 0.35);
        return Math.max(0, ih);
    }

    private static boolean isLeewardSide(SeracBlade b, int wx, int wz) {
        return (wx - b.cx) * b.downWindX + (wz - b.cz) * b.downWindZ > 0.6;
    }

    private static byte evalSeracMaterial(SeracBlade b, int wx, int wz, int dy, int colTopH, long seed) {
        double frac = dy / Math.max(1.0, b.height);
        double leeDot = (wx - b.cx) * b.downWindX + (wz - b.cz) * b.downWindZ;
        // 冰川深核与迎风剥蚀陡壁：深邃压实蓝冰
        boolean windward = leeDot < -0.3;
        double band = Math.sin(dy * 0.80 + b.phase);
        if (dy <= colTopH * 0.48 && (windward || colTopH >= b.height * 0.55 || band < -0.25)) {
            return ACT_BLUE_ICE;
        }
        if (windward && frac < 0.72 && band < 0.20) {
            return ACT_BLUE_ICE;
        }
        // 背风低矮尾脊覆压实雪壳（让冰塔顺风自然融入雪原）
        if (leeDot > b.rz * 0.75 && dy >= colTopH - 1 && colTopH <= 4) {
            return ACT_SNOW_BLOCK;
        }
        // 锋利高冰脊偶现半透明晶冰棱边
        if (dy >= colTopH - 1 && frac > 0.62 && hash01(seed, wx + dy * 3, wz - dy * 5, 0xB1CE31L) < 0.35) {
            return ACT_ICE;
        }
        return ACT_PACKED_ICE;
    }

    private static int evalLeewardSnowDrift(SeracBlade b, int wx, int wz, int floorY) {
        double dx = wx - b.cx, dz = wz - b.cz;
        double alongLee = dx * b.downWindX + dz * b.downWindZ;
        double maxLen = b.rz * 2.4 + 4.5;
        if (alongLee <= 0.5 || alongLee > maxLen) return 0;
        double crossLee = Math.abs(-dx * b.downWindZ + dz * b.downWindX);
        double maxCross = b.rx * 0.85;
        if (crossLee >= maxCross) return 0;
        double tAlong = 1.0 - alongLee / maxLen;
        double tCross = 1.0 - crossLee / maxCross;
        int ih = (int) Math.floor(Math.min(3.0, b.height * 0.22) * tAlong * tAlong * tCross);
        return (ih > 0 && Math.abs(floorY - b.baseY) <= 4) ? ih : 0;
    }

    private static double sstep01(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    private static double hash01(long seed, long x, long z, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L + x * 0xBF58476D1CE4E5B9L + z * 0x94D049BB133111EBL;
        h ^= h >>> 30;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 27;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
