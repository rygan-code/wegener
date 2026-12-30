package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.BoundedGridCache;
import com.wegener.util.HashKeys;

/**
 * 0116 共享地质量（梳理计划第 2 步，见 docs/design/geology/COMPONENT_INVENTORY.md 第二节）：
 * 起伏层/装饰层的分量都从这里读"哪里该有"，替换各自的独立噪声省份图。
 * 0125：生产路径经 {@link #fromGeology} 用到 U、K（Relief 谷—岭幅度，在 Relief 自己的节点上算，不经本类缓存）；
 * 0129：{@link Relief} 完整接入 {@link #fromGeology}（U、K、BASEMENT、SOFT、ARID）供各陡崖/台地/岛山及 MacroHydro 辫状河共用；{@link #at} 与 B 供探针/出图。
 *
 * <p>五个量（64 格节点、双线性插值，同 Relief.geo 网格）：</p>
 * <ul>
 *   <li><b>U 抬升量</b>（格，≥0）：宏观构造增量的正部分 = 山体 + 高原 + 穹隆 + 克拉通高原（褶皱是正负波，不计）；{@code u01 = 1 − e^(−U/80)}。</li>
 *   <li><b>L 岩性</b>：沉积（含浅海/台地碳酸盐 `CARBONATE` 子类）、褶皱带变形沉积岩、火山岩（热点 + 岛弧层状火山）、结晶基底；{@code soft} = 软度加权（灰岩略硬于页岩）。</li>
 *   <li><b>A 干旱度</b>（0..1）：年降水 0.55 → 0.10 的平滑反比（Relief 现用的"干旱"阈值 0.10–0.28 落在其高端）。</li>
 *   <li><b>K 可蚀性</b>（0..1）：岩性 × 气候 = (0.25 + 0.75·soft) × (0.4 + 0.6·(1 − A))，寒带冻融 +0.15（年均 −10…+5 °C 钟形）。</li>
 *   <li><b>B 下切势</b>（格/格，≥0）：0125 起 = 高出局地侵蚀基准面（最近的海面或主干河面）的高度 ÷ 到它的水平距离（见 {@link #incisionPotential}）；
 *       原为"宏观高程 − 63"，与 U 相关 0.9、是冗余量。</li>
 * </ul>
 * <p>注意：U、L 现读的克拉通/沉积盆地/褶皱权重本身仍有一部分来自噪声省份（第 4 步宏观层再改）；
 * 本层的意义是让下游分量只认这一组量——宏观省份改为地质推出后，下游自动跟着变。</p>
 */
public final class Geology {
    private Geology() {}

    public static final int U = 0, U01 = 1, SED = 2, FOLDBELT = 3, VOLC = 4, BASEMENT = 5, SOFT = 6, ARID = 7, K = 8, B = 9, CARBONATE = 10, SUTURE = 11;
    static final int N = 12;
    static final double GRID = 64;

    static final int STRATA_OFFSET = 160, STRATA_LEN = 720, STRATA_PROFILES = 16;
    static final double BASIN_GRID = 4096.0;
    static final double BASIN_WARP_GRID = 512.0;
    private static final int KIMBERLITE_CELL = 256;
    private static final double[] NO_KIMBERLITE = new double[0];

    public static final int ROCK_STONE = 0, ROCK_DEEPSLATE = 1, ROCK_GRANITE = 2, ROCK_DIORITE = 3,
        ROCK_ANDESITE = 4, ROCK_TUFF = 5, ROCK_BASALT = 6, ROCK_SMOOTH_BASALT = 7, ROCK_BLACKSTONE = 8,
        ROCK_CALCITE = 9, ROCK_DRIPSTONE = 10, ROCK_SANDSTONE = 11, ROCK_RED_SANDSTONE = 12,
        ROCK_TERRACOTTA = 13, ROCK_LIGHT_GRAY_TERRACOTTA = 14, ROCK_PACKED_MUD = 15;

    private static final String[] ROCK_CODE_NAMES = {
        "stone", "deepslate", "granite", "diorite", "andesite", "tuff", "basalt", "smooth_basalt",
        "blackstone", "calcite", "dripstone_block", "sandstone", "red_sandstone", "terracotta",
        "light_gray_terracotta", "packed_mud"
    };

    private static final class State {
        final long epoch, seed, gen;
        final BoundedGridCache<double[]> nodes = new BoundedGridCache<>(48_000);
        final BoundedGridCache<double[]> baseCells = new BoundedGridCache<>(48_000);
        final BoundedGridCache<double[]> basinWarpNodes = new BoundedGridCache<>(8_192);
        final BoundedGridCache<double[]> kimPipes = new BoundedGridCache<>(32_000);
        final float[][] strataBenchDelta = new float[STRATA_PROFILES][STRATA_LEN];
        final float[][] strataHardness = new float[STRATA_PROFILES][STRATA_LEN];
        final float[][] strataThin = new float[STRATA_PROFILES][STRATA_LEN];
        final float[][] strataFacies = new float[STRATA_PROFILES][STRATA_LEN];

        State(long epoch, long seed, long gen) {
            this.epoch = epoch;
            this.seed = seed;
            this.gen = gen;
            for (int p = 0; p < STRATA_PROFILES; p++) {
                buildStrataTable(seed ^ mixHash(0x57A7B451L, p),
                    strataBenchDelta[p], strataHardness[p], strataThin[p], strataFacies[p]);
            }
        }
    }
    private static final java.util.concurrent.atomic.AtomicLong STATE_GEN = new java.util.concurrent.atomic.AtomicLong();
    private static volatile State STATE;

    private static void buildStrataTable(long seed, float[] benchDelta, float[] hardness, float[] thin, float[] facies) {
        double[] rawH = new double[STRATA_LEN];
        double[] rawT = new double[STRATA_LEN];
        double[] rawF = new double[STRATA_LEN];
        int i = 0;
        int bedIdx = 0;
        int stoneRun = 0, nonStoneRun = 0;
        boolean nextHard = (mixHash(seed, 0) & 1L) == 0L;
        while (i < STRATA_LEN) {
            long h = mixHash(seed ^ 0x57A7A99L, bedIdx);
            long hf = mixHash(seed ^ 0x57A7FA0L, bedIdx++);
            double u1 = ((h >>> 11) & 0xFFFF) / 65536.0;
            double u2 = ((h >>> 27) & 0xFFFF) / 65536.0;
            double u3 = ((h >>> 43) & 0xFFFF) / 65536.0;
            double u4 = ((hf >>> 11) & 0xFFFF) / 65536.0;
            double u5 = ((hf >>> 27) & 0xFFFF) / 65536.0;
            int thick;
            double hardVal;
            double thinVal = 0.0;
            if (nextHard) {
                if (u1 < 0.20) {
                    thick = 2 + (int) Math.floor(u2 * 3.0);
                    hardVal = 0.78 + 0.14 * u3;
                    thinVal = 1.0;
                } else if (u1 < 0.62) {
                    thick = 5 + (int) Math.floor(u2 * 8.0);
                    hardVal = 0.74 + 0.22 * u3;
                } else {
                    thick = 5 + (int) Math.floor(u2 * 7.0);
                    hardVal = 0.56 + 0.16 * u3;
                }
            } else {
                thick = 4 + (int) Math.floor(u2 * 8.0);
                hardVal = 0.12 + 0.24 * u3;
            }
            boolean isStoneBed;
            if (stoneRun >= 2) isStoneBed = false;
            else if (nonStoneRun >= 2) isStoneBed = true;
            else isStoneBed = u4 < 0.48;
            if (isStoneBed) { stoneRun++; nonStoneRun = 0; }
            else { nonStoneRun++; stoneRun = 0; }
            double faciesVal = isStoneBed ? (0.06 + 0.18 * u5) : (0.74 + 0.22 * u5);
            for (int k = 0; k < thick && i < STRATA_LEN; k++, i++) {
                rawH[i] = hardVal;
                rawT[i] = thinVal;
                rawF[i] = faciesVal;
            }
            nextHard = !nextHard;
        }
        double[] smoothH = new double[STRATA_LEN];
        for (int j = 0; j < STRATA_LEN; j++) {
            int jm = Math.max(0, j - 1), jp = Math.min(STRATA_LEN - 1, j + 1);
            double sh = 0.20 * rawH[jm] + 0.60 * rawH[j] + 0.20 * rawH[jp];
            smoothH[j] = sh;
            hardness[j] = (float) sh;
            thin[j] = (float) (0.20 * rawT[jm] + 0.60 * rawT[j] + 0.20 * rawT[jp]);
            facies[j] = (float) (0.15 * rawF[jm] + 0.70 * rawF[j] + 0.15 * rawF[jp]);
        }
        double[] rawD = new double[STRATA_LEN];
        double acc = 0.0;
        for (int j = 0; j < STRATA_LEN; j++) {
            acc = acc * 0.87 + (smoothH[j] - 0.50) * 1.95;
            rawD[j] = acc;
        }
        float[] smD = new float[STRATA_LEN];
        for (int j = 0; j < STRATA_LEN; j++) {
            double dm = rawD[Math.max(0, j - 1)];
            double d0 = rawD[j];
            double dp = rawD[Math.min(STRATA_LEN - 1, j + 1)];
            double v = 0.25 * dm + 0.50 * d0 + 0.25 * dp;
            smD[j] = (float) Math.max(-4.6, Math.min(4.6, v));
        }
        benchDelta[0] = smD[0];
        for (int j = 1; j < STRATA_LEN; j++) {
            float minD = benchDelta[j - 1] - 0.95f;
            float maxD = benchDelta[j - 1] + 1.25f;
            float v = Math.max(minD, Math.min(maxD, smD[j]));
            benchDelta[j] = Math.max(-4.6f, Math.min(4.6f, v));
        }
    }

