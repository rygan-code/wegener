package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroGroundwater;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;

/**
 * 纯 Java 树木生态过滤与林线矮化规则（零 {@code net.minecraft.*} 依赖，供运行期 Mixin/树生成器与离线单测共用）。
 *
 * <p>逻辑涵盖陡崖与活火山/盐滩拒刷、高山林缘稀疏与矮化、以及干旱区河岸/淡水湖缘/浅潜水面绿洲廊林存活放行。</p>
 */
public final class WegenerTreeEcology {
    private WegenerTreeEcology() {}

    private static final ThreadLocal<double[]> LK_SCRATCH = ThreadLocal.withInitial(() -> new double[3]);

    /** 计算 (x, z) 处终蚀地形局部坡度（格/格）。 */
    public static double localSlope(int x, int z) {
        double hx = MacroErosion.finalHeight(x + 1, z) - MacroErosion.finalHeight(x - 1, z);
        double hz = MacroErosion.finalHeight(x, z + 1) - MacroErosion.finalHeight(x, z - 1);
        return 0.5 * Math.hypot(hx, hz);
    }

    /** 判定点是否落在常流河（≤14 格）、有水小溪（≤10 格）、大泽湿缘（≤14 格）、淡水湖岸（≤24 格）或非盐滩浅潜水面绿洲（DTW ≤ 3.5 格）生态廊道内。 */
    public static boolean isRiparianCorridor(int x, int z) {
        double[] pr = MacroHydro.channelProfile(x, z);
        if (pr != null && pr[4] < 0.5 && pr[0] - pr[1] <= 14.0) return true;
        if (Drainage.creekSignedEdgeDistance(x, z) <= 10.0) return true;
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && gm[2] > 0.0 && gm[2] <= 14.0) return true;

        double hSurf = MacroErosion.finalHeight(x, z);
        if (hSurf < 62.5 && !MacroHydro.inlandSea(x, z)) return false;
        double[] sp = MacroErosion.saltPlayaInfoForBed(x, z, hSurf, false);
        if (sp != null && sp[0] > 0.25) return false;

        double[] lctx = MacroHydro.lakeShoreContext(x, z, hSurf);
        if (lctx != null && lctx.length >= 5) {
            if (lctx[3] <= 0.5 && lctx[4] <= 24.0 && hSurf <= lctx[0] + 10.0
                    && MacroHydro.nearestWetLakeInfo(x, z, 24.0, LK_SCRATCH.get())) {
                return true;
            }
            if (lctx[3] > 0.5 && hSurf <= lctx[1] + 2.0) {
                return false;
            }
        }
        return MacroGroundwater.depthToWaterTable(x, z, hSurf) <= 3.5;
    }

    /** 返回河岸/湖缘/大泽/浅潜水面绿洲廊林发育倍率 ∈ [0, 1]，盐滩与廊道外返回 0.0。 */
    public static double riparianTreeFactor(int x, int z) {
        double[] sp = MacroErosion.saltPlayaInfo(x, z);
        if (sp != null && sp[0] > 0.25) return 0.0;

        double[] pr = MacroHydro.channelProfile(x, z);
        double base = 0.0;
        if (pr != null && pr[4] < 0.5 && pr[0] - pr[1] <= 14.0) base = 1.0;
        else if (Drainage.creekSignedEdgeDistance(x, z) <= 10.0) base = 1.0;
        else if (pr != null && pr[4] >= 0.5 && pr[0] - pr[1] <= 12.0) base = 0.15;
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && gm[2] > 0.0 && gm[2] <= 14.0) {
            base = Math.max(base, 0.85 * Math.min(1.0, gm[0] * 1.4));
        }
        if (base < 1.0) {
            double hSurf = MacroErosion.finalHeight(x, z);
            if (hSurf >= 62.5 || MacroHydro.inlandSea(x, z)) {
                double[] lctx = MacroHydro.lakeShoreContext(x, z, hSurf);
                boolean salineShore = false;
                if (lctx != null && lctx.length >= 5) {
                    if (lctx[3] <= 0.5 && lctx[4] <= 24.0 && hSurf <= lctx[0] + 10.0) {
                        double[] lk = LK_SCRATCH.get();
                        if (MacroHydro.nearestWetLakeInfo(x, z, 24.0, lk)) {
                            double dist = Math.max(lctx[4], lk[0]);
                            double lakeF = 0.85 * (1.0 - GeoMath.sstep01((dist - 4.0) / 20.0));
                            base = Math.max(base, lakeF);
                        }
                    } else if (lctx[3] > 0.5 && hSurf <= lctx[1] + 2.0) {
                        salineShore = true;
                    }
                }
                if (!salineShore && base < 0.72) {
                    double dtw = MacroGroundwater.depthToWaterTable(x, z, hSurf);
                    if (dtw <= 3.5) {
                        double oasisF = 0.72 * (1.0 - GeoMath.sstep01((dtw - 0.5) / 3.0));
                        base = Math.max(base, oasisF);
                    }
                }
            }
        }
        return base;
    }

    /** 判定点是否处于大河/干河床（≤16 格）或小溪（≤12 格）的近岸边滩检查带内。 */
    public static boolean isNearWaterwayBank(int x, int z) {
        return MacroHydro.riverEdgeDistance(x, z) <= 16.0 || Drainage.creekSignedEdgeDistance(x, z) <= 12.0;
    }

    /**
     * 计算树木在 (x, y, z) 自然群系装饰阶段的成活保留概率 ∈ [0, 1]：
     * 避开活火山核部、熔岩流、干盐滩与 slope ≥ 1.15 陡崖，并在接近高山林线（margin < 3.5 °C）时连续稀疏化。
     */
    public static double survivalChance(long seed, int x, int y, int z) {
        if (MacroTerrain.inActiveVolcanoCore(x, z) || VolcanicLavaFlows.sample(seed, x, z) != null) return 0.0;
        double[] sp = MacroErosion.saltPlayaInfo(x, z);
        if (sp != null && sp[0] > 0.25) return 0.0;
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
        double slopeKeep = slope <= 0.78 ? 1.0 : (1.0 - GeoMath.sstep01((slope - 0.78) / 0.37));
        if (pLoc < 0.35 && isRiparianCorridor(x, z)) {
            return slopeKeep;
        }
        double margin = treelineMarginC(x, y, z, tLoc);
        double treeKeep = 1.0;
        if (y >= 70 && margin < 3.5) {
            treeKeep = 0.28 + 0.72 * GeoMath.sstep01(margin / 3.5);
        }
        return slopeKeep * treeKeep;
    }

    /** 返回接近高山林线（y ≥ 70 且余温 < 4 °C）的树高缩放比例 ∈ [0.58, 1.0]。 */
    public static float treelineStuntScale(int x, int y, int z) {
        if (y < 70) return 1.0f;
        double margin = treelineMarginC(x, y, z);
        if (margin >= 4.0) return 1.0f;
        double scale = 0.58 + 0.42 * GeoMath.sstep01(margin / 4.0);
        return (float) GeoMath.clamp(scale, 0.58, 1.0);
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
        double tl = -2.5 - 2.2 * (GeoMath.clamp01(cont) - 0.5);
        return tLoc - tl;
    }
}
