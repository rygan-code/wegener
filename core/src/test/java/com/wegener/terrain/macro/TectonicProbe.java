package com.wegener.terrain.macro;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

/**
 * 构造地形结构探针（决策0075）：只测 {@link MacroTerrain#height}（板块构造地形，不含水文/侵蚀）。
 *
 * <p>四类检查：
 * <ol>
 *   <li><b>断崖/台阶</b>：步长 4 粗扫 → 可疑对 1 格细化。"墙" = 4 格内落差 ≥ WALL_DROP；
 *       同时报告逐格最大台阶与位置、边界类型（定位根因用）。</li>
 *   <li><b>山地平滑</b>：h ≥ 150 的山地格上，8 格坡度分布与 4 格二阶差（曲率）分位数。</li>
 *   <li><b>构造归因</b>：高山（h ≥ 220）落在汇聚边界（碰撞/俯冲/岛弧）带内的比例；
 *       各边界类型的跨断层平均剖面（碰撞=山、俯冲=海沟+弧、洋脊=洋底隆起、裂谷=地堑）。</li>
 *   <li><b>宏观形态</b>：陆地占比、高程分布（陆架/深海双峰）、山带伸长度（线状而非斑块）。</li>
 * </ol>
 * 用法：{@code TectonicProbe [out_dir] [seeds...]}；输出 PNG（渲染）+ 文本报告。门禁模式见 {@link #main}。</p>
 */
public final class TectonicProbe {

    static final double WALL_DROP = 16.0;      // 4 格内落差阈值（平均坡度 4 = 76°，MC 中为人工墙感）
    static final double STEP_DROP = 6.0;       // 逐格台阶阈值（1 格水平内 ≥6 格垂直 = 断崖）

    private TectonicProbe() {}

    static final class Wall {
        double x, z, drop1, drop4;
        int kind;
        double fd;
        String dir;
    }

    public static void main(String[] args) throws Exception {
        String out = args.length > 0 ? args[0] : "build/tectonic-probe";
        long[] seeds = args.length > 1
            ? java.util.Arrays.stream(args, 1, args.length).mapToLong(Long::parseLong).toArray()
            : new long[] {2115L, 7L, 42L, 12345L};
        boolean gate = Boolean.getBoolean("probe.gate");
        boolean render = !Boolean.getBoolean("probe.noRender");
        new File(out).mkdirs();
        List<String> failures = new ArrayList<>();
        for (long seed : seeds) {
            MacroTerrain.bindSeed(seed);
            System.out.printf(Locale.ROOT, "%n===== seed %d =====%n", seed);
            if (render) renderOverview(seed, out);
            scanCx = 0; scanCz = 0;
            failures.addAll(scanWalls(seed, out));
            failures.addAll(mountainSmoothness(seed));
            failures.addAll(coastSlopes(seed));
            failures.addAll(creases(seed));
            failures.addAll(structure(seed));
            failures.addAll(reliefMix(seed));
            failures.addAll(parallelRanges(seed));
            failures.addAll(attribution(seed));
            failures.addAll(earthCompare(seed));
        }
        // 远坐标（MC 世界 ±3000 万格）：同一断崖扫描 + 有限性
        MacroTerrain.bindSeed(seeds[0]);
        scanCx = 2_500_000; scanCz = -1_700_000;
        System.out.printf(Locale.ROOT, "%n===== 远坐标窗 (%.0f,%.0f) seed %d =====%n", scanCx, scanCz, seeds[0]);
        failures.addAll(scanWalls(seeds[0], out));
        for (double[] p : new double[][] {{29_999_000, 29_999_000}, {-29_999_000, 12_345_678}, {0.5, -0.5}}) {
            double v = MacroTerrain.height(p[0], p[1]);
            if (!Double.isFinite(v) || v < -56.001 || v >= 450.0) failures.add("世界边缘高程异常 " + v);   // 须严格 < 450
        }
        // 确定性（P6）：并行 vs 串行逐位一致；跨种子绑定后复原一致
        failures.addAll(determinism(seeds));
        // 单点耗时
        MacroTerrain.bindSeed(seeds[0]);
        java.util.Random rr = new java.util.Random(1);
        double acc = 0;
        for (int i = 0; i < 20000; i++) acc += MacroTerrain.height(rr.nextDouble() * 40000, rr.nextDouble() * 40000);
        long t0 = System.nanoTime();
        for (int i = 0; i < 200000; i++) acc += MacroTerrain.height(rr.nextDouble() * 40000, rr.nextDouble() * 40000);
        double us = (System.nanoTime() - t0) / 1e3 / 200000;
        System.out.printf(Locale.ROOT, "[性能] height() 单线程 %.2f µs/次（校验和 %.1f）%n", us, acc);

        System.out.println();
        if (failures.isEmpty()) {
            System.out.println("TECTONIC PROBE: ALL PASS");
        } else {
            System.out.println("TECTONIC PROBE FAILURES:");
            failures.forEach(f -> System.out.println("  - " + f));
            if (gate) System.exit(1);
        }
    }

    // ===== 1. 断崖/台阶扫描 =====

    static final int SCAN_HALF = 12000;   // 24000² 窗口
    static final int COARSE = 4;
    static double scanCx = 0, scanCz = 0;  // 扫描窗中心（远坐标复扫时改）

