package com.wegener.hydro;

import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;
import com.wegener.util.HashKeys;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import static com.wegener.hydro.MacroHydro.*;

/**
 * Shared hydrology state base class, caches, thread-local CMemo, single-flight DAG depth guards,
 * seed lifecycle, and bit-exact hashing/noise/math primitives.
 */
class HydroState {
    static double hypotFast(double a, double b) {
        return GeoMath.dist2D(a, b);
    }

    static final int HCOL_FRAC_CACHE_MAX = 16_384;

    static final int CHCOL_CACHE_MAX = 96_000;

    static final int CHCOL_GEN_MAX = CHCOL_CACHE_MAX / 2;

    static final ThreadLocal<int[]> HYDRO_L05_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    static final ThreadLocal<int[]> HYDRO_L1_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    static final ThreadLocal<int[]> HYDRO_L2_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    static final ThreadLocal<java.util.HashSet<Long>> ACTIVE_PASS2 = ThreadLocal.withInitial(java.util.HashSet::new);

    record BasinInfo(double depth, int size, long low) {}

    record BasinBalance(double eqLevel, double fillLevel, boolean dry, double qOut, double sedOut,
                                long spillKey, int genesis, double maxDepth, double shoreK, double qIceOut) {}

    static final class TileState {
        final ConcurrentHashMap<Long, Double> fill = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> route = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, BasinInfo> basinInfo = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> tiles = new ConcurrentHashMap<>();
    }

    final long seed, epoch;
    volatile TileState tiles = new TileState();
    final Object tileCommitLock = new Object();
    final ConcurrentHashMap<Long, CompletableFuture<TileState>> tileInFlight = new ConcurrentHashMap<>(128);
    final ConcurrentHashMap<Long, HCell> cells = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, CompletableFuture<HCell>> cellInFlight = new ConcurrentHashMap<>(256);
    final ConcurrentHashMap<Long, CompletableFuture<Void>> fineBasinInFlight = new ConcurrentHashMap<>(128);
    final ConcurrentHashMap<Long, CompletableFuture<Piece[]>> cellPiecesInFlight = new ConcurrentHashMap<>(256);
    final ConcurrentHashMap<Long, double[][]> aridWash3x3 = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, double[]> qSed = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, BasinBalance> endoBal = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, Boolean> fast = new ConcurrentHashMap<>();
    final com.wegener.util.ChunkDoubleCache hcolsInt = new com.wegener.util.ChunkDoubleCache(2048);
    final ConcurrentHashMap<Long, double[]> hcolsFrac = new ConcurrentHashMap<>(4096);
    final ConcurrentHashMap<Long, double[]> cellhp = new ConcurrentHashMap<>(4096);
    final ConcurrentHashMap<Long, double[]> cellp = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Double> rawH = new ConcurrentHashMap<>(4096);
    final ConcurrentHashMap<Long, Boolean> rawEnclosed = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, InlandBasins.StraitCell> breach = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, java.util.List<InlandBasins.StraitCell>> basinStraits = new ConcurrentHashMap<>();
    volatile ConcurrentHashMap<Long, Object> chcolsHot = new ConcurrentHashMap<>(8192);
    volatile ConcurrentHashMap<Long, Object> chcolsPrev;
    final Object chcolsRotateLock = new Object();
    final ConcurrentHashMap<Long, Integer> d8 = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Integer> d8Topo = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Integer> endoSlopeDir = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, InlandBasins.InlandBasinState> inlandBasins = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, Boolean> enclosedNear = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, InlandBasins.InlandBasinState[]> wetInlandNear = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, Boolean> submergedHead = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, MacroLakes.WetLake[]> wetBoxes = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Double> lakeLv = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, MacroLakes.WetLake[]> dryBoxes = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Double> dryLakeLv = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Piece[]> cellPieces = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Piece[]> windows = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, double[]> mouths = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, double[]> lakeMouths = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Integer> d8in = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Poly> poly = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, double[]> branchEnd = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Double> segf = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Double> segmf = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Boolean> inland = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, Byte> openSea32 = new ConcurrentHashMap<>(8192);
    final ConcurrentHashMap<Long, Boolean> inlandBasinWet = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, Boolean> minorMouth = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Boolean> inland64 = new ConcurrentHashMap<>(8192);
    final ConcurrentHashMap<Long, double[]> headwaters = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, MarshCell> marshCells = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, Double> marshScore = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, double[]> snapCenter = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, MacroLakes.FineLakeBasin> fineBasins = new ConcurrentHashMap<>(512);
    final ConcurrentHashMap<Long, Boolean> fineClusterDone = new ConcurrentHashMap<>(256);
    final ConcurrentHashMap<Long, KarstConduit> karstConduits = new ConcurrentHashMap<>(128);
    final ConcurrentHashMap<Long, Boolean> karstStatic = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Double> cellBaseLvl = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Double> breachedFloor = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, Double> levelPass2 = new ConcurrentHashMap<>(2048);
    final ConcurrentHashMap<Long, MeanderEngine.SuperReachSlice[]> superReaches = new ConcurrentHashMap<>(1024);

