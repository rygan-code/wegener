package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;

/**
 * 纯 Java 树木生态过滤与林线矮化规则（零 {@code net.minecraft.*} 依赖，供运行期 Mixin/树生成器与离线单测共用）。
 *
 * <p>逻辑涵盖陡崖拒刷、高山林缘稀疏与矮化、及干旱区河岸廊林保温保湿存活放行。</p>
 */
public final class WegenerTreeEcology {
    private WegenerTreeEcology() {}

    /** 计算 (x, z) 处终蚀地形局部坡度（格/格）。 */
    public static double localSlope(int x, int z) {
        double hx = MacroErosion.finalHeight(x + 1, z) - MacroErosion.finalHeight(x - 1, z);
        double hz = MacroErosion.finalHeight(x, z + 1) - MacroErosion.finalHeight(x, z - 1);
        return 0.5 * Math.hypot(hx, hz);
    }

    /** 判定点是否落在常流河（≤14 格）、有水小溪（≤10 格）或大泽湿缘（≤14 格）生态廊道内（不含干枯河床）。 */
    public static boolean isRiparianCorridor(int x, int z) {
        double[] pr = MacroHydro.channelProfile(x, z);
        if (pr != null && pr[4] < 0.5 && pr[0] - pr[1] <= 14.0) return true;
        if (Drainage.creekSignedEdgeDistance(x, z) <= 10.0) return true;
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        return gm != null && gm[2] > 0.0 && gm[2] <= 14.0;
    }

    /** 返回河岸/大泽岸缘廊林发育倍率：常流河/湿小溪返回 1.0，大泽湿缘至 0.85，季节性干枯河床（≤12 格）降至 0.15，廊道外返回 0.0。 */
    public static double riparianTreeFactor(int x, int z) {
        double[] pr = MacroHydro.channelProfile(x, z);
        double base = 0.0;
        if (pr != null && pr[4] < 0.5 && pr[0] - pr[1] <= 14.0) base = 1.0;
        else if (Drainage.creekSignedEdgeDistance(x, z) <= 10.0) base = 1.0;
        else if (pr != null && pr[4] >= 0.5 && pr[0] - pr[1] <= 12.0) base = 0.15;
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && gm[2] > 0.0 && gm[2] <= 14.0) {
            base = Math.max(base, 0.85 * Math.min(1.0, gm[0] * 1.4));
        }
        return base;
    }

    /** 判定点是否处于大河/干河床（≤16 格）或小溪（≤12 格）的近岸边滩检查带内。 */
    public static boolean isNearWaterwayBank(int x, int z) {
        return MacroHydro.riverEdgeDistance(x, z) <= 16.0 || Drainage.creekSignedEdgeDistance(x, z) <= 12.0;
    }

    /**
     * 计算树木在 (x, y, z) 自然群系装饰阶段的成活保留概率 ∈ [0, 1]：
     * 避开熔岩流与 slope ≥ 1.15 陡崖，并在接近高山林线（margin < 3.5 °C）时连续稀疏化。
     */
    public static double survivalChance(long seed, int x, int y, int z) {
        if (VolcanicLavaFlows.sample(seed, x, z) != null) return 0.0;
        double slope = localSlope(x, z);
        if (slope >= 1.15) return 0.0;
        double[] lc = new double[5];
        MacroClimate.localClimateAt(x, z, y, lc);
        double tLoc = lc[0];
        double pLoc = lc[1];
        if (pLoc < 0.28 && tLoc >= 20.0
                && MacroErosion.greatMarshInfo(x, z) != null) {
            return 0.0;
        }
        double slopeKeep = slope <= 0.78 ? 1.0 : (1.0 - smooth01((slope - 0.78) / 0.37));
        if (pLoc < 0.35 && isRiparianCorridor(x, z)) {
            return slopeKeep;
        }
        double margin = treelineMarginC(x, y, z, tLoc);
        double treeKeep = 1.0;
        if (y >= 70 && margin < 3.5) {
            treeKeep = 0.28 + 0.72 * smooth01(margin / 3.5);
        }
        return slopeKeep * treeKeep;
    }

    /** 返回接近高山林线（y ≥ 70 且余温 < 4 °C）的树高缩放比例 ∈ [0.58, 1.0]。 */
    public static float treelineStuntScale(int x, int y, int z) {
        if (y < 70) return 1.0f;
        double margin = treelineMarginC(x, y, z);
        if (margin >= 4.0) return 1.0f;
        double scale = 0.58 + 0.42 * smooth01(margin / 4.0);
        return (float) Math.max(0.58, Math.min(1.0, scale));
    }

    /** 按比例缩减树高并守住树冠/分枝结构安全下限。 */
    public static int stuntHeight(int origHeight, float scale) {
        if (scale >= 0.99f) return origHeight;
        int minSafe = Math.min(origHeight, origHeight >= 12 ? 8 : 4);
        return Math.max(minSafe, Math.round(origHeight * scale));
    }

    private static double treelineMarginC(int x, int y, int z) {
        return treelineMarginC(x, y, z, MacroClimate.localTemperature(x, z, y));
    }

    private static double treelineMarginC(int x, int y, int z, double tLoc) {
        double cont = MacroClimate.continentality(x, z);
        double tl = -2.5 - 2.2 * (Math.max(0.0, Math.min(1.0, cont)) - 0.5);
        return tLoc - tl;
    }

    private static double smooth01(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }
}
