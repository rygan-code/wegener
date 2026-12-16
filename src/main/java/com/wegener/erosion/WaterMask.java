package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;

/**
 * 0115 近水掩膜：各层"离水多远、要不要渐隐/保护"的规则集中在这里（原散在 MacroErosion.withRelief、A3Dissection、Relief.parts）。
 * 本步只搬家、行为逐位不变；以后改近水规则只改这里，各层共用一套口径。
 *
 * <p>水体类别与规则一览（数值为 0115 时的取值）：</p>
 * <table>
 *   <tr><th>水体</th><th>起伏层（withRelief）</th><th>A3 解剖</th></tr>
 *   <tr><td>大河</td><td>谷内归一距离 0.55–1 渐起，或离槽边 12–70 格渐起（取大者；峡湾谷底不用后者）</td><td>河槽列不刻 + 湿节点渐隐</td></tr>
 *   <tr><td>大湖</td><td>湖面上正起伏 0；负起伏按高出湖面 0.5–12 格渐起</td><td>高出湖面 0.5–64 格余量渐隐（湖内 ≤ 湖面+0.5 不刻）</td></tr>
 *   <tr><td>小溪</td><td>离水边 2–12 格渐起；负起伏不把岸压到溪面 +1 以下（槽边 25 格内全保护、25–40 渐弱）</td><td>—</td></tr>
 *   <tr><td>小湖</td><td>湖内 0；正起伏离湖边 0–32 格渐起；负起伏按高出湖面 0.5–12 格或离湖边 18–36 格渐起</td><td>—</td></tr>
 *   <tr><td>破火山口底</td><td>口径 1.0–1.3 倍内降到 30%（与 A3 共用 CAL_LO/CAL_HI）</td><td>口径 1.0–1.3 倍内不刻（共用 CAL_LO/CAL_HI）</td></tr>
 *   <tr><td>海</td><td>海岸低地 64–72 渐隐（大断崖 63.5–66）；原在海面上的地面不压到 64 以下</td><td>海面下不刻、离海余量渐隐</td></tr>
 * </table>
 * <p><b>刻槽/装饰阶段局部护堤契约（明确留在各自模块与装饰阶段，不迁入本掩膜）</b>：
 * ① {@code Creeks.carve} 天然堤（{@code LEVEE_W=2.5, LEVEE_H=0.6}，仅在陆上非 Cliff/Water 处依溪水位抬升）；
 * ② {@code Oxbows.carve} 牛轭湖外缘余弦平滑低堤（{@code LEVEE_W=8.0} 格内垫至 {@code lv+0.65}，依赖叠加前最终面与自身弧带水位）；
 * ③ {@code WegenerChunkGenerator.raiseBanks} 区块级托底 / 跌水坎 / 垫岸（读四邻实际含水与实心方块）。三者均强依赖自身局地水位或终稿方块邻接，留在原处为既定统一规范。</p>
 */
public final class WaterMask {
    private WaterMask() {}

    // ===== 海 =====

    /** 海岸低地渐隐（起伏层的随机起伏与谷—岭）。 */
    public static double coastFade(double h1) { return MacroErosion.sstep(64, 80, h1); }

    /** 大断崖避开近海低地（13.5 格平缓渐起，与 coastFade 对齐并匹配 GE_H=40，防微弱岸坡放大成单格陡墙）。 */
    public static double coastFadeEscarp(double h1) { return MacroErosion.sstep(63.5, 77.0, h1); }

    /** 深内陆非临海低地安全权重（0=真临海/水面/海湾，1=远离海洋的稳定内陆低地 h >= 63.15）。 */
    public static double inlandLowlandFade(double x, double z, double h1) {
        if (h1 <= 62.90) return 0.0;
        double hW = MacroErosion.sstep(62.90, 63.15, h1);
        double os = MacroHydro.openSeaFade(x, z);
        if (os >= 0.999) return 0.0;
        double cont = com.wegener.climate.MacroClimate.continentality(x, z);
        return hW * (1.0 - os) * MacroErosion.sstep(0.28, 0.55, cont);
    }