    private static long mixHash(long seed, long idx) {
        long h = seed * 0x9E3779B97F4A7C15L + idx * 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 29;
        return h;
    }

    /** 释放静态地质缓存，供关服或测试切换调用。 */
    public static void clearState() {
        STATE_GEN.incrementAndGet();
        State old = STATE;
        STATE = null;
        if (old != null) {
            old.nodes.clear();
            old.baseCells.clear();
            old.basinWarpNodes.clear();
            old.kimPipes.clear();
        }
    }

    private static State state() {
        long e = com.wegener.util.SeedEpoch.world();
        long sd = MacroClimate.isBound() ? MacroClimate.seed() : 0L;
        State s = STATE;
        if (s == null || s.epoch != e || s.seed != sd) {
            synchronized (Geology.class) {
                e = com.wegener.util.SeedEpoch.world();
                sd = MacroClimate.isBound() ? MacroClimate.seed() : 0L;
                s = STATE;
                if (s == null || s.epoch != e || s.seed != sd) {
                    s = new State(e, sd, STATE_GEN.incrementAndGet());
                    STATE = s;
                }
            }
        }
        return s;
    }

    private static final class GMemo {
        long epoch = -1L;
        final long[] k = new long[64];
        final double[][] v = new double[64][];
        final long[] bwK = new long[16];
        final double[][] bwV = new double[16][];
        final double[] bw2 = new double[2];
        final double[] th4 = new double[4];
    }
    private static final ThreadLocal<GMemo> MEMO = ThreadLocal.withInitial(GMemo::new);

