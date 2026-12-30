package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;

/**
 * O(1) 无迭代解析潜水面与地下水场（Haitjema &amp; Mitchell-Bruker 2005 + Dupuit–Forchheimer 稳态近似）：
 * <ul>
 *   <li>严格遵循无环依赖 DAG：{@link #sampleMacroInto} 仅消费宏观地形、地质渗透性与 Fu–Budyko 气候净补给
 *       （可供 {@link ChannelNetwork} 河源基流无环调用）；{@link #sampleInto} 叠加海平面及常流河/湖泊
 *       Dirichlet 基准水头（供 {@link MacroClimate} 湿地分带、{@code WegenerTreeEcology} 潜水绿洲与
 *       {@code CavernFieldPlanner} 封闭含水层水头锚定共用）。</li>
 *   <li>纯函数无全局可变缓存，线程安全且跨区块 100% 确定性（满足 SPEC P6 / P8）。</li>
 * </ul>
 */
public final class MacroGroundwater {
    private MacroGroundwater() {}

    /** 输出下标：潜水面标高 H_wt（格）。 */
    public static final int WT_ELEV = 0;
    /** 输出下标：潜水面埋深 DTW = hSurf - H_wt（格，<=0 表示潜水面出露地表/饱和渗水）。 */
    public static final int WT_DTW = 1;
    /** 输出下标：浅层潜水饱和/渗出强度 ∈ [0, 1]（DTW<=0.4 为 1，至 DTW=3.4 平滑归零）。 */
    public static final int WT_SEEPAGE = 2;
    /** 输出下标：等效含水层渗透系数 K_perm ∈ [0.10, 1.0]。 */
    public static final int WT_PERM = 3;

    private static final double SEA = 62.0;
    private static final double BASE_PROBE_SPAN = 96.0;
    private static final double RIVER_ANCHOR_SPAN = 96.0;
    private static final double LAKE_ANCHOR_SPAN = 72.0;

    private static final class Scratch {
        final double[] g = new double[12];
        final double[] wb = new double[5];
        final double[] out = new double[4];
        final double[] lk3 = new double[3];
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    /**
     * Stage-1 纯宏观解析潜水面（不调用 {@link MacroHydro}，完全无环，供河网起流基流计算使用）：
     * 写入 {@code out4 = {H_wt, DTW, seepage01, perm01}}。
     */
    public static void sampleMacroInto(double x, double z, double hSurf, double[] out4) {
        Scratch sc = SCRATCH.get();
        evalMacro(x, z, hSurf, false, sc.g, sc.wb, out4);
    }

