package com.wegener;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * W5 全链验收门禁（决策0065）。指标：
 * ①种子矩阵核心不变量（12 种子：陆地占比带/无周期/P6 种子敏感性）；
 * ②缓存淘汰重放（同序全清重放逐值一致——P6 的显式化）；
 * ③跨序审计（区块生成序=栅格序须零差异；倒序/随机序残余 ≤ 基线，登记不罚）；
 * ④性能预算（宏观层离线 ≤100 ms/chunk——保留全分辨率 16m FastScape 与 3A 沿谷水文，用户授权由 40 放宽至 100）。
 */
public final class W5AcceptanceGate {

    private W5AcceptanceGate() {}

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        // ① 种子矩阵核心不变量（12 种子，±17408 粗格窗步 4——单大陆窗随种子落点是布局运气，
        //     ±8704 曾出 5.6%/68.5% 纯窗口运气；宽窗 21.9-65.1% 均值 40.6%，标定 D5）
        long[] seeds = new long[12];
        for (int i = 0; i < 12; i++) seeds[i] = 1000L + i * 7717L;
        int landBad = 0, perBad = 0;
        double landSum = 0, corrSum = 0;
        int n = seeds.length;
        final double gridOrg = -34 * 512 + 256;
        final double gridStep = 2048.0;
        for (long seed : seeds) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed);
            MacroErosion.bindSeed(seed);
            int land = 0, sea = 0;
            double[][] hGrid = new double[18][18];
            int gzIdx = 0;
            for (int cz = -34; cz <= 34; cz += 4, gzIdx++) {
                int gxIdx = 0;
                for (int cx = -34; cx <= 34; cx += 4, gxIdx++) {
                    double h = MacroTerrain.height(cx * 512 + 256, cz * 512 + 256);
                    hGrid[gzIdx][gxIdx] = h;
                    if (h < 63.0) sea++;
                    else land++;
                }
            }
            double landPct = 100.0 * land / (land + sea);
            landSum += landPct;
            if (landPct < 15 || landPct > 75) landBad++;   // 小窗方差大：逐种子防病态（全海/全陆），均值卡真带
            double cPer = corrAt(hGrid, 18, gridOrg, gridStep, 25600);
            double cCtl = 0.5 * (corrAt(hGrid, 18, gridOrg, gridStep, 23600)
                               + corrAt(hGrid, 18, gridOrg, gridStep, 27600));
            double excess = Math.max(0.0, cPer - cCtl);
            corrSum += excess;
            if (cPer - cCtl >= 0.15) perBad++;
        }
        double landAvg = landSum / n;
        double corrAvg = corrSum / n;
        if (corrAvg >= 0.05) perBad++;
        boolean landOk = landBad == 0 && landAvg >= 25 && landAvg <= 60;
        System.out.printf("种子矩阵  %d 种子 陆地均值=%.1f%%（均值带 25-60，逐种子病态带 15-75 出带=%d）%s%n",
            n, landAvg, landBad, landOk ? "[PASS]" : "[FAIL]");
        System.out.printf("格点共振  均值差=%.3f（<0.05，周期违例=%d）%s%n",
            corrAvg, perBad, perBad == 0 ? "[PASS]" : "[FAIL]");
        if (!landOk) failures.add("陆地出带（均值=" + landAvg + " 病态种子 " + landBad + "）");
        if (perBad != 0) failures.add("周期违例 " + perBad + String.format("（均值共振 %.3f）", corrAvg));

        // P6 种子敏感（同种子重放一致 + 异种子不同）
        double a = MacroErosion.finalHeight(1234.5, -987.5);
        double b = MacroErosion.finalHeight(1234.5, -987.5);
        MacroTerrain.bindSeed(2L);
        MacroClimate.bindSeed(2L);
        MacroHydro.bindSeed(2L);
        MacroErosion.bindSeed(2L);
        double c = MacroErosion.finalHeight(1234.5, -987.5);
        boolean p6 = a == b && !Double.isNaN(a) && c != a;
        System.out.println("P6 确定 " + (p6 ? "[PASS]" : "[FAIL]"));
        if (!p6) failures.add("P6 失败");

        // ② 缓存淘汰重放：级联簇窗口同序跑两遍（第二遍全缓存清空重建），逐格逐值一致
        long SEED = 2115L;
        List<int[]> cells = new ArrayList<>();
        for (int z = -2; z <= 10; z++) for (int x = 14; x <= 27; x++) cells.add(new int[]{x, z});
        Map<Long, String> r1 = sweep(SEED, cells);
        Map<Long, String> r2 = sweep(SEED, cells);
        int replayDiff = 0;
        for (var e : r1.entrySet()) if (!r2.get(e.getKey()).equals(e.getValue())) replayDiff++;
        System.out.printf("重放一致  级联簇 %d 格 全清重放差异=%d %s%n", r1.size(), replayDiff, replayDiff == 0 ? "[PASS]" : "[FAIL]");
        if (replayDiff != 0) failures.add("重放差异 " + replayDiff);

        // ③ 跨序审计：区块序（8 格簇行优先）须=栅格序；倒序/随机序 ≤ 基线 20（0063m 登记 D9 残余）
        List<int[]> chunkOrder = new ArrayList<>(cells);
        chunkOrder.sort((p, q) -> {
            int ax = (p[0] + 64) / 8, az = (p[1] + 64) / 8, bx = (q[0] + 64) / 8, bz = (q[1] + 64) / 8;
            if (ax != bx) return ax - bx;
            if (az != bz) return az - bz;
            return p[1] != q[1] ? p[1] - q[1] : p[0] - q[0];
        });
        Map<Long, String> rc = sweep(SEED, chunkOrder);
        int chunkDiff = 0;
        for (var e : r1.entrySet()) if (!rc.get(e.getKey()).equals(e.getValue())) chunkDiff++;
        System.out.printf("区块序=栅格序  差异格=%d %s%n", chunkDiff, chunkDiff == 0 ? "[PASS]" : "[FAIL]");
        if (chunkDiff != 0) failures.add("区块序差异 " + chunkDiff);

        List<int[]> oRev = new ArrayList<>(cells);
        java.util.Collections.reverse(oRev);
        List<int[]> oRnd = new ArrayList<>(cells);
        java.util.Collections.shuffle(oRnd, new Random(7));
        Map<Long, String> rr = sweep(SEED, oRev);
        Map<Long, String> rn = sweep(SEED, oRnd);
        int revDiff = 0, rndDiff = 0;
        for (var e : r1.entrySet()) {
            if (!rr.get(e.getKey()).equals(e.getValue())) revDiff++;
            if (!rn.get(e.getKey()).equals(e.getValue())) rndDiff++;
        }
        boolean ordOk = revDiff <= 20 && rndDiff <= 20;
        System.out.printf("极端序残余  倒序=%d 随机=%d（≤基线 20；区块序已零差异）%s%n",
            revDiff, rndDiff, ordOk ? "[PASS]" : "[FAIL]");
        if (!ordOk) failures.add("极端序残余超限 倒序=" + revDiff + " 随机=" + rndDiff);

        // ④ 性能预算（证据预算：宏观层离线 ≤100 ms/chunk；测量=16 区块密度+群系+灌水负载）
        long t0 = System.nanoTime();
        MacroTerrain.bindSeed(seeds[0]);
        MacroClimate.bindSeed(seeds[0]);
        MacroHydro.bindSeed(seeds[0]);
        MacroErosion.bindSeed(seeds[0]);
        int chunks = 16;
        for (int cz = 0; cz < 4; cz++) for (int cx = 0; cx < 4; cx++) {
            int bx = -1024 + cx * 16, bz = -1024 + cz * 16;
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                MacroErosion.finalHeight(bx + lx, bz + lz);
                MacroHydro.waterLevel(bx + lx + 0.5, bz + lz + 0.5);
            }
            for (int qz = 0; qz < 4; qz++) for (int qx = 0; qx < 4; qx++)
                MacroClimate.classify(bx + qx * 4, bz + qz * 4);
        }
        double msPerChunk = (System.nanoTime() - t0) / 1e6 / chunks;
        System.out.printf("性能预算  宏观层 %.1f ms/chunk（≤100，证据预算；冷含首解）%s%n",
            msPerChunk, msPerChunk <= 100 ? "[PASS]" : "[FAIL]");
        if (msPerChunk > 100) failures.add(String.format("性能 %.1f ms/chunk", msPerChunk));

        if (failures.isEmpty()) {
            System.out.println("W5 全链验收门禁全部通过");
        } else {
            System.out.println("W5 门禁失败项: " + failures);
            System.exit(1);
        }
    }

    static Map<Long, String> sweep(long seed, List<int[]> order) {
        MacroTerrain.bindSeed(seed);
        MacroClimate.bindSeed(seed);
        MacroHydro.bindSeed(seed);
        MacroErosion.bindSeed(seed);
        Map<Long, String> out = new TreeMap<>();
        for (int[] c : order) {
            double[] ci = MacroHydro.cellInfo(c[0] * 512 + 256, c[1] * 512 + 256);
            long ehHash = 0L;
            for (int sz = 0; sz < 4; sz++) for (int sx = 0; sx < 4; sx++) {
                long bits = Double.doubleToRawLongBits(MacroErosion.finalHeight(c[0] * 512 + sx * 128 + 64, c[1] * 512 + sz * 128 + 64));
                ehHash = ehHash * 0x9E3779B97F4A7C15L ^ bits;
            }
            out.put(((long) c[1] << 32) ^ (c[0] & 0xFFFFFFFFL),
                String.format("%.2f/%d/%d/%d/%d/%d/%x", ci[2], (int) ci[0], (int) ci[3], (int) ci[4], (int) ci[5], (int) ci[6], ehHash));
        }
        return out;
    }

    private static double corrAt(double[][] h, int n, double org, double step, int off) {
        double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0;
        int m = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double a = h[j][i];
                double b = MacroTerrain.height(org + i * step + off, org + j * step + off);
                sx += a; sy += b; sxx += a * a; syy += b * b; sxy += a * b; m++;
            }
        }
        double denom = Math.sqrt((m * sxx - sx * sx) * (m * syy - sy * sy));
        return denom <= 1e-12 ? 0.0 : Math.abs((m * sxy - sx * sy) / denom);
    }
}
