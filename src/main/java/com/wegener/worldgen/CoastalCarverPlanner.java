package com.wegener.worldgen;

import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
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

    private static final int SITE_GRID = 48;
    private static final int CACHE_MAX = 24_000;

    private static final class Site {
        final boolean isArch;
        final double x0, z0, x1, z1, hw, archH, floorY;
        final double phase;
        final double minX, maxX, minZ, maxZ;
        Site(boolean isArch, double x0, double z0, double x1, double z1,
             double hw, double archH, double floorY, double phase) {
            this.isArch = isArch;
            this.x0 = x0; this.z0 = z0; this.x1 = x1; this.z1 = z1;
            this.hw = hw; this.archH = archH; this.floorY = floorY;
            this.phase = phase;
            double pad = hw + 6.0;
            this.minX = Math.min(x0, x1) - pad;
            this.maxX = Math.max(x0, x1) + pad;
            this.minZ = Math.min(z0, z1) - pad;
            this.maxZ = Math.max(z0, z1) + pad;
        }
        boolean inBox(double x, double z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    private static final Site NO_SITE = new Site(false, 0, 0, 0, 0, 0, 0, 60, 0);

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Site> sites = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

    public static void clearState() {
        STATE = new State(0L);
    }

    private static State stateFor(long seed) {
        State st = STATE;
        if (st.seed != seed) {
            synchronized (CoastalCarverPlanner.class) {
                st = STATE;
                if (st.seed != seed) {
                    st = new State(seed);
                    STATE = st;
                }
            }
        }
        return st;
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
        if (minSurf > 74 || maxSurf < 63) return null;

        double maxEr = Math.max(CoastalDynamics.info(x0 + 8.0, z0 + 8.0)[0],
            Math.max(Math.max(CoastalDynamics.info(x0, z0)[0], CoastalDynamics.info(x0 + 15.0, z0)[0]),
                     Math.max(CoastalDynamics.info(x0, z0 + 15.0)[0], CoastalDynamics.info(x0 + 15.0, z0 + 15.0)[0])));
        if (maxEr < 0.25) return null;

        State st = stateFor(seed);
        int gx0 = Math.floorDiv(x0 - 16, SITE_GRID), gx1 = Math.floorDiv(x0 + 31, SITE_GRID);
        int gz0 = Math.floorDiv(z0 - 16, SITE_GRID), gz1 = Math.floorDiv(z0 + 31, SITE_GRID);
        java.util.List<Site> active = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Site s = getSite(st, seed, gx, gz);
                if (s == NO_SITE) continue;
                if (x0 + 15 < s.minX || x0 > s.maxX || z0 + 15 < s.minZ || z0 > s.maxZ) continue;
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
                // A. Option A: 高能海蚀崖底部竖向修直与 > 90° 内凹波切基槽（含 3D 岩顶加固）
                if (cd[0] >= 0.40 && cd[5] >= -1.5 && cd[5] <= 12.5
                        && !MacroHydro.inlandSea(wx, wz)
                        && !MacroHydro.isRiverWetColumn(wx, wz)
                        && Drainage.creekSignedEdgeDistance(wx, wz) > 8.0
                        && MacroErosion.deltaU(wx, wz) > 1.8) {
                    double nWave = Relief.fbmPublic(seed ^ 0x407C4L, wx, wz, 22.0, 2, 0.5);
                    double notchReach = 5.5 + 3.5 * cd[0] * (0.65 + 0.35 * cd[8]) + 1.4 * nWave;
                    if (cd[5] <= notchReach) {
                        if (sTop <= 67 && cd[5] <= notchReach - 1.5) {
                            if (plan == null) plan = new ChunkPlan(x0, z0, hardMin, hardMax);
                            for (int y = Math.max(hardMin, 61); y <= Math.min(hardMax, sTop); y++) {
                                plan.set(colIdx, y, y <= 62 ? ACT_WATER : ACT_AIR);
                            }
                        } else if (sTop >= 68) {
                            double frac = Math.max(0.0, Math.min(1.0, (cd[5] - 1.0) / Math.max(2.0, notchReach - 1.0)));
                            double archCurve = Math.sqrt(Math.max(0.0, 1.0 - frac * frac));
                            int rawNotchTop = 63 + (int) Math.round((3.0 + 1.8 * cd[8]) * archCurve);
                            int ceilY = Math.min(sTop - 4, rawNotchTop);
                            int floorY = frac > 0.72 ? 62 : 61;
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

                // B. 3D 海蚀洞与岬角海蚀拱（敞口直通外海）
                if (active != null) {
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
                        double wob = s.isArch ? 0.0 : 1.8 * Math.sin(uClamped * Math.PI * 1.4 + s.phase);
                        double cx = ax + nx * wob, cz = az + nz * wob;
                        double dist = Math.hypot(wx - cx, wz - cz);

                        double taper = s.isArch ? 1.0 : Math.sqrt(Math.max(0.0, 1.0 - Math.pow(Math.max(0.0, (uClamped - 0.75) / 0.25), 2.0)));
                        double hw = s.hw * (s.isArch ? (0.88 + 0.18 * Math.cos((uClamped - 0.5) * Math.PI)) : Math.max(0.25, taper));
                        if (dist > hw) continue;

                        double latRatio = dist / Math.max(0.5, hw);
                        double archProf = Math.sqrt(Math.max(0.0, 1.0 - latRatio * latRatio));
                        int archMaxY = (int) Math.round(62.0 + s.archH * (s.isArch ? 1.0 : Math.max(0.35, 1.0 - 0.55 * uClamped)) * archProf);
                        boolean openMouthZone = s.isArch
                            ? (uClamped * len < 5.5 || (1.0 - uClamped) * len < 5.5 || sTop <= 67)
                            : (uClamped * len < 7.5 || cd[5] <= 4.5 || sTop <= 67);
                        int ceilY;
                        if (openMouthZone) {
                            int rawCeil = Math.min(Math.min(hardMax, sTop), archMaxY);
                            if (sTop >= 68 && rawCeil > sTop - 3 && rawCeil < sTop) {
                                ceilY = (archMaxY >= sTop - 1) ? Math.min(hardMax, sTop) : (sTop - 3);
                            } else {
                                ceilY = rawCeil;
                            }
                        } else {
                            int roofGap = s.isArch ? 3 : 4;
                            ceilY = Math.min(Math.min(hardMax, sTop - roofGap), archMaxY);
                        }
                        int floorY = Math.max(hardMin, (int) Math.round(s.floorY + 1.5 * latRatio * latRatio));
                        if (ceilY < floorY + 1 || (!openMouthZone && ceilY < 63)) continue;

                        if (plan == null) plan = new ChunkPlan(x0, z0, hardMin, hardMax);
                        for (int y = floorY; y <= ceilY; y++) {
                            plan.set(colIdx, y, y <= 62 ? ACT_WATER : ACT_AIR);
                        }
                        if (ceilY < sTop) {
                            for (int y = ceilY + 1; y <= Math.min(hardMax, Math.min(sTop, ceilY + 4)); y++) {
                                if (plan.actionAt(lx, y, lz) == ACT_KEEP) {
                                    plan.set(colIdx, y, ACT_SOLIDIFY_ROOF);
                                }
                            }
                        }
                    }
                }
            }
        }
        return plan;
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
        if (hash01(seed, gx, gz, 1) >= 0.58) return NO_SITE;
        double ax = (gx + 0.18 + 0.64 * hash01(seed, gx, gz, 2)) * SITE_GRID;
        double az = (gz + 0.18 + 0.64 * hash01(seed, gx, gz, 3)) * SITE_GRID;

        double[] cd = CoastalDynamics.info(ax, az);
        if (cd[0] < 0.36 || Math.abs(cd[5]) > 10.0) return NO_SITE;
        if (MacroHydro.inlandSea(ax, az) || MacroHydro.isRiverWetColumn(ax, az)) return NO_SITE;
        if (MacroErosion.deltaU(ax, az) <= 1.8) return NO_SITE;

        double seaNx = cd[6], seaNz = cd[7];
        double tx = -seaNz, tz = seaNx;

        // 1) 优先探测窄岬角颈部 → 生成两端贯通海水的高悬海蚀拱（Sea Arch）
        double midNeckX = ax - 2.0 * seaNx, midNeckZ = az - 2.0 * seaNz;
        if (MacroErosion.finalHeight(midNeckX, midNeckZ) >= 68.5) {
            int dPlus = -1, dMinus = -1;
            for (int r = 6; r <= 24; r += 2) {
                if (dPlus < 0 && MacroErosion.finalHeight(midNeckX + r * tx, midNeckZ + r * tz) < 62.0) dPlus = r;
                if (dMinus < 0 && MacroErosion.finalHeight(midNeckX - r * tx, midNeckZ - r * tz) < 62.0) dMinus = r;
            }
            if (dPlus >= 6 && dMinus >= 6 && dPlus + dMinus <= 44) {
                double sx0 = midNeckX - (dMinus + 5.0) * tx, sz0 = midNeckZ - (dMinus + 5.0) * tz;
                double sx1 = midNeckX + (dPlus + 5.0) * tx, sz1 = midNeckZ + (dPlus + 5.0) * tz;
                double hw = 2.6 + 1.8 * hash01(seed, gx, gz, 4);
                double archH = 6.0 + 4.0 * hash01(seed, gx, gz, 5);
                double floorY = 59.0 + 1.5 * hash01(seed, gx, gz, 6);
                return new Site(true, sx0, sz0, sx1, sz1, hw, archH, floorY, 0.0);
            }
        }

        // 2) 常规岩岸深进海蚀洞（敞口延伸至海面外 -6 格，进深 14–30 格，覆岩沿内陆 10–16 格处须 >= 69.5/71.0 格）
        double inX = -seaNx, inZ = -seaNz;
        double mouthShift = cd[5];
        double mx = ax + (2.0 - mouthShift) * inX, mz = az + (2.0 - mouthShift) * inZ;
        if (MacroErosion.finalHeight(mx + 10.0 * inX, mz + 10.0 * inZ) < 69.5) return NO_SITE;
        if (MacroErosion.finalHeight(mx + 16.0 * inX, mz + 16.0 * inZ) < 71.0) return NO_SITE;

        double maxDepth = 16.0 + 14.0 * hash01(seed, gx, gz, 7);
        double actualDepth = 12.0;
        for (int s = 12; s <= (int) Math.ceil(maxDepth); s += 2) {
            if (MacroErosion.finalHeight(mx + s * inX, mz + s * inZ) < 69.0) break;
            actualDepth = s;
        }
        if (actualDepth < 14.0) return NO_SITE;

        double sx0 = mx - 6.0 * inX, sz0 = mz - 6.0 * inZ;
        double sx1 = mx + actualDepth * inX, sz1 = mz + actualDepth * inZ;
        double hw = 2.4 + 2.0 * hash01(seed, gx, gz, 4);
        double archH = 5.0 + 5.0 * hash01(seed, gx, gz, 5);
        double floorY = 59.0 + 1.5 * hash01(seed, gx, gz, 6);
        double phase = 6.28318 * hash01(seed, gx, gz, 8);
        return new Site(false, sx0, sz0, sx1, sz1, hw, archH, floorY, phase);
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
