package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阶段 2 海洋微地貌形态层：
 * <ul>
 *   <li><b>平顶海山 (Guyot / Seamount)</b>：老旧下沉海洋热点火山被海浪夷平的山顶台地与火山碎屑斜坡裙；</li>
 *   <li><b>碳酸盐海洋蓝洞 (Blue Hole)</b>：暖/温带浅海富碳酸盐陆架的陡壁岩溶漏斗竖井（兼顾 W4 陡墙安全平滑）；</li>
 *   <li><b>深海冷泉与卤水池 (Cold Seep / Brine Pool)</b>：海沟与大陆坡的自生碳酸盐微丘脊与沉陷暗色卤水洼盆；</li>
 *   <li><b>巨藻岩礁斑块与玄武枕状熔岩脊查询</b>：为表层涂装与水下植被提供确定性空间场。</li>
 * </ul>
 */
public final class OceanLandforms {
    private OceanLandforms() {}

    private static final int CACHE_MAX = 24_000;
    private static final double BLUE_HOLE_CELL = 384.0;
    private static final double COLD_SEEP_CELL = 320.0;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> blueHoles = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Object> coldSeeps = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

    private record BlueHole(double cx, double cz, double r, double floorY, double rimY, double p1, double p2) {}
    private record ColdSeep(double cx, double cz, double r, double p1, double p2) {}

    static void bindSeed(long seed) {
        STATE = new State(seed);
        OceanSeamountRegistry.ensureSeed(seed);
    }

    static void clearState() {
        STATE = new State(0L);
        OceanSeamountRegistry.clearState();
    }

    /** 在连续侵蚀面 {@code h} 上叠加平顶海山、碳酸盐蓝洞与冷泉卤水池塑形；陆地（{@code h >= 66.0}）零开销早退。 */
    static double apply(double x, double z, double h) {
        if (h >= 66.0) return h;
        double hFade = 1.0 - sstep01((h - 62.0) / 4.0);
        double out = applyGuyot(x, z, h);
        out = applyBlueHole(x, z, out);
        out = applyColdSeep(x, z, out);
        return h + (out - h) * hFade;
    }

    /** 粗尺度 LOD 专用海洋微地貌塑形：仅叠加平顶海山与冷泉，跳过依赖细水文的蓝洞验证缓存。 */
    static double applyCoarse(double x, double z, double h) {
        if (h >= 66.0) return h;
        double hFade = 1.0 - sstep01((h - 62.0) / 4.0);
        double out = applyGuyot(x, z, h);
        out = applyColdSeep(x, z, out);
        return h + (out - h) * hFade;
    }

    /**
     * 查询平顶海山分带信息：{@code {zoneKind (1=平顶台面, 2=坡肩斜坡), rNorm, plateauY}}，非海山返回 {@code null}。
     */
    public static double[] guyotInfo(double x, double z) {
        OceanSeamountRegistry.Guyot g = findGuyot(x, z);
        if (g == null) return null;
        double dx = x - g.vcx, dz = z - g.vcz;
        double ang = Math.atan2(dz, dx);
        double shp = MacroTerrain.craterShape(g.vk, g.j, ang);
        double rEff = Math.sqrt(dx * dx + dz * dz) / shp;
        if (rEff >= g.rOuter) return null;
        int zone = rEff <= g.rTop * 0.90 ? 1 : 2;
        return new double[]{zone, rEff / g.rTop, g.plateauY};
    }

    /**
     * 查询海洋蓝洞分带信息：{@code {zoneKind (1=深井暗底, 2=阶梯陡壁, 3=浅水石灰岩洞缘), q, floorY}}，非蓝洞返回 {@code null}。
     */
    public static double[] blueHoleInfo(double x, double z) {
        BlueHole bh = findBlueHole(x, z);
        if (bh == null) return null;
        double q = blueHoleQ(bh, x, z);
        if (q >= 1.38) return null;
        int zone = q <= 0.48 ? 1 : (q <= 1.00 ? 2 : 3);
        return new double[]{zone, q, bh.floorY};
    }

    /**
     * 查询深海冷泉卤水池分带信息：{@code {zoneKind (1=卤水池底, 2=菌席环带, 3=碳酸盐泉脊缘), q, centerX, centerZ}}，否则 {@code null}。
     */
    public static double[] coldSeepInfo(double x, double z) {
        ColdSeep cs = findColdSeep(x, z);
        if (cs == null) return null;
        double q = coldSeepQ(cs, x, z);
        if (q >= 1.25) return null;
        int zone = q < 0.56 ? 1 : (q < 0.78 ? 2 : 3);
        return new double[]{zone, q, cs.cx, cs.cz};
    }

