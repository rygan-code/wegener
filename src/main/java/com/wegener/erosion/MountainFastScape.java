package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.IntMinHeap;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 0.6.0 MountainFastScape：共享宏观流域瓦片（128 格 coarse, 2048×2048 宏瓦片 29×29）+ 16 格细尺度（49×49）
 * 隐式河流侵蚀 + 坡面扩散 + 高山细节层。无任何 AWT/GUI/main 依赖，支持多线程只读并发与严格确定性 P6 复现。
 */
public final class MountainFastScape {
    private MountainFastScape() {}

    static final int TILE = 512;
    static final int HALO = 128;
    static final int STEP = 16;
    static final int PAD_NODES = HALO / STEP;             // 8
    static final int TILE_NODES = TILE / STEP;            // 32
    static final int N = TILE_NODES + 2 * PAD_NODES + 1;  // 49
    static final int NN = N * N;                          // 2401

    static final int CROP_PAD = 5;                        // 5*16 = 80m >= BLEND_MARGIN(48) + 2*STEP
    static final int CROP_OFF = PAD_NODES - CROP_PAD;     // 3
    static final int NCROP = TILE_NODES + 2 * CROP_PAD + 1; // 43
    static final int NNCROP = NCROP * NCROP;              // 1849

    static final int MACRO_TILE = 2048;
    static final int HALO_C = 768;
    static final int STEP_C = 128;
    static final int PAD_NODES_C = HALO_C / STEP_C;       // 6
    static final int TILE_NODES_C = MACRO_TILE / STEP_C;  // 16
    static final int NC = TILE_NODES_C + 2 * PAD_NODES_C + 1; // 29
    static final int NNC = NC * NC;                       // 841

    static final int CN_C = 15;                           // 15x15 @ 256m = 3584m Stage-1 span
    static final int CN_F = 13;                           // 13x13 @ 64m = 768m Stage-2 span

    static final double SEA = 63.0;
    private static final double EXP_M = 0.50;
    private static final double G_HYBRID = 0.75;
    private static final double RUNOFF_MM_REF = 420.0;
    private static final int N_STEPS_C = 20;
    private static final double DT_C = 61.6;              // T_C = 20 * 61.6 = 1232.0
    private static final int N_STEPS_F = 8;
    private static final double DT_F = 14.875;            // T_F = 8 * 14.875 = 119.0
    private static final double BLEND_MARGIN = 48.0;
    private static final double BLEND_MARGIN_C = 64.0;
    private static final int MAX_MACRO_TILES = 256;
    private static final int MAX_ACTIVE_TILES = 1024;
    private static final int MAX_TOTAL_ENTRIES = 16384;

    static final int[] NB8_DX = {1, 1, 0, -1, -1, -1, 0, 1};
    static final int[] NB8_DZ = {0, 1, 1, 1, 0, -1, -1, -1};

    private static final int[] NB_IDX_29 = buildNbIdx(NC);
    private static final int[] NB_IDX_49 = buildNbIdx(N);

