package com.wegener.worldgen;

import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;

/**
 * 0080h：河湖灌水的水顶（游戏放方块与离线探针同源）。
 *
 * <p><b>方块口径</b>（与底盘一致）：最终密度 {@code wegener:macro_height} 不插值、逐方块求值，
 * 方块 (x,y,z) 实心 ⇔ {@code y < MacroErosion.finalHeight(x,z)}；本列首个空气格 = ⌈h⌉。
 * 灌水从水顶 ⌊水位⌋ 向下填空气直到实心（{@code WegenerChunkGenerator.buildSurface}）。</p>
 *
 * <p>表层露石、基底崖壁岩性、冷坡雪岩交错与外环表层预测逻辑已拆离至单一真相 {@link SurfaceMaterialResolver}；
 * 本类仅保留薄兼容转发入口供历史离线门禁单测无缝调用。</p>
 */
public final class WaterFill {
    private WaterFill() {}

    /** 无水。 */
    public static final int NONE = Integer.MIN_VALUE;
    static final int SEA = 63;

    /** 本列河湖水的水顶 y（含），无水 {@link #NONE}。海（&lt;63）由底盘默认流体填充，不在此列。 */
    public static int top(int x, int z) {
        return topForBed(x, z, MacroErosion.finalHeight(x, z), true);
    }

    /** 本列河湖水的水顶 y（含，跳过火山口湖检查，供无火山候选区块快路径使用），无水 {@link #NONE}。 */
    public static int topNoCrater(int x, int z) {
        return topForBed(x, z, MacroErosion.finalHeight(x, z), false);
    }

    private static final ThreadLocal<double[]> BASIN_EQ_SCRATCH = ThreadLocal.withInitial(() -> new double[1]);

    /** 以已知最终地面 {@code hBed} 判定精确河湖水顶 y（含，无水 {@link #NONE}），避免调用方重复求 {@link MacroErosion#finalHeight}。 */
    public static int topForBed(int x, int z, double hBed, boolean checkCrater) {
        if (checkCrater) {
            int[] cf = MacroErosion.craterFluidForBed(x, z, hBed);   // 0082 死火山火山口湖（岩浆湖见 lavaTopForBed）
            if (cf != null) return cf[1] == 0 ? cf[0] : NONE;
        }
        double wl = com.wegener.erosion.Drainage.surfaceWaterForBed(x, z, hBed);   // 0123 河 → 小湖 → 小溪 → 牛轭湖（统一入口）
        return finishWaterTop(x, z, wl, hBed);
    }

    /** 粗尺度 LOD 专用水顶 y（含，默认 {@code effDetail = 3}，兼顾主干河/大湖/冰川山麓湖与向后兼容调用方）。 */
    public static int topCoarseForBed(int x, int z, double hBed, boolean checkCrater) {
        return topCoarseForBed(x, z, hBed, checkCrater, 3);
    }

    /**
     * 分阶粗尺度 LOD 水顶 y（含，无水 {@link #NONE}）：
     * <ul>
     *   <li>{@code effDetail <= 2}（4m 步距）：额外纳入宽常流溪流槽（{@code halfWidth >= 3.0}），消除宽支流在近景 LOD 截断；</li>
     *   <li>{@code effDetail <= 4}（<=16m 步距）：纳入冰川山麓指状湖水面；</li>
     *   <li>{@code effDetail >= 5}：仅保留主干河/大湖/大泽/宏观干盐湖纯 Stage-1 快路径。</li>
     * </ul>
     */
    public static int topCoarseForBed(int x, int z, double hBed, boolean checkCrater, int effDetail) {
        if (checkCrater) {
            int[] cf = MacroErosion.craterFluidForBedCoarse(x, z, hBed);
            if (cf != null) return cf[1] == 0 ? cf[0] : NONE;
        }
        double wl = MacroHydro.waterLevelForBed(x, z, hBed);
        if (!Double.isNaN(wl)) {
            wl = MacroErosion.alignRiverWithGreatMarsh(x, z, wl, hBed);
        }
        if (Double.isNaN(wl)) {
            wl = MacroErosion.greatMarshWater(x, z, hBed);
        }
        if (Double.isNaN(wl)) {
            wl = MacroErosion.saltPlayaWaterCoarse(x, z, hBed);
        }
        if (Double.isNaN(wl) && effDetail <= 2) {
            wl = MacroErosion.wideCreekWaterCoarseForBed(x, z, 3.0, hBed);
        }
        if (Double.isNaN(wl) && effDetail <= 4) {
            wl = MacroErosion.glacialPiedmontWater(x, z, hBed);
        }
        return finishWaterTop(x, z, wl, hBed);
    }

