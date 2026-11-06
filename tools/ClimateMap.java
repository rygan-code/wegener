// 气候图（0080t）：地表年均气温 / 降水 / 群系（游戏同一套分类 MacroClimate.classify），左侧纬度刻度、群系图例。
// 编译运行：javac -cp build/classes/java/main -d <out> tools/ClimateMap.java
//          java -cp build/classes/java/main:<out> com.wegener.climate.ClimateMap seed cx cz size(px) bpp out.png
package com.wegener.climate;

import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

public class ClimateMap {
    static int rgb(int r, int g, int b) {
        return (Math.max(0, Math.min(255, r)) << 16) | (Math.max(0, Math.min(255, g)) << 8) | Math.max(0, Math.min(255, b));
    }

    /** 分段线性色带。 */
    static int ramp(double v, double[] stops, int[] cols) {
        if (v <= stops[0]) return cols[0];
        for (int k = 1; k < stops.length; k++) {
            if (v <= stops[k]) {
                double t = (v - stops[k - 1]) / (stops[k] - stops[k - 1]);
                int a = cols[k - 1], b = cols[k];
                return rgb((int) (((a >> 16) & 255) + t * (((b >> 16) & 255) - ((a >> 16) & 255))),
                           (int) (((a >> 8) & 255) + t * (((b >> 8) & 255) - ((a >> 8) & 255))),
                           (int) ((a & 255) + t * ((b & 255) - (a & 255))));
            }
        }
        return cols[cols.length - 1];
    }

    static final double[] T_STOPS = {-30, -15, -5, 0, 5, 12, 20, 30};
    static final int[] T_COLS = {rgb(80, 40, 160), rgb(60, 90, 220), rgb(120, 180, 240), rgb(225, 240, 250),
                                 rgb(170, 220, 140), rgb(250, 230, 110), rgb(245, 150, 60), rgb(200, 40, 40)};
    static final double[] P_STOPS = {0, 0.15, 0.3, 0.45, 0.6, 0.8, 1.0};
    static final int[] P_COLS = {rgb(150, 90, 40), rgb(215, 175, 100), rgb(235, 225, 150), rgb(150, 205, 110),
                                 rgb(60, 160, 90), rgb(40, 120, 170), rgb(30, 60, 150)};

    static int zoneColor(ClimateZone z) {
        switch (z) {
            case WARM_OCEAN: return rgb(40, 130, 190);
            case LUKEWARM_OCEAN: return rgb(35, 120, 185);
            case OCEAN: return rgb(30, 105, 170);
            case COLD_OCEAN: return rgb(30, 90, 160);
            case FROZEN_OCEAN: return rgb(160, 200, 235);
            case DEEP_LUKEWARM_OCEAN: return rgb(25, 85, 150);
            case DEEP_OCEAN: return rgb(20, 70, 135);
            case DEEP_COLD_OCEAN: return rgb(20, 60, 120);
            case DEEP_FROZEN_OCEAN: return rgb(120, 170, 215);
            case JUNGLE: case BAMBOO_JUNGLE: return rgb(38, 132, 42);
            case SPARSE_JUNGLE: return rgb(88, 160, 80);
            case SAVANNA: case SAVANNA_PLATEAU: case WINDSWEPT_SAVANNA: return rgb(176, 170, 88);
            case DESERT: return rgb(228, 214, 160);
            case BADLANDS: case WOODED_BADLANDS: case ERODED_BADLANDS: return rgb(198, 138, 80);
            case SWAMP: return rgb(82, 110, 66);
            case MANGROVE_SWAMP: return rgb(66, 118, 86);
            case PLAINS: return rgb(150, 200, 94);
            case SUNFLOWER_PLAINS: return rgb(198, 214, 92);
            case BIRCH_FOREST: case OLD_GROWTH_BIRCH_FOREST: return rgb(130, 180, 100);
            case FOREST: return rgb(74, 150, 58);
            case FLOWER_FOREST: return rgb(106, 178, 76);
            case DARK_FOREST: return rgb(44, 102, 44);
            case TAIGA: return rgb(72, 120, 104);
            case OLD_GROWTH_PINE_TAIGA: case OLD_GROWTH_SPRUCE_TAIGA: return rgb(58, 106, 92);
            case SNOWY_TAIGA: return rgb(118, 158, 166);
            case SNOWY_PLAINS: return rgb(232, 240, 245);
            case ICE_SPIKES: return rgb(198, 230, 240);
            case MEADOW: return rgb(126, 200, 126);
            case CHERRY_GROVE: return rgb(230, 176, 198);
            case GROVE: return rgb(104, 136, 120);
            case RIVER: return rgb(74, 140, 225);
            case FROZEN_RIVER: return rgb(158, 206, 230);
            case BEACH: return rgb(240, 230, 190);
            case SNOWY_BEACH: return rgb(230, 240, 242);
            case STONY_SHORE: return rgb(150, 150, 136);
            case WINDSWEPT_HILLS: return rgb(134, 158, 104);
            case WINDSWEPT_GRAVELLY_HILLS: return rgb(152, 166, 134);
            case WINDSWEPT_FOREST: return rgb(104, 142, 88);
            case STONY_PEAKS: return rgb(150, 150, 148);
            case SNOWY_SLOPES: return rgb(220, 232, 236);
            case JAGGED_PEAKS: return rgb(182, 196, 204);
            case FROZEN_PEAKS: return rgb(224, 236, 240);
            default: return rgb(128, 128, 128);
        }
    }

