package com.wegener;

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
            System.out.println("确定性/并发/洞穴单测 5/5 (Long.MIN_VALUE / 0.25格网桶 / 湖口溢出序 / 并发跨种子 / DeepCaverns不变量) [PASS]");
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
                            || WaterFill.top(wx, wz) != WaterFill.NONE
                            || WaterFill.lavaTop(wx, wz) != WaterFill.NONE;

                        for (int y = p1.minY; y <= p1.maxY; y++) {
                            byte act = p1.actionAt(lx, y, lz);
                            assertFalse(y >= sTop && act != DeepCavernsPlanner.ACT_KEEP,
                                "任何洞穴动作不得穿透或覆盖地表 y=" + y + " sTop=" + sTop);

                            if (hasSurfaceWater && y > sTop - DeepCavernsPlanner.SURFACE_SHIELD) {
                                assertFalse(act == DeepCavernsPlanner.ACT_AIR || act == DeepCavernsPlanner.ACT_WATER || act == DeepCavernsPlanner.ACT_LAVA,
                                    "海洋/河流/湖泊地表护层区内禁止凿穿洞穴 @(" + wx + "," + y + "," + wz + ")");
                            }

                            switch (act) {
                                case DeepCavernsPlanner.ACT_AIR -> totalAir++;
                                case DeepCavernsPlanner.ACT_WATER -> totalWater++;
                                case DeepCavernsPlanner.ACT_LAVA -> {
                                    totalLava++;
                                    assertTrue(y <= -55, "DeepCaverns 熔岩仅限 y <= -55 极深热层, 实际 y=" + y);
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
}
