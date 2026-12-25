package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WaterFill;

/**
 * 统一静水/近水排除与起伏护岸探针（单一事实源，纯 Java 零 Minecraft 类依赖，严格保持 P6 位一致）：
 * <ul>
 *   <li>{@link #surfaceWater} / {@link #surfaceWaterForBed}：合并 {@link Drainage} 8 分支水面优先级瀑布流，
 *       并按各水体物理高程包络安全早退（大泽 ≤118、山麓湖 [42,180]、盐盘 ≥63、冰斗 ≥120、山前泉 [55,184]）；</li>
 *   <li>{@link #applyPreLakeReliefMasks} / {@link #applyPondAndPiedmontReliefMasks}：统一 {@link WaterMask#relief}
 *       全部静水层起伏渐隐与零值短路；</li>
 *   <li>{@link #isDryLandClear} / {@link #hydroScour}：为 Wave 2/3 微地貌与钙华/硅华阶地等调用方提供统一干地避让与冲刷基准。</li>
 * </ul>
 */
public final class HydroExclusionProbe {
    private HydroExclusionProbe() {}

    private static final ThreadLocal<double[]> SCOUR_EQ_SCRATCH = ThreadLocal.withInitial(() -> new double[1]);

    /** 统一地表水面查询（河优先 → 大泽 → max(小湖/山麓湖, 小溪) → 牛轭湖 → 干盐湖 → 高山冰斗湖 → 山前泉眼）。 */
    public static double surfaceWater(double x, double z) {
        return surfaceWaterInternal(x, z, Double.NaN, false);
    }

    /** 按已知最终地面 {@code finalBed} 查询统一地表水面（灌水热路径，带严格等价物理高程早退）。 */
    public static double surfaceWaterForBed(double x, double z, double finalBed) {
        return surfaceWaterInternal(x, z, finalBed, true);
    }

    private static double surfaceWaterInternal(double x, double z, double finalBed, boolean hasBed) {
        double wl = hasBed
            ? MacroHydro.waterLevelForBed(x, z, finalBed)
            : MacroHydro.waterLevel(x, z);
        if (hasBed && !Double.isNaN(wl)) {
            wl = MacroErosion.alignRiverWithGreatMarsh(x, z, wl, finalBed);
        }
        if (Double.isNaN(wl) && (!hasBed || finalBed <= 118.0)) {
            wl = hasBed
                ? MacroErosion.greatMarshWater(x, z, finalBed)
                : MacroErosion.greatMarshWater(x, z);
        }
        if (Double.isNaN(wl)) {
            double pw = hasBed
                ? MacroErosion.pondWater(x, z, finalBed)
                : MacroErosion.pondWater(x, z);
            double cw = hasBed
                ? Creeks.waterForBed(x, z, finalBed)
                : Creeks.water(x, z);
            if (!Double.isNaN(pw) && !Double.isNaN(cw)) {
                wl = Math.max(pw, cw);
            } else if (!Double.isNaN(pw)) {
                wl = pw;
            } else {
                double glw = (!hasBed || (finalBed >= 42.0 && finalBed <= 180.0))
                    ? (hasBed ? MacroErosion.piedmontLakeWater(x, z, finalBed) : MacroErosion.piedmontLakeWater(x, z))
                    : Double.NaN;
                if (!Double.isNaN(glw) && !Double.isNaN(cw)) wl = Math.max(glw, cw);
                else if (!Double.isNaN(glw)) wl = glw;
                else wl = cw;
            }
        }
        if (Double.isNaN(wl)) {
            wl = hasBed ? MacroErosion.oxbowWater(x, z, finalBed) : MacroErosion.oxbowWater(x, z);
        }
        if (Double.isNaN(wl) && (!hasBed || finalBed >= 63.0)) {
            wl = hasBed ? MacroErosion.saltPlayaWater(x, z, finalBed) : MacroErosion.saltPlayaWater(x, z);
        }
        if (Double.isNaN(wl) && (!hasBed || finalBed >= 120.0)) {
            wl = hasBed ? MacroErosion.glacialTarnWater(x, z, finalBed) : MacroErosion.glacialTarnWater(x, z);
        }
        if (Double.isNaN(wl) && (!hasBed || (finalBed >= 55.0 && finalBed <= 184.0))) {
            wl = hasBed ? MacroErosion.piedmontSpringWater(x, z, finalBed) : MacroErosion.piedmontSpringWater(x, z);
        }
        return wl;
    }

