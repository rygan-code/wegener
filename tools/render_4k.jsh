// 0063i 4096² 一格一像素渲染：Minecraft 地图物品风格的地形图+水文图（离线驱动生产代码=与游戏同源）
// 用法: jshell --class-path build/classes/java/main tools/render_4k.jsh（窗口中心改下方 CX/CZ）
// 注：游戏内 /wegener map step=1 对 4096² 需 ~14h（全管线采样）——离线渲染是唯一可行路径，
//     同源性已由像素对拍证明（99.65%，决策0063 §四）
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.ClimateZone;
import com.wegener.hydro.MacroHydro;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

int CX = -3072, CZ = -4096;   // 赤道溪流窗中心（可改）
int HALF = 2048;              // ±2048 = 4096²
int N = 2 * HALF;             // 4096 像素，1 格 1 像素

MacroTerrain.bindSeed(2115L);
MacroClimate.bindSeed(2115L);
MacroHydro.bindSeed(2115L);
new File("run/wegener-maps").mkdirs();

int rgb(int r, int g, int b) { return (r << 16) | (g << 8) | b; }
int lerp(int c0, int c1, float t) {
    return rgb((int) (((c0 >> 16) & 0xFF) + ((((c1 >> 16) & 0xFF) - ((c0 >> 16) & 0xFF)) * t),
               (int) (((c0 >> 8) & 0xFF) + ((((c0 >> 8) & 0xFF) - ((c0 >> 8) & 0xFF)) * t),
               (int) ((c0 & 0xFF) + (((c1 & 0xFF) - (c0 & 0xFF)) * t));
}

// 群系近似官方配色（Minecraft 地图物品观感；8 格采样——群系场本身 512 帐篷滤波，8 格足够）
int zoneColor(ClimateZone z) {
    switch (z) {
        case WARM_OCEAN: return rgb(40,130,190); case LUKEWARM_OCEAN: return rgb(35,120,185);
        case OCEAN: return rgb(30,105,170); case COLD_OCEAN: return rgb(30,90,160);
        case FROZEN_OCEAN: return rgb(160,200,235);
        case DEEP_LUKEWARM_OCEAN: return rgb(25,85,150); case DEEP_OCEAN: return rgb(20,70,135);
        case DEEP_COLD_OCEAN: return rgb(20,60,120); case DEEP_FROZEN_OCEAN: return rgb(120,170,215);
        case JUNGLE: case BAMBOO_JUNGLE: return rgb(38,132,42); case SPARSE_JUNGLE: return rgb(88,160,80);
        case SAVANNA: case SAVANNA_PLATEAU: case WINDSWEPT_SAVANNA: return rgb(176,170,88);
        case DESERT: return rgb(228,214,160);
        case BADLANDS: case WOODED_BADLANDS: case ERODED_BADLANDS: return rgb(198,138,80);
        case SWAMP: return rgb(82,110,66); case MANGROVE_SWAMP: return rgb(66,118,86);
        case PLAINS: return rgb(150,200,94); case SUNFLOWER_PLAINS: return rgb(198,214,92);
        case BIRCH_FOREST: case OLD_GROWTH_BIRCH_FOREST: return rgb(130,180,100);
        case FOREST: return rgb(74,150,58); case FLOWER_FOREST: return rgb(106,178,76);
        case DARK_FOREST: return rgb(44,102,44);
        case TAIGA: return rgb(72,120,104); case OLD_GROWTH_PINE_TAIGA: case OLD_GROWTH_SPRUCE_TAIGA: return rgb(58,106,92);
        case SNOWY_TAIGA: return rgb(118,158,166); case SNOWY_PLAINS: return rgb(232,240,245);
        case ICE_SPIKES: return rgb(198,230,240);
        case MEADOW: return rgb(126,200,126); case CHERRY_GROVE: return rgb(230,176,198); case GROVE: return rgb(104,136,120);
        case RIVER: return rgb(74,140,225); case FROZEN_RIVER: return rgb(158,206,230);
        case BEACH: return rgb(240,230,190); case SNOWY_BEACH: return rgb(230,240,242); case STONY_SHORE: return rgb(150,150,136);
        case WINDSWEPT_HILLS: return rgb(134,158,104); case WINDSWEPT_GRAVELLY_HILLS: return rgb(152,166,134);
        case WINDSWEPT_FOREST: return rgb(104,142,88);
        case STONY_PEAKS: return rgb(150,150,148); case SNOWY_SLOPES: return rgb(220,232,236);
        case JAGGED_PEAKS: return rgb(182,196,204); case FROZEN_PEAKS: return rgb(224,236,240);
        default: return rgb(128,128,128);
    }
}

// 群系色网格（8 格步长）
int G = 8, GN = N / G + 1;
int[][] biomeC = new int[GN][GN];
for (int j = 0; j < GN; j++) for (int i = 0; i < GN; i++) {
    double x = CX - HALF + i * G, z = CZ - HALF + j * G;
    biomeC[j][i] = zoneColor(MacroClimate.classify(x, z));
}

BufferedImage ter = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
BufferedImage hyd = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
double[] hPrev = new double[N];
double[] hCur = new double[N];
long t0 = System.currentTimeMillis();
for (int j = 0; j < N; j++) {
    if (j % 256 == 0) System.out.printf("行 %d/%d (%.0f秒)%n", j, N, (System.currentTimeMillis() - t0) / 1000.0);
    double z = CZ - HALF + j;
    for (int i = 0; i < N; i++) {
        double x = CX - HALF + i;
        double h = MacroTerrain.height(x, z);
        hCur[i] = h;
        double wl = MacroHydro.waterLevel(x, z);
        boolean wet = !Double.isNaN(wl);
        boolean isSea = h < 63.0;
        // 山体阴影（对角高程差，Minecraft 地图无此但 1:1 下需要可读性——温和系数）
        double shade = 1.0;
        if (j > 0 && i > 0) {
            shade = Math.max(0.8, Math.min(1.2, 1.0 + (hPrev[i - 1] - h) * 0.010));
        }
        int bc = biomeC[j / G][i / G];
        int tRgb;
        if (wet) {
            tRgb = MacroClimate.temperature(x, z) < 0 ? rgb(158, 200, 232) : rgb(56, 93, 224);
        } else if (isSea) {
            double t = Math.min(1, (63 - h) / 130.0);
            tRgb = rgb((int) (60 - 40 * t), (int) (100 - 55 * t), (int) (200 - 90 * t));
        } else {
            tRgb = rgb((int) Math.min(255, ((bc >> 16) & 0xFF) * shade),
                       (int) Math.min(255, ((bc >> 8) & 0xFF) * shade),
                       (int) Math.min(255, (bc & 0xFF) * shade));
        }
        ter.setRGB(i, j, tRgb);
        // 水文图：河深蓝/冻河冰蓝/湖/海按深；陆面浅色（突出水系）
        int hRgb;
        if (wet) {
            double[] ci = MacroHydro.cellInfo(x, z);
            if (ci[4] > 0.5) hRgb = rgb(45, 135, 190);                          // 湖
            else if (MacroClimate.temperature(x, z) < 0) hRgb = rgb(150, 202, 228);  // 冻河/溪
            else hRgb = rgb(20, 70, 200);                                        // 河溪
        } else if (isSea) {
            double t = Math.min(1, (63 - h) / 130.0);
            hRgb = rgb((int) (205 - 90 * t), (int) (225 - 70 * t), (int) (240 - 40 * t));
        } else {
            double a = Math.min(1, (h - 63) / 150.0);
            hRgb = rgb(226 - 26 * (int) a, 222 - 30 * (int) a, 204 - 34 * (int) a);
        }
        hyd.setRGB(i, j, hRgb);
    }
    double[] tmp = hPrev; hPrev = hCur; hCur = tmp;
}
ImageIO.write(ter, "png", new File("run/wegener-maps/terrain-4k-s2115.png"));
ImageIO.write(hyd, "png", new File("run/wegener-maps/hydro-4k-s2115.png"));
System.out.printf("完成 %.0f秒 -> terrain-4k-s2115.png / hydro-4k-s2115.png%n", (System.currentTimeMillis() - t0) / 1000.0);
/exit
