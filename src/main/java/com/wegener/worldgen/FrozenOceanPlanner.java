package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 纯 Java 离线可测的极地冻洋分区海冰与冰山规划器：
 * <ul>
 *   <li>近岸固定冰（Fast Ice）与挤压冰脊（Pressure Ridges）；</li>
 *   <li>开阔极海多边形浮冰盘（Voronoi 域扭曲）+ 清晰可通航的深蓝裂隙水道（Leads / Polynya）；</li>
 *   <li>极寒深海平顶桌状冰山（水线波蚀凹槽 + 深水龙骨）与斜棱蓝冰冰山。</li>
 * </ul>
 */
public final class FrozenOceanPlanner {
    private FrozenOceanPlanner() {}

    public static final byte ACT_NONE = 0;
    public static final byte ACT_ICE = 1;
    public static final byte ACT_PACKED_ICE = 2;
    public static final byte ACT_BLUE_ICE = 3;
    public static final byte ACT_SNOW_BLOCK = 4;
    public static final byte ACT_SNOW_LAYER = 5;
    public static final byte ACT_OPEN_WATER = 6;

    private static final int SITE_GRID = 96;
    private static final int CACHE_MAX = 8192;
    private static final IcebergSpec NO_BERG = new IcebergSpec(false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    public static final class ChunkPlan {
        public final int x0, z0, minY, maxY, ySpan;
        public final byte[] actions;
        public final byte[] snowLayers = new byte[256];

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

    private record IcebergSpec(
        boolean tabular,
        double cx, double cz,
        double rx, double rz,
        double cosA, double sinA,
        double hTop, double yKeel,
        double ph1, double ph2,
        double tiltX, double tiltZ,
        double pad
    ) {
        boolean inBox(int wx, int wz) {
            return wx >= cx - pad && wx <= cx + pad && wz >= cz - pad && wz <= cz + pad;
        }
    }

    private static final class State {
        final long seed;
        final long epoch;
        final ConcurrentHashMap<Long, IcebergSpec> bergs = new ConcurrentHashMap<>();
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
        synchronized (FrozenOceanPlanner.class) {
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

    /** 判别极地海冰裂隙水道与开阔水面，防止 {@code freeze_top_layer} 末端重新将其冰封成零碎薄冰。 */
    public static boolean isOpenLeadWater(int wx, int wz) {
        if (!MacroClimate.isBound()) return false;
        double temp = MacroClimate.temperature(wx, wz);
        if (temp > -0.8) return false;
        double mh = MacroTerrain.height(wx, wz);
        if (mh >= 62.5) return false;
        if (MacroHydro.inlandSea(wx, wz) || MacroHydro.isRiverWetColumn(wx, wz)
                || com.wegener.erosion.Drainage.creekSignedEdgeDistance(wx, wz) <= 1.0) return false;
        long seed = MacroClimate.seed();
        State st = stateFor(seed);
        if (hasIcebergAt(st, seed, wx, wz, mh)) return false;
        double[] ice = evalFloeField(seed, wx, wz, temp, mh);
        return ice[0] < 0.5;
    }

    /**
     * 单列极地海冰/冰山 LOD 快速采样，供 DH 远景生成器复用，与 {@link #evaluateChunk} 完全同源。
     * 返回 {@code null} 表示开阔海水（无冰），或 {@code {iceBotY, iceTopY, topAct}}。
     */
    public static int[] sampleColumnIceForLod(long seed, int wx, int wz, int sTop) {
        int[] layers = sampleColumnIceLayersForLod(seed, wx, wz, sTop);
        return layers == null ? null : new int[]{layers[0], layers[1], layers[2]};
    }

    /**
     * 双层极地海冰/冰山 LOD 采样（与 {@link #evaluateChunk} 的 {@code ±40} 冰山扫描及垂直分层同源）。
     * 返回 {@code null} 表示开阔海水（无冰），或 {@code {minIceY, maxIceY, topAct, waistAct, capBotY}}。
     */
    public static int[] sampleColumnIceLayersForLod(long seed, int wx, int wz, int sTop) {
        if (sTop >= 62) return null;
        double tLoc = MacroClimate.temperature(wx, wz);
        if (tLoc > -1.2) return null;
        if (MacroHydro.inlandSea(wx, wz) || MacroHydro.isRiverWetColumn(wx, wz)
                || com.wegener.erosion.Drainage.creekSignedEdgeDistance(wx, wz) <= 1.0) return null;

        State st = stateFor(seed);
        int gx0 = Math.floorDiv(wx - 40, SITE_GRID), gx1 = Math.floorDiv(wx + 40, SITE_GRID);
        int gz0 = Math.floorDiv(wz - 40, SITE_GRID), gz1 = Math.floorDiv(wz + 40, SITE_GRID);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                IcebergSpec sp = getBerg(st, seed, gx, gz);
                if (sp == NO_BERG || !sp.inBox(wx, wz)) continue;
                double qBase = bergNormalizedRadius(seed, sp, wx, wz);
                if (qBase > 1.25) continue;
                int floorGap = Math.max((int) Math.floor(sp.yKeel), sTop + 4);
                if (floorGap >= 62) continue;

                int bergTopY = (int) Math.ceil(sp.hTop) + 2;
                int minIceY = Integer.MAX_VALUE, maxIceY = Integer.MIN_VALUE;
                int minAboveSea = Integer.MAX_VALUE;
                int capBotY = Integer.MIN_VALUE;
                byte prevAct = ACT_NONE, waistAct = ACT_NONE;
                if (sp.tabular) {
                    int maxYHere = (int) Math.floor(sp.hTop + 0.6 * Relief.fbmPublic(seed ^ 0x1B91L, wx, wz, 14.0, 2, 0.5));
                    for (int y = floorGap; y <= Math.min(bergTopY, maxYHere); y++) {
                        double qLim;
                        if (y <= 61) {
                            double deepFrac = (62.0 - y) / Math.max(1.0, 62.0 - floorGap);
                            qLim = 1.06 - 0.28 * deepFrac * deepFrac;
                        } else if (y <= 64) {
                            qLim = 0.88 + 0.04 * (y - 62);
                        } else {
                            double hFrac = (y - 64.0) / Math.max(1.0, maxYHere - 64.0);
                            qLim = 1.0 - 0.05 * hFrac;
                        }
                        if (qBase > qLim) continue;
                        byte act = y >= maxYHere - 1 ? ACT_SNOW_BLOCK
                            : (y >= 62 || (y >= 56 && qBase > qLim - 0.14)) ? ACT_PACKED_ICE
                            : ACT_BLUE_ICE;
                        if (y < minIceY) minIceY = y;
                        if (y >= 62 && y < minAboveSea) minAboveSea = y;
                        maxIceY = y;
                        if (act != prevAct) {
                            waistAct = prevAct;
                            capBotY = y;
                            prevAct = act;
                        }
                    }
                    if (prevAct != ACT_NONE) {
                        if (maxIceY < 62) {
                            return null;
                        }
                        if (minAboveSea != Integer.MAX_VALUE && minAboveSea > 62) {
                            minIceY = minAboveSea;
                        }
                        if (waistAct == ACT_NONE || capBotY < minIceY) {
                            waistAct = prevAct;
                            capBotY = minIceY;
                        }
                        return new int[]{minIceY, maxIceY, prevAct, waistAct, capBotY};
                    }
                } else {
                    double dx = (wx - sp.cx) * sp.cosA + (wz - sp.cz) * sp.sinA;
                    double dz = -(wx - sp.cx) * sp.sinA + (wz - sp.cz) * sp.cosA;
                    double slopeShift = (dx * sp.tiltX + dz * sp.tiltZ) / Math.max(8.0, Math.min(sp.rx, sp.rz));
                    double rough = 2.0 * Relief.fbmPublic(seed ^ 0x1B92L, wx, wz, 12.0, 2, 0.5);
                    double peakLocal = 62.0 + (sp.hTop - 62.0) * Math.max(0.0, 1.0 - Math.pow(Math.max(0.0, qBase + 0.22 * slopeShift), 1.35)) + rough;
                    int maxYHere = (int) Math.floor(peakLocal);
                    for (int y = floorGap; y <= Math.min(bergTopY, Math.max(62, maxYHere)); y++) {
                        double qLim = y <= 61
                            ? 1.08 - 0.30 * ((62.0 - y) / Math.max(1.0, 62.0 - floorGap))
                            : (y <= 63 ? 0.90 : 1.0);
                        if (qBase > qLim || (y > 62 && y > maxYHere)) continue;
                        byte act;
                        if (y == maxYHere && maxYHere >= 65 && slopeShift < -0.05) act = ACT_SNOW_BLOCK;
                        else if (y <= 65 || (y >= maxYHere - 1 && isBlueIceVein(seed, wx, y, wz))) act = ACT_BLUE_ICE;
                        else act = ACT_PACKED_ICE;
                        if (y < minIceY) minIceY = y;
                        maxIceY = y;
                        if (act != prevAct) {
                            waistAct = prevAct;
                            capBotY = y;
                            prevAct = act;
                        }
                    }
                    if (prevAct != ACT_NONE) {
                        if (maxIceY < 62) {
                            return null;
                        }
                        byte bodyWaist = maxIceY > 65 ? ACT_PACKED_ICE : ACT_BLUE_ICE;
                        byte topAct = (maxIceY == maxYHere && maxYHere >= 65 && slopeShift < -0.05)
                            ? ACT_SNOW_BLOCK
                            : ((maxIceY <= 65 || isBlueIceVein(seed, wx, maxIceY, wz)) ? ACT_BLUE_ICE : ACT_PACKED_ICE);
                        if (maxIceY > 65 && topAct != bodyWaist) {
                            return new int[]{minIceY, maxIceY, topAct, bodyWaist, maxIceY};
                        }
                        if (waistAct == ACT_NONE || capBotY < minIceY) {
                            waistAct = topAct;
                            capBotY = minIceY;
                        }
                        return new int[]{minIceY, maxIceY, topAct, waistAct, capBotY};
                    }
                }
            }
        }

        double[] res = evalFloeField(seed, wx, wz, tLoc, MacroTerrain.height(wx, wz));
        if (res[0] < 0.5) return null;
        int ridgeH = (int) Math.round(res[2]);
        int iceTop = 62 + ridgeH + (ridgeH == 0 && res[3] > 1.5 ? 1 : 0);
        byte topAct = res[3] > 0.5
            ? ACT_SNOW_BLOCK
            : (ridgeH > 0 ? ACT_PACKED_ICE : (byte) Math.round(res[1]));
        if (topAct == ACT_SNOW_BLOCK && iceTop > 62) {
            return new int[]{62, iceTop, ACT_SNOW_BLOCK, ACT_PACKED_ICE, iceTop};
        }
        return new int[]{62, iceTop, topAct, topAct, 62};
    }

    public static ChunkPlan evaluateChunk(long seed, int x0, int z0, int[] surfFloor) {
        int minSurf = Integer.MAX_VALUE;
        for (int s : surfFloor) {
            if (s < minSurf) minSurf = s;
        }
        if (minSurf >= 62) return null;

        double tMin = Math.min(MacroClimate.temperature(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.temperature(x0, z0), MacroClimate.temperature(x0 + 15.0, z0)),
                     Math.min(MacroClimate.temperature(x0, z0 + 15.0), MacroClimate.temperature(x0 + 15.0, z0 + 15.0))));
        if (tMin > -1.0) return null;

        State st = stateFor(seed);
        int gx0 = Math.floorDiv(x0 - 40, SITE_GRID), gx1 = Math.floorDiv(x0 + 55, SITE_GRID);
        int gz0 = Math.floorDiv(z0 - 40, SITE_GRID), gz1 = Math.floorDiv(z0 + 55, SITE_GRID);
        List<IcebergSpec> activeBergs = null;
        int topY = 64, botY = 62;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                IcebergSpec sp = getBerg(st, seed, gx, gz);
                if (sp == NO_BERG) continue;
                if (x0 + 15 < sp.cx - sp.pad || x0 > sp.cx + sp.pad || z0 + 15 < sp.cz - sp.pad || z0 > sp.cz + sp.pad) continue;
                if (activeBergs == null) activeBergs = new ArrayList<>(2);
                activeBergs.add(sp);
                topY = Math.max(topY, (int) Math.ceil(sp.hTop) + 2);
                botY = Math.min(botY, (int) Math.floor(sp.yKeel));
            }
        }

