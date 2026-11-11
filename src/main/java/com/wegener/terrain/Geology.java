package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0116 共享地质量（梳理计划第 2 步，见 docs/design/geology/COMPONENT_INVENTORY.md 第二节）：
 * 起伏层/装饰层的分量以后都从这里读"哪里该有"，替换各自的独立噪声省份图。本步只算出来、出图核对，生产路径不调用。
 *
 * <p>五个量（64 格节点、双线性插值，同 Relief.geo 网格）：</p>
 * <ul>
 *   <li><b>U 抬升量</b>（格，≥0）：宏观构造增量的正部分 = 山体 + 高原 + 穹隆 + 克拉通高原（褶皱是正负波，不计）；{@code u01 = 1 − e^(−U/80)}。</li>
 *   <li><b>L 岩性</b>：四类权重（和为 1）——沉积盆地软岩、褶皱带变形沉积岩、火山岩、结晶基底；{@code soft} = 软度加权（1 / 0.6 / 0.4 / 0.15）。</li>
 *   <li><b>A 干旱度</b>（0..1）：年降水 0.55 → 0.10 的平滑反比（Relief 现用的"干旱"阈值 0.10–0.28 落在其高端）。</li>
 *   <li><b>K 可蚀性</b>（0..1）：岩性 × 气候 = (0.25 + 0.75·soft) × (0.4 + 0.6·(1 − A))，寒带冻融 +0.15（年均 −10…+5 °C 钟形）。</li>
 *   <li><b>B 侵蚀基准面高差</b>（格，≥0）：宏观高程 − 海平面 63（最终基准面；局地河面基准留给用到它的分量自己取）。</li>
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
        double mtn = g[0], crat = g[1], sed = g[2], plateau = g[4], fold = g[10], dome = g[12], hot = g[9];
        double h = MacroTerrain.height(x, z);
        double up = Math.max(0, mtn) + Math.max(0, plateau) + Math.max(0, dome) + 28 * crat;
        // 岩性：沉积盆地 → 褶皱带（变形沉积盖层）→ 火山 → 余下为结晶基底
        double wSed = clamp01(sed);
        double wFold = (1 - wSed) * Relief.sstep(0.01, 0.5, Math.abs(fold));   // 褶皱增量是有正负的波（宏观幅 &lt;10 格），取包络
        double wVolc = (1 - wSed - wFold) * clamp01(hot);
        double wBase = Math.max(0, 1 - wSed - wFold - wVolc);
        double soft = wSed + 0.6 * wFold + 0.4 * wVolc + 0.15 * wBase;
        double p = MacroClimate.precipitation(x, z), t = MacroClimate.temperature(x, z);
        double arid = Relief.sstep(0.55, 0.10, p);
        double frost = Math.exp(-((t + 2.5) / 7.5) * ((t + 2.5) / 7.5));
        double k = Math.min(1, (0.25 + 0.75 * soft) * (0.4 + 0.6 * (1 - arid)) + 0.15 * frost);
        return new double[] {up, 1 - Math.exp(-up / 80), wSed, wFold, wVolc, wBase, soft, arid, k, Math.max(0, h - 63)};
    }

    private static double clamp01(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
}
