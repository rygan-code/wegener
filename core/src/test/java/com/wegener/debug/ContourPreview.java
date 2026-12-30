package com.wegener.debug;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

/**
 * 任意种子大陆地形等高线预览导出工具（离线可运行）。
 * 用法：{@code ./gradlew contourPreview -Pseed=263728757772868551}
 */
public final class ContourPreview {

    private static final int SEA = 63;

    private ContourPreview() {}

    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 2115L;
        int radius = args.length > 1 ? Integer.parseInt(args[1]) : 20000;
        int step = args.length > 2 ? Integer.parseInt(args[2]) : 40;
        int interval = args.length > 3 ? Integer.parseInt(args[3]) : 32;
        int cx = args.length > 4 ? Integer.parseInt(args[4]) : 0;
        int cz = args.length > 5 ? Integer.parseInt(args[5]) : 0;
        String outDir = args.length > 6 ? args[6] : "build/contour-preview";

        MacroTerrain.bindSeed(seed);
        MacroClimate.bindSeed(seed);
        MacroHydro.bindSeed(seed);
        MacroErosion.bindSeed(seed);
        new File(outDir).mkdirs();

        int n = 2 * radius / step + 1;
        double[][] macroH = sampleGrid(cx - radius, cz - radius, n, step, false);
        File macroFile = new File(outDir, "contour-macro-s" + seed + ".png");
        renderAndWrite(macroH, interval, macroFile);

        int fStep = Math.max(step, (2 * radius) / 500);
        int fn = 2 * radius / fStep + 1;
        double[][] finalH = sampleGrid(cx - radius, cz - radius, fn, fStep, true);
        File finalFile = new File(outDir, "contour-final-s" + seed + ".png");
        renderAndWrite(finalH, interval, finalFile);

        printStats("MacroTerrain", macroH);
        printStats("FinalHeight ", finalH);
        System.out.println("Contour preview saved:");
        System.out.println("  macro: " + macroFile.getAbsolutePath());
        System.out.println("  final: " + finalFile.getAbsolutePath());
    }

    private static double[][] sampleGrid(int orgX, int orgZ, int n, int step, boolean useFinal) {
        double[][] h = new double[n][n];
        if (!useFinal) {
            IntStream.range(0, n).parallel().forEach(j -> {
                double z = orgZ + (double) j * step;
                for (int i = 0; i < n; i++) h[j][i] = MacroTerrain.height(orgX + (double) i * step, z);
            });
        } else {
            for (int j = 0; j < n; j++) {
                double z = orgZ + (double) j * step;
                for (int i = 0; i < n; i++) h[j][i] = MacroErosion.finalHeight(orgX + (double) i * step, z);
            }
        }
        return h;
    }

    private static void printStats(String label, double[][] h) {
        int n = h.length;
        double[] land = new double[n * n];
        int ln = 0;
        for (double[] row : h) for (double v : row) if (v >= SEA) land[ln++] = v;
        double pct = 100.0 * ln / (n * n);
        if (ln == 0) {
            System.out.printf(Locale.ROOT, "[%s] land=0.0%%%n", label);
            return;
        }
        Arrays.sort(land, 0, ln);
        System.out.printf(Locale.ROOT, "[%s] land=%.1f%% p50=%.1f p90=%.1f max=%.1f%n",
            label, pct, land[ln / 2], land[(int) (0.9 * (ln - 1))], land[ln - 1]);
    }

    private static void renderAndWrite(double[][] h, int interval, File out) throws Exception {
        int n = h.length;
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double v = h[j][i];
                int rgb = v < SEA ? waterColor(SEA - v) : landColor(v - SEA);
                int cv = (int) Math.floorDiv((long) Math.floor(v), interval);
                boolean rCross = i + 1 < n && (int) Math.floorDiv((long) Math.floor(h[j][i + 1]), interval) != cv;
                boolean dCross = j + 1 < n && (int) Math.floorDiv((long) Math.floor(h[j + 1][i]), interval) != cv;
                boolean sCross = (i + 1 < n && (h[j][i + 1] < SEA) != (v < SEA))
                              || (j + 1 < n && (h[j + 1][i] < SEA) != (v < SEA));
                if (sCross) rgb = 0x0A1E46;
                else if (rCross || dCross) rgb = darken(rgb, 0.65f);
                img.setRGB(i, j, rgb);
            }
        }
        ImageIO.write(img, "png", out);
    }

    private static int waterColor(double depth) {
        double t = Math.min(1.0, depth / 130.0);
        int r = (int) (110 - 90 * t), g = (int) (170 - 130 * t), b = (int) (215 - 125 * t);
        return (r << 16) | (g << 8) | b;
    }

    private static int landColor(double above) {
        if (above <= 40) {
            double t = above / 40.0;
            return lerp(0x6EAA50, 0x96A55F, t);
        }
        if (above <= 120) {
            double t = (above - 40) / 80.0;
            return lerp(0x96A55F, 0x8C6E50, t);
        }
        double t = Math.min(1.0, (above - 120) / 180.0);
        return lerp(0x8C6E50, 0xF0F0F0, t);
    }

    private static int lerp(int c0, int c1, double t) {
        int r = (int) (((c0 >> 16) & 0xFF) + ((((c1 >> 16) & 0xFF) - ((c0 >> 16) & 0xFF)) * t));
        int g = (int) (((c0 >> 8) & 0xFF) + ((((c1 >> 8) & 0xFF) - ((c0 >> 8) & 0xFF)) * t));
        int b = (int) ((c0 & 0xFF) + (((c1 & 0xFF) - (c0 & 0xFF)) * t));
        return (r << 16) | (g << 8) | b;
    }

    private static int darken(int rgb, float f) {
        int r = (int) (((rgb >> 16) & 0xFF) * f);
        int g = (int) (((rgb >> 8) & 0xFF) * f);
        int b = (int) ((rgb & 0xFF) * f);
        return (r << 16) | (g << 8) | b;
    }
}