    /**
     * 完整水文锚定解析潜水面（在 Stage-1 潜水面基础上叠加海平面、常流河与湖泊 Dirichlet 基准水头）：
     * 写入 {@code out4 = {H_wt, DTW, seepage01, perm01}}。
     */
    public static void sampleInto(double x, double z, double hSurf, double[] out4) {
        Scratch sc = SCRATCH.get();
        evalMacro(x, z, hSurf, true, sc.g, sc.wb, out4);
        if (!MacroHydro.isBound()) {
            return;
        }
        double hWt = out4[WT_ELEV];
        double perm = out4[WT_PERM];
        // 渗透率越高，河湖潜水面侧向影响半径 L_hyd 越大（花岗岩紧致 18m → 沉积砂砾/灰岩 56m）
        double lHyd = 18.0 + 38.0 * perm;

        // 1) 常流湿河（非干河床 wash）提供连续侧向水头补给/排水锚点
        double[] pr = MacroHydro.channelProfile(x, z);
        if (pr != null && pr[4] < 0.5 && Double.isFinite(pr[2])) {
            double bankDist = Math.max(0.0, pr[0] - pr[1]);
            if (bankDist <= RIVER_ANCHOR_SPAN) {
                double rivLv = pr[2];
                if (bankDist <= 0.5) {
                    hWt = Math.max(hWt, rivLv);
                } else {
                    double w = Math.exp(-bankDist / lHyd);
                    double target = rivLv - 0.04 * bankDist * (1.15 - 0.55 * perm);
                    if (target > hWt) {
                        hWt = hWt + w * (target - hWt);
                    } else if (bankDist <= 32.0) {
                        // 紧邻下切河谷岸坡发生真实侧向排泄抽降，抑制高河岸虚假沼泽
                        double drainW = 0.65 * Math.exp(-bankDist / Math.max(12.0, 0.55 * lHyd));
                        hWt = hWt + drainW * (rivLv - hWt);
                    }
                }
            }
        }

        // 2) 湿湖岸带提供局部潜水面锚点（基于真实 16m 湿岸距 sampleWetDist <= 72m，退缩咸湖弱化）
        if (MacroHydro.nearestWetLakeInfo(x, z, LAKE_ANCHOR_SPAN, sc.lk3) && Double.isFinite(sc.lk3[1])) {
            double dLk = Math.max(0.0, sc.lk3[0]);
            double lkLv = sc.lk3[1];
            double[] lctx = MacroHydro.lakeShoreContext(x, z, hSurf);
            boolean shrinkingSaline = lctx != null && lctx.length >= 4 && lctx[3] > 0.5;
            double scale = shrinkingSaline ? 0.35 : 1.0;
            double w = scale * Math.exp(-dLk / (0.85 * lHyd));
            double target = lkLv - 0.03 * dLk;
            if (target > hWt) {
                hWt = hWt + w * (target - hWt);
            }
        }

        // 3) 若本身已被河湖水面淹没，潜水面至少与自由水面平齐
        double wl = MacroHydro.waterLevelForBed(x, z, hSurf);
        if (!Double.isNaN(wl) && wl > hWt) {
            hWt = wl;
        }

        hWt = Math.min(hWt, hSurf + 0.25);
        double dtw = hSurf - hWt;
        out4[WT_ELEV] = hWt;
        out4[WT_DTW] = dtw;
        out4[WT_SEEPAGE] = 1.0 - GeoMath.sstep01((dtw - 0.4) / 3.0);
    }

    /** 便捷标量：潜水面标高 H_wt（格）。 */
    public static double waterTableElevation(double x, double z, double hSurf) {
        double[] out = SCRATCH.get().out;
        sampleInto(x, z, hSurf, out);
        return out[WT_ELEV];
    }

    /** 便捷标量：潜水面埋深 DTW = hSurf - H_wt（格）。 */
    public static double depthToWaterTable(double x, double z, double hSurf) {
        double[] out = SCRATCH.get().out;
        sampleInto(x, z, hSurf, out);
        return out[WT_DTW];
    }

    /** 便捷标量：浅层潜水饱和/渗出强度 ∈ [0, 1]。 */
    public static double seepageWeight(double x, double z, double hSurf) {
        double[] out = SCRATCH.get().out;
        sampleInto(x, z, hSurf, out);
        return out[WT_SEEPAGE];
    }

    /**
     * Stage-1 河源地下水基流占总径流份额 ∈ [0.12, 0.40]（取代 {@link ChannelNetwork} 零散 {@code gwPerm}）：
     * 综合含水层渗透性、气候净补给与浅潜水面托举，高渗透灰岩/砂岩或浅潜水面谷地基流份额高，干旱/致密陡岩基流份额低。
     */
    public static double macroBaseflowFraction(double x, double z, double hSurf) {
        double[] out = SCRATCH.get().out;
        sampleMacroInto(x, z, hSurf, out);
        double perm = out[WT_PERM];
        double seep = out[WT_SEEPAGE];
        double dtw = out[WT_DTW];
        double shallowW = 1.0 - GeoMath.sstep01((dtw - 1.0) / 14.0);
        return GeoMath.clamp(0.12 + 0.16 * perm + 0.08 * shallowW + 0.04 * seep, 0.12, 0.40);
    }

