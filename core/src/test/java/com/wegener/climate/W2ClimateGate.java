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
 *   <li>雪线标定：温带纬度海平面 T∈(0,14)，h=195 处 T&lt;−7.5+2.6（0114 1 格 = 22 m：温带雪线 ~2.9 km ≈ y195，年均 ~−7.5 °C；原 h=250 处 T&lt;0）；</li>
 *   <li>雨影成立：跨山剖面上风侧降水均值 &gt; 下风侧（显著性：成对差 &gt; 0.05）；</li>
 *   <li>群系-气候一致：热带群系不出现在 |lat01|&gt;0.45 的低地；雪原不出现在 |lat01|&lt;0.35 的低海拔；
 *       违例率 &lt;1%（噪声/陡度边缘容差）；</li>
 *   <li>P6 确定性：同种子同坐标同结果；跨种子不同。</li>
 * </ul></p>
 */
public final class W2ClimateGate {
    static final double SNOW_LINE_T = -7.5;   // 0114 温带雪线校验基准 −7.5 °C；ClimateZone.SNOW_T 积雪线为 −8.5 °C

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
            MacroClimate.bindSeed(seed); com.wegener.hydro.MacroHydro.bindSeed(seed); com.wegener.erosion.MacroErosion.bindSeed(seed);   // 0080t：群系分类在海岸用实际地形（侵蚀层）
            double[] bT = new double[10]; int[] bN = new int[10];
            for (int j = 0; j < N; j++) {
                for (int i = 0; i < N; i++) {
                    double x = ORG + i * STEP, z = ORG + j * STEP;
                    double h = MacroClimate.surfaceHeight(x, z);
                    double lat = MacroClimate.latitude01(z);
                    double geoLat = MacroClimate.geoLatitudeDeg(z);
                    // 雪线：温带带（等效地理纬度 40–55°）海平面与 h=190-200 处（0114）（先于低地过滤——曾放 continue 后采不到）
                    if (geoLat >= 40.0 && geoLat < 55.0) {
                        if (h >= 63 && h < 70) { temperateSeaT += MacroClimate.temperature(x, z); tn++; }
                        if (h >= 190 && h < 200) { temperateSnowline += MacroClimate.temperature(x, z); sn++; }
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
        boolean snowline = sea > 0 && sea < 14 && snow < SNOW_LINE_T + 2.6;   // 0114 22 m/格重标：温带雪线 ~y195（年均 ~−7.5 °C）   // 0063g 重标 2→2.6：盆地地板改变温带低地样本群（海平面 T 10.6→11.3，lapse 不变 0.051/格——纯采样位移，D5）
        System.out.printf("温带雪线  海平面T=%.1f°C, h195处T=%.1f°C（须 <%.1f）%s%n", sea, snow, SNOW_LINE_T + 2.6, snowline ? "[PASS]" : "[FAIL]");
        if (!snowline) failures.add(String.format("温带雪线出带: 海平面 %.1f, h195 %.1f", sea, snow));

        // 3) 雨影：找跨山剖面（沿主导风向穿 h>=200 的山；0069 门槛按新地形尺度重推）
        // 0063g 改多种子聚合（2115 单种子 n=35 曾在布局运气内翻带 57%<60——与 0056b 大陆性同因同修）
        int shadowTests = 0, shadowPass = 0;
        double pairDelta = 0;
        for (long shadowSeed : new long[]{2115L, 7L, 42L}) {
        MacroTerrain.bindSeed(shadowSeed);
        MacroClimate.bindSeed(shadowSeed); com.wegener.hydro.MacroHydro.bindSeed(shadowSeed); com.wegener.erosion.MacroErosion.bindSeed(shadowSeed);   // 0080t：群系分类在海岸用实际地形（侵蚀层）
        for (int j = 5; j < N; j += 4) {
            for (int i = 5; i < N - 5; i++) {
                double x = ORG + i * STEP, z = ORG + j * STEP;
                double lat = MacroClimate.latitude01(z);
                // 0081a（决策0073 §三.1）：迎风方向按生产同款的连续风场——原 1D 硬切换（lat 0.375/0.625）在风向转换带里与生产风场不符；
                // 风以经向为主（东西分量 <0.7）的行不测（沿 x 的剖面不顺风）
                double[] wv = MacroClimate.windUpwind(lat);
                if (Math.abs(wv[0]) < 0.7) continue;
                double upwind = Math.signum(wv[0]);
                // x 为背风候选点：向上风找最近山脊（固定偏移取样曾落在更早山的影子里——脊锚定，D5）
                if (MacroClimate.surfaceHeight(x, z) < 66) continue;   // 只测陆地背风点
                double crest = Double.NaN, hMax = 0;
                double xc = x + upwind * STEP;
                for (int k = 1; k <= 20; k++) {
                    double h = MacroClimate.surfaceHeight(xc, z);
                    if (h >= 200) { crest = xc; hMax = Math.max(hMax, h); break; }   // 0069：280→200（造山幅度压到钳制以下后按新地形尺度重推）
                    xc += upwind * STEP;
                }
                if (Double.isNaN(crest) || hMax < 220) continue;   // 0069：300→220（同上，与新地形尺度对齐）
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
        }
        double shadowRate = shadowTests == 0 ? 0 : 100.0 * shadowPass / shadowTests;
        System.out.printf("雨影成立  剖面%d条 通过率%.0f%% 平均ΔP=%.2f %s%n",
            shadowTests, shadowRate, shadowTests == 0 ? 0 : pairDelta / shadowTests,
            shadowRate >= 60 ? "[PASS]" : "[FAIL]");
        if (shadowRate < 60) failures.add(String.format("雨影通过率 %.0f%%", shadowRate));

        // 4) 群系-气候一致性（同步累积 8 种子全区系调色板统计，避免重复采样浪费时间）
        int tropicalBad = 0, snowyBad = 0, total = 0;
        var seen = new java.util.HashSet<ClimateZone>();
        int caveLush = 0, caveDrip = 0, caveDeep = 0;
        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed); com.wegener.hydro.MacroHydro.bindSeed(seed); com.wegener.erosion.MacroErosion.bindSeed(seed);   // 0080t：群系分类在海岸用实际地形（侵蚀层）
            for (int j = 0; j < N; j += 2) {
                for (int i = 0; i < N; i += 2) {
                    double x = ORG + i * STEP, z = ORG + j * STEP;
                    ClimateZone zone = MacroClimate.classify(x, z);
                    seen.add(zone);
                    int[] cs = MacroClimate.caveSpec(x, z);
                    if (cs[0] == 1) caveLush++;
                    else if (cs[0] == 2) caveDrip++;
                    if (cs[2] > Integer.MIN_VALUE) caveDeep++;
                    double h = MacroClimate.surfaceHeight(x, z);
                    if (h < 63 || h >= 220) continue;   // 低地
                    double geoLat = MacroClimate.geoLatitudeDeg(z);
                    total++;
                    if ((zone == ClimateZone.JUNGLE || zone == ClimateZone.SAVANNA || zone == ClimateZone.DESERT
                        || zone == ClimateZone.BAMBOO_JUNGLE || zone == ClimateZone.SPARSE_JUNGLE
                        || zone == ClimateZone.SAVANNA_PLATEAU || zone == ClimateZone.WINDSWEPT_SAVANNA
                        || zone == ClimateZone.BADLANDS || zone == ClimateZone.ERODED_BADLANDS
                        || zone == ClimateZone.WOODED_BADLANDS || zone == ClimateZone.MANGROVE_SWAMP)
                        && geoLat > 40.5) tropicalBad++;
                    if ((zone == ClimateZone.SNOWY_PLAINS || zone == ClimateZone.SNOWY_TAIGA || zone == ClimateZone.ICE_SPIKES
                        || zone == ClimateZone.TUNDRA || zone == ClimateZone.FOREST_TUNDRA || zone == ClimateZone.PERIGLACIAL_BARRENS)
                        && geoLat < 31.5 && h < 120) snowyBad++;
                }
            }
        }
        double badRate = 100.0 * (tropicalBad + snowyBad) / Math.max(1, total);
        System.out.printf("群系一致  热带北犯=%d 雪原南犯=%d 违例率%.2f%% %s%n",
            tropicalBad, snowyBad, badRate, badRate < 1.0 ? "[PASS]" : "[FAIL]");
        if (badRate >= 1.0) failures.add(String.format("群系-气候违例率 %.2f%%", badRate));

        // 4b/4c 大陆性与信风（0055c 口径：整块宽陆的迎风端 vs 背风端——岸线混合带的点采样被插值钝化，D5）
        double tempWind = 0, tempLee = 0; int tn2 = 0, ln2 = 0;
        double tropWind = 0, tropLee = 0; int tn3 = 0, ln3 = 0;
        long[] CONT_SEEDS = {2115L, 7L, 42L};   // 006b：宽陆指标多种子聚合（单种子 n=4 曾在采样噪声内翻负）
        for (long contSeed : CONT_SEEDS) {
        MacroTerrain.bindSeed(contSeed);
        MacroClimate.bindSeed(contSeed); com.wegener.hydro.MacroHydro.bindSeed(contSeed); com.wegener.erosion.MacroErosion.bindSeed(contSeed);   // 0080t：群系分类在海岸用实际地形（侵蚀层）
        for (int j = 2; j < N - 2; j += 2) {
            double z = ORG + j * STEP;
            double lat = MacroClimate.latitude01(z);
            double geoLat = MacroClimate.geoLatitudeDeg(z);
            // 0081a（决策0073 §三.1）：同上——生产同款风场，经向风为主的行不测
            double[] wv = MacroClimate.windUpwind(lat);
            if (Math.abs(wv[0]) < 0.7) continue;
            double upwind = Math.signum(wv[0]);
            int run = 0;
            for (int i = 0; i < N; i++) {
                double x = ORG + i * STEP;
                // 0088 用户批准改口径：海岸到海岸的宽陆（两端都是海，不再按高度 180 截断）。0087 山加高后旧口径（66–180 的连续陆地段）
                // 被高山中途截断，"背风端"成了山脚迎风坡（地形抬升降水反而多）→ 21→18 样本、正向率 62→56%；
                // 海岸到海岸口径改前改后都是 12 样本 66%（降水模型未变）。门槛（≥10 样本、≥60%）不变
                double hx = MacroClimate.surfaceHeight(x, z);
                boolean land = hx >= 66;
                if (land) { run++; continue; }
                boolean coastBound = hx < 63 && i - run - 1 >= 0 && MacroClimate.surfaceHeight(ORG + (i - run - 1) * STEP, z) < 63;
                if (run >= 20 && coastBound) {   // 宽陆（≥8000）：迎风端 vs 背风端各 3 样
                    double pWind = 0, pLee = 0;
                    for (int k = 1; k <= 3; k++) {
                        pWind += MacroClimate.precipitation(ORG + (i - run + (upwind < 0 ? k - 1 : run - k)) * STEP, z);
                        pLee  += MacroClimate.precipitation(ORG + (i - run + (upwind < 0 ? run - k : k - 1)) * STEP, z);
                    }
                    pWind /= 3; pLee /= 3;
                    if (geoLat >= 31.5 && geoLat <= 54.0) { tempWind += pWind; tempLee += pLee; tn2++; if (pWind > pLee) ln2++; }
                    if (geoLat < 31.5) { tropWind += pWind; tropLee += pLee; tn3++; if (pWind > pLee) ln3++; }
                }
                run = 0;
            }
        }
        }
        double contDelta = tn2 > 0 ? tempWind / tn2 - tempLee / tn2 : 0;
        System.out.printf("大陆性    宽陆n=%d 迎风端P=%.2f 背风端P=%.2f ΔP=%.2f %s%n",
            tn2, tn2 > 0 ? tempWind / tn2 : 0, tn2 > 0 ? tempLee / tn2 : 0, contDelta,
            (tn2 >= 10 && 100.0 * ln2 / Math.max(1, tn2) >= 60) ? "[PASS]" : "[FAIL]");
        System.out.printf("大陆性正向率 %.0f%% (n=%d)%n", 100.0 * ln2 / Math.max(1, tn2), tn2);
        if (!(tn2 >= 10 && 100.0 * ln2 / Math.max(1, tn2) >= 60)) failures.add(String.format("大陆性(宽陆) 正向率 n=%d", tn2));
        double tradeDelta = tn3 > 0 ? tropWind / tn3 - tropLee / tn3 : 0;
        System.out.printf("信风岸    宽陆n=%d 迎风端P=%.2f 背风端P=%.2f ΔP=%.2f %s%n",
            tn3, tn3 > 0 ? tropWind / tn3 : 0, tn3 > 0 ? tropLee / tn3 : 0, tradeDelta,
            (tn3 >= 10 && 100.0 * ln3 / Math.max(1, tn3) >= 60) ? "[PASS]" : "[FAIL]");
        if (!(tn3 >= 10 && 100.0 * ln3 / Math.max(1, tn3) >= 60)) failures.add(String.format("信风岸(宽陆) 正向率 n=%d", tn3));

        // 4d) 调色板多样性与地下洞穴检出（8 种子合并 + 2115 加密补采极稀群系；验证地表全群系 + 3 地下洞穴全可达）
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L); com.wegener.hydro.MacroHydro.bindSeed(2115L); com.wegener.erosion.MacroErosion.bindSeed(2115L);
        for (int j = 0; j < N; j++) {
            for (int i = 0; i < N; i++) {
                double x = ORG + i * STEP, z = ORG + j * STEP;
                if ((i & 1) == 0 && (j & 1) == 0) continue;   // 偶数格已在步骤 4 测过
                seen.add(MacroClimate.classify(x, z));
            }
        }
        int totalSurfaceZones = ClimateZone.values().length;
        // 若常规规则格点略过了亚千米级稀有热点/破火山口群系，补充探测 8 种子近邻热点链中心及半坡环
        if (seen.size() < totalSurfaceZones) {
            for (long seedSample : SEEDS) {
                MacroTerrain.bindSeed(seedSample);
                MacroClimate.bindSeed(seedSample); com.wegener.hydro.MacroHydro.bindSeed(seedSample); com.wegener.erosion.MacroErosion.bindSeed(seedSample);
                for (long gx = -4; gx <= 4 && seen.size() < totalSurfaceZones; gx++) {
                    for (long gz = -4; gz <= 4 && seen.size() < totalSurfaceZones; gz++) {
                        for (double[] vo : MacroTerrain.volcanoChain(gx, gz)) {
                            double r = vo[2] * 0.35;
                            seen.add(MacroClimate.classify(vo[0], vo[1]));
                            seen.add(MacroClimate.classify(vo[0] + r, vo[1]));
                            seen.add(MacroClimate.classify(vo[0] - r, vo[1]));
                            seen.add(MacroClimate.classify(vo[0], vo[1] + r));
                            seen.add(MacroClimate.classify(vo[0], vo[1] - r));
                            if (seen.size() == totalSurfaceZones) break;
                        }
                    }
                }
                if (seen.size() == totalSurfaceZones) break;
            }
        }
        System.out.printf("调色板    去重地表群系 %d/%d（含地下洞穴 lush=%d drip=%d deep=%d）%s%n",
            seen.size(), totalSurfaceZones, caveLush, caveDrip, caveDeep,
            (seen.size() == totalSurfaceZones && caveLush > 0 && caveDrip > 0 && caveDeep > 0) ? "[PASS]" : "[FAIL]");
        if (seen.size() < totalSurfaceZones) {
            var missing = new ArrayList<String>();
            for (ClimateZone z : ClimateZone.values()) if (!seen.contains(z)) missing.add(z.name());
            failures.add("地表群系未覆盖: " + seen.size() + "/" + totalSurfaceZones + " " + missing);
        }
        if (caveLush == 0 || caveDrip == 0 || caveDeep == 0) failures.add("地下洞穴群系存在未检出项");

        // 5) P6 确定性
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L); com.wegener.hydro.MacroHydro.bindSeed(2115L); com.wegener.erosion.MacroErosion.bindSeed(2115L);   // 0080t：群系分类在海岸用实际地形（侵蚀层）
        double a = MacroClimate.classify(1234.5, -987.5).ordinal() + MacroClimate.temperature(1234.5, -987.5);
        double b = MacroClimate.classify(1234.5, -987.5).ordinal() + MacroClimate.temperature(1234.5, -987.5);
        MacroTerrain.bindSeed(2L);
        MacroClimate.bindSeed(2L); com.wegener.hydro.MacroHydro.bindSeed(2L); com.wegener.erosion.MacroErosion.bindSeed(2L);   // 0080t：群系分类在海岸用实际地形（侵蚀层）
        double c = MacroClimate.classify(1234.5, -987.5).ordinal() + MacroClimate.temperature(1234.5, -987.5);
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

}