    HydroState(long seed, long epoch) {
        this.seed = seed;
        this.epoch = epoch;
    }

    Object getChcol(long k) {
        Object v = chcolsHot.get(k);
        if (v != null) return v;
        ConcurrentHashMap<Long, Object> p = chcolsPrev;
        return p != null ? p.get(k) : null;
    }

    void putChcol(long k, Object v) {
        ConcurrentHashMap<Long, Object> h = chcolsHot;
        if (h.size() >= CHCOL_GEN_MAX) {
            synchronized (chcolsRotateLock) {
                h = chcolsHot;
                if (h.size() >= CHCOL_GEN_MAX) {
                    chcolsPrev = h;
                    h = new ConcurrentHashMap<>(8192);
                    chcolsHot = h;
                }
            }
        }
        h.put(k, v);
    }

    public static void bindSeed(long seed) {
        MacroLakes.clearShore();
        long epoch = com.wegener.util.SeedEpoch.nextHydro();   // 0080s：线程内水文格小缓存作废与跨世界代数递增
        MacroHydro.STATE = new State(seed, epoch);
    }

    /** 释放静态水文缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        MacroLakes.clearShore();
        MacroHydro.STATE = null;
        com.wegener.util.SeedEpoch.nextHydro();
    }

    public static boolean isBound() {
        return MacroHydro.STATE != null;
    }

    /** 前水文真实陆面基准（MacroTerrain + 前置于 MacroHydro 的净负向断崖/喀斯特/克拉通剥蚀面）。 */
    public static double preHydroHeight(double x, double z) {
        State st = MacroHydro.STATE;
        CMemo m = st != null ? cmemo(st) : null;
        long xk = 0L, zk = 0L;
        int slot = 0;
        if (m != null) {
            xk = Double.doubleToRawLongBits(x);
            zk = Double.doubleToRawLongBits(z);
            slot = slot1024(xk, zk);
            if (m.phOk[slot] && m.phXk[slot] == xk && m.phZk[slot] == zk) return m.phV[slot];
        }
        double h0 = MacroTerrain.height(x, z);
        double res;
        if (h0 <= 63.5) {
            res = h0;
        } else {
            double d = com.wegener.terrain.Relief.preHydroDenudation(x, z, h0);
            res = d < 0.0 ? Math.max(SEA + 1.2, h0 + d) : h0;
        }
        if (m != null) {
            m.phXk[slot] = xk;
            m.phZk[slot] = zk;
            m.phV[slot] = res;
            m.phOk[slot] = true;
        }
        return res;
    }

    /** C0 连续 512m 局部河流/湖泊基准面插值（>= 64.2），供 Stage-2 桌山/恶地净负向剥蚀夹紧用。 */
    public static double localBaseLevel(double x, double z) {
        State st = state();
        double u = (x - CELL * 0.5) / CELL;
        double v = (z - CELL * 0.5) / CELL;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double tx = u - i, tz = v - j;
        double b00 = cellBaseLevel(st, i, j);
        double b10 = cellBaseLevel(st, i + 1, j);
        double b01 = cellBaseLevel(st, i, j + 1);
        double b11 = cellBaseLevel(st, i + 1, j + 1);
        double a = b00 + (b10 - b00) * tx;
        double b = b01 + (b11 - b01) * tx;
        return a + (b - a) * tz;
    }

