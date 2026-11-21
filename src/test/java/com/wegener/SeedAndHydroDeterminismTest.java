package com.wegener;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.DeepCavernsPlanner;
import com.wegener.worldgen.WaterFill;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
            System.out.println("确定性/并发/洞穴/地貌/成矿单测 16/16 (Long.MIN_VALUE / 0.25格网桶 / 湖口溢出序 / 并发跨种子 / DeepCaverns不变量 / 快速宏观分类 / 干流河谷村庄 / clearState重绑一致 / 无水文Locate候选包络 / 火山岩浆通道与外坡洞穴 / 真实地貌与探矿不变量 / Phase1瀑布不断流与地貌偶联 / Phase2地下地质与无噪声洞穴群系 / 海陆成矿分轨与三级矿省 / PhaseA-B河岸内嵌与冲积扇-洞穴-暗河规避 / 陡河横断齐平与瀑布口连通) [PASS]");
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
                            assertFalse(y >= sTop && act != DeepCavernsPlanner.ACT_KEEP,
                                "任何洞穴动作不得穿透或覆盖地表 y=" + y + " sTop=" + sTop);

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
        assertTrue(MacroClimate.matchesLandCandidateNoHydro(19968.0, 8960.0, frozenSet),
            "无水文候选包络必须命中 seed 2115 冰封山峰 (19968, 8960)");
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
        assertEquals(ClimateZone.FROZEN_PEAKS, MacroClimate.classify(19968.0, 8960.0),
            "完整分类应确认 (19968, 8960) 为 FROZEN_PEAKS");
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
                int[] floor = sampleChunkFloor(x0, z0);
                DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(testSeed, x0, z0, floor, -64);
                if (plan == null) continue;
                for (int lz = 0; lz < 16; lz++) {
                    int wz = z0 + lz;
                    for (int lx = 0; lx < 16; lx++) {
                        int wx = x0 + lx;
                        int sTop = floor[(lz << 4) | lx];
                        boolean lavaLakeCol = WaterFill.lavaTop(wx, wz) != WaterFill.NONE;
                        if (lavaLakeCol && sTop - 1 >= plan.minY && sTop - 1 <= plan.maxY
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
        for (int z = -1072; z <= -1048; z++) {
            for (int x = -24; x <= 0; x++) {
                double fh = MacroErosion.finalHeight(x, z);
                if (fh > 62.0 && com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6
                        && WaterFill.top(x, z) == WaterFill.NONE) {
                    creekFallCols++;
                }
            }
        }
        assertTrue(creekFallCols >= 8, "山地小溪真瀑布跌坎列须保留连续下泄通道: creekFallCols=" + creekFallCols);

        int[][] detPts = {{282, -674}, {291, -662}, {602, -638}, {-12, -1060}, {-1815, -3289}};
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
}