    /** 0.5.0 统一海面与低于海平面内陆盆地基础水顶 y（含，无水 {@link #NONE}；外海退回 {@code seaLevel-1}，干盆返回 {@link #NONE}，海下湖返回 {@code eqWL}）。 */
    public static int columnSeaOrInlandTop(int x, int z, double hBed, int seaLevel) {
        int solidTop = (int) Math.ceil(hBed) - 1;
        int maxBaseWater = seaLevel - 1;
        if (solidTop >= maxBaseWater) return NONE;
        double[] eq = BASIN_EQ_SCRATCH.get();
        int kind = MacroHydro.inlandBasinInfoForBed(x, z, hBed, eq);
        if (kind == MacroHydro.INLAND_DRY_DEPRESSION) return NONE;
        if (kind == MacroHydro.INLAND_SUB_SEA_LAKE) {
            if (!Double.isFinite(eq[0])) return NONE;
            int lakeTop = Math.min(maxBaseWater, (int) Math.ceil(eq[0]) - 1);
            return lakeTop > solidTop ? lakeTop : NONE;
        }
        return maxBaseWater;
    }

    /** 判定指定列在当前地面 {@code hBed} 下是否被海水、低于海平面内陆湖或河湖水体淹没。 */
    public static boolean isSubmergedColumn(int x, int z, double hBed) {
        return columnSeaOrInlandTop(x, z, hBed, SEA) != NONE || topForBed(x, z, hBed, true) != NONE;
    }

    private static int finishWaterTop(int x, int z, double wl, double hBed) {
        if (!Double.isFinite(wl)) return NONE;
        int t = (int) Math.ceil(wl) - 1;
        if (t < (int) Math.ceil(hBed)) return NONE;
        if (t >= SEA) return t;
        int baseTop = columnSeaOrInlandTop(x, z, hBed, SEA);
        if (baseTop != NONE && baseTop >= t) return NONE;
        if (MacroHydro.isOpenOceanAt(x, z)) return NONE;
        return t;
    }

    /** 0082 本列活火山火山口岩浆顶 y（含），无 {@link #NONE}。 */
    public static int lavaTop(int x, int z) {
        return lavaTopForBed(x, z, Double.NaN);
    }

    /** 以已知最终地面 {@code hBed} 判定活火山火山口岩浆顶 y（含），无 {@link #NONE}。 */
    public static int lavaTopForBed(int x, int z, double hBed) {
        int[] cf = MacroErosion.craterFluidForBed(x, z, hBed);
        return cf != null && cf[1] == 1 ? cf[0] : NONE;
    }

    /** 粗尺度 LOD 专用活火山火山口岩浆顶 y（含），避免触发精尺度细水文缓存。 */
    public static int lavaTopCoarseForBed(int x, int z, double hBed) {
        int[] cf = MacroErosion.craterFluidForBedCoarse(x, z, hBed);
        return cf != null && cf[1] == 1 ? cf[0] : NONE;
    }

    /** 本列首个空气格的 y（= 实心顶 + 1）。 */
    public static int airFrom(int x, int z) {
        return (int) Math.ceil(MacroErosion.finalHeight(x, z));
    }

    // ---------- 以下表层材质常量与薄转发入口保留以兼容离线门禁测试（真实实现位于 SurfaceMaterialResolver） ----------

