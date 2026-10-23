// W1 板块/海陆统计探针（决策0030/0034）：直接驱动生产代码，零镜像偏差；多种子平均（D4）
// 用法: jshell --class-path build/classes/java/main tools/plate_stats.jsh
import com.wegener.terrain.macro.MacroTerrain;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};
double landSum = 0; int plateSum = 0; double top7Sum = 0; double corrSum = 0;
for (long SEED : SEEDS) {
MacroTerrain.bindSeed(SEED);

int N = 1000; double STEP = 50.0, ORG = -25000.0;   // 中心完整 50000² 窗口
double[][] h = new double[N][N]; long[][] pk = new long[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    double x = ORG + i * STEP, z = ORG + j * STEP;
    h[j][i] = MacroTerrain.height(x, z);
    pk[j][i] = MacroTerrain.plateKey(x, z);
}
double land = 0; for (double[] r : h) for (double v : r) if (v >= 63.0) land++;

var counts = new java.util.HashMap<Long, Integer>();
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) counts.merge(pk[j][i], 1, Integer::sum);
int total = counts.values().stream().mapToInt(Integer::intValue).sum();
var sorted = counts.values().stream().sorted(java.util.Comparator.reverseOrder()).toList();
double top7 = sorted.size() >= 7 ? sorted.subList(0, 7).stream().mapToInt(Integer::intValue).sum() / (double) total : 1.0;

double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0; int m = 0;
for (int j = 0; j < N; j += 3) for (int i = 0; i < N; i += 3) {
    double a = h[j][i]; double b = MacroTerrain.height(ORG + i * STEP + 200000, ORG + j * STEP + 200000);
    sx += a; sy += b; sxx += a * a; syy += b * b; sxy += a * b; m++;
}
double corr = (m * sxy - sx * sy) / Math.sqrt((m * sxx - sx * sx) * (m * syy - sy * sy));
System.out.printf("seed=%d: 陆地 %.1f%% | 板块 %d | 前7 %.1f%% | 无周期相关 %.3f%n",
    SEED, land / (N * N) * 100, counts.size(), top7 * 100, corr);
landSum += land / (N * N) * 100; plateSum += counts.size(); top7Sum += top7 * 100; corrSum += Math.abs(corr);

if (SEED == 2115L) {   // 概览三视图只出 2115
    BufferedImage img = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
    BufferedImage ls = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
    BufferedImage pl = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
    for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
        double v = h[j][i]; int rgb;
        if (v < 63) { double t = Math.min(1, (63 - v) / 130.0);
            rgb = ((int) (110 - 90 * t) << 16) | ((int) (170 - 130 * t) << 8) | (int) (215 - 125 * t);
        } else { double a2 = v - 63;
            int r = a2 <= 40 ? (int) (110 + 40 * a2 / 40.0) : a2 <= 120 ? 150 : (int) (150 + 85 * Math.min(1, (a2 - 120) / 180.0));
            int g = a2 <= 40 ? (int) (170 - 5 * a2 / 40.0) : a2 <= 120 ? (int) (165 - 55 * (a2 - 40) / 80.0) : (int) (110 + 125 * Math.min(1, (a2 - 120) / 180.0));
            int b = a2 <= 40 ? (int) (80 + 15 * a2 / 40.0) : a2 <= 120 ? (int) (95 - 15 * (a2 - 40) / 80.0) : (int) (80 + 155 * Math.min(1, (a2 - 120) / 180.0));
            rgb = (r << 16) | (g << 8) | b;
        }
        img.setRGB(i, j, rgb);
        ls.setRGB(i, j, v >= 63.0 ? (90 << 16 | 140 << 8 | 80) : (60 << 16 | 110 << 8 | 170));
        long k = pk[j][i];
        pl.setRGB(i, j, (int) (((k >>> 40) & 0xFF) << 16 | ((k >>> 24) & 0xFF) << 8 | ((k >>> 8) & 0xFF)));
    }
    ImageIO.write(img, "png", new File("run/wegener-maps/overview-fractal-s2115.png"));
    ImageIO.write(ls, "png", new File("run/wegener-maps/landsea-s2115.png"));
    ImageIO.write(pl, "png", new File("run/wegener-maps/plates-s2115.png"));
    System.out.println("三视图已输出 (overview/landsea/plates, 24000²中心窗)");
}
}
int S = SEEDS.length;
System.out.printf("== 多种子平均: 陆地 %.1f%% (35-45) | 板块 %d (40-55) | 前7 %.1f%% (60-90) | 相关 %.3f (≈0) ==%n",
    landSum / S, plateSum / S, top7Sum / S, corrSum / S);
/exit