    /** 统一大湖判定前的 5 层静水/微水体起伏渐隐掩膜（严格保序 + 高程包络早退 + 零值短路）。 */
    static double applyPreLakeReliefMasks(double x, double z, double h, double r) {
        if (r == 0.0) return 0.0;
        if (h <= 118.0) {
            r = GreatMarshes.applyReliefMask(x, z, h, r);
            if (r == 0.0) return 0.0;
        }
        r = Oxbows.applyReliefMask(x, z, h, r);
        if (r == 0.0) return 0.0;
        if (h >= 63.5) {
            r = SaltPlayas.applyReliefMask(x, z, h, r);
            if (r == 0.0) return 0.0;
        }
        if (h >= 120.0) {
            r = GlacialCirques.applyReliefMask(x, z, h, r);
            if (r == 0.0) return 0.0;
        }
        if (h > 63.5 && h < 184.0) {
            r = PiedmontSprings.applyReliefMask(x, z, h, r);
        }
        return r;
    }

    /** 统一小湖 + 山麓冰川湖起伏掩膜（严格保序 + 零值短路）。 */
    static double applyPondAndPiedmontReliefMasks(double x, double z, double h, double r) {
        if (r == 0.0) return 0.0;
        r = Ponds.applyReliefMask(x, z, h, r);
        if (r == 0.0) return 0.0;
        return GlacialPiedmontLakes.applyReliefMask(x, z, h, r);
    }