    private static void evalMacro(double x, double z, double hSurf, boolean allowHydro,
                                  double[] g, double[] wb, double[] out4) {
        double hRef = Math.max(SEA, hSurf);
        Geology.atInto(x, z, g);
        MacroClimate.waterBalanceMmInto(x, z, hRef, wb);

        double pAnnMm = wb[0];
        double petMm = wb[1];
        double runoffMm = wb[2];
        double t = wb[3];

        // 1) 地质渗透率 K_perm ∈ [0.10, 1.0]（灰岩/碎屑沉积/松散层透水强，花岗岩基底/冻土隔水强）
        double rawPerm = 0.14
            + 0.48 * g[Geology.CARBONATE]
            + 0.28 * g[Geology.SED]
            + 0.16 * g[Geology.SOFT]
            + 0.16 * g[Geology.VOLC]
            - 0.06 * g[Geology.BASEMENT];
        double perm = GeoMath.clamp(rawPerm, 0.12, 1.0);
        // 多年冻土隔水层抑制垂向深渗（寒带平坦低地形成浅层停滞潜水面 -> BOREAL_BOG）
        if (t < -0.5) {
            double permafrostW = GeoMath.sstep01((-0.5 - t) / 5.5);
            perm = Math.max(0.10, perm * (1.0 - 0.55 * permafrostW));
        }

        // 2) 局地排水基准面 H_base（4 向 96m 宏观谷底与海平面下界）
        double hMacro = MacroTerrain.heightMacro(x, z);
        double hMinNb = Math.min(
            Math.min(MacroTerrain.heightMacro(x + BASE_PROBE_SPAN, z),
                     MacroTerrain.heightMacro(x - BASE_PROBE_SPAN, z)),
            Math.min(MacroTerrain.heightMacro(x, z + BASE_PROBE_SPAN),
                     MacroTerrain.heightMacro(x, z - BASE_PROBE_SPAN))
        );
        double hDrainBase = Math.min(Math.min(hSurf, hMacro), hMinNb);
        if (hSurf >= SEA) {
            hDrainBase = Math.max(SEA, hDrainBase);
        } else {
            // 低于海平面的内陆盆地以自身谷底为局地基准面，海洋直接钳至海面
            hDrainBase = Math.min(hSurf, SEA);
        }

        // 3) Haitjema–Mitchell-Bruker 无量纲潜水面比 WTR 与 Dupuit–Forchheimer 潜水面丘
        double dRelief = Math.max(0.0, hSurf - hDrainBase);
        double rechargeMm = Math.max(0.0, runoffMm) * (0.28 + 0.52 * perm);
        // 坡度/起伏越大、导水率越高，潜水面越低平；平坦湿润低透水盆地潜水面直逼地表
        double wtr = (rechargeMm / 260.0) / Math.max(0.16, perm * (0.55 + 0.055 * dRelief));
        double moundFrac = wtr / (1.0 + wtr);

        // 4) 干旱蒸发深降（Fu–Budyko 干燥度 Φ = PET / P > 1.35 时潜水面显著深埋）
        double phi = petMm / Math.max(15.0, pAnnMm);
        double aridDrawdown = 30.0 * GeoMath.sstep01((phi - 1.35) / 2.2) * (0.35 + 0.65 * perm);

        double hWt;
        if (hSurf < SEA && (!allowHydro || !MacroHydro.isBound() || !MacroHydro.inlandSea(x, z))) {
            // 外海海底（或 Stage-1 低于海平面处）：潜水面钳至海平面
            hWt = SEA;
        } else {
            hWt = hDrainBase + moundFrac * dRelief - aridDrawdown;
            // 高海拔极寒冰盖/高山裸岩若高于雪线且干冷，潜水面退回谷底基准
            if (dRelief > 8.0 && perm >= 0.45) {
                // 强岩溶/砂岩台地发生深切疏干
                hWt -= 0.12 * (dRelief - 8.0) * GeoMath.sstep01((perm - 0.45) / 0.40);
            }
            hWt = Math.min(hWt, hSurf + 0.25);
        }

        double dtw = hSurf - hWt;
        out4[WT_ELEV] = hWt;
        out4[WT_DTW] = dtw;
        out4[WT_SEEPAGE] = 1.0 - GeoMath.sstep01((dtw - 0.4) / 3.0);
        out4[WT_PERM] = perm;
    }
}
