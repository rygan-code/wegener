package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.IntMinHeap;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.atomic.AtomicLong;
import static com.wegener.hydro.MacroHydro.*;

/**
 * 32m open-ocean connectivity BFS, sub-sea lakes & dry depressions, inland basin masks,
 * rim sill Priority-Flood, saddle breach straits, and coarse raw/breached heights.
 */
final class InlandBasins {
    private InlandBasins() {}

    static final class InlandBasinMask {
        final double minX, minZ, maxX, maxZ, fillThresh;
        final int step, nx, nz;
        final byte[] mark;   // 0=unvisited, 1=wall(>=fillThresh or open sea), 2=wet/interior(<fillThresh)
        private volatile short[] distOut;

        InlandBasinMask(double minX, double minZ, double maxX, double maxZ, double fillThresh,
                        int step, int nx, int nz, byte[] mark) {
            this.minX = minX; this.minZ = minZ;
            this.maxX = maxX; this.maxZ = maxZ;
            this.fillThresh = fillThresh;
            this.step = step; this.nx = nx; this.nz = nz;
            this.mark = mark;
        }

        private short[] ensureDistOut() {
            short[] d = this.distOut;
            if (d != null) return d;
            synchronized (this) {
                d = this.distOut;
                if (d != null) return d;
                int n = nx * nz;
                short[] dist = new short[n];
                final short cap = 2048; // 0.25-block units -> 512 blocks cap
                int ortho = Math.min(1024, step * 4);
                int diag = Math.min(1448, (int) Math.round(step * 4.0 * Math.sqrt(2.0)));
                for (int i = 0; i < n; i++) {
                    dist[i] = mark[i] == 2 ? (short) 0 : cap;
                }
                for (int z = 0; z < nz; z++) {
                    int row = z * nx, prevRow = row - nx;
                    for (int x = 0; x < nx; x++) {
                        int idx = row + x;
                        int v = dist[idx];
                        if (v == 0) continue;
                        if (x > 0) { int c = dist[idx - 1] + ortho; if (c < v) v = c; }
                        if (z > 0) {
                            int c = dist[prevRow + x] + ortho; if (c < v) v = c;
                            if (x > 0) { int cd = dist[prevRow + x - 1] + diag; if (cd < v) v = cd; }
                            if (x + 1 < nx) { int cd = dist[prevRow + x + 1] + diag; if (cd < v) v = cd; }
                        }
                        dist[idx] = (short) v;
                    }
                }
                for (int z = nz - 1; z >= 0; z--) {
                    int row = z * nx, nextRow = row + nx;
                    for (int x = nx - 1; x >= 0; x--) {
                        int idx = row + x;
                        int v = dist[idx];
                        if (v == 0) continue;
                        if (x + 1 < nx) { int c = dist[idx + 1] + ortho; if (c < v) v = c; }
                        if (z + 1 < nz) {
                            int c = dist[nextRow + x] + ortho; if (c < v) v = c;
                            if (x > 0) { int cd = dist[nextRow + x - 1] + diag; if (cd < v) v = cd; }
                            if (x + 1 < nx) { int cd = dist[nextRow + x + 1] + diag; if (cd < v) v = cd; }
                        }
                        dist[idx] = (short) v;
                    }
                }
                this.distOut = dist;
                return dist;
            }
        }

        double sampleWetS(double x, double z) {
            if (x < minX || x >= maxX || z < minZ || z >= maxZ || nx < 2 || nz < 2) return 0.0;
            double gx = (x - minX) / step;
            double gz = (z - minZ) / step;
            int ix = Math.min(nx - 2, Math.max(0, (int) Math.floor(gx)));
            int iz = Math.min(nz - 2, Math.max(0, (int) Math.floor(gz)));
            double tx = gx - ix, tz = gz - iz;
            int idx = iz * nx + ix;
            double m00 = mark[idx] == 2 ? 1.0 : 0.0;
            double m10 = mark[idx + 1] == 2 ? 1.0 : 0.0;
            double m01 = mark[idx + nx] == 2 ? 1.0 : 0.0;
            double m11 = mark[idx + nx + 1] == 2 ? 1.0 : 0.0;
            if (m00 + m10 + m01 + m11 <= 0.0) return 0.0;
            return ((m00 + (m10 - m00) * tx) * (1.0 - tz))
                 + ((m01 + (m11 - m01) * tx) * tz);
        }

        double sampleWetDist(double x, double z) {
            if (nx < 2 || nz < 2) return Double.POSITIVE_INFINITY;
            if (x < minX - 512.0 || x > maxX + 512.0 || z < minZ - 512.0 || z > maxZ + 512.0) {
                return Double.POSITIVE_INFINITY;
            }
            short[] dArr = ensureDistOut();
            double gx = (x - minX) / step;
            double gz = (z - minZ) / step;
            double cx = gx < 0.0 ? 0.0 : (gx > nx - 1.0 ? nx - 1.0 : gx);
            double cz = gz < 0.0 ? 0.0 : (gz > nz - 1.0 ? nz - 1.0 : gz);
            double outD = (gx == cx && gz == cz) ? 0.0 : HydroState.hypotFast((gx - cx) * step, (gz - cz) * step);
            if (outD >= 512.0) return Double.POSITIVE_INFINITY;
            int ix = Math.min(nx - 2, (int) Math.floor(cx));
            int iz = Math.min(nz - 2, (int) Math.floor(cz));
            double tx = cx - ix, tz = cz - iz;
            int idx = iz * nx + ix;
            double d00 = dArr[idx], d10 = dArr[idx + 1];
            double d01 = dArr[idx + nx], d11 = dArr[idx + nx + 1];
            double dIn = 0.25 * (((d00 + (d10 - d00) * tx) * (1.0 - tz))
                               + ((d01 + (d11 - d01) * tx) * tz));
            return dIn + outD;
        }

        boolean contains(double x, double z) {
            if (x < minX || x >= maxX || z < minZ || z >= maxZ) return false;
            double gx = (x - minX) / step;
            double gz = (z - minZ) / step;
            int ix = Math.min(nx - 2, Math.max(0, (int) Math.floor(gx)));
            int iz = Math.min(nz - 2, Math.max(0, (int) Math.floor(gz)));
            int i00 = iz * nx + ix, i10 = i00 + 1, i01 = i00 + nx, i11 = i01 + 1;
            int cMask = (mark[i00] == 2 ? 1 : 0)
                      | (mark[i10] == 2 ? 2 : 0)
                      | (mark[i01] == 2 ? 4 : 0)
                      | (mark[i11] == 2 ? 8 : 0);
            if (cMask == 15) return true;
            if (cMask == 0) return false;
            for (int c = 0; c < 4; c++) {
                if ((cMask & (1 << c)) == 0) continue;
                int ci = ix + (c & 1), cj = iz + (c >> 1);
                double cx = minX + (double) ci * step;
                double cz = minZ + (double) cj * step;
                if (HydroState.preHydroHeight(x + (cx - x) / 3.0, z + (cz - z) / 3.0) < fillThresh
                        && HydroState.preHydroHeight(x + 2.0 * (cx - x) / 3.0, z + 2.0 * (cz - z) / 3.0) < fillThresh) {
                    return true;
                }
            }
            return false;
        }
    }

    static final class InlandBasinState {
        private final int kind;
        private final double eqLevel, bedMin, saddleH, qOut;
        private final long spillKey;
        final int[][] compCells;
        final int rimSeedIdx;
        private volatile InlandBasinMask mask;
        private final Object maskLock = new Object();

        InlandBasinState(int kind, double eqLevel, double bedMin, double saddleH,
                         long spillKey, double qOut, int[][] compCells) {
            this(kind, eqLevel, bedMin, saddleH, spillKey, qOut, compCells, -1);
        }

        InlandBasinState(int kind, double eqLevel, double bedMin, double saddleH,
                         long spillKey, double qOut, int[][] compCells, int rimSeedIdx) {
            this.kind = kind;
            this.eqLevel = eqLevel;
            this.bedMin = bedMin;
            this.saddleH = saddleH;
            this.spillKey = spillKey;
            this.qOut = qOut;
            this.compCells = compCells;
            this.rimSeedIdx = rimSeedIdx;
        }

        int kind() { return kind; }
        double eqLevel() { return eqLevel; }
        double bedMin() { return bedMin; }
        double saddleH() { return saddleH; }
        long spillKey() { return spillKey; }
        double qOut() { return qOut; }

        InlandBasinMask mask(State st) {
            if (compCells == null || compCells.length == 0) return null;
            InlandBasinMask m = this.mask;
            if (m == null) {
                synchronized (this.maskLock) {
                    m = this.mask;
                    if (m == null) {
                        m = buildInlandBasinMask(st, this);
                        this.mask = m;
                    }
                }
            }
            return m;
        }

        boolean contains(State st, double x, double z) {
            InlandBasinMask m = mask(st);
            return m != null && m.contains(x, z);
        }

        double sampleWetS(State st, double x, double z) {
            InlandBasinMask m = mask(st);
            return m != null ? m.sampleWetS(x, z) : 0.0;
        }

        double sampleWetDist(State st, double x, double z) {
            InlandBasinMask m = mask(st);
            return m != null ? m.sampleWetDist(x, z) : Double.POSITIVE_INFINITY;
        }

        boolean coversCell(int cx, int cz) {
            if (compCells == null) return false;
            for (int[] c : compCells) {
                if (c[0] == cx && c[1] == cz) return true;
            }
            return false;
        }
    }

    static final class StraitCell {
        final int cx, cz, px, pz, nx, nz;
        final double q;
        final boolean fromBasin, toSea;
        final long basinAnchor;
        StraitCell(int cx, int cz, int px, int pz, int nx, int nz, double q, boolean fromBasin, boolean toSea, long basinAnchor) {
            this.cx = cx; this.cz = cz; this.px = px; this.pz = pz; this.nx = nx; this.nz = nz;
            this.q = q; this.fromBasin = fromBasin; this.toSea = toSea; this.basinAnchor = basinAnchor;
        }
    }