    static double cellBaseLevel(State st, int cx, int cz) {
        CMemo m = cmemo(st);
        long k = key(cx, cz);
        int slot = (cx * 31 + cz) & 31;
        if (m.blOk[slot] && m.blK[slot] == k) return m.blV[slot];
        Double cached = st.cellBaseLvl.get(k);
        if (cached != null) {
            m.blK[slot] = k; m.blV[slot] = cached; m.blOk[slot] = true;
            return cached;
        }
        double lvl = SEA + 1.2;
        HCell c = st.cells.get(k);
        if (c == null) {
            double h = InlandBasins.height(st, cx, cz);
            if (h >= SEA) {
                if (!HydroSolver.drainsRaw(st, cx, cz) && MacroLakes.isLakeCell(st, cx, cz, h, HydroSolver.fillLevel(st, cx, cz))) {
                    double ll = MacroLakes.lakeLevelOf(st, cx, cz);
                    if (Double.isFinite(ll) && ll > SEA) lvl = Math.max(lvl, ll + 0.5);
                } else if (HydroSolver.flow(st, cx, cz) >= STREAM_Q) {
                    c = HydroSolver.cell(st, cx, cz);
                }
            }
        }
        if (c != null) {
            if (c.river && !c.wash && c.q >= STREAM_Q && Double.isFinite(c.level) && c.level > SEA) {
                double p2Lv = HydroSolver.cellLevelPass2(st, cx, cz);
                if (Double.isFinite(p2Lv) && p2Lv > SEA) lvl = Math.max(lvl, p2Lv + 0.5);
            } else if (c.lake && !c.dryLake) {
                double ll = MacroLakes.lakeLevelOf(st, cx, cz);
                if (Double.isFinite(ll) && ll > SEA) lvl = Math.max(lvl, ll + 0.5);
            }
        }
        if (st.cellBaseLvl.size() > CACHE_MAX) st.cellBaseLvl.clear();
        Double prev = st.cellBaseLvl.putIfAbsent(k, lvl);
        double ret = prev != null ? prev : lvl;
        m.blK[slot] = k; m.blV[slot] = ret; m.blOk[slot] = true;
        return ret;
    }

    static State state() {
        State st = MacroHydro.STATE;
        if (st == null) throw new IllegalStateException("MacroHydro 种子未绑定"); // P5
        return st;
    }

    static State stateForTests() {
        return state();
    }

    static long seed() {
        return state().seed;
    }

    static final ThreadLocal<double[]> CARVE_Q = ThreadLocal.withInitial(() -> new double[2]);

    static final NullMark NULL_MARK = new NullMark();

    static final class NullMark {}

    static double sstep01(double t) {
        return GeoMath.sstep01(t);
    }

    static double rampC1(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        final double a = 0.15, m = 1.0 / (1.0 - a);
        if (t < a) return 0.5 * m / a * t * t;
        if (t <= 1.0 - a) return 0.5 * m * a + m * (t - a);
        double r = 1.0 - t;
        return 1.0 - 0.5 * m / a * r * r;
    }

    static double cellCenter(int c) { return c * CELL + CELL * 0.5; }

    static int cellX(double x) { return (int) Math.floor(x / CELL); }

    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    static long key(int cx, int cz) { return com.wegener.util.HashKeys.of(cx, cz); }   // 0080f：混合键（桶均匀）

    /** 未混合的打包（可反解；湖 BFS 队列用）。 */
    static long rawKey(int cx, int cz) { return ((long) cz << 32) ^ (cx & 0xFFFFFFFFL); }

