package com.wegener.climate;

import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * W2 气候层（决策0055）：在宏观地形上计算的纯函数气候场（SPEC §3.4/§5.3——屏障已存在，迎风/背风成立）。
 *
 * <p>温度 = 纬度（周期 24000，赤道→极地 12000 = 4 主带 × 3000，三角波对称）线性 28→−25°C
 * − 递减率 6°C/100格（标定至 W1 高程谱：温带雪线 ≈ h250、极地海平面雪原；SPEC 雪线 140 为
 * 早期原型旧标尺，重标登记 D5）。
 * 降水 = 纬度带（ITCZ 湿-副热带干-温带湿-极地干）× 迎风水分行进：沿上风方向 6144 格逐格结算
 * （陆上地形抬升耗水、海上补水 0.15/格）——雨影在山后成立。风带：信风/西风/极风（纯纬向，W2 近似）。</p>
 *
 * <p>性能：256 格粗格缓存（ConcurrentHashMap，确定性重算，超限清空）——群系查询为每 quart 一次，
 * 命中路径 = 哈希查找 + 分类。纯函数 (种子,x,z)→气候；种子与 MacroTerrain 同生命周期绑定（P6）。</p>
 */
public final class MacroClimate {

    // ===== 纬度与双季轨道辐射 EBM（Wave 2 第一性原理重构）=====
    static final double LAT_PERIOD = 16000;
    static final double LAT_SPHERE_WEIGHT = 0.75;
    static final double LAPSE_PER_BLOCK = 0.143;          // 22 m/格等效均值（含湿-干连续调制 0.86–1.08×）
    static final double TEMP_NOISE_AMP = 1.6, TEMP_NOISE_WL = 1024;

    private static final int EBM_N = 256;
    private static final double EBM_S0 = 1361.0;
    private static final double EBM_OBLIQUITY_RAD = Math.toRadians(23.44);
    private static final int EBM_ORBIT_STEPS = 24;
    private static final double EBM_A = 203.0;
    private static final double EBM_B = 2.06;
    private static final double EBM_D = 0.46;
    private static final double EBM_ALPHA_BASE = 0.30;
    private static final double EBM_ALPHA_ICE = 0.40;
    private static final double OMEGA_C_LAND = 2.4;
    private static final double OMEGA_C_OCEAN = 22.0;
    private static final double B_EFF_SEASON = 4.6;
    private static final double PLATEAU_HEAT_MAX = 3.4;

    private static final double[] EBM_TZONAL = new double[EBM_N + 1];
    private static final double[] EBM_QABS1 = new double[EBM_N + 1];
    private static final double[] EBM_SABS = new double[EBM_N + 1];

    // ===== 气压风场与 Clausius–Clapeyron 水汽平流-凝结 =====
    static final double PRECIP_NOISE_AMP = 0.04, PRECIP_NOISE_WL = 2560;
    static final int WIND_CELLS = 48;
    private static final int CC_SEA_SAT_STEPS = 5;
    private static final double CC_MM_SCALE = 3500.0;
    private static final double CC_P_HALF_MM = 900.0;
    /** Smith–Barstad 云水向降水平流沉降率（单步 256 m 特征滞后长度 L_fall ≈ 350 m，单位积分严格守恒、零下风向水分漂移）。 */
    private static final double CC_CLOUD_FALL_RATE = 0.52;
    private static final double GEOSTROPHIC_GAMMA = 0.28;
    private static final double THERM_P_COEFF = 0.55;
    static final int REALM_CELL = 512;

    // ===== Stommel 无散洋流流函数与 PDD 冰川物质平衡 =====
    static final int CELL = 256;
    static final int COAST_CELL = 512;
    static final int CACHE_MAX = 48_000;
    private static final double LAT_CAP_L0 = 0.83;
    private static final double LAT_CAP_H = 1.0 - LAT_CAP_L0;
    private static final double LAT_CAP_G0 =
        LAT_SPHERE_WEIGHT * (Math.asin(LAT_CAP_L0) / (Math.PI * 0.5)) + (1.0 - LAT_SPHERE_WEIGHT) * LAT_CAP_L0;
    private static final double LAT_CAP_M0 =
        LAT_SPHERE_WEIGHT * (2.0 / Math.PI) / Math.sqrt(1.0 - LAT_CAP_L0 * LAT_CAP_L0) + (1.0 - LAT_SPHERE_WEIGHT);
    private static final double LAT_CAP_DG = 1.0 - LAT_CAP_G0;
    private static final double LAT_CAP_A = LAT_CAP_M0 * LAT_CAP_H;
    private static final double LAT_CAP_B = 3.0 * LAT_CAP_DG - 2.0 * LAT_CAP_A;
    private static final double LAT_CAP_C = LAT_CAP_A - 2.0 * LAT_CAP_DG;
    private static final double PSI_SCALE = 11.5;
    private static final int[] STOMMEL_OFFS = {1, 2, 3, 4, 6, 8, 11, 14, 18, 23, 28, 34};
    private static final double[] STOMMEL_DS = {1.0, 1.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 5.0, 5.0, 6.0};
    private static final int CUR_ADVECT_STEPS = 14;
    private static final double CUR_TAU = 5.5;
    private static final double CUR_DT = 0.95;
    private static final double PDD_DDF_SNOW = 4.5;
    private static final double PDD_SIGMA_EFF = 4.242640687119285; // sqrt(2) * 3.0 °C 日际方差
    private static final int ENCLOSED_SUBSEA_MAX_256 = 128; // 与 MacroHydro.INLAND_MAX=24 (512m格) 同量级的 256m 闭合陆内洼地上限

    private static final int GAUSS1024_N = 21;
    private static final int[] GAUSS1024_DX = new int[GAUSS1024_N];
    private static final int[] GAUSS1024_DZ = new int[GAUSS1024_N];
    private static final double[] GAUSS1024_W = new double[GAUSS1024_N];
    private static double GAUSS1024_SUMW;

    static {
        initEbmLut();
        initGaussStencil();
    }

