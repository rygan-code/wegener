package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;

/**
 * W4 侵蚀骨架（决策0062）：纯函数分层——在 W3 河槽面（height₃）之上施加山麓碎屑坡。
 *
 * <p>talus（热力侵蚀近似）：局部坡度超过岩屑休止角（TALUS_SLOPE=tan33°≈0.649）处，
 * 松散物质下行垫高低侧。实现为坡度钳制：对 64 格基线采样，若落差超限则把本列垫到
 * 「较高邻 − 基线×休止角」。两轮（±x、±z）取最大垫高，保证各向坡度合规。
 * 丘陵谱带（90-150）由碎屑裙自然填充。</p>
 *
 * <p>纯函数 (种子,x,z)→最终落块高程；气候/水网在未侵蚀面算（D6）。
 * P6：与 MacroTerrain 同种子生命周期。</p>
 */
public final class MacroErosion {

    /** 岩屑休止角（碎屑坡最大坡度）。 */
    static final double TALUS_SLOPE = Math.tan(Math.toRadians(33.0));
    /** 坡度基线（格）——大于此尺度的坡不受 talus 钳制（构造陡崖保留）。 */
    static final int BASE = 96;   // 0062b：64→96——基线加大（短基线只碰噪声毛刺，不触丘陵带）
    static final double TALUS_MAX_LIFT = 35.0;   // 0062b：碎屑裙垫高上限（无上限曾堆 340 格墙）

    private MacroErosion() {}

    public static void bindSeed(long seed) {
        COLS.clear();
    }

    // 列级缓存：密度函数对同一列的 16+ 个 y 采样重复调（x,z 相同）——单条缓存消 94%
    private static final java.util.concurrent.ConcurrentHashMap<Long, double[]> COLS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int COL_CACHE_MAX = 200_000;

    /** 最终地形高程（密度函数用）：河槽面 + 碎屑坡（两轮迭代递归垫高，列级缓存）。 */
    public static double finalHeight(double x, double z) {
        long k = ((long)(z * 4) << 32) ^ ((long)(x * 4) & 0xFFFFFFFFL);   // 4 格量化（同列内微抖动同缓存）
        double[] cached = COLS.get(k);
        if (cached != null) return cached[0];
        double result = compute(x, z);
        if (COLS.size() > COL_CACHE_MAX) COLS.clear();
        COLS.put(k, new double[]{result});
        return result;
    }

    static double compute(double x, double z) {
        double h = MacroHydro.finalHeight(x, z);
        // 0062b：河谷壁不受 talus 钳制（±300 检测——±200 曾漏检窄河谷壁，碎屑坡曾堆 340 格墙）
        if (!Double.isNaN(MacroHydro.waterLevel(x + 300, z)) || !Double.isNaN(MacroHydro.waterLevel(x - 300, z))
            || !Double.isNaN(MacroHydro.waterLevel(x, z + 300)) || !Double.isNaN(MacroHydro.waterLevel(x, z - 300))) {
            return h;
        }
        double[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int round = 0; round < 2; round++) {   // 0062b：两轮迭代——第二轮邻侧取侵蚀面（真正递归）
            double lift = 0;
            for (double[] d : dirs) {
                double hn = round == 0
                    ? MacroHydro.finalHeight(x + d[0] * BASE, z + d[1] * BASE)
                    : neighborEroded(x + d[0] * BASE, z + d[1] * BASE);
                double maxDrop = hn - BASE * TALUS_SLOPE;
                if (h < maxDrop && hn > h) {
                    lift = Math.max(lift, Math.min(Math.min(maxDrop - h, hn - h), TALUS_MAX_LIFT));
                }
            }
            h += lift;
        }
        return h;
    }

    /** 邻列侵蚀面（一轮 talus，不递归——成本/效果折中）。 */
    static double neighborEroded(double x, double z) {
        double h = MacroHydro.finalHeight(x, z);
        double[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        double lift = 0;
        for (double[] d : dirs) {
            double hn = MacroHydro.finalHeight(x + d[0] * BASE, z + d[1] * BASE);
            double maxDrop = hn - BASE * TALUS_SLOPE;
            if (h < maxDrop && hn > h) lift = Math.max(lift, Math.min(maxDrop - h, hn - h));
        }
        return h + lift;
    }
}