    static final java.util.List<StraitCell> NO_STRAITS = java.util.Collections.emptyList();

    /**
     * 0101 / 阶段 3 (x,z) 处低于海平面的水是否属于封闭的内陆洼地（不连外洋）：
     * 先按气候分流处理闭合粗格洼地——干旱/半干旱低洼及无常流河汇入的小坑保持封闭内流尾闾（判河流/冻河群系）；
     * 仅对湿润（P_avg >= ENDORHEIC_P）且有常流干流（q >= RIVER_Q）汇入的 <24 格闭合区，沿其已访边界寻最低鞍部
     * （O(边界格) 局部搜索，不扩 floodTile HALO）并微切海平面水道接入外洋，连通后转为外洋分支。
     */
    static final int OPEN_SEA_GRID = 32;

    static final int OPEN_SEA_MIN_CELLS = 6144;

    static final int[][] CARDINAL4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** 32m 尺度湿润封闭海岸/内陆低湖与干旱封闭低洼单例状态（取代事后 liftShallowInlandSag 填坑补丁）。 */
    private static final InlandBasinState ENCLOSED_HUMID_LAKE_STATE =
        new InlandBasinState(INLAND_SUB_SEA_LAKE, SEA, SEA - 12.0, SEA, Long.MIN_VALUE, 0.0, null);
    private static final InlandBasinState ENCLOSED_DRY_PIT_STATE =
        new InlandBasinState(INLAND_DRY_DEPRESSION, Double.NaN, SEA - 12.0, SEA, Long.MIN_VALUE, 0.0, null);

