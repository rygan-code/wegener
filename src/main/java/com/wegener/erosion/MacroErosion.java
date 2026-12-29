package com.wegener.erosion;

import com.wegener.climate.ClimateZone;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.ElevationCap;

/**
 * W4 侵蚀与沉积（Stage 4–8 高程管线总控门面）：
 * <ul>
 *   <li>沉积填方（冲积扇 / 三角洲 / 入湖三角洲 / 河口压帽 / O'Brien 潮沟）见 {@link AlluvialDeposit}；</li>
 *   <li>火山口湖与破火山口湖约束见 {@link VolcanicCraterLakes}；</li>
 *   <li>只读地质勘探与地貌报告见 {@link GeologySurveyService}。</li>
 * </ul>
 * <p>纯函数 (种子, x, z) → 最终落块高程；P6 与 MacroTerrain 同种子生命周期。</p>
 */
public final class MacroErosion {

    /** 岩屑休止角（碎屑坡最大坡度）。 */
    static final double TALUS_SLOPE = Math.tan(Math.toRadians(33.0));
    /** 坡度基线（格）——大于此尺度的坡不受 talus 钳制（构造陡崖保留）。 */
    static final int BASE = 96;
    static final double TALUS_MAX_LIFT = 35.0;
    static final double TALUS_GRID = 32;
    static final int[][] NB8 = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
    static final double TOP_SOFT = ElevationCap.TOP_SOFT, TOP_MAX = ElevationCap.TOP_MAX;
    static final double DRAIN_L = 130, DRAIN_MAX = 240;

    private MacroErosion() {}

    static final class State {
        final long epoch;
        final com.wegener.util.ChunkDoubleCache colsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> colsFrac = new java.util.concurrent.ConcurrentHashMap<>();
        final com.wegener.util.ChunkDoubleCache bcolsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> bcolsFrac = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Double> talusNodes = new java.util.concurrent.ConcurrentHashMap<>();
        State(long epoch) { this.epoch = epoch; }
    }

    private static final int FRAC_CACHE_MAX = 16_384;
    private static final double[] TALUS_DX = {BASE, -BASE, 0.0, 0.0};
    private static final double[] TALUS_DZ = {0.0, 0.0, BASE, -BASE};

    private static final class WorkMemo {
        long gen = -1;
        final long[] fhQx = new long[1024], fhQz = new long[1024];
        final double[] fhV = new double[1024];
        final boolean[] fhOk = new boolean[1024];
        final long[] bfQx = new long[1024], bfQz = new long[1024];
        final double[] bfV = new double[1024];
        final boolean[] bfOk = new boolean[1024];
        final double[] rp4 = new double[4];
        final double[] fsReg = new double[1];
        final double[] st2 = new double[2];
        final double[] mDiss4 = new double[4];
        final double[] g12 = new double[12];
        boolean skipCacheWrite = false;
        boolean stage1LodMode = false;
    }
    private static final ThreadLocal<WorkMemo> WMEMO = ThreadLocal.withInitial(WorkMemo::new);

