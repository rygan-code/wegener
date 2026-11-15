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
 *   <li><b>L 岩性</b>：四类权重（和为 1）——沉积盆地软岩、褶皱带变形沉积岩、火山岩、结晶基底；{@code soft} = 软度加权（1 / 0.6 / 0.4 / 0.15）。</li>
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

    public static final int U = 0, U01 = 1, SED = 2, FOLDBELT = 3, VOLC = 4, BASEMENT = 5, SOFT = 6, ARID = 7, K = 8, B = 9;
    static final int N = 10;
    static final double GRID = 64;

    /** 本点的共享地质量（下标见常量）。 */
    public static double[] at(double x, double z) {
        double fx = x / GRID, fz = z / GRID;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        double[] r = new double[N];
        for (int k = 0; k < N; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r[k] = h0 + (h1 - h0) * tz;
        }
        return r;
    }

    private static final ConcurrentHashMap<Long, double[]> NODES = new ConcurrentHashMap<>();
    private static volatile long nodeSeed = Long.MIN_VALUE;

    static double[] node(int i, int j) {
        long s = MacroClimate.seed();
        if (nodeSeed != s) { NODES.clear(); nodeSeed = s; }
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        double[] v = NODES.get(key);
        if (v != null) return v;
        v = compute(i * GRID, j * GRID);
        if (NODES.size() > 400_000) NODES.clear();
        NODES.put(key, v);
        return v;
    }

    static double[] compute(double x, double z) {
        double[] g = MacroTerrain.geology(x, z);
        double[] r = fromGeology(g, MacroClimate.precipitation(x, z), MacroClimate.temperature(x, z));
        r[B] = incisionPotential(x, z, MacroTerrain.height(x, z));
        return r;
    }

    /**
     * 0125 U、L、A、K 由 {@link MacroTerrain#geology} 的输出 + 降水/气温直接算（不再求宏观地形）——Relief 的 64 格节点已有这些量，
     * 谷—岭幅度改由 U × K 驱动时共用同一公式、不多一次宏观求值。返回长度 N 的数组，B 位留 0（要水系，由 {@link #compute} 填）。
     */
    public static double[] fromGeology(double[] g, double p, double t) {
        double mtn = g[0], crat = g[1], sed = g[2], plateau = g[4], fold = g[10], dome = g[12], hot = g[9];
        double up = Math.max(0, mtn) + Math.max(0, plateau) + Math.max(0, dome) + 28 * crat;
        // 岩性：沉积盆地 → 褶皱带（变形沉积盖层）→ 火山 → 余下为结晶基底
        double wSed = clamp01(sed);
        double wFold = (1 - wSed) * Relief.sstep(0.01, 0.5, Math.abs(fold));   // 褶皱增量是有正负的波（宏观幅 &lt;10 格），取包络
        double wVolc = (1 - wSed - wFold) * clamp01(hot);
        double wBase = Math.max(0, 1 - wSed - wFold - wVolc);
        double soft = wSed + 0.6 * wFold + 0.4 * wVolc + 0.15 * wBase;
        double arid = Relief.sstep(0.55, 0.10, p);
        double frost = Math.exp(-((t + 2.5) / 7.5) * ((t + 2.5) / 7.5));
        double k = Math.min(1, (0.25 + 0.75 * soft) * (0.4 + 0.6 * (1 - arid)) + 0.15 * frost);
        return new double[] {up, 1 - Math.exp(-up / 80), wSed, wFold, wVolc, wBase, soft, arid, k, 0};
    }

    static final int B_SEARCH = 6;            // 0125 基准面搜索半径（水文粗格，512 格/格 → ±3072 格）
    static final double B_MAJOR_Q = 16;       // 0125 主干河流量门槛（= 4×成河门槛 RIVER_Q）
    static final double B_L0 = 256;           // 0125 距离正则（半粗格：基准面就在本格时不除以 0）

    /**
     * 0125 B 下切势（无量纲，格/格）：本点高出局地侵蚀基准面的高度 ÷ 到该基准面的水平距离
     * = (h − z_b) / (d_b + 256)。基准面 = ±6 粗格内最近的、低于本点的海面（63）或主干河（粗格 Q ≥ 16，水面取粗格河面）；
     * 都没有时取海面、距离按搜索半径外算（下限估计）。
     * 原 B = 宏观高程 − 63 与 U 相关 0.9（高的地方就是抬升的地方，冗余）；下切势是河流向源侵蚀的势能梯度——
     * 同样高的高原，紧挨深切大河或海岸的边缘（大峡谷、大断崖前缘）大，离基准面远的台面中心小。
     */
    static double incisionPotential(double x, double z, double h) {
        if (h <= 63) return 0;
        int cx = (int) Math.floor(x / 512), cz = (int) Math.floor(z / 512);
        double best = Double.MAX_VALUE, zb = 63;
        for (int dz = -B_SEARCH; dz <= B_SEARCH; dz++) {
            for (int dx = -B_SEARCH; dx <= B_SEARCH; dx++) {
                double px = (cx + dx) * 512 + 256, pz = (cz + dz) * 512 + 256;
                double d = Math.hypot(px - x, pz - z);
                if (d >= best) continue;
                double[] c = com.wegener.hydro.MacroHydro.cellInfo(px, pz);
                double lv;
                if (c[0] == -1) lv = 63;                                  // 海
                else if (c[3] == 1 && c[1] >= B_MAJOR_Q) lv = c[2];       // 主干河
                else continue;
                if (Double.isNaN(lv) || lv >= h) continue;
                best = d;
                zb = lv;
            }
        }
        if (best == Double.MAX_VALUE) best = (B_SEARCH + 0.5) * 512;
        return (h - zb) / (best + B_L0);
    }

    private static double clamp01(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
}