    /**
     * 统一干地避让探针（供 {@link BiomeMicroLandforms}、洞穴落水井及 Wave 2/3 调用方共用）：
     * 确认 {@code (x, z)} 远离全部静水体、河道、小溪、活动火山核心、破火山口与熔岩流。
     */
    public static boolean isDryLandClear(double x, double z, double hydroMargin) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        if (WaterFill.top(ix, iz) != WaterFill.NONE || WaterFill.lavaTop(ix, iz) != WaterFill.NONE) return false;
        if (!Double.isNaN(MacroHydro.waterLevel(x, z)) || !Double.isNaN(MacroHydro.lakeWaterLevel(x, z))
                || !Double.isNaN(MacroHydro.nearDryLakeLevel(x, z))) {
            return false;
        }
        if (MacroHydro.nearestRiverEdgeWithin(x, z, hydroMargin + 2.0, true) <= hydroMargin) return false;
        if (Drainage.creekSignedEdgeDistance(x, z) < hydroMargin - 6.0) return false;
        if (MacroErosion.hasPondWithin(x, z, Math.max(18.0, hydroMargin))) return false;
        if (MacroErosion.oxbowBiomeHint(x, z) != 0) return false;
        if (MacroTerrain.inActiveVolcanoCore(x, z, 28.0) || MacroTerrain.calderaAt(x, z) != null) return false;
        if (VolcanicLavaFlows.sample(MacroClimate.seed(), ix, iz) != null) return false;
        return MacroErosion.saltPlayaInfo(x, z) == null
            && MacroErosion.glacialCirqueInfo(x, z) == null
            && MacroErosion.glacialPiedmontInfo(x, z) == null
            && MacroErosion.piedmontSpringInfo(x, z) == null
            && !MacroErosion.hasKarstTarnWithin(x, z, Math.max(16.0, hydroMargin))
            && MacroErosion.karstSinkholeInfo(x, z) == null
            && MacroErosion.greatMarshInfo(x, z) == null;
    }

    /**
     * 统一局部水文冲刷与浪蚀基准高程 {@code z_scour(x, z)}（供 {@link com.wegener.terrain.Geothermal} 及 Wave 2/3 调用方共用）。
     */
    public static double hydroScour(double x, double z, double hBed) {
        double[] eq = SCOUR_EQ_SCRATCH.get();
        int bKind = MacroHydro.inlandBasinInfoForBed(x, z, hBed, eq);
        double zScour;
        if (bKind == MacroHydro.INLAND_DRY_DEPRESSION) {
            zScour = Double.NEGATIVE_INFINITY;
        } else if (bKind == MacroHydro.INLAND_SUB_SEA_LAKE && Double.isFinite(eq[0])) {
            zScour = eq[0] + 1.5;
        } else {
            zScour = 63.0 + 2.2;
        }

        double lakeWL = MacroHydro.nearWetLakeLevel(x, z);
        if (Double.isFinite(lakeWL)) {
            zScour = Math.max(zScour, lakeWL + 1.8);
        }
        if (hBed <= 118.0) {
            double marshWL = MacroErosion.greatMarshWater(x, z, hBed);
            if (Double.isFinite(marshWL)) {
                zScour = Math.max(zScour, marshWL + 1.2);
            }
        }

        double[] cg = MacroHydro.channelGeom(x, z);
        if (cg != null && cg[4] < 0.5 && Double.isFinite(cg[2])) {
            double edgeD = Math.max(0.0, cg[0] - Math.max(1.0, cg[1]));
            double dFlow = Math.max(1.0, Math.min(8.0, cg[3]));
            double floodRise = 1.4 + 0.75 * dFlow;
            double floodReach = Math.max(14.0, 2.2 * Math.max(1.0, cg[1]) + 10.0);
            double wFp = 1.0 - sstep01((edgeD - 0.65 * floodReach) / (0.80 * floodReach));
            if (wFp > 1e-4) {
                zScour = Math.max(zScour, cg[2] + floodRise * wFp + (edgeD < 2.0 ? 1.5 : 0.0));
            }
        } else {
            double nearR = MacroHydro.nearestRiverEdgeWithin(x, z, 28.0, true);
            if (nearR < 6.0) {
                zScour = Math.max(zScour, hBed + 1.0);
            }
        }

        double cEdge = Drainage.creekSignedEdgeDistance(x, z);
        if (cEdge < 14.0) {
            double cWL = Drainage.creekReferenceLevel(x, z);
            if (Double.isFinite(cWL)) {
                double wC = 1.0 - sstep01((cEdge - 4.0) / 10.0);
                if (wC > 1e-4) {
                    zScour = Math.max(zScour, cWL + 1.6 * wC + (cEdge < 1.5 ? 1.5 : 0.0));
                }
            }
        }

        int ix0 = (int) Math.floor(x), iz0 = (int) Math.floor(z);
        final int[] swashRadii = {1, 3, 5};
        for (int r : swashRadii) {
            double wShore = 1.0 - sstep01((r - 1.5) / 5.5);
            if (wShore <= 1e-4) continue;
            for (int d = 0; d < 4; d++) {
                int qx = ix0 + (d == 0 ? r : d == 1 ? -r : 0);
                int qz = iz0 + (d == 2 ? r : d == 3 ? -r : 0);
                double qh = MacroErosion.finalHeight(qx, qz);
                int wt = WaterFill.topForBed(qx, qz, qh, true);
                int ws = WaterFill.columnSeaOrInlandTop(qx, qz, qh, 63);
                int wMax = wt != WaterFill.NONE ? Math.max(wt, ws) : ws;
                if (wMax != WaterFill.NONE) {
                    zScour = Math.max(zScour, (wMax + 1.0) + 2.4 * wShore);
                }
            }
        }
        return zScour;
    }

    /** {@link #hydroScour(double, double, double)} 的语义别名。 */
    public static double hydroScourStage(double x, double z, double hBed) {
        return hydroScour(x, z, hBed);
    }

    private static double sstep01(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }
}