    /** 区块中心 {0/1 guyot, 0/1 blueHole, 0/1 coldSeep} 快速重叠预筛，供地表装饰零开销早退。 */
    public static boolean[] chunkHasLandforms(int x0, int z0) {
        State st = STATE;
        double mx = x0 + 8.0, mz = z0 + 8.0;
        boolean hasG = findGuyotWithin(mx, mz, 24.0) != null;
        boolean hasB = findBlueHoleWithin(st, mx, mz, 54.0) != null;
        boolean hasC = findColdSeepWithin(st, mx, mz, 44.0) != null;
        return new boolean[]{hasG, hasB, hasC};
    }

    /** 巨藻林海海底岩礁斑块判定（无状态高相干噪声场）。 */
    public static boolean isKelpReefPatch(long seed, double x, double z) {
        return Relief.fbmPublic(seed ^ 0x4E19F1L, x, z, 28.0, 2, 0.5) > 0.24;
    }

    /** 洋中脊玄武枕状熔岩脊强度 ∈ 约 [0, 1]。 */
    public static double pillowRidgeStrength(long seed, double x, double z) {
        double v = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x9110A1L, x, z, 22.0, 2, 0.5);
        return Math.max(0.0, Math.min(1.0, v));
    }

    // ===== 1. 平顶海山 (Guyot，统一委托至 OceanSeamountRegistry) =====

    private static double applyGuyot(double x, double z, double h) {
        OceanSeamountRegistry.State sst = OceanSeamountRegistry.state();
        OceanSeamountRegistry.Candidate[] cands = OceanSeamountRegistry.candidatesAt(sst, x, z);
        if (cands.length == 0) return h;
        long seed = STATE.seed;
        double sumW = 0.0, sumDelta = 0.0;
        for (OceanSeamountRegistry.Candidate c : cands) {
            double dx = x - c.vcx, dz = z - c.vcz;
            double d2 = dx * dx + dz * dz;
            if (d2 > c.guyotReach * c.guyotReach) continue;
            OceanSeamountRegistry.Guyot g = OceanSeamountRegistry.getOrEval(sst, c).guyot;
            if (g == null) continue;
            double d = Math.sqrt(d2);
            double ang = Math.atan2(dz, dx);
            double shp = MacroTerrain.craterShape(g.vk, g.j, ang);
            double rEff = d / shp;
            if (rEff >= g.rOuter) continue;

            double topTex = 0.9 * Relief.fbmPublic(seed ^ 0x67071L, x, z, 26.0, 2, 0.5);
            double innerR = g.rTop * 0.85;
            double target;
            double wBlend;
            if (rEff <= innerR) {
                target = g.plateauY + topTex;
                wBlend = 1.0;
            } else {
                double u = (rEff - innerR) / (g.rOuter - innerR);
                wBlend = 1.0 - sstep01(u);
                target = g.plateauY + topTex * (1.0 - 0.5 * u);
            }
            sumW += wBlend;
            sumDelta += wBlend * (target - h);
        }
        if (sumW <= 1e-9) return h;
        return h + sumDelta / Math.max(1.0, sumW);
    }

    private static OceanSeamountRegistry.Guyot findGuyot(double x, double z) {
        return findGuyotWithin(x, z, 0.0);
    }

    private static OceanSeamountRegistry.Guyot findGuyotWithin(double x, double z, double extraPad) {
        OceanSeamountRegistry.State sst = OceanSeamountRegistry.state();
        OceanSeamountRegistry.Candidate[] cands = OceanSeamountRegistry.candidatesAt(sst, x, z);
        if (cands.length == 0) return null;
        OceanSeamountRegistry.Guyot best = null;
        double bestDist2 = Double.MAX_VALUE;
        for (OceanSeamountRegistry.Candidate c : cands) {
            double dx = x - c.vcx, dz = z - c.vcz;
            double d2 = dx * dx + dz * dz;
            double maxReach = c.guyotReach + extraPad;
            if (d2 > maxReach * maxReach || d2 >= bestDist2) continue;
            OceanSeamountRegistry.Guyot g = OceanSeamountRegistry.getOrEval(sst, c).guyot;
            if (g != null) {
                best = g;
                bestDist2 = d2;
            }
        }
        return best;
    }

    // ===== 2. 碳酸盐海洋蓝洞 (Blue Hole) =====

    private static double blueHoleQ(BlueHole bh, double x, double z) {
        double dx = x - bh.cx, dz = z - bh.cz;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d < 1e-6) return 0.0;
        double ang = Math.atan2(dz, dx);
        double shape = 1.0 + 0.08 * Math.cos(2.0 * ang + bh.p1) + 0.05 * Math.sin(3.0 * ang + bh.p2);
        return (d / shape) / bh.r;
    }

    private static double applyBlueHole(double x, double z, double h) {
        BlueHole bh = findBlueHole(x, z);
        if (bh == null) return h;
        double q = blueHoleQ(bh, x, z);
        if (q >= 1.38) return h;
        double rimTarget = Math.min(60.2, h + 1.0);
        if (q >= 1.00) {
            double rim = 1.0 - sstep01((q - 1.00) / 0.38);
            return h + (rimTarget - h) * rim;
        }
        double t = sstep01((q - 0.48) / 0.52);
        double shaftTex = (t > 0.05 && t < 0.95)
            ? 0.45 * Relief.fbmPublic(STATE.seed ^ 0xB10E7L, x, z, 9.0, 1, 0.5) * Math.sin(Math.PI * t)
            : 0.0;
        return bh.floorY + (rimTarget - bh.floorY) * t + shaftTex;
    }

    private static BlueHole findBlueHole(double x, double z) {
        return findBlueHoleWithin(STATE, x, z, 42.0);
    }

    private static BlueHole findBlueHoleWithin(State st, double x, double z, double searchPad) {
        int gx0 = Math.floorDiv((int) Math.floor(x - searchPad), (int) BLUE_HOLE_CELL);
        int gx1 = Math.floorDiv((int) Math.floor(x + searchPad), (int) BLUE_HOLE_CELL);
        int gz0 = Math.floorDiv((int) Math.floor(z - searchPad), (int) BLUE_HOLE_CELL);
        int gz1 = Math.floorDiv((int) Math.floor(z + searchPad), (int) BLUE_HOLE_CELL);
        double maxR2 = searchPad * searchPad;
        BlueHole best = null;
        double bestQ = Double.MAX_VALUE;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                double cx = (gx + 0.22 + 0.56 * hash01(st.seed, gx, gz, 0xB10E01L)) * BLUE_HOLE_CELL;
                double cz = (gz + 0.22 + 0.56 * hash01(st.seed, gx, gz, 0xB10E02L)) * BLUE_HOLE_CELL;
                double dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz > maxR2) continue;
                BlueHole bh = getOrEvalBlueHole(st, gx, gz, cx, cz);
                if (bh != null) {
                    double q = blueHoleQ(bh, x, z);
                    if (q < bestQ) {
                        bestQ = q;
                        best = bh;
                    }
                }
            }
        }
        return best;
    }

    private static BlueHole getOrEvalBlueHole(State st, int gx, int gz, double cx, double cz) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.blueHoles.get(key);
        if (cached == null) {
            BlueHole bh = validateBlueHole(st.seed, gx, gz, cx, cz);
            cached = bh == null ? REJECT : bh;
            if (st.blueHoles.size() > CACHE_MAX) st.blueHoles.clear();
            Object prev = st.blueHoles.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (BlueHole) cached;
    }

    private static BlueHole validateBlueHole(long seed, int gx, int gz, double cx, double cz) {
        if (hash01(seed, gx, gz, 0xB10E40L) >= 0.38) return null;
        double hCenter = MacroTerrain.height(cx, cz);
        if (hCenter < 36.0 || hCenter > 58.0) return null;
        double seaT = MacroClimate.temperatureAtHeight(cx, cz, 63.0);
        if (seaT < 11.0) return null;
        double[] og = Relief.oceanGeo(cx, cz);
        double minSed = seaT >= 15.0 ? 0.05 : 0.10;
        if (og[0] < 0.22 || og[0] > 0.62 || og[3] < minSed) return null;
        // Wave 4B：蓝洞须位于真碳酸盐台地陆架，显式排除火山/玄武岩覆盖陆架
        double[] g = com.wegener.terrain.Geology.at(cx, cz);
        double minCarb = seaT >= 15.0 ? 0.04 : 0.08;
        if (g[com.wegener.terrain.Geology.CARBONATE] < minCarb || g[com.wegener.terrain.Geology.VOLC] >= 0.35) return null;
        if (MacroHydro.openSeaFade(cx, cz) <= 0.90 || CoralAtolls.atollFade(cx, cz) <= 0.90) return null;
        if (MacroErosion.deltaU(cx, cz) <= 1.35) return null;
        if (hCenter >= 59.5) return null;
        double[] cd = CoastalDynamics.infoInto(cx, cz, new double[15]);
        if (cd[0] >= 0.25 || cd[1] >= 0.20 || cd[2] >= 0.20) return null;

        double r = 18.0 + 8.0 * hash01(seed, gx, gz, 0xB10E03L);
        double depth = 16.0 + 7.0 * hash01(seed, gx, gz, 0xB10E04L);
        double ringR = r + 22.0;
        for (int k = 0; k < 8; k++) {
            double ang = k * (Math.PI * 0.25);
            double rx = cx + ringR * Math.cos(ang), rz = cz + ringR * Math.sin(ang);
            double rh = MacroTerrain.height(rx, rz);
            if (rh >= 59.5
                    || CoastalDynamics.infoInto(rx, rz, cd)[1] >= 0.20) {
                return null;
            }
        }
        double floorY = Math.max(8.0, hCenter - depth);
        double p1 = 2.0 * Math.PI * hash01(seed, gx, gz, 0xB10E05L);
        double p2 = 2.0 * Math.PI * hash01(seed, gx, gz, 0xB10E06L);
        return new BlueHole(cx, cz, r, floorY, Math.min(60.2, hCenter + 1.0), p1, p2);
    }

    // ===== 3. 深海冷泉与卤水池 (Cold Seep & Brine Pool) =====

    private static double coldSeepQ(ColdSeep cs, double x, double z) {
        double dx = x - cs.cx, dz = z - cs.cz;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d < 1e-6) return 0.0;
        double ang = Math.atan2(dz, dx);
        double shape = 1.0 + 0.10 * Math.cos(2.0 * ang + cs.p1) + 0.06 * Math.sin(3.0 * ang + cs.p2);
        return (d / shape) / cs.r;
    }

    private static double applyColdSeep(double x, double z, double h) {
        ColdSeep cs = findColdSeep(x, z);
        if (cs == null) return h;
        double q = coldSeepQ(cs, x, z);
        if (q >= 1.25) return h;
        double nh = h;
        if (q < 0.72) {
            double basinW = 1.0 - sstep01((q - 0.35) / 0.37);
            nh = h - 3.2 * basinW;
        }
        double rimU = (q - 0.95) / 0.24;
        double rimMound = 1.8 * Math.exp(-(rimU * rimU)) * (1.0 - sstep01((q - 1.05) / 0.20));
        nh += rimMound;
        return Math.max(-55.2, nh);
    }

    private static ColdSeep findColdSeep(double x, double z) {
        return findColdSeepWithin(STATE, x, z, 36.0);
    }

    private static ColdSeep findColdSeepWithin(State st, double x, double z, double searchPad) {
        int gx0 = Math.floorDiv((int) Math.floor(x - searchPad), (int) COLD_SEEP_CELL);
        int gx1 = Math.floorDiv((int) Math.floor(x + searchPad), (int) COLD_SEEP_CELL);
        int gz0 = Math.floorDiv((int) Math.floor(z - searchPad), (int) COLD_SEEP_CELL);
        int gz1 = Math.floorDiv((int) Math.floor(z + searchPad), (int) COLD_SEEP_CELL);
        double maxR2 = searchPad * searchPad;
        ColdSeep best = null;
        double bestQ = Double.MAX_VALUE;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                double cx = (gx + 0.22 + 0.56 * hash01(st.seed, gx, gz, 0xC01D01L)) * COLD_SEEP_CELL;
                double cz = (gz + 0.22 + 0.56 * hash01(st.seed, gx, gz, 0xC01D02L)) * COLD_SEEP_CELL;
                double dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz > maxR2) continue;
                ColdSeep cs = getOrEvalColdSeep(st, gx, gz, cx, cz);
                if (cs != null) {
                    double q = coldSeepQ(cs, x, z);
                    if (q < bestQ) {
                        bestQ = q;
                        best = cs;
                    }
                }
            }
        }
        return best;
    }

    private static ColdSeep getOrEvalColdSeep(State st, int gx, int gz, double cx, double cz) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.coldSeeps.get(key);
        if (cached == null) {
            ColdSeep cs = validateColdSeep(st.seed, gx, gz, cx, cz);
            cached = cs == null ? REJECT : cs;
            if (st.coldSeeps.size() > CACHE_MAX) st.coldSeeps.clear();
            Object prev = st.coldSeeps.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (ColdSeep) cached;
    }

    private static ColdSeep validateColdSeep(long seed, int gx, int gz, double cx, double cz) {
        if (hash01(seed, gx, gz, 0xC01D5EL) >= 0.28) return null;
        double hCenter = MacroTerrain.height(cx, cz);
        if (hCenter < -48.0 || hCenter > -14.0) return null;
        double[] og = Relief.oceanGeo(cx, cz);
        if (og[2] < 0.16 && (og[0] < 0.08 || og[0] > 0.42)) return null;
        double r = 14.0 + 8.0 * hash01(seed, gx, gz, 0xC01D03L);
        double p1 = 2.0 * Math.PI * hash01(seed, gx, gz, 0xC01D04L);
        double p2 = 2.0 * Math.PI * hash01(seed, gx, gz, 0xC01D05L);
        return new ColdSeep(cx, cz, r, p1, p2);
    }

    private static double hash01(long seed, int a, int b, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L ^ (a * 0xBF58476D1CE4E5B9L) ^ (b * 0x94D049BB133111EBL);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double sstep01(double x) {
        double t = Math.max(0.0, Math.min(1.0, x));
        return t * t * (3.0 - 2.0 * t);
    }
}
