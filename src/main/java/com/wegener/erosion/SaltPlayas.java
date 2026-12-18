package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.SeedEpoch;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 双尺度干盐湖盐滩（Playa / Salar）：
 * <ul>
 *   <li><b>宏观尺度</b>：直接落地 {@link MacroHydro#nearDryLakeLevel} 极旱内流大盆（如乌尤尼/罗布泊型）；</li>
 *   <li><b>中尺度</b>：在降水 &lt; 0.24 干旱盆岭封闭洼地检出真实地形最低封闭中心与天然盐盘半径，结合浅潜水面 $H_{\text{wt}}$ 补给与蒸发收支决定是否积留浅卤水，并在 {@code baseFinal} 上刻凹（退出 Stage 7 级联）。</li>
 * </ul>
 * 盐盘中心经 24 点封闭圈闭校验后平滑压平，并在有浅地下水位补给的盆心保留极浅封闭卤水镜面（水位严格低于盆沿 ≥2 格）。
 */
public final class SaltPlayas {
    private SaltPlayas() {}

    static final int GRID = 320;
    private static final double PAD = 80.0;
    private static final double R_MIN = 28.0, R_MAX = 64.0;
    private static final double LOBE = 1.17;   // R_MAX * LOBE = 74.88 < PAD(80)，绝不跨格
    private static final int RIM_N = 24;
    private static final int CACHE_MAX = 48_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final long epoch;
        final ConcurrentHashMap<Long, Object> playas = new ConcurrentHashMap<>();
        State(long seed, long epoch) { this.seed = seed; this.epoch = epoch; }
    }

    private static volatile State STATE = new State(0L, 0L);
    private static final ThreadLocal<double[]> WB_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    private static final class LastPlaya {
        long epoch = Long.MIN_VALUE;
        int gx, gz;
        Playa p; // null 表示该 320 格单元无有效中尺度盐盘
    }
    private static final ThreadLocal<LastPlaya> LAST_MEMO = ThreadLocal.withInitial(LastPlaya::new);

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
        STATE = new State(s, SeedEpoch.nextErosion());
    }

    static void clearState() {
        STATE = new State(0L, SeedEpoch.nextErosion());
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
                double[] wb = WB_SCRATCH.get();
                MacroClimate.waterBalanceMmInto(x, z, dryFill, wb);
                double aridityW = sstep(0.03, 0.16, wb[0] / Math.max(120.0, wb[1]));
                double brineThresh = 0.62 - 0.18 * aridityW;
                double pn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A171L, x, z, 180.0, 2, 0.5);
                double brine = deepPocket * sstep(brineThresh, brineThresh + 0.18, pn) * sstep(0.75, 0.95, wEdge)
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
                double[] wb = WB_SCRATCH.get();
                MacroClimate.waterBalanceMmInto(x, z, dryFill, wb);
                double aridityW = sstep(0.03, 0.16, wb[0] / Math.max(120.0, wb[1]));
                double brineThresh = 0.62 - 0.18 * aridityW;
                double pn = 0.5 + 0.5 * Relief.fbmPublic(STATE.seed ^ 0x5A171L, x, z, 180.0, 2, 0.5);
                if (pn > brineThresh) {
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

    /** 起伏层掩膜：抹平干盐盘盘底随机起伏并钳制卤水盆沿负起伏，防漏水。 */
    static double applyReliefMask(double x, double z, double h, double r) {
        if (r == 0.0 || h < 63.5) return r;
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.26) return r;
        double out = r;
        double[] dry = MacroHydro.nearDryLakeInfo(x, z);
        if (dry != null && h < dry[1] - 0.2) {
            double temp = MacroClimate.temperature(x, z);
            double climW = sstep(0.0, 3.0, temp) * sstep(0.26, 0.20, prec);
            if (climW > 0.0) {
                double flatY = Math.max(65.0, dry[1] - 3.2);
                double panMask = climW * dry[0] * sstep(dry[1] - 0.2, dry[1] - 3.6, h);
                out *= (1.0 - panMask);
                if (out < 0.0) {
                    double lim = Math.min(0.0, flatY - 0.25 + 0.45 - h);
                    if (out < lim) out = out + (lim - out) * dry[0];
                }
            }
        }
        if (out == 0.0 || prec >= 0.24) return out;
        Playa p = at(x, z);
        if (p == null) return out;
        double rho = p.rho(x, z);
        if (rho < 1.08) {
            out *= sstep(0.65, 1.08, rho);
            if (out < 0.0 && p.hasBrine && rho < 1.08) {
                double lim = Math.min(0.0, p.brineLevel + 0.45 - h);
                if (out < lim) out = lim;
            }
        }
        return out;
    }

    /** 防止 liftShallowInlandSag 抬升干盐湖低洼卤水汇聚中心（细尺度含中尺度盐盘）。 */
    static double sagProtectFade(double x, double z) {
        return sagProtectInternal(x, z, true);
    }

    /** 防止 liftShallowInlandSagCoarse 抬升宏观干盐湖低洼卤水汇聚中心。 */
    static double sagProtectFadeCoarse(double x, double z) {
        return sagProtectInternal(x, z, false);
    }

    private static double sagProtectInternal(double x, double z, boolean includeMeso) {
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.26) return 1.0;
        double dryFill = MacroHydro.dryLakePrimaryLevel(x, z);
        if (Double.isFinite(dryFill) && prec <= 0.22 && MacroClimate.temperature(x, z) >= 0.0) {
            return 0.0;
        }
        if (includeMeso && prec < 0.24) {
            Playa p = at(x, z);
            if (p != null && p.rho(x, z) < 1.05) return 0.0;
        }
        return 1.0;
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
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        Playa p;
        LastPlaya lm = LAST_MEMO.get();
        if (lm.epoch == st.epoch && lm.gx == gx && lm.gz == gz) {
            p = lm.p;
        } else {
            p = getOrEval(st, gx, gz);
            lm.epoch = st.epoch;
            lm.gx = gx;
            lm.gz = gz;
            lm.p = p;
        }
        if (p == null) return null;
        double reach = p.r * LOBE;
        if (Math.abs(x - p.cx) > reach || Math.abs(z - p.cz) > reach) return null;
        return p;
    }

    private static Playa getOrEval(State st, int gx, int gz) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.playas.get(key);
        if (cached == null) {
            Playa p = validate(st.seed, gx, gz);
            cached = p == null ? REJECT : p;
            if (st.playas.size() > CACHE_MAX) st.playas.clear();
            Object prev = st.playas.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Playa) cached;
    }

    private static Playa validate(long s, int gx, int gz) {
        double xMin = gx * (double) GRID + PAD, zMin = gz * (double) GRID + PAD;
        double span = GRID - 2.0 * PAD; // 160m

        // 极速气候/地形预筛：中心与四角皆非干旱可洼区则 O(1) 淘汰
        boolean anyArid = false;
        double[][] probePts = {
            {xMin + 0.5 * span, zMin + 0.5 * span},
            {xMin, zMin}, {xMin + span, zMin}, {xMin, zMin + span}, {xMin + span, zMin + span}
        };
        for (double[] pt : probePts) {
            if (MacroClimate.precipitation(pt[0], pt[1]) < 0.25
                    && MacroClimate.temperature(pt[0], pt[1]) >= 3.0
                    && MacroTerrain.height(pt[0], pt[1]) >= 64.5) {
                anyArid = true;
                break;
            }
        }
        if (!anyArid) return null;

        // 7×7 晶格定位真地形局部闭合最低洼地中心 (cx, cz)，拒绝随机哈希偏移
        double bestH = Double.POSITIVE_INFINITY, sumH = 0.0;
        double cx = xMin + 0.5 * span, cz = zMin + 0.5 * span;
        double step = span / 6.0;
        int cntH = 0;
        for (int j = 0; j < 7; j++) {
            double pz = zMin + j * step;
            for (int i = 0; i < 7; i++) {
                double px = xMin + i * step;
                double hp = MacroTerrain.height(px, pz);
                sumH += hp;
                cntH++;
                if (hp < bestH) {
                    bestH = hp;
                    cx = px;
                    cz = pz;
                }
            }
        }
        double meanH = sumH / cntH;
        if (bestH < 66.0 || bestH > meanH - 0.15) return null;

        if (MacroClimate.temperature(cx, cz) < 4.0 || MacroClimate.precipitation(cx, cz) >= 0.22) return null;
        if (MacroHydro.openSeaFade(cx, cz) > 0.08) return null;
        if (MacroTerrain.inActiveVolcanoCore(cx, cz, 80.0)) return null;
        if (MacroHydro.valleyNorm(cx, cz) < 2.0) {
            double[] cg = MacroHydro.channelGeom(cx, cz);
            if (cg == null || cg[4] < 0.5) return null;
        }
        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) return null;
        if (!Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))) return null;
        if (!Double.isNaN(MacroHydro.nearDryLakeLevel(cx, cz))) return null;

        // 按地形封闭半径估算自然盐盘半径 [28, 64]
        double hN = MacroTerrain.height(cx, cz - 44.0), hS = MacroTerrain.height(cx, cz + 44.0);
        double hW = MacroTerrain.height(cx - 44.0, cz), hE = MacroTerrain.height(cx + 44.0, cz);
        double rimRise = 0.25 * (hN + hS + hW + hE) - bestH;
        double r = R_MIN + (R_MAX - R_MIN) * (1.0 - sstep(0.6, 5.2, rimRise));

        if (MacroHydro.nearestRiverEdgeWithin(cx, cz, r + 18.0, true) < r + 10.0) return null;
        if (Creeks.edgeDistance(cx, cz, 14, false) < 14.0 || Ponds.at(cx, cz) != null) return null;
        if (Oxbows.coastalFade(cx, cz) < 0.99) return null;

        double hCenter = MacroErosion.baseFinal(cx, cz);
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
            double rh = MacroErosion.baseFinal(rx, rz);
            if (rh < 66.0) return null;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
        }
        if (rimMax - rimMin > 8.5) return null;
        if (hCenter > rimMin + 2.0) return null;

        double floorY = Math.floor(rimMin - 2.0) + 0.3;
        if (floorY < 64.8) return null;
        double brineLevel = floorY - 0.15;

        // 浅潜水面 H_wt 补给与蒸发平衡裁定卤水镜面（周边高地集水产流 Q_up 与低盆 P/PET 联合驱动）
        double[] wbC = WB_SCRATCH.get();
        MacroClimate.waterBalanceMmInto(cx, cz, floorY, wbC);
        double pBasin = wbC[0], petBasin = Math.max(120.0, wbC[1]);
        double upMax = floorY;
        for (int k = 0; k < 8; k++) {
            double ak = k * (Math.PI * 0.25);
            double uh = MacroTerrain.heightMacro(cx + 512.0 * Math.cos(ak), cz + 512.0 * Math.sin(ak));
            if (uh > upMax) upMax = uh;
        }
        MacroClimate.waterBalanceMmInto(cx, cz, upMax, wbC);
        double qUp = wbC[2];
        boolean hasBrine = brineLevel >= 64.5 && ((upMax - floorY >= 14.0 && qUp >= 8.0)
            || (floorY <= 80.0 && (pBasin / petBasin) >= 0.14));
        return new Playa(cx, cz, r, floorY, hasBrine, brineLevel, ang, a1, a2, p1, p2);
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