    private static void initGaussStencil() {
        int idx10 = 0;
        double sumW10 = 0.0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int r2 = dx * dx + dz * dz;
                if (r2 > 5) continue;
                double w = Math.exp(-r2 / 1.875);
                GAUSS1024_DX[idx10] = dx;
                GAUSS1024_DZ[idx10] = dz;
                GAUSS1024_W[idx10] = w;
                sumW10 += w;
                idx10++;
            }
        }
        GAUSS1024_SUMW = sumW10;
    }

    private static void initEbmLut() {
        double sinObl = Math.sin(EBM_OBLIQUITY_RAD);
        double[] qMeanPhi = new double[EBM_N + 1];
        double[] qHarm1Phi = new double[EBM_N + 1];
        double[] sAbsPhi = new double[EBM_N + 1];
        double[] xSin = new double[EBM_N + 1];
        for (int i = 0; i <= EBM_N; i++) {
            double g = i / (double) EBM_N;
            double phi = g * (Math.PI * 0.5);
            double sinP = Math.sin(phi), cosP = Math.cos(phi);
            double tanP = cosP > 1e-8 ? sinP / cosP : 1e8;
            xSin[i] = sinP;
            double sumQ = 0.0, sumQ1 = 0.0;
            for (int m = 0; m < EBM_ORBIT_STEPS; m++) {
                double lam = (2.0 * Math.PI * m) / EBM_ORBIT_STEPS;
                double sinD = sinObl * Math.cos(lam);
                double cosD = Math.sqrt(Math.max(0.0, 1.0 - sinD * sinD));
                double tanD = sinD / Math.max(1e-8, cosD);
                double cosH0 = Math.max(-1.0, Math.min(1.0, -tanP * tanD));
                double h0 = Math.acos(cosH0);
                double qDay = (EBM_S0 / Math.PI) * (h0 * sinP * sinD + cosP * cosD * Math.sin(h0));
                sumQ += qDay;
                sumQ1 += qDay * Math.cos(lam);
            }
            qMeanPhi[i] = sumQ / EBM_ORBIT_STEPS;
            qHarm1Phi[i] = (2.0 * sumQ1) / EBM_ORBIT_STEPS;
            double alpha = EBM_ALPHA_BASE + EBM_ALPHA_ICE * smooth01((90.0 * g - 54.0) / 30.0);
            sAbsPhi[i] = (1.0 - alpha) * qMeanPhi[i];
            EBM_SABS[i] = sAbsPhi[i];
            double qSemiEq = 24.0 * cosP * cosP;
            EBM_QABS1[i] = (1.0 - alpha) * Math.sqrt(qHarm1Phi[i] * qHarm1Phi[i] + qSemiEq * qSemiEq);
        }
        // 在 x = sin(phi) ∈ [0,1] 上投影至 Legendre 偶数阶模态 P0, P2, P4 并解析求解 North 能量平衡方程
        double s0Hat = 0.0, s2Hat = 0.0, s4Hat = 0.0;
        final int XN = 512;
        for (int k = 0; k < XN; k++) {
            double xm = (k + 0.5) / XN;
            double gm = Math.asin(xm) / (Math.PI * 0.5);
            double sAbs = interpLut(sAbsPhi, gm);
            double xm2 = xm * xm;
            double p2 = 0.5 * (3.0 * xm2 - 1.0);
            double p4 = 0.125 * (35.0 * xm2 * xm2 - 30.0 * xm2 + 3.0);
            double dx = 1.0 / XN;
            s0Hat += sAbs * dx;
            s2Hat += 5.0 * sAbs * p2 * dx;
            s4Hat += 9.0 * sAbs * p4 * dx;
        }
        double t0 = (s0Hat - EBM_A) / EBM_B;
        double t2 = s2Hat / (EBM_B + 6.0 * EBM_D);
        double t4 = s4Hat / (EBM_B + 20.0 * EBM_D);
        for (int i = 0; i <= EBM_N; i++) {
            double x = xSin[i], x2 = x * x;
            double p2 = 0.5 * (3.0 * x2 - 1.0);
            double p4 = 0.125 * (35.0 * x2 * x2 - 30.0 * x2 + 3.0);
            EBM_TZONAL[i] = t0 + t2 * p2 + t4 * p4;
        }
    }

    private static double interpLut(double[] lut, double g) {
        double u = Math.max(0.0, Math.min(1.0, g)) * EBM_N;
        int i = (int) u;
        if (i >= EBM_N) return lut[EBM_N];
        double f = u - i;
        return lut[i] + (lut[i + 1] - lut[i]) * f;
    }

    /** 24 节气辐射 EBM 解析纬向海平面年均温（°C）。 */
    public static double ebmZonalTemp(double g) {
        return interpLut(EBM_TZONAL, g);
    }

    private static double ebmQabs1(double g) {
        return interpLut(EBM_QABS1, g);
    }

    private static double ebmSabs(double g) {
        return interpLut(EBM_SABS, g);
    }

    private static final int TOPO16_STEP = 16;

    private static final class Topo16Tile {
        final long key;
        final java.util.concurrent.atomic.AtomicReferenceArray<double[]> nodes =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(64);
        Topo16Tile(long key) { this.key = key; }
    }

    private static final class Topo16Gen {
        static final int CAP = 2048;
        static final int MASK = CAP - 1;
        static final int GEN_MAX = 1024;
        final java.util.concurrent.atomic.AtomicReferenceArray<Topo16Tile> slots =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(CAP);
        final java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger(0);

        Topo16Tile get(long key) {
            int idx = (int) (key ^ (key >>> 32)) & MASK;
            for (int p = 0; p < 16; p++) {
                Topo16Tile t = slots.get((idx + p) & MASK);
                if (t == null) return null;
                if (t.key == key) return t;
            }
            return null;
        }

        Topo16Tile putIfAbsent(Topo16Tile cand) {
            long key = cand.key;
            int idx = (int) (key ^ (key >>> 32)) & MASK;
            for (int p = 0; p < 16; p++) {
                int slot = (idx + p) & MASK;
                Topo16Tile cur = slots.get(slot);
                if (cur == null) {
                    if (slots.compareAndSet(slot, null, cand)) {
                        count.incrementAndGet();
                        return cand;
                    }
                    cur = slots.get(slot);
                }
                if (cur != null && cur.key == key) {
                    return cur;
                }
            }
            return null;
        }
    }

    private static final class Topo16Pair {
        final Topo16Gen hot;
        final Topo16Gen prev;
        Topo16Pair(Topo16Gen hot, Topo16Gen prev) {
            this.hot = hot;
            this.prev = prev;
        }
    }

    private static final class Topo16Cache {
        final java.util.concurrent.atomic.AtomicReference<Topo16Pair> pair =
            new java.util.concurrent.atomic.AtomicReference<>(new Topo16Pair(new Topo16Gen(), null));

        Topo16Tile getOrCreate(int tx, int tz) {
            long key = com.wegener.util.HashKeys.of(tx, tz);
            for (int attempt = 0; attempt < 3; attempt++) {
                Topo16Pair p = pair.get();
                Topo16Tile t = p.hot.get(key);
                if (t != null) return t;
                if (p.prev != null) {
                    t = p.prev.get(key);
                    if (t != null) {
                        if (p.hot.count.get() < Topo16Gen.GEN_MAX) {
                            Topo16Tile promoted = p.hot.putIfAbsent(t);
                            if (promoted != null) return promoted;
                        }
                        return t;
                    }
                }
                if (p.hot.count.get() >= Topo16Gen.GEN_MAX) {
                    pair.compareAndSet(p, new Topo16Pair(new Topo16Gen(), p.hot));
                    continue;
                }
                Topo16Tile fresh = new Topo16Tile(key);
                Topo16Tile installed = p.hot.putIfAbsent(fresh);
                if (installed != null) return installed;
                pair.compareAndSet(p, new Topo16Pair(new Topo16Gen(), p.hot));
            }
            return new Topo16Tile(key);
        }
    }

    private static final class State {
        final long seed, epoch;
        final double phase;
        final ConcurrentHashMap<Long, Cell> cells = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, CompletableFuture<Cell>> cellsInFlight = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> hcells = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> realm = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> coast = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, CompletableFuture<double[]>> coastInFlight = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> landFrac512 = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> landElev1024 = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> landElevSmooth1024 = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> rossby512 = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> oceanPsi = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> oceanVel = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> oceanDt = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> oceanDtSmooth = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> enclosedSubSea256 = new ConcurrentHashMap<>();
        final Topo16Cache topo16 = new Topo16Cache();
        State(long seed, long epoch, double phase) {
            this.seed = seed;
            this.epoch = epoch;
            this.phase = phase;
        }
    }

    private static volatile State STATE;

    /** 粗格气候状态：地表高程、归一降水 [0,1]、双季年降水 (mm/yr) 与背风焚风暖异常 (°C)。 */
    static final class Cell {
        final double h, p, pSumMm, pWinMm, foehnDt;
        Cell(double h, double p, double pSumMm, double pWinMm, double foehnDt) {
            this.h = h;
            this.p = p;
            this.pSumMm = pSumMm;
            this.pWinMm = pWinMm;
            this.foehnDt = foehnDt;
        }
    }

    private MacroClimate() {}

    public static void bindSeed(long seed) {
        double ph = hash01(seed, 0x0073L, 0x1A7L) * LAT_PERIOD;   // 0080z 纬度相位（决策0073）
        STATE = new State(seed, com.wegener.util.SeedEpoch.nextClimate(), ph);
    }

    /** 释放静态气候缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
        com.wegener.util.SeedEpoch.nextClimate();
    }

    /** {@link #clearState()} 兼容别名。 */
    public static void clearCache() {
        clearState();
    }

    private static State requireState() {
        State s = STATE;
        if (s == null) {
            throw new IllegalStateException("MacroClimate 种子未绑定"); // P5
        }
        return s;
    }

    public static long seed() {   // 0065：公开（BiomeSource 列记忆的种子失效判据）
        return requireState().seed;
    }

    public static long epoch() {
        return requireState().epoch;
    }

    /** 当前是否已绑定气候种子。 */
    public static boolean isBound() {
        return STATE != null;
    }

    private static double wrapLat(double v) {
        double t = v % LAT_PERIOD;
        return t < 0.0 ? t + LAT_PERIOD : t;
    }

    /**
     * 连续纬度 0=赤道 1=极地（三角波，周期 16000）：取消整数截断阶梯，实现全实数域连续对称。
     */
    public static double latitude01(double z) {
        double t = wrapLat(z + latPhase());
        return Math.abs(t - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
    }

    /** 0124 按种子直接算的连续纬度（与 {@link #latitude01(double)} 绑定后同值）——地形层用，不依赖 bindSeed 的先后。 */
    public static double latitude01(long seed, double z) {
        double ph = hash01(seed, 0x0073L, 0x1A7L) * LAT_PERIOD;
        double t = wrapLat(z + ph);
        return Math.abs(t - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
    }

    /** 纬度相位 φ（格）。 */
    public static double latPhase() {
        State s = STATE;
        return s != null ? s.phase : 0.0;
    }

    /** 给定世界 z 处朝向极地的方向权重（赤道与极点 ±200 格内平滑归零，消除跨赤道/极点坡向符号阶跃）。 */
    public static double poleSignZ(double z) {
        double tz = wrapLat(z + latPhase());
        double u = (tz - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
        double au = Math.abs(u);
        double eqFade = smooth01(au / 0.025);
        double polFade = 1.0 - smooth01((au - 0.975) / 0.025);
        return (u >= 0.0 ? 1.0 : -1.0) * eqFade * polFade;
    }

    /**
     * 判定坐标 {@code z} 是否位于北半球（Minecraft -Z 朝北，{@code u <= 0} 为北半球，{@code u > 0} 为南半球）。
     */
    public static boolean isNorthernHemisphere(double z) {
        double tz = wrapLat(z + latPhase());
        return tz <= LAT_PERIOD * 0.5;
    }

    /**
     * 季节反相半球连续权重 ∈ [-1, +1]：北半球为 +1、南半球为 -1，在赤道 ±320 格（|u| < 0.04）内 $C^1$ 平滑过零。
     * 驱动四季温度与双季降水跨赤道自然反转且零断崖。
     */
    public static double hemisphereBlend(double z) {
        double tz = wrapLat(z + latPhase());
        double u = (tz - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
        double eqFade = smooth01(Math.abs(u) / 0.04);
        return (u <= 0.0 ? 1.0 : -1.0) * eqFade;
    }

    /** 离 z=0 最近的赤道 z（门禁/探针按纬度反推窗口用，D5）。 */
    public static double equatorZ() {
        double z = wrapLat(LAT_PERIOD * 0.5 - latPhase());
        return z > LAT_PERIOD * 0.5 ? z - LAT_PERIOD : z;
    }

    /** 主导风向的上风单位向量（纯纬向：信风从东、西风从西、极风从东；探针/门禁用）。 */
    public static double upwindXPublic(double lat01) {
        return upwindX(lat01);
    }

    /** 将平面等面积纬度 lat01∈[0,1] 映射为极点导数有界、C1 光滑的等效地理纬度 0..1（对应 0°..90°）。 */
    public static double geoLat01(double lat01) {
        double l = lat01 < 0 ? 0 : Math.min(1.0, lat01);
        if (l <= LAT_CAP_L0) {
            return LAT_SPHERE_WEIGHT * (Math.asin(l) / (Math.PI * 0.5)) + (1.0 - LAT_SPHERE_WEIGHT) * l;
        }
        double t = (l - LAT_CAP_L0) / LAT_CAP_H;
        return Math.max(0.0, Math.min(1.0, LAT_CAP_G0 + t * (LAT_CAP_A + t * (LAT_CAP_B + t * LAT_CAP_C))));
    }

    /** 给定世界 z 处的等效地理纬度（0°..90°，供门禁按物理纬度检验）。 */
    public static double geoLatitudeDeg(double z) {
        return 90.0 * geoLat01(latitude01(z));
    }

    static double upwindX(double lat01) {
        double g = geoLat01(lat01);
        double[] out = new double[2];
        windUpwindGInto(g, 1.0, out);
        return Math.signum(out[0] == 0.0 ? 1.0 : out[0]);
    }

    /** 三圈环流随季节摆动的纬向海平面气压极向梯度 ∂p/∂g（hPa/rad 标度，负值=向极降压、正值=向极升压）。 */
    private static double zonalSlpGradPoleward(double g, int season) {
        double shiftAmp = 0.075 - 0.036 * smooth01((g - 0.45) / 0.35);
        double gShift = season * shiftAmp * Math.sin(Math.PI * g);
        double ge = clamp01(g - gShift);
        // 赤道低槽(0.00)、副热带高压脊(0.34)、高纬副极地低槽(0.84，强波浪区由 2D 气压场主导)、极地高压(1.00)
        double dSub = -2.0 * ((ge - 0.34) / (0.16 * 0.16)) * 11.5 * Math.exp(-Math.pow((ge - 0.34) / 0.16, 2));
        double dPolLow = 2.0 * ((ge - 0.84) / (0.18 * 0.18)) * 6.5 * Math.exp(-Math.pow((ge - 0.84) / 0.18, 2));
        double dPolar = -2.0 * ((ge - 1.00) / (0.14 * 0.14)) * 3.5 * Math.exp(-Math.pow((ge - 1.00) / 0.14, 2));
        double dEq = 2.0 * (ge / (0.15 * 0.15)) * 4.5 * Math.exp(-Math.pow(ge / 0.15, 2));
        return dSub + dPolLow + dPolar + dEq;
    }

    /**
     * 地转–Ekman 解析盛行风上风单位向量 {ux, uz}：严格南北半球镜像对称，赤道与极点 C1 连续。
     */
    private static void windUpwindGInto(double g, double poleSign, double[] out2) {
        double pGradPole = zonalSlpGradPoleward(g, 0) + 14.0 * Math.exp(-Math.pow(g / 0.09, 2));
        double f = Math.sin(0.5 * Math.PI * g);
        double fReg = 0.32 * Math.exp(-Math.pow(g / 0.12, 2));
        double fEff = Math.sqrt(f * f + fReg * fReg);
        double gam = 0.22 * smooth01(g / 0.12) * (1.0 - smooth01((g - 0.86) / 0.14));
        double denom = fEff * fEff + gam * gam;
        double u = (-fEff * pGradPole) / Math.max(1e-6, denom);
        double vp = (-gam * pGradPole) / Math.max(1e-6, denom);
        double spd = Math.sqrt(u * u + vp * vp);
        if (spd < 1e-9) {
            out2[0] = 1.0; out2[1] = 0.0;
        } else {
            out2[0] = -u / spd;
            out2[1] = (-vp / spd) * poleSign;
        }
    }

    /** 兼容纬度参数接口（默认北向极号 +1.0）。 */
    static double[] windUpwind(double lat01) {
        double[] out = new double[2];
        windUpwindGInto(geoLat01(lat01), 1.0, out);
        return out;
    }

    /** 给定世界 z 处的半球镜像上风单位向量 {ux, uz}（供沙丘、冻原风积雪与地质信息查询复用）。 */
    public static double[] windUpwindPublic(double z) {
        double[] out = new double[2];
        windUpwindGInto(geoLat01(latitude01(z)), poleSignZ(z), out);
        return out;
    }

    /** 双季气压风场（含海陆热力季风）的上风单位向量 {ux, uz}。 */
    public static double[] seasonalWindUpwind(double x, double z, boolean summer) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        coastInto(x, z, m.co);
        return summer ? new double[]{m.co[4], m.co[5]} : new double[]{m.co[6], m.co[7]};
    }

    /** 季节动力学垂直上升降水速率（三圈环流、Rodwell–Hoskins 非对称副高、Rossby 弯曲风暴轴与大陆季风）。 */
    private static double dynSynopticRate(double g, int season, double monsoonConv) {
        return dynSynopticRate(g, g, season, monsoonConv, 0.0, 0.0);
    }

    private static double dynSynopticRate(double g, double gBaro, int season, double monsoonConv,
                                          double subHighAsym, double cont) {
        double gItcz = season > 0
            ? (0.085 + 0.080 * smooth01((cont - 0.15) / 0.65))
            : (season < 0 ? -0.085 : 0.0);
        double subBeltEnv = 1.0 - smooth01((g - 0.36) / 0.10);
        double subAsymEff = subHighAsym * subBeltEnv;
        double gSub = 0.29 + season * 0.060 + 0.020 * subAsymEff;
        double gStorm = 0.54 + season * 0.035;
        double gStormEff = 0.65 * g + 0.35 * gBaro;
        double itczAscent = Math.exp(-Math.pow((g - gItcz) / 0.14, 2));
        double subAmp = Math.max(0.22, Math.min(1.55, 1.0 + 0.52 * subAsymEff - 0.35 * monsoonConv));
        double subDry = Math.exp(-Math.pow((g - gSub) / 0.095, 2)) * subAmp;
        double stormAscent = Math.exp(-Math.pow((gStormEff - gStorm) / 0.21, 2));
        double polarDry = smooth01((gBaro - 0.68) / 0.24);
        double eddyConvBoost = 1.0 + 0.52 * smooth01((gStormEff - 0.33) / 0.22) * (1.0 - 0.65 * polarDry);
        double rate = (0.022 + 0.044 * itczAscent + 0.045 * stormAscent - 0.017 * subDry) * eddyConvBoost
            * (1.0 - 0.36 * polarDry);
        if (season > 0) {
            rate += 0.036 * monsoonConv;
        } else if (season < 0) {
            rate *= (1.0 - 0.45 * monsoonConv);
        }
        return Math.max(0.004, Math.min(0.115, rate));
    }

    /** 纯纬度基准降水（0..1；供 MacroTerrain 无循环查询使用，源自 EBM 纬向温湿 Clausius–Clapeyron 基准）。 */
    public static double latitudePrecip(double lat01) {
        return latitudePrecipG(geoLat01(lat01));
    }

    private static double latitudePrecipG(double g) {
        double qSat = satSpecificHumidity(ebmZonalTemp(g), 63.0);
        double rate = dynSynopticRate(g, 0, 0.0);
        double pMm = CC_MM_SCALE * rate * (0.85 * qSat) * (1.0 + 0.35 * smooth01((g - 0.45) / 0.25));
        return clamp01(pMm / (pMm + CC_P_HALF_MM));
    }

    /** Clausius–Clapeyron 饱和比湿（g/kg；Magnus 饱和水汽压与海拔气压指数衰减）。 */
    public static double satSpecificHumidity(double tempC, double hBlocks) {
        double t = Math.max(-60.0, Math.min(55.0, tempC));
        double es = 6.112 * Math.exp(17.67 * t / (t + 243.5));
        double zMeters = 22.0 * Math.max(0.0, hBlocks - 63.0);
        double pAtm = 1013.25 * Math.exp(-zMeters / 8400.0);
        return 622.0 * es / Math.max(10.0, pAtm - 0.378 * es);
    }

    private static double lapseRateForBaseTemp(double tBase) {
        return LAPSE_PER_BLOCK * (0.86 + 0.22 * smooth01((18.0 - tBase) / 26.0));
    }

    private static double plateauHeatAt(double x, double z, double h) {
        if (h <= 100.0) return 0.0;
        double sm0 = smoothedHeight(x, z);
        if (sm0 <= 125.0) return 0.0;
        return PLATEAU_HEAT_MAX * smooth01((h - 100.0) / 40.0) * smooth01((sm0 - 125.0) / 135.0);
    }

    private static double seasonalAmplitudeFrom(double g, double cont) {
        double c = clamp01(cont);
        double omegaC = OMEGA_C_LAND + (OMEGA_C_OCEAN - OMEGA_C_LAND) * Math.pow(1.0 - c, 1.8);
        return ebmQabs1(g) / Math.sqrt(B_EFF_SEASON * B_EFF_SEASON + omegaC * omegaC);
    }

    /** 地表年均温度（°C；P3 单一真相，含 EBM 纬向平衡温、湿干递减率、洋流平流、高原质量增温与背风焚风）。 */
    public static double temperature(double x, double z) {
        return temperatureAtHeight(x, z, MacroTerrain.height(x, z));
    }

    private static double seaLevelBaseTemp(double g, double coastDt, double rossbyShift) {
        double gRaw = g - rossbyShift;
        double gEff = clamp01(gRaw);
        double coldPolarEx = gRaw > 1.0 ? Math.max(-4.0, -24.0 * (gRaw - 1.0)) : 0.0;
        return ebmZonalTemp(gEff) + coldPolarEx + coastDt;
    }

    /** 以已知地表高程计算年均温度（°C；全图 P3 单一温度真相）。 */
    public static double temperatureAtHeight(double x, double z, double h) {
        State st = requireState();
        long seed = st.seed;
        double g = geoLat01(latitude01(z));
        HMemo m = hMemo(st.epoch);
        coastInto(x, z, m.co);
        double tSea = seaLevelBaseTemp(g, m.co[0], m.co[8]);
        double lapse = lapseRateForBaseTemp(tSea);
        double platHeat = h > 100.0 ? plateauHeatAt(x, z, h) : 0.0;
        double foehn = 0.0;
        if (h > 63.0) {
            foehn = cellFullBilinear(st, m, x, z, 4);
        }
        double noise = TEMP_NOISE_AMP * valueNoise(seed ^ 0xC11A7L, x, z, TEMP_NOISE_WL);
        return tSea - lapse * Math.max(0.0, h - 63.0) + platHeat + foehn + noise;
    }

    /** 0.5.0 兼容接口：高原群体增温效应（已并入 {@link #temperatureAtHeight} P3 单一真相，此处返回实际高原显热增量）。 */
    public static double plateauWarmAt(double x, double z) {
        return plateauHeatAt(x, z, Math.max(63.0, smoothedHeight(x, z)));
    }

    /**
     * 河流、湖泊与溪流结冰判定统一温度（P3 唯一真源：同时驱动 MacroClimate 群系、BiomeMixin 结冰与 BiomeLocator）。
     * Wave 4E (Branch 6): 在 0°C 过渡带 [-3.5, +2.5] 耦合大湖水深热惯性（浅岸先结岸冰、深心耐冻）、
     * 退缩咸水湖拉乌尔冰点下降与多尺度风浪碎冰缘扰动，彻底消除纯平大湖上的直尺结冰线。
     */
    public static double riverTemperatureAtHeight(double x, double z, double h) {
        double t = temperatureAtHeight(x, z, h);
        if (t >= -3.5 && t <= 2.5 && com.wegener.hydro.MacroHydro.isBound()) {
            State st = STATE;
            long s = st != null ? st.seed : 0L;
            double[] lk = new double[4];
            if (com.wegener.hydro.MacroHydro.lakeFreezeInfo(x, z, lk)) {
                double depth = Math.max(0.0, lk[0] - lk[1]);
                double depthShift = -1.05 + 2.40 * smooth01((depth - 2.0) / 10.0);
                double saltShift = lk[2] > 0.5 ? 1.0 : 0.0;
                double floe = 0.58 * valueNoise(s ^ 0x1CE01L, x, z, 96.0)
                    + 0.34 * valueNoise(s ^ 0x1CE02L, x, z, 32.0)
                    + 0.18 * valueNoise(s ^ 0x1CE03L, x, z, 12.0);
                t += depthShift + saltShift + floe;
            } else {
                double floe = 0.35 * valueNoise(s ^ 0x1CE01L, x, z, 84.0)
                    + 0.22 * valueNoise(s ^ 0x1CE02L, x, z, 28.0);
                t += floe;
            }
        }
        return t;
    }

    /** 0.5.0 与 WaterFill 逐格完全一致的水面淹没判定：体素水顶 (ceil(wl)-1) 须 ≥ 体素地顶 (ceil(hKnown)-1)。 */
    public static boolean isVoxelSubmerged(double hKnown, double wl) {
        return Double.isFinite(wl) && (int) Math.ceil(wl) - 1 >= (int) Math.ceil(hKnown);
    }

    /** 0.5.0 与 WaterFill 体素水顶对齐的水面采样高程（体素中心 wt + 0.5 = ceil(wl) - 0.5）。 */
    public static double voxelWaterCenterY(double wl) {
        return ((int) Math.ceil(wl) - 1) + 0.5;
    }

    /** 热力大陆度 [0,1]（0=远洋/海岛，1=深居广袤大陆腹地，双线性连续）。 */
    public static double continentality(double x, double z) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        coastInto(x, z, m.co);
        return m.co[3];
    }

    /** 辐射 EBM 解析季节半幅 °C（最暖月−年均 = 年均−最冷月；耦合 Rossby 热力纬移与海陆热容）。 */
    public static double seasonalAmplitude(double x, double z) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        coastInto(x, z, m.co);
        double gEff = clamp01(geoLat01(latitude01(z)) - 0.85 * m.co[8]);
        return seasonalAmplitudeFrom(gEff, m.co[3]);
    }

    /** 指定高程最暖月均温（°C）。 */
    public static double summerTemp(double x, double z, double h) {
        return temperatureAtHeight(x, z, h) + seasonalAmplitude(x, z);
    }

    /** 指定高程最冷月均温（°C）。 */
    public static double winterTemp(double x, double z, double h) {
        return temperatureAtHeight(x, z, h) - seasonalAmplitude(x, z);
    }

    /** 解析年正积温 PDD（K·day/yr；含 σ_d = 3 °C 日际天气扰动）。 */
    public static double annualPdd(double tMean, double amp) {
        double aEff = Math.sqrt(amp * amp + PDD_SIGMA_EFF * PDD_SIGMA_EFF);
        if (tMean + aEff <= 0.0) return 0.0;
        if (tMean - aEff >= 0.0) return 365.0 * tMean;
        double th0 = Math.acos(Math.max(-1.0, Math.min(1.0, -tMean / aEff)));
        return (365.0 / Math.PI) * (tMean * th0 + aEff * Math.sin(th0));
    }

    /** 双季解析年固态降雪累积量（mm w.e./yr）。 */
    public static double annualSnowfallMm(double tMean, double amp, double pSumMm, double pWinMm, double tSnowThresh) {
        double pMean = 0.5 * (pSumMm + pWinMm);
        double dP = 0.5 * (pSumMm - pWinMm);
        double aEff = Math.sqrt(amp * amp + PDD_SIGMA_EFF * PDD_SIGMA_EFF);
        double u = Math.max(-1.0, Math.min(1.0, (tSnowThresh - tMean) / aEff));
        double thS = Math.acos(u);
        return Math.max(0.0, pMean * (1.0 - thS / Math.PI) - (dP / Math.PI) * Math.sin(thS));
    }

    /** 现代冰川 PDD 年净物质平衡（mm w.e./yr = 降雪累积 − DDF·PDD）。 */
    public static double glacierMassBalanceMm(double tMean, double amp, double pSumMm, double pWinMm) {
        double acc = annualSnowfallMm(tMean, amp, pSumMm, pWinMm, 0.5);
        double melt = PDD_DDF_SNOW * annualPdd(tMean, amp);
        return acc - melt;
    }

    /** 指定地点高程的现代 PDD 冰川净物质平衡（mm w.e./yr）。 */
    public static double glacierMassBalance(double x, double z, double h) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double t = temperatureAtHeight(x, z, h);
        double amp = seasonalAmplitude(x, z);
        return glacierMassBalanceMm(t, amp, m.cell5[2], m.cell5[3]);
    }

    /** 末次盛冰期（LGM）极地放大热力–水汽耦合 PDD 冰川净物质平衡（mm w.e./yr），统一驱动峡湾/冰斗/山麓湖。 */
    public static double lgmGlacierMassBalance(double x, double z, double h) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double g = geoLat01(latitude01(z));
        double sinPhi = Math.sin(0.5 * Math.PI * g);
        double dtLgm = -(3.0 + 5.5 * sinPhi * sinPhi);
        double pScale = Math.exp(0.065 * dtLgm);
        double tLgm = temperatureAtHeight(x, z, h) + dtLgm;
        double ampLgm = seasonalAmplitude(x, z) * 1.08;
        return glacierMassBalanceMm(tLgm, ampLgm, m.cell5[2] * pScale, m.cell5[3] * pScale);
    }

    /** 统一 P3 积雪与雪线判据（地面多年雪盖与高山雪坡共用：平衡线近邻 B > −220 mm/yr 且年降雪 ≥ 65 mm）。 */
    public static boolean isAboveSnowLine(double x, double z, double h) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double t = temperatureAtHeight(x, z, h);
        double amp = seasonalAmplitude(x, z);
        double acc = annualSnowfallMm(t, amp, m.cell5[2], m.cell5[3], 0.5);
        if (acc < 65.0) return false;
        double bal = acc - PDD_DDF_SNOW * annualPdd(t, amp);
        return bal > -220.0;
    }

    /** 是否属于可与寒带积雪林带（{@code SNOWY_TAIGA}）发生 1×1 边界雪缘羽化的针叶林/温凉草地群系。 */
    public static boolean isBorealSnowDriftCompatible(ClimateZone z) {
        if (z == null) return false;
        return switch (z) {
            case TAIGA, OLD_GROWTH_PINE_TAIGA, OLD_GROWTH_SPRUCE_TAIGA,
                 PLAINS, FOREST, BIRCH_FOREST, OLD_GROWTH_BIRCH_FOREST,
                 MEADOW, BOREAL_BOG,
                 WINDSWEPT_HILLS, WINDSWEPT_FOREST, WINDSWEPT_GRAVELLY_HILLS -> true;
            default -> false;
        };
    }

    /**
     * 雪线以下 1×1 持久地表积雪羽化判据（供 {@code BiomeMixin.shouldSnow} 与 {@code WegenerDhWorldGenerator} 单一真相共享）：
     * <ul>
     *   <li>严格区分天空降雪湿球门槛 {@link ClimateZone#snowfallTemp}（+0.5..+2.5 °C）与地表持久积雪线，避免将中温带绿色泰加林/酸沼/桦林误铺为雪原；</li>
     *   <li>沿 {@code SNOWY_TAIGA ↔ TAIGA}（大陆年均温 {@code -3.90 ± 0.55 °C} / 亚北极最暖月 {@code 10.0 ± 0.55 °C}）与 {@code SNOWY_BEACH ↔ BEACH}（{@code -2.0 ± 0.55 °C}）双向 1×1 羽化。</li>
     * </ul>
     */
    public static boolean hasFeatheredSeasonalGroundSnow(int x, int z, ClimateZone colZone,
                                                         double tLoc, double pLoc, double ampLoc) {
        if (colZone == null || colZone.isTundra()) return false;
        double tWin = tLoc - ampLoc;
        if (tWin > -4.0 || pLoc < 0.14) return false;
        double drift = com.wegener.terrain.Relief.fbmPublic(requireState().seed ^ 0x5A0E7L, x, z, 14.0, 2, 0.5);
        if (colZone == ClimateZone.SNOWY_BEACH || colZone == ClimateZone.BEACH) {
            return (tLoc + 0.55 * drift) < -2.0;
        }
        if (colZone == ClimateZone.SNOWY_TAIGA || isBorealSnowDriftCompatible(colZone)) {
            double tSum = tLoc + ampLoc;
            double tOff = 0.55 * drift;
            double pOff = 0.03 * drift;
            if ((tLoc + tOff) < -3.90 && tWin <= -17.5 && (pLoc + pOff) >= 0.24) {
                return true;
            }
            return (tSum + tOff) < 10.0 && (pLoc + pOff) >= 0.36 && (tSum >= 7.8 || tWin <= -8.5);
        }
        if (colZone.isColdSnowZone()
                || colZone == ClimateZone.FROZEN_RIVER
                || colZone == ClimateZone.FROZEN_OCEAN
                || colZone == ClimateZone.DEEP_FROZEN_OCEAN) {
            return tLoc <= ClimateZone.snowfallTemp(pLoc) + 0.45 * drift;
        }
        return false;
    }

    /** 质量守恒的高山/季节融雪径流加成（0..0.35；严格受限于实际积雪与 PDD 融水总量，极地无融雪区趋零）。 */
    public static double snowmeltRunoffBonus(double x, double z, double h) {
        if (h <= 72.0) return 0.0;
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double t = temperatureAtHeight(x, z, h);
        double amp = seasonalAmplitude(x, z);
        double acc = annualSnowfallMm(t, amp, m.cell5[2], m.cell5[3], 0.5);
        double meltPot = PDD_DDF_SNOW * annualPdd(t, amp);
        double tSum = t + amp;
        double ablation = (h > 140.0 ? 0.65 * Math.max(0.0, acc - meltPot) * smooth01((tSum + 6.0) / 8.0) : 0.0);
        double meltMm = Math.min(acc, meltPot + ablation);
        if (meltMm <= 5.0) return 0.0;
        return 0.35 * (meltMm / (meltMm + CC_P_HALF_MM)) * smooth01((h - 72.0) / 70.0);
    }

    /** 基于 EBM 吸收辐射与 PDD 的物理潜在蒸散发 PET（mm/yr）。 */
    public static double potentialEvapMm(double tMean, double amp, double g) {
        double radTerm = 0.012 * ebmSabs(g) * (35.0 + 365.0 * smooth01((tMean + amp + 4.0) / 34.0));
        double pddTerm = 0.15 * annualPdd(tMean, amp);
        return Math.max(60.0, 1.05 * (0.55 * radTerm + 0.45 * pddTerm));
    }

    /** 冻结季雪被/休眠修正的生长季活跃比例（无霜区返回 1.0，全冻期保留 0.15 升华下限）。 */
    private static double thawedSeasonFraction(double tMean, double amp) {
        double a = Math.max(0.0, amp);
        if (tMean - a >= 0.0) return 1.0;
        if (tMean + a <= 0.0) return 0.15;
        double cosTheta = Math.max(-1.0, Math.min(1.0, -tMean / a));
        return Math.max(0.15, Math.acos(cosTheta) / Math.PI);
    }

    /** 水文有效潜在蒸散发 PET_hydro（mm/yr）：冻结季雪被/休眠关闭辐射项，无霜区与 potentialEvapMm 完全一致。 */
    public static double hydroPotentialEvapMm(double tMean, double amp, double g) {
        double fThaw = thawedSeasonFraction(tMean, amp);
        double radTerm = 0.012 * ebmSabs(g) * (35.0 + 365.0 * smooth01((tMean + amp + 4.0) / 34.0));
        double pddTerm = 0.15 * annualPdd(tMean, amp);
        return Math.max(40.0, 1.05 * (0.55 * fThaw * radTerm + 0.45 * pddTerm));
    }

    /** 流域地貌/热力 Fu 参数 ω ∈ [1.65, 2.60]（温润深土低地 2.60，平地泰加林 ~2.20，陡峻高山薄土 ~1.86，严格保持 Q/P ∈ [0, 1]）。 */
    public static double fuBudykoOmega(double tMean, double h) {
        double coldW = 0.42 * smooth01((4.0 - tMean) / 14.0);
        double mtnW = 0.78 * smooth01((h - 105.0) / 65.0);
        return FU_OMEGA - 0.95 * Math.max(coldW, mtnW);
    }

    /** Fu–Budyko 流域蒸散发形态参数（与 ClimateZone 唯一同源）。 */
    public static final double FU_OMEGA = 2.6;
    /** 物理年径流深度（mm/yr）与 MacroHydro 无量纲单位 Q（每 256m×256m）换算基准：温带湿润基准 R≈330 mm/yr => q_512≈2.20。 */
    public static final double HYDRO_MM_UNIT = 600.0;
    /** 统一开阔水面蒸发系数 E_open = PAN_EVAP_K * PET（消除 0.40 vs 2.0 断裂）。 */
    public static final double PAN_EVAP_K = 1.10;

    /** Fu–Budyko 物理产流比 Q_ann / P ∈ [0, 1]（严格 Q/P <= 1，无人工上下限截断）。 */
    public static double fuBudykoRunoffRatio(double pMm, double petMm) {
        return fuBudykoRunoffRatio(pMm, petMm, FU_OMEGA);
    }

    /** 带流域地貌/热力形态参数 ω 的 Fu–Budyko 物理产流比 Q_ann / P ∈ [0, 1]。 */
    public static double fuBudykoRunoffRatio(double pMm, double petMm, double omega) {
        if (pMm <= 1e-6) return 0.0;
        double phi = Math.max(0.0, petMm) / pMm;
        if (phi > 1e4) return 0.0;
        double w = Math.max(1.05, omega);
        double c;
        if (phi <= 1.0) {
            c = Math.pow(1.0 + Math.pow(phi, w), 1.0 / w) - phi;
        } else {
            double invW = Math.pow(phi, -w);
            c = phi * Math.expm1(Math.log1p(invW) / w);
        }
        return Math.max(0.0, Math.min(1.0, c));
    }

    /** 零分配同步求解物理水量平衡 {P_mm, PET_mm, R_mm, T_mean, amp}（R_mm = P_mm * fuBudykoRunoffRatio <= P_mm）。 */
    public static void waterBalanceMmInto(double x, double z, double h, double[] out5) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double g = geoLat01(latitude01(z));
        double t = temperatureAtHeight(x, z, h);
        double amp = seasonalAmplitude(x, z);
        double pAnnMm = 0.5 * (m.cell5[2] + m.cell5[3]);
        double petMm = hydroPotentialEvapMm(t, amp, g);
        double runoffMm = pAnnMm * fuBudykoRunoffRatio(pAnnMm, petMm, fuBudykoOmega(t, h));
        out5[0] = pAnnMm;
        out5[1] = petMm;
        out5[2] = runoffMm;
        out5[3] = t;
        out5[4] = amp;
    }

    /** 局部 Fu–Budyko 干燥度指数 Φ = PET / P（>1 干旱受水分限制，<1 湿润受能量限制）。 */
    public static double fuBudykoAridity(double x, double z, double h) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double g = geoLat01(latitude01(z));
        double t = temperatureAtHeight(x, z, h);
        double amp = seasonalAmplitude(x, z);
        double pet = potentialEvapMm(t, amp, g);
        double pAnn = 0.5 * (m.cell5[2] + m.cell5[3]);
        return pet / Math.max(15.0, pAnn);
    }

    /** 夏季降水占比 f_sum = P_s / (P_s + P_w)。 */
    public static double summerPrecipFraction(double x, double z) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        return m.cell5[2] / Math.max(1.0, m.cell5[2] + m.cell5[3]);
    }

    /** 区分高纬极地苔原/海冰生境（允许北极熊）与中低纬高山苔原（禁止热带/温带高山刷北极熊）。 */
    public static boolean isPolarTundra(double x, double z, double y) {
        if (y > 155.0) return false;
        return geoLatitudeDeg(z) >= 58.0 || temperatureAtHeight(x, z, 63.0) <= 0.5;
    }

    /**
     * 独立 2D 粗格（512 格）无散洋流 SST 平流、海陆热力季风与热力大陆度：{ΔT °C, 海洋上升流湿抑乘子, 季风向岸指数}。
     */
    public static double[] coast(double x, double z) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        coastInto(x, z, m.co);
        return new double[] {m.co[0], m.co[1], m.co[2]};
    }

    /** 双线性插值的严格无散 2D Stommel 洋流速度向量 {u, v}（单位：512 格/步）。 */
    public static double[] oceanCurrentVector(double x, double z) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double fx = x / COAST_CELL - 0.5, fz = z / COAST_CELL - 0.5;
        int ox = (int) Math.floor(fx), oz = (int) Math.floor(fz);
        double tx = fx - ox, tz = fz - oz;
        double[] a = oceanVelocityCached(st, m, ox, oz);
        double[] b = oceanVelocityCached(st, m, ox + 1, oz);
        double[] c = oceanVelocityCached(st, m, ox, oz + 1);
        double[] d = oceanVelocityCached(st, m, ox + 1, oz + 1);
        double u0 = a[0] + (b[0] - a[0]) * tx, u1 = c[0] + (d[0] - c[0]) * tx;
        double v0 = a[1] + (b[1] - a[1]) * tx, v1 = c[1] + (d[1] - c[1]) * tx;
        return new double[] {u0 + (u1 - u0) * tz, v0 + (v1 - v0) * tz};
    }

    private static void coastInto(double x, double z, double[] r14) {
        State st = requireState();
        coastInto(st, hMemo(st.epoch), x, z, r14);
    }

    private static void coastInto(State st, HMemo m, double x, double z, double[] r14) {
        double fx = x / COAST_CELL - 0.5, fz = z / COAST_CELL - 0.5;
        int ox = (int) Math.floor(fx), oz = (int) Math.floor(fz);
        double tx = fx - ox, tz = fz - oz;
        double[] a = coastCell(st, m, ox, oz);
        if (tx == 0.0 && tz == 0.0) {
            System.arraycopy(a, 0, r14, 0, 14);
            return;
        }
        if (tz == 0.0) {
            double[] b = coastCell(st, m, ox + 1, oz);
            for (int k = 0; k < 14; k++) r14[k] = a[k] + (b[k] - a[k]) * tx;
            return;
        }
        if (tx == 0.0) {
            double[] c = coastCell(st, m, ox, oz + 1);
            for (int k = 0; k < 14; k++) r14[k] = a[k] + (c[k] - a[k]) * tz;
            return;
        }
        double[] b = coastCell(st, m, ox + 1, oz), c = coastCell(st, m, ox, oz + 1), d = coastCell(st, m, ox + 1, oz + 1);
        for (int k = 0; k < 14; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r14[k] = h0 + (h1 - h0) * tz;
        }
        // 双线性后重归一双季风场及双季 700 hPa 水汽平流上风向量
        double sLen = Math.sqrt(r14[4] * r14[4] + r14[5] * r14[5]);
        if (sLen > 1e-6) { r14[4] /= sLen; r14[5] /= sLen; }
        double wLen = Math.sqrt(r14[6] * r14[6] + r14[7] * r14[7]);
        if (wLen > 1e-6) { r14[6] /= wLen; r14[7] /= wLen; }
        double s7Len = Math.sqrt(r14[10] * r14[10] + r14[11] * r14[11]);
        if (s7Len > 1e-6) { r14[10] /= s7Len; r14[11] /= s7Len; }
        double w7Len = Math.sqrt(r14[12] * r14[12] + r14[13] * r14[13]);
        if (w7Len > 1e-6) { r14[12] /= w7Len; r14[13] /= w7Len; }
    }

    private static double landFrac512(State st, HMemo m, int ox, int oz) {
        long kk = ((long) ox << 32) ^ (oz & 0xFFFFFFFFL);
        int slot = ((ox & 63) << 6) | (oz & 63);
        if (m.l5kv[slot] && m.l5k[slot] == kk) return m.l5v[slot];
        long k = key(ox, oz);
        Double cached = st.landFrac512.get(k);
        double lf;
        if (cached != null) {
            lf = cached;
        } else {
            int cx = ox * 2, cz = oz * 2;
            double h00 = cellHeight(st, m, cx, cz);
            double h10 = cellHeight(st, m, cx + 1, cz);
            double h01 = cellHeight(st, m, cx, cz + 1);
            double h11 = cellHeight(st, m, cx + 1, cz + 1);
            lf = 0.25 * (sstep(60.0, 66.0, h00) + sstep(60.0, 66.0, h10)
                + sstep(60.0, 66.0, h01) + sstep(60.0, 66.0, h11));
            if (st.landFrac512.size() > CACHE_MAX) st.landFrac512.clear();
            Double prev = st.landFrac512.putIfAbsent(k, lf);
            if (prev != null) lf = prev;
        }
        m.l5k[slot] = kk;
        m.l5v[slot] = lf;
        m.l5kv[slot] = true;
        return lf;
    }

    private static int landElev1024Slot(State st, HMemo m, int ix, int iz) {
        long kk = ((long) ix << 32) ^ (iz & 0xFFFFFFFFL);
        int slot = ((ix & 63) << 6) | (iz & 63);
        if (m.l10kv[slot] && m.l10k[slot] == kk) return slot;
        long k = key(ix, iz);
        double[] le = st.landElev1024.get(k);
        if (le == null) {
            double h = MacroTerrain.heightMacro(ix * 1024.0 + 512.0, iz * 1024.0 + 512.0);
            double lf = sstep(60.0, 66.0, h);
            double ef = Math.max(0.0, h - 63.0);
            double df = Math.max(0.0, 63.0 - h);
            double[] created = {lf, ef, df};
            if (st.landElev1024.size() > CACHE_MAX) st.landElev1024.clear();
            double[] prev = st.landElev1024.putIfAbsent(k, created);
            le = prev != null ? prev : created;
        }
        m.l10k[slot] = kk;
        m.l10v[slot] = le[0];
        m.e10v[slot] = le[1];
        m.d10v[slot] = le[2];
        m.l10kv[slot] = true;
        return slot;
    }

    private static int landElevSmooth1024Slot(State st, HMemo m, int ix, int iz) {
        long kk = ((long) ix << 32) ^ (iz & 0xFFFFFFFFL);
        int slot = ((ix & 63) << 6) | (iz & 63);
        if (m.ls10kv[slot] && m.ls10k[slot] == kk) return slot;
        long k = key(ix, iz);
        double[] cached = st.landElevSmooth1024.get(k);
        double outL, outE, outD;
        if (cached != null) {
            outL = cached[0];
            outE = cached[1];
            outD = cached[2];
        } else {
            double sumL = 0.0, sumE = 0.0, sumD = 0.0;
            for (int i = 0; i < GAUSS1024_N; i++) {
                int s = landElev1024Slot(st, m, ix + GAUSS1024_DX[i], iz + GAUSS1024_DZ[i]);
                double w = GAUSS1024_W[i];
                sumL += w * m.l10v[s];
                sumE += w * m.e10v[s];
                sumD += w * m.d10v[s];
            }
            if (GAUSS1024_SUMW > 0.0) {
                outL = sumL / GAUSS1024_SUMW;
                outE = sumE / GAUSS1024_SUMW;
                outD = sumD / GAUSS1024_SUMW;
            } else {
                int s0 = landElev1024Slot(st, m, ix, iz);
                outL = m.l10v[s0];
                outE = m.e10v[s0];
                outD = m.d10v[s0];
            }
            double[] created = {outL, outE, outD};
            if (st.landElevSmooth1024.size() > CACHE_MAX) st.landElevSmooth1024.clear();
            double[] prev = st.landElevSmooth1024.putIfAbsent(k, created);
            if (prev != null) {
                outL = prev[0];
                outE = prev[1];
                outD = prev[2];
            }
        }
        m.ls10k[slot] = kk;
        m.ls10v[slot] = outL;
        m.es10v[slot] = outE;
        m.ds10v[slot] = outD;
        m.ls10kv[slot] = true;
        return slot;
    }

    /** 1024m 粗网行星尺度光滑陆地分数在 512m 格心处的双线性采样（供 Sverdrup 洋盆探测与 Rossby 行星波远场使用）。 */
    private static double landSmoothPlanetary(State st, HMemo m, int ox, int oz) {
        double fx = ox * 0.5 - 0.25, fz = oz * 0.5 - 0.25;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        double v00 = m.ls10v[landElevSmooth1024Slot(st, m, ix, iz)];
        double v10 = m.ls10v[landElevSmooth1024Slot(st, m, ix + 1, iz)];
        double v01 = m.ls10v[landElevSmooth1024Slot(st, m, ix, iz + 1)];
        double v11 = m.ls10v[landElevSmooth1024Slot(st, m, ix + 1, iz + 1)];
        double a = v00 + (v10 - v00) * tx, b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    /** 1024m 粗网行星尺度光滑高程在 512m 格心处的双线性采样（供 Rossby 地形波远场使用）。 */
    private static double elevSmoothPlanetary(State st, HMemo m, int ox, int oz) {
        double fx = ox * 0.5 - 0.25, fz = oz * 0.5 - 0.25;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        double v00 = m.es10v[landElevSmooth1024Slot(st, m, ix, iz)];
        double v10 = m.es10v[landElevSmooth1024Slot(st, m, ix + 1, iz)];
        double v01 = m.es10v[landElevSmooth1024Slot(st, m, ix, iz + 1)];
        double v11 = m.es10v[landElevSmooth1024Slot(st, m, ix + 1, iz + 1)];
        double a = v00 + (v10 - v00) * tx, b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    /** 1024m 粗网行星尺度光滑海水深度在 512m 格心处的双线性采样（供正压 f/H 位涡地形转向使用）。 */
    private static double depthSmoothPlanetary(State st, HMemo m, int ox, int oz) {
        double fx = ox * 0.5 - 0.25, fz = oz * 0.5 - 0.25;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        double v00 = m.ds10v[landElevSmooth1024Slot(st, m, ix, iz)];
        double v10 = m.ds10v[landElevSmooth1024Slot(st, m, ix + 1, iz)];
        double v01 = m.ds10v[landElevSmooth1024Slot(st, m, ix, iz + 1)];
        double v11 = m.ds10v[landElevSmooth1024Slot(st, m, ix + 1, iz + 1)];
        double a = v00 + (v10 - v00) * tx, b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    /**
     * 准定常 Rossby 行星波等效热力纬度偏移（+ = 暖脊向极抬升，- = 冷槽向赤道下压）。
     * 仅依赖 Layer-1 landSmoothPlanetary、elevSmoothPlanetary 与 geoLat01，无循环依赖、南北半球 C1 光滑且 P6 严格确定性。
     */
    private static double rossbyShift512(State st, HMemo m, int ox, int oz) {
        long kk = ((long) ox << 32) ^ (oz & 0xFFFFFFFFL);
        int slot = ((ox & 63) << 6) | (oz & 63);
        if (m.rs5kv[slot] && m.rs5k[slot] == kk) return m.rs5v[slot];
        long k = key(ox, oz);
        Double cached = st.rossby512.get(k);
        double out;
        if (cached != null) {
            out = cached;
        } else {
            double wz = oz * COAST_CELL + COAST_CELL * 0.5;
            double g = geoLat01(latitude01(wz));
            if (g <= 0.12) {
                out = 0.0;
            } else {
                double landLocal = landSmoothPlanetary(st, m, ox, oz);
                final int[] offs = {2, 5, 9, 14};
                final double[] rWts = {0.30, 0.28, 0.24, 0.18};
                double landWest = 0.0, landEast = 0.0;
                for (int i = 0; i < offs.length; i++) {
                    int off = offs[i];
                    double lw = 0.25 * landSmoothPlanetary(st, m, ox - off, oz - 2)
                        + 0.50 * landSmoothPlanetary(st, m, ox - off, oz)
                        + 0.25 * landSmoothPlanetary(st, m, ox - off, oz + 2);
                    double le = 0.25 * landSmoothPlanetary(st, m, ox + off, oz - 2)
                        + 0.50 * landSmoothPlanetary(st, m, ox + off, oz)
                        + 0.25 * landSmoothPlanetary(st, m, ox + off, oz + 2);
                    landWest += rWts[i] * lw;
                    landEast += rWts[i] * le;
                }
                double zonalContrast = landEast - landWest;
                double hiLatBoost = 1.0 + 0.55 * smooth01((g - 0.50) / 0.18);
                double thermalWave = 0.088 * zonalContrast * hiLatBoost
                    + 0.022 * (0.38 - (0.58 * landLocal + 0.42 * landWest));

                double wBelt = smooth01((g - 0.26) / 0.14) * (1.0 - 0.25 * smooth01((g - 0.84) / 0.14));
                final double[] kOro = {0.22, 0.10, -0.18, -0.52, -0.82, -1.00, -0.92, -0.68, -0.42, -0.20};
                double oroAcc = 0.0;
                if (wBelt > 1e-4) {
                    for (int s = 0; s < kOro.length; s++) {
                        double elevS = 0.25 * elevSmoothPlanetary(st, m, ox - s, oz - 1)
                            + 0.50 * elevSmoothPlanetary(st, m, ox - s, oz)
                            + 0.25 * elevSmoothPlanetary(st, m, ox - s, oz + 1);
                        double hNorm = smooth01((elevS - 28.0) / 140.0);
                        oroAcc += kOro[s] * hNorm;
                    }
                }
                double oroWave = 0.075 * (oroAcc / 4.74);

                double posEnv = smooth01((g - 0.34) / 0.16);
                double negEnv = smooth01((g - 0.16) / 0.18);
                double polEnv = 1.0 - 0.08 * smooth01((g - 0.92) / 0.08);
                double raw = thermalWave + wBelt * oroWave;
                double shaped = raw >= 0.0 ? raw * posEnv * polEnv : raw * negEnv * polEnv;
                double maxAmp = 0.088 + 0.037 * smooth01((g - 0.48) / 0.14);
                out = Math.max(-maxAmp, Math.min(maxAmp, shaped));
            }
            if (st.rossby512.size() > CACHE_MAX) st.rossby512.clear();
            Double prev = st.rossby512.putIfAbsent(k, out);
            if (prev != null) out = prev;
        }
        m.rs5k[slot] = kk;
        m.rs5v[slot] = out;
        m.rs5kv[slot] = true;
        return out;
    }

    /** 副热带+副极地行星风应力旋度流函数包络 Ψ_curl(g)。 */
    private static double psiCurl(double g) {
        double sub = Math.sin(Math.PI * g) * Math.exp(-Math.pow((g - 0.30) / 0.17, 2));
        double pol = Math.sin(Math.PI * g) * Math.exp(-Math.pow((g - 0.69) / 0.18, 2));
        return PSI_SCALE * (sub - 0.78 * pol);
    }

    /** 解析 2D C1 光滑 Stommel–Sverdrup 西边界强化流函数 ψ(ox, oz)（耦合全洋盆几何探测、Rossby 斜倾与正压 f/H 地形偏转）。 */
    private static double oceanPsiCached(State st, HMemo m, int ox, int oz) {
        long kk = ((long) ox << 32) ^ (oz & 0xFFFFFFFFL);
        int slot = ((ox & 63) << 6) | (oz & 63);
        if (m.psikv[slot] && m.psik[slot] == kk) return m.psiv[slot];
        long k = key(ox, oz);
        Double cached = st.oceanPsi.get(k);
        double psi;
        if (cached != null) {
            psi = cached;
        } else {
            double landHere = landFrac512(st, m, ox, oz);
            double oceanM = 1.0 - landHere;
            if (oceanM <= 1e-4) {
                psi = 0.0;
            } else {
                double dW = 0.0, tW = 1.0;
                for (int kIdx = 0; kIdx < STOMMEL_OFFS.length; kIdx++) {
                    double mW2d = clamp01(1.0 - landSmoothPlanetary(st, m, ox - STOMMEL_OFFS[kIdx], oz));
                    double tr = mW2d * (0.20 + 0.80 * mW2d);
                    double ds = STOMMEL_DS[kIdx];
                    if (tr < 1.0) tW *= (ds == 1.0 ? tr : Math.pow(tr, ds));
                    dW += ds * tW;
                    if (tW == 0.0) break;
                }
                double dE = 0.0, tE = 1.0;
                if (dW > 0.0) {
                    for (int kIdx = 0; kIdx < STOMMEL_OFFS.length; kIdx++) {
                        double mE2d = clamp01(1.0 - landSmoothPlanetary(st, m, ox + STOMMEL_OFFS[kIdx], oz));
                        double tr = mE2d * (0.20 + 0.80 * mE2d);
                        double ds = STOMMEL_DS[kIdx];
                        if (tr < 1.0) tE *= (ds == 1.0 ? tr : Math.pow(tr, ds));
                        dE += ds * tE;
                        if (tE == 0.0) break;
                    }
                }
                if (dW == 0.0 || dE == 0.0) {
                    psi = 0.0;
                } else {
                    double lW = Math.min(2.6, Math.max(0.8, 0.16 * (dW + dE)));
                    double stommel = (dE / (dW + dE + 2.0)) * (1.0 - Math.exp(-dW / lW));
                    double oceanSmooth = 1.0 - landSmoothPlanetary(st, m, ox, oz);
                    double mask2d = smooth01(oceanM / 0.35) * (0.45 + 0.55 * oceanSmooth);
                    double basinWestFrac = dW / (dW + dE + 1.5);
                    double wz = oz * COAST_CELL + COAST_CELL * 0.5;
                    double g = geoLat01(latitude01(wz));
                    double rossby = rossbyShift512(st, m, ox, oz);
                    double effDepth = depthSmoothPlanetary(st, m, ox, oz) / Math.max(0.25, oceanSmooth);
                    double depthRatio = Math.max(0.45, Math.min(1.30, effDepth / 92.0));
                    double topoPv = Math.max(-0.055, Math.min(0.040, 0.095 * Math.log(depthRatio)))
                        * smooth01((oceanSmooth - 0.35) / 0.40) * smooth01((g - 0.18) / 0.16);
                    double gOcean = clamp01(g - 0.68 * rossby - 0.085 * (basinWestFrac - 0.42) * smooth01((g - 0.22) / 0.18) - topoPv);
                    double pole = poleSignZ(wz);
                    psi = psiCurl(gOcean) * pole * mask2d * stommel;
                }
            }
            if (st.oceanPsi.size() > CACHE_MAX) st.oceanPsi.clear();
            Double prev = st.oceanPsi.putIfAbsent(k, psi);
            if (prev != null) psi = prev;
        }
        m.psik[slot] = kk;
        m.psiv[slot] = psi;
        m.psikv[slot] = true;
        return psi;
    }

    /** 中心差分由流函数导出严格离散无散的 2D 风生环流速度 u = -∂ψ/∂z, v = +∂ψ/∂x（单位：512 格/步）。 */
    private static double[] oceanVelocityCached(State st, HMemo m, int ix, int iz) {
        long k = key(ix, iz);
        double[] c = st.oceanVel.get(k);
        if (c != null) return c;
        double u = -0.5 * (oceanPsiCached(st, m, ix, iz + 1) - oceanPsiCached(st, m, ix, iz - 1));
        double v =  0.5 * (oceanPsiCached(st, m, ix + 1, iz) - oceanPsiCached(st, m, ix - 1, iz));
        double[] uv = new double[]{u, v};
        if (st.oceanVel.size() > CACHE_MAX) st.oceanVel.clear();
        double[] prev = st.oceanVel.putIfAbsent(k, uv);
        return prev != null ? prev : uv;
    }

    /** 双线性采样无散 2D 洋流速度场（供半拉格朗日 RK2 回溯平流使用）。 */
    private static void oceanVelBilinearInto(State st, HMemo m, double gx, double gz, double[] out2) {
        int ix = (int) Math.floor(gx), iz = (int) Math.floor(gz);
        double tx = gx - ix, tz = gz - iz;
        double[] a = oceanVelocityCached(st, m, ix, iz);
        double[] b = oceanVelocityCached(st, m, ix + 1, iz);
        double[] c = oceanVelocityCached(st, m, ix, iz + 1);
        double[] d = oceanVelocityCached(st, m, ix + 1, iz + 1);
        double u0 = a[0] + (b[0] - a[0]) * tx, u1 = c[0] + (d[0] - c[0]) * tx;
        double v0 = a[1] + (b[1] - a[1]) * tx, v1 = c[1] + (d[1] - c[1]) * tx;
        out2[0] = u0 + (u1 - u0) * tz;
        out2[1] = v0 + (v1 - v0) * tz;
    }

    /** 对海洋或近岸整数粗格做 12 步 RK2 半拉格朗日回溯平流 + 牛顿热松弛，得到洋流 SST 异常 °C。 */
    private static double advectOceanDeltaT(State st, HMemo m, int ox0, int oz0) {
        long k = key(ox0, oz0);
        Double cached = st.oceanDt.get(k);
        if (cached != null) return cached;
        double x = ox0, z = oz0;
        double eq0 = ebmZonalTemp(geoLat01(latitude01(oz0 * COAST_CELL + COAST_CELL * 0.5)));
        double sumW = 0.0, sumDt = 0.0;
        double cumDecay = 1.0;
        double[] u1 = m.curUv1, u2 = m.curUv2;
        for (int kStep = 1; kStep <= CUR_ADVECT_STEPS; kStep++) {
            oceanVelBilinearInto(st, m, x, z, u1);
            double s1 = Math.sqrt(u1[0] * u1[0] + u1[1] * u1[1]);
            if (s1 > 1.8) {
                double sc = 1.8 / s1;
                u1[0] *= sc;
                u1[1] *= sc;
            }
            double midX = x - 0.5 * CUR_DT * u1[0];
            double midZ = z - 0.5 * CUR_DT * u1[1];
            oceanVelBilinearInto(st, m, midX, midZ, u2);
            double s2 = Math.sqrt(u2[0] * u2[0] + u2[1] * u2[1]);
            if (s2 > 1.8) {
                double sc = 1.8 / s2;
                u2[0] *= sc;
                u2[1] *= sc;
            }
            double nx = x - CUR_DT * u2[0];
            double nz = z - CUR_DT * u2[1];
            double lf = landFrac512(st, m, (int) Math.floor(nx + 0.5), (int) Math.floor(nz + 0.5));
            if (lf > 0.72) {
                cumDecay *= 0.40;
                if (cumDecay < 0.06) break;
            } else {
                cumDecay *= (1.0 - 0.45 * lf);
            }
            x = nx; z = nz;
            double wz = z * COAST_CELL + COAST_CELL * 0.5;
            double eqK = ebmZonalTemp(geoLat01(latitude01(wz)));
            double w = cumDecay * Math.exp(-kStep / CUR_TAU);
            sumW += w;
            sumDt += w * (eqK - eq0);
        }
        double out = 0.0;
        if (sumW > 1e-6) {
            double raw = sumDt / sumW;
            out = Math.max(-7.0, Math.min(7.8, raw));
        }
        if (st.oceanDt.size() > CACHE_MAX) st.oceanDt.clear();
        Double prev = st.oceanDt.putIfAbsent(k, out);
        return prev != null ? prev : out;
    }

    /** 5 点各向同性中尺度涡旋热扩散后的海洋 SST 异常 °C（剔除纯陆地格，消除相邻流线水平斑马条纹）。 */
    private static double advectOceanDeltaTSmooth(State st, HMemo m, int ox0, int oz0) {
        long k = key(ox0, oz0);
        Double cached = st.oceanDtSmooth.get(k);
        if (cached != null) return cached;
        final int[] dxs = {0, -1, 1, 0, 0};
        final int[] dzs = {0, 0, 0, -1, 1};
        final int[] wts = {2, 1, 1, 1, 1};
        double sumDt = 0.0, sumW = 0.0;
        for (int i = 0; i < 5; i++) {
            int sx = ox0 + dxs[i], sz = oz0 + dzs[i];
            double ow = clamp01(1.0 - landFrac512(st, m, sx, sz));
            if (ow <= 0.05) continue;
            double w = wts[i] * ow;
            sumW += w;
            sumDt += w * advectOceanDeltaT(st, m, sx, sz);
        }
        double out = sumW > 1e-6 ? sumDt / sumW : advectOceanDeltaT(st, m, ox0, oz0);
        if (st.oceanDtSmooth.size() > CACHE_MAX) st.oceanDtSmooth.clear();
        Double prev = st.oceanDtSmooth.putIfAbsent(k, out);
        return prev != null ? prev : out;
    }

    /** 求解 512 格点处的地转–Ekman 季节风场及 700 hPa 水汽平流上风：写出 {upX, upZ, windX, windZ, up700X, up700Z}。 */
    private static void pressureWindAtCell(State st, HMemo m, int ox, int oz, double g, double poleSign,
                                           int season, double[] out6) {
        double rHere = rossbyShift512(st, m, ox, oz);
        double gSlp = clamp01(g - 0.85 * rHere * smooth01((g - 0.42) / 0.24));
        double pZonal = zonalSlpGradPoleward(gSlp, season) + 14.0 * Math.exp(-Math.pow(g / 0.09, 2));
        double dTls = seasonalAmplitudeFrom(g, 1.0) - seasonalAmplitudeFrom(g, 0.0);
        double monLat = smooth01(g / 0.08) * (1.0 - 0.85 * smooth01((g - 0.35) / 0.18));
        double lsW = THERM_P_COEFF * season * dTls * monLat * 2.2;
        double midEnv = smooth01((g - 0.33) / 0.17) * (1.0 - 0.35 * smooth01((g - 0.90) / 0.10));
        double subOceanContrast = (season < 0 ? 40.0 : 8.0) * smooth01((g - 0.54) / 0.18);
        double pLandMid = ((season < 0 ? +1.05 : -0.45) * 62.0 + subOceanContrast) * midEnv;
        double pRossbyScale = midEnv * 260.0;
        double lPx = landSmoothPlanetary(st, m, ox + 1, oz) - landSmoothPlanetary(st, m, ox - 1, oz);
        double lPz = landSmoothPlanetary(st, m, ox, oz + 1) - landSmoothPlanetary(st, m, ox, oz - 1);
        double rPx = rossbyShift512(st, m, ox + 1, oz) - rossbyShift512(st, m, ox - 1, oz);
        double rPz = rossbyShift512(st, m, ox, oz + 1) - rossbyShift512(st, m, ox, oz - 1);
        double px = 0.5 * (-lsW + pLandMid) * lPx + 0.5 * pRossbyScale * rPx;
        double pzWave = (0.5 * (-lsW + pLandMid) * lPz + 0.5 * pRossbyScale * rPz) * poleSign;
        double pzPole = pzWave + pZonal;
        double f = Math.sin(0.5 * Math.PI * g);
        double fReg = 0.32 * Math.exp(-Math.pow(g / 0.12, 2));
        double fEff = Math.sqrt(f * f + fReg * fReg);
        double gam = GEOSTROPHIC_GAMMA * smooth01(g / 0.08) * (1.0 - 0.5 * smooth01((g - 0.88) / 0.12));
        double denom = Math.max(1e-6, fEff * fEff + gam * gam);
        double u = (-gam * px - fEff * pzPole) / denom;
        double vp = (fEff * px - gam * pzPole) / denom;
        double vz = vp * poleSign;
        double spd = Math.sqrt(u * u + vz * vz);
        if (spd < 1e-8) {
            out6[0] = 1.0; out6[1] = 0.0; out6[2] = -1.0; out6[3] = 0.0;
        } else {
            out6[2] = u / spd;
            out6[3] = vz / spd;
            out6[0] = -out6[2];
            out6[1] = -out6[3];
        }
        // 700 hPa 高空水汽输送上风：低纬严格等同边界层信风/季风，高纬保留热成风绕极西风与 Rossby 摆动、消除地面 Ekman 极线汇
        double hiBlend = smooth01((g - 0.52) / 0.24);
        if (hiBlend <= 1e-6) {
            out6[4] = out6[0];
            out6[5] = out6[1];
        } else {
            double pZonal700 = (1.0 - hiBlend) * pZonal + hiBlend * Math.min(pZonal, -32.0);
            double pz700 = pzWave + pZonal700;
            double gam700 = gam * (1.0 - 0.78 * smooth01((g - 0.45) / 0.25));
            double denom700 = Math.max(1e-6, fEff * fEff + gam700 * gam700);
            double u7 = (-gam700 * px - fEff * pz700) / denom700;
            double vp7 = (fEff * px - gam700 * pz700) / denom700;
            double vz7 = vp7 * poleSign;
            double spd7 = Math.sqrt(u7 * u7 + vz7 * vz7);
            if (spd7 < 1e-8) {
                out6[4] = -1.0; out6[5] = 0.0;
            } else {
                out6[4] = -u7 / spd7;
                out6[5] = -vz7 / spd7;
            }
        }
    }

    private static double[] coastCell(int ox, int oz) {
        State st = requireState();
        return coastCell(st, hMemo(st.epoch), ox, oz);
    }

    private static double[] coastCell(State st, HMemo m, int ox, int oz) {
        long kk = ((long) ox << 32) ^ (oz & 0xFFFFFFFFL);
        int slot = ((ox & 31) << 5) | (oz & 31);
        if (m.cov[slot] != null && m.cok[slot] == kk) return m.cov[slot];
        long k = key(ox, oz);
        double[] v = st.coast.get(k);
        if (v == null) {
            v = computeCoastCellSingleFlight(st, m, ox, oz, k);
        }
        m.cok[slot] = kk;
        m.cov[slot] = v;
        return v;
    }

    private static double[] computeCoastCellSingleFlight(State st, HMemo m, int ox, int oz, long k) {
        CompletableFuture<double[]> mine = new CompletableFuture<>();
        CompletableFuture<double[]> existing = st.coastInFlight.putIfAbsent(k, mine);
        if (existing != null) {
            return existing.join();
        }
        try {
            double[] v = st.coast.get(k);
            if (v == null) {
                v = evalCoastCell(st, m, ox, oz);
                if (st.coast.size() > CACHE_MAX) st.coast.clear();
                double[] prev = st.coast.putIfAbsent(k, v);
                if (prev != null) v = prev;
            }
            mine.complete(v);
            return v;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            st.coastInFlight.remove(k, mine);
        }
    }

    private static double[] evalCoastCell(State st, HMemo m, int ox, int oz) {
            double landHere = landFrac512(st, m, ox, oz);
            double landSmooth = landSmoothPlanetary(st, m, ox, oz);
            double landNear = 0.20 * (landHere
                + landFrac512(st, m, ox + 1, oz) + landFrac512(st, m, ox - 1, oz)
                + landFrac512(st, m, ox, oz + 1) + landFrac512(st, m, ox, oz - 1));
            double zC = oz * COAST_CELL + COAST_CELL * 0.5;
            double gLat = geoLat01(latitude01(zC));
            double pole = poleSignZ(zC);

            // 双季地转-Ekman 气压风场与大陆热力季风
            double[] wSum = m.windSum;
            double[] wWin = m.windWin;
            pressureWindAtCell(st, m, ox, oz, gLat, pole, +1, wSum);
            pressureWindAtCell(st, m, ox, oz, gLat, pole, -1, wWin);

            // 海岸法向（指向洋面离岸方向）与 Ekman 离岸上升流（无纬向硬编码，适用于任意南北半球西岸）
            double mGx = 0.5 * ((1.0 - landSmoothPlanetary(st, m, ox + 1, oz)) - (1.0 - landSmoothPlanetary(st, m, ox - 1, oz)));
            double mGz = 0.5 * ((1.0 - landSmoothPlanetary(st, m, ox, oz + 1)) - (1.0 - landSmoothPlanetary(st, m, ox, oz - 1)));
            double mGradLen = Math.sqrt(mGx * mGx + mGz * mGz);
            double meanWindX = 0.5 * (wSum[2] + wWin[2]);
            double meanWindPole = 0.5 * (wSum[3] + wWin[3]) * pole;
            double sinLat = Math.sin(0.5 * Math.PI * gLat);
            double fCor = Math.sqrt(sinLat * sinLat + 0.18 * 0.18);
            double ekmanX = meanWindPole / fCor;
            double ekmanZ = (-meanWindX / fCor) * pole;
            double ekmanOffshore = Math.max(0.0, ekmanX * mGx + ekmanZ * mGz);
            double coastBand = Math.max(4.0 * landSmooth * (1.0 - landSmooth), sstep(0.08, 0.45, mGradLen * 4.5));
            double upwellRaw = clamp01(ekmanOffshore * 4.2) * coastBand;

            double dTMarine;
            if (landHere < 0.75) {
                dTMarine = advectOceanDeltaTSmooth(st, m, ox, oz);
            } else {
                double upX = 0.5 * (wSum[0] + wWin[0]);
                double upZ = 0.5 * (wSum[1] + wWin[1]);
                double upLen = Math.sqrt(upX * upX + upZ * upZ);
                if (upLen > 1e-6) { upX /= upLen; upZ /= upLen; } else { upX = 1.0; upZ = 0.0; }
                double elevHere = elevSmoothPlanetary(st, m, ox, oz);
                double trans = Math.exp(-0.10 * landHere - 0.60 * landHere * smooth01((elevHere - 45.0) / 110.0));
                double sumDtL = 0.0, sumWL = 0.0, maxTrans = 0.0;
                for (int r = 1; r <= 8; r++) {
                    int sx = (int) Math.round(ox + upX * r);
                    int sz = (int) Math.round(oz + upZ * r);
                    double slf = landFrac512(st, m, sx, sz);
                    double elevS = slf > 0.0 ? elevSmoothPlanetary(st, m, sx, sz) : 0.0;
                    if (slf < 0.75) {
                        double dtS = advectOceanDeltaTSmooth(st, m, sx, sz);
                        double wt = trans * (1.0 - slf);
                        sumDtL += wt * dtS;
                        sumWL += wt;
                        maxTrans = Math.max(maxTrans, trans);
                    }
                    trans *= Math.exp(-0.15 * slf - 1.15 * slf * smooth01((elevS - 45.0) / 110.0));
                    if (trans < 0.04) break;
                }
                dTMarine = sumWL > 1e-6 ? (sumDtL / sumWL) * maxTrans : 0.0;
            }
            double upwelling = -3.2 * upwellRaw * (1.0 - 0.65 * landSmooth);
            double dT = dTMarine + upwelling;

            // 向岸热力季风强度（夏季海风深入暖陆 + 季节风向偏转角）
            double onshoreSum = Math.max(0.0, -(wSum[2] * mGx + wSum[3] * mGz) * 3.5);
            double windRev = 0.5 * (1.0 - (wSum[2] * wWin[2] + wSum[3] * wWin[3]));
            double monsoonIdx = clamp01(landSmooth * (0.45 + 0.55 * windRev)
                * sstep(0.04, 0.35, onshoreSum + 0.25 * landNear) * (1.0 - sstep(0.36, 0.54, gLat)));

            double pMulMarine = 1.0 - 0.45 * upwellRaw * sstep(0.08, 0.35, landSmooth);
            double cont = clamp01(landSmooth * (0.55 + 0.45 * landNear) + 0.15 * Math.max(0.0, landHere - landSmooth));
            double rossby = rossbyShift512(st, m, ox, oz);
            double westCoastIdx = Math.max(-1.0, Math.min(1.0, -mGx * 2.4
                + 0.40 * (landSmoothPlanetary(st, m, ox + 3, oz) - landSmoothPlanetary(st, m, ox - 3, oz))
                + 0.35 * (landSmoothPlanetary(st, m, ox + 6, oz) - landSmoothPlanetary(st, m, ox - 6, oz))
                + 0.25 * (landSmoothPlanetary(st, m, ox + 10, oz) - landSmoothPlanetary(st, m, ox - 10, oz))));
            double subHighAsym = Math.max(-1.0, Math.min(1.0, westCoastIdx + 0.45 * upwellRaw - 0.08 * dTMarine));

            return new double[] {dT, pMulMarine, monsoonIdx, cont, wSum[0], wSum[1], wWin[0], wWin[1], rossby, subHighAsym, wSum[4], wSum[5], wWin[4], wWin[5]};
    }

    /** 降水（0..1，夏/冬双季 Clausius–Clapeyron 水汽平流–凝结 ODE，无兜底与外挂累加器）。 */
    public static double precipitation(double x, double z) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double pNoise = PRECIP_NOISE_AMP * valueNoise(st.seed ^ 0xC11B3L, x, z, PRECIP_NOISE_WL);
        return clamp01(m.cell5[1] + pNoise);
    }

    /** 年降水量实值（mm/yr）。 */
    public static double precipitationMm(double x, double z) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        cellFullBilinearInto(st, m, x, z, m.cell5);
        return 0.5 * (m.cell5[2] + m.cell5[3]);
    }

    /** 以已知高程 {@code hKnown} 零分配同步计算年均气温与归一降水 {@code {T, P}}（与分调完全位一致）。 */
    public static void tempAndPrecip(double x, double z, double hKnown, double[] out2) {
        State st = requireState();
        long seed = st.seed;
        HMemo m = hMemo(st.epoch);
        double g = geoLat01(latitude01(z));
        double[] co = m.co;
        coastInto(st, m, x, z, co);
        double tSea = seaLevelBaseTemp(g, co[0], co[8]);
        double lapse = lapseRateForBaseTemp(tSea);
        double platHeat = hKnown > 100.0 ? plateauHeatAt(x, z, hKnown) : 0.0;
        cellFullBilinearInto(st, m, x, z, m.cell5);
        double foehn = hKnown > 63.0 ? m.cell5[4] : 0.0;
        double tNoise = TEMP_NOISE_AMP * valueNoise(seed ^ 0xC11A7L, x, z, TEMP_NOISE_WL);
        out2[0] = tSea - lapse * Math.max(0.0, hKnown - 63.0) + platHeat + foehn + tNoise;
        double pNoise = PRECIP_NOISE_AMP * valueNoise(seed ^ 0xC11B3L, x, z, PRECIP_NOISE_WL);
        out2[1] = clamp01(m.cell5[1] + pNoise);
    }

    /** 地表高程（地形层透传）。 */
    public static double surfaceHeight(double x, double z) {
        return MacroTerrain.height(x, z);
    }

    /** 局部陡度 0..1（±128 格邻域最大高差 / 120 归一——海岸石滩与山地判定用）。 */
    public static double steepness(double x, double z) {
        double h = MacroTerrain.height(x, z);
        double m = 0;
        for (int d = 0; d < 4; d++) {
            double a = d * Math.PI / 2;
            m = Math.max(m, Math.abs(MacroTerrain.height(x + Math.cos(a) * 128, z + Math.sin(a) * 128) - h));
        }
        return Math.min(1, m / 120);
    }

    /** 气候区（分类主体在 ClimateZone.classify——离线可测）。
     *  0056c：高程/陡度输入用平滑场（cellBilinear）——精确高程在地形噪声下于深度阈值（−30）和
     *  山地带阈值附近抖动，曾产深洋变体孤点 745 个/石岸 646 个（用户"散点"批评）。地形渲染层不受影响。 */
    public static ClimateZone classify(double x, double z) {
        return classify(x, z, Double.NaN);
    }

    private static ClimateZone findVolcanoZone(double x, double z, double hForMeadow, boolean useSurfaceTemp, double[] ventQOut) {
        ClimateZone vz = null;
        int bestRank = 0;
        double activeVentQ = Double.MAX_VALUE;
        double calderaVentQ = Double.MAX_VALUE;
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            double vdx = x - vo[0], vdz = z - vo[1];
            double q = Math.sqrt(vdx * vdx + vdz * vdz) / vo[2];
            if (q >= 1.55) continue;
            if (vo.length > 7 && vo[7] == 2) {
                if (vo[4] <= 0.5 && q < 0.92 && bestRank <= 2) {
                    int ct = MacroTerrain.calderaType(vo);
                    ClimateZone cz = null;
                    if (ct == MacroTerrain.CAL_YELLOWSTONE) {
                        cz = ClimateZone.GEOTHERMAL_CALDERA;
                        calderaVentQ = Math.min(calderaVentQ, q);
                    } else if (ct == MacroTerrain.CAL_MEADOW && q < 0.5) {
                        double t = useSurfaceTemp ? temperature(x, z) : temperatureAtHeight(x, z, hForMeadow);
                        cz = t > 18 ? ClimateZone.SAVANNA : ClimateZone.MEADOW;
                    }
                    if (cz != null) { vz = cz; bestRank = 2; }
                }
                continue;
            }
            int kind = MacroTerrain.volcanoKind((int) vo[4]);
            if (kind == MacroTerrain.VOLC_OLD) continue;
            boolean arc = vo[7] == 1, active = kind == MacroTerrain.VOLC_ACTIVE;
            double ext = volcanicExtent(vo, x, z, q, active);
            if (vo[5] > 0.5) {
                double extIsl = Math.max(0.65, Math.min(1.55, 1.0 + 0.45 * (ext - 1.0)));
                double qvIsl = q / extIsl;
                if (active && qvIsl < (arc ? 0.28 : 0.22)) {
                    vz = ClimateZone.ACTIVE_VOLCANO;
                    bestRank = 4;
                    activeVentQ = Math.min(activeVentQ, q);
                }
            } else {
                double qv = q / ext;
                if (active && qv < (arc ? 0.45 : 0.55)) {
                    vz = ClimateZone.ACTIVE_VOLCANO;
                    bestRank = 4;
                    activeVentQ = Math.min(activeVentQ, q);
                }
            }
        }
        if (ventQOut != null) ventQOut[0] = (vz == ClimateZone.GEOTHERMAL_CALDERA) ? calderaVentQ : activeVentQ;
        return vz;
    }

    private static ClimateZone volcanoZoneOnly(double x, double z, double h, double[] ventQOut) {
        return findVolcanoZone(x, z, h, false, ventQOut);
    }

    /**
     * 纯宏观快速群系分类（仅供要塞环搜索等 {@code !findClosest} 场景及粗筛使用）：
     * 仅依赖 {@code MacroTerrain} 与 {@code MacroClimate}，完全不触发水文 {@code computeTile} / 侵蚀 / 小溪 / 小湖求解。
     */
    public static ClimateZone classifyMacroFast(double x, double z) {
        double h = MacroTerrain.height(x, z);
        double[] ventQOut = new double[1];
        ClimateZone vz = volcanoZoneOnly(x, z, h, ventQOut);
        if (vz != null) {
            if (h > 62.0) {
                return volcanoSnow(vz, climateZoneMacroFast(x, z, h), x, z, h, ventQOut[0]);
            }
            return climateZoneMacroFast(x, z, h);
        }
        return climateZoneMacroFast(x, z, h);
    }

    /** 100% 无水文海岸邻近判定，供 {@code findClosest} 海岸群系粗筛使用（仅从陆侧近岸或海岸线过渡带进入，剔除外海误报）。 */
    public static boolean isNearCoastFast(double x, double z) {
        if (MacroTerrain.height(x, z) < 61.5) return false;
        if (approxSeaDistance(x, z) <= SHORE_REACH) return true;
        for (double r = 48.0; r <= 80.0; r += 32.0) {
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                if (MacroTerrain.height(x + r * Math.cos(a), z + r * Math.sin(a)) <= 62.0) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 100% 无水文地下洞穴群系候选预筛，供 {@code findClosest} 洞穴群系搜索使用。 */
    public static boolean caveCandidateNoHydro(double x, double z, boolean wantLush, boolean wantDrip, boolean wantDeep) {
        double hM = MacroTerrain.height(x, z);
        if (hM < 10.0 || MacroTerrain.inActiveVolcanoCore(x, z)) return false;
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        if (wantDeep && hM >= 55.0
                && !MacroTerrain.inActiveCalderaMagma(x, z)
                && ((g[12] >= 0.65 && g[1] >= 0.58) || g[0] >= 44.0)) {
            return true;
        }
        if (wantDrip && g[15] >= 0.28 && g[6] >= 0.10) {
            return true;
        }
        return wantLush && hM >= 20.0 && g[6] >= 0.54 && g[5] >= 6.0;
    }

    /**
     * 100% 无水文/侵蚀状态依赖的陆海表面群系候选包络判定（供 {@code WegenerBiomeSource} / {@code WegenerBiomeLocator} 两阶段预筛使用）：
     * 使用 {@code MacroTerrain} + {@code Relief.noHydroParts} + {@code Relief.tectonicNoHydro} 构造高度与温湿区间，
     * 完全不触发 {@code MacroHydro.computeTile} / {@code Creeks} / {@code Ponds}。
     */
    public static boolean matchesLandCandidateNoHydro(double x, double z, java.util.EnumSet<ClimateZone> targetZones) {
        return landCandidateTierNoHydro(x, z, targetZones) > 0;
    }

    private static boolean hasAnyVolcanoTarget(java.util.EnumSet<ClimateZone> targetZones) {
        for (ClimateZone z : targetZones) {
            if (z.isVolcano() || z == ClimateZone.SNOWY_SLOPES) return true;
        }
        return false;
    }

    private static boolean hasAnyOceanZone(java.util.EnumSet<ClimateZone> targetZones) {
        for (ClimateZone z : targetZones) {
            if (z.isOcean()) return true;
        }
        return false;
    }

    private static boolean allRequireHighland120(java.util.EnumSet<ClimateZone> targetZones) {
        if (targetZones.isEmpty()) return false;
        for (ClimateZone z : targetZones) {
            if (z.minHeight() < 120.0) {
                return false;
            }
        }
        return true;
    }

    private static double maxAllowedColdTargetTemp(java.util.EnumSet<ClimateZone> targetZones) {
        if (targetZones.isEmpty()) return Double.POSITIVE_INFINITY;
        double maxT = Double.NEGATIVE_INFINITY;
        for (ClimateZone z : targetZones) {
            double zMax = z.maxTemp();
            if (zMax > maxT) maxT = zMax;
            if (maxT >= 1e9) return Double.POSITIVE_INFINITY;
        }
        return maxT;
    }

    /**
     * 两级无水文陆海候选预筛：返回 {@code 2}（主估计严格匹配）、{@code 1}（绿洲/深峡谷/河口宽松回退匹配）或 {@code 0}（不匹配）。
     */
    public static int landCandidateTierNoHydro(double x, double z, java.util.EnumSet<ClimateZone> targetZones) {
        double hM = MacroTerrain.height(x, z);
        if (hasAnyVolcanoTarget(targetZones)) {
            ClimateZone vz = volcanoZoneOnly(x, z, hM, null);
            if (vz != null) {
                if (hM >= 45.0 && targetZones.contains(vz)) return 2;
                if (vz == ClimateZone.ACTIVE_VOLCANO && hM >= 60.0 && targetZones.contains(ClimateZone.SNOWY_SLOPES)) {
                    return 2;
                }
            }
        } else if (hM >= 72.0
                && !targetZones.contains(ClimateZone.JAGGED_PEAKS)
                && !targetZones.contains(ClimateZone.FROZEN_PEAKS)
                && !targetZones.contains(ClimateZone.ICE_SPIKES)) {
            ClimateZone vz = volcanoZoneOnly(x, z, hM, null);
            if (vz == ClimateZone.ACTIVE_VOLCANO) {
                return 0;
            }
        }
        boolean looseHit = false;
        if (hM <= 64.0) {
            if (!hasAnyOceanZone(targetZones)) {
                if (hM <= 50.0) return 0;
            } else {
                double tOcean = temperatureAtHeight(x, z, hM);
                double smO = smoothedHeight(x, z);
                double hMin = Math.min(smO, hM);
                ClimateZone oz = classifyOceanAt(x, z, tOcean, hMin);
                if (targetZones.contains(oz)) return 2;
                ClimateZone ozH = classifyOceanAt(x, z, tOcean, hM);
                if (targetZones.contains(ozH)) return 2;
                if ((Math.abs(hMin + 30.0) <= 10.5 || hMin <= -34.0)
                        && targetZones.contains(classifyOceanAt(x, z, tOcean, hMin - 9.0))) {
                    looseHit = true;
                } else if ((Math.abs(hM + 30.0) <= 8.5 || hM >= 19.0)
                        && targetZones.contains(classifyOceanAt(x, z, tOcean, Math.min(62.0, hM + 8.0)))) {
                    looseHit = true;
                } else {
                    boolean nearMouth = hM >= 45.0 || approxSeaDistance(x, z) <= 24.0;
                    if (nearMouth && oz == ClimateZone.WARM_OCEAN && targetZones.contains(ClimateZone.LUKEWARM_OCEAN)) {
                        looseHit = true;
                    } else if (nearMouth && oz == ClimateZone.KELP_FOREST_OCEAN
                            && targetZones.contains(ClimateZone.ocean(tOcean, hMin))) {
                        looseHit = true;
                    }
                }
                if (hM <= 50.0) return looseHit ? 1 : 0;
            }
        }
        double[] rp = com.wegener.terrain.Relief.noHydroParts(x, z, hM);
        double tec = com.wegener.terrain.Relief.tectonicNoHydro(x, z, hM);
        double baseR = 0.6 * rp[0] + rp[1];
        double hHigh = Math.min(446.0, hM + Math.max(0.0, tec) + baseR + rp[2] + 8.0);
        if (allRequireHighland120(targetZones) && hHigh < 120.0) {
            return looseHit ? 1 : 0;
        }
        double maxColdT = maxAllowedColdTargetTemp(targetZones);
        if (maxColdT < 1e9) {
            State stCold = requireState();
            HMemo mCold = hMemo(stCold.epoch);
            coastInto(x, z, mCold.co);
            double tSeaCold = seaLevelBaseTemp(geoLat01(latitude01(z)), mCold.co[0], mCold.co[8]);
            double lapseCold = lapseRateForBaseTemp(tSeaCold);
            if (tSeaCold - lapseCold * Math.max(0.0, hHigh - 63.0) - 6.0 > maxColdT) {
                return looseHit ? 1 : 0;
            }
        }
        double[] ts = new double[3];
        topoAndSlopeInto(x, z, hM, true, ts);
        double k = ts[0];
        double slopeL = ts[1];
        double gz = ts[2];
        double gLat = geoLat01(latitude01(z));
        double poleSign = poleSignZ(z);
        double radFactor = clamp01((ebmSabs(gLat) - 55.0) / 190.0);
        double asp = Math.max(-1.0, Math.min(1.0, gz * poleSign * Math.sin(Math.PI * gLat) * radFactor / 0.35));
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        double crat = g[1], sed = g[2];
        double dt = -0.7 * Math.max(0.0, -k) - 0.35 * Math.max(0.0, k) + 1.6 * asp;
        double dv = 0.25 * (crat - 0.5 * sed) + 0.08 * k;

        double hMid = Math.max(63.5, Math.min(446.0, hM + tec + baseR + 0.55 * rp[2]));
        double hLow = Math.max(63.0, hM + Math.min(0.0, tec) + baseR - 36.0);

        double sm = smoothedHeight(x, z);
        double smUse = sm < 72.0 ? Math.max(sm, 66.0) : sm;
        double steep = 0.0;
        for (int d = 0; d < 4; d++) {
            double dx = d == 0 ? CELL : d == 1 ? -CELL : 0;
            double dz = d == 2 ? CELL : d == 3 ? -CELL : 0;
            steep = Math.max(steep, Math.abs(smUse - heightBilinear(x + dx, z + dz)));
        }
        double steepN = Math.min(1.0, steep / 120.0);

        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double[] tp = m.tpFast;
        tempAndPrecip(x, z, hMid, tp);
        double amp = seasonalAmplitudeFrom(clamp01(gLat - 0.85 * m.co[8]), m.co[3]);
        double pSumMm = m.cell5[2], pWinMm = m.cell5[3];
        double coastMon = m.co[2];
        double lapseMid = lapseRateForBaseTemp(seaLevelBaseTemp(gLat, m.co[0], m.co[8]));
        long s = st.seed;
        double tBaseMid = tp[0] + 0.6 * valueNoise(s ^ 0xC13F1L, x, z, 600) + dt;
        double soilScale = smooth01(tp[1] / 0.25);
        double dpDry = (0.05 - 0.07 * k - 0.04 * asp - 0.07 * crat + 0.04 * sed) * soilScale;
        double pRaw = tp[1] + 0.025 * valueNoise(s ^ 0xC13F2L, x, z, 760);
        double pMid = Math.max(0.02, Math.min(1.0, pRaw + dpDry));
        double pLow = Math.max(0.02, pMid - 0.03);
        double pOasis = pRaw < 0.45 ? Math.min(0.45, pRaw + 0.22) : pRaw;
        double pHigh = Math.max(0.02, Math.min(1.0, pOasis + dpDry + 0.10));
        double vMicro = clamp01(regionVariant(x, z) + dv);
        double vValley = clamp01(vMicro - 0.10 * Math.max(0.0, k + 0.6));

        if (targetZones.contains(ClimateZone.BAMBOO_JUNGLE)) {
            if (tBaseMid >= 15.8 && tBaseMid <= 28.2 && pMid >= 0.62 && hMid >= 67.5 && hMid < 165.5
                    && (vMicro > 0.58 || coastMon > 0.12)
                    && valueNoise(s ^ 0xBA4B0L, x, z, 280) > 0.42) {
                return 2;
            }
            double tAtLow = tBaseMid + lapseMid * Math.max(0.0, hMid - hLow) + 1.0;
            double tAtHigh = tBaseMid - lapseMid * Math.max(0.0, hHigh - hMid) - 1.0;
            if (tAtLow >= 16.0 && tAtHigh <= 28.0 && pHigh >= 0.64 && hHigh >= 68.0 && hLow < 165.0
                    && (vMicro > 0.56 || coastMon > 0.12)
                    && valueNoise(s ^ 0xBA4B0L, x, z, 280) > 0.42) {
                looseHit = true;
            }
        }

        double lMid = Math.max(0.0, hMid - 63.0);
        if (targetZones.contains(classifyFullAt(tBaseMid, pMid, smUse, steepN, vMicro, k, hMid, slopeL, amp, gLat, pSumMm, pWinMm))) {
            return 2;
        }
        double hRidge = Math.min(446.0, hM + tec + baseR + rp[2]);
        double tRidge = tBaseMid - lapseMid * (Math.max(0.0, hRidge - 63.0) - lMid);
        if (Math.abs(hRidge - hMid) > 0.5
                && targetZones.contains(classifyFullAt(tRidge, pMid, smUse, steepN, vMicro, k, hRidge, slopeL, amp, gLat, pSumMm, pWinMm))) {
            return 2;
        }
        if (looseHit) return 1;

        double[] hs;
        if (hM > 135.0) {
            double hDeep = Math.max(63.0, Math.min(hLow, hM - 90.0));
            hs = new double[]{hMid, hHigh, 0.5 * (hMid + hHigh), 0.5 * (hLow + hMid), hLow, 0.5 * (hLow + hDeep), hDeep};
        } else {
            hs = new double[]{hMid, hHigh, 0.5 * (hMid + hHigh), 0.5 * (hLow + hMid), hLow};
        }
        for (int idx = 0; idx < hs.length; idx++) {
            double hi = hs[idx];
            double ti = tBaseMid - lapseMid * (Math.max(0.0, hi - 63.0) - lMid);
            if (targetZones.contains(classifyFullAt(ti, pMid, smUse, steepN, vMicro, k, hi, slopeL, amp, gLat, pSumMm, pWinMm))) return 1;
            if (targetZones.contains(classifyFullAt(ti, pHigh, smUse, steepN, vMicro, k, hi, slopeL, amp, gLat, pSumMm, pWinMm))) return 1;
            if (targetZones.contains(classifyFullAt(ti, pLow, smUse, steepN, vMicro, k, hi, slopeL, amp, gLat, pSumMm, pWinMm))) return 1;
            if (pHigh - pMid > 0.15 && targetZones.contains(
                    classifyFullAt(ti, 0.5 * (pMid + pHigh), smUse, steepN, vMicro, k, hi, slopeL, amp, gLat, pSumMm, pWinMm))) {
                return 1;
            }
            if (hi <= hMid && targetZones.contains(
                    classifyFullAt(ti + 0.8, pHigh, smUse, steepN, vValley, Math.min(k, -0.5), hi, slopeL, amp, gLat, pSumMm, pWinMm))) {
                return 1;
            }
            if (hi == hHigh) {
                double kPeak = Math.min(1.0, k + 0.05);
                if (targetZones.contains(classifyFullAt(ti - 1.2, pHigh, smUse, steepN, vMicro, kPeak, hi, slopeL + 0.08, amp, gLat, pSumMm, pWinMm))) return 1;
                if (targetZones.contains(classifyFullAt(ti - 1.2, pMid, smUse, steepN, vMicro, kPeak, hi, slopeL + 0.08, amp, gLat, pSumMm, pWinMm))) return 1;
            }
        }
        return 0;
    }

    private static ClimateZone classifyFullAt(double t, double pNorm, double smH, double steepN, double v, double topo,
                                              double hL, double slopeL, double amp, double gLat, double pSumMm, double pWinMm) {
        return classifyFullAt(t, pNorm, smH, steepN, v, topo, hL, slopeL, amp, gLat, pSumMm, pWinMm, Double.NaN);
    }

    private static ClimateZone classifyFullAt(double t, double pNorm, double smH, double steepN, double v, double topo,
                                              double hL, double slopeL, double amp, double gLat, double pSumMm, double pWinMm,
                                              double dtw) {
        double pAnnMm = CC_P_HALF_MM * pNorm / Math.max(0.02, 1.0 - pNorm);
        double fSum = pSumMm / Math.max(1.0, pSumMm + pWinMm);
        double ps = 2.0 * pAnnMm * fSum;
        double pw = 2.0 * pAnnMm * (1.0 - fSum);
        double petMm = potentialEvapMm(t, amp, gLat);
        double balMm = glacierMassBalanceMm(t, amp, pSumMm, pWinMm);
        return ClimateZone.classify(t, pNorm, smH, steepN, v, topo, hL, slopeL,
            t + amp, t - amp, ps, pw, petMm, balMm, dtw);
    }

    private static ClimateZone classifyOceanAt(double x, double z, double t, double hEff) {
        HMemo m = hMemo(requireState().epoch);
        double[] og = m.gOcean;
        com.wegener.terrain.Relief.oceanGeoInto(x, z, og);
        return ClimateZone.ocean(t, hEff, og[0], og[1], og[2]);
    }

    private static ClimateZone climateZoneMacroFast(double x, double z, double h) {
        double sm = smoothedHeight(x, z);
        if (h <= 62.0) {
            return classifyOceanAt(x, z, temperatureAtHeight(x, z, h), Math.min(sm, h));
        }
        double smUse = sm < 72.0 ? Math.max(sm, 66.0) : sm;
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double[] tp = m.tpFast;
        tempAndPrecip(x, z, h, tp);
        double gLat = geoLat01(latitude01(z));
        double amp = seasonalAmplitudeFrom(clamp01(gLat - 0.85 * m.co[8]), m.co[3]);
        double pSumMm = m.cell5[2], pWinMm = m.cell5[3];
        double steep = 0;
        for (int d = 0; d < 4; d++) {
            double dx = d == 0 ? CELL : d == 1 ? -CELL : 0;
            double dz = d == 2 ? CELL : d == 3 ? -CELL : 0;
            steep = Math.max(steep, Math.abs(smUse - heightBilinear(x + dx, z + dz)));
        }
        long s = st.seed;
        double t = tp[0] + 0.6 * valueNoise(s ^ 0xC13F1L, x, z, 600);
        double p = clamp01(tp[1] + 0.025 * valueNoise(s ^ 0xC13F2L, x, z, 760));
        double v = regionVariant(x, z);
        return classifyFullAt(t, p, smUse, Math.min(1.0, steep / 120.0), v, 0.0, h, 0.0, amp, gLat, pSumMm, pWinMm);
    }

    public static ClimateZone classify(double x, double z, double hKnown) {
        return classifyInternal(x, z, hKnown, false);
    }

    /** 粗尺度 LOD（DH 预览或远景 tile）专用气候分类：跳过微水系 {@code Creeks}/{@code Ponds}/{@code Oxbows} 缓存查找，保持主色带与火山/海陆完全对齐。 */
    public static ClimateZone classifyCoarse(double x, double z, double hKnown) {
        return classifyInternal(x, z, hKnown, true);
    }

    private static ClimateZone classifyInternal(double x, double z, double hKnown, boolean coarse) {
        // 0061：水系覆盖——水柱→河/冻河；河廊加成→干旱区绿洲带（P→水网→群系单向，无环）
        double wl = Double.isNaN(hKnown)
            ? com.wegener.hydro.MacroHydro.waterLevel(x, z)
            : com.wegener.hydro.MacroHydro.waterLevelForBed(x, z, hKnown);
        double mh = MacroTerrain.height(x, z);
        boolean landOrInland = mh >= 63 || com.wegener.hydro.MacroHydro.inlandSea(x, z);
        // 0080t：开阔海上的河口延长不判河流群系，但真实湿水柱（体素水顶 ≥ 体素地顶）才判河流，避免干河心沙洲染成河水色
        if (!Double.isNaN(wl) && landOrInland && (Double.isNaN(hKnown) || isVoxelSubmerged(hKnown, wl))) {
            double tWl = riverTemperatureAtHeight(x, z, voxelWaterCenterY(wl));
            if (tWl < 0) return ClimateZone.FROZEN_RIVER;
            if (tWl >= 3.5 && tWl <= 32.5) {
                double tBed = Double.isNaN(hKnown) ? tWl : temperatureAtHeight(x, z, hKnown);
                if (tBed >= 3.5 && tBed <= 32.5) {
                    double[] gm = com.wegener.erosion.MacroErosion.greatMarshInfo(x, z);
                    if (gm != null && ((gm.length >= 6 && gm[5] > 0.5 && gm[0] >= 0.85 && gm[2] <= 0.0)
                            || (gm[0] >= 0.40 && gm[1] <= 3.0 && com.wegener.hydro.MacroHydro.riverEdgeDistance(x, z) >= -3.0))) {
                        return ClimateZone.GREAT_MARSH;
                    }
                    double hSub = !Double.isNaN(hKnown) ? hKnown : wl - 1.0;
                    if (tWl >= 8.0 && tWl <= 28.0 && tBed >= 8.0 && tBed <= 28.0
                            && hSub >= 60.0 && hSub <= 118.0
                            && wl - hSub <= 2.6
                            && precipitation(x, z) >= 0.38
                            && com.wegener.hydro.MacroHydro.riverEdgeDistance(x, z) >= -3.0) {
                        double[] ldi = com.wegener.erosion.MacroErosion.lacustrineDeltaInfo(x, z);
                        if (ldi != null && ldi[0] < 1.12 && isDeltaMarshHostLake(x, z, ldi[1])) {
                            return ClimateZone.GREAT_MARSH;
                        }
                    }
                    // Wave 4F (Branch 6): 湿润暖温—热带极浅平冲积湖（LAKE_GENESIS_ALLUVIAL）归类为湖泊型大泽（浅岸生苇、湖心留明水）
                    if (tWl >= 4.0 && tWl <= 31.5 && precipitation(x, z) >= 0.40) {
                        if (!Double.isNaN(com.wegener.hydro.MacroHydro.alluvialMarshLakeLevel(x, z, hSub))) {
                            return ClimateZone.GREAT_MARSH;
                        }
                    }
                }
            }
            return ClimateZone.RIVER;
        }
        if (landOrInland) {
            double[] gm = com.wegener.erosion.MacroErosion.greatMarshInfo(x, z);
            if (gm != null && gm[0] >= 0.25) {
                double hRef = !Double.isNaN(hKnown) ? hKnown : (!Double.isNaN(gm[4]) ? gm[4] : Math.max(63.0, mh));
                if (hRef >= 60.0 && hRef <= 118.0) {
                    double gmT = temperatureAtHeight(x, z, hRef);
                    if (gmT >= 3.5 && gmT <= 32.5) {
                        return ClimateZone.GREAT_MARSH;
                    }
                }
            }
            if (mh >= 62.0 && mh <= 102.0) {
                double hShore = !Double.isNaN(hKnown) ? hKnown : mh;
                double aLv = com.wegener.hydro.MacroHydro.alluvialMarshLakeLevel(x, z, hShore);
                if (!Double.isNaN(aLv) && precipitation(x, z) >= 0.40) {
                    double aT = temperatureAtHeight(x, z, hShore);
                    if (aT >= 4.0 && aT <= 31.5) {
                        return ClimateZone.GREAT_MARSH;
                    }
                }
            }
        }
        if (!coarse && landOrInland) {
            double cwl = Double.isNaN(hKnown)
                ? com.wegener.erosion.Drainage.wideCreekWater(x, z, 2.1)
                : com.wegener.erosion.Drainage.wideCreekWaterForBed(x, z, 2.1, hKnown);
            if (!Double.isNaN(cwl) && (Double.isNaN(hKnown) || isVoxelSubmerged(hKnown, cwl))) {
                return riverTemperatureAtHeight(x, z, voxelWaterCenterY(cwl)) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
            }
        }
        int oxHint = (!coarse && mh >= 63 && mh <= 150) ? com.wegener.erosion.MacroErosion.oxbowBiomeHint(x, z) : 0;
        if (oxHint == 1) {
            double hOx = Double.isNaN(hKnown) ? com.wegener.erosion.MacroErosion.finalHeight(x, z) : hKnown;
            return riverTemperatureAtHeight(x, z, hOx) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
        }
        // 0082 / 0.9.1 火山：仅活火山焦土核心与黄石型地热破火山口覆写群系；死火山与大洋火山岛中低坡交还气候，由 Geology.VOLC 体现火山岩壁与黑沙滩。
        double[] ventQArr = new double[1];   // 0124 所在活火山的归一距离（不含熔岩流舌伸展）——火山口地热区判定
        ClimateZone vz = findVolcanoZone(x, z, Double.NaN, true, ventQArr);
        double ventQ = ventQArr[0];
        if (vz != null) {
            double hF = Double.isNaN(hKnown)
                ? (coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x, z) : com.wegener.erosion.MacroErosion.finalHeight(x, z))
                : hKnown;
            if (hF >= 63) {
                return volcanoSnow(vz, climateZoneInternal(x, z, oxHint, hF, coarse, mh), x, z, hF, ventQ);
            }
            return climateZoneInternal(x, z, oxHint, hF, coarse, mh);
        }
        return climateZoneInternal(x, z, oxHint, hKnown, coarse, mh);
    }

    /** 0.10.0 入湖三角洲大泽宿主湖成因门控：仅冲积湖或常规淡水湖的暖湿入湖口升级为 GREAT_MARSH，排除构造裂谷深湖、冰蚀湖与退缩咸水湖。 */
    private static boolean isDeltaMarshHostLake(double x, double z, double lakeLv) {
        double[] sc = com.wegener.hydro.MacroHydro.lakeShoreContext(x, z, lakeLv);
        if (sc == null) return true;
        int g = (int) Math.round(sc[2]);
        return g == com.wegener.hydro.MacroHydro.LAKE_GENESIS_ALLUVIAL
            || g == com.wegener.hydro.MacroHydro.LAKE_GENESIS_STANDARD;
    }

    static final double VENT_Q = 0.12;   // 0124 火山口地热区（≈2–3 倍活火山口半径 0.035–0.06）
    static final double CALDERA_VENT_Q = 0.55;   // 地热破火山口内盆热泉区（覆盖 CAL_RC=0.42 及盆缘缓冲）

    static ClimateZone volcanoSnow(ClimateZone vz, ClimateZone base, double x, double z, double hL, double ventQ) {
        boolean coldSnow = ClimateZone.isColdSnowZone(base) || isAboveSnowLine(x, z, hL);
        if (!coldSnow) return vz;
        if (vz == ClimateZone.GEOTHERMAL_CALDERA) {
            return ventQ < CALDERA_VENT_Q ? vz : base;
        }
        if (vz == ClimateZone.ACTIVE_VOLCANO) {
            if (ventQ < VENT_Q) return vz;   // 火山口地热区：周围积雪，口内裸岩
            // 冷的锥体：气候分出的若是无树的高山冰雪群系就用它，否则用雪坡——活火山锥上不长林
            return base.isVolcanoTreelessSnow() ? base : ClimateZone.SNOWY_SLOPES;
        }
        return base;
    }

    /** 0124 气候分类（不看火山覆盖）：原 classify 的火山之后部分。 */
    static ClimateZone climateZone(double x, double z) {
        double mh = MacroTerrain.height(x, z);
        int oxHint = mh >= 63 && mh <= 150 ? com.wegener.erosion.MacroErosion.oxbowBiomeHint(x, z) : 0;
        return climateZoneInternal(x, z, oxHint, Double.NaN, false, mh);
    }

    static ClimateZone climateZone(double x, double z, int oxHint) {
        return climateZoneInternal(x, z, oxHint, Double.NaN, false, Double.NaN);
    }

    static ClimateZone climateZone(double x, double z, int oxHint, double hKnown) {
        return climateZoneInternal(x, z, oxHint, hKnown, false, Double.NaN);
    }

    private static final ThreadLocal<double[]> BASIN_EQ_SCRATCH = ThreadLocal.withInitial(() -> new double[1]);

    private static boolean isWetInlandSubSea(double x, double z, double hL, boolean coarse) {
        double[] eq = BASIN_EQ_SCRATCH.get();
        int kind = com.wegener.hydro.MacroHydro.inlandBasinInfoForBed(x, z, hL, eq);
        if (kind == com.wegener.hydro.MacroHydro.INLAND_DRY_DEPRESSION) {
            return com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                || (!coarse && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 1.5);
        }
        if (kind == com.wegener.hydro.MacroHydro.INLAND_SUB_SEA_LAKE) {
            if (Double.isFinite(eq[0])) {
                int solidTop = (int) Math.ceil(hL) - 1;
                int lakeTop = Math.min(62, (int) Math.ceil(eq[0]) - 1);
                if (lakeTop > solidTop) return true;
            }
            return com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                || (!coarse && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 1.5);
        }
        return true;
    }

    private static ClimateZone climateZoneInternal(double x, double z, int oxHint, double hKnown, boolean coarse, double mhKnown) {
        double sm0 = smoothedHeight(x, z);
        double hL = Double.isNaN(hKnown)
            ? (coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x, z) : com.wegener.erosion.MacroErosion.finalHeight(x, z))
            : hKnown;
        double mh = Double.isNaN(mhKnown) ? MacroTerrain.height(x, z) : mhKnown;
        // 0080y 三角洲湿地：优先判红树/沼泽及 4 格无根缓冲航道（不因平滑场偏高而在陡岸三角洲跳过）
        if (hL >= 60.0 && hL < 67.0 && sm0 < 95.0 && com.wegener.erosion.MacroErosion.deltaU(x, z) < 1.0
                && (hL > 62.0 || !com.wegener.hydro.MacroHydro.inlandSea(x, z) || isWetInlandSubSea(x, z, hL, coarse))) {
            double td = temperatureAtHeight(x, z, hL);
            if (inMangroveClearChannel(x, z, 4.0, coarse)) {
                if (hL <= 62.0) {
                    if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) {
                        return riverTemperatureAtHeight(x, z, hL) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                    }
                    boolean riverOrCreekWet = com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                        || (!coarse && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 1.5);
                    boolean actualWaterway = riverOrCreekWet
                        || (!coarse && com.wegener.erosion.MacroErosion.inDeltaWaterwayBuffer(x, z, 0.0)
                            && com.wegener.erosion.CoastalDynamics.infoInto(x, z, hMemo(requireState().epoch).cd15)[0] <= 0.35);
                    if (!actualWaterway || mh < 61.2) {
                        ClimateZone oz = ClimateZone.ocean(td, Math.min(sm0, mh));
                        return oz == ClimateZone.WARM_OCEAN ? ClimateZone.LUKEWARM_OCEAN : oz;
                    }
                    return riverTemperatureAtHeight(x, z, hL) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                }
                if (td >= 3) return ClimateZone.SWAMP;
            } else if (hL > 62.0 && hL <= 66.5) {
                if (td >= 20) return ClimateZone.MANGROVE_SWAMP;
                if (td >= 3) return ClimateZone.SWAMP;
            }
        }
        boolean skipShore = false;
        // 0080t/陡崖海脚修复：真海水（hL <= 62）不再受 sm0 < 72 限制，干涸/露出内陆盆地归陆地分类
        if (hL <= 62.0) {
            if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) {
                if (isWetInlandSubSea(x, z, hL, coarse)) {
                    return riverTemperatureAtHeight(x, z, hL) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                }
            } else {
                double td = temperatureAtHeight(x, z, hL);
                // 河口盐水楔动量锋面（Salt Wedge）：深槽中心轴淡水前推更远（mh≥60.4），两岸浅水盐水回楔（mh≈62.6），消除 32m 直角水色阶梯
                if (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)) {
                    double[] cg = com.wegener.hydro.MacroHydro.channelGeom(x, z);
                    double saltThresh = 62.6;
                    if (cg != null && cg[4] < 0.5 && cg[1] > 1.0) {
                        double axF = Math.min(1.0, cg[0] / Math.max(1.5, cg[1]));
                        saltThresh = 60.4 + 2.2 * axF * axF;
                    }
                    if (mh >= saltThresh) {
                        return riverTemperatureAtHeight(x, z, hL) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                    }
                } else if (!coarse && mh >= 62.6 && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 1.5) {
                    return riverTemperatureAtHeight(x, z, hL) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                }
                // 障壁岛/沙嘴围蔽泻湖生态归类（热带湿润红树林、温带沼泽、干旱/寒带保持泻湖明水），杜绝封闭泻湖刷出珊瑚/巨藻或干旱沙漠红树
                double lagW = coarse
                    ? com.wegener.erosion.CoastalDynamics.lagoonWeightCoarse(x, z)
                    : com.wegener.erosion.CoastalDynamics.lagoonWeight(x, z);
                if (lagW >= 0.35) {
                    double pLag = precipitation(x, z);
                    if (td >= 18.0 && pLag >= 0.30) return ClimateZone.MANGROVE_SWAMP;
                    if (td >= 3.0 && pLag >= 0.22) return ClimateZone.SWAMP;
                    return riverTemperatureAtHeight(x, z, hL) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                }
                // MacroTerrain 原为陆地（mh > 63）且未连通 32m 开阔海、非海蚀岸波切台的后置低洼口袋，归类为沿岸湿地/淡咸水而非开阔 OCEAN
                if (mh > 63.0 && !com.wegener.hydro.MacroHydro.isOpenOceanAt(x, z)) {
                    double[] cdLag = coarse
                        ? com.wegener.erosion.CoastalDynamics.infoCoarseInto(x, z, hMemo(requireState().epoch).cd15)
                        : com.wegener.erosion.CoastalDynamics.infoInto(x, z, hMemo(requireState().epoch).cd15);
                    if (cdLag[0] <= 0.35) {
                        double pLag = precipitation(x, z);
                        if (td >= 18.0 && pLag >= 0.30 && cdLag[2] + cdLag[1] + cdLag[4] > 0.15) return ClimateZone.MANGROVE_SWAMP;
                        if (td >= 3.0 && pLag >= 0.22 && cdLag[2] + cdLag[1] + cdLag[4] > 0.15) return ClimateZone.SWAMP;
                        return riverTemperatureAtHeight(x, z, hL) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                    }
                }
                boolean inlandFreshBypass = false;
                if (!coarse && mh >= 62.6) {
                    double fw = com.wegener.erosion.Drainage.surfaceWaterForBed(x, z, hL);
                    if (Double.isFinite(fw) && fw >= 62.5 && isVoxelSubmerged(hL, fw)) {
                        hL = fw;
                        inlandFreshBypass = true;
                        skipShore = true;
                    } else if (com.wegener.erosion.MacroErosion.karstSinkholeInfo(x, z) != null) {
                        hL = Math.max(hL, mh);
                        inlandFreshBypass = true;
                        skipShore = true;
                    }
                }
                if (!inlandFreshBypass) {
                    double hOcean = Math.min(sm0, mh);
                    ClimateZone oz = classifyOceanAt(x, z, td, hOcean);
                    if (oz == ClimateZone.WARM_OCEAN
                            && (com.wegener.erosion.MacroErosion.deltaU(x, z) < 1.15
                                || com.wegener.erosion.CoastalDynamics.sedimentPlumeWeight(x, z) >= 0.25)) {
                        return ClimateZone.LUKEWARM_OCEAN;
                    }
                    if (oz == ClimateZone.KELP_FOREST_OCEAN
                            && (com.wegener.erosion.MacroErosion.deltaU(x, z) < 1.15
                                || com.wegener.erosion.CoastalDynamics.sedimentPlumeWeight(x, z) >= 0.25)) {
                        return ClimateZone.ocean(td, hOcean);
                    }
                    return oz;
                }
            }
        }
        if (!skipShore && sm0 < 72.0 && hL >= 64.2 && isIsolatedOceanIsland(x, z)) return ClimateZone.MUSHROOM_FIELDS;
        double[] cd = null;
        double shoreTop = sm0 < 72.0 ? 64.2 : SHORE_TOP;
        boolean nearMacroSea = sm0 < 72.0;
        if (!skipShore && hL < 210.0 && hL > 62.0) {
            double[] cdBuf = hMemo(requireState().epoch).cd15;
            cd = coarse
                ? com.wegener.erosion.CoastalDynamics.infoCoarseInto(x, z, cdBuf)
                : com.wegener.erosion.CoastalDynamics.infoInto(x, z, cdBuf);
            if (cd[0] > 0.35) {
                shoreTop = Math.max(shoreTop, 210.0);
                nearMacroSea = true;
            } else if (cd[5] <= 38.0 && Math.max(cd[1], Math.max(cd[2], cd[3])) > 0.25) {
                shoreTop = Math.max(shoreTop, 74.0);
                nearMacroSea = true;
            } else if (cd[5] <= 38.0 && cd[4] > 0.35) {
                shoreTop = Math.max(shoreTop, 65.5);
                nearMacroSea = true;
            } else if (cd.length >= 14 && (cd[12] > 0.08 || cd[13] > 0.15)) {
                shoreTop = Math.max(shoreTop, 70.0);
                nearMacroSea = true;
            }
            if (hL <= 69.0 && com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x, z) > 0.22) {
                shoreTop = Math.max(shoreTop, 69.0);
                nearMacroSea = true;
            }
        }
        if (!skipShore && hL < shoreTop) {
            double preDSea = Double.NaN;
            if (!nearMacroSea) {
                preDSea = approxSeaDistance(x, z, mh);
                nearMacroSea = preDSea <= SHORE_REACH;
            }
            if (nearMacroSea) {
                ClimateZone sh = shore(x, z, hL, mh, cd, preDSea, coarse);
                if (sh != null) return sh;
            }
        }
        if (sm0 < 72.0) {
            sm0 = Math.max(sm0, 66.0);
        }
        // 0085 气温与热力特征已统一由 temperatureAtHeight / tempAndPrecip 给出（含高原质量增温与焚风）
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double[] tp = m.tpFast;
        tempAndPrecip(x, z, hL, tp);
        double gLat = geoLat01(latitude01(z));
        double amp = seasonalAmplitudeFrom(clamp01(gLat - 0.85 * m.co[8]), m.co[3]);
        double pSumMm = m.cell5[2], pWinMm = m.cell5[3];
        double coastMon = m.co[2];
        double t = tp[0];

        double steep = 0;
        for (int d = 0; d < 4; d++) {
            double dx = d == 0 ? CELL : d == 1 ? -CELL : 0;
            double dz = d == 2 ? CELL : d == 3 ? -CELL : 0;
            steep = Math.max(steep, Math.abs(sm0 - heightBilinear(st, m, x + dx, z + dz)));
        }
        double p = tp[1];
        // 亚格土壤/局地微扰代理：控制在 ≤ ±0.6 °C / ±0.025 P，防止绝对平坦内陆出现直尺切线
        long s = st.seed;
        t += 0.6 * valueNoise(s ^ 0xC13F1L, x, z, 600);
        p += 0.025 * valueNoise(s ^ 0xC13F2L, x, z, 760);
        // 绿洲带、大河冲积廊道地下水增湿与柔和热容缓冲、大型湿湖调温与下风向羽流（Wave 4E/4H 统一水体微气候前向层）
        double prox = com.wegener.hydro.MacroHydro.perennialRiverProximity(x, z);
        double pPreOasis = p;
        double[] wb = m.wbOut;
        wb[0] = t;
        wb[1] = p;
        wb[2] = amp;
        wb[3] = pSumMm;
        wb[4] = pWinMm;
        applyWaterBodyMicroclimate(m, x, z, hL, wb, coarse);
        t = wb[0];
        p = wb[1];
        amp = wb[2];
        pSumMm = wb[3];
        pWinMm = wb[4];
        // 0081c 局部小气候（地形位置/坡向、离水远近、土壤与岩性）：只改群系选择用的 t/p/区系变体，不进气温/降水场（水系不变）
        double[] mc = m.mcOut;
        microclimateInto(x, z, prox, pPreOasis, t, coarse, mh, m.ts3, mc);
        double slopeL = mc[4];   // 本地坡度用小气候里已算的梯度（起伏层 + 宏观面）——原另取 4 点最终面，冷启动群系 3→17 ms/chunk
        t += mc[0];
        p = Math.max(0.02, Math.min(1.0, p + mc[1]));
        double vMicro = clamp01(regionVariant(x, z) + mc[2]);
        // 0.5.0 地理成因大泽湿地：仅在水文耦合的 GreatMarshes 盆地（含奥卡万戈/苏德暖干内流绿洲大泽 4–31.5 °C）
        // 或真实入湖冲积三角洲触发，优先于河漫滩沼泽，避免湿润入湖河口三角洲被抢占为 SWAMP。
        double tClim = tp[0];
        double[] gmZone = com.wegener.erosion.MacroErosion.greatMarshInfo(x, z);
        if (gmZone != null && gmZone[0] >= 0.25 && tClim >= 3.5 && tClim <= 32.5 && t >= 4.0 && t <= 31.5 && hL >= 60.0 && hL <= 118.0) {
            return ClimateZone.GREAT_MARSH;
        }
        if (tClim >= 8.0 && tClim <= 28.0 && t >= 8.0 && t <= 28.0 && p >= 0.38
                && hL >= 62.2 && hL <= 98.0 && sm0 < 98.0 && slopeL < 0.16 && steep < 7.5) {
            double[] ldi = com.wegener.erosion.MacroErosion.lacustrineDeltaInfo(x, z);
            if (ldi != null && ldi[0] < 1.15 && hL >= ldi[1] - 0.8 && hL <= ldi[1] + 3.0
                    && isDeltaMarshHostLake(x, z, ldi[1])) {
                return ClimateZone.GREAT_MARSH;
            }
        }
        // 0080y 河漫滩湿地：湿润温暖、低平（本地高程 <=76 且坡度 <0.14）的低地河边（河宽 2 倍以内）判沼泽，按 λ300 噪声成片
        if (prox < 2 && sm0 < 76 && hL <= 76.0 && steep < 5 && slopeL < 0.14 && p >= 0.55 && t >= 6 && t <= 24
                && valueNoise(s ^ 0xC13F9L, x, z, 300) > 0.0) {
            return ClimateZone.SWAMP;
        }
        // 老年牛轭沼泽半淤浅滩及两端淤塞古河道凹槽：内陆淡水牛轭统一归 SWAMP，仅热带潮间海岸带才归红树林
        if (t >= 4 && p >= 0.36 && oxHint == 2) {
            if (t >= 23 && p >= 0.50 && vMicro > 0.45 && hL <= 66.0
                    && !com.wegener.hydro.MacroHydro.inlandSea(x, z) && isNearCoastFast(x, z)) {
                return ClimateZone.MANGROVE_SWAMP;
            }
            return ClimateZone.SWAMP;
        }
        // 0085 / 阶段 2 竹林斑块：向东岸季风湿热低山（coastMon>0.12）或对应区系（vMicro>0.58）收敛；局部斑块仍记②
        if (t >= 16 && t <= 28 && p >= 0.64 && hL >= 68 && hL < 165
                && (vMicro > 0.58 || coastMon > 0.12)
                && valueNoise(s ^ 0xBA4B0L, x, z, 280) > 0.42) return ClimateZone.BAMBOO_JUNGLE;
        // 0088 恶地省（统一由 FastScape Stage-1 3D 地层峡谷演化驱动，见 Relief.badlands；零 Stage-2 瓦片风暴）：
        // 高海拔湿润平帽岩台顶=wooded_badlands，陡切峡谷壁/窄分水岭石林刃脊=eroded_badlands，宽缓红砂谷底与阶地=badlands（原版丑柱由 Mixin 屏蔽）
        if (hL < 220) {
            double bw = com.wegener.terrain.Relief.badlands(x, z);
            if (bw > 0.5) {
                double[] fs4 = m.fs4;
                boolean hasFs = com.wegener.erosion.MountainFastScape.sampleMacroDissectionInto(x, z, fs4);
                double fsInc = hasFs ? Math.max(0.0, -fs4[0]) : 0.0;
                double fsSlC = hasFs ? fs4[1] : 0.0;
                double fsLocalRelief = hasFs ? fs4[3] : 0.0;
                boolean outerWoodedRim = bw < 0.68 && p >= 0.165 && hL >= 84.0 && slopeL < 0.26 && fsSlC < 0.17;
                boolean highMesaMoisture = (p >= 0.140 && hL >= 84.0) || (p >= 0.095 && hL >= 98.0);
                if (outerWoodedRim || (highMesaMoisture && slopeL < 0.28 && fsSlC < 0.18 && fsInc < 24.0
                        && valueNoise(s ^ 0xBAD2L, x, z, 300) > -0.20)) {
                    return ClimateZone.WOODED_BADLANDS;
                }
                double incDepth = com.wegener.terrain.Relief.dissectionIndex(x, z);
                boolean finOrWall = slopeL > 0.34
                    || fsSlC > 0.165
                    || (fsLocalRelief >= 32.0 && fsSlC >= 0.125)
                    || (mc[3] < -0.25 && incDepth >= 24.0 && fsSlC >= 0.11);
                if (finOrWall) {
                    return ClimateZone.ERODED_BADLANDS;
                }
                return ClimateZone.BADLANDS;
            }
            if (bw > 0.20 && p < 0.30 && t >= 11.5) {
                ClimateZone baseZ = classifyFullAt(t, p, sm0, Math.min(1, steep / 120), vMicro, mc[3], hL, slopeL, amp, gLat, pSumMm, pWinMm);
                if (baseZ == ClimateZone.BIRCH_FOREST || baseZ == ClimateZone.OLD_GROWTH_BIRCH_FOREST
                        || baseZ == ClimateZone.FOREST || baseZ == ClimateZone.FLOWER_FOREST || baseZ == ClimateZone.DARK_FOREST) {
                    if (bw > 0.36 && hL >= 86.0 && slopeL < 0.25 && p >= 0.17) {
                        return ClimateZone.WOODED_BADLANDS;
                    }
                    return t >= 14.5 ? ClimateZone.SAVANNA : ClimateZone.TEMPERATE_STEPPE;
                }
                return baseZ;
            }
        }
        double dtw = Double.NaN;
        if (hL <= 104.0 && slopeL < 0.18 && p >= 0.44
                && ((hL <= 76.0 && p >= 0.56 && slopeL < 0.14 && steep < 7.5 && t >= 7.5 && t <= 24.5)
                    || (t >= -2.5 && t <= 7.5))) {
            dtw = com.wegener.hydro.MacroGroundwater.depthToWaterTable(x, z, hL);
        }
        return classifyFullAt(t, p, sm0, Math.min(1, steep / 120), vMicro, mc[3], hL, slopeL, amp, gLat, pSumMm, pWinMm, dtw);
    }

    /**
     * Wave 4H: 统一只读前向水体微气候修正（严格单向，绝不回流 Stage-2/3 降水与径流计算）：
     * <ol>
     *   <li>常流河冲积廊道地下水增湿（物理离岸 18..96 格 × 低阶地高差门控 h - riverLv <= 6..12 格，不爬陡崖）与柔和热容缓冲（大河 Δamp <= -1.8°C）；</li>
     *   <li>大型湿湖近岸热容缓冲（Δamp <= -4.0°C）与盛行风下风向 150..800 格水汽羽流（带离岸凝结滞后，保护紧岸盐滩）。</li>
     * </ol>
     * inOut5 = {t, p, amp, pSumMm, pWinMm}。
     */
    private static void applyWaterBodyMicroclimate(HMemo m, double x, double z, double hSurf,
                                                   double[] inOut5, boolean coarse) {
        if (!com.wegener.hydro.MacroHydro.isBound()) return;
        double t = inOut5[0];
        double p = inOut5[1];
        double amp = inOut5[2];
        double pSumMm = inOut5[3];
        double pWinMm = inOut5[4];

        // 1) 常流河冲积廊道：低阶地高差门控 + 物理离岸距离 + 规模缩放（修复温凉半干旱大河 prox 截断问题并增补柔和热容缓冲）
        double[] rv = m.rivMc;
        if (com.wegener.hydro.MacroHydro.riverMicroclimateAt(x, z, hSurf, rv)) {
            double edgeDist = rv[0];
            double rivScale = rv[2];
            double rivLv = rv[3];
            double dh = Math.max(0.0, hSurf - rivLv);
            double maxDh = 6.0 + 6.0 * rivScale;
            double elevW = 1.0 - smooth01((dh - 2.0) / Math.max(2.0, maxDh - 2.0));
            if (elevW > 1e-4) {
                double humidReach = 18.0 + 78.0 * rivScale;
                if (edgeDist < humidReach && p < 0.56) {
                    double distW = 1.0 - smooth01(edgeDist / humidReach);
                    double ripW = distW * elevW;
                    double warmOasis = sstep(11.0, 16.5, t);
                    double coolRiparian = sstep(0.5, 3.0, t) * (1.0 - warmOasis);
                    double add = warmOasis * (0.20 + 0.06 * rivScale) * ripW
                               + coolRiparian * (0.06 + 0.12 * rivScale) * ripW;
                    double cap = 0.26 + 0.14 * rivScale + 0.18 * Math.max(warmOasis, sstep(0.24, 0.32, p));
                    if (add > 0.0 && p < cap) {
                        double dpRiv = Math.min(cap - p, add);
                        p += dpRiv;
                        pSumMm += 220.0 * dpRiv;
                        pWinMm += 160.0 * dpRiv;
                    }
                }
                if (rivScale > 0.05) {
                    double thermReach = 12.0 + 48.0 * rivScale;
                    if (edgeDist < thermReach) {
                        double thermW = rivScale * (1.0 - smooth01(edgeDist / thermReach)) * elevW;
                        amp = Math.max(2.0, amp - 1.8 * thermW);
                        t += thermW * (0.55 * smooth01((6.0 - t) / 14.0) - 0.50 * smooth01((t - 22.0) / 10.0));
                    }
                }
            }
        }

        // 2) 大型湿湖热容调温 + 下风向水汽羽流
        if (!coarse) {
            double[] lkMc = m.lkMc;
            if (com.wegener.hydro.MacroHydro.lakeMicroclimateAt(x, z, m.co[4], m.co[5], m.co[6], m.co[7], lkMc)) {
                double shoreW = lkMc[0];
                if (shoreW > 1e-4) {
                    amp = Math.max(2.0, amp - 4.0 * shoreW);
                    t += shoreW * (1.25 * smooth01((6.0 - t) / 14.0) - 1.15 * smooth01((t - 22.0) / 10.0));
                }
                double tLakeSum = t + 0.85 * amp;
                double tLakeWin = t - 0.85 * amp;
                double evapSum = smooth01((tLakeSum + 2.0) / 14.0);
                double evapWin = smooth01((tLakeWin + 6.0) / 14.0);
                double sumPl = lkMc[1] * evapSum;
                double winPl = lkMc[2] * evapWin;
                if (sumPl > 1e-4 || winPl > 1e-4) {
                    pSumMm += 170.0 * sumPl;
                    pWinMm += 190.0 * winPl;
                    double dpLake = Math.min(0.16, 0.08 * sumPl + 0.09 * winPl);
                    p = Math.min(1.0, p + dpLake);
                }
            }
        }

        inOut5[0] = t;
        inOut5[1] = p;
        inOut5[2] = amp;
        inOut5[3] = pSumMm;
        inOut5[4] = pWinMm;
    }

    /**
     * Wave 4H: 公开只读前向局地微气候统一接口（供地质锤 HUD、/wegener info、树木/植被生态共用，与群系分类同源）：
     * out5 = {tLocal(°C), pLocal(0..1), ampLocal(°C), pSumMmLocal, pWinMmLocal}。
     */
    public static void localClimateAt(double x, double z, double hSurf, double[] out5) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double[] tp = m.tpFast;
        tempAndPrecip(x, z, hSurf, tp);
        double gLat = geoLat01(latitude01(z));
        double amp = seasonalAmplitudeFrom(clamp01(gLat - 0.85 * m.co[8]), m.co[3]);
        out5[0] = tp[0];
        out5[1] = tp[1];
        out5[2] = amp;
        out5[3] = m.cell5[2];
        out5[4] = m.cell5[3];
        applyWaterBodyMicroclimate(m, x, z, hSurf, out5, false);
    }

    /**
     * 与 {@link #classifyInternal} 同源的只读群系生态气候指标（零堆分配、不改写任何阶段状态），
     * 供树木生态过渡带（如温带红杉林缘）与 DH 远景树冠连续调制共用：
     * out8 = {tEff(°C), pEff(0..1), amp(°C), fSum(0..1), vMicro(0..1), topo, slopeL, steepN}。
     */
    public static void biomeClimateAt(double x, double z, double hSurf, boolean coarse, double[] out8) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double mh = MacroTerrain.height(x, z);
        double hL = Double.isNaN(hSurf) ? mh : hSurf;
        double sm0 = smoothedHeight(x, z);
        if (sm0 < 72.0) {
            sm0 = Math.max(sm0, 66.0);
        }
        double[] tp = m.tpFast;
        tempAndPrecip(x, z, hL, tp);
        double gLat = geoLat01(latitude01(z));
        double amp = seasonalAmplitudeFrom(clamp01(gLat - 0.85 * m.co[8]), m.co[3]);
        double pSumMm = m.cell5[2], pWinMm = m.cell5[3];
        double steep = 0.0;
        for (int d = 0; d < 4; d++) {
            double dx = d == 0 ? CELL : d == 1 ? -CELL : 0.0;
            double dz = d == 2 ? CELL : d == 3 ? -CELL : 0.0;
            steep = Math.max(steep, Math.abs(sm0 - heightBilinear(st, m, x + dx, z + dz)));
        }
        long s = st.seed;
        double t = tp[0] + 0.6 * valueNoise(s ^ 0xC13F1L, x, z, 600);
        double p = tp[1] + 0.025 * valueNoise(s ^ 0xC13F2L, x, z, 760);
        double prox = com.wegener.hydro.MacroHydro.perennialRiverProximity(x, z);
        double pPreOasis = p;
        double[] wb = m.wbOut;
        wb[0] = t;
        wb[1] = p;
        wb[2] = amp;
        wb[3] = pSumMm;
        wb[4] = pWinMm;
        applyWaterBodyMicroclimate(m, x, z, hL, wb, coarse);
        t = wb[0];
        p = wb[1];
        amp = wb[2];
        pSumMm = wb[3];
        pWinMm = wb[4];
        double[] mc = m.mcOut;
        microclimateInto(x, z, prox, pPreOasis, t, coarse, mh, m.ts3, mc);
        t += mc[0];
        p = Math.max(0.02, Math.min(1.0, p + mc[1]));
        double vMicro = clamp01(regionVariant(x, z) + mc[2]);
        double fSum = pSumMm / Math.max(1.0, pSumMm + pWinMm);
        out8[0] = t;
        out8[1] = p;
        out8[2] = amp;
        out8[3] = fSum;
        out8[4] = vMicro;
        out8[5] = mc[3];
        out8[6] = mc[4];
        out8[7] = Math.min(1.0, steep / 120.0);
    }

    /** 局地微气候年均温（含大河与大湖调温效应，只读前向，绝不用于 Stage-2/3 回流）。 */
    public static double localTemperature(double x, double z, double hSurf) {
        State st = requireState();
        double[] out = hMemo(st.epoch).wbOut;
        localClimateAt(x, z, hSurf, out);
        return out[0];
    }

    /** 局地微气候有效湿润度（含大河冲积廊道与大湖下风向羽流，只读前向，绝不用于 Stage-2/3 回流）。 */
    public static double localPrecipitation(double x, double z, double hSurf) {
        State st = requireState();
        double[] out = hMemo(st.epoch).wbOut;
        localClimateAt(x, z, hSurf, out);
        return out[1];
    }

    /** 局地微气候年较差（含大河与大湖热容缓冲，只读前向）。 */
    public static double localSeasonalAmplitude(double x, double z, double hSurf) {
        State st = requireState();
        double[] out = hMemo(st.epoch).wbOut;
        localClimateAt(x, z, hSurf, out);
        return out[2];
    }

    /**
     * 四季瞬时微气候统一接口（只读、零堆分配、不回流任何世界生成阶段）：
     * 基于 {@link #localClimateAt} 与 {@link WegenerSeasonMath} 计算给定北半球年相位 {@code northYearFrac ∈ [0, 1)} 下的实时状态：
     * {@code out6 = {tInstant(°C), pInstantNorm(0..1), pInstantMm, tMeanLocal(°C), ampLocal(°C), hemBlend(-1..+1)}}。
     */
    public static void instantClimateAt(double x, double z, double hSurf, double northYearFrac, double[] out6) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double[] lc = m.wbOut;
        localClimateAt(x, z, hSurf, lc);
        double tMean = lc[0];
        double amp = lc[2];
        double pSumMm = lc[3];
        double pWinMm = lc[4];
        double cont = m.co[3];
        double hem = hemisphereBlend(z);
        double tInst = WegenerSeasonMath.instantTemperature(tMean, amp, northYearFrac, hem, cont);
        double pInstMm = WegenerSeasonMath.instantPrecipMm(pSumMm, pWinMm, northYearFrac, hem);
        double pInstNorm = WegenerSeasonMath.precipMmToNorm(pInstMm);
        out6[0] = tInst;
        out6[1] = pInstNorm;
        out6[2] = pInstMm;
        out6[3] = tMean;
        out6[4] = amp;
        out6[5] = hem;
    }

    /** 四季瞬时河湖水温（°C；在静态 {@link #riverTemperatureAtHeight} 基础上叠加高热容平滑衰减的实时季节谐波）。 */
    public static double instantRiverTemperatureAtHeight(double x, double z, double hSurf, double northYearFrac) {
        double baseRiv = riverTemperatureAtHeight(x, z, hSurf);
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        coastInto(x, z, m.co);
        double gEff = clamp01(geoLat01(latitude01(z)) - 0.85 * m.co[8]);
        double amp = seasonalAmplitudeFrom(gEff, m.co[3]);
        // 河湖水体热容高于陆表土壤：季节变幅柔和 0.82×、热力滞后略增（按偏海相大陆度下移 0.25）
        double waterCont = Math.max(0.0, m.co[3] - 0.25);
        double hem = hemisphereBlend(z);
        return baseRiv + 0.82 * amp * WegenerSeasonMath.thermalWave(northYearFrac, hem, waterCont);
    }

    /** 100% 无水文的孤立远洋微岛预筛（供 {@code findClosest} 搜索蘑菇岛使用）。 */
    public static boolean isIsolatedOceanIslandNoHydro(double x, double z) {
        return isIsolatedOceanIsland(x, z, false);
    }

    /** 纯宏观 256 格单元中心判定是否为蘑菇岛孤岛候选，供快速定位器跨数万格极速扫描。 */
    public static boolean isMushroomIslandCenterCell(int mcx, int mcz) {
        if (hash01(seed() ^ 0x4D555348L, mcx, mcz) >= 0.20) return false;
        if (cellHeight(mcx, mcz) < 63.0) return false;
        int innerLand = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                double ch = cellHeight(mcx + dx, mcz + dz);
                if (ch >= 62.5) {
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2) return false;
                    innerLand++;
                    if (innerLand > 3) return false;
                }
            }
        }
        double cx = (mcx + 0.5) * CELL, cz = (mcz + 0.5) * CELL;
        if (temperatureAtHeight(cx, cz, 63.0) < 4.0) return false;
        return !MacroTerrain.activeVolcanoWithin(cx, cz, 500.0);
    }

    /** 疏林恶地树冠斑块噪声（与 {@code classifyInternal} 同源，供定位预筛使用）。 */
    public static double woodedBadlandsNoise(double x, double z) {
        return valueNoise(requireState().seed ^ 0xBAD2L, x, z, 300);
    }

    /** 河漫滩沼泽成片噪声（与 {@code classifyInternal} 同源，供定位预筛使用）。 */
    public static double floodplainSwampNoise(double x, double z) {
        return valueNoise(requireState().seed ^ 0xC13F9L, x, z, 300);
    }

    /**
     * 识别远离大陆与活跃火山的孤立远洋微岛（极罕见），用于极低比例放置原版蘑菇岛，补齐主世界全群系清单。
     */
    static boolean isIsolatedOceanIsland(double x, double z) {
        return isIsolatedOceanIsland(x, z, true);
    }

    private static boolean isIsolatedOceanIsland(double x, double z, boolean checkInlandSea) {
        int cx = cellX(x), cz = cellZ(z);
        int mcx = cx, mcz = cz;
        double maxH = -Double.MAX_VALUE;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                double ch = cellHeight(cx + dx, cz + dz);
                if (ch > maxH) {
                    maxH = ch;
                    mcx = cx + dx;
                    mcz = cz + dz;
                }
            }
        }
        if (maxH < 63.0) return false;
        int innerLand = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                double ch = cellHeight(mcx + dx, mcz + dz);
                if (ch >= 62.5) {
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2) return false;
                    innerLand++;
                    if (innerLand > 3) return false;
                }
            }
        }
        if (hash01(seed() ^ 0x4D555348L, mcx, mcz) >= 0.20) return false;
        if (temperatureAtHeight(x, z, 63.0) < 4.0) return false;
        if (checkInlandSea && com.wegener.hydro.MacroHydro.inlandSea(x, z)) return false;
        return !MacroTerrain.activeVolcanoWithin(x, z, 500.0);
    }

    /**
     * 一次查询同时返回列地表群系与地下洞穴元数据，避免 WegenerBiomeSource 重复求值 MacroErosion.finalHeight。
     */
    public static Object[] columnSpec(double x, double z) {
        double hSurf = com.wegener.erosion.MacroErosion.finalHeight(x, z);
        return new Object[] {classify(x, z, hSurf), caveSpecForHeight(x, z, hSurf)};
    }

    /**
     * 计算 (x, z) 列的地下洞穴群系分层元数据（与地表地质/气候同源，离线可测）：
     * 返回 {caveKind(0=无,1=繁茂,2=溶洞), caveMaxQuartY, deepDarkMaxQuartY}。
     */
    public static int[] caveSpec(double x, double z) {
        return caveSpecForHeight(x, z, com.wegener.erosion.MacroErosion.finalHeight(x, z));
    }

    public static int[] caveSpecForHeight(double x, double z, double hSurf) {
        if (hSurf < 58.0 || MacroTerrain.inActiveVolcanoCore(x, z)) {
            return new int[] {0, Integer.MIN_VALUE, Integer.MIN_VALUE};
        }
        int caveMaxQ = Math.floorDiv((int) Math.floor(hSurf) - 20, 4);
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        double mtn = g[0], temp = g[5], precip = g[6], basement = g[12], carb = g[15];

        int deepMaxQ = Integer.MIN_VALUE;
        if (hSurf >= 126.0
                && !MacroTerrain.inActiveCalderaMagma(x, z)
                && ((basement >= 0.72 && g[1] >= 0.65) || mtn >= 52.0)) {
            deepMaxQ = -1;   // y <= -1（厚结晶克拉通/造山带深根下方，距地表 >=127 格）
        }

        int caveKind = 0;
        if (carb >= 0.36 && precip >= 0.14) {
            caveKind = 2;    // 溶洞：成熟碳酸盐喀斯特区（须有足够渗流水源）
        } else if (hSurf >= 63.0 && precip >= 0.54 && temp >= 6.0) {
            caveKind = 1;    // 繁茂洞穴：湿暖高补给渗透带中浅层地下
        } else if (carb >= 0.28 && precip >= 0.10 && hSurf >= 72.0) {
            caveKind = 2;    // 溶洞：半干旱高地/次级碳酸盐灰岩区
        }
        return new int[] {caveKind, caveMaxQ, deepMaxQ};
    }

    /**
     * 0081c 局部小气候 {Δt °C, Δp, Δ区系变体}。用户"难道说同湿度只有一种生态群系出现吗？地球中也存在有非常多的局部小气候吧"：
     * 实测雪原/雪林/针叶林连片等效直径 2300–3600 格，同一气候里整片同一群系。按地球上决定局部植被的因素在相邻群系间切换：
     * <ul>
     *   <li>地形位置：起伏层值当相对高低（洼地/谷底 = 负）——洼地湿、冷空气沉积（Δt −0.8、Δp +0.10）；山脊风大偏干（Δt −0.4、Δp −0.10）；</li>
     *   <li>坡向：起伏层 + 宏观面合成坡度，向赤道坡暖干（≤ +1.8 °C、−0.05），向极地坡冷湿（相位随种子，向极方向按纬度三角波求）；</li>
     *   <li>离水远近：河道归一距离 &lt;3、溪 30 格内、小湖 rho &lt;2.5 → 河岸/湖滨湿（≤ +0.15）；</li>
     *   <li>土壤与岩性：克拉通结晶岩土层薄偏干（−0.07×克拉通），沉积盆地土层深偏湿（+0.04×沉积）；区系变体随岩性与地形位置偏移
     *       （地盾偏松林/老龄林一侧、深土偏另一侧），选同色系内的兄弟群系。</li>
     * </ul>
     * 都是连续场（起伏层 λ~150、岩性 64 格网格插值），切换成百格级斑块，不出椒盐（D7）。
     */
    static double[] microclimate(double x, double z, double prox, double baseP, double baseT) {
        return microclimate(x, z, prox, baseP, baseT, false);
    }

    /**
     * 物理地形位置指数（TPI）与局地坡度（0.9.0 世界对齐 16m 网格无锁 2 代分块缓存 + 双线性插值，100% P6 序无关）：
     * 低地（h<=104）沿用中尺度基岩起伏 + 宏观面梯度；山地（h>104，随 sstep(104,148,h) 平滑入场）
     * 叠加真实 MacroTerrain.height 64 格 TPI 与坡度包络，使冰封山峰/尖峭山峰/裸岩峰严格锚定真实山脊角峰。
     * out3 = {k ∈ [-1,1], slope, gzMacroForAspect}
     */
    private static void topoAndSlopeInto(double x, double z, double h, boolean coarse, double[] out3) {
        if (!(x >= -2e8 && x <= 2e8 && z >= -2e8 && z <= 2e8)) {
            evalTopoAndSlopeExact(x, z, h, coarse, out3);
            return;
        }
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double fx = x * (1.0 / TOPO16_STEP), fz = z * (1.0 / TOPO16_STEP);
        int gx = (int) Math.floor(fx), gz = (int) Math.floor(fz);
        double tx = fx - gx, tz = fz - gz;
        int tileX = gx >> 3, tileZ = gz >> 3;
        Topo16Tile t00 = getTopo16Tile(st, m, tileX, tileZ);
        double[] n00 = topo16Node(t00, gx, gz, coarse);
        if (tx == 0.0 && tz == 0.0) {
            out3[0] = n00[0];
            out3[1] = n00[1];
            out3[2] = n00[2];
            return;
        }
        int lx = gx & 7, lz = gz & 7;
        if (tz == 0.0) {
            Topo16Tile t10 = (lx < 7) ? t00 : getTopo16Tile(st, m, tileX + 1, tileZ);
            double[] n10 = topo16Node(t10, gx + 1, gz, coarse);
            out3[0] = n00[0] + (n10[0] - n00[0]) * tx;
            out3[1] = n00[1] + (n10[1] - n00[1]) * tx;
            out3[2] = n00[2] + (n10[2] - n00[2]) * tx;
            return;
        }
        if (tx == 0.0) {
            Topo16Tile t01 = (lz < 7) ? t00 : getTopo16Tile(st, m, tileX, tileZ + 1);
            double[] n01 = topo16Node(t01, gx, gz + 1, coarse);
            out3[0] = n00[0] + (n01[0] - n00[0]) * tz;
            out3[1] = n00[1] + (n01[1] - n00[1]) * tz;
            out3[2] = n00[2] + (n01[2] - n00[2]) * tz;
            return;
        }
        Topo16Tile t10 = (lx < 7) ? t00 : getTopo16Tile(st, m, tileX + 1, tileZ);
        Topo16Tile t01 = (lz < 7) ? t00 : getTopo16Tile(st, m, tileX, tileZ + 1);
        Topo16Tile t11 = (lx < 7 && lz < 7) ? t00
            : (lx < 7 ? t01 : (lz < 7 ? t10 : getTopo16Tile(st, m, tileX + 1, tileZ + 1)));
        double[] n10 = topo16Node(t10, gx + 1, gz, coarse);
        double[] n01 = topo16Node(t01, gx, gz + 1, coarse);
        double[] n11 = topo16Node(t11, gx + 1, gz + 1, coarse);
        for (int i = 0; i < 3; i++) {
            double v0 = n00[i] + (n10[i] - n00[i]) * tx;
            double v1 = n01[i] + (n11[i] - n01[i]) * tx;
            out3[i] = v0 + (v1 - v0) * tz;
        }
    }

    private static Topo16Tile getTopo16Tile(State st, HMemo m, int tx, int tz) {
        int slot = ((tx & 3) << 2) | (tz & 3);
        long key = (((long) tx) << 32) | (tz & 0xFFFFFFFFL);
        Topo16Tile t = m.topo16V[slot];
        if (t != null && m.topo16K[slot] == key) return t;
        t = st.topo16.getOrCreate(tx, tz);
        m.topo16K[slot] = key;
        m.topo16V[slot] = t;
        return t;
    }

    private static double[] topo16Node(Topo16Tile tile, int gx, int gz, boolean coarse) {
        int li = ((gz & 7) << 3) | (gx & 7);
        double[] cached = tile.nodes.get(li);
        if (cached != null) return cached;
        double nx = gx * (double) TOPO16_STEP;
        double nz = gz * (double) TOPO16_STEP;
        double nh = MacroTerrain.height(nx, nz);
        double[] fresh = new double[3];
        evalTopoAndSlopeExact(nx, nz, nh, coarse, fresh);
        if (tile.nodes.compareAndSet(li, null, fresh)) return fresh;
        double[] existing = tile.nodes.get(li);
        return existing != null ? existing : fresh;
    }

    private static void evalTopoAndSlopeExact(double x, double z, double h, boolean coarse, double[] out3) {
        double r0 = com.wegener.terrain.Relief.climateMesoAt(x, z, h, coarse);
        double gxMeso = (com.wegener.terrain.Relief.climateMesoAt(x + 12.0, z, h, coarse)
                       - com.wegener.terrain.Relief.climateMesoAt(x - 12.0, z, h, coarse)) / 24.0;
        double gzMeso = (com.wegener.terrain.Relief.climateMesoAt(x, z + 12.0, h, coarse)
                       - com.wegener.terrain.Relief.climateMesoAt(x, z - 12.0, h, coarse)) / 24.0;
        double gx = gxMeso + (MacroTerrain.heightMacro(x + 32.0, z) - MacroTerrain.heightMacro(x - 32.0, z)) / 64.0;
        double gz = gzMeso + (MacroTerrain.heightMacro(x, z + 32.0) - MacroTerrain.heightMacro(x, z - 32.0)) / 64.0;
        double slope = Math.sqrt(gx * gx + gz * gz);
        if (h > 104.0) {
            double alpW = sstep(104.0, 148.0, h);
            double hxP = MacroTerrain.height(x + 64.0, z);
            double hxM = MacroTerrain.height(x - 64.0, z);
            double hzP = MacroTerrain.height(x, z + 64.0);
            double hzM = MacroTerrain.height(x, z - 64.0);
            double tpi64 = h - 0.25 * (hxP + hxM + hzP + hzM);
            r0 += alpW * tpi64;
            double sxT = gxMeso + (hxP - hxM) / 128.0;
            double szT = gzMeso + (hzP - hzM) / 128.0;
            double slopeT = Math.sqrt(sxT * sxT + szT * szT);
            if (slopeT > slope) {
                slope += alpW * (slopeT - slope);
            }
        }
        out3[0] = Math.max(-1.0, Math.min(1.0, r0 / 12.0));
        out3[1] = slope;
        out3[2] = gz;
    }

    static double[] microclimate(double x, double z, double prox, double baseP, double baseT, boolean coarse) {
        double[] out = new double[6];
        microclimateInto(x, z, prox, baseP, baseT, coarse, MacroTerrain.height(x, z), new double[3], out);
        return out;
    }

    private static void microclimateInto(double x, double z, double prox, double baseP, double baseT,
                                         boolean coarse, double h, double[] ts, double[] out6) {
        topoAndSlopeInto(x, z, h, coarse, ts);
        double k = ts[0];
        boolean isDrySteppe = baseT >= 1.5 && baseT < 15.5 && baseP < 0.24;
        double vn = com.wegener.hydro.MacroHydro.valleyNorm(x, z);
        if (Double.isFinite(prox)) {
            if (isDrySteppe) {
                if (vn < 0.55) k = Math.min(k, -0.35 * (1.0 - vn / 0.55));
            } else if (vn < 0.65) {
                k = Math.min(k, -0.85 * (1.0 - vn / 0.65));             // 河谷底及下谷坡按洼地算，高谷壁与分水岭平滑回归地形起伏（消除 vn=1 处阶跃）
            }
        }
        double slope = ts[1];
        double gz = ts[2];
        double gLat = geoLat01(latitude01(z));
        double poleSign = poleSignZ(z);              // z 增大方向朝极地权重（赤道/极点平滑归零）
        double radFactor = clamp01((ebmSabs(gLat) - 55.0) / 190.0);
        double asp = Math.max(-1, Math.min(1, gz * poleSign * Math.sin(Math.PI * gLat) * radFactor / 0.35));  // 上坡朝极 = 坡面朝赤道 = 暖（受净吸收太阳辐射调制）
        double wet = 1.0 / 3.0;   // 保持与 ClimateZone 既有全域阈值标定一致的 +0.05 土壤基础湿度偏置
        double dc = coarse ? Double.POSITIVE_INFINITY : com.wegener.erosion.Drainage.creekEdgeDistance(x, z);
        if (isDrySteppe) {
            if (prox < 1.0) wet = Math.max(wet, 1.0 / 3.0 + 0.25 * (1.0 - prox));
            if (dc < 10.0) wet = Math.max(wet, 1.0 / 3.0 + 0.20 * (1.0 - dc / 10.0));
        } else {
            if (prox < 2.0) wet = Math.max(wet, 1.0 - prox / 3.0);
            if (dc < 30.0) wet = Math.max(wet, 1.0 - dc / 30.0);
        }
        double pr = coarse ? Double.POSITIVE_INFINITY : com.wegener.erosion.MacroErosion.pondRhoWithin(x, z, 2.5);
        if (pr < 2.5) wet = Math.max(wet, Math.min(1.0, (2.5 - pr) / 1.5));
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        double crat = g[1], sed = g[2];
        double dt = -0.7 * Math.max(0, -k) - 0.35 * Math.max(0, k) + 1.6 * asp;
        double soilScale = smooth01(baseP / 0.25);
        double dp = (0.05 - 0.07 * k - 0.04 * asp - 0.07 * crat + 0.04 * sed) * soilScale
                  + 0.15 * Math.max(0.0, wet - 1.0 / 3.0);
        double dv = 0.25 * (crat - 0.5 * sed) + 0.08 * k;
        out6[0] = dt;
        out6[1] = dp;
        out6[2] = dv;
        out6[3] = k;
        out6[4] = slope;
        out6[5] = pr;
    }

    /**
     * 0084 火山岩分布范围倍数（按方向）：用户"火山的周围的火山岩的分布太圆形了"——原按归一距离画正圆。现实里火山岩沿熔岩流成舌状向山下伸、
     * 火山灰偏向下风。倍数 = 1 + 轮廓起伏（2/3 次谐波 ±18%）+ 熔岩流舌（3–6 条，宽 ~0.14 弧度、长 +40–110%）+ 下风偏移（+25%）+ 小尺度参差（λ48）。
     * 活火山全幅、死火山减半（老熔岩流已被风化、植被覆盖）。
     */
    static double volcanicExtent(double[] vo, double x, double z, double q, boolean active) {
        long key = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
        double th = Math.atan2(z - vo[1], x - vo[0]);
        double e = 0.18 * Math.sin(2 * th + 6.283 * hash01(key, 11, 0)) + 0.10 * Math.sin(3 * th + 6.283 * hash01(key, 12, 0));
        int nf = 3 + (int) (4 * hash01(key, 13, 0));
        for (int k = 0; k < nf; k++) {
            // 流舌方向随距离左右摆（顺坡蜿蜒）、越往下越宽（熔岩流在缓坡上摊开）
            double phi = 6.283 * hash01(key, 14, k) + 0.35 * Math.sin(5 * q + 6.283 * hash01(key, 16, k)), len = 0.4 + 0.7 * hash01(key, 15, k);
            double dth = Math.atan2(Math.sin(th - phi), Math.cos(th - phi)), sg = 0.08 + 0.10 * q;
            e += len * Math.exp(-(dth * dth) / (2 * sg * sg));
        }
        double[] wind = windUpwindPublic(vo[1]);   // 上风方向 → 下风 = 反向
        e += 0.25 * Math.cos(th - Math.atan2(-wind[1], -wind[0]));
        e += 0.12 * valueNoise(key ^ 0x1A7AL, x, z, 48);
        double f = 1 + (active ? 1.0 : 0.5) * e;
        return Math.max(0.5, f);
    }

    /**
     * 0080t 岸带（实际高出海面 0–3 格、10 格内有海）：陡岸（±3 格内高差 > 2）石岸；否则按噪声（λ160）分沙滩 / 石岸 / 植被直到岸边，
     * 寒带沙滩换雪滩。真实海岸沙滩、砾石滩、岩岸、草木到岸交替出现，不是一圈均匀的沙。
     */
    /** 红树林无根航道缓冲判定：覆盖三角洲主/潮沟水道、大河河口与（精尺度下）入海溪流及两侧 buf 格岸缘。 */
    private static boolean inMangroveClearChannel(double x, double z, double buf, boolean coarse) {
        if (com.wegener.erosion.MacroErosion.inDeltaWaterwayBuffer(x, z, buf)) return true;
        double[] pr = com.wegener.hydro.MacroHydro.channelGeom(x, z);
        if (pr != null && pr[4] < 0.5 && pr[0] <= pr[1] + buf) return true;
        return !coarse && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= buf;
    }

    static final double SHORE_TOP = 68.5, SHORE_REACH = 24.0;

    /** 计算列到真淹没海床 (<=62.0，对应 solidTop<=61、y=62 存在海水) 的渐近距离（>24 返回 25.0）：先用 12/24 两圈早退，命中海后细化插值。 */
    private static double approxSeaDistance(double x, double z) {
        return approxSeaDistance(x, z, MacroTerrain.height(x, z));
    }

    private static double approxSeaDistance(double x, double z, double mh) {
        if (mh <= 62.0) return 0.5;
        boolean h24 = false, h12 = false;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25), c = Math.cos(a), s = Math.sin(a);
            if (!h12 && MacroTerrain.height(x + 12.0 * c, z + 12.0 * s) <= 62.0) { h12 = true; break; }
            if (MacroTerrain.height(x + 24.0 * c, z + 24.0 * s) <= 62.0) h24 = true;
        }
        if (!h12 && !h24) return 25.0;
        if (h12) {
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                if (MacroTerrain.height(x + 5.0 * Math.cos(a), z + 5.0 * Math.sin(a)) <= 62.0) return 3.0;
            }
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                if (MacroTerrain.height(x + 8.5 * Math.cos(a), z + 8.5 * Math.sin(a)) <= 62.0) return 6.75;
            }
            return 10.25;
        }
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            if (MacroTerrain.height(x + 17.5 * Math.cos(a), z + 17.5 * Math.sin(a)) <= 62.0) return 14.75;
        }
        return 20.75;
    }

    /**
     * 公开海岸沙滩特征 {沙滩强度 0..1, 动力学石岸指数, 离海渐近距离 dSea}，供海岸礁石与岬角立柱选址。
     * Wave 4E (Branch 11): 彻底退役旧随机 coastalShoreIndex，统一由 CoastalDynamics 物理场提供 P3 单一真源。
     */
    public static double[] coastalBeachInfo(double x, double z) {
        if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) return new double[]{0.0, 1.0, 25.0};
        double dSea = approxSeaDistance(x, z);
        if (dSea > SHORE_REACH) return new double[]{0.0, 1.0, dSea};
        double[] cd = com.wegener.erosion.CoastalDynamics.infoInto(x, z, hMemo(requireState().epoch).cd15);
        double beachSuit = (cd != null && cd.length >= 14) ? cd[12] : 0.0;
        double stonySuit = (cd != null && cd.length >= 14) ? cd[13] : 0.0;
        double vSpit = com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x, z);
        beachSuit = Math.max(beachSuit, sstep(0.18, 0.55, vSpit));
        if (beachSuit <= 0.08) return new double[]{0.0, stonySuit, dSea};
        double ha = cachedFinalHeight(x, z);
        double slope = 0;
        for (int k = 0; k < 4; k++) {
            double dx = k == 0 ? 3 : k == 1 ? -3 : 0, dz = k == 2 ? 3 : k == 3 ? -3 : 0;
            slope = Math.max(slope, Math.abs(cachedFinalHeight(x + dx, z + dz) - ha));
        }
        if (slope > 2.0) return new double[]{0.0, Math.max(stonySuit, 0.65), dSea};
        double bInt = sstep(0.08, 0.58, beachSuit) * (1.0 - 0.50 * sstep(0.9, 2.0, slope));
        return new double[]{bInt, stonySuit - beachSuit, dSea};
    }

    private static double cachedFinalHeight(double x, double z) {
        int ix = (int) x, iz = (int) z;
        if (ix == x && iz == z) {
            return com.wegener.worldgen.ChunkAnalyticsCache.fhAt(ix, iz);
        }
        return com.wegener.erosion.MacroErosion.finalHeight(x, z);
    }

    private static ClimateZone shore(double x, double z, double ha, double mh, double[] cd, double preDSea, boolean coarse) {
        if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) return null;
        double t = temperatureAtHeight(x, z, ha);
        boolean polarCold = t < -5.0 || isAboveSnowLine(x, z, ha);
        if (ha >= 62.0 && ha <= 69.0 && com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x, z) > 0.22) {
            return t < -2.0 ? ClimateZone.SNOWY_BEACH : ClimateZone.BEACH;
        }
        if (cd != null && (cd[0] > 0.35 || cd[1] > 0.25 || cd[2] > 0.25 || cd[3] > 0.25 || cd[4] > 0.35)) {
            if (!polarCold && cd[0] > 0.35 && ha <= 210.0) {
                double dEff = cd[5] - cd[10];
                double cliffReach = Math.min(48.0, 12.0 + 0.42 * Math.max(0.0, ha - 63.0));
                double rimJit = 2.5 * valueNoise(seed() ^ 0x570AE1L, x, z, 28.0);
                if (dEff >= -28.0 && dEff <= cliffReach + rimJit) {
                    if (ha <= 72.0) {
                        return ClimateZone.STONY_SHORE;
                    }
                    double hXp = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x + 2.0, z) : cachedFinalHeight(x + 2.0, z);
                    double hXm = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x - 2.0, z) : cachedFinalHeight(x - 2.0, z);
                    double hZp = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x, z + 2.0) : cachedFinalHeight(x, z + 2.0);
                    double hZm = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x, z - 2.0) : cachedFinalHeight(x, z - 2.0);
                    double dxC = hXp - hXm, dzC = hZp - hZm;
                    double cliffSlope = 0.25 * Math.sqrt(dxC * dxC + dzC * dzC);
                    if (cliffSlope >= 0.72 || dEff <= 8.0 + 0.28 * (ha - 63.0)) {
                        return ClimateZone.STONY_SHORE;
                    }
                }
            }
            double p = precipitation(x, z);
            if (cd[4] > 0.35 && cd[5] <= 38.0 && ha >= 62.2 && ha <= 65.5 && t >= 1.0) {
                if (t >= 22.0 && p >= 0.30) {
                    if (inMangroveClearChannel(x, z, 4.0, coarse)
                            || com.wegener.erosion.CoastalDynamics.tidalCreekMask(x, z, 4.0) > 0.35) {
                        int wf = coarse
                            ? com.wegener.worldgen.WaterFill.topCoarseForBed((int) Math.floor(x), (int) Math.floor(z), ha, true)
                            : com.wegener.worldgen.ChunkAnalyticsCache.waterTopAt((int) Math.floor(x), (int) Math.floor(z));
                        if (wf != com.wegener.worldgen.WaterFill.NONE) return ClimateZone.RIVER;
                        return ClimateZone.SWAMP;
                    }
                    return ClimateZone.MANGROVE_SWAMP;
                }
                if (t < 22.0 && p >= 0.22) {
                    return ClimateZone.SWAMP;
                }
            }
            if ((cd[1] > 0.25 || cd[2] > 0.25 || cd[3] > 0.25) && cd[5] <= 38.0 && ha < 74.0) {
                double hXp = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x + 2.0, z) : cachedFinalHeight(x + 2.0, z);
                double hXm = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x - 2.0, z) : cachedFinalHeight(x - 2.0, z);
                double hZp = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x, z + 2.0) : cachedFinalHeight(x, z + 2.0);
                double hZm = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x, z - 2.0) : cachedFinalHeight(x, z - 2.0);
                double dxB = hXp - hXm, dzB = hZp - hZm;
                double beachSlope = 0.25 * Math.sqrt(dxB * dxB + dzB * dzB);
                if (beachSlope < 0.45) {
                    return t < -2.0 ? ClimateZone.SNOWY_BEACH : ClimateZone.BEACH;
                }
            }
        }
        double dSea = Double.isNaN(preDSea) ? approxSeaDistance(x, z, mh) : preDSea;
        if (dSea > SHORE_REACH) {
            return null;
        }
        double slope = 0;
        for (int k = 0; k < 4; k++) {
            double dx = k == 0 ? 3 : k == 1 ? -3 : 0, dz = k == 2 ? 3 : k == 3 ? -3 : 0;
            double nh = coarse ? com.wegener.erosion.MacroErosion.coarseLodHeight(x + dx, z + dz) : cachedFinalHeight(x + dx, z + dz);
            slope = Math.max(slope, Math.abs(nh - ha));
        }
        long s = seed();
        if (slope > 2.0) return polarCold ? null : ClimateZone.STONY_SHORE;
        // Wave 4E (Branch 11): 全面由 CoastalDynamics 物理场（波能/供沙/岩性/凹凸度/海冰阻尼）主导岸线分类，彻底废除旧随机 coastalShoreIndex
        double beachSuit = (cd != null && cd.length >= 14) ? cd[12] : 0.0;
        double stonySuit = (cd != null && cd.length >= 14) ? cd[13] : 0.0;
        double waveE = (cd != null && cd.length >= 9) ? cd[8] : 0.0;
        double stonyInt = sstep(0.22, 0.65, stonySuit);
        if (!polarCold && stonyInt > 0.02 && dSea <= 4.0 + 18.0 * stonyInt && ha < 63.0 + 5.2 * stonyInt) {
            return ClimateZone.STONY_SHORE;
        }
        double p = precipitation(x, z);
        // 热带湿润低波能平岸红树林：完全由低波能遮蔽湾与非高侵蚀条件驱动，避开河口/溪口 4 格无根缓冲
        if (t >= 22.0 && slope < 1.0 && p >= 0.30 && cd != null && waveE < 0.44 && cd[0] < 0.22) {
            double mInt = sstep(0.44, 0.14, waveE) * (1.0 - 0.72 * sstep(0.18, 0.55, beachSuit));
            if (mInt > 0.02 && dSea <= 3.0 + 19.0 * mInt && ha < 63.2 + 3.8 * mInt) {
                if (inMangroveClearChannel(x, z, 4.0, coarse)) {
                    int wf = coarse
                        ? com.wegener.worldgen.WaterFill.topCoarseForBed((int) Math.floor(x), (int) Math.floor(z), ha, true)
                        : com.wegener.worldgen.ChunkAnalyticsCache.waterTopAt((int) Math.floor(x), (int) Math.floor(z));
                    if (wf != com.wegener.worldgen.WaterFill.NONE) return ClimateZone.RIVER;
                    return ClimateZone.SWAMP;
                }
                return ClimateZone.MANGROVE_SWAMP;
            }
        }
        // 动力学渐变沙滩：宽度与上爬高程按波浪分选 + 沿岸供沙强度连续收尖归零（含极地海冰自然门控 SNOWY_BEACH 与局部坡度 <0.45 门控）
        double bInt = sstep(0.08, 0.58, beachSuit) * (1.0 - 0.50 * sstep(0.9, 2.0, slope));
        if (slope < 1.35 && bInt > 0.02 && dSea <= SHORE_REACH * (0.20 + 0.80 * bInt) && ha < 62.5 + 5.8 * bInt) {
            return t < -2.0 ? ClimateZone.SNOWY_BEACH : ClimateZone.BEACH;
        }
        return null;
    }

    private static double sstep(double a, double b, double v) {
        return smooth01((v - a) / (b - a));
    }

    /** 阶段 2 生物地理区系 [0,1]：512 格粗格缓存的板块隔离亲缘（plateKey）+ 陆内平滑过渡噪波（替代纯全局 λ7000 噪声，植物传播/隔离史②）。 */
    public static double regionVariant(double x, double z) {
        State st = requireState();
        long s = st.seed;
        double fx = x / REALM_CELL - 0.5, fz = z / REALM_CELL - 0.5;
        int rx = (int) Math.floor(fx), rz = (int) Math.floor(fz);
        double tx = fx - rx, tz = fz - rz;
        HMemo m = hMemo(st.epoch);
        double r00 = realmCell(st, m, rx, rz), r10 = realmCell(st, m, rx + 1, rz);
        double r01 = realmCell(st, m, rx, rz + 1), r11 = realmCell(st, m, rx + 1, rz + 1);
        double a = r00 + (r10 - r00) * tx, b = r01 + (r11 - r01) * tx;
        double plateBias = a + (b - a) * tz;
        return clamp01(0.5 + plateBias + 0.24 * valueNoise(s ^ 0xC11C5L, x, z, 4800) + 0.06 * valueNoise(s ^ 0xC11C6L, x, z, 1800));
    }

    private static double realmCell(State st, HMemo m, int rx, int rz) {
        long kk = ((long) rx << 32) ^ (rz & 0xFFFFFFFFL);
        int slot = ((rx & 15) << 4) | (rz & 15);
        if (m.rkv[slot] && m.rk[slot] == kk) return m.rv[slot];
        long k = key(rx, rz);
        Double v = st.realm.get(k);
        if (v == null) {
            long pk = MacroTerrain.plateKey(rx * REALM_CELL + REALM_CELL * 0.5, rz * REALM_CELL + REALM_CELL * 0.5);
            v = (hash01(st.seed, pk, 0xB106E0L) - 0.5) * 0.46;
            if (st.realm.size() > CACHE_MAX) st.realm.clear();
            st.realm.put(k, v);
        }
        m.rk[slot] = kk;
        m.rv[slot] = v;
        m.rkv[slot] = true;
        return v;
    }

    // ===== 粗格缓存与水分行进 =====

    static int cellX(double x) { return (int) Math.floor(x / CELL); }
    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    static Cell cell(int cx, int cz) {
        State st = requireState();
        return cell(st, hMemo(st.epoch), cx, cz);
    }

    private static Cell cell(State st, HMemo m, int cx, int cz) {
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 255;
        Cell c = m.cv[slot];
        if (c != null && m.ck[slot] == kk) return c;
        long k = key(cx, cz);
        c = st.cells.get(k);
        if (c == null) {
            c = computeCellSingleFlight(st, m, cx, cz, k);
        }
        m.ck[slot] = kk;
        m.cv[slot] = c;
        return c;
    }

    /**
     * 按键单飞计算 256 格气候单元：彻底脱离 ConcurrentHashMap.computeIfAbsent 哈希桶监视器锁，
     * 消除 8 线程冷启动时的 9.2% BLOCKED 争用与同格重复 8× CPU 放大（依赖 DAG 严格无环，零死锁）。
     */
    private static Cell computeCellSingleFlight(State st, HMemo m, int cx, int cz, long k) {
        CompletableFuture<Cell> mine = new CompletableFuture<>();
        CompletableFuture<Cell> existing = st.cellsInFlight.putIfAbsent(k, mine);
        if (existing != null) {
            return existing.join();
        }
        try {
            Cell c = st.cells.get(k);
            if (c == null) {
                c = computeCell(st, m, cx, cz);
                if (st.cells.size() > CACHE_MAX) {
                    st.cells.clear();   // 确定性重算
                }
                Cell prev = st.cells.putIfAbsent(k, c);
                if (prev != null) c = prev;
            }
            mine.complete(c);
            return c;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            st.cellsInFlight.remove(k, mine);
        }
    }

    /** 0059：分类专用高程——512 格帐篷滤波（4×bilinear 平均）。山地阈值带（130/220）在 256 尺度
     *  起伏下被频繁穿越，切割山地的垂向群系带曾碎成椒盐（用户"山地嘈杂"批评）；真实山地的
     *  植被带跟随区域海拔而非每条山肋。 */
    /** 0061b：公开平滑高程（512 帐篷滤波，与群系分类同面）——水网 D8/湖泛洪在此面上算
     *  （原始高程的 λ450 起伏曾把流向场碎成随机迷宫：水流数格入洼，汇水区 ~20 格，湖泊成汤）。 */
    public static double smoothedHeight(double x, double z) {
        // 0075：只取高程分量——不触发水汽行进（每格 192 次地形查询）。水文冷 tile 泛洪对 4096 个粗格
        // 求平滑高程，原路径会顺带算 ~1.6 万个气候格的水汽（实测单 tile 数秒、W5 冷区块 660 ms）。
        // 与 smoothedClassification(x,z)[0] 逐位相同（同一格心高程、同一插值算术顺序）。
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double fx0 = x / CELL - 1.0, fx1 = x / CELL;
        double fz0 = z / CELL - 1.0, fz1 = z / CELL;
        int cx0 = (int) Math.floor(fx0), cx1 = (int) Math.floor(fx1);
        int cz0 = (int) Math.floor(fz0), cz1 = (int) Math.floor(fz1);
        if (cx1 == cx0 + 1 && cz1 == cz0 + 1) {
            double tx0 = fx0 - cx0, tx1 = fx1 - cx1, tz0 = fz0 - cz0, tz1 = fz1 - cz1;
            if (tx0 == 0.0 && tx1 == 0.0 && tz0 == 0.0 && tz1 == 0.0) {
                double c00 = cellHeight(st, m, cx0, cz0);
                double c10 = cellHeight(st, m, cx0 + 1, cz0);
                double c01 = cellHeight(st, m, cx0, cz0 + 1);
                double c11 = cellHeight(st, m, cx0 + 1, cz0 + 1);
                return (((c00 + c01) + c10) + c11) * 0.25;
            }
            long smKey = ((long) cx0 << 32) ^ (cz0 & 0xFFFFFFFFL);
            int smSlot = ((cx0 & 3) << 2) | (cz0 & 3);
            double[] p = m.smv[smSlot];
            if (!m.smkv[smSlot] || m.smk[smSlot] != smKey) {
                p[0] = cellHeight(st, m, cx0, cz0);     p[1] = cellHeight(st, m, cx0 + 1, cz0);     p[2] = cellHeight(st, m, cx0 + 2, cz0);
                p[3] = cellHeight(st, m, cx0, cz0 + 1); p[4] = cellHeight(st, m, cx0 + 1, cz0 + 1); p[5] = cellHeight(st, m, cx0 + 2, cz0 + 1);
                p[6] = cellHeight(st, m, cx0, cz0 + 2); p[7] = cellHeight(st, m, cx0 + 1, cz0 + 2); p[8] = cellHeight(st, m, cx0 + 2, cz0 + 2);
                m.smk[smSlot] = smKey;
                m.smkv[smSlot] = true;
            }
            double c00 = p[0], c10 = p[1], c20 = p[2];
            double c01 = p[3], c11 = p[4], c21 = p[5];
            double c02 = p[6], c12 = p[7], c22 = p[8];
            double h00 = c00 + (c10 - c00) * tx0, h01 = c01 + (c11 - c01) * tx0, h02 = c02 + (c12 - c02) * tx0;
            double h10 = c10 + (c20 - c10) * tx1, h11 = c11 + (c21 - c11) * tx1, h12 = c12 + (c22 - c12) * tx1;
            double hSum = h00 + (h01 - h00) * tz0;
            hSum += h01 + (h02 - h01) * tz1;
            hSum += h10 + (h11 - h10) * tz0;
            hSum += h11 + (h12 - h11) * tz1;
            return hSum * 0.25;
        }
        double hSum = 0;
        for (int a = 0; a < 2; a++) {
            for (int b = 0; b < 2; b++) {
                hSum += heightBilinear(st, m, x + (a - 0.5) * CELL, z + (b - 0.5) * CELL);
            }
        }
        return hSum * 0.25;
    }

    /** cellBilinear 的高程分量（只读格心高程缓存）。 */
    static double heightBilinear(double x, double z) {
        State st = requireState();
        return heightBilinear(st, hMemo(st.epoch), x, z);
    }

    private static double heightBilinear(State st, HMemo m, double x, double z) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        double c00 = cellHeight(st, m, cx, cz);
        if (tx == 0.0) {
            if (tz == 0.0) return c00;
            return c00 + (cellHeight(st, m, cx, cz + 1) - c00) * tz;
        }
        double c10 = cellHeight(st, m, cx + 1, cz);
        double h0 = c00 + (c10 - c00) * tx;
        if (tz == 0.0) return h0;
        double c01 = cellHeight(st, m, cx, cz + 1), c11 = cellHeight(st, m, cx + 1, cz + 1);
        double h1 = c01 + (c11 - c01) * tx;
        return h0 + (h1 - h0) * tz;
    }

    /**
     * 0080s 线程内直接映射小缓存（256 槽）：热路径剖析里 cellHeight 的哈希查表最多——河道扭曲场 meanderScale 每列两次、
     * 每次 4 个平滑高程 × 4 次双线性 × 4 个格心 = 64 次查表，而这些格心落在很小的范围里。值是纯函数（逐位不变），换种子按代号作废。
     */
    private static final class HMemo {
        final long[] k = new long[16384];
        final double[] v = new double[16384];
        final boolean[] kv = new boolean[16384];
        final long[] ck = new long[256];
        final Cell[] cv = new Cell[256];
        final long[] rk = new long[256];
        final double[] rv = new double[256];
        final boolean[] rkv = new boolean[256];
        final long[] cok = new long[1024];
        final double[][] cov = new double[1024][];
        final long[] l5k = new long[4096];
        final double[] l5v = new double[4096];
        final boolean[] l5kv = new boolean[4096];
        final long[] l10k = new long[4096];
        final double[] l10v = new double[4096];
        final double[] e10v = new double[4096];
        final double[] d10v = new double[4096];
        final boolean[] l10kv = new boolean[4096];
        final long[] ls10k = new long[4096];
        final double[] ls10v = new double[4096];
        final double[] es10v = new double[4096];
        final double[] ds10v = new double[4096];
        final boolean[] ls10kv = new boolean[4096];
        final long[] rs5k = new long[4096];
        final double[] rs5v = new double[4096];
        final boolean[] rs5kv = new boolean[4096];
        final long[] psik = new long[4096];
        final double[] psiv = new double[4096];
        final boolean[] psikv = new boolean[4096];
        final double[] co = new double[14];
        final double[] cell5 = new double[5];
        final double[] wind = new double[2];
        final double[] windSum = new double[6];
        final double[] windWin = new double[6];
        final double[] here = new double[2];
        final double[] tpFast = new double[2];
        final double[] gOcean = new double[4];
        final double[] curUv1 = new double[2];
        final double[] curUv2 = new double[2];
        final double[] tmpCo = new double[14];
        final long[] smk = new long[16];
        final double[][] smv = new double[16][9];
        final boolean[] smkv = new boolean[16];
        final double[] shBuf = new double[WIND_CELLS + 2];
        final double[] latBuf = new double[WIND_CELLS + 2];
        final double[] cUxBuf = new double[WIND_CELLS + 2];
        final double[] cUzBuf = new double[WIND_CELLS + 2];
        final double[] cCoBuf = new double[WIND_CELLS + 2];
        final double[] cDtBuf = new double[WIND_CELLS + 2];
        final double[] cPmulBuf = new double[WIND_CELLS + 2];
        final double[] cMonBuf = new double[WIND_CELLS + 2];
        final double[] cRossbyBuf = new double[WIND_CELLS + 2];
        final double[] cSubAsymBuf = new double[WIND_CELLS + 2];
        final boolean[] openSeaBuf = new boolean[WIND_CELLS + 2];
        final long[] encK = new long[512];
        final byte[] encV = new byte[512]; // 0=未命中, 1=开阔海洋, 2=闭合陆内<63洼地
        final double[] parcelSum = new double[2];
        final double[] wbOut = new double[5];
        final double[] rivMc = new double[4];
        final double[] lkMc = new double[4];
        final double[] fs4 = new double[4];
        final double[] parcelWin = new double[2];
        final double[] ts3 = new double[3];
        final double[] mcOut = new double[6];
        final double[] cd15 = new double[15];
        final long[] topo16K = new long[16];
        final Topo16Tile[] topo16V = new Topo16Tile[16];
        long epoch = 0L;
    }
    private static final ThreadLocal<HMemo> HMEMO = ThreadLocal.withInitial(HMemo::new);

    private static HMemo hMemo(long epoch) {
        HMemo m = HMEMO.get();
        if (m.epoch != epoch) {
            java.util.Arrays.fill(m.kv, false);
            java.util.Arrays.fill(m.cv, null);
            java.util.Arrays.fill(m.rkv, false);
            java.util.Arrays.fill(m.cov, null);
            java.util.Arrays.fill(m.l5kv, false);
            java.util.Arrays.fill(m.l10kv, false);
            java.util.Arrays.fill(m.ls10kv, false);
            java.util.Arrays.fill(m.rs5kv, false);
            java.util.Arrays.fill(m.psikv, false);
            java.util.Arrays.fill(m.smkv, false);
            java.util.Arrays.fill(m.encV, (byte) 0);
            java.util.Arrays.fill(m.topo16V, null);
            m.epoch = epoch;
        }
        return m;
    }

    /** 格心地表高程（= computeCell 的 h；已有完整气候格时直接复用）。 */
    static double cellHeight(int cx, int cz) {
        State st = requireState();
        return cellHeight(st, hMemo(st.epoch), cx, cz);
    }

    /** 供 MacroHydro.rawHeight 零开销读取所在 512 粗格内部 2×2 个 256 气候格心的最大高程（均已由 smoothedHeight 写入 HMemo）。 */
    public static double maxCellHeight2x2(int cx2, int cz2) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double a = Math.max(cellHeight(st, m, cx2, cz2), cellHeight(st, m, cx2 + 1, cz2));
        double b = Math.max(cellHeight(st, m, cx2, cz2 + 1), cellHeight(st, m, cx2 + 1, cz2 + 1));
        return Math.max(a, b);
    }

    private static double cellHeight(State st, HMemo m, int cx, int cz) {
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = ((cx & 127) << 7) | (cz & 127);
        if (m.kv[slot] && m.k[slot] == kk) return m.v[slot];
        double h = cellHeightSlow(st, cx, cz);
        m.k[slot] = kk;
        m.v[slot] = h;
        m.kv[slot] = true;
        return h;
    }

    private static double cellHeightSlow(State st, int cx, int cz) {
        long k = key(cx, cz);
        Cell c = st.cells.get(k);
        if (c != null) return c.h;
        Double v = st.hcells.get(k);
        if (v != null) return v;
        if (st.hcells.size() > CACHE_MAX) st.hcells.clear();   // 纯函数缓存
        double h = MacroTerrain.heightMacro(cx * CELL + CELL * 0.5, cz * CELL + CELL * 0.5);
        st.hcells.put(k, h);
        return h;
    }

    static double[] smoothedClassification(double x, double z) {
        return new double[] {smoothedHeight(x, z), 0.0};
    }

    private static double cellFullBilinear(State st, HMemo m, double x, double z, int fieldIdx) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        Cell c00 = cell(st, m, cx, cz);
        double v00 = cellField(c00, fieldIdx);
        if (tx == 0.0 && tz == 0.0) return v00;
        if (tz == 0.0) {
            return v00 + (cellField(cell(st, m, cx + 1, cz), fieldIdx) - v00) * tx;
        }
        if (tx == 0.0) {
            return v00 + (cellField(cell(st, m, cx, cz + 1), fieldIdx) - v00) * tz;
        }
        double v10 = cellField(cell(st, m, cx + 1, cz), fieldIdx);
        double v01 = cellField(cell(st, m, cx, cz + 1), fieldIdx);
        double v11 = cellField(cell(st, m, cx + 1, cz + 1), fieldIdx);
        double r0 = v00 + (v10 - v00) * tx, r1 = v01 + (v11 - v01) * tx;
        return r0 + (r1 - r0) * tz;
    }

    private static double cellField(Cell c, int idx) {
        return switch (idx) {
            case 0 -> c.h;
            case 1 -> c.p;
            case 2 -> c.pSumMm;
            case 3 -> c.pWinMm;
            default -> c.foehnDt;
        };
    }

    private static void cellFullBilinearInto(State st, HMemo m, double x, double z, double[] out5) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        Cell c00 = cell(st, m, cx, cz);
        if (tx == 0.0 && tz == 0.0) {
            out5[0] = c00.h; out5[1] = c00.p; out5[2] = c00.pSumMm; out5[3] = c00.pWinMm; out5[4] = c00.foehnDt;
            return;
        }
        if (tz == 0.0) {
            Cell c10 = cell(st, m, cx + 1, cz);
            out5[0] = c00.h + (c10.h - c00.h) * tx;
            out5[1] = c00.p + (c10.p - c00.p) * tx;
            out5[2] = c00.pSumMm + (c10.pSumMm - c00.pSumMm) * tx;
            out5[3] = c00.pWinMm + (c10.pWinMm - c00.pWinMm) * tx;
            out5[4] = c00.foehnDt + (c10.foehnDt - c00.foehnDt) * tx;
            return;
        }
        if (tx == 0.0) {
            Cell c01 = cell(st, m, cx, cz + 1);
            out5[0] = c00.h + (c01.h - c00.h) * tz;
            out5[1] = c00.p + (c01.p - c00.p) * tz;
            out5[2] = c00.pSumMm + (c01.pSumMm - c00.pSumMm) * tz;
            out5[3] = c00.pWinMm + (c01.pWinMm - c00.pWinMm) * tz;
            out5[4] = c00.foehnDt + (c01.foehnDt - c00.foehnDt) * tz;
            return;
        }
        Cell c10 = cell(st, m, cx + 1, cz), c01 = cell(st, m, cx, cz + 1), c11 = cell(st, m, cx + 1, cz + 1);
        for (int k = 0; k < 5; k++) {
            double v00 = cellField(c00, k), v10 = cellField(c10, k), v01 = cellField(c01, k), v11 = cellField(c11, k);
            double r0 = v00 + (v10 - v00) * tx, r1 = v01 + (v11 - v01) * tx;
            out5[k] = r0 + (r1 - r0) * tz;
        }
    }

    private static double smooth01(double t) {
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** 判定 256 格心 (cx, cz) 是否处于完全陆围的 &lt;63 闭合陆内洼地（&lt;128 格；仅读 cellHeight，无环依赖且严格 P6 序无关）。 */
    private static boolean isEnclosedSubSea256(State st, HMemo m, int cx, int cz) {
        if (cellHeight(st, m, cx, cz) >= 63.0) return false;
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = ((cx & 31) << 4) | (cz & 15);
        if (m.encV[slot] != 0 && m.encK[slot] == kk) {
            return m.encV[slot] == 2;
        }
        Boolean cached = st.enclosedSubSea256.get(key(cx, cz));
        if (cached != null) {
            m.encK[slot] = kk;
            m.encV[slot] = cached ? (byte) 2 : (byte) 1;
            return cached;
        }
        int[] qx = new int[ENCLOSED_SUBSEA_MAX_256];
        int[] qz = new int[ENCLOSED_SUBSEA_MAX_256];
        java.util.HashSet<Long> vis = new java.util.HashSet<>();
        int head = 0, tail = 0;
        qx[0] = cx;
        qz[0] = cz;
        tail = 1;
        vis.add(key(cx, cz));
        boolean enclosed = true;
        outer:
        while (head < tail) {
            int px = qx[head], pz = qz[head];
            head++;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = px + dx, nz = pz + dz;
                    long nk = key(nx, nz);
                    if (!vis.add(nk)) continue;
                    if (cellHeight(st, m, nx, nz) >= 63.0) continue;
                    Boolean nb = st.enclosedSubSea256.get(nk);
                    if (nb != null) {
                        enclosed = nb;
                        break outer;
                    }
                    if (tail >= ENCLOSED_SUBSEA_MAX_256) {
                        enclosed = false;
                        break outer;
                    }
                    qx[tail] = nx;
                    qz[tail] = nz;
                    tail++;
                }
            }
        }
        if (st.enclosedSubSea256.size() > CACHE_MAX) st.enclosedSubSea256.clear();
        Boolean res = enclosed;
        for (int i = 0; i < tail; i++) {
            st.enclosedSubSea256.put(key(qx[i], qz[i]), res);
        }
        m.encK[slot] = kk;
        m.encV[slot] = enclosed ? (byte) 2 : (byte) 1;
        return enclosed;
    }

    /** 判断水汽轨线位置 (x, z) 是否真正位于开阔海洋而非干岸（<= 62.0 = WET_SEA）或闭合陆内洼地。 */
    private static boolean isOpenSeaAt(State st, HMemo m, double x, double z, double sh) {
        if (sh > 62.0) return false;
        int cx = (int) Math.floor(x / CELL - 0.5);
        int cz = (int) Math.floor(z / CELL - 0.5);
        return (cellHeight(st, m, cx, cz) <= 62.0 && !isEnclosedSubSea256(st, m, cx, cz))
            || (cellHeight(st, m, cx + 1, cz) <= 62.0 && !isEnclosedSubSea256(st, m, cx + 1, cz))
            || (cellHeight(st, m, cx, cz + 1) <= 62.0 && !isEnclosedSubSea256(st, m, cx, cz + 1))
            || (cellHeight(st, m, cx + 1, cz + 1) <= 62.0 && !isEnclosedSubSea256(st, m, cx + 1, cz + 1));
    }

    /** 夏季融冰/开阔海面蒸发等效海表温（海水冰点 -1.8 °C；冬季结冰封盖不适用，且不改变气温与冻海群系判定）。 */
    private static double summerSeaEvapTemp(double tSea) {
        return tSea >= -1.8 ? tSea : -1.8 - 0.15 * (-1.8 - tSea);
    }

    /** 700 hPa 水汽输送上风向（双季统一采用无 Ekman 极线辐合的绕极西风槽脊平流向量）。 */
    private static void parcelUpwindStep(double[] coTmp, int season, double gs, double[] out2) {
        if (season > 0) {
            out2[0] = coTmp[10];
            out2[1] = coTmp[11];
        } else {
            out2[0] = coTmp[12];
            out2[1] = coTmp[13];
        }
    }

    /** 积分单季 Clausius–Clapeyron 水汽平流–凝结轨线，返回 {季折算年降水量 mm/yr, 背风焚风温异常 °C}。 */
    private static void integrateSeasonParcel(State st, HMemo m, double hx, double hz, double hHere,
                                              int season, double[] out2) {
        double[] shBuf = m.shBuf, latBuf = m.latBuf;
        double[] cCo = m.cCoBuf, cDt = m.cDtBuf, cPmul = m.cPmulBuf, cMon = m.cMonBuf;
        double[] cRossby = m.cRossbyBuf, cSubAsym = m.cSubAsymBuf;
        boolean[] openSeaBuf = m.openSeaBuf;
        double[] coTmp = m.tmpCo;
        double[] uw700 = m.wind;

        // i = 0 为本地终点，向后回溯至多 WIND_CELLS 步（连续 5 海格达海气准平衡即停）
        double sx = hx, sz = hz;
        shBuf[0] = hHere;
        latBuf[0] = geoLat01(latitude01(sz));
        coastInto(st, m, sx, sz, coTmp);
        cCo[0] = coTmp[3]; cDt[0] = coTmp[0]; cPmul[0] = coTmp[1]; cMon[0] = coTmp[2];
        cRossby[0] = coTmp[8]; cSubAsym[0] = coTmp[9];
        parcelUpwindStep(coTmp, season, latBuf[0], uw700);
        double ux = uw700[0], uz = uw700[1];

        boolean sea0 = isOpenSeaAt(st, m, sx, sz, hHere);
        openSeaBuf[0] = sea0;
        int seaRun = sea0 ? 1 : 0;
        int stopAt = 0;
        boolean satSea = false;
        for (int i = 1; i <= WIND_CELLS; i++) {
            sx += ux * CELL;
            sz += uz * CELL;
            double sh = heightBilinear(st, m, sx, sz);
            shBuf[i] = sh;
            latBuf[i] = geoLat01(latitude01(sz));
            coastInto(st, m, sx, sz, coTmp);
            cCo[i] = coTmp[3]; cDt[i] = coTmp[0]; cPmul[i] = coTmp[1]; cMon[i] = coTmp[2];
            cRossby[i] = coTmp[8]; cSubAsym[i] = coTmp[9];
            parcelUpwindStep(coTmp, season, latBuf[i], uw700);
            ux = uw700[0]; uz = uw700[1];
            stopAt = i;
            boolean seaI = isOpenSeaAt(st, m, sx, sz, sh);
            openSeaBuf[i] = seaI;
            if (seaI) {
                if (++seaRun >= CC_SEA_SAT_STEPS) {
                    satSea = true;
                    break;
                }
            } else {
                seaRun = 0;
            }
        }

        // 由远端向本地正向积分比湿 q(s)（g/kg）与潜热-焚风池（含温带/亚寒带风暴轴斜压暖输送带水汽源）
        double gStart = latBuf[stopAt];
        boolean startSea = satSea || openSeaBuf[stopAt];
        double ampStart = seasonalAmplitudeFrom(clamp01(gStart - 0.85 * cRossby[stopAt]), startSea ? 0.0 : cCo[stopAt]);
        double tStartSea = seaLevelBaseTemp(gStart, cDt[stopAt], cRossby[stopAt]) + season * ampStart;
        double gBaroStart = clamp01(gStart - 0.80 * cRossby[stopAt]);
        double gStormStart = 0.65 * gStart + 0.35 * gBaroStart;
        double stormStart = smooth01((gStormStart - 0.33) / 0.18) * (1.0 - 0.62 * smooth01((gBaroStart - 0.72) / 0.28));
        double tStartMoist = tStartSea + 9.2 * stormStart * smooth01((13.5 - tStartSea) / 18.5);
        double q;
        if (startSea) {
            double tStartEvap = season > 0 ? summerSeaEvapTemp(tStartSea) : tStartSea;
            double tStartMoistSea = tStartEvap + 9.2 * stormStart * smooth01((13.5 - tStartEvap) / 18.5);
            double rhSea = 0.82 + 0.05 * Math.max(-1.0, Math.min(1.0, cDt[stopAt] / 4.0));
            q = rhSea * satSpecificHumidity(tStartMoistSea, 63.0);
        } else {
            double tStartLand = tStartMoist - lapseRateForBaseTemp(tStartSea) * Math.max(0.0, shBuf[stopAt] - 63.0);
            q = 0.72 * satSpecificHumidity(tStartLand, shBuf[stopAt]);
        }

        double qc = 0.0;
        double latentPool = 0.0;
        double foehn = 0.0;
        double crestH = Math.max(63.0, shBuf[stopAt]);
        double prevH = shBuf[stopAt];
        double pLocalCond = 0.0;

        for (int i = stopAt; i >= 0; i--) {
            double sh = shBuf[i];
            double gs = latBuf[i];
            boolean seaStep = openSeaBuf[i];
            double amp = seasonalAmplitudeFrom(clamp01(gs - 0.85 * cRossby[i]), seaStep ? 0.0 : cCo[i]);
            double tSurf = seaLevelBaseTemp(gs, cDt[i], cRossby[i]) + season * amp;
            double gBaro = clamp01(gs - 0.80 * cRossby[i]);
            double gStormStep = 0.65 * gs + 0.35 * gBaro;
            double stormBelt = smooth01((gStormStep - 0.33) / 0.18) * (1.0 - 0.62 * smooth01((gBaro - 0.72) / 0.28));
            double tMoistBase = tSurf + 9.2 * stormBelt * smooth01((13.5 - tSurf) / 18.5);
            double synRate = dynSynopticRate(gs, gBaro, season, cMon[i], cSubAsym[i], seaStep ? 0.0 : cCo[i]);
            double subBeltEnv = 1.0 - smooth01((gs - 0.36) / 0.10);
            double subAsymEff = cSubAsym[i] * subBeltEnv;
            double subAmp = Math.max(0.22, Math.min(1.55, 1.0 + 0.52 * subAsymEff - 0.35 * cMon[i]));
            double subDry = Math.exp(-Math.pow((gs - (0.29 + season * 0.060 + 0.020 * subAsymEff)) / 0.095, 2)) * subAmp;
            double rhCrit = 0.54 + 0.30 * Math.min(1.35, subDry);

            if (seaStep) {
                // Wave 4E (Branch 2): 海洋降雨补齐与陆地一致的 rhGate（真实副热带海洋荒漠），
                // 采用中点法半步混合评估凝结（消除离岸干热空气 1 格直尺暴降），总蒸发严格守恒为 0.36*(qEq-q) 后扣减凝结
                double tSeaEvap = season > 0 ? summerSeaEvapTemp(tSurf) : tSurf;
                double tSeaMoist = tSeaEvap + 9.2 * stormBelt * smooth01((13.5 - tSeaEvap) / 18.5);
                double qSatSea = satSpecificHumidity(tSeaMoist, 63.0);
                double rhSea = (0.84 + 0.05 * Math.max(-1.0, Math.min(1.0, cDt[i] / 4.0))) * cPmul[i];
                double qEq = rhSea * qSatSea;
                double qMid = q + 0.18 * (qEq - q);
                double rhParcel = qMid / Math.max(0.05, qSatSea);
                double rhGateSea = smooth01((rhParcel - (rhCrit - 0.34)) / 0.40);
                double pSea = synRate * qMid * cPmul[i] * (0.06 + 0.94 * rhGateSea);
                double pCloudSea = qc * CC_CLOUD_FALL_RATE;
                qc -= pCloudSea;
                q = Math.max(0.0, (q + 0.36 * (qEq - q)) - 0.42 * pSea);
                latentPool *= 0.55;
                foehn *= 0.55;
                crestH = 63.0;
                if (i == 0) pLocalCond = pSea + pCloudSea;
            } else {
                double lapse = lapseRateForBaseTemp(tSurf);
                double tAir = tSurf - lapse * Math.max(0.0, sh - 63.0) + foehn;
                double tCondBase = tMoistBase;
                if (season > 0) {
                    double ampCloud = amp * (1.0 - 0.42 * cCo[i] * smooth01((gs - 0.44) / 0.16)
                        * (1.0 - 0.65 * Math.min(1.0, subDry)));
                    double tCondSurf = seaLevelBaseTemp(gs, cDt[i], cRossby[i]) + ampCloud;
                    tCondBase = tCondSurf + 4.5 * stormBelt * smooth01((10.5 - tCondSurf) / 16.5);
                }
                double tParcel = tCondBase - lapse * Math.max(0.0, sh - 63.0) + foehn;
                double qSat = satSpecificHumidity(tParcel, sh);

                // Smith–Barstad (2004) 两阶段水汽→云水→降水对流 ODE（单位积分严格质量与潜热守恒，零大陆雨影水分漂移）：
                // 1) 迎风绝热抬升凝结进云水库 qc（单步 0.72·q 封顶消除 256 m 单格 δ 尖峰，总地形凝结量严格守恒）
                double dh = Math.max(0.0, sh - Math.max(63.0, prevH));
                double tLift = tParcel - lapse * Math.min(95.0, 0.75 * dh);
                double qSatLift = satSpecificHumidity(tLift, sh);
                double oroLiftW = smooth01((dh - 2.0) / 18.0);
                double oroExcess = Math.max(0.0, q - (0.90 - 0.20 * oroLiftW) * qSatLift);
                double oroForced = dh > 2.0 ? q * (1.0 - Math.exp(-(dh - 2.0) / 145.0)) * 0.56 : 0.0;
                double cOro = Math.min(q * 0.72, 0.78 * oroExcess + oroForced * cPmul[i]);
                q -= cOro;
                qc += cOro;
                if (cOro > 0.0) {
                    crestH = Math.max(crestH, sh);
                }

                // 2) 云水按特征滞后长度 L_fall 平流沉降成雨（指数核平滑翻越山脊形成自然雨幕，不将已凝结云水虚增回下风向水汽）
                double descSubside = smooth01((prevH - sh) / 22.0);
                double pCloud = qc * CC_CLOUD_FALL_RATE;
                qc -= pCloud;
                if (pCloud > 0.0) {
                    latentPool = latentPool * 0.82 + 0.72 * pCloud;
                }

                // 下坡绝热增温焚风释放（严格绑定实际落地降水释放的不可逆潜热 latentPool）
                if (sh < crestH && latentPool > 1e-4) {
                    double descW = smooth01((crestH - sh) / 65.0);
                    double rel = latentPool * 0.48 * descW;
                    foehn = Math.min(4.8, foehn * 0.78 + rel);
                    latentPool -= rel;
                    crestH = Math.max(sh, crestH - 12.0);
                } else {
                    foehn *= 0.86;
                }

                // 极地副极地高纬气旋横向涡动水汽辐合（限于 gBaro > 0.68，不侵蚀温带大陆性梯度，背风下沉关闭）
                double highLatEddy = smooth01((gBaro - 0.68) / 0.20);
                double eddyQTarget = 0.56 * satSpecificHumidity(tCondBase - 2.0, sh);
                double kEddy = 0.055 * highLatEddy * (0.35 + 0.65 * stormBelt) * (1.0 - 0.85 * descSubside)
                    * (1.0 - 0.45 * smooth01((foehn - 0.25) / 1.4));
                q += kEddy * Math.max(0.0, eddyQTarget - q);

                // 动力天气系统与对流降水（背风下沉抑雨 + 低湿门控收紧以形成清晰雨影）
                double leeDamp = (1.0 - 0.55 * descSubside) * (1.0 - 0.45 * smooth01((foehn - 0.25) / 1.4));
                double rh = q / Math.max(0.05, qSat);
                double rhGate = smooth01((rh - (rhCrit - 0.34)) / 0.40);
                double pSyn = synRate * leeDamp * q * cPmul[i] * (0.06 + 0.94 * rhGate);
                q = Math.max(0.0, q - pSyn);

                // 暖湿平流遇冷陆面的锋面/辐射冷却过饱和凝结（严格水汽质量守恒，替代无声截断）
                double coolExcess = Math.max(0.0, q - 0.95 * qSat);
                double pCool = 0.32 * coolExcess * leeDamp;
                q = Math.max(0.0, q - pCool);

                // 陆面实际蒸散发再循环（森林/湿润带回送高，荒漠/极寒/副热带下沉区归零；不毁灭既有平流水汽）
                double pStep = pCloud + pSyn + pCool;
                double etRecycle = 0.65 * pStep * smooth01((tAir + 1.5) / 16.0) * smooth01((rh - 0.14) / 0.32)
                    * (1.0 - 0.48 * Math.min(1.35, subDry));
                q += Math.min(etRecycle, Math.max(0.0, 0.95 * qSat - q));

                if (i == 0) pLocalCond = pStep;
            }
            prevH = sh;
        }

        out2[0] = CC_MM_SCALE * Math.max(0.0, pLocalCond);
        out2[1] = !openSeaBuf[0] ? Math.max(0.0, Math.min(4.0, foehn)) : 0.0;
    }

    /** 粗格气候（256 格）：h=地表高程（格心），双季 Clausius–Clapeyron 水汽 ODE 导出双季降水量与背风焚风。 */
    private static Cell computeCell(State st, HMemo m, int cx, int cz) {
        double hx = cx * CELL + CELL * 0.5, hz = cz * CELL + CELL * 0.5;
        double h = cellHeight(st, m, cx, cz);
        double[] resSum = m.parcelSum;
        double[] resWin = m.parcelWin;
        integrateSeasonParcel(st, m, hx, hz, h, +1, resSum);
        integrateSeasonParcel(st, m, hx, hz, h, -1, resWin);
        double pSumMm = resSum[0];
        double pWinMm = resWin[0];
        double pAnnMm = 0.5 * (pSumMm + pWinMm);
        double pNorm = clamp01(pAnnMm / (pAnnMm + CC_P_HALF_MM));
        double foehnMean = 0.5 * (resSum[1] + resWin[1]);
        return new Cell(h, pNorm, pSumMm, pWinMm, foehnMean);
    }

    static long key(int cx, int cz) {
        return com.wegener.util.HashKeys.of(cx, cz);
    }

    // ===== 基元 =====

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(1, v);
    }

    /** 简单值噪声（双线性哈希格点，±amp 由调用方乘）。 */
    static double valueNoise(long seed, double x, double z, double wl) {
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = smooth(x / wl - gx), fz = smooth(z / wl - gz);
        double v00 = hash01(seed, (long) gx, (long) gz), v10 = hash01(seed, (long) gx + 1, (long) gz);
        double v01 = hash01(seed, (long) gx, (long) gz + 1), v11 = hash01(seed, (long) gx + 1, (long) gz + 1);
        double a = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
        return (a + (b - a) * fz) * 2.0 - 1.0;
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    static double hash01(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        return (h >>> 11) * (1.0 / (1L << 53));   // 无符号 11 位右移归一到 [0,1)（初写漏掉此步，噪声幅度 ×2^11）
    }
}