    private static int[] buildNbIdx(int n) {
        int[] idx = new int[n * n * 8];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int base = (j * n + i) * 8;
                for (int k = 0; k < 8; k++) {
                    int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                    idx[base + k] = (vi < 0 || vi >= n || vj < 0 || vj >= n) ? -1 : (vj * n + vi);
                }
            }
        }
        return idx;
    }

    private static final class MacroTileData {
        final double originXC, originZC;
        final double[] zC;
        final double[] zDeltaC;
        final float[] slope128C;
        final float[] localCutC;
        final float[] localReliefC;
        final float[] qWaterC;
        final float[] qIceC;
        final float[] badlandsRegimeC;
        final short[] recC;

        MacroTileData() {
            this.originXC = 0.0;
            this.originZC = 0.0;
            this.zC = null;
            this.zDeltaC = null;
            this.slope128C = null;
            this.localCutC = null;
            this.localReliefC = null;
            this.qWaterC = null;
            this.qIceC = null;
            this.badlandsRegimeC = null;
            this.recC = null;
        }

        MacroTileData(double originXC, double originZC, double[] zC, double[] zDeltaC,
                      float[] slope128C, float[] localCutC, float[] localReliefC,
                      float[] qWaterC, float[] qIceC, float[] badlandsRegimeC, short[] recC) {
            this.originXC = originXC;
            this.originZC = originZC;
            this.zC = zC;
            this.zDeltaC = zDeltaC;
            this.slope128C = slope128C;
            this.localCutC = localCutC;
            this.localReliefC = localReliefC;
            this.qWaterC = qWaterC;
            this.qIceC = qIceC;
            this.badlandsRegimeC = badlandsRegimeC;
            this.recC = recC;
        }
    }

    private static final MacroTileData SKIP_MACRO = new MacroTileData();

    private static final class TileData {
        final double originX, originZ;
        final double[] z;
        final double[] zDelta;
        final float[] youngW;
        final float[] foldW;
        final float[] blockW;
        final float[] oldHillW;
        final float[] platW;
        final float[] fpFade;
        final float[] ridgeCurv;
        final float[] slope16;
        final float[] foldStrata;
        final float[] softRock;
        final float[] basement;
        final float[] sedCover;
        final float[] strataW;
        final float[] etchW;
        final float[] inselCore;
        final float[] localCut;
        final float[] localZTop;
        final float[] hortonW;
        final float[] volcW;
        final float[] qWater;
        final float[] qIce;
        final short[] rec;
        volatile double[][] cirqueHeads;

        /** Sentinel for ocean/flat-lowland skipped tiles. */
        TileData() {
            this.originX = 0.0;
            this.originZ = 0.0;
            this.z = null;
            this.zDelta = null;
            this.youngW = null;
            this.foldW = null;
            this.blockW = null;
            this.oldHillW = null;
            this.platW = null;
            this.fpFade = null;
            this.ridgeCurv = null;
            this.slope16 = null;
            this.foldStrata = null;
            this.softRock = null;
            this.basement = null;
            this.sedCover = null;
            this.strataW = null;
            this.etchW = null;
            this.inselCore = null;
            this.localCut = null;
            this.localZTop = null;
            this.hortonW = null;
            this.volcW = null;
            this.qWater = null;
            this.qIce = null;
            this.rec = null;
            this.cirqueHeads = null;
        }

        TileData(double ox, double oz, double[] z, double[] zDelta,
                 float[] youngW, float[] foldW, float[] blockW, float[] oldHillW, float[] platW, float[] fpFade,
                 float[] ridgeCurv, float[] slope16, float[] foldStrata,
                 float[] softRock, float[] basement, float[] sedCover,
                 float[] strataW, float[] etchW, float[] inselCore, float[] localCut, float[] localZTop,
                 float[] hortonW, float[] volcW,
                 float[] qWater, float[] qIce, short[] rec) {
            this.originX = ox;
            this.originZ = oz;
            this.z = z;
            this.zDelta = zDelta;
            this.youngW = youngW;
            this.foldW = foldW;
            this.blockW = blockW;
            this.oldHillW = oldHillW;
            this.platW = platW;
            this.fpFade = fpFade;
            this.ridgeCurv = ridgeCurv;
            this.slope16 = slope16;
            this.foldStrata = foldStrata;
            this.softRock = softRock;
            this.basement = basement;
            this.sedCover = sedCover;
            this.strataW = strataW;
            this.etchW = etchW;
            this.inselCore = inselCore;
            this.localCut = localCut;
            this.localZTop = localZTop;
            this.hortonW = hortonW;
            this.volcW = volcW;
            this.qWater = qWater;
            this.qIce = qIce;
            this.rec = rec;
            this.cirqueHeads = null;
        }
    }

    private static final double[][] EMPTY_CIRQUE_HEADS = new double[0][];

    private static final TileData SKIP_TILE = new TileData();

    private static final class State {
        final long seed;
        @SuppressWarnings("unused")
        final long epoch;
        final ConcurrentHashMap<Long, MacroTileData> macroTiles = new ConcurrentHashMap<>(64);
        final ConcurrentHashMap<Long, CompletableFuture<MacroTileData>> macroInFlight = new ConcurrentHashMap<>(32);
        final ConcurrentLinkedQueue<Long> macroOrder = new ConcurrentLinkedQueue<>();
        final AtomicInteger macroCount = new AtomicInteger(0);
        final ConcurrentHashMap<Long, TileData> tiles = new ConcurrentHashMap<>(128);
        final ConcurrentHashMap<Long, CompletableFuture<TileData>> tileInFlight = new ConcurrentHashMap<>(64);
        final ConcurrentLinkedQueue<Long> activeOrder = new ConcurrentLinkedQueue<>();
        final AtomicInteger activeCount = new AtomicInteger(0);

        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static double hypotFast(double a, double b) {
        return Math.sqrt(a * a + b * b);
    }

    private static volatile State STATE;

    static void bindSeed(long seed) {
        STATE = new State(seed, com.wegener.util.SeedEpoch.nextErosion());
    }

    static void clearState() {
        STATE = null;
    }

    private static State requireState() {
        State s = STATE;
        if (s == null) throw new IllegalStateException("MountainFastScape 种子未绑定");
        return s;
    }

    private static final class SolverScratch {
        final double[][] geoNodesC = new double[CN_C * CN_C][];
        final double[] geoHPreC = new double[CN_C * CN_C];
        final boolean[] volcCoreC = new boolean[CN_C * CN_C];
        final double[] hmC = new double[NNC];
        final double[][] geoNodesF = new double[CN_F * CN_F][];
        final boolean[] volcCoreF = new boolean[CN_F * CN_F];
        final double[] geoHNodeF = new double[CN_F * CN_F];
        final double[] geoFoldF = new double[CN_F * CN_F];
        final double[] warpXNodeF = new double[CN_F * CN_F];
        final double[] warpZNodeF = new double[CN_F * CN_F];
        final double[] beltNodeF = new double[CN_F * CN_F];

        final double[] vx = new double[NN];
        final double[] vz = new double[NN];
        final double[] hm16 = new double[NN];
        final double[] z = new double[NN];
        final double[] zInitial = new double[NN];
        final double[] zCeil = new double[NN];
        final double[] sinkZ = new double[NN];
        final boolean[] isSink = new boolean[NN];
        final boolean[] isOcean = new boolean[NN];
        final double[] precipW = new double[NN];
        final double[] uActive = new double[NN];
        final double[] kEff = new double[NN];
        final double[] dDiff = new double[NN];
        final double[] sMaxArr = new double[NN];
        final double[] volcProt = new double[NN];
        final double[] platW = new double[NN];
        final double[] strataW = new double[NN];
        final double[] capInt = new double[NN];
        final double[] etchW = new double[NN];
        final double[] inselCore = new double[NN];
        final double[] stepKMult = new double[NN];
        final double[] stepDMult = new double[NN];
        final double[] stepSMax = new double[NN];
        final double[] stepPlatScale = new double[NN];
        final double[] stepHard = new double[NN];
        final double[] stepHardY = new double[NN];
        final int[] strataP = new int[NN * 4];
        final double[] strataUV = new double[NN * 2];
        final double[] strataWarpOff = new double[NN];
        final double[] localCutTmp = new double[NN];
        final double[] localCutBuf = new double[NN];
        final double[] localZTopBuf = new double[NN];

        final float[] youngW = new float[NN];
        final float[] foldW = new float[NN];
        final float[] blockW = new float[NN];
        final float[] oldHillW = new float[NN];
        final float[] platWOut = new float[NN];
        final float[] fpFadeArr = new float[NN];
        final float[] foldStrata = new float[NN];
        final float[] softRock = new float[NN];
        final float[] basement = new float[NN];
        final float[] sedCover = new float[NN];
        final float[] strataWOut = new float[NN];
        final float[] etchWOut = new float[NN];
        final float[] inselCoreOut = new float[NN];
        final float[] hortonWOut = new float[NN];
        final float[] volcWOut = new float[NN];

        final double[] nbDist = new double[NN * 8];
        final double[] invNbDist = new double[NN * 8];
        final double[] invNbDist4 = new double[NN * 8];
        final double[] stepBeta = new double[NN];
        final double[] stepQPow = new double[NN];
        final double[] stepIceFrac = new double[NN];
        final int[] rec = new int[NN];
        final double[] recDist = new double[NN];
        final double[] area = new double[NN];
        final int[] stack = new int[NN];
        final int[] stackPos = new int[NN];
        final double[] zNext = new double[NN];
        final double[] zLap = new double[NN];
        final boolean[] closed = new boolean[NN];
        final IntMinHeap heap = new IntMinHeap(NN * 2);
        final double[] mfdSlopes = new double[8];
        final double[] mfdDist = new double[8];
        final int[] mfdNb = new int[8];
        final double[] sink6 = new double[6];
        final double[] valleyFloor = new double[NN];
        final double[] valleyFloorW = new double[NN];
        final double[] runoffNodeC = new double[CN_C * CN_C];
        final double[] bIceNodeC = new double[CN_C * CN_C];
        final double[] extIceNodeC = new double[CN_C * CN_C];
        final double[] ergMaskNodeC = new double[CN_C * CN_C];
        final double[] runoffNodeF = new double[CN_F * CN_F];
        final double[] bIceNodeF = new double[CN_F * CN_F];
        final double[] ergMaskNodeF = new double[CN_F * CN_F];
        final double[] bIce = new double[NN];
        final double[] extIce = new double[NN];
        final double[] qIce = new double[NN];
        final double[] qsIn = new double[NN];
        final double[] kIce = new double[NN];
        final double[] gNode = new double[NN];
        final double[] wb5 = new double[5];
        final byte[] macroSinkState = new byte[64];
        final double[] macroSinkLv = new double[64];
        final double[] macroSinkDx = new double[64];
        final double[] macroSinkDz = new double[64];
        final double[] macroSinkDnLv = new double[64];
        final double[] macroSinkTmp = new double[4];
    }

    private static final class SampleScratch {
        final double[] f = new double[22];
        final double[] fTmp = new double[22];
        final double[] rug4 = new double[4];
        final double[] deltaFp = new double[1];
        final double[] deltaTmp = new double[2];
        final double[] dissTmp = new double[7];
        final double[] macroDissTmp = new double[4];
    }

    private static final ThreadLocal<SolverScratch> SOLVER_SCRATCH = ThreadLocal.withInitial(SolverScratch::new);
    private static final ThreadLocal<SampleScratch> SAMPLE_SCRATCH = ThreadLocal.withInitial(SampleScratch::new);

    private static MacroTileData getMacroTile(State st, int mx, int mz) {
        long key = HashKeys.of(mx, mz);
        MacroTileData mt = st.macroTiles.get(key);
        if (mt != null) return mt;
        CompletableFuture<MacroTileData> mine = new CompletableFuture<>();
        CompletableFuture<MacroTileData> existing = st.macroInFlight.putIfAbsent(key, mine);
        if (existing != null) {
            return existing.join();
        }
        try {
            MacroTileData again = st.macroTiles.get(key);
            if (again != null) {
                mine.complete(again);
                return again;
            }
            mt = solveMacroTile(st, mx, mz);
            MacroTileData chosen;
            if (mt == SKIP_MACRO) {
                if (st.macroTiles.size() >= MAX_TOTAL_ENTRIES) {
                    st.macroTiles.clear();
                    st.macroOrder.clear();
                    st.macroCount.set(0);
                }
                MacroTileData prev = st.macroTiles.putIfAbsent(key, SKIP_MACRO);
                chosen = prev != null ? prev : SKIP_MACRO;
            } else {
                MacroTileData prev = st.macroTiles.putIfAbsent(key, mt);
                if (prev != null) {
                    chosen = prev;
                } else {
                    chosen = mt;
                    st.macroOrder.add(key);
                    if (st.macroCount.incrementAndGet() > MAX_MACRO_TILES) {
                        Long old = st.macroOrder.poll();
                        if (old != null && st.macroTiles.remove(old) != null) {
                            st.macroCount.decrementAndGet();
                        }
                    }
                }
            }
            mine.complete(chosen);
            return chosen;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            st.macroInFlight.remove(key, mine);
        }
    }

    private static TileData getTile(State st, int tx, int tz) {
        long key = HashKeys.of(tx, tz);
        TileData td = st.tiles.get(key);
        if (td != null) return td;
        CompletableFuture<TileData> mine = new CompletableFuture<>();
        CompletableFuture<TileData> existing = st.tileInFlight.putIfAbsent(key, mine);
        if (existing != null) {
            return existing.join();
        }
        try {
            TileData again = st.tiles.get(key);
            if (again != null) {
                mine.complete(again);
                return again;
            }
            td = solveTile(st, tx, tz);
            TileData chosen;
            if (td == SKIP_TILE) {
                if (st.tiles.size() >= MAX_TOTAL_ENTRIES) {
                    st.tiles.clear();
                    st.activeOrder.clear();
                    st.activeCount.set(0);
                }
                TileData prev = st.tiles.putIfAbsent(key, SKIP_TILE);
                chosen = prev != null ? prev : SKIP_TILE;
            } else {
                TileData prev = st.tiles.putIfAbsent(key, td);
                if (prev != null) {
                    chosen = prev;
                } else {
                    chosen = td;
                    st.activeOrder.add(key);
                    if (st.activeCount.incrementAndGet() > MAX_ACTIVE_TILES) {
                        Long old = st.activeOrder.poll();
                        if (old != null && st.tiles.remove(old) != null) {
                            st.activeCount.decrementAndGet();
                        }
                    }
                }
            }
            mine.complete(chosen);
            return chosen;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            st.tileInFlight.remove(key, mine);
        }
    }

    private static boolean isActiveNode(double[] v) {
        return v[0] >= 28.0 || v[40] >= 5.0 || v[4] >= 5.0 || v[3] >= 0.08 || v[39] >= 0.16
            || (v[28] >= 76.0 && (v[34] >= 22.0 || v[1] >= 0.15
                || (v[2] >= 0.20 && v[14] >= 0.45) || v[29] >= 0.05))
            || (v[28] >= 74.0 && v[1] >= 0.28 && v[12] >= 0.35 && v[5] >= 12.0);
    }

    /** Continuous multi-scale unjointed granite core weight ∈ [0, 1] for warm craton etchplains (zero grid regularity). */
    public static double inselbergCoreField(long seed, double wx, double wz) {
        double qx = wx + 55.0 * Relief.fbmPublic(seed ^ 0x1A5C1L, wx, wz, 340.0, 2, 0.5);
        double qz = wz + 55.0 * Relief.fbmPublic(seed ^ 0x1A5C2L, wx, wz, 340.0, 2, 0.5);
        double macroComp = Relief.fbmPublic(seed ^ 0x1A5C3L, qx, qz, 340.0, 2, 0.45);
        double mesoComp = Relief.fbmPublic(seed ^ 0x1A5C4L, qx, qz, 155.0, 2, 0.50);
        // Two warped conjugate fracture sets: near-zero crossings are deeply weathered saprolite corridors
        double f1 = Math.abs(Relief.fbmPublic(seed ^ 0x1A5C5L, qx * 0.85 - qz * 0.52, qx * 0.52 + qz * 0.85, 290.0, 2, 0.45));
        double f2 = Math.abs(Relief.fbmPublic(seed ^ 0x1A5C6L, qx * 0.48 + qz * 0.88, -qx * 0.88 + qz * 0.48, 250.0, 2, 0.45));
        double unfractured = Math.min(sstep(0.08, 0.42, f1), sstep(0.08, 0.42, f2));
        double largeCore = sstep(0.35, 0.80, macroComp + 0.25 * mesoComp) * unfractured;
        double clusterCore = sstep(0.48, 0.92, 0.45 * macroComp + 0.72 * mesoComp) * sstep(0.06, 0.32, Math.min(f1, f2));
        return Math.min(1.0, Math.max(largeCore, 0.90 * clusterCore));
    }

    private static double inselbergCoreMacro(long seed, double wx, double wz) {
        double c = inselbergCoreField(seed, wx, wz);
        c = Math.max(c, inselbergCoreField(seed, wx + 48.0, wz));
        c = Math.max(c, inselbergCoreField(seed, wx - 48.0, wz));
        c = Math.max(c, inselbergCoreField(seed, wx, wz + 48.0));
        c = Math.max(c, inselbergCoreField(seed, wx, wz - 48.0));
        return c;
    }

    /** Stage-1 (128m) anti-aliasing caprock integrity: preserves 60-110m mesa/butte cores while letting macro joint belts incise. */
    private static double caprockIntegrityMacro(long seed, double wx, double wz, double volc) {
        double c0 = Relief.caprockIntegrity(seed, wx, wz, volc);
        double c1 = Relief.caprockIntegrity(seed, wx + 44.0, wz, volc);
        double c2 = Relief.caprockIntegrity(seed, wx - 22.0, wz + 38.0, volc);
        double cMax = Math.max(c0, Math.max(c1, c2));
        double cAvg = (c0 + c1 + c2) * (1.0 / 3.0);
        return 0.55 * cMax + 0.45 * cAvg;
    }

    private static double strikeAlignedBelt(long seed, double wx, double wz, double e1Val, double mtn) {
        double isoBelt = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x57B1C4L, wx, wz, 420.0, 2, 0.5);
        double strikeGate = sstep(3500.0, 1800.0, e1Val) * sstep(35.0, 110.0, mtn);
        if (strikeGate <= 1e-6) return isoBelt;
        double e1Warp = e1Val + 140.0 * Relief.fbmPublic(seed ^ 0x57B1C3L, wx, wz, 520.0, 2, 0.5);
        double strikeBelt = 0.5 + 0.5 * Math.cos(2.0 * Math.PI * e1Warp / 460.0);
        return isoBelt + (strikeBelt - isoBelt) * (0.58 * strikeGate);
    }

    private static MacroTileData solveMacroTile(State st, int mx, int mz) {
        double originXC = mx * (double) MACRO_TILE - HALO_C;
        double originZC = mz * (double) MACRO_TILE - HALO_C;
        int gi0C = mx * 32 - 12;
        int gj0C = mz * 32 - 12;

        // Fast conservative skip across [mx*2048 - 512 .. mx*2048 + 2560] aligned to CN_C=15 (7x7 cached nodes)
        double maxMacro = -999.0;
        boolean anyActive = false;
        for (int cj = 1; cj < CN_C; cj += 2) {
            int nj = gj0C + cj * 4;
            for (int ci = 1; ci < CN_C; ci += 2) {
                double[] v = Relief.fastScapeNode(gi0C + ci * 4, nj);
                if (v[28] > maxMacro) maxMacro = v[28];
                if (isActiveNode(v)) anyActive = true;
            }
        }
        if (maxMacro < SEA - 6.0 || !anyActive) {
            return SKIP_MACRO;
        }

        long seed = st.seed;
        SolverScratch sc = SOLVER_SCRATCH.get();

        double[][] geoNodesC = sc.geoNodesC;
        double[] geoHPreC = sc.geoHPreC;
        boolean[] volcCoreC = sc.volcCoreC;
        for (int cj = 0; cj < CN_C; cj++) {
            int nj = gj0C + cj * 4;
            double wz = nj * 64.0;
            boolean evenJ = (cj & 1) == 0;
            for (int ci = 0; ci < CN_C; ci++) {
                int idx = cj * CN_C + ci;
                int ni = gi0C + ci * 4;
                double wx = ni * 64.0;
                double[] v = Relief.fastScapeNode(ni, nj);
                geoNodesC[idx] = v;
                geoHPreC[idx] = (((int) v[42] & 15) != 0 && v[28] > 63.5)
                    ? Relief.preHydroFastScapeHeight(wx, wz, v)
                    : v[28];
                if (v[36] > 0.05 || v[38] > 0.05 || v[41] > 0.05) {
                    volcCoreC[idx] = (MacroTerrain.calderaAt(wx, wz) != null
                        || MacroTerrain.inActiveVolcanoCore(wx, wz, 230.4));
                } else {
                    volcCoreC[idx] = false;
                }
                // 0.9.0 Rank 7：Stage-1 上游气候水量平衡/LGM 冰川平衡/MacroHydro 冰通量对齐至原生 512m 格心（8×8=64 节点替代 15×15=225），
                // 精确命中 MacroClimate.coast(512m) 与 MacroHydro HCell(512m) 格心零插值开销，随后双线性回填奇数 256m 节点。
                if (evenJ && (ci & 1) == 0) {
                    MacroClimate.waterBalanceMmInto(wx, wz, geoHPreC[idx], sc.wb5);
                    sc.runoffNodeC[idx] = Math.max(0.04, sc.wb5[2] / RUNOFF_MM_REF);
                    double tNode = sc.wb5[3];
                    sc.bIceNodeC[idx] = (tNode <= 12.0 ? MacroClimate.lgmGlacierMassBalance(wx, wz, geoHPreC[idx]) : -4000.0) / RUNOFF_MM_REF;
                    sc.extIceNodeC[idx] = (geoHPreC[idx] > SEA && tNode <= 12.0) ? (32.0 * MacroHydro.iceFluxAt(wx, wz)) : 0.0;
                }
                sc.ergMaskNodeC[idx] = Relief.aridErgMaskAt(wx, wz, v);
            }
        }
        // 双线性插值将 8×8 原生 512m 上游气候/冰通量网格回填至 15×15（256m）Stage-1 网格（严格 P6 确定性）
        for (int cj = 0; cj < CN_C; cj += 2) {
            int row = cj * CN_C;
            for (int ci = 1; ci < CN_C; ci += 2) {
                int idx = row + ci;
                sc.runoffNodeC[idx] = 0.5 * (sc.runoffNodeC[idx - 1] + sc.runoffNodeC[idx + 1]);
                sc.bIceNodeC[idx] = 0.5 * (sc.bIceNodeC[idx - 1] + sc.bIceNodeC[idx + 1]);
                sc.extIceNodeC[idx] = 0.5 * (sc.extIceNodeC[idx - 1] + sc.extIceNodeC[idx + 1]);
            }
        }
        for (int cj = 1; cj < CN_C; cj += 2) {
            int row = cj * CN_C;
            int prevRow = (cj - 1) * CN_C;
            int nextRow = (cj + 1) * CN_C;
            for (int ci = 0; ci < CN_C; ci++) {
                int idx = row + ci;
                sc.runoffNodeC[idx] = 0.5 * (sc.runoffNodeC[prevRow + ci] + sc.runoffNodeC[nextRow + ci]);
                sc.bIceNodeC[idx] = 0.5 * (sc.bIceNodeC[prevRow + ci] + sc.bIceNodeC[nextRow + ci]);
                sc.extIceNodeC[idx] = 0.5 * (sc.extIceNodeC[prevRow + ci] + sc.extIceNodeC[nextRow + ci]);
            }
        }

        double[] vxC = sc.vx;
        double[] vzC = sc.vz;
        double[] hmC = sc.hmC;
        double[] zC = new double[NNC];
        double[] zDeltaC = new double[NNC];
        double[] zInitC = sc.zInitial;
        double[] zCeilC = sc.zCeil;
        double[] sinkZC = sc.sinkZ;
        boolean[] isSinkC = sc.isSink;
        boolean[] isOceanC = sc.isOcean;
        Arrays.fill(isSinkC, 0, NNC, false);
        Arrays.fill(isOceanC, 0, NNC, false);
        double[] precipWC = sc.precipW;
        double[] uActC = sc.uActive;
        double[] kEffC = sc.kEff;
        double[] dDiffC = sc.dDiff;
        double[] sMaxC = sc.sMaxArr;
        double[] volcProtC = sc.volcProt;
        double[] platWC = sc.platW;
        double[] strataWC = sc.strataW;
        double[] capIntC = sc.capInt;
        double[] etchWC = sc.etchW;
        double[] inselCoreC = sc.inselCore;
        double[] runoffNodeC = sc.runoffNodeC;
        double[] bIceNodeC = sc.bIceNodeC;
        double[] extIceNodeC = sc.extIceNodeC;
        double[] ergMaskNodeC = sc.ergMaskNodeC;
        double[] bIceC = sc.bIce;
        double[] extIceC = sc.extIce;
        double[] kIceC = sc.kIce;
        double[] qIceBufC = sc.qIce;
        double[] gNodeC = sc.gNode;
        float[] badlandsRegimeC = new float[NNC];

        int gx0C = mx * TILE_NODES_C - PAD_NODES_C;
        int gz0C = mz * TILE_NODES_C - PAD_NODES_C;
        int mSinkCx0 = Math.floorDiv((int) Math.floor(originXC), 512);
        int mSinkCz0 = Math.floorDiv((int) Math.floor(originZC), 512);
        byte[] mSinkState = sc.macroSinkState;
        double[] mSinkLv = sc.macroSinkLv;
        double[] mSinkTmp = sc.macroSinkTmp;
        Arrays.fill(mSinkState, (byte) 0);
        java.util.List<MacroHydro.KarstConduit> karstConduitsC = MacroHydro.karstConduitsNear(
            (int) Math.floor(originXC - 360.0), (int) Math.floor(originZC - 360.0),
            (int) Math.ceil(originXC + (NC - 1) * STEP_C + 360.0), (int) Math.ceil(originZC + (NC - 1) * STEP_C + 360.0));

        for (int j = 0; j < NC; j++) {
            double baseZ = originZC + j * STEP_C;
            int gj = gz0C + j;
            for (int i = 0; i < NC; i++) {
                int idx = j * NC + i;
                double baseX = originXC + i * STEP_C;
                int gi = gx0C + i;
                boolean border = (i == 0 || i == NC - 1 || j == 0 || j == NC - 1);
                double wx, wz;
                if (border) {
                    wx = baseX; wz = baseZ;
                } else {
                    long h = hash2(seed ^ 0xC64F01L, gi, gj);
                    wx = baseX + ((((h >>> 11) & 0xFFFF) / 65536.0) - 0.5) * 0.56 * STEP_C;
                    wz = baseZ + ((((h >>> 27) & 0xFFFF) / 65536.0) - 0.5) * 0.56 * STEP_C;
                }
                vxC[idx] = wx; vzC[idx] = wz;
                double karstW = karstConduitsC.isEmpty() ? 0.0 : karstInfilWeight(karstConduitsC, wx, wz);

                double cfx = (wx - originXC) / 256.0;
                double cfz = (wz - originZC) / 256.0;
                int ci0 = Math.max(0, Math.min(CN_C - 2, (int) Math.floor(cfx)));
                int cj0 = Math.max(0, Math.min(CN_C - 2, (int) Math.floor(cfz)));
                double ctx = Math.max(0.0, Math.min(1.0, cfx - ci0));
                double ctz = Math.max(0.0, Math.min(1.0, cfz - cj0));
                int c00 = cj0 * CN_C + ci0, c10 = c00 + 1, c01 = c00 + CN_C, c11 = c01 + 1;
                double[] v00 = geoNodesC[c00], v10 = geoNodesC[c10], v01 = geoNodesC[c01], v11 = geoNodesC[c11];

                double hm = bilerp(geoHPreC[c00], geoHPreC[c10], geoHPreC[c01], geoHPreC[c11], ctx, ctz);
                hmC[idx] = hm;

                double mtn = bilerp(v00[0], v10[0], v01[0], v11[0], ctx, ctz);
                double crat = bilerp(v00[1], v10[1], v01[1], v11[1], ctx, ctz);
                double sed = bilerp(v00[2], v10[2], v01[2], v11[2], ctx, ctz);
                double hillProv = bilerp(v00[3], v10[3], v01[3], v11[3], ctx, ctz);
                double br = bilerp(v00[4], v10[4], v01[4], v11[4], ctx, ctz);
                double temp = bilerp(v00[5], v10[5], v01[5], v11[5], ctx, ctz);
                double precip = bilerp(v00[6], v10[6], v01[6], v11[6], ctx, ctz);
                double kRock = bilerp(v00[11], v10[11], v01[11], v11[11], ctx, ctz);
                double baseR = bilerp(v00[12], v10[12], v01[12], v11[12], ctx, ctz);
                double softR = bilerp(v00[13], v10[13], v01[13], v11[13], ctx, ctz);
                double arid = bilerp(v00[14], v10[14], v01[14], v11[14], ctx, ctz);
                double carb = bilerp(v00[15], v10[15], v01[15], v11[15], ctx, ctz);
                double qSed = bilerp(v00[18], v10[18], v01[18], v11[18], ctx, ctz);
                double foldBelt = bilerp(v00[19], v10[19], v01[19], v11[19], ctx, ctz);
                double tablePre = bilerp(v00[29], v10[29], v01[29], v11[29], ctx, ctz);

                double volc = bilerp(v00[41], v10[41], v01[41], v11[41], ctx, ctz);
                double suture = bilerp(v00[39], v10[39], v01[39], v11[39], ctx, ctz);
                double plateau = bilerp(v00[34], v10[34], v01[34], v11[34], ctx, ctz);
                double hs = bilerp(v00[36], v10[36], v01[36], v11[36], ctx, ctz);
                double arcV = bilerp(v00[38], v10[38], v01[38], v11[38], ctx, ctz);
                double foldEnv = bilerp(v00[40], v10[40], v01[40], v11[40], ctx, ctz);
                double fold = bilerp(v00[37], v10[37], v01[37], v11[37], ctx, ctz);
                double ergMask = bilerp(ergMaskNodeC[c00], ergMaskNodeC[c10], ergMaskNodeC[c01], ergMaskNodeC[c11], ctx, ctz);

                double vc = bilerp(volcCoreC[c00] ? 1.0 : 0.0, volcCoreC[c10] ? 1.0 : 0.0,
                                   volcCoreC[c01] ? 1.0 : 0.0, volcCoreC[c11] ? 1.0 : 0.0, ctx, ctz);
                double vp = Math.max(Math.max(sstep(0.25, 0.70, hs), sstep(0.25, 0.70, arcV)), vc);

                double macroSink = Double.NaN;
                if (hm >= SEA - 6.0) {
                    int hcx = Math.floorDiv((int) Math.floor(wx), 512);
                    int hcz = Math.floorDiv((int) Math.floor(wz), 512);
                    int lix = hcx - mSinkCx0, liz = hcz - mSinkCz0;
                    int sKind;
                    double sLv, sDx, sDz, sDnLv;
                    if ((lix | liz) >= 0 && lix < 8 && liz < 8) {
                        int sSlot = (liz << 3) | lix;
                        byte stB = mSinkState[sSlot];
                        if (stB == 0) {
                            int k = MacroHydro.fastScapeMacroCellSink(hcx, hcz, mSinkTmp);
                            stB = (byte) (k + 1);
                            mSinkState[sSlot] = stB;
                            mSinkLv[sSlot] = mSinkTmp[0];
                            sc.macroSinkDx[sSlot] = mSinkTmp[1];
                            sc.macroSinkDz[sSlot] = mSinkTmp[2];
                            sc.macroSinkDnLv[sSlot] = mSinkTmp[3];
                        }
                        sKind = stB - 1;
                        sLv = mSinkLv[sSlot];
                        sDx = sc.macroSinkDx[sSlot];
                        sDz = sc.macroSinkDz[sSlot];
                        sDnLv = sc.macroSinkDnLv[sSlot];
                    } else {
                        sKind = MacroHydro.fastScapeMacroCellSink(hcx, hcz, mSinkTmp);
                        sLv = mSinkTmp[0];
                        sDx = mSinkTmp[1];
                        sDz = mSinkTmp[2];
                        sDnLv = mSinkTmp[3];
                    }
                    if (sKind == 1) {
                        if (hm <= sLv + 2.5) macroSink = sLv;
                    } else if (sKind == 2) {
                        double cx0 = hcx * 512.0 + 256.0, cz0 = hcz * 512.0 + 256.0;
                        double dxS = wx - cx0, dzS = wz - cz0;
                        double segL2 = sDx * sDx + sDz * sDz;
                        double uSeg = segL2 > 1.0 ? Math.max(0.0, Math.min(1.0, (dxS * sDx + dzS * sDz) / segL2)) : 0.0;
                        double pdx = dxS - uSeg * sDx, pdz = dzS - uSeg * sDz;
                        if (pdx * pdx + pdz * pdz <= 175.0 * 175.0) {
                            macroSink = sLv + (sDnLv - sLv) * uSeg;
                        }
                    }
                }
                boolean wetMacro = Double.isFinite(macroSink);
                boolean ocean = !wetMacro && (hm <= SEA);
                isOceanC[idx] = ocean;
                if (border || ocean || wetMacro) {
                    isSinkC[idx] = true;
                    sinkZC[idx] = wetMacro ? macroSink : (ocean ? Math.min(hm, SEA) : Math.max(SEA + 0.5, hm));
                }

                double wy = sstep(32.0, 125.0, mtn) * (1.0 - 0.85 * vp);
                double wfo = sstep(6.0, 32.0, foldEnv) * (1.0 - 0.75 * wy) * (1.0 - 0.80 * vp);
                double wbl = sstep(6.0, 32.0, br) * (1.0 - 0.75 * wy) * (1.0 - 0.80 * vp);
                double ew = 0.0;
                double iCore = 0.0;
                if (crat > 0.28 && baseR > 0.35 && temp > 12.0 && mtn < 35.0 && hm > 74.0) {
                    double etchCore = Math.min(
                        Math.min(sstep(0.28, 0.64, crat), sstep(0.35, 0.70, baseR)),
                        Math.min(sstep(12.0, 18.0, temp), Math.min(1.0 - sstep(16.0, 35.0, mtn), sstep(74.0, 92.0, hm))));
                    if (etchCore > 1e-4) {
                        double etchPatch = sstep(-0.12, 0.38, Relief.fbmPublic(seed ^ 0x1A5E7L, wx, wz, 2200.0, 2, 0.5));
                        double etchAridDamp = 1.0 - 0.35 * sstep(0.80, 0.98, arid);
                        // Sedimentary/basalt caprock tablelands (tablePre) shield underlying craton basement from etchplain stripping
                        double tableShield = 1.0 - sstep(0.22, 0.58, tablePre);
                        ew = Math.min(etchCore, etchPatch) * etchAridDamp * tableShield * (1.0 - 0.85 * vp) * (1.0 - karstW);
                        if (ew > 0.02) {
                            iCore = inselbergCoreMacro(seed, wx, wz);
                        }
                    }
                }
                double lipCool = Math.max(0.0, volc - vp);
                double lithLayer = Math.max(Math.max(Math.max(sed, qSed), 0.72 * lipCool),
                    Math.max(carb, 0.60 * crat * (1.0 - 0.50 * baseR)));
                double warmHumidKarst = sstep(0.28, 0.55, carb) * sstep(0.32, 0.50, precip) * sstep(6.0, 13.0, temp);
                double sw = sstep(0.22, 0.58, lithLayer)
                    * (1.0 - sstep(0.18, 0.52, foldBelt))
                    * (1.0 - sstep(28.0, 75.0, mtn))
                    * (1.0 - 0.55 * sstep(0.42, 0.85, volc))
                    * (1.0 - 0.85 * vp)
                    * (1.0 - karstW)
                    * (1.0 - ergMask)
                    * (1.0 - 0.95 * warmHumidKarst)
                    * (1.0 - ew);
                double sub = Math.max(Math.max(sed, qSed), Math.max(0.8 * crat, 0.70 * lipCool));
                double hortonW = 0.0;
                if (arid > 0.45 && sub > 0.15 && mtn < 80.0 && hm > 72.0 && temp > 3.5 && ergMask < 0.999) {
                    double hCore = Math.min(
                        Math.min(sstep(0.45, 0.78, arid), sstep(0.15, 0.50, sub)),
                        Math.min(sstep(3.5, 10.0, temp), Math.min(1.0 - sstep(35.0, 80.0, mtn), sstep(72.0, 90.0, hm))));
                    hortonW = hCore * (1.0 - 0.85 * sstep(0.35, 0.75, foldBelt)) * (1.0 - 0.85 * vp) * (1.0 - karstW) * (1.0 - ergMask);
                }
                double wTable = Math.max(tablePre, sw * sstep(84.0, 110.0, hm) * (1.0 - wy))
                    * (1.0 - 0.85 * vp) * (1.0 - karstW) * (1.0 - 0.95 * warmHumidKarst) * (1.0 - ew);
                sw = Math.max(sw, Math.max(0.85 * hortonW * (1.0 - sstep(0.22, 0.58, foldBelt)), 0.90 * wTable) * (1.0 - ew));
                double wStratReg = Math.max(hortonW, 0.85 * wTable);
                badlandsRegimeC[idx] = (float) Math.max(hortonW, 0.72 * wTable);
                volcProtC[idx] = Math.max(vp, 0.65 * volc * (1.0 - 0.72 * wStratReg));
                double wpl = Math.max(sstep(25.0, 68.0, plateau) * (1.0 - 0.96 * sstep(75.0, 155.0, mtn)),
                                      0.65 * crat * (1.0 - wy)) * (1.0 - 0.80 * vp);
                wpl *= (1.0 - 0.92 * ew) * (1.0 - 0.92 * wStratReg);
                double woh = Math.max(hillProv, sstep(0.18, 0.58, suture))
                    * (1.0 - wy) * (1.0 - 0.75 * wpl) * (1.0 - 0.50 * wfo) * (1.0 - 0.80 * vp) * (1.0 - 0.75 * ew);
                double ci = (sw > 0.02 || wStratReg > 0.02) ? caprockIntegrityMacro(seed, wx, wz, volc) : 0.5;
                platWC[idx] = wpl;
                strataWC[idx] = sw;
                capIntC[idx] = ci;
                etchWC[idx] = ew;
                inselCoreC[idx] = iCore;

                double foldStrip = (foldEnv > 4.0) ? wfo * fold : 0.0;
                double hillSeed = woh > 0.02
                    ? woh * (22.0 * (0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x41118L, wx, wz, 360.0, 2, 0.5))
                           + 10.0 * (0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x41119L, wx, wz, 160.0, 2, 0.5)) - 6.0)
                    : 0.0;
                double activeReliefMask = Math.min(1.0, wy + wfo + wbl + woh + wpl * sstep(72.0, 96.0, hm)
                    + wStratReg * sstep(72.0, 90.0, hm) + ew * sstep(72.0, 88.0, hm));
                double symBreak = (activeReliefMask > 1e-4 && wpl < 0.999)
                    ? activeReliefMask * (1.0 - 0.85 * wpl) * (1.0 - 0.75 * wTable) * (1.0 - 0.65 * ew)
                        * ((3.5 + 4.5 * wy) * Relief.fbmPublic(seed ^ 0xB8A9C1L, wx, wz, 240.0, 2, 0.5)
                         + (1.8 + 2.2 * wy) * Relief.fbmPublic(seed ^ 0xB8A9C3L, wx, wz, 115.0, 2, 0.5))
                    : 0.0;
                if (wStratReg > 0.02 && wy < 0.5) {
                    // Conjugate fracture micro-weathering guides Hortonian/fluvial drainage along joints into canyons
                    symBreak += wStratReg * (1.4 * Relief.fbmPublic(seed ^ 0xB8A9C5L, wx, wz, 210.0, 2, 0.5) - 1.8 * (1.0 - ci));
                }

                double baseC = hm - foldStrip + hillSeed + symBreak;
                if (!ocean) baseC = Math.max(SEA + 1.2, baseC);
                zC[idx] = isSinkC[idx] ? sinkZC[idx] : Math.min(438.0, baseC);
                zInitC[idx] = zC[idx];

                double runoffFac = bilerp(runoffNodeC[c00], runoffNodeC[c10], runoffNodeC[c01], runoffNodeC[c11], ctx, ctz);
                double hortonRunoff = hortonW * (0.52 + 0.30 * softR) + wTable * (0.28 + 0.28 * arid) + ew * 0.25;
                double effRunoff = runoffFac + hortonRunoff;
                double bIceLocal = bilerp(bIceNodeC[c00], bIceNodeC[c10], bIceNodeC[c01], bIceNodeC[c11], ctx, ctz);
                double extIceLocal = bilerp(extIceNodeC[c00], extIceNodeC[c10], extIceNodeC[c01], extIceNodeC[c11], ctx, ctz);
                // Active karst subterranean drainage massifs infiltrate rainfall into the epikarst conduit rather than eroding via surface stream power.
                precipWC[idx] = 64.0 * effRunoff * (1.0 - 0.95 * karstW);
                gNodeC[idx] = G_HYBRID * Math.min(1.0, runoffFac + 0.30 * hortonRunoff);
                bIceC[idx] = 64.0 * bIceLocal * (1.0 - 0.85 * volcProtC[idx]);
                extIceC[idx] = extIceLocal * (1.0 - 0.85 * volcProtC[idx]);

                double e1Val = bilerp(v00[9], v10[9], v01[9], v11[9], ctx, ctz);
                double beltN = (wy + wfo + wbl + woh + wpl > 1e-4)
                    ? strikeAlignedBelt(seed, wx, wz, e1Val, mtn)
                    : 0.5;
                double beltK = 1.28 - 0.56 * beltN;
                double kRockEff = kRock + Math.max(
                    wStratReg * Math.max(0.0, (0.35 + 0.65 * softR) - kRock),
                    ew * Math.max(0.0, 0.88 - kRock));
                double lithK = (0.65 + 0.70 * kRockEff) * (1.0 - 0.24 * baseR * (1.0 - 0.85 * ew));
                double kRegime = wy * 2.35
                               + wfo * 0.72
                               + wbl * 0.68
                               + woh * 0.11
                               + wpl * 0.34
                               + wStratReg * 0.44
                               + ew * 0.98;
                double kFloor = 0.04 * activeReliefMask;
                double kBase = 0.135 * Math.max(kFloor, kRegime);
                kEffC[idx] = (kBase * lithK * beltK) * (1.0 - 0.78 * volcProtC[idx]) * (1.0 - karstW);
                kIceC[idx] = 0.18 * kEffC[idx];

                double ceilYoung = Math.min(444.0, hm + 20.0 + 0.06 * mtn);
                double ceilOther = Math.min(438.0, hm + 20.0);
                zCeilC[idx] = Math.min(444.0, wy * ceilYoung + (1.0 - wy) * ceilOther);

                double uYoungC = wy * (0.34 + 0.18 * sstep(50.0, 275.0, mtn));
                double uBlockC = wbl * 0.058;
                uActC[idx] = isSinkC[idx] ? 0.0 : (uYoungC + uBlockC) * (1.0 - karstW);

                double dBaseC = wy * 0.020 + wfo * 0.030 + wbl * 0.045 + woh * 0.090 + wpl * 0.015
                              + wStratReg * 0.012 + ew * 0.025;
                dDiffC[idx] = dBaseC * (1.0 - 0.70 * volcProtC[idx]) * (1.0 - 0.80 * karstW);

                double sYoungC = 0.58 + 0.20 * sstep(160.0, 300.0, hm) + 0.16 * (1.0 - softR) + 0.06 * baseR;
                double sStratC = 1.02 + 0.43 * ci;
                double sEtchC = 0.45 + 0.90 * iCore;
                double wSum = wy + wfo + wbl + woh + wpl + wStratReg + ew;
                double sMaxBaseC = (wSum > 1e-4)
                    ? (wy * sYoungC + wfo * 0.48 + wbl * 1.08 + woh * 0.38 + wpl * 1.06 + wStratReg * sStratC + ew * sEtchC) / wSum
                    : 0.70;
                sMaxC[idx] = Math.max(sMaxBaseC, 0.95 * karstW);
            }
        }

        solveFastScapeGrid(sc, NC, NB_IDX_29, N_STEPS_C, DT_C, EXP_M, 64.0, gNodeC, 320.0,
            DT_C * 0.008, 0.032, 0.095,
            vxC, vzC, zC, zInitC, zCeilC, sinkZC, precipWC, bIceC, extIceC, uActC, kEffC, kIceC, dDiffC, sMaxC,
            volcProtC, platWC, strataWC, capIntC, etchWC, inselCoreC, qIceBufC, isSinkC, isOceanC, null, null);

        float[] slope128C = new float[NNC];
        float[] localCutC = new float[NNC];
        float[] localReliefC = new float[NNC];
        float[] qWaterC = new float[NNC];
        float[] qIceC = new float[NNC];
        short[] recC = new short[NNC];
        double[] areaC = sc.area;
        int[] recArrC = sc.rec;
        for (int j = 0; j < NC; j++) {
            int row = j * NC;
            int jm = Math.max(0, j - 1) * NC;
            int jp = Math.min(NC - 1, j + 1) * NC;
            for (int i = 0; i < NC; i++) {
                int u = row + i;
                zDeltaC[u] = isOceanC[u] ? 0.0 : (zC[u] - hmC[u]);
                double xm = zC[row + Math.max(0, i - 1)], xp = zC[row + Math.min(NC - 1, i + 1)];
                double zm = zC[jm + i], zp = zC[jp + i];
                double gx = (xp - xm) / (2.0 * STEP_C);
                double gz = (zp - zm) / (2.0 * STEP_C);
                slope128C[u] = (float) hypotFast(gx, gz);
                // True active local topographic relief (max - min) within ±128m (3x3) distinguishes real canyons/scarps from flat stripped plains
                double zLo = zC[u], zHi = zC[u];
                int iLo = Math.max(0, i - 1), iHi = Math.min(NC - 1, i + 1);
                int jLo = Math.max(0, j - 1), jHi = Math.min(NC - 1, j + 1);
                for (int jj = jLo; jj <= jHi; jj++) {
                    int rj = jj * NC;
                    for (int ii = iLo; ii <= iHi; ii++) {
                        double zv = zC[rj + ii];
                        if (zv < zLo) zLo = zv;
                        if (zv > zHi) zHi = zv;
                    }
                }
                localReliefC[u] = (float) (zHi - zLo);
                qWaterC[u] = (float) areaC[u];
                qIceC[u] = (float) qIceBufC[u];
                recC[u] = (short) recArrC[u];
            }
        }
        // Lightweight 1-ring (±128m) decayed max of Stage-1 canyon incision depth for storm-free badlands/tableland queries
        double[] tmpC = sc.localCutTmp;
        for (int j = 0; j < NC; j++) {
            int row = j * NC;
            for (int i = 0; i < NC; i++) {
                double c0 = Math.max(0.0, -zDeltaC[row + i]);
                double cl = i > 0 ? 0.78 * Math.max(0.0, -zDeltaC[row + i - 1]) : 0.0;
                double cr = i + 1 < NC ? 0.78 * Math.max(0.0, -zDeltaC[row + i + 1]) : 0.0;
                tmpC[row + i] = Math.max(c0, Math.max(cl, cr));
            }
        }
        for (int j = 0; j < NC; j++) {
            int row = j * NC;
            for (int i = 0; i < NC; i++) {
                double c0 = tmpC[row + i];
                double cu = j > 0 ? 0.78 * tmpC[(j - 1) * NC + i] : 0.0;
                double cd = j + 1 < NC ? 0.78 * tmpC[(j + 1) * NC + i] : 0.0;
                localCutC[row + i] = (float) Math.max(c0, Math.max(cu, cd));
            }
        }

        return new MacroTileData(originXC, originZC, zC, zDeltaC, slope128C, localCutC, localReliefC, qWaterC, qIceC, badlandsRegimeC, recC);
    }

    private static TileData solveTile(State st, int tx, int tz) {
        long seed = st.seed;
        double tileX0 = tx * (double) TILE;
        double tileZ0 = tz * (double) TILE;
        int gi0F = tx * 8 - 2;
        int gj0F = tz * 8 - 2;

        // Fast conservative skip on 4x4 nodes aligned to CN_F=13 @ 64m covering [tile-128 .. tile+640]
        double maxMacro = -999.0;
        boolean anyActive = false;
        for (int cj = 0; cj < CN_F; cj += 4) {
            int nj = gj0F + cj;
            for (int ci = 0; ci < CN_F; ci += 4) {
                double[] v = Relief.fastScapeNode(gi0F + ci, nj);
                if (v[28] > maxMacro) maxMacro = v[28];
                if (isActiveNode(v)) anyActive = true;
            }
        }
        if (maxMacro < SEA - 6.0 || !anyActive) {
            return SKIP_TILE;
        }

        // Solve/fetch shared 2048x2048 Stage-1 macro-tile BEFORE touching Stage-2 SolverScratch arrays
        int mx = Math.floorDiv(tx, 4);
        int mz = Math.floorDiv(tz, 4);
        MacroTileData mt = getMacroTile(st, mx, mz);
        if (mt == SKIP_MACRO) {
            return SKIP_TILE;
        }
        double originXC = mt.originXC;
        double originZC = mt.originZC;
        double[] zDeltaC = mt.zDeltaC;
        float[] qIceMacroC = mt.qIceC;

        MacroHydro.FastScapeTileHydro tileHydro = MacroHydro.fastScapeTileHydro(tx, tz);

        SolverScratch sc = SOLVER_SCRATCH.get();
        double[] sink6 = sc.sink6;
        double[] valleyFloor = sc.valleyFloor;
        double[] valleyFloorW = sc.valleyFloorW;

        // =========================================================================
        // STAGE 2: Meso-Scale Refinement FastScape (STEP=16, HALO=128, N=49)
        // =========================================================================
        double originX = tileX0 - HALO;
        double originZ = tileZ0 - HALO;
        double[][] geoNodesF = sc.geoNodesF;
        boolean[] volcCoreF = sc.volcCoreF;
        double[] geoHNodeF = sc.geoHNodeF;
        double[] geoFoldF = sc.geoFoldF;
        double[] warpXNodeF = sc.warpXNodeF;
        double[] warpZNodeF = sc.warpZNodeF;
        double[] beltNodeF = sc.beltNodeF;
        for (int cj = 0; cj < CN_F; cj++) {
            int nj = gj0F + cj;
            double wz = nj * 64.0;
            for (int ci = 0; ci < CN_F; ci++) {
                int idx = cj * CN_F + ci;
                int ni = gi0F + ci;
                double wx64 = ni * 64.0;
                double[] v = Relief.fastScapeNode(ni, nj);
                geoNodesF[idx] = v;
                geoHNodeF[idx] = (((int) v[42] & 15) != 0 && v[28] > 63.5)
                    ? Relief.preHydroFastScapeHeight(wx64, wz, v)
                    : v[28];
                geoFoldF[idx] = v[37];
                if (v[36] > 0.05 || v[38] > 0.05 || v[41] > 0.05) {
                    volcCoreF[idx] = (MacroTerrain.calderaAt(wx64, wz) != null
                        || MacroTerrain.inActiveVolcanoCore(wx64, wz, 64.0));
                } else {
                    volcCoreF[idx] = false;
                }
                warpXNodeF[idx] = Relief.fbmPublic(seed ^ 0x7A91E1L, wx64, wz, 260.0, 2, 0.5);
                warpZNodeF[idx] = Relief.fbmPublic(seed ^ 0x7A91E2L, wx64, wz, 260.0, 2, 0.5);
                beltNodeF[idx] = strikeAlignedBelt(seed, wx64, wz, v[9], v[0]);
                MacroClimate.waterBalanceMmInto(wx64, wz, geoHNodeF[idx], sc.wb5);
                sc.runoffNodeF[idx] = Math.max(0.04, sc.wb5[2] / RUNOFF_MM_REF);
                double tNode = sc.wb5[3];
                sc.bIceNodeF[idx] = (tNode <= 12.0 ? MacroClimate.lgmGlacierMassBalance(wx64, wz, geoHNodeF[idx]) : -4000.0) / RUNOFF_MM_REF;
                sc.ergMaskNodeF[idx] = Relief.aridErgMaskAt(wx64, wz, v);
            }
        }

        double[] vx = sc.vx;
        double[] vz = sc.vz;
        double[] hm16 = sc.hm16;
        double[] z = sc.z;
        double[] zInitial = sc.zInitial;
        double[] zCeil = sc.zCeil;
        double[] sinkZ = sc.sinkZ;
        boolean[] isSink = sc.isSink;
        boolean[] isOcean = sc.isOcean;
        Arrays.fill(isSink, 0, NN, false);
        Arrays.fill(isOcean, 0, NN, false);
        double[] precipW = sc.precipW;
        double[] uActive = sc.uActive;
        double[] kEff = sc.kEff;
        double[] dDiff = sc.dDiff;
        double[] sMaxArr = sc.sMaxArr;
        double[] volcProt = sc.volcProt;
        double[] platW = sc.platW;
        double[] strataW = sc.strataW;
        double[] capInt = sc.capInt;
        double[] etchW = sc.etchW;
        double[] inselCore = sc.inselCore;
        double[] runoffNodeF = sc.runoffNodeF;
        double[] bIceNodeF = sc.bIceNodeF;
        double[] ergMaskNodeF = sc.ergMaskNodeF;
        double[] bIce = sc.bIce;
        double[] extIce = sc.extIce;
        double[] kIce = sc.kIce;
        double[] qIce = sc.qIce;
        double[] gNode = sc.gNode;

        float[] youngW = sc.youngW;
        float[] foldW = sc.foldW;
        float[] blockW = sc.blockW;
        float[] oldHillW = sc.oldHillW;
        float[] platWOut = sc.platWOut;
        float[] fpFadeArr = sc.fpFadeArr;
        float[] foldStrata = sc.foldStrata;
        float[] softRock = sc.softRock;
        float[] basement = sc.basement;
        float[] sedCover = sc.sedCover;
        float[] strataWOut = sc.strataWOut;
        float[] etchWOut = sc.etchWOut;
        float[] inselCoreOut = sc.inselCoreOut;
        float[] hortonWOut = sc.hortonWOut;
        float[] volcWOut = sc.volcWOut;

        int gx0 = tx * TILE_NODES - PAD_NODES;
        int gz0 = tz * TILE_NODES - PAD_NODES;
        java.util.List<MacroHydro.KarstConduit> karstConduitsF = MacroHydro.karstConduitsNear(
            (int) Math.floor(originX - 360.0), (int) Math.floor(originZ - 360.0),
            (int) Math.ceil(originX + (N - 1) * STEP + 360.0), (int) Math.ceil(originZ + (N - 1) * STEP + 360.0));

        for (int j = 0; j < N; j++) {
            double baseZ = originZ + j * STEP;
            int gj = gz0 + j;
            for (int i = 0; i < N; i++) {
                int idx = j * N + i;
                double baseX = originX + i * STEP;
                int gi = gx0 + i;
                boolean border = (i == 0 || i == N - 1 || j == 0 || j == N - 1);
                double wx, wz;
                if (border) {
                    wx = baseX; wz = baseZ;
                } else {
                    long h = hash2(seed ^ 0xF457CA9EL, gi, gj);
                    wx = baseX + ((((h >>> 11) & 0xFFFF) / 65536.0) - 0.5) * 0.52 * STEP;
                    wz = baseZ + ((((h >>> 27) & 0xFFFF) / 65536.0) - 0.5) * 0.52 * STEP;
                }
                vx[idx] = wx; vz[idx] = wz;
                double karstW = karstConduitsF.isEmpty() ? 0.0 : karstInfilWeight(karstConduitsF, wx, wz);

                double cfx = (wx - originX) / 64.0;
                double cfz = (wz - originZ) / 64.0;
                int ci0 = Math.max(0, Math.min(CN_F - 2, (int) Math.floor(cfx)));
                int cj0 = Math.max(0, Math.min(CN_F - 2, (int) Math.floor(cfz)));
                double ctx = Math.max(0.0, Math.min(1.0, cfx - ci0));
                double ctz = Math.max(0.0, Math.min(1.0, cfz - cj0));
                int c00 = cj0 * CN_F + ci0, c10 = c00 + 1, c01 = c00 + CN_F, c11 = c01 + 1;
                double[] v00 = geoNodesF[c00], v10 = geoNodesF[c10], v01 = geoNodesF[c01], v11 = geoNodesF[c11];

                double mtn = bilerp(v00[0], v10[0], v01[0], v11[0], ctx, ctz);
                double crat = bilerp(v00[1], v10[1], v01[1], v11[1], ctx, ctz);
                double sed = bilerp(v00[2], v10[2], v01[2], v11[2], ctx, ctz);
                double hillProv = bilerp(v00[3], v10[3], v01[3], v11[3], ctx, ctz);
                double br = bilerp(v00[4], v10[4], v01[4], v11[4], ctx, ctz);
                double temp = bilerp(v00[5], v10[5], v01[5], v11[5], ctx, ctz);
                double precip = bilerp(v00[6], v10[6], v01[6], v11[6], ctx, ctz);
                double kRock = bilerp(v00[11], v10[11], v01[11], v11[11], ctx, ctz);
                double baseR = bilerp(v00[12], v10[12], v01[12], v11[12], ctx, ctz);
                double softR = bilerp(v00[13], v10[13], v01[13], v11[13], ctx, ctz);
                double arid = bilerp(v00[14], v10[14], v01[14], v11[14], ctx, ctz);
                double carb = bilerp(v00[15], v10[15], v01[15], v11[15], ctx, ctz);
                double qSed = bilerp(v00[18], v10[18], v01[18], v11[18], ctx, ctz);
                double foldBelt = bilerp(v00[19], v10[19], v01[19], v11[19], ctx, ctz);
                double tablePre = bilerp(v00[29], v10[29], v01[29], v11[29], ctx, ctz);

                double volc = bilerp(v00[41], v10[41], v01[41], v11[41], ctx, ctz);
                double suture = bilerp(v00[39], v10[39], v01[39], v11[39], ctx, ctz);
                double plateau = bilerp(v00[34], v10[34], v01[34], v11[34], ctx, ctz);
                double hs = bilerp(v00[36], v10[36], v01[36], v11[36], ctx, ctz);
                double arcV = bilerp(v00[38], v10[38], v01[38], v11[38], ctx, ctz);
                double foldEnv = bilerp(v00[40], v10[40], v01[40], v11[40], ctx, ctz);
                double ergMask = bilerp(ergMaskNodeF[c00], ergMaskNodeF[c10], ergMaskNodeF[c01], ergMaskNodeF[c11], ctx, ctz);
                double hm = bicubicZ(geoHNodeF, CN_F, ci0, cj0, ctx, ctz);
                double fold = (foldEnv > 4.0)
                    ? bicubicZ(geoFoldF, CN_F, ci0, cj0, ctx, ctz)
                    : bilerp(v00[37], v10[37], v01[37], v11[37], ctx, ctz);
                hm16[idx] = hm;

                softRock[idx] = (float) softR;
                basement[idx] = (float) baseR;
                sedCover[idx] = (float) Math.max(Math.max(sed, qSed), carb);
                foldStrata[idx] = (float) fold;

                double vc = bilerp(volcCoreF[c00] ? 1.0 : 0.0, volcCoreF[c10] ? 1.0 : 0.0,
                                   volcCoreF[c01] ? 1.0 : 0.0, volcCoreF[c11] ? 1.0 : 0.0, ctx, ctz);
                double vp = Math.max(Math.max(sstep(0.25, 0.70, hs), sstep(0.25, 0.70, arcV)), vc);

                double wy = sstep(32.0, 125.0, mtn) * (1.0 - 0.85 * vp);
                double wfo = sstep(6.0, 32.0, foldEnv) * (1.0 - 0.75 * wy) * (1.0 - 0.80 * vp);
                double wbl = sstep(6.0, 32.0, br) * (1.0 - 0.75 * wy) * (1.0 - 0.80 * vp);
                double ew = 0.0;
                double iCore = 0.0;
                if (crat > 0.28 && baseR > 0.35 && temp > 12.0 && mtn < 35.0 && hm > 74.0) {
                    double etchCore = Math.min(
                        Math.min(sstep(0.28, 0.64, crat), sstep(0.35, 0.70, baseR)),
                        Math.min(sstep(12.0, 18.0, temp), Math.min(1.0 - sstep(16.0, 35.0, mtn), sstep(74.0, 92.0, hm))));
                    if (etchCore > 1e-4) {
                        double etchPatch = sstep(-0.12, 0.38, Relief.fbmPublic(seed ^ 0x1A5E7L, wx, wz, 2200.0, 2, 0.5));
                        double etchAridDamp = 1.0 - 0.35 * sstep(0.80, 0.98, arid);
                        double tableShield = 1.0 - sstep(0.22, 0.58, tablePre);
                        ew = Math.min(etchCore, etchPatch) * etchAridDamp * tableShield * (1.0 - 0.85 * vp) * (1.0 - karstW);
                        if (ew > 0.02) {
                            iCore = inselbergCoreField(seed, wx, wz);
                        }
                    }
                }
                double lipCool = Math.max(0.0, volc - vp);
                double lithLayer = Math.max(Math.max(Math.max(sed, qSed), 0.72 * lipCool),
                    Math.max(carb, 0.60 * crat * (1.0 - 0.50 * baseR)));
                double warmHumidKarst = sstep(0.28, 0.55, carb) * sstep(0.32, 0.50, precip) * sstep(6.0, 13.0, temp);
                double sw = sstep(0.22, 0.58, lithLayer)
                    * (1.0 - sstep(0.18, 0.52, foldBelt))
                    * (1.0 - sstep(28.0, 75.0, mtn))
                    * (1.0 - 0.55 * sstep(0.42, 0.85, volc))
                    * (1.0 - 0.85 * vp)
                    * (1.0 - karstW)
                    * (1.0 - ergMask)
                    * (1.0 - 0.95 * warmHumidKarst)
                    * (1.0 - ew);
                double sub = Math.max(Math.max(sed, qSed), Math.max(0.8 * crat, 0.70 * lipCool));
                double hortonW = 0.0;
                if (arid > 0.45 && sub > 0.15 && mtn < 80.0 && hm > 72.0 && temp > 3.5 && ergMask < 0.999) {
                    double hCore = Math.min(
                        Math.min(sstep(0.45, 0.78, arid), sstep(0.15, 0.50, sub)),
                        Math.min(sstep(3.5, 10.0, temp), Math.min(1.0 - sstep(35.0, 80.0, mtn), sstep(72.0, 90.0, hm))));
                    hortonW = hCore * (1.0 - 0.85 * sstep(0.35, 0.75, foldBelt)) * (1.0 - 0.85 * vp) * (1.0 - karstW) * (1.0 - ergMask);
                }
                double wTable = Math.max(tablePre, sw * sstep(84.0, 110.0, hm) * (1.0 - wy))
                    * (1.0 - 0.85 * vp) * (1.0 - karstW) * (1.0 - 0.95 * warmHumidKarst) * (1.0 - ew);
                sw = Math.max(sw, Math.max(0.85 * hortonW * (1.0 - sstep(0.22, 0.58, foldBelt)), 0.90 * wTable) * (1.0 - ew));
                double wStratReg = Math.max(hortonW, 0.85 * wTable);
                volcProt[idx] = Math.max(vp, 0.65 * volc * (1.0 - 0.72 * wStratReg));
                double wpl = Math.max(sstep(25.0, 68.0, plateau) * (1.0 - 0.96 * sstep(75.0, 155.0, mtn)),
                                      0.65 * crat * (1.0 - wy)) * (1.0 - 0.80 * vp);
                wpl *= (1.0 - 0.92 * ew) * (1.0 - 0.92 * wStratReg);
                double woh = Math.max(hillProv, sstep(0.18, 0.58, suture))
                    * (1.0 - wy) * (1.0 - 0.75 * wpl) * (1.0 - 0.50 * wfo) * (1.0 - 0.80 * vp) * (1.0 - 0.75 * ew);
                double ci = (sw > 0.02 || wStratReg > 0.02) ? Relief.caprockIntegrity(seed, wx, wz, volc) : 0.5;

                youngW[idx] = (float) wy;
                platW[idx] = wpl;
                platWOut[idx] = (float) wpl;
                foldW[idx] = (float) wfo;
                blockW[idx] = (float) wbl;
                oldHillW[idx] = (float) woh;
                strataW[idx] = sw;
                capInt[idx] = ci;
                etchW[idx] = ew;
                inselCore[idx] = iCore;
                strataWOut[idx] = (float) sw;
                etchWOut[idx] = (float) ew;
                inselCoreOut[idx] = (float) iCore;
                hortonWOut[idx] = (float) hortonW;
                volcWOut[idx] = (float) volc;

                double dRiv = 9999.0, wlRiv = Double.NaN, fpFade = 1.0, carvedH = Double.NaN;
                double baseLv = Double.NaN, baseDist = 9999.0;
                double lakeWL = Double.NaN;
                boolean wetLake = false, wetRiver = false, ocean = false;
                if (hm >= SEA - 6.0) {
                    tileHydro.evalSink(wx, wz, hm, sink6);
                    dRiv = sink6[0];
                    wlRiv = sink6[1];
                    fpFade = sink6[3];
                    baseLv = sink6[4];
                    baseDist = sink6[5];
                    carvedH = Double.isFinite(wlRiv) ? (wlRiv + (hm - wlRiv) * fpFade) : Double.NaN;
                    lakeWL = tileHydro.lakeWaterLevel(wx, wz, hm);
                    wetLake = Double.isFinite(lakeWL);
                    wetRiver = Double.isFinite(wlRiv) && dRiv <= 12.5;
                } else {
                    ocean = true;
                }
                fpFadeArr[idx] = (float) fpFade;
                double vFloor = Double.NaN, vFloorW = 0.0;
                if (!ocean && !wetLake && !wetRiver && Double.isFinite(baseLv) && baseDist > 1e-6) {
                    vFloor = Math.min(hm, baseLv);
                    vFloorW = baseDist;
                }
                valleyFloor[idx] = vFloor;
                valleyFloorW[idx] = vFloorW;

                double activeReliefMask = Math.min(1.0, wy + wfo + wbl + woh + wpl * sstep(72.0, 96.0, hm)
                    + wStratReg * sstep(72.0, 90.0, hm) + ew * sstep(72.0, 88.0, hm));

                double warpAmp = 42.0 * activeReliefMask * fpFade * (1.0 - 0.85 * wpl) * (1.0 - 0.85 * vp)
                    * (1.0 - 0.85 * karstW) * (1.0 - 0.85 * ew) * (1.0 - 0.55 * wTable);
                double sxC = wx + (warpAmp > 1e-4 ? warpAmp * bilerp(warpXNodeF[c00], warpXNodeF[c10], warpXNodeF[c01], warpXNodeF[c11], ctx, ctz) : 0.0);
                double szC = wz + (warpAmp > 1e-4 ? warpAmp * bilerp(warpZNodeF[c00], warpZNodeF[c10], warpZNodeF[c01], warpZNodeF[c11], ctx, ctz) : 0.0);
                double fxC = (sxC - originXC) / STEP_C;
                double fzC = (szC - originZC) / STEP_C;
                int i0C = Math.max(0, Math.min(NC - 2, (int) Math.floor(fxC)));
                int j0C = Math.max(0, Math.min(NC - 2, (int) Math.floor(fzC)));
                double zMacroUp = hm + bicubicZ(zDeltaC, NC, i0C, j0C,
                    Math.max(0.0, Math.min(1.0, fxC - i0C)), Math.max(0.0, Math.min(1.0, fzC - j0C)));

                if (hm >= SEA - 6.0 && !wetRiver && !wetLake && zMacroUp <= SEA + 1.5) {
                    ocean = MacroHydro.isOpenOceanAt(wx, wz) && hm <= SEA;
                }
                isOcean[idx] = ocean;

                if (border || ocean || wetLake || wetRiver) {
                    isSink[idx] = true;
                    double sz;
                    if (wetRiver) {
                        sz = Math.max(SEA + 0.5, wlRiv);
                    } else if (wetLake) {
                        sz = lakeWL;
                    } else if (ocean) {
                        sz = Math.min(zMacroUp, SEA);
                    } else {
                        sz = Math.max(SEA + 0.5, Double.isFinite(carvedH) ? Math.min(zMacroUp, carvedH) : zMacroUp);
                    }
                    sinkZ[idx] = sz;
                }

                double foldCrestFrac = (foldEnv > 6.0) ? Math.max(0.0, Math.min(1.0, (fold - 5.0) / Math.max(36.0, foldEnv))) : 0.0;
                double flankW = 4.0 * foldCrestFrac * (1.0 - foldCrestFrac);
                double flatGully = 0.0;
                if (wfo > 0.02 && flankW > 0.08 && fpFade > 0.05 && karstW < 0.999) {
                    double fxW = wx + 18.0 * Relief.fbmPublic(seed ^ 0xF1A711L, wx, wz, 160.0, 2, 0.5);
                    double fzW = wz + 18.0 * Relief.fbmPublic(seed ^ 0xF1A712L, wx, wz, 160.0, 2, 0.5);
                    double gRidge = softRidged(seed ^ 0xF1A710L, fxW, fzW, 115.0, 0.18);
                    flatGully = flankW * sstep(0.55, 0.14, gRidge) * (1.0 - karstW);
                }
                double foldAdd = (wfo > 0.02)
                    ? wfo * fpFade * (fold + 13.0 * Math.pow(foldCrestFrac, 1.35) - 3.0 * (1.0 - foldCrestFrac) - 7.5 * flatGully)
                    : 0.0;

                double fineSymBreak = (activeReliefMask > 1e-4 && fpFade > 1e-4 && wpl < 0.999)
                    ? activeReliefMask * fpFade * (1.0 - 0.80 * wpl) * (1.0 - 0.70 * wTable) * (1.0 - 0.65 * ew)
                        * 1.1 * Relief.fbmPublic(seed ^ 0xB8A9C2L, wx, wz, 48.0, 2, 0.5)
                    : 0.0;
                if (wStratReg > 0.02 && fpFade > 1e-4 && wy < 0.5) {
                    fineSymBreak += wStratReg * fpFade * (0.65 * Relief.fbmPublic(seed ^ 0xB8A9C6L, wx, wz, 56.0, 2, 0.5) - 1.35 * (1.0 - ci));
                }
                double zFineInit = zMacroUp + foldAdd + fineSymBreak;
                if (vFloorW > 1e-4 && zFineInit < vFloor) {
                    zFineInit += (vFloor - zFineInit) * vFloorW;
                }
                if (Double.isFinite(carvedH)) {
                    zFineInit = zFineInit + (Math.min(zFineInit, carvedH) - zFineInit) * (1.0 - fpFade);
                }
                if (!ocean) zFineInit = Math.max(SEA + 0.8, zFineInit);
                z[idx] = isSink[idx] ? sinkZ[idx] : Math.min(442.0, zFineInit);
                zInitial[idx] = z[idx];

                double runoffFac = bilerp(runoffNodeF[c00], runoffNodeF[c10], runoffNodeF[c01], runoffNodeF[c11], ctx, ctz);
                double hortonRunoff = hortonW * (0.95 + 0.45 * softR) + wTable * (0.35 + 0.35 * arid) + ew * 0.28;
                double effRunoff = runoffFac + hortonRunoff;
                double bIceLocal = bilerp(bIceNodeF[c00], bIceNodeF[c10], bIceNodeF[c01], bIceNodeF[c11], ctx, ctz);
                double fxIceC = (wx - originXC) / STEP_C;
                double fzIceC = (wz - originZC) / STEP_C;
                int iIce0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fxIceC)));
                int jIce0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fzIceC)));
                double txIce = Math.max(0.0, Math.min(1.0, fxIceC - iIce0));
                double tzIce = Math.max(0.0, Math.min(1.0, fzIceC - jIce0));
                int iceIdx00 = jIce0 * NC + iIce0;
                double qIceMacroBilerp = bilerpFloat(qIceMacroC, iceIdx00, iceIdx00 + 1, iceIdx00 + NC, iceIdx00 + NC + 1, txIce, tzIce);
                extIce[idx] = 0.12 * qIceMacroBilerp * (1.0 - 0.85 * volcProt[idx]);
                precipW[idx] = effRunoff * (1.0 - 0.95 * karstW);
                gNode[idx] = G_HYBRID * Math.min(1.0, runoffFac + 0.30 * hortonRunoff);
                bIce[idx] = bIceLocal * (1.0 - 0.85 * volcProt[idx]);

                double beltN = (wy + wfo + wbl + woh + wpl > 1e-4)
                    ? bilerp(beltNodeF[c00], beltNodeF[c10], beltNodeF[c01], beltNodeF[c11], ctx, ctz)
                    : 0.5;
                double beltK = 1.28 - 0.56 * beltN;
                double kRockEff = kRock + Math.max(
                    wStratReg * Math.max(0.0, (0.35 + 0.65 * softR) - kRock),
                    ew * Math.max(0.0, 0.88 - kRock));
                double lithK = (0.65 + 0.70 * kRockEff) * (1.0 - 0.24 * baseR * (1.0 - 0.85 * ew));
                double kFoldBand = wfo > 0.05 ? (1.85 - 1.30 * Math.pow(foldCrestFrac, 1.2) + 0.55 * flatGully) : 1.0;
                double kRegime = wy * 1.05
                               + wfo * (1.28 * kFoldBand)
                               + wbl * 0.88
                               + woh * 0.30
                               + wpl * 0.65
                               + Math.max(hortonW * 2.15, wTable * 1.75)
                               + ew * 1.60;
                double kFloor = 0.04 * activeReliefMask;
                double kBase = 0.140 * Math.max(kFloor, kRegime);
                kEff[idx] = (kBase * lithK * beltK) * (1.0 - 0.78 * volcProt[idx]) * (1.0 - karstW);
                kIce[idx] = 0.18 * kEff[idx];

                double ceilYoung = Math.min(444.0, Math.min(zMacroUp + 18.0 + 0.06 * mtn, hm + 32.0 + 0.08 * mtn));
                double ceilFold = Math.min(360.0, zMacroUp + 48.0 * foldCrestFrac + 18.0);
                double ceilOther = Math.min(438.0, zMacroUp + 18.0);
                double wYF = Math.min(1.0, wy + wfo);
                zCeil[idx] = Math.min(444.0, (wy * ceilYoung + wfo * ceilFold + (1.0 - wYF) * ceilOther)
                                              / Math.max(1.0, wy + wfo + (1.0 - wYF)));

                double uYoung = wy * (0.095 + 0.050 * sstep(50.0, 275.0, mtn));
                double uFold = wfo * fpFade * (0.012 + 0.095 * Math.pow(foldCrestFrac, 1.35));
                double uBlock = wbl * fpFade * 0.075;
                uActive[idx] = isSink[idx] ? 0.0 : (uYoung + uFold + uBlock) * (1.0 - karstW);

                double highElev = sstep(160.0, 300.0, zMacroUp);
                double dBase = wy * (0.140 - 0.048 * highElev)
                             + wfo * (0.11 - 0.05 * foldCrestFrac) + wbl * 0.10 + woh * 0.50 + wpl * 0.03
                             + wStratReg * 0.012 + ew * 0.08;
                dDiff[idx] = dBase * (1.0 - 0.70 * volcProt[idx]) * (1.0 - 0.80 * karstW);

                double sYoung = 0.56 + 0.20 * highElev + 0.16 * (1.0 - softR) + 0.06 * baseR;
                double sFold = 0.42 + 0.44 * foldCrestFrac;
                double sStrat = 1.02 + 0.43 * ci;
                double sEtch = 0.45 + 0.90 * iCore;
                double wSum = wy + wfo + wbl + woh + wpl + wStratReg + ew;
                double sMaxBase = (wSum > 1e-4)
                    ? (wy * sYoung + wfo * sFold + wbl * 1.10 + woh * 0.36 + wpl * 1.08 + wStratReg * sStrat + ew * sEtch) / wSum
                    : 0.70;
                sMaxArr[idx] = Math.max(sMaxBase, 0.95 * karstW);
            }
        }

        solveFastScapeGrid(sc, N, NB_IDX_49, N_STEPS_F, DT_F, EXP_M, 1.0, gNode, 12.0,
            DT_F * 0.018, 0.030, 0.090,
            vx, vz, z, zInitial, zCeil, sinkZ, precipW, bIce, extIce, uActive, kEff, kIce, dDiff, sMaxArr,
            volcProt, platW, strataW, capInt, etchW, inselCore, qIce, isSink, isOcean, valleyFloor, valleyFloorW);

        // Compute true ±64m (±4 nodes) Stage-2 local summit zTop and active topographic relief (zTop - zLo) for strata/etch tiles
        double[] localCutBuf = sc.localCutBuf;
        double[] localZTopBuf = sc.localZTopBuf;
        for (int j = 0; j < N; j++) {
            int jLo = Math.max(0, j - 4), jHi = Math.min(N - 1, j + 4);
            int dstRow = j * N;
            for (int i = 0; i < N; i++) {
                int u = dstRow + i;
                if (strataW[u] <= 0.02 && etchW[u] <= 0.02) {
                    localZTopBuf[u] = z[u];
                    localCutBuf[u] = 0.0;
                    continue;
                }
                double zLo = z[u], zHi = zLo;
                int iLo = Math.max(0, i - 4), iHi = Math.min(N - 1, i + 4);
                for (int jj = jLo; jj <= jHi; jj += 2) {
                    int rj = jj * N;
                    for (int ii = iLo; ii <= iHi; ii += 2) {
                        int v = rj + ii;
                        if (isOcean[v]) continue;
                        double zv = z[v];
                        if (zv < zLo) zLo = zv;
                        if (zv > zHi) zHi = zv;
                    }
                }
                localZTopBuf[u] = zHi;
                localCutBuf[u] = zHi - zLo;
            }
        }

        // Crop cached TileData to 43x43 covering [tile-80 .. tile+592]
        double[] zCrop = new double[NNCROP];
        double[] zDeltaCrop = new double[NNCROP];
        float[] youngCrop = new float[NNCROP];
        float[] foldCrop = new float[NNCROP];
        float[] blockCrop = new float[NNCROP];
        float[] oldHillCrop = new float[NNCROP];
        float[] platCrop = new float[NNCROP];
        float[] fpFadeCrop = new float[NNCROP];
        float[] ridgeCurvCrop = new float[NNCROP];
        float[] slope16Crop = new float[NNCROP];
        float[] foldStrataCrop = new float[NNCROP];
        float[] softRockCrop = new float[NNCROP];
        float[] basementCrop = new float[NNCROP];
        float[] sedCoverCrop = new float[NNCROP];
        float[] strataCrop = new float[NNCROP];
        float[] etchCrop = new float[NNCROP];
        float[] inselCoreCrop = new float[NNCROP];
        float[] localCutCrop = new float[NNCROP];
        float[] localZTopCrop = new float[NNCROP];
        float[] hortonCrop = new float[NNCROP];
        float[] volcCrop = new float[NNCROP];
        float[] qWaterCrop = new float[NNCROP];
        float[] qIceCrop = new float[NNCROP];
        short[] recCrop = new short[NNCROP];
        double[] area = sc.area;
        int[] recArr = sc.rec;

        for (int cj = 0; cj < NCROP; cj++) {
            int j = CROP_OFF + cj;
            int srcRow = j * N;
            int dstRow = cj * NCROP;
            for (int ci = 0; ci < NCROP; ci++) {
                int i = CROP_OFF + ci;
                int u = srcRow + i;
                int d = dstRow + ci;
                double zu = z[u];
                zCrop[d] = zu;
                zDeltaCrop[d] = isOcean[u] ? 0.0 : (zu - hm16[u]);
                youngCrop[d] = youngW[u];
                foldCrop[d] = foldW[u];
                blockCrop[d] = blockW[u];
                oldHillCrop[d] = oldHillW[u];
                platCrop[d] = platWOut[u];
                fpFadeCrop[d] = fpFadeArr[u];
                foldStrataCrop[d] = foldStrata[u];
                softRockCrop[d] = softRock[u];
                basementCrop[d] = basement[u];
                sedCoverCrop[d] = sedCover[u];
                strataCrop[d] = strataWOut[u];
                etchCrop[d] = etchWOut[u];
                inselCoreCrop[d] = inselCoreOut[u];
                localCutCrop[d] = (float) localCutBuf[u];
                localZTopCrop[d] = (float) localZTopBuf[u];
                hortonCrop[d] = hortonWOut[u];
                volcCrop[d] = volcWOut[u];
                qWaterCrop[d] = (float) area[u];
                qIceCrop[d] = (float) qIce[u];
                int r = recArr[u];
                if (r >= 0) {
                    int ri = r % N;
                    int rj = r / N;
                    if (ri >= CROP_OFF && ri < CROP_OFF + NCROP && rj >= CROP_OFF && rj < CROP_OFF + NCROP) {
                        recCrop[d] = (short) ((rj - CROP_OFF) * NCROP + (ri - CROP_OFF));
                    } else {
                        recCrop[d] = -1;
                    }
                } else {
                    recCrop[d] = -1;
                }
                double xm = z[srcRow + i - 1], xp = z[srcRow + i + 1];
                double zm = z[(j - 1) * N + i], zp = z[(j + 1) * N + i];
                double gx = (xp - xm) / (2.0 * STEP);
                double gz = (zp - zm) / (2.0 * STEP);
                slope16Crop[d] = (float) Math.sqrt(gx * gx + gz * gz);
                ridgeCurvCrop[d] = (float) ((4.0 * zu - xm - xp - zm - zp) / (4.0 * STEP));
            }
        }

        return new TileData(tileX0 - CROP_PAD * STEP, tileZ0 - CROP_PAD * STEP, zCrop, zDeltaCrop,
            youngCrop, foldCrop, blockCrop, oldHillCrop, platCrop, fpFadeCrop,
            ridgeCurvCrop, slope16Crop, foldStrataCrop, softRockCrop, basementCrop, sedCoverCrop,
            strataCrop, etchCrop, inselCoreCrop, localCutCrop, localZTopCrop, hortonCrop, volcCrop,
            qWaterCrop, qIceCrop, recCrop);
    }

    /** Parameterized 29x29 / 49x49 Hybrid FastScape (Yuan-Braun $G$) + 3D Stratigraphic $K(x,z,y)$ + Craton Etchplain + Glacial $Q_{\text{ice}}$ + Priority-Flood + Holmgren MFD + Diffusion solver. */
    private static void solveFastScapeGrid(
            SolverScratch sc, int n, int[] nbIdx, int nSteps, double dt, double expM,
            double cellArea, double[] gNode, double iceUThresh,
            double cDiffScale, double platSlopeLo, double platSlopeHi,
            double[] vx, double[] vz, double[] z, double[] zInitial, double[] zCeil, double[] sinkZ,
            double[] precipW, double[] bIce, double[] extIce, double[] uActive, double[] kEff, double[] kIce,
            double[] dDiff, double[] sMaxArr, double[] volcProt, double[] platW,
            double[] strataW, double[] capInt, double[] etchW, double[] inselCore, double[] qIce,
            boolean[] isSink, boolean[] isOcean, double[] valleyFloor, double[] valleyFloorW) {
        int nn = n * n;
        double[] nbDist = sc.nbDist;
        double[] invNbDist = sc.invNbDist;
        double[] invNbDist4 = sc.invNbDist4;
        for (int u = 0; u < nn; u++) {
            int base = u * 8;
            double ux = vx[u], uz = vz[u];
            for (int k = 0; k < 4; k++) {
                int v = nbIdx[base + k];
                if (v < 0) {
                    nbDist[base + k] = 0.0;
                    invNbDist[base + k] = 0.0;
                    invNbDist4[base + k] = 0.0;
                } else {
                    double dx = vx[v] - ux, dz = vz[v] - uz;
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    double invD = 1.0 / dist;
                    double invD4 = dist >= 4.0 ? invD : 0.25;
                    int rev = v * 8 + k + 4;
                    nbDist[base + k] = dist;
                    nbDist[rev] = dist;
                    invNbDist[base + k] = invD;
                    invNbDist[rev] = invD;
                    invNbDist4[base + k] = invD4;
                    invNbDist4[rev] = invD4;
                }
            }
            for (int k = 4; k < 8; k++) {
                if (nbIdx[base + k] < 0) {
                    nbDist[base + k] = 0.0;
                    invNbDist[base + k] = 0.0;
                    invNbDist4[base + k] = 0.0;
                }
            }
        }

        boolean anyStrat = false;
        boolean anyEtch = false;
        for (int u = 0; u < nn; u++) {
            if (isSink[u]) continue;
            if (strataW[u] > 0.05) anyStrat = true;
            if (etchW[u] > 0.05) anyEtch = true;
        }
        boolean anyStratOrEtch = anyStrat || anyEtch;
        double[] stepKMult = sc.stepKMult;
        double[] stepDMult = sc.stepDMult;
        double[] stepSMax = sc.stepSMax;
        double[] stepPlatScale = sc.stepPlatScale;
        double[] stepHard = sc.stepHard;
        double[] stepHardY = sc.stepHardY;
        int[] strataP = sc.strataP;
        double[] strataUV = sc.strataUV;
        double[] strataWarpOff = sc.strataWarpOff;
        if (anyStratOrEtch) {
            for (int u = 0; u < nn; u++) {
                stepHard[u] = 0.5;
                stepHardY[u] = Double.NaN;
                double km = 1.0, dm = 1.0, sm = sMaxArr[u], ps = 1.0;
                double ew = etchW[u];
                if (!isSink[u] && strataW[u] > 0.05) {
                    strataWarpOff[u] = Geology.fillStrataNodeInto(vx[u], vz[u], strataP, u << 2, strataUV, u << 1);
                }
                if (!isSink[u] && ew > 0.05 && strataW[u] <= 0.05) {
                    double coreHard = sstep(0.10, 0.56, inselCore[u]);
                    double invCore = 1.0 - coreHard;
                    double kEtch = 0.008 + 2.85 * invCore * invCore * invCore;
                    double dEtch = 0.05 + 1.60 * invCore * invCore;
                    double sMaxEtch = 0.34 + 1.06 * coreHard;
                    km = (1.0 - ew) + ew * kEtch;
                    dm = (1.0 - ew) + ew * dEtch;
                    sm = sm * (1.0 - ew) + ew * sMaxEtch;
                    ps = 1.0 - 0.92 * ew * invCore;
                }
                stepKMult[u] = km;
                stepDMult[u] = dm;
                stepSMax[u] = sm;
                stepPlatScale[u] = ps;
            }
        }

        boolean halfExp = (expM == 0.5);
        for (int step = 0; step < nSteps; step++) {
            if (anyStrat) {
                updateStrataStep(nn, isSink, strataW, z, stepHardY, stepHard, strataP, strataUV, strataWarpOff,
                    capInt, sMaxArr, etchW, inselCore, stepKMult, stepDMult, stepSMax, stepPlatScale);
            }
            int stackCnt = priorityFloodStep(sc, nn, nbIdx, isSink, sinkZ, z);
            mfdAccumulateStep(sc, stackCnt, nn, nbIdx, isSink, z, precipW, bIce, extIce, gNode, kEff, platW, qIce,
                anyStratOrEtch, halfExp, expM, dt, cellArea, iceUThresh, platSlopeLo, platSlopeHi);
            mfdImplicitStep(sc, stackCnt, nn, nbIdx, isSink, z, zCeil, sinkZ, gNode, kEff, kIce, uActive, platW,
                strataW, capInt, sMaxArr, qIce, valleyFloor, valleyFloorW,
                anyStratOrEtch, dt, platSlopeLo, platSlopeHi);
            hillslopeDiffusionStep(sc, n, isSink, isOcean, sinkZ, z, zInitial, dDiff, volcProt,
                anyStratOrEtch, cDiffScale);
        }
    }

    private static void updateStrataStep(
            int nn, boolean[] isSink, double[] strataW, double[] z, double[] stepHardY, double[] stepHard,
            int[] strataP, double[] strataUV, double[] strataWarpOff, double[] capInt, double[] sMaxArr,
            double[] etchW, double[] inselCore, double[] stepKMult, double[] stepDMult,
            double[] stepSMax, double[] stepPlatScale) {
        for (int u = 0; u < nn; u++) {
            double sw = strataW[u];
            if (isSink[u] || sw <= 0.05) continue;
            double zu = z[u];
            if (Math.abs(zu - stepHardY[u]) < 0.50) continue;
            stepHardY[u] = zu;
            int uvBase = u << 1;
            double hy = Geology.strataHardnessPrecomputed(strataP, u << 2, strataUV[uvBase], strataUV[uvBase + 1], strataWarpOff[u], zu);
            stepHard[u] = hy;
            double ci = capInt[u];
            double bedHardW = sstep(0.48, 0.74, hy);
            double capProtect = bedHardW * (0.20 + 0.80 * sstep(0.24, 0.68, ci));
            double jointWeak = 1.0 - sstep(0.14, 0.50, ci);
            double softW = Math.max(sstep(0.46, 0.20, hy), 0.72 * jointWeak * (1.0 - 0.65 * bedHardW));
            double kStrat = (1.0 - 0.97 * capProtect) + 1.55 * softW + 0.85 * jointWeak * bedHardW;
            double dStrat = 0.06 * capProtect + 0.22 * softW + 0.32 * Math.max(0.0, 1.0 - capProtect - softW);
            double sMaxStrat = 0.94 + 0.52 * capProtect - 0.14 * softW * (1.0 - capProtect);
            double km = (1.0 - sw) + sw * kStrat;
            double dm = (1.0 - sw) + sw * dStrat;
            double sm = sMaxArr[u] * (1.0 - sw) + sw * sMaxStrat;
            double ps = 1.0 - 0.92 * sw * (1.0 - capProtect);
            double ew = etchW[u];
            if (ew > 0.05) {
                double coreHard = sstep(0.10, 0.56, inselCore[u]);
                double invCore = 1.0 - coreHard;
                double kEtch = 0.008 + 2.85 * invCore * invCore * invCore;
                double dEtch = 0.05 + 1.60 * invCore * invCore;
                double sMaxEtch = 0.34 + 1.06 * coreHard;
                km *= (1.0 - ew) + ew * kEtch;
                dm *= (1.0 - ew) + ew * dEtch;
                sm = sm * (1.0 - ew) + ew * sMaxEtch;
                ps *= 1.0 - 0.92 * ew * invCore;
            }
            stepKMult[u] = km;
            stepDMult[u] = dm;
            stepSMax[u] = sm;
            stepPlatScale[u] = ps;
        }
    }

    private static int priorityFloodStep(SolverScratch sc, int nn, int[] nbIdx, boolean[] isSink, double[] sinkZ, double[] z) {
        boolean[] closed = sc.closed;
        int[] rec = sc.rec;
        double[] recDist = sc.recDist;
        double[] nbDist = sc.nbDist;
        int[] stack = sc.stack;
        int[] stackPos = sc.stackPos;
        IntMinHeap heap = sc.heap;
        Arrays.fill(closed, 0, nn, false);
        Arrays.fill(rec, 0, nn, -1);
        heap.clear();
        int stackCnt = 0;
        for (int u = 0; u < nn; u++) {
            if (isSink[u]) {
                z[u] = sinkZ[u];
                closed[u] = true;
                heap.push(u, z[u]);
            }
        }
        while (!heap.isEmpty()) {
            int u = heap.popIndex();
            double zu = heap.lastPoppedKey();
            int pos = stackCnt++;
            stack[pos] = u;
            stackPos[u] = pos;
            int base = u * 8;
            for (int k = 0; k < 8; k++) {
                int v = nbIdx[base + k];
                if (v < 0 || closed[v]) continue;
                closed[v] = true;
                double distUV = nbDist[base + k];
                double minAllow = zu + 1e-4 * distUV;
                if (z[v] < minAllow) z[v] = minAllow;
                rec[v] = u;
                recDist[v] = distUV;
                heap.push(v, z[v]);
            }
        }
        return stackCnt;
    }

    private static void mfdAccumulateStep(
            SolverScratch sc, int stackCnt, int nn, int[] nbIdx, boolean[] isSink, double[] z,
            double[] precipW, double[] bIce, double[] extIce, double[] gNode, double[] kEff, double[] platW, double[] qIce,
            boolean anyStratOrEtch, boolean halfExp, double expM, double dt, double cellArea,
            double iceUThresh, double platSlopeLo, double platSlopeHi) {
        int[] stack = sc.stack;
        int[] rec = sc.rec;
        double[] recDist = sc.recDist;
        double[] nbDist = sc.nbDist;
        double[] invNbDist = sc.invNbDist;
        double[] area = sc.area;
        double[] qsIn = sc.qsIn;
        double[] mfdSlopes = sc.mfdSlopes;
        int[] mfdNb = sc.mfdNb;
        double[] stepBeta = sc.stepBeta;
        double[] stepQPow = sc.stepQPow;
        double[] stepIceFrac = sc.stepIceFrac;
        double[] stepKMult = sc.stepKMult;
        double[] stepPlatScale = sc.stepPlatScale;

        System.arraycopy(precipW, 0, area, 0, nn);
        Arrays.fill(qsIn, 0, nn, 0.0);
        Arrays.fill(qIce, 0, nn, 0.0);
        for (int sIdx = stackCnt - 1; sIdx >= 0; sIdx--) {
            int u = stack[sIdx];
            if (isSink[u]) continue;
            double zu = z[u];
            double sPowSum = 0.0;
            int nDown = 0;
            double bestS = -1.0;
            int bestV = rec[u];
            double bestD = recDist[u];
            int base = u * 8;
            for (int k = 0; k < 8; k++) {
                int v = nbIdx[base + k];
                if (v < 0) continue;
                double drop = zu - z[v];
                if (drop <= 0.0) continue;
                double sl = drop * invNbDist[base + k];
                if (sl > bestS) { bestS = sl; bestV = v; bestD = nbDist[base + k]; }
                double sp = sl * sl * sl;
                mfdSlopes[nDown] = sp;
                mfdNb[nDown] = v;
                nDown++;
                sPowSum += sp;
            }
            if (bestV >= 0 && bestS > 0.0) {
                rec[u] = bestV;
                recDist[u] = bestD;
            }
            double qIceHere = Math.max(0.0, qIce[u] + bIce[u]);
            if (extIce[u] > 0.0) {
                double localUnit = Math.max(0.15 * cellArea, precipW[u]);
                double valW = sstep(2.5, 8.0, area[u] / localUnit);
                double extTerm = extIce[u] * valW;
                if (extTerm > qIceHere) qIceHere = extTerm;
            }
            qIce[u] = qIceHere;

            double qW = Math.max(1e-4, area[u]);
            double gEff = gNode[u];
            double beta = qW / (qW + gEff * cellArea);
            stepBeta[u] = beta;
            double kNodeTop = anyStratOrEtch ? (kEff[u] * stepKMult[u]) : kEff[u];
            double pwuTop = anyStratOrEtch ? (platW[u] * stepPlatScale[u]) : platW[u];
            if (pwuTop > 0.1) {
                double marginIncise = sstep(platSlopeLo, platSlopeHi, Math.max(0.0, bestS));
                kNodeTop *= (1.0 - 0.92 * pwuTop) + 0.92 * pwuTop * marginIncise;
            }
            double iceFracTop = qIceHere > 1e-6 ? sstep(0.0, iceUThresh, qIceHere) : 0.0;
            stepIceFrac[u] = iceFracTop;
            double qPow = halfExp ? Math.sqrt(qW) : Math.pow(qW, expM);
            stepQPow[u] = qPow;
            double kFluTop = (1.0 - 0.45 * iceFracTop) * kNodeTop;
            double kQ = kFluTop * qPow;
            double dTop = Math.max(4.0, bestD);
            double ePotStep = (bestS > 0.0) ? (kQ * bestS) / (1.0 + beta * kQ * dt / dTop) : 0.0;
            double qsOut = beta * (qsIn[u] + cellArea * ePotStep);

            if (nDown > 0 && sPowSum > 1e-18) {
                double au = area[u];
                double invPow = 1.0 / sPowSum;
                for (int m = 0; m < nDown; m++) {
                    int nb = mfdNb[m];
                    double w = mfdSlopes[m] * invPow;
                    area[nb] += au * w;
                    qsIn[nb] += qsOut * w;
                    qIce[nb] += qIceHere * w;
                }
            } else if (rec[u] >= 0) {
                int nb = rec[u];
                area[nb] += area[u];
                qsIn[nb] += qsOut;
                qIce[nb] += qIceHere;
            }
        }
    }

    private static void mfdImplicitStep(
            SolverScratch sc, int stackCnt, int nn, int[] nbIdx, boolean[] isSink, double[] z, double[] zCeil,
            double[] sinkZ, double[] gNode, double[] kEff, double[] kIce, double[] uActive, double[] platW,
            double[] strataW, double[] capInt, double[] sMaxArr, double[] qIce,
            double[] valleyFloor, double[] valleyFloorW,
            boolean anyStratOrEtch, double dt, double platSlopeLo, double platSlopeHi) {
        int[] stack = sc.stack;
        int[] stackPos = sc.stackPos;
        int[] rec = sc.rec;
        double[] recDist = sc.recDist;
        double[] nbDist = sc.nbDist;
        double[] invNbDist4 = sc.invNbDist4;
        double[] area = sc.area;
        double[] qsIn = sc.qsIn;
        double[] zNext = sc.zNext;
        double[] mfdSlopes = sc.mfdSlopes;
        double[] mfdDist = sc.mfdDist;
        int[] mfdNb = sc.mfdNb;
        double[] stepBeta = sc.stepBeta;
        double[] stepQPow = sc.stepQPow;
        double[] stepIceFrac = sc.stepIceFrac;
        double[] stepKMult = sc.stepKMult;
        double[] stepSMax = sc.stepSMax;
        double[] stepPlatScale = sc.stepPlatScale;
        int[] strataP = sc.strataP;
        double[] strataUV = sc.strataUV;
        double[] strataWarpOff = sc.strataWarpOff;

        System.arraycopy(z, 0, zNext, 0, nn);
        for (int sIdx = 0; sIdx < stackCnt; sIdx++) {
            int u = stack[sIdx];
            if (isSink[u]) { zNext[u] = sinkZ[u]; continue; }
            double zu = z[u];

            double sPowSum = 0.0;
            double bestS = -1.0;
            int bestV = rec[u];
            double bestD = recDist[u];
            int nDown = 0;
            int base = u * 8;

            for (int k = 0; k < 8; k++) {
                int v = nbIdx[base + k];
                if (v < 0 || stackPos[v] >= sIdx) continue;
                double drop = zu - z[v];
                if (drop <= 1e-9) continue;
                double invD = invNbDist4[base + k];
                double sl = drop * invD;
                if (sl > bestS) {
                    bestS = sl;
                    bestV = v;
                    bestD = nbDist[base + k];
                }
                double s2 = sl * sl;
                double sp = s2 * s2;
                mfdSlopes[nDown] = sp;
                mfdDist[nDown] = invD;
                mfdNb[nDown] = v;
                nDown++;
                sPowSum += sp;
            }

            if (bestV < 0) continue;
            bestD = Math.max(4.0, bestD);
            double slopeCur = Math.max(0.0, (zu - z[bestV]) / bestD);

            double kNode = anyStratOrEtch ? (kEff[u] * stepKMult[u]) : kEff[u];
            double pwu = anyStratOrEtch ? (platW[u] * stepPlatScale[u]) : platW[u];
            if (pwu > 0.1) {
                double marginIncise = sstep(platSlopeLo, platSlopeHi, slopeCur);
                kNode *= (1.0 - 0.92 * pwu) + 0.92 * pwu * marginIncise;
            }
            double qW = Math.max(1e-4, area[u]);
            double gEff = gNode[u];
            double beta = stepBeta[u];
            double iceFrac = stepIceFrac[u];
            double kFluAdt = ((1.0 - 0.45 * iceFrac) * beta * kNode) * stepQPow[u] * dt;
            double kIceAdt = (qIce[u] > 1e-6) ? (kIce[u] * Math.sqrt(qIce[u]) * dt) : 0.0;
            double kAdt = kFluAdt + kIceAdt;
            double depRate = (qsIn[u] > 0.0) ? (beta * gEff * qsIn[u] / qW) : 0.0;
            double isoTap = sstep(zCeil[u], zCeil[u] - 22.0, zu);
            double rhsForce = (uActive[u] * isoTap + depRate) * dt;

            double zSol;
            if (nDown > 0 && sPowSum > 1e-24) {
                double sumAlpha = 0.0, sumAlphaZ = 0.0;
                double kAdtNorm = kAdt / sPowSum;
                for (int m = 0; m < nDown; m++) {
                    double am = mfdSlopes[m] * kAdtNorm * mfdDist[m];
                    sumAlpha += am;
                    sumAlphaZ += am * zNext[mfdNb[m]];
                }
                zSol = (zu + rhsForce + sumAlphaZ) / (1.0 + sumAlpha);
            } else {
                double alpha = kAdt / bestD;
                zSol = (zu + rhsForce + alpha * zNext[bestV]) / (1.0 + alpha);
            }

            double maxCeilZ = Math.max(zu, zCeil[u]);
            if (zSol > maxCeilZ) zSol = maxCeilZ;
            if (anyStratOrEtch && strataW[u] > 0.05 && zSol < zu - 2.5) {
                double dzStep = zu - zSol;
                int pBase = u << 2, uvBase = u << 1;
                double uxS = strataUV[uvBase], uzS = strataUV[uvBase + 1], wOff = strataWarpOff[u];
                double hMax = Geology.strataHardnessPrecomputed(strataP, pBase, uxS, uzS, wOff, zu - 0.50 * dzStep);
                if (dzStep > 6.0) {
                    hMax = Math.max(hMax, Geology.strataHardnessPrecomputed(strataP, pBase, uxS, uzS, wOff, zu - 0.25 * dzStep));
                    hMax = Math.max(hMax, Geology.strataHardnessPrecomputed(strataP, pBase, uxS, uzS, wOff, zu - 0.75 * dzStep));
                }
                double capHit = sstep(0.52, 0.74, hMax) * (0.25 + 0.75 * sstep(0.24, 0.68, capInt[u]));
                if (capHit > 1e-4) {
                    zSol = zu - dzStep * (1.0 - 0.86 * strataW[u] * capHit);
                }
            }
            if (valleyFloor != null && valleyFloorW[u] > 1e-4 && zSol < valleyFloor[u]) {
                zSol += (valleyFloor[u] - zSol) * valleyFloorW[u];
            }
            double sMaxU = anyStratOrEtch ? stepSMax[u] : sMaxArr[u];
            double maxAllowedZ = zNext[bestV] + sMaxU * bestD;
            if (zSol > maxAllowedZ) {
                zSol = maxAllowedZ + 0.10 * (zSol - maxAllowedZ);
            }
            zNext[u] = Math.max(zNext[bestV] + 1e-4 * bestD, zSol);
        }
    }

    private static void hillslopeDiffusionStep(
            SolverScratch sc, int n, boolean[] isSink, boolean[] isOcean, double[] sinkZ, double[] z,
            double[] zInitial, double[] dDiff, double[] volcProt, boolean anyStratOrEtch, double cDiffScale) {
        double[] zNext = sc.zNext;
        double[] zLap = sc.zLap;
        double[] stepIceFrac = sc.stepIceFrac;
        double[] stepDMult = sc.stepDMult;
        int nn = n * n;
        for (int j = 0; j < n; j++) {
            int jRow = j * n;
            int jm = Math.max(0, j - 1) * n;
            int jp = Math.min(n - 1, j + 1) * n;
            for (int i = 0; i < n; i++) {
                int u = jRow + i;
                if (isSink[u]) { zLap[u] = sinkZ[u]; continue; }
                double xm = zNext[jRow + Math.max(0, i - 1)];
                double xp = zNext[jRow + Math.min(n - 1, i + 1)];
                double zm = zNext[jm + i];
                double zp = zNext[jp + i];
                double lap = xm + xp + zm + zp - 4.0 * zNext[u];
                double iceU = stepIceFrac[u];
                double dBaseU = anyStratOrEtch ? (dDiff[u] * stepDMult[u]) : dDiff[u];
                double dTot = dBaseU + 0.14 * iceU * (1.0 - 0.70 * volcProt[u]);
                double cDiff = Math.min(0.175, dTot * cDiffScale);
                double zDiff = zNext[u] + cDiff * lap;

                if (volcProt[u] > 0.05) {
                    zDiff = zDiff + (zInitial[u] - zDiff) * (0.45 * volcProt[u]);
                }
                double floorZ = !isOcean[u] ? (SEA + 0.8) : (SEA - 36.0);
                zLap[u] = Math.max(floorZ, zDiff);
            }
        }
        System.arraycopy(zLap, 0, z, 0, nn);
    }

    private static void sampleTileDeltaAndFp(TileData td, double wx, double wz, double[] out2) {
        if (td == SKIP_TILE) {
            out2[0] = 0.0;
            out2[1] = 1.0;
            return;
        }
        double fx = (wx - td.originX) / STEP;
        double fz = (wz - td.originZ) / STEP;
        int i0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fx)));
        int j0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fz)));
        double u = Math.max(0.0, Math.min(1.0, fx - i0));
        double v = Math.max(0.0, Math.min(1.0, fz - j0));
        out2[0] = bicubicZ(td.zDelta, NCROP, i0, j0, u, v);
        int idx00 = j0 * NCROP + i0, idx10 = idx00 + 1;
        int idx01 = (j0 + 1) * NCROP + i0, idx11 = idx01 + 1;
        out2[1] = bilerpFloat(td.fpFade, idx00, idx10, idx01, idx11, u, v);
    }

    private static double sampleBlendedDelta(State st, double wx, double wz, SampleScratch sc, double[] outFp) {
        int tx = (int) Math.floor(wx / TILE);
        int tz = (int) Math.floor(wz / TILE);
        double lx = wx - tx * (double) TILE;
        double lz = wz - tz * (double) TILE;

        TileData tdC = getTile(st, tx, tz);
        boolean nearL = (lx < BLEND_MARGIN);
        boolean nearR = (lx > TILE - BLEND_MARGIN);
        boolean nearT = (lz < BLEND_MARGIN);
        boolean nearB = (lz > TILE - BLEND_MARGIN);

        double[] tmp = sc.deltaTmp;
        if (!nearL && !nearR && !nearT && !nearB) {
            sampleTileDeltaAndFp(tdC, wx, wz, tmp);
            outFp[0] = tmp[1];
            return tmp[0];
        }

        int txNb = nearL ? (tx - 1) : (nearR ? (tx + 1) : tx);
        int tzNb = nearT ? (tz - 1) : (nearB ? (tz + 1) : tz);
        double wxC = nearL ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lx)
                   : (nearR ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lz)
                   : (nearB ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lz) : 1.0);

        int ntx = (txNb != tx) ? 2 : 1;
        int ntz = (tzNb != tz) ? 2 : 1;
        double zDelta = 0.0;
        double fp = 0.0;
        for (int j = 0; j < ntz; j++) {
            int ctz = (j == 0) ? tz : tzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int ctx = (i == 0) ? tx : txNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                TileData td = (ctx == tx && ctz == tz) ? tdC : getTile(st, ctx, ctz);
                if (td == SKIP_TILE) {
                    fp += w;
                } else {
                    sampleTileDeltaAndFp(td, wx, wz, tmp);
                    zDelta += w * tmp[0];
                    fp += w * tmp[1];
                }
            }
        }
        outFp[0] = fp;
        return zDelta;
    }

    private static double sampleTileRegimeW(TileData td, double wx, double wz) {
        if (td == SKIP_TILE) return 0.0;
        double fx = (wx - td.originX) / STEP;
        double fz = (wz - td.originZ) / STEP;
        int i0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fx)));
        int j0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fz)));
        double u = Math.max(0.0, Math.min(1.0, fx - i0));
        double v = Math.max(0.0, Math.min(1.0, fz - j0));
        int idx00 = j0 * NCROP + i0, idx10 = idx00 + 1;
        int idx01 = (j0 + 1) * NCROP + i0, idx11 = idx01 + 1;
        return bilerpFloat(td.youngW, idx00, idx10, idx01, idx11, u, v)
             + bilerpFloat(td.foldW, idx00, idx10, idx01, idx11, u, v)
             + bilerpFloat(td.blockW, idx00, idx10, idx01, idx11, u, v)
             + bilerpFloat(td.oldHillW, idx00, idx10, idx01, idx11, u, v)
             + 0.65 * bilerpFloat(td.platW, idx00, idx10, idx01, idx11, u, v)
             + 0.85 * bilerpFloat(td.strataW, idx00, idx10, idx01, idx11, u, v)
             + 0.85 * bilerpFloat(td.etchW, idx00, idx10, idx01, idx11, u, v);
    }

    private static double sampleBlendedRegimeWeight(State st, double wx, double wz) {
        int tx = (int) Math.floor(wx / TILE);
        int tz = (int) Math.floor(wz / TILE);
        double lx = wx - tx * (double) TILE;
        double lz = wz - tz * (double) TILE;

        TileData tdC = getTile(st, tx, tz);
        boolean nearL = (lx < BLEND_MARGIN);
        boolean nearR = (lx > TILE - BLEND_MARGIN);
        boolean nearT = (lz < BLEND_MARGIN);
        boolean nearB = (lz > TILE - BLEND_MARGIN);

        if (!nearL && !nearR && !nearT && !nearB) {
            return sampleTileRegimeW(tdC, wx, wz);
        }

        int txNb = nearL ? (tx - 1) : (nearR ? (tx + 1) : tx);
        int tzNb = nearT ? (tz - 1) : (nearB ? (tz + 1) : tz);
        double wxC = nearL ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lx)
                   : (nearR ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lz)
                   : (nearB ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lz) : 1.0);

        int ntx = (txNb != tx) ? 2 : 1;
        int ntz = (tzNb != tz) ? 2 : 1;
        double regW = 0.0;
        for (int j = 0; j < ntz; j++) {
            int ctz = (j == 0) ? tz : tzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int ctx = (i == 0) ? tx : txNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                TileData td = (ctx == tx && ctz == tz) ? tdC : getTile(st, ctx, ctz);
                if (td != SKIP_TILE) {
                    regW += w * sampleTileRegimeW(td, wx, wz);
                }
            }
        }
        return regW;
    }

    private static void sampleTileDetailFields(TileData td, double wx, double wz, double fallbackH, double[] out22) {
        if (td == SKIP_TILE) {
            out22[0] = fallbackH;
            for (int k = 1; k < 22; k++) out22[k] = 0.0;
            out22[12] = 1.0;
            out22[21] = fallbackH;
            return;
        }
        double fx = (wx - td.originX) / STEP;
        double fz = (wz - td.originZ) / STEP;
        int i0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fx)));
        int j0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fz)));
        double u = Math.max(0.0, Math.min(1.0, fx - i0));
        double v = Math.max(0.0, Math.min(1.0, fz - j0));

        int idx00 = j0 * NCROP + i0, idx10 = idx00 + 1;
        int idx01 = (j0 + 1) * NCROP + i0, idx11 = idx01 + 1;

        out22[0] = bicubicZ(td.z, NCROP, i0, j0, u, v);
        out22[1] = bilerpFloat(td.blockW, idx00, idx10, idx01, idx11, u, v);
        out22[2] = bilerpFloat(td.youngW, idx00, idx10, idx01, idx11, u, v);
        out22[3] = bilerpFloat(td.foldW, idx00, idx10, idx01, idx11, u, v);
        out22[4] = bilerpFloat(td.oldHillW, idx00, idx10, idx01, idx11, u, v);
        out22[5] = bilerpFloat(td.platW, idx00, idx10, idx01, idx11, u, v);
        out22[6] = bilerpFloat(td.ridgeCurv, idx00, idx10, idx01, idx11, u, v);
        out22[7] = bilerpFloat(td.slope16, idx00, idx10, idx01, idx11, u, v);
        out22[8] = bilerpFloat(td.foldStrata, idx00, idx10, idx01, idx11, u, v);
        out22[9] = bilerpFloat(td.softRock, idx00, idx10, idx01, idx11, u, v);
        out22[10] = bilerpFloat(td.basement, idx00, idx10, idx01, idx11, u, v);
        out22[11] = bilerpFloat(td.sedCover, idx00, idx10, idx01, idx11, u, v);
        out22[12] = bilerpFloat(td.fpFade, idx00, idx10, idx01, idx11, u, v);
        out22[13] = bilerpFloat(td.strataW, idx00, idx10, idx01, idx11, u, v);
        out22[14] = bilerpFloat(td.etchW, idx00, idx10, idx01, idx11, u, v);
        if (out22[13] > 0.04 || out22[14] > 0.04) {
            out22[15] = bilerpFloat(td.inselCore, idx00, idx10, idx01, idx11, u, v);
            out22[16] = bilerpFloat(td.localCut, idx00, idx10, idx01, idx11, u, v);
            out22[17] = bilerp(td.zDelta[idx00], td.zDelta[idx10], td.zDelta[idx01], td.zDelta[idx11], u, v);
            out22[18] = bilerpFloat(td.qWater, idx00, idx10, idx01, idx11, u, v);
            out22[19] = bilerpFloat(td.hortonW, idx00, idx10, idx01, idx11, u, v);
            out22[20] = bilerpFloat(td.volcW, idx00, idx10, idx01, idx11, u, v);
            out22[21] = bilerpFloat(td.localZTop, idx00, idx10, idx01, idx11, u, v);
        } else {
            out22[15] = 0.0;
            out22[16] = 0.0;
            out22[17] = 0.0;
            out22[18] = 0.0;
            out22[19] = 0.0;
            out22[20] = 0.0;
            out22[21] = out22[0];
        }
    }

    /** C1-continuous tile blending across active and SKIP_TILE neighbors (weights strictly sum to 1.0). */
    private static void sampleBlendedDetail(State st, double wx, double wz, double fallbackH,
                                            SampleScratch sc, double[] out22) {
        int tx = (int) Math.floor(wx / TILE);
        int tz = (int) Math.floor(wz / TILE);
        double lx = wx - tx * (double) TILE;
        double lz = wz - tz * (double) TILE;

        TileData tdC = getTile(st, tx, tz);
        boolean nearL = (lx < BLEND_MARGIN);
        boolean nearR = (lx > TILE - BLEND_MARGIN);
        boolean nearT = (lz < BLEND_MARGIN);
        boolean nearB = (lz > TILE - BLEND_MARGIN);

        if (!nearL && !nearR && !nearT && !nearB) {
            sampleTileDetailFields(tdC, wx, wz, fallbackH, out22);
            return;
        }

        int txNb = nearL ? (tx - 1) : (nearR ? (tx + 1) : tx);
        int tzNb = nearT ? (tz - 1) : (nearB ? (tz + 1) : tz);
        double wxC = nearL ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lx)
                   : (nearR ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lz)
                   : (nearB ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lz) : 1.0);

        int ntx = (txNb != tx) ? 2 : 1;
        int ntz = (tzNb != tz) ? 2 : 1;
        Arrays.fill(out22, 0.0);
        double[] fTmp = sc.fTmp;
        for (int j = 0; j < ntz; j++) {
            int ctz = (j == 0) ? tz : tzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int ctx = (i == 0) ? tx : txNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                TileData td = (ctx == tx && ctz == tz) ? tdC : getTile(st, ctx, ctz);
                if (td == SKIP_TILE) {
                    out22[0] += w * fallbackH;
                    out22[12] += w;
                    out22[21] += w * fallbackH;
                } else {
                    sampleTileDetailFields(td, wx, wz, fallbackH, fTmp);
                    for (int k = 0; k < 22; k++) out22[k] += w * fTmp[k];
                }
            }
        }
    }

    private static void sampleTileDissection7(TileData td, double wx, double wz, double[] out7) {
        double fx = (wx - td.originX) / STEP;
        double fz = (wz - td.originZ) / STEP;
        int i0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fx)));
        int j0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fz)));
        double u = Math.max(0.0, Math.min(1.0, fx - i0));
        double v = Math.max(0.0, Math.min(1.0, fz - j0));
        int idx00 = j0 * NCROP + i0, idx10 = idx00 + 1;
        int idx01 = (j0 + 1) * NCROP + i0, idx11 = idx01 + 1;
        out7[0] = bilerp(td.zDelta[idx00], td.zDelta[idx10], td.zDelta[idx01], td.zDelta[idx11], u, v);
        out7[1] = bilerpFloat(td.slope16, idx00, idx10, idx01, idx11, u, v);
        out7[2] = bilerp(td.z[idx00], td.z[idx10], td.z[idx01], td.z[idx11], u, v);
        out7[3] = bilerpFloat(td.strataW, idx00, idx10, idx01, idx11, u, v);
        out7[4] = bilerpFloat(td.etchW, idx00, idx10, idx01, idx11, u, v);
        out7[5] = bilerpFloat(td.inselCore, idx00, idx10, idx01, idx11, u, v);
        out7[6] = bilerpFloat(td.localCut, idx00, idx10, idx01, idx11, u, v);
    }

    /**
     * O(1) 缓存查询 FastScape Stage-2 (16m) 真实剖析诊断量：
     * {@code out7 = {zDelta, slope16, zEvolved, strataW, etchW, inselCore, localCut}}。
     * 未绑定或非活性瓦片返回 {@code false} 并清零。
     */
    public static boolean sampleDissectionInto(double wx, double wz, double[] out7) {
        State st = STATE;
        if (st == null) {
            Arrays.fill(out7, 0.0);
            return false;
        }
        int tx = (int) Math.floor(wx / TILE);
        int tz = (int) Math.floor(wz / TILE);
        double lx = wx - tx * (double) TILE;
        double lz = wz - tz * (double) TILE;

        TileData tdC = getTile(st, tx, tz);
        boolean nearL = (lx < BLEND_MARGIN);
        boolean nearR = (lx > TILE - BLEND_MARGIN);
        boolean nearT = (lz < BLEND_MARGIN);
        boolean nearB = (lz > TILE - BLEND_MARGIN);

        if (!nearL && !nearR && !nearT && !nearB) {
            if (tdC == SKIP_TILE) {
                Arrays.fill(out7, 0.0);
                return false;
            }
            sampleTileDissection7(tdC, wx, wz, out7);
            return true;
        }

        int txNb = nearL ? (tx - 1) : (nearR ? (tx + 1) : tx);
        int tzNb = nearT ? (tz - 1) : (nearB ? (tz + 1) : tz);
        double wxC = nearL ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lx)
                   : (nearR ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lz)
                   : (nearB ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lz) : 1.0);

        int ntx = (txNb != tx) ? 2 : 1;
        int ntz = (tzNb != tz) ? 2 : 1;
        Arrays.fill(out7, 0.0);
        double[] tmp = SAMPLE_SCRATCH.get().dissTmp;
        double activeW = 0.0;
        for (int j = 0; j < ntz; j++) {
            int ctz = (j == 0) ? tz : tzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int ctx = (i == 0) ? tx : txNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                TileData td = (ctx == tx && ctz == tz) ? tdC : getTile(st, ctx, ctz);
                if (td == SKIP_TILE) continue;
                sampleTileDissection7(td, wx, wz, tmp);
                activeW += w;
                for (int k = 0; k < 7; k++) out7[k] += w * tmp[k];
            }
        }
        if (activeW <= 1e-6) return false;
        out7[2] /= activeW;
        return true;
    }

    private static double sampleMacroDelta(State st, double wx, double wz) {
        int mx = (int) Math.floor(wx / MACRO_TILE);
        int mz = (int) Math.floor(wz / MACRO_TILE);
        double lx = wx - mx * (double) MACRO_TILE;
        double lz = wz - mz * (double) MACRO_TILE;

        MacroTileData mtC = getMacroTile(st, mx, mz);
        boolean nearL = (lx < BLEND_MARGIN_C);
        boolean nearR = (lx > MACRO_TILE - BLEND_MARGIN_C);
        boolean nearT = (lz < BLEND_MARGIN_C);
        boolean nearB = (lz > MACRO_TILE - BLEND_MARGIN_C);

        if (!nearL && !nearR && !nearT && !nearB) {
            if (mtC == SKIP_MACRO) return 0.0;
            double fx = (wx - mtC.originXC) / STEP_C;
            double fz = (wz - mtC.originZC) / STEP_C;
            int i0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fx)));
            int j0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fz)));
            return bicubicZ(mtC.zDeltaC, NC, i0, j0,
                Math.max(0.0, Math.min(1.0, fx - i0)), Math.max(0.0, Math.min(1.0, fz - j0)));
        }

        int mxNb = nearL ? (mx - 1) : (nearR ? (mx + 1) : mx);
        int mzNb = nearT ? (mz - 1) : (nearB ? (mz + 1) : mz);
        double wxC = nearL ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, lx)
                   : (nearR ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, MACRO_TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, lz)
                   : (nearB ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, MACRO_TILE - lz) : 1.0);

        int ntx = (mxNb != mx) ? 2 : 1;
        int ntz = (mzNb != mz) ? 2 : 1;
        double zDelta = 0.0;
        for (int j = 0; j < ntz; j++) {
            int cmz = (j == 0) ? mz : mzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int cmx = (i == 0) ? mx : mxNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                MacroTileData mt = (cmx == mx && cmz == mz) ? mtC : getMacroTile(st, cmx, cmz);
                if (mt == SKIP_MACRO) continue;
                double fx = (wx - mt.originXC) / STEP_C;
                double fz = (wz - mt.originZC) / STEP_C;
                int i0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fx)));
                int j0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fz)));
                zDelta += w * bicubicZ(mt.zDeltaC, NC, i0, j0,
                    Math.max(0.0, Math.min(1.0, fx - i0)), Math.max(0.0, Math.min(1.0, fz - j0)));
            }
        }
        return zDelta;
    }

    /** 供 Creeks.dirSurf 使用的宏观流域引导面（与 applyBase 同口径执行 hydroCut 去重，只读 Stage-1 宏瓦片且零近河检索/冲积扇查询风暴）。 */
    static double applyMacroBase(double x, double z, double hydroH, double tec) {
        double preBaseH = hydroH + tec;
        if (preBaseH < SEA - 6.0 && hydroH < SEA - 6.0) return preBaseH;

        State st = requireState();
        double zDelta = sampleMacroDelta(st, x, z);
        if (Math.abs(zDelta) <= 1e-6) return preBaseH;
        return applyDissectionDelta(x, z, hydroH, hydroH, preBaseH, zDelta, 1.0);
    }

    /** 供 Creeks.dirSurf 使用的高山 Stage-2 耦合引导面：平原低丘（hMacro <= 160）纯 Stage-1 零 Stage-2 开销，
     *  高山（hMacro >= 190）完整采 Stage-2 16m 谷底，160–190 间 C1 平滑过渡，与 applyBase 同口径执行 hydroCut 去重。 */
    static double applyCreekGuideBase(double x, double z, double hydroH) {
        if (hydroH < SEA - 6.0) return hydroH;

        State st = requireState();
        // 16m 格网对齐读取平滑构造宏观高度，仅用于 160–190 过渡窗权重，复用 Grid4/MEMO 零瓦片分配
        double hMacro = MacroTerrain.heightMacro(Math.rint(x * 0.0625) * 16.0, Math.rint(z * 0.0625) * 16.0);
        double zDelta;
        double fp;
        if (hMacro <= 160.0) {
            zDelta = sampleMacroDelta(st, x, z);
            fp = 1.0;
        } else if (hMacro >= 190.0) {
            SampleScratch sc = SAMPLE_SCRATCH.get();
            zDelta = sampleBlendedDelta(st, x, z, sc, sc.deltaFp);
            fp = sc.deltaFp[0];
        } else {
            double w2 = sstep(160.0, 190.0, hMacro);
            double zDelta1 = sampleMacroDelta(st, x, z);
            SampleScratch sc = SAMPLE_SCRATCH.get();
            double zDelta2 = sampleBlendedDelta(st, x, z, sc, sc.deltaFp);
            zDelta = (1.0 - w2) * zDelta1 + w2 * zDelta2;
            fp = (1.0 - w2) + w2 * sc.deltaFp[0];
        }
        if (Math.abs(zDelta) <= 1e-6) return hydroH;
        return applyDissectionDelta(x, z, hydroH, hydroH, hydroH, zDelta, fp);
    }

    private static double sampleMacroFloatField(State st, double wx, double wz, boolean ice) {
        return sampleMacroFloatField(st, wx, wz, ice ? 1 : 0);
    }

    private static double sampleMacroFloatField(State st, double wx, double wz, int fieldKind) {
        int mx = (int) Math.floor(wx / MACRO_TILE);
        int mz = (int) Math.floor(wz / MACRO_TILE);
        double lx = wx - mx * (double) MACRO_TILE;
        double lz = wz - mz * (double) MACRO_TILE;

        MacroTileData mtC = getMacroTile(st, mx, mz);
        boolean nearL = (lx < BLEND_MARGIN_C);
        boolean nearR = (lx > MACRO_TILE - BLEND_MARGIN_C);
        boolean nearT = (lz < BLEND_MARGIN_C);
        boolean nearB = (lz > MACRO_TILE - BLEND_MARGIN_C);

        if (!nearL && !nearR && !nearT && !nearB) {
            if (mtC == SKIP_MACRO) return 0.0;
            float[] arr = fieldKind == 1 ? mtC.qIceC : (fieldKind == 2 ? mtC.badlandsRegimeC : mtC.qWaterC);
            double fx = (wx - mtC.originXC) / STEP_C;
            double fz = (wz - mtC.originZC) / STEP_C;
            int i0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fx)));
            int j0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fz)));
            int idx00 = j0 * NC + i0;
            return bilerpFloat(arr, idx00, idx00 + 1, idx00 + NC, idx00 + NC + 1,
                Math.max(0.0, Math.min(1.0, fx - i0)), Math.max(0.0, Math.min(1.0, fz - j0)));
        }

        int mxNb = nearL ? (mx - 1) : (nearR ? (mx + 1) : mx);
        int mzNb = nearT ? (mz - 1) : (nearB ? (mz + 1) : mz);
        double wxC = nearL ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, lx)
                   : (nearR ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, MACRO_TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, lz)
                   : (nearB ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, MACRO_TILE - lz) : 1.0);

        int ntx = (mxNb != mx) ? 2 : 1;
        int ntz = (mzNb != mz) ? 2 : 1;
        double sum = 0.0;
        for (int j = 0; j < ntz; j++) {
            int cmz = (j == 0) ? mz : mzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int cmx = (i == 0) ? mx : mxNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                MacroTileData mt = (cmx == mx && cmz == mz) ? mtC : getMacroTile(st, cmx, cmz);
                if (mt == SKIP_MACRO) continue;
                float[] arr = fieldKind == 1 ? mt.qIceC : (fieldKind == 2 ? mt.badlandsRegimeC : mt.qWaterC);
                double fx = (wx - mt.originXC) / STEP_C;
                double fz = (wz - mt.originZC) / STEP_C;
                int i0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fx)));
                int j0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fz)));
                int idx00 = j0 * NC + i0;
                sum += w * bilerpFloat(arr, idx00, idx00 + 1, idx00 + NC, idx00 + NC + 1,
                    Math.max(0.0, Math.min(1.0, fx - i0)), Math.max(0.0, Math.min(1.0, fz - j0)));
            }
        }
        return sum;
    }

    private static double sampleFineFloatField(State st, double wx, double wz, boolean ice) {
        int tx = (int) Math.floor(wx / TILE);
        int tz = (int) Math.floor(wz / TILE);
        double lx = wx - tx * (double) TILE;
        double lz = wz - tz * (double) TILE;

        TileData tdC = getTile(st, tx, tz);
        boolean nearL = (lx < BLEND_MARGIN);
        boolean nearR = (lx > TILE - BLEND_MARGIN);
        boolean nearT = (lz < BLEND_MARGIN);
        boolean nearB = (lz > TILE - BLEND_MARGIN);

        if (!nearL && !nearR && !nearT && !nearB) {
            if (tdC == SKIP_TILE) {
                return ice ? 0.12 * sampleMacroFloatField(st, wx, wz, true) : 0.0;
            }
            float[] arr = ice ? tdC.qIce : tdC.qWater;
            double fx = (wx - tdC.originX) / STEP;
            double fz = (wz - tdC.originZ) / STEP;
            int i0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fx)));
            int j0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fz)));
            int idx00 = j0 * NCROP + i0;
            return bilerpFloat(arr, idx00, idx00 + 1, idx00 + NCROP, idx00 + NCROP + 1,
                Math.max(0.0, Math.min(1.0, fx - i0)), Math.max(0.0, Math.min(1.0, fz - j0)));
        }

        int txNb = nearL ? (tx - 1) : (nearR ? (tx + 1) : tx);
        int tzNb = nearT ? (tz - 1) : (nearB ? (tz + 1) : tz);
        double wxC = nearL ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lx)
                   : (nearR ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN, BLEND_MARGIN, lz)
                   : (nearB ? sstep(-BLEND_MARGIN, BLEND_MARGIN, TILE - lz) : 1.0);

        int ntx = (txNb != tx) ? 2 : 1;
        int ntz = (tzNb != tz) ? 2 : 1;
        double sum = 0.0;
        double skipW = 0.0;
        for (int j = 0; j < ntz; j++) {
            int ctz = (j == 0) ? tz : tzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int ctx = (i == 0) ? tx : txNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                TileData td = (ctx == tx && ctz == tz) ? tdC : getTile(st, ctx, ctz);
                if (td == SKIP_TILE) {
                    skipW += w;
                    continue;
                }
                float[] arr = ice ? td.qIce : td.qWater;
                double fx = (wx - td.originX) / STEP;
                double fz = (wz - td.originZ) / STEP;
                int i0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fx)));
                int j0 = Math.max(0, Math.min(NCROP - 2, (int) Math.floor(fz)));
                int idx00 = j0 * NCROP + i0;
                sum += w * bilerpFloat(arr, idx00, idx00 + 1, idx00 + NCROP, idx00 + NCROP + 1,
                    Math.max(0.0, Math.min(1.0, fx - i0)), Math.max(0.0, Math.min(1.0, fz - j0)));
            }
        }
        if (ice && skipW > 1e-12) {
            sum += skipW * 0.12 * sampleMacroFloatField(st, wx, wz, true);
        }
        return sum;
    }

    private static void sampleMacroTileDissection4(MacroTileData mt, double wx, double wz, double[] out4) {
        double fx = (wx - mt.originXC) / STEP_C;
        double fz = (wz - mt.originZC) / STEP_C;
        int i0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fx)));
        int j0 = Math.max(0, Math.min(NC - 2, (int) Math.floor(fz)));
        double u = Math.max(0.0, Math.min(1.0, fx - i0));
        double v = Math.max(0.0, Math.min(1.0, fz - j0));
        int idx00 = j0 * NC + i0, idx10 = idx00 + 1;
        int idx01 = (j0 + 1) * NC + i0, idx11 = idx01 + 1;
        out4[0] = bilerp(mt.zDeltaC[idx00], mt.zDeltaC[idx10], mt.zDeltaC[idx01], mt.zDeltaC[idx11], u, v);
        out4[1] = bilerpFloat(mt.slope128C, idx00, idx10, idx01, idx11, u, v);
        out4[2] = bilerp(mt.zC[idx00], mt.zC[idx10], mt.zC[idx01], mt.zC[idx11], u, v);
        out4[3] = bilerpFloat(mt.localReliefC, idx00, idx10, idx01, idx11, u, v);
    }

    /**
     * 仅采样 Stage-1 (128m, 2048×2048 共享宏瓦片) 的真实流域剖析诊断量：
     * {@code out4 = {zDeltaC, slope128C, zC, localCutC}}，供群系分类、定位器与粗筛使用，严防触发 Stage-2 512m 瓦片风暴。
     */
    public static boolean sampleMacroDissectionInto(double wx, double wz, double[] out4) {
        State st = STATE;
        if (st == null) {
            Arrays.fill(out4, 0.0);
            return false;
        }
        int mx = (int) Math.floor(wx / MACRO_TILE);
        int mz = (int) Math.floor(wz / MACRO_TILE);
        double lx = wx - mx * (double) MACRO_TILE;
        double lz = wz - mz * (double) MACRO_TILE;

        MacroTileData mtC = getMacroTile(st, mx, mz);
        boolean nearL = (lx < BLEND_MARGIN_C);
        boolean nearR = (lx > MACRO_TILE - BLEND_MARGIN_C);
        boolean nearT = (lz < BLEND_MARGIN_C);
        boolean nearB = (lz > MACRO_TILE - BLEND_MARGIN_C);

        if (!nearL && !nearR && !nearT && !nearB) {
            if (mtC == SKIP_MACRO) {
                Arrays.fill(out4, 0.0);
                return false;
            }
            sampleMacroTileDissection4(mtC, wx, wz, out4);
            return true;
        }

        int mxNb = nearL ? (mx - 1) : (nearR ? (mx + 1) : mx);
        int mzNb = nearT ? (mz - 1) : (nearB ? (mz + 1) : mz);
        double wxC = nearL ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, lx)
                   : (nearR ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, MACRO_TILE - lx) : 1.0);
        double wzC = nearT ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, lz)
                   : (nearB ? sstep(-BLEND_MARGIN_C, BLEND_MARGIN_C, MACRO_TILE - lz) : 1.0);

        int ntx = (mxNb != mx) ? 2 : 1;
        int ntz = (mzNb != mz) ? 2 : 1;
        Arrays.fill(out4, 0.0);
        double[] tmp = SAMPLE_SCRATCH.get().macroDissTmp;
        double activeW = 0.0;
        for (int j = 0; j < ntz; j++) {
            int cmz = (j == 0) ? mz : mzNb;
            double wzTile = (j == 0) ? wzC : (1.0 - wzC);
            if (wzTile <= 1e-12) continue;
            for (int i = 0; i < ntx; i++) {
                int cmx = (i == 0) ? mx : mxNb;
                double wxTile = (i == 0) ? wxC : (1.0 - wxC);
                double w = wxTile * wzTile;
                if (w <= 1e-12) continue;
                MacroTileData mt = (cmx == mx && cmz == mz) ? mtC : getMacroTile(st, cmx, cmz);
                if (mt == SKIP_MACRO) continue;
                sampleMacroTileDissection4(mt, wx, wz, tmp);
                activeW += w;
                for (int k = 0; k < 4; k++) out4[k] += w * tmp[k];
            }
        }
        if (activeW <= 1e-6) return false;
        out4[2] /= activeW;
        return true;
    }

    /** 查询 FastScape Stage-1 (128m) 真实活跃流域下切深度（格，>= 0；受局地地形高差约束，平缓剥蚀平原不虚高）；未绑定或非活性区返回 0.0。 */
    public static double macroIncisionDepth(double x, double z) {
        State st = STATE;
        if (st == null) return 0.0;
        double[] out4 = SAMPLE_SCRATCH.get().macroDissTmp;
        if (!sampleMacroDissectionInto(x, z, out4)) return 0.0;
        double rawCut = out4[0] < 0.0 ? -out4[0] : 0.0;
        return Math.min(rawCut, 1.25 * out4[3]);
    }

    /** 查询 FastScape Stage-1 (128m) 守恒冰通量 Q_ice；未绑定或非活性区安全返回 0.0，不触发 Stage-2 瓦片风暴。 */
    public static double macroIceFluxAt(double x, double z) {
        State st = STATE;
        if (st == null) return 0.0;
        return sampleMacroFloatField(st, x, z, 1);
    }

    /** 查询 FastScape Stage-1 (128m) 层控恶地/台地侵蚀体制权重 ∈ [0,1]；未绑定时返回 NaN，不触发 Stage-2 瓦片风暴。 */
    public static double macroBadlandsRegimeAt(double x, double z) {
        State st = STATE;
        if (st == null) return Double.NaN;
        return sampleMacroFloatField(st, x, z, 2);
    }

    /** 查询 FastScape Stage-2 (16m) 守恒冰通量 Q_ice（SKIP_TILE 回退 0.12 * macroIceFluxAt）。 */
    public static double glacialIceFluxAt(double x, double z) {
        State st = STATE;
        if (st == null) return 0.0;
        return sampleFineFloatField(st, x, z, true);
    }

    /** 查询 FastScape Stage-2 (16m) 流域地表径流累积通量 Q_water；未绑定或 SKIP_TILE 返回 0.0。 */
    public static double waterFluxAt(double x, double z) {
        State st = STATE;
        if (st == null) return 0.0;
        return sampleFineFloatField(st, x, z, false);
    }

    /**
     * 仅读取 Stage-1 (128m) 共享宏观瓦片与全局 {@link MacroHydro#iceFluxAt} 判断山麓冰川消融末端，
     * 不触发外围 Stage-2 16m 瓦片风暴；向 {@code out4} 写入 {@code {qIceLocal, qIceUpMax, iceDx, iceDz}}。
     */
    static boolean macroIceTerminusAt(double x, double z, double[] out4) {
        State st = STATE;
        if (st == null) return false;
        int mx = (int) Math.floor(x / MACRO_TILE);
        int mz = (int) Math.floor(z / MACRO_TILE);
        MacroTileData mtC = getMacroTile(st, mx, mz);
        double qIceLocal = sampleMacroFloatField(st, x, z, true);
        double gx = 0.0, gz = 0.0;
        if (mtC != SKIP_MACRO) {
            double fx = (x - mtC.originXC) / STEP_C;
            double fz = (z - mtC.originZC) / STEP_C;
            int i0 = Math.max(1, Math.min(NC - 2, (int) Math.round(fx)));
            int j0 = Math.max(1, Math.min(NC - 2, (int) Math.round(fz)));
            int idx = j0 * NC + i0;
            gx = mtC.zC[idx - 1] - mtC.zC[idx + 1];
            gz = mtC.zC[idx - NC] - mtC.zC[idx + NC];
        }
        double gLen = hypotFast(gx, gz);
        if (gLen < 1.2) {
            gx = MacroTerrain.heightMacro(x - 64.0, z) - MacroTerrain.heightMacro(x + 64.0, z);
            gz = MacroTerrain.heightMacro(x, z - 64.0) - MacroTerrain.heightMacro(x, z + 64.0);
            gLen = hypotFast(gx, gz);
        }
        if (gLen < 0.4) return false;
        double iceDx = gx / gLen, iceDz = gz / gLen;
        double qIceUpMax = sampleMacroFloatField(st, x - 128.0 * iceDx, z - 128.0 * iceDz, true);
        qIceUpMax = Math.max(qIceUpMax, sampleMacroFloatField(st, x - 256.0 * iceDx, z - 256.0 * iceDz, true));
        qIceUpMax = Math.max(qIceUpMax, sampleMacroFloatField(st, x - 384.0 * iceDx, z - 384.0 * iceDz, true));
        double cA = Math.cos(0.25), sA = Math.sin(0.25);
        double upLx = -(iceDx * cA - iceDz * sA), upLz = -(iceDx * sA + iceDz * cA);
        double upRx = -(iceDx * cA + iceDz * sA), upRz = -(-iceDx * sA + iceDz * cA);
        qIceUpMax = Math.max(qIceUpMax, sampleMacroFloatField(st, x + 256.0 * upLx, z + 256.0 * upLz, true));
        qIceUpMax = Math.max(qIceUpMax, sampleMacroFloatField(st, x + 256.0 * upRx, z + 256.0 * upRz, true));
        out4[0] = qIceLocal;
        out4[1] = qIceUpMax;
        out4[2] = iceDx;
        out4[3] = iceDz;
        return Math.max(qIceLocal, qIceUpMax) > 1.0 || MacroHydro.iceFluxAt(x, z) > 0.05;
    }

    /**
     * 基于 Stage-2 (16m) 已求解瓦片拓扑特征（高程、LGM 冰通量、汇水面积、坡度与脊曲率）提取至多 4 处最优高山冰斗源头候选：
     * {@code {wx, wz, downX, downZ, lgmBal, qIce, aspectW}}，避免 256m 随机哈希偏心撒点。
     */
    static double[][] cirqueHeadsInTile(int tx, int tz) {
        State st = STATE;
        if (st == null) return EMPTY_CIRQUE_HEADS;
        TileData td = getTile(st, tx, tz);
        if (td == SKIP_TILE) return EMPTY_CIRQUE_HEADS;
        double[][] cached = td.cirqueHeads;
        if (cached != null) return cached;

        final int maxCand = 280;
        double[] cSc = new double[maxCand];
        double[] cX = new double[maxCand];
        double[] cZ = new double[maxCand];
        double[] cDx = new double[maxCand];
        double[] cDz = new double[maxCand];
        double[] cBal = new double[maxCand];
        double[] cQIce = new double[maxCand];
        double[] cAsp = new double[maxCand];
        int[] cIdx = new int[maxCand];
        int nCand = 0;

        int end = CROP_PAD + TILE_NODES;
        for (int cj = CROP_PAD + 1; cj < end; cj += 2) {
            double wz = td.originZ + cj * (double) STEP;
            double lz = wz - tz * (double) TILE;
            if (lz < 16.0 || lz > TILE - 16.0) continue;
            double poleSign = MacroClimate.poleSignZ(wz);
            double[] windUp = MacroClimate.windUpwindPublic(wz);
            int row = cj * NCROP;
            for (int ci = CROP_PAD + 1; ci < end; ci += 2) {
                int idx = row + ci;
                double zv = td.z[idx];
                if (zv < 145.0) continue;
                double slp = td.slope16[idx];
                if (slp < 0.10 || slp > 1.15) continue;
                double qW = td.qWater[idx];
                if (qW > 28.0) continue;
                double qIce = td.qIce[idx];
                double wx = td.originX + ci * (double) STEP;
                double lx = wx - tx * (double) TILE;
                if (lx < 16.0 || lx > TILE - 16.0) continue;
                double lgmBal = MacroClimate.lgmGlacierMassBalance(wx, wz, zv);
                if (lgmBal < 180.0 || MacroClimate.precipitation(wx, wz) < 0.22) continue;

                double gx = td.z[idx - 1] - td.z[idx + 1];
                double gz = td.z[idx - NCROP] - td.z[idx + NCROP];
                double gLen = hypotFast(gx, gz);
                if (gLen < 0.8) continue;
                double downX = gx / gLen, downZ = gz / gLen;
                double shade = downZ * poleSign;
                double lee = -(downX * windUp[0] + downZ * windUp[1]);
                double aspectW = 0.55 * sstep(-0.35, 0.65, shade) + 0.45 * sstep(-0.35, 0.65, lee);
                if (aspectW < 0.18) continue;

                double score = sstep(120.0, 680.0, lgmBal)
                    * aspectW
                    * sstep(0.10, 0.42, slp) * (1.0 - sstep(0.85, 1.25, slp))
                    * (0.50 + 0.50 * sstep(0.0, 2.5, qIce))
                    * (1.0 - 0.60 * sstep(6.0, 26.0, qW))
                    * (1.0 - 0.45 * sstep(0.05, 0.30, td.ridgeCurv[idx]));
                if (score <= 1e-4) continue;
                if (nCand < maxCand) {
                    cSc[nCand] = score;
                    cX[nCand] = wx;
                    cZ[nCand] = wz;
                    cDx[nCand] = downX;
                    cDz[nCand] = downZ;
                    cBal[nCand] = lgmBal;
                    cQIce[nCand] = qIce;
                    cAsp[nCand] = aspectW;
                    cIdx[nCand] = idx;
                    nCand++;
                }
            }
        }

        if (nCand == 0) {
            td.cirqueHeads = EMPTY_CIRQUE_HEADS;
            return EMPTY_CIRQUE_HEADS;
        }
        double[][] sel = new double[4][];
        int selCnt = 0;
        boolean[] used = new boolean[nCand];
        for (int pick = 0; pick < 4; pick++) {
            int best = -1;
            double bestSc = -1.0;
            for (int i = 0; i < nCand; i++) {
                if (used[i]) continue;
                if (cSc[i] > bestSc + 1e-12 || (Math.abs(cSc[i] - bestSc) <= 1e-12 && best >= 0 && cIdx[i] < cIdx[best])) {
                    bestSc = cSc[i];
                    best = i;
                }
            }
            if (best < 0) break;
            used[best] = true;
            double bx = cX[best], bz = cZ[best];
            boolean close = false;
            for (int k = 0; k < selCnt; k++) {
                double dx = bx - sel[k][0], dz = bz - sel[k][1];
                if (dx * dx + dz * dz < 110.0 * 110.0) {
                    close = true;
                    break;
                }
            }
            if (close) {
                pick--;
                continue;
            }
            sel[selCnt++] = new double[] {bx, bz, cDx[best], cDz[best], cBal[best], cQIce[best], cAsp[best]};
        }
        double[][] res = selCnt == 0 ? EMPTY_CIRQUE_HEADS : Arrays.copyOf(sel, selCnt);
        td.cirqueHeads = res;
        return res;
    }

    /** 仅采样 Stage-1 宏瓦片的流域基准面供 Ponds 预筛（与 applyBase 同口径但不触发外围 Stage-2 瓦片求解）。 */
    static double applyMacroBaseForPond(double x, double z, double hydroH, double dep, double tec) {
        double preBaseH = dep + tec;
        if (preBaseH < SEA - 6.0 && hydroH < SEA - 6.0) return preBaseH;
        State st = requireState();
        double zDelta = sampleMacroDelta(st, x, z);
        if (Math.abs(zDelta) <= 1e-6) return preBaseH;
        return applyDissectionDelta(x, z, hydroH, dep, preBaseH, zDelta, 1.0);
    }

    /** 替换 A3Dissection：在 dep 基底上施加 FastScape 宏观/中尺度流域解剖增量。 */
    static double applyBase(double x, double z, double hydroH, double dep, double tec) {
        double preBaseH = dep + tec;
        if (preBaseH < SEA - 6.0 && hydroH < SEA - 6.0) return preBaseH;

        State st = requireState();
        SampleScratch sc = SAMPLE_SCRATCH.get();
        double zDelta = sampleBlendedDelta(st, x, z, sc, sc.deltaFp);
        if (Math.abs(zDelta) <= 1e-6) return preBaseH;
        return applyDissectionDelta(x, z, hydroH, dep, preBaseH, zDelta, sc.deltaFp[0]);
    }

    private static double applyDissectionDelta(double x, double z, double hydroH, double dep,
                                               double preBaseH, double zDelta, double fp) {
        double seaHi = 14.0 + 14.0 * sstep(-2.0, 2.0, zDelta);
        double seaFade = sstep(SEA + 1.5, SEA + seaHi, Math.min(hydroH, preBaseH));
        if (seaFade <= 1e-5) return preBaseH;
        double prot = seaFade
                    * WaterMask.calderaFloor(x, z, 0.3)
                    * WaterMask.youngVolcanoConeFade(x, z);
        if (zDelta >= 0.0) {
            double lakeFade = MacroHydro.lakeProtectFade(x, z, preBaseH, 14.0)
                            * MacroHydro.lakeShoreFade(x, z, preBaseH, 14.0);
            if (lakeFade <= 1e-5) return preBaseH;
            prot *= lakeFade * MacroHydro.riverReliefFade(x, z);
        }
        if (prot <= 1e-5) return preBaseH;

        double depLift = Math.max(0.0, dep - hydroH);
        if (zDelta < 0.0) {
            double hydroCut = Math.max(0.0, MacroHydro.preHydroHeight(x, z) - hydroH);
            if (hydroCut > 0.0) {
                zDelta = Math.min(0.0, zDelta + hydroCut);
            }
            if (fp < 0.999) {
                double shallowW = 1.0 - sstep(115.0, 155.0, preBaseH);
                zDelta *= (1.0 - (1.0 - fp) * shallowW);
            }
            if (depLift > 0.0) {
                double fillCap = 1.5 * depLift;
                zDelta += (-zDelta * fillCap) / (-zDelta + fillCap);
            }
        }
        return guardedDissectedHeight(x, z, preBaseH, zDelta, prot);
    }

    private static double guardedDissectedHeight(double x, double z, double preBaseH, double zDelta, double prot) {
        double out = preBaseH + zDelta * prot;
        if (zDelta < 0.0) {
            double rivLift = MacroHydro.riverBankFloorLift(x, z, preBaseH, out);
            double lakeLift = MacroHydro.lakeBankFloorLift(x, z, preBaseH, out);
            out += Math.max(rivLift, lakeLift);
        }
        // C1 严格单调双曲渐近侵蚀基准面软底（替代旧 63.8 硬截断铁板）：
        // 真实海平面以下内陆构造盆地（preBaseH <= SEA + 0.5）完全豁免；
        // 拐点锚定于 min(preBaseH, SEA + 0.8)（与原 63.8 门槛严格齐平，对 >=63.8 地形 100% 零扰动、严禁反抬），
        // 仅当深切山谷过冲 <63.8 时按双曲渐近收束于 SEA + 0.5 之上，永不下溢归零，保留非零下坡梯度供山溪顺谷入海。
        if (preBaseH > SEA + 0.5) {
            final double floorAsym = SEA + 0.5;
            final double anchor = Math.min(preBaseH, SEA + 0.8);
            if (out < anchor) {
                double span = anchor - floorAsym;
                out = floorAsym + (span * span) / (span + (anchor - out));
            }
        }
        return out > 445.0 ? MacroErosion.softTopCap(out) : out;
    }

    /** 玩家尺度 D1 高山刃脊/冲沟/温和坡面滚丘/3D 褶皱与水平岩层微崖/花岗岩岛山节理剥离细节（outRegimeW[0] 返回 FastScape 支配区权重）。 */
    static double samplePlayerDetail(double x, double z, double h, double riverFade, double creekDist,
                                     double[] outRegimeW) {
        outRegimeW[0] = 0.0;
        if (h < SEA + 0.5 || riverFade <= 1e-4) return 0.0;

        State st = requireState();
        SampleScratch sc = SAMPLE_SCRATCH.get();
        double[] f = sc.f;
        sampleBlendedDetail(st, x, z, h, sc, f);

        double zEvolved = f[0];
        double wbl = f[1], wy = f[2], wfo = f[3], woh = f[4], wpl = f[5];
        double wStrat = f[13], wEtch = f[14], iCore = f[15], localCut = f[16];
        double zDelta = f[17], qWater = f[18], wHorton = f[19], volcW = f[20], localZTop = f[21];
        double regW = Math.min(1.0, wy + wfo + wbl + woh + 0.65 * wpl + 0.85 * wStrat + 0.85 * wEtch);
        outRegimeW[0] = regW;
        if (regW <= 1e-4) return 0.0;

        double wetProtect = sstep(SEA + 0.5, SEA + 8.0, Math.min(h, zEvolved));
        if (wetProtect <= 1e-4) return 0.0;

        double curv = f[6], sl16 = f[7], fStr = f[8];
        double steepGuard = 1.0 - 0.88 * sstep(0.55, 0.92, sl16);
        double softR = f[9], baseR = f[10], sedCov = f[11], fpFade = f[12];
        long s = st.seed;
        double refine = 0.0;

        if (wy > 0.05 && zEvolved > 120.0) {
            double temp = MacroClimate.temperatureAtHeight(x, z, zEvolved);
            double precip = MacroClimate.precipitation(x, z);
            double elevW = sstep(120.0, 225.0, zEvolved) * sstep(0.08, 0.55, wy);
            double ridgePos = Math.max(0.0, curv);
            double crestBoost = sstep(0.025, 0.28, ridgePos);
            double faceW = sstep(0.36, 0.78, sl16) * sstep(145.0, 240.0, zEvolved) * (1.0 - sstep(0.20, 0.52, ridgePos));

            double glacW = 0.45 + 0.55 * sstep(4.0, -7.0, temp) * sstep(0.10, 0.38, precip);
            double hardW = 0.65 + 0.42 * (1.0 - softR) + 0.16 * baseR;

            double qx = x + 7.0 * Relief.fbmPublic(s ^ 0x61C1L, x, z, 58.0, 2, 0.5);
            double qz = z + 7.0 * Relief.fbmPublic(s ^ 0x61C2L, x, z, 58.0, 2, 0.5);
            double a1 = softRidged(s ^ 0x61C3L, qx, qz, 64.0, 0.12);
            double a2 = softRidged(s ^ 0x61C4L, qx * 0.82 - qz * 0.57, qx * 0.57 + qz * 0.82, 34.0, 0.14);

            double ridgeSpine = crestBoost * (2.0 + 3.2 * glacW) * hardW * (a1 * 0.72 + a2 * 0.28 - 0.12);
            double chuteCut = -faceW * (2.2 * glacW) * sstep(0.45, 0.16, a2);
            double microRock = sstep(0.32, 0.68, sl16) * 0.55 * hardW * Relief.fbmPublic(s ^ 0x61C5L, qx, qz, 28.0, 2, 0.5);

            refine += wetProtect * elevW * steepGuard * (ridgeSpine + chuteCut + microRock);
        }

        if (fpFade > 0.02 && (wbl > 0.05 || woh > 0.05 || wfo > 0.05 || wpl > 0.05)) {
            double flatCapDamp = 1.0 - 0.78 * sstep(0.12, 0.45, wStrat) * (1.0 - sstep(0.08, 0.22, sl16));
            double gentleMix = (wbl * 1.2 + woh * 1.9 + wfo * 1.4 + wpl * (0.7 + 1.2 * sstep(0.16, 0.48, sl16))) * fpFade * flatCapDamp;
            double mesoUnd = Relief.fbmPublic(s ^ 0x41C7L, x, z, 78.0, 2, 0.5) * 0.72
                           + Relief.fbmPublic(s ^ 0x41C8L, x, z, 36.0, 2, 0.5) * 0.28;
            refine += wetProtect * gentleMix * mesoUnd;
        }

        // 1-block subgrid rock-strength cliff projection for Tablelands / Mesas / Polygonal Buttes & Badlands Hoodoos
        if (wStrat > 0.08 && fpFade > 0.02 && (sl16 > 0.10 || localCut > 6.5)) {
            double stratEnv = sstep(0.08, 0.28, wStrat) * wetProtect * fpFade;
            double incHere = Math.max(0.0, -zDelta);
            double effY = zEvolved;
            double hardY = Geology.strataHardness(x, z, effY);
            double ci = Relief.caprockIntegrity(s, x, z, volcW);
            // True relative drop measured from the actual Stage-2 local mesa/ridge summit zTop (immune to Stage-1 uniform bench lowering!)
            double dropFromTop = Math.max(0.0, localZTop - zEvolved);
            double denomCut = Math.max(8.0, localCut);
            double relDrop = Math.min(1.0, dropFromTop / denomCut);

            // (A) Monotonic Caprock-Rim + Sheer Cliff + Concave Talus Profile Remapping + Stepped Strata Benches
            if (sl16 > 0.10) {
                double wallW = sstep(0.10, 0.26, sl16);
                double profileDelta = 0.0;
                if (localCut > 5.0 && relDrop > 0.01 && relDrop < 0.96) {
                    // Monotonic P(r): flat caprock lip [0..rRim] -> crisp vertical cliff [rRim..rToe] -> concave 30-35 deg talus [rToe..0.95]
                    double rRim = 0.18 + 0.13 * ci;
                    double rToe = rRim + 0.20;
                    double pVal;
                    if (relDrop < rRim) {
                        double t = relDrop / rRim;
                        pVal = 0.04 * t * t;
                    } else if (relDrop < rToe) {
                        double t = (relDrop - rRim) / (rToe - rRim);
                        pVal = 0.04 + 0.60 * (t * t * (3.0 - 2.0 * t));
                    } else if (relDrop < 0.95) {
                        double t = (relDrop - rToe) / (0.95 - rToe);
                        pVal = 0.64 + 0.31 * Math.pow(t, 0.85);
                    } else {
                        pVal = relDrop;
                    }
                    double effCut = Math.min(24.0, localCut);
                    double cliffStrength = (0.56 + 0.32 * Math.max(ci, sstep(0.45, 0.78, hardY)))
                        * (1.0 - 0.45 * sstep(0.95, 1.65, sl16));
                    profileDelta = cliffStrength * (relDrop - pVal) * effCut;
                }
                // Strictly monotonic strata benching (|0.82 * dBench/dy| < 0.80 on soft beds, boosts hard risers ~2.1x)
                double bench = Geology.strataBenchDelta(x, z, effY);
                double benchAmp = (0.82 + 0.24 * sstep(0.48, 0.78, hardY)) * (1.0 - 0.48 * sstep(1.10, 1.75, sl16));
                double rill = 0.0;
                double softBand = sstep(0.48, 0.20, hardY);
                if (softBand > 0.02 && sl16 > 0.14) {
                    double rN = softRidged(s ^ 0xB078L, x, z, 24.0, 0.15);
                    double rAmp = 1.55 + 1.15 * wHorton;
                    rill = -rAmp * softBand * sstep(0.14, 0.42, sl16) * (1.0 - rN);
                }
                refine += stratEnv * wallW * (profileDelta + benchAmp * bench + rill);
            }

            // (B) Polygonal Flat-Topped Butte Sharpener strictly on surviving high-caprockIntegrity divide remnants
            if (localCut >= 6.5 && qWater < 8.5 && relDrop < 0.62 && fpFade > 0.40) {
                double remGate = stratEnv
                    * sstep(6.5, 14.5, localCut)
                    * (1.0 - sstep(2.5, 8.5, qWater))
                    * sstep(0.62, 0.22, relDrop)
                    * sstep(0.40, 0.80, fpFade)
                    * (1.0 - 0.50 * sstep(0.45, 0.90, sl16));
                if (remGate > 1e-3 && ci > 0.18) {
                    double buttePlat = sstep(0.32, 0.62, ci);
                    // Recover only the 16m diffusive shoulder rounding toward local caprock zTop (never above zTop or hm!)
                    double recoverCap = Math.min(7.0, Math.min(0.78 * dropFromTop + 1.8 * sstep(0.12, 0.35, sl16), incHere + 0.5));
                    double collarW = sstep(0.18, 0.34, ci) * (1.0 - buttePlat);
                    double rimCollar = -2.2 * collarW * sstep(0.08, 0.32, relDrop + 0.40 * sstep(0.07, 0.26, sl16));
                    refine += remGate * (buttePlat * recoverCap + rimCollar);
                }
            }

            // (C) Bryce-Canyon Knife-Edge Fins & Caprock-Armored Hoodoos on steep narrow badlands divide ridges
            if (wHorton > 0.14 && localCut >= 10.0 && qWater < 9.0 && fpFade > 0.32
                    && (sl16 > 0.16 || (curv > 0.015 && sl16 > 0.10))) {
                double ridgeOrSteep = Math.max(sstep(0.16, 0.42, sl16), sstep(0.015, 0.12, curv) * sstep(0.10, 0.26, sl16));
                double hoodooEnv = stratEnv
                    * sstep(0.14, 0.42, wHorton)
                    * sstep(10.0, 20.0, localCut)
                    * ridgeOrSteep
                    * (1.0 - sstep(3.0, 9.0, qWater))
                    * sstep(0.32, 0.72, fpFade)
                    * (1.0 - 0.35 * sstep(0.75, 1.35, sl16));
                if (hoodooEnv > 1e-3) {
                    double qx = x + 4.5 * Relief.fbmPublic(s ^ 0xB07A3L, x, z, 42.0, 1, 0.5);
                    double qz = z + 4.5 * Relief.fbmPublic(s ^ 0xB07A4L, x, z, 42.0, 1, 0.5);
                    double fin1 = softRidged(s ^ 0xB07A1L, qx, qz, 24.0, 0.14);
                    double fin2 = softRidged(s ^ 0xB07A2L, qx * 0.50 - qz * 0.866, qx * 0.866 + qz * 0.50, 20.0, 0.14);
                    double finMask = sstep(0.18, 0.76, fin1);
                    double spire2 = sstep(0.16, 0.74, fin2);
                    double spireMask = finMask * spire2;
                    double capArmor = 0.48 + 0.52 * sstep(0.42, 0.76, hardY);
                    double rawLift = (1.75 * finMask + 2.05 * spireMask) * capArmor;
                    double hoodooLift = Math.min(rawLift, incHere + 1.2);
                    double chuteCut = -(2.5 * (1.0 - finMask) + 1.3 * finMask * (1.0 - spire2))
                        * (1.0 - 0.45 * sstep(0.62, 0.86, hardY));
                    refine += hoodooEnv * (hoodooLift + chuteCut);
                }
            }
        }

        // Steep 45-65 deg convex exfoliation granite dome sharpening along craton inselbergs
        if (wEtch > 0.06 && fpFade > 0.02 && (iCore > 0.05 || localCut > 4.0)) {
            double etchEnv = sstep(0.06, 0.24, wEtch) * wetProtect * fpFade;
            double cExact = inselbergCoreField(s, x, z);
            if (etchEnv > 1e-3 && (cExact > 0.10 || iCore > 0.08)) {
                double incHere = Math.max(0.0, -zDelta);
                if (localCut >= 4.0 && qWater < 9.0 && fpFade > 0.30) {
                    double domeGate = etchEnv
                        * sstep(4.0, 11.0, localCut)
                        * (1.0 - sstep(3.0, 9.0, qWater))
                        * sstep(0.30, 0.72, fpFade);
                    double tDome = sstep(0.14, 0.68, cExact);
                    if (domeGate > 1e-3 && tDome > 1e-4) {
                        // Convex Bornhardt profile: steep 45-65 deg piedmont angle at base, smooth rounded dome crown
                        double convex = (Math.sqrt(tDome + 0.025) - 0.158113883) / (1.012422837 - 0.158113883);
                        double blurry16 = sstep(0.10, 0.65, iCore);
                        double domeAmp = Math.min(11.5, 4.2 + 0.44 * localCut);
                        double rawDomeLift = domeAmp * (convex - 0.52 * blurry16);
                        double domeLift = rawDomeLift > 0.0 ? Math.min(rawDomeLift, incHere + 4.5) : rawDomeLift;
                        refine += domeGate * domeLift;
                    }
                }
                double flankW = etchEnv * sstep(0.10, 0.34, Math.max(iCore, cExact)) * sstep(0.10, 0.34, sl16);
                if (flankW > 0.01) {
                    double wallGuard = 1.0 - 0.65 * sstep(0.85, 1.40, sl16);
                    double slab = 0.60 * Math.sin(zEvolved * 0.46 + 1.8 * Relief.fbmPublic(s ^ 0x1A5E1L, x, z, 48.0, 2, 0.5));
                    double jn = 1.0 - Math.min(1.0, Math.abs(Relief.fbmPublic(s ^ 0x1A5E2L, x, z, 42.0, 2, 0.5) * 1.4));
                    double joint = jn * jn * jn * jn;
                    double micro = 0.40 * Relief.fbmPublic(s ^ 0x1A5E3L, x, z, 18.0, 2, 0.5);
                    refine += flankW * wallGuard * (slab + micro - 1.15 * joint);
                }
            }
        }

        // Fold-belt tilted sedimentary strata benching (where horizontal strataW is low)
        double strataSedW = sstep(0.28, 0.62, sedCov) * (1.0 - sstep(0.45, 0.75, baseR)) * (1.0 - 0.85 * sstep(0.10, 0.35, wStrat));
        double strataSlopeW = sstep(0.20, 0.50, sl16) * (1.0 - sstep(0.58, 0.86, sl16));
        double strataBase = strataSedW * strataSlopeW * wetProtect * fpFade;
        if (strataBase > 0.02) {
            Relief.ruggednessInto(x, z, sc.rug4);
            double mtn = sc.rug4[0];
            double strataEnv = strataBase * Math.min(1.0, wfo + 0.68 * sstep(15.0, 60.0, mtn) * (1.0 - baseR));
            if (strataEnv > 0.02) {
                double effY = zEvolved + 0.85 * fStr;
                double bench = Geology.strataBenchDelta(x, z, effY);
                double strataAmp = 0.60 + 0.35 * sstep(0.08, 0.45, wfo);
                refine += strataEnv * strataAmp * steepGuard * bench;
            }
        }
        return refine;
    }

    private static double karstInfilWeight(java.util.List<MacroHydro.KarstConduit> conduits, double wx, double wz) {
        if (conduits == null || conduits.isEmpty()) return 0.0;
        double best = 0.0;
        for (MacroHydro.KarstConduit kc : conduits) {
            if (wx < kc.minX() - 360.0 || wx > kc.maxX() + 360.0
                || wz < kc.minZ() - 360.0 || wz > kc.maxZ() + 360.0) {
                continue;
            }
            double[] xs = kc.xs(), zs = kc.zs();
            int n = xs.length;
            if (n < 2) continue;
            int stride = n > 32 ? 2 : 1;
            double bestD2 = Double.POSITIVE_INFINITY, bestArc = 0.0, totalLen = 0.0;
            for (int i = 0; i < n - 1; i += stride) {
                int j = Math.min(n - 1, i + stride);
                double ax = xs[i], az = zs[i], dx = xs[j] - ax, dz = zs[j] - az;
                double sLen = hypotFast(dx, dz);
                double u = sLen > 1e-6 ? Math.max(0.0, Math.min(1.0, ((wx - ax) * dx + (wz - az) * dz) / (sLen * sLen))) : 0.0;
                double d2 = (wx - (ax + u * dx)) * (wx - (ax + u * dx)) + (wz - (az + u * dz)) * (wz - (az + u * dz));
                if (d2 < bestD2) {
                    bestD2 = d2;
                    bestArc = totalLen + u * sLen;
                }
                totalLen += sLen;
            }
            if (bestD2 >= 340.0 * 340.0 || totalLen < 48.0) continue;
            double endArc = Math.min(bestArc, totalLen - bestArc);
            double axialW = sstep(16.0, 80.0, endArc);
            if (axialW <= 1e-5) continue;
            double latW = sstep(340.0, 140.0, Math.sqrt(bestD2));
            double w = axialW * latW;
            if (w > best) best = w;
        }
        return best;
    }

    /** 供 coarsePreCrater 匹配细分辨率 FastScape 起伏阻尼，保持 DH LOD 与终面一致。 */
    static double regimeWeight(double x, double z) {
        State st = requireState();
        return Math.min(1.0, sampleBlendedRegimeWeight(st, x, z));
    }

    private static double bicubicZ(double[] arr, int n, int i0, int j0, double u, double v) {
        double r0 = catmullRow(arr, n, i0, Math.max(0, j0 - 1), u);
        double r1 = catmullRow(arr, n, i0, j0, u);
        double r2 = catmullRow(arr, n, i0, Math.min(n - 1, j0 + 1), u);
        double r3 = catmullRow(arr, n, i0, Math.min(n - 1, j0 + 2), u);
        return pchip1D(r0, r1, r2, r3, v);
    }

    private static double catmullRow(double[] arr, int n, int i0, int j, double u) {
        int base = j * n;
        double p0 = arr[base + Math.max(0, i0 - 1)];
        double p1 = arr[base + i0];
        double p2 = arr[base + Math.min(n - 1, i0 + 1)];
        double p3 = arr[base + Math.min(n - 1, i0 + 2)];
        return pchip1D(p0, p1, p2, p3, u);
    }

    private static double pchipSlope(double d0, double d1) {
        if (d0 * d1 <= 0.0) return 0.0;
        return (2.0 * d0 * d1) / (d0 + d1);
    }

    private static double pchip1D(double p0, double p1, double p2, double p3, double t) {
        double d0 = p1 - p0, d1 = p2 - p1, d2 = p3 - p2;
        double m1 = pchipSlope(d0, d1);
        double m2 = pchipSlope(d1, d2);
        double t2 = t * t, t3 = t2 * t;
        return (2.0 * t3 - 3.0 * t2 + 1.0) * p1
             + (t3 - 2.0 * t2 + t) * m1
             + (-2.0 * t3 + 3.0 * t2) * p2
             + (t3 - t2) * m2;
    }

    private static double softRidged(long seed, double x, double z, double wl, double eps) {
        double v = Relief.fbmPublic(seed, x, z, wl, 1, 0.5) * 1.35;
        double r = 1.0 - Math.sqrt(v * v + eps * eps) + eps;
        if (r < 0.0) return 0.0;
        if (r > 1.0) return 1.0;
        return r * r;
    }

    private static double bilerp(double a, double b, double c, double d, double u, double v) {
        double h0 = a + (b - a) * u;
        double h1 = c + (d - c) * u;
        return h0 + (h1 - h0) * v;
    }

    private static double bilerpFloat(float[] arr, int idx00, int idx10, int idx01, int idx11, double u, double v) {
        double a = arr[idx00], b = arr[idx10], c = arr[idx01], d = arr[idx11];
        double h0 = a + (b - a) * u;
        double h1 = c + (d - c) * u;
        return h0 + (h1 - h0) * v;
    }

    private static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    private static long hash2(long seed, int x, int z) {
        long h = seed * 0x9E3779B97F4A7C15L ^ (x * 0xBF58476D1CE4E5B9L) ^ (z * 0x94D049BB133111EBL);
        h ^= h >>> 30; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27; h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return h;
    }
}