    private static WorkMemo workMemo(State st) {
        WorkMemo m = WMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.fhOk, false);
            java.util.Arrays.fill(m.bfOk, false);
            m.gen = st.epoch;
        }
        return m;
    }

    private static int memoSlot1024(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 1023;
    }

    private static volatile State STATE = new State(com.wegener.util.SeedEpoch.erosion());

    /** 当前侵蚀状态纪元号（供密度函数线程缓存失效判定）。 */
    public static long epoch() {
        return STATE.epoch;
    }

    static boolean isStage1LodMode() {
        return workMemo(STATE).stage1LodMode;
    }

    public static void bindSeed(long seed) {
        long epoch = com.wegener.util.SeedEpoch.nextErosion();
        STATE = new State(epoch);
        AlluvialDeposit.resetEpoch(epoch);
        VolcanicCraterLakes.clearState();
        Ponds.bindSeed(seed);
        GlacialPiedmontLakes.bindSeed(seed);
        Creeks.bindSeed(seed);
        Oxbows.bindSeed(seed);
        CoralAtolls.bindSeed(seed);
        OceanLandforms.bindSeed(seed);
        CoastalDynamics.bindSeed(seed);
        SaltPlayas.bindSeed(seed);
        GlacialCirques.bindSeed(seed);
        GreatMarshes.bindSeed(seed);
        KarstTarns.bindSeed(seed);
        PiedmontSprings.bindSeed(seed);
        MountainFastScape.bindSeed(seed);
        BiomeMicroLandforms.clearState();
    }

    /** 释放侵蚀及全部协作者静态缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        long epoch = com.wegener.util.SeedEpoch.nextErosion();
        STATE = new State(epoch);
        AlluvialDeposit.resetEpoch(epoch);
        VolcanicCraterLakes.clearState();
        Ponds.clearState();
        Creeks.clearState();
        Oxbows.clearState();
        CoralAtolls.clearState();
        OceanLandforms.clearState();
        CoastalDynamics.clearState();
        SaltPlayas.clearState();
        GlacialCirques.clearState();
        GlacialPiedmontLakes.clearState();
        GreatMarshes.clearState();
        KarstTarns.clearState();
        PiedmontSprings.clearState();
        MountainFastScape.clearState();
        BiomeMicroLandforms.clearState();
    }

    /** 全局高程 C² 软上限收尖（{@code h <= 398} 恒等），供地形与水体层统一高程基准。 */
    public static double softTopCap(double h) {
        return ElevationCap.softTopCap(h);
    }

    /** 海岸动力学与海洋地貌施加后的连续高程面（Stage 7；已彻底废除事后填坑层，改由 InlandBasins 32m 连通组分水量平衡统一裁决水体与干盆）。 */
    static double postCoastHeight(double x, double z) {
        double result = preTarnHeight(x, z);
        result = CoralAtolls.apply(x, z, result);
        result = CoastalDynamics.apply(x, z, result);
        return OceanLandforms.apply(x, z, result);
    }

    /** 火山口叠加后的内陆连续高程面。 */
    static double preTarnHeight(double x, double z) {
        return withCrater(x, z, finalNoCrater(x, z));
    }

    /** 最终地形高程（不写入共享区块缓存）：供 DH 精细 LOD 复用 live 缓存且不污染/挤出服务器活区块。 */
    public static double finalHeightNoCacheWrite(double x, double z) {
        WorkMemo wm = workMemo(STATE);
        boolean prev = wm.skipCacheWrite;
        wm.skipCacheWrite = true;
        try {
            return finalHeight(x, z);
        } finally {
            wm.skipCacheWrite = prev;
        }
    }

    /** 切换当前线程的 Stage-1 远景 LOD 模式。 */
    public static boolean setStage1LodMode(boolean enabled) {
        WorkMemo wm = workMemo(STATE);
        boolean prev = wm.stage1LodMode;
        wm.stage1LodMode = enabled;
        return prev;
    }

    /** 最终地形高程（密度函数用）。 */
    public static double finalHeight(double x, double z) {
        State st = STATE;
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        WorkMemo wm = workMemo(st);
        int slot = memoSlot1024(qx, qz);
        if (wm.fhOk[slot] && wm.fhQx[slot] == qx && wm.fhQz[slot] == qz) return wm.fhV[slot];
        long k = com.wegener.util.HashKeys.of(qx, qz);
        long lbx = qx >> 2, lbz = qz >> 2;
        boolean intCol = (qx & 3L) == 0L && (qz & 3L) == 0L && lbx == (int) lbx && lbz == (int) lbz;
        double result;
        double cInt = intCol ? (wm.skipCacheWrite ? st.colsInt.getIfPresent((int) lbx, (int) lbz) : st.colsInt.get((int) lbx, (int) lbz)) : Double.NaN;
        if (!Double.isNaN(cInt)) {
            result = cInt;
        } else {
            double[] fracCached = intCol ? null : st.colsFrac.get(k);
            if (fracCached != null) {
                result = fracCached[0];
            } else {
                double sx = intCol ? (double) (int) lbx : qx * 0.25;
                double sz = intCol ? (double) (int) lbz : qz * 0.25;
                result = postCoastHeight(sx, sz);
                result = softTopCap(result);
                if (!wm.skipCacheWrite) {
                    if (intCol) {
                        st.colsInt.put((int) lbx, (int) lbz, result);
                    } else {
                        if (st.colsFrac.size() > FRAC_CACHE_MAX) st.colsFrac.clear();
                        st.colsFrac.put(k, new double[]{result});
                    }
                }
            }
        }
        wm.fhQx[slot] = qx; wm.fhQz[slot] = qz; wm.fhV[slot] = result; wm.fhOk[slot] = true;
        return result;
    }

    /** Stage 5 中小尺度起伏层覆盖（近水渐隐与落水洞/冲积扇/大泽保护）。 */
    static double withRelief(double x, double z, double h) {
        long seed = com.wegener.climate.MacroClimate.seed();
        double dk = (h > 62.0 && h < 98.0) ? com.wegener.terrain.Relief.coastalDrownedKarstDelta(x, z, h) : 0.0;
        double sf = h < 60.5 ? com.wegener.terrain.Relief.seafloorRelief(x, z, h) : 0.0;
        double fc = WaterMask.inlandReliefFade(x, z, h);
        if (fc <= 0 && dk >= 0 && sf == 0.0) {
            double hBase = h + shorelineIrregularity(seed, x, z, h, Double.NaN, Double.NaN, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, Double.NaN, Double.NaN, false);
            return hBase + salinePaleoTerrace(x, z, hBase, Double.NaN);
        }
        double osFade = -1.0;
        double seaMask = 1.0;
        boolean maskReady = false;
        if (sf != 0.0) {
            double maskBlend = sstep(40.0, 48.0, h);
            if (maskBlend > 0.0) {
                osFade = MacroHydro.openSeaFade(x, z);
                double lf = MacroHydro.lakeShoreFade(x, z, h, 12.0);
                seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
                maskReady = true;
                sf *= (1.0 - maskBlend) + maskBlend * seaMask;
            }
        }
        if (fc <= 0 && dk >= 0) {
            double hBase = h + sf + shorelineIrregularity(seed, x, z, h, Double.NaN, Double.NaN, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, Double.NaN, Double.NaN, false);
            return hBase + salinePaleoTerrace(x, z, hBase, Double.NaN);
        }
        double riverFade = MacroHydro.riverReliefFade(x, z);
        if (riverFade <= 0) return h + sf;
        double creekDist = Creeks.edgeDistance(x, z, 68.0, false);
        if (creekDist <= 6.0) return h + sf;
        double sinkFade = h > 64.5 ? KarstTarns.reliefFade(x, z) : 1.0;
        if (dk < 0.0) {
            if (!maskReady) {
                osFade = MacroHydro.openSeaFade(x, z);
                double lf = MacroHydro.lakeShoreFade(x, z, h, 12.0);
                seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
            }
            if (seaMask <= 1e-4 || sinkFade <= 1e-4) {
                dk = 0.0;
            } else {
                double creekFade = sstep(6.0, 18.0, creekDist);
                double lp = MacroHydro.lakeProtectFade(x, z, h, 14.0);
                dk *= riverFade * creekFade * WaterMask.calderaFloor(x, z, 0.3)
                    * WaterMask.youngVolcanoConeFade(x, z) * lp * seaMask
                    * GreatMarshes.reliefFade(x, z) * AlluvialDeposit.alluvialFanReliefFade(x, z) * sinkFade;
            }
        }
        if (fc <= 0) {
            double hBase = h + dk + sf + shorelineIrregularity(seed, x, z, h, riverFade, creekDist, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, riverFade, creekDist, false);
            return hBase + salinePaleoTerrace(x, z, hBase, riverFade);
        }
        WorkMemo wm = workMemo(STATE);
        double[] rp = wm.rp4;
        com.wegener.terrain.Relief.partsInto4(x, z, h, rp);
        double[] fsReg = wm.fsReg;
        double fsDetail = MountainFastScape.samplePlayerDetail(x, z, h, riverFade, creekDist, fsReg);
        double rp0 = rp[0], rp1 = rp[1], rp3 = rp[3];
        if ((rp0 == 0 && rp1 == 0 && rp3 == 0 && fsDetail == 0.0) || sinkFade <= 0.0) {
            double hBase = h + dk + sf + shorelineIrregularity(seed, x, z, h, riverFade, creekDist, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, riverFade, creekDist, false);
            return hBase + salinePaleoTerrace(x, z, hBase, riverFade);
        }
        double fsDamp = 1.0 - 0.65 * fsReg[0];
        rp0 *= fsDamp;
        rp3 *= fsDamp;
        double r = (0.6 * rp0 + rp1 + rp3 + fsDetail) * sinkFade;
        if (r < 0.0) {
            if (h < 76.0) {
                double du = deltaU(x, z);
                if (du < 1.35) r *= sstep(1.05, 1.35, du);
            }
            r *= AlluvialDeposit.alluvialFanReliefFade(x, z);
        }
        if (r > 0 && h > 405) {
            double wTop = sstep(405, 435, h);
            double cap = Math.max(12.0, 454.0 - h);
            double rCap = cap * r / Math.sqrt(cap * cap + r * r);
            r = r * (1.0 - wTop) + wTop * rCap;
        }
        if (r > 0 && h < 102.0) {
            double inlandW = WaterMask.inlandLowlandFade(x, z, h);
            double wCoast = 1.0 - sstep(74.0, 102.0, h);
            double clearanceW = sstep(63.25, 69.00, h);
            double capCoast = 1.5 + (1.1 + 17.4 * clearanceW) * inlandW + 0.45 * Math.max(0.0, h - 64.0);
            double rCoast = capCoast * r / Math.sqrt(capCoast * capCoast + r * r);
            r = r + (rCoast - r) * wCoast;
        }
        if (h >= 62.95) r = Math.max(r, Math.min(64.0, h) - h);
        double res = h + WaterMask.relief(x, z, h, r, riverFade, creekDist) + dk + sf;
        double shoreJit = shorelineIrregularity(seed, x, z, h, riverFade, creekDist, false);
        double basinMicro = inlandFlatBasinMicroRelief(seed, x, z, h, riverFade, creekDist, false);
        double out = res + shoreJit + basinMicro;
        return out + salinePaleoTerrace(x, z, out, riverFade);
    }

    private static double salinePaleoTerrace(double x, double z, double h, double riverFade) {
        double[] ctx = MacroHydro.lakeShoreContext(x, z, h);
        if (ctx == null || ctx[3] <= 0.5) return 0.0;
        double above = h - ctx[0];
        double span = Math.min(9.5, ctx[1] - ctx[0]);
        if (above <= 0.6 || above >= span) return 0.0;
        double rf = Double.isNaN(riverFade) ? MacroHydro.riverReliefFade(x, z) : riverFade;
        if (rf <= 1e-4) return 0.0;
        double env = sstep(0.6, 1.6, above) * (1.0 - sstep(span - 1.5, span, above)) * rf;
        return 0.32 * Math.sin(2.0 * Math.PI * above / 2.8) * env;
    }

    private static double inlandFlatBasinMicroRelief(long seed, double x, double z, double h,
                                                     double riverFade, double creekDist, boolean coarse) {
        double f = WaterMask.inlandFlatBasinFade(x, z, h);
        if (f <= 1e-4) return 0.0;
        if (Double.isNaN(riverFade)) riverFade = MacroHydro.riverReliefFade(x, z);
        if (riverFade <= 1e-4) return 0.0;
        double crkW = 1.0;
        if (!coarse) {
            if (Double.isNaN(creekDist)) creekDist = Creeks.edgeDistance(x, z, 68.0, false);
            crkW = sstep(6.0, 20.0, creekDist);
            if (crkW <= 1e-4) return 0.0;
        }
        double pondW = coarse ? 1.0 : Ponds.reliefFactor(x, z, h, true);
        if (pondW <= 1e-4) return 0.0;
        double lakeW = Math.min(MacroHydro.lakeProtectFade(x, z, h, 16.0), MacroHydro.lakeShoreFade(x, z, h, 15.5));
        if (lakeW <= 1e-4) return 0.0;
        double mask = f * riverFade * crkW * pondW * lakeW
            * GreatMarshes.reliefFade(x, z)
            * WaterMask.calderaFloor(x, z, 0.3) * WaterMask.youngVolcanoConeFade(x, z);
        if (mask <= 1e-4) return 0.0;
        double n1 = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xB06F1L, x, z, 96.0, 3, 0.52);
        double n2 = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xB06F2L, x, z, 36.0, 2, 0.5);
        return 1.85 * sstep(0.32, 0.85, 0.68 * n1 + 0.32 * n2) * mask;
    }

    private static double shorelineIrregularity(long seed, double x, double z, double h,
                                                double riverFade, double creekDist, boolean coarse) {
        if (h < 56.5 || (Double.isFinite(riverFade) && riverFade <= 1e-4)) return 0.0;
        double lkEnv = MacroHydro.lakeShoreIrregMask(x, z, h);
        boolean highLake = lkEnv > 1e-4;
        boolean inlandSeaBand = !highLake && h >= 57.5 && h <= 65.5
            && MacroHydro.hasCoarseSeaNear(x, z) && MacroHydro.inlandSea(x, z);
        if (!highLake && !inlandSeaBand) return 0.0;

        double env = highLake
            ? lkEnv
            : sstep(57.5, 61.5, h) * (1.0 - sstep(63.4, 65.5, h));
        if (env <= 1e-4) return 0.0;

        if (Double.isNaN(riverFade)) {
            riverFade = MacroHydro.riverReliefFade(x, z);
            if (riverFade <= 1e-4) return 0.0;
        }
        double crkW = 1.0;
        if (!coarse) {
            if (Double.isNaN(creekDist)) creekDist = Creeks.edgeDistance(x, z, 68.0, false);
            crkW = sstep(6.0, 20.0, creekDist);
            if (crkW <= 1e-4) return 0.0;
        }
        double pondW = coarse ? 1.0 : Ponds.reliefFactor(x, z, h, true);
        double mask = env * riverFade * crkW * pondW
            * GreatMarshes.reliefFade(x, z)
            * AlluvialDeposit.lakeDeltaReliefFade(x, z)
            * WaterMask.calderaFloor(x, z, 0.3) * WaterMask.youngVolcanoConeFade(x, z);
        if (mask <= 1e-4) return 0.0;

        double wx = x + 45.0 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x540E1L, x, z, 140.0, 2, 0.5);
        double wz = z + 45.0 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x540E2L, x, z, 140.0, 2, 0.5);
        double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x540E3L, wx, wz, 210.0, 3, 0.52);
        double cape;
        if (highLake) {
            cape = 2.4 * Math.max(0.0, n);
        } else {
            double raw = 3.4 * n - 0.15;
            double negFade = 1.0 - sstep(63.6, 64.2, h);
            cape = raw >= 0.0 ? raw : raw * negFade;
        }
        return cape * mask;
    }

    /** Stage 4 起伏层前统一刻槽阶段：小溪 → 小湖 → 山麓湖 → 牛轭湖 → 干盐盘 → 冰斗 → 山前泉 → 干喀斯特落水洞，后接 {@link #withRelief}。 */
    static double finalNoCrater(double x, double z) {
        double result = Drainage.carve(x, z, baseFinal(x, z));
        result = Ponds.carve(x, z, result);
        result = GlacialPiedmontLakes.carve(x, z, result);
        result = Oxbows.carve(x, z, result);
        result = SaltPlayas.carve(x, z, result);
        result = GlacialCirques.carve(x, z, result);
        result = PiedmontSprings.carve(x, z, result);
        result = KarstTarns.carve(x, z, result);
        return withRelief(x, z, result);
    }

    // ===== 火山口湖（委托 VolcanicCraterLakes）=====

    public static double[] crater(double x, double z) {
        return VolcanicCraterLakes.crater(x, z);
    }

    static double[] calderaLake(double[] vo, double re) {
        return VolcanicCraterLakes.calderaLake(vo, re);
    }

    static double withCrater(double x, double z, double h) {
        return VolcanicCraterLakes.withCrater(x, z, h);
    }

    public static int[] craterFluid(double x, double z) {
        return VolcanicCraterLakes.craterFluid(x, z);
    }

    public static int[] craterFluidForBed(double x, double z, double finalBed) {
        return VolcanicCraterLakes.craterFluidForBed(x, z, finalBed);
    }

    public static int[] craterFluidForBedCoarse(double x, double z, double finalBed) {
        return VolcanicCraterLakes.craterFluidForBedCoarse(x, z, finalBed);
    }

    // ===== 粗尺度 LOD =====

    public static double coarseLodHeight(double x, double z) {
        State st = STATE;
        return coarseLodHeightInternal(st, x, z, workMemo(st).stage1LodMode, 5);
    }

    public static double coarseLodHeight(double x, double z, int detailLevel) {
        if (detailLevel >= 7) {
            return softTopCap(MacroTerrain.height(x, z));
        }
        return coarseLodHeightInternal(STATE, x, z, detailLevel >= 2, detailLevel);
    }

    static double coarseLodHeightForStage(double x, double z, boolean stage1) {
        return coarseLodHeightInternal(STATE, x, z, stage1, 5);
    }

    private static double coarseLodHeightInternal(State st, double x, double z, boolean stage1, int detailLevel) {
        double result = coarsePreCrater(st, x, z, stage1);
        if (detailLevel <= 4 && (result >= 62.0 || (detailLevel <= 2 && MacroHydro.inlandSea(x, z)))) {
            WorkMemo wm = workMemo(st);
            boolean prevSkip = wm.skipCacheWrite;
            wm.skipCacheWrite = true;
            try {
                if (detailLevel <= 2) {
                    double[] crk = Creeks.at(x, z);
                    if (crk[0] != Double.MAX_VALUE && crk[1] >= 2.8) {
                        double carved = crk[4];
                        if (crk[0] <= crk[1]) {
                            double effLv = crk[2];
                            if (effLv > result - 0.25 && result > 63.5 && (crk[5] > 0.05 || effLv > result + 0.80)) {
                                effLv = Math.min(effLv, result - 0.25);
                            }
                            double minBed = Drainage.carveBed(crk[0], crk[1], effLv, Math.max(0.65, crk[3]));
                            if (minBed < carved) carved = minBed;
                        }
                        if (carved < result) {
                            result = carved;
                        } else if (crk[0] <= crk[1] && carved - result <= 4.0
                                && Double.isNaN(MacroHydro.waterLevelRaw(x, z))) {
                            result = carved;
                        }
                    }
                    if (result >= 64.0 && result <= 184.0) {
                        result = GlacialPiedmontLakes.carve(x, z, result);
                    }
                } else if (result >= 64.0 && result <= 184.0) {
                    result = carveGlacialPiedmontCoarse(x, z, result);
                }
            } finally {
                wm.skipCacheWrite = prevSkip;
            }
        }
        result = VolcanicCraterLakes.withCraterCoarse(x, z, result, stage1);
        result = CoralAtolls.apply(x, z, result);
        result = CoastalDynamics.applyCoarse(x, z, result);
        result = OceanLandforms.applyCoarse(x, z, result);
        result = SaltPlayas.carveCoarse(x, z, result);
        return softTopCap(result);
    }

    /** d3..d4 中远景冰川山麓湖刻槽（基于 {@link GlacialPiedmontLakes#infoAt}，严禁触发 {@code Creeks} 查询）。 */
    private static double carveGlacialPiedmontCoarse(double x, double z, double h) {
        double[] pi = GlacialPiedmontLakes.infoAt(x, z);
        if (pi == null) return h;
        double rho = pi[0];
        if (rho >= 1.26) return h;
        double baseFade = sstep(64.0, 72.0, h) * (1.0 - sstep(168.0, 184.0, h))
            * Drainage.riverAvoidFade(x, z, 2.0, 14.0);
        if (baseFade <= 0.0) return h;
        double moraine = pi[1] * pi[5];
        if (rho >= 1.04) {
            return h + moraine * baseFade;
        }
        double wTrough = pi[2];
        double troughFloor = Math.max(Ponds.SEA - 18.0, pi[3] - Math.max(5.5, pi[4] - 0.8));
        double floorTarget = Math.max(h - 24.0, Math.min(h, troughFloor));
        return h + ((floorTarget - h) * wTrough + moraine * (1.0 - wTrough * 0.5)) * baseFade;
    }

    public static double baseFinalHeight(double x, double z) {
        return baseFinal(x, z);
    }

    static double coarsePreCrater(double x, double z, boolean stage1) {
        return coarsePreCrater(STATE, x, z, stage1);
    }

    private static double coarsePreCrater(State st, double x, double z, boolean stage1) {
        double baseH = stage1 ? preTalusStage1(st, x, z) : preTalus(st, x, z);
        double result = GreatMarshes.carve(x, z, baseH);
        if (result < 60.5) {
            double sf = com.wegener.terrain.Relief.seafloorRelief(x, z, result);
            if (sf != 0.0) {
                double maskBlend = sstep(40.0, 48.0, result);
                if (maskBlend > 0.0) {
                    double osFade = MacroHydro.openSeaFade(x, z);
                    double lf = MacroHydro.lakeShoreFade(x, z, result, 12.0);
                    double seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
                    sf *= (1.0 - maskBlend) + maskBlend * seaMask;
                }
            }
            result += sf;
        }
        double hPreRelief = result;
        double fc = WaterMask.inlandReliefFade(x, z, result);
        if (fc > 0.0) {
            double riverFade = MacroHydro.riverReliefFade(x, z);
            if (riverFade > 0.0) {
                WorkMemo wm = workMemo(st);
                double[] rp = wm.rp4;
                com.wegener.terrain.Relief.partsInto4Coarse(x, z, result, rp);
                double fsDamp = 1.0;
                if (result >= 63.5) {
                    if (stage1) {
                        double[] md = wm.mDiss4;
                        if (MountainFastScape.sampleMacroDissectionInto(x, z, md)) {
                            double sig = Math.max(md[3], Math.max(Math.abs(md[0]), 48.0 * md[1]));
                            fsDamp = 1.0 - 0.65 * sstep(3.0, 12.0, sig);
                        }
                    } else {
                        fsDamp = 1.0 - 0.65 * MountainFastScape.regimeWeight(x, z);
                    }
                }
                rp[0] *= fsDamp;
                rp[3] *= fsDamp;
                double r = 0.6 * rp[0] + rp[1] + rp[3];
                if (r < 0.0) {
                    if (result < 76.0) {
                        double du = deltaU(x, z);
                        if (du < 1.35) r *= sstep(1.05, 1.35, du);
                    }
                    r *= AlluvialDeposit.alluvialFanReliefFade(x, z);
                }
                if (r != 0.0) {
                    if (r > 0 && result > 405) {
                        double wTop = sstep(405, 435, result);
                        double cap = Math.max(12.0, 454.0 - result);
                        double rCap = cap * r / Math.sqrt(cap * cap + r * r);
                        r = r * (1.0 - wTop) + wTop * rCap;
                    }
                    if (r > 0 && result < 102.0) {
                        double inlandW = WaterMask.inlandLowlandFade(x, z, result);
                        double wCoast = 1.0 - sstep(74.0, 102.0, result);
                        double clearanceW = sstep(63.25, 65.00, result);
                        double capCoast = 1.5 + (1.1 + 17.4 * clearanceW) * inlandW + 1.15 * Math.max(0.0, result - 64.0);
                        double rCoast = capCoast * r / Math.sqrt(capCoast * capCoast + r * r);
                        r = r + (rCoast - r) * wCoast;
                    }
                    if (result >= 62.95) r = Math.max(r, Math.min(64.0, result) - result);
                    r *= riverFade * WaterMask.calderaFloor(x, z, 0.3) * WaterMask.youngVolcanoReliefFade(x, z);
                    if (r != 0.0) r = GreatMarshes.applyReliefMask(x, z, result, r);
                    if (r < 0) {
                        r *= MacroHydro.lakeProtectFade(x, z, result, 12.0) * MacroHydro.lakeShoreFade(x, z, result, 12.0);
                    } else if (r > 0) {
                        double lp = MacroHydro.lakeProtectFade(x, z, result, 16.0);
                        lp = Math.min(lp, MacroHydro.lakeShoreFade(x, z, result, 15.5));
                        r *= lp;
                    }
                    result += r;
                }
            }
        }
        if (hPreRelief > 62.0 && hPreRelief < 98.0) {
            double dk = com.wegener.terrain.Relief.coastalDrownedKarstDelta(x, z, hPreRelief);
            if (dk < 0.0) {
                double osFade = MacroHydro.openSeaFade(x, z);
                double lf = MacroHydro.lakeShoreFade(x, z, hPreRelief, 12.0);
                double seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
                if (seaMask > 1e-4) {
                    double riverFade = MacroHydro.riverReliefFade(x, z);
                    if (riverFade > 0.0) {
                        double lp = MacroHydro.lakeProtectFade(x, z, hPreRelief, 14.0);
                        result += dk * riverFade * WaterMask.calderaFloor(x, z, 0.3)
                            * WaterMask.youngVolcanoConeFade(x, z) * lp * seaMask
                            * GreatMarshes.reliefFade(x, z) * AlluvialDeposit.alluvialFanReliefFade(x, z);
                    }
                }
            }
        }
        long seed = com.wegener.climate.MacroClimate.seed();
        double riverFadeCoarse = MacroHydro.riverReliefFade(x, z);
        result += shorelineIrregularity(seed, x, z, hPreRelief, riverFadeCoarse, 999.0, true)
            + inlandFlatBasinMicroRelief(seed, x, z, hPreRelief, riverFadeCoarse, 999.0, true);
        return result + salinePaleoTerrace(x, z, result, riverFadeCoarse);
    }

    // ===== 子地貌与水体公开查询门面 =====

    public static double creekDistance(double x, double z) {
        double[] c = Creeks.at(x, z);
        return c[0] == Double.MAX_VALUE ? Double.POSITIVE_INFINITY : Math.max(0, c[0] - c[1]);
    }

    public static double pondRho(double x, double z) {
        double[] pn = Ponds.near(x, z);
        return pn == null ? Double.POSITIVE_INFINITY : pn[0];
    }

    public static double pondRhoWithin(double x, double z, double maxRho) {
        double[] pn = Ponds.nearWithin(x, z, maxRho);
        return pn == null ? Double.POSITIVE_INFINITY : pn[0];
    }

    public static boolean hasPondWithin(double x, double z, double r) {
        return Ponds.anyWithin(x, z, r);
    }

    static boolean wetWithin(double x, double z, double r) {
        for (int ring = 0; ring <= 2; ring++) {
            int n = ring == 0 ? 1 : 8;
            for (int k = 0; k < n; k++) {
                double a = k * Math.PI / 4, rr = r * ring / 2.0;
                double px = x + rr * Math.cos(a), pz = z + rr * Math.sin(a);
                if (MacroHydro.valleyNorm(px, pz) < 2) return true;
                double[] c = Creeks.at(px, pz);
                if (c[0] != Double.MAX_VALUE && c[0] < c[1] + 12) return true;
                if (!Double.isNaN(MacroHydro.lakeWaterLevel(px, pz))) return true;
            }
        }
        return Ponds.anyWithin(x, z, r);
    }

    static {
        AlluvialDeposit.resetEpoch(STATE.epoch);
        com.wegener.terrain.Relief.setWaterProbe(MacroErosion::wetWithin);
    }

    /** 刻溪前的最终面（列级缓存）。 */
    static double baseFinal(double x, double z) {
        State st = STATE;
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        WorkMemo wm = workMemo(st);
        int slot = memoSlot1024(qx, qz);
        if (wm.bfOk[slot] && wm.bfQx[slot] == qx && wm.bfQz[slot] == qz) return wm.bfV[slot];
        long lbx = qx >> 2, lbz = qz >> 2;
        double result;
        if ((qx & 3L) == 0L && (qz & 3L) == 0L && lbx == (int) lbx && lbz == (int) lbz) {
            int bx = (int) lbx, bz = (int) lbz;
            double cached = wm.skipCacheWrite ? st.bcolsInt.getIfPresent(bx, bz) : st.bcolsInt.get(bx, bz);
            if (!Double.isNaN(cached)) {
                result = cached;
            } else {
                result = compute(st, bx, bz);
                if (!wm.skipCacheWrite) {
                    st.bcolsInt.put(bx, bz, result);
                }
            }
        } else {
            long k = com.wegener.util.HashKeys.of(qx, qz);
            double[] cached = st.bcolsFrac.get(k);
            if (cached != null) {
                result = cached[0];
            } else {
                result = compute(st, qx * 0.25, qz * 0.25);
                if (!wm.skipCacheWrite) {
                    if (st.bcolsFrac.size() > FRAC_CACHE_MAX) st.bcolsFrac.clear();
                    st.bcolsFrac.put(k, new double[]{result});
                }
            }
        }
        wm.bfQx[slot] = qx; wm.bfQz[slot] = qz; wm.bfV[slot] = result; wm.bfOk[slot] = true;
        return result;
    }

    public static double creekWater(double x, double z) {
        return Creeks.water(x, z);
    }

    public static double pondWater(double x, double z) {
        return Ponds.water(x, z, finalHeight(x, z));
    }

    public static double pondWater(double x, double z, double finalBed) {
        return Ponds.water(x, z, finalBed);
    }

    public static double[] pondShoreContext(double x, double z) {
        return Ponds.shoreContext(x, z);
    }

    public static double oxbowWater(double x, double z) {
        return Oxbows.water(x, z, finalHeight(x, z));
    }

    public static double oxbowWater(double x, double z, double finalBed) {
        return Oxbows.water(x, z, finalBed);
    }

    public static boolean hasKarstTarnWithin(double x, double z, double r) {
        return KarstTarns.anyWithin(x, z, r);
    }

    public static double[] karstSinkholeInfo(double x, double z) {
        return KarstTarns.sinkholeInfo(x, z);
    }

    public static double saltPlayaWater(double x, double z) {
        return SaltPlayas.water(x, z, finalHeight(x, z));
    }

    public static double saltPlayaWater(double x, double z, double finalBed) {
        return SaltPlayas.water(x, z, finalBed);
    }

    public static double saltPlayaWaterCoarse(double x, double z, double finalBed) {
        return SaltPlayas.waterCoarse(x, z, finalBed);
    }

    public static double glacialTarnWater(double x, double z) {
        return GlacialCirques.water(x, z, finalHeight(x, z));
    }

    public static double glacialTarnWater(double x, double z, double finalBed) {
        return GlacialCirques.water(x, z, finalBed);
    }

    public static double piedmontLakeWater(double x, double z) {
        return GlacialPiedmontLakes.water(x, z, finalHeight(x, z));
    }

    public static double piedmontLakeWater(double x, double z, double finalBed) {
        return GlacialPiedmontLakes.water(x, z, finalBed);
    }

    /** DH 中近景 LOD 专用冰川山麓湖水面查询（不写入 {@code bcolsInt}/{@code colsInt} 活区块缓存）。 */
    public static double glacialPiedmontWater(double x, double z, double finalBed) {
        WorkMemo wm = workMemo(STATE);
        boolean prevSkip = wm.skipCacheWrite;
        wm.skipCacheWrite = true;
        try {
            return GlacialPiedmontLakes.water(x, z, finalBed);
        } finally {
            wm.skipCacheWrite = prevSkip;
        }
    }

    /** DH {@code d2} 专用宽常流溪流槽水面查询（不写入 {@code bcolsInt}/{@code colsInt} 活区块缓存）。 */
    public static double wideCreekWaterCoarseForBed(double x, double z, double minHalfWidth, double finalBed) {
        WorkMemo wm = workMemo(STATE);
        boolean prevSkip = wm.skipCacheWrite;
        wm.skipCacheWrite = true;
        try {
            return Drainage.wideCreekWaterForBed(x, z, minHalfWidth, finalBed);
        } finally {
            wm.skipCacheWrite = prevSkip;
        }
    }

    /** DH {@code d2..d4} 专用冰川山麓湖终碛信息查询（不写入 {@code bcolsInt}/{@code colsInt} 活区块缓存）。 */
    public static double[] glacialPiedmontInfoCoarse(double x, double z) {
        WorkMemo wm = workMemo(STATE);
        boolean prevSkip = wm.skipCacheWrite;
        wm.skipCacheWrite = true;
        try {
            return GlacialPiedmontLakes.infoAt(x, z);
        } finally {
            wm.skipCacheWrite = prevSkip;
        }
    }

    public static double[] saltPlayaInfo(double x, double z) {
        return SaltPlayas.infoAt(x, z);
    }

    public static double[] saltPlayaInfoForBed(double x, double z, double finalBed) {
        return SaltPlayas.infoAtForBed(x, z, finalBed, false);
    }

    public static double[] saltPlayaInfoForBed(double x, double z, double hBed, boolean coarse) {
        return SaltPlayas.infoAtForBed(x, z, hBed, coarse);
    }

    public static double[] coralAtollInfo(double x, double z) {
        return CoralAtolls.infoAt(x, z);
    }

    public static double[] guyotInfo(double x, double z) {
        return OceanLandforms.guyotInfo(x, z);
    }

    public static double[] blueHoleInfo(double x, double z) {
        return OceanLandforms.blueHoleInfo(x, z);
    }

    public static double[] coldSeepInfo(double x, double z) {
        return OceanLandforms.coldSeepInfo(x, z);
    }

    public static double[] glacialCirqueInfo(double x, double z) {
        return GlacialCirques.infoAt(x, z);
    }

    public static double[] glacialPiedmontInfo(double x, double z) {
        return GlacialPiedmontLakes.infoAt(x, z);
    }

    public static double piedmontSpringWater(double x, double z) {
        return PiedmontSprings.water(x, z, finalHeight(x, z));
    }

    public static double piedmontSpringWater(double x, double z, double finalBed) {
        return PiedmontSprings.water(x, z, finalBed);
    }

    public static double[] piedmontSpringInfo(double x, double z) {
        return PiedmontSprings.infoAt(x, z);
    }

    public static double[] piedmontSpringCell(int gx, int gz) {
        return PiedmontSprings.probeCell(gx, gz);
    }

    public static double greatMarshWater(double x, double z) {
        return GreatMarshes.water(x, z, finalHeight(x, z));
    }

    public static double greatMarshWater(double x, double z, double finalBed) {
        return GreatMarshes.water(x, z, finalBed);
    }

    public static double alignRiverWithGreatMarsh(double x, double z, double riverWL, double finalBed) {
        return GreatMarshes.alignRiverWater(x, z, riverWL, finalBed);
    }

    public static double[] greatMarshInfo(double x, double z) {
        return GreatMarshes.infoAt(x, z);
    }

    public static double[] greatMarshCellSummary(int cx, int cz) {
        return GreatMarshes.cellSummary(cx, cz);
    }

    /** 结构化地质勘探采样结果（纯 Java 离线可测，供地质锤、/wegener info 与服务端同步包统一复用）。 */
    public record GeologySurvey(
        int x, int z, int surfaceY, int sampleY,
        double temperatureC, double precipitation,
        String tectonicCode,
        String primaryRockCode, String secondaryRockCode,
        String depthRockCode,
        String oreProvinceCode, String extraOreCodes, int oreTier, int oreAccentRgb,
        String landformCode, String secondaryLandformCode,
        String macroContextCodes, String caveCode,
        String biomeId
    ) {}

    public static java.util.List<String> detectVisibleLandforms(
            int x, int y, int z, double hFinal, double[] tg, double[] g, ClimateZone zone) {
        return GeologySurveyService.detectVisibleLandforms(x, y, z, hFinal, tg, g, zone);
    }

    public static java.util.List<String> detectMacroBackground(double[] tg) {
        return GeologySurveyService.detectMacroBackground(tg);
    }

    public static String detectCaveCode(int[] cave) {
        return GeologySurveyService.detectCaveCode(cave);
    }

    public static String geologyInfoReport(int x, int z) {
        return GeologySurveyService.geologyInfoReport(x, z);
    }

    public static GeologySurvey geologySurvey(int x, int z) {
        return GeologySurveyService.geologySurvey(x, z);
    }

    public static GeologySurvey geologySurvey(int x, int y, int z) {
        return GeologySurveyService.geologySurvey(x, y, z);
    }

    public static int oxbowBiomeHint(double x, double z) {
        return Oxbows.biomeHint(x, z);
    }

    public static java.util.List<double[]> ponds(int gx, int gz) {
        return Ponds.list(gx, gz);
    }

    public static java.util.List<double[]> pondDetails(int gx, int gz) {
        return Ponds.listDetails(gx, gz);
    }

    public static java.util.List<double[][]> creekLines(int cx, int cz) {
        return Creeks.polylines(cx, cz);
    }

    // ===== Stage 2–3 沉积 + FastScape 基准 + 碎屑坡 talus =====

    static double preTalusForMarsh(double x, double z, double hydroH) {
        return preTalusFromHydro(STATE, x, z, hydroH);
    }

    static double preTalus(State st, double x, double z) {
        return preTalusFromHydro(st, x, z, MacroHydro.finalHeight(x, z));
    }

    static double macroBaseForPondScreen(double x, double z) {
        return preTalusStage1(STATE, x, z);
    }

    private static double preTalusStage1(State st, double x, double z) {
        double hydroH = MacroHydro.finalHeight(x, z);
        double dep = AlluvialDeposit.deposit(x, z, hydroH);
        return MountainFastScape.applyMacroBaseForPond(x, z, hydroH, dep, 0.0);
    }

    private static double preTalusFromHydro(State st, double x, double z, double hydroH) {
        double dep = AlluvialDeposit.deposit(x, z, hydroH);
        return MountainFastScape.applyBase(x, z, hydroH, dep, 0.0);
    }

    static double compute(State st, double x, double z) {
        return GreatMarshes.carve(x, z, computePreMarsh(st, x, z));
    }

    private static double computePreMarsh(State st, double x, double z) {
        double h = preTalus(st, x, z);
        double vwt = MacroHydro.valleyWeight(x, z);
        if (vwt >= 1) return Math.min(h, AlluvialDeposit.mouthCap(x, z, h));
        double fsReg = h >= 63.5 ? MountainFastScape.regimeWeight(x, z) : 0.0;
        double talusYield = 1.0 - 0.85 * fsReg;
        double lift = 0, drop = 0;
        for (int i = 0; i < 4; i++) {
            double hn = talusRef(st, x + TALUS_DX[i], z + TALUS_DZ[i]);
            double maxDrop = hn - BASE * TALUS_SLOPE;
            if (h < maxDrop && hn > h) {
                double raw = Math.min(maxDrop - h, hn - h);
                lift = Math.max(lift, (raw * TALUS_MAX_LIFT) / (TALUS_MAX_LIFT + raw));
            }
            double minRise = hn + BASE * TALUS_SLOPE;
            if (h > minRise && hn < h) {
                double raw = Math.min(h - minRise, h - hn);
                drop = Math.max(drop, (raw * TALUS_MAX_LIFT) / (TALUS_MAX_LIFT + raw));
            }
        }
        h += lift * (1 - vwt) * talusYield;
        if (drop > 0.0 && h < 210.0) {
            double[] g = com.wegener.terrain.Geology.atInto(x, z, workMemo(st).g12);
            double softRetreat = sstep(0.45, 0.85, g[com.wegener.terrain.Geology.SOFT])
                * (1.0 - sstep(0.25, 0.55, g[com.wegener.terrain.Geology.BASEMENT]))
                * (1.0 - sstep(160.0, 210.0, h));
            double subaerial = sstep(64.0, 66.5, h);
            if (softRetreat > 1e-4 && subaerial > 0.0) {
                double cut = 0.38 * drop * softRetreat * (1 - vwt) * subaerial * talusYield;
                h = Math.max(64.0, h - cut);
            }
        }
        return Math.min(h, AlluvialDeposit.mouthCap(x, z, h));
    }

    static double talusRef(State st, double x, double z) {
        double u = x / TALUS_GRID, v = z / TALUS_GRID;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double tx = u - i, tz = v - j;
        TalusMemo m = talusMemo(st);
        double a = talusNode(st, m, i, j);
        if (tx == 0 && tz == 0) return a;
        if (tz == 0) {
            double b = talusNode(st, m, i + 1, j);
            return a + (b - a) * tx;
        }
        if (tx == 0) {
            double c = talusNode(st, m, i, j + 1);
            return a + (c - a) * tz;
        }
        double b = talusNode(st, m, i + 1, j), c = talusNode(st, m, i, j + 1), d = talusNode(st, m, i + 1, j + 1);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    private static final class TalusMemo {
        final long[] k = new long[64];
        final double[] v = new double[64];
        final boolean[] valid = new boolean[64];
        long gen = -1;
    }
    private static final ThreadLocal<TalusMemo> TMEMO = ThreadLocal.withInitial(TalusMemo::new);

    private static TalusMemo talusMemo(State st) {
        TalusMemo m = TMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.valid, false);
            m.gen = st.epoch;
        }
        return m;
    }

    private static double talusNode(State st, TalusMemo m, long i, long j) {
        long k = com.wegener.util.HashKeys.of(i, j);
        int slot = (((int) i) * 31 + (int) j) & 63;
        if (m.valid[slot] && m.k[slot] == k) return m.v[slot];
        Double v = st.talusNodes.get(k);
        double h;
        if (v != null) {
            h = v;
        } else {
            h = preTalus(st, i * TALUS_GRID, j * TALUS_GRID);
            if (st.talusNodes.size() > 48_000) st.talusNodes.clear();
            Double prev = st.talusNodes.putIfAbsent(k, h);
            h = prev != null ? prev : h;
        }
        m.k[slot] = k;
        m.v[slot] = h;
        m.valid[slot] = true;
        return h;
    }

    // ===== 沉积地貌委托门面（AlluvialDeposit）=====

    static double mouthCap(State st, double x, double z, double h) {
        return AlluvialDeposit.mouthCap(x, z, h);
    }

    static double deposit(State st, double x, double z, double h3) {
        return AlluvialDeposit.deposit(x, z, h3);
    }

    static java.util.List<double[]> fansNear(int cx, int cz) {
        return AlluvialDeposit.fansNear(cx, cz);
    }

    static double fanU(double[] mo, double x, double z) {
        return AlluvialDeposit.fanU(mo, x, z);
    }

    public static double[] alluvialFanInfo(double x, double z) {
        return AlluvialDeposit.alluvialFanInfo(x, z);
    }

    public static double deltaU(double x, double z) {
        return AlluvialDeposit.deltaU(x, z);
    }

    public static double deltaTidalFactor(double x, double z, double[] mo, double u) {
        return AlluvialDeposit.deltaTidalFactor(x, z, mo, u);
    }

    public static boolean inDeltaWaterwayBuffer(double x, double z, double buf) {
        return AlluvialDeposit.inDeltaWaterwayBuffer(x, z, buf);
    }

    static double[][] depCellsNear(double x, double z) {
        return AlluvialDeposit.depCellsNear(x, z);
    }

    public static double[] lacustrineDeltaInfo(double x, double z) {
        return AlluvialDeposit.lacustrineDeltaInfo(x, z);
    }

    /** 三次平滑阶跃（0..1），用于把硬截断改成连续渐隐。 */
    static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * (3 - 2 * t);
    }
}
