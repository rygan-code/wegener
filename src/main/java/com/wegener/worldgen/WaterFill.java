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
 * <p><b>不许悬空水</b>不在这里预测，而在装饰阶段按四邻区块的真实方块修（{@code WegenerChunkGenerator.raiseBanks}：
 * 托底、跌水坎、垫岸）。原因：水文粗格状态有记忆（湖泛洪会改写已定格），不同区块不同时刻算同一列的水顶可差 1–2 格，
 * 按本函数预测去垫邻区块的岸会垫低 → 溢流（实测 268→24 列后卡住，改读真实方块后 0）。</p>
 */
public final class WaterFill {
    private WaterFill() {}

    /** 无水。 */
    public static final int NONE = Integer.MIN_VALUE;
    static final int SEA = 63;

    /** 本列河湖水的水顶 y（含），无水 {@link #NONE}。海（&lt;63）由底盘默认流体填充，不在此列。 */
    public static int top(int x, int z) {
        // 0080k：与地形同取样点（方块角 (x,z)——密度函数用 blockX/blockZ）。原取块心 (x+0.5, z+0.5)：槽边的列地形按角点已刻到
        // 水面下、块心却落在槽外不给水 → 水边一圈"低于水面的干坑"，装饰阶段再把它填到水面高 → 岸边全是与水面齐平的干列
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

    /** 粗尺度 LOD 专用水顶 y（含，检火山口湖、主干河/大湖与宏观干盐湖，跳过小溪/小湖/牛轭湖/溶潭/冰斗微缓存）。 */
    public static int topCoarseForBed(int x, int z, double hBed, boolean checkCrater) {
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
        // 0066：有限性守卫（NaN/±∞ 不灌水）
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

    /** 近水护岸参考水面：返回须受湿河/溪水际保护的参考水面（含内陆低于海平面流域），{@link #NONE} 表示非水际岸。 */
    public static int waterBankReferenceLevel(int x, int z, int ym, int yp, int zm, int zp,
                                              boolean adjWater, int adjWaterY) {
        if (adjWater) return adjWaterY;
        int refWaterY = NONE;
        double rDist = MacroHydro.riverEdgeDistance(x, z);
        if (rDist <= 4.0) {
            double[] cp = MacroHydro.channelGeom(x, z);
            if (cp != null && cp[4] < 0.5 && !Double.isNaN(cp[2])) {
                refWaterY = Math.max(refWaterY, (int) Math.ceil(MacroErosion.softTopCap(cp[2])) - 1);
            }
        }
        double cDist = com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z);
        if (cDist <= 4.0) {
            double clv = com.wegener.erosion.Drainage.creekReferenceLevel(x, z);
            if (!Double.isNaN(clv)) {
                refWaterY = Math.max(refWaterY, (int) Math.ceil(clv) - 1);
            }
        }
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && gm[2] <= 4.0 && Double.isFinite(gm[4])) {
            refWaterY = Math.max(refWaterY, (int) Math.ceil(gm[4]) - 1);
        }
        return (refWaterY != NONE && (refWaterY >= SEA - 1 || !MacroHydro.isOpenOceanAt(x, z))) ? refWaterY : NONE;
    }