    static List<String> scanWalls(long seed, String out) {
        int n = SCAN_HALF * 2 / COARSE;
        float[][] h = new float[n][n];
        IntStream.range(0, n).parallel().forEach(j -> {
            for (int i = 0; i < n; i++) {
                h[j][i] = (float) MacroTerrain.height(scanCx - SCAN_HALF + i * COARSE, scanCz - SCAN_HALF + j * COARSE);
            }
        });
        // 粗扫：相邻 4 格落差
        List<int[]> sus = new ArrayList<>();
        long walls4 = 0;
        double[] hist = new double[8];   // 4 格落差直方图 [0-4,4-8,8-12,12-16,16-24,24-32,32-64,64+]
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                for (int d = 0; d < 2; d++) {
                    int i2 = i + (d == 0 ? 1 : 0), j2 = j + (d == 1 ? 1 : 0);
                    if (i2 >= n || j2 >= n) continue;
                    double dd = Math.abs(h[j][i] - h[j2][i2]);
                    int b = dd < 4 ? 0 : dd < 8 ? 1 : dd < 12 ? 2 : dd < 16 ? 3 : dd < 24 ? 4 : dd < 32 ? 5 : dd < 64 ? 6 : 7;
                    hist[b]++;
                    if (dd >= WALL_DROP) { walls4++; sus.add(new int[] {i, j, d}); }
                    else if (dd >= STEP_DROP) sus.add(new int[] {i, j, d});
                }
            }
        }
        // 细化：可疑对内逐格最大台阶
        List<Wall> found = java.util.Collections.synchronizedList(new ArrayList<>());
        sus.parallelStream().forEach(s -> {
            double x0 = scanCx - SCAN_HALF + s[0] * COARSE, z0 = scanCz - SCAN_HALF + s[1] * COARSE;
            double dx = s[2] == 0 ? 1 : 0, dz = s[2] == 1 ? 1 : 0;
            double prev = MacroTerrain.height(x0, z0), maxStep = 0, bx = x0, bz = z0;
            for (int k = 1; k <= COARSE; k++) {
                double cur = MacroTerrain.height(x0 + dx * k, z0 + dz * k);
                double st = Math.abs(cur - prev);
                if (st > maxStep) { maxStep = st; bx = x0 + dx * (k - 1); bz = z0 + dz * (k - 1); }
                prev = cur;
            }
            Wall w = new Wall();
            w.x = bx; w.z = bz; w.drop1 = maxStep;
            w.drop4 = Math.abs(h[s[1]][s[0]] - h[s[1] + (s[2] == 1 ? 1 : 0)][s[0] + (s[2] == 0 ? 1 : 0)]);
            w.dir = s[2] == 0 ? "x" : "z";
            found.add(w);
        });
        long steps = found.stream().filter(w -> w.drop1 >= STEP_DROP).count();
        double total = 0;
        for (double v : hist) total += v;
        System.out.printf(Locale.ROOT, "[断崖] 窗口 %d² 粗步 %d：4格落差分布 <4:%.3f%% 4-8:%.3f%% 8-12:%.4f%% 12-16:%.4f%% 16-24:%.4f%% 24-32:%.4f%% 32-64:%.4f%% ≥64:%.4f%%%n",
            SCAN_HALF * 2, COARSE, 100 * hist[0] / total, 100 * hist[1] / total, 100 * hist[2] / total, 100 * hist[3] / total,
            100 * hist[4] / total, 100 * hist[5] / total, 100 * hist[6] / total, 100 * hist[7] / total);
        System.out.printf(Locale.ROOT, "[断崖] 墙(4格≥%.0f) %d 对；逐格台阶(≥%.0f) %d 处%n", WALL_DROP, walls4, STEP_DROP, steps);
        // 聚类：把相距 <64 的墙点并为一处（"墙段"），按最大落差排序
        List<Wall> sorted = new ArrayList<>(found);
        sorted.sort(Comparator.comparingDouble((Wall w) -> -w.drop4));
        List<Wall> clusters = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        for (Wall w : sorted) {
            if (w.drop4 < WALL_DROP && w.drop1 < STEP_DROP) continue;
            boolean merged = false;
            for (int c = 0; c < clusters.size(); c++) {
                Wall cw = clusters.get(c);
                if (Math.abs(cw.x - w.x) < 64 && Math.abs(cw.z - w.z) < 64) { sizes.set(c, sizes.get(c) + 1); merged = true; break; }
            }
            if (!merged && clusters.size() < 400) { clusters.add(w); sizes.add(1); }
        }
        System.out.printf(Locale.ROOT, "[断崖] 墙段（64 格聚类）%d 段；最严重 12 段：%n", clusters.size());
        for (int c = 0; c < Math.min(12, clusters.size()); c++) {
            Wall w = clusters.get(c);
            int kind = MacroTerrain.plateKind(w.x, w.z);
            double fd = MacroTerrain.faultDist(w.x, w.z);
            double[] fds = MacroTerrain.faultDists(w.x, w.z);
            System.out.printf(Locale.ROOT, "   (%.0f,%.0f) %s 4格落差 %.1f 逐格 %.1f  kind=%d fd=%.0f d2-d1=%.0f h=%.1f 点数=%d%n",
                w.x, w.z, w.dir, w.drop4, w.drop1, kind, fd, fds[1] - fds[0], MacroTerrain.height(w.x, w.z), sizes.get(c));
        }
        List<String> fails = new ArrayList<>();
        long bigWalls = clusters.stream().filter(w -> w.drop4 >= 24).count();
        if (bigWalls > 0) fails.add(String.format(Locale.ROOT, "seed %d：%d 段 4 格落差 ≥24 的墙", seed, bigWalls));
        double wallFrac = walls4 / total;
        if (wallFrac > 2e-5) fails.add(String.format(Locale.ROOT, "seed %d：墙对占比 %.2e > 2e-5", seed, wallFrac));
        return fails;
    }

    static List<String> determinism(long[] seeds) {
        List<String> fails = new ArrayList<>();
        int n = 20000;
        java.util.Random r = new java.util.Random(77);
        double[][] pts = new double[n][2];
        for (double[] p : pts) { p[0] = r.nextDouble() * 200000 - 100000; p[1] = r.nextDouble() * 200000 - 100000; }
        MacroTerrain.bindSeed(seeds[0]);
        double[] a = new double[n];
        for (int i = 0; i < n; i++) a[i] = MacroTerrain.height(pts[i][0], pts[i][1]);
        if (seeds.length > 1) { MacroTerrain.bindSeed(seeds[1]); MacroTerrain.height(1, 1); }
        MacroTerrain.bindSeed(seeds[0]);
        double[] b = new double[n];
        IntStream.range(0, n).parallel().forEach(i -> b[i] = MacroTerrain.height(pts[i][0], pts[i][1]));
        // 倒序 + 穿插远点（打乱线程本地站点缓存的命中历史）
        double[] c = new double[n];
        for (int i = n - 1; i >= 0; i--) {
            MacroTerrain.height(pts[(i * 7919) % n][0] + 1e4, pts[(i * 7919) % n][1] - 3e4);
            c[i] = MacroTerrain.height(pts[i][0], pts[i][1]);
        }
        int diff = 0;
        for (int i = 0; i < n; i++) {
            long ba = Double.doubleToLongBits(a[i]);
            if (ba != Double.doubleToLongBits(b[i]) || ba != Double.doubleToLongBits(c[i])) diff++;
        }
        System.out.printf(Locale.ROOT, "[确定性] %d 点 串行/并行/倒序穿插（换种子后复绑）逐位差异 %d%n", n, diff);
        if (diff > 0) fails.add("确定性：" + diff + " 点不一致");
        return fails;
    }

    // ===== 2. 山地平滑度 =====

    static List<String> mountainSmoothness(long seed) {
        // 100 个 256² 窗口（1 格分辨率），只统计 h≥150 的山地格
        int win = 256, wins = 100;
        java.util.Random rnd = new java.util.Random(seed ^ 0x51A0L);
        List<double[]> slopes = java.util.Collections.synchronizedList(new ArrayList<>());
        List<double[]> curvs = java.util.Collections.synchronizedList(new ArrayList<>());
        // 窗口优先放在山地：先在粗网格找 h≥150 的点
        List<double[]> centers = new ArrayList<>();
        int tries = 0;
        while (centers.size() < wins && tries < 200000) {
            tries++;
            double x = rnd.nextInt(60000) - 30000, z = rnd.nextInt(60000) - 30000;
            if (MacroTerrain.height(x, z) >= 180) centers.add(new double[] {x, z});
        }
        centers.parallelStream().forEach(c -> {
            float[][] h = new float[win][win];
            for (int j = 0; j < win; j++) for (int i = 0; i < win; i++)
                h[j][i] = (float) MacroTerrain.height(c[0] + i - win / 2, c[1] + j - win / 2);
            double[] sl = new double[win * win];
            double[] cv = new double[win * win];
            int ns = 0, nc = 0;
            for (int j = 8; j < win - 8; j++) for (int i = 8; i < win - 8; i++) {
                if (h[j][i] < 150) continue;
                double gx = (h[j][i + 4] - h[j][i - 4]) / 8.0, gz = (h[j + 4][i] - h[j - 4][i]) / 8.0;
                sl[ns++] = Math.hypot(gx, gz);
                // 4 格二阶差（每格²）——平滑山坡的曲率小；噪声尖刺/折痕曲率大
                double cxx = (h[j][i + 4] - 2 * h[j][i] + h[j][i - 4]) / 16.0;
                double czz = (h[j + 4][i] - 2 * h[j][i] + h[j - 4][i]) / 16.0;
                cv[nc++] = Math.max(Math.abs(cxx), Math.abs(czz));
            }
            slopes.add(java.util.Arrays.copyOf(sl, ns));
            curvs.add(java.util.Arrays.copyOf(cv, nc));
        });
        double[] s = slopes.stream().flatMapToDouble(java.util.Arrays::stream).sorted().toArray();
        double[] k = curvs.stream().flatMapToDouble(java.util.Arrays::stream).sorted().toArray();
        List<String> fails = new ArrayList<>();
        if (s.length == 0) {
            System.out.println("[山地] 无山地样本");
            fails.add("seed " + seed + "：找不到山地（h≥180）");
            return fails;
        }
        double p50 = s[s.length / 2], p90 = s[(int) (s.length * 0.9)], p99 = s[(int) (s.length * 0.99)], p999 = s[(int) (s.length * 0.999)];
        double k50 = k[k.length / 2], k99 = k[(int) (k.length * 0.99)], k999 = k[(int) (k.length * 0.999)];
        long over2 = java.util.Arrays.stream(s).filter(v -> v > 2.0).count();
        System.out.printf(Locale.ROOT, "[山地] %d 窗 %d 样本：8格坡度 p50 %.2f p90 %.2f p99 %.2f p99.9 %.2f；>2.0(63°) %.3f%%%n",
            centers.size(), s.length, p50, p90, p99, p999, 100.0 * over2 / s.length);
        System.out.printf(Locale.ROOT, "[山地] 4格曲率 p50 %.3f p99 %.3f p99.9 %.3f（每格²）%n", k50, k99, k999);
        if (p99 > 1.6) fails.add(String.format(Locale.ROOT, "seed %d：山地 p99 坡度 %.2f > 1.6", seed, p99));
        if (k99 > 0.5) fails.add(String.format(Locale.ROOT, "seed %d：山地 p99 曲率 %.3f > 0.5（尖刺/折痕）", seed, k99));
        return fails;
    }

    // ===== 2b. 海岸坡度（h∈[55,75] 海岸带，1 格分辨率）=====

    static List<String> coastSlopes(long seed) {
        int win = 384;
        List<double[]> all = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.Random rnd = new java.util.Random(seed ^ 0xC0A5L);
        List<double[]> centers = new ArrayList<>();
        int tries = 0;
        while (centers.size() < 60 && tries < 100000) {
            tries++;
            double x = rnd.nextInt(60000) - 30000, z = rnd.nextInt(60000) - 30000;
            double v = MacroTerrain.height(x, z);
            if (v > 58 && v < 68) centers.add(new double[] {x, z});
        }
        centers.parallelStream().forEach(c -> {
            float[][] h = new float[win][win];
            for (int j = 0; j < win; j++) for (int i = 0; i < win; i++)
                h[j][i] = (float) MacroTerrain.height(c[0] + i - win / 2, c[1] + j - win / 2);
            double[] sl = new double[win * win];
            int ns = 0;
            for (int j = 4; j < win - 4; j++) for (int i = 4; i < win - 4; i++) {
                if (h[j][i] < 55 || h[j][i] > 75) continue;
                sl[ns++] = Math.hypot((h[j][i + 4] - h[j][i - 4]) / 8.0, (h[j + 4][i] - h[j - 4][i]) / 8.0);
            }
            all.add(java.util.Arrays.copyOf(sl, ns));
        });
        double[] s = all.stream().flatMapToDouble(java.util.Arrays::stream).sorted().toArray();
        List<String> fails = new ArrayList<>();
        if (s.length == 0) return fails;
        double p50 = s[s.length / 2], p99 = s[(int) (s.length * 0.99)];
        long flat = java.util.Arrays.stream(s).filter(v -> v < 0.02).count();
        System.out.printf(Locale.ROOT, "[海岸] %d 窗 %d 样本：8格坡度 p50 %.3f p99 %.3f；近平(<0.02) %.1f%%%n",
            centers.size(), s.length, p50, p99, 100.0 * flat / s.length);
        if (p99 > 0.8) fails.add(String.format(Locale.ROOT, "seed %d：海岸 p99 坡度 %.2f > 0.8（海崖墙）", seed, p99));
        return fails;
    }

    // ===== 2c. 坡度折痕（一阶导数不连续：硬 min/max、截断门控留下的折线）=====

    static List<String> creases(long seed) {
        java.util.Random rnd = new java.util.Random(seed ^ 0xC2EA5EL);
        int lines = 400, len = 512;
        long samples = 0, creases = 0;
        double[] row = new double[len];
        for (int l = 0; l < lines; l++) {
            double x0 = rnd.nextInt(60000) - 30000, z0 = rnd.nextInt(60000) - 30000;
            boolean alongX = (l & 1) == 0;
            if (MacroTerrain.height(x0, z0) < 63) { l--; if (++samples > 4000000) break; continue; }
            for (int i = 0; i < len; i++) row[i] = MacroTerrain.height(x0 + (alongX ? i : 0), z0 + (alongX ? 0 : i));
            for (int i = 3; i < len - 3; i++) {
                double d2 = Math.abs(row[i + 1] - 2 * row[i] + row[i - 1]);
                double nb = Math.max(Math.abs(row[i + 3] - 2 * row[i + 2] + row[i + 1]),
                    Math.abs(row[i - 1] - 2 * row[i - 2] + row[i - 3]));
                samples++;
                if (d2 > 0.35 && d2 > 4 * nb) creases++;
            }
        }
        double rate = 1e5 * creases / Math.max(1, samples);
        System.out.printf(Locale.ROOT, "[折痕] 陆上 1 格断面 %d 样本：孤立坡度折点（|Δ²h|>0.35 且 >4×邻域）%d 处（%.1f / 10万）%n",
            samples, creases, rate);
        List<String> fails = new ArrayList<>();
        if (rate > 30) fails.add(String.format(Locale.ROOT, "seed %d：坡度折痕 %.1f/10万 > 30", seed, rate));
        return fails;
    }

    // ===== 2d. 山地结构：褶皱带（平行）vs 造山核部（枝状）=====
    // 结构张量相干度 coh = √((Jxx−Jzz)²+4Jxz²)/(Jxx+Jzz)：平行山脊/谷 → 坡向一致 → 高；
    // 枝状水系 → 坡向四散 → 低。

    static List<String> structure(long seed) {
        java.util.Random rnd = new java.util.Random(seed ^ 0x57C7L);
        List<Double> foldCoh = new ArrayList<>(), coreCoh = new ArrayList<>();
        int tries = 0;
        while ((foldCoh.size() < 25 || coreCoh.size() < 25) && tries < 60000) {
            tries++;
            double x = rnd.nextInt(60000) - 30000, z = rnd.nextInt(60000) - 30000;
            double fh = MacroTerrain.foldHeight(x, z), h = MacroTerrain.height(x, z);
            boolean isFold = fh > 8 && foldCoh.size() < 25;
            double[] lw = MacroTerrain.landformWeights(x, z);
            // 核部窗排除横断型/盆岭（它们本身就是平行结构）
            boolean isCore = !isFold && h > 200 && fh < 1 && lw[0] < 0.15 && lw[1] < 0.15 && coreCoh.size() < 25;
            if (!isFold && !isCore) continue;
            int n = 96;
            double[][] g = new double[n][n];
            for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) g[j][i] = MacroTerrain.height(x + (i - n / 2) * 2, z + (j - n / 2) * 2);
            double jxx = 0, jzz = 0, jxz = 0;
            for (int j = 1; j < n - 1; j++) for (int i = 1; i < n - 1; i++) {
                double gx = g[j][i + 1] - g[j][i - 1], gz = g[j + 1][i] - g[j - 1][i];
                jxx += gx * gx; jzz += gz * gz; jxz += gx * gz;
            }
            double coh = Math.sqrt((jxx - jzz) * (jxx - jzz) + 4 * jxz * jxz) / Math.max(1e-9, jxx + jzz);
            (isFold ? foldCoh : coreCoh).add(coh);
        }
        double fm = foldCoh.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
        double cm = coreCoh.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
        System.out.printf(Locale.ROOT, "[结构] 褶皱带窗 %d 个 相干度均值 %.2f（平行）；造山核部窗 %d 个 相干度均值 %.2f（枝状）%n",
            foldCoh.size(), fm, coreCoh.size(), cm);
        List<String> fails = new ArrayList<>();
        // 相干度只作报告：单条山脉翼部本身方向性强、核部横向羽状沟谷也平行，区分力弱；
        // 平行结构的验收改为直接数平行山脊（见 parallelRanges）
        // 褶皱冲断带只在部分强汇聚造山带发育（真实地球也如此），单种子窗内稀少/缺失不判失败
        return fails;
    }

    // ===== 2e. 陆地地貌比例（局地起伏：512 格窗内高差）=====

    static List<String> reliefMix(long seed) {
        java.util.Random r = new java.util.Random(seed ^ 0x2E11EFL);
        int n = 0;
        int[] c = new int[5];
        while (n < 2500) {
            double x = r.nextDouble() * 60000 - 30000, z = r.nextDouble() * 60000 - 30000;
            if (MacroTerrain.height(x, z) < 66) continue;
            n++;
            double mn = 1e9, mx = -1e9;
            for (int j = -4; j <= 4; j++) for (int i = -4; i <= 4; i++) {
                double h = MacroTerrain.height(x + i * 64, z + j * 64);
                mn = Math.min(mn, h); mx = Math.max(mx, h);
            }
            double rel = mx - mn;
            c[rel < 20 ? 0 : rel < 50 ? 1 : rel < 100 ? 2 : rel < 200 ? 3 : 4]++;
        }
        double[] p = new double[5];
        for (int i = 0; i < 5; i++) p[i] = 100.0 * c[i] / n;
        System.out.printf(Locale.ROOT, "[地貌] 陆地局地起伏：平原<20 %.0f%% 缓丘20-50 %.0f%% 丘陵50-100 %.0f%% 低山100-200 %.0f%% 高山>200 %.0f%%%n",
            p[0], p[1], p[2], p[3], p[4]);
        List<String> fails = new ArrayList<>();
        if (p[0] > 45) fails.add(String.format(Locale.ROOT, "seed %d：平原 %.0f%% > 45（地貌过平）", seed, p[0]));
        if (p[2] + p[3] + p[4] < 25) fails.add(String.format(Locale.ROOT, "seed %d：丘陵+山地 %.0f%% < 25", seed, p[2] + p[3] + p[4]));
        return fails;
    }

    // ===== 2f. 平行山系（横断山型）：沿各方向断面数显著山脊（突起 ≥40 格）=====

    static int ridgeCount(double[] h) {
        return ridgeCount(h, 40);
    }

    static int ridgeCount(double[] h, double prom) {
        int cnt = 0;
        int n = h.length;
        for (int i = 10; i < n - 10; i++) {
            boolean max = true;
            for (int k = -10; k <= 10 && max; k++) if (h[i + k] > h[i]) max = false;
            if (!max) continue;
            double lmin = h[i], rmin = h[i];
            for (int k = 1; k < 40 && i - k >= 0; k++) lmin = Math.min(lmin, h[i - k]);
            for (int k = 1; k < 40 && i + k < n; k++) rmin = Math.min(rmin, h[i + k]);
            if (h[i] - lmin >= prom && h[i] - rmin >= prom) cnt++;
        }
        return cnt;
    }

    static boolean hdCore(double x, double z) {
        for (int k = 0; k < 4; k++) {
            double an = Math.PI / 2 * k;
            double xx = x + 800 * Math.cos(an), zz = z + 800 * Math.sin(an);
            if (MacroTerrain.landformWeights(xx, zz)[0] < 0.3 || MacroTerrain.height(xx, zz) < 70) return false;
        }
        return true;
    }

    static List<String> parallelRanges(long seed) {
        // 全图随机取点、彼此相距 ≥2500（按扫描序取会全挤在地图一角的同一片弱区）
        List<double[]> hdPts = new ArrayList<>(), brPts = new ArrayList<>();
        java.util.Random rnd = new java.util.Random(seed ^ 0x4D4DL);
        for (int t = 0; t < 40000 && (hdPts.size() < 12 || brPts.size() < 12); t++) {
            double x = rnd.nextInt(60000) - 30000, z = rnd.nextInt(60000) - 30000;
            double[] w = MacroTerrain.landformWeights(x, z);
            // 0080：大陆缩小后压扭带常一半伸进海里/取点落在带边缘 → 只在山系腹地（中心与 ±800 格四点都在带内、在陆上）取窗
            if (w[0] > 0.6 && hdPts.size() < 12 && farFrom(hdPts, x, z) && MacroTerrain.height(x, z) > 100 && hdCore(x, z))
                hdPts.add(new double[] {x, z});
            if (w[1] > 0.6 && brPts.size() < 12 && farFrom(brPts, x, z) && MacroTerrain.height(x, z) > 63) brPts.add(new double[] {x, z});
        }
        List<double[]> foldPts = new ArrayList<>();
        for (int t = 0; t < 40000 && foldPts.size() < 12; t++) {
            double x = rnd.nextInt(60000) - 30000, z = rnd.nextInt(60000) - 30000;
            if (MacroTerrain.foldHeight(x, z) > 12 && farFrom(foldPts, x, z)) foldPts.add(new double[] {x, z});
        }
        double hdMean = maxRidges(hdPts, 40), brMean = maxRidges(brPts, 30), foldMean = maxRidges(foldPts, 12);
        System.out.printf(Locale.ROOT, "[山系] 平行山脊（断面最多显著山脊均值）：横断型窗 %d 个 %.1f 条（突出≥40）；褶皱带窗 %d 个 %.1f 条（≥12）；盆岭窗 %d 个 %.1f 条（≥30）%n",
            hdPts.size(), hdMean, foldPts.size(), foldMean, brPts.size(), brMean);
        List<String> fails = new ArrayList<>();
        if (hdPts.size() >= 3 && hdMean < 3)
            fails.add(String.format(Locale.ROOT, "seed %d：横断型平行山系不足 3 列（%.1f）", seed, hdMean));
        // 0080c：上限——多列平行高山在地球上是少数（横断山型），不能成为山地的主流形态
        java.util.Random rs = new java.util.Random(seed ^ 0x4DF0L);
        int nl = 0, mtn = 0, hdm = 0;
        while (nl < 5000) {
            double x = rs.nextDouble() * 60000 - 30000, z = rs.nextDouble() * 60000 - 30000;
            if (MacroTerrain.height(x, z) < 63) continue;
            nl++;
            if (MacroTerrain.lastComponents(x, z)[1] > 40) {
                mtn++;
                if (MacroTerrain.landformWeights(x, z)[0] > 0.3) hdm++;
            }
        }
        double hdShare = 100.0 * hdm / Math.max(1, mtn);
        System.out.printf(Locale.ROOT, "[山系] 横断型平行山列占山区（构造增量>40）%.1f%%（上限 8）%n", hdShare);
        if (mtn > 200 && hdShare > 8)
            fails.add(String.format(Locale.ROOT, "seed %d：横断型平行山列占山区 %.1f%% > 8（过多）", seed, hdShare));
        if (foldPts.size() >= 3 && foldMean < 3)
            fails.add(String.format(Locale.ROOT, "seed %d：褶皱带平行背斜不足 3 条（%.1f）", seed, foldMean));
        return fails;
    }

    static boolean farFrom(List<double[]> pts, double x, double z) {
        for (double[] p : pts) if (Math.hypot(p[0] - x, p[1] - z) < 2500) return false;
        return true;
    }

    /** 每个点取 16 个方向、长 3200 的断面，数显著山脊（局部最高且两侧 320 格内落差 ≥40），取最多的方向，再对点平均。 */
    static double maxRidges(List<double[]> pts, double prom) {
        if (pts.isEmpty()) return Double.NaN;
        double sum = 0;
        for (double[] p : pts) {
            int best = 0;
            for (int d = 0; d < 16; d++) {
                double a = Math.PI * d / 16, ux = Math.cos(a), uz = Math.sin(a);
                double[] h = new double[401];
                for (int k = 0; k <= 400; k++) h[k] = MacroTerrain.height(p[0] + (k - 200) * 8 * ux, p[1] + (k - 200) * 8 * uz);
                best = Math.max(best, ridgeCount(h, prom));
            }
            sum += best;
        }
        return sum / pts.size();
    }

    // ===== 3. 构造归因 + 宏观形态 =====

    static List<String> attribution(long seed) {
        int n = 500;
        double step = 120, org = -30000;
        double[][] h = new double[n][n];
        int[][] kind = new int[n][n];
        double[][] fd = new double[n][n];
        double[][] side = new double[n][n];
        IntStream.range(0, n).parallel().forEach(j -> {
            for (int i = 0; i < n; i++) {
                double x = org + i * step, z = org + j * step;
                h[j][i] = MacroTerrain.height(x, z);
                kind[j][i] = MacroTerrain.plateKind(x, z);
                fd[j][i] = MacroTerrain.faultDist(x, z);
                side[j][i] = MacroTerrain.boundarySide(x, z);
            }
        });
        long land = 0, high = 0, highConv = 0, deep = 0, shelf = 0;
        // 各 kind 跨断层剖面：fd 分桶（0-250,250-750,750-1500,1500-3000,3000+）平均 h
        double[][] prof = new double[8][5];
        int[][] cnt = new int[8][5];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            double v = h[j][i];
            if (v >= 63) land++;
            if (v < -20) deep++;
            if (v >= 20 && v < 63) shelf++;
            int kd = kind[j][i];
            boolean conv = kd == MacroTerrain.KIND_COLLISION || kd == MacroTerrain.KIND_SUBDUCTION || kd == MacroTerrain.KIND_ARC;
            if (v >= 220) { high++; if (conv && fd[j][i] < 4000) highConv++; }
            if (kd >= 0) {
                double f = fd[j][i];
                int b = f < 250 ? 0 : f < 750 ? 1 : f < 1500 ? 2 : f < 3000 ? 3 : 4;
                prof[kd][b] += v; cnt[kd][b]++;
            }
        }
        // 分侧剖面（有向坐标：仰冲/陆壳侧为正）——检验"海沟在俯冲侧、山弧在仰冲侧"
        double[] edges = {-1500, -750, -250, 0, 250, 750, 1500, 3000};
        double[][] sp = new double[8][edges.length - 1];
        int[][] sc = new int[8][edges.length - 1];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            int kd = kind[j][i];
            if (kd < 0) continue;
            double sv = side[j][i];
            for (int b = 0; b + 1 < edges.length; b++) {
                if (sv >= edges[b] && sv < edges[b + 1]) { sp[kd][b] += h[j][i]; sc[kd][b]++; break; }
            }
        }
        double tot = n * n;
        System.out.printf(Locale.ROOT, "[宏观] 陆地 %.1f%% 深海(<-20) %.1f%% 陆架(20..63) %.1f%% 高山(≥220) %.2f%%；高山落在汇聚带(fd<4000) %.1f%%%n",
            100 * land / tot, 100 * deep / tot, 100 * shelf / tot, 100 * high / tot, high == 0 ? 0 : 100.0 * highConv / high);
        String[] names = {"碰撞", "俯冲", "洋脊", "走滑", "残余海", "裂谷", "被动", "岛弧"};
        for (int kd = 0; kd < 8; kd++) {
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "[剖面] %-4s", names[kd]));
            int all = 0;
            for (int b = 0; b < 5; b++) {
                all += cnt[kd][b];
                sb.append(cnt[kd][b] == 0 ? "      -" : String.format(Locale.ROOT, " %6.1f", prof[kd][b] / cnt[kd][b]));
            }
            sb.append(String.format(Locale.ROOT, "  (n=%d；fd 桶 0-250/250-750/750-1500/1500-3000/3000+)", all));
            System.out.println(sb);
        }
        String[] sn = {"碰撞", "俯冲", "", "", "", "", "", "岛弧"};
        double[][] mean = new double[8][edges.length - 1];
        for (int kd : new int[] {0, 1, 7}) {
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "[分侧] %-4s", sn[kd]));
            for (int b = 0; b + 1 < edges.length; b++) {
                mean[kd][b] = sc[kd][b] < 20 ? Double.NaN : sp[kd][b] / sc[kd][b];
                sb.append(Double.isNaN(mean[kd][b]) ? "      -" : String.format(Locale.ROOT, " %6.1f", mean[kd][b]));
            }
            sb.append("  (s 桶 −1500/−750/−250/0/250/750/1500/3000，仰冲侧为正)");
            System.out.println(sb);
        }
        List<String> fails = new ArrayList<>();
        // 构造合理性断言（只在样本足够时判）
        double[] sub = mean[1];
        if (!Double.isNaN(sub[1]) && !Double.isNaN(sub[5]) && !(sub[5] > sub[1] + 60 && sub[5] > 63))
            fails.add(String.format(Locale.ROOT, "seed %d：俯冲带结构不成立（仰冲侧 750-1500 %.1f vs 俯冲侧 %.1f）", seed, sub[5], sub[1]));
        double[] arc = mean[7];
        if (!Double.isNaN(arc[1]) && !Double.isNaN(arc[4]) && !(arc[4] > arc[1] + 15))
            fails.add(String.format(Locale.ROOT, "seed %d：岛弧不在仰冲侧（%.1f vs %.1f）", seed, arc[4], arc[1]));
        double[] col = mean[0];
        // 0080：造山高度随汇聚速率（慢速碰撞只成低山），核部均高门 150→120（≈1700 m）
        if (!Double.isNaN(col[4]) && !(col[4] > 120))
            fails.add(String.format(Locale.ROOT, "seed %d：碰撞带核部均高 %.1f < 120", seed, col[4]));
        if (cnt[2][0] > 50 && cnt[2][3] > 50 && !(prof[2][0] / cnt[2][0] > prof[2][3] / cnt[2][3] + 15))
            fails.add(String.format(Locale.ROOT, "seed %d：洋底未随离脊距离加深", seed));
        // 板块结构（0076）：①同一对板块的边界上类型是否随走向变化（欧拉旋转 + 板界折线）；
        // ②板界是否避开大陆（陆地样本落在板界 400 格内的比例 / 全体样本的同比例）；
        // ③板块尺寸分布（前 7 份额）；④热点火山样本数
        long[][] pk = new long[n][n];
        IntStream.range(0, n).parallel().forEach(j -> {
            for (int i = 0; i < n; i++) pk[j][i] = MacroTerrain.plateKey(org + i * step, org + j * step);
        });
        java.util.Map<String, int[]> pairKinds = new java.util.HashMap<>();
        java.util.Map<Long, Integer> area = new java.util.HashMap<>();
        long nearAll = 0, nearLand = 0, landN = 0;
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            area.merge(pk[j][i], 1, Integer::sum);
            boolean near = fd[j][i] < 400;
            if (near) nearAll++;
            if (h[j][i] >= 63) { landN++; if (near) nearLand++; }
            if (i + 1 < n && pk[j][i + 1] != pk[j][i] && kind[j][i] >= 0) {
                long a1 = Math.min(pk[j][i], pk[j][i + 1]), a2 = Math.max(pk[j][i], pk[j][i + 1]);
                pairKinds.computeIfAbsent(a1 + ":" + a2, q -> new int[8])[kind[j][i]]++;
            }
        }
        int longPairs = 0, mixedPairs = 0;
        for (int[] ks : pairKinds.values()) {
            int sum = 0, maxK = 0;
            for (int v : ks) { sum += v; maxK = Math.max(maxK, v); }
            if (sum < 20) continue;
            longPairs++;
            if (maxK < 0.85 * sum) mixedPairs++;
        }
        double nearRatio = (landN == 0 ? 0 : (double) nearLand / landN) / Math.max(1e-9, (double) nearAll / tot);
        java.util.List<Integer> sizes = new java.util.ArrayList<>(area.values());
        sizes.sort(java.util.Collections.reverseOrder());
        double top7 = 0;
        for (int q = 0; q < Math.min(7, sizes.size()); q++) top7 += sizes.get(q);
        // 尺度无关的尺寸分布：最大 20% 的板块占的面积份额（地球：前 3/15 块 ≈ 48%）。窗口边缘被截的板块不计
        double top20 = 0, totIn = 0;
        int nTop = Math.max(1, sizes.size() / 5);
        for (int q = 0; q < sizes.size(); q++) { totIn += sizes.get(q); if (q < nTop) top20 += sizes.get(q); }
        int hsN = 0;
        for (int j = 0; j < n; j += 2) for (int i = 0; i < n; i += 2) if (MacroTerrain.inHotspot(org + i * step, org + j * step)) hsN++;
        System.out.printf(Locale.ROOT, "[板块] 最大 20%% 板块占面积 %.0f%%%n", 100 * top20 / totIn);
        System.out.printf(Locale.ROOT, "[板块] %d 块，前7份额 %.1f%%；长边界 %d 对中类型沿走向变化 %d 对（%.0f%%）；板界近陆比 %.2f（<1=板界避开大陆）；热点火山样本 %d%n",
            area.size(), 100 * top7 / tot, longPairs, mixedPairs, longPairs == 0 ? 0 : 100.0 * mixedPairs / longPairs, nearRatio, hsN);
        double landPct = 100 * land / tot;
        if (landPct < 33 || landPct > 57) fails.add(String.format(Locale.ROOT, "seed %d：陆地 %.1f%% 不在 33-57（设计 ~45%%，可玩性优先于地球 29%%）", seed, landPct));
        if (longPairs > 0 && mixedPairs < 0.25 * longPairs)
            fails.add(String.format(Locale.ROOT, "seed %d：边界类型沿走向几乎不变（%d/%d）", seed, mixedPairs, longPairs));
        if (nearRatio > 0.85)
            fails.add(String.format(Locale.ROOT, "seed %d：板界未避开大陆（近陆比 %.2f）", seed, nearRatio));
        if (top20 / totIn < 0.40)
            fails.add(String.format(Locale.ROOT, "seed %d：板块尺寸过于均匀（最大 20%% 板块只占 %.0f%%）", seed, 100 * top20 / totIn));
        if (high > 0 && highConv < 0.7 * high) fails.add(String.format(Locale.ROOT, "seed %d：高山只有 %.0f%% 由汇聚边界解释", seed, 100.0 * highConv / high));
        return fails;
    }

    // ===== 3b. 地球对照（0080）：高程分布、最高点、陆架分型、洋内边界组成、海岸分形 =====
    // 换算：垂直 1 格 = 22 m（0114 统一口径，与气温递减 0.143 °C/格一致；原 30 m）；水平 1 格 ≈ 0.83 km（纬度周期 24000 = 赤道→极→赤道）
    static final double M_PER_BLOCK = 22;

    static List<String> earthCompare(long seed) {
        List<String> fails = new ArrayList<>();
        int n = 400;
        double step = 150, org = -30000;
        double[][] h = new double[n][n];
        IntStream.range(0, n).parallel().forEach(j -> {
            for (int i = 0; i < n; i++) h[j][i] = MacroTerrain.height(org + i * step, org + j * step);
        });
        double land = 0, sum = 0, max = -1e9;
        int below500 = 0, above2000 = 0, above4000 = 0;
        for (double[] r : h) for (double v : r) {
            max = Math.max(max, v);
            if (v < 63) continue;
            double m = (v - 63) * M_PER_BLOCK;
            land++; sum += m;
            if (m < 500) below500++;
            if (m > 2000) above2000++;
            if (m > 4000) above4000++;
        }
        double mean = sum / land, p500 = 100 * below500 / land, p2k = 100 * above2000 / land, p4k = 100 * above4000 / land;
        // 陆架：海岸点到 −200 m 等深线的最近距离，按离板界远近分活动/被动
        java.util.Random r = new java.util.Random(seed ^ 0x5E1FL);
        double[] sw = new double[2];
        int[] sn = new int[2];
        for (int t = 0; t < 3000000 && (sn[0] < 60 || sn[1] < 60); t++) {
            double x = org + r.nextDouble() * n * step, z = org + r.nextDouble() * n * step;
            if (Math.abs(MacroTerrain.height(x, z) - 63) > 1.0) continue;
            double fdv = MacroTerrain.faultDist(x, z);
            int kd = MacroTerrain.plateKind(x, z);
            // 0080d：活动陆缘按"俯冲型海岸"分类（只按离板界距离会把转换/裂谷海岸也算进来，口径偏宽）
            int cls = (kd == MacroTerrain.KIND_SUBDUCTION || kd == MacroTerrain.KIND_ARC) && fdv < 1500 ? 0
                : (kd < 0 || kd == MacroTerrain.KIND_PASSIVE) && fdv > 3800 ? 1 : -1;
            if (cls < 0 || sn[cls] >= 60) continue;
            double best = 1e9;
            for (int d = 0; d < 16; d++) {
                double an = Math.PI * 2 * d / 16;
                for (int k = 1; k < 300; k++) {
                    if (MacroTerrain.height(x + Math.cos(an) * k * 10, z + Math.sin(an) * k * 10) < 63 - 200.0 / M_PER_BLOCK) { best = Math.min(best, k * 10); break; }
                }
            }
            if (best < 1e9) { sw[cls] += best; sn[cls]++; }
        }
        double shA = sw[0] / Math.max(1, sn[0]) * 0.83, shP = sw[1] / Math.max(1, sn[1]) * 0.83;
        // 洋底边界组成
        int[] kc = new int[8];
        int kn = 0;
        for (int t = 0; t < 400000 && kn < 1200; t++) {
            double x = org + r.nextDouble() * n * step, z = org + r.nextDouble() * n * step;
            if (MacroTerrain.faultDist(x, z) > 150) continue;
            int k = MacroTerrain.plateKind(x, z);
            if (k < 0 || MacroTerrain.crustValue(x, z) >= 0.3) continue;
            kc[k]++; kn++;
        }
        double ridgeP = 100.0 * kc[MacroTerrain.KIND_RIDGE] / Math.max(1, kn), arcP = 100.0 * kc[MacroTerrain.KIND_ARC] / Math.max(1, kn);
        System.out.printf(Locale.ROOT, "[地球] 陆地均高 %.0f m（地球 ~840）；<500 m %.0f%%（~47）；>2000 m %.0f%%（~14）；>4000 m %.1f%%（~3）；最高 y=%.1f（须 < 450）%n",
            mean, p500, p2k, p4k, max);
        System.out.printf(Locale.ROOT, "[地球] 陆架宽：俯冲型海岸 %.0f km / 被动陆缘 %.0f km（地球 ~30 / ~150）；洋底边界：洋脊 %.0f%% 洋内岛弧 %.0f%%（地球洋脊为主、岛弧 ~15）%n",
            shA, shP, ridgeP, arcP);
        if (max >= 450) fails.add(String.format(Locale.ROOT, "seed %d：地形最高 %.1f >= 450（最高值须 < 450）", seed, max));
        if (mean < 450 || mean > 1400) fails.add(String.format(Locale.ROOT, "seed %d：陆地均高 %.0f m 不在 450-1400", seed, mean));
        if (p500 < 30) fails.add(String.format(Locale.ROOT, "seed %d：500 m 以下陆地 %.0f%% < 30（低平原不足）", seed, p500));
        if (p2k > 22) fails.add(String.format(Locale.ROOT, "seed %d：2000 m 以上陆地 %.0f%% > 22（整体过高）", seed, p2k));
        // 陆架分型只报告：按离板界距离分活动/被动的口径不稳（转换/裂谷附近的海岸也算"活动"），样本少时波动大
        if (kn > 200 && !(ridgeP > arcP * 1.5))
            fails.add(String.format(Locale.ROOT, "seed %d：洋底边界以岛弧为主（洋脊 %.0f%% vs 岛弧 %.0f%%）", seed, ridgeP, arcP));
        return fails;
    }

    // ===== 渲染 =====

    static void renderOverview(long seed, String out) throws Exception {
        render(seed, out + "/overview_" + seed + ".png", 0, 0, 60000, 900);
        render(seed, out + "/mid_" + seed + ".png", 0, 0, 12000, 900);
        // 最高峰附近 2400² 近景（3 格/像素）：山体平滑度目视
        double bx = 0, bz = 0, bh = -1e9;
        for (int j = 0; j < 300; j++) for (int i = 0; i < 300; i++) {
            double x = -30000 + i * 200, z = -30000 + j * 200, v = MacroTerrain.height(x, z);
            if (v > bh) { bh = v; bx = x; bz = z; }
        }
        render(seed, out + "/peak_" + seed + ".png", bx, bz, 2400, 800);
        System.out.printf(Locale.ROOT, "[渲染] 最高峰近景中心 (%.0f,%.0f) h=%.1f%n", bx, bz, bh);
    }

    static void render(long seed, String path, double cx, double cz, double extent, int px) throws Exception {
        double step = extent / px;
        double[][] h = new double[px][px];
        IntStream.range(0, px).parallel().forEach(j -> {
            for (int i = 0; i < px; i++) h[j][i] = MacroTerrain.height(cx - extent / 2 + i * step, cz - extent / 2 + j * step);
        });
        BufferedImage img = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < px; j++) for (int i = 0; i < px; i++) {
            double v = h[j][i];
            int r, g, b;
            if (v < 63) {
                double t = Math.max(0, Math.min(1, (v + 56) / 119.0));
                r = (int) (10 + 50 * t); g = (int) (30 + 110 * t); b = (int) (90 + 140 * t);
            } else {
                double t = Math.max(0, Math.min(1, (v - 63) / 300.0));
                if (t < 0.25) { double u = t / 0.25; r = (int) (60 + 90 * u); g = (int) (140 + 40 * u); b = (int) (60 + 20 * u); }
                else if (t < 0.6) { double u = (t - 0.25) / 0.35; r = (int) (150 + 30 * u); g = (int) (180 - 70 * u); b = (int) (80 - 20 * u); }
                else { double u = (t - 0.6) / 0.4; r = (int) (180 + 75 * u); g = (int) (110 + 145 * u); b = (int) (60 + 195 * u); }
                // 山体阴影（NW 光照，按真实格距的坡度）
                if (i > 0 && j > 0) {
                    double sh = ((h[j][i] - h[j][i - 1]) + (h[j][i] - h[j - 1][i])) / step;
                    double f = Math.max(0.55, Math.min(1.35, 1.0 + sh * 3.0));
                    r = (int) Math.min(255, r * f); g = (int) Math.min(255, g * f); b = (int) Math.min(255, b * f);
                }
            }
            img.setRGB(i, j, (r << 16) | (g << 8) | b);
        }
        ImageIO.write(img, "png", new File(path));
    }
}
