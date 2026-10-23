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
        if (a < 30) { double t = a / 30.0;
            r = sl(90, 130, t); g = sl(150, 155, t); b = sl(80, 75, t);
        } else if (a < 100) { double t = (a - 30) / 70.0;
            r = sl(130, 165, t); g = sl(155, 145, t); b = sl(75, 70, t);
        } else if (a < 250) { double t = (a - 100) / 150.0;
            r = sl(165, 200, t); g = sl(145, 185, t); b = sl(70, 190, t);
        } else { double t = Math.min(1, (a - 250) / 200.0);
            r = sl(200, 245, t); g = sl(185, 245, t); b = sl(190, 250, t);
        }
    }
    // Hillshade
    double hx = (i > 0 && i < N - 1) ? (h[j][i+1] - h[j][i-1]) / (2 * STEP) : 0;
    double hz = (j > 0 && j < N - 1) ? (h[j+1][i] - h[j-1][i]) / (2 * STEP) : 0;
    double slope = Math.sqrt(hx * hx + hz * hz);
    double aspect = Math.atan2(hz, hx);
    double diff = Math.cos(aspect - Math.PI * 1.25);
    double shade = 0.6 + 0.4 * (0.5 + 0.5 * diff * Math.min(1, slope * 3.0));
    r *= shade; g *= shade; b *= shade;
    img.setRGB(i, j, (int)Math.max(0, Math.min(255, r)) << 16 | (int)Math.max(0, Math.min(255, g)) << 8 | (int)Math.max(0, Math.min(255, b)));
}
ImageIO.write(img, "png", new File("run/wegener-maps/zoom-shaded.png"));
System.out.println("shaded: run/wegener-maps/zoom-shaded.png");
double sl(double a, double b, double t) {
    t = Math.max(0, Math.min(1, t));
    return a + (b - a) * t * t * (3 - 2 * t);
}
/exit