        ChunkPlan plan = null;
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                if (sTop >= 62) continue;

                double tLoc = MacroClimate.temperature(wx, wz);
                if (tLoc > -1.2) continue;
                if (MacroHydro.inlandSea(wx, wz) || MacroHydro.isRiverWetColumn(wx, wz)
                        || com.wegener.erosion.Drainage.creekSignedEdgeDistance(wx, wz) <= 1.0) continue;

                // 1) 极寒深海大型桌状与斜棱冰山
                boolean coveredByBerg = false;
                if (activeBergs != null) {
                    for (IcebergSpec berg : activeBergs) {
                        if (!berg.inBox(wx, wz)) continue;
                        if (stampBergColumn(seed, berg, wx, wz, colIdx, sTop,
                                plan == null ? (plan = new ChunkPlan(x0, z0, botY, topY)) : plan)) {
                            coveredByBerg = true;
                            break;
                        }
                    }
                }
                if (coveredByBerg) continue;

                // 2) 分区海冰与可通航裂隙航道
                double mh = MacroTerrain.height(wx, wz);
                double[] res = evalFloeField(seed, wx, wz, tLoc, mh);
                if (res[0] < 0.5) {
                    if (plan == null) plan = new ChunkPlan(x0, z0, botY, topY);
                    plan.set(colIdx, 62, ACT_OPEN_WATER);
                    continue;
                }

