// W1 分形重写后的板块/海陆统计探针（决策0030）：直接驱动生产代码，零镜像偏差
// 用法: jshell --class-path build/classes/java/main tools/plate_stats.jsh
import com.wegener.terrain.macro.MacroTerrain;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

long SEED = 2115L;
MacroTerrain.bindSeed(SEED);

// 1) 大窗采样（40000x40000，步40 → 1000x1000）
int N = 1000; double STEP = 40.0, ORG = -20000.0;
double[][] h = new double[N][N]; double[][] crust = new double[N][N]; long[][] pk = new long[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    double x = ORG + i * STEP, z = ORG + j * STEP;
    h[j][i] = MacroTerrain.height(x, z);
    crust[j][i] = MacroTerrain.crustValue(x, z);
    pk[j][i] = MacroTerrain.plateKey(x, z);
}
double land = 0; for (double[] r : h) for (double v : r) if (v >= 63.0) land++;
System.out.printf("大窗 40000² 陆地占比: %.1f%%  (目标 35-45)%n", land / (N * N) * 100);

// 阈值标定建议：CRUST_THRESHOLD 应设为 crust 的 (1-0.40) 分位
double[] c = new double[N * N]; int k = 0;
for (double[] r : crust) for (double v : r) c[k++] = v;
java.util.Arrays.sort(c);
System.out.printf("标定: 目标40%%陆地的 CRUST_THRESHOLD ≈ %.3f  (当前 0.08)%n", c[(int) (0.60 * c.length)]);

// 2) 板块统计（每 24000² 窗口：板块数、前7份额）
int wins = 0; double top7sum = 0; int plateCountSum = 0;
for (int wz0 = -24000; wz0 <= 12000; wz0 += 24000) for (int wx0 = -24000; wx0 <= 12000; wx0 += 24000) {
    var counts = new java.util.HashMap<Long, Integer>();
    for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
        double x = ORG + i * STEP, z = ORG + j * STEP;
        if (x >= wx0 && x < wx0 + 24000 && z >= wz0 && z < wz0 + 24000)
            counts.merge(pk[j][i], 1, Integer::sum);
    }
    int total = counts.values().stream().mapToInt(Integer::intValue).sum();
    var sorted = counts.values().stream().sorted(java.util.Comparator.reverseOrder()).toList();
    double top7 = sorted.size() >= 7 ? sorted.subList(0, 7).stream().mapToInt(Integer::intValue).sum() / (double) total : 1.0;
    wins++; top7sum += top7; plateCountSum += counts.size();
}
System.out.printf("每24000²窗口统计: 平均板块数 %d (口径40-55), 前7份额 %.1f%% (口径60-90)%n", plateCountSum / wins, top7sum / wins * 100);

// 3) 无周期验证：相距 20 万格的两个 24000² 窗高程相关性
double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0; int m = 0;
for (int j = 0; j < N; j += 4) for (int i = 0; i < N; i += 4) {
    double x = ORG + i * STEP, z = ORG + j * STEP;
    if (x >= -24000 && x < 0 && z >= -24000 && z < 0) {
        double a = h[j][i];
        double b = MacroTerrain.height(x + 200000, z + 200000);
        sx += a; sy += b; sxx += a * a; syy += b * b; sxy += a * b; m++;
    }
}
double corr = (m * sxy - sx * sy) / Math.sqrt((m * sxx - sx * sx) * (m * syy - sy * sy));
System.out.printf("无周期验证: 相距20万格窗口高程相关系数 %.3f (应≈0)%n", corr);

// 4) 概览图（同高程配色）
BufferedImage img = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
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
}
ImageIO.write(img, "png", new File("run/wegener-maps/overview-fractal-s" + SEED + ".png"));
System.out.println("概览图: run/wegener-maps/overview-fractal-s" + SEED + ".png");

// 5) 纯海陆二值图（无构造着色，评估海陆轮廓本身）
BufferedImage ls = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
    ls.setRGB(i, j, h[j][i] >= 63.0 ? (90 << 16 | 140 << 8 | 80) : (60 << 16 | 110 << 8 | 170));
ImageIO.write(ls, "png", new File("run/wegener-maps/landsea-s" + SEED + ".png"));
System.out.println("海陆图: run/wegener-maps/landsea-s" + SEED + ".png");

// 6) 板块着色图（评估板块分区本身：相邻关系/尺寸分布）
BufferedImage pl = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    long k = pk[j][i];
    int r = (int) ((k >>> 40) & 0xFF), g = (int) ((k >>> 24) & 0xFF), b = (int) ((k >>> 8) & 0xFF);
    pl.setRGB(i, j, (r << 16) | (g << 8) | b);
}
ImageIO.write(pl, "png", new File("run/wegener-maps/plates-s" + SEED + ".png"));
System.out.println("板块图: run/wegener-maps/plates-s" + SEED + ".png");
/exit
