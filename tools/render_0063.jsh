// 0063g 验证渲染：地形/水文/板块/气候 四视图（seed 2115，离线驱动生产代码=与游戏同源）
// 用法: jshell --class-path build/classes/java/main tools/render_0063.jsh
// 输出 run/wegener-maps/{terrain,hydro,plates,climate}-0063g.png
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.ClimateZone;
import com.wegener.hydro.MacroHydro;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

new File("run/wegener-maps").mkdirs();
MacroTerrain.bindSeed(2115L);
MacroClimate.bindSeed(2115L);
MacroHydro.bindSeed(2115L);

int rgb(int r, int g, int b) { return (r << 16) | (g << 8) | b; }

// ===== 1. 地形图：50000² 分层设色 + 山体阴影（NW 光照）=====
int N = 625; double STEP = 80.0, ORG = -25000.0;
double[][] h = new double[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
    h[j][i] = MacroTerrain.height(ORG + i * STEP, ORG + j * STEP);
BufferedImage ter = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    double v = h[j][i];
    int c;
    if (v < 63) {
        double t = Math.min(1, (63 - v) / 130.0);
        c = rgb((int)(110 - 90 * t), (int)(170 - 130 * t), (int)(215 - 125 * t));
    } else {
        double a = v - 63;
        if (a <= 40) c = rgb((int)(110 + 40 * a / 40), (int)(170 - 5 * a / 40), (int)(80 + 15 * a / 40));
        else if (a <= 120) { double t = (a - 40) / 80; c = rgb(150, (int)(165 - 55 * t), (int)(95 - 15 * t)); }
        else { double t = Math.min(1, (a - 120) / 180); c = rgb((int)(150 + 85 * t), (int)(110 + 125 * t), (int)(80 + 155 * t)); }
    }
    // 山体阴影：对角高程差（格内已有采样，零额外开销）
    double hNW = h[Math.max(0, j - 1)][Math.max(0, i - 1)];
    double hSE = h[Math.min(N - 1, j + 1)][Math.min(N - 1, i + 1)];
    double shade = Math.max(0.62, Math.min(1.35, 1.0 + (hNW - hSE) * 0.012));
    int r = (int) Math.min(255, ((c >> 16) & 0xFF) * shade);
    int g = (int) Math.min(255, ((c >> 8) & 0xFF) * shade);
    int b = (int) Math.min(255, (c & 0xFF) * shade);
    ter.setRGB(i, j, rgb(r, g, b));
}
ImageIO.write(ter, "png", new File("run/wegener-maps/terrain-0063g.png"));
System.out.println("地形图 OK " + N + "x" + N);

// ===== 2. 板块图：板块键着色马赛克 + 边界描黑（50000²）=====
BufferedImage pl = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
long[][] pk = new long[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
    pk[j][i] = MacroTerrain.plateKey(ORG + i * STEP, ORG + j * STEP);
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    long k = pk[j][i];
    int r = (int) ((k >>> 40) & 0xFF), g = (int) ((k >>> 24) & 0xFF), b = (int) ((k >>> 8) & 0xFF);
    boolean edge = (i + 1 < N && pk[j][i + 1] != k) || (j + 1 < N && pk[j + 1][i] != k);
    pl.setRGB(i, j, edge ? rgb(20, 20, 20) : rgb(r, g, b));
}
ImageIO.write(pl, "png", new File("run/wegener-maps/plates-0063g.png"));
System.out.println("板块图 OK");

// ===== 3. 水文图：±6656 特写（河网可见尺度）——河道/湖=水面查询真形 + 河格淡底 =====
int HN = 512; double HS = 13312.0 / HN, HORG = -6656.0;
BufferedImage hyd = new BufferedImage(HN, HN, BufferedImage.TYPE_INT_RGB);
for (int j = 0; j < HN; j++) for (int i = 0; i < HN; i++) {
    double x = HORG + i * HS, z = HORG + j * HS;
    double h1 = MacroTerrain.height(x, z);
    int c;
    if (h1 < 63) { double t = Math.min(1, (63 - h1) / 130.0); c = rgb(200 - 40 * (int) t, 220 - 30 * (int) t, 240); }
    else {
        double a = h1 - 63; double t = Math.min(1, a / 150.0);
        c = rgb(225 - 30 * (int) t, 222 - 35 * (int) t, 205 - 40 * (int) t);
    }
    // 河格淡底（网络范围可见；水网格 512 对 HS=26 的块状底）
    double[] ci = MacroHydro.cellInfo(x, z);
    if (ci[3] > 0.5) c = rgb(((c >> 16) & 0xFF) * 6 / 10 + 40, ((c >> 8) & 0xFF) * 6 / 10 + 80, (c & 0xFF) * 6 / 10 + 140);
    // 水面真形（蜿蜒河道+湖岸连续）
    double wl = MacroHydro.waterLevel(x, z);
    if (!Double.isNaN(wl)) {
        boolean frozen = MacroClimate.temperature(x, z) < 0;
        c = frozen ? rgb(160, 205, 230) : rgb(30, 80, 205);
    }
    hyd.setRGB(i, j, c);
}
ImageIO.write(hyd, "png", new File("run/wegener-maps/hydro-0063g.png"));
System.out.println("水文图 OK " + HN + "x" + HN);

