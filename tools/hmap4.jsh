import com.wegener.terrain.macro.MacroTerrain;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

MacroTerrain.bindSeed(2115L);
int N = 400; double STEP = 20.0, ORG = -4000.0;
double[][] h = new double[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
    h[j][i] = MacroTerrain.height(ORG + i * STEP, ORG + j * STEP);

BufferedImage img = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    double v = h[j][i];
    double r, g, b;
    if (v < 63) {
        double t = Math.min(1, (63 - v) / 130.0);
        r = 30 + 60 * (1 - t); g = 60 + 90 * (1 - t); b = 120 + 80 * (1 - t);
    } else {
        double a = v - 63;
        if (a < 30) { double t = Math.max(0, Math.min(1, a / 30.0));
            r = 90 + 40 * t * t * (3 - 2 * t); g = 150 + 5 * t; b = 80 - 5 * t;
        } else if (a < 100) { double t = Math.max(0, Math.min(1, (a - 30) / 70.0));
            r = 130 + 35 * t * t * (3 - 2 * t); g = 155 - 10 * t; b = 75 - 5 * t;
        } else if (a < 250) { double t = Math.max(0, Math.min(1, (a - 100) / 150.0));
            r = 165 + 35 * t * t * (3 - 2 * t); g = 145 + 40 * t * t * (3 - 2 * t); b = 70 + 120 * t * t * (3 - 2 * t);
        } else { double t = Math.max(0, Math.min(1, (a - 250) / 200.0));
            r = 200 + 45 * t; g = 185 + 60 * t; b = 190 + 60 * t;
        }
    }
    // Hillshade：光从左上来，用高程差近似
    double hL = i > 0 ? h[j][i-1] : v;
    double hU = j > 0 ? h[j-1][i] : v;
    double dx = (v - hL) / STEP;
    double dz = (v - hU) / STEP;
    double lit = (dx + dz) * 2.0;  // 左上光：左和上更高=迎光面
    double shade = 1.0 + Math.max(-0.4, Math.min(0.4, lit));
    r = Math.max(0, Math.min(255, r * shade));
    g = Math.max(0, Math.min(255, g * shade));
    b = Math.max(0, Math.min(255, b * shade));
    img.setRGB(i, j, (int)r << 16 | (int)g << 8 | (int)b);
}
ImageIO.write(img, "png", new File("run/wegener-maps/zoom-relief.png"));
System.out.println("relief: run/wegener-maps/zoom-relief.png");
/exit
