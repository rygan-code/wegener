package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.SeedEpoch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 双尺度纯加积干盐滩（Playa / Salar）：严格遵守全盆只填不挖不变式 {@code h_new >= h_orig}。
 *
 * <ul>
 *   <li><b>宏观尺度</b>：{@link MacroHydro#nearDryLakeInfo} 极旱内流大盆，水平向上淤平至整数对齐盐壳平面，
 *       有补给且足够深的天然子洼通过差分减薄加积留出 1 格浅卤水镜面（绝不下切原地形）；</li>
 *   <li><b>中尺度</b>：在干旱盆岭区先以 {@code MacroTerrain} 粗格网 Priority-Flood 极速预筛（淘汰 ~96% 非闭合单元），
 *       再对真闭合洼地运行局部 {@code baseFinal} 精确 Priority-Flood，按天然等高线将洼底严格<b>向上填平</b>至
 *       {@code hSpill} 以下盐壳平面（边缘在等高线处自然归零，零圆环、零下挖陡壁），深且有补给的天然子洼同样以差分少填留出等高线浅卤水镜面。</li>
 * </ul>
 */
public final class SaltPlayas {
    private SaltPlayas() {}

    static final int GRID = 320;
    private static final int STEP = 8;
    private static final int PAD_N = 10;                       // 80m 四周护套 -> N = 60（480×480m 局部闭盆窗口）
    private static final int CORE_N = GRID / STEP;             // 40
    private static final int N = CORE_N + 2 * PAD_N;           // 60

    private static final int C_STEP = 16;                      // Stage-1 粗筛步长 16m
    private static final int C_PAD = 5;                        // 80m 四周护套
    private static final int C_CORE = GRID / C_STEP;           // 20
    private static final int CN = C_CORE + 2 * C_PAD;          // 30

    private static final int CACHE_MAX = 48_000;
    private static final PlayaBasin[] NO_BASINS = new PlayaBasin[0];

    private static final class State {
        final long seed;
        final long epoch;
        final ConcurrentHashMap<Long, PlayaBasin[]> basins = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE = new State(0L, 0L);
    private static final ThreadLocal<double[]> WB_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    private static final class PlayaWindow {
        long epoch = Long.MIN_VALUE;
        int gx, gz;
        PlayaBasin[] basins = NO_BASINS;
    }
    private static final ThreadLocal<PlayaWindow> WIN_CACHE = ThreadLocal.withInitial(PlayaWindow::new);

    static final class PlayaBasin {
        final double x0, z0, x1, z1;
        final int wG, hG;
        final double minX, minZ, maxX, maxZ;
        final double saltCrustY, brineLevel, brineBedY, brineCutY, hMin, hSpill;
        final boolean hasBrine;
        final float[] mask;
        final float[] reliefMask;

        PlayaBasin(double x0, double z0, int wG, int hG,
                   double minX, double minZ, double maxX, double maxZ,
                   double saltCrustY, boolean hasBrine, double brineLevel, double brineBedY, double brineCutY,
                   double hMin, double hSpill, float[] mask, float[] reliefMask) {
            this.x0 = x0;
            this.z0 = z0;
            this.wG = wG;
            this.hG = hG;
            this.x1 = x0 + (wG - 1) * (double) STEP;
            this.z1 = z0 + (hG - 1) * (double) STEP;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.saltCrustY = saltCrustY;
            this.hasBrine = hasBrine;
            this.brineLevel = brineLevel;
            this.brineBedY = brineBedY;
            this.brineCutY = brineCutY;
            this.hMin = hMin;
            this.hSpill = hSpill;
            this.mask = mask;
            this.reliefMask = reliefMask;
        }

        boolean inBox(double x, double z) {
            return x >= x0 && x <= x1 && z >= z0 && z <= z1;
        }

        double maskAt(double x, double z) {
            return sampleGrid(mask, x, z);
        }

        double reliefMaskAt(double x, double z) {
            return sampleGrid(reliefMask, x, z);
        }

        private double sampleGrid(float[] grid, double x, double z) {
            if (x < x0 || x >= x1 || z < z0 || z >= z1) return 0.0;
            double fx = (x - x0) / STEP;
            double fz = (z - z0) / STEP;
            int i0 = Math.min(wG - 2, Math.max(0, (int) fx));
            int j0 = Math.min(hG - 2, Math.max(0, (int) fz));
            double ux = fx - i0, uz = fz - j0;
            int idx = j0 * wG + i0;
            double m00 = grid[idx];
            double m10 = grid[idx + 1];
            double m01 = grid[idx + wG];
            double m11 = grid[idx + wG + 1];
            return (m00 + (m10 - m00) * ux) + ((m01 + (m11 - m01) * ux) - (m00 + (m10 - m00) * ux)) * uz;
        }
    }

    static void bindSeed(long s) {
        STATE = new State(s, SeedEpoch.nextErosion());
    }

    static void clearState() {
        STATE = new State(0L, SeedEpoch.nextErosion());
    }

    /** 在连续河湖刻蚀终面 {@code h} 上执行纯向上干盐滩加积淤平（{@code result >= h}）。 */
    static double carve(double x, double z, double h) {
        return carveInternal(x, z, h, true);
    }

    /** 粗尺度 LOD 专用宏观内流盐滩向上填积（跳过中尺度局部 Priority-Flood 与微水系）。 */
    static double carveCoarse(double x, double z, double h) {
        return carveInternal(x, z, h, false);
    }

    private static double carveInternal(double x, double z, double h, boolean includeMeso) {
        if (h < 63.5) return h;
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.38) return h;
        double hFade = sstep(63.5, 65.5, h);
        double[] dry = MacroHydro.dryLakePlayaInfo(x, z);
        double out = h;
        double dryW = 0.0;
        if (dry != null) {
            double crustLv = dry[1], brineEqLv = dry[2], hMin = dry[3];
            double temp = MacroClimate.temperature(x, z);
            double climW = sstep(-4.0, 1.0, temp) * sstep(0.38, 0.26, prec);
            // 盐壳填积气候权重在卤水门控 (climW>=0.55, prec<=0.315) 外侧提前满幅至 1.0，确保卤水镜面边界外围恒有高于水面的盐壳围堤（杜绝等雨量线漏水）
            double crustClimW = sstep(-4.0, 1.0, temp) * sstep(0.38, 0.32, prec);
            long packed = macroPlayaLevels(crustLv, brineEqLv, hMin);
            int kCrust = (int) (packed >>> 32);
            int kBrine = (int) packed;
            double saltCrustY = kCrust + 0.35;
            if (crustClimW > 0.0) {
                dryW = crustClimW * dry[0];
                if (h < saltCrustY) {
                    double avoid = dryW > 0.0 ? Drainage.hydroAvoidFade(x, z, includeMeso, 2.0, 14.0) : 1.0;
                    double targetY = saltCrustY;
                    if (kBrine > 0 && prec <= 0.34 && temp >= 0.0
                            && climW >= 0.55 && dry[0] >= 0.74 && avoid >= 0.92) {
                        double brineCut = kBrine + 0.25;
                        double deepW = sstep(brineCut + 0.25, brineCut - 0.30, h)
                            * sstep(0.74, 0.88, dry[0]) * sstep(0.55, 0.80, climW) * sstep(0.92, 0.98, avoid);
                        if (deepW > 0.0) {
                            double brineBedY = kBrine - 0.35;
                            targetY = saltCrustY + (brineBedY - saltCrustY) * deepW;
                        }
                    }
                    double filled = Math.max(h, targetY);
                    out = h + (filled - h) * dryW * hFade * avoid;
                }
            }
        }
        if (!includeMeso || prec >= 0.34) return out;
        double mesoSuppress = 1.0 - sstep(0.05, 0.25, dryW);
        if (mesoSuppress <= 0.0) return out;
        PlayaBasin[] win = winBasins(STATE, x, z);
        if (win.length == 0) return out;
        double avoid = Double.NaN;
        for (PlayaBasin b : win) {
            if (!b.inBox(x, z) || out >= b.saltCrustY) continue;
            double m = b.maskAt(x, z);
            if (m <= 0.01) continue;
            if (Double.isNaN(avoid)) {
                avoid = Drainage.hydroAvoidFade(x, z, true, 2.0, 14.0);
                if (avoid <= 0.0) return out;
            }
            double w = sstep(0.05, 0.45, m) * hFade * mesoSuppress * avoid;
            double targetY = b.saltCrustY;
            if (b.hasBrine && Double.isFinite(b.brineCutY) && out < b.brineCutY + 0.20) {
                double washClear = sstep(7.0, 11.0, MacroHydro.nearestRiverEdgeWithin(x, z, 12.0, false));
                double deepW = sstep(b.brineCutY + 0.20, b.brineCutY - 0.35, out)
                    * sstep(0.62, 0.88, m) * sstep(0.92, 0.98, avoid) * washClear;
                targetY = b.saltCrustY + (b.brineBedY - b.saltCrustY) * deepW;
            }
            double filled = Math.max(out, targetY);
            out = out + (filled - out) * w;
        }
        return out;
    }

    /** 封闭浅卤水镜面水位（仅当实心床面严格低于差分少填卤水面），非卤水区返回 NaN。 */
    static double water(double x, double z, double ground) {
        return waterInternal(x, z, ground, true);
    }

    /** 粗尺度 LOD 专用宏观干盐湖浅卤水水位（跳过小溪/小湖/中尺度盐盘缓存）。 */
    static double waterCoarse(double x, double z, double ground) {
        return waterInternal(x, z, ground, false);
    }

    private static double waterInternal(double x, double z, double ground, boolean includeMeso) {
        if (ground < 63.0) return Double.NaN;
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.36) return Double.NaN;
        double[] dryP = MacroHydro.dryLakePrimaryPlaya(x, z);
        if (dryP != null && prec <= 0.34
                && (!includeMeso || Drainage.creekSignedEdgeDistance(x, z) > 3.0)) {
            double crustLv = dryP[0], brineEqLv = dryP[1], hMin = dryP[2];
            double temp = MacroClimate.temperature(x, z);
            double climW = sstep(-4.0, 1.0, temp) * sstep(0.38, 0.26, prec);
            double avoid = Drainage.hydroAvoidFade(x, z, includeMeso, 2.0, 14.0);
            long packed = macroPlayaLevels(crustLv, brineEqLv, hMin);
            int kBrine = (int) packed;
            if (climW >= 0.55 && temp >= 0.0 && avoid >= 0.90 && kBrine > 0) {
                double lv = MacroErosion.softTopCap(kBrine + 0.85);
                if (ground < lv) return lv;
            }
        }
        if (!includeMeso || prec >= 0.34) return Double.NaN;
        double[] cg = MacroHydro.channelGeom(x, z);
        if (cg != null && cg[0] <= cg[1] + 3.0) return Double.NaN;
        PlayaBasin[] win = winBasins(STATE, x, z);
        if (win.length == 0) return Double.NaN;
        for (PlayaBasin b : win) {
            if (!b.hasBrine || !b.inBox(x, z)) continue;
            if (b.maskAt(x, z) < 0.55) continue;
            double lv = MacroErosion.softTopCap(b.brineLevel);
            if (ground < lv && Drainage.hydroAvoidFade(x, z, true, 2.0, 14.0) >= 0.90
                    && MacroHydro.nearestRiverEdgeWithin(x, z, 12.0, false) >= 7.5) {
                return lv;
            }
        }
        return Double.NaN;
    }

    /** 起伏层掩膜：抹平纯加积盐滩随机微起伏并钳制卤水外围盐壳负起伏，防漏水。 */
    static double applyReliefMask(double x, double z, double h, double r) {
        if (r == 0.0 || h < 63.5) return r;
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.38) return r;
        double out = r;
        double[] dry = MacroHydro.dryLakePlayaInfo(x, z);
        if (dry != null) {
            double temp = MacroClimate.temperature(x, z);
            double climW = sstep(-4.0, 1.0, temp) * sstep(0.38, 0.32, prec);
            long packed = macroPlayaLevels(dry[1], dry[2], dry[3]);
            int kCrust = (int) (packed >>> 32);
            int kBrine = (int) packed;
            double saltCrustY = kCrust + 0.35;
            double upSpan = out > 0.0 ? Math.max(4.5, 1.15 * out) : 1.2;
            if (climW > 0.0 && h < saltCrustY + upSpan) {
                double panMask = climW * dry[0] * sstep(saltCrustY + upSpan, saltCrustY - 0.05, h);
                out *= (1.0 - panMask);
                if (out < 0.0 && kBrine > 0 && h >= kBrine + 0.95) {
                    double lim = Math.min(0.0, kBrine + 1.25 - h);
                    if (out < lim) out = out + (lim - out) * dry[0];
                } else if (out < 0.0 && kCrust >= 66 && h >= saltCrustY - 0.25) {
                    double lim = Math.min(0.0, saltCrustY - 0.05 - h);
                    if (out < lim) out = out + (lim - out) * dry[0];
                }
            }
        }
        if (out == 0.0 || prec >= 0.34) return out;
        PlayaBasin[] win = winBasins(STATE, x, z);
        for (PlayaBasin b : win) {
            double upSpan = out > 0.0 ? Math.max(5.5, 1.25 * out) : 1.2;
            if (!b.inBox(x, z) || h > b.saltCrustY + upSpan) continue;
            if (out > 0.0) {
                double rm = b.reliefMaskAt(x, z);
                if (rm <= 0.005) continue;
                double panMask = rm * sstep(b.saltCrustY + upSpan, b.saltCrustY - 0.05, h);
                out *= (1.0 - panMask);
                if (out <= 1e-6) return 0.0;
            } else {
                double m = b.maskAt(x, z);
                if (m <= 0.02) continue;
                double mMask = sstep(0.05, 0.55, m);
                double panMask = mMask * sstep(b.saltCrustY + upSpan, b.saltCrustY - 0.05, h);
                out *= (1.0 - panMask);
                if (out == 0.0) return 0.0;
                if (b.hasBrine && h >= b.brineLevel + 0.15) {
                    double lim = Math.min(0.0, b.brineLevel + 0.45 - h);
                    if (out < lim) out = lim;
                }
            }
        }
        return out;
    }

    /** 防止 liftShallowInlandSag 抬升干盐滩闭合低洼区。 */
    static double sagProtectFade(double x, double z) {
        return sagProtectInternal(x, z, true);
    }

    /** 防止 liftShallowInlandSagCoarse 抬升宏观干盐湖闭合洼地。 */
    static double sagProtectFadeCoarse(double x, double z) {
        return sagProtectInternal(x, z, false);
    }

    private static double sagProtectInternal(double x, double z, boolean includeMeso) {
        double prec = MacroClimate.precipitation(x, z);
        if (prec >= 0.38) return 1.0;
        if (MacroHydro.dryLakePrimaryPlaya(x, z) != null && prec <= 0.36 && MacroClimate.temperature(x, z) >= -4.0) {
            return 0.0;
        }
        if (includeMeso && prec < 0.34) {
            PlayaBasin[] win = winBasins(STATE, x, z);
            for (PlayaBasin b : win) {
                if (b.inBox(x, z) && b.maskAt(x, z) > 0.10) return 0.0;
            }
        }
        return 1.0;
    }

    /** 查询 {@code (x, z)} 处的干盐湖盐滩状态：{intensity(0..1), isBrineCenter(0/1), edgeRho}，无返回 {@code null}。 */
    public static double[] infoAt(double x, double z) {
        return infoAtForBed(x, z, Double.NaN, false);
    }

    /**
     * 基于已知地面高程 {@code hBed} 查询自然等高线盐滩分带信息；{@code coarse == true} 时仅判宏观内流盆，跳过中尺度局部 Priority-Flood。
     */
    public static double[] infoAtForBed(double x, double z, double hBed, boolean coarse) {
        double prec = MacroClimate.precipitation(x, z);
        double temp = MacroClimate.temperature(x, z);
        if (prec >= 0.38 || temp < -4.0) return null;
        double h = hBed;
        double[] dry = MacroHydro.dryLakePlayaInfo(x, z);
        if (dry != null) {
            long packed = macroPlayaLevels(dry[1], dry[2], dry[3]);
            int kCrust = (int) (packed >>> 32);
            int kBrine = (int) packed;
            double saltCrustY = kCrust + 0.35;
            if (Double.isNaN(h)) h = MacroErosion.finalHeight(x, z);
            if (h >= 64.5 && h < saltCrustY + 0.75) {
                double climW = sstep(-4.0, 1.0, temp) * sstep(0.38, 0.26, prec);
                if (climW <= 0.02) return null;
                double intensity = climW * dry[0] * sstep(saltCrustY + 0.75, saltCrustY - 0.15, h);
                if (intensity <= 0.02) return null;
                double rimFrac = Math.max(0.0, Math.min(1.0, (h - (saltCrustY - 0.10)) / 0.85));
                double edgeRho = h <= saltCrustY + 0.08
                    ? 0.25 + 0.28 * (1.0 - climW * dry[0])
                    : 0.56 + 0.40 * rimFrac;
                double brineCut = kBrine > 0 ? kBrine + 0.65 : Double.NEGATIVE_INFINITY;
                double brine = (dry[0] >= 0.72 && h < brineCut && temp >= 0.0 && prec <= 0.34 && climW >= 0.55) ? 1.0 : 0.0;
                return new double[]{intensity, brine, edgeRho};
            }
        }
        if (coarse || prec >= 0.34 || temp < 0.0) return null;
        PlayaBasin[] win = winBasins(STATE, x, z);
        if (win.length == 0) return null;
        for (PlayaBasin b : win) {
            if (!b.inBox(x, z)) continue;
            double m = b.maskAt(x, z);
            if (m <= 0.10) continue;
            if (Double.isNaN(h)) h = MacroErosion.finalHeight(x, z);
            if (h < 64.5 || h > b.saltCrustY + 0.75) continue;
            double intensity = sstep(0.10, 0.50, m) * sstep(b.saltCrustY + 0.75, b.saltCrustY - 0.10, h);
            if (intensity <= 0.02) continue;
            boolean isBrine = b.hasBrine && m >= 0.55 && h < b.brineLevel + 0.05
                && MacroHydro.nearestRiverEdgeWithin(x, z, 12.0, false) >= 7.5;
            double edgeRho;
            if (m >= 0.75 && h <= b.saltCrustY + 0.08) {
                edgeRho = 0.28 + 0.24 * (1.0 - intensity);
            } else {
                double rimFrac = Math.max(0.0, Math.min(1.0, (h - (b.saltCrustY - 0.10)) / 0.85));
                double maskFrac = 1.0 - sstep(0.15, 0.80, m);
                edgeRho = Math.max(0.56 + 0.40 * rimFrac, 0.62 + 0.34 * maskFrac);
            }
            return new double[]{intensity, isBrine ? 1.0 : 0.0, edgeRho};
        }
        return null;
    }

    // ===== 中尺度局部闭合洼地 Priority-Flood 与缓存 =====

    private static PlayaBasin[] winBasins(State st, double x, double z) {
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        PlayaWindow pw = WIN_CACHE.get();
        if (pw.epoch == st.epoch && pw.gx == gx && pw.gz == gz) return pw.basins;
        ArrayList<PlayaBasin> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                PlayaBasin[] cell = basinsInCell(st, gx + dx, gz + dz);
                if (cell.length == 0) continue;
                if (list == null) list = new ArrayList<>(3);
                for (PlayaBasin b : cell) list.add(b);
            }
        }
        PlayaBasin[] out = (list == null || list.isEmpty()) ? NO_BASINS : list.toArray(new PlayaBasin[0]);
        pw.epoch = st.epoch;
        pw.gx = gx;
        pw.gz = gz;
        pw.basins = out;
        return out;
    }

    private static PlayaBasin[] basinsInCell(State st, int gx, int gz) {
        long key = HashKeys.of(gx, gz);
        PlayaBasin[] cached = st.basins.get(key);
        if (cached != null) return cached;
        PlayaBasin[] evaluated = evaluateCell(st, gx, gz);
        if (st.basins.size() > CACHE_MAX) st.basins.clear();
        PlayaBasin[] prev = st.basins.putIfAbsent(key, evaluated);
        return prev != null ? prev : evaluated;
    }

    private static PlayaBasin[] evaluateCell(State st, int gx, int gz) {
        double cellX0 = gx * (double) GRID, cellZ0 = gz * (double) GRID;
        double cellX1 = cellX0 + GRID, cellZ1 = cellZ0 + GRID;

        // 5 点极速气候与陆高预筛
        boolean anyArid = false;
        double[][] probePts = {
            {cellX0 + 0.5 * GRID, cellZ0 + 0.5 * GRID},
            {cellX0, cellZ0}, {cellX1, cellZ0}, {cellX0, cellZ1}, {cellX1, cellZ1}
        };
        for (double[] pt : probePts) {
            if (MacroClimate.precipitation(pt[0], pt[1]) < 0.34
                    && MacroClimate.temperature(pt[0], pt[1]) >= 0.0
                    && MacroTerrain.height(pt[0], pt[1]) >= 64.5) {
                anyArid = true;
                break;
            }
        }
        if (!anyArid) return NO_BASINS;

        // Stage 1: 廉价 MacroTerrain (STEP=16) 粗 Priority-Flood 淘汰 ~96% 非闭合干旱格元
        double cx0 = cellX0 - C_PAD * C_STEP;
        double cz0 = cellZ0 - C_PAD * C_STEP;
        double[] cH = new double[CN * CN];
        double[] cSpill = new double[CN * CN];
        for (int j = 0; j < CN; j++) {
            double wz = cz0 + j * C_STEP;
            for (int i = 0; i < CN; i++) {
                cH[j * CN + i] = MacroTerrain.height(cx0 + i * C_STEP, wz);
            }
        }
        runPriorityFlood(cH, CN, cSpill);
        int cClosed = 0;
        double cMaxDep = 0.0;
        for (int j = C_PAD - 1; j <= C_PAD + C_CORE; j++) {
            for (int i = C_PAD - 1; i <= C_PAD + C_CORE; i++) {
                int idx = j * CN + i;
                if (cH[idx] < 64.5) continue;
                double dep = cSpill[idx] - cH[idx];
                if (dep >= 0.45) cClosed++;
                if (dep > cMaxDep) cMaxDep = dep;
            }
        }
        if (cMaxDep < 0.85 || cClosed < 3) return NO_BASINS;

        // Stage 2: baseFinal 局部 Priority-Flood (STEP=8, N=60) 精确识别真闭合盆地轮廓
        double x0 = cellX0 - PAD_N * STEP;
        double z0 = cellZ0 - PAD_N * STEP;
        double[] h = new double[N * N];
        double[] spill = new double[N * N];
        for (int j = 0; j < N; j++) {
            double wz = z0 + j * STEP;
            for (int i = 0; i < N; i++) {
                h[j * N + i] = MacroErosion.baseFinal(x0 + i * STEP, wz);
            }
        }
        runPriorityFlood(h, N, spill);

        boolean[] compVis = new boolean[N * N];
        int[] bfsQueue = new int[N * N];
        int[] compNodes = new int[N * N];
        ArrayList<PlayaBasin> owned = null;
        int[] dx4 = {1, -1, 0, 0};
        int[] dz4 = {0, 0, 1, -1};

        for (int jSeed = PAD_N; jSeed < PAD_N + CORE_N; jSeed++) {
            for (int iSeed = PAD_N; iSeed < PAD_N + CORE_N; iSeed++) {
                int seedIdx = jSeed * N + iSeed;
                if (compVis[seedIdx]) continue;
                if (h[seedIdx] < 64.5 || spill[seedIdx] - h[seedIdx] < 0.35) continue;

                int qHead = 0, qTail = 0, cCount = 0;
                bfsQueue[qTail++] = seedIdx;
                compVis[seedIdx] = true;
                boolean touchesBorder = false;
                int minIdx = seedIdx;
                double hMin = h[seedIdx];

                while (qHead < qTail) {
                    int cur = bfsQueue[qHead++];
                    compNodes[cCount++] = cur;
                    if (h[cur] < hMin || (h[cur] == hMin && cur < minIdx)) {
                        hMin = h[cur];
                        minIdx = cur;
                    }
                    int ci = cur % N, cj = cur / N;
                    if (ci <= 1 || ci >= N - 2 || cj <= 1 || cj >= N - 2) {
                        touchesBorder = true;
                    }
                    for (int d = 0; d < 4; d++) {
                        int ni = ci + dx4[d], nj = cj + dz4[d];
                        if (ni < 0 || ni >= N || nj < 0 || nj >= N) continue;
                        int nidx = nj * N + ni;
                        if (compVis[nidx]) continue;
                        if (h[nidx] < 64.5 || spill[nidx] - h[nidx] < 0.35) continue;
                        compVis[nidx] = true;
                        bfsQueue[qTail++] = nidx;
                    }
                }
                if (touchesBorder || cCount < 10) continue;

                int minI = minIdx % N, minJ = minIdx / N;
                double minX = x0 + minI * STEP, minZ = z0 + minJ * STEP;
                // 严格按最低洼点所属格元唯一赋权，杜绝 320m 格网重复/截断
                if (minX < cellX0 || minX >= cellX1 || minZ < cellZ0 || minZ >= cellZ1) continue;

                double hSpill = spill[minIdx];
                if (hSpill - hMin < 1.30) continue;
                // 前流水构造闭盆判据：Stage-1 MacroTerrain 自身须具构造闭合深度（淘汰纯干河道下切假凹槽）
                int ciMin = (int) Math.round((minX - cx0) / C_STEP);
                int cjMin = (int) Math.round((minZ - cz0) / C_STEP);
                double terrainDep = 0.0;
                for (int dj = -1; dj <= 1; dj++) {
                    int cj = cjMin + dj;
                    if (cj < 0 || cj >= CN) continue;
                    for (int di = -1; di <= 1; di++) {
                        int ci = ciMin + di;
                        if (ci < 0 || ci >= CN) continue;
                        int cidx = cj * CN + ci;
                        if (cH[cidx] >= 64.5) {
                            double d = cSpill[cidx] - cH[cidx];
                            if (d > terrainDep) terrainDep = d;
                        }
                    }
                }
                if (terrainDep < 0.85) continue;
                double pMin = MacroClimate.precipitation(minX, minZ);
                double tMin = MacroClimate.temperature(minX, minZ);
                if (pMin >= 0.28 || tMin < 2.0) continue;
                double phiMin = MacroClimate.fuBudykoAridity(minX, minZ, hMin + 1.0);
                if (phiMin < 2.8) continue;
                double pNbSum = 0.0, phiNbSum = 0.0;
                for (int k = 0; k < 4; k++) {
                    double nx = minX + (k == 0 ? 192.0 : (k == 1 ? -192.0 : 0.0));
                    double nz = minZ + (k == 2 ? 192.0 : (k == 3 ? -192.0 : 0.0));
                    pNbSum += MacroClimate.precipitation(nx, nz);
                    phiNbSum += MacroClimate.fuBudykoAridity(nx, nz, hSpill);
                }
                double pNbMean = 0.25 * pNbSum;
                double phiNbMean = 0.25 * phiNbSum;
                if (pNbMean >= 0.26 || phiNbMean < 2.6) continue;
                if (tMin < 16.0 && (pMin >= 0.20 || pNbMean >= 0.21)) continue;
                if (MacroHydro.openSeaFade(minX, minZ) > 0.06) continue;
                if (MacroTerrain.inActiveVolcanoCore(minX, minZ, 80.0) || MacroTerrain.calderaAt(minX, minZ) != null) continue;
                if (MacroHydro.nearestRiverEdgeWithin(minX, minZ, 18.0, true) < 15.0) continue;

                // 排斥现行湿湖/大泽/湿河/小溪/小湖/牛轭湖（干河道重合度在淹没多边形上按 washFrac<=0.15 精确判别）
                boolean conflict = false;
                int checkStep = Math.max(1, cCount / 32);
                for (int t = 0; t < cCount; t += checkStep) {
                    int idx = compNodes[t];
                    double px = x0 + (idx % N) * STEP, pz = z0 + (idx / N) * STEP;
                    if (MacroHydro.openSeaFade(px, pz) > 0.06
                            || MacroTerrain.inActiveVolcanoCore(px, pz, 80.0)
                            || !Double.isNaN(MacroHydro.lakeWaterLevel(px, pz))
                            || !Double.isNaN(GreatMarshes.rawWaterLevel(px, pz))
                            || !Double.isNaN(MacroHydro.nearDryLakeLevel(px, pz))
                            || MacroHydro.nearestRiverEdgeWithin(px, pz, 18.0, true) < 15.0
                            || Creeks.edgeDistance(px, pz, 12, false) < 9.0
                            || Ponds.at(px, pz) != null
                            || Oxbows.coastalFade(px, pz) < 0.99) {
                        conflict = true;
                        break;
                    }
                }
                if (conflict) continue;

                // 面积-高程质量平衡 A(z)·ΔE = Q_in 联合定容外盐壳高程与中心残余浅卤水镜面（排除过境干河槽避免抢占盆底 hMin 与卤水眼）
                double[] structH = new double[cCount];
                int structCount = 0;
                double structHMin = Double.POSITIVE_INFINITY;
                for (int t = 0; t < cCount; t++) {
                    int idx = compNodes[t];
                    double px = x0 + (idx % N) * STEP, pz = z0 + (idx / N) * STEP;
                    if (MacroHydro.nearestRiverEdgeWithin(px, pz, 12.0, false) < 7.5) continue;
                    double hv = h[idx];
                    structH[structCount++] = hv;
                    if (hv < structHMin) structHMin = hv;
                }
                if (structCount < 12 || hSpill - structHMin < 1.15) continue;
                Arrays.sort(structH, 0, structCount);
                hMin = structHMin;

                double[] wbC = WB_SCRATCH.get();
                MacroClimate.waterBalanceMmInto(minX, minZ, hMin + 1.0, wbC);
                double pBasin = wbC[0], petBasin = Math.max(120.0, wbC[1]);
                double upMax = hMin;
                for (int k = 0; k < 8; k++) {
                    double ak = k * (Math.PI * 0.25);
                    double uh = MacroTerrain.heightMacro(minX + 512.0 * Math.cos(ak), minZ + 512.0 * Math.sin(ak));
                    if (uh > upMax) upMax = uh;
                }
                MacroClimate.waterBalanceMmInto(minX, minZ, upMax, wbC);
                double qUp = wbC[2];
                double evapExcessMm = Math.max(250.0, MacroClimate.PAN_EVAP_K * petBasin - pBasin);
                double fEq = Math.min(1.0, Math.max(0.0, (4.5 * qUp) / evapExcessMm));
                double amp = MacroClimate.seasonalAmplitude(minX, minZ);
                double kSeason = 2.6 + 2.4 * sstep(6.0, 16.0, amp);
                double fCrust = Math.max(0.22, Math.min(0.68, fEq * kSeason + 0.16));
                int idxCrust = Math.min(structCount - 1, Math.max(1, (int) Math.floor(fCrust * (structCount - 1))));
                double rawCrustH = Math.max(hMin + 0.65, Math.min(hSpill - 0.45, structH[idxCrust]));
                int kCrust = Math.max(65, (int) Math.round(rawCrustH - 0.35));
                if (kCrust + 0.35 < hMin + 0.65 && kCrust + 1.35 <= hSpill - 0.35) kCrust++;
                while (kCrust > 65 && kCrust + 0.35 > hSpill - 0.35) kCrust--;
                double saltCrustY = kCrust + 0.35;

                int nCrust = 0;
                for (int t = 0; t < structCount; t++) {
                    if (structH[t] <= saltCrustY + 0.25) nCrust++;
                    else break;
                }

                boolean rechargeOk = (upMax - hMin >= 14.0 && qUp >= 8.0) || (hMin <= 80.0 && (pBasin / petBasin) >= 0.08);
                boolean hasBrine = false;
                double brineLevel = Double.NaN, brineBedY = saltCrustY, brineCutY = Double.NEGATIVE_INFINITY;
                int kBrineMin = Math.max(65, (int) Math.ceil(hMin + 0.05));
                if (rechargeOk && fEq > 0.015 && kCrust >= kBrineMin + 1 && nCrust >= 6) {
                    int idxBrineMax = Math.max(1, Math.min((int) Math.floor(fEq * structCount), (int) Math.floor(0.22 * nCrust)));
                    double rawBrineH = structH[Math.min(structCount - 1, idxBrineMax)];
                    int kBrine = Math.min(kCrust - 1, Math.max(kBrineMin, (int) Math.floor(rawBrineH)));
                    while (kBrine >= kBrineMin) {
                        int nBrine = 0, nCrust1 = 0;
                        double cTop = kBrine + 1.35 + 0.25;
                        for (int t = 0; t < structCount; t++) {
                            if (structH[t] <= kBrine + 0.05) nBrine++;
                            if (structH[t] <= cTop) nCrust1++;
                            else break;
                        }
                        if (nBrine >= 1 && nCrust1 >= 6
                                && nBrine <= Math.max(2, (int) Math.ceil(0.35 * nCrust1))
                                && kBrine + 1.35 <= hSpill - 0.35) {
                            kCrust = kBrine + 1;
                            saltCrustY = kCrust + 0.35;
                            hasBrine = true;
                            brineLevel = kBrine + 0.85;
                            brineBedY = kBrine - 0.35;
                            brineCutY = kBrine + 0.25;
                            break;
                        }
                        kBrine--;
                    }
                }

                // 构造紧致无漏水闭合掩膜（淹没等高线内向外 1 格膨胀确保底面严格 >= K+0.35 闭锁水体）
                boolean[] inComp = new boolean[N * N];
                for (int t = 0; t < cCount; t++) inComp[compNodes[t]] = true;
                int fMinI = N, fMaxI = -1, fMinJ = N, fMaxJ = -1;
                boolean touchesOuterHalo = false;
                boolean[] flooded = new boolean[N * N];
                int floodCells = 0;
                for (int t = 0; t < cCount; t++) {
                    int idx = compNodes[t];
                    if (h[idx] <= saltCrustY + 0.25 && spill[idx] >= saltCrustY + 0.30) {
                        flooded[idx] = true;
                        floodCells++;
                        int ci = idx % N, cj = idx / N;
                        if (ci <= 1 || ci >= N - 2 || cj <= 1 || cj >= N - 2) touchesOuterHalo = true;
                        if (ci < fMinI) fMinI = ci; if (ci > fMaxI) fMaxI = ci;
                        if (cj < fMinJ) fMinJ = cj; if (cj > fMaxJ) fMaxJ = cj;
                    }
                }
                if (touchesOuterHalo || fMaxI < fMinI || floodCells < 12) continue;

                // 2D 盆地紧致度、最小宽度与干河槽占比硬门禁（剔除干河道下切假盐滩与条带凹槽，保留开阔构造闭盆）
                int boundaryEdges = 0;
                int washCells = 0;
                for (int t = 0; t < cCount; t++) {
                    int idx = compNodes[t];
                    if (!flooded[idx]) continue;
                    int ci = idx % N, cj = idx / N;
                    double px = x0 + ci * STEP, pz = z0 + cj * STEP;
                    if (MacroHydro.nearestRiverEdgeWithin(px, pz, 8.0, false) < 4.0) washCells++;
                    for (int d = 0; d < 4; d++) {
                        int ni = ci + dx4[d], nj = cj + dz4[d];
                        if (ni < 0 || ni >= N || nj < 0 || nj >= N || !flooded[nj * N + ni]) boundaryEdges++;
                    }
                }
                if (washCells > (int) Math.floor(0.15 * floodCells)) continue;
                double area = floodCells * (double) (STEP * STEP);
                double perim = boundaryEdges * (double) STEP;
                double compactness = (4.0 * Math.PI * area) / Math.max(1.0, perim * perim);
                double spanX = (fMaxI - fMinI + 1) * (double) STEP;
                double spanZ = (fMaxJ - fMinJ + 1) * (double) STEP;
                double diagSpan = Math.hypot(spanX, spanZ);
                double effWidth = area / Math.max(40.0, diagSpan);
                if (compactness < 0.25 || Math.min(spanX, spanZ) < 40.0 || effWidth < 28.0) continue;

                // 外扩 6 格（48m）构造紧致盐壳 mask + 40m 平滑欧氏距离沙丘淡化 reliefMask（彻底消除 8m 阶梯沙丘陡壁）
                final int relHalo = 6;
                int cMinI = fMinI - relHalo, cMaxI = fMaxI + relHalo;
                int cMinJ = fMinJ - relHalo, cMaxJ = fMaxJ + relHalo;
                int wG = cMaxI - cMinI + 1, hG = cMaxJ - cMinJ + 1;
                float[] mask = new float[wG * hG];
                float[] reliefMask = new float[wG * hG];
                for (int j = cMinJ; j <= cMaxJ; j++) {
                    for (int i = cMinI; i <= cMaxI; i++) {
                        int dst = (j - cMinJ) * wG + (i - cMinI);
                        boolean inGrid = i >= 0 && i < N && j >= 0 && j < N;
                        int idx = inGrid ? (j * N + i) : -1;
                        boolean isFld = inGrid && flooded[idx];
                        boolean hit = isFld;
                        if (!hit && inGrid) {
                            for (int dj = -1; dj <= 1 && !hit; dj++) {
                                int nj = j + dj;
                                if (nj < 0 || nj >= N) continue;
                                for (int di = -1; di <= 1; di++) {
                                    int ni = i + di;
                                    if (ni >= 0 && ni < N && flooded[nj * N + ni]) {
                                        hit = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (hit) {
                            mask[dst] = (inComp[idx] || h[idx] >= saltCrustY - 0.15) ? 1.0f : 0.0f;
                        }
                        if (isFld) {
                            reliefMask[dst] = 1.0f;
                        } else {
                            int bestD2 = Integer.MAX_VALUE;
                            int jLo = Math.max(0, j - relHalo), jHi = Math.min(N - 1, j + relHalo);
                            int iLo = Math.max(0, i - relHalo), iHi = Math.min(N - 1, i + relHalo);
                            for (int nj = jLo; nj <= jHi; nj++) {
                                int dj = nj - j, dj2 = dj * dj;
                                if (dj2 >= bestD2) continue;
                                int rowOff = nj * N;
                                for (int ni = iLo; ni <= iHi; ni++) {
                                    if (!flooded[rowOff + ni]) continue;
                                    int di = ni - i;
                                    int d2 = dj2 + di * di;
                                    if (d2 < bestD2) bestD2 = d2;
                                }
                            }
                            if (bestD2 < Integer.MAX_VALUE) {
                                double distM = Math.sqrt(bestD2) * STEP;
                                reliefMask[dst] = (float) (1.0 - sstep(4.0, 44.0, distM));
                            }
                        }
                    }
                }

                PlayaBasin pb = new PlayaBasin(
                    x0 + cMinI * STEP, z0 + cMinJ * STEP, wG, hG,
                    minX, minZ, x0 + fMaxI * STEP, z0 + fMaxJ * STEP,
                    saltCrustY, hasBrine, brineLevel, brineBedY, brineCutY, hMin, hSpill, mask, reliefMask
                );
                if (owned == null) owned = new ArrayList<>(2);
                owned.add(pb);
            }
        }
        return (owned == null || owned.isEmpty()) ? NO_BASINS : owned.toArray(new PlayaBasin[0]);
    }

    /** 宏观干盐滩 {kCrust, kBrine} 整数对齐与至少 1 格无下切水深绑定（无卤水时 kBrine=-1）。 */
    private static long macroPlayaLevels(double crustLv, double brineEqLv, double hMin) {
        int kCrust = (int) Math.floor(Math.max(65.0, crustLv));
        int kBrineMin = Math.max(65, (int) Math.ceil(hMin + 0.05));
        int kBrine = -1;
        if (Double.isFinite(brineEqLv) && kCrust >= kBrineMin + 1 && brineEqLv >= hMin + 0.30) {
            kBrine = Math.min(kCrust - 1, Math.max(kBrineMin, (int) Math.floor(brineEqLv)));
            kCrust = kBrine + 1;
        }
        return ((long) kCrust << 32) | (kBrine & 0xFFFFFFFFL);
    }

    /** 无 GC 原始堆 Priority-Flood（按高程升序、等高按格点索引破缺，保证 P6 严格确定性）。 */
    private static void runPriorityFlood(double[] h, int dim, double[] spillOut) {
        int total = dim * dim;
        boolean[] vis = new boolean[total];
        int[] heap = new int[total];
        int heapSize = 0;
        for (int j = 0; j < dim; j++) {
            for (int i = 0; i < dim; i++) {
                if (i == 0 || j == 0 || i == dim - 1 || j == dim - 1) {
                    int idx = j * dim + i;
                    spillOut[idx] = h[idx];
                    vis[idx] = true;
                    heap[heapSize++] = idx;
                }
            }
        }
        for (int k = (heapSize >>> 1) - 1; k >= 0; k--) {
            siftDown(heap, heapSize, k, spillOut);
        }
        int[] dx4 = {1, -1, 0, 0};
        int[] dz4 = {0, 0, 1, -1};
        while (heapSize > 0) {
            int cur = heap[0];
            heap[0] = heap[--heapSize];
            if (heapSize > 0) siftDown(heap, heapSize, 0, spillOut);
            double curSpill = spillOut[cur];
            int ci = cur % dim, cj = cur / dim;
            for (int d = 0; d < 4; d++) {
                int ni = ci + dx4[d], nj = cj + dz4[d];
                if (ni < 0 || ni >= dim || nj < 0 || nj >= dim) continue;
                int nidx = nj * dim + ni;
                if (vis[nidx]) continue;
                vis[nidx] = true;
                double ns = Math.max(curSpill, h[nidx]);
                spillOut[nidx] = ns;
                int pos = heapSize++;
                heap[pos] = nidx;
                while (pos > 0) {
                    int par = (pos - 1) >>> 1;
                    if (!lessNode(heap[pos], heap[par], spillOut)) break;
                    int tmp = heap[pos]; heap[pos] = heap[par]; heap[par] = tmp;
                    pos = par;
                }
            }
        }
    }

    private static void siftDown(int[] heap, int size, int pos, double[] spill) {
        int half = size >>> 1;
        while (pos < half) {
            int child = (pos << 1) + 1;
            if (child + 1 < size && lessNode(heap[child + 1], heap[child], spill)) child++;
            if (!lessNode(heap[child], heap[pos], spill)) break;
            int tmp = heap[pos]; heap[pos] = heap[child]; heap[child] = tmp;
            pos = child;
        }
    }

    private static boolean lessNode(int idxA, int idxB, double[] spill) {
        double ha = spill[idxA], hb = spill[idxB];
        return ha < hb || (ha == hb && idxA < idxB);
    }

    private static double sstep(double edge0, double edge1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }
}