    public static void main(String[] a) throws Exception {
        long sd = Long.parseLong(a[0]);
        double cx = Double.parseDouble(a[1]), cz = Double.parseDouble(a[2]);
        int n = Integer.parseInt(a[3]);
        double bpp = Double.parseDouble(a[4]);
        MacroTerrain.bindSeed(sd);
        MacroClimate.bindSeed(sd);
        MacroHydro.bindSeed(sd);
        MacroErosion.bindSeed(sd);
        double x0 = cx - n * bpp / 2, z0 = cz - n * bpp / 2;
        int[][] tc = new int[n][n], pc = new int[n][n], bc = new int[n][n];
        ClimateZone[][] zz = new ClimateZone[n][n];
        IntStream.range(0, n).parallel().forEach(j -> {
            for (int i = 0; i < n; i++) {
                double x = x0 + (i + 0.5) * bpp, z = z0 + (j + 0.5) * bpp;
                double h = MacroTerrain.height(x, z);
                boolean sea = h < 63;
                double t = MacroClimate.temperature(x, z);   // 已含海拔递减
                double p = MacroClimate.precipitation(x, z);
                int ct = ramp(t, T_STOPS, T_COLS), cp = ramp(p, P_STOPS, P_COLS);
                if (sea) { ct = shade(ct, 0.72); cp = rgb(70, 90, 120); }
                tc[j][i] = ct;
                pc[j][i] = cp;
                ClimateZone zc = MacroClimate.classify(x, z);
                zz[j][i] = zc;
                bc[j][i] = zoneColor(zc);
            }
        });
        int lm = 80, tm = 30, gap = 20, leg = 230;
        int wd = lm + 3 * n + 2 * gap + 10, ht = tm + n + leg;
        BufferedImage im = new BufferedImage(wd, ht, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, wd, ht);
        Font f = new Font("Microsoft YaHei", Font.PLAIN, 14), fs = new Font("Microsoft YaHei", Font.PLAIN, 12);
        String[] titles = {"地表年均气温 °C（含海拔递减）", "降水指数（0 干 … 1 湿）", "群系（游戏同一分类）"};
        int[][][] panels = {tc, pc, bc};
        for (int k = 0; k < 3; k++) {
            int ox = lm + k * (n + gap);
            for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) im.setRGB(ox + i, tm + j, panels[k][j][i]);
            g.setColor(Color.BLACK);
            g.setFont(f);
            g.drawString(titles[k], ox, tm - 10);
            g.drawRect(ox - 1, tm - 1, n + 1, n + 1);
        }
        // 纬度刻度：z ≡ 0 (mod 24000) 极地，≡ 12000 赤道（实测，见决策0079 §二十四）
        g.setFont(fs);
        for (int zl = (int) Math.ceil(z0 / 3000) * 3000; zl <= z0 + n * bpp; zl += 3000) {
            int py = tm + (int) ((zl - z0) / bpp);
            int m = Math.floorMod(zl, 24000), d = Math.min(m, 24000 - m);
            String lab = d == 0 ? "极地" : d == 12000 ? "赤道" : d == 6000 ? "温带" : null;
            g.setColor(new Color(0, 0, 0, 90));
            for (int k = 0; k < 3; k++) {
                int ox = lm + k * (n + gap);
                g.drawLine(ox, py, ox + n, py);
            }
            g.setColor(Color.BLACK);
            g.drawString("z=" + zl, 4, py + 4);
            if (lab != null) g.drawString(lab, 4, py + 18);
        }
        int ly = tm + n + 24;
        legendBar(g, lm, ly, n, T_STOPS, T_COLS, "°C");
        legendBar(g, lm + n + gap, ly, n, P_STOPS, P_COLS, "");
        // 群系图例：按面积前 24
        Map<ClimateZone, Integer> cnt = new EnumMap<>(ClimateZone.class);
        for (ClimateZone[] row : zz) for (ClimateZone zc : row) cnt.merge(zc, 1, Integer::sum);
        List<Map.Entry<ClimateZone, Integer>> es = new ArrayList<>(cnt.entrySet());
        es.sort((p, q) -> q.getValue() - p.getValue());
        int bx = lm + 2 * (n + gap), by = ly - 6, col = 0, row = 0;
        for (int k = 0; k < Math.min(24, es.size()); k++) {
            ClimateZone zc = es.get(k).getKey();
            int x = bx + col * (n / 2), y = by + row * 16;
            g.setColor(new Color(zoneColor(zc)));
            g.fillRect(x, y, 12, 12);
            g.setColor(Color.DARK_GRAY);
            g.drawRect(x, y, 12, 12);
            g.setColor(Color.BLACK);
            g.drawString(String.format("%s %.1f%%", zc.name().toLowerCase(), 100.0 * es.get(k).getValue() / (n * n)), x + 16, y + 11);
            if (++row == 12) { row = 0; col++; }
        }
        g.drawString(String.format("种子 %d  中心 (%.0f, %.0f)  %.0f 格/像素", sd, cx, cz, bpp), 4, ht - 6);
        ImageIO.write(im, "png", new File(a[5]));
    }

    static int shade(int c, double f) {
        return rgb((int) (((c >> 16) & 255) * f), (int) (((c >> 8) & 255) * f), (int) ((c & 255) * f));
    }

    static void legendBar(Graphics2D g, int x, int y, int w, double[] stops, int[] cols, String unit) {
        for (int i = 0; i < w; i++) {
            double v = stops[0] + (stops[stops.length - 1] - stops[0]) * i / (w - 1.0);
            g.setColor(new Color(ramp(v, stops, cols)));
            g.drawLine(x + i, y, x + i, y + 14);
        }
        g.setColor(Color.BLACK);
        for (double s : stops) {
            int px = x + (int) ((s - stops[0]) / (stops[stops.length - 1] - stops[0]) * (w - 1));
            g.drawLine(px, y + 14, px, y + 18);
            g.drawString((s == Math.rint(s) ? String.valueOf((int) s) : String.valueOf(s)) + unit, px - 8, y + 32);
        }
    }
}
