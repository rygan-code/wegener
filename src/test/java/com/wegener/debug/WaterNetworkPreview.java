package com.wegener.debug;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.ErosionPreviewBridge;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.Discharge;
import com.wegener.hydro.HydroPreviewBridge;
import com.wegener.hydro.HydroPreviewBridge.CellSnapshot;
import com.wegener.hydro.HydroPreviewBridge.ConfluenceDefect;
import com.wegener.hydro.HydroPreviewBridge.PieceSnapshot;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import javax.imageio.ImageIO;

/**
 * 离线水网可视化与诊断基准工具（Phase 0 / Phase 1 对比用）：
 * <ul>
 *   <li>导出宏观大陆水网图（含地形晕渲、裂谷/缝合带/褶皱带、&lt;63 内陆盆地三态、河湖网络、135° 发卡弯/倒流标记）；</li>
 *   <li>导出中尺度局部放大图（叠加小溪网与支流汇流角度/细尺度水位单调诊断）；</li>
 *   <li>输出多种子定量指标并支持将 Phase 0 与 Phase 1 并排合成为对比图。</li>
 * </ul>
 */
public final class WaterNetworkPreview {

    private static final double SEA = HydroPreviewBridge.SEA;
    private static final int CELL = HydroPreviewBridge.CELL;
    private static final int[][] NB = HydroPreviewBridge.NEIGHBORS;
    private static final long[] AUDIT_SEEDS = {2115L, -6503436409849451742L, 42L, 7L};

    private WaterNetworkPreview() {}

    private static final class Metrics {
        int d8Transitions;
        int d8Hairpins135;
        int tribUphill;
        int tribBarbed;
        int fineRiverUphill;
        int fineRiverSteps;
        double maxCrossTilt;
        int creekUphill;
        int subSeaLakes;
        int dryDepressions;
        int highOverflows;
        int subSeaRiverCells;
        double riverLenTotal;
        double riverLenTect;
        int riverCells;
        int landCells;

        double tectSharePct() {
            return riverLenTotal > 1e-6 ? 100.0 * riverLenTect / riverLenTotal : 0.0;
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "compare".equalsIgnoreCase(args[0])) {
            String outDir = args.length > 1 ? args[1] : "build/water-preview";
            long seed = args.length > 2 ? Long.parseLong(args[2]) : 2115L;
            String artDir = args.length > 3 ? args[3] : outDir;
            runCompare(outDir, seed, artDir);
            return;
        }

        int idx = (args.length > 0 && "render".equalsIgnoreCase(args[0])) ? 1 : 0;
        long seed = args.length > idx ? Long.parseLong(args[idx]) : 2115L;
        String outDir = args.length > idx + 1 ? args[idx + 1] : "build/water-preview";
        String tag = args.length > idx + 2 ? args[idx + 2] : "phase0";
        int macroCx = args.length > idx + 3 && !"auto".equalsIgnoreCase(args[idx + 3])
            ? Integer.parseInt(args[idx + 3]) : 0;
        int macroCz = args.length > idx + 4 && !"auto".equalsIgnoreCase(args[idx + 4])
            ? Integer.parseInt(args[idx + 4]) : 0;
        String detailXArg = args.length > idx + 5 ? args[idx + 5] : "auto";
        String detailZArg = args.length > idx + 6 ? args[idx + 6] : "auto";

        File dir = new File(outDir);
        dir.mkdirs();
        File coordsFile = new File(dir, "coords-s" + seed + ".properties");
        int detailCx = Integer.MIN_VALUE;
        int detailCz = Integer.MIN_VALUE;
        if (!"auto".equalsIgnoreCase(detailXArg) && !"auto".equalsIgnoreCase(detailZArg)) {
            detailCx = Integer.parseInt(detailXArg);
            detailCz = Integer.parseInt(detailZArg);
        } else if (coordsFile.isFile()) {
            Properties props = new Properties();
            try (FileInputStream fis = new FileInputStream(coordsFile)) {
                props.load(fis);
            }
            if (props.containsKey("detailCx") && props.containsKey("detailCz")) {
                detailCx = Integer.parseInt(props.getProperty("detailCx"));
                detailCz = Integer.parseInt(props.getProperty("detailCz"));
            }
            if ("auto".equalsIgnoreCase(args.length > idx + 3 ? args[idx + 3] : "auto")
                    && props.containsKey("macroCx") && props.containsKey("macroCz")) {
                macroCx = Integer.parseInt(props.getProperty("macroCx"));
                macroCz = Integer.parseInt(props.getProperty("macroCz"));
            }
        }

        Metrics multi = runMultiSeedAudit();

        bindAll(seed);
        if (detailCx == Integer.MIN_VALUE || detailCz == Integer.MIN_VALUE) {
            int[] best = autoPickDetailWindow(macroCx, macroCz);
            detailCx = best[0];
            detailCz = best[1];
            Properties props = new Properties();
            props.setProperty("macroCx", Integer.toString(macroCx));
            props.setProperty("macroCz", Integer.toString(macroCz));
            props.setProperty("detailCx", Integer.toString(detailCx));
            props.setProperty("detailCz", Integer.toString(detailCz));
            try (FileOutputStream fos = new FileOutputStream(coordsFile)) {
                props.store(fos, "Locked WaterNetworkPreview comparison coordinates for seed " + seed);
            }
        }