    /** 纯 Java 单列陡坡露石决策：将湿邻水柱高度钳至水面并保护常规河/溪岸保留群系原生表层。 */
    public static int[] evalSteepExposureDetail(
            int x, int z, int y0,
            int ym, int yp, int zm, int zp,
            double hXm, double hXp, double hZm, double hZp,
            int wXm, int wXp, int wZm, int wZp,
            boolean hasSpan,
            int ym2, int yp2, int zm2, int zp2,
            int wXm2, int wXp2, int wZm2, int wZp2,
            boolean isSurfaceAridSand) {
        if (y0 < 64) {
            if (y0 < -56) return null;
            double hBed = MacroErosion.finalHeight(x, z);
            if (columnSeaOrInlandTop(x, z, hBed, SEA) != NONE || topForBed(x, z, hBed, false) != NONE) {
                return null;
            }
        }
        boolean adjWater = false;
        int adjWaterY = NONE;
        if (wXm != NONE) { ym = Math.max(ym, wXm); hXm = Math.max(hXm, wXm + 1.0); adjWater = true; if (wXm > adjWaterY) adjWaterY = wXm; }
        if (wXp != NONE) { yp = Math.max(yp, wXp); hXp = Math.max(hXp, wXp + 1.0); adjWater = true; if (wXp > adjWaterY) adjWaterY = wXp; }
        if (wZm != NONE) { zm = Math.max(zm, wZm); hZm = Math.max(hZm, wZm + 1.0); adjWater = true; if (wZm > adjWaterY) adjWaterY = wZm; }
        if (wZp != NONE) { zp = Math.max(zp, wZp); hZp = Math.max(hZp, wZp + 1.0); adjWater = true; if (wZp > adjWaterY) adjWaterY = wZp; }
        int dMax = Math.max(Math.max(Math.abs(y0 - ym), Math.abs(y0 - yp)),
                            Math.max(Math.abs(y0 - zm), Math.abs(y0 - zp)));
        if (dMax == 0 && !hasSpan) return null;
        double slope = dMax > 0 ? 0.5 * Math.hypot(hXp - hXm, hZp - hZm) : 0.0;
        if (dMax >= 3) slope = Math.max(slope, dMax * 0.75);
        if (hasSpan && slope < 1.55) {
            if (wXm2 != NONE) ym2 = Math.max(ym2, wXm2);
            if (wXp2 != NONE) yp2 = Math.max(yp2, wXp2);
            if (wZm2 != NONE) zm2 = Math.max(zm2, wZm2);
            if (wZp2 != NONE) zp2 = Math.max(zp2, wZp2);
            int dxA = y0 - ym2, dxB = yp2 - y0;
            int dzA = y0 - zm2, dzB = zp2 - y0;
            boolean monoX = (dxA > 0 && dxB > 0 && Math.min(dxA, dxB) >= 2)
                || (dxA < 0 && dxB < 0 && Math.min(-dxA, -dxB) >= 2);
            boolean monoZ = (dzA > 0 && dzB > 0 && Math.min(dzA, dzB) >= 2)
                || (dzA < 0 && dzB < 0 && Math.min(-dzA, -dzB) >= 2);
            if (monoX || monoZ) {
                double spanGrad = 0.25 * Math.hypot(monoX ? (yp2 - ym2) : 0.0, monoZ ? (zp2 - zm2) : 0.0);
                if (spanGrad > slope) slope = spanGrad;
            }
        }
        if (slope < 0.68) return null;
        int refWaterY = waterBankReferenceLevel(x, z, ym, yp, zm, zp, adjWater, adjWaterY);
        if (refWaterY != NONE) {
            if (slope < 1.85 || dMax < 3 || y0 < refWaterY + 5) return null;
        }
        double[] g = com.wegener.terrain.Geology.at(x, z);
        boolean warmHumidCarb = g[com.wegener.terrain.Geology.VOLC] < 0.35
            && g[com.wegener.terrain.Geology.CARBONATE] >= 0.35
            && slope < 2.2
            && com.wegener.climate.MacroClimate.temperature(x, z) >= 6.0
            && com.wegener.climate.MacroClimate.precipitation(x, z) >= 0.34;
        if (!warmHumidCarb && slope < 1.15) return null;
        if (!warmHumidCarb && slope < 2.2 && isSurfaceAridSand
                && com.wegener.terrain.Relief.aridErgFactor(x, z) > 0.42) {
            return null;
        }
        double patch = 0.5 + 0.32 * com.wegener.terrain.Relief.fbmPublic(
            com.wegener.climate.MacroClimate.seed() ^ 0x510EL, x, z, 28, 2, 0.5);
        if (!warmHumidCarb && slope < 2.2 && slope + 0.65 * patch < 1.55) return null;
        boolean steepRock = warmHumidCarb
            ? (slope >= 1.25 || (slope + 0.55 * patch >= 1.42))
            : (slope >= 1.85 || (slope + 0.55 * patch >= 2.05));
        int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
        int minRockBot = y0 < 64 ? -60 : 60;
        int yBot = steepRock ? Math.max(minRockBot, Math.min(y0 - 2, minNb + 1)) : y0;
        if (refWaterY != NONE) {
            yBot = Math.max(yBot, refWaterY + 2);
            if (yBot > y0) return null;
        }
        return new int[]{steepRock ? 2 : 1, yBot, (int) Math.round(patch * 10000.0)};
    }

