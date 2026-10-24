// 0053 渲染：三视图（2115）+ 活动陆缘特写 + 洋中脊特写（等高线分层设色）
// 用法: jshell --class-path build/classes/java/main tools/render_0053.jsh
import com.wegener.terrain.macro.MacroTerrain;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

MacroTerrain.bindSeed(2115L);
// ===== 1. 三视图 50000² =====
int N = 1000; double STEP = 50.0, ORG = -25000.0;
double[][] h = new double[N][N];
int[][] kind = new int[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    double x = ORG + i * STEP, z = ORG + j * STEP;
    h[j][i] = MacroTerrain.height(x, z);
    kind[j][i] = MacroTerrain.plateKind(x, z);
}
new File("run/wegener-maps").mkdirs();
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
    long k = MacroTerrain.plateKey(ORG + i * STEP, ORG + j * STEP);
    pl.setRGB(i, j, (int) (((k >>> 40) & 0xFF) << 16 | ((k >>> 24) & 0xFF) << 8 | ((k >>> 8) & 0xFF)));
}
ImageIO.write(img, "png", new File("run/wegener-maps/overview-0053.png"));
ImageIO.write(ls, "png", new File("run/wegener-maps/landsea-0053.png"));
ImageIO.write(pl, "png", new File("run/wegener-maps/plates-0053.png"));
System.out.println("三视图 OK");

// ===== 2. 找特写位置：安第斯型陆缘（kind1 且弧山≥250 邻海）与洋中脊（kind2 洋中 h≥0）=====
double mx = 0, mz = 0, rx = 0, rz = 0; boolean foundM = false, foundR = false;
for (int j = 3; j < N - 3 && !(foundM && foundR); j += 3) for (int i = 3; i < N - 3; i += 3) {
    double x = ORG + i * STEP, z = ORG + j * STEP;
    if (!foundM && kind[j][i] == 1 && h[j][i] >= 250
        && h[j][i - 3] < 0 && h[j][i + 3] < 63 && h[j + 3][i] < 63) {   // 弧山且西/南 3 步(450格)内有海
        mx = x; mz = z; foundM = true;
    }
    if (!foundR && kind[j][i] == 2 && h[j][i] >= 0 && h[j][i] < 63
        && h[j][i - 3] < -25 && h[j][i + 3] < -25) {                    // 脊顶且两侧深渊
        rx = x; rz = z; foundR = true;
    }
}
System.out.printf("margin 特写 @ (%.0f, %.0f) found=%b%n", mx, mz, foundM);
System.out.printf("ridge   特写 @ (%.0f, %.0f) found=%b%n", rx, rz, foundR);

// ===== 3. 特写渲染（等高线，12000² 步12）=====
for (Object[] cfg : new Object[][]{{"margin-detail-0053.png", mx, mz}, {"ridge-detail-0053.png", rx, rz}}) {
    String name = (String) cfg[0]; double cx = (Double) cfg[1], cz = (Double) cfg[2];
    int DN = 800; double DS = 15.0, DORG = -DN * DS / 2;
    double[][] d = new double[DN][DN];
    for (int j = 0; j < DN; j++) for (int i = 0; i < DN; i++)
        d[j][i] = MacroTerrain.height(cx + DORG + i * DS, cz + DORG + j * DS);
    BufferedImage di = new BufferedImage(DN, DN, BufferedImage.TYPE_INT_RGB);
    int INTERVAL = 14;
    for (int j = 0; j < DN; j++) for (int i = 0; i < DN; i++) {
        double v = d[j][i]; int rgb;
        if (v < 63) { double t = Math.min(1, (63 - v) / 130.0);
            rgb = (int)(110 - 90 * t) << 16 | (int)(170 - 130 * t) << 8 | (int)(215 - 125 * t);
        } else { double a = v - 63; int r, g, bl;
            if (a < 40) { r = 110; g = 170; bl = 80; }
            else if (a < 120) { double t = (a - 40) / 80.0; r = 150; g = (int)(165 - 55 * t); bl = (int)(95 - 15 * t); }
            else { double t = Math.min(1, (a - 120) / 180.0); r = (int)(150 + 85 * t); g = (int)(110 + 125 * t); bl = (int)(80 + 155 * t); }
            rgb = r << 16 | g << 8 | bl;
        }
        int cv = (int) Math.floorDiv((long) v, INTERVAL);
        if (i < DN - 1 && (int) Math.floorDiv((long) d[j][i+1], INTERVAL) != cv) {
            int r2 = (rgb >> 16) & 0xFF, g2 = (rgb >> 8) & 0xFF, b2 = rgb & 0xFF;
            rgb = (int)(r2 * 0.82) << 16 | (int)(g2 * 0.82) << 8 | (int)(b2 * 0.82);
        }
        if (j < DN - 1 && (int) Math.floorDiv((long) d[j+1][i], INTERVAL) != cv) {
            int r2 = (rgb >> 16) & 0xFF, g2 = (rgb >> 8) & 0xFF, b2 = rgb & 0xFF;
            rgb = (int)(r2 * 0.82) << 16 | (int)(g2 * 0.82) << 8 | (int)(b2 * 0.82);
        }
        boolean isLand = v >= 63;
        if (i < DN - 1 && (d[j][i+1] >= 63) != isLand) rgb = 10 << 16 | 30 << 8 | 70;
        if (j < DN - 1 && (d[j+1][i] >= 63) != isLand) rgb = 10 << 16 | 30 << 8 | 70;
        di.setRGB(i, j, rgb);
    }
    ImageIO.write(di, "png", new File("run/wegener-maps/" + name));
    System.out.println(name + " OK");
}
/exit
