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
        int[] cf = MacroErosion.craterFluid(x, z);   // 0082 死火山火山口湖（岩浆湖见 lavaTop）
        if (cf != null) return cf[1] == 0 ? cf[0] : NONE;
        return topNoCrater(x, z);
    }

    /** 本列河湖水的水顶 y（含，跳过火山口湖检查，供无火山候选区块快路径使用），无水 {@link #NONE}。 */
    public static int topNoCrater(int x, int z) {
        double hBed = MacroErosion.finalHeight(x, z);
        double wl = com.wegener.erosion.Drainage.surfaceWaterForBed(x, z, hBed);   // 0123 河 → 小湖 → 小溪 → 牛轭湖（统一入口）
        // 0066：有限性守卫（NaN/±∞ 不灌水）
        if (!Double.isFinite(wl) || wl < SEA) return NONE;
        // 0080m：最高水块 = ⌈水位⌉ − 1（水面 wl 处于该块顶面或其下）。原取 ⌊水位⌋，水位恰为整数时高一格——
        // 入海段水位钳在 63.0，河水顶在 y=63、海水顶在 y=62 → 装饰阶段把海边一列填成坝，河口与海被一格土隔开
        int t = (int) Math.ceil(wl) - 1;
        if (t < SEA) return NONE;   // 水面就在海平面：海水本身（底盘默认流体）已经填满
        return t >= (int) Math.ceil(hBed) ? t : NONE;
    }

    /** 0082 本列活火山火山口岩浆顶 y（含），无 {@link #NONE}。 */
    public static int lavaTop(int x, int z) {
        int[] cf = MacroErosion.craterFluid(x, z);
        return cf != null && cf[1] == 1 ? cf[0] : NONE;
    }

    /** 本列首个空气格的 y（= 实心顶 + 1）。 */
    public static int airFrom(int x, int z) {
        return (int) Math.ceil(MacroErosion.finalHeight(x, z));
    }

    /** 近水护岸参考水面：返回 {@code >= 63} 表示须受河/溪水际保护的参考水面，{@link #NONE} 表示非水际岸。 */
    public static int waterBankReferenceLevel(int x, int z, int ym, int yp, int zm, int zp,
                                              boolean adjWater, int adjWaterY) {
        if (adjWater) return adjWaterY;
        double rDist = MacroHydro.riverEdgeDistance(x, z);
        double cDist = com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z);
        if (rDist <= 4.0 || cDist <= 4.0) {
            int refWaterY = Math.min(Math.min(ym, yp), Math.min(zm, zp));
            if (rDist <= 4.0) {
                double[] cp = MacroHydro.channelGeom(x, z);
                if (cp != null && !Double.isNaN(cp[2])) {
                    refWaterY = Math.max(refWaterY, (int) Math.ceil(cp[2]) - 1);
                }
            }
            return refWaterY;
        }
        return NONE;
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
        if (y0 < 64) return null;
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
        int yBot = steepRock ? Math.max(60, Math.min(y0 - 2, minNb + 1)) : y0;
        if (refWaterY != NONE) {
            yBot = Math.max(yBot, refWaterY + 2);
            if (yBot > y0) return null;
        }
        return new int[]{steepRock ? 2 : 1, yBot, (int) Math.round(patch * 10000.0)};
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
        if (y0 < 145 || tempLoc > -3.5) return null;
        double gx = 0.5 * (hXp - hXm), gz = 0.5 * (hZp - hZm);
        double slope = Math.hypot(gx, gz);
        double ridge4 = h0 - 0.25 * (hX4m + hX4p + hZ4m + hZ4p);
        if (slope < 0.30 && ridge4 < 0.75) return null;

        double effSlope = slope <= 0.95 ? 0.76 * slope : 0.722 + 0.30 * (slope - 0.95);
        double ridgeTerm = ridge4 >= 0.0
            ? Math.min(1.15, ridge4 / 1.7)
            : Math.max(-1.80, ridge4 / 0.95);
        double aspect = 0.0;
        if (slope > 0.14) {
            double dx = -gx / slope, dz = -gz / slope;
            double windward = dx * windUx + dz * windUz;
            double sunward = dz * (-poleSignZ);
            aspect = 0.18 * windward + 0.10 * sunward;
        }
        double altW = -0.10 * (1.0 - sstep01((y0 - 145.0) / 55.0)) + 0.16 * sstep01((y0 - 220.0) / 65.0);
        double structN = 0.28 * com.wegener.terrain.Relief.fbmPublic(
            com.wegener.climate.MacroClimate.seed() ^ 0xA19F1L,
            x + 0.30 * y0, z - 0.30 * y0, 56.0, 2, 0.5);
        double score = effSlope + 0.58 * ridgeTerm + aspect + altW + structN;
        if (score < 0.76 && slope < 2.40) return null;

        boolean coreRock = score >= 0.98 || slope >= 2.40;
        int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
        int yBot = coreRock ? Math.max(138, Math.min(y0 - 3, minNb + 1)) : Math.max(138, Math.min(y0 - 1, minNb + 1));
        return new int[]{coreRock ? 2 : 1, yBot, (int) Math.round(score * 1000.0)};
    }

    /**
     * 高山裸岩防原版二次铺雪策略：
     * {@code 0}=核心陡岩/刃脊/冰斗后壁（永久禁止铺雪），{@code 1}=过渡岩缘（仅留稀疏残雪），{@code 2}=常规表面（允许落雪）。
     */
    public static int alpineRockSnowPolicy(int x, int z, int ySurface) {
        if (ySurface < 145) return 2;
        double h0 = MacroErosion.finalHeight(x, z);
        if (Math.abs(ySurface - ((int) Math.ceil(h0) - 1)) > 2) return 2;
        double temp = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, h0);
        if (temp > -3.5) return 2;
        double hXm = MacroErosion.finalHeight(x - 1, z), hXp = MacroErosion.finalHeight(x + 1, z);
        double hZm = MacroErosion.finalHeight(x, z - 1), hZp = MacroErosion.finalHeight(x, z + 1);
        double slope = 0.5 * Math.hypot(hXp - hXm, hZp - hZm);
        double[] ci = MacroErosion.glacialCirqueInfo(x, z);
        if (ci != null && ci[0] >= 0.86 && ci[0] <= 1.06 && slope > 1.05) return 0;
        double hX4m = MacroErosion.finalHeight(x - 4, z), hX4p = MacroErosion.finalHeight(x + 4, z);
        double hZ4m = MacroErosion.finalHeight(x, z - 4), hZ4p = MacroErosion.finalHeight(x, z + 4);
        int ym = (int) Math.ceil(hXm) - 1, yp = (int) Math.ceil(hXp) - 1;
        int zm = (int) Math.ceil(hZm) - 1, zp = (int) Math.ceil(hZp) - 1;
        double[] wind = com.wegener.climate.MacroClimate.windUpwindPublic(z);
        double pole = com.wegener.climate.MacroClimate.poleSignZ(z);
        int[] det = evalAlpineSnowRockDetail(
            x, z, ySurface, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
            ym, yp, zm, zp, wind[0], wind[1], pole, temp);
        if (det == null) return 2;
        return det[0] >= 2 ? 0 : 1;
    }
}