    public static final int ROCK_STONE = 0;
    public static final int ROCK_ANDESITE = 1;
    public static final int ROCK_TUFF = 2;
    public static final int ROCK_DEEPSLATE = 3;
    public static final int ROCK_COBBLED_DEEPSLATE = 4;
    public static final int ROCK_COBBLESTONE = 5;
    public static final int ROCK_DIORITE = 6;
    public static final int ROCK_CALCITE = 7;
    public static final int ROCK_SMOOTH_BASALT = 8;
    public static final int ROCK_GRANITE = 9;

    /**
     * 纯 Java 基底变质/结晶岩崖壁岩性分层（严格遵循所属地质省，表里如一）：
     * <ul>
     *   <li>仅在真实碰撞缝合带强变质核（{@code g[SUTURE] >= 0.45 && (y < 32 || mtn >= 55)}）成带出露 {@link #ROCK_DEEPSLATE}，彻底废除按海拔 {@code y >= 245} 强刷黑山顶；</li>
     *   <li>彻底移除非自然的圆石/深板岩圆石及非火山平滑玄武岩；</li>
     *   <li>克拉通高山以花岗岩/闪长岩/安山岩/灰色片麻岩为主，普通褶皱/峡湾崖壁以灰岩杂砂岩/安山岩/凝灰岩/岩脉为主，供真区块与 DH LOD 共用。</li>
     * </ul>
     */
    public static int basementCliffRockId(long seed, int x, int y, int z, boolean highDark, boolean coreRock) {
        double[] g = com.wegener.terrain.Geology.at(x, z);
        double[] rg = com.wegener.terrain.Relief.geology(x, z);
        double exhumedW = com.wegener.terrain.Geology.exhumedMetamorphicWeight(g, rg);
        boolean isCraton = exhumedW < 0.10
            && g[com.wegener.terrain.Geology.BASEMENT] >= 0.35
            && g[com.wegener.terrain.Geology.FOLDBELT] < 0.35;

        double warp = 5.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xA19B1L, x, z, 68.0, 2, 0.5);
        double dipCoord = y * 0.14 + 0.042 * x - 0.031 * z + warp;
        double strata = 0.5 + 0.34 * Math.sin(dipCoord) + 0.16 * Math.cos(dipCoord * 0.618 + 1.3);
        double macroTone = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(
            seed ^ 0xA19B2L, x + 0.25 * y, z - 0.25 * y, 42.0, 2, 0.5);
        double jointN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(
            seed ^ 0xA19B3L, x + 0.40 * y, z + 0.15 * y, 18.0, 2, 0.5);