    /** 32 格网中尺度连通性与组分水量平衡（仅基于 MacroTerrain.height 与 MacroClimate，绝不回调 MacroErosion 以免成环）：
     *  0=陆(>62), 1=湿润封闭洼地(<=62, P/PET≥0.75 成淡水湖), 2=开阔大洋(<=62), 3=干旱封闭洼地(<=62, P/PET<0.75 干盆阻水)。 */
    static byte seaNode32State(State st, int gx, int gz) {
        long k0 = HydroState.key(gx, gz);
        Byte cached = st.openSea32.get(k0);
        if (cached != null) return cached;
        double h0 = MacroTerrain.height((gx + 0.5) * OPEN_SEA_GRID, (gz + 0.5) * OPEN_SEA_GRID);
        if (h0 > WET_SEA) {
            if (st.openSea32.size() > CACHE_MAX * 4) st.openSea32.clear();
            st.openSea32.put(k0, (byte) 0);
            return 0;
        }
        java.util.List<long[]> enqueued = new java.util.ArrayList<>();
        java.util.Set<Long> vis = new java.util.HashSet<>();
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{gx, gz});
        enqueued.add(new long[]{gx, gz});
        vis.add(k0);
        int popped = 0;
        boolean openOcean = false;
        byte inheritedEnclosed = 0;
        outer:
        while (!q.isEmpty()) {
            int[] p = q.poll();
            boolean isCenter = (p[0] & 15) == 8 && (p[1] & 15) == 8;
            if (isCenter || MacroTerrain.heightMacro((p[0] + 0.5) * OPEN_SEA_GRID, (p[1] + 0.5) * OPEN_SEA_GRID) < SEA - 12.0) {
                int ccx = Math.floorDiv(p[0] * OPEN_SEA_GRID + OPEN_SEA_GRID / 2, CELL);
                int ccz = Math.floorDiv(p[1] * OPEN_SEA_GRID + OPEN_SEA_GRID / 2, CELL);
                if (!isRawAtLeastSea(st, ccx, ccz) && !isRawEnclosed(st, ccx, ccz)) {
                    openOcean = true;
                    break;
                }
            }
            if (++popped >= OPEN_SEA_MIN_CELLS) {
                openOcean = true;
                break;
            }
            for (int[] d : CARDINAL4) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long nk = HydroState.key(nx, nz);
                if (!vis.add(nk)) continue;
                Byte nb = st.openSea32.get(nk);
                if (nb != null) {
                    if (nb == 2) { openOcean = true; break outer; }
                    if (nb == 1 || nb == 3) inheritedEnclosed = nb;
                    continue;
                }
                double nh = MacroTerrain.height((nx + 0.5) * OPEN_SEA_GRID, (nz + 0.5) * OPEN_SEA_GRID);
                if (nh > WET_SEA) continue;
                q.add(new int[]{nx, nz});
                enqueued.add(new long[]{nx, nz});
            }
        }
        if (st.openSea32.size() > CACHE_MAX * 4) st.openSea32.clear();
        byte val;
        if (openOcean) {
            val = 2;
        } else if (inheritedEnclosed != 0) {
            val = inheritedEnclosed;
        } else {
            // 整组分坐标确定性 Budyko 水量平衡：P/PET >= 0.75 为湿润封闭海岸/内陆湖(1)，否则为干旱干洼地(3)，杜绝单洼地半干半湿水墙
            double[] wb = new double[5];
            double sumP = 0.0, sumPet = 0.0;
            int cntSample = 0;
            boolean decimate = enqueued.size() > 256;
            for (long[] e : enqueued) {
                if (decimate && (((e[0] & 3L) != 0L) || ((e[1] & 3L) != 0L))) continue;
                MacroClimate.waterBalanceMmInto((e[0] + 0.5) * OPEN_SEA_GRID, (e[1] + 0.5) * OPEN_SEA_GRID, SEA, wb);
                sumP += wb[0];
                sumPet += Math.max(60.0, wb[1]);
                cntSample++;
            }
            if (cntSample == 0) {
                for (long[] e : enqueued) {
                    MacroClimate.waterBalanceMmInto((e[0] + 0.5) * OPEN_SEA_GRID, (e[1] + 0.5) * OPEN_SEA_GRID, SEA, wb);
                    sumP += wb[0];
                    sumPet += Math.max(60.0, wb[1]);
                    cntSample++;
                }
            }
            val = (cntSample > 0 && (sumP / Math.max(1.0, sumPet)) >= 0.75) ? (byte) 1 : (byte) 3;
        }
        for (long[] e : enqueued) st.openSea32.put(HydroState.key((int) e[0], (int) e[1]), val);
        return val;
    }

    /** 查询世界坐标 (x, z) 在 32m 尺度（含 48m 岸缘邻域）的连通状态：0=纯陆地, 1=湿润封闭湖, 2=开阔大洋, 3=干旱封闭低洼。 */
    static byte sea32StateAt(State st, double x, double z) {
        int gx = Math.floorDiv((int) Math.floor(x), OPEN_SEA_GRID);
        int gz = Math.floorDiv((int) Math.floor(z), OPEN_SEA_GRID);
        byte sCenter = seaNode32State(st, gx, gz);
        if (sCenter != 0) return sCenter;
        byte bestState = 0;
        double bestD2 = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = gx + dx, nz = gz + dz;
                byte ns = seaNode32State(st, nx, nz);
                if (ns != 0) {
                    double cx = (nx + 0.5) * OPEN_SEA_GRID, cz = (nz + 0.5) * OPEN_SEA_GRID;
                    double d2 = (cx - x) * (cx - x) + (cz - z) * (cz - z);
                    if (d2 < bestD2 - 1e-6 || (Math.abs(d2 - bestD2) <= 1e-6 && ns == 2)) {
                        bestD2 = d2;
                        bestState = ns;
                    }
                }
            }
        }
        return bestD2 <= 48.0 * 48.0 ? bestState : 0;
    }

    /** 世界坐标 (x, z) 是否连通开阔大洋（在 32 格尺度排除沿岸闭合构造洼地）。 */
    public static boolean isOpenOceanAt(double x, double z) {
        return sea32StateAt(HydroState.state(), x, z) == 2;
    }

    static double enclosedPitNode(State st, int gx, int gz) {
        byte s = seaNode32State(st, gx, gz);
        return (s == 1 || s == 3) ? 1.0 : 0.0;
    }

    /** 32 格网封闭海滨凹陷平滑遮罩 [0, 1]（双三次顺滑插值，消除 32 格方框边界）。 */
    public static double enclosedCoastalPitFade(double x, double z) {
        State st = HydroState.state();
        double fx = x / OPEN_SEA_GRID - 0.5, fz = z / OPEN_SEA_GRID - 0.5;
        int gx0 = (int) Math.floor(fx), gz0 = (int) Math.floor(fz);
        double tx = HydroState.sstep01(fx - gx0), tz = HydroState.sstep01(fz - gz0);
        double v00 = enclosedPitNode(st, gx0, gz0);
        double v10 = enclosedPitNode(st, gx0 + 1, gz0);
        double v01 = enclosedPitNode(st, gx0, gz0 + 1);
        double v11 = enclosedPitNode(st, gx0 + 1, gz0 + 1);
        if (v00 == 0.0 && v10 == 0.0 && v01 == 0.0 && v11 == 0.0) return 0.0;
        double a = v00 + (v10 - v00) * tx;
        double b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    /** 判断世界坐标 (x, z) 是否位于任一宏观河道入海口海岸点半径 radiusBlocks 内（用于防止普通小溪在河口密集交汇）。 */
    public static boolean isInSeaMouthZone(double x, double z, double radiusBlocks) {
        State st = HydroState.state();
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(x), HydroState.cellZ(z));
        double r2 = radiusBlocks * radiusBlocks;
        for (Piece pc : win) {
            if (!pc.wash && (pc.est == EST_SEA || !Double.isNaN(pc.tMouth)) && !Double.isNaN(pc.coastX)) {
                double dx = x - pc.coastX, dz = z - pc.coastZ;
                if (dx * dx + dz * dz <= r2) return true;
            }
        }
        return false;
    }

    static boolean inlandSeaCoarse(State st, double x, double z) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        boolean selfRawSea = !isRawAtLeastSea(st, cx, cz);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx != 0 || dz != 0) && selfRawSea) continue;   // 本格是原始海：只看本格
                if (isRawAtLeastSea(st, cx + dx, cz + dz)) continue;
                if (!isRawEnclosed(st, cx + dx, cz + dz)) return false;
            }
        }
        return true;   // 全是封闭海区，或 3×3 无原始海格
    }

    public static boolean inlandSea(double x, double z) {
        State st = HydroState.state();
        if (MacroTerrain.height(x, z) <= WET_SEA) {
            return !isOpenOceanAt(x, z);
        }
        if (inlandSeaCoarse(st, x, z)) return true;
        if (MacroTerrain.heightMacro(x, z) >= 82.0) return false;
        boolean nearInlandWater = false;
        final double[] rings = {8.0, 16.0, 32.0, 48.0};
        for (double r : rings) {
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                double px = x + r * Math.cos(a), pz = z + r * Math.sin(a);
                if (MacroTerrain.height(px, pz) <= WET_SEA) {
                    if (isOpenOceanAt(px, pz)) return false;
                    nearInlandWater = true;
                }
            }
        }
        return nearInlandWater;
    }

    /** 3×3 粗格邻域内是否存在低于海平面的宏观海格（区分“真实海湾/海岸带”与“纯陆内孤立洼地”）。 */
    public static boolean hasCoarseSeaNear(double x, double z) {
        State st = HydroState.state();
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (height(st, cx + dx, cz + dz) < SEA - 0.5) return true;
            }
        }
        return false;
    }

    static boolean inlandAt64(State st, int gx, int gz) {
        long k = HydroState.key(gx, gz);
        Boolean cached = st.inland64.get(k);
        if (cached != null) return cached;
        boolean res = inlandSea(gx * 64.0 + 0.5, gz * 64.0 + 0.5);
        if (st.inland64.size() > CACHE_MAX * 2) st.inland64.clear();
        Boolean prev = st.inland64.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    /** 消除 512 格 {@link #inlandSeaCoarse} 布尔边界在地形上的硬跳变：跨边界 ±64 格双线性平滑过渡（绝不按单点海陆突变）。 */
    public static double openSeaFade(double x, double z) {
        State st = HydroState.state();
        final double cellF = 64.0;
        double fx = Math.floor(x / cellF), fz = Math.floor(z / cellF);
        int gx = (int) fx, gz = (int) fz;
        double tx = (x - fx * cellF) / cellF, tz = (z - fz * cellF) / cellF;
        double v00 = inlandAt64(st, gx, gz) ? 0.0 : 1.0;
        double v10 = inlandAt64(st, gx + 1, gz) ? 0.0 : 1.0;
        double v01 = inlandAt64(st, gx, gz + 1) ? 0.0 : 1.0;
        double v11 = inlandAt64(st, gx + 1, gz + 1) ? 0.0 : 1.0;
        double a = v00 + (v10 - v00) * tx;
        double b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    /** 512 格宏观尺度开阔海平滑权重（仅用于区分临海封闭洼地与深陆盆地，不压制近岸凹陷抬升）。 */
    public static double coarseOpenSeaFade(double x, double z) {
        State st = HydroState.state();
        double mx = x - Math.floor(x / 512.0) * 512.0;
        double mz = z - Math.floor(z / 512.0) * 512.0;
        if (mx >= 64.0 && mx <= 448.0 && mz >= 64.0 && mz <= 448.0) {
            return inlandSeaCoarse(st, x, z) ? 0.0 : 1.0;
        }
        final double cellF = 64.0;
        double fx = Math.floor(x / cellF), fz = Math.floor(z / cellF);
        double tx = (x - fx * cellF) / cellF, tz = (z - fz * cellF) / cellF;
        double x0 = fx * cellF + 0.5, x1 = (fx + 1.0) * cellF + 0.5;
        double z0 = fz * cellF + 0.5, z1 = (fz + 1.0) * cellF + 0.5;
        double v00 = inlandSeaCoarse(st, x0, z0) ? 0.0 : 1.0;
        double v10 = inlandSeaCoarse(st, x1, z0) ? 0.0 : 1.0;
        double v01 = inlandSeaCoarse(st, x0, z1) ? 0.0 : 1.0;
        double v11 = inlandSeaCoarse(st, x1, z1) ? 0.0 : 1.0;
        double a = v00 + (v10 - v00) * tx;
        double b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    static final InlandBasinState INLAND_NONE_STATE =
        new InlandBasinState(INLAND_NONE, SEA, SEA, SEA, Long.MIN_VALUE, 0.0, null);

    static final java.util.concurrent.atomic.AtomicLong INLAND_MASK_BUILDS = new java.util.concurrent.atomic.AtomicLong();

    static final java.util.concurrent.atomic.AtomicLong INLAND_MASK_NANOS = new java.util.concurrent.atomic.AtomicLong();

    static final java.util.concurrent.atomic.AtomicInteger INLAND_MASK_MAX_NODES = new java.util.concurrent.atomic.AtomicInteger();

    static final java.util.concurrent.atomic.AtomicInteger INLAND_MASK_MAX_STEP = new java.util.concurrent.atomic.AtomicInteger();

    static final java.util.concurrent.atomic.AtomicLong INLAND_MASK_MAX_SINGLE_NANOS = new java.util.concurrent.atomic.AtomicLong();

    /** 0.5.0 诊断接口：读取或重置内陆盆地 Flood-Fill 掩码构造开销 {builds, totalNs, maxNodes, maxStep, maxSingleNs}。 */
    public static long[] inlandMaskTelemetrySnapshot(boolean reset) {
        if (reset) {
            return new long[]{
                INLAND_MASK_BUILDS.getAndSet(0L),
                INLAND_MASK_NANOS.getAndSet(0L),
                INLAND_MASK_MAX_NODES.getAndSet(0),
                INLAND_MASK_MAX_STEP.getAndSet(0),
                INLAND_MASK_MAX_SINGLE_NANOS.getAndSet(0L)
            };
        }
        return new long[]{
            INLAND_MASK_BUILDS.get(),
            INLAND_MASK_NANOS.get(),
            INLAND_MASK_MAX_NODES.get(),
            INLAND_MASK_MAX_STEP.get(),
            INLAND_MASK_MAX_SINGLE_NANOS.get()
        };
    }

    static double[] basinGridGeometry(int[][] cells) {
        int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE;
        int minCz = Integer.MAX_VALUE, maxCz = Integer.MIN_VALUE;
        for (int[] c : cells) {
            if (c[0] < minCx) minCx = c[0];
            if (c[0] > maxCx) maxCx = c[0];
            if (c[1] < minCz) minCz = c[1];
            if (c[1] > maxCz) maxCz = c[1];
        }
        double minX = minCx * (double) CELL - 2.0 * CELL;
        double maxX = (maxCx + 1) * (double) CELL + 2.0 * CELL;
        double minZ = minCz * (double) CELL - 2.0 * CELL;
        double maxZ = (maxCz + 1) * (double) CELL + 2.0 * CELL;
        int step = 32;
        int nx = (int) ((maxX - minX) / step) + 1;
        int nz = (int) ((maxZ - minZ) / step) + 1;
        while ((long) nx * nz > 16_384L && step < 256) {
            step <<= 1;
            nx = (int) ((maxX - minX) / step) + 1;
            nz = (int) ((maxZ - minZ) / step) + 1;
        }
        return new double[]{minX, minZ, step, nx, nz};
    }

    /** 2D Priority-Flood spill sill across preHydroHeight grid matching InlandBasinMask resolution (exact lazy outward minimax Dijkstra capped at capLimit). */
    static double computeBasinRimSill(int[][] cells, double capLimit) {
        return computeBasinRimSill(cells, capLimit, null);
    }

    static double computeBasinRimSill(int[][] cells, double capLimit, int[] seedOut) {
        double[] geom = basinGridGeometry(cells);
        double minX = geom[0], minZ = geom[1];
        int step = (int) geom[2], nx = (int) geom[3], nz = (int) geom[4];
        int total = nx * nz;
        double[] h = new double[total];
        java.util.Arrays.fill(h, Double.NaN);

        int bestSubIdx = -1, bestAnyIdx = -1;
        double bestSubH = Double.POSITIVE_INFINITY, bestAnyH = Double.POSITIVE_INFINITY;
        for (int[] c : cells) {
            int i0 = Math.max(1, (int) Math.ceil((c[0] * (double) CELL - minX) / step));
            int i1 = Math.min(nx - 2, (int) Math.floor(((c[0] + 1) * (double) CELL - minX) / step));
            int j0 = Math.max(1, (int) Math.ceil((c[1] * (double) CELL - minZ) / step));
            int j1 = Math.min(nz - 2, (int) Math.floor(((c[1] + 1) * (double) CELL - minZ) / step));
            for (int j = j0; j <= j1; j++) {
                double wz = minZ + (double) j * step;
                int row = j * nx;
                for (int i = i0; i <= i1; i++) {
                    int idx = row + i;
                    double wx = minX + (double) i * step;
                    double hi = h[idx];
                    if (Double.isNaN(hi)) {
                        hi = HydroState.preHydroHeight(wx, wz);
                        h[idx] = hi;
                    }
                    if (hi < SEA && isOpenOceanAt(wx, wz)) continue;
                    if (hi < bestAnyH || (hi == bestAnyH && (bestAnyIdx < 0 || idx < bestAnyIdx))) {
                        bestAnyH = hi;
                        bestAnyIdx = idx;
                    }
                    if (hi < SEA && (hi < bestSubH || (hi == bestSubH && (bestSubIdx < 0 || idx < bestSubIdx)))) {
                        bestSubH = hi;
                        bestSubIdx = idx;
                    }
                }
            }
        }
        int chosen = bestSubIdx >= 0 ? bestSubIdx : bestAnyIdx;
        if (seedOut != null) seedOut[0] = chosen;
        if (chosen < 0) return SEA;

        boolean[] closed = new boolean[total];
        IntMinHeap heap = new IntMinHeap(Math.min(total, 1024));
        closed[chosen] = true;
        heap.push(chosen, h[chosen]);

        while (!heap.isEmpty()) {
            int u = heap.popIndex();
            double topSpill = heap.lastPoppedKey();
            if (topSpill >= capLimit) return capLimit;
            int ui = u % nx, uj = u / nx;
            boolean border = (ui == 0 || ui == nx - 1 || uj == 0 || uj == nz - 1);
            if (border || (h[u] < SEA && isOpenOceanAt(minX + (double) ui * step, minZ + (double) uj * step))) {
                return topSpill;
            }
            for (int[] d : CARDINAL4) {
                int vi = ui + d[0], vj = uj + d[1];
                if (vi < 0 || vi >= nx || vj < 0 || vj >= nz) continue;
                int v = vj * nx + vi;
                if (closed[v]) continue;
                closed[v] = true;
                double hv = h[v];
                if (Double.isNaN(hv)) {
                    hv = HydroState.preHydroHeight(minX + (double) vi * step, minZ + (double) vj * step);
                    h[v] = hv;
                }
                heap.push(v, Math.max(topSpill, hv));
            }
        }
        return SEA;
    }

    static InlandBasinMask buildInlandBasinMask(State st, InlandBasinState ibs) {
        long t0 = System.nanoTime();
        int[][] cells = ibs.compCells;
        double[] geom = basinGridGeometry(cells);
        double minX = geom[0], minZ = geom[1];
        int step = (int) geom[2], nx = (int) geom[3], nz = (int) geom[4];
        double fillThresh = ibs.kind == INLAND_HIGH_OVERFLOW ? ibs.eqLevel : SEA;
        int total = nx * nz;
        byte[] mark = new byte[total];
        int[] queue = new int[Math.min(total, 1024)];
        int sampled = 0;

        int seedIdx = ibs.rimSeedIdx;
        if (seedIdx >= 0 && seedIdx < total) {
            int si = seedIdx % nx, sj = seedIdx / nx;
            double sx = minX + (double) si * step;
            double sz = minZ + (double) sj * step;
            sampled++;
            double sh = HydroState.preHydroHeight(sx, sz);
            if (sh >= fillThresh || (sh < SEA && isOpenOceanAt(sx, sz))) {
                seedIdx = -1;
            }
        } else {
            seedIdx = -1;
        }
        boolean scanned = false;
        if (seedIdx < 0) {
            scanned = true;
            double bestH = Double.POSITIVE_INFINITY;
            for (int[] c : cells) {
                int i0 = Math.max(0, (int) Math.ceil((c[0] * (double) CELL - minX) / step));
                int i1 = Math.min(nx - 1, (int) Math.floor(((c[0] + 1) * (double) CELL - minX) / step));
                int j0 = Math.max(0, (int) Math.ceil((c[1] * (double) CELL - minZ) / step));
                int j1 = Math.min(nz - 1, (int) Math.floor(((c[1] + 1) * (double) CELL - minZ) / step));
                for (int sj = j0; sj <= j1; sj++) {
                    double wz = minZ + (double) sj * step;
                    int row = sj * nx;
                    for (int si = i0; si <= i1; si++) {
                        int sIdx = row + si;
                        if (mark[sIdx] != 0) continue;
                        double wx = minX + (double) si * step;
                        sampled++;
                        double h = HydroState.preHydroHeight(wx, wz);
                        if (h >= fillThresh || (h < SEA && isOpenOceanAt(wx, wz))) {
                            mark[sIdx] = 1;
                            continue;
                        }
                        mark[sIdx] = 3; // 已验非海有效洼地候选（单种子 BFS 命中时免重复采样）
                        if (h < bestH || (h == bestH && (seedIdx < 0 || sIdx < seedIdx))) {
                            bestH = h;
                            seedIdx = sIdx;
                        }
                    }
                }
            }
        }

        if (seedIdx >= 0) {
            int si = seedIdx % nx, sj = seedIdx / nx;
            boolean touchedBorder = (si == 0 || si == nx - 1 || sj == 0 || sj == nz - 1);
            mark[seedIdx] = 2;
            int qh = 0, qt = 0;
            queue[qt++] = seedIdx;
            while (qh < qt) {
                int u = queue[qh++];
                int ui = u % nx, uj = u / nx;
                if (ui == 0 || ui == nx - 1 || uj == 0 || uj == nz - 1) touchedBorder = true;
                for (int[] d : CARDINAL4) {
                    int vi = ui + d[0], vj = uj + d[1];
                    if (vi < 0 || vi >= nx || vj < 0 || vj >= nz) continue;
                    int v = vj * nx + vi;
                    byte mv = mark[v];
                    if (mv == 1 || mv == 2) continue;
                    if (mv == 0) {
                        double vx = minX + (double) vi * step;
                        double vz = minZ + (double) vj * step;
                        sampled++;
                        double vh = HydroState.preHydroHeight(vx, vz);
                        if (vh >= fillThresh || (vh < SEA && isOpenOceanAt(vx, vz))) {
                            mark[v] = 1;
                            continue;
                        }
                    }
                    mark[v] = 2;
                    if (qt == queue.length) {
                        queue = java.util.Arrays.copyOf(queue, Math.min(total, queue.length * 2));
                    }
                    queue[qt++] = v;
                }
            }
            if (fillThresh > SEA && touchedBorder) {
                for (int qi = 0; qi < qt; qi++) {
                    mark[queue[qi]] = 1;
                }
            }
        }
        if (scanned) {
            for (int i = 0; i < total; i++) {
                if (mark[i] == 3) mark[i] = 0;
            }
        }
        long dt = System.nanoTime() - t0;
        INLAND_MASK_BUILDS.incrementAndGet();
        INLAND_MASK_NANOS.addAndGet(dt);
        INLAND_MASK_MAX_NODES.accumulateAndGet(sampled, Math::max);
        INLAND_MASK_MAX_STEP.accumulateAndGet(step, Math::max);
        INLAND_MASK_MAX_SINGLE_NANOS.accumulateAndGet(dt, Math::max);
        return new InlandBasinMask(minX, minZ, minX + (nx - 1) * (double) step, minZ + (nz - 1) * (double) step, fillThresh, step, nx, nz, mark);
    }

    /**
     * 0.5.0 &lt;63 闭合盆地 Budyko 三态求解（P6 序无关、P8 单遍无环）：
     * 根据盆地直降降雨 + 边界汇入常流流量与蒸发平衡比 Q_in / E_basin 分化为：
     * ① 干盆（ratio &lt; 0.25）；② 低于海平面的盐湖/内陆湖（0.25..1.0）；③ 正水平衡溢流湖（ratio &gt;= 1.0）。
     */
    static InlandBasinState inlandBasinState(State st, int cx, int cz) {
        if (isRawAtLeastSea(st, cx, cz)) return INLAND_NONE_STATE;
        long k = HydroState.key(cx, cz);
        InlandBasinState cached = st.inlandBasins.get(k);
        if (cached != null) return cached;
        if (!isRawEnclosed(st, cx, cz) || !analyzeBasinBreach(st, cx, cz).isEmpty()) {
            if (st.inlandBasins.size() > CACHE_MAX) st.inlandBasins.clear();
            st.inlandBasins.put(k, INLAND_NONE_STATE);
            return INLAND_NONE_STATE;
        }
        java.util.List<int[]> comp = new java.util.ArrayList<>();
        java.util.Set<Long> seaVis = new java.util.HashSet<>();
        java.util.Set<Long> landVis = new java.util.HashSet<>();
        java.util.List<int[]> perimLand = new java.util.ArrayList<>();
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{cx, cz});
        seaVis.add(HydroState.rawKey(cx, cz));
        int popped = 0;
        boolean enclosed = true;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            if (++popped >= INLAND_MAX) { enclosed = false; break; }
            comp.add(p);
            for (int[] d : CARDINAL4) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long nrk = HydroState.rawKey(nx, nz);
                if (isRawAtLeastSea(st, nx, nz)) continue;
                if (!seaVis.add(nrk)) continue;
                q.add(new int[]{nx, nz});
            }
        }
        if (!enclosed || comp.isEmpty()) {
            if (st.inlandBasins.size() > CACHE_MAX) st.inlandBasins.clear();
            for (int[] c : comp) st.inlandBasins.put(HydroState.key(c[0], c[1]), INLAND_NONE_STATE);
            st.inlandBasins.put(k, INLAND_NONE_STATE);
            return INLAND_NONE_STATE;
        }
        for (int[] p : comp) {
            for (int[] d : NEIGHBORS) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long nrk = HydroState.rawKey(nx, nz);
                if (isRawAtLeastSea(st, nx, nz) && landVis.add(nrk)) {
                    perimLand.add(new int[]{nx, nz});
                }
            }
        }
        comp.sort((a, b) -> Long.compare(HydroState.rawKey(a[0], a[1]), HydroState.rawKey(b[0], b[1])));
        perimLand.sort((a, b) -> Long.compare(HydroState.rawKey(a[0], a[1]), HydroState.rawKey(b[0], b[1])));
        int[][] compArr = new int[comp.size()][2];
        for (int i = 0; i < comp.size(); i++) {
            compArr[i][0] = comp.get(i)[0];
            compArr[i][1] = comp.get(i)[1];
        }
        double bedMin = Double.POSITIVE_INFINITY;
        double qDirect = 0.0, dETot = 0.0;
        int compN = comp.size();
        double[] rhArr = new double[compN];
        double[] deArr = new double[compN];
        long[] keyArr = new long[compN];
        double[] wb = HydroState.cmemo(st).wbOut;
        for (int i = 0; i < compN; i++) {
            int[] b = comp.get(i);
            double rh = rawHeight(st, b[0], b[1]);
            if (rh < bedMin) bedMin = rh;
            double hSample = Math.min(SEA, 0.5 * (rh + SEA));
            MacroClimate.waterBalanceMmInto(HydroState.cellCenter(b[0]), HydroState.cellCenter(b[1]), hSample, wb);
            double qLand = (wb[2] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
            double eLand = Math.max(0.0, ((wb[0] - wb[2]) / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT);
            double eOpen = (MacroClimate.PAN_EVAP_K * wb[1] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
            double dEi = Math.max(1e-6, eOpen - eLand);
            qDirect += qLand;
            dETot += dEi;
            rhArr[i] = rh;
            deArr[i] = dEi;
            keyArr[i] = HydroState.rawKey(b[0], b[1]);
        }
        double pSumCheck = 0.0;
        for (int[] b : comp) pSumCheck += HydroSolver.precip(st, b[0], b[1]);
        double pMean = pSumCheck / Math.max(1, compN);
        double basinArid = HydroState.sstep01((ENDORHEIC_P - pMean) / 0.06);
        bedMin = Math.min(SEA - 1.0, bedMin);
        double saddleH = Double.POSITIVE_INFINITY;
        long spillKey = Long.MIN_VALUE;
        double qExo = 0.0;
        for (int[] lp : perimLand) {
            double lh = height(st, lp[0], lp[1]);
            long lrk = HydroState.rawKey(lp[0], lp[1]);
            if (lh < saddleH - 1e-9 || (Math.abs(lh - saddleH) <= 1e-9 && (spillKey == Long.MIN_VALUE || lrk < spillKey))) {
                saddleH = lh;
                spillKey = lrk;
            }
            int d = HydroSolver.d8(st, lp[0], lp[1], lh);
            if (d >= 0) {
                int tx = lp[0] + NEIGHBORS[d][0], tz = lp[1] + NEIGHBORS[d][1];
                if (seaVis.contains(HydroState.rawKey(tx, tz))) {
                    double qCell = Math.max(0.0, HydroSolver.flow(st, lp[0], lp[1]));
                    double chTrans = qCell > WASH_Q ? HydroState.sstep01((qCell - WASH_Q) / (RIVER_Q - WASH_Q)) : 0.0;
                    double deliver = 1.0 - basinArid * (1.0 - chTrans);
                    qExo += qCell * deliver;
                }
            }
        }
        if (!Double.isFinite(saddleH)) saddleH = SEA;
        double qTot = qDirect + qExo;
        double ratio = qTot / Math.max(1e-6, dETot);
        InlandBasinState res;
        if (qTot >= dETot) {
            if (saddleH > SEA + 0.5) {
                double highCap = SEA + Math.min(14.0, 2.0 + 4.0 * Math.log1p(Math.max(0.0, ratio - 1.0)));
                int[] seedOut = new int[]{-1};
                double fineRimSaddle = computeBasinRimSill(compArr, highCap + 0.5, seedOut);
                if (fineRimSaddle > SEA + 1.5) {
                    double highTarget = Math.min(fineRimSaddle - 0.5, highCap);
                    double eqHigh = Math.max(SEA + 0.5, highTarget);
                    res = new InlandBasinState(INLAND_HIGH_OVERFLOW, eqHigh, bedMin, saddleH, spillKey, Math.max(0.0, qTot - dETot), compArr, seedOut[0]);
                } else {
                    res = new InlandBasinState(INLAND_SUB_SEA_LAKE, SEA, bedMin, saddleH, Long.MIN_VALUE, 0.0, compArr, seedOut[0]);
                }
            } else {
                res = new InlandBasinState(INLAND_SUB_SEA_LAKE, SEA, bedMin, saddleH, Long.MIN_VALUE, 0.0, compArr);
            }
        } else {
            Integer[] order = new Integer[compN];
            for (int i = 0; i < compN; i++) order[i] = i;
            java.util.Arrays.sort(order, (ia, ib) -> {
                int cmp = Double.compare(rhArr[ia], rhArr[ib]);
                return cmp != 0 ? cmp : Long.compare(keyArr[ia], keyArr[ib]);
            });
            double cumDE = 0.0;
            int eqIdx = compN - 1;
            for (int kIdx = 0; kIdx < compN; kIdx++) {
                int idx = order[kIdx];
                if (cumDE + deArr[idx] >= qTot) {
                    eqIdx = kIdx;
                    break;
                }
                cumDE += deArr[idx];
            }
            int cellI = order[eqIdx];
            double zLo = rhArr[cellI];
            double zHi = (eqIdx + 1 < compN) ? Math.max(zLo, rhArr[order[eqIdx + 1]]) : Math.max(zLo, SEA);
            double locF = Math.max(0.0, Math.min(1.0, (qTot - cumDE) / Math.max(1e-9, deArr[cellI])));
            double eqSub = zLo + locF * (zHi - zLo);
            double depthSpan = Math.max(1.0, SEA - bedMin);
            if (ratio < 0.08 || (eqSub - bedMin) < 2.0) {
                double eqDry = Math.max(bedMin, SEA - 24.0);
                res = new InlandBasinState(INLAND_DRY_DEPRESSION, eqDry, bedMin, saddleH, Long.MIN_VALUE, 0.0, compArr);
            } else {
                double eqClamped = Math.min(SEA - 0.5,
                    Math.max(bedMin + Math.min(2.5, 0.5 * depthSpan), eqSub));
                res = new InlandBasinState(INLAND_SUB_SEA_LAKE, eqClamped, bedMin, saddleH, Long.MIN_VALUE, 0.0, compArr);
            }
        }
        if (st.inlandBasins.size() > CACHE_MAX) st.inlandBasins.clear();
        for (int[] c : comp) st.inlandBasins.put(HydroState.key(c[0], c[1]), res);
        return res;
    }

    static boolean hasEnclosedBasinNear(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Boolean cached = st.enclosedNear.get(k);
        if (cached != null) return cached;
        boolean found = false;
        for (int dz = -2; dz <= 2 && !found; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int nx = cx + dx, nz = cz + dz;
                if (!isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                    found = true;
                    break;
                }
            }
        }
        if (st.enclosedNear.size() > CACHE_MAX) st.enclosedNear.clear();
        Boolean prev = st.enclosedNear.putIfAbsent(k, found);
        return prev != null ? prev : found;
    }

    static final InlandBasinState[] NO_WET_INLAND = new InlandBasinState[0];

    /** 5×5 粗格邻域内全部湿润内陆盆地（高溢流湖 + 海下湖）去重列表（与 32m 掩膜 ±2 粗格外扩范围精确对齐，O(1) 缓存）。 */
    static InlandBasinState[] wetInlandBasinsNear(State st, int cx, int cz) {
        if (!hasEnclosedBasinNear(st, cx, cz)) return NO_WET_INLAND;
        long k = HydroState.key(cx, cz);
        InlandBasinState[] cached = st.wetInlandNear.get(k);
        if (cached != null) return cached;
        java.util.ArrayList<InlandBasinState> found = null;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int nx = cx + dx, nz = cz + dz;
                if (!isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                    InlandBasinState s = inlandBasinState(st, nx, nz);
                    if ((s.kind() != INLAND_HIGH_OVERFLOW && s.kind() != INLAND_SUB_SEA_LAKE)
                            || !Double.isFinite(s.eqLevel())) {
                        continue;
                    }
                    boolean dup = false;
                    if (found != null) {
                        for (int i = 0; i < found.size(); i++) {
                            if (found.get(i) == s) { dup = true; break; }
                        }
                    }
                    if (!dup) {
                        if (found == null) found = new java.util.ArrayList<>(2);
                        found.add(s);
                    }
                }
            }
        }
        InlandBasinState[] res = found == null ? NO_WET_INLAND : found.toArray(NO_WET_INLAND);
        if (st.wetInlandNear.size() > CACHE_MAX) st.wetInlandNear.clear();
        InlandBasinState[] prev = st.wetInlandNear.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    /** 0.5.0 极速区块级门控：判断 [x0..x0+15]×[z0..z0+15] 区块近旁是否存在 &lt;63 闭合盆地候选（绝大多数区块 1 次查表早退）。 */
    public static boolean chunkMayHaveSubSeaBasin(int x0, int z0) {
        State st = HydroState.state();
        int c0x = HydroState.cellX(x0), c0z = HydroState.cellZ(z0);
        if (hasEnclosedBasinNear(st, c0x, c0z)) return true;
        int c1x = HydroState.cellX(x0 + 15), c1z = HydroState.cellZ(z0 + 15);
        if (c1x != c0x && hasEnclosedBasinNear(st, c1x, c0z)) return true;
        if (c1z != c0z && hasEnclosedBasinNear(st, c0x, c1z)) return true;
        if (c1x != c0x && c1z != c0z && hasEnclosedBasinNear(st, c1x, c1z)) return true;
        if (MacroClimate.smoothedHeight(x0 + 8.0, z0 + 8.0) > 85.0) return false;
        byte s32 = sea32StateAt(st, x0 + 8.0, z0 + 8.0);
        return s32 == 1 || s32 == 3;
    }

    private static InlandBasinState resolveSmallEnclosedSubSea(State st, double x, double z) {
        byte s32 = sea32StateAt(st, x, z);
        if (s32 == 2) return INLAND_NONE_STATE;
        if (s32 == 1) return ENCLOSED_HUMID_LAKE_STATE;
        if (s32 == 3) return ENCLOSED_DRY_PIT_STATE;
        return inlandSea(x, z) ? ENCLOSED_DRY_PIT_STATE : INLAND_NONE_STATE;
    }

    static InlandBasinState resolveInlandBasinForBed(State st, double x, double z, double hBed) {
        if (hBed >= SEA + 15.0) return INLAND_NONE_STATE;
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        boolean hasNear = hasEnclosedBasinNear(st, cx, cz);
        if (hBed < SEA) {
            if (isOpenOceanAt(x, z)) return INLAND_NONE_STATE;
            if (!hasNear) return resolveSmallEnclosedSubSea(st, x, z);
            if (!isRawAtLeastSea(st, cx, cz)) {
                InlandBasinState s = inlandBasinState(st, cx, cz);
                if (s.kind() != INLAND_NONE && s.contains(st, x, z)) {
                    return s;
                }
            }
            InlandBasinState best = INLAND_NONE_STATE;
            double bestD2 = Double.POSITIVE_INFINITY;
            long bestRk = Long.MAX_VALUE;
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = cx + dx, nz = cz + dz;
                    if (!isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                        InlandBasinState s = inlandBasinState(st, nx, nz);
                        if (s.kind() == INLAND_NONE || !s.contains(st, x, z)) continue;
                        double cnx = HydroState.cellCenter(nx), cnz = HydroState.cellCenter(nz);
                        double d2 = (x - cnx) * (x - cnx) + (z - cnz) * (z - cnz);
                        long rk = HydroState.rawKey(nx, nz);
                        if (d2 < bestD2 - 1e-6 || (Math.abs(d2 - bestD2) <= 1e-6 && rk < bestRk)) {
                            bestD2 = d2;
                            bestRk = rk;
                            best = s;
                        }
                    }
                }
            }
            if (best.kind() != INLAND_NONE) return best;
            // 若前水文原地面 >= SEA 而水文/侵蚀将闭合盆地边缘槽床下刻到 SEA 以下，仅回退非高溢流的闭合内陆盆以免误灌外海
            if (HydroState.preHydroHeight(x, z) >= SEA) {
                if (!isRawAtLeastSea(st, cx, cz)) {
                    InlandBasinState s = inlandBasinState(st, cx, cz);
                    if (s.kind() == INLAND_DRY_DEPRESSION || s.kind() == INLAND_SUB_SEA_LAKE) {
                        return s;
                    }
                }
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = cx + dx, nz = cz + dz;
                        if (!isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                            InlandBasinState s = inlandBasinState(st, nx, nz);
                            if (s.kind() == INLAND_DRY_DEPRESSION || s.kind() == INLAND_SUB_SEA_LAKE) {
                                double cnx = HydroState.cellCenter(nx), cnz = HydroState.cellCenter(nz);
                                double d2 = (x - cnx) * (x - cnx) + (z - cnz) * (z - cnz);
                                long rk = HydroState.rawKey(nx, nz);
                                if (d2 < bestD2 - 1e-6 || (Math.abs(d2 - bestD2) <= 1e-6 && rk < bestRk)) {
                                    bestD2 = d2;
                                    bestRk = rk;
                                    best = s;
                                }
                            }
                        }
                    }
                }
            }
            if (best.kind() != INLAND_NONE) return best;
            return resolveSmallEnclosedSubSea(st, x, z);
        }
        if (!hasNear) return INLAND_NONE_STATE;
        if (!isRawAtLeastSea(st, cx, cz)) {
            InlandBasinState s = inlandBasinState(st, cx, cz);
            if (s.kind() == INLAND_HIGH_OVERFLOW && hBed < s.eqLevel() && s.contains(st, x, z)) {
                return s;
            }
        }
        InlandBasinState best = INLAND_NONE_STATE;
        double bestD2 = Double.POSITIVE_INFINITY;
        long bestRk = Long.MAX_VALUE;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = cx + dx, nz = cz + dz;
                if (!isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                    InlandBasinState s = inlandBasinState(st, nx, nz);
                    if (s.kind() == INLAND_HIGH_OVERFLOW && hBed < s.eqLevel() && s.contains(st, x, z)) {
                        double cnx = HydroState.cellCenter(nx), cnz = HydroState.cellCenter(nz);
                        double d2 = (x - cnx) * (x - cnx) + (z - cnz) * (z - cnz);
                        long rk = HydroState.rawKey(nx, nz);
                        if (d2 < bestD2 - 1e-6 || (Math.abs(d2 - bestD2) <= 1e-6 && rk < bestRk)) {
                            bestD2 = d2;
                            bestRk = rk;
                            best = s;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** 0.5.0 基于已知地面高程 {@code hBed} 的零分配 &lt;63 盆地三态与平衡水位查询。 */
    public static int inlandBasinInfoForBed(double x, double z, double hBed, double[] eqOut) {
        InlandBasinState s = resolveInlandBasinForBed(HydroState.state(), x, z, hBed);
        if (eqOut != null) eqOut[0] = s.eqLevel();
        return s.kind();
    }

    static InlandBasinState resolveInlandBasinAt(State st, double x, double z) {
        return resolveInlandBasinForBed(st, x, z, HydroState.preHydroHeight(x, z));
    }

    /** 0.5.0 离线诊断/测试读取粗格所在 &lt;63 盆地三态与平衡水位。 */
    static double[] inlandBasinCellForTest(State st, int cx, int cz) {
        InlandBasinState s = inlandBasinState(st, cx, cz);
        return new double[]{s.kind(), s.eqLevel()};
    }

    /** 0.5.0 查询某世界坐标所属 &lt;63 内陆盆地三态：0=非内陆盆/外海，1=海下咸水湖，2=干涸内陆盆，3=高溢流内陆湖。 */
    public static int inlandBasinKind(double x, double z) {
        return resolveInlandBasinAt(HydroState.state(), x, z).kind();
    }

    /** 0.5.0 查询某世界坐标 &lt;63 内陆盆地的平衡水面高程（无地表水或干盆返回 NaN）。 */
    public static double inlandBasinWaterLevel(double x, double z) {
        InlandBasinState s = resolveInlandBasinAt(HydroState.state(), x, z);
        return (s.kind() == INLAND_SUB_SEA_LAKE || s.kind() == INLAND_HIGH_OVERFLOW) ? s.eqLevel() : Double.NaN;
    }

    /** 与 {@link #inlandBasinState} 同源判定闭合内陆海/湖盆是否受保护免于浅洼抬升（P6 顺序无关整组分缓存）。 */
    static boolean isWetInlandBasinCell(State st, int cx, int cz) {
        if (isRawAtLeastSea(st, cx, cz)) return false;
        long k = HydroState.key(cx, cz);
        Boolean cached = st.inlandBasinWet.get(k);
        if (cached != null) return cached;
        if (!isRawEnclosed(st, cx, cz)) {
            if (st.inlandBasinWet.size() > CACHE_MAX) st.inlandBasinWet.clear();
            st.inlandBasinWet.put(k, Boolean.FALSE);
            return false;
        }
        InlandBasinState ibs = inlandBasinState(st, cx, cz);
        boolean wet = ibs.kind() == INLAND_SUB_SEA_LAKE
            || ibs.kind() == INLAND_HIGH_OVERFLOW
            || (ibs.kind() == INLAND_DRY_DEPRESSION && ibs.bedMin() < SEA - 12.0);
        if (st.inlandBasinWet.size() > CACHE_MAX) st.inlandBasinWet.clear();
        Boolean val = wet;
        st.inlandBasinWet.put(k, val);
        return wet;
    }

    /** 若本格或低矮近岸格 3×3 邻域存在湿润/大河补给内陆湖盆，视同受保护内流湖边，防止跨 512 格界被浅洼抬升剪断。 */
    static boolean isWetInlandBasinNear(State st, int cx, int cz) {
        if (isWetInlandBasinCell(st, cx, cz)) return true;
        if (rawHeight(st, cx, cz) < SEA + 14.0) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if ((dx != 0 || dz != 0) && isWetInlandBasinCell(st, cx + dx, cz + dz)) return true;
                }
            }
        }
        return false;
    }

    /** 内陆盆地可抬升权重：湿润或有大河补给的闭合内流湖盆地保持 0（保护完整内陆湖），干旱无补给浅构造洼地为 1（允许顺滑抬平）。 */
    public static double inlandBasinProtectFade(double x, double z) {
        State st = HydroState.state();
        double mx = x - Math.floor(x / 512.0) * 512.0;
        double mz = z - Math.floor(z / 512.0) * 512.0;
        if (mx >= 64.0 && mx <= 448.0 && mz >= 64.0 && mz <= 448.0) {
            return isWetInlandBasinNear(st, HydroState.cellX(x), HydroState.cellZ(z)) ? 0.0 : 1.0;
        }
        final double cellF = 64.0;
        double fx = Math.floor(x / cellF), fz = Math.floor(z / cellF);
        double tx = (x - fx * cellF) / cellF, tz = (z - fz * cellF) / cellF;
        double x0 = fx * cellF + 0.5, x1 = (fx + 1.0) * cellF + 0.5;
        double z0 = fz * cellF + 0.5, z1 = (fz + 1.0) * cellF + 0.5;
        double v00 = isWetInlandBasinNear(st, HydroState.cellX(x0), HydroState.cellZ(z0)) ? 0.0 : 1.0;
        double v10 = isWetInlandBasinNear(st, HydroState.cellX(x1), HydroState.cellZ(z0)) ? 0.0 : 1.0;
        double v01 = isWetInlandBasinNear(st, HydroState.cellX(x0), HydroState.cellZ(z1)) ? 0.0 : 1.0;
        double v11 = isWetInlandBasinNear(st, HydroState.cellX(x1), HydroState.cellZ(z1)) ? 0.0 : 1.0;
        double a = v00 + (v10 - v00) * tx;
        double b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    static boolean seaEnclosed(State st, int cx, int cz) {
        Boolean c = st.inland.get(HydroState.key(cx, cz));
        if (c != null) return c;
        java.util.List<long[]> enqueued = new java.util.ArrayList<>();
        java.util.Set<Long> vis = new java.util.HashSet<>();
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{cx, cz});
        enqueued.add(new long[]{cx, cz});
        vis.add(HydroState.rawKey(cx, cz));
        int popped = 0;
        boolean enclosed = true;
        outer:
        while (!q.isEmpty()) {
            int[] p = q.poll();
            if (++popped >= INLAND_MAX) { enclosed = false; break; }
            for (int[] d : CARDINAL4) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long rnk = HydroState.rawKey(nx, nz);
                if (!vis.add(rnk)) continue;
                Boolean nb = st.inland.get(HydroState.key(nx, nz));
                if (nb != null) { enclosed = nb; break outer; }
                if (height(st, nx, nz) >= SEA) continue;
                q.add(new int[]{nx, nz});
                enqueued.add(new long[]{nx, nz});
            }
        }
        if (st.inland.size() > CACHE_MAX) st.inland.clear();
        Boolean val = enclosed;
        for (long[] e : enqueued) st.inland.put(HydroState.key((int) e[0], (int) e[1]), val);
        return enclosed;
    }

    /** 未做闭合海鞍部微切的原始粗格高程（纯函数，缓存于 st.rawH）。 */
    static double rawHeight(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Double cached = st.rawH.get(k);
        if (cached != null) return cached;
        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
        double sm = MacroClimate.smoothedHeight(ccx, ccz);
        // 统一走廊鞍部高程：取格心与四侧翼（±170 格）5 点中位数——整座山脊/高原仍阻水，孤立陡峰或火山锥边缘不再整格筑坝
        // 当 5 点中已有 ≥3 点不超过 PEAK_FLOOR 时中位数必 ≤ PEAK_FLOOR（恒等于 sm），免算其余点位（位一致）
        double r;
        if (sm < 20.0 || MacroClimate.maxCellHeight2x2(cx << 1, cz << 1) < 105.0) {
            r = sm;
        } else {
            double h0 = MacroTerrain.heightMacro(ccx, ccz);
            double h1 = MacroTerrain.heightMacro(ccx + 170, ccz);
            double h2 = MacroTerrain.heightMacro(ccx - 170, ccz);
            int hi = (h0 > PEAK_FLOOR ? 1 : 0) + (h1 > PEAK_FLOOR ? 1 : 0) + (h2 > PEAK_FLOOR ? 1 : 0);
            if (hi == 0) {
                r = sm;
            } else {
                double h3 = MacroTerrain.heightMacro(ccx, ccz + 170);
                if (hi == 1 && h3 <= PEAK_FLOOR) {
                    r = sm;
                } else {
                    double h4 = MacroTerrain.heightMacro(ccx, ccz - 170);
                    double passRaw = HydroSolver.median5(h0, h1, h2, h3, h4);
                    r = passRaw > PEAK_FLOOR ? Math.max(sm, passRaw - PEAK_KEEP) : sm;
                }
            }
        }
        r = MacroTerrain.rawVolcanoPeakHeight(ccx, ccz, r, sm);
        if (r > 63.5) {
            double hd = com.wegener.terrain.Relief.preHydroMacroCellDenudation(ccx, ccz, r);
            if (hd < 0.0) r = Math.max(SEA + 1.2, r + hd);
        }
        if (st.rawH.size() > CACHE_MAX) st.rawH.clear();
        st.rawH.put(k, r);
        return r;
    }

    /** 512m 粗格平滑均值是否 ≥ 海平面 SEA (63.0)：供 <63 闭合内陆盆地/鞍部破口系统使用（粗格均值 ∈ (62,63) 内仍常含 ≤62 真淹没湖底，不可收窄至 WET_SEA）。 */
    static boolean isRawAtLeastSea(State st, int cx, int cz) {
        Double cached = st.rawH.get(HydroState.key(cx, cz));
        if (cached != null) return cached >= SEA;
        if (MacroClimate.smoothedHeight(HydroState.cellCenter(cx), HydroState.cellCenter(cz)) >= SEA) return true;
        return rawHeight(st, cx, cz) >= SEA;
    }

    /** 原始粗格（含 <63）是否属于小于 INLAND_MAX 格的闭合洼地；连通等价类整组缓存（严格序无关）。 */
    static boolean isRawEnclosed(State st, int cx, int cz) {
        long k0 = HydroState.key(cx, cz);
        Boolean c = st.rawEnclosed.get(k0);
        if (c != null) return c;
        if (isRawAtLeastSea(st, cx, cz)) return false;
        java.util.List<int[]> enqueued = new java.util.ArrayList<>();
        java.util.Set<Long> vis = new java.util.HashSet<>();
        Deque<int[]> q = new ArrayDeque<>();
        int[] start = new int[]{cx, cz};
        q.add(start);
        enqueued.add(start);
        vis.add(HydroState.rawKey(cx, cz));
        int popped = 0;
        boolean enclosed = true;
        outer:
        while (!q.isEmpty()) {
            int[] p = q.poll();
            if (++popped >= INLAND_MAX) { enclosed = false; break; }
            for (int[] d : CARDINAL4) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long rnk = HydroState.rawKey(nx, nz);
                if (!vis.add(rnk)) continue;
                Boolean nb = st.rawEnclosed.get(HydroState.key(nx, nz));
                if (nb != null) { enclosed = nb; break outer; }
                if (isRawAtLeastSea(st, nx, nz)) continue;
                int[] next = new int[]{nx, nz};
                q.add(next);
                enqueued.add(next);
            }
        }
        if (st.rawEnclosed.size() > CACHE_MAX) st.rawEnclosed.clear();
        Boolean res = enclosed;
        for (int[] e : enqueued) st.rawEnclosed.put(HydroState.key(e[0], e[1]), res);
        return enclosed;
    }

    static int d8RawBase(State st, int cx, int cz, double h) {
        int dir = -1;
        double best = 1e-9, tbA = 0;
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double drop = (h - rawHeight(st, nx, nz)) / (d % 2 == 0 ? 1 : Math.sqrt(2));
            if (drop > best) { best = drop; dir = d; tbA = HydroSolver.tieBreak(st, nx, nz); }
            else if (dir >= 0 && drop > 0 && Math.abs(drop - best) < 1e-9) {
                double tb = HydroSolver.tieBreak(st, nx, nz);
                if (tb > tbA) { dir = d; best = drop; tbA = tb; }
            }
        }
        return dir;
    }

    /** 对原始闭合 <63 盆地评估气候分流与 O(边界) 最低鞍部出口（纯基于 rawHeight 与 precip，完全无环且满足 P6 序无关）。 */
    static java.util.List<StraitCell> analyzeBasinBreach(State st, int bx, int bz) {
        long bk = HydroState.key(bx, bz);
        java.util.List<StraitCell> cached = st.basinStraits.get(bk);
        if (cached != null) return cached;
        java.util.List<int[]> comp = new java.util.ArrayList<>();
        java.util.Set<Long> compSet = new java.util.HashSet<>();
        Deque<int[]> bfs = new ArrayDeque<>();
        bfs.add(new int[]{bx, bz});
        compSet.add(HydroState.rawKey(bx, bz));
        long anchor = HydroState.rawKey(bx, bz);
        while (!bfs.isEmpty()) {
            int[] c = bfs.poll();
            comp.add(c);
            long ck = HydroState.rawKey(c[0], c[1]);
            if (ck < anchor) anchor = ck;
            for (int[] d : CARDINAL4) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                if (isRawAtLeastSea(st, nx, nz)) continue;
                if (compSet.add(HydroState.rawKey(nx, nz))) bfs.add(new int[]{nx, nz});
            }
        }
        java.util.List<int[]> sortedComp = new java.util.ArrayList<>(comp);
        sortedComp.sort((a, b) -> Long.compare(HydroState.rawKey(a[0], a[1]), HydroState.rawKey(b[0], b[1])));
        java.util.LinkedHashMap<Long, int[]> perimMap = new java.util.LinkedHashMap<>();
        boolean hasLowSaddle = false;
        for (int[] c : sortedComp) {
            for (int[] d : NEIGHBORS) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                long nk = HydroState.rawKey(nx, nz);
                if (!compSet.contains(nk) && perimMap.putIfAbsent(nk, new int[]{nx, nz}) == null) {
                    if (rawHeight(st, nx, nz) <= SEA + BREACH_MAX_OVER) hasLowSaddle = true;
                }
            }
        }
        java.util.List<StraitCell> res = NO_STRAITS;
        if (hasLowSaddle) {
            java.util.List<Long> chain = findSaddleBreachChain(st, sortedComp, compSet);
            if (chain != null) {
                double pSum = 0.0, qDirect = 0.0, dETot = 0.0;
                double[] wb = HydroState.cmemo(st).wbOut;
                for (int[] c : comp) {
                    pSum += HydroSolver.precip(st, c[0], c[1]);
                    double rh = rawHeight(st, c[0], c[1]);
                    double hSample = Math.min(SEA, 0.5 * (rh + SEA));
                    MacroClimate.waterBalanceMmInto(HydroState.cellCenter(c[0]), HydroState.cellCenter(c[1]), hSample, wb);
                    double qLand = (wb[2] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
                    double eLand = Math.max(0.0, ((wb[0] - wb[2]) / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT);
                    double eOpen = (MacroClimate.PAN_EVAP_K * wb[1] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
                    qDirect += qLand;
                    dETot += Math.max(1e-6, eOpen - eLand);
                }
                if (pSum / comp.size() >= ENDORHEIC_P) {
                    // 计算边界纯地形入流 Q（有界上溯，不触碰 CELLS/Q/floodTile，绝无重入环）
                    double maxEntryQ = 0, totalInQ = 0;
                    for (int[] entry : perimMap.values()) {
                        double eh = rawHeight(st, entry[0], entry[1]);
                        if (eh < SEA) continue;
                        int ed = d8RawBase(st, entry[0], entry[1], eh);
                        if (ed < 0 || !compSet.contains(HydroState.rawKey(entry[0] + NEIGHBORS[ed][0], entry[1] + NEIGHBORS[ed][1]))) continue;
                        java.util.Set<Long> seenUp = new java.util.HashSet<>();
                        Deque<int[]> upQ = new ArrayDeque<>();
                        upQ.add(entry);
                        seenUp.add(HydroState.rawKey(entry[0], entry[1]));
                        double eq = 0;
                        while (!upQ.isEmpty() && seenUp.size() < UPSTREAM_CAP) {
                            int[] u = upQ.poll();
                            eq += (HydroSolver.cellClimate(st, u[0], u[1])[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
                            for (int d = 0; d < 8 && seenUp.size() < UPSTREAM_CAP; d++) {
                                int vx = u[0] - NEIGHBORS[d][0], vz = u[1] - NEIGHBORS[d][1];
                                long vk = HydroState.rawKey(vx, vz);
                                if (seenUp.contains(vk)) continue;
                                double vh = rawHeight(st, vx, vz);
                                if (vh >= SEA && d8RawBase(st, vx, vz, vh) == d) {
                                    seenUp.add(vk);
                                    upQ.add(new int[]{vx, vz});
                                }
                            }
                        }
                        if (eq > maxEntryQ) maxEntryQ = eq;
                        totalInQ += eq;
                    }
                    if (maxEntryQ >= RIVER_Q && (qDirect + totalInQ) >= dETot) {
                        double qOut = Math.max(8.0, Math.max(maxEntryQ, totalInQ * 0.5));
                        java.util.List<StraitCell> out = new java.util.ArrayList<>();
                        for (int i = 1; i + 1 < chain.size(); i++) {
                            long ck = chain.get(i), pk = chain.get(i - 1), nk = chain.get(i + 1);
                            int cx = (int) ck, cz = (int) (ck >> 32);
                            if (rawHeight(st, cx, cz) < SEA) continue;
                            int px = (int) pk, pz = (int) (pk >> 32);
                            int nx = (int) nk, nz = (int) (nk >> 32);
                            out.add(new StraitCell(cx, cz, px, pz, nx, nz, qOut, rawHeight(st, px, pz) < SEA, rawHeight(st, nx, nz) < SEA, anchor));
                        }
                        if (!out.isEmpty()) res = out;
                    }
                }
            }
        }
        if (st.basinStraits.size() > CACHE_MAX) st.basinStraits.clear();
        for (int[] c : sortedComp) st.basinStraits.put(HydroState.key(c[0], c[1]), res);
        return res;
    }

    static boolean nearBasinBox(int x, int z, java.util.List<int[]> comp) {
        for (int[] c : comp) {
            if (Math.max(Math.abs(x - c[0]), Math.abs(z - c[1])) <= BREACH_MAX_DIST) return true;
        }
        return false;
    }

    static java.util.List<Long> findSaddleBreachChain(
            State st, java.util.List<int[]> comp, java.util.Set<Long> compSet) {
        record Node(int x, int z, double sill, int hops, long pk, long uk) {}
        record BestState(double sill, int hops, long pk) {}
        var pq = new PriorityQueue<Node>((a, b) -> {
            int c1 = Double.compare(a.sill, b.sill);
            if (c1 != 0) return c1;
            int c2 = Integer.compare(a.hops, b.hops);
            if (c2 != 0) return c2;
            int c3 = Long.compare(a.pk, b.pk);
            return c3 != 0 ? c3 : Long.compare(a.uk, b.uk);
        });
        Map<Long, BestState> best = new HashMap<>();
        Map<Long, Long> parent = new HashMap<>();
        for (int[] c : comp) {
            long ck = HydroState.rawKey(c[0], c[1]);
            for (int[] d : CARDINAL4) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                long nk = HydroState.rawKey(nx, nz);
                if (compSet.contains(nk)) continue;
                double nh = rawHeight(st, nx, nz);
                if (nh > SEA + BREACH_MAX_OVER) continue;
                double sill = nh >= SEA ? nh : SEA;
                BestState cur = best.get(nk);
                if (cur == null || sill < cur.sill - 1e-9 || (Math.abs(sill - cur.sill) <= 1e-9 && (1 < cur.hops || (cur.hops == 1 && ck < cur.pk)))) {
                    best.put(nk, new BestState(sill, 1, ck));
                    parent.put(nk, ck);
                    pq.add(new Node(nx, nz, sill, 1, ck, nk));
                }
            }
        }
        long endKey = Long.MIN_VALUE;
        double endSill = Double.MAX_VALUE;
        int endHops = Integer.MAX_VALUE;
        int pops = 0;
        while (!pq.isEmpty() && pops < BREACH_MAX_POPS) {
            Node u = pq.poll();
            if (u.sill > endSill + 1e-9) break;
            long uk = u.uk;
            BestState bu = best.get(uk);
            if (bu == null || u.sill > bu.sill + 1e-9 || u.hops > bu.hops
                    || (u.hops == bu.hops && Math.abs(u.sill - bu.sill) <= 1e-9 && u.pk != bu.pk)) continue;
            pops++;
            double uh = rawHeight(st, u.x, u.z);
            if (uh < SEA && !isRawEnclosed(st, u.x, u.z)) {
                if (u.sill < endSill - 1e-9 || (Math.abs(u.sill - endSill) <= 1e-9 && (u.hops < endHops || (u.hops == endHops && uk < endKey)))) {
                    endSill = u.sill; endHops = u.hops; endKey = uk;
                }
                continue;
            }
            if (u.hops >= BREACH_MAX_HOPS) continue;
            for (int[] d : CARDINAL4) {
                int nx = u.x + d[0], nz = u.z + d[1];
                long nk = HydroState.rawKey(nx, nz);
                if (compSet.contains(nk)) continue;
                double nh = rawHeight(st, nx, nz);
                if (nh > SEA + BREACH_MAX_OVER) continue;
                if (nh >= SEA && !nearBasinBox(nx, nz, comp)) continue;
                double nsill = Math.max(u.sill, nh >= SEA ? nh : SEA);
                int nhops = u.hops + 1;
                BestState cur = best.get(nk);
                if (cur == null || nsill < cur.sill - 1e-9 || (Math.abs(nsill - cur.sill) <= 1e-9 && (nhops < cur.hops || (nhops == cur.hops && uk < cur.pk)))) {
                    best.put(nk, new BestState(nsill, nhops, uk));
                    parent.put(nk, uk);
                    pq.add(new Node(nx, nz, nsill, nhops, uk, nk));
                }
            }
        }
        if (endKey == Long.MIN_VALUE) return null;
        java.util.List<Long> chain = new java.util.ArrayList<>();
        long cur = endKey;
        for (int guard = 0; guard <= BREACH_MAX_HOPS + 2; guard++) {
            chain.add(cur);
            if (compSet.contains(cur)) break;
            Long p = parent.get(cur);
            if (p == null) return null;
            cur = p;
        }
        if (!compSet.contains(chain.get(chain.size() - 1))) return null;
        java.util.Collections.reverse(chain);
        boolean anyLand = false;
        for (int i = 1; i + 1 < chain.size(); i++) {
            long ck = chain.get(i);
            if (rawHeight(st, (int) ck, (int) (ck >> 32)) >= SEA) { anyLand = true; break; }
        }
        return anyLand ? chain : null;
    }

    /** 粗格高程：平滑面 + 峰保留（0063c）；湿润有河闭合低洼鞍部按需微切至海平面下连通外洋（纯地形函数、P6 序无关）。 */
    static double height(int cx, int cz) {
        return height(HydroState.state(), cx, cz);
    }

    static double height(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        double[] cached = st.cellhp.get(k);
        if (cached != null) return cached[0];
        double r = rawHeight(st, cx, cz);
        StraitCell win = null;
        if (r >= SEA && r <= SEA + BREACH_MAX_OVER) {
            win = resolveBreach(st, cx, cz);
            if (win != null) r = SEA - 0.5;
        }
        if (st.cellhp.size() > CACHE_MAX || st.breach.size() > CACHE_MAX) {
            st.cellhp.clear();
            st.breach.clear();
        }
        if (win != null) st.breach.put(k, win);
        st.cellhp.put(k, new double[]{r});
        return r;
    }

    static StraitCell resolveBreach(State st, int cx, int cz) {
        StraitCell best = null;
        java.util.Set<Long> doneComp = null;
        for (int dz = -BREACH_MAX_DIST; dz <= BREACH_MAX_DIST; dz++) {
            for (int dx = -BREACH_MAX_DIST; dx <= BREACH_MAX_DIST; dx++) {
                int bx = cx + dx, bz = cz + dz;
                long bk = HydroState.key(bx, bz);
                if (st.basinStraits.get(bk) == NO_STRAITS) continue;
                Boolean enc = st.rawEnclosed.get(bk);
                if (Boolean.FALSE.equals(enc)) continue;
                if (enc == null) {
                    if (isRawAtLeastSea(st, bx, bz)) {
                        if (st.basinStraits.size() > CACHE_MAX) st.basinStraits.clear();
                        st.basinStraits.put(bk, NO_STRAITS);
                        continue;
                    }
                    if (!isRawEnclosed(st, bx, bz)) continue;
                }
                java.util.List<StraitCell> sts = analyzeBasinBreach(st, bx, bz);
                if (sts.isEmpty()) continue;
                if (doneComp == null) doneComp = new java.util.HashSet<>();
                long anch = sts.get(0).basinAnchor;
                if (!doneComp.add(anch)) continue;
                for (StraitCell sCell : sts) {
                    if (sCell.cx == cx && sCell.cz == cz) {
                        if (best == null || sCell.q > best.q + 1e-9 || (Math.abs(sCell.q - best.q) <= 1e-9 && sCell.basinAnchor < best.basinAnchor)) {
                            best = sCell;
                        }
                    }
                }
            }
        }
        return best;
    }

}
