package com.wegener;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.CoastalCarverPlanner;
import com.wegener.worldgen.DeepCavernsPlanner;
import com.wegener.worldgen.FloraClusterField;
import com.wegener.worldgen.FrozenOceanPlanner;
import com.wegener.worldgen.WaterFill;
import com.wegener.worldgen.WegenerClimateState;
import com.wegener.worldgen.WegenerStructureRules;
import java.util.ArrayList;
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
            System.out.println("确定性/并发/洞穴/地貌/成矿单测 21/21 (Long.MIN_VALUE / 0.25格网桶 / 湖口溢出序 / 并发跨种子 / DeepCaverns不变量 / 快速宏观分类 / 干流河谷村庄 / clearState重绑一致 / 无水文Locate候选包络 / 火山岩浆通道与外坡洞穴 / 真实地貌与探矿不变量 / Phase1瀑布不断流与地貌偶联 / Phase2地下地质与无噪声洞穴群系 / 海陆成矿分轨与三级矿省 / PhaseA-B河岸内嵌与冲积扇-洞穴-暗河规避 / 陡河横断齐平与瀑布口连通 / 坡段下切与发源地体系-喀斯特伏流不变量 / 极地冻洋重做-3新群系-地表天窗洞口-喀斯特连通常规洞穴 / 死火山口破缺守卫 / 海蚀洞槽连通外海 / 块级双精度缓存并发确定性与密度解析式一致) [PASS]");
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
        assertTrue(MacroClimate.matchesLandCandidateNoHydro(19584.0, 8448.0, frozenSet),
            "无水文候选包络必须命中 seed 2115 冰封山峰 (19584, 8448)");
        assertTrue(MacroClimate.matchesLandCandidateNoHydro(-640.0, 3712.0, desertSet),
            "无水文候选包络必须命中 seed 2115 沙漠 (-640, 3712)");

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
        assertEquals(ClimateZone.FROZEN_PEAKS, MacroClimate.classify(19584.0, 8448.0),
            "完整分类应确认 (19584, 8448) 为 FROZEN_PEAKS");
        assertEquals(ClimateZone.DESERT, MacroClimate.classify(-640.0, 3712.0),
            "完整分类应确认 (-640, 3712) 为 DESERT");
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
        // 1. 实测零洞穴死区坐标回归：seed 1026243866011344531 @ (1086, -616) 周边雪坡恢复充足洞穴与深暗之域
        long reportSeed = 1026243866011344531L;
        bindAll(reportSeed);
        int baseCx = Math.floorDiv(1086, 16);
        int baseCz = Math.floorDiv(-616, 16);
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
            "修复后 (1086, -616) 周边至少 70% 采样区块应恢复充足洞穴, 实测 " + chunksWithCaves + "/" + totalChecked);
        assertTrue(caveBiomeHits > 0, "修复后 (1086, -616) 周边应至少命中一处地下洞穴群系或深暗之域");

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

        // 高耸活火山 (sTop > 380) 火山口同样直通岩浆通道，不被 MAX_CAVE_Y=380 截断
        long hiVolcSeed = -330291711627400618L;
        bindAll(hiVolcSeed);
        int hiCx0 = Math.floorDiv(-4259, 16) << 4;
        int hiCz0 = Math.floorDiv(-51391, 16) << 4;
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
        // 1. -7789680968236627662 @ (-4731, 5410) 瀑布上游连续有水且水面单调不增
        long wfSeed = -7789680968236627662L;
        com.wegener.terrain.macro.MacroTerrain.bindSeed(wfSeed);
        com.wegener.climate.MacroClimate.bindSeed(wfSeed);
        com.wegener.hydro.MacroHydro.bindSeed(wfSeed);
        com.wegener.erosion.MacroErosion.bindSeed(wfSeed);
        int[][] riverPts = {{-4763, 5402}, {-4747, 5406}, {-4731, 5410}, {-4715, 5414}, {-4699, 5418}};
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
        for (int z = -12000; z <= 12000; z += 240) {
            for (int x = -12000; x <= 12000; x += 240) {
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
                    double hMid = MacroErosion.finalHeight(x + sign * nx * (w + 6.0), z + sign * nz * (w + 6.0));
                    double hOuter = MacroErosion.finalHeight(x + sign * nx * (w + 28.0), z + sign * nz * (w + 28.0));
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

        assertTrue(WaterFill.top(282, -674) != WaterFill.NONE,
            "陡坡河谷沙洲抑断后 (282,-674) 须保持常年过水");

        int wetInChan = 0, dryInChan = 0;
        for (int z = -690; z <= -640; z++) {
            for (int x = 260; x <= 320; x++) {
                double[] pr = MacroHydro.channelProfile(x, z);
                if (pr != null && pr[4] <= 0.5 && pr[0] <= pr[1]) {
                    if (WaterFill.top(x, z) == WaterFill.NONE) dryInChan++;
                    else wetInChan++;
                }
            }
        }
        assertEquals(0, dryInChan, "斜坡主河槽内不得残留露出水面的干沙洲断点");
        assertTrue(wetInChan > 500, "主河过水列数须充足: " + wetInChan);

        int wet291 = 0, minW291 = Integer.MAX_VALUE, maxW291 = Integer.MIN_VALUE;
        for (int z = -675; z <= -655; z++) {
            int w = WaterFill.top(291, z);
            if (w != WaterFill.NONE) {
                wet291++;
                minW291 = Math.min(minW291, w);
                maxW291 = Math.max(maxW291, w);
            }
        }
        assertTrue(wet291 >= 6 && (maxW291 - minW291) <= 1,
            "x=291 横断面河面须齐平(<=1 格高差): wet=" + wet291 + " range=[" + minW291 + "," + maxW291 + "]");

        int wet602 = 0, minW602 = Integer.MAX_VALUE, maxW602 = Integer.MIN_VALUE, prevW602 = WaterFill.NONE, steep602 = 0;
        for (int z = -646; z <= -620; z++) {
            int w = WaterFill.top(602, z);
            if (w != WaterFill.NONE) {
                wet602++;
                minW602 = Math.min(minW602, w);
                maxW602 = Math.max(maxW602, w);
                if (prevW602 != WaterFill.NONE && Math.abs(w - prevW602) >= 2) steep602++;
            }
            prevW602 = w;
        }
        assertTrue(wet602 >= 12 && (maxW602 - minW602) <= 2 && steep602 == 0,
            "x=602 弯道横断面河面须收敛齐平(<=2 格总高差且相邻 <=1): wet=" + wet602 + " range=[" + minW602 + "," + maxW602 + "] steep=" + steep602);

        int steepSteps = 0;
        for (int z = -675; z <= -655; z++) {
            for (int x = 280; x <= 300; x++) {
                int w0 = WaterFill.top(x, z);
                if (w0 == WaterFill.NONE) continue;
                int wx = WaterFill.top(x + 1, z);
                int wz = WaterFill.top(x, z + 1);
                if (wx != WaterFill.NONE && Math.abs(w0 - wx) >= 2) steepSteps++;
                if (wz != WaterFill.NONE && Math.abs(w0 - wz) >= 2) steepSteps++;
            }
        }
        assertEquals(0, steepSteps, "斜坡主河 [280..300,-675..-655] 相邻湿列高差不得 >=2 格");

        int creekFallCols = 0;
        for (int z = -1748; z <= -1724; z++) {
            for (int x = -212; x <= -188; x++) {
                double fh = MacroErosion.finalHeight(x, z);
                if (fh > 62.0 && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6
                        && WaterFill.top(x, z) == WaterFill.NONE) {
                    creekFallCols++;
                }
            }
        }
        assertTrue(creekFallCols >= 8, "山地小溪真瀑布跌坎列须保留连续下泄通道: creekFallCols=" + creekFallCols);

        int[][] detPts = {{282, -674}, {291, -662}, {602, -638}, {-200, -1736}, {-1815, -3289}};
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
        java.lang.reflect.Field fP1x = pieceCls.getDeclaredField("p1x"), fP1z = pieceCls.getDeclaredField("p1z");
        java.lang.reflect.Field fWash = pieceCls.getDeclaredField("wash");
        fP0x.setAccessible(true); fP0z.setAccessible(true);
        fP1x.setAccessible(true); fP1z.setAccessible(true);
        fWash.setAccessible(true);
        java.lang.reflect.Method mUnwarp = MacroHydro.class.getDeclaredMethod(
            "unwarp", Class.forName("com.wegener.hydro.MacroHydro$State"), double.class, double.class);
        mUnwarp.setAccessible(true);

        int hwTotal = 0, hwConn = 0;
        for (int cz = -8; cz <= 8; cz++) for (int cx = -8; cx <= 8; cx++) {
            Object[] pcs = (Object[]) mCellPieces.invoke(null, hSt, cx, cz);
            for (Object pc : pcs) {
                if (fWash.getBoolean(pc)) continue;
                double p0x = fP0x.getDouble(pc), p0z = fP0z.getDouble(pc);
                double p1x = fP1x.getDouble(pc), p1z = fP1z.getDouble(pc);
                if (Math.hypot(p0x - p1x, p0z - p1z) > 1e-3) continue;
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
        fSx.setAccessible(true); fSz.setAccessible(true); fCum.setAccessible(true);
        fFromLake.setAccessible(true); fJoinLv.setAccessible(true);
        mHalfW.setAccessible(true); mTribCum.setAccessible(true);

        int leafChecked = 0;
        outerLeaf:
        for (int cz = -5; cz <= 5; cz++) for (int cx = -5; cx <= 5; cx++) {
            Object[] cs = (Object[]) mCreeksOf.invoke(null, cx, cz);
            for (Object c : cs) {
                if (fFromLake.getBoolean(c) || fJoinLv.getDouble(c) <= SEA + 0.5) continue;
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
            for (int tz = -10000; tz <= 8500; tz += 2500) {
                for (int tx = -10000; tx <= 8500; tx += 2500) {
                    var list = com.wegener.erosion.Drainage.headwatersNear(tx, tz, tx + 1500, tz + 1500, 0.0);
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
                            && karstAudited >= 3 && karstDeep >= 1 && seedKarst >= 2) break;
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
        for (int cz = -180; cz <= 180; cz += 13) {
            for (int cx = -180; cx <= 180; cx += 13) {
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
        for (int sz = -3000; sz <= 3000; sz += 48) {
            for (int sx = -3000; sx <= 3000; sx += 48) {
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

        long[][] kChecks = {{2115L, 5408, 5670}, {2115L, -6207, -1212}, {42L, -6274, -9963}};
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
        for (int az = -12000; az <= 12000; az += 79) {
            for (int ax = -12000; ax <= 12000; ax += 79) {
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
                double ridge4 = h0 - 0.25 * (hX4m + hX4p + hZ4m + hZ4p);
                if (ridge4 >= 0.8) { aRidgeTot++; if (bare) aRidgeExp++; }
                else if (ridge4 <= -0.8) { aCoulTot++; if (bare) aCoulExp++; }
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
            for (int sz = -12000; sz <= 12000; sz += 64) {
                for (int sx = -12000; sx <= 12000; sx += 64) {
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

        bindAll(-900948403471812074L);
        int forestNearBarrens = 0, tundraNearBarrens = 0, ftundraNearBarrens = 0;
        for (int dz = -512; dz <= 512; dz += 32) {
            for (int dx = -512; dx <= 512; dx += 32) {
                ClimateZone zt = MacroClimate.classify(-12442.0 + dx, -12657.0 + dz);
                if (zt == ClimateZone.FOREST) forestNearBarrens++;
                else if (zt == ClimateZone.TUNDRA) tundraNearBarrens++;
                else if (zt == ClimateZone.FOREST_TUNDRA) ftundraNearBarrens++;
            }
        }
        assertEquals(0, forestNearBarrens, "冷旱高台(-12442,-12657)周边不得误漏出温带橡木 FOREST: " + forestNearBarrens);
        assertTrue(tundraNearBarrens >= 100, "冷旱高台(-12442,-12657)周边须形成连续泥炭苔原 TUNDRA 过渡带: " + tundraNearBarrens);
        assertTrue(ftundraNearBarrens >= 50, "冷旱高台(-12442,-12657)周边须形成连续疏林冻原 FOREST_TUNDRA 过渡带: " + ftundraNearBarrens);

        int tundraWide = 0, ftundraWide = 0, taigaWide = 0;
        for (int dz = -1536; dz <= 1536; dz += 64) {
            for (int dx = -1536; dx <= 1536; dx += 64) {
                ClimateZone zt = MacroClimate.classify(-12442.0 + dx, -12657.0 + dz);
                if (zt == ClimateZone.TUNDRA) tundraWide++;
                else if (zt == ClimateZone.FOREST_TUNDRA) ftundraWide++;
                else if (zt == ClimateZone.TAIGA) taigaWide++;
            }
        }
        assertTrue(tundraWide >= 100, "外围(±1536)须保持泥炭苔原 TUNDRA 连续过渡: " + tundraWide);
        assertTrue(ftundraWide >= 60, "外围(±1536)须保持疏林冻原 FOREST_TUNDRA 连续过渡: " + ftundraWide);
        assertTrue(taigaWide >= 50, "外围(±1536)须承接凉寒 TAIGA 针叶林外缘带: " + taigaWide);

        int flatStairRuns = 0, flatRun = 0;
        double prevHz = MacroHydro.finalHeight(4106.0, -10591.0 - 16.0);
        for (int dz = -15; dz <= 16; dz++) {
            double hz = MacroHydro.finalHeight(4106.0, -10591.0 + dz);
            if (Math.abs(hz - prevHz) < 0.05) {
                if (++flatRun >= 3) flatStairRuns++;
            } else {
                flatRun = 0;
            }
            prevHz = hz;
        }
        assertEquals(0, flatStairRuns, "结晶岩雪坡山谷(4106,-10591)不得出现机械死平阶梯: runs=" + flatStairRuns);

        // 模块一：统一非周期沉积岩序表回归检验
        assertEquals(0.0, Geology.strataWeight(4106.0, -10591.0), 1e-9,
            "结晶岩雪坡(4106,-10591)沉积层状权重须为 0");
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
        bindAll(-330291711627400618L);
        assertTrue(MacroErosion.finalHeight(-4305.0, -4742.0) >= 185.0,
            "活火山主峰(-4305,-4742)须保持完整锥体高程 >= 185: " + MacroErosion.finalHeight(-4305.0, -4742.0));
        assertTrue(MacroErosion.finalHeight(-4313.0, -4690.0) >= 180.0,
            "活火山肩坡(-4313,-4690)须保持完整锥体高程 >= 180: " + MacroErosion.finalHeight(-4313.0, -4690.0));
        assertEquals(WaterFill.NONE, WaterFill.top(-4281, -4742),
            "活火山锥体(-4281,-4742)不得被平谷河水削平淹没");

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

        // 重做切向复合牛轭湖回归验证
        int oxValid = 0, oxWithMarsh = 0;
        for (int gz = -24; gz <= 24 && oxValid < 25; gz++) {
            for (int gx = -24; gx <= 24 && oxValid < 25; gx++) {
                double[] b = MacroHydro.oxbowBendAt(gx, gz, 384.0);
                if (b == null || b.length < 16) continue;
                int bx = (int) Math.round(b[0]), bz = (int) Math.round(b[1]);
                int wCnt = 0, mCnt = 0;
                for (int dz = -60; dz <= 60; dz += 4) {
                    for (int dx = -60; dx <= 60; dx += 4) {
                        int hint = MacroErosion.oxbowBiomeHint(bx + dx, bz + dz);
                        if (hint == 1) wCnt++;
                        else if (hint == 2) mCnt++;
                    }
                }
                if (wCnt > 0 || mCnt > 0) {
                    oxValid++;
                    if (mCnt > 0) oxWithMarsh++;
                }
            }
        }
        assertTrue(oxValid >= 8 && oxWithMarsh >= 6,
            "切向新月牛轭湖与复合外侧沼泽弧应稳定检出: valid=" + oxValid + ", withMarsh=" + oxWithMarsh);

        // 阶段 2A 大型喀斯特涌泉池体与暗河出口回归
        bindAll(2115L);
        boolean seenGrandKarst = false;
        for (double[] hw : com.wegener.erosion.Drainage.karstHeadwatersNear(-10000, -8200, -8500, -7600, 128.0)) {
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

        // 4. 喀斯特溶洞入口全 3D 端到端连通常规洞穴与暗河校验（含 2115 (-9919,-7994) 与 (-9639,-7965)）
        int[][] nb6 = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}, {0, 1, 0}};
        int[][] karstTargets = {{-9919, -7994}, {-9639, -7965}};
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

        // 6. 方案 A 海蚀崖向内后退切挖回归（2115 (1568,1660) 前方波切台接后方原生高崖，不超陡壁阈值）
        double[] cliffCd = CoastalDynamics.info(1568.0, 1660.0);
        assertEquals(11, cliffCd.length, "CoastalDynamics.info 须返回 11 元参数(含 cliffRetreat)");
        assertTrue(cliffCd[10] > 6.0, "2115 (1568,1660) 外低内高坡段必须启用向内后退切挖: retreat=" + cliffCd[10]);
        double inX = -cliffCd[6], inZ = -cliffCd[7];
        double minBenchH = Double.MAX_VALUE, maxCliffTop = -Double.MAX_VALUE, maxStepDrop = 0.0, prevCliffH = Double.NaN;
        for (int s = -16; s <= 48; s++) {
            double fh = MacroErosion.finalHeight(1568.0 + s * inX, 1660.0 + s * inZ);
            if (fh < minBenchH) minBenchH = fh;
            if (fh > maxCliffTop) maxCliffTop = fh;
            if (!Double.isNaN(prevCliffH)) maxStepDrop = Math.max(maxStepDrop, Math.abs(fh - prevCliffH));
            prevCliffH = fh;
        }
        assertTrue(minBenchH <= 62.5 && maxCliffTop >= 75.0 && maxStepDrop < 10.0,
            "海蚀崖后退剖面须具水下波切台与原生高崖且平滑不过陡: bench=" + minBenchH
                + ", top=" + maxCliffTop + ", drop1=" + maxStepDrop);

        // 7. 方案 V1 死火山/老火山年龄分化 & 消除 extinct_volcano 表层玄武岩/岩盖土倒置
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
            int extStart = owTxt.indexOf("\"wegener:extinct_volcano\"");
            int calStart = owTxt.indexOf("\"wegener:geothermal_caldera\"");
            assertTrue(extStart > 0 && calStart > extStart, "overworld.json 须包含 extinct_volcano 规则段");
            String extRule = owTxt.substring(extStart, calStart);
            assertFalse(extRule.contains("minecraft:basalt"), "extinct_volcano 表层规则不得再生成玄武岩覆盖泥土");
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
        assertNull(MacroErosion.crater(-3787, -16335),
            "River-breached extinct crater at (-3787,-16335) must not form a depressed crater lake");
        assertEquals(WaterFill.NONE, WaterFill.top(-3787, -16335),
            "No hanging/depressed crater water should remain at (-3787,-16335)");

        assertNull(MacroErosion.crater(-18753, 570),
            "Coastal-cliff-breached extinct crater at (-18753,570) must be suppressed");
        assertEquals(WaterFill.NONE, WaterFill.top(-18753, 570),
            "Coastal-breached crater (-18753,570) must have no crater water fill");

        double[] intact = MacroErosion.crater(-16780, -12438);
        assertNotNull(intact, "Intact high-altitude extinct crater at (-16780,-12438) must remain intact");
        assertTrue(WaterFill.top(-16780, -12438) != WaterFill.NONE,
            "Intact crater (-16780,-12438) must retain its caldera lake");
    }

    @Test
    void coastalCarverOpenSeaConnectivityInvariants() {
        long seed = 2115L;
        bindAll(seed);
        CoastalCarverPlanner.clearState();
        java.util.Map<Long, java.util.Optional<CoastalCarverPlanner.ChunkPlan>> pcache = new java.util.HashMap<>();

        CoastalCarverPlanner.ChunkPlan targetChunk = cachedCoastalPlan(seed, 1714 >> 4, 1590 >> 4, pcache);
        assertNotNull(targetChunk, "Coastal notch near (1714,1590) should produce a carver plan");
        assertEquals(CoastalCarverPlanner.ACT_WATER, targetChunk.actionAt(1714 & 15, 62, 1590 & 15),
            "(1714,62,1590) notch water should remain valid once connected to open sea");
        assertTrue(reachesOpenSea2DBFS(seed, 1714, 1590, pcache),
            "Carved water at (1714,62,1590) must connect cleanly to open ocean (fh < 62.0)");
        assertTrue(MacroErosion.finalHeight(1568, 1660) < 62.0,
            "Coastal cliff retreat wave-cut platform at (1568,1660) must remain below sea level");

        int sealed = 0;
        for (int cz = 60; cz <= 140; cz += 2) {
            for (int cx = 60; cx <= 140; cx += 2) {
                int x0 = cx << 4, z0 = cz << 4;
                if (CoastalDynamics.info(x0 + 8, z0 + 8)[0] < 0.30) continue;
                CoastalCarverPlanner.ChunkPlan plan = cachedCoastalPlan(seed, cx, cz, pcache);
                if (plan == null) continue;
                int wx0 = Integer.MIN_VALUE, wz0 = 0;
                findWater:
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        if (plan.actionAt(lx, 62, lz) == CoastalCarverPlanner.ACT_WATER) {
                            wx0 = x0 + lx;
                            wz0 = z0 + lz;
                            break findWater;
                        }
                    }
                }
                if (wx0 != Integer.MIN_VALUE && !reachesOpenSea2DBFS(seed, wx0, wz0, pcache)) {
                    sealed++;
                }
            }
        }
        assertEquals(0, sealed, "All coastal carved water pockets in cx,cz=60..140 must connect to open ocean");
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
    }
}