        int macroRadius = 15360;
        int macroStep = 20;
        int detailRadius = 2560;
        int detailStep = 4;

        File macroOut = new File(dir, "macro-" + tag + "-s" + seed + ".png");
        Metrics macroWin = renderMap(
            seed, macroCx, macroCz, macroRadius, macroStep, false,
            "Wegener Water Network [" + tag.toUpperCase(Locale.ROOT) + "] — Continental Overview",
            detailCx, detailCz, detailRadius, multi, macroOut);

        File detailOut = new File(dir, "detail-" + tag + "-s" + seed + ".png");
        Metrics detailWin = renderMap(
            seed, detailCx, detailCz, detailRadius, detailStep, true,
            "Wegener Water Network [" + tag.toUpperCase(Locale.ROOT) + "] — Valley, Fold & Confluence Zoom",
            Integer.MIN_VALUE, Integer.MIN_VALUE, 0, multi, detailOut);

        String summary = formatMetrics(seed, tag, macroCx, macroCz, detailCx, detailCz, multi, macroWin, detailWin);
        Files.writeString(new File(dir, "metrics-" + tag + "-s" + seed + ".txt").toPath(), summary, StandardCharsets.UTF_8);
        System.out.println(summary);
        System.out.println("Saved macro map:  " + macroOut.getAbsolutePath());
        System.out.println("Saved detail map: " + detailOut.getAbsolutePath());
    }

    private static void runCompare(String outDir, long seed, String artDir) throws Exception {
        File dir = new File(outDir);
        File art = new File(artDir);
        art.mkdirs();

        File m0 = new File(dir, "macro-phase0-s" + seed + ".png");
        File m1 = new File(dir, "macro-phase1-s" + seed + ".png");
        if (m0.isFile() && m1.isFile()) {
            File outM = new File(art, "water_network_compare_macro_s" + seed + ".png");
            stitchSideBySide(m0, m1, "Continental Water Network: Phase 0 (Before)  vs  Phase 1 (After)  |  Seed " + seed, outM);
            System.out.println("Saved compare macro:  " + outM.getAbsolutePath());
        } else {
            throw new IllegalStateException("Missing macro PNGs: " + m0 + " / " + m1);
        }

        File d0 = new File(dir, "detail-phase0-s" + seed + ".png");
        File d1 = new File(dir, "detail-phase1-s" + seed + ".png");
        if (d0.isFile() && d1.isFile()) {
            File outD = new File(art, "water_network_compare_detail_s" + seed + ".png");
            stitchSideBySide(d0, d1, "Valley / Fold / Confluence Zoom: Phase 0 (Before)  vs  Phase 1 (After)  |  Seed " + seed, outD);
            System.out.println("Saved compare detail: " + outD.getAbsolutePath());
        } else {
            throw new IllegalStateException("Missing detail PNGs: " + d0 + " / " + d1);
        }
    }

