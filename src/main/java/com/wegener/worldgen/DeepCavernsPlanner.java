package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;

/**
 * 纯 Java 离线可测的 {@link DeepCaverns} 地下洞穴/喀斯特暗河/含水层体素动作规划器。
 *
 * <p>零 {@code net.minecraft.*} 类依赖，可在离线 Gradle 门禁及单测环境独立执行并确保逐字节确定性。</p>
 */
public final class DeepCavernsPlanner {
    private DeepCavernsPlanner() {}

    public static final byte ACT_KEEP = 0;
    public static final byte ACT_AIR = 1;
    public static final byte ACT_WATER = 2;
    public static final byte ACT_LAVA = 3;
    public static final byte ACT_SEAL = 4;
    public static final byte ACT_KARST_SEAL = 5;
    public static final byte ACT_BAKED_ROCK = 6;
    public static final byte ACT_MAGMA_RIND = 7;
    public static final byte ACT_LAVA_TUBE_WALL = 8;
    public static final byte ACT_KARST_WALL = 9;
    public static final byte ACT_FISSURE_WALL = 10;

    public static final int SURFACE_SHIELD = 12;
    private static final int MIN_Y = -59;
    private static final int Y_BASE = -60;
    private static final int MAX_CAVE_Y = 380;

    private static final int AQ_XZ = 96;
    private static final int AQ_Y = 36;
    private static final double AQ_KEEP = 0.26;
    private static final double AQ_INNER_Q2 = 0.54;

    private static final double KARST_CELL = 240.0;
    private static final double KARST_SEAM_HALF = 3.2;
    private static final double KARST_RIVER_WATER_HW = 6.0;
    private static final double KARST_RIVER_ARCH_HW = 10.0;
    private static final double KARST_RIVER_SEAL_HW = 13.0;

    private static final double SHAFT_CELL = 72.0;

    private static final double HOT_AIR_MAX = 0.25;
    private static final double HOT_LAVA_MIN = 0.75;

    private static final int CACHE_MAX = 48_000;
    private static final double[] NO_AQUIFER = new double[0];

    private static final int DRY_KARST_CELL = 320;

    private static final class State {
        final long seed, epoch;
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> karstCells = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> aquifers = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, ResurgenceSpec> resurgences = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Object> resLocks = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, ResurgenceSpec> dryKarstSpecs = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Object> dryKarstLocks = new java.util.concurrent.ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE;

    private static State stateFor(long seed) {
        long e = com.wegener.util.SeedEpoch.world();
        State s = STATE;
        if (s != null && s.seed == seed && s.epoch == e) return s;
        if (!MacroTerrain.isBoundTo(seed)) return new State(seed, e);
        synchronized (DeepCavernsPlanner.class) {
            e = com.wegener.util.SeedEpoch.world();
            s = STATE;
            if (s == null || s.seed != seed || s.epoch != e) {
                s = new State(seed, e);
                STATE = s;
            }
            return s;
        }
    }

    /** 释放地下洞穴/喀斯特格点与含水层静态缓存，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
    }

    /** 纯 Java 单区块体素动作网格，供区块写入与离线单测共同验证。 */
    public static final class ChunkPlan {
        public final int x0, z0, minY, maxY, ySpan;
        public final byte[] actions;
        public final int[] karstWaterY;

        ChunkPlan(int x0, int z0, int minY, int maxY) {
            this.x0 = x0;
            this.z0 = z0;
            this.minY = minY;
            this.maxY = maxY;
            this.ySpan = Math.max(0, maxY - minY + 1);
            int total = 256 * this.ySpan;
            this.actions = new byte[total];
            this.karstWaterY = new int[256];
            java.util.Arrays.fill(this.karstWaterY, Integer.MIN_VALUE);
        }

        public byte actionAt(int lx, int y, int lz) {
            if (y < minY || y > maxY) return ACT_KEEP;
            return actions[((lz << 4) | lx) * ySpan + (y - minY)];
        }
    }

    /** 离线计算单区块纯体素动作计划，含完整洞穴网络、喀斯特水洞/暗河、含水层密封壳与岩浆隔离墙。 */
    private static final class MacroGrid {
        final double[][] carb = new double[5][5];
        final double[][] sed = new double[5][5];
        final double[][] basement = new double[5][5];
        final double[][] tect = new double[5][5];
        final double[][] deep = new double[5][5];
        final double[][] caveMask = new double[5][5];
        final double[][] hot = new double[5][5];
        final double[][] pillar = new double[5][5];
        final double[][] karstHydro = new double[5][5];
        final double[][] phreaticWeight = new double[5][5];
        final double[][] fissGate = new double[5][5];
        final double[][] fissBot = new double[5][5];
        final double[][] fissTop = new double[5][5];
        final double[][] tubeY = new double[5][5];
        final double[][] tubeMask = new double[5][5];
        final double[][] portal = new double[5][5];
        final double[][] kRivAbsDist = new double[5][5];
        final double[][] fissAbsDist = new double[5][5];
        final double[][] tubeAbsDist = new double[5][5];
        final double[][] localMinSurf = new double[5][5];
        double maxCaveMask;
        double maxKarstHydro;
        double maxPortalVal;
    }

    private static final class NoiseLattices {
        final int nY;
        final double[] cheese;
        final double[] spagA;
        final double[] spagB;
        final double[] noodA;
        final double[] noodB;

        NoiseLattices(int nY, double[] cheese, double[] spagA, double[] spagB, double[] noodA, double[] noodB) {
            this.nY = nY;
            this.cheese = cheese;
            this.spagA = spagA;
            this.spagB = spagB;
            this.noodA = noodA;
            this.noodB = noodB;
        }
    }

    public static ChunkPlan evaluateChunkActions(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        int hardMinY = Math.max(MIN_Y, minBuildY + 4);
        int maxBaseCeil = Integer.MIN_VALUE;
        int maxSurf = Integer.MIN_VALUE;
        for (int i = 0; i < 256; i++) {
            int c = surfFloor[i] - SURFACE_SHIELD;
            if (c > maxBaseCeil) maxBaseCeil = c;
            if (surfFloor[i] > maxSurf) maxSurf = surfFloor[i];
        }
        int topY = Math.min(MAX_CAVE_Y, Math.max(maxBaseCeil, maxSurf));
        if (topY <= hardMinY + 2) return null;

        State st = stateFor(seed);
        java.util.List<MacroTerrain.MagmaSystem> magmaSystems = collectMagmaSystemsForChunk(x0 + 8.0, z0 + 8.0, 18.0);
        boolean hasMagma = magmaSystems != null;
        boolean hasActiveCone = false;
        if (hasMagma) {
            for (MacroTerrain.MagmaSystem ms : magmaSystems) {
                if (ms.kind() == 1) {
                    hasActiveCone = true;
                    break;
                }
            }
        }

        int ay0 = Math.floorDiv(hardMinY + 64, AQ_Y);
        int ay1 = Math.floorDiv(Math.min(MAX_CAVE_Y, maxSurf) + 64, AQ_Y);
        int ax0 = Math.floorDiv(x0, AQ_XZ);
        int ax1 = Math.floorDiv(x0 + 15, AQ_XZ);
        int az0 = Math.floorDiv(z0, AQ_XZ);
        int az1 = Math.floorDiv(z0 + 15, AQ_XZ);
        int nAy = Math.max(0, ay1 - ay0 + 1);
        int nAx = ax1 - ax0 + 1;
        int nAz = az1 - az0 + 1;
        double[][][][] aquifers = new double[nAx][nAy][nAz][];
        boolean[][] bucketHasAq = new boolean[nAx][nAz];
        double maxAqTopY = Integer.MIN_VALUE;
        for (int iax = 0; iax < nAx; iax++) {
            int ax = ax0 + iax;
            for (int iaz = 0; iaz < nAz; iaz++) {
                int az = az0 + iaz;
                for (int iay = 0; iay < nAy; iay++) {
                    double[] aq = evalAquifer(st, seed, ax, ay0 + iay, az, hardMinY);
                    aquifers[iax][iay][iaz] = aq;
                    if (aq != null) {
                        bucketHasAq[iax][iaz] = true;
                        maxAqTopY = Math.max(maxAqTopY, Math.max(aq[1] + aq[4], aq[6] + 2.0));
                    }
                }
            }
        }
        if (maxSurf <= 52 && !hasMagma && maxAqTopY < hardMinY) {
            return null;
        }

        MacroGrid mg = fillMacroGrids(seed, x0, z0, hardMinY);
        boolean needKarstVor = mg.maxKarstHydro >= 0.16;
        boolean needDryNoise = mg.maxCaveMask > 0.02;
        boolean needCheese = needDryNoise || needKarstVor;
        if (!needCheese && maxAqTopY < hardMinY && !hasMagma) {
            return null;
        }

        java.util.List<double[]> shafts = needDryNoise ? collectShafts(seed, x0, z0, hardMinY) : null;
        double[] sinkhole = needDryNoise ? findKarstSinkhole(seed, x0, z0) : null;
        boolean canExtendToSurface = mg.maxPortalVal > 0.08 || sinkhole != null;

        int noiseMaxY = Math.min(MAX_CAVE_Y, canExtendToSurface ? maxSurf : maxBaseCeil);
        int caveTopY = Math.min(MAX_CAVE_Y, Math.min(maxSurf, Math.max(noiseMaxY, (int) Math.ceil(maxAqTopY))));
        int planTopY = hasActiveCone ? Math.max(caveTopY, Math.min(460, maxSurf)) : caveTopY;
        int nY = Math.max(2, ((noiseMaxY - Y_BASE) >> 2) + 2);

        NoiseLattices nl = fillNoiseLattices(seed, x0, z0, surfFloor, hardMinY, noiseMaxY, nY,
            canExtendToSurface, needCheese, needDryNoise, needKarstVor, mg);

        double[][] kVor = needKarstVor ? collectKarstVoronoi(st, seed, x0, z0) : null;
        ChunkPlan plan = new ChunkPlan(x0, z0, hardMinY, planTopY);
        fillColumnActions(seed, x0, z0, surfFloor, hardMinY, caveTopY, ay0, ax0, az0, nAy,
            aquifers, bucketHasAq, shafts, sinkhole, needDryNoise, needKarstVor, kVor, mg, nl, plan);

        if (magmaSystems != null) {
            for (MacroTerrain.MagmaSystem magmaSys : magmaSystems) {
                applyMagmaSystem(seed, x0, z0, surfFloor, hardMinY, planTopY, plan, magmaSys);
            }
        }
        return plan;
    }

    private static java.util.List<MacroTerrain.MagmaSystem> collectMagmaSystemsForChunk(double cx, double cz, double halfDiag) {
        java.util.List<MacroTerrain.MagmaSystem> out = null;
        for (double[] vo : MacroTerrain.volcanoCandidates(cx, cz)) {
            if (MacroTerrain.isActiveVolcanoCone(vo)) {
                long vk = MacroTerrain.volcanoKey(vo);
                double rc = MacroTerrain.craterRadius(vk, 0) * vo[2];
                double rCh = MacroTerrain.activeVolcanoChamberRadius(vo);
                double reach = Math.max(rCh + 8.0, 26.0) + halfDiag;
                if (Math.hypot(cx - vo[0], cz - vo[1]) < reach) {
                    if (out == null) out = new java.util.ArrayList<>(2);
                    out.add(new MacroTerrain.MagmaSystem(1, vo[0], vo[1], vo[2], rc, rCh, vk, -1));
                }
            } else if (MacroTerrain.isActiveThermalCaldera(vo)) {
                double maxBasinR = MacroTerrain.CAL_RC * vo[2] * 1.35 * 0.78;
                double reach = maxBasinR + halfDiag;
                if (Math.hypot(cx - vo[0], cz - vo[1]) < reach) {
                    if (out == null) out = new java.util.ArrayList<>(2);
                    out.add(new MacroTerrain.MagmaSystem(2, vo[0], vo[1], vo[2],
                        MacroTerrain.CAL_RC * vo[2], 0.0, MacroTerrain.volcanoKey(vo), MacroTerrain.calderaType(vo)));
                }
            }
        }
        return out;
    }

