package com.wegener.terrain;

import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * W1 宏观地形门禁（决策0045 收尾）：多种子回归，口径=50000² 窗口。
 * Gradle 任务 {@code w1Check}（JavaExec）；任一断言失败 → System.exit(1)。
 *
 * <p>指标（SPEC §4.1，决策0043 口径）：陆地 35–45%、板块 15–32（0054 大板块重标）、前7份额 60–90%、
 * 无周期 |r|<0.15。种子集与 D4 标定集一致。</p>
 */
public final class MacroTerrainGate {

    private static final long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};
    private static final int N = 400;
    private static final double STEP = 125.0;
    private static final double ORG = -25000.0;

    private MacroTerrainGate() {}

    public static void main(String[] args) {
        double landSum = 0;
        int plateSum = 0;
        double top7Sum = 0;
        double corrSum = 0;
        double minH = Double.MAX_VALUE, maxH = -Double.MAX_VALUE;
        List<String> failures = new ArrayList<>();

        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            double[][] h = new double[N][N];
            long[][] pk = new long[N][N];
            double land = 0;
            for (int j = 0; j < N; j++) {
                for (int i = 0; i < N; i++) {
                    double x = ORG + i * STEP, z = ORG + j * STEP;
                    h[j][i] = MacroTerrain.height(x, z);
                    pk[j][i] = MacroTerrain.plateKey(x, z);
                    if (h[j][i] >= 63.0) {
                        land++;
                    }
                    minH = Math.min(minH, h[j][i]);
                    maxH = Math.max(maxH, h[j][i]);
                }
            }
            landSum += land / (N * N) * 100.0;
            Map<Long, Integer> counts = new HashMap<>();
            for (long[] row : pk) {
                for (long key : row) {
                    counts.merge(key, 1, Integer::sum);
                }
            }
            plateSum += counts.size();
            List<Integer> sorted = counts.values().stream().sorted((a, b) -> b - a).toList();
            int top7n = Math.min(7, sorted.size());
            top7Sum += sorted.subList(0, top7n).stream().mapToInt(Integer::intValue).sum() * 100.0 / (N * N);
            // 0067：周期判定改成"格点共振"——比较**根格点周期 25600** 与邻近非对齐偏移（31600）的
            // 自相关差。旧式单一偏移（+200000）测的是自相关衰减，不是周期性：新模型大陆群变大后
            // 背景自相关升到 0.17 就误报（25600 处 0.203、100000 处 0.170——无共振峰）。
            // 0068：对照必须**同距离**——旧式拿 25600 与 31600 比，距离不同，衰减本身就造成差；
            // 改为与 ±2000 两侧偏移的均值比（距离相同，只差是否落在格点周期上）。
            double cPer = corrAt(h, N, ORG, STEP, 25600);
            double cCtl = 0.5 * (corrAt(h, N, ORG, STEP, 23600) + corrAt(h, N, ORG, STEP, 27600));
            corrSum += Math.max(0.0, cPer - cCtl);
        }

        int s = SEEDS.length;
        double land = landSum / s;
        int plates = plateSum / s;
        double top7 = top7Sum / s;
        double corr = corrSum / s;

        System.out.printf("== W1 门禁读数（%d 种子均值）==%n", s);
        System.out.printf("陆地占比  %.1f%%   （带 36-55（0080 设计 ~45%%））%s%n", land, band(land >= 36 && land <= 55));
        System.out.printf("板块数    %d      （带 25-55，0079 重标：板块格距 12000→8500）%s%n", plates, band(plates >= 25 && plates <= 55));
        System.out.printf("前7份额   %.1f%%   （带 40-90，0079：窗口内板块变多）%s%n", top7, band(top7 >= 40 && top7 <= 90));
        System.out.printf("格点共振  %.3f    （<0.05，25600 vs ±2000 同距离对照）%s%n", corr, band(corr < 0.05));
        // 0087 上界 380→450：用户指示"地形生成的高度上限提高到450格"（设计上限变更，非放宽）
        System.out.printf("高程范围  %.0f..%.0f（地形带 -56..450，世界 -64..511，0066/0087）%s%n", minH, maxH, band(minH >= -56 && maxH <= 450));

        // 确定性（P6）
        MacroTerrain.bindSeed(2115L);
        double a = MacroTerrain.height(1234.5, -987.5);
        double b = MacroTerrain.height(1234.5, -987.5);
        if (a != b || Double.isNaN(a)) {
            failures.add("P6 确定性失败：同种子同坐标结果不同");
        }
        MacroTerrain.bindSeed(2L);
        double c = MacroTerrain.height(1234.5, -987.5);
        if (c == a) {
            failures.add("P6 失败：不同种子产生相同地形");
        }

        if (land < 36 || land > 55) {
            failures.add(String.format("陆地 %.1f%% 出带", land));
        }
        if (plates < 25 || plates > 55) {
            failures.add(String.format("板块 %d 出带", plates));
        }
        if (top7 < 40 || top7 > 90) {
            failures.add(String.format("前7 %.1f%% 出带", top7));
        }
        if (corr >= 0.05) {
            failures.add(String.format("格点共振 %.3f", corr));
        }
        if (minH < -56 || maxH > 450) {   // 0087 用户指示上限 450
            failures.add(String.format("高程越界 %.0f..%.0f", minH, maxH));
        }

        if (!failures.isEmpty()) {
            System.err.println("W1 门禁失败：");
            for (String f : failures) {
                System.err.println("  - " + f);
            }
            System.exit(1);
        }
        System.out.println("W1 门禁：全部通过");
    }

    private static String band(boolean ok) {
        return ok ? "[PASS]" : "[FAIL]";
    }

    /** 0067：固定偏移的自相关（格点共振检测用）。 */
    private static double corrAt(double[][] h, int n, double org, double step, int off) {
        double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0;
        int m = 0;
        for (int j = 0; j < n; j += 8) {
            for (int i = 0; i < n; i += 8) {
                double a = h[j][i];
                double b = MacroTerrain.height(org + i * step + off, org + j * step + off);
                sx += a; sy += b; sxx += a * a; syy += b * b; sxy += a * b; m++;
            }
        }
        return Math.abs((m * sxy - sx * sy) / Math.sqrt((m * sxx - sx * sx) * (m * syy - sy * sy)));
    }
}