    private static void stitchSideBySide(File leftFile, File rightFile, String banner, File outFile) throws Exception {
        BufferedImage left = ImageIO.read(leftFile);
        BufferedImage right = ImageIO.read(rightFile);
        int pad = 20;
        int topH = 44;
        int w = left.getWidth() + right.getWidth() + pad * 3;
        int h = topH + Math.max(left.getHeight(), right.getHeight()) + pad;
        BufferedImage combined = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = combined.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x141B24));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(0xE8EEF5));
        g.setFont(new Font("SansSerif", Font.BOLD, 20));
        g.drawString(banner, pad, 30);
        g.drawImage(left, pad, topH, null);
        g.drawImage(right, pad * 2 + left.getWidth(), topH, null);
        g.setColor(new Color(0x455A64));
        g.fillRect(pad + left.getWidth() + pad / 2 - 2, topH, 4, Math.max(left.getHeight(), right.getHeight()));
        g.dispose();
        ImageIO.write(combined, "png", outFile);
    }

    private static void bindAll(long seed) {
        MacroTerrain.bindSeed(seed);
        MacroClimate.bindSeed(seed);
        MacroHydro.bindSeed(seed);
        MacroErosion.bindSeed(seed);
    }

    private static int[] autoPickDetailWindow(int macroCx, int macroCz) {
        int cMinX = Math.floorDiv(macroCx - 11000, CELL);
        int cMaxX = Math.floorDiv(macroCx + 11000, CELL);
        int cMinZ = Math.floorDiv(macroCz - 11000, CELL);
        int cMaxZ = Math.floorDiv(macroCz + 11000, CELL);
        int w = cMaxX - cMinX + 1;
        int h = cMaxZ - cMinZ + 1;
        double[][] scoreGrid = new double[h][w];
        boolean[][] isLand = new boolean[h][w];

        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                CellSnapshot cs = HydroPreviewBridge.cellSnapshot(cx, cz);
                int ix = cx - cMinX, iz = cz - cMinZ;
                if (cs.h() < SEA) continue;
                isLand[iz][ix] = true;
                double s = 0.0;
                double x = HydroPreviewBridge.cellCenter(cx), z = HydroPreviewBridge.cellCenter(cz);
                double[] geo = MacroTerrain.geology(x, z);
                if (cs.river() && !cs.wash()) {
                    s += 3.0 + Math.min(18.0, cs.q() * 0.35);
                    if (geo[19] > 0.20 || Math.abs(geo[10]) > 4.0) s += 10.0;
                    if (geo[14] > 4.0 || geo[18] > 0.25 || geo[5] > 0.25) s += 6.0;
                    if (cs.dir() >= 0 && cs.dir() <= 7) {
                        int nx = cx + NB[cs.dir()][0], nz = cz + NB[cs.dir()][1];
                        if (isHairpinTransition(cx, cz, nx, nz)) s += 26.0;
                    }
                    List<ConfluenceDefect> defs = HydroPreviewBridge.auditConfluencesInCell(cx, cz);
                    for (ConfluenceDefect d : defs) {
                        if (d.uphill()) s += 16.0;
                        if (d.barbed()) s += 12.0;
                    }
                    List<PieceSnapshot> pcs = HydroPreviewBridge.cellPiecesWorld(cx, cz);
                    if (pcs.size() >= 2) s += 5.0 * (pcs.size() - 1);
                    s += countFineUphillInCell(pcs, null) * 4.0;
                }
                scoreGrid[iz][ix] = s;
            }
        }

        double bestScore = -1.0;
        int bestCx = macroCx / CELL, bestCz = macroCz / CELL;
        for (int cz = cMinZ + 4; cz <= cMaxZ - 4; cz++) {
            for (int cx = cMinX + 4; cx <= cMaxX - 4; cx++) {
                double sum = 0.0;
                int landCnt = 0;
                for (int dz = -4; dz <= 4; dz++) {
                    for (int dx = -4; dx <= 4; dx++) {
                        int ix = cx + dx - cMinX, iz = cz + dz - cMinZ;
                        sum += scoreGrid[iz][ix];
                        if (isLand[iz][ix]) landCnt++;
                    }
                }
                if (landCnt < 32) continue;
                if (sum > bestScore) {
                    bestScore = sum;
                    bestCx = cx;
                    bestCz = cz;
                }
            }
        }
        return new int[]{(int) HydroPreviewBridge.cellCenter(bestCx), (int) HydroPreviewBridge.cellCenter(bestCz)};
    }

    private static Metrics runMultiSeedAudit() {
        Metrics total = new Metrics();
        for (long seed : AUDIT_SEEDS) {
            bindAll(seed);
            Metrics m = scanSeedAudit(-24, 24, -12, 12, -8, 8);
            total.d8Transitions += m.d8Transitions;
            total.d8Hairpins135 += m.d8Hairpins135;
            total.tribUphill += m.tribUphill;
            total.tribBarbed += m.tribBarbed;
            total.fineRiverUphill += m.fineRiverUphill;
            total.fineRiverSteps += m.fineRiverSteps;
            total.maxCrossTilt = Math.max(total.maxCrossTilt, m.maxCrossTilt);
            total.creekUphill += m.creekUphill;
            total.subSeaLakes += m.subSeaLakes;
            total.dryDepressions += m.dryDepressions;
            total.highOverflows += m.highOverflows;
            total.subSeaRiverCells += m.subSeaRiverCells;
            total.riverLenTotal += m.riverLenTotal;
            total.riverLenTect += m.riverLenTect;
            total.riverCells += m.riverCells;
            total.landCells += m.landCells;
        }
        return total;
    }

    private static Metrics scanSeedAudit(int cMin, int cMax, int fineMin, int fineMax, int creekMin, int creekMax) {
        Metrics m = new Metrics();
        for (int cz = cMin; cz <= cMax; cz++) {
            for (int cx = cMin; cx <= cMax; cx++) {
                CellSnapshot cs = HydroPreviewBridge.cellSnapshot(cx, cz);
                double wx = HydroPreviewBridge.cellCenter(cx), wz = HydroPreviewBridge.cellCenter(cz);
                if (cs.h() < SEA) {
                    continue;
                }
                m.landCells++;
                if (cs.river() && !cs.wash()) {
                    m.riverCells++;
                    if (cs.dir() >= 0 && cs.dir() <= 7) {
                        int nx = cx + NB[cs.dir()][0], nz = cz + NB[cs.dir()][1];
                        m.d8Transitions++;
                        if (isHairpinTransition(cx, cz, nx, nz)) m.d8Hairpins135++;
                        double stepLen = ((cs.dir() & 1) == 1 ? Math.sqrt(2.0) : 1.0) * CELL;
                        m.riverLenTotal += stepLen;
                        if (inTectonicCorridor(wx, wz)) m.riverLenTect += stepLen;
                    }
                    List<ConfluenceDefect> defs = HydroPreviewBridge.auditConfluencesInCell(cx, cz);
                    for (ConfluenceDefect d : defs) {
                        if (d.uphill()) m.tribUphill++;
                        if (d.barbed()) m.tribBarbed++;
                    }
                    if (cx >= fineMin && cx <= fineMax && cz >= fineMin && cz <= fineMax) {
                        List<PieceSnapshot> pcs = HydroPreviewBridge.cellPiecesWorld(cx, cz);
                        int[] steps = {0};
                        m.fineRiverUphill += countFineUphillInCell(pcs, null, steps);
                        m.fineRiverSteps += steps[0];
                        m.maxCrossTilt = Math.max(m.maxCrossTilt, HydroPreviewBridge.maxCrossTiltInCell(cx, cz));
                    }
                }
            }
        }
        for (int cz = -40; cz <= 40; cz++) {
            for (int cx = -40; cx <= 40; cx++) {
                CellSnapshot cs = HydroPreviewBridge.cellSnapshot(cx, cz);
                if (cs.h() < SEA) {
                    double[] ib = HydroPreviewBridge.inlandBasinCellAt(cx, cz);
                    int kind = (int) Math.round(ib[0]);
                    if (kind == 1) m.subSeaLakes++;
                    else if (kind == 2) m.dryDepressions++;
                    else if (kind == 3) m.highOverflows++;
                } else if (cs.river() && !cs.wash() && Double.isFinite(cs.level()) && cs.level() < SEA - 0.5) {
                    m.subSeaRiverCells++;
                }
            }
        }
        for (int cz = creekMin; cz <= creekMax; cz++) {
            for (int cx = creekMin; cx <= creekMax; cx++) {
                m.creekUphill += ErosionPreviewBridge.countUphillStepsInCell(cx, cz, null);
            }
        }
        return m;
    }

    private static boolean inTectonicCorridor(double x, double z) {
        double[] geo = MacroTerrain.geology(x, z);
        int kind = (int) Math.round(geo[8]);
        return geo[14] > 4.0 || geo[18] > 0.25 || geo[5] > 0.25 || (kind == 3 && geo[7] < 550.0);
    }

    private static boolean isHairpinTransition(int cx, int cz, int dx, int dz) {
        CellSnapshot dn = HydroPreviewBridge.cellSnapshot(dx, dz);
        if (!dn.river() || dn.wash() || dn.dir() < 0 || dn.dir() > 7) return false;
        CellSnapshot cur = HydroPreviewBridge.cellSnapshot(cx, cz);
        if (cur.dir() < 0 || cur.dir() > 7) return false;
        double ax = NB[cur.dir()][0], az = NB[cur.dir()][1];
        double bx = NB[dn.dir()][0], bz = NB[dn.dir()][1];
        double al = Math.hypot(ax, az), bl = Math.hypot(bx, bz);
        double dot = (ax * bx + az * bz) / (al * bl);
        return dot < -0.5;
    }

    private static int countFineUphillInCell(List<PieceSnapshot> pcs, List<double[]> badSegmentsOut) {
        return countFineUphillInCell(pcs, badSegmentsOut, null);
    }

    private static int countFineUphillInCell(List<PieceSnapshot> pcs, List<double[]> badSegmentsOut, int[] stepCountOut) {
        int bad = 0;
        for (PieceSnapshot pc : pcs) {
            if (pc.wash() || pc.offshore() || pc.worldX().length < 2) continue;
            double[] wx = pc.worldX(), wz = pc.worldZ();
            double prevW = Double.NaN, prevX = 0.0, prevZ = 0.0;
            for (int i = 0; i < wx.length; i++) {
                double wl = MacroHydro.waterLevel(wx[i], wz[i]);
                if (!Double.isNaN(wl)) {
                    if (!Double.isNaN(prevW)) {
                        if (stepCountOut != null) stepCountOut[0]++;
                        if (wl > prevW + 0.05) {
                            bad++;
                            if (badSegmentsOut != null) {
                                badSegmentsOut.add(new double[]{prevX, prevZ, wx[i], wz[i]});
                            }
                        }
                    }
                    prevW = wl;
                    prevX = wx[i];
                    prevZ = wz[i];
                }
            }
        }
        return bad;
    }

    private static Metrics renderMap(
            long seed, int centerX, int centerZ, int radius, int step, boolean withCreeks,
            String title, int boxCx, int boxCz, int boxR, Metrics multiMetrics, File outFile) throws Exception {
        int size = 2 * radius / step + 1;
        double[][] hGrid = new double[size][size];
        double[][] pGrid = new double[size][size];
        double[][] geoRift = new double[size][size];
        double[][] geoSuture = new double[size][size];
        double[][] geoFold = new double[size][size];
        int[][] basinKind = new int[size][size];
        double[][] basinWL = new double[size][size];

        int orgX = centerX - radius, orgZ = centerZ - radius;
        java.util.stream.IntStream.range(0, size).parallel().forEach(j -> {
            double z = orgZ + (double) j * step;
            for (int i = 0; i < size; i++) {
                double x = orgX + (double) i * step;
                double h = MacroTerrain.height(x, z);
                hGrid[j][i] = h;
                pGrid[j][i] = MacroClimate.precipitation(x, z);
                double[] g = MacroTerrain.geology(x, z);
                geoRift[j][i] = g[14];
                int kind = (int) Math.round(g[8]);
                geoSuture[j][i] = Math.max(g[18], kind == 3 ? Math.max(0.0, 1.0 - g[7] / 550.0) : 0.0);
                geoFold[j][i] = g[19];
                if (h < SEA + 15.0) {
                    double[] ib = HydroPreviewBridge.inlandBasinAt(x, z);
                    basinKind[j][i] = (int) Math.round(ib[0]);
                    basinWL[j][i] = ib[1];
                }
            }
        });

        int topH = 54;
        int footH = 74;
        BufferedImage img = new BufferedImage(size, size + topH + footH, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                double h = hGrid[j][i];
                double hL = hGrid[j][Math.max(0, i - 1)];
                double hR = hGrid[j][Math.min(size - 1, i + 1)];
                double hU = hGrid[Math.max(0, j - 1)][i];
                double hD = hGrid[Math.min(size - 1, j + 1)][i];
                double gx = (hR - hL) / (2.0 * step);
                double gz = (hD - hU) / (2.0 * step);
                double shade = Math.max(0.62, Math.min(1.18, 0.96 - 0.85 * (gx + gz)));

                int rgb;
                int bKind = basinKind[j][i];
                if (h < SEA) {
                    if (bKind == 1) {
                        double wl = Double.isFinite(basinWL[j][i]) ? basinWL[j][i] : SEA;
                        if (h <= wl) {
                            rgb = blend(0x005B6E, 0x008FA3, clamp01((h - (wl - 18.0)) / 18.0));
                        } else {
                            rgb = scaleRgb(0xD8C394, shade);
                        }
                    } else if (bKind == 2) {
                        rgb = scaleRgb(0xCF8E4E, shade);
                    } else if (bKind == 3) {
                        rgb = 0x1565C0;
                    } else {
                        rgb = waterRgb(SEA - h);
                    }
                } else if (bKind == 3 && Double.isFinite(basinWL[j][i]) && h < basinWL[j][i]) {
                    rgb = 0x1565C0;
                } else {
                    rgb = scaleRgb(landRgb(h - SEA), shade);
                    double p = pGrid[j][i];
                    double lowMask = 1.0 - clamp01((h - SEA - 110.0) / 55.0);
                    if (p < 0.20) {
                        rgb = blend(rgb, 0xE2C992, 0.40 * clamp01((0.20 - p) / 0.14) * lowMask);
                    } else if (p < 0.30) {
                        rgb = blend(rgb, 0xD8C69B, 0.15 * clamp01((0.30 - p) / 0.10) * lowMask);
                    }
                    if (!withCreeks) {
                        boolean aridHere = p < 0.20;
                        boolean aridBound = (i + 1 < size && hGrid[j][i + 1] >= SEA && (pGrid[j][i + 1] < 0.20) != aridHere)
                            || (j + 1 < size && hGrid[j + 1][i] >= SEA && (pGrid[j + 1][i] < 0.20) != aridHere);
                        if (aridBound) {
                            rgb = blend(rgb, 0xC68B49, 0.55);
                        }
                    }
                    if (geoFold[j][i] > 0.25) {
                        double fw = clamp01((geoFold[j][i] - 0.25) / 0.50);
                        rgb = blend(rgb, 0xB89F78, 0.16 * fw);
                    }
                    if (geoRift[j][i] > 4.0) {
                        rgb = blend(rgb, 0xE69F45, 0.22 * clamp01((geoRift[j][i] - 4.0) / 16.0));
                    }
                    if (geoSuture[j][i] > 0.25) {
                        rgb = blend(rgb, 0xA864A8, 0.20 * clamp01((geoSuture[j][i] - 0.25) / 0.50));
                    }
                }

                boolean coastEdge = (i + 1 < size && (hGrid[j][i + 1] < SEA) != (h < SEA))
                    || (j + 1 < size && (hGrid[j + 1][i] < SEA) != (h < SEA));
                if (coastEdge) {
                    rgb = (bKind == 2) ? 0x6D4C2F : 0x1B3B5A;
                }
                img.setRGB(i, topH + j, rgb);
            }
        }

        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.clipRect(0, topH, size, size);

        int cMinX = Math.floorDiv(orgX - CELL, CELL);
        int cMaxX = Math.floorDiv(orgX + 2 * radius + CELL, CELL);
        int cMinZ = Math.floorDiv(orgZ - CELL, CELL);
        int cMaxZ = Math.floorDiv(orgZ + 2 * radius + CELL, CELL);

        // Paint macro lakes on actual basin floor (< level)
        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                CellSnapshot cs = HydroPreviewBridge.cellSnapshot(cx, cz);
                if (!cs.lake() || Double.isNaN(cs.level())) continue;
                int px0 = Math.max(0, (int) Math.floor((cx * CELL - orgX) / (double) step));
                int px1 = Math.min(size - 1, (int) Math.ceil(((cx + 1) * CELL - orgX) / (double) step));
                int pz0 = Math.max(0, (int) Math.floor((cz * CELL - orgZ) / (double) step));
                int pz1 = Math.min(size - 1, (int) Math.ceil(((cz + 1) * CELL - orgZ) / (double) step));
                int lRgb = cs.dryLake() ? 0xEFEAD8 : (cs.exorheicWetLake() ? 0x1E88E5 : 0x00ACC1);
                for (int jj = pz0; jj <= pz1; jj++) {
                    for (int ii = px0; ii <= px1; ii++) {
                        if (hGrid[jj][ii] < cs.level() - 0.1) {
                            img.setRGB(ii, topH + jj, lRgb);
                        }
                    }
                }
            }
        }

        // Draw Creeks on zoomed detail map
        if (withCreeks) {
            g.setStroke(new BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x4FC3F7));
            for (int cz = cMinZ; cz <= cMaxZ; cz++) {
                for (int cx = cMinX; cx <= cMaxX; cx++) {
                    for (double[][] poly : ErosionPreviewBridge.creekPolylinesInCell(cx, cz)) {
                        drawPolyline(g, poly[0], poly[1], orgX, orgZ, step, topH);
                    }
                }
            }
        }

        // Draw Rivers & gather window diagnostics
        Metrics win = new Metrics();
        List<double[]> hairpins = new ArrayList<>();
        List<ConfluenceDefect> confDefects = new ArrayList<>();
        List<double[]> fineBad = new ArrayList<>();

        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                CellSnapshot cs = HydroPreviewBridge.cellSnapshot(cx, cz);
                if (!cs.river() && !cs.wash()) continue;

                if (cs.river() && !cs.wash()) {
                    win.riverCells++;
                    if (cs.dir() >= 0 && cs.dir() <= 7) {
                        int nx = cx + NB[cs.dir()][0], nz = cz + NB[cs.dir()][1];
                        win.d8Transitions++;
                        if (isHairpinTransition(cx, cz, nx, nz)) {
                            win.d8Hairpins135++;
                            hairpins.add(new double[]{HydroPreviewBridge.cellCenter(nx), HydroPreviewBridge.cellCenter(nz)});
                        }
                    }
                    List<ConfluenceDefect> defs = HydroPreviewBridge.auditConfluencesInCell(cx, cz);
                    for (ConfluenceDefect d : defs) {
                        if (d.uphill()) win.tribUphill++;
                        if (d.barbed()) win.tribBarbed++;
                        confDefects.add(d);
                    }
                }

                List<PieceSnapshot> pcs = HydroPreviewBridge.cellPiecesWorld(cx, cz);
                if (!cs.wash() && cs.river()) {
                    win.fineRiverUphill += countFineUphillInCell(pcs, fineBad);
                }

                for (PieceSnapshot pc : pcs) {
                    if (pc.offshore() || pc.worldX().length < 2) continue;
                    double qMid = HydroPreviewBridge.qAt(pc, 0.5);
                    double hw = pc.wash() ? 1.8 : Discharge.halfWidth(qMid);
                    float strokePx = (float) Math.max(1.1, Math.min(6.0, (2.0 * hw) / Math.max(4.0, step * 0.65)));
                    if (pc.wash()) {
                        g.setColor(new Color(0x4A2A10));
                        g.setStroke(new BasicStroke(Math.max(2.4f, strokePx + 1.4f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                            4.0f, new float[]{7.0f, 5.0f}, 0.0f));
                        drawPolyline(g, pc.worldX(), pc.worldZ(), orgX, orgZ, step, topH);
                        g.setColor(new Color(0xF2C97D));
                        g.setStroke(new BasicStroke(Math.max(1.2f, strokePx * 0.75f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                            4.0f, new float[]{7.0f, 5.0f}, 0.0f));
                        drawPolyline(g, pc.worldX(), pc.worldZ(), orgX, orgZ, step, topH);
                    } else {
                        g.setColor(qMid >= 40.0 ? new Color(0x0B3C7D)
                            : (qMid >= 12.0 ? new Color(0x1565C0) : new Color(0x2196F3)));
                        g.setStroke(new BasicStroke(strokePx, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        drawPolyline(g, pc.worldX(), pc.worldZ(), orgX, orgZ, step, topH);
                    }

                    if (!pc.wash() && qMid >= (withCreeks ? 4.0 : 12.0) && pc.worldX().length >= 4) {
                        int m = pc.worldX().length / 2;
                        drawArrowHead(g, pc.worldX()[m - 1], pc.worldZ()[m - 1], pc.worldX()[m + 1], pc.worldZ()[m + 1],
                            orgX, orgZ, step, topH, Math.max(4.5, strokePx * 1.9));
                    }
                }
            }
        }

        if (withCreeks) {
            List<double[]> creekBad = new ArrayList<>();
            for (int cz = cMinZ; cz <= cMaxZ; cz++) {
                for (int cx = cMinX; cx <= cMaxX; cx++) {
                    win.creekUphill += ErosionPreviewBridge.countUphillStepsInCell(cx, cz, creekBad);
                }
            }
            g.setColor(new Color(0xFF6D00));
            g.setStroke(new BasicStroke(2.2f));
            for (double[] pt : creekBad) {
                double px = (pt[0] - orgX) / step;
                double py = topH + (pt[1] - orgZ) / step;
                g.draw(new Ellipse2D.Double(px - 3.5, py - 3.5, 7.0, 7.0));
            }
        }

        // Orange-Red fine river uphill climb highlights
        g.setColor(new Color(0xFF5722));
        g.setStroke(new BasicStroke(withCreeks ? 3.0f : 2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (double[] seg : fineBad) {
            double x0 = (seg[0] - orgX) / step, y0 = topH + (seg[1] - orgZ) / step;
            double x1 = (seg[2] - orgX) / step, y1 = topH + (seg[3] - orgZ) / step;
            g.drawLine((int) Math.round(x0), (int) Math.round(y0), (int) Math.round(x1), (int) Math.round(y1));
        }

        // Red circles for D8 135-deg hairpins
        g.setStroke(new BasicStroke(2.4f));
        g.setColor(new Color(0xFF1744));
        double hRad = withCreeks ? 11.0 : 8.5;
        for (double[] hp : hairpins) {
            double px = (hp[0] - orgX) / step;
            double py = topH + (hp[1] - orgZ) / step;
            g.draw(new Ellipse2D.Double(px - hRad, py - hRad, hRad * 2.0, hRad * 2.0));
        }

        // Magenta triangles for confluence uphill / barbed joins
        g.setColor(new Color(0xFF00E5));
        for (ConfluenceDefect cd : confDefects) {
            double px = (cd.wx() - orgX) / step;
            double py = topH + (cd.wz() - orgZ) / step;
            double tr = withCreeks ? 8.0 : 6.0;
            Path2D tri = new Path2D.Double();
            tri.moveTo(px, py - tr);
            tri.lineTo(px - tr * 0.85, py + tr * 0.65);
            tri.lineTo(px + tr * 0.85, py + tr * 0.65);
            tri.closePath();
            g.fill(tri);
        }

        // Inset zoom bounding box on Continental map
        if (boxR > 0) {
            g.setColor(new Color(0xFFD54F));
            Stroke dashed = new BasicStroke(2.0f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                6.0f, new float[]{8.0f, 6.0f}, 0.0f);
            g.setStroke(dashed);
            int bx = (int) Math.round(((boxCx - boxR) - orgX) / (double) step);
            int bz = topH + (int) Math.round(((boxCz - boxR) - orgZ) / (double) step);
            int bw = (int) Math.round((2.0 * boxR) / step);
            g.drawRect(bx, bz, bw, bw);
        }

        // Header & Footer chrome
        g.setClip(0, 0, size, size + topH + footH);
        g.setColor(new Color(0x18222F));
        g.fillRect(0, 0, size, topH);
        g.fillRect(0, topH + size, size, footH);

        g.setColor(new Color(0xF0F4F8));
        g.setFont(new Font("SansSerif", Font.BOLD, 19));
        g.drawString(title, 18, 25);
        g.setColor(new Color(0xB0BEC5));
        g.setFont(new Font("Monospaced", Font.PLAIN, 13));
        g.drawString(String.format(Locale.ROOT,
            "seed=%d  center=(%d,%d)  span=%dx%d blocks  step=%d",
            seed, centerX, centerZ, radius * 2, radius * 2, step), 18, 45);

        int fy = topH + size + 24;
        g.setColor(new Color(0xECEFF1));
        g.setFont(new Font("Monospaced", Font.BOLD, 14));
        g.drawString(String.format(Locale.ROOT,
            "4-Seed Audit: D8-135Hairpins=%d  TribUphill=%d  TribBarbed=%d  FineRivUphill=%d  CreekUphill=%d  MaxCrossTilt=%.2f  TectRiver=%.1f%%",
            multiMetrics.d8Hairpins135, multiMetrics.tribUphill, multiMetrics.tribBarbed,
            multiMetrics.fineRiverUphill, multiMetrics.creekUphill, multiMetrics.maxCrossTilt,
            multiMetrics.tectSharePct()), 18, fy);
        g.setColor(new Color(0xB0BEC5));
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        g.drawString(String.format(Locale.ROOT,
            "Window: D8Hairpins=%d  TribDefects=%d  FineUphill=%d%s  |  [Red O]=135°  [Magenta Δ]=Trib  [Orange]=Uphill  [Gold/Brown Dash]=Dry Wash  [Tan Contour]=Arid P<0.20  [Teal/Ochre]=SubSea<63",
            win.d8Hairpins135, win.tribUphill + win.tribBarbed, win.fineRiverUphill,
            withCreeks ? "  CreekUphill=" + win.creekUphill : ""), 16, fy + 26);

        g.dispose();
        ImageIO.write(img, "png", outFile);
        return win;
    }

    private static void drawPolyline(Graphics2D g, double[] xs, double[] zs, int orgX, int orgZ, int step, int topH) {
        Path2D p = new Path2D.Double();
        p.moveTo((xs[0] - orgX) / step, topH + (zs[0] - orgZ) / step);
        for (int i = 1; i < xs.length; i++) {
            p.lineTo((xs[i] - orgX) / step, topH + (zs[i] - orgZ) / step);
        }
        g.draw(p);
    }

    private static void drawArrowHead(Graphics2D g, double x0, double z0, double x1, double z1,
                                      int orgX, int orgZ, int step, int topH, double sz) {
        double dx = (x1 - x0) / step, dz = (z1 - z0) / step;
        double dl = Math.hypot(dx, dz);
        if (dl < 1e-4) return;
        dx /= dl; dz /= dl;
        double cx = (0.5 * (x0 + x1) - orgX) / step;
        double cy = topH + (0.5 * (z0 + z1) - orgZ) / step;
        double bx = cx - dx * sz, by = cy - dz * sz;
        double nx = -dz * (sz * 0.52), ny = dx * (sz * 0.52);
        Path2D arrow = new Path2D.Double();
        arrow.moveTo(cx + dx * (sz * 0.3), cy + dz * (sz * 0.3));
        arrow.lineTo(bx + nx, by + ny);
        arrow.lineTo(bx - nx, by - ny);
        arrow.closePath();
        g.fill(arrow);
    }

    private static String formatMetrics(long seed, String tag, int macroCx, int macroCz, int detailCx, int detailCz,
                                        Metrics multi, Metrics macroWin, Metrics detailWin) {
        return String.format(Locale.ROOT,
            "=== WaterNetworkPreview [%s] seed=%d macro=(%d,%d) detail=(%d,%d) ===%n"
                + "4-Seed Aggregate (±24 cells hydro, ±12 fine, ±8 creeks):%n"
                + "  d8Transitions    = %d%n"
                + "  d8Hairpins135    = %d (%.2f%%)%n"
                + "  tribUphill       = %d%n"
                + "  tribBarbed       = %d%n"
                + "  fineRiverUphill  = %d / %d steps%n"
                + "  maxCrossTilt     = %.3f blocks%n"
                + "  creekUphill      = %d%n"
                + "  inlandBasins<63  = subSeaLakes:%d  dryDepressions:%d  highOverflows:%d  subSeaRiverCells:%d%n"
                + "  tectonicRiverPct = %.1f%% (tectLen=%.0f / total=%.0f)%n"
                + "MacroWindow: hairpins=%d tribUp=%d tribBarb=%d fineUp=%d%n"
                + "DetailWindow: hairpins=%d tribUp=%d tribBarb=%d fineUp=%d creekUp=%d%n",
            tag, seed, macroCx, macroCz, detailCx, detailCz,
            multi.d8Transitions, multi.d8Hairpins135,
            100.0 * multi.d8Hairpins135 / Math.max(1, multi.d8Transitions),
            multi.tribUphill, multi.tribBarbed, multi.fineRiverUphill, multi.fineRiverSteps,
            multi.maxCrossTilt, multi.creekUphill,
            multi.subSeaLakes, multi.dryDepressions, multi.highOverflows, multi.subSeaRiverCells,
            multi.tectSharePct(), multi.riverLenTect, multi.riverLenTotal,
            macroWin.d8Hairpins135, macroWin.tribUphill, macroWin.tribBarbed, macroWin.fineRiverUphill,
            detailWin.d8Hairpins135, detailWin.tribUphill, detailWin.tribBarbed, detailWin.fineRiverUphill, detailWin.creekUphill);
    }

    private static int waterRgb(double depth) {
        double t = clamp01(depth / 120.0);
        return lerpRgb(0x4682B4, 0x10284B, t);
    }

    private static int landRgb(double above) {
        if (above <= 28.0) return lerpRgb(0xB8CE9E, 0xD2C89E, above / 28.0);
        if (above <= 95.0) return lerpRgb(0xD2C89E, 0x9C8468, (above - 28.0) / 67.0);
        return lerpRgb(0x9C8468, 0xECEFF2, clamp01((above - 95.0) / 180.0));
    }

    private static int lerpRgb(int c0, int c1, double t) {
        double u = clamp01(t);
        int r = (int) (((c0 >> 16) & 0xFF) + ((((c1 >> 16) & 0xFF) - ((c0 >> 16) & 0xFF)) * u));
        int g = (int) (((c0 >> 8) & 0xFF) + ((((c1 >> 8) & 0xFF) - ((c0 >> 8) & 0xFF)) * u));
        int b = (int) ((c0 & 0xFF) + (((c1 & 0xFF) - (c0 & 0xFF)) * u));
        return (r << 16) | (g << 8) | b;
    }

    private static int blend(int c0, int c1, double w) {
        return lerpRgb(c0, c1, w);
    }

    private static int scaleRgb(int rgb, double f) {
        int r = Math.max(0, Math.min(255, (int) Math.round(((rgb >> 16) & 0xFF) * f)));
        int g = Math.max(0, Math.min(255, (int) Math.round(((rgb >> 8) & 0xFF) * f)));
        int b = Math.max(0, Math.min(255, (int) Math.round((rgb & 0xFF) * f)));
        return (r << 16) | (g << 8) | b;
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
