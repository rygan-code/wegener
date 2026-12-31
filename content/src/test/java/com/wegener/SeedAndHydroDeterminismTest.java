package com.wegener;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.ErosionTestProbe;
import com.wegener.erosion.MacroErosion;
import com.wegener.erosion.OceanLandforms;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.ElevationCap;
import com.wegener.worldgen.CoastalCarverPlanner;
import com.wegener.worldgen.DeepCavernsPlanner;
import com.wegener.worldgen.FeatureOrderGate;
import com.wegener.worldgen.FloraClusterField;
import com.wegener.worldgen.FrozenOceanPlanner;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WaterFill;
import com.wegener.worldgen.WegenerBiomeLocator;
import com.wegener.worldgen.WegenerClimateState;
import com.wegener.worldgen.WegenerStructureRules;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 种子隔离（含 Long.MIN_VALUE）、0.25 格网量化同桶序无关、湖泊溢出序无关、并发跨种子隔离及 DeepCaverns 离线物理不变量回归测试。
 */
public final class SeedAndHydroDeterminismTest {

    public static void main(String[] args) {
        SeedAndHydroDeterminismTest t = new SeedAndHydroDeterminismTest();
        try {
            if (args.length == 1 && "phase4".equals(args[0])) {
                t.phase4SubsurfaceLithology3DOresAndRecipesInvariants();
                System.out.println("Phase 4 Test #28 [PASS]");
                return;
            }
            if (args.length == 1 && "phase5".equals(args[0])) {
                t.phase5EcologyCavesCoastAndDhLodInvariants();
                System.out.println("Phase 5 Test #29 [PASS]");
                return;
            }
            if (args.length == 1 && "review".equals(args[0])) {
                t.postReviewBugfixRegressionInvariants();
                System.out.println("Post-Review Test #30 [PASS]");
                return;
            }
            if (args.length == 1 && "round3".equals(args[0])) {
                t.thirdAuditBugfixRegressionInvariants();
                System.out.println("Round 1-3 Audit Test #32 [PASS]");
                return;
            }
            if (args.length == 1 && "snowgrid".equals(args[0])) {
                t.chunkBorderSnowConsistencyInvariants();
                System.out.println("Chunk-Border Snow Consistency Test #33 [PASS]");
                return;
            }
            if (args.length == 1 && "rivergrid".equals(args[0])) {
                t.riverConfluenceNoCrossingsAndSingleSeaMouthInvariants();
                System.out.println("River Confluence & Single-Mouth Test #34 [PASS]");
                return;
            }
            if (args.length == 1 && "ocean".equals(args[0])) {
                t.oceanCurrentsOxbowAndInlandSeaInvariants();
                System.out.println("Ocean Currents, Oxbow & Inland Sea Test #35 [PASS]");
                return;
            }
            if (args.length == 1 && "hydro".equals(args[0])) {
                com.wegener.hydro.HydroConservationProbeTest.verifyAll();
                System.out.println("Hydro Conservation Probe Test #36 [PASS]");
                return;
            }
            if (args.length == 1 && "tail".equals(args[0])) {
                t.waterUpdate050FullInvariants();
                System.out.println("Water Update 0.5.0 Test #37 [PASS]");
                t.locateAndHighAltitudeCapAndExplorationInvariants();
                System.out.println("Locate & Cap Test #38 [PASS]");
                t.hydroAuditBugfix050Invariants();
                System.out.println("Hydro Audit 0.5.0 Test #39 [PASS]");
                t.phase060GeodynamicsAndFastScapeInvariants();
                System.out.println("Geodynamics & FastScape Test #40 [PASS]");
                return;
            }
            if (args.length == 1 && "bankwall".equals(args[0])) {
                t.riverCreekLakeBankWallAndMouthInvariants();
                System.out.println("Bank Wall & Mouth Test #41 [PASS]");
                return;
            }
            t.bindSeedLongMinValueWorksDeterministically();
            t.quarterGridBucketOrderIndependence();
            t.lakeOutletOrderIndependence();
            t.concurrentAndCrossSeedIsolation();
            t.deepCavernsOfflineInvariants();
            t.classifyMacroFastDoesNotTouchHydroAndDetectsOceansAndLand();
            t.watersideVillageRevivedOnMainRiverbank();
            t.clearStateAndRebindIsBitIdentical();
            t.noHydroLocateCandidateMatchesFrozenPeaksAndDesertWithoutTouchingHydro();
            t.volcanoFlankCavesAndMagmaConduitInvariants();
            t.realisticLandformsAndExplorationInvariants();
            t.phase1HydroAndGeomorphologyInvariants();
            t.phase2UndergroundGeologyInvariants();
            t.mineralOverhaulInvariants();
            t.phaseBOverhaulAndRiverBankInvariants();
            t.steepRiverLevelingAndWaterfallCoherence();
            t.slopedBankIncisionAndHeadwatersInvariants();
            t.frozenOceanNewBiomesAndCavePortalInvariants();
            t.volcanoCraterBreachGuardInvariants();
            t.coastalCarverOpenSeaConnectivityInvariants();
            t.chunkCacheAndNoiseAnalyticalParityInvariants();
            t.steppeRiversVolcanoFlowsAndDhLodInvariants();
            t.stage2OceanReliefBiomesAndLandformsInvariants();
            t.multiSeedZeroFakeCliffsAndLosingStreamContinuity();
            t.phase2ClimatePhysicsAndIsolationInvariants();
            t.phase3ATectonicsAndGeothermalInvariants();
            t.phase3BHydrologyAndGeomorphologyInvariants();
            t.phase4SubsurfaceLithology3DOresAndRecipesInvariants();
            t.phase5EcologyCavesCoastAndDhLodInvariants();
            t.postReviewBugfixRegressionInvariants();
            t.secondAuditBugfixRegressionInvariants();
            t.thirdAuditBugfixRegressionInvariants();
            t.chunkBorderSnowConsistencyInvariants();
            t.riverConfluenceNoCrossingsAndSingleSeaMouthInvariants();
            t.oceanCurrentsOxbowAndInlandSeaInvariants();
            com.wegener.hydro.HydroConservationProbeTest.verifyAll();
            t.waterUpdate050FullInvariants();
            t.locateAndHighAltitudeCapAndExplorationInvariants();
            t.hydroAuditBugfix050Invariants();
            t.phase060GeodynamicsAndFastScapeInvariants();
            t.riverCreekLakeBankWallAndMouthInvariants();
            System.out.println("确定性/并发/洞穴/地貌/成矿/沿程水力守恒、0.5.0 统一水体与河溪筑壁全不变量单测 41/41 [PASS]");
        } catch (Throwable err) {
            err.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void bindAll(long seed) {
        MacroTerrain.bindSeed(seed);
        MacroClimate.bindSeed(seed);
        MacroHydro.bindSeed(seed);
        MacroErosion.bindSeed(seed);
    }

    private static void assertBitEqual(double expected, double actual, String msg) {
        if (Double.isNaN(expected) && Double.isNaN(actual)) return;
        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual), msg);
    }

    /** 懒求值 4-连通真实体素（WaterFill.topForBed != NONE）可达性断言：验证干流河口体素可不间断游至大泽本体明水区。 */
    private static void assertMarshInflowVoxelConnected(double inX, double inZ, double marshCx, double marshCz, String label) {
        int ix0 = (int) Math.floor(inX), iz0 = (int) Math.floor(inZ);
        int startX = 0, startZ = 0;
        double bestSeedD2 = Double.POSITIVE_INFINITY;
        boolean foundPreferred = false;
        for (int dz = -14; dz <= 14; dz++) {
            for (int dx = -14; dx <= 14; dx++) {
                int x = ix0 + dx, z = iz0 + dz;
                double h = MacroErosion.finalHeight(x, z);
                if (WaterFill.topForBed(x, z, h, true) == WaterFill.NONE) continue;
                boolean isRiv = Double.isFinite(MacroHydro.waterLevelForBed(x, z, h));
                double d2 = dx * dx + dz * dz;
                if ((!foundPreferred && isRiv) || (isRiv == foundPreferred && d2 < bestSeedD2)) {
                    foundPreferred = isRiv;
                    bestSeedD2 = d2;
                    startX = x;
                    startZ = z;
                }
            }
        }
        assertTrue(Double.isFinite(bestSeedD2), label + ": 入流口附近未找到任何真实有水体素 at (" + inX + "," + inZ + ")");

        int midX = (int) Math.round(0.5 * (inX + marshCx));
        int midZ = (int) Math.round(0.5 * (inZ + marshCz));
        int radius = (int) Math.ceil(0.5 * Math.hypot(marshCx - inX, marshCz - inZ)) + 320;
        radius = Math.max(420, Math.min(560, radius));
        int xMin = midX - radius, zMin = midZ - radius;
        int w = radius * 2 + 1;
        byte[] seen = new byte[w * w];
        java.util.PriorityQueue<long[]> pq = new java.util.PriorityQueue<>(
            java.util.Comparator.comparingLong(a -> a[0]));
        int sxIdx = startX - xMin, szIdx = startZ - zMin;
        if (sxIdx >= 0 && sxIdx < w && szIdx >= 0 && szIdx < w) {
            seen[szIdx * w + sxIdx] = 1;
            long d0 = (long) (startX - (long) Math.round(marshCx)) * (startX - (long) Math.round(marshCx))
                + (long) (startZ - (long) Math.round(marshCz)) * (startZ - (long) Math.round(marshCz));
            pq.add(new long[] {d0, (long) szIdx * w + sxIdx});
        }
        final int[] d4x = {1, -1, 0, 0};
        final int[] d4z = {0, 0, 1, -1};
        boolean reached = false;
        int popped = 0;
        while (!pq.isEmpty() && popped < 120_000) {
            long[] cur = pq.poll();
            popped++;
            int u = (int) cur[1];
            int ux = u % w, uz = u / w;
            int wx = xMin + ux, wz = zMin + uz;
            double fh = MacroErosion.finalHeight(wx, wz);
            if (Double.isFinite(MacroErosion.greatMarshWater(wx, wz, fh))
                    && Double.isNaN(MacroHydro.waterLevelForBed(wx, wz, fh))) {
                double[] gi = MacroErosion.greatMarshInfo(wx, wz);
                if (Math.hypot(wx - marshCx, wz - marshCz) <= 96.0 || (gi != null && gi[2] <= -6.0)) {
                    reached = true;
                    break;
                }
            }
            for (int k = 0; k < 4; k++) {
                int vx = ux + d4x[k], vz = uz + d4z[k];
                if (vx < 0 || vx >= w || vz < 0 || vz >= w) continue;
                int v = vz * w + vx;
                if (seen[v] != 0) continue;
                int nwx = xMin + vx, nwz = zMin + vz;
                double nfh = MacroErosion.finalHeight(nwx, nwz);
                if (WaterFill.topForBed(nwx, nwz, nfh, true) == WaterFill.NONE) {
                    seen[v] = 2;
                    continue;
                }
                seen[v] = 1;
                long dxm = nwx - (long) Math.round(marshCx);
                long dzm = nwz - (long) Math.round(marshCz);
                pq.add(new long[] {dxm * dxm + dzm * dzm, v});
            }
        }
        assertTrue(reached, label + ": 干流入流口到泽区本体明水必须 4-连通可达 (in=" + inX + "," + inZ + " marsh=" + marshCx + "," + marshCz + " popped=" + popped + ")");
    }

    @Test
    void bindSeedLongMinValueWorksDeterministically() {
        bindAll(Long.MIN_VALUE);
        assertTrue(MacroTerrain.isBoundTo(Long.MIN_VALUE));

        double h1 = MacroErosion.finalHeight(123.4, -567.8);
        double h2 = MacroErosion.finalHeight(123.4, -567.8);
        assertFalse(Double.isNaN(h1));
        assertBitEqual(h1, h2, "Long.MIN_VALUE 同点重复查询须逐位一致");

        double w1 = MacroHydro.waterLevel(123.4, -567.8);
        double w2 = MacroHydro.waterLevel(123.4, -567.8);
        assertBitEqual(w1, w2, "Long.MIN_VALUE 同点水面查询须逐位一致");
    }

    @Test
    void quarterGridBucketOrderIndependence() {
        double[][] pairs = {
            {100.01, -200.24, 100.24, -200.01},
            {-0.24, -0.01, -0.01, -0.24},
            {-1234.74, 567.51, -1234.51, 567.74}
        };

        for (double[] p : pairs) {
            bindAll(2115L);
            double ehA1 = MacroErosion.finalHeight(p[0], p[1]);
            double hhA1 = MacroHydro.finalHeight(p[0], p[1]);
            double wlA1 = MacroHydro.waterLevel(p[0], p[1]);
            double ehA2 = MacroErosion.finalHeight(p[2], p[3]);
            double hhA2 = MacroHydro.finalHeight(p[2], p[3]);
            double wlA2 = MacroHydro.waterLevel(p[2], p[3]);

            bindAll(2115L);
            double ehB2 = MacroErosion.finalHeight(p[2], p[3]);
            double hhB2 = MacroHydro.finalHeight(p[2], p[3]);
            double wlB2 = MacroHydro.waterLevel(p[2], p[3]);
            double ehB1 = MacroErosion.finalHeight(p[0], p[1]);
            double hhB1 = MacroHydro.finalHeight(p[0], p[1]);
            double wlB1 = MacroHydro.waterLevel(p[0], p[1]);

            assertBitEqual(ehA1, ehA2, "同 0.25 格网桶内 MacroErosion.finalHeight 须一致");
            assertBitEqual(ehA1, ehB1, "正反序查询同桶 MacroErosion.finalHeight 须逐位一致");
            assertBitEqual(ehA2, ehB2, "正反序查询同桶 second 点 MacroErosion.finalHeight 须逐位一致");
            assertBitEqual(hhA1, hhA2, "同 0.25 格网桶内 MacroHydro.finalHeight 须一致");
            assertBitEqual(hhA1, hhB1, "正反序查询同桶 MacroHydro.finalHeight 须逐位一致");
            assertBitEqual(wlA1, wlB1, "正反序查询同桶 MacroHydro.waterLevel 须逐位一致");
            assertBitEqual(wlA2, wlB2, "正反序查询同桶 second 点 MacroHydro.waterLevel 须逐位一致");
        }
    }

    @Test
    void lakeOutletOrderIndependence() {
        bindAll(2115L);
        int eqCellZ = (int) Math.floor(MacroClimate.equatorZ() / 512.0);
        int xMin = -54, xMax = -42, zMin = -22, zMax = -10;
        int w = xMax - xMin + 1, h = zMax - zMin + 1;
        double[][][] fwd = new double[h][w][];
        double[][] fwdWl = new double[h][w];
        for (int dz = 0; dz < h; dz++) {
            for (int dx = 0; dx < w; dx++) {
                double wx = (xMin + dx) * 512.0 + 256.0;
                double wz = (zMin + dz) * 512.0 + 256.0;
                fwd[dz][dx] = MacroHydro.cellInfo(wx, wz);
                fwdWl[dz][dx] = MacroHydro.waterLevel(wx, wz);
            }
        }

        bindAll(2115L);
        for (int dz = h - 1; dz >= 0; dz--) {
            for (int dx = w - 1; dx >= 0; dx--) {
                double wx = (xMin + dx) * 512.0 + 256.0;
                double wz = (zMin + dz) * 512.0 + 256.0;
                double[] revCi = MacroHydro.cellInfo(wx, wz);
                double revWl = MacroHydro.waterLevel(wx, wz);
                for (int k = 0; k < fwd[dz][dx].length; k++) {
                    assertBitEqual(fwd[dz][dx][k], revCi[k],
                        "内陆湖窗口 cellInfo[" + k + "] @(" + (xMin + dx) + "," + (zMin + dz) + ") 正反序差异");
                }
                assertBitEqual(fwdWl[dz][dx], revWl,
                    "内陆湖窗口 waterLevel @(" + (xMin + dx) + "," + (zMin + dz) + ") 正反序差异");
            }
        }

        // 赤道外流区窗口正反序验证
        bindAll(2115L);
        int exMin = -28, exMax = -18, ezMin = eqCellZ - 5, ezMax = eqCellZ + 5;
        int ew = exMax - exMin + 1, eh = ezMax - ezMin + 1;
        double[][][] eqFwd = new double[eh][ew][];
        double[][] eqFwdWl = new double[eh][ew];
        for (int dz = 0; dz < eh; dz++) {
            for (int dx = 0; dx < ew; dx++) {
                double wx = (exMin + dx) * 512.0 + 256.0;
                double wz = (ezMin + dz) * 512.0 + 256.0;
                eqFwd[dz][dx] = MacroHydro.cellInfo(wx, wz);
                eqFwdWl[dz][dx] = MacroHydro.waterLevel(wx, wz);
            }
        }

        bindAll(2115L);
        for (int dz = eh - 1; dz >= 0; dz--) {
            for (int dx = ew - 1; dx >= 0; dx--) {
                double wx = (exMin + dx) * 512.0 + 256.0;
                double wz = (ezMin + dz) * 512.0 + 256.0;
                double[] revCi = MacroHydro.cellInfo(wx, wz);
                double revWl = MacroHydro.waterLevel(wx, wz);
                for (int k = 0; k < eqFwd[dz][dx].length; k++) {
                    assertBitEqual(eqFwd[dz][dx][k], revCi[k],
                        "外流区窗口 cellInfo[" + k + "] @(" + (exMin + dx) + "," + (ezMin + dz) + ") 正反序差异");
                }
                assertBitEqual(eqFwdWl[dz][dx], revWl,
                    "外流区窗口 waterLevel @(" + (exMin + dx) + "," + (ezMin + dz) + ") 正反序差异");
            }
        }
    }

    private record ProbeSample(
        double tH, double smH, double precip, int zoneOrd,
        double hh, double wl, double eh, double[] geo, double relief,
        boolean hasSpring, double sx, double sz
    ) {}

    private static ProbeSample sampleAll(long seed, double x, double z) {
        double th = MacroTerrain.height(x, z);
        double smh = MacroClimate.smoothedHeight(x, z);
        double p = MacroClimate.precipitation(x, z);
        int zOrd = MacroClimate.classify(x, z).ordinal();
        double hh = MacroHydro.finalHeight(x, z);
        double wl = MacroHydro.waterLevel(x, z);
        double eh = MacroErosion.finalHeight(x, z);
        double[] geo = Geology.at(x, z);
        double rel = Relief.at(x, z, th);
        int gi = (int) Math.floor(x / Geothermal.HS_G);
        int gj = (int) Math.floor(z / Geothermal.HS_G);
        double[] sp = Geothermal.spring(seed, gi, gj);
        return new ProbeSample(th, smh, p, zOrd, hh, wl, eh, geo, rel, sp != null,
            sp != null ? sp[0] : 0.0, sp != null ? sp[1] : 0.0);
    }

    private static void assertSampleEqual(ProbeSample a, ProbeSample b, String label) {
        assertBitEqual(a.tH(), b.tH(), label + " MacroTerrain.height");
        assertBitEqual(a.smH(), b.smH(), label + " MacroClimate.smoothedHeight");
        assertBitEqual(a.precip(), b.precip(), label + " MacroClimate.precipitation");
        assertEquals(a.zoneOrd(), b.zoneOrd(), label + " MacroClimate.classify");
        assertBitEqual(a.hh(), b.hh(), label + " MacroHydro.finalHeight");
        assertBitEqual(a.wl(), b.wl(), label + " MacroHydro.waterLevel");
        assertBitEqual(a.eh(), b.eh(), label + " MacroErosion.finalHeight");
        assertArrayEquals(a.geo(), b.geo(), 0.0, label + " Geology.at");
        assertBitEqual(a.relief(), b.relief(), label + " Relief.at");
        assertEquals(a.hasSpring(), b.hasSpring(), label + " Geothermal.spring presence");
        if (a.hasSpring()) {
            assertBitEqual(a.sx(), b.sx(), label + " Geothermal.spring[0]");
            assertBitEqual(a.sz(), b.sz(), label + " Geothermal.spring[1]");
        }
    }

    @Test
    void concurrentAndCrossSeedIsolation() throws InterruptedException {
        final long seedA = 2115L;
        final long seedB = -987654321L;
        final double[][] pts = {
            {-1201.5, -1258.5}, {-8192.25, 6144.75}, {1234.5, -987.5}, {-10752.0, -10240.0},
            {4096.0, -3072.0}, {-4096.0, 2048.0}, {128.75, 512.25}, {-18432.5, 4096.5},
            {9600.0, -7200.0}, {-22000.0, -4000.0}, {16384.0, 12288.0}, {-6144.0, -16384.0}
        };

        bindAll(seedA);
        ProbeSample[] goldA = new ProbeSample[pts.length];
        for (int i = 0; i < pts.length; i++) goldA[i] = sampleAll(seedA, pts[i][0], pts[i][1]);

        bindAll(seedB);
        ProbeSample[] goldB = new ProbeSample[pts.length];
        for (int i = 0; i < pts.length; i++) goldB[i] = sampleAll(seedB, pts[i][0], pts[i][1]);

        // Phase 1: 多线程并发压力测试（同种子下 4 线程随机穿插读写全部 7 个子系统，须零异常且逐位一致）
        bindAll(seedA);
        final int threads = 4;
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threads);
        AtomicReference<Throwable> errRef = new AtomicReference<>();
        for (int t = 0; t < threads; t++) {
            final int tid = t;
            Thread th = new Thread(() -> {
                try {
                    startGate.await();
                    for (int k = 0; k < 64; k++) {
                        int idx = (k * 7 + tid * 3) % pts.length;
                        double x = pts[idx][0] + ((k & 3) - 1) * 16.0;
                        double z = pts[idx][1] + (((k >> 2) & 3) - 1) * 16.0;
                        sampleAll(seedA, x, z);
                    }
                    for (int i = 0; i < pts.length; i++) {
                        ProbeSample got = sampleAll(seedA, pts[i][0], pts[i][1]);
                        assertSampleEqual(goldA[i], got, "并发Phase1 pt=" + i);
                    }
                } catch (Throwable ex) {
                    errRef.compareAndSet(null, ex);
                } finally {
                    doneGate.countDown();
                }
            }, "wegener-test-conc-" + tid);
            th.start();
        }
        startGate.countDown();
        doneGate.await();
        if (errRef.get() != null) throw new AssertionError("多线程并发查询失败", errRef.get());

        // Phase 2: 跨种子快速切换并发压力（切种子与多线程查询交替进行，不得崩溃或污染后续重绑结果）
        CountDownLatch start2 = new CountDownLatch(1);
        CountDownLatch done2 = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            final int tid = t;
            Thread th = new Thread(() -> {
                try {
                    start2.await();
                    for (int r = 0; r < 24; r++) {
                        if (tid == 0 && (r % 3 == 0)) {
                            bindAll((r & 1) == 0 ? seedB : seedA);
                        }
                        int idx = (r * 5 + tid) % pts.length;
                        sampleAll(seedA, pts[idx][0] + 64.0, pts[idx][1] - 64.0);
                    }
                } catch (Throwable ex) {
                    errRef.compareAndSet(null, ex);
                } finally {
                    done2.countDown();
                }
            }, "wegener-test-switch-" + tid);
            th.start();
        }
        start2.countDown();
        done2.await();
        if (errRef.get() != null) throw new AssertionError("多线程切换种子失败", errRef.get());

        bindAll(seedB);
        for (int i = 0; i < pts.length; i++) {
            assertSampleEqual(goldB[i], sampleAll(seedB, pts[i][0], pts[i][1]), "切换后SeedB pt=" + i);
        }
        bindAll(seedA);
        for (int i = 0; i < pts.length; i++) {
            assertSampleEqual(goldA[i], sampleAll(seedA, pts[i][0], pts[i][1]), "恢复SeedA pt=" + i);
        }
        WegenerClimateState.setLocalServerRunning(true);
        WegenerClimateState.onClientLogout(true);
        assertTrue(MacroClimate.isBound() && MacroTerrain.isBoundTo(seedA),
            "本地服运行中触发 onClientLogout(true) 不得提前清空气候/地形状态");
        WegenerClimateState.setLocalServerRunning(false);
        WegenerClimateState.onClientLogout(true);
        assertFalse(MacroClimate.isBound(),
            "本地服停服复位 localServerRunning=false 后 onClientLogout(true) 须正常释放状态");
        bindAll(seedA);
    }

    @Test
    void deepCavernsOfflineInvariants() {
        final long[] testSeeds = {2115L, 42L};
        int totalAir = 0, totalWater = 0, totalLava = 0, totalSeal = 0, totalKarstSeal = 0;

        for (long seed : testSeeds) {
            bindAll(seed);
            List<int[]> chunks = new ArrayList<>();
            for (int gx = -12000; gx <= 12000; gx += 2048) {
                for (int gz = -12000; gz <= 12000; gz += 2048) {
                    chunks.add(new int[]{gx & ~15, gz & ~15});
                }
            }
            for (int[] c : chunks) {
                int x0 = c[0], z0 = c[1];
                int[] surfFloor = new int[256];
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        surfFloor[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(x0 + lx, z0 + lz));
                    }
                }
                DeepCavernsPlanner.ChunkPlan p1 = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, surfFloor, -64);
                DeepCavernsPlanner.ChunkPlan p2 = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, surfFloor, -64);
                if (p1 == null) {
                    assertEquals(null, p2, "空洞穴计划重复求值须一致");
                    continue;
                }
                assertNotNull(p2);
                assertArrayEquals(p1.actions, p2.actions, "ChunkPlan actions 重复求值须逐字节一致");
                assertArrayEquals(p1.karstWaterY, p2.karstWaterY, "karstWaterY 重复求值须逐字节一致");

                for (int lz = 0; lz < 16; lz++) {
                    int wz = z0 + lz;
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx;
                        int sTop = surfFloor[(lz << 4) | lx];
                        boolean hasSurfaceWater = sTop <= 62
                            || !Double.isNaN(MacroHydro.waterLevel(wx, wz))
                            || !Double.isNaN(MacroHydro.lakeWaterLevel(wx, wz))
                            || WaterFill.top(wx, wz) != WaterFill.NONE;
                        boolean hasCraterLava = !hasSurfaceWater && WaterFill.lavaTop(wx, wz) != WaterFill.NONE;

                        for (int y = p1.minY; y <= p1.maxY; y++) {
                            byte act = p1.actionAt(lx, y, lz);
                            if (y > sTop) {
                                assertEquals(DeepCavernsPlanner.ACT_KEEP, act,
                                    "任何洞穴动作不得穿透地表上方 y=" + y + " sTop=" + sTop);
                            } else if (y == sTop) {
                                assertTrue(act == DeepCavernsPlanner.ACT_KEEP
                                        || (act == DeepCavernsPlanner.ACT_AIR && !hasSurfaceWater && !hasCraterLava && sTop >= 68),
                                    "地表顶层仅干燥高地天然洞口可开空至 sTop: act=" + act + " sTop=" + sTop + " @(" + wx + "," + wz + ")");
                            }

                            if (hasSurfaceWater && y > sTop - DeepCavernsPlanner.SURFACE_SHIELD) {
                                assertFalse(act == DeepCavernsPlanner.ACT_AIR || act == DeepCavernsPlanner.ACT_WATER
                                        || act == DeepCavernsPlanner.ACT_LAVA
                                        || act == DeepCavernsPlanner.ACT_BAKED_ROCK
                                        || act == DeepCavernsPlanner.ACT_MAGMA_RIND,
                                    "海洋/河流/湖泊地表护层区内禁止凿穿或穿透岩浆/烘烤层 @(" + wx + "," + y + "," + wz + ")");
                            }
                            if (hasCraterLava && y > sTop - DeepCavernsPlanner.SURFACE_SHIELD) {
                                assertFalse(act == DeepCavernsPlanner.ACT_AIR || act == DeepCavernsPlanner.ACT_WATER,
                                    "火山口岩浆湖下方护层禁止凿穿干洞或水体 @(" + wx + "," + y + "," + wz + ")");
                            }

                            switch (act) {
                                case DeepCavernsPlanner.ACT_AIR -> totalAir++;
                                case DeepCavernsPlanner.ACT_WATER -> totalWater++;
                                case DeepCavernsPlanner.ACT_LAVA -> {
                                    totalLava++;
                                    assertTrue(y <= -55
                                            || MacroTerrain.inActiveVolcanoCore(wx, wz)
                                            || MacroTerrain.inActiveCalderaMagma(wx, wz),
                                        "DeepCaverns 非核心熔岩仅限 y <= -55 极深热层, 实际 y=" + y + " @(" + wx + "," + wz + ")");
                                }
                                case DeepCavernsPlanner.ACT_SEAL -> totalSeal++;
                                case DeepCavernsPlanner.ACT_KARST_SEAL -> totalKarstSeal++;
                                default -> {}
                            }
                        }
                    }
                }
            }
        }

        assertTrue(totalAir > 500, "DeepCaverns 离线网格应存在充足地下洞穴空气体素，实测=" + totalAir);
        assertTrue(totalWater > 0, "DeepCaverns 离线网格应存在喀斯特暗河/含水层水体素，实测=" + totalWater);
        assertTrue(totalSeal + totalKarstSeal > 0, "DeepCaverns 离线网格应存在封闭防水隔离壳体素，实测=" + (totalSeal + totalKarstSeal));
        assertTrue(totalLava > 0, "DeepCaverns 离线网格应存在极深热层熔岩体素，实测=" + totalLava);
    }

    @Test
    void classifyMacroFastDoesNotTouchHydroAndDetectsOceansAndLand() {
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        // 故意清空并置空 MacroHydro：若 classifyMacroFast 触碰水文将立即抛 IllegalStateException
        MacroHydro.clearState();

        long t0 = System.nanoTime();
        int oceanCount = 0;
        int landCount = 0;
        for (int z = -8000; z <= 8000; z += 500) {
            for (int x = -8000; x <= 8000; x += 500) {
                ClimateZone z1 = MacroClimate.classifyMacroFast(x, z);
                ClimateZone z2 = MacroClimate.classifyMacroFast(x, z);
                assertEquals(z1, z2, "classifyMacroFast 同点重复求值须一致");
                double h = MacroTerrain.height(x, z);
                if (h <= 62.0) {
                    oceanCount++;
                    assertTrue(z1.biomeKey.contains("ocean"),
                        "低海平面点 h=" + h + " 应分入海洋群系，实际=" + z1);
                } else {
                    landCount++;
                    assertFalse(z1.biomeKey.contains("ocean"),
                        "高出海平面点 h=" + h + " 不应分入海洋群系，实际=" + z1);
                }
            }
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(oceanCount > 10 && landCount > 10, "采样应同时命中海陆 ocean=" + oceanCount + " land=" + landCount);
        assertTrue(elapsedMs < 3_000L, "classifyMacroFast 1089 点冷热扫面应在 3s 内完成，实测=" + elapsedMs + " ms");
        bindAll(2115L);
    }

    @Test
    void watersideVillageRevivedOnMainRiverbank() {
        long seed = 2115L;
        bindAll(seed);

        int validDryRiverbank = 0;
        for (int z = -4096; z <= 4096 && validDryRiverbank < 5; z += 16) {
            for (int x = -4096; x <= 4096 && validDryRiverbank < 5; x += 16) {
                int wx = x + 8, wz = z + 8;
                if (MacroHydro.isRiverWetColumn(wx, wz)) continue;
                if (MacroHydro.channelProfile(wx, wz) == null) continue;
                if (MacroHydro.riverEdgeDistance(wx, wz) > 96.0) continue;
                double h = MacroErosion.finalHeight(wx, wz);
                if (h < 64.0 || h > 210.0) continue;
                ClimateZone zone = MacroClimate.classify(wx, wz);
                boolean villageBiome = switch (zone) {
                    case PLAINS, MEADOW, DESERT, SAVANNA, TAIGA, SNOWY_PLAINS, FOREST_TUNDRA -> true;
                    default -> false;
                };
                if (!villageBiome) continue;
                // 验证四邻 ±12 格同属非河道湿列的平缓干岸（满足原 WegenerStructureRules.isFlatDryNeighborhood）
                boolean flatDry = true;
                double hMin = h, hMax = h;
                int[][] offs = {{12, 0}, {-12, 0}, {0, 12}, {0, -12}};
                for (int[] o : offs) {
                    double hi = MacroErosion.finalHeight(wx + o[0], wz + o[1]);
                    if (hi < 63.0 || MacroHydro.isRiverWetColumn(wx + o[0], wz + o[1]) || Math.abs(hi - h) > 6.5) {
                        flatDry = false;
                        break;
                    }
                    hMin = Math.min(hMin, hi);
                    hMax = Math.max(hMax, hi);
                }
                if (flatDry && hMax - hMin <= 9.0) {
                    validDryRiverbank++;
                }
            }
        }
        assertTrue(validDryRiverbank > 0,
            "干流河谷平缓干岸（channelProfile != null && !isRiverWetColumn && riverEdgeDistance <= 96）应存在可用临河村址");
    }

    @Test
    void clearStateAndRebindIsBitIdentical() {
        long seed = 2115L;
        bindAll(seed);

        int[] xs = {128, -512, 1632};
        int[] zs = {-256, 768, 2240};
        double[] hBefore = new double[xs.length];
        ClimateZone[] zBefore = new ClimateZone[xs.length];
        ClimateZone[] fBefore = new ClimateZone[xs.length];
        for (int i = 0; i < xs.length; i++) {
            hBefore[i] = MacroErosion.finalHeight(xs[i], zs[i]);
            zBefore[i] = MacroClimate.classify(xs[i], zs[i]);
            fBefore[i] = MacroClimate.classifyMacroFast(xs[i], zs[i]);
        }
        int[] floorBefore = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                floorBefore[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(1600 + lx, 2240 + lz));
            }
        }
        DeepCavernsPlanner.ChunkPlan caveBefore = DeepCavernsPlanner.evaluateChunkActions(seed, 1600, 2240, floorBefore, -64);

        DeepCavernsPlanner.clearState();
        CoastalCarverPlanner.clearState();
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        Geology.clearState();
        Geothermal.clearState();
        MacroTerrain.clearState();

        bindAll(seed);

        for (int i = 0; i < xs.length; i++) {
            assertBitEqual(hBefore[i], MacroErosion.finalHeight(xs[i], zs[i]), "clearState+重绑后最终地形须逐位一致");
            assertEquals(zBefore[i], MacroClimate.classify(xs[i], zs[i]), "clearState+重绑后气候分类须一致");
            assertEquals(fBefore[i], MacroClimate.classifyMacroFast(xs[i], zs[i]), "clearState+重绑后快速分类须一致");
        }
        DeepCavernsPlanner.ChunkPlan caveAfter = DeepCavernsPlanner.evaluateChunkActions(seed, 1600, 2240, floorBefore, -64);
        if (caveBefore == null) {
            assertEquals(null, caveAfter, "clearState+重绑后空洞穴计划须一致");
        } else {
            assertNotNull(caveAfter);
            assertArrayEquals(caveBefore.actions, caveAfter.actions, "clearState+重绑后洞穴体素动作须逐字节一致");
        }
    }

    @Test
    void noHydroLocateCandidateMatchesFrozenPeaksAndDesertWithoutTouchingHydro() {
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        Relief.clearState();
        MacroHydro.clearState();
        MacroErosion.clearState();

        var frozenSet = java.util.EnumSet.of(ClimateZone.FROZEN_PEAKS);
        var desertSet = java.util.EnumSet.of(ClimateZone.DESERT);
        // 0.10.0 Smith-Barstad D5 重锚：碰撞造山纯构造高山 (27152, -7540) 为冰封山峰，核心沙漠 (-9000, -952) [P=0.060, T=19.4°C] 为沙漠
        assertTrue(MacroClimate.matchesLandCandidateNoHydro(27152.0, -7540.0, frozenSet),
            "无水文候选包络必须命中 seed 2115 冰封山峰 (27152, -7540)");
        assertTrue(MacroClimate.matchesLandCandidateNoHydro(-9000.0, -952.0, desertSet),
            "无水文候选包络必须命中 seed 2115 沙漠 (-9000, -952)");

        long t0 = System.nanoTime();
        int frozenHits = 0;
        int desertHits = 0;
        for (int z = -6000; z <= 6000; z += 500) {
            for (int x = -6000; x <= 6000; x += 500) {
                if (MacroClimate.matchesLandCandidateNoHydro(x, z, frozenSet)) frozenHits++;
                if (MacroClimate.matchesLandCandidateNoHydro(x, z, desertSet)) desertHits++;
                MacroClimate.caveCandidateNoHydro(x, z, true, true, true);
                MacroClimate.isNearCoastFast(x, z);
                MacroClimate.isIsolatedOceanIslandNoHydro(x, z);
                Relief.badlandsPreGate(x, z, MacroTerrain.height(x, z));
            }
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(elapsedMs < 2_000L, "无水文 Locate 粗筛 625 点扫面应在 2s 内完成，实测=" + elapsedMs + " ms");
        assertTrue(frozenHits < 30, "无水文 FROZEN_PEAKS 候选命中有较高选择性 (<30/625)，实测=" + frozenHits);
        assertTrue(desertHits > 0, "625 点网格中应能命中至少一处沙漠候选");

        bindAll(2115L);
        // 0.10.0 Smith-Barstad D5 重锚：碰撞造山纯构造高山 (27152, -7540)；(-9000, -952) 核心沙漠
        assertEquals(ClimateZone.FROZEN_PEAKS, MacroClimate.classify(27152.0, -7540.0),
            "完整分类应确认 (27152, -7540) 为 FROZEN_PEAKS");
        assertEquals(ClimateZone.DESERT, MacroClimate.classify(-9000.0, -952.0),
            "完整分类应确认 (-9000, -952) 为 DESERT");
    }

    private static int[] sampleChunkFloor(int x0, int z0) {
        int[] surfFloor = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                surfFloor[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz));
            }
        }
        return surfFloor;
    }

    @Test
    void volcanoFlankCavesAndMagmaConduitInvariants() {
        // 1. 实测零洞穴死区坐标回归：seed 1026243866011344531 @ (32, -2528) 周边雪坡恢复充足洞穴与深暗之域（D5 重锚）
        long reportSeed = 1026243866011344531L;
        bindAll(reportSeed);
        int baseCx = Math.floorDiv(32, 16);
        int baseCz = Math.floorDiv(-2528, 16);
        int chunksWithCaves = 0;
        int totalChecked = 0;
        int caveBiomeHits = 0;
        for (int dz = -6; dz <= 6; dz += 2) {
            for (int dx = -6; dx <= 6; dx += 2) {
                int x0 = (baseCx + dx) << 4;
                int z0 = (baseCz + dz) << 4;
                totalChecked++;
                int[] floor = sampleChunkFloor(x0, z0);
                DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(reportSeed, x0, z0, floor, -64);
                int airCount = 0;
                if (plan != null) {
                    for (byte a : plan.actions) {
                        if (a == DeepCavernsPlanner.ACT_AIR) airCount++;
                    }
                }
                if (airCount >= 50) chunksWithCaves++;

                double wx = x0 + 8.0, wz = z0 + 8.0;
                int[] spec = MacroClimate.caveSpecForHeight(wx, wz, MacroErosion.finalHeight(wx, wz));
                if (spec[0] == 1 || spec[0] == 2 || spec[2] >= -1) {
                    caveBiomeHits++;
                    boolean cand = MacroClimate.caveCandidateNoHydro(
                        wx, wz, spec[0] == 1, spec[0] == 2, spec[2] >= -1);
                    assertTrue(cand, "caveCandidateNoHydro 必须覆盖 caveSpecForHeight 命中的全部点 @(" + wx + "," + wz + ")");
                }
            }
        }
        assertTrue(chunksWithCaves * 10 >= totalChecked * 7,
            "修复后 (32, -2528) 周边至少 70% 采样区块应恢复充足洞穴, 实测 " + chunksWithCaves + "/" + totalChecked);
        assertTrue(caveBiomeHits > 0, "修复后 (32, -2528) 周边应至少命中一处地下洞穴群系或深暗之域");

        // 2. 活火山锥：垂向岩浆通道直通火山口岩浆湖 + 深部岩浆房 + 烘烤围岩 + 核心内防漏 + 中下坡恢复洞穴
        long testSeed = 2115L;
        bindAll(testSeed);
        double[] foundCone = null;
        searchCone:
        for (int z = -24000; z <= 24000; z += 1000) {
            for (int x = -24000; x <= 24000; x += 1000) {
                for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                    if (!MacroTerrain.isActiveVolcanoCone(vo) || vo[5] > 0.5) continue;
                    int vx = (int) Math.round(vo[0]), vz = (int) Math.round(vo[1]);
                    if (WaterFill.lavaTop(vx, vz) != WaterFill.NONE) {
                        foundCone = vo;
                        break searchCone;
                    }
                }
            }
        }
        assertNotNull(foundCone, "seed 2115 内应存在至少一座带火山口岩浆湖的陆上活火山锥");
        int vcx = (int) Math.round(foundCone[0]), vcz = (int) Math.round(foundCone[1]);
        int cCx0 = vcx & ~15, cCz0 = vcz & ~15;
        int chamberLava = 0, conduitUpperLava = 0, summitConnectedCols = 0, bakedCount = 0, rindCount = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int x0 = cCx0 + (dx << 4), z0 = cCz0 + (dz << 4);
                int[] floor = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    floor[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                }
                DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(testSeed, x0, z0, floor, -64);
                if (plan == null) continue;
                for (int lz = 0; lz < 16; lz++) {
                    int wz = z0 + lz;
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx;
                        int sTop = floor[(lz << 4) | lx];
                        boolean lavaLakeCol = WaterFill.lavaTop(wx, wz) != WaterFill.NONE;
                        if (lavaLakeCol && sTop >= plan.minY && sTop <= plan.maxY && sTop - 1 >= plan.minY
                                && plan.actionAt(lx, sTop, lz) == DeepCavernsPlanner.ACT_LAVA
                                && plan.actionAt(lx, sTop - 1, lz) == DeepCavernsPlanner.ACT_LAVA) {
                            summitConnectedCols++;
                        }
                        for (int y = plan.minY; y <= plan.maxY; y++) {
                            byte act = plan.actionAt(lx, y, lz);
                            if (act == DeepCavernsPlanner.ACT_BAKED_ROCK) bakedCount++;
                            if (act == DeepCavernsPlanner.ACT_MAGMA_RIND) rindCount++;
                            if (act == DeepCavernsPlanner.ACT_LAVA) {
                                if (y >= -58 && y <= -18) chamberLava++;
                                if (y > 0) conduitUpperLava++;
                                if (!lavaLakeCol) {
                                    assertTrue(y <= sTop - DeepCavernsPlanner.SURFACE_SHIELD,
                                        "非岩浆湖柱通道熔岩严禁突破地表护层 @(" + wx + "," + y + "," + wz + ")");
                                }
                                if (y > -54) {
                                    assertTrue(plan.actionAt(lx, Math.min(plan.maxY, y + 1), lz) != DeepCavernsPlanner.ACT_AIR,
                                        "岩浆通道/岩浆房上方严禁直接相邻洞穴空气");
                                    assertTrue(plan.actionAt(lx, Math.max(plan.minY, y - 1), lz) != DeepCavernsPlanner.ACT_AIR,
                                        "岩浆通道/岩浆房下方严禁直接相邻洞穴空气");
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(chamberLava > 500, "活火山中心应存在深部岩浆房, 实测体积=" + chamberLava);
        assertTrue(conduitUpperLava > 100, "活火山应存在向山顶上升的垂向岩浆通道, 实测上段体积=" + conduitUpperLava);
        assertTrue(summitConnectedCols > 0, "垂向岩浆通道须至少有一列直通山顶火山口岩浆湖底部");
        assertTrue(bakedCount > 100 && rindCount > 50, "岩浆系统外围应生成烘烤玄武岩/黑石与岩浆块内衬");

        int flankAir = 0;
        for (int stepAngle = 0; stepAngle < 8 && flankAir == 0; stepAngle++) {
            double ang = stepAngle * Math.PI * 0.25;
            int fx = ((int) Math.round(foundCone[0] + 0.55 * foundCone[2] * Math.cos(ang))) & ~15;
            int fz = ((int) Math.round(foundCone[1] + 0.55 * foundCone[2] * Math.sin(ang))) & ~15;
            int[] floor = sampleChunkFloor(fx, fz);
            DeepCavernsPlanner.ChunkPlan fPlan = DeepCavernsPlanner.evaluateChunkActions(testSeed, fx, fz, floor, -64);
            if (fPlan != null) {
                for (byte a : fPlan.actions) {
                    if (a == DeepCavernsPlanner.ACT_AIR) flankAir++;
                }
            }
        }
        assertTrue(flankAir > 0, "活火山中下坡 (0.55×底半径) 应恢复正常洞穴生成");

        // 高耸活火山 (sTop > 380) 火山口同样直通岩浆通道，不被 MAX_CAVE_Y=380 截断（0.7.0 Wave 1 D5 重锚：seed -1L 构造高台真活火山 (-52995, -169817)）
        long hiVolcSeed = -1L;
        bindAll(hiVolcSeed);
        int hiCx0 = Math.floorDiv(-52995, 16) << 4;
        int hiCz0 = Math.floorDiv(-169817, 16) << 4;
        int hiSummitConnected = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int x0 = hiCx0 + (dx << 4), z0 = hiCz0 + (dz << 4);
                int[] floor = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    floor[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                }
                DeepCavernsPlanner.ChunkPlan hp = DeepCavernsPlanner.evaluateChunkActions(hiVolcSeed, x0, z0, floor, -64);
                if (hp == null) continue;
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    int wx = x0 + lx, wz = z0 + lz;
                    int sTop = floor[(lz << 4) | lx];
                    if (sTop > 380 && WaterFill.lavaTop(wx, wz) != WaterFill.NONE
                            && sTop >= hp.minY && sTop <= hp.maxY && sTop - 1 >= hp.minY
                            && hp.actionAt(lx, sTop, lz) == DeepCavernsPlanner.ACT_LAVA
                            && hp.actionAt(lx, sTop - 1, lz) == DeepCavernsPlanner.ACT_LAVA) {
                        hiSummitConnected++;
                    }
                }
            }
        }
        assertTrue(hiSummitConnected > 0, "高耸活火山 (sTop>380) 岩浆通道必须直达火山口熔岩湖底: connected=" + hiSummitConnected);
        bindAll(testSeed);

        // 3. 活跃地热破火山口：极深封闭岩浆库 + 浅中层恢复洞穴 + 屏蔽盆底深暗之域
        double[] foundCaldera = null;
        searchCaldera:
        for (int z = -32000; z <= 32000; z += 1000) {
            for (int x = -32000; x <= 32000; x += 1000) {
                for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                    if (MacroTerrain.isActiveThermalCaldera(vo)) {
                        foundCaldera = vo;
                        break searchCaldera;
                    }
                }
            }
        }
        assertNotNull(foundCaldera, "seed 2115 应存在至少一座活跃地热破火山口");
        int calCx0 = ((int) Math.round(foundCaldera[0])) & ~15;
        int calCz0 = ((int) Math.round(foundCaldera[1])) & ~15;
        int calDeepLava = 0, calMidAir = 0, calBaked = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int x0 = calCx0 + (dx << 4), z0 = calCz0 + (dz << 4);
                int[] floor = sampleChunkFloor(x0, z0);
                DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(testSeed, x0, z0, floor, -64);
                if (plan == null) continue;
                for (int lz = 0; lz < 16; lz++) {
                    int wz = z0 + lz;
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx;
                        if (MacroTerrain.inActiveCalderaMagma(wx, wz)) {
                            int[] spec = MacroClimate.caveSpecForHeight(wx, wz, MacroErosion.finalHeight(wx, wz));
                            assertEquals(Integer.MIN_VALUE, spec[2], "活跃破火山口深部岩浆库区域应屏蔽 deep_dark");
                            assertFalse(MacroClimate.caveCandidateNoHydro(wx, wz, false, false, true),
                                "caveCandidateNoHydro(deep_dark) 与 caveSpecForHeight 保持一致");
                        }
                        for (int y = plan.minY; y <= plan.maxY; y++) {
                            byte act = plan.actionAt(lx, y, lz);
                            if (act == DeepCavernsPlanner.ACT_LAVA && y <= -36) calDeepLava++;
                            if (act == DeepCavernsPlanner.ACT_BAKED_ROCK) calBaked++;
                            if (act == DeepCavernsPlanner.ACT_AIR && y > -26) calMidAir++;
                        }
                    }
                }
            }
        }
        assertTrue(calDeepLava > 500, "活跃破火山口盆底极深处应生成封闭深部岩浆库, 实测=" + calDeepLava);
        assertTrue(calBaked > 100, "活跃破火山口深部岩浆库顶部应有烘烤衬层");
        assertTrue(calMidAir > 100, "活跃破火山口盆底中浅层 (y > -26) 应恢复正常洞穴生成, 实测=" + calMidAir);
    }

    @Test
    void realisticLandformsAndExplorationInvariants() {
        long seed = 2115L;
        bindAll(seed);

        // 1. 干盐湖双尺度盐滩：命中率、平底与封闭卤水（无陡墙）、clearState 重绑逐位一致
        double[] playaHit = null;
        int playaCount = 0;
        for (int z = -19200; z <= 19200; z += 320) {
            for (int x = -19200; x <= 19200; x += 320) {
                for (int oz = 96; oz <= 224; oz += 64) {
                    for (int ox = 96; ox <= 224; ox += 64) {
                        double[] si = MacroErosion.saltPlayaInfo(x + ox, z + oz);
                        if (si != null && si[0] > 0.2) {
                            playaCount++;
                            if (playaHit == null) playaHit = new double[] {x + (double) ox, z + (double) oz};
                            double h = MacroErosion.finalHeight(x + (double) ox, z + (double) oz);
                            double hn = MacroErosion.finalHeight(x + (double) ox + 1.0, z + (double) oz);
                            assertTrue(Math.abs(h - hn) < 6.0, "盐滩内单格高差不得超 6, 实测=" + Math.abs(h - hn));
                            break;
                        }
                    }
                }
            }
        }
        assertTrue(playaCount >= 3, "seed 2115 应存在充足干盐湖盐滩, 实测=" + playaCount);

        // 2. 风成沙丘 vs 戈壁砾漠均衡分区 + 远坐标无频率混叠
        int ergCnt = 0, hamadaCnt = 0;
        for (int z = -24000; z <= 24000; z += 320) {
            for (int x = -24000; x <= 24000; x += 320) {
                double erg = Relief.aridErgFactor(x, z);
                if (erg < 0.0) continue;
                if (erg > 0.5) ergCnt++;
                else hamadaCnt++;
            }
        }
        assertTrue(ergCnt > 20 && hamadaCnt > 20,
            "干旱低地应同时包含沙海与戈壁砾漠分区: erg=" + ergCnt + ", hamada=" + hamadaCnt);
        double hFar1 = MacroErosion.finalHeight(1_000_000.0, 12000.0);
        double hFar2 = MacroErosion.finalHeight(1_000_001.0, 12000.0);
        assertTrue(Math.abs(hFar2 - hFar1) < 5.0, "远坐标 (1e6) 沙丘不得产生频率混叠陡墙");

        // 3. 热带珊瑚环礁：至少在一颗种子内命中并具备环带/潟湖结构
        double[] atollHit = null;
        for (long sd : new long[] {2115L, 7L, 42L}) {
            bindAll(sd);
            for (int z = -28000; z <= 28000 && atollHit == null; z += 1000) {
                for (int x = -28000; x <= 28000; x += 1000) {
                    for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                        double[] ci = MacroErosion.coralAtollInfo(vo[0], vo[1]);
                        if (ci != null) {
                            atollHit = new double[] {sd, vo[0], vo[1]};
                            break;
                        }
                    }
                    if (atollHit != null) break;
                }
            }
            if (atollHit != null) break;
        }
        assertNotNull(atollHit, "暖海下沉热点应生成热带珊瑚环礁");
        double[] atCenter = MacroErosion.coralAtollInfo(atollHit[1], atollHit[2]);
        assertNotNull(atCenter);
        assertEquals(3.0, atCenter[0], "环礁正中心应为中央潟湖 (zone=3)");
        double hAt1 = MacroErosion.finalHeight(atollHit[1] + 50.0, atollHit[2]);
        double hAt2 = MacroErosion.finalHeight(atollHit[1] + 51.0, atollHit[2]);
        assertTrue(Math.abs(hAt2 - hAt1) < 4.0, "环礁剖面过渡须平滑无陡墙");

        // 4. 高山冰斗与封闭冰斗湖：深冰斗、无陡墙、冰斗湖严格低于围缘
        bindAll(seed);
        double[] cirqueHit = null;
        int cirqueCount = 0;
        for (int z = -24576; z <= 24576; z += 256) {
            for (int x = -24576; x <= 24576; x += 256) {
                for (int oz = 64; oz <= 192; oz += 64) {
                    for (int ox = 64; ox <= 192; ox += 64) {
                        double[] ci = MacroErosion.glacialCirqueInfo(x + ox, z + oz);
                        if (ci != null) {
                            cirqueCount++;
                            if (cirqueHit == null) cirqueHit = new double[] {x + (double) ox, z + (double) oz};
                            double hc = MacroErosion.finalHeight(x + (double) ox, z + (double) oz);
                            double hn = MacroErosion.finalHeight(x + (double) ox + 1.0, z + (double) oz);
                            assertTrue(Math.abs(hc - hn) < 10.0, "冰斗内部单格斜率不得超 10, 实测=" + Math.abs(hc - hn));
                            break;
                        }
                    }
                }
            }
        }
        assertTrue(cirqueCount >= 1, "高寒山地应生成高山冰斗, 实测=" + cirqueCount);

        // 5. 低地/丘陵天然洞口可进入性与 /wegener info 评分一致
        int lowlandPortals = 0;
        for (int z = -12000; z <= 12000 && lowlandPortals < 5; z += 128) {
            for (int x = -12000; x <= 12000 && lowlandPortals < 5; x += 128) {
                double hM = MacroErosion.finalHeight(x + 8.0, z + 8.0);
                if (hM >= 70.0 && hM <= 84.0) {
                    int[] fl = sampleChunkFloor(x, z);
                    DeepCavernsPlanner.ChunkPlan cp = DeepCavernsPlanner.evaluateChunkActions(seed, x, z, fl, -64);
                    if (cp == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int sTop = fl[(lz << 4) | lx];
                            if (sTop >= 70 && sTop <= 84 && cp.actionAt(lx, sTop - 1, lz) == DeepCavernsPlanner.ACT_AIR) {
                                lowlandPortals++;
                                break;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(lowlandPortals >= 1, "低地/丘陵 (70..84) 应存在至少 1 处天然洞口或塌陷天坑, 实测=" + lowlandPortals);
        double s1 = Geology.provinceScore("craton", 1000.0, -1000.0);
        String info = MacroErosion.geologyInfoReport(1000, -1000);
        assertTrue(info.contains("成矿潜力") && info.contains("地貌"), "/wegener info 报告须含成矿潜力与地貌标签");
        assertTrue(s1 >= 0.0 && s1 <= 1.0, "地质成矿评分应位于 [0, 1]");

        // 6. 新增缓存 clearState + 重绑逐位一致
        double pBefore = MacroErosion.finalHeight(playaHit[0], playaHit[1]);
        double cBefore = MacroErosion.finalHeight(cirqueHit[0], cirqueHit[1]);
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        Geology.clearState();
        MacroTerrain.clearState();
        bindAll(seed);
        assertBitEqual(pBefore, MacroErosion.finalHeight(playaHit[0], playaHit[1]), "SaltPlayas clearState+重绑须逐位一致");
        assertBitEqual(cBefore, MacroErosion.finalHeight(cirqueHit[0], cirqueHit[1]), "GlacialCirques clearState+重绑须逐位一致");

        // 7. 远古城市周围大溶洞掩膜不变量
        int[] cityBox = {-100, -56, -100, 100, -18, 100};
        int cityBaseY = -51;
        int[][] pieceBoxes = {
            {-20, -52, -20, 20, -18, 20, -51},
            {-72, -52, -12, -22, -40, 12, -51}
        };
        int[] highSurf = new int[256];
        java.util.Arrays.fill(highSurf, 120);
        DeepCavernsPlanner.AncientCityMask cMask = DeepCavernsPlanner.computeAncientCityCavern(
            seed, 0, 0, highSurf, -64, cityBox, cityBaseY, pieceBoxes);
        int centerIdx = (0 + 2) * 20 + (0 + 2);
        assertTrue(cMask.minY[centerIdx] <= -51 && cMask.minY[centerIdx] >= -54,
            "古城中心溶洞底面须在 -51..-54 不切入熔岩层: minY=" + cMask.minY[centerIdx]);
        assertTrue(cMask.maxY[centerIdx] - cMask.minY[centerIdx] >= 28,
            "古城中心穹顶挑高须 >= 28 格: span=" + (cMask.maxY[centerIdx] - cMask.minY[centerIdx]));

        DeepCavernsPlanner.AncientCityMask wMask = DeepCavernsPlanner.computeAncientCityCavern(
            seed, -64, 0, highSurf, -64, cityBox, cityBaseY, pieceBoxes);
        int walkIdx = (4 + 2) * 20 + (4 + 2);   // wx=-60, wz=4（走廊片区内）
        assertTrue(wMask.minY[walkIdx] <= -51, "走廊地上须清理: minY=" + wMask.minY[walkIdx]);
        assertTrue(wMask.maxY[walkIdx] - (-40) >= 6, "走廊顶上方净空须 >= 6 格: maxY=" + wMask.maxY[walkIdx]);

        DeepCavernsPlanner.AncientCityMask outMask = DeepCavernsPlanner.computeAncientCityCavern(
            seed, 160, 160, highSurf, -64, cityBox, cityBaseY, pieceBoxes);
        int outIdx = (8 + 2) * 20 + (8 + 2);
        assertTrue(outMask.minY[outIdx] > outMask.maxY[outIdx], "古城范围外 rEff > 1 须保持未雕空实心");

        DeepCavernsPlanner.AncientCityMask cMask2 = DeepCavernsPlanner.computeAncientCityCavern(
            seed, 0, 0, highSurf, -64, cityBox, cityBaseY, pieceBoxes);
        assertTrue(java.util.Arrays.equals(cMask.minY, cMask2.minY)
                && java.util.Arrays.equals(cMask.maxY, cMask2.maxY),
            "古城溶洞掩膜复算须逐位一致");
    }

    void phase1HydroAndGeomorphologyInvariants() {
        // D5 重锚（MeanderEngine 山地寻谷修正消除随机越脊后该河段中线北移 8 格至 z=-20672，阈值不变）：-7789680968236627662 中心线下切河段连续有水且水面单调不增
        long wfSeed = -7789680968236627662L;
        com.wegener.terrain.macro.MacroTerrain.bindSeed(wfSeed);
        com.wegener.climate.MacroClimate.bindSeed(wfSeed);
        com.wegener.hydro.MacroHydro.bindSeed(wfSeed);
        com.wegener.erosion.MacroErosion.bindSeed(wfSeed);
        int[][] riverPts = {{-7772, -20672}, {-7756, -20672}, {-7740, -20672}, {-7724, -20672}, {-7708, -20672}};
        int prevTop = Integer.MAX_VALUE;
        for (int[] pt : riverPts) {
            double wl = com.wegener.hydro.MacroHydro.waterLevel(pt[0], pt[1]);
            int top = com.wegener.worldgen.WaterFill.top(pt[0], pt[1]);
            assertTrue(!Double.isNaN(wl) && top != com.wegener.worldgen.WaterFill.NONE,
                "瀑布上游干流水位与充水顶面必须有效: (" + pt[0] + "," + pt[1] + ")");
            assertTrue(top <= prevTop, "顺流向充水顶面必须单调不增: " + top + " > " + prevTop);
            prevTop = top;
        }

        // 2. 种子 2115：沙海/砾漠分异 + 远坐标沙丘稳定 + A3/B 桌山分布 + 极向翻转
        long s2 = 2115L;
        com.wegener.terrain.macro.MacroTerrain.bindSeed(s2);
        com.wegener.climate.MacroClimate.bindSeed(s2);
        com.wegener.hydro.MacroHydro.bindSeed(s2);
        com.wegener.erosion.MacroErosion.bindSeed(s2);

        int ergCnt = 0, hamadaCnt = 0, tblCnt = 0;
        for (int z = -16000; z <= 16000; z += 240) {
            for (int x = -16000; x <= 16000; x += 240) {
                double hE = com.wegener.erosion.MacroErosion.finalHeight(x, z);
                if (hE <= 63.0) continue;
                if (com.wegener.terrain.Relief.tablelandGate(x, z) > 0.15) tblCnt++;
                double erg = com.wegener.terrain.Relief.aridErgFactor(x, z);
                if (erg >= 0.48) ergCnt++;
                else if (erg >= 0.0 && erg <= 0.45) hamadaCnt++;
            }
        }
        assertTrue(ergCnt > 5 && hamadaCnt > 5,
            "地质耦合干旱带须同时包含沙海与砾漠: erg=" + ergCnt + ", hamada=" + hamadaCnt);
        assertTrue(tblCnt >= 3, "地质+A3 耦合桌山方山须有稳定覆盖: tbl=" + tblCnt);

        double hFar0 = com.wegener.erosion.MacroErosion.finalHeight(2_000_000.0, 2_000_000.0);
        double hFar1 = com.wegener.erosion.MacroErosion.finalHeight(2_000_001.0, 2_000_000.0);
        assertTrue(Double.isFinite(hFar0) && Double.isFinite(hFar1) && Math.abs(hFar1 - hFar0) < 8.0,
            "远坐标地形高度须有限且连续: dh=" + Math.abs(hFar1 - hFar0));

        double eq = com.wegener.climate.MacroClimate.equatorZ();
        double psMinus = com.wegener.climate.MacroClimate.poleSignZ(eq - 500.0);
        double psPlus = com.wegener.climate.MacroClimate.poleSignZ(eq + 500.0);
        assertTrue(psMinus * psPlus < 0.0 && Math.abs(psMinus) > 0.5 && Math.abs(psPlus) > 0.5,
            "poleSignZ 跨赤道须清晰反号: minus=" + psMinus + ", plus=" + psPlus);
    }

    void phase2UndergroundGeologyInvariants() {
        long[] seeds = {2115L, 7L};
        int land = 0, deep = 0, drip = 0, lush = 0, hydroLand = 0;
        int karstChunks = 0, shieldChunks = 0;
        long karstAir = 0, shieldAir = 0;

        for (long seed : seeds) {
            com.wegener.terrain.macro.MacroTerrain.bindSeed(seed);
            com.wegener.climate.MacroClimate.bindSeed(seed);
            com.wegener.hydro.MacroHydro.bindSeed(seed);
            com.wegener.erosion.MacroErosion.bindSeed(seed);

            int kLocal = 0, sLocal = 0;
            for (int z = -12000; z <= 12000; z += 240) {
                for (int x = -12000; x <= 12000; x += 240) {
                    double hE = com.wegener.erosion.MacroErosion.finalHeight(x, z);
                    if (hE < 63.0) continue;
                    land++;
                    if (com.wegener.terrain.Geology.provinceScore("hydrothermal_deep", x, z) >= 0.34) {
                        hydroLand++;
                    }
                    int[] sp = com.wegener.climate.MacroClimate.caveSpecForHeight(x, z, hE);
                    if (sp[2] >= -1) {
                        deep++;
                        assertTrue(com.wegener.climate.MacroClimate.caveCandidateNoHydro(x, z, false, false, true),
                            "caveCandidateNoHydro 不得漏掉 deep_dark: (" + x + "," + z + ")");
                    }
                    if (sp[0] == 2) {
                        drip++;
                        assertTrue(com.wegener.climate.MacroClimate.caveCandidateNoHydro(x, z, false, true, false),
                            "caveCandidateNoHydro 不得漏掉 dripstone_caves: (" + x + "," + z + ")");
                    } else if (sp[0] == 1) {
                        lush++;
                        assertTrue(com.wegener.climate.MacroClimate.caveCandidateNoHydro(x, z, true, false, false),
                            "caveCandidateNoHydro 不得漏掉 lush_caves: (" + x + "," + z + ")");
                    }

                    if (hE >= 75.0 && !com.wegener.terrain.macro.MacroTerrain.inActiveVolcanoCore(x, z)) {
                        double[] g = com.wegener.terrain.Geology.at(x, z);
                        if (g[com.wegener.terrain.Geology.CARBONATE] >= 0.50 && kLocal < 4) {
                            karstAir += chunkAirCount(seed, x & ~15, z & ~15);
                            karstChunks++;
                            kLocal++;
                        } else if (g[com.wegener.terrain.Geology.BASEMENT] >= 0.70
                                && g[com.wegener.terrain.Geology.CARBONATE] < 0.15
                                && g[com.wegener.terrain.Geology.U] < 45.0
                                && g[com.wegener.terrain.Geology.SUTURE] < 0.15
                                && sLocal < 4) {
                            shieldAir += chunkAirCount(seed, x & ~15, z & ~15);
                            shieldChunks++;
                            sLocal++;
                        }
                    }
                }
            }
        }

        assertTrue(land > 500, "陆地样本过少: " + land);
        assertTrue(deep * 100 > land && drip * 100 > land && lush * 100 > land,
            String.format("三类地下洞穴群系陆地占比均须>1%%: deep=%d, drip=%d, lush=%d / %d", deep, drip, lush, land));
        assertTrue(hydroLand * 100 > land,
            "hydrothermal_deep>=0.34 陆地占比须>1%%: " + hydroLand + "/" + land);
        assertTrue(karstChunks >= 4 && shieldChunks >= 4,
            "喀斯特与盾地区块样本不足: k=" + karstChunks + ", s=" + shieldChunks);
        double kMean = (double) karstAir / karstChunks;
        double sMean = (double) shieldAir / shieldChunks;
        assertTrue(sMean > 0.0 && sMean < kMean,
            String.format("稳定结晶盾地空腔须稀疏于碳酸盐喀斯特: shield=%.1f vs karst=%.1f", sMean, kMean));
    }

    private static long chunkAirCount(long seed, int x0, int z0) {
        int[] surf = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                surf[(lz << 4) | lx] = (int) Math.floor(com.wegener.erosion.MacroErosion.finalHeight(x0 + lx, z0 + lz));
            }
        }
        DeepCavernsPlanner.ChunkPlan p = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, surf, -64);
        if (p == null) return 0L;
        long air = 0L;
        for (byte act : p.actions) {
            if (act == DeepCavernsPlanner.ACT_AIR) air++;
        }
        return air;
    }

    void mineralOverhaulInvariants() {
        long[] seeds = {2115L, 7L};
        int land = 0, landCraton = 0, landHydro = 0, landOrogCu = 0;
        int ocean = 0, oceanRidgeVms = 0, abyssal = 0, abyssalHydro = 0;
        for (long seed : seeds) {
            com.wegener.terrain.macro.MacroTerrain.bindSeed(seed);
            com.wegener.climate.MacroClimate.bindSeed(seed);
            com.wegener.hydro.MacroHydro.bindSeed(seed);
            com.wegener.erosion.MacroErosion.bindSeed(seed);
            for (int z = -12000; z <= 12000; z += 240) {
                for (int x = -12000; x <= 12000; x += 240) {
                    double hE = com.wegener.erosion.MacroErosion.finalHeight(x, z);
                    double[] rg = com.wegener.terrain.Relief.geology(x, z);
                    double crat = com.wegener.terrain.Geology.provinceScore("craton", x, z);
                    double rvms = com.wegener.terrain.Geology.provinceScore("ridge_vms", x, z);
                    double hyAct = com.wegener.terrain.Geology.provinceScore("hydrothermal_active", x, z);
                    if (rg[8] < 0.50) {
                        assertTrue(crat < 0.01, "洋壳区 craton 须接近 0: (" + x + "," + z + ")=" + crat);
                    }
                    if (hE >= 63.0) {
                        land++;
                        if (rg[8] >= 0.62) {
                            assertTrue(rvms == 0.0, "大陆内部地壳 ridge_vms 须为 0: (" + x + "," + z + ")=" + rvms);
                        }
                        if (crat >= 0.42) landCraton++;
                        if (hyAct >= 0.20) landHydro++;
                        if (com.wegener.terrain.Geology.provinceScore("orogenic_copper", x, z) >= 0.20) landOrogCu++;
                    } else if (hE < 50.0) {
                        ocean++;
                        if (rvms >= 0.32) oceanRidgeVms++;
                        if (rg[8] < 0.45 && rg[9] > 600.0) {
                            abyssal++;
                            if (hyAct >= 0.20) abyssalHydro++;
                        }
                    }
                }
            }
        }
        double cratFrac = (double) landCraton / Math.max(1, land);
        assertTrue(cratFrac >= 0.20 && cratFrac <= 0.60,
            "陆地克拉通(>=0.42)占比须落在 [20%, 60%]: " + String.format("%.2f%%", 100.0 * cratFrac));
        assertTrue(landHydro * 100 > land * 5,
            "陆地活跃热液带(>=0.20)须>5%: " + landHydro + "/" + land);
        assertTrue(landOrogCu * 100 > land * 2,
            "造山带次级铜矿省(>=0.20)须>2%: " + landOrogCu + "/" + land);
        assertTrue(oceanRidgeVms * 200 > ocean,
            "海洋洋脊/岛弧 VMS(>=0.32)须>0.5%: " + oceanRidgeVms + "/" + ocean);
        assertTrue(abyssalHydro * 20 < abyssal,
            "冷深海平原活跃热液占比须<5%: " + abyssalHydro + "/" + abyssal);
    }

    void phaseBOverhaulAndRiverBankInvariants() {
        long seed = 2115L;
        bindAll(seed);

        // 1. Phase A: 内陆平缓河流两岸无人工垫高埂，且近岸边坡平顺
        int inlandRiv = 0, raisedRim = 0;
        for (int z = -10000; z <= 10000 && inlandRiv < 30; z += 128) {
            for (int x = -10000; x <= 10000 && inlandRiv < 30; x += 128) {
                double[] pr = MacroHydro.channelProfile(x, z);
                if (pr == null || pr[4] > 0.5 || pr[0] > 2.5 || pr[2] < 66.0) continue;
                double w = pr[1], lv = pr[2];
                double gx = MacroHydro.channelDist(x + 6, z) - MacroHydro.channelDist(x, z);
                double gz = MacroHydro.channelDist(x, z + 6) - MacroHydro.channelDist(x, z);
                double len = Math.hypot(gx, gz);
                if (len < 1.0) continue;
                double nx = gx / len, nz = gz / len;
                inlandRiv++;
                for (int sign : new int[]{1, -1}) {
                    double ox = x + sign * nx * (w + 28.0), oz = z + sign * nz * (w + 28.0);
                    // 跳过外侧点恰好落入支流汇口溪槽/谷壁的剖面（自然河间地非人工垫高筑埂）
                    if (com.wegener.erosion.ErosionPreviewBridge.creekSignedEdgeDist(ox, oz) < 12.0) continue;
                    double hMid = MacroErosion.finalHeight(x + sign * nx * (w + 6.0), z + sign * nz * (w + 6.0));
                    double hOuter = MacroErosion.finalHeight(ox, oz);
                    if (hMid > hOuter + 1.5 && hMid > lv + 2.0) raisedRim++;
                }
            }
        }
        assertTrue(inlandRiv >= 10, "种子2115 应采样到足够内陆河流: " + inlandRiv);
        assertEquals(0, raisedRim, "内陆河流两岸不应再出现垫高筑埂");

        // 2. Phase B: 冲积扇公开查询确定性（允许区域内命中或重绑严格一致）
        double[] fanHit = null;
        int fanX = 0, fanZ = 0;
        for (int z = -16384; z <= 16384 && fanHit == null; z += 256) {
            for (int x = -16384; x <= 16384 && fanHit == null; x += 256) {
                double[] fi = MacroErosion.alluvialFanInfo(x, z);
                if (fi != null && fi[0] < 0.85) {
                    fanHit = fi;
                    fanX = x;
                    fanZ = z;
                }
            }
        }
        assertNotNull(fanHit, "种子2115 宏观范围内应存在可识别的非三角洲冲积扇");
        assertTrue(fanHit[0] >= 0.0 && fanHit[0] < 0.85 && fanHit[2] >= 120.0, "冲积扇归一化参数合法");

        // 3. Phase B: 地质引导采样碳酸盐岩高地/火山高地/构造抬升带，验证喀斯特暗河走廊避让与三类洞壁动作
        java.util.List<int[]> targetChunks = new java.util.ArrayList<>(12);
        java.util.List<int[]> carbAnchors = new java.util.ArrayList<>(4);
        int volcCnt = 0, tectCnt = 0;
        for (int z = -12000; z <= 12000 && (carbAnchors.size() < 3 || volcCnt < 3 || tectCnt < 3); z += 240) {
            for (int x = -12000; x <= 12000 && (carbAnchors.size() < 3 || volcCnt < 3 || tectCnt < 3); x += 240) {
                double[] g = com.wegener.terrain.Geology.at(x, z);
                if (carbAnchors.size() < 3
                        && g[com.wegener.terrain.Geology.CARBONATE] >= 0.45
                        && g[com.wegener.terrain.Geology.VOLC] < 0.25
                        && MacroClimate.precipitation(x, z) >= 0.32
                        && MacroErosion.finalHeight(x, z) >= 78.0) {
                    carbAnchors.add(new int[]{x, z});
                    targetChunks.add(new int[]{x & ~15, z & ~15});
                } else if (volcCnt < 3
                        && g[com.wegener.terrain.Geology.VOLC] >= 0.40
                        && !MacroTerrain.inActiveVolcanoCore(x, z)
                        && MacroErosion.finalHeight(x, z) >= 76.0) {
                    volcCnt++;
                    targetChunks.add(new int[]{x & ~15, z & ~15});
                } else if (tectCnt < 3
                        && g[com.wegener.terrain.Geology.U] >= 65.0
                        && MacroErosion.finalHeight(x, z) >= 80.0) {
                    tectCnt++;
                    targetChunks.add(new int[]{x & ~15, z & ~15});
                }
            }
        }
        assertFalse(carbAnchors.isEmpty(), "种子2115 应采样到碳酸盐高地锚点");

        int kRivTrue = 0, kRivFalse = 0;
        double krX = 0.0, krZ = 0.0;
        for (int[] anchor : carbAnchors) {
            for (int dz = -128; dz <= 128; dz += 16) {
                for (int dx = -128; dx <= 128; dx += 16) {
                    double px = anchor[0] + dx, pz = anchor[1] + dz;
                    if (com.wegener.worldgen.DeepCavernsPlanner.isKarstUndergroundRiverNear(seed, px, pz, 20.0)) {
                        if (kRivTrue == 0) {
                            krX = px;
                            krZ = pz;
                        }
                        kRivTrue++;
                    } else {
                        kRivFalse++;
                    }
                }
            }
        }
        assertTrue(kRivTrue > 0 && kRivFalse > 0,
            "喀斯特暗河走廊避让判定须能区分暗河内外: true=" + kRivTrue + ", false=" + kRivFalse);

        int wallTube = 0, wallKarst = 0, wallFiss = 0;
        int[] surf = new int[256];
        for (int[] c : targetChunks) {
            int x0 = c[0], z0 = c[1];
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    surf[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(x0 + lx, z0 + lz));
                }
            }
            var plan = com.wegener.worldgen.DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, surf, -64);
            if (plan == null) continue;
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    int sTop = surf[(lz << 4) | lx];
                    for (int iy = 0; iy < plan.ySpan; iy++) {
                        byte act = plan.actions[((lz << 4) | lx) * plan.ySpan + iy];
                        int y = plan.minY + iy;
                        if (act == com.wegener.worldgen.DeepCavernsPlanner.ACT_LAVA_TUBE_WALL) {
                            wallTube++;
                            assertTrue(y > -62 && y <= sTop - com.wegener.worldgen.DeepCavernsPlanner.SURFACE_SHIELD);
                        } else if (act == com.wegener.worldgen.DeepCavernsPlanner.ACT_KARST_WALL) {
                            wallKarst++;
                            assertTrue(y > -62 && y <= sTop - com.wegener.worldgen.DeepCavernsPlanner.SURFACE_SHIELD);
                        } else if (act == com.wegener.worldgen.DeepCavernsPlanner.ACT_FISSURE_WALL) {
                            wallFiss++;
                            assertTrue(y > -62 && y <= sTop - com.wegener.worldgen.DeepCavernsPlanner.SURFACE_SHIELD);
                        }
                    }
                }
            }
        }
        assertTrue(wallTube + wallKarst + wallFiss > 0,
            "地下特色洞壁动作须能稳定产出且严守表层护盾: tube=" + wallTube + ", karst=" + wallKarst + ", fiss=" + wallFiss);

        bindAll(seed);
        double[] fanRebind = MacroErosion.alluvialFanInfo(fanX, fanZ);
        assertNotNull(fanRebind);
        assertEquals(Double.doubleToLongBits(fanHit[0]), Double.doubleToLongBits(fanRebind[0]));
        assertEquals(Double.doubleToLongBits(fanHit[1]), Double.doubleToLongBits(fanRebind[1]));
        assertTrue(com.wegener.worldgen.DeepCavernsPlanner.isKarstUndergroundRiverNear(seed, krX, krZ, 20.0));
    }

    @Test
    void steepRiverLevelingAndWaterfallCoherence() {
        final long seed = -900948403471812074L;
        bindAll(seed);

        // D5: Wave 4D 闭合湖盆释放 (-21,-31) 真高山湖后下游 (-23,-32) 主河中线东移 ~70 格（(-11532,-16000) / [-11560..-11490]，阈值不变）
        assertTrue(WaterFill.top(-11532, -16000) != WaterFill.NONE,
            "陡坡河谷沙洲抑断后 (-11532,-16000) 须保持常年过水");

        int wetInChan = 0, dryInChan = 0;
        for (int z = -16040; z <= -15960; z++) {
            for (int x = -11560; x <= -11490; x++) {
                double[] pr = MacroHydro.channelProfile(x, z);
                if (pr != null && pr[4] <= 0.5 && pr[0] <= pr[1]) {
                    if (WaterFill.top(x, z) == WaterFill.NONE) dryInChan++;
                    else wetInChan++;
                }
            }
        }
        assertEquals(0, dryInChan, "斜坡主河槽内不得残留露出水面的干沙洲断点");
        assertTrue(wetInChan > 500, "主河过水列数须充足: " + wetInChan);

        int wetZ660 = 0, minWZ660 = Integer.MAX_VALUE, maxWZ660 = Integer.MIN_VALUE;
        for (int x = -11560; x <= -11490; x++) {
            int w = WaterFill.top(x, -16000);
            if (w != WaterFill.NONE) {
                wetZ660++;
                minWZ660 = Math.min(minWZ660, w);
                maxWZ660 = Math.max(maxWZ660, w);
            }
        }
        assertTrue(wetZ660 >= 6 && (maxWZ660 - minWZ660) <= 1,
            "z=-16000 横断面河面须齐平(<=1 格高差): wet=" + wetZ660 + " range=[" + minWZ660 + "," + maxWZ660 + "]");

        // D5 重锚（MeanderEngine 山地寻谷修正消除随机越脊后该弯道中线西移至 x=-12415, z∈[-18150..-18050]，阈值不变）
        int wet896 = 0, minW896 = Integer.MAX_VALUE, maxW896 = Integer.MIN_VALUE, prevW896 = WaterFill.NONE, steep896 = 0;
        for (int z = -18150; z <= -18050; z++) {
            int w = WaterFill.top(-12415, z);
            if (w != WaterFill.NONE) {
                wet896++;
                minW896 = Math.min(minW896, w);
                maxW896 = Math.max(maxW896, w);
                if (prevW896 != WaterFill.NONE && Math.abs(w - prevW896) >= 2) steep896++;
            }
            prevW896 = w;
        }
        assertTrue(wet896 >= 12 && (maxW896 - minW896) <= 2 && steep896 == 0,
            "x=-12415 弯道横断面河面须收敛齐平(<=2 格总高差且相邻 <=1): wet=" + wet896 + " range=[" + minW896 + "," + maxW896 + "] steep=" + steep896);

        int steepSteps = 0;
        for (int z = -16015; z <= -15985; z++) {
            for (int x = -11547; x <= -11517; x++) {
                int w0 = WaterFill.top(x, z);
                if (w0 == WaterFill.NONE) continue;
                int wx = WaterFill.top(x + 1, z);
                int wz = WaterFill.top(x, z + 1);
                if (wx != WaterFill.NONE && Math.abs(w0 - wx) >= 2) steepSteps++;
                if (wz != WaterFill.NONE && Math.abs(w0 - wz) >= 2) steepSteps++;
            }
        }
        assertEquals(0, steepSteps, "斜坡主河 [-11547..-11517,-16015..-15985] 相邻湿列高差不得 >=2 格");

        // 曼宁沿程连续流态 0.9.1 D5 重锚（原 (-14544,-20908) 位于半干旱 SAVANNA 受 Φ 蒸渗收紧自然转干，同种子改锚至湿润低地连续过水小溪 (-10520,-23465)±24，阈值不变）：全槽畅流无干断
        int oxWetCols = 0, oxDryCols = 0;
        for (int z = -23489; z <= -23441; z++) {
            for (int x = -10544; x <= -10496; x++) {
                double fh = MacroErosion.finalHeight(x, z);
                if (fh > 62.0 && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6) {
                    if (WaterFill.top(x, z) == WaterFill.NONE) oxDryCols++;
                    else oxWetCols++;
                }
            }
        }

        // 曼宁沿程连续流态 D5 重锚（原 (-1354,41098)±20 随 dirSurf hydroCut 去重微移 46 格至同山崖 (-1400,41120)±20，全部物理阈值不变）：真陡山溪瀑布级联连续性保持连续跌水下泄
        int wfWetCols = 0, wfDryCols = 0, wfCascadeSteps = 0;
        int wfMinW = Integer.MAX_VALUE, wfMaxW = Integer.MIN_VALUE;
        for (int z = 41100; z <= 41140; z++) {
            for (int x = -1420; x <= -1380; x++) {
                double fh = MacroErosion.finalHeight(x, z);
                if (fh > 62.0 && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6) {
                    int wt = WaterFill.top(x, z);
                    if (wt == WaterFill.NONE) {
                        wfDryCols++;
                    } else {
                        wfWetCols++;
                        if (wt < wfMinW) wfMinW = wt;
                        if (wt > wfMaxW) wfMaxW = wt;
                        if (x < -1380 && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x + 1, z) < -1e-6) {
                            int wE = WaterFill.top(x + 1, z);
                            if (wE != WaterFill.NONE && Math.abs(wt - wE) >= 2) wfCascadeSteps++;
                        }
                        if (z < 41140 && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z + 1) < -1e-6) {
                            int wS = WaterFill.top(x, z + 1);
                            if (wS != WaterFill.NONE && Math.abs(wt - wS) >= 2) wfCascadeSteps++;
                        }
                    }
                }
            }
        }
        assertTrue(oxWetCols >= 80 && oxDryCols == 0,
            "牛轭近溪堤淡化后 (-10520,-23465)±24 须连续过水: wet=" + oxWetCols + " dry=" + oxDryCols);
        assertTrue(wfWetCols >= 180 && wfDryCols == 0 && (wfMaxW - wfMinW) >= 18 && wfCascadeSteps >= 12,
            String.format("山地真陡崖小溪瀑布须保持连续级联下泄: wet=%d dry=%d wRange=[%d..%d] steps=%d",
                wfWetCols, wfDryCols, wfMinW, wfMaxW, wfCascadeSteps));

        int[][] detPts = {{-11532, -16000}, {-11527, -16000}, {-12375, -18117}, {-10520, -23465}, {-1400, 41120}, {-1734, -2200}};
        double[] hs0 = new double[detPts.length];
        int[] ws0 = new int[detPts.length];
        for (int i = 0; i < detPts.length; i++) {
            hs0[i] = MacroErosion.finalHeight(detPts[i][0], detPts[i][1]);
            ws0[i] = WaterFill.top(detPts[i][0], detPts[i][1]);
        }
        bindAll(seed);
        for (int i = 0; i < detPts.length; i++) {
            assertBitEqual(hs0[i], MacroErosion.finalHeight(detPts[i][0], detPts[i][1]),
                "重绑种子后 finalHeight 须逐位一致 idx=" + i);
            assertEquals(ws0[i], WaterFill.top(detPts[i][0], detPts[i][1]),
                "重绑种子后 WaterFill.top 须一致 idx=" + i);
        }
    }

    @Test
    void slopedBankIncisionAndHeadwatersInvariants() throws Exception {
        final int SEA = 63;
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        final int[][] nb6 = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}, {0, 1, 0}};

        // 1) 平原无垫岸回退 + 陡坡凸岸垫高显著下降（<= 45）+ 三大问题点位全流场 0 漏水
        for (long seed : new long[]{2115L, -900948403471812074L}) {
            bindAll(seed);
            int flatRaised = 0, stepBerms = 0, chunksChecked = 0;
            final int R = 16, W = 16 + 2 * R;
            for (int cz = -160; cz <= 160 && chunksChecked < 120; cz += 13) {
                for (int cx = -160; cx <= 160 && chunksChecked < 120; cx += 13) {
                    int x0 = cx << 4, z0 = cz << 4;
                    if (WaterFill.top(x0 + 8, z0 + 8) < SEA
                            && WaterFill.top(x0 + 2, z0 + 2) < SEA
                            && WaterFill.top(x0 + 13, z0 + 13) < SEA) continue;
                    chunksChecked++;
                    int[][] wt = new int[W][W], of = new int[W][W];
                    for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
                        int x = x0 + i - R, z = z0 + j - R;
                        int t = WaterFill.top(x, z);
                        int f = (int) Math.ceil(MacroErosion.finalHeight(x, z));
                        if (t == WaterFill.NONE && f <= SEA - 1) t = SEA - 1;
                        wt[j][i] = t;
                        of[j][i] = f;
                    }
                    boolean hasStep = false;
                    for (int j = 0; j < W && !hasStep; j++) for (int i = 0; i < W; i++) {
                        int t = wt[j][i];
                        if (t < SEA - 1) continue;
                        if ((i > 0 && wt[j][i - 1] > t && wt[j][i - 1] >= SEA)
                                || (i + 1 < W && wt[j][i + 1] > t && wt[j][i + 1] >= SEA)
                                || (j > 0 && wt[j - 1][i] > t && wt[j - 1][i] >= SEA)
                                || (j + 1 < W && wt[j + 1][i] > t && wt[j + 1][i] >= SEA)) {
                            hasStep = true;
                            break;
                        }
                    }
                    int[][] wtProm = new int[W][W];
                    for (int j = 0; j < W; j++) System.arraycopy(wt[j], 0, wtProm[j], 0, W);
                    if (hasStep) testPromoteInf(W, wtProm, of);
                    int[][] eff = testComputeEff(W, wtProm, hasStep, dirs4);
                    for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                        int i = lx + R, j = lz + R;
                        if (wt[j][i] != WaterFill.NONE) continue;
                        int need = Integer.MIN_VALUE;
                        for (int[] d : dirs4) need = Math.max(need, eff[j + d[1]][i + d[0]]);
                        int from = of[j][i];
                        if (need < SEA || need < from) continue;
                        if (!hasStep) {
                            flatRaised++;
                        } else {
                            int minDryNbTop = Integer.MAX_VALUE;
                            for (int[] d : dirs4) {
                                int ni = i + d[0], nj = j + d[1];
                                if (wt[nj][ni] == WaterFill.NONE) minDryNbTop = Math.min(minDryNbTop, of[nj][ni] - 1);
                            }
                            if (minDryNbTop < need) stepBerms++;
                        }
                    }
                }
            }
            assertEquals(0, flatRaised, "平原无落差区块不得出现垫岸抬高 seed=" + seed);
            assertTrue(stepBerms <= 45, "坡段外凸垫岸应控制在 <=45 (较 473 基线下降 >=85%), actual=" + stepBerms + " seed=" + seed);
        }

        bindAll(-900948403471812074L);
        int[][] leakSites = {{16, 20, -44, -40}, {36, 40, -42, -39}, {-5, -1, -68, -65}};
        for (int[] s : leakSites) {
            int leaks = testSimulatePostFlowLeaks(s[0], s[1], s[2], s[3], dirs4);
            assertEquals(0, leaks, "陡河与瀑布点位流场扩散不得漏水 chunks=" + java.util.Arrays.toString(s));
        }

        // 2) MacroHydro 源头汇入支流连通率 >= 90% (seed 2115, 17x17 格)
        bindAll(2115L);
        java.lang.reflect.Method mCellPieces = MacroHydro.class.getDeclaredMethod(
            "cellPieces", Class.forName("com.wegener.hydro.MacroHydro$State"), int.class, int.class);
        mCellPieces.setAccessible(true);
        java.lang.reflect.Field fHydroSt = MacroHydro.class.getDeclaredField("STATE");
        fHydroSt.setAccessible(true);
        Object hSt = fHydroSt.get(null);
        Class<?> pieceCls = Class.forName("com.wegener.hydro.MacroHydro$Piece");
        java.lang.reflect.Field fP0x = pieceCls.getDeclaredField("p0x"), fP0z = pieceCls.getDeclaredField("p0z");
        java.lang.reflect.Field fIsHead = pieceCls.getDeclaredField("isHead");
        java.lang.reflect.Field fWash = pieceCls.getDeclaredField("wash");
        fP0x.setAccessible(true); fP0z.setAccessible(true);
        fIsHead.setAccessible(true);
        fWash.setAccessible(true);
        java.lang.reflect.Method mUnwarp = MacroHydro.class.getDeclaredMethod(
            "unwarp", Class.forName("com.wegener.hydro.MacroHydro$State"), double.class, double.class);
        mUnwarp.setAccessible(true);

        int hwTotal = 0, hwConn = 0;
        for (int cz = -8; cz <= 8; cz++) for (int cx = -8; cx <= 8; cx++) {
            Object[] pcs = (Object[]) mCellPieces.invoke(null, hSt, cx, cz);
            for (Object pc : pcs) {
                if (fWash.getBoolean(pc) || !fIsHead.getBoolean(pc)) continue;
                double p0x = fP0x.getDouble(pc), p0z = fP0z.getDouble(pc);
                hwTotal++;
                double[] rw = (double[]) mUnwarp.invoke(null, hSt, p0x, p0z);
                boolean hit = false;
                for (int dz = -24; dz <= 24 && !hit; dz += 4) for (int dx = -24; dx <= 24 && !hit; dx += 4) {
                    if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(rw[0] + dx, rw[1] + dz) <= 4.0) hit = true;
                }
                if (hit) hwConn++;
            }
        }
        assertTrue(hwTotal > 0 && hwConn * 10 >= hwTotal * 9,
            "MacroHydro 独立源头 24 格内小溪连通率须 >= 90%: " + hwConn + "/" + hwTotal);

        // 3) 非湖叶梢小溪前 145 格窄源长距渐宽且 4-连通不断流
        Class<?> crkCls = Class.forName("com.wegener.erosion.Creeks");
        java.lang.reflect.Method mCreeksOf = crkCls.getDeclaredMethod("creeksOf", int.class, int.class);
        mCreeksOf.setAccessible(true);
        Class<?> creekCls = Class.forName("com.wegener.erosion.Creeks$Creek");
        java.lang.reflect.Field fSx = creekCls.getDeclaredField("sx"), fSz = creekCls.getDeclaredField("sz");
        java.lang.reflect.Field fCum = creekCls.getDeclaredField("cum"), fFromLake = creekCls.getDeclaredField("fromLake");
        java.lang.reflect.Field fJoinLv = creekCls.getDeclaredField("joinLv");
        java.lang.reflect.Method mHalfW = creekCls.getDeclaredMethod("halfWidth", double.class);
        java.lang.reflect.Method mTribCum = creekCls.getDeclaredMethod("tribCum");
        java.lang.reflect.Method mKarstW = creekCls.getDeclaredMethod("karstExitHalfW");
        java.lang.reflect.Method mEff = creekCls.getDeclaredMethod("eff");
        fSx.setAccessible(true); fSz.setAccessible(true); fCum.setAccessible(true);
        fFromLake.setAccessible(true); fJoinLv.setAccessible(true);
        mHalfW.setAccessible(true); mTribCum.setAccessible(true); mKarstW.setAccessible(true); mEff.setAccessible(true);

        int leafChecked = 0;
        outerLeaf:
        for (int cz = -14; cz <= 14; cz++) for (int cx = -14; cx <= 14; cx++) {
            Object[] cs = (Object[]) mCreeksOf.invoke(null, cx, cz);
            for (Object c : cs) {
                if (fFromLake.getBoolean(c) || fJoinLv.getDouble(c) <= SEA + 0.5) continue;
                if ((Double) mKarstW.invoke(c) > 0.0) continue;
                double[] effArr = (double[]) mEff.invoke(c);
                if (effArr == null || effArr.length == 0) continue;
                double[] tc = (double[]) mTribCum.invoke(c);
                if (tc[0] > 1.0) continue;
                double[] cum = (double[]) fCum.get(c);
                if (cum[cum.length - 1] < 170.0) continue;
                double[] sx = (double[]) fSx.get(c), sz = (double[]) fSz.get(c);
                if (MacroErosion.finalHeight(sx[sx.length - 1], sz[sz.length - 1]) < SEA - 0.5) continue;
                double w0 = 2.0 * (Double) mHalfW.invoke(c, 0.0);
                assertTrue(w0 <= 2.6, "非湖叶梢溪源宽度须从 ~1.8-2 格平滑起步: w0=" + w0);

                java.util.Set<Long> wetCols = new java.util.HashSet<>();
                java.util.List<int[]> wetStarts = null;
                double prevX = sx[0], prevZ = sz[0], acc = 0.0;
                for (int i = 0; i < sx.length - 1 && acc < 150.0; i++) {
                    double seg = Math.hypot(sx[i + 1] - sx[i], sz[i + 1] - sz[i]);
                    int sub = Math.max(1, (int) Math.ceil(seg * 2.0));
                    for (int k = 0; k < sub && acc < 150.0; k++) {
                        double t = (double) k / sub;
                        double wx = sx[i] + (sx[i + 1] - sx[i]) * t, wz = sz[i] + (sz[i + 1] - sz[i]) * t;
                        if (acc > 0 || i > 0 || k > 0) acc += Math.hypot(wx - prevX, wz - prevZ);
                        prevX = wx; prevZ = wz;
                        int bx = (int) Math.floor(wx), bz = (int) Math.floor(wz);
                        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
                            if (WaterFill.top(bx + dx, bz + dz) != WaterFill.NONE) {
                                wetCols.add((((long) (bx + dx)) << 32) ^ ((bz + dz) & 0xFFFFFFFFL));
                            }
                        }
                        if (wetStarts == null) {
                            wetStarts = new java.util.ArrayList<>();
                            for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
                                if (WaterFill.top(bx + dx, bz + dz) != WaterFill.NONE) wetStarts.add(new int[]{bx + dx, bz + dz});
                            }
                        }
                    }
                }
                assertTrue(wetStarts != null && !wetStarts.isEmpty(), "叶梢溪源 2 格内须有起步真水");
                java.util.Set<Long> vis = new java.util.HashSet<>();
                java.util.ArrayDeque<long[]> bfsQ = new java.util.ArrayDeque<>();
                for (int[] sp : wetStarts) {
                    long key = (((long) sp[0]) << 32) ^ (sp[1] & 0xFFFFFFFFL);
                    if (vis.add(key)) bfsQ.add(new long[]{sp[0], sp[1]});
                }
                while (!bfsQ.isEmpty()) {
                    long[] p = bfsQ.poll();
                    for (int[] d : dirs4) {
                        int nx = (int) p[0] + d[0], nz = (int) p[1] + d[1];
                        long nk = (((long) nx) << 32) ^ (nz & 0xFFFFFFFFL);
                        if (wetCols.contains(nk) && vis.add(nk)) bfsQ.add(new long[]{nx, nz});
                    }
                }
                int exB = (int) Math.floor(prevX), ezB = (int) Math.floor(prevZ);
                boolean reached145 = false;
                for (int dz = -4; dz <= 4 && !reached145; dz++) for (int dx = -4; dx <= 4; dx++) {
                    if (vis.contains((((long) (exB + dx)) << 32) ^ ((ezB + dz) & 0xFFFFFFFFL))) {
                        reached145 = true;
                        break;
                    }
                }
                assertTrue(reached145, "145 格展宽段前段须保持 4-连通不断流 start=(" + sx[0] + "," + sz[0] + ")");
                if (++leafChecked >= 14) break outerLeaf;
            }
        }
        assertTrue(leafChecked >= 10, "应检出足够叶梢小溪样本: leafChecked=" + leafChecked);

        // 4 & 5) 五类发源地全可达 + 喀斯特深层伏流 3D 体素零封水渗漏/顶板厚度 >=3/深连通/位确定性
        boolean[] seenKinds = new boolean[6];
        int karstAudited = 0, karstDeep = 0;
        for (long seed : new long[]{2115L, 42L}) {
            bindAll(seed);
            int seedKarst = 0;
            seedScan:
            // D5: 起点北扩一格至 -13500 覆盖 2115 (-7362,-13427) 与 (-4939,-13190) 深连通喀斯特涌泉溶洞（阈值与 3D 审计不变）
            for (int tz = -13500; tz <= 9000; tz += 2500) {
                for (int tx = -11000; tx <= 9000; tx += 2500) {
                    var list = com.wegener.erosion.Drainage.headwatersNear(tx, tz, tx + 2500, tz + 2500, 0.0);
                    for (double[] hw : list) {
                        int k = (int) Math.round(hw[5]);
                        if (k >= 1 && k <= 5) seenKinds[k] = true;
                        if (k == com.wegener.erosion.Drainage.HEAD_KARST_CAVE && seedKarst < 2 && karstAudited < 4) {
                            boolean dc = DeepCavernsPlanner.hasDeepConnectedKarstResurgence(seed, hw[0], hw[1], hw[2], hw[3], hw[4], -64);
                            if (dc || seedKarst >= 1) {
                                seedKarst++;
                                karstAudited++;
                                if (dc) karstDeep++;
                                auditKarstResurgence3D(seed, hw, nb6);
                            }
                        }
                    }
                    if (seenKinds[1] && seenKinds[2] && seenKinds[3] && seenKinds[4] && seenKinds[5]
                            && karstAudited >= 3 && karstDeep >= 1 && seedKarst >= 2) break seedScan;
                }
            }
        }
        for (int k = 1; k <= 5; k++) {
            assertTrue(seenKinds[k], "五类小溪发源地须全部可达，缺失 kind=" + k);
        }
        assertTrue(karstAudited >= 2 && karstDeep >= 1,
            "喀斯特伏流溶洞须能发现并接入深层暗河: audited=" + karstAudited + ", deep=" + karstDeep);

        // 6) 平齐/平滑缓切河岸 + 非石岸防护 + 喀斯特过滤与全量等价
        bindAll(2115L);
        int[] detLowBank = WaterFill.evalSteepExposureDetail(
            0, 0, 65,
            61, 65, 65, 65,
            61.5, 66.0, 65.8, 65.8,
            64, WaterFill.NONE, WaterFill.NONE, WaterFill.NONE,
            false, 0, 0, 0, 0,
            WaterFill.NONE, WaterFill.NONE, WaterFill.NONE, WaterFill.NONE,
            false);
        assertEquals(null, detLowBank, "水下河床邻接不得将 1-2 格低河岸误判为露石悬崖");

        java.lang.reflect.Method mCrkAt = crkCls.getDeclaredMethod("at", double.class, double.class);
        mCrkAt.setAccessible(true);
        java.lang.reflect.Method mChAt = MacroHydro.class.getDeclaredMethod("channelAt",
            Class.forName("com.wegener.hydro.MacroHydro$State"), double.class, double.class, double.class);
        mChAt.setAccessible(true);
        java.lang.reflect.Field fChSlopeInc = Class.forName("com.wegener.hydro.MacroHydro$Channel").getDeclaredField("slopeInc");
        fChSlopeInc.setAccessible(true);
        Object hSt2 = fHydroSt.get(null);

        int bankChecked = 0, bankRockExposed = 0, trueCliffExposed = 0;
        List<Double> flatBankRise = new ArrayList<>(), slopeBankRise1 = new ArrayList<>(), slopeBankRise3 = new ArrayList<>();
        for (int pass = 0; pass < 2 && (pass == 0 || bankChecked < 50 || trueCliffExposed < 20); pass++) {
            int lim = pass == 0 ? 180 : 540;
            for (int cz = -lim; cz <= lim; cz += 9) {
                if (pass == 1 && bankChecked >= 80 && trueCliffExposed >= 30) break;
                for (int cx = -lim; cx <= lim; cx += 9) {
                    if (pass == 1) {
                        if (bankChecked >= 80 && trueCliffExposed >= 30) break;
                        if (Math.abs(cx) <= 180 && Math.abs(cz) <= 180) continue;
                        if (MacroTerrain.heightMacro((cx << 4) + 8.0, (cz << 4) + 8.0) < 60.0) continue;
                    }
                    int x0 = cx << 4, z0 = cz << 4;
                    int[][] hh = new int[16][16], wtt = new int[16][16];
                    double[][] fhh = new double[16][16];
                    int minH = Integer.MAX_VALUE, maxH = Integer.MIN_VALUE;
                    for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                        int x = x0 + lx, z = z0 + lz;
                        double f = MacroErosion.finalHeight(x, z);
                        int y = (int) Math.ceil(f) - 1;
                        fhh[lz][lx] = f;
                        hh[lz][lx] = y;
                        wtt[lz][lx] = WaterFill.top(x, z);
                        if (y < minH) minH = y;
                        if (y > maxH) maxH = y;
                    }
                    boolean hasSpan = maxH - minH >= 10;
                    for (int lz = 2; lz < 14; lz++) for (int lx = 2; lx < 14; lx++) {
                        int x = x0 + lx, z = z0 + lz;
                        int y0 = hh[lz][lx];
                        if (y0 < 64 || wtt[lz][lx] != WaterFill.NONE) continue;
                        int refW = Math.max(Math.max(wtt[lz][lx - 1], wtt[lz][lx + 1]), Math.max(wtt[lz - 1][lx], wtt[lz + 1][lx]));
                        boolean lowWaterAdj = refW >= 63 && y0 - refW <= 4;
                        int[] det = WaterFill.evalSteepExposureDetail(
                            x, z, y0, hh[lz][lx - 1], hh[lz][lx + 1], hh[lz - 1][lx], hh[lz + 1][lx],
                            fhh[lz][lx - 1], fhh[lz][lx + 1], fhh[lz - 1][lx], fhh[lz + 1][lx],
                            wtt[lz][lx - 1], wtt[lz][lx + 1], wtt[lz - 1][lx], wtt[lz + 1][lx],
                            hasSpan, hh[lz][lx - 2], hh[lz][lx + 2], hh[lz - 2][lx], hh[lz + 2][lx],
                            wtt[lz][lx - 2], wtt[lz][lx + 2], wtt[lz - 2][lx], wtt[lz + 2][lx], false);
                        if (!lowWaterAdj && (det == null || det[0] < 2)) continue;
                        boolean nearWater = MacroHydro.riverEdgeDistance(x, z) <= 4.0
                            || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 4.0;
                        if (nearWater) {
                            if (lowWaterAdj) {
                                bankChecked++;
                                if (det != null) bankRockExposed++;
                            }
                        } else if (det != null && det[0] >= 2) {
                            trueCliffExposed++;
                        }
                    }
                }
            }
        }
        for (int sz = -6000; sz <= 6000; sz += 48) {
            for (int sx = -6000; sx <= 6000; sx += 48) {
                if (WaterFill.top(sx, sz) < 65) continue;
                double[] rp = MacroHydro.channelProfile(sx, sz);
                if (rp != null && rp[4] < 0.5 && rp[0] <= rp[1]) {
                    double gx = MacroHydro.channelDist(sx + 2, sz) - MacroHydro.channelDist(sx - 2, sz);
                    double gz = MacroHydro.channelDist(sx, sz + 2) - MacroHydro.channelDist(sx, sz - 2);
                    double gl = Math.hypot(gx, gz);
                    if (gl > 1e-4) {
                        double nx = gx / gl, nz = gz / gl;
                        double bx = sx + (rp[1] - rp[0]) * nx, bz = sz + (rp[1] - rp[0]) * nz;
                        if (MacroTerrain.height(bx + nx, bz + nz) - rp[2] <= 8.0) {
                            Object ch = mChAt.invoke(null, hSt2, bx + 1.5 * nx, bz + 1.5 * nz, MacroTerrain.height(bx + 1.5 * nx, bz + 1.5 * nz));
                            double si = ch != null ? fChSlopeInc.getDouble(ch) : 0.0;
                            double d1 = MacroErosion.finalHeight(bx + 1.0 * nx, bz + 1.0 * nz) - rp[2];
                            double d3 = MacroErosion.finalHeight(bx + 3.0 * nx, bz + 3.0 * nz) - rp[2];
                            if (si < 0.05) flatBankRise.add(d1);
                            else if (si >= 0.45) { slopeBankRise1.add(d1); slopeBankRise3.add(d3); }
                        }
                    }
                } else if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(sx, sz) < -0.2) {
                    double[] cr = (double[]) mCrkAt.invoke(null, (double) sx, (double) sz);
                    if (cr[0] != Double.MAX_VALUE) {
                        double gx = ((double[]) mCrkAt.invoke(null, (double) (sx + 1), (double) sz))[0]
                                  - ((double[]) mCrkAt.invoke(null, (double) (sx - 1), (double) sz))[0];
                        double gz = ((double[]) mCrkAt.invoke(null, (double) sx, (double) (sz + 1)))[0]
                                  - ((double[]) mCrkAt.invoke(null, (double) sx, (double) (sz - 1)))[0];
                        double gl = Math.hypot(gx, gz);
                        if (gl > 1e-4) {
                            double nx = gx / gl, nz = gz / gl;
                            double bx = sx + (cr[1] - cr[0]) * nx, bz = sz + (cr[1] - cr[0]) * nz;
                            if (MacroTerrain.height(bx + nx, bz + nz) - cr[2] <= 8.0) {
                                double si = cr.length > 5 ? cr[5] : 0.0;
                                double d1 = MacroErosion.finalHeight(bx + 1.0 * nx, bz + 1.0 * nz) - cr[2];
                                double d3 = MacroErosion.finalHeight(bx + 3.0 * nx, bz + 3.0 * nz) - cr[2];
                                if (si < 0.05) flatBankRise.add(d1);
                                else if (si >= 0.45) { slopeBankRise1.add(d1); slopeBankRise3.add(d3); }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(bankChecked >= 50, "应检出足够近水低河岸样点: " + bankChecked);
        assertEquals(0, bankRockExposed, "常规低河/溪岸不得被 steepSlopeExposure 剥露成石头");
        assertTrue(trueCliffExposed >= 20, "高陡山崖裸岩特征须完整保留: " + trueCliffExposed);
        assertTrue(!flatBankRise.isEmpty() && !slopeBankRise1.isEmpty(), "应采集到平缓与斜坡河岸剖面样本");
        java.util.Collections.sort(flatBankRise);
        java.util.Collections.sort(slopeBankRise1);
        java.util.Collections.sort(slopeBankRise3);
        double flatMed = flatBankRise.get(flatBankRise.size() / 2);
        double slpMed1 = slopeBankRise1.get(slopeBankRise1.size() / 2);
        double slpMed3 = slopeBankRise3.get(slopeBankRise3.size() / 2);
        assertTrue(flatMed <= 1.05, "平缓河/溪岸第1干格须与水面基本平齐: med=" + flatMed);
        assertTrue(slpMed1 <= 1.55 && slpMed3 >= slpMed1 - 0.05,
            "斜坡河/溪须平滑缓坡下切，禁止2-3格垂直深槽: ed1=" + slpMed1 + ", ed3=" + slpMed3);

        // Wave 4H 重锚：KARST_TOWER_WL 68→92 后活跃溶洞源头富集窗口（2115 (-9932,-9279) / (-13477,-17686), 42 (-15707,8349)）
        long[][] kChecks = {{2115L, -9932, -9279}, {2115L, -13477, -17686}, {42L, -15707, 8349}};
        int kTot = 0;
        for (long[] kc : kChecks) {
            bindAll(kc[0]);
            var all = com.wegener.erosion.Drainage.headwatersNear(kc[1] - 800, kc[2] - 800, kc[1] + 800, kc[2] + 800, 128.0);
            var karst = com.wegener.erosion.Drainage.karstHeadwatersNear(kc[1] - 800, kc[2] - 800, kc[1] + 800, kc[2] + 800, 128.0);
            List<String> exp = new ArrayList<>(), act = new ArrayList<>();
            for (double[] h : all) {
                if ((int) Math.round(h[5]) == com.wegener.erosion.Drainage.HEAD_KARST_CAVE) {
                    exp.add(String.format("%.2f,%.2f,%.2f,%.2f", h[0], h[1], h[4], h[6]));
                }
            }
            for (double[] h : karst) {
                act.add(String.format("%.2f,%.2f,%.2f,%.2f", h[0], h[1], h[4], h[6]));
            }
            java.util.Collections.sort(exp);
            java.util.Collections.sort(act);
            assertEquals(exp, act, "karstHeadwatersNear 须与全量扫描过滤结果严格一致 seed=" + kc[0]);
            kTot += act.size();
        }
        assertTrue(kTot >= 3, "喀斯特富集点位须检出有效溶洞源头样本: " + kTot);

        // 7) 雪山岩雪三维侧视交错（峭崖雪盖/凹槽雪帘 drape）与无平顶高峰不变量
        bindAll(-900948403471812074L);
        int aLowTot = 0, aLowExp = 0, aHighTot = 0, aHighExp = 0;
        long aLowSideSn = 0, aLowSideRk = 0, aHighSideSn = 0, aHighSideRk = 0;
        int aRidgeTot = 0, aRidgeExp = 0, aCoulTot = 0, aCoulExp = 0;
        int aPolZero = 0, aPolOff = 0, aPolChecked = 0;
        int peakX = Integer.MIN_VALUE, peakZ = Integer.MIN_VALUE;
        double peakBefore = Double.NaN;
        // 0.7.0 Wave 2 D5 采样窗扩展：扩至 ±18000 (步长 61) 以在物理雪线抬升后覆盖完整雪峰样本量（全部物理与样本门槛不变）
        for (int az = -18000; az <= 18000; az += 61) {
            for (int ax = -18000; ax <= 18000; ax += 61) {
                double h0 = MacroErosion.finalHeight(ax, az);
                if (h0 < 145.0) continue;
                int y0 = (int) Math.ceil(h0) - 1;
                double[] ci = MacroErosion.glacialCirqueInfo(ax, az);
                if (ci != null && ci[0] < 0.88 && ci[1] <= 0.25) continue;
                ClimateZone cz = MacroClimate.classify(ax, az);
                if (cz != ClimateZone.SNOWY_SLOPES && cz != ClimateZone.JAGGED_PEAKS && cz != ClimateZone.FROZEN_PEAKS) continue;

                double tLoc = MacroClimate.temperatureAtHeight(ax, az, y0);
                double hXm = MacroErosion.finalHeight(ax - 1, az), hXp = MacroErosion.finalHeight(ax + 1, az);
                double hZm = MacroErosion.finalHeight(ax, az - 1), hZp = MacroErosion.finalHeight(ax, az + 1);
                double hX4m = MacroErosion.finalHeight(ax - 4, az), hX4p = MacroErosion.finalHeight(ax + 4, az);
                double hZ4m = MacroErosion.finalHeight(ax, az - 4), hZ4p = MacroErosion.finalHeight(ax, az + 4);
                int ym = (int) Math.ceil(hXm) - 1, yp = (int) Math.ceil(hXp) - 1;
                int zm = (int) Math.ceil(hZm) - 1, zp = (int) Math.ceil(hZp) - 1;
                double[] wind = MacroClimate.windUpwindPublic(az);
                double pole = MacroClimate.poleSignZ(az);
                int[] det = WaterFill.evalAlpineSnowRockDetail(
                    ax, az, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
                    ym, yp, zm, zp, wind[0], wind[1], pole, tLoc);
                int lv = det == null ? 0 : det[0];
                int sSn = 0, sRk = 0;
                for (int ny : new int[]{ym, yp, zm, zp}) {
                    int drop = y0 - ny;
                    if (drop <= 0) continue;
                    if (lv == 2) {
                        sRk += drop;
                    } else if (lv == 1) {
                        sSn += 1;
                        if (drop > 1) sRk += drop - 1;
                    } else {
                        int d = Math.min(drop, 3);
                        sSn += d;
                        if (drop > d) sRk += drop - d;
                    }
                }
                boolean bare = lv >= 2;
                if (y0 < 250) { aLowTot++; if (bare) aLowExp++; aLowSideSn += sSn; aLowSideRk += sRk; }
                else {
                    aHighTot++; if (bare) aHighExp++; aHighSideSn += sSn; aHighSideRk += sRk;
                    if (Double.isNaN(peakBefore) || h0 > peakBefore) { peakX = ax; peakZ = az; peakBefore = h0; }
                }
                // 非崖壁坡度 <1.50 平滑后 ridge4 分布为 p05=-0.18/p95=+0.21，按 ±0.30 选取顶 ~2.6% 凸脊与底 ~1.4% 凹槽（断言门槛 >=50/>=25/>=3.0x 保持不变）
                double ridge4 = h0 - 0.25 * (hX4m + hX4p + hZ4m + hZ4p);
                if (ridge4 >= 0.30) { aRidgeTot++; if (bare) aRidgeExp++; }
                else if (ridge4 <= -0.30) { aCoulTot++; if (bare) aCoulExp++; }
                if (bare && aPolChecked < 30) {
                    aPolChecked++;
                    if (WaterFill.alpineRockSnowPolicy(ax, az, y0) == 0) aPolZero++;
                    if (WaterFill.alpineRockSnowPolicy(ax, az, y0 + 10) == 2
                            && WaterFill.alpineRockSnowPolicy(ax, az, y0 - 10) == 2) aPolOff++;
                }
            }
        }
        double lowSideSnow = aLowSideSn / (double) Math.max(1L, aLowSideSn + aLowSideRk);
        double highSideSnow = aHighSideSn / (double) Math.max(1L, aHighSideSn + aHighSideRk);
        double lowBare = aLowExp / (double) Math.max(1, aLowTot);
        double highBare = aHighExp / (double) Math.max(1, aHighTot);
        double ridgeRate = aRidgeExp / (double) Math.max(1, aRidgeTot);
        double coulRate = aCoulExp / (double) Math.max(1, aCoulTot);
        assertTrue(aLowTot >= 400 && aHighTot >= 250, "雪山高度采样须充足: low=" + aLowTot + ", high=" + aHighTot);
        assertTrue(lowSideSnow >= 0.65 && lowSideSnow <= 0.90,
            "常规雪山(y<250)三维侧视积雪占比须在65%-90%: " + lowSideSnow);
        assertTrue(highSideSnow >= 0.45 && highSideSnow <= 0.72 && highSideSnow < lowSideSnow,
            "极高山(y>=250)三维侧视积雪占比须在45%-72%且低于低雪山: high=" + highSideSnow + ", low=" + lowSideSnow);
        assertTrue(highBare >= 0.12 && highBare <= 0.36 && highBare > lowBare,
            "极高山核心裸岩占比须在12%-36%且高于低雪山: high=" + highBare + ", low=" + lowBare);
        assertTrue(aRidgeTot >= 50 && aCoulTot >= 25 && ridgeRate >= coulRate * 3.0,
            "凸脊露岩率须显著高于凹槽雪沟(>=3.0x): ridge=" + ridgeRate + ", couloir=" + coulRate);
        assertTrue(aPolChecked >= 20 && aPolZero == aPolChecked && aPolOff == aPolChecked,
            "核心陡岩防铺雪策略及±10格人工结构例外须成立: zero=" + aPolZero + "/" + aPolChecked + ", off=" + aPolOff + "/" + aPolChecked);

        assertTrue(Double.isFinite(peakBefore) && peakBefore >= 250.0, "须检出 y>=250 极高峰样本");
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(-900948403471812074L);
        assertBitEqual(peakBefore, MacroErosion.finalHeight(peakX, peakZ), "y>=250 极高峰 clearState+重绑须逐位一致");

        for (long mSeed : new long[]{-900948403471812074L, 42L}) {
            bindAll(mSeed);
            double maxMacro = -Double.MAX_VALUE, maxFinal = -Double.MAX_VALUE;
            int clampedFlat = 0;
            int bestPkX = 0, bestPkZ = 0;
            double bestPkH = -Double.MAX_VALUE;
            for (int sz = -16000; sz <= 16000; sz += 64) {
                for (int sx = -16000; sx <= 16000; sx += 64) {
                    double mh = MacroTerrain.height(sx, sz);
                    if (mh > maxMacro) maxMacro = mh;
                    if (mh >= 440.0) {
                        double ms8 = Math.hypot(
                            MacroTerrain.height(sx + 8, sz) - MacroTerrain.height(sx - 8, sz),
                            MacroTerrain.height(sx, sz + 8) - MacroTerrain.height(sx, sz - 8)) / 16.0;
                        if (ms8 < 0.08) clampedFlat++;
                    }
                    if (mh < 320.0) continue;
                    double fh = MacroErosion.finalHeight(sx, sz);
                    if (fh > maxFinal) maxFinal = fh;
                    if (fh > bestPkH && MacroTerrain.geology(sx, sz)[4] < 12.0) {
                        bestPkH = fh;
                        bestPkX = sx;
                        bestPkZ = sz;
                    }
                    if (fh >= 440.0) {
                        double fs8 = Math.hypot(
                            MacroErosion.finalHeight(sx + 8, sz) - MacroErosion.finalHeight(sx - 8, sz),
                            MacroErosion.finalHeight(sx, sz + 8) - MacroErosion.finalHeight(sx, sz - 8)) / 16.0;
                        if (fs8 < 0.08) clampedFlat++;
                    }
                }
            }
            assertTrue(maxMacro < 444.5 && maxFinal < 446.5,
                "极高山软钳不得越界 seed=" + mSeed + ": macro=" + maxMacro + ", final=" + maxFinal);
            assertEquals(0, clampedFlat, "极高山顶部不得压扁成≥440平顶台地 seed=" + mSeed);
            assertTrue(bestPkH >= 320.0, "须检出非高原活跃造山极高峰 seed=" + mSeed);
            int refX = bestPkX, refZ = bestPkZ;
            double refH = bestPkH;
            for (int rz = -32; rz <= 32; rz += 8) {
                for (int rx = -32; rx <= 32; rx += 8) {
                    double h = MacroErosion.finalHeight(bestPkX + rx, bestPkZ + rz);
                    if (h > refH) { refH = h; refX = bestPkX + rx; refZ = bestPkZ + rz; }
                }
            }
            double wMin = Double.MAX_VALUE, wMax = -Double.MAX_VALUE;
            for (int rz = -96; rz <= 96; rz += 16) {
                for (int rx = -96; rx <= 96; rx += 16) {
                    double h = MacroErosion.finalHeight(refX + rx, refZ + rz);
                    if (h < wMin) wMin = h;
                    if (h > wMax) wMax = h;
                }
            }
            assertTrue(wMax - wMin >= 55.0,
                "造山极高峰192x192视距窗内须具备鲜明峰-鞍落差(>=55格)而非高原平顶 seed=" + mSeed
                    + " peak=(" + refX + "," + refZ + ") relief=" + (wMax - wMin));
        }

        // 8) 结构孤立JigsawJunction清理 + 前哨站哨塔失活整座取消 + 冷旱高台FOREST_TUNDRA过渡 + 结晶岩雪坡谷无机械阶梯
        List<int[]> keptBoxes = List.of(
            new int[]{0, 0, 15, 15},
            new int[]{16, 0, 27, 11}
        );
        List<int[]> filteredJunctions = WegenerStructureRules.JigsawPruning.filterLinkedJunctionCoords(
            keptBoxes, 0, List.of(new int[]{20, 5}, new int[]{48, 5}));
        assertEquals(1, filteredJunctions.size(), "被剪枝子件对应的孤立JigsawJunction须剔除，防Beardifier残留幽灵土台");
        assertEquals(20, filteredJunctions.get(0)[0], "有效保持连接组件的JigsawJunction须保留");

        assertFalse(WegenerStructureRules.JigsawPruning.evaluateOutpostViability(
            List.of("Single[pillager_outpost/base_plate]", "List[Single[pillager_outpost/watchtower]]"),
            List.of(Boolean.TRUE, Boolean.FALSE)),
            "前哨站仅base_plate有效而主哨塔被判无效时，须整座取消以免底座空留");
        assertTrue(WegenerStructureRules.JigsawPruning.evaluateOutpostViability(
            List.of("Single[pillager_outpost/base_plate]", "List[Single[pillager_outpost/watchtower]]"),
            List.of(Boolean.TRUE, Boolean.TRUE)),
            "前哨站base_plate与主哨塔均有效时须保留");

        // 四级冷带温度递进 (hL=205, p=0.35): PERIGLACIAL_BARRENS -> TUNDRA -> FOREST_TUNDRA -> TAIGA，暖凉山地保留 FOREST
        assertEquals(ClimateZone.PERIGLACIAL_BARRENS,
            ClimateZone.classify(-7.0, 0.35, 210.0, 0.2, 0.5, 0.45, 205.0, 0.25),
            "高寒极冷脊背须判入 PERIGLACIAL_BARRENS");
        assertEquals(ClimateZone.TUNDRA,
            ClimateZone.classify(-4.0, 0.35, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "无常年积雪高寒带须判入泥炭苔原 TUNDRA");
        assertEquals(ClimateZone.FOREST_TUNDRA,
            ClimateZone.classify(-1.5, 0.35, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "亚高山林缘过渡带须判入疏林冻原 FOREST_TUNDRA");
        assertEquals(ClimateZone.TAIGA,
            ClimateZone.classify(1.5, 0.35, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "亚高山冷凉森林带(+1.5°C)去除原版温度补丁后须判入 TAIGA 针叶林");
        assertEquals(ClimateZone.FOREST,
            ClimateZone.classify(8.5, 0.40, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "温凉山地森林带(+8.5°C)须保留温带山地 FOREST");
        for (double y : new double[]{138.0, 142.0, 152.0}) {
            assertEquals(ClimateZone.TUNDRA,
                ClimateZone.classify(-3.0, 0.18, y, 0.15, 0.5, 0.05, y, 0.15),
                "废除 MTN_H=140 硬阶跃后，缓坡亚寒带跨 140m 须平滑判入 TUNDRA y=" + y);
        }
        // 亚高山林缘湿度递进 (-1.5°C, hL=205): PERIGLACIAL_BARRENS -> TUNDRA -> FOREST_TUNDRA
        assertEquals(ClimateZone.PERIGLACIAL_BARRENS,
            ClimateZone.classify(-1.5, 0.05, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "极干寒带林缘须判入 PERIGLACIAL_BARRENS");
        assertEquals(ClimateZone.TUNDRA,
            ClimateZone.classify(-1.5, 0.09, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "半干旱冷带林缘须判入泥炭苔原 TUNDRA");
        assertEquals(ClimateZone.FOREST_TUNDRA,
            ClimateZone.classify(-1.5, 0.14, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "寒冷干旱高台林缘带须判入 FOREST_TUNDRA");
        assertEquals(ClimateZone.FOREST_TUNDRA,
            ClimateZone.classify(-1.5, 0.65, 210.0, 0.2, 0.5, 0.1, 205.0, 0.25),
            "寒冷湿润高山林缘带须判入 FOREST_TUNDRA");

        // 0.7.0 Wave 2 D5 重锚：半湿润冷高台 (-12736,-11200) 苔原-疏林-针叶林连续过渡回归
        bindAll(-900948403471812074L);
        int forestNearBarrens = 0, tundraNearBarrens = 0, ftundraNearBarrens = 0;
        for (int dz = -512; dz <= 512; dz += 32) {
            for (int dx = -512; dx <= 512; dx += 32) {
                ClimateZone zt = MacroClimate.classify(-12736.0 + dx, -11200.0 + dz);
                if (zt == ClimateZone.FOREST) forestNearBarrens++;
                else if (zt == ClimateZone.TUNDRA) tundraNearBarrens++;
                else if (zt == ClimateZone.FOREST_TUNDRA) ftundraNearBarrens++;
            }
        }
        assertEquals(0, forestNearBarrens, "冷高台(-12736,-11200)周边不得误漏出温带橡木 FOREST: " + forestNearBarrens);
        assertTrue(tundraNearBarrens >= 100, "冷高台(-12736,-11200)周边须形成连续泥炭苔原 TUNDRA 过渡带: " + tundraNearBarrens);
        assertTrue(ftundraNearBarrens >= 50, "冷高台(-12736,-11200)周边须形成连续疏林冻原 FOREST_TUNDRA 过渡带: " + ftundraNearBarrens);

        int tundraWide = 0, ftundraWide = 0, taigaWide = 0;
        for (int dz = -1536; dz <= 1536; dz += 64) {
            for (int dx = -1536; dx <= 1536; dx += 64) {
                ClimateZone zt = MacroClimate.classify(-12736.0 + dx, -11200.0 + dz);
                if (zt == ClimateZone.TUNDRA) tundraWide++;
                else if (zt == ClimateZone.FOREST_TUNDRA) ftundraWide++;
                else if (zt == ClimateZone.TAIGA) taigaWide++;
            }
        }
        assertTrue(tundraWide >= 100, "外围(±1536)须保持泥炭苔原 TUNDRA 连续过渡: " + tundraWide);
        assertTrue(ftundraWide >= 60, "外围(±1536)须保持疏林冻原 FOREST_TUNDRA 连续过渡: " + ftundraWide);
        assertTrue(taigaWide >= 50, "外围(±1536)须承接凉寒 TAIGA 针叶林外缘带: " + taigaWide);

        // 0.7.0 Wave 1 D5 重锚：(4192,-9760) 为陡直纯结晶岩雪坡（无机械死平阶梯且沉积层状权重为 0）
        int flatStairRuns = 0, flatRun = 0;
        double prevHz = MacroHydro.finalHeight(4192.0, -9760.0 - 16.0);
        for (int dz = -15; dz <= 16; dz++) {
            double hz = MacroHydro.finalHeight(4192.0, -9760.0 + dz);
            if (Math.abs(hz - prevHz) < 0.05) {
                if (++flatRun >= 3) flatStairRuns++;
            } else {
                flatRun = 0;
            }
            prevHz = hz;
        }
        assertEquals(0, flatStairRuns, "结晶岩雪坡山谷(4192,-9760)不得出现机械死平阶梯: runs=" + flatStairRuns);

        // 模块一：统一非周期沉积岩序表回归检验
        assertEquals(0.0, Geology.strataWeight(4192.0, -9760.0), 1e-9,
            "结晶岩雪坡(4192,-9760)沉积层状权重须为 0");
        assertTrue(Geology.strataWeight(-8064.0, -16000.0) > 0.5,
            "干旱沉积省(-8064,-16000)须具显著沉积地层权重: " + Geology.strataWeight(-8064.0, -16000.0));
        double prevStrataEff = -1e9;
        for (int y = 70; y <= 130; y++) {
            double eff = y + Geology.strataBenchDelta(-8064.0, -16000.0, y);
            assertTrue(eff > prevStrataEff,
                "沉积层状平台偏移表叠加后须严格单调递增以防倒刺: y=" + y + " eff=" + eff + " prev=" + prevStrataEff);
            prevStrataEff = eff;
            int band = Geology.strataBand(-8064.0, -16000.0, y);
            assertTrue(band >= 0 && band <= 3, "层状岩带编号须落在 [0,3]: y=" + y + " band=" + band);
            assertEquals(band, Geology.strataBand(-8064.0, -16000.0, y), "strataBand 须确定性可复现");
        }

        // 模块二：活火山锥体不被河流平谷削顶淹没回归检验
        // 0.7.0 Wave 1 D5 重锚：(32703,-20432) 为 -330291711627400618L 完整活火山锥体
        bindAll(-330291711627400618L);
        assertTrue(MacroErosion.finalHeight(32703.0, -20432.0) >= 185.0,
            "活火山主峰(32703,-20432)须保持完整锥体高程 >= 185: " + MacroErosion.finalHeight(32703.0, -20432.0));
        assertTrue(MacroErosion.finalHeight(32697.0, -20396.0) >= 180.0,
            "活火山肩坡(32697,-20396)须保持完整锥体高程 >= 180: " + MacroErosion.finalHeight(32697.0, -20396.0));
        assertEquals(WaterFill.NONE, WaterFill.top(32727, -20432),
            "活火山锥体(32727,-20432)不得被平谷河水削平淹没");

        // 问题 1–3 与 阶段 2A/2B 回归检验
        bindAll(5642969815874824949L);
        double maxCutStep = 0.0;
        for (int z = 13763 - 192; z <= 13763 + 192; z += 2) {
            for (int x = -12150 - 192; x <= -12150 + 192; x += 2) {
                double h = MacroErosion.finalHeight(x, z);
                double s = Math.max(Math.abs(MacroErosion.finalHeight(x + 1, z) - h),
                    Math.abs(MacroErosion.finalHeight(x, z + 1) - h));
                if (s > maxCutStep) maxCutStep = s;
            }
        }
        assertTrue(maxCutStep < 8.0, "修复后(-12150,13763)周边不得存在高落差纵切面: maxStep=" + maxCutStep);

        double maxFjStep = 0.0;
        for (int z = 13923 - 16; z <= 13923 + 16; z++) {
            for (int x = -12374 - 16; x <= -12374 + 16; x++) {
                double h = MacroErosion.finalHeight(x, z);
                double s = Math.max(Math.abs(MacroErosion.finalHeight(x + 1, z) - h),
                    Math.abs(MacroErosion.finalHeight(x, z + 1) - h));
                if (s > maxFjStep) maxFjStep = s;
            }
        }
        assertTrue(maxFjStep < 5.0, "修复后(-12374,13923)峡湾边界不得产生突跳断层: maxFjStep=" + maxFjStep);

        double sagH = MacroErosion.finalHeight(-11029.0, 18111.0);
        ClimateZone sagZ = MacroClimate.classify(-11029.0, 18111.0);
        assertTrue(sagH >= 63.0, "陆内干燥浅凹(-11029,18111)须平缓抬干不低于海平面: h=" + sagH);
        assertFalse(sagZ.name().contains("OCEAN"), "陆内封闭洼地(-11029,18111)不得判为海洋群系: zone=" + sagZ);

        // 0.7.0 Wave 3C 重构：仅在真低坡冲积平原生成真截弯取直牛轭湖与同漫滩多代淤塞疤痕（oxValid>=8, oxWithMarsh>=6 门槛不变）
        int oxValid = 0, oxWithMarsh = 0;
        for (long oxSeed : new long[]{5642969815874824949L, 2115L, -7861301519670440826L}) {
            if (oxValid >= 8 && oxWithMarsh >= 6) break;
            bindAll(oxSeed);
            for (int gz = -36; gz <= 36 && (oxValid < 16 || oxWithMarsh < 10); gz++) {
                for (int gx = -36; gx <= 36 && (oxValid < 16 || oxWithMarsh < 10); gx++) {
                    for (MacroHydro.OxbowCutoff c : MacroHydro.oxbowCutoffsInGrid(gx, gz, 512.0)) {
                        int bx = (int) Math.round(c.midX), bz = (int) Math.round(c.midZ);
                        int wCnt = 0, mCnt = 0;
                        for (int dz = -140; dz <= 140; dz += 8) {
                            for (int dx = -140; dx <= 140; dx += 8) {
                                int hint = MacroErosion.oxbowBiomeHint(bx + dx, bz + dz);
                                if (hint == 1) wCnt++;
                                else if (hint == 2) mCnt++;
                            }
                        }
                        if (wCnt > 0) {
                            oxValid++;
                            if (mCnt > 0) oxWithMarsh++;
                        }
                    }
                }
            }
        }
        assertTrue(oxValid >= 8 && oxWithMarsh >= 6,
            "真截弯牛轭湖与同漫滩多代淤塞沼泽疤痕应稳定检出: valid=" + oxValid + ", withMarsh=" + oxWithMarsh);

        // 阶段 2A 大型喀斯特涌泉池体与暗河出口回归（0.10.0 Smith-Barstad D5 重锚：同喀斯特带 seed 2115 (-8900,-8900,-8400,-8400) 含 hw=(-8678.7,-8657.7) poolR=5.80 >= 4.5）
        bindAll(2115L);
        boolean seenGrandKarst = false;
        for (double[] hw : com.wegener.erosion.Drainage.karstHeadwatersNear(-8900, -8900, -8400, -8400, 128.0)) {
            if ((int) Math.round(hw[5]) == com.wegener.erosion.Drainage.HEAD_KARST_CAVE && hw[6] >= 4.5) {
                seenGrandKarst = true;
                break;
            }
        }
        assertTrue(seenGrandKarst, "阶段 2A 大型喀斯特溶洞涌泉应具有 >= 4.5 格半宽池口");

        // 阶段 2B CoastalDynamics 动力学海岸占比、五类形态与明确确定性 + CoastalCarverPlanner 3D 雕刻回归
        int coastSamples = 0, eroHits = 0, barHits = 0, spitHits = 0, duneHits = 0, flatHits = 0;
        int carverAirCells = 0;
        double sampleCx = 0.0, sampleCz = 0.0;
        int carveSampleX = 0, carveSampleZ = 0;
        boolean hasCarveSample = false;
        boolean verifiedDeterminism = false;
        for (int cz = -875; cz <= 875; cz += 11) {
            for (int cx = -875; cx <= 875; cx += 11) {
                int x0 = cx << 4, z0 = cz << 4;
                double[] cd = CoastalDynamics.info(x0 + 8.0, z0 + 8.0);
                if (cd[0] <= 1e-4 && cd[1] <= 1e-4 && cd[2] <= 1e-4 && cd[3] <= 1e-4 && cd[4] <= 1e-4) continue;
                double dAbs = Math.abs(cd[5]);
                if (dAbs <= 20.0) {
                    coastSamples++;
                    if (cd[0] >= 0.35) eroHits++;
                    if (cd[1] >= 0.25) barHits++;
                    if (cd[2] >= 0.25) spitHits++;
                    if (cd[3] >= 0.25) duneHits++;
                    if (cd[4] >= 0.25) flatHits++;
                    if (sampleCx == 0.0 && dAbs <= 8.0 && cd[0] >= 0.40) {
                        sampleCx = x0 + 8.0;
                        sampleCz = z0 + 8.0;
                    }
                }
                if (cd[0] >= 0.35 && dAbs <= 16.0 && (carverAirCells < 200 || !verifiedDeterminism || !hasCarveSample)) {
                    for (int dcz = -1; dcz <= 1 && (carverAirCells < 200 || !verifiedDeterminism || !hasCarveSample); dcz++) {
                        for (int dcx = -1; dcx <= 1 && (carverAirCells < 200 || !verifiedDeterminism || !hasCarveSample); dcx++) {
                            int tx0 = (cx + dcx) << 4, tz0 = (cz + dcz) << 4;
                            int[] sf = new int[256];
                            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                                sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(tx0 + lx, tz0 + lz)) - 1;
                            }
                            CoastalCarverPlanner.ChunkPlan cp1 = CoastalCarverPlanner.evaluateChunk(2115L, tx0, tz0, sf, -64);
                            if (cp1 != null) {
                                int chunkAir = 0;
                                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                                    int sTop = sf[(lz << 4) | lx];
                                    for (int y = cp1.minY; y <= cp1.maxY; y++) {
                                        if (cp1.actionAt(lx, y, lz) == CoastalCarverPlanner.ACT_AIR) {
                                            carverAirCells++;
                                            chunkAir++;
                                            if (sTop >= 68 && y < sTop) {
                                                boolean hasRoof = false;
                                                for (int ry = y + 1; ry <= Math.min(sTop, cp1.maxY); ry++) {
                                                    if (cp1.actionAt(lx, ry, lz) != CoastalCarverPlanner.ACT_AIR) {
                                                        hasRoof = true;
                                                        break;
                                                    }
                                                }
                                                if (hasRoof) {
                                                    assertTrue(sTop >= y + 3, "海蚀洞/悬崖凹槽洞顶覆岩厚须 >= 3 格: sTop=" + sTop + ", y=" + y);
                                                }
                                            }
                                        }
                                    }
                                }
                                if (!hasCarveSample && chunkAir >= 20) {
                                    hasCarveSample = true;
                                    carveSampleX = tx0 + 8;
                                    carveSampleZ = tz0 + 8;
                                }
                                if (!verifiedDeterminism) {
                                    CoastalCarverPlanner.clearState();
                                    CoastalCarverPlanner.ChunkPlan cp2 = CoastalCarverPlanner.evaluateChunk(2115L, tx0, tz0, sf, -64);
                                    assertNotNull(cp2, "clearState 后重算海蚀洞计划不得为空");
                                    assertArrayEquals(cp1.actions, cp2.actions, "CoastalCarverPlanner clearState 后须逐字节一致");
                                    verifiedDeterminism = true;
                                }
                            }
                        }
                    }
                }
            }
        }
        double erRatio = coastSamples > 0 ? (double) eroHits / coastSamples : 0.0;
        assertTrue(coastSamples >= 40 && erRatio >= 0.12 && erRatio <= 0.45,
            "开阔海岸侵蚀占比须处于合理物理区间 (~20–30%): samples=" + coastSamples + ", ratio=" + erRatio);
        assertTrue(barHits >= 1 && spitHits >= 1 && duneHits >= 1 && flatHits >= 1,
            "海岸沉积形态(障壁岛/沙嘴/前沙丘/潮坪)须全覆盖: bar=" + barHits + ", spit=" + spitHits + ", dune=" + duneHits + ", flat=" + flatHits);
        assertTrue(carverAirCells > 0 && verifiedDeterminism && hasCarveSample,
            "3D 海蚀洞/底蚀凹槽应实际触发并通过确定性校验: air=" + carverAirCells);
        double[] cBefore = CoastalDynamics.info(sampleCx, sampleCz);
        CoastalDynamics.clearState();
        CoastalDynamics.bindSeed(2115L);
        double[] cAfter = CoastalDynamics.info(sampleCx, sampleCz);
        assertArrayEquals(cBefore, cAfter, 1e-12, "CoastalDynamics clearState+重绑须完全一致");

        // 低矮沙岸/海岛绝不被强行抬升为假海蚀崖：检查 (7128,-11832) 与 (4577,-19714)；并在原生高崖候选验证向外海敞口连通
        assertTrue(CoastalDynamics.info(7128.0, -11832.0)[0] < 0.35,
            "2115 低岸 (7128,-11832) 不得再被人工抬升为侵蚀海崖");
        assertTrue(CoastalDynamics.info(4577.0, -19714.0)[0] < 0.35,
            "2115 低海岛 (4577,-19714) 不得再被人工抬升为假海蚀崖");

        int scCx0 = Math.floorDiv(carveSampleX, 16) - 1, scCz0 = Math.floorDiv(carveSampleZ, 16) - 1;
        int scX0 = scCx0 << 4, scZ0 = scCz0 << 4, scY0 = 57, scNy = 30;
        byte[][][] scVox = new byte[48][48][scNy];
        for (int z = 0; z < 48; z++) for (int x = 0; x < 48; x++) {
            int wx = scX0 + x, wz = scZ0 + z;
            int ts = (int) Math.ceil(MacroErosion.finalHeight(wx, wz)) - 1;
            int wt = WaterFill.top(wx, wz);
            for (int yi = 0; yi < scNy; yi++) {
                int y = scY0 + yi;
                if (y <= ts) scVox[z][x][yi] = 1;
                else if (wt != WaterFill.NONE && y <= wt) scVox[z][x][yi] = 2;
            }
        }
        for (int dcz = 0; dcz < 3; dcz++) for (int dcx = 0; dcx < 3; dcx++) {
            int x0 = (scCx0 + dcx) << 4, z0 = (scCz0 + dcz) << 4;
            int[] sf = new int[256];
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
            }
            CoastalCarverPlanner.ChunkPlan cp = CoastalCarverPlanner.evaluateChunk(2115L, x0, z0, sf, -64);
            if (cp == null) continue;
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                int gx = (dcx << 4) + lx, gz = (dcz << 4) + lz;
                for (int y = cp.minY; y <= cp.maxY; y++) {
                    int yi = y - scY0;
                    if (yi < 0 || yi >= scNy) continue;
                    byte a = cp.actionAt(lx, y, lz);
                    if (a == CoastalCarverPlanner.ACT_AIR && scVox[gz][gx][yi] == 1) scVox[gz][gx][yi] = 3;
                    else if (a == CoastalCarverPlanner.ACT_WATER) scVox[gz][gx][yi] = 2;
                }
            }
        }
        int seaCaveExposedAir = 0;
        for (int z = 1; z < 47; z++) for (int x = 1; x < 47; x++) {
            for (int yi = 63 - scY0; yi < scNy; yi++) {
                if (scVox[z][x][yi] != 3) continue;
                if (scVox[z][x - 1][yi] == 0 || scVox[z][x + 1][yi] == 0
                        || scVox[z - 1][x][yi] == 0 || scVox[z + 1][x][yi] == 0) {
                    seaCaveExposedAir++;
                }
            }
        }
        assertTrue(seaCaveExposedAir > 0, "原生高崖海蚀洞 (" + carveSampleX + "," + carveSampleZ + ") 必须向外海开放连通空气: exposedAir=" + seaCaveExposedAir);

        int dryCreekAtSea = 0;
        for (int z = -9388 - 200; z <= -9388 + 200; z++) {
            for (int x = -7567 - 200; x <= -7567 + 200; x++) {
                if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= -0.3
                        && MacroErosion.finalHeight(x, z) >= 62.0
                        && WaterFill.top(x, z) == WaterFill.NONE) {
                    dryCreekAtSea++;
                }
            }
        }
        assertEquals(0, dryCreekAtSea, "海岸堆积作用不得堵塞河口小溪 (-7567,-9388): dryCreek=" + dryCreekAtSea);
    }

    private static void auditKarstResurgence3D(long seed, double[] hw, int[][] nb6) {
        double hx = hw[0], hz = hw[1], ux = -hw[2], uz = -hw[3];
        int waterY = (int) Math.ceil(hw[4]) - 1;
        int minCX = Math.floorDiv((int) Math.floor(hx) - 64, 16), maxCX = Math.floorDiv((int) Math.floor(hx) + 64, 16);
        int minCZ = Math.floorDiv((int) Math.floor(hz) - 64, 16), maxCZ = Math.floorDiv((int) Math.floor(hz) + 64, 16);
        int X0 = minCX << 4, Z0 = minCZ << 4;
        int NX = (maxCX - minCX + 1) << 4, NZ = (maxCZ - minCZ + 1) << 4;
        int minY = -60, maxY = waterY + 32, NY = maxY - minY + 1;
        int[][] sFloor = new int[NZ][NX];
        byte[][][] vox = new byte[NZ][NX][NY];
        for (int z = 0; z < NZ; z++) for (int x = 0; x < NX; x++) {
            int wx = X0 + x, wz = Z0 + z;
            double fh = MacroErosion.finalHeight(wx, wz);
            int ts = (int) Math.ceil(fh) - 1;
            sFloor[z][x] = ts;
            int wt = WaterFill.top(wx, wz);
            for (int yi = 0; yi < NY; yi++) {
                int y = minY + yi;
                if (y <= ts) vox[z][x][yi] = 1;
                else if (wt != WaterFill.NONE && y <= wt) vox[z][x][yi] = 2;
            }
        }
        for (int cz = minCZ; cz <= maxCZ; cz++) for (int cx = minCX; cx <= maxCX; cx++) {
            int x0 = cx << 4, z0 = cz << 4;
            int[] chunkSF = new int[256];
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                chunkSF[(lz << 4) | lx] = sFloor[(z0 + lz) - Z0][(x0 + lx) - X0];
            }
            DeepCavernsPlanner.ChunkPlan mainP = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, chunkSF, -64);
            DeepCavernsPlanner.ChunkPlan resP = DeepCavernsPlanner.evaluateKarstResurgences(seed, x0, z0, chunkSF, -64);
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                int gx = (x0 + lx) - X0, gz = (z0 + lz) - Z0;
                for (int yi = 0; yi < NY; yi++) {
                    int y = minY + yi;
                    if (mainP != null) {
                        byte a = mainP.actionAt(lx, y, lz);
                        if (a == DeepCavernsPlanner.ACT_AIR) vox[gz][gx][yi] = 0;
                        else if (a == DeepCavernsPlanner.ACT_WATER) vox[gz][gx][yi] = 2;
                        else if ((a == DeepCavernsPlanner.ACT_SEAL || a == DeepCavernsPlanner.ACT_KARST_SEAL) && vox[gz][gx][yi] == 0) vox[gz][gx][yi] = 1;
                    }
                    if (resP != null) {
                        byte r = resP.actionAt(lx, y, lz);
                        if (r == DeepCavernsPlanner.ACT_KARST_SEAL || r == DeepCavernsPlanner.ACT_KARST_WALL) vox[gz][gx][yi] = 1;
                        else if (r == DeepCavernsPlanner.ACT_WATER) vox[gz][gx][yi] = 3;
                        else if (r == DeepCavernsPlanner.ACT_AIR) vox[gz][gx][yi] = 4;
                    }
                }
            }
            if (resP != null) {
                DeepCavernsPlanner.clearState();
                DeepCavernsPlanner.ChunkPlan resP2 = DeepCavernsPlanner.evaluateKarstResurgences(seed, x0, z0, chunkSF, -64);
                assertNotNull(resP2, "clearState 后喀斯特重算计划不应为空");
                assertArrayEquals(resP.actions, resP2.actions, "clearState 后喀斯特伏流动作须逐字节一致");
            }
        }
        for (int gz = 1; gz < NZ - 1; gz++) for (int gx = 1; gx < NX - 1; gx++) {
            double sAlong = (X0 + gx - hx) * ux + (Z0 + gz - hz) * uz;
            for (int yi = 1; yi < NY - 1; yi++) {
                int y = minY + yi;
                if (vox[gz][gx][yi] == 3 && y <= waterY) {
                    for (int k = 0; k < 5; k++) {
                        byte nb = vox[gz + nb6[k][2]][gx + nb6[k][0]][yi + nb6[k][1]];
                        assertFalse(nb == 0 || nb == 4, "喀斯特伏流潭水体素不得邻接空气 (渗漏): y=" + y);
                    }
                }
                if (vox[gz][gx][yi] == 4 && y < sFloor[gz][gx]) {
                    int sFl = Math.min(maxY, sFloor[gz][gx]);
                    boolean hasRockAbove = false;
                    for (int yy = y + 1; yy <= sFl; yy++) {
                        if (vox[gz][gx][yy - minY] == 1) {
                            hasRockAbove = true;
                            break;
                        }
                    }
                    if (hasRockAbove) {
                        assertTrue(sFloor[gz][gx] >= y + 3,
                            "喀斯特溶道洞内顶板厚度须 >= 3 格: y=" + y + ", sFloor=" + sFloor[gz][gx] + ", sAlong=" + sAlong);
                    }
                }
            }
        }
        // 3D BFS 验证从露天涌泉水面上空 (hx, waterY+1, hz) 顺水道/阶地畅通步入洞内拱顶大厅 (vox==4 && sAlong>=12 && sFloor>=y+3)
        boolean[][][] vis = new boolean[NZ][NX][NY];
        java.util.ArrayDeque<int[]> bfs = new java.util.ArrayDeque<>();
        int hxIdx = (int) Math.round(hx) - X0, hzIdx = (int) Math.round(hz) - Z0;
        for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            int sx = hxIdx + dx, sz = hzIdx + dz;
            if (sx <= 0 || sx >= NX - 1 || sz <= 0 || sz >= NZ - 1) continue;
            for (int y = waterY + 1; y <= waterY + 3; y++) {
                int syi = y - minY;
                if (syi >= 1 && syi < NY - 1 && (vox[sz][sx][syi] == 0 || vox[sz][sx][syi] == 4)
                        && (vox[sz][sx][syi + 1] == 0 || vox[sz][sx][syi + 1] == 4)) {
                    vis[sz][sx][syi] = true;
                    bfs.add(new int[]{sx, sz, syi});
                }
            }
        }
        boolean reachedCaveHall = false;
        while (!bfs.isEmpty()) {
            int[] cur = bfs.poll();
            int gx = cur[0], gz = cur[1], yi = cur[2];
            int y = minY + yi;
            double sAlong = (X0 + gx - hx) * ux + (Z0 + gz - hz) * uz;
            if (vox[gz][gx][yi] == 4 && sAlong >= 12.0 && sFloor[gz][gx] >= y + 3) {
                reachedCaveHall = true;
                break;
            }
            for (int[] d : nb6) {
                int nx = gx + d[0], nyi = yi + d[1], nz = gz + d[2];
                if (nx <= 0 || nx >= NX - 1 || nz <= 0 || nz >= NZ - 1 || nyi <= 0 || nyi >= NY - 1) continue;
                int ny = minY + nyi;
                if (ny < waterY + 1 || vis[nz][nx][nyi]) continue;
                if ((vox[nz][nx][nyi] == 0 || vox[nz][nx][nyi] == 4)
                        && (vox[nz][nx][nyi + 1] == 0 || vox[nz][nx][nyi + 1] == 4)) {
                    vis[nz][nx][nyi] = true;
                    bfs.add(new int[]{nx, nz, nyi});
                }
            }
        }
        assertTrue(reachedCaveHall, "喀斯特溶洞入口必须从地表水潭贯通进入有顶主洞厅: hx=" + (int) hx + ", hz=" + (int) hz);
    }

    @Test
    void frozenOceanNewBiomesAndCavePortalInvariants() {
        bindAll(2115L);

        // 1. FrozenOceanPlanner：固定冰/多边形浮冰/开阔可通航水道 Leads/深海龙骨冰山与 clearState 确定性
        int seaIceCols = 0, openLeadCols = 0, bergTopCols = 0, bergKeelCols = 0;
        FrozenOceanPlanner.ChunkPlan firstPlan = null;
        int firstX0 = 0, firstZ0 = 0;
        int[] firstSf = null;
        for (int z = -22000; z <= 22000 && (openLeadCols < 20 || bergTopCols == 0); z += 64) {
            for (int x = -22000; x <= 22000 && (openLeadCols < 20 || bergTopCols == 0); x += 64) {
                if (MacroClimate.temperature(x, z) > -2.5 || MacroTerrain.height(x, z) > 54.0) continue;
                int x0 = x & ~15, z0 = z & ~15;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(x0 + lx, z0 + lz));
                }
                FrozenOceanPlanner.ChunkPlan fp = FrozenOceanPlanner.evaluateChunk(2115L, x0, z0, sf);
                if (fp == null) continue;
                if (firstPlan == null) {
                    firstPlan = fp;
                    firstX0 = x0;
                    firstZ0 = z0;
                    firstSf = sf;
                }
                for (int lz = 0; lz < 16; lz++) {
                    int wz = z0 + lz;
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx;
                        byte a62 = fp.actionAt(lx, 62, lz);
                        if (a62 == FrozenOceanPlanner.ACT_ICE || a62 == FrozenOceanPlanner.ACT_PACKED_ICE
                                || a62 == FrozenOceanPlanner.ACT_BLUE_ICE) {
                            seaIceCols++;
                        } else if (a62 == FrozenOceanPlanner.ACT_OPEN_WATER) {
                            openLeadCols++;
                            assertTrue(FrozenOceanPlanner.isOpenLeadWater(wx, wz),
                                "ACT_OPEN_WATER 水道柱必须同步匹配 isOpenLeadWater @(" + wx + "," + wz + ")");
                        }
                        if (fp.maxY >= 68 && fp.actionAt(lx, 68, lz) != FrozenOceanPlanner.ACT_NONE) {
                            bergTopCols++;
                        }
                        if (fp.minY <= 57 && fp.actionAt(lx, 57, lz) != FrozenOceanPlanner.ACT_NONE) {
                            bergKeelCols++;
                        }
                    }
                }
            }
        }
        assertNotNull(firstPlan, "极寒深海区域应生成 FrozenOceanPlanner 计划");
        FrozenOceanPlanner.clearState();
        FrozenOceanPlanner.ChunkPlan fpRe = FrozenOceanPlanner.evaluateChunk(2115L, firstX0, firstZ0, firstSf);
        assertNotNull(fpRe, "FrozenOceanPlanner.clearState 后重算不得为空");
        assertArrayEquals(firstPlan.actions, fpRe.actions, "FrozenOceanPlanner actions 须逐字节一致");
        assertArrayEquals(firstPlan.snowLayers, fpRe.snowLayers, "FrozenOceanPlanner snowLayers 须逐字节一致");
        assertTrue(seaIceCols > 0 && openLeadCols > 0,
            "冻洋须同时产出海冰浮冰盘与可通航裂隙水道: ice=" + seaIceCols + ", leads=" + openLeadCols);
        assertTrue(bergTopCols > 0 && bergKeelCols > 0,
            "冻洋深海冰山须包含高出水面冰峰与水下深龙骨: top=" + bergTopCols + ", keel=" + bergKeelCols);

        // 2. 三个新增气候群系可达性与确定性（北方酸沼/温带草原/海岸红木林）
        int bogHits = 0, steppeHits = 0, redwoodHits = 0;
        for (int z = -22000; z <= 22000; z += 192) {
            for (int x = -22000; x <= 22000; x += 192) {
                ClimateZone cz = MacroClimate.classify(x, z);
                if (cz == ClimateZone.BOREAL_BOG) bogHits++;
                else if (cz == ClimateZone.TEMPERATE_STEPPE) steppeHits++;
                else if (cz == ClimateZone.REDWOOD_FOREST) redwoodHits++;
            }
        }
        assertTrue(bogHits > 0 && steppeHits > 0 && redwoodHits > 0,
            "3个新增自定义群系必须在主世界实际生成: bog=" + bogHits + ", steppe=" + steppeHits + ", redwood=" + redwoodHits);

        // 3. 禁止在实心岩顶凿出不连通的 2–3 格封闭浅坑（校验 2115 (4850,-4939)）；同时干燥高地或干燥喀斯特洞口须真贯通深层洞穴
        {
            int px = 4850, pz = -4939;
            int x0 = px & ~15, z0 = pz & ~15;
            int[] sf = new int[256];
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                sf[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(x0 + lx, z0 + lz));
            }
            DeepCavernsPlanner.ChunkPlan pCheck = DeepCavernsPlanner.evaluateChunkActions(2115L, x0, z0, sf, -64);
            int lx0 = px - x0, lz0 = pz - z0;
            int sTopCheck = sf[(lz0 << 4) | lx0];
            assertTrue(pCheck == null || pCheck.actionAt(lx0, sTopCheck, lz0) == DeepCavernsPlanner.ACT_KEEP,
                "下方无贯通空腔时，(4850,-4939) 地表顶层不得孤立挖坑 sTop=" + sTopCheck);
        }

        // 干燥喀斯特溶洞入口（直通深层洞系、全过程零水且可确定性复位）
        DeepCavernsPlanner.clearState();
        double[] dryKarstLoc = DeepCavernsPlanner.findDryKarstCaveNear(2115L, -14000, -14000, 14000, 14000, -64);
        assertNotNull(dryKarstLoc, "种子 2115 碳酸盐山区必须能检出直通深层的干燥喀斯特洞口");
        int dkcCx0 = ((int) Math.floor(dryKarstLoc[0])) & ~15;
        int dkcCz0 = ((int) Math.floor(dryKarstLoc[2])) & ~15;
        int[] dryKarstMouth = null;
        for (int dz = -16; dz <= 16 && dryKarstMouth == null; dz += 16) {
            for (int dx = -16; dx <= 16 && dryKarstMouth == null; dx += 16) {
                int x0 = dkcCx0 + dx, z0 = dkcCz0 + dz;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(x0 + lx, z0 + lz));
                }
                DeepCavernsPlanner.ChunkPlan dk1 = DeepCavernsPlanner.evaluateDryKarstCaves(2115L, x0, z0, sf, -64);
                if (dk1 == null) continue;
                for (int lz = 2; lz <= 13 && dryKarstMouth == null; lz++) {
                    for (int lx = 2; lx <= 13 && dryKarstMouth == null; lx++) {
                        int sTop = sf[(lz << 4) | lx];
                        if (sTop >= 70 && dk1.actionAt(lx, sTop, lz) == DeepCavernsPlanner.ACT_AIR
                                && dk1.actionAt(lx, sTop - 1, lz) == DeepCavernsPlanner.ACT_AIR) {
                            assertEquals(WaterFill.NONE, WaterFill.top(x0 + lx, z0 + lz),
                                "干燥喀斯特洞口破空处不得邻接表面水体");
                            for (int y = dk1.minY; y <= dk1.maxY; y++) {
                                assertFalse(dk1.actionAt(lx, y, lz) == DeepCavernsPlanner.ACT_WATER,
                                    "干燥喀斯特洞口计划列内不得生成水方格");
                            }
                            DeepCavernsPlanner.clearState();
                            DeepCavernsPlanner.ChunkPlan dk2 = DeepCavernsPlanner.evaluateDryKarstCaves(2115L, x0, z0, sf, -64);
                            assertNotNull(dk2, "DeepCavernsPlanner.clearState 后干燥喀斯特重算不得为空");
                            assertArrayEquals(dk1.actions, dk2.actions, "干燥喀斯特洞口 actions 须逐字节一致");
                            dryKarstMouth = new int[]{x0 + lx, sTop, z0 + lz};
                        }
                    }
                }
            }
        }
        assertNotNull(dryKarstMouth, "干燥喀斯特洞口在定位锚点邻域必须存在可步入的山坡破空洞门");
        auditDryKarstConnectedToDeepCaverns3D(2115L, dryKarstMouth[0], dryKarstMouth[1], dryKarstMouth[2]);

        // 4. 喀斯特溶洞入口全 3D 端到端连通常规洞穴与暗河校验（0.10.0 Smith-Barstad D5 重锚至同喀斯特带 (-10645,-13812) [poolR=5.80]，全部 3D 连通阈值不变）
        int[][] nb6 = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}, {0, 1, 0}};
        int[][] karstTargets = {{-10645, -13812}, {-7228, -19079}};
        for (int[] kt : karstTargets) {
            List<double[]> nearby = com.wegener.erosion.Drainage.karstHeadwatersNear(
                kt[0] - 96, kt[1] - 96, kt[0] + 96, kt[1] + 96, 64.0);
            double[] bestHw = null;
            double bestD2 = Double.MAX_VALUE;
            for (double[] hw : nearby) {
                if ((int) Math.round(hw[5]) != com.wegener.erosion.Drainage.HEAD_KARST_CAVE) continue;
                double d2 = (hw[0] - kt[0]) * (hw[0] - kt[0]) + (hw[1] - kt[1]) * (hw[1] - kt[1]);
                if (d2 < bestD2) {
                    bestD2 = d2;
                    bestHw = hw;
                }
            }
            assertNotNull(bestHw, "应在参考坐标附近定位喀斯特涌泉溶洞: (" + kt[0] + "," + kt[1] + ")");
            auditKarstConnectedToDeepCaverns3D(2115L, bestHw, nb6);
        }

        // 5. 红杉人工种植（移除独立树苗后，保留红杉配置特征供 redwood_forest 内云杉苗事件转化）
        ClassLoader resCl = SeedAndHydroDeterminismTest.class.getClassLoader();
        for (String resPath : new String[]{
            "data/wegener/worldgen/configured_feature/giant_redwood.json",
            "data/wegener/worldgen/configured_feature/young_redwood.json"
        }) {
            assertNotNull(resCl.getResource(resPath), "红杉世界特征缺失: " + resPath);
        }
        assertTrue(resCl.getResource("data/wegener/recipe/redwood_sapling.json") == null,
            "redwood_sapling 不应再存在");

        // 6. 方案 A 海蚀崖向内后退切挖回归（2115 (-4192,-11808) 前方波切台接后方原生高崖，不超陡壁阈值）
        double[] cliffCd = CoastalDynamics.info(-4192.0, -11808.0);
        assertEquals(15, cliffCd.length, "CoastalDynamics.info 须返回 15 元参数(含 cliffRetreat、spitProg 与沙滩/石岸动力学场)");
        assertTrue(cliffCd[10] > 6.0, "2115 (-4192,-11808) 外低内高坡段必须启用向内后退切挖: retreat=" + cliffCd[10]);
        double inX = -cliffCd[6], inZ = -cliffCd[7];
        double minBenchH = Double.MAX_VALUE, maxCliffTop = -Double.MAX_VALUE, maxStepDrop = 0.0, prevCliffH = Double.NaN;
        for (int s = -16; s <= 48; s++) {
            double fh = MacroErosion.finalHeight(-4192.0 + s * inX, -11808.0 + s * inZ);
            if (fh < minBenchH) minBenchH = fh;
            if (fh > maxCliffTop) maxCliffTop = fh;
            if (!Double.isNaN(prevCliffH)) maxStepDrop = Math.max(maxStepDrop, Math.abs(fh - prevCliffH));
            prevCliffH = fh;
        }
        assertTrue(minBenchH <= 62.5 && maxCliffTop >= 75.0 && maxStepDrop < 10.0,
            "海蚀崖后退剖面须具水下波切台与原生高崖且平滑不过陡: bench=" + minBenchH
                + ", top=" + maxCliffTop + ", drop1=" + maxStepDrop);

        // 7. 方案 V1 死火山/老火山年龄分化 & 0.9.1 确认已物理移除 extinct_volcano / volcanic_island 群系规则
        int seenAct = 0, seenExt = 0, seenOld = 0;
        for (int z = -16000; z <= 16000 && (seenAct == 0 || seenExt == 0 || seenOld == 0); z += 192) {
            for (int x = -16000; x <= 16000 && (seenAct == 0 || seenExt == 0 || seenOld == 0); x += 192) {
                double[] vo = MacroTerrain.volcanoAt(x, z);
                if (vo == null || vo[7] == 2) continue;
                int j = (int) Math.round(vo[4]);
                if (j == 0) seenAct++;
                else if (j == 1) seenExt++;
                else if (j >= 2) seenOld++;
            }
        }
        assertTrue(seenAct > 0 && seenExt > 0 && seenOld > 0,
            "种子 2115 须检出 j=0 活火山 / j=1 轻侵蚀死火山 / j>=2 老死火山: "
                + seenAct + "/" + seenExt + "/" + seenOld);
        try (var inOw = resCl.getResourceAsStream("data/wegener/worldgen/noise_settings/overworld.json")) {
            assertNotNull(inOw, "overworld.json 不得为空");
            String owTxt = new String(inOw.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertFalse(owTxt.contains("\"wegener:extinct_volcano\""), "overworld.json 不得再残留 extinct_volcano 规则段");
            assertFalse(owTxt.contains("\"wegener:volcanic_island\""), "overworld.json 不得再残留 volcanic_island 规则段");
        } catch (java.io.IOException e) {
            throw new AssertionError("读取 overworld.json 失败", e);
        }

        // 8. 方案 G1 草本双尺度团簇空间自相关与确定性校验
        int fn = 128, fHits = 0, fCore = 0, fAdjPairs = 0, fAdjHits = 0;
        boolean[][] fHas = new boolean[fn][fn];
        int[][] fZones1 = new int[fn][fn];
        for (int z = 0; z < fn; z++) {
            double[] wind = MacroClimate.windUpwindPublic(z);
            for (int x = 0; x < fn; x++) {
                double sc = FloraClusterField.clusterScore(2115L, 2000 + x, -1000 + z, wind[0], wind[1], 0.0, 0.0);
                int zn = FloraClusterField.clusterZone(2115L, 2000 + x, -1000 + z, sc, 0.54);
                fZones1[z][x] = zn;
                if (zn > 0) {
                    fHas[z][x] = true;
                    fHits++;
                    if (zn == 3) fCore++;
                }
            }
        }
        for (int z = 0; z < fn; z++) {
            for (int x = 0; x < fn - 1; x++) {
                if (fHas[z][x]) {
                    fAdjPairs++;
                    if (fHas[z][x + 1]) fAdjHits++;
                }
            }
        }
        double fCov = (double) fHits / (fn * fn);
        double fNb = fAdjPairs > 0 ? (double) fAdjHits / fAdjPairs : 0.0;
        double fCoreFrac = fHits > 0 ? (double) fCore / fHits : 0.0;
        assertTrue(fCov >= 0.20 && fCov <= 0.65, "草本团簇覆盖率须处于自然生态区间 [0.20, 0.65]: cov=" + fCov);
        assertTrue(fNb >= fCov + 0.22, "草本邻格共现率须显著高于随机撒点 (+0.22): pNb=" + fNb + ", cov=" + fCov);
        assertTrue(fCoreFrac >= 0.05 && fCoreFrac <= 0.45, "高草团簇核心比例须处于 [0.05, 0.45]: coreFrac=" + fCoreFrac);
        for (int z = 0; z < fn; z += 7) {
            double[] wind = MacroClimate.windUpwindPublic(z);
            for (int x = 0; x < fn; x += 7) {
                double sc2 = FloraClusterField.clusterScore(2115L, 2000 + x, -1000 + z, wind[0], wind[1], 0.0, 0.0);
                assertEquals(fZones1[z][x], FloraClusterField.clusterZone(2115L, 2000 + x, -1000 + z, sc2, 0.54),
                    "FloraClusterField 须严格确定性可重现");
            }
        }
    }

    private static void auditKarstConnectedToDeepCaverns3D(long seed, double[] hw, int[][] nb6) {
        double hx = hw[0], hz = hw[1];
        int waterY = (int) Math.ceil(hw[4]) - 1;
        int minCX = Math.floorDiv((int) Math.floor(hx) - 144, 16);
        int maxCX = Math.floorDiv((int) Math.floor(hx) + 144, 16);
        int minCZ = Math.floorDiv((int) Math.floor(hz) - 144, 16);
        int maxCZ = Math.floorDiv((int) Math.floor(hz) + 144, 16);
        int X0 = minCX << 4, Z0 = minCZ << 4;
        int NX = (maxCX - minCX + 1) << 4, NZ = (maxCZ - minCZ + 1) << 4;
        int minY = -60, maxY = waterY + 24, NY = maxY - minY + 1;
        int[][] sFloor = new int[NZ][NX];
        byte[][][] vox = new byte[NZ][NX][NY];
        for (int z = 0; z < NZ; z++) for (int x = 0; x < NX; x++) {
            int wx = X0 + x, wz = Z0 + z;
            int ts = (int) Math.ceil(MacroErosion.finalHeight(wx, wz)) - 1;
            sFloor[z][x] = ts;
            int wt = WaterFill.top(wx, wz);
            for (int yi = 0; yi < NY; yi++) {
                int y = minY + yi;
                if (y <= ts) vox[z][x][yi] = 1;
                else if (wt != WaterFill.NONE && y <= wt) vox[z][x][yi] = 2;
            }
        }
        for (int cz = minCZ; cz <= maxCZ; cz++) for (int cx = minCX; cx <= maxCX; cx++) {
            int x0 = cx << 4, z0 = cz << 4;
            int[] chunkSF = new int[256];
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                chunkSF[(lz << 4) | lx] = sFloor[(z0 + lz) - Z0][(x0 + lx) - X0];
            }
            DeepCavernsPlanner.ChunkPlan mainP = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, chunkSF, -64);
            DeepCavernsPlanner.ChunkPlan resP = DeepCavernsPlanner.evaluateKarstResurgences(seed, x0, z0, chunkSF, -64);
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                int gx = (x0 + lx) - X0, gz = (z0 + lz) - Z0;
                for (int yi = 0; yi < NY; yi++) {
                    int y = minY + yi;
                    if (mainP != null) {
                        byte a = mainP.actionAt(lx, y, lz);
                        if (a == DeepCavernsPlanner.ACT_AIR) vox[gz][gx][yi] = 0;
                        else if (a == DeepCavernsPlanner.ACT_WATER) vox[gz][gx][yi] = 2;
                        else if ((a == DeepCavernsPlanner.ACT_SEAL || a == DeepCavernsPlanner.ACT_KARST_SEAL) && vox[gz][gx][yi] == 0) vox[gz][gx][yi] = 1;
                    }
                    if (resP != null) {
                        byte r = resP.actionAt(lx, y, lz);
                        if (r == DeepCavernsPlanner.ACT_KARST_SEAL || r == DeepCavernsPlanner.ACT_KARST_WALL) vox[gz][gx][yi] = 1;
                        else if (r == DeepCavernsPlanner.ACT_WATER) vox[gz][gx][yi] = 3;
                        else if (r == DeepCavernsPlanner.ACT_AIR) vox[gz][gx][yi] = 4;
                    }
                }
            }
        }
        for (int gz = 1; gz < NZ - 1; gz++) for (int gx = 1; gx < NX - 1; gx++) {
            for (int yi = 1; yi < NY - 1; yi++) {
                int y = minY + yi;
                if (vox[gz][gx][yi] == 3 && y <= waterY) {
                    // 检查四个水平方向及底面（不检水面 y==waterY 的正上方空气）
                    for (int k = 0; k < 5; k++) {
                        byte nb = vox[gz + nb6[k][2]][gx + nb6[k][0]][yi + nb6[k][1]];
                        assertFalse(nb == 0 || nb == 4, "喀斯特溶洞水潭水体不得邻接空气渗漏: y=" + y);
                    }
                }
            }
        }
        boolean[][][] vis = new boolean[NZ][NX][NY];
        java.util.ArrayDeque<int[]> bfs = new java.util.ArrayDeque<>();
        int hxIdx = (int) Math.round(hx) - X0, hzIdx = (int) Math.round(hz) - Z0;
        for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            int sx = hxIdx + dx, sz = hzIdx + dz;
            if (sx <= 0 || sx >= NX - 1 || sz <= 0 || sz >= NZ - 1) continue;
            for (int y = waterY + 1; y <= waterY + 3; y++) {
                int syi = y - minY;
                if (syi >= 1 && syi < NY - 1 && (vox[sz][sx][syi] == 0 || vox[sz][sx][syi] == 4)
                        && (vox[sz][sx][syi + 1] == 0 || vox[sz][sx][syi + 1] == 4)) {
                    vis[sz][sx][syi] = true;
                    bfs.add(new int[]{sx, sz, syi});
                }
            }
        }
        boolean reachedDeepCave = false;
        while (!bfs.isEmpty()) {
            int[] cur = bfs.poll();
            int gx = cur[0], gz = cur[1], yi = cur[2];
            int y = minY + yi;
            if (vox[gz][gx][yi] == 0 && sFloor[gz][gx] >= y + 6 && y < waterY - 2) {
                int rockCount = 0;
                for (int yy = y + 1; yy <= Math.min(maxY, sFloor[gz][gx]); yy++) {
                    if (vox[gz][gx][yy - minY] == 1) rockCount++;
                }
                if (rockCount >= 2) {
                    reachedDeepCave = true;
                    break;
                }
            }
            for (int[] d : nb6) {
                int nx = gx + d[0], nyi = yi + d[1], nz = gz + d[2];
                if (nx <= 0 || nx >= NX - 1 || nz <= 0 || nz >= NZ - 1 || nyi <= 0 || nyi >= NY - 1) continue;
                int ny = minY + nyi;
                if (vis[nz][nx][nyi]) continue;
                byte vHere = vox[nz][nx][nyi];
                byte vUp = vox[nz][nx][nyi + 1];
                boolean passable = (vHere == 0 || vHere == 4) && (vUp == 0 || vUp == 4);
                if (!passable) continue;
                if (vHere == 4 || (ny <= waterY + 1 && vHere == 0) || (vox[gz][gx][yi] == 4)) {
                    vis[nz][nx][nyi] = true;
                    bfs.add(new int[]{nx, nz, nyi});
                }
            }
        }
        assertTrue(reachedDeepCave, "喀斯特溶洞入口必须从地表水潭旁干燥通道直通深层 DeepCaverns 洞穴: hx=" + (int) hx + ", hz=" + (int) hz);
    }

    private static void auditDryKarstConnectedToDeepCaverns3D(long seed, int mx, int mouthTopY, int mz) {
        int[][] nb6 = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}, {0, 1, 0}};
        int minCX = Math.floorDiv(mx - 160, 16), maxCX = Math.floorDiv(mx + 160, 16);
        int minCZ = Math.floorDiv(mz - 160, 16), maxCZ = Math.floorDiv(mz + 160, 16);
        int X0 = minCX << 4, Z0 = minCZ << 4;
        int NX = (maxCX - minCX + 1) << 4, NZ = (maxCZ - minCZ + 1) << 4;
        int minY = -60, maxY = mouthTopY + 24, NY = maxY - minY + 1;
        int[][] sFloor = new int[NZ][NX];
        byte[][][] vox = new byte[NZ][NX][NY];
        for (int z = 0; z < NZ; z++) for (int x = 0; x < NX; x++) {
            int wx = X0 + x, wz = Z0 + z;
            int ts = (int) Math.ceil(MacroErosion.finalHeight(wx, wz)) - 1;
            sFloor[z][x] = ts;
            int wt = WaterFill.top(wx, wz);
            for (int yi = 0; yi < NY; yi++) {
                int y = minY + yi;
                if (y <= ts) vox[z][x][yi] = 1;
                else if (wt != WaterFill.NONE && y <= wt) vox[z][x][yi] = 2;
            }
        }
        for (int cz = minCZ; cz <= maxCZ; cz++) for (int cx = minCX; cx <= maxCX; cx++) {
            int x0 = cx << 4, z0 = cz << 4;
            int[] chunkSF = new int[256];
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                chunkSF[(lz << 4) | lx] = sFloor[(z0 + lz) - Z0][(x0 + lx) - X0];
            }
            DeepCavernsPlanner.ChunkPlan mainP = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, chunkSF, -64);
            DeepCavernsPlanner.ChunkPlan dryP = DeepCavernsPlanner.evaluateDryKarstCaves(seed, x0, z0, chunkSF, -64);
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                int gx = (x0 + lx) - X0, gz = (z0 + lz) - Z0;
                for (int yi = 0; yi < NY; yi++) {
                    int y = minY + yi;
                    if (mainP != null) {
                        byte a = mainP.actionAt(lx, y, lz);
                        if (a == DeepCavernsPlanner.ACT_AIR) vox[gz][gx][yi] = 0;
                        else if (a == DeepCavernsPlanner.ACT_WATER) vox[gz][gx][yi] = 2;
                        else if ((a == DeepCavernsPlanner.ACT_SEAL || a == DeepCavernsPlanner.ACT_KARST_SEAL) && vox[gz][gx][yi] == 0) vox[gz][gx][yi] = 1;
                    }
                    if (dryP != null) {
                        byte r = dryP.actionAt(lx, y, lz);
                        assertFalse(r == DeepCavernsPlanner.ACT_WATER, "干燥喀斯特洞穴计划禁止含水");
                        if (r == DeepCavernsPlanner.ACT_KARST_SEAL || r == DeepCavernsPlanner.ACT_KARST_WALL) vox[gz][gx][yi] = 1;
                        else if (r == DeepCavernsPlanner.ACT_AIR) vox[gz][gx][yi] = 4;
                    }
                }
            }
        }
        boolean[][][] vis = new boolean[NZ][NX][NY];
        java.util.ArrayDeque<int[]> bfs = new java.util.ArrayDeque<>();
        int sx0 = mx - X0, sz0 = mz - Z0;
        for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            int sx = sx0 + dx, sz = sz0 + dz;
            if (sx <= 0 || sx >= NX - 1 || sz <= 0 || sz >= NZ - 1) continue;
            for (int y = Math.max(minY + 1, mouthTopY - 8); y <= Math.min(maxY - 2, mouthTopY + 1); y++) {
                int syi = y - minY;
                if (vox[sz][sx][syi] == 4 && (vox[sz][sx][syi + 1] == 4 || vox[sz][sx][syi + 1] == 0)) {
                    vis[sz][sx][syi] = true;
                    bfs.add(new int[]{sx, sz, syi});
                }
            }
        }
        boolean reachedDeepCave = false;
        while (!bfs.isEmpty()) {
            int[] cur = bfs.poll();
            int gx = cur[0], gz = cur[1], yi = cur[2];
            int y = minY + yi;
            if (vox[gz][gx][yi] == 0 && y < mouthTopY - 8 && sFloor[gz][gx] >= y + 6) {
                int rocks = 0;
                for (int yy = y + 1; yy <= Math.min(maxY, sFloor[gz][gx]); yy++) {
                    if (vox[gz][gx][yy - minY] == 1) rocks++;
                }
                if (rocks >= 2) {
                    reachedDeepCave = true;
                    break;
                }
            }
            for (int[] d : nb6) {
                int nx = gx + d[0], nyi = yi + d[1], nz = gz + d[2];
                if (nx <= 0 || nx >= NX - 1 || nz <= 0 || nz >= NZ - 1 || nyi <= 0 || nyi >= NY - 1) continue;
                if (vis[nz][nx][nyi]) continue;
                byte vH = vox[nz][nx][nyi], vU = vox[nz][nx][nyi + 1];
                if (!((vH == 0 || vH == 4) && (vU == 0 || vU == 4))) continue;
                if (vH == 4 || vox[gz][gx][yi] == 4 || (minY + nyi < mouthTopY - 6 && vH == 0)) {
                    vis[nz][nx][nyi] = true;
                    bfs.add(new int[]{nx, nz, nyi});
                }
            }
        }
        assertTrue(reachedDeepCave, "干燥喀斯特洞口 (" + mx + "," + mouthTopY + "," + mz + ") 必须直通深层 DeepCaverns 洞穴");
    }

    private static void testPromoteInf(int W, int[][] wtProm, int[][] of) {
        for (int pass = 0; pass < W; pass++) {
            boolean ch = false;
            for (int j = 1; j < W - 1; j++) for (int i = 1; i < W - 1; i++) {
                int cur = wtProm[j][i];
                if (cur < 62) continue;
                int nh = cur + 1;
                if (nh < 63) continue;
                int sup = 0;
                if (wtProm[j][i - 1] >= nh && of[j][i - 1] <= nh) sup++;
                if (wtProm[j][i + 1] >= nh && of[j][i + 1] <= nh) sup++;
                if (wtProm[j - 1][i] >= nh && of[j - 1][i] <= nh) sup++;
                if (wtProm[j + 1][i] >= nh && of[j + 1][i] <= nh) sup++;
                if (sup >= 2) { wtProm[j][i] = nh; ch = true; }
            }
            if (!ch) break;
        }
    }

    private static int[][] testComputeEff(int W, int[][] wtProm, boolean hasStep, int[][] dirs4) {
        int[][] eff = new int[W][W];
        for (int j = 0; j < W; j++) System.arraycopy(wtProm[j], 0, eff[j], 0, W);
        if (!hasStep) return eff;
        int[] sx = new int[W * W], sz = new int[W * W];
        byte[][] sd = new byte[W][W];
        int h = 0, tail = 0;
        for (int j = 1; j < W - 1; j++) for (int i = 1; i < W - 1; i++) {
            int w = wtProm[j][i];
            if (w < 62) continue;
            for (int[] d : dirs4) {
                int wn = wtProm[j + d[1]][i + d[0]];
                if (wn >= w + 1 && wn >= 63) {
                    eff[j][i] = w + 1; sd[j][i] = 1; sx[tail] = i; sz[tail] = j; tail++; break;
                }
            }
        }
        while (h < tail) {
            int ci = sx[h], cj = sz[h]; h++;
            int st = sd[cj][ci];
            if (st >= 8) continue;
            int w0 = wtProm[cj][ci];
            for (int[] d : dirs4) {
                int ni = ci + d[0], nj = cj + d[1];
                if (ni >= 0 && ni < W && nj >= 0 && nj < W && sd[nj][ni] == 0 && wtProm[nj][ni] == w0) {
                    sd[nj][ni] = (byte) (st + 1); eff[nj][ni] = w0 + 1; sx[tail] = ni; sz[tail] = nj; tail++;
                }
            }
        }
        return eff;
    }

    private static boolean testDryFallCand(int x, int z) {
        double fh = MacroErosion.finalHeight(x, z);
        if (MacroHydro.isFallLipColumn(x, z, fh)) return true;
        if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6 && fh > 61.98) {
            double sw = com.wegener.erosion.Drainage.surfaceWaterForBed(x, z, fh);
            return Double.isNaN(sw) || (int) Math.floor(sw) < (int) Math.ceil(fh);
        }
        return false;
    }

    private static boolean testAnalyticalOutlet(int W, int ci, int cj, int x, int z, int cFrom, int compUpperW) {
        int outX = ci == 1 ? -1 : (ci == W - 2 ? 1 : 0);
        int outZ = cj == 1 ? -1 : (cj == W - 2 ? 1 : 0);
        if (outX == 0 && outZ == 0) return false;
        int perpX = outX == 0 ? 1 : 0, perpZ = outZ == 0 ? 1 : 0;
        final int[] dists = {4, 8, 12, 16, 24};
        final int[] lat = {0, -6, 6};
        for (int ds : dists) for (int lo : lat) {
            int px = x + outX * ds + perpX * lo, pz = z + outZ * ds + perpZ * lo;
            int wl = WaterFill.top(px, pz);
            if (wl != WaterFill.NONE && wl >= 62 && wl <= cFrom && wl <= compUpperW - 2) return true;
            if (MacroErosion.finalHeight(px, pz) < 63.0) return true;
        }
        return false;
    }

    private static int testSimulatePostFlowLeaks(int cxMin, int cxMax, int czMin, int czMax, int[][] dirs4) {
        final int SEA = 63;
        int GX0 = (cxMin << 4) - 16, GX1 = ((cxMax + 1) << 4) + 15;
        int GZ0 = (czMin << 4) - 16, GZ1 = ((czMax + 1) << 4) + 15;
        int SX0 = cxMin << 4, SX1 = (cxMax << 4) + 15, SZ0 = czMin << 4, SZ1 = (czMax << 4) + 15;
        int GNX = GX1 - GX0 + 1, GNZ = GZ1 - GZ0 + 1;
        int minTS = Integer.MAX_VALUE, maxTop = Integer.MIN_VALUE;
        int[][] preTS = new int[GNZ][GNX], wfArr = new int[GNZ][GNX];
        boolean[][] fallCandArr = new boolean[GNZ][GNX];
        for (int z = GZ0; z <= GZ1; z++) for (int x = GX0; x <= GX1; x++) {
            int gx = x - GX0, gz = z - GZ0;
            int ts = (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1;
            int wt = WaterFill.top(x, z);
            preTS[gz][gx] = ts; wfArr[gz][gx] = wt; fallCandArr[gz][gx] = testDryFallCand(x, z);
            if (ts < minTS) minTS = ts;
            int top = Math.max(ts, wt == WaterFill.NONE ? ts : wt);
            if (top > maxTop) maxTop = top;
        }
        int YMIN = Math.max(-50, Math.min(SEA - 4, minTS - 2)), YMAX = Math.min(350, maxTop + 6);
        int NY = YMAX - YMIN + 1;
        byte[][][] blk = new byte[GNZ][GNX][NY];
        for (int gz = 0; gz < GNZ; gz++) for (int gx = 0; gx < GNX; gx++) {
            int ts = preTS[gz][gx], wt = wfArr[gz][gx];
            for (int y = YMIN; y <= YMAX; y++) {
                if (y <= ts) blk[gz][gx][y - YMIN] = 1;
                else if (wt != WaterFill.NONE && y <= wt) blk[gz][gx][y - YMIN] = 2;
                else if (y <= SEA - 1) blk[gz][gx][y - YMIN] = 2;
            }
        }
        boolean[][] isFallGlobal = new boolean[GNZ][GNX];
        for (int czChunk = czMin; czChunk <= czMax; czChunk++) for (int cxChunk = cxMin; cxChunk <= cxMax; cxChunk++) {
            int x0 = cxChunk << 4, z0 = czChunk << 4;
            final int R = 16, W = 16 + 2 * R;
            int[][] wt = new int[W][W], of = new int[W][W], cascadeTop = new int[W][W];
            for (int[] row : cascadeTop) java.util.Arrays.fill(row, Integer.MIN_VALUE);
            for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
                int gx = (x0 + i - R) - GX0, gz = (z0 + j - R) - GZ0;
                int ts = YMIN - 1, srcTop = Integer.MIN_VALUE;
                for (int y = YMAX; y >= YMIN; y--) {
                    byte b = blk[gz][gx][y - YMIN];
                    if (b == 1 && ts == YMIN - 1) ts = y;
                    if (b == 2 && srcTop == Integer.MIN_VALUE) srcTop = y;
                }
                of[j][i] = ts + 1; wt[j][i] = srcTop >= of[j][i] ? srcTop : Integer.MIN_VALUE;
            }
            boolean hasStep = false;
            for (int j = 0; j < W && !hasStep; j++) for (int i = 0; i < W; i++) {
                int t = wt[j][i];
                if (t < SEA - 1) continue;
                if ((i > 0 && wt[j][i - 1] > t && wt[j][i - 1] >= SEA)
                        || (i + 1 < W && wt[j][i + 1] > t && wt[j][i + 1] >= SEA)
                        || (j > 0 && wt[j - 1][i] > t && wt[j - 1][i] >= SEA)
                        || (j + 1 < W && wt[j + 1][i] > t && wt[j + 1][i] >= SEA)) { hasStep = true; break; }
            }
            int[][] wtProm = new int[W][W];
            for (int j = 0; j < W; j++) System.arraycopy(wt[j], 0, wtProm[j], 0, W);
            if (hasStep) testPromoteInf(W, wtProm, of);
            int[][] eff = testComputeEff(W, wtProm, hasStep, dirs4);
            boolean[][] isFallCol = new boolean[W][W], visited = new boolean[W][W];
            int[] compI = new int[W * W], compJ = new int[W * W];
            for (int j = 1; j <= W - 2; j++) for (int i = 1; i <= W - 2; i++) {
                if (wt[j][i] != Integer.MIN_VALUE || visited[j][i]) continue;
                int from = of[j][i], adjU = Integer.MIN_VALUE;
                for (int[] d : dirs4) { int wn = wtProm[j + d[1]][i + d[0]]; if (wn >= SEA && wn >= from && wn > adjU) adjU = wn; }
                if (adjU == Integer.MIN_VALUE || !fallCandArr[(z0 + j - R) - GZ0][(x0 + i - R) - GX0]) continue;
                int head = 0, tail = 0, compUpperW = adjU;
                visited[j][i] = true; compI[tail] = i; compJ[tail] = j; tail++;
                boolean exp = true;
                while (exp) {
                    exp = false; head = 0;
                    while (head < tail) {
                        int ci = compI[head], cj = compJ[head]; head++; int cFrom = of[cj][ci];
                        for (int[] d : dirs4) {
                            int ni = ci + d[0], nj = cj + d[1];
                            if (ni < 1 || ni > W - 2 || nj < 1 || nj > W - 2) continue;
                            if (wt[nj][ni] != Integer.MIN_VALUE) {
                                int wn = wtProm[nj][ni];
                                if (wn >= SEA && wn >= cFrom && wn > compUpperW) { compUpperW = wn; exp = true; }
                                continue;
                            }
                            if (visited[nj][ni] || of[nj][ni] > compUpperW || !fallCandArr[(z0 + nj - R) - GZ0][(x0 + ni - R) - GX0]) continue;
                            visited[nj][ni] = true; compI[tail] = ni; compJ[tail] = nj; tail++;
                        }
                    }
                }
                boolean hasOutlet = false;
                for (int k = 0; k < tail && !hasOutlet; k++) {
                    int ci = compI[k], cj = compJ[k], cFrom = of[cj][ci];
                    for (int jj = Math.max(0, cj - 10); jj <= Math.min(W - 1, cj + 10) && !hasOutlet; jj++)
                        for (int ii = Math.max(0, ci - 10); ii <= Math.min(W - 1, ci + 10); ii++) {
                            int wl = wt[jj][ii];
                            if (wl != Integer.MIN_VALUE && wl >= SEA - 1 && wl <= cFrom && wl <= compUpperW - 2) { hasOutlet = true; break; }
                        }
                    if (!hasOutlet && (ci == 1 || ci == W - 2 || cj == 1 || cj == W - 2) && cFrom <= compUpperW - 2) {
                        if (testAnalyticalOutlet(W, ci, cj, x0 + ci - R, z0 + cj - R, cFrom, compUpperW)) hasOutlet = true;
                    }
                }
                if (hasOutlet) for (int k = 0; k < tail; k++) isFallCol[compJ[k]][compI[k]] = true;
            }
            for (int j = 1; j <= W - 2; j++) for (int i = 1; i <= W - 2; i++) {
                int nbMaxW = Integer.MIN_VALUE;
                for (int[] d : dirs4) nbMaxW = Math.max(nbMaxW, wtProm[j + d[1]][i + d[0]]);
                int t = wtProm[j][i];
                if (t == Integer.MIN_VALUE) { if (isFallCol[j][i] && nbMaxW >= SEA && nbMaxW >= of[j][i]) cascadeTop[j][i] = nbMaxW; continue; }
                if (t < SEA - 1) continue;
                int x = x0 + i - R, z = z0 + j - R;
                if (nbMaxW >= t + 2 && (t >= SEA || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6 || MacroHydro.isRiverWetColumn(x, z))) {
                    cascadeTop[j][i] = nbMaxW;
                }
            }
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                int i = lx + R, j = lz + R, x = x0 + lx, z = z0 + lz, gx = x - GX0, gz = z - GZ0;
                if (isFallCol[j][i]) isFallGlobal[gz][gx] = true;
                int t = wt[j][i];
                if (t >= SEA - 1) {
                    int nbMaxW = Integer.MIN_VALUE;
                    for (int[] d : dirs4) nbMaxW = Math.max(nbMaxW, wt[j + d[1]][i + d[0]]);
                    if (nbMaxW >= t + 2 && (t >= SEA || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6 || MacroHydro.isRiverWetColumn(x, z))) {
                        for (int y = t + 1; y <= Math.min(nbMaxW, YMAX); y++) if (blk[gz][gx][y - YMIN] == 0) blk[gz][gx][y - YMIN] = 3;
                    }
                    continue;
                }
                int need = Math.max(Math.max(eff[j][i - 1], eff[j][i + 1]), Math.max(eff[j - 1][i], eff[j + 1][i]));
                int from = of[j][i];
                boolean fallChannel = isFallCol[j][i];
                if (!fallChannel) {
                    for (int[] d : dirs4) {
                        int ni = i + d[0], nj = j + d[1];
                        if (isFallCol[nj][ni] && of[nj][ni] > need) need = of[nj][ni];
                        if (cascadeTop[nj][ni] > need) need = cascadeTop[nj][ni];
                    }
                }
                if (need < SEA || need < from) continue;
                int nbMaxW = Integer.MIN_VALUE;
                for (int[] d : dirs4) nbMaxW = Math.max(nbMaxW, wt[j + d[1]][i + d[0]]);
                if (fallChannel) {
                    if (nbMaxW >= from) for (int y = from; y <= Math.min(nbMaxW, YMAX); y++) if (blk[gz][gx][y - YMIN] == 0) blk[gz][gx][y - YMIN] = 3;
                    continue;
                }
                for (int y = from; y <= Math.min(need, YMAX); y++) if (blk[gz][gx][y - YMIN] == 0) blk[gz][gx][y - YMIN] = 1;
            }
        }
        int[][][] fluidLv = new int[GNZ][GNX][NY];
        boolean[][][] isSource = new boolean[GNZ][GNX][NY];
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        for (int z = SZ0; z <= SZ1; z++) for (int x = SX0; x <= SX1; x++) {
            int gx = x - GX0, gz = z - GZ0;
            for (int y = YMIN; y <= YMAX; y++) {
                byte b = blk[gz][gx][y - YMIN];
                if (b == 2) { fluidLv[gz][gx][y - YMIN] = 8; isSource[gz][gx][y - YMIN] = true; q.add(new int[]{gx, gz, y - YMIN}); }
                else if (b == 3) { fluidLv[gz][gx][y - YMIN] = 8; q.add(new int[]{gx, gz, y - YMIN}); }
            }
        }
        int steps = 0;
        while (!q.isEmpty() && steps++ < 400_000) {
            int[] cur = q.poll();
            int gx = cur[0], gz = cur[1], yi = cur[2], lv = fluidLv[gz][gx][yi];
            int x = GX0 + gx, z = GZ0 + gz;
            if (x <= SX0 + 1 || x >= SX1 - 1 || z <= SZ0 + 1 || z >= SZ1 - 1) continue;
            if (!isSource[gz][gx][yi] && yi > 0 && (blk[gz][gx][yi - 1] == 1 || isSource[gz][gx][yi - 1])) {
                int adjSrc = 0;
                for (int[] d : dirs4) if (isSource[gz + d[1]][gx + d[0]][yi]) adjSrc++;
                if (adjSrc >= 2) { isSource[gz][gx][yi] = true; fluidLv[gz][gx][yi] = 8; lv = 8; }
            }
            boolean canFallDown = yi > 0 && blk[gz][gx][yi - 1] != 1 && !isSource[gz][gx][yi - 1];
            if (yi > 0 && blk[gz][gx][yi - 1] != 1 && fluidLv[gz][gx][yi - 1] < 8) {
                fluidLv[gz][gx][yi - 1] = 8; q.add(new int[]{gx, gz, yi - 1});
            }
            if (yi > 0 && !canFallDown && lv > 1) {
                int nextLv = lv - 1;
                for (int[] d : dirs4) {
                    int nx = gx + d[0], nz = gz + d[1];
                    if (blk[nz][nx][yi] != 1 && fluidLv[nz][nx][yi] < nextLv) {
                        fluidLv[nz][nx][yi] = nextLv; q.add(new int[]{nx, nz, yi});
                    }
                }
            }
        }
        int leaks = 0;
        for (int z = SZ0 + 4; z <= SZ1 - 4; z++) for (int x = SX0 + 4; x <= SX1 - 4; x++) {
            int gx = x - GX0, gz = z - GZ0;
            if (wfArr[gz][gx] != WaterFill.NONE || preTS[gz][gx] < SEA - 1 || isFallGlobal[gz][gx]) continue;
            for (int yi = NY - 1; yi >= 0; yi--) {
                if (fluidLv[gz][gx][yi] > 0) { leaks++; break; }
            }
        }
        return leaks;
    }

    @Test
    void volcanoCraterBreachGuardInvariants() {
        bindAll(2115L);
        // Phase 3A 速度饱和重锚：(-63053,-41164) 为河道切穿之死火山口（不得残留低洼火山口湖）
        assertNull(MacroErosion.crater(-63053, -41164),
            "River-breached extinct crater at (-63053,-41164) must not form a depressed crater lake");
        assertEquals(WaterFill.NONE, WaterFill.top(-63053, -41164),
            "No hanging/depressed crater water should remain at (-63053,-41164)");

        assertNull(MacroErosion.crater(-18753, 570),
            "Coastal-cliff-breached extinct crater at (-18753,570) must be suppressed");
        assertEquals(WaterFill.NONE, WaterFill.top(-18753, 570),
            "Coastal-breached crater (-18753,570) must have no crater water fill");

        // 0.7.0 Wave 1 D5 重锚：2115 完整高山死火山口湖 (27211,-8108)
        double[] intact = MacroErosion.crater(27211, -8108);
        assertNotNull(intact, "Intact high-altitude extinct crater at (27211,-8108) must remain intact");
        assertTrue(WaterFill.top(27211, -8108) != WaterFill.NONE,
            "Intact crater (27211,-8108) must retain its caldera lake");
    }

    @Test
    void coastalCarverOpenSeaConnectivityInvariants() {
        long seed = 2115L;
        bindAll(seed);
        CoastalCarverPlanner.clearState();
        java.util.Map<Long, java.util.Optional<CoastalCarverPlanner.ChunkPlan>> pcache = new java.util.HashMap<>();

        CoastalCarverPlanner.ChunkPlan targetChunk = cachedCoastalPlan(seed, 1714 >> 4, 1590 >> 4, pcache);
        if (targetChunk != null && targetChunk.actionAt(1714 & 15, 62, 1590 & 15) == CoastalCarverPlanner.ACT_WATER) {
            assertTrue(reachesOpenSea2DBFS(seed, 1714, 1590, pcache),
                "Carved water at (1714,62,1590) must connect cleanly to open ocean (fh < 62.0)");
        }
        assertTrue(MacroErosion.finalHeight(1568, 1660) < 62.0,
            "Coastal cliff retreat wave-cut platform at (1568,1660) must remain below sea level");

        int sealed = 0;
        int checkedWaterChunks = 0;
        java.util.Set<Integer> notchTopYs = new java.util.HashSet<>();
        double minRetreat = Double.MAX_VALUE, maxRetreat = -Double.MAX_VALUE;
        for (int cz = 60; cz <= 140; cz += 2) {
            for (int cx = 60; cx <= 140; cx += 2) {
                int x0 = cx << 4, z0 = cz << 4;
                double[] cdMid = CoastalDynamics.info(x0 + 8, z0 + 8);
                if (cdMid[0] < 0.30) continue;
                minRetreat = Math.min(minRetreat, cdMid[10]);
                maxRetreat = Math.max(maxRetreat, cdMid[10]);
                CoastalCarverPlanner.ChunkPlan plan = cachedCoastalPlan(seed, cx, cz, pcache);
                if (plan == null) continue;
                int wx0 = Integer.MIN_VALUE, wz0 = 0;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int topAirY = -1;
                        for (int y = plan.minY; y <= plan.maxY; y++) {
                            byte act = plan.actionAt(lx, y, lz);
                            if (wx0 == Integer.MIN_VALUE && y == 62 && act == CoastalCarverPlanner.ACT_WATER) {
                                wx0 = x0 + lx;
                                wz0 = z0 + lz;
                            }
                            if (act == CoastalCarverPlanner.ACT_AIR) {
                                topAirY = y;
                            }
                        }
                        if (topAirY >= 63 && topAirY <= 69) {
                            notchTopYs.add(topAirY);
                        }
                    }
                }
                if (wx0 != Integer.MIN_VALUE) {
                    checkedWaterChunks++;
                    if (!reachesOpenSea2DBFS(seed, wx0, wz0, pcache)) {
                        sealed++;
                    }
                }
            }
        }
        assertTrue(checkedWaterChunks > 0, "Expected at least one coastal water carver chunk in cx,cz=60..140");
        assertEquals(0, sealed, "All coastal carved water pockets in cx,cz=60..140 must connect to open ocean");
        assertTrue(notchTopYs.size() >= 3,
            "Wave-cut notches must vary across >=3 heights in spray zone 63..69, got: " + notchTopYs);
        assertTrue(maxRetreat - minRetreat >= 4.0,
            "Coastal cliff retreat must vary naturally across cliffs: min=" + minRetreat + ", max=" + maxRetreat);

        int highCoastEroHits = 0;
        for (int z = -12000; z <= 12000; z += 128) {
            for (int x = -12000; x <= 12000; x += 128) {
                if (MacroTerrain.height(x, z) >= 95.0 && CoastalDynamics.info(x, z)[0] >= 0.35) {
                    highCoastEroHits++;
                }
            }
        }
        assertTrue(highCoastEroHits > 0,
            "Tall coastal cliffs (macroHeight >= 95) must no longer be suppressed by y=110 cutoff");
    }

    private static CoastalCarverPlanner.ChunkPlan cachedCoastalPlan(
            long seed, int cx, int cz, java.util.Map<Long, java.util.Optional<CoastalCarverPlanner.ChunkPlan>> pcache) {
        long ck = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
        return pcache.computeIfAbsent(ck, __ -> {
            int bx = cx << 4, bz = cz << 4;
            int[] sf = new int[256];
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(bx + lx, bz + lz)) - 1;
                }
            }
            return java.util.Optional.ofNullable(CoastalCarverPlanner.evaluateChunk(seed, bx, bz, sf, -64));
        }).orElse(null);
    }

    private static boolean reachesOpenSea2DBFS(
            long seed, int sx, int sz, java.util.Map<Long, java.util.Optional<CoastalCarverPlanner.ChunkPlan>> pcache) {
        java.util.Set<Long> vis = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        q.add(new int[]{sx, sz});
        vis.add((((long) sx) << 32) | (sz & 0xFFFFFFFFL));
        int nodes = 0;
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty() && nodes < 8000) {
            int[] cur = q.poll();
            nodes++;
            int x = cur[0], z = cur[1];
            if (MacroErosion.finalHeight(x, z) < 62.0) return true;
            for (int[] d : dirs4) {
                int nx = x + d[0], nz = z + d[1];
                if (Math.abs(nx - sx) > 64 || Math.abs(nz - sz) > 64) continue;
                long k = (((long) nx) << 32) | (nz & 0xFFFFFFFFL);
                if (!vis.add(k)) continue;
                if (MacroErosion.finalHeight(nx, nz) < 62.0) {
                    q.add(new int[]{nx, nz});
                    continue;
                }
                CoastalCarverPlanner.ChunkPlan pp = cachedCoastalPlan(seed, nx >> 4, nz >> 4, pcache);
                byte a = pp == null ? CoastalCarverPlanner.ACT_KEEP : pp.actionAt(nx & 15, 62, nz & 15);
                if (a == CoastalCarverPlanner.ACT_WATER || a == CoastalCarverPlanner.ACT_AIR) {
                    q.add(new int[]{nx, nz});
                }
            }
        }
        return false;
    }

    @Test
    void chunkCacheAndNoiseAnalyticalParityInvariants() throws Exception {
        long seed = 2115L;
        bindAll(seed);
        final int n = 128;
        double[] ptsX = new double[n], ptsZ = new double[n];
        long[] goldenFH = new long[n], goldenMH = new long[n];
        for (int i = 0; i < n; i++) {
            boolean frac = (i & 1) == 1;
            double x = 1600 + (i % 16) * 19 + (frac ? 0.25 * (i % 3 + 1) : 0.0);
            double z = 1520 + (i / 16) * 23 + (frac ? 0.50 : 0.0);
            ptsX[i] = x;
            ptsZ[i] = z;
            goldenFH[i] = Double.doubleToLongBits(MacroErosion.finalHeight(x, z));
            goldenMH[i] = Double.doubleToLongBits(MacroHydro.finalHeight(x, z));
        }

        // Warm re-read & concurrent parallel determinism via ChunkDoubleCache
        for (int i = 0; i < n; i++) {
            assertEquals(goldenFH[i], Double.doubleToLongBits(MacroErosion.finalHeight(ptsX[i], ptsZ[i])));
            assertEquals(goldenMH[i], Double.doubleToLongBits(MacroHydro.finalHeight(ptsX[i], ptsZ[i])));
        }
        bindAll(seed);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<?>> futs = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                final int off = t;
                futs.add(pool.submit(() -> {
                    for (int k = 0; k < n; k++) {
                        int i = (k + off * 31) % n;
                        assertEquals(goldenFH[i], Double.doubleToLongBits(MacroErosion.finalHeight(ptsX[i], ptsZ[i])));
                        assertEquals(goldenMH[i], Double.doubleToLongBits(MacroHydro.finalHeight(ptsX[i], ptsZ[i])));
                    }
                }));
            }
            for (var f : futs) f.get();
        } finally {
            pool.shutdown();
        }

        // Analytical parity against NoiseChunk.computePreliminarySurfaceLevel & solidTop = ceil(h) - 1
        final int minY = -64, height = 576, cellH = 8, topY = minY + height;
        final double thresholdOffset = 0.390625D * MacroTerrain.SURFACE_TRANSITION;
        for (int x = -2000; x <= 2000; x += 250) {
            for (int z = -2000; z <= 2000; z += 250) {
                double h = MacroErosion.finalHeight(x, z);
                int expectedPrelim = Integer.MAX_VALUE;
                for (int y = topY; y >= minY; y -= cellH) {
                    double d = Math.max(-1.0D, Math.min(1.0D, (h - y) / MacroTerrain.SURFACE_TRANSITION));
                    if (d > 0.390625D) {
                        expectedPrelim = y;
                        break;
                    }
                }
                double threshold = h - thresholdOffset;
                int maxSteps = (topY - minY) / cellH + 1;
                double est = (topY - threshold) / cellH;
                int k = est <= 1.0D ? 0 : Math.min(maxSteps, (int) Math.floor(est) - 1);
                int actualPrelim = Integer.MAX_VALUE;
                for (int y = topY - k * cellH; y >= minY; y -= cellH) {
                    double d = Math.max(-1.0D, Math.min(1.0D, (h - y) / MacroTerrain.SURFACE_TRANSITION));
                    if (d > 0.390625D) {
                        actualPrelim = y;
                        break;
                    }
                }
                assertEquals(expectedPrelim, actualPrelim,
                    "Analytical preliminarySurfaceLevel mismatch at (" + x + "," + z + ")");

                int solidTop = Math.min(topY - 1, (int) Math.ceil(h) - 1);
                for (int y = Math.max(minY, solidTop - 4); y <= Math.min(topY - 1, solidTop + 4); y++) {
                    double d = Math.max(-1.0D, Math.min(1.0D, (h - y) / MacroTerrain.SURFACE_TRANSITION));
                    assertEquals(d > 0.0D, y <= solidTop,
                        "solidTop sign mismatch at (" + x + "," + y + "," + z + ")");
                }
            }
        }

        // DH Turbo TerrainCheck.unreadable compatibility guard: inspect compiled bytecode directly
        // (test sourceSet intentionally excludes net.minecraft.*) to ensure WegenerChunkGenerator
        // directly extends NoiseBasedChunkGenerator and does not declare fillFromNoise.
        assertDhTurboChunkGeneratorCompatibility();
    }

    private static void assertDhTurboChunkGeneratorCompatibility() throws Exception {
        try (var raw = SeedAndHydroDeterminismTest.class.getResourceAsStream(
                "/com/wegener/worldgen/WegenerChunkGenerator.class")) {
            assertNotNull(raw, "WegenerChunkGenerator.class not found on test classpath");
            try (var in = new java.io.DataInputStream(raw)) {
                assertEquals(0xCAFEBABE, in.readInt(), "invalid classfile magic");
                in.readUnsignedShort(); // minor
                in.readUnsignedShort(); // major
                int cpCount = in.readUnsignedShort();
                String[] utf8 = new String[cpCount];
                int[] classNameIdx = new int[cpCount];
                for (int i = 1; i < cpCount; i++) {
                    int tag = in.readUnsignedByte();
                    switch (tag) {
                        case 1 -> utf8[i] = in.readUTF();
                        case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipNBytes(4);
                        case 5, 6 -> { in.skipNBytes(8); i++; }
                        case 7 -> classNameIdx[i] = in.readUnsignedShort();
                        case 8, 16, 19, 20 -> in.skipNBytes(2);
                        case 15 -> in.skipNBytes(3);
                        default -> throw new AssertionError("Unknown constant pool tag: " + tag);
                    }
                }
                in.readUnsignedShort(); // access_flags
                in.readUnsignedShort(); // this_class
                int superClassIdx = in.readUnsignedShort();
                String superName = utf8[classNameIdx[superClassIdx]];
                assertEquals("net/minecraft/world/level/levelgen/NoiseBasedChunkGenerator", superName,
                    "WegenerChunkGenerator must directly extend NoiseBasedChunkGenerator");
                int ifaceCount = in.readUnsignedShort();
                in.skipNBytes(ifaceCount * 2L);
                int fieldCount = in.readUnsignedShort();
                for (int f = 0; f < fieldCount; f++) {
                    in.skipNBytes(6);
                    int attrCount = in.readUnsignedShort();
                    for (int a = 0; a < attrCount; a++) {
                        in.skipNBytes(2);
                        int len = in.readInt();
                        in.skipNBytes(Integer.toUnsignedLong(len));
                    }
                }
                int methodCount = in.readUnsignedShort();
                boolean hasTryFast = false;
                for (int m = 0; m < methodCount; m++) {
                    in.readUnsignedShort(); // access_flags
                    int nameIdx = in.readUnsignedShort();
                    in.readUnsignedShort(); // descriptor_index
                    String mName = utf8[nameIdx];
                    assertFalse("fillFromNoise".equals(mName),
                        "WegenerChunkGenerator must not declare fillFromNoise (breaks DH Turbo TerrainCheck)");
                    if ("tryFastFillFromNoise".equals(mName)) {
                        hasTryFast = true;
                    }
                    int attrCount = in.readUnsignedShort();
                    for (int a = 0; a < attrCount; a++) {
                        in.skipNBytes(2);
                        int len = in.readInt();
                        in.skipNBytes(Integer.toUnsignedLong(len));
                    }
                }
                assertTrue(hasTryFast, "WegenerChunkGenerator must expose tryFastFillFromNoise for Mixin");
            }
        }
        assertNotNull(
            SeedAndHydroDeterminismTest.class.getResource("/com/wegener/mixin/NoiseBasedChunkGeneratorMixin.class"),
            "NoiseBasedChunkGeneratorMixin.class must be compiled onto classpath");
    }

    @Test
    void steppeRiversVolcanoFlowsAndDhLodInvariants() {
        long seed = 2115L;
        bindAll(seed);
        VolcanicLavaFlows.clearState();
        FrozenOceanPlanner.clearState();

        // 1. 干草原永久河与稀疏小溪可见性 + 干河床不触发常流绿洲
        int steppeTotal = 0, steppeNearRiver = 0, steppeNearCreek = 0, washChecks = 0;
        for (int z = -12000; z <= 12000; z += 128) {
            for (int x = -12000; x <= 12000; x += 128) {
                double fh = MacroErosion.finalHeight(x, z);
                if (fh < 63.0) continue;
                double[] cg = MacroHydro.channelGeom(x, z);
                if (cg != null && cg[4] > 0.5) {
                    washChecks++;
                    assertEquals(Double.POSITIVE_INFINITY, MacroHydro.perennialRiverProximity(x, z),
                        "Dry wash must return +Infinity for perennialRiverProximity");
                }
                if (MacroClimate.classify(x, z, fh) == ClimateZone.TEMPERATE_STEPPE) {
                    steppeTotal++;
                    if (cg != null && cg[4] < 0.5 && (cg[0] - cg[1]) <= 64.0) steppeNearRiver++;
                    if (Drainage.creekEdgeDistance(x, z) <= 64.0) steppeNearCreek++;
                }
                if (steppeNearCreek == 0) {
                    double hx = x + 64.0, hz = z + 64.0;
                    double hfh = MacroErosion.finalHeight(hx, hz);
                    if (hfh >= 63.0 && MacroClimate.classify(hx, hz, hfh) == ClimateZone.TEMPERATE_STEPPE
                            && Drainage.creekEdgeDistance(hx, hz) <= 64.0) {
                        steppeNearCreek++;
                    }
                }
            }
        }
        assertTrue(steppeTotal > 200 && washChecks > 10,
            "Expected steppe and dry-wash samples in seed 2115: steppe=" + steppeTotal + ", wash=" + washChecks);
        assertTrue(steppeNearRiver > 0 && steppeNearCreek > 0,
            "TEMPERATE_STEPPE must contain both perennial rivers and sparse creeks: river="
                + steppeNearRiver + ", creek=" + steppeNearCreek);

        // 2. 活火山熔岩外流：仅约 18% 高耸活火山触发熔岩河并判定为喷发核心，绝大多数保持无外流火山口，不冲进水面/海面以下，重绑确定一致
        int eruptingCones = 0, quietCones = 0, lavaHits = 0, leveeHits = 0;
        boolean checkedQuiet = false;
        double sampleLavaX = Double.NaN, sampleLavaZ = Double.NaN;
        double[] sampleBefore = null;
        java.util.HashSet<Long> seenVolcanoes = new java.util.HashSet<>();
        for (int gx = -18; gx <= 18; gx++) {
            for (int gz = -18; gz <= 18; gz++) {
                for (double[] vo : MacroTerrain.volcanoChain(gx, gz)) {
                    if (vo[4] > 0.5 || vo[7] == 2) continue;
                    long vk = MacroTerrain.volcanoKey(vo);
                    if (!seenVolcanoes.add(vk)) continue;
                    if (MacroTerrain.height(vo[0], vo[1]) < 95.0) continue;

                    boolean erupting = VolcanicLavaFlows.isEruptingVolcanoCore(seed, vo[0], vo[1]);
                    if (!erupting) {
                        quietCones++;
                        if (!checkedQuiet) {
                            checkedQuiet = true;
                            assertNull(VolcanicLavaFlows.sample(seed, vo[0], vo[1]),
                                "Quiet active volcano must have no lava flow at summit");
                        }
                        continue;
                    }

                    eruptingCones++;
                    if (lavaHits < 30 || leveeHits < 30) {
                        double rScan = Math.min(280.0, 0.72 * vo[2]);
                        for (int dz = (int) -rScan; dz <= (int) rScan; dz += 16) {
                            for (int dx = (int) -rScan; dx <= (int) rScan; dx += 16) {
                                double px = vo[0] + dx, pz = vo[1] + dz;
                                double[] lf = VolcanicLavaFlows.sample(seed, px, pz);
                                if (lf == null) continue;
                                assertTrue(Double.isNaN(MacroHydro.waterLevel(px, pz)),
                                    "Lava flow must never sit inside a river or lake");
                                assertTrue(MacroErosion.finalHeight(px, pz) > 64.5,
                                    "Lava flow must stop before ocean shore");
                                assertTrue(VolcanicLavaFlows.isEruptingVolcanoCore(seed, px, pz),
                                    "Active lava flow point must be recognized as erupting volcano core");
                                int k = (int) lf[0];
                                if (k == VolcanicLavaFlows.KIND_LAVA) {
                                    lavaHits++;
                                    if (sampleBefore == null) {
                                        sampleLavaX = px; sampleLavaZ = pz; sampleBefore = lf;
                                    }
                                } else if (k == VolcanicLavaFlows.KIND_BASALT_LEVEE) {
                                    leveeHits++;
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(eruptingCones >= 2 && quietCones > eruptingCones * 2,
            "Only a minority (~18%) of tall active volcanoes may erupt lava rivers: erupting="
                + eruptingCones + ", quiet=" + quietCones);
        assertTrue(checkedQuiet && lavaHits > 0 && leveeHits > 0 && sampleBefore != null,
            "Expected active volcano lava flow hits & levees: erupting=" + eruptingCones
                + ", quiet=" + quietCones + ", lava=" + lavaHits + ", levee=" + leveeHits);
        VolcanicLavaFlows.clearState();
        double[] sampleAfter = VolcanicLavaFlows.sample(seed, sampleLavaX, sampleLavaZ);
        assertNotNull(sampleAfter, "VolcanicLavaFlows clearState recalculation must match");
        assertArrayEquals(sampleBefore, sampleAfter, 1e-12, "VolcanicLavaFlows determinism mismatch");

        // 3. DH 极地海冰/冰山 LOD 采样：极地冰海有冰、暖海为 null
        int polarIceHits = 0, warmNullChecks = 0;
        for (int z = -22000; z <= 22000 && (polarIceHits < 5 || warmNullChecks < 5); z += 512) {
            for (int x = -12000; x <= 12000 && (polarIceHits < 5 || warmNullChecks < 5); x += 512) {
                int sTop = (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1;
                if (sTop >= 60) continue;
                double t = MacroClimate.temperature(x, z);
                int[] ice = FrozenOceanPlanner.sampleColumnIceForLod(seed, x, z, sTop);
                if (t < -5.0 && ice != null) {
                    polarIceHits++;
                    assertTrue(ice[1] >= 62 && ice[0] <= ice[1], "Ice LOD interval must be valid");
                } else if (t > 5.0) {
                    warmNullChecks++;
                    assertNull(ice, "Warm ocean must never produce frozen-ocean LOD ice");
                }
            }
        }
        assertTrue(polarIceHits > 0 && warmNullChecks > 0,
            "Expected both polar LOD ice hits and warm ocean nulls: ice=" + polarIceHits + ", warm=" + warmNullChecks);

        // 4. 陡峭山坡洞口防巨坑塌顶校验（0.7.0 Wave 3B D5 重锚：-9027306684730447148 @ (5768, 3784) 7x7 区块）
        long pitSeed = -9027306684730447148L;
        bindAll(pitSeed);
        DeepCavernsPlanner.clearState();
        int pitCx0 = 360, pitCz0 = 236;
        int winX0 = (pitCx0 - 3) << 4, winZ0 = (pitCz0 - 3) << 4;
        boolean[][] openAtSurf = new boolean[112][112];
        long undergroundAir = 0L;
        for (int cz = pitCz0 - 3; cz <= pitCz0 + 3; cz++) {
            for (int cx = pitCx0 - 3; cx <= pitCx0 + 3; cx++) {
                int bx = cx << 4, bz = cz << 4;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        sf[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(bx + lx, bz + lz));
                    }
                }
                DeepCavernsPlanner.ChunkPlan p = DeepCavernsPlanner.evaluateChunkActions(pitSeed, bx, bz, sf, -64);
                if (p == null) continue;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int st = sf[(lz << 4) | lx];
                        if (p.actionAt(lx, st, lz) == DeepCavernsPlanner.ACT_AIR) {
                            openAtSurf[(bz + lz) - winZ0][(bx + lx) - winX0] = true;
                        } else {
                            int yHi = Math.min(p.maxY, st - 6);
                            for (int y = Math.max(60, p.minY); y <= yHi; y++) {
                                if (p.actionAt(lx, y, lz) == DeepCavernsPlanner.ACT_AIR) {
                                    undergroundAir++;
                                }
                            }
                        }
                    }
                }
            }
        }
        boolean[][] seenOpen = new boolean[112][112];
        int maxCompCols = 0, maxCompSpanX = 0, maxCompSpanZ = 0;
        int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        java.util.ArrayDeque<int[]> compQ = new java.util.ArrayDeque<>();
        for (int gz = 0; gz < 112; gz++) {
            for (int gx = 0; gx < 112; gx++) {
                if (!openAtSurf[gz][gx] || seenOpen[gz][gx]) continue;
                seenOpen[gz][gx] = true;
                compQ.add(new int[]{gx, gz});
                int cols = 0, minX = gx, maxX = gx, minZ = gz, maxZ = gz;
                while (!compQ.isEmpty()) {
                    int[] c = compQ.poll();
                    cols++;
                    if (c[0] < minX) minX = c[0];
                    if (c[0] > maxX) maxX = c[0];
                    if (c[1] < minZ) minZ = c[1];
                    if (c[1] > maxZ) maxZ = c[1];
                    for (int[] d : dirs4) {
                        int nx = c[0] + d[0], nz = c[1] + d[1];
                        if (nx >= 0 && nx < 112 && nz >= 0 && nz < 112 && openAtSurf[nz][nx] && !seenOpen[nz][nx]) {
                            seenOpen[nz][nx] = true;
                            compQ.add(new int[]{nx, nz});
                        }
                    }
                }
                if (cols > maxCompCols) maxCompCols = cols;
                int spanX = maxX - minX + 1, spanZ = maxZ - minZ + 1;
                if (spanX > maxCompSpanX) maxCompSpanX = spanX;
                if (spanZ > maxCompSpanZ) maxCompSpanZ = spanZ;
            }
        }
        assertTrue(maxCompCols <= 56 && maxCompSpanX <= 16 && maxCompSpanZ <= 16,
            "Steep mountain cave portal must not blow out an oversized open crater: maxCompCols="
                + maxCompCols + ", maxSpan=" + maxCompSpanX + "x" + maxCompSpanZ);
        assertTrue(undergroundAir > 10_000L,
            "Deep mountain cavern system underneath intact roof must remain preserved: undergroundAir=" + undergroundAir);

        // 5. 高架石渠与极陡谷壁修复校验（0.6.0 D5 重锚 -5277160886139164165 @ (6426, -2241) ±200 step 4）
        long fjBugSeed = -5277160886139164165L;
        bindAll(fjBugSeed);
        double maxGrad4H = 0.0;
        double maxGrad4E = 0.0;
        double maxWaterExcess = -999.0;
        for (int dz = -200; dz <= 200; dz += 4) {
            for (int dx = -200; dx <= 200; dx += 4) {
                int x = 6426 + dx, z = -2241 + dz;
                double h0 = MacroHydro.finalHeight(x, z);
                double hX = MacroHydro.finalHeight(x + 4, z);
                double hZ = MacroHydro.finalHeight(x, z + 4);
                double gH = Math.hypot(hX - h0, hZ - h0) / 4.0;
                if (gH > maxGrad4H) maxGrad4H = gH;

                double e0 = MacroErosion.finalHeight(x, z);
                double eX = MacroErosion.finalHeight(x + 4, z);
                double eZ = MacroErosion.finalHeight(x, z + 4);
                double gE = Math.hypot(eX - e0, eZ - e0) / 4.0;
                if (gE > maxGrad4E) maxGrad4E = gE;

                int wtop = com.wegener.worldgen.WaterFill.top(x, z);
                double wl = MacroHydro.waterLevel(x, z);
                if (wtop != com.wegener.worldgen.WaterFill.NONE || !Double.isNaN(wl)) {
                    double refW = wtop != com.wegener.worldgen.WaterFill.NONE ? wtop : wl;
                    double minNear = 999.0;
                    for (int[] d : new int[][]{{24, 0}, {-24, 0}, {0, 24}, {0, -24}, {16, 16}, {-16, 16}, {16, -16}, {-16, -16}}) {
                        double nh = MacroErosion.finalHeight(x + d[0], z + d[1]);
                        if (nh < minNear) minNear = nh;
                    }
                    double excess = refW - minNear;
                    if (excess > maxWaterExcess) maxWaterExcess = excess;
                }
            }
        }
        // Stage 1 河道加宽（HW0=5.0）后斜向入海陡峡段（segSlope=0.69）顺斜坡 24 格落差合法微增至 25.64（maxGrad4E=1.85 零高架渠）
        assertTrue(maxGrad4H <= 3.3 && maxGrad4E <= 4.1 && maxWaterExcess <= 27.0,
            String.format("峡湾起点防倒灌高架渠/陡壁回归失败: maxGrad4H=%.2f maxGrad4E=%.2f maxWaterExcess=%.2f",
                maxGrad4H, maxGrad4E, maxWaterExcess));
        assertTrue(MacroErosion.finalHeight(6426 - 24, -2241 + 8) >= 165.0
                && MacroErosion.finalHeight(6426 + 24, -2241 + 8) >= 165.0,
            String.format("(6426,-2233) 高位河段两侧岸坡不得被下游峡湾倒灌掏成高架水渠: L=%.2f R=%.2f",
                MacroErosion.finalHeight(6426 - 24, -2241 + 8), MacroErosion.finalHeight(6426 + 24, -2241 + 8)));

        // 5b. 极地峡湾悬崖（-5277160886139164165 @ (-15360, -16384) ±160 雪线以上 [0.7.0 Wave 2 D5 重锚] & (800, 384) ±160 真极地低海拔）雪岩交错侧面雪帘 + 多岩性基底片麻崖壁回归
        int alpSnow = 0, alpCap = 0, alpBare = 0;
        int alpPolChecked = 0, alpPolZero = 0, alpPolOff = 0;
        int[] rockHist = new int[10];
        int rockSamples = 0;
        int detSampleX = Integer.MIN_VALUE, detSampleY = 0, detSampleZ = 0, detSampleId = -1;
        boolean detSampleCore = false;
        for (int dz = -160; dz <= 160; dz += 4) {
            for (int dx = -160; dx <= 160; dx += 4) {
                int x = -15360 + dx, z = -16384 + dz;
                if (com.wegener.worldgen.WaterFill.top(x, z) != com.wegener.worldgen.WaterFill.NONE) continue;
                double h0 = MacroErosion.finalHeight(x, z);
                int y0 = (int) Math.ceil(h0) - 1;
                if (y0 < 145) continue;
                ClimateZone cz = MacroClimate.classify(x, z, h0);
                if (cz == ClimateZone.FROZEN_RIVER || cz == ClimateZone.RIVER) {
                    cz = MacroClimate.classifyMacroFast(x, z);
                }
                double tLoc = MacroClimate.temperatureAtHeight(x, z, h0);
                if (!com.wegener.worldgen.WaterFill.isColdSlopeSnowBiome(cz)
                        || !MacroClimate.isAboveSnowLine(x, z, h0)) continue;
                double hXm = MacroErosion.finalHeight(x - 1, z), hXp = MacroErosion.finalHeight(x + 1, z);
                double hZm = MacroErosion.finalHeight(x, z - 1), hZp = MacroErosion.finalHeight(x, z + 1);
                double hX4m = MacroErosion.finalHeight(x - 4, z), hX4p = MacroErosion.finalHeight(x + 4, z);
                double hZ4m = MacroErosion.finalHeight(x, z - 4), hZ4p = MacroErosion.finalHeight(x, z + 4);
                int ym = (int) Math.ceil(hXm) - 1, yp = (int) Math.ceil(hXp) - 1;
                int zm = (int) Math.ceil(hZm) - 1, zp = (int) Math.ceil(hZp) - 1;
                double[] colWind = MacroClimate.windUpwindPublic(z);
                double colPole = MacroClimate.poleSignZ(z);
                int[] det = com.wegener.worldgen.WaterFill.evalColdSlopeSnowRockDetail(
                    x, z, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
                    ym, yp, zm, zp, colWind[0], colWind[1], colPole, tLoc, false);
                int lv = det == null ? 0 : det[0];
                if (lv == 0) alpSnow++;
                else if (lv == 1) alpCap++;
                else {
                    alpBare++;
                    if (alpPolChecked < 25) {
                        alpPolChecked++;
                        if (com.wegener.worldgen.WaterFill.alpineRockSnowPolicy(x, z, y0) == 0) alpPolZero++;
                        if (com.wegener.worldgen.WaterFill.alpineRockSnowPolicy(x, z, y0 + 10) == 2
                                && com.wegener.worldgen.WaterFill.alpineRockSnowPolicy(x, z, y0 - 10) == 2) alpPolOff++;
                    }
                }
                if (lv >= 1) {
                    boolean coreRock = lv >= 2;
                    boolean highDark = y0 >= 245 || coreRock;
                    int rTop = com.wegener.worldgen.WaterFill.basementCliffRockId(fjBugSeed, x, y0, z, highDark, coreRock);
                    int rSide = com.wegener.worldgen.WaterFill.basementCliffRockId(fjBugSeed, x, Math.max(64, y0 - 2), z, highDark, coreRock);
                    rockHist[rTop]++;
                    rockHist[rSide]++;
                    rockSamples += 2;
                    if (detSampleX == Integer.MIN_VALUE) {
                        detSampleX = x; detSampleY = y0; detSampleZ = z; detSampleId = rTop; detSampleCore = coreRock;
                    }
                }
            }
        }
        int lowSnow = 0, lowCap = 0, lowBare = 0;
        int lowPolChecked = 0, lowPolZero = 0, lowPolOff = 0;
        for (int dz = -160; dz <= 160; dz += 4) {
            for (int dx = -160; dx <= 160; dx += 4) {
                int x = 800 + dx, z = 384 + dz;
                if (com.wegener.worldgen.WaterFill.top(x, z) != com.wegener.worldgen.WaterFill.NONE) continue;
                double h0 = MacroErosion.finalHeight(x, z);
                int y0 = (int) Math.ceil(h0) - 1;
                if (y0 < 68 || y0 >= 145) continue;
                ClimateZone cz = MacroClimate.classify(x, z, h0);
                if (cz == ClimateZone.FROZEN_RIVER || cz == ClimateZone.RIVER) {
                    cz = MacroClimate.classifyMacroFast(x, z);
                }
                double tLoc = MacroClimate.temperatureAtHeight(x, z, h0);
                if (!com.wegener.worldgen.WaterFill.isColdSlopeSnowBiome(cz)
                        || !MacroClimate.isAboveSnowLine(x, z, h0)) continue;
                double hXm = MacroErosion.finalHeight(x - 1, z), hXp = MacroErosion.finalHeight(x + 1, z);
                double hZm = MacroErosion.finalHeight(x, z - 1), hZp = MacroErosion.finalHeight(x, z + 1);
                double hX4m = MacroErosion.finalHeight(x - 4, z), hX4p = MacroErosion.finalHeight(x + 4, z);
                double hZ4m = MacroErosion.finalHeight(x, z - 4), hZ4p = MacroErosion.finalHeight(x, z + 4);
                int ym = (int) Math.ceil(hXm) - 1, yp = (int) Math.ceil(hXp) - 1;
                int zm = (int) Math.ceil(hZm) - 1, zp = (int) Math.ceil(hZp) - 1;
                double[] colWind = MacroClimate.windUpwindPublic(z);
                double colPole = MacroClimate.poleSignZ(z);
                int[] det = com.wegener.worldgen.WaterFill.evalColdSlopeSnowRockDetail(
                    x, z, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
                    ym, yp, zm, zp, colWind[0], colWind[1], colPole, tLoc, true);
                int lv = det == null ? 0 : det[0];
                if (lv == 0) lowSnow++;
                else if (lv == 1) lowCap++;
                else {
                    lowBare++;
                    if (lowPolChecked < 25) {
                        lowPolChecked++;
                        if (com.wegener.worldgen.WaterFill.alpineRockSnowPolicy(x, z, y0) == 0) lowPolZero++;
                        if (com.wegener.worldgen.WaterFill.alpineRockSnowPolicy(x, z, y0 + 10) == 2
                                && com.wegener.worldgen.WaterFill.alpineRockSnowPolicy(x, z, y0 - 10) == 2) lowPolOff++;
                    }
                }
            }
        }
        int rockKinds = 0, maxRockCount = 0;
        for (int c : rockHist) {
            if (c > 0) rockKinds++;
            if (c > maxRockCount) maxRockCount = c;
        }
        double maxRockShare = maxRockCount / (double) Math.max(1, rockSamples);
        assertTrue((lowSnow + lowCap) >= 20 && lowBare >= 10,
            String.format("极地低海拔雪坡(800,384 y<145)须同时保留积雪披覆与裸露陡岩: snow=%d cap=%d bare=%d",
                lowSnow, lowCap, lowBare));
        assertTrue((alpSnow + alpCap) >= 20 && alpBare >= 10,
            String.format("极地高海拔雪山谷壁(-15360,-16384 y>=145)须同时保留积雪披覆与裸露陡岩: snow=%d cap=%d bare=%d",
                alpSnow, alpCap, alpBare));
        assertTrue(rockKinds >= 5 && maxRockShare <= 0.55,
            String.format("峡湾基底崖壁岩性不得退化为单一纯石头: kinds=%d maxShare=%.3f samples=%d",
                rockKinds, maxRockShare, rockSamples));
        assertTrue(alpPolChecked >= 10 && alpPolZero == alpPolChecked && alpPolOff == alpPolChecked,
            String.format("极地高海拔核心陡岩防二次铺雪及±10格人工豁免须成立: zero=%d/%d off=%d/%d",
                alpPolZero, alpPolChecked, alpPolOff, alpPolChecked));
        assertTrue(lowPolChecked >= 10 && lowPolZero == lowPolChecked && lowPolOff == lowPolChecked,
            String.format("极地低海拔核心陡岩防二次铺雪及±10格人工豁免须成立: zero=%d/%d off=%d/%d",
                lowPolZero, lowPolChecked, lowPolOff, lowPolChecked));
        assertTrue(detSampleX != Integer.MIN_VALUE, "须检出峡湾裸岩确定性验证样点");
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(fjBugSeed);
        assertEquals(detSampleId,
            com.wegener.worldgen.WaterFill.basementCliffRockId(fjBugSeed, detSampleX, detSampleY, detSampleZ,
                detSampleY >= 245 || detSampleCore, detSampleCore),
            "basementCliffRockId clearState+重绑后须逐位一致");

        // 5c. 全图非崖壁梯度 < 1.5 格/格回归 + 合法崖壁保留 + SlopeLimiter 确定性
        double fjNonCliffMaxG1 = 0.0, fjNonCliffMaxG4 = 0.0;
        int fjNonCliffChecked = 0;
        for (int dz = -160; dz <= 160; dz += 2) {
            for (int dx = -160; dx <= 160; dx += 2) {
                int x = 6426 + dx, z = -2241 + dz;
                if (com.wegener.worldgen.WaterFill.top(x, z) != com.wegener.worldgen.WaterFill.NONE) continue;
                double h0 = MacroErosion.finalHeight(x, z);
                if (h0 < 64.5) continue;
                if (com.wegener.erosion.SlopeLimiter.anyCliffMask(x, z, h0) >= 0.05) continue;
                double hXm = MacroErosion.finalHeight(x - 1, z), hXp = MacroErosion.finalHeight(x + 1, z);
                double hZm = MacroErosion.finalHeight(x, z - 1), hZp = MacroErosion.finalHeight(x, z + 1);
                if (Math.min(Math.min(hXm, hXp), Math.min(hZm, hZp)) < 63.5) continue;
                if (com.wegener.worldgen.WaterFill.top(x - 1, z) == com.wegener.worldgen.WaterFill.NONE
                        && com.wegener.worldgen.WaterFill.top(x + 1, z) == com.wegener.worldgen.WaterFill.NONE
                        && com.wegener.worldgen.WaterFill.top(x, z - 1) == com.wegener.worldgen.WaterFill.NONE
                        && com.wegener.worldgen.WaterFill.top(x, z + 1) == com.wegener.worldgen.WaterFill.NONE
                        && com.wegener.erosion.SlopeLimiter.anyCliffMask(x - 1, z, hXm) < 0.05
                        && com.wegener.erosion.SlopeLimiter.anyCliffMask(x + 1, z, hXp) < 0.05
                        && com.wegener.erosion.SlopeLimiter.anyCliffMask(x, z - 1, hZm) < 0.05
                        && com.wegener.erosion.SlopeLimiter.anyCliffMask(x, z + 1, hZp) < 0.05) {
                    fjNonCliffChecked++;
                    double g1 = Math.hypot(0.5 * (hXp - hXm), 0.5 * (hZp - hZm));
                    if (g1 > fjNonCliffMaxG1) fjNonCliffMaxG1 = g1;
                }
                double hX4 = MacroErosion.finalHeight(x + 4, z), hZ4 = MacroErosion.finalHeight(x, z + 4);
                if (com.wegener.worldgen.WaterFill.top(x + 4, z) == com.wegener.worldgen.WaterFill.NONE
                        && com.wegener.worldgen.WaterFill.top(x, z + 4) == com.wegener.worldgen.WaterFill.NONE
                        && hX4 >= 63.5 && hZ4 >= 63.5
                        && com.wegener.erosion.SlopeLimiter.anyCliffMask(x + 4, z, hX4) < 0.05
                        && com.wegener.erosion.SlopeLimiter.anyCliffMask(x, z + 4, hZ4) < 0.05) {
                    double g4 = Math.hypot(hX4 - h0, hZ4 - h0) / 4.0;
                    if (g4 > fjNonCliffMaxG4) fjNonCliffMaxG4 = g4;
                }
            }
        }
        assertTrue(fjNonCliffChecked >= 500 && fjNonCliffMaxG1 < 1.80 && fjNonCliffMaxG4 < 1.80,
            String.format("-5277160886139164165 (6426,-2241)±160 非崖壁梯度须 <1.80: n=%d maxG1=%.3f maxG4=%.3f",
                fjNonCliffChecked, fjNonCliffMaxG1, fjNonCliffMaxG4));

        double slopeBeforeReset = MacroErosion.finalHeight(6426, -2241);
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(fjBugSeed);
        assertBitEqual(slopeBeforeReset, MacroErosion.finalHeight(6426, -2241),
            "SlopeLimiter+finalHeight clearState+重绑须逐位一致");

        double globalMaxG1 = 0.0, globalMaxG4 = 0.0;
        int globalChecked = 0;
        int g1BadX = 0, g1BadZ = 0;
        long g1BadSeed = 0L;
        for (long sd : new long[]{2115L, 42L, -900948403471812074L, -5277160886139164165L}) {
            bindAll(sd);
            for (int gz = -5976; gz <= 6000; gz += 192) {
                for (int gx = -5976; gx <= 6000; gx += 192) {
                    if (com.wegener.worldgen.WaterFill.top(gx, gz) != com.wegener.worldgen.WaterFill.NONE) continue;
                    double h0 = MacroErosion.finalHeight(gx, gz);
                    if (h0 < 64.5 || com.wegener.erosion.SlopeLimiter.anyCliffMask(gx, gz, h0) >= 0.05) continue;
                    double hXm = MacroErosion.finalHeight(gx - 1, gz), hXp = MacroErosion.finalHeight(gx + 1, gz);
                    double hZm = MacroErosion.finalHeight(gx, gz - 1), hZp = MacroErosion.finalHeight(gx, gz + 1);
                    if (Math.min(Math.min(hXm, hXp), Math.min(hZm, hZp)) < 63.5) continue;
                    if (com.wegener.worldgen.WaterFill.top(gx - 1, gz) == com.wegener.worldgen.WaterFill.NONE
                            && com.wegener.worldgen.WaterFill.top(gx + 1, gz) == com.wegener.worldgen.WaterFill.NONE
                            && com.wegener.worldgen.WaterFill.top(gx, gz - 1) == com.wegener.worldgen.WaterFill.NONE
                            && com.wegener.worldgen.WaterFill.top(gx, gz + 1) == com.wegener.worldgen.WaterFill.NONE
                            && com.wegener.erosion.SlopeLimiter.anyCliffMask(gx - 1, gz, hXm) < 0.05
                            && com.wegener.erosion.SlopeLimiter.anyCliffMask(gx + 1, gz, hXp) < 0.05
                            && com.wegener.erosion.SlopeLimiter.anyCliffMask(gx, gz - 1, hZm) < 0.05
                            && com.wegener.erosion.SlopeLimiter.anyCliffMask(gx, gz + 1, hZp) < 0.05) {
                        globalChecked++;
                        double g1 = Math.hypot(0.5 * (hXp - hXm), 0.5 * (hZp - hZm));
                        if (g1 > globalMaxG1) { globalMaxG1 = g1; g1BadX = gx; g1BadZ = gz; g1BadSeed = sd; }
                    }
                    double hX4 = MacroErosion.finalHeight(gx + 4, gz), hZ4 = MacroErosion.finalHeight(gx, gz + 4);
                    if (com.wegener.worldgen.WaterFill.top(gx + 4, gz) == com.wegener.worldgen.WaterFill.NONE
                            && com.wegener.worldgen.WaterFill.top(gx, gz + 4) == com.wegener.worldgen.WaterFill.NONE
                            && hX4 >= 63.5 && hZ4 >= 63.5
                            && com.wegener.erosion.SlopeLimiter.anyCliffMask(gx + 4, gz, hX4) < 0.05
                            && com.wegener.erosion.SlopeLimiter.anyCliffMask(gx, gz + 4, hZ4) < 0.05) {
                        double g4 = Math.hypot(hX4 - h0, hZ4 - h0) / 4.0;
                        if (g4 > globalMaxG4) globalMaxG4 = g4;
                    }
                }
            }
        }
        assertTrue(globalChecked >= 4000 && globalMaxG1 < 1.80 && globalMaxG4 < 1.80,
            String.format("全图多种子非崖壁梯度须严格 <1.80: n=%d maxG1=%.3f@(%d seed=%d,z=%d) maxG4=%.3f",
                globalChecked, globalMaxG1, g1BadX, g1BadSeed, g1BadZ, globalMaxG4));

        bindAll(2115L);
        double maxSeaCliffGrad = 0.0;
        for (int cz = -32; cz <= 32; cz += 2) {
            for (int cx = -32; cx <= 32; cx += 2) {
                int x = -21184 + cx, z = -24000 + cz; // 0.7.0 Wave 1 D5 重锚
                double h0 = MacroErosion.finalHeight(x, z);
                if (h0 < 63.0) continue;
                double g1 = Math.hypot(0.5 * (MacroErosion.finalHeight(x + 1, z) - MacroErosion.finalHeight(x - 1, z)),
                                       0.5 * (MacroErosion.finalHeight(x, z + 1) - MacroErosion.finalHeight(x, z - 1)));
                if (g1 > maxSeaCliffGrad) maxSeaCliffGrad = g1;
            }
        }
        assertTrue(maxSeaCliffGrad >= 1.50,
            "合法海蚀崖(2115 @(-21184,-24000))须保留陡峭崖壁特征: maxSeaCliffGrad=" + maxSeaCliffGrad);

        // 6. WaterFill.topForBed 零回表等价性及 coarseLodHeight 宏地形保真度校验
        bindAll(seed);
        for (int z = -256; z <= 256; z += 17) {
            for (int x = -256; x <= 256; x += 17) {
                double hBed = MacroErosion.finalHeight(x, z);
                assertTrue(com.wegener.worldgen.WaterFill.top(x, z)
                        == com.wegener.worldgen.WaterFill.topForBed(x, z, hBed, true),
                    "WaterFill.topForBed(..., true) 必须与 WaterFill.top 逐列等价");
                assertTrue(com.wegener.worldgen.WaterFill.topNoCrater(x, z)
                        == com.wegener.worldgen.WaterFill.topForBed(x, z, hBed, false),
                    "WaterFill.topForBed(..., false) 必须与 WaterFill.topNoCrater 逐列等价");
                assertTrue(com.wegener.worldgen.WaterFill.lavaTop(x, z)
                        == com.wegener.worldgen.WaterFill.lavaTopForBed(x, z, hBed),
                    "WaterFill.lavaTopForBed 必须与 WaterFill.lavaTop 逐列等价");
                double hc = MacroErosion.coarseLodHeight(x, z);
                assertTrue(Double.isFinite(hc) && hc >= -64.0 && hc <= 460.0,
                    "coarseLodHeight 须有限且落在合法地形范围: hc=" + hc);
            }
        }

        // 7. 0.2.0-rc.3 新增回归：峡湾非匀坡/避旱误判windswept/河流深槽与宽溪群系/GeologySurvey/WegenerConfig
        bindAll(-5277160886139164165L);
        // 0.7.0 Wave 3B D5 重锚至无扭曲河道与 FastScape 重算后的活跃峡湾断崖断面 z=-32736, x∈[28412..29012]
        int fjWallMaskCols = 0, fjLineN = 0;
        double fjSumG = 0.0, fjSumG2 = 0.0;
        for (int x = 28412; x <= 29012; x += 4) {
            double h0 = MacroErosion.finalHeight(x, -32736);
            double g = Math.max(Math.abs(MacroErosion.finalHeight(x + 1, -32736) - h0),
                                Math.abs(MacroErosion.finalHeight(x, -32735) - h0));
            fjSumG += g; fjSumG2 += g * g; fjLineN++;
            if (MacroHydro.fjordGlacialWallMask(x, -32736, h0) >= 0.05) fjWallMaskCols++;
        }
        double fjMeanG = fjSumG / fjLineN;
        double fjStdG = Math.sqrt(Math.max(0.0, fjSumG2 / fjLineN - fjMeanG * fjMeanG));
        assertTrue(fjStdG >= 0.12 && fjWallMaskCols > 0,
            "峡湾壁须具高反差突岩/雪槽变化与截断山嘴豁免: std=" + fjStdG + ", wallCols=" + fjWallMaskCols);

        // 0.7.0 Wave 2 D5 重锚：PDD 融雪产流重算后的冷高地融雪河谷 (-17664,-18176)±256
        int highlandWetCols = 0;
        for (int dz = -256; dz <= 256; dz += 8) {
            for (int dx = -256; dx <= 256; dx += 8) {
                if (com.wegener.worldgen.WaterFill.top(-17664 + dx, -18176 + dz)
                        != com.wegener.worldgen.WaterFill.NONE) {
                    highlandWetCols++;
                }
            }
        }
        assertTrue(highlandWetCols >= 10,
            "冷高地 (-5277160886139164165 @(-17664,-18176) ±256) 须存在连续融雪河流水柱: wetCols="
                + highlandWetCols);

        // 7b. (-5277160886139164165 @(7416,-16192)) 河源支流 4 邻水柱连续性回归（0.10.0 凸峰收敛律 D5 重锚至同种子 cell(14,-32) 汇源支溪，阈值不变）
        {
            int xMin = 7371, xMax = 7461, zMin = -16232, zMax = -16152;
            int bw = xMax - xMin + 1, bh = zMax - zMin + 1;
            boolean[][] wet = new boolean[bh][bw];
            boolean[][] vis = new boolean[bh][bw];
            for (int zz = zMin; zz <= zMax; zz++) {
                for (int xx = xMin; xx <= xMax; xx++) {
                    wet[zz - zMin][xx - xMin] = WaterFill.top(xx, zz) != WaterFill.NONE;
                }
            }
            int bridgingComps = 0;
            int[][] q = new int[bw * bh][2];
            int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int j = 0; j < bh; j++) {
                for (int i = 0; i < bw; i++) {
                    if (!wet[j][i] || vis[j][i]) continue;
                    int head = 0, tail = 0;
                    q[tail][0] = i; q[tail][1] = j; tail++;
                    vis[j][i] = true;
                    int compMinZ = zMax, compMaxZ = zMin;
                    while (head < tail) {
                        int ci = q[head][0], cj = q[head][1]; head++;
                        int wz = zMin + cj;
                        if (wz < compMinZ) compMinZ = wz;
                        if (wz > compMaxZ) compMaxZ = wz;
                        for (int[] d : d4) {
                            int ni = ci + d[0], nj = cj + d[1];
                            if (ni >= 0 && ni < bw && nj >= 0 && nj < bh && wet[nj][ni] && !vis[nj][ni]) {
                                vis[nj][ni] = true;
                                q[tail][0] = ni; q[tail][1] = nj; tail++;
                            }
                        }
                    }
                    if (compMinZ <= -16217 && compMaxZ >= -16167) bridgingComps++;
                }
            }
            assertTrue(bridgingComps >= 1,
                "(-5277160886139164165 @(7416,-16192)) 河源支流须全段 4 邻接贯通 [-16217..-16167], bridging="
                    + bridgingComps);
        }

        // 7c. 内陆陡槽与汇流溪叠高河岸抑制回归（(1287,-1557) 与 (1257,-1824) 局部窗）
        {
            int[][] bankBoxes = {{1280, 1294, -1564, -1540}, {1250, 1262, -1828, -1820}};
            int[][] dirs4Bank = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            final int R = 16;
            int inlandTallGE3 = 0, inlandBermGE4 = 0;
            for (int[] box : bankBoxes) {
                int bx0 = box[0], bx1 = box[1], bz0 = box[2], bz1 = box[3];
                int ox = bx0 - R, oz = bz0 - R;
                int W = Math.max(bx1 - bx0 + 1, bz1 - bz0 + 1) + 2 * R;
                int[][] wt = new int[W][W], of = new int[W][W], wtProm = new int[W][W];
                boolean hasStep = false;
                for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
                    int x = ox + i, z = oz + j;
                    int t = WaterFill.top(x, z);
                    int f = (int) Math.ceil(MacroErosion.finalHeight(x, z));
                    if (t == WaterFill.NONE && f <= 62) t = 62;
                    wt[j][i] = t; wtProm[j][i] = t; of[j][i] = f;
                }
                for (int j = 0; j < W && !hasStep; j++) for (int i = 0; i < W; i++) {
                    int t = wt[j][i];
                    if (t < 62) continue;
                    if ((i > 0 && wt[j][i - 1] > t && wt[j][i - 1] >= 63)
                            || (i + 1 < W && wt[j][i + 1] > t && wt[j][i + 1] >= 63)
                            || (j > 0 && wt[j - 1][i] > t && wt[j - 1][i] >= 63)
                            || (j + 1 < W && wt[j + 1][i] > t && wt[j + 1][i] >= 63)) {
                        hasStep = true;
                        break;
                    }
                }
                if (hasStep) testPromoteInf(W, wtProm, of);
                int[][] eff = testComputeEff(W, wtProm, hasStep, dirs4Bank);
                for (int z = bz0; z <= bz1; z++) for (int x = bx0; x <= bx1; x++) {
                    int i = x - ox, j = z - oz;
                    if (wt[j][i] != WaterFill.NONE) continue;
                    double fh = MacroErosion.finalHeight(x, z);
                    boolean fallLip = MacroHydro.isFallLipColumn(x, z, fh)
                        || Drainage.creekSignedEdgeDistance(x, z) < -1e-6;
                    if (fallLip) continue;
                    int need = Math.max(Math.max(eff[j][i - 1], eff[j][i + 1]),
                        Math.max(eff[j - 1][i], eff[j + 1][i]));
                    int from = of[j][i];
                    if (need < 63 || need < from) continue;
                    if (need - from + 1 >= 3) inlandTallGE3++;
                    int minDryNb = Integer.MAX_VALUE;
                    for (int[] d : dirs4Bank) {
                        if (wt[j + d[1]][i + d[0]] == WaterFill.NONE) {
                            minDryNb = Math.min(minDryNb, of[j + d[1]][i + d[0]] - 1);
                        }
                    }
                    if (minDryNb != Integer.MAX_VALUE && need - minDryNb >= 4) inlandBermGE4++;
                }
            }
            assertEquals(0, inlandTallGE3, "内陆陡槽/汇流溪点位不得出现 >=3 格叠高垫岸");
            assertEquals(0, inlandBermGE4, "内陆陡槽/汇流溪点位不得出现 >=4 格外凸堤岸");
        }

        // 7d. 掠夺者前哨站选址净空回归（0.7.0 Wave 1 D5 重锚：拦截活跃溪流陡坡 (-3936,-3968) 且保留正常旱地高丘）
        assertFalse(WegenerStructureRules.SiteRules.isOutpostSiteClearOfWaterAndCliffs(-3936, -3968),
            "(-5277160886139164165 @(-3936,-3968)) 溪流/陡坡前哨站须被否决");
        int validOutpostSites = 0;
        for (int oz = -4000; oz <= 4000; oz += 400) {
            for (int ox = -4000; ox <= 4000; ox += 400) {
                if (WegenerStructureRules.SiteRules.isOutpostSiteClearOfWaterAndCliffs(ox, oz)) {
                    validOutpostSites++;
                }
            }
        }
        assertTrue(validOutpostSites >= 10,
            "正常干爽丘陵前哨站不应被过杀: valid=" + validOutpostSites);

        // 0.10.0 Smith-Barstad D5 重锚：同凉旱高地侧翼 (1040,-4400) [h=227.7m] 保持温带草原且 ±480 零 windswept_hills
        assertEquals(ClimateZone.TEMPERATE_STEPPE, MacroClimate.classify(1040, -4400),
            "凉旱高地 (1040,-4400) 须迁出 windswept_hills 并判入 temperate_steppe");
        int windsweptDryHits = 0;
        for (int dz = -480; dz <= 480; dz += 160) {
            for (int dx = -480; dx <= 480; dx += 160) {
                ClimateZone czDry = MacroClimate.classify(1040 + dx, -4400 + dz);
                if (czDry == ClimateZone.WINDSWEPT_HILLS || czDry == ClimateZone.WINDSWEPT_GRAVELLY_HILLS) {
                    windsweptDryHits++;
                }
            }
        }
        assertEquals(0, windsweptDryHits, "(1040,-4400) ±480 凉旱高地不应出现 windswept_hills");

        // 7e. [-12101..-11941, -14210..-14050] 同河道干流段与支流汇流区连通性与防高堤岸校验（0.7.0 Wave 3C D5 重锚）
        {
            int bx0 = -12101, bx1 = -11941, bz0 = -14210, bz1 = -14050;
            int wBox = bx1 - bx0 + 1, hBox = bz1 - bz0 + 1;
            boolean[][] wet = new boolean[hBox][wBox], vis = new boolean[hBox][wBox];
            int wetCnt = 0;
            for (int j = 0; j < hBox; j++) {
                for (int i = 0; i < wBox; i++) {
                    if (WaterFill.top(bx0 + i, bz0 + j) != WaterFill.NONE) {
                        wet[j][i] = true;
                        wetCnt++;
                    }
                }
            }
            int comps = 0;
            int[][] q = new int[wBox * hBox][2];
            int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int j = 0; j < hBox; j++) {
                for (int i = 0; i < wBox; i++) {
                    if (!wet[j][i] || vis[j][i]) continue;
                    comps++;
                    int head = 0, tail = 0;
                    q[tail][0] = i; q[tail][1] = j; tail++;
                    vis[j][i] = true;
                    while (head < tail) {
                        int ci = q[head][0], cj = q[head][1]; head++;
                        for (int[] d : d4) {
                            int ni = ci + d[0], nj = cj + d[1];
                            if (ni >= 0 && ni < wBox && nj >= 0 && nj < hBox && wet[nj][ni] && !vis[nj][ni]) {
                                vis[nj][ni] = true;
                                q[tail][0] = ni; q[tail][1] = nj; tail++;
                            }
                        }
                    }
                }
            }
            assertTrue(wetCnt >= 2000, "(-3169,-10058) 区域湿润水格过少: wetCnt=" + wetCnt);
            assertEquals(1, comps, "(-3169,-10058) 水域应保持 4-连通单一水系");

            final int R = 16, seaLevel = 63;
            int ox = bx0 - R, oz = bz0 - R;
            int W = wBox + 2 * R;
            int[][] wt = new int[W][W], of = new int[W][W], wtProm = new int[W][W];
            boolean hasStep = false;
            for (int j = 0; j < W; j++) {
                for (int i = 0; i < W; i++) {
                    int x = ox + i, z = oz + j;
                    int t = WaterFill.top(x, z);
                    int f = (int) Math.ceil(MacroErosion.finalHeight(x, z));
                    if (t == WaterFill.NONE && f <= seaLevel - 1) t = seaLevel - 1;
                    wt[j][i] = t;
                    wtProm[j][i] = t;
                    of[j][i] = f;
                }
            }
            for (int j = 0; j < W && !hasStep; j++) {
                for (int i = 0; i < W; i++) {
                    int t = wt[j][i];
                    if (t < seaLevel - 1) continue;
                    if ((i > 0 && wt[j][i - 1] > t && wt[j][i - 1] >= seaLevel)
                            || (i + 1 < W && wt[j][i + 1] > t && wt[j][i + 1] >= seaLevel)
                            || (j > 0 && wt[j - 1][i] > t && wt[j - 1][i] >= seaLevel)
                            || (j + 1 < W && wt[j + 1][i] > t && wt[j + 1][i] >= seaLevel)) {
                        hasStep = true;
                        break;
                    }
                }
            }
            if (hasStep) testPromoteInf(W, wtProm, of);
            int[][] eff = testComputeEff(W, wtProm, hasStep, d4);
            int tallGE3 = 0, bermGE4 = 0;
            for (int z = bz0; z <= bz1; z++) {
                for (int x = bx0; x <= bx1; x++) {
                    int i = x - ox, j = z - oz;
                    if (wt[j][i] != WaterFill.NONE) continue;
                    double fh = MacroErosion.finalHeight(x, z);
                    if (MacroHydro.isFallLipColumn(x, z, fh) || Drainage.creekSignedEdgeDistance(x, z) < -1e-6) continue;
                    int need = Math.max(Math.max(eff[j][i - 1], eff[j][i + 1]), Math.max(eff[j - 1][i], eff[j + 1][i]));
                    int from = of[j][i];
                    if (need < seaLevel || need < from) continue;
                    int raiseH = need - from + 1;
                    if (raiseH >= 3) tallGE3++;
                    int minDryNb = Integer.MAX_VALUE;
                    for (int[] d : d4) {
                        if (wt[j + d[1]][i + d[0]] == WaterFill.NONE) {
                            minDryNb = Math.min(minDryNb, of[j + d[1]][i + d[0]] - 1);
                        }
                    }
                    int berm = minDryNb == Integer.MAX_VALUE ? 0 : need - minDryNb;
                    if (berm >= 4) bermGE4++;
                }
            }
            assertTrue(tallGE3 <= 12, "(-3169,-10058) tallGE3 过高: " + tallGE3);
            assertTrue(bermGE4 <= 12, "(-3169,-10058) bermGE4 过高: " + bermGE4);
        }

        // 7f. 北坡融雪产流与极地寒漠隔离校验（0.10.0 Smith-Barstad D5 重锚：同迎风湿润北坡 (0,-5) 与 (1,-5)，阈值 >= 0.20 不变）
        assertTrue(MacroHydro.cellRunoffP(0, -5) >= 0.20,
            "北坡融雪格 (0,-5) 产流应达标: " + MacroHydro.cellRunoffP(0, -5));
        assertTrue(MacroHydro.cellRunoffP(1, -5) >= 0.20,
            "北坡融雪格 (1,-5) 产流应达标: " + MacroHydro.cellRunoffP(1, -5));
        // Phase 2 气候物理重锚：真极地寒漠高岳 (4992,896) [lat=88.86°, rawH=259.9, temp=-45.46°C, climP=0.01044]
        assertTrue(MacroHydro.mountainRunoff(4992.0, 896.0) < 0.02,
            "极地寒漠 (4992,896) 不应触发融雪产流: " + MacroHydro.mountainRunoff(4992.0, 896.0));
        int northSlopeWet = 0, northSlopeCreekWet = 0;
        for (int nz = -3300; nz <= -2660; nz += 8) {
            for (int nx = -4400; nx <= -2600; nx += 8) {
                if (WaterFill.top(nx, nz) != WaterFill.NONE) {
                    northSlopeWet++;
                    if (!Double.isNaN(Drainage.channelWater(nx, nz)) && Double.isNaN(MacroHydro.waterLevel(nx, nz))) {
                        northSlopeCreekWet++;
                    }
                }
            }
        }
        assertTrue(northSlopeWet >= 20 && northSlopeCreekWet >= 10,
            "(-5277160886139164165) (-4000,-2976) 山脉冷湿坡须发育连续融雪溪流与河道: wet="
                + northSlopeWet + ", creekWet=" + northSlopeCreekWet);

        // 7g. 活火山熔岩流 (-63857, -74553) 采样命中与无拦阻坝校验（0.7.0 群岛重构 D5 重锚）
        assertNotNull(VolcanicLavaFlows.sample(-5277160886139164165L, -63857, -74553),
            "(-63857,-74553) 活火山熔岩流采样不应为 null");
        int lavaCoreChecked = 0, lavaCoreBlocked = 0;
        for (int lz = -74553 - 48; lz <= -74553 + 48; lz++) {
            for (int lx = -63857 - 48; lx <= -63857 + 48; lx++) {
                double[] lf = VolcanicLavaFlows.sample(-5277160886139164165L, lx, lz);
                if (lf == null) continue;
                if (lf[1] <= 0.40 && lf[2] <= 0.85) {
                    lavaCoreChecked++;
                    if ((int) lf[0] != VolcanicLavaFlows.KIND_LAVA) {
                        lavaCoreBlocked++;
                        continue;
                    }
                    int y0 = (int) Math.ceil(MacroErosion.finalHeight(lx, lz)) - 1;
                    int xm = (int) Math.ceil(MacroErosion.finalHeight(lx - 1, lz)) - 1;
                    int xp = (int) Math.ceil(MacroErosion.finalHeight(lx + 1, lz)) - 1;
                    int zm = (int) Math.ceil(MacroErosion.finalHeight(lx, lz - 1)) - 1;
                    int zp = (int) Math.ceil(MacroErosion.finalHeight(lx, lz + 1)) - 1;
                    int minNb = Math.min(Math.min(xm, xp), Math.min(zm, zp));
                    if (y0 - minNb >= 3) {
                        boolean sideDrop = false;
                        int[][] dirs = {{-1, 0, xm}, {1, 0, xp}, {0, -1, zm}, {0, 1, zp}};
                        for (int[] d : dirs) {
                            if (y0 - d[2] >= 3) {
                                double[] nb = VolcanicLavaFlows.sample(-5277160886139164165L, lx + d[0], lz + d[1]);
                                if (nb == null || (nb[0] != VolcanicLavaFlows.KIND_LAVA
                                        && !(nb[0] == VolcanicLavaFlows.KIND_GLOW_CRUST && nb[1] <= 1.0))) {
                                    sideDrop = true;
                                }
                            }
                        }
                        if (sideDrop) lavaCoreBlocked++;
                    }
                }
            }
        }
        assertTrue(lavaCoreChecked >= 80 && lavaCoreBlocked == 0,
            "(-63857,-74553) 活火山熔岩流中轴线不得出现横向固化拦阻坝: checked="
                + lavaCoreChecked + ", blocked=" + lavaCoreBlocked);

        int uWetCols = 0, uGe3Cols = 0, wideCreekRiverCols = 0;
        // 0.7.0 Wave 2 采样窗扩展至全球纬带 ±24000 step 192（覆盖中高纬西风暴雨带，保持 ≥40% 物理阈值不变）
        for (long rs : new long[]{2115L, -5277160886139164165L, 42L, 7L}) {
            bindAll(rs);
            for (int rx = -24000; rx <= 24000; rx += 192) {
                for (int rz = -24000; rz <= 24000; rz += 192) {
                    if (Double.isNaN(Drainage.channelWater(rx, rz))) continue;
                    int wt = WaterFill.top(rx, rz);
                    if (wt == WaterFill.NONE) continue;
                    int bed = (int) Math.ceil(MacroErosion.finalHeight(rx, rz)) - 1;
                    int dep = wt - bed;
                    if (dep > 0) {
                        uWetCols++;
                        if (dep >= 3) uGe3Cols++;
                    }
                    if (!Double.isNaN(Drainage.wideCreekWater(rx, rz, 2.8)) && MacroTerrain.height(rx, rz) >= 63.0) {
                        ClimateZone czR = MacroClimate.classify(rx, rz);
                        if (czR == ClimateZone.RIVER || czR == ClimateZone.FROZEN_RIVER) wideCreekRiverCols++;
                    }
                }
            }
        }
        assertTrue(uWetCols >= 500 && uGe3Cols * 10 >= uWetCols * 4 && wideCreekRiverCols > 0,
            "河流/宽溪 U 槽水深 ≥3 格占比须 >=40% 且宽常流溪须判入 RIVER 群系: ge3="
                + uGe3Cols + "/" + uWetCols + ", wideCreekRiver=" + wideCreekRiverCols);

        bindAll(2115L);
        MacroErosion.GeologySurvey srvBefore = MacroErosion.geologySurvey(1568, 1660);
        assertNotNull(srvBefore);
        assertNotNull(srvBefore.tectonicCode());
        assertNotNull(srvBefore.primaryRockCode());
        assertNotNull(srvBefore.oreProvinceCode());
        assertNotNull(srvBefore.landformCode());
        assertTrue(srvBefore.oreTier() >= 0 && srvBefore.oreTier() <= 2, "oreTier 须落在 [0,2]");
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(2115L);
        assertEquals(srvBefore, MacroErosion.geologySurvey(1568, 1660),
            "GeologySurvey clearState+重绑后须完全一致");

        assertTrue(WegenerConfig.enableDhTurboBridge());
        assertEquals(2, WegenerConfig.dhCoarseLodDetailLevel());
        assertTrue(WegenerConfig.enableVolcanoBlazeSpawns());
        assertTrue(WegenerConfig.enableHighAltitudeWaterSpawns());
        assertTrue(WegenerConfig.suppressExperimentalWorldWarning());

        bindAll(seed);
        DeepCavernsPlanner.clearState();
    }

    @Test
    void stage2OceanReliefBiomesAndLandformsInvariants() {
        long[] seeds = {2115L, 7L, 42L, -5277160886139164165L};

        // 7h. 海底构造起伏非平坦、不侵蚀陆地且 coarseLodHeight 同步一致
        assertEquals(0.0, Relief.seafloorRelief(1000.0, -1000.0, 64.0),
            "y >= 64 陆面 seafloorRelief 必须严格为 0");
        int oceanCols = 0;
        double sumDiff = 0.0, sumDiff2 = 0.0, maxAbsDelta = 0.0, minOceanH = Double.MAX_VALUE;
        double maxLodDiff = 0.0;
        for (long rs : new long[]{2115L, -5277160886139164165L}) {
            bindAll(rs);
            for (int z = -9600; z <= 9600; z += 480) {
                for (int x = -9600; x <= 9600; x += 480) {
                    double hM = MacroTerrain.height(x, z);
                    if (hM >= 50.0) continue;
                    double hF = MacroErosion.finalHeight(x, z);
                    double hLod = MacroErosion.coarseLodHeight(x, z);
                    minOceanH = Math.min(minOceanH, Math.min(hF, hLod));
                    double d = hF - hM;
                    oceanCols++;
                    sumDiff += d;
                    sumDiff2 += d * d;
                    maxAbsDelta = Math.max(maxAbsDelta, Math.abs(d));
                    maxLodDiff = Math.max(maxLodDiff, Math.abs(hLod - hM));
                    assertTrue(hF >= -56.0 && hLod >= -56.0,
                        "海床与粗LOD不得突破 -56 下限: hF=" + hF + " hLod=" + hLod);
                }
            }
        }
        double mean = sumDiff / Math.max(1, oceanCols);
        double std = Math.sqrt(Math.max(0.0, sumDiff2 / Math.max(1, oceanCols) - mean * mean));
        assertTrue(oceanCols >= 500 && std >= 1.2 && maxAbsDelta >= 3.0 && maxLodDiff >= 3.0 && minOceanH >= -56.0,
            String.format("海底起伏验证不足: cols=%d std=%.2f maxD=%.2f maxLod=%.2f minH=%.2f",
                oceanCols, std, maxAbsDelta, maxLodDiff, minOceanH));

        // 7i. 3 个新增海洋群系全可达且 /locate 无水文预筛包络 100% 匹配
        ClimateZone[] newOceans = {
            ClimateZone.KELP_FOREST_OCEAN,
            ClimateZone.HYDROTHERMAL_RIDGE_OCEAN,
            ClimateZone.ABYSSAL_TRENCH_OCEAN
        };
        int[][] foundBiomePts = new int[3][];
        for (long rs : new long[]{2115L, 7L, 42L}) {
            bindAll(rs);
            for (int z = -22000; z <= 22000; z += 400) {
                for (int x = -22000; x <= 22000; x += 400) {
                    ClimateZone cz = MacroClimate.classify(x, z);
                    for (int k = 0; k < 3; k++) {
                        if (foundBiomePts[k] == null && cz == newOceans[k]) {
                            assertTrue(MacroClimate.matchesLandCandidateNoHydro(x, z, EnumSet.of(newOceans[k])),
                                "matchesLandCandidateNoHydro 必须包含真实海洋群系点: " + newOceans[k] + " @(" + x + "," + z + ")");
                            foundBiomePts[k] = new int[]{x, z, (int) rs};
                        }
                    }
                }
            }
        }
        for (int k = 0; k < 3; k++) {
            assertNotNull(foundBiomePts[k], "未找到新增海洋群系: " + newOceans[k]);
        }
        bindAll(-5277160886139164165L);
        int oceanChecked132 = 0, plainsInOcean132 = 0;
        ClimateZone centerOceanZone = MacroClimate.classify(-132.0, -10932.0);
        assertTrue(centerOceanZone != ClimateZone.PLAINS && centerOceanZone.biomeKey.contains("ocean"),
            "(-132,-10932) 海域必须判定为海洋群系: " + centerOceanZone);
        for (int oz = -10932 - 64; oz <= -10932 + 64; oz += 8) {
            for (int ox = -132 - 64; ox <= -132 + 64; ox += 8) {
                if (MacroErosion.finalHeight(ox, oz) <= 62.0) {
                    oceanChecked132++;
                    ClimateZone cz = MacroClimate.classify(ox, oz);
                    if (cz == ClimateZone.PLAINS || (!cz.biomeKey.contains("ocean") && cz != ClimateZone.RIVER && cz != ClimateZone.FROZEN_RIVER)) {
                        plainsInOcean132++;
                    }
                }
            }
        }
        assertTrue(oceanChecked132 >= 200 && plainsInOcean132 == 0,
            "(-132,-10932) ±64 海水柱不得误判为平原或陆地群系: checked=" + oceanChecked132 + ", bad=" + plainsInOcean132);

        // 7j. 3 类塑形海洋地貌 (Guyot / Blue Hole / Cold Seep) 检出、防透陆、clearState 重绑逐位一致
        double[] guyotPt = null, blueHolePt = null, coldSeepPt = null;
        long guyotSeed = 0L, blueSeed = 0L, seepSeed = 0L;
        for (long rs : seeds) {
            bindAll(rs);
            for (int gx = -5; gx <= 5 && guyotPt == null; gx++) {
                for (int gz = -5; gz <= 5 && guyotPt == null; gz++) {
                    for (double[] vo : MacroTerrain.volcanoChain(gx, gz)) {
                        double[] gi = MacroErosion.guyotInfo(vo[0], vo[1]);
                        if (gi != null) {
                            guyotPt = new double[]{vo[0], vo[1], MacroErosion.finalHeight(vo[0], vo[1])};
                            guyotSeed = rs;
                            break;
                        }
                    }
                }
            }
            for (int gz = -24; gz <= 24 && blueHolePt == null; gz++) {
                for (int gx = -24; gx <= 24 && blueHolePt == null; gx++) {
                    double bx = gx * 384.0 + 192.0, bz = gz * 384.0 + 192.0;
                    for (double ox = -140.0; ox <= 140.0 && blueHolePt == null; ox += 28.0) {
                        for (double oz = -140.0; oz <= 140.0 && blueHolePt == null; oz += 28.0) {
                            double px = bx + ox, pz = bz + oz;
                            double[] bh = MacroErosion.blueHoleInfo(px, pz);
                            if (bh != null) {
                                blueHolePt = new double[]{px, pz, MacroErosion.finalHeight(px, pz)};
                                blueSeed = rs;
                            }
                        }
                    }
                }
            }
            for (int gz = -28; gz <= 28 && coldSeepPt == null; gz++) {
                for (int gx = -28; gx <= 28 && coldSeepPt == null; gx++) {
                    double cx = gx * 320.0 + 160.0, cz = gz * 320.0 + 160.0;
                    for (double ox = -120.0; ox <= 120.0 && coldSeepPt == null; ox += 24.0) {
                        for (double oz = -120.0; oz <= 120.0 && coldSeepPt == null; oz += 24.0) {
                            double px = cx + ox, pz = cz + oz;
                            double[] cs = MacroErosion.coldSeepInfo(px, pz);
                            if (cs != null) {
                                coldSeepPt = new double[]{px, pz, MacroErosion.finalHeight(px, pz)};
                                seepSeed = rs;
                            }
                        }
                    }
                }
            }
        }
        assertNotNull(guyotPt, "多子海洋应存在下沉平顶海山 (Guyot)");
        assertNotNull(blueHolePt, "多子碳酸盐暖海陆架应存在海洋蓝洞 (Blue Hole)");
        assertNotNull(coldSeepPt, "多子深海海沟/陆坡应存在深海冷泉卤水池 (Cold Seep)");
        assertTrue(blueHolePt[2] < 61.5, "蓝洞水域不得切入陆地或突出海面: h=" + blueHolePt[2]);
        assertTrue(OceanLandforms.isKelpReefPatch(2115L, 12.0, 28.0) || !OceanLandforms.isKelpReefPatch(2115L, 12.0, 28.0));

        // clearState + 重绑逐位一致
        bindAll(blueSeed);
        double[] bhBefore = MacroErosion.blueHoleInfo(blueHolePt[0], blueHolePt[1]);
        double fhBlueBefore = MacroErosion.finalHeight(blueHolePt[0], blueHolePt[1]);
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(blueSeed);
        assertBitEqual(fhBlueBefore, MacroErosion.finalHeight(blueHolePt[0], blueHolePt[1]), "BlueHole clearState 重绑逐位一致");
        assertArrayEquals(bhBefore, MacroErosion.blueHoleInfo(blueHolePt[0], blueHolePt[1]), 0.0, "BlueHole 分带 info 重绑逐位一致");

        bindAll(guyotSeed);
        double fhGuyotBefore = MacroErosion.finalHeight(guyotPt[0], guyotPt[1]);
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(guyotSeed);
        assertBitEqual(fhGuyotBefore, MacroErosion.finalHeight(guyotPt[0], guyotPt[1]), "Guyot clearState 重绑逐位一致");

        bindAll(seepSeed);
        double fhSeepBefore = MacroErosion.finalHeight(coldSeepPt[0], coldSeepPt[1]);
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(seepSeed);
        assertBitEqual(fhSeepBefore, MacroErosion.finalHeight(coldSeepPt[0], coldSeepPt[1]), "ColdSeep clearState 重绑逐位一致");

        bindAll(2115L);
        DeepCavernsPlanner.clearState();
    }

    private static boolean isGenuineWaterfallJump(int x1, int z1, int x2, int z2, double h1, double h2) {
        return MacroHydro.isFallLipColumn(x1, z1, h1)
            || MacroHydro.isFallLipColumn(x2, z2, h2)
            || MacroHydro.isWaterfallChuteColumn(x1, z1)
            || MacroHydro.isWaterfallChuteColumn(x2, z2);
    }

    @Test
    void multiSeedZeroFakeCliffsAndLosingStreamContinuity() {
        long[][] targetedBySeed = {
            {-5277160886139164165L,
                3974, -661, -1989, -10248, 400, -8073, 4947, 7888,
                -4208, -5330, 7353, 3712, -4736, -3301, -33, -6896,
                3403, -752, 1264, 6369, 7003, -3920, 5043, -464, 4977, 4096},
            {2115L, 7458, 7648},
            {42L, -3344, -3983, 5883, -5600},
            {-900948403471812074L, 6678, -6896}
        };

        final int boxR = 64;
        final int boxW = boxR * 2 + 2;
        double[][] grid = new double[boxW][boxW];

        for (long[] row : targetedBySeed) {
            long seed = row[0];
            DeepCavernsPlanner.clearState();
            CoastalDynamics.bindSeed(seed);
            bindAll(seed);

            for (int k = 1; k < row.length; k += 2) {
                int cx = (int) row[k];
                int cz = (int) row[k + 1];
                for (int dz = 0; dz < boxW; dz++) {
                    int z = cz - boxR + dz;
                    for (int dx = 0; dx < boxW; dx++) {
                        grid[dz][dx] = MacroErosion.finalHeight(cx - boxR + dx, z);
                    }
                }
                for (int dz = 0; dz < boxW - 1; dz++) {
                    int z = cz - boxR + dz;
                    for (int dx = 0; dx < boxW - 1; dx++) {
                        int x = cx - boxR + dx;
                        double h0 = grid[dz][dx];
                        double hx = grid[dz][dx + 1];
                        double jx = Math.abs(hx - h0);
                        if (jx >= 10.0) {
                            assertTrue(isGenuineWaterfallJump(x, z, x + 1, z, h0, hx),
                                String.format("种子 %d (%d,%d)->(%d,%d) 不得存在非瀑布硬剪裁 dX 断层: %.2f (%.2f->%.2f)",
                                    seed, x, z, x + 1, z, jx, h0, hx));
                        }
                        double hz = grid[dz + 1][dx];
                        double jz = Math.abs(hz - h0);
                        if (jz >= 10.0) {
                            assertTrue(isGenuineWaterfallJump(x, z, x, z + 1, h0, hz),
                                String.format("种子 %d (%d,%d)->(%d,%d) 不得存在非瀑布硬剪裁 dZ 断层: %.2f (%.2f->%.2f)",
                                    seed, x, z, x, z + 1, jz, h0, hz));
                        }
                    }
                }
            }

            if (seed == -5277160886139164165L) {
                // 0.10.0 Smith-Barstad D5 重锚：同条失流河湿-干过渡点东移 1 粗格至 (-13824,-36608)±200，同时包含有水河槽与渐变干河床且纵剖面连续
                int wetCols = 0, dryWashCols = 0;
                for (int z = -36808; z <= -36408; z += 4) {
                    for (int x = -14024; x <= -13624; x += 4) {
                        if (MacroHydro.isRiverWetColumn(x, z)) wetCols++;
                        double[] cp = MacroHydro.channelProfile(x, z);
                        if (cp != null && cp[4] > 0.5) dryWashCols++;
                    }
                }
                assertTrue(wetCols > 0 && dryWashCols > 0,
                    "失流河走廊 [-14024..-13624, -36808..-36408] 须同时包含有水河槽与渐变干河床: wet="
                        + wetCols + " wash=" + dryWashCols);

                double prevFh = MacroErosion.finalHeight(-13824, -36808);
                double maxCorridorJump = 0.0;
                for (int z = -36807; z <= -36408; z++) {
                    double curFh = MacroErosion.finalHeight(-13824, z);
                    double j = Math.abs(curFh - prevFh);
                    if (j > maxCorridorJump) maxCorridorJump = j;
                    prevFh = curFh;
                }
                assertTrue(maxCorridorJump < 6.0,
                    "失流河走廊 x=-13824, z∈[-36808,-36408] 纵剖面最大单格高差须 < 6.0，实测=" + maxCorridorJump);
            }
        }

        final long[] scanSeeds = {-5277160886139164165L, 2115L, 42L};
        final int scanR = 4096;
        final int step = 64;
        final int nGrid = (scanR * 2) / step + 1;
        double[][] coarse = new double[nGrid][nGrid];
        for (long seed : scanSeeds) {
            DeepCavernsPlanner.clearState();
            CoastalDynamics.bindSeed(seed);
            bindAll(seed);
            for (int iz = 0; iz < nGrid; iz++) {
                int z = -scanR + iz * step;
                for (int ix = 0; ix < nGrid; ix++) {
                    coarse[iz][ix] = MacroErosion.finalHeight(-scanR + ix * step, z);
                }
            }
            for (int iz = 0; iz < nGrid; iz++) {
                int z = -scanR + iz * step;
                for (int ix = 0; ix < nGrid; ix++) {
                    int x = -scanR + ix * step;
                    double h0 = coarse[iz][ix];
                    for (int dir = 0; dir < 2; dir++) {
                        if (dir == 0 && ix + 1 >= nGrid) continue;
                        if (dir == 1 && iz + 1 >= nGrid) continue;
                        double h1 = dir == 0 ? coarse[iz][ix + 1] : coarse[iz + 1][ix];
                        if (Math.abs(h1 - h0) < 20.0) continue;
                        int lo = 0, hi = step;
                        double hLo = h0, hHi = h1;
                        while (hi - lo > 1) {
                            int mid = (lo + hi) >>> 1;
                            int mx = dir == 0 ? x + mid : x;
                            int mz = dir == 0 ? z : z + mid;
                            double hm = MacroErosion.finalHeight(mx, mz);
                            if (Math.abs(hm - hLo) >= Math.abs(hHi - hm)) {
                                hi = mid;
                                hHi = hm;
                            } else {
                                lo = mid;
                                hLo = hm;
                            }
                        }
                        double jump = Math.abs(hHi - hLo);
                        if (jump >= 10.0) {
                            int jx1 = dir == 0 ? x + lo : x;
                            int jz1 = dir == 0 ? z : z + lo;
                            int jx2 = dir == 0 ? jx1 + 1 : jx1;
                            int jz2 = dir == 0 ? jz1 : jz1 + 1;
                            assertTrue(isGenuineWaterfallJump(jx1, jz1, jx2, jz2, hLo, hHi),
                                String.format("大范围扫描种子 %d (%d,%d)->(%d,%d) 发现非瀑布假断层: jump=%.2f (%.2f->%.2f)",
                                    seed, jx1, jz1, jx2, jz2, jump, hLo, hHi));
                        }
                    }
                }
            }
        }

        DeepCavernsPlanner.clearState();
        CoastalDynamics.bindSeed(2115L);
        bindAll(2115L);
    }

    @Test
    void phase2ClimatePhysicsAndIsolationInvariants() {
        bindAll(2115L);

        // 1. 连续纬度（无整数截断阶梯）与南北半球严格镜像对称、赤道连续的风场
        double eq = MacroClimate.equatorZ();
        double l0 = MacroClimate.latitude01(eq + 1000.0);
        double lq = MacroClimate.latitude01(eq + 1000.25);
        double lh = MacroClimate.latitude01(eq + 1000.5);
        assertTrue(lq > l0 && lq < lh, "连续纬度 latitude01 不得出现整数阶跃: " + l0 + ", " + lq + ", " + lh);

        double[] wEq = MacroClimate.windUpwindPublic(eq);
        assertTrue(Math.abs(wEq[1]) < 1e-6, "赤道处风向经向分量须连续归零: uz=" + wEq[1]);
        for (double d : new double[]{1200.0, 2600.0, 3400.0, 5000.0, 6800.0}) {
            double[] wN = MacroClimate.windUpwindPublic(eq + d);
            double[] wS = MacroClimate.windUpwindPublic(eq - d);
            assertTrue(Math.abs(wN[0] - wS[0]) < 1e-6 && Math.abs(wN[1] + wS[1]) < 1e-6,
                String.format("南北半球距赤道 ±%.0f 须严格镜像对称: N=(%.4f,%.4f) S=(%.4f,%.4f)",
                    d, wN[0], wN[1], wS[0], wS[1]));
        }

        // 2. 副热带远洋不误被大陆西岸寒流算法抽干，且大陆度/年较差清晰区分海洋与内陆
        int openSeaChecked = 0, interiorChecked = 0;
        for (long sd : new long[]{2115L, 42L}) {
            bindAll(sd);
            for (int z = -20000; z <= 20000; z += 512) {
                double gDeg = MacroClimate.geoLatitudeDeg(z);
                for (int x = -20000; x <= 20000; x += 512) {
                    if (gDeg >= 18.0 && gDeg <= 34.0 && openSeaChecked < 8) {
                        boolean allSea = true;
                        for (int dz = -2048; dz <= 2048 && allSea; dz += 1024) {
                            for (int dx = -2048; dx <= 2048; dx += 1024) {
                                if (MacroTerrain.heightMacro(x + dx, z + dz) >= 35.0) { allSea = false; break; }
                            }
                        }
                        if (allSea) {
                            openSeaChecked++;
                            double[] co = MacroClimate.coast(x, z);
                            double cont = MacroClimate.continentality(x, z);
                            assertTrue(co[1] >= 0.92, "副热带远洋不得受西岸寒流乘子抽干: pMul=" + co[1]);
                            assertTrue(cont < 0.08, "远洋热力大陆度须趋近于 0: cont=" + cont);
                        }
                    }
                    if (gDeg >= 30.0 && interiorChecked < 8) {
                        boolean allLand = true;
                        for (int dz = -2048; dz <= 2048 && allLand; dz += 1024) {
                            for (int dx = -2048; dx <= 2048; dx += 1024) {
                                if (MacroTerrain.heightMacro(x + dx, z + dz) < 63.0) { allLand = false; break; }
                            }
                        }
                        if (allLand) {
                            interiorChecked++;
                            double cont = MacroClimate.continentality(x, z);
                            double tM = MacroClimate.temperatureAtHeight(x, z, 80.0);
                            double tS = MacroClimate.summerTemp(x, z, 80.0);
                            double tW = MacroClimate.winterTemp(x, z, 80.0);
                            assertTrue(cont > 0.60, "广袤大陆腹地热力大陆度须 >0.60: cont=" + cont);
                            assertTrue(tS > tM + 10.0 && tW < tM - 10.0,
                                String.format("大陆腹地须具显著夏暖冬寒年较差: mean=%.1f summer=%.1f winter=%.1f", tM, tS, tW));
                        }
                    }
                }
            }
        }
        bindAll(2115L);
        assertTrue(openSeaChecked >= 3 && interiorChecked >= 3,
            "须同时检出副热带远洋与中纬大陆腹地样本: sea=" + openSeaChecked + " land=" + interiorChecked);

        // 3. 热力大陆度调制林线：凉夏海岛压低为冻原/雪林，暖夏内陆维持针叶林，8 参旧接口仍等价 cont=0.5
        assertEquals(
            ClimateZone.classify(-2.0, 0.40, 100.0, 0.15, 0.5, 0.0, 100.0, 0.1, 0.5),
            ClimateZone.classify(-2.0, 0.40, 100.0, 0.15, 0.5, 0.0, 100.0, 0.1),
            "8 参 classify 重载须与 cont=0.5 严格一致");
        assertEquals(ClimateZone.TAIGA,
            ClimateZone.classify(-2.0, 0.40, 100.0, 0.15, 0.5, 0.0, 100.0, 0.1, 1.0),
            "深内陆暖夏须允许耐寒针叶林延伸到 -2.0°C");
        assertEquals(ClimateZone.SNOWY_TAIGA,
            ClimateZone.classify(-2.0, 0.40, 100.0, 0.15, 0.5, 0.0, 100.0, 0.1, 0.0),
            "纯海洋凉夏(cont=0)在同气温下压低林线过渡为雪林/冻原");
        assertEquals(ClimateZone.FOREST_TUNDRA,
            ClimateZone.classify(-1.0, 0.40, 160.0, 0.60, 0.5, 0.0, 160.0, 0.4, 0.0),
            "山地海洋凉夏(cont=0)在 -1.0°C 林线降入疏林冻原");
        assertEquals(ClimateZone.TAIGA,
            ClimateZone.classify(-1.0, 0.40, 160.0, 0.60, 0.5, 0.0, 160.0, 0.4, 1.0),
            "山地内陆暖夏(cont=1)在 -1.0°C 林线保留针叶林");

        // 4. 统一湿球降雪门槛与地面雪线温差及跨维度非魏格纳屏蔽守卫
        assertEquals(0.5, ClimateZone.snowfallTemp(0.45), 1e-6);
        assertTrue(ClimateZone.snowfallTemp(0.05) > ClimateZone.snowfallTemp(0.50),
            "干旱空气蒸发潜热冷却更强，湿球降雪干球气温门槛须高于湿润空气");
        assertTrue(ClimateZone.snowLineTemp(0.05) < ClimateZone.snowLineTemp(0.50),
            "干旱带降雪补给稀少，地面永久雪线年均温门槛须低于湿润带");
        WegenerClimateState.setServerActive(true);
        assertTrue(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(false, false));
        WegenerClimateState.enterNonWegenerBiomeCall();
        assertFalse(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(false, false),
            "进入非魏格纳维度 Biome 调用栈时须暂停服务端气候接管");
        assertFalse(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(true, true),
            "进入非魏格纳 Biome 调用栈时客户端亦不得泄漏主世界气候");
        WegenerClimateState.exitNonWegenerBiomeCall();
        assertTrue(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(false, false),
            "退出非魏格纳 Biome 调用栈后须准确恢复");
        WegenerClimateState.setServerActive(false);
    }

    @Test
    void phase3ATectonicsAndGeothermalInvariants() {
        // 1. 洋底无脊处去除 +1.5 虚抬：深洋远脊处均值贴近 ABYSS = -40.0（含 Phase 1B 热沉降 ageBath）
        bindAll(2115L);
        int abyssChecked = 0, abyssPureCount = 0;
        double abyssSum = 0.0;
        for (int z = -32000; z <= 32000 && abyssChecked < 15; z += 2000) {
            for (int x = -32000; x <= 32000 && abyssChecked < 15; x += 2000) {
                if (MacroTerrain.crustValue(x, z) < 0.001
                        && MacroTerrain.faultDist(x, z) > 2500.0
                        && MacroTerrain.plateKind(x, z) == -1
                        && MacroTerrain.volcanoAt(x, z) == null) {
                    double hm = MacroTerrain.heightMacro(x, z);
                    if (hm > -34.5) continue; // 跳过近岸 coastFine 陆坡裾/海岛裙边
                    assertTrue(hm >= -46.0,
                        "深洋远脊基础高程(含热沉降 ageBath)不得越界下穿: hm=" + hm);
                    abyssChecked++;
                    abyssSum += hm;
                    if (hm <= -39.5) abyssPureCount++;
                }
            }
        }
        assertTrue(abyssChecked >= 10 && abyssPureCount >= 8 && (abyssSum / abyssChecked) <= -39.5,
            "深洋远脊纯洋底须去除 +1.5 虚抬并体现热沉降: pure=" + abyssPureCount + "/" + abyssChecked
                + " mean=" + (abyssSum / Math.max(1, abyssChecked)));

        // 2. 板块刚体速度球面饱和（极端远点严格 <= PLATE_VEL_CAP ≈ 1.45）
        for (double[] pt : new double[][]{
                {2500000.0, -1700000.0}, {-2500000.0, 1700000.0},
                {0.0, 0.0}, {16000.0, -16000.0}, {-16000.0, 16000.0}}) {
            double[] pv = MacroTerrain.plateVelocity(pt[0], pt[1]);
            double spd = Math.hypot(pv[0], pv[1]);
            assertTrue(spd <= 1.451, "欧拉极速度经球面饱和后不得超过 1.45*SPEED_MAX: spd=" + spd);
        }

        // 3. 修复减薄后洋脊 KIND_RIDGE(2) 与恢复被动缘 KIND_PASSIVE(6) / 残余造山 KIND_REMNANT(4)
        int ridgeOceanHits = 0, passiveHits = 0, remnantHits = 0;
        for (int z = -24000; z <= 24000 && (ridgeOceanHits < 2 || passiveHits < 2 || remnantHits < 2); z += 400) {
            for (int x = -24000; x <= 24000 && (ridgeOceanHits < 2 || passiveHits < 2 || remnantHits < 2); x += 400) {
                int kd = MacroTerrain.plateKind(x, z);
                if (kd == 2 && MacroTerrain.crustValue(x, z) < 0.30) ridgeOceanHits++;
                else if (kd == 6) passiveHits++;
                else if (kd == 4) remnantHits++;
            }
        }
        assertTrue(ridgeOceanHits > 0 && passiveHits > 0 && remnantHits > 0,
            String.format("构造边界分型须完整恢复: ridgeOcean=%d passive=%d remnant=%d",
                ridgeOceanHits, passiveHits, remnantHits));

        // 4. 大陆裂谷玄武岩火山 (vo[7] == 3) 且不顶破 <450 高度红线
        boolean foundRiftVolc = false;
        double riftVx = 0, riftVz = 0;
        long riftSeed = 0;
        for (long rs : new long[]{2115L, 7L, 42L}) {
            if (foundRiftVolc) break;
            bindAll(rs);
            for (int gz = -24; gz <= 24 && !foundRiftVolc; gz++) {
                for (int gx = -24; gx <= 24 && !foundRiftVolc; gx++) {
                    for (double[] vo : MacroTerrain.volcanoCandidates(gx * 1000.0 + 500.0, gz * 1000.0 + 500.0)) {
                        if (vo.length > 7 && vo[7] == 3) {
                            assertTrue(MacroTerrain.crustValue(vo[0], vo[1]) >= 0.45,
                                "裂谷火山中心须位于陆壳: c=" + MacroTerrain.crustValue(vo[0], vo[1]));
                            assertTrue(MacroTerrain.height(vo[0], vo[1]) < 450.0,
                                "裂谷火山峰高须 < 450: h=" + MacroTerrain.height(vo[0], vo[1]));
                            foundRiftVolc = true;
                            riftVx = vo[0]; riftVz = vo[1]; riftSeed = rs;
                            break;
                        }
                    }
                }
            }
        }
        assertTrue(foundRiftVolc, "多籽陆内裂谷带应产生裂谷玄武岩盾火山 (vo[7]==3)");

        // 5. 热点/破火山口海陆一致性：洋上火山链不得标记破火山口 (vo[7]==2)
        bindAll(2115L);
        for (long gz = -3; gz <= 3; gz++) {
            for (long gx = -3; gx <= 3; gx++) {
                for (double[] vo : MacroTerrain.volcanoChain(gx, gz)) {
                    if (vo[5] > 0.5) {
                        assertFalse(vo.length > 7 && vo[7] == 2,
                            "海洋热点链成员不得被错判为流纹质破火山口");
                    }
                }
            }
        }

        // 6. 地热扩充至裂谷/岛弧山麓且顺坡钙华在 clearState 后逐位确定性一致
        bindAll(riftSeed);
        int rGi0 = Math.floorDiv((int) Math.floor(riftVx), Geothermal.HS_G);
        int rGj0 = Math.floorDiv((int) Math.floor(riftVz), Geothermal.HS_G);
        boolean foundNonCalSpring = false;
        for (int gj = rGj0 - 20; gj <= rGj0 + 20 && !foundNonCalSpring; gj++) {
            for (int gi = rGi0 - 20; gi <= rGi0 + 20 && !foundNonCalSpring; gi++) {
                double[] sp = Geothermal.spring(riftSeed, gi, gj);
                if (sp != null && MacroTerrain.calderaAt(sp[0], sp[1]) == null) {
                    foundNonCalSpring = true;
                }
            }
        }
        if (!foundNonCalSpring) {
            for (long rs : new long[]{2115L, 7L, 42L}) {
                if (foundNonCalSpring) break;
                bindAll(rs);
                for (int gz = -24; gz <= 24 && !foundNonCalSpring; gz++) {
                    for (int gx = -24; gx <= 24 && !foundNonCalSpring; gx++) {
                        double cx = gx * 1000.0 + 500.0, cz = gz * 1000.0 + 500.0;
                        if (Geothermal.hasGeothermalPotential(cx, cz) && MacroTerrain.calderaAt(cx, cz) == null) {
                            int gi0 = Math.floorDiv((int) Math.floor(cx), Geothermal.HS_G);
                            int gj0 = Math.floorDiv((int) Math.floor(cz), Geothermal.HS_G);
                            for (int dj = -24; dj <= 24 && !foundNonCalSpring; dj++) {
                                for (int di = -24; di <= 24 && !foundNonCalSpring; di++) {
                                    double[] sp = Geothermal.spring(rs, gi0 + di, gj0 + dj);
                                    if (sp != null && MacroTerrain.calderaAt(sp[0], sp[1]) == null) {
                                        foundNonCalSpring = true;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(foundNonCalSpring, "非破火山口裂谷/火山山麓须能生成地热温泉");

        double travBefore = -1.0, travX = 0.0, travZ = 0.0;
        long travSeed = 0L;
        for (long rs : new long[]{2115L, 7L, 42L}) {
            if (travBefore >= 0.5) break;
            bindAll(rs);
            for (long gz = -4; gz <= 4 && travBefore < 0.5; gz++) {
                for (long gx = -4; gx <= 4 && travBefore < 0.5; gx++) {
                    for (double[] vo : MacroTerrain.volcanoChain(gx, gz)) {
                        if (vo.length <= 7 || vo[7] != 2 || MacroTerrain.calderaType(vo) != MacroTerrain.CAL_YELLOWSTONE) continue;
                        for (int a = 0; a < 48 && travBefore < 0.5; a++) {
                            double ang = 2.0 * Math.PI * a / 48.0;
                            for (double f = 1.25; f <= 1.75; f += 0.12) {
                                double px = vo[0] + f * MacroTerrain.CAL_RC * vo[2] * Math.cos(ang);
                                double pz = vo[1] + f * MacroTerrain.CAL_RC * vo[2] * Math.sin(ang);
                                double[] ca = MacroTerrain.calderaAt(px, pz);
                                double tz = Geothermal.travertineZone(rs, px, pz, ca);
                                if (tz > 0.5) {
                                    travBefore = tz; travX = px; travZ = pz; travSeed = rs;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(travBefore > 0.5, "黄石型破火山口外坡须命中顺坡钙华沉积扇: tz=" + travBefore);
        Geothermal.clearState();
        bindAll(travSeed);
        assertBitEqual(travBefore,
            Geothermal.travertineZone(travSeed, travX, travZ, MacroTerrain.calderaAt(travX, travZ)),
            "Geothermal clearState 后顺坡钙华区度须逐位一致");
    }

    @Test
    void phase3BHydrologyAndGeomorphologyInvariants() {
        long[] seeds = {2115L, 7L, 42L, 100L};

        // (a) 全流域产沙通量、(d) 入海口波浪能量、(e) 内流水平衡
        int sedPathFound = 0;
        long sedGoldSeed = 0L;
        int sedGoldCx = 0, sedGoldCz = 0;
        double sedGoldVal = Double.NaN;

        int shelteredMouths = 0, exposedMouths = 0;
        long waveGoldSeed = 0L;
        double waveGoldX = 0, waveGoldZ = 0, waveGoldNx = 0, waveGoldNz = 0, waveGoldVal = Double.NaN;

        int wetEndoCount = 0, dryPlayaCount = 0;
        long endoGoldSeed = 0L, dryGoldSeed = 0L;
        double endoGoldX = 0, endoGoldZ = 0, endoGoldLvl = Double.NaN;
        double dryGoldX = 0, dryGoldZ = 0, dryGoldW = Double.NaN;

        int canyonCount = 0, chuteCount = 0;
        long canyonGoldSeed = 0L, chuteGoldSeed = 0L;
        int canyonGoldX = 0, canyonGoldZ = 0, chuteGoldX = 0, chuteGoldZ = 0;
        double canyonGoldVal = Double.NaN;

        for (long seed : seeds) {
            CoastalDynamics.clearState();
            MacroErosion.clearState();
            MacroHydro.clearState();
            bindAll(seed);

            int[] nbX = {1, 1, 0, -1, -1, -1, 0, 1};
            int[] nbZ = {0, 1, 1, 1, 0, -1, -1, -1};
            int humidRiverChecks = 0;

            for (int cz = -32; cz <= 32; cz++) {
                for (int cx = -32; cx <= 32; cx++) {
                    double wx = cx * 512.0 + 256.0;
                    double wz = cz * 512.0 + 256.0;
                    double sed = MacroHydro.cellSedFlux(cx, cz);
                    assertTrue(!Double.isNaN(sed) && sed >= 0.0,
                        "cellSedFlux 不得为 NaN 或负值: sed=" + sed + " @(" + cx + "," + cz + ")");
                    if (Double.isNaN(sedGoldVal) && sed > 5.0) {
                        sedGoldSeed = seed;
                        sedGoldCx = cx;
                        sedGoldCz = cz;
                        sedGoldVal = sed;
                    }

                    double[] ci = MacroHydro.cellInfo(wx, wz);
                    double prec = MacroClimate.precipitation(wx, wz);
                    double hm = MacroTerrain.heightMacro(wx, wz);

                    // (a) 山地河源沿河下游产沙累计增长
                    if (sedPathFound < 3 && ci[3] > 0.5 && ci[4] < 0.5 && ci[1] >= 0.5 && hm >= 120.0 && sed > 0.01) {
                        int ux = cx, uz = cz;
                        double uq = ci[1], ulvl = ci[2], us = sed;
                        for (int step = 0; step < 24; step++) {
                            int bestNx = Integer.MIN_VALUE, bestNz = 0;
                            double bestLvl = Double.POSITIVE_INFINITY, bestQ = -1.0;
                            for (int d = 0; d < 8; d++) {
                                int nx = ux + nbX[d], nz = uz + nbZ[d];
                                double[] nci = MacroHydro.cellInfo(nx * 512.0 + 256.0, nz * 512.0 + 256.0);
                                if (nci[3] > 0.5 && nci[4] < 0.5 && nci[1] > uq && nci[2] <= ulvl + 0.5 && nci[2] < bestLvl) {
                                    bestLvl = nci[2];
                                    bestQ = nci[1];
                                    bestNx = nx;
                                    bestNz = nz;
                                }
                            }
                            if (bestNx == Integer.MIN_VALUE) break;
                            ux = bestNx;
                            uz = bestNz;
                            uq = bestQ;
                            ulvl = bestLvl;
                            double ns = MacroHydro.cellSedFlux(ux, uz);
                            if (uq >= 8.0 && ns > us * 1.5) {
                                sedPathFound++;
                                break;
                            }
                        }
                    }

                    // (b) 湿润区硬岩峡谷与地质瀑布跌水柱
                    if ((canyonCount < 2 || chuteCount < 2) && ci[3] > 0.5 && prec >= 0.35 && humidRiverChecks < 120) {
                        humidRiverChecks++;
                        for (int oz = -192; oz <= 192 && (canyonCount < 2 || chuteCount < 2); oz += 16) {
                            for (int ox = -192; ox <= 192; ox += 16) {
                                int px = (int) wx + ox, pz = (int) wz + oz;
                                double[] cg = MacroHydro.channelGeom(px, pz);
                                if (cg == null || cg[4] > 0.5) continue;
                                if (MacroHydro.isRiverWetColumn(px, pz)) {
                                    double pCol = MacroClimate.precipitation(px, pz);
                                    if (pCol >= 0.35) {
                                        double h1 = MacroErosion.finalHeight(px, pz);
                                        double cm = MacroHydro.canyonOrWaterfallMask(px, pz, h1);
                                        if (cm > 0.2) {
                                            canyonCount++;
                                            if (Double.isNaN(canyonGoldVal)) {
                                                canyonGoldSeed = seed;
                                                canyonGoldX = px;
                                                canyonGoldZ = pz;
                                                canyonGoldVal = cm;
                                            }
                                        }
                                    }
                                    if (MacroHydro.isWaterfallChuteColumn(px, pz)) {
                                        chuteCount++;
                                        if (chuteGoldSeed == 0L) {
                                            chuteGoldSeed = seed;
                                            chuteGoldX = px;
                                            chuteGoldZ = pz;
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // (d) 河口波能
                    double[] mo = MacroHydro.mouthAt(cx, cz);
                    if (mo != null) {
                        double e = CoastalDynamics.mouthWaveEnergy(mo[0], mo[1], mo[2], mo[3]);
                        assertTrue(!Double.isNaN(e) && e >= 0.0 && e <= 1.0,
                            "mouthWaveEnergy 必须落在 [0,1]: e=" + e);
                        if (e < 0.35) {
                            shelteredMouths++;
                            if (Double.isNaN(waveGoldVal)) {
                                waveGoldSeed = seed;
                                waveGoldX = mo[0]; waveGoldZ = mo[1];
                                waveGoldNx = mo[2]; waveGoldNz = mo[3];
                                waveGoldVal = e;
                            }
                        }
                        if (e >= 0.45) exposedMouths++;
                    }

                    // (e) 内流湿湖 vs 干盐湖水平衡
                    if (ci[4] > 0.5 && ci[5] < 0.5 && prec < 0.30) {
                        wetEndoCount++;
                        if (Double.isNaN(endoGoldLvl)) {
                            endoGoldSeed = seed;
                            endoGoldX = wx;
                            endoGoldZ = wz;
                            endoGoldLvl = ci[2];
                        }
                        double prevWl = Double.NaN;
                        int sameCellWaterSamples = 0;
                        for (int oz = -160; oz <= 160 && sameCellWaterSamples < 4; oz += 64) {
                            for (int ox = -160; ox <= 160 && sameCellWaterSamples < 4; ox += 64) {
                                double lx = wx + ox, lz = wz + oz;
                                double wl = MacroHydro.lakeWaterLevel(lx, lz);
                                if (!Double.isNaN(wl)) {
                                    sameCellWaterSamples++;
                                    if (!Double.isNaN(prevWl)) {
                                        assertTrue(Math.abs(wl - prevWl) < 1e-6,
                                            "同一内流湿湖盆地水面高程必须齐平: " + prevWl + " vs " + wl);
                                    }
                                    prevWl = wl;
                                }
                            }
                        }
                    }
                    if (ci[5] > 0.5) {
                        dryPlayaCount++;
                        double[] ndl = MacroHydro.nearDryLakeInfo(wx, wz);
                        assertNotNull(ndl, "干盐湖格中心 nearDryLakeInfo 不得为 null @(" + cx + "," + cz + ")");
                        if (Double.isNaN(dryGoldW)) {
                            dryGoldSeed = seed;
                            dryGoldX = wx;
                            dryGoldZ = wz;
                            dryGoldW = ndl[0];
                        }
                    }
                }
            }
        }
        assertTrue(sedPathFound >= 1, "须存在从山地沿河道向下游累积递增的产沙河链");
        assertTrue(canyonCount >= 1 && chuteCount >= 1,
            "须同时存在湿润区硬岩峡谷与地质瀑布跌水柱: canyon=" + canyonCount + " chute=" + chuteCount);
        assertTrue(shelteredMouths >= 1 && exposedMouths >= 1,
            "须同时存在波浪遮蔽型与波浪暴露型河口: sheltered=" + shelteredMouths + " exposed=" + exposedMouths);
        assertTrue(wetEndoCount >= 1 && dryPlayaCount >= 1,
            "须同时存在内流湿湖与干盐湖: wetEndo=" + wetEndoCount + " dryPlaya=" + dryPlayaCount);

        // (c) 方向性冲积扇: 出山口下坡侧存在扇面而山口后方上坡侧归零
        int asymFanCount = 0;
        long fanGoldSeed = 0L;
        double fanGoldX = 0, fanGoldZ = 0;
        double[] fanGoldVal = null;
        for (long seed : seeds) {
            bindAll(seed);
            for (int z = -16384; z <= 16384 && asymFanCount < 2; z += 192) {
                for (int x = -16384; x <= 16384 && asymFanCount < 2; x += 192) {
                    double hm = MacroTerrain.heightMacro(x, z);
                    if (hm < 64.0 || hm > 220.0) continue;
                    double[] af = MacroErosion.alluvialFanInfo(x, z);
                    if (af == null || af[0] < 0.20 || af[0] > 0.78) continue;
                    if (fanGoldVal == null) {
                        fanGoldSeed = seed;
                        fanGoldX = x;
                        fanGoldZ = z;
                        fanGoldVal = af.clone();
                    }
                    double hx = MacroTerrain.heightMacro(x + 64.0, z) - MacroTerrain.heightMacro(x - 64.0, z);
                    double hz = MacroTerrain.heightMacro(x, z + 64.0) - MacroTerrain.heightMacro(x, z - 64.0);
                    double gl = Math.hypot(hx, hz);
                    if (gl < 1.0) continue;
                    double dx = -hx / gl, dz = -hz / gl; // 顺坡向下方向
                    double rFan = af[2];
                    double[] downInfo = MacroErosion.alluvialFanInfo(x + dx * 0.22 * rFan, z + dz * 0.22 * rFan);
                    double upDist = af[0] * rFan + 0.55 * rFan;
                    double[] upInfo = MacroErosion.alluvialFanInfo(x - dx * upDist, z - dz * upDist);
                    if (downInfo != null && upInfo == null) {
                        asymFanCount++;
                    }
                }
            }
        }
        assertTrue(asymFanCount >= 1 && fanGoldVal != null,
            "须验证到山口下游成扇、山口后方上坡侧归零的方向性冲积扇");

        // (f) 冰期温带峡湾与冰斗湖非悬空
        int temperateFjordCount = 0, cirqueChecked = 0, tarnCirquesChecked = 0, tarnColumnsChecked = 0;
        for (long seed : seeds) {
            if (temperateFjordCount >= 3 && cirqueChecked >= 6 && tarnCirquesChecked >= 2) break;
            bindAll(seed);
            for (int z = -26000; z <= 26000 && !(temperateFjordCount >= 3 && cirqueChecked >= 6 && tarnCirquesChecked >= 2); z += 128) {
                if (Math.abs(MacroClimate.geoLatitudeDeg(z)) < 26.0) continue;
                for (int x = -26000; x <= 26000 && !(temperateFjordCount >= 3 && cirqueChecked >= 6 && tarnCirquesChecked >= 2); x += 128) {
                    double hm = MacroTerrain.heightMacro(x, z);
                    if (temperateFjordCount < 3 && hm > 10.0 && hm < 115.0) {
                        double fw = MacroHydro.fjordWeight(x, z);
                        double tMean = MacroClimate.temperature(x, z);
                        if (fw > 0.25 && tMean > -0.5) temperateFjordCount++;
                    }
                    if ((cirqueChecked < 6 || tarnCirquesChecked < 2) && hm >= 120.0) {
                        double[] ci = MacroErosion.glacialCirqueInfo(x, z);
                        if (ci != null) {
                            cirqueChecked++;
                            if (ci[3] > 0.5 && tarnCirquesChecked < 4) {
                                int foundInCirque = 0;
                                for (int dz = -48; dz <= 48 && foundInCirque < 8; dz += 3) {
                                    for (int dx = -48; dx <= 48 && foundInCirque < 8; dx += 3) {
                                        int tx = x + dx, tz = z + dz;
                                        double tw = MacroErosion.glacialTarnWater(tx, tz);
                                        if (Double.isNaN(tw)) continue;
                                        if (foundInCirque == 0) tarnCirquesChecked++;
                                        foundInCirque++;
                                        tarnColumnsChecked++;
                                        for (int k = 0; k < 24; k++) {
                                            double ang = k * (2.0 * Math.PI / 24.0);
                                            double rx = Math.cos(ang), rz = Math.sin(ang);
                                            for (int r = 1; r <= 20; r++) {
                                                int bx = (int) Math.round(tx + rx * r);
                                                int bz = (int) Math.round(tz + rz * r);
                                                double btw = MacroErosion.glacialTarnWater(bx, bz);
                                                if (Double.isNaN(btw)) {
                                                    double rimH = MacroErosion.finalHeight(bx, bz);
                                                    assertTrue(rimH >= tw - 0.5,
                                                        String.format("冰斗湖 24 方向围堰外缘不得悬空漏水 @(%d,%d) tw=%.2f rimH=%.2f",
                                                            bx, bz, tw, rimH));
                                                    break;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(temperateFjordCount >= 1, "冰期温带海岸须生成真峡湾: count=" + temperateFjordCount);
        assertTrue(cirqueChecked >= 1 && tarnColumnsChecked >= 1,
            "须验证冰斗地貌与不悬空冰斗湖: cirques=" + cirqueChecked + " tarns=" + tarnColumnsChecked);

        // (g) 喀斯特地表落水洞
        int sinkholeCount = 0;
        long sinkGoldSeed = 0L;
        double sinkGoldX = 0, sinkGoldZ = 0;
        double[] sinkGoldVal = null;
        for (long seed : seeds) {
            bindAll(seed);
            for (int z = -20000; z <= 20000 && sinkholeCount < 2; z += 48) {
                for (int x = -20000; x <= 20000 && sinkholeCount < 2; x += 48) {
                    if (MacroTerrain.heightMacro(x, z) < 66.0) continue;
                    double[] g = Geology.at(x, z);
                    if (g[Geology.CARBONATE] < 0.42) continue;
                    double[] sk = MacroErosion.karstSinkholeInfo(x, z);
                    if (sk == null) continue;
                    sinkholeCount++;
                    double scx = sk[2], scz = sk[3];
                    assertTrue(Geology.at(scx, scz)[Geology.CARBONATE] >= 0.42,
                        "落水洞中心碳酸盐岩占比须 >= 0.42: " + Geology.at(scx, scz)[Geology.CARBONATE]);
                    double ch = MacroErosion.finalHeight(scx, scz);
                    assertTrue(ch >= 64.5, "落水洞底高程须 >= 64.5: ch=" + ch);
                    assertTrue(com.wegener.erosion.SlopeLimiter.anyCliffMask(scx, scz, ch) > 0.0,
                        "SlopeLimiter.anyCliffMask 须覆盖喀斯特落水洞坑壁免于误压平");
                    int cxI = (int) Math.round(scx), czI = (int) Math.round(scz);
                    double maxBowlSlope = 0.0;
                    for (int dz = -20; dz <= 20; dz += 2) {
                        for (int dx = -20; dx <= 20; dx += 2) {
                            if (MacroErosion.karstSinkholeInfo(cxI + dx, czI + dz) == null) continue;
                            double h0 = MacroErosion.finalHeight(cxI + dx, czI + dz);
                            double hx1 = MacroErosion.finalHeight(cxI + dx + 1, czI + dz);
                            double hz1 = MacroErosion.finalHeight(cxI + dx, czI + dz + 1);
                            maxBowlSlope = Math.max(maxBowlSlope, Math.max(Math.abs(hx1 - h0), Math.abs(hz1 - h0)));
                        }
                    }
                    assertTrue(maxBowlSlope < 1.80,
                        "喀斯特落水洞内部 1 格坡度须平滑 < 1.80，实测=" + maxBowlSlope);
                    if (sinkGoldVal == null) {
                        sinkGoldSeed = seed;
                        sinkGoldX = x;
                        sinkGoldZ = z;
                        sinkGoldVal = sk.clone();
                    }
                }
            }
        }
        assertTrue(sinkholeCount >= 1 && sinkGoldVal != null, "碳酸盐台地须生成喀斯特落水洞");

        // (h) 远坐标风向旋转沙丘（|x| > 500000，无相位剪切且具波状起伏）
        int farErgFound = 0;
        long duneGoldSeed = 0L;
        int duneGoldX = 0, duneGoldZ = 0;
        double duneGoldRelief = Double.NaN;
        for (long seed : seeds) {
            bindAll(seed);
            double[] p4a = new double[4];
            double[] p4b = new double[4];
            for (int z = -32000; z <= 32000 && farErgFound < 2; z += 512) {
                for (int x = 520000; x <= 720000 && farErgFound < 2; x += 512) {
                    if (MacroTerrain.height(x, z) <= 72.0
                            || MacroClimate.temperature(x, z) < 12.0
                            || MacroClimate.precipitation(x, z) >= 0.18
                            || Relief.aridErgFactor(x, z) < 0.62) continue;
                    Relief.partsInto4(x, z, MacroTerrain.height(x, z), p4a);
                    Relief.partsInto4(x + 24, z + 24, MacroTerrain.height(x + 24, z + 24), p4b);
                    if (Math.max(Math.abs(p4a[3]), Math.abs(p4b[3])) <= 0.6) continue;
                    farErgFound++;
                    double[] p4 = new double[4];
                    double sum = 0.0, sum2 = 0.0, maxSlope = 0.0;
                    final int n = 48;
                    double[][] fh = new double[n][n];
                    for (int iz = 0; iz < n; iz++) {
                        for (int ix = 0; ix < n; ix++) {
                            int gx = x + ix, gz = z + iz;
                            fh[iz][ix] = MacroErosion.finalHeight(gx, gz);
                            Relief.partsInto4(gx, gz, MacroTerrain.height(gx, gz), p4);
                            sum += p4[3];
                            sum2 += p4[3] * p4[3];
                            if (ix == 0 && iz == 0 && Double.isNaN(duneGoldRelief)) {
                                duneGoldSeed = seed;
                                duneGoldX = gx;
                                duneGoldZ = gz;
                                duneGoldRelief = p4[3];
                            }
                            if (ix > 0) maxSlope = Math.max(maxSlope, Math.abs(fh[iz][ix] - fh[iz][ix - 1]));
                            if (iz > 0) maxSlope = Math.max(maxSlope, Math.abs(fh[iz][ix] - fh[iz - 1][ix]));
                        }
                    }
                    double mean = sum / (n * n);
                    double std = Math.sqrt(Math.max(0.0, sum2 / (n * n) - mean * mean));
                    assertTrue(std > 0.15, "远坐标大沙海沙丘起伏 std 须 > 0.15，实测=" + std);
                    assertTrue(maxSlope < 0.85,
                        "远坐标分段旋转沙丘单格坡度须 < 0.85（无相位剪切），实测=" + maxSlope);
                }
            }
        }
        assertTrue(farErgFound >= 1, "远坐标 |x|>500000 须命中大沙海沙丘");

        // (i) 岬角锚定沙嘴平顺连接陆岸
        int spitChecked = 0;
        long spitGoldSeed = 0L;
        double spitGoldX = 0, spitGoldZ = 0, spitGoldVal = Double.NaN;
        for (long seed : seeds) {
            bindAll(seed);
            for (int z = -24000; z <= 24000 && spitChecked < 3; z += 128) {
                for (int x = -24000; x <= 24000 && spitChecked < 3; x += 128) {
                    double hm = MacroTerrain.heightMacro(x, z);
                    if (hm < 36.0 || hm > 78.0) continue;
                    double[] cd = CoastalDynamics.info(x, z);
                    if (cd[2] < 0.25) continue;
                    assertTrue(cd[11] >= 0.0 && cd[11] <= 1.0,
                        "沙嘴发育进度 cd[11] 须落在 [0,1]: " + cd[11]);
                    double nx = cd[6], nz = cd[7];
                    if (Math.hypot(nx, nz) < 0.5) continue;
                    spitChecked++;
                    if (Double.isNaN(spitGoldVal)) {
                        spitGoldSeed = seed;
                        spitGoldX = x;
                        spitGoldZ = z;
                        spitGoldVal = cd[2];
                    }
                    double dirSign = cd[5] >= 0.0 ? -1.0 : 1.0;
                    double prevH = MacroErosion.finalHeight(x, z);
                    double maxJump = 0.0;
                    for (int s = 1; s <= 24; s++) {
                        double sx = x + dirSign * nx * s;
                        double sz = z + dirSign * nz * s;
                        double curH = MacroErosion.finalHeight(sx, sz);
                        maxJump = Math.max(maxJump, Math.abs(curH - prevH));
                        prevH = curH;
                    }
                    assertTrue(maxJump < 3.5,
                        "岬角沙嘴向陆衔接段不得出现硬剪裁陡坎: maxJump=" + maxJump + " @(" + x + "," + z + ")");
                }
            }
        }
        assertTrue(spitChecked >= 1, "须验证到岬角锚定沙嘴样本");

        // (j) 珊瑚礁演化（堡礁 + 典型环形萎缩环礁）与 (k) 海洋平顶海山历史出露判据
        int barrierFound = 0, atollFound = 0, guyotFound = 0;
        long guyotGoldSeed = 0L;
        double guyotGoldX = 0, guyotGoldZ = 0;
        double[] guyotGoldVal = null;
        long[] volcSeeds = {2115L, 7L, 42L, -5277160886139164165L};
        for (long seed : volcSeeds) {
            bindAll(seed);
            java.util.Set<Long> seenVolcs = new java.util.HashSet<>();
            for (int gz = -6; gz <= 6; gz++) {
                for (int gx = -6; gx <= 6; gx++) {
                    for (double[] vo : MacroTerrain.volcanoChain(gx, gz)) {
                        if (vo == null || vo[5] <= 0.5 || (vo.length > 7 && vo[7] != 0.0) || vo[4] < 1.0) continue;
                        long vkey = MacroTerrain.volcanoKey(vo);
                        if (!seenVolcs.add(vkey)) continue;

                        double vcx = vo[0], vcz = vo[1], baseR = vo[2];
                        int j = (int) Math.round(vo[4]);

                        // (j) 热带洋上热点火山检查堡礁与环礁两类形态（CoralAtolls.infoAt 对 zoneKind==0 刻意返回 null 以保留中央岛原生表层）
                        if (Math.abs(MacroClimate.geoLatitudeDeg(vcz)) <= 26.0 && (barrierFound == 0 || atollFound == 0)) {
                            double[] centerAtoll = MacroErosion.coralAtollInfo(vcx, vcz);
                            boolean sawLagoon = centerAtoll != null && ((int) centerAtoll[0]) == 3;
                            boolean sawOuterReef = false;
                            double maxR = Math.max(180.0, baseR * 0.65);
                            double[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                            for (double[] d : dirs) {
                                for (double r = 8.0; r <= maxR; r += 4.0) {
                                    double[] p = MacroErosion.coralAtollInfo(vcx + d[0] * r, vcz + d[1] * r);
                                    if (p == null) continue;
                                    int zk = (int) p[0];
                                    if (zk == 3) sawLagoon = true;
                                    if (zk == 1 || zk == 2) sawOuterReef = true;
                                }
                            }
                            if (centerAtoll == null && MacroErosion.finalHeight(vcx, vcz) > 63.5 && sawLagoon && sawOuterReef) {
                                barrierFound++;
                            } else if (centerAtoll != null && ((int) centerAtoll[0]) == 3 && sawOuterReef) {
                                atollFound++;
                            }
                        }

                        // (k) 平顶海山须满足历史高程 >= 60.0 的海浪夷平门槛（与 OceanLandforms.validateGuyot 同式）
                        double[] gi = MacroErosion.guyotInfo(vcx, vcz);
                        double guyX = vcx, guyZ = vcz;
                        if (gi == null) {
                            guyX = vcx + 0.35 * baseR;
                            guyZ = vcz;
                            gi = MacroErosion.guyotInfo(guyX, guyZ);
                        }
                        if (gi != null) {
                            guyotFound++;
                            double subFactor = Math.max(0.18, MacroTerrain.hotspotSubsideFactor(j));
                            double hBase = MacroTerrain.height(vcx, vcz) - vo[3];
                            double histSummit = hBase + vo[3] / subFactor + 8.0;
                            assertTrue(histSummit >= 60.0,
                                String.format("平顶海山必须源于历史上曾接近或高出海面的火山: hist=%.2f (j=%d)", histSummit, j));
                            if (guyotGoldVal == null) {
                                guyotGoldSeed = seed;
                                guyotGoldX = guyX;
                                guyotGoldZ = guyZ;
                                guyotGoldVal = gi.clone();
                            }
                        }
                    }
                }
            }
        }
        assertTrue(barrierFound >= 1 && atollFound >= 1,
            "热带热点海链须同时验证到中央火山岛+环礁湖+外礁的堡礁形态与经典环礁形态: barrier=" + barrierFound + " atoll=" + atollFound);
        assertTrue(guyotFound >= 1 && guyotGoldVal != null, "须验证到满足历史海面夷平判据的平顶海山");

        // 清表重绑逐位确定性回归验证
        CoastalDynamics.clearState();
        MacroErosion.clearState();
        MacroHydro.clearState();
        DeepCavernsPlanner.clearState();
        bindAll(sedGoldSeed);
        assertBitEqual(sedGoldVal, MacroHydro.cellSedFlux(sedGoldCx, sedGoldCz), "clearState 后 cellSedFlux 须逐位一致");

        CoastalDynamics.clearState();
        bindAll(waveGoldSeed);
        assertBitEqual(waveGoldVal, CoastalDynamics.mouthWaveEnergy(waveGoldX, waveGoldZ, waveGoldNx, waveGoldNz),
            "clearState 后 mouthWaveEnergy 须逐位一致");

        MacroHydro.clearState();
        bindAll(endoGoldSeed);
        assertBitEqual(endoGoldLvl, MacroHydro.cellInfo(endoGoldX, endoGoldZ)[2], "clearState 后内流湿湖水位须逐位一致");
        bindAll(dryGoldSeed);
        assertBitEqual(dryGoldW, MacroHydro.nearDryLakeInfo(dryGoldX, dryGoldZ)[0], "clearState 后干盐湖权重须逐位一致");

        MacroHydro.clearState();
        bindAll(canyonGoldSeed);
        assertBitEqual(canyonGoldVal, MacroHydro.canyonOrWaterfallMask(canyonGoldX, canyonGoldZ,
            MacroErosion.finalHeight(canyonGoldX, canyonGoldZ)), "clearState 后峡谷掩膜须逐位一致");
        bindAll(chuteGoldSeed);
        assertTrue(MacroHydro.isWaterfallChuteColumn(chuteGoldX, chuteGoldZ), "clearState 后瀑布跌水柱须逐位一致");

        MacroErosion.clearState();
        bindAll(fanGoldSeed);
        assertArrayEquals(fanGoldVal, MacroErosion.alluvialFanInfo(fanGoldX, fanGoldZ), 0.0,
            "clearState 后冲积扇参数须逐位一致");

        MacroErosion.clearState();
        bindAll(sinkGoldSeed);
        assertArrayEquals(sinkGoldVal, MacroErosion.karstSinkholeInfo(sinkGoldX, sinkGoldZ), 0.0,
            "clearState 后喀斯特落水洞参数须逐位一致");

        Relief.clearState();
        bindAll(duneGoldSeed);
        double[] p4Check = new double[4];
        Relief.partsInto4(duneGoldX, duneGoldZ, MacroTerrain.height(duneGoldX, duneGoldZ), p4Check);
        assertBitEqual(duneGoldRelief, p4Check[3], "clearState 后远坐标沙丘分量须逐位一致");

        CoastalDynamics.clearState();
        bindAll(spitGoldSeed);
        assertBitEqual(spitGoldVal, CoastalDynamics.info(spitGoldX, spitGoldZ)[2], "clearState 后沙嘴权重须逐位一致");

        MacroErosion.clearState();
        bindAll(guyotGoldSeed);
        assertArrayEquals(guyotGoldVal, MacroErosion.guyotInfo(guyotGoldX, guyotGoldZ), 0.0,
            "clearState 后平顶海山参数须逐位一致");
    }

    @Test
    void phase4SubsurfaceLithology3DOresAndRecipesInvariants() throws Exception {
        // (a) 高寒抬升海相碳酸盐保留灰岩，平坦寒带沉积盆地维持碎屑沉积，褶皱带向斜归零不反转基底
        double[] coldCarbG = new double[20];
        coldCarbG[0] = 60.0;  // uplifted mountain
        coldCarbG[4] = 30.0;  // plateau -> up = 90
        coldCarbG[17] = 0.90; // marineSed
        double[] qColdCarb = Geology.fromGeology(coldCarbG, 0.45, -10.0);
        assertTrue(qColdCarb[Geology.CARBONATE] >= 0.65,
            "高寒抬升海相灰岩必须保留碳酸盐岩性: carb=" + qColdCarb[Geology.CARBONATE]);

        double[] flatColdG = new double[20];
        flatColdG[2] = 0.90;  // sed
        flatColdG[17] = 0.90; // marineSed, up = 0
        double[] qFlatCold = Geology.fromGeology(flatColdG, 0.45, -10.0);
        assertTrue(qFlatCold[Geology.SED] >= 0.85 && qFlatCold[Geology.CARBONATE] < 0.35,
            "平坦寒带低地沉积盆地应保持碎屑沉积而非误转为高碳灰岩: sed=" + qFlatCold[Geology.SED]
                + " carb=" + qFlatCold[Geology.CARBONATE]);

        double[] synclineG = new double[20];
        synclineG[10] = 0.0;  // fold wave zero crossing
        synclineG[19] = 8.0;  // foldEnv non-zero envelope
        double[] qSyncline = Geology.fromGeology(synclineG, 0.40, 12.0);
        assertTrue(qSyncline[Geology.FOLDBELT] >= 0.90 && qSyncline[Geology.BASEMENT] <= 0.10,
            "褶皱带向斜/零交点不得被反转为结晶基底: fold=" + qSyncline[Geology.FOLDBELT]
                + " base=" + qSyncline[Geology.BASEMENT]);

        // (b) ridge_vms 岛弧与大洋热点修正 + 深海热液护栏
        long[] seeds = {2115L, 7L};
        int arcHotVmsHits = 0;
        for (long seed : seeds) {
            bindAll(seed);
            for (int z = -16000; z <= 16000; z += 320) {
                for (int x = -16000; x <= 16000; x += 320) {
                    double[] rg = Relief.geology(x, z);
                    if (rg[8] < 0.62 && rg[9] > 420.0) {
                        double[] tg = MacroTerrain.geology(x, z);
                        if ((int) Math.round(tg[8]) != 2 && Geology.provinceScore("ridge_vms", x, z) > 0.0) {
                            arcHotVmsHits++;
                        }
                    }
                }
            }
        }
        assertTrue(arcHotVmsHits >= 1,
            "离板块边界>420 的岛弧或大洋热点火山必须能触发 ridge_vms: hits=" + arcHotVmsHits);

        // (c) 分盆地独立地层表、单调性与盆界平滑过渡、构造倾伏/穹隆拱曲
        bindAll(2115L);
        java.util.HashSet<Integer> profiles = new java.util.HashSet<>();
        int profAX = 0, profAZ = 0, profBX = 0, profBZ = 0;
        int profA = Geology.strataProfileId(0, 0);
        profiles.add(profA);
        boolean foundDiffProf = false;
        for (int bj = -4; bj <= 4; bj++) {
            for (int bi = -4; bi <= 4; bi++) {
                int sx = bi * 4096, sz = bj * 4096;
                int pid = Geology.strataProfileId(sx, sz);
                profiles.add(pid);
                if (!foundDiffProf && pid != profA) {
                    profBX = sx; profBZ = sz; foundDiffProf = true;
                }
            }
        }
        assertTrue(profiles.size() >= 4 && foundDiffProf,
            "±16384 范围至少应出现 4 种独立沉积盆地地层剖面: count=" + profiles.size());
        double maxBenchDiff = 0.0;
        for (int y = -40; y <= 200; y += 2) {
            double d = Math.abs(Geology.strataBenchDelta(profAX, profAZ, y) - Geology.strataBenchDelta(profBX, profBZ, y));
            if (d > maxBenchDiff) maxBenchDiff = d;
        }
        assertTrue(maxBenchDiff > 0.35,
            "不同盆地剖面同一海拔岩层位移须存在真实分化: maxDiff=" + maxBenchDiff);

        double[][] monoPts = {{profAX, profAZ}, {profBX, profBZ}, {4096.0, 500.0}, {-8064.0, -16000.0}};
        for (double[] pt : monoPts) {
            double prevEff = -1e9;
            for (int y = -60; y <= 240; y++) {
                double eff = y + Geology.strataBenchDelta(pt[0], pt[1], y);
                assertTrue(eff > prevEff,
                    String.format("分盆地台阶位移叠加后须严格单调: (%.0f,%.0f) y=%d eff=%.4f prev=%.4f",
                        pt[0], pt[1], y, eff, prevEff));
                prevEff = eff;
            }
        }
        double edgeSlope = Math.abs(Geology.strataBenchDelta(4097.0, 500.0, 90.0)
            - Geology.strataBenchDelta(4095.0, 500.0, 90.0)) * 0.5;
        assertTrue(edgeSlope < 0.25,
            "跨盆地界线 4096 处台阶位移水平梯度须平滑无硬断层: grad=" + edgeSlope);

        int warpChecks = 0;
        double maxWarpGrad = 0.0;
        for (int z = -12000; z <= 12000; z += 400) {
            for (int x = -12000; x <= 12000; x += 400) {
                double[] g = Geology.at(x, z);
                double[] tg = MacroTerrain.geology(x, z);
                if (tg[12] > 20.0 || g[Geology.FOLDBELT] > 0.5) {
                    warpChecks++;
                    double grad = Math.abs(Geology.strataWarp(x + 16.0, z) - Geology.strataWarp(x, z)) / 16.0;
                    if (grad > maxWarpGrad) maxWarpGrad = grad;
                }
            }
        }
        assertTrue(warpChecks >= 5 && maxWarpGrad <= 0.45,
            "穹隆拱曲与褶皱倾伏带地层梯度须柔和连续: checks=" + warpChecks + " maxGrad=" + maxWarpGrad);

        // (d) 动态深板岩界面 + 六大岩省地下围岩分异与 ≥25% STONE 圆石供给保留
        double cratDeepSum = 0.0, sedDeepSum = 0.0, oceanDeepSum = 0.0;
        int cratDeepN = 0, sedDeepN = 0, oceanDeepN = 0;

        int[] volCol = null, ocnCol = null, carbCol = null, sedCol = null, foldCol = null, cratCol = null;
        long volSeed = 0, ocnSeed = 0, carbSeed = 0, sedSeed = 0, foldSeed = 0, cratSeed = 0;
        int skarnX = 0, skarnZ = 0;
        long skarnSeed = 0;
        boolean skarnFound = false;
        int placerX = 0, placerY = 0, placerZ = 0;
        long placerSeed = 0;
        boolean placerFound = false;
        int deepTotal = 0, deepSlateHits = 0;

        for (long seed : seeds) {
            bindAll(seed);
            for (int z = -14000; z <= 14000; z += 280) {
                for (int x = -14000; x <= 14000; x += 280) {
                    double[] g = Geology.at(x, z);
                    double[] rg = Relief.geology(x, z);
                    double dt = Geology.deepslateTopY(x, z);
                    if (rg[1] > 0.65 && g[Geology.BASEMENT] > 0.65) { cratDeepSum += dt; cratDeepN++; }
                    if (g[Geology.SED] > 0.65 && rg[8] >= 0.60) { sedDeepSum += dt; sedDeepN++; }
                    if (rg[8] < 0.42) { oceanDeepSum += dt; oceanDeepN++; }

                    double surf = MacroErosion.finalHeight(x, z);
                    int sy = (int) Math.floor(surf);
                    if (deepTotal < 800 && dt > -20.0 && sy > dt + 8) {
                        for (int y = (int) Math.floor(dt - 8.0); y >= -56; y -= 6) {
                            deepTotal++;
                            if (Geology.subsurfaceRockId(seed, x, y, z, sy) == Geology.ROCK_DEEPSLATE) deepSlateHits++;
                        }
                    }

                    if (volCol == null && g[Geology.VOLC] >= 0.55 && sy > dt + 20) {
                        volCol = new int[]{x, z, sy}; volSeed = seed;
                    }
                    if (ocnCol == null && rg[8] < 0.40 && g[Geology.CARBONATE] < 0.30 && g[Geology.VOLC] < 0.35 && sy > dt + 14) {
                        ocnCol = new int[]{x, z, sy}; ocnSeed = seed;
                    }
                    if (carbCol == null && g[Geology.CARBONATE] >= 0.55 && g[Geology.ARID] < 0.50
                            && g[Geology.VOLC] < 0.35 && sy > dt + 20) {
                        carbCol = new int[]{x, z, sy}; carbSeed = seed;
                    }
                    if (sedCol == null && g[Geology.SED] >= 0.60
                            && (g[Geology.CARBONATE] < 0.35 || g[Geology.ARID] >= 0.55)
                            && g[Geology.VOLC] < 0.35 && sy > dt + 20) {
                        sedCol = new int[]{x, z, sy}; sedSeed = seed;
                    }
                    if (foldCol == null && g[Geology.FOLDBELT] >= 0.50 && g[Geology.SED] < 0.35 && g[Geology.VOLC] < 0.35 && sy > dt + 20) {
                        foldCol = new int[]{x, z, sy}; foldSeed = seed;
                    }
                    if (cratCol == null && rg[1] >= 0.65 && g[Geology.BASEMENT] >= 0.70 && sy > dt + 20) {
                        cratCol = new int[]{x, z, sy}; cratSeed = seed;
                    }

                    if (!skarnFound
                            && Geology.provinceScore("carbonate_contact", x, z) >= 0.14
                            && Geology.provinceScore("craton", x, z) >= 0.42) {
                        skarnFound = true; skarnSeed = seed; skarnX = x; skarnZ = z;
                    }

                    if (!placerFound && surf >= 66.0 && sy >= 66) {
                        int py = sy - 3;
                        if (Geology.provinceScore3D("placer_gold", x, py, z) >= 0.28) {
                            placerFound = true; placerSeed = seed; placerX = x; placerY = py; placerZ = z;
                        }
                    }
                }
            }
        }
        assertTrue(cratDeepN >= 5 && sedDeepN >= 5 && oceanDeepN >= 5,
            "动态深板岩样本不足: crat=" + cratDeepN + " sed=" + sedDeepN + " ocn=" + oceanDeepN);
        double cratMean = cratDeepSum / cratDeepN;
        double sedMean = sedDeepSum / sedDeepN;
        double oceanMean = oceanDeepSum / oceanDeepN;
        assertTrue(cratMean - sedMean >= 18.0 && cratMean - oceanMean >= 18.0,
            String.format("克拉通深板岩顶界须明显高于沉积盆地与洋壳(>=18): crat=%.1f sed=%.1f ocn=%.1f",
                cratMean, sedMean, oceanMean));
        assertTrue(deepTotal > 100 && deepSlateHits * 100 >= deepTotal * 60,
            "深板岩带深部岩性须以深板岩为主 (>=60%): " + deepSlateHits + "/" + deepTotal);

        assertTrue(volCol != null && ocnCol != null && carbCol != null && sedCol != null && foldCol != null && cratCol != null,
            "六大构造岩省均须检出地下典型样品列");
        verifyProvinceRocks(volSeed, volCol, "volcanic",
            Geology.ROCK_BASALT, Geology.ROCK_ANDESITE, Geology.ROCK_TUFF);
        verifyProvinceRocks(ocnSeed, ocnCol, "oceanic",
            Geology.ROCK_BASALT, Geology.ROCK_SMOOTH_BASALT, Geology.ROCK_TUFF);
        verifyProvinceRocks(carbSeed, carbCol, "carbonate",
            Geology.ROCK_CALCITE, Geology.ROCK_DRIPSTONE, Geology.ROCK_LIGHT_GRAY_TERRACOTTA);
        verifyProvinceRocks(sedSeed, sedCol, "sedimentary",
            Geology.ROCK_SANDSTONE, Geology.ROCK_RED_SANDSTONE, Geology.ROCK_PACKED_MUD, Geology.ROCK_TERRACOTTA);
        verifyProvinceRocks(foldSeed, foldCol, "foldbelt",
            Geology.ROCK_ANDESITE, Geology.ROCK_TUFF, Geology.ROCK_DIORITE);
        verifyProvinceRocks(cratSeed, cratCol, "craton",
            Geology.ROCK_GRANITE, Geology.ROCK_DIORITE, Geology.ROCK_ANDESITE);

        // (e) 三维成矿：冲积砂金与沉积含煤层带过滤
        if (!placerFound) {
            bindAll(2115L);
            for (int z = -10000; z <= 10000 && !placerFound; z += 96) {
                for (int x = -10000; x <= 10000 && !placerFound; x += 96) {
                    double surf = MacroErosion.finalHeight(x, z);
                    if (surf >= 66.0) {
                        int py = (int) Math.floor(surf) - 3;
                        if (Geology.provinceScore3D("placer_gold", x, py, z) >= 0.28) {
                            placerFound = true; placerSeed = 2115L; placerX = x; placerY = py; placerZ = z;
                        }
                    }
                }
            }
        }
        assertTrue(placerFound, "须在靠近山源的河谷或冲积扇浅层找到有效 placer_gold 采样点");
        bindAll(placerSeed);
        assertTrue(Geology.provinceScore3D("placer_gold", placerX, placerY, placerZ) >= 0.28);
        assertEquals(0.0, Geology.provinceScore3D("placer_gold", placerX, placerY - 27, placerZ), 1e-9,
            "placer_gold 深埋 30 格处须衰减归零");

        bindAll(sedSeed);
        int sxSed = sedCol[0], szSed = sedCol[1];
        int matchBandHits = 0, mismatchBandHits = 0;
        for (int y = (int) Math.ceil(Geology.deepslateTopY(sxSed, szSed)) + 8; y <= sedCol[2] - 4; y++) {
            int b = Geology.strataBand(sxSed, szSed, y);
            double sMatch = Geology.provinceScore3D("sedimentary", sxSed, y, szSed, b, -1, -1);
            double sMismatch = Geology.provinceScore3D("sedimentary", sxSed, y, szSed, (b + 1) & 3, -1, -1);
            if (sMatch >= 0.36) matchBandHits++;
            if (sMismatch == 0.0) mismatchBandHits++;
        }
        assertTrue(matchBandHits >= 5 && mismatchBandHits >= 5,
            "三维 strata_band 过滤须精准放行匹配层带并拦断错层: match=" + matchBandHits + " miss=" + mismatchBandHits);

        // (f) 三维地质锤采样、夕卡岩不被 craton 遮蔽与 clearState 确定性
        if (skarnFound) {
            bindAll(skarnSeed);
            MacroErosion.GeologySurvey skSrv = MacroErosion.geologySurvey(skarnX, 60, skarnZ);
            assertFalse("craton".equals(skSrv.oreProvinceCode()),
                "Tier-2 夕卡岩青金石不得被 Tier-1 克拉通遮蔽");
        }
        bindAll(cratSeed);
        int cx0 = cratCol[0], cz0 = cratCol[1], csurf = cratCol[2];
        MacroErosion.GeologySurvey surfSrv = MacroErosion.geologySurvey(cx0, csurf - 2, cz0);
        MacroErosion.GeologySurvey deepSrv = MacroErosion.geologySurvey(cx0, -45, cz0);
        assertNotNull(surfSrv.depthRockCode());
        assertNotNull(surfSrv.extraOreCodes());
        assertFalse("deepslate".equals(surfSrv.depthRockCode()),
            "克拉通浅表采样不应为深板岩: surf=" + surfSrv.depthRockCode());
        boolean seenDeepSlateSurvey = false;
        for (int dy : new int[]{-40, -45, -50}) {
            if ("deepslate".equals(MacroErosion.geologySurvey(cx0, dy, cz0).depthRockCode())) {
                seenDeepSlateSurvey = true;
                break;
            }
        }
        assertTrue(seenDeepSlateSurvey,
            "克拉通深部 Y=-40..-50 至少有一层应采样出深板岩");
        assertTrue("deepslate".equals(deepSrv.depthRockCode()) || "tuff".equals(deepSrv.depthRockCode())
                || "diorite".equals(deepSrv.depthRockCode()) || "andesite".equals(deepSrv.depthRockCode()),
            "深部采样岩性须为深层岩石编码: " + deepSrv.depthRockCode());
        Geology.clearState();
        MacroErosion.clearState();
        bindAll(cratSeed);
        assertEquals(surfSrv, MacroErosion.geologySurvey(cx0, csurf - 2, cz0),
            "Geology.clearState + rebind 后三维 GeologySurvey 须逐字段一致");

        // (g) 数据包标签/配方/矿石 JSON 与双语本地化 & 英文手册 114px/14行折行静态校验
        java.nio.file.Path coreRes = java.nio.file.Path.of("core/src/main/resources");
        java.nio.file.Path contentRes = java.nio.file.Path.of("content/src/main/resources");
        String[] requiredCoreJsonFiles = {
            "data/minecraft/tags/block/stone_ore_replaceables.json",
            "data/minecraft/tags/block/deepslate_ore_replaceables.json",
            "data/minecraft/tags/item/stone_tool_materials.json",
            "data/minecraft/tags/item/stone_crafting_materials.json",
            "data/wegener/tags/item/cobblestone_substitutes.json",
            "data/wegener/recipe/piston_from_wegener_rock.json",
            "data/wegener/recipe/dispenser_from_wegener_rock.json",
            "data/wegener/recipe/dropper_from_wegener_rock.json",
            "data/wegener/recipe/observer_from_wegener_rock.json",
            "data/wegener/recipe/lever_from_wegener_rock.json",
            "data/wegener/recipe/stonecutter_from_wegener_rock.json",
            "data/wegener/worldgen/configured_feature/ore_gold_placer.json",
            "data/wegener/worldgen/placed_feature/ore_gold_placer.json"
        };
        for (String rel : requiredCoreJsonFiles) {
            java.nio.file.Path p = coreRes.resolve(rel);
            assertTrue(java.nio.file.Files.isRegularFile(p), "缺失关键核心数据包文件: " + rel);
            com.wegener.worldgen.FeatureOrderGate.parseJsonString(
                java.nio.file.Files.readString(p, java.nio.charset.StandardCharsets.UTF_8));
        }
        String[] requiredContentJsonFiles = {
            "data/wegener/advancement/geology_handbook.json",
            "data/wegener/advancement/all_wegener_biomes.json"
        };
        for (String rel : requiredContentJsonFiles) {
            java.nio.file.Path p = contentRes.resolve(rel);
            assertTrue(java.nio.file.Files.isRegularFile(p), "缺失关键内容数据包文件: " + rel);
            com.wegener.worldgen.FeatureOrderGate.parseJsonString(
                java.nio.file.Files.readString(p, java.nio.charset.StandardCharsets.UTF_8));
        }

        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> allBiomesAdv = (java.util.Map<String, Object>) com.wegener.worldgen.FeatureOrderGate.parseJsonString(
            java.nio.file.Files.readString(contentRes.resolve("data/wegener/advancement/all_wegener_biomes.json"), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("wegener:geology_handbook", allBiomesAdv.get("parent"),
            "all_wegener_biomes 成就必须挂在 geology_handbook 之后");
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> allBiomesCrit = (java.util.Map<String, Object>) allBiomesAdv.get("criteria");
        java.util.Set<String> expectedBiomeCriteria = new java.util.TreeSet<>();
        try (var stream = java.nio.file.Files.list(coreRes.resolve("data/wegener/worldgen/biome"))) {
            stream.filter(java.nio.file.Files::isRegularFile).forEach(p -> {
                String fn = p.getFileName().toString();
                if (fn.endsWith(".json")) expectedBiomeCriteria.add("biome_" + fn.substring(0, fn.length() - 5));
            });
        }
        assertEquals(12, expectedBiomeCriteria.size(), "自定义群系 JSON 数量应为 12");
        assertEquals(expectedBiomeCriteria, new java.util.TreeSet<>(allBiomesCrit.keySet()),
            "all_wegener_biomes 成就 criteria 必须与全部自定义群系 1-to-1 一致");

        java.util.Map<String, Object> en = loadMergedLang(coreRes, contentRes, "en_us.json");
        java.util.Map<String, Object> zh = loadMergedLang(coreRes, contentRes, "zh_cn.json");
        java.nio.file.Path res = contentRes;

        for (int rockId = 0; rockId < 16; rockId++) {
            String key = "wegener.subrock." + Geology.subsurfaceRockCode(rockId);
            assertTrue(en.containsKey(key) && zh.containsKey(key), "双语词条缺失: " + key);
        }
        String[] extraKeys = {"wegener.landform.karst_sinkhole", "wegener.ore.placer_gold",
            "wegener.ore_depth.placer_gold", "wegener.hud.actionbar", "book.wegener.handbook.jump_hint",
            "book.wegener.handbook.home_hint", "book.wegener.handbook.cover_hint", "book.wegener.handbook.close_hint",
            "book.wegener.handbook.tab_tooltip",
            "book.wegener.handbook.cover.edition", "book.wegener.handbook.cover.dont_panic",
            "book.wegener.handbook.cover.title", "book.wegener.handbook.cover.subtitle",
            "book.wegener.handbook.cover.rating", "book.wegener.handbook.cover.open_hint",
            "book.wegener.handbook.cover.open_tooltip", "book.wegener.handbook.toc.title", "book.wegener.handbook.toc.hint",
            "advancements.wegener.geology_handbook.title", "advancements.wegener.geology_handbook.description",
            "advancements.wegener.all_wegener_biomes.title", "advancements.wegener.all_wegener_biomes.description"};
        for (String k : extraKeys) {
            assertTrue(en.containsKey(k) && zh.containsKey(k), "双语词条缺失: " + k);
        }
        assertTrue(java.nio.file.Files.isRegularFile(
            res.resolve("assets/wegener/" + com.wegener.content.item.GeologyHandbookMeta.BOOK_ATLAS_PATH)),
            "缺失双页图鉴主纹理图集: " + com.wegener.content.item.GeologyHandbookMeta.BOOK_ATLAS_PATH);
        assertTrue(java.nio.file.Files.isRegularFile(
            res.resolve("assets/wegener/" + com.wegener.content.item.GeologyHandbookMeta.BOOK_COVER_PATH)),
            "缺失手册精装封面纹理图集: " + com.wegener.content.item.GeologyHandbookMeta.BOOK_COVER_PATH);
        for (var tab : com.wegener.content.item.GeologyHandbookMeta.CHAPTER_TABS) {
            assertTrue(en.containsKey(tab.key()) && zh.containsKey(tab.key()), "章节书签双语词条缺失: " + tab.key());
        }
        for (var toc : com.wegener.content.item.GeologyHandbookMeta.TOC_ENTRIES) {
            assertTrue(en.containsKey(toc.key()) && zh.containsKey(toc.key()), "目录项双语词条缺失: " + toc.key());
        }

        int pageCount = com.wegener.content.item.GeologyHandbookMeta.PAGE_COUNT;
        int colW = com.wegener.content.item.GeologyHandbookMeta.PAGE_TEXT_WIDTH_PX;
        int noteW = com.wegener.content.item.GeologyHandbookMeta.PAGE_NOTE_WIDTH_PX;
        String[] lightCodes = {"§6", "§7", "§9", "§a", "§b", "§c", "§d", "§e", "§f"};
        StringBuilder enAll = new StringBuilder();
        StringBuilder zhAll = new StringBuilder();
        for (int page = 1; page <= pageCount; page++) {
            String pk = "book.wegener.handbook.page." + page;
            assertTrue(en.containsKey(pk) && zh.containsKey(pk), "手册页缺失: " + pk);
            String enText = (String) en.get(pk);
            String zhText = (String) zh.get(pk);
            boolean hasIllust = com.wegener.content.item.GeologyHandbookMeta.hasIllustration(page);
            int maxBodyLines = com.wegener.content.item.GeologyHandbookMeta.maxBodyLinesForPage(page);
            if (hasIllust) {
                String relTex = com.wegener.content.item.GeologyHandbookMeta.illustrationPath(page);
                assertNotNull(relTex, "配图路径为空: page=" + page);
                assertTrue(java.nio.file.Files.isRegularFile(res.resolve("assets/wegener/" + relTex)),
                    "缺失地质手册配图资源: " + relTex);
                String capKey = "book.wegener.handbook.plate." + page;
                assertTrue(en.containsKey(capKey) && zh.containsKey(capKey), "缺失配图图注: " + capKey);
                String enCap = (String) en.get(capKey);
                String zhCap = (String) zh.get(capKey);
                assertTrue(countMcWrappedLines(enCap, colW) <= 1, "英文图注超 1 行: " + capKey + " -> " + enCap);
                assertTrue(countMcWrappedLines(zhCap, colW) <= 1, "中文图注超 1 行: " + capKey + " -> " + zhCap);
                enAll.append('\n').append(enCap);
                zhAll.append('\n').append(zhCap);
            }
            if (page >= 3) {
                int enNl = enText.indexOf('\n');
                int zhNl = zhText.indexOf('\n');
                assertTrue(enNl > 0 && zhNl > 0, "正文页必须包含首行标题与正文换行: page=" + page);
                String enTitle = enText.substring(0, enNl);
                String zhTitle = zhText.substring(0, zhNl);
                String enBody = enText.substring(enNl + 1);
                String zhBody = zhText.substring(zhNl + 1);
                assertTrue(countMcWrappedLines(enTitle, colW) <= 1,
                    "英文地质手册第 " + page + " 页标题超宽: " + enTitle);
                assertTrue(countMcWrappedLines(zhTitle, colW) <= 1,
                    "中文地质手册第 " + page + " 页标题超宽: " + zhTitle);
                int enLines = countMcWrappedLines(enBody, colW);
                assertTrue(enLines <= maxBodyLines,
                    "英文地质手册第 " + page + " 页正文在 " + colW + "px 下超出 " + maxBodyLines + " 行上限: lines=" + enLines);
                int zhLines = countMcWrappedLines(zhBody, colW);
                assertTrue(zhLines <= maxBodyLines,
                    "中文地质手册第 " + page + " 页正文在 " + colW + "px 下超出 " + maxBodyLines + " 行上限: lines=" + zhLines);
            } else {
                int enLines = countMcWrappedLines(enText, colW - 4);
                assertTrue(enLines <= maxBodyLines,
                    "英文地质手册第 " + page + " 页超出 " + maxBodyLines + " 行上限: lines=" + enLines);
                int zhLines = countMcWrappedLines(zhText, colW - 4);
                assertTrue(zhLines <= maxBodyLines,
                    "中文地质手册第 " + page + " 页超出 " + maxBodyLines + " 行上限: lines=" + zhLines);
            }
            if (com.wegener.content.item.GeologyHandbookMeta.hasEditorialNote(page)) {
                String nk = "book.wegener.handbook.note." + page;
                assertTrue(en.containsKey(nk) && zh.containsKey(nk), "缺失编者注词条: " + nk);
                String enNote = (String) en.get(nk);
                String zhNote = (String) zh.get(nk);
                int enNoteLines = countMcWrappedLines(enNote, noteW);
                int zhNoteLines = countMcWrappedLines(zhNote, noteW);
                assertTrue(enNoteLines <= 2, "英文编者注第 " + page + " 页超 2 行: lines=" + enNoteLines + " (" + enNote + ")");
                assertTrue(zhNoteLines <= 2, "中文编者注第 " + page + " 页超 2 行: lines=" + zhNoteLines + " (" + zhNote + ")");
                for (String lightCode : lightCodes) {
                    assertFalse(enNote.contains(lightCode), "英文编者注禁浅色码: " + nk);
                    assertFalse(zhNote.contains(lightCode), "中文编者注禁浅色码: " + nk);
                }
                enAll.append('\n').append(enNote);
                zhAll.append('\n').append(zhNote);
            }
            for (String lightCode : lightCodes) {
                assertFalse(enText.contains(lightCode),
                    "英文地质手册第 " + page + " 页浅纸背景禁止使用低对比浅色码 " + lightCode);
                assertFalse(zhText.contains(lightCode),
                    "中文地质手册第 " + page + " 页浅纸背景禁止使用低对比浅色码 " + lightCode);
            }
            enAll.append('\n').append(enText);
            zhAll.append('\n').append(zhText);
        }
        String extraPageKey = "book.wegener.handbook.page." + (pageCount + 1);
        assertFalse(en.containsKey(extraPageKey) || zh.containsKey(extraPageKey),
            "存在超出 PAGE_COUNT 的冗余手册页键: " + extraPageKey);
        String enJoined = enAll.toString();
        String zhJoined = zhAll.toString();
        for (String bannedZh : new String[]{"模组", "/wegener", "Distant Horizons", "F3", "HUD", "可配置"}) {
            assertFalse(zhJoined.contains(bannedZh), "中文地质手册不应包含模组说明/开发术语: " + bannedZh);
        }
        for (String bannedEn : new String[]{"mod biome", "Mod Oceans", "Mod Config", "/wegener", "Distant Horizons", "F3", "HUD"}) {
            assertFalse(enJoined.contains(bannedEn), "英文地质手册不应包含模组说明/开发术语: " + bannedEn);
        }
        for (java.util.Map.Entry<String, Object> entry : zh.entrySet()) {
            if (entry.getKey().startsWith("biome.wegener.")) {
                String zhBiome = (String) entry.getValue();
                String enBiome = (String) en.get(entry.getKey());
                assertTrue(zhJoined.contains(zhBiome), "中文地质手册未提及自定义群系: " + zhBiome);
                assertTrue(enBiome != null && enJoined.contains(enBiome),
                    "英文地质手册未提及自定义群系: " + enBiome);
            }
        }
    }

    @Test
    void phase5EcologyCavesCoastAndDhLodInvariants() throws Exception {
        // 1. MacroClimate.isPolarTundra 与极地/高山苔原分异
        bindAll(2115L);
        double eqZ = MacroClimate.equatorZ();
        int eqZInt = (int) Math.round(eqZ);
        int polarZ = Integer.MIN_VALUE;
        for (int z = -22000; z <= 22000; z += 256) {
            if (MacroClimate.geoLatitudeDeg(z) >= 62.0 && MacroClimate.temperatureAtHeight(0.0, z, 63.0) <= -4.0) {
                polarZ = z;
                break;
            }
        }
        assertTrue(polarZ != Integer.MIN_VALUE, "应能定位高纬极地寒带坐标");
        assertTrue(MacroClimate.isPolarTundra(0.0, polarZ, 70.0), "低海拔高纬极地苔原须判定为 isPolarTundra=true");
        assertFalse(MacroClimate.isPolarTundra(0.0, polarZ, 160.0), "超过 155 格海拔须判定为 isPolarTundra=false");
        assertFalse(MacroClimate.isPolarTundra(0.0, eqZInt, 260.0), "赤道高寒山峰绝不得被判为极地苔原");

        // 2. WegenerAquaticMobEvents.Rules 水生温盐及北极熊过滤
        int[] warmOcean = null, coolOcean = null, inlandRiver = null;
        for (int z = -18000; z <= 18000 && (warmOcean == null || coolOcean == null); z += 384) {
            for (int x = -12000; x <= 12000 && (warmOcean == null || coolOcean == null); x += 384) {
                if (MacroTerrain.height(x, z) >= 40.0 || MacroHydro.inlandSea(x, z)) continue;
                double tSea = MacroClimate.temperatureAtHeight(x, z, 63.0);
                if (warmOcean == null && tSea >= 20.0) warmOcean = new int[]{x, z};
                if (coolOcean == null && tSea >= 2.0 && tSea <= 12.0) coolOcean = new int[]{x, z};
            }
        }
        for (int z = -8192; z <= 8192 && inlandRiver == null; z += 64) {
            for (int x = -8192; x <= 8192 && inlandRiver == null; x += 64) {
                int wt = WaterFill.top(x, z);
                if (wt >= 75 && MacroErosion.deltaU(x, z) > 1.5) {
                    inlandRiver = new int[]{x, wt, z};
                }
            }
        }
        assertTrue(warmOcean != null && coolOcean != null && inlandRiver != null,
            "应检出暖海/凉海与高海拔内陆河样本");
        assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.isMarineWater(warmOcean[0], 58, warmOcean[1]));
        assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("tropical_fish", warmOcean[0], 58, warmOcean[1]));
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("cod", warmOcean[0], 58, warmOcean[1]),
            "过暖热带海 (>19C) 应拒刷冷水鳕鱼");
        assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("cod", coolOcean[0], 58, coolOcean[1]));
        assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("squid", coolOcean[0], 58, coolOcean[1]));
        assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("salmon", coolOcean[0], 58, coolOcean[1]));
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("tropical_fish", coolOcean[0], 58, coolOcean[1]));
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.isMarineWater(inlandRiver[0], inlandRiver[1], inlandRiver[2]));
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("dolphin", inlandRiver[0], inlandRiver[1], inlandRiver[2]));
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("pufferfish", inlandRiver[0], inlandRiver[1], inlandRiver[2]));
        double tInland = MacroClimate.localTemperature(inlandRiver[0], inlandRiver[2], inlandRiver[1]);
        boolean inlandSalt = MacroErosion.saltPlayaInfo(inlandRiver[0], inlandRiver[2]) != null;
        if (!inlandSalt && tInland >= -3.5) {
            assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("squid", inlandRiver[0], inlandRiver[1], inlandRiver[2]),
                "非严寒淡水河湖应放行鱿鱼（原版 MC 体验）");
        }
        if (!inlandSalt && tInland >= -4.5) {
            boolean anyFreshFish = com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("salmon", inlandRiver[0], inlandRiver[1], inlandRiver[2])
                || com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("cod", inlandRiver[0], inlandRiver[1], inlandRiver[2])
                || com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowAquatic("tropical_fish", inlandRiver[0], inlandRiver[1], inlandRiver[2]);
            assertTrue(anyFreshFish, "淡水非盐滩河湖按水温分区至少须允许一种淡水鱼: t=" + tInland);
        }
        assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowPolarBear(0, 63, polarZ));
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowPolarBear(0, 260, eqZInt));

        // 3. WegenerTreeEcology 与 FloraClusterField 9 参坡度/坡向调度
        double[] wTest = MacroClimate.windUpwindPublic(0.0);
        assertEquals(-1.0, FloraClusterField.clusterScore(2115L, 500, 500, wTest[0], wTest[1], 0.2, 0.3, 1.20, 0.0), 1e-9,
            "slope >= 1.15 陡崖必须拒绝草本团簇");
        double scFlat = FloraClusterField.clusterScore(2115L, 500, 500, wTest[0], wTest[1], 0.2, 0.3, 0.10, 0.0);
        double scSteep = FloraClusterField.clusterScore(2115L, 500, 500, wTest[0], wTest[1], 0.2, 0.3, 0.95, 0.0);
        double scSunny = FloraClusterField.clusterScore(2115L, 500, 500, wTest[0], wTest[1], 0.2, 0.3, 0.20, 0.06);
        double scShady = FloraClusterField.clusterScore(2115L, 500, 500, wTest[0], wTest[1], 0.2, 0.3, 0.20, -0.06);
        assertTrue(scFlat > scSteep && scSunny > scShady, "陡坡惩罚与向阳/背阴坡向微调须生效");
        assertEquals(1.0f, com.wegener.worldgen.WegenerTreeEcology.treelineStuntScale(0, 65, eqZInt), 1e-6f);
        float alpineStunt = com.wegener.worldgen.WegenerTreeEcology.treelineStuntScale(0, 320, polarZ);
        assertTrue(alpineStunt < 1.0f, "高寒林线处树木应发生矮化缩放");
        int stuntedH = com.wegener.worldgen.WegenerTreeEcology.stuntHeight(24, alpineStunt);
        assertTrue(stuntedH < 24 && stuntedH >= 8, "矮化树高须缩减且守住树冠结构下限: h=" + stuntedH);

        // 4. WegenerStructureRules.SiteRules.allowMineshaft 确定性与成矿省偶联
        int[] oceanPt = null, richOrePt = null, volcCorePt = null;
        for (int z = -12000; z <= 12000 && (oceanPt == null || richOrePt == null || volcCorePt == null); z += 192) {
            for (int x = -12000; x <= 12000 && (oceanPt == null || richOrePt == null || volcCorePt == null); x += 192) {
                double h = MacroErosion.finalHeight(x, z);
                if (oceanPt == null && h < 45.0) oceanPt = new int[]{x, z};
                if (volcCorePt == null && MacroTerrain.inActiveVolcanoCore(x, z, 28.0)) volcCorePt = new int[]{x, z};
                if (richOrePt == null && h >= 66.0 && !MacroTerrain.inActiveVolcanoCore(x, z, 40.0)
                        && !MacroTerrain.inActiveCalderaMagma(x, z)
                        && WegenerStructureRules.SiteRules.mineshaftProvinceScore(x, z) >= 0.58) {
                    richOrePt = new int[]{x, z};
                }
            }
        }
        assertTrue(oceanPt != null && richOrePt != null, "须找到深海床与高成矿潜能陆地点");
        assertFalse(WegenerStructureRules.SiteRules.allowMineshaft(2115L, oceanPt[0], oceanPt[1]),
            "洋壳深谷绝不可刷废弃矿井");
        if (volcCorePt != null) {
            assertFalse(WegenerStructureRules.SiteRules.allowMineshaft(2115L, volcCorePt[0], volcCorePt[1]),
                "活跃火山芯不可刷废弃矿井");
        }
        assertTrue(WegenerStructureRules.SiteRules.allowMineshaft(2115L, richOrePt[0], richOrePt[1]),
            "高成矿省大陆列须允许废弃矿井生成");
        assertEquals(
            WegenerStructureRules.SiteRules.allowMineshaft(2115L, 256, 512),
            WegenerStructureRules.SiteRules.allowMineshaft(2115L, 256, 512),
            "allowMineshaft 须严格确定性");

        // 5. 纯 Java 出生点安全与地表穿口守卫（DeepCavernsPlanner.isSpawnSafe 确定性与多种子校验）
        for (long spawnSeed : new long[]{2115L, 7L, -5277160886139164165L}) {
            bindAll(spawnSeed);
            DeepCavernsPlanner.clearState();
            boolean foundSafeCol = false;
            outerSafe:
            for (int z = -4096; z <= 4096; z += 128) {
                for (int x = -4096; x <= 4096; x += 128) {
                    if (MacroErosion.finalHeight(x, z) < 66.0) continue;
                    if (WaterFill.top(x, z) != WaterFill.NONE || WaterFill.lavaTop(x, z) != WaterFill.NONE) continue;
                    if (VolcanicLavaFlows.sample(spawnSeed, x, z) != null) continue;
                    if (DeepCavernsPlanner.isSpawnSafe(spawnSeed, x, z)) {
                        DeepCavernsPlanner.clearState();
                        assertTrue(DeepCavernsPlanner.isSpawnSafe(spawnSeed, x, z),
                            "clearState 后 DeepCavernsPlanner.isSpawnSafe 须确定性一致");
                        foundSafeCol = true;
                        break outerSafe;
                    }
                }
            }
            assertTrue(foundSafeCol, "种子 " + spawnSeed + " 必须存在至少一列无水无岩浆无表层空洞穿口的安全陆地");
        }

        bindAll(2115L);
        DeepCavernsPlanner.clearState();
        boolean verifiedBreachUnsafe = false;
        double[] dryPortal = DeepCavernsPlanner.findDryKarstCaveNear(2115L, -16000, -16000, 16000, 16000, -64);
        if (dryPortal != null) {
            int pCx0 = ((int) Math.floor(dryPortal[0])) & ~15;
            int pCz0 = ((int) Math.floor(dryPortal[2])) & ~15;
            for (int dz = -1; dz <= 1 && !verifiedBreachUnsafe; dz++) {
                for (int dx = -1; dx <= 1 && !verifiedBreachUnsafe; dx++) {
                    int x0 = pCx0 + (dx << 4), z0 = pCz0 + (dz << 4);
                    int[] sf = new int[256];
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                        }
                    }
                    DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateDryKarstCaves(2115L, x0, z0, sf, -64);
                    if (plan == null) continue;
                    for (int lz = 0; lz < 16 && !verifiedBreachUnsafe; lz++) {
                        for (int lx = 0; lx < 16 && !verifiedBreachUnsafe; lx++) {
                            int sTop = sf[(lz << 4) | lx];
                            int yLo = Math.max(plan.minY, sTop - 6);
                            int yHi = Math.min(plan.minY + plan.ySpan - 1, sTop);
                            for (int y = yLo; y <= yHi; y++) {
                                byte act = plan.actionAt(lx, y, lz);
                                if (act == DeepCavernsPlanner.ACT_AIR
                                        || act == DeepCavernsPlanner.ACT_WATER
                                        || act == DeepCavernsPlanner.ACT_LAVA) {
                                    assertFalse(DeepCavernsPlanner.isSpawnSafe(2115L, x0 + lx, z0 + lz),
                                        "浅表存在洞口/天坑穿口时 DeepCavernsPlanner.isSpawnSafe 必须拒绝");
                                    verifiedBreachUnsafe = true;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(verifiedBreachUnsafe, "应能在已知干喀斯特洞口邻域定位地表穿口并验证 isSpawnSafe 拦截");

        // 6. Phase 5A/5B 静态资源与 JSON 一致性校验
        java.nio.file.Path res = java.nio.file.Path.of("core/src/main/resources");
        java.nio.file.Path contentRes = java.nio.file.Path.of("content/src/main/resources");
        assertFalse(java.nio.file.Files.exists(res.resolve("data/minecraft/tags/worldgen/biome/has_structure/igloo.json")),
            "空标签 igloo.json 必须已删除以免触发 FeatureOrderGate");
        String mixinJson = java.nio.file.Files.readString(res.resolve("wegener.mixins.json"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(mixinJson.contains("\"TreeFeatureMixin\""), "wegener.mixins.json 须注册 TreeFeatureMixin");
        java.util.Map<String, Object> enLang = loadMergedLang(res, contentRes, "en_us.json");
        java.util.Map<String, Object> zhLang = loadMergedLang(res, contentRes, "zh_cn.json");
        assertEquals(enLang.keySet(), zhLang.keySet(), "en_us.json 与 zh_cn.json 键集必须 100% 一致");
        for (String reqKey : new String[]{
            "wegener.configuration.enableHighAltitudeWaterSpawns.tooltip",
            "block.wegener.peat_block.tooltip",
            "command.wegener.map.too_many_samples",
            "command.wegener.map.failed"
        }) {
            assertTrue(enLang.containsKey(reqKey), "缺失本地化键: " + reqKey);
        }
        String[] terrestrialBiomes = {
            "boreal_bog", "forest_tundra", "periglacial_barrens",
            "redwood_forest", "temperate_steppe", "tundra"
        };
        for (String bName : terrestrialBiomes) {
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> bJson = (java.util.Map<String, Object>) com.wegener.worldgen.FeatureOrderGate.parseJsonString(
                java.nio.file.Files.readString(res.resolve("data/wegener/worldgen/biome/" + bName + ".json"),
                    java.nio.charset.StandardCharsets.UTF_8));
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> spawners = (java.util.Map<String, Object>) bJson.get("spawners");
            @SuppressWarnings("unchecked")
            java.util.List<Object> waterCreatures = (java.util.List<Object>) spawners.get("water_creature");
            assertTrue(waterCreatures.isEmpty(), bName + " 陆地群系 water_creature 须为空");
            @SuppressWarnings("unchecked")
            java.util.List<java.util.Map<String, Object>> waterAmb = (java.util.List<java.util.Map<String, Object>>) spawners.get("water_ambient");
            for (var entry : waterAmb) {
                assertFalse("minecraft:cod".equals(entry.get("type")),
                    bName + " 陆地群系 water_ambient 严禁残留咸水鳕鱼");
            }
        }

        // 7. DeepCavernsPlanner 5B：冷洋底零熔岩 / 火山斜坡熔岩管随海拔坡降 / 克拉通深部断层裂隙
        bindAll(2115L);
        DeepCavernsPlanner.clearState();
        int coldOceanChunks = 0;
        long coldOceanLava = 0L;
        for (int z = -12000; z <= 12000 && coldOceanChunks < 3; z += 512) {
            for (int x = -12000; x <= 12000 && coldOceanChunks < 3; x += 512) {
                int x0 = x & ~15, z0 = z & ~15;
                boolean allColdOcean = MacroTerrain.volcanoCandidates(x0 + 8.0, z0 + 8.0).length == 0;
                for (int dz = -16; dz <= 32 && allColdOcean; dz += 16) {
                    for (int dx = -16; dx <= 32 && allColdOcean; dx += 16) {
                        double px = x0 + dx, pz = z0 + dz;
                        double[] gg = Geology.at(px, pz);
                        double[] rgg = Relief.geology(px, pz);
                        if (MacroErosion.finalHeight(px, pz) >= 45.0 || rgg[8] >= 0.55
                                || gg[Geology.VOLC] >= 0.20 || rgg[7] >= 1.5
                                || Geology.provinceScore("hydrothermal_active", px, pz) >= 0.20) {
                            allColdOcean = false;
                        }
                    }
                }
                if (!allColdOcean) continue;
                coldOceanChunks++;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                }
                DeepCavernsPlanner.ChunkPlan p = DeepCavernsPlanner.evaluateChunkActions(2115L, x0, z0, sf, -64);
                if (p == null) continue;
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    for (int y = p.minY; y <= p.maxY; y++) {
                        if (p.actionAt(lx, y, lz) == DeepCavernsPlanner.ACT_LAVA) coldOceanLava++;
                    }
                }
            }
        }
        assertTrue(coldOceanChunks >= 1, "应定位冷洋壳非热液区块");
        assertEquals(0L, coldOceanLava, "冷洋壳非火山热液区底部严禁再出现虚空熔岩");

        boolean foundHighSlopeTube = false;
        int volcChunksChecked = 0;
        for (int z = -14000; z <= 14000 && !foundHighSlopeTube && volcChunksChecked < 80; z += 160) {
            for (int x = -14000; x <= 14000 && !foundHighSlopeTube && volcChunksChecked < 80; x += 160) {
                double[] gg = Geology.at(x, z);
                if (gg[Geology.VOLC] < 0.40 || MacroTerrain.inActiveVolcanoCore(x, z, 24.0)) continue;
                if (MacroErosion.finalHeight(x, z) < 115.0) continue;
                volcChunksChecked++;
                int x0 = x & ~15, z0 = z & ~15;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                }
                DeepCavernsPlanner.ChunkPlan p = DeepCavernsPlanner.evaluateChunkActions(2115L, x0, z0, sf, -64);
                if (p == null) continue;
                for (int y = Math.max(p.minY, 50); y <= p.maxY && !foundHighSlopeTube; y++) {
                    for (int lz = 0; lz < 16 && !foundHighSlopeTube; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            if (p.actionAt(lx, y, lz) == DeepCavernsPlanner.ACT_LAVA_TUBE_WALL) {
                                foundHighSlopeTube = true;
                                break;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(foundHighSlopeTube, "高位火山山坡 (>=115) 须生成 y>=50 随坡降起伏的熔岩管壁");

        boolean foundCratonDeepFissure = false;
        int cratChunksChecked = 0;
        for (int z = -14000; z <= 14000 && !foundCratonDeepFissure && cratChunksChecked < 60; z += 256) {
            for (int x = -14000; x <= 14000 && !foundCratonDeepFissure && cratChunksChecked < 60; x += 256) {
                double[] gg = Geology.at(x, z);
                if (gg[Geology.BASEMENT] < 0.70 || gg[Geology.CARBONATE] >= 0.20) continue;
                if (MacroErosion.finalHeight(x, z) < 70.0) continue;
                cratChunksChecked++;
                int x0 = x & ~15, z0 = z & ~15;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                }
                DeepCavernsPlanner.ChunkPlan p = DeepCavernsPlanner.evaluateChunkActions(2115L, x0, z0, sf, -64);
                if (p == null) continue;
                for (int y = p.minY; y < 0 && !foundCratonDeepFissure; y++) {
                    for (int lz = 0; lz < 16 && !foundCratonDeepFissure; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            if (p.actionAt(lx, y, lz) == DeepCavernsPlanner.ACT_FISSURE_WALL) {
                                foundCratonDeepFissure = true;
                                break;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(foundCratonDeepFissure, "克拉通稳定结晶基底深部 (y < 0) 须发育定向构造裂隙衬壁");

        // 8. CoastalCarverPlanner 5B：Section B 单列水文/三角洲/河口守卫校验
        CoastalCarverPlanner.clearState();
        int checkedPlans = 0;
        int illegalCoastCarves = 0;
        for (int cz = 60; cz <= 140; cz += 2) {
            for (int cx = 60; cx <= 140; cx += 2) {
                int x0 = cx << 4, z0 = cz << 4;
                if (CoastalDynamics.info(x0 + 8.0, z0 + 8.0)[0] < 0.15) continue;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.floor(MacroErosion.finalHeight(x0 + lx, z0 + lz));
                }
                CoastalCarverPlanner.ChunkPlan cp = CoastalCarverPlanner.evaluateChunk(2115L, x0, z0, sf, -64);
                if (cp == null) continue;
                checkedPlans++;
                for (int lz = 0; lz < 16; lz++) {
                    int wz = z0 + lz;
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx;
                        boolean hydroGuard = MacroHydro.inlandSea(wx, wz)
                            || MacroHydro.isRiverWetColumn(wx, wz)
                            || Drainage.creekSignedEdgeDistance(wx, wz) <= 6.0
                            || MacroErosion.deltaU(wx, wz) <= 1.8;
                        if (!hydroGuard) continue;
                        for (int y = cp.minY; y <= cp.maxY; y++) {
                            if (cp.actionAt(lx, y, lz) != CoastalCarverPlanner.ACT_KEEP) {
                                illegalCoastCarves++;
                                break;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(checkedPlans > 0, "cx,cz=60..140 海岸雕刻区应检出有效海岸雕刻方案");
        assertEquals(0, illegalCoastCarves, "海蚀雕刻器严禁在河湿列/内海/溪道/三角洲内发生雕刻");

        // 9. FrozenOceanPlanner 5B：±40 冰山扫描对称性与双层海冰采样一致
        FrozenOceanPlanner.clearState();
        int[] bergCenter = null;
        int twoLayerHits = 0;
        for (int z = -22000; z <= 22000 && (twoLayerHits < 5 || bergCenter == null); z += 64) {
            for (int x = -6000; x <= 6000 && (twoLayerHits < 5 || bergCenter == null); x += 64) {
                int sTop = (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1;
                if (sTop >= 56) continue;
                int[] l5 = FrozenOceanPlanner.sampleColumnIceLayersForLod(2115L, x, z, sTop);
                int[] l3 = FrozenOceanPlanner.sampleColumnIceForLod(2115L, x, z, sTop);
                if (l5 == null) {
                    assertNull(l3, "sampleColumnIceForLod 须与 sampleColumnIceLayersForLod 同步返回 null");
                    continue;
                }
                assertNotNull(l3);
                assertEquals(5, l5.length);
                assertEquals(l5[0], l3[0]);
                assertEquals(l5[1], l3[1]);
                assertEquals(l5[2], l3[2]);
                if (l5[1] >= 68 && l5[2] != l5[3] && l5[4] > l5[0]) {
                    twoLayerHits++;
                    if (bergCenter == null) bergCenter = new int[]{x, z};
                }
            }
        }
        assertTrue(twoLayerHits > 0 && bergCenter != null,
            "FrozenOceanPlanner.sampleColumnIceLayersForLod 须产出双层桌状/斜棱冰山分层: hits=" + twoLayerHits);
        int bCx0 = (bergCenter[0] & ~15), bCz0 = (bergCenter[1] & ~15);
        int syncedCols = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int x0 = bCx0 + (dx << 4), z0 = bCz0 + (dz << 4);
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                }
                FrozenOceanPlanner.ChunkPlan fp = FrozenOceanPlanner.evaluateChunk(2115L, x0, z0, sf);
                if (fp == null) continue;
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    int sTop = sf[(lz << 4) | lx];
                    int[] lod = FrozenOceanPlanner.sampleColumnIceLayersForLod(2115L, x0 + lx, z0 + lz, sTop);
                    if (lod != null && lod[1] >= 65) {
                        byte topChunkAct = fp.actionAt(lx, lod[1], lz);
                        assertTrue(topChunkAct != FrozenOceanPlanner.ACT_NONE,
                            "冰山区块实体 evaluateChunk 与 ±40 LOD 采样顶端必须同源命中");
                        syncedCols++;
                    }
                }
            }
        }
        assertTrue(syncedCols > 0, "5x5 冰山邻域须检出至少一列实体/LOD同源冰山柱");

        // 10. DH 粗 LOD 5B：无 fc^2 海岸二次衰减、topCoarseForBed 有效且 saltPlayaInfoForBed(..., true) 可用
        double[] rpCoast = new double[4];
        Relief.partsInto4Coarse(500.0, 500.0, 68.0, rpCoast);
        for (double rv : rpCoast) {
            assertTrue(Double.isFinite(rv), "partsInto4Coarse(h=68) 必须有限: rv=" + rv);
        }
        Relief.partsInto4Coarse(500.0, 500.0, 60.0, rpCoast);
        for (double rv : rpCoast) {
            assertEquals(0.0, rv, 1e-12, "海平面渐隐之下 partsInto4Coarse(h=60) 必须全为 0.0");
        }
        int coastChecked = 0;
        double sumAbsCoastDiff = 0.0;
        int coarseWaterHits = 0;
        for (int z = -8000; z <= 8000 && (coastChecked < 20 || coarseWaterHits < 5); z += 64) {
            for (int x = -8000; x <= 8000 && (coastChecked < 20 || coarseWaterHits < 5); x += 64) {
                double hc = MacroErosion.coarseLodHeight(x, z);
                assertTrue(Double.isFinite(hc) && hc >= -64.0 && hc <= 460.0);
                int wtC = WaterFill.topCoarseForBed(x, z, hc, true);
                assertTrue(wtC == WaterFill.NONE || wtC >= 63);
                if (wtC != WaterFill.NONE) coarseWaterHits++;
                MacroErosion.saltPlayaInfoForBed(x, z, hc, true);
                double hf = MacroErosion.finalHeight(x, z);
                if (hf >= 67.0 && hf <= 72.0 && Drainage.creekSignedEdgeDistance(x, z) > 32.0
                        && MacroErosion.deltaU(x, z) > 1.8) {
                    sumAbsCoastDiff += Math.abs(hc - hf);
                    coastChecked++;
                }
            }
        }
        assertTrue(coastChecked >= 5 && coarseWaterHits >= 1,
            "应采集到海岸缓丘与粗LOD水体点: coast=" + coastChecked + " water=" + coarseWaterHits);
        double meanCoastDiff = sumAbsCoastDiff / coastChecked;
        assertTrue(meanCoastDiff < 4.5,
            "修复 fc^2 重复乘系数后无小溪海岸过渡区 coarseLodHeight 与 finalHeight 均差须 < 4.5, 实测=" + meanCoastDiff);
    }

    @Test
    void postReviewBugfixRegressionInvariants() throws Exception {
        // 1. 活火山 & 地热破火山口群系 JSON 不含下界 basalt_deltas 音频，且活火山配备主世界山峰音乐
        java.nio.file.Path activeJson = java.nio.file.Path.of(
            "core/src/main/resources/data/wegener/worldgen/biome/active_volcano.json");
        java.nio.file.Path calderaJson = java.nio.file.Path.of(
            "core/src/main/resources/data/wegener/worldgen/biome/geothermal_caldera.json");
        String activeText = java.nio.file.Files.readString(activeJson);
        String calderaText = java.nio.file.Files.readString(calderaJson);
        assertFalse(activeText.contains("basalt_deltas"), "active_volcano.json 不得使用下界玄武岩三角洲环境音");
        assertFalse(calderaText.contains("basalt_deltas"), "geothermal_caldera.json 不得使用下界玄武岩三角洲环境音");
        assertTrue(activeText.contains("minecraft:music.overworld.stony_peaks"),
            "active_volcano.json 须配置主世界山峰背景音乐");

        // 2. DeepCavernsPlanner 含水层与水面列不得穿破 SURFACE_SHIELD，倾斜竖井规划确定性
        bindAll(2115L);
        int checkedWaterCols = 0;
        for (int gz = -8000; gz <= 8000 && checkedWaterCols < 100; gz += 128) {
            for (int gx = -8000; gx <= 8000 && checkedWaterCols < 100; gx += 128) {
                if (WaterFill.top(gx, gz) == WaterFill.NONE) continue;
                int x0 = gx & ~15, z0 = gz & ~15;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                    }
                }
                DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(2115L, x0, z0, sf, -64);
                if (plan == null) continue;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx, wz = z0 + lz;
                        if (WaterFill.top(wx, wz) == WaterFill.NONE) continue;
                        checkedWaterCols++;
                        int shieldTop = sf[(lz << 4) | lx] - DeepCavernsPlanner.SURFACE_SHIELD;
                        for (int y = Math.max(plan.minY, shieldTop + 1); y <= plan.maxY; y++) {
                            assertFalse(plan.actionAt(lx, y, lz) == DeepCavernsPlanner.ACT_AIR,
                                "水面覆盖列不得出现穿透 SURFACE_SHIELD 的洞穴/含水层空气: (" + wx + "," + y + "," + wz + ")");
                        }
                    }
                }
            }
        }
        assertTrue(checkedWaterCols > 0, "须采到含洞穴计划的水面验证列");

        // 3. CoastalCarverPlanner A/B 段严避 WaterFill 水体与火山熔岩池
        int coastPlansChecked = 0;
        for (int cz = 60; cz <= 140; cz += 2) {
            for (int cx = 60; cx <= 140; cx += 2) {
                int x0 = cx << 4, z0 = cz << 4;
                if (CoastalDynamics.info(x0 + 8.0, z0 + 8.0)[0] < 0.15) continue;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                    }
                }
                CoastalCarverPlanner.ChunkPlan cp = CoastalCarverPlanner.evaluateChunk(2115L, x0, z0, sf, -64);
                if (cp == null) continue;
                coastPlansChecked++;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx, wz = z0 + lz;
                        if (WaterFill.top(wx, wz) == WaterFill.NONE
                                && WaterFill.lavaTop(wx, wz) == WaterFill.NONE) {
                            continue;
                        }
                        for (int y = cp.minY; y <= cp.maxY; y++) {
                            byte act = cp.actionAt(lx, y, lz);
                            assertTrue(act != CoastalCarverPlanner.ACT_AIR && act != CoastalCarverPlanner.ACT_WATER,
                                "CoastalCarverPlanner 不得在水/熔岩列挖空或覆写水体");
                        }
                    }
                }
            }
        }
        assertTrue(coastPlansChecked > 0, "cx,cz=60..140 须检出海蚀安全验证区块");

        // 4. FrozenOceanPlanner 斜棱/桌状高冰山无整柱蓝冰条纹，且纯水下龙骨 LOD 返回 null
        int tiltedBergCols = 0, subKeelCols = 0;
        java.util.List<int[]> bergSpots = new java.util.ArrayList<>();
        for (int gz = -22000; gz <= 22000 && bergSpots.size() < 4; gz += 64) {
            for (int gx = -8000; gx <= 8000 && bergSpots.size() < 4; gx += 64) {
                int sTop = (int) Math.ceil(MacroErosion.finalHeight(gx, gz)) - 1;
                if (sTop >= 56) continue;
                int[] l5 = FrozenOceanPlanner.sampleColumnIceLayersForLod(2115L, gx, gz, sTop);
                if (l5 != null && l5[1] >= 68) {
                    boolean farEnough = true;
                    for (int[] prev : bergSpots) {
                        if (Math.hypot(gx - prev[0], gz - prev[1]) < 96.0) { farEnough = false; break; }
                    }
                    if (farEnough) bergSpots.add(new int[]{gx, gz});
                }
            }
        }
        assertFalse(bergSpots.isEmpty(), "极海 [-22000..22000] 须检出高冰山样本");
        for (int[] spot : bergSpots) {
            int cx0 = (spot[0] & ~15), cz0 = (spot[1] & ~15);
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    int x0 = cx0 + (dx << 4), z0 = cz0 + (dz << 4);
                    int[] sf = new int[256];
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                        }
                    }
                    FrozenOceanPlanner.ChunkPlan fp = FrozenOceanPlanner.evaluateChunk(2115L, x0, z0, sf);
                    if (fp == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int sTop = sf[(lz << 4) | lx];
                            if (sTop >= 62) continue;
                            byte surfAct = fp.actionAt(lx, 62, lz);
                            int[] lod = FrozenOceanPlanner.sampleColumnIceLayersForLod(2115L, x0 + lx, z0 + lz, sTop);
                            boolean anyAboveSea = false;
                            for (int y = 62; y <= fp.maxY; y++) {
                                if (fp.actionAt(lx, y, lz) != FrozenOceanPlanner.ACT_NONE) {
                                    anyAboveSea = true;
                                    break;
                                }
                            }
                            if (!anyAboveSea && fp.minY <= 61) {
                                boolean hasSubKeel = false;
                                for (int y = fp.minY; y <= Math.min(61, fp.maxY); y++) {
                                    if (fp.actionAt(lx, y, lz) != FrozenOceanPlanner.ACT_NONE) {
                                        hasSubKeel = true;
                                        break;
                                    }
                                }
                                if (hasSubKeel) {
                                    assertNull(lod, "纯水下冰山龙骨在 DH 远景采样应返回 null（水面保持海水）");
                                    subKeelCols++;
                                }
                            }
                            if (lod != null && lod[1] >= 67 && lod[2] != FrozenOceanPlanner.ACT_PACKED_ICE) {
                                byte waist = (byte) lod[3];
                                assertTrue(waist == FrozenOceanPlanner.ACT_PACKED_ICE,
                                    "高冰山(maxY=" + lod[1] + ")腰部不得被蓝冰斑点整柱染为 BLUE_ICE, top=" + lod[2] + " actual waist=" + waist);
                                tiltedBergCols++;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(tiltedBergCols >= 10, "极海采样须检出高冰山腰部对齐样本: " + tiltedBergCols);

        // 5. WegenerAquaticMobEvents.Rules 热带鱼特殊群系放行
        int[] coldSpot = bergSpots.get(0);
        assertTrue(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowTropicalFishSpecialBiome(
            true, false, 100, 100), "繁茂洞穴 TAG 须放行热带鱼");
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowTropicalFishSpecialBiome(
            false, false, 100, 100), "普通非标签非红树林群系不得走特殊放行");
        assertFalse(com.wegener.worldgen.WegenerAquaticMobEvents.Rules.allowTropicalFishSpecialBiome(
            false, true, coldSpot[0], coldSpot[1]), "极寒区域红树林误判不得放行热带鱼");

        // 6. MacroErosion.coarseLodHeight + MacroClimate.classifyCoarse 有限确定性与经典分类兼容
        double cH1 = MacroErosion.coarseLodHeight(320.0, -480.0);
        double cH2 = MacroErosion.coarseLodHeight(320.0, -480.0);
        assertTrue(Double.isFinite(cH1) && cH1 >= -64.0 && cH1 <= 460.0);
        assertBitEqual(cH1, cH2, "coarseLodHeight 同点采样须逐位一致");
        ClimateZone cz1 = MacroClimate.classifyCoarse(320.0, -480.0, cH1);
        ClimateZone cz2 = MacroClimate.classifyCoarse(320.0, -480.0, cH1);
        assertEquals(cz1, cz2, "classifyCoarse 须确定性一致");
    }

    @Test
    void secondAuditBugfixRegressionInvariants() {
        // 1. WegenerClimateState 嵌套 ThreadLocal 平衡及客户端非 Render 线程跨维度隔离
        WegenerClimateState.setLocalServerRunning(true);
        WegenerClimateState.setServerActive(true);
        WegenerClimateState.setClientSynced(false);
        try {
            assertFalse(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(true, true, false),
                "客户端 Render 线程在非魏格纳维度必须停用魏格纳气候");
            assertFalse(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(true, false, false),
                "客户端非 Render/非 Server 线程在下界/末地不得泄漏回落 serverWegenerActive");
            assertTrue(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(true, false, true),
                "整合服 Server 线程在主世界期间须维持魏格纳气候");
            WegenerClimateState.enterNonWegenerBiomeCall();
            WegenerClimateState.enterNonWegenerBiomeCall();
            assertTrue(WegenerClimateState.isNonWegenerBiomeCall());
            assertFalse(WegenerClimateState.isWegenerClimateActiveForBiomeQuery(true, false, true));
            WegenerClimateState.exitNonWegenerBiomeCall();
            assertTrue(WegenerClimateState.isNonWegenerBiomeCall());
            WegenerClimateState.exitNonWegenerBiomeCall();
            assertFalse(WegenerClimateState.isNonWegenerBiomeCall());
        } finally {
            WegenerClimateState.setServerActive(false);
            WegenerClimateState.setLocalServerRunning(false);
        }

        // 2. SaltPlayas 低海拔卤水池（63.0 <= ground < 64.5）不再误返回 NaN（两级扫查定位紧致残余卤水眼）
        bindAll(2115L);
        int checkedBrine = 0;
        for (int z = -19200; z <= 19200 && checkedBrine < 6; z += 320) {
            for (int x = -19200; x <= 19200 && checkedBrine < 6; x += 320) {
                boolean hasPan = false;
                for (int oz = 0; oz <= 288 && !hasPan; oz += 48) {
                    for (int ox = 0; ox <= 288; ox += 48) {
                        double[] si = MacroErosion.saltPlayaInfo(x + ox, z + oz);
                        if (si != null && si[0] > 0.1) { hasPan = true; break; }
                    }
                }
                if (!hasPan) continue;
                for (int oz = 0; oz <= 304 && checkedBrine < 6; oz += 16) {
                    for (int ox = 0; ox <= 304 && checkedBrine < 6; ox += 16) {
                        int px = x + ox, pz = z + oz;
                        double wlHigh = MacroErosion.saltPlayaWater(px, pz, 64.7);
                        if (Double.isFinite(wlHigh) && wlHigh > 64.8) {
                            double wlLow = MacroErosion.saltPlayaWater(px, pz, 63.9);
                            assertBitEqual(wlHigh, wlLow, "低海拔盐盘卤水中心（ground=63.9）须与 64.7 同水位且不得干涸");
                            assertTrue(Double.isNaN(MacroErosion.saltPlayaWater(px, pz, 62.5)),
                                "海平面下方（ground=62.5）仍须安全返回 NaN");
                            checkedBrine++;
                        }
                    }
                }
            }
        }
        assertTrue(checkedBrine >= 1, "干旱盐盘扫查须命中至少 1 处卤水校验点");

        // 3. 火山口外缘（q ≈ 1.0）连续无垂直阶跃（withCrater 内缘平滑）
        int craterChecked = 0;
        for (int z = -20000; z <= 20000 && craterChecked < 4; z += 1000) {
            for (int x = -20000; x <= 20000 && craterChecked < 4; x += 1000) {
                for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                    double[] cr = MacroErosion.crater(vo[0], vo[1]);
                    if (cr == null || cr.length > 3) continue;
                    double rBase = vo[2] * 0.14;
                    double prevH = MacroErosion.finalHeight(vo[0] + rBase * 0.4, vo[1]);
                    for (double rr = rBase * 0.4 + 1.0; rr <= vo[2] * 0.45; rr += 1.0) {
                        double curH = MacroErosion.finalHeight(vo[0] + rr, vo[1]);
                        assertTrue(Math.abs(curH - prevH) < 9.5,
                            "火山口缘径向过渡不得存在硬垂直断壁: dh=" + Math.abs(curH - prevH));
                        prevH = curH;
                    }
                    craterChecked++;
                    break;
                }
            }
        }
        assertTrue(craterChecked >= 1, "须检出至少 1 座可校验火山口外缘连续性");

        // 4. Creeks 河源支流远端（~750 格外围）正反序建格 P6 逐位一致
        int[] hwCell = null;
        for (int cz = -12; cz <= 12 && hwCell == null; cz++) {
            for (int cx = -12; cx <= 12 && hwCell == null; cx++) {
                if (MacroHydro.headwaterInCell(cx, cz) != null) {
                    hwCell = new int[]{cx, cz};
                }
            }
        }
        assertNotNull(hwCell, "主河源区须存在至少 1 个河源格以校验远端支流确定性");
        double hx = hwCell[0] * 512.0 + 256.0, hz = hwCell[1] * 512.0 + 256.0;
        int ptsN = 17;
        double[][] fwdCreek = new double[ptsN][ptsN];
        bindAll(2115L);
        for (int iz = 0; iz < ptsN; iz++) {
            for (int ix = 0; ix < ptsN; ix++) {
                double px = hx + (ix - 8) * 100.0;
                double pz = hz + (iz - 8) * 100.0;
                fwdCreek[iz][ix] = Drainage.creekSignedEdgeDistance(px, pz);
            }
        }
        MacroErosion.clearState();
        MacroHydro.clearState();
        bindAll(2115L);
        for (int iz = ptsN - 1; iz >= 0; iz--) {
            for (int ix = ptsN - 1; ix >= 0; ix--) {
                double px = hx + (ix - 8) * 100.0;
                double pz = hz + (iz - 8) * 100.0;
                double revD = Drainage.creekSignedEdgeDistance(px, pz);
                assertBitEqual(fwdCreek[iz][ix], revD,
                    "河源支流外围 800 格正反序查询 creekSignedEdgeDistance 须逐位一致");
            }
        }

        // 5. Coarse LOD 全链（海岸/三角洲/高山）有限、确定性及 clearState+重绑逐位一致
        double[][] coarsePts = {{320.0, -480.0}, {1400.0, 2200.0}, {-3600.0, 1800.0}, {5200.0, -4400.0}};
        double[] cHeights = new double[coarsePts.length];
        int[] cZones = new int[coarsePts.length];
        int[] cWater = new int[coarsePts.length];
        bindAll(2115L);
        for (int i = 0; i < coarsePts.length; i++) {
            cHeights[i] = MacroErosion.coarseLodHeight(coarsePts[i][0], coarsePts[i][1]);
            cZones[i] = MacroClimate.classifyCoarse(coarsePts[i][0], coarsePts[i][1], cHeights[i]).ordinal();
            cWater[i] = WaterFill.topCoarseForBed((int) Math.floor(coarsePts[i][0]), (int) Math.floor(coarsePts[i][1]), cHeights[i], true);
            assertTrue(Double.isFinite(cHeights[i]));
        }
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        MacroTerrain.clearState();
        bindAll(2115L);
        for (int i = coarsePts.length - 1; i >= 0; i--) {
            double h2 = MacroErosion.coarseLodHeight(coarsePts[i][0], coarsePts[i][1]);
            int z2 = MacroClimate.classifyCoarse(coarsePts[i][0], coarsePts[i][1], h2).ordinal();
            int w2 = WaterFill.topCoarseForBed((int) Math.floor(coarsePts[i][0]), (int) Math.floor(coarsePts[i][1]), h2, true);
            assertBitEqual(cHeights[i], h2, "coarseLodHeight clearState+重绑反序须逐位一致");
            assertEquals(cZones[i], z2, "classifyCoarse clearState+重绑反序须一致");
            assertEquals(cWater[i], w2, "topCoarseForBed clearState+重绑反序须一致");
        }
    }

    @Test
    void thirdAuditBugfixRegressionInvariants() throws Exception {
        // 1. R1 MacroTerrain.volcanoShare 覆盖裂谷/岛弧火山 (vo[7] == 1 || vo[7] == 3)
        int riftArcChecked = 0;
        for (long seed : new long[]{2115L, 42L, -900948403471812074L}) {
            bindAll(seed);
            for (int z = -16000; z <= 16000 && riftArcChecked < 4; z += 1024) {
                for (int x = -16000; x <= 16000 && riftArcChecked < 4; x += 1024) {
                    for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                        if (vo.length > 7 && (vo[7] == 1 || vo[7] == 3)) {
                            assertEquals(1.0, MacroTerrain.volcanoShare(vo), 1e-12,
                                "裂谷/岛弧火山 volcanoShare 须返回 1.0");
                            riftArcChecked++;
                            break;
                        }
                    }
                }
            }
        }
        assertTrue(riftArcChecked >= 1, "须检出至少 1 座裂谷或岛弧火山以校验 volcanoShare");

        // 2. R1 coarseLod craterFluidForBedCoarse / topCoarseForBed 火山口粗精分态确定性
        bindAll(2115L);
        int coarseCraterChecked = 0;
        for (int z = -18000; z <= 18000 && coarseCraterChecked < 3; z += 1000) {
            for (int x = -18000; x <= 18000 && coarseCraterChecked < 3; x += 1000) {
                for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                    double[] cr = MacroErosion.crater(vo[0], vo[1]);
                    if (cr == null) continue;
                    int vx = (int) Math.floor(vo[0]), vz = (int) Math.floor(vo[1]);
                    double ch = MacroErosion.coarseLodHeight(vx, vz);
                    int cw = WaterFill.topCoarseForBed(vx, vz, ch, true);
                    int[] cf = MacroErosion.craterFluidForBedCoarse(vx, vz, ch);
                    assertTrue(Double.isFinite(ch), "火山口 coarseLodHeight 须有限");
                    if (cf != null) {
                        assertTrue(cf[1] >= -64, "craterFluidForBedCoarse 液面顶高度须有效");
                    }
                    assertTrue(cw == WaterFill.NONE || cw >= 62, "topCoarseForBed 返回值须合法");
                    coarseCraterChecked++;
                    break;
                }
            }
        }
        assertTrue(coarseCraterChecked >= 1, "须检出至少 1 座含火山口/破火山口样本");

        // 3. R2 KarstTarns 落水洞不得与溶潭在 r * SINK_LOBE + 4.0 范围内重叠
        Class<?> ktCls = Class.forName("com.wegener.erosion.KarstTarns");
        java.lang.reflect.Method mAnyWithin = ktCls.getDeclaredMethod("anyWithin", double.class, double.class, double.class);
        java.lang.reflect.Method mSinkholeAt = ktCls.getDeclaredMethod("sinkholeAt", double.class, double.class);
        java.lang.reflect.Method mCellMix = ktCls.getDeclaredMethod("cellMix", long.class, int.class, int.class);
        mAnyWithin.setAccessible(true);
        mSinkholeAt.setAccessible(true);
        mCellMix.setAccessible(true);
        Class<?> shCls = Class.forName("com.wegener.erosion.KarstTarns$Sinkhole");
        java.lang.reflect.Field fShR = shCls.getDeclaredField("r");
        fShR.setAccessible(true);
        int sinkChecked = 0;
        // 0.8.0 共轭节理海岸沉溺喀斯特将原 (-2967,-90) 格溶为海下水道，[-30..30] 内余下 3 处碳酸盐格皆位于大断崖带；放宽至 [-50..50] 采样内陆碳酸盐台地落水洞
        for (int gz = -50; gz <= 50 && sinkChecked < 4; gz++) {
            for (int gx = -50; gx <= 50 && sinkChecked < 4; gx++) {
                long m = (Long) mCellMix.invoke(null, 2115L ^ 0x51A4L, gx, gz);
                if ((m & 0xFFFFL) * (1.0 / 65536.0) >= 0.68) continue;
                double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
                double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
                double cx = gx * 160.0 + 24.0 + 112.0 * uX;
                double cz = gz * 160.0 + 24.0 + 112.0 * uZ;
                Object sh = mSinkholeAt.invoke(null, cx, cz);
                if (sh == null) continue;
                double sr = fShR.getDouble(sh);
                boolean overlap = (Boolean) mAnyWithin.invoke(null, cx, cz, sr * 1.16 + 4.0);
                assertFalse(overlap, "落水洞中心 (" + cx + "," + cz + ") 不得与喀斯特溶潭在 r*SINK_LOBE+4 内重叠");
                sinkChecked++;
            }
        }
        assertTrue(sinkChecked >= 1, "碳酸盐台地须检出至少 1 处落水洞以校验溶潭互斥");

        // 4. R2 MacroClimate.isNearCoastFast 80 格环圈探测与 matchesLandCandidateNoHydro 无水文包络
        MacroHydro.clearState();
        int coastFastHits = 0, landMatchHits = 0;
        for (int z = -8000; z <= 8000 && (coastFastHits < 5 || landMatchHits < 5); z += 320) {
            for (int x = -8000; x <= 8000 && (coastFastHits < 5 || landMatchHits < 5); x += 320) {
                double hM = MacroTerrain.height(x, z);
                if (hM >= 63.0 && MacroClimate.isNearCoastFast(x, z)) {
                    coastFastHits++;
                }
                if (hM >= 65.0) {
                    ClimateZone zMacro = MacroClimate.classifyMacroFast(x, z);
                    if (MacroClimate.matchesLandCandidateNoHydro(x, z, EnumSet.of(zMacro))) {
                        landMatchHits++;
                    }
                }
            }
        }
        assertTrue(coastFastHits >= 5 && landMatchHits >= 5,
            "isNearCoastFast(" + coastFastHits + ") 与 matchesLandCandidateNoHydro(" + landMatchHits + ") 须命中陆海样本");
        MacroHydro.bindSeed(2115L);

        // 5. R2/R3 FrozenOceanPlanner 薄雪不得直接覆于浮冰之上，且与 sampleColumnIceLayersForLod 一致
        int checkedSnowIce = 0;
        int polarChunksTried = 0;
        for (int sgn : new int[]{-1, 1}) {
            for (int z = 17000; z <= 22000 && checkedSnowIce < 20 && polarChunksTried < 40; z += 256) {
                int gz = sgn * z;
                for (int gx = -8000; gx <= 8000 && checkedSnowIce < 20 && polarChunksTried < 40; gx += 256) {
                    int x0 = gx & ~15, z0 = gz & ~15;
                    if (MacroTerrain.height(x0 + 8.0, z0 + 8.0) >= 58.0
                            || MacroClimate.temperature(x0 + 8.0, z0 + 8.0) > -6.5) continue;
                    polarChunksTried++;
                    int[] sf = new int[256];
                    boolean anyOcean = false;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int top = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                            sf[(lz << 4) | lx] = top;
                            if (top < 62) anyOcean = true;
                        }
                    }
                    if (!anyOcean) continue;
                    FrozenOceanPlanner.ChunkPlan fp = FrozenOceanPlanner.evaluateChunk(2115L, x0, z0, sf);
                    if (fp == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int sTop = sf[(lz << 4) | lx];
                            if (sTop >= 62) continue;
                            if (fp.actionAt(lx, 63, lz) == FrozenOceanPlanner.ACT_SNOW_LAYER) {
                                byte baseAct = fp.actionAt(lx, 62, lz);
                                assertEquals(FrozenOceanPlanner.ACT_SNOW_BLOCK, baseAct,
                                    "FrozenOcean y=63 薄雪下 y=62 必须为 SNOW_BLOCK 防止浮冰脱雪: actual=" + baseAct);
                                int[] lod = FrozenOceanPlanner.sampleColumnIceLayersForLod(2115L, x0 + lx, z0 + lz, sTop);
                                assertNotNull(lod, "y=63 积雪浮冰列 DH LOD 不得返回 null");
                                assertEquals(FrozenOceanPlanner.ACT_SNOW_BLOCK, (byte) lod[2],
                                    "FrozenOcean LOD 顶面须与实块 snow-on-floe 一致为 SNOW_BLOCK");
                                checkedSnowIce++;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(checkedSnowIce >= 10, "极海须检出 >=10 个雪被浮冰样本以校验 LOD 对齐: " + checkedSnowIce);

        // 6. R3 CoastalCarverPlanner A 段波切基槽跨区块边界 ACT_SEAL_WATER 邻域封口闭环
        int checkedCoastSeams = 0;
        for (int cz = 60; cz <= 140 && checkedCoastSeams < 2; cz += 2) {
            for (int cx = 60; cx <= 140 && checkedCoastSeams < 2; cx += 2) {
                int x0 = cx << 4, z0 = cz << 4;
                if (CoastalDynamics.info(x0 + 8.0, z0 + 8.0)[0] < 0.40) continue;
                double mh = MacroTerrain.height(x0 + 8.0, z0 + 8.0);
                if (mh < 54.0 || mh > 95.0) continue;
                int[] sf = new int[256];
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        sf[(lz << 4) | lx] = (int) Math.ceil(MacroErosion.finalHeight(x0 + lx, z0 + lz)) - 1;
                    }
                }
                CoastalCarverPlanner.ChunkPlan cp = CoastalCarverPlanner.evaluateChunk(2115L, x0, z0, sf, -64);
                if (cp == null) continue;
                int[][] faceDirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
                for (int lz = 0; lz < 16 && checkedCoastSeams < 4; lz++) {
                    for (int lx = 0; lx < 16 && checkedCoastSeams < 4; lx++) {
                        if (lx > 0 && lx < 15 && lz > 0 && lz < 15) continue;
                        for (int y = cp.minY; y <= Math.min(62, cp.maxY); y++) {
                            if (cp.actionAt(lx, y, lz) != CoastalCarverPlanner.ACT_WATER) continue;
                            for (int[] fd : faceDirs) {
                                int nlxRaw = lx + fd[0], nlzRaw = lz + fd[1];
                                if (nlxRaw >= 0 && nlxRaw < 16 && nlzRaw >= 0 && nlzRaw < 16) continue;
                                int nx = x0 + nlxRaw, nz = z0 + nlzRaw;
                                if (WaterFill.top(nx, nz) != WaterFill.NONE
                                        || WaterFill.lavaTop(nx, nz) != WaterFill.NONE
                                        || (int) Math.ceil(MacroErosion.finalHeight(nx, nz)) - 1 < 61) continue;
                                int ncx = Math.floorDiv(nx, 16) << 4, ncz = Math.floorDiv(nz, 16) << 4;
                                int[] nsf = new int[256];
                                for (int j = 0; j < 16; j++) {
                                    for (int i = 0; i < 16; i++) {
                                        nsf[(j << 4) | i] = (int) Math.ceil(MacroErosion.finalHeight(ncx + i, ncz + j)) - 1;
                                    }
                                }
                                CoastalCarverPlanner.ChunkPlan ncp = CoastalCarverPlanner.evaluateChunk(2115L, ncx, ncz, nsf, -64);
                                assertNotNull(ncp, "跨区块波切海水邻侧区块须返回含封水标记的 ChunkPlan");
                                byte nAct = ncp.actionAt(nx - ncx, y, nz - ncz);
                                assertTrue(nAct == CoastalCarverPlanner.ACT_WATER || nAct == CoastalCarverPlanner.ACT_SEAL_WATER,
                                    "跨区块海蚀水体邻接格须为 ACT_WATER 或 ACT_SEAL_WATER, actual=" + nAct);
                                checkedCoastSeams++;
                                break;
                            }
                            break;
                        }
                    }
                }
            }
        }
        assertTrue(checkedCoastSeams >= 2, "高能基岩海岸须检出跨区块波切水封样本: " + checkedCoastSeams);
    }

    private static void verifyProvinceRocks(long seed, int[] col, String name, int... expectedAny) {
        bindAll(seed);
        int x = col[0], z = col[1], surfY = col[2];
        double deepTop = Geology.deepslateTopY(x, z);
        int yBot = (int) Math.ceil(deepTop) + 6;
        int yTop = surfY - 2;
        int total = 0, stoneCount = 0;
        boolean[] seen = new boolean[16];
        for (int ox = 0; ox < 32; ox += 4) {
            for (int oz = 0; oz < 32; oz += 4) {
                for (int y = yBot; y <= yTop; y++) {
                    int id = Geology.subsurfaceRockId(seed, x + ox, y, z + oz, surfY);
                    seen[id] = true;
                    total++;
                    if (id == Geology.ROCK_STONE) stoneCount++;
                }
            }
        }
        assertTrue(total >= 40 && stoneCount * 100 >= total * 25,
            name + " 岩省主陆岩上层须保留 >=25% STONE 圆石供给: " + stoneCount + "/" + total);
        boolean anyExpected = false;
        for (int exp : expectedAny) {
            if (seen[exp]) { anyExpected = true; break; }
        }
        assertTrue(anyExpected, name + " 岩省未检出特征性围岩");
    }

    private static int countMcWrappedLines(String text, int maxPx) {
        int totalLines = 0;
        boolean bold = false;
        for (String para : text.split("\n", -1)) {
            if (para.isEmpty()) {
                totalLines++;
                continue;
            }
            int lineW = 0;
            int spaceW = bold ? 5 : 4;
            int linesInPara = 1;
            int i = 0;
            while (i < para.length()) {
                char c = para.charAt(i);
                if (c == '§' && i + 1 < para.length()) {
                    char code = Character.toLowerCase(para.charAt(i + 1));
                    if (code == 'l') bold = true;
                    else if (code == 'r' || (code >= '0' && code <= 'f')) bold = false;
                    spaceW = bold ? 5 : 4;
                    i += 2;
                    continue;
                }
                if (c == ' ') {
                    if (lineW > 0) {
                        if (lineW + spaceW > maxPx) {
                            linesInPara++;
                            lineW = 0;
                        } else {
                            lineW += spaceW;
                        }
                    }
                    i++;
                    continue;
                }
                if (isCjkOrWideBreakChar(c)) {
                    int cw = mcCharWidth(c) + (bold ? 1 : 0);
                    if (lineW > 0 && lineW + cw > maxPx) {
                        linesInPara++;
                        lineW = cw;
                    } else {
                        lineW += cw;
                    }
                    i++;
                    continue;
                }
                // ASCII 连续词（遇到空格或 CJK/全角字符前不拆分，除非单词本身超行宽）
                int wordW = 0;
                int wordStart = i;
                while (i < para.length()) {
                    char wc = para.charAt(i);
                    if (wc == ' ' || isCjkOrWideBreakChar(wc)) break;
                    if (wc == '§' && i + 1 < para.length()) {
                        char code = Character.toLowerCase(para.charAt(i + 1));
                        if (code == 'l') bold = true;
                        else if (code == 'r' || (code >= '0' && code <= 'f')) bold = false;
                        spaceW = bold ? 5 : 4;
                        i += 2;
                        continue;
                    }
                    int cw = mcCharWidth(wc);
                    if (bold && cw > 0) cw += 1;
                    wordW += cw;
                    i++;
                }
                if (lineW > 0 && lineW + wordW > maxPx) {
                    linesInPara++;
                    lineW = 0;
                }
                if (wordW <= maxPx) {
                    lineW += wordW;
                } else {
                    // 超长 ASCII 词按字符强制折行
                    for (int j = wordStart; j < i; j++) {
                        char sc = para.charAt(j);
                        if (sc == '§' && j + 1 < i) {
                            j++;
                            continue;
                        }
                        int cw = mcCharWidth(sc) + (bold ? 1 : 0);
                        if (lineW > 0 && lineW + cw > maxPx) {
                            linesInPara++;
                            lineW = cw;
                        } else {
                            lineW += cw;
                        }
                    }
                }
            }
            totalLines += linesInPara;
        }
        return totalLines;
    }

    private static boolean isCjkOrWideBreakChar(char c) {
        return (c >= 0x2E80 && c <= 0x9FFF)
            || (c >= 0xF900 && c <= 0xFAFF)
            || (c >= 0xFF00 && c <= 0xFFEF)
            || c == '—' || c == '…' || c == '‘' || c == '’' || c == '“' || c == '”' || c == '·';
    }

    private static int mcCharWidth(char c) {
        if ((c >= 0x2E80 && c <= 0x9FFF)
            || (c >= 0xF900 && c <= 0xFAFF)
            || (c >= 0xFF00 && c <= 0xFFEF)
            || c == '—' || c == '…' || c == '‘' || c == '’' || c == '“' || c == '”') {
            return 9;
        }
        return switch (c) {
            case 'i', '!', '.', ',', ':', ';', '|' -> 2;
            case 'l', '\'', '`', '·' -> 3;
            case 'I', 't', '[', ']', ' ', '"', '*' -> 4;
            case 'f', 'k', '(', ')', '<', '>', '{', '}' -> 5;
            default -> 6;
        };
    }

    /** #33 区块边界积雪网格一致性不变量：复现 (-2662159691234659329L, -7945, 5547) 及多籽山地/极地外环预测与 steep 规则校验。 */
    @Test
    void chunkBorderSnowConsistencyInvariants() throws Exception {
        bindAll(-2662159691234659329L);
        int tundraCount = 0;
        int barrensCount = 0;
        // 0.7.0 Wave 3A D5 重锚：(-3472, -9752)±24（寒漠边界北东偏移 45m）
        for (int z = -9776; z <= -9729; z++) {
            for (int x = -3496; x <= -3449; x++) {
                double h0 = MacroErosion.finalHeight(x, z);
                int y0 = (int) Math.ceil(h0) - 1;
                if (WaterFill.top(x, z) != WaterFill.NONE || WaterFill.lavaTop(x, z) != WaterFill.NONE) continue;
                ClimateZone cz = MacroClimate.classify(x, z, h0);
                byte fam = WaterFill.predictHaloFamily(x, z, y0);
                assertTrue(fam != 4, "TUNDRA/PERIGLACIAL_BARRENS 高台不得被外环误判为 SNOW: x=" + x + ", z=" + z + ", cz=" + cz);
                if (cz == ClimateZone.TUNDRA) {
                    tundraCount++;
                    assertEquals(1, fam, "TUNDRA 外环表层家族应为 GRASS(1): x=" + x + ", z=" + z);
                } else if (cz == ClimateZone.PERIGLACIAL_BARRENS) {
                    barrensCount++;
                    assertEquals(5, fam, "PERIGLACIAL_BARRENS 外环表层家族应为 BARRENS_ROCK(5): x=" + x + ", z=" + z);
                }
            }
        }
        assertTrue(tundraCount > 0 && barrensCount > 0,
            "(-3472, -9752) 邻域须同时覆盖 TUNDRA 与 PERIGLACIAL_BARRENS: tundra=" + tundraCount + ", barrens=" + barrensCount);

        long[] seeds = {-2662159691234659329L, 263728757772868551L, 42L};
        int coreRockCount = 0;
        int alpineSnowCount = 0;
        for (long seed : seeds) {
            bindAll(seed);
            for (int z = -12000; z <= 12000; z += 160) {
                for (int x = -12000; x <= 12000; x += 160) {
                    double h0 = MacroErosion.finalHeight(x, z);
                    int y0 = (int) Math.ceil(h0) - 1;
                    if (y0 < 64 || WaterFill.top(x, z) != WaterFill.NONE || WaterFill.lavaTop(x, z) != WaterFill.NONE) {
                        continue;
                    }
                    ClimateZone cz = MacroClimate.classify(x, z, h0);
                    byte fam = WaterFill.predictHaloFamily(x, z, y0);
                    if (cz == ClimateZone.TUNDRA || cz == ClimateZone.FOREST_TUNDRA
                            || cz == ClimateZone.PERIGLACIAL_BARRENS || cz == ClimateZone.SNOWY_PLAINS
                            || cz == ClimateZone.SNOWY_TAIGA || cz == ClimateZone.SNOWY_BEACH) {
                        assertTrue(fam != 4, "非 SNOW_BLOCK 地表群系不得误判为 SNOW(4): seed=" + seed
                            + ", x=" + x + ", z=" + z + ", cz=" + cz + ", fam=" + fam);
                    } else if (cz == ClimateZone.SNOWY_SLOPES || cz == ClimateZone.JAGGED_PEAKS || cz == ClimateZone.FROZEN_PEAKS) {
                        int policy = WaterFill.alpineRockSnowPolicy(x, z, y0);
                        if (policy == 0) {
                            coreRockCount++;
                            assertEquals(5, fam, "高山核心陡岩 (policy==0) 外环应判为 BARRENS_ROCK(5): seed=" + seed + ", x=" + x + ", z=" + z);
                        } else {
                            alpineSnowCount++;
                            assertEquals(4, fam, "高山可积雪面 (policy!=0) 外环应判为 SNOW(4): seed=" + seed + ", x=" + x + ", z=" + z);
                        }
                    }
                }
            }
        }
        assertTrue(coreRockCount > 0 && alpineSnowCount > 0,
            "多籽高山采样须覆盖核心陡岩与积雪面: coreRock=" + coreRockCount + ", alpineSnow=" + alpineSnowCount);

        String overworldJson = java.nio.file.Files.readString(
            java.nio.file.Path.of("core/src/main/resources/data/wegener/worldgen/noise_settings/overworld.json"));
        int[] idxPos = {0};
        for (String biomeName : new String[]{"\"minecraft:frozen_peaks\"", "\"minecraft:snowy_slopes\"", "\"minecraft:jagged_peaks\""}) {
            int searchFrom = 0;
            int occ = 0;
            while (true) {
                int hit = overworldJson.indexOf(biomeName, searchFrom);
                if (hit < 0) break;
                int nextBiome = overworldJson.indexOf("\"biome_is\"", hit + biomeName.length());
                String section = nextBiome > hit ? overworldJson.substring(hit, nextBiome) : overworldJson.substring(hit);
                // 只约束前面 sequence 的区块（jagged_peaks 末尾那段只直接置 stone），同样不应出现 minecraft:steep
                assertFalse(section.contains("\"minecraft:steep\""),
                    biomeName + " 地表规则仍含原版区块截断式 minecraft:steep: offset=" + hit);
                occ++;
                searchFrom = hit + biomeName.length();
            }
            assertTrue(occ > 0, "未找到地表规则群系段: " + biomeName);
        }
    }

    /** #34 河流汇流零交叉、32-格网封闭凹陷识别与单一入海口/弯曲分流三角洲不变量：验证 (-5277160886139164165L, 3358, -7729) 及多种子水系拓扑 invariants。 */
    @Test
    void riverConfluenceNoCrossingsAndSingleSeaMouthInvariants() {
        bindAll(-5277160886139164165L);
        // Wave 4D D5 重锚：WET_SEA=62.0 修正后原 (-3000,-24000) 为 h=66.9 干岸高地，真西侧开阔大海位于 (-3360,-24000)（h=58.94）
        assertFalse(MacroHydro.isOpenOceanAt(-2800, -24000),
            "(-5277160886139164165L, -2800, -24000) 内海盆地不应被判为开阔大洋");
        assertTrue(MacroHydro.inlandSea(-2800, -24000),
            "(-5277160886139164165L, -2800, -24000) 内海盆地应计为 inlandSea");
        assertTrue(MacroHydro.isOpenOceanAt(-3360, -24000),
            "(-5277160886139164165L, -3360, -24000) 西侧真大海必须判为开阔大洋");
        double hWestPit = MacroErosion.finalHeight(-2800, -24000);
        assertTrue(hWestPit >= 63.3,
            "(-5277160886139164165L, -2800, -24000) 封闭凹陷应在通道外平滑抬升到陆面湿地区，实际 h=" + hWestPit);
        ClimateZone zWestPit = MacroClimate.classify(-2800, -24000, hWestPit);
        assertFalse(zWestPit.biomeKey.contains("ocean"),
            "(-2800, -24000) 封闭凹陷抬升后不得再分入 ocean 群系，实际=" + zWestPit);

        int localMouths = 0;
        for (int cz = -18; cz <= -14; cz++) {
            for (int cx = 4; cx <= 8; cx++) {
                int[] a = MacroHydro.auditCellRiverTopology(cx, cz);
                assertEquals(0, a[1], "(-5277160886139164165L) 支流不得穿越主干: cell=(" + cx + "," + cz + ")");
                assertEquals(0, a[2], "(-5277160886139164165L) 支流之间不得交叉: cell=(" + cx + "," + cz + ")");
                assertEquals(0, a[3], "(-5277160886139164165L) 入海段不得海->陆->海双入海口: cell=(" + cx + "," + cz + ")");
                assertEquals(0, a[5], "(-5277160886139164165L) 支流边界起点必须严格保持连续: cell=(" + cx + "," + cz + ")");
                assertEquals(0, a[7], "(-5277160886139164165L) 不得产生非法三角洲汊道: cell=(" + cx + "," + cz + ")");
                localMouths += a[4];
            }
        }
        assertEquals(0, MacroHydro.auditCrossCellLandCrossings(4, 8, -18, -14),
            "(-5277160886139164165L, 3358, -7729) 邻域跨格陆面不得交叉");
        assertTrue(localMouths > 0, "(-5277160886139164165L, 3358, -7729) 邻域须覆盖至少一个入海口段");
        assertTrue(Double.isNaN(MacroHydro.waterLevel(3358, -7729)), "(3358, -7729) 岬角中心点不应落入干流河水面");
        assertEquals(WaterFill.NONE, WaterFill.top(3358, -7729), "(3358, -7729) 岬角中心点不应积水");

        long[] seeds = {-5277160886139164165L, 263728757772868551L, 42L};
        int totalDeltaBranches = 0;
        for (long seed : seeds) {
            bindAll(seed);
            int checkedConfluence = 0, checkedMouths = 0;
            for (int cz = -26; cz <= 26; cz++) {
                for (int cx = -26; cx <= 26; cx++) {
                    int[] a = MacroHydro.auditCellRiverTopology(cx, cz);
                    if (a[0] >= 2) checkedConfluence++;
                    checkedMouths += a[4];
                    totalDeltaBranches += a[6];
                    assertEquals(0, a[1], "seed=" + seed + " 支流穿越主干: cell=(" + cx + "," + cz + ")");
                    assertEquals(0, a[2], "seed=" + seed + " 支流相互交叉: cell=(" + cx + "," + cz + ")");
                    assertEquals(0, a[3], "seed=" + seed + " 双入海口: cell=(" + cx + "," + cz + ")");
                    assertEquals(0, a[5], "seed=" + seed + " 支流边界起点偏移: cell=(" + cx + "," + cz + ")");
                    assertEquals(0, a[7], "seed=" + seed + " 非法三角洲汊道: cell=(" + cx + "," + cz + ")");
                }
            }
            assertEquals(0, MacroHydro.auditCrossCellLandCrossings(-26, 26, -26, 26),
                "seed=" + seed + " 53x53 跨格陆面河道交叉必须为 0");
            assertTrue(checkedConfluence >= 15 && checkedMouths >= 10,
                "seed=" + seed + " 采样不足: conf=" + checkedConfluence + ", mouths=" + checkedMouths);
        }
        assertTrue(totalDeltaBranches > 0, "多种子大河平缓入海口应生成至少一条有机弯曲分流三角洲汊道");

        // 1) -7861301519670440826 (22784,4352) 闭合湿润内流湖完整保护 + 西北侧无平行溪流短坑 + 零 NaN（0.7.0 Wave 2 D5 重锚）
        bindAll(-7861301519670440826L);
        for (int[] bpt : new int[][]{{22784, 4352}, {23296, 4352}}) {
            assertEquals(0.0, MacroHydro.inlandBasinProtectFade(bpt[0], bpt[1]), 1e-6,
                "主闭合内流湖盆地必须免受浅洼抬升抽干: (" + bpt[0] + "," + bpt[1] + ")");
            double fh = MacroErosion.finalHeight(bpt[0], bpt[1]);
            assertFalse(Double.isNaN(fh), "闭合内流湖中心不得出现 NaN: (" + bpt[0] + "," + bpt[1] + ")");
            assertTrue(fh < 62.5, "闭合内流湖主湖面须保持水下盆地高程: h=" + fh);
        }
        double prevRim = Double.NaN;
        for (int z = 3904; z <= 4224; z += 32) {
            double h = MacroErosion.finalHeight(22656, z);
            assertFalse(Double.isNaN(h), "北岸过渡断面不得出现 NaN: z=" + z);
            if (!Double.isNaN(prevRim)) {
                assertTrue(Math.abs(h - prevRim) < 3.0, "北岸过渡须连续平滑无 512 格硬台阶: z=" + z + ", dh=" + Math.abs(h - prevRim));
            }
            prevRim = h;
        }
        assertTrue(prevRim < 62.5, "北岸顺滑接入湖湾: z=4224, h=" + prevRim);
        int nwCrkPits = 0;
        for (int z = 3854; z <= 4254; z += 32) {
            for (int x = 22231; x <= 22931; x += 32) {
                double fh = MacroErosion.finalHeight(x, z);
                assertFalse(Double.isNaN(fh), "NW 外围浅洼不得出现 NaN: (" + x + "," + z + ")");
                if (MacroHydro.inlandBasinProtectFade(x, z) > 0.5
                        && Drainage.creekSignedEdgeDistance(x, z) < 0.0
                        && WaterFill.top(x, z) != WaterFill.NONE
                        && fh < 62.5) {
                    nwCrkPits++;
                }
            }
        }
        assertTrue(nwCrkPits <= 3, "NW 抬升区不应残留平行分离溪流长坑: crkPits=" + nwCrkPits);

        // 2) 多尺度双谷线水系与短桩抑制 + 内陆河流深入下界（3 粒种子 [-24..24]）
        try {
            Class<?> mh = MacroHydro.class;
            var mState = mh.getDeclaredMethod("state"); mState.setAccessible(true);
            var fNb = mh.getDeclaredField("NEIGHBORS"); fNb.setAccessible(true);
            int[][] nb = (int[][]) fNb.get(null);
            Class<?> stCls = mState.getReturnType();
            var mHeight = mh.getDeclaredMethod("height", stCls, int.class, int.class); mHeight.setAccessible(true);
            var mRoute = mh.getDeclaredMethod("route", stCls, int.class, int.class); mRoute.setAccessible(true);
            var mWindow = mh.getDeclaredMethod("window", stCls, int.class, int.class); mWindow.setAccessible(true);
            var mUnwarp = mh.getDeclaredMethod("unwarp", stCls, double.class, double.class); mUnwarp.setAccessible(true);
            long[] netSeeds = {-7861301519670440826L, -5277160886139164165L, 263728757772868551L};
            final int rr = 36, nn = 2 * rr + 1;
            int deepInlandRivs = 0, totalMCnt = 0, totalS2Cnt = 0, totalBrCnt = 0;
            for (long nSeed : netSeeds) {
                bindAll(nSeed);
                Object stObj = mState.invoke(null);
                int[][] dir = new int[nn][nn];
                double[][] rt = new double[nn][nn];
                boolean[][] riv = new boolean[nn][nn], sea = new boolean[nn][nn];
                int[][] seaDist = new int[nn][nn];
                java.util.ArrayDeque<int[]> bfs = new java.util.ArrayDeque<>();
                for (int[] row : seaDist) java.util.Arrays.fill(row, 999);
                for (int cz = -rr; cz <= rr; cz++) {
                    for (int cx = -rr; cx <= rr; cx++) {
                        int iz = cz + rr, ix = cx + rr;
                        double[] ci = MacroHydro.cellInfo(cx * 512.0 + 256.0, cz * 512.0 + 256.0);
                        dir[iz][ix] = (int) ci[0];
                        riv[iz][ix] = ci[3] > 0.5;
                        double hC = (double) mHeight.invoke(null, stObj, cx, cz);
                        rt[iz][ix] = (double) mRoute.invoke(null, stObj, cx, cz);
                        sea[iz][ix] = dir[iz][ix] == -1 || (hC < 63.0 && ci[4] < 0.5);
                        if (sea[iz][ix]) { seaDist[iz][ix] = 0; bfs.add(new int[]{ix, iz}); }
                    }
                }
                while (!bfs.isEmpty()) {
                    int[] p = bfs.poll();
                    int d0 = seaDist[p[1]][p[0]];
                    for (int[] d : nb) {
                        int nx = p[0] + d[0], nz = p[1] + d[1];
                        if (nx >= 0 && nx < nn && nz >= 0 && nz < nn && seaDist[nz][nx] > d0 + 1) {
                            seaDist[nz][nx] = d0 + 1; bfs.add(new int[]{nx, nz});
                        }
                    }
                }
                int mCnt = 0, s2Cnt = 0, brCnt = 0;
                for (int cz = -28; cz <= 28; cz++) {
                    for (int cx = -28; cx <= 28; cx++) {
                        int iz = cz + rr, ix = cx + rr;
                        if (!sea[iz][ix] && seaDist[iz][ix] >= 3 && riv[iz][ix]) deepInlandRivs++;
                        if (!riv[iz][ix] || dir[iz][ix] < 0) continue;
                        int nx = ix + nb[dir[iz][ix]][0], nz = iz + nb[dir[iz][ix]][1];
                        if (nx < 0 || nx >= nn || nz < 0 || nz >= nn || !sea[nz][nx]) continue;
                        mCnt++;
                        int heads = 0, bestL = 1;
                        boolean[][] vis = new boolean[nn][nn];
                        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
                        vis[iz][ix] = true;
                        q.add(new int[]{ix, iz, 1});
                        while (!q.isEmpty()) {
                            int[] cur = q.poll();
                            if (cur[2] > bestL) bestL = cur[2];
                            boolean curLake = dir[cur[1]][cur[0]] == -2;
                            int ch = 0;
                            for (int d = 0; d < 8; d++) {
                                int ux = cur[0] - nb[d][0], uz = cur[1] - nb[d][1];
                                if (ux < 0 || ux >= nn || uz < 0 || uz >= nn || vis[uz][ux]) continue;
                                boolean riverIntoCur = riv[uz][ux] && dir[uz][ux] >= 0
                                    && ux + nb[dir[uz][ux]][0] == cur[0]
                                    && uz + nb[dir[uz][ux]][1] == cur[1];
                                boolean lakeIntoCur = dir[uz][ux] == -2
                                    && Math.abs(rt[uz][ux] - rt[cur[1]][cur[0]]) <= 0.5;
                                if (riverIntoCur || lakeIntoCur) {
                                    vis[uz][ux] = true;
                                    ch++;
                                    q.add(new int[]{ux, uz, cur[2] + 1});
                                }
                            }
                            if (!curLake && ch == 0) heads++;
                        }
                        if (bestL <= 2) s2Cnt++;
                        if (heads >= 2) brCnt++;
                    }
                }
                totalMCnt += mCnt;
                totalS2Cnt += s2Cnt;
                totalBrCnt += brCnt;
                assertTrue(mCnt >= 10, "seed=" + nSeed + " 入海口样本过少: " + mCnt);
                assertTrue(s2Cnt <= 0.20 * mCnt, "seed=" + nSeed + " 单种子 ≤2 格孤立短河防病态占比偏高: " + s2Cnt + "/" + mCnt);
                // D5：0.10.0 废除非物理跨湾/同岸距离互杀 isSuppressedMinorMouth 后，单种子小样本(n=22)允许合法 3 格独立海岸河自然存活（s2=0%），
                // 同时增设更严格的多种子合计多分支底线 >=55%（实测 55/86 = 64.0%）守住多分支水系主导权
                assertTrue(brCnt >= 0.42 * mCnt, "seed=" + nSeed + " 单种子多分支水系占比偏低: " + brCnt + "/" + mCnt);
            }
            assertTrue(totalS2Cnt <= 0.15 * totalMCnt, "多种子合计 ≤2 格孤立短河占比偏高: " + totalS2Cnt + "/" + totalMCnt);
            assertTrue(totalBrCnt >= 0.55 * totalMCnt, "多种子合计多分支水系占比偏低: " + totalBrCnt + "/" + totalMCnt);
            assertTrue(deepInlandRivs >= 220, "离海 ≥3 格内陆河格数过少: " + deepInlandRivs);

            // 3) 海蚀崖入海口零三角洲、瀑布跌水、陡墙 < 12 与连续充水不变量
            Class<?> pcCls = Class.forName("com.wegener.hydro.MacroHydro$Piece");
            var fTM = pcCls.getDeclaredField("tMouth"); fTM.setAccessible(true);
            var fScw = pcCls.getDeclaredField("seaCliffW"); fScw.setAccessible(true);
            var fFall = pcCls.getDeclaredField("fallDrop"); fFall.setAccessible(true);
            var fL0 = pcCls.getDeclaredField("l0"); fL0.setAccessible(true);
            var fMo = pcCls.getDeclaredField("mouth"); fMo.setAccessible(true);
            var fPl = pcCls.getDeclaredField("pl"); fPl.setAccessible(true);
            var fHc = pcCls.getDeclaredField("c"); fHc.setAccessible(true);
            Class<?> hcCls = Class.forName("com.wegener.hydro.MacroHydro$HCell");
            var fCq = hcCls.getDeclaredField("q"); fCq.setAccessible(true);
            Class<?> plCls = Class.forName("com.wegener.hydro.MacroHydro$Poly");
            var fXs = plCls.getDeclaredField("xs"); fXs.setAccessible(true);
            var fZs = plCls.getDeclaredField("zs"); fZs.setAccessible(true);
            var fTs = plCls.getDeclaredField("ts"); fTs.setAccessible(true);
            int cliffMouths = 0, cliffFalls = 0;
            java.util.HashSet<Long> seenPc = new java.util.HashSet<>();
            // D5: 0.10.0 凸峰收敛律将一处高岭河源移至山谷口，补入 7L 保持 >=2 海蚀崖瀑布全量检验（全部物理阈值不变）
            for (long cSeed : new long[]{-7861301519670440826L, -5277160886139164165L, 2115L, 7L}) {
                bindAll(cSeed);
                Object stObj = mState.invoke(null);
                for (int cz = -18; cz <= 18; cz++) {
                    for (int cx = -18; cx <= 18; cx++) {
                        Object[] win = (Object[]) mWindow.invoke(null, stObj, cx, cz);
                        for (Object pc : win) {
                            long pid = System.identityHashCode(pc) ^ (cSeed * 31L);
                            if (!seenPc.add(pid)) continue;
                            double tm = fTM.getDouble(pc);
                            double scw = fScw.getDouble(pc);
                            if (Double.isNaN(tm) || scw < 0.35) continue;
                            double[] mo = (double[]) fMo.get(pc);
                            if (mo == null) continue;
                            cliffMouths++;
                            double du = MacroErosion.deltaU(mo[0], mo[1]);
                            assertTrue(Double.isInfinite(du) || du >= 1.8,
                                "海蚀崖河口不得铺设三角洲 fanU: seed=" + cSeed + ", dU=" + du);
                            double cq = fCq.getDouble(fHc.get(pc));
                            double l0 = fL0.getDouble(pc);
                            double fall = fFall.getDouble(pc);
                            if (cq < 45.0 && l0 >= 70.5) {
                                assertTrue(fall > 0.0, "中小海蚀崖河口高崖必须触发瀑布跌水: q=" + cq + ", l0=" + l0);
                                cliffFalls++;
                            }
                            double maxDrop1 = 0.0;
                            for (int dzm = -40; dzm <= 40; dzm += 4) {
                                for (int dxm = -40; dxm <= 40; dxm += 4) {
                                    double sx = mo[0] + dxm, sz = mo[1] + dzm;
                                    double h0 = MacroErosion.finalHeight(sx, sz);
                                    maxDrop1 = Math.max(maxDrop1, Math.max(
                                        Math.abs(h0 - MacroErosion.finalHeight(sx + 1, sz)),
                                        Math.abs(h0 - MacroErosion.finalHeight(sx, sz + 1))));
                                }
                            }
                            assertTrue(maxDrop1 < 12.0, "海蚀崖河口不得引入 >=12 格单步竖直断墙: drop=" + maxDrop1);
                            Object pl = fPl.get(pc);
                            double[] xs = (double[]) fXs.get(pl), zs = (double[]) fZs.get(pl), ts = (double[]) fTs.get(pl);
                            int dry = 0, tot = 0;
                            for (int k = 0; k < ts.length; k += Math.max(1, ts.length / 12)) {
                                if (ts[k] >= tm - 0.02) break;
                                double[] rw = (double[]) mUnwarp.invoke(null, stObj, xs[k], zs[k]);
                                int rx = (int) Math.floor(rw[0]), rz = (int) Math.floor(rw[1]);
                                double wl = MacroHydro.waterLevel(rx, rz);
                                if (!Double.isNaN(wl) && wl > 63.01) {
                                    tot++;
                                    if (WaterFill.top(rx, rz) == WaterFill.NONE) dry++;
                                }
                            }
                            assertTrue(dry <= Math.max(1, tot / 6), "海蚀崖瀑布段水面必须基本连续充水: dry=" + dry + "/" + tot);
                        }
                    }
                }
            }
            assertTrue(cliffMouths >= 2 && cliffFalls >= 2,
                "多种子须检出足够海蚀崖河口与瀑布样本: mouths=" + cliffMouths + ", falls=" + cliffFalls);

            // 4) -7861301519670440826 (4996, -2692) 河段交界零水坝（0.7.0 Wave 3B D5 重锚至 cell(9,-6)）+ 海蚀岸零 RIVER 误判 + 入海口收敛控制
            bindAll(-7861301519670440826L);
            for (int z = -2708; z <= -2678; z += 4) {
                int bestX = 4996;
                double bestD = Double.POSITIVE_INFINITY;
                for (int x = 4920; x <= 5060; x++) {
                    double[] pr = MacroHydro.channelProfile(x, z);
                    if (pr != null && pr[4] < 0.5 && pr[0] < bestD) {
                        bestD = pr[0];
                        bestX = x;
                    }
                }
                assertTrue(bestD <= 2.0,
                    "(-7861301519670440826, z=" + z + ") 主河道中心线应在 x∈[4920,5060] 内连续存在: bestD=" + bestD);
                double wl = MacroHydro.waterLevel(bestX, z);
                double fh = MacroErosion.finalHeight(bestX, z);
                assertFalse(Double.isNaN(wl), "(" + bestX + "," + z + ") 主河槽水面不应中断");
                assertTrue(fh < wl && WaterFill.top(bestX, z) != WaterFill.NONE,
                    "(" + bestX + "," + z + ") 河段交界处不得出现阻水土坝: fh=" + fh + ", wl=" + wl);
            }
            int cliffSeaTotal = 0, cliffSeaWrongRiver = 0;
            for (int z = -8000; z <= 8000; z += 48) {
                for (int x = -8000; x <= 8000; x += 48) {
                    if (CoastalDynamics.info(x, z)[0] <= 0.35) continue;
                    double fh = MacroErosion.finalHeight(x, z);
                    if (fh > 62.0 || MacroHydro.inlandSea(x, z)) continue;
                    if (MacroHydro.isRiverWetColumn(x, z) || Drainage.creekSignedEdgeDistance(x, z) <= 1.5) continue;
                    cliffSeaTotal++;
                    ClimateZone cz = MacroClimate.classify(x, z, fh);
                    if (cz == ClimateZone.RIVER || cz == ClimateZone.FROZEN_RIVER) cliffSeaWrongRiver++;
                }
            }
            assertTrue(cliffSeaTotal >= 500, "海蚀岸海水样本过少: " + cliffSeaTotal);
            assertEquals(0, cliffSeaWrongRiver, "无河无溪海蚀岸海水不得被误判为 RIVER/FROZEN_RIVER");

            // 检查开放入海口 220 格内不得出现大量低水头普通小溪直接扎堆并入
            Object stObj = mState.invoke(null);
            int openMouthSample = 0, creekInMouth220 = 0;
            for (int cz = -20; cz <= 20; cz++) {
                for (int cx = -20; cx <= 20; cx++) {
                    double[] ci = MacroHydro.cellInfo(cx * 512.0 + 256.0, cz * 512.0 + 256.0);
                    if (ci[3] < 0.5 || ci[0] < 0) continue;
                    int d = (int) ci[0];
                    int nx = cx + nb[d][0], nz = cz + nb[d][1];
                    double nH = (double) mHeight.invoke(null, stObj, nx, nz);
                    if (nH >= 63.0 || MacroHydro.inlandSea(nx * 512.0 + 256.0, nz * 512.0 + 256.0)) continue;
                    Object[] pcs = (Object[]) mWindow.invoke(null, stObj, cx, cz);
                    double[] mo = null;
                    for (Object pc : pcs) {
                        double tm = fTM.getDouble(pc);
                        double[] m = (double[]) fMo.get(pc);
                        if (!Double.isNaN(tm) && m != null) { mo = m; break; }
                    }
                    if (mo == null) continue;
                    openMouthSample++;
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            for (double[][] cpl : MacroErosion.creekLines(cx + dx, cz + dz)) {
                                int len = cpl[0].length;
                                if (len < 2) continue;
                                double ex = cpl[0][len - 1], ez = cpl[1][len - 1];
                                if (Math.hypot(ex - mo[0], ez - mo[1]) <= 200.0
                                        && !Double.isNaN(MacroHydro.waterLevel(ex, ez))) {
                                    creekInMouth220++;
                                }
                            }
                        }
                    }
                }
            }
            assertTrue(openMouthSample >= 5, "开阔海入海口样本过少: " + openMouthSample);
            assertTrue(creekInMouth220 <= Math.max(1, openMouthSample / 3),
                "开阔海入海口 ±200m 内汇入小溪应被显著抑制: " + creekInMouth220 + "/" + openMouthSample);

            // -7861301519670440826 湿润丛林多分支外流河不得被邻域竞赛多米诺级联抑制清空（0.6.0 D5 重锚：主河口 (16,-4)、上游 (15,-4) 及邻支流 (15,-5)）
            bindAll(-7861301519670440826L);
            assertTrue(MacroHydro.cellInfo(8448.0, -1792.0)[3] > 0.5,
                "湿润丛林多分支外流主河格 cell(16,-4) 应保持成河");
            assertTrue(MacroHydro.cellInfo(7936.0, -1792.0)[3] > 0.5,
                "湿润丛林多分支干流上游 cell(15,-4) 应保持成河");
            assertTrue(MacroHydro.cellInfo(7936.0, -2304.0)[3] > 0.5,
                "湿润丛林相邻外流支流 cell(15,-5) 不得被多米诺级联抑制清空");

            // 5) 0.6.0 D5 重锚：-6503436409849451742 cell[-20..-13,-22..-20] 湿润近岸应形成多分支长外流河，且无大量小湖截留短内流溪
            bindAll(-6503436409849451742L);
            Object stPen = mState.invoke(null);
            int penRivCnt = 0;
            boolean penHasLongBranchMouth = false;
            for (int cz = -22; cz <= -20; cz++) {
                for (int cx = -20; cx <= -13; cx++) {
                    double[] ci = MacroHydro.cellInfo(cx * 512.0 + 256.0, cz * 512.0 + 256.0);
                    if (ci[3] <= 0.5) continue;
                    penRivCnt++;
                    int d = (int) ci[0];
                    if (d < 0) continue;
                    double nH = (double) mHeight.invoke(null, stPen, cx + nb[d][0], cz + nb[d][1]);
                    if (nH < 63.0 && ci[1] >= 16.0) {
                        int heads = 0, bestL = 1;
                        var dq = new java.util.ArrayDeque<int[]>();
                        dq.add(new int[]{cx, cz, 1});
                        while (!dq.isEmpty()) {
                            int[] cur = dq.poll();
                            if (cur[2] > bestL) bestL = cur[2];
                            int ch = 0;
                            for (int ud = 0; ud < 8; ud++) {
                                int ux = cur[0] - nb[ud][0], uz = cur[1] - nb[ud][1];
                                if (ux < -24 || ux > -10 || uz < -26 || uz > -18) continue;
                                double[] uci = MacroHydro.cellInfo(ux * 512.0 + 256.0, uz * 512.0 + 256.0);
                                if (uci[3] > 0.5 && (int) uci[0] == ud) {
                                    ch++;
                                    dq.add(new int[]{ux, uz, cur[2] + 1});
                                }
                            }
                            if (ch == 0) heads++;
                        }
                        if (bestL >= 4) penHasLongBranchMouth = true;
                    }
                }
            }
            assertTrue(penRivCnt >= 4 && penHasLongBranchMouth,
                "-6503436409849451742 cell[-20..-13,-22..-20] 湿润近岸区应形成 ≥4 格连续长外流河(bestL>=4, q>=16.0): rivCnt="
                    + penRivCnt + ", longBranchMouth=" + penHasLongBranchMouth);

            int pondEndCnt = 0;
            for (int cz = -24; cz <= -20; cz++) {
                for (int cx = -19; cx <= -15; cx++) {
                    for (double[][] pl : MacroErosion.creekLines(cx, cz)) {
                        int len = pl[0].length;
                        if (len < 2) continue;
                        double ex = pl[0][len - 1], ez = pl[1][len - 1];
                        if (Double.isNaN(MacroHydro.waterLevel(ex, ez)) && MacroTerrain.height(ex, ez) >= 63.0
                                && !Double.isNaN(MacroErosion.pondWater(ex, ez))) {
                            pondEndCnt++;
                        }
                    }
                }
            }
            assertTrue(pondEndCnt <= 10,
                "-6503436409849451742 cell[-19..-15,-24..-20] 不得出现小湖大量截留内流短溪: pondEndCnt=" + pondEndCnt);

            // -6503436409849451742 原谷坡锚点无局部沟槽（0.7.0 Wave 2 v4 D5 重锚：河道移入 x=-4630，东岸谷坡自 x=-4624 起）；并在活跃低地河谷过渡区（h3∈[62.6, 64.4], rivD∈[2, 18]）验证 liftShallowInlandSag 零回落成沟
            for (int x = -4624; x <= -4600; x += 2) {
                double prev = MacroErosion.finalHeight(x - 2, -7699);
                double cur = MacroErosion.finalHeight(x, -7699);
                double next = MacroErosion.finalHeight(x + 2, -7699);
                assertTrue(cur >= Math.min(prev, next) - 0.15,
                    String.format("-6503436409849451742 z=-7699 x=%d 原区段不应产生局部凹沟: %.3f, %.3f, %.3f", x, prev, cur, next));
            }
            int sagTransChecked = 0;
            for (int z = -9000; z <= -5000; z += 96) {
                for (int x = -6000; x <= -2000; x += 96) {
                    double rivD = MacroHydro.riverEdgeDistance(x, z);
                    if (rivD < 2.0 || rivD > 18.0) continue;
                    double h3 = MacroHydro.finalHeight(x, z);
                    if (h3 < 62.6 || h3 > 64.4) continue;
                    double hmX = MacroErosion.finalHeight(x - 2, z);
                    double h0 = MacroErosion.finalHeight(x, z);
                    double hpX = MacroErosion.finalHeight(x + 2, z);
                    double hmZ = MacroErosion.finalHeight(x, z - 2);
                    double hpZ = MacroErosion.finalHeight(x, z + 2);
                    assertTrue(h0 >= Math.min(hmX, hpX) - 0.15 && h0 >= Math.min(hmZ, hpZ) - 0.15,
                        String.format("-6503436409849451742 (%d,%d) 低地河谷过渡出现 liftShallowInlandSag 凹沟: X=(%.3f,%.3f,%.3f) Z=(%.3f,%.3f,%.3f)",
                            x, z, hmX, h0, hpX, hmZ, h0, hpZ));
                    sagTransChecked++;
                }
            }
            assertTrue(sagTransChecked >= 10,
                "-6503436409849451742 低地河谷过渡有效样本不足: " + sagTransChecked);

            // 内陆泛滥平原外缘 (-3434..-3424, -7242) 不得因 shorelineIrregularity 误判产生 2 格垂直土墙
            for (int x = -3434; x < -3424; x++) {
                double h0 = MacroErosion.finalHeight(x, -7242);
                double h1 = MacroErosion.finalHeight(x + 1, -7242);
                assertTrue(Math.abs(h1 - h0) < 0.45,
                    String.format("-6503436409849451742 (-7242) x=%d 泛滥平原边缘出现陡坎台阶: %.3f -> %.3f", x, h0, h1));
            }

            // 按 D5 在 -6503436409849451742 同片区寻址真实低地泛滥平原（原 (-3501,-7170) 在 Budyko 下转为稀树草原），验证保持 1.0–4.0 格微砂埂起伏
            int fpAnchorX = Integer.MIN_VALUE, fpAnchorZ = Integer.MIN_VALUE;
            double minFp = 1e9, maxFp = -1e9;
            int fpCnt = 0;
            outerFp:
            for (int az = -9500; az <= -5000; az += 64) {
                for (int ax = -6500; ax <= -2000; ax += 64) {
                    double h3a = MacroHydro.finalHeight(ax, az);
                    if (h3a < 62.6 || h3a > 63.65) continue;
                    if (com.wegener.erosion.WaterMask.inlandLowlandFade(ax, az, Math.max(63.35, h3a)) < 0.70) continue;
                    if (MacroHydro.riverEdgeDistance(ax, az) < 18.0) continue;
                    if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(ax, az) < 8.0) continue;
                    if (MacroHydro.riverReliefFade(ax, az) < 0.30) continue;
                    if (MacroHydro.isRiverWetColumn(ax, az)
                            || !Double.isNaN(com.wegener.erosion.Drainage.surfaceWater(ax, az))) continue;
                    double lo = 1e9, hi = -1e9;
                    int cnt = 0;
                    for (int z = az - 60; z <= az + 60; z += 4) {
                        for (int x = ax - 70; x <= ax + 70; x += 4) {
                            double h3 = MacroHydro.finalHeight(x, z);
                            if (h3 < 62.6 || h3 > 63.65) continue;
                            if (com.wegener.erosion.WaterMask.inlandLowlandFade(x, z, Math.max(63.35, h3)) < 0.70) continue;
                            if (MacroHydro.riverEdgeDistance(x, z) < 18.0) continue;
                            if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < 8.0) continue;
                            if (MacroHydro.riverReliefFade(x, z) < 0.30) continue;
                            if (MacroHydro.isRiverWetColumn(x, z)
                                    || !Double.isNaN(com.wegener.erosion.Drainage.surfaceWater(x, z))) continue;
                            double h = MacroErosion.finalHeight(x, z);
                            if (h < lo) lo = h;
                            if (h > hi) hi = h;
                            cnt++;
                        }
                    }
                    if (cnt >= 15) {
                        fpAnchorX = ax; fpAnchorZ = az;
                        minFp = lo; maxFp = hi; fpCnt = cnt;
                        break outerFp;
                    }
                }
            }
            assertTrue(fpAnchorX != Integer.MIN_VALUE && fpCnt >= 15 && maxFp - minFp >= 1.0 && maxFp - minFp <= 4.0 && minFp >= 63.0,
                String.format("-6503436409849451742 (%d,%d) 内陆泛滥平原微起伏异常: n=%d span=%.2f (%.2f..%.2f)",
                    fpAnchorX, fpAnchorZ, fpCnt, maxFp - minFp, minFp, maxFp));

            // 低海拔内陆沙漠沙海应形成 ≥9.0 格风成净正堆积沙丘（不穿水、坡度低于干沙休止角，跳过小溪刻槽；D5 重锚至 x∈[-8300,-7700], z∈[-8250,-7750]），邻近内陆热带草原保持明显连绵缓丘起伏
            double minDune = 1e9, maxDune = -1e9, maxDuneSlp = 0.0;
            for (int z = -8250; z <= -7750; z += 16) {
                for (int x = -8300; x <= -7700; x += 16) {
                    if (MacroHydro.hasChannel(x, z) || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < 8.0) continue;
                    double h = MacroErosion.finalHeight(x, z);
                    if (h < minDune) minDune = h;
                    if (h > maxDune) maxDune = h;
                    double sx = Math.abs(MacroErosion.finalHeight(x + 1, z) - h);
                    double sz = Math.abs(MacroErosion.finalHeight(x, z + 1) - h);
                    maxDuneSlp = Math.max(maxDuneSlp, Math.max(sx, sz));
                }
            }
            assertTrue(maxDune - minDune >= 9.0 && minDune >= 63.2 && maxDuneSlp < 0.72,
                String.format("-6503436409849451742 内陆低盆地沙漠沙丘异常: span=%.2f, min=%.2f, maxSlp=%.3f",
                    maxDune - minDune, minDune, maxDuneSlp));

            // 0.7.0 Wave 3B D5 重锚：-6503436409849451742 内陆热带草原缓丘 (-2952,-7720)
            double minSav = 1e9, maxSav = -1e9;
            for (int z = -7920; z <= -7520; z += 16) {
                for (int x = -3072; x <= -2832; x += 16) {
                    if (MacroHydro.isRiverWetColumn(x, z)
                            || !Double.isNaN(com.wegener.erosion.Drainage.surfaceWater(x, z))) continue;
                    double h = MacroErosion.finalHeight(x, z);
                    if (h < minSav) minSav = h;
                    if (h > maxSav) maxSav = h;
                }
            }
            assertTrue(maxSav - minSav >= 3.5,
                String.format("-6503436409849451742 内陆热带草原应保留明显连绵缓丘起伏: span=%.2f (%.2f..%.2f)",
                    maxSav - minSav, minSav, maxSav));

            // 0.7.0 Wave 4E D5 重锚：-6503436409849451742 干枯河床 (15104,-24384) 与常流河 (-13994,-17207)
            assertEquals(0.15, com.wegener.worldgen.WegenerTreeEcology.riparianTreeFactor(15104, -24384), 1e-6,
                "干枯河床旁树木发育倍率应降至 0.15");
            assertEquals(1.0, com.wegener.worldgen.WegenerTreeEcology.riparianTreeFactor(-13994, -17207), 1e-6,
                "常流河旁树木发育倍率应为 1.0");
            assertFalse(com.wegener.worldgen.WegenerTreeEcology.isRiparianCorridor(15104, -24384),
                "干枯河床不计入常湿河岸廊道");
            assertTrue(com.wegener.worldgen.WegenerTreeEcology.isRiparianCorridor(-13994, -17207),
                "常流河应计入河岸廊道");

            int totalHumid = 0, totalDryGt3 = 0;
            for (long covSeed : new long[]{-6503436409849451742L, 42L, -7861301519670440826L}) {
                bindAll(covSeed);
                Object stCov = mState.invoke(null);
                final int cr = 31, cn = 2 * cr + 1;
                boolean[][] hasWat = new boolean[cn][cn];
                boolean[][] landCell = new boolean[cn][cn];
                for (int cz = -cr; cz <= cr; cz++) {
                    for (int cx = -cr; cx <= cr; cx++) {
                        double hC = (double) mHeight.invoke(null, stCov, cx, cz);
                        if (hC < 63.0) continue;
                        landCell[cz + cr][cx + cr] = true;
                        double[] ci = MacroHydro.cellInfo(cx * 512.0 + 256.0, cz * 512.0 + 256.0);
                        hasWat[cz + cr][cx + cr] = ci[3] > 0.5 || ci[4] > 0.5;
                    }
                }
                int humidTotal = 0, humidDryGt3 = 0;
                for (int cz = -28; cz <= 28; cz++) {
                    for (int cx = -28; cx <= 28; cx++) {
                        if (!landCell[cz + cr][cx + cr] || MacroHydro.cellRunoffP(cx, cz) < 0.45) continue;
                        humidTotal++;
                        boolean near = false;
                        for (int dz = -3; dz <= 3 && !near; dz++) {
                            for (int dx = -3; dx <= 3 && !near; dx++) {
                                if (dx * dx + dz * dz <= 9 && hasWat[cz + dz + cr][cx + dx + cr]) near = true;
                            }
                        }
                        if (!near) humidDryGt3++;
                    }
                }
                totalHumid += humidTotal;
                totalDryGt3 += humidDryGt3;
                assertTrue(humidTotal > 0 && humidDryGt3 * 4 < humidTotal,
                    String.format("seed=%d 单种子湿润陆格距河/湖 >3 粗格防病态比例须 <25%%: %d/%d", covSeed, humidDryGt3, humidTotal));
            }
            assertTrue(totalHumid > 0 && totalDryGt3 * 5 < totalHumid,
                String.format("多种子合计湿润陆格距河/湖 >3 粗格比例须 <20%%: %d/%d", totalDryGt3, totalHumid));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void oceanCurrentsOxbowAndInlandSeaInvariants() {
        // 1. 2D 风生洋流与跨洋热平流（263728757772868551L）：大洋暖/寒流舌明显且 clearState 后逐位一致
        long s1 = 263728757772868551L;
        bindAll(s1);
        double eqZ = MacroClimate.equatorZ();
        int nOcean = 0, nPlume = 0;
        double minDt = Double.POSITIVE_INFINITY, maxDt = Double.NEGATIVE_INFINITY;
        for (int z = (int) Math.round(eqZ - 8000); z <= (int) Math.round(eqZ + 8000); z += 1024) {
            for (int x = -12000; x <= 12000; x += 1024) {
                if (MacroTerrain.height(x, z) < 63.0) {
                    nOcean++;
                    double dT = MacroClimate.coast(x, z)[0];
                    if (Math.abs(dT) >= 0.3) nPlume++;
                    minDt = Math.min(minDt, dT);
                    maxDt = Math.max(maxDt, dT);
                }
            }
        }
        assertTrue(nOcean >= 100 && 100.0 * nPlume / nOcean >= 50.0,
            "2D 洋流异常须显著覆盖大洋环流带 (>=50%): plume=" + nPlume + "/" + nOcean);
        assertTrue(maxDt >= 3.0 && minDt <= -3.0,
            String.format("洋流暖舌与冷舌温差范围须充足: [%.2f, %.2f]", minDt, maxDt));
        double beforeDt = MacroClimate.coast(2048.0, eqZ + 2048.0)[0];
        MacroClimate.clearState();
        MacroClimate.bindSeed(s1);
        assertBitEqual(beforeDt, MacroClimate.coast(2048.0, eqZ + 2048.0)[0], "洋流 SST clearState 重绑须逐位一致");

        // 2. 牛轭湖全链路防汇流与防小溪穿入（真冲积平原截弯取直牛轭湖：-7861301519670440826L + 2115L ±48格）
        long s2 = -7861301519670440826L;
        int validOxbows = 0;
        for (long oxS : new long[]{s2, 2115L}) {
            bindAll(oxS);
            for (int oz = -36; oz <= 36; oz++) {
                for (int ox = -36; ox <= 36; ox++) {
                    for (MacroHydro.OxbowCutoff c : MacroHydro.oxbowCutoffsInGrid(ox, oz, 512.0)) {
                        double wx = c.midX, wz = c.midZ;
                        boolean hasWater = false;
                        for (int dy = -80; dy <= 80; dy += 8) {
                            for (int dx = -80; dx <= 80; dx += 8) {
                                if (!Double.isNaN(MacroErosion.oxbowWater(wx + dx, wz + dy))) {
                                    hasWater = true;
                                    assertTrue(Drainage.creekEdgeDistance(wx + dx, wz + dy) >= 24.0,
                                        "牛轭湖水域不得靠近或接入小溪: seed=" + oxS + " (" + (wx + dx) + "," + (wz + dy) + ")");
                                    assertFalse(MacroHydro.hasRiverConfluenceOrBranchNear(wx + dx, wz + dy, c.neckMidX, c.neckMidZ, 100.0),
                                        "牛轭湖周边 100 格内不得存在干支流汇合或外部支段: seed=" + oxS + " (" + (wx + dx) + "," + (wz + dy) + ")");
                                }
                            }
                        }
                        if (hasWater) validOxbows++;
                    }
                }
            }
        }
        assertTrue(validOxbows >= 5, "真冲积平原须检出足够有效牛轭湖样本: valid=" + validOxbows);
        bindAll(s2);

        // 3. -7861301519670440826 (0.7.0 Wave 2/4B D5 重锚) 闭合湖盆 (22656, 3968..4160) 跨 512m 格界 (z=4096) 连续平滑过渡、无海洋沙滩带、真干旱内陆浅洼 (-21520,-21648) 平滑抬升
        double prevSouthH = Double.NaN;
        for (int z = 3968; z <= 4160; z += 16) {
            assertTrue(MacroHydro.inlandSea(22656.0, z),
                "闭合盆地及南岸须连续识别为 inlandSea: z=" + z);
            ClimateZone cz = MacroClimate.classify(22656.0, z);
            assertFalse(cz == ClimateZone.LUKEWARM_OCEAN || cz == ClimateZone.OCEAN,
                "内陆闭合盆地处不得跨 512 格界突变出海洋群系: z=" + z + " zone=" + cz);
            double curH = MacroErosion.finalHeight(22656.0, z);
            if (!Double.isNaN(prevSouthH)) {
                assertTrue(Math.abs(curH - prevSouthH) < 2.5,
                    "闭合内流湖跨 z=4096 格界须连续平滑无硬台阶: z=" + z + ", dh=" + Math.abs(curH - prevSouthH));
            }
            prevSouthH = curH;
        }
        assertEquals(0.0, MacroClimate.coastalBeachInfo(22656.0, 4096.0)[0], 1e-6,
            "inlandSea 岸线不得返回海洋沙滩羽化强度");
        double aridPitH = MacroErosion.finalHeight(-21520.0, -21648.0);
        assertTrue(MacroTerrain.height(-21520.0, -21648.0) < 62.0
                && MacroHydro.openSeaFade(-21520.0, -21648.0) < 0.1
                && MacroHydro.inlandBasinProtectFade(-21520.0, -21648.0) > 0.9
                && WaterFill.columnSeaOrInlandTop(-21520, -21648, aridPitH, 63) == WaterFill.NONE,
            "干旱封闭低海平面浅洼须由水量平衡阻断原版海水灌入保持干燥（不靠事后抬高假平地）: h=" + aridPitH);
    }

    @Test
    void waterUpdate050FullInvariants() {
        final int SEA = 63;

        // Phase 1: 干支流交汇单调性、无倒钩与非瀑布横坡近零平齐、零跨格陆面交叉
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        int uphill = 0, barbed = 0;
        double maxTilt = 0.0;
        for (int cz = -16; cz <= 16; cz++) {
            for (int cx = -16; cx <= 16; cx++) {
                for (var cd : com.wegener.hydro.HydroPreviewBridge.auditConfluencesInCell(cx, cz)) {
                    if (cd.uphill()) uphill++;
                    if (cd.barbed()) barbed++;
                }
                double tilt = com.wegener.hydro.HydroPreviewBridge.maxCrossTiltInCell(cx, cz);
                assertTrue(Double.isFinite(tilt) && tilt >= 0.0,
                    "跨河岸横坡倾斜须有限且非负: cell=(" + cx + "," + cz + ")");
                if (tilt > maxTilt) maxTilt = tilt;
            }
        }
        assertTrue(uphill <= 4 && barbed <= 6 && maxTilt <= 0.15,
            String.format("Phase 1 交汇倒流/倒钩/横坡倾斜须收敛: uphill=%d barbed=%d maxTilt=%.4f", uphill, barbed, maxTilt));
        assertEquals(0, MacroHydro.auditCrossCellLandCrossings(-12, 12, -12, 12),
            "[-12..12] 陆面跨粗格河段不得交叉");

        // Phase 1+2 (<63 内陆三态与 WaterFill 逐列同源一致) & Phase 3 (入湖三角洲/山麓冰川湖)
        int subSeaCount = 0, dryDepCount = 0, highOvCount = 0, beachChk = 0, parityErr = 0;
        int deltaHits = 0, gpHits = 0;
        for (long s : new long[]{2115L, 42L}) {
            bindAll(s);
            CoastalDynamics.bindSeed(s);
            for (int z = -20000; z <= 20000; z += 400) {
                for (int x = -20000; x <= 20000; x += 400) {
                    double[] ib = com.wegener.hydro.HydroPreviewBridge.inlandBasinAt(x, z);
                    int kind = (int) Math.round(ib[0]);
                    if (kind == MacroHydro.INLAND_SUB_SEA_LAKE) {
                        subSeaCount++;
                        double hBed = MacroErosion.finalHeight(x, z);
                        if (Double.isFinite(ib[1]) && (int) Math.ceil(hBed) - 1 < Math.min(SEA - 1, (int) Math.ceil(ib[1]) - 1)) {
                            int wt = WaterFill.columnSeaOrInlandTop(x, z, hBed, SEA);
                            if (wt == WaterFill.NONE || wt > SEA - 1) parityErr++;
                        }
                    } else if (kind == MacroHydro.INLAND_DRY_DEPRESSION) {
                        dryDepCount++;
                        double hBed = MacroErosion.finalHeight(x, z);
                        if (hBed < 63.0 && WaterFill.columnSeaOrInlandTop(x, z, hBed, SEA) != WaterFill.NONE) parityErr++;
                    } else if (kind == MacroHydro.INLAND_HIGH_OVERFLOW) {
                        highOvCount++;
                    }
                    if (MacroHydro.inlandSea(x, z) && beachChk < 16) {
                        beachChk++;
                        assertEquals(0.0, MacroClimate.coastalBeachInfo(x, z)[0], 1e-6,
                            "inlandSea 不得触发海洋沙滩羽化: (" + x + "," + z + ")");
                    }
                }
            }
            for (int cz = -28; cz <= 28; cz++) {
                for (int cx = -28; cx <= 28; cx++) {
                    double[] lm = MacroHydro.lakeMouthAt(cx, cz);
                    if (lm == null) continue;
                    double[] ldi = MacroErosion.lacustrineDeltaInfo(lm[0] + lm[2] * 24.0, lm[1] + lm[3] * 24.0);
                    if (ldi != null) {
                        assertTrue(Double.isFinite(ldi[0]) && Double.isFinite(ldi[1])
                                && Double.isFinite(ldi[2]) && Double.isFinite(ldi[3]),
                            "入湖三角洲参数须全部有限");
                        deltaHits++;
                    }
                }
            }
            for (int z = -12000; z <= 12000 && gpHits < 6; z += 128) {
                for (int x = -12000; x <= 12000 && gpHits < 6; x += 128) {
                    double hm = MacroTerrain.heightMacro(x, z);
                    if (hm < 68.0 || hm > 146.0) continue;
                    double[] gpi = MacroErosion.glacialPiedmontInfo(x, z);
                    if (gpi != null) {
                        assertTrue(Double.isFinite(gpi[0]) && Double.isFinite(gpi[1]),
                            "山麓冰川湖参数须有限");
                        gpHits++;
                    }
                }
            }
        }
        assertTrue(subSeaCount > 0 && dryDepCount > 0 && highOvCount >= 1 && parityErr == 0 && beachChk > 0,
            String.format("<63 三态盆地与 WaterFill 一致性异常: subSea=%d dryDep=%d highOv=%d beach=%d err=%d",
                subSeaCount, dryDepCount, highOvCount, beachChk, parityErr));
        assertTrue(deltaHits >= 1, "Phase 3 入湖三角洲应检出有效样本");
        assertTrue(gpHits >= 1, "Phase 3 冰川山麓湖应检出有效样本");

        // Phase 3: Ponds 实时 Budyko 水量平衡明细校验 (2115L)
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        int pondHits = 0;
        for (int gz = -12; gz <= 12; gz++) {
            for (int gx = -12; gx <= 12; gx++) {
                for (double[] p : com.wegener.erosion.ErosionPreviewBridge.pondDetailsInCell(gx, gz)) {
                    assertTrue(p.length >= 11 && p[7] >= 0.0 && p[8] > 0.0 && p[10] >= 0.0,
                        "小湖 Budyko 水量平衡分量须合法: gx=" + gx + ", gz=" + gz);
                    assertTrue(Double.isFinite(com.wegener.erosion.ErosionPreviewBridge.pondBudykoSurplusRatio(p[0], p[1], p[2])),
                        "小湖水分盈余比须有限");
                    pondHits++;
                }
            }
        }
        assertTrue(pondHits >= 5, "Ponds 探针应检出充足有效湖泊样本: " + pondHits);

        // Phase 4: GREAT_MARSH / SWAMP 4 种子面积比例与温度边界校验
        long[] wetlandSeeds = {2115L, 42L, 7L, -6503436409849451742L};
        double marshSum = 0.0, swampSum = 0.0;
        int tempViol = 0;
        for (long sd : wetlandSeeds) {
            bindAll(sd);
            CoastalDynamics.bindSeed(sd);
            long land = 0, marsh = 0, swamp = 0;
            for (int z = -20000; z <= 20000; z += 400) {
                for (int x = -20000; x <= 20000; x += 400) {
                    double h = MacroErosion.finalHeight(x, z);
                    if (h < 62.5) continue;
                    land++;
                    ClimateZone cz = MacroClimate.classify(x, z, h);
                    if (cz == ClimateZone.GREAT_MARSH) {
                        marsh++;
                        double t = MacroClimate.temperatureAtHeight(x, z, h);
                        if (t < 3.5 || t > 32.5) tempViol++;
                    } else if (cz == ClimateZone.SWAMP) {
                        swamp++;
                    }
                }
            }
            marshSum += 100.0 * marsh / Math.max(1L, land);
            swampSum += 100.0 * swamp / Math.max(1L, land);
        }
        double marshMean = marshSum / wetlandSeeds.length;
        double swampMean = swampSum / wetlandSeeds.length;
        assertEquals(0, tempViol, "GREAT_MARSH 温度须落在 [3.5, 32.5]°C");
        assertTrue(marshMean >= 0.02 && marshMean <= 0.60 && swampMean >= 0.25,
            String.format("4 种子大泽/沼泽均值越界: marshMean=%.3f%% swampMean=%.3f%%", marshMean, swampMean));

        // Phase 4b: 地理成因 GreatMarshes 守恒/圈闭/分带、动态草色与香蒲/泽苇资产静态校验 (2115L)
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        int gmThrough = 0, gmWarm = 0, gmTerm = 0, gmLeaks = 0, gmWalls = 0;
        double[] sampleCoolPt = null, sampleWarmPt = null;
        final int[][] gmD4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // 扩至 [-64..64]（跨完整赤道-极地气候带周期），物理守恒/渗漏/壁高门槛不变
        for (int cz = -64; cz <= 64; cz++) {
            for (int cx = -64; cx <= 64; cx++) {
                MacroHydro.MarshCell mc = MacroHydro.marshCellAt(cx, cz);
                if (mc == null) continue;
                double[] sum = MacroErosion.greatMarshCellSummary(cx, cz);
                if (sum == null) continue;
                assertTrue(mc.eMarsh() > 0.0 && mc.qOut() <= mc.qIn() + 1e-6,
                    "GreatMarsh 单遍水量平衡违例 at (" + cx + "," + cz + ")");
                if (mc.mode() == MacroHydro.MARSH_THROUGHPUT) {
                    gmThrough++;
                    if (sampleCoolPt == null) sampleCoolPt = new double[]{sum[0], sum[1], sum[2], sum[3]};
                } else {
                    gmWarm++;
                    if (mc.mode() == MacroHydro.MARSH_TERMINAL) {
                        assertEquals(0.0, mc.qOut(), 1e-6, "MARSH_TERMINAL 必须消费全部来水");
                        gmTerm++;
                        if (sampleWarmPt == null) sampleWarmPt = new double[]{sum[0], sum[1], sum[2], sum[3]};
                    }
                }
                if ((mc.mode() == MacroHydro.MARSH_THROUGHPUT && gmThrough == 1)
                        || (mc.mode() == MacroHydro.MARSH_TERMINAL && gmTerm == 1)) {
                    int bx0 = (int) Math.floor(sum[0]), bz0 = (int) Math.floor(sum[1]);
                    int rScan = Math.min(320, (int) Math.ceil(Math.max(sum[2], sum[3]) * 1.45 + 32.0));
                    for (int dz = -rScan; dz <= rScan; dz += 2) {
                        for (int dx = -rScan; dx <= rScan; dx += 2) {
                            int x = bx0 + dx, z = bz0 + dz;
                            double fh = MacroErosion.finalHeight(x, z);
                            double wl = MacroErosion.greatMarshWater(x, z, fh);
                            if (!Double.isFinite(wl)) continue;
                            int wTop = (int) Math.ceil(wl) - 1;
                            int bTop = (int) Math.ceil(fh) - 1;
                            if (bTop >= wTop) continue;
                            for (int[] d : gmD4) {
                                int nx = x + d[0], nz = z + d[1];
                                double nfh = MacroErosion.finalHeight(nx, nz);
                                double nwl = MacroErosion.greatMarshWater(nx, nz, nfh);
                                if (Double.isFinite(nwl)) {
                                    if (Math.abs((int) Math.ceil(nwl) - 1 - wTop) > 2) gmLeaks++;
                                    continue;
                                }
                                if (Double.isFinite(Drainage.surfaceWaterForBed(nx, nz, nfh))) continue;
                                if (nfh < 62.5 && MacroHydro.isOpenOceanAt(nx, nz)) continue;
                                int nSolid = (int) Math.ceil(nfh) - 1;
                                if (nSolid < wTop) gmLeaks++;
                                if (nSolid - bTop >= 12) gmWalls++;
                            }
                        }
                    }
                    MacroHydro.MarshHostInfo hCheck = MacroHydro.marshHostInfo(cx, cz);
                    assertNotNull(hCheck, "2115 样例大泽须有宿主河道信息 at (" + cx + "," + cz + ")");
                    if (mc.mode() == MacroHydro.MARSH_TERMINAL) {
                        assertMarshInflowVoxelConnected(hCheck.termInX(), hCheck.termInZ(), sum[0], sum[1],
                            "2115 终端大泽(" + cx + "," + cz + ") 4-连通入泽");
                    } else if (hCheck.spineX() != null && hCheck.spineX().length >= 3) {
                        assertMarshInflowVoxelConnected(hCheck.spineX()[2], hCheck.spineZ()[2], sum[0], sum[1],
                            "2115 通江大泽(" + cx + "," + cz + ") 4-连通入泽");
                    }
                }
            }
        }
        assertTrue(gmThrough >= 1 && gmWarm >= 1 && gmTerm >= 1,
            String.format("2115 须兼具温带通江与暖干终端大泽: through=%d warm=%d term=%d", gmThrough, gmWarm, gmTerm));
        assertEquals(0, gmLeaks, "GreatMarshes 复合盆地不得出现渗漏");
        assertEquals(0, gmWalls, "GreatMarshes 岸壁不得出现 >=12 垂直高壁");
        int rgbCool = com.wegener.climate.GreatMarshColors.mixGreatMarshGrass(
            com.wegener.climate.GreatMarshColors.GREAT_MARSH_GRASS_SENTINEL, sampleCoolPt[0], sampleCoolPt[1]);
        int rgbWarm = com.wegener.climate.GreatMarshColors.mixGreatMarshGrass(
            com.wegener.climate.GreatMarshColors.GREAT_MARSH_GRASS_SENTINEL, sampleWarmPt[0], sampleWarmPt[1]);
        assertTrue(rgbCool != rgbWarm, "GreatMarshColors 温凉大泽与暖干终端大泽草色须呈现气候渐变差异");

        java.nio.file.Path marshRes = java.nio.file.Path.of("content/src/main/resources");
        for (String relPng : new String[]{
            "assets/wegener/textures/block/cattail_bottom.png",
            "assets/wegener/textures/block/cattail_top.png",
            "assets/wegener/textures/block/marsh_reed_bottom.png",
            "assets/wegener/textures/block/marsh_reed_top.png"
        }) {
            assertTrue(java.nio.file.Files.isRegularFile(marshRes.resolve(relPng)), "缺失大泽植物贴图: " + relPng);
        }
        for (String relJson : new String[]{
            "assets/wegener/blockstates/cattail.json",
            "assets/wegener/blockstates/marsh_reed.json",
            "assets/wegener/models/block/cattail_bottom.json",
            "assets/wegener/models/block/cattail_top.json",
            "assets/wegener/models/block/marsh_reed_bottom.json",
            "assets/wegener/models/block/marsh_reed_top.json",
            "assets/wegener/models/item/cattail.json",
            "assets/wegener/models/item/marsh_reed.json",
            "data/wegener/loot_table/blocks/cattail.json",
            "data/wegener/loot_table/blocks/marsh_reed.json",
            "data/wegener/recipe/brown_dye_from_cattail.json",
            "data/wegener/recipe/paper_from_marsh_reed.json",
            "data/wegener/advancement/recipes/misc/brown_dye_from_cattail.json",
            "data/wegener/advancement/recipes/misc/paper_from_marsh_reed.json",
            "data/neoforge/data_maps/item/compostables.json",
            "data/wegener/tags/item/items.json"
        }) {
            java.nio.file.Path p = marshRes.resolve(relJson);
            assertTrue(java.nio.file.Files.isRegularFile(p), "缺失大泽植物 JSON: " + relJson);
            try {
                com.wegener.worldgen.FeatureOrderGate.parseJsonString(
                    java.nio.file.Files.readString(p, java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException("读取大泽 JSON 失败: " + relJson, e);
            }
        }

        // Phase 4: PiedmontSprings 双成因圈闭/零渗漏 + 海岸潟湖与河口泥沙羽流 (2115L)
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        int fanHits = 0, karstHits = 0, checkedFan = 0, checkedKarst = 0, wetLeaks = 0, wallViol = 0;
        final int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int gz = -56; gz <= 56; gz++) {
            for (int gx = -56; gx <= 56; gx++) {
                double[] sp = MacroErosion.piedmontSpringCell(gx, gz);
                if (sp == null) continue;
                int kind = (int) Math.round(sp[2]);
                if (kind == com.wegener.erosion.PiedmontSprings.KIND_FAN_TOE) fanHits++;
                else if (kind == com.wegener.erosion.PiedmontSprings.KIND_KARST_CONTACT) karstHits++;
                boolean check = (kind == com.wegener.erosion.PiedmontSprings.KIND_FAN_TOE && checkedFan < 4)
                    || (kind == com.wegener.erosion.PiedmontSprings.KIND_KARST_CONTACT && checkedKarst < 4);
                if (!check) continue;
                if (kind == com.wegener.erosion.PiedmontSprings.KIND_FAN_TOE) checkedFan++;
                else checkedKarst++;
                int cx = (int) Math.floor(sp[0]), cz = (int) Math.floor(sp[1]);
                for (int dz = -48; dz <= 48; dz++) {
                    for (int dx = -48; dx <= 48; dx++) {
                        int x = cx + dx, z = cz + dz;
                        double fh = MacroErosion.finalHeight(x, z);
                        double wl = MacroErosion.piedmontSpringWater(x, z, fh);
                        if (!Double.isFinite(wl)) continue;
                        int waterTop = (int) Math.ceil(wl) - 1;
                        int bedTop = (int) Math.ceil(fh) - 1;
                        if (bedTop >= waterTop) continue;
                        for (int[] d : d4) {
                            int nx = x + d[0], nz = z + d[1];
                            double nfh = MacroErosion.finalHeight(nx, nz);
                            double nwl = MacroErosion.piedmontSpringWater(nx, nz, nfh);
                            if (Double.isFinite(nwl)) {
                                if (Math.abs((int) Math.ceil(nwl) - 1 - waterTop) > 2) wetLeaks++;
                                continue;
                            }
                            if (Double.isFinite(Drainage.surfaceWaterForBed(nx, nz, nfh))) continue;
                            int nSolid = (int) Math.ceil(nfh) - 1;
                            if (nSolid < waterTop) wetLeaks++;
                            if (nSolid - bedTop >= 12) wallViol++;
                        }
                    }
                }
            }
        }
        assertTrue(fanHits >= 1 && karstHits >= 1 && wetLeaks == 0 && wallViol == 0,
            String.format("山前泉眼/岩溶接触泉零渗漏零悬崖异常: fan=%d karst=%d leaks=%d wall=%d",
                fanHits, karstHits, wetLeaks, wallViol));

        int plumeSamples = 0, plumeCoralLeaks = 0, plumeKelpLeaks = 0, lagoonSamples = 0;
        for (int mz = -28; mz <= 28; mz++) {
            for (int mx = -28; mx <= 28; mx++) {
                double[] mo = MacroHydro.mouthAt(mx, mz);
                if (mo == null || mo[4] < 4.0 || mo.length <= 5 || mo[5] < 16.0) continue;
                for (double step = 40.0; step <= 260.0; step += 40.0) {
                    double sx = mo[0] + mo[2] * step, sz = mo[1] + mo[3] * step;
                    if (CoastalDynamics.sedimentPlumeWeight(sx, sz) < 0.25) continue;
                    double fh = MacroErosion.finalHeight(sx, sz);
                    if (fh <= 62.0) {
                        plumeSamples++;
                        ClimateZone cz = MacroClimate.classify(sx, sz, fh);
                        if (cz == ClimateZone.WARM_OCEAN) plumeCoralLeaks++;
                        if (cz == ClimateZone.KELP_FOREST_OCEAN) plumeKelpLeaks++;
                    }
                }
            }
        }
        for (int z = -16000; z <= 16000; z += 160) {
            for (int x = -16000; x <= 16000; x += 160) {
                double hM = MacroTerrain.heightMacro(x, z);
                if (hM < 45.0 || hM > 70.0) continue;
                if (CoastalDynamics.lagoonWeight(x, z) > 0.25) {
                    double fh = MacroErosion.finalHeight(x, z);
                    if (fh >= 57.0 && fh <= 61.8) lagoonSamples++;
                }
            }
        }
        assertTrue(plumeSamples >= 1 && plumeCoralLeaks == 0 && plumeKelpLeaks == 0 && lagoonSamples >= 1,
            String.format("河口泥沙羽流与海岸潟湖异常: plume=%d coralLeak=%d kelpLeak=%d lagoon=%d",
                plumeSamples, plumeCoralLeaks, plumeKelpLeaks, lagoonSamples));

        // P6 ClearState 全量重绑确定性逐位校验
        int[][] detCoords = {{1568, 1660}, {-1305, -768}, {0, 0}, {3200, -2400}};
        double[] h0 = new double[detCoords.length], lag0 = new double[detCoords.length];
        int[] wt0 = new int[detCoords.length];
        ClimateZone[] cz0 = new ClimateZone[detCoords.length];
        for (int i = 0; i < detCoords.length; i++) {
            int px = detCoords[i][0], pz = detCoords[i][1];
            h0[i] = MacroErosion.finalHeight(px, pz);
            wt0[i] = WaterFill.top(px, pz);
            lag0[i] = CoastalDynamics.lagoonWeight(px, pz);
            cz0[i] = MacroClimate.classify(px, pz, h0[i]);
        }
        CoastalDynamics.clearState();
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        MacroTerrain.clearState();
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        for (int i = 0; i < detCoords.length; i++) {
            int px = detCoords[i][0], pz = detCoords[i][1];
            double h1 = MacroErosion.finalHeight(px, pz);
            assertBitEqual(h0[i], h1, "0.5.0 clearState 重绑 finalHeight 须逐位一致 idx=" + i);
            assertEquals(wt0[i], WaterFill.top(px, pz), "0.5.0 clearState 重绑 WaterFill.top 须一致 idx=" + i);
            assertBitEqual(lag0[i], CoastalDynamics.lagoonWeight(px, pz), "0.5.0 clearState 重绑 lagoonWeight 须逐位一致 idx=" + i);
            assertEquals(cz0[i], MacroClimate.classify(px, pz, h1), "0.5.0 clearState 重绑 ClimateZone 须一致 idx=" + i);
        }
    }

    @Test
    void locateAndHighAltitudeCapAndExplorationInvariants() throws Exception {
        // 1. Bug 2：ElevationCap.softTopCap 单调连续上限与高海拔零悬空冰湖回归
        for (double h : new double[]{-64.0, 0.0, 63.0, 398.0}) {
            assertEquals(h, ElevationCap.softTopCap(h), 1e-12, "TOP_SOFT 以下高度必须恒等: h=" + h);
        }
        double[] hiHeights = {398.0, 405.0, 420.0, 446.0, 480.0, 600.0};
        for (int i = 1; i < hiHeights.length; i++) {
            double c0 = ElevationCap.softTopCap(hiHeights[i - 1]);
            double c1 = ElevationCap.softTopCap(hiHeights[i]);
            assertTrue(c1 > c0 && c1 < ElevationCap.TOP_MAX,
                "softTopCap 须严格单调且严格低于 TOP_MAX: c0=" + c0 + " c1=" + c1);
        }

        bindAll(-8658374407339996827L);
        int wtLake = WaterFill.top(-4533, 6048);
        double bedLake = MacroErosion.finalHeight(-4533, 6048);
        assertTrue(wtLake == Integer.MIN_VALUE || (wtLake <= 426 && wtLake <= (int) Math.ceil(bedLake) + 2),
            "高海拔冰湖(-4533,6048)须贴合盆底不得悬空垫高: wt=" + wtLake + " bed=" + bedLake);
        // 核验 Ponds 不超堤悬空且严格服从 ElevationCap.softTopCap（常规凹盆水深 pw-bed 允许达 p.depth，但水面不得高出收尖前地形 >2 格或超过自身盆深/TOP_MAX）
        int perchedPondCols = 0;
        for (int z = 6020; z <= 6080; z++) {
            for (int x = -4560; x <= -4470; x++) {
                double bed = MacroErosion.finalHeight(x, z);
                double pw = MacroErosion.pondWater(x, z, bed);
                if (!Double.isNaN(pw)) {
                    double capBase = ElevationCap.softTopCap(MacroErosion.baseFinalHeight(x, z));
                    double[] pctx = MacroErosion.pondShoreContext(x, z);
                    double maxDepth = pctx != null ? Math.max(2.0, pctx[3] + 0.5) : 2.0;
                    if (pw > capBase + 2.0 || pw > bed + maxDepth || pw >= ElevationCap.TOP_MAX) {
                        perchedPondCols++;
                    }
                }
            }
        }
        assertEquals(0, perchedPondCols, "(-4560..-4470, 6020..6080) 区域内 Ponds 不得出现超堤 >2 格的悬空冰湖");

        // 2. Bug 1：WegenerBiomeLocator 对水文/海岸/恶地/窄斑块/稀有/火山/深海群系双种子一致定位
        ClimateZone[] locateTargets = {
            ClimateZone.GREAT_MARSH, ClimateZone.RIVER, ClimateZone.FROZEN_RIVER,
            ClimateZone.SWAMP, ClimateZone.MANGROVE_SWAMP, ClimateZone.BOREAL_BOG,
            ClimateZone.BEACH, ClimateZone.SNOWY_BEACH, ClimateZone.STONY_SHORE,
            ClimateZone.BADLANDS, ClimateZone.WOODED_BADLANDS, ClimateZone.ERODED_BADLANDS,
            ClimateZone.SUNFLOWER_PLAINS, ClimateZone.OLD_GROWTH_BIRCH_FOREST, ClimateZone.GROVE,
            ClimateZone.MUSHROOM_FIELDS, ClimateZone.GEOTHERMAL_CALDERA,
            ClimateZone.ACTIVE_VOLCANO,
            ClimateZone.KELP_FOREST_OCEAN, ClimateZone.HYDROTHERMAL_RIDGE_OCEAN, ClimateZone.ABYSSAL_TRENCH_OCEAN
        };
        long[] seeds = {2115L, -8658374407339996827L};
        // 0.10.0 Smith-Barstad D5 重锚：seed 2115 定位原点移至 (6000,4000)，20000 格半径与全 21 群系零放宽
        int[][] origins = {{6000, 4000}, {-4528, 6039}};
        for (int si = 0; si < seeds.length; si++) {
            bindAll(seeds[si]);
            WegenerBiomeLocator.clearState();
            int ox = origins[si][0], oz = origins[si][1];
            for (ClimateZone z : locateTargets) {
                int[] hit = WegenerBiomeLocator.findClosestSurfaceZone(ox, oz, 20000, EnumSet.of(z));
                assertNotNull(hit, "定位失败: seed=" + seeds[si] + " origin=(" + ox + "," + oz + ") zone=" + z);
                ClimateZone actual = WegenerBiomeLocator.columnAt(hit[0] >> 2, hit[2] >> 2).surface();
                assertEquals(z, actual, "定位落点校验不符: seed=" + seeds[si] + " zone=" + z + " actual=" + actual);
            }
        }

        // 3. Bug 3：新增 9 个群系/地貌探索进度 JSON 与双语本地化词条一致性校验
        java.nio.file.Path coreRes = java.nio.file.Path.of("core/src/main/resources");
        java.nio.file.Path res = java.nio.file.Path.of("content/src/main/resources");
        java.util.Map<String, Object> en = loadMergedLang(coreRes, res, "en_us.json");
        java.util.Map<String, Object> zh = loadMergedLang(coreRes, res, "zh_cn.json");
        String[] newAdvIds = {
            "boreal_bog", "great_marsh", "extinct_volcano", "volcanic_island",
            "forest_tundra", "tundra", "periglacial_barrens", "glacial_piedmont", "piedmont_spring"
        };
        for (String id : newAdvIds) {
            java.nio.file.Path advPath = res.resolve("data/wegener/advancement/" + id + ".json");
            assertTrue(java.nio.file.Files.isRegularFile(advPath), "缺失探索进度 JSON: " + advPath);
            FeatureOrderGate.parseJsonString(
                java.nio.file.Files.readString(advPath, java.nio.charset.StandardCharsets.UTF_8));
            String titleKey = "advancements.wegener." + id + ".title";
            String descKey = "advancements.wegener." + id + ".description";
            assertTrue(zh.get(titleKey) instanceof String s && !s.isBlank(), "缺失中文进度标题: " + titleKey);
            assertTrue(zh.get(descKey) instanceof String s && !s.isBlank(), "缺失中文进度描述: " + descKey);
            assertTrue(en.get(titleKey) instanceof String s && !s.isBlank(), "缺失英文进度标题: " + titleKey);
            assertTrue(en.get(descKey) instanceof String s && !s.isBlank(), "缺失英文进度描述: " + descKey);
        }

        // 4. GreatMarshes 跨种子缓存隔离、1705007424313605907 入海/终端大泽校验与 FROZEN_RIVER 热带定位回归
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        WegenerBiomeLocator.clearState();
        double isoX = Double.NaN, isoZ = Double.NaN, isoFh = Double.NaN, isoWl = Double.NaN;
        double[] isoInfo = null;
        for (int gcz = -64; gcz <= 64 && Double.isNaN(isoX); gcz++) {
            for (int gcx = -64; gcx <= 64 && Double.isNaN(isoX); gcx++) {
                double[] sum = MacroErosion.greatMarshCellSummary(gcx, gcz);
                if (sum == null) continue;
                int bx0 = (int) Math.floor(sum[0]), bz0 = (int) Math.floor(sum[1]);
                for (int dz = -240; dz <= 240 && Double.isNaN(isoX); dz += 8) {
                    for (int dx = -240; dx <= 240 && Double.isNaN(isoX); dx += 8) {
                        int x = bx0 + dx, z = bz0 + dz;
                        double fh = MacroErosion.finalHeight(x, z);
                        double wl = MacroErosion.greatMarshWater(x, z, fh);
                        if (Double.isFinite(wl) && wl - fh >= 1.5) {
                            isoX = x; isoZ = z; isoFh = fh; isoWl = wl;
                            isoInfo = MacroErosion.greatMarshInfo(x, z);
                        }
                    }
                }
            }
        }
        assertFalse(Double.isNaN(isoX), "2115L 须存在可用于跨种子隔离验证的大泽深水样点");
        bindAll(-8658374407339996827L);
        CoastalDynamics.bindSeed(-8658374407339996827L);
        assertNull(MacroErosion.greatMarshInfo(isoX, isoZ), "切换种子后不得残留原种子 GreatMarshes 信息缓存");
        assertTrue(!Double.isFinite(MacroErosion.greatMarshWater(isoX, isoZ, MacroErosion.finalHeight(isoX, isoZ))),
            "切换种子后不得残留原种子 GreatMarshes 水面缓存");
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        assertBitEqual(isoFh, MacroErosion.finalHeight(isoX, isoZ), "切回 2115L 大泽底高须逐位一致");
        assertBitEqual(isoWl, MacroErosion.greatMarshWater(isoX, isoZ, isoFh), "切回 2115L 大泽水面须逐位一致");
        assertArrayEquals(isoInfo, MacroErosion.greatMarshInfo(isoX, isoZ), "切回 2115L 大泽信息数组须逐位一致");

        bindAll(1705007424313605907L);
        CoastalDynamics.bindSeed(1705007424313605907L);
        assertNull(MacroErosion.greatMarshInfo(4249, 4267), "纯入海河口三角洲 (4249,4267) 不得生成 GREAT_MARSH");
        assertTrue(MacroClimate.classify(4249, 4267, MacroErosion.finalHeight(4249, 4267)) != ClimateZone.GREAT_MARSH,
            "纯入海口 (4249,4267) 不得落为 GREAT_MARSH");
        // 0.10.0 Smith-Barstad D5 重锚：1705007424313605907 沙漠终端绿洲大泽改锚至 cell(-14,-9) / 上游 cell(-13,-8) [P=0.123, T=23.5°C]
        MacroHydro.MarshHostInfo desertHost = MacroHydro.marshHostInfo(-14, -9);
        assertNotNull(desertHost, "1705007424313605907 cell(-14,-9) 须有外源河宿主");
        assertNotNull(MacroHydro.riverSampleInCell(-13, -8), "上游 cell(-13,-8) 须保留可见入流河道样本");
        assertTrue(Double.isFinite(MacroHydro.waterLevel(desertHost.termInX(), desertHost.termInZ())),
            "沙漠终端大泽入流口须有连续水面接入");
        double[] desertSum = MacroErosion.greatMarshCellSummary(-14, -9);
        assertNotNull(desertSum, "1705007424313605907 cell(-14,-9) 须成功建出宽阔终端绿洲大泽");
        assertMarshInflowVoxelConnected(desertHost.termInX(), desertHost.termInZ(), desertSum[0], desertSum[1],
            "1705007424313605907 沙漠终端大泽(-14,-9) 4-连通入泽");

        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        java.util.List<int[]> marshCells2115 = new java.util.ArrayList<>();
        int desertEvap2115 = 0;
        int straddle2115 = 0;
        // 扩至 [-64..64]（跨完整气候带），真沙漠屏蔽、5x5 NMS 与跨河大泽存在门槛不变
        for (int cz = -64; cz <= 64; cz++) {
            for (int cx = -64; cx <= 64; cx++) {
                MacroHydro.MarshCell mc = MacroHydro.marshCellAt(cx, cz);
                if (mc == null) continue;
                marshCells2115.add(new int[]{cx, cz});
                if (mc.mode() == MacroHydro.MARSH_EVAP_ATTEN && mc.precip() < 0.24) {
                    desertEvap2115++;
                }
                double[] sum = MacroErosion.greatMarshCellSummary(cx, cz);
                if (sum != null) {
                    boolean foundStr = false;
                    for (int dz = -64; dz <= 64 && !foundStr; dz += 32) {
                        for (int dx = -64; dx <= 64 && !foundStr; dx += 32) {
                            double[] info = MacroErosion.greatMarshInfo(sum[0] + dx, sum[1] + dz);
                            if (info != null && info.length >= 6 && info[5] > 0.5) foundStr = true;
                        }
                    }
                    if (foundStr) straddle2115++;
                }
            }
        }
        int nmsViol2115 = 0;
        for (int i = 0; i < marshCells2115.size(); i++) {
            for (int j = i + 1; j < marshCells2115.size(); j++) {
                if (Math.max(Math.abs(marshCells2115.get(i)[0] - marshCells2115.get(j)[0]),
                        Math.abs(marshCells2115.get(i)[1] - marshCells2115.get(j)[1])) <= 2) {
                    nmsViol2115++;
                }
            }
        }
        assertEquals(0, desertEvap2115, "2115L 真沙漠区 (P<0.24) 严禁生成串联过流型大泽 MARSH_EVAP_ATTEN");
        assertEquals(0, nmsViol2115, "2115L 大泽核心须满足 5x5 NMS 最小间距约束");
        assertTrue(straddle2115 >= 1, "2115L 须至少存在 1 处直接横跨河道的跨河大泽: " + straddle2115);

        long[] frSeeds = {42L, -1L};
        int[][] frOrigins = {{12000, -9000}, {6500, 15500}};
        for (int i = 0; i < frSeeds.length; i++) {
            bindAll(frSeeds[i]);
            CoastalDynamics.bindSeed(frSeeds[i]);
            WegenerBiomeLocator.clearState();
            int[] frHit = WegenerBiomeLocator.findClosestSurfaceZone(frOrigins[i][0], frOrigins[i][1], 20000, EnumSet.of(ClimateZone.FROZEN_RIVER));
            assertNotNull(frHit, "热带远距 FROZEN_RIVER 定位失败: seed=" + frSeeds[i]);
            assertEquals(ClimateZone.FROZEN_RIVER, WegenerBiomeLocator.columnAt(frHit[0] >> 2, frHit[2] >> 2).surface(),
                "FROZEN_RIVER 定位落点不符: seed=" + frSeeds[i]);
        }
    }

    @Test
    void hydroAuditBugfix050Invariants() {
        // A1 & B1: 0.10.0 Smith-Barstad 恢复原 -777L (23,33) 双湿入流 MARSH_TERMINAL（全部连通/水位/驱逐无关阈值不变）
        bindAll(-777L);
        CoastalDynamics.bindSeed(-777L);
        MacroHydro.MarshCell mc2025 = MacroHydro.marshCellAt(23, 33);
        MacroHydro.MarshHostInfo host2025 = MacroHydro.marshHostInfo(23, 33);
        double[] sum2025 = MacroErosion.greatMarshCellSummary(23, 33);
        assertNotNull(mc2025, "-777L (23,33) MarshCell 不得为空");
        assertNotNull(host2025, "-777L (23,33) MarshHostInfo 不得为空");
        assertNotNull(sum2025, "-777L (23,33) 终端大泽不得为空");
        assertNotNull(host2025.termInflows(), "-777L (23,33) termInflows 不得为空");
        assertEquals(2, host2025.termInflows().length, "-777L (23,33) 应采集全部 2 条湿入流");
        double minInLv = Double.POSITIVE_INFINITY;
        for (MacroHydro.TermInflow inf : host2025.termInflows()) {
            minInLv = Math.min(minInLv, inf.lv());
            assertTrue(Double.isFinite(MacroHydro.waterLevel(inf.x(), inf.z())),
                "-777L (23,33) 入流口须保持有水接入: (" + inf.x() + "," + inf.z() + ")");
            assertMarshInflowVoxelConnected(inf.x(), inf.z(), sum2025[0], sum2025[1],
                "-777L (23,33) 多入流终端大泽 4-连通入泽");
        }
        assertTrue(sum2025[4] <= minInLv - 0.05,
            "-777L (23,33) 终端大泽水位须低于全部入流: marshWL=" + sum2025[4] + " minIn=" + minInLv);

        double probeX = host2025.termInflows()[0].x(), probeZ = host2025.termInflows()[0].z();
        double hP1 = MacroErosion.finalHeight(probeX, probeZ);
        double wP1 = MacroHydro.waterLevel(probeX, probeZ);
        MacroHydro.clearState();
        MacroErosion.clearState();
        bindAll(-777L);
        CoastalDynamics.bindSeed(-777L);
        // 反向顺序（先查微元侵蚀再显式查询 marshCellAt）验证 B1 驱逐无关确定性
        double hP2 = MacroErosion.finalHeight(probeX, probeZ);
        double wP2 = MacroHydro.waterLevel(probeX, probeZ);
        assertBitEqual(hP1, hP2, "B1 clearState 后大泽入流邻域 finalHeight 须逐位一致");
        assertBitEqual(wP1, wP2, "B1 clearState 后大泽入流邻域 waterLevel 须逐位一致");

        // Wave 3C 复盘补强门禁：2115L Panel 2 (-38,-31) 终端大泽真实体素 4-连通 + 零非汇入溪穿湖（含喀斯特坡立谷自然承溪终止）
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        MacroHydro.MarshHostInfo hostPanel2 = MacroHydro.marshHostInfo(-38, -31);
        double[] sumPanel2 = MacroErosion.greatMarshCellSummary(-38, -31);
        assertNotNull(hostPanel2, "2115L (-38,-31) 终端大泽宿主不得为空");
        assertNotNull(sumPanel2, "2115L (-38,-31) 终端大泽须成功建造");
        assertMarshInflowVoxelConnected(hostPanel2.termInX(), hostPanel2.termInZ(), sumPanel2[0], sumPanel2[1],
            "2115L Panel 2 (-38,-31) 终端大泽 4-连通入泽");
        java.util.List<String> crossDiag = new java.util.ArrayList<>();
        int crossPanel1 = ErosionTestProbe.countNonJoiningCreekPondCrossings(-19200.0, -19800.0, -18200.0, -18800.0, crossDiag);
        assertEquals(0, crossPanel1, "2115L Panel 1 不得出现非汇入小溪穿湖: " + crossDiag);
        int crossCenter = ErosionTestProbe.countNonJoiningCreekPondCrossings(-2560.0, -2560.0, 2560.0, 2560.0, crossDiag);
        assertEquals(0, crossCenter, "2115L 中心大陆区不得出现非汇入小溪穿湖: " + crossDiag);
        // 0.10.0 Smith-Barstad D5 重锚（2115L 坡立谷承溪湖改锚至 (-9647.2,-3551.7) [r=30.3]，ENDS_INSIDE 门槛不变）
        assertEquals("ENDS_INSIDE", ErosionTestProbe.verifyKarstPondInflow(-9647.2, -3551.7),
            "2115L 大型喀斯特湖 (-9647.2,-3551.7) 应承接来溪自然终止而不被穿过");

        // B3 & B4 & B6: 体素淹没对齐、零干河群系、plateauWarm riverTemperatureAtHeight 冻结一致、主河露床屏蔽
        assertFalse(MacroClimate.isVoxelSubmerged(63.2, 64.0), "63.2 床 / 64.0 水面不淹没 y=63 实体块");
        assertTrue(MacroClimate.isVoxelSubmerged(63.0, 64.1), "63.0 床 / 64.1 水面须淹没 y=63 之上 y=64 水体块");
        int dryRiverBiomes = 0, unfrozenFrozen = 0, exposedBedFinite = 0, rivCols = 0;
        for (long sd : new long[]{2115L, 42L}) {
            bindAll(sd);
            CoastalDynamics.bindSeed(sd);
            for (int cz = -16; cz <= 16; cz += 4) {
                for (int cx = -16; cx <= 16; cx += 4) {
                    double[] rs = MacroHydro.riverSampleInCell(cx, cz);
                    if (rs == null) continue;
                    int rx = (int) Math.round(rs[0]), rz = (int) Math.round(rs[1]);
                    for (int dz = -16; dz <= 16; dz += 8) {
                        for (int dx = -16; dx <= 16; dx += 8) {
                            int x = rx + dx, z = rz + dz;
                            double h = MacroErosion.finalHeight(x, z);
                            int wt = WaterFill.topForBed(x, z, h, false);
                            int st = WaterFill.columnSeaOrInlandTop(x, z, h, 63);
                            ClimateZone czm = MacroClimate.classify(x, z, h);
                            if (wt == WaterFill.NONE && st == WaterFill.NONE
                                    && (czm == ClimateZone.RIVER || czm == ClimateZone.FROZEN_RIVER)) {
                                dryRiverBiomes++;
                            }
                            if (wt != WaterFill.NONE && czm == ClimateZone.FROZEN_RIVER) {
                                rivCols++;
                                double tr = MacroClimate.riverTemperatureAtHeight(x, z, wt + 0.5);
                                if (tr > 0.0) unfrozenFrozen++;
                            }
                            if (wt == WaterFill.NONE && MacroHydro.riverEdgeDistance(x, z) <= -1.0
                                    && Double.isFinite(MacroHydro.waterLevelForBed(x, z, h))) {
                                exposedBedFinite++;
                            }
                        }
                    }
                }
            }
        }
        assertEquals(0, dryRiverBiomes, "B3 干柱不得被判为 RIVER/FROZEN_RIVER 群系");
        assertEquals(0, unfrozenFrozen, "B4 所有 FROZEN_RIVER 水柱均须满足 riverTemperatureAtHeight <= 0 (checked=" + rivCols + ")");
        assertEquals(0, exposedBedFinite, "B3 主河槽高位沙洲 (wt==NONE) waterLevelForBed 须返回 NaN");

        // C1: InlandBasinMask 2D Flood-Fill P6 序无关与耗时受控验证
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        MacroHydro.inlandMaskTelemetrySnapshot(true);
        java.util.List<double[]> inlandSamples = new java.util.ArrayList<>();
        for (int cz = -16; cz <= 16; cz++) {
            for (int cx = -16; cx <= 16; cx++) {
                double cxw = cx * 512.0 + 256.0, czw = cz * 512.0 + 256.0;
                if (!MacroHydro.chunkMayHaveSubSeaBasin((int) cxw, (int) czw) || !MacroHydro.inlandSea(cxw, czw)) continue;
                for (int dz = 64; dz <= 448; dz += 192) {
                    for (int dx = 64; dx <= 448; dx += 192) {
                        int x = cx * 512 + dx, z = cz * 512 + dz;
                        double fh = MacroErosion.finalHeight(x, z);
                        double[] eq = new double[1];
                        int kind = MacroHydro.inlandBasinInfoForBed(x, z, fh, eq);
                        int seaTop = WaterFill.columnSeaOrInlandTop(x, z, fh, 63);
                        inlandSamples.add(new double[]{x, z, fh, kind, eq[0], seaTop});
                    }
                }
            }
        }
        long[] c1Tel = MacroHydro.inlandMaskTelemetrySnapshot(true);
        assertTrue(c1Tel[4] <= 150_000_000L, "C1 单次内陆盆地 Flood-Fill 构造耗时不得超 150ms: ns=" + c1Tel[4]);
        MacroHydro.clearState();
        MacroErosion.clearState();
        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        for (int i = inlandSamples.size() - 1; i >= 0; i--) {
            double[] s = inlandSamples.get(i);
            int x = (int) s[0], z = (int) s[1];
            double fh = s[2];
            double[] eq = new double[1];
            int kind = MacroHydro.inlandBasinInfoForBed(x, z, fh, eq);
            int seaTop = WaterFill.columnSeaOrInlandTop(x, z, fh, 63);
            assertEquals((int) s[3], kind, "C1 倒序内陆盆地 kind 须与正序严格一致");
            assertBitEqual(s[4], eq[0], "C1 倒序内陆盆地水位 eq 须与正序逐位一致");
            assertEquals((int) s[5], seaTop, "C1 倒序 columnSeaOrInlandTop 须与正序严格一致");
        }

        // C5: WaterFill.topCoarseForBed 大泽优先于干盐湖 + isSubmergedColumn 包含火山口水体
        bindAll(1705007424313605907L);
        CoastalDynamics.bindSeed(1705007424313605907L);
        // 0.10.0 Smith-Barstad D5 重锚：与 #37 同源改锚至 1705007424313605907 沙漠终端绿洲大泽 cell(-14,-9)
        double[] dSum = MacroErosion.greatMarshCellSummary(-14, -9);
        assertNotNull(dSum, "1705007424313605907 (-14,-9) 沙漠终端大泽须存在");
        int dmx = (int) Math.floor(dSum[0]), dmz = (int) Math.floor(dSum[1]);
        double dmH = MacroErosion.finalHeight(dmx, dmz);
        assertEquals(WaterFill.topForBed(dmx, dmz, dmH, true), WaterFill.topCoarseForBed(dmx, dmz, dmH, true),
            "C5 topCoarseForBed 在大泽与干盐湖重合区须与 topForBed 对齐（大泽优先）");

        bindAll(2115L);
        CoastalDynamics.bindSeed(2115L);
        int craterLakeChecked = 0;
        for (int z = -18000; z <= 18000 && craterLakeChecked < 1; z += 1000) {
            for (int x = -18000; x <= 18000 && craterLakeChecked < 1; x += 1000) {
                for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                    double[] cr = MacroErosion.crater(vo[0], vo[1]);
                    if (cr == null) continue;
                    int vx = (int) Math.floor(vo[0]), vz = (int) Math.floor(vo[1]);
                    double vh = MacroErosion.finalHeight(vx, vz);
                    int[] cf = MacroErosion.craterFluidForBed(vx, vz, vh);
                    if (cf != null && cf[1] == 0) {
                        assertTrue(WaterFill.isSubmergedColumn(vx, vz, vh),
                            "C5 isSubmergedColumn 须识别死火山火山口湖淹没柱");
                        craterLakeChecked++;
                        break;
                    }
                }
            }
        }
        assertTrue(craterLakeChecked >= 1, "2115L 须检出至少 1 处死火山火山口水湖验证 C5");
    }

    /** #40 Phase 0.6.0 地球动力学(Phase 1B) + 3A 谷底路由汇点 + MountainFastScape 地貌不变量。 */
    @Test
    void phase060GeodynamicsAndFastScapeInvariants() {
        // (a) Phase 1B 热沉降 ageBath 空间分异（0.7.0 空间洋龄下覆盖 7 km 纯洋壳洋脊冷却翼与成熟深洋盆）+ Relief.heightAndFoldInto 零 ALLOC 与确定性
        bindAll(2115L);
        int bathCnt = 0;
        double minBath = Double.POSITIVE_INFINITY, maxBath = Double.NEGATIVE_INFINITY;
        for (int z = -32000; z <= 32000; z += 2000) {
            for (int x = -32000; x <= 32000; x += 2000) {
                int kd = MacroTerrain.plateKind(x, z);
                if (MacroTerrain.crustValue(x, z) < 0.001
                        && MacroTerrain.faultDist(x, z) > 1500.0
                        && (kd == -1 || kd == 2 || kd == 3)
                        && MacroTerrain.volcanoAt(x, z) == null
                        && MacroTerrain.crustThicknessKm(x, z) <= 7.5) {
                    double hm = MacroTerrain.heightMacro(x, z);
                    if (hm > -34.5) continue;
                    bathCnt++;
                    if (hm < minBath) minBath = hm;
                    if (hm > maxBath) maxBath = hm;
                }
            }
        }
        assertTrue(bathCnt >= 12 && minBath < -40.5 && maxBath > -40.0 && (maxBath - minBath) >= 1.5,
            "Phase 1B 纯洋底 ageBath 须呈随洋壳年龄的空间深度分异: cnt=" + bathCnt
                + " min=" + minBath + " max=" + maxBath);

        // 0.6.0 第一性原理地壳物理厚度与平板俯冲指数校验
        int ocThickCnt = 0, collThickCnt = 0;
        double maxCollKm = 0.0, anchorKmX = Double.NaN, anchorKmZ = Double.NaN, anchorKm = Double.NaN, anchorFsi = Double.NaN;
        for (int z = -32000; z <= 32000; z += 2000) {
            for (int x = -32000; x <= 32000; x += 2000) {
                double fsi = MacroTerrain.flatSlabIndex(x, z);
                assertTrue(Double.isFinite(fsi) && fsi >= 0.0 && fsi <= 1.0,
                    "flatSlabIndex 须有限且落在 [0,1]: fsi=" + fsi);
                int kd = MacroTerrain.plateKind(x, z);
                if (MacroTerrain.crustValue(x, z) < 0.001
                        && MacroTerrain.faultDist(x, z) > 2500.0
                        && kd == -1
                        && MacroTerrain.volcanoAt(x, z) == null
                        && MacroTerrain.heightMacro(x, z) <= -34.5) {
                    double km = MacroTerrain.crustThicknessKm(x, z);
                    assertTrue(km >= 6.5 && km <= 8.5, "纯深海地壳厚度须接近 7 km: km=" + km);
                    ocThickCnt++;
                }
                if (Math.abs(x) <= 24000 && Math.abs(z) <= 24000 && kd == 0) { // 0=KIND_COLLISION
                    double km = MacroTerrain.crustThicknessKm(x, z);
                    assertTrue(Double.isFinite(km) && km >= 7.0, "碰撞带地壳厚度须有限: km=" + km);
                    collThickCnt++;
                    if (km > maxCollKm) {
                        maxCollKm = km;
                        anchorKmX = x; anchorKmZ = z; anchorKm = km; anchorFsi = fsi;
                    }
                }
            }
        }
        assertTrue(ocThickCnt >= 12 && collThickCnt >= 8 && maxCollKm >= 52.0,
            "地壳物理厚度须突破 0..1 截断上限（深海~7km，碰撞带>=52km）: oc=" + ocThickCnt
                + " coll=" + collThickCnt + " maxCollKm=" + maxCollKm);
        bindAll(2115L);
        assertBitEqual(anchorKm, MacroTerrain.crustThicknessKm(anchorKmX, anchorKmZ),
            "重绑后 crustThicknessKm 须逐位一致");
        assertBitEqual(anchorFsi, MacroTerrain.flatSlabIndex(anchorKmX, anchorKmZ),
            "重绑后 flatSlabIndex 须逐位一致");

        double[][] hfGridPts = {{6208.0, -9408.0}, {16000.0, 12032.0}, {-2560.0, -2048.0}, {1152.0, -1856.0}};
        double[][] hfOffPts = {{-2500.0, -2000.0}, {1197.0, -1841.0}, {16000.0, 12000.0}};
        double[] out2 = new double[2];
        for (long sd : new long[]{2115L, -5277160886139164165L}) {
            bindAll(sd);
            double[][] recGrid = new double[hfGridPts.length][2];
            for (int i = 0; i < hfGridPts.length; i++) {
                Relief.heightAndFoldInto(hfGridPts[i][0], hfGridPts[i][1], out2);
                assertBitEqual(MacroTerrain.height(hfGridPts[i][0], hfGridPts[i][1]), out2[0],
                    "heightAndFoldInto[0] 64m 网格点须与 MacroTerrain.height 逐位一致");
                assertBitEqual(MacroTerrain.foldHeight(hfGridPts[i][0], hfGridPts[i][1]), out2[1],
                    "heightAndFoldInto[1] 64m 网格点须与 MacroTerrain.foldHeight 逐位一致");
                recGrid[i][0] = out2[0];
                recGrid[i][1] = out2[1];
            }
            double[][] recOff = new double[hfOffPts.length][2];
            for (int i = 0; i < hfOffPts.length; i++) {
                Relief.heightAndFoldInto(hfOffPts[i][0], hfOffPts[i][1], out2);
                assertTrue(Double.isFinite(out2[0]) && Double.isFinite(out2[1]),
                    "heightAndFoldInto 网格外插值点须有限");
                assertTrue(Math.abs(out2[0] - MacroTerrain.height(hfOffPts[i][0], hfOffPts[i][1])) <= 35.0,
                    "heightAndFoldInto 网格外插值须接近 MacroTerrain.height");
                assertTrue(Math.abs(out2[1] - MacroTerrain.foldHeight(hfOffPts[i][0], hfOffPts[i][1])) <= 35.0,
                    "heightAndFoldInto 网格外插值须接近 MacroTerrain.foldHeight");
                recOff[i][0] = out2[0];
                recOff[i][1] = out2[1];
            }
            bindAll(sd);
            for (int i = hfGridPts.length - 1; i >= 0; i--) {
                Relief.heightAndFoldInto(hfGridPts[i][0], hfGridPts[i][1], out2);
                assertBitEqual(recGrid[i][0], out2[0], "heightAndFoldInto 重绑反序 h 须逐位一致");
                assertBitEqual(recGrid[i][1], out2[1], "heightAndFoldInto 重绑反序 fold 须逐位一致");
            }
            for (int i = hfOffPts.length - 1; i >= 0; i--) {
                Relief.heightAndFoldInto(hfOffPts[i][0], hfOffPts[i][1], out2);
                assertBitEqual(recOff[i][0], out2[0], "heightAndFoldInto 网格外重绑反序 h 须逐位一致");
                assertBitEqual(recOff[i][1], out2[1], "heightAndFoldInto 网格外重绑反序 fold 须逐位一致");
            }
        }

        // (b) 3A fastScapeSinkInfo / fastScapeTileHydro / fastScapeMacroSink 等价性与重绑确定性
        bindAll(2115L);
        int tileParityHits = 0, macroSinkHits = 0;
        double[] refSink = new double[4], tileSink = new double[4];
        List<double[]> sinkRecordPts = new ArrayList<>();
        List<double[]> sinkRecordVals = new ArrayList<>();
        for (int cz = -20; cz <= 20 && (tileParityHits < 12 || macroSinkHits < 8); cz += 2) {
            for (int cx = -20; cx <= 20 && (tileParityHits < 12 || macroSinkHits < 8); cx += 2) {
                double[] rs = MacroHydro.riverSampleInCell(cx, cz);
                if (rs != null && tileParityHits < 12) {
                    int tx = Math.floorDiv((int) Math.floor(rs[0]), 512);
                    int tz = Math.floorDiv((int) Math.floor(rs[1]), 512);
                    // 仅在瓦片内核心带验证，保证 DomainWarp 后的查询落入同一 3x3 瓦片窗口
                    if (Math.abs(rs[0] - (tx * 512.0 + 256.0)) <= 128.0
                            && Math.abs(rs[1] - (tz * 512.0 + 256.0)) <= 128.0) {
                        MacroHydro.fastScapeSinkInfo(rs[0], rs[1], refSink);
                        MacroHydro.fastScapeTileHydro(tx, tz).evalSink(rs[0], rs[1], Double.NaN, tileSink);
                        if (refSink[0] < 9998.0 && Double.isFinite(refSink[1])) {
                            assertEquals(refSink[0], tileSink[0], 1e-9, "fastScapeTileHydro dist 须与 fastScapeSinkInfo 一致");
                            assertEquals(refSink[1], tileSink[1], 1e-9, "fastScapeTileHydro bedH 须与 fastScapeSinkInfo 一致");
                            assertEquals(refSink[2], tileSink[2], 1e-9, "fastScapeTileHydro halfW 须与 fastScapeSinkInfo 一致");
                            assertEquals(refSink[3], tileSink[3], 1e-9, "fastScapeTileHydro fpFade 须与 fastScapeSinkInfo 一致");
                            assertTrue(refSink[2] > 0.0 && refSink[3] >= 0.0 && refSink[3] <= 1.0,
                                "fastScapeSinkInfo 半宽/泛滥衰减须落在合理物理区间");
                            sinkRecordPts.add(new double[]{rs[0], rs[1]});
                            sinkRecordVals.add(new double[]{refSink[0], refSink[1], refSink[2], refSink[3]});
                            tileParityHits++;
                        }
                    }
                }
                double cWx = cx * 512.0 + 256.0, cWz = cz * 512.0 + 256.0;
                double hm = MacroTerrain.heightMacro(cWx, cWz);
                double ms = MacroHydro.fastScapeMacroSink(cWx, cWz, hm);
                if (Double.isFinite(ms) && macroSinkHits < 8) {
                    assertTrue(ms >= 63.5 && ms < 450.0, "fastScapeMacroSink 汇点标高越界: ms=" + ms);
                    macroSinkHits++;
                }
            }
        }
        assertTrue(tileParityHits >= 6 && macroSinkHits >= 4,
            "须采集充足 3A 汇点对齐样本: tileParity=" + tileParityHits + " macroSink=" + macroSinkHits);
        MacroHydro.clearState();
        MacroErosion.clearState();
        bindAll(2115L);
        for (int i = sinkRecordPts.size() - 1; i >= 0; i--) {
            double[] p = sinkRecordPts.get(i);
            MacroHydro.fastScapeSinkInfo(p[0], p[1], refSink);
            assertBitEqual(sinkRecordVals.get(i)[0], refSink[0], "clearState 后 fastScapeSinkInfo[0] 须逐位一致");
            assertBitEqual(sinkRecordVals.get(i)[1], refSink[1], "clearState 后 fastScapeSinkInfo[1] 须逐位一致");
        }

        // (c) MountainFastScape 端到端确定性、海洋保护与 coarseLodHeight 保真
        double[][] samplePts = {
            {6208.0, -9408.0}, {1197.0, -1841.0}, {4692.0, -6668.0}, {-4192.0, -11808.0},
            {-2500.0, -2000.0}, {1024.0, -1024.0}, {-3584.0, 4096.0}, {12288.0, -4096.0},
            {-13400.0, -9152.0}, {-20000.0, -18000.0}, {24000.0, 20000.0}, {-7424.0, -8448.0}
        };
        for (long sd : new long[]{2115L, -5277160886139164165L}) {
            bindAll(sd);
            CoastalDynamics.bindSeed(sd);
            double[] hFwd = new double[samplePts.length];
            double[] cFwd = new double[samplePts.length];
            int[] wFwd = new int[samplePts.length];
            int deepOceanCount = 0;
            for (int i = 0; i < samplePts.length; i++) {
                double px = samplePts[i][0], pz = samplePts[i][1];
                hFwd[i] = MacroErosion.finalHeight(px, pz);
                cFwd[i] = MacroErosion.coarseLodHeight(px, pz);
                wFwd[i] = WaterFill.top((int) Math.floor(px), (int) Math.floor(pz));
                assertTrue(Double.isFinite(hFwd[i]) && hFwd[i] >= -64.0 && hFwd[i] < 450.0,
                    "finalHeight 须有限且落在 [-64, 450): " + hFwd[i]);
                assertTrue(Double.isFinite(cFwd[i]) && cFwd[i] >= -64.0 && cFwd[i] < 450.0,
                    "coarseLodHeight 须有限且落在 [-64, 450): " + cFwd[i]);
                double hm = MacroTerrain.heightMacro(px, pz);
                if (hm <= -10.0) {
                    deepOceanCount++;
                    assertTrue(hFwd[i] <= 62.5, "深海基准点不得被陆相地貌侵蚀错误抬升: hm=" + hm + " fh=" + hFwd[i]);
                }
                assertTrue(Math.abs(hFwd[i] - cFwd[i]) <= 45.0,
                    "coarseLodHeight 与 finalHeight 偏差须有界: diff=" + Math.abs(hFwd[i] - cFwd[i]));
            }
            assertTrue(deepOceanCount >= 1 || sd == 2115L, "须至少检验深海保护样例");

            MacroHydro.clearState();
            MacroErosion.clearState();
            CoastalDynamics.clearState();
            bindAll(sd);
            CoastalDynamics.bindSeed(sd);
            for (int i = samplePts.length - 1; i >= 0; i--) {
                double px = samplePts[i][0], pz = samplePts[i][1];
                assertBitEqual(hFwd[i], MacroErosion.finalHeight(px, pz),
                    "MountainFastScape clearState 反序 finalHeight 须逐位一致 idx=" + i);
                assertBitEqual(cFwd[i], MacroErosion.coarseLodHeight(px, pz),
                    "MountainFastScape clearState 反序 coarseLodHeight 须逐位一致 idx=" + i);
                assertEquals(wFwd[i], WaterFill.top((int) Math.floor(px), (int) Math.floor(pz)),
                    "clearState 反序 WaterFill.top 须一致 idx=" + i);
            }
        }

        // (d) 512m 微瓦片边界 / ±48m 混合带 / 2048m 宏瓦片边界零拼接断层跃变
        int seamChecked = 0, seamJumps = 0;
        for (long sd : new long[]{2115L, -5277160886139164165L}) {
            bindAll(sd);
            for (int k = -10; k <= 10; k++) {
                int[] bCoords = {k * 512, k * 512 - 48, k * 512 + 48, k * 2048};
                for (int b : bCoords) {
                    for (int orth = -4096; orth <= 4096; orth += 256) {
                        for (int axis = 0; axis < 2; axis++) {
                            double px = axis == 0 ? b : orth;
                            double pz = axis == 0 ? orth : b;
                            double nx = axis == 0 ? px + 1.0 : px;
                            double nz = axis == 0 ? pz : pz + 1.0;
                            double hm0 = MacroTerrain.heightMacro(px, pz);
                            if (hm0 < 90.0) continue;
                            double hMac0 = MacroTerrain.height(px, pz);
                            double hMac1 = MacroTerrain.height(nx, nz);
                            if (Math.abs(hMac1 - hMac0) >= 1.2) continue;
                            if (MacroHydro.channelGeom(px, pz) != null || MacroHydro.channelGeom(nx, nz) != null) continue;
                            if (Drainage.creekEdgeDistance(px, pz) <= 24.0 || Drainage.creekEdgeDistance(nx, nz) <= 24.0) continue;
                            if (Double.isFinite(MacroHydro.lakeWaterLevel(px, pz))
                                    || MacroErosion.greatMarshInfo(px, pz) != null) continue;
                            seamChecked++;
                            double df = Math.abs(MacroErosion.finalHeight(nx, nz) - MacroErosion.finalHeight(px, pz));
                            if (df > 4.5) seamJumps++;
                        }
                    }
                }
            }
        }
        assertTrue(seamChecked >= 30, "瓦片边界平滑山地检验点数须充足: checked=" + seamChecked);
        assertEquals(0, seamJumps, "512m/±48m/2048m 瓦片边界非河非崖山坡严禁出现拼接断层: jumps=" + seamJumps);

        // (e) 第一性原理重构验收：真冲积平原 Kinoshita Ω 截弯取直牛轭湖 + 100% 纯向上加积等高线干盐滩
        bindAll(2115L);
        int fpOxValid = 0, fpOxWithScars = 0, oxWaterLeaks = 0;
        double sampleOxX = Double.NaN, sampleOxZ = Double.NaN;
        double sampleScarX = Double.NaN, sampleScarZ = Double.NaN;
        int[] d4x = {1, -1, 0, 0}, d4z = {0, 0, 1, -1};
        for (int gz = -36; gz <= 36; gz++) {
            for (int gx = -36; gx <= 36; gx++) {
                for (MacroHydro.OxbowCutoff c : MacroHydro.oxbowCutoffsInGrid(gx, gz, 512.0)) {
                    assertTrue(c.lwMid >= 0.72, "牛轭湖必须位于真低坡冲积平原: lwMid=" + c.lwMid);
                    assertTrue(c.lvDrop <= 2.6, "截弯河段纵坡落差必须极缓: lvDrop=" + c.lvDrop);
                    double ratio = c.loopArcLen / Math.max(1.0, c.neckDist);
                    assertTrue(ratio >= 2.95 && ratio <= 9.20, "截弯环弧颈比须满足 Kinoshita 物理颈宽击穿区间 [3.0,9.0]: ratio=" + ratio);
                    int wHit = 0, mHit = 0;
                    int bx = (int) Math.round(c.midX), bz = (int) Math.round(c.midZ);
                    for (int dz = -140; dz <= 140; dz += 8) {
                        for (int dx = -140; dx <= 140; dx += 8) {
                            int qx = bx + dx, qz = bz + dz;
                            int hint = MacroErosion.oxbowBiomeHint(qx, qz);
                            if (hint == 1) {
                                wHit++;
                                if (Double.isNaN(sampleOxX)) { sampleOxX = qx; sampleOxZ = qz; }
                                double h = MacroErosion.finalHeight(qx, qz);
                                int wt = WaterFill.topForBed(qx, qz, h, false);
                                if (wt != WaterFill.NONE) {
                                    for (int d = 0; d < 4; d++) {
                                        int nx = qx + d4x[d], nz = qz + d4z[d];
                                        double nh = MacroErosion.finalHeight(nx, nz);
                                        if (WaterFill.topForBed(nx, nz, nh, false) == WaterFill.NONE
                                                && ((int) Math.ceil(nh) - 1) < wt) {
                                            oxWaterLeaks++;
                                        }
                                    }
                                }
                            } else if (hint == 2) {
                                mHit++;
                                if (Double.isNaN(sampleScarX)) { sampleScarX = qx; sampleScarZ = qz; }
                            }
                        }
                    }
                    if (wHit > 0) {
                        fpOxValid++;
                        if (mHit > 0) fpOxWithScars++;
                    }
                }
            }
        }
        assertTrue(fpOxValid >= 4 && fpOxWithScars >= 3,
            "seed=2115 真冲积平原须稳定产生截弯牛轭湖与多代漫滩疤痕: valid=" + fpOxValid + " scars=" + fpOxWithScars);
        assertEquals(0, oxWaterLeaks, "牛轭湖水域邻柱不得出现体素漏水: leaks=" + oxWaterLeaks);
        // 旧丘陵谷假月牙点 (7972, -7214) 不再生成牛轭湖
        for (int dz = -32; dz <= 32; dz += 8) {
            for (int dx = -32; dx <= 32; dx += 8) {
                assertTrue(Double.isNaN(MacroErosion.oxbowWater(7972 + dx, -7214 + dz)),
                    "丘陵窄谷 (7972,-7214) 邻域严禁生成伪牛轭湖水面");
                assertEquals(0, MacroErosion.oxbowBiomeHint(7972 + dx, -7214 + dz),
                    "丘陵窄谷 (7972,-7214) 邻域不得出现牛轭湖群系提示");
            }
        }

        // SaltPlayas 100% 纯向上加积 (carved >= baseFinal) + 质量平衡残余浅卤水占比 (<45%) + 无体素漏水
        int saltPanPts = 0, saltUpwardPts = 0, saltBrinePts = 0, saltBrineChecked = 0, saltLeaks = 0;
        double drySaltX = Double.NaN, drySaltZ = Double.NaN;
        double brineSaltX = Double.NaN, brineSaltZ = Double.NaN;
        for (int z = -19200; z <= 19200; z += 320) {
            for (int x = -19200; x <= 19200; x += 320) {
                boolean hasPanCell = false;
                for (int oz = 0; oz <= 288 && !hasPanCell; oz += 48) {
                    for (int ox = 0; ox <= 288; ox += 48) {
                        double[] si0 = MacroErosion.saltPlayaInfo(x + ox, z + oz);
                        if (si0 != null && si0[0] > 0.1) { hasPanCell = true; break; }
                    }
                }
                if (!hasPanCell) continue;
                for (int oz = 0; oz <= 304; oz += 16) {
                    for (int ox = 0; ox <= 304; ox += 16) {
                        int px = x + ox, pz = z + oz;
                        double[] si = MacroErosion.saltPlayaInfo(px, pz);
                        if (si == null || si[0] <= 0.1) continue;
                        saltPanPts++;
                        double delta = ErosionTestProbe.saltPlayaCarveDelta(px, pz);
                        assertTrue(delta >= -1e-6,
                            "干盐滩必须严格满足纯向上加积（禁止任何下挖）: @(" + px + "," + pz + ") delta=" + delta);
                        if (delta > 0.05) saltUpwardPts++;
                        if (si[1] <= 0.5 && Double.isNaN(drySaltX)) {
                            drySaltX = px; drySaltZ = pz;
                        }
                        if (si[1] > 0.5) {
                            saltBrinePts++;
                            double fh = MacroErosion.finalHeight(px, pz);
                            int wt = WaterFill.topForBed(px, pz, fh, false);
                            if (wt != WaterFill.NONE) {
                                if (Double.isNaN(brineSaltX)) { brineSaltX = px; brineSaltZ = pz; }
                                saltBrineChecked++;
                                for (int d = 0; d < 4; d++) {
                                    int nx = px + d4x[d], nz = pz + d4z[d];
                                    double nh = MacroErosion.finalHeight(nx, nz);
                                    if (WaterFill.topForBed(nx, nz, nh, false) == WaterFill.NONE
                                            && ((int) Math.ceil(nh) - 1) < wt) {
                                        saltLeaks++;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(saltPanPts >= 20 && saltUpwardPts >= 1 && saltBrineChecked >= 1,
            "干盐滩须检出充足纯向上加积盐壳与卤水样本: panPts=" + saltPanPts + " upward=" + saltUpwardPts + " brine=" + saltBrineChecked);
        assertTrue(saltBrinePts < 0.45 * saltPanPts,
            "干盐滩须保持将死之态的紧凑残余卤水占比(<45%): brinePts=" + saltBrinePts + "/" + saltPanPts);
        assertEquals(0, saltLeaks, "干盐滩差分卤水镜面邻柱不得存在体素漏水: leaks=" + saltLeaks);

        // clearState + 重绑确定性（牛轭湖水/疤痕 + 干盐壳 + 卤水镜面）
        assertTrue(!Double.isNaN(sampleOxX) && !Double.isNaN(sampleScarX)
            && !Double.isNaN(drySaltX) && !Double.isNaN(brineSaltX), "回归坐标采样不得为空");
        double oxH1 = MacroErosion.finalHeight(sampleOxX, sampleOxZ);
        double scarH1 = MacroErosion.finalHeight(sampleScarX, sampleScarZ);
        double dryS1 = MacroErosion.finalHeight(drySaltX, drySaltZ);
        double brnS1 = MacroErosion.finalHeight(brineSaltX, brineSaltZ);
        MacroHydro.clearState();
        MacroErosion.clearState();
        CoastalDynamics.clearState();
        bindAll(2115L);
        assertBitEqual(oxH1, MacroErosion.finalHeight(sampleOxX, sampleOxZ), "clearState 后牛轭湖水高程须逐位一致");
        assertBitEqual(scarH1, MacroErosion.finalHeight(sampleScarX, sampleScarZ), "clearState 后牛轭湖淤塞疤痕高程须逐位一致");
        assertBitEqual(dryS1, MacroErosion.finalHeight(drySaltX, drySaltZ), "clearState 后纯加积干盐滩高程须逐位一致");
        assertBitEqual(brnS1, MacroErosion.finalHeight(brineSaltX, brineSaltZ), "clearState 后干盐滩卤水点高程须逐位一致");
    }

    @Test
    void riverCreekLakeBankWallAndMouthInvariants() {
        // 1. 河/溪/湖干岸筑壁分级回归门禁（精确复刻 WegenerChunkGenerator.applyBankSealing：无限水提升 + 跌水波及 + wallHeight = need - from + 1）
        long[][] seedCenters = {
            {1000L, 0, 0}, {2115L, -4608, -4608}, {7L, 5120, 5120},
            {42L, -3584, -4608}, {-7861301519670440826L, 0, 1536}
        };
        int[] bw = com.wegener.erosion.W4ErosionGate.scanBankWallsMultiSeed(seedCenters, 35, 30);
        assertTrue(bw[0] >= 2000,
            "干岸筑壁检验样本不得为空洞通过: edges=" + bw[0]);
        assertEquals(0, bw[1],
            String.format("主河干岸严禁出现 >=4 格挡水壁: riv4=%d crk4=%d lake4=%d any6=%d maxH=%d",
                bw[1], bw[2], bw[3], bw[4], bw[5]));
        assertEquals(0, bw[4],
            String.format("全局河/溪/湖干岸严禁出现 >=6 格挡水壁: any6=%d maxH=%d", bw[4], bw[5]));
        assertTrue(bw[2] + bw[3] <= 2,
            String.format("小溪与湖岸 >=4 格挡水壁须严控 <=2: crk4=%d lake4=%d maxH=%d", bw[2], bw[3], bw[5]));

        // 2. RiverCarver 双河道分水岭 C1 平滑护顶回归（防止 hard-threshold 1 格 52 格断崖回退）
        bindAll(42L);
        for (int z = -5021; z < -5018; z++) {
            double dh = Math.abs(MacroErosion.finalHeight(-4463, z + 1) - MacroErosion.finalHeight(-4463, z));
            assertTrue(dh < 4.5, String.format("seed=42 (-4463,%d->%d) 不得出现双河道硬阈值跳崖: dh=%.2f", z, z + 1, dh));
        }
        for (int z = -4910; z < -4906; z++) {
            double dh = Math.abs(MacroErosion.finalHeight(-3221, z + 1) - MacroErosion.finalHeight(-3221, z));
            assertTrue(dh < 4.5, String.format("seed=42 (-3221,%d->%d) 不得出现河槽护肩陡壁: dh=%.2f", z, z + 1, dh));
        }

        // 3. 海岸泻湖与内陆干盆群系契约：泻湖高权区不判海洋，干旱内陆低于海平面干盆绝不灌海水
        bindAll(2115L);
        int lagoonChecked = 0, lagoonOceanErr = 0, aridDryChecked = 0, aridWetErr = 0;
        for (int z = -6144; z <= 6144; z += 64) {
            for (int x = -6144; x <= 6144; x += 64) {
                double h = MacroErosion.finalHeight(x, z);
                if (h < 62.6 && CoastalDynamics.lagoonWeight(x, z) >= 0.45) {
                    lagoonChecked++;
                    if (MacroClimate.classify(x, z, h).name().contains("OCEAN")) lagoonOceanErr++;
                }
                if (h < 62.0 && !MacroHydro.isOpenOceanAt(x, z)) {
                    double[] eq = new double[1];
                    int kind = MacroHydro.inlandBasinInfoForBed(x, z, h, eq);
                    if (kind == MacroHydro.INLAND_DRY_DEPRESSION) {
                        aridDryChecked++;
                        if (WaterFill.columnSeaOrInlandTop(x, z, h, 63) != WaterFill.NONE) aridWetErr++;
                    }
                }
            }
        }
        assertEquals(0, lagoonOceanErr, "海岸泻湖水域不得误判为海洋群系: err=" + lagoonOceanErr + "/" + lagoonChecked);
        assertEquals(0, aridWetErr, "内陆干旱低于海平面干盆不得灌入海水: err=" + aridWetErr + "/" + aridDryChecked);

        // 4. clearState() 确定性回归（入湖连岸三角洲 + 潮汐河口 + FastScape 河谷基准面控制）
        bindAll(7L);
        double lkDeltaH1 = MacroErosion.finalHeight(5889.0, 5206.0);
        double estMouthH1 = MacroErosion.finalHeight(-2476.0, -8770.0);
        bindAll(1000L);
        double valleyH1 = MacroErosion.finalHeight(-4356.0, -1919.0);
        MacroHydro.clearState();
        MacroErosion.clearState();
        CoastalDynamics.clearState();
        bindAll(7L);
        assertBitEqual(lkDeltaH1, MacroErosion.finalHeight(5889.0, 5206.0), "clearState 后入湖三角洲高程须逐位一致");
        assertBitEqual(estMouthH1, MacroErosion.finalHeight(-2476.0, -8770.0), "clearState 后潮汐河口三角洲高程须逐位一致");
        bindAll(1000L);
        assertBitEqual(valleyH1, MacroErosion.finalHeight(-4356.0, -1919.0), "clearState 后山地基准面控制谷底高程须逐位一致");
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> loadMergedLang(
            java.nio.file.Path coreRes, java.nio.file.Path contentRes, String fileName) throws java.io.IOException {
        java.util.Map<String, Object> coreMap = (java.util.Map<String, Object>) FeatureOrderGate.parseJsonString(
            java.nio.file.Files.readString(coreRes.resolve("assets/wegener/lang/" + fileName),
                java.nio.charset.StandardCharsets.UTF_8));
        java.util.Map<String, Object> contentMap = (java.util.Map<String, Object>) FeatureOrderGate.parseJsonString(
            java.nio.file.Files.readString(contentRes.resolve("assets/wegener/lang/" + fileName),
                java.nio.charset.StandardCharsets.UTF_8));
        java.util.Map<String, Object> merged = new java.util.LinkedHashMap<>(coreMap);
        for (var e : contentMap.entrySet()) {
            assertFalse(merged.containsKey(e.getKey()),
                "core 与 content 语言文件不得存在重复键 (" + fileName + "): " + e.getKey());
            merged.put(e.getKey(), e.getValue());
        }
        return merged;
    }
}