    /** 深内陆平缓低盆地安全权重（0=开阔海/水下，1=远离外海的 h ∈ (62.05, 63.15) 陆地，在 62.85..63.15 与 inlandLowlandFade 互补衔接）。 */
    public static double inlandFlatBasinFade(double x, double z, double h1) {
        if (h1 <= 62.05 || h1 >= 63.15) return 0.0;
        double hW = MacroErosion.sstep(62.05, 62.25, h1) * (1.0 - MacroErosion.sstep(62.85, 63.15, h1));
        double os = MacroHydro.openSeaFade(x, z);
        if (os >= 0.999) return 0.0;
        double cont = com.wegener.climate.MacroClimate.continentality(x, z);
        return hW * (1.0 - os) * MacroErosion.sstep(0.32, 0.58, cont);
    }

    /** 起伏层低地总入场权重：真临海按 coastFade(64..72)，深内陆沉积盆地按 inlandLowlandFade 解耦。 */
    public static double inlandReliefFade(double x, double z, double h1) {
        double fc = coastFade(h1);
        if (fc >= 1.0 || h1 <= 62.90) return fc;
        return Math.max(fc, inlandLowlandFade(x, z, h1));
    }

    // ===== 河 =====

    /** 河槽列（与 MacroHydro.waterLevel 的河道分支同口径；A3 不刻）。 */
    static boolean riverWetColumn(double x, double z) {
        return MacroHydro.isRiverWetColumn(x, z);
    }

    /** 0128 A3 大湖渐隐：随距湿湖格连续距离平滑衰减（d≥448 渐隐为 1.0），消灭 512 边界台阶。 */
    static double a3LakeFade(double x, double z, double h) {
        return MacroHydro.lakeProtectFade(x, z, h, A3Dissection.HEAD);
    }

    private static double lakeReliefFade(double x, double z, double h) {
        double lp = MacroHydro.lakeProtectFade(x, z, h, 16.0);
        if (lp <= 0) return 0;
        return Math.min(lp, MacroHydro.lakeShoreFade(x, z, h, 15.5));
    }

    /**
     * 0131 构造陡坎层（断层崖、克拉通陡崖、大断崖）近水掩膜：避免后置构造抬升在河道/湖泊内成坝，
     * 或在破火山口底/海面附近突兀截断；不依赖 Creeks / Ponds（二者运行于构造层之后）。
     */
    public static double tectonicFade(double x, double z, double h) {
        if (h <= 63.5) return 0;
        double f = calderaFloor(x, z, 0.3);
        if (f <= 0) return 0;
        double lp = lakeReliefFade(x, z, h);
        if (lp <= 0) return 0;
        return f * lp * MacroHydro.riverReliefFade(x, z);
    }

    // ===== 破火山口底（湖相沉积平原）=====

    static final double CAL_LO = 1.0, CAL_HI = 1.3;   // 0128 起伏层（原 0.9–1.2）与 A3（原 1.1–1.4）合一

    /** 破火山口底的保留系数：口径 CAL_LO 倍内 keep、CAL_HI 倍外 1。不在破火山口 → 1。 */
    static double calderaFloor(double x, double z, double keep) {
        return MacroTerrain.calderaFloorFade(x, z, CAL_LO, CAL_HI, keep);
    }

    /** 活/年轻火山锥（vo[4] <= 1.5 且非破火山口）避让起伏叠加，与 A3Dissection / Relief.tectonic / MacroHydro.carve 口径对齐。 */
    static double youngVolcanoConeFade(double x, double z) {
        return MacroTerrain.youngVolcanoFade(x, z, 0.65, 1.15, false);
    }

    /** 细粒度 Relief 火山坡面渐隐：保护火口与上锥核心（q <= 0.25 为 0），中下坡（0.25..1.08）平滑释放微起伏以消除塑料光滑感。 */
    static double youngVolcanoReliefFade(double x, double z) {
        double fCore = MacroTerrain.youngVolcanoFade(x, z, 0.25, 0.62, false);
        double fOuter = MacroTerrain.youngVolcanoFade(x, z, 0.62, 1.08, false);
        return 0.50 * fCore + 0.50 * fOuter;
    }

    // ===== 起伏层 =====

