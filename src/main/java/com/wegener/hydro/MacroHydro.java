package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.ElevationCap;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;

/**
 * W3 水系骨架（决策0061，方案 A）：粗格（256）D8 汇流树 + priority-flood 湖 + 纯函数河槽。
 *
 * <p>按需流域求解器（记忆化）：D8 最陡下降（哈希平局）→ 终点（海洋，或洼地 →
 * priority-flood：优先队列由低到高泛洪，邻接海洋=外流湖（湖面=溢流高度），队列耗尽=内流湖
 * （湖面=最高填充）；盆地均值降水 &lt; DRY_LAKE_P → 干盐湖（保留几何、不填水））。
 * 流量 Q = Σ 上游格降水（记忆化迭代递推，沿格乘性蒸发衰减——干旱格最多 EVAP_MAX）。
 * 河面沿程由下游约束单调（瀑布=跳变，MAX_DROP/格 封顶）；河槽=抛物线最小剖面（谷形/扇/三角洲归 W4）。</p>
 *
 * <p>纯函数 (种子,x,z)；与 MacroTerrain/MacroClimate 同种子生命周期（createState 绑定）。
 * 气候/水网在未雕刻地形 height₁ 上算（D6）；finalHeight 仅供密度函数与灌水。</p>
 */
public final class MacroHydro {

    static final int CELL = 512;   // 0061b：256→512——W1 线状谷地（前渊/裂谷 25-150 宽）窄于 256 格，D8 在均质斜面上散成平行细流（37% 格零上游）；粗格并流
    static final double SEA = 63.0;       // 海平面液面高程（方块水顶 y = ceil(63.0)-1 = 62）
    static final double WET_SEA = 62.0;   // 真淹没海床高程门槛（h <= 62.0 ⇔ solidTop <= 61 ⇔ y=62 存在海水）
    static final double RIVER_Q = 4.0;           // 0061h：5.5→4——网再密（亚马逊级河网密度）
    static final double STREAM_Q = 1.30;         // 溪流档（0063i 引入，干旱附加同样适用）。次湿润带 P∈[0.30,0.45) 对齐调优：覆盖 p>=0.325 单格产流起河并保持 p=0 门槛 6.0 不变
    static final double SUSTAIN_Q = 1.50;        // 滞后守恒续流门槛（过境常流河维持下限，彻底消除 riverNeed 跳变断流）
    static final double ARID_RIVER_EXTRA = 4.7;
    static final double KARST_CONDUIT_MIN_Q = 1.80, KARST_CONDUIT_MAX_Q = 20.0;
    static final double KARST_MIN_CARB = 0.42, KARST_MIN_PRECIP = 0.28, KARST_MIN_TEMP = 2.0;
    static final double KARST_MIN_OV = 6.5, KARST_MID_OV = 11.0;
    static final double KARST_MIN_CONVEX = 2.8, KARST_SCARP_MID_OV = 20.0, KARST_SCARP_MIN_OV = 8.0, KARST_MAX_RESURG_CUT = 4.5;
    static final int KARST_MAX_CELLS = 2;
    static final double SHORT_COAST_Q = 2.8;     // 近海 ≥3 格短水系门槛（对齐 2×STREAM_Q=2.6 与物理 Fu–Budyko 无 mountainRunoff 虚增后的 3 格常流河口通量，同时继续拦截干旱极弱细流）
    static final double SHORT_STUB_Q = 16.0;     // ≤2 格孤立沿海短桩门槛（整条水系最长 ≤2 格且河口流量 <16.0 时统一抑制）
    static final double STEEP_HIGHLAND_MOUTH_H = 120.0; // 真陡峻海岸山崖口门高程下限（≥57 格高于海面，>11% 宏观岸坡，避免低缓丘陵短桩豁免）
    static final double MULTI_BRANCH_MOUTH_Q = 9.0; // >=3 条河道/干河床支流汇聚的大流域入海口免于按孤立短桩误杀
    static final double MOUTH_TRIB_MIN_Q = 2.2;  // 入海口粗格内的近岸 1 格亚河短桩支流抑制上限（保留正式河流支流，避免过度截支）
    static final double COMPETE_MOUTH_MAX_Q = 22.0; // 近岸弱小独立河口邻域竞争抑制上限（大河 Q>=22 永不抑制）
    static final double MTN_SUPPRESS = 30.0;
    static final double INCISE_PER_Q = 0.3;   // 0063f：下切系数（水位随√Q 降低——大河优先切深谷）   // 0063c：原始地形比水网面高出此值=山峰→不成河   // 0061h：干旱格附加门槛（p=0 时需 q≥13——常流河不吃干河床）
    static final double DRY_LAKE_P = 0.10;       // 干盐湖阈值（盆地均值降水）
    static final double WASH_Q = 1.2;            // 0064 干河床门槛（q∈[WASH_Q,need) 且干旱）
    static final double WASH_ARID = 0.20;        // 0064 干河床气候门（降水 < 此值才刻——湿区无干床）
    static final double EVAP_MAX = 0.04;         // 干旱格沿程蒸发衰减（乘性）
    // 0083：0.6/0.35 → 1.25/0.62——用户"河流我认为还是有点窄了"：实测水面宽 中位 2.7 格、前 10% 5.5、最大 10，一半的河比小溪（~5）还窄；
    // 现最细 ~5、中等（q~37）~10、最大（q~160）~18
    // 0085：1.25/0.62 → 2.0/0.8（用户"河流/小溪的宽度可以再加宽"）：最细 ~7、中等（q~37）~14、最大（q~160）~24
    static final double WIDTH_BASE = 1.2, WIDTH_PER_Q = 1.05;   // 0108 2.0/0.8 → 1.2/1.05：用户"很多很短的河流径流量非常大"——q=4 已 7 格宽、q=100 才 20 格（流量差 25 倍宽只差 3 倍）→ q=4 6.6 格、q=100 23 格
    static final double WIDTH_VAR = 1.6;   // 0108 宽度变化（弯道 ≤+35%、沿程 ±15%）上界——剪枝用的最大宽要乘上它（注：现行河宽按 Discharge 为游戏可读性放大 ~5–40×，见 PARAMETERS.md P-8）
    static final double WASH_W0 = 0.9, WASH_WQ = 0.9;   // 干河床半宽（0064；0080j 试过随常流河同比收窄——错：间歇河由洪水塑形，真实的就是宽而浅，W4 干河床 73→28 列）
    static final double DEPTH_BASE = 1.5, DEPTH_PER_Q = 0.35;   // 0083：随河宽加深（1.0/0.2→1.3/0.3）；0085 → 1.5/0.35   // 0080j：随河宽一起收（1.5/0.35→1.0/0.2），宽深比 ~3
    static final double MAX_DROP = 200.0;        // 单格水面最大落差。0080k：30→200（实质放开）——审阅实测深切（>30 格）取样 74% 出在
                                                 // "格水位比粗格高程低 >20"处：陡山上地形每格降 >30，封顶把水位压到地面下，切出 60 格峡谷；真实山溪随坡急降
    static final int CACHE_MAX = 48_000;
    static final double AREA_UNIT = (512.0 * 512.0) / (256.0 * 256.0);   // 0061b：512 格的面积系数（Q 语义不变）
    static final int LAKE_CELL_CAP = 24000;      // 泛洪格数兜底
    static final int CHAIN_MAX = 4096;           // 0069：链式求解的链长上限（防 D8 环/极平地形）

    /** 粗格水文状态。dir：0-7 下游邻；-1 海洋汇；-2 湖汇。 */
    static final class HCell {
        final int dir;
        final double q;         // 累积流量
        final double level;     // 水面（河/湖；干盐湖=几何填充高度但 dryLake）
        final boolean river;    // Q≥阈值（含终于湖的河段）
        final boolean lake;     // 湖格
        final boolean dryLake;  // 干盐湖（不填水）
        final boolean outlet;   // 0063h 穿流湖岸受水格（渠道起点延伸进湖——否则湖-河间隔 ~250 格旱带，视觉不接触）
        final boolean wash;     // 0064 干河床（干旱亚门槛——刻床不灌水，绿洲沿床）
        final boolean karst;    // 0.6.0 C-Fusion 喀斯特地下伏流暗河段（地表干灰岩谷，地下 3D 暗河直通落水洞↔大泉洞口）
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake) {
            this(dir, q, level, river, lake, dryLake, false, false, false);
        }
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake, boolean outlet) {
            this(dir, q, level, river, lake, dryLake, outlet, false, false);
        }
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake, boolean outlet, boolean wash) {
            this(dir, q, level, river, lake, dryLake, outlet, wash, false);
        }
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake, boolean outlet, boolean wash, boolean karst) {
            this.dir = dir; this.q = q; this.level = level; this.river = river;
            this.lake = lake; this.dryLake = dryLake; this.outlet = outlet; this.wash = wash; this.karst = karst;
        }
    }

    private static final int HCOL_FRAC_CACHE_MAX = 16_384;
    private static final int CHCOL_CACHE_MAX = 96_000;

    public static final int INLAND_NONE = 0;
    public static final int INLAND_SUB_SEA_LAKE = 1;
    public static final int INLAND_DRY_DEPRESSION = 2;
    public static final int INLAND_HIGH_OVERFLOW = 3;

    public static final int LAKE_GENESIS_ALLUVIAL = 0;
    public static final int LAKE_GENESIS_TECTONIC_RIFT = 1;
    public static final int LAKE_GENESIS_GLACIAL = 2;
    public static final int LAKE_GENESIS_SALINE_SHRINKING = 3;
    public static final int LAKE_GENESIS_STANDARD = 4;

    public static final int MARSH_NONE = 0;
    public static final int MARSH_THROUGHPUT = 1;
    public static final int MARSH_EVAP_ATTEN = 2;
    public static final int MARSH_TERMINAL = 3;

    public record MarshCell(
        int cx, int cz, int mode, double areaFrac,
        double qIn, double qOut, double eMarsh,
        double temp, double precip, double score,
        double flowDx, double flowDz
    ) {}

    public record TermInflow(double x, double z, double tx, double tz, double hw, double lv, double q) {}

    public record KarstConduit(
        long id,
        int startCx, int startCz,
        int endCx, int endCz,
        double[] xs, double[] zs, double[] waterYs,
        double minX, double maxX, double minZ, double maxZ,
        int minY, int maxY,
        double q, double halfWidth, double phase, int sideSign,
        double ponorRivHw, double resurgRivHw
    ) {}

    public record MarshHostInfo(
        MarshCell cell, double marshWL,
        double[] spineX, double[] spineZ, double[] spineLv, double[] spineHW,
        double inLevel, double outLevel,
        double termInX, double termInZ, double termInTx, double termInTz, double termInHW, double termInLv,
        TermInflow[] termInflows
    ) {}

    private static final MarshCell NO_MARSH_CELL =
        new MarshCell(0, 0, MARSH_NONE, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0);

    private record BasinInfo(double depth, int size, long low) {}
    private record BasinBalance(double eqLevel, double fillLevel, boolean dry, double qOut, double sedOut,
                                long spillKey, int genesis, double maxDepth, double shoreK, double qIceOut) {}

    static final class FineLakeBasin {
        final long anchorKey;
        final int fx0, fz0, w, gh;
        final double worldMinX, worldMinZ, worldMaxX, worldMaxZ;
        final double lSill, eqLevel, hMin;
        final boolean dry, drained;
        final double qOut, sedOut, qIceOut;
        final long spillKey;
        final int genesis;
        final double maxDepth, shoreK, paleoFill;
        final double playaEqLevel, playaCrustLevel;
        final byte[] wetMask;
        private volatile boolean fine16Built;
        private int sx16, sz16, w16, h16;
        private byte[] wetMask16;
        private double world16MinX, world16MinZ, world16MaxX, world16MaxZ;
        final long[] coveredCoarseKeys;
        final float[] hGrid;
        final double spillWetX, spillWetZ, sillOutX, sillOutZ;

        FineLakeBasin(long anchorKey, int fx0, int fz0, int w, int gh,
                      double lSill, double eqLevel, double hMin, boolean dry, boolean drained,
                      double qOut, double sedOut, double qIceOut, long spillKey, int genesis,
                      double maxDepth, double shoreK, double paleoFill,
                      byte[] wetMask, long[] coveredCoarseKeys,
                      float[] hGrid, double spillWetX, double spillWetZ, double sillOutX, double sillOutZ,
                      double playaEqLevel, double playaCrustLevel) {
            this.anchorKey = anchorKey;
            this.fx0 = fx0; this.fz0 = fz0; this.w = w; this.gh = gh;
            this.worldMinX = fx0 * 64.0;
            this.worldMinZ = fz0 * 64.0;
            this.worldMaxX = (fx0 + w) * 64.0;
            this.worldMaxZ = (fz0 + gh) * 64.0;
            this.lSill = lSill;
            this.eqLevel = eqLevel;
            this.hMin = hMin;
            this.dry = dry;
            this.drained = drained;
            this.qOut = qOut;
            this.sedOut = sedOut;
            this.qIceOut = qIceOut;
            this.spillKey = spillKey;
            this.genesis = genesis;
            this.maxDepth = maxDepth;
            this.shoreK = shoreK;
            this.paleoFill = paleoFill;
            this.playaEqLevel = playaEqLevel;
            this.playaCrustLevel = playaCrustLevel;
            this.wetMask = wetMask;
            this.fine16Built = drained || dry || wetMask == null || w < 2 || gh < 2;
            this.coveredCoarseKeys = coveredCoarseKeys;
            this.hGrid = hGrid;
            this.spillWetX = spillWetX;
            this.spillWetZ = spillWetZ;
            this.sillOutX = sillOutX;
            this.sillOutZ = sillOutZ;
        }

        private void ensureFine16() {
            if (fine16Built) return;
            synchronized (this) {
                if (fine16Built) return;
                Fine16MaskBuilt built = buildLazyWetMask16(fx0, fz0, w, gh, wetMask, eqLevel, coveredCoarseKeys);
                if (built != null) {
                    this.sx16 = built.sx16;
                    this.sz16 = built.sz16;
                    this.w16 = built.w16;
                    this.h16 = built.h16;
                    this.world16MinX = built.sx16 * 16.0;
                    this.world16MinZ = built.sz16 * 16.0;
                    this.world16MaxX = (built.sx16 + built.w16) * 16.0;
                    this.world16MaxZ = (built.sz16 + built.h16) * 16.0;
                    this.wetMask16 = built.wetMask16;
                }
                this.fine16Built = true;
            }
        }

        boolean hasFine16() {
            if (!fine16Built) ensureFine16();
            return wetMask16 != null && w16 >= 2 && h16 >= 2;
        }

        boolean coversCoarse(int cx, int cz) {
            if (drained || coveredCoarseKeys == null || coveredCoarseKeys.length == 0) return false;
            long rk = rawKey(cx, cz);
            for (long ck : coveredCoarseKeys) {
                if (ck == rk) return true;
            }
            return false;
        }

        double sampleHGrid(double rx, double rz) {
            if (hGrid == null || w <= 0 || gh <= 0) return preHydroHeight(rx, rz);
            int ci = Math.max(0, Math.min(w - 1, (int) Math.floor(rx / 64.0) - fx0));
            int cj = Math.max(0, Math.min(gh - 1, (int) Math.floor(rz / 64.0) - fz0));
            return hGrid[cj * w + ci];
        }

        private double gridX(int idx) { return (fx0 + (idx % w)) * 64.0 + 32.0; }
        private double gridZ(int idx) { return (fz0 + (idx / w)) * 64.0 + 32.0; }

        private int gridIdxClamped(double rx, double rz) {
            int ci = Math.max(0, Math.min(w - 1, (int) Math.floor(rx / 64.0) - fx0));
            int cj = Math.max(0, Math.min(gh - 1, (int) Math.floor(rz / 64.0) - fz0));
            return cj * w + ci;
        }

        private boolean isWetDeep(int idx) {
            return wetMask != null && wetMask[idx] != 0 && hGrid[idx] < eqLevel - 0.5;
        }

        private int[] traceMinimaxPathIndices(int startIdx, int targetIdx, boolean toWet) {
            int n = w * gh;
            double[] bestCrest = new double[n];
            java.util.Arrays.fill(bestCrest, Double.POSITIVE_INFINITY);
            int[] bestDist = new int[n];
            java.util.Arrays.fill(bestDist, Integer.MAX_VALUE);
            int[] parent = new int[n];
            java.util.Arrays.fill(parent, -1);
            boolean[] closed = new boolean[n];

            int[] heapIdx = new int[n];
            int hSz = 0;
            bestCrest[startIdx] = hGrid[startIdx];
            bestDist[startIdx] = 0;
            heapIdx[hSz++] = startIdx;

            int goal = -1;
            int fallbackWet = -1;
            while (hSz > 0) {
                int cur = heapIdx[0];
                int last = --hSz;
                if (last > 0) {
                    int k = heapIdx[last];
                    int p = 0, half = last >>> 1;
                    while (p < half) {
                        int ch = (p << 1) + 1;
                        if (ch + 1 < last && lessHeap(heapIdx[ch + 1], heapIdx[ch], bestCrest, bestDist)) ch++;
                        if (!lessHeap(heapIdx[ch], k, bestCrest, bestDist)) break;
                        heapIdx[p] = heapIdx[ch];
                        p = ch;
                    }
                    heapIdx[p] = k;
                }
                if (closed[cur]) continue;
                closed[cur] = true;

                if (toWet) {
                    if (isWetDeep(cur)) { goal = cur; break; }
                    if (fallbackWet < 0 && wetMask[cur] != 0) fallbackWet = cur;
                } else if (cur == targetIdx) {
                    goal = cur;
                    break;
                }

                int ci = cur % w, cj = cur / w;
                double cc = bestCrest[cur];
                int nd = bestDist[cur] + 1;
                for (int d = 0; d < 8; d++) {
                    int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                    int nidx = nj * w + ni;
                    if (closed[nidx]) continue;
                    double nc = Math.max(cc, (double) hGrid[nidx]);
                    if (nc < bestCrest[nidx] - 1e-4
                            || (Math.abs(nc - bestCrest[nidx]) <= 1e-4 && nd < bestDist[nidx])) {
                        bestCrest[nidx] = nc;
                        bestDist[nidx] = nd;
                        parent[nidx] = cur;
                        int p = hSz++;
                        if (hSz > heapIdx.length) {
                            heapIdx = java.util.Arrays.copyOf(heapIdx, heapIdx.length * 2);
                        }
                        while (p > 0) {
                            int par = (p - 1) >>> 1;
                            if (!lessHeap(nidx, heapIdx[par], bestCrest, bestDist)) break;
                            heapIdx[p] = heapIdx[par];
                            p = par;
                        }
                        heapIdx[p] = nidx;
                    }
                }
            }
            if (goal < 0) goal = fallbackWet;
            if (goal < 0) return null;

            int count = 0;
            for (int cur = goal; cur >= 0; cur = parent[cur]) {
                count++;
                if (cur == startIdx) break;
            }
            int[] rev = new int[count];
            int k = count - 1;
            for (int cur = goal; cur >= 0 && k >= 0; cur = parent[cur]) {
                rev[k--] = cur;
                if (cur == startIdx) break;
            }
            return rev;
        }

        private static boolean lessHeap(int a, int b, double[] crest, int[] dist) {
            if (Math.abs(crest[a] - crest[b]) > 1e-4) return crest[a] < crest[b];
            if (dist[a] != dist[b]) return dist[a] < dist[b];
            return a < b;
        }

        double[][] tracePathToWet64(double startRealX, double startRealZ) {
            if (drained || dry || wetMask == null || hGrid == null || w < 2 || gh < 2) return null;
            int n = w * gh;
            int startIdx = gridIdxClamped(startRealX, startRealZ);

            // Phase A: greedy steepest descent (-grad h) on 64m terrain
            int[] pathIdx = new int[40];
            int len = 0;
            boolean[] vis = new boolean[n];
            int cur = startIdx;
            pathIdx[len++] = cur;
            vis[cur] = true;
            for (int step = 0; step < 24; step++) {
                if (isWetDeep(cur)) break;
                int ci = cur % w, cj = cur / w;
                float ch = hGrid[cur];
                int bestN = -1;
                double bestSlope = 0.0;
                for (int d = 0; d < 8; d++) {
                    int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                    int nidx = nj * w + ni;
                    if (vis[nidx]) continue;
                    double drop = ch - hGrid[nidx];
                    if (drop <= 1e-5) continue;
                    double slp = drop / ((d & 1) == 1 ? 1.41421356237 : 1.0);
                    if (bestN < 0 || slp > bestSlope + 1e-9) {
                        bestSlope = slp;
                        bestN = nidx;
                    }
                }
                if (bestN < 0) break;
                cur = bestN;
                pathIdx[len++] = cur;
                vis[cur] = true;
            }

            if (!isWetDeep(pathIdx[len - 1])) {
                // Phase B: bounded minimax-crest path on 64m terrain to wet lake cell
                int[] minPath = traceMinimaxPathIndices(startIdx, -1, true);
                if (minPath == null || minPath.length == 0) return null;
                int copyLen = Math.min(36, minPath.length);
                pathIdx = new int[copyLen + 2];
                System.arraycopy(minPath, 0, pathIdx, 0, copyLen);
                len = copyLen;
            }

            // One strictly deeper step inside wetMask so river enters s~1.0 lake interior cleanly
            int endIdx = pathIdx[len - 1];
            int eci = endIdx % w, ecj = endIdx / w;
            int deeperIdx = -1;
            float bestEndH = hGrid[endIdx];
            for (int d = 0; d < 8; d++) {
                int ni = eci + NEIGHBORS[d][0], nj = ecj + NEIGHBORS[d][1];
                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                int nidx = nj * w + ni;
                if (wetMask[nidx] != 0 && hGrid[nidx] < bestEndH - 1e-4) {
                    boolean dup = false;
                    for (int k = 0; k < len; k++) { if (pathIdx[k] == nidx) { dup = true; break; } }
                    if (!dup) {
                        bestEndH = hGrid[nidx];
                        deeperIdx = nidx;
                    }
                }
            }
            if (deeperIdx >= 0 && len < pathIdx.length) {
                pathIdx[len++] = deeperIdx;
            }

            java.util.ArrayList<double[]> pts = new java.util.ArrayList<>(len + 1);
            double fx = gridX(pathIdx[0]), fz = gridZ(pathIdx[0]);
            if (Math.hypot(startRealX - fx, startRealZ - fz) > 16.0) {
                pts.add(new double[]{startRealX, startRealZ});
            }
            for (int i = 0; i < len; i++) {
                pts.add(new double[]{gridX(pathIdx[i]), gridZ(pathIdx[i])});
            }
            return pts.size() >= 2 ? pts.toArray(new double[0][]) : null;
        }

        double[][] traceOutletPath64(double dstRealX, double dstRealZ) {
            if (drained || dry || wetMask == null || hGrid == null || w < 2 || gh < 2) return null;
            if (Double.isFinite(spillWetX) && Math.hypot(spillWetX - dstRealX, spillWetZ - dstRealZ) <= 960.0) {
                int sillIdx = Double.isFinite(sillOutX)
                    ? gridIdxClamped(sillOutX, sillOutZ)
                    : gridIdxClamped(spillWetX, spillWetZ);
                int dstIdx = gridIdxClamped(dstRealX, dstRealZ);
                int[] dnIdx = (sillIdx == dstIdx)
                    ? new int[]{sillIdx}
                    : traceMinimaxPathIndices(sillIdx, dstIdx, false);
                if (dnIdx != null && dnIdx.length > 0) {
                    java.util.ArrayList<double[]> pts = new java.util.ArrayList<>(dnIdx.length + 3);
                    pts.add(new double[]{spillWetX, spillWetZ});
                    for (int idx : dnIdx) {
                        double px = gridX(idx), pz = gridZ(idx);
                        double[] last = pts.get(pts.size() - 1);
                        if (Math.hypot(px - last[0], pz - last[1]) > 16.0) {
                            pts.add(new double[]{px, pz});
                        }
                    }
                    double[] last = pts.get(pts.size() - 1);
                    if (Math.hypot(dstRealX - last[0], dstRealZ - last[1]) > 16.0) {
                        pts.add(new double[]{dstRealX, dstRealZ});
                    } else if (pts.size() >= 2) {
                        pts.set(pts.size() - 1, new double[]{dstRealX, dstRealZ});
                    }
                    if (pts.size() >= 2) return pts.toArray(new double[0][]);
                }
            }
            double[][] rev = tracePathToWet64(dstRealX, dstRealZ);
            if (rev == null || rev.length < 2) return null;
            for (int i = 0, j = rev.length - 1; i < j; i++, j--) {
                double[] tmp = rev[i];
                rev[i] = rev[j];
                rev[j] = tmp;
            }
            return rev;
        }

        double sampleWetS(double x, double z) {
            if (drained || dry) return 0.0;
            if (x < worldMinX - 144.0 || x > worldMaxX + 144.0 || z < worldMinZ - 144.0 || z > worldMaxZ + 144.0) {
                return 0.0;
            }
            if (!fine16Built) ensureFine16();
            byte[] wm16 = this.wetMask16;
            if (wm16 != null && w16 >= 2 && h16 >= 2) {
                if (x < world16MinX - 16.0 || x > world16MaxX + 16.0 || z < world16MinZ - 16.0 || z > world16MaxZ + 16.0) {
                    return 0.0;
                }
                double gx = (x - 8.0) / 16.0 - sx16;
                double gz = (z - 8.0) / 16.0 - sz16;
                int ix = (int) Math.floor(gx);
                int iz = (int) Math.floor(gz);
                if (ix < 0 || ix >= w16 - 1 || iz < 0 || iz >= h16 - 1) return 0.0;
                double tx = gx - ix, tz = gz - iz;
                int idx = iz * w16 + ix;
                double m00 = wm16[idx] != 0 ? 1.0 : 0.0;
                double m10 = wm16[idx + 1] != 0 ? 1.0 : 0.0;
                double m01 = wm16[idx + w16] != 0 ? 1.0 : 0.0;
                double m11 = wm16[idx + w16 + 1] != 0 ? 1.0 : 0.0;
                if (m00 + m10 + m01 + m11 <= 0.0) return 0.0;
                return ((m00 + (m10 - m00) * tx) * (1.0 - tz))
                     + ((m01 + (m11 - m01) * tx) * tz);
            }
            if (wetMask == null || w < 2 || gh < 2) return 0.0;
            if (x < worldMinX - 64.0 || x > worldMaxX + 64.0 || z < worldMinZ - 64.0 || z > worldMaxZ + 64.0) {
                return 0.0;
            }
            double gx = (x - 32.0) / 64.0 - fx0;
            double gz = (z - 32.0) / 64.0 - fz0;
            int ix = (int) Math.floor(gx);
            int iz = (int) Math.floor(gz);
            if (ix < 0 || ix >= w - 1 || iz < 0 || iz >= gh - 1) return 0.0;
            double tx = gx - ix, tz = gz - iz;
            int idx = iz * w + ix;
            double m00 = wetMask[idx] != 0 ? 1.0 : 0.0;
            double m10 = wetMask[idx + 1] != 0 ? 1.0 : 0.0;
            double m01 = wetMask[idx + w] != 0 ? 1.0 : 0.0;
            double m11 = wetMask[idx + w + 1] != 0 ? 1.0 : 0.0;
            if (m00 + m10 + m01 + m11 <= 0.0) return 0.0;
            return ((m00 + (m10 - m00) * tx) * (1.0 - tz))
                 + ((m01 + (m11 - m01) * tx) * tz);
        }

        BasinBalance toBalance() {
            return new BasinBalance(eqLevel, lSill, dry, qOut, sedOut, spillKey, genesis, maxDepth, shoreK, qIceOut);
        }
    }

    private static final FineLakeBasin NO_FINE_BASIN = new FineLakeBasin(
        Long.MIN_VALUE, 0, 0, 0, 0, SEA, SEA, SEA, true, true, 0.0, 0.0, 0.0,
        Long.MIN_VALUE, LAKE_GENESIS_STANDARD, 0.0, 3.0, SEA, null, new long[0],
        null, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN
    );
    private static final KarstConduit NO_KARST_CONDUIT = new KarstConduit(
        Long.MIN_VALUE, 0, 0, 0, 0, new double[0], new double[0], new double[0],
        0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0.0, 0.0
    );
    private static final class InlandBasinMask {
        final double minX, minZ, maxX, maxZ, fillThresh;
        final int step, nx, nz;
        final byte[] mark;   // 0=unvisited, 1=wall(>=fillThresh or open sea), 2=wet/interior(<fillThresh)

        InlandBasinMask(double minX, double minZ, double maxX, double maxZ, double fillThresh,
                        int step, int nx, int nz, byte[] mark) {
            this.minX = minX; this.minZ = minZ;
            this.maxX = maxX; this.maxZ = maxZ;
            this.fillThresh = fillThresh;
            this.step = step; this.nx = nx; this.nz = nz;
            this.mark = mark;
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
                if (preHydroHeight(x + (cx - x) / 3.0, z + (cz - z) / 3.0) < fillThresh
                        && preHydroHeight(x + 2.0 * (cx - x) / 3.0, z + 2.0 * (cz - z) / 3.0) < fillThresh) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final class InlandBasinState {
        private final int kind;
        private final double eqLevel, bedMin, saddleH, qOut;
        private final long spillKey;
        final int[][] compCells;
        private volatile InlandBasinMask mask;
        private final Object maskLock = new Object();

        InlandBasinState(int kind, double eqLevel, double bedMin, double saddleH,
                         long spillKey, double qOut, int[][] compCells) {
            this.kind = kind;
            this.eqLevel = eqLevel;
            this.bedMin = bedMin;
            this.saddleH = saddleH;
            this.spillKey = spillKey;
            this.qOut = qOut;
            this.compCells = compCells;
        }

        int kind() { return kind; }
        double eqLevel() { return eqLevel; }
        double bedMin() { return bedMin; }
        double saddleH() { return saddleH; }
        long spillKey() { return spillKey; }
        double qOut() { return qOut; }

        boolean contains(State st, double x, double z) {
            if (compCells == null || compCells.length == 0) return false;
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
            return m.contains(x, z);
        }
    }

    private static final class TileState {
        final ConcurrentHashMap<Long, Double> fill = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> route = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, BasinInfo> basinInfo = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> tiles = new ConcurrentHashMap<>();
    }

    static final class State {
        final long seed, epoch;
        volatile TileState tiles = new TileState();
        final Object tileCommitLock = new Object();
        final Object[] tileLocks = new Object[64];
        final ConcurrentHashMap<Long, HCell> cells = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, double[]> qSed = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, BasinBalance> endoBal = new ConcurrentHashMap<>(512);
        final ConcurrentHashMap<Long, Boolean> fast = new ConcurrentHashMap<>();
        final com.wegener.util.ChunkDoubleCache hcolsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final ConcurrentHashMap<Long, double[]> hcolsFrac = new ConcurrentHashMap<>(4096);
        final ConcurrentHashMap<Long, double[]> cellhp = new ConcurrentHashMap<>(4096);
        final ConcurrentHashMap<Long, double[]> cellp = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> rawH = new ConcurrentHashMap<>(4096);
        final ConcurrentHashMap<Long, Boolean> rawEnclosed = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, StraitCell> breach = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, java.util.List<StraitCell>> basinStraits = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Object> chcols = new ConcurrentHashMap<>(8192);
        final ConcurrentHashMap<Long, Integer> d8 = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Integer> d8Topo = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Integer> endoSlopeDir = new ConcurrentHashMap<>(512);
        final ConcurrentHashMap<Long, InlandBasinState> inlandBasins = new ConcurrentHashMap<>(512);
        final ConcurrentHashMap<Long, Boolean> enclosedNear = new ConcurrentHashMap<>(512);
        final ConcurrentHashMap<Long, WetLake[]> wetBoxes = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Double> lakeLv = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, WetLake[]> dryBoxes = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> dryLakeLv = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Piece[]> cellPieces = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Piece[]> windows = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, double[]> mouths = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> lakeMouths = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Integer> d8in = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Poly> poly = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> branchEnd = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> segf = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> segmf = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> inland = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Byte> openSea32 = new ConcurrentHashMap<>(8192);
        final ConcurrentHashMap<Long, Boolean> inlandBasinWet = new ConcurrentHashMap<>(512);
        final ConcurrentHashMap<Long, Boolean> minorMouth = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Boolean> inland64 = new ConcurrentHashMap<>(8192);
        final ConcurrentHashMap<Long, double[]> headwaters = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, MarshCell> marshCells = new ConcurrentHashMap<>(512);
        final ConcurrentHashMap<Long, Double> marshScore = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, double[]> snapCenter = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, FineLakeBasin> fineBasins = new ConcurrentHashMap<>(512);
        final ConcurrentHashMap<Long, Boolean> fineClusterDone = new ConcurrentHashMap<>(256);
        final ConcurrentHashMap<Long, KarstConduit> karstConduits = new ConcurrentHashMap<>(128);
        final ConcurrentHashMap<Long, Boolean> karstStatic = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Double> cellBaseLvl = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, Double> breachedFloor = new ConcurrentHashMap<>(2048);
        final ConcurrentHashMap<Long, SuperReachSlice[]> superReaches = new ConcurrentHashMap<>(1024);

        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
            for (int i = 0; i < tileLocks.length; i++) {
                tileLocks[i] = new Object();
            }
        }
    }

    private static volatile State STATE;

    private MacroHydro() {}

    public static void bindSeed(long seed) {
        LakeShore.clear();
        long epoch = com.wegener.util.SeedEpoch.nextHydro();   // 0080s：线程内水文格小缓存作废与跨世界代数递增
        STATE = new State(seed, epoch);
    }

    /** 释放静态水文缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        LakeShore.clear();
        STATE = null;
        com.wegener.util.SeedEpoch.nextHydro();
    }

    public static boolean isBound() {
        return STATE != null;
    }

    /** 前水文真实陆面基准（MacroTerrain + 前置于 MacroHydro 的净负向断崖/喀斯特/克拉通剥蚀面）。 */
    public static double preHydroHeight(double x, double z) {
        State st = STATE;
        CMemo m = st != null ? cmemo(st) : null;
        long xk = 0L, zk = 0L;
        int slot = 0;
        if (m != null) {
            xk = Double.doubleToRawLongBits(x);
            zk = Double.doubleToRawLongBits(z);
            slot = slot1024(xk, zk);
            if (m.phOk[slot] && m.phXk[slot] == xk && m.phZk[slot] == zk) return m.phV[slot];
        }
        double h0 = MacroTerrain.height(x, z);
        double res;
        if (h0 <= 63.5) {
            res = h0;
        } else {
            double d = com.wegener.terrain.Relief.preHydroDenudation(x, z, h0);
            res = d < 0.0 ? Math.max(SEA + 1.2, h0 + d) : h0;
        }
        if (m != null) {
            m.phXk[slot] = xk;
            m.phZk[slot] = zk;
            m.phV[slot] = res;
            m.phOk[slot] = true;
        }
        return res;
    }

    /** C0 连续 512m 局部河流/湖泊基准面插值（>= 64.2），供 Stage-2 桌山/恶地净负向剥蚀夹紧用。 */
    public static double localBaseLevel(double x, double z) {
        State st = state();
        double u = (x - CELL * 0.5) / CELL;
        double v = (z - CELL * 0.5) / CELL;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double tx = u - i, tz = v - j;
        double b00 = cellBaseLevel(st, i, j);
        double b10 = cellBaseLevel(st, i + 1, j);
        double b01 = cellBaseLevel(st, i, j + 1);
        double b11 = cellBaseLevel(st, i + 1, j + 1);
        double a = b00 + (b10 - b00) * tx;
        double b = b01 + (b11 - b01) * tx;
        return a + (b - a) * tz;
    }

    private static double cellBaseLevel(State st, int cx, int cz) {
        CMemo m = cmemo(st);
        long k = key(cx, cz);
        int slot = (cx * 31 + cz) & 31;
        if (m.blOk[slot] && m.blK[slot] == k) return m.blV[slot];
        Double cached = st.cellBaseLvl.get(k);
        if (cached != null) {
            m.blK[slot] = k; m.blV[slot] = cached; m.blOk[slot] = true;
            return cached;
        }
        double lvl = SEA + 1.2;
        HCell c = st.cells.get(k);
        if (c == null) {
            double h = height(st, cx, cz);
            if (h >= SEA) {
                if (!drainsRaw(st, cx, cz) && isLakeCell(st, cx, cz, h, fillLevel(st, cx, cz))) {
                    double ll = lakeLevelOf(st, cx, cz);
                    if (Double.isFinite(ll) && ll > SEA) lvl = Math.max(lvl, ll + 0.5);
                } else if (flow(st, cx, cz) >= STREAM_Q) {
                    c = cell(st, cx, cz);
                }
            }
        }
        if (c != null) {
            if (c.river && !c.wash && c.q >= STREAM_Q && Double.isFinite(c.level) && c.level > SEA) {
                lvl = Math.max(lvl, c.level + 0.5);
            } else if (c.lake && !c.dryLake) {
                double ll = lakeLevelOf(st, cx, cz);
                if (Double.isFinite(ll) && ll > SEA) lvl = Math.max(lvl, ll + 0.5);
            }
        }
        if (st.cellBaseLvl.size() > CACHE_MAX) st.cellBaseLvl.clear();
        Double prev = st.cellBaseLvl.putIfAbsent(k, lvl);
        double ret = prev != null ? prev : lvl;
        m.blK[slot] = k; m.blV[slot] = ret; m.blOk[slot] = true;
        return ret;
    }

    private static State state() {
        State st = STATE;
        if (st == null) throw new IllegalStateException("MacroHydro 种子未绑定"); // P5
        return st;
    }

    static State stateForTests() {
        return state();
    }

    static Piece[] cellPiecesForTest(State st, int cx, int cz) {
        return cellPieces(st, cx, cz);
    }

    static double[] flowPairForTest(State st, int cx, int cz) {
        return flowPair(st, cx, cz);
    }

    static void evalPieceHydraulicsForTest(Piece pc, double t, double q, double fj, double lv, double relief,
                                            double fallSteep, double locFallSlope, double fw, double poolWid,
                                            boolean applyHeadTaper, double[] outWD) {
        evalPieceHydraulics(pc, t, q, fj, lv, relief, fallSteep, locFallSlope, fw, poolWid, applyHeadTaper, outWD);
    }

    static long seed() {
        return state().seed;
    }

    // ===== 公开查询 =====

    /** 最终地形高程（密度函数/灌水用）：height₁ 与河谷剖面/湖床的最小值。 */
    public static double finalHeight(double x, double z) {
        return finalHeight(state(), x, z);
    }

    private static double finalHeight(State st, double x, double z) {
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        CMemo m = cmemo(st);
        int slot = slot128(qx, qz);
        if (m.fhOk[slot] && m.fhQx[slot] == qx && m.fhQz[slot] == qz) return m.fhV[slot];
        long lbx = qx >> 2, lbz = qz >> 2;
        double r;
        if ((qx & 3L) == 0L && (qz & 3L) == 0L && lbx == (int) lbx && lbz == (int) lbz) {
            int bx = (int) lbx, bz = (int) lbz;
            double cached = st.hcolsInt.get(bx, bz);
            if (!Double.isNaN(cached)) {
                r = cached;
            } else {
                r = finalHeightUncached(st, bx, bz);
                st.hcolsInt.put(bx, bz, r);
            }
        } else {
            long k = com.wegener.util.HashKeys.of(qx, qz);   // 0065 0.25 格网统一取样列缓存
            double[] cached = st.hcolsFrac.get(k);
            if (cached != null) {
                r = cached[0];
            } else {
                r = finalHeightUncached(st, qx * 0.25, qz * 0.25);
                if (st.hcolsFrac.size() > HCOL_FRAC_CACHE_MAX) st.hcolsFrac.clear();
                st.hcolsFrac.put(k, new double[]{r});
            }
        }
        m.fhQx[slot] = qx; m.fhQz[slot] = qz; m.fhV[slot] = r; m.fhOk[slot] = true;
        return r;
    }

    static double finalHeightUncached(double x, double z) {
        return finalHeightUncached(state(), x, z);
    }

    private static double finalHeightUncached(State st, double x, double z) {
        double h1 = preHydroHeight(x, z);
        Channel ch = channelAt(st, x, z, h1);
        double h;
        double[] cq = CARVE_Q.get();   // 0105 刻槽列坐标（Channel 对象跨列共用，不能存坐标）
        cq[0] = x; cq[1] = z;
        if (ch == null) {
            h = h1;
        } else if (ch.second == null) {
            h = carve(st, ch, h1);
        } else {
            int m = 0;
            for (Channel c = ch; c != null; c = c.second) m++;
            Channel[] cs = new Channel[m];
            double[] hc = new double[m];
            m = 0;
            for (Channel c = ch; c != null; c = c.second) {
                cs[m] = c;
                hc[m] = carve(st, c, h1);
                m++;
            }
            h = Double.POSITIVE_INFINITY;
            for (int j = 0; j < m; j++) {
                Channel o = cs[j];
                double ho0 = hc[j];
                double ho = ho0;
                double ow = Math.max(1.0, o.width);
                boolean oDry = o.wash || effWetWidth(o) <= 0.0;
                for (int i = 0; i < m; i++) {
                    if (i == j) continue;
                    Channel hi = cs[i];
                    if (hi.wash || effWetWidth(hi) <= 0.0) continue;
                    double hHi = hc[i];
                    double drop = hi.level - o.level;
                    double steepHi = sstep01((hi.segSlope - 0.06) / 0.24);
                    double effDrop = Math.max(drop, (hHi - ho0) * o.behindWeight * steepHi);
                    if (oDry) {
                        effDrop = Math.max(effDrop, (hi.level + 0.35) - ho0);
                    }
                    boolean slackRimLift = hHi > h1 && (oDry || ho0 >= h1 - 3.0);
                    double effDropUse = slackRimLift ? Math.max(effDrop, hHi - ho0) : effDrop;
                    if (slackRimLift && ho0 < hHi && (oDry || o.dist > ow)) {
                        double hiWEmb = Math.max(Math.max(1.0, hi.width), hi.slackMaxW);
                        double carveYield = oDry ? 1.0 : (1.0 - sstep01((h1 - ho0 - 0.5) / 2.5));
                        double embKeep = hi.endFade * carveYield;
                        if (!oDry) {
                            double outSlopeW = sstep01((hi.dist - hiWEmb - 4.5) / 6.0);
                            double oFadeSpan = 4.0 + (Math.max(4.0, Math.min(24.0, (hHi - ho0) * 2.5)) - 4.0) * outSlopeW;
                            embKeep *= sstep01((o.dist - ow) / oFadeSpan);
                        }
                        double embLift = hHi - h1;
                        double fillSpan = 0.5 + 3.0 * sstep01((hi.dist - hiWEmb - 4.5) / 10.0);
                        double embTarget = (ho0 < h1)
                            ? (ho0 + (h1 - ho0) * rampC1(embLift / fillSpan) + embLift)
                            : hHi;
                        double embCand = ho0 + (embTarget - ho0) * embKeep;
                        if (embCand > ho) ho = embCand;
                    }
                    if (ho0 < hHi && (oDry || o.dist > ow) && effDropUse > 0.10) {
                        double hiW = Math.max(Math.max(1.0, hi.width), hi.slackMaxW);
                        double bankRef = Math.min(hHi, hi.level + 0.65 + 0.80 * hi.slopeInc + 1.85 * steepHi);
                        // Wave 4E (Branch 3) + Wave 4F (Branch 2): 背山侧 farCliffW 保留悬谷山崖，
                        // 临谷侧消除水边凸唇并由基岩分水岭连续斜坡 spurW 取代 3.5 格薄水渠墙
                        double farCliffW = 0.0;
                        double sepVal = 0.0;
                        if (!oDry && drop > 2.0 && o.dist > ow + 1.0 && h1 > hi.level + 3.5) {
                            double ohx = hi.cpx - o.cpx, ohz = hi.cpz - o.cpz;
                            double sep = Math.hypot(ohx, ohz);
                            sepVal = sep;
                            if (sep > hiW + ow) {
                                double sFar = ((x - hi.cpx) * ohx + (z - hi.cpz) * ohz) / sep;
                                double sideW = sstep01((sFar + 0.5 * hiW) / Math.max(4.0, hiW));
                                double noTrenchW = sstep01((sep + hi.valleyW - o.valleyW + 12.0) / 24.0);
                                double dropGate = sstep01((drop - 2.0) / 4.0);
                                double oClear = sstep01((o.dist - ow - 1.0) / 5.0);
                                farCliffW = sideW * noTrenchW * dropGate * oClear;
                            }
                        }
                        double refBase = bankRef + (hHi - bankRef) * (1.0 - sstep01((hi.dist - hiW) / 6.0));
                        // Wave 4F (Branch 2): 临谷悬空水缘去凸唇（贴齐水位 hi.level + 0.55，河槽内 hHi <= lv 自动不受影响）
                        if (!oDry && drop > 1.5 && o.dist > ow + 1.0 && farCliffW < 0.999) {
                            double hangW = (1.0 - farCliffW) * sstep01((drop - 1.5) / 3.5)
                                * sstep01((Math.max(0.0, hHi - ho0) - 2.5) / 4.0);
                            double flatRef = Math.min(hHi, hi.level + 0.55);
                            if (flatRef < refBase) {
                                refBase = refBase + (flatRef - refBase) * hangW;
                            }
                        }
                        double ref = refBase + (hHi - refBase) * farCliffW;
                        if (ref > ho0) {
                            double hDiff = ref - ho0;
                            double release = 1.0 - rampC1((hDiff - 1.5) / 9.5);
                            double bpRel = o.behindWeight * rampC1((o.dist - ow - 1.0) / 8.0)
                                * (1.0 - sstep01((hDiff - 18.0) / 18.0));
                            double slackRimHold = slackRimLift
                                ? (1.0 - sstep01((h1 - ho0) / 0.5))
                                : 0.0;
                            // 河槽内湿床护肩（hi.dist <= hiW + 0.5）+ 深切基岩分水岭山嘴连续斜坡（~36°–40°，受河间净宽与低河退让约束）
                            double bedHold = (!oDry && o.dist > ow + 1.0)
                                ? (1.0 - sstep01((hi.dist - hiW - 0.5) / 3.5)) * sstep01((o.dist - ow - 1.0) / 5.0)
                                : 0.0;
                            double spurW = 0.0;
                            double inciseGate = sstep01((h1 - hi.level - 2.5) / 5.0);
                            if (!oDry && drop > 2.0 && o.dist > ow + 1.5 && inciseGate > 1e-4 && sepVal > hiW + ow + 2.0) {
                                double availGap = Math.max(4.0, sepVal - hiW - ow - 3.0);
                                double targetSpan = Math.max(8.0, Math.min(26.0, hDiff / 0.72));
                                double spurSpan = Math.max(4.0, Math.min(availGap, targetSpan));
                                double oClearSpur = sstep01((o.dist - ow - 1.5) / Math.max(5.0, Math.min(14.0, 0.45 * availGap)));
                                spurW = inciseGate * sstep01((drop - 2.0) / 3.0)
                                    * (1.0 - rampC1((hi.dist - hiW - 0.5) / spurSpan)) * oClearSpur;
                            }
                            double wEff = Math.max(Math.max(Math.max(Math.max(release + (1.0 - release) * bpRel, slackRimHold), bedHold), spurW), farCliffW);
                            if (wEff > 1e-4) {
                                double rampNorm = Math.min(24.0, Math.max(8.0, 4.0 + effDropUse * 1.8));
                                double rampBp = Math.min(120.0, Math.max(8.0, 4.0 + Math.max(effDropUse, hDiff) * 1.65));
                                double ramp = rampNorm + (rampBp - rampNorm) * sstep01(bpRel / 0.05);
                                double hiRemain = Math.max(0.0, hi.valleyW * (1.0 - hi.norm));
                                double normFade = rampC1(hiRemain / Math.max(12.0, hDiff * wEff * 1.65));
                                double lateralW = Math.max(Math.max(1.0 - rampC1((hi.dist - hiW - 2.0) / ramp), spurW), farCliffW);
                                double wKeep = hi.endFade * sstep01((effDropUse - 0.10) / 0.30)
                                    * lateralW * normFade * wEff;
                                if (!oDry) wKeep *= sstep01((o.dist - ow) / 4.0);
                                double cand = ho0 + hDiff * wKeep;
                                if (cand > ho) ho = cand;
                            }
                        }
                    }
                }
                if (ho < h) h = ho;
            }
        }
        // 连续湖域场（64 角点双线性 + 3×3 距离包络）：无 64/512 格边界台阶，低鞍部平缓收口
        if (wetBoxesAt(st, cellX(x), cellZ(z)).length > 0) {
            h = LakeShore.applyBed(x, z, h, ch);
        }
        return h;
    }

    private static final double[] TRENCH_PROBE_OFFS = {14.0, 26.0, 38.0, 52.0, 66.0, 82.0, 98.0, 116.0};
    private static final double TRENCH_MAX_EXTRA = 122.0;

    private static double probeOneSideWall(double cx, double cz, double nx, double nz, double ww, double thr, double extraStep) {
        double dPrev = ww;
        double hPrev = preHydroHeight(cx + nx * dPrev, cz + nz * dPrev);
        if (hPrev >= thr) return dPrev;
        for (int k = 0; k < TRENCH_PROBE_OFFS.length; k++) {
            double d = ww + TRENCH_PROBE_OFFS[k];
            double h = preHydroHeight(cx + nx * d, cz + nz * d);
            if (h >= thr) {
                double frac = Math.max(0.0, Math.min(1.0, (thr - hPrev) / Math.max(1e-6, h - hPrev)));
                return dPrev + (d - dPrev) * frac;
            }
            dPrev = d;
            hPrev = h;
        }
        if (extraStep > TRENCH_PROBE_OFFS[TRENCH_PROBE_OFFS.length - 1]) {
            double d = ww + extraStep;
            double h = preHydroHeight(cx + nx * d, cz + nz * d);
            if (h >= thr) {
                double frac = Math.max(0.0, Math.min(1.0, (thr - hPrev) / Math.max(1e-6, h - hPrev)));
                return dPrev + (d - dPrev) * frac;
            }
        }
        return -1.0;
    }

    private static final int TRENCH_BFS_R = 14;
    private static final double TRENCH_BFS_STEP = 8.0;
    private static final int[] BFS_DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] BFS_DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    /**
     * Wave 5: 侧向 2D 360° 8 连通 BFS 封闭断层深槽判定（先走快速 1D 法向预筛，再在 ±112 格、步长 8 格网格上验证无 360° 鞍部/半地堑泄漏）。
     * 仅在所有低洼格（preHydroHeight < surf + 0.5 且 distToPiece > ww + 1.5）被天然山壁与本河主槽完全围闭时返回该侧外扩半宽，否则 0。
     */
    private static double enclosedTrenchSideExtra2D(Poly pl, double cpx, double cpz, double nx, double nz, double ww, double surf) {
        double thr = surf + 0.5;
        double w1d = probeOneSideWall(cpx, cpz, nx, nz, ww, thr, 0.0);
        if (w1d <= ww + 1e-6) return 0.0;

        final int R = TRENCH_BFS_R;
        final int W = 2 * R + 1;
        final double STEP = TRENCH_BFS_STEP;
        double sx = cpx + nx * (ww + 4.0);
        double sz = cpz + nz * (ww + 4.0);
        int si = R + (int) Math.round((sx - cpx) / STEP);
        int sj = R + (int) Math.round((sz - cpz) / STEP);
        if (si <= 0 || si >= W - 1 || sj <= 0 || sj >= W - 1) return 0.0;
        double baseX = sx - (si - R) * STEP;
        double baseZ = sz - (sj - R) * STEP;

        double[] tmp = new double[2];
        closestOnPoly(pl, sx, sz, tmp);
        double dStart = Math.sqrt(tmp[0]);
        double chanWall = ww + 1.5;
        double maxDistLim = ww + 108.0;
        if (dStart <= chanWall || dStart > maxDistLim) return 0.0;
        double hStart = preHydroHeight(sx, sz);
        if (hStart >= thr) return 0.0;

        int nCells = W * W;
        boolean[] vis = new boolean[nCells];
        int[] queue = new int[nCells];
        double[] qD = new double[nCells];
        double[] qH = new double[nCells];
        int qHead = 0, qTail = 0;
        int startIdx = sj * W + si;
        vis[startIdx] = true;
        queue[qTail] = startIdx;
        qD[qTail] = dStart;
        qH[qTail] = hStart;
        qTail++;

        double maxReach = Math.max(dStart, w1d);
        boolean checkMid = ww <= 5.0;

        while (qHead < qTail) {
            int cur = queue[qHead];
            double dCur = qD[qHead];
            double hCur = qH[qHead];
            qHead++;
            int ci = cur % W;
            int cj = cur / W;
            double gx = baseX + (ci - R) * STEP;
            double gz = baseZ + (cj - R) * STEP;
            if (dCur > maxReach) maxReach = dCur;

            for (int dir = 0; dir < 8; dir++) {
                int ni = ci + BFS_DX[dir];
                int nj = cj + BFS_DZ[dir];
                if (ni < 0 || ni >= W || nj < 0 || nj >= W) return 0.0;
                int nIdx = nj * W + ni;
                if (vis[nIdx]) continue;
                double ngx = baseX + (ni - R) * STEP;
                double ngz = baseZ + (nj - R) * STEP;
                if (checkMid && dCur < ww + 14.0) {
                    closestOnPoly(pl, 0.5 * (gx + ngx), 0.5 * (gz + ngz), tmp);
                    if (Math.sqrt(tmp[0]) <= chanWall) continue;
                }
                closestOnPoly(pl, ngx, ngz, tmp);
                double dNb = Math.sqrt(tmp[0]);
                if (dNb <= chanWall) {
                    vis[nIdx] = true;
                    continue;
                }
                double hNb = preHydroHeight(ngx, ngz);
                if (hNb >= thr) {
                    vis[nIdx] = true;
                    if (dNb > dCur) {
                        double frac = Math.max(0.0, Math.min(1.0, (thr - hCur) / Math.max(1e-6, hNb - hCur)));
                        double dCross = dCur + (dNb - dCur) * frac;
                        if (dCross > maxReach) maxReach = dCross;
                    }
                    continue;
                }
                if (ni == 0 || ni == W - 1 || nj == 0 || nj == W - 1 || dNb > maxDistLim) {
                    return 0.0;
                }
                vis[nIdx] = true;
                queue[qTail] = nIdx;
                qD[qTail] = dNb;
                qH[qTail] = hNb;
                qTail++;
            }
        }
        return Math.min(TRENCH_MAX_EXTRA, Math.max(0.0, maxReach + 6.0 - ww));
    }

    /** 单条河段刻出的谷面：河槽（抛物线）/ 泛滥平原（平）/ 谷壁；谷外 = 原地形。 */
    static double carve(State st, Channel ch, double h1) {
        double f = ch.endFade;
        double carveFloor = WET_SEA;
        if (Double.isFinite(ch.level)) carveFloor = Math.min(carveFloor, ch.level);
        if (Double.isFinite(ch.vlevel)) carveFloor = Math.min(carveFloor, ch.vlevel);
        if (h1 < carveFloor) {
            f *= sstep01((h1 - (carveFloor - 3.0)) / 3.0);
        }
        double[] cq = CARVE_Q.get();
        double coneW = MacroTerrain.youngVolcanoMask(cq[0], cq[1]);
        if (coneW > 0.0) {
            double lvBase = Double.isFinite(ch.level) ? ch.level : SEA;
            double cutD = Math.max(0.0, h1 - lvBase);
            double effCut = Math.min(cutD, 90.0);
            double rampStart = Math.max(1.0, ch.width) + 10.0 + 0.25 * effCut;
            double rampSpan = Math.max(48.0, 1.35 * effCut);
            double outW = sstep01((ch.dist - rampStart) / rampSpan);
            f *= (1.0 - coneW * outW);
        }
        double out = h1;
        if (f > 0) {
            double hIn = carveInner(st, ch, h1);
            if (ch.backRise > 0.0 && hIn < h1) {
                double lvRef = Double.isNaN(ch.vlevel) ? ch.level : Math.min(ch.level, ch.vlevel);
                double ww = Math.max(1.0, ch.width);
                double uClose = 1.0 - sstep01((ch.dist - ww - 24.0) / Math.max(48.0, 2.0 * ww));
                double uBed = Math.min(1.0, ch.dist / ww);
                double bedFactor = 1.0 - uBed * uBed;
                double hBackFar = lvRef - ch.depth - 2.0 + ch.backRise;
                double hBackNear = lvRef - ch.depth * bedFactor * bedFactor + ch.backRise;
                double hBack = hBackFar + (hBackNear - hBackFar) * uClose;
                double k = Math.min(12.0, ch.backRise);
                double tSm = k > 1e-9 ? Math.max(0.0, k - Math.abs(hIn - hBack)) / k : 0.0;
                hIn = Math.min(h1, Math.max(hIn, hBack) + tSm * tSm * k * 0.25);
            }
            out = f >= 1.0 ? hIn : h1 + (hIn - h1) * f;
        }
        return out;
    }

    private static double carveInner(State st, Channel ch, double h1) {
        double fj = ch.fj;
        if (fj <= 0) return carveRiver(st, ch, h1, valleyHalfWidthRiver(ch, h1));
        if (fj >= 1) {
            double vf = valleyHalfWidthFjord(ch, h1);
            return ch.vdist >= vf && ch.dist >= vf ? h1 : carveFjord(st, ch, h1, vf);
        }
        double vw = valleyHalfWidth(ch, h1);
        double hf = ch.vdist >= vw && ch.dist >= vw ? h1 : carveFjord(st, ch, h1, vw);
        double hr = carveRiver(st, ch, h1, vw);
        return hr + (hf - hr) * fj;
    }

    /** C1 平滑斜坡倒角：dOut<=0 为 0 且导数为 0，dOut>=a 导数严格为 1（无过冲）。 */
    private static double slopeFilletC1(double dOut, double a) {
        if (dOut <= 0.0) return 0.0;
        return dOut < a ? (0.5 * dOut * dOut / a) : (dOut - 0.5 * a);
    }

    /** C1 单调抬升饱和函数：L<=14 恒等，L>14 双曲平滑渐近至 18，导数严格 ∈ (0, 1]（绝不放大山坡梯度）。 */
    private static double satEmbankLift(double lift) {
        if (lift <= 0.0) return 0.0;
        final double l0 = 14.0, rSat = 4.0;
        if (lift <= l0) return lift;
        double ex = lift - l0;
        return l0 + rSat * ex / (rSat + ex);
    }

    /** C1 二次平滑最大值：|a-b|>=k 时精确等于 max(a,b)，导数严格 ∈ [0, 1] 且和为 1。 */
    private static double softMaxC1(double a, double b, double k) {
        if (k <= 1e-9) return Math.max(a, b);
        double h = Math.max(0.0, k - Math.abs(a - b)) / k;
        return Math.max(a, b) + 0.25 * k * h * h;
    }

    /** C1 平滑非负减法：drop<=0 返回 lift；drop>=lift+1 精确归零，导数 ∂/∂lift∈[0,1]、∂/∂drop∈[-1,0]。 */
    private static double softSubC1(double lift, double drop) {
        if (drop <= 0.0) return lift;
        if (lift <= 0.0) return 0.0;
        double k = Math.min(1.0, drop);
        return softMaxC1(0.0, lift - drop, k);
    }

    /** C1 单调坡度 V 型河岸抬升曲线：d=0 处坡度 s0，d=6 处平滑升至 s1，全段导数严格 ∈ [s0, s1] 无过冲。 */
    private static double bankVRise(double d, double s0, double s1) {
        if (d <= 0.0) return 0.0;
        return d <= 6.0 ? d * (s0 + (s1 - s0) * (d / 12.0)) : 3.0 * (s0 + s1) + (d - 6.0) * s1;
    }

    /** 普通河谷剖面。 */
    private static double carveRiver(State st, Channel ch, double h1, double valleyW) {
        if (ch.vdist >= valleyW && ch.dist >= valleyW) return h1;
        double ww = Math.max(1.0, ch.width);
        double baseSea = Math.min(SEA, ch.level);
        double seaRamp = ch.subSeaBasin ? 1.0 : (ch.level < SEA - 0.5 ? 1.0 : sstep01((ch.level - SEA - 0.5) / 2.5));
        double seaZero = ch.subSeaBasin ? 0.0 : (Math.abs(ch.level - SEA) <= 1e-4 ? 1.0 : 0.0);
        double steepSea = ch.subSeaBasin ? 1.0 : (ch.level < SEA - 0.5 ? 1.0 : sstep01((ch.level - SEA - 1.5) / 6.0));
        double wallRamp = sstep01((h1 - baseSea - 1.0) / 3.0);
        double sInc = ch.slopeInc * seaRamp;
        double steepRiv = Math.max(sstep01((ch.segSlope - 0.08) / 0.24), ch.fallSteep) * wallRamp * steepSea;
        double fallFaceW = ch.wash ? 0.0 : sstep01((ch.fallSteep - 0.30) / 0.30) * sstep01((ch.fallSlope - 0.18) / 0.72);
        double fallNearW = fallFaceW * (1.0 - sstep01((Math.max(0.0, ch.dist - ww) - 10.0) / 14.0));
        double fallLipExtra = fallNearW * Math.min(1.10, 0.35 * ch.fallSlope);
        double qScale = sstep01((ch.depth - 1.8) / 4.0);
        double cutBankRise = (0.58 + 1.32 * qScale) * (0.88 + 0.12 * ch.relief);
        double fpRiseBase = Math.max(0.45 * seaRamp, cutBankRise * (0.45 + 0.55 * seaRamp)) + 0.22 * sInc;
        double fpRise = fpRiseBase + 0.35 * steepRiv;
        double sh = ch.shoal(st) * (1.0 - ch.bedMorph);
        if (!Double.isNaN(ch.vlevel) && ch.vlevel > ch.level + 1.5) {
            sh *= 1.0 - sstep01((ch.vlevel - ch.level - 1.5) / 2.5);
        }
        sh *= (1.0 - 0.55 * sInc) * (1.0 - steepRiv);
        double base = ch.vlevel + fpRise;
        // 凸岸点坝侧始终齐平水面 (+0)，凹岸冲刷侧随水深/流量 qScale 平滑抬升；仅在 d=ww 保留 <=0.16*sInc*(1-sh) 防溢余量
        double bankLow = ch.level - 0.55 * seaZero
            + (0.04 + 0.10 * (1.0 - sh) * (0.4 + 0.6 * qScale) + 0.16 * sInc * (1.0 - sh)) * seaRamp
            + 0.18 * steepRiv * (1.0 - sh) + fallLipExtra;
        double edge = Math.max(bankLow, ch.level + fpRise * (1.0 - 0.80 * sh) + fallLipExtra);
        double bankW = (2.8 + 1.0 * qScale + 1.2 * sInc) * (1.0 + 1.8 * sh);
        double embLv = Double.isFinite(ch.embankLevel) ? ch.embankLevel : ch.level;
        double lvFade = sstep01((embLv - (SEA + 0.5)) / 0.5);
        double fallFade = 1.0 - sstep01((ch.fallSteep - 0.25) / 0.35);
        double backDrop = ch.backDist > 0.0 ? 0.60 * slopeFilletC1(ch.backDist, 4.0) : 0.0;
        if (ch.dist <= ww) {
            double t = ch.dist / ww;
            double bed = com.wegener.erosion.Drainage.carveBed(ch.dist, ww, ch.level, ch.depth, sh);
            if (ch.islEnv > 0.0 && !ch.wash && ch.bedMorph < 0.5) {
                double eIsl = ch.islEnv;
                double wIsl = ch.islHalfW;
                double yc = ch.islOffset;
                double y = Math.max(-ww, Math.min(ww, ch.islSignedY));
                double yR = yc - wIsl;
                double yL = yc + wIsl;
                double wNeg = Math.max(2.0, yR + ww);
                double wPos = Math.max(2.0, ww - yL);
                double cNeg = 0.5 * (-ww + yR);
                double cPos = 0.5 * (yL + ww);
                double wMain = Math.max(wNeg, wPos);
                double wSide = Math.min(wNeg, wPos);
                double gamma2 = 1.0 - 0.25 * eIsl;
                double w0Tot = 2.0 * Math.max(1.0, ch.islWBase);
                double dMean0 = Math.max(0.5, ch.islDMean0);
                double dMainMean = dMean0 * Math.pow(w0Tot / Math.max(1.0, wMain + wSide * Math.pow(gamma2, 5.0 / 3.0)), 0.6);
                double dSideMean = gamma2 * dMainMean;
                double depthMain = Discharge.thalwegDepth(dMainMean);
                double depthSide = Discharge.thalwegDepth(dSideMean);
                double depthNeg = yc >= 0.0 ? depthMain : depthSide;
                double depthPos = yc >= 0.0 ? depthSide : depthMain;
                double bedChute;
                if (y < yR) {
                    bedChute = com.wegener.erosion.Drainage.carveBed(Math.abs(y - cNeg), 0.5 * wNeg, ch.level, depthNeg, y < cNeg ? sh : 0.65);
                } else if (y > yL) {
                    bedChute = com.wegener.erosion.Drainage.carveBed(Math.abs(y - cPos), 0.5 * wPos, ch.level, depthPos, y > cPos ? sh : 0.65);
                } else {
                    bedChute = ch.level - 1.0;
                }
                double subBarW = sstep01(eIsl / 0.14);
                double bedWater = bed + (bedChute - bed) * subBarW;
                double yRel = Math.abs(y - yc);
                double emergE = sstep01((eIsl - 0.14) / 0.56);
                double crestH = ch.islCrestMax * emergE;
                double skirtW = Math.min(2.8, 0.35 * wSide);
                if (yRel <= wIsl) {
                    double r = yRel / Math.max(0.5, wIsl);
                    double dome = 1.0 - r * r;
                    double micro = 0.0;
                    if (emergE > 1e-4) {
                        double[] cqIsl = CARVE_Q.get();
                        double mAmp = Math.min(0.22, 0.35 * crestH);
                        micro = mAmp * com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0x151A0L, cqIsl[0], cqIsl[1], 14.0, 2, 0.5) * dome * emergE;
                    }
                    double hEdge = bed + (ch.level - bed) * subBarW;
                    bed = hEdge + (crestH + micro) * dome;
                } else if (yRel < wIsl + skirtW) {
                    double dShore = yRel - wIsl;
                    double uSk = dShore / Math.max(0.5, skirtW);
                    double hEdge = bed + (ch.level - bed) * subBarW;
                    double drop = Math.max(0.0, hEdge - bedWater);
                    double sStart = 2.0 * crestH / Math.max(1.5, wIsl);
                    double m0 = Math.min(2.5 * drop, sStart * skirtW);
                    double u2 = uSk * uSk, u3 = u2 * uSk;
                    bed = hEdge - drop * (3.0 * u2 - 2.0 * u3) - m0 * (u3 - 2.0 * u2 + uSk);
                } else {
                    bed = bedWater;
                }
            }
            double br = ch.bedMorph < 1.0 ? braid(st, ch, ww) * (1.0 - ch.bedMorph) : 0.0;
            if (br > 0) {
                // Wave 4D：流线型纺锤辫状心滩（L:W ≈ 4:1，沿水流切向 5 点方向平均消除原 16m 各向同性圆包）
                // + 平滩洪水位约束（顶高 <= bankLow，绝不高于两岸）+ 深泓/贴岸双侧平滑入水（C1 根除 d=w 断崖）
                double shallow0 = ch.level - Math.max(0.85, 0.55 * ch.depth * (1.0 - t * t));
                double bankBlend = 1.0 - sstep01((t - 0.82) / 0.18);
                double shallow = bed + (shallow0 - bed) * bankBlend;
                double[] cq = CARVE_Q.get();
                double btx = ch.tx, btz = ch.tz;
                double n0 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0], cq[1], 16.0, 2, 0.5);
                double nP1 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] + 9.0 * btx, cq[1] + 9.0 * btz, 16.0, 2, 0.5);
                double nM1 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] - 9.0 * btx, cq[1] - 9.0 * btz, 16.0, 2, 0.5);
                double nP2 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] + 18.0 * btx, cq[1] + 18.0 * btz, 16.0, 2, 0.5);
                double nM2 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] - 18.0 * btx, cq[1] - 18.0 * btz, 16.0, 2, 0.5);
                double n = (0.28 * n0 + 0.24 * (nP1 + nM1) + 0.12 * (nP2 + nM2)) * 1.65;
                double outerTaper = 1.0 - sstep01((t - 0.66) / 0.30);
                double bar = sstep01((n - 0.08) / 0.34) * outerTaper;
                double barCrest = Math.min(Math.max(ch.level + 0.25, edge - 0.15), ch.level + 0.55);
                bed += (shallow - bed) * br + br * bar * Math.max(0.0, barCrest - shallow);
            }
            double bedCap = (ch.islEnv > 0.0 && bed > ch.level)
                ? Math.max(h1, ch.level + 1.35 * sstep01((bed - ch.level) / 0.35))
                : h1;
            double bedOut = Math.min(bedCap, bed);
            if (!ch.wash && ch.bedMorph < 0.5 && lvFade > 1e-4 && fallFade > 1e-4 && !ch.subSeaBasin && bed > bedOut) {
                double[] cqLev = CARVE_Q.get();
                double nearLk = nearWetLakeLevel(st, cqLev[0], cqLev[1]);
                double lakeFade = Double.isNaN(nearLk) ? 1.0 : sstep01((embLv - nearLk - 0.5) / 1.5);
                if (lakeFade > 1e-4) {
                    double bedMorphFade = 1.0 - sstep01((ch.bedMorph - 0.25) / 0.25);
                    double rw = Math.max(ww, ch.slackMaxW);
                    double wSlack = sstep01((Math.max(0.0, rw - ww) - 1.5) / 3.5);
                    double wBed = fallFade * lvFade * lakeFade * bedMorphFade * (1.0 - wSlack);
                    if (wBed > 1e-4) {
                        double bedTarget = com.wegener.erosion.Drainage.carveBed(ch.dist, ww, embLv, ch.depth, sh);
                        double bedLift = softSubC1(satEmbankLift(bedTarget - bedOut), backDrop);
                        if (bedLift > 0.0) {
                            bedOut = bedOut + bedLift * wBed;
                        }
                    }
                }
            }
            return bedOut;
        }
        double normalH;
        if (ch.dist <= ww + bankW) {
            double u = (ch.dist - ww) / bankW;
            double washBank = Math.min(h1, ch.level - 1 + (edge - ch.level + 1) * u);
            if (ch.wash || ch.bedMorph >= 1.0) {
                normalH = washBank;
            } else {
                double rivBank = Math.min(h1, bankLow + (edge - bankLow) * sstep01(u));
                normalH = ch.bedMorph > 0.0 ? rivBank + (washBank - rivBank) * ch.bedMorph : rivBank;
            }
        } else {
            // 0080n：谷底 = 整条蜿蜒带 + 河槽/岸/泛滥平原，按到平滑中线的距离量；河在平坦谷底里蜿蜒，谷坡不跟着每个弯走
            //（原先整条谷都按到蜿蜒河道的距离刻，宽谷里距离场处处折角 → 谷壁成放射状细纹）
            double cut = Math.max(0, h1 - base);
            double rawFpW = floorHalfWidth(ch);
            double inciseW = sstep01((cut - 2.2) / 7.0) * (1.0 - ch.fj) * wallRamp;
            double deepCutW = sstep01((cut - 10.0) / 18.0);
            double beltShrink = 0.55 + 0.30 * deepCutW;
            double tightFpW = Math.min(rawFpW, ch.belt * (1.0 - beltShrink * inciseW) + Math.max(1.0, ww) + bankW + (1.0 - 0.70 * inciseW) * FP_W * (ch.vwidth > 0 ? ch.vwidth : ww));
            double fpW = clampFloorHalfWidth(rawFpW + (tightFpW - rawFpW) * inciseW, valleyW, cut);
            if (ch.headPin < 1.0) {
                double springFpW = Math.max(1.0, ww) + bankW + 4.0;
                if (fpW > springFpW) {
                    fpW = springFpW + (fpW - springFpW) * ch.headPin;
                }
            }
            double fallGorgeW = ch.wash ? 0.0 : sstep01((ch.fallSteep - 0.15) / 0.35) * wallRamp * (1.0 - ch.bedMorph);
            if (fallGorgeW > 1e-4) {
                double gorgeFpW = Math.min(fpW, Math.max(1.0, ww) + bankW + 2.5);
                fpW = clampFloorHalfWidth(fpW + (gorgeFpW - fpW) * fallGorgeW, valleyW, cut);
            }
            double bw = (BEACH_W + BEACH_WQ * ww) * sh;
            double dOut = ch.dist - ww - bankW;
            double wideFpW = sstep01((fpW - 36.0) / 48.0);
            double shallowCutW = 1.0 - sstep01((cut - 4.0) / 8.0);
            double crownFrac = cut > 0.0 ? 0.55 * (1.0 - ch.fj) * wideFpW * shallowCutW : 0.0;
            double fpTop = base + cut * crownFrac;
            double remCut = Math.max(0.0, h1 - fpTop);
            double valH;
            if (cut <= 0.0) {
                valH = base;
            } else if (ch.vdist <= fpW) {
                if (crownFrac <= 1e-5) {
                    valH = base;
                } else {
                    double innerFlat = Math.min(fpW * 0.35, Math.max(ww + bankW + 16.0, 24.0));
                    double uFp = fpW > innerFlat + 1e-4 ? sstep01((ch.vdist - innerFlat) / (fpW - innerFlat)) : 0.0;
                    valH = base + (fpTop - base) * uFp;
                }
            } else {
                double vt = Math.min(1, (ch.vdist - fpW) / Math.max(1e-6, valleyW - fpW));
                double k = canyon(ch, cut);
                double smooth = remCut * vt * vt * (3 - 2 * vt);                 // 普通谷坡：S 形（C1 衔接 fpTop）
                double steep = remCut * (0.55 * vt + 0.45 * sstep01(vt));        // 深切：下凹麓坡接陡腰与圆滑肩部，杜绝单调匀坡
                // 干旱沉积岩峡谷台阶（科罗拉多/大峡谷型水平岩层）：读取 Geology 共享非等距沉积/碳酸盐地层序列，
                // 仅在未强烈造山褶皱且非火山/严寒区生效，保证与恶地/桌山岩层及崖壁材质同源对齐
                double kt = ch.arid * sstep01((cut - 10.0) / 14.0);
                if (kt > 0.0) {
                    double[] cq = CARVE_Q.get();
                    double[] gl = com.wegener.terrain.Relief.geology(cq[0], cq[1]);
                    double[] g = com.wegener.terrain.Geology.at(cq[0], cq[1]);
                    double strataW = com.wegener.terrain.Geology.strataWeightFrom(
                        g[com.wegener.terrain.Geology.SED], g[com.wegener.terrain.Geology.CARBONATE],
                        g[com.wegener.terrain.Geology.FOLDBELT], g[com.wegener.terrain.Geology.VOLC], gl[0]);
                    double wTerr = kt * strataW * sstep01((gl[5] - 1.0) / 5.0) * 0.85;
                    if (wTerr > 1e-3) {
                        double delta = com.wegener.terrain.Geology.strataBenchDelta(cq[0], cq[1], fpTop + steep);
                        double slopeTaper = sstep01(vt / 0.12) * (1.0 - sstep01((vt - 0.85) / 0.15));
                        double terr = Math.max(0.0, Math.min(remCut, steep + delta * slopeTaper));
                        steep = steep + (terr - steep) * wTerr;
                    }
                }
                valH = fpTop + smooth + (steep - smooth) * k;
            }
            double diff = Math.abs(valH - edge);
            double rampMul = 1.65 - 0.80 * ch.arid;
            double rampMax = 280.0 - 232.0 * ch.arid;
            double rampNormal = Math.max(bw, Math.max(Math.min(18.0, 12.0 + 0.5 * ww), Math.min(rampMax, diff * rampMul)));
            double outSpan = Math.min(200.0 - 180.0 * ch.arid, Math.max(6.0, diff * (1.55 - 0.90 * ch.arid)));
            double outerV = Math.max(fpW, valleyW - outSpan);
            double uOutLinear = rampC1((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV));
            double uOutCurve = sstep01((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV));
            double humidW = 0.45 * (1.0 - sstep01((ch.arid - 0.15) / 0.35));
            double uOut = uOutLinear + (uOutCurve - uOutLinear) * humidW;
            if (valH < edge) {
                double negW = sstep01((edge - valH) / 2.0);
                uOut *= 1.0 - negW * (1.0 - sstep01((dOut - 4.0) / 12.0));
            }
            double remV = Math.max(0.0, valleyW - ch.vdist);
            uOut *= rampC1(dOut / Math.max(1e-6, Math.min(rampNormal, dOut + remV)));
            double uRampN = rampC1(dOut / rampNormal);
            double uCurveN = sstep01(dOut / rampNormal);
            double uLat = uRampN + (uCurveN - uRampN) * humidW;
            if (fallNearW > 1e-4 && valH > edge) {
                double rampFall = Math.min(rampNormal, Math.max(12.0, diff * 0.85));
                double uRampF = rampC1(dOut / rampFall);
                double uCurveF = sstep01(dOut / rampFall);
                double uLatFall = uRampF + (uCurveF - uRampF) * humidW;
                uLat += (uLatFall - uLat) * fallNearW;
            }
            double u = Math.max(uLat, uOut);
            double fpSlow = edge + (valH - edge) * u;
            double fp = fpSlow;
            if (edge <= valH && valH - edge < fpRiseBase + 2.5 && ch.vdist < fpW + Math.max(4.0, fpW * 0.25)) {
                double tDiff = 1.0 - sstep01(((valH - edge) - (fpRiseBase + 0.5)) / 2.0);
                double tDist = 1.0 - sstep01((ch.vdist - fpW) / Math.max(4.0, fpW * 0.25));
                double tFlat = tDiff * tDist;
                if (tFlat > 0.0) {
                    double effBw = Math.max(bw, 4.0);
                    double fpFast = Math.min(valH, edge + (valH - edge) * sstep01(dOut / effBw));
                    fp = fpSlow + (fpFast - fpSlow) * tFlat;
                }
            }
            normalH = Math.min(h1, fp);
        }
        double fallGorgeV = ch.wash ? 0.0 : sstep01((ch.fallSteep - 0.15) / 0.35) * wallRamp;
        double vCutSteep = Math.max(sInc * steepSea, Math.max(steepRiv, Math.max(fallNearW, 0.85 * fallGorgeV)));
        double cutLoc = Math.max(0.0, h1 - ch.level);
        double vCutInc = sstep01((cutLoc - 2.2) / 16.0) * (1.0 - ch.fj) * wallRamp;
        double vCutW = Math.max(vCutSteep, vCutInc) * (1.0 - ch.bedMorph);
        double out = normalH;
        if (!ch.wash && vCutW > 1e-4) {
            double dFromWater = ch.dist - ww;
            double vDelay = (1.0 - fallNearW) * (0.8 + 1.4 * sh);
            double dWall = fallNearW > 0.99 ? dFromWater : slopeFilletC1(dFromWater - vDelay, 2.0);
            double vWallSlope = 0.48 * sInc + 0.42 * steepRiv;
            double incS0 = (0.22 - 0.10 * sh) * (1.0 - sInc * 0.5);
            double incS1 = (0.36 - 0.12 * sh) * (1.0 - sInc * 0.5);
            double s0 = Math.max(vCutInc > 1e-4 ? incS0 : 0.0, 0.38 * vWallSlope) + 1.15 * fallNearW * Math.min(1.5, 0.40 * ch.fallSlope);
            double s1 = Math.max(vCutInc > 1e-4 ? incS1 : 0.0, 0.76 * vWallSlope) + 1.45 * fallNearW * Math.min(1.8, 0.45 * ch.fallSlope);
            double vMax = 10.0 + 12.0 * fallNearW;
            double vRise = vMax * Math.tanh(bankVRise(dWall, s0, s1) / vMax);
            double vTarget = Math.min(h1, Math.max(normalH, bankLow + vRise));
            out = normalH + (vTarget - normalH) * vCutW;
        }
        // Wave 5 + 0.8.1: 几何有界 1:5 C1 平滑天然河堤，严格以原生环境地形 h1 < rimTarget 的 C1 真洼地权重 depGate 门控
        //（h1 >= rimTarget 的正常河流零抬升，绝不误垫平齐点坝；真洼地 h1 <= embLv - 0.35 保持 100% 封闭且 |∂h/∂h1| <= 0.92 < 1）
        if (!ch.wash && ch.bedMorph < 0.5 && ch.dist > ww && lvFade > 1e-4 && fallFade > 1e-4 && !ch.subSeaBasin) {
            double rimTarget = embLv + 0.55;
            double depGate = sstep01((rimTarget - h1) / 0.90);
            if (depGate > 1e-4 && out < rimTarget) {
                double[] cqLev = CARVE_Q.get();
                double nearLk = nearWetLakeLevel(st, cqLev[0], cqLev[1]);
                double lakeFade = Double.isNaN(nearLk) ? 1.0 : sstep01((embLv - nearLk - 0.5) / 1.5);
                if (lakeFade > 1e-4) {
                    double bedMorphFade = 1.0 - sstep01((ch.bedMorph - 0.25) / 0.25);
                    double wGate = fallFade * lvFade * lakeFade * bedMorphFade * depGate;
                    if (wGate > 1e-4) {
                        double rw = Math.max(ww, ch.slackMaxW);
                        double slackEx = Math.max(0.0, rw - ww);
                        double wSlack = sstep01((slackEx - 1.5) / 3.5);
                        double depPos = Math.max(0.0, rimTarget - out);

                        double hStd = out;
                        if (wSlack < 0.9999) {
                            double crestIn = ww + 3.5;
                            double crestOut = ww + 4.5;
                            double maxTailStd = Math.max(1.0, valleyW - crestOut - 0.5);
                            if (ch.dist < crestOut + maxTailStd) {
                                double rawLift;
                                double wVal = 1.0;
                                double micro = 0.0;
                                if (ch.dist <= crestIn) {
                                    double bankFloor = embLv + 0.15;
                                    double target = bankFloor + (rimTarget - bankFloor) * sstep01((ch.dist - ww) / 3.5);
                                    rawLift = Math.max(0.0, target - out);
                                } else if (ch.dist <= crestOut) {
                                    rawLift = rimTarget - out;
                                } else {
                                    double dOut = ch.dist - crestOut;
                                    double hRamp = rimTarget - 0.20 * slopeFilletC1(dOut, 4.0);
                                    double kToe = 0.8 * sstep01(dOut / 6.0);
                                    double hEnv = softMaxC1(out, hRamp, kToe);
                                    rawLift = Math.max(0.0, hEnv - out);
                                    double fadeSpan = Math.min(maxTailStd, Math.min(72.0, Math.max(12.0, maxTailStd - 16.0)));
                                    double fadeStart = Math.max(0.0, maxTailStd - fadeSpan);
                                    if (dOut > fadeStart) {
                                        wVal = 1.0 - rampC1((dOut - fadeStart) / Math.max(1.0, fadeSpan));
                                    }
                                    if (rawLift > 0.0 && wVal > 1e-4) {
                                        double microEnv = sstep01(dOut / 6.0) * sstep01(rawLift / 1.5) * wVal;
                                        if (microEnv > 1e-4) {
                                            double fbm = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xE3BA1L, cqLev[0], cqLev[1], 18.0, 2, 0.5);
                                            micro = 0.20 * fbm * microEnv * sstep01(depPos / 1.0);
                                        }
                                    }
                                }
                                double lift = softSubC1(satEmbankLift(rawLift) * wVal, backDrop) * wGate;
                                if (lift > 0.0) {
                                    hStd = Math.min(rimTarget, Math.max(out, out + lift + micro * sstep01(lift / 1.0) * wGate));
                                }
                            }
                        }

                        double hSlk = out;
                        if (wSlack > 1e-4) {
                            double crestOut = rw + 1.0;
                            double maxTailSlk = Math.max(1.0, valleyW - crestOut - 0.5);
                            if (ch.dist < crestOut + maxTailSlk) {
                                double innerW = Math.max(4.5, 0.45 * slackEx);
                                double innerStart = Math.max(ww, rw - innerW);
                                double lift = 0.0;
                                double micro = 0.0;
                                if (ch.dist <= innerStart) {
                                    lift = 0.0;
                                } else if (ch.dist <= rw) {
                                    double shape = rampC1((ch.dist - innerStart) / Math.max(1.0, rw - innerStart));
                                    lift = satEmbankLift(rimTarget - out) * shape * wGate;
                                } else if (ch.dist <= crestOut) {
                                    lift = satEmbankLift(rimTarget - out) * wGate;
                                } else {
                                    double dOut = ch.dist - crestOut;
                                    double hRamp = rimTarget - 0.20 * slopeFilletC1(dOut, 4.0);
                                    double kToe = 0.8 * sstep01(dOut / 6.0);
                                    double hEnv = softMaxC1(out, hRamp, kToe);
                                    double rawLift = Math.max(0.0, hEnv - out);
                                    double fadeSpan = Math.min(maxTailSlk, Math.min(72.0, Math.max(12.0, maxTailSlk - 16.0)));
                                    double fadeStart = Math.max(0.0, maxTailSlk - fadeSpan);
                                    double wVal = dOut > fadeStart
                                        ? (1.0 - rampC1((dOut - fadeStart) / Math.max(1.0, fadeSpan)))
                                        : 1.0;
                                    if (rawLift > 0.0 && wVal > 1e-4) {
                                        double microEnv = sstep01(dOut / 6.0) * sstep01(rawLift / 1.5) * wVal;
                                        if (microEnv > 1e-4) {
                                            double fbm = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xE3BA1L, cqLev[0], cqLev[1], 18.0, 2, 0.5);
                                            micro = 0.20 * fbm * microEnv * sstep01(depPos / 1.0);
                                        }
                                    }
                                    lift = softSubC1(satEmbankLift(rawLift) * wVal, backDrop) * wGate;
                                }
                                if (ch.dist <= crestOut && lift > 0.0) {
                                    lift = softSubC1(lift / wGate, backDrop) * wGate;
                                }
                                if (lift > 0.0) {
                                    hSlk = Math.min(rimTarget, Math.max(out, out + lift + micro * sstep01(lift / 1.0) * wGate));
                                }
                            }
                        }

                        double hEmb = hStd + (hSlk - hStd) * wSlack;
                        if (hEmb > out) out = hEmb;
                    }
                }
            }
        }
        return out;
    }

    /**
     * 0105 辫状度 0..1：山前/山间宽谷（起伏系数 0.35–0.85）、槽半宽 ≥4 格、河面高出海面 ≥8、非干河床、非峡湾——现实辫状河在
     * 冰川外缘与山前（泥沙多、坡度中等、两岸不受约束）：新西兰坎特伯雷平原、阿拉斯加、喜马拉雅山前。
     */
    static final double BRAID_WL = 16;
    private static final ThreadLocal<double[]> CARVE_Q = ThreadLocal.withInitial(() -> new double[2]);

    static double braid(State st, Channel ch, double ww) {
        if (ch.wash || ch.fj >= 0.08 || ch.fallSteep >= 1.0 || ww <= 5.5 || ch.level <= SEA + 8) return 0;
        double fjFade = 1.0 - sstep01(ch.fj / 0.08);
        double slopeFade = 1.0 - sstep01((ch.segSlope - 0.012) / 0.018);
        double tilt = Double.isFinite(ch.rawLevel) ? Math.max(0.0, ch.rawLevel - ch.level) : 0.0;
        double tiltFade = 1.0 - sstep01((tilt - 0.20) / 0.60);
        if (slopeFade <= 0.0 || tiltFade <= 0.0) return 0;
        double[] cq = CARVE_Q.get();
        double[] gl = com.wegener.terrain.Relief.geology(cq[0], cq[1]);
        double sup = Math.max(0, gl[10] - 15) * gl[11];   // 0129 改由地质产沙（抬升 × 可蚀性）驱动
        if (sup < 20) {
            double[] up = unwarp(st, ch.upX, ch.upZ);
            double[] gu = com.wegener.terrain.Relief.geology(up[0], up[1]);
            sup = Math.max(sup, 0.8 * Math.max(0, gu[10] - 15) * gu[11]);
        }
        // 产沙驱动（本地抬升×可蚀性 ∪ 全流域上游累积产沙通量）：仅在非陡峭峡谷段按供沙强度起辫；陡斜段与倾坡段收起砂砾洲防断流
        double wsSup = 26.0 * sstep01((ch.sedFlux - 10.0) / 70.0);
        sup = Math.max(sup, wsSup);
        return fjFade * sstep01((sup - 6) / 14) * (1 - sstep01((ch.relief - 0.75) / 0.1))
             * sstep01((ww - 5.5) / 2.5) * sstep01((ch.level - SEA - 8) / 8) * (1.0 - ch.fallSteep)
             * slopeFade * tiltFade * (1.0 - sstep01((ch.braidSlopeInc - 0.15) / 0.45))
             * (ch.islEnv > 0.0 ? (1.0 - sstep01(ch.islEnv / 0.14)) : 1.0);
    }

    /** 只读辫状河强度探针 ∈ [0, 1]（槽内或紧邻河岸有效），供地质锤与 /wegener info 统一探测引擎使用。 */
    public static double braidWeightAt(double x, double z) {
        State st = state();
        Channel ch = channelAt(st, x, z);
        if (ch == null) return 0.0;
        double ww = Math.max(1.0, ch.width);
        if (ch.dist > ww + 6.0) return 0.0;
        double[] cq = CARVE_Q.get();
        cq[0] = x; cq[1] = z;
        return ch.bedMorph < 1.0 ? braid(st, ch, ww) * (1.0 - ch.bedMorph) : 0.0;
    }

    private static double fjordSpurWeight(long seed, double x, double z) {
        double n1 = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xF10AD1L, x, z, 138.0, 2, 0.48);
        double n2 = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xF10AD2L, x, z, 64.0, 1, 0.50);
        return sstep01((0.68 * n1 + 0.32 * n2 + 0.12) / 1.04);
    }

    private static double fjordAlphaFlat(Channel ch) {
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double elevFlat = 1.0 - sstep01((lv - (SEA + 48.0)) / 52.0);
        // 低海拔海岸主峡湾/出口冰川槽具大冰通量与基底滑动，可跨 6°~12° 纵剖面冰阶维持宽平 U 谷底；
        // 高山陡斜冰川支谷（elevFlat→0）仍收缩平底并凸显岩壁与雪槽阶地。
        double slopeStart = 0.028 + 0.082 * elevFlat;
        double slopeSpan = 0.048 + 0.082 * elevFlat;
        return elevFlat * (1.0 - sstep01((ch.segSlope - slopeStart) / slopeSpan));
    }

    private static double fjordFloorHalfWidth(Channel ch, double h1, double valleyW) {
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double vw = ch.vwidth > 0 ? ch.vwidth : ch.width;
        double alphaFlat = fjordAlphaFlat(ch);
        double floorRatio = 0.10 + (FJORD_FLOOR - 0.10) * alphaFlat;
        double minFloor = 12.0 + (FJORD_MIN_FLOOR - 12.0) * alphaFlat;
        double beltUse = ch.belt * (0.20 + 0.50 * alphaFlat);
        double fpW = vw * (1.2 + 1.0 * alphaFlat);
        double cut = Math.max(0.0, h1 - lv);
        double minWall = cut > 0.0 ? Math.min(valleyW * 0.78, Math.max(PLAIN_RUN * sstep01(cut / 1.5), cut / 0.46)) : 14.0;
        return Math.min(Math.max(0.0, valleyW - minWall),
            beltUse + Math.max(fpW + floorRatio * Math.max(0, valleyW - beltUse - fpW), minFloor));
    }

    private static double fjordWallParam(long seed, double x, double z, double vdist, double fpW, double valleyW) {
        double wallW = Math.max(1e-6, valleyW - fpW);
        double nEdge = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xF10AD4L, x, z, 190.0, 2, 0.5);
        double effOuter = valleyW - wallW * 0.22 * (0.5 + 0.5 * nEdge);
        double effInner = fpW + wallW * 0.10 * (0.5 - 0.5 * nEdge);
        return Math.max(0.0, Math.min(1.0, (vdist - effInner) / Math.max(1e-6, effOuter - effInner)));
    }

    /** 峡湾（冰川 U 谷）：海平面主峡湾保持宽平底与 U 槽；高山陡斜冰川谷收缩平底、以突岩壁与雪槽阶地破除单一斜坡。 */
    private static double carveFjord(State st, Channel ch, double h1, double valleyW) {
        double ww = Math.max(1.0, ch.width);
        if (ch.dist <= ww) {
            return Math.min(h1, com.wegener.erosion.Drainage.carveBed(ch.dist, ww, ch.level, ch.depth));
        }
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double alphaFlat = fjordAlphaFlat(ch);
        double fpW = fjordFloorHalfWidth(ch, h1, valleyW);
        double cut = Math.max(0.0, h1 - lv);
        double[] cq = CARVE_Q.get();
        double floorRim = (1.0 - alphaFlat) * Math.min(10.0, cut * 0.14);
        double seaRampFj = sstep01((ch.level - SEA - 0.5) / 2.5);
        double steepSeaFj = sstep01((ch.level - SEA - 1.5) / 6.0);
        double wallRampFj = sstep01((h1 - SEA - 1.0) / 3.0);
        double sIncFj = Math.max(ch.slopeInc, ch.fallSteep) * seaRampFj;
        double steepFj = Math.max(sstep01((ch.segSlope - 0.06) / 0.24), ch.fallSteep) * wallRampFj * steepSeaFj;
        double bankLiftFj = (0.45 * ch.relief + 0.45 * sIncFj) * seaRampFj + 0.55 * steepFj;
        double fallFaceW = sstep01((ch.fallSteep - 0.30) / 0.30) * sstep01((ch.fallSlope - 0.18) / 0.72);
        double fallNearW = fallFaceW * (1.0 - sstep01((Math.max(0.0, ch.dist - ww) - 10.0) / 14.0));
        double fallLipExtra = fallNearW * Math.min(1.10, 0.35 * ch.fallSlope);
        double lvFloor = lv + bankLiftFj * (1.0 - alphaFlat);
        double valH;
        if (ch.vdist <= fpW) {
            if (alphaFlat >= 0.99) {
                valH = lv;
            } else {
                double floorT = ch.vdist / Math.max(1.0, fpW);
                double uCup = floorRim * floorT * floorT;
                double moraine = (1.0 - alphaFlat) * Math.min(4.5, cut * 0.06) * sstep01((ch.dist - ww - 4.0) / 14.0)
                    * (1.0 - sstep01((floorT - 0.65) / 0.35))
                    * (0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xF10AD3L, cq[0], cq[1], 72.0, 2, 0.5));
                valH = Math.min(h1, lvFloor + uCup + moraine);
            }
        } else {
            double vt = fjordWallParam(st.seed, cq[0], cq[1], ch.vdist, fpW, valleyW);
            double sVt = sstep01(vt);
            double spur = fjordSpurWeight(st.seed, cq[0], cq[1]);
            double wallBase = Math.min(h1, lvFloor + floorRim);
            double wallCut = Math.max(0.0, h1 - wallBase);
            double deepButtressW = sstep01((wallCut - 18.0) / 24.0);
            double uCouloir = sVt * (0.45 + 0.55 * sVt);
            double uButtress = 0.10 * sVt + 0.90 * sstep01((vt - 0.14) / 0.56);
            double bench = 0.018 * Math.sin(vt * Math.PI * 3.0)
                * sstep01(vt / 0.15) * (1.0 - sstep01((vt - 0.85) / 0.15)) * (0.45 + 0.55 * (1.0 - spur)) * deepButtressW;
            double diffScale = wallCut > 1e-6 ? Math.min(1.0, 34.0 / Math.max(34.0, wallCut * 0.38)) : 1.0;
            double u = Math.max(0.0, Math.min(1.0, uCouloir + ((uButtress - uCouloir) * spur * deepButtressW + bench) * diffScale));
            valH = wallBase + wallCut * u;
        }
        double edge = Math.min(h1, ch.level + bankLiftFj + fallLipExtra);
        double baseH;
        if (Math.abs(edge - valH) <= 1e-6) {
            baseH = Math.min(h1, valH);
        } else {
            double dOut = Math.max(0.0, ch.dist - ww);
            double diff = Math.abs(valH - edge);
            double rampNormal = Math.max(12.0 + 0.5 * ww, Math.min(280.0, diff * 1.55));
            double outerV = Math.max(fpW, valleyW - Math.min(220.0, Math.max(6.0, diff * 1.55)));
            double uOut = sstep01((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV));
            if (valH < edge) {
                double negW = sstep01((edge - valH) / 2.0);
                uOut *= 1.0 - negW * (1.0 - sstep01((dOut - 4.0) / 12.0));
            }
            double uLat = sstep01(dOut / rampNormal);
            if (fallNearW > 1e-4 && valH > edge) {
                double rampFall = Math.min(rampNormal, Math.max(12.0, diff * 0.85));
                double uLatFall = sstep01(dOut / rampFall);
                uLat += (uLatFall - uLat) * fallNearW;
            }
            double blend = Math.max(uLat, uOut);
            baseH = Math.min(h1, edge + (valH - edge) * blend);
        }
        double vCutFj = Math.max((1.0 - alphaFlat) * Math.max(sIncFj * steepSeaFj, steepFj), fallNearW);
        if (vCutFj > 1e-4) {
            double dFromWater = Math.max(0.0, ch.dist - ww);
            double vSlopeFj = 0.45 * sIncFj + 0.45 * steepFj;
            double s0Fj = 0.35 * vSlopeFj + 1.15 * fallNearW * Math.min(1.5, 0.40 * ch.fallSlope);
            double s1Fj = 0.72 * vSlopeFj + 1.45 * fallNearW * Math.min(1.8, 0.45 * ch.fallSlope);
            double vMaxFj = 10.0 + 12.0 * fallNearW;
            double vRiseFj = vMaxFj * Math.tanh(bankVRise(dFromWater, s0Fj, s1Fj) / vMaxFj);
            double vTargetFj = Math.min(h1, Math.max(baseH, edge + vRiseFj));
            return baseH + (vTargetFj - baseH) * vCutFj;
        }
        return baseH;
    }

    /** 0080m / 阶段3B 岩性耦合峡谷度（0 宽缓河谷 … 1 峡谷）：干旱谷受岩性加强 + 温湿硬岩基底亦可切出陡峡。 */
    static double canyon(Channel ch, double cut) {
        double kArid = ch.arid * (0.55 + 0.45 * ch.rockHard) * sstep01((cut - 12.0) / 12.0);
        double kHard = sstep01((ch.rockHard - 0.56) / 0.28) * 0.72 * sstep01((cut - 16.0) / 22.0);
        double kDeep = 0.36 * rampC1((cut - 60.0) / 120.0);
        return Math.max(Math.max(kArid, kHard), kDeep);
    }

    static final double PLAIN_RUN = 36;   // 0080o：浅切谷坡最小铺开宽度（格）
    static final double V_SLOPE = 0.18, V_SLOPE_CANYON = 0.75;   // 0080m：谷坡"切深/半宽"——普通（~10°）/ 峡谷
    static final double BANK_W = 1.0, FP_W = 1.2;               // 0080m：岸宽 / 泛滥平原宽（×河半宽）
    static final double VALLEY_MAX = 880;                       // 方案 B 放宽谷半宽上限（< 2 粗格 1024，留足极大河摆幅与斜坡带宽；配合 buildWindow 外圈宽谷大河纳入）
    static final double WASH_VALLEY_MAX = 480;                  // 干河床谷半宽上限（严格 < 7×7 窗内 3 圈边界 1024，确保 ring=3 零损失跳过）
    static final double FP_RISE = 1.0;        // 0080k：泛滥平原高出水面（河岸 1 格）
    static final double FJORD_FLOOR = 0.4;    // 0080g：峡湾平底占谷壁宽的比例
    static final double FJORD_MIN_HALF = 64, FJORD_MIN_FLOOR = 44;   // 0080g：峡湾谷半宽 / 平底半宽下限
    static final double LAKE_DEPTH = 6.0;
    static final double LAKE_SHORE_K = 3.0;   // 0080f：湖床刻深 = min(LAKE_DEPTH, K·原水深)   // 0063m 湖床雕刻深度（P2：河槽 DEPTH_BASE=1.5 的湖版，湖=平床）

    /** 原始 pre-cap 水面（供刻槽前置层在同一未收尖高程空间比较），无水返回 NaN。 */
    public static double waterLevelRaw(double x, double z) {
        return waterLevelInternal(x, z, Double.NaN, false);
    }

    /** 水面（河/湖，已对齐全局高程软上限），无水返回 NaN。 */
    public static double waterLevel(double x, double z) {
        return waterLevelInternal(x, z, Double.NaN, true);
    }

    /**
     * 按调用方提供的真实最终地面 {@code finalBed} 判河/湖水面（灌水热路径传入 {@code MacroErosion.finalHeight}，
     * 避免被小溪/牛轭湖/火山口等后刻层掏穿几十格后仍按旧河床高度在半空灌出水柱；{@code NaN} 表示退回本层 {@link #finalHeight}）。
     */
    public static double waterLevelForBed(double x, double z, double finalBed) {
        return waterLevelInternal(x, z, finalBed, true);
    }

    private static double waterLevelInternal(double x, double z, double finalBed, boolean applyCap) {
        State st = state();
        double nw = nearWetLakeLevel(st, x, z);
        double bed = Double.NaN;
        if (!Double.isNaN(nw)) {
            bed = finalHeight(st, x, z);
            double nwRef = applyCap ? ElevationCap.softTopCap(nw) : nw;
            if (bed < nw && (Double.isNaN(finalBed) || finalBed < nwRef)) {
                double lake = lakeLevelAt(x, z, bed);
                if (!Double.isNaN(lake)) {
                    double lakeOut = applyCap ? ElevationCap.softTopCap(lake) : lake;
                    double bedRef = applyCap ? ElevationCap.softTopCap(bed) : bed;
                    // 若后置雕刻把真实地面掏穿到明显低于湖面/MacroHydro 湖底，或冲积/抬升使真实地面高于 lake 水位，则不悬空/不出水上盖
                    if (Double.isNaN(finalBed) ? bed < lake : (finalBed < lakeOut && finalBed >= bedRef - 4.0)) return lakeOut;
                }
            }
        }
        if ((Double.isNaN(finalBed) || finalBed < SEA + 15.0) && hasEnclosedBasinNear(st, cellX(x), cellZ(z))) {
            double hCheck = Double.isNaN(finalBed) ? (Double.isNaN(bed) ? (bed = finalHeight(st, x, z)) : bed) : finalBed;
            if (hCheck < SEA + 15.0) {
                double[] eq = cmemo(st).basinEqOut;
                int bk = inlandBasinInfoForBed(x, z, hCheck, eq);
                if (bk == INLAND_HIGH_OVERFLOW && Double.isFinite(eq[0]) && hCheck < eq[0]) return eq[0];
            }
        }
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        CMemo m = cmemo(st);
        int slot = slot128(qx4, qz4);
        Object mc = m.chV[slot];
        Channel ch;
        if (mc != null && m.chQx[slot] == qx4 && m.chQz[slot] == qz4) {
            if (!(mc instanceof Channel cc)) return Double.NaN;
            ch = cc;
        } else {
            long k = com.wegener.util.HashKeys.of(qx4, qz4);
            Object cached = st.chcols.get(k);
            if (cached != null) {
                m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
                if (!(cached instanceof Channel cc)) return Double.NaN;
                ch = cc;
            } else {
                long ix4 = ((long) Math.floor(x)) * 4L, iz4 = ((long) Math.floor(z)) * 4L;
                if (ix4 != qx4 || iz4 != qz4) {
                    int s0 = slot128(ix4, iz4);
                    Object c0 = (m.chV[s0] != null && m.chQx[s0] == ix4 && m.chQz[s0] == iz4)
                        ? m.chV[s0] : st.chcols.get(com.wegener.util.HashKeys.of(ix4, iz4));
                    if (c0 instanceof NullMark) return Double.NaN;
                    if (c0 instanceof Channel ch0) {
                        boolean nearWet = false;
                        for (Channel cc = ch0; cc != null; cc = cc.second) {
                            double reach = Math.max(Math.max(1.0, cc.width), cc.slackMaxW);
                            if (!cc.wash && cc.dist <= reach + 8.0) {
                                nearWet = true;
                                break;
                            }
                        }
                        if (!nearWet) return Double.NaN;
                    }
                }
                ch = channelAtIfWetHitOrTrench(st, x, z);
                if (ch == null) return Double.NaN;
            }
        }
        double bestMainSurf = Double.NaN, bestMainKey = Double.POSITIVE_INFINITY;
        double bestSlackSurf = Double.NaN, bestSlackKey = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            double ww = effWetWidth(c);
            boolean inMain = !c.wash && ww > 0.0 && c.dist < ww;
            boolean inSlack = !inMain && !c.wash && ww > 0.0 && c.slackMaxW > ww && c.dist < c.slackMaxW;
            if (!inMain && !inSlack) continue;   // 0080m：湿槽半宽 ≥ 1；0.5.0：缓流谷底低洼静水延展
            double cBed;
            if (!Double.isNaN(finalBed)) {
                cBed = finalBed;
            } else {
                if (Double.isNaN(bed)) bed = finalHeight(st, x, z);
                cBed = applyCap ? ElevationCap.softTopCap(bed) : bed;
            }
            double rawSurf = effWaterSurf(c);
            double surf = applyCap ? ElevationCap.softTopCap(rawSurf) : rawSurf;
            if (inSlack && cBed >= surf - (c.enclosedTrench ? 0.0 : 0.15)) continue;
            if (inMain && cBed >= surf) continue;
            // Wave 4F/4G: 区分“被更低邻河切穿的悬河 / 敞开大断崖”与“两侧山崖围闭的原生构造断层深槽”
            boolean hasLowerOverlap = false;
            if (ch.second != null) {
                for (Channel c2 = ch; c2 != null; c2 = c2.second) {
                    if (c2 == c || c2.wash) continue;
                    double w2 = effWetWidth(c2);
                    if (w2 > 0.0 && c2.dist < w2 + 2.0 && c2.level < rawSurf - 1.5) {
                        hasLowerOverlap = true;
                        break;
                    }
                }
            }
            boolean enclosedTrench = c.enclosedTrench && !hasLowerOverlap;
            boolean embankedMain = inMain && !hasLowerOverlap && c.bedMorph < 0.5 && c.fallSteep < 0.25
                && rawSurf > SEA + 2.5 && !c.subSeaBasin;
            // 0112 悬河 / 0134 多段重叠：主河被更深河道/溪沟切穿时顺延检查次近湿槽；封闭断层深槽与 1:5 护堤主槽保留完整水面
            double maxDepthTol = enclosedTrench
                ? (c.depth + 13.0)
                : (embankedMain ? Math.max(c.depth + 3.0, 14.5) : (c.depth + 3.0));
            if (surf - cBed > maxDepthTol) continue;
            // Wave 4E (Branch 9) + Wave 4F (Branch 1) + Wave 5: 封闭断层深槽与 1:5 护堤开放凹槽保留完整主槽水面，仅超限悬崖/瀑布收槽防悬空
            if (inMain && !enclosedTrench && rawSurf > SEA + 2.5 && !c.subSeaBasin && c.dist > 0.30 * ww) {
                double hPre = preHydroHeight(x, z);
                double cliffMargin = embankedMain ? 14.0 : (c.slackMaxW > 0.0 ? 2.6 : 1.8);
                if (hPre < rawSurf - cliffMargin) continue;
            }
            if (inMain) {
                double mKey = c.dist - ww;
                if (Double.isNaN(bestMainSurf) || mKey < bestMainKey - 0.5
                        || (Math.abs(mKey - bestMainKey) <= 0.5 && surf < bestMainSurf)) {
                    bestMainKey = mKey;
                    bestMainSurf = surf;
                }
            } else {
                double sKey = c.dist - c.slackMaxW;
                if (Double.isNaN(bestSlackSurf) || sKey < bestSlackKey - 0.5
                        || (Math.abs(sKey - bestSlackKey) <= 0.5 && surf < bestSlackSurf)) {
                    bestSlackKey = sKey;
                    bestSlackSurf = surf;
                }
            }
        }
        return !Double.isNaN(bestMainSurf) ? bestMainSurf : bestSlackSurf;
    }

    /** 0112 本列河段的峡湾度 0..1（寒带近海 U 谷），无河段 0——起伏层在峡湾谷底整片渐隐用。 */
    public static double fjordness(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        return ch == null ? 0 : ch.fj;
    }

    /** 0081a 河谷归一距离（到本段河谷中线 / 谷半宽；&lt;1 在谷内），无河段 +∞——起伏层谷内渐隐用。 */
    public static double valleyNorm(double x, double z) {
        Channel ch = bestChannelFast(state(), x, z, false, false);
        return ch == null ? Double.POSITIVE_INFINITY : ch.norm;
    }

    /** 0086 到河槽边的距离（格；无河段 +∞）——遍历重叠河段取最小槽边距离，防止主干道遮蔽支流导致误垫土坝。 */
    public static double riverEdgeDistance(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null) return Double.POSITIVE_INFINITY;
        double minEd = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            double ed = Math.max(0.0, c.dist - Math.max(1.0, c.width));
            if (ed < minEd) {
                minEd = ed;
                if (minEd <= 0.0) return 0.0;
            }
        }
        return minEd;
    }

    /**
     * 不受河谷半宽 {@code valleyHalfWidth} 截断的精确到河槽边距离查询（若 {@code > maxDist} 则返回 {@code +∞}）：
     * 专供平缓低地窄溪/湖缘/大泽避河使用，避免 {@link #riverEdgeDistance} 在谷外跃变为 {@code +∞}。
     */
    public static double nearestRiverEdgeWithin(double x, double z, double maxDist, boolean wetOnly) {
        State st = state();
        double wx = x, wz = z;
        Piece[] win = window(st, cellX(wx), cellZ(wz));
        if (win.length == 0) return Double.POSITIVE_INFINITY;
        double minEd = Double.POSITIVE_INFINITY;
        double[] out = new double[2];
        double[] hyd = new double[3];
        for (Piece pc : win) {
            if (pc.offshore || (wetOnly && pc.wash) || pc.pl == null || pc.pl.xs.length < 2) continue;
            double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
            double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
            if (Math.max(ox, oz) >= 1520.0) continue;
            Poly pl = pc.pl;
            double rBound = pc.wMax + maxDist;
            if (wx < pl.minX - rBound || wx > pl.maxX + rBound || wz < pl.minZ - rBound || wz > pl.maxZ + rBound) continue;
            int bi = closestOnPoly(pl, wx, wz, out);
            double d = Math.sqrt(out[0]), bu = out[1];
            double[] xs = pl.xs, zs = pl.zs;
            int n = xs.length;
            if (bi == 0 && bu <= 1e-6 && n >= 2) {
                double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
                double pl0 = Math.sqrt(px0 * px0 + pz0 * pz0);
                if (pl0 > 1e-6) {
                    double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                    if (backD > 0.0) {
                        double bd = ((pc.isHead && pc.headTaperWidth) ? 0.25 : 0.85) * backD;
                        d = Math.sqrt(d * d + bd * bd);
                    }
                }
            }
            if (d > pc.wMax + maxDist) continue;
            double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
            double q = Math.max(0.0, qAt(t, pc.q0, pc.q1, pc.q2, pc.jn));
            double halfW;
            if (pc.wash) {
                double wf = 1.0;
                if (pc.washHeadStart) {
                    wf *= (0.20 + 0.80 * sstep01((t - 0.04) / 0.34));
                }
                if (pc.washTermEnd) {
                    double termFade = 1.0 - sstep01((t - 0.45) / 0.51);
                    wf *= (0.25 + 0.75 * termFade);
                }
                halfW = (WASH_W0 + WASH_WQ * Math.sqrt(q)) * wf;
            } else {
                double fw;
                if (!Double.isNaN(pc.tMouth)) {
                    double dT = Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen));
                    fw = 1.0 + pc.mouthEstScale * sstep01((t - (pc.tMouth - dT)) / dT);
                } else {
                    fw = 1.0 + pc.est * t * t;
                }
                double lvPre = (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2))
                    ? (!Double.isNaN(pc.l1) ? pc.l1 : height(st, cellX(pc.p1x), cellZ(pc.p1z)))
                    : pc.nonFallLevelAt(t);
                double relief = 1.0 - ((1.0 - t) * (1.0 - t) * pl.lw0 + 2.0 * t * (1.0 - t) * pl.lw1 + t * t * pl.lw2);
                evalPieceHydraulics(pc, t, q, 0.0, lvPre, relief, 0.0, 0.0, fw, 0.0, true, hyd);
                halfW = hyd[0] + (pc.island != null ? pc.island.scourAt(t) : 0.0);
                if (pc.losingEnd && t > 0.55) {
                    double uDry = sstep01((t - 0.55) / 0.30);
                    if (uDry >= 0.98) continue;
                    double loseT = sstep01((t - 0.55) / 0.37);
                    double wWash = WASH_W0 + WASH_WQ * Math.sqrt(q);
                    halfW = (halfW + (wWash - halfW) * loseT) * (1.0 - uDry);
                }
            }
            double ed = Math.max(0.0, d - Math.max(1.0, halfW));
            if (ed < minEd) {
                minEd = ed;
                if (minEd <= 0.0) return 0.0;
            }
        }
        return minEd <= maxDist ? minEd : Double.POSITIVE_INFINITY;
    }

    /**
     * 为 MountainFastScape 负向流域解剖提供按河道水位感知的严格连续（C⁰ 逐段取最大）河岸护底抬升：
     * 仅当 {@code out0} 逼近湿河水面（{@code out0 < min(preBaseH, rwl + 2.5) + 6.0}）且距河槽边 {@code < 184} 格时，
     * 沿 {@code [24, 184]} 平滑抬升至不高于 {@code preBaseH} 且保护河岸/湿地不低于 {@code rwl + 2.5}；
     * 逐折线段评估并取 pointwise max 彻底消除弯道中轴线 {@code t} 跳变，失流河末端按 {@code 1 - uDry} 连续淡出。
     */
    public static double riverBankFloorLift(double x, double z, double preBaseH, double out0) {
        if (out0 >= preBaseH) return 0.0;
        State st = state();
        double wx = x, wz = z;
        Piece[] win = window(st, cellX(wx), cellZ(wz));
        if (win.length == 0) return 0.0;
        double bestLift = 0.0;
        double[] hyd = null;
        final double innerDist = 24.0;
        final double fadeSpan = 160.0;
        final double maxDist = innerDist + fadeSpan; // 184.0 (matches buildWindow pad)
        final double delta = 6.0;
        for (Piece pc : win) {
            if (pc.offshore || pc.wash || pc.pl == null || pc.pl.xs.length < 2) continue;
            boolean hasL = !Double.isNaN(pc.l0) && !Double.isNaN(pc.l1) && !Double.isNaN(pc.l2);
            if (hasL) {
                double maxLv = ElevationCap.softTopCap(Math.max(pc.l0, Math.max(pc.l1, pc.l2)));
                double maxFloor = Math.min(preBaseH, maxLv + 2.5);
                if (out0 >= maxFloor + delta) continue;
                double maxTarget;
                if (out0 <= maxFloor - delta) {
                    maxTarget = maxFloor;
                } else {
                    double u = out0 - (maxFloor - delta);
                    maxTarget = maxFloor + (u * u) / (4.0 * delta);
                }
                if (maxTarget > preBaseH) maxTarget = preBaseH;
                if (maxTarget - out0 <= bestLift) continue;
            }
            double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
            double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
            if (Math.max(ox, oz) >= 1520.0) continue;
            Poly pl = pc.pl;
            double rBound = pc.wMax + maxDist;
            if (wx < pl.minX - rBound || wx > pl.maxX + rBound || wz < pl.minZ - rBound || wz > pl.maxZ + rBound) continue;
            double wUb = Math.max(1.0, Math.max(pc.wMax, pc.vwMax) * 1.35);
            double rBound2 = rBound * rBound;
            double[] xs = pl.xs, zs = pl.zs, ts = pl.ts;
            int nSeg = xs.length - 1;
            int chunks = pl.chunks;
            double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
            double fallbackL = hasL ? 0.0 : (!Double.isNaN(pc.l1) ? pc.l1 : height(st, cellX(pc.p1x), cellZ(pc.p1z)));
            for (int g = 0; g < chunks; g++) {
                double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
                double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
                if (gx * gx + gz * gz >= rBound2) continue;
                int i0 = g * POLY_CHUNK, i1 = Math.min(nSeg, i0 + POLY_CHUNK);
                for (int i = i0; i < i1; i++) {
                    double ax = xs[i], az = zs[i];
                    double ex = xs[i + 1] - ax, ez = zs[i + 1] - az;
                    double l2 = ex * ex + ez * ez;
                    double bu = l2 > 1e-12 ? Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) / l2)) : 0.0;
                    double dx = wx - (ax + bu * ex), dz = wz - (az + bu * ez);
                    double d2 = dx * dx + dz * dz;
                    if (d2 >= rBound2) continue;
                    double d = Math.sqrt(d2);
                    if (i == 0 && bu <= 1e-6 && l2 > 1e-12) {
                        double backD = ((ax - wx) * ex + (az - wz) * ez) / Math.sqrt(l2);
                        if (backD > 0.0) {
                            double bd = ((pc.isHead && pc.headTaperWidth) ? 0.25 : 0.85) * backD;
                            d = Math.sqrt(d2 + bd * bd);
                            if (d >= rBound) continue;
                        }
                    }
                    double t = ts[i] + (ts[i + 1] - ts[i]) * bu;
                    double lvPre = hasL ? pc.nonFallLevelAt(t) : fallbackL;
                    double rwl = ElevationCap.softTopCap(lvPre);
                    double floor = Math.min(preBaseH, rwl + 2.5);
                    if (out0 >= floor + delta) continue;
                    double loseFade = 1.0;
                    if (pc.losingEnd && t > 0.55) {
                        double uDry = sstep01((t - 0.55) / 0.30);
                        loseFade = 1.0 - uDry;
                        if (loseFade <= 1e-6) continue;
                    }
                    double target;
                    if (out0 <= floor - delta) {
                        target = floor;
                    } else {
                        double u = out0 - (floor - delta);
                        target = floor + (u * u) / (4.0 * delta);
                    }
                    if (target > preBaseH) target = preBaseH;
                    double edLb = Math.max(0.0, d - wUb);
                    if (edLb >= maxDist) continue;
                    double wHMax = (1.0 - sstep01((edLb - innerDist) / fadeSpan)) * loseFade;
                    if (wHMax <= 1e-6 || (target - out0) * wHMax <= bestLift) continue;
                    double q = Math.max(0.0, qAt(t, pc.q0, pc.q1, pc.q2, pc.jn));
                    double fw;
                    if (!Double.isNaN(pc.tMouth)) {
                        double dT = Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen));
                        fw = 1.0 + pc.mouthEstScale * sstep01((t - (pc.tMouth - dT)) / dT);
                    } else {
                        fw = 1.0 + pc.est * t * t;
                    }
                    double relief = 1.0 - ((1.0 - t) * (1.0 - t) * pl.lw0 + 2.0 * t * (1.0 - t) * pl.lw1 + t * t * pl.lw2);
                    if (hyd == null) hyd = new double[3];
                    evalPieceHydraulics(pc, t, q, 0.0, lvPre, relief, 0.0, 0.0, fw, 0.0, true, hyd);
                    double halfW = hyd[0] + (pc.island != null ? pc.island.scourAt(t) : 0.0);
                    if (pc.losingEnd && t > 0.55) {
                        double loseT = sstep01((t - 0.55) / 0.37);
                        double wWash = WASH_W0 + WASH_WQ * Math.sqrt(q);
                        halfW = (halfW + (wWash - halfW) * loseT) * loseFade;
                    }
                    double ed = Math.max(0.0, d - Math.max(1.0, halfW));
                    if (ed >= maxDist) continue;
                    double wH = (1.0 - sstep01((ed - innerDist) / fadeSpan)) * loseFade;
                    if (wH <= 1e-6) continue;
                    double lift = (target - out0) * wH;
                    if (lift > bestLift) bestLift = lift;
                }
            }
        }
        return bestLift;
    }

    /**
     * 瓦片级 3A 河/湖水文快照：仅汇集瓦片 3×3 邻胞与 128m 光晕范围内的主河网河段与湿湖包围盒，
     * 避免 Stage-2 每个节点触发 7×7 window 构建与重复 heightMacro / finalHeight 调用。
     */
    public static final class FastScapeTileHydro {
        private final State st;
        private final Piece[] pieces;
        private final WetLake[] wetBoxes;
        private final double[] out2 = new double[2];
        private final double[] hyd3 = new double[3];

        private FastScapeTileHydro(State st, Piece[] pieces, WetLake[] wetBoxes) {
            this.st = st;
            this.pieces = pieces;
            this.wetBoxes = wetBoxes;
        }

        public void evalSink(double x, double z, double hm, double[] out4) {
            if (pieces.length == 0) {
                out4[0] = 9999.0; out4[1] = Double.NaN; out4[2] = 0.0; out4[3] = 1.0;
                return;
            }
            evalFastScapePieces(st, pieces, x, z, x, z, hm, out4, out2, hyd3);
        }

        public double lakeWaterLevel(double x, double z, double hm) {
            if (wetBoxes.length == 0) return Double.NaN;
            double nw = Double.NaN;
            for (WetLake b : wetBoxes) {
                if (b.distToBox(x, z) < LAKE_SHORE_RANGE && (Double.isNaN(nw) || b.level > nw)) {
                    nw = b.level;
                }
            }
            if (Double.isNaN(nw)) return Double.NaN;
            return hm < nw ? lakeLevelAt(x, z, hm) : Double.NaN;
        }
    }

    /** 构造瓦片 (tx, tz) 覆盖 [tx*512-128 .. (tx+1)*512+128] 所需的 3×3 河段与湿湖查询器。 */
    public static FastScapeTileHydro fastScapeTileHydro(int tx, int tz) {
        State st = state();
        double tMinX = tx * (double) CELL - 508.0;
        double tMaxX = (tx + 1) * (double) CELL + 508.0;
        double tMinZ = tz * (double) CELL - 508.0;
        double tMaxZ = (tz + 1) * (double) CELL + 508.0;
        java.util.ArrayList<Piece> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ccx = tx + dx, ccz = tz + dz;
                HCell c = cell(st, ccx, ccz);
                if (!c.river && !c.wash) continue;
                for (Piece pc : cellPieces(st, ccx, ccz)) {
                    if (pc.offshore || pc.wash || pc.pl == null || pc.pl.xs.length < 2) continue;
                    Poly pl = pc.pl;
                    if (pl.maxX < tMinX - pc.wMax || pl.minX > tMaxX + pc.wMax
                            || pl.maxZ < tMinZ - pc.wMax || pl.minZ > tMaxZ + pc.wMax) continue;
                    if (list == null) list = new java.util.ArrayList<>(16);
                    list.add(pc);
                }
            }
        }
        Piece[] pieceArr = (list == null || list.isEmpty()) ? NO_PIECES : list.toArray(NO_PIECES);
        WetLake[] wb = wetBoxesAt(st, tx, tz);
        return new FastScapeTileHydro(st, pieceArr, wb);
    }

    /**
     * 0.6.0 给 MountainFastScape Stage-1 宏瓦片使用的轻量格级河/湖汇点（仅查 512m HCell，
     * 绝不触发 window()/cellPieces()/Poly 构建）：命中常流主河格心（≤165m）或湿湖格返回对齐水面，否则 NaN。
     */
    public static double fastScapeMacroSink(double x, double z, double hm) {
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        HCell c = cell(st, cx, cz);
        if (c.lake && !c.dryLake && Double.isFinite(c.level)) {
            double lv = ElevationCap.softTopCap(c.level);
            return hm <= lv + 2.5 ? lv : Double.NaN;
        }
        if (c.river && !c.wash && Double.isFinite(c.level)) {
            double dx = x - cellCenter(cx), dz = z - cellCenter(cz);
            if (dx * dx + dz * dz <= 165.0 * 165.0) {
                return Math.max(SEA + 0.5, ElevationCap.softTopCap(c.level));
            }
        }
        return Double.NaN;
    }

    /**
     * 0.6.0 给 MountainFastScape 提供的 3A 河道汇入端元信息（零新水文求解器，直接读主河网）：
     * out4 = {riverDist(签名到水缘距离; 槽内<=0, 无河9999), riverBedH(水面对齐标高; 无河NaN),
     *         riverHalfWidth(湿槽半宽), fpFade(0谷底泛滥带 -> 1谷坡外)}。
     */
    public static void fastScapeSinkInfo(double x, double z, double[] out4) {
        State st = state();
        Piece[] win = window(st, cellX(x), cellZ(z));
        if (win.length == 0) {
            out4[0] = 9999.0; out4[1] = Double.NaN; out4[2] = 0.0; out4[3] = 1.0;
            return;
        }
        evalFastScapePieces(st, win, x, z, x, z, Double.NaN, out4, new double[2], new double[3]);
    }

    private static void evalFastScapePieces(State st, Piece[] win, double x, double z, double wx, double wz,
                                            double hmOrNaN, double[] out4, double[] out, double[] hyd) {
        final double maxDist = 140.0;
        double bestDistEdge = 9999.0;
        double bestWL = Double.NaN;
        double bestHW = 0.0;
        boolean found = false;
        for (Piece pc : win) {
            if (pc.offshore || pc.wash || pc.pl == null || pc.pl.xs.length < 2) continue;
            double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
            double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
            if (Math.max(ox, oz) >= 1520.0) continue;
            Poly pl = pc.pl;
            double rBound = pc.wMax + maxDist;
            if (wx < pl.minX - rBound || wx > pl.maxX + rBound || wz < pl.minZ - rBound || wz > pl.maxZ + rBound) continue;
            int bi = closestOnPoly(pl, wx, wz, out);
            double d = Math.sqrt(out[0]), bu = out[1];
            double[] xs = pl.xs, zs = pl.zs;
            int n = xs.length;
            if (bi == 0 && bu <= 1e-6 && n >= 2) {
                double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
                double pl0 = Math.sqrt(px0 * px0 + pz0 * pz0);
                if (pl0 > 1e-6) {
                    double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                    if (backD > 0.0) {
                        double bd = ((pc.isHead && pc.headTaperWidth) ? 0.25 : 0.85) * backD;
                        d = Math.sqrt(d * d + bd * bd);
                    }
                }
            }
            if (d > pc.wMax + maxDist) continue;
            double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
            double fw;
            if (!Double.isNaN(pc.tMouth)) {
                double fanLen = pc.seaCliffW >= 0.35
                    ? 24.0 + 18.0 * (1.0 - pc.seaCliffW)
                    : 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, pc.c.q))) + pl.amax + 36.0;
                double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
                if (proj > fanLen) {
                    double gSea = sstep01((t - (pc.tMouth - 0.22)) / 0.14);
                    double fadeSpan = pc.seaCliffW >= 0.35 ? 32.0 : 96.0;
                    if (1.0 - gSea * sstep01((proj - fanLen) / fadeSpan) <= 0.05) continue;
                }
                double dT = Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen));
                fw = 1.0 + pc.mouthEstScale * sstep01((t - (pc.tMouth - dT)) / dT);
            } else {
                fw = 1.0 + pc.est * t * t;
            }
            double q = Math.max(0.0, qAt(t, pc.q0, pc.q1, pc.q2, pc.jn));
            double lvPre;
            if (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) {
                lvPre = !Double.isNaN(pc.l1) ? pc.l1 : height(st, cellX(pc.p1x), cellZ(pc.p1z));
            } else if (pc.fallDrop > 0) {
                double uFall = (t - (pc.fallT - pc.fallHw)) / (2.0 * pc.fallHw);
                double tw = 0.25 * t + 0.75 * sstep01(uFall);
                double a0w = (1.0 - tw) * (1.0 - tw), a1w = 2.0 * tw * (1.0 - tw), a2w = tw * tw;
                lvPre = a0w * pc.l0 + a1w * pc.l1 + a2w * pc.l2;
            } else {
                lvPre = pc.nonFallLevelAt(t);
            }
            double relief = 1.0 - ((1.0 - t) * (1.0 - t) * pl.lw0 + 2.0 * t * (1.0 - t) * pl.lw1 + t * t * pl.lw2);
            evalPieceHydraulics(pc, t, q, 0.0, lvPre, relief, 0.0, 0.0, fw, 0.0, true, hyd);
            double halfW = hyd[0] + (pc.island != null ? pc.island.scourAt(t) : 0.0);
            if (pc.losingEnd && t > 0.55) {
                double uDry = sstep01((t - 0.55) / 0.30);
                if (uDry >= 0.98) continue;
                double loseT = sstep01((t - 0.55) / 0.37);
                double wWash = WASH_W0 + WASH_WQ * Math.sqrt(q);
                halfW = (halfW + (wWash - halfW) * loseT) * (1.0 - uDry);
            }
            halfW = Math.max(1.0, halfW);
            double distEdge = d - halfW;
            if (distEdge <= maxDist && (!found || distEdge < bestDistEdge)) {
                found = true;
                bestDistEdge = distEdge;
                bestHW = halfW;
                bestWL = ElevationCap.softTopCap(seaSnapFor(lvPre, pc.seaSnapFloor));
            }
        }
        if (!found) {
            out4[0] = 9999.0; out4[1] = Double.NaN; out4[2] = 0.0; out4[3] = 1.0;
            return;
        }
        double hm = Double.isNaN(hmOrNaN) ? MacroTerrain.heightMacro(x, z) : hmOrNaN;
        double cut = Math.max(0.0, hm - bestWL);
        double gorgeTight = sstep01((cut - 10.0) / 22.0);
        double fpInner = 16.0 - 11.5 * gorgeTight;
        double fpOuter = 82.0 - 58.0 * gorgeTight;
        double fpFade = sstep01((Math.max(0.0, bestDistEdge) - fpInner) / Math.max(1.0, fpOuter - fpInner));
        out4[0] = bestDistEdge;
        out4[1] = bestWL;
        out4[2] = bestHW;
        out4[3] = fpFade;
    }

    /** 返回 (x, z) 处距离 ≤ maxEdgeDist 的常流湿河道最低水面高程（忽略干河沟 wash；无湿河返回 NaN）。 */
    public static double nearestWetRiverLevel(double x, double z, double maxEdgeDist) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null) return Double.NaN;
        double minLv = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash) continue;
            double ww = effWetWidth(c);
            if (ww <= 0.0) continue;
            double ed = Math.max(0.0, c.dist - ww);
            if (ed <= maxEdgeDist) {
                double surf = ElevationCap.softTopCap(effWaterSurf(c));
                if (surf < minLv) minLv = surf;
            }
        }
        return Double.isFinite(minLv) ? minLv : Double.NaN;
    }

    /** 0083 到河谷边缘的距离（格；谷内 0，无河段 +∞）——起伏层"谷—岭"用。norm = min(dist, vdist)/谷半宽。 */
    public static double valleyEdgeDistance(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null) return Double.POSITIVE_INFINITY;
        if (ch.norm <= 1) return 0;
        double m = Math.min(ch.dist, ch.vdist);
        return m - m / ch.norm;
    }

    static final double LAKE_SHORE_RANGE = 448.0;   // < CELL (512)：在退出 3×3 窗前平滑归零，消灭 512 边界台阶

    static final class WetLake {
        final int cx, cz, genesis;
        final double level, maxDepth, shoreK, paleoFill, x0, z0, x1, z1;
        final FineLakeBasin basin;
        WetLake(int cx, int cz, double level) {
            this(cx, cz, level, LAKE_GENESIS_STANDARD, LAKE_DEPTH, LAKE_SHORE_K, level, null);
        }
        WetLake(int cx, int cz, double level, int genesis, double maxDepth, double shoreK, double paleoFill) {
            this(cx, cz, level, genesis, maxDepth, shoreK, paleoFill, null);
        }
        WetLake(int cx, int cz, double level, int genesis, double maxDepth, double shoreK, double paleoFill, FineLakeBasin basin) {
            this.cx = cx; this.cz = cz; this.level = level;
            this.genesis = genesis; this.maxDepth = maxDepth; this.shoreK = shoreK; this.paleoFill = paleoFill;
            this.basin = basin;
            this.x0 = cx * (double) CELL; this.z0 = cz * (double) CELL;
            this.x1 = x0 + CELL; this.z1 = z0 + CELL;
        }
        double distToBox(double x, double z) {
            double dx = Math.max(0, Math.max(x0 - x, x - x1));
            double dz = Math.max(0, Math.max(z0 - z, z - z1));
            return Math.sqrt(dx * dx + dz * dz);
        }
    }

    private static final WetLake[] NO_WET_LAKES = new WetLake[0];

    static WetLake[] wetBoxesAt(int cx, int cz) {
        return wetBoxesAt(state(), cx, cz);
    }

    private static WetLake[] wetBoxesAt(State st, int cx, int cz) {
        long k = key(cx, cz);
        WetLake[] cached = st.wetBoxes.get(k);
        if (cached != null) return cached;
        java.util.List<WetLake> found = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int bx = cx + dx, bz = cz + dz;
                double nb = lakeLevelOf(st, bx, bz);
                if (!Double.isNaN(nb)) {
                    if (found == null) found = new java.util.ArrayList<>(4);
                    FineLakeBasin fb = fineBasinCachedOrResolve(st, bx, bz);
                    BasinBalance eb = fb != NO_FINE_BASIN ? fb.toBalance() : lakeBasinBalance(st, bx, bz, fillLevel(st, bx, bz));
                    found.add(new WetLake(bx, bz, nb, eb.genesis(), eb.maxDepth(), eb.shoreK(), eb.fillLevel(), fb == NO_FINE_BASIN ? null : fb));
                }
            }
        }
        WetLake[] res = found == null ? NO_WET_LAKES : found.toArray(NO_WET_LAKES);
        if (st.wetBoxes.size() > CACHE_MAX) st.wetBoxes.clear();
        st.wetBoxes.put(k, res);
        return res;
    }

    /** 3×3 邻域内湿湖最高水位（仅在距湿湖格 < LAKE_SHORE_RANGE 内或落入 64m 连通湿域内生效），无湖返回 NaN。 */
    public static double nearWetLakeLevel(double x, double z) {
        return nearWetLakeLevel(state(), x, z);
    }

    private static double nearWetLakeLevel(State st, double x, double z) {
        WetLake[] boxes = wetBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double lv = Double.NaN;
        for (WetLake b : boxes) {
            boolean inReach = b.basin != null ? b.basin.sampleWetS(x, z) > 0.0 : b.distToBox(x, z) < LAKE_SHORE_RANGE;
            if (inReach && (Double.isNaN(lv) || b.level > lv)) lv = b.level;
        }
        return lv;
    }

    /**
     * 为 MountainFastScape 负向下切提供按湖面侵蚀基准面感知的严格连续（C⁰ 逐湖取最大）湖岸护底抬升：
     * 仅按水平距离衰减（d<=320 满权，[320, 504] 平滑归零）并在基准面 floor=min(preBaseH, level+0.8)
     * 之上施加双曲饱和约束，避免按高程门控的 lakeFade 乘性截断导致山坡向上突降。
     */
    public static double lakeBankFloorLift(double x, double z, double preBaseH, double out0) {
        if (out0 >= preBaseH) return 0.0;
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        boolean hasEnclosed = hasEnclosedBasinNear(st, cx, cz);
        if (boxes.length == 0 && !hasEnclosed) return 0.0;

        double drop = preBaseH - out0;
        double bestLift = 0.0;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            double lift = lakeFloorLiftForLevel(preBaseH, out0, drop, d, b.level);
            if (lift > bestLift) bestLift = lift;
        }
        if (hasEnclosed) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = cx + dx, nz = cz + dz;
                    if (!isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                        InlandBasinState s = inlandBasinState(st, nx, nz);
                        if ((s.kind() != INLAND_HIGH_OVERFLOW && s.kind() != INLAND_SUB_SEA_LAKE)
                                || !Double.isFinite(s.eqLevel())) {
                            continue;
                        }
                        double rx0 = nx * (double) CELL, rz0 = nz * (double) CELL;
                        double ddx = x < rx0 ? (rx0 - x) : (x > rx0 + CELL ? x - (rx0 + CELL) : 0.0);
                        double ddz = z < rz0 ? (rz0 - z) : (z > rz0 + CELL ? z - (rz0 + CELL) : 0.0);
                        double d = Math.hypot(ddx, ddz);
                        double lift = lakeFloorLiftForLevel(preBaseH, out0, drop, d, s.eqLevel());
                        if (lift > bestLift) bestLift = lift;
                    }
                }
            }
        }
        return bestLift;
    }

    private static double lakeFloorLiftForLevel(double preBaseH, double out0, double drop, double d, double level) {
        final double innerDist = 320.0;
        final double fadeSpan = 184.0;
        final double maxDist = innerDist + fadeSpan;
        if (d >= maxDist) return 0.0;
        double wDist = d <= innerDist ? 1.0 : (1.0 - sstep01((d - innerDist) / fadeSpan));
        double floor = Math.min(preBaseH, level + 0.8);
        double avail = Math.max(0.0, preBaseH - floor);
        double target = avail > 0.0 ? (floor + (avail * avail) / (drop + avail)) : preBaseH;
        return Math.max(0.0, (target - out0) * wDist);
    }

    private static WetLake[] dryBoxesAt(State st, int cx, int cz) {
        long k = key(cx, cz);
        WetLake[] cached = st.dryBoxes.get(k);
        if (cached != null) return cached;
        java.util.List<WetLake> found = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int bx = cx + dx, bz = cz + dz;
                double nb = dryLakeLevelOf(st, bx, bz);
                if (!Double.isNaN(nb)) {
                    if (found == null) found = new java.util.ArrayList<>(2);
                    FineLakeBasin fb = fineBasinCachedOrResolve(st, bx, bz);
                    found.add(new WetLake(bx, bz, nb, LAKE_GENESIS_SALINE_SHRINKING, LAKE_DEPTH, LAKE_SHORE_K, nb, fb == NO_FINE_BASIN ? null : fb));
                }
            }
        }
        WetLake[] res = found == null ? NO_WET_LAKES : found.toArray(NO_WET_LAKES);
        if (st.dryBoxes.size() > CACHE_MAX) st.dryBoxes.clear();
        st.dryBoxes.put(k, res);
        return res;
    }

    /**
     * 宏观干盐滩面积-高程质量守恒信息：{weight(0..1), saltCrustLevel, brineEqLevel(或 NaN), hMin, lSill}；
     * 仅基于同一套 FineLakeBasin 面积曲线导出，确保盐壳紧凑缩居盆底且残余卤水始终 ≤ 平衡等高线。
     */
    public static double[] dryLakePlayaInfo(double x, double z) {
        State st = state();
        WetLake[] boxes = dryBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return null;
        double maxW = 0.0;
        WetLake dom = null;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - sstep01(d / LAKE_SHORE_RANGE);
            if (w > maxW) {
                maxW = w;
                dom = b;
            }
        }
        if (maxW <= 0.0 || dom == null) return null;
        FineLakeBasin fb = dom.basin;
        if (fb != null && Double.isFinite(fb.playaCrustLevel)) {
            return new double[] {maxW, fb.playaCrustLevel, fb.playaEqLevel, fb.hMin, fb.lSill};
        }
        double fallbackCrust = Math.max(SEA + 2.0, dom.level - 2.6);
        return new double[] {maxW, fallbackCrust, Double.NaN, Math.max(SEA + 1.0, fallbackCrust - 2.0), dom.level};
    }

    /** 宏观干盐滩主盆质量守恒水面域：{crustLevel, brineEqLevel(或 NaN), hMin, lSill}，边缘权重 &lt; 0.72 返回 null。 */
    public static double[] dryLakePrimaryPlaya(double x, double z) {
        State st = state();
        WetLake[] boxes = dryBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return null;
        double bestW = 0.0;
        WetLake dom = null;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - sstep01(d / LAKE_SHORE_RANGE);
            if (w > bestW) {
                bestW = w;
                dom = b;
            }
        }
        if (bestW < 0.72 || dom == null) return null;
        FineLakeBasin fb = dom.basin;
        if (fb != null && Double.isFinite(fb.playaCrustLevel)) {
            return new double[] {fb.playaCrustLevel, fb.playaEqLevel, fb.hMin, fb.lSill};
        }
        double fallbackCrust = Math.max(SEA + 2.0, dom.level - 2.6);
        return new double[] {fallbackCrust, Double.NaN, Math.max(SEA + 1.0, fallbackCrust - 2.0), dom.level};
    }

    /** 3×3 邻域内干盐湖最大几何填充高程（仅在距干盐湖格 &lt; LAKE_SHORE_RANGE 内生效），无则返回 NaN。 */
    public static double nearDryLakeLevel(double x, double z) {
        State st = state();
        WetLake[] boxes = dryBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double lv = Double.NaN;
        for (WetLake b : boxes) {
            if (b.distToBox(x, z) < LAKE_SHORE_RANGE && (Double.isNaN(lv) || b.level > lv)) lv = b.level;
        }
        return lv;
    }

    /** 3×3 邻域内干盐湖主格的恒定几何填充高程（无主导盆地或边缘权重 < 0.72 返回 NaN，保证卤水面严格水平）。 */
    public static double dryLakePrimaryLevel(double x, double z) {
        State st = state();
        WetLake[] boxes = dryBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double bestW = 0.0, bestLv = Double.NaN;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - sstep01(d / LAKE_SHORE_RANGE);
            if (w > bestW) {
                bestW = w;
                bestLv = b.level;
            }
        }
        return bestW >= 0.72 ? bestLv : Double.NaN;
    }

    /** 3×3 邻域内干盐湖平滑权重与几何填充高程 {weight(0..1), level}（在退窗前平滑归零），无则返回 null。 */
    public static double[] nearDryLakeInfo(double x, double z) {
        State st = state();
        WetLake[] boxes = dryBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return null;
        double maxW = 0.0, wSum = 0.0, lvSum = 0.0;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - sstep01(d / LAKE_SHORE_RANGE);
            if (w > 0.0) {
                if (w > maxW) maxW = w;
                wSum += w;
                lvSum += w * b.level;
            }
        }
        return wSum > 0.0 ? new double[] {maxW, lvSum / wSum} : null;
    }

    /** 0.5.0 查询湖岸/退缩古湖环带上下文 {waterLv, paleoHigh, genesis, shrinkingW, shoreDistProxy}，远湖返回 null。 */
    public static double[] lakeShoreContext(double x, double z, double hBed) {
        State st = state();
        WetLake[] boxes = wetBoxesAt(st, cellX(x), cellZ(z));
        WetLake best = null;
        double bestD = LAKE_SHORE_RANGE;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d < bestD && Math.abs(hBed - b.level) <= 12.0) {
                bestD = d;
                best = b;
            }
        }
        if (best != null) {
            double shrinkingW = (best.genesis == LAKE_GENESIS_SALINE_SHRINKING && best.paleoFill > best.level + 1.2) ? 1.0 : 0.0;
            return new double[] {best.level, best.paleoFill, best.genesis, shrinkingW, bestD};
        }
        if (hBed < SEA + 2.0 && hasEnclosedBasinNear(st, cellX(x), cellZ(z))) {
            InlandBasinState ibs = resolveInlandBasinForBed(st, x, z, hBed);
            if (ibs.kind() == INLAND_SUB_SEA_LAKE && Double.isFinite(ibs.eqLevel())
                    && Math.abs(hBed - ibs.eqLevel()) <= 12.0) {
                double eq = ibs.eqLevel();
                double paleoHigh = Math.min(SEA, eq + 10.0);
                double shrinkingW = paleoHigh > eq + 1.2 ? 1.0 : 0.0;
                return new double[] {eq, paleoHigh, shrinkingW > 0.5 ? LAKE_GENESIS_SALINE_SHRINKING : LAKE_GENESIS_STANDARD, shrinkingW, 0.0};
            }
        }
        return null;
    }

    /** Wave 4F (Branch 6): 判定 (x, z) 是否位于低海拔浅平冲积湖（湖泊型大泽）湖域或紧邻浅岸带，返回湖面水位，否则 NaN。 */
    public static double alluvialMarshLakeLevel(double x, double z, double hBed) {
        State st = state();
        WetLake[] boxes = wetBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double bestL = Double.NaN;
        for (WetLake b : boxes) {
            if (b.genesis != LAKE_GENESIS_ALLUVIAL || b.maxDepth > 4.5 || b.level >= 96.0) continue;
            if (b.basin != null) {
                double s = b.basin.sampleWetS(x, z);
                if (s >= 0.12 && hBed >= b.level - 5.0 && hBed <= b.level + 2.2) {
                    if (Double.isNaN(bestL) || b.level > bestL) bestL = b.level;
                }
            } else if (b.distToBox(x, z) < 160.0 && hBed >= b.level - 5.0 && hBed <= b.level + 2.2) {
                if (Double.isNaN(bestL) || b.level > bestL) bestL = b.level;
            }
        }
        return bestL;
    }

    /** 基于连续湖岸权重 {@code s} 的平滑保护渐隐 ∈ [0, 1]（在 {@code s→0} 处平缓退场，消除 {@code s=0.25} 岸线跳变）。 */
    public static double lakeShoreFade(double x, double z, double h, double span) {
        return LakeShore.shoreFade(x, z, h, span);
    }

    /** 基于连续湖岸场的不规则岸线微扰包络 ∈ [0, 1]（供 {@code MacroErosion.shorelineIrregularity} 平滑退场）。 */
    public static double lakeShoreIrregMask(double x, double z, double h) {
        return LakeShore.shoreIrregEnvelope(x, z, h);
    }

    /** 仅针对高位湿湖（WetLake 盒）的连续距离衰减保护系数 ∈ [0,1]（不含内陆闭合洼地，供 liftShallowInlandSag 与 inlandBasinProtectFade 解耦）。 */
    public static double wetBoxLakeProtectFade(double x, double z, double h, double fadeHead) {
        State st = state();
        WetLake[] boxes = wetBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return 1.0;
        double span = Math.max(0.5, fadeHead - 0.5);
        double minFade = 1.0;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double wd = 1.0 - sstep01(d / LAKE_SHORE_RANGE);
            double hf = sstep01((h - (b.level + 0.5)) / span);
            minFade = Math.min(minFade, 1.0 - wd * (1.0 - hf));
        }
        return minFade;
    }

    /** 连续距离衰减的湖域侵蚀/起伏保护系数 ∈ [0,1]（d=0 全保护，d≥448 平滑恢复至 1.0，消灭 512 边界陡坎）。 */
    public static double lakeProtectFade(double x, double z, double h, double fadeHead) {
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        double minFade = wetBoxLakeProtectFade(x, z, h, fadeHead);
        if (hasEnclosedBasinNear(st, cx, cz)) {
            double span = Math.max(0.5, fadeHead - 0.5);
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = cx + dx, nz = cz + dz;
                    if (!isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                        InlandBasinState s = inlandBasinState(st, nx, nz);
                        if ((s.kind() != INLAND_HIGH_OVERFLOW && s.kind() != INLAND_SUB_SEA_LAKE)
                                || !Double.isFinite(s.eqLevel())) {
                            continue;
                        }
                        double rx0 = nx * (double) CELL, rz0 = nz * (double) CELL;
                        double ddx = x < rx0 ? (rx0 - x) : (x > rx0 + CELL ? x - (rx0 + CELL) : 0.0);
                        double ddz = z < rz0 ? (rz0 - z) : (z > rz0 + CELL ? z - (rz0 + CELL) : 0.0);
                        double d = Math.hypot(ddx, ddz);
                        if (d >= LAKE_SHORE_RANGE) continue;
                        double wd = 1.0 - sstep01(d / LAKE_SHORE_RANGE);
                        double hf = sstep01((h - (s.eqLevel() + 0.5)) / span);
                        minFade = Math.min(minFade, 1.0 - wd * (1.0 - hf));
                    }
                }
            }
        }
        return minFade;
    }

    /** 湖面水位（渲染/度量用，不含河道水），非湖 NaN。 */
    public static double lakeWaterLevel(double x, double z) {
        State st = state();
        double nw = nearWetLakeLevel(st, x, z);
        if (Double.isNaN(nw)) return Double.NaN;
        double bed = finalHeight(st, x, z);
        return bed < nw ? lakeLevelAt(x, z, bed) : Double.NaN;
    }

    /** 连续湖域水位判定（64 角点双线性 + 距湿湖平滑包络），非湖 NaN。h=床高。 */
    static double lakeLevelAt(double x, double z, double h1) {
        return LakeShore.level(x, z, h1);
    }

    /** 河廊归一距离（绿洲带用；2=远离河）。 */
    public static double riverProximity(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        return ch == null ? 2 : Math.min(2, ch.dist / ch.width);
    }

    /** 常流河廊归一距离（干河床与无河段返回 +∞，避免干河床触发常流绿洲及无河区产生常量湿润偏置）。 */
    public static double perennialRiverProximity(double x, double z) {
        Channel ch = effectiveChannel(channelAt(state(), x, z));
        if (ch == null || ch.wash) return Double.POSITIVE_INFINITY;
        double ww = effWetWidth(ch);
        if (ww <= 0.0) return Double.POSITIVE_INFINITY;
        double base = ch.dist / Math.max(1.0, ch.width);
        if (ch.wetWidth >= 0.0) {
            double wRef = Math.max(1.0, ch.width);
            double dryFrac = Math.max(0.0, Math.min(1.0, 1.0 - ww / wRef));
            base += 2.5 * dryFrac;
        }
        return base;
    }

    /** Wave 4E (Branch 8): 常流大河规模尺度 ∈ [0, 1]（0=小溪/干床，1=宽 20+ 半宽超级大河，供冲积廊道地下水增湿缩放）。 */
    public static double perennialRiverScale(double x, double z) {
        Channel ch = effectiveChannel(channelAt(state(), x, z));
        if (ch == null || ch.wash) return 0.0;
        double ww = effWetWidth(ch);
        if (ww <= 0.0) return 0.0;
        return sstep01((ww - 4.5) / 14.5);
    }

    /**
     * Wave 4H: 单向前向常流河冲积廊道微气候几何查询（无常流河或距水缘 >= 98 格 O(1) 早退，零堆分配）：
     * out4 = {edgeDist(格), wetWidth(格), riverScale(0..1), riverLevel(格)}。
     */
    public static boolean riverMicroclimateAt(double x, double z, double hSurf, double[] out4) {
        State st = STATE;
        if (st == null) return false;
        Channel ch = channelAt(st, x, z);
        if (ch == null) return false;
        double bestScore = -1.0;
        double bestEdge = Double.POSITIVE_INFINITY, bestWw = 0.0, bestScale = 0.0, bestLv = Double.NaN;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash) continue;
            double ww = effWetWidth(c);
            if (ww <= 0.0) continue;
            double scale = sstep01((ww - 4.5) / 14.5);
            double maxReach = 18.0 + 78.0 * scale;
            double waterHalfW = Math.max(ww, c.slackMaxW);
            double edgeDist = Math.max(0.0, c.dist - waterHalfW);
            if (edgeDist >= maxReach) continue;
            double lv = effWaterSurf(c);
            double score = (1.0 - edgeDist / maxReach) * (0.45 + 0.55 * scale);
            if (score > bestScore) {
                bestScore = score;
                bestEdge = edgeDist;
                bestWw = ww;
                bestScale = scale;
                bestLv = lv;
            }
        }
        if (bestScore <= 0.0 || !Double.isFinite(bestLv)) return false;
        out4[0] = bestEdge;
        out4[1] = bestWw;
        out4[2] = bestScale;
        out4[3] = bestLv;
        return true;
    }

    /**
     * Wave 4E (Branch 6): O(1) 湖泊/河道结冰物理上下文查询（供 MacroClimate 统一湖河冰缘热惯性与盐度降冰点使用）。
     * out4 = {waterLevel, bedHeight, isSalineShrinking(0/1), isMacroLake(0/1)}；若不在宏观湖域内返回 false。
     */
    public static boolean lakeFreezeInfo(double x, double z, double[] out4) {
        State st = STATE;
        if (st == null) return false;
        WetLake[] boxes = wetBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return false;
        double bed = finalHeight(st, x, z);
        double bestLv = Double.NaN;
        boolean bestSaline = false;
        for (WetLake b : boxes) {
            if (b.basin != null) {
                double s = b.basin.sampleWetS(x, z);
                if (s >= LakeShore.RIM_PEAK && bed < b.level && (Double.isNaN(bestLv) || b.level > bestLv)) {
                    bestLv = b.level;
                    bestSaline = (b.genesis == LAKE_GENESIS_SALINE_SHRINKING);
                }
            } else if (b.distToBox(x, z) < LAKE_SHORE_RANGE && bed < b.level) {
                double ll = lakeLevelAt(x, z, bed);
                if (!Double.isNaN(ll) && (Double.isNaN(bestLv) || ll > bestLv)) {
                    bestLv = ll;
                    bestSaline = (b.genesis == LAKE_GENESIS_SALINE_SHRINKING);
                }
            }
        }
        if (Double.isNaN(bestLv)) return false;
        out4[0] = bestLv;
        out4[1] = bed;
        out4[2] = bestSaline ? 1.0 : 0.0;
        out4[3] = 1.0;
        return true;
    }

    /** 辅助：查询任意世界坐标处大型湿湖（>= 2 粗格）的平滑湖域权重 ∈ [0, 1]，同时写回湖面高程（若命中）。 */
    private static double largeWetLakeSAt(State st, double x, double z, double[] lvOut) {
        WetLake[] boxes = wetBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return 0.0;
        double bestS = 0.0;
        for (WetLake b : boxes) {
            if (b.basin == null || b.basin.dry || b.basin.drained || b.basin.coveredCoarseKeys.length < 2) continue;
            double s = b.basin.sampleWetS(x, z);
            if (s > bestS) {
                bestS = s;
                if (lvOut != null) lvOut[0] = b.level;
            }
        }
        return bestS;
    }

    private static boolean hasLargeWetLakeNear(State st, int cx, int cz) {
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        for (WetLake b : boxes) {
            if (b.basin != null && !b.basin.dry && !b.basin.drained && b.basin.coveredCoarseKeys.length >= 2) return true;
        }
        return false;
    }

    /**
     * Wave 4E (Branch 8): 单向前向大型湿湖微气候查询（零循环依赖、无大湖处 O(1) 早退）：
     * out4 = {shoreThermalW (0..1), sumDownwindPlume (0..1), winDownwindPlume (0..1), lakeRefLevel}。
     * 下风向羽流内建离岸 ~100 格凝结滞后，严格保护紧岸卤水盐滩不被洗掉。
     */
    public static boolean lakeMicroclimateAt(double x, double z, double sumUx, double sumUz,
                                             double winUx, double winUz, double[] out4) {
        State st = STATE;
        if (st == null) return false;
        int cx = cellX(x), cz = cellZ(z);
        double sumSpd = Math.hypot(sumUx, sumUz);
        double winSpd = Math.hypot(winUx, winUz);
        double sux = sumSpd > 0.04 ? sumUx / sumSpd : 0.0, suz = sumSpd > 0.04 ? sumUz / sumSpd : 0.0;
        double wux = winSpd > 0.04 ? winUx / winSpd : 0.0, wuz = winSpd > 0.04 ? winUz / winSpd : 0.0;
        boolean nearHere = hasLargeWetLakeNear(st, cx, cz);
        boolean nearSum = sumSpd > 0.04 && (nearHere || hasLargeWetLakeNear(st, cellX(x + 480.0 * sux), cellZ(z + 480.0 * suz)));
        boolean nearWin = winSpd > 0.04 && (nearHere || hasLargeWetLakeNear(st, cellX(x + 480.0 * wux), cellZ(z + 480.0 * wuz)));
        if (!nearHere && !nearSum && !nearWin) return false;

        double[] lvRef = {Double.NaN};
        double sSelf = nearHere ? largeWetLakeSAt(st, x, z, lvRef) : 0.0;

        // 1) 近岸热容调温权重（0..400 格内按周围开阔大湖占比连续衰减，缩小年较差）
        double shoreW = 0.0;
        if (nearHere) {
            double ringSum = sSelf * 2.0;
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                double ca = Math.cos(a), sa = Math.sin(a);
                ringSum += 1.0 * largeWetLakeSAt(st, x + 140.0 * ca, z + 140.0 * sa, lvRef);
                ringSum += 0.55 * largeWetLakeSAt(st, x + 280.0 * ca, z + 280.0 * sa, lvRef);
            }
            shoreW = Math.min(1.0, ringSum / 7.5);
        }

        // 2) 双季下风向水汽羽流（归一化风向 + 风速门控，带离岸 ~100 格凝结滞后，峰值在 180..720 格下风向）
        double sumPlume = 0.0;
        if (nearSum) {
            double sNearS = largeWetLakeSAt(st, x + 75.0 * sux, z + 75.0 * suz, lvRef);
            double lagS = 1.0 - sstep01((Math.max(sSelf, sNearS) - 0.15) / 0.45);
            if (lagS > 1e-3) {
                double fetch = 0.24 * largeWetLakeSAt(st, x + 180.0 * sux, z + 180.0 * suz, lvRef)
                    + 0.26 * largeWetLakeSAt(st, x + 320.0 * sux, z + 320.0 * suz, lvRef)
                    + 0.24 * largeWetLakeSAt(st, x + 480.0 * sux, z + 480.0 * suz, lvRef)
                    + 0.16 * largeWetLakeSAt(st, x + 660.0 * sux, z + 660.0 * suz, lvRef)
                    + 0.10 * largeWetLakeSAt(st, x + 840.0 * sux, z + 840.0 * suz, lvRef);
                double windW = 0.35 + 0.65 * sstep01((sumSpd - 0.06) / 0.34);
                sumPlume = lagS * sstep01(fetch / 0.52) * windW;
            }
        }
        double winPlume = 0.0;
        if (nearWin) {
            double sNearW = largeWetLakeSAt(st, x + 75.0 * wux, z + 75.0 * wuz, lvRef);
            double lagW = 1.0 - sstep01((Math.max(sSelf, sNearW) - 0.15) / 0.45);
            if (lagW > 1e-3) {
                double fetch = 0.24 * largeWetLakeSAt(st, x + 180.0 * wux, z + 180.0 * wuz, lvRef)
                    + 0.26 * largeWetLakeSAt(st, x + 320.0 * wux, z + 320.0 * wuz, lvRef)
                    + 0.24 * largeWetLakeSAt(st, x + 480.0 * wux, z + 480.0 * wuz, lvRef)
                    + 0.16 * largeWetLakeSAt(st, x + 660.0 * wux, z + 660.0 * wuz, lvRef)
                    + 0.10 * largeWetLakeSAt(st, x + 840.0 * wux, z + 840.0 * wuz, lvRef);
                double windW = 0.35 + 0.65 * sstep01((winSpd - 0.06) / 0.34);
                winPlume = lagW * sstep01(fetch / 0.52) * windW;
            }
        }
        if (shoreW <= 1e-4 && sumPlume <= 1e-4 && winPlume <= 1e-4) return false;
        out4[0] = shoreW;
        out4[1] = sumPlume;
        out4[2] = winPlume;
        out4[3] = lvRef[0];
        return true;
    }

    static final class Channel {
        double dist, width, vwidth, level, depth;
        double vlevel;   // 0080n：平滑中线上对应位置的水位（谷底/谷坡用）
        double relief = 1;   // 0080t：起伏系数 = 1 − 低平度（平原 ~0.1 … 山区 ~0.9）——岸高 / 泛滥平原 / 河面余量按它缩放
        double fallSteep; // 瀑布跌水/冲刷潭段抑制掩码（0..1），避免在陡落水帘与潭中堆出干沙洲
        double fallSlope; // 瀑布跌水段沿程局部纵坡（|d(lv)/ds|，非瀑布段为 0）
        double segSlope;  // 本河段沿程水面纵坡（用于抑制陡斜山区河道起砂砾干洲）
        double slopeInc;  // 坡段岸高下切加强因子（0=平地，1=陡坡；仅纵坡陡段触发免平地河岸误抬）
        double braidSlopeInc; // 斜坡谷地辫状洲抑制因子（含横断面坡 co[1]，防止斜坡主河槽出现干沙洲断点）
        double endFade = 1.0; // 入海段过 tMouth+fanLen 后渐隐系数（1 → 0），消除末端硬截断陡崖
        double norm;     // 0080i：dist / 谷半宽（<1 = 在本段河谷内）——选段按它排，与查询窗无关
        double rawLevel = Double.NaN;   // 0080k 探针：逐列封顶前的水位
        volatile double shoal = Double.NaN;    // 0080l：本侧河边是浅滩（1）还是陡岸（0）
        double side, kap, cpx, cpz;            // 0132 惰性求 shoal 参数
        double tx = 1.0, tz = 0.0;             // Wave 4D：河槽局部水流单位切向量（供辫状流线心滩定向）
        double arid;     // 0080m：干旱度（0 湿 … 1 干；峡谷判据）
        double vdist;    // 0080n：到本段平滑中线（不带蜿蜒）的距离——河谷（谷底宽、谷坡）按它，河槽/岸按 dist（到蜿蜒折线）
        double belt;     // 0080n：本段蜿蜒最大摆幅（谷底须容下整条蜿蜒带）
        double fj;       // 0062：峡湾度（寒带/更新世冰期近海 U 谷）；0080o 起 0..1 连续
        double rockHard; // 阶段3B：围岩抗蚀硬度 ∈ [0, 1]（驱动下切速率、岩性峡谷与跌水坎）
        double sedFlux;  // 阶段3B：上游全流域累积产沙通量
        double fjordSill;// 阶段3B：峡湾入口海底冰碛海槛系数 ∈ [0, 1]
        double upX, upZ; // 0129：上游段首坐标（辫状河读上游地质产沙）
        boolean wash;    // 0064：干河床（刻床不灌水）
        boolean subSeaBasin; // 0.5.0：流向或位于海平面以下内陆盆地的连续海下河段
        double behindWeight; // 起点 p0 上游后退倒灌权重（0..1，防瀑布下游干谷反掏上游湿槽）
        double backRise;     // 起点 p0 后方 1-Lipschitz 连续抬升量（在 carve 中以 C1 softMax 平滑收口，杜绝倒灌掏穿与陡壁）
        double backDist;     // 起点 p0 后方距离 b（供天然河堤在 backNorm->1 前以 <=0.60 缓坡 C1 归零）
        double valleyW;      // 本段谷半宽缓存（供 finalHeightUncached 对称护岸按余量平滑渐隐）
        double bedMorph;     // 0=常流河，1=干河床，0..1=失水渐隐过渡态（river->wash 无缝 Morph）
        double valleyMorph;  // 0..1=基于平滑 tv 的谷半宽过渡态（防锯齿 t 跳变引发谷壁突收）
        double wetWidth = -1.0;        // >=0 时为失水末端缩窄后的湿水半宽（0 表示完全干涸）
        double waterSurf = Double.NaN; // 有限时为失水末端沉降至床面的液面高程
        double slackMaxW;              // 0.5.0：缓流漫滩静水最大半宽（仅在谷底低洼 below waterSurf 时成水）
        boolean enclosedTrench;        // Wave 5：2D 360° 围闭构造断层深槽（水平面贴壁零筑堤）
        double embankLevel = Double.NaN; // Wave 5：天然河堤稳定参考水位（与主槽单调水面齐平，不随外侧干岸 capEff 衰减）
        double headPin = 1.0;          // 0.6.0：喀斯特大泉出口紧谷渐展因子（0 洞口基岩狭谷 -> 1 常规下游谷宽）
        double islEnv;                 // 0.8.1 低地植被河心洲纵向流线包络 ∈ [0, 1]（0=无洲）
        double islHalfW;               // 0.8.1 河心洲局部实干半宽（格）
        double islOffset;              // 0.8.1 河心洲偏心距（同 signedSide 符号）
        double islCrestMax;            // 0.8.1 河心洲洲心峰高（水面以上 1.25..2.50 格）
        double islDMean0;              // 0.8.1 未分汊基准均深（Manning 双汊守恒求解用）
        double islWBase;               // 0.8.1 未分汊基准半宽（Manning 双汊守恒求解用）
        double islSignedY;             // 0.8.1 C1 顶点切向插值有符号横向坐标（左正右负）
        double islandCore;             // 0.8.1 河心洲干洲核度 ∈ [0, 1]（0=洲外/水下，>0=干洲）
        Channel second;  // 0080g：次近河段（谷面取两者较低 → 两河谷交界处不跳）
        double shoal() {
            return shoal(state());
        }
        double shoal(State st) {
            double s = shoal;
            if (Double.isNaN(s)) shoal = s = wash ? 0 : shoalFactor(st, side, kap, cpx, cpz, rawLevel);
            return s;
        }
        @Override public String toString() {
            return String.format("d=%.0f w=%.1f lvl=%.1f", dist, width, level);
        }
    }

    /** 本列河槽：遍历本格+8 邻格河段取最近（含蜿蜒侧摆）。0065 列缓存（0.25 格量化）。 */
    static Channel channelAt(double x, double z) {
        return channelAt(state(), x, z, Double.NaN);
    }

    private static Channel channelAt(State st, double x, double z) {
        return channelAt(st, x, z, Double.NaN);
    }

    static Channel channelAt(State st, double x, double z, double h1pre) {
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        CMemo m = cmemo(st);
        int slot = slot128(qx, qz);
        Object mc = m.chV[slot];
        if (mc != null && m.chQx[slot] == qx && m.chQz[slot] == qz) return mc instanceof Channel cc ? cc : null;
        long k = com.wegener.util.HashKeys.of(qx, qz);
        Object cached = st.chcols.get(k);
        if (cached == null) {
            double sx = qx * 0.25, sz = qz * 0.25;
            Channel r = channelAtUncached(st, sx, sz, (sx == x && sz == z) ? h1pre : Double.NaN);
            cached = r != null ? r : NULL_MARK;
            if (st.chcols.size() > CHCOL_CACHE_MAX) st.chcols.clear();
            st.chcols.put(k, cached);
        }
        m.chQx[slot] = qx; m.chQz[slot] = qz; m.chV[slot] = cached;
        return cached instanceof Channel cc ? cc : null;
    }

    private static final NullMark NULL_MARK = new NullMark();
    private static final class NullMark {}

    static Channel channelAtUncached(double x, double z) {
        return channelAtUncached(state(), x, z, Double.NaN);
    }

    static Channel channelAtUncached(double x, double z, double h1pre) {
        return channelAtUncached(state(), x, z, h1pre);
    }

    /** @param h1pre 本列原地形的预填值（NaN = 惰性求细地形，-∞ = 粗查询用平滑面）。 */
    private static Channel channelAtUncached(State st, double x, double z, double h1pre) {
        Piece[] win = window(st, cellX(x), cellZ(z));
        return channelAtUncachedWithWarp(st, x, z, x, z, win, h1pre);
    }

    private static Channel channelAtUncachedWithWarp(State st, double x, double z, double wx, double wz, Piece[] win, double h1pre) {
        Channel best = null;
        double[] bz = new double[2];
        double[] h1q = {h1pre};   // 0080j：本列原地形，惰性求（窗内没有河段的查询——大多数——不必算，W5/小溪实证）
        boolean coarse = h1pre == Double.NEGATIVE_INFINITY;
        for (Piece pc : win) best = consider(st, best, wx, wz, x, z, pc, bz, h1q, coarse);
        if (best == null || best.norm > 1) return null;
        for (Channel o = best; o != null; o = o.second) if (o.second != null && o.second.norm > 1) o.second = null;
        return best;
    }

    static final int CH_WIN = 3;   // 0080i 河段查询窗半径（格，7×7 窗口配合 dOwner 平滑零渐隐）

    static final class RiverIsland {
        final double tCenter, halfT, wIslMax, alphaScour, scourMax, yOff, crestMax;
        RiverIsland(double tCenter, double halfT, double wIslMax, double alphaScour,
                    double scourMax, double yOff, double crestMax) {
            this.tCenter = tCenter;
            this.halfT = halfT;
            this.wIslMax = wIslMax;
            this.alphaScour = alphaScour;
            this.scourMax = scourMax;
            this.yOff = yOff;
            this.crestMax = crestMax;
        }
        double envAt(double t) {
            double us = (t - tCenter) / halfT;
            if (us <= -1.0 || us >= 1.0) return 0.0;
            double q = 1.0 - us * us;
            return Math.min(1.0, q * q * (1.0 - 0.15 * us));
        }
        double scourAt(double t) {
            double e = envAt(t);
            return e > 0.0 ? alphaScour * wIslMax * e : 0.0;
        }
    }

    static final class Piece {
        final boolean isCubic;
        final double p0x, p0z, p1x, p1z, p2x, p2z, c1x, c1z, c2x, c2z, l0, l1, l2, q0, q1, q2, est;
        final boolean wash;
        final HCell c;
        final int taper;
        final double[] jn;
        final Poly pl;
        final RiverIsland island;
        final double tMouth;
        final double[] mouth;
        final double coastX, coastZ, tCoast;
        final double wMouthX, wMouthZ, wMouthDx, wMouthDz;
        final boolean offshore;
        final double ownerMinX, ownerMaxX, ownerMinZ, ownerMaxZ;
        final boolean losingEnd;
        final double wMax, dMax, vwMax, fpWMax, minEndLv, vMaxBound, wetReach0, arid, bMinX, bMaxX, bMinZ, bMaxZ;
        final double qMinX, qMaxX, qMinZ, qMaxZ;
        final double seaSnapFloor;
        final double fallDrop, fallT, fallHw, fallHwV, fallPoolT, poolDepthMax, poolWidthMax, segSlope, backwaterT;
        final double rockHard, sedFlux, qIce, mouthEstScale, seaCliffW;
        final double s0, s1, s2, rh0, rh1, rh2, sf0, sf1, sf2, veg0, veg1, veg2, wet0, wet1, wet2;
        final boolean canFjord;
        final boolean fjordBackFade;
        final double t0x, t0z;
        private volatile double[] headWorld;
        final boolean isHead;
        final boolean headTaperWidth;
        final boolean washHeadStart;
        final boolean washTermEnd;
        final boolean deltaBranched;
        final boolean karstResurg;
        final boolean dnKarst;
        final boolean karstHead;
        final double[] qSx = new double[9], qSz = new double[9];
        final int ownerCx, ownerCz, inCx, inCz, outCx, outCz;
        Piece(State st, int ownerCx, int ownerCz,
              double p0x, double p0z, double p1x, double p1z, double p2x, double p2z, double l0, double l1, double l2,
              double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
              boolean straitPiece, boolean isHead, boolean losingEnd) {
            this(st, ownerCx, ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, false);
        }
        Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
              double p0x, double p0z, double p1x, double p1z, double p2x, double p2z, double l0, double l1, double l2,
              double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
              boolean straitPiece, boolean isHead, boolean losingEnd) {
            this(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz,
                p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, false);
        }
        Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
              double p0x, double p0z, double p1x, double p1z, double p2x, double p2z, double l0, double l1, double l2,
              double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
              boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib) {
            this(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, false,
                p0x, p0z, p1x, p1z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn,
                straitPiece, isHead, losingEnd, isConfluenceTrib, isHead && !wash, false, false, null, false, false);
        }
        Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
              double p0x, double p0z, double p1x, double p1z, double p2x, double p2z, double l0, double l1, double l2,
              double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
              boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
              boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl) {
            this(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, false,
                p0x, p0z, p1x, p1z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn,
                straitPiece, isHead, losingEnd, isConfluenceTrib, headTaperWidth, washTermEnd, deltaBranched, reusePl, false, false);
        }
        Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
              double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
              double l0, double l1, double l2, double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
              boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib) {
            this(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, true,
                p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn,
                straitPiece, isHead, losingEnd, isConfluenceTrib, isHead && !wash, false, false, null, false, false);
        }
        private Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                      double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                      double l0, double l1, double l2, double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
                      boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                      boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                      boolean karstResurg, boolean dnKarst) {
            this(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, isCubic,
                p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn,
                straitPiece, isHead, losingEnd, isConfluenceTrib, headTaperWidth, washTermEnd, deltaBranched, reusePl,
                karstResurg, dnKarst, false);
        }

        private Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                      double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                      double l0, double l1, double l2, double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
                      boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                      boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                      boolean karstResurg, boolean dnKarst, boolean karstHead) {
            this.ownerCx = ownerCx; this.ownerCz = ownerCz;
            this.inCx = inCx; this.inCz = inCz; this.outCx = outCx; this.outCz = outCz;
            this.ownerMinX = ownerCx * (double) CELL; this.ownerMaxX = this.ownerMinX + CELL;
            this.ownerMinZ = ownerCz * (double) CELL; this.ownerMaxZ = this.ownerMinZ + CELL;
            this.losingEnd = losingEnd;
            this.isCubic = isCubic;
            this.p0x = p0x; this.p0z = p0z;
            this.c1x = c1x; this.c1z = c1z;
            this.c2x = c2x; this.c2z = c2z;
            this.p1x = isCubic ? 0.5 * (c1x + c2x) : c1x;
            this.p1z = isCubic ? 0.5 * (c1z + c2z) : c1z;
            this.p2x = p2x; this.p2z = p2z;
            this.l0 = l0; this.l1 = l1; this.l2 = l2; this.q0 = q0; this.q1 = q1; this.q2 = q2;
            this.wash = wash; this.c = c; this.est = est; this.taper = taper; this.jn = jn;
            this.isHead = isHead;
            this.headTaperWidth = headTaperWidth && !wash;
            this.washHeadStart = wash && inCx == Integer.MIN_VALUE && inCz == Integer.MIN_VALUE
                && outCx != Integer.MIN_VALUE && !isConfluenceTrib;
            this.washTermEnd = washTermEnd && wash;
            this.deltaBranched = deltaBranched;
            this.karstResurg = karstResurg && !wash;
            this.dnKarst = dnKarst && !wash;
            this.karstHead = karstHead && !wash;
            this.pl = reusePl != null ? reusePl : (isCubic
                ? polyCubic(st, p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, q0, q1, q2, est, wash, c.q, taper, jn,
                    ownerCx, ownerCz, inCx, inCz, outCx, outCz)
                : poly(st, p0x, p0z, this.p1x, this.p1z, p2x, p2z, q0, q1, q2, est, wash, c.q, taper, jn,
                    ownerCx, ownerCz, inCx, inCz, outCx, outCz));
            double tm = Double.NaN;
            double[] mo = null;
            boolean off = false;
            boolean isTribTaper = taper == 1 || taper == 4 || taper == 5 || taper == 6;
            boolean nearSea = !wash && !straitPiece && !isTribTaper
                && Math.min(height(st, cellX(p0x), cellZ(p0z)), Math.min(height(st, cellX(p1x), cellZ(p1z)), height(st, cellX(p2x), cellZ(p2z)))) < SEA + 20;
            if (nearSea) {
                int n = pl.xs.length;
                double[] r0 = unwarp(st, pl.xs[0], pl.zs[0]);
                if (MacroTerrain.height(r0[0], r0[1]) <= WET_SEA && isOpenOceanAt(r0[0], r0[1])) {
                    off = taper != 2 && !isTribTaper;   // 汊道（taper 2/6）或支流不误判离岸
                } else {
                    double[] rEnd = unwarp(st, pl.xs[n - 1], pl.zs[n - 1]);
                    if (MacroTerrain.height(rEnd[0], rEnd[1]) <= WET_SEA && isOpenOceanAt(rEnd[0], rEnd[1])) {
                        int[] se = findFirstGenuineSeaEntry(st, pl);
                        if (se != null) {
                            int iEnter = se[0];
                            int iPrev = Math.max(0, iEnter - 1);
                            double[] pr = iPrev == 0 ? r0 : unwarp(st, pl.xs[iPrev], pl.zs[iPrev]);
                            double[] r = unwarp(st, pl.xs[iEnter], pl.zs[iEnter]);
                            tm = pl.ts[iEnter];
                            double dx = r[0] - pr[0], dz = r[1] - pr[1];
                            double l = Math.max(1e-9, Math.sqrt(dx * dx + dz * dz));
                            mo = new double[]{r[0], r[1], dx / l, dz / l};
                        }
                    }
                }
            }
            this.tMouth = tm;
            this.mouth = mo;
            double tc = tm;
            double cxCoast = mo != null ? mo[0] : Double.NaN;
            double czCoast = mo != null ? mo[1] : Double.NaN;
            if (Double.isNaN(tc) && !wash && !straitPiece && !isTribTaper && est == EST_SEA && pl.xs.length >= 2) {
                for (int si = 0; si < pl.xs.length; si++) {
                    double[] rPt = unwarp(st, pl.xs[si], pl.zs[si]);
                    if (MacroTerrain.height(rPt[0], rPt[1]) <= WET_SEA) {
                        tc = pl.ts[si];
                        cxCoast = rPt[0];
                        czCoast = rPt[1];
                        break;
                    }
                }
            }
            this.tCoast = tc;
            this.coastX = cxCoast;
            this.coastZ = czCoast;
            if (!Double.isNaN(tm)) {
                double omt = 1.0 - tm;
                double wmx = omt * omt * p0x + 2.0 * omt * tm * p1x + tm * tm * p2x;
                double wmz = omt * omt * p0z + 2.0 * omt * tm * p1z + tm * tm * p2z;
                double mdx = p2x - wmx, mdz = p2z - wmz;
                double ml = Math.sqrt(mdx * mdx + mdz * mdz);
                if (ml < 1.0) {
                    mdx = 2.0 * omt * (p1x - p0x) + 2.0 * tm * (p2x - p1x);
                    mdz = 2.0 * omt * (p1z - p0z) + 2.0 * tm * (p2z - p1z);
                    ml = Math.sqrt(mdx * mdx + mdz * mdz);
                }
                if (ml < 1e-6) { mdx = 1.0; mdz = 0.0; ml = 1.0; }
                this.wMouthX = wmx; this.wMouthZ = wmz;
                this.wMouthDx = mdx / ml; this.wMouthDz = mdz / ml;
            } else {
                this.wMouthX = 0; this.wMouthZ = 0; this.wMouthDx = 1; this.wMouthDz = 0;
            }
            this.offshore = off;
            this.rh1 = rockHardnessAt(this.p1x, this.p1z);
            this.rockHard = this.rh1;
            if (wash) {
                this.rh0 = this.rh1;
                this.rh2 = this.rh1;
            } else {
                this.rh0 = rockHardnessAt(p0x, p0z);
                this.rh2 = rockHardnessAt(p2x, p2z);
            }
            boolean hasInCell = inCx != Integer.MIN_VALUE && inCz != Integer.MIN_VALUE;
            boolean inIsSpillLake = hasInCell && isExorheicWetLakeCell(st, inCx, inCz);
            this.sf2 = !wash ? cellSedFlux(ownerCx, ownerCz) : 0.0;
            this.sf0 = (!wash && hasInCell) ? cellSedFlux(inCx, inCz) : this.sf2;
            this.sf1 = 0.5 * (this.sf0 + this.sf2);
            this.sedFlux = this.sf2;
            double qI2 = !wash ? cellIceFlux(ownerCx, ownerCz) : 0.0;
            double qI0 = (!wash && hasInCell) ? cellIceFlux(inCx, inCz) : qI2;
            this.qIce = Math.max(qI0, qI2);
            boolean lowAny = !(l0 >= SEA + 75 && l1 >= SEA + 75 && l2 >= SEA + 75);
            double t0 = 0.0, p0c = 0.0, t1 = 0.0, p1c = 0.0, t2 = 0.0, p2c = 0.0;
            boolean coldWet = false;
            if (!wash) {
                t0 = MacroClimate.temperature(p0x, p0z);
                p0c = MacroClimate.precipitation(p0x, p0z);
                t1 = MacroClimate.temperature(this.p1x, this.p1z);
                p1c = MacroClimate.precipitation(this.p1x, this.p1z);
                t2 = MacroClimate.temperature(p2x, p2z);
                p2c = MacroClimate.precipitation(p2x, p2z);
                coldWet = (t1 < 9.5 || t0 < 9.5 || t2 < 9.5) && (p1c > 0.14 || p0c > 0.14 || p2c > 0.14);
            }
            this.canFjord = !wash && (lowAny || coldWet);
            this.fjordBackFade = coldWet;
            double rawCliffW = (!wash && !off && !Double.isNaN(tm) && mo != null)
                ? com.wegener.erosion.CoastalDynamics.seaCliffMouthWeight(mo[0], mo[1], mo[2], mo[3]) : 0.0;
            double fjMouth = rawCliffW > 1e-4
                ? computeFjord(this, mo[0], mo[1], SEA, preHydroHeight(mo[0], mo[1]), false) : 0.0;
            this.seaCliffW = rawCliffW * (1.0 - sstep01((fjMouth - 0.15) / 0.25));
            double qMouth = Math.max(0.0, Math.max(c.q, q2 + jnPosSum(jn)));
            this.mouthEstScale = computeMouthEstScale(mo, qMouth, this.sedFlux, est, tm, wash, this.seaCliffW, deltaBranched);
            double[] wf = computeWaterfall(st, pl, this.p1x, this.p1z, l0, l1, l2, wash, off, tm, taper, isConfluenceTrib,
                this.canFjord, this.rockHard, this.seaCliffW, qMouth);
            this.fallDrop = wf != null ? wf[0] : 0.0;
            this.fallT = wf != null ? wf[1] : 0.5;
            this.fallHw = wf != null ? wf[2] : 0.035;
            this.fallHwV = wf != null ? wf[3] : 0.065;
            this.fallPoolT = wf != null ? wf[4] : 0.56;
            this.poolDepthMax = wf != null ? wf[5] : 0.0;
            this.poolWidthMax = wf != null ? wf[6] : 0.0;
            double bwT = 1.0;
            if (isConfluenceTrib && !wash && this.fallDrop <= 0.0 && this.pl != null && this.pl.arcLen > 1.0
                    && Double.isFinite(l0) && Double.isFinite(l2) && l0 > l2 + 0.08) {
                double wMainEst = Discharge.halfWidth(Math.max(0.0, c.q));
                double wTribEst = Discharge.halfWidth(Math.max(0.0, q2));
                double poolLen = Math.min(0.65 * this.pl.arcLen, wMainEst + 0.5 * wTribEst);
                if (poolLen > 4.0) {
                    bwT = Math.max(0.35, Math.min(1.0, 1.0 - poolLen / this.pl.arcLen));
                }
            }
            this.backwaterT = bwT;
            this.segSlope = (Double.isFinite(l0) && Double.isFinite(l2))
                ? Math.abs(l0 - l2) / Math.max(1.0, this.pl.arcLen) : 0.0;
            double sOwn = cellAlluvialSlope(st, ownerCx, ownerCz);
            this.s0 = (hasInCell && !inIsSpillLake) ? 0.5 * (cellAlluvialSlope(st, inCx, inCz) + sOwn) : sOwn;
            boolean hasOutRiver = outCx != Integer.MIN_VALUE && outCz != Integer.MIN_VALUE && cell(st, outCx, outCz).river;
            boolean mouthEnd = !wash && (est > 0.0 || !Double.isNaN(tm) || c.dir < 0);
            this.s2 = hasOutRiver ? 0.5 * (sOwn + cellAlluvialSlope(st, outCx, outCz))
                : (mouthEnd ? Math.min(sOwn, Discharge.S_MIN) : sOwn);
            double alluvialDrop = (Double.isFinite(l0) && Double.isFinite(l2))
                ? Math.max(0.0, Math.abs(l0 - l2) - 0.75 * this.fallDrop) : 0.0;
            this.s1 = (Double.isFinite(l0) && Double.isFinite(l2))
                ? alluvialDrop / Math.max(1.0, this.pl.arcLen) : sOwn;
            if (wash) {
                this.veg0 = 0.0; this.wet0 = 0.0;
                this.veg1 = 0.0; this.wet1 = 0.0;
                this.veg2 = 0.0; this.wet2 = 0.0;
            } else {
                double[] vwTmp = new double[2];
                evalVegWetFromPT(p0c, t0, l0, this.pl.lw0, vwTmp);
                this.veg0 = vwTmp[0]; this.wet0 = vwTmp[1];
                evalVegWetFromPT(p1c, t1, l1, this.pl.lw1, vwTmp);
                this.veg1 = vwTmp[0]; this.wet1 = vwTmp[1];
                evalVegWetFromPT(p2c, t2, l2, this.pl.lw2, vwTmp);
                this.veg2 = vwTmp[0]; this.wet2 = vwTmp[1];
            }

            double qMax = Math.max(0.0, Math.max(q0, Math.max(q1, q2)) + jnPosSum(jn));
            double estBound = !Double.isNaN(tm) ? Math.max(est, this.mouthEstScale) : est;
            double wMaxCore = Discharge.halfWidth(qMax) * (1.0 + estBound);
            double dMaxCore = Discharge.depth(qMax);
            if (!wash) {
                double[] hb = new double[3];
                double fwBound = 1.0 + estBound;
                for (int tk = 0; tk <= 4; tk++) {
                    double tt = tk * 0.25;
                    double lvt = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
                        ? (!Double.isNaN(l1) ? l1 : SEA)
                        : (1.0 - tt) * (1.0 - tt) * l0 + 2.0 * tt * (1.0 - tt) * l1 + tt * tt * l2;
                    double relt = 1.0 - ((1.0 - tt) * (1.0 - tt) * this.pl.lw0 + 2.0 * tt * (1.0 - tt) * this.pl.lw1 + tt * tt * this.pl.lw2);
                    evalPieceHydraulics(this, tt, qMax, 0.0, lvt, relt, 0.0, 0.0, fwBound, 0.0, false, hb);
                    if (hb[0] > wMaxCore) wMaxCore = hb[0];
                    if (hb[1] > dMaxCore) dMaxCore = hb[1];
                    if (this.canFjord) {
                        evalPieceHydraulics(this, tt, qMax, 1.0, lvt, relt, 0.0, 0.0, fwBound, 0.0, false, hb);
                        if (hb[0] > wMaxCore) wMaxCore = hb[0];
                        if (hb[1] > dMaxCore) dMaxCore = hb[1];
                    }
                }
            }
            this.island = computeRiverIsland(st, this, t1, p1c, wMaxCore, tm);
            double wModMax = wMaxCore * 1.26;
            double islScourMax = this.island != null ? this.island.scourMax : 0.0;
            this.wMax = wModMax + this.poolWidthMax + islScourMax;
            this.dMax = Math.max(dMaxCore + this.poolDepthMax + (this.canFjord && !Double.isNaN(tm) ? 2.2 : 0.0),
                losingEnd ? 0.9 + 0.4 * Math.sqrt(qMax) : 0.0);
            double wWashMax = WASH_W0 + WASH_WQ * Math.sqrt(qMax);
            this.vwMax = wash ? wWashMax
                : (losingEnd ? Math.max(wMaxCore * 1.12, wWashMax)
                             : (wMaxCore * 1.12 + islScourMax));
            this.fpWMax = this.pl.amax + Math.max(1.0, this.vwMax) + BANK_W * 4 + FP_W * this.vwMax;
            this.minEndLv = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
                ? Double.NaN : Math.min(l0, Math.min(l1, l2));
            double snapFloor = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
                ? (!Double.isNaN(l1) ? Math.min(SEA, l1) : SEA)
                : Math.min(SEA, Math.min(l0, Math.min(l1, l2)));
            if (!wash && Double.isFinite(l2) && l2 < SEA + 2.0 && snapFloor >= SEA - 0.5
                    && outCx != Integer.MIN_VALUE && outCz != Integer.MIN_VALUE) {
                HCell dn = st.cells.get(key(outCx, outCz));
                if (dn == null) dn = cell(st, outCx, outCz);
                boolean dnSubSea = !dn.wash && Double.isFinite(dn.level) && dn.level < SEA - 0.5;
                if (!dnSubSea && !isRawAtLeastSea(st, outCx, outCz) && isRawEnclosed(st, outCx, outCz)) {
                    InlandBasinState dnIbs = inlandBasinState(st, outCx, outCz);
                    if (dnIbs.kind() == INLAND_SUB_SEA_LAKE && dnIbs.eqLevel() < SEA - 0.5) {
                        dnSubSea = true;
                    }
                }
                if (dnSubSea) {
                    snapFloor = SEA - 1.0;
                }
            }
            this.seaSnapFloor = snapFloor;
            double tx0 = (isCubic ? c1x : this.p1x) - p0x, tz0 = (isCubic ? c1z : this.p1z) - p0z;
            double tl0 = Math.sqrt(tx0 * tx0 + tz0 * tz0);
            if (tl0 < 1e-6) { tx0 = p2x - p0x; tz0 = p2z - p0z; tl0 = Math.sqrt(tx0 * tx0 + tz0 * tz0); }
            this.t0x = tl0 > 1e-6 ? tx0 / tl0 : 0.0;
            this.t0z = tl0 > 1e-6 ? tz0 / tl0 : 0.0;
            this.vMaxBound = wash ? WASH_VALLEY_MAX : VALLEY_MAX;
            this.wetReach0 = Math.max(1.0, this.wMax);
            this.arid = sstep01((ARID_P1 - precip(st, cellX(this.p1x), cellZ(this.p1z))) / (ARID_P1 - ARID_P0))
                * sstep01((MacroClimate.temperature(this.p1x, this.p1z) - 1.0) / 5.0);
            this.qMinX = isCubic ? Math.min(Math.min(p0x, p2x), Math.min(c1x, c2x)) : Math.min(p0x, Math.min(this.p1x, p2x));
            this.qMaxX = isCubic ? Math.max(Math.max(p0x, p2x), Math.max(c1x, c2x)) : Math.max(p0x, Math.max(this.p1x, p2x));
            this.qMinZ = isCubic ? Math.min(Math.min(p0z, p2z), Math.min(c1z, c2z)) : Math.min(p0z, Math.min(this.p1z, p2z));
            this.qMaxZ = isCubic ? Math.max(Math.max(p0z, p2z), Math.max(c1z, c2z)) : Math.max(p0z, Math.max(this.p1z, p2z));
            this.bMinX = Math.min(pl.minX, this.qMinX);
            this.bMaxX = Math.max(pl.maxX, this.qMaxX);
            this.bMinZ = Math.min(pl.minZ, this.qMinZ);
            this.bMaxZ = Math.max(pl.maxZ, this.qMaxZ);
            for (int k = 0; k <= 8; k++) {
                double tk = k / 8.0, omt = 1.0 - tk;
                if (isCubic) {
                    double omt2 = omt * omt, tk2 = tk * tk;
                    double k0 = omt2 * omt, k1 = 3.0 * omt2 * tk, k2 = 3.0 * omt * tk2, k3 = tk2 * tk;
                    this.qSx[k] = k0 * p0x + k1 * c1x + k2 * c2x + k3 * p2x;
                    this.qSz[k] = k0 * p0z + k1 * c1z + k2 * c2z + k3 * p2z;
                } else {
                    this.qSx[k] = omt * omt * p0x + 2.0 * omt * tk * this.p1x + tk * tk * p2x;
                    this.qSz[k] = omt * omt * p0z + 2.0 * omt * tk * this.p1z + tk * tk * p2z;
                }
            }
        }

        double nonFallLevelAt(double t) {
            double tb = backwaterT < 0.999 ? (t >= backwaterT ? 1.0 : sstep01(t / backwaterT)) : t;
            double omt = 1.0 - tb;
            return omt * omt * l0 + 2.0 * omt * tb * l1 + tb * tb * l2;
        }

        double[] headWorld(State st) {
            double[] hw = this.headWorld;
            if (hw != null) return hw;
            // 锚定到真实蜿蜒折线起点 pl[0]，避免跨格偏移使 pl[0] 落入未蜿蜒 p0 法平面后方并在河道开端堆出水坝
            double[] u0 = (pl.xs.length > 0) ? unwarp(st, pl.xs[0], pl.zs[0]) : unwarp(st, p0x, p0z);
            double utx = t0x, utz = t0z;
            if (pl.xs.length >= 2) {
                double[] uEnd = unwarp(st, pl.xs[pl.xs.length - 1], pl.zs[pl.xs.length - 1]);
                for (int i = 1; i < pl.xs.length; i++) {
                    double[] ui = unwarp(st, pl.xs[i], pl.zs[i]);
                    double dx = ui[0] - u0[0], dz = ui[1] - u0[1];
                    double len = Math.sqrt(dx * dx + dz * dz);
                    if (len >= 16.0 || i == pl.xs.length - 1) {
                        if (len > 1e-6) {
                            utx = dx / len;
                            utz = dz / len;
                            break;
                        }
                    }
                }
                if (utx == 0.0 && utz == 0.0) {
                    double dx = uEnd[0] - u0[0], dz = uEnd[1] - u0[1];
                    double len = Math.sqrt(dx * dx + dz * dz);
                    if (len > 1e-6) { utx = dx / len; utz = dz / len; }
                }
            }
            hw = new double[] {u0[0], u0[1], utx, utz};
            this.headWorld = hw;
            return hw;
        }

        private static final int CROSS_STRIDE = 4;
        private volatile double[] crossMinH;
        private volatile double[] crossMinSlp;
        private volatile double[] crossWetW;
        private volatile double[] monoLv;
        private volatile double[] trenchExtraL;
        private volatile double[] trenchExtraR;
        private volatile double[] worldX;
        private volatile double[] worldZ;
        private volatile int crossStride = CROSS_STRIDE;
        private volatile byte mayBeTrench; // 0=未查, 1=非深槽, 2=可能封闭断层深槽

        boolean hasTrenchCandidate() {
            byte f = this.mayBeTrench;
            if (f != 0) return f == 2;
            boolean yes = false;
            if (!wash && !offshore && segSlope < 0.032
                    && Double.isFinite(l0) && Double.isFinite(l1) && Double.isFinite(l2)) {
                double lvHi = Math.max(l0, Math.max(l1, l2));
                if (lvHi > SEA + 1.5) {
                    int n = pl.xs.length;
                    if (n >= 1) {
                        int[] idxs = {0, n >> 2, n >> 1, (n * 3) >> 2, n - 1};
                        double dT = !Double.isNaN(tMouth) ? Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen)) : 0.0;
                        double[] hydK = new double[3];
                        for (int idx : idxs) {
                            double tk = pl.ts[idx];
                            double lvAt = pieceLevelAt(this, tk);
                            if (Double.isFinite(lvAt) && lvAt > SEA + 1.5) {
                                double px = pl.xs[idx], pz = pl.zs[idx];
                                double thr = lvAt - 0.35;
                                if (preHydroHeight(px, pz) < thr) {
                                    yes = true;
                                    break;
                                }
                                int idxLo = Math.max(0, idx - 2);
                                int idxHi = Math.min(n - 1, idx + 2);
                                double tx = pl.xs[idxHi] - pl.xs[idxLo];
                                double tz = pl.zs[idxHi] - pl.zs[idxLo];
                                if (tx * tx + tz * tz < 1e-12) {
                                    tx = p2x - p0x;
                                    tz = p2z - p0z;
                                }
                                double tLen = Math.hypot(tx, tz);
                                if (tLen >= 1e-6) {
                                    double nx = -tz / tLen, nz = tx / tLen;
                                    double qk = Math.max(0.0, qAt(tk, q0, q1, q2, jn));
                                    double fwk = !Double.isNaN(tMouth)
                                        ? 1.0 + mouthEstScale * sstep01((tk - (tMouth - dT)) / dT)
                                        : 1.0 + est * tk * tk;
                                    double relk = 1.0 - ((1.0 - tk) * (1.0 - tk) * pl.lw0 + 2.0 * tk * (1.0 - tk) * pl.lw1 + tk * tk * pl.lw2);
                                    evalPieceHydraulics(this, tk, qk, 0.0, lvAt, relk, 0.0, 0.0, fwk, 0.0, false, hydK);
                                    double edgeOff = Math.max(1.0, hydK[0]) + 6.0;
                                    if (preHydroHeight(px + nx * edgeOff, pz + nz * edgeOff) < thr
                                            || preHydroHeight(px - nx * edgeOff, pz - nz * edgeOff) < thr) {
                                        yes = true;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            this.mayBeTrench = (byte) (yes ? 2 : 1);
            return yes;
        }

        void projectWorldToMono(State st, double x, double z, int bi, double bu, double dRaw, double wwBank, double[] out3) {
            double[] rxs = this.worldX;
            double[] rzs = this.worldZ;
            int n = pl.xs.length;
            if (rxs == null && n >= 2) {
                double[] tx = new double[n];
                double[] tz = new double[n];
                for (int k = 0; k < n; k++) {
                    double[] rw = unwarp(st, pl.xs[k], pl.zs[k]);
                    tx[k] = rw[0];
                    tz[k] = rw[1];
                }
                this.worldZ = tz;
                this.worldX = tx;
                rxs = tx;
                rzs = tz;
            }
            int biUse = bi;
            double buUse = bu;
            if (rxs != null && rzs != null && n >= 2) {
                int k0 = Math.max(0, bi - 3);
                int k1 = Math.min(n - 2, bi + 3);
                int bestK = Math.max(0, Math.min(n - 2, bi));
                double bestU = bu;
                double bestD2 = Double.POSITIVE_INFINITY;
                double px0 = x, pz0 = z;
                for (int k = k0; k <= k1; k++) {
                    double ax = rxs[k], az = rzs[k];
                    double rx = rxs[k + 1] - ax, rz = rzs[k + 1] - az;
                    double r2 = rx * rx + rz * rz;
                    double u = r2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((x - ax) * rx + (z - az) * rz) / r2)) : 0.0;
                    double px = ax + u * rx, pz = az + u * rz;
                    double dx = x - px, dz = z - pz;
                    double d2 = dx * dx + dz * dz;
                    if (d2 < bestD2) {
                        bestD2 = d2;
                        bestK = k;
                        bestU = u;
                        px0 = px;
                        pz0 = pz;
                    }
                }
                int jA0 = Math.max(0, bestK - 1), jA1 = Math.min(n - 1, bestK + 1);
                double spanA = Math.max(1, jA1 - jA0);
                double vxA = (rxs[jA1] - rxs[jA0]) / spanA, vzA = (rzs[jA1] - rzs[jA0]) / spanA;
                int jB = Math.min(n - 1, bestK + 1);
                int jB0 = Math.max(0, jB - 1), jB1 = Math.min(n - 1, jB + 1);
                double spanB = Math.max(1, jB1 - jB0);
                double vxB = (rxs[jB1] - rxs[jB0]) / spanB, vzB = (rzs[jB1] - rzs[jB0]) / spanB;
                double tx = vxA + (vxB - vxA) * bestU, tz = vzA + (vzB - vzA) * bestU;
                double t2 = tx * tx + tz * tz;
                double dv = t2 > 1e-9 ? Math.max(-1.0, Math.min(1.0, ((x - px0) * tx + (z - pz0) * tz) / t2)) : 0.0;
                double vpos = Math.max(0.0, Math.min(n - 1.0 - 1e-9, (bestK + bestU) + dv));
                if (dRaw > wwBank && Double.isFinite(bestD2)) {
                    double dW = Math.sqrt(bestD2);
                    double sig = Math.min(24.0, Math.max(4.0, 0.85 * dW));
                    double twoSig2 = 2.0 * sig * sig;
                    double inv2s2 = 1.0 / twoSig2;
                    double cutoff2 = 12.0 * twoSig2;
                    double stepEst = pl.arcLen / Math.max(1.0, n - 1.0);
                    int pad = Math.max(4, (int) Math.ceil(3.5 * sig / Math.max(2.0, stepEst)));
                    int sk0 = Math.max(0, bestK - pad);
                    int sk1 = Math.min(n - 2, bestK + pad);
                    double sumW = 0.0, sumV = 0.0;
                    for (int k = sk0; k <= sk1; k++) {
                        double ax = rxs[k], az = rzs[k];
                        double rx = rxs[k + 1] - ax, rz = rzs[k + 1] - az;
                        double sl = Math.sqrt(rx * rx + rz * rz);
                        if (sl <= 1e-6) continue;
                        for (int m = 0; m < 4; m++) {
                            double u = (m + 0.5) * 0.25;
                            double sx = ax + u * rx, sz = az + u * rz;
                            double ex2 = Math.max(0.0, (x - sx) * (x - sx) + (z - sz) * (z - sz) - bestD2);
                            if (ex2 < cutoff2) {
                                double wt = sl * Math.exp(-ex2 * inv2s2);
                                sumW += wt;
                                sumV += wt * (k + u);
                            }
                        }
                    }
                    if (sk0 == 0) {
                        double rx = rxs[1] - rxs[0], rz = rzs[1] - rzs[0];
                        double sl = Math.sqrt(rx * rx + rz * rz);
                        if (sl > 1e-6) {
                            for (int e = 1; e <= 3; e++) {
                                double ax = rxs[0] - e * rx, az = rzs[0] - e * rz;
                                for (int m = 0; m < 4; m++) {
                                    double u = (m + 0.5) * 0.25;
                                    double sx = ax + u * rx, sz = az + u * rz;
                                    double ex2 = Math.max(0.0, (x - sx) * (x - sx) + (z - sz) * (z - sz) - bestD2);
                                    if (ex2 < cutoff2) {
                                        double wt = sl * Math.exp(-ex2 * inv2s2);
                                        sumW += wt;
                                        sumV += wt * (-e + u);
                                    }
                                }
                            }
                        }
                    }
                    if (sk1 == n - 2) {
                        double rx = rxs[n - 1] - rxs[n - 2], rz = rzs[n - 1] - rzs[n - 2];
                        double sl = Math.sqrt(rx * rx + rz * rz);
                        if (sl > 1e-6) {
                            for (int e = 0; e < 3; e++) {
                                double ax = rxs[n - 1] + e * rx, az = rzs[n - 1] + e * rz;
                                for (int m = 0; m < 4; m++) {
                                    double u = (m + 0.5) * 0.25;
                                    double sx = ax + u * rx, sz = az + u * rz;
                                    double ex2 = Math.max(0.0, (x - sx) * (x - sx) + (z - sz) * (z - sz) - bestD2);
                                    if (ex2 < cutoff2) {
                                        double wt = sl * Math.exp(-ex2 * inv2s2);
                                        sumW += wt;
                                        sumV += wt * ((n - 1) + e + u);
                                    }
                                }
                            }
                        }
                    }
                    if (sumW > 0.0) {
                        double vposSoft = Math.max(0.0, Math.min(n - 1.0 - 1e-9, sumV / sumW));
                        double uSoft = sstep01((dRaw - wwBank) / 2.0);
                        vpos = vpos + (vposSoft - vpos) * uSoft;
                    }
                }
                biUse = (int) vpos;
                buUse = vpos - biUse;
            }
            crossMinSlopeAndMonoAt(st, biUse, buUse, out3);
        }

        double crossMinAt(State st, int bi, double bu) {
            double[] tmp = new double[3];
            crossMinSlopeAndMonoAt(st, bi, bu, tmp);
            return tmp[0];
        }

        void crossMinAndSlopeAt(State st, int bi, double bu, double[] out2) {
            double[] tmp = new double[3];
            crossMinSlopeAndMonoAt(st, bi, bu, tmp);
            out2[0] = tmp[0];
            out2[1] = tmp[1];
        }

        double monoLevelAt(State st, double t) {
            if (wash || Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
                return pieceLevelAt(this, t);
            }
            int nSeg = Math.max(1, pl.xs.length - 1);
            double clamped = Math.max(0.0, Math.min(1.0, t));
            double f = Math.min(nSeg - 1e-9, clamped * nSeg);
            int bi = Math.max(0, Math.min(nSeg - 1, (int) f));
            double bu = Math.max(0.0, Math.min(1.0, f - bi));
            double[] out3 = new double[3];
            crossMinSlopeAndMonoAt(st, bi, bu, out3);
            return Double.isFinite(out3[2]) ? out3[2] : pieceLevelAt(this, clamped);
        }

        void crossMinSlopeAndMonoAt(State st, int bi, double bu, double[] out3) {
            double[] arr = this.crossMinH;
            double[] slp;
            double[] mlv;
            int stride;
            int n = pl.xs.length;
            if (arr == null) {
                int stStep = fallDrop > 0.0 ? 1 : CROSS_STRIDE;
                int m = n <= 1 ? 1 : ((n - 1) + stStep - 1) / stStep + 1;
                arr = new double[m];
                slp = new double[m];
                mlv = new double[m];
                double[] wwArr = new double[m];
                double dT = !Double.isNaN(tMouth) ? Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen)) : 0.0;
                double tfPool = fallDrop > 0.0 ? fallPoolT : 0.0;
                for (int s = 0; s < m; s++) {
                    int idx = Math.min(n - 1, s * stStep);
                    double[] r = unwarp(st, pl.xs[idx], pl.zs[idx]);
                    double rx = r[0], rz = r[1];
                    double tx, tz;
                    if (idx == 0) {
                        tx = (isCubic ? c1x : p1x) - p0x;
                        tz = (isCubic ? c1z : p1z) - p0z;
                        if (tx * tx + tz * tz < 1e-12) {
                            tx = p2x - p0x;
                            tz = p2z - p0z;
                        }
                    } else if (idx == n - 1) {
                        tx = p2x - (isCubic ? c2x : p1x);
                        tz = p2z - (isCubic ? c2z : p1z);
                        if (tx * tx + tz * tz < 1e-12) {
                            tx = p2x - p0x;
                            tz = p2z - p0z;
                        }
                    } else {
                        tx = pl.xs[idx + 1] - pl.xs[idx - 1];
                        tz = pl.zs[idx + 1] - pl.zs[idx - 1];
                    }
                    double tl = Math.sqrt(tx * tx + tz * tz);
                    double nx = tl > 1e-9 ? -tz / tl : 0.0;
                    double nz = tl > 1e-9 ? tx / tl : 1.0;
                    double tk = pl.ts[idx];
                    double qk = Math.max(0.0, qAt(tk, q0, q1, q2, jn));
                    double fwk = !Double.isNaN(tMouth)
                        ? 1.0 + mouthEstScale * sstep01((tk - (tMouth - dT)) / dT)
                        : 1.0 + est * tk * tk;
                    double poolWk = 0.0;
                    if (fallDrop > 0.0) {
                        double dp = (tk - tfPool) / 0.045;
                        if (dp > -1.0 && dp < 1.0) {
                            double qPool = 1.0 - dp * dp;
                            poolWk = poolWidthMax * qPool * qPool;
                        }
                    }
                    double[] hydK = new double[3];
                    evalPieceHydraulics(this, tk, qk, 0.0, Double.isFinite(l1) ? l1 : SEA,
                        1.0 - ((1.0 - tk) * (1.0 - tk) * pl.lw0 + 2.0 * tk * (1.0 - tk) * pl.lw1 + tk * tk * pl.lw2),
                        0.0, 0.0, fwk, poolWk, false, hydK);
                    double islSc = this.island != null ? this.island.scourAt(tk) : 0.0;
                    double wk = hydK[0] + islSc + 2.0;
                    wwArr[s] = Math.max(1.0, hydK[0] + islSc);
                    double minH = preHydroHeight(rx, rz);
                    minH = Math.min(minH, preHydroHeight(rx + 0.5 * wk * nx, rz + 0.5 * wk * nz));
                    minH = Math.min(minH, preHydroHeight(rx - 0.5 * wk * nx, rz - 0.5 * wk * nz));
                    minH = Math.min(minH, preHydroHeight(rx + wk * nx, rz + wk * nz));
                    minH = Math.min(minH, preHydroHeight(rx - wk * nx, rz - wk * nz));
                    arr[s] = minH;
                }
                double stepVert = pl.arcLen / Math.max(1.0, n - 1.0);
                for (int s = 0; s < m; s++) {
                    int sLo = Math.max(0, s - 1), sHi = Math.min(m - 1, s + 1);
                    int idxLo = Math.min(n - 1, sLo * stStep);
                    int idxHi = Math.min(n - 1, sHi * stStep);
                    double span = Math.max(1.0, (idxHi - idxLo) * stepVert);
                    slp[s] = Math.abs(arr[sHi] - arr[sLo]) / span;
                }
                if (!wash && Double.isFinite(l0) && Double.isFinite(l1) && Double.isFinite(l2)) {
                    double baseEnd = Math.min(l0, Math.min(l1, l2));
                    double seaFloor = Math.min(SEA, baseEnd);
                    for (int s = 0; s < m; s++) {
                        int idx = Math.min(n - 1, s * stStep);
                        double tk = pl.ts[idx];
                        double rawLv;
                        double fallSteepS = 0.0;
                        if (fallDrop > 0.0) {
                            double uFall = (tk - (fallT - fallHw)) / (2.0 * fallHw);
                            double tw = 0.25 * tk + 0.75 * sstep01(uFall);
                            double a0w = (1.0 - tw) * (1.0 - tw), a1w = 2.0 * tw * (1.0 - tw), a2w = tw * tw;
                            rawLv = a0w * l0 + a1w * l1 + a2w * l2;
                            fallSteepS = 1.0 - sstep01((Math.abs(tk - fallT) - Math.max(0.12, fallHw + 0.06)) / 0.08);
                        } else {
                            rawLv = nonFallLevelAt(tk);
                        }
                        double reliefS = 1.0 - ((1.0 - tk) * (1.0 - tk) * pl.lw0 + 2.0 * tk * (1.0 - tk) * pl.lw1 + tk * tk * pl.lw2);
                        double locSlope = Math.max(segSlope, slp[s]);
                        double sIncS = Math.max(fallSteepS, sstep01((locSlope - 0.012) / 0.036));
                        double nonFallSteepS = (1.0 - fallSteepS) * sstep01((locSlope - 0.04) / 0.16);
                        double seaRampS = sstep01((arr[s] - seaFloor - 1.0) / 3.0);
                        double capS = Math.max(arr[s] - Math.max(1.45 * seaRampS, 0.2 + 0.8 * reliefS)
                            - (0.95 * sIncS + 1.15 * nonFallSteepS) * seaRampS, seaFloor);
                        double targetS = Math.max(baseEnd, Math.min(rawLv, capS));
                        mlv[s] = (s == 0) ? Math.min(l0, targetS) : Math.min(mlv[s - 1], targetS);
                    }
                    mlv[m - 1] = Math.min(mlv[m - 1], baseEnd);
                } else {
                    java.util.Arrays.fill(mlv, Double.NaN);
                }
                this.crossStride = stStep;
                this.crossMinSlp = slp;
                this.crossWetW = wwArr;
                this.monoLv = mlv;
                this.crossMinH = arr;
                stride = stStep;
            } else {
                slp = this.crossMinSlp;
                mlv = this.monoLv;
                stride = this.crossStride;
            }
            int m = arr.length;
            if (m <= 1) {
                out3[0] = arr[0];
                out3[1] = slp != null ? slp[0] : 0.0;
                out3[2] = mlv != null ? mlv[0] : Double.NaN;
                return;
            }
            double vpos = bi + bu;
            int lastBase = (m - 2) * stride;
            if (vpos >= lastBase) {
                double denom = Math.max(1.0, (n - 1) - lastBase);
                double u = Math.max(0.0, Math.min(1.0, (vpos - lastBase) / denom));
                out3[0] = arr[m - 2] + (arr[m - 1] - arr[m - 2]) * u;
                out3[1] = slp[m - 2] + (slp[m - 1] - slp[m - 2]) * u;
                out3[2] = mlv != null ? mlv[m - 2] + (mlv[m - 1] - mlv[m - 2]) * u : Double.NaN;
                return;
            }
            int s = Math.max(0, (int) (vpos / stride));
            double u = Math.max(0.0, Math.min(1.0, (vpos - s * stride) / stride));
            out3[0] = arr[s] + (arr[s + 1] - arr[s]) * u;
            out3[1] = slp[s] + (slp[s + 1] - slp[s]) * u;
            out3[2] = mlv != null ? mlv[s] + (mlv[s + 1] - mlv[s]) * u : Double.NaN;
        }

        private double evalSideTrenchNode(int s, boolean left, double[] arr, double[] mlv, double[] wwArr, double[] sideArr, int n, int stride) {
            double v = sideArr[s];
            if (!Double.isNaN(v)) return v;
            double res = 0.0;
            double surf = mlv[s];
            if (Double.isFinite(surf) && surf > SEA + 1.5 && surf - arr[s] > -0.5 && surf - arr[s] <= 14.0) {
                int idx = Math.min(n - 1, s * stride);
                int idxLo = Math.max(0, idx - 2);
                int idxHi = Math.min(n - 1, idx + 2);
                double tx = pl.xs[idxHi] - pl.xs[idxLo];
                double tz = pl.zs[idxHi] - pl.zs[idxLo];
                if (tx * tx + tz * tz < 1e-12) {
                    tx = p2x - p0x;
                    tz = p2z - p0z;
                }
                double tLen = Math.hypot(tx, tz);
                if (tLen >= 1e-6) {
                    double nx = left ? (-tz / tLen) : (tz / tLen);
                    double nz = left ? (tx / tLen) : (-tx / tLen);
                    res = enclosedTrenchSideExtra2D(pl, pl.xs[idx], pl.zs[idx], nx, nz, wwArr[s], surf);
                }
            }
            sideArr[s] = res;
            return res;
        }

        /** Wave 5: 沿河段按 CROSS_STRIDE 逐槽懒缓存左右独立 2D 360° 封闭断层深槽外扩半宽（left=true 对应 side>=0，left=false 对应 side<0）。 */
        double trenchWallExtraAt(State st, int bi, double bu, boolean left) {
            double[] arr = this.crossMinH;
            double[] mlv = this.monoLv;
            double[] wwArr = this.crossWetW;
            if (arr == null || mlv == null || wwArr == null) return 0.0;
            int n = pl.xs.length;
            int stride = this.crossStride;
            int m = arr.length;
            double[] sideArr = left ? this.trenchExtraL : this.trenchExtraR;
            if (sideArr == null) {
                synchronized (this) {
                    sideArr = left ? this.trenchExtraL : this.trenchExtraR;
                    if (sideArr == null) {
                        sideArr = new double[m];
                        java.util.Arrays.fill(sideArr, Double.NaN);
                        if (left) this.trenchExtraL = sideArr;
                        else this.trenchExtraR = sideArr;
                    }
                }
            }
            if (m <= 1) return evalSideTrenchNode(0, left, arr, mlv, wwArr, sideArr, n, stride);
            double vpos = bi + bu;
            int lastBase = (m - 2) * stride;
            if (vpos >= lastBase) {
                double denom = Math.max(1.0, (n - 1) - lastBase);
                double u = Math.max(0.0, Math.min(1.0, (vpos - lastBase) / denom));
                double e0 = evalSideTrenchNode(m - 2, left, arr, mlv, wwArr, sideArr, n, stride);
                double e1 = evalSideTrenchNode(m - 1, left, arr, mlv, wwArr, sideArr, n, stride);
                return e0 + (e1 - e0) * u;
            }
            int s = Math.max(0, (int) (vpos / stride));
            double u = Math.max(0.0, Math.min(1.0, (vpos - s * stride) / stride));
            double e0 = evalSideTrenchNode(s, left, arr, mlv, wwArr, sideArr, n, stride);
            double e1 = evalSideTrenchNode(s + 1, left, arr, mlv, wwArr, sideArr, n, stride);
            return e0 + (e1 - e0) * u;
        }
    }

    /** 世界坐标直通（3B-3 已退役 390m 全局 warp，保留签名兼容测试探针）。 */
    static double[] unwarp(State st, double wx, double wz) {
        return new double[]{wx, wz};
    }

    /**
     * 0080u 粗格 (cx,cz) 的入海口：{真实 x, z, 流向 dx, dz, 流量}；不是入海格或河道没穿过海岸线 → null。
     */
    public static double[] mouthAt(int cx, int cz) {
        State st = state();
        long k = key(cx, cz);
        double[] v = st.mouths.get(k);
        if (v == null) {
            v = NO_MOUTH;
            // 内陆格（3×3 粗格都高出海平面 20 以上）不会有入海点，免建窗口（W5 冷启动）
            boolean near = false;
            for (int dz = -1; dz <= 1 && !near; dz++) for (int dx = -1; dx <= 1; dx++) if (height(st, cx + dx, cz + dz) < SEA + 20) { near = true; break; }
            HCell c = near ? cell(st, cx, cz) : null;
            if (c != null && c.river && !c.wash) {
                for (Piece pc : cellPieces(st, cx, cz)) {
                    if (pc.c != c || pc.mouth == null || (pc.taper != 0 && pc.taper != 3)) continue;   // 含独立入海口 taper=3
                    double qMouth = Math.max(0.0, c.q);
                    double endX = pc.mouth[0], endZ = pc.mouth[1], endTx = pc.mouth[2], endTz = pc.mouth[3];
                    double endHw = Discharge.halfWidth(qMouth);
                    if (pc.pl != null && pc.pl.xs.length >= 2) {
                        int nPl = pc.pl.xs.length;
                        double[] rEnd = unwarp(st, pc.pl.xs[nPl - 1], pc.pl.zs[nPl - 1]);
                        double[] rPrev = unwarp(st, pc.pl.xs[nPl - 2], pc.pl.zs[nPl - 2]);
                        endX = rEnd[0];
                        endZ = rEnd[1];
                        double tdx = rEnd[0] - rPrev[0], tdz = rEnd[1] - rPrev[1];
                        double tl = Math.hypot(tdx, tdz);
                        if (tl > 1e-6) {
                            endTx = tdx / tl;
                            endTz = tdz / tl;
                        }
                        double qEnd = Math.max(0.0, qAt(1.0, pc.q0, pc.q1, pc.q2, pc.jn));
                        double fwEnd = !Double.isNaN(pc.tMouth) ? (1.0 + pc.mouthEstScale) : (1.0 + pc.est);
                        double lvEnd = Double.isFinite(pc.l2) ? pc.l2 : SEA;
                        double[] wd = new double[3];
                        evalPieceHydraulics(pc, 1.0, qEnd, 0.0, lvEnd, 1.0 - pc.pl.lw2, 0.0, 0.0, fwEnd, 0.0, true, wd);
                        endHw = Math.max(1.5, wd[0] + (pc.island != null ? pc.island.scourAt(1.0) : 0.0));
                    }
                    v = new double[]{pc.mouth[0], pc.mouth[1], pc.mouth[2], pc.mouth[3], qMouth, cellSedFlux(cx, cz),
                        endX, endZ, endTx, endTz, endHw};
                    break;
                }
            }
            if (st.mouths.size() > CACHE_MAX) st.mouths.clear();
            st.mouths.put(k, v);
        }
        return v == NO_MOUTH ? null : v;
    }

    /** 入湖口几何：{mouthX, mouthZ, dirX, dirZ, q, sedFlux, lakeLevel}，非入湖河段返回 null。 */
    public static double[] lakeMouthAt(int cx, int cz) {
        State st = state();
        long k = key(cx, cz);
        double[] v = st.lakeMouths.get(k);
        if (v == null) {
            v = NO_MOUTH;
            if (wetBoxesAt(st, cx, cz).length > 0 || hasEnclosedBasinNear(st, cx, cz)) {
                HCell c = cell(st, cx, cz);
                if (c != null && c.river && !c.wash && !c.lake && !c.dryLake && c.q > 0.0) {
                    for (Piece pc : cellPieces(st, cx, cz)) {
                        if (pc.c != c || pc.wash || pc.offshore || c.dir < 0 || pc.pl == null
                                || (pc.taper != 0 && pc.taper != 3)) continue;
                        int nx = pc.outCx, nz = pc.outCz;
                        if (nx == Integer.MIN_VALUE || nz == Integer.MIN_VALUE) continue;
                        double lakeLv = lakeLevelOf(st, nx, nz);
                        if (!Double.isFinite(lakeLv) && !isRawAtLeastSea(st, nx, nz) && isRawEnclosed(st, nx, nz)) {
                            InlandBasinState ibs = inlandBasinState(st, nx, nz);
                            if (ibs.kind() == INLAND_SUB_SEA_LAKE || ibs.kind() == INLAND_HIGH_OVERFLOW) {
                                lakeLv = ibs.eqLevel();
                            }
                        }
                        if (!Double.isFinite(lakeLv)) continue;
                        double[] w0 = polyAt(pc.pl, 0.0), r0 = unwarp(st, w0[0], w0[1]);
                        double h0 = preHydroHeight(r0[0], r0[1]);
                        double tCross = -1.0;
                        if (h0 <= lakeLv) {
                            tCross = 0.15;
                        } else {
                            double prevT = 0.0, hPrev = h0;
                            for (int s = 1; s <= 8; s++) {
                                double curT = s / 8.0;
                                double[] wCur = polyAt(pc.pl, curT), rCur = unwarp(st, wCur[0], wCur[1]);
                                double hCur = preHydroHeight(rCur[0], rCur[1]);
                                if (hCur <= lakeLv) {
                                    double lo = prevT, hi = curT;
                                    for (int b = 0; b < 8; b++) {
                                        double mid = 0.5 * (lo + hi);
                                        double[] wm = polyAt(pc.pl, mid), rm = unwarp(st, wm[0], wm[1]);
                                        if (preHydroHeight(rm[0], rm[1]) > lakeLv) lo = mid; else hi = mid;
                                    }
                                    tCross = 0.5 * (lo + hi);
                                    break;
                                }
                                prevT = curT;
                                hPrev = hCur;
                            }
                            if (tCross < 0.0 && hPrev <= lakeLv + 3.5) tCross = 0.90;
                        }
                        if (tCross < 0.0) continue;
                        double[] wc = polyAt(pc.pl, tCross), rc = unwarp(st, wc[0], wc[1]);
                        double tA = Math.max(0.0, tCross - 0.03), tB = Math.min(1.0, tCross + 0.03);
                        double[] wa = polyAt(pc.pl, tA), ra = unwarp(st, wa[0], wa[1]);
                        double[] wb = polyAt(pc.pl, tB), rb = unwarp(st, wb[0], wb[1]);
                        double dx = rb[0] - ra[0], dz = rb[1] - ra[1];
                        double len = Math.hypot(dx, dz);
                        if (len < 1e-4) {
                            dx = nx - cx; dz = nz - cz;
                            len = Math.max(1e-6, Math.hypot(dx, dz));
                        }
                        v = new double[]{rc[0], rc[1], dx / len, dz / len, Math.max(0.0, c.q), cellSedFlux(cx, cz), lakeLv};
                        break;
                    }
                }
            }
            if (st.lakeMouths.size() > CACHE_MAX) st.lakeMouths.clear();
            double[] prev = st.lakeMouths.putIfAbsent(k, v);
            if (prev != null) v = prev;
        }
        return v == NO_MOUTH ? null : v;
    }

    /** 0.5.0 山前干旱渗失河/干河床探针：检查周边 3×3 粗格是否存在渗失段或干旱干河床，返回 {cxp, czp, dirX, dirZ, q} 或 null。 */
    public static double[] nearestAridWashCell(double x, double z) {
        State st = state();
        int cx0 = cellX(x), cz0 = cellZ(z);
        double bestD2 = Double.POSITIVE_INFINITY;
        double[] best = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ax = cx0 + dx, az = cz0 + dz;
                double axp = cellCenter(ax), azp = cellCenter(az);
                if (isSeaOrLakeCell(axp, azp) || height(st, ax, az) < SEA + 2.0) continue;
                HCell c = cell(st, ax, az);
                if (c == null) continue;
                boolean hit = c.wash && c.q > 0.0;
                if (!hit && c.river && !c.wash && c.dir >= 0 && c.dir <= 7) {
                    HCell dn = cell(st, ax + NEIGHBORS[c.dir][0], az + NEIGHBORS[c.dir][1]);
                    hit = dn != null && dn.wash;
                }
                if (!hit) continue;
                double ddx = axp - x, ddz = azp - z;
                double d2 = ddx * ddx + ddz * ddz;
                if (d2 < bestD2) {
                    bestD2 = d2;
                    double vx = (c.dir >= 0 && c.dir <= 7) ? NEIGHBORS[c.dir][0] : 1.0;
                    double vz = (c.dir >= 0 && c.dir <= 7) ? NEIGHBORS[c.dir][1] : 0.0;
                    double vl = Math.max(1e-6, Math.hypot(vx, vz));
                    best = new double[]{axp, azp, vx / vl, vz / vl, Math.max(0.5, c.q)};
                }
            }
        }
        return best;
    }

    /** 基于 Relief.geology 的无环基岩抗蚀硬度 ∈ [0, 1]（绝不回调 Geology.at 以防与 majorBaseLevel 成环）。 */
    private static double rockHardnessAt(double x, double z) {
        double[] rg = com.wegener.terrain.Relief.geology(x, z);
        return Math.max(0.0, Math.min(1.0, (1.0 - rg[13]) * 0.72 + rg[12] * 0.18 + rg[15] * 0.15));
    }

    /** 跨粗格 C⁰ 连续平滑冲积纵坡（剥离集中瀑布落差 fallDrop ≥ 8.5 格，防止瀑布上下游 500 格错掐窄）。 */
    private static double cellAlluvialSlope(State st, int cx, int cz) {
        HCell c = cell(st, cx, cz);
        if (!c.river && !c.wash) return Discharge.S_REF;
        if (c.dir < 0 || c.dir > 7) return Discharge.S_MIN;
        int nx = cx + NEIGHBORS[c.dir][0], nz = cz + NEIGHBORS[c.dir][1];
        double lvC = Double.isFinite(c.level) ? c.level : height(st, cx, cz);
        HCell dn = cell(st, nx, nz);
        double lvDn = dn.lake ? dn.level : (dn.dir == -1
            ? (Double.isFinite(dn.level) ? dn.level : SEA)
            : (Double.isFinite(dn.level) ? dn.level : height(st, nx, nz)));
        double dh = Math.max(0.0, lvC - lvDn);
        double wfFrac = 0.75 * sstep01((dh - 8.5) / 4.5);
        double dist = (c.dir & 1) == 1 ? CELL * 1.41421356237 : (double) CELL;
        return (dh * (1.0 - wfFrac)) / dist;
    }

    private static void evalVegWetFromPT(double p, double t, double lv, double lw, double[] out2) {
        out2[0] = sstep01((p - 0.14) / 0.34) * sstep01((t + 4.0) / 10.0);
        double hRef = Double.isFinite(lv) ? lv : SEA;
        out2[1] = sstep01((p - 0.38) / 0.32) * lw * sstep01((t + 1.0) / 8.0) * (1.0 - sstep01((hRef - SEA - 18.0) / 24.0));
    }

    /** 唯一共享的完整 Manning 明渠连续性求值器：{halfWidth, thalwegDepth, meanDepth}。 */
    private static void evalPieceHydraulics(Piece pc, double t, double q, double fj, double lv, double relief,
                                            double fallSteep, double locFallSlope, double fw, double poolWid,
                                            boolean applyHeadTaper, double[] outWD) {
        double a0 = (1.0 - t) * (1.0 - t), a1 = 2.0 * t * (1.0 - t), a2 = t * t;
        double s = Math.max(0.0, a0 * pc.s0 + a1 * pc.s1 + a2 * pc.s2);
        if (pc.fallDrop > 0.0 && locFallSlope > 0.0) {
            double lipU = (t - pc.fallT) / Math.max(0.015, pc.fallHw);
            if (Math.abs(lipU) < 1.0) {
                double lipBell = 1.0 - lipU * lipU;
                s += 0.35 * locFallSlope * lipBell * lipBell;
            }
        }
        double rh = a0 * pc.rh0 + a1 * pc.rh1 + a2 * pc.rh2;
        double sf = a0 * pc.sf0 + a1 * pc.sf1 + a2 * pc.sf2;
        double veg = a0 * pc.veg0 + a1 * pc.veg1 + a2 * pc.veg2;
        double wet = a0 * pc.wet0 + a1 * pc.wet1 + a2 * pc.wet2;
        double n = Discharge.bedRoughness(s, rh, wet, q);
        double rW = Discharge.aspectRatioRW(rh, sf, veg);
        Discharge.manningWidthAndMeanDepth(q, s, n, rW, outWD);
        double wAlluv = outWD[0];
        double dMean = outWD[1];
        if (fj > 1e-4) {
            double fjC = Math.min(1.0, fj);
            wAlluv += (Discharge.halfWidth(q) - wAlluv) * fjC;
            dMean += (Discharge.baseMeanDepth(q) - dMean) * fjC;
        }
        double wsSup = 26.0 * sstep01((sf - 10.0) / 70.0);
        double hLvl = Double.isFinite(lv) ? lv : SEA;
        double brEnv = (1.0 - sstep01(fj / 0.08)) * sstep01((wsSup - 6.0) / 14.0)
            * (1.0 - sstep01((relief - 0.75) / 0.10)) * sstep01((wAlluv - 5.5) / 2.5)
            * sstep01((hLvl - SEA - 8.0) / 8.0) * (1.0 - fallSteep) * (1.0 - sstep01((s - 0.012) / 0.018));
        double wBraid = wAlluv * (1.0 + 0.22 * brEnv);
        double headScale = (applyHeadTaper && pc.headTaperWidth) ? (0.28 + 0.72 * sstep01(t / 0.45)) : 1.0;
        if (applyHeadTaper && pc.headTaperWidth && t < 0.25) {
            dMean *= 0.70 + 0.30 * sstep01(t / 0.25);
        }
        outWD[0] = Math.max(Discharge.HW0, wBraid * fw * headScale) + poolWid;
        outWD[1] = Discharge.thalwegDepth(dMean);
        outWD[2] = dMean;
    }

    /** 沿折线参数 t 的 3 点平滑有符号曲率（零分配，保证 rLoc 与河心洲曲率判别 C0/C1 连续）。 */
    private static double polySmoothKapAt(Poly pl, double t) {
        if (pl == null || pl.kap == null || pl.kap.length == 0) return 0.0;
        int last = pl.kap.length - 1;
        if (last == 0) return pl.kap[0];
        double f = Math.max(0.0, Math.min(last, t * last));
        int i = Math.min(last - 1, (int) f);
        double u = f - i;
        double k0 = 0.25 * pl.kap[Math.max(0, i - 1)] + 0.50 * pl.kap[i] + 0.25 * pl.kap[Math.min(last, i + 1)];
        double k1 = 0.25 * pl.kap[i] + 0.50 * pl.kap[i + 1] + 0.25 * pl.kap[Math.min(last, i + 2)];
        return k0 + (k1 - k0) * u;
    }

    /** 顶点切向线性插值有符号横向坐标（在共享折线顶点 (k-1,1)/(k,0) 严格逐位一致，根除河心洲顶点折痕）。 */
    private static double smoothSignedSide(Poly pl, int bi, double bu, double wx, double wz, double cpx, double cpz) {
        double[] xs = pl.xs, zs = pl.zs;
        int last = xs.length - 1;
        if (last < 1) return 0.0;
        int i0 = Math.max(0, Math.min(last - 1, bi));
        int i1 = i0 + 1;
        double tx0 = xs[Math.min(last, i0 + 1)] - xs[Math.max(0, i0 - 1)];
        double tz0 = zs[Math.min(last, i0 + 1)] - zs[Math.max(0, i0 - 1)];
        double l0 = Math.hypot(tx0, tz0);
        if (l0 > 1e-9) { tx0 /= l0; tz0 /= l0; } else { tx0 = 1.0; tz0 = 0.0; }
        double tx1 = xs[Math.min(last, i1 + 1)] - xs[Math.max(0, i1 - 1)];
        double tz1 = zs[Math.min(last, i1 + 1)] - zs[Math.max(0, i1 - 1)];
        double l1 = Math.hypot(tx1, tz1);
        if (l1 > 1e-9) { tx1 /= l1; tz1 /= l1; } else { tx1 = tx0; tz1 = tz0; }
        double tx = tx0 + (tx1 - tx0) * bu;
        double tz = tz0 + (tz1 - tz0) * bu;
        double tl = Math.hypot(tx, tz);
        if (tl <= 1e-9) return 0.0;
        return (tx * (wz - cpz) - tz * (wx - cpx)) / tl;
    }

    /**
     * 0.8.1 第一性原理局部宽深比调制（弯道深潭–过渡浅滩 + 岩性束放 + 守恒双岸微非对称）：
     * 严格保持 Manning 明渠输水能力 W · D̄^(5/3) 守恒（rSec ∈ [0.84, 1.22]，wL+wR = 2·wSec），
     * 并在段端 t=0,1 平滑归 1 保证 512m 跨格 C0/C1 连续性。out4 = {wMod, depthMod, dMeanMod, wSec}。
     */
    private static void evalReachModulation(State st, Piece pc, double t, double wBase, double dMeanBase,
                                            double fj, double fallSteep, double rhLoc, double signedY, double[] out4) {
        double endW = sstep01(t / 0.14) * (1.0 - sstep01((t - 0.86) / 0.14));
        double modGate = endW * (1.0 - Math.min(1.0, fj)) * (1.0 - Math.min(1.0, fallSteep));
        if (modGate <= 1e-4 || pc.wash || pc.pl == null || pc.pl.xs.length < 2) {
            out4[0] = wBase;
            out4[1] = Discharge.thalwegDepth(dMeanBase);
            out4[2] = dMeanBase;
            out4[3] = wBase;
            return;
        }
        int last = pc.pl.xs.length - 1;
        double f = Math.max(0.0, Math.min(last, t * last));
        int idx = Math.min(last - 1, (int) f);
        double uf = f - idx;
        double ptX = pc.pl.xs[idx] + (pc.pl.xs[idx + 1] - pc.pl.xs[idx]) * uf;
        double ptZ = pc.pl.zs[idx] + (pc.pl.zs[idx + 1] - pc.pl.zs[idx]) * uf;

        double kapAbs = Math.abs(polySmoothKapAt(pc.pl, t));
        double kw = kapAbs * wBase;
        double curvTerm = 0.13 * (1.0 - 2.0 * sstep01((kw - 0.03) / 0.25));

        double nLon = valueNoise(st.seed ^ 0x1D77L, ptX, ptZ, 76.0);
        double hardGate = -0.12 * sstep01((rhLoc - 0.45) / 0.40);
        double softCove = 0.11 * (1.0 - sstep01((rhLoc - 0.15) / 0.35)) * (0.5 + 0.5 * nLon);
        double rawSec = 1.0 + (curvTerm + hardGate + softCove + 0.05 * nLon) * modGate;
        double rSec = Math.max(0.84, Math.min(1.22, rawSec));

        double islDamp = pc.island != null ? (1.0 - pc.island.envAt(t)) : 1.0;
        double asymAmp = 0.04 * modGate * islDamp * sstep01((wBase - 2.3) / 1.5);
        if (wBase >= 2.2) {
            double rMinNav = 2.2 / Math.max(1e-6, wBase * (1.0 - asymAmp));
            if (rSec < rMinNav) rSec = rMinNav;
        } else {
            if (rSec < 1.0) rSec = 1.0;
        }
        double wSec = wBase * rSec;
        double dMeanMod = dMeanBase * Math.pow(rSec, -0.6);
        double rBank = 1.0;
        if (asymAmp > 1e-4) {
            double nAsym = valueNoise(st.seed ^ 0xA51BL, ptX, ptZ, 52.0);
            double sSign = Math.tanh(signedY / Math.max(2.0, 0.35 * wSec));
            rBank = 1.0 + asymAmp * nAsym * sSign;
        }
        out4[0] = Math.max(Discharge.HW0, wSec * rBank);
        out4[1] = Discharge.thalwegDepth(dMeanMod);
        out4[2] = dMeanMod;
        out4[3] = wSec;
    }

    /** 0.8.1 低地宽缓大河植被河心洲判定（Parker 宽深比洲汊分裂 + 低切应力植被稳定判据 + Manning 1.08× 外岸冲刷扩容）。 */
    private static RiverIsland computeRiverIsland(State st, Piece pc, double tMid, double pMid, double wMaxCore, double tm) {
        if (pc.wash || pc.offshore || pc.losingEnd || pc.taper != 0 || pc.est != 0.0
                || !Double.isNaN(tm) || pc.deltaBranched || pc.karstResurg || pc.dnKarst
                || pc.fallDrop > 0.0 || pc.segSlope >= 0.007
                || Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)
                || Math.min(pc.l0, Math.min(pc.l1, pc.l2)) <= SEA + 1.5
                || tMid < 4.0 || pMid < 0.25
                || wMaxCore < 11.5 || pc.pl == null || pc.pl.arcLen < 120.0) {
            return null;
        }
        double pChance = 0.48 + 0.24 * sstep01((wMaxCore - 13.0) / 10.0);
        if (hash01(st.seed ^ 0x151A2DL, pc.ownerCx, pc.ownerCz) > pChance) return null;

        // 先做零地形查询的廉价水力/曲率预筛，按低曲率评分降序只对最优候选做 preHydroHeight/气候/湖泊校验
        final double[] tCands = {0.26, 0.34, 0.42, 0.50, 0.58, 0.66, 0.74};
        final int nc = tCands.length;
        double[] cScore = new double[nc], cT = new double[nc], cHalfT = new double[nc];
        double[] cW = new double[nc], cWIsl = new double[nc], cKap = new double[nc], cLv = new double[nc];
        int nValid = 0;
        double[] hyd = new double[3];
        final double alphaScour = 1.08;
        for (double tc : tCands) {
            double lvC = pc.nonFallLevelAt(tc);
            if (!Double.isFinite(lvC) || lvC <= SEA + 1.5) continue;
            double qC = Math.max(0.0, qAt(tc, pc.q0, pc.q1, pc.q2, pc.jn));
            double relC = 1.0 - ((1.0 - tc) * (1.0 - tc) * pc.pl.lw0 + 2.0 * tc * (1.0 - tc) * pc.pl.lw1 + tc * tc * pc.pl.lw2);
            evalPieceHydraulics(pc, tc, qC, 0.0, lvC, relC, 0.0, 0.0, 1.0, 0.0, false, hyd);
            double wC = hyd[0];
            if (wC < 11.5) continue;
            double wIsl = Math.max(3.6, Math.min(8.5, 0.28 * wC));
            double halfLen = Math.min(0.32 * pc.pl.arcLen, 3.5 * wIsl);
            if (halfLen < 12.0) continue;
            double halfT = halfLen / Math.max(1.0, pc.pl.arcLen);
            if (tc - halfT < 0.12 || tc + halfT > 0.88) continue;
            if (pc.jn != null) {
                boolean jnClash = false;
                for (int k = 0; k + 1 < pc.jn.length; k += 2) {
                    if (Math.abs(tc - pc.jn[k]) < halfT + 0.10) { jnClash = true; break; }
                }
                if (jnClash) continue;
            }
            double kapS = polySmoothKapAt(pc.pl, tc);
            double kw = Math.abs(kapS) * wC;
            if (kw >= 0.35) continue;
            double score = (1.0 / (1.0 + 6.0 * kw)) * (0.85 + 0.15 * sstep01((wC - 11.5) / 10.0));
            int pos = nValid++;
            while (pos > 0 && score > cScore[pos - 1]) {
                cScore[pos] = cScore[pos - 1]; cT[pos] = cT[pos - 1]; cHalfT[pos] = cHalfT[pos - 1];
                cW[pos] = cW[pos - 1]; cWIsl[pos] = cWIsl[pos - 1]; cKap[pos] = cKap[pos - 1]; cLv[pos] = cLv[pos - 1];
                pos--;
            }
            cScore[pos] = score; cT[pos] = tc; cHalfT[pos] = halfT;
            cW[pos] = wC; cWIsl[pos] = wIsl; cKap[pos] = kapS; cLv[pos] = lvC;
        }
        int last = pc.pl.xs.length - 1;
        for (int k = 0; k < nValid; k++) {
            double tc = cT[k], halfT = cHalfT[k], wC = cW[k], wIsl = cWIsl[k], lvC = cLv[k];
            double[] pt = polyAt(pc.pl, tc);
            double px = pt[0], pz = pt[1];
            if (MacroClimate.temperature(px, pz) < 4.0 || MacroClimate.precipitation(px, pz) < 0.25) continue;
            double lk = nearWetLakeLevel(st, px, pz);
            if (Double.isFinite(lk) && lk >= lvC - 1.5) continue;
            double hMid = preHydroHeight(px, pz);
            if (hMid < lvC + 0.35) continue;
            if (pc.canFjord && computeFjord(pc, px, pz, lvC, hMid, true) >= 0.05) continue;
            double[] pUp = polyAt(pc.pl, tc - halfT);
            double[] pDn = polyAt(pc.pl, tc + halfT);
            if (preHydroHeight(pUp[0], pUp[1]) < lvC + 0.20 || preHydroHeight(pDn[0], pDn[1]) < lvC + 0.20) continue;
            int idx = Math.max(1, Math.min(last - 1, (int) Math.round(tc * last)));
            double tx = pc.pl.xs[idx + 1] - pc.pl.xs[idx - 1];
            double tz = pc.pl.zs[idx + 1] - pc.pl.zs[idx - 1];
            double tl = Math.hypot(tx, tz);
            if (tl > 1e-6) {
                double nx = -tz / tl, nz = tx / tl;
                double bankR = wC + alphaScour * wIsl * 1.08 + 2.5;
                if (preHydroHeight(px + nx * bankR, pz + nz * bankR) < lvC + 0.10
                        || preHydroHeight(px - nx * bankR, pz - nz * bankR) < lvC + 0.10) {
                    continue;
                }
            }
            double scourMax = alphaScour * wIsl * 1.08;
            double yOffMag = Math.min(0.22 * wC, Math.max(1.2, (wC + 0.08 * wIsl) - 6.5));
            double offSign = Math.abs(cKap[k]) > 1e-4
                ? (cKap[k] > 0.0 ? 1.0 : -1.0)
                : (hash01(st.seed ^ 0x151A3L, pc.ownerCx, pc.ownerCz) < 0.5 ? 1.0 : -1.0);
            double crestMax = 1.15 + 1.15 * sstep01((wIsl - 3.6) / 4.9);
            return new RiverIsland(tc, halfT, wIsl, alphaScour, scourMax, offSign * yOffMag, crestMax);
        }
        return null;
    }

    /** 随河宽温和收敛的单口潮汐喇叭口（中小河 ×2.0–2.4，巨河收敛至 ~130–140 格全宽软封顶；分汊三角洲同步压低 0.35×）。 */
    private static double computeMouthEstScale(double[] mo, double q, double sedFlux, double est, double tm,
                                               boolean wash, double seaCliffW, boolean deltaBranched) {
        if (wash || Double.isNaN(tm) || mo == null) return est;
        double waveE = com.wegener.erosion.CoastalDynamics.mouthWaveEnergy(mo[0], mo[1], mo[2], mo[3]);
        double sedNorm = sstep01((sedFlux - 12.0) / 83.0);
        double estuaryF = sstep01((waveE - 0.32) / 0.40) * (1.0 - 0.65 * sedNorm);
        double wRef = Discharge.halfWidth(Math.max(0.0, q));
        double estBase = 0.36 + 0.96 / (1.0 + Math.pow(wRef / 14.0, 1.5));
        double rawScale = estBase * (1.0 + 0.32 * estuaryF) * (1.0 - sstep01(seaCliffW / 0.40));
        if (deltaBranched) rawScale *= 0.35;
        double wPlainEst = Discharge.manningHalfWidth(Math.max(0.0, q), Discharge.S_MIN, Discharge.N_MIN, 1.15);
        double maxScale = Math.max(0.25, 70.0 / Math.max(1.0, wPlainEst) - 1.0);
        return Math.min(rawScale, maxScale);
    }

    /** 地质/地形耦合瀑布跌水坎判定 {fallDrop, fallT, fallHw, fallHwV, fallPoolT, poolDepthMax, poolWidthMax}。 */
    private static double[] computeWaterfall(State st, Poly pl, double p1x, double p1z, double l0, double l1, double l2,
                                           boolean wash, boolean off, double tm, int taper, boolean isConfluenceTrib,
                                           boolean canFjord, double rockHard, double seaCliffW, double qMouth) {
        if (!wash && !off && !Double.isNaN(tm) && tm > 0.0 && seaCliffW >= 0.35 && qMouth < 45.0
                && Double.isFinite(l0) && l0 >= SEA + 7.5) {
            double drop = l0 - SEA;
            boolean shortMouth = tm < 0.22;
            double endT = shortMouth
                ? Math.max(0.032, Math.min(0.20, tm - 0.005))
                : Math.max(0.18, Math.min(0.95, tm - 0.015));
            double cliffCrestH = Math.max(SEA + 4.5, SEA + 0.35 * drop);
            final int NS = 10;
            double tScanLo = shortMouth ? Math.min(0.02, 0.25 * tm) : 0.10;
            for (int k = 0; k < NS; k++) {
                double tk = tScanLo + (tm - tScanLo) * k / (NS - 1.0);
                double[] p = polyAt(pl, tk);
                double[] rr = unwarp(st, p[0], p[1]);
                double hm = MacroTerrain.heightMacro(rr[0], rr[1]);
                if (k >= 1 && hm < cliffCrestH) {
                    endT = shortMouth
                        ? Math.max(0.032, Math.min(endT, tk))
                        : Math.max(0.18, Math.min(tm - 0.015, tk));
                    break;
                }
            }
            int pn2 = pl.xs.length;
            int iLo = Math.min(pn2 - 1, Math.max(0, (int) Math.floor((endT - 0.14) * (pn2 - 1))));
            int iHi = Math.min(pn2 - 1, Math.max(iLo + 1, (int) Math.ceil(endT * (pn2 - 1))));
            double locArc = 0.0;
            for (int k = iLo; k < iHi; k++) {
                double lx = pl.xs[k + 1] - pl.xs[k], lz = pl.zs[k + 1] - pl.zs[k];
                locArc += Math.sqrt(lx * lx + lz * lz);
            }
            double dtLoc = Math.max(1e-3, pl.ts[iHi] - pl.ts[iLo]);
            double dsDt = Math.max(60.0, locArc / dtLoc);
            double lMid = Double.isFinite(l1) ? l1 : 0.5 * (l0 + SEA);
            double lEnd = Double.isFinite(l2) ? l2 : SEA;
            double dlDtw = 2.0 * Math.max(Math.abs(lMid - l0), Math.abs(lEnd - lMid));
            double needHw = 0.5625 * dlDtw / (4.2 * dsDt);
            double maxHw = shortMouth
                ? Math.min(0.18, 0.48 * endT)
                : Math.min(0.18, 0.45 * (endT - 0.05));
            double fHw = shortMouth
                ? Math.max(Math.min(0.015, maxHw), Math.min(maxHw, needHw))
                : Math.max(0.04, Math.min(maxHw, needHw));
            double fT = endT - fHw;
            double fHwV = Math.max(0.07, Math.min(0.24, fHw + 0.03));
            double fPoolT = Math.min(0.97, fT + Math.max(0.05, fHw + 0.02));
            double pDep = Math.min(9.0, 2.2 + 0.30 * drop);
            double pWid = Math.min(7.0, 1.5 + 0.18 * drop);
            return new double[] {drop, fT, fHw, fHwV, fPoolT, pDep, pWid};
        }
        if (wash || off || !Double.isNaN(tm) || !Double.isFinite(l0) || !Double.isFinite(l2) || l2 < SEA + 1.5) return null;
        double drop = l0 - l2;
        if (drop < 8.5) return null;
        boolean hangCand = (isConfluenceTrib || taper == 1) && canFjord;
        if (drop < 12.0) {
            boolean faultCand = com.wegener.terrain.Relief.geology(p1x, p1z)[9] < 650.0;
            if (!hangCand && !faultCand && rockHard < 0.42) return null;
        }
        int pn = pl.xs.length;
        final int NS = 9;
        double[] hs = new double[NS], rx = new double[NS], rz = new double[NS], tsS = new double[NS];
        for (int k = 0; k < NS; k++) {
            double tk = 0.15 + 0.70 * k / (NS - 1.0);
            int idx = Math.min(pn - 1, Math.max(0, (int) Math.round(tk * (pn - 1))));
            double[] rr = unwarp(st, pl.xs[idx], pl.zs[idx]);
            rx[k] = rr[0]; rz[k] = rr[1]; tsS[k] = pl.ts[idx];
            hs[k] = MacroTerrain.heightMacro(rr[0], rr[1]);
        }
        double bestSlope = -1.0, bestScore = -1.0, fT = 0.5;
        boolean anyGeoTrig = hangCand;
        for (int k = 1; k < NS - 1; k++) {
            double abx = rx[k + 1] - rx[k - 1], abz = rz[k + 1] - rz[k - 1];
            double lenAB = Math.sqrt(abx * abx + abz * abz);
            if (lenAB < 1.0) continue;
            double slp = (hs[k - 1] - hs[k + 1]) / lenAB;
            boolean capTrig = com.wegener.terrain.Geology.strataHardness(rx[k], rz[k], hs[k - 1])
                            - com.wegener.terrain.Geology.strataHardness(rx[k], rz[k], hs[k + 1]) >= 0.26
                || rockHardnessAt(rx[k - 1], rz[k - 1]) - rockHardnessAt(rx[k + 1], rz[k + 1]) >= 0.14;
            boolean faultTrig = com.wegener.terrain.Relief.geology(rx[k], rz[k])[9] < 480.0;
            boolean geoTrig = hangCand || capTrig || faultTrig;
            if (geoTrig) anyGeoTrig = true;
            double score = slp * (1.0 + (geoTrig ? 0.55 : 0.0));
            if (score > bestScore) {
                bestScore = score;
                bestSlope = slp;
                fT = Math.max(0.25, Math.min(0.75, tsS[k]));
            }
        }
        boolean trigger = (drop >= 12.0 && (bestSlope >= 0.10 || drop >= 18.0))
            || (anyGeoTrig && drop >= 8.5 && bestSlope >= 0.065);
        if (!trigger) return null;
        int pn2 = pl.xs.length;
        int iLo = Math.min(pn2 - 1, Math.max(0, (int) Math.floor((fT - 0.10) * (pn2 - 1))));
        int iHi = Math.min(pn2 - 1, Math.max(iLo + 1, (int) Math.ceil((fT + 0.10) * (pn2 - 1))));
        double locArc = 0.0;
        for (int k = iLo; k < iHi; k++) {
            double lx = pl.xs[k + 1] - pl.xs[k], lz = pl.zs[k + 1] - pl.zs[k];
            locArc += Math.sqrt(lx * lx + lz * lz);
        }
        double dtLoc = Math.max(1e-3, pl.ts[iHi] - pl.ts[iLo]);
        double dsDt = Math.max(60.0, locArc / dtLoc);
        double lMid = Double.isFinite(l1) ? l1 : 0.5 * (l0 + l2);
        double dlDtw = 2.0 * Math.max(Math.abs(lMid - l0), Math.abs(l2 - lMid));
        double needHw = 0.5625 * dlDtw / (4.2 * dsDt);
        double maxHw = Math.min(0.20, Math.min(fT - 0.05, 0.95 - fT));
        double fHw = Math.max(0.035, Math.min(maxHw, needHw));
        double fHwV = Math.max(0.065, Math.min(0.24, fHw + 0.03));
        double fPoolT = Math.min(0.95, fT + Math.max(0.06, fHw + 0.025));
        double pDep = Math.min(9.0, 2.2 + 0.30 * drop);
        double pWid = Math.min(7.0, 1.5 + 0.18 * drop);
        return new double[] {drop, fT, fHw, fHwV, fPoolT, pDep, pWid};
    }

    private static double computeFjordSill(Piece pc, double fj, double t) {
        if (fj <= 0.15 || Double.isNaN(pc.tMouth)) return 0.0;
        double tSill = Math.max(0.15, pc.tMouth - 0.04);
        double u = (t - tSill) / 0.12;
        if (Math.abs(u) >= 1.0) return 0.0;
        double bell = 1.0 - u * u;
        return fj * bell * bell;
    }

    private static double applyFjordSill(Piece pc, Channel ch, double fj, double t) {
        double sill = computeFjordSill(pc, fj, t);
        if (fj > 0.20 && !Double.isNaN(pc.tMouth) && ch.level <= SEA + 2.0) {
            double coastFjW = sstep01((fj - 0.20) / 0.35) * (1.0 - sstep01((ch.level - SEA - 0.5) / 1.5));
            double basinExtra = 2.2 * coastFjW * (1.0 - sill);
            double sillShoal = 1.0 - 0.52 * sill;
            ch.depth = Math.max(2.2, (ch.depth + basinExtra) * sillShoal);
        }
        return sill;
    }

    private static final double[] NO_MOUTH = new double[0];
    private static final double[] NO_HEADWATER = new double[0];
    private static final Piece[] NO_PIECES = new Piece[0];

    /** 窗心粗格 (cx,cz) 的 7×7 窗内全部河段（缓存）。 */
    static Piece[] window(State st, int cx, int cz) {
        long k = key(cx, cz);
        Piece[] w = st.windows.get(k);
        if (w != null) return w;
        w = buildWindow(st, cx, cz);
        if (st.windows.size() > CACHE_MAX) st.windows.clear();
        st.windows.put(k, w);
        return w;
    }

    private static void addPiece(State st, int ownerCx, int ownerCz, java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn, boolean straitPiece) {
        addPiece(st, ownerCx, ownerCz, list, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, false, false);
    }

    private static void addPiece(State st, int ownerCx, int ownerCz, java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd) {
        addPiece(st, ownerCx, ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
            list, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd);
    }

    private static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, false);
    }

    private static void addCubicPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                      java.util.List<Piece> list,
                                      double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                      double l0, double l1, double l2, double q0, double q1, double q2,
                                      boolean wash, HCell c, double est, int taper, double[] jn,
                                      boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib) {
        Piece pc = new Piece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib);
        if (!pc.offshore) list.add(pc);
    }

    private static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            isHead && !wash, false, false, null);
    }

    private static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                 boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, false, false);
    }

    private static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                 boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                 boolean karstResurg, boolean dnKarst) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list,
            p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, false);
    }

    private static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                 boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                 boolean karstResurg, boolean dnKarst, boolean karstHead) {
        Piece pc = new Piece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, false,
            p0x, p0z, p1x, p1z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, karstHead);
        if (!pc.offshore) list.add(pc);
    }

    private static Piece createPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                                     double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                     double l0, double l1, double l2, double q0, double q1, double q2,
                                     boolean wash, HCell c, double est, int taper, double[] jn,
                                     boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                     boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                     boolean karstResurg, boolean dnKarst) {
        return createPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, isCubic,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, false);
    }

    private static Piece createPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                                     double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                     double l0, double l1, double l2, double q0, double q1, double q2,
                                     boolean wash, HCell c, double est, int taper, double[] jn,
                                     boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                     boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                     boolean karstResurg, boolean dnKarst, boolean karstHead) {
        return new Piece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, isCubic,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, karstHead);
    }

    private static double[][] warpPathCopy(State st, double[][] realPts) {
        double[][] wPts = new double[realPts.length][2];
        for (int i = 0; i < realPts.length; i++) {
            wPts[i][0] = realPts[i][0];
            wPts[i][1] = realPts[i][1];
        }
        return wPts;
    }

    private static double[][] concatLakePolyline(double[][] upPath, double p0x, double p0z,
                                                 double ccX, double ccZ,
                                                 double[][] dnPath, double p2x, double p2z) {
        java.util.ArrayList<double[]> pts = new java.util.ArrayList<>(16);
        if (upPath != null && upPath.length >= 2) {
            for (double[] pt : upPath) pts.add(new double[]{pt[0], pt[1]});
        } else {
            pts.add(new double[]{p0x, p0z});
            if (Math.hypot(ccX - p0x, ccZ - p0z) > 1.0) pts.add(new double[]{ccX, ccZ});
        }
        if (dnPath != null && dnPath.length >= 2) {
            double[] last = pts.get(pts.size() - 1);
            int startIdx = Math.hypot(dnPath[0][0] - last[0], dnPath[0][1] - last[1]) <= 1.0 ? 1 : 0;
            for (int i = startIdx; i < dnPath.length; i++) {
                pts.add(new double[]{dnPath[i][0], dnPath[i][1]});
            }
            double[] tail = pts.get(pts.size() - 1);
            if (Math.hypot(p2x - tail[0], p2z - tail[1]) > 1.0) {
                pts.add(new double[]{p2x, p2z});
            }
        } else {
            double[] tail = pts.get(pts.size() - 1);
            if (Math.hypot(p2x - tail[0], p2z - tail[1]) > 1.0) {
                pts.add(new double[]{p2x, p2z});
            }
        }
        return pts.toArray(new double[0][]);
    }

    private static double[] fitCubicFromWarpedPath(double[][] wPts,
                                                   boolean lockStart, double startRefX, double startRefZ,
                                                   boolean lockEnd, double endRefX, double endRefZ) {
        int m = wPts.length;
        double p0x = wPts[0][0], p0z = wPts[0][1];
        double p2x = wPts[m - 1][0], p2z = wPts[m - 1][1];
        double[] arc = new double[m];
        for (int i = 1; i < m; i++) {
            arc[i] = arc[i - 1] + Math.hypot(wPts[i][0] - wPts[i - 1][0], wPts[i][1] - wPts[i - 1][1]);
        }
        double total = arc[m - 1];
        if (total < 1e-6) {
            double mx = 0.5 * (p0x + p2x), mz = 0.5 * (p0z + p2z);
            return new double[]{mx, mz, mx, mz, mx, mz};
        }
        double[] q1 = sampleArcPoint(wPts, arc, total / 3.0);
        double[] q2 = sampleArcPoint(wPts, arc, (2.0 * total) / 3.0);
        double[] mid = sampleArcPoint(wPts, arc, 0.5 * total);
        double c1x = (-5.0 * p0x + 18.0 * q1[0] - 9.0 * q2[0] + 2.0 * p2x) / 6.0;
        double c1z = (-5.0 * p0z + 18.0 * q1[1] - 9.0 * q2[1] + 2.0 * p2z) / 6.0;
        double c2x = (2.0 * p0x - 9.0 * q1[0] + 18.0 * q2[0] - 5.0 * p2x) / 6.0;
        double c2z = (2.0 * p0z - 9.0 * q1[1] + 18.0 * q2[1] - 5.0 * p2z) / 6.0;
        double len1 = Math.hypot(c1x - p0x, c1z - p0z);
        double maxHandle = 0.65 * total;
        if (len1 > maxHandle) {
            double s1 = maxHandle / len1;
            c1x = p0x + (c1x - p0x) * s1;
            c1z = p0z + (c1z - p0z) * s1;
        }
        double len2 = Math.hypot(c2x - p2x, c2z - p2z);
        if (len2 > maxHandle) {
            double s2 = maxHandle / len2;
            c2x = p2x + (c2x - p2x) * s2;
            c2z = p2z + (c2z - p2z) * s2;
        }
        if (lockStart) {
            double dx = startRefX - p0x, dz = startRefZ - p0z;
            double norm = Math.hypot(dx, dz);
            if (norm > 1e-6) {
                double t0x = dx / norm, t0z = dz / norm;
                double h0 = Math.max(0.15 * total, Math.min(0.45 * total, (c1x - p0x) * t0x + (c1z - p0z) * t0z));
                c1x = p0x + h0 * t0x;
                c1z = p0z + h0 * t0z;
            }
        }
        if (lockEnd) {
            double dx = p2x - endRefX, dz = p2z - endRefZ;
            double norm = Math.hypot(dx, dz);
            if (norm > 1e-6) {
                double t2x = dx / norm, t2z = dz / norm;
                double h2 = Math.max(0.15 * total, Math.min(0.45 * total, (p2x - c2x) * t2x + (p2z - c2z) * t2z));
                c2x = p2x - h2 * t2x;
                c2z = p2z - h2 * t2z;
            }
        }
        return new double[]{c1x, c1z, c2x, c2z, mid[0], mid[1]};
    }

    private static boolean cubicCrossesNeighborRiver(State st, int ccx, int ccz,
                                                     int inCx, int inCz, int outCx, int outCz,
                                                     double p0x, double p0z,
                                                     double c1x, double c1z,
                                                     double c2x, double c2z,
                                                     double p2x, double p2z) {
        final int N = 20;
        double[] bx = new double[N + 1], bz = new double[N + 1];
        for (int i = 0; i <= N; i++) {
            double t = i / (double) N, omt = 1.0 - t;
            double b0 = omt * omt * omt;
            double b1 = 3.0 * omt * omt * t;
            double b2 = 3.0 * omt * t * t;
            double b3 = t * t * t;
            bx[i] = b0 * p0x + b1 * c1x + b2 * c2x + b3 * p2x;
            bz[i] = b0 * p0z + b1 * c1z + b2 * c2z + b3 * p2z;
        }
        double[][] segs = new double[16][4];
        boolean[] segSharedLakeEnd = new boolean[16];
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int kx = ccx + dx, kz = ccz + dz;
                HCell kc = cell(st, kx, kz);
                if (!kc.river && !kc.wash) continue;
                double[] kS = snappedCenter(st, kx, kz);
                int nSeg = 0;
                if (kc.dir >= 0 && kc.dir <= 7) {
                    int dnx = kx + NEIGHBORS[kc.dir][0], dnz = kz + NEIGHBORS[kc.dir][1];
                    HCell kdn = cell(st, dnx, dnz);
                    double[] dnS = snappedCenter(st, dnx, dnz);
                    if (kdn.lake && !kdn.dryLake) {
                        boolean sharedLk = (dnx == outCx && dnz == outCz);
                        FineLakeBasin kfb = resolveFineLakeBasin(st, dnx, dnz, height(st, dnx, dnz), fillLevel(st, dnx, dnz));
                        boolean pushedPath = false;
                        if (kfb != NO_FINE_BASIN) {
                            double[] kReal = unwarp(st, kS[0], kS[1]);
                            double[][] kRealPts = kfb.tracePathToWet64(kReal[0], kReal[1]);
                            if (kRealPts != null && kRealPts.length >= 2) {
                                double[][] kPts = warpPathCopy(st, kRealPts);
                                kPts[0][0] = kS[0];
                                kPts[0][1] = kS[1];
                                int km = kPts.length;
                                int[] sampleIdx = {0, km / 4, km / 2, (3 * km) / 4, km - 1};
                                int prev = 0;
                                for (int si = 1; si < sampleIdx.length; si++) {
                                    int cur = sampleIdx[si];
                                    if (cur > prev) {
                                        segs[nSeg][0] = kPts[prev][0];
                                        segs[nSeg][1] = kPts[prev][1];
                                        segs[nSeg][2] = kPts[cur][0];
                                        segs[nSeg][3] = kPts[cur][1];
                                        segSharedLakeEnd[nSeg] = sharedLk;
                                        nSeg++;
                                        prev = cur;
                                    }
                                }
                                pushedPath = prev > 0;
                            }
                        }
                        if (!pushedPath) {
                            segs[nSeg][0] = kS[0];
                            segs[nSeg][1] = kS[1];
                            segs[nSeg][2] = dnS[0];
                            segs[nSeg][3] = dnS[1];
                            segSharedLakeEnd[nSeg] = sharedLk;
                            nSeg++;
                        }
                    } else {
                        segs[nSeg][0] = kS[0];
                        segs[nSeg][1] = kS[1];
                        segs[nSeg][2] = 0.5 * (kS[0] + dnS[0]);
                        segs[nSeg][3] = 0.5 * (kS[1] + dnS[1]);
                        segSharedLakeEnd[nSeg] = false;
                        nSeg++;
                    }
                }
                int mask = d8InMask(st, kx, kz);
                for (int u = 0; u < 8; u++) {
                    if ((mask & (1 << u)) == 0) continue;
                    int ux = kx - NEIGHBORS[u][0], uz = kz - NEIGHBORS[u][1];
                    if (ux == ccx && uz == ccz) continue;
                    HCell uc = cell(st, ux, uz);
                    if ((uc.river || uc.wash) && uc.dir == u) {
                        double[] uS = snappedCenter(st, ux, uz);
                        segs[nSeg][0] = 0.5 * (kS[0] + uS[0]);
                        segs[nSeg][1] = 0.5 * (kS[1] + uS[1]);
                        segs[nSeg][2] = kS[0];
                        segs[nSeg][3] = kS[1];
                        segSharedLakeEnd[nSeg] = false;
                        nSeg++;
                    }
                }
                for (int s = 0; s < nSeg; s++) {
                    double ax = segs[s][0], az = segs[s][1];
                    double bx2 = segs[s][2], bz2 = segs[s][3];
                    for (int i = 0; i < N; i++) {
                        double[] uv = segIntersectParam(bx[i], bz[i], bx[i + 1], bz[i + 1], ax, az, bx2, bz2);
                        boolean hit = false;
                        double hx = 0.0, hz = 0.0;
                        if (uv != null) {
                            hit = true;
                            hx = bx[i] + (bx[i + 1] - bx[i]) * uv[0];
                            hz = bz[i] + (bz[i + 1] - bz[i]) * uv[0];
                        } else if (i >= 1 && i <= N - 2) {
                            double mx = 0.5 * (bx[i] + bx[i + 1]), mz = 0.5 * (bz[i] + bz[i + 1]);
                            if (distPointToSeg(mx, mz, ax, az, bx2, bz2) < 28.0) {
                                hit = true;
                                hx = mx;
                                hz = mz;
                            }
                        }
                        if (!hit) continue;
                        if ((kx == inCx && kz == inCz && Math.hypot(hx - p0x, hz - p0z) < 12.0)
                                || (((kx == outCx && kz == outCz) || segSharedLakeEnd[s]) && Math.hypot(hx - p2x, hz - p2z) < 12.0)) {
                            continue;
                        }
                        double[] ru = unwarp(st, hx, hz);
                        double h = preHydroHeight(ru[0], ru[1]);
                        if (h <= WET_SEA && isOpenOceanAt(ru[0], ru[1])) continue;
                        double lkLv = nearWetLakeLevel(st, ru[0], ru[1]);
                        if (Double.isFinite(lkLv) && h < lkLv) continue;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static double[] stabilizeLakeCubic(State st, int ccx, int ccz,
                                               int inCx, int inCz, int outCx, int outCz,
                                               double p0x, double p0z,
                                               double ccX, double ccZ,
                                               double p2x, double p2z,
                                               double[] cubic) {
        if (cubic == null || !cubicCrossesNeighborRiver(st, ccx, ccz, inCx, inCz, outCx, outCz,
                p0x, p0z, cubic[0], cubic[1], cubic[2], cubic[3], p2x, p2z)) {
            return cubic;
        }
        double q1x = (p0x + 2.0 * ccX) / 3.0, q1z = (p0z + 2.0 * ccZ) / 3.0;
        double q2x = (p2x + 2.0 * ccX) / 3.0, q2z = (p2z + 2.0 * ccZ) / 3.0;
        for (double alpha : new double[]{0.5, 0.25, 0.0}) {
            double c1x = alpha * cubic[0] + (1.0 - alpha) * q1x;
            double c1z = alpha * cubic[1] + (1.0 - alpha) * q1z;
            double c2x = alpha * cubic[2] + (1.0 - alpha) * q2x;
            double c2z = alpha * cubic[3] + (1.0 - alpha) * q2z;
            if (!cubicCrossesNeighborRiver(st, ccx, ccz, inCx, inCz, outCx, outCz,
                    p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z)) {
                return new double[]{c1x, c1z, c2x, c2z, ccX, ccZ};
            }
        }
        return null;
    }

    private static double[] sampleArcPoint(double[][] pts, double[] arc, double targetS) {
        int m = pts.length;
        if (targetS <= 0.0) return pts[0];
        if (targetS >= arc[m - 1]) return pts[m - 1];
        int i = 0;
        while (i < m - 2 && arc[i + 1] < targetS) i++;
        double seg = Math.max(1e-9, arc[i + 1] - arc[i]);
        double u = Math.max(0.0, Math.min(1.0, (targetS - arc[i]) / seg));
        return new double[]{
            pts[i][0] + u * (pts[i + 1][0] - pts[i][0]),
            pts[i][1] + u * (pts[i + 1][1] - pts[i][1])
        };
    }

    private static final int[][] WIN_OFFSETS = {
        {0, 0},
        {0, -1}, {-1, 0}, {1, 0}, {0, 1},
        {-1, -1}, {1, -1}, {-1, 1}, {1, 1},
        {0, -2}, {-2, 0}, {2, 0}, {0, 2},
        {-1, -2}, {1, -2}, {-2, -1}, {2, -1}, {-2, 1}, {2, 1}, {-1, 2}, {1, 2},
        {-2, -2}, {2, -2}, {-2, 2}, {2, 2},
        {0, -3}, {-3, 0}, {3, 0}, {0, 3},
        {-1, -3}, {1, -3}, {-3, -1}, {3, -1}, {-3, 1}, {3, 1}, {-1, 3}, {1, 3},
        {-2, -3}, {2, -3}, {-3, -2}, {3, -2}, {-3, 2}, {3, 2}, {-2, 3}, {2, 3},
        {-3, -3}, {3, -3}, {-3, 3}, {3, 3}
    };

    private static Piece[] buildWindow(State state, int cx, int cz) {
        java.util.List<Piece> list = new java.util.ArrayList<>();
        double cMinX = cx * (double) CELL, cMaxX = (cx + 1) * (double) CELL;
        double cMinZ = cz * (double) CELL, cMaxZ = (cz + 1) * (double) CELL;
        for (int[] off : WIN_OFFSETS) {
            int dx = off[0], dz = off[1];
            int ccx = cx + dx, ccz = cz + dz;
            int ring = Math.max(Math.abs(dx), Math.abs(dz));
            double ch = height(state, ccx, ccz);
            StraitCell sc = ch < SEA ? straitAt(state, ccx, ccz, ch) : null;
            if (ring >= 2 && ch < SEA && sc == null) continue;
            HCell c = cell(state, ccx, ccz);
            if (!c.river && !c.wash && sc == null) continue;
            // ring=2 全量纳入干河床（消除 512 外圈截断）；ring=3 距本粗格 ≥1024 远超 wash 最大可达半径（≤556 < 1024），安全剪枝保性能
            if (ring == 3 && c.wash && !c.river && sc == null) continue;
            for (Piece pc : cellPieces(state, ccx, ccz)) {
                if (dx != 0 || dz != 0) {
                    double pad = Math.max(1.000001 * pc.vMaxBound, Math.max(pc.wMax, pc.wetReach0) + 184.0);
                    double bx = Math.max(0.0, Math.max(pc.bMinX - cMaxX, cMinX - pc.bMaxX));
                    double bz = Math.max(0.0, Math.max(pc.bMinZ - cMaxZ, cMinZ - pc.bMaxZ));
                    if (bx * bx + bz * bz > pad * pad) continue;
                }
                list.add(pc);
            }
        }
        return list.isEmpty() ? NO_PIECES : list.toArray(NO_PIECES);
    }

    private static StraitCell straitAt(State state, int ccx, int ccz, double ch) {
        long ck = key(ccx, ccz);
        StraitCell sc = state.breach.get(ck);
        if (sc == null && ch < SEA && rawHeight(state, ccx, ccz) >= SEA) {
            sc = resolveBreach(state, ccx, ccz);
            if (sc != null) state.breach.put(ck, sc);
        }
        return sc;
    }

    /** 0132 按单格缓存河段（5×5 查询窗高度重叠，免重复构造 Poly/贝塞尔折线与近海反解）。 */
    private static Piece[] cellPieces(State state, int ccx, int ccz) {
        long ck = key(ccx, ccz);
        Piece[] cached = state.cellPieces.get(ck);
        if (cached != null) return cached;
        Piece[] p = buildCellPieces(state, ccx, ccz, true);
        if (state.cellPieces.size() > CACHE_MAX) state.cellPieces.clear();
        state.cellPieces.put(ck, p);
        return p;
    }

    /** 0.6.0 门控谷底格心吸附：仅对远离海/湖/大泽/海峡的山地/褶皱/高原/盆岭河道把格心向地形谷底微调并共享缓存。 */
    private static double[] snappedCenter(State st, int cx, int cz) {
        long ck = key(cx, cz);
        double[] cached = st.snapCenter.get(ck);
        if (cached != null) return cached;
        double bcx = cellCenter(cx), bcz = cellCenter(cz);
        HCell c = cell(st, cx, cz);
        if ((!c.river && !c.wash) || c.lake || c.dryLake || c.dir == -1) {
            double[] fixed = new double[] {bcx, bcz};
            if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
            st.snapCenter.putIfAbsent(ck, fixed);
            return fixed;
        }
        double hC = height(st, cx, cz);
        if (hC < SEA + 14.0) {
            double[] fixed = new double[] {bcx, bcz};
            if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
            st.snapCenter.putIfAbsent(ck, fixed);
            return fixed;
        }
        double[] rug = new double[4];
        com.wegener.terrain.Relief.ruggednessInto(bcx, bcz, rug);
        double rugW = sstep01(Math.max(Math.max((rug[0] - 12.0) / 26.0, (rug[3] - 4.0) / 14.0),
            Math.max((rug[1] - 4.0) / 14.0, (rug[2] - 14.0) / 24.0)));
        if (rugW <= 1e-4 || isWetInlandBasinNear(st, cx, cz) || marshCellAt(st, cx, cz) != null
                || straitAt(st, cx, cz, hC) != null) {
            double[] fixed = new double[] {bcx, bcz};
            if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
            st.snapCenter.putIfAbsent(ck, fixed);
            return fixed;
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = cx + dx, nz = cz + dz;
                HCell nb = cell(st, nx, nz);
                if (nb.lake || nb.dryLake || nb.dir == -1 || marshCellAt(st, nx, nz) != null) {
                    double[] fixed = new double[] {bcx, bcz};
                    if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
                    st.snapCenter.putIfAbsent(ck, fixed);
                    return fixed;
                }
            }
        }
        final int maxR = (rug[3] > 6.0 || rug[1] > 6.0) ? 144 : 108;
        final double rLim2 = (maxR + 6.0) * (maxR + 6.0);
        double bestPx = bcx, bestPz = bcz;
        double[] hf = new double[2];
        com.wegener.terrain.Relief.heightAndFoldInto(bestPx, bestPz, hf);
        double bestScore = hf[0] + (rug[3] > 6.0 ? 1.50 * hf[1] : 0.0);
        for (int dz = -maxR; dz <= maxR; dz += 36) {
            for (int dx = -maxR; dx <= maxR; dx += 36) {
                double r2 = dx * (double) dx + dz * (double) dz;
                if (r2 > rLim2) continue;
                double px = bcx + dx, pz = bcz + dz;
                com.wegener.terrain.Relief.heightAndFoldInto(px, pz, hf);
                double h = hf[0];
                if (h < SEA + 2.0) continue;
                double foldPen = rug[3] > 6.0 ? 1.50 * hf[1] : 0.0;
                double score = h + foldPen + 0.010 * (r2 / (double) maxR);
                if (score < bestScore) {
                    bestScore = score;
                    bestPx = px;
                    bestPz = pz;
                }
            }
        }
        double qDamp = 1.0 / (1.0 + 0.015 * Math.max(0.0, c.q - 25.0));
        double offX = (bestPx - bcx) * rugW * qDamp, offZ = (bestPz - bcz) * rugW * qDamp;
        double len = Math.hypot(offX, offZ);
        if (len > 160.0) {
            double sc = 160.0 / len;
            offX *= sc; offZ *= sc;
        }
        double[] res = new double[] {bcx + offX, bcz + offZ};
        if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
        st.snapCenter.putIfAbsent(ck, res);
        return res;
    }

    private static Piece[] buildCellPieces(State state, int ccx, int ccz, boolean includeDelta) {
        double hCell = height(state, ccx, ccz);
        StraitCell scCell = hCell < SEA ? straitAt(state, ccx, ccz, hCell) : null;
        HCell c = cell(state, ccx, ccz);
        if (!c.river && !c.wash && scCell == null) {
            return NO_PIECES;
        }
        java.util.List<Piece> list = new java.util.ArrayList<>();
        if (scCell != null && !c.river) {
            double ccX = cellCenter(ccx), ccZ = cellCenter(ccz);
            double inX = scCell.fromBasin ? cellCenter(scCell.px) : 0.5 * (ccX + cellCenter(scCell.px));
            double inZ = scCell.fromBasin ? cellCenter(scCell.pz) : 0.5 * (ccZ + cellCenter(scCell.pz));
            double outX = scCell.toSea ? cellCenter(scCell.nx) + 0.5 * (cellCenter(scCell.nx) - ccX) : 0.5 * (ccX + cellCenter(scCell.nx));
            double outZ = scCell.toSea ? cellCenter(scCell.nz) + 0.5 * (cellCenter(scCell.nz) - ccZ) : 0.5 * (ccZ + cellCenter(scCell.nz));
            HCell sc = new HCell(-1, scCell.q, SEA, true, false, false);
            addPiece(state, ccx, ccz, scCell.px, scCell.pz, scCell.nx, scCell.nz,
                list, inX, inZ, ccX, ccZ, outX, outZ, SEA, SEA, SEA, scCell.q, scCell.q, scCell.q, false, sc, scCell.toSea ? EST_LAKE : 0.0, 0, null, true, false, false);
            return list.toArray(NO_PIECES);
        }
        boolean wash = c.wash && !c.river;
        double[] ccS = snappedCenter(state, ccx, ccz);
        double ccX = ccS[0], ccZ = ccS[1];
        double lvC = wash || Double.isNaN(c.level) ? height(state, ccx, ccz) : c.level;
        double qC = Math.max(0, c.q);
        // 下游端（含 river <-> wash 对称衔接水位与失水/变型渐隐标记；入湖则沿 64m 真实地形最陡下降接入湿湖并归零水位）
        double outX = ccX, outZ = ccZ, lvOut = lvC, qOut = qC;
        double est = 0;   // 0080m 河口展宽系数（入海/入湖段：宽 ×(1 + est·t²)）
        boolean dnWash = false, dnRiver = false, dnKarst = false, losingDryBasin = false;
        Poly dnStraitPl = null;
        double[][] dnLakeWarpedPts = null;
        double dnLakeHalfH = Double.NaN;
        if (c.dir >= 0 && c.dir <= 7) {
            int dnx = ccx + NEIGHBORS[c.dir][0], dnz = ccz + NEIGHBORS[c.dir][1];
            double[] dnS = snappedCenter(state, dnx, dnz);
            outX = 0.5 * (ccX + dnS[0]);
            outZ = 0.5 * (ccZ + dnS[1]);
            HCell dn = cell(state, dnx, dnz);
            dnWash = dn.wash && !dn.river;
            dnRiver = dn.river;
            dnKarst = dn.karst && !dn.river && !dn.wash;
            if (dn.lake && !dn.dryLake) {
                double dnH = height(state, dnx, dnz);
                FineLakeBasin fb = resolveFineLakeBasin(state, dnx, dnz, dnH, fillLevel(state, dnx, dnz));
                double lakeLv = lakeLevelOf(state, dnx, dnz);
                double[] ccReal = unwarp(state, ccX, ccZ);
                double[][] realPts = (fb != NO_FINE_BASIN) ? fb.tracePathToWet64(ccReal[0], ccReal[1]) : null;
                if (realPts != null && realPts.length >= 2) {
                    dnLakeWarpedPts = warpPathCopy(state, realPts);
                    dnLakeWarpedPts[0][0] = ccX;
                    dnLakeWarpedPts[0][1] = ccZ;
                    outX = dnLakeWarpedPts[dnLakeWarpedPts.length - 1][0];
                    outZ = dnLakeWarpedPts[dnLakeWarpedPts.length - 1][1];
                    int midIdx = realPts.length / 2;
                    dnLakeHalfH = fb.sampleHGrid(realPts[midIdx][0], realPts[midIdx][1]);
                }
                if (Double.isFinite(lakeLv)) {
                    lvOut = Math.min(lvC, lakeLv);
                }
                if (!wash) est = EST_LAKE;
            } else if (!wash) {
                if (dn.river) {
                    lvOut = midLevel(state, lvC, dn.level, ccx, ccz, c.dir, 0.5 * (qC + Math.max(0, dn.q)));
                } else if (dnKarst) {
                    double[] pReal = unwarp(state, outX, outZ);
                    double hPonorMin = preHydroHeight(pReal[0], pReal[1]);
                    hPonorMin = Math.min(hPonorMin, preHydroHeight(pReal[0] + 10.0, pReal[1]));
                    hPonorMin = Math.min(hPonorMin, preHydroHeight(pReal[0] - 10.0, pReal[1]));
                    hPonorMin = Math.min(hPonorMin, preHydroHeight(pReal[0], pReal[1] + 10.0));
                    hPonorMin = Math.min(hPonorMin, preHydroHeight(pReal[0], pReal[1] - 10.0));
                    double ponorCap = Math.min(segMidFloor(state, ccx, ccz, c.dir), hPonorMin) - bankHeight(ccx, ccz, qC);
                    lvOut = Math.min(lvC, Math.max(SEA + 1.5, Math.min(lvC - 0.5, ponorCap)));
                } else if (dnWash) {
                    lvOut = washBoundaryLevel(state, ccx, ccz, lvC, dnx, dnz, dn);
                } else if (!dn.lake && dn.dir >= 0) {
                    MarshCell dnMc = marshCellAt(state, dnx, dnz);
                    if (dnMc != null && dnMc.mode() == MARSH_TERMINAL) {
                        double flatFloor = height(state, dnx, dnz);
                        double targetLv = Math.max(SEA + 0.75, Math.min(lvC, flatFloor - 0.70));
                        double graded = midLevel(state, lvC, targetLv, ccx, ccz, c.dir, qC);
                        lvOut = Math.max(targetLv, Math.min(lvC, graded));
                    }
                } else if (!dn.lake && dn.dir < 0) {
                    double dnH = height(state, dnx, dnz);
                    StraitCell dnStrait = dnH < SEA ? straitAt(state, dnx, dnz, dnH) : null;
                    if (dnStrait != null) {
                        double scX = cellCenter(dnx), scZ = cellCenter(dnz);
                        double sInX = dnStrait.fromBasin ? cellCenter(dnStrait.px) : 0.5 * (scX + cellCenter(dnStrait.px));
                        double sInZ = dnStrait.fromBasin ? cellCenter(dnStrait.pz) : 0.5 * (scZ + cellCenter(dnStrait.pz));
                        double sOutX = dnStrait.toSea ? cellCenter(dnStrait.nx) + 0.5 * (cellCenter(dnStrait.nx) - scX) : 0.5 * (scX + cellCenter(dnStrait.nx));
                        double sOutZ = dnStrait.toSea ? cellCenter(dnStrait.nz) + 0.5 * (cellCenter(dnStrait.nz) - scZ) : 0.5 * (scZ + cellCenter(dnStrait.nz));
                        dnStraitPl = poly(state, sInX, sInZ, scX, scZ, sOutX, sOutZ,
                            dnStrait.q, dnStrait.q, dnStrait.q, dnStrait.toSea ? EST_LAKE : 0.0, false, dnStrait.q, 0, null,
                            dnx, dnz, dnStrait.px, dnStrait.pz, dnStrait.nx, dnStrait.nz);
                        double[] cp = closestOnPolyVec(dnStraitPl, outX, outZ);
                        double[] jp = polyAt(dnStraitPl, cp[1]);
                        outX = jp[0];
                        outZ = jp[1];
                        lvOut = Math.min(lvC, SEA);
                        est = EST_LAKE;
                    } else {
                        int rivInSea = 0;
                        int seaMask = d8InMask(state, dnx, dnz);
                        for (int su = 0; su < 8; su++) {
                            if ((seaMask & (1 << su)) == 0) continue;
                            int rx = dnx - NEIGHBORS[su][0], rz = dnz - NEIGHBORS[su][1];
                            HCell rc = (rx == ccx && rz == ccz) ? c : cell(state, rx, rz);
                            if (rc.river) rivInSea++;
                        }
                        boolean dnRawOpen = !isRawAtLeastSea(state, dnx, dnz) && !isRawEnclosed(state, dnx, dnz);
                        boolean dnDryBasin = !dnRawOpen && isRawEnclosed(state, dnx, dnz)
                            && inlandBasinState(state, dnx, dnz).kind() == INLAND_DRY_DEPRESSION;
                        if (dnDryBasin) {
                            outX = 0.5 * (ccX + cellCenter(dnx));
                            outZ = 0.5 * (ccZ + cellCenter(dnz));
                            lvOut = height(state, dnx, dnz);
                            est = 0.0;
                            qOut = 0.0;
                            losingDryBasin = true;
                        } else {
                            double seaExt = (!dnRawOpen || (rivInSea >= 2 && dnH >= SEA - 12.0)) ? -0.14 : 0.48;
                            outX = cellCenter(dnx) + seaExt * (cellCenter(dnx) - ccX);
                            outZ = cellCenter(dnz) + seaExt * (cellCenter(dnz) - ccZ);
                            if (dnRawOpen) {
                                double[] rOut = unwarp(state, outX, outZ);
                                if (!(MacroTerrain.height(rOut[0], rOut[1]) < SEA - 1.0 && isOpenOceanAt(rOut[0], rOut[1]))) {
                                    double dxStep = cellCenter(dnx) - ccX;
                                    double dzStep = cellCenter(dnz) - ccZ;
                                    double[] exts = (rivInSea >= 2 && dnH >= SEA - 12.0)
                                        ? new double[]{0.0, 0.25, 0.48, 0.75, 1.0}
                                        : new double[]{0.0, 0.25, 0.75, 1.0, 1.25};
                                    double[] lats = {0.0, 0.28, -0.28, 0.52, -0.52};
                                    boolean foundSea = false;
                                    seaProbe:
                                    for (double ext : exts) {
                                        for (double lt : lats) {
                                            double cxTry = cellCenter(dnx) + ext * dxStep - lt * dzStep;
                                            double czTry = cellCenter(dnz) + ext * dzStep + lt * dxStep;
                                            double[] rTry = unwarp(state, cxTry, czTry);
                                            if (MacroTerrain.height(rTry[0], rTry[1]) < SEA - 1.0 && isOpenOceanAt(rTry[0], rTry[1])) {
                                                outX = cxTry;
                                                outZ = czTry;
                                                foundSea = true;
                                                break seaProbe;
                                            }
                                        }
                                    }
                                    if (!foundSea) {
                                        seaProbe2:
                                        for (double ext : exts) {
                                            for (double lt : lats) {
                                                double cxTry = cellCenter(dnx) + ext * dxStep - lt * dzStep;
                                                double czTry = cellCenter(dnz) + ext * dzStep + lt * dxStep;
                                                double[] rTry = unwarp(state, cxTry, czTry);
                                                if (MacroTerrain.height(rTry[0], rTry[1]) <= WET_SEA && isOpenOceanAt(rTry[0], rTry[1])) {
                                                    outX = cxTry;
                                                    outZ = czTry;
                                                    break seaProbe2;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            double dnAnchor = Double.isFinite(dn.level) ? dn.level : SEA;
                            lvOut = Math.min(lvC, dnAnchor);
                            est = dnRawOpen ? EST_SEA : EST_LAKE;
                        }
                    }
                }
            } else if (dnWash || dnRiver) {
                lvOut = washBoundaryLevel(state, ccx, ccz, lvC, dnx, dnz, dn);
            }
        }
        boolean tapEndTransition = (!wash && dnWash) || (wash && dnRiver) || dnStraitPl != null || losingDryBasin;
        boolean losingEnd = !wash && (dnWash || losingDryBasin);
        boolean washTermEnd = wash && c.dir >= 0 && c.dir <= 7 && !dnRiver && !dnWash
            && !cell(state, ccx + NEIGHBORS[c.dir][0], ccz + NEIGHBORS[c.dir][1]).lake
            && cell(state, ccx + NEIGHBORS[c.dir][0], ccz + NEIGHBORS[c.dir][1]).dir >= 0;
        if (washTermEnd) qOut = 0.0;
        int outCx = (c.dir >= 0 && c.dir <= 7) ? ccx + NEIGHBORS[c.dir][0] : Integer.MIN_VALUE;
        int outCz = (c.dir >= 0 && c.dir <= 7) ? ccz + NEIGHBORS[c.dir][1] : Integer.MIN_VALUE;
        // 上游端（陆地支流与溢出湿湖统一并入 ins[] 按流量降序分账，杜绝同格重复领用整格 qC）；无上游 → 从格心起
        int nPieces = 0, nIn = 0;
        double[][] ins = new double[8][];   // 0080i：{inX, inZ, lvIn, qIn, 上游格 q, upWashDiff(1/0), ux, uz, isLake(1/0), upWash(1/0), upKarst(1/0), upLakePathIdx}
        double[][][] upLakePaths = new double[8][][];
        int dMask = d8InMask(state, ccx, ccz);
        double[] ccRealForIn = null;
        for (int u = 0; u < 8; u++) {
            if ((dMask & (1 << u)) == 0) continue;
            int ux = ccx - NEIGHBORS[u][0], uz = ccz - NEIGHBORS[u][1];
            HCell up = cell(state, ux, uz);
            if (up.lake) {
                if (up.dryLake || !isExorheicWetLakeCell(state, ux, uz)) continue;
                double qLake = flow(state, ux, uz);
                if (qLake < SUSTAIN_Q) continue;
                double lakeLv = lakeLevelOf(state, ux, uz);
                if (Double.isNaN(lakeLv)) lakeLv = lvC;
                double inX = cellCenter(ux), inZ = cellCenter(uz);
                FineLakeBasin fbUp = resolveFineLakeBasin(state, ux, uz, height(state, ux, uz), fillLevel(state, ux, uz));
                int pathSlot = -1;
                if (fbUp != NO_FINE_BASIN) {
                    if (ccRealForIn == null) ccRealForIn = unwarp(state, ccX, ccZ);
                    double[][] outReal = fbUp.traceOutletPath64(ccRealForIn[0], ccRealForIn[1]);
                    if (outReal != null && outReal.length >= 2) {
                        double[][] wOutPath = warpPathCopy(state, outReal);
                        wOutPath[wOutPath.length - 1][0] = ccX;
                        wOutPath[wOutPath.length - 1][1] = ccZ;
                        inX = wOutPath[0][0];
                        inZ = wOutPath[0][1];
                        upLakePaths[nIn] = wOutPath;
                        pathSlot = nIn;
                    }
                }
                ins[nIn++] = new double[]{inX, inZ, lakeLv, qLake, qLake, 0.0, ux, uz, 1.0, 0.0, 0.0, pathSlot};
                continue;
            }
            boolean upKarst = up.karst && !up.river && !up.wash;
            if ((!up.river && !up.wash && !upKarst) || up.dir != u) continue;
            double[] upS = snappedCenter(state, ux, uz);
            double inX = 0.5 * (ccX + upS[0]);
            double inZ = 0.5 * (ccZ + upS[1]);
            double qIn = Math.max(0.0, up.q);   // 0080o：格边界流量 = 上游格自身流量
            boolean upWash = up.wash && !up.river && !upKarst;
            double lvUp = upWash || Double.isNaN(up.level) ? height(state, ux, uz) : up.level;
            double lvIn;
            if (upKarst) {
                double targetBankH = Double.isFinite(lvC)
                    ? lvC + bankHeight(ccx, ccz, Math.max(qC, qIn))
                    : height(state, ccx, ccz);
                double[] resFoot = karstResurgenceFoot(state, upS[0], upS[1], ccX, ccZ, targetBankH);
                inX = resFoot[0];
                inZ = resFoot[1];
                lvIn = !wash
                    ? Math.max(lvC, Math.min(lvC + 0.5, resFoot[2] - bankHeight(ccx, ccz, qIn)))
                    : height(state, ux, uz);
            } else {
                lvIn = (!wash && !upWash && up.river)
                    ? midLevel(state, lvUp, lvC, ux, uz, u, 0.5 * (qC + qIn))
                    : 0.5 * (lvUp + lvC);
            }
            boolean upDiff = !upKarst && (upWash != wash);
            ins[nIn++] = new double[]{inX, inZ, lvIn, qIn, qIn, upDiff ? 1.0 : 0.0, ux, uz, 0.0, upWash ? 1.0 : 0.0, upKarst ? 1.0 : 0.0, -1.0};
        }
        if (nIn > 0) {
            java.util.Arrays.sort(ins, 0, nIn, (p, q) -> Double.compare(q[4], p[4]));
            double[] m = ins[0];
            double qM = m[3];
            int mInCx = (int) m[6], mInCz = (int) m[7];
            int mainUpLakeIdx = m.length > 11 ? (int) Math.round(m[11]) : -1;
            double[][] mainUpLakePath = mainUpLakeIdx >= 0 ? upLakePaths[mainUpLakeIdx] : null;
            int mainTaper = combineTaper(m[5] > 0.5, tapEndTransition);
            double mp0x = m[0], mp0z = m[1], mp1x = ccX, mp1z = ccZ, mp2x = outX, mp2z = outZ;
            double ml0 = m[2], ml1 = lvC, ml2 = lvOut;
            if (dnLakeWarpedPts != null && !wash) {
                double safeMidH = Double.isFinite(dnLakeHalfH) ? dnLakeHalfH - bankHeight(ccx, ccz, qC) : 0.5 * (lvC + ml2);
                double maxHi = Double.isFinite(ml0) ? Math.min(lvC, ml0) : lvC;
                ml1 = Math.max(ml2, Math.min(maxHi, safeMidH));
            }
            double mq0 = qM, mq2 = qOut, mq1 = 0.5 * (mq0 + mq2);
            double[] mTrim = trimDoubleSeaMouth(state, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                ml0, ml1, ml2, mq0, mq1, mq2, est, wash, c, mainTaper,
                ccx, ccz, mInCx, mInCz, outCx, outCz);
            if (mTrim != null) {
                mp1x = mTrim[0]; mp1z = mTrim[1];
                mp2x = mTrim[2]; mp2z = mTrim[3];
                ml1 = mTrim[4]; ml2 = mTrim[5];
                mq1 = mTrim[6]; mq2 = mTrim[7];
            }
            double mainEst = (est == EST_SEA || est == EST_LAKE || mTrim == null) ? est : EST_SEA;
            double[] mStr = trimToStrait(state, dnStraitPl, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                mainEst, wash, c, mainTaper, mq0, mq1, mq2, ccx, ccz, mInCx, mInCz, outCx, outCz);
            if (mStr != null) {
                mp1x = mStr[0]; mp1z = mStr[1];
                mp2x = mStr[2]; mp2z = mStr[3];
                mainTaper = (int) mStr[4];
            }
            boolean mainCubicLake = (mainUpLakePath != null || dnLakeWarpedPts != null) && mTrim == null && mStr == null;
            double[] mainCubic = mainCubicLake
                ? stabilizeLakeCubic(state, ccx, ccz, mInCx, mInCz, outCx, outCz,
                    mp0x, mp0z, ccX, ccZ, mp2x, mp2z,
                    fitCubicFromWarpedPath(concatLakePolyline(mainUpLakePath, mp0x, mp0z, ccX, ccZ, dnLakeWarpedPts, mp2x, mp2z),
                        mainUpLakePath == null, ccX, ccZ, dnLakeWarpedPts == null, ccX, ccZ))
                : null;
            if (mainCubic == null && mainUpLakePath != null && mTrim == null && mStr == null) {
                mp0x = 0.5 * (ccX + cellCenter(mInCx));
                mp0z = 0.5 * (ccZ + cellCenter(mInCz));
            }
            if (nIn == 1) {
                nPieces++;
                int mIdx = list.size();
                boolean karstResurg = !wash && m.length > 10 && m[10] > 0.5;
                if (mainCubic != null) {
                    Piece mp = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, true,
                        mp0x, mp0z, mainCubic[0], mainCubic[1], mainCubic[2], mainCubic[3], mp2x, mp2z,
                        ml0, ml1, ml2, mq0, mq1, mq2, wash, c, mainEst, mainTaper, null, false, karstResurg, losingEnd, false,
                        false, washTermEnd, false, null, karstResurg, dnKarst);
                    if (!mp.offshore) list.add(mp);
                } else {
                    SuperReachSlice superSlice = (!wash && mainEst == 0.0 && mainTaper == 0
                            && !karstResurg && !dnKarst && !losingEnd && !tapEndTransition
                            && mTrim == null && mStr == null && mainUpLakePath == null && dnLakeWarpedPts == null)
                        ? resolvePlainSuperSlice(state, ccx, ccz)
                        : null;
                    if (superSlice != null) {
                        addPiece(state, ccx, ccz, superSlice.inCx, superSlice.inCz, superSlice.outCx, superSlice.outCz, list,
                            superSlice.p0x, superSlice.p0z, superSlice.p1x, superSlice.p1z, superSlice.p2x, superSlice.p2z,
                            superSlice.l0, superSlice.l1, superSlice.l2, superSlice.q0, superSlice.q1, superSlice.q2,
                            false, c, 0.0, 0, null, false, false, false, false,
                            false, false, false, superSlice.pl, false, false, false);
                    } else {
                        addPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, list, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                            ml0, ml1, ml2, mq0, mq1, mq2, wash, c, mainEst, mainTaper, null, false, karstResurg, losingEnd, false,
                            false, washTermEnd, false, null, karstResurg, dnKarst);
                    }
                }
                if (includeDelta) {
                    addCurvedDeltaBranches(state, list, mIdx, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                        ml0, ml1, ml2, mq0, mq1, mq2, mainEst, wash, c, null);
                }
            } else {
                boolean trimmedForSea = mTrim != null;
                boolean karstResurg = !wash && m.length > 10 && m[10] > 0.5;
                for (int trimTry = 0; trimTry < 2; trimTry++) {
                    double loopEst = (est == EST_SEA || est == EST_LAKE || !trimmedForSea) ? est : EST_SEA;
                    SuperReachSlice multiSuper = (mainCubic == null && !wash && loopEst == 0.0 && mainTaper == 0
                            && !karstResurg && !dnKarst && !losingEnd && !tapEndTransition && !trimmedForSea
                            && mTrim == null && mStr == null && mainUpLakePath == null && dnLakeWarpedPts == null)
                        ? resolvePlainSuperSlice(state, ccx, ccz)
                        : null;
                    Poly superPl = (multiSuper != null && multiSuper.inCx == mInCx && multiSuper.inCz == mInCz
                            && multiSuper.outCx == outCx && multiSuper.outCz == outCz)
                        ? multiSuper.pl : null;
                    Piece mainPre = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, mainCubic != null,
                        mp0x, mp0z,
                        mainCubic != null ? mainCubic[0] : mp1x, mainCubic != null ? mainCubic[1] : mp1z,
                        mainCubic != null ? mainCubic[2] : mp1x, mainCubic != null ? mainCubic[3] : mp1z,
                        mp2x, mp2z, ml0, ml1, ml2, mq0, mq1, mq2, wash, c, loopEst, mainTaper, null,
                        false, karstResurg, losingEnd, false, false, washTermEnd, false, superPl, karstResurg, dnKarst);
                    Poly mainPoly0 = mainPre.pl;
                    double tjMax = !Double.isNaN(mainPre.tMouth) ? Math.max(0.08, Math.min(0.90, mainPre.tMouth - 0.02)) : 0.90;
                    if (loopEst == EST_SEA && !Double.isNaN(mainPre.tCoast)) {
                        double estuaryMarginT = 220.0 / Math.max(1.0, mainPoly0.arcLen);
                        tjMax = Math.max(0.08, Math.min(tjMax, mainPre.tCoast - estuaryMarginT));
                    }
                    double[] joins = new double[nIn];
                    double[][] indepOutlet = new double[nIn][];
                    java.util.List<Double> jnList0 = new java.util.ArrayList<>();
                    double qTrib0 = 0.0, qIndep0 = 0.0;
                    for (int k = 1; k < nIn; k++) {
                        double[] tr = ins[k];
                        int tInCx = (int) tr[6], tInCz = (int) tr[7];
                        boolean tribWash = wash || (tr.length > 9 ? tr[9] > 0.5 : (tr[5] > 0.5));
                        double ux = ccX - tr[0], uz = ccZ - tr[1];
                        double ul = Math.max(1e-6, Math.hypot(ux, uz));
                        double[] s0 = tribEntryStart(state, tr, ux, uz, ul, tribWash, ccx, ccz, tInCx, tInCz);
                        double[] cp = closestOnPolyVec(mainPoly0, s0[0], s0[1]);
                        double dNear = cp[0], tNear = cp[1];
                        double lead = Math.min(210.0, Math.max(52.0, 0.85 * dNear)) / Math.max(1.0, mainPoly0.arcLen);
                        double tj = Math.max(0.08, Math.min(tjMax, tNear + lead));
                        if (dNear < 85.0) {
                            double[] rayHit0 = firstRayHitOnPoly(s0[0], s0[1], s0[0] + 0.18 * ux, s0[1] + 0.18 * uz, mainPoly0);
                            if (rayHit0 != null && rayHit0[1] >= 0.05 && rayHit0[1] <= tjMax && rayHit0[1] < tj) {
                                tj = Math.max(0.08, Math.min(tj, rayHit0[1] + 0.04));
                            }
                        }
                        double tMin0 = Math.max(0.08, Math.min(tjMax, tNear));
                        for (double tc = tMin0; tc <= tjMax + 1e-6; tc += 0.02) {
                            double tCand = Math.min(tjMax, tc);
                            double lvCand = mainPre.monoLevelAt(state, tCand);
                            boolean okMono = Double.isNaN(tr[2]) || Double.isNaN(lvCand) || lvCand <= tr[2] + 1e-4;
                            double[] jpCand = polyAt(mainPoly0, tCand);
                            double cdx = jpCand[0] - s0[0], cdz = jpCand[1] - s0[1];
                            double clen = Math.hypot(cdx, cdz);
                            boolean okFwd = true;
                            if (clen > 4.0) {
                                double[] tan = polyTangentAt(mainPoly0, tCand);
                                okFwd = (cdx * tan[0] + cdz * tan[1]) / clen >= 0.15;
                            }
                            if (okMono && okFwd) {
                                tMin0 = tCand;
                                break;
                            }
                            tMin0 = tjMax;
                        }
                        tj = Math.max(tMin0, Math.min(tjMax, tj));
                        double maxRidge = 0.0;
                        if (trimmedForSea) {
                            double[] jp0 = polyAt(mainPoly0, tj);
                            double lvJ0 = quadLevel(ml0, ml1, ml2, tj);
                            double refWater = Math.max(Double.isNaN(tr[2]) ? SEA : tr[2], Double.isNaN(lvJ0) ? SEA : lvJ0);
                            for (int sIdx = 1; sIdx <= 8; sIdx++) {
                                double sf = sIdx / 9.0;
                                double sx = s0[0] + (jp0[0] - s0[0]) * sf, sz = s0[1] + (jp0[1] - s0[1]) * sf;
                                double[] ru = unwarp(state, sx, sz);
                                double ridge = preHydroHeight(ru[0], ru[1]) - refWater;
                                if (ridge > maxRidge) maxRidge = ridge;
                            }
                            double jDx0 = jp0[0] - s0[0], jDz0 = jp0[1] - s0[1];
                            double jDist0 = Math.hypot(jDx0, jDz0);
                            double jDot0 = jDist0 > 1e-4 ? (jDx0 * ux + jDz0 * uz) / (jDist0 * ul) : 1.0;
                            if (dNear > 260.0 || maxRidge > 10.0 || (jDist0 > 220.0 && jDot0 < 0.25)) {
                                indepOutlet[k] = findIndependentSeaOutlet(state, ccx, ccz, tInCx, tInCz, s0, tr, c, tribWash, mainPoly0);
                            }
                        }
                        if (indepOutlet[k] != null) {
                            joins[k] = Double.NaN;
                            qIndep0 += tr[4];
                            continue;
                        }
                        final double joinSep = 0.06;
                        for (int guard = 0; guard < 12; guard++) {
                            boolean clash = false;
                            for (int j = 1; j < k; j++) {
                                if (!Double.isNaN(joins[j]) && Math.abs(joins[j] - tj) < joinSep) { clash = true; break; }
                            }
                            if (!clash) break;
                            double cand = tj + joinSep;
                            if (cand > tjMax) cand = tMin0 + ((cand - tMin0) % Math.max(0.06, tjMax - tMin0));
                            tj = Math.max(tMin0, Math.min(tjMax, cand));
                        }
                        joins[k] = tj;
                        jnList0.add(tj);
                        jnList0.add(tr[4]);
                        qTrib0 += tr[4];
                    }
                    double[] jn0 = new double[jnList0.size()];
                    for (int i = 0; i < jnList0.size(); i++) jn0[i] = jnList0.get(i);
                    double mq2Net0 = Math.max(0.0, mq2 - qIndep0);
                    double[] bal0 = balanceMainConfluence(mq0, mq2Net0, qTrib0, jn0);
                    double qEnd0 = bal0[0], mq1_0 = bal0[1];
                    // 二阶段汇流：第一遍先在含初版 jn0 的主干试用曲线上求得截短后最终汇流参数，再据实重写 mainPc.jn 与 qEnd
                    Piece mainTrial = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, mainCubic != null,
                        mp0x, mp0z,
                        mainCubic != null ? mainCubic[0] : mp1x, mainCubic != null ? mainCubic[1] : mp1z,
                        mainCubic != null ? mainCubic[2] : mp1x, mainCubic != null ? mainCubic[3] : mp1z,
                        mp2x, mp2z, ml0, ml1, ml2, mq0, mq1_0, qEnd0, wash, c, loopEst, mainTaper, jn0,
                        false, karstResurg, losingEnd, false, false, washTermEnd, false, superPl, karstResurg, dnKarst);
                    double[] finalJnStats = solveTributariesPass(state, ccx, ccz, ccX, ccZ, c, wash,
                        ins, nIn, joins, indepOutlet, tjMax, ml0, ml1, ml2, mainTrial, mainTrial.pl, list, false, 1.0);
                    double qTribFinal = finalJnStats[0];
                    double qIndepFinal = finalJnStats[1];
                    double[] jn = new double[finalJnStats.length - 2];
                    System.arraycopy(finalJnStats, 2, jn, 0, jn.length);
                    double mq2Net = Math.max(0.0, mq2 - qIndepFinal);
                    double[] bal = balanceMainConfluence(mq0, mq2Net, qTribFinal, jn);
                    double qEnd = bal[0], mq1Final = bal[1], tribLossScale = bal[2];
                    Piece mainFinal = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, mainCubic != null,
                        mp0x, mp0z,
                        mainCubic != null ? mainCubic[0] : mp1x, mainCubic != null ? mainCubic[1] : mp1z,
                        mainCubic != null ? mainCubic[2] : mp1x, mainCubic != null ? mainCubic[3] : mp1z,
                        mp2x, mp2z, ml0, ml1, ml2, mq0, mq1Final, qEnd, wash, c, loopEst, mainTaper, jn,
                        false, karstResurg, losingEnd, false, false, washTermEnd, false, superPl, karstResurg, dnKarst);
                    if (trimTry == 0 && !wash && !Double.isNaN(mainFinal.tMouth)
                            && hasDoubleSeaMouth(state, mainFinal.pl)) {
                        double[] postTrim = trimDoubleSeaMouth(state, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                            ml0, ml1, ml2, mq0, mq1Final, qEnd, loopEst, wash, c, mainTaper,
                            ccx, ccz, mInCx, mInCz, outCx, outCz, jn);
                        if (postTrim != null) {
                            mp1x = postTrim[0]; mp1z = postTrim[1];
                            mp2x = postTrim[2]; mp2z = postTrim[3];
                            ml1 = postTrim[4]; ml2 = postTrim[5];
                            double tc = postTrim[8], omt = 1.0 - tc;
                            mq2 = omt * omt * mq0 + 2.0 * omt * tc * mq1 + tc * tc * mq2;
                            mq1 = 0.5 * (mq0 + mq2);
                            trimmedForSea = true;
                            double postEst = (est == EST_SEA || est == EST_LAKE) ? est : EST_SEA;
                            double[] postStr = trimToStrait(state, dnStraitPl, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                                postEst, wash, c, mainTaper, mq0, mq1, mq2, ccx, ccz, mInCx, mInCz, outCx, outCz);
                            if (postStr != null) {
                                mp1x = postStr[0]; mp1z = postStr[1];
                                mp2x = postStr[2]; mp2z = postStr[3];
                                mainTaper = (int) postStr[4];
                            }
                            mainCubic = mainUpLakePath != null
                                ? stabilizeLakeCubic(state, ccx, ccz, mInCx, mInCz, outCx, outCz,
                                    mp0x, mp0z, ccX, ccZ, mp2x, mp2z,
                                    fitCubicFromWarpedPath(concatLakePolyline(mainUpLakePath, mp0x, mp0z, ccX, ccZ, null, mp2x, mp2z),
                                        false, ccX, ccZ, false, ccX, ccZ))
                                : null;
                            if (mainCubic == null && mainUpLakePath != null) {
                                mp0x = 0.5 * (ccX + cellCenter(mInCx));
                                mp0z = 0.5 * (ccZ + cellCenter(mInCz));
                            }
                            continue;
                        }
                    }
                    nPieces++;
                    int mIdx = list.size();
                    if (!mainFinal.offshore) list.add(mainFinal);
                    Piece mainPc = list.size() > mIdx ? list.get(mIdx) : null;
                    Poly mainPoly = mainFinal.pl;
                    nPieces += (int) solveTributariesPass(state, ccx, ccz, ccX, ccZ, c, wash,
                        ins, nIn, joins, indepOutlet, tjMax, ml0, ml1, ml2, mainPc, mainPoly, list, true, tribLossScale)[0];
                    if (includeDelta) {
                        addCurvedDeltaBranches(state, list, mIdx, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                            ml0, ml1, ml2, mq0, mq1Final, qEnd, loopEst, wash, c, jn);
                    }
                    break;
                }
            }
        }
        if (nPieces == 0) {   // 源头：从格心到下游中点的匀速线性贝塞尔（区分陆地汇水 vs 冰川/喀斯特涌泉起河）；区分尾闾干河床收没
            double midX = 0.5 * (ccX + outX), midZ = 0.5 * (ccZ + outZ);
            double lvMid = (Double.isNaN(lvC) || Double.isNaN(lvOut)) ? lvC : 0.5 * (lvC + lvOut);
            double qMid = 0.5 * (qC + qOut);
            boolean glacialHead = !wash && MacroClimate.temperature(ccX, ccZ) < 1.5 && MacroTerrain.heightMacro(ccX, ccZ) >= 155.0;
            boolean karstHead = false;
            if (!wash && Double.isFinite(lvC) && lvC >= SEA + 4.0) {
                double[] uh = unwarp(state, ccX, ccZ);
                double[] uo = unwarp(state, outX, outZ);
                double udx = uh[0] - uo[0], udz = uh[1] - uo[1];
                double uLen = Math.hypot(udx, udz);
                if (uLen > 1e-6) {
                    double ux = udx / uLen, uz = udz / uLen;
                    double[] gHead = com.wegener.terrain.Geology.at(uh[0], uh[1]);
                    karstHead = gHead[com.wegener.terrain.Geology.CARBONATE] >= 0.35
                        && gHead[com.wegener.terrain.Geology.VOLC] < 0.30
                        && preHydroHeight(uh[0] + 24.0 * ux, uh[1] + 24.0 * uz) >= lvC + 6.5
                        && preHydroHeight(uh[0] + 48.0 * ux, uh[1] + 48.0 * uz) >= lvC + 10.0;
                }
            }
            boolean headTaperWidth = !wash && !glacialHead && !karstHead;
            int headTaper = combineTaper(!wash, tapEndTransition);
            double[] hTrim = trimDoubleSeaMouth(state, ccX, ccZ, midX, midZ, outX, outZ,
                lvC, lvMid, lvOut, qC, qMid, qOut, est, wash, c, headTaper,
                ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
            double hp1x = hTrim != null ? hTrim[0] : midX, hp1z = hTrim != null ? hTrim[1] : midZ;
            double hp2x = hTrim != null ? hTrim[2] : outX, hp2z = hTrim != null ? hTrim[3] : outZ;
            double hl1 = hTrim != null ? hTrim[4] : lvMid, hl2 = hTrim != null ? hTrim[5] : lvOut;
            double hq1 = hTrim != null ? hTrim[6] : qMid, hq2 = hTrim != null ? hTrim[7] : qOut;
            double headEst = (est == EST_SEA || est == EST_LAKE || hTrim == null) ? est : EST_SEA;
            double[] hStr = trimToStrait(state, dnStraitPl, ccX, ccZ, hp1x, hp1z, hp2x, hp2z,
                headEst, wash, c, headTaper, qC, hq1, hq2, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
            if (hStr != null) { hp1x = hStr[0]; hp1z = hStr[1]; hp2x = hStr[2]; hp2z = hStr[3]; headTaper = (int) hStr[4]; }
            double[] hc = (dnLakeWarpedPts != null && hTrim == null && hStr == null)
                ? stabilizeLakeCubic(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz,
                    ccX, ccZ, ccX, ccZ, hp2x, hp2z,
                    fitCubicFromWarpedPath(dnLakeWarpedPts, false, ccX, ccZ, false, ccX, ccZ))
                : null;
            if (hc != null) {
                if (!wash) {
                    double safeMidH = Double.isFinite(dnLakeHalfH) ? dnLakeHalfH - bankHeight(ccx, ccz, qC) : hl1;
                    hl1 = Math.max(hl2, Math.min(lvC, safeMidH));
                }
                Piece hp = createPiece(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz, true,
                    ccX, ccZ, hc[0], hc[1], hc[2], hc[3], hp2x, hp2z, lvC, hl1, hl2, qC, hq1, hq2,
                    wash, c, headEst, headTaper, null, false, !wash, losingEnd, false, headTaperWidth, washTermEnd, false, null, false, dnKarst, karstHead);
                if (!hp.offshore) list.add(hp);
            } else {
                Piece hp = createPiece(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz, false,
                    ccX, ccZ, hp1x, hp1z, hp1x, hp1z, hp2x, hp2z, lvC, hl1, hl2, qC, hq1, hq2,
                    wash, c, headEst, headTaper, null, false, !wash, losingEnd, false, headTaperWidth, washTermEnd, false, null, false, dnKarst, karstHead);
                if (!hp.offshore && !wash && !Double.isNaN(hp.tMouth) && hasDoubleSeaMouth(state, hp.pl)) {
                    double[] postHTrim = trimDoubleSeaMouth(state, ccX, ccZ, hp1x, hp1z, hp2x, hp2z,
                        lvC, hl1, hl2, qC, hq1, hq2, headEst, wash, c, headTaper,
                        ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
                    if (postHTrim != null) {
                        hp1x = postHTrim[0]; hp1z = postHTrim[1];
                        hp2x = postHTrim[2]; hp2z = postHTrim[3];
                        hl1 = postHTrim[4]; hl2 = postHTrim[5];
                        hq1 = postHTrim[6]; hq2 = postHTrim[7];
                        headEst = (est == EST_SEA || est == EST_LAKE) ? est : EST_SEA;
                        hp = createPiece(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz, false,
                            ccX, ccZ, hp1x, hp1z, hp1x, hp1z, hp2x, hp2z, lvC, hl1, hl2, qC, hq1, hq2,
                            wash, c, headEst, headTaper, null, false, !wash, losingEnd, false, headTaperWidth, washTermEnd, false, null, false, dnKarst, karstHead);
                    }
                }
                if (!hp.offshore) list.add(hp);
            }
            int hIdx = list.size() - 1;
            if (includeDelta && hIdx >= 0) {
                addCurvedDeltaBranches(state, list, hIdx, ccX, ccZ, hp1x, hp1z, hp2x, hp2z,
                    lvC, hl1, hl2, qC, hq1, hq2, headEst, wash, c, null);
            }
        }
        return list.isEmpty() ? NO_PIECES : list.toArray(NO_PIECES);
    }

    private static double[] balanceMainConfluence(double qM, double mq2Net, double qTrib, double[] jn) {
        if (mq2Net >= qTrib) {
            double qEnd = mq2Net - qTrib;
            return new double[]{qEnd, 0.5 * (qM + qEnd), 1.0};
        }
        double lossRatio = mq2Net / Math.max(1e-6, qM + qTrib);
        double qEnd = qM * lossRatio;
        if (jn != null) {
            for (int i = 1; i < jn.length; i += 2) jn[i] *= lossRatio;
        }
        return new double[]{qEnd, 0.5 * (qM + qEnd), lossRatio};
    }

    private static double washBoundaryLevel(State state, int cx, int cz, double lvC, int ox, int oz, HCell other) {
        double lvOther = (other.wash && !other.river) || Double.isNaN(other.level) ? height(state, ox, oz) : other.level;
        return 0.5 * (lvC + lvOther);
    }

    private static int combineTaper(boolean tapStart, boolean tapEnd) {
        return (tapStart && tapEnd) ? 2 : tapStart ? 3 : tapEnd ? 1 : 0;
    }
    static final double JOIN_MIN = 0.2, JOIN_MAX = 0.85, JOIN_LEAD = 0.15, JOIN_SEP = 0.15;   // 0080i 支流并入主干的位置参数

    /** 原始 D8 入流掩码（位 u = 邻格 c−NEIGHBORS[u] 在陆上且原始 D8 指入本格）——纯地形函数，按格缓存。 */
    static int d8InMask(State st, int cx, int cz) {
        long k = key(cx, cz);
        Integer m = st.d8in.get(k);
        if (m != null) return m;
        int mask = 0;
        for (int u = 0; u < 8; u++) {
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            double uh = height(st, ux, uz);
            if (uh >= SEA && d8(st, ux, uz, uh) == u) mask |= 1 << u;
        }
        if (ACTIVE_FINE_CLUSTERS.get().isEmpty()) {
            if (st.d8in.size() > CACHE_MAX) st.d8in.clear();   // 纯函数缓存，清空只影响性能
            st.d8in.put(k, mask);
        }
        return mask;
    }

    /** 候选河段（二次贝塞尔 P0→控制 P1→P2）：比现有最近者更近则构造 Channel。水位/流量沿段同式二次混合（段端与相邻段一致）。 */
    private static Channel consider(State st, Channel best, double wx, double wz, double x, double z, Piece pc, double[] out, double[] h1box, boolean coarse) {
        return consider(st, best, wx, wz, x, z, pc, out, h1box, coarse, kthNorm(best), false, true);
    }

    private static Channel consider(State st, Channel best, double wx, double wz, double x, double z, Piece pc, double[] out, double[] h1box, boolean coarse, double thr, boolean singleBest, boolean needSurface) {
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        double l0 = pc.l0, l1 = pc.l1, l2 = pc.l2, q0 = pc.q0, q1 = pc.q1, q2 = pc.q2, est = pc.est;
        boolean wash = pc.wash;
        HCell c = pc.c;
        double[] jn = pc.jn;
        Poly pl = pc.pl;
        if (pieceSink != null) pieceSink.accept(new Object[]{pl, wash, new double[]{q0, q1, q2, est}, jn});
        // 包围盒剪枝（折线包围盒已含蜿蜒偏移）。0080g：保留最佳与次佳两段；0080i：按 norm = 距离/谷半宽 排序，阈值是次佳者的 norm
        double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
        double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
        double dOwner = Math.max(ox, oz);
        if (dOwner >= 1520.0) return best;
        double ownerFade = dOwner > 1376.0 ? 1.0 - sstep01((dOwner - 1376.0) / 144.0) : 1.0;
        if (ownerFade <= 1e-4) return best;
        double wMax = pc.wMax, dMax = pc.dMax, vMaxBound = pc.vMaxBound;
        double ubx = Math.max(0, Math.max(pc.bMinX - wx, wx - pc.bMaxX));
        double ubz = Math.max(0, Math.max(pc.bMinZ - wz, wz - pc.bMaxZ));
        double ub2 = ubx * ubx + ubz * ubz;
        double maxD0 = thr * vMaxBound;
        if (ub2 >= maxD0 * maxD0) return best;
        boolean hasH1 = !Double.isNaN(h1box[0]);
        double h1q = 0.0, vBound0 = vMaxBound, maxDB0 = maxD0;
        boolean lvNan = Double.isNaN(pc.minEndLv);
        if (hasH1) {
            h1q = h1(h1box, x, z);
            vBound0 = vBoundFast(st, pc, pl, h1q, lvNan);
            maxDB0 = thr * vBound0;
            if (ub2 >= maxDB0 * maxDB0) return best;
        }
        // 折线上最近点：分块包围盒早筛（先扫最近块收紧 bd2，再跳过更远块；等距按索引序保位一致）
        int bi = closestOnPoly(pl, wx, wz, out);
        double d = Math.sqrt(out[0]), bu = out[1];
        double dRaw = d;
        double[] xs = pl.xs, zs = pl.zs;
        int n = xs.length;
        double kBack = (pc.isHead && pc.headTaperWidth) ? 0.25 : 0.85;
        if (bi == 0 && bu <= 1e-6 && n >= 2) {
            double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
            double pl0 = Math.sqrt(px0 * px0 + pz0 * pz0);
            if (pl0 > 1e-6) {
                double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                if (backD > 0) {
                    double bd = kBack * backD;
                    double dPen = Math.sqrt(d * d + bd * bd);
                    double best2 = dPen * dPen;
                    int altBi = bi;
                    double altBu = bu;
                    int nSeg = n - 1;
                    int chunks = pl.chunks;
                    double[] invSl2 = pl.invSl2;
                    for (int g = 0; g < chunks; g++) {
                        double gx = wx < pl.cMinX[g] ? pl.cMinX[g] - wx : (wx > pl.cMaxX[g] ? wx - pl.cMaxX[g] : 0.0);
                        double gz = wz < pl.cMinZ[g] ? pl.cMinZ[g] - wz : (wz > pl.cMaxZ[g] ? wz - pl.cMaxZ[g] : 0.0);
                        if (gx * gx + gz * gz >= best2) continue;
                        int k0 = Math.max(1, g * POLY_CHUNK), k1 = Math.min(nSeg, (g + 1) * POLY_CHUNK);
                        for (int k = k0; k < k1; k++) {
                            double ax = xs[k], az = zs[k];
                            double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                            double isl2 = invSl2[k];
                            double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                            double dxk = ax + ex * u - wx, dzk = az + ez * u - wz, d2 = dxk * dxk + dzk * dzk;
                            if (d2 < best2) { best2 = d2; altBi = k; altBu = u; }
                        }
                    }
                    if (altBi != bi) {
                        bi = altBi;
                        bu = altBu;
                        d = Math.sqrt(best2);
                    } else {
                        d = dPen;
                    }
                }
            }
        }
        if (d >= maxDB0) {
            double qbx = Math.max(0, Math.max(pc.qMinX - wx, wx - pc.qMaxX));
            double qbz = Math.max(0, Math.max(pc.qMinZ - wz, wz - pc.qMaxZ));
            double qLim = maxDB0 + 1e-6;
            if (qbx * qbx + qbz * qbz >= qLim * qLim) return best;
        }
        closestOnQuad(wx, wz, pc, out);
        double vd = out[0], tvHard = out[1];
        double vdRaw = vd;
        if (Math.min(d, vd) >= maxDB0) return best;
        if (!hasH1) {
            h1q = h1(h1box, x, z);
            vBound0 = vBoundFast(st, pc, pl, h1q, lvNan);
            maxDB0 = thr * vBound0;
            if (Math.min(d, vd) >= maxDB0) return best;
        }
        double[] hwHead = pc.headWorld(st);
        double rawBackPlane = (hwHead[0] - x) * hwHead[2] + (hwHead[1] - z) * hwHead[3];
        if (pc.isHead && pc.headTaperWidth) {
            double hwHeadTip = Math.max(Discharge.HW0, Discharge.halfWidth(pc.q0) * 0.45);
            double headPad = Math.min(4.5, 0.85 * hwHeadTip) * (1.0 - sstep01(Math.max(0.0, dRaw - hwHeadTip) / 6.0));
            rawBackPlane -= headPad;
        }
        double backPlane = 0.0;
        if (rawBackPlane > 0.0) {
            double hx = pl.xs.length > 0 ? pl.xs[0] : p0x;
            double hz = pl.zs.length > 0 ? pl.zs[0] : p0z;
            double distHead = Math.hypot(wx - hx, wz - hz);
            double headExcess = Math.max(0.0, distHead - dRaw);
            double fadeW = Math.max(14.0, 2.6 * rawBackPlane);
            backPlane = rawBackPlane * (1.0 - sstep01((headExcess - 2.0) / fadeW));
        }
        if (!lvNan && backPlane > 0.0) {
            double bPre = Math.min(backPlane, Math.min(dRaw, vdRaw));
            if (bPre > 0.0) {
                double sBackLb = pc.karstResurg ? 0.38 : (0.92 + 0.38 * pc.arid * ((!wash && pc.canFjord) ? 0.0 : 1.0));
                double backFarLb = sBackLb * (bPre * bPre) / (bPre + (pc.karstResurg ? 12.0 : 6.0));
                double minLvLb = Math.min(SEA, pc.minEndLv);
                if (!wash) minLvLb -= 26.0;
                double maxBackFloor = (!wash && h1q < Math.max(l0, Math.max(l1, l2)) + 0.55) ? 56.0 : 24.0;
                double maxBackSpan = Math.max(maxBackFloor, h1q - (minLvLb - (pc.dMax + pc.poolDepthMax) - 2.0));
                if (backFarLb / maxBackSpan >= thr) return best;
            }
        }
        double tv = smoothQuadParam(wx, wz, pc, vd, tvHard);
        double behindWeight = backPlane > 0.0 ? sstep01(backPlane / 36.0) * (1.0 - sstep01(tv / 0.12)) : 0.0;
        double qV = qAt(tv, q0, q1, q2, jn);
        double fwV;
        if (wash) {
            fwV = 1.0;
        } else if (!Double.isNaN(pc.tMouth)) {
            double dTV = Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen));
            fwV = 1 + pc.mouthEstScale * sstep01((tv - (pc.tMouth - dTV)) / dTV);
        } else {
            fwV = 1 + est * tv * tv;
        }
        double vlvPre = lvNan
            ? (!Double.isNaN(l1) ? l1 : height(st, cellX(p1x), cellZ(p1z)))
            : (1 - tv) * (1 - tv) * l0 + 2 * tv * (1 - tv) * l1 + tv * tv * l2;
        double reliefV = 1.0 - ((1.0 - tv) * (1.0 - tv) * pl.lw0 + 2.0 * tv * (1.0 - tv) * pl.lw1 + tv * tv * pl.lw2);
        double[] hydV = wash ? null : cmemo(st).hydVOut;
        if (!wash) {
            evalPieceHydraulics(pc, tv, qV, 0.0, vlvPre, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
        }
        double wBaseV = wash ? 10.0 : hydV[0];
        double endFade = ownerFade;
        if (!wash && !Double.isNaN(pc.tMouth)) {
            double fanLen = pc.seaCliffW >= 0.35
                ? 24.0 + 18.0 * (1.0 - pc.seaCliffW)
                : 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, c.q))) + pl.amax + 36.0;
            double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
            if (proj > fanLen) {
                double gSea = sstep01((tv - (pc.tMouth - 0.22)) / 0.14);
                double fadeSpan = pc.seaCliffW >= 0.35 ? 32.0 : Math.max(96.0, Math.max(0.0, h1q - SEA) * 1.8);
                endFade *= 1.0 - gSea * sstep01((proj - fanLen) / fadeSpan);
                if (endFade <= 1e-4) return best;
            }
        }
        if (lvNan && backPlane > 0.0) {
            double bPre = Math.min(backPlane, Math.min(dRaw, vdRaw));
            if (bPre > 0.0) {
                double sBackLb = pc.karstResurg ? 0.38 : (0.92 + 0.38 * pc.arid * ((!wash && pc.canFjord) ? 0.0 : 1.0));
                double backFarLb = sBackLb * (bPre * bPre) / (bPre + (pc.karstResurg ? 12.0 : 6.0));
                double minLvLb = Math.min(SEA, vlvPre);
                if (!wash) minLvLb -= 26.0;
                double maxBackFloor = (!wash && h1q < vlvPre + 0.55) ? 56.0 : 24.0;
                double maxBackSpan = Math.max(maxBackFloor, h1q - (minLvLb - (pc.dMax + pc.poolDepthMax) - 2.0));
                if (backFarLb / maxBackSpan >= thr) return best;
            }
        }
        double baseFloor = lvNan
            ? (!Double.isNaN(l1) ? Math.min(SEA, l1) : SEA)
            : Math.min(SEA, Math.min(l0, Math.min(l1, l2)));
        double snapFloor = pc.seaSnapFloor;
        if (wash) {
            double vlvSnapUb = Double.isNaN(vlvPre) ? snapFloor : seaSnapFor(Math.min(vlvPre, Math.max(h1q - 1.0, baseFloor)), snapFloor);
            double cutUbW = Math.max(0.0, h1q - vlvSnapUb);
            double wWashUb = Math.max(1.0, WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, Math.max(q0, Math.max(q1, q2)) + jnPosSum(jn))));
            double fpWMaxW = pl.amax + wWashUb + 9.0 + FP_W * wWashUb;
            double vBoundW = Math.min(WASH_VALLEY_MAX,
                fpWMaxW + Math.max(2.0, Math.max(cutUbW / V_SLOPE, PLAIN_RUN * sstep01(cutUbW / 1.5))));
            if (Math.min(d, vd) / vBoundW >= thr) return best;
        } else {
            double seaRampPre = sstep01((h1q - baseFloor - 1.0) / 3.0);
            double cap0Lb = Math.max(h1q - Math.max(0.95 * seaRampPre, 1.0) - 2.1 * seaRampPre, baseFloor);
            double vlvSnapLb = Double.isNaN(vlvPre) ? snapFloor : seaSnapFor(Math.min(vlvPre, cap0Lb), snapFloor);
            double cutUb = Math.max(0.0, h1q - vlvSnapLb);
            double islScourUb = pc.island != null ? pc.island.scourMax : 0.0;
            double wubUb = Math.max(pc.wMax + pc.poolWidthMax, wBaseV * 1.15 + islScourUb);
            double fpWMaxUb = pl.amax + Math.max(1.0, wubUb) + 9.0 + FP_W * wubUb;
            double vBoundUb = Math.min(VALLEY_MAX,
                fpWMaxUb + Math.max(2.0, Math.max(cutUb / V_SLOPE, PLAIN_RUN * sstep01(cutUb / 1.5))));
            if (pc.canFjord) {
                double minLvFj = lvNan ? vlvSnapLb : Math.min(vlvSnapLb, Math.min(l0, Math.min(l1, l2)));
                double lvMinUb = Math.max(baseFloor, minLvFj - 24.0);
                vBoundUb = Math.max(vBoundUb, Math.min(VALLEY_MAX, pl.amax + Math.max(wubUb * 3.2 + Math.max((pc.dMax + pc.poolDepthMax) / 0.649, Math.max(0.0, h1q - lvMinUb) / 0.45), FJORD_MIN_HALF)));
            }
            if (!pc.offshore) {
                double maxEndLv = lvNan ? vlvPre : Math.max(l0, Math.max(l1, l2));
                if (h1q < maxEndLv && maxEndLv > SEA + 0.5) {
                    double extraSlackUb = pc.segSlope < 0.032 ? TRENCH_MAX_EXTRA : 12.0;
                    double embUb = Math.min(VALLEY_MAX,
                        Math.max(1.0, wubUb) + extraSlackUb + 8.0 + Math.min(92.0, 5.5 * (maxEndLv - h1q)));
                    if (embUb > vBoundUb) vBoundUb = embUb;
                }
            }
            if (Math.min(d, vd) / vBoundUb >= thr) return best;
        }
        double tStart = Math.max(10.0, (wBaseV + (pc.island != null ? pc.island.scourMax : 0.0)) * 1.25);
        double tHard = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
        boolean needPoolSmooth = !wash && pc.fallDrop > 0.0 && dRaw > wBaseV;
        double tSm = (dRaw > tStart || needPoolSmooth) ? smoothPolyParam(pl, wx, wz, dRaw, tHard) : tHard;
        double wallSmooth = dRaw > tStart ? sstep01((dRaw - tStart) / 18.0) : 0.0;
        double t = wallSmooth > 0.0 ? tHard + (tSm - tHard) * wallSmooth : tHard;
        double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double sgx = pl.xs[bi + 1] - pl.xs[bi], sgz = pl.zs[bi + 1] - pl.zs[bi];
        double sgl = Math.hypot(sgx, sgz);
        double cpx = pl.xs[bi] + sgx * bu, cpz = pl.zs[bi] + sgz * bu;
        double side = sgx * (wz - cpz) - sgz * (wx - cpx);                  // 左正
        double kap = pl.kap[bi] + (pl.kap[bi + 1] - pl.kap[bi]) * bu;     // 有符号曲率（左弯正）
        Channel ch = new Channel();
        if (sgl > 1e-6) { ch.tx = sgx / sgl; ch.tz = sgz / sgl; }
        ch.subSeaBasin = snapFloor < SEA - 0.5;
        ch.relief = 1 - ((1 - t) * (1 - t) * pl.lw0 + 2 * t * (1 - t) * pl.lw1 + t * t * pl.lw2);
        ch.dist = d;
        ch.vdist = vd;
        ch.belt = pl.amax;
        ch.upX = p0x;
        ch.upZ = p0z;
        ch.behindWeight = behindWeight;
        if (wash) {
            // 0064 干河床：窄浅刻床无水，沿程连续插值、独立干旱峡谷坡度、起点防后掏、末端流量耗尽平滑收没入沙与出窗平滑零渐隐
            double qW = Math.max(0.0, qAt(t, q0, q1, q2, jn));
            double qWV = Math.max(0.0, qAt(tv, q0, q1, q2, jn));
            double lvW = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
                ? (!Double.isNaN(l1) ? l1 : height(st, cellX(p1x), cellZ(p1z)))
                : a0 * l0 + a1 * l1 + a2 * l2;
            double vlvW = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
                ? lvW
                : (1 - tv) * (1 - tv) * l0 + 2 * tv * (1 - tv) * l1 + tv * tv * l2;
            ch.wash = true;
            ch.bedMorph = 1.0;
            ch.width = WASH_W0 + WASH_WQ * Math.sqrt(qW);
            ch.vwidth = WASH_W0 + WASH_WQ * Math.sqrt(qWV);
            ch.depth = 0.9 + 0.4 * Math.sqrt(qW);
            if (pc.washHeadStart) {
                double headFadeT = sstep01((t - 0.04) / 0.34);
                double headFadeV = sstep01((tv - 0.02) / 0.30);
                double headFade = headFadeT * headFadeV;
                ch.width *= (0.20 + 0.80 * headFadeT);
                ch.vwidth *= (0.20 + 0.80 * headFadeV);
                ch.depth *= headFade;
                ownerFade *= headFade;
                if (ownerFade <= 1e-4) return best;
            }
            if (pc.washTermEnd) {
                double termFade = 1.0 - sstep01((t - 0.45) / 0.51);
                double termFadeV = 1.0 - sstep01((tv - 0.45) / 0.51);
                ch.width *= (0.25 + 0.75 * termFade);
                ch.vwidth *= (0.25 + 0.75 * termFadeV);
                ch.depth *= termFade;
                ownerFade *= termFade;
                if (ownerFade <= 1e-4) return best;
            }
            ch.arid = pc.arid;
            ch.rockHard = pc.rockHard;
            ch.segSlope = pc.segSlope;
            double seaRampW = sstep01((h1q - SEA - 1.0) / 3.0);
            double capW = Math.max(h1q - Math.max(0.95 * seaRampW, 0.2 + 0.8 * ch.relief), SEA);
            ch.rawLevel = lvW;
            double lvSnapW = seaSnap(!Double.isNaN(lvW) && lvW > capW ? capW : lvW);
            double vlvSnapW = seaSnap(Math.min(vlvW, capW));
            double backRiseW = 0.0, backNormW = 0.0;
            if (backPlane > 0.0) {
                double b = Math.min(backPlane, vdRaw);
                if (b > 0.0) {
                    double wwW = Math.max(1.0, ch.width);
                    double uClose = 1.0 - sstep01((d - wwW - 24.0) / Math.max(48.0, 2.0 * wwW));
                    double uBack = uClose * (1.0 - sstep01((b - 24.0) / 48.0));
                    double steepW = (pc.taper == 1 || pc.taper == 2) ? 1.0
                        : Math.max(sstep01((pc.fallDrop - 2.0) / 8.0), sstep01((pc.segSlope - 0.025) / 0.065));
                    double sBackFar = (0.16 + 0.10 * pc.arid) + ((0.92 + 0.38 * pc.arid) - (0.16 + 0.10 * pc.arid)) * steepW;
                    double kFar = 18.0 - 12.0 * steepW;
                    double backFar = sBackFar * (b * b) / (b + kFar);
                    double sBackNear = (0.22 + 0.10 * pc.arid) + ((1.25 + 0.25 * pc.arid) - (0.22 + 0.10 * pc.arid)) * steepW;
                    double kNear = 12.0 - 9.5 * steepW;
                    double backNear = sBackNear * (b * b) / (b + kNear);
                    backRiseW = backFar + (backNear - backFar) * uBack;
                    double lvRef = Math.min(lvSnapW, vlvSnapW);
                    double backSpan = Math.max(24.0, h1q - (lvRef - ch.depth - 2.0));
                    backNormW = backRiseW / backSpan;
                    if (backNormW >= thr) return best;
                }
            }
            ch.backRise = backRiseW;
            ch.level = lvSnapW;
            ch.vlevel = vlvSnapW;
            ch.valleyW = valleyHalfWidthRiver(ch, h1q);
            double rawNormW = Math.max(Math.min(ch.dist, ch.vdist) / ch.valleyW, backNormW);
            ch.endFade = ownerFade;
            ch.norm = ownerFade < 1.0 && rawNormW < 1.0 ? rawNormW + (1.0 - rawNormW) * (1.0 - ownerFade) : rawNormW;
            if (ch.norm >= thr) return best;
            ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz;
            return singleBest ? ch : insertTopK(best, ch);
        }
        double q = qAt(t, q0, q1, q2, jn);
        // 0064 NaN 兜底：任一端水位 NaN 时退到格水位/格高
        double lv, vlvFj;
        double locFallSlope = 0.0;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = !Double.isNaN(l1) ? l1 : height(st, cellX(p1x), cellZ(p1z));
            vlvFj = lv;
        } else {
            double b0 = (1 - tv) * (1 - tv), b1 = 2 * tv * (1 - tv), b2 = tv * tv;
            vlvFj = b0 * l0 + b1 * l1 + b2 * l2;
            if (pc.fallDrop > 0) {
                double tf = pc.fallT, hw = pc.fallHw;
                double uFall = (t - (tf - hw)) / (2.0 * hw);
                double tw = 0.25 * t + 0.75 * sstep01(uFall);
                double a0w = (1 - tw) * (1 - tw), a1w = 2 * tw * (1 - tw), a2w = tw * tw;
                lv = a0w * l0 + a1w * l1 + a2w * l2;
                double dTwDt = 0.25 + (uFall > 0.0 && uFall < 1.0 ? 0.75 * 6.0 * uFall * (1.0 - uFall) / (2.0 * hw) : 0.0);
                double dLvDtw = 2.0 * (1.0 - tw) * (l1 - l0) + 2.0 * tw * (l2 - l1);
                locFallSlope = Math.abs(dLvDtw) * dTwDt / Math.max(1.0, pl.arcLen);
            } else {
                lv = pc.nonFallLevelAt(t);
            }
        }
        // 0080m 河口展宽；0080u 改按真实入海点：入海前 ~200 格内平滑展成随宽收敛的潮汐喇叭口，最宽处在海岸线上。
        double fw;
        if (!Double.isNaN(pc.tMouth)) {
            double segLen = Math.max(1.0, pl.arcLen);
            double dT = Math.min(0.5, 200.0 / segLen);
            fw = 1 + pc.mouthEstScale * sstep01((t - (pc.tMouth - dT)) / dT);
        } else {
            fw = 1 + est * t * t;
        }
        double dpT = 0, longPool = 0, poolWid = 0;
        if (pc.fallDrop > 0) {
            double tfPool = pc.fallPoolT;
            double tPool = dRaw > wBaseV ? tHard + (tSm - tHard) * sstep01((dRaw - wBaseV) / 10.0) : tHard;
            dpT = (tPool - tfPool) / 0.045;
            double qPool = dpT > -1.0 && dpT < 1.0 ? 1.0 - dpT * dpT : 0.0;
            longPool = qPool * qPool;
            poolWid = pc.poolWidthMax * longPool;
            ch.fallSteep = 1.0 - sstep01((Math.abs(t - pc.fallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
            ch.fallSlope = locFallSlope;
        }
        double[] hyd = cmemo(st).hydOut;
        evalPieceHydraulics(pc, t, q, 0.0, lv, ch.relief, ch.fallSteep, locFallSlope, fw, poolWid, true, hyd);
        double islScV = pc.island != null ? pc.island.scourAt(tv) : 0.0;
        ch.vwidth = hydV[0] * 1.15 + islScV;   // 谷底与峡湾宽度按平滑基宽定，不随局部瀑布潭 poolWid 外鼓跳变
        ch.vlevel = vlvFj;
        ch.segSlope = pc.segSlope;
        ch.width = hyd[0];
        ch.depth = hyd[1];
        ch.level = lv;
        ch.arid = pc.arid;
        double rhLoc = a0 * pc.rh0 + a1 * pc.rh1 + a2 * pc.rh2;
        ch.rockHard = rhLoc;
        ch.sedFlux = pc.sedFlux;
        double sIncCap0 = Math.max(ch.fallSteep, sstep01((pc.segSlope - 0.012) / 0.036));
        double sInc0 = Math.max(ch.fallSteep, sstep01((pc.segSlope - 0.035) / 0.075));
        double nonFallSteep0 = (1.0 - ch.fallSteep) * sstep01((pc.segSlope - 0.04) / 0.16);
        double seaRamp0 = sstep01((h1q - baseFloor - 1.0) / 3.0);
        double cap0 = Math.max(h1q - Math.max(1.45 * seaRamp0, 0.2 + 0.8 * ch.relief) - (0.95 * sIncCap0 + 1.15 * nonFallSteep0) * seaRamp0, baseFloor);
        double lvPoint0 = seaSnapFor(!Double.isNaN(lv) && lv > cap0 ? cap0 : lv, snapFloor);
        double vlvSnap0 = Double.isNaN(ch.vlevel) ? lvPoint0 : seaSnapFor(Math.min(ch.vlevel, cap0), snapFloor);
        double islScMax = pc.island != null ? pc.island.scourMax : 0.0;
        double wub = Math.max(hyd[0] * 1.26 + islScMax, ch.vwidth);
        double fpWMax = pl.amax + Math.max(1.0, wub) + 9.0 + FP_W * wub;
        double cut0 = Math.max(0, h1q - vlvSnap0 - FP_RISE * ch.relief);
        double kCan0 = canyon(ch, cut0);
        double slp0 = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * kCan0;
        double vBound = Math.min(VALLEY_MAX, fpWMax + Math.max(2, Math.max(cut0 / slp0, PLAIN_RUN * sstep01(cut0 / 1.5))));
        if (pc.canFjord) {
            double lvMinBound = Math.max(baseFloor, Math.min(lvPoint0, vlvSnap0) - 24.0);
            vBound = Math.max(vBound, Math.min(VALLEY_MAX, pl.amax + Math.max(wub + wub * 2.2 + Math.max((ch.depth + (longPool > 0.0 ? pc.poolDepthMax : 0.0) + (!Double.isNaN(pc.tMouth) ? 2.2 : 0.0)) / 0.649, Math.max(0, h1q - lvMinBound) / 0.45), FJORD_MIN_HALF)));
        }
        if (!pc.offshore && h1q < lv && lv > SEA + 0.5) {
            double extraSlackUb = pc.segSlope < 0.032 ? TRENCH_MAX_EXTRA : 12.0;
            double embUb = Math.min(VALLEY_MAX,
                Math.max(1.0, ch.width * 1.26 + islScMax) + extraSlackUb + 8.0 + Math.min(92.0, 5.5 * (lv - h1q)));
            if (embUb > vBound) vBound = embUb;
        }
        if (Math.min(d, vd) / vBound >= thr) return best;
        ch.vlevel = vlvSnap0;
        ch.fj = computeFjord(pc, x, z, vlvFj, h1q, coarse);   // 0062 / 阶段3B：更新世古雪线冷湿峡湾 + 高山冰川 U 谷
        if (ch.fj > 1e-4) {
            evalPieceHydraulics(pc, t, q, ch.fj, lv, ch.relief, ch.fallSteep, locFallSlope, fw, poolWid, true, hyd);
            evalPieceHydraulics(pc, tv, qV, ch.fj, vlvPre, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
            ch.vwidth = hydV[0] * 1.15 + islScV;
        }
        double fastSignedY = sgl > 1e-6 ? side / sgl : 0.0;
        evalReachModulation(st, pc, t, hyd[0], hyd[2], ch.fj, ch.fallSteep, rhLoc, fastSignedY, hyd);
        ch.width = hyd[0];
        ch.depth = hyd[1];
        ch.fjordSill = applyFjordSill(pc, ch, ch.fj, t);
        if (longPool > 0.0) {
            double uTrans = d / Math.max(1.0, ch.width);
            if (uTrans < 1.0) {
                double halfEllip = Math.sqrt(Math.max(0.0, 1.0 - dpT * dpT - uTrans * uTrans));
                ch.depth += pc.poolDepthMax * halfEllip;
            }
        }
        boolean isLosing = pc.losingEnd && (t > 0.55 || tv > 0.55);
        double loseT = 0.0, wWash = 0.0;
        if (isLosing) {
            loseT = sstep01((t - 0.55) / 0.37);
            double loseV = sstep01((tv - 0.55) / 0.37);
            double qL = Math.max(0.0, q);
            double qLV = Math.max(0.0, qAt(tv, q0, q1, q2, jn));
            wWash = WASH_W0 + WASH_WQ * Math.sqrt(qL);
            double vwWash = WASH_W0 + WASH_WQ * Math.sqrt(qLV);
            double dWash = 0.9 + 0.4 * Math.sqrt(qL);
            ch.vwidth += (vwWash - ch.vwidth) * loseV;
            ch.depth += (dWash - ch.depth) * loseT;
            ch.bedMorph = loseT;
            ch.valleyMorph = loseV;
        } else if (pc.island != null && ch.fj < 0.05 && ch.fallSteep < 0.05) {
            double eIsl = pc.island.envAt(t);
            if (eIsl > 0.0) {
                double signedY = smoothSignedSide(pl, bi, bu, wx, wz, cpx, cpz);
                double nSh = valueNoise(st.seed ^ 0x151A5L, cpx, cpz, 36.0);
                double wIsl = pc.island.wIslMax * eIsl * (1.0 + 0.07 * nSh * sstep01(eIsl / 0.35));
                double wScour = pc.island.alphaScour * wIsl;
                ch.width += wScour;
                if (ch.width * 1.05 > ch.vwidth) ch.vwidth = ch.width * 1.05;
                ch.islEnv = eIsl;
                ch.islHalfW = wIsl;
                ch.islOffset = pc.island.yOff;
                ch.islCrestMax = pc.island.crestMax;
                ch.islDMean0 = hyd[2];
                ch.islWBase = hyd[3];
                ch.islSignedY = signedY;
                double emergE = sstep01((eIsl - 0.14) / 0.56);
                double rIsl = Math.abs(signedY - pc.island.yOff) / Math.max(0.5, wIsl);
                ch.islandCore = (emergE > 0.0 && rIsl < 1.0) ? emergE * Math.pow(1.0 - rIsl, 0.75) : 0.0;
            }
        }
        double vw = valleyHalfWidth(ch, h1q);
        ch.valleyW = vw;
        ch.headPin = pc.karstResurg ? sstep01(tv / 0.35) : 1.0;
        double vwPre = vw;
        if (needSurface && !coarse && !wash && !pc.offshore && h1q < lv && lv > SEA + 0.5) {
            double extraSlackPre = pc.hasTrenchCandidate() ? TRENCH_MAX_EXTRA : 12.0;
            double embPre = Math.min(VALLEY_MAX,
                Math.max(1.0, ch.width) + extraSlackPre + 8.0 + Math.min(92.0, 5.5 * (lv - h1q)));
            if (embPre > vwPre) vwPre = embPre;
        }
        double distNorm0 = Math.min(ch.dist, ch.vdist) / vw;
        double distNorm = endFade < 1.0 && distNorm0 < 1.0 ? distNorm0 + (1.0 - distNorm0) * (1.0 - endFade) : distNorm0;
        double distNormPre0 = Math.min(ch.dist, ch.vdist) / vwPre;
        double distNormPre = endFade < 1.0 && distNormPre0 < 1.0 ? distNormPre0 + (1.0 - distNormPre0) * (1.0 - endFade) : distNormPre0;
        if (distNormPre >= thr) return best;
        if (!needSurface && backPlane <= 0.0) {
            if (distNorm >= thr) return best;
            ch.endFade = endFade;
            ch.norm = distNorm;
            ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz;
            return singleBest ? ch : insertTopK(best, ch);
        }
        double capEff = cap0;
        double slopeIncEff = sInc0;
        double braidIncEff = sIncCap0;
        double bankEdge = Math.max(1.0, ch.width) + 1.5;
        double wwBank = Math.max(1.0, ch.width);
        double sLoc = Math.max(0.0, a0 * pc.s0 + a1 * pc.s1 + a2 * pc.s2);
        double slackSlopeFade = (1.0 - ch.fallSteep)
            * (1.0 - sstep01((sLoc - 0.012) / 0.020)) * (1.0 - sstep01(ch.fj / 0.25));
        if (pc.dnKarst) {
            slackSlopeFade *= 1.0 - sstep01((t - 0.40) / 0.35);
        }
        double slackExtraMax = (!coarse && !wash && !isLosing && !pc.offshore && slackSlopeFade > 1e-3)
            ? Math.min(0.5 * wwBank + 4.0, 12.0) * slackSlopeFade : 0.0;
        double slackBound = slackExtraMax > 1e-3 ? wwBank + slackExtraMax : 0.0;
        double lvMono = lv;
        boolean hasMono = false;
        double lvSpan = (Double.isFinite(l0) && Double.isFinite(l2)) ? Math.abs(l0 - l2) : 0.0;
        boolean trenchCand = !coarse && !wash && !pc.offshore && pc.hasTrenchCandidate();
        double monoBaseFloor = trenchCand ? 220.0
            : ((!coarse && !wash && !pc.offshore && h1q < lv) ? 116.0 : 68.0);
        double monoExtra;
        double normalMonoExtra = Math.min(224.0, Math.max(monoBaseFloor, lvSpan * 2.4));
        if (pc.fallDrop > 0.0) {
            double fallBase = Math.max(18.0, wwBank + 6.0);
            double fallExtra = fallBase;
            if (!coarse && !wash && !pc.offshore && h1q < lv && ch.fallSteep < 0.60) {
                double fEmb = 116.0 * (1.0 - sstep01((ch.fallSteep - 0.25) / 0.35));
                fallExtra = Math.max(fallBase, fEmb);
            }
            monoExtra = normalMonoExtra + (fallExtra - normalMonoExtra) * sstep01(ch.fallSteep / 0.25);
        } else {
            monoExtra = normalMonoExtra;
        }
        double monoReach = Math.max(bankEdge, slackBound) + monoExtra;
        ch.enclosedTrench = false;
        if (!coarse && !wash && d <= monoReach) {
            double[] co = cmemo(st).crossOut;
            if (lvSpan >= 2.0) {
                pc.projectWorldToMono(st, x, z, bi, bu, dRaw, wwBank, co);
            } else {
                pc.crossMinSlopeAndMonoAt(st, bi, bu, co);
            }
            double hCross = co[0];
            double locSlope = Math.max(pc.segSlope, co[1]);
            if (Double.isFinite(co[2])) {
                lvMono = co[2];
                hasMono = true;
            }
            double slackLvFade = sstep01((lvMono - (baseFloor + 0.45)) / 0.85);
            double slackDepFade = sstep01((lvMono - h1q) / 0.35) * (1.0 - rampC1((lvMono - h1q - 1.6) / 2.6));
            double normSlackFade = 1.0 - sstep01((distNorm - 0.65) / 0.25);
            double slackExtra = slackExtraMax * slackLvFade * slackDepFade * normSlackFade;
            // Wave 5: 侧向独立 2D 360° 封闭断层深槽查询（左=side>=0，右=side<0；端点轴向 ±halfBand 平滑过渡防端点跃变）
            if (!coarse && !wash && !isLosing && !pc.offshore && slackSlopeFade > 1e-3
                    && lvMono > SEA + 1.5 && lvMono - hCross > 0.25 && lvMono - hCross <= 13.5) {
                double signedSide = sgl > 1e-6 ? side / sgl : 0.0;
                double halfBand = Math.min(1.5, 0.25 * wwBank);
                double cachedTrenchExtra;
                if (signedSide >= halfBand) {
                    cachedTrenchExtra = pc.trenchWallExtraAt(st, bi, bu, true);
                } else if (signedSide <= -halfBand) {
                    cachedTrenchExtra = pc.trenchWallExtraAt(st, bi, bu, false);
                } else {
                    double eL = pc.trenchWallExtraAt(st, bi, bu, true);
                    double eR = pc.trenchWallExtraAt(st, bi, bu, false);
                    double wL = sstep01((signedSide + halfBand) / Math.max(1e-6, 2.0 * halfBand));
                    cachedTrenchExtra = eR + (eL - eR) * wL;
                }
                if (cachedTrenchExtra > 0.0) {
                    double depC = lvMono - hCross;
                    double trenchFade = sstep01((depC - 0.25) / 0.75) * (1.0 - sstep01((depC - 11.5) / 2.0));
                    double trenchElevFade = 1.0 - sstep01((h1q - (lvMono + 1.0)) / 8.0);
                    double trenchBackFade = backPlane > 4.0 ? 1.0 - sstep01((backPlane - 4.0) / 18.0) : 1.0;
                    double trenchExtra = cachedTrenchExtra * slackSlopeFade * slackLvFade * trenchFade * trenchElevFade * trenchBackFade;
                    if (trenchExtra > slackExtra) {
                        slackExtra = trenchExtra;
                        ch.enclosedTrench = true;
                    }
                }
            }
            double reachFade = 1.0 - sstep01((d - (monoReach - 24.0)) / 24.0);
            slackExtra *= reachFade;
            ch.slackMaxW = slackExtra > 1e-3 ? wwBank + slackExtra : 0.0;
            double sIncCap = Math.max(ch.fallSteep, sstep01((locSlope - 0.012) / 0.036));
            double segSlopeGate = sstep01((pc.segSlope - 0.025) / 0.020);
            double effBankSlope = Math.max(pc.segSlope, co[1] * segSlopeGate);
            double sInc = Math.max(ch.fallSteep, sstep01((effBankSlope - 0.035) / 0.075));
            double nonFallSteepC = (1.0 - ch.fallSteep) * sstep01((locSlope - 0.04) / 0.16);
            double seaRampC = sstep01((hCross - baseFloor - 1.0) / 3.0);
            double capC = Math.max(hCross - Math.max(1.45 * seaRampC, 0.2 + 0.8 * ch.relief) - (0.95 * sIncCap + 1.15 * nonFallSteepC) * seaRampC, baseFloor);
            double capDiff = Math.max(0.0, cap0 - capC);
            double capSpan = Math.max(16.0, capDiff * 2.5);
            double fadeCap = 1.0 - rampC1((d - bankEdge) / capSpan);
            if (capC < capEff) {
                capEff = cap0 + (capC - cap0) * fadeCap;
            }
            double fadeSlp = 1.0 - sstep01((d - bankEdge) / 16.0);
            slopeIncEff = sInc0 + (sInc - sInc0) * fadeSlp;
            braidIncEff = sIncCap0 + (sIncCap - sIncCap0) * fadeSlp;
        } else {
            ch.slackMaxW = 0.0;
        }
        ch.slopeInc = slopeIncEff;
        ch.braidSlopeInc = braidIncEff;
        double wetZone = Math.max(wwBank, ch.slackMaxW) + 2.0;
        double lvSnap0;
        if (!coarse && !wash && hasMono && dRaw <= wetZone) {
            lvSnap0 = seaSnapFor(lvMono, snapFloor);
        } else {
            double lvUse = lv;
            if (!coarse && !wash && Double.isFinite(l0) && Double.isFinite(l1) && Double.isFinite(l2)
                    && Math.abs(l0 - l2) >= 6.0 && dRaw > wwBank) {
                double[] fo = null;
                if (pc.fallDrop > 0.0) {
                    fo = cmemo(st).crossOut;
                    fo[0] = ch.fallSteep;
                    fo[1] = ch.fallSlope;
                }
                lvUse = smoothDryBankLevel(pc, pl, wx, wz, dRaw, wwBank, lv, fo);
                if (fo != null) {
                    ch.fallSteep = fo[0];
                    ch.fallSlope = fo[1];
                }
            }
            double lvDry = !Double.isNaN(lvUse) && lvUse > capEff ? capEff : lvUse;
            double maxDrySpan = Math.max(12.0, monoReach - wetZone - 2.0);
            double normalDrySpan = Math.min(maxDrySpan, Math.max(Math.max(24.0, wwBank), Math.abs(lvDry - lvMono) * 4.0));
            double fallDrySpan = Math.min(maxDrySpan, Math.max(12.0, wwBank));
            double fallDryW = pc.fallDrop > 0.0 ? sstep01(ch.fallSteep / 0.25) : 0.0;
            double dryBlendSpan = normalDrySpan + (fallDrySpan - normalDrySpan) * fallDryW;
            if (!coarse && !wash && hasMono && dRaw < wetZone + dryBlendSpan) {
                double tDryBlend = (dRaw - wetZone) / dryBlendSpan;
                double uLin = rampC1(tDryBlend);
                double uDryBlend = fallDryW > 1e-4 ? uLin + (sstep01(tDryBlend) - uLin) * fallDryW : uLin;
                lvDry = lvMono + (lvDry - lvMono) * uDryBlend;
            }
            lvSnap0 = seaSnapFor(lvDry, snapFloor);
        }
        double backRise = 0.0;
        double backDist = 0.0;
        double backNorm = 0.0;
        double embLvFinal = (!coarse && !wash && hasMono) ? seaSnapFor(lvMono, snapFloor) : Double.NaN;
        if (backPlane > 0.0) {
            double b = Math.min(backPlane, Math.min(dRaw, vdRaw));
            if (b > 0.0) {
                backDist = b;
                double uClose = 1.0 - sstep01((d - wwBank - 24.0) / Math.max(48.0, 2.0 * wwBank));
                double uBack = uClose * (1.0 - sstep01((b - 24.0) / 48.0));
                // Wave 4E (Branch 7): 仅陡瀑布/急滩/源头/喀斯特大泉出口保留全程陡 backRise；平缓等水位接缝在近端 0..20 格采用温和喇叭口渐展，
                // 超过 20..48 格平滑过渡回全谷壁坡度，严格保证在包络盒截断前追平 h1（零边界陡墙）
                double bRamp = sstep01((b - 20.0) / 28.0);
                double steepW = (pc.taper == 1 || pc.taper == 2) ? 1.0
                    : Math.max(bRamp, Math.max(sstep01((pc.fallDrop - 2.0) / 8.0), sstep01((pc.segSlope - 0.025) / 0.065)));
                double aridF = pc.arid * (1.0 - ch.fj);
                double sBackFar = pc.karstResurg ? 0.38
                    : ((0.16 + 0.10 * aridF) + ((0.92 + 0.38 * aridF) - (0.16 + 0.10 * aridF)) * steepW);
                double kFar = pc.karstResurg ? 12.0 : (18.0 - 12.0 * steepW);
                double backFar = sBackFar * (b * b) / (b + kFar);
                double sBackNear = pc.karstResurg ? 0.55
                    : ((0.22 + 0.10 * aridF) + ((1.25 + 0.25 * aridF) - (0.22 + 0.10 * aridF)) * steepW);
                double kNear = pc.karstResurg ? 6.0 : (12.0 - 9.5 * steepW);
                double backNear = sBackNear * (b * b) / (b + kNear);
                backRise = backFar + (backNear - backFar) * uBack;
                double lvRef = Double.isNaN(vlvSnap0) ? lvSnap0 : Math.min(lvSnap0, vlvSnap0);
                double embLvChk = Double.isFinite(embLvFinal) ? embLvFinal : lvSnap0;
                double backSpanFloor = (!wash && Double.isFinite(embLvChk) && h1q < embLvChk + 0.55 && embLvChk > SEA + 0.5) ? 56.0 : 24.0;
                double backSpan = Math.max(backSpanFloor, h1q - (lvRef - ch.depth - 2.0));
                backNorm = backRise / backSpan;
                if (backNorm >= thr) return best;
            }
        }
        ch.backRise = backRise;
        ch.backDist = backDist;
        ch.rawLevel = lv;
        ch.level = lvSnap0;
        if (Double.isFinite(embLvFinal)) {
            ch.embankLevel = embLvFinal;
        }
        if (isLosing) {
            ch.width += (wWash - ch.width) * loseT;
            double uDry = sstep01((t - 0.55) / 0.30);
            if (uDry > 0.0) {
                ch.wetWidth = uDry >= 0.98 ? 0.0 : ch.width * (1.0 - uDry);
                ch.waterSurf = lvSnap0 - uDry * Math.max(0.0, ch.depth - 0.2);
            }
        }
        if (h1q < lv || h1q < lvSnap0 || (Double.isFinite(ch.embankLevel) && h1q < ch.embankLevel) || ch.slackMaxW > 0.0) {
            vw = valleyHalfWidth(ch, h1q);
            ch.valleyW = vw;
            distNorm0 = Math.min(ch.dist, ch.vdist) / vw;
        }
        double rawNorm = Math.max(distNorm0, backNorm);
        ch.endFade = endFade;
        ch.norm = endFade < 1.0 && rawNorm < 1.0 ? rawNorm + (1.0 - rawNorm) * (1.0 - endFade) : rawNorm;
        if (ch.norm >= thr) return best;
        ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz;
        return singleBest ? ch : insertTopK(best, ch);
    }

    private static double vBoundFast(State st, Piece pc, Poly pl, double h1q, boolean lvNan) {
        double minVlv = lvNan ? (!Double.isNaN(pc.l1) ? pc.l1 : height(st, cellX(pc.p1x), cellZ(pc.p1z))) : pc.minEndLv;
        double baseFloor = Math.min(SEA, minVlv);
        double vlvFloor = seaSnapFor(Math.min(minVlv, Math.max(baseFloor, h1q - (pc.wash ? 1.0 : 3.6))), pc.seaSnapFloor);
        double cutFast = Math.max(0.0, h1q - vlvFloor);
        double vBound0 = Math.min(pc.vMaxBound,
            pc.fpWMax + Math.max(2.0, Math.max(cutFast / V_SLOPE, PLAIN_RUN * sstep01(cutFast / 1.5))));
        if (pc.canFjord) {
            double vfUb = Math.min(VALLEY_MAX,
                pl.amax + Math.max(3.2 * pc.vwMax + Math.max(pc.dMax / 0.649, cutFast / 0.45), FJORD_MIN_HALF));
            if (vfUb > vBound0) vBound0 = vfUb;
        }
        if (!pc.wash && !pc.offshore) {
            double maxEndLv = lvNan ? minVlv : Math.max(pc.l0, Math.max(pc.l1, pc.l2));
            if (h1q < maxEndLv && maxEndLv > SEA + 0.5) {
                double extraSlackUb = pc.segSlope < 0.032 ? TRENCH_MAX_EXTRA : 12.0;
                double embUb = Math.min(pc.vMaxBound,
                    Math.max(1.0, pc.wMax) + extraSlackUb + 8.0 + Math.min(92.0, 5.5 * (maxEndLv - h1q)));
                if (embUb > vBound0) vBound0 = embUb;
            }
        }
        return vBound0;
    }

    private static double pieceLevelAt(Piece pc, double t) {
        if (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) {
            return !Double.isNaN(pc.l1) ? pc.l1 : pc.l2;
        }
        if (pc.fallDrop > 0) {
            double u = 0.25 * t + 0.75 * sstep01((t - (pc.fallT - pc.fallHw)) / (2.0 * pc.fallHw));
            double omt = 1.0 - u;
            return omt * omt * pc.l0 + 2.0 * omt * u * pc.l1 + u * u * pc.l2;
        }
        return pc.nonFallLevelAt(t);
    }

    private static double pieceFallSteepAt(Piece pc, double t) {
        if (pc.fallDrop <= 0.0) return 0.0;
        return 1.0 - sstep01((Math.abs(t - pc.fallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
    }

    private static double pieceFallSlopeAt(Piece pc, Poly pl, double t) {
        if (pc.fallDrop <= 0.0 || Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) return 0.0;
        double tf = pc.fallT, hw = pc.fallHw;
        double uFall = (t - (tf - hw)) / (2.0 * hw);
        double tw = 0.25 * t + 0.75 * sstep01(uFall);
        double dTwDt = 0.25 + (uFall > 0.0 && uFall < 1.0 ? 0.75 * 6.0 * uFall * (1.0 - uFall) / (2.0 * hw) : 0.0);
        double dLvDtw = 2.0 * (1.0 - tw) * (pc.l1 - pc.l0) + 2.0 * tw * (pc.l2 - pc.l1);
        return Math.abs(dLvDtw) * dTwDt / Math.max(1.0, pl.arcLen);
    }

    private static double smoothPolyParam(Poly pl, double wx, double wz, double dRaw, double tHard) {
        double sig = Math.min(44.0, Math.max(12.0, 0.45 * dRaw));
        double twoSig2 = 2.0 * sig * sig;
        double invTwoSig2 = 1.0 / twoSig2;
        double dRaw2 = dRaw * dRaw;
        double lim2 = dRaw2 + 7.5 * twoSig2;
        double[] xs = pl.xs, zs = pl.zs, ts = pl.ts, segLen = pl.segLen, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1;
        int chunks = pl.chunks;
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        double sumW = 0.0, sumT = 0.0;
        for (int g = 0; g < chunks; g++) {
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            if (gx * gx + gz * gz >= lim2) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double dxk = ax + ex * u - wx, dzk = az + ez * u - wz;
                double d2 = dxk * dxk + dzk * dzk;
                if (d2 >= lim2) continue;
                double ex2 = Math.max(0.0, d2 - dRaw2);
                double wt = segLen[k] * Math.exp(-ex2 * invTwoSig2);
                double tk = ts[k] + (ts[k + 1] - ts[k]) * u;
                sumW += wt;
                sumT += wt * tk;
            }
        }
        return sumW > 0.0 ? sumT / sumW : tHard;
    }

    private static double smoothDryBankLevel(Piece pc, Poly pl, double wx, double wz,
                                             double dRaw, double ww, double lv0, double[] outFall) {
        double dExcess = Math.max(0.0, dRaw - ww);
        if (dExcess <= 1e-4) return lv0;
        double sMax = Math.min(44.0, 2.0 + 1.8 * dExcess);
        double twoSig2 = 2.0 * sMax * sMax;
        double invTwoSig2 = 1.0 / twoSig2;
        double dRaw2 = dRaw * dRaw;
        double lim2 = dRaw2 + 9.0 * twoSig2;
        double[] xs = pl.xs, zs = pl.zs, ts = pl.ts, segLen = pl.segLen, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1;
        int chunks = pl.chunks;
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        boolean doFall = pc.fallDrop > 0.0 && outFall != null;
        double sumW = 0.0, sumL = 0.0, sumFS = 0.0, sumFSlp = 0.0;
        for (int g = 0; g < chunks; g++) {
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            if (gx * gx + gz * gz >= lim2) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double dxk = ax + ex * u - wx, dzk = az + ez * u - wz;
                double d2 = dxk * dxk + dzk * dzk;
                if (d2 >= lim2) continue;
                double ex2 = Math.max(0.0, d2 - dRaw2);
                double wt = segLen[k] * Math.exp(-ex2 * invTwoSig2);
                double tk = ts[k] + (ts[k + 1] - ts[k]) * u;
                sumW += wt;
                sumL += wt * pieceLevelAt(pc, tk);
                if (doFall) {
                    sumFS += wt * pieceFallSteepAt(pc, tk);
                    sumFSlp += wt * pieceFallSlopeAt(pc, pl, tk);
                }
            }
        }
        double halfGauss = 1.2533141373155001 * sMax;
        double d0x = xs[0] - wx, d0z = zs[0] - wz;
        double v0 = Math.max(0.0, d0x * d0x + d0z * d0z - dRaw2) * invTwoSig2;
        if (v0 < 12.0) {
            double w0 = halfGauss * Math.exp(-v0) / Math.sqrt(1.0 + Math.PI * v0);
            sumW += w0;
            sumL += w0 * pc.l0;
        }
        double d1x = xs[nSeg] - wx, d1z = zs[nSeg] - wz;
        double v1 = Math.max(0.0, d1x * d1x + d1z * d1z - dRaw2) * invTwoSig2;
        if (v1 < 12.0) {
            double w1 = halfGauss * Math.exp(-v1) / Math.sqrt(1.0 + Math.PI * v1);
            sumW += w1;
            sumL += w1 * pc.l2;
        }
        if (sumW <= 0.0) return lv0;
        double smLv = sumL / sumW;
        double b = sstep01(dExcess / 3.0);
        if (doFall) {
            outFall[0] = outFall[0] + (sumFS / sumW - outFall[0]) * b;
            outFall[1] = outFall[1] + (sumFSlp / sumW - outFall[1]) * b;
        }
        return lv0 + (smLv - lv0) * b;
    }

    private static double computeFjord(Piece pc, double x, double z, double vlvRaw, double h1q, boolean coarse) {
        boolean needCoastal = vlvRaw < SEA + 75.0;
        boolean needAlpine = pc.canFjord && vlvRaw > SEA + 26;
        if (!needCoastal && !needAlpine) return 0.0;
        double smFj;
        double tFj;
        if (coarse) {
            smFj = h1q;
            if (!(smFj > 64.5)) needCoastal = false;
            if (!(smFj > 108.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
            tFj = MacroClimate.temperature(x, z);
            if (!(tFj < 5.5)) needCoastal = false;
            if (!(tFj < 8.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
        } else {
            smFj = MacroClimate.smoothedHeight(x, z);
            if (!(smFj > 64.5)) needCoastal = false;
            if (!(smFj > 108.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
            tFj = MacroClimate.temperatureAtHeight(x, z, smFj);
            if (!(tFj < 5.5)) needCoastal = false;
            if (!(tFj < 8.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
        }
        double pFj = MacroClimate.precipitation(x, z);
        double lgmBal = MacroClimate.lgmGlacierMassBalance(x, z, smFj);
        double qIceFlow = Math.max(iceFluxAt(x, z), pc.qIce);
        double coastHGate = sstep01((smFj - 66.0) / 14.0);
        double coastalFj = 0.0;
        if (needCoastal && pFj > 0.14 && coastHGate > 1e-5) {
            double mtn = MacroTerrain.geology(x, z)[0];
            double mtnGate = sstep01((mtn - 20.0) / 24.0);
            double plateauGate = 0.0;
            if (mtnGate < 0.999 && smFj > 92.0) {
                double gx = MacroClimate.smoothedHeight(x + 256.0, z) - MacroClimate.smoothedHeight(x - 256.0, z);
                double gz = MacroClimate.smoothedHeight(x, z + 256.0) - MacroClimate.smoothedHeight(x, z - 256.0);
                double smGrad = Math.hypot(gx, gz) * (1.0 / 512.0);
                plateauGate = sstep01((smFj - 92.0) / 28.0) * sstep01((smGrad - 0.045) / 0.040);
            }
            double reliefGate = Math.max(mtnGate, plateauGate);
            if (reliefGate > 1e-5) {
                double iceAccumGate = Math.max(sstep01(qIceFlow / 3.2), sstep01((lgmBal + 120.0) / 480.0));
                if (iceAccumGate > 1e-5) {
                    coastalFj = sstep01((SEA + 75.0 - vlvRaw) / 33.0) * iceAccumGate
                        * sstep01((pFj - 0.14) / 0.10) * coastHGate * reliefGate;
                }
            }
        }
        double alpineGlac = !needAlpine ? 0.0
            : 0.85 * sstep01((vlvRaw - (SEA + 26)) / 18) * Math.max(sstep01(qIceFlow / 2.2), sstep01((lgmBal + 220.0) / 540.0))
              * sstep01((pFj - 0.16) / 0.14) * sstep01((smFj - 108.0) / 42.0);
        return Math.max(coastalFj, alpineGlac);
    }

    /**
     * 0080n 蜿蜒河道折线（扭曲空间；按段缓存）：二次贝塞尔中线沿法向偏移 m 后的折线，到它求真实距离。
     * 用户"河流的蜿蜒程度还是不够"：审阅实测 3 格河段蜿蜒度中位 1.05（真实一般河流 1.1–1.5、平原曲流 1.5–2+）。
     * 原小尺度蜿蜒摆幅 ≤ 2.5 倍半宽（≤~18 格）、波长 ~240 格，正弦估算只多 ~2%；且按"法向偏移后的法向距离"算，摆幅一大弯道处距离失真。
     * <ul>
     * <li>偏移 m = Σ_k a_k·noise_k(中线点)：固定格距 MW_K 的几层值噪声，权重按河宽挑（格距 ≈ 12 倍半宽 = 真实曲流半波长 ~6 倍全宽），
     *     a_k ≈ MEANDER_REL·格距——摆幅约半个半波长；格距不随河宽连续变 → 相位不跳（0080i 锯齿的教训）；</li>
     * <li>× 平原系数 1/(1 + 坡度/MEANDER_FLAT)：平原大弯、山区少弯；</li>
     * <li>taper：1 = 段尾收到 0（支流并入主干那一点）、2 = 两端收到 0（三角洲汊道从主干分出、末端入海）。</li>
     * </ul>
     * 中线点、法向、河宽在相邻段的公共端点处一致（C1 衔接、流量同式插值）→ 偏移连续。
     */
    static Poly poly(State st, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn) {
        return poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn,
            Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
    }

    static Poly poly(State st, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn,
                     int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return polyInternal(st, false, p0x, p0z, p1x, p1z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn,
            selfCx, selfCz, inCx, inCz, outCx, outCz);
    }

    static Poly polyCubic(State st, double p0x, double p0z, double c1x, double c1z, double c2x, double c2z,
                          double p2x, double p2z, double q0, double q1, double q2, double est, boolean wash,
                          double cq, int taper, double[] jn,
                          int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return polyInternal(st, true, p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn,
            selfCx, selfCz, inCx, inCz, outCx, outCz);
    }

    private static Poly polyInternal(State st, boolean cubic, double p0x, double p0z, double c1x, double c1z,
                                     double c2x, double c2z, double p2x, double p2z,
                                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn,
                                     int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        long k = Double.doubleToLongBits(p0x) * 31 + Double.doubleToLongBits(p0z);
        k = k * 31 + Double.doubleToLongBits(c1x); k = k * 31 + Double.doubleToLongBits(c1z);
        if (cubic) {
            k = k * 31 + 0xC0B1C5L;
            k = k * 31 + Double.doubleToLongBits(c2x); k = k * 31 + Double.doubleToLongBits(c2z);
        }
        k = k * 31 + Double.doubleToLongBits(p2x); k = k * 31 + Double.doubleToLongBits(p2z);
        k = k * 31 + Double.doubleToLongBits(q0); k = k * 31 + Double.doubleToLongBits(q1); k = k * 31 + Double.doubleToLongBits(q2);
        k = k * 31 + Double.doubleToLongBits(est); k = k * 31 + (wash ? 1 : 0); k = k * 31 + taper;
        k = k * 31 + selfCx; k = k * 31 + selfCz;
        k = k * 31 + inCx; k = k * 31 + inCz;
        k = k * 31 + outCx; k = k * 31 + outCz;
        if (jn != null) for (double v : jn) k = k * 31 + Double.doubleToLongBits(v);
        Poly cached = st.poly.get(k);
        if (cached != null) return cached;
        double len;
        if (cubic) {
            len = Math.hypot(c1x - p0x, c1z - p0z)
                + Math.hypot(c2x - c1x, c2z - c1z)
                + Math.hypot(p2x - c2x, p2z - c2z);
        } else {
            double dp10x = c1x - p0x, dp10z = c1z - p0z, dp21x = p2x - c1x, dp21z = p2z - c1z;
            len = Math.sqrt(dp10x * dp10x + dp10z * dp10z) + Math.sqrt(dp21x * dp21x + dp21z * dp21z);
        }
        // 点距随河宽：最细一层半波长 ~12 倍半宽，点距取其 1/4（夹在 POLY_STEP..12）——大河少点（W5 冷启动余量）
        double wq = planformHalfWidth(Math.max(q0, Math.max(q1, q2)) + jnPosSum(jn));
        double step = Math.max(POLY_STEP, Math.min(12, MEANDER_PER_W * wq / 4));
        int n = Math.max(8, Math.min(200, (int) (len / step)));
        double[] xs = new double[n + 1], zs = new double[n + 1], ts = new double[n + 1], kap = new double[n + 1];
        double ax = p0x - 2 * c1x + p2x, az = p0z - 2 * c1z + p2z, bvx = 2 * (c1x - p0x), bvz = 2 * (c1z - p0z);
        double cax = cubic ? (-p0x + 3.0 * c1x - 3.0 * c2x + p2x) : 0.0;
        double caz = cubic ? (-p0z + 3.0 * c1z - 3.0 * c2z + p2z) : 0.0;
        double cbx = cubic ? (3.0 * (p0x - 2.0 * c1x + c2x)) : 0.0;
        double cbz = cubic ? (3.0 * (p0z - 2.0 * c1z + c2z)) : 0.0;
        double ccx = cubic ? (3.0 * (c1x - p0x)) : 0.0;
        double ccz = cubic ? (3.0 * (c1z - p0z)) : 0.0;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        // 平原系数只在两端与控制点求、二次插值（公共端点处与相邻段同值 → 连续；逐点求 4 次平滑面是冷启动大头）
        double lw0 = lowland(p0x, p0z);
        double lw1 = cubic ? lowland(0.5 * (c1x + c2x), 0.5 * (c1z + c2z)) : lowland(c1x, c1z);
        double lw2 = lowland(p2x, p2z);
        boolean useCorridor = selfCx != Integer.MIN_VALUE;
        double selfMinX = useCorridor ? selfCx * (double) CELL : 0.0, selfMaxX = selfMinX + CELL;
        double selfMinZ = useCorridor ? selfCz * (double) CELL : 0.0, selfMaxZ = selfMinZ + CELL;
        double amax = 0;
        double[] bxArr = new double[n + 1], bzArr = new double[n + 1];
        double[] txArr = new double[n + 1], tzArr = new double[n + 1];
        double[] nxArr = new double[n + 1], nzArr = new double[n + 1];
        double[] latArr = new double[n + 1], corCapArr = new double[n + 1];
        double[] kapBArr = new double[n + 1];
        double[] lwArr = new double[n + 1], tfArr = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n, a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
            double bx, bz, tgx, tgz, ddx, ddz;
            if (cubic) {
                bx = ((cax * t + cbx) * t + ccx) * t + p0x;
                bz = ((caz * t + cbz) * t + ccz) * t + p0z;
                tgx = (3.0 * cax * t + 2.0 * cbx) * t + ccx;
                tgz = (3.0 * caz * t + 2.0 * cbz) * t + ccz;
                ddx = 6.0 * cax * t + 2.0 * cbx;
                ddz = 6.0 * caz * t + 2.0 * cbz;
            } else {
                bx = ax * t * t + bvx * t + p0x;
                bz = az * t * t + bvz * t + p0z;
                tgx = 2 * ax * t + bvx;
                tgz = 2 * az * t + bvz;
                ddx = 2 * ax;
                ddz = 2 * az;
            }
            double btl = Math.sqrt(tgx * tgx + tgz * tgz);
            double tl = btl;
            if (tl < 1e-9) { tgx = p2x - p0x; tgz = p2z - p0z; tl = Math.max(1e-9, Math.sqrt(tgx * tgx + tgz * tgz)); }
            double q = Math.max(0, qAt(t, q0, q1, q2, jn));
            double w = wash ? WASH_W0 + WASH_WQ * Math.sqrt(q) : planformHalfWidth(q);
            // taper 2（三角洲汊道）0080o 起两端都收；taper 6（有机弯曲分流汉道）起于主干(=0)、中段自由弯曲、末尾收零落入外海
            double tf = taper == 1 ? 1 - sstep01((t - 0.6) / 0.4)
                : taper == 2 ? sstep01(t / 0.4) * (1 - sstep01((t - 0.6) / 0.4))
                : taper == 3 ? sstep01(t / 0.35)
                : taper == 4 ? 1 - sstep01(t / 0.45)
                : taper == 5 ? 0.0
                : taper == 6 ? sstep01(t / 0.30) * (1 - sstep01((t - 0.70) / 0.30))
                : 1;
            if (est == EST_SEA && (taper == 0 || taper == 3)) {
                tf *= 1.0 - sstep01((t - 0.45) / 0.55);
            } else if (est == EST_LAKE && (taper == 0 || taper == 3)) {
                tf *= 1.0 - sstep01((t - 0.55) / 0.45);
            }
            if (taper == 0 && inCx != Integer.MIN_VALUE && inCz != Integer.MIN_VALUE && isExorheicWetLakeCell(st, inCx, inCz)) {
                tf *= sstep01(t / 0.35);
            }
            if ((taper == 0 || taper == 3) && inCx != Integer.MIN_VALUE && inCz != Integer.MIN_VALUE
                    && isKarstStaticCandidate(st, inCx, inCz) && cell(st, inCx, inCz).karst) {
                tf *= sstep01(t / 0.35);
            }
            if ((taper == 0 || taper == 1) && outCx != Integer.MIN_VALUE && outCz != Integer.MIN_VALUE
                    && isKarstStaticCandidate(st, outCx, outCz) && cell(st, outCx, outCz).karst) {
                tf *= 1.0 - sstep01((t - 0.65) / 0.35);
            }
            double tx = tgx / tl, tz = tgz / tl;
            double nx = -tz, nz = tx;
            double lw = a0 * lw0 + a1 * lw1 + a2 * lw2;
            double lat = meanderOffset(st, bx, bz, w) * lw * tf;
            double absLat = Math.abs(lat);
            double corCap = 220.0;
            if (useCorridor && absLat > 5.6) {
                boolean skipByInterior = absLat <= 154.0
                    && bx >= selfMinX && bx <= selfMaxX && bz >= selfMinZ && bz <= selfMaxZ
                    && Math.min(Math.min(bx - selfMinX, selfMaxX - bx), Math.min(bz - selfMinZ, selfMaxZ - bz)) >= absLat * (1.0 / 0.294);
                if (!skipByInterior) {
                    double wOut = sstep01((t - 0.15) / 0.70);
                    double dCorridor;
                    if (wOut <= 0.0) {
                        dCorridor = corridorClearance(st, bx, bz, inCx, inCz, selfCx, selfCz);
                    } else if (wOut >= 1.0) {
                        dCorridor = corridorClearance(st, bx, bz, selfCx, selfCz, outCx, outCz);
                    } else {
                        double d0 = corridorClearance(st, bx, bz, inCx, inCz, selfCx, selfCz);
                        double d1 = corridorClearance(st, bx, bz, selfCx, selfCz, outCx, outCz);
                        dCorridor = (1.0 - wOut) * d0 + wOut * d1;
                    }
                    if (Double.isFinite(dCorridor) && dCorridor < 1e6) {
                        corCap = Math.min(corCap, Math.max(8.0, 0.42 * dCorridor));
                    }
                    lat = clampMeanderLat(lat, dCorridor);
                } else if (bx >= selfMinX && bx <= selfMaxX && bz >= selfMinZ && bz <= selfMaxZ) {
                    double cellMargin = Math.min(Math.min(bx - selfMinX, selfMaxX - bx), Math.min(bz - selfMinZ, selfMaxZ - bz));
                    corCap = Math.min(corCap, Math.max(8.0, 0.42 * cellMargin));
                }
            } else if (absLat > 154.0) {
                lat = clampMeanderLat(lat, Double.POSITIVE_INFINITY);
            }
            if (btl > 1.0) {
                double kapB = (tgx * ddz - tgz * ddx) / (btl * btl * btl);
                kapBArr[i] = kapB;
                double prod = lat * kapB;
                if (prod > 0.45) {
                    double iw = sstep01(t / 0.15) * (1.0 - sstep01((t - 0.85) / 0.15));
                    double softProd = 0.45 + 0.15 * Math.tanh((prod - 0.45) / 0.15);
                    double latLim = softProd / kapB;
                    lat += (latLim - lat) * iw;
                }
            }
            bxArr[i] = bx; bzArr[i] = bz;
            txArr[i] = tx; tzArr[i] = tz;
            nxArr[i] = nx; nzArr[i] = nz;
            latArr[i] = lat; corCapArr[i] = corCap;
            lwArr[i] = lw; tfArr[i] = tf;
            ts[i] = t;
        }
        // 0.6.0：Run-15 1D DP（S=16, K=15）沿地形谷底寻优（避让平地/泛滥区/湖/海/河口/窄走廊边界）
        if (!cubic && taper != 5 && taper != 6 && n >= 8 && Math.min(lw0, Math.min(lw1, lw2)) < 0.90) {
            final int dpS = 16;
            final int dpHalfK = 7;
            final int dpK = 15;
            double[] stCap = new double[dpS + 1];
            double[] maxR = new double[dpS + 1];
            double[] hillArr = new double[dpS + 1];
            double[] hBaseArr = new double[dpS + 1];
            double[] foldEnvArr = new double[dpS + 1];
            double[][] bxSt = new double[dpS + 1][2];
            int[] idxSt = new int[dpS + 1];
            stCap[0] = 154.0;
            stCap[dpS] = 154.0;
            double maxActiveR = 0.0;
            double[] rug = new double[4];
            double[] hf = new double[2];
            for (int sk = 1; sk < dpS; sk++) {
                double stT = sk / (double) dpS;
                int idx = Math.max(1, Math.min(n - 1, (int) Math.round(stT * n)));
                idxSt[sk] = idx;
                stCap[sk] = 154.0;
                double corFade = 1.0;
                if (useCorridor) {
                    double wOut = sstep01((ts[idx] - 0.15) / 0.70);
                    double dCorridor;
                    if (wOut <= 0.0) {
                        dCorridor = corridorClearance(st, bxArr[idx], bzArr[idx], inCx, inCz, selfCx, selfCz);
                    } else if (wOut >= 1.0) {
                        dCorridor = corridorClearance(st, bxArr[idx], bzArr[idx], selfCx, selfCz, outCx, outCz);
                    } else {
                        double d0 = corridorClearance(st, bxArr[idx], bzArr[idx], inCx, inCz, selfCx, selfCz);
                        double d1 = corridorClearance(st, bxArr[idx], bzArr[idx], selfCx, selfCz, outCx, outCz);
                        dCorridor = (1.0 - wOut) * d0 + wOut * d1;
                    }
                    if (Double.isFinite(dCorridor) && dCorridor < 1e6) {
                        stCap[sk] = Math.min(154.0, Math.max(0.0, 0.36 * dCorridor));
                        corFade = sstep01((dCorridor - 24.0) / 40.0);
                    }
                }
                double hillW = 1.0 - lwArr[idx];
                hillArr[sk] = hillW;
                if (hillW <= 0.08 || tfArr[idx] <= 0.05 || corFade <= 1e-3) continue;
                double env = sstep01(stT / 0.14) * (1.0 - sstep01((stT - 0.86) / 0.14));
                if (env <= 1e-3) continue;
                double bxW = bxArr[idx], bzW = bzArr[idx];
                bxSt[sk][0] = bxW;
                bxSt[sk][1] = bzW;
                com.wegener.terrain.Relief.heightAndFoldInto(bxW, bzW, hf);
                double hBase = hf[0];
                hBaseArr[sk] = hBase;
                if (hBase <= SEA + 3.0 || Double.isFinite(nearWetLakeLevel(st, bxW, bzW))) continue;
                com.wegener.terrain.Relief.ruggednessInto(bxW, bzW, rug);
                foldEnvArr[sk] = rug[3];
                double span = (rug[3] > 6.0 || rug[1] > 6.0) ? (48.0 + 92.0 * hillW) : (38.0 + 78.0 * hillW);
                double rSk = Math.min(0.45 * stCap[sk], span) * tfArr[idx] * corFade * sstep01((hillW - 0.08) / 0.35) * env;
                maxR[sk] = rSk;
                if (rSk > maxActiveR) maxActiveR = rSk;
            }
            stCap[0] = stCap[1];
            stCap[dpS] = stCap[dpS - 1];
            if (maxActiveR >= 2.0) {
                double[][] uGrid = new double[dpS + 1][dpK];
                double[][] hEff = new double[dpS + 1][dpK];
                double[] hMin = new double[dpS + 1];
                double[][] dp = new double[dpS + 1][dpK];
                int[][] prev = new int[dpS + 1][dpK];
                for (int sk = 0; sk <= dpS; sk++) {
                    java.util.Arrays.fill(dp[sk], 1e18);
                    java.util.Arrays.fill(prev[sk], dpHalfK);
                    if (sk == 0 || sk == dpS || maxR[sk] < 2.0) {
                        hMin[sk] = 0.0;
                        continue;
                    }
                    int idx = idxSt[sk];
                    double rSk = maxR[sk];
                    double bxW = bxSt[sk][0], bzW = bxSt[sk][1];
                    double hBase = hBaseArr[sk], foldEnv = foldEnvArr[sk];
                    double mn = 1e18;
                    for (int dk = 0; dk < dpK; dk++) {
                        double u = ((dk - dpHalfK) / (double) dpHalfK) * rSk;
                        uGrid[sk][dk] = u;
                        double px = bxW + u * nxArr[idx];
                        double pz = bzW + u * nzArr[idx];
                        com.wegener.terrain.Relief.heightAndFoldInto(px, pz, hf);
                        double hCand = hf[0];
                        double foldPen = foldEnv > 6.0 ? 2.20 * hf[1] : 0.0;
                        double coastPen = (hBase > SEA + 3.0 && hCand < SEA + 1.0) ? 300.0 : 0.0;
                        double he = hCand + foldPen + coastPen;
                        hEff[sk][dk] = he;
                        if (he < mn) mn = he;
                    }
                    hMin[sk] = mn < 1e17 ? mn : 0.0;
                }
                dp[0][dpHalfK] = 0.0;
                double dsSeg = Math.max(16.0, Math.hypot(p2x - p0x, p2z - p0z) / dpS);
                for (int sk = 1; sk <= dpS; sk++) {
                    boolean activeS = sk < dpS && maxR[sk] >= 2.0;
                    double wElev = 0.85 + 2.2 * hillArr[sk];
                    for (int dk = 0; dk < dpK; dk++) {
                        if (!activeS && dk != dpHalfK) continue;
                        double uk = uGrid[sk][dk];
                        double elevCost = activeS ? wElev * Math.max(0.0, hEff[sk][dk] - hMin[sk]) : 0.0;
                        double cent = activeS ? 0.0022 * uk * uk / (1.0 + 2.0 * hillArr[sk]) : 0.0;
                        int jLo = Math.max(0, dk - 3), jHi = Math.min(dpK - 1, dk + 3);
                        for (int j = jLo; j <= jHi; j++) {
                            if (dp[sk - 1][j] >= 1e17) continue;
                            double du = uk - uGrid[sk - 1][j];
                            double bend = 0.45 * (du * du) / Math.max(8.0, dsSeg);
                            double cand = dp[sk - 1][j] + dsSeg + bend + elevCost + cent;
                            if (cand < dp[sk][dk]) {
                                dp[sk][dk] = cand;
                                prev[sk][dk] = j;
                            }
                        }
                    }
                }
                double[] uPath = new double[dpS + 1];
                int curK = dpHalfK;
                for (int sk = dpS; sk >= 0; sk--) {
                    uPath[sk] = uGrid[sk][curK];
                    curK = prev[sk][curK];
                }
                double[] uSm = new double[dpS + 1];
                for (int pass = 0; pass < 3; pass++) {
                    uSm[0] = 0.0;
                    uSm[dpS] = 0.0;
                    for (int sk = 1; sk < dpS; sk++) {
                        uSm[sk] = 0.25 * uPath[sk - 1] + 0.50 * uPath[sk] + 0.25 * uPath[sk + 1];
                    }
                    System.arraycopy(uSm, 0, uPath, 0, dpS + 1);
                }
                double[] thArr = new double[n + 1];
                for (int i = 1; i < n; i++) {
                    double fK = ts[i] * dpS;
                    int ks = Math.max(0, Math.min(dpS - 1, (int) fK));
                    double uK = Math.max(0.0, Math.min(1.0, fK - ks));
                    double p0 = uPath[Math.max(0, ks - 1)];
                    double p1 = uPath[ks];
                    double p2 = uPath[ks + 1];
                    double p3 = uPath[Math.min(dpS, ks + 2)];
                    double u2 = uK * uK, u3 = u2 * uK;
                    thArr[i] = 0.5 * ((2.0 * p1)
                            + (-p0 + p2) * uK
                            + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * u2
                            + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * u3);
                }
                double[] thSm = new double[n + 1];
                for (int pass = 0; pass < 2; pass++) {
                    thSm[0] = 0.0;
                    thSm[n] = 0.0;
                    for (int i = 1; i < n; i++) {
                        thSm[i] = 0.25 * thArr[i - 1] + 0.50 * thArr[i] + 0.25 * thArr[i + 1];
                    }
                    System.arraycopy(thSm, 0, thArr, 0, n + 1);
                }
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double fK = t * dpS;
                    int ks = Math.max(0, Math.min(dpS - 1, (int) fK));
                    double uK = Math.max(0.0, Math.min(1.0, fK - ks));
                    double thDelta = thArr[i];
                    double capI = stCap[ks] + (stCap[ks + 1] - stCap[ks]) * uK;
                    if (Math.abs(thDelta) > 1e-9) {
                        double thCap = Math.max(Math.abs(latArr[i]), Math.min(capI, 154.0));
                        double latNew = Math.max(-thCap, Math.min(thCap, latArr[i] + thDelta));
                        double kapB = kapBArr[i];
                        if (kapB != 0.0) {
                            double prod = latNew * kapB;
                            if (prod > 0.45) {
                                double iw = sstep01(t / 0.15) * (1.0 - sstep01((t - 0.85) / 0.15));
                                double softProd = 0.45 + 0.15 * Math.tanh((prod - 0.45) / 0.15);
                                double latLim = softProd / kapB;
                                latNew += (latLim - latNew) * iw;
                            }
                        }
                        latArr[i] = latNew;
                        if (corCapArr[i] < thCap) corCapArr[i] = thCap;
                    }
                }
            }
        }
        double[] lonArr = new double[n + 1];
        double lonMax = 0.0;
        double reachChord = Math.max(64.0, Math.hypot(p2x - p0x, p2z - p0z));
        for (int i = 1; i < n; i++) {
            double t = ts[i];
            double iw = sstep01(t / 0.18) * (1.0 - sstep01((t - 0.82) / 0.18));
            double kinoW = iw * tfArr[i] * sstep01((lwArr[i] - 0.45) / 0.40);
            if (kinoW <= 1e-4) continue;
            double ds = Math.max(1.0, 0.5 * (
                Math.hypot(bxArr[i] - bxArr[i - 1], bzArr[i] - bzArr[i - 1])
                + Math.hypot(bxArr[i + 1] - bxArr[i], bzArr[i + 1] - bzArr[i])));
            double dLatDs = Math.max(-1.6, Math.min(1.6, (latArr[i + 1] - latArr[i - 1]) / (2.0 * ds)));
            double absL = Math.abs(latArr[i]);
            double lonOmega = -0.42 * latArr[i] * dLatDs;
            double lonSkew = 0.24 * (absL * absL) / (absL + 18.0);
            double lonRaw = (lonOmega + lonSkew) * kinoW;
            double lonCorBound = Math.sqrt(Math.max(0.0, corCapArr[i] * corCapArr[i] - latArr[i] * latArr[i]));
            double endCap = lonRaw >= 0.0 ? 0.55 * (1.0 - t) * reachChord : 0.55 * t * reachChord;
            double lonLim = Math.min(Math.min(0.65 * absL + 12.0, lonCorBound), endCap);
            double lon = lonLim > 1e-6 ? lonLim * Math.tanh(lonRaw / lonLim) : 0.0;
            lonArr[i] = lon;
            if (Math.abs(lon) > lonMax) lonMax = Math.abs(lon);
        }
        double lonScale = 1.0;
        double minClr = Math.max(8.0, 2.5 * wq);
        double minClr2 = minClr * minClr;
        // 冲积平原牛轭湖截弯统一仅由本征 Kinoshita 切角积分引擎产出（彻底禁用旧笛卡尔截弯路径）
        boolean cutApplied = false;
        CutoffRaw[] cutoffs = NO_CUTOFF_RAWS;
        {
            int segIdxGap = Math.max(3, (int) Math.ceil((2.4 * minClr) / Math.max(1.0, step)));
            for (int attempt = 0; attempt < 4; attempt++) {
                for (int i = 0; i <= n; i++) {
                    double l = lonArr[i] * lonScale;
                    xs[i] = bxArr[i] + nxArr[i] * latArr[i] + txArr[i] * l;
                    zs[i] = bzArr[i] + nzArr[i] * latArr[i] + tzArr[i] * l;
                }
                if (lonScale <= 0.0 || lonMax <= 1.0) break;
                boolean conflict = false;
                for (int i = 0; i < n - 1 && !conflict; i++) {
                    double ax0 = xs[i], az0 = zs[i], ax1 = xs[i + 1], az1 = zs[i + 1];
                    double sMinX = Math.min(ax0, ax1), sMaxX = Math.max(ax0, ax1);
                    double sMinZ = Math.min(az0, az1), sMaxZ = Math.max(az0, az1);
                    for (int j = i + 2; j < n; j++) {
                        double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                        if (Math.max(bx0, bx1) >= sMinX && Math.min(bx0, bx1) <= sMaxX
                                && Math.max(bz0, bz1) >= sMinZ && Math.min(bz0, bz1) <= sMaxZ
                                && segIntersectParam(ax0, az0, ax1, az1, bx0, bz0, bx1, bz1) != null) {
                            conflict = true;
                            break;
                        }
                    }
                }
                for (int i = 0; i <= n && !conflict; i++) {
                    double px = xs[i], pz = zs[i];
                    for (int j = 0; j < n; j++) {
                        if (j > i - segIdxGap && j < i + segIdxGap) continue;
                        double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                        if (px < Math.min(bx0, bx1) - minClr || px > Math.max(bx0, bx1) + minClr
                                || pz < Math.min(bz0, bz1) - minClr || pz > Math.max(bz0, bz1) + minClr) {
                            continue;
                        }
                        double ex = bx1 - bx0, ez = bz1 - bz0;
                        double l2 = ex * ex + ez * ez;
                        double u = l2 > 0.0 ? Math.max(0.0, Math.min(1.0, ((px - bx0) * ex + (pz - bz0) * ez) / l2)) : 0.0;
                        double dx = bx0 + ex * u - px, dz = bz0 + ez * u - pz;
                        if (dx * dx + dz * dz < minClr2) {
                            conflict = true;
                            break;
                        }
                    }
                }
                if (!conflict) break;
                lonScale = attempt == 2 ? 0.0 : lonScale * 0.5;
            }
            for (int i = 0; i <= n; i++) {
                amax = Math.max(amax, Math.hypot(latArr[i], lonArr[i] * lonScale));
                minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]); minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
            }
        }
        double arcLen = 0;
        for (int i = 1; i < n; i++) {   // 离散有符号曲率（左弯正）与真实弧长
            double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
            double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
            arcLen += l1;
            if (i == n - 1) arcLen += l2;
            kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
        }
        if (n == 1) {
            double sx1 = xs[1] - xs[0], sz1 = zs[1] - zs[0];
            arcLen = Math.sqrt(sx1 * sx1 + sz1 * sz1);
        }
        kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
        // 巨河急弯曲率限幅：前 2 遍有界抑制内部弯幅，后续对内部折线节点做有界光顺，保证 |κ|·W < 0.70（端点 i=0,n 严格锚定不变）
        for (int cPass = 0; cPass < 6 && n >= 3; cPass++) {
            double maxKW = 0.0;
            for (int i = 1; i < n; i++) {
                if (ts[i] < 0.15 || ts[i] > 0.85) continue;
                double wEst = 1.35 * Discharge.halfWidth(qAt(ts[i], q0, q1, q2, jn));
                double kw = Math.abs(kap[i]) * wEst;
                if (kw > maxKW) maxKW = kw;
            }
            if (maxKW <= 0.68) break;
            if (!cutApplied && cPass < 2) {
                double damp = 0.66 / maxKW;
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double iw = sstep01(t / 0.15) * (1.0 - sstep01((t - 0.85) / 0.15));
                    double fScale = 1.0 - (1.0 - damp) * iw;
                    double latBase = (1.0 - t) * latArr[0] + t * latArr[n];
                    double capI = corCapArr[i];
                    if (latBase > capI) latBase = capI;
                    else if (latBase < -capI) latBase = -capI;
                    latArr[i] = latBase + (latArr[i] - latBase) * fScale;
                    lonArr[i] *= fScale;
                    double l = lonArr[i] * lonScale;
                    xs[i] = bxArr[i] + nxArr[i] * latArr[i] + txArr[i] * l;
                    zs[i] = bzArr[i] + nzArr[i] * latArr[i] + tzArr[i] * l;
                }
            } else {
                double alpha = Math.min(0.45, 0.50 * (1.0 - 0.64 / maxKW));
                double[] smX = new double[n + 1], smZ = new double[n + 1];
                smX[0] = xs[0]; smZ[0] = zs[0];
                smX[n] = xs[n]; smZ[n] = zs[n];
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double iw = sstep01(t / 0.15) * (1.0 - sstep01((t - 0.85) / 0.15));
                    double w = alpha * iw;
                    smX[i] = xs[i] + (0.5 * (xs[i - 1] + xs[i + 1]) - xs[i]) * w;
                    smZ[i] = zs[i] + (0.5 * (zs[i - 1] + zs[i + 1]) - zs[i]) * w;
                }
                System.arraycopy(smX, 1, xs, 1, n - 1);
                System.arraycopy(smZ, 1, zs, 1, n - 1);
            }
            minX = Double.MAX_VALUE; maxX = -Double.MAX_VALUE; minZ = Double.MAX_VALUE; maxZ = -Double.MAX_VALUE;
            amax = 0.0;
            for (int i = 0; i <= n; i++) {
                int biRef = cutApplied ? Math.min(bxArr.length - 1, Math.max(0, (int) Math.round(ts[i] * (bxArr.length - 1)))) : i;
                amax = Math.max(amax, Math.hypot(xs[i] - bxArr[biRef], zs[i] - bzArr[biRef]));
                minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
                minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
            }
            arcLen = 0.0;
            for (int i = 1; i < n; i++) {
                double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
                double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                arcLen += l1;
                if (i == n - 1) arcLen += l2;
                kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
            }
            kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
        }
        // 若基础贝塞尔急拐（如 135° D8 折角）在弯幅归零后仍致巨河 |κ|·W > 0.68，对内部节点做有界对称拉普拉斯光顺（端点严格锚定）
        if (n >= 4) {
            double[] tmpX = null, tmpZ = null;
            for (int sPass = 0; sPass < 24; sPass++) {
                double maxIntKW = 0.0;
                for (int i = 1; i < n; i++) {
                    if (ts[i] < 0.15 || ts[i] > 0.85) continue;
                    double wEst = 1.35 * Discharge.halfWidth(qAt(ts[i], q0, q1, q2, jn));
                    double kw = Math.abs(kap[i]) * wEst;
                    if (kw > maxIntKW) maxIntKW = kw;
                }
                if (maxIntKW <= 0.68) break;
                if (tmpX == null) {
                    tmpX = new double[n + 1];
                    tmpZ = new double[n + 1];
                }
                double cwMax = Math.min(0.18, 0.24 * (1.0 - 0.65 / maxIntKW));
                tmpX[0] = xs[0]; tmpZ[0] = zs[0];
                tmpX[n] = xs[n]; tmpZ[n] = zs[n];
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double cw = cwMax * sstep01(t / 0.18) * (1.0 - sstep01((t - 0.82) / 0.18));
                    double cxPt = (1.0 - t) * xs[0] + t * xs[n];
                    double czPt = (1.0 - t) * zs[0] + t * zs[n];
                    tmpX[i] = xs[i] + (cxPt - xs[i]) * cw;
                    tmpZ[i] = zs[i] + (czPt - zs[i]) * cw;
                }
                System.arraycopy(tmpX, 1, xs, 1, n - 1);
                System.arraycopy(tmpZ, 1, zs, 1, n - 1);
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double rw = 0.5 * sstep01(t / 0.08) * (1.0 - sstep01((t - 0.92) / 0.08));
                    double mx = 0.5 * (xs[i - 1] + xs[i + 1]);
                    double mz = 0.5 * (zs[i - 1] + zs[i + 1]);
                    tmpX[i] = xs[i] + (mx - xs[i]) * rw;
                    tmpZ[i] = zs[i] + (mz - zs[i]) * rw;
                }
                System.arraycopy(tmpX, 1, xs, 1, n - 1);
                System.arraycopy(tmpZ, 1, zs, 1, n - 1);
                minX = Double.MAX_VALUE; maxX = -Double.MAX_VALUE; minZ = Double.MAX_VALUE; maxZ = -Double.MAX_VALUE;
                amax = 0.0;
                for (int i = 0; i <= n; i++) {
                    int biRef = cutApplied ? Math.min(bxArr.length - 1, Math.max(0, (int) Math.round(ts[i] * (bxArr.length - 1)))) : i;
                    amax = Math.max(amax, Math.hypot(xs[i] - bxArr[biRef], zs[i] - bzArr[biRef]));
                    minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
                    minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
                }
                arcLen = 0.0;
                for (int i = 1; i < n; i++) {
                    double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
                    double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                    arcLen += l1;
                    if (i == n - 1) arcLen += l2;
                    kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
                }
                kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
            }
        }
        Poly pl = finalizePoly(xs, zs, ts, kap, minX, maxX, minZ, maxZ, amax, lw0, lw1, lw2, arcLen, cutoffs);
        if (st.poly.size() > CACHE_MAX) st.poly.clear();
        st.poly.put(k, pl);
        return pl;
    }

    private static Poly finalizePoly(double[] xs, double[] zs, double[] ts, double[] kap,
                                     double minX, double maxX, double minZ, double maxZ, double amax,
                                     double lw0, double lw1, double lw2, double arcLen, CutoffRaw[] cutoffs) {
        int n = xs.length - 1;
        Poly pl = new Poly();
        pl.xs = xs; pl.zs = zs; pl.ts = ts; pl.kap = kap;
        double[] segLen = new double[n], invSl2 = new double[n];
        for (int i = 0; i < n; i++) {
            double ex = xs[i + 1] - xs[i], ez = zs[i + 1] - zs[i];
            double sl2 = ex * ex + ez * ez;
            segLen[i] = Math.sqrt(sl2);
            invSl2[i] = sl2 > 0.0 ? 1.0 / sl2 : 0.0;
        }
        pl.segLen = segLen;
        pl.invSl2 = invSl2;
        pl.minX = minX; pl.maxX = maxX; pl.minZ = minZ; pl.maxZ = maxZ; pl.amax = amax;
        pl.lw0 = lw0; pl.lw1 = lw1; pl.lw2 = lw2;
        pl.arcLen = Math.max(1.0, arcLen);
        pl.cutoffs = cutoffs != null ? cutoffs : NO_CUTOFF_RAWS;
        int chunks = (n + POLY_CHUNK - 1) / POLY_CHUNK;
        pl.chunks = chunks;
        pl.cMinX = new double[chunks]; pl.cMaxX = new double[chunks];
        pl.cMinZ = new double[chunks]; pl.cMaxZ = new double[chunks];
        for (int g = 0; g < chunks; g++) {
            int i0 = g * POLY_CHUNK, i1 = Math.min(n, i0 + POLY_CHUNK);
            double gMinX = Double.MAX_VALUE, gMaxX = -Double.MAX_VALUE, gMinZ = Double.MAX_VALUE, gMaxZ = -Double.MAX_VALUE;
            for (int i = i0; i <= i1; i++) {
                double xi = xs[i], zi = zs[i];
                if (xi < gMinX) gMinX = xi;
                if (xi > gMaxX) gMaxX = xi;
                if (zi < gMinZ) gMinZ = zi;
                if (zi > gMaxZ) gMaxZ = zi;
            }
            pl.cMinX[g] = gMinX; pl.cMaxX[g] = gMaxX; pl.cMinZ[g] = gMinZ; pl.cMaxZ[g] = gMaxZ;
        }
        return pl;
    }

    /** 0080o 沿段流量：二次/线性插值 + 各并入/分流点（jn = {t, ΔQ, …}）处平滑台阶（守恒扣流可为负，整体非负）。 */
    static double qAt(double t, double q0, double q1, double q2, double[] jn) {
        double q = (1 - t) * (1 - t) * q0 + 2 * t * (1 - t) * q1 + t * t * q2;
        if (jn != null) for (int i = 0; i + 1 < jn.length; i += 2) q += jn[i + 1] * sstep01((t - jn[i]) / JOIN_RAMP + 0.5);
        return Math.max(0.0, q);
    }

    static double jnSum(double[] jn) {
        double s = 0;
        if (jn != null) for (int i = 1; i < jn.length; i += 2) s += jn[i];
        return s;
    }

    static double jnPosSum(double[] jn) {
        double s = 0;
        if (jn != null) for (int i = 1; i < jn.length; i += 2) if (jn[i] > 0.0) s += jn[i];
        return s;
    }

    static final double JOIN_RAMP = 0.08;   // 0080o 并入点流量台阶的过渡长度（段参数）

    /** 工具钩子（水文图按游戏同一几何画河线）：非空时每个候选河段交出 {Poly, wash, {q0,q1,q2,est}, jn}。游戏内恒为 null。 */
    static java.util.function.Consumer<Object[]> pieceSink;

    static final int POLY_CHUNK = 8;

    static final CutoffRaw[] NO_CUTOFF_RAWS = new CutoffRaw[0];

    static final class Poly {
        double[] xs, zs, ts, kap, segLen, invSl2;
        double[] cMinX, cMaxX, cMinZ, cMaxZ;
        int chunks;
        double minX, maxX, minZ, maxZ, amax, lw0, lw1, lw2, arcLen;
        CutoffRaw[] cutoffs = NO_CUTOFF_RAWS;
    }

    static final class CutoffRaw {
        final double[] rawX, rawZ;
        final double orient, t0, t1, tMid, lwMid;
        final double midX, midZ, upX, upZ, upTx, upTz, dnX, dnZ, dnTx, dnTz;
        final double neckMidX, neckMidZ, outNx, outNz, lobeDepth, neckDist, loopArcLen;
        final double minX, maxX, minZ, maxZ;
        final double lv, lvDrop, q, sedFlux, cutoffAge;
        CutoffRaw(double[] rawX, double[] rawZ, double orient, double t0, double t1, double tMid, double lwMid,
                  double midX, double midZ, double upX, double upZ, double upTx, double upTz,
                  double dnX, double dnZ, double dnTx, double dnTz,
                  double neckMidX, double neckMidZ, double outNx, double outNz,
                  double lobeDepth, double neckDist, double loopArcLen,
                  double minX, double maxX, double minZ, double maxZ,
                  double lv, double lvDrop, double q, double sedFlux, double cutoffAge) {
            this.rawX = rawX; this.rawZ = rawZ; this.orient = orient;
            this.t0 = t0; this.t1 = t1; this.tMid = tMid; this.lwMid = lwMid;
            this.midX = midX; this.midZ = midZ;
            this.upX = upX; this.upZ = upZ; this.upTx = upTx; this.upTz = upTz;
            this.dnX = dnX; this.dnZ = dnZ; this.dnTx = dnTx; this.dnTz = dnTz;
            this.neckMidX = neckMidX; this.neckMidZ = neckMidZ; this.outNx = outNx; this.outNz = outNz;
            this.lobeDepth = lobeDepth; this.neckDist = neckDist; this.loopArcLen = loopArcLen;
            this.minX = minX; this.maxX = maxX; this.minZ = minZ; this.maxZ = maxZ;
            this.lv = lv; this.lvDrop = lvDrop; this.q = q; this.sedFlux = sedFlux;
            this.cutoffAge = cutoffAge;
        }
    }

    private static final class SuperReachSlice {
        final int inCx, inCz, outCx, outCz;
        final double p0x, p0z, p1x, p1z, p2x, p2z;
        final double l0, l1, l2, q0, q1, q2;
        final Poly pl;
        SuperReachSlice(int inCx, int inCz, int outCx, int outCz,
                        double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                        double l0, double l1, double l2, double q0, double q1, double q2, Poly pl) {
            this.inCx = inCx; this.inCz = inCz; this.outCx = outCx; this.outCz = outCz;
            this.p0x = p0x; this.p0z = p0z; this.p1x = p1x; this.p1z = p1z; this.p2x = p2x; this.p2z = p2z;
            this.l0 = l0; this.l1 = l1; this.l2 = l2; this.q0 = q0; this.q1 = q1; this.q2 = q2;
            this.pl = pl;
        }
    }

    private static final SuperReachSlice[] NO_SUPER_SLICES = new SuperReachSlice[0];

    private static int[] dominantPlainInflow(State st, int cx, int cz) {
        int dMask = d8InMask(st, cx, cz);
        double bestQ = -1.0;
        int bestUx = 0, bestUz = 0;
        boolean bestClean = false;
        for (int u = 0; u < 8; u++) {
            if ((dMask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            HCell up = cell(st, ux, uz);
            if (up.lake) {
                if (!up.dryLake && isExorheicWetLakeCell(st, ux, uz)) {
                    double qL = flow(st, ux, uz);
                    if (qL >= SUSTAIN_Q && qL > bestQ) {
                        bestQ = qL;
                        bestClean = false;
                    }
                }
                continue;
            }
            if ((up.river || up.wash || up.karst) && up.dir == u) {
                double qIn = Math.max(0.0, up.q);
                if (qIn > bestQ) {
                    bestQ = qIn;
                    bestUx = ux;
                    bestUz = uz;
                    bestClean = up.river && !up.wash && !up.lake && !up.dryLake && !up.karst
                        && !isKarstStaticCandidate(st, ux, uz) && height(st, ux, uz) >= SEA + 1.8;
                }
            }
        }
        return bestClean ? new int[] {bestUx, bestUz} : null;
    }

    private static boolean isPlainSuperNode(State st, int cx, int cz) {
        double hC = height(st, cx, cz);
        if (hC < SEA + 1.8 || hC > 118.0) return false;
        HCell c = cell(st, cx, cz);
        if (!c.river || c.wash || c.lake || c.dryLake || c.karst || c.dir < 0 || c.dir > 7) return false;
        if (planformHalfWidth(c.q) < 4.5 || !Double.isFinite(c.level)) return false;
        double ccx = cellCenter(cx), ccz = cellCenter(cz);
        if (isOpenOceanAt(ccx, ccz) || lowland(ccx, ccz) < 0.68 || marshCellAt(st, cx, cz) != null) return false;
        if (isKarstStaticCandidate(st, cx, cz)) return false;

        int dnx = cx + NEIGHBORS[c.dir][0], dnz = cz + NEIGHBORS[c.dir][1];
        double dnH = height(st, dnx, dnz);
        if (dnH < SEA + 1.8 || dnH > 118.0) return false;
        HCell dn = cell(st, dnx, dnz);
        if (!dn.river || dn.wash || dn.lake || dn.dryLake || dn.karst || dn.dir < 0 || !Double.isFinite(dn.level)) return false;
        if (c.level - dn.level > 3.2 || marshCellAt(st, dnx, dnz) != null || isKarstStaticCandidate(st, dnx, dnz)) return false;

        return dominantPlainInflow(st, cx, cz) != null;
    }

    private static SuperReachSlice resolvePlainSuperSlice(State st, int cx, int cz) {
        if (!isPlainSuperNode(st, cx, cz)) return null;
        final int maxWalk = 24;
        int[][] back = new int[maxWalk + 1][2];
        int bCnt = 0;
        int curX = cx, curZ = cz;
        while (bCnt < maxWalk) {
            int[] up = dominantPlainInflow(st, curX, curZ);
            if (up == null || !isPlainSuperNode(st, up[0], up[1])) break;
            boolean loop = (up[0] == cx && up[1] == cz);
            for (int k = 0; k < bCnt && !loop; k++) {
                if (back[k][0] == up[0] && back[k][1] == up[1]) loop = true;
            }
            if (loop) break;
            curX = up[0]; curZ = up[1];
            back[bCnt][0] = curX; back[bCnt][1] = curZ;
            bCnt++;
        }
        int maxChain = 48;
        int[] chainX = new int[maxChain], chainZ = new int[maxChain];
        int m = 0;
        for (int k = bCnt - 1; k >= 0 && m < maxChain; k--) {
            chainX[m] = back[k][0]; chainZ[m] = back[k][1]; m++;
        }
        chainX[m] = cx; chainZ[m] = cz;
        int selfIdx = m++;
        curX = cx; curZ = cz;
        while (m < maxChain) {
            HCell hc = cell(st, curX, curZ);
            if (hc.dir < 0 || hc.dir > 7) break;
            int nx = curX + NEIGHBORS[hc.dir][0], nz = curZ + NEIGHBORS[hc.dir][1];
            if (!isPlainSuperNode(st, nx, nz)) break;
            int[] dnDom = dominantPlainInflow(st, nx, nz);
            if (dnDom == null || dnDom[0] != curX || dnDom[1] != curZ) break;
            boolean loop = false;
            for (int k = 0; k < m; k++) {
                if (chainX[k] == nx && chainZ[k] == nz) { loop = true; break; }
            }
            if (loop) break;
            chainX[m] = nx; chainZ[m] = nz; m++;
            curX = nx; curZ = nz;
        }
        if (m < 1) return null;

        // 规范划分 1–4 格冲积本征超段（P6 序无关：优先 3–4 格组段以容纳 Leopold–Wolman 8.5–10.5B 完整大曲流，孤立格走 K=1）
        int chunkStart = -1, chunkLen = 0;
        int pos = 0;
        while (pos < m) {
            int rem = m - pos;
            int take = (rem <= 4) ? rem : ((rem <= 6) ? 3 : 4);
            if (selfIdx >= pos && selfIdx < pos + take) {
                chunkStart = pos;
                chunkLen = take;
                break;
            }
            pos += take;
        }
        if (chunkStart < 0 || chunkLen < 1) return null;

        int anchorCx = chainX[chunkStart], anchorCz = chainZ[chunkStart];
        long sKey = key(anchorCx, anchorCz) ^ (chunkLen * 0x9E3779B97F4A7C15L);
        SuperReachSlice[] slices = st.superReaches.get(sKey);
        if (slices == null) {
            int[] subX = new int[chunkLen], subZ = new int[chunkLen];
            System.arraycopy(chainX, chunkStart, subX, 0, chunkLen);
            System.arraycopy(chainZ, chunkStart, subZ, 0, chunkLen);
            SuperReachSlice[] built = buildPlainSuperReach(st, subX, subZ);
            if (st.superReaches.size() > CACHE_MAX) st.superReaches.clear();
            SuperReachSlice[] prev = st.superReaches.putIfAbsent(sKey, built);
            slices = prev != null ? prev : built;
        }
        return slices.length == 0 ? null : slices[selfIdx - chunkStart];
    }

    private static SuperReachSlice[] buildPlainSuperReach(State st, int[] subX, int[] subZ) {
        int K = subX.length;
        int[] upEnd = dominantPlainInflow(st, subX[0], subZ[0]);
        if (upEnd == null) return NO_SUPER_SLICES;
        int upCx = upEnd[0], upCz = upEnd[1];
        HCell lastC = cell(st, subX[K - 1], subZ[K - 1]);
        int dnCx = subX[K - 1] + NEIGHBORS[lastC.dir][0], dnCz = subZ[K - 1] + NEIGHBORS[lastC.dir][1];

        int[] inCxA = new int[K], inCzA = new int[K], outCxA = new int[K], outCzA = new int[K];
        double[] p0xA = new double[K], p0zA = new double[K], p1xA = new double[K], p1zA = new double[K], p2xA = new double[K], p2zA = new double[K];
        double[] l0A = new double[K], l1A = new double[K], l2A = new double[K], q0A = new double[K], q1A = new double[K], q2A = new double[K];
        double[] sfA = new double[K];
        double[] cenX = new double[K], cenZ = new double[K];
        HCell[] hcA = new HCell[K];
        for (int m = 0; m < K; m++) {
            hcA[m] = cell(st, subX[m], subZ[m]);
            double[] sn = snappedCenter(st, subX[m], subZ[m]);
            cenX[m] = sn[0]; cenZ[m] = sn[1];
            sfA[m] = cellSedFlux(subX[m], subZ[m]);
        }
        double[] snUp = snappedCenter(st, upCx, upCz);
        HCell hcUp = cell(st, upCx, upCz);
        double[] snDn = snappedCenter(st, dnCx, dnCz);
        HCell hcDn = cell(st, dnCx, dnCz);
        for (int m = 0; m < K; m++) {
            inCxA[m] = (m == 0) ? upCx : subX[m - 1];
            inCzA[m] = (m == 0) ? upCz : subZ[m - 1];
            outCxA[m] = (m == K - 1) ? dnCx : subX[m + 1];
            outCzA[m] = (m == K - 1) ? dnCz : subZ[m + 1];
            double uxS = (m == 0) ? snUp[0] : cenX[m - 1];
            double uzS = (m == 0) ? snUp[1] : cenZ[m - 1];
            double dxS = (m == K - 1) ? snDn[0] : cenX[m + 1];
            double dzS = (m == K - 1) ? snDn[1] : cenZ[m + 1];
            HCell uCell = (m == 0) ? hcUp : hcA[m - 1];
            HCell dCell = (m == K - 1) ? hcDn : hcA[m + 1];
            p0xA[m] = 0.5 * (uxS + cenX[m]); p0zA[m] = 0.5 * (uzS + cenZ[m]);
            p1xA[m] = cenX[m]; p1zA[m] = cenZ[m];
            p2xA[m] = 0.5 * (cenX[m] + dxS); p2zA[m] = 0.5 * (cenZ[m] + dzS);
            l1A[m] = hcA[m].level;
            l0A[m] = (m == 0)
                ? midLevel(st, uCell.level, hcA[m].level, inCxA[m], inCzA[m], uCell.dir, 0.5 * (hcA[m].q + uCell.q))
                : l2A[m - 1];
            l2A[m] = midLevel(st, hcA[m].level, dCell.level, subX[m], subZ[m], hcA[m].dir, 0.5 * (hcA[m].q + dCell.q));
            q0A[m] = Math.max(0.0, uCell.q);
            q2A[m] = Math.max(0.0, hcA[m].q);
            q1A[m] = 0.5 * (q0A[m] + q2A[m]);
        }

        double maxQ = q2A[K - 1];
        double wq = planformHalfWidth(maxQ);
        // 1. 构造分段二次 Bezier 河谷基线表（nBase = K * 48）与精确边界偏移锚点（保障与邻格 0.000m 零缝隙拼接）
        int segBase = 48;
        int nBase = K * segBase;
        double[] bxB = new double[nBase + 1], bzB = new double[nBase + 1];
        double[] nxB = new double[nBase + 1], nzB = new double[nBase + 1];
        double[] kapB = new double[nBase + 1], lwB = new double[nBase + 1], wB = new double[nBase + 1];
        double[] corCapB = new double[nBase + 1], sBase = new double[nBase + 1];
        double[] lw0A = new double[K], lw1A = new double[K], lw2A = new double[K];
        for (int m = 0; m < K; m++) {
            lw0A[m] = m == 0 ? lowland(p0xA[m], p0zA[m]) : lw2A[m - 1];
            lw1A[m] = lowland(p1xA[m], p1zA[m]);
            lw2A[m] = lowland(p2xA[m], p2zA[m]);
        }
        double dCorStart = Double.POSITIVE_INFINITY, dCorEnd = Double.POSITIVE_INFINITY;
        for (int i = 0; i <= nBase; i++) {
            int m = i == nBase ? K - 1 : i / segBase;
            double tl = i == nBase ? 1.0 : (i - m * segBase) / (double) segBase;
            double a0 = (1.0 - tl) * (1.0 - tl), a1 = 2.0 * tl * (1.0 - tl), a2 = tl * tl;
            double ax = p0xA[m] - 2.0 * p1xA[m] + p2xA[m], az = p0zA[m] - 2.0 * p1zA[m] + p2zA[m];
            double bvx = 2.0 * (p1xA[m] - p0xA[m]), bvz = 2.0 * (p1zA[m] - p0zA[m]);
            double bx = ax * tl * tl + bvx * tl + p0xA[m];
            double bz = az * tl * tl + bvz * tl + p0zA[m];
            double tgx = 2.0 * ax * tl + bvx, tgz = 2.0 * az * tl + bvz;
            double ddx = 2.0 * ax, ddz = 2.0 * az;
            double btl = Math.hypot(tgx, tgz);
            double tlen = btl;
            if (tlen < 1e-9) {
                tgx = p2xA[m] - p0xA[m]; tgz = p2zA[m] - p0zA[m];
                tlen = Math.max(1e-9, Math.hypot(tgx, tgz));
            }
            double tx = tgx / tlen, tz = tgz / tlen;
            bxB[i] = bx; bzB[i] = bz;
            nxB[i] = -tz; nzB[i] = tx;
            kapB[i] = btl > 1.0 ? (tgx * ddz - tgz * ddx) / (btl * btl * btl) : 0.0;
            lwB[i] = a0 * lw0A[m] + a1 * lw1A[m] + a2 * lw2A[m];
            double q = Math.max(0.0, a0 * q0A[m] + a1 * q1A[m] + a2 * q2A[m]);
            wB[i] = planformHalfWidth(q);
            double dCor = corridorClearanceTrunk(st, bx, bz, inCxA[m], inCzA[m], subX[m], subZ[m], outCxA[m], outCzA[m]);
            if (i == 0) dCorStart = corridorClearance(st, bx, bz, inCxA[0], inCzA[0], subX[0], subZ[0]);
            if (i == nBase) dCorEnd = corridorClearance(st, bx, bz, subX[K - 1], subZ[K - 1], outCxA[K - 1], outCzA[K - 1]);
            double corCap = 260.0;
            if (Double.isFinite(dCor) && dCor < 1e6) {
                corCap = Math.min(corCap, Math.max(12.0, 0.45 * dCor));
            }
            corCapB[i] = corCap;
            if (i > 0) sBase[i] = sBase[i - 1] + Math.hypot(bx - bxB[i - 1], bz - bzB[i - 1]);
        }
        double sTotal = sBase[nBase];
        if (sTotal < 64.0) return NO_SUPER_SLICES;
        double latBdry0 = clampMeanderLat(meanderOffset(st, bxB[0], bzB[0], wB[0]) * lwB[0], dCorStart);
        double latBdryN = clampMeanderLat(meanderOffset(st, bxB[nBase], bzB[nBase], wB[nBase]) * lwB[nBase], dCorEnd);

        // 2. Howard–Knutson (1984) / Ikeda–Parker–Sawai (1981) 非均质冲积漫滩曲率驱动河曲演化（IMEX 隐式-显式算子分裂）
        // 真实复现宽幅/波长高度不规则的非周期河曲、非对称胖圆弯道、动态颈缩截弯取直与多代迁移牛轭湖
        double[] lvDropA = new double[K];
        double sumLw = 0.0, sumLvDrop = 0.0;
        for (int m = 0; m < K; m++) {
            lvDropA[m] = Math.max(0.0, l0A[m] - l2A[m]);
            sumLvDrop += lvDropA[m];
            sumLw += (lw0A[m] + lw1A[m] + lw2A[m]) / 3.0;
        }
        double meanLw = sumLw / K;
        double meanLvDrop = sumLvDrop / K;
        double wMean = 0.5 * (wB[0] + wB[nBase]);
        double wScale = Math.min(28.0, wMean <= 18.0 ? wMean : 18.0 + 10.0 * Math.log(1.0 + (wMean - 18.0) / 10.0));
        double bEff = Math.max(16.0, 2.0 * wScale);
        double dsTarget = Math.max(8.0, Math.min(18.0, 0.52 * bEff));
        int maxVerts = Math.min(480, Math.max(180, K * 115));

        double startX = bxB[0] + nxB[0] * latBdry0, startZ = bzB[0] + nzB[0] * latBdry0;
        double endX = bxB[nBase] + nxB[nBase] * latBdryN, endZ = bzB[nBase] + nzB[nBase] * latBdryN;

        // 沿 Bezier 谷底基线铺设多尺度非周期初始沙坝微扰（端点严格锚定 0.000m 零缝隙）
        int initM = Math.max(24, Math.min(maxVerts - 1, (int) Math.round(sTotal / dsTarget)));
        double[] xs = new double[initM + 1], zs = new double[initM + 1];
        xs[0] = startX; zs[0] = startZ;
        xs[initM] = endX; zs[initM] = endZ;
        int bCursor = 0;
        for (int i = 1; i < initM; i++) {
            double u = (double) i / initM;
            double sQ = u * sTotal;
            while (bCursor < nBase - 1 && sBase[bCursor + 1] < sQ) bCursor++;
            double sp = Math.max(1e-9, sBase[bCursor + 1] - sBase[bCursor]);
            double uSeg = Math.max(0.0, Math.min(1.0, (sQ - sBase[bCursor]) / sp));
            double bx = bxB[bCursor] + (bxB[bCursor + 1] - bxB[bCursor]) * uSeg;
            double bz = bzB[bCursor] + (bzB[bCursor + 1] - bzB[bCursor]) * uSeg;
            double nx = nxB[bCursor] + (nxB[bCursor + 1] - nxB[bCursor]) * uSeg;
            double nz = nzB[bCursor] + (nzB[bCursor + 1] - nzB[bCursor]) * uSeg;
            double nl = Math.max(1e-9, Math.hypot(nx, nz));
            nx /= nl; nz /= nl;
            double corHere = corCapB[bCursor] + (corCapB[bCursor + 1] - corCapB[bCursor]) * uSeg;
            double lwHere = lwB[bCursor] + (lwB[bCursor + 1] - lwB[bCursor]) * uSeg;
            double plainW = sstep01((lwHere - 0.56) / 0.16);
            double iw = sstep01(u / 0.05) * (1.0 - sstep01((u - 0.92) / 0.08));
            double initAmp = Math.min(0.28 * corHere, Math.min(34.0, 1.55 * bEff)) * plainW;
            double pert = iw * initAmp * (
                0.55 * gradNoise(st.seed ^ 0xA1101L, bx, bz, 4.8 * bEff)
              + 0.50 * gradNoise(st.seed ^ 0xA1102L, bx, bz, 9.5 * bEff)
              + 0.45 * gradNoise(st.seed ^ 0xA1103L, bx, bz, 20.0 * bEff)
            );
            double latBdry = latBdry0 + (latBdryN - latBdry0) * u;
            double latInit = pert + latBdry * (1.0 - iw);
            double maxInitLat = Math.max(8.0, 0.58 * corHere);
            if (latInit > maxInitLat) latInit = maxInitLat;
            else if (latInit < -maxInitLat) latInit = -maxInitLat;
            xs[i] = bx + nx * latInit;
            zs[i] = bz + nz * latInit;
        }

        // 物理演化时长 τ_target：由冲积低平度、纵比降、流域盆地演化阶段与流段自由度共同决定（零温度硬截断）
        double midBx = bxB[nBase / 2], midBz = bzB[nBase / 2];
        double flatBonus = 1.0 - sstep01((meanLvDrop - 0.30) / 2.20);
        double plainBonus = sstep01((meanLw - 0.68) / 0.22);
        double basinStage = 0.5 + 0.5 * gradNoise(st.seed ^ 0x4E11L, midBx, midBz, 1250.0);
        double kScale = K == 1 ? 0.56 : (K == 2 ? 0.86 : 1.0);
        double tauTarget = kScale * (19.0 + 7.5 * flatBonus + 4.5 * plainBonus + 9.0 * basinStage);
        // 超巨型河道（q >= 45）按真实大宽深比保持宏阔平缓摆幅
        if (maxQ >= 45.0) {
            double giantDamp = 1.0 - 0.35 * sstep01((maxQ - 45.0) / 90.0);
            tauTarget *= giantDamp;
        }

        // Howard–Knutson 经典参数：lagLen = max(26m, 1.55*B) 对应主导弧波长 ~12.8B，天然形成胖圆 Ω 曲流与截弯
        double lagLen = Math.max(26.0, 1.55 * bEff);
        double minLoopL = Math.max(105.0, 11.5 * wScale);
        double maxLoopL = Math.max(660.0, 44.0 * wScale);
        double dBreach = Math.max(22.0, 4.6 * wScale);
        double minNeck = Math.max(18.0, 2.8 * wScale);
        double curDs = sTotal / initM;

        java.util.ArrayList<EvoCutoff> evoCuts = null;
        double[] projOut = new double[7]; // {uProg, lat, corCap, lw, kapBase, nxBase, nzBase}
        double[][] resBuf = new double[2][];
        double tau = 0.0;
        int maxSteps = K == 1 ? 45 : 88;
        int step = 0;

        while (tau < tauTarget && step < maxSteps) {
            int n = xs.length;
            double[] r0 = new double[n];
            double[] eArr = new double[n];
            double[] satArr = new double[n];
            double[] nxA = new double[n], nzA = new double[n];
            double[] dsA = new double[n];
            double[] uProgA = new double[n], latA = new double[n], corA = new double[n], kapBaseA = new double[n];
            double[] bxNA = new double[n], bzNA = new double[n];

            for (int i = 1; i < n - 1; i++) {
                double ax = xs[i] - xs[i - 1], az = zs[i] - zs[i - 1];
                double bx = xs[i + 1] - xs[i], bz = zs[i + 1] - zs[i];
                double cx = xs[i + 1] - xs[i - 1], cz = zs[i + 1] - zs[i - 1];
                double l1 = Math.hypot(ax, az), l2 = Math.hypot(bx, bz), l3 = Math.hypot(cx, cz);
                dsA[i] = 0.5 * (l1 + l2);
                double tl = Math.max(1e-9, l3);
                double tx = cx / tl, tz = cz / tl;
                nxA[i] = tz; nzA[i] = -tx;
                double cross = ax * bz - az * bx;
                double kap = 2.0 * cross / Math.max(1e-6, l1 * l2 * l3);
                double kB = kap * bEff;
                // Hickin–Nanson (1975) / Howard–Knutson (1984) 弯道流分离非线性饱和
                double satF = 1.0 / (1.0 + 0.45 * kB * kB);
                double kSat = kB * satF;
                satArr[i] = satF;

                projectOnSuperBaseline(xs[i], zs[i], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
                double uProg = projOut[0], lat = projOut[1], corHere = projOut[2], lwHere = projOut[3];
                double kapBase = projOut[4], nxBase = projOut[5], nzBase = projOut[6];
                uProgA[i] = uProg; latA[i] = lat; corA[i] = corHere; kapBaseA[i] = kapBase;
                bxNA[i] = nxBase; bzNA[i] = nzBase;

                // 非均质漫滩岸坡抗蚀性 E(x, z)（疏松河漫滩砂 vs 黏性古泥岩透镜体）
                double n1 = gradNoise(st.seed ^ 0xE201L, xs[i], zs[i], Math.max(115.0, 6.2 * bEff));
                double n2 = gradNoise(st.seed ^ 0xE202L, xs[i], zs[i], Math.max(52.0, 2.8 * bEff));
                double eHet = Math.exp(0.70 * n1 + 0.40 * n2);
                // 冲积漫滩边界与基岩谷壁抗蚀性约束（Howard 1992）
                double plainW = sstep01((lwHere - 0.54) / 0.16);
                eHet *= (0.08 + 0.92 * plainW);
                double latAbs = Math.abs(lat);
                if (latAbs > 0.58 * corHere) {
                    double bluff = 1.0 - sstep01((latAbs - 0.58 * corHere) / (0.30 * corHere));
                    eHet *= (0.06 + 0.94 * bluff);
                }
                double innerFold = lat * kapBase;
                if (innerFold > 0.34) {
                    double foldDamp = 1.0 - sstep01((innerFold - 0.34) / 0.24);
                    eHet *= (0.12 + 0.88 * foldDamp);
                }
                // 废弃牛轭湖黏土栓记忆：降低已被淤塞古河道的再侵蚀速率（自然偏转现行河道）
                if (evoCuts != null) {
                    double plugR2 = (2.1 * bEff) * (2.1 * bEff);
                    for (int oc = 0; oc < evoCuts.size(); oc++) {
                        EvoCutoff ec = evoCuts.get(oc);
                        for (int a = 0; a < ec.anchorX.length; a++) {
                            double odx = xs[i] - ec.anchorX[a], odz = zs[i] - ec.anchorZ[a];
                            if (odx * odx + odz * odz < plugR2) {
                                eHet *= 0.28;
                                break;
                            }
                        }
                    }
                }
                eArr[i] = eHet;
                r0[i] = eHet * kSat;
            }

            // 下游指数滞后卷积 R_lag（Howard–Knutson 核心不稳定项 +Γ·R_lag）
            double[] rLagA = new double[n];
            double[] iwA = new double[n];
            double num = r0[Math.min(n - 2, 2)] * 0.85, den = 0.85;
            double maxForce = 0.0;
            double endTaperIn = K == 1 ? 0.11 : 0.075;
            double endTaperOut = K == 1 ? 0.12 : 0.085;
            for (int i = 1; i < n - 1; i++) {
                double decay = Math.exp(-dsA[i] / lagLen);
                num = num * decay + r0[i] * (1.0 - decay);
                den = den * decay + (1.0 - decay);
                double rLag = den > 1e-6 ? (num / den) : r0[i];
                rLagA[i] = rLag;
                double uEnd = (double) i / (n - 1);
                double iw = sstep01(uEnd / endTaperIn) * (1.0 - sstep01((uEnd - (1.0 - endTaperOut)) / endTaperOut));
                iwA[i] = iw;
                double fMag = Math.abs(2.5 * rLag * iw);
                if (fMag > maxForce) maxForce = fMag;
            }

            // 全局统一自适应时间步（零逐点 Eikonal 截断，严格保持 Howard–Knutson 连续偏微分方程）
            double dtMaxMove = 0.85 * curDs / Math.max(0.20, maxForce);
            double dtEff = Math.min(Math.min(0.85 * bEff, dtMaxMove), (tauTarget - tau) * bEff);
            if (dtEff < 1e-6) break;

            double tx0 = nzB[0], tz0 = -nxB[0];
            double txN = nzB[nBase], tzN = -nxB[nBase];
            double[] rhsX = new double[n], rhsZ = new double[n], diffC = new double[n];
            rhsX[0] = startX; rhsZ[0] = startZ;
            rhsX[n - 1] = endX; rhsZ[n - 1] = endZ;
            for (int i = 1; i < n - 1; i++) {
                double move = (2.5 * rLagA[i]) * dtEff * iwA[i];
                double dx = move * nxA[i], dz = move * nzA[i];
                double nxBase = bxNA[i], nzBase = bzNA[i];
                double txBase = nzBase, tzBase = -nxBase;
                double lat = latA[i], corHere = corA[i];
                double latAbs = Math.abs(lat);
                double vLat = dx * nxBase + dz * nzBase;
                double vAlong = dx * txBase + dz * tzBase;
                if (latAbs > 0.66 * corHere && (lat * vLat > 0.0)) {
                    double res = 1.0 - sstep01((latAbs - 0.66 * corHere) / (0.18 * corHere));
                    vLat *= res;
                    vAlong *= (0.35 + 0.65 * res);
                }
                double innerFold = lat * kapBaseA[i];
                if (innerFold > 0.40 && (lat * vLat > 0.0)) {
                    double resF = 1.0 - sstep01((innerFold - 0.40) / 0.14);
                    vLat *= resF;
                }
                // 双向端界纵向防倒卷：禁止超段首尾弯道越界侵入相邻超段格界（根除连续超段边界互穿）
                if (uProgA[i] < 0.12 && vAlong < 0.0) {
                    vAlong *= sstep01((uProgA[i] - 0.02) / 0.10);
                }
                if (uProgA[i] > 0.88 && vAlong > 0.0) {
                    vAlong *= 1.0 - sstep01((uProgA[i] - 0.88) / 0.10);
                }
                double rx = xs[i] + vLat * nxBase + vAlong * txBase;
                double rz = zs[i] + vLat * nzBase + vAlong * tzBase;
                // 严格走廊与端界半空间护栏：保证任何顶点既不越过 corCap 也不跨出首尾正交界平面
                double newLat = lat + vLat;
                double maxLatHard = Math.max(8.0, 0.85 * corHere);
                if (Math.abs(newLat) > maxLatHard) {
                    double pull = Math.signum(newLat) * maxLatHard - newLat;
                    rx += pull * nxBase;
                    rz += pull * nzBase;
                }
                if (uProgA[i] < 0.20) {
                    double fwd0 = (rx - startX) * tx0 + (rz - startZ) * tz0;
                    if (fwd0 < 1.5) {
                        rx += (1.5 - fwd0) * tx0;
                        rz += (1.5 - fwd0) * tz0;
                    }
                }
                if (uProgA[i] > 0.80) {
                    double bwdN = (rx - endX) * txN + (rz - endZ) * tzN;
                    if (bwdN > -1.5) {
                        rx -= (bwdN + 1.5) * txN;
                        rz -= (bwdN + 1.5) * tzN;
                    }
                }
                rhsX[i] = rx;
                rhsZ[i] = rz;
                double diffSat = 0.28 + 0.72 * satArr[i];
                double eDiff = Math.max(0.30, eArr[i]);
                diffC[i] = 1.0 * eDiff * bEff * diffSat * dtEff * iwA[i];
            }

            // IMEX 第 2 步：无条件稳定 O(M) 三对角隐式曲线缩短扩散（|Ω| = 1.0）
            double invDs2 = 1.0 / Math.max(1.0, curDs * curDs);
            double[] nextX = new double[n], nextZ = new double[n];
            solveTridiagCurveDiffusion(rhsX, diffC, invDs2, nextX);
            solveTridiagCurveDiffusion(rhsZ, diffC, invDs2, nextZ);

            double[] meta = resampleSuperCurve(nextX, nextZ, dsTarget, maxVerts, resBuf);
            xs = resBuf[0]; zs = resBuf[1];
            curDs = meta[1];
            tau += dtEff / bEff;
            step++;

            // 动态颈缩截弯取直（Sylvester et al. 2019 实时截弯：每步循环切除所有颈宽 <= dBreach 的环，杜绝自交堆叠）
            if (tau >= 3.5) {
                for (int cutIter = 0; cutIter < 4; cutIter++) {
                    int m = xs.length - 1;
                    double[] cum = new double[m + 1];
                    for (int i = 1; i <= m; i++) cum[i] = cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
                    int iMin = Math.max(4, (int) Math.ceil((K > 1 ? 0.05 : 0.09) * m));
                    int iMax = Math.min(m - 4, (int) Math.floor((K > 1 ? 0.95 : 0.91) * m));
                    int minSpan = Math.max(7, (int) Math.ceil(minLoopL / Math.max(4.0, curDs)));
                    if (iMax - iMin <= minSpan) break;
                    int stride = m > 150 ? 2 : 1;
                    int bestI = -1, bestJ = -1;
                    double bestNeck = Double.POSITIVE_INFINITY;
                    for (int i = iMin; i <= iMax - minSpan; i += stride) {
                        double xi = xs[i], zi = zs[i];
                        for (int j = i + minSpan; j <= iMax; j += stride) {
                            double dx = xs[j] - xi;
                            if (Math.abs(dx) > dBreach) continue;
                            double dz = zs[j] - zi;
                            if (Math.abs(dz) > dBreach) continue;
                            double loopL = cum[j] - cum[i];
                            if (loopL < minLoopL) continue;
                            double nk = Math.hypot(dx, dz);
                            if (nk <= dBreach && nk < bestNeck) {
                                bestNeck = nk; bestI = i; bestJ = j;
                            }
                        }
                    }
                    if (bestI < 0) break;
                    if (stride > 1) {
                        int rI0 = Math.max(iMin, bestI - 1), rI1 = Math.min(iMax - minSpan, bestI + 1);
                        int rJ0 = Math.max(iMin + minSpan, bestJ - 1), rJ1 = Math.min(iMax, bestJ + 1);
                        for (int ii = rI0; ii <= rI1; ii++) {
                            for (int jj = Math.max(ii + minSpan, rJ0); jj <= rJ1; jj++) {
                                double nk = Math.hypot(xs[jj] - xs[ii], zs[jj] - zs[ii]);
                                if (nk < bestNeck && (cum[jj] - cum[ii]) >= minLoopL) {
                                    bestNeck = nk; bestI = ii; bestJ = jj;
                                }
                            }
                        }
                    }
                    int s0 = bestI, s1 = bestJ;
                    while ((Math.hypot(xs[s1] - xs[s0], zs[s1] - zs[s0]) < minNeck
                            || (cum[s1] - cum[s0]) / Math.max(1.0, Math.hypot(xs[s1] - xs[s0], zs[s1] - zs[s0])) > 7.8)
                            && s0 > iMin && s1 < iMax) {
                        s0--; s1++;
                    }
                    double neck = Math.hypot(xs[s1] - xs[s0], zs[s1] - zs[s0]);
                    double loopL = cum[s1] - cum[s0];
                    double ratio = loopL / Math.max(1.0, neck);

                    // 判定是否符合经典单叶牛轭湖形态（不符合的复合自靠环仍照常截弯以保活河道零自交，但不入牛轭湖列表）
                    double[] lobe = evalLoopLobe(xs, zs, s0, s1);
                    int pIn = Math.max(0, s0 - 2), pOut = Math.min(m, s1 + 2);
                    double utx = xs[s0] - xs[pIn], utz = zs[s0] - zs[pIn];
                    double utl = Math.max(1e-9, Math.hypot(utx, utz)); utx /= utl; utz /= utl;
                    double dtx = xs[pOut] - xs[s1], dtz = zs[pOut] - zs[s1];
                    double dtl = Math.max(1e-9, Math.hypot(dtx, dtz)); dtx /= dtl; dtz /= dtl;

                    if (lobe != null && loopL <= maxLoopL && ratio >= 2.95 && ratio <= 9.0
                            && lobe[0] >= Math.max(36.0, 3.6 * wScale) && lobe[1] <= 0.34 * lobe[0]
                            && lobe[0] / Math.max(neck, 2.0 * wScale) >= 0.65
                            && (evoCuts == null || evoCuts.size() < 6)) {
                        int lenRaw = s1 - s0 + 1;
                        double[] rx = new double[lenRaw], rz = new double[lenRaw];
                        System.arraycopy(xs, s0, rx, 0, lenRaw);
                        System.arraycopy(zs, s0, rz, 0, lenRaw);
                        int peakLocal = Math.max(1, Math.min(lenRaw - 2, (int) lobe[2] - s0));
                        if (evoCuts == null) evoCuts = new java.util.ArrayList<>(4);
                        evoCuts.add(new EvoCutoff(
                            rx, rz, tau, loopL, neck, lobe[0], peakLocal,
                            utx, utz, dtx, dtz
                        ));
                    }

                    // 三次 Hermite 平滑桥接截弯取直段并重采样，活河道继续向下一步演化
                    double hdl = 0.34 * neck;
                    double h1x = xs[s0] + hdl * utx, h1z = zs[s0] + hdl * utz;
                    double h2x = xs[s1] - hdl * dtx, h2z = zs[s1] - hdl * dtz;
                    int bm = Math.max(3, Math.min(48, (int) Math.ceil(neck / Math.max(4.0, curDs))));
                    int newN = s0 + bm + (m - s1);
                    double[] nxs = new double[newN + 1], nzs = new double[newN + 1];
                    System.arraycopy(xs, 0, nxs, 0, s0 + 1);
                    System.arraycopy(zs, 0, nzs, 0, s0 + 1);
                    for (int k = 1; k < bm; k++) {
                        double u = (double) k / bm, om = 1.0 - u;
                        nxs[s0 + k] = om * om * om * xs[s0] + 3.0 * om * om * u * h1x + 3.0 * om * u * u * h2x + u * u * u * xs[s1];
                        nzs[s0 + k] = om * om * om * zs[s0] + 3.0 * om * om * u * h1z + 3.0 * om * u * u * h2z + u * u * u * zs[s1];
                    }
                    System.arraycopy(xs, s1, nxs, s0 + bm, m - s1 + 1);
                    System.arraycopy(zs, s1, nzs, s0 + bm, m - s1 + 1);
                    double[] m2 = resampleSuperCurve(nxs, nzs, dsTarget, maxVerts, resBuf);
                    xs = resBuf[0]; zs = resBuf[1];
                    curDs = m2[1];
                }
            }
        }

        // 演化收尾：2 遍温和三对角曲率圆顺（消除最后一步截弯桥接折角，严格锚定两端点）
        for (int pass = 0; pass < 2; pass++) {
            int n = xs.length;
            double[] diffEnd = new double[n];
            double dVal = 0.42 * curDs * curDs;
            for (int i = 1; i < n - 1; i++) diffEnd[i] = dVal;
            double[] sx = new double[n], sz = new double[n];
            double invD2 = 1.0 / Math.max(1.0, curDs * curDs);
            solveTridiagCurveDiffusion(xs, diffEnd, invD2, sx);
            solveTridiagCurveDiffusion(zs, diffEnd, invD2, sz);
            xs = sx; zs = sz;
        }
        xs[0] = startX; zs[0] = startZ;
        xs[xs.length - 1] = endX; zs[zs.length - 1] = endZ;

        // 自交安全复核：若短环偶发贴近，做最多 3 轮附加平滑，仍冲突则回退单格基线
        double minClr = Math.max(8.0, 2.5 * wq);
        double minClr2 = minClr * minClr;
        if (hasSelfConflict(xs, zs, minClr, minClr2)) {
            boolean fixed = false;
            for (int rPass = 0; rPass < 3; rPass++) {
                int n = xs.length;
                double[] diffFix = new double[n];
                double dVal = 1.25 * curDs * curDs;
                for (int i = 1; i < n - 1; i++) diffFix[i] = dVal;
                double[] sx = new double[n], sz = new double[n];
                double invD2 = 1.0 / Math.max(1.0, curDs * curDs);
                solveTridiagCurveDiffusion(xs, diffFix, invD2, sx);
                solveTridiagCurveDiffusion(zs, diffFix, invD2, sz);
                xs = sx; zs = sz;
                if (!hasSelfConflict(xs, zs, minClr, minClr2)) { fixed = true; break; }
            }
            if (!fixed) return NO_SUPER_SLICES;
        }

        // 实点走廊净空复核：检验最终折线实点到邻近异脉/旁支的距离，防止大河摆动侵入邻格汇入支流
        for (int i = 1; i < xs.length - 1; i++) {
            projectOnSuperBaseline(xs[i], zs[i], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
            int cm = Math.min(K - 1, Math.max(0, (int) Math.floor(projOut[0] * K)));
            double dCorPt = corridorClearanceTrunk(st, xs[i], zs[i], inCxA[cm], inCzA[cm], subX[cm], subZ[cm], outCxA[cm], outCzA[cm]);
            if (Double.isFinite(dCorPt) && dCorPt < Math.max(18.0, 1.35 * wq)) {
                return NO_SUPER_SLICES;
            }
        }

        // 重建严格单调推进参数 resTs ∈ [0, 1]（融合基线投影与弧长推进，保障每格边界 m/K 唯一零缝隙切片）
        int finalN = xs.length - 1;
        double[] resTs = new double[finalN + 1];
        double[] cumFinal = new double[finalN + 1];
        for (int i = 1; i <= finalN; i++) {
            cumFinal[i] = cumFinal[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        double totalFinalArc = Math.max(1e-6, cumFinal[finalN]);
        resTs[0] = 0.0;
        resTs[finalN] = 1.0;
        for (int i = 1; i < finalN; i++) {
            projectOnSuperBaseline(xs[i], zs[i], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
            double uMix = 0.72 * projOut[0] + 0.28 * (cumFinal[i] / totalFinalArc);
            double minT = resTs[i - 1] + 1e-6;
            double maxT = 1.0 - (finalN - i) * 1e-6;
            resTs[i] = Math.max(minT, Math.min(maxT, uMix));
        }

        // 3. 对演化全程截弯提取的候选古河曲做地质存续复核（冲积平原平坦度 + 现行河道再侵蚀淘汰 + 真实物理 cutoffAge）
        CutoffRaw[] raws = NO_CUTOFF_RAWS;
        if (evoCuts != null && !evoCuts.isEmpty()) {
            java.util.ArrayList<CutoffRaw> valid = new java.util.ArrayList<>(evoCuts.size());
            double finalTau = Math.max(8.0, tau);
            for (int cIdx = 0; cIdx < evoCuts.size(); cIdx++) {
                EvoCutoff ec = evoCuts.get(cIdx);
                CutoffRaw cr = validateEvolvedCutoff(
                    st, K, ec, finalTau, xs, zs, wq,
                    nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal,
                    l0A, l1A, l2A, q0A, q1A, q2A, sfA, valid, projOut
                );
                if (cr != null) valid.add(cr);
            }
            if (!valid.isEmpty()) {
                valid.sort((a, b) -> Double.compare(a.tMid, b.tMid));
                raws = valid.toArray(NO_CUTOFF_RAWS);
            }
        }

        return sliceSuperPoly(K, xs, zs, resTs, raws,
            inCxA, inCzA, outCxA, outCzA,
            p0xA, p0zA, p1xA, p1zA, p2xA, p2zA,
            l0A, l1A, l2A, q0A, q1A, q2A, lw0A, lw1A, lw2A);
    }

    private static final class EvoCutoff {
        final double[] rawX, rawZ;
        final double[] anchorX, anchorZ;
        final double cutTau, loopArcLen, neckDist, lobeDepth;
        final int peakIdx;
        final double upTx, upTz, dnTx, dnTz;
        EvoCutoff(double[] rawX, double[] rawZ, double cutTau, double loopArcLen, double neckDist,
                  double lobeDepth, int peakIdx, double upTx, double upTz, double dnTx, double dnTz) {
            this.rawX = rawX; this.rawZ = rawZ;
            this.cutTau = cutTau; this.loopArcLen = loopArcLen; this.neckDist = neckDist;
            this.lobeDepth = lobeDepth; this.peakIdx = peakIdx;
            this.upTx = upTx; this.upTz = upTz; this.dnTx = dnTx; this.dnTz = dnTz;
            int n = rawX.length;
            this.anchorX = new double[5]; this.anchorZ = new double[5];
            for (int a = 0; a < 5; a++) {
                int idx = Math.max(0, Math.min(n - 1, (int) Math.round((0.20 + 0.15 * a) * (n - 1))));
                this.anchorX[a] = rawX[idx]; this.anchorZ[a] = rawZ[idx];
            }
        }
    }

    /** O(M) Thomas 三对角求解器：(I - diffC * d²/ds²) u = rhs，两端点 Dirichlet 严格锚定。 */
    private static void solveTridiagCurveDiffusion(double[] rhs, double[] diffCoeff, double invDs2, double[] out) {
        int n = rhs.length;
        out[0] = rhs[0];
        out[n - 1] = rhs[n - 1];
        if (n <= 2) return;
        double[] cPrime = new double[n];
        double[] dPrime = new double[n];
        cPrime[0] = 0.0;
        dPrime[0] = rhs[0];
        for (int i = 1; i < n - 1; i++) {
            double r = diffCoeff[i] * invDs2;
            double a = -r, b = 1.0 + 2.0 * r, c = -r;
            double denom = b - a * cPrime[i - 1];
            cPrime[i] = c / denom;
            dPrime[i] = (rhs[i] - a * dPrime[i - 1]) / denom;
        }
        for (int i = n - 2; i >= 1; i--) {
            out[i] = dPrime[i] - cPrime[i] * out[i + 1];
        }
    }

    /** 等弧长重采样，返回 {totalArcLen, actualDs}，并把新折线写入 out[0]/out[1]。 */
    private static double[] resampleSuperCurve(double[] xs, double[] zs, double dsTarget, int maxVerts, double[][] out) {
        int n = xs.length;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        double total = Math.max(1e-6, cum[n - 1]);
        int m = Math.max(16, Math.min(maxVerts - 1, (int) Math.round(total / dsTarget)));
        double[] nx = new double[m + 1], nz = new double[m + 1];
        nx[0] = xs[0]; nz[0] = zs[0];
        nx[m] = xs[n - 1]; nz[m] = zs[n - 1];
        int j = 0;
        for (int i = 1; i < m; i++) {
            double s = total * i / m;
            while (j < n - 2 && cum[j + 1] < s) j++;
            double span = Math.max(1e-9, cum[j + 1] - cum[j]);
            double u = (s - cum[j]) / span;
            nx[i] = xs[j] + (xs[j + 1] - xs[j]) * u;
            nz[i] = zs[j] + (zs[j + 1] - zs[j]) * u;
        }
        out[0] = nx; out[1] = nz;
        return new double[] {total, total / m};
    }

    /** 将世界点 (px, pz) 快速投影到超级流段 Bezier 谷底基线，输出 {uProg, lat, corCap, lw, kapBase, nxBase, nzBase}。 */
    private static void projectOnSuperBaseline(double px, double pz, int nBase,
                                               double[] bxB, double[] bzB, double[] nxB, double[] nzB,
                                               double[] corCapB, double[] lwB, double[] kapB,
                                               double[] sBase, double sTotal, double[] out) {
        int bestC = 0;
        double bestD2 = Double.POSITIVE_INFINITY;
        for (int b = 0; b <= nBase; b += 4) {
            double dx = px - bxB[b], dz = pz - bzB[b];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; bestC = b; }
        }
        if (nBase % 4 != 0) {
            double dx = px - bxB[nBase], dz = pz - bzB[nBase];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; bestC = nBase; }
        }
        int bLo = Math.max(0, bestC - 4), bHi = Math.min(nBase, bestC + 4);
        int bestB = bestC;
        for (int b = bLo; b <= bHi; b++) {
            double dx = px - bxB[b], dz = pz - bzB[b];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; bestB = b; }
        }
        int segIdx = Math.min(nBase - 1, bestB);
        double bestU = 0.0;
        double bestSegD2 = Double.POSITIVE_INFINITY;
        int sFrom = Math.max(0, bestB - 1), sTo = Math.min(nBase - 1, bestB);
        for (int s = sFrom; s <= sTo; s++) {
            double ax = bxB[s], az = bzB[s];
            double ex = bxB[s + 1] - ax, ez = bzB[s + 1] - az;
            double l2 = ex * ex + ez * ez;
            double u = l2 > 1e-12 ? Math.max(0.0, Math.min(1.0, ((px - ax) * ex + (pz - az) * ez) / l2)) : 0.0;
            double dx = px - (ax + ex * u), dz = pz - (az + ez * u);
            double d2 = dx * dx + dz * dz;
            if (d2 < bestSegD2) { bestSegD2 = d2; segIdx = s; bestU = u; }
        }
        double bx = bxB[segIdx] + (bxB[segIdx + 1] - bxB[segIdx]) * bestU;
        double bz = bzB[segIdx] + (bzB[segIdx + 1] - bzB[segIdx]) * bestU;
        double nx = nxB[segIdx] + (nxB[segIdx + 1] - nxB[segIdx]) * bestU;
        double nz = nzB[segIdx] + (nzB[segIdx + 1] - nzB[segIdx]) * bestU;
        double nl = Math.max(1e-9, Math.hypot(nx, nz));
        nx /= nl; nz /= nl;
        double sQ = sBase[segIdx] + (sBase[segIdx + 1] - sBase[segIdx]) * bestU;
        out[0] = Math.max(0.0, Math.min(1.0, sQ / sTotal));
        out[1] = (px - bx) * nx + (pz - bz) * nz;
        out[2] = corCapB[segIdx] + (corCapB[segIdx + 1] - corCapB[segIdx]) * bestU;
        out[3] = lwB[segIdx] + (lwB[segIdx + 1] - lwB[segIdx]) * bestU;
        out[4] = kapB[segIdx] + (kapB[segIdx + 1] - kapB[segIdx]) * bestU;
        out[5] = nx;
        out[6] = nz;
    }

    /** 复核演化中截断的废弃河曲：检验平坦冲积地貌、现行河道后期再侵蚀存续性及古河道互斥，输出 CutoffRaw。 */
    private static CutoffRaw validateEvolvedCutoff(State st, int K, EvoCutoff ec, double finalTau,
                                                   double[] actX, double[] actZ, double wq,
                                                   int nBase, double[] bxB, double[] bzB, double[] nxB, double[] nzB,
                                                   double[] corCapB, double[] lwB, double[] kapB,
                                                   double[] sBase, double sTotal,
                                                   double[] l0A, double[] l1A, double[] l2A,
                                                   double[] q0A, double[] q1A, double[] q2A, double[] sfA,
                                                   java.util.ArrayList<CutoffRaw> kept, double[] projOut) {
        double[] rawX = ec.rawX, rawZ = ec.rawZ;
        int lenRaw = rawX.length;
        if (lenRaw < 5) return null;

        // 1. 现行活河道后期再侵蚀淘汰：若主河道后续摆动重新吞没该废弃环主体（残留连续净弧不足），视为已被地质抹除
        double minClr = Math.max(12.0, 1.55 * wq);
        double minClr2 = minClr * minClr;
        double curRun = 0.0, maxRun = 0.0;
        int actSegs = actX.length - 1;
        for (int k = 1; k < lenRaw - 1; k++) {
            double rx = rawX[k], rz = rawZ[k];
            boolean clear = true;
            for (int j = 0; j < actSegs; j++) {
                double ax = actX[j], az = actZ[j], bx = actX[j + 1], bz = actZ[j + 1];
                if (rx < Math.min(ax, bx) - minClr || rx > Math.max(ax, bx) + minClr
                        || rz < Math.min(az, bz) - minClr || rz > Math.max(az, bz) + minClr) continue;
                double ex = bx - ax, ez = bz - az;
                double l2 = ex * ex + ez * ez;
                double u = l2 > 1e-12 ? Math.max(0.0, Math.min(1.0, ((rx - ax) * ex + (rz - az) * ez) / l2)) : 0.0;
                double dx = ax + ex * u - rx, dz = az + ez * u - rz;
                if (dx * dx + dz * dz < minClr2) { clear = false; break; }
            }
            if (clear) {
                curRun += Math.hypot(rx - rawX[k - 1], rz - rawZ[k - 1]);
                if (curRun > maxRun) maxRun = curRun;
            } else {
                curRun = 0.0;
            }
        }
        if (maxRun < Math.max(58.0, 8.2 * wq)) return null;

        // 2. 与同一超段已保留的更早/更晚古河曲保持非叠压间距
        double minOxSep2 = Math.pow(Math.max(22.0, 2.0 * wq), 2);
        for (int p = 0; p < kept.size(); p++) {
            CutoffRaw prev = kept.get(p);
            for (int k = 1; k < lenRaw - 1; k += 2) {
                for (int j = 1; j < prev.rawX.length - 1; j += 2) {
                    double dx = rawX[k] - prev.rawX[j], dz = rawZ[k] - prev.rawZ[j];
                    if (dx * dx + dz * dz < minOxSep2) return null;
                }
            }
        }

        // 3. 真冲积平原地貌复核（海拔、起伏 <= 6.5m、低平度 >= 0.68 / 均值 >= 0.725、无海洋/火山）
        double minH = Double.POSITIVE_INFINITY, maxH = Double.NEGATIVE_INFINITY;
        double minLwLoop = 1.0, sumLwLoop = 0.0;
        for (int s = 0; s < 7; s++) {
            int k = (int) Math.round(((lenRaw - 1) * s) / 6.0);
            double px = rawX[k], pz = rawZ[k];
            if (isOpenOceanAt(px, pz) || MacroTerrain.inActiveVolcanoCore(px, pz, 120.0) || MacroTerrain.calderaAt(px, pz) != null) {
                return null;
            }
            double h = MacroTerrain.height(px, pz);
            if (h < SEA + 1.2 || h > 118.0) return null;
            if (h < minH) minH = h;
            if (h > maxH) maxH = h;
            double lwP = lowland(px, pz);
            if (lwP < minLwLoop) minLwLoop = lwP;
            sumLwLoop += lwP;
        }
        double p0x = rawX[0], p0z = rawZ[0], p3x = rawX[lenRaw - 1], p3z = rawZ[lenRaw - 1];
        double neckMidX = 0.5 * (p0x + p3x), neckMidZ = 0.5 * (p0z + p3z);
        double hNeck = MacroTerrain.height(neckMidX, neckMidZ);
        if (hNeck < SEA + 1.2 || hNeck > 118.0) return null;
        minH = Math.min(minH, hNeck);
        maxH = Math.max(maxH, hNeck);
        if (maxH - minH > 6.5) return null;
        double meanLwLoop = sumLwLoop / 7.0;
        if (minLwLoop < 0.68 || meanLwLoop < 0.725) return null;

        // 4. 映射至超段基线参数 t0/t1/tMid 并计算水力属性与真实物理截弯历时 cutoffAge ∈ [0, 1]
        projectOnSuperBaseline(p0x, p0z, nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
        double ts0 = projOut[0];
        projectOnSuperBaseline(p3x, p3z, nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
        double ts1 = projOut[0];
        int peakIdx = ec.peakIdx;
        projectOnSuperBaseline(rawX[peakIdx], rawZ[peakIdx], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
        double tMid = projOut[0];

        double lv0 = evalSuperChainParam(l0A, l1A, l2A, K, ts0);
        double lv1 = evalSuperChainParam(l0A, l1A, l2A, K, ts1);
        double crLvDrop = Math.abs(lv0 - lv1);
        if (crLvDrop > 2.6) return null;
        double crLv = evalSuperChainParam(l0A, l1A, l2A, K, tMid);
        double crQ = evalSuperChainParam(q0A, q1A, q2A, K, tMid);
        int midCell = Math.min(K - 1, Math.max(0, (int) Math.floor(tMid * K)));
        double crSf = sfA[midCell];

        double rMinX = Double.POSITIVE_INFINITY, rMaxX = Double.NEGATIVE_INFINITY;
        double rMinZ = Double.POSITIVE_INFINITY, rMaxZ = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < lenRaw; k++) {
            if (rawX[k] < rMinX) rMinX = rawX[k];
            if (rawX[k] > rMaxX) rMaxX = rawX[k];
            if (rawZ[k] < rMinZ) rMinZ = rawZ[k];
            if (rawZ[k] > rMaxZ) rMaxZ = rawZ[k];
        }
        double outDx = rawX[peakIdx] - neckMidX, outDz = rawZ[peakIdx] - neckMidZ;
        double outDl = Math.max(1e-9, Math.hypot(outDx, outDz));
        double outNx = outDx / outDl, outNz = outDz / outDl;
        int akPrev = Math.max(0, peakIdx - 1), akNext = Math.min(lenRaw - 1, peakIdx + 1);
        double apTx = rawX[akNext] - rawX[akPrev], apTz = rawZ[akNext] - rawZ[akPrev];
        double orient = ((-apTz * outNx + apTx * outNz) >= 0.0) ? 1.0 : -1.0;
        double cutoffAge = Math.max(0.0, Math.min(1.0, (finalTau - ec.cutTau) / finalTau));

        return new CutoffRaw(
            rawX, rawZ, orient, Math.min(ts0, ts1), Math.max(ts0, ts1), tMid, meanLwLoop,
            rawX[peakIdx], rawZ[peakIdx], p0x, p0z, ec.upTx, ec.upTz, p3x, p3z, ec.dnTx, ec.dnTz,
            neckMidX, neckMidZ, outNx, outNz, ec.lobeDepth, ec.neckDist, ec.loopArcLen,
            rMinX, rMaxX, rMinZ, rMaxZ, crLv, crLvDrop, crQ, crSf, cutoffAge
        );
    }

    private static SuperReachSlice[] sliceSuperPoly(int K, double[] xs, double[] zs, double[] ts, CutoffRaw[] raws,
                                                    int[] inCxA, int[] inCzA, int[] outCxA, int[] outCzA,
                                                    double[] p0xA, double[] p0zA, double[] p1xA, double[] p1zA, double[] p2xA, double[] p2zA,
                                                    double[] l0A, double[] l1A, double[] l2A, double[] q0A, double[] q1A, double[] q2A,
                                                    double[] lw0A, double[] lw1A, double[] lw2A) {
        // 先在超级流段边界 t = m / K 处插入精确共享节点，保障邻格片断零缝隙拼接
        int totalN = xs.length - 1;
        java.util.ArrayList<Double> exList = new java.util.ArrayList<>(totalN + K + 2);
        java.util.ArrayList<Double> ezList = new java.util.ArrayList<>(totalN + K + 2);
        java.util.ArrayList<Double> etList = new java.util.ArrayList<>(totalN + K + 2);
        int nextB = 1;
        for (int i = 0; i <= totalN; i++) {
            double ti = ts[i];
            while (nextB < K) {
                double tb = nextB / (double) K;
                if (ti > tb + 1e-9 && i > 0) {
                    double prevT = ts[i - 1];
                    double span = Math.max(1e-12, ti - prevT);
                    double u = Math.max(0.0, Math.min(1.0, (tb - prevT) / span));
                    exList.add(xs[i - 1] + (xs[i] - xs[i - 1]) * u);
                    ezList.add(zs[i - 1] + (zs[i] - zs[i - 1]) * u);
                    etList.add(tb);
                    nextB++;
                } else if (Math.abs(ti - tb) <= 1e-9) {
                    nextB++;
                } else {
                    break;
                }
            }
            exList.add(xs[i]);
            ezList.add(zs[i]);
            etList.add(ti);
        }

        int mPts = exList.size();
        int[] bIdx = new int[K + 1];
        bIdx[0] = 0;
        bIdx[K] = mPts - 1;
        for (int m = 1; m < K; m++) {
            double tb = m / (double) K;
            int bi = bIdx[m - 1] + 1;
            while (bi < mPts - 1 && etList.get(bi) < tb - 1e-9) bi++;
            bIdx[m] = bi;
        }

        @SuppressWarnings("unchecked")
        java.util.ArrayList<CutoffRaw>[] bySlice = new java.util.ArrayList[K];
        if (raws != null) {
            for (CutoffRaw cr : raws) {
                int ownerM = Math.min(K - 1, Math.max(0, (int) Math.floor(cr.tMid * K)));
                if (bySlice[ownerM] == null) bySlice[ownerM] = new java.util.ArrayList<>(2);
                bySlice[ownerM].add(cr);
            }
        }

        SuperReachSlice[] slices = new SuperReachSlice[K];
        for (int m = 0; m < K; m++) {
            int i0 = bIdx[m], i1 = bIdx[m + 1];
            double qCellMax = Math.max(q0A[m], Math.max(q1A[m], q2A[m]));
            double wCell = planformHalfWidth(qCellMax);
            double minStep = Math.max(8.0, Math.min(12.0, 0.75 * wCell));
            double minStep2 = minStep * minStep;
            double tBase = m / (double) K;
            int rawCnt = i1 - i0 + 1;
            int[] keepIdx = new int[rawCnt];
            int kCnt = 0;
            keepIdx[kCnt++] = i0;
            double lastX = exList.get(i0), lastZ = ezList.get(i0);
            for (int idx = i0 + 1; idx < i1; idx++) {
                double vx = exList.get(idx), vz = ezList.get(idx);
                double dx = vx - lastX, dz = vz - lastZ;
                if (dx * dx + dz * dz >= minStep2) {
                    keepIdx[kCnt++] = idx;
                    lastX = vx; lastZ = vz;
                }
            }
            if (kCnt > 1) {
                double ex = exList.get(i1) - lastX, ez = ezList.get(i1) - lastZ;
                if (ex * ex + ez * ez < 0.16 * minStep2) kCnt--;
            }
            keepIdx[kCnt++] = i1;
            int sn = kCnt - 1;
            double[] sx = new double[sn + 1], sz = new double[sn + 1], stArr = new double[sn + 1], skap = new double[sn + 1];
            double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
            double amax = 0.0, arcLen = 0.0;
            for (int k = 0; k <= sn; k++) {
                int src = keepIdx[k];
                double vx = exList.get(src), vz = ezList.get(src);
                double locT = (k == 0) ? 0.0 : (k == sn ? 1.0 : Math.max(0.0, Math.min(1.0, (etList.get(src) - tBase) * K)));
                sx[k] = vx; sz[k] = vz; stArr[k] = locT;
                if (vx < minX) minX = vx; if (vx > maxX) maxX = vx;
                if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz;
                double omt = 1.0 - locT;
                double spX = omt * omt * p0xA[m] + 2.0 * omt * locT * p1xA[m] + locT * locT * p2xA[m];
                double spZ = omt * omt * p0zA[m] + 2.0 * omt * locT * p1zA[m] + locT * locT * p2zA[m];
                amax = Math.max(amax, Math.hypot(vx - spX, vz - spZ));
            }
            for (int k = 1; k < sn; k++) {
                double ex1 = sx[k] - sx[k - 1], ez1 = sz[k] - sz[k - 1], ex2 = sx[k + 1] - sx[k], ez2 = sz[k + 1] - sz[k];
                double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                arcLen += l1;
                if (k == sn - 1) arcLen += l2;
                skap[k] = l1 < 1e-9 || l2 < 1e-9 ? 0.0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
            }
            if (sn == 1) arcLen = Math.hypot(sx[1] - sx[0], sz[1] - sz[0]);
            skap[0] = skap[Math.min(1, sn)];
            skap[sn] = skap[Math.max(0, sn - 1)];

            // 巨河急弯曲率限幅（端点 0/sn 严格锚定，保证 |κ|·W < 0.72；极端 D8 135° 折角仍超限则回退 NO_SUPER_SLICES）
            if (qCellMax >= 45.0 && sn >= 4) {
                double[] tmpX = null, tmpZ = null;
                double wEst = 1.35 * wCell;
                double finalIntKW = 0.0;
                for (int sPass = 0; sPass < 64; sPass++) {
                    double maxIntKW = 0.0;
                    for (int k = 1; k < sn; k++) {
                        if (stArr[k] < 0.14 || stArr[k] > 0.86) continue;
                        double kw = Math.abs(skap[k]) * wEst;
                        if (kw > maxIntKW) maxIntKW = kw;
                    }
                    finalIntKW = maxIntKW;
                    if (maxIntKW <= 0.65) break;
                    if (tmpX == null) { tmpX = new double[sn + 1]; tmpZ = new double[sn + 1]; }
                    double cwMax = Math.min(0.22, 0.28 * (1.0 - 0.60 / maxIntKW));
                    tmpX[0] = sx[0]; tmpZ[0] = sz[0];
                    tmpX[sn] = sx[sn]; tmpZ[sn] = sz[sn];
                    for (int k = 1; k < sn; k++) {
                        double t = stArr[k];
                        double cw = cwMax * sstep01(t / 0.16) * (1.0 - sstep01((t - 0.84) / 0.16));
                        double cxPt = (1.0 - t) * sx[0] + t * sx[sn];
                        double czPt = (1.0 - t) * sz[0] + t * sz[sn];
                        tmpX[k] = sx[k] + (cxPt - sx[k]) * cw;
                        tmpZ[k] = sz[k] + (czPt - sz[k]) * cw;
                    }
                    System.arraycopy(tmpX, 1, sx, 1, sn - 1);
                    System.arraycopy(tmpZ, 1, sz, 1, sn - 1);
                    for (int k = 1; k < sn; k++) {
                        double t = stArr[k];
                        double rw = 0.5 * sstep01(t / 0.08) * (1.0 - sstep01((t - 0.92) / 0.08));
                        double mx = 0.5 * (sx[k - 1] + sx[k + 1]);
                        double mz = 0.5 * (sz[k - 1] + sz[k + 1]);
                        tmpX[k] = sx[k] + (mx - sx[k]) * rw;
                        tmpZ[k] = sz[k] + (mz - sz[k]) * rw;
                    }
                    System.arraycopy(tmpX, 1, sx, 1, sn - 1);
                    System.arraycopy(tmpZ, 1, sz, 1, sn - 1);
                    minX = Double.MAX_VALUE; maxX = -Double.MAX_VALUE; minZ = Double.MAX_VALUE; maxZ = -Double.MAX_VALUE;
                    amax = 0.0; arcLen = 0.0;
                    for (int k = 0; k <= sn; k++) {
                        double vx = sx[k], vz = sz[k], locT = stArr[k], omt = 1.0 - locT;
                        if (vx < minX) minX = vx; if (vx > maxX) maxX = vx;
                        if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz;
                        double spX = omt * omt * p0xA[m] + 2.0 * omt * locT * p1xA[m] + locT * locT * p2xA[m];
                        double spZ = omt * omt * p0zA[m] + 2.0 * omt * locT * p1zA[m] + locT * locT * p2zA[m];
                        amax = Math.max(amax, Math.hypot(vx - spX, vz - spZ));
                    }
                    for (int k = 1; k < sn; k++) {
                        double ex1 = sx[k] - sx[k - 1], ez1 = sz[k] - sz[k - 1], ex2 = sx[k + 1] - sx[k], ez2 = sz[k + 1] - sz[k];
                        double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                        arcLen += l1;
                        if (k == sn - 1) arcLen += l2;
                        skap[k] = l1 < 1e-9 || l2 < 1e-9 ? 0.0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
                    }
                    skap[0] = skap[Math.min(1, sn)];
                    skap[sn] = skap[Math.max(0, sn - 1)];
                }
                if (finalIntKW > 0.65) return NO_SUPER_SLICES;
            }

            CutoffRaw[] sliceCuts = bySlice[m] == null ? NO_CUTOFF_RAWS : bySlice[m].toArray(NO_CUTOFF_RAWS);
            Poly slicePoly = finalizePoly(sx, sz, stArr, skap, minX, maxX, minZ, maxZ, amax, lw0A[m], lw1A[m], lw2A[m], arcLen, sliceCuts);
            slices[m] = new SuperReachSlice(
                inCxA[m], inCzA[m], outCxA[m], outCzA[m],
                p0xA[m], p0zA[m], p1xA[m], p1zA[m], p2xA[m], p2zA[m],
                l0A[m], l1A[m], l2A[m], q0A[m], q1A[m], q2A[m],
                slicePoly
            );
        }
        return slices;
    }

    private static double evalSuperChainParam(double[] a0, double[] a1, double[] a2, int K, double tGlob) {
        double uGlob = Math.max(0.0, Math.min(1.0, tGlob)) * K;
        int m = Math.min(K - 1, Math.max(0, (int) Math.floor(uGlob)));
        double tl = Math.max(0.0, Math.min(1.0, uGlob - m));
        return quadLevel(a0[m], a1[m], a2[m], tl);
    }

    private static boolean hasSelfConflict(double[] xs, double[] zs, double minClr, double minClr2) {
        int n = xs.length - 1;
        for (int i = 0; i < n - 1; i++) {
            double ax0 = xs[i], az0 = zs[i], ax1 = xs[i + 1], az1 = zs[i + 1];
            double sMinX = Math.min(ax0, ax1), sMaxX = Math.max(ax0, ax1);
            double sMinZ = Math.min(az0, az1), sMaxZ = Math.max(az0, az1);
            for (int j = i + 2; j < n; j++) {
                double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                if (Math.max(bx0, bx1) >= sMinX && Math.min(bx0, bx1) <= sMaxX
                        && Math.max(bz0, bz1) >= sMinZ && Math.min(bz0, bz1) <= sMaxZ
                        && segIntersectParam(ax0, az0, ax1, az1, bx0, bz0, bx1, bz1) != null) {
                    return true;
                }
            }
        }
        double[] cum = new double[n + 1];
        for (int i = 1; i <= n; i++) {
            cum[i] = cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        double minArcGap = 2.4 * minClr;
        for (int i = 0; i <= n; i++) {
            double px = xs[i], pz = zs[i];
            for (int j = 0; j < n; j++) {
                double arcDist = j < i ? (cum[i] - cum[j + 1]) : (cum[j] - cum[i]);
                if (arcDist < minArcGap) continue;
                double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                if (px < Math.min(bx0, bx1) - minClr || px > Math.max(bx0, bx1) + minClr
                        || pz < Math.min(bz0, bz1) - minClr || pz > Math.max(bz0, bz1) + minClr) {
                    continue;
                }
                double ex = bx1 - bx0, ez = bz1 - bz0;
                double l2 = ex * ex + ez * ez;
                double u = l2 > 0.0 ? Math.max(0.0, Math.min(1.0, ((px - bx0) * ex + (pz - bz0) * ez) / l2)) : 0.0;
                double dx = bx0 + ex * u - px, dz = bz0 + ez * u - pz;
                if (dx * dx + dz * dz < minClr2) return true;
            }
        }
        return false;
    }

    private static boolean cutoffIntersectsJoin(double[] jn, double t0, double t1) {
        if (jn == null) return false;
        for (int jj = 0; jj < jn.length; jj += 2) {
            if (jn[jj] >= t0 - 0.14 && jn[jj] <= t1 + 0.14) return true;
        }
        return false;
    }

    private static double[] evalLoopLobe(double[] xs, double[] zs, int i, int j) {
        double chx = xs[j] - xs[i], chz = zs[j] - zs[i];
        double chl = Math.hypot(chx, chz);
        if (chl < 2.0) return null;
        double ux = chx / chl, uz = chz / chl;
        double maxPos = 0.0, maxNeg = 0.0;
        int kPos = (i + j) / 2, kNeg = kPos;
        for (int k = i + 1; k < j; k++) {
            double side = (xs[k] - xs[i]) * (-uz) + (zs[k] - zs[i]) * ux;
            if (side > maxPos) { maxPos = side; kPos = k; }
            if (-side > maxNeg) { maxNeg = -side; kNeg = k; }
        }
        boolean posDom = maxPos >= maxNeg;
        return new double[]{posDom ? maxPos : maxNeg, posDom ? maxNeg : maxPos, posDom ? kPos : kNeg};
    }

    private static int closestOnPoly(Poly pl, double wx, double wz, double[] out) {
        double[] xs = pl.xs, zs = pl.zs, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1, bi = 0;
        double bd2 = Double.MAX_VALUE, bu = 0;
        int chunks = pl.chunks;
        if (chunks <= 2) {
            for (int k = 0; k < nSeg; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
                if (d2 < bd2) { bd2 = d2; bi = k; bu = u; }
            }
            out[0] = bd2;
            out[1] = bu;
            return bi;
        }
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        int bestG = 0;
        double bestG2 = Double.MAX_VALUE;
        for (int g = 0; g < chunks; g++) {
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            double g2 = gx * gx + gz * gz;
            if (g2 < bestG2) {
                bestG2 = g2; bestG = g;
                if (g2 == 0.0) break;
            }
        }
        int k0b = bestG * POLY_CHUNK, k1b = Math.min(nSeg, k0b + POLY_CHUNK);
        for (int k = k0b; k < k1b; k++) {
            double ax = xs[k], az = zs[k];
            double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
            double isl2 = invSl2[k];
            double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
            double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
            if (d2 < bd2) { bd2 = d2; bi = k; bu = u; }
        }
        double tol = bd2 * (1.0 + 1e-12) + 1e-12;
        for (int g = 0; g < chunks; g++) {
            if (g == bestG) continue;
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            if (gx * gx + gz * gz > tol) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
                if (d2 < bd2 || (d2 == bd2 && k < bi)) {
                    bd2 = d2; bi = k; bu = u;
                    tol = bd2 * (1.0 + 1e-12) + 1e-12;
                }
            }
        }
        out[0] = bd2;
        out[1] = bu;
        return bi;
    }

    /** 折线上参数 t 处的点（支流并入点、汊道分出点）。 */
    static double[] polyAt(Poly pl, double t) {
        int n = pl.xs.length - 1;
        double f = Math.max(0, Math.min(n, t * n));
        int i = Math.min(n - 1, (int) f);
        double u = f - i;
        return new double[]{pl.xs[i] + (pl.xs[i + 1] - pl.xs[i]) * u, pl.zs[i] + (pl.zs[i + 1] - pl.zs[i]) * u};
    }

    /** 蜿蜒偏移：几层固定格距的值噪声 + 低频域扭曲与间歇包络，打破正弦波感（见 poly）。 */
    static double meanderOffset(State st, double x, double z, double w) {
        double pref = MEANDER_PER_W * w, sum = 0, gs = 0;
        for (int k = 0; k < MW_K.length; k++) {
            double u = Math.log(MW_K[k] / pref);
            double g = Math.exp(-u * u / (2 * 0.6 * 0.6));
            double gEff = g * sstep01((g - 0.02) / 0.06);
            if (gEff <= 0.0) continue;   // 权重在 [0.02, 0.08] 平滑归零再跳过
            double dwX = 0.30 * MW_K[k] * gradNoise(st.seed ^ (0x7B21L + 0x9E37L * k), x, z, 4.0 * MW_K[k]);
            double dwZ = 0.30 * MW_K[k] * gradNoise(st.seed ^ (0x5C43L + 0x9E37L * k), x, z, 4.0 * MW_K[k]);
            sum += gEff * MW_K[k] * gradNoise(st.seed ^ (0x3EA1L + 0x9E37L * k), x + dwX, z + dwZ, 2 * MW_K[k]);
            gs += gEff;
        }
        if (gs < 1e-9) return 0;
        double envN = 0.5 + 0.5 * gradNoise(st.seed ^ 0x4E11L, x, z, 960.0);
        double env = 0.32 + 0.92 * sstep01((envN - 0.16) / 0.68);
        return env * MEANDER_REL * Math.min(1, 0.4 + 0.6 * w / MEANDER_FULL_W) * sum / gs;
    }

    /** 平原系数：1/(1 + 坡度/MEANDER_FLAT)，坡度按平滑面（512 尺度，连续）。 */
    public static double lowland(double x, double z) {
        double gx = MacroClimate.smoothedHeight(x + 256, z) - MacroClimate.smoothedHeight(x - 256, z);
        double gz = MacroClimate.smoothedHeight(x, z + 256) - MacroClimate.smoothedHeight(x, z - 256);
        return Math.max(MEANDER_MTN_MIN, 1.0 / (1.0 + Math.sqrt(gx * gx + gz * gz) * (1.0 / (512.0 * MEANDER_FLAT))));
    }

    static final double[] MW_K = {24, 48, 96, 192, 384, 768};   // 0080n 蜿蜒噪声格距（含巨河 λ768 档）
    static final double MEANDER_PER_W = 12;                // 偏好格距 = 12 × 半宽（≈ 6 × 全宽）
    static final double MEANDER_REL = 5.0;   // 0108 3.5→5.0：实测蜿蜒度中位 1.29、平原 1.35（真实平原曲流 1.5–2+）                 // 摆幅系数（× 格距 × 噪声；值噪声典型幅度 ~0.45 → 实际摆幅 ~0.9 × 格距）。试过 0.5 / 1.2：实测蜿蜒度中位 1.07 / 1.16
    static final double MEANDER_FULL_W = 4;                // 半宽 ≥4 格才用满摆幅
    static final double MEANDER_FLAT = 0.03;               // 坡度 0.03 时摆幅减半
    static final double MEANDER_MTN_MIN = 0.35;            // 0096 山区下限：坡度 0.15 时原只剩 0.17，河成直槽；真实山溪随交错山嘴弯曲（蜿蜒度 1.1–1.3）
    static final double POLY_STEP = 4;                     // 折线点距（格）——最细一层蜿蜒半波长 ~24 格，点距 8 时一个弯只有几个点、折成尖角

    /**
     * 0080l 河边是浅滩还是陡岸（0 陡岸 … 1 浅滩）。用户"不一定都是河岸，有的地方河边是有浅滩的"。
     * 真实曲流：弯道外侧被冲成切岸，内侧淤出边滩/点坝；低平近海河段和部分直段两岸都是缓滩。取以下最大者：
     * <ul>
     * <li>弯道内侧：蜿蜒折线的有符号曲率，强度 = |曲率| × SHOAL_R（半径 ≤ SHOAL_R 记满；0080n 前分小尺度蜿蜒/贝塞尔两项估）；</li>
     * <li>沿河的浅滩斑块（值噪声，λ=SHOAL_WL，约 1/4–1/3 的河段两岸都是滩）；</li>
     * <li>低平近海河段（水面 < 海平面 + 3）：0.8。</li>
     * </ul>
     * @param side 本点在河道哪一侧（左正）
     */
    static double shoalFactor(State st, double side, double kap, double ptx, double ptz, double lv) {
        double bend = Math.min(1.0, Math.abs(kap) * SHOAL_R);
        double s = (side * kap > 0) ? bend : 0.0;                            // 弯道内侧凸岸堆积（0080n：按蜿蜒折线的真实曲率）
        double cutSuppress = (side * kap < 0) ? (1.0 - 0.85 * bend) : 1.0;   // 凹岸深槽侵蚀，压制边滩斑块
        long bankSalt = (side >= 0) ? 0x5A0AL : 0x5A0BL;                     // 左右两岸独立噪声盐，避免双岸对称出滩
        double n = 0.5 + 0.5 * valueNoise(st.seed ^ bankSalt, ptx, ptz, SHOAL_WL);
        s = Math.max(s, cutSuppress * sstep01((n - 0.58) / 0.22));           // 浅滩斑块
        if (lv < SEA + 2.5) {
            s = Math.max(s, cutSuppress * 0.65 * sstep01((SEA + 2.5 - lv) / 2.2));   // 仅近海低平处缓增，免中游全线强行铺滩
        }
        return s;
    }

    static double sstep01(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    static double rampC1(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        final double a = 0.15, m = 1.0 / (1.0 - a);
        if (t < a) return 0.5 * m / a * t * t;
        if (t <= 1.0 - a) return 0.5 * m * a + m * (t - a);
        double r = 1.0 - t;
        return 1.0 - 0.5 * m / a * r * r;
    }

    static final double ARID_P0 = 0.22, ARID_P1 = 0.40;   // 0080m：降水 ≤0.22 全干、≥0.40 全湿
    static final double SHOAL_R = 150, SHOAL_WL = 140, BEACH_W = 4, BEACH_WQ = 0.6;   // 0108 点坝滩宽 (BEACH_W + 0.6·半宽)·浅滩度   // 0080l：满滩的弯道半径 / 浅滩斑块尺度 / 滩宽（×shoal）

    private static double h1(double[] box, double x, double z) {
        if (box[0] == Double.NEGATIVE_INFINITY) box[0] = MacroClimate.smoothedHeight(x, z);
        else if (Double.isNaN(box[0])) box[0] = preHydroHeight(x, z);
        return box[0];
    }

    /** 0080n 近海河面压向海平面（连续映射：(63,64] → 63，(64,65] → 63..65）。方块世界里水位 63.0x 的河面要占满 y63 一格，
     *  比海面（y62）高一格——河口处这一格河水挨着海，装饰阶段给海列加盖、水漫过盖子 → 悬空水（0080n 实测 9 列，蜿蜒河道过海岸线
     *  的位置与水位沿程插值到 63 的位置不再重合）。压平后最后一段与海齐平，一格落差挪到上游成普通跌水坎。 */
    public static double seaSnap(double l) {
        return l > SEA && l < SEA + 2 ? SEA + 2 * Math.max(0, l - SEA - 1) : l;
    }

    static double seaSnapFor(double l, double seaFloor) {
        return seaFloor < SEA - 0.5 ? l : seaSnap(l);
    }

    /** 0130 统一刻槽阶段的河槽钩子（河流谷形与河床现已在 finalHeight 阶段给 A3/小湖使用，此处透传）。 */
    public static double carveChannel(double x, double z, double h) {
        return h;
    }


    /**
     * 0080m 三角洲汊道：大河（q ≥ DELTA_Q）入海段在段中点分出左右两条汊道，各偏 DELTA_ANG 弧度、同样向海展宽、水位落到海平面。
     * 用户"河流的入海口应该变宽，而且可能形成三角洲"。三角洲平原由 W4 沉积层堆出（略高于海面），
     * 这里只在大河建设型平缓河口（q >= 28，无悬崖/低波浪溺谷/非峡湾）派生 1–2 条主分流弯曲汊道（taper 6），
     * 巨型大河（q >= 65）在较长主汊上再分出 1–2 条次级子汊。每条汊道须严格通过无悬崖、入开阔海、无回爬及零交叉校验。
     */
    private record DeltaCand(double sx, double sz, double mx, double mz, double ex, double ez,
                             int outCx, int outCz, double ls, Poly poly, double seaLen, double cosTheta) {}

    /**
     * 0080m / 沿程流量守恒版 三角洲分汊：收紧为高产沙巨河（qMouth >= DELTA_Q=40、sedFlux >= 20、低波浪/弱潮汐河口）才分汊，
     * 绝大多数河流保持干净单口入海；分汊按入海比降与顺直度 w_i ∝ L_i^(-1/2)·max(0.35, cosθ_i) 物理分水（严格 ΣQ_i = Q_分汊），
     * 主干在 tApex、主汊在 tSub 均以对称平滑负台阶扣除实发子汊流量并压低主干喇叭口。
     */
    private static void addCurvedDeltaBranches(State st, java.util.List<Piece> list, int mIdx,
                                               double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                               double l0, double l1, double l2, double q0, double q1, double qOut,
                                               double est, boolean wash, HCell c, double[] jn) {
        Piece mainPc = (mIdx >= 0 && mIdx < list.size()) ? list.get(mIdx) : null;
        if (DELTA_BRANCHES_OFF || wash || est != EST_SEA || mainPc == null || mainPc.offshore) return;
        if (Double.isNaN(mainPc.tMouth) || mainPc.mouth == null) return;
        double qMouth = Math.max(0.0, qAt(mainPc.tMouth, q0, q1, qOut, jn));
        if (qMouth < DELTA_Q || mainPc.sedFlux < 20.0) return;

        double[] mo = mainPc.mouth;
        double waveE = com.wegener.erosion.CoastalDynamics.mouthWaveEnergy(mo[0], mo[1], mo[2], mo[3]);
        if (waveE >= 0.62) return;
        double sedNorm = sstep01((mainPc.sedFlux - 12.0) / 83.0);
        double estuaryW = sstep01((waveE - 0.32) / 0.40) * (1.0 - 0.65 * sedNorm);
        if (estuaryW >= 0.38) return;

        double hMo = preHydroHeight(mo[0], mo[1]);
        if (hMo > WET_SEA) return;
        double fj = computeFjord(mainPc, mo[0], mo[1], SEA, hMo, false);
        if (fj >= 0.25) return;
        if (mainPc.seaCliffW >= 0.20) return;

        Poly parentPl = mainPc.pl;
        double[] apexCands = {
            Math.max(0.06, mainPc.tMouth - 0.24),
            Math.max(0.06, mainPc.tMouth - 0.16),
            Math.max(0.06, mainPc.tMouth - 0.10)
        };
        double tApex = Double.NaN;
        double[] sp = null;
        for (double tc : apexCands) {
            double[] candSp = polyAt(parentPl, tc);
            double[] rCand = unwarp(st, candSp[0], candSp[1]);
            double hCand = preHydroHeight(rCand[0], rCand[1]);
            if (hCand >= SEA - 0.5 && hCand < SEA + 5.5) {
                tApex = tc;
                sp = candSp;
                break;
            }
        }
        if (sp == null) return;

        double qFork = Math.max(0.0, qAt(tApex, q0, q1, qOut, jn));
        if (qFork < 20.0) return;

        double ls = quadLevel(l0, l1, l2, tApex);
        if (Double.isNaN(ls)) ls = SEA + 0.5;
        double[] mp = polyAt(parentPl, mainPc.tMouth);
        double vx = mp[0] - sp[0], vz = mp[1] - sp[1];
        double vl = Math.hypot(vx, vz);
        if (vl < 25.0) {
            vx = parentPl.xs[parentPl.xs.length - 1] - sp[0];
            vz = parentPl.zs[parentPl.zs.length - 1] - sp[1];
            vl = Math.hypot(vx, vz);
        }
        if (vl < 1e-6) return;
        double ux = vx / vl, uz = vz / vl;
        double baseLen = Math.max(145.0, Math.min(280.0, Math.max(vl * 1.1, Math.hypot(p2x - sp[0], p2z - sp[1]) * 0.95)));

        java.util.List<DeltaCand> candPrims = new java.util.ArrayList<>(2);
        java.util.List<Poly> extraBlocked = new java.util.ArrayList<>(4);
        double qEstPrim = qFork * 0.28;
        for (int sgn = -1; sgn <= 1; sgn += 2) {
            DeltaCand cand = findDeltaBranchCandidate(st, list, extraBlocked, mainPc, parentPl, tApex,
                sp[0], sp[1], ls, ux, uz, baseLen, sgn, qEstPrim, c, true);
            if (cand != null) {
                candPrims.add(cand);
                extraBlocked.add(cand.poly());
            }
        }
        if (candPrims.isEmpty()) return;

        double mainRemLen = Math.max(20.0, parentPl.arcLen * Math.max(0.05, mainPc.tMouth - tApex));
        double wMain = Math.pow(mainRemLen, -0.5);
        double wSum = wMain;
        double[] wP = new double[candPrims.size()];
        for (int i = 0; i < candPrims.size(); i++) {
            DeltaCand cp = candPrims.get(i);
            wP[i] = Math.pow(Math.max(20.0, cp.seaLen()), -0.5) * Math.max(0.35, cp.cosTheta());
            wSum += wP[i];
        }
        double[] qPrim = new double[candPrims.size()];
        double qDeductMain = 0.0;
        for (int i = 0; i < candPrims.size(); i++) {
            qPrim[i] = qFork * (wP[i] / wSum);
            qDeductMain += qPrim[i];
        }

        int subCount = 0;
        for (int pi = 0; pi < candPrims.size(); pi++) {
            DeltaCand cp = candPrims.get(pi);
            double qPi = qPrim[pi];
            double[] primJn = null;
            if (qMouth >= 80.0 && subCount < 2 && cp.poly().arcLen >= 145.0 && qPi >= 14.0) {
                double tSub = 0.42;
                double[] subP = polyAt(cp.poly(), tSub);
                double[] rSub = unwarp(st, subP[0], subP[1]);
                double hSub = preHydroHeight(rSub[0], rSub[1]);
                if (hSub >= SEA - 0.5 && hSub < SEA + 4.5) {
                    double[] subNext = polyAt(cp.poly(), Math.min(1.0, tSub + 0.05));
                    double svx = subNext[0] - subP[0], svz = subNext[1] - subP[1];
                    double svl = Math.hypot(svx, svz);
                    if (svl >= 1e-6) {
                        double crossSide = ux * svz - uz * svx;
                        int subSgn = crossSide >= 0 ? 1 : -1;
                        double subLs = quadLevel(cp.ls(), 0.5 * (cp.ls() + SEA), SEA, tSub);
                        DeltaCand subCand = findDeltaBranchCandidate(st, list, extraBlocked, mainPc, cp.poly(), tSub,
                            subP[0], subP[1], subLs, svx / svl, svz / svl,
                            Math.max(115.0, cp.poly().arcLen * 0.68), subSgn, qPi * 0.35, c, false);
                        if (subCand != null) {
                            double primRemLen = Math.max(20.0, Math.max(cp.seaLen(), cp.poly().arcLen) * (1.0 - tSub));
                            double wPrimRem = Math.pow(primRemLen, -0.5);
                            double wSub = Math.pow(Math.max(20.0, subCand.seaLen()), -0.5) * Math.max(0.35, subCand.cosTheta());
                            double qSub = qPi * (wSub / (wPrimRem + wSub));
                            primJn = new double[]{tSub, -qSub};
                            extraBlocked.add(subCand.poly());
                            addPiece(st, mainPc.ownerCx, mainPc.ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, subCand.outCx(), subCand.outCz(),
                                list, subCand.sx(), subCand.sz(), subCand.mx(), subCand.mz(), subCand.ex(), subCand.ez(),
                                subCand.ls(), 0.5 * (subCand.ls() + SEA), SEA, qSub, qSub, qSub,
                                false, c, EST_SEA * 0.35, 6, null, false, false, false, false, false, false, true, subCand.poly());
                            subCount++;
                        }
                    }
                }
            }
            addPiece(st, mainPc.ownerCx, mainPc.ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, cp.outCx(), cp.outCz(),
                list, cp.sx(), cp.sz(), cp.mx(), cp.mz(), cp.ex(), cp.ez(),
                cp.ls(), 0.5 * (cp.ls() + SEA), SEA, qPi, qPi, qPi,
                false, c, EST_SEA * 0.35, 6, primJn, false, false, false, false, false, false, true, cp.poly());
        }

        double[] updatedJn;
        if (jn == null || jn.length == 0) {
            updatedJn = new double[]{tApex, -qDeductMain};
        } else {
            updatedJn = new double[jn.length + 2];
            System.arraycopy(jn, 0, updatedJn, 0, jn.length);
            updatedJn[jn.length] = tApex;
            updatedJn[jn.length + 1] = -qDeductMain;
        }
        Piece rebuiltMain = new Piece(st, mainPc.ownerCx, mainPc.ownerCz, mainPc.inCx, mainPc.inCz, mainPc.outCx, mainPc.outCz,
            mainPc.p0x, mainPc.p0z, mainPc.p1x, mainPc.p1z, mainPc.p2x, mainPc.p2z,
            mainPc.l0, mainPc.l1, mainPc.l2, mainPc.q0, mainPc.q1, mainPc.q2,
            mainPc.wash, mainPc.c, mainPc.est, mainPc.taper, updatedJn, false, mainPc.isHead, mainPc.losingEnd, false,
            mainPc.headTaperWidth, mainPc.washTermEnd, true, mainPc.pl);
        list.set(mIdx, rebuiltMain);
    }

    private static DeltaCand findDeltaBranchCandidate(State st, java.util.List<Piece> list, java.util.List<Poly> extraBlocked,
                                                      Piece mainPc, Poly forkParentPl, double forkParentT, double sx, double sz, double ls,
                                                      double ux, double uz, double baseLen, int sgn, double qApprox, HCell c, boolean primary) {
        double[] fTan = polyTangentAt(forkParentPl, forkParentT);
        double bx = (fTan != null && Math.hypot(fTan[0], fTan[1]) > 1e-6) ? fTan[0] : ux;
        double bz = (fTan != null && Math.hypot(fTan[0], fTan[1]) > 1e-6) ? fTan[1] : uz;
        final double[] angs = primary ? new double[]{0.38, 0.52, 0.26, 0.65} : new double[]{0.34, 0.48, 0.24};
        final double[] scales = {1.0, 1.28, 1.60, 1.95};
        final double[] bows = {0.14, 0.08, 0.04};
        for (double ang : angs) {
            double a = sgn * ang;
            double ca = Math.cos(a), sa = Math.sin(a);
            double dx = bx * ca - bz * sa, dz = bx * sa + bz * ca;
            double px = -dz, pz = dx;
            for (double f : scales) {
                double dist = baseLen * f;
                double ex = sx + dx * dist, ez = sz + dz * dist;
                double[] rEndPre = unwarp(st, ex, ez);
                if (MacroTerrain.height(rEndPre[0], rEndPre[1]) >= SEA - 1.5 || !isOpenOceanAt(rEndPre[0], rEndPre[1])) {
                    continue;
                }
                int outCx = cellX(ex), outCz = cellZ(ez);
                for (double bow : bows) {
                    double mx = 0.5 * (sx + ex) + px * (sgn * bow * dist);
                    double mz = 0.5 * (sz + ez) + pz * (sgn * bow * dist);
                    Poly cand = poly(st, sx, sz, mx, mz, ex, ez, qApprox, qApprox, qApprox, EST_SEA * 0.35, false, c.q, 6, null,
                        mainPc.ownerCx, mainPc.ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
                    if (!isValidDeltaPoly(st, cand, list, extraBlocked, mainPc, forkParentPl)) continue;
                    double seaLen = deltaSeaEntryLength(st, cand);
                    double cdx = ex - sx, cdz = ez - sz;
                    double cl = Math.max(1e-6, Math.hypot(cdx, cdz));
                    double cosTheta = (bx * cdx + bz * cdz) / cl;
                    return new DeltaCand(sx, sz, mx, mz, ex, ez, outCx, outCz, ls, cand, seaLen, cosTheta);
                }
            }
        }
        return null;
    }

    private static double deltaSeaEntryLength(State st, Poly cand) {
        double len = 0.0;
        for (int i = 1; i < cand.xs.length; i++) {
            len += Math.hypot(cand.xs[i] - cand.xs[i - 1], cand.zs[i] - cand.zs[i - 1]);
            double[] r = unwarp(st, cand.xs[i], cand.zs[i]);
            if (MacroTerrain.height(r[0], r[1]) < SEA - 1.5 && isOpenOceanAt(r[0], r[1])) {
                return Math.max(20.0, len);
            }
        }
        return Math.max(20.0, cand.arcLen);
    }

    private static boolean isValidDeltaPoly(State st, Poly cand, java.util.List<Piece> list, java.util.List<Poly> extraBlocked,
                                            Piece mainPc, Poly forkParentPl) {
        int n = cand.xs.length;
        if (n < 4) return false;
        double[] rEnd = unwarp(st, cand.xs[n - 1], cand.zs[n - 1]);
        if (MacroTerrain.height(rEnd[0], rEnd[1]) >= SEA - 1.5 || !isOpenOceanAt(rEnd[0], rEnd[1])) return false;
        boolean seenSea = false, seenLandAfterSea = false;
        for (int i = 0; i < n; i++) {
            double[] r = unwarp(st, cand.xs[i], cand.zs[i]);
            double h = preHydroHeight(r[0], r[1]);
            if (h >= SEA + 5.0) return false;
            boolean seaPt = h < SEA - 1.5 && isOpenOceanAt(r[0], r[1]);
            if (!seenSea && seaPt) seenSea = true;
            else if (seenSea && !seenLandAfterSea && h >= 64.5) seenLandAfterSea = true;
            else if (seenLandAfterSea && seaPt) return false;
        }
        if (!seenSea) return false;
        double minMouthSep = Double.POSITIVE_INFINITY;
        for (int i = n / 2; i < n; i++) {
            double[] d = closestOnPolyVec(mainPc.pl, cand.xs[i], cand.zs[i]);
            if (d[0] < minMouthSep) minMouthSep = d[0];
        }
        if (minMouthSep < 22.0) return false;
        for (Piece other : list) {
            if (deltaCrossesPoly(cand, other.pl, other.pl == forkParentPl)) return false;
        }
        for (Poly ep : extraBlocked) {
            if (deltaCrossesPoly(cand, ep, ep == forkParentPl)) return false;
        }
        if (mainPc.pl != forkParentPl && deltaCrossesPoly(cand, mainPc.pl, false)) return false;
        int ncx0 = cellX(cand.minX) - 1, ncx1 = cellX(cand.maxX) + 1;
        int ncz0 = cellZ(cand.minZ) - 1, ncz1 = cellZ(cand.maxZ) + 1;
        for (int ncz = ncz0; ncz <= ncz1; ncz++) {
            for (int ncx = ncx0; ncx <= ncx1; ncx++) {
                if (ncx == mainPc.ownerCx && ncz == mainPc.ownerCz) continue;
                Piece[] nbPcs = st.cellPieces.get(key(ncx, ncz));
                if (nbPcs == null) nbPcs = buildCellPieces(st, ncx, ncz, false);
                for (Piece nb : nbPcs) {
                    if (nb.taper == 6 || nb.pl == null) continue;
                    if (cand.maxX < nb.pl.minX || cand.minX > nb.pl.maxX || cand.maxZ < nb.pl.minZ || cand.minZ > nb.pl.maxZ) continue;
                    if (deltaCrossesPoly(cand, nb.pl, false)) return false;
                }
            }
        }
        return true;
    }

    private static boolean deltaCrossesPoly(Poly branch, Poly other, boolean sharesForkStart) {
        double[] bx = branch.xs, bz = branch.zs;
        double[] tx = other.xs, tz = other.zs;
        for (int j = 0; j < bx.length - 1; j++) {
            for (int i = 0; i < tx.length - 1; i++) {
                double[] uv = segIntersectParam(bx[j], bz[j], bx[j + 1], bz[j + 1], tx[i], tz[i], tx[i + 1], tz[i + 1]);
                if (uv != null) {
                    double hx = bx[j] + (bx[j + 1] - bx[j]) * uv[0];
                    double hz = bz[j] + (bz[j + 1] - bz[j]) * uv[0];
                    if ((j == 0 && Math.hypot(hx - bx[0], hz - bz[0]) <= 3.0)
                            || (i == 0 && Math.hypot(hx - tx[0], hz - tz[0]) <= 3.0)) continue;
                    return true;
                }
            }
        }
        return false;
    }

    public static final double DELTA_Q_PUBLIC = 40;               // 给 W4 沉积层用（= DELTA_Q）
    static final double EST_SEA = 2.0, EST_LAKE = 1.0;            // 0080m：入海段到河口宽基线 / 入湖段倍率
    static final boolean DELTA_BRANCHES_OFF = false;
    static final int MOUTH_STRIDE = 6;                // 0080w 入海点粗扫步长（折线点）
    static final double DELTA_Q = 40, DELTA_ANG = 0.5, DELTA_QF = 0.4;   // 仅高产沙巨河口（Q>=40, sedFlux>=20）分汊

    /** 把候选按 norm 升序插入完整重叠加链（不再固定 TOP_K=4 驱逐 norm <= 1 的相交河段，消除多河汇聚处硬裁断）。 */
    private static Channel insertTopK(Channel best, Channel cand) {
        if (best == null) return cand;
        if (cand.norm < best.norm) {
            cand.second = best;
            return cand;
        }
        Channel p = best;
        while (p.second != null && p.second.norm <= cand.norm) p = p.second;
        cand.second = p.second;
        p.second = cand;
        return best;
    }

    /** 完整重叠加链剪枝上界恒为 1.000001（所有 norm <= 1 的河谷均完整参与雕刻与护岸）。 */
    private static double kthNorm(Channel best) {
        return 1.000001;
    }

    /** 远距离平滑谷中线参数 tv（vd > 48 时经 Boltzmann 9 采样软平均，消除高弯折角处 tv 从 ~0.9 突跳至 ~0.0）。 */
    private static double smoothQuadParam(double px, double pz, double p0x, double p0z,
                                          double p1x, double p1z, double p2x, double p2z,
                                          double vd, double tvHard) {
        if (vd <= 48.0) return tvHard;
        double blend = sstep01((vd - 48.0) / 48.0);
        double sig = Math.max(24.0, 0.25 * vd);
        double inv2s2 = 1.0 / (2.0 * sig * sig);
        double vd2 = vd * vd;
        double wSum = 0.0, tSum = 0.0;
        for (int k = 0; k <= 8; k++) {
            double tk = k / 8.0;
            double omt = 1.0 - tk;
            double bx = omt * omt * p0x + 2.0 * omt * tk * p1x + tk * tk * p2x;
            double bz = omt * omt * p0z + 2.0 * omt * tk * p1z + tk * tk * p2z;
            double ex = bx - px, ez = bz - pz;
            double d2 = ex * ex + ez * ez;
            double wt = Math.exp(-Math.max(0.0, d2 - vd2) * inv2s2);
            wSum += wt;
            tSum += wt * tk;
        }
        double tvSoft = wSum > 0.0 ? tSum / wSum : tvHard;
        return tvHard + (tvSoft - tvHard) * blend;
    }

    private static double smoothQuadParam(double px, double pz, Piece pc, double vd, double tvHard) {
        if (vd <= 48.0) return tvHard;
        double blend = sstep01((vd - 48.0) / 48.0);
        double sig = Math.max(24.0, 0.25 * vd);
        double inv2s2 = 1.0 / (2.0 * sig * sig);
        double vd2 = vd * vd;
        double[] qSx = pc.qSx, qSz = pc.qSz;
        double wSum = 0.0, tSum = 0.0;
        for (int k = 0; k <= 8; k++) {
            double ex = qSx[k] - px, ez = qSz[k] - pz;
            double d2 = ex * ex + ez * ez;
            double arg = Math.max(0.0, d2 - vd2) * inv2s2;
            if (arg >= 18.0) continue;
            double wt = Math.exp(-arg);
            wSum += wt;
            tSum += wt * (k * 0.125);
        }
        double tvSoft = wSum > 0.0 ? tSum / wSum : tvHard;
        return tvHard + (tvSoft - tvHard) * blend;
    }

    /** 点到二次/三次贝塞尔的最近距离与参数（复用预采样 9 点）：粗采样 + 牛顿细化。out = {dist, t}。 */
    static void closestOnQuad(double px, double pz, Piece pc, double[] out) {
        if (pc.isCubic) {
            closestOnCubic(px, pz, pc, out);
            return;
        }
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        double[] qSx = pc.qSx, qSz = pc.qSz;
        double bestT = 0.0, bestD2 = Double.MAX_VALUE;
        for (int k = 0; k <= 8; k++) {
            double ex = qSx[k] - px, ez = qSz[k] - pz;
            double d2 = ex * ex + ez * ez;
            if (d2 < bestD2) { bestD2 = d2; bestT = k * 0.125; }
        }
        double ax = p0x - 2 * p1x + p2x, az = p0z - 2 * p1z + p2z;
        double bvx = 2 * (p1x - p0x), bvz = 2 * (p1z - p0z);
        double p0mx = p0x - px, p0mz = p0z - pz, ax2 = 2 * ax, az2 = 2 * az;
        double t = bestT;
        for (int it = 0; it < 4; it++) {
            double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
            double dx = ax2 * t + bvx, dz = az2 * t + bvz;
            double f = ex * dx + ez * dz;
            double fp = dx * dx + dz * dz + ex * ax2 + ez * az2;
            if (fp <= 1e-12) break;
            double nt = Math.max(0, Math.min(1, t - f / fp));
            if (Math.abs(nt - t) <= 1e-11) { t = nt; break; }
            t = nt;
        }
        double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
        double d2 = ex * ex + ez * ez;
        if (d2 > bestD2) { t = bestT; d2 = bestD2; }
        out[0] = Math.sqrt(d2);
        out[1] = t;
    }

    /** 点到三次贝塞尔的最近距离与参数（复用预采样 9 点）：粗采样 + 牛顿细化。out = {dist, t}。 */
    private static void closestOnCubic(double px, double pz, Piece pc, double[] out) {
        double p0x = pc.p0x, p0z = pc.p0z, c1x = pc.c1x, c1z = pc.c1z, c2x = pc.c2x, c2z = pc.c2z, p2x = pc.p2x, p2z = pc.p2z;
        double[] qSx = pc.qSx, qSz = pc.qSz;
        double bestT = 0.0, bestD2 = Double.MAX_VALUE;
        for (int k = 0; k <= 8; k++) {
            double ex = qSx[k] - px, ez = qSz[k] - pz;
            double d2 = ex * ex + ez * ez;
            if (d2 < bestD2) { bestD2 = d2; bestT = k * 0.125; }
        }
        double cax = -p0x + 3.0 * c1x - 3.0 * c2x + p2x, caz = -p0z + 3.0 * c1z - 3.0 * c2z + p2z;
        double cbx = 3.0 * (p0x - 2.0 * c1x + c2x), cbz = 3.0 * (p0z - 2.0 * c1z + c2z);
        double ccx = 3.0 * (c1x - p0x), ccz = 3.0 * (c1z - p0z);
        double p0mx = p0x - px, p0mz = p0z - pz;
        double t = bestT;
        for (int it = 0; it < 4; it++) {
            double ex = ((cax * t + cbx) * t + ccx) * t + p0mx;
            double ez = ((caz * t + cbz) * t + ccz) * t + p0mz;
            double dx = (3.0 * cax * t + 2.0 * cbx) * t + ccx;
            double dz = (3.0 * caz * t + 2.0 * cbz) * t + ccz;
            double ddx = 6.0 * cax * t + 2.0 * cbx;
            double ddz = 6.0 * caz * t + 2.0 * cbz;
            double f = ex * dx + ez * dz;
            double fp = dx * dx + dz * dz + ex * ddx + ez * ddz;
            if (fp <= 1e-12) break;
            double nt = Math.max(0.0, Math.min(1.0, t - f / fp));
            if (Math.abs(nt - t) <= 1e-11) { t = nt; break; }
            t = nt;
        }
        double ex = ((cax * t + cbx) * t + ccx) * t + p0mx;
        double ez = ((caz * t + cbz) * t + ccz) * t + p0mz;
        double d2 = ex * ex + ez * ez;
        if (d2 > bestD2) { t = bestT; d2 = bestD2; }
        out[0] = Math.sqrt(d2);
        out[1] = t;
    }

    /** 点到二次贝塞尔的最近距离与参数：粗采样 + 牛顿细化（曲线平缓：转角 ≤135°）。out = {dist, t}。 */
    static void closestOnQuad(double px, double pz, double p0x, double p0z, double p1x, double p1z,
                              double p2x, double p2z, double[] out) {
        double ax = p0x - 2 * p1x + p2x, az = p0z - 2 * p1z + p2z;   // B(t) = A t² + Bv t + P0
        double bvx = 2 * (p1x - p0x), bvz = 2 * (p1z - p0z);
        double p0mx = p0x - px, p0mz = p0z - pz, ax2 = 2 * ax, az2 = 2 * az;
        double bestT = 0, bestD2 = Double.MAX_VALUE;
        for (int k = 0; k <= 8; k++) {
            double t = k / 8.0;
            double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
            double d2 = ex * ex + ez * ez;
            if (d2 < bestD2) { bestD2 = d2; bestT = t; }
        }
        double t = bestT;
        for (int it = 0; it < 4; it++) {
            double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;   // B − P
            double dx = ax2 * t + bvx, dz = az2 * t + bvz;                               // B'
            double f = ex * dx + ez * dz;                                                // ½ d/dt |B−P|²
            double fp = dx * dx + dz * dz + ex * ax2 + ez * az2;
            if (fp <= 1e-12) break;
            double nt = Math.max(0, Math.min(1, t - f / fp));
            if (Math.abs(nt - t) <= 1e-11) { t = nt; break; }
            t = nt;
        }
        double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
        double d2 = ex * ex + ez * ez;
        if (d2 > bestD2) { t = bestT; d2 = bestD2; }
        out[0] = Math.sqrt(d2);
        out[1] = t;
    }

    /** 0080n 谷底半宽（量到平滑中线）：蜿蜒带 + 湿槽 + 岸 + 泛滥平原。 */
    static double floorHalfWidth(Channel ch) {
        double vw = ch.vwidth > 0 ? ch.vwidth : ch.width;
        return ch.belt + Math.max(1.0, vw) + BANK_W * 4 + FP_W * vw;
    }

    static double valleyHalfWidth(Channel ch, double h1) {
        if (ch.fj >= 1) return valleyHalfWidthFjord(ch, h1);
        if (ch.fj <= 0) return valleyHalfWidthRiver(ch, h1);
        double vr = valleyHalfWidthRiver(ch, h1);
        double vf = valleyHalfWidthFjord(ch, h1);
        return vr + (vf - vr) * ch.fj;
    }

    /** 0080g：冰川槽谷宽，平底宽度不随切深变（使用平滑基宽 vw，免受局部瀑布潭脉宽突变影响）。 */
    static double valleyHalfWidthFjord(Channel ch, double h1) {
        double vw = ch.vwidth > 0 ? ch.vwidth : ch.width;
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double minHalf = FJORD_MIN_HALF + (34.0 - FJORD_MIN_HALF) * sstep01((lv - (SEA + 36)) / 20.0);
        return Math.min(VALLEY_MAX, ch.belt + Math.max(vw + vw * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1 - lv) / 0.45), minHalf));
    }

    /** 保障河谷平底不超过总谷半宽并恒留最小谷坡宽度，避免贴近 VALLEY_MAX 时跳过斜坡形成竖直断崖。 */
    static double clampFloorHalfWidth(double fpW, double valleyW, double cut) {
        double minSlope = cut > 0 ? Math.min(valleyW * 0.58, Math.max(PLAIN_RUN * sstep01(cut / 1.5), cut / 0.62)) : 2.0;
        return Math.min(fpW, Math.max(0.0, valleyW - Math.max(2.0, minSlope)));
    }

    static double valleyHalfWidthRiver(Channel ch, double h1) {
        double rawFpW = floorHalfWidth(ch);
        double cut = Math.max(0, h1 - (Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel) - FP_RISE * ch.relief);
        double k = canyon(ch, cut);
        double slope = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * k;
        double slopeW = Math.max(2, Math.max(cut / slope, PLAIN_RUN * sstep01(cut / 1.5)));
        double baseSea = Math.min(SEA, ch.level);
        double wallRamp = sstep01((h1 - baseSea - 1.0) / 3.0);
        double deepShrinkW = sstep01((cut - 12.0) / 32.0) * (1.0 - ch.fj) * wallRamp;
        double vwUse = ch.vwidth > 0 ? ch.vwidth : Math.max(1.0, ch.width);
        double tightFpW = Math.min(rawFpW, ch.belt * (1.0 - 0.85 * deepShrinkW)
            + Math.max(1.0, ch.width) + BANK_W * 4 + (1.0 - 0.70 * deepShrinkW) * FP_W * vwUse);
        double effFpW = rawFpW + (tightFpW - rawFpW) * deepShrinkW;
        double meanderSafeW = ch.belt + Math.max(1.0, vwUse) + BANK_W * 4 + Math.min(slopeW, PLAIN_RUN);
        double vwMax = ch.wash ? WASH_VALLEY_MAX
            : (ch.valleyMorph > 0.0 ? VALLEY_MAX + (WASH_VALLEY_MAX - VALLEY_MAX) * ch.valleyMorph : VALLEY_MAX);
        double baseVw = Math.min(vwMax, Math.min(rawFpW + slopeW, Math.max(effFpW + slopeW, meanderSafeW)));
        if (!ch.wash) {
            double lv = Double.isFinite(ch.embankLevel) ? ch.embankLevel
                : (Double.isFinite(ch.level) ? ch.level : ch.vlevel);
            if (Double.isFinite(lv) && h1 < lv && lv > SEA + 0.5) {
                double ww = Math.max(1.0, ch.width);
                double depLv = lv - h1;
                double embW = Math.max(ww, ch.slackMaxW) + 8.0 + Math.min(92.0, 5.5 * depLv);
                if (embW > baseVw) {
                    double lvFade = sstep01((lv - (SEA + 0.5)) / 0.5);
                    double embGate = lvFade * (ch.slackMaxW > ww ? 1.0 : sstep01(depLv / 0.25));
                    baseVw = Math.min(vwMax, baseVw + (embW - baseVw) * embGate);
                }
            }
        }
        return baseVw;
    }

    static double cellCenter(int c) { return c * CELL + CELL * 0.5; }
    static int cellX(double x) { return (int) Math.floor(x / CELL); }
    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    /** 探针钩子（W3 门禁/渲染）：所在粗格水文 [dir, q, level, river(1/0), lake, dry, outlet]。 */
    public static double[] cellInfo(double x, double z) {
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        HCell c = cell(st, cx, cz);
        // 0069 B′：湖面一律取**纯函数** fillLevel（存储值只是兜底）——避免"先入库的旧水位"残留
        double lvl = c.level;
        if (c.lake) {
            lvl = c.dryLake ? fillLevel(st, cx, cz) : lakeLevelOf(st, cx, cz);
        }
        return new double[] {c.dir, c.q, Double.isNaN(lvl) ? Double.NaN : lvl,
            c.river ? 1 : 0, c.lake ? 1 : 0, c.dryLake ? 1 : 0, c.outlet ? 1 : 0};
    }

    /** 0125 供 Geology.baseWindow 查询粗格侵蚀基准面：海格返回 SEA (63.0)，流量 ≥ minQ 的常流河格返回其河道水位，其余返回 NaN（免为非主干河/坡面格追解整条下游河链与反解河床）。 */
    public static double majorBaseLevel(int cx, int cz, double minQ) {
        State st = state();
        HCell cached = st.cells.get(key(cx, cz));
        if (cached != null) {
            if (cached.dir == -1) return SEA;
            return (cached.river && cached.q >= minQ) ? cached.level : Double.NaN;
        }
        double h = height(st, cx, cz);
        if (h < SEA) return SEA;
        if (!drainsRaw(st, cx, cz) && isLakeCell(st, cx, cz, h, fillLevel(st, cx, cz))) return Double.NaN;
        if (flow(st, cx, cz) < minQ) return Double.NaN;
        HCell c = cell(st, cx, cz);
        if (c.dir == -1) return SEA;
        return (c.river && c.q >= minQ) ? c.level : Double.NaN;
    }

    /** 0132 是否海格或湖格（不触发下游河链与流量求解；Creeks 建格/干沟预筛用）。 */
    public static boolean isSeaOrLakeCell(double x, double z) {
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        HCell c = st.cells.get(key(cx, cz));
        if (c != null) return c.dir == -1 || c.lake;
        double h = height(st, cx, cz);
        if (h < SEA) return true;
        if (drainsRaw(st, cx, cz)) return false;
        if (isLakeCell(st, cx, cz, h, fillLevel(st, cx, cz))) return true;
        return d8(st, cx, cz, h) < 0;
    }

    /** 0132 粗格 D8 流向（−1 海，−2 湖/无去向，0..7 邻格方向——不触发上游汇水区与下游河链求解）。 */
    public static int cellDir(double x, double z) {
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        HCell c = st.cells.get(key(cx, cz));
        if (c != null) return c.dir;
        double h = height(st, cx, cz);
        if (h < SEA) return -1;
        if (!drainsRaw(st, cx, cz) && isLakeCell(st, cx, cz, h, fillLevel(st, cx, cz))) return -2;
        int d = d8(st, cx, cz, h);
        return d < 0 ? -2 : d;
    }

    /** 探针：本列河槽（null=无）。 */
    public static Object channelAtPublic(double x, double z) {
        return channelAt(state(), x, z);
    }

    /** 0080g：河谷权重（1 = 河谷内，0 = 谷外；0.6–1.0 倍谷宽之间平滑过渡）。侵蚀层 talus 用它连续地避开河谷壁，
     *  取代原先"±300 格探到水即整列跳过"的硬开关（相邻列一跳一不跳 → 6–7 格台阶）。谷宽处与"无河槽"连续衔接。 */
    public static double valleyWeight(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null || ch.norm >= 1.0) return 0.0;
        double maxW = 0.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm >= 1.0) continue;
            double vnW = 1.0 - rampC1((c.norm - 0.30) / 0.70);
            double red = Math.max(0.0, c.dist - Math.max(1.0, c.width));
            double distW = 1.0 - rampC1((red - 16.0) / 88.0);
            double wc = Math.min(vnW, distW);
            if (wc > maxW) maxW = wc;
        }
        return maxW;
    }

    /** 0132 有水河槽预筛：先查点是否在最大湿宽 + extraReach 外接框内，再查到折线段的精确距离。 */
    private static boolean mayHitWetChannel(State st, double x, double z, double extraReach) {
        Piece[] win = window(st, cellX(x), cellZ(z));
        return mayHitWetChannelInWin(x, z, win, extraReach);
    }

    private static boolean piecePolylineWithin(Piece pc, double wx, double wz, double extraReach) {
        if (pc.wash) return false;
        Poly pl = pc.pl;
        double r = Math.max(pc.wMax, pc.wetReach0) + extraReach;
        double bx = Math.max(0.0, Math.max(pl.minX - wx, wx - pl.maxX));
        double bz = Math.max(0.0, Math.max(pl.minZ - wz, wz - pl.maxZ));
        double r2 = r * r;
        if (bx * bx + bz * bz > r2) return false;
        double[] xs = pl.xs, zs = pl.zs, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1;
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        for (int g = 0, chunks = pl.chunks; g < chunks; g++) {
            if (wx < cMinX[g] - r || wx > cMaxX[g] + r || wz < cMinZ[g] - r || wz > cMaxZ[g] + r) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k], ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double t = (isl2 <= 0.0 || isl2 > 1e12) ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double dx = wx - (ax + t * ex), dz = wz - (az + t * ez);
                if (dx * dx + dz * dz <= r2) return true;
            }
        }
        return false;
    }

    private static boolean mayHitWetChannelInWin(double wx, double wz, Piece[] win, double extraReach) {
        for (Piece pc : win) {
            if (piecePolylineWithin(pc, wx, wz, extraReach)) return true;
        }
        return false;
    }

    private static boolean mayHitWetChannelOrTrenchInWin(double wx, double wz, Piece[] win) {
        double hPreLazy = Double.NaN;
        for (Piece pc : win) {
            if (piecePolylineWithin(pc, wx, wz, 16.0)) return true;
            if (!pc.wash && !pc.offshore && pc.segSlope < 0.032 && piecePolylineWithin(pc, wx, wz, 124.0) && pc.hasTrenchCandidate()) {
                double lvHi = Double.NaN;
                if (Double.isFinite(pc.l0)) lvHi = pc.l0;
                if (Double.isFinite(pc.l1)) lvHi = Double.isNaN(lvHi) ? pc.l1 : Math.max(lvHi, pc.l1);
                if (Double.isFinite(pc.l2)) lvHi = Double.isNaN(lvHi) ? pc.l2 : Math.max(lvHi, pc.l2);
                if (Double.isFinite(lvHi) && lvHi > SEA + 1.5) {
                    if (Double.isNaN(hPreLazy)) hPreLazy = preHydroHeight(wx, wz);
                    if (hPreLazy < lvHi) return true;
                }
            }
        }
        return false;
    }

    private static Channel channelAtIfWetHitOrTrench(State st, double x, double z) {
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        double sx = qx4 * 0.25, sz = qz4 * 0.25;
        if (sx == x && sz == z) {
            Piece[] win = window(st, cellX(sx), cellZ(sz));
            if (!mayHitWetChannelOrTrenchInWin(sx, sz, win)) return null;
            Channel r = channelAtUncachedWithWarp(st, sx, sz, sx, sz, win, Double.NaN);
            long k = com.wegener.util.HashKeys.of(qx4, qz4);
            Object cached = r != null ? r : NULL_MARK;
            if (st.chcols.size() > CHCOL_CACHE_MAX) st.chcols.clear();
            st.chcols.put(k, cached);
            CMemo m = cmemo(st);
            int slot = slot128(qx4, qz4);
            m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
            return r;
        }
        Piece[] win = window(st, cellX(x), cellZ(z));
        if (!mayHitWetChannelOrTrenchInWin(x, z, win)) return null;
        return channelAt(st, x, z);
    }

    private static Channel channelAtIfWetHit(State st, double x, double z, double extraReach) {
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        double sx = qx4 * 0.25, sz = qz4 * 0.25;
        if (sx == x && sz == z) {
            Piece[] win = window(st, cellX(sx), cellZ(sz));
            if (!mayHitWetChannelInWin(sx, sz, win, extraReach)) return null;
            Channel r = channelAtUncachedWithWarp(st, sx, sz, sx, sz, win, Double.NaN);
            long k = com.wegener.util.HashKeys.of(qx4, qz4);
            Object cached = r != null ? r : NULL_MARK;
            if (st.chcols.size() > CHCOL_CACHE_MAX) st.chcols.clear();
            st.chcols.put(k, cached);
            CMemo m = cmemo(st);
            int slot = slot128(qx4, qz4);
            m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
            return r;
        }
        if (!mayHitWetChannel(st, x, z, extraReach)) return null;
        return channelAt(st, x, z);
    }

    /** 0132 小溪汇入大河查询（带湿槽包围盒+折线预筛，非河槽附近免走 full channelAt）。 */
    public static double channelJoinLevel(double x, double z, double extraReach) {
        State st = state();
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        CMemo m = cmemo(st);
        int slot = slot128(qx4, qz4);
        Object mc = m.chV[slot];
        Channel ch;
        if (mc != null && m.chQx[slot] == qx4 && m.chQz[slot] == qz4) {
            if (mc instanceof NullMark) return Double.NaN;
            ch = (Channel) mc;
        } else {
            Object cached = st.chcols.get(com.wegener.util.HashKeys.of(qx4, qz4));
            if (cached != null) {
                m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
                if (cached instanceof NullMark) return Double.NaN;
                ch = (Channel) cached;
            } else {
                ch = channelAtIfWetHit(st, x, z, extraReach);
            }
        }
        for (Channel c = ch; c != null; c = c.second) {
            if (!c.wash && c.dist <= c.width + extraReach && !Double.isNaN(c.level)) return c.level;
        }
        return Double.NaN;
    }

    private static double effWetWidth(Channel c) {
        return c.wetWidth >= 0.0 ? c.wetWidth : Math.max(1.0, c.width);
    }

    private static double effWaterSurf(Channel c) {
        return Double.isNaN(c.waterSurf) ? c.level : c.waterSurf;
    }

    /** 在可能存在干/湿或干支流重叠河段时，优先返回实际含水且最贴近中心线的主槽；无含水槽再选边线最近者。 */
    private static Channel effectiveChannel(Channel ch) {
        if (ch == null) return null;
        Channel bestInWater = null;
        double bestInWaterKey = Double.POSITIVE_INFINITY;
        Channel bestClosest = null;
        double bestClosestKey = Double.POSITIVE_INFINITY;
        boolean bestClosestWet = false;
        for (Channel c = ch; c != null; c = c.second) {
            double ww = (!c.wash && effWetWidth(c) > 0.0) ? effWetWidth(c) : 0.0;
            boolean isWet = ww > 0.0;
            if (isWet && c.dist < ww) {
                double key = c.dist - ww;
                if (key < bestInWaterKey) {
                    bestInWaterKey = key;
                    bestInWater = c;
                }
            }
            double ed = c.dist - (isWet ? ww : Math.max(1.0, c.width));
            if (bestClosest == null || ed < bestClosestKey - 1e-6
                    || (Math.abs(ed - bestClosestKey) <= 1e-6 && isWet && !bestClosestWet)) {
                bestClosestKey = ed;
                bestClosest = c;
                bestClosestWet = isWet;
            }
        }
        return bestInWater != null ? bestInWater : bestClosest;
    }

    /** 0064 公开河槽剖面（MacroErosion 沉积项/探针用）：[dist, width, level, depth, wash(1/0)]，无槽 null。 */
    public static double[] channelProfile(double x, double z) {
        State st = state();
        Channel ch = effectiveChannel(channelAt(st, x, z));
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, effWaterSurf(ch), ch.depth, (ch.wash || effWetWidth(ch) <= 0.0) ? 1 : 0, ch.shoal(st)};   // 0108 +浅滩度（点坝）
    }

    /**
     * 0.8.1 只读河流微地貌上下文（供地表涂装、河岸巨石、外弯基岩崖壁与植被河心洲共享）：
     * 不在常流湿河 {@code ww + 14} 格内返回 {@code null}，否则返回
     * {@code {dist, ww, level, shoal, segSlope, rockHard, islandCore}}（{@code ww} 含局部宽深调制与河心洲外岸冲刷展宽）。
     */
    public static double[] riverMicroContext(double x, double z) {
        State st = STATE;
        if (st == null) return null;
        Channel ch = channelAt(st, x, z);
        if (ch == null) return null;
        Channel best = null;
        double bestWw = 0.0;
        double bestKey = Double.POSITIVE_INFINITY;
        boolean bestInWater = false;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash) continue;
            double ww = effWetWidth(c);
            if (ww <= 0.0 || c.dist > ww + 14.0) continue;
            boolean inW = c.dist < ww;
            double key = c.dist - ww;
            if (best == null || (inW && !bestInWater)
                    || (inW == bestInWater && key < bestKey - 1e-6)) {
                best = c;
                bestWw = ww;
                bestKey = key;
                bestInWater = inW;
            }
        }
        if (best == null) return null;
        return new double[]{
            best.dist,
            bestWw,
            ElevationCap.softTopCap(effWaterSurf(best)),
            best.shoal(st),
            best.segSlope,
            best.rockHard,
            best.islandCore
        };
    }

    /** 0132 是否常流河水柱（与 WaterMask.riverWetColumn 同口径，免 double[] 分配与 shoal 计算；干河心洲上返 false）。 */
    public static boolean isRiverWetColumn(double x, double z) {
        State st = state();
        for (Channel c = channelAt(st, x, z); c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (c.wash || ww <= 0.0) continue;
            if (c.dist < ww) {
                if (c.islandCore <= 0.0 || finalHeight(st, x, z) < effWaterSurf(c)) return true;
                continue;
            }
            if (c.slackMaxW > ww && c.dist < c.slackMaxW) {
                double b = finalHeight(st, x, z);
                double s = effWaterSurf(c);
                double tol = c.enclosedTrench ? (c.depth + 13.0) : (c.depth + 3.0);
                double margin = c.enclosedTrench ? 0.0 : 0.15;
                if (b < s - margin && s - b <= tol) return true;
            }
        }
        return false;
    }

    /** 0135 瀑布口判定（遍历重叠河段以捕获多河汇流处的次近悬河槽）。 */
    public static boolean isFallLipColumn(double x, double z, double bed) {
        if (bed <= 62.0 && !inlandSea(x, z)) return false;
        for (Channel c = channelAt(state(), x, z); c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (c.wash || ww <= 0.0 || c.dist > ww) continue;
            double surf = ElevationCap.softTopCap(effWaterSurf(c));
            if ((surf > 63.5 || inlandSea(x, z)) && surf - bed > c.depth + 3.0) return true;
        }
        return false;
    }

    /** 活性常流河瀑布跌水陡槽柱（仅限河槽水缘 +2 格内且局部跌水坡度 >= 1.2，不豁免干岸谷壁）。 */
    public static boolean isWaterfallChuteColumn(double x, double z) {
        for (Channel c = channelAt(state(), x, z); c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (!c.wash && ww > 0.0 && c.dist <= ww + 2.0 && c.fallSlope >= 1.2) return true;
        }
        return false;
    }

    /** 0131 河谷/峡湾近水渐隐因子（跨前 TOP_K 相交河段平滑融合，避免主次段切换处单格起伏跃变）。 */
    public static double riverReliefFade(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null || ch.norm >= 1.0) return 1.0;
        double minF = 1.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm >= 1.0) continue;
            double wwBase = Math.max(1.0, c.width);
            double slackPad = c.slackMaxW > wwBase ? 4.0 * sstep01((c.slackMaxW - wwBase) / 4.0) : 0.0;
            double rimOuter = Math.max(wwBase, c.slackMaxW + slackPad);
            double fc;
            if (c.wash) {
                double fadeSpan = Math.max(24.0, 5.0 * rimOuter);
                double availSpan = Math.max(0.0, c.valleyW - rimOuter);
                double suppressW = Math.min(1.0, availSpan / fadeSpan);
                double rimNorm = c.valleyW > 1e-6 ? Math.min(0.85, rimOuter / c.valleyW) : 0.25;
                double vnStart = Math.max(rimNorm, 0.25) * (1.0 - c.behindWeight);
                double vn = rampC1((c.norm - vnStart) / Math.max(1e-6, 1.0 - vnStart));
                double baseFc = Math.max(vn, sstep01((c.dist - rimOuter) / fadeSpan));
                fc = 1.0 - suppressW * (1.0 - baseFc);
            } else {
                double vnStart = 0.25 * (1.0 - c.behindWeight);
                double vn = rampC1((c.norm - vnStart) / (1.0 - vnStart));
                double red = Math.max(0.0, c.dist - rimOuter);
                double fjordRelief = c.fj * 0.78 * sstep01((c.norm - 0.28) / 0.38) * sstep01((red - 10.0) / 32.0);
                double re = Math.max(rampC1((red - 12.0) / 96.0) * (1.0 - c.fj), fjordRelief);
                fc = Math.max(vn, re) * sstep01((c.dist - rimOuter) / 8.0);
            }
            if (c.slackMaxW > 0.0 && c.dist <= c.slackMaxW + 4.0) {
                double slackFade = sstep01((c.dist - c.slackMaxW) / 4.0);
                fc = Math.min(fc, slackFade);
            }
            if (c.norm > 0.60) {
                double edgeOut = sstep01((c.norm - 0.60) / 0.40);
                fc = fc + (1.0 - fc) * edgeOut;
            }
            if (fc < minF) minF = fc;
        }
        return minF;
    }

    /** 仅在狭窄河道水体芯部及 ±6 格岸缘渐隐 [0, 1]，令海蚀崖直立逼近河口瀑布而不切穿崖顶跌水河床。 */
    public static double riverChannelFade(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null || ch.norm >= 1.0) return 1.0;
        double minF = 1.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm >= 1.0) continue;
            double edgeDist = Math.max(0.0, c.dist - Math.max(1.0, c.width));
            double fc = sstep01(edgeDist / 6.0);
            if (fc < minF) minF = fc;
        }
        return minF;
    }

    /** 冰川峡湾截断山嘴冰蚀基岩岩壁豁免权重 ∈ [0, 1]（仅豁免突岩壁中腰，雪槽与上肩仍受 SlopeLimiter 约束）。 */
    public static double fjordGlacialWallMask(double x, double z, double h1) {
        State st = state();
        Channel ch = channelAt(st, x, z);
        if (ch == null) return 0.0;
        double hMacro = preHydroHeight(x, z);
        double best = 0.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.fj <= 0.28 || c.norm >= 1.0) continue;
            double lv = Double.isNaN(c.vlevel) ? c.level : c.vlevel;
            double cut = Math.max(0.0, hMacro - lv);
            if (cut <= 20.0) continue;
            double vw = valleyHalfWidthFjord(c, hMacro);
            double fpW = fjordFloorHalfWidth(c, hMacro, vw);
            if (c.vdist <= fpW || vw <= fpW + 1e-6) continue;
            double vt = fjordWallParam(st.seed, x, z, c.vdist, fpW, vw);
            if (vt < 0.12 || vt > 0.86) continue;
            double spur = fjordSpurWeight(st.seed, x, z);
            double spurMask = sstep01((spur - 0.32) / 0.22);
            double deepTroughMask = sstep01((cut - 100.0) / 45.0) * sstep01((c.fj - 0.55) / 0.25);
            double rockMask = Math.max(spurMask, deepTroughMask);
            if (rockMask <= 1e-4) continue;
            double w = sstep01((c.fj - 0.28) / 0.30)
                * sstep01((cut - 20.0) / 24.0)
                * rockMask
                * sstep01((vt - 0.12) / 0.08)
                * (1.0 - sstep01((vt - 0.74) / 0.12));
            if (w > best) best = w;
        }
        return best;
    }

    /** (x, z) 所在河谷的冰川峡湾权重 ∈ [0, 1]（不在河谷内返回 0）。 */
    public static double fjordWeight(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null) return 0.0;
        double best = 0.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm < 1.0 && c.fj > best) best = c.fj;
        }
        return best;
    }

    /** 干旱深切峡谷壁与瀑布跌水坎崖壁豁免权重 ∈ [0, 1]（供 {@code SlopeLimiter} 保留合法陡壁，排除峡湾与寒冻区干冷斜坡）。 */
    public static double canyonOrWaterfallMask(double x, double z, double h1) {
        Channel ch = channelAt(state(), x, z);
        if (ch == null) return 0.0;
        double best = 0.0;
        double warm = Double.NaN;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.fallSteep > 0.05) {
                double vDrop = Math.max(0.0, (Double.isNaN(c.vlevel) ? c.level : c.vlevel) - c.level);
                double rDrop = Double.isFinite(c.rawLevel) ? Math.abs(c.rawLevel - c.level) : 0.0;
                double wDrop = Math.max(vDrop, rDrop);
                double wSpan = Math.min(52.0, 18.0 + 0.95 * wDrop);
                if (c.dist <= c.width + 8.0 + wSpan) {
                    double wf = sstep01((c.fallSteep - 0.05) / 0.25)
                        * (1.0 - sstep01((c.dist - c.width - 8.0) / wSpan));
                    if (wf > best) best = wf;
                }
            }
            if ((c.arid > 0.15 || c.rockHard > 0.56) && c.fj < 0.35 && c.norm < 1.15) {
                double lv = Double.isNaN(c.vlevel) ? c.level : c.vlevel;
                double cut = Math.max(0.0, h1 - lv - FP_RISE * c.relief);
                double kCan = canyon(c, cut);
                if (kCan > 0.15) {
                    if (Double.isNaN(warm)) {
                        warm = sstep01((MacroClimate.temperatureAtHeight(x, z, h1) - 1.0) / 5.0);
                    }
                    double kAridWarm = c.arid * (0.55 + 0.45 * c.rockHard) * warm * sstep01((cut - 12.0) / 12.0);
                    double kHardGorge = sstep01((c.rockHard - 0.56) / 0.28) * 0.72 * sstep01((cut - 16.0) / 22.0) * (0.35 + 0.65 * warm);
                    double kEff = Math.max(kAridWarm, kHardGorge);
                    if (kEff > 0.15) {
                        double can = sstep01((kEff - 0.15) / 0.25)
                            * (1.0 - sstep01((c.fj - 0.10) / 0.25))
                            * (1.0 - sstep01((c.norm - 0.92) / 0.23));
                        if (can > best) best = can;
                    }
                }
            }
        }
        return best;
    }

    /** 0132 与 {@link #channelProfile(double, double)} 前 5 项一致，但不计算 {@code shoal}。 */
    public static double[] channelGeom(double x, double z) {
        Channel ch = effectiveChannel(channelAt(state(), x, z));
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, effWaterSurf(ch), ch.depth, (ch.wash || effWetWidth(ch) <= 0.0) ? 1 : 0};
    }

    /** 0132 单段最佳河槽快速查询（免重叠链与非必需护岸计算，不污染 chcols 完整缓存）。 */
    private static Channel bestChannelFast(State st, double x, double z, boolean stopOnFirst, boolean needLevel) {
        if (pieceSink != null) return channelAt(st, x, z);
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        CMemo m = cmemo(st);
        int slot = slot128(qx, qz);
        Object mc = m.chV[slot];
        if (mc != null && m.chQx[slot] == qx && m.chQz[slot] == qz) return mc instanceof Channel cc ? cc : null;
        long k = com.wegener.util.HashKeys.of(qx, qz);
        Object cached = st.chcols.get(k);
        if (cached != null) {
            m.chQx[slot] = qx; m.chQz[slot] = qz; m.chV[slot] = cached;
            return cached instanceof Channel cc ? cc : null;
        }
        double sx = qx * 0.25, sz = qz * 0.25;
        Piece[] win = window(st, cellX(sx), cellZ(sz));
        if (win.length == 0) return null;
        Channel best = null;
        double[] bz = new double[2];
        double[] h1q = {Double.NaN};
        for (Piece pc : win) {
            double thr = best == null ? 1.000001 : best.norm;
            best = consider(st, best, sx, sz, sx, sz, pc, bz, h1q, false, thr, true, needLevel);
            if (stopOnFirst && best != null && best.norm <= 1.0) return best;
        }
        return (best == null || best.norm > 1.0) ? null : best;
    }

    /** 供群系快速定位器获取 512 格单元内常流河或湿湖采样点 {@code {wx, wz, lv}}（无则 {@code null}）。 */
    public static double[] riverSampleInCell(int cx, int cz) {
        State st = state();
        HCell c = cell(st, cx, cz);
        if (c != null && c.river && !c.wash) {
            Piece bestPc = null;
            double bestQ = -1.0;
            for (Piece pc : cellPieces(st, cx, cz)) {
                if (pc.wash || pc.offshore || pc.pl == null || pc.pl.xs.length < 2) continue;
                double pq = Math.max(pc.q0, pc.q2);
                if (pq > bestQ) {
                    bestQ = pq;
                    bestPc = pc;
                }
            }
            if (bestPc != null) {
                double[] ts = {0.5, 0.25, 0.75};
                double fbX = Double.NaN, fbZ = Double.NaN, fbLv = Double.NaN;
                for (double t : ts) {
                    double[] mp = polyAt(bestPc.pl, t);
                    double[] wp = unwarp(st, mp[0], mp[1]);
                    double lv = bestPc.monoLevelAt(st, t);
                    if (!Double.isFinite(lv)) continue;
                    if (Double.isNaN(fbLv)) {
                        fbX = wp[0];
                        fbZ = wp[1];
                        fbLv = ElevationCap.softTopCap(lv);
                    }
                    if (!Double.isNaN(waterLevelInternal(wp[0], wp[1], Double.NaN, false))) {
                        return new double[] {wp[0], wp[1], ElevationCap.softTopCap(lv)};
                    }
                }
                if (Double.isFinite(fbLv)) {
                    return new double[] {fbX, fbZ, fbLv};
                }
            }
        }
        double lakeLv = lakeLevelOf(st, cx, cz);
        if (!Double.isNaN(lakeLv) && height(st, cx, cz) < lakeLv) {
            return new double[] {cellCenter(cx), cellCenter(cz), ElevationCap.softTopCap(lakeLv)};
        }
        return null;
    }

    /** 0132 是否存在河槽（免 double[] 分配与 shoal 计算）。 */
    public static boolean hasChannel(double x, double z) {
        return bestChannelFast(state(), x, z, true, false) != null;
    }

    /** 0132 到最近河槽中线距离（无河槽 NaN，免 double[] 分配与 shoal 计算；若命中多河段缓存链则取最小 dist）。 */
    public static double channelDist(double x, double z) {
        Channel ch = bestChannelFast(state(), x, z, false, false);
        if (ch == null) return Double.NaN;
        double minDist = ch.dist;
        for (Channel c = ch.second; c != null; c = c.second) {
            if (c.dist < minDist) minDist = c.dist;
        }
        return minDist;
    }

    /** 查询指定位置最近非离岸河道在世界空间的下游单位切向量 {tx, tz}（无河道返回 null）。 */
    public static double[] channelFlowDir(double x, double z) {
        State st = state();
        double wx = x, wz = z;
        Piece[] win = window(st, cellX(wx), cellZ(wz));
        if (win.length == 0) return null;
        double[] out = new double[2];
        Poly bestWetPl = null;
        int bestWetBi = -1;
        double bestWetD2 = 256.0 * 256.0;
        Poly bestWashPl = null;
        int bestWashBi = -1;
        double bestWashD2 = 256.0 * 256.0;
        for (Piece pc : win) {
            if (pc.offshore || pc.pl == null || pc.pl.xs.length < 2) continue;
            Poly pl = pc.pl;
            if (wx < pl.minX - 256.0 || wx > pl.maxX + 256.0 || wz < pl.minZ - 256.0 || wz > pl.maxZ + 256.0) continue;
            int bi = closestOnPoly(pl, wx, wz, out);
            double d2 = out[0];
            if (!pc.wash) {
                if (d2 < bestWetD2) {
                    bestWetD2 = d2;
                    bestWetPl = pl;
                    bestWetBi = bi;
                }
            } else if (d2 < bestWashD2) {
                bestWashD2 = d2;
                bestWashPl = pl;
                bestWashBi = bi;
            }
        }
        Poly chosenPl = bestWetPl != null ? bestWetPl : bestWashPl;
        int chosenBi = bestWetPl != null ? bestWetBi : bestWashBi;
        if (chosenPl == null) return null;
        int n = chosenPl.xs.length;
        int i0 = Math.max(0, chosenBi - 2);
        int i1 = Math.min(n - 1, chosenBi + 3);
        if (i0 == i1) {
            i0 = Math.max(0, chosenBi - 1);
            i1 = Math.min(n - 1, i0 + 1);
        }
        double tx = chosenPl.xs[i1] - chosenPl.xs[i0], tz = chosenPl.zs[i1] - chosenPl.zs[i0];
        double tl = Math.hypot(tx, tz);
        if (tl <= 1e-6) return null;
        return new double[]{tx / tl, tz / tl};
    }

    /** 0132 最近河槽水位（无河槽 NaN，免 double[] 分配与 shoal 计算）。 */
    public static double channelLevel(double x, double z) {
        Channel ch = bestChannelFast(state(), x, z, false, true);
        return ch == null ? Double.NaN : ch.level;
    }

    /**
     * 0097 A3 湿节点采样专用：只问"离河槽多远、河多宽"（[dist, width, level, depth, wash]），原地形用平滑面代替细地形，
     * 不读写列缓存。细地形只进谷半宽估计（剪枝与谷外判定）与河面封顶，槽边几十格内的距离/河宽与 channelProfile 相同。
     * 原走 channelProfile：每个 64 格节点 25 个采样点各求一次细地形（冷启动细地形求值的近一半，W5 剖析）。
     */
    public static double[] channelProfileCoarse(double x, double z) {
        State st = state();
        Channel ch = channelAtUncached(st, x, z, Double.NEGATIVE_INFINITY);
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0, ch.shoal(st)};
    }

    /** 0132 A3 湿节点粗查询：先过湿槽包围盒预筛，再求 coarse 河槽是否在其湿宽 + pad 内。 */
    public static boolean isChannelWetCoarse(double x, double z, double pad) {
        State st = state();
        Piece[] win = window(st, cellX(x), cellZ(z));
        if (win.length == 0 || !mayHitWetChannelInWin(x, z, win, pad)) return false;
        if (pieceSink == null) {
            double[] bz = new double[2];
            double[] h1q = {Double.NEGATIVE_INFINITY};
            for (Piece pc : win) {
                if (isPieceWetCoarse(st, pc, x, z, x, z, pad, bz, h1q)) return true;
            }
            return false;
        }
        Channel ch = channelAtUncachedWithWarp(st, x, z, x, z, win, Double.NEGATIVE_INFINITY);
        for (Channel c = ch; c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (!c.wash && ww > 0.0 && c.dist <= ww + pad) return true;
        }
        return false;
    }

    private static boolean isPieceWetCoarse(State st, Piece pc, double wx, double wz, double x, double z, double pad, double[] out, double[] h1box) {
        if (pc.wash) return false;
        double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
        double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
        double dOwner = Math.max(ox, oz);
        if (dOwner >= 1520.0) return false;
        double ownerFade = dOwner > 1376.0 ? 1.0 - sstep01((dOwner - 1376.0) / 144.0) : 1.0;
        if (ownerFade <= 1e-4) return false;
        Poly pl = pc.pl;
        double r = Math.max(pc.wMax, pc.wetReach0) + pad;
        if (wx < pl.minX - r || wx > pl.maxX + r || wz < pl.minZ - r || wz > pl.maxZ + r) return false;
        double maxD0 = 1.000001 * pc.vMaxBound;
        double ubx = Math.max(0, Math.max(pc.bMinX - wx, wx - pc.bMaxX));
        double ubz = Math.max(0, Math.max(pc.bMinZ - wz, wz - pc.bMaxZ));
        if (ubx * ubx + ubz * ubz >= maxD0 * maxD0) return false;
        int bi = closestOnPoly(pl, wx, wz, out);
        double d = Math.sqrt(out[0]), bu = out[1];
        double dRaw = d;
        double[] xs = pl.xs, zs = pl.zs;
        int n = xs.length;
        if (bi == 0 && bu <= 1e-6 && n >= 2) {
            double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
            double pl0 = Math.sqrt(px0 * px0 + pz0 * pz0);
            if (pl0 > 1e-6) {
                double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                if (backD > 0) {
                    double bd = ((pc.isHead && pc.headTaperWidth) ? 0.25 : 0.85) * backD;
                    d = Math.sqrt(d * d + bd * bd);
                }
            }
        }
        if (d > pc.wMax + pad) return false;
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        closestOnQuad(wx, wz, pc, out);
        double vd = out[0], tvHard = out[1];
        double vdRaw = vd;
        if (Math.min(d, vd) / pc.vMaxBound >= 1.000001) return false;
        double tv = smoothQuadParam(wx, wz, pc, vd, tvHard);
        double[] hwHead = pc.headWorld(st);
        double rawBackPlane = (hwHead[0] - x) * hwHead[2] + (hwHead[1] - z) * hwHead[3];
        if (pc.isHead && pc.headTaperWidth) {
            double hwHeadTip = Math.max(Discharge.HW0, Discharge.halfWidth(pc.q0) * 0.45);
            double headPad = Math.min(4.5, 0.85 * hwHeadTip) * (1.0 - sstep01(Math.max(0.0, dRaw - hwHeadTip) / 6.0));
            rawBackPlane -= headPad;
        }
        double backPlane = 0.0;
        if (rawBackPlane > 0.0) {
            double hx = pl.xs.length > 0 ? pl.xs[0] : p0x;
            double hz = pl.zs.length > 0 ? pl.zs[0] : p0z;
            double distHead = Math.hypot(wx - hx, wz - hz);
            double headExcess = Math.max(0.0, distHead - dRaw);
            double fadeW = Math.max(14.0, 2.6 * rawBackPlane);
            backPlane = rawBackPlane * (1.0 - sstep01((headExcess - 2.0) / fadeW));
        }
        double[] jn = pc.jn;
        double q0 = pc.q0, q1 = pc.q1, q2 = pc.q2, est = pc.est;
        double qV = qAt(tv, q0, q1, q2, jn);
        double fwV;
        if (!Double.isNaN(pc.tMouth)) {
            double dTV = Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen));
            fwV = 1 + pc.mouthEstScale * sstep01((tv - (pc.tMouth - dTV)) / dTV);
        } else {
            fwV = 1 + est * tv * tv;
        }
        double l0 = pc.l0, l1 = pc.l1, l2 = pc.l2;
        double vlvFj = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
            ? (!Double.isNaN(l1) ? l1 : height(st, cellX(p1x), cellZ(p1z)))
            : (1 - tv) * (1 - tv) * l0 + 2 * tv * (1 - tv) * l1 + tv * tv * l2;
        double reliefV = 1.0 - ((1.0 - tv) * (1.0 - tv) * pl.lw0 + 2.0 * tv * (1.0 - tv) * pl.lw1 + tv * tv * pl.lw2);
        double[] hydV = new double[3];
        evalPieceHydraulics(pc, tv, qV, 0.0, vlvFj, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
        double wBaseV = hydV[0];
        double tStart = Math.max(10.0, (wBaseV + (pc.island != null ? pc.island.scourMax : 0.0)) * 1.25);
        double tHard = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
        boolean needPoolSmooth = pc.fallDrop > 0.0 && dRaw > wBaseV;
        double tSm = (dRaw > tStart || needPoolSmooth) ? smoothPolyParam(pl, wx, wz, dRaw, tHard) : tHard;
        double wallSmooth = dRaw > tStart ? sstep01((dRaw - tStart) / 18.0) : 0.0;
        double t = wallSmooth > 0.0 ? tHard + (tSm - tHard) * wallSmooth : tHard;
        double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double q = qAt(t, q0, q1, q2, jn);
        double lv;
        double locFallSlope = 0.0;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = vlvFj;
        } else {
            if (pc.fallDrop > 0) {
                double tf = pc.fallT, hw = pc.fallHw;
                double uFall = (t - (tf - hw)) / (2.0 * hw);
                double tw = 0.25 * t + 0.75 * sstep01(uFall);
                double a0w = (1 - tw) * (1 - tw), a1w = 2 * tw * (1 - tw), a2w = tw * tw;
                lv = a0w * l0 + a1w * l1 + a2w * l2;
                double dTwDt = 0.25 + (uFall > 0.0 && uFall < 1.0 ? 0.75 * 6.0 * uFall * (1.0 - uFall) / (2.0 * hw) : 0.0);
                double dLvDtw = 2.0 * (1.0 - tw) * (l1 - l0) + 2.0 * tw * (l2 - l1);
                locFallSlope = Math.abs(dLvDtw) * dTwDt / Math.max(1.0, pl.arcLen);
            } else {
                lv = pc.nonFallLevelAt(t);
            }
        }
        double fw, endFade = ownerFade;
        if (!Double.isNaN(pc.tMouth)) {
            double segLen = Math.max(1.0, pl.arcLen);
            double fanLen = pc.seaCliffW >= 0.35
                ? 24.0 + 18.0 * (1.0 - pc.seaCliffW)
                : 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, pc.c.q))) + pl.amax + 36.0;
            double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
            if (proj > fanLen) {
                double gSea = sstep01((tv - (pc.tMouth - 0.22)) / 0.14);
                double fadeSpan = pc.seaCliffW >= 0.35 ? 32.0 : Math.max(96.0, Math.max(0.0, h1(h1box, x, z) - SEA) * 1.8);
                endFade *= 1.0 - gSea * sstep01((proj - fanLen) / fadeSpan);
                if (endFade <= 1e-4) return false;
            }
            double dT = Math.min(0.5, 200.0 / segLen);
            fw = 1 + pc.mouthEstScale * sstep01((t - (pc.tMouth - dT)) / dT);
        } else {
            fw = 1 + est * t * t;
        }
        double dpT = 0, longPool = 0, poolWid = 0;
        double chFallSteep = 0.0;
        if (pc.fallDrop > 0) {
            double tfPool = pc.fallPoolT;
            double tPool = dRaw > wBaseV ? tHard + (tSm - tHard) * sstep01((dRaw - wBaseV) / 10.0) : tHard;
            dpT = (tPool - tfPool) / 0.045;
            double qPool = dpT > -1.0 && dpT < 1.0 ? 1.0 - dpT * dpT : 0.0;
            longPool = qPool * qPool;
            poolWid = pc.poolWidthMax * longPool;
            chFallSteep = 1.0 - sstep01((Math.abs(t - pc.fallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
        }
        double h1q = h1(h1box, x, z);
        double chFj = pc.canFjord ? computeFjord(pc, x, z, vlvFj, h1q, true) : 0.0;
        double relief = 1 - ((1 - t) * (1 - t) * pl.lw0 + 2 * t * (1 - t) * pl.lw1 + t * t * pl.lw2);
        double[] hyd = cmemo(st).hydOut;
        evalPieceHydraulics(pc, t, q, chFj, lv, relief, chFallSteep, locFallSlope, fw, poolWid, true, hyd);
        double sgxC = pl.xs[bi + 1] - pl.xs[bi], sgzC = pl.zs[bi + 1] - pl.zs[bi];
        double sglC = Math.hypot(sgxC, sgzC);
        double cpxC = pl.xs[bi] + sgxC * bu, cpzC = pl.zs[bi] + sgzC * bu;
        double signedYC = sglC > 1e-6 ? (sgxC * (wz - cpzC) - sgzC * (wx - cpxC)) / sglC : 0.0;
        double rhLocC = a0 * pc.rh0 + a1 * pc.rh1 + a2 * pc.rh2;
        evalReachModulation(st, pc, t, hyd[0], hyd[2], chFj, chFallSteep, rhLocC, signedYC, hyd);
        if (chFj > 1e-4) {
            evalPieceHydraulics(pc, tv, qV, chFj, vlvFj, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
        }
        double islScC = (pc.island != null && chFj < 0.05 && chFallSteep < 0.05) ? pc.island.scourAt(t) : 0.0;
        double islScVC = pc.island != null ? pc.island.scourAt(tv) : 0.0;
        double chWidth = hyd[0] + islScC;
        double chVwidth = Math.max(hydV[0] * 1.15 + islScVC, chWidth * 1.05);
        double chDepth = hyd[1];
        double chBedMorph = 0.0;
        double chValleyMorph = 0.0;
        double effWetW = Math.max(1.0, chWidth);
        if (pc.losingEnd && (t > 0.55 || tv > 0.55)) {
            double loseT = sstep01((t - 0.55) / 0.37);
            double loseV = sstep01((tv - 0.55) / 0.37);
            double qL = Math.max(0.0, q);
            double qLV = Math.max(0.0, qAt(tv, q0, q1, q2, jn));
            double wWash = WASH_W0 + WASH_WQ * Math.sqrt(qL);
            double vwWash = WASH_W0 + WASH_WQ * Math.sqrt(qLV);
            double dWash = 0.9 + 0.4 * Math.sqrt(qL);
            chWidth += (wWash - chWidth) * loseT;
            chVwidth += (vwWash - chVwidth) * loseV;
            chDepth += (dWash - chDepth) * loseT;
            chBedMorph = loseT;
            chValleyMorph = loseV;
            double uDry = sstep01((t - 0.55) / 0.30);
            if (uDry >= 0.98) return false;
            if (uDry > 0.0) effWetW = chWidth * (1.0 - uDry);
        }
        if (d > effWetW + pad) return false;
        double baseFloor = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
            ? (!Double.isNaN(l1) ? Math.min(SEA, l1) : SEA)
            : Math.min(SEA, Math.min(l0, Math.min(l1, l2)));
        double vMax = Math.min(VALLEY_MAX, pc.fpWMax + Math.max(PLAIN_RUN, Math.max(0, h1q - baseFloor) / V_SLOPE));
        if (pc.canFjord) {
            vMax = Math.max(vMax, Math.min(VALLEY_MAX, pl.amax + Math.max(3.2 * pc.wMax + Math.max(pc.dMax / 0.649, Math.max(0, h1q - baseFloor) / 0.45), FJORD_MIN_HALF)));
        }
        if (Math.min(d, vd) / vMax >= 1.000001) return false;
        Channel ch = new Channel();
        ch.subSeaBasin = pc.seaSnapFloor < SEA - 0.5;
        ch.relief = relief;
        ch.dist = d;
        ch.vdist = vd;
        ch.belt = pl.amax;
        ch.vwidth = chVwidth;
        ch.width = chWidth;
        ch.depth = chDepth;
        ch.bedMorph = chBedMorph;
        ch.valleyMorph = chValleyMorph;
        if (longPool > 0.0) {
            double uTrans = d / Math.max(1.0, chWidth);
            if (uTrans < 1.0) {
                double halfEllip = Math.sqrt(Math.max(0.0, 1.0 - dpT * dpT - uTrans * uTrans));
                ch.depth += pc.poolDepthMax * halfEllip;
            }
        }
        ch.arid = pc.arid;
        ch.rockHard = pc.rockHard;
        ch.sedFlux = pc.sedFlux;
        double sInc0 = sstep01((pc.segSlope - 0.035) / 0.075);
        ch.slopeInc = Math.max(sInc0, sstep01((locFallSlope - 0.04) / 0.14));
        double seaRamp0 = sstep01((h1q - baseFloor - 1.0) / 3.0);
        double cap0 = Math.max(h1q - Math.max(1.45 * seaRamp0, 0.2 + 0.8 * ch.relief), baseFloor);
        double snapFloor = pc.seaSnapFloor;
        double lvSnap0 = seaSnapFor(!Double.isNaN(lv) && lv > cap0 ? cap0 : lv, snapFloor);
        double vlvSnap0 = Double.isNaN(vlvFj) ? lvSnap0 : seaSnapFor(Math.min(vlvFj, cap0), snapFloor);
        double wub = Math.max(chWidth * 1.15 + (pc.island != null ? pc.island.scourMax : 0.0), ch.vwidth);
        double fpWMax = pl.amax + Math.max(1.0, wub) + BANK_W * 4 + FP_W * wub;
        double cut0 = Math.max(0, h1q - vlvSnap0 - FP_RISE * ch.relief);
        double kCan0 = canyon(ch, cut0);
        double slp0 = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * kCan0;
        double vBound = Math.min(VALLEY_MAX, fpWMax + Math.max(2, Math.max(cut0 / slp0, PLAIN_RUN * sstep01(cut0 / 1.5))));
        if (pc.canFjord) {
            double lvMinBound = Math.max(baseFloor, Math.min(lvSnap0, vlvSnap0) - 24.0);
            vBound = Math.max(vBound, Math.min(VALLEY_MAX, pl.amax + Math.max(wub + wub * 2.2 + Math.max((ch.depth + (!Double.isNaN(pc.tMouth) ? 2.2 : 0.0)) / 0.649, Math.max(0, h1q - lvMinBound) / 0.45), FJORD_MIN_HALF)));
        }
        if (Math.min(d, vd) / vBound >= 1.000001) return false;
        ch.rawLevel = lv;
        ch.level = lvSnap0;
        ch.vlevel = vlvSnap0;
        ch.fj = chFj;
        ch.fjordSill = applyFjordSill(pc, ch, ch.fj, t);
        double backNorm = 0.0;
        if (backPlane > 0.0) {
            double b = Math.min(backPlane, Math.min(d, vdRaw));
            if (b > 0.0) {
                double bRamp = sstep01((b - 20.0) / 28.0);
                double steepW = (pc.taper == 1 || pc.taper == 2) ? 1.0
                    : Math.max(bRamp, Math.max(sstep01((pc.fallDrop - 2.0) / 8.0), sstep01((pc.segSlope - 0.025) / 0.065)));
                double sBack = pc.karstResurg ? 0.38
                    : ((0.16 + 0.10 * pc.arid) + ((0.92 + 0.43 * pc.arid) - (0.16 + 0.10 * pc.arid)) * steepW);
                double kBack = pc.karstResurg ? 12.0 : (18.0 - 12.0 * steepW);
                double backRise = sBack * (b * b) / (b + kBack);
                double lvRef = Double.isNaN(vlvSnap0) ? lvSnap0 : Math.min(lvSnap0, vlvSnap0);
                double backSpan = Math.max(24.0, h1q - (lvRef - ch.depth - 2.0));
                backNorm = backRise / backSpan;
                if (backNorm >= 1.000001) return false;
            }
        }
        ch.endFade = endFade;
        double rawNorm = Math.max(Math.min(d, vd) / valleyHalfWidth(ch, h1q), backNorm);
        double norm = endFade < 1.0 && rawNorm < 1.0 ? rawNorm + (1.0 - rawNorm) * (1.0 - endFade) : rawNorm;
        return norm <= 1.0;
    }

    /** 0132 A3 湿节点预筛：节点中心 ±reach 内是否存在非干河段折线（跳过远离河道的 25 点采样）。 */
    public static boolean mayHaveChannelWaterNear(double x0, double z0, double reach) {
        State st = state();
        Piece[] win = window(st, cellX(x0), cellZ(z0));
        if (win.length == 0) return false;
        for (Piece pc : win) {
            if (piecePolylineWithin(pc, x0, z0, reach)) return true;
        }
        return false;
    }

    /** 0132 A3 湿节点 5x5 网格批量粗查询：共享节点中心 window 与候选筛选，避免 25 次独立查询。 */
    public static boolean isGridWetCoarse(double x0, double z0, int samples, double step, double pad) {
        State st = state();
        if (pieceSink != null) {
            double deltaMaxSink = Math.max(96.0, Math.hypot(samples * step, samples * step) + 64.0);
            if (!mayHaveChannelWaterNear(x0, z0, pad + deltaMaxSink)) return false;
            if (isChannelWetCoarse(x0, z0, pad)) return true;
            for (int a = -samples; a <= samples; a++) {
                for (int b = -samples; b <= samples; b++) {
                    if (a == 0 && b == 0) continue;
                    if (isChannelWetCoarse(x0 + a * step, z0 + b * step, pad)) return true;
                }
            }
            return false;
        }
        int cx0 = cellX(x0), cz0 = cellZ(z0);
        Piece[] win0 = window(st, cx0, cz0);
        if (win0.length == 0) return false;
        double deltaMax = Math.max(96.0, Math.hypot(samples * step, samples * step) + 64.0);
        double reach = pad + deltaMax;
        Piece firstCand = null;
        Piece[] cand = null;
        int nCand = 0;
        for (Piece pc : win0) {
            if (!piecePolylineWithin(pc, x0, z0, reach)) continue;
            if (nCand == 0) {
                firstCand = pc;
                nCand = 1;
            } else {
                if (cand == null) {
                    cand = new Piece[win0.length];
                    cand[0] = firstCand;
                }
                cand[nCand++] = pc;
            }
        }
        if (nCand == 0) return false;
        double[] bz = new double[2];
        double[] h1q = {Double.NEGATIVE_INFINITY};
        if (nCand == 1) {
            if (isPieceWetCoarse(st, firstCand, x0, z0, x0, z0, pad, bz, h1q)) return true;
        } else {
            for (int i = 0; i < nCand; i++) {
                if (isPieceWetCoarse(st, cand[i], x0, z0, x0, z0, pad, bz, h1q)) return true;
            }
        }
        double deltaMax2 = deltaMax * deltaMax;
        for (int a = -samples; a <= samples; a++) {
            double px = x0 + a * step;
            for (int b = -samples; b <= samples; b++) {
                if (a == 0 && b == 0) continue;
                double pz = z0 + b * step;
                int cx = cellX(px), cz = cellZ(pz);
                h1q[0] = Double.NEGATIVE_INFINITY;
                double dx0 = px - x0, dz0 = pz - z0;
                if (cx == cx0 && cz == cz0 && dx0 * dx0 + dz0 * dz0 <= deltaMax2) {
                    if (nCand == 1) {
                        if (isPieceWetCoarse(st, firstCand, px, pz, px, pz, pad, bz, h1q)) return true;
                    } else {
                        for (int i = 0; i < nCand; i++) {
                            if (isPieceWetCoarse(st, cand[i], px, pz, px, pz, pad, bz, h1q)) return true;
                        }
                    }
                } else {
                    Piece[] win = (cx == cx0 && cz == cz0) ? win0 : window(st, cx, cz);
                    if (win.length == 0 || !mayHitWetChannelInWin(px, pz, win, pad)) continue;
                    for (Piece pc : win) {
                        if (isPieceWetCoarse(st, pc, px, pz, px, pz, pad, bz, h1q)) return true;
                    }
                }
            }
        }
        return false;
    }

    /** 探针（0063l D5 证据）：等高线连通域 [SHORE 缓存条数, 下降链执行次数]。 */
    public static double[] shoreInfo() {
        return LakeShore.info();
    }

    /** 0132 仅返回粗格 (cx, cz) 累积流量 q（复用 cell()/CMEMO 缓存，免 cellInfo 的 double[7] 分配）。 */
    public static double cellQ(int cx, int cz) {
        State st = state();
        HCell c = st.cells.get(key(cx, cz));
        if (c != null) return c.q;
        double h = height(st, cx, cz);
        if (h < SEA) return 0.0;
        if (!drainsRaw(st, cx, cz) && isLakeCell(st, cx, cz, h, fillLevel(st, cx, cz))) return 0.0;
        if (d8(st, cx, cz, h) < 0) return 0.0;
        return flow(st, cx, cz);
    }

    /** 判断 (wx, wz) 周围 radius 格内是否存在干支流汇合点 jn 或除宿主主线外的其他河流支段（供牛轭湖全域避让汇流）。 */
    public static boolean hasRiverConfluenceOrBranchNear(double wx, double wz, double hostX, double hostZ, double radius) {
        State st = state();
        double qx = wx, qz = wz;
        double hx = hostX, hz = hostZ;
        int cx = cellX(wx), cz = cellZ(wz);
        Piece[] win = window(st, cx, cz);
        double r2 = radius * radius;
        double[] tmpOut = new double[2];
        // 找到离宿主点最近的直线主 Piece，用以排除主机自身上下游正常延续，但严查一切支流与 jn 汇流点
        Piece hostPc = null;
        double hostD2 = Double.POSITIVE_INFINITY;
        for (Piece p : win) {
            if (p.offshore || p.pl == null) continue;
            closestOnPoly(p.pl, hx, hz, tmpOut);
            if (tmpOut[0] < hostD2) { hostD2 = tmpOut[0]; hostPc = p; }
        }
        for (Piece p : win) {
            if (p.offshore || p.pl == null) continue;
            Poly pl = p.pl;
            if (p.jn != null) {
                for (int j = 0; j < p.jn.length; j += 2) {
                    double jt = p.jn[j];
                    int k = Math.min(pl.xs.length - 1, Math.max(0, (int) Math.round(jt * (pl.xs.length - 1))));
                    double dx = pl.xs[k] - qx, dz = pl.zs[k] - qz;
                    if (dx * dx + dz * dz <= r2) return true;
                }
            }
            if (p == hostPc) continue;
            // 若该段为外部支流（与宿主不首尾相接，或本身为分支段 taper != 0），距离靠近即触发隔离
            boolean isContinuation = hostPc != null && p.taper == 0 && (
                Math.hypot(p.p2x - hostPc.p0x, p.p2z - hostPc.p0z) < 12.0
                || Math.hypot(p.p0x - hostPc.p2x, p.p0z - hostPc.p2z) < 12.0);
            if (isContinuation) continue;
            if (qx < pl.minX - radius || qx > pl.maxX + radius || qz < pl.minZ - radius || qz > pl.maxZ + radius) continue;
            closestOnPoly(pl, qx, qz, tmpOut);
            if (tmpOut[0] <= r2) return true;
        }
        return false;
    }

    /** 真冲积平原河曲截弯取直导出的原始古河曲环数据（供 {@code Oxbows} 直接生成 0 代牛轭湖与同漫滩多代淤塞疤痕）。 */
    public static final class OxbowCutoff {
        public final double[] rawX, rawZ;
        public final double orient, w, lv, lvDrop, lwMid, q, sedFlux, cutoffAge;
        public final double midX, midZ, upX, upZ, upTx, upTz, dnX, dnZ, dnTx, dnTz;
        public final double neckMidX, neckMidZ, outNx, outNz, lobeDepth, neckDist, loopArcLen;
        public final double t0, t1, tMid;

        OxbowCutoff(double[] rawX, double[] rawZ, double orient, double w, double lv, double lvDrop, double lwMid,
                    double q, double sedFlux, double cutoffAge,
                    double midX, double midZ, double upX, double upZ, double upTx, double upTz,
                    double dnX, double dnZ, double dnTx, double dnTz,
                    double neckMidX, double neckMidZ, double outNx, double outNz,
                    double lobeDepth, double neckDist, double loopArcLen, double t0, double t1, double tMid) {
            this.rawX = rawX; this.rawZ = rawZ; this.orient = orient;
            this.w = w; this.lv = lv; this.lvDrop = lvDrop; this.lwMid = lwMid;
            this.q = q; this.sedFlux = sedFlux; this.cutoffAge = cutoffAge;
            this.midX = midX; this.midZ = midZ;
            this.upX = upX; this.upZ = upZ; this.upTx = upTx; this.upTz = upTz;
            this.dnX = dnX; this.dnZ = dnZ; this.dnTx = dnTx; this.dnTz = dnTz;
            this.neckMidX = neckMidX; this.neckMidZ = neckMidZ; this.outNx = outNx; this.outNz = outNz;
            this.lobeDepth = lobeDepth; this.neckDist = neckDist; this.loopArcLen = loopArcLen;
            this.t0 = t0; this.t1 = t1; this.tMid = tMid;
        }
    }

    private static final OxbowCutoff[] NO_OXBOW_CUTOFFS = new OxbowCutoff[0];

    /**
     * 检索中心点落入格元 {@code [gx*grid, (gx+1)*grid) × [gz*grid, (gz+1)*grid)} 内的所有真冲积平原颈缩截弯古河曲环。
     */
    public static OxbowCutoff[] oxbowCutoffsInGrid(int gx, int gz, double grid) {
        State st = state();
        double xMin = gx * grid, xMax = xMin + grid, zMin = gz * grid, zMax = zMin + grid;
        double cxR = xMin + 0.5 * grid, czR = zMin + 0.5 * grid;
        int hcx = cellX(cxR), hcz = cellZ(czR);
        boolean possible = false;
        for (int dz = -1; dz <= 1 && !possible; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                double h = height(st, hcx + dx, hcz + dz);
                if (h >= SEA - 2 && h <= 145) { possible = true; break; }
            }
        }
        if (!possible) return NO_OXBOW_CUTOFFS;
        Piece[] win = window(st, hcx, hcz);
        java.util.ArrayList<OxbowCutoff> out = null;
        double[] tmpOut = new double[2];
        double[] hydOx = new double[3];
        java.util.HashSet<Poly> seenPolys = null;
        java.util.HashSet<CutoffRaw> seenCutoffs = null;
        for (Piece pc : win) {
            if (pc.wash || pc.offshore || pc.taper != 0 || pc.pl == null || pc.pl.cutoffs.length == 0) continue;
            if (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) continue;
            if (seenPolys == null) seenPolys = new java.util.HashSet<>();
            if (!seenPolys.add(pc.pl)) continue;
            for (CutoffRaw cr : pc.pl.cutoffs) {
                if (cr.midX < xMin || cr.midX >= xMax || cr.midZ < zMin || cr.midZ >= zMax) continue;
                if (seenCutoffs == null) seenCutoffs = new java.util.HashSet<>();
                if (!seenCutoffs.add(cr)) continue;
                if (Double.isNaN(cr.lv) && !Double.isNaN(pc.tMouth) && cr.t1 > pc.tMouth - 0.15) continue;
                double lvRawMid = Double.isFinite(cr.lv) ? cr.lv : quadLevel(pc.l0, pc.l1, pc.l2, cr.tMid);
                double lvDrop = Double.isFinite(cr.lvDrop) ? cr.lvDrop
                    : Math.abs(quadLevel(pc.l0, pc.l1, pc.l2, cr.t0) - quadLevel(pc.l0, pc.l1, pc.l2, cr.t1));
                if (lvDrop > 2.6) continue;
                double lv = seaSnap(lvRawMid);
                if (lv < 64.2 || lv > 118.0) continue;
                double q = Double.isFinite(cr.q) ? cr.q : qAt(cr.tMid, pc.q0, pc.q1, pc.q2, pc.jn);
                double sf = Double.isFinite(cr.sedFlux) ? cr.sedFlux : pc.sedFlux;
                double tEval = Double.isFinite(cr.lv) ? 0.5 : cr.tMid;
                evalPieceHydraulics(pc, tEval, q, 0.0, lvRawMid, 1.0 - cr.lwMid, 0.0, 0.0, 1.0, 0.0, false, hydOx);
                double w = hydOx[0];
                if (w < 4.5) continue;
                if (cutoffNearConflict(win, pc, cr, w, tmpOut)) continue;
                if (out == null) out = new java.util.ArrayList<>(2);
                out.add(new OxbowCutoff(
                    cr.rawX, cr.rawZ, cr.orient, w, lv, lvDrop, cr.lwMid, q, sf, cr.cutoffAge,
                    cr.midX, cr.midZ, cr.upX, cr.upZ, cr.upTx, cr.upTz,
                    cr.dnX, cr.dnZ, cr.dnTx, cr.dnTz,
                    cr.neckMidX, cr.neckMidZ, cr.outNx, cr.outNz,
                    cr.lobeDepth, cr.neckDist, cr.loopArcLen, cr.t0, cr.t1, cr.tMid
                ));
            }
        }
        if (out == null || out.isEmpty()) return NO_OXBOW_CUTOFFS;
        if (out.size() > 1) {
            out.sort((a, b) -> {
                int cmp = Double.compare(b.loopArcLen / Math.max(1.0, b.neckDist), a.loopArcLen / Math.max(1.0, a.neckDist));
                if (cmp != 0) return cmp;
                cmp = Double.compare(a.midX, b.midX);
                return cmp != 0 ? cmp : Double.compare(a.midZ, b.midZ);
            });
        }
        return out.toArray(new OxbowCutoff[0]);
    }

    private static boolean cutoffNearConflict(Piece[] win, Piece hostPc, CutoffRaw cr, double hostW, double[] tmpOut) {
        double pad = 115.0;
        for (Piece other : win) {
            if (other.offshore || other.pl == null) continue;
            Poly opl = other.pl;
            if (other.jn != null) {
                for (int j = 0; j < other.jn.length; j += 2) {
                    double jt = other.jn[j];
                    int k = Math.min(opl.xs.length - 1, Math.max(0, (int) Math.round(jt * (opl.xs.length - 1))));
                    double jx = opl.xs[k], jz = opl.zs[k];
                    double dApex2 = (jx - cr.midX) * (jx - cr.midX) + (jz - cr.midZ) * (jz - cr.midZ);
                    double dNeck2 = (jx - cr.neckMidX) * (jx - cr.neckMidX) + (jz - cr.neckMidZ) * (jz - cr.neckMidZ);
                    if (dApex2 < 110.0 * 110.0 || dNeck2 < 105.0 * 105.0) return true;
                }
            }
            if (other == hostPc) continue;
            boolean isCont = other.taper == 0 && (
                Math.hypot(other.p2x - hostPc.p0x, other.p2z - hostPc.p0z) < 12.0
                || Math.hypot(other.p0x - hostPc.p2x, other.p0z - hostPc.p2z) < 12.0);
            if (isCont) continue;
            if (cr.maxX < opl.minX - pad || cr.minX > opl.maxX + pad || cr.maxZ < opl.minZ - pad || cr.minZ > opl.maxZ + pad) continue;
            int stepK = Math.max(1, cr.rawX.length / 8);
            int kStart = Math.max(1, cr.rawX.length / 6);
            int kEnd = Math.min(cr.rawX.length - 2, (cr.rawX.length * 5) / 6);
            for (int k = kStart; k <= kEnd; k += stepK) {
                closestOnPoly(opl, cr.rawX[k], cr.rawZ[k], tmpOut);
                if (tmpOut[0] < 95.0 * 95.0) return true;
            }
        }
        return false;
    }

    /**
     * 截弯取直重构：返回格内最具代表性的真冲积平原颈缩截弯古河曲锚点（兼容旧 16 元数组签名），无则返回 {@code null}。
     */
    public static double[] oxbowBendAt(int gx, int gz, double grid) {
        OxbowCutoff[] cuts = oxbowCutoffsInGrid(gx, gz, grid);
        if (cuts.length == 0) return null;
        OxbowCutoff c = cuts[0];
        double dx = c.dnX - c.upX, dz = c.dnZ - c.upZ;
        double dl = Math.hypot(dx, dz);
        double tx = dl > 1e-6 ? dx / dl : c.upTx;
        double tz = dl > 1e-6 ? dz / dl : c.upTz;
        return new double[]{
            c.midX, c.midZ, tx, tz, c.outNx, c.outNz, c.w, c.lv,
            c.upX, c.upZ, c.upTx, c.upTz, c.dnX, c.dnZ, c.dnTx, c.dnTz
        };
    }

    // ===== 求解器 =====

    static final int[][] NEIGHBORS = {
        {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    static long key(int cx, int cz) { return com.wegener.util.HashKeys.of(cx, cz); }   // 0080f：混合键（桶均匀）

    /** 未混合的打包（可反解；湖 BFS 队列用）。 */
    static long rawKey(int cx, int cz) { return ((long) cz << 32) ^ (cx & 0xFFFFFFFFL); }

    /** 0080s 粗格若为湿湖则其湖面，否则 NaN——与 solve() 的湖判定同式（纯地形函数，无 CELLS 依赖）。 */
    static double lakeLevelOf(int cx, int cz) {
        return lakeLevelOf(state(), cx, cz);
    }

    static double lakeLevelOf(State st, int cx, int cz) {
        long k = key(cx, cz);
        Double cached = st.lakeLv.get(k);
        if (cached != null) return cached;
        double h = height(st, cx, cz);
        double res;
        if (h < SEA) {
            res = Double.NaN;
        } else {
            double fill = fillLevel(st, cx, cz);
            if (!isLakeCell(st, cx, cz, h, fill)) {
                res = Double.NaN;
            } else {
                BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
                res = eb.dry() ? Double.NaN : eb.eqLevel();
            }
        }
        if (st.lakeLv.size() > CACHE_MAX) st.lakeLv.clear();
        st.lakeLv.put(k, res);
        return res;
    }

    static double dryLakeLevelOf(State st, int cx, int cz) {
        long k = key(cx, cz);
        Double cached = st.dryLakeLv.get(k);
        if (cached != null) return cached;
        double h = height(st, cx, cz);
        double res;
        if (h < SEA) {
            res = Double.NaN;
        } else {
            double fill = fillLevel(st, cx, cz);
            if (!isLakeCell(st, cx, cz, h, fill)) {
                res = Double.NaN;
            } else {
                BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
                res = eb.dry() ? fill : Double.NaN;
            }
        }
        if (st.dryLakeLv.size() > CACHE_MAX) st.dryLakeLv.clear();
        st.dryLakeLv.put(k, res);
        return res;
    }

    /** 统一单遍水量收支裁定的溢出湿湖溢流口判定：非干盐湖、Q_out > 0 且本粗格即为规范溢出格。 */
    static boolean isExorheicWetLakeCell(State st, int cx, int cz) {
        double h = height(st, cx, cz);
        if (h < SEA || drainsRaw(st, cx, cz)) return false;
        double fill = fillLevel(st, cx, cz);
        if (!isLakeCell(st, cx, cz, h, fill)) return false;
        BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
        return !eb.dry() && eb.qOut() > 0.0 && rawKey(cx, cz) == eb.spillKey();
    }

    private static TileState ensureTile(State st, int tx, int tz) {
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        TileState ts = st.tiles;
        if (ts.tiles.containsKey(tk)) return ts;
        return computeTile(st, tx, tz);
    }

    /** 找出经 D8 溢出至 (cx,cz) 的最大流量湿湖溢流邻格在 d8InMask 中的方向下标，无则 -1。 */
    static int findSpillingLakeNeighbor(State st, int cx, int cz) {
        int bestU = -1;
        double bestQ = -Double.MAX_VALUE;
        for (int u = 0; u < 8; u++) {
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            Integer cd = st.d8.get(key(ux, uz));
            if (cd != null && cd != u) continue;
            double uh = height(st, ux, uz);
            if (uh < SEA || drainsRaw(st, ux, uz)) continue;
            if (!isExorheicWetLakeCell(st, ux, uz)) continue;
            if (cd == null && d8(st, ux, uz, uh) != u) continue;
            double uq = flow(st, ux, uz);
            if (uq < SUSTAIN_Q) continue;
            if (uq > bestQ) {
                bestQ = uq;
                bestU = u;
            }
        }
        return bestU;
    }

    /**
     * 若粗格 (cx, cz) 是独立河流源头（常流河且无上游河道/湖泊溢流），返回 {hx, hz, nAngs, ang0, ang1, ang2, level}；
     * 否则返回 null。供小溪层沿其上游 D8 入流方向生成 2–3 条汇源支流，避免大河凭空出现。
     */
    public static double[] headwaterInCell(int cx, int cz) {
        State st = state();
        long ck = key(cx, cz);
        double[] cached = st.headwaters.get(ck);
        if (cached != null) return cached == NO_HEADWATER ? null : cached;
        HCell c = cell(st, cx, cz);
        double[] res = NO_HEADWATER;
        if (c.river && !c.wash && c.dir >= 0 && c.dir <= 7 && findSpillingLakeNeighbor(st, cx, cz) < 0) {
            int mask = d8InMask(st, cx, cz);
            boolean hasUpRiver = false;
            int cnt = 0;
            double[] candAng = new double[8];
            double[] candQ = new double[8];
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                HCell up = cell(st, ux, uz);
                if (((up.river && !up.wash) || up.karst) && up.dir == u) {
                    hasUpRiver = true;
                    break;
                }
                candAng[cnt] = Math.atan2(-NEIGHBORS[u][1], -NEIGHBORS[u][0]);
                candQ[cnt] = flow(st, ux, uz);
                cnt++;
            }
            if (!hasUpRiver) {
                for (int i = 0; i < cnt; i++) {
                    for (int j = i + 1; j < cnt; j++) {
                        if (candQ[j] > candQ[i]) {
                            double tq = candQ[i]; candQ[i] = candQ[j]; candQ[j] = tq;
                            double ta = candAng[i]; candAng[i] = candAng[j]; candAng[j] = ta;
                        }
                    }
                }
                double dnAng = Math.atan2(NEIGHBORS[c.dir][1], NEIGHBORS[c.dir][0]);
                double upBase = dnAng + Math.PI;
                int target = (cnt >= 2 || height(st, cx, cz) >= 110.0) ? 3 : 2;
                double[] angs = new double[3];
                int nOut = 0;
                for (int i = 0; i < cnt && nOut < target; i++) {
                    boolean sepOk = true;
                    for (int k = 0; k < nOut; k++) {
                        double diff = Math.abs(Math.atan2(Math.sin(candAng[i] - angs[k]), Math.cos(candAng[i] - angs[k])));
                        if (diff < 0.45) { sepOk = false; break; }
                    }
                    if (sepOk) angs[nOut++] = candAng[i];
                }
                double[] fallbacks = {upBase, upBase + 0.65, upBase - 0.65, upBase + 1.15, upBase - 1.15};
                for (double fa : fallbacks) {
                    if (nOut >= target) break;
                    boolean sepOk = true;
                    for (int k = 0; k < nOut; k++) {
                        double diff = Math.abs(Math.atan2(Math.sin(fa - angs[k]), Math.cos(fa - angs[k])));
                        if (diff < 0.45) { sepOk = false; break; }
                    }
                    if (sepOk) angs[nOut++] = fa;
                }
                double[] rw = null;
                Piece[] pcs = cellPieces(st, cx, cz);
                for (Piece pc : pcs) {
                    if (pc.isHead && !pc.wash && pc.pl != null && pc.pl.xs.length >= 2) {
                        rw = unwarp(st, pc.pl.xs[0], pc.pl.zs[0]);
                        double[] rw1 = unwarp(st, pc.pl.xs[1], pc.pl.zs[1]);
                        double ddx = rw1[0] - rw[0], ddz = rw1[1] - rw[1];
                        if (ddx * ddx + ddz * ddz > 1e-6) {
                            dnAng = Math.atan2(ddz, ddx);
                        }
                        break;
                    }
                }
                if (rw == null) {
                    for (Piece pc : pcs) {
                        if (!pc.wash && pc.pl != null && pc.pl.xs.length >= 2) {
                            int mid = pc.pl.xs.length / 2;
                            rw = unwarp(st, pc.pl.xs[mid], pc.pl.zs[mid]);
                            int prev = Math.max(0, mid - 1);
                            int next = Math.min(pc.pl.xs.length - 1, mid + 1);
                            double[] rA = unwarp(st, pc.pl.xs[prev], pc.pl.zs[prev]);
                            double[] rB = unwarp(st, pc.pl.xs[next], pc.pl.zs[next]);
                            double ddx = rB[0] - rA[0], ddz = rB[1] - rA[1];
                            if (ddx * ddx + ddz * ddz > 1e-6) {
                                dnAng = Math.atan2(ddz, ddx);
                            }
                            break;
                        }
                    }
                }
                if (rw == null) {
                    rw = unwarp(st, cellCenter(cx), cellCenter(cz));
                }
                res = new double[]{rw[0], rw[1], nOut, angs[0], angs[1], angs[2], c.level, dnAng};
            }
        }
        if (st.headwaters.size() > CACHE_MAX) st.headwaters.clear();
        double[] prev = st.headwaters.putIfAbsent(ck, res);
        double[] out = prev != null ? prev : res;
        return out == NO_HEADWATER ? null : out;
    }

    /** 0080s 线程内直接映射小缓存（256 槽）：水文格求解后不变（字段只在构造时写），换种子按代号作废。热路径剖析 cell 查表 ~4%。 */
    private static final class CMemo {
        final long[] k = new long[512];
        final HCell[] v = new HCell[512];
        long gen = -1;
        final long[] fhQx = new long[1024], fhQz = new long[1024];
        final double[] fhV = new double[1024];
        final boolean[] fhOk = new boolean[1024];
        final long[] phXk = new long[4096], phZk = new long[4096];
        final double[] phV = new double[4096];
        final boolean[] phOk = new boolean[4096];
        final long[] blK = new long[32];
        final double[] blV = new double[32];
        final boolean[] blOk = new boolean[32];
        final long[] chQx = new long[1024], chQz = new long[1024];
        final Object[] chV = new Object[1024];
        final double[] crossOut = new double[3];
        final double[] basinEqOut = new double[1];
        final double[] wbOut = new double[5];
        final double[] hydOut = new double[4];
        final double[] hydVOut = new double[3];
    }
    private static final ThreadLocal<CMemo> CMEMO = ThreadLocal.withInitial(CMemo::new);

    private static int slot128(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 1023;
    }

    private static int slot1024(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 4095;
    }

    private static CMemo cmemo(State st) {
        CMemo m = CMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.fhOk, false);
            java.util.Arrays.fill(m.phOk, false);
            java.util.Arrays.fill(m.blOk, false);
            java.util.Arrays.fill(m.chV, null);
            m.gen = st.epoch;
        }
        return m;
    }

    static HCell cell(int cx, int cz) {
        return cell(state(), cx, cz);
    }

    static HCell cell(State st, int cx, int cz) {
        CMemo m = cmemo(st);
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 511;
        HCell hit = m.v[slot];
        if (hit != null && m.k[slot] == kk) return hit;
        HCell c = cellSlow(st, cx, cz);
        m.k[slot] = kk;
        m.v[slot] = c;
        return c;
    }

    private static HCell cellSlow(State st, int cx, int cz) {
        HCell c = st.cells.get(key(cx, cz));
        if (c != null) return c;
        // 0066：CELLS/Q 是**有记忆的状态**（solvePit 会逐出重淹、改写湖岸受水格），中途整表清空会让
        // 同一列因“探索距离/缓存压力”算出不同水位与流量——P6 直接破。故不再自动清表，只随种子切换失效。
        // 量级：300k 格 ≈ 512×512×300k ≈ 280 km 见方的探索面，实际存档远达不到；纯函数表各自有上限。
        return solve(st, cx, cz);
    }

    private static HCell solve(State st, int cx, int cz) {
        double h = height(st, cx, cz);
        if (h < SEA) {
            InlandBasinState ibs = inlandBasinState(st, cx, cz);
            double seaAnchor = ibs.kind() != INLAND_NONE ? ibs.eqLevel() : SEA;
            return store(st, new HCell(-1, 0, seaAnchor, false, false, false), cx, cz);
        }
        // 0069 B′：**湖的存在性是纯地形函数**——填充面 fillLevel > 自身高度即湖格。
        // 不再靠"谁先泛洪到"（那会让同一格在两种生成顺序下被河链或湖泛洪认领）。
        double fill = fillLevel(st, cx, cz);
        if (isLakeCell(st, cx, cz, h, fill)) {
            BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
            return store(st, new HCell(-2, 0, eb.dry() ? fill : eb.eqLevel(), false, true, eb.dry()), cx, cz);
        }
        int dir = d8(st, cx, cz, h);
        if (dir < 0) return store(st, new HCell(-2, 0, h, false, true, true), cx, cz);   // 兜底（理论到不了）
        // 0069：**链式求解**——沿 D8 收集整条未解链，走到锚点（已解格/海/湖），再从最下游倒推逐格定水位。
        // 链上每格只用**它的直接下游** → 结果只由地形决定，与查询顺序无关。
        var chain = new java.util.ArrayList<long[]>();   // {x, z, dir, qBits}
        int x = cx, z = cz;
        double anchor;
        int guard = 0;
        double[] qrOut = new double[1];
        while (true) {
            HCell s = st.cells.get(key(x, z));
            if (s != null) {
                if (chain.isEmpty()) return s;
                anchor = downLevelOf(s);
                break;
            }
            double hh = height(st, x, z);
            if (hh < SEA) {
                InlandBasinState ibs = inlandBasinState(st, x, z);
                double seaAnchor = ibs.kind() != INLAND_NONE ? ibs.eqLevel() : SEA;
                if (chain.isEmpty()) return store(st, new HCell(-1, 0, seaAnchor, false, false, false), x, z);
                anchor = seaAnchor;
                break;
            }
            double fl = fillLevel(st, x, z);
            if (isLakeCell(st, x, z, hh, fl)) {   // 下游是湖（纯函数判定，不依赖是否已入库）
                BasinBalance eb = lakeBasinBalance(st, x, z, fl);
                double lv = eb.dry() ? fl : eb.eqLevel();
                HCell lc = store(st, new HCell(-2, 0, lv, false, true, eb.dry()), x, z);
                if (chain.isEmpty()) return lc;
                anchor = lv;
                break;
            }
            int dd = d8(st, x, z, hh);
            if (dd < 0) {
                if (chain.isEmpty()) return store(st, new HCell(-2, 0, hh, false, true, true), x, z);
                anchor = hh;
                break;
            }
            // 0132 非河格水位恒 NaN（不用 downLevel），当场入库并切断下游河链——不再为边坡非河小格追到海口解整条干流
            HCell nr = solveNonRiverOrNull(st, x, z, dd, hh, qrOut);
            if (nr != null) {
                if (chain.isEmpty()) return nr;
                anchor = Double.NaN;
                break;
            }
            chain.add(new long[]{x, z, dd, Double.doubleToRawLongBits(qrOut[0])});
            x += NEIGHBORS[dd][0];
            z += NEIGHBORS[dd][1];
            if (++guard > CHAIN_MAX) { anchor = SEA; break; }   // 防环/极平地形兜底
        }
        HCell root = null;
        for (int i = chain.size() - 1; i >= 0; i--) {
            long[] e = chain.get(i);
            HCell solved = solveRiver(st, (int) e[0], (int) e[1], (int) e[2], Double.longBitsToDouble(e[3]), anchor);
            if (i == 0) root = solved;
            anchor = downLevelOf(solved);
        }
        return root;
    }

    private static final ThreadLocal<java.util.HashSet<Long>> ACTIVE_FINE_CLUSTERS =
        ThreadLocal.withInitial(java.util.HashSet::new);

    private static double cellRiftStrength(int cx, int cz) {
        double ccx = cellCenter(cx), ccz = cellCenter(cz);
        double[] tg = MacroTerrain.geology(ccx, ccz);
        double riftN = Math.min(1.0, Math.max(0.0, tg[14] / 38.0));
        double brN = Math.min(1.0, Math.max(0.0, tg[5] / 65.0));
        return Math.max(riftN,
            Math.max(Math.round(tg[8]) == 5 ? 0.85 : 0.0,
                     Math.max(0.8 * brN, 0.85 * tg[18])));
    }

    /**
     * 纯地形候选湖格判据（Wave 4D / 分支 4 A1，P8 无环：绝不触发 flowPair 或 64m 细泛洪）：
     * 废除旧 LAKE_EXO_MAX=2 / LAKE_ENDO_MAX=4 / LAKE_AREA_K 网格数人为封杀，全部满足最小深度的闭合洼地
     * 统一交由 {@link #resolveFineLakeBasin} 的水量守恒（Q_in vs E_open）与出口水力下切（I vs ΔH）物理裁决；
     * 仅保留 {@link #LAKE_P8_SAFETY_CAP}（48 粗格）作为底层 P8 内存/BFS 防爆熔断上限（SPEC 第 3 类有界妥协）。
     */
    static boolean isCandidateLakeCell(State st, int cx, int cz, double h, double fill) {
        if (h < SEA || fill <= h + 1e-9) return false;
        long k = key(cx, cz);
        TileState ts = st.tiles;
        BasinInfo info = ts.basinInfo.get(k);
        if (info == null) {
            int tx = Math.floorDiv(cx, TILE), tz = Math.floorDiv(cz, TILE);
            long tk = com.wegener.util.HashKeys.of(tx, tz);
            if (!ts.tiles.containsKey(tk)) {
                ts = computeTile(st, tx, tz);
            }
            info = ts.basinInfo.get(k);
            if (info == null) return false;
        }
        if (info.depth() < LAKE_MIN_DEPTH) return false;
        return info.size() <= LAKE_P8_SAFETY_CAP;
    }

    private static long[] collectCandidateBasinCells(State st, int cx, int cz, double fill) {
        final int scanCap = LAKE_P8_SAFETY_CAP;
        long[] buf = new long[scanCap];
        double[] fills = new double[scanCap];
        int head = 0, tail = 0;
        buf[tail] = rawKey(cx, cz);
        fills[tail] = fill;
        tail++;
        while (head < tail) {
            long rk = buf[head];
            double fB = fills[head];
            head++;
            int bx = (int) rk, bz = (int) (rk >> 32);
            boolean bRift = cellRiftStrength(bx, bz) >= 0.35;
            for (int d = 0; d < 8; d++) {
                int nx = bx + NEIGHBORS[d][0], nz = bz + NEIGHBORS[d][1];
                long nrk = rawKey(nx, nz);
                boolean seen = false;
                for (int i = 0; i < tail; i++) {
                    if (buf[i] == nrk) { seen = true; break; }
                }
                if (!seen) {
                    double nh = height(st, nx, nz);
                    if (nh >= SEA && !drainsRaw(st, nx, nz)) {
                        double nfill = fillLevel(st, nx, nz);
                        if (Math.abs(nfill - fB) <= 1.5 && isCandidateLakeCell(st, nx, nz, nh, nfill)) {
                            if (tail < scanCap) {
                                buf[tail] = nrk;
                                fills[tail] = nfill;
                                tail++;
                            }
                        }
                    }
                }
                if (bRift) {
                    double mh = height(st, nx, nz);
                    if (mh >= SEA && mh <= fB + 3.5) {
                        for (int d2 = 0; d2 < 8; d2++) {
                            int nnx = nx + NEIGHBORS[d2][0], nnz = nz + NEIGHBORS[d2][1];
                            long nnrk = rawKey(nnx, nnz);
                            boolean seen2 = false;
                            for (int i = 0; i < tail; i++) {
                                if (buf[i] == nnrk) { seen2 = true; break; }
                            }
                            if (seen2) continue;
                            double nnh = height(st, nnx, nnz);
                            if (nnh < SEA || drainsRaw(st, nnx, nnz)) continue;
                            double nnfill = fillLevel(st, nnx, nnz);
                            if (Math.abs(nnfill - fB) <= 2.5
                                    && mh <= Math.max(fB, nnfill) + 1.0
                                    && isCandidateLakeCell(st, nnx, nnz, nnh, nnfill)
                                    && cellRiftStrength(nnx, nnz) >= 0.35) {
                                if (tail < scanCap) {
                                    buf[tail] = nnrk;
                                    fills[tail] = nnfill;
                                    tail++;
                                }
                            }
                        }
                    }
                }
            }
        }
        java.util.Arrays.sort(buf, 0, tail);
        return java.util.Arrays.copyOf(buf, tail);
    }

    private static FineLakeBasin fineBasinCachedOrResolve(State st, int cx, int cz) {
        long k = key(cx, cz);
        FineLakeBasin cached = st.fineBasins.get(k);
        if (cached != null) return cached;
        double h = height(st, cx, cz);
        if (h < SEA || drainsRaw(st, cx, cz)) return NO_FINE_BASIN;
        double fill = fillLevel(st, cx, cz);
        return resolveFineLakeBasin(st, cx, cz, h, fill);
    }

    private static FineLakeBasin resolveFineLakeBasin(State st, int cx, int cz, double h, double fill) {
        long k = key(cx, cz);
        FineLakeBasin cached = st.fineBasins.get(k);
        if (cached != null) return cached;
        if (!isCandidateLakeCell(st, cx, cz, h, fill)) return NO_FINE_BASIN;

        long[] sKeys = collectCandidateBasinCells(st, cx, cz, fill);
        long anchorCluster = sKeys[0];
        java.util.HashSet<Long> active = ACTIVE_FINE_CLUSTERS.get();
        if (!active.add(anchorCluster)) return NO_FINE_BASIN;
        try {
            FineLakeBasin after = st.fineBasins.get(k);
            if (after != null) return after;

            int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE;
            int minCz = Integer.MAX_VALUE, maxCz = Integer.MIN_VALUE;
            java.util.HashSet<Long> sKeySet = new java.util.HashSet<>(sKeys.length * 2);
            for (long rk : sKeys) {
                sKeySet.add(rk);
                int bx = (int) rk, bz = (int) (rk >> 32);
                if (bx < minCx) minCx = bx;
                if (bx > maxCx) maxCx = bx;
                if (bz < minCz) minCz = bz;
                if (bz > maxCz) maxCz = bz;
            }
            int fx0 = (minCx - 1) * 8, fx1 = (maxCx + 2) * 8;
            int fz0 = (minCz - 1) * 8, fz1 = (maxCz + 2) * 8;
            int w = fx1 - fx0, gh = fz1 - fz0;
            if ((long) w * gh > 32_768L) {
                for (long rk : sKeys) {
                    long ck = key((int) rk, (int) (rk >> 32));
                    st.fineBasins.putIfAbsent(ck, NO_FINE_BASIN);
                    st.endoSlopeDir.putIfAbsent(ck, -10);
                }
                return NO_FINE_BASIN;
            }
            int n = w * gh;

            double[] hGrid = new double[n];
            double[] fFill = new double[n];
            boolean[] openSea = new boolean[n];
            boolean[] done = new boolean[n];
            int[] hIdx = new int[n];
            double[] hVal = new double[n];
            int hSz = 0;

            for (int j = 0; j < gh; j++) {
                double wz = (fz0 + j) * 64.0 + 32.0;
                boolean zEdge = j == 0 || j == gh - 1;
                int row = j * w;
                for (int i = 0; i < w; i++) {
                    double wx = (fx0 + i) * 64.0 + 32.0;
                    int idx = row + i;
                    double fh = preHydroHeight(wx, wz);
                    hGrid[idx] = fh;
                    boolean edge = zEdge || i == 0 || i == w - 1;
                    boolean seaPt = fh <= WET_SEA && isOpenOceanAt(wx, wz);
                    if (!edge && !seaPt) continue;
                    if (seaPt) openSea[idx] = true;
                    done[idx] = true;
                    fFill[idx] = fh;
                    int p = hSz++;
                    while (p > 0) {
                        int par = (p - 1) >>> 1;
                        if (hVal[par] <= fh) break;
                        hIdx[p] = hIdx[par];
                        hVal[p] = hVal[par];
                        p = par;
                    }
                    hIdx[p] = idx;
                    hVal[p] = fh;
                }
            }

            while (hSz > 0) {
                int idx = hIdx[0];
                int last = --hSz;
                if (last > 0) {
                    int kIdx = hIdx[last];
                    double kVal = hVal[last];
                    int p = 0, half = last >>> 1;
                    while (p < half) {
                        int ch = (p << 1) + 1;
                        if (ch + 1 < last && hVal[ch + 1] < hVal[ch]) ch++;
                        if (kVal <= hVal[ch]) break;
                        hIdx[p] = hIdx[ch];
                        hVal[p] = hVal[ch];
                        p = ch;
                    }
                    hIdx[p] = kIdx;
                    hVal[p] = kVal;
                }
                int ci = idx % w, cj = idx / w;
                double lv = fFill[idx];
                for (int d = 0; d < 8; d++) {
                    int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                    int nidx = nj * w + ni;
                    if (done[nidx]) continue;
                    done[nidx] = true;
                    double nh = hGrid[nidx];
                    double nl = Math.max(lv, nh);
                    fFill[nidx] = nl;
                    int p = hSz++;
                    while (p > 0) {
                        int par = (p - 1) >>> 1;
                        if (hVal[par] <= nl) break;
                        hIdx[p] = hIdx[par];
                        hVal[p] = hVal[par];
                        p = par;
                    }
                    hIdx[p] = nidx;
                    hVal[p] = nl;
                }
            }

            boolean[] seen = new boolean[n];
            int[] que = new int[n];
            java.util.Map<Long, FineLakeBasin> bestPerCell = new java.util.HashMap<>();
            java.util.List<int[]> compIdxList = new java.util.ArrayList<>();
            java.util.List<Double> compLSill = new java.util.ArrayList<>();

            for (int j = 0; j < gh; j++) {
                for (int i = 0; i < w; i++) {
                    int idx0 = j * w + i;
                    double f0 = fFill[idx0];
                    if (seen[idx0] || f0 <= hGrid[idx0] + 1e-4 || f0 <= SEA + 0.5 || openSea[idx0]) continue;
                    int qh = 0, qt = 0, inTargetCount = 0;
                    boolean hasOpenSea = false;
                    que[qt++] = idx0;
                    seen[idx0] = true;
                    while (qh < qt) {
                        int cidx = que[qh++];
                        if (openSea[cidx]) hasOpenSea = true;
                        int ci = cidx % w, cj = cidx / w;
                        int bx = Math.floorDiv(fx0 + ci, 8), bz = Math.floorDiv(fz0 + cj, 8);
                        if (sKeySet.contains(rawKey(bx, bz))) inTargetCount++;
                        for (int d = 0; d < 8; d++) {
                            int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                            if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                            int nidx = nj * w + ni;
                            if (seen[nidx] || fFill[nidx] <= hGrid[nidx] + 1e-4 || Math.abs(fFill[nidx] - f0) > 1e-4) continue;
                            seen[nidx] = true;
                            que[qt++] = nidx;
                        }
                    }
                    if (!hasOpenSea && inTargetCount >= 4 && qt >= 16) {
                        compIdxList.add(java.util.Arrays.copyOf(que, qt));
                        compLSill.add(f0);
                    }
                }
            }

            for (int cIdx = 0; cIdx < compIdxList.size(); cIdx++) {
                int[] compCells = compIdxList.get(cIdx);
                double lSill = compLSill.get(cIdx);
                int qt = compCells.length;
                double[] sortedH = new double[qt];
                double hMin = Double.POSITIVE_INFINITY;
                int minGridIdx = compCells[0];
                double pSum = 0.0, tSum = 0.0, pMmSum = 0.0, petMmSum = 0.0, rMmSum = 0.0, bLgmSum = 0.0;
                double maxRift = 0.0, sedSum = 0.0, mtnSum = 0.0, latSum = 0.0, baseSum = 0.0;
                int stride = Math.max(1, qt / 256);
                int gSamples = 0;
                int warmIceSamples = 0;
                double fineArea = AREA_UNIT / 64.0;
                double[] wb = cmemo(st).wbOut;
                java.util.HashSet<Long> compCoarseSet = new java.util.HashSet<>();
                java.util.HashSet<Long> compSKeys = new java.util.HashSet<>();

                for (int i = 0; i < qt; i++) {
                    int idx = compCells[i];
                    double fh = hGrid[idx];
                    sortedH[i] = fh;
                    if (fh < hMin) {
                        hMin = fh;
                        minGridIdx = idx;
                    }
                    int ci = idx % w, cj = idx / w;
                    int fx = fx0 + ci, fz = fz0 + cj;
                    long ck = rawKey(Math.floorDiv(fx, 8), Math.floorDiv(fz, 8));
                    compCoarseSet.add(ck);
                    if (sKeySet.contains(ck)) compSKeys.add(ck);
                    if (i % stride == 0) {
                        double wx = fx * 64.0 + 32.0, wz = fz * 64.0 + 32.0;
                        double pB = MacroClimate.precipitation(wx, wz);
                        MacroClimate.waterBalanceMmInto(wx, wz, lSill, wb);
                        double tB = wb[3];
                        pMmSum += wb[0];
                        petMmSum += wb[1];
                        rMmSum += wb[2];
                        pSum += pB;
                        tSum += tB;
                        if (tB <= 12.0) {
                            bLgmSum += MacroClimate.lgmGlacierMassBalance(wx, wz, lSill);
                        } else {
                            warmIceSamples++;
                        }
                        double[] tg = MacroTerrain.geology(wx, wz);
                        double riftN = Math.min(1.0, Math.max(0.0, tg[14] / 38.0));
                        double brN = Math.min(1.0, Math.max(0.0, tg[5] / 65.0));
                        double mtnN = Math.min(1.0, Math.max(0.0, tg[0] / 100.0));
                        double cr = Math.max(riftN,
                            Math.max(Math.round(tg[8]) == 5 ? 0.85 : 0.0,
                                     Math.max(0.8 * brN, 0.85 * tg[18])));
                        if (cr > maxRift) maxRift = cr;
                        double[] gq = com.wegener.terrain.Geology.fromGeology(tg, pB, tB);
                        baseSum += gq[com.wegener.terrain.Geology.BASEMENT];
                        sedSum += tg[2];
                        mtnSum += mtnN;
                        latSum += MacroClimate.geoLatitudeDeg(wz);
                        gSamples++;
                    }
                }
                java.util.Arrays.sort(sortedH);
                double invGs = 1.0 / Math.max(1, gSamples);
                double pMean = pSum * invGs, avgTemp = tSum * invGs;
                double avgSed = sedSum * invGs, avgMtn = mtnSum * invGs, avgLat = latSum * invGs, avgBase = baseSum * invGs;
                boolean glacial = avgTemp < 3.5 && (avgLat >= 46.0 || avgMtn >= 0.35 || lSill >= 115.0);

                java.util.List<Long> extList = new java.util.ArrayList<>();
                java.util.HashSet<Long> extSeen = new java.util.HashSet<>();
                for (long ck : compSKeys) {
                    int bx = (int) ck, bz = (int) (ck >> 32);
                    for (int d = 0; d < 8; d++) {
                        int ux = bx + NEIGHBORS[d][0], uz = bz + NEIGHBORS[d][1];
                        long urk = rawKey(ux, uz);
                        if (sKeySet.contains(urk) || !extSeen.add(urk)) continue;
                        if (flowsIntoTopo(st, ux, uz, bx, bz)) extList.add(urk);
                    }
                }
                extList.sort(Long::compare);
                double basinArid = sstep01((ENDORHEIC_P - pMean) / 0.06);
                double qExo = 0.0, sedExo = 0.0, qIceExo = 0.0;
                for (long urk : extList) {
                    double[] uqs = flowPair(st, (int) urk, (int) (urk >> 32));
                    double qCell = uqs[0];
                    double chTrans = qCell > WASH_Q ? sstep01((qCell - WASH_Q) / (RIVER_Q - WASH_Q)) : 0.0;
                    double deliver = 1.0 - basinArid * (1.0 - chTrans);
                    qExo += qCell * deliver;
                    sedExo += uqs[1] * deliver;
                    if (uqs.length > 5) qIceExo += uqs[5];
                }

                double qLandMean = (rMmSum * invGs) / MacroClimate.HYDRO_MM_UNIT;
                double pMeanMm = pMmSum * invGs;
                double petMeanMm = petMmSum * invGs;
                double eLandMean = Math.max(0.0, (pMeanMm - rMmSum * invGs) / MacroClimate.HYDRO_MM_UNIT);
                // Wave 4E (Branch 10): Bouchet-Morton 干热平流绿洲蒸发效应——湿润区维持 PAN_EVAP_K=1.10，干旱盆地平滑增至 1.55
                double aiBasin = pMeanMm / Math.max(15.0, petMeanMm);
                double panKEff = MacroClimate.PAN_EVAP_K + LAKE_ARID_EVAP_BONUS * sstep01((0.65 - aiBasin) / 0.50);
                double eOpenMean = (panKEff * petMeanMm) / MacroClimate.HYDRO_MM_UNIT;
                double dEvapMean = Math.max(1e-6, eOpenMean - eLandMean);
                double qDirect = qLandMean * qt * fineArea;
                double qTotLand = qDirect + qExo;
                double dECell = dEvapMean * fineArea;
                double dEFull = Math.max(1e-6, qt * dECell);
                double qNetFull = qTotLand - dEFull;
                boolean exo = qNetFull > 0.0;

                double eqLevel;
                boolean dry = false;
                boolean drained = false;
                double paleoFill = lSill;
                double playaEqLevel = Double.NaN;
                double playaCrustLevel = Double.NaN;
                if (!exo) {
                    double fEq = qTotLand / Math.max(1e-6, dECell);
                    int kLo = Math.max(0, Math.min(qt - 1, (int) Math.floor(fEq)));
                    int kHi = Math.min(qt - 1, kLo + 1);
                    double frac = Math.max(0.0, Math.min(1.0, fEq - kLo));
                    double hEqInterp = sortedH[kLo] + (sortedH[kHi] - sortedH[kLo]) * frac;
                    eqLevel = Math.max(SEA + 0.5, Math.min(lSill, hEqInterp));
                    double depthEq = eqLevel - hMin;
                    if (depthEq < 2.5 || qTotLand < 0.35) {
                        dry = true;
                        eqLevel = lSill;
                        int mFx = fx0 + minGridIdx % w, mFz = fz0 + minGridIdx / w;
                        double minWx = mFx * 64.0 + 32.0, minWz = mFz * 64.0 + 32.0;
                        double amp = MacroClimate.seasonalAmplitude(minWx, minWz);
                        double kSeason = 2.2 + 2.4 * sstep01((amp - 4.0) / 14.0);
                        double fCrust = Math.min(0.42 * qt, Math.max(fEq * kSeason, Math.min(0.16 * qt, 1.5 + 0.08 * Math.sqrt(qt))));
                        int cLo = Math.max(0, Math.min(qt - 1, (int) Math.floor(fCrust)));
                        int cHi = Math.min(qt - 1, cLo + 1);
                        double cFrac = Math.max(0.0, Math.min(1.0, fCrust - cLo));
                        double hCrustInterp = sortedH[cLo] + (sortedH[cHi] - sortedH[cLo]) * cFrac;
                        playaCrustLevel = Math.max(hMin + 0.85, Math.min(Math.min(lSill - 0.85, hMin + 4.8), hCrustInterp));
                        if (qTotLand >= 0.05 && depthEq >= 0.45 && lSill - hMin >= 2.2) {
                            double fBrineCap = Math.max(1.0, 0.22 * fCrust);
                            int bLo = Math.max(0, Math.min(qt - 1, (int) Math.floor(fBrineCap)));
                            int bHi = Math.min(qt - 1, bLo + 1);
                            double hBrineCap = sortedH[bLo] + (sortedH[bHi] - sortedH[bLo]) * Math.max(0.0, Math.min(1.0, fBrineCap - bLo));
                            double candEq = Math.min(hEqInterp, Math.min(playaCrustLevel - 0.90, hBrineCap));
                            int kCrustInit = Math.max(65, (int) Math.floor(playaCrustLevel));
                            int kBrineMin = Math.max(65, (int) Math.ceil(hMin + 0.05));
                            int kBrine = Math.min(kCrustInit - 1, Math.max(kBrineMin, (int) Math.floor(candEq)));
                            while (kBrine >= kBrineMin) {
                                int nB = 0, nC1 = 0;
                                double cTop = kBrine + 1.35;
                                for (int si = 0; si < qt; si++) {
                                    if (sortedH[si] <= kBrine + 0.05) nB++;
                                    if (sortedH[si] <= cTop) nC1++;
                                    else break;
                                }
                                if (nB >= 1 && nC1 >= 4 && nB <= Math.max(2, (int) Math.ceil(0.35 * nC1))
                                        && kBrine + 1.35 <= lSill - 0.85) {
                                    playaEqLevel = kBrine + 0.20;
                                    playaCrustLevel = kBrine + 1.35;
                                    break;
                                }
                                kBrine--;
                            }
                        }
                    }
                } else {
                    double qOut0 = qNetFull;
                    double baseInc = LAKE_INCISE_K * Math.pow(Math.max(0.5, qOut0), 0.45);
                    double protect = Math.max(0.15, (1.0 - LAKE_RIFT_PROTECT * maxRift) * (1.0 - 0.35 * avgBase) * (glacial ? 0.58 : 1.0));
                    double incise = baseInc * protect;
                    eqLevel = Math.max(SEA + 0.5, Math.min(lSill, lSill - incise));
                    if (eqLevel - hMin < 3.0) {
                        drained = true;
                    }
                }
                if (drained) continue;

                // Wave 4F (Branch 3): 严格热力学+水文地球化学门控——仅暖干强蒸发显著退缩内流湖归为咸水退缩湖，
                // 极地冻湖、冷高原微咸湖（青海湖型）与湿润大湖还原其真实冰川/裂谷/冲积/标准成因
                boolean shrinkingEndo = !dry && !exo && (lSill - eqLevel) >= 2.0
                    && aiBasin < 0.32 && avgTemp >= 2.0 && petMeanMm >= 600.0;
                int minFx = fx0 + minGridIdx % w, minFz = fz0 + minGridIdx / w;
                long compAnchor = rawKey(Math.floorDiv(minFx, 8), Math.floorDiv(minFz, 8));
                double jDepth = hash01(st.seed ^ 0x1A4EDEL, (int) compAnchor, (int) (compAnchor >> 32));
                int genesis;
                double genDepth;
                double shoreK;
                if (shrinkingEndo) {
                    genesis = LAKE_GENESIS_SALINE_SHRINKING;
                    genDepth = maxRift >= 0.35 ? (9.0 + 5.0 * jDepth) : (3.5 + 3.0 * jDepth);
                    shoreK = maxRift >= 0.35 ? 2.8 : 1.8;
                } else if (maxRift >= 0.32) {
                    genesis = LAKE_GENESIS_TECTONIC_RIFT;
                    genDepth = 16.0 + 12.0 * Math.min(1.0, (maxRift - 0.32) / 0.45 * 0.65 + 0.35 * jDepth);
                    shoreK = 3.2;
                } else if (glacial) {
                    genesis = LAKE_GENESIS_GLACIAL;
                    genDepth = 10.0 + 7.0 * jDepth;
                    shoreK = 2.6;
                } else if (avgSed >= 0.32 && avgMtn < 0.30 && eqLevel < 96.0) {
                    genesis = LAKE_GENESIS_ALLUVIAL;
                    genDepth = 2.4 + 1.8 * jDepth;
                    shoreK = 1.4;
                } else {
                    genesis = LAKE_GENESIS_STANDARD;
                    genDepth = 5.5 + 3.5 * jDepth;
                    shoreK = 2.4;
                }

                byte[] wetMask = null;
                boolean[] inComp = null;
                int kWet = 0;
                java.util.HashMap<Long, Integer> wetCountByCoarse = new java.util.HashMap<>();
                if (dry) {
                    for (int idx : compCells) {
                        int ci = idx % w, cj = idx / w;
                        long ck = rawKey(Math.floorDiv(fx0 + ci, 8), Math.floorDiv(fz0 + cj, 8));
                        wetCountByCoarse.merge(ck, 1, Integer::sum);
                    }
                    kWet = qt;
                } else {
                    inComp = new boolean[n];
                    for (int idx : compCells) inComp[idx] = true;
                    wetMask = new byte[n];
                    int[] bfsQ = new int[qt];
                    double minDepthReq = exo ? 3.0 : 2.5;
                    boolean drained16 = false;
                    for (int pass16 = 0; pass16 < 2; pass16++) {
                        java.util.Arrays.fill(wetMask, (byte) 0);
                        wetCountByCoarse.clear();
                        kWet = 0;
                        int bfsH = 0, bfsT = 0;
                        if (hGrid[minGridIdx] < eqLevel - 1e-4) {
                            wetMask[minGridIdx] = 1;
                            bfsQ[bfsT++] = minGridIdx;
                        }
                        while (bfsH < bfsT) {
                            int idx = bfsQ[bfsH++];
                            kWet++;
                            int ci = idx % w, cj = idx / w;
                            long ck = rawKey(Math.floorDiv(fx0 + ci, 8), Math.floorDiv(fz0 + cj, 8));
                            wetCountByCoarse.merge(ck, 1, Integer::sum);
                            for (int d = 0; d < 8; d++) {
                                int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                int nidx = nj * w + ni;
                                if (wetMask[nidx] != 0 || !inComp[nidx] || hGrid[nidx] >= eqLevel - 1e-4) continue;
                                wetMask[nidx] = 1;
                                bfsQ[bfsT++] = nidx;
                            }
                        }
                        if (kWet < 16) {
                            drained16 = true;
                            break;
                        }
                        // Wave 4G: 16m 岸带惰性单遍 Priority-Flood 校验真外泄隘口（仅按需采外缘低地，河流/三角洲读取 eqLevel 前完成）
                        double lSill16 = findFine16EscapeSill(fx0, fz0, w, gh, wetMask, eqLevel);
                        if (lSill16 >= eqLevel - 1e-4) {
                            break;
                        }
                        if (lSill16 <= SEA + 0.5 || lSill16 - hMin < minDepthReq) {
                            drained16 = true;
                            break;
                        }
                        eqLevel = lSill16;
                    }
                    if (drained16 || kWet < 16) continue;
                    // 若 16m 下调了水位，同步检查干缩判据（保持热力学口径一致）
                    if (shrinkingEndo && (lSill - eqLevel) < 2.0) {
                        shrinkingEndo = false;
                    }
                }

                // 仅在 sKeySet 内选取最终粗湖格，确保 isLakeCell 与请求顺序完全无关 (P6)
                java.util.List<Long> coveredList = new java.util.ArrayList<>();
                long bestFallbackCk = Long.MIN_VALUE;
                int bestFallbackCnt = -1;
                for (long ck : sKeys) {
                    int cnt = wetCountByCoarse.getOrDefault(ck, 0);
                    if (cnt >= 8 || (ck == compAnchor && cnt > 0)) {
                        coveredList.add(ck);
                    }
                    if (cnt > bestFallbackCnt) {
                        bestFallbackCnt = cnt;
                        bestFallbackCk = ck;
                    }
                }
                if (coveredList.isEmpty() && bestFallbackCk != Long.MIN_VALUE && bestFallbackCnt >= 4) {
                    coveredList.add(bestFallbackCk);
                }
                if (coveredList.isEmpty()) continue;
                coveredList.sort(Long::compare);
                long[] coveredArr = new long[coveredList.size()];
                java.util.HashSet<Long> coveredSet = new java.util.HashSet<>(coveredList.size() * 2);
                for (int i = 0; i < coveredList.size(); i++) {
                    coveredArr[i] = coveredList.get(i);
                    coveredSet.add(coveredArr[i]);
                }

                double qOut = (dry || !exo) ? 0.0 : Math.max(0.0, qTotLand - kWet * dECell);
                double sedOut = (dry || qOut <= 0.0) ? 0.0 : sedExo * 0.20;
                double qIceBasin = (qIceExo <= 0.0 && warmIceSamples == gSamples)
                    ? 0.0
                    : Math.max(0.0, qIceExo + (((bLgmSum - warmIceSamples * 4000.0) * invGs) / MacroClimate.HYDRO_MM_UNIT) * qt * fineArea);
                double qIceOut = (dry || qOut <= 0.0) ? 0.0 : qIceBasin;
                long spillKey = Long.MIN_VALUE;
                if (qOut > 0.0) {
                    double bestDnH = Double.MAX_VALUE;
                    for (long rk : coveredArr) {
                        int bx = (int) rk, bz = (int) (rk >> 32);
                        double bh = height(st, bx, bz);
                        int bd = d8(st, bx, bz, bh);
                        if (bd >= 0 && bd <= 7) {
                            int enx = bx + NEIGHBORS[bd][0], enz = bz + NEIGHBORS[bd][1];
                            if (!coveredSet.contains(rawKey(enx, enz))) {
                                double dnH = height(st, enx, enz);
                                if (dnH < bestDnH - 1e-9 || (Math.abs(dnH - bestDnH) <= 1e-9 && (spillKey == Long.MIN_VALUE || rk < spillKey))) {
                                    bestDnH = dnH;
                                    spillKey = rk;
                                }
                            }
                        }
                    }
                    if (spillKey == Long.MIN_VALUE) {
                        // 沿 d8 从 coveredArr 首格走出，定位必然落出的边界溢流格
                        int wx = (int) coveredArr[0], wz = (int) (coveredArr[0] >> 32);
                        for (int step = 0; step < coveredArr.length + 2; step++) {
                            int bd = d8(st, wx, wz, height(st, wx, wz));
                            if (bd < 0 || bd > 7) break;
                            int enx = wx + NEIGHBORS[bd][0], enz = wz + NEIGHBORS[bd][1];
                            if (!coveredSet.contains(rawKey(enx, enz))) {
                                spillKey = rawKey(wx, wz);
                                break;
                            }
                            wx = enx;
                            wz = enz;
                        }
                    }
                    if (spillKey == Long.MIN_VALUE) qOut = 0.0;
                }

                float[] hFloat = null;
                double spillWetX = Double.NaN, spillWetZ = Double.NaN;
                double sillOutX = Double.NaN, sillOutZ = Double.NaN;
                if (!dry && wetMask != null && inComp != null) {
                    hFloat = new float[n];
                    for (int i = 0; i < n; i++) hFloat[i] = (float) hGrid[i];
                    if (qOut > 0.0 && spillKey != Long.MIN_VALUE) {
                        int sCx = (int) spillKey, sCz = (int) (spillKey >> 32);
                        int sd = d8(st, sCx, sCz, height(st, sCx, sCz));
                        double exitX = (sd >= 0 && sd <= 7) ? cellCenter(sCx + NEIGHBORS[sd][0]) : cellCenter(sCx);
                        double exitZ = (sd >= 0 && sd <= 7) ? cellCenter(sCz + NEIGHBORS[sd][1]) : cellCenter(sCz);

                        int bestInIdx = -1, bestOutIdx = -1;
                        long bestBucket = Long.MAX_VALUE;
                        double bestDist2 = Double.POSITIVE_INFINITY;
                        for (int idx : compCells) {
                            int ci = idx % w, cj = idx / w;
                            for (int d = 0; d < 8; d++) {
                                int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                int nidx = nj * w + ni;
                                if (inComp[nidx] || fFill[nidx] > lSill + 1e-4) continue;
                                long bucket = Math.round(Math.abs(hGrid[nidx] - lSill) / 0.5);
                                double nx = (fx0 + ni) * 64.0 + 32.0, nz = (fz0 + nj) * 64.0 + 32.0;
                                double dist2 = (nx - exitX) * (nx - exitX) + (nz - exitZ) * (nz - exitZ);
                                if (bucket < bestBucket
                                        || (bucket == bestBucket && (dist2 < bestDist2 - 1e-6
                                            || (Math.abs(dist2 - bestDist2) <= 1e-6 && nidx < bestOutIdx)))) {
                                    bestBucket = bucket;
                                    bestDist2 = dist2;
                                    bestInIdx = idx;
                                    bestOutIdx = nidx;
                                }
                            }
                        }
                        if (bestOutIdx >= 0 && bestInIdx >= 0) {
                            sillOutX = (fx0 + (bestOutIdx % w)) * 64.0 + 32.0;
                            sillOutZ = (fz0 + (bestOutIdx / w)) * 64.0 + 32.0;
                            int cur = bestInIdx;
                            for (int step = 0; step < 24; step++) {
                                if (wetMask[cur] != 0 && hGrid[cur] < eqLevel - 0.5) break;
                                int ci = cur % w, cj = cur / w;
                                int nextIdx = -1;
                                double bestSlp = 0.0;
                                for (int d = 0; d < 8; d++) {
                                    int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                    int nidx = nj * w + ni;
                                    if (!inComp[nidx]) continue;
                                    double drop = hGrid[cur] - hGrid[nidx];
                                    if (drop <= 1e-5) continue;
                                    double slp = drop / ((d & 1) == 1 ? 1.41421356237 : 1.0);
                                    if (nextIdx < 0 || slp > bestSlp + 1e-9) {
                                        bestSlp = slp;
                                        nextIdx = nidx;
                                    }
                                }
                                if (nextIdx < 0) break;
                                cur = nextIdx;
                            }
                            if (!(wetMask[cur] != 0 && hGrid[cur] < eqLevel - 0.5)) {
                                // BFS inside inComp to nearest submerged wetMask cell
                                boolean[] bVis = new boolean[n];
                                int[] bQue = new int[qt];
                                int bH = 0, bT = 0;
                                bQue[bT++] = bestInIdx;
                                bVis[bestInIdx] = true;
                                int deepHit = -1, anyHit = wetMask[cur] != 0 ? cur : -1;
                                while (bH < bT) {
                                    int qIdx = bQue[bH++];
                                    if (wetMask[qIdx] != 0) {
                                        if (hGrid[qIdx] < eqLevel - 0.5) { deepHit = qIdx; break; }
                                        if (anyHit < 0) anyHit = qIdx;
                                    }
                                    int ci = qIdx % w, cj = qIdx / w;
                                    for (int d = 0; d < 8; d++) {
                                        int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                                        if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                        int nidx = nj * w + ni;
                                        if (!inComp[nidx] || bVis[nidx]) continue;
                                        bVis[nidx] = true;
                                        bQue[bT++] = nidx;
                                    }
                                }
                                if (deepHit >= 0) cur = deepHit;
                                else if (anyHit >= 0) cur = anyHit;
                            }
                            if (wetMask[cur] != 0) {
                                int eci = cur % w, ecj = cur / w;
                                int deeperIdx = -1;
                                double bestWetH = hGrid[cur];
                                for (int d = 0; d < 8; d++) {
                                    int ni = eci + NEIGHBORS[d][0], nj = ecj + NEIGHBORS[d][1];
                                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                    int nidx = nj * w + ni;
                                    if (wetMask[nidx] != 0 && hGrid[nidx] < bestWetH - 1e-4) {
                                        bestWetH = hGrid[nidx];
                                        deeperIdx = nidx;
                                    }
                                }
                                if (deeperIdx >= 0) cur = deeperIdx;
                                spillWetX = (fx0 + (cur % w)) * 64.0 + 32.0;
                                spillWetZ = (fz0 + (cur / w)) * 64.0 + 32.0;
                            }
                        }
                    }
                }

                FineLakeBasin fb = new FineLakeBasin(
                    compAnchor, fx0, fz0, w, gh,
                    lSill, eqLevel, hMin, dry, false,
                    qOut, sedOut, qIceOut, spillKey, genesis,
                    genDepth, shoreK, paleoFill, wetMask, coveredArr,
                    hFloat, spillWetX, spillWetZ, sillOutX, sillOutZ,
                    playaEqLevel, playaCrustLevel);
                for (long rk : coveredArr) {
                    FineLakeBasin cur = bestPerCell.get(rk);
                    if (cur == null || fb.wetMask != null && (cur.wetMask == null || fb.coveredCoarseKeys.length > cur.coveredCoarseKeys.length)) {
                        bestPerCell.put(rk, fb);
                    }
                }
            }

            if (st.fineBasins.size() > CACHE_MAX) {
                st.fineBasins.clear();
                st.fineClusterDone.clear();
                st.endoSlopeDir.clear();
            }
            // Wave 4E (Branch 4): 活跃封闭内流湖盆（qOut == 0）干露坡面盆内下坡路由（以现存湿湖为汇的局部优先泛洪，严格无环、P6 序无关）
            java.util.HashSet<Long> endoWetSet = new java.util.HashSet<>();
            for (long rk : sKeys) {
                FineLakeBasin win = bestPerCell.get(rk);
                if (win != null && !win.drained && !win.dry && win.qOut <= 0.0) {
                    endoWetSet.add(rk);
                }
            }
            java.util.HashMap<Long, Integer> slopeDirs = null;
            if (!endoWetSet.isEmpty() && endoWetSet.size() < sKeys.length) {
                int mSz = sKeys.length;
                double[] cellH = new double[mSz];
                double[] inR = new double[mSz];
                boolean[] settled = new boolean[mSz];
                java.util.HashMap<Long, Integer> idxOf = new java.util.HashMap<>(mSz * 2);
                for (int i = 0; i < mSz; i++) {
                    long rk = sKeys[i];
                    idxOf.put(rk, i);
                    int bx = (int) rk, bz = (int) (rk >> 32);
                    cellH[i] = height(st, bx, bz);
                    if (endoWetSet.contains(rk)) {
                        inR[i] = bestPerCell.get(rk).eqLevel;
                    } else {
                        inR[i] = Double.POSITIVE_INFINITY;
                    }
                }
                int stepCnt = 0;
                for (int iter = 0; iter < mSz; iter++) {
                    int bestI = -1;
                    double bestV = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < mSz; i++) {
                        if (settled[i]) continue;
                        if (inR[i] < bestV - 1e-12 || (Math.abs(inR[i] - bestV) <= 1e-12 && bestI >= 0 && sKeys[i] < sKeys[bestI])) {
                            bestV = inR[i];
                            bestI = i;
                        }
                    }
                    if (bestI < 0 || !Double.isFinite(bestV)) break;
                    settled[bestI] = true;
                    stepCnt++;
                    long rk = sKeys[bestI];
                    int bx = (int) rk, bz = (int) (rk >> 32);
                    for (int d = 0; d < 8; d++) {
                        Integer ni = idxOf.get(rawKey(bx + NEIGHBORS[d][0], bz + NEIGHBORS[d][1]));
                        if (ni == null || settled[ni]) continue;
                        double cand = Math.max(bestV, cellH[ni]) + ROUTE_EPS * (stepCnt + 1);
                        if (cand < inR[ni]) inR[ni] = cand;
                    }
                }
                slopeDirs = new java.util.HashMap<>(mSz * 2);
                for (int i = 0; i < mSz; i++) {
                    long rk = sKeys[i];
                    if (endoWetSet.contains(rk)) continue;
                    int bx = (int) rk, bz = (int) (rk >> 32);
                    double r0 = inR[i];
                    double[] drop = new double[8];
                    double[] rq = new double[8];
                    double[] tbN = new double[8];
                    for (int d = 0; d < 8; d++) {
                        int nx = bx + NEIGHBORS[d][0], nz = bz + NEIGHBORS[d][1];
                        tbN[d] = tieBreak(st, nx, nz);
                        Integer ni = idxOf.get(rawKey(nx, nz));
                        if (ni == null || !Double.isFinite(inR[ni]) || inR[ni] >= r0 - 1e-12) {
                            drop[d] = -1.0;
                            rq[d] = Double.POSITIVE_INFINITY;
                            continue;
                        }
                        rq[d] = inR[ni];
                        drop[d] = (r0 - inR[ni]) / (d % 2 == 0 ? 1.0 : Math.sqrt(2.0));
                    }
                    for (int d = 1; d < 8; d += 2) {
                        if (drop[d] <= 1e-12) continue;
                        int c1 = (d - 1) & 7, c2 = (d + 1) & 7;
                        if (isQuadLower(rq[c1], tbN[c1], rq[d], tbN[d])
                                || isQuadLower(rq[c2], tbN[c2], rq[d], tbN[d])) {
                            drop[d] = -1.0;
                        }
                    }
                    int bestD = -1;
                    double bestDrop = 1e-12, bestTb = 0.0;
                    for (int d = 0; d < 8; d++) {
                        if (drop[d] <= 1e-12) continue;
                        if (drop[d] > bestDrop + 1e-12 || (Math.abs(drop[d] - bestDrop) <= 1e-12 && tbN[d] > bestTb)) {
                            bestDrop = drop[d];
                            bestD = d;
                            bestTb = tbN[d];
                        }
                    }
                    if (bestD >= 0) slopeDirs.put(rk, bestD);
                }
            }
            for (long rk : sKeys) {
                int bx = (int) rk, bz = (int) (rk >> 32);
                long ck = key(bx, bz);
                FineLakeBasin win = bestPerCell.getOrDefault(rk, NO_FINE_BASIN);
                st.fineBasins.putIfAbsent(ck, win);
                int ovDir = endoWetSet.contains(rk) ? -1
                    : ((slopeDirs != null && slopeDirs.containsKey(rk)) ? slopeDirs.get(rk) : -10);
                st.endoSlopeDir.putIfAbsent(ck, ovDir);
            }
            st.fineClusterDone.putIfAbsent(anchorCluster, Boolean.TRUE);
            FineLakeBasin finalRes = st.fineBasins.get(k);
            return finalRes != null ? finalRes : NO_FINE_BASIN;
        } finally {
            active.remove(anchorCluster);
        }
    }

    /** Wave 4G: 16m 连通湿掩膜惰性构建结果（仅在区块实际访问该湖岸带时按需构建并缓存）。 */
    private static final class Fine16MaskBuilt {
        final int sx16, sz16, w16, h16;
        final byte[] wetMask16;

        Fine16MaskBuilt(int sx16, int sz16, int w16, int h16, byte[] wetMask16) {
            this.sx16 = sx16; this.sz16 = sz16; this.w16 = w16; this.h16 = h16;
            this.wetMask16 = wetMask16;
        }
    }

    /** 构建 64m 湿湖的 ±2 格（128m）岸带拓扑：{dist64, kind16, minBx, minBz, sx16, sz16, w16, h16}。 */
    private static final class Fine16Topo {
        final int minBx, minBz, sx16, sz16, w16, h16, band16Cnt;
        final int[] dist64;
        final byte[] kind16; // 0=outside, 1=band64, 2=interior wet64

        Fine16Topo(int minBx, int minBz, int sx16, int sz16, int w16, int h16, int band16Cnt,
                   int[] dist64, byte[] kind16) {
            this.minBx = minBx; this.minBz = minBz;
            this.sx16 = sx16; this.sz16 = sz16; this.w16 = w16; this.h16 = h16;
            this.band16Cnt = band16Cnt; this.dist64 = dist64; this.kind16 = kind16;
        }
    }

    private static Fine16Topo buildFine16Topo(int fx0, int fz0, int w, int gh, byte[] wetMask) {
        int n64 = w * gh;
        int[] dist64 = new int[n64];
        java.util.Arrays.fill(dist64, 99);
        int[] q64 = new int[n64];
        int qh = 0, qt = 0;
        for (int i = 0; i < n64; i++) {
            if (wetMask[i] != 0) {
                dist64[i] = 0;
                q64[qt++] = i;
            }
        }
        if (qt == 0) return null;
        while (qh < qt) {
            int idx = q64[qh++];
            int nd = dist64[idx] + 1;
            if (nd > 2) continue;
            int ci = idx % w, cj = idx / w;
            for (int d = 0; d < 8; d++) {
                int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                int nidx = nj * w + ni;
                if (dist64[nidx] > nd) {
                    dist64[nidx] = nd;
                    q64[qt++] = nidx;
                }
            }
        }
        boolean[] band64 = new boolean[n64];
        int minBx = w, maxBx = -1, minBz = gh, maxBz = -1;
        int bandCells64 = 0;
        for (int cj = 0; cj < gh; cj++) {
            for (int ci = 0; ci < w; ci++) {
                int idx = cj * w + ci;
                int d0 = dist64[idx];
                if (d0 > 2) continue;
                if (ci < minBx) minBx = ci;
                if (ci > maxBx) maxBx = ci;
                if (cj < minBz) minBz = cj;
                if (cj > maxBz) maxBz = cj;
                if (d0 == 1 || d0 == 2) {
                    band64[idx] = true;
                    bandCells64++;
                } else {
                    for (int d = 0; d < 8; d++) {
                        int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                        if (ni < 0 || ni >= w || nj < 0 || nj >= gh || dist64[nj * w + ni] > 0) {
                            band64[idx] = true;
                            bandCells64++;
                            break;
                        }
                    }
                }
            }
        }
        if (maxBx < minBx || bandCells64 == 0) return null;
        int w16 = (maxBx - minBx + 1) * 4 + 2;
        int h16 = (maxBz - minBz + 1) * 4 + 2;
        int n16 = w16 * h16;
        if (n16 > 262_144) return null;
        int sx16 = (fx0 + minBx) * 4 - 1;
        int sz16 = (fz0 + minBz) * 4 - 1;
        byte[] kind16 = new byte[n16];
        int band16Cnt = 0;
        for (int cj = minBz; cj <= maxBz; cj++) {
            for (int ci = minBx; ci <= maxBx; ci++) {
                int idx64 = cj * w + ci;
                if (dist64[idx64] > 2) continue;
                byte kd = band64[idx64] ? (byte) 1 : (byte) 2;
                int bx16 = (ci - minBx) * 4 + 1;
                int bz16 = (cj - minBz) * 4 + 1;
                for (int sz = 0; sz < 4; sz++) {
                    int rowOff = (bz16 + sz) * w16 + bx16;
                    for (int sx = 0; sx < 4; sx++) {
                        kind16[rowOff + sx] = kd;
                        if (kd == 1) band16Cnt++;
                    }
                }
            }
        }
        return new Fine16Topo(minBx, minBz, sx16, sz16, w16, h16, band16Cnt, dist64, kind16);
    }

    /**
     * Wave 4G: 惰性 16m 岸带单遍 Barnes Priority-Flood：仅在触达外边界低地（h16 < eqLevel）时才向内按需采样
     * {@code preHydroHeight}，一旦堆顶 >= eqLevel 立即早停（91% 封闭湖仅采外圈 ~150 格，耗时 ~1.5 ms）。
     */
    private static double findFine16EscapeSill(int fx0, int fz0, int w, int gh, byte[] wetMask, double eqLevel) {
        Fine16Topo tp = buildFine16Topo(fx0, fz0, w, gh, wetMask);
        if (tp == null) return Double.POSITIVE_INFINITY;
        int w16 = tp.w16, h16 = tp.h16, n16 = w16 * h16;
        byte[] kind16 = tp.kind16;
        int[] dist64 = tp.dist64;
        int[] heapIdx = new int[Math.max(16, tp.band16Cnt)];
        double[] heapVal = new double[heapIdx.length];
        int heapSz = 0;
        boolean[] pfVis = new boolean[n16];
        for (int lz = 1; lz < h16 - 1; lz++) {
            int cj = tp.minBz + ((lz - 1) >> 2);
            double wz = (tp.sz16 + lz) * 16.0 + 8.0;
            int rowOff = lz * w16;
            for (int lx = 1; lx < w16 - 1; lx++) {
                int i16 = rowOff + lx;
                if (kind16[i16] != 1) continue;
                int ci = tp.minBx + ((lx - 1) >> 2);
                if (dist64[cj * w + ci] == 0) continue;
                if (kind16[i16 - 1] == 0 || kind16[i16 + 1] == 0
                        || kind16[i16 - w16] == 0 || kind16[i16 + w16] == 0) {
                    pfVis[i16] = true;
                    double hv = preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, wz);
                    if (hv >= eqLevel) continue; // 剪枝：外缘高地无法经 < eqLevel 路径泄水
                    int p = heapSz++;
                    while (p > 0) {
                        int par = (p - 1) >>> 1;
                        if (heapVal[par] <= hv) break;
                        heapIdx[p] = heapIdx[par];
                        heapVal[p] = heapVal[par];
                        p = par;
                    }
                    heapIdx[p] = i16;
                    heapVal[p] = hv;
                }
            }
        }
        while (heapSz > 0) {
            int u = heapIdx[0];
            double sp = heapVal[0];
            heapSz--;
            if (heapSz > 0) {
                int lastIdx = heapIdx[heapSz];
                double lastVal = heapVal[heapSz];
                int p = 0;
                while (true) {
                    int l = (p << 1) + 1;
                    if (l >= heapSz) break;
                    int r = l + 1;
                    int sm = (r < heapSz && heapVal[r] < heapVal[l]) ? r : l;
                    if (lastVal <= heapVal[sm]) break;
                    heapIdx[p] = heapIdx[sm];
                    heapVal[p] = heapVal[sm];
                    p = sm;
                }
                heapIdx[p] = lastIdx;
                heapVal[p] = lastVal;
            }
            if (sp >= eqLevel) break;
            int ulx = u % w16, ulz = u / w16;
            int uci = tp.minBx + ((ulx - 1) >> 2), ucj = tp.minBz + ((ulz - 1) >> 2);
            if (dist64[ucj * w + uci] == 0) {
                return sp; // 首个被弹出的 64m 湿核子格即为精确最小 16m 外泄隘口高程
            }
            int[] nbs = {u - 1, u + 1, u - w16, u + w16};
            for (int v : nbs) {
                if (kind16[v] != 1 || pfVis[v]) continue;
                pfVis[v] = true;
                int vlx = v % w16, vlz = v / w16;
                double hv = preHydroHeight((tp.sx16 + vlx) * 16.0 + 8.0, (tp.sz16 + vlz) * 16.0 + 8.0);
                double nsp = Math.max(sp, hv);
                if (nsp >= eqLevel) continue;
                int p = heapSz++;
                while (p > 0) {
                    int par = (p - 1) >>> 1;
                    if (heapVal[par] <= nsp) break;
                    heapIdx[p] = heapIdx[par];
                    heapVal[p] = heapVal[par];
                    p = par;
                }
                heapIdx[p] = v;
                heapVal[p] = nsp;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Wave 4G: 惰性 16m 连通湿掩膜 BFS（仅当区块触达该湖时构建一次，P6 完全序无关，只采湿湾与紧邻 1 格岸线）。 */
    private static Fine16MaskBuilt buildLazyWetMask16(int fx0, int fz0, int w, int gh,
                                                      byte[] wetMask, double eqLevel, long[] coveredCoarseKeys) {
        Fine16Topo tp = buildFine16Topo(fx0, fz0, w, gh, wetMask);
        if (tp == null) return null;
        int w16 = tp.w16, h16 = tp.h16, n16 = w16 * h16;
        byte[] kind16 = tp.kind16;
        java.util.HashSet<Long> haloCoarse = new java.util.HashSet<>(coveredCoarseKeys.length * 12);
        for (long rk : coveredCoarseKeys) {
            int cx = (int) rk, cz = (int) (rk >> 32);
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    haloCoarse.add(rawKey(cx + dx, cz + dz));
                }
            }
        }
        byte[] state16 = new byte[n16]; // 0=unvisited, 1=wet, 2=dry
        int[] q = new int[n16];
        int qh = 0, qt = 0;
        for (int lz = 1; lz < h16 - 1; lz++) {
            int cj = tp.minBz + ((lz - 1) >> 2);
            int cCz = Math.floorDiv(tp.sz16 + lz, 32);
            double wz = (tp.sz16 + lz) * 16.0 + 8.0;
            int rowOff = lz * w16;
            for (int lx = 1; lx < w16 - 1; lx++) {
                int i16 = rowOff + lx;
                byte kd = kind16[i16];
                if (kd == 0) continue;
                int ci = tp.minBx + ((lx - 1) >> 2);
                if (wetMask[cj * w + ci] == 0) continue;
                int cCx = Math.floorDiv(tp.sx16 + lx, 32);
                if (!haloCoarse.contains(rawKey(cCx, cCz))) continue;
                if (kd == 2) {
                    state16[i16] = 1;
                    q[qt++] = i16;
                } else {
                    double hv = preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, wz);
                    if (hv < eqLevel - 1e-4) {
                        state16[i16] = 1;
                        q[qt++] = i16;
                    } else {
                        state16[i16] = 2;
                    }
                }
            }
        }
        while (qh < qt) {
            int u = q[qh++];
            int[] nbs = {u - 1, u + 1, u - w16, u + w16};
            for (int v : nbs) {
                if (state16[v] != 0 || kind16[v] != 1) continue;
                int lx = v % w16, lz = v / w16;
                if (lx <= 0 || lx >= w16 - 1 || lz <= 0 || lz >= h16 - 1) continue;
                int cCx = Math.floorDiv(tp.sx16 + lx, 32);
                int cCz = Math.floorDiv(tp.sz16 + lz, 32);
                if (!haloCoarse.contains(rawKey(cCx, cCz))) continue;
                double hv = preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, (tp.sz16 + lz) * 16.0 + 8.0);
                if (hv < eqLevel - 1e-4) {
                    state16[v] = 1;
                    q[qt++] = v;
                } else {
                    state16[v] = 2;
                }
            }
        }
        if (qt == 0) return null;
        for (int i = 0; i < n16; i++) {
            if (state16[i] != 1) state16[i] = 0;
        }
        return new Fine16MaskBuilt(tp.sx16, tp.sz16, w16, h16, state16);
    }

    /**
     * 0.6.0 L1 + B1 湖泊判据：512 粗格纯地形初筛候选盆地 + 64m 真实地形局部细泛洪与等高线面积-蒸发/下切平衡裁定，
     * 彻底消除 512m 直角人造堤坝与非物理拆盆/巨湖。
     */
    static boolean isLakeCell(State st, int cx, int cz, double h, double fill) {
        if (h < SEA || fill <= h + 1e-9) return false;
        FineLakeBasin fb = resolveFineLakeBasin(st, cx, cz, h, fill);
        return !fb.drained && fb.coversCoarse(cx, cz);
    }

    /** 统一单遍湖泊水平衡（外流与内流共用唯一水文内核 P3/D6）：基于 64m 面积曲线精确区分干盐湖 / 收缩封闭湖 / 满溢下切外流湖。 */
    static boolean isDryLake(State st, int cx, int cz) {
        double h = height(st, cx, cz);
        if (h < SEA) return false;
        double fill = fillLevel(st, cx, cz);
        if (!isLakeCell(st, cx, cz, h, fill)) return false;
        return lakeBasinBalance(st, cx, cz, fill).dry();
    }

    private static BasinBalance lakeBasinBalance(State st, int cx, int cz, double fill) {
        FineLakeBasin fb = resolveFineLakeBasin(st, cx, cz, height(st, cx, cz), fill);
        return fb.toBalance();
    }

    static final double LAKE_MIN_DEPTH = 6.0;   // 0080i：成湖最小填充深度（粗格）
    static final int LAKE_P8_SAFETY_CAP = 48;   // Wave 4D：P8 内存/BFS 防爆熔断上限（SPEC 第 3 类有界妥协；取代旧 2/4/8 格伪物理截断）
    static final double ENDORHEIC_P = 0.30;     // 0080j：洼地均值降水低于此 = 内流（与河流干旱门槛同值）
    static final double LAKE_EVAP_MUL = 2.0;    // 0.6.0 B1：开阔水面蒸发倍率（与海下内流湖 L9152 统一口径）
    static final double LAKE_INCISE_K = 4.6;    // Wave 4E (Branch 10): 温和回调外流湖出口下切（6.0→4.6），配合干旱平流蒸发均衡内外流湖比例
    static final double LAKE_ARID_EVAP_BONUS = 0.45; // Wave 4E (Branch 10): Bouchet-Morton 干旱盆地开阔水面干热平流蒸发增量（1.10→1.55×PET）
    static final double LAKE_RIFT_PROTECT = 0.70; // 0.6.0 B1：深裂谷沉降对出口下切的抗蚀保护系数
    static final double ROUTE_EPS = 1e-5;       // 0080i：路由面泛洪序增量（只定流向，不进水位）

    /** 0080i 路由面：填充面 + 泛洪序 ε（priority-flood+ε，Barnes 2014）。非洼地格 = 粗格高；洼内格的 ε 随"到溢流口的步数"递增，
     *  所以在路由面上最陡下降总能走出洼地。 */
    static double route(State st, int cx, int cz) {
        double h = height(st, cx, cz);
        if (h < SEA || drainsRaw(st, cx, cz)) return h;   // 海格与自由排水格不入 TileState 表，防长距探索无界泄漏
        TileState ts = ensureTile(st, Math.floorDiv(cx, TILE), Math.floorDiv(cz, TILE));
        Double r = ts.route.get(key(cx, cz));
        return r == null ? h : r;
    }

    /** 0069 B′：填充面——**区块 priority-flood（Barnes）**，纯地形函数，与求解顺序无关。
     *  ①快速路径：沿纯 D8 能走到海 = 自由排水（水位=自身高度），不触发区块泛洪（性能关键）；
     *  ②进坑才解所在区块：从"区块边界 + 所有 h<SEA 的格"按水位递增向内泛洪，
     *    填充面天然满足"同盆同水位"，且只由地形决定；halo 吸收跨块湖盆。 */
    static final int TILE = 4, HALO = 16, HALO_MAX = 128;   // 0069 A：截断时 halo 加倍，上限 128 兜底。0080i：区块 32→4（halo 仍 16）——流量 DFS 要问洼地邻格的路由面，冷启动更常触发泛洪；单次泛洪 4096→1296 格。halo 不缩：外圈当排水口，本格离外圈至少 16 格才可信（试过 halo 4/8：与整片参考泛洪不一致）

    static double fillLevel(State st, int cx, int cz) {
        double h0 = height(st, cx, cz);
        if (h0 < SEA) return SEA;
        if (drainsRaw(st, cx, cz)) return h0;
        long k0 = key(cx, cz);
        TileState ts = st.tiles;
        Double v = ts.fill.get(k0);
        if (v != null) return v;
        ts = ensureTile(st, Math.floorDiv(cx, TILE), Math.floorDiv(cz, TILE));
        Double f = ts.fill.get(k0);
        return f == null ? h0 : f;
    }

    /** 原始 D8 最陡下降链能否严格下降到海（纯地形函数；整条链同一结论，一并登记）。 */
    static boolean drainsRaw(State st, int cx, int cz) {
        Boolean b = st.fast.get(key(cx, cz));
        if (b != null) return b;
        if (height(st, cx, cz) < SEA) return true;
        var path = new java.util.ArrayList<Long>();
        int x = cx, z = cz;
        boolean ok = false;
        for (int s = 0; s < CHAIN_MAX; s++) {
            double hh = height(st, x, z);
            if (hh < SEA) { ok = true; break; }
            Boolean known = st.fast.get(key(x, z));
            if (known != null) { ok = known; break; }
            path.add(key(x, z));
            int d = d8Raw(st, x, z, hh);
            if (d < 0) break;   // 进坑
            x += NEIGHBORS[d][0];
            z += NEIGHBORS[d][1];
        }
        if (st.fast.size() > CACHE_MAX) st.fast.clear();
        for (long k : path) st.fast.putIfAbsent(k, ok);
        return ok;
    }

    private static final class TileFloodResult {
        final boolean truncated;
        final long[] keys;
        final double[] fills;
        final double[] routes;
        final boolean[] isBasin;
        final double[] basinDepth;
        final int[] basinSize;
        final long[] basinLow;
        TileFloodResult(boolean truncated, boolean capture) {
            this.truncated = truncated;
            if (capture) {
                int len = TILE * TILE;
                this.keys = new long[len];
                this.fills = new double[len];
                this.routes = new double[len];
                this.isBasin = new boolean[len];
                this.basinDepth = new double[len];
                this.basinSize = new int[len];
                this.basinLow = new long[len];
            } else {
                this.keys = null;
                this.fills = null;
                this.routes = null;
                this.isBasin = null;
                this.basinDepth = null;
                this.basinSize = null;
                this.basinLow = null;
            }
        }
    }

    /** 0069 A：区块求解——**截断检测 + 加倍重算 + 仅终稿提交**。
     *  泛洪后若发现"水下格碰到最外圈"，说明有湖盆被区域边界截断（真实溢流鞍点在外面），
     *  结果不可信 → halo 加倍重算，直到盆完整落在内部（或到上限 128 兜底），仅将最终结果原子提交全局表。 */
    static TileState computeTile(State st, int tx, int tz) {
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        TileState cur0 = st.tiles;
        if (cur0.tiles.containsKey(tk)) return cur0;
        int stripe = (tx * 31 + tz) & 63;
        synchronized (st.tileLocks[stripe]) {
            TileState cur1 = st.tiles;
            if (cur1.tiles.containsKey(tk)) return cur1;
            int halo = HALO;
            TileFloodResult res;
            while (true) {
                res = floodTile(st, tx, tz, halo);
                if (!res.truncated || halo >= HALO_MAX) break;
                halo *= 2;
            }
            synchronized (st.tileCommitLock) {
                TileState cur = st.tiles;
                if (cur.tiles.containsKey(tk)) return cur;
                boolean replace = cur.tiles.size() > 3_000;
                TileState ts = replace ? new TileState() : cur;
                for (int i = 0; i < res.keys.length; i++) {
                    if (res.isBasin[i]) {
                        ts.basinInfo.put(res.keys[i], new BasinInfo(res.basinDepth[i], res.basinSize[i], res.basinLow[i]));
                    }
                }
                for (int i = 0; i < res.keys.length; i++) {
                    ts.route.put(res.keys[i], res.routes[i]);
                }
                for (int i = 0; i < res.keys.length; i++) {
                    ts.fill.put(res.keys[i], res.fills[i]);
                }
                ts.tiles.put(tk, 1.0);
                if (replace) st.tiles = ts;
                return ts;
            }
        }
    }

    /** 按给定 halo 在局部变量中泛洪本区块（不写全局表）；truncated=true 表示有水下格碰到外圈。 */
    static TileFloodResult floodTile(State st, int tx, int tz, int halo) {
        int x0 = tx * TILE - halo, x1 = (tx + 1) * TILE + halo;
        int z0 = tz * TILE - halo, z1 = (tz + 1) * TILE + halo;
        int w = x1 - x0, gh = z1 - z0, n = w * gh;
        double[] hGrid = new double[n];
        double[] fill = new double[n];
        double[] rte = new double[n];
        boolean[] fromEdge = new boolean[n];
        boolean[] done = new boolean[n];
        int[] hIdx = new int[n];
        double[] hVal = new double[n];
        int hSz = 0;
        for (int z = z0; z < z1; z++) {
            int row = (z - z0) * w;
            boolean zEdge = z == z0 || z == z1 - 1;
            for (int x = x0; x < x1; x++) {
                int idx = row + (x - x0);
                double h = height(st, x, z);
                hGrid[idx] = h;
                if (!(zEdge || x == x0 || x == x1 - 1) && h >= SEA) continue;
                done[idx] = true;
                fill[idx] = h;
                rte[idx] = h;
                int p = hSz++;
                while (p > 0) {
                    int par = (p - 1) >>> 1;
                    if (hVal[par] <= h) break;
                    hIdx[p] = hIdx[par];
                    hVal[p] = hVal[par];
                    p = par;
                }
                hIdx[p] = idx;
                hVal[p] = h;
                if (h >= SEA) fromEdge[idx] = true;
            }
        }
        while (hSz > 0) {
            int idx = hIdx[0];
            double rv = hVal[0];
            int last = --hSz;
            if (last > 0) {
                int kIdx = hIdx[last];
                double kVal = hVal[last];
                int p = 0, half = last >>> 1;
                while (p < half) {
                    int ch = (p << 1) + 1;
                    if (ch + 1 < last && hVal[ch + 1] < hVal[ch]) ch++;
                    if (kVal <= hVal[ch]) break;
                    hIdx[p] = hIdx[ch];
                    hVal[p] = hVal[ch];
                    p = ch;
                }
                hIdx[p] = kIdx;
                hVal[p] = kVal;
            }
            int x = x0 + idx % w, z = z0 + idx / w;
            double lv = fill[idx];
            boolean fe = fromEdge[idx];
            for (int d = 0; d < 8; d++) {
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                if (nx < x0 || nx >= x1 || nz < z0 || nz >= z1) continue;
                int nidx = (nz - z0) * w + (nx - x0);
                if (done[nidx]) continue;
                done[nidx] = true;
                double nh = hGrid[nidx];
                double nl = Math.max(lv, nh);
                double nr = nh > rv ? nh : rv + ROUTE_EPS;
                fill[nidx] = nl;
                rte[nidx] = nr;
                if (fe) fromEdge[nidx] = true;
                int p = hSz++;
                while (p > 0) {
                    int par = (p - 1) >>> 1;
                    if (hVal[par] <= nr) break;
                    hIdx[p] = hIdx[par];
                    hVal[p] = hVal[par];
                    p = par;
                }
                hIdx[p] = nidx;
                hVal[p] = nr;
            }
        }
        boolean truncated = false;
        for (int z = tz * TILE; z < (tz + 1) * TILE && !truncated; z++) {
            int row = (z - z0) * w;
            for (int x = tx * TILE; x < (tx + 1) * TILE; x++) {
                int idx = row + (x - x0);
                if (fill[idx] > hGrid[idx] + 1e-9 && fromEdge[idx]) {
                    truncated = true;
                    break;
                }
            }
        }
        if (truncated && halo < HALO_MAX) return new TileFloodResult(true, false);

        TileFloodResult res = new TileFloodResult(truncated, true);
        int tx0 = tx * TILE, tz0 = tz * TILE;
        for (int z = tz0; z < tz0 + TILE; z++) {
            int row = (z - z0) * w;
            int tRow = (z - tz0) * TILE;
            for (int x = tx0; x < tx0 + TILE; x++) {
                int idx = row + (x - x0);
                int ti = tRow + (x - tx0);
                res.keys[ti] = key(x, z);
                res.fills[ti] = fill[idx];
                res.routes[ti] = rte[idx];
            }
        }
        boolean[] seenB = new boolean[n];
        int[] que = new int[n], comp = new int[n];
        for (int z = tz0; z < tz0 + TILE; z++) {
            int row = (z - z0) * w;
            for (int x = tx0; x < tx0 + TILE; x++) {
                int idx0 = row + (x - x0);
                double f0 = fill[idx0];
                if (seenB[idx0] || f0 <= hGrid[idx0] + 1e-9) continue;
                int qh = 0, qt = 0, cs = 0;
                que[qt++] = idx0;
                seenB[idx0] = true;
                double maxD = 0;
                long lowKey = rawKey(x, z);
                while (qh < qt) {
                    int cidx = que[qh++];
                    comp[cs++] = cidx;
                    int ex = x0 + cidx % w, ez = z0 + cidx / w;
                    double dd = fill[cidx] - hGrid[cidx];
                    long rk = rawKey(ex, ez);
                    if (dd > maxD + 1e-12 || (Math.abs(dd - maxD) <= 1e-12 && rk < lowKey)) lowKey = rk;
                    maxD = Math.max(maxD, dd);
                    for (int d = 0; d < 8; d++) {
                        int nx = ex + NEIGHBORS[d][0], nz = ez + NEIGHBORS[d][1];
                        if (nx < x0 || nx >= x1 || nz < z0 || nz >= z1) continue;
                        int nidx = (nz - z0) * w + (nx - x0);
                        if (seenB[nidx] || fill[nidx] <= hGrid[nidx] + 1e-9 || Math.abs(fill[nidx] - f0) > 1e-9) continue;
                        seenB[nidx] = true;
                        que[qt++] = nidx;
                    }
                }
                for (int ci = 0; ci < cs; ci++) {
                    int cidx = comp[ci];
                    int ex = x0 + cidx % w, ez = z0 + cidx / w;
                    if (ex >= tx0 && ex < tx0 + TILE && ez >= tz0 && ez < tz0 + TILE) {
                        int ti = (ez - tz0) * TILE + (ex - tx0);
                        res.isBasin[ti] = true;
                        res.basinDepth[ti] = maxD;
                        res.basinSize[ti] = cs;
                        res.basinLow[ti] = lowKey;
                    }
                }
            }
        }
        return res;
    }

    /** 沿程非线性失水（P3/D6）：干旱区岩性相关比例渗漏 + 极旱冲积渗水 + 常流河开阔水面蒸发扣减（统一 E_open = PAN_EVAP_K * PET）。 */
    private static double cellChannelLoss(State st, int cx, int cz, double qIn, double pClim, double petMm, double temp, boolean hasOpenWater) {
        if (qIn <= 1e-9) return 0.0;
        double aridW = sstep01((0.28 - pClim) / 0.22);
        if (aridW <= 1e-4 && pClim >= 0.35) return 0.0;
        double eOpenQ = (MacroClimate.PAN_EVAP_K * petMm) / MacroClimate.HYDRO_MM_UNIT;
        double perm = 0.5;
        double karstLeak = 0.0;
        if (qIn > 0.25) {
            double ccx = cellCenter(cx), ccz = cellCenter(cz);
            double[] tg = MacroTerrain.geology(ccx, ccz);
            double[] gq = com.wegener.terrain.Geology.fromGeology(tg, pClim, temp);
            double gCarb = gq[com.wegener.terrain.Geology.CARBONATE];
            perm = Math.max(0.0, Math.min(1.0,
                0.45 * gq[com.wegener.terrain.Geology.SOFT] + 0.35 * tg[2]
                + 0.45 * gCarb + 0.15 * (1.0 - gq[com.wegener.terrain.Geology.BASEMENT])));
            karstLeak = 0.015 * Math.max(0.0, gCarb) * (1.0 - sstep01((pClim - 0.25) / 0.30));
        }
        double hyperArid = sstep01((0.14 - pClim) / 0.10);
        double unfrozenW = sstep01((temp - 4.0) / 6.0);
        double hotDesertW = sstep01((temp - 15.0) / 4.0);
        double openWater = hasOpenWater ? 1.0 : sstep01((qIn - 2.8) / 3.2);
        // 物理蒸发/渗漏有效湿周按水文基准标定尺度 (1.2 + 2.95·q^0.48) 计算，与方块视觉河宽展宽解耦以守恒宏观流域水量平衡
        double wetPerim = 2.0 * planformHalfWidth(qIn);
        double seep = qIn * (0.030 * aridW * (0.35 + 0.65 * perm) + karstLeak)
                    + 0.13 * hyperArid * unfrozenW * (perm * perm) * openWater * wetPerim;
        double evap = eOpenQ * (0.015 * aridW + 0.080 * hyperArid * hotDesertW) * openWater * wetPerim;
        return Math.min(qIn, seep + evap);
    }

    /** 宏观水文路由与平面曲折骨架参考半宽（与河槽断面视觉展宽解耦，确保全图河网中心线与水平衡不漂移）。 */
    private static double planformHalfWidth(double q) {
        return 1.2 + 2.95 * Math.pow(Math.max(0.0, q), Discharge.HWE);
    }

    private static double riverNeed(int cx, int cz, double pClim, double phi, double tCell) {
        if (pClim >= 0.30 || phi <= 1.25) return STREAM_Q;
        double aridLin = Math.max(0.0, 0.30 - pClim) / 0.30;
        double aridDef = Math.pow(aridLin, 1.35);
        double ccx = cellCenter(cx), ccz = cellCenter(cz);
        double latDeg = MacroClimate.geoLatitudeDeg(ccz);
        double rawH = MacroTerrain.heightMacro(ccx, ccz);
        double highlandW = sstep01((rawH - 125.0) / 30.0);
        if (highlandW <= 0.0 && pClim < 0.13) {
            return STREAM_Q + ARID_RIVER_EXTRA * aridDef;
        }
        double coldLowEvap = (highlandW > 0.0 && pClim > 0.11)
            ? 0.94 * highlandW * (1.0 - sstep01((tCell - 4.0) / 6.0)) * sstep01((pClim - 0.11) / 0.07)
            : 0.0;
        double coolSteppe = 0.0;
        double coldZone = Math.max(highlandW, sstep01((latDeg - 28.0) / 6.0));
        if (pClim >= 0.13 && pClim < 0.30 && coldZone > 0.0) {
            double coolW = 1.0 - sstep01((tCell - 12.0) / 5.5);
            double pGate = sstep01((pClim - 0.13) / 0.05);
            coolSteppe = 0.62 * coldZone * coolW * pGate;
        }
        double evapKeep = 1.0 - Math.max(coldLowEvap, coolSteppe);
        return STREAM_Q + ARID_RIVER_EXTRA * evapKeep * aridDef;
    }

    /**
     * 局地流域平均单格径流倍率（温带湿润基准 2.2 处为 1.0）：
     * 采用河口与直接入流格的算术均值（消除单格极端迎风峰对多支流汇聚流域的过压），
     * 并严格保证 1/2/3 格浅短桩（≤2 支流）在任意超湿雨带下 qEff &lt; 15.9 &lt; SHORT_STUB_Q，
     * 同时 ≥4 格三支流汇聚入海口自然达到 qEff ≥ MULTI_BRANCH_MOUTH_Q。
     */
    private static double mouthRunoffScale(State st, int mx, int mz) {
        double sumLoc = (cellClimate(st, mx, mz)[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
        int cnt = 1;
        int mask = d8InMask(st, mx, mz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = mx - NEIGHBORS[u][0], uz = mz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, mx, mz)) continue;
            sumLoc += (cellClimate(st, ux, uz)[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
            cnt++;
        }
        double meanLoc = sumLoc / cnt;
        return Math.max(1.0, (meanLoc + 3.1) / 5.3);
    }

    /** 沿岸河口邻域竞争（仅针对 Q < COMPETE_MOUTH_MAX_Q 且流向开阔外海的独立小河口；按 (mx, mz) 缓存且仅查 flow/d8/height/seaEnclosed）。 */
    private static boolean isSuppressedMinorMouth(State st, int mx, int mz, double qMouth) {
        if (qMouth / mouthRunoffScale(st, mx, mz) >= COMPETE_MOUTH_MAX_Q) return false;
        long k = key(mx, mz);
        Boolean cached = st.minorMouth.get(k);
        if (cached != null) return cached;
        boolean res = computeSuppressedMinorMouth(st, mx, mz, qMouth);
        if (st.minorMouth.size() > CACHE_MAX) st.minorMouth.clear();
        Boolean prev = st.minorMouth.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    private static double mouthPriority(State st, int cx, int cz, double q) {
        return q * (0.94 + 0.12 * hash01(st.seed ^ 0x4D0C7L, cx, cz));
    }

    private static boolean mouthBeats(State st, int ax, int az, double qa, int bx, int bz, double qb) {
        double pa = mouthPriority(st, ax, az, qa);
        double pb = mouthPriority(st, bx, bz, qb);
        if (Math.abs(pa - pb) > 1e-12) return pa > pb;
        return ax != bx ? ax > bx : az > bz;
    }

    private static boolean isSuppressPeakOrVolcano(double ccx, double ccz, double h) {
        return MacroTerrain.heightMacro(ccx, ccz) > h + MTN_SUPPRESS
            || MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78);
    }

    private static boolean passesBasicCoastalMouthGate(State st, int mx, int mz, double qMouth) {
        double[] mqs = flowPair(st, mx, mz);
        if (mqs.length > 2 && mqs[2] < 0.5) return false;
        double mh = height(st, mx, mz);
        double ccx = cellCenter(mx), ccz = cellCenter(mz);
        if (MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78)) {
            return false;
        }
        double qEff = qMouth / mouthRunoffScale(st, mx, mz);
        boolean steepHighland = mh >= STEEP_HIGHLAND_MOUTH_H;
        boolean steepMountainStream = (steepHighland && qMouth >= 6.0
            && maxUpstreamRiverDepth(st, mx, mz, 1) >= 1) || mh >= 265.0;
        if (steepMountainStream || isConvergingMultiBranchMouth(st, mx, mz, qMouth)) return true;
        if (qEff < SHORT_STUB_Q && maxUpstreamRiverDepth(st, mx, mz, 2) < 2) return false;
        if (qEff < SHORT_COAST_Q && maxUpstreamRiverDepth(st, mx, mz, 3) < 3) return false;
        return true;
    }

    private static boolean computeSuppressedMinorMouth(State st, int mx, int mz, double qMouth) {
        int mDir = d8(st, mx, mz, height(st, mx, mz));
        if (mDir < 0 || mDir > 7) return false;
        int mnX = mx + NEIGHBORS[mDir][0], mnZ = mz + NEIGHBORS[mDir][1];
        if (isRawAtLeastSea(st, mnX, mnZ) || isRawEnclosed(st, mnX, mnZ)) return false;

        int land3x3 = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (height(st, mx + dx, mz + dz) >= SEA) land3x3++;
            }
        }
        boolean smallIsland = land3x3 <= 5;
        for (int oz = -2; oz <= 2; oz++) {
            for (int ox = -2; ox <= 2; ox++) {
                if (ox == 0 && oz == 0) continue;
                if (ox * ox + oz * oz > 5) continue; // 欧氏距 ≤ √5 ≈ 2.24 粗格 (~1.15 km 格心间距)
                int cx = mx + ox, cz = mz + oz;
                double ch = height(st, cx, cz);
                if (ch < SEA) continue;
                int cDir = d8(st, cx, cz, ch);
                if (cDir < 0 || cDir > 7) continue;
                int cnx = cx + NEIGHBORS[cDir][0], cnz = cz + NEIGHBORS[cDir][1];
                if (isRawAtLeastSea(st, cnx, cnz) || isRawEnclosed(st, cnx, cnz)) continue;
                double qOther = flow(st, cx, cz);
                double qOtherEff = qOther / mouthRunoffScale(st, cx, cz);
                double needOther = smallIsland ? 4.2 : SHORT_COAST_Q;
                if (qOtherEff < needOther) continue;
                if (!passesBasicCoastalMouthGate(st, cx, cz, qOther)) continue;
                if (!mouthBeats(st, cx, cz, qOther, mx, mz, qMouth)) continue;
                // 仅当真正胜出的邻河口自身确实存活时才抑制本格（最大独立集，杜绝死邻格多米诺级联清河）
                boolean otherCompetes = ch < STEEP_HIGHLAND_MOUTH_H
                    || (ch < 265.0 && qOtherEff < SHORT_STUB_Q && maxUpstreamRiverDepth(st, cx, cz, 2) < 2);
                if (qOtherEff < COMPETE_MOUTH_MAX_Q && otherCompetes) {
                    double pOther = runoffP(st, cx, cz);
                    int limOther = (qOtherEff < 15.0 && pOther < 0.55) ? 4 : 3;
                    if (maxUpstreamRiverDepth(st, cx, cz, limOther) < limOther
                            && isSuppressedMinorMouth(st, cx, cz, qOther)) {
                        continue;
                    }
                }
                return true;
            }
        }
        return false;
    }

    /** 0132 先判是否成河：若不成河（干床 / 喀斯特地下伏流 / 非河），水位不依赖下游，直接入库并返回（切断向下游追链）；若成河返回 null 并写出流量到 qrOut[0]。 */
    private static HCell solveNonRiverOrNull(State st, int cx, int cz, int dir, double h, double[] qrOut) {
        double[] fqs = flowPair(st, cx, cz);
        double q = fqs[0];
        double qFlash = fqs.length > 4 ? fqs[4] : 0.0;
        double qWash = Math.max(q, qFlash);
        boolean perennial = fqs.length > 2 && fqs[2] > 0.5;
        boolean karstSub = fqs.length > 3 && fqs[3] > 0.5;
        if (karstSub) {
            return store(st, new HCell(dir, q, Double.NaN, false, false, false, false, false, true), cx, cz);
        }
        MarshCell mcTerm = marshCellAt(st, cx, cz);
        if (mcTerm != null && mcTerm.mode() == MARSH_TERMINAL) {
            return store(st, new HCell(dir, 0.0, Double.NaN, false, false, false, isOutletNeighbor(st, cx, cz), false), cx, cz);
        }
        double[] cc = cellClimate(st, cx, cz);
        double pClim = cc[0];
        double phi = cc[4] / Math.max(15.0, cc[3]);
        boolean aridWashZone = pClim < WASH_ARID || phi >= 1.55;
        double ccx = cellCenter(cx), ccz = cellCenter(cz);
        double rawH = MacroTerrain.heightMacro(ccx, ccz);
        boolean activeVolcCone = MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78);
        boolean ridgePeak = rawH > h + MTN_SUPPRESS;
        boolean peak = ridgePeak || activeVolcCone;
        boolean river = perennial;
        boolean suppressedShortStub = false;
        if (river && (q < COMPETE_MOUTH_MAX_Q || (q / mouthRunoffScale(st, cx, cz)) < COMPETE_MOUTH_MAX_Q || maxUpstreamRiverDepth(st, cx, cz, 2) < 2)) {
            int x = cx, z = cz, d = dir;
            int entryX = cx, entryZ = cz;
            for (int steps = 0; steps < 5 && d >= 0 && d <= 7; steps++) {
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                double nh = height(st, nx, nz);
                if (nh < SEA) {
                    double qMouth = (steps == 0) ? q : flow(st, x, z);
                    double mScale = mouthRunoffScale(st, x, z);
                    double qEffMouth = qMouth / mScale;
                    boolean openOceanMouth = !isRawAtLeastSea(st, nx, nz) && !isRawEnclosed(st, nx, nz);
                    double mouthH = (x == cx && z == cz) ? h : height(st, x, z);
                    boolean steepHighlandMouth = mouthH >= STEEP_HIGHLAND_MOUTH_H;
                    boolean steepMountainStream = (steepHighlandMouth && qMouth >= 6.0
                        && maxUpstreamRiverDepth(st, x, z, 1) >= 1) || mouthH >= 265.0;
                    if (!steepMountainStream && !isConvergingMultiBranchMouth(st, x, z, qMouth)) {
                        if (qEffMouth < SHORT_STUB_Q && maxUpstreamRiverDepth(st, x, z, 2) < 2) {
                            river = false;
                            suppressedShortStub = true;
                        } else if (qEffMouth < SHORT_COAST_Q && maxUpstreamRiverDepth(st, x, z, 3) < 3) {
                            river = false;
                            suppressedShortStub = true;
                        }
                    }
                    boolean canCompeteMouth = !steepHighlandMouth
                        || (mouthH < 265.0 && qEffMouth < SHORT_STUB_Q && maxUpstreamRiverDepth(st, x, z, 2) < 2);
                    if (river && canCompeteMouth && openOceanMouth && qEffMouth < COMPETE_MOUTH_MAX_Q
                            && isSuppressedMinorMouth(st, x, z, qMouth)) {
                        double pMouth = (x == cx && z == cz) ? cc[1] : runoffP(st, x, z);
                        int lim = (qEffMouth < 15.0 && pMouth < 0.55) ? 4 : 3;
                        if (maxUpstreamRiverDepth(st, x, z, lim) < lim) {
                            river = false;
                            suppressedShortStub = true;
                        }
                    }
                    // 抑制入海口粗格 (x, z) 内直接交汇的近岸非主干短支（仅 1..2 粗格且流量 < MOUTH_TRIB_MIN_Q），保持单一干流入海
                    if (river && !steepMountainStream && (steps == 1 || steps == 2)
                            && (q / mouthRunoffScale(st, cx, cz)) < MOUTH_TRIB_MIN_Q
                            && isSecondaryShortMouthTributary(st, entryX, entryZ, x, z)) {
                        river = false;
                        suppressedShortStub = true;
                    }
                    break;
                }
                if (!drainsRaw(st, nx, nz) && isLakeCell(st, nx, nz, nh, fillLevel(st, nx, nz))) break;   // 入湖
                MarshCell mcDn = marshCellAt(nx, nz);
                if (mcDn != null && mcDn.mode() == MARSH_TERMINAL && maxUpstreamRiverDepth(st, cx, cz, 2) >= 2) {
                    break;   // 真正流入终端大泽盆地的外源长河不被误判为近海短桩
                }
                double[] nqs = flowPair(st, nx, nz);
                if ((nqs.length > 3 && nqs[3] > 0.5)
                        || ((nqs.length <= 2 || nqs[2] <= 0.5) && maxUpstreamRiverDepth(st, cx, cz, 2) >= 2)) {
                    break;   // 已潜入喀斯特暗河，或外源长河（上游 ≥2 格）在内陆耗干入干河床，不再穿透干床误按近海短桩截杀
                }
                if (steps == 1) { entryX = x; entryZ = z; }
                else if (steps >= 2) { entryX = Integer.MIN_VALUE; entryZ = Integer.MIN_VALUE; }
                x = nx; z = nz;
                d = d8(st, x, z, nh);
            }
        }
        // 0064 / Wave 3B 干河床：霍顿超渗暴雨洪峰 qWash >= WASH_Q（或外源常流失水退化）在干旱格刻床不注常流水
        boolean wash = !river && !peak && dir >= 0 && qWash >= WASH_Q && aridWashZone;
        if (suppressedShortStub && !river && !wash && !peak && dir >= 0 && qWash >= WASH_Q && hasWashInflow(st, cx, cz)) {
            wash = true;
        }
        if (!suppressedShortStub && !river && !wash && dir >= 0 && dir <= 7 && hasRiverInflow(st, cx, cz)) {
            if (activeVolcCone || aridWashZone || qWash >= WASH_Q) {
                wash = true;
            }
        }
        if (river) {
            qrOut[0] = q;
            return null;
        }
        return store(st, new HCell(dir, wash ? qWash : q, Double.NaN, false, false, false, isOutletNeighbor(st, cx, cz), wash), cx, cz);
    }

    /** 0069：河格求解（下游水位已知）——复用已算好的 q 计算河道水位与 outlet 标并入库。 */
    private static HCell solveRiver(State st, int cx, int cz, int dir, double q, double downLevel) {
        double h = height(st, cx, cz);
        boolean hasDown = Double.isFinite(downLevel);
        double downCap = hasDown ? downLevel : h;   // 0066：互递归闩的 +∞ 不并入
        double baseFloor = hasDown ? Math.min(SEA, downLevel) : SEA;
        double level = Math.min(h, downCap + MAX_DROP);
        // 0063f / 阶段3B 岩性耦合下切：软岩沉积比硬结晶基底更易深切（√Q 比例）
        double rockH = rockHardnessAt(cellCenter(cx), cellCenter(cz));
        double incision = INCISE_PER_Q * (1.22 - 0.52 * rockH) * Math.sqrt(Math.max(0, q));
        level = Math.max(baseFloor, level - incision);
        // 0080k / Wave 4E (Branch 9) 河岸：水位 ≤ 本格河道沿线（大河含两侧断面）细地形最低处 − 岸高
        level = Math.min(level, channelFloor(st, cx, cz, dir, q) - bankHeight(cx, cz, q));
        // Wave 4D 排干/穿流洼地出口几何自洽下切（先成峡谷）：若上游存在物理判干/非湖洼地且其底床低于本格，
        // 出口鞍部必须切穿至洼底以下直至接入下游低地，从数学上根绝“逻辑已排干、河面却悬空在盆底上方数十格并整段干涸”
        double breachCap = breachedUpstreamFloor(st, cx, cz, h, dir, q);
        if (breachCap < level) {
            level = breachCap;
        }
        level = Math.max(baseFloor, level);
        // 0063g 汇口顶托：水位不得低于受水水面（→ 沿程单调不升）
        if (hasDown) level = Math.max(level, downLevel);
        return store(st, new HCell(dir, q, level, true, false, false, isOutletNeighbor(st, cx, cz), false), cx, cz);
    }

    private static final ThreadLocal<java.util.HashSet<Long>> ACTIVE_BREACH =
        ThreadLocal.withInitial(java.util.HashSet::new);

    /**
     * 排干/穿流非湖洼地的上游最低底床传递（严格基于无环 D8 + 纯地形/湖泊缓存，100% P6 序无关、P8 记忆化 O(1)）：
     * 仅当上游存在真实闭洼格（{@code !drainsRaw && uFill > uh + 1.0}）且非湖格/非湖溢出口时，
     * 向下游鞍部与出口坡传递其洼底河床高程 {@code uh - bankHeight}，一旦下游本格自然底床 {@code localFloor <= res} 即归还 {@code +∞} 终止传递。
     */
    private static double breachedUpstreamFloor(State st, int cx, int cz, double h, int dir, double q) {
        long k = key(cx, cz);
        Double cached = st.breachedFloor.get(k);
        if (cached != null) return cached;
        java.util.HashSet<Long> active = ACTIVE_BREACH.get();
        if (!active.add(k)) return Double.POSITIVE_INFINITY;
        try {
            double localFloor = Math.max(SEA, h - bankHeight(cx, cz, q));
            double res = Double.POSITIVE_INFINITY;
            int mask = d8InMask(st, cx, cz);
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                if (!flowsInto(st, ux, uz, cx, cz)) continue;
                double uq = flow(st, ux, uz);
                if (uq < SUSTAIN_Q * 0.8) continue;
                double uh = height(st, ux, uz);
                if (uh < SEA) continue;
                boolean uFast = drainsRaw(st, ux, uz);
                double uFill = uFast ? uh : fillLevel(st, ux, uz);
                if (!uFast && uFill > uh + 1e-9 && isLakeCell(st, ux, uz, uh, uFill)) {
                    // Wave 4E: 外流湖下切溢流口后，出口河道与下游鞍部水位不得高于湖面 eqLevel（根绝出湖河爬坡）
                    if (isExorheicWetLakeCell(st, ux, uz)) {
                        double uLakeLv = lakeLevelOf(st, ux, uz);
                        if (Double.isFinite(uLakeLv)) {
                            double uCap = Math.max(SEA, uLakeLv - 0.15);
                            if (uCap < res) res = uCap;
                        }
                    }
                    continue;
                }
                boolean uDepression = !uFast && uFill >= uh + LAKE_MIN_DEPTH;
                // Wave 4E (Branch 4): 活跃封闭内流湖盆干露坡面已改道入湖，严禁再穿破封闭盆壁
                if (uDepression && isEndoBasinSlopeCell(st, ux, uz)) continue;
                if (uDepression && !isOutletNeighbor(st, ux, uz)) {
                    double fineCenter = preHydroHeight(cellCenter(ux), cellCenter(uz));
                    double uFloor = Math.max(SEA, Math.min(uh, fineCenter) - 0.25);
                    if (uFloor < res) res = uFloor;
                }
                double uProp = breachedUpstreamFloor(st, ux, uz, uh, u, uq);
                if (Double.isFinite(uProp)) {
                    double stepped = Math.max(SEA, uProp - 0.35);
                    if (stepped < res) res = stepped;
                }
            }
            double out;
            if (!Double.isFinite(res)) {
                out = Double.POSITIVE_INFINITY;
            } else {
                double stopFloor = (dir >= 0 && dir <= 7)
                    ? Math.max(localFloor, channelFloor(st, cx, cz, dir, q) - bankHeight(cx, cz, q))
                    : localFloor;
                out = (res < stopFloor) ? res : Double.POSITIVE_INFINITY;
            }
            if (st.breachedFloor.size() > CACHE_MAX) st.breachedFloor.clear();
            st.breachedFloor.putIfAbsent(k, out);
            return out;
        } finally {
            active.remove(k);
        }
    }

    private static boolean isOutletNeighbor(State st, int cx, int cz) {
        return findSpillingLakeNeighbor(st, cx, cz) >= 0;
    }

    /** 岸高（水面低于沿线细地形最低处）：平原保留 0.80 基础浅嵌、山区最高 1.0 倍。 */
    static double bankHeight(int cx, int cz, double q) {
        double relief = 0.80 + 0.20 * (1.0 - lowland(cellCenter(cx), cellCenter(cz)));
        return (BANK0 + BANK_Q * Math.sqrt(Math.max(0, q))) * relief;
    }

    static final double BANK0 = 1.0, BANK_Q = 0.12;   // 0080k 河岸高（水面低于沿线细地形最低处）。0080m：2/0.25→1/0.12——用户"河都比原地形明显下切好几格"

    /**
     * 0080k：本格格心附近河道沿线（格心 → 下游段中点、格心 → 各入流段中点方向各走 FLOOR_REACH；扭曲空间里的直线段，
     * 反解到真实坐标）细地形的最低处。
     * 河段几何是这几个点之间的二次贝塞尔（控制点 = 格心），直线段足够近似。入流只取流量够成溪的邻格。
     */
    static double channelFloor(State st, int cx, int cz, int dir) {
        return channelFloor(st, cx, cz, dir, 0.0);
    }

    static double channelFloor(State st, int cx, int cz, int dir, double q) {
        double ccX = cellCenter(cx), ccZ = cellCenter(cz);
        double latW = q >= 12.0 ? Math.min(24.0, 0.72 * planformHalfWidth(q)) : 0.0;
        double m = floorAlong(st, ccX, ccZ, 0.5 * (ccX + cellCenter(cx + NEIGHBORS[dir][0])), 0.5 * (ccZ + cellCenter(cz + NEIGHBORS[dir][1])), latW);
        int mask = d8InMask(st, cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz) || flow(st, ux, uz) < STREAM_Q * 0.8) continue;
            m = Math.min(m, segFloor(st, ux, uz, u));   // 上游格心 → 本格心整条连线：其间的洼由本格（下游）切穿
        }
        return m;
    }

    /**
     * 0080k：格 (cx,cz) 心 → 下游格心整条连线上细地形的最低处（按格缓存）。
     * 格水位只定在格心，段中点原取两格水位平均——两格心之间的洼看不见，下游格心若在小梁上，"不低于下游"会把上游水位托起来，
     * 悬在洼上（逐列封顶又把它压成贴地，随地形爬升 → 顺流水面上升）。用它约束两处：下游格的水位、段中点的水位。
     */
    private static double[] segFloorPair(State st, int cx, int cz, int dir) {
        long k = key(cx, cz) * 31 + dir;
        Double vf = st.segf.get(k);
        Double vm = st.segmf.get(k);
        if (vf != null && vm != null) return new double[]{vf, vm};
        double[] pair = floorAlongFullAndMid(st, cellCenter(cx), cellCenter(cz),
                                             cellCenter(cx + NEIGHBORS[dir][0]), cellCenter(cz + NEIGHBORS[dir][1]));
        if (st.segf.size() > CACHE_MAX || st.segmf.size() > CACHE_MAX) {
            st.segf.clear();
            st.segmf.clear();
        }
        st.segf.put(k, pair[0]);
        st.segmf.put(k, pair[1]);
        return pair;
    }

    static double segFloor(State st, int cx, int cz, int dir) {
        Double v = st.segf.get(key(cx, cz) * 31 + dir);
        return v != null ? v : segFloorPair(st, cx, cz, dir)[0];
    }

    static double segMidFloor(State st, int cx, int cz, int dir) {
        Double v = st.segmf.get(key(cx, cz) * 31 + dir);
        return v != null ? v : segFloorPair(st, cx, cz, dir)[1];
    }

    /** 段中点（上游格 u → 下游格）水位：两格水位平均，且不高于沿线最低处 − 岸高；仅近海低缓落差段平滑放宽至前半段最低处，既防近海浅湾过早压死至 63，又不抬升陡崖/峡湾出口诱发悬垂跌水。 */
    private static double midLevel(State st, double lvUp, double lvDown, int ux, int uz, int u, double qMid) {
        double avg = 0.5 * (lvUp + lvDown);
        if (Double.isNaN(avg) || u < 0 || u > 7) return avg;
        double floorMin = Math.min(SEA, lvDown);
        double segMin = segFloor(st, ux, uz, u);
        if (lvDown <= SEA + 4.0 && lvUp > lvDown + 4.0) {
            double lowW = 1.0 - sstep01(((lvUp - lvDown) - 28.0) / 16.0);
            if (lowW > 0.0) {
                double midF = segMidFloor(st, ux, uz, u);
                if (midF > segMin) {
                    segMin = segMin + (midF - segMin) * lowW;
                }
            }
        }
        return Math.max(lvDown, Math.min(avg, Math.max(floorMin, segMin - bankHeight(ux, uz, qMid))));
    }

    private static double[] floorAlongFullAndMid(State st, double ax, double az, double bx, double bz) {
        double dxAB = bx - ax, dzAB = bz - az;
        double lenAB = Math.hypot(dxAB, dzAB);
        double nnx = lenAB > 1e-6 ? -dzAB / lenAB : 0.0;
        double nnz = lenAB > 1e-6 ? dxAB / lenAB : 1.0;
        double mFull = Double.MAX_VALUE;
        double mMid = Double.MAX_VALUE;
        for (int k = 0; k <= SEG_SAMPLES; k++) {
            double t = (double) k / SEG_SAMPLES;
            double px = ax + dxAB * t, pz = az + dzAB * t;
            double hLoc = preHydroHeight(px, pz);
            // Wave 4E (Branch 9): 仅在两侧地势显著低于中线（>4.5 格真陡坎/大崖肩）时压低水位，不因正常谷坡/峡湾岸坡额外埋深河道
            if (k > 0 && k < SEG_SAMPLES && (k & 1) == 0) {
                double hSide = Math.min(
                    preHydroHeight(px + 24.0 * nnx, pz + 24.0 * nnz),
                    preHydroHeight(px - 24.0 * nnx, pz - 24.0 * nnz));
                hLoc = Math.min(hLoc, hSide + 4.5);
            }
            if (hLoc < mFull) mFull = hLoc;
            if (k <= 7 && hLoc < mMid) mMid = hLoc;
        }
        return new double[]{mFull, mMid};
    }

    static final int SEG_SAMPLES = 12;   // 两格心连线 13 点（~40–60 格一点）

    private static double floorAlong(State st, double ax, double az, double bx, double bz, double latW) {
        double dxAB = bx - ax, dzAB = bz - az;
        double lenAB = Math.hypot(dxAB, dzAB);
        double nnx = lenAB > 1e-6 ? -dzAB / lenAB : 0.0;
        double nnz = lenAB > 1e-6 ? dxAB / lenAB : 1.0;
        double m = Double.MAX_VALUE;
        for (int k = 0; k <= FLOOR_SAMPLES; k++) {
            double t = FLOOR_REACH * k / FLOOR_SAMPLES;
            double px = ax + dxAB * t, pz = az + dzAB * t;
            double hLoc = preHydroHeight(px, pz);
            if (latW >= 7.0 && (k & 1) == 0) {
                double hSide = Math.min(
                    preHydroHeight(px + latW * nnx, pz + latW * nnz),
                    preHydroHeight(px - latW * nnx, pz - latW * nnz));
                hLoc = Math.min(hLoc, hSide + 4.5);
            }
            if (hLoc < m) m = hLoc;
        }
        return m;
    }

    static final int FLOOR_SAMPLES = 4;          // 每半段 5 点
    static final double FLOOR_REACH = 0.35;      // 只看格心附近（每半段前 35%，~90 格）：格水位是格心处的水位，
                                                 // 取整段最低（陡坡上即下游端）会把格心压到地面下几十格（试过：>30 格深切 0.9→1.8%）

    /** 0080m：有没有"按统一单遍滞后准则已成常流"的上游河/湖溢流/喀斯特暗河流入本格（P6 序无关）。 */
    static boolean hasRiverInflow(State st, int cx, int cz) {
        int mask = d8InMask(st, cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz)) continue;
            double[] uqs = flowPair(st, ux, uz);
            if (uqs.length > 2 && uqs[2] > 0.5) return true;
        }
        return false;
    }

    /** 上游是否有未受山峰抑制且满足干河床门槛的干旱来流格汇入本格（与求解顺序无关）。 */
    static boolean hasWashInflow(State st, int cx, int cz) {
        int mask = d8InMask(st, cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz) || isExorheicWetLakeCell(st, ux, uz)) continue;
            double[] ucc = cellClimate(st, ux, uz);
            if (!(ucc[0] < WASH_ARID || (ucc[4] / Math.max(15.0, ucc[3])) >= 1.55)) continue;
            double[] uqs = flowPair(st, ux, uz);
            double quWash = Math.max(uqs[0], uqs.length > 4 ? uqs[4] : 0.0);
            if (quWash < WASH_Q) continue;
            if (!isSuppressPeakOrVolcano(cellCenter(ux), cellCenter(uz), height(st, ux, uz))) return true;
        }
        return false;
    }

    /** 汇聚 >=3 条常流河/干河床支流（含 >=1 条常流支流）且 Q >= MULTI_BRANCH_MOUTH_Q 的大流域入海口免按短桩误杀。 */
    private static boolean isConvergingMultiBranchMouth(State st, int mx, int mz, double qMouth) {
        if ((qMouth / mouthRunoffScale(st, mx, mz)) < MULTI_BRANCH_MOUTH_Q) return false;
        int rivBranches = 0;
        int washBranches = 0;
        int mask = d8InMask(st, mx, mz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = mx - NEIGHBORS[u][0], uz = mz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, mx, mz)) continue;
            double[] uqs = flowPair(st, ux, uz);
            double qu = uqs[0];
            double quWash = Math.max(qu, uqs.length > 4 ? uqs[4] : 0.0);
            double[] ucc = cellClimate(st, ux, uz);
            if (uqs.length > 2 && uqs[2] > 0.5 && !isSecondaryShortMouthTributary(st, ux, uz, mx, mz)) {
                rivBranches++;
            } else if (!isSuppressPeakOrVolcano(cellCenter(ux), cellCenter(uz), height(st, ux, uz))
                    && (ucc[0] < WASH_ARID || (ucc[4] / Math.max(15.0, ucc[3])) >= 1.55)
                    && quWash >= WASH_Q) {
                washBranches++;
            }
        }
        return rivBranches >= 1 && (rivBranches + washBranches) >= 3;
    }

    /** 判别直接汇入海口格 (mx, mz) 的入口支流 (entryX, entryZ) 是否为非主干近岸短支（仅 1..2 粗格且 Q < MOUTH_TRIB_MIN_Q）。 */
    private static boolean isSecondaryShortMouthTributary(State st, int entryX, int entryZ, int mx, int mz) {
        if (entryX == Integer.MIN_VALUE || entryZ == Integer.MIN_VALUE) return false;
        double qEntry = flow(st, entryX, entryZ);
        if ((qEntry / mouthRunoffScale(st, entryX, entryZ)) >= MOUTH_TRIB_MIN_Q || isExorheicWetLakeCell(st, entryX, entryZ)) return false;
        // 若该支流上游≥2格（或自身某上游格本身有入流），整体非短支，不抑制（同时杜绝悬空河头）
        if (maxUpstreamRiverDepth(st, entryX, entryZ, 2) >= 2) return false;
        int entryMask = d8InMask(st, entryX, entryZ);
        for (int u = 0; u < 8; u++) {
            if ((entryMask & (1 << u)) == 0) continue;
            int ux = entryX - NEIGHBORS[u][0], uz = entryZ - NEIGHBORS[u][1];
            if (flowsInto(st, ux, uz, entryX, entryZ) && hasRiverInflow(st, ux, uz)) return false;
        }
        int bestX = Integer.MIN_VALUE, bestZ = Integer.MIN_VALUE;
        int bestDep = -1;
        double bestQ = -1.0, bestHash = -1.0;
        int mask = d8InMask(st, mx, mz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = mx - NEIGHBORS[u][0], uz = mz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, mx, mz)) continue;
            double[] uqs = flowPair(st, ux, uz);
            double qu = uqs[0];
            boolean canRiv = isExorheicWetLakeCell(st, ux, uz)
                || (uqs.length > 2 && uqs[2] > 0.5)
                || hasRiverInflow(st, ux, uz);
            if (!canRiv) continue;
            int du = maxUpstreamRiverDepth(st, ux, uz, 1);
            double hu = hash01(st.seed ^ 0x51A3L, ux, uz);
            if (du > bestDep
                    || (du == bestDep && (qu > bestQ + 1e-9 || (Math.abs(qu - bestQ) <= 1e-9 && hu > bestHash)))) {
                bestDep = du;
                bestQ = qu;
                bestHash = hu;
                bestX = ux;
                bestZ = uz;
            }
        }
        return bestX != Integer.MIN_VALUE && !(bestX == entryX && bestZ == entryZ);
    }

    /** 有界深度（无环）统计汇入 (cx, cz) 的最长可成河上游链深度 [0..maxDepth]；若直接承接外流湿湖溢流则返回 maxDepth。 */
    static int maxUpstreamRiverDepth(State st, int cx, int cz, int maxDepth) {
        if (maxDepth <= 0) return 0;
        int mask = d8InMask(st, cx, cz);
        int best = 0;
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz)) continue;
            if (isExorheicWetLakeCell(st, ux, uz) && flow(st, ux, uz) >= SUSTAIN_Q) return maxDepth;
            double[] uqs = flowPair(st, ux, uz);
            if (uqs.length <= 2 || uqs[2] <= 0.5) continue;
            int d = maxDepth <= 1 ? 1 : 1 + maxUpstreamRiverDepth(st, ux, uz, maxDepth - 1);
            if (d > best) {
                best = d;
                if (best >= maxDepth) return best;
            }
        }
        return best;
    }

    /** 0069：一格作为"下游"时贡献的水位（湖=湖面，海/内陆盆=anchor，其余=自身水位）。 */
    private static double downLevelOf(HCell c) {
        return c.level;
    }

    /** 纯地形 Barnes D8 路由（不依赖湖泊水平衡，供 resolveFineLakeBasin 统计外源入流，零循环依赖）。 */
    private static int d8Topo(State st, int cx, int cz, double h) {
        long k = key(cx, cz);
        Integer cached = st.d8Topo.get(k);
        if (cached != null) return cached;
        int d = d8Uncached(st, cx, cz);
        if (st.d8Topo.size() > CACHE_MAX) st.d8Topo.clear();
        st.d8Topo.put(k, d);
        return d;
    }

    /** 判别 (cx, cz) 是否为活跃封闭内流湖盆内的干露坡面格（已改道顺坡入湖）。 */
    private static boolean isEndoBasinSlopeCell(State st, int cx, int cz) {
        Integer ov = st.endoSlopeDir.get(key(cx, cz));
        if (ov != null) return ov >= 0;
        double h = height(st, cx, cz);
        if (h < SEA || drainsRaw(st, cx, cz)) return false;
        double fl = fillLevel(st, cx, cz);
        if (fl <= h + 1e-9 || !isCandidateLakeCell(st, cx, cz, h, fl)) return false;
        resolveFineLakeBasin(st, cx, cz, h, fl);
        ov = st.endoSlopeDir.get(key(cx, cz));
        return ov != null && ov >= 0;
    }

    /**
     * D8 主选（Wave 3B-3 + Wave 4E Branch 4：活跃封闭内流湖盆内干露坡面自动顺坡汇入现存湿湖、封闭湿湖作终端汇 -1，严格无环）。
     */
    static int d8(State st, int cx, int cz, double h) {
        long k = key(cx, cz);
        Integer cached = st.d8.get(k);
        if (cached != null) return cached;
        int d = d8Topo(st, cx, cz, h);
        boolean canCache = true;
        if (h >= SEA && !drainsRaw(st, cx, cz)) {
            double fl = fillLevel(st, cx, cz);
            if (fl > h + 1e-9 && isCandidateLakeCell(st, cx, cz, h, fl)) {
                Integer ov = st.endoSlopeDir.get(k);
                if (ov == null) {
                    resolveFineLakeBasin(st, cx, cz, h, fl);
                    ov = st.endoSlopeDir.get(k);
                }
                if (ov == null) {
                    canCache = false;
                } else if (ov >= -1) {
                    d = ov;
                }
            }
        }
        if (canCache) {
            if (st.d8.size() > CACHE_MAX) st.d8.clear();
            st.d8.put(k, d);
        }
        return d;
    }

    private static boolean isQuadLower(double ra, double tba, double rb, double tbb) {
        return ra < rb - 1e-12 || (Math.abs(ra - rb) <= 1e-12 && tba > tbb);
    }

    private static int d8Uncached(State st, int cx, int cz) {
        double r0 = route(st, cx, cz);
        boolean selfFast = drainsRaw(st, cx, cz);
        double[] drop = new double[8];
        double[] rq = new double[8];
        double[] tbN = new double[8];
        double[] nhArr = new double[8];
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double nh = height(st, nx, nz);
            nhArr[d] = nh;
            tbN[d] = tieBreak(st, nx, nz);
            if (nh >= r0) { drop[d] = -1; rq[d] = nh; continue; }
            double rn;
            if (drainsRaw(st, nx, nz)) rn = nh;
            else if (selfFast) { drop[d] = -1; rq[d] = Double.NaN; continue; }
            else rn = route(st, nx, nz);
            rq[d] = nh < SEA ? nh : rn;
            if (r0 >= SEA && nh < SEA) {
                rn = Math.max(SEA - 0.5, rn);
            }
            drop[d] = (r0 - rn) / (d % 2 == 0 ? 1 : Math.sqrt(2));
        }
        for (int d = 1; d < 8; d += 2) {
            if (drop[d] <= 1e-12) continue;
            int c1 = (d - 1) & 7, c2 = (d + 1) & 7;
            if (Double.isNaN(rq[c1])) {
                int cx1 = cx + NEIGHBORS[c1][0], cz1 = cz + NEIGHBORS[c1][1];
                rq[c1] = nhArr[c1] < SEA ? nhArr[c1] : (nhArr[c1] > rq[d] + 1e-12 ? nhArr[c1] : route(st, cx1, cz1));
            }
            if (Double.isNaN(rq[c2])) {
                int cx2 = cx + NEIGHBORS[c2][0], cz2 = cz + NEIGHBORS[c2][1];
                rq[c2] = nhArr[c2] < SEA ? nhArr[c2] : (nhArr[c2] > rq[d] + 1e-12 ? nhArr[c2] : route(st, cx2, cz2));
            }
            if (isQuadLower(rq[c1], tbN[c1], rq[d], tbN[d])
                    || isQuadLower(rq[c2], tbN[c2], rq[d], tbN[d])) {
                drop[d] = -1;
            }
        }
        int dir = -1;
        double best = 1e-12, tbA = 0.0;
        for (int d = 0; d < 8; d++) {
            if (drop[d] <= 1e-12) continue;
            if (drop[d] > best + 1e-12 || (Math.abs(drop[d] - best) <= 1e-12 && tbN[d] > tbA)) {
                best = drop[d];
                dir = d;
                tbA = tbN[d];
            }
        }
        return dir;
    }

    /** 原始高程上的 D8（填充面快路径用：严格下降到海 ⇔ 不在洼地里）。 */
    static int d8Raw(State st, int cx, int cz, double h) {
        int dir = -1;
        double best = 1e-9;
        double tbA = 0;
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double drop = (h - height(st, nx, nz)) / (d % 2 == 0 ? 1 : Math.sqrt(2));
            if (drop > best) { best = drop; dir = d; tbA = tieBreak(st, nx, nz); }
            else if (dir >= 0 && drop > 0 && Math.abs(drop - best) < 1e-9) {
                double tb = tieBreak(st, nx, nz);
                if (tb > tbA) { dir = d; best = drop; tbA = tb; }
            }
        }
        return dir;
    }

    static double tieBreak(State st, int x, int z) {
        return hash01(st.seed ^ 0x61EL, x, z);
    }


    /** 阶段 3B 粗格全流域上游累积产沙通量（纯地形+气候+流域地形梯度，在 flow() 单遍 DFS 同步算出）。 */
    public static double cellSedFlux(int cx, int cz) {
        return flowPair(state(), cx, cz)[1];
    }

    /** Wave 3B 粗格 512m 全局守恒 LGM 冰通量（供 MountainFastScape 承接边界外流冰川与峡湾大冰流）。 */
    public static double cellIceFlux(int cx, int cz) {
        State st = state();
        if (height(st, cx, cz) < SEA) return 0.0;
        double[] fqs = flowPair(st, cx, cz);
        return fqs.length > 5 ? fqs[5] : 0.0;
    }

    /** 任意世界坐标的双线性连续 512m 守恒冰通量插值。 */
    public static double iceFluxAt(double x, double z) {
        State st = state();
        double u = (x - CELL * 0.5) / CELL;
        double v = (z - CELL * 0.5) / CELL;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double tx = u - i, tz = v - j;
        double q00 = height(st, i, j) >= SEA ? flowPair(st, i, j)[5] : 0.0;
        double q10 = height(st, i + 1, j) >= SEA ? flowPair(st, i + 1, j)[5] : 0.0;
        double q01 = height(st, i, j + 1) >= SEA ? flowPair(st, i, j + 1)[5] : 0.0;
        double q11 = height(st, i + 1, j + 1) >= SEA ? flowPair(st, i + 1, j + 1)[5] : 0.0;
        double a = q00 + (q10 - q00) * tx;
        double b = q01 + (q11 - q01) * tx;
        return Math.max(0.0, a + (b - a) * tz);
    }

    private static double cellSedProduction(State st, int x, int z, double h, double pRaw) {
        int d = d8(st, x, z, h);
        double hn = (d >= 0 && d <= 7) ? height(st, x + NEIGHBORS[d][0], z + NEIGHBORS[d][1]) : SEA;
        double stepDist = (d >= 0 && (d & 1) == 1) ? 1.41421356237 : 1.0;
        double dh = Math.max(0.0, h - hn) / stepDist;
        double upW = sstep01((h - 68.0) / 85.0);
        double slpW = Math.min(2.5, dh / 14.0);
        double runW = 0.25 + 0.75 * Math.min(1.5, pRaw * 1.6);
        double alpW = 1.0 + 0.45 * sstep01((h - 140.0) / 70.0);
        return AREA_UNIT * (0.12 + 0.88 * upW) * (0.25 + slpW) * runW * alpW;
    }

    private static double cellSedKeep(State st, int x, int z, double h) {
        int d = d8(st, x, z, h);
        double hn = (d >= 0 && d <= 7) ? height(st, x + NEIGHBORS[d][0], z + NEIGHBORS[d][1]) : SEA;
        double stepDist = (d >= 0 && (d & 1) == 1) ? 1.41421356237 : 1.0;
        double dh = Math.max(0.0, h - hn) / stepDist;
        return 0.84 + 0.12 * sstep01(dh / 4.0);
    }

    /** 流量与产沙/洪峰/冰通量（记忆化单遍迭代 DFS）：{Q, sedFlux, perennial(1/0), karstLen, qFlash, qIce}。
     *  外流与内流湿湖统一走单遍水平衡（扣减湖面净蒸发增量，净溢出沿路由面 {@code d8} 下传；泥沙沉降滞留 80%）。 */
    static double flow(State st, int cx, int cz) {
        return flowPair(st, cx, cz)[0];
    }

    private static double[] flowPair(State st, int cx, int cz) {
        long root = key(cx, cz);
        double[] cached = st.qSed.get(root);
        if (cached != null) return cached;
        Deque<long[]> stack = new ArrayDeque<>();
        Map<Long, Boolean> onStack = new HashMap<>();
        Map<Long, double[]> localQS = new HashMap<>();
        stack.push(new long[]{cx, cz, 0, 0});
        while (!stack.isEmpty()) {
            long[] e = stack.pop();
            int x = (int) e[0], z = (int) e[1];
            long k = key(x, z);
            if (e[2] == 1) {   // 合并：单遍同步累积水量、上游产沙、霍顿超渗洪峰与 LGM 冰通量，再按各自分流规则扣减衰减
                double[] cc = cellClimate(st, x, z);
                double pClim = cc[0], rNorm = cc[1], tCell = cc[2], pMm = cc[3], petMm = cc[4], amp = cc[5], runoffMm = cc[6];
                double qIn = (runoffMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
                double h = height(st, x, z);
                int dSelf = d8(st, x, z, h);
                double dnStepDist = (dSelf >= 0 && (dSelf & 1) == 1) ? 1.41421356237 : 1.0;
                double hDn = (dSelf >= 0 && dSelf <= 7) ? height(st, x + NEIGHBORS[dSelf][0], z + NEIGHBORS[dSelf][1]) : SEA;
                double dhDown = (dSelf >= 0 && dSelf <= 7) ? Math.max(0.0, h - hDn) / dnStepDist : 0.0;
                double phi = petMm / Math.max(15.0, pMm);
                double tSum = tCell + amp;
                double fBare = sstep01((phi - 1.1) / 1.4);
                double fConv = sstep01((tSum - 2.0) / 10.0) * sstep01((pMm - 4.0) / 22.0);
                double fSlope = 0.25 + 0.75 * sstep01(dhDown / 6.0);
                double qFlashIn = 0.52 * fBare * fConv * fSlope * Math.pow(pMm / (pMm + 180.0), 0.45) * AREA_UNIT;
                double qIceIn = 0.0;
                double sed = cellSedProduction(st, x, z, h, rNorm);
                double sedKeep = cellSedKeep(st, x, z, h);
                int inMask = (int) e[3];
                boolean missing = false;
                boolean hasUpPerennial = false;
                int perennialInCount = 0;
                int singleUpX = 0, singleUpZ = 0;
                int maxUpKarstLen = 0;
                for (int d = 0; d < 8; d++) {
                    if ((inMask & (1 << d)) == 0) continue;
                    int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                    long uk = key(ux, uz);
                    double[] uqs = localQS.get(uk);
                    if (uqs == null) {
                        uqs = st.qSed.get(uk);
                        if (uqs != null) localQS.put(uk, uqs);
                    }
                    if (uqs == null) {
                        if (onStack.containsKey(uk)) {
                            continue;
                        }
                        if (!missing) {
                            stack.push(e);
                            missing = true;
                        }
                        stack.push(new long[]{ux, uz, 0, 0});
                    } else if (!missing) {
                        double uq = uqs[0];
                        qIn += uq;
                        sed += uqs[1] * sedKeep;
                        if (uqs.length > 4) qFlashIn += uqs[4];
                        if (uqs.length > 5) qIceIn += uqs[5];
                        if (uqs.length > 2 && uqs[2] > 0.5) {
                            hasUpPerennial = true;
                            perennialInCount++;
                            singleUpX = ux;
                            singleUpZ = uz;
                        }
                        if (uqs.length > 3 && uqs[3] > maxUpKarstLen) {
                            maxUpKarstLen = (int) Math.round(uqs[3]);
                        }
                    }
                }
                if (missing) continue;
                boolean isKarst = false;
                if (hasUpPerennial && perennialInCount == 1 && maxUpKarstLen < KARST_MAX_CELLS
                        && qIn >= KARST_CONDUIT_MIN_Q && qIn <= KARST_CONDUIT_MAX_Q
                        && pClim >= KARST_MIN_PRECIP && tCell >= KARST_MIN_TEMP
                        && qualifiesKarstConduitCell(st, x, z, h, qIn, singleUpX, singleUpZ, maxUpKarstLen)) {
                    isKarst = true;
                }
                double ccx = cellCenter(x), ccz = cellCenter(z);
                double qIce = (qIceIn <= 0.0 && tCell > 12.0)
                    ? 0.0
                    : Math.max(0.0, qIceIn + (MacroClimate.lgmGlacierMassBalance(ccx, ccz, h) / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT);
                double[] pair;
                if (isKarst) {
                    double q = qIn * 0.98;
                    sed *= 0.35;
                    pair = new double[]{q, sed, 1.0, maxUpKarstLen + 1.0, 0.0, qIce};
                } else {
                    double loss = cellChannelLoss(st, x, z, qIn, pClim, petMm, tCell, hasUpPerennial || qIn >= 2.8);
                    // Wave 4E (Branch 10 护栏): 收缩内流湖暴露盐滩坡面上的常流入湖主河减弱蒸渗耗损，杜绝河道在盐滩上断头未入湖
                    if (hasUpPerennial && qIn >= SUSTAIN_Q && isEndoBasinSlopeCell(st, x, z)) {
                        loss *= 0.25;
                    }
                    double qAvail = Math.max(0.0, qIn - loss);
                    double q = qAvail;
                    if (isMarshNmsPeak(st, x, z)) {
                        MarshCell mc = settleMarshWaterBalance(st, x, z, qAvail, pClim, pMm, petMm, tCell, hasUpPerennial);
                        st.marshCells.put(k, mc);
                        if (mc != NO_MARSH_CELL) {
                            q = mc.qOut();
                            sed *= (1.0 - 0.68 * mc.areaFrac());
                        }
                    }
                    if (q <= 1e-6) sed = 0.0;
                    boolean activeVolc = MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78);
                    boolean ridgePeak = MacroTerrain.heightMacro(ccx, ccz) > h + MTN_SUPPRESS;
                    boolean perennial = !activeVolc
                        && ((hasUpPerennial && q >= SUSTAIN_Q) || (!ridgePeak && q >= riverNeed(x, z, pClim, phi, tCell)));
                    double flatW = 1.0 - sstep01(dhDown / 4.5);
                    double qFlash = Math.max(0.0, qFlashIn * (0.90 - 0.38 * flatW) - 0.35 * flatW * (1.0 - fSlope * 0.5));
                    if (!perennial && hasUpPerennial) qFlash = Math.max(qFlash, q);
                    pair = new double[]{q, sed, perennial ? 1.0 : 0.0, 0.0, qFlash, qIce};
                }
                localQS.put(k, pair);
                st.qSed.put(k, pair);
                onStack.remove(k);
                continue;
            }
            if (onStack.containsKey(k) || localQS.containsKey(k)) continue;
            double[] cachedNode = st.qSed.get(k);
            if (cachedNode != null) {
                localQS.put(k, cachedNode);
                continue;
            }
            double hx = height(st, x, z);
            if (hx >= SEA && !drainsRaw(st, x, z)) {
                double fl = fillLevel(st, x, z);
                if (isLakeCell(st, x, z, hx, fl)) {
                    BasinBalance eb = lakeBasinBalance(st, x, z, fl);
                    boolean isSpill = !eb.dry() && eb.qOut() > 0.0 && rawKey(x, z) == eb.spillKey();
                    double[] pair = isSpill
                        ? new double[]{eb.qOut(), eb.sedOut(), eb.qOut() >= SUSTAIN_Q ? 1.0 : 0.0, 0.0, 0.0, eb.qIceOut()}
                        : new double[]{0.0, 0.0, 0.0, 0.0, 0.0, 0.0};
                    localQS.put(k, pair);
                    st.qSed.put(k, pair);
                    continue;
                }
            }
            onStack.put(k, Boolean.TRUE);
            int inMask = 0;
            for (int d = 0; d < 8; d++) {
                int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                if (!flowsInto(st, ux, uz, x, z)) continue;
                inMask |= 1 << d;
            }
            stack.push(new long[]{x, z, 1, inMask});
            for (int d = 0; d < 8; d++) {
                if ((inMask & (1 << d)) == 0) continue;
                int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                long uk = key(ux, uz);
                if (localQS.containsKey(uk) || onStack.containsKey(uk)) continue;
                double[] ukQS = st.qSed.get(uk);
                if (ukQS != null) {
                    localQS.put(uk, ukQS);
                } else {
                    stack.push(new long[]{ux, uz, 0, 0});
                }
            }
        }
        if (st.qSed.size() > CACHE_MAX) {
            st.qSed.clear();
            st.marshCells.clear();
        }
        double[] rootQS = localQS.get(root);
        if (rootQS != null) return rootQS;
        double[] qs = st.qSed.get(root);
        if (qs != null) return qs;
        double[] cc0 = cellClimate(st, cx, cz);
        return new double[]{(cc0[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT, 0.0, 0.0, 0.0, 0.0, 0.0};
    }

    private static boolean isKarstStaticCandidate(State st, int cx, int cz) {
        long k = key(cx, cz);
        Boolean cached = st.karstStatic.get(k);
        if (cached != null) return cached;
        boolean ok = false;
        double h = height(st, cx, cz);
        if (h >= SEA + 3.0) {
            double ccx = cellCenter(cx), ccz = cellCenter(cz);
            double[] uw = unwarp(st, ccx, ccz);
            if (!MacroTerrain.hasActiveVolcanoConeWithinQ(uw[0], uw[1], 0.78)) {
                double pClim = precip(st, cx, cz);
                double tCell = cellTemp(st, cx, cz);
                if (pClim >= KARST_MIN_PRECIP && tCell >= KARST_MIN_TEMP) {
                    double[] tg = MacroTerrain.geology(ccx, ccz);
                    double[] g = com.wegener.terrain.Geology.fromGeology(tg, pClim, tCell);
                    if (g[com.wegener.terrain.Geology.CARBONATE] >= KARST_MIN_CARB
                            && g[com.wegener.terrain.Geology.VOLC] < 0.25
                            && preHydroHeight(uw[0], uw[1]) >= SEA + 12.0) {
                        ok = true;
                    }
                }
            }
        }
        if (st.karstStatic.size() > CACHE_MAX) st.karstStatic.clear();
        Boolean prev = st.karstStatic.putIfAbsent(k, ok);
        return prev != null ? prev : ok;
    }

    /** 纯 O(1) 无递归地形坡脚搜索：沿喀斯特格轴线 (up->dn) 在 f∈[0.50, 0.86] 定位岩溶陡崖/山梁进入下游河谷的真实坡脚点。 */
    private static double[] karstResurgenceFoot(State st, double upX, double upZ, double dnX, double dnZ, double targetBankH) {
        double bestX = upX + 0.50 * (dnX - upX), bestZ = upZ + 0.50 * (dnZ - upZ);
        double bestH = Double.POSITIVE_INFINITY, bestF = 0.50;
        for (int i = 0; i < 16; i++) {
            double f = 0.50 + 0.36 * i / 15.0;
            double wx = upX + f * (dnX - upX), wz = upZ + f * (dnZ - upZ);
            double[] rw = unwarp(st, wx, wz);
            double hf = preHydroHeight(rw[0], rw[1]);
            if (hf < bestH) {
                bestH = hf;
                bestX = wx;
                bestZ = wz;
                bestF = f;
            }
            if (hf <= targetBankH + 2.0) {
                bestH = hf;
                bestX = wx;
                bestZ = wz;
                bestF = f;
                break;
            }
        }
        return new double[]{bestX, bestZ, bestH, bestF};
    }

    private static boolean qualifiesKarstConduitCell(State st, int cx, int cz, double h, double qIn,
                                                     int ux, int uz, int prevKarstLen) {
        if (!isKarstStaticCandidate(st, cx, cz)) return false;
        if (isCandidateLakeCell(st, cx, cz, h, fillLevel(st, cx, cz))) return false;
        if (prevKarstLen == 0) {
            double uh = height(st, ux, uz);
            if (!drainsRaw(st, ux, uz) && isCandidateLakeCell(st, ux, uz, uh, fillLevel(st, ux, uz))) return false;
        }
        int dir = d8(st, cx, cz, h);
        if (dir < 0 || dir > 7) return false;
        int dnx = cx + NEIGHBORS[dir][0], dnz = cz + NEIGHBORS[dir][1];
        double dnH = height(st, dnx, dnz);
        if (dnH < SEA + 2.0) return false;
        if (!drainsRaw(st, dnx, dnz) && isCandidateLakeCell(st, dnx, dnz, dnH, fillLevel(st, dnx, dnz))) return false;
        double dnCcx = cellCenter(dnx), dnCcz = cellCenter(dnz);
        double[] dnUw = unwarp(st, dnCcx, dnCcz);
        if (MacroTerrain.hasActiveVolcanoConeWithinQ(dnUw[0], dnUw[1], 0.78)) return false;
        if (isMarshNmsPeak(st, cx, cz) || isMarshNmsPeak(st, dnx, dnz)) return false;

        // 避开距海 ≤2 格近岸短桩区间（确保大泉涌出口距海 ≥3 粗格，纯地形 O(1) 无环检查）
        int tx = dnx, tz = dnz, td = d8(st, tx, tz, dnH);
        for (int step = 0; step < 2; step++) {
            if (td < 0 || td > 7) return false;
            tx += NEIGHBORS[td][0];
            tz += NEIGHBORS[td][1];
            double th = height(st, tx, tz);
            if (th < SEA) return false;
            td = d8(st, tx, tz, th);
        }

        int uDir = -1;
        for (int k = 0; k < 8; k++) {
            if (ux + NEIGHBORS[k][0] == cx && uz + NEIGHBORS[k][1] == cz) { uDir = k; break; }
        }
        double upCcx = cellCenter(ux), upCcz = cellCenter(uz);
        double ccx = cellCenter(cx), ccz = cellCenter(cz);

        double dnFloor = Math.min(dnH, Math.min(preHydroHeight(dnUw[0], dnUw[1]), segFloor(st, cx, cz, dir)));
        double dnBase = Math.max(SEA + 0.8, dnFloor - bankHeight(dnx, dnz, qIn) - 1.5);
        double dnBankTarget = Math.max(SEA + 2.3, dnFloor);
        double[] resFoot = karstResurgenceFoot(st, ccx, ccz, dnCcx, dnCcz, dnBankTarget);
        if (resFoot[2] - dnBankTarget > KARST_MAX_RESURG_CUT) return false;

        double sx = 0.5 * (upCcx + ccx), sz = 0.5 * (upCcz + ccz);
        double[] ponorRw = unwarp(st, sx, sz);
        double hPonor = preHydroHeight(ponorRw[0], ponorRw[1]);
        double upFloor = uDir >= 0
            ? Math.min(height(st, ux, uz), Math.min(segMidFloor(st, ux, uz, uDir), hPonor))
            : Math.min(height(st, ux, uz), hPonor);
        if (upFloor < dnBase + 2.0) return false;
        double ponorEst = Math.max(dnBase + 1.5, upFloor - bankHeight(ux, uz, qIn));
        double phreatic = Math.min(4.0, 0.25 * (ponorEst - dnBase));

        double ex = resFoot[0], ez = resFoot[1], hRes = resFoot[2];
        double minIntOv = Double.POSITIVE_INFINITY;
        double maxMidOv = Double.NEGATIVE_INFINITY;
        double maxConvex = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 9; i++) {
            double u = 0.15 + 0.70 * i / 8.0;
            double px, pz;
            if (u <= 0.5) {
                double s = u * 2.0;
                px = sx + (ccx - sx) * s;
                pz = sz + (ccz - sz) * s;
            } else {
                double s = (u - 0.5) * 2.0;
                px = ccx + (ex - ccx) * s;
                pz = ccz + (ez - ccz) * s;
            }
            double[] rw = unwarp(st, px, pz);
            double hSurf = preHydroHeight(rw[0], rw[1]);
            double gradeY = dnBase + phreatic * (1.0 - u);
            double ov = hSurf - gradeY;
            if (ov < KARST_MIN_OV) return false;
            if (ov < minIntOv) minIntOv = ov;
            if (u >= 0.30 && u <= 0.70 && ov > maxMidOv) maxMidOv = ov;
            if (u >= 0.20 && u <= 0.80) {
                double hChord = hPonor + (hRes - hPonor) * u;
                double conv = hSurf - hChord;
                if (conv > maxConvex) maxConvex = conv;
            }
        }
        if (maxMidOv < KARST_MID_OV) return false;
        if (prevKarstLen == 0) {
            boolean ridgeBar = maxConvex >= KARST_MIN_CONVEX;
            boolean scarpBar = maxMidOv >= KARST_SCARP_MID_OV && minIntOv >= KARST_SCARP_MIN_OV && maxConvex >= -2.0;
            if (!ridgeBar && !scarpBar) return false;
        }
        return true;
    }

    /** 0.6.0 C-Fusion 查询指定世界坐标包围盒（含洞门与封水壳缓冲）附近活跃的端到端喀斯特暗河走廊（非碳酸盐区块 O(1) 早退）。 */
    public static java.util.List<KarstConduit> karstConduitsNear(int minX, int minZ, int maxX, int maxZ) {
        State st = state();
        int c0x = cellX(minX) - 1, c1x = cellX(maxX) + 1;
        int c0z = cellZ(minZ) - 1, c1z = cellZ(maxZ) + 1;
        java.util.List<KarstConduit> out = null;
        java.util.HashSet<Long> seenIds = null;
        for (int cz = c0z; cz <= c1z; cz++) {
            for (int cx = c0x; cx <= c1x; cx++) {
                if (!isKarstStaticCandidate(st, cx, cz)) continue;
                HCell c = cell(st, cx, cz);
                if (!c.karst) continue;
                KarstConduit kc = karstConduitForCell(st, cx, cz);
                if (kc == NO_KARST_CONDUIT) continue;
                if (maxX < kc.minX() || minX > kc.maxX() || maxZ < kc.minZ() || minZ > kc.maxZ()) continue;
                if (seenIds == null) {
                    seenIds = new java.util.HashSet<>(4);
                    out = new java.util.ArrayList<>(2);
                }
                if (seenIds.add(kc.id())) out.add(kc);
            }
        }
        return out == null ? java.util.Collections.emptyList() : out;
    }

    /**
     * 查询与 [minX..maxX, minZ..maxZ] 外扩 margin 格窗口重叠的真实岩壁喀斯特干流源头：
     * 返回 {hx, hz, dx0, dz0, lv0, Drainage.HEAD_KARST_CAVE, poolR}，供深层溶洞系统配对刻蚀伏流大泉洞口。
     */
    public static java.util.List<double[]> karstRiverHeadwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        State st = state();
        int cx0 = Math.floorDiv((int) Math.floor(minX - margin - 128.0), CELL);
        int cx1 = Math.floorDiv((int) Math.floor(maxX + margin + 128.0), CELL);
        int cz0 = Math.floorDiv((int) Math.floor(minZ - margin - 128.0), CELL);
        int cz1 = Math.floorDiv((int) Math.floor(maxZ + margin + 128.0), CELL);
        java.util.List<double[]> out = new java.util.ArrayList<>();
        for (int cz = cz0; cz <= cz1; cz++) {
            for (int cx = cx0; cx <= cx1; cx++) {
                HCell hc = cell(st, cx, cz);
                if (hc == null || !hc.river || hc.wash || !Double.isFinite(hc.level) || hc.level < SEA + 4.0) continue;
                for (Piece pc : cellPieces(st, cx, cz)) {
                    if (!pc.isHead || !pc.karstHead || pc.ownerCx != cx || pc.ownerCz != cz) continue;
                    double[] hw = pc.headWorld(st);
                    if (hw[0] < minX - margin || hw[0] > maxX + margin
                        || hw[1] < minZ - margin || hw[1] > maxZ + margin) continue;
                    double poolR = Math.max(3.5, Math.min(8.0, com.wegener.hydro.Discharge.halfWidth(pc.q0) * 1.15));
                    out.add(new double[]{hw[0], hw[1], hw[2], hw[3], pc.l0, 2.0, poolR});
                }
            }
        }
        return out;
    }

    private static KarstConduit karstConduitForCell(State st, int cx, int cz) {
        long k = key(cx, cz);
        KarstConduit cached = st.karstConduits.get(k);
        if (cached != null) return cached;

        // 回溯整条连续喀斯特格链的起点 (startCx, startCz)
        int curX = cx, curZ = cz;
        int guard = 0;
        while (guard++ <= KARST_MAX_CELLS + 1) {
            int mask = d8InMask(st, curX, curZ);
            int upKarstX = Integer.MIN_VALUE, upKarstZ = 0;
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = curX - NEIGHBORS[u][0], uz = curZ - NEIGHBORS[u][1];
                if (!flowsInto(st, ux, uz, curX, curZ)) continue;
                HCell up = cell(st, ux, uz);
                if (up.karst && up.dir == u) {
                    upKarstX = ux;
                    upKarstZ = uz;
                    break;
                }
            }
            if (upKarstX == Integer.MIN_VALUE) break;
            curX = upKarstX;
            curZ = upKarstZ;
        }
        int startCx = curX, startCz = curZ;
        long startKey = key(startCx, startCz);
        KarstConduit rootCached = st.karstConduits.get(startKey);
        if (rootCached != null) {
            st.karstConduits.putIfAbsent(k, rootCached);
            return rootCached;
        }

        // 查找入口地表湿河 (preCx, preCz)
        int preCx = Integer.MIN_VALUE, preCz = 0;
        double bestPreQ = -1.0;
        int preMask = d8InMask(st, startCx, startCz);
        for (int u = 0; u < 8; u++) {
            if ((preMask & (1 << u)) == 0) continue;
            int ux = startCx - NEIGHBORS[u][0], uz = startCz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, startCx, startCz)) continue;
            HCell up = cell(st, ux, uz);
            if (up.river && !up.wash && up.dir == u && up.q > bestPreQ) {
                bestPreQ = up.q;
                preCx = ux;
                preCz = uz;
            }
        }
        if (preCx == Integer.MIN_VALUE) {
            st.karstConduits.putIfAbsent(k, NO_KARST_CONDUIT);
            return NO_KARST_CONDUIT;
        }

        // 沿下游追踪全链路 [start -> ... -> end] 与出口地表湿河 (postCx, postCz)
        java.util.List<int[]> chainCells = new java.util.ArrayList<>(KARST_MAX_CELLS);
        int wx = startCx, wz = startCz;
        int endCx = startCx, endCz = startCz;
        int postCx = Integer.MIN_VALUE, postCz = 0;
        double qChain = 0.0;
        for (int step = 0; step <= KARST_MAX_CELLS; step++) {
            HCell hc = cell(st, wx, wz);
            if (!hc.karst) {
                if (hc.river) {
                    postCx = wx;
                    postCz = wz;
                }
                break;
            }
            chainCells.add(new int[]{wx, wz});
            endCx = wx;
            endCz = wz;
            qChain = Math.max(qChain, hc.q);
            if (hc.dir < 0 || hc.dir > 7) break;
            wx += NEIGHBORS[hc.dir][0];
            wz += NEIGHBORS[hc.dir][1];
        }
        if (chainCells.isEmpty() || postCx == Integer.MIN_VALUE) {
            st.karstConduits.putIfAbsent(k, NO_KARST_CONDUIT);
            return NO_KARST_CONDUIT;
        }

        // 读取上游落水洞口与下游大泉洞口的真实反扭曲河道端坐标、水位、Manning 半宽与世界空间切向
        HCell preCell = cell(st, preCx, preCz);
        HCell postCell = cell(st, postCx, postCz);
        double[] ponorW = unwarp(st, 0.5 * (cellCenter(preCx) + cellCenter(startCx)),
                                     0.5 * (cellCenter(preCz) + cellCenter(startCz)));
        double ponorLv = Double.isFinite(preCell.level) ? preCell.level - 0.5 : height(st, preCx, preCz) - 1.5;
        double ponorTx = Double.NaN, ponorTz = Double.NaN;
        double ponorRivHw = Double.NaN;
        for (Piece pc : cellPieces(st, preCx, preCz)) {
            if (!pc.wash && pc.outCx == startCx && pc.outCz == startCz && pc.pl != null && pc.pl.xs.length >= 2) {
                int np = pc.pl.xs.length;
                ponorW = unwarp(st, pc.pl.xs[np - 1], pc.pl.zs[np - 1]);
                double mLv = pc.monoLevelAt(st, 1.0);
                if (!Double.isFinite(mLv)) mLv = pc.l2;
                if (Double.isFinite(mLv)) ponorLv = seaSnapFor(mLv, pc.seaSnapFloor);
                for (int pi = np - 2; pi >= 0; pi--) {
                    double[] rPrev = unwarp(st, pc.pl.xs[pi], pc.pl.zs[pi]);
                    double tdx = ponorW[0] - rPrev[0], tdz = ponorW[1] - rPrev[1];
                    double tLen = Math.hypot(tdx, tdz);
                    if (tLen >= 16.0 || pi == 0) {
                        if (tLen > 1e-6) {
                            ponorTx = tdx / tLen;
                            ponorTz = tdz / tLen;
                        }
                        break;
                    }
                }
                double[] hyd = new double[3];
                double qEnd = Math.max(0.0, qAt(1.0, pc.q0, pc.q1, pc.q2, pc.jn));
                evalPieceHydraulics(pc, 1.0, qEnd, 0.0, ponorLv, 1.0 - pc.pl.lw2, 0.0, 0.0, 1.0, 0.0, false, hyd);
                ponorRivHw = Math.max(2.5, Math.min(10.0, hyd[0]));
                break;
            }
        }
        double[] resurgW = unwarp(st, 0.5 * (cellCenter(endCx) + cellCenter(postCx)),
                                      0.5 * (cellCenter(endCz) + cellCenter(postCz)));
        double resurgLv = Double.isFinite(postCell.level) ? postCell.level + 0.5 : height(st, postCx, postCz) - 1.5;
        double resurgTx = Double.NaN, resurgTz = Double.NaN;
        double resurgRivHw = Double.NaN;
        for (Piece pc : cellPieces(st, postCx, postCz)) {
            if (!pc.wash && pc.inCx == endCx && pc.inCz == endCz && pc.pl != null && pc.pl.xs.length >= 2) {
                int np = pc.pl.xs.length;
                resurgW = unwarp(st, pc.pl.xs[0], pc.pl.zs[0]);
                double mLv = pc.monoLevelAt(st, 0.0);
                if (!Double.isFinite(mLv)) mLv = pc.l0;
                if (Double.isFinite(mLv)) resurgLv = seaSnapFor(mLv, pc.seaSnapFloor);
                for (int pi = 1; pi < np; pi++) {
                    double[] rNext = unwarp(st, pc.pl.xs[pi], pc.pl.zs[pi]);
                    double tdx = rNext[0] - resurgW[0], tdz = rNext[1] - resurgW[1];
                    double tLen = Math.hypot(tdx, tdz);
                    if (tLen >= 16.0 || pi == np - 1) {
                        if (tLen > 1e-6) {
                            resurgTx = tdx / tLen;
                            resurgTz = tdz / tLen;
                        }
                        break;
                    }
                }
                double[] hyd = new double[3];
                double qStart = Math.max(0.0, qAt(0.0, pc.q0, pc.q1, pc.q2, pc.jn));
                evalPieceHydraulics(pc, 0.0, qStart, 0.0, resurgLv, 1.0 - pc.pl.lw0, 0.0, 0.0, 1.0, 0.0, false, hyd);
                resurgRivHw = Math.max(2.5, Math.min(10.0, hyd[0]));
                break;
            }
        }
        ponorLv = Math.max(SEA + 2.0, ponorLv);
        resurgLv = Math.max(SEA + 1.0, Math.min(ponorLv - 0.5, resurgLv));
        if (!Double.isFinite(ponorRivHw)) ponorRivHw = Discharge.halfWidth(qChain);
        if (!Double.isFinite(resurgRivHw)) resurgRivHw = Discharge.halfWidth(qChain);

        int nCtrl = 2 + chainCells.size();
        double[] ctrlX = new double[nCtrl];
        double[] ctrlZ = new double[nCtrl];
        ctrlX[0] = ponorW[0]; ctrlZ[0] = ponorW[1];
        for (int i = 0; i < chainCells.size(); i++) {
            double[] cw = unwarp(st, cellCenter(chainCells.get(i)[0]), cellCenter(chainCells.get(i)[1]));
            ctrlX[i + 1] = cw[0];
            ctrlZ[i + 1] = cw[1];
        }
        ctrlX[nCtrl - 1] = resurgW[0]; ctrlZ[nCtrl - 1] = resurgW[1];
        if (!Double.isFinite(ponorTx)) {
            double dx0 = ctrlX[1] - ctrlX[0], dz0 = ctrlZ[1] - ctrlZ[0];
            double dl0 = Math.max(1e-6, Math.hypot(dx0, dz0));
            ponorTx = dx0 / dl0; ponorTz = dz0 / dl0;
        }
        if (!Double.isFinite(resurgTx)) {
            double dx1 = ctrlX[nCtrl - 1] - ctrlX[nCtrl - 2], dz1 = ctrlZ[nCtrl - 1] - ctrlZ[nCtrl - 2];
            double dl1 = Math.max(1e-6, Math.hypot(dx1, dz1));
            resurgTx = dx1 / dl1; resurgTz = dz1 / dl1;
        }

        double qMidX, qMidZ, tMidDx, tMidDz;
        if (nCtrl == 3) {
            qMidX = 0.25 * ctrlX[0] + 0.50 * ctrlX[1] + 0.25 * ctrlX[2];
            qMidZ = 0.25 * ctrlZ[0] + 0.50 * ctrlZ[1] + 0.25 * ctrlZ[2];
            tMidDx = ctrlX[2] - ctrlX[0];
            tMidDz = ctrlZ[2] - ctrlZ[0];
        } else {
            qMidX = 0.5 * (ctrlX[1] + ctrlX[2]);
            qMidZ = 0.5 * (ctrlZ[1] + ctrlZ[2]);
            tMidDx = ctrlX[2] - ctrlX[1];
            tMidDz = ctrlZ[2] - ctrlZ[1];
        }
        double tMidLen = Math.max(1e-6, Math.hypot(tMidDx, tMidDz));
        double tMidX = tMidDx / tMidLen, tMidZ = tMidDz / tMidLen;

        double seg1Len = Math.hypot(qMidX - ctrlX[0], qMidZ - ctrlZ[0]);
        double dot0 = ((qMidX - ctrlX[0]) * ponorTx + (qMidZ - ctrlZ[0]) * ponorTz) / Math.max(1e-6, seg1Len);
        double h0 = Math.max(18.0, Math.min(48.0, (0.24 + 0.10 * Math.max(0.0, dot0)) * seg1Len));
        double h1 = 0.36 * seg1Len;
        double c10x = ctrlX[0] + h0 * ponorTx, c10z = ctrlZ[0] + h0 * ponorTz;
        double c11x = qMidX - h1 * tMidX, c11z = qMidZ - h1 * tMidZ;

        double pEndX = ctrlX[nCtrl - 1], pEndZ = ctrlZ[nCtrl - 1];
        double seg2Len = Math.hypot(pEndX - qMidX, pEndZ - qMidZ);
        double dot2 = ((pEndX - qMidX) * resurgTx + (pEndZ - qMidZ) * resurgTz) / Math.max(1e-6, seg2Len);
        double h2 = 0.36 * seg2Len;
        double h3 = Math.max(18.0, Math.min(48.0, (0.24 + 0.10 * Math.max(0.0, dot2)) * seg2Len));
        double c20x = qMidX + h2 * tMidX, c20z = qMidZ + h2 * tMidZ;
        double c21x = pEndX - h3 * resurgTx, c21z = pEndZ - h3 * resurgTz;

        int nPts = 64 * chainCells.size() + 1;
        double[] xs = new double[nPts];
        double[] zs = new double[nPts];
        double[] wYs = new double[nPts];
        double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
        double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;

        for (int i = 0; i < nPts; i++) {
            double uGlobal = (double) i / (nPts - 1);
            double px, pz;
            if (uGlobal <= 0.5) {
                double s = uGlobal * 2.0, om = 1.0 - s;
                double om2 = om * om, s2 = s * s;
                px = om2 * om * ctrlX[0] + 3.0 * om2 * s * c10x + 3.0 * om * s2 * c11x + s2 * s * qMidX;
                pz = om2 * om * ctrlZ[0] + 3.0 * om2 * s * c10z + 3.0 * om * s2 * c11z + s2 * s * qMidZ;
            } else {
                double s = (uGlobal - 0.5) * 2.0, om = 1.0 - s;
                double om2 = om * om, s2 = s * s;
                px = om2 * om * qMidX + 3.0 * om2 * s * c20x + 3.0 * om * s2 * c21x + s2 * s * pEndX;
                pz = om2 * om * qMidZ + 3.0 * om2 * s * c20z + 3.0 * om * s2 * c21z + s2 * s * pEndZ;
            }
            xs[i] = px;
            zs[i] = pz;
            double drop = Math.max(0.5, ponorLv - resurgLv);
            double phreatic = Math.min(4.0, 0.25 * drop);
            double wY;
            if (uGlobal < 0.18) {
                double f = uGlobal / 0.18;
                wY = ponorLv - (drop - phreatic) * sstep01(f) - phreatic * 0.15 * f;
            } else {
                double f = (uGlobal - 0.18) / 0.82;
                wY = resurgLv + phreatic * 0.85 * (1.0 - f);
            }
            if (uGlobal >= 0.08 && uGlobal <= 0.92) {
                double roofY = preHydroHeight(px, pz);
                wY = Math.max(resurgLv, Math.min(wY, roofY - 7.0));
            }
            if (i > 0 && wY > wYs[i - 1]) wY = wYs[i - 1];
            wYs[i] = wY;

            bMinX = Math.min(bMinX, px); bMaxX = Math.max(bMaxX, px);
            bMinZ = Math.min(bMinZ, pz); bMaxZ = Math.max(bMaxZ, pz);
            minY = Math.min(minY, (int) Math.floor(wY) - 8);
            maxY = Math.max(maxY, (int) Math.ceil(wY) + 18);
        }

        double minSurfHw = Math.min(ponorRivHw, resurgRivHw);
        double hw = Math.max(3.0, Math.min(minSurfHw * 0.92, Math.min(7.5, Discharge.halfWidth(qChain) * 0.72)));
        double pad = Math.max(hw, Math.max(ponorRivHw, resurgRivHw)) + 20.0;
        double phase = 6.283185307179586 * hash01(st.seed ^ 0xCA4571L, startCx, startCz);
        int sideSign = hash01(st.seed ^ 0xCA4572L, startCx, startCz) < 0.5 ? 1 : -1;
        long id = rawKey(startCx, startCz);
        KarstConduit res = new KarstConduit(
            id, startCx, startCz, endCx, endCz, xs, zs, wYs,
            bMinX - pad, bMaxX + pad, bMinZ - pad, bMaxZ + pad,
            minY, maxY, qChain, hw, phase, sideSign, ponorRivHw, resurgRivHw
        );

        for (int[] ch : chainCells) {
            KarstConduit prev = st.karstConduits.putIfAbsent(key(ch[0], ch[1]), res);
            if (prev != null) res = prev;
        }
        return res;
    }

    /**
     * 纯静态地形/地质/气候大泽适宜度评分（绝不读取 flow/flowPair/水域状态，严格保持 P8 无环性与 P6 顺序无关性）。
     * 仅在低平沉积盆地且处于温带–亚热带湿润带或暖旱强蒸散过渡带的非极峰非湖常规排水河格返回正分。
     */
    private static double marshStaticScore(State st, int cx, int cz) {
        long k = key(cx, cz);
        Double cached = st.marshScore.get(k);
        if (cached != null) return cached;
        double score = computeMarshStaticScore(st, cx, cz);
        if (st.marshScore.size() > CACHE_MAX) st.marshScore.clear();
        Double prev = st.marshScore.putIfAbsent(k, score);
        return prev != null ? prev : score;
    }

    private static int staticUpstreamCount(State st, int cx, int cz, int maxCount) {
        int count = 0;
        int[] qx = new int[maxCount + 8];
        int[] qz = new int[maxCount + 8];
        int head = 0, tail = 0;
        qx[tail] = cx; qz[tail] = cz; tail++;
        while (head < tail && count < maxCount) {
            int x = qx[head], z = qz[head];
            head++;
            int mask = d8InMask(st, x, z);
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = x - NEIGHBORS[u][0], uz = z - NEIGHBORS[u][1];
                count++;
                if (count >= maxCount) return maxCount;
                if (tail < qx.length) {
                    qx[tail] = ux; qz[tail] = uz; tail++;
                }
            }
        }
        return count;
    }

    private static double computeMarshStaticScore(State st, int cx, int cz) {
        double h = height(st, cx, cz);
        if (h < SEA + 1.0 || h > 102.0) return 0.0;
        if (!drainsRaw(st, cx, cz) && isCandidateLakeCell(st, cx, cz, h, fillLevel(st, cx, cz))) return 0.0;
        int d = d8(st, cx, cz, h);
        if (d < 0 || d > 7) return 0.0;
        int dnx = cx + NEIGHBORS[d][0], dnz = cz + NEIGHBORS[d][1];
        double hn = height(st, dnx, dnz);
        if (hn < SEA - 1.0) return 0.0;
        double stepDist = (d & 1) == 1 ? 1.41421356237 : 1.0;
        double dh = Math.max(0.0, h - hn) / stepDist;
        if (dh > 4.6) return 0.0;

        double ccx = cellCenter(cx), ccz = cellCenter(cz);
        double rawH = com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz);
        if (rawH > h + MTN_SUPPRESS || com.wegener.terrain.macro.MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.80)) {
            return 0.0;
        }
        double[] tg = com.wegener.terrain.macro.MacroTerrain.geology(ccx, ccz);
        boolean flatLowland = dh <= 2.2 && h <= 92.0 && tg[3] < 0.42;
        if (tg[0] >= 24.0 || tg[3] >= 0.52 || tg[4] >= 24.0 || tg[14] >= 12.0) return 0.0;
        if (tg[2] < 0.14 && !flatLowland) return 0.0;

        double tCell = cellTemp(st, cx, cz);
        double pClim = precip(st, cx, cz);
        boolean humidBelt = (tCell >= 4.0 && tCell <= 26.0 && pClim >= 0.34);
        boolean evapBelt = (tCell >= 14.0 && tCell <= 32.0 && pClim >= 0.12 && pClim < 0.34);
        if (!humidBelt && !evapBelt) return 0.0;

        int upCount = staticUpstreamCount(st, cx, cz, 24);
        if (upCount < 5) return 0.0;

        double flatW = sstep01((4.6 - dh) / 4.0);
        double sedW = sstep01((Math.max(tg[2], flatLowland ? 0.24 : 0.0) - 0.12) / 0.58);
        double lowW = 1.0 - sstep01((h - 72.0) / 30.0);
        double upW = 0.55 + 0.45 * (Math.log1p(upCount) / Math.log1p(24.0));
        int inDeg = Integer.bitCount(d8InMask(st, cx, cz));
        double degFactor = humidBelt
            ? (1.0 - 0.08 * Math.min(3, Math.max(0, inDeg - 1)))
            : (1.0 + 0.30 * Math.max(0, inDeg - 1));
        double score = (0.15 + 0.85 * flatW * (0.40 + 0.60 * sedW) * (0.45 + 0.55 * lowW))
            * upW * degFactor;
        return score + 1e-6 * tieBreak(st, cx, cz);
    }

    private static boolean isMarshNmsPeak(State st, int cx, int cz) {
        double s = marshStaticScore(st, cx, cz);
        if (s <= 0.28) return false;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = cx + dx, nz = cz + dz;
                double sn = marshStaticScore(st, nx, nz);
                if (sn > s + 1e-12) return false;
                if (Math.abs(sn - s) <= 1e-12 && rawKey(nx, nz) < rawKey(cx, cz)) return false;
            }
        }
        return true;
    }

    private static MarshCell settleMarshWaterBalance(State st, int cx, int cz, double qAvail,
                                                     double pClim, double pMm, double petMm, double tCell,
                                                     boolean hasUpPerennial) {
        double qMin = pClim >= 0.34 ? 7.5 : 5.5;
        if (qAvail < qMin) return NO_MARSH_CELL;
        double ccx = cellCenter(cx), ccz = cellCenter(cz);
        double h = height(st, cx, cz);
        if (com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz) > h + MTN_SUPPRESS) {
            return NO_MARSH_CELL;
        }
        int dir = d8(st, cx, cz, h);
        if (dir < 0 || dir > 7) return NO_MARSH_CELL;
        double fdx = NEIGHBORS[dir][0], fdz = NEIGHBORS[dir][1];
        double fLen = Math.hypot(fdx, fdz);
        if (fLen > 1e-6) { fdx /= fLen; fdz /= fLen; }
        double score = marshStaticScore(st, cx, cz);
        double normScore = Math.min(1.0, score / 1.4);
        double eUnit = (MacroClimate.PAN_EVAP_K * petMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
        double pDirect = (pMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
        double eNetUnit = Math.max(0.0, eUnit - pDirect);
        double phi = petMm / Math.max(15.0, pMm);
        double qScale = sstep01((qAvail - 6.0) / 48.0);
        double potFrac = Math.min(0.88, (0.28 + 0.56 * qScale) * (0.55 + 0.45 * normScore));

        int mode;
        double areaFrac;
        double eMarsh;
        double qOut;
        if (pClim >= 0.34) {
            mode = MARSH_THROUGHPUT;
            areaFrac = potFrac;
            double maxLoss = Math.min(qAvail * 0.22, potFrac * Math.max(0.08, eNetUnit) * 0.45 + 0.03 * qAvail);
            double minKeep = Math.max(riverNeed(cx, cz, pClim, phi, tCell), qAvail * 0.76);
            eMarsh = Math.max(0.0, Math.min(maxLoss, qAvail - minKeep));
            qOut = Math.max(0.0, qAvail - eMarsh);
        } else {
            double need = riverNeed(cx, cz, pClim, phi, tCell);
            double minRiverOut = Math.max(need, 3.0);
            double aridBoost = 1.0 + 1.8 * sstep01((0.34 - pClim) / 0.20);
            double evapCap = Math.max(0.85, eNetUnit) * 1.35 * aridBoost;
            double rawEvap = potFrac * evapCap;
            double stepDistDown = (dir & 1) == 1 ? 1.41421356237 : 1.0;
            double hDown = Math.max(SEA - 0.5, height(st, cx + NEIGHBORS[dir][0], cz + NEIGHBORS[dir][1]));
            double dhDown = Math.max(0.0, h - hDown) / stepDistDown;
            boolean canHoldTerminal = hasUpPerennial && h >= SEA + 1.0 && h <= 88.0 && dhDown <= 4.0;
            if (canHoldTerminal && (qAvail - rawEvap < minRiverOut || (rawEvap >= qAvail * 0.78 && qAvail <= 30.0))) {
                mode = MARSH_TERMINAL;
                eMarsh = qAvail;
                qOut = 0.0;
                areaFrac = Math.max(0.30, Math.min(0.88, qAvail / Math.max(2.0, evapCap)));
            } else {
                if (pClim < 0.24 || qAvail <= minRiverOut + 0.05) {
                    return NO_MARSH_CELL;
                }
                mode = MARSH_EVAP_ATTEN;
                areaFrac = potFrac;
                eMarsh = Math.max(0.0, Math.min(qAvail - minRiverOut, Math.min(qAvail * 0.62, rawEvap)));
                qOut = Math.max(0.0, qAvail - eMarsh);
            }
        }
        return new MarshCell(cx, cz, mode, areaFrac, qAvail, qOut, eMarsh, tCell, pClim, score, fdx, fdz);
    }

    /** 查询 {@code (cx, cz)} 经 {@code flowPair} 与 5×5 NMS 确立的大泽核心水文格（非大泽格 O(1) 返回 {@code null}）。 */
    public static MarshCell marshCellAt(int cx, int cz) {
        return marshCellAt(state(), cx, cz);
    }

    private static MarshCell marshCellAt(State st, int cx, int cz) {
        long k = key(cx, cz);
        MarshCell mc = st.marshCells.get(k);
        if (mc != null) {
            return mc == NO_MARSH_CELL ? null : mc;
        }
        if (!isMarshNmsPeak(st, cx, cz)) {
            if (st.marshCells.size() > CACHE_MAX) st.marshCells.clear();
            st.marshCells.putIfAbsent(k, NO_MARSH_CELL);
            return null;
        }
        flowPair(st, cx, cz);
        mc = st.marshCells.get(k);
        if (mc == null && st.qSed.containsKey(k)) {
            st.qSed.remove(k);
            flowPair(st, cx, cz);
            mc = st.marshCells.get(k);
        }
        return (mc == null || mc == NO_MARSH_CELL) ? null : mc;
    }

    /** 供 {@code GreatMarshes} 获取宿主河道世界坐标折线、单调水位及终端入流端元数据（非大泽格返回 {@code null}）。 */
    public static MarshHostInfo marshHostInfo(int cx, int cz) {
        State st = state();
        MarshCell mc = marshCellAt(st, cx, cz);
        if (mc == null) return null;
        HCell c = cell(st, cx, cz);
        if (mc.mode() == MARSH_TERMINAL) {
            int dMask = d8InMask(st, cx, cz);
            java.util.List<TermInflow> collected = new java.util.ArrayList<>(4);
            java.util.List<Long> keys = new java.util.ArrayList<>(4);
            double defaultLv = height(st, cx, cz);
            for (int u = 0; u < 8; u++) {
                if ((dMask & (1 << u)) == 0) continue;
                int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                HCell up = cell(st, ux, uz);
                if (up.river && !up.wash && up.dir == u && up.q > 0.0) {
                    for (Piece upPc : cellPieces(st, ux, uz)) {
                        if (!upPc.wash && upPc.outCx == cx && upPc.outCz == cz && upPc.pl != null && upPc.pl.xs.length >= 2) {
                            int n = upPc.pl.xs.length;
                            double[] wEnd = unwarp(st, upPc.pl.xs[n - 1], upPc.pl.zs[n - 1]);
                            double[] wPrev = unwarp(st, upPc.pl.xs[Math.max(0, n - 2)], upPc.pl.zs[Math.max(0, n - 2)]);
                            double tdx = wEnd[0] - wPrev[0], tdz = wEnd[1] - wPrev[1];
                            double tlen = Math.hypot(tdx, tdz);
                            double tx = tlen > 1e-6 ? tdx / tlen : mc.flowDx();
                            double tz = tlen > 1e-6 ? tdz / tlen : mc.flowDz();
                            double qEnd = qAt(1.0, upPc.q0, upPc.q1, upPc.q2, upPc.jn);
                            double hw = Discharge.halfWidth(Math.max(1.0, qEnd));
                            double lv = upPc.monoLevelAt(st, 1.0);
                            if (!Double.isFinite(lv)) lv = Double.isFinite(up.level) ? up.level : defaultLv;
                            lv = seaSnapFor(lv, upPc.seaSnapFloor);
                            collected.add(new TermInflow(wEnd[0], wEnd[1], tx, tz, hw, lv, up.q));
                            keys.add(rawKey(ux, uz));
                            break;
                        }
                    }
                } else if (up.lake && !up.dryLake && isExorheicWetLakeCell(st, ux, uz)) {
                    double qLk = flow(st, ux, uz);
                    if (qLk > 0.0) {
                        double inX = 0.5 * (cellCenter(cx) + cellCenter(ux));
                        double inZ = 0.5 * (cellCenter(cz) + cellCenter(uz));
                        double dx = cellCenter(cx) - cellCenter(ux), dz = cellCenter(cz) - cellCenter(uz);
                        double dl = Math.max(1e-6, Math.hypot(dx, dz));
                        double hw = Discharge.halfWidth(Math.max(1.0, qLk));
                        double lkLv = lakeLevelOf(st, ux, uz);
                        double lv = Double.isFinite(lkLv) ? lkLv : defaultLv;
                        collected.add(new TermInflow(inX, inZ, dx / dl, dz / dl, hw, lv, qLk));
                        keys.add(rawKey(ux, uz));
                    }
                }
            }
            if (collected.isEmpty()) return null;
            int nIn = collected.size();
            Integer[] order = new Integer[nIn];
            for (int i = 0; i < nIn; i++) order[i] = i;
            java.util.Arrays.sort(order, (a, b) -> {
                int cmp = Double.compare(collected.get(b).q(), collected.get(a).q());
                return cmp != 0 ? cmp : Long.compare(keys.get(a), keys.get(b));
            });
            TermInflow[] sorted = new TermInflow[nIn];
            double minInLv = Double.POSITIVE_INFINITY;
            for (int i = 0; i < nIn; i++) {
                sorted[i] = collected.get(order[i]);
                if (sorted[i].lv() < minInLv) minInLv = sorted[i].lv();
            }
            TermInflow primary = sorted[0];
            double flatFloor = height(st, cx, cz);
            double marshWL = Math.max(SEA + 0.55, Math.min(minInLv - 0.15, flatFloor - 0.85));
            marshWL = Math.min(marshWL, minInLv >= SEA + 0.65 ? minInLv - 0.10 : minInLv);
            return new MarshHostInfo(mc, marshWL, null, null, null, null,
                minInLv, marshWL,
                primary.x(), primary.z(), primary.tx(), primary.tz(), primary.hw(), primary.lv(),
                sorted);
        }
        if (!c.river) return null;
        Piece[] pcs = cellPieces(st, cx, cz);
        Piece mainPc = null;
        double bestQ = -1.0;
        for (Piece pc : pcs) {
            if (pc.wash || pc.offshore || pc.pl == null || pc.pl.xs.length < 2) continue;
            if (pc.taper == 0 || pc.taper == 3 || (pc.isHead && pc.taper == 1)) {
                double pq = Math.max(pc.q0, pc.q2);
                if (pq > bestQ) { bestQ = pq; mainPc = pc; }
            }
        }
        if (mainPc == null) {
            for (Piece pc : pcs) {
                if (!pc.wash && !pc.offshore && pc.pl != null && pc.pl.xs.length >= 2) {
                    double pq = Math.max(pc.q0, pc.q2);
                    if (pq > bestQ) { bestQ = pq; mainPc = pc; }
                }
            }
        }
        if (mainPc == null) return null;
        final int NS = 13;
        double[] spX = new double[NS], spZ = new double[NS], spLv = new double[NS], spHW = new double[NS];
        for (int i = 0; i < NS; i++) {
            double t = i / (double) (NS - 1);
            double[] mp = polyAt(mainPc.pl, t);
            double[] wp = unwarp(st, mp[0], mp[1]);
            spX[i] = wp[0];
            spZ[i] = wp[1];
            double lvT = mainPc.monoLevelAt(st, t);
            if (!Double.isFinite(lvT)) {
                lvT = (1.0 - t) * (1.0 - t) * mainPc.l0 + 2.0 * t * (1.0 - t) * mainPc.l1 + t * t * mainPc.l2;
            }
            spLv[i] = seaSnapFor(lvT, mainPc.seaSnapFloor);
            double qt = qAt(t, mainPc.q0, mainPc.q1, mainPc.q2, mainPc.jn);
            spHW[i] = Discharge.halfWidth(Math.max(1.0, qt));
        }
        double inLv = spLv[2];
        double outLv = spLv[NS - 3];
        if (!Double.isFinite(inLv) || !Double.isFinite(outLv) || inLv < SEA + 0.65) return null;
        double marshWL = Math.max(SEA + 0.55, 0.5 * (inLv + outLv));
        marshWL = Math.min(inLv, Math.max(outLv, marshWL));
        return new MarshHostInfo(mc, marshWL, spX, spZ, spLv, spHW,
            inLv, outLv, spX[0], spZ[0], mc.flowDx(), mc.flowDz(), spHW[0], spLv[0], null);
    }

    /** (ux,uz) 是否经 D8 流向 (x,z)（其自身流量未解时才展开——已解格由合并阶段吸收）。 */
    static boolean upstreamOf(State st, int ux, int uz, int x, int z) {
        if (st.qSed.containsKey(key(ux, uz))) return false;
        return flowsInto(st, ux, uz, x, z);
    }

    /** (ux,uz) 的流向指向 (x,z)？（100% 纯地形 route DAG，绝不反读流量或水位平衡，严格无环）。 */
    private static boolean flowsIntoTopo(State st, int ux, int uz, int x, int z) {
        double h = height(st, ux, uz);
        if (h < SEA) return false;
        Integer cachedD = st.d8Topo.get(key(ux, uz));
        int d;
        if (cachedD != null) {
            d = cachedD;
        } else {
            if (drainsRaw(st, ux, uz) && h <= height(st, x, z)) return false;
            d = d8Topo(st, ux, uz, h);
        }
        return d >= 0 && ux + NEIGHBORS[d][0] == x && uz + NEIGHBORS[d][1] == z;
    }

    static boolean flowsInto(State st, int ux, int uz, int x, int z) {
        double h = height(st, ux, uz);
        if (h < SEA) return false;
        Integer cachedD = st.d8.get(key(ux, uz));
        int d;
        if (cachedD != null) {
            d = cachedD;
        } else {
            if (drainsRaw(st, ux, uz) && h <= height(st, x, z)) return false;
            d = d8(st, ux, uz, h);
        }
        return d >= 0 && ux + NEIGHBORS[d][0] == x && uz + NEIGHBORS[d][1] == z;
    }

    static final int INLAND_MAX = 24;   // 0101 封闭海区上限（粗格数）
    static final int BREACH_MAX_DIST = 4, BREACH_MAX_HOPS = 4, BREACH_MAX_POPS = 64, UPSTREAM_CAP = 32;
    static final double BREACH_MAX_OVER = 4.0;

    private static final class StraitCell {
        final int cx, cz, px, pz, nx, nz;
        final double q;
        final boolean fromBasin, toSea;
        final long basinAnchor;
        StraitCell(int cx, int cz, int px, int pz, int nx, int nz, double q, boolean fromBasin, boolean toSea, long basinAnchor) {
            this.cx = cx; this.cz = cz; this.px = px; this.pz = pz; this.nx = nx; this.nz = nz;
            this.q = q; this.fromBasin = fromBasin; this.toSea = toSea; this.basinAnchor = basinAnchor;
        }
    }
    private static final java.util.List<StraitCell> NO_STRAITS = java.util.Collections.emptyList();

    /**
     * 0101 / 阶段 3 (x,z) 处低于海平面的水是否属于封闭的内陆洼地（不连外洋）：
     * 先按气候分流处理闭合粗格洼地——干旱/半干旱低洼及无常流河汇入的小坑保持封闭内流尾闾（判河流/冻河群系）；
     * 仅对湿润（P_avg >= ENDORHEIC_P）且有常流干流（q >= RIVER_Q）汇入的 <24 格闭合区，沿其已访边界寻最低鞍部
     * （O(边界格) 局部搜索，不扩 floodTile HALO）并微切海平面水道接入外洋，连通后转为外洋分支。
     */
    private static final int OPEN_SEA_GRID = 32;
    private static final int OPEN_SEA_MIN_CELLS = 6144;
    private static final int[][] CARDINAL4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** 32 格网中尺度连通性（仅基于 MacroTerrain.height，绝不回调 MacroErosion 以免成环）：0=陆(>62), 1=封闭洼地(<=62), 2=开阔海(<=62)。 */
    private static byte seaNode32State(State st, int gx, int gz) {
        long k0 = key(gx, gz);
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
                long nk = key(nx, nz);
                if (!vis.add(nk)) continue;
                Byte nb = st.openSea32.get(nk);
                if (nb != null) {
                    if (nb == 2) { openOcean = true; break outer; }
                    continue;
                }
                double nh = MacroTerrain.height((nx + 0.5) * OPEN_SEA_GRID, (nz + 0.5) * OPEN_SEA_GRID);
                if (nh > WET_SEA) continue;
                q.add(new int[]{nx, nz});
                enqueued.add(new long[]{nx, nz});
            }
        }
        if (st.openSea32.size() > CACHE_MAX * 4) st.openSea32.clear();
        byte val = openOcean ? (byte) 2 : (byte) 1;
        for (long[] e : enqueued) st.openSea32.put(key((int) e[0], (int) e[1]), val);
        return val;
    }

    /** 世界坐标 (x, z) 是否连通开阔大洋（在 32 格尺度排除沿岸闭合构造洼地）。 */
    public static boolean isOpenOceanAt(double x, double z) {
        State st = state();
        int gx = Math.floorDiv((int) Math.floor(x), OPEN_SEA_GRID);
        int gz = Math.floorDiv((int) Math.floor(z), OPEN_SEA_GRID);
        byte sCenter = seaNode32State(st, gx, gz);
        if (sCenter != 0) {
            return sCenter == 2;
        }
        int bestGx = gx, bestGz = gz;
        double bestD2 = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = gx + dx, nz = gz + dz;
                if (seaNode32State(st, nx, nz) != 0) {
                    double cx = (nx + 0.5) * OPEN_SEA_GRID, cz = (nz + 0.5) * OPEN_SEA_GRID;
                    double d2 = (cx - x) * (cx - x) + (cz - z) * (cz - z);
                    if (d2 < bestD2) { bestD2 = d2; bestGx = nx; bestGz = nz; }
                }
            }
        }
        return bestD2 <= 48.0 * 48.0 && seaNode32State(st, bestGx, bestGz) == 2;
    }

    private static double enclosedPitNode(State st, int gx, int gz) {
        return seaNode32State(st, gx, gz) == 1 ? 1.0 : 0.0;
    }

    /** 32 格网封闭海滨凹陷平滑遮罩 [0, 1]（双三次顺滑插值，消除 32 格方框边界）。 */
    public static double enclosedCoastalPitFade(double x, double z) {
        State st = state();
        double fx = x / OPEN_SEA_GRID - 0.5, fz = z / OPEN_SEA_GRID - 0.5;
        int gx0 = (int) Math.floor(fx), gz0 = (int) Math.floor(fz);
        double tx = sstep01(fx - gx0), tz = sstep01(fz - gz0);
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
        State st = state();
        Piece[] win = window(st, cellX(x), cellZ(z));
        double r2 = radiusBlocks * radiusBlocks;
        for (Piece pc : win) {
            if (!pc.wash && (pc.est == EST_SEA || !Double.isNaN(pc.tMouth)) && !Double.isNaN(pc.coastX)) {
                double dx = x - pc.coastX, dz = z - pc.coastZ;
                if (dx * dx + dz * dz <= r2) return true;
            }
        }
        return false;
    }

    private static boolean inlandSeaCoarse(State st, double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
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
        State st = state();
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
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (height(st, cx + dx, cz + dz) < SEA - 0.5) return true;
            }
        }
        return false;
    }

    private static boolean inlandAt64(State st, int gx, int gz) {
        long k = key(gx, gz);
        Boolean cached = st.inland64.get(k);
        if (cached != null) return cached;
        boolean res = inlandSea(gx * 64.0 + 0.5, gz * 64.0 + 0.5);
        if (st.inland64.size() > CACHE_MAX * 2) st.inland64.clear();
        Boolean prev = st.inland64.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    /** 消除 512 格 {@link #inlandSeaCoarse} 布尔边界在地形上的硬跳变：跨边界 ±64 格双线性平滑过渡（绝不按单点海陆突变）。 */
    public static double openSeaFade(double x, double z) {
        State st = state();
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
        State st = state();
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

    private static final InlandBasinState INLAND_NONE_STATE =
        new InlandBasinState(INLAND_NONE, SEA, SEA, SEA, Long.MIN_VALUE, 0.0, null);

    private static final java.util.concurrent.atomic.AtomicLong INLAND_MASK_BUILDS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong INLAND_MASK_NANOS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicInteger INLAND_MASK_MAX_NODES = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger INLAND_MASK_MAX_STEP = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicLong INLAND_MASK_MAX_SINGLE_NANOS = new java.util.concurrent.atomic.AtomicLong();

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

    private static double[] basinGridGeometry(int[][] cells) {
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

    private static void rimHeapPush(double[] hv, int[] hi, int[] len, double v, int idx) {
        int k = len[0]++;
        while (k > 0) {
            int p = (k - 1) >>> 1;
            double pv = hv[p];
            int pIdx = hi[p];
            if (v > pv || (v == pv && idx >= pIdx)) break;
            hv[k] = pv;
            hi[k] = pIdx;
            k = p;
        }
        hv[k] = v;
        hi[k] = idx;
    }

    private static void rimHeapPop(double[] hv, int[] hi, int[] len) {
        int n = --len[0];
        if (n <= 0) return;
        double v = hv[n];
        int idx = hi[n];
        int k = 0;
        int half = n >>> 1;
        while (k < half) {
            int c = (k << 1) + 1;
            int r = c + 1;
            if (r < n && (hv[r] < hv[c] || (hv[r] == hv[c] && hi[r] < hi[c]))) {
                c = r;
            }
            if (v < hv[c] || (v == hv[c] && idx <= hi[c])) break;
            hv[k] = hv[c];
            hi[k] = hi[c];
            k = c;
        }
        hv[k] = v;
        hi[k] = idx;
    }

    /** 2D Priority-Flood spill sill across preHydroHeight grid matching InlandBasinMask resolution (exact lazy outward minimax Dijkstra capped at capLimit). */
    private static double computeBasinRimSill(int[][] cells, double capLimit) {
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
                    double hi = h[idx];
                    if (Double.isNaN(hi)) {
                        hi = preHydroHeight(minX + (double) i * step, wz);
                        h[idx] = hi;
                    }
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
        if (chosen < 0) return SEA;

        boolean[] closed = new boolean[total];
        double[] heapV = new double[total];
        int[] heapI = new int[total];
        int[] heapLen = {0};
        closed[chosen] = true;
        rimHeapPush(heapV, heapI, heapLen, h[chosen], chosen);

        while (heapLen[0] > 0) {
            double topSpill = heapV[0];
            int u = heapI[0];
            rimHeapPop(heapV, heapI, heapLen);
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
                    hv = preHydroHeight(minX + (double) vi * step, minZ + (double) vj * step);
                    h[v] = hv;
                }
                rimHeapPush(heapV, heapI, heapLen, Math.max(topSpill, hv), v);
            }
        }
        return SEA;
    }

    private static InlandBasinMask buildInlandBasinMask(State st, InlandBasinState ibs) {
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
        boolean anyWet = false;
        int stride = step == 32 ? 2 : 1;

        for (int pass = 0; pass < 2; pass++) {
            int pStride = (pass == 0) ? stride : 1;
            for (int[] c : cells) {
                int i0 = Math.max(0, (int) Math.ceil((c[0] * (double) CELL - minX) / step));
                int i1 = Math.min(nx - 1, (int) Math.floor(((c[0] + 1) * (double) CELL - minX) / step));
                int j0 = Math.max(0, (int) Math.ceil((c[1] * (double) CELL - minZ) / step));
                int j1 = Math.min(nz - 1, (int) Math.floor(((c[1] + 1) * (double) CELL - minZ) / step));
                for (int sj = j0; sj <= j1; sj += pStride) {
                    for (int si = i0; si <= i1; si += pStride) {
                        int sIdx = sj * nx + si;
                        if (mark[sIdx] != 0) continue;
                        double wx = minX + (double) si * step;
                        double wz = minZ + (double) sj * step;
                        sampled++;
                        double h = preHydroHeight(wx, wz);
                        if (h >= fillThresh) {
                            mark[sIdx] = 1;
                            continue;
                        }
                        if (fillThresh <= SEA && (si == 0 || si == nx - 1 || sj == 0 || sj == nz - 1)
                                && isOpenOceanAt(wx, wz)) {
                            mark[sIdx] = 1;
                            continue;
                        }
                        boolean touchedBorder = (si == 0 || si == nx - 1 || sj == 0 || sj == nz - 1);
                        mark[sIdx] = 2;
                        int qh = 0, qt = 0;
                        queue[qt++] = sIdx;
                        while (qh < qt) {
                            int u = queue[qh++];
                            int ui = u % nx, uj = u / nx;
                            if (ui == 0 || ui == nx - 1 || uj == 0 || uj == nz - 1) touchedBorder = true;
                            for (int[] d : CARDINAL4) {
                                int vi = ui + d[0], vj = uj + d[1];
                                if (vi < 0 || vi >= nx || vj < 0 || vj >= nz) continue;
                                int v = vj * nx + vi;
                                if (mark[v] != 0) continue;
                                double vx = minX + (double) vi * step;
                                double vz = minZ + (double) vj * step;
                                sampled++;
                                double vh = preHydroHeight(vx, vz);
                                if (vh >= fillThresh) {
                                    mark[v] = 1;
                                    continue;
                                }
                                if (fillThresh <= SEA && (vi == 0 || vi == nx - 1 || vj == 0 || vj == nz - 1)
                                        && isOpenOceanAt(vx, vz)) {
                                    mark[v] = 1;
                                    continue;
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
                        } else {
                            anyWet = true;
                        }
                    }
                }
            }
            if (anyWet || pStride == 1) break;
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
    private static InlandBasinState inlandBasinState(State st, int cx, int cz) {
        if (isRawAtLeastSea(st, cx, cz)) return INLAND_NONE_STATE;
        long k = key(cx, cz);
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
        seaVis.add(rawKey(cx, cz));
        int popped = 0;
        boolean enclosed = true;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            if (++popped >= INLAND_MAX) { enclosed = false; break; }
            comp.add(p);
            for (int[] d : NEIGHBORS) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long nrk = rawKey(nx, nz);
                if (isRawAtLeastSea(st, nx, nz)) {
                    if (landVis.add(nrk)) perimLand.add(new int[]{nx, nz});
                    continue;
                }
                if (!seaVis.add(nrk)) continue;
                q.add(new int[]{nx, nz});
            }
        }
        if (!enclosed || comp.isEmpty()) {
            if (st.inlandBasins.size() > CACHE_MAX) st.inlandBasins.clear();
            for (int[] c : comp) st.inlandBasins.put(key(c[0], c[1]), INLAND_NONE_STATE);
            st.inlandBasins.put(k, INLAND_NONE_STATE);
            return INLAND_NONE_STATE;
        }
        comp.sort((a, b) -> Long.compare(rawKey(a[0], a[1]), rawKey(b[0], b[1])));
        perimLand.sort((a, b) -> Long.compare(rawKey(a[0], a[1]), rawKey(b[0], b[1])));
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
        double[] wb = cmemo(st).wbOut;
        for (int i = 0; i < compN; i++) {
            int[] b = comp.get(i);
            double rh = rawHeight(st, b[0], b[1]);
            if (rh < bedMin) bedMin = rh;
            double hSample = Math.min(SEA, 0.5 * (rh + SEA));
            MacroClimate.waterBalanceMmInto(cellCenter(b[0]), cellCenter(b[1]), hSample, wb);
            double qLand = (wb[2] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
            double eLand = Math.max(0.0, ((wb[0] - wb[2]) / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT);
            double eOpen = (MacroClimate.PAN_EVAP_K * wb[1] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
            double dEi = Math.max(1e-6, eOpen - eLand);
            qDirect += qLand;
            dETot += dEi;
            rhArr[i] = rh;
            deArr[i] = dEi;
            keyArr[i] = rawKey(b[0], b[1]);
        }
        double pSumCheck = 0.0;
        for (int[] b : comp) pSumCheck += precip(st, b[0], b[1]);
        double pMean = pSumCheck / Math.max(1, compN);
        double basinArid = sstep01((ENDORHEIC_P - pMean) / 0.06);
        bedMin = Math.min(SEA - 1.0, bedMin);
        double saddleH = Double.POSITIVE_INFINITY;
        long spillKey = Long.MIN_VALUE;
        double qExo = 0.0;
        for (int[] lp : perimLand) {
            double lh = height(st, lp[0], lp[1]);
            long lrk = rawKey(lp[0], lp[1]);
            if (lh < saddleH - 1e-9 || (Math.abs(lh - saddleH) <= 1e-9 && (spillKey == Long.MIN_VALUE || lrk < spillKey))) {
                saddleH = lh;
                spillKey = lrk;
            }
            int d = d8(st, lp[0], lp[1], lh);
            if (d >= 0) {
                int tx = lp[0] + NEIGHBORS[d][0], tz = lp[1] + NEIGHBORS[d][1];
                if (seaVis.contains(rawKey(tx, tz))) {
                    double qCell = Math.max(0.0, flow(st, lp[0], lp[1]));
                    double chTrans = qCell > WASH_Q ? sstep01((qCell - WASH_Q) / (RIVER_Q - WASH_Q)) : 0.0;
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
                double fineRimSaddle = computeBasinRimSill(compArr, highCap + 0.5);
                if (fineRimSaddle > SEA + 1.5) {
                    double highTarget = Math.min(fineRimSaddle - 0.5, highCap);
                    double eqHigh = Math.max(SEA + 0.5, highTarget);
                    res = new InlandBasinState(INLAND_HIGH_OVERFLOW, eqHigh, bedMin, saddleH, spillKey, Math.max(0.0, qTot - dETot), compArr);
                } else {
                    res = new InlandBasinState(INLAND_SUB_SEA_LAKE, SEA, bedMin, saddleH, Long.MIN_VALUE, 0.0, compArr);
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
        for (int[] c : comp) st.inlandBasins.put(key(c[0], c[1]), res);
        return res;
    }

    private static boolean hasEnclosedBasinNear(State st, int cx, int cz) {
        long k = key(cx, cz);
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

    /** 0.5.0 极速区块级门控：判断 [x0..x0+15]×[z0..z0+15] 区块近旁是否存在 &lt;63 闭合盆地候选（绝大多数区块 1 次查表早退）。 */
    public static boolean chunkMayHaveSubSeaBasin(int x0, int z0) {
        State st = state();
        int c0x = cellX(x0), c0z = cellZ(z0);
        if (hasEnclosedBasinNear(st, c0x, c0z)) return true;
        int c1x = cellX(x0 + 15), c1z = cellZ(z0 + 15);
        if (c1x != c0x && hasEnclosedBasinNear(st, c1x, c0z)) return true;
        if (c1z != c0z && hasEnclosedBasinNear(st, c0x, c1z)) return true;
        return c1x != c0x && c1z != c0z && hasEnclosedBasinNear(st, c1x, c1z);
    }

    private static InlandBasinState resolveInlandBasinForBed(State st, double x, double z, double hBed) {
        if (hBed >= SEA + 15.0) return INLAND_NONE_STATE;
        int cx = cellX(x), cz = cellZ(z);
        if (!hasEnclosedBasinNear(st, cx, cz)) return INLAND_NONE_STATE;
        if (hBed < SEA) {
            if (isOpenOceanAt(x, z)) return INLAND_NONE_STATE;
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
                        double cnx = cellCenter(nx), cnz = cellCenter(nz);
                        double d2 = (x - cnx) * (x - cnx) + (z - cnz) * (z - cnz);
                        long rk = rawKey(nx, nz);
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
            if (preHydroHeight(x, z) >= SEA) {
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
                                double cnx = cellCenter(nx), cnz = cellCenter(nz);
                                double d2 = (x - cnx) * (x - cnx) + (z - cnz) * (z - cnz);
                                long rk = rawKey(nx, nz);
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
            return best;
        }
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
                        double cnx = cellCenter(nx), cnz = cellCenter(nz);
                        double d2 = (x - cnx) * (x - cnx) + (z - cnz) * (z - cnz);
                        long rk = rawKey(nx, nz);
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
        InlandBasinState s = resolveInlandBasinForBed(state(), x, z, hBed);
        if (eqOut != null) eqOut[0] = s.eqLevel();
        return s.kind();
    }

    private static InlandBasinState resolveInlandBasinAt(State st, double x, double z) {
        return resolveInlandBasinForBed(st, x, z, preHydroHeight(x, z));
    }

    /** 0.5.0 离线诊断/测试读取粗格所在 &lt;63 盆地三态与平衡水位。 */
    static double[] inlandBasinCellForTest(State st, int cx, int cz) {
        InlandBasinState s = inlandBasinState(st, cx, cz);
        return new double[]{s.kind(), s.eqLevel()};
    }

    /** 0.5.0 查询某世界坐标所属 &lt;63 内陆盆地三态：0=非内陆盆/外海，1=海下咸水湖，2=干涸内陆盆，3=高溢流内陆湖。 */
    public static int inlandBasinKind(double x, double z) {
        return resolveInlandBasinAt(state(), x, z).kind();
    }

    /** 0.5.0 查询某世界坐标 &lt;63 内陆盆地的平衡水面高程（无地表水或干盆返回 NaN）。 */
    public static double inlandBasinWaterLevel(double x, double z) {
        InlandBasinState s = resolveInlandBasinAt(state(), x, z);
        return (s.kind() == INLAND_SUB_SEA_LAKE || s.kind() == INLAND_HIGH_OVERFLOW) ? s.eqLevel() : Double.NaN;
    }

    /** 与 {@link #inlandBasinState} 同源判定闭合内陆海/湖盆是否受保护免于浅洼抬升（P6 顺序无关整组分缓存）。 */
    private static boolean isWetInlandBasinCell(State st, int cx, int cz) {
        if (isRawAtLeastSea(st, cx, cz)) return false;
        long k = key(cx, cz);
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
    private static boolean isWetInlandBasinNear(State st, int cx, int cz) {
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
        State st = state();
        double mx = x - Math.floor(x / 512.0) * 512.0;
        double mz = z - Math.floor(z / 512.0) * 512.0;
        if (mx >= 64.0 && mx <= 448.0 && mz >= 64.0 && mz <= 448.0) {
            return isWetInlandBasinNear(st, cellX(x), cellZ(z)) ? 0.0 : 1.0;
        }
        final double cellF = 64.0;
        double fx = Math.floor(x / cellF), fz = Math.floor(z / cellF);
        double tx = (x - fx * cellF) / cellF, tz = (z - fz * cellF) / cellF;
        double x0 = fx * cellF + 0.5, x1 = (fx + 1.0) * cellF + 0.5;
        double z0 = fz * cellF + 0.5, z1 = (fz + 1.0) * cellF + 0.5;
        double v00 = isWetInlandBasinNear(st, cellX(x0), cellZ(z0)) ? 0.0 : 1.0;
        double v10 = isWetInlandBasinNear(st, cellX(x1), cellZ(z0)) ? 0.0 : 1.0;
        double v01 = isWetInlandBasinNear(st, cellX(x0), cellZ(z1)) ? 0.0 : 1.0;
        double v11 = isWetInlandBasinNear(st, cellX(x1), cellZ(z1)) ? 0.0 : 1.0;
        double a = v00 + (v10 - v00) * tx;
        double b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    private static boolean seaEnclosed(State st, int cx, int cz) {
        Boolean c = st.inland.get(key(cx, cz));
        if (c != null) return c;
        java.util.List<long[]> enqueued = new java.util.ArrayList<>();
        java.util.Set<Long> vis = new java.util.HashSet<>();
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{cx, cz});
        enqueued.add(new long[]{cx, cz});
        vis.add(rawKey(cx, cz));
        int popped = 0;
        boolean enclosed = true;
        outer:
        while (!q.isEmpty()) {
            int[] p = q.poll();
            if (++popped >= INLAND_MAX) { enclosed = false; break; }
            for (int[] d : NEIGHBORS) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long rnk = rawKey(nx, nz);
                if (!vis.add(rnk)) continue;
                Boolean nb = st.inland.get(key(nx, nz));
                if (nb != null) { enclosed = nb; break outer; }
                if (height(st, nx, nz) >= SEA) continue;
                q.add(new int[]{nx, nz});
                enqueued.add(new long[]{nx, nz});
            }
        }
        if (st.inland.size() > CACHE_MAX) st.inland.clear();
        Boolean val = enclosed;
        for (long[] e : enqueued) st.inland.put(key((int) e[0], (int) e[1]), val);
        return enclosed;
    }

    /** 未做闭合海鞍部微切的原始粗格高程（纯函数，缓存于 st.rawH）。 */
    static double rawHeight(State st, int cx, int cz) {
        long k = key(cx, cz);
        Double cached = st.rawH.get(k);
        if (cached != null) return cached;
        double ccx = cellCenter(cx), ccz = cellCenter(cz);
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
                    double passRaw = median5(h0, h1, h2, h3, h4);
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
    private static boolean isRawAtLeastSea(State st, int cx, int cz) {
        Double cached = st.rawH.get(key(cx, cz));
        if (cached != null) return cached >= SEA;
        if (MacroClimate.smoothedHeight(cellCenter(cx), cellCenter(cz)) >= SEA) return true;
        return rawHeight(st, cx, cz) >= SEA;
    }

    /** 原始粗格（含 <63）是否属于小于 INLAND_MAX 格的闭合洼地；连通等价类整组缓存（严格序无关）。 */
    private static boolean isRawEnclosed(State st, int cx, int cz) {
        long k0 = key(cx, cz);
        Boolean c = st.rawEnclosed.get(k0);
        if (c != null) return c;
        if (isRawAtLeastSea(st, cx, cz)) return false;
        java.util.List<int[]> enqueued = new java.util.ArrayList<>();
        java.util.Set<Long> vis = new java.util.HashSet<>();
        Deque<int[]> q = new ArrayDeque<>();
        int[] start = new int[]{cx, cz};
        q.add(start);
        enqueued.add(start);
        vis.add(rawKey(cx, cz));
        int popped = 0;
        boolean enclosed = true;
        outer:
        while (!q.isEmpty()) {
            int[] p = q.poll();
            if (++popped >= INLAND_MAX) { enclosed = false; break; }
            for (int[] d : NEIGHBORS) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                long rnk = rawKey(nx, nz);
                if (!vis.add(rnk)) continue;
                Boolean nb = st.rawEnclosed.get(key(nx, nz));
                if (nb != null) { enclosed = nb; break outer; }
                if (isRawAtLeastSea(st, nx, nz)) continue;
                int[] next = new int[]{nx, nz};
                q.add(next);
                enqueued.add(next);
            }
        }
        if (st.rawEnclosed.size() > CACHE_MAX) st.rawEnclosed.clear();
        Boolean res = enclosed;
        for (int[] e : enqueued) st.rawEnclosed.put(key(e[0], e[1]), res);
        return enclosed;
    }

    private static int d8RawBase(State st, int cx, int cz, double h) {
        int dir = -1;
        double best = 1e-9, tbA = 0;
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double drop = (h - rawHeight(st, nx, nz)) / (d % 2 == 0 ? 1 : Math.sqrt(2));
            if (drop > best) { best = drop; dir = d; tbA = tieBreak(st, nx, nz); }
            else if (dir >= 0 && drop > 0 && Math.abs(drop - best) < 1e-9) {
                double tb = tieBreak(st, nx, nz);
                if (tb > tbA) { dir = d; best = drop; tbA = tb; }
            }
        }
        return dir;
    }

    /** 对原始闭合 <63 盆地评估气候分流与 O(边界) 最低鞍部出口（纯基于 rawHeight 与 precip，完全无环且满足 P6 序无关）。 */
    private static java.util.List<StraitCell> analyzeBasinBreach(State st, int bx, int bz) {
        long bk = key(bx, bz);
        java.util.List<StraitCell> cached = st.basinStraits.get(bk);
        if (cached != null) return cached;
        java.util.List<int[]> comp = new java.util.ArrayList<>();
        java.util.Set<Long> compSet = new java.util.HashSet<>();
        Deque<int[]> bfs = new ArrayDeque<>();
        bfs.add(new int[]{bx, bz});
        compSet.add(rawKey(bx, bz));
        long anchor = rawKey(bx, bz);
        while (!bfs.isEmpty()) {
            int[] c = bfs.poll();
            comp.add(c);
            long ck = rawKey(c[0], c[1]);
            if (ck < anchor) anchor = ck;
            for (int[] d : NEIGHBORS) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                if (isRawAtLeastSea(st, nx, nz)) continue;
                if (compSet.add(rawKey(nx, nz))) bfs.add(new int[]{nx, nz});
            }
        }
        java.util.List<int[]> sortedComp = new java.util.ArrayList<>(comp);
        sortedComp.sort((a, b) -> Long.compare(rawKey(a[0], a[1]), rawKey(b[0], b[1])));
        java.util.LinkedHashMap<Long, int[]> perimMap = new java.util.LinkedHashMap<>();
        boolean hasLowSaddle = false;
        for (int[] c : sortedComp) {
            for (int[] d : NEIGHBORS) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                long nk = rawKey(nx, nz);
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
                double[] wb = cmemo(st).wbOut;
                for (int[] c : comp) {
                    pSum += precip(st, c[0], c[1]);
                    double rh = rawHeight(st, c[0], c[1]);
                    double hSample = Math.min(SEA, 0.5 * (rh + SEA));
                    MacroClimate.waterBalanceMmInto(cellCenter(c[0]), cellCenter(c[1]), hSample, wb);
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
                        if (ed < 0 || !compSet.contains(rawKey(entry[0] + NEIGHBORS[ed][0], entry[1] + NEIGHBORS[ed][1]))) continue;
                        java.util.Set<Long> seenUp = new java.util.HashSet<>();
                        Deque<int[]> upQ = new ArrayDeque<>();
                        upQ.add(entry);
                        seenUp.add(rawKey(entry[0], entry[1]));
                        double eq = 0;
                        while (!upQ.isEmpty() && seenUp.size() < UPSTREAM_CAP) {
                            int[] u = upQ.poll();
                            eq += (cellClimate(st, u[0], u[1])[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
                            for (int d = 0; d < 8 && seenUp.size() < UPSTREAM_CAP; d++) {
                                int vx = u[0] - NEIGHBORS[d][0], vz = u[1] - NEIGHBORS[d][1];
                                long vk = rawKey(vx, vz);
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
        for (int[] c : sortedComp) st.basinStraits.put(key(c[0], c[1]), res);
        return res;
    }

    private static boolean nearBasinBox(int x, int z, java.util.List<int[]> comp) {
        for (int[] c : comp) {
            if (Math.max(Math.abs(x - c[0]), Math.abs(z - c[1])) <= BREACH_MAX_DIST) return true;
        }
        return false;
    }

    private static java.util.List<Long> findSaddleBreachChain(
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
            long ck = rawKey(c[0], c[1]);
            for (int[] d : NEIGHBORS) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                long nk = rawKey(nx, nz);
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
            for (int[] d : NEIGHBORS) {
                int nx = u.x + d[0], nz = u.z + d[1];
                long nk = rawKey(nx, nz);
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
        return height(state(), cx, cz);
    }

    static double height(State st, int cx, int cz) {
        long k = key(cx, cz);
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

    private static StraitCell resolveBreach(State st, int cx, int cz) {
        StraitCell best = null;
        java.util.Set<Long> doneComp = null;
        for (int dz = -BREACH_MAX_DIST; dz <= BREACH_MAX_DIST; dz++) {
            for (int dx = -BREACH_MAX_DIST; dx <= BREACH_MAX_DIST; dx++) {
                int bx = cx + dx, bz = cz + dz;
                long bk = key(bx, bz);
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

    private static double median5(double a, double b, double c, double d, double e) {
        if (a > b) { double t = a; a = b; b = t; }
        if (c > d) { double t = c; c = d; d = t; }
        if (a > c) { double t = a; a = c; c = t; t = b; b = d; d = t; }
        a = e;
        if (a > b) { double t = a; a = b; b = t; }
        if (a > c) { double t = a; a = c; c = t; t = b; b = d; d = t; }
        return b < c ? b : c;
    }
    static final double PEAK_KEEP = 40.0;
    static final double PEAK_FLOOR = 140.0;   // 0063d：只保留 >180 格的山峰（低丘走平滑面）

    /** 统一 512m 气候与物理 Fu–Budyko 水量平衡缓存：{pClim, rNorm, tCell, pMm, petMm, amp, runoffMm}。 */
    private static double[] cellClimate(State st, int cx, int cz) {
        long k = key(cx, cz);
        double[] cached = st.cellp.get(k);
        if (cached != null) return cached;
        double cxX = cellCenter(cx), cxZ = cellCenter(cz);
        double hRaw = MacroTerrain.height(cxX, cxZ);
        double[] wb = cmemo(st).wbOut;
        MacroClimate.waterBalanceMmInto(cxX, cxZ, hRaw, wb);
        double pClim = MacroClimate.precipitation(cxX, cxZ);
        double rNorm = Math.max(0.0, Math.min(1.0, wb[2] / MacroClimate.HYDRO_MM_UNIT));
        double[] res = new double[]{pClim, rNorm, wb[3], wb[0], wb[1], wb[4], wb[2]};
        if (st.cellp.size() > CACHE_MAX) st.cellp.clear();
        double[] prev = st.cellp.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    static double precip(State st, int cx, int cz) {
        return cellClimate(st, cx, cz)[0];
    }

    static double cellTemp(State st, int cx, int cz) {
        return cellClimate(st, cx, cz)[2];
    }

    /** 供小溪/干沟按粗格复用已缓存的物理 Fu–Budyko 归一径流（R_mm / HYDRO_MM_UNIT ∈ [0, 1]）。 */
    public static double cellRunoffP(int cx, int cz) {
        return runoffP(state(), cx, cz);
    }

    /** 供小溪按粗格复用已缓存的气候降水（不含山地产流）。 */
    public static double cellClimP(int cx, int cz) {
        return precip(state(), cx, cz);
    }

    static double runoffP(State st, int cx, int cz) {
        return cellClimate(st, cx, cz)[1];
    }

    /** 兼容签名：Wave 3B 起退役融雪外加水量叠加（高山仅因低温低 PET 自然提高 Fu–Budyko 产流比），固定返回 0。 */
    public static double mountainRunoff(double x, double z) {
        return 0.0;
    }

    static HCell store(State st, HCell c, int cx, int cz) {
        if (st.cells.size() > CACHE_MAX) st.cells.clear();
        st.cells.putIfAbsent(key(cx, cz), c);
        return c;
    }

    // ===== 基元 =====

    static double hash01(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    static double valueNoise(long seed, double x, double z, double wl) {
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = smooth(x / wl - gx), fz = smooth(z / wl - gz);
        double v00 = hash01(seed, (long) gx, (long) gz), v10 = hash01(seed, (long) gx + 1, (long) gz);
        double v01 = hash01(seed, (long) gx, (long) gz + 1), v11 = hash01(seed, (long) gx + 1, (long) gz + 1);
        double a = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
        return (a + (b - a) * fz) * 2.0 - 1.0;
    }

    static double smooth(double t) { return t * t * (3 - 2 * t); }

    /** 0080n 梯度噪声（Perlin 式，五次衰减，约 [−1,1]）：格点处斜率不为 0。值噪声在格点处斜率为 0，
     *  蜿蜒偏移在格点附近"停平"再转向 → 小河的弯成方波（水文图实证）。 */
    static double gradNoise(long seed, double x, double z, double wl) {
        double u = x / wl, v = z / wl;
        long gx = (long) Math.floor(u), gz = (long) Math.floor(v);
        double fx = u - gx, fz = v - gz;
        double n00 = gdot(seed, gx, gz, fx, fz), n10 = gdot(seed, gx + 1, gz, fx - 1, fz);
        double n01 = gdot(seed, gx, gz + 1, fx, fz - 1), n11 = gdot(seed, gx + 1, gz + 1, fx - 1, fz - 1);
        double sx = fade5(fx), sz = fade5(fz);
        double a = n00 + (n10 - n00) * sx, b = n01 + (n11 - n01) * sx;
        return 1.6 * (a + (b - a) * sz);
    }

    private static double gdot(long seed, long gx, long gz, double dx, double dz) {
        double ang = hash01(seed, gx, gz) * 2 * Math.PI;
        return Math.cos(ang) * dx + Math.sin(ang) * dz;
    }

    private static double fade5(double t) { return t * t * t * (t * (t * 6 - 15) + 10); }

    private static int[] findFirstGenuineSeaEntry(State st, Poly pl) {
        int n = pl.xs.length;
        int runStart = -1;
        double minH = Double.MAX_VALUE;
        for (int i = 1; i < n; i++) {
            double[] r = unwarp(st, pl.xs[i], pl.zs[i]);
            double h = preHydroHeight(r[0], r[1]);
            boolean seaPt = h <= WET_SEA && isOpenOceanAt(r[0], r[1]);
            if (seaPt) {
                if (runStart < 0) {
                    runStart = i;
                    minH = h;
                } else if (h < minH) {
                    minH = h;
                }
                if (i == n - 1 && (minH < SEA - 1.5 || i - runStart >= 2)) {
                    return new int[]{runStart, i};
                }
            } else if (runStart >= 0) {
                if (minH < SEA - 1.5) {
                    return new int[]{runStart, i - 1};
                }
                runStart = -1;
                minH = Double.MAX_VALUE;
            }
        }
        return null;
    }

    private static boolean hasDoubleSeaMouth(State st, Poly pl) {
        boolean seenSea = false, seenLand = false;
        double[] xs = pl.xs, zs = pl.zs;
        for (int i = 0; i < xs.length; i++) {
            double[] u = unwarp(st, xs[i], zs[i]);
            double h1 = preHydroHeight(u[0], u[1]);
            boolean seaPt = h1 < SEA - 1.5 && isOpenOceanAt(u[0], u[1]);
            if (!seenSea && seaPt) seenSea = true;
            else if (seenSea && !seenLand && h1 >= 64.5) seenLand = true;
            else if (seenLand && seaPt) return true;
        }
        return false;
    }

    private static double[] rescaleJn(double[] jn, double tCut) {
        if (jn == null || jn.length == 0 || tCut <= 1e-6) return jn;
        double[] scaled = new double[jn.length];
        int m = 0;
        double inv = 1.0 / tCut;
        for (int i = 0; i + 1 < jn.length; i += 2) {
            if (jn[i] < tCut + 0.5 * JOIN_RAMP) {
                scaled[m++] = Math.min(1.0, jn[i] * inv);
                scaled[m++] = jn[i + 1];
            }
        }
        return m == 0 ? null : (m == scaled.length ? scaled : java.util.Arrays.copyOf(scaled, m));
    }

    private static double[] trimDoubleSeaMouth(State st,
                                               double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                               double l0, double l1, double l2, double q0, double q1, double q2,
                                               double est, boolean wash, HCell c, int taper,
                                               int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return trimDoubleSeaMouth(st, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            est, wash, c, taper, selfCx, selfCz, inCx, inCz, outCx, outCz, null);
    }

    private static double[] trimDoubleSeaMouth(State st,
                                               double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                               double l0, double l1, double l2, double q0, double q1, double q2,
                                               double est, boolean wash, HCell c, int taper,
                                               int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz,
                                               double[] jn) {
        double[] res = trimDoubleSeaMouthOnce(st, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, est, wash, c, taper,
            selfCx, selfCz, inCx, inCz, outCx, outCz, false, jn);
        if (res == null) return null;
        double tCum = res[8];
        double[] curJn = rescaleJn(jn, res[8]);
        double passEst = (est == EST_SEA || est == EST_LAKE) ? est : EST_SEA;
        for (int pass = 1; pass <= 3; pass++) {
            double[] next = trimDoubleSeaMouthOnce(st, p0x, p0z, res[0], res[1], res[2], res[3],
                l0, res[4], res[5], q0, res[6], res[7], passEst, wash, c, taper,
                selfCx, selfCz, inCx, inCz, outCx, outCz, true, curJn);
            if (next == null) break;
            tCum *= next[8];
            curJn = rescaleJn(curJn, next[8]);
            res = next;
        }
        res[8] = Math.max(0.06, Math.min(0.98, tCum));
        return res;
    }

    private static double[] trimDoubleSeaMouthOnce(State st,
                                                   double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                                   double l0, double l1, double l2, double q0, double q1, double q2,
                                                   double est, boolean wash, HCell c, int taper,
                                                   int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz,
                                                   boolean onlyIfClimbs, double[] jn) {
        if (wash || taper == 1 || taper == 4 || taper == 5 || taper == 6) return null;
        boolean mouthEst = (est == EST_SEA || est == EST_LAKE);
        if (!mouthEst && Math.min(height(st, cellX(p0x), cellZ(p0z)),
                Math.min(height(st, cellX(p1x), cellZ(p1z)), height(st, cellX(p2x), cellZ(p2z)))) >= SEA + 20.0) {
            return null;
        }
        Poly pl = poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, false, c.q, taper, jn,
            selfCx, selfCz, inCx, inCz, outCx, outCz);
        int n = pl.xs.length;
        if (n < 3) return null;
        if (!mouthEst) {
            double[] rTail = unwarp(st, pl.xs[n - 1], pl.zs[n - 1]);
            if (!(preHydroHeight(rTail[0], rTail[1]) <= WET_SEA && isOpenOceanAt(rTail[0], rTail[1]))) return null;
        }
        double[] r0 = unwarp(st, pl.xs[0], pl.zs[0]);
        double h0 = preHydroHeight(r0[0], r0[1]);
        if (h0 <= WET_SEA && isOpenOceanAt(r0[0], r0[1])) return null;

        int iEnter = -1, iRunEnd = -1, iDeepest = -1;
        double minRunH = Double.MAX_VALUE, minDeepH = Double.MAX_VALUE;
        double runLen = 0.0;
        double[] hs = new double[n];
        boolean[] openSea = new boolean[n];
        hs[0] = h0;
        for (int i = 1; i < n; i++) {
            double[] r = unwarp(st, pl.xs[i], pl.zs[i]);
            double h = preHydroHeight(r[0], r[1]);
            hs[i] = h;
            boolean seaPt = h <= WET_SEA && isOpenOceanAt(r[0], r[1]);
            openSea[i] = seaPt;
            if (iRunEnd < 0) {
                if (seaPt) {
                    if (iEnter < 0) {
                        iEnter = i;
                        minRunH = h;
                        minDeepH = h;
                        iDeepest = i;
                        runLen = 0.0;
                    } else {
                        runLen += Math.hypot(pl.xs[i] - pl.xs[i - 1], pl.zs[i] - pl.zs[i - 1]);
                        if (h < minRunH) minRunH = h;
                        if (runLen <= 120.0 && h < minDeepH) {
                            minDeepH = h;
                            iDeepest = i;
                        }
                    }
                    if (i == n - 1 && minRunH < SEA - 1.5) {
                        iRunEnd = i;
                    }
                } else if (iEnter >= 0) {
                    if (minRunH < SEA - 1.5) {
                        iRunEnd = i - 1;
                    } else {
                        iEnter = -1;
                        minRunH = Double.MAX_VALUE;
                        minDeepH = Double.MAX_VALUE;
                        iDeepest = -1;
                        runLen = 0.0;
                    }
                }
            }
        }
        if (iEnter < 0 || iRunEnd < 0) return null;

        boolean climbsBackToLand = false;
        if (iRunEnd < n - 1) {
            for (int i = iRunEnd + 1; i < n; i++) {
                if (hs[i] >= SEA + 0.5 || !openSea[i]) {
                    climbsBackToLand = true;
                    break;
                }
            }
        }
        if (onlyIfClimbs && !climbsBackToLand) return null;
        double seaTailLen = 0.0;
        for (int i = iEnter + 1; i <= iRunEnd; i++) {
            seaTailLen += Math.hypot(pl.xs[i] - pl.xs[i - 1], pl.zs[i] - pl.zs[i - 1]);
        }
        double targetLen = 100.0;
        if (!climbsBackToLand) {
            if (!mouthEst) return null;
            double qMo = Math.max(c.q, Math.max(q0, Math.max(q1, q2)));
            double deltaSeaReach = 0.0;
            if (qMo >= 6.0) {
                double sf = cellSedFlux(selfCx, selfCz);
                double baseScale = sf <= 1e-6 ? 0.38 : 0.38 + 1.02 * Math.pow(sf / (sf + 24.0), 0.45);
                double scaleUb = Math.min(1.40, baseScale * 1.12);
                double frUb = Math.min(360.0, (30.0 + 14.0 * Math.sqrt(qMo)) * scaleUb);
                deltaSeaReach = 1.25 * frUb;
            }
            targetLen = Math.max(110.0, deltaSeaReach + 56.0);
            if (seaTailLen <= targetLen + 50.0) return null;
        }

        int iCut = iDeepest;
        double distFromEnter = 0.0;
        for (int i = iEnter + 1; i <= iRunEnd; i++) {
            distFromEnter += Math.hypot(pl.xs[i] - pl.xs[i - 1], pl.zs[i] - pl.zs[i - 1]);
            if (i >= iDeepest && distFromEnter <= targetLen && openSea[i] && hs[i] < SEA - 1.5) {
                iCut = i;
            }
        }
        if (!openSea[iCut] || hs[iCut] >= SEA - 1.5) {
            for (int i = iEnter; i <= iRunEnd; i++) {
                if (openSea[i] && hs[i] < SEA - 1.5) { iCut = i; break; }
            }
        }
        iCut = Math.min(iRunEnd, Math.max(iCut, Math.min(iRunEnd, iEnter + 1)));
        double tCut = Math.max(0.06, Math.min(0.98, pl.ts[iCut]));
        double omt = 1.0 - tCut;
        double np1x = omt * p0x + tCut * p1x, np1z = omt * p0z + tCut * p1z;
        double np2x = omt * omt * p0x + 2.0 * omt * tCut * p1x + tCut * tCut * p2x;
        double np2z = omt * omt * p0z + 2.0 * omt * tCut * p1z + tCut * tCut * p2z;
        double nl1 = (Double.isNaN(l0) || Double.isNaN(l1)) ? l1 : omt * l0 + tCut * l1;
        double nl2 = Math.min(SEA, (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
            ? SEA : omt * omt * l0 + 2.0 * omt * tCut * l1 + tCut * tCut * l2);
        double nq2 = omt * omt * q0 + 2.0 * omt * tCut * q1 + tCut * tCut * q2;
        double nq1 = 0.5 * (q0 + nq2);
        if (est == EST_SEA || !mouthEst) {
            double[] rNewEnd = unwarp(st, np2x, np2z);
            if (!(preHydroHeight(rNewEnd[0], rNewEnd[1]) < SEA - 1.5 && isOpenOceanAt(rNewEnd[0], rNewEnd[1]))) {
                double candX = pl.xs[iCut], candZ = pl.zs[iCut];
                double[] rCand = unwarp(st, candX, candZ);
                if (preHydroHeight(rCand[0], rCand[1]) < SEA - 1.5 && isOpenOceanAt(rCand[0], rCand[1])) {
                    np2x = candX;
                    np2z = candZ;
                } else {
                    return null;
                }
            }
        }
        return new double[]{np1x, np1z, np2x, np2z, nl1, nl2, nq1, nq2, tCut};
    }

    private static double distPointToSeg(double px, double pz, double ax, double az, double bx, double bz) {
        double abx = bx - ax, abz = bz - az;
        double len2 = abx * abx + abz * abz;
        if (len2 <= 1e-12) return Math.hypot(px - ax, pz - az);
        double t = Math.max(0.0, Math.min(1.0, ((px - ax) * abx + (pz - az) * abz) / len2));
        return Math.hypot(px - (ax + t * abx), pz - (az + t * abz));
    }

    private static double boxDistToCell(double x, double z, int kx, int kz) {
        double minX = kx * (double) CELL, maxX = minX + CELL;
        double minZ = kz * (double) CELL, maxZ = minZ + CELL;
        double dx = x < minX ? minX - x : (x > maxX ? x - maxX : 0.0);
        double dz = z < minZ ? minZ - z : (z > maxZ ? z - maxZ : 0.0);
        return Math.hypot(dx, dz);
    }

    /** 供本征超段主干河道使用的走廊净空：跳过自身上下游延续主干，保留对所有旁脉与汇入支流骨架的净空约束。 */
    private static double corridorClearanceTrunk(State st, double x, double z,
                                                 int skipInX, int skipInZ, int skipSelfX, int skipSelfZ, int skipOutX, int skipOutZ) {
        int cx = cellX(x), cz = cellZ(z);
        double best = 525.0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int kx = cx + dx, kz = cz + dz;
                boolean isSkipIn = (kx == skipInX && kz == skipInZ);
                boolean isSkipSelf = (kx == skipSelfX && kz == skipSelfZ);
                boolean isSkipOut = (kx == skipOutX && kz == skipOutZ);
                if (boxDistToCell(x, z, kx, kz) >= best) continue;
                HCell kc = cell(st, kx, kz);
                if (!kc.river && !kc.wash) continue;
                double ccx = cellCenter(kx), ccz = cellCenter(kz);
                if (!isSkipIn && !isSkipSelf && !isSkipOut && kc.dir >= 0 && kc.dir <= 7) {
                    int dnx = kx + NEIGHBORS[kc.dir][0], dnz = kz + NEIGHBORS[kc.dir][1];
                    double ox = 0.5 * (ccx + cellCenter(dnx)), oz = 0.5 * (ccz + cellCenter(dnz));
                    double d = distPointToSeg(x, z, ccx, ccz, ox, oz);
                    if (d < best) best = d;
                }
                int mask = d8InMask(st, kx, kz);
                for (int u = 0; u < 8; u++) {
                    if ((mask & (1 << u)) == 0) continue;
                    int ux = kx - NEIGHBORS[u][0], uz = kz - NEIGHBORS[u][1];
                    if (isSkipSelf && ux == skipInX && uz == skipInZ) continue;
                    if (isSkipOut && ux == skipSelfX && uz == skipSelfZ) continue;
                    if (isSkipIn) continue;
                    double ix = 0.5 * (ccx + cellCenter(ux)), iz = 0.5 * (ccz + cellCenter(uz));
                    double d = isSkipSelf ? Math.hypot(x - ix, z - iz) : distPointToSeg(x, z, ix, iz, ccx, ccz);
                    if (d >= best) continue;
                    HCell uc = cell(st, ux, uz);
                    if ((uc.river || uc.wash) && uc.dir == u) best = d;
                }
            }
        }
        return best;
    }

    /** 到非本支脉静态 D8 骨架走廊的最近距离（只读 cell 与 d8InMask，严格几何剪枝以防外扩冷求解）。 */
    private static double corridorClearance(State st, double x, double z, int skipAx, int skipAz, int skipBx, int skipBz) {
        int cx = cellX(x), cz = cellZ(z);
        double best = 525.0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int kx = cx + dx, kz = cz + dz;
                if (kx == skipAx && kz == skipAz) continue;
                boolean isSkipB = (kx == skipBx && kz == skipBz);
                if (boxDistToCell(x, z, kx, kz) >= best) continue;
                HCell kc = cell(st, kx, kz);
                if (!kc.river && !kc.wash) continue;
                double ccx = cellCenter(kx), ccz = cellCenter(kz);
                if (!isSkipB && kc.dir >= 0 && kc.dir <= 7) {
                    int dnx = kx + NEIGHBORS[kc.dir][0], dnz = kz + NEIGHBORS[kc.dir][1];
                    double ox = 0.5 * (ccx + cellCenter(dnx)), oz = 0.5 * (ccz + cellCenter(dnz));
                    double d = distPointToSeg(x, z, ccx, ccz, ox, oz);
                    if (d < best) best = d;
                }
                int mask = d8InMask(st, kx, kz);
                for (int u = 0; u < 8; u++) {
                    if ((mask & (1 << u)) == 0) continue;
                    int ux = kx - NEIGHBORS[u][0], uz = kz - NEIGHBORS[u][1];
                    if (isSkipB && ux == skipAx && uz == skipAz) continue;
                    double ix = 0.5 * (ccx + cellCenter(ux)), iz = 0.5 * (ccz + cellCenter(uz));
                    double d = distPointToSeg(x, z, ix, iz, ccx, ccz);
                    if (d >= best) continue;
                    HCell uc = cell(st, ux, uz);
                    if ((uc.river || uc.wash) && uc.dir == u) best = d;
                }
            }
        }
        return best;
    }

    private static double softSat(double x, double cap) {
        double a = Math.abs(x);
        double t0 = 0.72 * cap;
        if (a <= t0) return x;
        double span = Math.max(1e-6, cap - t0);
        double soft = t0 + span * Math.tanh((a - t0) / span);
        return x >= 0.0 ? soft : -soft;
    }

    private static double clampMeanderLat(double lat, double dCorridor) {
        double cap = 220.0;
        if (Double.isFinite(dCorridor) && dCorridor < 1e6) {
            cap = Math.min(cap, Math.max(8.0, 0.42 * dCorridor));
        }
        double a = Math.abs(lat);
        if (a <= 0.7 * cap) return lat;
        double soft = 0.7 * cap + 0.3 * cap * Math.tanh((a - 0.7 * cap) / (0.3 * cap));
        return lat >= 0.0 ? soft : -soft;
    }

    private static double[] tribEntryStart(State st, double[] tr, double ux, double uz, double ul, boolean wash,
                                           int selfCx, int selfCz, int inCx, int inCz) {
        if (tr[5] > 0.5 || (tr.length > 8 && tr[8] > 0.5)) return new double[]{tr[0], tr[1]};
        double w0 = wash ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, tr[4]))) : planformHalfWidth(Math.max(0.0, tr[4]));
        double nx = -uz / ul, nz = ux / ul;
        double lat0 = meanderOffset(st, tr[0], tr[1], w0) * lowland(tr[0], tr[1]);
        if (selfCx != Integer.MIN_VALUE && lat0 != 0.0) {
            double dCor = corridorClearance(st, tr[0], tr[1], inCx, inCz, selfCx, selfCz);
            lat0 = clampMeanderLat(lat0, dCor);
        } else if (lat0 != 0.0) {
            lat0 = clampMeanderLat(lat0, Double.POSITIVE_INFINITY);
        }
        return new double[]{tr[0] + nx * lat0, tr[1] + nz * lat0};
    }

    private static double quadLevel(double l0, double l1, double l2, double t) {
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            return !Double.isNaN(l1) ? l1 : l2;
        }
        double omt = 1.0 - t;
        return omt * omt * l0 + 2.0 * omt * t * l1 + t * t * l2;
    }

    private static double[] solveTributariesPass(State state, int ccx, int ccz, double ccX, double ccZ, HCell c, boolean wash,
                                                double[][] ins, int nIn, double[] joins, double[][] indepOutlet, double tjMax,
                                                double ml0, double ml1, double ml2, Piece mainPc, Poly mainPoly,
                                                java.util.List<Piece> list, boolean emit, double tribLossScale) {
        Poly[] acceptedTribs = new Poly[nIn];
        double[][] acceptedTribLv = new double[nIn][];
        double[] acceptedTribW = new double[nIn];
        double[] resolvedMainT = new double[nIn];
        java.util.Arrays.fill(resolvedMainT, Double.NaN);
        double wMain = wash ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, c.q))) : Discharge.halfWidth(Math.max(0.0, c.q));
        double[][] s0All = new double[nIn][];
        double[][] stubSegs = new double[nIn][];
        double[] wAll = new double[nIn];
        s0All[0] = new double[]{mainPoly.xs[0], mainPoly.zs[0]};
        wAll[0] = wMain;
        for (int j = 0; j < nIn; j++) {
            double[] trj = ins[j];
            if (j >= 1) {
                if (indepOutlet[j] != null) continue;
                boolean tribWashJ = wash || (trj.length > 9 ? trj[9] > 0.5 : (trj[5] > 0.5));
                double uxj = ccX - trj[0], uzj = ccZ - trj[1];
                double ulj = Math.max(1e-6, Math.hypot(uxj, uzj));
                s0All[j] = tribEntryStart(state, trj, uxj, uzj, ulj, tribWashJ, ccx, ccz, (int) trj[6], (int) trj[7]);
                wAll[j] = tribWashJ ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, trj[4]))) : Discharge.halfWidth(Math.max(0.0, trj[4]));
            }
            if (s0All[j] == null) continue;
            int inCxJ = (int) trj[6], inCzJ = (int) trj[7];
            double edx = inCxJ != Integer.MIN_VALUE ? trj[0] - cellCenter(inCxJ) : (ccX - trj[0]);
            double edz = inCzJ != Integer.MIN_VALUE ? trj[1] - cellCenter(inCzJ) : (ccZ - trj[1]);
            double edl = Math.hypot(edx, edz);
            if (edl <= 1e-6) {
                edx = ccX - trj[0];
                edz = ccZ - trj[1];
                edl = Math.hypot(edx, edz);
            }
            if (edl > 1e-6) {
                double ex = edx / edl, ez = edz / edl;
                stubSegs[j] = new double[]{
                    s0All[j][0] - 140.0 * ex, s0All[j][1] - 140.0 * ez,
                    s0All[j][0] + 14.0 * ex, s0All[j][1] + 14.0 * ez
                };
            }
        }
        int addedPieces = 0;
        double qIndepOut = 0.0;
        for (int k = 1; k < nIn; k++) {
            double[] tr = ins[k];
            int tInCx = (int) tr[6], tInCz = (int) tr[7];
            boolean tribWash = wash || (tr.length > 9 ? tr[9] > 0.5 : (tr[5] > 0.5));
            double wTrib = wAll[k] > 0.0 ? wAll[k]
                : (tribWash ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, tr[4]))) : Discharge.halfWidth(Math.max(0.0, tr[4])));
            if (indepOutlet[k] != null) {
                double[] io = indepOutlet[k];
                int ioTaper = 3;
                int ioOutCx = cellX(io[4]), ioOutCz = cellZ(io[5]);
                Poly ioPoly = poly(state, io[0], io[1], io[2], io[3], io[4], io[5],
                    tr[4], tr[4], tr[4], EST_SEA, tribWash, c.q, ioTaper, null, ccx, ccz, tInCx, tInCz, ioOutCx, ioOutCz);
                boolean ok = firstPolyCrossing(ioPoly, mainPoly, false, 0.0) == null;
                if (ok) {
                    for (Piece existing : list) {
                        if (existing == mainPc) continue;
                        if (firstPolyCrossing(ioPoly, existing.pl, false, 0.0) != null) { ok = false; break; }
                    }
                }
                if (ok && !emit) {
                    for (int j = 1; j < k; j++) {
                        if (acceptedTribs[j] != null && firstPolyCrossing(ioPoly, acceptedTribs[j], false, 0.0) != null) {
                            ok = false;
                            break;
                        }
                    }
                }
                if (ok) {
                    double ioMidLv = Double.isNaN(tr[2]) ? SEA : 0.5 * (tr[2] + SEA);
                    if (emit) {
                        addedPieces++;
                        addPiece(state, ccx, ccz, tInCx, tInCz, ioOutCx, ioOutCz, list,
                            io[0], io[1], io[2], io[3], io[4], io[5],
                            tr[2], ioMidLv, SEA, tr[4], tr[4], tr[4], tribWash, c, EST_SEA, ioTaper, null, false, false, false);
                    }
                    acceptedTribs[k] = ioPoly;
                    acceptedTribLv[k] = new double[]{tr[2], ioMidLv, SEA};
                    acceptedTribW[k] = wTrib;
                    qIndepOut += tr[4];
                    continue;
                }
            }
            double ux = ccX - tr[0], uz = ccZ - tr[1];
            double ul = Math.max(1e-6, Math.hypot(ux, uz));
            double dirX = ux / ul, dirZ = uz / ul;
            double[] s0 = s0All[k] != null ? s0All[k] : tribEntryStart(state, tr, ux, uz, ul, tribWash, ccx, ccz, tInCx, tInCz);
            double tNear = closestOnPolyVec(mainPoly, s0[0], s0[1])[1];
            double tMinMono = 0.08;
            if (Double.isFinite(tr[2])) {
                tMinMono = 0.97;
                for (double tc = 0.08; tc <= 0.97001; tc += 0.02) {
                    double tCand = Math.min(0.97, tc);
                    double mLv = mainPc != null ? mainPc.monoLevelAt(state, tCand) : quadLevel(ml0, ml1, ml2, tCand);
                    if (Double.isNaN(mLv) || mLv <= tr[2] + 1e-4) {
                        tMinMono = tCand;
                        break;
                    }
                }
            }
            double tMinHard = Math.min(0.95, Math.max(tMinMono, 0.08));
            double tMinAllowed = Math.min(0.95, Math.max(tMinHard, Math.min(tjMax, tNear + 0.10)));
            for (double tc = Math.min(0.97, Math.max(tMinHard, tNear)); tc <= 0.97001; tc += 0.02) {
                double tCand = Math.min(0.97, tc);
                double[] jpCand = polyAt(mainPoly, tCand);
                boolean hitsOtherStub = false;
                for (int j = 0; j < nIn; j++) {
                    if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                    if (Math.hypot(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                    double[] sg = stubSegs[j];
                    if (segIntersectParam(s0[0], s0[1], jpCand[0], jpCand[1], sg[0], sg[1], sg[2], sg[3]) != null) {
                        hitsOtherStub = true;
                        break;
                    }
                }
                if (hitsOtherStub) {
                    tMinAllowed = Math.max(tMinHard, tCand - 0.02);
                    break;
                }
                double cdx = jpCand[0] - s0[0], cdz = jpCand[1] - s0[1];
                double clen = Math.hypot(cdx, cdz);
                if (clen <= 4.0) {
                    tMinAllowed = Math.max(tMinHard, tCand);
                    break;
                }
                double[] tan = polyTangentAt(mainPoly, tCand);
                if ((cdx * tan[0] + cdz * tan[1]) / clen >= 0.15) {
                    tMinAllowed = Math.max(tMinHard, tCand);
                    break;
                }
            }
            double tMaxAllowed = Math.max(tMinAllowed, Math.min(0.97, Math.max(tjMax, tMinAllowed)));
            double tj = Double.isNaN(joins[k]) ? tMinAllowed : Math.max(tMinAllowed, Math.min(tMaxAllowed, joins[k]));
            double mainJoinT = tj;
            Poly joinTargetPoly = mainPoly;
            double joinTargetT = tj;
            double[] jp = polyAt(mainPoly, tj);
            double lvJ = mainPc != null ? mainPc.monoLevelAt(state, tj) : quadLevel(ml0, ml1, ml2, tj);
            double touchClrMain = Math.min(1.15 * (wTrib + wMain), (wTrib + wMain) + 12.0);
            int tribTaper = 5;
            double tqEnd = tr[4] * tribLossScale;
            double tqMid = 0.5 * (tr[4] + tqEnd);
            double armScale = 1.0;
            double[] chd = new double[4];
            for (int iter = 0; iter < 8; iter++) {
                chd = computeConfluenceCubicHandles(s0[0], s0[1], dirX, dirZ, jp[0], jp[1],
                    joinTargetPoly, joinTargetT, armScale);
                Poly tribPoly = polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                    tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                    ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                double bestHitPos = Double.POSITIVE_INFINITY;
                int hitTarget = -1;
                double hitTargetT = 0.0, hx = 0.0, hz = 0.0;
                double[] crossM = firstPolyConflict(tribPoly, mainPoly, touchClrMain);
                if (crossM != null && crossM[0] < bestHitPos) {
                    bestHitPos = crossM[0];
                    hitTarget = 0;
                    hitTargetT = crossM[1];
                    hx = crossM[2]; hz = crossM[3];
                }
                for (int j = 1; j < k; j++) {
                    Poly prev = acceptedTribs[j];
                    if (prev == null) continue;
                    double tClr = Math.min(1.15 * (wTrib + acceptedTribW[j]), (wTrib + acceptedTribW[j]) + 10.0);
                    double[] crossT = firstPolyConflict(tribPoly, prev, tClr);
                    if (crossT != null && crossT[0] < bestHitPos) {
                        bestHitPos = crossT[0];
                        hitTarget = j;
                        hitTargetT = crossT[1];
                        hx = crossT[2]; hz = crossT[3];
                    }
                }
                double bestStubPos = Double.POSITIVE_INFINITY;
                int hitStubIdx = -1;
                for (int j = 0; j < nIn; j++) {
                    if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                    if (Math.hypot(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                    double[] sg = stubSegs[j];
                    double clr = Math.max(18.0, wTrib + wAll[j] + 10.0);
                    double hitPos = firstPolySegmentConflict(tribPoly, sg[0], sg[1], sg[2], sg[3], clr);
                    if (hitPos >= 0.0 && hitPos < bestStubPos) {
                        bestStubPos = hitPos;
                        hitStubIdx = j;
                    }
                }
                if (hitStubIdx >= 0 && bestStubPos < bestHitPos) {
                    double[] mt = polyTangentAt(mainPoly, mainJoinT);
                    double sideDot = (s0[0] - s0All[hitStubIdx][0]) * mt[0] + (s0[1] - s0All[hitStubIdx][1]) * mt[1];
                    if (sideDot <= 0.0 && mainJoinT > tMinHard + 1e-4) {
                        mainJoinT = mainJoinT > tNear + 0.04
                            ? Math.max(tMinHard, 0.5 * (tNear + mainJoinT))
                            : Math.max(tMinHard, mainJoinT - 0.14);
                        tMinAllowed = Math.min(tMinAllowed, mainJoinT);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale *= 0.5;
                    } else if (hitStubIdx >= 1 && acceptedTribs[hitStubIdx] != null && acceptedTribLv[hitStubIdx] != null) {
                        double[] plvS = acceptedTribLv[hitStubIdx];
                        double tJ = 0.92;
                        double lvCand = quadLevel(plvS[0], plvS[1], plvS[2], tJ);
                        for (double tcS = 0.45; tcS <= 0.941; tcS += 0.05) {
                            double lvS = quadLevel(plvS[0], plvS[1], plvS[2], tcS);
                            if (Double.isNaN(tr[2]) || Double.isNaN(lvS) || lvS <= tr[2] + 0.02) {
                                tJ = tcS;
                                lvCand = lvS;
                                break;
                            }
                        }
                        if (!Double.isNaN(resolvedMainT[hitStubIdx])) {
                            mainJoinT = Math.max(tMinHard, resolvedMainT[hitStubIdx]);
                        }
                        joinTargetPoly = acceptedTribs[hitStubIdx];
                        joinTargetT = tJ;
                        jp = polyAt(joinTargetPoly, tJ);
                        lvJ = lvCand;
                        armScale = Math.max(armScale, 0.65);
                    } else {
                        mainJoinT = Math.min(tMaxAllowed, mainJoinT + 0.08);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale *= 0.5;
                    }
                    continue;
                }
                if (hitTarget < 0) break;
                if (hitTarget == 0) {
                    double targetEndT = Math.max(0.02, Math.min(0.97, hitTargetT));
                    if (targetEndT >= tMinAllowed) {
                        mainJoinT = Math.min(tMaxAllowed, targetEndT);
                        armScale *= 0.5;
                    } else {
                        mainJoinT = Math.max(tMinAllowed, mainJoinT);
                        armScale *= 0.35;
                    }
                    joinTargetPoly = mainPoly;
                    joinTargetT = mainJoinT;
                    jp = polyAt(mainPoly, mainJoinT);
                    lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                } else {
                    double[] plv = acceptedTribLv[hitTarget];
                    double lvCand = quadLevel(plv[0], plv[1], plv[2], hitTargetT);
                    boolean okMonoT = Double.isNaN(tr[2]) || Double.isNaN(lvCand) || lvCand <= tr[2] + 0.02;
                    double cdxT = hx - s0[0], cdzT = hz - s0[1], clenT = Math.hypot(cdxT, cdzT);
                    boolean okFwdT = clenT <= 4.0;
                    if (!okFwdT) {
                        double[] tanT = polyTangentAt(acceptedTribs[hitTarget], hitTargetT);
                        okFwdT = (cdxT * tanT[0] + cdzT * tanT[1]) / clenT >= 0.15;
                    }
                    if (okMonoT && okFwdT) {
                        if (!Double.isNaN(resolvedMainT[hitTarget])) {
                            mainJoinT = Math.max(tMinAllowed, resolvedMainT[hitTarget]);
                        }
                        joinTargetPoly = acceptedTribs[hitTarget];
                        joinTargetT = hitTargetT;
                        jp = new double[]{hx, hz};
                        lvJ = lvCand;
                        armScale *= 0.5;
                    } else {
                        mainJoinT = Math.max(tMinAllowed, mainJoinT);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale *= 0.35;
                    }
                }
            }
            Poly finalTrib = null;
            for (int fixIter = 0; fixIter < 4; fixIter++) {
                chd = computeConfluenceCubicHandles(s0[0], s0[1], dirX, dirZ, jp[0], jp[1],
                    joinTargetPoly, joinTargetT, armScale);
                finalTrib = polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                    tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                    ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                double inwardBow = 0.0;
                for (int sTry = 0; sTry < 3; sTry++) {
                    boolean hitsStub = false;
                    for (int j = 0; j < nIn; j++) {
                        if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                        if (Math.hypot(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                        double[] sg = stubSegs[j];
                        double clrS = Math.max(18.0, wTrib + wAll[j] + 10.0);
                        if (firstPolySegmentConflict(finalTrib, sg[0], sg[1], sg[2], sg[3], clrS) >= 0.0) {
                            hitsStub = true;
                            break;
                        }
                    }
                    if (!hitsStub) break;
                    inwardBow += 0.32;
                    double b = Math.min(0.85, inwardBow);
                    chd = new double[]{
                        chd[0] + (ccX - chd[0]) * b,
                        chd[1] + (ccZ - chd[1]) * b,
                        chd[2] + (ccX - chd[2]) * b,
                        chd[3] + (ccZ - chd[3]) * b
                    };
                    finalTrib = polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                        tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                        ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                }
                double bestHit = Double.POSITIVE_INFINITY;
                int hitIdx = -1;
                double hitT = 0.0, hx = 0.0, hz = 0.0;
                double[] cm = firstPolyCrossing(finalTrib, mainPoly, false, 0.0);
                if (cm != null && cm[0] < bestHit) {
                    bestHit = cm[0]; hitIdx = 0; hitT = cm[1]; hx = cm[2]; hz = cm[3];
                }
                for (int j = 1; j < k; j++) {
                    Poly prev = acceptedTribs[j];
                    if (prev == null) continue;
                    double[] ct = firstPolyCrossing(finalTrib, prev, false, 0.0);
                    if (ct != null && ct[0] < bestHit) {
                        bestHit = ct[0]; hitIdx = j; hitT = ct[1]; hx = ct[2]; hz = ct[3];
                    }
                }
                if (hitIdx < 0) break;
                if (hitIdx == 0) {
                    if (hitT < tMinAllowed && fixIter == 0) {
                        mainJoinT = Math.max(tMinAllowed, mainJoinT);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale = 0.0;
                    } else {
                        mainJoinT = Math.max(0.0, Math.min(1.0, hitT));
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = new double[]{hx, hz};
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale = fixIter == 0 ? Math.max(0.18, 0.35 * armScale) : 0.0;
                    }
                } else {
                    if (!Double.isNaN(resolvedMainT[hitIdx])) mainJoinT = resolvedMainT[hitIdx];
                    joinTargetPoly = acceptedTribs[hitIdx];
                    joinTargetT = hitT;
                    jp = new double[]{hx, hz};
                    double[] plv = acceptedTribLv[hitIdx];
                    double rawLvJ = quadLevel(plv[0], plv[1], plv[2], hitT);
                    lvJ = Double.isFinite(tr[2]) ? Math.min(tr[2], rawLvJ) : rawLvJ;
                    armScale = fixIter == 0 ? Math.max(0.18, 0.35 * armScale) : 0.0;
                }
            }
            if (joinTargetPoly == mainPoly && finalTrib != null && firstPolyConflict(finalTrib, mainPoly, touchClrMain) != null) {
                double dxJ = jp[0] - s0[0], dzJ = jp[1] - s0[1];
                double distJ = Math.hypot(dxJ, dzJ);
                if (distJ >= 24.0) {
                    double nx = -dzJ / distJ, nz = dxJ / distJ;
                    double[] pNear = polyAt(mainPoly, tNear);
                    double sideDot = (s0[0] - pNear[0]) * nx + (s0[1] - pNear[1]) * nz;
                    if (Math.abs(sideDot) < 4.0) {
                        double[] pMid = polyAt(mainPoly, 0.5 * (tNear + mainJoinT));
                        sideDot = -((pMid[0] - s0[0]) * nx + (pMid[1] - s0[1]) * nz);
                    }
                    double prefSign = sideDot >= 0.0 ? 1.0 : -1.0;
                    double[] baseChd = chd.clone();
                    double maxBow = Math.min(160.0, 0.40 * distJ);
                    double[] bowFracs = {0.06, 0.10, 0.16, 0.24, 0.32, 0.40};
                    boolean bowed = false;
                    for (int si = 0; si < 2 && !bowed; si++) {
                        double sign = si == 0 ? prefSign : -prefSign;
                        double ox = nx * sign, oz = nz * sign;
                        for (double frac : bowFracs) {
                            double bow = Math.min(maxBow, Math.max(touchClrMain * 1.5, frac * distJ));
                            double[] candChd = {
                                baseChd[0] + ox * bow, baseChd[1] + oz * bow,
                                baseChd[2] + ox * bow, baseChd[3] + oz * bow
                            };
                            Poly candTrib = polyCubic(state, s0[0], s0[1], candChd[0], candChd[1], candChd[2], candChd[3], jp[0], jp[1],
                                tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                                ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                            if (firstPolyConflict(candTrib, mainPoly, touchClrMain) != null) continue;
                            boolean ok = true;
                            for (int j = 1; j < k; j++) {
                                if (acceptedTribs[j] != null && firstPolyCrossing(candTrib, acceptedTribs[j], false, 0.0) != null) {
                                    ok = false;
                                    break;
                                }
                            }
                            if (!ok) continue;
                            for (int j = 0; j < nIn; j++) {
                                if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                                if (Math.hypot(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                                double[] sg = stubSegs[j];
                                double clrS = Math.max(18.0, wTrib + wAll[j] + 10.0);
                                if (firstPolySegmentConflict(candTrib, sg[0], sg[1], sg[2], sg[3], clrS) >= 0.0) {
                                    ok = false;
                                    break;
                                }
                            }
                            if (ok) {
                                chd = candChd;
                                finalTrib = candTrib;
                                bowed = true;
                                break;
                            }
                        }
                    }
                }
            }
            if (finalTrib != null && firstPolyCrossing(finalTrib, mainPoly, false, 0.0) != null) {
                double dxJ2 = jp[0] - s0[0], dzJ2 = jp[1] - s0[1];
                double distJ2 = Math.hypot(dxJ2, dzJ2);
                boolean bowed2 = false;
                if (distJ2 >= 24.0) {
                    double nx2 = -dzJ2 / distJ2, nz2 = dxJ2 / distJ2;
                    double[] pNear2 = polyAt(mainPoly, tNear);
                    double sideDot2 = (s0[0] - pNear2[0]) * nx2 + (s0[1] - pNear2[1]) * nz2;
                    if (Math.abs(sideDot2) < 4.0) {
                        double[] pMid2 = polyAt(mainPoly, 0.5 * (tNear + mainJoinT));
                        sideDot2 = -((pMid2[0] - s0[0]) * nx2 + (pMid2[1] - s0[1]) * nz2);
                    }
                    double prefSign2 = sideDot2 >= 0.0 ? 1.0 : -1.0;
                    double[] baseChd2 = {
                        (2.0 * s0[0] + jp[0]) / 3.0, (2.0 * s0[1] + jp[1]) / 3.0,
                        (s0[0] + 2.0 * jp[0]) / 3.0, (s0[1] + 2.0 * jp[1]) / 3.0
                    };
                    double maxBow2 = Math.min(200.0, 0.50 * distJ2);
                    double[] bowFracs2 = {0.08, 0.16, 0.24, 0.34, 0.44, 0.55};
                    for (int si = 0; si < 2 && !bowed2; si++) {
                        double sign = si == 0 ? prefSign2 : -prefSign2;
                        double ox = nx2 * sign, oz = nz2 * sign;
                        for (double frac : bowFracs2) {
                            double bow = Math.min(maxBow2, frac * distJ2);
                            double[] candChd = {
                                baseChd2[0] + ox * bow, baseChd2[1] + oz * bow,
                                baseChd2[2] + ox * bow, baseChd2[3] + oz * bow
                            };
                            Poly candTrib = polyCubic(state, s0[0], s0[1], candChd[0], candChd[1], candChd[2], candChd[3], jp[0], jp[1],
                                tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                                ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                            if (firstPolyCrossing(candTrib, mainPoly, false, 0.0) != null) continue;
                            boolean ok = true;
                            for (int j = 1; j < k; j++) {
                                if (acceptedTribs[j] != null && firstPolyCrossing(candTrib, acceptedTribs[j], false, 0.0) != null) {
                                    ok = false;
                                    break;
                                }
                            }
                            if (ok) {
                                chd = candChd;
                                finalTrib = candTrib;
                                bowed2 = true;
                                break;
                            }
                        }
                    }
                }
                for (int snapIter = 0; snapIter < 3 && finalTrib != null; snapIter++) {
                    double[] cm = firstPolyCrossing(finalTrib, mainPoly, false, 0.0);
                    if (cm == null) break;
                    mainJoinT = Math.max(0.0, Math.min(1.0, cm[1]));
                    joinTargetPoly = mainPoly;
                    joinTargetT = mainJoinT;
                    jp = new double[]{cm[2], cm[3]};
                    lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                    chd = new double[]{
                        (2.0 * s0[0] + jp[0]) / 3.0, (2.0 * s0[1] + jp[1]) / 3.0,
                        (s0[0] + 2.0 * jp[0]) / 3.0, (s0[1] + 2.0 * jp[1]) / 3.0
                    };
                    finalTrib = polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                        tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                        ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                }
            }
            double lvEnd = (Double.isNaN(tr[2]) || Double.isNaN(lvJ)) ? lvJ : Math.min(tr[2], lvJ);
            double lvT = (Double.isNaN(tr[2]) || Double.isNaN(lvEnd)) ? lvEnd : 0.5 * (tr[2] + lvEnd);
            if (emit) {
                addedPieces++;
                addCubicPiece(state, ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE, list,
                    s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                    tr[2], lvT, lvEnd, tr[4], tqMid, tqEnd, tribWash, c, 0, tribTaper, null, false, false, false, true);
            }
            acceptedTribs[k] = finalTrib;
            acceptedTribLv[k] = new double[]{tr[2], lvT, lvEnd};
            acceptedTribW[k] = wTrib;
            resolvedMainT[k] = mainJoinT;
        }
        if (emit) return new double[]{addedPieces};
        java.util.List<Double> jnOut = new java.util.ArrayList<>();
        double qTrib = 0.0;
        for (int k = 1; k < nIn; k++) {
            if (!Double.isNaN(resolvedMainT[k])) {
                jnOut.add(Math.max(0.05, Math.min(0.95, resolvedMainT[k])));
                jnOut.add(ins[k][4]);
                qTrib += ins[k][4];
            }
        }
        double[] res = new double[2 + jnOut.size()];
        res[0] = qTrib;
        res[1] = qIndepOut;
        for (int i = 0; i < jnOut.size(); i++) res[2 + i] = jnOut.get(i);
        return res;
    }

    private static double[] polyTangentAt(Poly pl, double t) {
        double dt = Math.min(0.05, 24.0 / Math.max(1.0, pl.arcLen));
        double[] a = polyAt(pl, Math.max(0.0, t - dt));
        double[] b = polyAt(pl, Math.min(1.0, t + dt));
        double tx = b[0] - a[0], tz = b[1] - a[1];
        double tl = Math.hypot(tx, tz);
        if (tl <= 1e-6 && pl.xs.length >= 2) {
            tx = pl.xs[pl.xs.length - 1] - pl.xs[0];
            tz = pl.zs[pl.zs.length - 1] - pl.zs[0];
            tl = Math.hypot(tx, tz);
        }
        return tl > 1e-6 ? new double[]{tx / tl, tz / tl} : new double[]{1.0, 0.0};
    }

    private static double[] computeConfluenceCubicHandles(double sx, double sz, double dirX, double dirZ,
                                                          double jx, double jz, Poly targetPoly, double targetT,
                                                          double armScale) {
        double dxJ = jx - sx, dzJ = jz - sz;
        double distJ = Math.hypot(dxJ, dzJ);
        if (distJ < 2.0 || armScale <= 1e-4) {
            return new double[]{
                sx + dxJ / 3.0, sz + dzJ / 3.0,
                sx + (2.0 * dxJ) / 3.0, sz + (2.0 * dzJ) / 3.0
            };
        }
        double bx = dxJ / distJ, bz = dzJ / distJ;
        double dotIn = dirX * bx + dirZ * bz;
        double wDir = (0.38 + 0.44 * sstep01((dotIn + 0.35) / 1.15)) * (0.45 + 0.55 * armScale);
        if (dotIn < -0.35) {
            wDir *= sstep01((dotIn + 0.85) / 0.50);
        }
        double c1dx = bx * (1.0 - wDir) + dirX * wDir;
        double c1dz = bz * (1.0 - wDir) + dirZ * wDir;
        double c1dl = Math.hypot(c1dx, c1dz);
        if (c1dl > 1e-6) { c1dx /= c1dl; c1dz /= c1dl; } else { c1dx = bx; c1dz = bz; }
        double h1 = Math.min(0.36 * distJ, 125.0) * armScale;
        double c1x = sx + c1dx * h1;
        double c1z = sz + c1dz * h1;

        double[] mTan = polyTangentAt(targetPoly, targetT);
        double mTx = mTan[0], mTz = mTan[1];
        double rx = sx - jx, rz = sz - jz;
        double cross = mTx * rz - mTz * rx;
        if (Math.abs(cross) < 1e-4 * distJ) cross = mTx * dirZ - mTz * dirX;
        double sideSign = cross >= 0.0 ? 1.0 : -1.0;
        double sideNx = sideSign * (-mTz), sideNz = sideSign * mTx;
        final double theta = Math.toRadians(26.0);
        double cosT = Math.cos(theta), sinT = Math.sin(theta);
        double backRawX = -mTx * cosT + sideNx * sinT;
        double backRawZ = -mTz * cosT + sideNz * sinT;

        double chordDotMain = bx * mTx + bz * mTz;
        double wMerge = sstep01((chordDotMain + 0.25) / 0.50) * (0.35 + 0.65 * armScale);
        double b2x = (-bx) * (1.0 - wMerge) + backRawX * wMerge;
        double b2z = (-bz) * (1.0 - wMerge) + backRawZ * wMerge;
        double b2l = Math.hypot(b2x, b2z);
        if (b2l > 1e-6) { b2x /= b2l; b2z /= b2l; } else { b2x = -bx; b2z = -bz; }
        if (b2x * (-bx) + b2z * (-bz) < 0.25) {
            b2x = 0.5 * (b2x - bx);
            b2z = 0.5 * (b2z - bz);
            double b2l2 = Math.hypot(b2x, b2z);
            if (b2l2 > 1e-6) { b2x /= b2l2; b2z /= b2l2; } else { b2x = -bx; b2z = -bz; }
        }
        double h2 = Math.min(0.38 * distJ, 130.0) * armScale;
        double c2x = jx + b2x * h2;
        double c2z = jz + b2z * h2;
        return new double[]{c1x, c1z, c2x, c2z};
    }

    private static double firstPolySegmentConflict(Poly trib, double ax, double az, double bx, double bz, double clr) {
        double[] xs = trib.xs, zs = trib.zs;
        int nSeg = xs.length - 1;
        for (int i = 0; i < nSeg; i++) {
            double[] uv = segIntersectParam(xs[i], zs[i], xs[i + 1], zs[i + 1], ax, az, bx, bz);
            if (uv != null) return i + uv[0];
        }
        if (clr <= 0.0 || xs.length < 4) return -1.0;
        double segDx = bx - ax, segDz = bz - az;
        double segL2 = segDx * segDx + segDz * segDz;
        if (segL2 <= 1e-6) return -1.0;
        double clr2 = clr * clr, skip2 = 16.0 * 16.0;
        double sx = xs[0], sz = zs[0], ex = xs[nSeg], ez = zs[nSeg];
        for (int i = 1; i < nSeg; i++) {
            double px = xs[i], pz = zs[i];
            if ((px - sx) * (px - sx) + (pz - sz) * (pz - sz) < skip2) continue;
            if ((px - ex) * (px - ex) + (pz - ez) * (pz - ez) < skip2) continue;
            double u = Math.max(0.0, Math.min(1.0, ((px - ax) * segDx + (pz - az) * segDz) / segL2));
            double dx = ax + u * segDx - px, dz = az + u * segDz - pz;
            if (dx * dx + dz * dz < clr2) return (double) i;
        }
        return -1.0;
    }

    private static double[] closestOnPolyVec(Poly pl, double wx, double wz) {
        double[] out = new double[2];
        int bi = closestOnPoly(pl, wx, wz, out);
        double d = Math.sqrt(out[0]);
        double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * out[1];
        return new double[]{d, t};
    }

    private static double[] segIntersectParam(double x1, double y1, double x2, double y2,
                                              double x3, double y3, double x4, double y4) {
        double rx = x2 - x1, ry = y2 - y1;
        double sx = x4 - x3, sy = y4 - y3;
        double den = rx * sy - ry * sx;
        if (Math.abs(den) <= 1e-12) return null;
        double qpx = x3 - x1, qpy = y3 - y1;
        double u = (qpx * sy - qpy * sx) / den;
        double v = (qpx * ry - qpy * rx) / den;
        if (u > 1e-6 && u < 1.0 - 1e-6 && v >= -1e-6 && v <= 1.0 + 1e-6) {
            return new double[]{u, Math.max(0.0, Math.min(1.0, v))};
        }
        return null;
    }

    private static double[] firstRayHitOnPoly(double sx, double sz, double ex, double ez, Poly target) {
        double[] tx = target.xs, tz = target.zs, tt = target.ts;
        double bestR = Double.POSITIVE_INFINITY, bestT = 0.0;
        for (int i = 0; i < tx.length - 1; i++) {
            double[] uv = segIntersectParam(sx, sz, ex, ez, tx[i], tz[i], tx[i + 1], tz[i + 1]);
            if (uv != null && uv[0] > 0.01 && uv[0] < 0.999 && uv[0] < bestR) {
                bestR = uv[0];
                bestT = tt[i] + (tt[i + 1] - tt[i]) * uv[1];
            }
        }
        return Double.isFinite(bestR) ? new double[]{bestR, bestT} : null;
    }

    private static double[] firstPolyCrossing(Poly trib, Poly target, boolean sameTargetEnd, double targetEndT) {
        double[] bx = trib.xs, bz = trib.zs;
        double[] tx = target.xs, tz = target.zs, tt = target.ts;
        int jLim = bx.length - 1;
        for (int j = 0; j < jLim; j++) {
            double bestU = Double.POSITIVE_INFINITY;
            double bestT = 0.0, hx = 0.0, hz = 0.0;
            for (int i = 0; i < tx.length - 1; i++) {
                if (sameTargetEnd && j == jLim - 1 && tt[i] <= targetEndT + 0.03 && tt[i + 1] >= targetEndT - 0.03) {
                    continue;
                }
                double[] uv = segIntersectParam(bx[j], bz[j], bx[j + 1], bz[j + 1], tx[i], tz[i], tx[i + 1], tz[i + 1]);
                if (uv != null && uv[0] < bestU) {
                    bestU = uv[0];
                    bestT = tt[i] + (tt[i + 1] - tt[i]) * uv[1];
                    hx = bx[j] + (bx[j + 1] - bx[j]) * uv[0];
                    hz = bz[j] + (bz[j + 1] - bz[j]) * uv[0];
                }
            }
            if (Double.isFinite(bestU)) {
                return new double[]{j + bestU, bestT, hx, hz};
            }
        }
        return null;
    }

    private static double[] firstPolyConflict(Poly trib, Poly target, double touchClr) {
        double[] cross = firstPolyCrossing(trib, target, false, 0.0);
        if (cross != null) return cross;
        if (touchClr <= 0.0 || trib.xs.length < 4) return null;
        double[] bx = trib.xs, bz = trib.zs;
        double sx = bx[0], sz = bz[0];
        double ex = bx[bx.length - 1], ez = bz[bz.length - 1];
        double endSkip = Math.min(0.45 * trib.arcLen, Math.max(28.0, 3.1 * touchClr));
        double endSkip2 = endSkip * endSkip;
        double startSkip2 = 18.0 * 18.0;
        for (int j = 1; j < bx.length - 2; j++) {
            double px = bx[j], pz = bz[j];
            double ds2 = (px - sx) * (px - sx) + (pz - sz) * (pz - sz);
            if (ds2 < startSkip2) continue;
            double de2 = (px - ex) * (px - ex) + (pz - ez) * (pz - ez);
            if (de2 < endSkip2) continue;
            double[] cp = closestOnPolyVec(target, px, pz);
            if (cp[0] < touchClr) {
                double[] tp = polyAt(target, cp[1]);
                return new double[]{j, cp[1], tp[0], tp[1]};
            }
        }
        return null;
    }

    private static double[] findIndependentSeaOutlet(State st, int ccx, int ccz, int inCx, int inCz,
                                                     double[] s0, double[] tr, HCell c, boolean wash, Poly mainPoly) {
        double ccX = cellCenter(ccx), ccZ = cellCenter(ccz);
        double ux = ccX - tr[0], uz = ccZ - tr[1];
        double ul = Math.max(1e-6, Math.hypot(ux, uz));
        double dirX = ux / ul, dirZ = uz / ul;
        double refH = Double.isNaN(tr[2]) ? SEA + 4.0 : tr[2];
        int taper = 3;
        final double[] angs = {0.0, 0.18, -0.18, 0.36, -0.36, 0.54, -0.54, 0.74, -0.74, 0.95, -0.95};
        final double[] lens = {200.0, 280.0, 360.0, 440.0, 520.0};
        for (double len : lens) {
            for (double ang : angs) {
                double ca = Math.cos(ang), sa = Math.sin(ang);
                double vx = dirX * ca - dirZ * sa, vz = dirX * sa + dirZ * ca;
                double ex = s0[0] + vx * len, ez = s0[1] + vz * len;
                double[] rEnd = unwarp(st, ex, ez);
                if (MacroTerrain.height(rEnd[0], rEnd[1]) >= SEA - 1.5 || !isOpenOceanAt(rEnd[0], rEnd[1])) {
                    continue;
                }
                double mx = s0[0] + dirX * (0.45 * len), mz = s0[1] + dirZ * (0.45 * len);
                int outCx = cellX(ex), outCz = cellZ(ez);
                Poly cand = poly(st, s0[0], s0[1], mx, mz, ex, ez, tr[4], tr[4], tr[4],
                    EST_SEA, wash, c.q, taper, null, ccx, ccz, inCx, inCz, outCx, outCz);
                boolean ok = true;
                boolean seenSea = false, seenLand = false;
                for (int i = 0; i < cand.xs.length; i++) {
                    double[] r = unwarp(st, cand.xs[i], cand.zs[i]);
                    double h = preHydroHeight(r[0], r[1]);
                    if (h > Math.max(refH, SEA) + 8.0) { ok = false; break; }
                    boolean isSea = h < 62.5 && isOpenOceanAt(r[0], r[1]);
                    if (!seenSea && isSea) seenSea = true;
                    else if (seenSea && !seenLand && h >= 64.5) seenLand = true;
                    else if (seenLand && isSea) { ok = false; break; }
                }
                if (!ok || !seenSea) continue;
                if (firstPolyCrossing(cand, mainPoly, false, 0.0) != null) continue;
                return new double[]{s0[0], s0[1], mx, mz, ex, ez};
            }
        }
        return null;
    }

    private static double[] trimToStrait(State st, Poly dnStraitPl,
                                         double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                         double est, boolean wash, HCell c, int taper,
                                         double q0, double q1, double q2,
                                         int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        if (dnStraitPl == null) return null;
        double cP1x = p1x, cP1z = p1z, cP2x = p2x, cP2z = p2z;
        int cTaper = taper;
        for (int iter = 0; iter < 5; iter++) {
            Poly cand = poly(st, p0x, p0z, cP1x, cP1z, cP2x, cP2z, q0, q1, q2, est, wash, c.q, cTaper, null,
                selfCx, selfCz, inCx, inCz, outCx, outCz);
            double[] cross = null;
            double[] cx = cand.xs, cz = cand.zs;
            double[] sx = dnStraitPl.xs, sz = dnStraitPl.zs;
            outer:
            for (int j = 0; j < cx.length - 1; j++) {
                for (int i = 0; i < sx.length - 1; i++) {
                    double[] uv = segIntersectParam(cx[j], cz[j], cx[j + 1], cz[j + 1], sx[i], sz[i], sx[i + 1], sz[i + 1]);
                    if (uv == null) continue;
                    double hx = cx[j] + (cx[j + 1] - cx[j]) * uv[0];
                    double hz = cz[j] + (cz[j + 1] - cz[j]) * uv[0];
                    if (Math.hypot(hx - cx[cx.length - 1], hz - cz[cz.length - 1]) < 1.0) continue;
                    cross = new double[]{hx, hz};
                    break outer;
                }
            }
            if (cross == null) {
                return iter == 0 ? null : new double[]{cP1x, cP1z, cP2x, cP2z, cTaper};
            }
            cP2x = cross[0];
            cP2z = cross[1];
            cP1x = p0x + 0.55 * (cP1x - p0x);
            cP1z = p0z + 0.55 * (cP1z - p0z);
            if (cTaper == 0) cTaper = 1;
            else if (cTaper == 3) cTaper = 2;
            else if (iter >= 2) cTaper = (cTaper == 1 || cTaper == 4) ? 4 : 5;
        }
        return new double[]{cP1x, cP1z, cP2x, cP2z, cTaper};
    }

    /** 审计指定水文粗格的拓扑与三角洲：{pieceCount, tribCrossMain, tribCrossTrib, doubleSeaMouth, mouthCount, boundaryShift, deltaBranchCount, badDeltaCount}。 */
    public static int[] auditCellRiverTopology(int cx, int cz) {
        State st = state();
        Piece[] pcs = cellPieces(st, cx, cz);
        int tribCrossMain = 0, tribCrossTrib = 0, doubleSea = 0, mouthCount = 0;
        int boundaryShift = 0, deltaBranchCount = 0, badDeltaCount = 0;
        int mainIdx = 0;
        double bestMainQ = -1.0;
        for (int pi = 0; pi < pcs.length; pi++) {
            Piece pc = pcs[pi];
            if (pc.taper == 6) deltaBranchCount++;
            if (!pc.wash && pc.taper != 4 && pc.taper != 5 && pc.taper != 6 && pc.q2 > bestMainQ) {
                bestMainQ = pc.q2;
                mainIdx = pi;
            }
            if (!pc.wash && (!Double.isNaN(pc.tMouth) || pc.taper == 6)) {
                if (!Double.isNaN(pc.tMouth)) mouthCount++;
                Poly pl = pc.pl;
                boolean seenSea = false, seenLandAfterSea = false, seenSea2 = false;
                for (int i = 0; i < pl.xs.length; i++) {
                    double[] u = unwarp(st, pl.xs[i], pl.zs[i]);
                    double h1 = preHydroHeight(u[0], u[1]);
                    boolean seaPt = h1 < SEA - 1.5 && isOpenOceanAt(u[0], u[1]);
                    if (!seenSea && seaPt) seenSea = true;
                    else if (seenSea && !seenLandAfterSea && h1 >= 64.5) seenLandAfterSea = true;
                    else if (seenLandAfterSea && seaPt) { seenSea2 = true; break; }
                }
                if (seenSea2) doubleSea++;
            }
            if (pc.taper == 6) {
                boolean bad = false;
                Poly pl = pc.pl;
                double[] rEnd = unwarp(st, pl.xs[pl.xs.length - 1], pl.zs[pl.xs.length - 1]);
                if (preHydroHeight(rEnd[0], rEnd[1]) >= SEA - 1.5 || !isOpenOceanAt(rEnd[0], rEnd[1])) {
                    bad = true;
                }
                boolean dSea = false, dLand = false;
                for (int i = 0; !bad && i < pl.xs.length; i++) {
                    double[] r = unwarp(st, pl.xs[i], pl.zs[i]);
                    double h1 = preHydroHeight(r[0], r[1]);
                    if (h1 >= SEA + 5.0) { bad = true; break; }
                    boolean seaPt = h1 < SEA - 1.5 && isOpenOceanAt(r[0], r[1]);
                    if (!dSea && seaPt) dSea = true;
                    else if (dSea && !dLand && h1 >= 64.5) dLand = true;
                    else if (dLand && seaPt) { bad = true; break; }
                }
                if (!bad) {
                    for (int oi = 0; oi < pcs.length; oi++) {
                        if (oi == pi) continue;
                        if (deltaCrossesPoly(pl, pcs[oi].pl, false)) { bad = true; break; }
                    }
                }
                if (bad) badDeltaCount++;
            }
        }
        if (pcs.length >= 2) {
            Poly mainPl = pcs[mainIdx].pl;
            for (int b = 0; b < pcs.length; b++) {
                Piece tb = pcs[b];
                if (tb.taper == 4 || (tb.taper == 1 && tb.inCx != Integer.MIN_VALUE)) {
                    double w0 = tb.wash
                        ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, tb.q0)))
                        : planformHalfWidth(Math.max(0.0, tb.q0));
                    double dx0 = tb.p1x - tb.p0x, dz0 = tb.p1z - tb.p0z;
                    double dl0 = Math.max(1e-6, Math.hypot(dx0, dz0));
                    double lat0 = meanderOffset(st, tb.p0x, tb.p0z, w0) * lowland(tb.p0x, tb.p0z);
                    if (tb.ownerCx != Integer.MIN_VALUE && lat0 != 0.0) {
                        double dCor = corridorClearance(st, tb.p0x, tb.p0z, tb.inCx, tb.inCz, tb.ownerCx, tb.ownerCz);
                        lat0 = clampMeanderLat(lat0, dCor);
                    } else if (lat0 != 0.0) {
                        lat0 = clampMeanderLat(lat0, Double.POSITIVE_INFINITY);
                    }
                    double ex = tb.p0x + (-dz0 / dl0) * lat0;
                    double ez = tb.p0z + (dx0 / dl0) * lat0;
                    if (Math.hypot(tb.pl.xs[0] - ex, tb.pl.zs[0] - ez) > 1e-3) {
                        boundaryShift++;
                    }
                } else if (tb.taper == 5 && Math.hypot(tb.pl.xs[0] - tb.p0x, tb.pl.zs[0] - tb.p0z) > 1e-3) {
                    boundaryShift++;
                }
                if (b != mainIdx && tb.taper != 6 && firstPolyCrossing(tb.pl, mainPl, false, 0.0) != null) {
                    tribCrossMain++;
                }
            }
            for (int a = 0; a < pcs.length; a++) {
                if (a == mainIdx || pcs[a].taper == 6) continue;
                for (int b = a + 1; b < pcs.length; b++) {
                    if (b == mainIdx || pcs[b].taper == 6) continue;
                    if (firstPolyCrossing(pcs[b].pl, pcs[a].pl, false, 0.0) != null) {
                        tribCrossTrib++;
                    }
                }
            }
        }
        return new int[]{pcs.length, tribCrossMain, tribCrossTrib, doubleSea, mouthCount,
            boundaryShift, deltaBranchCount, badDeltaCount};
    }

    /** 审计给定粗格窗口内不同粗格河段在陆面/非开阔海区域是否存在跨格交叉。 */
    public static int auditCrossCellLandCrossings(int cxMin, int cxMax, int czMin, int czMax) {
        State st = state();
        int crossings = 0;
        for (int cz = czMin; cz <= czMax; cz++) {
            for (int cx = cxMin; cx <= cxMax; cx++) {
                Piece[] pcsA = cellPieces(st, cx, cz);
                if (pcsA.length == 0) continue;
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int nx = cx + dx, nz = cz + dz;
                        if (nx < cxMin || nx > cxMax || nz < czMin || nz > czMax) continue;
                        if (nx < cx || (nx == cx && nz <= cz)) continue;
                        Piece[] pcsB = cellPieces(st, nx, nz);
                        if (pcsB.length == 0) continue;
                        for (Piece a : pcsA) {
                            if (a.offshore) continue;
                            for (Piece b : pcsB) {
                                if (b.offshore) continue;
                                if (a.bMaxX < b.bMinX || b.bMaxX < a.bMinX || a.bMaxZ < b.bMinZ || b.bMaxZ < a.bMinZ) {
                                    continue;
                                }
                                boolean sharedEnd = Math.hypot(a.p2x - b.p0x, a.p2z - b.p0z) < 1e-2
                                    || Math.hypot(b.p2x - a.p0x, b.p2z - a.p0z) < 1e-2
                                    || Math.hypot(a.p0x - b.p0x, a.p0z - b.p0z) < 1e-2;
                                double[] ax = a.pl.xs, az = a.pl.zs;
                                double[] bx = b.pl.xs, bz = b.pl.zs;
                                hitLoop:
                                for (int i = 0; i < ax.length - 1; i++) {
                                    for (int j = 0; j < bx.length - 1; j++) {
                                        double[] uv = segIntersectParam(ax[i], az[i], ax[i + 1], az[i + 1],
                                            bx[j], bz[j], bx[j + 1], bz[j + 1]);
                                        if (uv == null) continue;
                                        double ix = ax[i] + (ax[i + 1] - ax[i]) * uv[0];
                                        double iz = az[i] + (az[i + 1] - az[i]) * uv[0];
                                        if (sharedEnd && (Math.hypot(ix - a.p2x, iz - a.p2z) < 3.0
                                            || Math.hypot(ix - b.p2x, iz - b.p2z) < 3.0
                                            || Math.hypot(ix - a.p0x, iz - a.p0z) < 3.0)) {
                                            continue;
                                        }
                                        if ((i == ax.length - 2 && Math.hypot(ix - a.p2x, iz - a.p2z) < 1.5 && a.est == EST_LAKE)
                                            || (j == bx.length - 2 && Math.hypot(ix - b.p2x, iz - b.p2z) < 1.5 && b.est == EST_LAKE)) {
                                            continue;
                                        }
                                        double[] ru = unwarp(st, ix, iz);
                                        double h = preHydroHeight(ru[0], ru[1]);
                                        if (h <= WET_SEA && isOpenOceanAt(ru[0], ru[1])) {
                                            continue;
                                        }
                                        if (a.est == EST_LAKE && b.est == EST_LAKE) {
                                            double lkLv = nearWetLakeLevel(st, ru[0], ru[1]);
                                            if (Double.isFinite(lkLv) && h < lkLv) {
                                                continue;
                                            }
                                        }
                                        crossings++;
                                        break hitLoop;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return crossings;
    }
}