// ===== 4. 气候图：群系近似官方配色（±16384）=====
int CN = 400; double CS = 32768.0 / CN, CORG = -16384.0;
int zoneColor(ClimateZone z) {
    switch (z) {
        case WARM_OCEAN: return rgb(40,130,190);
        case LUKEWARM_OCEAN: return rgb(35,120,185);
        case OCEAN: return rgb(30,105,170);
        case COLD_OCEAN: return rgb(30,90,160);
        case FROZEN_OCEAN: return rgb(160,200,235);
        case DEEP_LUKEWARM_OCEAN: return rgb(25,85,150);
        case DEEP_OCEAN: return rgb(20,70,135);
        case DEEP_COLD_OCEAN: return rgb(20,60,120);
        case DEEP_FROZEN_OCEAN: return rgb(120,170,215);
        case JUNGLE: case BAMBOO_JUNGLE: return rgb(38,132,42);
        case SPARSE_JUNGLE: return rgb(88,160,80);
        case SAVANNA: case SAVANNA_PLATEAU: case WINDSWEPT_SAVANNA: return rgb(176,170,88);
        case DESERT: return rgb(228,214,160);
        case BADLANDS: case WOODED_BADLANDS: case ERODED_BADLANDS: return rgb(198,138,80);
        case SWAMP: return rgb(82,110,66);
        case MANGROVE_SWAMP: return rgb(66,118,86);
        case PLAINS: return rgb(150,200,94);
        case SUNFLOWER_PLAINS: return rgb(198,214,92);
        case BIRCH_FOREST: case OLD_GROWTH_BIRCH_FOREST: return rgb(130,180,100);
        case FOREST: return rgb(74,150,58);
        case FLOWER_FOREST: return rgb(106,178,76);
        case DARK_FOREST: return rgb(44,102,44);
        case TAIGA: return rgb(72,120,104);
        case OLD_GROWTH_PINE_TAIGA: case OLD_GROWTH_SPRUCE_TAIGA: return rgb(58,106,92);
        case SNOWY_TAIGA: return rgb(118,158,166);
        case SNOWY_PLAINS: return rgb(232,240,245);
        case ICE_SPIKES: return rgb(198,230,240);
        case MEADOW: return rgb(126,200,126);
        case CHERRY_GROVE: return rgb(230,176,198);
        case GROVE: return rgb(104,136,120);
        case RIVER: return rgb(74,140,225);
        case FROZEN_RIVER: return rgb(158,206,230);
        case BEACH: return rgb(240,230,190);
        case SNOWY_BEACH: return rgb(230,240,242);
        case STONY_SHORE: return rgb(150,150,136);
        case WINDSWEPT_HILLS: return rgb(134,158,104);
        case WINDSWEPT_GRAVELLY_HILLS: return rgb(152,166,134);
        case WINDSWEPT_FOREST: return rgb(104,142,88);
        case STONY_PEAKS: return rgb(150,150,148);
        case SNOWY_SLOPES: return rgb(220,232,236);
        case JAGGED_PEAKS: return rgb(182,196,204);
        case FROZEN_PEAKS: return rgb(224,236,240);
        default: return rgb(128,128,128);
    }
}
BufferedImage cli = new BufferedImage(CN, CN, BufferedImage.TYPE_INT_RGB);
for (int j = 0; j < CN; j++) for (int i = 0; i < CN; i++)
    cli.setRGB(i, j, zoneColor(MacroClimate.classify(CORG + i * CS, CORG + j * CS)));
ImageIO.write(cli, "png", new File("run/wegener-maps/climate-0063g.png"));
System.out.println("气候图 OK " + CN + "x" + CN);
System.out.println("四视图完成 -> run/wegener-maps/");
/exit