    /** 0080s 线程内直接映射小缓存（256 槽）：水文格求解后不变（字段只在构造时写），换种子按代号作废。热路径剖析 cell 查表 ~4%。 */
    static final class CMemo {
        final long[] k = new long[512];
        final HCell[] v = new HCell[512];
        long gen = -1;
        final long[] fhQx = new long[1024], fhQz = new long[1024];
        final double[] fhV = new double[1024];
        final boolean[] fhOk = new boolean[1024];
        final long[] phXk = new long[4096], phZk = new long[4096];
        final double[] phV = new double[4096];
        final boolean[] phOk = new boolean[4096];
        final long[] blK = new long[32];
        final double[] blV = new double[32];
        final boolean[] blOk = new boolean[32];
        final long[] chQx = new long[1024], chQz = new long[1024];
        final Object[] chV = new Object[1024];
        final long[] cpK = new long[16];
        final Piece[][] cpV = new Piece[16][];
        final double[] bzOut = new double[2];
        final double[] h1Box = new double[1];
        Channel scratchCh;
        final double[] crossOut = new double[3];
        final double[] basinEqOut = new double[1];
        final double[] wbOut = new double[5];
        final double[] hydOut = new double[4];
        final double[] hydVOut = new double[3];
        final double[] lkInfoOut = new double[3];
    }

    static final ThreadLocal<CMemo> CMEMO = ThreadLocal.withInitial(CMemo::new);

    static int slot128(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 1023;
    }

    static int slot1024(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 4095;
    }

    static CMemo cmemo(State st) {
        CMemo m = CMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.fhOk, false);
            java.util.Arrays.fill(m.phOk, false);
            java.util.Arrays.fill(m.blOk, false);
            java.util.Arrays.fill(m.chV, null);
            java.util.Arrays.fill(m.cpV, null);
            m.gen = st.epoch;
        }
        return m;
    }

    static final ThreadLocal<java.util.HashSet<Long>> ACTIVE_FINE_CLUSTERS =
        ThreadLocal.withInitial(java.util.HashSet::new);

    static final ThreadLocal<java.util.HashSet<Long>> ACTIVE_BREACH =
        ThreadLocal.withInitial(java.util.HashSet::new);

    // ===== 基元 =====

    static double hash01(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    static double valueNoise(long seed, double x, double z, double wl) {
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = smooth(x / wl - gx), fz = smooth(z / wl - gz);
        double v00 = hash01(seed, (long) gx, (long) gz), v10 = hash01(seed, (long) gx + 1, (long) gz);
        double v01 = hash01(seed, (long) gx, (long) gz + 1), v11 = hash01(seed, (long) gx + 1, (long) gz + 1);
        double a = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
        return (a + (b - a) * fz) * 2.0 - 1.0;
    }

    static double smooth(double t) { return t * t * (3 - 2 * t); }

    /** 0080n 梯度噪声（Perlin 式，五次衰减，约 [−1,1]）：格点处斜率不为 0。值噪声在格点处斜率为 0，
     *  蜿蜒偏移在格点附近"停平"再转向 → 小河的弯成方波（水文图实证）。 */
    static double gradNoise(long seed, double x, double z, double wl) {
        double u = x / wl, v = z / wl;
        long gx = (long) Math.floor(u), gz = (long) Math.floor(v);
        double fx = u - gx, fz = v - gz;
        double n00 = gdot(seed, gx, gz, fx, fz), n10 = gdot(seed, gx + 1, gz, fx - 1, fz);
        double n01 = gdot(seed, gx, gz + 1, fx, fz - 1), n11 = gdot(seed, gx + 1, gz + 1, fx - 1, fz - 1);
        double sx = fade5(fx), sz = fade5(fz);
        double a = n00 + (n10 - n00) * sx, b = n01 + (n11 - n01) * sx;
        return 1.6 * (a + (b - a) * sz);
    }

    static double gdot(long seed, long gx, long gz, double dx, double dz) {
        double ang = hash01(seed, gx, gz) * 2 * Math.PI;
        return Math.cos(ang) * dx + Math.sin(ang) * dz;
    }

    static double fade5(double t) { return t * t * t * (t * (t * 6 - 15) + 10); }

}
