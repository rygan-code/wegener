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
 *   <tr><td>小湖</td><td>湖内 0；正起伏离湖边 0–14 格渐起；负起伏按高出湖面 0.5–12 格或离湖边 14–28 格渐起</td><td>—</td></tr>
 *   <tr><td>破火山口底</td><td>口径 1.0–1.3 倍内降到 30%（与 A3 共用 CAL_LO/CAL_HI）</td><td>口径 1.0–1.3 倍内不刻（共用 CAL_LO/CAL_HI）</td></tr>
 *   <tr><td>海</td><td>海岸低地 64–72 渐隐（大断崖 63.5–66）；原在海面上的地面不压到 64 以下</td><td>海面下不刻、离海余量渐隐</td></tr>
 * </table>
 * <p>不在此处的（逐列真实方块级，属装饰阶段）：WegenerChunkGenerator.raiseBanks 垫岸 / 跌水坎 / 瀑布口；Creeks 天然堤与 Oxbows 垫岸（各自水位的局部护堤）。</p>
 */
public final class WaterMask {
    private WaterMask() {}

    // ===== 海 =====

    /** 海岸低地渐隐（起伏层的随机起伏与谷—岭）。 */
    public static double coastFade(double h1) { return MacroErosion.sstep(64, 72, h1); }

    /** 大断崖只避开紧贴海面的一圈（0092：它就立在离岸一两百格的海岸低地上）。 */
    public static double coastFadeEscarp(double h1) { return MacroErosion.sstep(63.5, 66, h1); }

    // ===== 河 =====

    /** 河槽列（与 MacroHydro.waterLevel 的河道分支同口径；A3 不刻）。 */
    static boolean riverWetColumn(double x, double z) {
        double[] prof = MacroHydro.channelProfile(x, z);
        return prof != null && prof[4] < 0.5 && prof[0] <= prof[1] - 1.0;
    }

    /** 0128 A3 大湖渐隐：同海平面 SEA_MODE=1 余量渐隐（湖内 h ≤ lake+0.5 为 0，高出 HEAD=64 格内渐起，不触发 LakeShore 链式求解）。 */
    static double a3LakeFade(double x, double z, double h) {
        double lake = MacroHydro.nearWetLakeLevel(x, z);
        return Double.isNaN(lake) ? 1.0 : MacroErosion.sstep(lake + 0.5, lake + A3Dissection.HEAD, h);
    }

    // ===== 破火山口底（湖相沉积平原）=====

    static final double CAL_LO = 1.0, CAL_HI = 1.3;   // 0128 起伏层（原 0.9–1.2）与 A3（原 1.1–1.4）合一

    /** 破火山口底的保留系数：口径 CAL_LO 倍内 keep、CAL_HI 倍外 1。不在破火山口 → 1。 */
    static double calderaFloor(double x, double z, double keep) {
        double[] ca = MacroTerrain.calderaAt(x, z);
        return ca == null ? 1 : keep + (1 - keep) * MacroErosion.sstep(CAL_LO, CAL_HI, ca[1]);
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
        double vn = MacroHydro.valleyNorm(x, z);
        if (vn < 1) r *= Math.max(MacroErosion.sstep(0.55, 1.0, vn),
            MacroErosion.sstep(12, 70, MacroHydro.riverEdgeDistance(x, z)) * (1 - MacroHydro.fjordness(x, z)));
        if (r != 0) r *= MacroErosion.sstep(2, 12, Creeks.edgeDistance(x, z, 12, false));
        if (r != 0) r *= calderaFloor(x, z, 0.3);
        if (r == 0) return 0;
        double[] pn = Ponds.near(x, z);
        if (pn != null) {
            if (pn[0] < 1) return 0;
            double de = (pn[0] - 1) * pn[2];
            if (r > 0) r *= MacroErosion.sstep(0, 14, de);
            else r *= Math.max(MacroErosion.sstep(pn[1] + 0.5, pn[1] + 12, h), MacroErosion.sstep(14, 28, de));
        }
        if (r < 0) {
            double lake = MacroHydro.nearWetLakeLevel(x, z);
            if (!Double.isNaN(lake)) r *= MacroErosion.sstep(lake + 0.5, lake + 12, h);
            if (r < 0) {
                double[] c = Creeks.at(x, z);
                if (c[0] != Double.MAX_VALUE && !Double.isNaN(c[2])) {
                    double w = MacroErosion.sstep(40, 25, c[0] - c[1]);
                    if (w > 0) {
                        double lim = Math.min(0, c[2] + 1.0 - h);
                        if (r < lim) r = r + (lim - r) * w;
                    }
                }
            }
        }
        if (r > 0 && !Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) return 0;
        return r;
    }
}
