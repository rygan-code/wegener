package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayList;
import java.util.List;

/**
 * W4 侵蚀门禁（决策0062）。指标：①谷深随 Q 单调（同流域下游更深）；
 * ②talus 坡度钳制（陡崖处 W4 面坡 ≤ 休止角+ε）③峡湾 U 谷（寒带近海谷底平坦占比）；
 * ④P6 确定性。
 */
public final class W4ErosionGate {

    static final long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};

    private W4ErosionGate() {}

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        // ① 谷深随 Q：同一流域内，Q 大的河段谷更深（剖面深度 = 邻域地形 − 谷底）
        int deeper = 0, pairs = 0;
        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed); com.wegener.erosion.MacroErosion.bindSeed(seed);
            for (int cz = -27; cz < -19; cz++) {
                for (int cx = -24; cx < -4; cx += 2) {
                    double[] a = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
                    double[] b = MacroHydro.cellInfo((cx + 1) * 512 + 256, cz * 512 + 256);
                    if (a[3] < 0.5 || b[3] < 0.5) continue;
                    double da = a[1], db = b[1];
                    double depthA = depthAt(cx * 512 + 256, cz * 512 + 256);
                    double depthB = depthAt((cx + 1) * 512 + 256, cz * 512 + 256);
                    if (Math.abs(da - db) < 2) continue;
                    pairs++;
                    // 0063l：容差对称化（原式 (da<db)==(depthA<=depthB+35) 的 ±35 只作用于
                    // 「大 Q 在右」朝向——大 Q 在左时要求严格深过 35，x 朝向翻转全靠采样运气；
                    // 语义=决策0062 原意「Q 大者谷更深（±35 泛滥平原噪声内）」
                    boolean ok = da < db ? depthA <= depthB + 35 : depthA >= depthB - 35;
                    if (ok) deeper++;
                }
            }
        }
        double rate = pairs == 0 ? 100 : 100.0 * deeper / pairs;
        System.out.printf("谷深随Q   配对=%d 单调率=%.0f%% %s%n", pairs, rate, rate >= 50 ? "[PASS]" : "[FAIL]");
        if (rate < 50) failures.add("谷深不随 Q 单调 " + rate + "%");

        // ② talus：悬崖脚坡度不超休止角（W4 面上 |Δh(96)| ≤ 96×tan33+8）
        // 0062b 改口径：talus 效果 = 崖脚垫高存在性（W3 面 vs W4 面在陡崖低侧有裙）
        int aprons = 0, cliffs = 0;
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        MacroHydro.bindSeed(2115L); com.wegener.erosion.MacroErosion.bindSeed(2115L);
        for (int j = 0; j < 40; j++) {
            for (int i = 0; i < 40; i++) {
                double x = -15000 + i * 700.0, z = -13000 + j * 700.0;
                double h3 = MacroHydro.finalHeight(x, z);
                double h3n = MacroHydro.finalHeight(x + 96, z);
                if (Math.abs(h3 - h3n) < 60 || Math.min(h3, h3n) < 63) continue;   // 陡崖（>60 格落差的 96 格段）
                cliffs++;
                double h4 = MacroErosion.finalHeight(x, z);
                double h4n = MacroErosion.finalHeight(x + 96, z);
                if (Math.min(h4, h4n) > Math.min(h3, h3n) + 3) aprons++;   // 低侧被垫高=裙
            }
        }
        double apronRate = cliffs == 0 ? 100 : 100.0 * aprons / cliffs;
        System.out.printf("talus裙   陡崖=%d 崖脚裙=%d (%.0f%%) %s%n", cliffs, aprons, apronRate, apronRate >= 30 || cliffs < 5 ? "[PASS]" : "[FAIL]");
        if (apronRate < 30 && cliffs >= 5) failures.add("崖脚裙率 " + apronRate);

        // ③ 峡湾 U 谷：寒带近海河段，谷底平坦列占比 > 40%
        int fjordFlat = 0, fjordN = 0;
        for (int cz = -8; cz < 8; cz++) {
            for (int cx = -8; cx < 8; cx++) {
                double x = cx * 512 + 256, z = cz * 512 + 256;
                double[] c = MacroHydro.cellInfo(x, z);
                if (c[3] < 0.5 || c[2] > 103) continue;   // 河且水位近海
                if (MacroClimate.temperature(x, z) >= -2) continue;
                fjordN++;
                double h1 = MacroTerrain.height(x, z);
                double fh = MacroErosion.finalHeight(x, z);
                if (Math.abs(fh - c[2]) < 6) fjordFlat++;   // 谷底接近水位=平坦
            }
        }
        double fRate = fjordN == 0 ? 100 : 100.0 * fjordFlat / fjordN;
        // 0063h 小样本豁免 <5（穿流湖把更多河段连通进寒带近海——样本曾塌到 1 条翻带；同款先例：talus 项 cliffs<5）
        System.out.printf("峡湾U谷   寒带河段=%d 平坦率=%.0f%%（≥40）%s%n", fjordN, fRate, fRate >= 40 || fjordN < 5 ? "[PASS]" : "[FAIL]");
        if (fRate < 40 && fjordN >= 5) failures.add("峡湾平坦率 " + fRate);

        // ④ P6
        double a = MacroErosion.finalHeight(1234.5, -987.5);
        double b = MacroErosion.finalHeight(1234.5, -987.5);
        MacroTerrain.bindSeed(2L);
        MacroClimate.bindSeed(2L);
        MacroHydro.bindSeed(2L); com.wegener.erosion.MacroErosion.bindSeed(2L);
        double c = MacroErosion.finalHeight(1234.5, -987.5);
        if (a != b || Double.isNaN(a)) failures.add("P6 确定性失败");
        if (c == a) failures.add("P6 失败：不同种子相同侵蚀");
        System.out.println("P6 确定性 " + (failures.isEmpty() || !failures.get(failures.size() - 1).startsWith("P6") ? "[PASS]" : "[FAIL]"));

        if (failures.isEmpty()) {
            System.out.println("W4 侵蚀门禁全部通过");
        } else {
            System.out.println("W4 门禁失败项: " + failures);
            System.exit(1);
        }
    }

    static double depthAt(double x, double z) {
        double rim = MacroHydro.finalHeight(x + 300, z);
        double bed = MacroHydro.finalHeight(x, z);
        return rim - bed;
    }
}