    private static GMemo memo(State st) {
        GMemo m = MEMO.get();
        if (m.epoch != st.gen) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.bwV, null);
            m.epoch = st.gen;
        }
        return m;
    }

    private static double[] fastNode(State st, GMemo m, int i, int j) {
        long key = HashKeys.of(i, j);
        int slot = (i * 31 + j) & 63;
        if (m.v[slot] != null && m.k[slot] == key) return m.v[slot];
        double[] v = node(st, key, i, j);
        m.k[slot] = key;
        m.v[slot] = v;
        return v;
    }

    private static double[] fastBasinWarpNode(State st, GMemo m, int i, int j) {
        long key = HashKeys.of(i, j);
        int slot = (i * 31 + j) & 15;
        if (m.bwV[slot] != null && m.bwK[slot] == key) return m.bwV[slot];
        double[] v = st.basinWarpNodes.getByKey(key);
        if (v == null) {
            double x = i * BASIN_WARP_GRID, z = j * BASIN_WARP_GRID;
            v = new double[] {
                900.0 * Relief.fbmPublic(st.seed ^ 0xB451D1L, x, z, 3200.0, 2, 0.5),
                900.0 * Relief.fbmPublic(st.seed ^ 0xB451D2L, x, z, 3200.0, 2, 0.5)
            };
            v = st.basinWarpNodes.putIfAbsentAndGetByKey(key, v);
        }
        m.bwK[slot] = key;
        m.bwV[slot] = v;
        return v;
    }

    private static void basinWarpInto(State st, GMemo m, double x, double z, double[] out2) {
        double fx = x / BASIN_WARP_GRID, fz = z / BASIN_WARP_GRID;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = fastBasinWarpNode(st, m, i, j);
        double[] b = fastBasinWarpNode(st, m, i + 1, j);
        double[] c = fastBasinWarpNode(st, m, i, j + 1);
        double[] d = fastBasinWarpNode(st, m, i + 1, j + 1);
        double x0 = a[0] + (b[0] - a[0]) * tx, x1 = c[0] + (d[0] - c[0]) * tx;
        double z0 = a[1] + (b[1] - a[1]) * tx, z1 = c[1] + (d[1] - c[1]) * tx;
        out2[0] = x0 + (x1 - x0) * tz;
        out2[1] = z0 + (z1 - z0) * tz;
    }

    /** 零分配版共享地质量插值：写入调用方复用的 {@code out12[12]} 并返回之（与 {@link #at(double, double)} 逐位一致）。 */
    public static double[] atInto(double x, double z, double[] out12) {
        State st = state();
        GMemo m = memo(st);
        double fx = x / GRID, fz = z / GRID;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = fastNode(st, m, i, j), b = fastNode(st, m, i + 1, j);
        double[] c = fastNode(st, m, i, j + 1), d = fastNode(st, m, i + 1, j + 1);
        for (int k = 0; k < N; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            out12[k] = h0 + (h1 - h0) * tz;
        }
        return out12;
    }

    /** 本点的共享地质量（下标见常量）。 */
    public static double[] at(double x, double z) {
        return atInto(x, z, new double[N]);
    }

    /** 零分配双通道插值 {K, B}（供 A3Dissection 64 格节点热路径复用）。 */
    public static void atKB(double x, double z, double[] out2) {
        State st = state();
        GMemo m = memo(st);
        double fx = x / GRID, fz = z / GRID;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = fastNode(st, m, i, j), b = fastNode(st, m, i + 1, j);
        double[] c = fastNode(st, m, i, j + 1), d = fastNode(st, m, i + 1, j + 1);
        double k0 = a[K] + (b[K] - a[K]) * tx, k1 = c[K] + (d[K] - c[K]) * tx;
        out2[0] = k0 + (k1 - k0) * tz;
        double b0 = a[B] + (b[B] - a[B]) * tx, b1 = c[B] + (d[B] - c[B]) * tx;
        out2[1] = b0 + (b1 - b0) * tz;
    }

    static double[] node(int i, int j) {
        return node(state(), HashKeys.of(i, j), i, j);
    }

    private static double[] node(State st, long key, int i, int j) {
        double[] v = st.nodes.getByKey(key);
        if (v != null) return v;
        double[] rn = Relief.geologyNodeBase(i, j);
        v = new double[N];
        System.arraycopy(rn, 16, v, 0, N);
        v[B] = incisionPotential(i * GRID, j * GRID, rn[28]);
        return st.nodes.putIfAbsentAndGetByKey(key, v);
    }

    /**
     * 0125 U、L、A、K 由 {@link MacroTerrain#geology} 的输出 + 降水/气温直接算（不再求宏观地形）——Relief 的 64 格节点已有这些量，
     * 谷—岭幅度改由 U × K 驱动时共用同一公式、不多一次宏观求值。返回长度 N 的数组，B 位留 0（要水系，由 {@link #compute} 填）。
     */
    public static double[] fromGeology(double[] g, double p, double t) {
        double mtn = g[0], crat = g[1], sed = g[2], plateau = g[4], fold = g[10], dome = g[12], hot = g[9];
        double arcVolc = g.length > 16 ? g[16] : 0;
        double marineSed = g.length > 17 ? g[17] : sed;
        double suture = g.length > 18 ? g[18] : 0;
        double foldEnv = g.length > 19 ? g[19] : Math.abs(fold);
        double accrW = g.length > 20 ? g[20] : 0.0;
        double lipW = g.length > 23 ? g[23] : 0.0;
        double landLipW = g.length > 28 ? g[28] : 0.0;
        double up = Math.max(0, mtn) + Math.max(0, plateau) + Math.max(0, dome) + 28 * crat;
        // 岩性：火山（热点 + 岛弧喷发 + 大洋/大陆洪泛玄武岩 LIP 覆盖）→ 沉积盆地（海平面温度重构 + 构造抬升保留灰岩，平坦极寒低地维持碎屑沉积）→ 褶皱带（含俯冲增生楔变形海沟沉积）→ 结晶基底
        double wVolc = clamp01(Math.max(Math.max(hot, arcVolc), Math.max(0.85 * lipW, 0.85 * landLipW)));
        double rem = 1 - wVolc;
        double tSea = t + 0.055 * up;
        double upliftPreserve = Relief.sstep(20.0, 75.0, up);
        double carbFactor = Math.max(0.25 + 0.75 * Relief.sstep(-2.0, 16.0, tSea), 0.78 * upliftPreserve);
        double warmCarb = clamp01(marineSed) * carbFactor;
        double sedCover = clamp01(Math.max(Math.max(sed, warmCarb), 0.55 * accrW));
        double wSed = rem * sedCover;
        double foldW = Relief.sstep(1.5, 8.0, Math.max(Math.abs(fold), foldEnv));
        double foldSignal = Math.max(foldW, 0.75 * accrW);
        double wFold = rem * (1 - sedCover) * Relief.sstep(0.05, 0.85, foldSignal);
        double wBase = Math.max(0, 1 - wVolc - wSed - wFold);
        double wCarb = rem * warmCarb;
        double soft = Math.max(0, wSed - 0.20 * wCarb) + 0.6 * wFold + 0.4 * wVolc + 0.15 * wBase;
        double arid = Relief.sstep(0.55, 0.10, p);
        double frost = Math.exp(-((t + 2.5) / 7.5) * ((t + 2.5) / 7.5));
        double k = Math.min(1, (0.25 + 0.75 * soft) * (0.4 + 0.6 * (1 - arid)) + 0.15 * frost);
        return new double[] {up, 1 - Math.exp(-up / 80), wSed, wFold, wVolc, wBase, soft, arid, k, 0, wCarb, suture};
    }

    static final int B_SEARCH = 2;            // 0131 ±2 粗格（±1024 格，贴合 MacroHydro 求解窗口免触发 3km 远端冷解）
    static final int B_FALLBACK_CELLS = 6;    // 无邻近海/主干河时保持原远距估计，稳定台面 B 量级
    static final double B_MAJOR_Q = 16;       // 0125 主干河流量门槛（= 4×成河门槛 RIVER_Q）
    static final double B_L0 = 256;           // 0125 距离正则（半粗格：基准面就在本格时不除以 0）
    private static final double[] EMPTY_BASE = new double[0];

    private static double[] baseWindow(int cx, int cz) {
        State st = state();
        long key = HashKeys.of(cx, cz);
        double[] cached = st.baseCells.getByKey(key);
        if (cached != null) return cached;
        double[] buf = new double[(2 * B_SEARCH + 1) * (2 * B_SEARCH + 1) * 3];
        int n = 0;
        for (int dz = -B_SEARCH; dz <= B_SEARCH; dz++) {
            for (int dx = -B_SEARCH; dx <= B_SEARCH; dx++) {
                int gx = cx + dx, gz = cz + dz;
                double lv = com.wegener.hydro.MacroHydro.majorBaseLevel(gx, gz, B_MAJOR_Q);
                if (Double.isNaN(lv)) continue;
                buf[n++] = gx * 512 + 256;
                buf[n++] = gz * 512 + 256;
                buf[n++] = lv;
            }
        }
        double[] res = n == 0 ? EMPTY_BASE : java.util.Arrays.copyOf(buf, n);
        return st.baseCells.putIfAbsentAndGetByKey(key, res);
    }

    /**
     * 0125 B 下切势（无量纲，格/格）：本点高出局地侵蚀基准面的高度 ÷ 到该基准面的水平距离
     * = (h − z_b) / (d_b + 256)。基准面 = ±2 粗格内最近的、低于本点的海面（63）或主干河（粗格 Q ≥ 16，水面取粗格河面），
     * 按 512 粗格窗口共享缓存；都没有时取海面、距离按原远距估计（避免高台面内部 B 虚高）。
     */
    static double incisionPotential(double x, double z, double h) {
        if (h <= 63) return 0;
        int cx = (int) Math.floor(x / 512), cz = (int) Math.floor(z / 512);
        double[] base = baseWindow(cx, cz);
        double dFall = (B_FALLBACK_CELLS + 0.5) * 512;
        double wSum = 1e-3;
        double bSum = 1e-3 * ((h - 63.0) / (dFall + B_L0));
        for (int i = 0; i < base.length; i += 3) {
            double dh = h - base[i + 2];
            if (dh <= 0.0) continue;
            double d = Math.hypot(base[i] - x, base[i + 1] - z);
            if (d >= 1280.0) continue;
            double w = Relief.sstep(0.0, 4.0, dh) * (1.0 - Relief.sstep(960.0, 1280.0, d)) * (Math.exp(-d / 220.0) + 0.02);
            wSum += w;
            bSum += w * (dh / (d + B_L0));
        }
        return bSum / wSum;
    }

    private static double kimHash01(long seed, int gx, int gz, long salt) {
        long h = mixHash(seed ^ salt, ((long) gx * 0x9E3779B97F4A7C15L) ^ ((long) gz * 0xBF58476D1CE4E5B9L));
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /**
     * 离散竖直金伯利岩筒（Kimberlite Pipe）缓存：{px, pz, rTop, hostScore, ph1, ph2}，无岩筒返回空数组。
     * 仅在厚冷古克拉通基底（host >= 0.45）的 256m 格网内以 ~30% 概率生成直径 36–60m 的胡萝卜状深源超基性角砾筒。
     */
    private static double[] kimberlitePipeInCell(State st, int gx, int gz) {
        long k = HashKeys.of(gx, gz);
        double[] cached = st.kimPipes.getByKey(k);
        if (cached != null) return cached;
        double[] res = NO_KIMBERLITE;
        if (kimHash01(st.seed, gx, gz, 0xA14B01L) < 0.30) {
            double px = (gx + 0.18 + 0.64 * kimHash01(st.seed, gx, gz, 0xA14B02L)) * KIMBERLITE_CELL;
            double pz = (gz + 0.18 + 0.64 * kimHash01(st.seed, gx, gz, 0xA14B03L)) * KIMBERLITE_CELL;
            double[] gp = at(px, pz);
            double[] rgp = Relief.geology(px, pz);
            double host = rgp[1] * gp[BASEMENT] * Relief.sstep(0.72, 0.90, rgp[8]);
            if (host >= 0.45 && gp[VOLC] < 0.30) {
                double rTop = 18.0 + 12.0 * kimHash01(st.seed, gx, gz, 0xA14B04L);
                double ph1 = 6.2831853 * kimHash01(st.seed, gx, gz, 0xA14B05L);
                double ph2 = 6.2831853 * kimHash01(st.seed, gx, gz, 0xA14B06L);
                res = new double[]{px, pz, rTop, host, ph1, ph2};
            }
        }
        return st.kimPipes.putIfAbsentAndGetByKey(k, res);
    }

    /**
     * 采样列 (x, z) 相对于最近离散金伯利岩筒的 2D 归一径向信息：{normDistAtTop, hostScore}（不在岩筒附近返回 null）。
     * 供区块列预计算与 3D 岩筒胡萝卜半径缩放复用（非厚克拉通列 0 开销早退）。
     */
    public static double[] kimberlitePipeColumn(double x, double z, double[] g, double[] rg) {
        if (rg[1] <= 0.35 || rg[8] <= 0.66 || g[BASEMENT] <= 0.25 || g[VOLC] >= 0.35) return null;
        State st = state();
        int gx0 = Math.floorDiv((int) Math.floor(x), KIMBERLITE_CELL);
        int gz0 = Math.floorDiv((int) Math.floor(z), KIMBERLITE_CELL);
        double bestQ = 2.0;
        double bestHost = 0.0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                double[] pipe = kimberlitePipeInCell(st, gx0 + dx, gz0 + dz);
                if (pipe.length == 0) continue;
                double ddx = x - pipe[0], ddz = z - pipe[1];
                double rTop = pipe[2];
                double maxR = rTop * 1.30;
                double d2 = ddx * ddx + ddz * ddz;
                if (d2 >= maxR * maxR) continue;
                double ang = Math.atan2(ddz, ddx);
                double shape = 1.0 + 0.13 * Math.cos(2.0 * ang + pipe[4]) + 0.07 * Math.sin(3.0 * ang + pipe[5]);
                double qTop = Math.sqrt(d2) / (rTop * shape);
                if (qTop < bestQ) {
                    bestQ = qTop;
                    bestHost = pipe[3];
                }
            }
        }
        return bestQ < 1.15 ? new double[]{bestQ, bestHost} : null;
    }

    /** 由列预计算的金伯利岩筒 2D 归一半径换算深度 y 处的胡萝卜状 3D 归一半径（浅宽深窄：y=-60 缩至 0.62×，y=+18 展至 1.00×）。 */
    private static double kimberliteQAtY(double qTop, int y) {
        double taper = 0.62 + 0.38 * Relief.sstep(-60.0, 18.0, y);
        return qTop / taper;
    }

    /** 计算指定世界坐标 (x, z) 在成矿地质省 {@code province} 的潜力评分（矿石放置器与 /wegener info 共用）。 */
    public static double provinceScore(String province, double x, double z) {
        double[] g = at(x, z);
        double[] rg = Relief.geology(x, z);
        return switch (province) {
            case "volcanic" -> {
                // 斑岩铜金与浅成低温热液金：由真实俯冲火山弧/热点/活动岩浆/裂谷热源主导；冷古 LIP 降权不触发斑岩母矿
                double arcHot = rg.length > 38 ? Math.max(rg[36], rg[38]) : g[VOLC];
                double magma = Math.max(activeMagmaScore(x, z),
                    Math.max(arcHot, Relief.sstep(3.0, 14.0, rg[7]) * 0.65));
                yield Math.max(magma, 0.28 * g[VOLC]);
            }
            case "sedimentary" -> g[SED];
            case "peat_shallow" -> {
                // 真实浅层泥炭/褐煤：严限陆面沉积覆盖与湿润平缓冲积/湿地，排除花岗岩盾地与火山熔岩深岩
                if (Relief.macroHeightApprox(x, z) < 63.0) yield 0.0;
                double hostOk = (1.0 - Relief.sstep(0.42, 0.78, g[BASEMENT]))
                    * (1.0 - Relief.sstep(0.32, 0.68, g[VOLC]));
                double wetFlat = Relief.sstep(0.38, 0.68, rg[6]) * (1.0 - Relief.sstep(18.0, 55.0, rg[0]));
                yield hostOk * Math.max(g[SED] * 0.85, wetFlat * 0.85);
            }
            case "craton" -> Relief.sstep(0.56, 0.72, rg[8])
                * Math.max(rg[1], 0.72 * g[BASEMENT] * Relief.sstep(0.20, 0.60, rg[1]));
            case "kimberlite" -> {
                double[] kp = kimberlitePipeColumn(x, z, g, rg);
                if (kp == null) yield 0.0;
                double qMid = kimberliteQAtY(kp[0], 0);
                yield clamp01((0.68 + 0.32 * kp[1]) * (1.0 - Relief.sstep(0.65, 1.02, qMid)));
            }
            case "collision_suture" -> Math.max(g[SUTURE], g[FOLDBELT] * Relief.sstep(35.0, 95.0, rg[0]));
            case "orogenic_copper" -> Relief.sstep(0.56, 0.72, rg[8])
                * Math.max(g[FOLDBELT], Math.max(g[SUTURE] * 0.90, g[VOLC] * 0.50));
            case "carbonate" -> g[CARBONATE];
            case "carbonate_contact" -> {
                // 真夕卡岩接触变质带：取消 0.35 假保底，须碳酸盐岩与活动岩浆/火山/缝合/强褶皱热液真实接触
                double heat = Math.max(activeMagmaScore(x, z),
                    Math.max(0.85 * g[VOLC], Math.max(0.75 * g[SUTURE], 0.55 * g[FOLDBELT])));
                yield g[CARBONATE] * Relief.sstep(0.10, 0.44, heat);
            }
            case "ridge_vms" -> {
                if (rg[8] >= 0.62) yield 0.0;
                double[] tg = com.wegener.terrain.macro.MacroTerrain.geology(x, z);
                int kind = (int) Math.round(tg[8]);
                double ridge = (kind == 2 && rg[9] <= 420.0) ? (1.0 - Relief.sstep(80.0, 380.0, tg[7])) : 0.0;
                double arc = tg[16] > 0.0 ? 0.85 * Relief.sstep(0.10, 0.45, tg[16])
                    : (tg[9] >= 0.35 ? 0.72 * Relief.sstep(0.35, 0.70, tg[9]) : 0.0);
                yield Math.max(ridge, arc) * (1.0 - Relief.sstep(0.48, 0.62, rg[8]));
            }
            case "hydrothermal_active" -> {
                // 活跃热液流体带：仅由真实活动岩浆热场 + 活动高造山带深部变质脱水 + 陆缘弧后拉张热流驱动（彻底剔除冷古缝合线与冷古 LIP 洪泛玄武岩）
                double[] th = memo(state()).th4;
                Relief.activeThermalInto(x, z, th);
                double magma = Math.max(Math.max(th[0], Relief.sstep(2.0, 12.0, th[1])), provinceScore("ridge_vms", x, z));
                double orogHydro = 0.65 * g[FOLDBELT] * Relief.sstep(40.0, 105.0, rg[0]);
                double backArcHydro = 0.55 * Relief.sstep(0.18, 0.55, th[2]) * Relief.sstep(0.45, 0.62, rg[8]);
                double convHydro = 0.42 * Relief.sstep(0.28, 0.72, th[3]) * Relief.sstep(0.48, 0.64, rg[8]) * Relief.sstep(18.0, 60.0, rg[0]);
                yield Math.max(magma, Math.max(orogHydro, Math.max(backArcHydro, convHydro)));
            }
            case "hydrothermal_deep" -> {
                double[] th = memo(state()).th4;
                Relief.activeThermalInto(x, z, th);
                double magma = Math.max(Math.max(th[0], Relief.sstep(2.0, 12.0, th[1])), provinceScore("ridge_vms", x, z));
                double orogDeep = 0.60 * g[FOLDBELT] * Relief.sstep(40.0, 105.0, rg[0]);
                double backArcDeep = 0.50 * Relief.sstep(0.18, 0.55, th[2]) * Relief.sstep(0.45, 0.62, rg[8]);
                yield Math.max(magma, Math.max(orogDeep, backArcDeep));
            }
            case "continental_bg" -> rg[8] >= 0.56 ? 1.0 : 0.0;
            default -> 0.0;
        };
    }

    /**
     * 现今活动岩浆/高地幔热流评分 ∈ [0, 1]（活火山热点、俯冲火山弧、活动大陆裂谷、活动洋脊/岛弧 VMS）。
     * 与岩石成分 {@code g[VOLC]}（含已冷却的古 LIP 洪泛玄武岩高原）及冷古缝合带 {@code g[SUTURE]} 严格解耦，
     * 专供 {@code DeepCavernsPlanner} 深部熔融岩浆层热源判定。
     */
    public static double activeMagmaScore(double x, double z) {
        double[] th = memo(state()).th4;
        Relief.activeThermalInto(x, z, th);
        double rift = Relief.sstep(2.0, 12.0, th[1]);
        double vms = provinceScore("ridge_vms", x, z);
        return Math.max(Math.max(th[0], rift), vms);
    }

    private static double placerGoldSource(double x, double z) {
        double[] g = at(x, z);
        double[] rg = Relief.geology(x, z);
        double volcGold = provinceScore("volcanic", x, z);
        return Math.max(volcGold, Math.max(0.85 * rg[1] * g[BASEMENT], Math.max(g[SUTURE], 0.75 * g[FOLDBELT])));
    }

    /** 三维成矿地质潜力评分（便捷重载，不限定层带与埋深）。 */
    public static double provinceScore3D(String province, double x, int y, double z) {
        return provinceScore3D(province, x, y, z, -1, -1, -1);
    }

    /** 三维成矿地质潜力评分：支持冲积砂金（上游高地真物源）、3D 胡萝卜状金伯利岩筒、限定地层带与绝对埋深门控。 */
    public static double provinceScore3D(String province, double x, int y, double z,
                                         int reqStrataBand, int minDepth, int maxDepth) {
        if ("kimberlite".equals(province)) {
            if (y > 24) return 0.0;
            double[] g = at(x, z);
            double[] rg = Relief.geology(x, z);
            double[] kp = kimberlitePipeColumn(x, z, g, rg);
            if (kp == null) return 0.0;
            double qY = kimberliteQAtY(kp[0], y);
            double domeTop = 22.0 - 12.0 * kp[0] * kp[0];
            if (y > domeTop) return 0.0;
            return clamp01((0.68 + 0.32 * kp[1]) * (1.0 - Relief.sstep(0.65, 1.02, qY)));
        }
        if ("placer_gold".equals(province)) {
            double surfY = com.wegener.erosion.MacroErosion.finalHeight(x, z);
            if (surfY < 63.0) return 0.0;
            int effMin = minDepth >= 0 ? minDepth : 1;
            int effMax = maxDepth >= 0 ? maxDepth : 14;
            double depth = surfY - y;
            if (depth < effMin || depth > effMax) return 0.0;
            double vNorm = com.wegener.hydro.MacroHydro.valleyNorm(x, z);
            double[] fan = com.wegener.erosion.MacroErosion.alluvialFanInfo(x, z);
            double depW = Math.max(
                1.0 - Relief.sstep(0.65, 1.30, vNorm),
                fan != null ? (1.0 - Relief.sstep(0.30, 1.15, fan[0])) : 0.0
            );
            if (depW <= 0.01) return 0.0;
            // 仅采纳本地及真正高于本河谷/冲积扇（>= surfY + 8）的 8 方向蚀源高地，杜绝下游低地反向倒灌砂金
            double src = placerGoldSource(x, z);
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25), ca = Math.cos(a), sa = Math.sin(a);
                for (int step = 0; step < 2; step++) {
                    double dist = step == 0 ? 384.0 : 640.0;
                    double sx = x + dist * ca, sz = z + dist * sa;
                    if (Relief.macroHeightApprox(sx, sz) >= surfY + 8.0) {
                        double cand = placerGoldSource(sx, sz);
                        if (cand > src) src = cand;
                    }
                }
            }
            return depW * Relief.sstep(0.18, 0.55, src)
                * Relief.sstep(0.0, 1.5, depth) * (1.0 - Relief.sstep(10.0, 15.0, depth));
        }
        if (minDepth >= 0 || maxDepth >= 0) {
            double depth = com.wegener.erosion.MacroErosion.finalHeight(x, z) - y;
            if (minDepth >= 0 && depth < minDepth) return 0.0;
            if (maxDepth >= 0 && depth > maxDepth) return 0.0;
        }
        double base = provinceScore(province, x, z);
        if (base <= 0.0) return 0.0;
        if (reqStrataBand >= 0 && strataWeight(x, z) >= 0.25 && strataBand(x, z, y) != reqStrataBand) {
            return 0.0;
        }
        return base;
    }

    private static int basinProfile(long seed, int bi, int bj) {
        long h = mixHash(seed ^ 0xB45170L, ((long) bi * 0x9E3779B97F4A7C15L) ^ ((long) bj * 0xBF58476D1CE4E5B9L));
        return (int) (h >>> 60) & (STRATA_PROFILES - 1);
    }

    /** 所属宏观沉积盆地的独立地层柱剖面编号 ∈ [0, 15]（经低频构造域扭曲，消除正交方格网格感）。 */
    public static int strataProfileId(double x, double z) {
        State st = state();
        GMemo m = memo(st);
        basinWarpInto(st, m, x, z, m.bw2);
        int bi = (int) Math.floor((x + m.bw2[0]) / BASIN_GRID + 0.5);
        int bj = (int) Math.floor((z + m.bw2[1]) / BASIN_GRID + 0.5);
        return basinProfile(st.seed, bi, bj);
    }

    private static double sampleFloat(float[] arr, double idx) {
        if (idx <= 0.0) return arr[0];
        if (idx >= STRATA_LEN - 1) return arr[STRATA_LEN - 1];
        int i = (int) idx;
        double f = idx - i;
        return arr[i] + (arr[i + 1] - arr[i]) * f;
    }

    private static int strataBandFrom(double hard, double thin) {
        if (hard < 0.44) return 2;
        if (hard < 0.68) return 1;
        return thin >= 0.42 ? 3 : 0;
    }

    /** 区块列级地层双线性插值参数包（每列预计算 1 次，供 {@link #subsurfaceRockIdCol} 零开销连续读层）。 */
    public static final class ColStrata {
        public final int p00, p10, p01, p11;
        public final double ux, uz;
        final float[] h00, h10, h01, h11;
        final float[] t00, t10, t01, t11;
        final float[] f00, f10, f01, f11;

        ColStrata(State st, int p00, int p10, int p01, int p11, double ux, double uz) {
            this.p00 = p00; this.p10 = p10; this.p01 = p01; this.p11 = p11;
            this.ux = ux; this.uz = uz;
            this.h00 = st.strataHardness[p00]; this.h10 = st.strataHardness[p10];
            this.h01 = st.strataHardness[p01]; this.h11 = st.strataHardness[p11];
            this.t00 = st.strataThin[p00]; this.t10 = st.strataThin[p10];
            this.t01 = st.strataThin[p01]; this.t11 = st.strataThin[p11];
            this.f00 = st.strataFacies[p00]; this.f10 = st.strataFacies[p10];
            this.f01 = st.strataFacies[p01]; this.f11 = st.strataFacies[p11];
        }
    }

    /** 计算指定列 (x, z) 的域扭曲连续盆地双线性地层参数包。 */
    public static ColStrata columnStrata(double x, double z) {
        State st = state();
        GMemo m = memo(st);
        basinWarpInto(st, m, x, z, m.bw2);
        double fx = (x + m.bw2[0]) / BASIN_GRID, fz = (z + m.bw2[1]) / BASIN_GRID;
        int bi = (int) Math.floor(fx), bj = (int) Math.floor(fz);
        double ux = Relief.sstep(0.0, 1.0, fx - bi), uz = Relief.sstep(0.0, 1.0, fz - bj);
        return new ColStrata(
            st,
            basinProfile(st.seed, bi, bj),
            basinProfile(st.seed, bi + 1, bj),
            basinProfile(st.seed, bi, bj + 1),
            basinProfile(st.seed, bi + 1, bj + 1),
            ux, uz
        );
    }

    /** 零分配预计算列 (x, z) 的盆地地层索引与权重（供 FastScape 多步迭代复用），返回 {@code strataWarp + STRATA_OFFSET}。 */
    public static double fillStrataNodeInto(double x, double z, int[] pOut, int pBase, double[] uvOut, int uvBase) {
        State st = state();
        GMemo m = memo(st);
        double warpOff = strataWarp(x, z) + STRATA_OFFSET;
        basinWarpInto(st, m, x, z, m.bw2);
        double fx = (x + m.bw2[0]) / BASIN_GRID, fz = (z + m.bw2[1]) / BASIN_GRID;
        int bi = (int) Math.floor(fx), bj = (int) Math.floor(fz);
        uvOut[uvBase] = Relief.sstep(0.0, 1.0, fx - bi);
        uvOut[uvBase + 1] = Relief.sstep(0.0, 1.0, fz - bj);
        pOut[pBase] = basinProfile(st.seed, bi, bj);
        pOut[pBase + 1] = basinProfile(st.seed, bi + 1, bj);
        pOut[pBase + 2] = basinProfile(st.seed, bi, bj + 1);
        pOut[pBase + 3] = basinProfile(st.seed, bi + 1, bj + 1);
        return warpOff;
    }

    /** 与 {@link #strataHardness(double, double, double)} 逐位等价的零分配预计算硬度查表。 */
    public static double strataHardnessPrecomputed(int[] pArr, int pBase, double ux, double uz, double warpOff, double y) {
        State st = state();
        int p00 = pArr[pBase], p10 = pArr[pBase + 1], p01 = pArr[pBase + 2], p11 = pArr[pBase + 3];
        double yw = y + warpOff;
        double b0 = sampleFloat(st.strataBenchDelta[p00], yw) + (sampleFloat(st.strataBenchDelta[p10], yw) - sampleFloat(st.strataBenchDelta[p00], yw)) * ux;
        double b1 = sampleFloat(st.strataBenchDelta[p01], yw) + (sampleFloat(st.strataBenchDelta[p11], yw) - sampleFloat(st.strataBenchDelta[p01], yw)) * ux;
        double inv = yw - 0.60 * (b0 + (b1 - b0) * uz);
        double h0 = sampleFloat(st.strataHardness[p00], inv) + (sampleFloat(st.strataHardness[p10], inv) - sampleFloat(st.strataHardness[p00], inv)) * ux;
        double h1 = sampleFloat(st.strataHardness[p01], inv) + (sampleFloat(st.strataHardness[p11], inv) - sampleFloat(st.strataHardness[p01], inv)) * ux;
        return h0 + (h1 - h0) * uz;
    }

    /** 大尺度沉积层理平缓起伏与构造倾伏/穹隆拱曲偏移（格），在 Relief 64 格节点复用，无额外逐列噪声开销。 */
    public static double strataWarp(double x, double z) {
        return Relief.bedWarpAt(x, z);
    }

    /** 水平/缓倾未变质沉积与碳酸盐地层权重 ∈ [0, 1]（结晶基底、强褶皱带、高造山带、火山区自然归零）。 */
    public static double strataWeightFrom(double sed, double carb, double fold, double volc, double mtn) {
        double lith = Math.max(sed, carb);
        return Relief.sstep(0.28, 0.62, lith)
            * (1.0 - Relief.sstep(0.18, 0.55, fold))
            * (1.0 - Relief.sstep(42.0, 90.0, mtn))
            * (1.0 - Relief.sstep(0.20, 0.48, volc));
    }

    /** 给定坐标的沉积地层响应权重 ∈ [0, 1]。 */
    public static double strataWeight(double x, double z) {
        double[] g = at(x, z);
        double[] rg = Relief.geology(x, z);
        return strataWeightFrom(g[SED], g[CARBONATE], g[FOLDBELT], g[VOLC], rg[0]);
    }

    /** 分盆地独立沉积岩层垂直台阶响应位移（格，∈ [-3.2, +3.2]，经构造域扭曲与双线性平滑过渡且严格单调保坡）。 */
    public static double strataBenchDelta(double x, double z, double y) {
        State st = state();
        GMemo m = memo(st);
        double idx = y + strataWarp(x, z) + STRATA_OFFSET;
        basinWarpInto(st, m, x, z, m.bw2);
        double fx = (x + m.bw2[0]) / BASIN_GRID, fz = (z + m.bw2[1]) / BASIN_GRID;
        int bi = (int) Math.floor(fx), bj = (int) Math.floor(fz);
        double ux = Relief.sstep(0.0, 1.0, fx - bi), uz = Relief.sstep(0.0, 1.0, fz - bj);
        int p00 = basinProfile(st.seed, bi, bj);
        int p10 = basinProfile(st.seed, bi + 1, bj);
        int p01 = basinProfile(st.seed, bi, bj + 1);
        int p11 = basinProfile(st.seed, bi + 1, bj + 1);
        double v00 = sampleFloat(st.strataBenchDelta[p00], idx);
        double v10 = sampleFloat(st.strataBenchDelta[p10], idx);
        double v01 = sampleFloat(st.strataBenchDelta[p01], idx);
        double v11 = sampleFloat(st.strataBenchDelta[p11], idx);
        double h0 = v00 + (v10 - v00) * ux;
        double h1 = v01 + (v11 - v01) * ux;
        return h0 + (h1 - h0) * uz;
    }

    /** 分盆地地层抗蚀硬度 ∈ [0, 1]（陡崖硬岩阶 ≥0.65，软泥页岩平台 ≤0.35；地形与崖壁涂装同源）。 */
    public static double strataHardness(double x, double z, double y) {
        State st = state();
        GMemo m = memo(st);
        double yw = y + strataWarp(x, z) + STRATA_OFFSET;
        basinWarpInto(st, m, x, z, m.bw2);
        double fx = (x + m.bw2[0]) / BASIN_GRID, fz = (z + m.bw2[1]) / BASIN_GRID;
        int bi = (int) Math.floor(fx), bj = (int) Math.floor(fz);
        double ux = Relief.sstep(0.0, 1.0, fx - bi), uz = Relief.sstep(0.0, 1.0, fz - bj);
        int p00 = basinProfile(st.seed, bi, bj);
        int p10 = basinProfile(st.seed, bi + 1, bj);
        int p01 = basinProfile(st.seed, bi, bj + 1);
        int p11 = basinProfile(st.seed, bi + 1, bj + 1);
        double b0 = sampleFloat(st.strataBenchDelta[p00], yw) + (sampleFloat(st.strataBenchDelta[p10], yw) - sampleFloat(st.strataBenchDelta[p00], yw)) * ux;
        double b1 = sampleFloat(st.strataBenchDelta[p01], yw) + (sampleFloat(st.strataBenchDelta[p11], yw) - sampleFloat(st.strataBenchDelta[p01], yw)) * ux;
        double inv = yw - 0.60 * (b0 + (b1 - b0) * uz);
        double h0 = sampleFloat(st.strataHardness[p00], inv) + (sampleFloat(st.strataHardness[p10], inv) - sampleFloat(st.strataHardness[p00], inv)) * ux;
        double h1 = sampleFloat(st.strataHardness[p01], inv) + (sampleFloat(st.strataHardness[p11], inv) - sampleFloat(st.strataHardness[p01], inv)) * ux;
        return h0 + (h1 - h0) * uz;
    }

    /** 露岩岩性层带索引（0=硬帽岩/厚砂岩/灰岩，1=中硬层，2=软泥页岩，3=薄硬夹层），由双线性连续硬度与薄层权重直接导出，跨盆界零硬断层。 */
    public static int strataBand(double x, double z, int y) {
        State st = state();
        GMemo m = memo(st);
        double yw = y + strataWarp(x, z) + STRATA_OFFSET;
        basinWarpInto(st, m, x, z, m.bw2);
        double fx = (x + m.bw2[0]) / BASIN_GRID, fz = (z + m.bw2[1]) / BASIN_GRID;
        int bi = (int) Math.floor(fx), bj = (int) Math.floor(fz);
        double ux = Relief.sstep(0.0, 1.0, fx - bi), uz = Relief.sstep(0.0, 1.0, fz - bj);
        int p00 = basinProfile(st.seed, bi, bj);
        int p10 = basinProfile(st.seed, bi + 1, bj);
        int p01 = basinProfile(st.seed, bi, bj + 1);
        int p11 = basinProfile(st.seed, bi + 1, bj + 1);
        double b0 = sampleFloat(st.strataBenchDelta[p00], yw) + (sampleFloat(st.strataBenchDelta[p10], yw) - sampleFloat(st.strataBenchDelta[p00], yw)) * ux;
        double b1 = sampleFloat(st.strataBenchDelta[p01], yw) + (sampleFloat(st.strataBenchDelta[p11], yw) - sampleFloat(st.strataBenchDelta[p01], yw)) * ux;
        double inv = yw - 0.60 * (b0 + (b1 - b0) * uz);
        double h0 = sampleFloat(st.strataHardness[p00], inv) + (sampleFloat(st.strataHardness[p10], inv) - sampleFloat(st.strataHardness[p00], inv)) * ux;
        double h1 = sampleFloat(st.strataHardness[p01], inv) + (sampleFloat(st.strataHardness[p11], inv) - sampleFloat(st.strataHardness[p01], inv)) * ux;
        double hard = h0 + (h1 - h0) * uz;
        double t0 = sampleFloat(st.strataThin[p00], inv) + (sampleFloat(st.strataThin[p10], inv) - sampleFloat(st.strataThin[p00], inv)) * ux;
        double t1 = sampleFloat(st.strataThin[p01], inv) + (sampleFloat(st.strataThin[p11], inv) - sampleFloat(st.strataThin[p01], inv)) * ux;
        double thin = t0 + (t1 - t0) * uz;
        return strataBandFrom(hard, thin);
    }

    /** 构造-地壳耦合动态深板岩顶面高度 Y（克拉通/缝合带较高、厚沉积与薄洋壳显著压深）。 */
    public static double deepslateTopY(double x, double z) {
        return deepslateTopYFrom(at(x, z), Relief.geology(x, z), strataWarp(x, z));
    }

    /** 按已采样地质/地壳量计算动态深板岩顶面 Y（区块柱预处理共用）。 */
    public static double deepslateTopYFrom(double[] g, double[] rg, double warp) {
        double y = 2.0
            + 26.0 * rg[1] * g[BASEMENT]
            + 16.0 * g[SUTURE]
            + 10.0 * Relief.sstep(60.0, 180.0, rg[0])
            - 24.0 * Math.max(g[SED], 0.85 * g[CARBONATE])
            - 18.0 * (1.0 - Relief.sstep(0.25, 0.55, rg[8]))
            + Math.max(-6.0, Math.min(6.0, warp * 0.25));
        return Math.max(-32.0, Math.min(34.0, y));
    }

    /** 返回地下岩性标准编码（对齐 {@code wegener.subrock.*} 本地化键）。 */
    public static String subsurfaceRockCode(int rockId) {
        return rockId >= 0 && rockId < ROCK_CODE_NAMES.length ? ROCK_CODE_NAMES[rockId] : "stone";
    }

    /**
     * 计算坐标处推覆出露的高级变质核连续权重 ∈ [0, 1]（方案 A 单一事实源，消除硬布尔竖缝，供地下三维围岩与高山绝壁共用）：
     * <ul>
     *   <li>古大陆碰撞缝合带（{@code g[SUTURE] ∈ [0.35, 0.70]} 平滑渐起）；或</li>
     *   <li>活动陆陆强碰撞高造山带结晶轴部（{@code mtn ∈ [105, 145]} 且非低平克拉通地盾 {@code crat < 0.45}）。</li>
     * </ul>
     * 火山山体与碳酸盐山脉一律归零。
     */
    public static double exhumedMetamorphicWeight(double[] g, double[] rg) {
        if (g[VOLC] >= 0.35 || g[CARBONATE] >= 0.35) return 0.0;
        double sutW = Relief.sstep(0.35, 0.70, g[SUTURE]);
        double orogCore = Relief.sstep(105.0, 145.0, rg[0])
            * (1.0 - Relief.sstep(0.35, 0.55, rg[1]))
            * Relief.sstep(0.30, 0.55, Math.max(g[BASEMENT], g[FOLDBELT]));
        return Math.max(sutW, orogCore);
    }

    /** 判定坐标是否处于真实推覆出露的高级变质核（便捷布尔入口）。 */
    public static boolean isExhumedMetamorphicCore(double[] g, double[] rg) {
        return exhumedMetamorphicWeight(g, rg) >= 0.35;
    }

    /** 计算指定三维坐标 (x, y, z) 的地下围岩编号（单点勘探/测试用便捷入口）。 */
    public static int subsurfaceRockId(long seed, int x, int y, int z, int surfaceY) {
        double[] g = at(x, z);
        double[] rg = Relief.geology(x, z);
        double warp = strataWarp(x, z);
        double deepTop = deepslateTopYFrom(g, rg, warp);
        double bedOff = warp - 0.60 * strataBenchDelta(x, z, y);
        ColStrata cs = columnStrata(x, z);
        double plutonN = Relief.fbmPublic(seed ^ 0x91070L, x, z, 176.0, 2, 0.5);
        double faciesN = Relief.fbmPublic(seed ^ 0x91071L, x, z, 96.0, 2, 0.5);
        double[] kimPipe = kimberlitePipeColumn(x, z, g, rg);
        return subsurfaceRockIdCol(seed, x, y, z, surfaceY, g, rg, deepTop, bedOff, cs, plutonN, faciesN, kimPipe);
    }

    /** 兼容 12 参重载（自动按需补查离散金伯利岩筒）。 */
    public static int subsurfaceRockIdCol(long seed, int x, int y, int z, int surfaceY,
                                          double[] g, double[] rg, double deepTop,
                                          double bedOff, ColStrata cs, double plutonN, double faciesN) {
        return subsurfaceRockIdCol(seed, x, y, z, surfaceY, g, rg, deepTop, bedOff, cs, plutonN, faciesN,
            kimberlitePipeColumn(x, z, g, rg));
    }

    /**
     * 高速区块列级连续地下围岩编号（零每格 Perlin、零 4×4×4 随机杂斑、零人工周期正弦波纹）：
     * <ul>
     *   <li>沉积/碳酸盐/褶皱带：严格遵循层序律，所有岩性（含灰色 {@code ROCK_STONE} 灰岩/粉砂岩/砂岩层）绑定到真实连续地层柱 {@code yStrat} 顺层展布，绝不斜切平直地层；</li>
     *   <li>火山/洋壳：非周期多尺度熔岩流席与火山灰凝灰岩叠置；</li>
     *   <li>结晶克拉通与深部变质基底：对照真实前寒武纪基底（大不整合面下陡立片岩/片麻岩 + 块状侵入岩基），采用高倾角非周期变质片理与宽尺度花岗岩/闪长岩/安山岩岩基侵入体；厚克拉通内离散竖直金伯利岩筒以暗色超基性角砾围岩穿切基底；</li>
     *   <li>按 SPEC 有界玩法妥协 #9 在连续灰色顺层围岩/片麻岩隔挡中保持 ≥28% 标准圆石供给 {@code ROCK_STONE}。</li>
     * </ul>
     */
    public static int subsurfaceRockIdCol(long seed, int x, int y, int z, int surfaceY,
                                          double[] g, double[] rg, double deepTop,
                                          double bedOff, ColStrata cs, double plutonN, double faciesN,
                                          double[] kimPipe) {
        // 0. 离散竖直金伯利岩筒（Wave 4C）：厚冷古克拉通基底中的胡萝卜状暗色超基性角砾竖筒（圆穹顶帽，零水平刀切），便于地下挖矿“顺岩找钻”
        if (kimPipe != null && y <= surfaceY - 5) {
            double pipeDomeTop = Math.min(surfaceY - 5, 28.0 + 6.0 * faciesN) - 16.0 * kimPipe[0] * kimPipe[0];
            if (y <= pipeDomeTop) {
                double qY = kimberliteQAtY(kimPipe[0], y);
                if (qY < 1.0) {
                    double breccia = 0.5 + 0.34 * Math.sin(y * 0.24 + (x * 0.57 - z * 0.82) * 0.17 + 1.8 * faciesN)
                        + 0.16 * Math.cos(y * 0.41 + (x * 0.78 + z * 0.62) * 0.19 - 1.3 * plutonN);
                    if (qY >= 0.82) {
                        return breccia < 0.58 ? ROCK_TUFF : ROCK_ANDESITE;
                    }
                    if (y < -20) {
                        return breccia < 0.40 ? ROCK_DEEPSLATE : (breccia < 0.72 ? ROCK_BASALT : (breccia < 0.90 ? ROCK_TUFF : ROCK_BLACKSTONE));
                    }
                    return breccia < 0.48 ? ROCK_TUFF : (breccia < 0.80 ? ROCK_BASALT : ROCK_DEEPSLATE);
                }
            }
        }
        double deepUndul = 4.0 * faciesN + 2.5 * plutonN;
        double yStrat = y + bedOff;

        // 识别结晶克拉通/碰撞变质基底（允许穹隆侵入岩基根部向下平滑延入深变质带，消除水平断头台一刀切）
        double volc = g[VOLC], carb = g[CARBONATE], sed = g[SED], fold = g[FOLDBELT], crust = rg[8];
        boolean isCrystalline = volc < 0.35
            && !(crust < 0.45 && carb < 0.45)
            && carb < 0.35 && sed < 0.35 && fold < 0.30;

        // 1. 深变质/深板岩基底（沉积/碳酸盐/褶皱带下方为大不整合面；结晶基底区岩基根部自然下插渐暗融入深板岩）
        double effectiveDeepTop = deepTop + deepUndul;
        if (isCrystalline) {
            double rootPluton = plutonN + 0.18 * faciesN - 0.0040 * (y - 40.0);
            if (rootPluton > 0.16 && y >= deepTop - 24.0) {
                effectiveDeepTop -= 24.0 * Relief.sstep(0.16, 0.38, rootPluton);
            }
        }
        if (y < effectiveDeepTop) {
            // 与上覆基底共用同一斜倾 folPhase（零倒挂齿状伪影），随埋深 y < -8..-34 渐进暗化为致密深板岩主体
            double deepDarken = Relief.sstep(-8.0, -34.0, y) * 0.32;
            double maxMeta = 1.000001 + 0.08 * plutonN - deepDarken;
            if (crust < 0.48 || volc >= 0.40) {
                if (maxMeta < 0.74) return ROCK_DEEPSLATE;
                double folPhase = (x * 0.62 + z * 0.78) * 0.048 + y * 0.056 + 1.8 * faciesN
                    + 0.55 * Math.sin(y * 0.022 + 1.4 * plutonN);
                double folSignal = 0.5 + 0.36 * Math.sin(folPhase) + 0.14 * Math.cos(folPhase * 0.618 + 1.5 * plutonN);
                double metaField = folSignal + 0.08 * plutonN - deepDarken;
                return metaField < 0.74 ? ROCK_DEEPSLATE : (metaField < 0.88 ? ROCK_BLACKSTONE : ROCK_TUFF);
            }
            if (g[BASEMENT] >= 0.35 || fold >= 0.30 || g[SUTURE] >= 0.30) {
                if (maxMeta < 0.84) return ROCK_DEEPSLATE;
                double folPhase = (x * 0.62 + z * 0.78) * 0.048 + y * 0.056 + 1.8 * faciesN
                    + 0.55 * Math.sin(y * 0.022 + 1.4 * plutonN);
                double folSignal = 0.5 + 0.36 * Math.sin(folPhase) + 0.14 * Math.cos(folPhase * 0.618 + 1.5 * plutonN);
                double metaField = folSignal + 0.08 * plutonN - deepDarken;
                return metaField < 0.84 ? ROCK_DEEPSLATE : (metaField < 0.93 ? ROCK_TUFF : ROCK_ANDESITE);
            }
            if (maxMeta < 0.86) return ROCK_DEEPSLATE;
            double folPhase = (x * 0.62 + z * 0.78) * 0.048 + y * 0.056 + 1.8 * faciesN
                + 0.55 * Math.sin(y * 0.022 + 1.4 * plutonN);
            double folSignal = 0.5 + 0.36 * Math.sin(folPhase) + 0.14 * Math.cos(folPhase * 0.618 + 1.5 * plutonN);
            double metaField = folSignal + 0.08 * plutonN - deepDarken;
            return metaField < 0.86 ? ROCK_DEEPSLATE : ROCK_TUFF;
        }

        // 2. 火山岩省（非周期多尺度熔岩流席 + 凝灰岩夹层 + 致密灰色中性熔岩席）
        if (volc >= 0.35) {
            double flowWave = 0.5 + 0.32 * Math.sin(yStrat * 0.26 + 1.0 * faciesN)
                + 0.18 * Math.cos(yStrat * 0.13 + 1.1 * plutonN);
            if (flowWave < 0.42) return ROCK_STONE;
            double flowKind = 0.5 + 0.32 * Math.sin(yStrat * 0.13 + 1.3 * plutonN)
                + 0.18 * Math.cos(yStrat * 0.29 - 1.2 * faciesN);
            if (flowKind < 0.30) return faciesN < 0.15 ? ROCK_BASALT : ROCK_SMOOTH_BASALT;
            if (flowKind < 0.64) return ROCK_ANDESITE;
            if (flowKind < 0.86) return ROCK_TUFF;
            return ROCK_SMOOTH_BASALT;
        }

        // 3. 大洋壳基岩（薄洋壳顶部枕状玄武岩席 + 下部斜倾席状岩墙/致密玄武岩与灰色变基性岩层，适配 8–14 格薄洋壳柱稳定供给圆石）
        if (crust < 0.45 && carb < 0.45) {
            double oceanWave = 0.5
                + 0.36 * Math.sin(yStrat * 0.44 + (x * 0.65 - z * 0.76) * 0.055 + 1.2 * faciesN)
                + 0.14 * Math.cos(yStrat * 0.21 + 0.9 * plutonN);
            if (oceanWave < 0.44) return ROCK_STONE;
            double dike = 0.5 + 0.35 * Math.sin((x * 0.72 - z * 0.69) * 0.045 + y * 0.015 + 1.8 * faciesN)
                + 0.18 * plutonN;
            if (surfaceY - y <= 14) {
                return dike < 0.58 ? ROCK_BASALT : (dike < 0.84 ? ROCK_SMOOTH_BASALT : ROCK_TUFF);
            }
            return dike < 0.52 ? ROCK_BASALT : (dike < 0.80 ? ROCK_ANDESITE : ROCK_TUFF);
        }

        // 7. 结晶克拉通基底 / 古碰撞缝合带 / 强碰撞高造山结晶轴部（提前分流，完全跳过沉积地层表 12 次浮点采样与 state() 读取）
        if (isCrystalline) {
            double domeBase = plutonN + 0.18 * faciesN - 0.0040 * (y - 40.0);
            if (domeBase > 0.300001) {
                // 7a 快速通道：domeAxis 必 > 0.22，免算 folPhase 与 sin(folPhase * 0.35)
                double granodioritePulse = 0.5
                    + 0.36 * Math.sin(y * 0.085 + (x * 0.58 - z * 0.42) * 0.044 + 1.6 * faciesN)
                    + 0.14 * Math.cos(y * 0.052 + (x * 0.35 + z * 0.65) * 0.026 - 1.3 * plutonN);
                if (granodioritePulse < 0.42) return ROCK_STONE;
                double lobeContact = faciesN + 0.20 * Math.sin(y * 0.026 + 1.7 * plutonN) + 0.0028 * (y - 48.0);
                if (lobeContact >= -0.14) return ROCK_GRANITE;
                if (domeBase > 0.420001) return ROCK_DIORITE;
                double folPhase = (x * 0.62 + z * 0.78) * 0.048 + y * 0.056 + 1.8 * faciesN
                    + 0.55 * Math.sin(y * 0.022 + 1.4 * plutonN);
                return (domeBase + 0.08 * Math.sin(folPhase * 0.35)) > 0.34 ? ROCK_DIORITE : ROCK_ANDESITE;
            }
            double folPhase = (x * 0.62 + z * 0.78) * 0.048 + y * 0.056 + 1.8 * faciesN
                + 0.55 * Math.sin(y * 0.022 + 1.4 * plutonN);
            // 7a. 宽尺度复合岩基穹隆（~176m 波长；肉红花岗岩基与淡色闪长岩体按随深度弯曲的侵入界面自然分体，零竖直铅垂线、零恶魔角缺口、零 1 格白描边）
            if (domeBase > 0.139999) {
                double domeAxis = domeBase + 0.08 * Math.sin(folPhase * 0.35);
                if (domeAxis > 0.22) {
                    // 复合岩基内部的斜倾花岗闪长岩（ROCK_STONE）嵌套侵入脉冲（~34 格粗席，保任意 32x32 柱 ≥28% 圆石供给且无水平细纹）
                    double granodioritePulse = 0.5
                        + 0.36 * Math.sin(y * 0.085 + (x * 0.58 - z * 0.42) * 0.044 + 1.6 * faciesN)
                        + 0.14 * Math.cos(y * 0.052 + (x * 0.35 + z * 0.65) * 0.026 - 1.3 * plutonN);
                    if (granodioritePulse < 0.42) return ROCK_STONE;
                    double lobeContact = faciesN + 0.20 * Math.sin(y * 0.026 + 1.7 * plutonN) + 0.0028 * (y - 48.0);
                    if (lobeContact >= -0.14) return ROCK_GRANITE;
                    return domeAxis > 0.34 ? ROCK_DIORITE : ROCK_ANDESITE;
                }
            }
            // 7b. 斜倾变质围岩（约 40°–45° 推覆片理：缝合带与强碰撞核沿同一片理平滑渐起宽带深板岩片岩，冷克拉通绝不出露深板岩）
            double folSignal = 0.5 + 0.36 * Math.sin(folPhase) + 0.14 * Math.cos(folPhase * 0.618 + 1.5 * plutonN);
            double exhumedW = exhumedMetamorphicWeight(g, rg);
            if (exhumedW > 0.08) {
                double slateThr = 0.94 - 0.40 * exhumedW;
                if (folSignal >= slateThr) {
                    return folSignal >= slateThr + 0.22 ? ROCK_TUFF : ROCK_DEEPSLATE;
                }
            }
            if (folSignal < 0.50) return ROCK_STONE;
            if (folSignal < 0.80) return ROCK_ANDESITE;
            double gneissContact = faciesN + 0.18 * Math.sin(y * 0.028 + 1.4 * plutonN);
            return gneissContact < 0.0 ? ROCK_DIORITE : ROCK_TUFF;
        }

        // 采样双线性连续地层硬度、薄层权重（仅 hard >= 0.68 按需采样）与顺层岩相（直接复用 ColStrata 预绑定剖面数组，免 state() 读取）
        double inv = yStrat + STRATA_OFFSET;
        int si0, si1;
        double sf;
        if (inv <= 0.0) {
            si0 = 0; si1 = 0; sf = 0.0;
        } else if (inv >= STRATA_LEN - 1) {
            si0 = STRATA_LEN - 1; si1 = STRATA_LEN - 1; sf = 0.0;
        } else {
            si0 = (int) inv; si1 = si0 + 1; sf = inv - si0;
        }
        double ux = cs.ux, uz = cs.uz;
        double hv00 = cs.h00[si0] + (cs.h00[si1] - cs.h00[si0]) * sf;
        double hv10 = cs.h10[si0] + (cs.h10[si1] - cs.h10[si0]) * sf;
        double hv01 = cs.h01[si0] + (cs.h01[si1] - cs.h01[si0]) * sf;
        double hv11 = cs.h11[si0] + (cs.h11[si1] - cs.h11[si0]) * sf;
        double h0 = hv00 + (hv10 - hv00) * ux;
        double h1 = hv01 + (hv11 - hv01) * ux;
        double hard = h0 + (h1 - h0) * uz;
        int band;
        if (hard < 0.44) {
            band = 2;
        } else if (hard < 0.68) {
            band = 1;
        } else {
            double tv00 = cs.t00[si0] + (cs.t00[si1] - cs.t00[si0]) * sf;
            double tv10 = cs.t10[si0] + (cs.t10[si1] - cs.t10[si0]) * sf;
            double tv01 = cs.t01[si0] + (cs.t01[si1] - cs.t01[si0]) * sf;
            double tv11 = cs.t11[si0] + (cs.t11[si1] - cs.t11[si0]) * sf;
            double t0 = tv00 + (tv10 - tv00) * ux;
            double t1 = tv01 + (tv11 - tv01) * ux;
            band = (t0 + (t1 - t0) * uz) >= 0.42 ? 3 : 0;
        }
        double fv00 = cs.f00[si0] + (cs.f00[si1] - cs.f00[si0]) * sf;
        double fv10 = cs.f10[si0] + (cs.f10[si1] - cs.f10[si0]) * sf;
        double fv01 = cs.f01[si0] + (cs.f01[si1] - cs.f01[si0]) * sf;
        double fv11 = cs.f11[si0] + (cs.f11[si1] - cs.f11[si0]) * sf;
        double f0 = fv00 + (fv10 - fv00) * ux;
        double f1 = fv01 + (fv11 - fv01) * ux;
        double bedFacies = f0 + (f1 - f0) * uz;
        // 仅允许极缓的侧向岩相尖灭（±0.08），绝不使灰色围岩层斜切上下相邻水平地层
        double bedLit = bedFacies + 0.08 * faciesN;

        // 4. 碳酸盐台地（纯海相灰岩/白云岩层序：STONE / CALCITE / ANDESITE / DIORITE，彻底移除火山凝灰岩）
        boolean clasticSed = sed >= 0.35 && (g[ARID] >= 0.55 || carb < 0.35);
        if (!clasticSed && carb >= 0.35) {
            return switch (band) {
                case 0 -> bedLit < 0.48 ? ROCK_STONE : ROCK_CALCITE;
                case 1 -> bedLit < 0.50 ? ROCK_STONE : (bedFacies < 0.78 ? ROCK_ANDESITE : ROCK_CALCITE);
                case 2 -> bedLit < 0.46 ? ROCK_STONE : (bedFacies < 0.68 ? ROCK_ANDESITE : ROCK_DIORITE);
                default -> bedLit < 0.45 ? ROCK_STONE : ROCK_CALCITE;
            };
        }

        // 5. 碎屑沉积盆地（纯原版真岩石层序：厚砂岩/红砂岩、灰色粉砂岩、暗灰绿色页岩/凝灰质泥岩，彻底移除深部陶瓦与压实泥）
        if (sed >= 0.35) {
            boolean arid = g[ARID] >= 0.55;
            return switch (band) {
                case 0 -> bedLit < 0.46 ? ROCK_STONE : (arid ? ROCK_RED_SANDSTONE : ROCK_SANDSTONE);
                case 1 -> bedLit < 0.52 ? ROCK_STONE : (bedFacies < 0.80 ? ROCK_SANDSTONE : ROCK_TUFF);
                case 2 -> bedLit < 0.46 ? ROCK_STONE
                    : (arid ? (bedFacies < 0.72 ? ROCK_RED_SANDSTONE : ROCK_TUFF) : ROCK_TUFF);
                default -> bedLit < 0.46 ? ROCK_STONE : (arid ? ROCK_RED_SANDSTONE : ROCK_SANDSTONE);
            };
        }

        // 6. 褶皱造山带（真实倾伏背斜/向斜顺层变质沉积层理；仅当叠加强碰撞变质核时平滑渐起成带深板岩，无硬竖缝）
        double exhumedW = exhumedMetamorphicWeight(g, rg);
        double deepThr2 = 1.02 - 0.56 * exhumedW;
        double deepThr1 = 1.08 - 0.36 * exhumedW;
        return switch (band) {
            case 0 -> bedLit < 0.56 ? ROCK_STONE : ROCK_ANDESITE;
            case 1 -> bedLit < 0.52 ? ROCK_STONE
                : (exhumedW > 0.50 && bedLit >= deepThr1 ? ROCK_DEEPSLATE : ROCK_ANDESITE);
            case 2 -> bedLit < 0.48 ? ROCK_STONE
                : (exhumedW > 0.10 && bedLit >= deepThr2 ? ROCK_DEEPSLATE : ROCK_TUFF);
            default -> bedLit < 0.50 ? ROCK_STONE : ROCK_DIORITE;
        };
    }

    private static double clamp01(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
}
