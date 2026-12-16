package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 双尺度干盐湖盐滩（Playa / Salar）：
 * <ul>
 *   <li><b>宏观尺度</b>：直接落地 {@link MacroHydro#nearDryLakeLevel} 极旱内流大盆（如乌尤尼/罗布泊型）；</li>
 *   <li><b>中尺度</b>：在降水 &lt; 0.22 干旱/盆岭封闭洼地以 {@code 320×320} 自包含单元生成半径 28–64 格盐盘（补足 {@link Ponds} 干旱空窗）。</li>
 * </ul>
 * 盐盘中心经 24 点封闭圈闭校验后平滑压平，并在部分盆心保留 1 格极浅封闭卤水镜面（水位严格低于盆沿 ≥2 格）。
 */
public final class SaltPlayas {
    private SaltPlayas() {}

    static final int GRID = 320;
    private static final double PAD = 80.0;
    private static final double R_MIN = 28.0, R_MAX = 64.0;
    private static final double LOBE = 1.17;   // R_MAX * LOBE = 74.88 < PAD(80)，绝不跨格
    private static final double P_KEEP = 0.65;
    private static final int RIM_N = 24;
    private static final int CACHE_MAX = 48_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> playas = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

    static final class Playa {
        final double cx, cz, r, floorY, brineLevel;
        final boolean hasBrine;
        final double ang, a1, a2, p1, p2;

        Playa(double cx, double cz, double r, double floorY, boolean hasBrine, double brineLevel,
              double ang, double a1, double a2, double p1, double p2) {
            this.cx = cx;
            this.cz = cz;
            this.r = r;
            this.floorY = floorY;
            this.hasBrine = hasBrine;
            this.brineLevel = brineLevel;
            this.ang = ang;
            this.a1 = a1;
            this.a2 = a2;
            this.p1 = p1;
            this.p2 = p2;
        }

        double shape(double th) {
            return 1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2);
        }

        double rho(double x, double z) {
            double dx = x - cx, dz = z - cz;
            double d = Math.hypot(dx, dz);
            if (d < 1e-9) return 0.0;
            double th = Math.atan2(dz, dx) - ang;
            return d / (r * shape(th));
        }
    }

    static void bindSeed(long s) {
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** 在连续未侵蚀+水系面 {@code h} 上平滑压平干盐盘盆底。 */
    static double carve(double x, double z, double h) {
        return carveInternal(x, z, h, true);
    }

    /** 粗尺度 LOD 专用宏观内流盐盘压平（跳过中尺度盐盘缓存与微水系探针）。 */
    static double carveCoarse(double x, double z, double h) {
        return carveInternal(x, z, h, false);
    }

    private static double carveInternal(double x, double z, double h, boolean includeMeso) {
        if (h < 63.5) return h;
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.26) return h;
        double hFade = sstep(63.5, 65.5, h);
        double[] dry = MacroHydro.nearDryLakeInfo(x, z);
        double out = h;
        double dryW = 0.0;
        if (dry != null && h < dry[1] - 0.5) {
            double dryFill = dry[1];
            double temp = MacroClimate.temperature(x, z);
            double climW = sstep(0.0, 3.0, temp) * sstep(0.26, 0.20, prec);
            if (climW > 0.0) {
                double flatY = Math.max(65.0, dryFill - 3.2);
                double wEdge = sstep(dryFill - 0.5, dryFill - 4.2, h);
                dryW = wEdge * climW * dry[0];
                double deepPocket = sstep(flatY - 0.8, flatY - 2.4, h);
                long seed = STATE.seed;
                double pn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A171L, x, z, 180.0, 2, 0.5);
                double brine = deepPocket * sstep(0.58, 0.78, pn) * sstep(0.75, 0.95, wEdge)
                    * sstep(0.75, 0.95, climW) * sstep(0.35, 0.65, dry[0]);
                double target = flatY - 1.15 * brine;
                double avoid = dryW > 0.0 ? Drainage.hydroAvoidFade(x, z, includeMeso, 2.0, 14.0) : 1.0;
                out = h + (target - h) * dryW * hFade * avoid;
            }
        }
        if (!includeMeso || prec >= 0.24) return out;
        double mesoSuppress = 1.0 - sstep(0.05, 0.25, dryW);
        if (mesoSuppress <= 0.0) return out;
        Playa p = at(x, z);
        if (p == null) return out;
        double rho = p.rho(x, z);
        if (rho >= 1.0) return out;
        double avoid = Drainage.hydroAvoidFade(x, z, true, 2.0, 14.0);
        if (avoid <= 0.0) return out;
        double w = sstep(1.0, 0.62, rho) * hFade * mesoSuppress * avoid;
        double cut = p.hasBrine ? 1.15 * sstep(0.42, 0.24, rho) : 0.0;
        double target = Math.min(out, p.floorY) - cut;
        return out + (target - out) * w;
    }

    /** 封闭浅卤水镜面水位（仅当实心床面严格低于水面），非卤水区返回 NaN。 */
    static double water(double x, double z, double ground) {
        return waterInternal(x, z, ground, true);
    }

    /** 粗尺度 LOD 专用宏观干盐湖浅卤水水位（跳过小溪/小湖/中尺度盐盘缓存）。 */
    static double waterCoarse(double x, double z, double ground) {
        return waterInternal(x, z, ground, false);
    }

    private static double waterInternal(double x, double z, double ground, boolean includeMeso) {
        if (ground < 63.0) return Double.NaN;
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.24) return Double.NaN;
        double dryFill = MacroHydro.dryLakePrimaryLevel(x, z);
        if (Double.isFinite(dryFill) && prec <= 0.22
                && !MacroHydro.hasChannel(x, z)
                && (!includeMeso || Drainage.creekSignedEdgeDistance(x, z) > 3.0)) {
            double temp = MacroClimate.temperature(x, z);
            double climW = sstep(0.0, 3.0, temp) * sstep(0.26, 0.20, prec);
            double avoid = Drainage.hydroAvoidFade(x, z, includeMeso, 2.0, 14.0);
            if (climW >= 0.85 && avoid >= 0.90 && ground < dryFill - 1.2) {
                double pn = 0.5 + 0.5 * Relief.fbmPublic(STATE.seed ^ 0x5A171L, x, z, 180.0, 2, 0.5);
                if (pn > 0.58) {
                    double flatY = Math.max(65.0, dryFill - 3.2);
                    double rawLv = flatY - 0.25;
                    if (rawLv <= dryFill - 2.0) {
                        double lv = MacroErosion.softTopCap(rawLv);
                        if (ground < lv) return lv;
                    }
                }
            }
        }
        if (!includeMeso) return Double.NaN;
        double[] cg = MacroHydro.channelGeom(x, z);
        if (cg != null && cg[4] < 0.5) return Double.NaN;
        Playa p = at(x, z);
        if (p == null || !p.hasBrine || p.rho(x, z) >= 0.45) return Double.NaN;
        double lv = MacroErosion.softTopCap(p.brineLevel);
        return ground < lv ? lv : Double.NaN;
    }

    /**
     * 查询 {@code (x, z)} 处的干盐湖盐滩状态：{intensity(0..1), isBrineCenter(0/1), edgeRho}，无返回 {@code null}。
     */
    public static double[] infoAt(double x, double z) {
        return infoAtForBed(x, z, Double.NaN, false);
    }

    /**
     * 基于已知地面高程 {@code hBed} 查询干盐湖盐滩状态；{@code coarse == true} 时仅判宏观内流盆，跳过中尺度缓存。
     */
    public static double[] infoAtForBed(double x, double z, double hBed, boolean coarse) {
        double prec = MacroClimate.precipitation(x, z);
        double temp = MacroClimate.temperature(x, z);
        if (prec >= 0.26 || temp < 0.0) return null;
        double[] dry = MacroHydro.nearDryLakeInfo(x, z);
        if (dry != null) {
            double dryFill = dry[1];
            double h = Double.isNaN(hBed) ? MacroErosion.finalHeight(x, z) : hBed;
            if (h >= 64.5 && h < dryFill + 1.4) {
                double flatY = Math.max(65.0, dryFill - 3.2);
                double climW = sstep(0.0, 3.0, temp) * sstep(0.26, 0.20, prec);
                if (climW <= 0.02) return null;
                double intensity = climW * dry[0] * sstep(dryFill + 1.4, dryFill - 2.6, h);
                double edgeRho = 1.0 - sstep(dryFill + 1.4, dryFill - 3.0, h) * 0.78 * climW * dry[0];
                double brine = (dry[0] >= 0.45 && h < flatY - 0.25 && temp >= 1.0 && prec <= 0.22) ? 1.0 : 0.0;
                return new double[] {intensity, brine, edgeRho};
            }
        }
        if (coarse || prec >= 0.24 || temp < 4.0) return null;
        Playa p = at(x, z);
        if (p == null) return null;
        double rho = p.rho(x, z);
        if (rho >= 1.0) return null;
        double intensity = sstep(1.0, 0.72, rho);
        double brine = (p.hasBrine && rho < 0.40) ? 1.0 : 0.0;
        return new double[] {intensity, brine, rho};
    }

    private static Playa at(double x, double z) {
        State st = STATE;
        long s = st.seed;
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        long m = cellMix(s, gx, gz);
        if ((m & 0xFFFFL) * (1.0 / 65536.0) >= P_KEEP) return null;
        double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
        double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
        double uR = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
        double cx = gx * (double) GRID + PAD + (GRID - 2.0 * PAD) * uX;
        double cz = gz * (double) GRID + PAD + (GRID - 2.0 * PAD) * uZ;
        double r = R_MIN + (R_MAX - R_MIN) * uR;
        double reach = r * LOBE;
        if (Math.abs(x - cx) > reach || Math.abs(z - cz) > reach) return null;
        return getOrEval(st, gx, gz, cx, cz, r);
    }

    private static Playa getOrEval(State st, int gx, int gz, double cx, double cz, double r) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.playas.get(key);
        if (cached == null) {
            Playa p = validate(st.seed, gx, gz, cx, cz, r);
            cached = p == null ? REJECT : p;
            if (st.playas.size() > CACHE_MAX) st.playas.clear();
            Object prev = st.playas.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Playa) cached;
    }

    private static Playa validate(long s, int gx, int gz, double cx, double cz, double r) {
        if (MacroTerrain.height(cx, cz) < 66.0) return null;
        if (MacroClimate.temperature(cx, cz) < 4.0 || MacroClimate.precipitation(cx, cz) >= 0.22) return null;
        if (MacroTerrain.inActiveVolcanoCore(cx, cz, 80.0)) return null;
        if (MacroHydro.valleyNorm(cx, cz) < 2.0) {
            double[] cg = MacroHydro.channelGeom(cx, cz);
            if (cg == null || cg[4] < 0.5) return null;
        }
        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) return null;
        if (!Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))) return null;
        if (!Double.isNaN(MacroHydro.nearDryLakeLevel(cx, cz))) return null;
        if (MacroHydro.nearestRiverEdgeWithin(cx, cz, r + 18.0, true) < r + 10.0) return null;
        if (Creeks.edgeDistance(cx, cz, 14, false) < 14.0 || Ponds.at(cx, cz) != null) return null;
        if (Oxbows.coastalFade(cx, cz) < 0.99) return null;

        double hCenter = MacroErosion.postCoastHeight(cx, cz);
        if (hCenter < 66.0) return null;

        double ang = 2.0 * Math.PI * hash01(s, gx, gz, 4);
        double a1 = 0.04 + 0.06 * hash01(s, gx, gz, 5);
        double a2 = 0.02 + 0.04 * hash01(s, gx, gz, 6);
        double p1 = 2.0 * Math.PI * hash01(s, gx, gz, 7);
        double p2 = 2.0 * Math.PI * hash01(s, gx, gz, 8);

        double rimMin = Double.POSITIVE_INFINITY, rimMax = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < RIM_N; k++) {
            double th = (2.0 * Math.PI * k) / RIM_N;
            double rr = r * (1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2));
            double rx = cx + rr * Math.cos(th + ang), rz = cz + rr * Math.sin(th + ang);
            if (MacroHydro.valleyNorm(rx, rz) < 1.8) {
                double[] cgR = MacroHydro.channelGeom(rx, rz);
                if (cgR == null || cgR[4] < 0.5) return null;
            }
            if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx, rz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(rx, rz))
                    || MacroHydro.nearestRiverEdgeWithin(rx, rz, 14.0, true) < 10.0
                    || Creeks.edgeDistance(rx, rz, 12, false) < 6.0
                    || Oxbows.coastalFade(rx, rz) < 0.99) {
                return null;
            }
            double[] rpn = Ponds.nearWithin(rx, rz, 1.05);
            if (rpn != null && rpn[0] < 1.05) return null;
            if ((k & 1) == 0 && Ponds.at(cx + 0.55 * rr * Math.cos(th + ang), cz + 0.55 * rr * Math.sin(th + ang)) != null) {
                return null;
            }
            double rh = MacroErosion.postCoastHeight(rx, rz);
            if (rh < 66.0) return null;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
        }
        if (rimMax - rimMin > 8.5) return null;
        if (hCenter > rimMin + 2.0) return null;

        double floorY = Math.floor(rimMin - 2.0) + 0.3;
        if (floorY < 64.8) return null;
        boolean hasBrine = hash01(s, gx, gz, 9) < 0.60;
        double brineLevel = floorY - 0.15;
        return new Playa(cx, cz, r, floorY, hasBrine, brineLevel, ang, a1, a2, p1, p2);
    }

    private static long cellMix(long s, int gx, int gz) {
        long h = s * 0x9E3779B97F4A7C15L ^ (gx * 0xBF58476D1CE4E5B9L) ^ (gz * 0x94D049BB133111EBL);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static double hash01(long s, int gx, int gz, int salt) {
        long h = s * 0x9E3779B97F4A7C15L ^ (gx * 0xBF58476D1CE4E5B9L)
               ^ (gz * 0x94D049BB133111EBL) ^ (salt * 0x517CC1B727220A95L);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double sstep(double edge0, double edge1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }
}