    /**
     * 起伏量 r（已按海面下限钳过）经近水掩膜后的值；h = 无起伏面。
     * 0084 河谷内渐隐：谷半宽 0.55 倍内 0、谷边缘全幅——原按 1–2 倍渐起，但河段在谷外查不到，渐起段从未生效，起伏在谷边缘 0→全幅跳变。
     * 0086 另按到河槽边的绝对距离渐起（12 格内 0、70 格外全幅），取两者大者：宽谷（半宽 ~400）原按比例把河两侧 200 多格的起伏全抹掉。
     * 0112 峡湾（冰川 U 谷）谷底整片不加起伏（W4 峡湾 U 谷平底占比）。
     * 0084 溪旁按连续距离渐隐（离水边 2 格内 0、12 格外全幅）；0090 只按有水小溪（干沟无水不渐隐，否则负起伏区里干沟成凸起直岭）。
     * 0090 破火山口底起伏降到 30%。
     * 0084 小湖按到湖边的实际距离渐起（14 格）；0081b 负起伏按"高出湖面多少"连续缩小（地面不低于湖面、处处连续）。
     * 0091 负起伏不把溪岸压到溪水面 +1 以下（溪水位按无起伏面定，起伏层后叠——岸地被压低时成堤上悬空溪）。
     */
    static double relief(double x, double z, double h, double r) {
        if (r == 0) return 0;
        double riverFade = MacroHydro.riverReliefFade(x, z);
        if (riverFade <= 0) return 0;
        double creekDist = Creeks.edgeDistance(x, z, 84, false);
        return relief(x, z, h, r, riverFade, creekDist);
    }

    static double relief(double x, double z, double h, double r, double riverFade, double creekDist) {
        if (r == 0) return 0;
        r *= riverFade;
        if (r != 0) {
            double baseSpan = Math.max(18.0, Math.min(72.0, Math.abs(r) * 2.2));
            double mtnSpan = Math.max(24.0, Math.min(76.0, Math.abs(r) * 3.4));
            double creekSpan = baseSpan + (mtnSpan - baseSpan) * MacroErosion.sstep(140.0, 180.0, h);
            r *= MacroErosion.sstep(6.0, 6.0 + creekSpan, creekDist);
        }
        if (r != 0) r *= calderaFloor(x, z, 0.3);
        if (r != 0) r *= youngVolcanoReliefFade(x, z);
        if (r != 0) r = GreatMarshes.applyReliefMask(x, z, h, r);
        if (r == 0) return 0;
        r *= Ponds.reliefFactor(x, z, h, r > 0);
        if (r == 0) return 0;
        r *= GlacialPiedmontLakes.reliefFactor(x, z, h, r > 0);
        if (r == 0) return 0;
        if (r < 0) {
            double lp12 = MacroHydro.lakeProtectFade(x, z, h, 12.0);
            double ls12 = MacroHydro.lakeShoreFade(x, z, h, 12.0);
            r *= lp12 * ls12;
            double[] pn = Ponds.nearWithin(x, z, 13.0);
            if (pn != null) {
                double de = (pn[0] - 1.0) * pn[2];
                if (de < 36.0) {
                    double wP = 1.0 - MacroErosion.sstep(18.0, 36.0, de);
                    double limP = Math.min(0.0, pn[1] + 0.5 - h);
                    if (r < limP) r = r + (limP - r) * wP;
                }
            }
            double gpLv = GlacialPiedmontLakes.rimLevelAt(x, z);
            if (!Double.isNaN(gpLv)) {
                double limGp = Math.min(0.0, gpLv + 0.5 - h);
                if (r < limGp) r = limGp;
            }
            double nwl = MacroHydro.nearWetLakeLevel(x, z);
            if (!Double.isNaN(nwl)) {
                double wL = 1.0 - Math.min(lp12, ls12);
                if (wL > 1e-4) {
                    double limL = Math.min(0.0, nwl + 0.5 - h);
                    if (r < limL) r = r + (limL - r) * wL;
                }
            }
            if (r < 0) {
                double[] c = Creeks.at(x, z);
                if (c[0] != Double.MAX_VALUE && !Double.isNaN(c[2])) {
                    double w = MacroErosion.sstep(22, 10, c[0] - c[1]);
                    if (w > 0) {
                        double sInc = c.length > 5 ? c[5] : 0.0;
                        double lim = Math.min(0, c[2] + 0.30 + 0.90 * sInc - h);
                        if (r < lim) r = r + (lim - r) * w;
                    }
                }
            }
        } else {
            r *= lakeReliefFade(x, z, h);
        }
        return r;
    }
}
