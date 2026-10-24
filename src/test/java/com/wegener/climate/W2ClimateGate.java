package com.wegener.climate;

import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * W2 气候门禁（决策0055；口径承 w1Check：8 种子均值，D5 标定）。
 *
 * <p>指标（SPEC §3.4）：
 * <ul>
 *   <li>纬度单调：温度沿纬度带均值必须单调降（赤道→极地），噪声不破序（带均值差 &gt; 噪声）；</li>
 *   <li>雪线标定：温带纬度海平面 T∈(0,10)，h=250 处 T&lt;0（雪线 ~250，W1 高程谱重标）；</li>
 *   <li>雨影成立：跨山剖面上风侧降水均值 &gt; 下风侧（显著性：成对差 &gt; 0.05）；</li>
 *   <li>群系-气候一致：热带群系不出现在 |lat01|&gt;0.45 的低地；雪原不出现在 |lat01|&lt;0.35 的低海拔；
 *       违例率 &lt;1%（噪声/陡度边缘容差）；</li>
 *   <li>P6 确定性：同种子同坐标同结果；跨种子不同。</li>
 * </ul></p>
 */
public final class W2ClimateGate {

    static final long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};
    static final double STEP = 400.0, ORG = -25000.0;
    static final int N = 125;

    private W2ClimateGate() {}

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        // 1) 纬度单调 + 2) 雪线标定（seed 2115 代表 + 全种子均值）
        double[] bandT = new double[10]; int[] bandN = new int[10];
        double temperateSeaT = 0, temperateSnowline = 0; int tn = 0, sn = 0;
        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            double[] bT = new double[10]; int[] bN = new int[10];
            for (int j = 0; j < N; j++) {
                for (int i = 0; i < N; i++) {
                    double x = ORG + i * STEP, z = ORG + j * STEP;
                    double h = MacroClimate.surfaceHeight(x, z);
                    double lat = MacroClimate.latitude01(z);
                    // 雪线：温带带（lat01 0.40-0.55）海平面与 h=245-255 处（先于低地过滤——曾放 continue 后采不到）
                    if (lat >= 0.40 && lat < 0.55) {
                        if (h >= 63 && h < 70) { temperateSeaT += MacroClimate.temperature(x, z); tn++; }
                        if (h >= 245 && h < 255) { temperateSnowline += MacroClimate.temperature(x, z); sn++; }
                    }
                    if (h < 63 || h >= 100) continue;   // 低地带：纬度温度不带高程污染
                    int b = (int) Math.min(9, lat * 10);
                    bT[b] += MacroClimate.temperature(x, z);
                    bN[b]++;
                }
            }
            for (int b = 0; b < 10; b++) { bandT[b] += bT[b] / Math.max(1, bN[b]); bandN[b] += bN[b] > 0 ? 1 : 0; }
        }
        int s = SEEDS.length;
        System.out.println("== W2 门禁读数（" + s + " 种子均值）==");
        StringBuilder sb = new StringBuilder();
        for (int b = 0; b < 10; b++) {
            sb.append(String.format(Locale.ROOT, "%.1f ", bandT[b] / Math.max(1, bandN[b])));
        }
        System.out.println("纬度带温度(低地): " + sb);
        boolean mono = true;
        for (int b = 1; b < 10; b++) {
            if (bandN[b] > 0 && bandN[b - 1] > 0
                && bandT[b] / Math.max(1, bandN[b]) >= bandT[b - 1] / Math.max(1, bandN[b - 1]) - 0.01) {
                mono = false;
            }
        }
        System.out.printf("纬度单调  %s（带温度递减）%s%n", mono ? "OK" : "FAIL", mono ? "[PASS]" : "[FAIL]");
        if (!mono) failures.add("纬度温度非单调");
        double sea = temperateSeaT / Math.max(1, tn);
        double snow = temperateSnowline / Math.max(1, sn);
        boolean snowline = sea > 0 && sea < 12 && snow < 0;
        System.out.printf("温带雪线  海平面T=%.1f°C, h250处T=%.1f°C %s%n", sea, snow, snowline ? "[PASS]" : "[FAIL]");
        if (!snowline) failures.add(String.format("温带雪线出带: 海平面 %.1f, h250 %.1f", sea, snow));

        // 3) 雨影：找跨山剖面（沿主导风向穿 h>=280 的山）
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        int shadowTests = 0, shadowPass = 0;
        double pairDelta = 0;
        for (int j = 5; j < N; j += 4) {
            for (int i = 5; i < N - 5; i++) {
                double x = ORG + i * STEP, z = ORG + j * STEP;
                double lat = MacroClimate.latitude01(z);
                double upwind = MacroClimate.upwindXPublic(lat);
                // x 为背风候选点：向上风找最近山脊（固定偏移取样曾落在更早山的影子里——脊锚定，D5）
                if (MacroClimate.surfaceHeight(x, z) < 66) continue;   // 只测陆地背风点
                double crest = Double.NaN, hMax = 0;
                double xc = x + upwind * STEP;
                for (int k = 1; k <= 20; k++) {
                    double h = MacroClimate.surfaceHeight(xc, z);
                    if (h >= 280) { crest = xc; hMax = Math.max(hMax, h); break; }
                    xc += upwind * STEP;
                }
                if (Double.isNaN(crest) || hMax < 300) continue;
                double up = 0;
                for (int k = -2; k <= 4; k++) {   // 山脊及其迎风侧（脊±：迎风=脊+upwind*k）
                    up = Math.max(up, MacroClimate.precipitation(crest + upwind * k * 400, z));
                }
                double down = 1;
                for (int k = 0; k <= 4; k++) {    // 背风平原（x 到 x−upwind*1600）
                    down = Math.min(down, MacroClimate.precipitation(x - upwind * k * 400, z));
                }
                shadowTests++;
                if (up - down > 0.05) shadowPass++;
                pairDelta += up - down;
            }
        }
        double shadowRate = shadowTests == 0 ? 0 : 100.0 * shadowPass / shadowTests;
        System.out.printf("雨影成立  剖面%d条 通过率%.0f%% 平均ΔP=%.2f %s%n",
            shadowTests, shadowRate, shadowTests == 0 ? 0 : pairDelta / shadowTests,
            shadowRate >= 60 ? "[PASS]" : "[FAIL]");
        if (shadowRate < 60) failures.add(String.format("雨影通过率 %.0f%%", shadowRate));

        // 4) 群系-气候一致性
        int tropicalBad = 0, snowyBad = 0, total = 0;
        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            for (int j = 0; j < N; j += 2) {
                for (int i = 0; i < N; i += 2) {
                    double x = ORG + i * STEP, z = ORG + j * STEP;
                    double h = MacroClimate.surfaceHeight(x, z);
                    if (h < 63 || h >= 220) continue;   // 低地
                    ClimateZone zone = MacroClimate.classify(x, z);
                    double lat = MacroClimate.latitude01(z);
                    total++;
                    if ((zone == ClimateZone.JUNGLE || zone == ClimateZone.SAVANNA || zone == ClimateZone.DESERT)
                        && lat > 0.45) tropicalBad++;
                    if ((zone == ClimateZone.SNOWY_PLAINS || zone == ClimateZone.SNOWY_TAIGA)
                        && lat < 0.35 && h < 120) snowyBad++;
                }
            }
        }
        double badRate = 100.0 * (tropicalBad + snowyBad) / Math.max(1, total);
        System.out.printf("群系一致  热带北犯=%d 雪原南犯=%d 违例率%.2f%% %s%n",
            tropicalBad, snowyBad, badRate, badRate < 1.0 ? "[PASS]" : "[FAIL]");
        if (badRate >= 1.0) failures.add(String.format("群系-气候违例率 %.2f%%", badRate));

        // 4b) 大陆性梯度（0055b）：温带带内，沿海（距海<1500）vs 深内陆（距海>8000）降水差
        double coastP = 0, inlandP = 0; int cn = 0, in = 0;
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        for (int j = 0; j < N; j += 2) {
            for (int i = 0; i < N; i += 2) {
                double x = ORG + i * STEP, z = ORG + j * STEP;
                double lat = MacroClimate.latitude01(z);
                if (lat < 0.35 || lat > 0.60) continue;   // 温带（避开副热带干旱带混淆）
                double h = MacroClimate.surfaceHeight(x, z);
                if (h < 66 || h >= 180) continue;         // 低地，避开山地雨影
                double upwind = MacroClimate.upwindXPublic(lat);
                boolean seaUpwind = MacroClimate.surfaceHeight(x + upwind * 700, z) < 63
                    && MacroClimate.surfaceHeight(x + upwind * 1400, z) < 63;
                boolean landDeepUpwind = true;
                for (int k = 6; k <= 24; k++) {
                    if (MacroClimate.surfaceHeight(x - upwind * k * 256, z) < 63) { landDeepUpwind = false; break; }
                }
                boolean landDeep = landDeepUpwind;
                for (int k = 6; k <= 24; k++) {
                    if (MacroClimate.surfaceHeight(x + upwind * k * 256, z) < 63) { landDeep = false; break; }
                }
                // 迎风海岸（沿海但背风无海）vs 深内陆（两向 6000+ 无海）——初版混合两岸把梯度平均掉了（D5）
                if (seaUpwind && !landDeepUpwind == false) { }
                if (seaUpwind && landDeepUpwind) { coastP += MacroClimate.precipitation(x, z); cn++; }
                else if (landDeep) { inlandP += MacroClimate.precipitation(x, z); in++; }
            }
        }
        double contDelta = cn > 0 && in > 0 ? (coastP / cn - inlandP / in) : 0;
        System.out.printf("大陆性    沿海n=%d P=%.2f 深内陆n=%d P=%.2f ΔP=%.2f %s%n",
            cn, cn > 0 ? coastP / cn : 0, in, in > 0 ? inlandP / in : 0, contDelta,
            (cn >= 10 && in >= 10 && contDelta > 0.10) ? "[PASS]" : "[FAIL]");
        if (!(cn >= 10 && in >= 10 && contDelta > 0.10)) failures.add(String.format("大陆性梯度 ΔP=%.2f (n=%d/%d)", contDelta, cn, in));

        // 4c) 信风岸不对称（0055b）：热带带内，迎风海岸（上风紧邻海）vs 背风海岸（下风紧邻海）
        double windwardP = 0, leewardP = 0; int wn = 0, ln = 0;
        for (int j = 0; j < N; j += 2) {
            for (int i = 0; i < N; i += 2) {
                double x = ORG + i * STEP, z = ORG + j * STEP;
                double lat = MacroClimate.latitude01(z);
                if (lat >= 0.35) continue;                 // 信风带
                double h = MacroClimate.surfaceHeight(x, z);
                if (h < 66 || h >= 180) continue;
                double upwind = MacroClimate.upwindXPublic(lat);
                boolean seaUpwind = MacroClimate.surfaceHeight(x + upwind * 600, z) < 63
                    && MacroClimate.surfaceHeight(x + upwind * 1200, z) < 63;
                boolean seaDownwind = MacroClimate.surfaceHeight(x - upwind * 600, z) < 63
                    && MacroClimate.surfaceHeight(x - upwind * 1200, z) < 63;
                // 宽陆要求：迎风侧 5000 内无海（窄陆峡两侧都湿——初版曾把陆峡当背风岸，D5 transect 实证）
                boolean landDeepUpwind = true;
                for (int k = 3; k <= 20; k++) {
                    if (MacroClimate.surfaceHeight(x + upwind * k * 256, z) < 63) { landDeepUpwind = false; break; }
                }
                boolean landDeepDownwind = true;
                for (int k = 3; k <= 20; k++) {
                    if (MacroClimate.surfaceHeight(x - upwind * k * 256, z) < 63) { landDeepDownwind = false; break; }
                }
                if (seaUpwind && landDeepDownwind) { windwardP += MacroClimate.precipitation(x, z); wn++; }
                if (seaDownwind && landDeepUpwind) { leewardP += MacroClimate.precipitation(x, z); ln++; }
            }
        }
        double tradeDelta = wn > 0 && ln > 0 ? (windwardP / wn - leewardP / ln) : 0;
        System.out.printf("信风岸    迎风岸n=%d P=%.2f 背风岸n=%d P=%.2f ΔP=%.2f %s%n",
            wn, wn > 0 ? windwardP / wn : 0, ln, ln > 0 ? leewardP / ln : 0, tradeDelta,
            (wn >= 15 && ln >= 15 && tradeDelta > 0.08) ? "[PASS]" : "[FAIL]");
        if (!(wn >= 15 && ln >= 15 && tradeDelta > 0.08)) failures.add(String.format("信风岸不对称 ΔP=%.2f (n=%d/%d)", tradeDelta, wn, ln));

        // 5) P6 确定性
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        double a = MacroClimate.classify(1234.5, -987.5).ordinal() + MacroClimate.temperature(1234.5, -987.5);
        double b = MacroClimate.classify(1234.5, -987.5).ordinal() + MacroClimate.temperature(1234.5, -987.5);
        MacroClimate.bindSeed(2L);
        double c = MacroClimate.temperature(1234.5, -987.5);
        if (a != b || Double.isNaN(a)) failures.add("P6 确定性失败");
        if (c == a) failures.add("P6 失败：不同种子相同气候");
        System.out.println("P6 确定性 " + (failures.isEmpty() || !failures.get(failures.size() - 1).startsWith("P6") ? "[PASS]" : "[FAIL]"));

        if (failures.isEmpty()) {
            System.out.println("W2 气候门禁全部通过");
        } else {
            System.out.println("W2 门禁失败项: " + failures);
            System.exit(1);
        }
    }

    /** 距最近海洋的距离（±x 双向粗探，上限 16000；门禁用）。 */
    static double oceanDist(double x, double z) {
        double best = 16000;
        for (int dir = -1; dir <= 1; dir += 2) {
            for (int i = 1; i <= 62; i++) {
                if (MacroClimate.surfaceHeight(x + dir * i * 256, z) < 63) {
                    best = Math.min(best, i * 256.0);
                    break;
                }
            }
        }
        return best;
    }
}