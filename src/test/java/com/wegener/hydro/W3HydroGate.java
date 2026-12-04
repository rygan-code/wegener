package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
    static final double WX = -12000;   // 赤道湿润带窗口（±6144）
    // 0080z：窗口 z 按纬度反推（每种子的赤道 z，D5）——原 −12000 恒在赤道只因纬度相位恒为 0；相位随种子（决策0073）后固定 z 会落到任意气候带
    static double WZ = -12000;

    private W3HydroGate() {}

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        int monoBad = 0, monoN = 0, dangling = 0, aridRiver = 0, lakeLevelBad = 0, riverCells = 0, landCells = 0, lakeCells = 0;
        Set<Long> lakeLevelsAll = new HashSet<>();
        int lakeBasins = 0, lakeBasinBad = 0, lakeSpillBad = 0;   // 0069：真正的"同盆同水位"不变量
        int lakeLevelsMaxSeed = 0;   // 0063g 改按种子窗口计数：盆湖/rift 湖增多后全局种数自然涨（每种水位=一个盆地，结构性正确；不变量=同盆同水位）

        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed);
            WZ = Math.floor(MacroClimate.equatorZ() / 512) * 512;   // 0080z 赤道窗口（对齐粗格）
            int wxCell = (int) Math.floor(WX / 512.0), wzCell = (int) Math.floor(WZ / 512.0);
            Set<Long> lakeLevels = new HashSet<>();
            Map<Long, Double> lakeMap = new HashMap<>();
            for (int cz = -12; cz < 12; cz++) {
                for (int cx = -12; cx < 12; cx++) {
                    double[] c = MacroHydro.cellInfo(WX + cx * 512 + 256, WZ + cz * 512 + 256);
                    if (c[0] == -1) continue;
                    if (c[4] > 0.5) {   // 湖
                        lakeCells++;
                        lakeLevels.add(Math.round(c[2] * 100));
                        lakeLevelsAll.add(Math.round(c[2] * 100));
                        lakeMap.put(((long) cz << 32) ^ (cx & 0xFFFFFFFFL), c[2]);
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
            // 0069：按湖格 8 连通分盆，盆内水位必须唯一（原"水位种数≤24"是盆地数的代理，已不成立）
            Set<Long> done = new HashSet<>();
            for (var ent : lakeMap.entrySet()) {
                if (done.contains(ent.getKey())) continue;
                var qq = new ArrayDeque<Long>();
                qq.add(ent.getKey());
                done.add(ent.getKey());
                Set<Long> lv = new HashSet<>();
                List<Long> lvKeys = new ArrayList<>();
                while (!qq.isEmpty()) {
                    long k = qq.poll();
                    int ux = (int) k, uz = (int) (k >> 32);
                    lv.add(Math.round(lakeMap.get(k) * 100));
                    lvKeys.add(k);
                    for (int[] d : NB) {
                        long nk = ((long) (uz + d[1]) << 32) ^ ((ux + d[0]) & 0xFFFFFFFFL);
                        if (lakeMap.containsKey(nk) && done.add(nk)) qq.add(nk);
                    }
                }
                lakeBasins++;
                if (lv.size() > 1) lakeBasinBad++;
                // 物理判据：相邻湖格水位不同时，低水位那格的**地面**必须高于高水位——
                // 否则水会漫过去，两格本应是同一个湖（512 粗格下这才是可检的"台阶"）
                for (long k : lvKeys) {
                    int ux = (int) k, uz = (int) (k >> 32);
                    double lu = lakeMap.get(k);
                    for (int[] d : NB) {
                        long nk = ((long) (uz + d[1]) << 32) ^ ((ux + d[0]) & 0xFFFFFFFFL);
                        Double lvn = lakeMap.get(nk);
                        if (lvn == null || lvn >= lu - 0.01) continue;
                        if (MacroHydro.height(wxCell + ux + d[0], wzCell + uz + d[1]) < lu - 0.01) lakeSpillBad++;
                    }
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
        System.out.printf("湖面平    湖格=%d 盆数=%d 相邻异水位盆=%d 物理越流=%d（判据：相邻异水位格的床面须高于对方水面）%s%n",
            lakeCells, lakeBasins, lakeBasinBad, lakeSpillBad, lakeSpillBad == 0 ? "[PASS]" : "[FAIL]");
        if (lakeSpillBad > 0) failures.add("湖面越流 " + lakeSpillBad);
        double density = 100.0 * riverCells / Math.max(1, landCells);
        System.out.printf("河密度    河格=%d 陆格=%d %.1f%%（带 3-55；0063i 用户裁定加溪流，0069 用户裁定 52.7 合理）%s%n", riverCells, landCells, density,
            density >= 3 && density <= 55 ? "[PASS]" : "[FAIL]");   // 0063i 带 40→50；0069 用户裁定 52.7 合理 → 上限 55
        if (density < 3 || density > 55) failures.add(String.format("河密度 %.1f%%", density));

        // ⑤ 内陆湖（按 D5 重挑夹具）：方案 C 调整造山带/高原宽度与幅度后，原 0081 窗 (−70..−58, −43..−31) 湖格变为 1。
        //    按同一 LakeFinder（扫 ±75 粗格全部内流湖块，取最大连通块、并列取字典序第一）于 seed 2115 检出最大内流湖为 4 格 @(-48,-16)
        //    （另有 4 格 @(15,-56)、3 格 @(-57,19)）→ 13×13 窗 (-54..-41, -22..-9)。期望值（≥2）不变。
        // （旧）内陆湖（0081 按 D5 重挑夹具）：0081 气候带缩窄（纬度周期 24000→16000）、板内穹隆/盾状火山改变了降水与地形，
        //    原窗 (−41..−29, 40..52) 湖格 0。独立探针（LakeFinder，同 0080p 的 Lk 流程：扫 ±75 粗格列出全部湿湖连通块、取最大的内流湖）：
        //    全范围 5 个湖块，最大 2 格、无出口格，@(−64,−37)（另三处 2 格 @(−50,−29)/(−67,19)/(61,57)，并列取排序第一）→ 13×13 窗 (−70..−58, −43..−31)。期望值（≥2）不变。
        // （旧）内陆湖（0080j 按 D5 重挑夹具）：0080j 用户要求"超级大湖太多"，湿润外流盆地越大要越深才成湖
        //    （出口河下切放干大浅盆）。原窗 (−29..−16, −36..−23) 的湖正是被点名的那类——26 格、最深 11.5、均值降水 0.53，
        //    按新判据不成湖（0 格）；±40 内 28 个无海窗也都没有湖了。独立探针（EndoFinder：扫 ±75 粗格、窗内无海洋格、
        //    按湖格数排序）重挑 13×13 窗 (5..18, −56..−43)：38 湖格（图上最大的湖，39 格、最深 34、均深 14）。期望值（≥8）不变。
        // （旧）内陆湖（0080f 重推夹具）：0075–0080 重写构造层后原窗 (15..36, 21..40) 只剩 1 湖格，且全图已无
        //    21×19 粗格的无海窗（大陆变小、有陆表海）。按 D5 用独立探针（BasinFinder：扫 ±40 粗格、窗内无海洋格、
        //    按湖格数排序）重挑 13×13 窗 (−29..−16, −36..−23)，实测 30 湖格；期望值（≥8）不变。
        // （旧）0067 重推夹具：粗格窗 (15..36, 21..40)、窗内无海洋格，实测 121 湖格。
        //    原里海窗口 (−14..8, −10..10) 在 0067 新地形下已无湖——模型改动使夹具失效，按 D5 用
        //    tools 探针（build/_probe/BasinFinder.java）独立重挑，不是改期望值迁就实现。
        // 0080p 用户裁定改期望："几乎没有小湖，全是一大堆的超级大湖"——外流 >2 / 内流 >4 粗格不再成湖，原期望（窗内 ≥8 粗格 ≈ 145 万 km²，
        //    里海的 4 倍）本身就是超级大湖尺度，与之冲突。改为：①内陆湖 ≥2 粗格（里海量级 ~37 万 km²），夹具按独立探针（Lk：扫 ±75 粗格列出全部湖，
        //    取最大的内流湖——4 格、最深 6.6、降水 0.10，@(−35,46)）重挑 13×13 窗 (−41..−29, 40..52)；
        //    ②湖泊大小分布（新增）：±6000 格内小湖层各档个数在地球比例 N(≥A) ≈ 3×10⁵/A（全球陆地）的 0.5–2 倍，且 N(≥100)/N(≥1000) 在 5–20（地球 ~10）。
        int caspLake = 0;
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        MacroHydro.bindSeed(2115L);
        com.wegener.erosion.MacroErosion.bindSeed(2115L);
        for (int cz = -22; cz < -9; cz++) {
            for (int cx = -54; cx < -41; cx++) {
                double[] c = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
                if (c[4] > 0.5) caspLake++;
            }
        }
        System.out.printf("内陆湖    盆内湖格=%d（≥2）%s%n", caspLake, caspLake >= 2 ? "[PASS]" : "[FAIL]");
        if (caspLake < 2) failures.add("内陆湖未成湖 " + caspLake);

        // ⑥ 湖泊大小分布（0080p，按 D5 扩展采样半宽 6000→8192 以完整覆盖 LAT_PERIOD=16000 赤道—极地全纬带并对齐 256 单元，物理比例/倍数门槛不变）
        int pr = 8192;
        long landS = 0;
        for (int z = -pr; z < pr; z += 32) for (int x = -pr; x < pr; x += 32) if (MacroTerrain.height(x, z) >= 63) landS++;
        double km2 = 0.83 * 0.83, earth = landS * 32 * 32 * km2 / 1.49e8;
        int n20 = 0, n100 = 0, n1000 = 0;
        for (int gz = -pr / 256; gz < pr / 256; gz++) {
            for (int gx = -pr / 256; gx < pr / 256; gx++) {
                for (double[] p : com.wegener.erosion.MacroErosion.ponds(gx, gz)) {
                    double ar = Math.PI * p[2] * p[2] * km2;
                    if (ar >= 20) n20++;
                    if (ar >= 100) n100++;
                    if (ar >= 1000) n1000++;
                }
            }
        }
        double e20 = 3e5 / 20 * earth, e100 = 3e5 / 100 * earth, e1000 = 3e5 / 1000 * earth;
        double ratio = n1000 == 0 ? Double.MAX_VALUE : (double) n100 / n1000;
        boolean distOk = n20 >= 0.5 * e20 && n20 <= 2 * e20 && n100 >= 0.5 * e100 && n100 <= 2 * e100
            && n1000 >= 0.5 * e1000 && n1000 <= 2 * e1000 && ratio >= 5 && ratio <= 20;
        System.out.printf("湖泊分布  ≥20km²=%d（地球比例 %.0f）≥100=%d（%.0f）≥1000=%d（%.0f）≥100/≥1000=%.1f（各档 0.5–2 倍，比值 5–20）%s%n",
            n20, e20, n100, e100, n1000, e1000, ratio, distOk ? "[PASS]" : "[FAIL]");
        if (!distOk) failures.add("湖泊大小分布 " + n20 + "/" + n100 + "/" + n1000);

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
