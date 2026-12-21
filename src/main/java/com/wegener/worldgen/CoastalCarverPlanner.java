package com.wegener.worldgen;

import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 纯 Java 离线可测的海蚀洞 / 岬角海蚀拱 / 海蚀崖底蚀凹槽 3D 体素雕刻规划器（阶段 2B）。
 *
 * <p>零 {@code net.minecraft.*} 依赖：仅在海蚀权重 {@code erosionW >= 0.40} 的高能岩岸运作，
 * 避开内陆海与河口水道，并对拱顶上覆松散砂砾自动标记 {@link #ACT_SOLIDIFY_ROOF} 加固，保证至少 3 格坚实岩顶。</p>
 */
public final class CoastalCarverPlanner {
    private CoastalCarverPlanner() {}

    public static final byte ACT_KEEP = 0;
    public static final byte ACT_AIR = 1;
    public static final byte ACT_WATER = 2;
    public static final byte ACT_SOLIDIFY_ROOF = 3;
    public static final byte ACT_SEAL_WATER = 4;

    private static final int SITE_GRID = 48;
    private static final int CACHE_MAX = 24_000;

    private static final class Site {
        final boolean isArch;
        final double x0, z0, x1, z1, hw, archH, floorY;
        final double phase, tilt, skew;
        final double minX, maxX, minZ, maxZ;
        Site(boolean isArch, double x0, double z0, double x1, double z1,
             double hw, double archH, double floorY, double phase, double tilt, double skew) {
            this.isArch = isArch;
            this.x0 = x0; this.z0 = z0; this.x1 = x1; this.z1 = z1;
            this.hw = hw; this.archH = archH; this.floorY = floorY;
            this.phase = phase; this.tilt = tilt; this.skew = skew;
            double pad = hw * 1.45 + 8.0;
            this.minX = Math.min(x0, x1) - pad;
            this.maxX = Math.max(x0, x1) + pad;
            this.minZ = Math.min(z0, z1) - pad;
            this.maxZ = Math.max(z0, z1) + pad;
        }
        boolean inBox(double x, double z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    private static final Site NO_SITE = new Site(false, 0, 0, 0, 0, 0, 0, 60, 0, 0, 0);

    private static final class State {
        final long seed;
        final long epoch;
        final ConcurrentHashMap<Long, Site> sites = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE;

    public static void clearState() {
        STATE = null;
    }

    private static State stateFor(long seed) {
        long e = com.wegener.util.SeedEpoch.world();
        State st = STATE;
        if (st != null && st.seed == seed && st.epoch == e) return st;
        if (!com.wegener.terrain.macro.MacroTerrain.isBoundTo(seed)) {
            return new State(seed, e);
        }
        synchronized (CoastalCarverPlanner.class) {
            st = STATE;
            if (st == null || st.seed != seed || st.epoch != e) {
                st = new State(seed, e);
                STATE = st;
            }
            return st;
        }
    }

    public static final class ChunkPlan {
        public final int x0, z0, minY, maxY, ySpan;
        public final byte[] actions;
        public ChunkPlan(int x0, int z0, int minY, int maxY) {
            this.x0 = x0; this.z0 = z0; this.minY = minY; this.maxY = maxY;
            this.ySpan = maxY - minY + 1;
            this.actions = new byte[256 * this.ySpan];
        }
        public byte actionAt(int lx, int y, int lz) {
            if (y < minY || y > maxY) return ACT_KEEP;
            return actions[((lz << 4) | lx) * ySpan + (y - minY)];
        }
        void set(int colIdx, int y, byte act) {
            if (y >= minY && y <= maxY) actions[colIdx * ySpan + (y - minY)] = act;
        }
    }

    /** 评估单区块 3D 海岸侵蚀雕刻计划（无侵蚀岩岸返回 null，全内陆/深海零分配早退）。 */
    public static ChunkPlan evaluateChunk(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        int minSurf = Integer.MAX_VALUE, maxSurf = Integer.MIN_VALUE;
        for (int s : surfFloor) {
            if (s < minSurf) minSurf = s;
            if (s > maxSurf) maxSurf = s;
        }
        if (minSurf > 180 || maxSurf < 61) return null;

        double maxEr = CoastalDynamics.info(x0 + 8.0, z0 + 8.0)[0];
        for (int dz = -36; dz <= 52 && maxEr < 0.15; dz += 44) {
            for (int dx = -36; dx <= 52; dx += 44) {
                double er = CoastalDynamics.info(x0 + dx, z0 + dz)[0];
                if (er > maxEr) maxEr = er;
            }
        }
        if (maxEr < 0.15) return null;

        State st = stateFor(seed);
        int gx0 = Math.floorDiv(x0 - 52, SITE_GRID), gx1 = Math.floorDiv(x0 + 67, SITE_GRID);
        int gz0 = Math.floorDiv(z0 - 52, SITE_GRID), gz1 = Math.floorDiv(z0 + 67, SITE_GRID);
        java.util.List<Site> active = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Site s = getSite(st, seed, gx, gz);
                if (s == NO_SITE) continue;
                if (x0 + 16 < s.minX || x0 - 1 > s.maxX || z0 + 16 < s.minZ || z0 - 1 > s.maxZ) continue;
                if (active == null) active = new java.util.ArrayList<>(2);
                active.add(s);
            }
        }

        int hardMin = Math.max(minBuildY + 4, 57);
        int hardMax = Math.min(84, maxSurf);
        if (hardMax <= hardMin) return null;

        ChunkPlan plan = null;
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                if (sTop < 61) continue;

                double[] cd = CoastalDynamics.info(wx, wz);
                double dEff = cd[5] - cd[10];
                // A. Option A: 高能海蚀崖底部竖向修直与浪溅带分段波切基槽（含 3D 岩顶加固）
                if (cd[0] >= 0.40 && dEff >= -1.5 && dEff <= 13.5
                        && WaterFill.top(wx, wz) == WaterFill.NONE
                        && WaterFill.lavaTop(wx, wz) == WaterFill.NONE
                        && !MacroHydro.inlandSea(wx, wz)
                        && !MacroHydro.isRiverWetColumn(wx, wz)
                        && Drainage.creekSignedEdgeDistance(wx, wz) > 8.0
                        && MacroErosion.deltaU(wx, wz) > 1.8) {
                    double[] np = evalNotchParams(seed, wx, wz, cd);
                    double notchReach = np[0], maxNotchH = np[1], notchIntensity = np[2];
                    if (notchReach > 0.0 && dEff <= notchReach && connectsNotchToOpenSea(seed, wx, wz, cd[6], cd[7])) {
                        if (sTop <= 67 && dEff <= notchReach - 1.5) {
                            if (plan == null) plan = new ChunkPlan(x0, z0, hardMin, hardMax);
                            for (int y = Math.max(hardMin, 61); y <= Math.min(hardMax, sTop); y++) {
                                plan.set(colIdx, y, y <= 62 ? ACT_WATER : ACT_AIR);
                            }
                        } else if (sTop >= 68) {
                            double frac = Math.max(0.0, Math.min(1.0, (dEff - 0.8) / Math.max(1.8, notchReach - 0.8)));
                            double archCurve = Math.sqrt(Math.max(0.0, 1.0 - frac * frac));
                            int rawNotchTop = 62 + (int) Math.round(maxNotchH * archCurve);
                            int ceilY = Math.min(sTop - 4, rawNotchTop);
                            int floorY = frac > 0.72 ? 62 : (cd[8] > 0.65 && notchIntensity > 0.65 ? 60 : 61);
                            if (ceilY >= 63) {
                                if (plan == null) plan = new ChunkPlan(x0, z0, hardMin, hardMax);
                                for (int y = Math.max(hardMin, floorY); y <= ceilY; y++) {
                                    plan.set(colIdx, y, y <= 62 ? ACT_WATER : ACT_AIR);
                                }
                                for (int y = ceilY + 1; y <= Math.min(hardMax, Math.min(sTop, ceilY + 4)); y++) {
                                    plan.set(colIdx, y, ACT_SOLIDIFY_ROOF);
                                }
                            }
                        }
                    }
                }

                // B. 3D 构造节理裂隙海蚀洞与非对称海蚀拱（敞口直通外海）
                if (active != null) {
                    boolean colHydroChecked = false;
                    boolean colHydroBlocked = false;
                    for (Site s : active) {
                        if (!s.inBox(wx, wz)) continue;
                        if (!colHydroChecked) {
                            colHydroChecked = true;
                            colHydroBlocked = WaterFill.top(wx, wz) != WaterFill.NONE
                                || WaterFill.lavaTop(wx, wz) != WaterFill.NONE
                                || MacroHydro.inlandSea(wx, wz)
                                || MacroHydro.isRiverWetColumn(wx, wz)
                                || com.wegener.erosion.Drainage.creekSignedEdgeDistance(wx, wz) <= 6.0
                                || MacroErosion.deltaU(wx, wz) <= 1.8;
                        }
                        if (colHydroBlocked) break;
                        double ex = s.x1 - s.x0, ez = s.z1 - s.z0;
                        double l2 = ex * ex + ez * ez;
                        if (l2 < 1e-6) continue;
                        double u = ((wx - s.x0) * ex + (wz - s.z0) * ez) / l2;
                        if (u < -0.04 || u > 1.04) continue;
                        double uClamped = Math.max(0.0, Math.min(1.0, u));
                        double ax = s.x0 + ex * uClamped, az = s.z0 + ez * uClamped;
                        double len = Math.sqrt(l2);
                        double nx = -ez / len, nz = ex / len;
                        double uSkew = s.isArch ? Math.max(0.0, Math.min(1.0, uClamped + s.skew * Math.sin(uClamped * Math.PI))) : uClamped;
                        double wob = s.isArch
                            ? 0.9 * Math.sin(uSkew * Math.PI * 2.0 + s.phase)
                            : 2.3 * Math.sin(uClamped * Math.PI * 1.65 + s.phase) + 1.35 * Relief.fbmPublic(seed ^ 0x5EC41L, ax, az, 16.0, 2, 0.5);
                        double cx = ax + nx * wob, cz = az + nz * wob;
                        double envHW;
                        if (s.isArch) {
                            envHW = s.hw * (0.86 + 0.26 * Math.cos((uSkew - 0.5) * Math.PI * 1.4)
                                + 0.22 * Relief.fbmPublic(seed ^ 0xA4C41L, wx, wz, 13.0, 2, 0.5));
                        } else {
                            double tIn = uClamped < 0.30
                                ? 0.72 + 0.58 * sstep01(uClamped / 0.30)
                                : uClamped < 0.74
                                    ? 1.30 + 0.16 * Math.sin((uClamped - 0.30) * Math.PI * 3.0)
                                    : Math.max(0.28, 1.30 * Math.sqrt(Math.max(0.0, 1.0 - Math.pow((uClamped - 0.74) / 0.26, 2.0))));
                            envHW = s.hw * tIn * (1.0 + 0.18 * Relief.fbmPublic(seed ^ 0x5EC42L, wx, wz, 11.0, 2, 0.5));
                        }
                        envHW = Math.max(0.9, envHW);
                        double roughDist = Math.hypot(wx - cx, wz - cz);
                        if (roughDist > envHW + Math.abs(s.tilt) * 8.0 + 1.2) continue;

                        double ceilRough = 1.6 * Relief.fbmPublic(seed ^ 0xC3110L, wx, wz, 9.0, 2, 0.5);
                        double hScale = s.isArch
                            ? (0.85 + 0.22 * Math.sin(uSkew * Math.PI + s.skew * 2.0))
                            : (uClamped < 0.28 ? 1.20 : 1.12 - 0.44 * sstep01((uClamped - 0.28) / 0.68));
                        double archBaseY = 62.0 + s.archH * hScale + ceilRough;
                        int floorY = Math.max(hardMin, (int) Math.round(s.floorY + 0.8 * Math.max(0.0, roughDist / envHW)));

                        boolean openMouthZone = s.isArch
                            ? (uClamped * len < 5.5 || (1.0 - uClamped) * len < 5.5 || sTop <= 67)
                            : (uClamped * len < 7.5 || dEff <= 4.5 || sTop <= 67);
                        boolean allowSkyBreakout = openMouthZone && (sTop <= 67 || archBaseY >= sTop - 2.0);
                        int maxCheckY = Math.min(hardMax, allowSkyBreakout ? sTop : (sTop - (s.isArch ? 3 : 4)));
                        int maxCeilCarved = Integer.MIN_VALUE;

                        for (int y = floorY; y <= Math.min(maxCheckY, (int) Math.ceil(archBaseY) + 1); y++) {
                            double shiftY = (y - 63.0) * s.tilt;
                            double dY = Math.hypot(wx - (cx + nx * shiftY), wz - (cz + nz * shiftY));
                            // 水线波切扩腰 + 裂缝向上略收窄，造出真实斜向海蚀裂缝与崩塌穹腔截面
                            double waistFlare = Math.exp(-Math.pow((y - 62.3) / 1.5, 2.0)) * 0.70;
                            double domeNarrow = y > 64 ? 1.0 - 0.34 * sstep01((y - 64.0) / Math.max(2.0, s.archH)) : 1.0;
                            double hwAtY = envHW * domeNarrow + waistFlare;
                            if (dY > hwAtY) continue;
                            double latRatio = dY / Math.max(0.5, hwAtY);
                            double archProf = Math.sqrt(Math.max(0.0, 1.0 - latRatio * latRatio));
                            int localMaxY = (int) Math.round(62.0 + (archBaseY - 62.0) * archProf);
                            if (openMouthZone && sTop >= 68 && localMaxY > sTop - 3 && localMaxY < sTop) {
                                localMaxY = allowSkyBreakout ? Math.min(hardMax, sTop) : (sTop - 3);
                            }
                            int effCap = Math.min(maxCheckY, localMaxY);
                            if (y > effCap) continue;
                            if (!openMouthZone && y >= 63 && effCap < 63) continue;
                            if (plan == null) plan = new ChunkPlan(x0, z0, hardMin, hardMax);
                            plan.set(colIdx, y, y <= 62 ? ACT_WATER : ACT_AIR);
                            if (y > maxCeilCarved) maxCeilCarved = y;
                        }
                        if (maxCeilCarved > Integer.MIN_VALUE && maxCeilCarved < sTop) {
                            if (allowSkyBreakout && sTop >= 68 && maxCeilCarved >= sTop - 2) {
                                for (int y = maxCeilCarved + 1; y <= Math.min(hardMax, sTop); y++) {
                                    plan.set(colIdx, y, ACT_AIR);
                                }
                                maxCeilCarved = Math.min(hardMax, sTop);
                            } else {
                                for (int y = maxCeilCarved + 1; y <= Math.min(hardMax, Math.min(sTop, maxCeilCarved + 4)); y++) {
                                    if (plan.actionAt(lx, y, lz) == ACT_KEEP) {
                                        plan.set(colIdx, y, ACT_SOLIDIFY_ROOF);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // 水体防漏封闭标记（含本区块四邻、底面与跨区块边界相邻海蚀洞水柱）
        int sealMaxY = Math.min(62, hardMax);
        if (plan != null && sealMaxY >= hardMin) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    int colIdx = (lz << 4) | lx;
                    for (int y = hardMin; y <= sealMaxY; y++) {
                        if (plan.actionAt(lx, y, lz) != ACT_WATER) continue;
                        if (y - 1 >= hardMin && plan.actionAt(lx, y - 1, lz) == ACT_KEEP) {
                            plan.set(colIdx, y - 1, ACT_SEAL_WATER);
                        }
                        if (lx > 0 && plan.actionAt(lx - 1, y, lz) == ACT_KEEP) plan.set((lz << 4) | (lx - 1), y, ACT_SEAL_WATER);
                        if (lx < 15 && plan.actionAt(lx + 1, y, lz) == ACT_KEEP) plan.set((lz << 4) | (lx + 1), y, ACT_SEAL_WATER);
                        if (lz > 0 && plan.actionAt(lx, y, lz - 1) == ACT_KEEP) plan.set(((lz - 1) << 4) | lx, y, ACT_SEAL_WATER);
                        if (lz < 15 && plan.actionAt(lx, y, lz + 1) == ACT_KEEP) plan.set(((lz + 1) << 4) | lx, y, ACT_SEAL_WATER);
                    }
                }
            }
        }
        if (sealMaxY >= hardMin) {
            int[][] perimDirs = {{-1, 0}, {16, 0}, {0, -1}, {0, 16}};
            for (int side = 0; side < 4; side++) {
                for (int k = 0; k < 16; k++) {
                    int lx = side < 2 ? (side == 0 ? 0 : 15) : k;
                    int lz = side < 2 ? k : (side == 2 ? 0 : 15);
                    int nx = side < 2 ? (x0 + perimDirs[side][0]) : (x0 + k);
                    int nz = side < 2 ? (z0 + k) : (z0 + perimDirs[side][1]);
                    long waterMask = (active != null ? evalSiteWaterMask(seed, active, nx, nz, hardMin, sealMaxY) : 0L)
                        | evalNotchWaterMask(seed, nx, nz, hardMin, sealMaxY);
                    if (waterMask == 0L) continue;
                    int wx = x0 + lx, wz = z0 + lz;
                    if (WaterFill.top(wx, wz) != WaterFill.NONE || WaterFill.lavaTop(wx, wz) != WaterFill.NONE) continue;
                    if (plan == null) plan = new ChunkPlan(x0, z0, hardMin, hardMax);
                    int colIdx = (lz << 4) | lx;
                    for (int y = hardMin; y <= sealMaxY; y++) {
                        if ((waterMask & (1L << (y - hardMin))) != 0L && plan.actionAt(lx, y, lz) == ACT_KEEP) {
                            plan.set(colIdx, y, ACT_SEAL_WATER);
                        }
                    }
                }
            }
        }
        return plan;
    }

    private static long evalNotchWaterMask(long seed, int wx, int wz, int hardMin, int sealMaxY) {
        int nbTop = (int) Math.ceil(MacroErosion.finalHeight(wx, wz)) - 1;
        if (nbTop < 61) return 0L;
        double[] cd = CoastalDynamics.info(wx, wz);
        double dEff = cd[5] - cd[10];
        if (cd[0] < 0.40 || dEff < -1.5 || dEff > 13.5
                || WaterFill.top(wx, wz) != WaterFill.NONE
                || WaterFill.lavaTop(wx, wz) != WaterFill.NONE
                || MacroHydro.inlandSea(wx, wz)
                || MacroHydro.isRiverWetColumn(wx, wz)
                || Drainage.creekSignedEdgeDistance(wx, wz) <= 8.0
                || MacroErosion.deltaU(wx, wz) <= 1.8) {
            return 0L;
        }
        double[] np = evalNotchParams(seed, wx, wz, cd);
        double notchReach = np[0], maxNotchH = np[1], notchIntensity = np[2];
        if (notchReach <= 0.0 || dEff > notchReach || !connectsNotchToOpenSea(seed, wx, wz, cd[6], cd[7])) {
            return 0L;
        }
        long mask = 0L;
        if (nbTop <= 67 && dEff <= notchReach - 1.5) {
            int yLo = Math.max(hardMin, 61);
            int yHi = Math.min(sealMaxY, nbTop);
            for (int y = yLo; y <= yHi; y++) {
                mask |= (1L << (y - hardMin));
            }
        } else if (nbTop >= 68) {
            double frac = Math.max(0.0, Math.min(1.0, (dEff - 0.8) / Math.max(1.8, notchReach - 0.8)));
            double archCurve = Math.sqrt(Math.max(0.0, 1.0 - frac * frac));
            int rawNotchTop = 62 + (int) Math.round(maxNotchH * archCurve);
            int ceilY = Math.min(nbTop - 4, rawNotchTop);
            int floorY = frac > 0.72 ? 62 : (cd[8] > 0.65 && notchIntensity > 0.65 ? 60 : 61);
            if (ceilY >= 63) {
                int yLo = Math.max(hardMin, floorY);
                int yHi = Math.min(sealMaxY, ceilY);
                for (int y = yLo; y <= yHi; y++) {
                    mask |= (1L << (y - hardMin));
                }
            }
        }
        return mask;
    }

    private static long evalSiteWaterMask(long seed, java.util.List<Site> active, int wx, int wz, int hardMin, int sealMaxY) {
        boolean anyBox = false;
        for (Site s : active) {
            if (s.inBox(wx, wz)) { anyBox = true; break; }
        }
        if (!anyBox) return 0L;
        int nbTop = (int) Math.ceil(MacroErosion.finalHeight(wx, wz)) - 1;
        if (nbTop < 61) return 0L;
        if (WaterFill.top(wx, wz) != WaterFill.NONE
                || WaterFill.lavaTop(wx, wz) != WaterFill.NONE
                || MacroHydro.inlandSea(wx, wz)
                || MacroHydro.isRiverWetColumn(wx, wz)
                || com.wegener.erosion.Drainage.creekSignedEdgeDistance(wx, wz) <= 6.0
                || MacroErosion.deltaU(wx, wz) <= 1.8) {
            return 0L;
        }
        double[] cd = CoastalDynamics.info(wx, wz);
        double dEff = cd[5] - cd[10];
        long mask = 0L;
        for (Site s : active) {
            if (!s.inBox(wx, wz)) continue;
            double ex = s.x1 - s.x0, ez = s.z1 - s.z0;
            double l2 = ex * ex + ez * ez;
            if (l2 < 1e-6) continue;
            double u = ((wx - s.x0) * ex + (wz - s.z0) * ez) / l2;
            if (u < -0.04 || u > 1.04) continue;
            double uClamped = Math.max(0.0, Math.min(1.0, u));
            double ax = s.x0 + ex * uClamped, az = s.z0 + ez * uClamped;
            double len = Math.sqrt(l2);
            double nx = -ez / len, nz = ex / len;
            double uSkew = s.isArch ? Math.max(0.0, Math.min(1.0, uClamped + s.skew * Math.sin(uClamped * Math.PI))) : uClamped;
            double wob = s.isArch
                ? 0.9 * Math.sin(uSkew * Math.PI * 2.0 + s.phase)
                : 2.3 * Math.sin(uClamped * Math.PI * 1.65 + s.phase) + 1.35 * Relief.fbmPublic(seed ^ 0x5EC41L, ax, az, 16.0, 2, 0.5);
            double cx = ax + nx * wob, cz = az + nz * wob;
            double envHW;
            if (s.isArch) {
                envHW = s.hw * (0.86 + 0.26 * Math.cos((uSkew - 0.5) * Math.PI * 1.4)
                    + 0.22 * Relief.fbmPublic(seed ^ 0xA4C41L, wx, wz, 13.0, 2, 0.5));
            } else {
                double tIn = uClamped < 0.30
                    ? 0.72 + 0.58 * sstep01(uClamped / 0.30)
                    : uClamped < 0.74
                        ? 1.30 + 0.16 * Math.sin((uClamped - 0.30) * Math.PI * 3.0)
                        : Math.max(0.28, 1.30 * Math.sqrt(Math.max(0.0, 1.0 - Math.pow((uClamped - 0.74) / 0.26, 2.0))));
                envHW = s.hw * tIn * (1.0 + 0.18 * Relief.fbmPublic(seed ^ 0x5EC42L, wx, wz, 11.0, 2, 0.5));
            }
            envHW = Math.max(0.9, envHW);
            double roughDist = Math.hypot(wx - cx, wz - cz);
            if (roughDist > envHW + Math.abs(s.tilt) * 8.0 + 1.2) continue;
            double ceilRough = 1.6 * Relief.fbmPublic(seed ^ 0xC3110L, wx, wz, 9.0, 2, 0.5);
            double hScale = s.isArch
                ? (0.85 + 0.22 * Math.sin(uSkew * Math.PI + s.skew * 2.0))
                : (uClamped < 0.28 ? 1.20 : 1.12 - 0.44 * sstep01((uClamped - 0.28) / 0.68));
            double archBaseY = 62.0 + s.archH * hScale + ceilRough;
            int floorY = Math.max(hardMin, (int) Math.round(s.floorY + 0.8 * Math.max(0.0, roughDist / envHW)));
            boolean openMouthZone = s.isArch
                ? (uClamped * len < 5.5 || (1.0 - uClamped) * len < 5.5 || nbTop <= 67)
                : (uClamped * len < 7.5 || dEff <= 4.5 || nbTop <= 67);
            boolean allowSkyBreakout = openMouthZone && (nbTop <= 67 || archBaseY >= nbTop - 2.0);
            int maxCheckY = Math.min(sealMaxY, allowSkyBreakout ? nbTop : (nbTop - (s.isArch ? 3 : 4)));
            for (int y = floorY; y <= Math.min(maxCheckY, (int) Math.ceil(archBaseY) + 1); y++) {
                double shiftY = (y - 63.0) * s.tilt;
                double dY = Math.hypot(wx - (cx + nx * shiftY), wz - (cz + nz * shiftY));
                double waistFlare = Math.exp(-Math.pow((y - 62.3) / 1.5, 2.0)) * 0.70;
                double domeNarrow = y > 64 ? 1.0 - 0.34 * sstep01((y - 64.0) / Math.max(2.0, s.archH)) : 1.0;
                double hwAtY = envHW * domeNarrow + waistFlare;
                if (dY > hwAtY) continue;
                double latRatio = dY / Math.max(0.5, hwAtY);
                double archProf = Math.sqrt(Math.max(0.0, 1.0 - latRatio * latRatio));
                int localMaxY = (int) Math.round(62.0 + (archBaseY - 62.0) * archProf);
                if (openMouthZone && nbTop >= 68 && localMaxY > nbTop - 3 && localMaxY < nbTop) {
                    localMaxY = allowSkyBreakout ? Math.min(nbTop, sealMaxY) : (nbTop - 3);
                }
                int effCap = Math.min(maxCheckY, localMaxY);
                if (y <= effCap) mask |= (1L << (y - hardMin));
            }
        }
        return mask;
    }

    private static Site getSite(State st, long seed, int gx, int gz) {
        long k = HashKeys.of(gx, gz);
        Site s = st.sites.get(k);
        if (s != null) return s;
        s = buildSite(seed, gx, gz);
        if (st.sites.size() > CACHE_MAX) st.sites.clear();
        Site prev = st.sites.putIfAbsent(k, s);
        return prev != null ? prev : s;
    }

    private static Site buildSite(long seed, int gx, int gz) {
        double roll = hash01(seed, gx, gz, 1);
        if (roll >= 0.78) return NO_SITE;
        double ax = (gx + 0.18 + 0.64 * hash01(seed, gx, gz, 2)) * SITE_GRID;
        double az = (gz + 0.18 + 0.64 * hash01(seed, gx, gz, 3)) * SITE_GRID;

        double[] cd = CoastalDynamics.info(ax, az);
        double dEff = cd[5] - cd[10];
        if (cd[0] < 0.36 || Math.abs(dEff) > 10.0) return NO_SITE;
        if (MacroHydro.inlandSea(ax, az) || MacroHydro.isRiverWetColumn(ax, az)) return NO_SITE;
        if (MacroErosion.deltaU(ax, az) <= 1.8) return NO_SITE;

        // Wave 4B：按岩性节理/易溶蚀性与波能动态门控海蚀洞/拱发育率（灰岩/柱状玄武岩高，致密花岗岩克拉通低）
        double[] g = Geology.at(ax, az);
        double waveE = cd[8];
        double lithCav = Math.max(
            Math.max(0.95 * g[Geology.CARBONATE], 0.82 * g[Geology.VOLC]),
            Math.max(0.68 * Math.max(g[Geology.SED], g[Geology.FOLDBELT]), 0.26 * g[Geology.BASEMENT]));
        lithCav = Math.max(0.24, Math.min(1.0, lithCav));
        double siteChance = Math.min(0.78, (0.24 + 0.54 * lithCav) * (0.65 + 0.50 * waveE));
        if (roll >= siteChance) return NO_SITE;

        double seaNx = cd[6], seaNz = cd[7];
        double tx = -seaNz, tz = seaNx;

        // 1) 优先探测原生高耸窄岬角颈部 → 生成非对称拱腿 + 参差岩桥海蚀拱（Sea Arch）
        double midNeckX = ax - 2.0 * seaNx, midNeckZ = az - 2.0 * seaNz;
        if (MacroTerrain.height(midNeckX, midNeckZ) >= 71.5 && MacroErosion.finalHeight(midNeckX, midNeckZ) >= 72.0) {
            int dPlus = -1, dMinus = -1;
            for (int r = 6; r <= 22; r += 2) {
                if (dPlus < 0 && MacroErosion.finalHeight(midNeckX + r * tx, midNeckZ + r * tz) < 62.0) dPlus = r;
                if (dMinus < 0 && MacroErosion.finalHeight(midNeckX - r * tx, midNeckZ - r * tz) < 62.0) dMinus = r;
            }
            if (dPlus >= 6 && dMinus >= 6 && dPlus + dMinus <= 38) {
                double sx0 = midNeckX - (dMinus + 5.0) * tx, sz0 = midNeckZ - (dMinus + 5.0) * tz;
                double sx1 = midNeckX + (dPlus + 5.0) * tx, sz1 = midNeckZ + (dPlus + 5.0) * tz;
                if (MacroErosion.finalHeight(sx0, sz0) < 62.0 && MacroErosion.finalHeight(sx1, sz1) < 62.0
                        && (hasSeawardOpening(sx0, sz0, seaNx, seaNz, 24) || hasSeawardOpening(sx0, sz0, -tx, -tz, 24))
                        && (hasSeawardOpening(sx1, sz1, seaNx, seaNz, 24) || hasSeawardOpening(sx1, sz1, tx, tz, 24))) {
                    double hw = 2.5 + 1.6 * hash01(seed, gx, gz, 4);
                    double archH = 5.5 + 4.5 * hash01(seed, gx, gz, 5);
                    double floorY = 58.8 + 1.6 * hash01(seed, gx, gz, 6);
                    double phase = 6.28318 * hash01(seed, gx, gz, 8);
                    double tilt = -0.22 + 0.44 * hash01(seed, gx, gz, 9);
                    double skew = -0.18 + 0.36 * hash01(seed, gx, gz, 10);
                    return new Site(true, sx0, sz0, sx1, sz1, hw, archH, floorY, phase, tilt, skew);
                }
            }
        }

        // 2) 原生高地岩岸深进节理海蚀洞（窄裂隙入岩 + 内部扩大溶室，仅生于原生高丘/山地海岸）
        double inX = -seaNx, inZ = -seaNz;
        double mouthShift = dEff;
        double mx = ax + (2.0 - mouthShift) * inX, mz = az + (2.0 - mouthShift) * inZ;
        if (MacroTerrain.height(mx + 18.0 * inX, mz + 18.0 * inZ) < 71.5) return NO_SITE;
        if (MacroErosion.finalHeight(mx + 10.0 * inX, mz + 10.0 * inZ) < 72.0) return NO_SITE;
        if (MacroErosion.finalHeight(mx + 18.0 * inX, mz + 18.0 * inZ) < 74.0) return NO_SITE;

        double maxDepth = Math.max(14.0, Math.min(34.0,
            (14.0 + 10.0 * lithCav + 6.0 * waveE) * (0.75 + 0.50 * hash01(seed, gx, gz, 7))));
        double actualDepth = 12.0;
        for (int s = 12; s <= (int) Math.ceil(maxDepth); s += 2) {
            if (MacroErosion.finalHeight(mx + s * inX, mz + s * inZ) < 71.0) break;
            actualDepth = s;
        }
        if (actualDepth < 14.0) return NO_SITE;

        double sx0 = mx - 6.0 * inX, sz0 = mz - 6.0 * inZ;
        if (!hasSeawardOpening(sx0, sz0, seaNx, seaNz, 28)) return NO_SITE;
        double sx1 = mx + actualDepth * inX, sz1 = mz + actualDepth * inZ;
        double hw = 2.4 + 1.8 * hash01(seed, gx, gz, 4);
        double archH = 5.5 + 4.5 * hash01(seed, gx, gz, 5);
        double floorY = 58.6 + 1.6 * hash01(seed, gx, gz, 6);
        double phase = 6.28318 * hash01(seed, gx, gz, 8);
        double tilt = -0.28 + 0.56 * hash01(seed, gx, gz, 9);
        double skew = -0.18 + 0.36 * hash01(seed, gx, gz, 10);
        return new Site(false, sx0, sz0, sx1, sz1, hw, archH, floorY, phase, tilt, skew);
    }

    private static boolean connectsNotchToOpenSea(long seed, double wx, double wz, double seaNx, double seaNz) {
        int sx = (int) Math.floor(wx), sz = (int) Math.floor(wz);
        // 1) 4-邻接严格正交 DDA 快路径（禁止对角跨实心角块）
        double hLen = Math.hypot(seaNx, seaNz);
        if (hLen >= 1e-6) {
            double nx = seaNx / hLen, nz = seaNz / hLen;
            int stepX = nx > 1e-9 ? 1 : (nx < -1e-9 ? -1 : 0);
            int stepZ = nz > 1e-9 ? 1 : (nz < -1e-9 ? -1 : 0);
            double tDeltaX = stepX != 0 ? Math.abs(1.0 / nx) : Double.POSITIVE_INFINITY;
            double tDeltaZ = stepZ != 0 ? Math.abs(1.0 / nz) : Double.POSITIVE_INFINITY;
            double tMaxX = 0.5 * tDeltaX;
            double tMaxZ = 0.5 * tDeltaZ;
            int cx = sx, cz = sz;
            for (int step = 0; step < 18; step++) {
                if (tMaxX <= tMaxZ) {
                    cx += stepX;
                    tMaxX += tDeltaX;
                } else {
                    cz += stepZ;
                    tMaxZ += tDeltaZ;
                }
                double fh = MacroErosion.finalHeight(cx, cz);
                if (fh < 62.0) return true;
                if (!notchCarvesWaterAtSeaLevel(seed, cx, cz, fh)) break;
            }
        }
        // 2) 严格 4-连通有界 BFS 回退（深度 ≤18，保证最短路径上所有中间格均传递连通至外海）
        final int maxDepth = 18;
        final int maxNodes = 320;
        final int span = 2 * maxDepth + 1;
        boolean[] vis = new boolean[span * span];
        int[] qx = new int[maxNodes];
        int[] qz = new int[maxNodes];
        int[] qd = new int[maxNodes];
        int head = 0, tail = 0;
        vis[maxDepth * span + maxDepth] = true;
        qx[tail] = sx; qz[tail] = sz; qd[tail] = 0; tail++;
        final int[] dx4 = {1, -1, 0, 0};
        final int[] dz4 = {0, 0, 1, -1};
        while (head < tail) {
            int x = qx[head], z = qz[head], d = qd[head];
            head++;
            if (d >= maxDepth) continue;
            int nd = d + 1;
            for (int k = 0; k < 4; k++) {
                int nx = x + dx4[k], nz = z + dz4[k];
                int ix = nx - sx + maxDepth, iz = nz - sz + maxDepth;
                if (ix < 0 || ix >= span || iz < 0 || iz >= span) continue;
                int vi = iz * span + ix;
                if (vis[vi]) continue;
                vis[vi] = true;
                double fh = MacroErosion.finalHeight(nx, nz);
                if (fh < 62.0) return true;
                if (notchCarvesWaterAtSeaLevel(seed, nx, nz, fh) && tail < maxNodes) {
                    qx[tail] = nx; qz[tail] = nz; qd[tail] = nd; tail++;
                }
            }
        }
        return false;
    }

    /** 返回 {notchReach, maxNotchH(1..7), notchIntensity(0..1)}；硬岩突角/弱浪段平滑收零实现分段中断。 */
    private static double[] evalNotchParams(long seed, double wx, double wz, double[] cd) {
        double wave = cd[8];
        double softness = 1.0 - cd[9];
        double segMacro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x407C5L, wx, wz, 56.0, 2, 0.5);
        double segFine = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x407C4L, wx, wz, 18.0, 2, 0.5);
        double weakness = 0.65 * segMacro + 0.35 * segFine + 0.25 * softness + 0.18 * (wave - 0.5);
        double notchIntensity = sstep01((weakness - 0.34) / 0.52);
        if (notchIntensity <= 0.05) {
            return new double[]{0.0, 0.0, 0.0};
        }
        double notchReach = 2.2 + (5.2 + 3.0 * wave + 1.8 * softness) * notchIntensity;
        double hVar = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x407C6L, wx, wz, 34.0, 2, 0.5);
        double maxNotchH = 1.0 + (2.0 + 2.4 * wave + 1.6 * softness)
            * (0.45 + 0.55 * notchIntensity) * (0.65 + 0.65 * hVar);
        maxNotchH = Math.min(7.0, Math.max(1.0, maxNotchH));
        return new double[]{notchReach, maxNotchH, notchIntensity};
    }

    private static boolean notchCarvesWaterAtSeaLevel(long seed, double wx, double wz, double fh) {
        if (fh < 62.0) return true;
        int sTop = (int) Math.ceil(fh) - 1;
        if (sTop < 62) return false;
        double[] cd = CoastalDynamics.info(wx, wz);
        double dEff = cd[5] - cd[10];
        if (cd[0] < 0.40 || dEff < -1.5 || dEff > 13.5) return false;
        int iwx = (int) Math.floor(wx), iwz = (int) Math.floor(wz);
        if (WaterFill.top(iwx, iwz) != WaterFill.NONE || WaterFill.lavaTop(iwx, iwz) != WaterFill.NONE) return false;
        if (MacroHydro.inlandSea(wx, wz) || MacroHydro.isRiverWetColumn(wx, wz)) return false;
        if (Drainage.creekSignedEdgeDistance(wx, wz) <= 8.0 || MacroErosion.deltaU(wx, wz) <= 1.8) return false;
        double[] np = evalNotchParams(seed, wx, wz, cd);
        double notchReach = np[0], maxNotchH = np[1];
        if (notchReach <= 0.0 || dEff > notchReach) return false;
        if (sTop <= 67) return dEff <= notchReach - 1.5;
        double frac = Math.max(0.0, Math.min(1.0, (dEff - 0.8) / Math.max(1.8, notchReach - 0.8)));
        double archCurve = Math.sqrt(Math.max(0.0, 1.0 - frac * frac));
        int rawNotchTop = 62 + (int) Math.round(maxNotchH * archCurve);
        return Math.min(sTop - 4, rawNotchTop) >= 63;
    }

    private static boolean hasSeawardOpening(double startX, double startZ, double dirX, double dirZ, int maxSteps) {
        double hLen = Math.hypot(dirX, dirZ);
        if (hLen < 1e-6) return false;
        double nx = dirX / hLen, nz = dirZ / hLen;
        boolean foundSea = false;
        for (int t = 0; t <= maxSteps; t += 2) {
            double fh = MacroErosion.finalHeight(startX + t * nx, startZ + t * nz);
            if (!foundSea) {
                if (fh < 62.0) foundSea = true;
                else if (t >= 6) return false;
            } else if (fh >= 62.0 && t <= 16) {
                return false;
            }
        }
        return foundSea;
    }

    private static double sstep01(double v) {
        if (v <= 0.0) return 0.0;
        if (v >= 1.0) return 1.0;
        return v * v * (3.0 - 2.0 * v);
    }

    private static double hash01(long s, int gx, int gz, int salt) {
        long h = s * 0x9E3779B97F4A7C15L ^ (gx * 0xBF58476D1CE4E5B9L)
            ^ (gz * 0x94D049BB133111EBL) ^ (salt * 0x517CC1B727220A95L);
        h ^= h >>> 30; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27; h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
