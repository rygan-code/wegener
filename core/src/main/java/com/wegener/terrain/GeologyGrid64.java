package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.BoundedGridCache;
import com.wegener.util.HashKeys;

/**
 * 64 格世界对齐地质—气候—地貌联合节点缓存与插值网格（从 {@link Relief} 拆出）。
 *
 * <p>以具名常量 {@code IDX_*} 替代原 45 元 {@code double[]} 魔法下标，并集中管理
 * 全部 64m/128m/512m 缓存与线程内直接映射 {@link Memo}，由 {@link Relief#clearState()} 统一释放。</p>
 */
public final class GeologyGrid64 {
    private GeologyGrid64() {}

    /** 地质缓存网格步长（格）。 */
    public static final int GEO = 64;

    // ===== 45 元 64m 节点数组具名索引 =====
    public static final int IDX_MTN = 0;
    public static final int IDX_CRAT = 1;
    public static final int IDX_SED = 2;
    public static final int IDX_HILL = 3;
    public static final int IDX_BR = 4;
    public static final int IDX_TEMP = 5;
    public static final int IDX_PRECIP = 6;
    public static final int IDX_RIFT = 7;
    public static final int IDX_CRUST = 8;
    public static final int IDX_BOUNDARY_DIST = 9;
    public static final int IDX_U = 10;
    public static final int IDX_K = 11;
    public static final int IDX_BASEMENT = 12;
    public static final int IDX_SOFT = 13;
    public static final int IDX_ARID = 14;
    public static final int IDX_CARBONATE = 15;
    /** {@code Geology.fromGeology} 12 槽基址（16..27）。 */
    public static final int IDX_GEO_BASE = 16;
    public static final int IDX_H_NODE = 28;
    public static final int IDX_TABLE_PRE_W = 29;
    public static final int IDX_BED_WARP = 30;
    public static final int IDX_RIDGE_W = 31;
    public static final int IDX_TRENCH_W = 32;
    public static final int IDX_MARINE_SED = 33;
    public static final int IDX_PLATEAU = 34;
    public static final int IDX_E1_CLAMPED = 35;
    public static final int IDX_HOTSPOT = 36;
    public static final int IDX_FOLD = 37;
    public static final int IDX_ARC_VOLC = 38;
    public static final int IDX_OLD_OROG = 39;
    public static final int IDX_FOLD_ENV = 40;
    public static final int IDX_VOLC = 41;
    public static final int IDX_DENUD_FLAGS = 42;
    public static final int IDX_BACK_ARC_W = 43;
    public static final int IDX_CONV_W = 44;
    /** 64m 节点数组总长度。 */
    public static final int LEN = 45;

    /** {@link #geologyInto} 17 槽数组长度与桌山预权重槽位。 */
    public static final int GEO17_TABLE_PRE_W = 16;
    public static final int GEO17_LEN = 17;

    private static volatile Relief.WaterProbe probe = (x, z, r) -> false;
    private static final java.util.concurrent.atomic.AtomicLong PROBE_GEN = new java.util.concurrent.atomic.AtomicLong(1L);
    private static final java.util.concurrent.atomic.AtomicLong STATE_GEN = new java.util.concurrent.atomic.AtomicLong(1L);

    static void setWaterProbe(Relief.WaterProbe p) {
        probe = p;
        PROBE_GEN.incrementAndGet();
    }

    static Relief.WaterProbe waterProbe() {
        return probe;
    }

    static final class RawGeo {
        final double[] g;
        final double hNode;
        final int rawPreFlags;

        RawGeo(double[] g, double hNode, double z) {
            this.g = g;
            this.hNode = hNode;
            int rf = 0;
            if (g[5] > 1.5 || g[14] > 1.5) rf |= 1;
            if (g[1] > 0.01 && g[1] < 0.99 && g[6] > 0.78 && g[0] < 26.0 && g[7] > 450.0) rf |= 2;
            if (g[6] >= TectonicScarpsAndKarst.GE_C - 0.24
                    && g[6] <= TectonicScarpsAndKarst.GE_C
                        + (TectonicScarpsAndKarst.GE_RETREAT * maxKFromRawGeo(g) + TectonicScarpsAndKarst.GE_RETREAT_OFFSET)
                        * TectonicScarpsAndKarst.GE_GRAD + 0.11
                    && g[7] > 750.0 && g[0] < 85.0 && g[2] < 0.95) rf |= 4;
            double tempHi = maxTempUpperBound(z, Math.max(63.0, hNode), hNode, 0.0);
            if (hNode > TectonicScarpsAndKarst.KARST_FLOOR_MIN - 2.0
                    && g[0] < TectonicScarpsAndKarst.KARST_MTN_HI
                    && g.length > 17 && g[17] > 0.20
                    && tempHi > TectonicScarpsAndKarst.KARST_T_LO - 0.1) rf |= 8;
            this.rawPreFlags = rf;
        }
    }

    static final class FaultKernel {
        final long seed;
        final double cx, cz, nx, nz, phi;

        FaultKernel(long seed, double cx, double cz, double nx, double nz, double phi) {
            this.seed = seed;
            this.cx = cx; this.cz = cz;
            this.nx = nx; this.nz = nz;
            this.phi = phi;
        }
    }

    static final class KarstFrame {
        final long seed;
        final double ox, oz, n1x, n1z, n2x, n2z, ph1x, ph1z, ph2x, ph2z;

