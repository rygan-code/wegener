// 0052 渲染：安第斯型陆缘特写（kind1 弧山 ≥230，6 步内任意方向有海）
import com.wegener.terrain.macro.MacroTerrain;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

MacroTerrain.bindSeed(2115L);
int N = 1000; double STEP = 50.0, ORG = -25000.0;
double[][] h = new double[N][N];
int[][] kind = new int[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    double x = ORG + i * STEP, z = ORG + j * STEP;
    h[j][i] = MacroTerrain.height(x, z);
    kind[j][i] = MacroTerrain.plateKind(x, z);
}
double mx = 0, mz = 0; boolean found = false;
outer:
for (int j = 8; j < N - 8; j++) for (int i = 8; i < N - 8; i++) {
    if (kind[j][i] != 1 || h[j][i] < 230) continue;
    for (int dj = -6; dj <= 6 && !found; dj++) for (int di = -6; di <= 6; di++) {
        if (h[j + dj][i + di] < 0) { mx = ORG + i * STEP; mz = ORG + j * STEP; found = true; break; }
    }
    if (found) break outer;
}
System.out.printf("margin @ (%.0f, %.0f) found=%b%n", mx, mz, found);
if (found) {
    int DN = 800; double DS = 15.0, DORG = -DN * DS / 2;
    double[][] d = new double[DN][DN];
    for (int j = 0; j < DN; j++) for (int i = 0; i < DN; i++)
        d[j][i] = MacroTerrain.height(mx + DORG + i * DS, mz + DORG + j * DS);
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
    ImageIO.write(di, "png", new File("run/wegener-maps/margin-detail-0052.png"));
    System.out.println("margin-detail-0052.png OK");
}
/exit