    public static final int ROCK_STONE = SurfaceMaterialResolver.ROCK_STONE;
    public static final int ROCK_ANDESITE = SurfaceMaterialResolver.ROCK_ANDESITE;
    public static final int ROCK_TUFF = SurfaceMaterialResolver.ROCK_TUFF;
    public static final int ROCK_DEEPSLATE = SurfaceMaterialResolver.ROCK_DEEPSLATE;
    public static final int ROCK_COBBLED_DEEPSLATE = SurfaceMaterialResolver.ROCK_COBBLED_DEEPSLATE;
    public static final int ROCK_COBBLESTONE = SurfaceMaterialResolver.ROCK_COBBLESTONE;
    public static final int ROCK_DIORITE = SurfaceMaterialResolver.ROCK_DIORITE;
    public static final int ROCK_CALCITE = SurfaceMaterialResolver.ROCK_CALCITE;
    public static final int ROCK_SMOOTH_BASALT = SurfaceMaterialResolver.ROCK_SMOOTH_BASALT;
    public static final int ROCK_GRANITE = SurfaceMaterialResolver.ROCK_GRANITE;

    public static int waterBankReferenceLevel(int x, int z, int ym, int yp, int zm, int zp,
                                              boolean adjWater, int adjWaterY) {
        return SurfaceMaterialResolver.waterBankReferenceLevel(x, z, ym, yp, zm, zp, adjWater, adjWaterY);
    }

    public static int[] evalSteepExposureDetail(
            int x, int z, int y0,
            int ym, int yp, int zm, int zp,
            double hXm, double hXp, double hZm, double hZp,
            int wXm, int wXp, int wZm, int wZp,
            boolean hasSpan,
            int ym2, int yp2, int zm2, int zp2,
            int wXm2, int wXp2, int wZm2, int wZp2,
            boolean isSurfaceAridSand) {
        return SurfaceMaterialResolver.evalSteepExposureDetail(
            x, z, y0, ym, yp, zm, zp, hXm, hXp, hZm, hZp, wXm, wXp, wZm, wZp,
            hasSpan, ym2, yp2, zm2, zp2, wXm2, wXp2, wZm2, wZp2, isSurfaceAridSand);
    }

    public static int basementCliffRockId(long seed, int x, int y, int z, boolean highDark, boolean coreRock) {
        return SurfaceMaterialResolver.basementCliffRockId(seed, x, y, z, highDark, coreRock);
    }

    public static int[] evalAlpineSnowRockDetail(
            int x, int z, int y0,
            double h0, double hXm, double hXp, double hZm, double hZp,
            double hX4m, double hX4p, double hZ4m, double hZ4p,
            int ym, int yp, int zm, int zp,
            double windUx, double windUz, double poleSignZ, double tempLoc) {
        return SurfaceMaterialResolver.evalAlpineSnowRockDetail(
            x, z, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
            ym, yp, zm, zp, windUx, windUz, poleSignZ, tempLoc);
    }

    public static int[] evalColdSlopeSnowRockDetail(
            int x, int z, int y0,
            double h0, double hXm, double hXp, double hZm, double hZp,
            double hX4m, double hX4p, double hZ4m, double hZ4p,
            int ym, int yp, int zm, int zp,
            double windUx, double windUz, double poleSignZ, double tempLoc, boolean allowLowPolar) {
        return SurfaceMaterialResolver.evalColdSlopeSnowRockDetail(
            x, z, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
            ym, yp, zm, zp, windUx, windUz, poleSignZ, tempLoc, allowLowPolar);
    }

    public static boolean isColdSlopeSnowBiome(com.wegener.climate.ClimateZone zone) {
        return SurfaceMaterialResolver.isColdSlopeSnowBiome(zone);
    }

    public static int alpineRockSnowPolicy(int x, int z, int ySurface) {
        return SurfaceMaterialResolver.alpineRockSnowPolicy(x, z, ySurface);
    }

    public static byte predictHaloFamily(int x, int z, int y0) {
        return SurfaceMaterialResolver.predictHaloFamily(x, z, y0);
    }
}