        KarstFrame(long seed, double ox, double oz, double n1x, double n1z, double n2x, double n2z,
                   double ph1x, double ph1z, double ph2x, double ph2z) {
            this.seed = seed;
            this.ox = ox; this.oz = oz;
            this.n1x = n1x; this.n1z = n1z;
            this.n2x = n2x; this.n2z = n2z;
            this.ph1x = ph1x; this.ph1z = ph1z;
            this.ph2x = ph2x; this.ph2z = ph2z;
        }
    }

    static final class State {
        final long worldEpoch, probeGen, cacheGen;
        final BoundedGridCache<double[]> nodes = new BoundedGridCache<>(48_000);
        final BoundedGridCache<RawGeo> rawGeo = new BoundedGridCache<>(48_000);
        final BoundedGridCache<FaultKernel> faultKernels = new BoundedGridCache<>(48_000);
        final BoundedGridCache<KarstFrame> karstFrames = new BoundedGridCache<>(32_000);
        final BoundedGridCache<Double> contr = new BoundedGridCache<>(48_000);
        final BoundedGridCache<Double> hint = new BoundedGridCache<>(48_000);
        final BoundedGridCache<Double> dissectNodes = new BoundedGridCache<>(48_000);
        final BoundedGridCache<Boolean> pingoDry = new BoundedGridCache<>(48_000);

        State(long worldEpoch, long probeGen, long cacheGen) {
            this.worldEpoch = worldEpoch;
            this.probeGen = probeGen;
            this.cacheGen = cacheGen;
        }
    }

    private static volatile State STATE;

    /** 释放静态地形起伏/岩性缓存，供关服或测试切换调用。 */
    public static void clearState() {
        State old = STATE;
        STATE = null;
        if (old != null) {
            old.nodes.clear();
            old.rawGeo.clear();
            old.faultKernels.clear();
            old.karstFrames.clear();
            old.contr.clear();
            old.hint.clear();
            old.dissectNodes.clear();
            old.pingoDry.clear();
        }
    }

    static State state() {
        long we = com.wegener.util.SeedEpoch.world();
        long pg = PROBE_GEN.get();
        State s = STATE;
        if (s == null || s.worldEpoch != we || s.probeGen != pg) {
            synchronized (GeologyGrid64.class) {
                we = com.wegener.util.SeedEpoch.world();
                pg = PROBE_GEN.get();
                s = STATE;
                if (s == null || s.worldEpoch != we || s.probeGen != pg) {
                    s = new State(we, pg, STATE_GEN.incrementAndGet());
                    STATE = s;
                }
            }
        }
        return s;
    }

    /** 线程内直接映射小缓存（同一区块反复查同几个节点）。 */
    static final class Memo {
        static final int GRAD_MASK = 1023;
        final long[] k = new long[4096];
        final double[][] v = new double[4096][];
        final long[] rk = new long[4096];
        final RawGeo[] rv = new RawGeo[4096];
        final long[] dk = new long[4096];
        final double[] dv = new double[4096];
        final boolean[] dOk = new boolean[4096];
        final double[] gTec = new double[GEO17_LEN];
        final double[] gKarst = new double[GEO17_LEN];
        final double[] gPond = new double[GEO17_LEN];
        final double[] gParts = new double[GEO17_LEN];
        final double[] gStaticParts = new double[GEO17_LEN];
        final double[] gCliff = new double[GEO17_LEN];
        final double[] gOcean = new double[4];
        final double[] geCkpx = new double[2], geCkmx = new double[2], geCkpz = new double[2], geCkmz = new double[2];
        final double[] tp = new double[2];
        final double[] st2 = new double[2];
        final double[] kb = new double[2];
        final double[] kf3 = new double[3];
        final double[] fs4 = new double[4];
        final double[] fs7 = new double[7];
        final long[] qk = new long[64];
        final double[] qv = new double[64];
        final boolean[] qOk = new boolean[64];
        final long[] cSea512K = new long[64];
        final byte[] cSea512V = new byte[64];
        final long[] cSea64K = new long[64];
        final byte[] cSea64V = new byte[64];
        final long[] gh = new long[1024];
        final double[] gc = new double[1024];
        final double[] gs = new double[1024];
        final boolean[] gv = new boolean[1024];
        final long[] fgk = new long[256];
        final boolean[] fgOk = new boolean[256];
        final double[] fgCx = new double[256], fgCz = new double[256], fgNx = new double[256], fgNz = new double[256], fgPhi = new double[256];
        final long[] kfk = new long[64];
        final boolean[] kfOk = new boolean[64];
        final KarstFrame[] kfV = new KarstFrame[64];
        double preMinHNode = 63.0, preMaxHNode = 63.0;
        long fgSeed = 0L;
        long kfSeed = 0L;
        long epoch = 0L;
    }

    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    static Memo rawMemo() {
        return MEMO.get();
    }

