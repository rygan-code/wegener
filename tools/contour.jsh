import com.wegener.terrain.macro.MacroTerrain;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

MacroTerrain.bindSeed(2115L);
int N = 500; double STEP = 16.0, ORG = -4000.0;
double[][] h = new double[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
    h[j][i] = MacroTerrain.height(ORG + i * STEP, ORG + j * STEP);

int INTERVAL = 16;  // 等高距
BufferedImage img = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    double v = h[j][i];
    int rgb;
    if (v < 63) {
        // 水体：深度渐变蓝
        double t = Math.min(1, (63 - v) / 130.0);
        int r = (int)(110 - 90 * t), g = (int)(170 - 130 * t), b = (int)(215 - 125 * t);
        rgb = r << 16 | g << 8 | b;
    } else {
        // 陆地分层设色
        double a = v - 63;
        int r, g, bl;
        if (a < 40) { r = 110; g = 170; bl = 80; }
        else if (a < 120) { double t = (a - 40) / 80.0; r = (int)(150 - 0 * t); g = (int)(165 - 55 * t); bl = (int)(95 - 15 * t); }
        else { double t = Math.min(1, (a - 120) / 180.0); r = (int)(150 + 85 * t); g = (int)(110 + 125 * t); bl = (int)(80 + 155 * t); }
        rgb = r << 16 | g << 8 | bl;
    }
    // 等高线：检查右侧和下侧邻居是否跨过等高线间隔
    int cv = (int) Math.floorDiv((long) v, INTERVAL);
    if (i < N - 1) {
        int cr = (int) Math.floorDiv((long) h[j][i+1], INTERVAL);
        if (cr != cv) {
            int r2 = (rgb >> 16) & 0xFF, g2 = (rgb >> 8) & 0xFF, b2 = rgb & 0xFF;
            rgb = (int)(r2 * 0.55) << 16 | (int)(g2 * 0.55) << 8 | (int)(b2 * 0.55);
        }
    }
    if (j < N - 1) {
        int cd = (int) Math.floorDiv((long) h[j+1][i], INTERVAL);
        if (cd != cv) {
            int r2 = (rgb >> 16) & 0xFF, g2 = (rgb >> 8) & 0xFF, b2 = rgb & 0xFF;
            rgb = (int)(r2 * 0.55) << 16 | (int)(g2 * 0.55) << 8 | (int)(b2 * 0.55);
        }
    }
    // 海岸线：一侧海一侧陆
    boolean isLand = v >= 63;
    if (i < N - 1 && (h[j][i+1] >= 63) != isLand) {
        rgb = 10 << 16 | 30 << 8 | 70;  // 深蓝海岸线
    }
    if (j < N - 1 && (h[j+1][i] >= 63) != isLand) {
        rgb = 10 << 16 | 30 << 8 | 70;
    }
    img.setRGB(i, j, rgb);
}
ImageIO.write(img, "png", new File("run/wegener-maps/contour-8000.png"));
System.out.println("contour: run/wegener-maps/contour-8000.png");
/exit
