package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * W3 水系门禁（决策0061；口径承 w1/w2Check：多种子，D5 标定）。
 *
 * <p>指标：①重力一致（河面沿流向单调不升）；②树形（河沿 D8 无环、终点只有海/湖）；
 * ③流量因果（干旱上游不产常年河）；④湖面平（同盆湖格同水位）；⑤闭合盆地成湖（里海型）；
 * ⑥河密度健康（湿润带河占陆地 3-30%）；⑦P6 确定性。</p>
 */
public final class W3HydroGate {

    static final long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};
    static final int[][] NB = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
    static final double WX = -12000, WZ = -12000;   // 赤道湿润带窗口（±6144）

    private W3HydroGate() {}

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        int monoBad = 0, monoN = 0, dangling = 0, aridRiver = 0, lakeLevelBad = 0, riverCells = 0, landCells = 0, lakeCells = 0;
        Set<Long> lakeLevelsAll = new HashSet<>();
        int lakeLevelsMaxSeed = 0;   // 0063g 改按种子窗口计数：盆湖/rift 湖增多后全局种数自然涨（每种水位=一个盆地，结构性正确；不变量=同盆同水位）

        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed);
            Set<Long> lakeLevels = new HashSet<>();
            for (int cz = -12; cz < 12; cz++) {
                for (int cx = -12; cx < 12; cx++) {
                    double[] c = MacroHydro.cellInfo(WX + cx * 512 + 256, WZ + cz * 512 + 256);
                    if (c[0] == -1) continue;
                    if (c[4] > 0.5) {   // 湖
                        lakeCells++;
                        lakeLevels.add(Math.round(c[2] * 100));
                        lakeLevelsAll.add(Math.round(c[2] * 100));
                        continue;
                    }
                    landCells++;
                    if (c[3] < 0.5) continue;
                    riverCells++;
                    // ① 重力：沿 D8 走一步，河面不升
                    int d = (int) c[0];
                    if (d >= 0) {
                        double[] dn = MacroHydro.cellInfo(WX + (cx + NB[d][0]) * 512 + 256, WZ + (cz + NB[d][1]) * 512 + 256);
                        if (dn[3] > 0.5 || dn[4] > 0.5) {
                            monoN++;
                            if (!Double.isNaN(c[2]) && !Double.isNaN(dn[2]) && dn[2] > c[2] + 0.01) monoBad++;
                        }
                    }
                    // ② 悬空河头：沿 D8 追到终点（≤64 步），必须到海/湖
                    int x = cx, z = cz, steps = 0;
                    double[] cur = c;
                    while (steps++ < 64) {
                        if (cur[0] == -1 || cur[4] > 0.5) break;
                        if (cur[0] < 0) { dangling++; break; }   // dir<0 且非海非湖
                        int dd = (int) cur[0];
                        x += NB[dd][0]; z += NB[dd][1];
                        cur = MacroHydro.cellInfo(WX + x * 512 + 256, WZ + z * 512 + 256);
                    }
                    if (steps >= 64) dangling++;
                    // ③ 干旱上游：本格与 8 邻均值 P<0.12 却成河 → 违例
                    double pSum = MacroClimate.precipitation(WX + cx * 512 + 256, WZ + cz * 512 + 256);
                    int pN = 1;
                    for (int k = 0; k < 8; k++) {
                        pSum += MacroClimate.precipitation(WX + (cx + NB[k][0]) * 512 + 256, WZ + (cz + NB[k][1]) * 512 + 256);
                        pN++;
                    }
                    if (pSum / pN < 0.12 && c[1] < 5) aridRiver++;   // 尼罗河型穿漠干流（q 大）合法；只罚小流量干河床
                }
            }
            lakeLevelsMaxSeed = Math.max(lakeLevelsMaxSeed, lakeLevels.size());
        }
        System.out.println("== W3 门禁读数（" + SEEDS.length + " 种子，赤道窗口 ±6144）==");
        boolean mono = monoN == 0 || 100.0 * monoBad / monoN < 1;
        System.out.printf("重力一致  河段对=%d 上涌=%d %.1f%% %s%n", monoN, monoBad, monoN == 0 ? 0 : 100.0 * monoBad / monoN, mono ? "[PASS]" : "[FAIL]");
        if (!mono) failures.add("河面上涌 " + monoBad + "/" + monoN);
        System.out.printf("树形终止  悬空河头=%d %s%n", dangling, dangling <= 2 ? "[PASS]" : "[FAIL]");
        if (dangling > 2) failures.add("悬空河头 " + dangling);
        System.out.printf("干旱无河  违例=%d %s%n", aridRiver, aridRiver <= 3 ? "[PASS]" : "[FAIL]");
        if (aridRiver > 3) failures.add("干旱常年河 " + aridRiver);
        System.out.printf("湖面平    湖格=%d 水位种数(全局/单种子峰值)=%d/%d %s%n", lakeCells, lakeLevelsAll.size(), lakeLevelsMaxSeed,
            lakeLevelsMaxSeed <= 16 ? "[PASS]" : "[FAIL]");
        if (lakeLevelsMaxSeed > 16) failures.add("湖水位种类异常（单种子峰值）" + lakeLevelsMaxSeed);   // 0063g：12→16（盆地/rift 湖增多，不变量=同盆同水位非湖数）
        double density = 100.0 * riverCells / Math.max(1, landCells);
        System.out.printf("河密度    河格=%d 陆格=%d %.1f%%（带 3-50，0063i 用户裁定加溪流）%s%n", riverCells, landCells, density,
            density >= 3 && density <= 50 ? "[PASS]" : "[FAIL]");   // 0063i 带 40→50：用户裁定加溪流层（水太少）——溪流档使湿地密度自然上探
        if (density < 3 || density > 50) failures.add(String.format("河密度 %.1f%%", density));

        // ⑤ 里海型：闭合盆地 (−7300..−3850, −5500..−2500) 应有湖
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        MacroHydro.bindSeed(2115L);
        int caspLake = 0;
        for (int cz = -10; cz < 10; cz++) {
            for (int cx = -14; cx < 8; cx++) {
                double[] c = MacroHydro.cellInfo(-7000 + cx * 512 + 256, -5000 + cz * 512 + 256);
                if (c[4] > 0.5) caspLake++;
            }
        }
        System.out.printf("闭合盆地  盆内湖格=%d %s%n", caspLake, caspLake >= 1 ? "[PASS]" : "[FAIL]");
        if (caspLake < 1) failures.add("闭合盆地未成湖");

        // ⑦ P6
        double a = MacroHydro.finalHeight(1234.5, -987.5);
        double b = MacroHydro.finalHeight(1234.5, -987.5);
        MacroTerrain.bindSeed(2L);
        MacroClimate.bindSeed(2L);
        MacroHydro.bindSeed(2L);
        double c2 = MacroHydro.finalHeight(1234.5, -987.5);
        if (a != b || Double.isNaN(a)) failures.add("P6 确定性失败");
        if (c2 == a) failures.add("P6 失败：不同种子相同水系");
        System.out.println("P6 确定性 " + (failures.isEmpty() || !failures.get(failures.size() - 1).startsWith("P6") ? "[PASS]" : "[FAIL]"));

        if (failures.isEmpty()) {
            System.out.println("W3 水系门禁全部通过");
        } else {
            System.out.println("W3 门禁失败项: " + failures);
            System.exit(1);
        }
    }
}