    static Memo memo(State st) {
        Memo m = MEMO.get();
        if (m.epoch != st.cacheGen) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.rv, null);
            java.util.Arrays.fill(m.dOk, false);
            java.util.Arrays.fill(m.fgOk, false);
            java.util.Arrays.fill(m.kfOk, false);
            java.util.Arrays.fill(m.qOk, false);
            java.util.Arrays.fill(m.cSea512V, (byte) 0);
            java.util.Arrays.fill(m.cSea64V, (byte) 0);
            m.epoch = st.cacheGen;
        }
        return m;
    }

    static double maxVolcFromRawGeo(double[] tg) {
        double hot = tg[9];
        double arcVolc = tg.length > 16 ? tg[16] : 0.0;
        double lipW = tg.length > 23 ? tg[23] : 0.0;
        double landLipW = tg.length > 28 ? tg[28] : 0.0;
        double v = Math.max(Math.max(hot, arcVolc), Math.max(0.85 * lipW, 0.85 * landLipW));
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }

    static double maxKFromRawGeo(double[] tg) {
        double wVolc = maxVolcFromRawGeo(tg);
        double rem = 1.0 - wVolc;
        double sed = tg[2], fold = tg[10];
        double marineSed = tg.length > 17 ? tg[17] : sed;
        double foldEnv = tg.length > 19 ? tg[19] : Math.abs(fold);
        double accrW = tg.length > 20 ? tg[20] : 0.0;
        double sedMax = Math.max(0.0, Math.min(1.0, Math.max(Math.max(sed, marineSed), 0.55 * accrW)));
        double sedMin = Math.max(0.0, Math.min(1.0, Math.max(sed, 0.55 * accrW)));
        double wSedMax = rem * sedMax;
        double foldW = sstep(1.5, 8.0, Math.max(Math.abs(fold), foldEnv));
        double foldSignal = Math.max(foldW, 0.75 * accrW);
        double wFoldMax = rem * (1.0 - sedMin) * sstep(0.05, 0.85, foldSignal);
        double softMax = Math.min(1.0, wSedMax + 0.6 * wFoldMax + 0.4 * wVolc + 0.15 * rem);
        return Math.min(1.0, (0.25 + 0.75 * softMax) + 0.15);
    }

    static double maxTempUpperBound(double z, double hLapseFloor, double hMax, double cellLatMargin) {
        if (!MacroClimate.isBound()) return 99.0;
        double lat01 = MacroClimate.latitude01(z);
        double lat01Warm = Math.max(0.0, lat01 - cellLatMargin);
        double g = MacroClimate.geoLat01(lat01Warm);
        double gHi = MacroClimate.geoLat01(Math.min(1.0, lat01 + 0.064 + cellLatMargin));
        double rossbyMax = (0.088 + 0.037 * sstep(0.48, 0.62, gHi)) * sstep(0.34, 0.50, gHi);
        double gMin = Math.max(0.0, g - rossbyMax);
        double tSeaMax = MacroClimate.ebmZonalTemp(gMin) + 7.8;
        double lapseMin = 0.143 * (0.86 + 0.22 * sstep(18.0, -8.0, tSeaMax));
        double platMax = hMax > 100.0 ? 3.4 : 0.0;
        return tSeaMax - lapseMin * Math.max(0.0, hLapseFloor - 63.0) + platMax + 5.6;
    }

    static RawGeo rawGeoNode(int i, int j) {
        State st = state();
        return rawGeoNode(st, memo(st), i, j);
    }

    static RawGeo rawGeoNode(State st, Memo m, int i, int j) {
        long key = HashKeys.of(i, j);
        int slot = (i * 31 + j) & 4095;
        if (m.rv[slot] != null && m.rk[slot] == key) return m.rv[slot];
        RawGeo rg = st.rawGeo.getByKey(key);
        if (rg == null) {
            double x = (double) i * GEO, z = (double) j * GEO;
            double[] g = MacroTerrain.geology(x, z);
            double hNode = MacroTerrain.height(x, z);
            rg = st.rawGeo.putIfAbsentAndGetByKey(key, new RawGeo(g, hNode, z));
        }
        m.rk[slot] = key;
        m.rv[slot] = rg;
        return rg;
    }

    static int cellRawPreFlags(double x, double z, Memo m) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            RawGeo a = rawGeoNode(i, j);
            m.preMinHNode = a.hNode;
            m.preMaxHNode = a.hNode;
            return a.rawPreFlags;
        }
        if (tx == 0.0) {
            RawGeo a = rawGeoNode(i, j), c = rawGeoNode(i, j + 1);
            m.preMinHNode = Math.min(a.hNode, c.hNode);
            m.preMaxHNode = Math.max(a.hNode, c.hNode);
            int flags = a.rawPreFlags | c.rawPreFlags;
            double[] ga = a.g, gc = c.g;
            double minCrat = Math.min(ga[1], gc[1]), maxCrat = Math.max(ga[1], gc[1]);
            double minCrust = Math.min(ga[6], gc[6]), maxCrust = Math.max(ga[6], gc[6]);
            double minMtn = Math.min(ga[0], gc[0]), maxE1 = Math.max(ga[7], gc[7]);
            if (minCrat < 0.99 && maxCrat > 0.01 && maxCrust > 0.74 && minMtn < 26.0 && maxE1 > 450.0) flags |= 2;
            if (maxCrust >= TectonicScarpsAndKarst.GE_C - 0.24 && minCrust <= TectonicScarpsAndKarst.GE_C + 0.275
                    && maxE1 > 750.0 && minMtn < 85.0 && Math.min(ga[2], gc[2]) < 0.95) flags |= 4;
            return flags;
        }
        if (tz == 0.0) {
            RawGeo a = rawGeoNode(i, j), b = rawGeoNode(i + 1, j);
            m.preMinHNode = Math.min(a.hNode, b.hNode);
            m.preMaxHNode = Math.max(a.hNode, b.hNode);
            int flags = a.rawPreFlags | b.rawPreFlags;
            double[] ga = a.g, gb = b.g;
            double minCrat = Math.min(ga[1], gb[1]), maxCrat = Math.max(ga[1], gb[1]);
            double minCrust = Math.min(ga[6], gb[6]), maxCrust = Math.max(ga[6], gb[6]);
            double minMtn = Math.min(ga[0], gb[0]), maxE1 = Math.max(ga[7], gb[7]);
            if (minCrat < 0.99 && maxCrat > 0.01 && maxCrust > 0.74 && minMtn < 26.0 && maxE1 > 450.0) flags |= 2;
            if (maxCrust >= TectonicScarpsAndKarst.GE_C - 0.24 && minCrust <= TectonicScarpsAndKarst.GE_C + 0.275
                    && maxE1 > 750.0 && minMtn < 85.0 && Math.min(ga[2], gb[2]) < 0.95) flags |= 4;
            return flags;
        }
        RawGeo a = rawGeoNode(i, j), b = rawGeoNode(i + 1, j), c = rawGeoNode(i, j + 1), d = rawGeoNode(i + 1, j + 1);
        m.preMinHNode = Math.min(Math.min(a.hNode, b.hNode), Math.min(c.hNode, d.hNode));
        m.preMaxHNode = Math.max(Math.max(a.hNode, b.hNode), Math.max(c.hNode, d.hNode));
        int flags = a.rawPreFlags | b.rawPreFlags | c.rawPreFlags | d.rawPreFlags;
        double[] ga = a.g, gb = b.g, gc = c.g, gd = d.g;
        double minCrat = Math.min(Math.min(ga[1], gb[1]), Math.min(gc[1], gd[1]));
        double maxCrat = Math.max(Math.max(ga[1], gb[1]), Math.max(gc[1], gd[1]));
        double minCrust = Math.min(Math.min(ga[6], gb[6]), Math.min(gc[6], gd[6]));
        double maxCrust = Math.max(Math.max(ga[6], gb[6]), Math.max(gc[6], gd[6]));
        double minMtn = Math.min(Math.min(ga[0], gb[0]), Math.min(gc[0], gd[0]));
        double maxE1 = Math.max(Math.max(ga[7], gb[7]), Math.max(gc[7], gd[7]));
        if (minCrat < 0.99 && maxCrat > 0.01 && maxCrust > 0.74 && minMtn < 26.0 && maxE1 > 450.0) flags |= 2;
        if (maxCrust >= TectonicScarpsAndKarst.GE_C - 0.24 && minCrust <= TectonicScarpsAndKarst.GE_C + 0.275
                && maxE1 > 750.0 && minMtn < 85.0
                && Math.min(Math.min(ga[2], gb[2]), Math.min(gc[2], gd[2])) < 0.95) {
            flags |= 4;
        }
        return flags;
    }

    /** 公开版 {@link #geo}（小气候用）。 */
    public static double[] geology(double x, double z) {
        return geologyInto(x, z, new double[GEO17_LEN]);
    }

    /** 零分配版 {@link #geology(double, double)}：写入复用数组 {@code out}（至少 17 槽）并返回之。 */
    public static double[] geologyInto(double x, double z, double[] out) {
        geoInto(x, z, out);
        return out;
    }

    /** {山体包络, 克拉通, 沉积, 丘陵省, 盆岭, 年均气温, 降水, 裂谷深, 地壳值, 离板界距离（封顶 1e5）, 0125 U, K, 0129 BASEMENT, SOFT, ARID, 阶段1 碳酸盐 CARBONATE, 桌山预权重}，双线性插值。 */
    static double[] geo(double x, double z) {
        double[] r = new double[GEO17_LEN];
        geoInto(x, z, r);
        return r;
    }

    static void geoInto(double x, double z, double[] r) {
        State st = state();
        long s = MacroClimate.seed();
        Memo m = memo(st);
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = node(st, s, m, i, j);
            System.arraycopy(a, 0, r, 0, 16);
            r[GEO17_TABLE_PRE_W] = a[IDX_TABLE_PRE_W];
            return;
        }
        if (tx == 0.0) {
            double[] a = node(st, s, m, i, j), c = node(st, s, m, i, j + 1);
            for (int k = 0; k < 16; k++) r[k] = a[k] + (c[k] - a[k]) * tz;
            r[GEO17_TABLE_PRE_W] = a[IDX_TABLE_PRE_W] + (c[IDX_TABLE_PRE_W] - a[IDX_TABLE_PRE_W]) * tz;
            return;
        }
        if (tz == 0.0) {
            double[] a = node(st, s, m, i, j), b = node(st, s, m, i + 1, j);
            for (int k = 0; k < 16; k++) r[k] = a[k] + (b[k] - a[k]) * tx;
            r[GEO17_TABLE_PRE_W] = a[IDX_TABLE_PRE_W] + (b[IDX_TABLE_PRE_W] - a[IDX_TABLE_PRE_W]) * tx;
            return;
        }
        double[] a = node(st, s, m, i, j), b = node(st, s, m, i + 1, j);
        double[] c = node(st, s, m, i, j + 1), d = node(st, s, m, i + 1, j + 1);
        for (int k = 0; k < 16; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r[k] = h0 + (h1 - h0) * tz;
        }
        double tb0 = a[IDX_TABLE_PRE_W] + (b[IDX_TABLE_PRE_W] - a[IDX_TABLE_PRE_W]) * tx;
        double tb1 = c[IDX_TABLE_PRE_W] + (d[IDX_TABLE_PRE_W] - c[IDX_TABLE_PRE_W]) * tx;
        r[GEO17_TABLE_PRE_W] = tb0 + (tb1 - tb0) * tz;
    }

    /** 海洋构造与海域沉积字段 {@code {地壳crust, 洋脊权重ridgeW, 海沟/岛弧权重trenchW, 浅海碳酸盐潜势marineSed}}，双线性插值免分配。 */
    public static void oceanGeoInto(double x, double z, double[] out4) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] ga = rawGeoNode(i, j).g, gb = rawGeoNode(i + 1, j).g, gc = rawGeoNode(i, j + 1).g, gd = rawGeoNode(i + 1, j + 1).g;
        int ka = (int) Math.round(ga[8]), kb = (int) Math.round(gb[8]), kc = (int) Math.round(gc[8]), kd = (int) Math.round(gd[8]);
        out4[0] = bilerpNode(ga[6], gb[6], gc[6], gd[6], tx, tz);
        out4[1] = bilerpNode(
            ka == 2 ? sstep(480.0, 140.0, ga[7]) : 0.0,
            kb == 2 ? sstep(480.0, 140.0, gb[7]) : 0.0,
            kc == 2 ? sstep(480.0, 140.0, gc[7]) : 0.0,
            kd == 2 ? sstep(480.0, 140.0, gd[7]) : 0.0, tx, tz);
        out4[2] = bilerpNode(
            (ka == 1 || ka == 7) ? sstep(520.0, 180.0, ga[7]) : 0.0,
            (kb == 1 || kb == 7) ? sstep(520.0, 180.0, gb[7]) : 0.0,
            (kc == 1 || kc == 7) ? sstep(520.0, 180.0, gc[7]) : 0.0,
            (kd == 1 || kd == 7) ? sstep(520.0, 180.0, gd[7]) : 0.0, tx, tz);
        out4[3] = bilerpNode(ga[17], gb[17], gc[17], gd[17], tx, tz);
    }

    /** 海洋构造与海域沉积字段（分配新数组便捷版本）。 */
    public static double[] oceanGeo(double x, double z) {
        double[] out4 = new double[4];
        oceanGeoInto(x, z, out4);
        return out4;
    }

    /** 宏观高程近似（双线性插值 64 格节点底层数据）。 */
    public static double macroHeightApprox(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        return bilerpNode(rawGeoNode(i, j).hNode, rawGeoNode(i + 1, j).hNode,
            rawGeoNode(i, j + 1).hNode, rawGeoNode(i + 1, j + 1).hNode, tx, tz);
    }

    /** 火山喷发前深部古海相碳酸盐基盘权重（不受表层 1-wVolc 火山岩遮蔽），供地热钙华/硅华分异复用。 */
    static double buriedCarbonateSubstrateAt(double x, double z) {
        double marineSed = geoAt(x, z, IDX_MARINE_SED);
        if (marineSed <= 1e-4) return 0.0;
        double t = geoAt(x, z, IDX_TEMP);
        double up = geoAt(x, z, IDX_U);
        double tSea = t + 0.055 * up;
        double carbFactor = Math.max(0.25 + 0.75 * sstep(-2.0, 16.0, tSea), 0.78 * sstep(20.0, 75.0, up));
        return Math.max(0.0, Math.min(1.0, marineSed)) * carbFactor;
    }

    /** 同包 {@link Geology} 复用 64 格节点底层数据（含 fromGeology 与 hNode），免重复求值 MacroTerrain.geology。 */
    static double[] geologyNodeBase(int i, int j) {
        return node(i, j);
    }

    /** 64 格缓存地质-地貌联合节点（供 FastScape 免重复采样 MacroTerrain.geology 直接复用）。 */
    public static double[] fastScapeNode(int i, int j) {
        return node(i, j);
    }

    /** 双线性采样山地/高原/盆岭/褶皱包络 {mtn, br, plateau, foldEnv}，供水文域扭曲阻尼与谷底寻优复用。 */
    public static void ruggednessInto(double x, double z, double[] out4) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = rawGeoNode(i, j).g;
            out4[0] = a[0]; out4[1] = a[5]; out4[2] = a[4]; out4[3] = a.length > 19 ? a[19] : Math.abs(a[10]);
            return;
        }
        double[] a = rawGeoNode(i, j).g, b = rawGeoNode(i + 1, j).g, c = rawGeoNode(i, j + 1).g, d = rawGeoNode(i + 1, j + 1).g;
        out4[0] = bilerpNode(a[0], b[0], c[0], d[0], tx, tz);
        out4[1] = bilerpNode(a[5], b[5], c[5], d[5], tx, tz);
        out4[2] = bilerpNode(a[4], b[4], c[4], d[4], tx, tz);
        out4[3] = bilerpNode(
            a.length > 19 ? a[19] : Math.abs(a[10]),
            b.length > 19 ? b[19] : Math.abs(b[10]),
            c.length > 19 ? c[19] : Math.abs(c[10]),
            d.length > 19 ? d[19] : Math.abs(d[10]), tx, tz);
    }

    /** 双线性采样共享 64 格节点的高程与褶皱起伏 {height, fold}，供水文谷底寻优免重复求值 MacroTerrain.eval()。 */
    public static void heightAndFoldInto(double x, double z, double[] out2) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            RawGeo a = rawGeoNode(i, j);
            out2[0] = a.hNode; out2[1] = a.g[10];
            return;
        }
        RawGeo a = rawGeoNode(i, j), b = rawGeoNode(i + 1, j), c = rawGeoNode(i, j + 1), d = rawGeoNode(i + 1, j + 1);
        out2[0] = bilerpNode(a.hNode, b.hNode, c.hNode, d.hNode, tx, tz);
        out2[1] = bilerpNode(a.g[10], b.g[10], c.g[10], d.g[10], tx, tz);
    }

    static double bilerpNode(double a, double b, double c, double d, double tx, double tz) {
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    /** 读取共享 64 格节点沉积层理平缓起伏偏移（含真实构造背斜/向斜倾伏与穹隆拱曲）。 */
    public static double bedWarpAt(double x, double z) {
        return geoAt(x, z, IDX_BED_WARP);
    }

    /** 读取共享 64 格节点活动岩浆与热液动力学场 {hotOrArc, rift, backArcW, conv}（剔除冷古缝合线与冷古 LIP）。 */
    static void activeThermalInto(double x, double z, double[] out4) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = node(i, j);
            out4[0] = Math.max(a[IDX_HOTSPOT], a[IDX_ARC_VOLC]);
            out4[1] = a[IDX_RIFT];
            out4[2] = a[IDX_BACK_ARC_W];
            out4[3] = a[IDX_CONV_W];
            return;
        }
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        out4[0] = bilerpNode(Math.max(a[IDX_HOTSPOT], a[IDX_ARC_VOLC]), Math.max(b[IDX_HOTSPOT], b[IDX_ARC_VOLC]),
            Math.max(c[IDX_HOTSPOT], c[IDX_ARC_VOLC]), Math.max(d[IDX_HOTSPOT], d[IDX_ARC_VOLC]), tx, tz);
        out4[1] = bilerpNode(a[IDX_RIFT], b[IDX_RIFT], c[IDX_RIFT], d[IDX_RIFT], tx, tz);
        out4[2] = bilerpNode(a[IDX_BACK_ARC_W], b[IDX_BACK_ARC_W], c[IDX_BACK_ARC_W], d[IDX_BACK_ARC_W], tx, tz);
        out4[3] = bilerpNode(a[IDX_CONV_W], b[IDX_CONV_W], c[IDX_CONV_W], d[IDX_CONV_W], tx, tz);
    }

    static double rawGeoAt(double x, double z, int rawIdx) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return rawGeoNode(i, j).g[rawIdx];
        if (tx == 0.0) {
            double a = rawGeoNode(i, j).g[rawIdx], c = rawGeoNode(i, j + 1).g[rawIdx];
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = rawGeoNode(i, j).g[rawIdx], b = rawGeoNode(i + 1, j).g[rawIdx];
            return a + (b - a) * tx;
        }
        double a = rawGeoNode(i, j).g[rawIdx], b = rawGeoNode(i + 1, j).g[rawIdx];
        double c = rawGeoNode(i, j + 1).g[rawIdx], d = rawGeoNode(i + 1, j + 1).g[rawIdx];
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    static double geoAt(double x, double z, int idx) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return node(i, j)[idx];
        if (tx == 0.0) {
            double a = node(i, j)[idx], c = node(i, j + 1)[idx];
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = node(i, j)[idx], b = node(i + 1, j)[idx];
            return a + (b - a) * tx;
        }
        double a = node(i, j)[idx], b = node(i + 1, j)[idx], c = node(i, j + 1)[idx], d = node(i + 1, j + 1)[idx];
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    static void geoCrustAndK(double x, double z, double[] out2) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = node(i, j);
            out2[0] = a[IDX_CRUST];
            out2[1] = a[IDX_K];
            return;
        }
        if (tx == 0.0) {
            double[] a = node(i, j), c = node(i, j + 1);
            out2[0] = a[IDX_CRUST] + (c[IDX_CRUST] - a[IDX_CRUST]) * tz;
            out2[1] = a[IDX_K] + (c[IDX_K] - a[IDX_K]) * tz;
            return;
        }
        if (tz == 0.0) {
            double[] a = node(i, j), b = node(i + 1, j);
            out2[0] = a[IDX_CRUST] + (b[IDX_CRUST] - a[IDX_CRUST]) * tx;
            out2[1] = a[IDX_K] + (b[IDX_K] - a[IDX_K]) * tx;
            return;
        }
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        double c0 = a[IDX_CRUST] + (b[IDX_CRUST] - a[IDX_CRUST]) * tx;
        double c1 = c[IDX_CRUST] + (d[IDX_CRUST] - c[IDX_CRUST]) * tx;
        out2[0] = c0 + (c1 - c0) * tz;
        double k0 = a[IDX_K] + (b[IDX_K] - a[IDX_K]) * tx;
        double k1 = c[IDX_K] + (d[IDX_K] - c[IDX_K]) * tx;
        out2[1] = k0 + (k1 - k0) * tz;
    }

    static double[] node(int i, int j) {
        State st = state();
        return node(st, MacroClimate.seed(), memo(st), i, j);
    }

    static double[] node(State st, long s, Memo m, int i, int j) {
        long key = HashKeys.of(i, j);
        int slot = (i * 31 + j) & 4095;
        if (m.v[slot] != null && m.k[slot] == key) return m.v[slot];
        double[] v = st.nodes.getByKey(key);
        if (v == null) {
            double x = (double) i * GEO, z = (double) j * GEO;
            RawGeo rg = rawGeoNode(st, m, i, j);
            double[] g = rg.g;
            double hNode = rg.hNode;
            double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[5];
            MacroClimate.tempAndPrecip(x, z, hNode, m.tp);
            double t = m.tp[0], p = m.tp[1];
            double[] q = Geology.fromGeology(g, p, t);
            double tablePreW = 0.0;
            if (hNode > 76.0 && q[Geology.U] > 6.0 && mtn < 65.0 && t > 4.0) {
                double activeV = Math.max(g[9], g.length > 16 ? g[16] : 0.0);
                double lipCool = Math.max(0.0, q[Geology.VOLC] - activeV);
                double aridSub = Math.max(q[Geology.SED], 0.72 * lipCool);
                double wArid = Math.min(sstep(0.15, 0.52, aridSub),
                    Math.min(Math.min(sstep(0.62, 0.86, q[Geology.ARID]), sstep(5.0, 12.0, t)),
                             Math.min(sstep(76.0, 102.0, hNode), sstep(6.0, 20.0, q[Geology.U]))));
                double capLith = Math.max(Math.max(q[Geology.SED], 0.72 * lipCool), Math.max(q[Geology.CARBONATE],
                    0.55 * crat * (1.0 - 0.60 * q[Geology.BASEMENT])));
                double wHumid = Math.min(
                    Math.min(sstep(0.35, 0.68, Math.max(crat, 0.85 * lipCool)), sstep(0.28, 0.62, capLith)),
                    Math.min(Math.min(1.0 - sstep(0.55, 0.80, q[Geology.ARID]), sstep(5.0, 13.0, t)),
                             Math.min(sstep(90.0, 120.0, hNode), sstep(12.0, 32.0, q[Geology.U]))));
                double structFlat = Math.min(1.0 - sstep(25.0, 65.0, mtn), 1.0 - sstep(0.18, 0.55, q[Geology.FOLDBELT]));
                tablePreW = Math.min(Math.max(wArid, wHumid), structFlat);
            }
            double foldDipW = q[Geology.FOLDBELT] * (1.0 - 0.5 * q[Geology.VOLC]);
            double foldWave = 24.0 * Math.tanh(-g[10] / 14.0);
            double dipMod = foldDipW > 1e-4 ? 8.0 * fbm(s ^ 0x57A7D1L, x, z, 640.0, 2, 0.5) : 0.0;
            double domeArch = Math.min(48.0, 0.35 * Math.max(0.0, g[12]) + 0.12 * Math.max(0.0, mtn));
            double bedWarp = 6.0 * fbm(s ^ 0x57A7A1L, x, z, 420.0, 2, 0.5)
                           + 2.0 * fbm(s ^ 0x57A7A2L, x, z, 210.0, 1, 0.5)
                           + (0.35 + 0.65 * foldDipW) * foldWave
                           + foldDipW * dipMod
                           - domeArch;
            double backArcW = g.length > 21 ? g[21] : 0.0;
            double convW = g[11];
            int bKind = (int) Math.round(g[8]);
            double ridgeW = (bKind == 2) ? sstep(480.0, 140.0, g[7]) : 0.0;
            double trenchW = (bKind == 1 || bKind == 7) ? sstep(520.0, 180.0, g[7]) : 0.0;
            int denudFlags = 0;
            if (br > 1.5 || g[14] > 1.5) denudFlags |= 1;
            if (crat > 0.01 && crat < 0.99) denudFlags |= 2;
            if (g[6] >= TectonicScarpsAndKarst.GE_C - 0.24 && g[6] <= TectonicScarpsAndKarst.GE_C + 0.30
                    && g[7] > 750.0 && mtn < 85.0 && sed < 0.95) denudFlags |= 4;
            if (q[Geology.CARBONATE] > TectonicScarpsAndKarst.KARST_CARB_LO * 0.8
                    && p > TectonicScarpsAndKarst.KARST_P_LO * 0.8
                    && t > TectonicScarpsAndKarst.KARST_T_LO - 1.0
                    && mtn < TectonicScarpsAndKarst.KARST_MTN_HI) denudFlags |= 8;
            if (crat > 0.15 && q[Geology.BASEMENT] > 0.22 && t > 10.0 && mtn < 52.0 && hNode > 66.0) denudFlags |= 16;
            if (tablePreW > 1e-4 || (q[Geology.ARID] > 0.42 && t > 3.2 && mtn < 85.0 && (sed > 0.03 || crat > 0.04))) denudFlags |= 32;
            v = new double[LEN];
            v[IDX_MTN] = mtn;
            v[IDX_CRAT] = crat;
            v[IDX_SED] = sed;
            v[IDX_HILL] = hill;
            v[IDX_BR] = br;
            v[IDX_TEMP] = t;
            v[IDX_PRECIP] = p;
            v[IDX_RIFT] = g[14];
            v[IDX_CRUST] = g[6];
            v[IDX_BOUNDARY_DIST] = Math.min(1e5, g[7]);
            v[IDX_U] = q[Geology.U];
            v[IDX_K] = q[Geology.K];
            v[IDX_BASEMENT] = q[Geology.BASEMENT];
            v[IDX_SOFT] = q[Geology.SOFT];
            v[IDX_ARID] = q[Geology.ARID];
            v[IDX_CARBONATE] = q[Geology.CARBONATE];
            System.arraycopy(q, 0, v, IDX_GEO_BASE, 12);
            v[IDX_H_NODE] = hNode;
            v[IDX_TABLE_PRE_W] = tablePreW;
            v[IDX_BED_WARP] = bedWarp;
            v[IDX_RIDGE_W] = ridgeW;
            v[IDX_TRENCH_W] = trenchW;
            v[IDX_MARINE_SED] = g[17];
            v[IDX_PLATEAU] = g[4];
            v[IDX_E1_CLAMPED] = Math.min(1e5, g[7]);
            v[IDX_HOTSPOT] = g[9];
            v[IDX_FOLD] = g[10];
            v[IDX_ARC_VOLC] = g.length > 16 ? g[16] : 0.0;
            v[IDX_OLD_OROG] = g.length > 18 ? g[18] : 0.0;
            v[IDX_FOLD_ENV] = g.length > 19 ? g[19] : Math.abs(g[10]);
            v[IDX_VOLC] = q[Geology.VOLC];
            v[IDX_DENUD_FLAGS] = (double) denudFlags;
            v[IDX_BACK_ARC_W] = backArcW;
            v[IDX_CONV_W] = convW;
            v = st.nodes.putIfAbsentAndGetByKey(key, v);
        }
        m.k[slot] = key;
        m.v[slot] = v;
        return v;
    }

    // ===== 共享噪声与基础数学原语（与原 Relief 逐位一致）=====

    static long hash(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL;
        h ^= h >>> 31; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 32; h *= 0x9E3779B97F4A7C15L; h ^= h >>> 29;
        return h;
    }

    static double u01(long h) {
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** 分形梯度噪声 ∈ 约 [−1,1]。 */
    static double fbm(long seed, double x, double z, double wl, int oct, double persist) {
        Memo m = MEMO.get();
        double sum = 0, amp = 1, norm = 0;
        for (int o = 0; o < oct; o++) {
            sum += amp * perlin(m, seed + o * 0x9E37L, x / wl, z / wl);
            norm += amp;
            amp *= persist;
            wl *= 0.5;
        }
        return sum / norm * 3.5;
    }

    /** 脊状噪声 ∈ [0,1]：1 − |n|，两倍频。 */
    static double ridged(long seed, double x, double z, double wl) {
        Memo m = MEMO.get();
        double a = 1 - Math.abs(perlin(m, seed, x / wl, z / wl) * 1.6);
        double b = 1 - Math.abs(perlin(m, seed + 0x51L, x / (wl * 0.5), z / (wl * 0.5)) * 1.6);
        a = Math.max(0, a);
        b = Math.max(0, b);
        return (a * a * 0.7 + b * b * 0.3);
    }

    /** C2 软尖脊 ∈ [0, 1]：脊顶按 eps 保留 3–5 格宽棱角（杜绝 1 格折痕），平方形成凹形刃脊剖面。 */
    static double softRidged(long seed, double x, double z, double wl, double eps) {
        Memo m = MEMO.get();
        double v1 = perlin(m, seed, x / wl, z / wl) * 1.55;
        double a = Math.max(0.0, Math.min(1.0, 1.0 - Math.sqrt(v1 * v1 + eps * eps) + eps));
        double v2 = perlin(m, seed + 0x51L, x / (wl * 0.5), z / (wl * 0.5)) * 1.55;
        double b = Math.max(0.0, Math.min(1.0, 1.0 - Math.sqrt(v2 * v2 + eps * eps) + eps));
        return a * a * 0.90 + b * b * 0.10;
    }

    static double perlin(long seed, double x, double z) {
        return perlin(MEMO.get(), seed, x, z);
    }

    static double perlin(Memo m, long seed, double x, double z) {
        long ix = (long) Math.floor(x), iz = (long) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double u = fx * fx * fx * (fx * (fx * 6 - 15) + 10), v = fz * fz * fz * (fz * (fz * 6 - 15) + 10);
        double n00 = grad(m, seed, ix, iz, fx, fz), n10 = grad(m, seed, ix + 1, iz, fx - 1, fz);
        double n01 = grad(m, seed, ix, iz + 1, fx, fz - 1), n11 = grad(m, seed, ix + 1, iz + 1, fx - 1, fz - 1);
        double a = n00 + (n10 - n00) * u, b = n01 + (n11 - n01) * u;
        return a + (b - a) * v;
    }

    private static double grad(Memo m, long seed, long ix, long iz, double dx, double dz) {
        long h = seed * 0x9E3779B97F4A7C15L + ix * 0xBF58476D1CE4E5B9L + iz * 0x94D049BB133111EBL;
        h ^= h >>> 31; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 32;
        int slot = (int) h & Memo.GRAD_MASK;
        if (m.gv[slot] && m.gh[slot] == h) {
            return m.gc[slot] * dx + m.gs[slot] * dz;
        }
        double ang = (h >>> 11) * (1.0 / (1L << 53)) * Math.PI * 2;
        double c = Math.cos(ang), s = Math.sin(ang);
        m.gh[slot] = h;
        m.gc[slot] = c;
        m.gs[slot] = s;
        m.gv[slot] = true;
        return c * dx + s * dz;
    }
}