                if (plan == null) plan = new ChunkPlan(x0, z0, botY, topY);
                byte surfaceIce = (byte) Math.round(res[1]);
                plan.set(colIdx, 62, surfaceIce);

                int ridgeH = (int) Math.round(res[2]);
                if (ridgeH > 0) {
                    for (int y = 63; y <= 62 + ridgeH; y++) {
                        plan.set(colIdx, y, y == 62 + ridgeH && res[3] > 0.5 ? ACT_SNOW_BLOCK : ACT_PACKED_ICE);
                    }
                } else if (res[3] > 1.5) {
                    plan.set(colIdx, 63, ACT_SNOW_BLOCK);
                } else if (res[3] > 0.5) {
                    if (surfaceIce == ACT_PACKED_ICE || surfaceIce == ACT_ICE) {
                        plan.set(colIdx, 62, ACT_SNOW_BLOCK);
                    }
                    plan.set(colIdx, 63, ACT_SNOW_LAYER);
                    plan.snowLayers[colIdx] = (byte) Math.max(1, Math.min(4, (int) Math.round(res[4])));
                }
            }
        }
        return plan;
    }

    private static boolean hasIcebergAt(State st, long seed, int wx, int wz, double mh) {
        if (mh > 52.0) return false;
        int gx = Math.floorDiv(wx, SITE_GRID), gz = Math.floorDiv(wz, SITE_GRID);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                IcebergSpec sp = getBerg(st, seed, gx + dx, gz + dz);
                if (sp == NO_BERG || !sp.inBox(wx, wz)) continue;
                double q = bergNormalizedRadius(seed, sp, wx, wz);
                if (q <= 1.05) return true;
            }
        }
        return false;
    }

    /**
     * 返回 {icePresent(0/1), baseIceAct, ridgeHeight, snowMode(0=none,1=layer,2=block), snowLayerDepth}。
     */
    private static double[] evalFloeField(long seed, double x, double z, double tLoc, double macroH) {
        double wx = x + 6.5 * Relief.fbmPublic(seed ^ 0xF40E1L, x, z, 36.0, 2, 0.5);
        double wz = z + 6.5 * Relief.fbmPublic(seed ^ 0xF40E2L, x, z, 36.0, 2, 0.5);
        final double cell = 30.0;
        long ix0 = (long) Math.floor(wx / cell), iz0 = (long) Math.floor(wz / cell);
        double d1 = 1e12, d2 = 1e12;
        long bestId = 0L;
        for (long oz = iz0 - 1; oz <= iz0 + 1; oz++) {
            for (long ox = ix0 - 1; ox <= ix0 + 1; ox++) {
                double px = (ox + 0.18 + 0.64 * hash01(seed, ox, oz, 11)) * cell;
                double pz = (oz + 0.18 + 0.64 * hash01(seed, ox, oz, 12)) * cell;
                double ds = (wx - px) * (wx - px) + (wz - pz) * (wz - pz);
                if (ds < d1) {
                    d2 = d1;
                    d1 = ds;
                    bestId = ox * 73856093L ^ oz * 19349663L;
                } else if (ds < d2) {
                    d2 = ds;
                }
            }
        }
        double edge = (Math.sqrt(d2) - Math.sqrt(d1)) / cell;
        double shoreBand = sstep(46.0, 56.0, macroH) * sstep(-1.5, -4.5, tLoc);

        // 主可通航极地水路网（低频连续裂隙线，不受局部碎噪打断）
        double polynyaNoise = Math.abs(Relief.fbmPublic(seed ^ 0x1EAD5L, x, z, 190.0, 2, 0.5));
        double leadThreshold = 0.095 * (1.0 - 0.55 * shoreBand) * (1.0 - 0.35 * sstep(-4.0, -14.0, tLoc));
        if (polynyaNoise < leadThreshold) {
            return new double[]{0.0, ACT_OPEN_WATER, 0.0, 0.0, 0.0};
        }

        // 近岸固定冰（Fast Ice）与挤压冰脊
        if (shoreBand >= 0.58) {
            if (edge < 0.045) {
                return new double[]{0.0, ACT_OPEN_WATER, 0.0, 0.0, 0.0};
            }
            double ridgeMask = sstep(0.11, 0.055, edge) * (0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x91D6EL, x, z, 28.0, 2, 0.5));
            int ridgeH = ridgeMask > 0.72 ? 2 : ridgeMask > 0.52 ? 1 : 0;
            double snowN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A0F1L, x, z, 24.0, 2, 0.5);
            double snowMode = snowN > 0.32 ? 2.0 : (snowN > 0.12 ? 1.0 : 0.0);
            double layer = 1.0 + Math.floor(3.0 * Math.max(0.0, (snowN - 0.12) / 0.20));
            return new double[]{1.0, ACT_PACKED_ICE, ridgeH, snowMode, layer};
        }

        // 浮冰带（Drift Floe Zone）：冷度越高浮冰覆盖率越高，但保留清晰冰间裂隙水道（Leads）
        double coldFrac = sstep(-1.2, -11.5, tLoc);
        double floeKeep = 0.22 + 0.72 * coldFrac;
        double cellHash = hash01(seed, (int) (bestId >> 32), (int) bestId, 17);
        double regional = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xF10E9L, x, z, 160.0, 2, 0.5);
        if (cellHash > floeKeep * (0.65 + 0.45 * regional)) {
            return new double[]{0.0, ACT_OPEN_WATER, 0.0, 0.0, 0.0};
        }

        double leadHalf = 0.075 + 0.085 * (1.0 - coldFrac);
        if (edge <= leadHalf) {
            return new double[]{0.0, ACT_OPEN_WATER, 0.0, 0.0, 0.0};
        }
        double featherWidth = leadHalf + 0.065;
        if (edge <= featherWidth) {
            return new double[]{1.0, ACT_ICE, 0.0, 0.0, 0.0};
        }

        double thickHash = hash01(seed, (int) (bestId >> 16), (int) (bestId * 31L), 19);
        double snowMode = 0.0;
        double layer = 0.0;
        int ridgeH = 0;
        double drift = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A0F2L, x, z, 22.0, 2, 0.5);
        if (tLoc <= -6.0 && edge <= featherWidth + 0.045 && ridgeNoise(seed, x, z) > 0.68) {
            ridgeH = 1;
            snowMode = 1.0;
        } else if ((thickHash < 0.48 || tLoc <= -7.5) && drift > 0.42) {
            snowMode = drift > 0.68 ? 2.0 : 1.0;
            layer = 1.0 + Math.floor(3.0 * Math.min(1.0, (drift - 0.42) / 0.26));
        }
        return new double[]{1.0, ACT_PACKED_ICE, ridgeH, snowMode, layer};
    }

    private static double ridgeNoise(long seed, double x, double z) {
        return 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x91D61L, x, z, 19.0, 2, 0.5);
    }

    private static boolean stampBergColumn(long seed, IcebergSpec sp, int wx, int wz, int colIdx, int sTop,
                                           ChunkPlan plan) {
        double qBase = bergNormalizedRadius(seed, sp, wx, wz);
        if (qBase > 1.25) return false;
        int bergBotY = (int) Math.floor(sp.yKeel);
        int bergTopY = (int) Math.ceil(sp.hTop) + 2;
        int floorGap = Math.max(bergBotY, sTop + 4);
        if (floorGap >= 62) return false;

        boolean placedAny = false;
        if (sp.tabular) {
            int maxYHere = (int) Math.floor(sp.hTop + 0.6 * Relief.fbmPublic(seed ^ 0x1B91L, wx, wz, 14.0, 2, 0.5));
            for (int y = floorGap; y <= Math.min(bergTopY, maxYHere); y++) {
                double qLim;
                if (y <= 61) {
                    // 下部冰山龙骨微向外张，逐步向深水收尖
                    double deepFrac = (62.0 - y) / Math.max(1.0, 62.0 - floorGap);
                    qLim = 1.06 - 0.28 * deepFrac * deepFrac;
                } else if (y <= 64) {
                    // 水线波蚀内凹槽（1.5–2 格内切，突出桌状冰崖悬感）
                    qLim = 0.88 + 0.04 * (y - 62);
                } else {
                    double hFrac = (y - 64.0) / Math.max(1.0, maxYHere - 64.0);
                    qLim = 1.0 - 0.05 * hFrac;
                }
                if (qBase > qLim) continue;
                byte act;
                if (y >= maxYHere - 1) {
                    act = ACT_SNOW_BLOCK;
                } else if (y >= 62) {
                    act = ACT_PACKED_ICE;
                } else if (y >= 56 && qBase > qLim - 0.14) {
                    act = ACT_PACKED_ICE;
                } else {
                    act = ACT_BLUE_ICE;
                }
                plan.set(colIdx, y, act);
                placedAny = true;
            }
        } else {
            double dx = (wx - sp.cx) * sp.cosA + (wz - sp.cz) * sp.sinA;
            double dz = -(wx - sp.cx) * sp.sinA + (wz - sp.cz) * sp.cosA;
            double slopeShift = (dx * sp.tiltX + dz * sp.tiltZ) / Math.max(8.0, Math.min(sp.rx, sp.rz));
            double rough = 2.0 * Relief.fbmPublic(seed ^ 0x1B92L, wx, wz, 12.0, 2, 0.5);
            double peakLocal = 62.0 + (sp.hTop - 62.0) * Math.max(0.0, 1.0 - Math.pow(Math.max(0.0, qBase + 0.22 * slopeShift), 1.35)) + rough;
            int maxYHere = (int) Math.floor(peakLocal);
            for (int y = floorGap; y <= Math.min(bergTopY, Math.max(62, maxYHere)); y++) {
                double qLim = y <= 61
                    ? 1.08 - 0.30 * ((62.0 - y) / Math.max(1.0, 62.0 - floorGap))
                    : (y <= 63 ? 0.90 : 1.0);
                if (qBase > qLim || (y > 62 && y > maxYHere)) continue;
                byte act;
                if (y == maxYHere && maxYHere >= 65 && slopeShift < -0.05) {
                    act = ACT_SNOW_BLOCK;
                } else if (y <= 65 || y >= maxYHere - 1 && isBlueIceVein(seed, wx, y, wz)) {
                    act = ACT_BLUE_ICE;
                } else {
                    act = ACT_PACKED_ICE;
                }
                plan.set(colIdx, y, act);
                placedAny = true;
            }
        }
        return placedAny;
    }

    private static boolean isBlueIceVein(long seed, int wx, int y, int wz) {
        return Relief.fbmPublic(seed ^ 0x1B94L, wx + y * 0.65, wz - y * 0.65, 9.0, 2, 0.5) > 0.36;
    }

    private static double bergNormalizedRadius(long seed, IcebergSpec sp, double wx, double wz) {
        double dx = wx - sp.cx, dz = wz - sp.cz;
        double lx = dx * sp.cosA + dz * sp.sinA;
        double lz = -dx * sp.sinA + dz * sp.cosA;
        double ang = Math.atan2(lz, lx);
        double shape = 1.0 + 0.14 * Math.cos(3.0 * ang + sp.ph1)
            + 0.10 * Math.sin(4.0 * ang + sp.ph2)
            + 0.08 * Relief.fbmPublic(seed ^ 0x1B93L, wx, wz, 16.0, 2, 0.5);
        return Math.hypot(lx / (sp.rx * shape), lz / (sp.rz * shape));
    }

    private static IcebergSpec getBerg(State st, long seed, int gx, int gz) {
        long k = HashKeys.of(gx, gz);
        IcebergSpec cached = st.bergs.get(k);
        if (cached != null) return cached;

        IcebergSpec built = buildBerg(seed, gx, gz);
        if (st.bergs.size() > CACHE_MAX) st.bergs.clear();
        IcebergSpec prev = st.bergs.putIfAbsent(k, built);
        return prev != null ? prev : built;
    }

    private static IcebergSpec buildBerg(long seed, int gx, int gz) {
        double bx = (gx + 0.22 + 0.56 * hash01(seed, gx, gz, 1)) * SITE_GRID;
        double bz = (gz + 0.22 + 0.56 * hash01(seed, gx, gz, 2)) * SITE_GRID;
        double mh = MacroTerrain.height(bx, bz);
        if (mh > 44.0) return NO_BERG;
        double temp = MacroClimate.temperature(bx, bz);
        if (temp > -3.5) return NO_BERG;
        if (MacroHydro.inlandSea(bx, bz) || MacroHydro.riverEdgeDistance(bx, bz) <= 120.0) return NO_BERG;
        if (MacroTerrain.height(bx + 32.0, bz) > 52.0 || MacroTerrain.height(bx - 32.0, bz) > 52.0
                || MacroTerrain.height(bx, bz + 32.0) > 52.0 || MacroTerrain.height(bx, bz - 32.0) > 52.0) {
            return NO_BERG;
        }
        double spawnProb = 0.28 * sstep(-3.5, -12.0, temp);
        if (hash01(seed, gx, gz, 3) >= spawnProb) return NO_BERG;

        boolean tabular = hash01(seed, gx, gz, 4) < 0.60;
        double rx = tabular ? (13.0 + 11.0 * hash01(seed, gx, gz, 5)) : (10.0 + 7.0 * hash01(seed, gx, gz, 5));
        double rz = tabular ? (11.0 + 10.0 * hash01(seed, gx, gz, 6)) : (9.0 + 6.0 * hash01(seed, gx, gz, 6));
        double ang = 6.28318 * hash01(seed, gx, gz, 7);
        double hTop = tabular ? (71.0 + 9.0 * hash01(seed, gx, gz, 8)) : (76.0 + 12.0 * hash01(seed, gx, gz, 8));
        double yKeel = tabular ? (46.0 + 6.0 * hash01(seed, gx, gz, 9)) : (43.0 + 6.0 * hash01(seed, gx, gz, 9));
        double ph1 = 6.28318 * hash01(seed, gx, gz, 10);
        double ph2 = 6.28318 * hash01(seed, gx, gz, 11);
        double tAng = 6.28318 * hash01(seed, gx, gz, 12);
        double pad = Math.max(rx, rz) * 1.40 + 2.0;
        return new IcebergSpec(tabular, bx, bz, rx, rz, Math.cos(ang), Math.sin(ang),
            hTop, yKeel, ph1, ph2, Math.cos(tAng), Math.sin(tAng), pad);
    }

    private static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    private static double hash01(long seed, long x, long z, long salt) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xBF58476D1CE4E5B9L) ^ (salt * 0x94D049BB133111EBL);
        h ^= (h >>> 30);
        h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 27);
        h *= 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        return ((h >>> 11) & 0x1FFFFFFFFFFFFFL) * (1.0 / (double) (1L << 53));
    }
}