    private static MacroGrid fillMacroGrids(long seed, int x0, int z0, int hardMinY) {
        MacroGrid mg = new MacroGrid();
        double[][] surfHGrid = new double[7][7];
        double[][] fissValGrid = new double[7][7];
        double[][] tubeValGrid = new double[7][7];
        double[][] kRivVal = new double[7][7];
        double[][] kRivDistGrid = new double[5][5];

        double[][] fGateGrid = new double[7][7];
        double[][] tMaskGrid = new double[7][7];
        boolean anyFGate = false;
        boolean anyTMask = false;
        double[] fissWarpX = new double[49];
        double[] fissWarpZ = new double[49];
        double[] tubeWarpX = new double[49];
        double[] tubeWarpZ = new double[49];
        double[] cratonDriveGrid = new double[49];

        for (int hx = 0; hx < 7; hx++) {
            int ix = hx - 1;
            int wx = x0 + (ix << 2);
            for (int hz = 0; hz < 7; hz++) {
                int iz = hz - 1;
                int wz = z0 + (iz << 2);
                boolean inner = ix >= 0 && ix < 5 && iz >= 0 && iz < 5;

                double[] g = Geology.at(wx, wz);
                double surfH = MacroErosion.finalHeight(wx, wz);
                surfHGrid[hx][hz] = surfH;
                boolean activeVolc = MacroTerrain.inActiveVolcanoCore(wx, wz);
                double carb = sstep(0.28, 0.60, g[Geology.CARBONATE]);
                double uplift = sstep(42.0, 95.0, g[Geology.U]);
                double[] rg = Relief.geology(wx, wz);
                double tectDrive = Math.max(uplift, Math.max(sstep(1.4, 5.0, rg[7]), sstep(0.22, 0.58, g[Geology.SUTURE])));
                double cratonFissDrive = sstep(0.45, 0.80, g[Geology.BASEMENT]) * (1.0 - sstep(0.25, 0.55, g[Geology.CARBONATE]));
                double fissDrive = Math.max(tectDrive, 0.72 * cratonFissDrive);

                double rWarpX = wx + 26.0 * grad2(seed ^ 0x41F1L, wx / 110.0, wz / 110.0);
                double rWarpZ = wz + 26.0 * grad2(seed ^ 0x41F2L, wx / 110.0, wz / 110.0);
                kRivVal[hx][hz] = grad2(seed ^ 0x41F3L, rWarpX / 170.0, rWarpZ / 170.0);

                double fGate = sstep(0.30, 0.66, fissDrive) * sstep(0.15, 0.48, grad2(seed ^ 0xF1558L, wx / 210.0, wz / 210.0) + 0.12);
                fGateGrid[hx][hz] = fGate;
                if (fGate > 0.01) anyFGate = true;
                int gFlat = hx * 7 + hz;
                fissWarpX[gFlat] = wx + 20.0 * grad2(seed ^ 0xF1551L, wx / 85.0, wz / 85.0);
                fissWarpZ[gFlat] = wz + 20.0 * grad2(seed ^ 0xF1552L, wx / 85.0, wz / 85.0);
                cratonDriveGrid[gFlat] = cratonFissDrive;

                double tMask = (!activeVolc && g[Geology.VOLC] >= 0.30 && surfH >= 70.0)
                    ? sstep(0.30, 0.45, g[Geology.VOLC]) * sstep(0.0, 0.25, grad2(seed ^ 0x70B3L, wx / 180.0, wz / 180.0) + 0.15)
                    : 0.0;
                tMaskGrid[hx][hz] = tMask;
                if (tMask > 0.01) anyTMask = true;
                tubeWarpX[gFlat] = wx + 18.0 * grad2(seed ^ 0x70B1L, wx / 90.0, wz / 90.0);
                tubeWarpZ[gFlat] = wz + 18.0 * grad2(seed ^ 0x70B2L, wx / 90.0, wz / 90.0);

                if (!inner) continue;

                mg.carb[ix][iz] = carb;
                mg.sed[ix][iz] = sstep(0.20, 0.65, g[Geology.SED]);
                mg.basement[ix][iz] = sstep(0.35, 0.78, g[Geology.BASEMENT]);
                mg.tect[ix][iz] = tectDrive;
                double cMask = activeVolc ? 0.0 : sstep(55.0, 66.0, surfH);
                mg.caveMask[ix][iz] = cMask;
                if (cMask > mg.maxCaveMask) mg.maxCaveMask = cMask;

                boolean isHot = activeVolc || g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0
                    || Geology.provinceScore("hydrothermal_active", wx, wz) >= 0.35;
                mg.hot[ix][iz] = isHot ? 1.0 : 0.0;
                mg.deep[ix][iz] = MacroClimate.caveSpecForHeight(wx, wz, surfH)[2] >= -1 ? 1.0 : 0.0;
                mg.pillar[ix][iz] = fbm2(seed ^ 0x511A4L, wx, wz, 19.0);

                double precip = MacroClimate.precipitation(wx, wz);
                double kHydro = (!activeVolc && !isHot)
                    ? sstep(0.28, 0.44, g[Geology.CARBONATE]) * sstep(0.28, 0.42, precip) * sstep(72.0, 78.0, surfH)
                    : 0.0;
                mg.karstHydro[ix][iz] = kHydro;
                if (kHydro > mg.maxKarstHydro) mg.maxKarstHydro = kHydro;
                double phPatch = grad2(seed ^ 0x4A2E7L, wx / 160.0, wz / 160.0) + 0.14;
                mg.phreaticWeight[ix][iz] = kHydro > 0.0 ? kHydro * sstep(0.0, 0.36, phPatch) : 0.0;

                kRivDistGrid[ix][iz] = sstep(-0.08, 0.22, grad2(seed ^ 0x41F4L, wx / 260.0, wz / 260.0) + 0.16);

                mg.fissGate[ix][iz] = fGate;
                double fc = 12.0 + 28.0 * grad2(seed ^ 0xF1553L, wx / 160.0, wz / 160.0);
                double cratonDeepExt = 18.0 * cratonDriveGrid[gFlat];
                mg.fissBot[ix][iz] = Math.max(hardMinY + 8.0, fc - 24.0 - cratonDeepExt);
                mg.fissTop[ix][iz] = Math.min(surfH - SURFACE_SHIELD - 2.0, fc + 28.0);

                mg.tubeMask[ix][iz] = tMask;
                double subDepth = 16.0 + 26.0 * (0.5 + 0.5 * grad2(seed ^ 0x70B5L, wx / 145.0, wz / 145.0));
                double minTubeY = Math.max(hardMinY + 18.0, 20.0);
                double maxTubeY = Math.min(MAX_CAVE_Y - 12.0, surfH - SURFACE_SHIELD - 5.0);
                mg.tubeY[ix][iz] = Math.max(minTubeY, Math.min(maxTubeY, surfH - subDepth));

                if (!activeVolc && surfH >= 70.0) {
                    int pgx = Math.floorDiv(wx, 44);
                    int pgz = Math.floorDiv(wz, 44);
                    if (hash01(seed, pgx, 0, pgz, 0x90771) < 0.85) {
                        double pcx = pgx * 44.0 + 12.0 + 20.0 * hash01(seed, pgx, 0, pgz, 0x90772);
                        double pcz = pgz * 44.0 + 12.0 + 20.0 * hash01(seed, pgx, 0, pgz, 0x90773);
                        double pr = 7.5 + 2.7 * hash01(seed, pgx, 0, pgz, 0x90774);
                        double pd = Math.hypot(wx - pcx, wz - pcz);
                        if (pd < pr * 1.12) {
                            double rEff = pr * (1.0 + 0.12 * grad2(seed ^ 0x9077B5L, wx / 10.0, wz / 10.0));
                            if (pd < rEff) {
                                double hxP = MacroErosion.finalHeight(wx + 8.0, wz);
                                double hxM = MacroErosion.finalHeight(wx - 8.0, wz);
                                double hzP = MacroErosion.finalHeight(wx, wz + 8.0);
                                double hzM = MacroErosion.finalHeight(wx, wz - 8.0);
                                double cliffDrop = Math.max(Math.abs(hxP - hxM), Math.abs(hzP - hzM)) * 0.5;
                                double minCliffN = Math.min(Math.min(hxP, hxM), Math.min(hzP, hzM));
                                if (cliffDrop >= 0.9 && minCliffN >= 67.0
                                        && WaterFill.top(wx, wz) == WaterFill.NONE
                                        && Double.isNaN(MacroHydro.lakeWaterLevel(wx, wz))
                                        && Double.isNaN(MacroHydro.nearDryLakeLevel(wx, wz))
                                        && MacroHydro.riverEdgeDistance(wx, wz) > 22.0
                                        && Drainage.creekSignedEdgeDistance(wx, wz) >= 16.0
                                        && MacroErosion.saltPlayaInfo(wx, wz) == null
                                        && MacroErosion.glacialCirqueInfo(wx, wz) == null) {
                                    double meanN = 0.25 * (hxP + hxM + hzP + hzM);
                                    double ridgeGuard = 1.0 - sstep(1.5, 4.0, surfH - meanN);
                                    double radial = 1.0 - (pd / rEff);
                                    double steepT = sstep(3.5, 7.5, cliffDrop);
                                    double spotW = sstep(0.0, 0.68 + 0.14 * steepT, radial);
                                    double slopeW = sstep(0.4, 1.8, cliffDrop) * spotW * ridgeGuard;
                                    double affinity = 0.84 + 0.16 * carb;
                                    double pv = Math.min(1.0, slopeW * affinity);
                                    mg.portal[ix][iz] = pv;
                                    if (pv > mg.maxPortalVal) mg.maxPortalVal = pv;
                                }
                            }
                        }
                    }
                }
            }
        }

        if (anyFGate || anyTMask) {
            for (int hx = 0; hx < 7; hx++) {
                for (int hz = 0; hz < 7; hz++) {
                    int gFlat = hx * 7 + hz;
                    if (anyFGate) {
                        fissValGrid[hx][hz] = fbm2(seed ^ 0xF1557L, fissWarpX[gFlat], fissWarpZ[gFlat], 88.0);
                    }
                    if (anyTMask) {
                        tubeValGrid[hx][hz] = grad2(seed ^ 0x70B4L, tubeWarpX[gFlat] / 135.0, tubeWarpZ[gFlat] / 135.0);
                    }
                }
            }
        }
        for (int ix = 0; ix < 5; ix++) {
            int hx = ix + 1;
            for (int iz = 0; iz < 5; iz++) {
                int hz = iz + 1;
                mg.kRivAbsDist[ix][iz] = signedFieldDist(kRivVal, hx, hz, 4.0, 0.0045) + (1.0 - kRivDistGrid[ix][iz]) * 40.0;
                mg.fissAbsDist[ix][iz] = anyFGate ? signedFieldDist(fissValGrid, hx, hz, 4.0, 0.008) : 999.0;
                mg.tubeAbsDist[ix][iz] = anyTMask ? signedFieldDist(tubeValGrid, hx, hz, 4.0, 0.0055) : 999.0;
                double mn = surfHGrid[hx][hz];
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        double v = surfHGrid[hx + dx][hz + dz];
                        if (v < mn) mn = v;
                    }
                }
                mg.localMinSurf[ix][iz] = mn;
            }
        }
        return mg;
    }

    private static NoiseLattices fillNoiseLattices(long seed, int x0, int z0, int[] surfFloor,
                                                   int hardMinY, int noiseMaxY, int nY,
                                                   boolean canExtendToSurface, boolean needCheese,
                                                   boolean needDryNoise, boolean needKarstVor, MacroGrid mg) {
        if (!needCheese) {
            return new NoiseLattices(nY, null, null, null, null, null);
        }
        int flatSize = 25 * nY;
        double[] cheese = new double[flatSize];
        double[] spagA = needDryNoise ? new double[flatSize] : null;
        double[] spagB = needDryNoise ? new double[flatSize] : null;
        double[] noodA = needDryNoise ? new double[flatSize] : null;
        double[] noodB = needDryNoise ? new double[flatSize] : null;

        for (int ix = 0; ix < 5; ix++) {
            double wx = x0 + (ix << 2);
            int lxMin = Math.max(0, (ix - 1) << 2);
            int lxMax = Math.min(15, (ix << 2) + 3);
            int qxMin = Math.max(0, ix - 1);
            int qxMax = Math.min(3, ix);
            for (int iz = 0; iz < 5; iz++) {
                double wz = z0 + (iz << 2);
                int lzMin = Math.max(0, (iz - 1) << 2);
                int lzMax = Math.min(15, (iz << 2) + 3);
                int qzMin = Math.max(0, iz - 1);
                int qzMax = Math.min(3, iz);

                boolean vNeedCh = false;
                boolean vNeedDry = false;
                for (int cx = qxMin; cx <= qxMax + 1; cx++) {
                    for (int cz = qzMin; cz <= qzMax + 1; cz++) {
                        if (mg.caveMask[cx][cz] > 0.02) {
                            vNeedCh = true;
                            if (needDryNoise) vNeedDry = true;
                        } else if (needKarstVor && mg.karstHydro[cx][cz] >= 0.16) {
                            vNeedCh = true;
                        }
                    }
                }
                if (!vNeedCh) continue;

                int vMaxY = Integer.MIN_VALUE;
                for (int lz = lzMin; lz <= lzMax; lz++) {
                    int row = lz << 4;
                    for (int lx = lxMin; lx <= lxMax; lx++) {
                        int cap = canExtendToSurface ? surfFloor[row | lx] : (surfFloor[row | lx] - SURFACE_SHIELD);
                        if (cap > vMaxY) vMaxY = cap;
                    }
                }
                vMaxY = Math.min(noiseMaxY, vMaxY);
                if (vMaxY < hardMinY) continue;
                int vEndIy = Math.min(nY, ((vMaxY - Y_BASE) >> 2) + 2);

                int colBase = (ix * 5 + iz) * nY;
                double carb = mg.carb[ix][iz];
                double deep = mg.deep[ix][iz];
                double sed = mg.sed[ix][iz];
                double mask = mg.caveMask[ix][iz];
                for (int iy = 0; iy < vEndIy; iy++) {
                    double wy = Y_BASE + (iy << 2);
                    int fIdx = colBase + iy;
                    if (mask > 0.0) {
                        double c0 = fbm3(seed ^ 0xC4E35EL, wx, wy, wz, 108.0, 40.0, 48.0, 22.0, 0.45);
                        double deepLift = deep > 0.0
                            ? 0.15 * Math.exp(-Math.pow((wy + 34.0) / 20.0, 2.0)) : 0.0;
                        double sedBonus = 0.03 * sed * (wy < 28.0 ? 1.0 : 0.0);
                        double botAtten = sstep(hardMinY - 1.0, hardMinY + 9.0, wy);
                        cheese[fIdx] = (c0 * 1.25 + 0.004 * carb + sedBonus + deepLift) * botAtten * mask;
                    }
                    if (vNeedDry) {
                        spagA[fIdx] = fbm3(seed ^ 0x5A6A1L, wx, wy, wz, 76.0, 34.0, 34.0, 18.0, 0.35);
                        spagB[fIdx] = fbm3(seed ^ 0x5A6B2L, wx, wy, wz, 76.0, 34.0, 34.0, 18.0, 0.35);
                        noodA[fIdx] = grad3(seed ^ 0x400D1L, wx / 42.0, wy / 22.0, wz / 42.0);
                        noodB[fIdx] = grad3(seed ^ 0x400D2L, wx / 42.0, wy / 22.0, wz / 42.0);
                    }
                }
            }
        }
        return new NoiseLattices(nY, cheese, spagA, spagB, noodA, noodB);
    }

    private static void fillColumnActions(long seed, int x0, int z0, int[] surfFloor, int hardMinY, int caveTopY,
                                          int ay0, int ax0, int az0, int nAy,
                                          double[][][][] aquifers, boolean[][] bucketHasAq,
                                          java.util.List<double[]> shafts, double[] sinkhole,
                                          boolean needDryNoise, boolean needKarstVor,
                                          double[][] kVor, MacroGrid mg, NoiseLattices nl, ChunkPlan plan) {
        double[] vorDists = kVor != null ? new double[kVor.length] : null;
        double[] vorRes = new double[4];
        int nY = nl.nY;
        double[] cheese = nl.cheese;
        double[] spagA = nl.spagA;
        double[] spagB = nl.spagB;
        double[] noodA = nl.noodA;
        double[] noodB = nl.noodB;

        for (int lz = 0; lz < 16; lz++) {
            int iz = lz >> 2;
            double tz = (lz & 3) * 0.25;
            int wz = z0 + lz;
            int az = Math.floorDiv(wz, AQ_XZ) - az0;
            for (int lx = 0; lx < 16; lx++) {
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseCeil = sTop - SURFACE_SHIELD;
                int ix = lx >> 2;
                double tx = (lx & 3) * 0.25;
                int wx = x0 + lx;
                int ax = Math.floorDiv(wx, AQ_XZ) - ax0;
                boolean colHasAq = bucketHasAq[ax][az];
                double caveMask = bilerp(mg.caveMask, ix, iz, tx, tz);
                double kHydro = bilerp(mg.karstHydro, ix, iz, tx, tz);
                if (!colHasAq && caveMask <= 0.02 && (!needKarstVor || kHydro < 0.16)) continue;

                double carb = bilerp(mg.carb, ix, iz, tx, tz);
                double sed = bilerp(mg.sed, ix, iz, tx, tz);
                double basement = bilerp(mg.basement, ix, iz, tx, tz);
                double tect = bilerp(mg.tect, ix, iz, tx, tz);
                double deep = bilerp(mg.deep, ix, iz, tx, tz);
                double hot = bilerp(mg.hot, ix, iz, tx, tz);
                double pBase = bilerp(mg.pillar, ix, iz, tx, tz);
                double phWeight = bilerp(mg.phreaticWeight, ix, iz, tx, tz);
                double dRiv = bilerp(mg.kRivAbsDist, ix, iz, tx, tz);
                double fGate = bilerp(mg.fissGate, ix, iz, tx, tz);
                double fDist = bilerp(mg.fissAbsDist, ix, iz, tx, tz);
                double fBot = bilerp(mg.fissBot, ix, iz, tx, tz);
                double fTop = bilerp(mg.fissTop, ix, iz, tx, tz);
                double tMask = bilerp(mg.tubeMask, ix, iz, tx, tz);
                double tDist = bilerp(mg.tubeAbsDist, ix, iz, tx, tz);
                double tY = bilerp(mg.tubeY, ix, iz, tx, tz);
                double portalVal = bilerp(mg.portal, ix, iz, tx, tz);
                double localMinSurf = bilerp(mg.localMinSurf, ix, iz, tx, tz);

                int colDryCeil = localMinSurf < 67.0
                    ? Math.min(baseCeil, (int) Math.floor(localMinSurf) - 10)
                    : baseCeil;
                int colPortalCeil = baseCeil;
                if (portalVal > 0.08
                        && WaterFill.top(wx, wz) == WaterFill.NONE
                        && WaterFill.lavaTop(wx, wz) == WaterFill.NONE
                        && Double.isNaN(MacroHydro.waterLevel(wx, wz))
                        && Double.isNaN(MacroHydro.lakeWaterLevel(wx, wz))) {
                    double roofClear = Math.min(1.0, Math.max(0.0, (portalVal - 0.14) / 0.48));
                    int lifted = sTop - Math.max(0, (int) Math.round(SURFACE_SHIELD * (1.0 - roofClear)));
                    int portalTopCap = (localMinSurf >= 67.0 && sTop >= 68 && portalVal > 0.36) ? sTop : (sTop - 2);
                    colPortalCeil = Math.max(colDryCeil, Math.min(portalTopCap, lifted));
                }

                int kWaterY = 16, kMinSeamY = 16, kMaxSeamY = 16;
                boolean atKarstSeam = false;
                if (needKarstVor) {
                    evalKarstVoronoi(kVor, wx, wz, vorRes, vorDists);
                    kWaterY = (int) Math.round(vorRes[0]);
                    kMinSeamY = (int) Math.round(vorRes[1]);
                    kMaxSeamY = (int) Math.round(vorRes[2]);
                    atKarstSeam = vorRes[3] > 0.5;
                    plan.karstWaterY[colIdx] = kWaterY;
                }

                boolean karstHydroOk = needKarstVor && kHydro >= 0.35 && kWaterY >= hardMinY + 14 && localMinSurf >= kWaterY + 20.0 && baseCeil >= kWaterY + 10;
                boolean atKarstFadeEdge = needKarstVor && kHydro >= 0.16 && kHydro < 0.35;
                boolean phreaticOn = karstHydroOk && phWeight >= 0.40 && !atKarstSeam;
                boolean phreaticRimZone = needKarstVor && kHydro >= 0.16 && (phWeight > 0.02 || atKarstSeam);
                boolean riverNear = needKarstVor && kHydro >= 0.16 && dRiv <= KARST_RIVER_SEAL_HW;

                boolean inSinkholeCol = sinkhole != null && sTop >= 74 && localMinSurf >= 68.0
                    && !phreaticRimZone && !riverNear && !atKarstSeam && hot < HOT_AIR_MAX
                    && WaterFill.top(wx, wz) == WaterFill.NONE
                    && WaterFill.lavaTop(wx, wz) == WaterFill.NONE
                    && Double.isNaN(MacroHydro.waterLevel(wx, wz))
                    && Double.isNaN(MacroHydro.lakeWaterLevel(wx, wz));
                int sinkBotY = Integer.MAX_VALUE;
                if (inSinkholeCol) {
                    double dxS = wx - sinkhole[0], dzS = wz - sinkhole[1];
                    double rEff = sinkhole[2] * (0.88 + 0.18 * grad2(seed ^ 0x51A40L, wx / 6.0, wz / 6.0));
                    double dS = Math.hypot(dxS, dzS);
                    if (dS < rEff) {
                        int sinkTop = localMinSurf >= 68.0 ? sTop : sTop - 1;
                        colPortalCeil = Math.max(colPortalCeil, sinkTop);
                        int maxDrop = Math.max(16, (int) Math.round(24.0 * (1.0 - 0.35 * (dS / rEff))));
                        sinkBotY = Math.max(hardMinY + 8, Math.max(kWaterY + 8, sTop - maxDrop));
                    }
                }

                double carbThr = 0.66 - 0.01 * carb;
                double sedThr = 0.64 - 0.05 * sed;
                double shieldCalm = basement * (1.0 - Math.max(carb, tect));
                double lithScale = 1.0 - 0.68 * shieldCalm;
                double spagLimit = caveMask * 0.0102 * (1.0 + 0.14 * carb) * lithScale;
                double noodLimit = caveMask * 0.0046 * (1.0 + 0.10 * carb) * lithScale;
                boolean doDryCol = needDryNoise && caveMask > 0.02;
                int sinkCarveTop = localMinSurf >= 68.0 ? sTop : sTop - 1;
                double tubeHorizQ = (tMask > 0.25) ? (tDist / 4.8) * (tDist / 4.8) : 99.0;
                double cheeseBound = Math.min(
                    (carb > 0.30) ? (carbThr - 0.08) : ((carb > 0.15 || deep > 0.3) ? carbThr : 99.0),
                    (sed > 0.36) ? sedThr : 99.0);

                int colLoopTop = colHasAq ? caveTopY : Math.min(caveTopY, colPortalCeil);
                if (colLoopTop < hardMinY) continue;
                int baseOff = colIdx * plan.ySpan;
                int col00 = (ix * 5 + iz) * nY;
                int col10 = ((ix + 1) * 5 + iz) * nY;
                int col01 = (ix * 5 + (iz + 1)) * nY;
                int col11 = ((ix + 1) * 5 + (iz + 1)) * nY;

                int iyStart = (hardMinY - Y_BASE) >> 2;
                int iyEnd = (colLoopTop - Y_BASE) >> 2;
                for (int iy = iyStart; iy <= iyEnd; iy++) {
                    int yCell0 = Math.max(hardMinY, Y_BASE + (iy << 2));
                    int yCell1 = Math.min(colLoopTop, Y_BASE + (iy << 2) + 3);
                    boolean cellActiveY = yCell0 <= colPortalCeil;
                    boolean needAqCell = colHasAq && anyAquiferInBand(aquifers[ax], az, nAy, ay0, yCell0, yCell1);
                    if (!needAqCell && !cellActiveY) continue;

                    boolean mayKarstRiver = riverNear && yCell1 >= kWaterY - 7 && yCell0 <= Math.max(kWaterY, Math.max(kMaxSeamY, kWaterY + 15)) + 1;
                    boolean mayKarstSeam = atKarstSeam && kHydro >= 0.16 && yCell1 >= kMinSeamY - 18 && yCell0 <= kMaxSeamY + 1;
                    boolean mayPhreatic = phreaticRimZone && yCell1 >= kWaterY - 18 && yCell0 <= kWaterY + 1;
                    boolean maySinkhole = yCell1 >= sinkBotY && yCell0 <= sinkCarveTop && hot < HOT_AIR_MAX;
                    boolean mayPortal = yCell1 > colDryCeil;
                    boolean mayDeepMagma = yCell0 <= -53 && hot >= HOT_AIR_MAX;

                    boolean cellCanFastSkip = !needAqCell && !mayKarstRiver && !mayKarstSeam
                        && !mayPhreatic && !maySinkhole && !mayPortal && !mayDeepMagma;
                    if (cellCanFastSkip && !doDryCol) continue;

                    double chC00 = 0, chC10 = 0, chC01 = 0, chC11 = 0;
                    boolean hasChCorners = false;
                    if (cellActiveY && cheese != null && (mayPhreatic || doDryCol)) {
                        chC00 = cheese[col00 + iy] + (cheese[col10 + iy] - cheese[col00 + iy]) * tx;
                        chC10 = cheese[col00 + iy + 1] + (cheese[col10 + iy + 1] - cheese[col00 + iy + 1]) * tx;
                        chC01 = cheese[col01 + iy] + (cheese[col11 + iy] - cheese[col01 + iy]) * tx;
                        chC11 = cheese[col01 + iy + 1] + (cheese[col11 + iy + 1] - cheese[col01 + iy + 1]) * tx;
                        hasChCorners = true;
                    }

                    double sa00 = 0, sa10 = 0, sa01 = 0, sa11 = 0;
                    double sb00 = 0, sb10 = 0, sb01 = 0, sb11 = 0;
                    double na00 = 0, na10 = 0, na01 = 0, na11 = 0;
                    double nb00 = 0, nb10 = 0, nb01 = 0, nb11 = 0;
                    if (cellActiveY && doDryCol) {
                        sa00 = spagA[col00 + iy] + (spagA[col10 + iy] - spagA[col00 + iy]) * tx;
                        sa10 = spagA[col00 + iy + 1] + (spagA[col10 + iy + 1] - spagA[col00 + iy + 1]) * tx;
                        sa01 = spagA[col01 + iy] + (spagA[col11 + iy] - spagA[col01 + iy]) * tx;
                        sa11 = spagA[col01 + iy + 1] + (spagA[col11 + iy + 1] - spagA[col01 + iy + 1]) * tx;

                        sb00 = spagB[col00 + iy] + (spagB[col10 + iy] - spagB[col00 + iy]) * tx;
                        sb10 = spagB[col00 + iy + 1] + (spagB[col10 + iy + 1] - spagB[col00 + iy + 1]) * tx;
                        sb01 = spagB[col01 + iy] + (spagB[col11 + iy] - spagB[col01 + iy]) * tx;
                        sb11 = spagB[col01 + iy + 1] + (spagB[col11 + iy + 1] - spagB[col01 + iy + 1]) * tx;

                        na00 = noodA[col00 + iy] + (noodA[col10 + iy] - noodA[col00 + iy]) * tx;
                        na10 = noodA[col00 + iy + 1] + (noodA[col10 + iy + 1] - noodA[col00 + iy + 1]) * tx;
                        na01 = noodA[col01 + iy] + (noodA[col11 + iy] - noodA[col01 + iy]) * tx;
                        na11 = noodA[col01 + iy + 1] + (noodA[col11 + iy + 1] - noodA[col01 + iy + 1]) * tx;

                        nb00 = noodB[col00 + iy] + (noodB[col10 + iy] - noodB[col00 + iy]) * tx;
                        nb10 = noodB[col00 + iy + 1] + (noodB[col10 + iy + 1] - noodB[col00 + iy + 1]) * tx;
                        nb01 = noodB[col01 + iy] + (noodB[col11 + iy] - noodB[col01 + iy]) * tx;
                        nb11 = noodB[col01 + iy + 1] + (noodB[col11 + iy + 1] - noodB[col01 + iy + 1]) * tx;

                        if (cellCanFastSkip) {
                            double saMin = minAbsInCellZ(sa00, sa10, sa01, sa11, tz);
                            double sbMin = minAbsInCellZ(sb00, sb10, sb01, sb11, tz);
                            boolean noSpag = (saMin * saMin + sbMin * sbMin) >= spagLimit + 1e-9;

                            double naMin = minAbsInCellZ(na00, na10, na01, na11, tz);
                            double nbMin = minAbsInCellZ(nb00, nb10, nb01, nb11, tz);
                            boolean noNood = (naMin * naMin + nbMin * nbMin) >= noodLimit + 1e-9;

                            double chMax = maxInCellZ(chC00, chC10, chC01, chC11, tz);
                            boolean noCheese = chMax <= cheeseBound - 1e-9;

                            double maxFissHalfW = (yCell0 < -12 && shieldCalm > 0.35 ? 4.4 : 1.8) * fGate;
                            boolean noFissure = !(fGate > 0.01 && yCell1 >= fBot && yCell0 <= fTop
                                && fDist < maxFissHalfW + 1.45);
                            double dyTubeMin = (tY >= yCell0 && tY <= yCell1) ? 0.0
                                : Math.min(Math.abs(yCell0 - tY), Math.abs(yCell1 - tY));
                            boolean noTube = !(tMask > 0.25 && yCell0 < colDryCeil - 5
                                && (tubeHorizQ + (dyTubeMin / 3.8) * (dyTubeMin / 3.8)) < 1.48 + 1e-9);
                            boolean noShaft = shafts == null || !hasShaftInBand(shafts, yCell0, yCell1);

                            if (noSpag && noNood && noCheese && noFissure && noTube && noShaft) {
                                continue;
                            }
                        }
                    }

                    for (int y = yCell0; y <= yCell1; y++) {
                        int relY = y - Y_BASE;
                        double ty = (relY & 3) * 0.25;

                        if (needAqCell) {
                            int ay = Math.floorDiv(y + 64, AQ_Y) - ay0;
                            double[] aq = (ay >= 0 && ay < nAy) ? aquifers[ax][ay][az] : null;
                            if (aq != null) {
                                double dx = (wx - aq[0]) / aq[3];
                                double dy = (y - aq[1]) / aq[4];
                                double dz = (wz - aq[2]) / aq[5];
                                double q2 = dx * dx + dy * dy + dz * dz;
                                if (q2 < 1.0) {
                                    double waterLv = aq[6];
                                    boolean safeColumn = baseCeil >= waterLv + 2.0 && localMinSurf >= waterLv + 14.0 && hot < 0.35;
                                    if (!safeColumn) {
                                        if (y <= waterLv + 1.5 && y <= sTop - 1) {
                                            plan.actions[baseOff + (y - hardMinY)] = ACT_SEAL;
                                        }
                                        continue;
                                    }
                                    if (q2 < AQ_INNER_Q2) {
                                        if (y <= waterLv) {
                                            plan.actions[baseOff + (y - hardMinY)] = ACT_WATER;
                                        } else if (y <= baseCeil) {
                                            plan.actions[baseOff + (y - hardMinY)] = ACT_AIR;
                                        }
                                        continue;
                                    } else if (y <= waterLv + 1.5) {
                                        plan.actions[baseOff + (y - hardMinY)] = ACT_SEAL;
                                        continue;
                                    }
                                }
                            }
                        }

                        if (y > colPortalCeil) continue;

                        if (riverNear) {
                            double chanRatio = Math.min(1.0, dRiv / KARST_RIVER_WATER_HW);
                            int rBedY = kWaterY - 2 - (int) Math.round(3.0 * (1.0 - chanRatio * chanRatio));
                            int rBotSealY = kWaterY - 7;
                            if (y >= rBotSealY && y <= Math.max(kWaterY, kMaxSeamY) + 1) {
                                if (atKarstSeam) {
                                    if (y <= sTop - 1) {
                                        plan.actions[baseOff + (y - hardMinY)] = ACT_KARST_SEAL;
                                    }
                                    continue;
                                } else if (karstHydroOk && dRiv <= KARST_RIVER_WATER_HW && y > rBedY && y <= kWaterY) {
                                    plan.actions[baseOff + (y - hardMinY)] = ACT_WATER;
                                    continue;
                                } else if (y <= kWaterY + 1 && y <= sTop - 1 && (atKarstFadeEdge || dRiv <= KARST_RIVER_SEAL_HW)) {
                                    if (!(karstHydroOk && dRiv > KARST_RIVER_WATER_HW && dRiv <= KARST_RIVER_ARCH_HW && y == kWaterY + 1)) {
                                        plan.actions[baseOff + (y - hardMinY)] = ACT_KARST_SEAL;
                                        continue;
                                    }
                                }
                            }
                            if (karstHydroOk && !atKarstFadeEdge && dRiv < KARST_RIVER_ARCH_HW && y > kWaterY) {
                                double archRatio = dRiv / KARST_RIVER_ARCH_HW;
                                int rRoofY = Math.min(colDryCeil - 1, kWaterY + 5 + (int) Math.round(10.0 * (1.0 - archRatio * archRatio)));
                                if (y <= rRoofY && !(atKarstSeam && y <= kMaxSeamY + 1)) {
                                    plan.actions[baseOff + (y - hardMinY)] = ACT_AIR;
                                    continue;
                                }
                            }
                        }

                        if (atKarstSeam && kHydro >= 0.16 && y <= sTop - 1
                                && y >= kMinSeamY - 18 && y <= kMaxSeamY + 1) {
                            plan.actions[baseOff + (y - hardMinY)] = ACT_KARST_SEAL;
                            continue;
                        }

                        boolean wantPhreatic = phreaticRimZone && y >= kWaterY - 18 && y <= kWaterY + 1;
                        boolean wantDryCheese = caveMask > 0.02 && y <= colDryCeil;
                        if (!wantPhreatic && !wantDryCheese && !(caveMask > 0.02 && y > colDryCeil) && y < sinkBotY) continue;

                        double ch = hasChCorners && (wantPhreatic || wantDryCheese)
                            ? trilerpPreX(chC00, chC10, chC01, chC11, ty, tz)
                            : -10.0;

                        if (wantPhreatic) {
                            if (y <= kWaterY - 16) {
                                if (ch > carbThr - 0.33 && y <= sTop - 1) {
                                    plan.actions[baseOff + (y - hardMinY)] = ACT_KARST_SEAL;
                                    continue;
                                }
                            } else if (phreaticOn && ch > carbThr - 0.20 && y <= kWaterY) {
                                plan.actions[baseOff + (y - hardMinY)] = ACT_WATER;
                                continue;
                            } else if (ch > carbThr - 0.33 && y <= sTop - 1) {
                                plan.actions[baseOff + (y - hardMinY)] = ACT_KARST_SEAL;
                                continue;
                            }
                        }

                        if (!doDryCol) continue;

                        if (y <= -53 && hot >= HOT_AIR_MAX && hot < HOT_LAVA_MIN) {
                            plan.actions[baseOff + (y - hardMinY)] = ACT_SEAL;
                            continue;
                        }
                        boolean lavaDomain = y <= -55 && hot >= HOT_LAVA_MIN;

                        if (y >= sinkBotY && y <= sinkCarveTop && hot < HOT_AIR_MAX) {
                            plan.actions[baseOff + (y - hardMinY)] = ACT_AIR;
                            continue;
                        }
                        boolean inPortalMouth = y > colDryCeil && y <= colPortalCeil;
                        if (inPortalMouth) {
                            if (y < Math.max(63, kWaterY + 8) || hot >= HOT_AIR_MAX) continue;
                            if (y == sTop && (localMinSurf < 67.0 || phreaticRimZone || riverNear || atKarstSeam)) continue;
                            if (y - 1 < hardMinY || plan.actions[baseOff + (y - 1 - hardMinY)] != ACT_AIR) continue;
                        } else if (y > colDryCeil) {
                            continue;
                        }

                        double sa = trilerpPreX(sa00, sa10, sa01, sa11, ty, tz);
                        double sb = trilerpPreX(sb00, sb10, sb01, sb11, ty, tz);
                        double na = trilerpPreX(na00, na10, na01, na11, ty, tz);
                        double nb = trilerpPreX(nb00, nb10, nb01, nb11, ty, tz);

                        double mouthBoost = 1.0;
                        if (inPortalMouth) {
                            double depthT = sstep(0.0, 5.0, (double) (sTop - y));
                            double pv = Math.min(1.0, portalVal);
                            mouthBoost = 1.0 + (0.24 + 0.36 * depthT) * pv;
                        }
                        boolean isSpag = (sa * sa + sb * sb) < spagLimit * mouthBoost;
                        boolean isNood = (na * na + nb * nb) < noodLimit * mouthBoost;
                        boolean isCarbCheese = (carb > 0.15 || (deep > 0.3 && y < -10)) && ch > carbThr;
                        boolean isSedCheese = !inPortalMouth && sed > 0.36 && y >= -12 && y <= 24 && ch > sedThr;
                        boolean isCheese = (isCarbCheese || isSedCheese) && !inPortalMouth;
                        double fissHalfW = 1.8 * fGate;
                        if (y < -12 && shieldCalm > 0.35 && fGate > 0.25) {
                            double deepHallW = sstep(-12.0, -34.0, (double) y) * sstep(0.35, 0.72, shieldCalm);
                            double hallNode = sstep(0.15, 0.55, pBase);
                            fissHalfW += 2.6 * deepHallW * hallNode * fGate;
                        }
                        boolean isFissure = !inPortalMouth && fGate > 0.25 && fDist < fissHalfW
                            && y >= fBot && y <= fTop && y < colDryCeil - 2;
                        boolean isTube = !inPortalMouth && tMask > 0.25 && y < colDryCeil - 5
                            && (tDist / 4.8) * (tDist / 4.8) + ((y - tY) / 3.8) * ((y - tY) / 3.8) < 1.0;
                        boolean isShaft = !inPortalMouth && isInShaft(shafts, wx, y, wz);

                        if (!isSpag && !isNood && !isCheese && !isFissure && !isTube && !isShaft) {
                            if (!inPortalMouth && y <= colDryCeil && y > hardMinY + 2
                                    && plan.actions[baseOff + (y - hardMinY)] == ACT_KEEP) {
                                double qTube = (tMask > 0.25 && y < colDryCeil - 5)
                                    ? (tDist / 4.8) * (tDist / 4.8) + ((y - tY) / 3.8) * ((y - tY) / 3.8)
                                    : 99.0;
                                if (qTube >= 1.0 && qTube < 1.48) {
                                    plan.actions[baseOff + (y - hardMinY)] = ACT_LAVA_TUBE_WALL;
                                } else if (carb > 0.30 && ch > carbThr - 0.08 && ch <= carbThr) {
                                    plan.actions[baseOff + (y - hardMinY)] = ACT_KARST_WALL;
                                } else if (fGate > 0.01 && y >= fBot && y <= fTop && y < colDryCeil - 2
                                        && fDist >= fissHalfW && fDist < fissHalfW + 1.45) {
                                    plan.actions[baseOff + (y - hardMinY)] = ACT_FISSURE_WALL;
                                }
                            }
                            continue;
                        }

                        if (isCarbCheese && carb > 0.25 && ch > 0.56 && pBase + 0.14 * Math.cos(y * 0.18) > 0.48
                                && !isSpag && !isNood && !isShaft) {
                            continue;
                        }

                        plan.actions[baseOff + (y - hardMinY)] = lavaDomain ? ACT_LAVA : ACT_AIR;
                    }
                }
            }
        }
    }

    private static double trilerpPreX(double c00, double c10, double c01, double c11, double ty, double tz) {
        double y0 = c00 + (c10 - c00) * ty;
        double y1 = c01 + (c11 - c01) * ty;
        return y0 + (y1 - y0) * tz;
    }

    private static double minAbsInCellZ(double c00, double c10, double c01, double c11, double tz) {
        double v0 = c00 + (c01 - c00) * tz;
        double v1 = c10 + (c11 - c10) * tz;
        if ((v0 > 1e-9 && v1 > 1e-9) || (v0 < -1e-9 && v1 < -1e-9)) {
            return Math.max(0.0, Math.min(Math.abs(v0), Math.abs(v1)) - 1e-9);
        }
        return 0.0;
    }

    private static double maxInCellZ(double c00, double c10, double c01, double c11, double tz) {
        double v0 = c00 + (c01 - c00) * tz;
        double v1 = c10 + (c11 - c10) * tz;
        return Math.max(v0, v1) + 1e-9;
    }

    private static boolean hasShaftInBand(java.util.List<double[]> shafts, int y0, int y1) {
        for (double[] s : shafts) {
            if (y1 >= s[2] && y0 <= s[3]) return true;
        }
        return false;
    }

    private static boolean anyAquiferInBand(double[][][] aquifersX, int az, int nAy, int ay0, int y0, int y1) {
        int iayMin = Math.max(0, Math.floorDiv(y0 + 64, AQ_Y) - ay0);
        int iayMax = Math.min(nAy - 1, Math.floorDiv(y1 + 64, AQ_Y) - ay0);
        for (int iay = iayMin; iay <= iayMax; iay++) {
            if (aquifersX[iay][az] != null) return true;
        }
        return false;
    }

    /** 0132 活火山锥核心垂向岩浆通道+深部岩浆房，或活跃地热破火山口深部封闭岩浆库，外围包裹烘烤变质衬层。 */
    private static void applyMagmaSystem(long seed, int x0, int z0, int[] surfFloor,
                                         int hardMinY, int loopTopY, ChunkPlan plan,
                                         MacroTerrain.MagmaSystem magmaSys) {
        if (magmaSys.kind() == 1) {
            applyVolcanoConduitAndChamber(seed, x0, z0, surfFloor, hardMinY, loopTopY, plan, magmaSys);
        } else if (magmaSys.kind() == 2) {
            applyCalderaDeepMagma(seed, x0, z0, surfFloor, hardMinY, loopTopY, plan, magmaSys);
        }
    }

    private static void applyVolcanoConduitAndChamber(long seed, int x0, int z0, int[] surfFloor,
                                                      int hardMinY, int loopTopY, ChunkPlan plan,
                                                      MacroTerrain.MagmaSystem sys) {
        double vcx = sys.cx(), vcz = sys.cz();
        double rc = sys.craterR();
        double rCh = sys.chamberR();
        double rTop = Math.max(2.2, Math.min(8.5, 0.42 * rc));
        double chCenterY = -38.0;
        double chRy = Math.min(20.0, 14.0 + 0.14 * rCh);
        double chTopY = chCenterY + chRy;
        double summitRefY = Math.max(70.0, MacroErosion.finalHeight(vcx, vcz));
        double meanderAmp = Math.max(1.5, Math.min(5.5, 0.22 * rc));
        long vk = sys.key();
        double phX = ((vk & 0xFFFFL) / 65536.0) * Math.PI * 2.0;
        double phZ = (((vk >>> 16) & 0xFFFFL) / 65536.0) * Math.PI * 2.0;

        int spanY = loopTopY - hardMinY + 1;
        if (spanY <= 0) return;
        double[] axisX = new double[spanY];
        double[] axisZ = new double[spanY];
        double[] condR = new double[spanY];
        for (int iy = 0; iy < spanY; iy++) {
            int y = hardMinY + iy;
            double taperTop = 1.0 - sstep(summitRefY - 42.0, summitRefY - 6.0, y);
            double taperBot = sstep(chTopY - 8.0, chTopY + 18.0, y);
            double amp = meanderAmp * taperTop * taperBot;
            axisX[iy] = vcx + amp * (0.7 * Math.sin(y * 0.045 + phX) + 0.3 * Math.cos(y * 0.095 + phZ));
            axisZ[iy] = vcz + amp * (0.7 * Math.cos(y * 0.042 + phZ) + 0.3 * Math.sin(y * 0.088 + phX));
            double funnel = 1.0 - sstep(chTopY - 4.0, chTopY + 26.0, y);
            condR[iy] = rTop * (1.0 + 0.55 * funnel);
        }

        double maxReachXZ = Math.max(rCh + 8.0, rTop * 1.55 + meanderAmp + 7.0);
        double pipeSkipXZ = rTop * 1.55 + meanderAmp + 7.0;
        double chScale = Math.min(rCh, chRy);
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double dCenter = Math.hypot(wx - vcx, wz - vcz);
                if (dCenter > maxReachXZ) continue;

                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                boolean hasWater = (sTop < 62 && WaterFill.columnSeaOrInlandTop(wx, wz, sTop + 0.5, 63) != WaterFill.NONE)
                    || (sTop == 62 && !MacroHydro.inlandSea(wx, wz))
                    || WaterFill.top(wx, wz) != WaterFill.NONE
                    || !Double.isNaN(MacroHydro.waterLevel(wx, wz))
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(wx, wz));
                boolean hasCraterLava = !hasWater && sTop >= 64 && WaterFill.lavaTop(wx, wz) != WaterFill.NONE;

                int maxLavaY = hasCraterLava ? sTop : (sTop - SURFACE_SHIELD);
                int maxRindY = hasCraterLava ? sTop : (hasWater ? (sTop - SURFACE_SHIELD) : (sTop - 4));
                int colMaxY = Math.min(loopTopY, Math.min(sTop, Math.max(maxLavaY, maxRindY)));
                if (colMaxY < hardMinY) continue;

                boolean inChamberCol = dCenter <= rCh + 7.0;
                boolean inPipeCol = dCenter <= pipeSkipXZ;
                if (!inChamberCol && !inPipeCol) continue;

                double dxC = (wx - vcx) / rCh;
                double dzC = (wz - vcz) / rCh;
                double xzChSq = dxC * dxC + dzC * dzC;
                int baseOff = colIdx * plan.ySpan;
                for (int y = hardMinY; y <= colMaxY; y++) {
                    double dChBlocks = Double.MAX_VALUE;
                    if (inChamberCol && y <= chTopY + 8.0) {
                        double dyC = (y - chCenterY) / chRy;
                        double n3 = 0.08 * grad3(seed ^ 0xA1A6A1L, wx / 24.0, y / 16.0, wz / 24.0);
                        double qCh = Math.sqrt(xzChSq + dyC * dyC) + n3;
                        dChBlocks = (qCh - 1.0) * chScale;
                    }
                    double dPipeBlocks = Double.MAX_VALUE;
                    if (inPipeCol && y >= chCenterY) {
                        int iy = y - hardMinY;
                        double nPipe = 0.75 * grad3(seed ^ 0xA1A6A2L, wx / 12.0, y / 16.0, wz / 12.0);
                        dPipeBlocks = Math.hypot(wx - axisX[iy], wz - axisZ[iy]) - condR[iy] + nPipe;
                    }
                    double dMin = Math.min(dChBlocks, dPipeBlocks);
                    if (dMin >= 4.5) continue;

                    int off = baseOff + (y - hardMinY);
                    if (dMin < 0.0) {
                        if (y <= maxLavaY) {
                            plan.actions[off] = ACT_LAVA;
                        } else if (y <= maxRindY) {
                            plan.actions[off] = ACT_BAKED_ROCK;
                        }
                    } else if (dMin < 1.5) {
                        if (y <= maxRindY) plan.actions[off] = ACT_MAGMA_RIND;
                    } else {
                        if (y <= maxRindY) plan.actions[off] = ACT_BAKED_ROCK;
                    }
                }
            }
        }
    }

    private static void applyCalderaDeepMagma(long seed, int x0, int z0, int[] surfFloor,
                                              int hardMinY, int loopTopY, ChunkPlan plan,
                                              MacroTerrain.MagmaSystem sys) {
        double vcx = sys.cx(), vcz = sys.cz(), baseR = sys.baseR();
        long vk = sys.key();
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double re = MacroTerrain.calderaRe(vcx, vcz, baseR, vk, wx, wz);
                if (re >= 0.75) continue;

                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int capY = Math.min(loopTopY, Math.min(sTop - SURFACE_SHIELD, -26));
                if (capY < hardMinY) continue;

                double dome = 1.0 - sstep(0.0, MacroTerrain.CALDERA_MAGMA_RE, re);
                double nTop = 2.2 * grad2(seed ^ 0xCA1D3L, wx / 36.0, wz / 36.0);
                double lavaTopD = -58.0 + 22.0 * dome + nTop;

                int baseOff = colIdx * plan.ySpan;
                for (int y = hardMinY; y <= capY; y++) {
                    double dy = y - lavaTopD;
                    int off = baseOff + (y - hardMinY);
                    if (re < MacroTerrain.CALDERA_MAGMA_RE && dy <= 0.0 && y <= -36) {
                        plan.actions[off] = ACT_LAVA;
                    } else if (re < 0.72 && dy <= 1.8 && y <= -33) {
                        plan.actions[off] = ACT_MAGMA_RIND;
                    } else if (re < 0.74 && dy <= 5.5 && y <= -28) {
                        plan.actions[off] = ACT_BAKED_ROCK;
                    } else {
                        byte prev = plan.actions[off];
                        if (prev == ACT_AIR || prev == ACT_WATER || prev == ACT_LAVA) {
                            plan.actions[off] = ACT_SEAL;
                        }
                    }
                }
            }
        }
    }

    /** 判定 {@code (x, z)} 周围 {@code margin} 格内是否存在喀斯特暗河走廊，供地下结构避让。 */
    public static boolean isKarstUndergroundRiverNear(long seed, double x, double z, double margin) {
        double[] g = Geology.at(x, z);
        double[] rg = Relief.geology(x, z);
        if (MacroTerrain.inActiveVolcanoCore(x, z) || g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) {
            return false;
        }
        double surfH = MacroErosion.finalHeight(x, z);
        double precip = MacroClimate.precipitation(x, z);
        double kHydro = sstep(0.28, 0.44, g[Geology.CARBONATE]) * sstep(0.28, 0.42, precip) * sstep(72.0, 78.0, surfH);
        if (kHydro < 0.30) return false;
        double kRivDist = sstep(-0.08, 0.22, grad2(seed ^ 0x41F4L, x / 260.0, z / 260.0) + 0.16);
        double f0 = karstRiverNoise(seed, x, z);
        double gx = (karstRiverNoise(seed, x + 2.0, z) - karstRiverNoise(seed, x - 2.0, z)) / 4.0;
        double gz = (karstRiverNoise(seed, x, z + 2.0) - karstRiverNoise(seed, x, z - 2.0)) / 4.0;
        double dRiv = Math.abs(f0) / Math.max(0.0045, Math.hypot(gx, gz)) + (1.0 - kRivDist) * 40.0;
        return dRiv <= KARST_RIVER_SEAL_HW + margin;
    }

    private static double karstRiverNoise(long seed, double wx, double wz) {
        double rWarpX = wx + 26.0 * grad2(seed ^ 0x41F1L, wx / 110.0, wz / 110.0);
        double rWarpZ = wz + 26.0 * grad2(seed ^ 0x41F2L, wx / 110.0, wz / 110.0);
        return grad2(seed ^ 0x41F3L, rWarpX / 170.0, rWarpZ / 170.0);
    }

    private static double signedFieldDist(double[][] halo, int hx, int hz, double step, double minGrad) {
        double gx = (halo[hx + 1][hz] - halo[hx - 1][hz]) / (2.0 * step);
        double gz = (halo[hx][hz + 1] - halo[hx][hz - 1]) / (2.0 * step);
        return Math.abs(halo[hx][hz]) / Math.max(minGrad, Math.hypot(gx, gz));
    }

    private static java.util.List<double[]> collectShafts(long seed, int x0, int z0, int hardMinY) {
        java.util.List<double[]> out = null;
        final int searchPad = 54;
        int sx0 = Math.floorDiv(x0 - searchPad, (int) SHAFT_CELL);
        int sx1 = Math.floorDiv(x0 + 15 + searchPad, (int) SHAFT_CELL);
        int sz0 = Math.floorDiv(z0 - searchPad, (int) SHAFT_CELL);
        int sz1 = Math.floorDiv(z0 + 15 + searchPad, (int) SHAFT_CELL);
        for (int sz = sz0; sz <= sz1; sz++) {
            for (int sx = sx0; sx <= sx1; sx++) {
                if (hash01(seed, sx, 0, sz, 0x54AF0) >= 0.22) continue;
                double cx = (sx + 0.22 + 0.56 * hash01(seed, sx, 0, sz, 0x54AF1)) * SHAFT_CELL;
                double cz = (sz + 0.22 + 0.56 * hash01(seed, sx, 0, sz, 0x54AF2)) * SHAFT_CELL;
                if (cx + searchPad < x0 || cx - searchPad > x0 + 15 || cz + searchPad < z0 || cz - searchPad > z0 + 15) continue;
                double sh = MacroErosion.finalHeight(cx, cz);
                if (sh < 68.0 || MacroTerrain.inActiveVolcanoCore(cx, cz, 8.0)) continue;
                if (WaterFill.top((int) Math.floor(cx), (int) Math.floor(cz)) != WaterFill.NONE) continue;
                double[] g = Geology.at(cx, cz);
                double[] rg = Relief.geology(cx, cz);
                if (g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) continue;
                double yTop = Math.min(MAX_CAVE_Y - 2, sh - SURFACE_SHIELD - 2.0);
                double yBot = hardMinY + 12.0 + 18.0 * hash01(seed, sx, 0, sz, 0x54AF3);
                if (yTop - yBot < 22.0) continue;
                double rad = 2.4 + 1.4 * hash01(seed, sx, 0, sz, 0x54AF4);
                double tiltX = (hash01(seed, sx, 0, sz, 0x54AF5) - 0.5) * 0.22;
                double tiltZ = (hash01(seed, sx, 0, sz, 0x54AF6) - 0.5) * 0.22;
                double span = yTop - yBot;
                double topCx = cx + tiltX * span;
                double topCz = cz + tiltZ * span;
                double minSx = Math.min(cx, topCx) - rad;
                double maxSx = Math.max(cx, topCx) + rad;
                double minSz = Math.min(cz, topCz) - rad;
                double maxSz = Math.max(cz, topCz) + rad;
                if (maxSx < x0 || minSx > x0 + 15 || maxSz < z0 || minSz > z0 + 15) continue;
                if (out == null) out = new java.util.ArrayList<>(2);
                out.add(new double[]{cx, cz, yBot, yTop, rad, tiltX, tiltZ});
            }
        }
        return out;
    }

    /** 224×224 自包含单元稀疏喀斯特塌陷天坑（严格避水、非火山、高碳酸盐岩区）。返回 {cx, cz, r} 或 null。 */
    private static double[] findKarstSinkhole(long seed, int x0, int z0) {
        final int cell = 224;
        int gx = Math.floorDiv(x0 + 8, cell);
        int gz = Math.floorDiv(z0 + 8, cell);
        if (hash01(seed, gx, 0, gz, 0x51A41) >= 0.38) return null;
        double cx = gx * (double) cell + 24.0 + (cell - 48.0) * hash01(seed, gx, 0, gz, 0x51A42);
        double cz = gz * (double) cell + 24.0 + (cell - 48.0) * hash01(seed, gx, 0, gz, 0x51A43);
        double r = 3.6 + 1.8 * hash01(seed, gx, 0, gz, 0x51A44);
        if (cx + r + 2.0 < x0 || cx - r - 2.0 > x0 + 15 || cz + r + 2.0 < z0 || cz - r - 2.0 > z0 + 15) {
            return null;
        }
        if (MacroTerrain.inActiveVolcanoCore(cx, cz, 40.0)) return null;
        double[] g = Geology.at(cx, cz);
        double[] rg = Relief.geology(cx, cz);
        if (g[Geology.CARBONATE] < 0.32 || g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) return null;
        double h = MacroErosion.finalHeight(cx, cz);
        if (h < 74.0) return null;
        if (WaterFill.top((int) Math.floor(cx), (int) Math.floor(cz)) != WaterFill.NONE
                || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))
                || !Double.isNaN(MacroHydro.nearDryLakeLevel(cx, cz))
                || MacroHydro.riverEdgeDistance(cx, cz) <= 26.0
                || Drainage.creekSignedEdgeDistance(cx, cz) < 18.0
                || MacroErosion.hasKarstTarnWithin(cx, cz, 32.0)
                || MacroErosion.saltPlayaInfo(cx, cz) != null
                || MacroErosion.glacialCirqueInfo(cx, cz) != null) {
            return null;
        }
        for (int k = 0; k < 4; k++) {
            double ox = k == 0 ? 8.0 : k == 1 ? -8.0 : 0.0;
            double oz = k == 2 ? 8.0 : k == 3 ? -8.0 : 0.0;
            if (MacroErosion.finalHeight(cx + ox, cz + oz) < 70.0
                    || WaterFill.top((int) Math.floor(cx + ox), (int) Math.floor(cz + oz)) != WaterFill.NONE) {
                return null;
            }
        }
        return new double[] {cx, cz, r};
    }

    private static boolean isInShaft(java.util.List<double[]> shafts, double wx, int y, double wz) {
        if (shafts == null) return false;
        for (double[] s : shafts) {
            if (y < s[2] || y > s[3]) continue;
            double dy = y - s[2];
            double cx = s[0] + s[5] * dy;
            double cz = s[1] + s[6] * dy;
            double dx = wx - cx, dz = wz - cz;
            if (dx * dx + dz * dz <= s[4] * s[4]) return true;
        }
        return false;
    }

    private static double[][] collectKarstVoronoi(State st, long seed, int x0, int z0) {
        int gx0 = Math.floorDiv(x0 + 8, (int) KARST_CELL);
        int gz0 = Math.floorDiv(z0 + 8, (int) KARST_CELL);
        double[][] cells = new double[9][3];
        int k = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = gx0 + dx, cz = gz0 + dz;
                long ck = com.wegener.util.HashKeys.of(cx, cz);
                double[] cell = st.karstCells.get(ck);
                if (cell == null) {
                    double vx = (cx + 0.18 + 0.64 * hash01(seed, cx, 0, cz, 0x4A511)) * KARST_CELL;
                    double vz = (cz + 0.18 + 0.64 * hash01(seed, cx, 0, cz, 0x4A512)) * KARST_CELL;
                    double wtRaw = 14.0 + 18.0 * grad2(seed ^ 0x4A519L, vx / 320.0, vz / 320.0)
                        + 6.0 * (hash01(seed, cx, 0, cz, 0x4A513) - 0.5);
                    double sh = MacroTerrain.height(vx, vz);
                    double wt = Math.max(-6.0, Math.min(34.0, Math.min(sh - 26.0, Math.round(wtRaw))));
                    cell = new double[]{vx, vz, wt};
                    if (st.karstCells.size() > CACHE_MAX) st.karstCells.clear();
                    double[] prev = st.karstCells.putIfAbsent(ck, cell);
                    if (prev != null) cell = prev;
                }
                cells[k++] = cell;
            }
        }
        return cells;
    }

    private static void evalKarstVoronoi(double[][] cells, double wx, double wz, double[] out) {
        evalKarstVoronoi(cells, wx, wz, out, new double[cells.length]);
    }

    private static void evalKarstVoronoi(double[][] cells, double wx, double wz, double[] out, double[] dists) {
        double d1 = Double.MAX_VALUE;
        int idx1 = 0;
        double wt1 = 16.0;
        for (int i = 0; i < cells.length; i++) {
            double dx = wx - cells[i][0], dz = wz - cells[i][1];
            double d = Math.hypot(dx, dz);
            dists[i] = d;
            if (d < d1) {
                d1 = d;
                idx1 = i;
                wt1 = cells[i][2];
            }
        }
        double minWt = wt1, maxWt = wt1;
        boolean seam = false;
        for (int i = 0; i < cells.length; i++) {
            if (i == idx1) continue;
            double wt = cells[i][2];
            if (wt == wt1) continue;
            if (0.5 * (dists[i] - d1) <= KARST_SEAM_HALF) {
                seam = true;
                if (wt < minWt) minWt = wt;
                if (wt > maxWt) maxWt = wt;
            }
        }
        out[0] = wt1;
        out[1] = minWt;
        out[2] = maxWt;
        out[3] = seam ? 1.0 : 0.0;
    }

    /** 返回 {acx, acy, acz, rx, ry, rz, waterLevel}，未通过门控返回 {@code null}。 */
    private static double[] evalAquifer(State st, long seed, int ax, int ay, int az, int hardMinY) {
        double acy = ay * (double) AQ_Y - 64.0 + 18.0;
        if (acy < -44.0) return null;
        double ry = 8.0 + 3.0 * hash01(seed, ax, ay, az, 4);
        if (acy - ry < hardMinY + 2) return null;
        long ak = (((long) (ax & 0x1FFFFFF)) << 39) | (((long) (az & 0x1FFFFFF)) << 14) | ((long) (ay + 64) & 0x3FFFL);
        ak ^= ak >>> 30;
        ak *= 0xBF58476D1CE4E5B9L;
        ak ^= ak >>> 27;
        ak *= 0x94D049BB133111EBL;
        ak ^= ak >>> 31;
        double[] cached = st.aquifers.get(ak);
        if (cached != null) return cached.length == 0 ? null : cached;

        double acx = ax * (double) AQ_XZ + 34.0 + 28.0 * hash01(seed, ax, ay, az, 1);
        double acz = az * (double) AQ_XZ + 34.0 + 28.0 * hash01(seed, ax, ay, az, 2);
        double hSurf = MacroTerrain.height(acx, acz);
        double[] res = NO_AQUIFER;
        if (hSurf >= 64.0 && hSurf - 18.0 > acy + ry && !MacroTerrain.inActiveVolcanoCore(acx, acz, 24.0)) {
            double[] g = Geology.at(acx, acz);
            double poro = Math.max(g[Geology.SED], g[Geology.CARBONATE]);
            if (poro >= 0.24 && hash01(seed, ax, ay, az, 0) < AQ_KEEP * (0.45 + 0.90 * poro)) {
                double p = MacroClimate.precipitation(acx, acz);
                if (p >= 0.14 || MacroHydro.riverEdgeDistance(acx, acz) <= 140.0) {
                    double rx = 22.0 + 8.0 * hash01(seed, ax, ay, az, 3);
                    double rz = 22.0 + 8.0 * hash01(seed, ax, ay, az, 5);
                    double minFootprintH = Math.min(hSurf, Math.min(
                        Math.min(MacroTerrain.height(acx + rx, acz), MacroTerrain.height(acx - rx, acz)),
                        Math.min(MacroTerrain.height(acx, acz + rz), MacroTerrain.height(acx, acz - rz)))) - 6.0;
                    if (minFootprintH - 16.0 > acy + ry) {
                        double maxWaterY = minFootprintH - (16.0 + 48.0 * g[Geology.ARID]);
                        if (acy - ry + 2.0 <= maxWaterY) {
                            double waterLv = Math.min(maxWaterY, acy - ry + 2.0 * ry * (0.35 + 0.50 * Math.min(1.0, p / 0.65)));
                            res = new double[]{acx, acy, acz, rx, ry, rz, waterLv};
                        }
                    }
                }
            }
        }
        if (st.aquifers.size() > CACHE_MAX) st.aquifers.clear();
        double[] prev = st.aquifers.putIfAbsent(ak, res);
        double[] out = prev != null ? prev : res;
        return out.length == 0 ? null : out;
    }

    private static double bilerp(double[][] g, int ix, int iz, double tx, double tz) {
        double a = g[ix][iz] + (g[ix + 1][iz] - g[ix][iz]) * tx;
        double b = g[ix][iz + 1] + (g[ix + 1][iz + 1] - g[ix][iz + 1]) * tx;
        return a + (b - a) * tz;
    }

    private static double fbm2(long s, double x, double z, double wl) {
        return grad2(s, x / wl, z / wl) + 0.45 * grad2(s ^ 0x2F81L, x / (wl * 0.48), z / (wl * 0.48));
    }

    private static double fbm3(long s, double x, double y, double z,
                               double wlH1, double wlV1, double wlH2, double wlV2, double w2) {
        return grad3(s, x / wlH1, y / wlV1, z / wlH1)
             + w2 * grad3(s ^ 0x3D9AL, x / wlH2, y / wlV2, z / wlH2);
    }

    private static double grad2(long s, double x, double z) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double ux = fx * fx * fx * (fx * (fx * 6.0 - 15.0) + 10.0);
        double uz = fz * fz * fz * (fz * (fz * 6.0 - 15.0) + 10.0);
        double a = gdot2(s, ix, iz, fx, fz);
        double b = gdot2(s, ix + 1, iz, fx - 1.0, fz);
        double c = gdot2(s, ix, iz + 1, fx, fz - 1.0);
        double d = gdot2(s, ix + 1, iz + 1, fx - 1.0, fz - 1.0);
        double ab = a + (b - a) * ux;
        double cd = c + (d - c) * ux;
        return ab + (cd - ab) * uz;
    }

    private static double gdot2(long s, int ix, int iz, double dx, double dz) {
        int h = (int) (mix(s, ix, iz, 0) & 7L);
        return switch (h) {
            case 0 -> dx + dz;
            case 1 -> -dx + dz;
            case 2 -> dx - dz;
            case 3 -> -dx - dz;
            case 4 -> dx * 1.41421356;
            case 5 -> -dx * 1.41421356;
            case 6 -> dz * 1.41421356;
            default -> -dz * 1.41421356;
        };
    }

    private static double grad3(long s, double x, double y, double z) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        double fx = x - ix, fy = y - iy, fz = z - iz;
        double ux = fx * fx * fx * (fx * (fx * 6.0 - 15.0) + 10.0);
        double uy = fy * fy * fy * (fy * (fy * 6.0 - 15.0) + 10.0);
        double uz = fz * fz * fz * (fz * (fz * 6.0 - 15.0) + 10.0);
        double n000 = gdot3(s, ix, iy, iz, fx, fy, fz);
        double n100 = gdot3(s, ix + 1, iy, iz, fx - 1.0, fy, fz);
        double n010 = gdot3(s, ix, iy + 1, iz, fx, fy - 1.0, fz);
        double n110 = gdot3(s, ix + 1, iy + 1, iz, fx - 1.0, fy - 1.0, fz);
        double n001 = gdot3(s, ix, iy, iz + 1, fx, fy, fz - 1.0);
        double n101 = gdot3(s, ix + 1, iy, iz + 1, fx - 1.0, fy, fz - 1.0);
        double n011 = gdot3(s, ix, iy + 1, iz + 1, fx, fy - 1.0, fz - 1.0);
        double n111 = gdot3(s, ix + 1, iy + 1, iz + 1, fx - 1.0, fy - 1.0, fz - 1.0);
        double nx00 = n000 + (n100 - n000) * ux;
        double nx10 = n010 + (n110 - n010) * ux;
        double nx01 = n001 + (n101 - n001) * ux;
        double nx11 = n011 + (n111 - n011) * ux;
        double nxy0 = nx00 + (nx10 - nx00) * uy;
        double nxy1 = nx01 + (nx11 - nx01) * uy;
        return nxy0 + (nxy1 - nxy0) * uz;
    }

    private static double gdot3(long s, int ix, int iy, int iz, double x, double y, double z) {
        int h = (int) (mix(s, ix, iy, iz) & 15L);
        return switch (h) {
            case 0, 12 -> x + y;
            case 1, 13 -> -x + y;
            case 2 -> x - y;
            case 3 -> -x - y;
            case 4 -> x + z;
            case 5 -> -x + z;
            case 6 -> x - z;
            case 7 -> -x - z;
            case 8 -> y + z;
            case 9, 14 -> -y + z;
            case 10 -> y - z;
            default -> -y - z;
        };
    }

    private static long mix(long s, long a, long b, long c) {
        long h = s * 0x9E3779B97F4A7C15L ^ (a * 0xBF58476D1CE4E5B9L)
               ^ (b * 0x94D049BB133111EBL) ^ (c * 0x517CC1B727220A95L);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    static double hash01(long s, int ax, int ay, int az, int salt) {
        long h = mix(s ^ (salt * 0x2545F4914F6CDD1DL), ax, ay, az);
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double sstep(double edge0, double edge1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }

    /** 远古城市周围穹顶大溶洞体素掩膜（20×20 覆盖本区块 [0..15] 及外围 2 格封水护壳，minY > maxY 表示不雕空）。 */
    public static final class AncientCityMask {
        public final int[] minY;
        public final int[] maxY;

        public AncientCityMask(int[] minY, int[] maxY) {
            this.minY = minY;
            this.maxY = maxY;
        }
    }

    /**
     * 计算远古城市（Ancient City）周围的地下大溶洞清除与建筑拱穹空间掩膜（纯 Java 确定性，离线可测）。
     *
     * @param cityBox    结构总包围盒 {minX, minY, minZ, maxX, maxY, maxZ}
     * @param cityBaseY  结构基准地面 Y
     * @param pieceBoxes 本区块邻域结构件列表，每行 {minX, minY, minZ, maxX, maxY, maxZ, groundY}
     */
    public static AncientCityMask computeAncientCityCavern(long seed, int x0, int z0, int[] surfFloor,
                                                         int minBuildY, int[] cityBox, int cityBaseY,
                                                         int[][] pieceBoxes) {
        int[] minY = new int[400];
        int[] maxY = new int[400];
        java.util.Arrays.fill(minY, 1);
        java.util.Arrays.fill(maxY, 0);
        if (cityBox == null || cityBox.length < 6) {
            return new AncientCityMask(minY, maxY);
        }

        double cx = 0.5 * (cityBox[0] + cityBox[3]);
        double cz = 0.5 * (cityBox[2] + cityBox[5]);
        double rx = Math.max(48.0, 0.5 * (cityBox[3] - cityBox[0]) + 10.0);
        double rz = Math.max(48.0, 0.5 * (cityBox[5] - cityBox[2]) + 10.0);
        int floorHardMin = Math.max(minBuildY + 6, -54);

        for (int oz = 0; oz < 20; oz++) {
            int lz = oz - 2;
            int wz = z0 + lz;
            for (int ox = 0; ox < 20; ox++) {
                int lx = ox - 2;
                int wx = x0 + lx;
                int sTop = (lx >= 0 && lx < 16 && lz >= 0 && lz < 16)
                    ? surfFloor[(lz << 4) | lx]
                    : (int) Math.floor(MacroErosion.finalHeight(wx, wz));

                double minPieceDist = Double.MAX_VALUE;
                int floor = Integer.MAX_VALUE;
                int ceil = Integer.MIN_VALUE;

                if (pieceBoxes != null) {
                    for (int[] pb : pieceBoxes) {
                        double dxP = Math.max(0.0, Math.max(pb[0] - wx, wx - pb[3]));
                        double dzP = Math.max(0.0, Math.max(pb[2] - wz, wz - pb[5]));
                        double dXZ = Math.hypot(dxP, dzP);
                        if (dXZ < minPieceDist) minPieceDist = dXZ;
                        if (dXZ <= 10.0) {
                            int gY = pb[6];
                            if (dXZ == 0.0) {
                                floor = Math.min(floor, gY);
                                ceil = Math.max(ceil, pb[4] + 6);
                            } else {
                                double arch = 1.0 - sstep(0.0, 10.0, dXZ);
                                if (arch > 0.15) {
                                    double roofNoise = 3.5 * grad2(seed ^ 0xAC1D1L, wx / 28.0, wz / 28.0)
                                        + 1.8 * grad2(seed ^ 0xAC1D2L, wx / 11.0, wz / 11.0);
                                    int pTop = gY + (int) Math.round(((pb[4] - gY + 6.0) + roofNoise) * arch);
                                    floor = Math.min(floor, gY);
                                    ceil = Math.max(ceil, pTop);
                                }
                            }
                        }
                    }
                }

                double rCity = Math.hypot((wx - cx) / (rx * 0.98), (wz - cz) / (rz * 0.98));
                double wallNoise = 0.12 * grad2(seed ^ 0xAC1D3L, wx / 44.0, wz / 44.0);
                double rEff = rCity + wallNoise;
                if (rEff < 0.96) {
                    double t = rEff / 0.96;
                    double dome = Math.sqrt(Math.max(0.0, 1.0 - t * t));
                    double roofN = 4.5 * fbm2(seed ^ 0xAC1D4L, wx, wz, 30.0);
                    int domeCeil = cityBaseY + (int) Math.round(36.0 * dome + roofN);
                    ceil = Math.max(ceil, domeCeil);
                    int domeFloor = cityBaseY;
                    if (minPieceDist > 2.0) {
                        int fVar = (int) Math.round(grad2(seed ^ 0xAC1D5L, wx / 18.0, wz / 18.0));
                        domeFloor = cityBaseY + Math.max(0, fVar);
                    }
                    floor = Math.min(floor, domeFloor);

                    if (minPieceDist >= 9.0 && rEff > 0.25) {
                        double pil = 1.0 - Math.abs(grad2(seed ^ 0xAC1D6L, wx / 16.0, wz / 16.0));
                        double gate = grad2(seed ^ 0xAC1D7L, wx / 42.0, wz / 42.0);
                        if (pil > 0.88 && gate > 0.12) {
                            floor = 1;
                            ceil = 0;
                        }
                    }
                }

                if (floor > ceil) continue;
                int cMin = Math.max(floorHardMin, floor);
                int cMax = Math.min(sTop - SURFACE_SHIELD - 2, Math.min(-4, ceil));
                if (cMax >= cMin + 2) {
                    int idx = oz * 20 + ox;
                    minY[idx] = cMin;
                    maxY[idx] = cMax;
                }
            }
        }
        return new AncientCityMask(minY, maxY);
    }

    private static final class ResurgenceSpec {
        final double hx, hz, ux, uz, nx, nz, phase;
        final int waterY, sideSign;
        final boolean deepConnected;
        final double sMax, sPortal, poolR, hwHall, hallPeakH, galleryRW, galleryArchH;
        final double minX, maxX, minZ, maxZ;
        final int minY, maxY;
        final double[] gx, gy, gz;   // 伴生干燥溶道底面 Y 节点序列（行走空气始于 gy+1）
        ResurgenceSpec(double hx, double hz, double ux, double uz, double nx, double nz, double phase,
                       int waterY, int sideSign, boolean deepConnected, double sMax, double sPortal, double poolR,
                       double hwHall, double hallPeakH, double galleryRW, double galleryArchH,
                       double minX, double maxX, double minZ, double maxZ, int minY, int maxY,
                       double[] gx, double[] gy, double[] gz) {
            this.hx = hx; this.hz = hz; this.ux = ux; this.uz = uz; this.nx = nx; this.nz = nz; this.phase = phase;
            this.waterY = waterY; this.sideSign = sideSign; this.deepConnected = deepConnected; this.sMax = sMax; this.sPortal = sPortal; this.poolR = poolR;
            this.hwHall = hwHall; this.hallPeakH = hallPeakH; this.galleryRW = galleryRW; this.galleryArchH = galleryArchH;
            this.minX = minX; this.maxX = maxX; this.minZ = minZ; this.maxZ = maxZ;
            this.minY = minY; this.maxY = maxY;
            this.gx = gx; this.gy = gy; this.gz = gz;
        }
    }

    /** 检查给定喀斯特溶洞溪源是否成功斜通接入深层 {@code DeepCaverns} 地下暗河干廊（离线门禁与探针用）。 */
    public static boolean hasDeepConnectedKarstResurgence(long seed, double hx, double hz,
                                                          double dx0, double dz0, double lv0, int minBuildY) {
        State st = stateFor(seed);
        ResurgenceSpec sp = resurgenceSpec(st, seed, hx, hz, dx0, dz0, lv0, 6.5, minBuildY);
        return sp != null && sp.deepConnected;
    }

    /**
     * 计算单区块的喀斯特深层贯通伏流溶洞与伴生干燥溶道体素计划（与常规 {@link #evaluateChunkActions} 分离，
     * 不破坏浅表干洞屏蔽不变量）：含覆岩自适应大型涌水大厅、钟乳石柱、干燥踏步台与宽大斜降干溶道。
     */
    public static ChunkPlan evaluateKarstResurgences(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        // 伏流源头可在区块外 ≤180 格（CARBONATE≥0.28），须覆盖 R=56/112/168 三环全向保守采样，防止碳酸盐边界跨块漏封壳渗漏
        double cxMid = x0 + 8.0, czMid = z0 + 8.0;
        boolean hasCarbNear = Geology.at(cxMid, czMid)[Geology.CARBONATE] >= 0.08;
        if (!hasCarbNear) {
            final double[] RADII = {56.0, 112.0, 168.0};
            outerCarb:
            for (double rRing : RADII) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        if (Geology.at(cxMid + dx * rRing, czMid + dz * rRing)[Geology.CARBONATE] >= 0.08) {
                            hasCarbNear = true;
                            break outerCarb;
                        }
                    }
                }
            }
        }
        if (!hasCarbNear) return null;

        java.util.List<double[]> heads = Drainage.karstHeadwatersNear(x0, z0, x0 + 15, z0 + 15, 180.0);
        if (heads.isEmpty()) return null;

        State st = stateFor(seed);
        java.util.List<ResurgenceSpec> active = null;
        java.util.List<Double> activePoolR = null;
        int planMinY = Integer.MAX_VALUE, planMaxY = Integer.MIN_VALUE;
        for (double[] hw : heads) {
            if ((int) Math.round(hw[5]) != Drainage.HEAD_KARST_CAVE) continue;
            double pR = Math.max(3.5, hw[6]);
            ResurgenceSpec sp = resurgenceSpec(st, seed, hw[0], hw[1], hw[2], hw[3], hw[4], pR, minBuildY);
            if (sp == null) continue;
            if (x0 + 15 < sp.minX || x0 > sp.maxX || z0 + 15 < sp.minZ || z0 > sp.maxZ) continue;
            if (active == null) {
                active = new java.util.ArrayList<>(2);
                activePoolR = new java.util.ArrayList<>(2);
            }
            active.add(sp);
            activePoolR.add(pR);
            if (sp.minY < planMinY) planMinY = sp.minY;
            if (sp.maxY > planMaxY) planMaxY = sp.maxY;
        }
        if (active == null) return null;

        int hardMin = Math.max(minBuildY + 4, planMinY);
        int hardMax = Math.min(MAX_CAVE_Y, planMaxY);
        if (hardMax <= hardMin) return null;
        ChunkPlan plan = new ChunkPlan(x0, z0, hardMin, hardMax);

        for (int i = 0; i < active.size(); i++) {
            stampResurgenceSpec(plan, active.get(i), surfFloor, activePoolR.get(i), hardMin, hardMax);
        }
        return plan;
    }

    /** 查询范围内首个直通深层洞系的干燥喀斯特山坡大洞坐标 {@code {hx, entryY, hz, tx, tyFloor, tz}}，无则返回 null。 */
    public static double[] findDryKarstCaveNear(long seed, int minX, int minZ, int maxX, int maxZ, int minBuildY) {
        State st = stateFor(seed);
        int gx0 = Math.floorDiv(minX, DRY_KARST_CELL);
        int gx1 = Math.floorDiv(maxX, DRY_KARST_CELL);
        int gz0 = Math.floorDiv(minZ, DRY_KARST_CELL);
        int gz1 = Math.floorDiv(maxZ, DRY_KARST_CELL);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                ResurgenceSpec sp = dryKarstSpec(st, seed, gx, gz, minBuildY);
                if (sp == null) continue;
                if (sp.hx >= minX && sp.hx <= maxX && sp.hz >= minZ && sp.hz <= maxZ && sp.gx != null && sp.gx.length > 0) {
                    int last = sp.gx.length - 1;
                    return new double[]{sp.hx, sp.waterY, sp.hz, sp.gx[last], sp.gy[last], sp.gz[last]};
                }
            }
        }
        return null;
    }

    /**
     * 计算单区块的干燥喀斯特石灰岩山坡大型洞口（无地表水流）与直通深层洞系的斜降钟乳洞廊体素计划。
     */
    public static ChunkPlan evaluateDryKarstCaves(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        State st = stateFor(seed);
        int gx0 = Math.floorDiv(x0 - 176, DRY_KARST_CELL);
        int gx1 = Math.floorDiv(x0 + 191, DRY_KARST_CELL);
        int gz0 = Math.floorDiv(z0 - 176, DRY_KARST_CELL);
        int gz1 = Math.floorDiv(z0 + 191, DRY_KARST_CELL);
        java.util.List<ResurgenceSpec> active = null;
        int planMinY = Integer.MAX_VALUE, planMaxY = Integer.MIN_VALUE;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                ResurgenceSpec sp = dryKarstSpec(st, seed, gx, gz, minBuildY);
                if (sp == null) continue;
                if (x0 + 15 < sp.minX || x0 > sp.maxX || z0 + 15 < sp.minZ || z0 > sp.maxZ) continue;
                if (active == null) active = new java.util.ArrayList<>(2);
                active.add(sp);
                if (sp.minY < planMinY) planMinY = sp.minY;
                if (sp.maxY > planMaxY) planMaxY = sp.maxY;
            }
        }
        if (active == null) return null;

        int hardMin = Math.max(minBuildY + 4, planMinY);
        int hardMax = Math.min(MAX_CAVE_Y, planMaxY);
        if (hardMax <= hardMin) return null;
        ChunkPlan plan = new ChunkPlan(x0, z0, hardMin, hardMax);
        for (ResurgenceSpec sp : active) {
            stampDryKarstSpec(plan, sp, surfFloor, hardMin, hardMax);
        }
        return plan;
    }

    private static ResurgenceSpec dryKarstSpec(State st, long seed, int gx, int gz, int minBuildY) {
        long rk = com.wegener.util.HashKeys.of(gx, gz);
        ResurgenceSpec cached = st.dryKarstSpecs.get(rk);
        if (cached != null) return cached == NO_RESURGENCE ? null : cached;

        Object lock = st.dryKarstLocks.computeIfAbsent(rk, __ -> new Object());
        synchronized (lock) {
            cached = st.dryKarstSpecs.get(rk);
            if (cached != null) {
                st.dryKarstLocks.remove(rk, lock);
                return cached == NO_RESURGENCE ? null : cached;
            }
            ResurgenceSpec sp = buildDryKarstSpec(seed, gx, gz, minBuildY);
            if (st.dryKarstSpecs.size() > 4096) st.dryKarstSpecs.clear();
            ResurgenceSpec prev = st.dryKarstSpecs.putIfAbsent(rk, sp != null ? sp : NO_RESURGENCE);
            ResurgenceSpec out = prev != null ? prev : sp;
            st.dryKarstLocks.remove(rk, lock);
            return out == NO_RESURGENCE ? null : out;
        }
    }

    private static ResurgenceSpec buildDryKarstSpec(long seed, int gx, int gz, int minBuildY) {
        if (hash01(seed, gx, 0, gz, 0xD47C1) >= 0.45) return null;
        int hardMinY = Math.max(MIN_Y, minBuildY + 4);

        int targetSearches = 0;
        for (int attempt = 0; attempt < 2; attempt++) {
            double hx = (gx + 0.14 + 0.72 * hash01(seed, gx, attempt * 2 + 1, gz, 0xD47C2)) * DRY_KARST_CELL;
            double hz = (gz + 0.14 + 0.72 * hash01(seed, gx, attempt * 2 + 2, gz, 0xD47C3)) * DRY_KARST_CELL;

            double[] g = Geology.at(hx, hz);
            double[] rg = Relief.geology(hx, hz);
            if (g[Geology.CARBONATE] < 0.35 || g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) continue;
            if (MacroTerrain.inActiveVolcanoCore(hx, hz, 32.0)) continue;

            double surfH = MacroErosion.finalHeight(hx, hz);
            if (surfH < 74.0 || surfH > 175.0) continue;

            double dxH = MacroErosion.finalHeight(hx + 10.0, hz) - MacroErosion.finalHeight(hx - 10.0, hz);
            double dzH = MacroErosion.finalHeight(hx, hz + 10.0) - MacroErosion.finalHeight(hx, hz - 10.0);
            double gl = Math.hypot(dxH, dzH);
            if (gl < 2.0) continue;
            double ux = dxH / gl, uz = dzH / gl;
            double nx = -uz, nz = ux;

            int ixH = (int) Math.floor(hx), izH = (int) Math.floor(hz);
            if (WaterFill.top(ixH, izH) != WaterFill.NONE || WaterFill.lavaTop(ixH, izH) != WaterFill.NONE) continue;
            if (!Double.isNaN(MacroHydro.waterLevel(hx, hz))
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(hx, hz))
                    || !Double.isNaN(MacroHydro.nearDryLakeLevel(hx, hz))) {
                continue;
            }
            if (MacroHydro.riverEdgeDistance(hx, hz) <= 26.0 || Drainage.creekSignedEdgeDistance(hx, hz) < 20.0) continue;
            if (MacroErosion.saltPlayaInfo(hx, hz) != null || MacroErosion.glacialCirqueInfo(hx, hz) != null) continue;
            if (WaterFill.top((int) Math.floor(hx - 6.0 * ux), (int) Math.floor(hz - 6.0 * uz)) != WaterFill.NONE) continue;
            if (MacroErosion.finalHeight(hx - 6.0 * ux, hz - 6.0 * uz) < 65.0) continue;
            if (MacroErosion.finalHeight(hx + 24.0 * ux, hz + 24.0 * uz) < surfH + 6.0) continue;

            int entryY = (int) Math.floor(surfH) - 1;
            if (entryY <= hardMinY + 14 || entryY >= MAX_CAVE_Y - 24) continue;

            double sPortal = 12.0;
            for (int spProbe = 4; spProbe <= 28; spProbe += 2) {
                if (MacroErosion.finalHeight(hx + spProbe * ux, hz + spProbe * uz) >= entryY + 8.0) {
                    sPortal = spProbe;
                    break;
                }
            }
            int sStart = (int) Math.ceil(sPortal) + 8;
            int sEnd = (int) Math.ceil(sPortal) + 44;
            double sMax = sPortal + 20.0, ovSum = 0.0;
            int ovCnt = 0;
            for (int sProbe = sStart; sProbe <= sEnd; sProbe += 4) {
                double ov = MacroErosion.finalHeight(hx + sProbe * ux, hz + sProbe * uz) - entryY;
                if (sProbe >= sStart + 8 && ov < 9.5) break;
                sMax = sProbe;
                if (ov > 0.0) { ovSum += ov; ovCnt++; }
            }
            sMax = Math.max(sPortal + 20.0, Math.min(sPortal + 44.0, sMax));
            double ovAvg = ovCnt > 0 ? ovSum / ovCnt : 12.0;
            double ovFactor = sstep(10.0, 32.0, ovAvg);
            double hwHall = 6.5 + 2.5 * ovFactor;
            double hallPeakH = 10.0 + 5.0 * ovFactor;
            double galleryRW = 4.2 + 1.2 * ovFactor;
            double galleryArchH = 7.0 + 3.0 * ovFactor;

            double phase = 6.283185307179586 * hash01(seed, ixH, entryY, izH, 0xD47C4);
            int sideSign = hash01(seed, ixH, entryY, izH, 0xD47C5) < 0.5 ? 1 : -1;
            double sEntry = Math.min(sPortal + 18.0, sPortal + 0.55 * (sMax - sPortal));
            double wobEntry = 1.4 * Math.sin(sEntry * 0.20 + phase);
            double latEntry = wobEntry + sideSign * (hwHall * 0.65 + 2.0);
            double gx0 = hx + sEntry * ux + latEntry * nx;
            double gz0 = hz + sEntry * uz + latEntry * nz;
            int gy0 = entryY - (int) Math.round(1.5 * sstep(sPortal, sMax, sEntry));

            targetSearches++;
            double[] genTarget = findGeneralCaveTarget(seed, hx, hz, ux, uz, nx, nz, sideSign, sMax, hwHall, gx0, gz0, gy0, hardMinY, minBuildY);
            if (genTarget == null) break;

            double tx = genTarget[0], tyFloor = genTarget[1], tz = genTarget[2];
            double[][] nodes = buildDescendingGalleryNodes(gx0, gy0, gz0, tx, tyFloor, tz, sideSign, nx, nz, galleryArchH, hardMinY);
            double[] pxs = nodes[0], pys = nodes[1], pzs = nodes[2];

            double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
            double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
            double[] cS = {-6.0, sMax + 5.0};
            double[] cL = {-(hwHall + 5.0), hwHall + 5.0};
            for (double cs : cS) {
                for (double cl : cL) {
                    double cx = hx + cs * ux + cl * nx, cz = hz + cs * uz + cl * nz;
                    bMinX = Math.min(bMinX, cx); bMaxX = Math.max(bMaxX, cx);
                    bMinZ = Math.min(bMinZ, cz); bMaxZ = Math.max(bMaxZ, cz);
                }
            }
            int bMinY = entryY - 6, bMaxY = entryY + (int) Math.ceil(hallPeakH) + 5;
            double hwPortalEst = Math.min(5.2, Math.max(3.6, hwHall * 0.62));
            for (double cs = -4.0; cs <= sPortal; cs += 2.0) {
                double wobG = 1.4 * Math.sin(cs * 0.20 + phase);
                for (double cl = -hwPortalEst; cl <= hwPortalEst; cl += 2.0) {
                    double gxG = hx + cs * ux + (wobG + cl) * nx;
                    double gzG = hz + cs * uz + (wobG + cl) * nz;
                    bMaxY = Math.max(bMaxY, (int) Math.ceil(MacroErosion.finalHeight(gxG, gzG)) + 2);
                }
            }
            double gPad = galleryRW + 4.5;
            for (int k = 0; k < pxs.length; k++) {
                bMinX = Math.min(bMinX, pxs[k] - gPad);
                bMaxX = Math.max(bMaxX, pxs[k] + gPad);
                bMinZ = Math.min(bMinZ, pzs[k] - gPad);
                bMaxZ = Math.max(bMaxZ, pzs[k] + gPad);
                bMinY = Math.min(bMinY, (int) Math.floor(pys[k]) - 3);
                bMaxY = Math.max(bMaxY, (int) Math.ceil(pys[k]) + (int) Math.ceil(galleryArchH) + 4);
            }
            return new ResurgenceSpec(hx, hz, ux, uz, nx, nz, phase, entryY, sideSign,
                true, sMax, sPortal, 4.8, hwHall, hallPeakH, galleryRW, galleryArchH,
                bMinX, bMaxX, bMinZ, bMaxZ, Math.max(hardMinY, bMinY), Math.min(MAX_CAVE_Y, bMaxY),
                pxs, pys, pzs);
        }
        return null;
    }

    private static ResurgenceSpec resurgenceSpec(State st, long seed, double hx, double hz,
                                                 double dx0, double dz0, double lv0, double poolR, int minBuildY) {
        long qx = (long) Math.round(hx * 4.0), qz = (long) Math.round(hz * 4.0);
        long rk = com.wegener.util.HashKeys.of(qx, qz);
        ResurgenceSpec cached = st.resurgences.get(rk);
        if (cached != null) return cached == NO_RESURGENCE ? null : cached;

        Object lock = st.resLocks.computeIfAbsent(rk, __ -> new Object());
        synchronized (lock) {
            cached = st.resurgences.get(rk);
            if (cached != null) {
                st.resLocks.remove(rk, lock);
                return cached == NO_RESURGENCE ? null : cached;
            }
            ResurgenceSpec sp = buildResurgenceSpec(st, seed, hx, hz, dx0, dz0, lv0, poolR, minBuildY);
            if (st.resurgences.size() > 4096) st.resurgences.clear();
            ResurgenceSpec prev = st.resurgences.putIfAbsent(rk, sp != null ? sp : NO_RESURGENCE);
            ResurgenceSpec out = prev != null ? prev : sp;
            st.resLocks.remove(rk, lock);
            return out == NO_RESURGENCE ? null : out;
        }
    }

    private static final ResurgenceSpec NO_RESURGENCE = new ResurgenceSpec(
        0, 0, 0, 0, 0, 0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null, null);

    private static ResurgenceSpec buildResurgenceSpec(State st, long seed, double hx, double hz,
                                                      double dx0, double dz0, double lv0, double poolR, int minBuildY) {

        double ux = -dx0, uz = -dz0;
        double ul = Math.hypot(ux, uz);
        if (ul < 1e-9) { ux = 1.0; uz = 0.0; }
        else { ux /= ul; uz /= ul; }
        double nx = -uz, nz = ux;
        int waterY = (int) Math.ceil(lv0) - 1;
        int hardMinY = Math.max(MIN_Y, minBuildY + 4);
        if (waterY <= hardMinY + 6 || waterY >= MAX_CAVE_Y - 24) return null;

        int ixH = (int) Math.floor(hx), izH = (int) Math.floor(hz);
        double phase = 6.283185307179586 * hash01(seed, ixH, waterY, izH, 0x4A257);
        int sideSign = hash01(seed, ixH, waterY, izH, 0x4A258) < 0.5 ? 1 : -1;

        // 沿入山轴向定位真实入岩洞门点 sPortal（地表高度 >= waterY + 7.5），再向山内探测主伏流大厅进深 (sPortal + 20..60 格)
        double sPortal = 14.0;
        for (int spProbe = 4; spProbe <= 32; spProbe += 2) {
            double px = hx + spProbe * ux, pz = hz + spProbe * uz;
            if (MacroErosion.finalHeight(px, pz) >= waterY + 7.5) {
                sPortal = spProbe;
                break;
            }
        }
        int sStart = (int) Math.ceil(sPortal) + 10;
        int sEnd = (int) Math.ceil(sPortal) + 60;
        double sMax = sPortal + 20.0, ovSum = 0.0;
        int ovCnt = 0;
        for (int sProbe = sStart; sProbe <= sEnd; sProbe += 4) {
            double px = hx + sProbe * ux, pz = hz + sProbe * uz;
            double ov = MacroErosion.finalHeight(px, pz) - waterY;
            if (sProbe >= sStart + 12 && ov < 9.5) break;
            sMax = sProbe;
            if (ov > 0.0) { ovSum += ov; ovCnt++; }
        }
        sMax = Math.max(sPortal + 20.0, Math.min(sPortal + 60.0, sMax));
        double ovAvg = ovCnt > 0 ? ovSum / ovCnt : 12.0;
        double ovFactor = sstep(10.0, 34.0, ovAvg);
        double hwHall = 7.0 + 4.0 * ovFactor;
        double hallPeakH = 11.0 + 8.0 * ovFactor;
        double galleryRW = 4.2 + 1.4 * ovFactor;
        double galleryArchH = 7.0 + 4.0 * ovFactor;

        // 入口旁通溶道起端落在大厅侧岸干燥抬高阶地上
        double sEntry = Math.min(sPortal + 18.0, sPortal + 0.42 * (sMax - sPortal));
        double wobEntry = 1.4 * Math.sin(sEntry * 0.20 + phase);
        double latEntry = wobEntry + sideSign * (hwHall * 0.72 + 2.5);
        double gx0 = hx + sEntry * ux + latEntry * nx;
        double gz0 = hz + sEntry * uz + latEntry * nz;
        double gy0 = waterY + 1;

        // 沿 karstRiverNoise 零值梯度追踪 3 条方向射线寻找最近有效 DeepCaverns 暗河干廊（避开分区隔水墙与熔岩热区）
        double[][] rayStarts = {
            {hx + (sMax + 10.0) * ux, hz + (sMax + 10.0) * uz},
            {hx + (sEntry + 14.0) * ux + 40.0 * sideSign * nx, hz + (sEntry + 14.0) * uz + 40.0 * sideSign * nz},
            {hx + (sMax + 16.0) * ux + 32.0 * sideSign * nx, hz + (sMax + 16.0) * uz + 32.0 * sideSign * nz}
        };
        double bestDist2 = Double.MAX_VALUE;
        double tx = 0.0, tz = 0.0, tyFloor = gy0;
        boolean deepConnected = false;
        double[] vorRes = new double[4];

        for (double[] rs : rayStarts) {
            double sx = rs[0], sz = rs[1];
            for (int step = 0; step < 28; step++) {
                double f0 = karstRiverNoise(seed, sx, sz);
                double gFx = (karstRiverNoise(seed, sx + 2.0, sz) - karstRiverNoise(seed, sx - 2.0, sz)) / 4.0;
                double gFz = (karstRiverNoise(seed, sx, sz + 2.0) - karstRiverNoise(seed, sx, sz - 2.0)) / 4.0;
                double gl = Math.hypot(gFx, gFz);
                if (gl > 1e-5) {
                    double dEst = Math.abs(f0) / Math.max(0.0045, gl);
                    if (dEst <= 13.5) {
                        // 选在靠洞口一侧、距暗河中心线 ~7.4 格的干燥拱顶岸阶上（WATER HW=6.0, ARCH HW=10.0）
                        double invL = 1.0 / gl;
                        double nFx = gFx * invL, nFz = gFz * invL;
                        double cx0 = sx - (f0 / Math.max(0.0045, gl)) * nFx;
                        double cz0 = sz - (f0 / Math.max(0.0045, gl)) * nFz;
                        double sgnBank = ((gx0 - cx0) * nFx + (gz0 - cz0) * nFz) >= 0.0 ? 1.0 : -1.0;
                        double candX = cx0 + sgnBank * 7.4 * nFx;
                        double candZ = cz0 + sgnBank * 7.4 * nFz;
                        double distH = Math.hypot(candX - hx, candZ - hz);
                        double sC = (candX - hx) * ux + (candZ - hz) * uz;
                        double dLatC = Math.abs((candX - hx) * nx + (candZ - hz) * nz);
                        if (distH >= Math.max(46.0, sMax + 8.0) && distH <= 135.0
                                && (sC > sMax + 5.0 || dLatC > hwHall + 7.5)) {
                            double[] candRes = validateKarstTarget(st, seed, candX, candZ, hardMinY, (int) gy0, vorRes);
                            if (candRes != null) {
                                double dd2 = (candX - gx0) * (candX - gx0) + (candZ - gz0) * (candZ - gz0);
                                if (dd2 < bestDist2) {
                                    bestDist2 = dd2;
                                    tx = candX;
                                    tz = candZ;
                                    tyFloor = candRes[0];
                                    deepConnected = true;
                                }
                            }
                        }
                    }
                    double sgn = f0 >= 0.0 ? -1.0 : 1.0;
                    double ddx = sgn * gFx / gl;
                    double ddz = sgn * gFz / gl;
                    if (step < 4) {
                        ddx = 0.75 * ddx + 0.25 * ux;
                        ddz = 0.75 * ddz + 0.25 * uz;
                        double dl = Math.hypot(ddx, ddz);
                        if (dl > 1e-6) { ddx /= dl; ddz /= dl; }
                    }
                    sx += ddx * 3.8;
                    sz += ddz * 3.8;
                } else {
                    sx += ux * 3.8;
                    sz += uz * 3.8;
                }
            }
        }

        if (!deepConnected) {
            double[] genTarget = findGeneralCaveTarget(seed, hx, hz, ux, uz, nx, nz, sideSign, sMax, hwHall, gx0, gz0, (int) gy0, hardMinY, minBuildY);
            if (genTarget != null) {
                tx = genTarget[0];
                tyFloor = genTarget[1];
                tz = genTarget[2];
                deepConnected = true;
            }
        }

        double[] pxs, pys, pzs;
        if (deepConnected) {
            double[][] nodes = buildDescendingGalleryNodes(gx0, gy0, gz0, tx, tyFloor, tz, sideSign, nx, nz, galleryArchH, hardMinY);
            pxs = nodes[0];
            pys = nodes[1];
            pzs = nodes[2];
        } else {
            // 未命中深层暗河时延伸贴近潜水位之上的平缓/微升干溶道，防止无物理根据地下潜入潜水面下形成盲管
            int M = 16;
            pxs = new double[M + 1];
            pys = new double[M + 1];
            pzs = new double[M + 1];
            double gLen = 22.0 + 10.0 * ovFactor;
            double baseFloorY = Math.max((double) (waterY + 1), gy0);
            for (int k = 0; k <= M; k++) {
                double u = (double) k / M;
                double sG = sEntry + gLen * u;
                double latG = wobEntry + sideSign * ((hwHall * 0.72 + 2.5) + 4.0 * Math.sin(Math.PI * u));
                pxs[k] = hx + sG * ux + latG * nx;
                pzs[k] = hz + sG * uz + latG * nz;
                double fY = baseFloorY + 2.0 * u * ovFactor;
                double surfCap = MacroErosion.finalHeight(pxs[k], pzs[k]) - galleryArchH - 5.0;
                if (fY > surfCap) fY = surfCap;
                double minFloor = surfCap >= waterY + 1 ? Math.max(hardMinY + 2, waterY + 1) : hardMinY + 2;
                pys[k] = Math.max(minFloor, fY);
            }
        }

        double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
        double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
        double[] cS = {-4.0, sMax + 6.0};
        double[] cL = {-(hwHall + 8.0), hwHall + 8.0};
        for (double cs : cS) {
            for (double cl : cL) {
                double cx = hx + cs * ux + cl * nx, cz = hz + cs * uz + cl * nz;
                bMinX = Math.min(bMinX, cx); bMaxX = Math.max(bMaxX, cx);
                bMinZ = Math.min(bMinZ, cz); bMaxZ = Math.max(bMaxZ, cz);
            }
        }
        int bMinY = waterY - 12, bMaxY = waterY + (int) Math.ceil(hallPeakH) + 5;
        double hwPortalEst = Math.min(5.8, Math.max(3.6, poolR * 0.76));
        for (double cs = -2.0; cs <= sPortal; cs += 2.0) {
            double wobG = 1.4 * Math.sin(cs * 0.20 + phase);
            for (double cl = -hwPortalEst; cl <= hwPortalEst; cl += 2.0) {
                double gxG = hx + cs * ux + (wobG + cl) * nx;
                double gzG = hz + cs * uz + (wobG + cl) * nz;
                bMaxY = Math.max(bMaxY, (int) Math.ceil(MacroErosion.finalHeight(gxG, gzG)) + 2);
            }
        }
        double gPad = galleryRW + 4.5;
        for (int k = 0; k < pxs.length; k++) {
            bMinX = Math.min(bMinX, pxs[k] - gPad);
            bMaxX = Math.max(bMaxX, pxs[k] + gPad);
            bMinZ = Math.min(bMinZ, pzs[k] - gPad);
            bMaxZ = Math.max(bMaxZ, pzs[k] + gPad);
            bMinY = Math.min(bMinY, (int) Math.floor(pys[k]) - 3);
            bMaxY = Math.max(bMaxY, (int) Math.ceil(pys[k]) + (int) Math.ceil(galleryArchH) + 4);
        }

        return new ResurgenceSpec(hx, hz, ux, uz, nx, nz, phase, waterY, sideSign,
            deepConnected, sMax, sPortal, poolR, hwHall, hallPeakH, galleryRW, galleryArchH,
            bMinX, bMaxX, bMinZ, bMaxZ, Math.max(hardMinY, bMinY), Math.min(MAX_CAVE_Y, bMaxY),
            pxs, pys, pzs);
    }

    private static double[] validateKarstTarget(State st, long seed, double wx, double wz,
                                                int hardMinY, int gy0, double[] vorRes) {
        if (MacroTerrain.inActiveVolcanoCore(wx, wz)) return null;
        double[] g = Geology.at(wx, wz);
        double[] rg = Relief.geology(wx, wz);
        if (g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) return null;
        double surfH = MacroErosion.finalHeight(wx, wz);
        double precip = MacroClimate.precipitation(wx, wz);
        double kHydro = sstep(0.28, 0.44, g[Geology.CARBONATE]) * sstep(0.28, 0.42, precip) * sstep(72.0, 78.0, surfH);
        if (kHydro < 0.35) return null;

        double f0 = karstRiverNoise(seed, wx, wz);
        double gx = (karstRiverNoise(seed, wx + 2.0, wz) - karstRiverNoise(seed, wx - 2.0, wz)) / 4.0;
        double gz = (karstRiverNoise(seed, wx, wz + 2.0) - karstRiverNoise(seed, wx, wz - 2.0)) / 4.0;
        double kRivDist = sstep(-0.08, 0.22, grad2(seed ^ 0x41F4L, wx / 260.0, wz / 260.0) + 0.16);
        double dRiv = Math.abs(f0) / Math.max(0.0045, Math.hypot(gx, gz)) + (1.0 - kRivDist) * 40.0;
        if (dRiv > 8.8) return null;

        int ix0 = ((int) Math.floor(wx)) & ~15, iz0 = ((int) Math.floor(wz)) & ~15;
        double[][] kVor = collectKarstVoronoi(st, seed, ix0, iz0);
        evalKarstVoronoi(kVor, wx, wz, vorRes);
        int kWaterY = (int) Math.round(vorRes[0]);
        boolean atSeam = vorRes[3] > 0.5;
        if (atSeam || kWaterY < hardMinY + 14) return null;

        double minS = surfH;
        minS = Math.min(minS, MacroErosion.finalHeight(wx + 4.0, wz));
        minS = Math.min(minS, MacroErosion.finalHeight(wx - 4.0, wz));
        minS = Math.min(minS, MacroErosion.finalHeight(wx, wz + 4.0));
        minS = Math.min(minS, MacroErosion.finalHeight(wx, wz - 4.0));
        if (minS < kWaterY + 20.0 || surfH - SURFACE_SHIELD < kWaterY + 10.0) return null;
        if (gy0 - kWaterY < 8) return null;
        return new double[]{kWaterY, dRiv};
    }

    private static double[][] buildDescendingGalleryNodes(double gx0, double gy0, double gz0,
                                                          double tx, double tyFloor, double tz,
                                                          int sideSign, double nx, double nz,
                                                          double galleryArchH, int hardMinY) {
        int M = 56;
        double[] pxs = new double[M + 1];
        double[] pys = new double[M + 1];
        double[] pzs = new double[M + 1];
        double dxT = tx - gx0, dzT = tz - gz0;
        double dXZ = Math.hypot(dxT, dzT);
        double dY = gy0 - tyFloor;
        double loopR = Math.min(20.0, Math.max(7.0, (dY * 1.55 - dXZ) * 0.65));
        double phi0 = Math.atan2(sideSign * nz, sideSign * nx);
        double[] arc = new double[M + 1];
        for (int k = 0; k <= M; k++) {
            double u = (double) k / M;
            double env = Math.sin(Math.PI * u);
            env = env * env;
            double theta = phi0 + (u - 0.5) * (Math.PI * 0.70) * sideSign;
            double rx = gx0 + dxT * u + env * loopR * Math.cos(theta);
            double rz = gz0 + dzT * u + env * loopR * Math.sin(theta);
            pxs[k] = rx;
            pzs[k] = rz;
            if (k > 0) arc[k] = arc[k - 1] + Math.hypot(pxs[k] - pxs[k - 1], pzs[k] - pzs[k - 1]);
        }
        double totA = Math.max(1.0, arc[M]);
        for (int k = 0; k <= M; k++) {
            double aFrac = arc[k] / totA;
            double fY = gy0 + (tyFloor - gy0) * aFrac;
            double surfCap = MacroErosion.finalHeight(pxs[k], pzs[k]) - galleryArchH - 5.0;
            if (k >= 2 && k <= M - 4 && fY > surfCap) {
                double capW = sstep(1.5, 8.0, k);
                double capped = Math.max(tyFloor, surfCap);
                fY = fY - (fY - capped) * capW;
            }
            pys[k] = Math.max(hardMinY + 2, fY);
        }
        return new double[][]{pxs, pys, pzs};
    }

    private static boolean isOpenCaveNoise(long seed, double x, int y, double z, int hardMinY,
                                           double carb, double sed, double deep, double caveMask,
                                           double carbThr, double sedThr, double spagLimit, double noodLimit) {
        double botAtten = sstep(hardMinY - 1.0, hardMinY + 9.0, y);
        double c0 = fbm3(seed ^ 0xC4E35EL, x, y, z, 108.0, 40.0, 48.0, 22.0, 0.45);
        double deepLift = deep > 0.0 ? 0.15 * Math.exp(-Math.pow((y + 34.0) / 20.0, 2.0)) : 0.0;
        double sedBonus = 0.03 * sed * (y < 28.0 ? 1.0 : 0.0);
        double ch = (c0 * 1.25 + 0.004 * carb + sedBonus + deepLift) * botAtten * caveMask;
        double sa = fbm3(seed ^ 0x5A6A1L, x, y, z, 76.0, 34.0, 34.0, 18.0, 0.35);
        double sb = fbm3(seed ^ 0x5A6B2L, x, y, z, 76.0, 34.0, 34.0, 18.0, 0.35);
        double na = grad3(seed ^ 0x400D1L, x / 42.0, y / 22.0, z / 42.0);
        double nb = grad3(seed ^ 0x400D2L, x / 42.0, y / 22.0, z / 42.0);
        boolean isCheese = ((carb > 0.15 || (deep > 0.3 && y < -10)) && ch > carbThr)
            || (sed > 0.36 && y >= -12 && y <= 24 && ch > sedThr);
        return isCheese || (sa * sa + sb * sb) < spagLimit || (na * na + nb * nb) < noodLimit;
    }

    /**
     * 当 3 条喀斯特暗河搜索射线均未命中暗河走廊（或为干燥喀斯特洞口）时，沿进深方向扇形扫描周围山体下的
     * 常规 {@code DeepCaverns} 干洞（cheese/spaghetti/noodle），先用 3D 连续噪声验证净空再做小样本区块确认。
     */
    private static double[] findGeneralCaveTarget(long seed, double hx, double hz, double ux, double uz,
                                                  double nx, double nz, int sideSign, double sMax, double hwHall,
                                                  double gx0, double gz0, int gy0, int hardMinY, int minBuildY) {
        double baseAng = Math.atan2(uz, ux);
        double[] angOffsets = {
            0.35 * sideSign, 0.0, 0.75 * sideSign, -0.35 * sideSign,
            1.15 * sideSign, -0.75 * sideSign, 1.50 * sideSign, -1.15 * sideSign
        };
        double minPortalClearDist = Math.max(46.0, sMax + 8.0);
        long checkedChunks = 0L;
        java.util.HashSet<Long> seenChunks = new java.util.HashSet<>(8);

        for (double r = 48.0; r <= 108.0; r += 20.0) {
            for (double dAng : angOffsets) {
                double ang = baseAng + dAng;
                double cx = gx0 + r * Math.cos(ang);
                double cz = gz0 + r * Math.sin(ang);
                double distH = Math.hypot(cx - hx, cz - hz);
                if (distH < minPortalClearDist || distH > 132.0) continue;
                double sPt = (cx - hx) * ux + (cz - hz) * uz;
                double dLatPt = Math.abs((cx - hx) * nx + (cz - hz) * nz);
                if (sPt <= sMax + 5.0 && dLatPt <= hwHall + 7.5) continue;
                if (MacroTerrain.inActiveVolcanoCore(cx, cz, 24.0)) continue;

                double[] g = Geology.at(cx, cz);
                double[] rg = Relief.geology(cx, cz);
                if (g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) continue;

                double surfH = MacroErosion.finalHeight(cx, cz);
                if (surfH < 72.0) continue;
                int wx = (int) Math.floor(cx);
                int wz = (int) Math.floor(cz);
                if (WaterFill.top(wx, wz) != WaterFill.NONE || WaterFill.lavaTop(wx, wz) != WaterFill.NONE) continue;
                if (!Double.isNaN(MacroHydro.waterLevel(cx, cz)) || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) continue;

                double carb = sstep(0.28, 0.60, g[Geology.CARBONATE]);
                double sed = sstep(0.20, 0.65, g[Geology.SED]);
                double basement = sstep(0.35, 0.78, g[Geology.BASEMENT]);
                double uplift = sstep(42.0, 95.0, g[Geology.U]);
                double tect = Math.max(uplift, Math.max(sstep(1.4, 5.0, rg[7]), sstep(0.22, 0.58, g[Geology.SUTURE])));
                double deep = MacroClimate.caveSpecForHeight(cx, cz, surfH)[2] >= -1 ? 1.0 : 0.0;
                double caveMask = sstep(55.0, 66.0, surfH);
                double carbThr = 0.66 - 0.01 * carb;
                double sedThr = 0.64 - 0.05 * sed;
                double shieldCalm = basement * (1.0 - Math.max(carb, tect));
                double lithScale = 1.0 - 0.68 * shieldCalm;
                double spagLimit = caveMask * 0.0102 * (1.0 + 0.14 * carb) * lithScale;
                double noodLimit = caveMask * 0.0046 * (1.0 + 0.10 * carb) * lithScale;

                int yHi = Math.min(gy0 - 10, (int) Math.floor(surfH) - SURFACE_SHIELD - 8);
                int yLo = Math.max(hardMinY + 12, gy0 - 54);
                boolean noiseHit = false;
                for (int y = yHi; y >= yLo; y -= 5) {
                    if (isOpenCaveNoise(seed, cx, y, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)
                            && isOpenCaveNoise(seed, cx, y + 2, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)
                            && isOpenCaveNoise(seed, cx, y + 4, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) {
                        int horiz = 0;
                        if (isOpenCaveNoise(seed, cx + 2.0, y + 2, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx - 2.0, y + 2, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx, y + 2, cz + 2.0, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx, y + 2, cz - 2.0, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (horiz >= 2) {
                            noiseHit = true;
                            break;
                        }
                    }
                }
                if (!noiseHit) continue;

                int x0c = Math.floorDiv(wx, 16) << 4;
                int z0c = Math.floorDiv(wz, 16) << 4;
                long cKey = com.wegener.util.HashKeys.of(x0c >> 4, z0c >> 4);
                if (!seenChunks.add(cKey)) continue;
                if (++checkedChunks > 1L) return null;

                double[][] chGrid = new double[5][5];
                for (int gz = 0; gz < 5; gz++) {
                    for (int gx = 0; gx < 5; gx++) {
                        chGrid[gx][gz] = MacroErosion.finalHeight(x0c + (gx << 2), z0c + (gz << 2));
                    }
                }
                int[] sf = new int[256];
                for (int clz = 0; clz < 16; clz++) {
                    int gz = clz >> 2;
                    double fz = (clz & 3) * 0.25;
                    for (int clx = 0; clx < 16; clx++) {
                        int gx = clx >> 2;
                        double fx = (clx & 3) * 0.25;
                        sf[(clz << 4) | clx] = (int) Math.floor(bilerp(chGrid, gx, gz, fx, fz));
                    }
                }
                ChunkPlan plan = evaluateChunkActions(seed, x0c, z0c, sf, minBuildY);
                if (plan == null) continue;

                double bestScore = Double.POSITIVE_INFINITY;
                double[] best = null;
                for (int clz = 2; clz <= 13; clz++) {
                    int cwz = z0c + clz;
                    for (int clx = 2; clx <= 13; clx++) {
                        int cwx = x0c + clx;
                        double dCandH = Math.hypot(cwx - hx, cwz - hz);
                        if (dCandH < minPortalClearDist || dCandH > 132.0) continue;
                        double sC = (cwx - hx) * ux + (cwz - hz) * uz;
                        double dLatC = Math.abs((cwx - hx) * nx + (cwz - hz) * nz);
                        if (sC <= sMax + 5.0 && dLatC <= hwHall + 7.5) continue;
                        double dXZ = Math.hypot(cwx - gx0, cwz - gz0);
                        int scanTop = Math.min(plan.maxY - 4, gy0 - 10);
                        int scanBot = Math.max(plan.minY + 4, gy0 - 54);
                        for (int y = scanTop; y >= scanBot; y--) {
                            if (plan.actionAt(clx, y, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 2, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 3, clz) != ACT_AIR) {
                                continue;
                            }
                            if (plan.actionAt(clx - 1, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx + 1, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz - 1) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz + 1) != ACT_AIR) {
                                continue;
                            }
                            int airCount = 0;
                            boolean nearFluidOrSeal = false;
                            for (int dy = -2; dy <= 3 && !nearFluidOrSeal; dy++) {
                                for (int dzN = -2; dzN <= 2 && !nearFluidOrSeal; dzN++) {
                                    for (int dxN = -2; dxN <= 2; dxN++) {
                                        byte a = plan.actionAt(clx + dxN, y + dy, clz + dzN);
                                        if (a == ACT_WATER || a == ACT_LAVA || a == ACT_SEAL || a == ACT_KARST_SEAL) {
                                            nearFluidOrSeal = true;
                                            break;
                                        }
                                        if (dy >= 0 && a == ACT_AIR) airCount++;
                                    }
                                }
                            }
                            if (nearFluidOrSeal || airCount < 18) continue;
                            int dY = gy0 - (y - 1);
                            if (dY < 9 || dXZ < dY * 0.85) continue;
                            double score = dXZ + 1.5 * Math.abs(dY - 22.0);
                            if (score < bestScore) {
                                bestScore = score;
                                best = new double[]{cwx + 0.5, (double) (y - 1), cwz + 0.5};
                            }
                        }
                    }
                }
                if (best != null) return best;
            }
        }
        return null;
    }

    private static void stampResurgenceSpec(ChunkPlan plan, ResurgenceSpec sp, int[] surfFloor, double poolR, int hardMin, int hardMax) {
        int x0 = plan.x0, z0 = plan.z0;
        double sMax = sp.sMax;
        int waterY = sp.waterY;
        double[] gx = sp.gx, gy = sp.gy, gz = sp.gz;
        int mPts = gx.length - 1;
        long colSeed = com.wegener.util.HashKeys.of((int) Math.round(sp.hx), (int) Math.round(sp.hz)) ^ waterY;
        double sPortal = sp.sPortal;
        double hwPortal = Math.min(5.8, Math.max(3.6, poolR * 0.76));
        double sTaper0 = Math.max(sPortal + 8.0, sMax - 8.0);
        double sEntry = Math.min(sPortal + 18.0, sPortal + 0.42 * (sMax - sPortal));

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseOff = colIdx * plan.ySpan;

                // 1) 入口承压涌水大厅 + 石封保护壳 + 钟乳石/石笋连柱 + 侧高干燥踏步台
                double dxH = wx - sp.hx, dzH = wz - sp.hz;
                double s = dxH * sp.ux + dzH * sp.uz;
                double latRaw = dxH * sp.nx + dzH * sp.nz;
                double sLat = latRaw - 1.4 * Math.sin(s * 0.20 + sp.phase);
                double dLat = Math.abs(sLat);
                boolean nearPortal = s >= -3.0 && s <= sMax + 4.0 && dLat <= sp.hwHall + 6.5;

                boolean lockedSealOrWater = false;
                if (nearPortal) {
                    double hw = s < sPortal
                        ? hwPortal
                        : s <= sTaper0
                            ? hwPortal + (sp.hwHall - hwPortal) * sstep(sPortal, Math.min(sPortal + 16.0, sTaper0), s)
                            : s <= sMax
                                ? sp.hwHall * Math.sqrt(Math.max(0.0, 1.0 - Math.pow((s - sTaper0) / Math.max(4.0, sMax - sTaper0), 2.0)))
                                : 0.0;
                    if (s < 3.0) hw = Math.min(hw, Math.max(3.8, poolR));
                    double signedSide = sLat * sp.sideSign;
                    boolean inPool = s <= sMax && dLat <= hw;
                    double stepMid = sPortal + 0.65 * (sEntry - sPortal);
                    boolean inStepOut = !inPool && s >= sPortal && s < stepMid && signedSide > hw && signedSide <= hw + 3.6;
                    boolean inStepUp = !inPool && s >= stepMid && s <= Math.min(sMax - 4.0, sEntry + 5.0)
                        && signedSide > hw && signedSide <= hw + 4.8;
                    int poolFloor = waterY - 3 - (int) Math.round(4.0 * sstep(2.0, sPortal + 10.0, s));
                    int archPeak = waterY + 6 + (int) Math.round((sp.hallPeakH - 6.0) * sstep(sPortal, sPortal + 12.0, s) * (1.0 - sstep(sMax - 9.0, sMax, s)));
                    boolean openMouth = s < sPortal || (s <= sEntry + 5.5 && sTop < waterY + 5);
                    int ceilCap;
                    if (openMouth) {
                        ceilCap = Math.min(hardMax, sTop);
                    } else {
                        int thickCap = s < sPortal + 3.0 ? (sTop - 3) : (sTop - 4);
                        ceilCap = Math.min(hardMax, Math.min(sTop - 3, Math.max(waterY + 3, thickCap)));
                    }
                    double casingLat = s > sTaper0 ? sp.hwHall + 3.5 : hw + 3.5;

                    if (inPool) {
                        double latFrac = hw > 0.1 ? Math.min(1.0, dLat / hw) : 1.0;
                        int archTop = openMouth
                            ? Math.min(hardMax, sTop)
                            : Math.min(ceilCap, waterY + 1 + (int) Math.round((archPeak - (waterY + 1)) * (1.0 - latFrac * latFrac)));
                        if (s >= sPortal && s <= Math.min(sMax - 4.0, sEntry + 5.0) && signedSide > 0.0) {
                            archTop = Math.max(archTop, Math.min(ceilCap, waterY + 2));
                        }
                        int sealBot = Math.max(hardMin, poolFloor - 2);
                        for (int y = sealBot; y <= Math.min(sTop - 1, poolFloor); y++) {
                            plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                        }
                        boolean isPillar = s >= sPortal + 10.0 && s <= sMax - 10.0 && dLat >= 0.48 * hw && dLat <= 0.86 * hw
                            && grad2(colSeed ^ 0xC010L, wx / 10.5, wz / 10.5) > 0.56;
                        if (isPillar && sTop >= waterY + 7) {
                            for (int y = Math.max(hardMin, poolFloor + 1); y <= Math.min(hardMax, Math.min(sTop - 1, archTop + 1)); y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_KARST_WALL;
                            }
                        } else {
                            if (s >= 0.0) {
                                int wTop = Math.min(hardMax, waterY);
                                if (s < sPortal + 5.0 || sTop < waterY + 7) {
                                    final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                                    for (int[] d : dirs4) {
                                        int nwx = wx + d[0], nwz = wz + d[1];
                                        int nWt = WaterFill.top(nwx, nwz);
                                        if (nWt < waterY) {
                                            double nFh = MacroErosion.finalHeight(nwx, nwz);
                                            int drySafeCap = (int) Math.ceil(nFh) - 1;
                                            if (nWt != WaterFill.NONE && drySafeCap < nWt) drySafeCap = nWt;
                                            if (drySafeCap < wTop) wTop = drySafeCap;
                                        }
                                    }
                                }
                                int wMaxY = Math.min(hardMax, Math.min(sTop, waterY));
                                for (int y = Math.max(hardMin, poolFloor + 1); y <= wMaxY; y++) {
                                    plan.actions[baseOff + (y - hardMin)] = (y <= wTop) ? ACT_WATER : ACT_KARST_SEAL;
                                }
                            }
                            for (int y = Math.max(hardMin, waterY + 1); y <= archTop; y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_AIR;
                            }
                            if (s >= sPortal) {
                                for (int y = Math.max(hardMin, archTop + 1); y <= Math.min(hardMax, Math.min(sTop - 1, archTop + 2)); y++) {
                                    plan.actions[baseOff + (y - hardMin)] = ACT_KARST_WALL;
                                }
                            }
                        }
                        lockedSealOrWater = true;
                    } else if (inStepOut || inStepUp) {
                        int shelfFloor = (inStepUp && ceilCap >= waterY + 3) ? (waterY + 1) : waterY;
                        int shelfAirTop = Math.min(ceilCap, shelfFloor + 5);
                        int sealBot = Math.max(hardMin, poolFloor - 2);
                        for (int y = sealBot; y <= Math.min(sTop - 1, shelfFloor); y++) {
                            plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                        }
                        for (int y = Math.max(hardMin, shelfFloor + 1); y <= shelfAirTop; y++) {
                            plan.actions[baseOff + (y - hardMin)] = ACT_AIR;
                        }
                        if (s >= sPortal) {
                            for (int y = Math.max(hardMin, shelfAirTop + 1); y <= Math.min(hardMax, Math.min(sTop - 1, shelfAirTop + 2)); y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_KARST_WALL;
                            }
                        }
                        lockedSealOrWater = (dLat <= hw + 1.4);
                    } else if (s >= -1.0 && s <= sMax + 4.0 && dLat <= casingLat) {
                        int sealBot = Math.max(hardMin, poolFloor - 2);
                        int sealTop = Math.min(hardMax, Math.min(sTop, waterY));
                        for (int y = sealBot; y <= sealTop; y++) {
                            plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                        }
                        if (s >= sPortal) {
                            int wallTop = Math.min(hardMax, Math.min(sTop - 1, archPeak + 2));
                            for (int y = Math.max(hardMin, sealTop + 1); y <= wallTop; y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_KARST_WALL;
                            }
                        }
                        lockedSealOrWater = (dLat <= (s > sTaper0 ? sp.hwHall : hw) + 1.4);
                    }
                }

                // 2) 斜降伴生干燥大溶道
                stampGalleryCurve(plan, sp, colIdx, sTop, wx, wz, hardMin, hardMax,
                    lockedSealOrWater, waterY - 10, waterY, 0.04, 0.92);
            }
        }
    }

    private static void stampDryKarstSpec(ChunkPlan plan, ResurgenceSpec sp, int[] surfFloor, int hardMin, int hardMax) {
        int x0 = plan.x0, z0 = plan.z0;
        double sMax = sp.sMax;
        int entryY = sp.waterY;
        long colSeed = com.wegener.util.HashKeys.of((int) Math.round(sp.hx), (int) Math.round(sp.hz)) ^ entryY;
        double sPortal = sp.sPortal;
        double hwPortal = Math.min(5.2, Math.max(3.6, sp.hwHall * 0.62));
        double sTaper0 = Math.max(sPortal + 8.0, sMax - 8.0);

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseOff = colIdx * plan.ySpan;

                double dxH = wx - sp.hx, dzH = wz - sp.hz;
                double s = dxH * sp.ux + dzH * sp.uz;
                double latRaw = dxH * sp.nx + dzH * sp.nz;
                double sLat = latRaw - 1.4 * Math.sin(s * 0.20 + sp.phase);
                double dLat = Math.abs(sLat);
                boolean nearPortal = s >= -5.0 && s <= sMax + 4.0 && dLat <= sp.hwHall + 5.0;

                boolean lockedFloor = false;
                int floorLockY = entryY;
                if (nearPortal) {
                    double hw = s < sPortal
                        ? hwPortal
                        : s <= sTaper0
                            ? hwPortal + (sp.hwHall - hwPortal) * sstep(sPortal, Math.min(sPortal + 14.0, sTaper0), s)
                            : s <= sMax
                                ? sp.hwHall * Math.sqrt(Math.max(0.0, 1.0 - Math.pow((s - sTaper0) / Math.max(4.0, sMax - sTaper0), 2.0)))
                                : 0.0;
                    boolean inHall = s <= sMax && dLat <= hw;
                    int floorY = entryY - (int) Math.round(1.5 * sstep(sPortal, sMax, Math.max(sPortal, s)));
                    floorLockY = floorY;
                    int archPeak = floorY + 7 + (int) Math.round((sp.hallPeakH - 7.0)
                        * sstep(sPortal - 2.0, sPortal + 10.0, s) * (1.0 - sstep(sMax - 8.0, sMax, s)));
                    double casingLat = s > sTaper0 ? sp.hwHall + 3.0 : hw + 3.0;

                    if (inHall) {
                        double latFrac = hw > 0.1 ? Math.min(1.0, dLat / hw) : 1.0;
                        int archTop = s < sPortal
                            ? Math.min(hardMax, sTop)
                            : Math.min(hardMax, Math.min(sTop - 4, floorY + 1 + (int) Math.round((archPeak - (floorY + 1)) * (1.0 - latFrac * latFrac))));
                        if (s < sPortal) {
                            if (WaterFill.top(wx, wz) == WaterFill.NONE
                                    && Double.isNaN(MacroHydro.waterLevel(wx, wz))
                                    && Double.isNaN(MacroHydro.lakeWaterLevel(wx, wz))) {
                                for (int y = Math.max(hardMin, floorY - 2); y <= Math.min(sTop, floorY); y++) {
                                    plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                                }
                                for (int y = Math.max(hardMin, floorY + 1); y <= archTop; y++) {
                                    plan.actions[baseOff + (y - hardMin)] = ACT_AIR;
                                }
                                lockedFloor = true;
                            }
                        } else if (archTop > floorY + 1) {
                            for (int y = Math.max(hardMin, floorY - 2); y <= Math.min(sTop - 1, floorY); y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                            }
                            boolean isPillar = s >= sPortal + 9.0 && s <= sMax - 7.0 && dLat >= 0.48 * hw && dLat <= 0.85 * hw
                                && grad2(colSeed ^ 0xD4710L, wx / 10.5, wz / 10.5) > 0.56;
                            if (isPillar && sTop >= floorY + 6) {
                                for (int y = Math.max(hardMin, floorY + 1); y <= Math.min(hardMax, Math.min(sTop - 1, archTop + 1)); y++) {
                                    plan.actions[baseOff + (y - hardMin)] = ACT_KARST_WALL;
                                }
                            } else {
                                for (int y = Math.max(hardMin, floorY + 1); y <= archTop; y++) {
                                    plan.actions[baseOff + (y - hardMin)] = ACT_AIR;
                                }
                                for (int y = Math.max(hardMin, archTop + 1); y <= Math.min(hardMax, Math.min(sTop - 1, archTop + 2)); y++) {
                                    plan.actions[baseOff + (y - hardMin)] = ACT_KARST_WALL;
                                }
                            }
                            lockedFloor = true;
                        }
                    } else if (s >= sPortal && s <= sMax + 4.0 && dLat <= casingLat) {
                        int sealBot = Math.max(hardMin, floorY - 2);
                        int wallTop = Math.min(hardMax, Math.min(sTop - 1, archPeak + 2));
                        for (int y = sealBot; y <= wallTop; y++) {
                            plan.actions[baseOff + (y - hardMin)] = (y <= floorY) ? ACT_KARST_SEAL : ACT_KARST_WALL;
                        }
                    }
                }

                // 2) 斜降干燥钟乳大溶道（topOpen=0.08 直通前厅，endOpen=0.90 直通 DeepCaverns）
                stampGalleryCurve(plan, sp, colIdx, sTop, wx, wz, hardMin, hardMax,
                    lockedFloor, floorLockY - 4, floorLockY, 0.08, 0.90);
            }
        }
    }

    private static void stampGalleryCurve(ChunkPlan plan, ResurgenceSpec sp, int colIdx, int sTop, int wx, int wz,
                                          int hardMin, int hardMax, boolean lockMask, int lockLoY, int lockHiY,
                                          double topOpenU, double endOpenU) {
        double[] gx = sp.gx, gy = sp.gy, gz = sp.gz;
        int mPts = gx.length - 1;
        int baseOff = colIdx * plan.ySpan;
        double rW = sp.galleryRW;
        double maxR2 = (rW + 2.2) * (rW + 2.2);

        final int MAX_TURNS = 4;
        double[] cD2 = new double[MAX_TURNS];
        double[] cFY = new double[MAX_TURNS];
        double[] cU = new double[MAX_TURNS];
        int turnCnt = 0;

        for (int k = 0; k < mPts; k++) {
            double ax = gx[k], az = gz[k], ex = gx[k + 1] - ax, ez = gz[k + 1] - az;
            double l2 = ex * ex + ez * ez;
            double t = l2 <= 1e-9 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) / l2));
            double px = ax + ex * t - wx, pz = az + ez * t - wz;
            double d2 = px * px + pz * pz;
            if (d2 > maxR2) continue;
            double fy = gy[k] + (gy[k + 1] - gy[k]) * t;
            double u = (k + t) / mPts;
            int match = -1;
            for (int ti = 0; ti < turnCnt; ti++) {
                if (Math.abs(cFY[ti] - fy) < 7.0) {
                    match = ti;
                    break;
                }
            }
            if (match >= 0) {
                if (d2 < cD2[match]) {
                    cD2[match] = d2;
                    cFY[match] = fy;
                    cU[match] = u;
                }
            } else if (turnCnt < MAX_TURNS) {
                cD2[turnCnt] = d2;
                cFY[turnCnt] = fy;
                cU[turnCnt] = u;
                turnCnt++;
            } else {
                int worst = 0;
                for (int ti = 1; ti < MAX_TURNS; ti++) {
                    if (cD2[ti] > cD2[worst]) worst = ti;
                }
                if (d2 < cD2[worst]) {
                    cD2[worst] = d2;
                    cFY[worst] = fy;
                    cU[worst] = u;
                }
            }
        }
        if (turnCnt == 0) return;

        int botCap = (int) Math.round(gy[mPts]);
        int[] tWallBot = new int[turnCnt];
        int[] tWallTop = new int[turnCnt];
        int[] tFloorTop = new int[turnCnt];
        int[] tArchAirTop = new int[turnCnt];
        double[] tDXZ = new double[turnCnt];
        boolean[] tOpen = new boolean[turnCnt];

        for (int ti = 0; ti < turnCnt; ti++) {
            double dXZ = Math.sqrt(cD2[ti]);
            double bestFY = cFY[ti];
            double bestU = cU[ti];
            int fY = (int) Math.round(bestFY);
            int floorTop = sp.deepConnected
                ? Math.max(hardMin + 1, Math.max(botCap, fY))
                : Math.max(hardMin + 1, fY);
            if (bestU < 0.18 && sTop <= floorTop + 5 && floorTop > botCap + 1) {
                floorTop = Math.max(hardMin + 1, Math.max(botCap, sTop - 5));
            }
            boolean openSky = bestU < 0.18 && sTop <= lockHiY + 4 && sTop > lockHiY + 1;
            int surfCap = openSky ? sTop : (bestU < 0.18 ? (sTop - 3) : (sTop - 4));
            double latRatio = Math.min(1.0, dXZ / rW);
            int archAirTop = openSky
                ? Math.min(hardMax, sTop)
                : Math.min(hardMax, Math.min(surfCap,
                    floorTop + 1 + (int) Math.round(sp.galleryArchH * Math.sqrt(Math.max(0.0, 1.0 - latRatio * latRatio)))));
            tDXZ[ti] = dXZ;
            tFloorTop[ti] = floorTop;
            tArchAirTop[ti] = archAirTop;
            tWallBot[ti] = Math.max(hardMin, floorTop - 1);
            tWallTop[ti] = Math.min(hardMax, Math.min(sTop - 1, archAirTop + 2));
            tOpen[ti] = openSky || (bestU > endOpenU && sp.deepConnected) || (bestU < topOpenU);
        }

        for (int ti = 0; ti < turnCnt; ti++) {
            int wallBot = tWallBot[ti], wallTop = tWallTop[ti], floorTop = tFloorTop[ti];
            double dXZ = tDXZ[ti];
            boolean open = tOpen[ti];
            for (int y = wallBot; y <= wallTop; y++) {
                int off = baseOff + (y - hardMin);
                byte curAct = plan.actions[off];
                if (curAct != ACT_KEEP) continue;
                if (lockMask && y >= lockLoY && y <= lockHiY) continue;
                if (!open) {
                    plan.actions[off] = (y <= floorTop) ? ACT_KARST_SEAL : ACT_KARST_WALL;
                } else if (dXZ >= rW && y <= floorTop + 1) {
                    plan.actions[off] = ACT_KARST_SEAL;
                }
            }
        }

        for (int ti = 0; ti < turnCnt; ti++) {
            double dXZ = tDXZ[ti];
            if (dXZ >= rW) continue;
            int floorTop = tFloorTop[ti], archAirTop = tArchAirTop[ti];
            int airLo = Math.max(hardMin, floorTop + 1);
            int airHi = Math.min(hardMax, archAirTop);
            for (int y = airLo; y <= airHi; y++) {
                int off = baseOff + (y - hardMin);
                byte curAct = plan.actions[off];
                if (lockMask && (curAct == ACT_WATER || curAct == ACT_KARST_SEAL)) continue;
                if (lockMask && y >= lockLoY && y <= lockHiY) continue;
                plan.actions[off] = ACT_AIR;
            }
        }
    }

    /** 只读出生点地下空洞/天坑/溶洞穿口净空判定（不改任何洞穴雕刻逻辑，供 {@link WegenerSpawn} 共用）。 */
    public static boolean isSpawnSafe(long seed, int x, int z) {
        int x0 = x & ~15, z0 = z & ~15;
        double[] sinkhole = findKarstSinkhole(seed, x0, z0);
        if (sinkhole != null && Math.hypot(x - sinkhole[0], z - sinkhole[1]) <= sinkhole[2] + 3.0) {
            return false;
        }
        int[] surfFloor = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                surfFloor[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, wz)) - 1;
            }
        }
        int lx = x - x0, lz = z - z0;
        if (hasSurfaceBreach(evaluateChunkActions(seed, x0, z0, surfFloor, -64), surfFloor, lx, lz)) {
            return false;
        }
        if (hasSurfaceBreach(evaluateKarstResurgences(seed, x0, z0, surfFloor, -64), surfFloor, lx, lz)) {
            return false;
        }
        return !hasSurfaceBreach(evaluateDryKarstCaves(seed, x0, z0, surfFloor, -64), surfFloor, lx, lz);
    }

    private static boolean hasSurfaceBreach(ChunkPlan plan, int[] surfFloor, int lx, int lz) {
        if (plan == null || plan.ySpan <= 0) return false;
        int zMin = Math.max(0, lz - 2), zMax = Math.min(15, lz + 2);
        int xMin = Math.max(0, lx - 2), xMax = Math.min(15, lx + 2);
        for (int nlz = zMin; nlz <= zMax; nlz++) {
            for (int nlx = xMin; nlx <= xMax; nlx++) {
                int colIdx = (nlz << 4) | nlx;
                int sTop = surfFloor[colIdx];
                int yLo = Math.max(plan.minY, sTop - 6);
                int yHi = Math.min(plan.minY + plan.ySpan - 1, sTop);
                int baseOff = colIdx * plan.ySpan;
                for (int y = yLo; y <= yHi; y++) {
                    byte act = plan.actions[baseOff + (y - plan.minY)];
                    if (act == ACT_AIR || act == ACT_WATER || act == ACT_LAVA) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
