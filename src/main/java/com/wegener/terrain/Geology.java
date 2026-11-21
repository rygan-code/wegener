package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;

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

    private static final class State {
        final long epoch;
        final ConcurrentHashMap<Long, double[]> nodes = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> baseCells = new ConcurrentHashMap<>();
        State(long epoch) { this.epoch = epoch; }
    }
    private static volatile State STATE;

    /** 释放静态地质缓存，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
    }

    private static State state() {
        long e = com.wegener.util.SeedEpoch.world();
        State s = STATE;
        if (s == null || s.epoch != e) {
            synchronized (Geology.class) {
                s = STATE;
                if (s == null || s.epoch != e) {
                    s = new State(e);
                    STATE = s;
                }
            }
        }
        return s;
    }

    private static final class GMemo {
        long epoch = 0L;
        final long[] k = new long[64];
        final double[][] v = new double[64][];
    }
    private static final ThreadLocal<GMemo> MEMO = ThreadLocal.withInitial(GMemo::new);

    private static double[] fastNode(int i, int j) {
        State st = state();
        GMemo m = MEMO.get();
        if (m.epoch != st.epoch) {
            java.util.Arrays.fill(m.v, null);
            m.epoch = st.epoch;
        }
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (i * 31 + j) & 63;
        if (m.v[slot] != null && m.k[slot] == key) return m.v[slot];
        double[] v = node(st, i, j);
        m.k[slot] = key;
        m.v[slot] = v;
        return v;
    }

    /** 本点的共享地质量（下标见常量）。 */
    public static double[] at(double x, double z) {
        double fx = x / GRID, fz = z / GRID;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = fastNode(i, j), b = fastNode(i + 1, j), c = fastNode(i, j + 1), d = fastNode(i + 1, j + 1);
        double[] r = new double[N];
        for (int k = 0; k < N; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r[k] = h0 + (h1 - h0) * tz;
        }
        return r;
    }

    /** 零分配双通道插值 {K, B}（供 A3Dissection 64 格节点热路径复用）。 */
    public static void atKB(double x, double z, double[] out2) {
        double fx = x / GRID, fz = z / GRID;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = fastNode(i, j), b = fastNode(i + 1, j), c = fastNode(i, j + 1), d = fastNode(i + 1, j + 1);
        double k0 = a[K] + (b[K] - a[K]) * tx, k1 = c[K] + (d[K] - c[K]) * tx;
        out2[0] = k0 + (k1 - k0) * tz;
        double b0 = a[B] + (b[B] - a[B]) * tx, b1 = c[B] + (d[B] - c[B]) * tx;
        out2[1] = b0 + (b1 - b0) * tz;
    }

    static double[] node(int i, int j) {
        return node(state(), i, j);
    }

    private static double[] node(State st, int i, int j) {
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        double[] v = st.nodes.get(key);
        if (v != null) return v;
        double[] rn = Relief.geologyNodeBase(i, j);
        v = new double[N];
        System.arraycopy(rn, 16, v, 0, N);
        v[B] = incisionPotential(i * GRID, j * GRID, rn[28]);
        if (st.nodes.size() > 48_000) st.nodes.clear();
        st.nodes.put(key, v);
        return v;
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
        double up = Math.max(0, mtn) + Math.max(0, plateau) + Math.max(0, dome) + 28 * crat;
        // 岩性：火山（热点 + 岛弧喷发覆盖）→ 沉积盆地（含温暖陆棚/台地碳酸盐）→ 褶皱带 → 余下为结晶基底
        double wVolc = clamp01(Math.max(hot, arcVolc));
        double rem = 1 - wVolc;
        double warmCarb = clamp01(marineSed) * (0.25 + 0.75 * Relief.sstep(-2, 16, t));
        double sedCover = clamp01(Math.max(sed, warmCarb));
        double wSed = rem * sedCover;
        double wFold = rem * (1 - sedCover) * Relief.sstep(0.01, 0.5, Math.abs(fold));   // 褶皱增量是有正负的波（宏观幅 <10 格），取包络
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
        long key = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        double[] cached = st.baseCells.get(key);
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
        if (st.baseCells.size() > 48_000) st.baseCells.clear();
        st.baseCells.put(key, res);
        return res;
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

    /** 计算指定世界坐标 (x, z) 在成矿地质省 {@code province} 的潜力评分（矿石放置器与 /wegener info 共用）。 */
    public static double provinceScore(String province, double x, double z) {
        double[] g = at(x, z);
        double[] rg = Relief.geology(x, z);
        return switch (province) {
            case "volcanic" -> Math.max(g[VOLC], Relief.sstep(3.0, 14.0, rg[7]) * 0.65);
            case "sedimentary" -> g[SED];
            case "peat_shallow" -> (Relief.macroHeightApprox(x, z) >= 63.0 ? 1.0 : 0.0)
                * Math.max(g[SED] * 0.85,
                    Relief.sstep(0.34, 0.64, rg[6])
                    * (1.0 - Relief.sstep(25.0, 70.0, rg[0])));
            case "craton" -> Relief.sstep(0.56, 0.72, rg[8])
                * Math.max(rg[1], 0.72 * g[BASEMENT] * Relief.sstep(0.20, 0.60, rg[1]));
            case "kimberlite" -> rg[1] * g[BASEMENT] * Relief.sstep(0.75, 0.92, rg[8]);
            case "collision_suture" -> Math.max(g[SUTURE], g[FOLDBELT] * Relief.sstep(35.0, 95.0, rg[0]));
            case "orogenic_copper" -> Relief.sstep(0.56, 0.72, rg[8])
                * Math.max(g[FOLDBELT], Math.max(g[SUTURE] * 0.90, g[VOLC] * 0.50));
            case "carbonate" -> g[CARBONATE];
            case "carbonate_contact" -> g[CARBONATE]
                * Math.max(0.28, 0.35 + 0.65 * Math.max(g[VOLC], Math.max(g[FOLDBELT], g[SUTURE])));
            case "ridge_vms" -> {
                if (rg[8] >= 0.62 || rg[9] > 420.0) yield 0.0;
                double[] tg = com.wegener.terrain.macro.MacroTerrain.geology(x, z);
                int kind = (int) Math.round(tg[8]);
                double ridge = kind == 2 ? (1.0 - Relief.sstep(80.0, 380.0, tg[7])) : 0.0;
                double arc = tg[16] > 0.0 ? 0.85 : (tg[9] > 0.0 ? 0.70 : 0.0);
                yield Math.max(ridge, arc) * (1.0 - Relief.sstep(0.48, 0.62, rg[8]));
            }
            case "hydrothermal_active" -> Math.max(
                Math.max(g[VOLC], Math.max(Relief.sstep(2.0, 12.0, rg[7]), g[SUTURE] * 0.85)),
                provinceScore("ridge_vms", x, z));
            case "hydrothermal_deep" -> Math.max(g[VOLC],
                Math.max(Relief.sstep(2.0, 12.0, rg[7]), Math.max(g[SUTURE] * 0.8, 1.0 - Relief.sstep(0.52, 0.72, rg[8]))));
            case "continental_bg" -> rg[8] >= 0.56 ? 1.0 : 0.0;
            default -> 0.0;
        };
    }

    private static double clamp01(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
}