        // 薄长英质浅色伟晶岩脉 / 细石英方解石脉（约 8%）
        double veinWave = Math.abs(Math.sin(dipCoord * 0.55 + 1.1));
        if (veinWave < 0.085 && macroTone > 0.40) {
            return (veinWave < 0.028 && jointN > 0.62) ? ROCK_CALCITE : ROCK_DIORITE;
        }
        double tone = 0.50 * strata + 0.50 * macroTone;
        if (isCraton) {
            // 克拉通结晶高山（优胜美地/勃朗峰型）：花岗岩穹隆 + 灰色片麻岩 + 闪长/安山岩带，绝不凭空出露深板岩
            if (tone < 0.24) return ROCK_TUFF;
            if (tone < 0.48) return ROCK_ANDESITE;
            if (tone < 0.72) return ROCK_STONE;
            return macroTone > 0.58 ? ROCK_GRANITE : ROCK_DIORITE;
        }
        if (exhumedW >= 0.10) {
            // 强碰撞缝合带 / 高造山变质核：随 exhumedW 平滑渐起深板岩板岩/片岩带，与凝灰岩、安山岩、灰色石英岩成带互层（表里如一，无竖缝）
            double deepThr = 0.32 * exhumedW;
            if (tone < deepThr) return ROCK_DEEPSLATE;
            if (tone < 0.50) return ROCK_TUFF;
            if (tone < 0.75) return ROCK_ANDESITE;
            return tone > 0.88 && jointN > 0.55 ? ROCK_DIORITE : ROCK_STONE;
        }
        // 普通褶皱带与非缝合峡湾变质崖壁：不含深板岩、圆石或非火山玄武岩
        if (tone < 0.26) return ROCK_TUFF;
        if (tone < 0.54) return ROCK_ANDESITE;
        if (tone < 0.78) return ROCK_STONE;
        return macroTone > 0.66 && jointN > 0.52 ? ROCK_GRANITE : ROCK_DIORITE;
    }

    private static double sstep01(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * 纯 Java 高山岩雪交错判定（{@code WegenerChunkGenerator} 涂装与 {@code BiomeMixin} 双拦截同源）：
     * 综合重力坡度、4 格脊槽曲率（凸脊露岩、凹槽保雪）、迎风吹雪与向阳融雪分异，
     * 返回 {@code null} 保雪，{@code [0]=1} 过渡残雪岩阶，{@code [0]=2} 核心裸露陡岩壁，{@code [1]=yBot}，{@code [2]=score×1000}。
     */
    public static int[] evalAlpineSnowRockDetail(
            int x, int z, int y0,
            double h0, double hXm, double hXp, double hZm, double hZp,
            double hX4m, double hX4p, double hZ4m, double hZ4p,
            int ym, int yp, int zm, int zp,
            double windUx, double windUz, double poleSignZ, double tempLoc) {
        return evalColdSlopeSnowRockDetail(
            x, z, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
            ym, yp, zm, zp, windUx, windUz, poleSignZ, tempLoc, false);
    }

    /**
     * 支持低海拔极地雪坡/峡湾陡壁（{@code allowLowPolar=true} 时覆盖 {@code y0 >= 64} 寒冷雪区）的纯 Java 岩雪交错判定；
     * {@code allowLowPolar=false} 时保持与原 {@link #evalAlpineSnowRockDetail} 逐位一致。
     */
    public static int[] evalColdSlopeSnowRockDetail(
            int x, int z, int y0,
            double h0, double hXm, double hXp, double hZm, double hZp,
            double hX4m, double hX4p, double hZ4m, double hZ4p,
            int ym, int yp, int zm, int zp,
            double windUx, double windUz, double poleSignZ, double tempLoc, boolean allowLowPolar) {
        if (!allowLowPolar) {
            if (y0 < 145 || tempLoc > -3.5) return null;
        } else {
            if (y0 < 64 || tempLoc > (y0 >= 145 ? -3.5 : -5.5)) return null;
        }
        double gx = 0.5 * (hXp - hXm), gz = 0.5 * (hZp - hZm);
        double slope = Math.hypot(gx, gz);
        double ridge4 = h0 - 0.25 * (hX4m + hX4p + hZ4m + hZ4p);
        if (slope < 0.30 && ridge4 < 0.75) return null;

        double effSlope = slope <= 0.95 ? 0.82 * slope : 0.779 + 0.36 * (slope - 0.95);
        double ridgeTerm = ridge4 >= 0.0
            ? Math.min(1.15, ridge4 / 1.7)
            : Math.max(-1.95, ridge4 / 0.85);
        double aspect = 0.0;
        if (slope > 0.14) {
            double dx = -gx / slope, dz = -gz / slope;
            double windward = dx * windUx + dz * windUz;
            double sunward = dz * (-poleSignZ);
            aspect = 0.18 * windward + 0.10 * sunward;
        }
        double altW = -0.10 * (1.0 - sstep01((y0 - 145.0) / 55.0)) + 0.27 * sstep01((y0 - 220.0) / 65.0);
        double structN = 0.28 * com.wegener.terrain.Relief.fbmPublic(
            com.wegener.climate.MacroClimate.seed() ^ 0xA19F1L,
            x + 0.30 * y0, z - 0.30 * y0, 56.0, 2, 0.5);
        double score = effSlope + 0.68 * ridgeTerm + aspect + altW + structN;
        if (ridge4 < -0.28 && slope < 1.35) return null;
        if (score < 0.62 && !(slope >= 1.30 && ridge4 > -0.45)) return null;

        boolean coreRock = score >= 0.80 || (slope >= 1.30 && ridge4 > -0.45);
        int minFloorY = allowLowPolar ? 62 : 138;
        int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
        int yBot = coreRock ? Math.max(minFloorY, Math.min(y0 - 3, minNb + (allowLowPolar ? 0 : 1)))
                            : Math.max(minFloorY, Math.min(y0 - 1, minNb + (allowLowPolar ? 0 : 1)));
        return new int[]{coreRock ? 2 : 1, yBot, (int) Math.round(score * 1000.0)};
    }

    /** 是否属于冷坡积雪/雪帘涂装允许群系（含高寒雪线以下的冻岩峰，严格排除冻原三群系）。 */
    public static boolean isColdSlopeSnowBiome(com.wegener.climate.ClimateZone zone) {
        return com.wegener.climate.ClimateZone.isColdSnowZone(zone)
            || zone == com.wegener.climate.ClimateZone.STONY_PEAKS;
    }

    /**
     * 高山/极地陡崖裸岩防原版二次铺雪策略：
     * {@code 0}=核心陡岩/刃脊/冰斗后壁（永久禁止铺雪），{@code 1}=过渡岩缘（仅留稀疏残雪），{@code 2}=常规表面（允许落雪）。
     */
    public static int alpineRockSnowPolicy(int x, int z, int ySurface) {
        if (ySurface < 64) return 2;
        boolean lowPolar = ySurface < 145;
        if (lowPolar && com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, ySurface) > -4.5) return 2;
        double h0 = MacroErosion.finalHeight(x, z);
        if (Math.abs(ySurface - ((int) Math.ceil(h0) - 1)) > 2) return 2;
        double temp = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, h0);
        if (temp > (lowPolar ? -5.5 : -3.5)) return 2;
        if (lowPolar) {
            com.wegener.climate.ClimateZone zone = com.wegener.climate.MacroClimate.classify(x, z, h0);
            if (zone == com.wegener.climate.ClimateZone.FROZEN_RIVER || zone == com.wegener.climate.ClimateZone.RIVER) {
                zone = com.wegener.climate.MacroClimate.classifyMacroFast(x, z);
            }
            if (!isColdSlopeSnowBiome(zone)) return 2;
            if (!com.wegener.climate.MacroClimate.isAboveSnowLine(x, z, h0)) {
                return 2;
            }
        }
        double hXm = MacroErosion.finalHeight(x - 1, z), hXp = MacroErosion.finalHeight(x + 1, z);
        double hZm = MacroErosion.finalHeight(x, z - 1), hZp = MacroErosion.finalHeight(x, z + 1);
        double slope = 0.5 * Math.hypot(hXp - hXm, hZp - hZm);
        if (!lowPolar) {
            double[] ci = MacroErosion.glacialCirqueInfo(x, z);
            if (ci != null && ci[0] >= 0.86 && ci[0] <= 1.06 && slope > 1.05) return 0;
        }
        double hX4m = MacroErosion.finalHeight(x - 4, z), hX4p = MacroErosion.finalHeight(x + 4, z);
        double hZ4m = MacroErosion.finalHeight(x, z - 4), hZ4p = MacroErosion.finalHeight(x, z + 4);
        int ym = (int) Math.ceil(hXm) - 1, yp = (int) Math.ceil(hXp) - 1;
        int zm = (int) Math.ceil(hZm) - 1, zp = (int) Math.ceil(hZp) - 1;
        double[] wind = com.wegener.climate.MacroClimate.windUpwindPublic(z);
        double pole = com.wegener.climate.MacroClimate.poleSignZ(z);
        int[] det = evalColdSlopeSnowRockDetail(
            x, z, ySurface, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
            ym, yp, zm, zp, wind[0], wind[1], pole, temp, lowPolar);
        if (det == null) return 2;
        return det[0] >= 2 ? 0 : 1;
    }

    /** 预测外环列在 {@code buildSurface} 末期的真实表层家族编码（与区块内实块判定同源，消除跨边界雪误判）。 */
    public static byte predictHaloFamily(int x, int z, int y0) {
        double h0 = MacroErosion.finalHeight(x, z);
        if ((y0 < 62 && columnSeaOrInlandTop(x, z, h0, SEA) != NONE)
                || topForBed(x, z, h0, true) != NONE
                || lavaTopForBed(x, z, h0) != NONE) {
            return 0;
        }
        com.wegener.climate.ClimateZone cz = com.wegener.climate.MacroClimate.classify(x, z, h0);
        if (cz == com.wegener.climate.ClimateZone.ACTIVE_VOLCANO || cz == com.wegener.climate.ClimateZone.EXTINCT_VOLCANO
                || cz == com.wegener.climate.ClimateZone.GEOTHERMAL_CALDERA || cz == com.wegener.climate.ClimateZone.VOLCANIC_ISLAND
                || cz == com.wegener.climate.ClimateZone.RIVER || cz == com.wegener.climate.ClimateZone.FROZEN_RIVER
                || cz == com.wegener.climate.ClimateZone.STONY_SHORE || cz.name().endsWith("OCEAN")) {
            return 0;
        }
        if (com.wegener.terrain.Relief.badlands(x, z) > 0.35 || cz == com.wegener.climate.ClimateZone.BADLANDS
                || cz == com.wegener.climate.ClimateZone.WOODED_BADLANDS || cz == com.wegener.climate.ClimateZone.ERODED_BADLANDS) {
            return 3;
        }
        if (cz == com.wegener.climate.ClimateZone.DESERT || cz == com.wegener.climate.ClimateZone.BEACH
                || cz == com.wegener.climate.ClimateZone.SNOWY_BEACH) {
            return 2;
        }
        if (cz == com.wegener.climate.ClimateZone.PERIGLACIAL_BARRENS) {
            return 5;
        }
        if (cz == com.wegener.climate.ClimateZone.STONY_PEAKS) {
            if (y0 >= 145) {
                double tLoc = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, y0);
                if (tLoc <= -3.5 && com.wegener.climate.MacroClimate.isAboveSnowLine(x, z, y0)
                        && alpineRockSnowPolicy(x, z, y0) != 0) {
                    return 4;
                }
            }
            return 5;
        }
        if (cz == com.wegener.climate.ClimateZone.SNOWY_SLOPES || cz == com.wegener.climate.ClimateZone.JAGGED_PEAKS
                || cz == com.wegener.climate.ClimateZone.FROZEN_PEAKS) {
            return alpineRockSnowPolicy(x, z, y0) == 0 ? (byte) 5 : (byte) 4;
        }
        if (cz == com.wegener.climate.ClimateZone.GROVE || cz == com.wegener.climate.ClimateZone.ICE_SPIKES) {
            return 4;
        }
        return 1;
    }
}
