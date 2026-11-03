package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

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
    static final double SEA = 63.0;
    static final double RIVER_Q = 4.0;           // 0061h：5.5→4——网再密（亚马逊级河网密度）
    static final double STREAM_Q = 1.8;          // 0063i：溪流档（用户「加小细溪流/水太少」）——湿地头水单格即成溪（q≈1 格降水 2-4）；干旱附加同样适用（常流溪不吃干河床）
    static final double ARID_RIVER_EXTRA = 9.0;
    static final double MTN_SUPPRESS = 30.0;
    static final double INCISE_PER_Q = 0.3;   // 0063f：下切系数（水位随√Q 降低——大河优先切深谷）   // 0063c：原始地形比水网面高出此值=山峰→不成河   // 0061h：干旱格附加门槛（p=0 时需 q≥13——常流河不吃干河床）
    static final double DRY_LAKE_P = 0.10;       // 干盐湖阈值（盆地均值降水）
    static final double WASH_Q = 1.2;            // 0064 干河床门槛（q∈[WASH_Q,need) 且干旱）
    static final double WASH_ARID = 0.20;        // 0064 干河床气候门（降水 < 此值才刻——湿区无干床）
    static final double EVAP_MAX = 0.04;         // 干旱格沿程蒸发衰减（乘性）
    static final double WIDTH_BASE = 1.2, WIDTH_PER_Q = 1.9;   // 0063i：3/2.2→1.2/1.9——溪流细（q=1.8→宽 ~3.7，q=4→5.0）；大河微收（q=50→14.6）
    static final double DEPTH_BASE = 1.5, DEPTH_PER_Q = 0.35;
    static final double MAX_DROP = 30.0;         // 单格水面最大落差（瀑布封顶）
    static final double MEANDER_WL = 1400, MEANDER_AMP = 130;   // 0061f：域扭曲式（连续无缝）；幅度 130
    static final int CACHE_MAX = 300_000;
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
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake) {
            this(dir, q, level, river, lake, dryLake, false, false);
        }
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake, boolean outlet) {
            this(dir, q, level, river, lake, dryLake, outlet, false);
        }
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake, boolean outlet, boolean wash) {
            this.dir = dir; this.q = q; this.level = level; this.river = river;
            this.lake = lake; this.dryLake = dryLake; this.outlet = outlet; this.wash = wash;
        }
    }

    private static final ConcurrentHashMap<Long, HCell> CELLS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> Q = new ConcurrentHashMap<>();
    /** 0069 B′：填充面缓存（纯地形函数）与干盐湖标记。 */
    private static final ConcurrentHashMap<Long, Double> FILL = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> DRY = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> TILES = new ConcurrentHashMap<>();   // 0069：已解区块
    // 0065 列缓存：finalHeight / 格高 / 河槽剖面——都是 (x,z) 纯函数，清空只影响性能不影响结果。
    // 0066：原 0065 计划里的 TERM（D8 链终点缓存）从落地至今从未被读写过，死字段已删（决策0066 §三）。
    private static final ConcurrentHashMap<Long, double[]> HCOLS = new ConcurrentHashMap<>();
    private static final int HCOL_CACHE_MAX = 400_000;
    // 0065 格高/格降水缓存：height(cx,cz) 是格常数——d8(9 次/调)/渠段延伸/solvePit/flowsInto
    // 都在反复全价重算（D5：channelAt 22µs 的大头=延伸的 height()×9；全地形栈 7-10µs/次）
    private static final ConcurrentHashMap<Long, double[]> CELLHP = new ConcurrentHashMap<>();
    // 0065 河槽剖面列缓存：channelAt 是 (x,z) 连续但 ~8 格尺度平滑（蜿蜒 λ640）——0.25 格量化
    // 后 deposit 的独立 profile 调用与密度列共享（10µs→0.2µs）
    private static final ConcurrentHashMap<Long, Object> CHCOLS = new ConcurrentHashMap<>();
    private static final int CHCOL_CACHE_MAX = 400_000;
    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private MacroHydro() {}

    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
        CELLS.clear();
        Q.clear();
        HCOLS.clear();
        CELLHP.clear();
        CHCOLS.clear();
        D8IN.clear();
        LakeShore.clear();
        FILL.clear();    // 0069 B′：填充面/区块/干盐湖标记必须随种子失效（否则跨种子串味）
        DRY.clear();
        TILES.clear();
    }

    static long seed() {
        long s = BOUND_SEED.get();
        if (s == Long.MIN_VALUE) throw new IllegalStateException("MacroHydro 种子未绑定"); // P5
        return s;
    }

    // ===== 公开查询 =====

    /** 最终地形高程（密度函数/灌水用）：height₁ 与河谷剖面/湖床的最小值。
     *  0062：抛物线最小河槽 → 流量定律河谷（V 谷+泛滥平原）：谷深 ∝√Q（下切），
     *  槽外接泛滥平原平坦带（FP_W∝√Q），再外谷壁 33° 休止角升至原地形。
     *  0063m 湖床雕刻：湖面分量内床=水位−LAKE_DEPTH——平原幻湖（平滑场湖骑在 raw 地形上，
     *  0.1 格深锅穴）落地成真盆；近岸浅水成底。雕刻与灌水同判（lakeLevelAt），只加深不扩水面。 */
    public static double finalHeight(double x, double z) {
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));   // 0065 列缓存（0.25 格量化；0066 修正注释）
        double[] cached = HCOLS.get(k);
        if (cached != null) return cached[0];
        double r = finalHeightUncached(x, z);
        if (HCOLS.size() > HCOL_CACHE_MAX) HCOLS.clear();
        HCOLS.put(k, new double[]{r});
        return r;
    }

    static double finalHeightUncached(double x, double z) {
        double h1 = MacroTerrain.height(x, z);
        Channel ch = channelAt(x, z);
        double h;
        if (ch == null) {
            h = h1;
        } else {
            // 0080g：最近与次近河段各自刻谷、取较低——只按最近者刻时，两河谷交界处"最近者"切换会让谷壁高度跳 5–7 格
            h = carve(ch, h1);
            if (ch.second != null) h = Math.min(h, carve(ch.second, h1));
        }
        // 0063m 快路径门：3×3 内无湿湖直接返回（远离湖的列零额外求解）
        int cx = cellX(x), cz = cellZ(z);
        boolean nearLake = false;
        for (int u = 0; u < 8 && !nearLake; u++) {
            HCell nb = cell(cx + NEIGHBORS[u][0], cz + NEIGHBORS[u][1]);
            nearLake = nb.lake && !nb.dryLake;
        }
        if (nearLake) {
            double lw = lakeLevelAt(x, z, h);
            // 0080f：刻深随原水深渐增（岸边几乎不刻 → 不再有 6 格水下台坎；刚好在湖面上下的相邻列也不再一刻一不刻）
            if (!Double.isNaN(lw)) h = Math.min(h, lw - Math.min(LAKE_DEPTH, LAKE_SHORE_K * Math.max(0, lw - h)));
        }
        return h;
    }

    /** 单条河段刻出的谷面：河槽（抛物线）/ 泛滥平原（平）/ 谷壁；谷外 = 原地形。 */
    static double carve(Channel ch, double h1) {
        double fpW = ch.width * 2.2;                       // 泛滥平原半宽
        // 0080e：谷壁宽度还要按"需切开的深度"放宽——河面在 512 粗格上插值，细地形里粗格分辨不出的
        // 山脊/高原陡坎可比河面高 50–70 格；原来谷壁只按河深定宽（几格）→ 1 格宽、70 格深的干槽。
        // vt² 谷壁最陡 = 2·(h1−level)/(valleyW−fpW) ≤ 2·VALLEY_SLOPE（≈1.2，~50°）→ V 形峡谷
        double valleyW = valleyHalfWidth(ch, h1);
        if (ch.dist >= valleyW) return h1;
        // 0080g：峡湾（冰川 U 谷）= 宽平谷底 + 陡立谷壁——谷底延伸到谷壁宽的 40%，谷壁 vt^0.45 在其外侧陡起
        if (ch.fjord) fpW = Math.min(valleyW - 8, Math.max(fpW + FJORD_FLOOR * Math.max(0, valleyW - fpW), FJORD_MIN_FLOOR));
        if (ch.dist <= ch.width) {
            double t = ch.dist / ch.width;
            return Math.min(h1, ch.level - ch.depth * (1 - t * t));   // 河槽（抛物线）
        } else if (ch.dist <= fpW) {
            return Math.min(h1, ch.level);                 // 泛滥平原（平）
        }
        double vt = (ch.dist - fpW) / (valleyW - fpW);
        double wall = ch.fjord ? Math.pow(Math.max(0, vt), 0.45) : vt * vt;   // 峡湾 U 形谷壁
        return Math.min(h1, ch.level + (h1 - ch.level) * wall);
    }

    static final double FJORD_FLOOR = 0.4;    // 0080g：峡湾平底占谷壁宽的比例
    static final double FJORD_MIN_HALF = 64, FJORD_MIN_FLOOR = 44;   // 0080g：峡湾谷半宽 / 平底半宽下限
    static final double VALLEY_SLOPE = 0.6;   // 0080e：谷壁"切深/半宽"比（vt² 剖面最陡为其 2 倍）
    static final double LAKE_DEPTH = 6.0;
    static final double LAKE_SHORE_K = 3.0;   // 0080f：湖床刻深 = min(LAKE_DEPTH, K·原水深)   // 0063m 湖床雕刻深度（P2：河槽 DEPTH_BASE=1.5 的湖版，湖=平床）

    /** 水面（河/湖），无水返回 NaN。 */
    public static double waterLevel(double x, double z) {
        // 0063l：深度测试用 finalHeight（河床）——灌水面对玩家所见的床（D6：finalHeight
        // 仅供密度与灌水）。湖面回水淹没出流/入流河口段（床已挖到水位之下=湖臂，治接触）。
        double bed = finalHeight(x, z);
        double lake = lakeLevelAt(x, z, bed);
        if (!Double.isNaN(lake)) return lake;
        Channel ch = channelAt(x, z);
        if (ch == null || ch.wash || ch.dist > ch.width - 1) return Double.NaN;   // 槽内必水（0061h）；0064 wash 干床不灌水
        return ch.level;
    }

    /** 湖面水位（渲染/度量用，不含河道水），非湖 NaN。 */
    public static double lakeWaterLevel(double x, double z) {
        return lakeLevelAt(x, z, finalHeight(x, z));
    }

    /** 湖面判定：本格湖 → 流域链终点湖（0061e）→ 亚格连通分量（0063l 环带）。h=床高。 */
    static double lakeLevelAt(double x, double z, double h1) {
        int cx = cellX(x), cz = cellZ(z);
        HCell c = cell(cx, cz);
        if (c.lake && !c.dryLake && h1 < c.level) return c.level;   // 本格即湖
        // 0061e 链终点法：本格 D8 流向链终于湖（同流域）且 h1<湖面 → 水下（流域内真地形湖，快路径）
        HCell t = c;
        for (int steps = 0; steps < 512 && t.dir >= 0; steps++) {
            int d = t.dir;   // 先取方向再前进（曾先前进后取——坐标与链分家，D5）
            cx += NEIGHBORS[d][0];
            cz += NEIGHBORS[d][1];
            t = cell(cx, cz);
        }
        if (t.lake && !t.dryLake && h1 < t.level) return t.level;
        // 0063l 等高线连通域：包含湖坑的 {h1<水位} 亚格连通分量——岸线跟等高线走（治 512
        // 整格楼梯直角）+湖岸延伸进受水格（治湖-出流口不接触；0063k 格粒度近似已证伪入档）
        return LakeShore.level(x, z, h1);
    }

    /** 河廊归一距离（绿洲带用；2=远离河）。 */
    public static double riverProximity(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch == null ? 2 : Math.min(2, ch.dist / ch.width);
    }

    static final class Channel {
        double dist, width, level, depth;
        boolean fjord;   // 0062：峡湾段（寒带近海 U 谷）
        boolean wash;    // 0064：干河床（刻床不灌水）
        Channel second;  // 0080g：次近河段（谷面取两者较低 → 两河谷交界处不跳）
        @Override public String toString() {
            return String.format("d=%.0f w=%.1f lvl=%.1f", dist, width, level);
        }
    }

    /** 本列河槽：遍历本格+8 邻格河段取最近（含蜿蜒侧摆）。0065 列缓存（0.25 格量化）。 */
    static Channel channelAt(double x, double z) {
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));
        Object cached = CHCOLS.get(k);
        if (cached instanceof Channel cc) return cc;
        if (cached instanceof NullMark) return null;
        Channel r = channelAtUncached(x, z);
        if (CHCOLS.size() > CHCOL_CACHE_MAX) CHCOLS.clear();
        CHCOLS.put(k, r != null ? r : NULL_MARK);
        return r;
    }

    private static final NullMark NULL_MARK = new NullMark();
    private static final class NullMark {}

    static Channel channelAtUncached(double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
        Channel best = null;
        // 蜿蜒：连续向量场扭曲查询点（0061f），对所有河段一致
        double wx = x - meander(x, z + 7.3), wz = z - meander(x + 11.1, z);
        double[] bz = new double[2];
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ccx = cx + dx, ccz = cz + dz;
                HCell c = cell(ccx, ccz);
                if (!c.river && !c.wash) continue;
                boolean wash = c.wash && !c.river;
                // 0080f：河道几何由"格心折线"改为分段二次贝塞尔——本格一段 = 上游段中点 → (控制点=本格心) → 下游段中点。
                // 相邻段在中点处位置与切线都连续（C1），格心处不再有折角；支流各自一段，汇入下游段中点时切线一致。
                double ccX = cellCenter(ccx), ccZ = cellCenter(ccz);
                double lvC = wash ? height(ccx, ccz) : c.level;
                double qC = Math.max(0, c.q);
                // 下游端
                double outX = ccX, outZ = ccZ, lvOut = lvC, qOut = qC;
                if (c.dir >= 0 && c.dir <= 7) {
                    int dnx = ccx + NEIGHBORS[c.dir][0], dnz = ccz + NEIGHBORS[c.dir][1];
                    outX = 0.5 * (ccX + cellCenter(dnx));
                    outZ = 0.5 * (ccZ + cellCenter(dnz));
                    if (!wash) {
                        HCell dn = cell(dnx, dnz);
                        if (dn.river) {
                            lvOut = 0.5 * (lvC + dn.level);
                            qOut = 0.5 * (qC + Math.max(0, dn.q));
                        } else if (!dn.lake && dn.dir < 0) {
                            // 0080f：下游是出海口格——其格心可能仍在陆上（粗格海岸），原先河道止于两格心中点，
                            // 离真海岸还差一两百格成"断头河"。延伸到出海格心再外推半格、末端水位落到海平面
                            outX = cellCenter(dnx) + 0.5 * (cellCenter(dnx) - ccX);
                            outZ = cellCenter(dnz) + 0.5 * (cellCenter(dnz) - ccZ);
                            lvOut = Math.min(lvC, SEA);
                        }
                    }
                }
                // 上游端（可能多条：各支流一段）；无上游 → 从格心起；湖面高于本格的邻湖 → 从湖心起（0063j 湖-河接触）
                int nPieces = 0;
                double hHere = height(ccx, ccz);
                for (int u = -1; u < 8; u++) {
                    double inX, inZ, lvIn, qIn;
                    if (u < 0) {
                        // 邻湖起点
                        int lk = -1;
                        for (int v = 0; v < 8; v++) {
                            HCell nb = CELLS.get(key(ccx + NEIGHBORS[v][0], ccz + NEIGHBORS[v][1]));
                            if (nb != null && nb.lake && !nb.dryLake && nb.level > hHere) { lk = v; break; }
                        }
                        if (lk < 0) continue;
                        inX = cellCenter(ccx + NEIGHBORS[lk][0]);
                        inZ = cellCenter(ccz + NEIGHBORS[lk][1]);
                        lvIn = lvC;
                        qIn = qC;
                    } else {
                        if ((d8InMask(ccx, ccz) & (1 << u)) == 0) continue;
                        int ux = ccx - NEIGHBORS[u][0], uz = ccz - NEIGHBORS[u][1];   // 邻格 u 沿方向 u 流入本格
                        HCell up = cell(ux, uz);   // 按需求解并读最新状态（CELLS 有记忆，不缓存其派生量）
                        if ((!up.river && !up.wash) || up.dir != u) continue;
                        inX = 0.5 * (ccX + cellCenter(ux));
                        inZ = 0.5 * (ccZ + cellCenter(uz));
                        lvIn = wash || !up.river || Double.isNaN(up.level) ? lvC : 0.5 * (lvC + up.level);
                        qIn = 0.5 * (qC + Math.max(0, up.q));
                    }
                    nPieces++;
                    best = consider(best, wx, wz, x, z, inX, inZ, ccX, ccZ, outX, outZ, lvIn, lvC, lvOut, qIn, qC, qOut, wash, c, bz);
                }
                if (nPieces == 0) {   // 源头：从格心起（退化贝塞尔 = 直线 格心→下游中点）
                    best = consider(best, wx, wz, x, z, ccX, ccZ, ccX, ccZ, outX, outZ, lvC, lvC, lvOut, qC, qC, qOut, wash, c, bz);
                }
            }
        }
        // 0080e：截断改为谷壁全宽（原 2.5×河宽 < 谷壁宽 3.2×河宽+1.54×河深 → 谷壁总在 2.5 倍河宽处被齐切，留陡坎/干槽）
        if (best == null) return null;
        double h1q = MacroTerrain.height(x, z);
        // 0080g：河面不得高于本列原地形——粗格插值的水位在细地形低洼处可高出地面 15 格以上（实测 ~20% 河道水列），
        // 谷面 min(原地形, 河面−深) 只能挖不能填 → 灌水成离地水墙。有效河面 = min(粗格水位, max(原地形−1, 海平面))：
        // 连续；河宽 5–10 格内原地形变化很小，横向水面仍近乎水平
        double cap = Math.max(h1q - 1, SEA);
        if (!Double.isNaN(best.level) && best.level > cap) best.level = cap;
        if (best.second != null && !Double.isNaN(best.second.level) && best.second.level > cap) best.second.level = cap;
        if (best.second != null && best.second.dist > valleyHalfWidth(best.second, h1q)) best.second = null;
        if (best.dist > valleyHalfWidth(best, h1q)) {   // 最近者在谷外：次近者（若在其谷内）顶上
            Channel s2 = best.second;
            best.second = null;
            return s2;
        }
        return best;
    }

    /** 原始 D8 入流掩码（位 u = 邻格 c−NEIGHBORS[u] 在陆上且原始 D8 指入本格）——纯地形函数，按格缓存。
     *  陆上非湖格的求解流向就是原始 D8（湖 −2、海 −1），所以原始 D8 不指入的邻格求解后也不会指入：
     *  据此跳过，免得为确认而求解该格（冷区块时可能连带解开整块 tile）。 */
    static int d8InMask(int cx, int cz) {
        long k = key(cx, cz);
        Integer m = D8IN.get(k);
        if (m != null) return m;
        int mask = 0;
        for (int u = 0; u < 8; u++) {
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            double uh = height(ux, uz);
            if (uh >= SEA && d8(ux, uz, uh) == u) mask |= 1 << u;
        }
        if (D8IN.size() > 1 << 20) D8IN.clear();   // 纯函数缓存，清空只影响性能
        D8IN.put(k, mask);
        return mask;
    }

    static final java.util.concurrent.ConcurrentHashMap<Long, Integer> D8IN = new java.util.concurrent.ConcurrentHashMap<>();

    /** 候选河段（二次贝塞尔 P0→控制 P1→P2）：比现有最近者更近则构造 Channel。水位/流量沿段同式二次混合（段端与相邻段一致）。 */
    private static Channel consider(Channel best, double wx, double wz, double x, double z,
                                    double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                    double l0, double l1, double l2, double q0, double q1, double q2,
                                    boolean wash, HCell c, double[] out) {
        // 包围盒剪枝：控制多边形的包围盒包含曲线
        double minX = Math.min(p0x, Math.min(p1x, p2x)), maxX = Math.max(p0x, Math.max(p1x, p2x));
        double minZ = Math.min(p0z, Math.min(p1z, p2z)), maxZ = Math.max(p0z, Math.max(p1z, p2z));
        double bx = Math.max(0, Math.max(minX - wx, wx - maxX)), bzd = Math.max(0, Math.max(minZ - wz, wz - maxZ));
        // 0080g：保留最近与次近两段（best.second）——剪枝阈值按次近距离
        double thr = best == null || best.second == null ? Double.MAX_VALUE : best.second.dist;
        if (bx * bx + bzd * bzd >= thr * thr) return best;
        closestOnQuad(wx, wz, p0x, p0z, p1x, p1z, p2x, p2z, out);
        double d = out[0], t = out[1];
        if (d >= thr) return best;
        double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        Channel ch = new Channel();
        ch.dist = d;
        if (wash) {
            // 0064 干河床：窄浅刻床，无水
            ch.wash = true;
            ch.width = 0.9 + 0.9 * Math.sqrt(Math.max(0, c.q));
            ch.depth = 0.9 + 0.4 * Math.sqrt(Math.max(0, c.q));
            ch.level = a0 * l0 + a1 * l1 + a2 * l2;
            return insertTop2(best, ch);
        }
        double q = a0 * q0 + a1 * q1 + a2 * q2;
        // 0064 NaN 兜底：任一端水位 NaN 时退到格水位/格高
        double lv;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = !Double.isNaN(l1) ? l1 : height(cellX(p1x), cellZ(p1z));
        } else {
            lv = a0 * l0 + a1 * l1 + a2 * l2;
        }
        ch.width = WIDTH_BASE + WIDTH_PER_Q * Math.sqrt(q);
        ch.depth = DEPTH_BASE + DEPTH_PER_Q * Math.sqrt(q);
        ch.level = lv;
        ch.fjord = lv < SEA + 40 && com.wegener.climate.MacroClimate.temperature(x, z) < -2;   // 0062：峡湾
        return insertTop2(best, ch);
    }

    /** 把候选插入"最近 + 次近"（次近挂在 best.second）。 */
    private static Channel insertTop2(Channel best, Channel cand) {
        if (best == null) return cand;
        if (cand.dist < best.dist) {
            cand.second = best;
            best.second = null;
            return cand;
        }
        if (best.second == null || cand.dist < best.second.dist) best.second = cand;
        return best;
    }

    /** 点到二次贝塞尔的最近距离与参数：粗采样 + 牛顿细化（曲线平缓：转角 ≤135°）。out = {dist, t}。 */
    static void closestOnQuad(double px, double pz, double p0x, double p0z, double p1x, double p1z,
                              double p2x, double p2z, double[] out) {
        double ax = p0x - 2 * p1x + p2x, az = p0z - 2 * p1z + p2z;   // B(t) = A t² + Bv t + P0
        double bvx = 2 * (p1x - p0x), bvz = 2 * (p1z - p0z);
        double bestT = 0, bestD2 = Double.MAX_VALUE;
        for (int k = 0; k <= 8; k++) {
            double t = k / 8.0;
            double ex = ax * t * t + bvx * t + p0x - px, ez = az * t * t + bvz * t + p0z - pz;
            double d2 = ex * ex + ez * ez;
            if (d2 < bestD2) { bestD2 = d2; bestT = t; }
        }
        double t = bestT;
        for (int it = 0; it < 4; it++) {
            double ex = ax * t * t + bvx * t + p0x - px, ez = az * t * t + bvz * t + p0z - pz;   // B − P
            double dx = 2 * ax * t + bvx, dz = 2 * az * t + bvz;                                 // B'
            double f = ex * dx + ez * dz;                                                        // ½ d/dt |B−P|²
            double fp = dx * dx + dz * dz + ex * 2 * ax + ez * 2 * az;
            if (fp <= 1e-12) break;
            t = Math.max(0, Math.min(1, t - f / fp));
        }
        double ex = ax * t * t + bvx * t + p0x - px, ez = az * t * t + bvz * t + p0z - pz;
        double d2 = ex * ex + ez * ez;
        if (d2 > bestD2) { t = bestT; d2 = bestD2; }
        out[0] = Math.sqrt(d2);
        out[1] = t;
    }

    /** 河谷半宽：河槽 + 泛滥平原 + 谷壁（谷壁宽按河深与"需切开的深度"取大，0080e）。 */
    static double valleyHalfWidth(Channel ch, double h1) {
        double w = ch.width + ch.width * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1 - ch.level) / VALLEY_SLOPE);
        return ch.fjord ? Math.max(w, FJORD_MIN_HALF) : w;   // 0080g：冰川槽谷宽，平底宽度不随切深变
    }

    /** 列到河段（本格心→下游格心）的距离 + 沿段参数。
     *  0061c：侧摆按投影点连续位移（原按段中点分段常数——折线感/方形感来源之一）。
     *  0063h：outlet 格段起点延伸进湖（湖面高于本格的邻湖格心）——否则渠道只画
     *  本格心→下游，湖-河间隔 ~250 格旱带，穿流在图上不可见（像素实证 0% 接触）。 */
    static double meander(double x, double z) {
        // 0061g/h：双频——大弯 λ2000 + 小弯 λ620；0063j：三频（用户"平地不够弯"）——
        // 平原大摆幅 λ5200 + 中弯 λ2200 + 小弯 λ640，总幅 ≤420（channelAt 3×3 胞窗安全上限）
        return 70 * valueNoise(seed() ^ 0x61ECL, x, z, 5200)
             + 240 * valueNoise(seed() ^ 0x61EAL, x, z, 2200)
             + 110 * valueNoise(seed() ^ 0x61EBL, x, z, 640);
    }

    static double cellCenter(int c) { return c * CELL + CELL * 0.5; }
    static int cellX(double x) { return (int) Math.floor(x / CELL); }
    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    /** 探针钩子（W3 门禁/渲染）：所在粗格水文 [dir, q, level, river(1/0), lake, dry, outlet]。 */
    public static double[] cellInfo(double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
        HCell c = cell(cx, cz);
        // 0069 B′：湖面一律取**纯函数** fillLevel（存储值只是兜底）——避免"先入库的旧水位"残留
        double lvl = c.level;
        if (c.lake) {
            Double f = FILL.get(key(cx, cz));
            if (f != null) lvl = f;
        }
        return new double[] {c.dir, c.q, Double.isNaN(lvl) ? Double.NaN : lvl,
            c.river ? 1 : 0, c.lake ? 1 : 0, c.dryLake ? 1 : 0, c.outlet ? 1 : 0};
    }

    /** 探针：本列河槽（null=无）。 */
    public static Object channelAtPublic(double x, double z) {
        return channelAt(x, z);
    }

    /** 0080g：河谷权重（1 = 河谷内，0 = 谷外；0.6–1.0 倍谷宽之间平滑过渡）。侵蚀层 talus 用它连续地避开河谷壁，
     *  取代原先"±300 格探到水即整列跳过"的硬开关（相邻列一跳一不跳 → 6–7 格台阶）。谷宽处与"无河槽"连续衔接。 */
    public static double valleyWeight(double x, double z) {
        Channel ch = channelAt(x, z);
        if (ch == null) return 0;
        double vw = valleyHalfWidth(ch, MacroTerrain.height(x, z));
        double t = (ch.dist - 0.6 * vw) / (0.4 * vw);
        if (t <= 0) return 1;
        if (t >= 1) return 0;
        return 1 - t * t * (3 - 2 * t);
    }

    /** 0064 公开河槽剖面（MacroErosion 沉积项/探针用）：[dist, width, level, depth, wash(1/0)]，无槽 null。 */
    public static double[] channelProfile(double x, double z) {
        Channel ch = channelAt(x, z);
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0};
    }

    /** 探针（0063l D5 证据）：等高线连通域 [SHORE 缓存条数, 下降链执行次数]。 */
    public static double[] shoreInfo() {
        return LakeShore.info();
    }

    // ===== 求解器 =====

    static final int[][] NEIGHBORS = {
        {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    static long key(int cx, int cz) { return com.wegener.util.HashKeys.of(cx, cz); }   // 0080f：混合键（桶均匀）

    /** 未混合的打包（可反解；湖 BFS 队列用）。 */
    static long rawKey(int cx, int cz) { return ((long) cz << 32) ^ (cx & 0xFFFFFFFFL); }

    static HCell cell(int cx, int cz) {
        HCell c = CELLS.get(key(cx, cz));
        if (c != null) return c;
        // 0066：CELLS/Q 是**有记忆的状态**（solvePit 会逐出重淹、改写湖岸受水格），中途整表清空会让
        // 同一列因“探索距离/缓存压力”算出不同水位与流量——P6 直接破。故不再自动清表，只随种子切换失效。
        // 量级：300k 格 ≈ 512×512×300k ≈ 280 km 见方的探索面，实际存档远达不到；纯函数表各自有上限。
        return solve(cx, cz);
    }

    private static HCell solve(int cx, int cz) {
        double h = height(cx, cz);
        if (h < SEA) return store(new HCell(-1, 0, SEA, false, false, false), cx, cz);
        // 0069 B′：**湖的存在性是纯地形函数**——填充面 fillLevel > 自身高度即湖格。
        // 不再靠"谁先泛洪到"（那会让同一格在两种生成顺序下被河链或湖泛洪认领）。
        double fill = fillLevel(cx, cz);
        if (fill > h + 1e-9) {
            boolean dry = DRY.getOrDefault(key(cx, cz), 0.0) > 0.5;
            return store(new HCell(-2, 0, fill, false, true, dry), cx, cz);
        }
        int dir = d8(cx, cz, h);
        if (dir < 0) return store(new HCell(-2, 0, h, false, true, true), cx, cz);   // 兜底（理论到不了）
        // 0069：**链式求解**——沿 D8 收集整条未解链，走到锚点（已解格/海/湖），再从最下游倒推逐格定水位。
        // 链上每格只用**它的直接下游** → 结果只由地形决定，与查询顺序无关。
        var chain = new java.util.ArrayList<long[]>();   // {x, z, dir}
        int x = cx, z = cz;
        double anchor;
        int guard = 0;
        while (true) {
            HCell s = CELLS.get(key(x, z));
            if (s != null) { anchor = downLevelOf(s); break; }
            double hh = height(x, z);
            if (hh < SEA) { anchor = SEA; break; }
            double fl = fillLevel(x, z);
            if (fl > hh + 1e-9) {   // 下游是湖（纯函数判定，不依赖是否已入库）
                boolean dry = DRY.getOrDefault(key(x, z), 0.0) > 0.5;
                anchor = fl;
                CELLS.putIfAbsent(key(x, z), new HCell(-2, 0, fl, false, true, dry));
                break;
            }
            int dd = d8(x, z, hh);
            if (dd < 0) { anchor = hh; break; }
            chain.add(new long[]{x, z, dd});
            x += NEIGHBORS[dd][0];
            z += NEIGHBORS[dd][1];
            if (++guard > CHAIN_MAX) { anchor = SEA; break; }   // 防环/极平地形兜底
        }
        for (int i = chain.size() - 1; i >= 0; i--) {
            long[] e = chain.get(i);
            anchor = downLevelOf(solveOne((int) e[0], (int) e[1], (int) e[2], anchor));
        }
        return CELLS.get(key(cx, cz));
    }

    /** 0069 B′：填充面——**区块 priority-flood（Barnes）**，纯地形函数，与求解顺序无关。
     *  ①快速路径：沿纯 D8 能走到海 = 自由排水（水位=自身高度），不触发区块泛洪（性能关键）；
     *  ②进坑才解所在区块：从"区块边界 + 所有 h<SEA 的格"按水位递增向内泛洪，
     *    填充面天然满足"同盆同水位"，且只由地形决定；halo 吸收跨块湖盆。 */
    static final int TILE = 32, HALO = 16, HALO_MAX = 128;   // 0069 A：截断时 halo 加倍，上限 128 兜底

    static double fillLevel(int cx, int cz) {
        long k0 = key(cx, cz);
        Double v = FILL.get(k0);
        if (v != null) return v;
        double h0 = height(cx, cz);
        if (h0 < SEA) { FILL.put(k0, SEA); return SEA; }
        int x = cx, z = cz;
        for (int s = 0; s < CHAIN_MAX; s++) {
            double hh = height(x, z);
            if (hh < SEA) { FILL.put(k0, h0); return h0; }
            int d = d8(x, z, hh);
            if (d < 0) break;                        // 进坑 → 解区块
            x += NEIGHBORS[d][0];
            z += NEIGHBORS[d][1];
            if (x == cx && z == cz) break;
        }
        int tx = Math.floorDiv(cx, TILE), tz = Math.floorDiv(cz, TILE);
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        if (!TILES.containsKey(tk)) computeTile(tx, tz);
        Double f = FILL.get(k0);
        return f == null ? h0 : f;
    }

    /** 0069 A：区块求解——**截断检测 + 加倍重算**。
     *  泛洪后若发现"水下格碰到最外圈"，说明有湖盆被区域边界截断（真实溢流鞍点在外面），
     *  结果不可信 → halo 加倍重算，直到盆完整落在内部（或到上限 128 兜底）。
     *  绝大多数区块一次通过（湖盆远小于 halo），成本只有几十次比较。 */
    static synchronized void computeTile(int tx, int tz) {
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        if (TILES.containsKey(tk)) return;
        int halo = HALO;
        while (true) {
            boolean truncated = floodTile(tx, tz, halo);
            if (!truncated || halo >= HALO_MAX) break;
            halo *= 2;
        }
        TILES.put(tk, 1.0);
    }

    /** 按给定 halo 泛洪本区块；返回 true = 有水下格碰到外圈（被截断，需扩大重算）。 */
    static boolean floodTile(int tx, int tz, int halo) {
        int x0 = tx * TILE - halo, x1 = (tx + 1) * TILE + halo;
        int z0 = tz * TILE - halo, z1 = (tz + 1) * TILE + halo;
        var pq = new java.util.PriorityQueue<double[]>((a, b) -> Double.compare(a[2], b[2]));
        var fill = new java.util.HashMap<Long, Double>();
        var done = new java.util.HashSet<Long>();
        for (int z = z0; z < z1; z++) {
            for (int x = x0; x < x1; x++) {
                double h = height(x, z);
                boolean edge = x == x0 || x == x1 - 1 || z == z0 || z == z1 - 1;
                if (!edge && h >= SEA) continue;
                long k = key(x, z);
                if (done.add(k)) { fill.put(k, h); pq.add(new double[]{x, z, h}); }
            }
        }
        while (!pq.isEmpty()) {
            double[] e = pq.poll();
            int x = (int) e[0], z = (int) e[1];
            double lv = e[2];
            if (lv > fill.getOrDefault(key(x, z), Double.MAX_VALUE) + 1e-12) continue;
            for (int d = 0; d < 8; d++) {
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                if (nx < x0 || nx >= x1 || nz < z0 || nz >= z1) continue;
                long nk = key(nx, nz);
                if (!done.add(nk)) continue;
                double nl = Math.max(lv, height(nx, nz));
                fill.put(nk, nl);
                pq.add(new double[]{nx, nz, nl});
            }
        }
        // 只写本区块的格（halo 的值由各自区块负责——保证"每格只由自己的区块决定"）
        for (int z = tz * TILE; z < (tz + 1) * TILE; z++) {
            for (int x = tx * TILE; x < (tx + 1) * TILE; x++) {
                Double f = fill.get(key(x, z));
                FILL.put(key(x, z), f == null ? height(x, z) : f);
            }
        }
        // 截断检测：外圈若有水下格（填充面高于地形）→ 湖盆越过了区域边界
        for (int z = z0; z < z1; z++) {
            for (int x = x0; x < x1; x++) {
                boolean edge = x == x0 || x == x1 - 1 || z == z0 || z == z1 - 1;
                if (!edge) continue;
                Double f = fill.get(key(x, z));
                if (f != null && f > height(x, z) + 1e-9) return true;
            }
        }
        return false;
    }

    /** 0069：单格求解（下游水位已知）——q/river/wash/level/outlet 一次算完并入库。 */
    private static HCell solveOne(int cx, int cz, int dir, double downLevel) {
        double h = height(cx, cz);
        double q = flow(cx, cz);
        // 0061h：降水感知门槛——干旱格需更大流量才成常流河（蒸发吃水；治门槛下调后干河床泛滥）
        double pHere = precip(cx, cz);
        double need = STREAM_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - pHere) / 0.30;
        // 0063c：山上河治——原始地形远高于平滑面时不成河
        double rawH = MacroTerrain.heightMacro(cellCenter(cx), cellCenter(cz));
        boolean peak = rawH > h + MTN_SUPPRESS;
        boolean river = q >= need && !peak;
        // 0064 干河床：干旱亚门槛（q 够几何刻床但不够常流）
        boolean wash = !river && !peak && dir >= 0 && q >= WASH_Q && pHere < WASH_ARID;
        double level = Double.NaN;
        if (river) {
            if (!Double.isFinite(downLevel)) downLevel = h;   // 0066：互递归闩的 +∞ 不并入
            level = Math.min(h, downLevel + MAX_DROP);
            // 0063f 下切：Q 大的河格把水网面往下拉（√Q 比例）
            double incision = INCISE_PER_Q * Math.sqrt(Math.max(0, q));
            level = Math.max(SEA, level - incision);
            // 0063g 汇口顶托：水位不得低于受水水面
            level = Math.max(level, downLevel);
        }
        // 0063h：湖岸受水格（湖面高于本格的邻湖）打 outlet 标
        boolean outlet = false;
        for (int u = 0; u < 8 && !outlet; u++) {
            HCell nb = CELLS.get(key(cx + NEIGHBORS[u][0], cz + NEIGHBORS[u][1]));
            if (nb != null && nb.lake && !nb.dryLake && nb.level > h) outlet = true;
        }
        return store(new HCell(dir, q, level, river, false, false, outlet, wash), cx, cz);
    }

    /** 0069：一格作为"下游"时贡献的水位（湖=湖面，海=SEA，其余=自身水位）。 */
    private static double downLevelOf(HCell c) {
        return c.lake ? c.level : (c.dir == -1 ? SEA : c.level);
    }

    /** D8 主选：最陡下降，哈希平局，无下降 -1。 */
    static int d8(int cx, int cz, double h) {
        int dir = -1;
        double best = 1e-9;
        double tbA = 0;
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double drop = (h - height(nx, nz)) / (d % 2 == 0 ? 1 : Math.sqrt(2));
            if (drop > best) { best = drop; dir = d; tbA = tieBreak(nx, nz); }
            else if (dir >= 0 && drop > 0 && Math.abs(drop - best) < 1e-9) {
                double tb = tieBreak(nx, nz);
                if (tb > tbA) { dir = d; best = drop; tbA = tb; }
            }
        }
        return dir;
    }

    static double tieBreak(int x, int z) {
        return hash01(seed() ^ 0x61EL, x, z);
    }


    /** 0063h：湖出流格的泄流量（自描述纯函数，flow() 特判入口）——同水位湖连通 BFS：
     *  湖面降水 Σp·AREA_UNIT + 边界入流 Σflow(邻陆格 whose 流向指入湖)。 */
    static double lakeDischarge(int ox, int oz) {
        HCell o = CELLS.get(key(ox, oz));
        if (o == null) return precip(ox, oz) * AREA_UNIT;
        // 0063m 重入门：两湖两格互喂（A 溢 X→X 流入 B；B 溢 Y→Y 流入 A）时
        // flow↔lakeDischarge 互拉无限递归（w2Check StackOverflow 实证）——按水位
        // 线程本地去重，重入返回本格降水份（截断一层嵌套；跨序取值差异入 D9 口径）
        if (!DISCHARGING.get().add(o.level)) return precip(ox, oz) * AREA_UNIT;
        try {
        double lvl = o.level;
        var seen = new java.util.HashSet<Long>();
        var que = new ArrayDeque<Long>();
        que.add(rawKey(ox, oz));   // 0080f：队列/去重用可反解的未混合键
        seen.add(rawKey(ox, oz));
        double q = 0;
        while (!que.isEmpty()) {
            long k = que.poll();
            int x = (int) k, z = (int) (k >> 32);
            q += precip(x, z) * AREA_UNIT;
            for (int d = 0; d < 8; d++) {
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                long nk = rawKey(nx, nz);
                if (seen.contains(nk)) continue;
                HCell c = CELLS.get(key(nx, nz));
                if (c != null && c.lake && !c.dryLake && c.level == lvl) {
                    seen.add(nk);
                    que.add(nk);
                } else if (height(nx, nz) >= SEA && flowsInto(nx, nz, x, z)) {
                    q += flow(nx, nz);   // 边界入流（含上游穿流湖的出流格——其存储 dir 指入本湖）
                }
            }
            if (seen.size() > LAKE_CELL_CAP * 4) break;
        }
        return q;
        } finally {
            DISCHARGING.get().remove(o.level);
        }
    }

    /** 0063m：lakeDischarge 重入门（水位键）。 */
    private static final ThreadLocal<java.util.HashSet<Double>> DISCHARGING =
        ThreadLocal.withInitial(java.util.HashSet::new);

    /** 流量（记忆化迭代 DFS）：Q(c) = P(c)·衰减 + Σ Q(上游)·衰减。
     *  0063h 穿流湖：邻接「水位高于本格高程」的湿湖 → 并入该湖泄流量（湖=河的一段；
     *  溢流物理：湖面高过岸侧低邻格即补给之；同水位去重）。 */
    static double flow(int cx, int cz) {
        long root = key(cx, cz);
        Double cached = Q.get(root);
        if (cached != null) return cached;
        Deque<long[]> stack = new ArrayDeque<>();
        Map<Long, Boolean> onStack = new HashMap<>();
        stack.push(new long[]{cx, cz, 0});
        while (!stack.isEmpty()) {
            long[] e = stack.pop();
            int x = (int) e[0], z = (int) e[1];
            long k = key(x, z);
            if (e[2] == 1) {   // 合并：只吸收真正流向本格的邻格流量（初版漏方向检查→Q 指数爆炸，D5 实证 qMax=3e15）
                double p = precip(x, z) * AREA_UNIT;   // 面积归一：Q 保持 256 格降水单位语义
                double decay = 1 - EVAP_MAX * Math.max(0, Math.min(1, (0.4 - p) / 0.4));
                double q = p * decay;
                for (int d = 0; d < 8; d++) {
                    int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                    Double uq = Q.get(key(ux, uz));
                    if (uq != null && flowsInto(ux, uz, x, z)) q += uq * decay;
                }
                // 0063h 穿流湖：邻接湿湖且湖面高于本格 → 湖在这里溢流补给。
                // 0063m 只并「淹没本格的最高水位湖」（主导池）：曾按水位去重逐湖累加——
                // 两湖同溢一格时水量重复计，且经 lakeDischarge↔flow 互拉成无限递归
                // （w2Check StackOverflow 实证；两湖中更高者才是真正淹没本格的池面）
                double hX = height(x, z);
                double bestLvl = Double.NaN;
                int bestU = -1;
                for (int d = 0; d < 8; d++) {
                    HCell nb = CELLS.get(key(x + NEIGHBORS[d][0], z + NEIGHBORS[d][1]));
                    if (nb != null && nb.lake && !nb.dryLake && nb.level > hX
                        && (Double.isNaN(bestLvl) || nb.level > bestLvl)) {
                        bestLvl = nb.level;
                        bestU = d;
                    }
                }
                if (bestU >= 0) {
                    // 守卫：本格流向不得指回该湖（伪受水格——其最陡下降指回湖盆深处，
                    // 补给它=泄流自吞，flow()↔lakeDischarge() 无限互调）
                    int dSelf = d8(x, z, hX);
                    HCell tgt = dSelf >= 0
                        ? CELLS.get(key(x + NEIGHBORS[dSelf][0], z + NEIGHBORS[dSelf][1])) : null;
                    if (!(tgt != null && tgt.lake && Math.abs(tgt.level - bestLvl) < 0.01)) {
                        q += lakeDischarge(x + NEIGHBORS[bestU][0], z + NEIGHBORS[bestU][1]);
                    }
                }
                Q.put(k, q);
                onStack.remove(k);
                continue;
            }
            if (onStack.containsKey(k) || Q.containsKey(k)) continue;
            onStack.put(k, true);
            stack.push(new long[]{x, z, 1});
            for (int d = 0; d < 8; d++) {
                int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                if (Q.containsKey(key(ux, uz)) || onStack.containsKey(key(ux, uz))) continue;
                if (upstreamOf(ux, uz, x, z)) stack.push(new long[]{ux, uz, 0});
            }
        }
        Double q = Q.get(root);
        return q == null ? precip(cx, cz) : q;
    }

    /** (ux,uz) 是否经 D8 流向 (x,z)（其自身流量未解时才展开——已解格由合并阶段吸收）。 */
    static boolean upstreamOf(int ux, int uz, int x, int z) {
        if (Q.containsKey(key(ux, uz))) return false;
        return flowsInto(ux, uz, x, z);
    }

    /** (ux,uz) 的流向指向 (x,z)？（0063h：已解格读存储 dir——穿流湖出流格的注入靠它；
     *  未解格按 D8 原始最陡下降，与 solve() 同源） */
    static boolean flowsInto(int ux, int uz, int x, int z) {
        double h = height(ux, uz);
        if (h < SEA) return false;
        HCell c = CELLS.get(key(ux, uz));
        int d = c != null ? c.dir : d8(ux, uz, h);
        return d >= 0 && ux + NEIGHBORS[d][0] == x && uz + NEIGHBORS[d][1] == z;
    }

    /** 粗格高程：平滑面 + 峰保留（0063c：max(平滑, 原始-PEAK_KEEP)——平滑面曾把 400 格山峰
     *  铲到 200 → D8 不知道是山 → 河骑山脊。峰保留让 D8 看到真山峰，同时谷地仍由平滑面提供）。 */
    static double height(int cx, int cz) {
        long k = key(cx, cz);
        double[] cached = CELLHP.get(k);
        if (cached != null) return cached[0];
        double sm = MacroClimate.smoothedHeight(cellCenter(cx), cellCenter(cz));
        double raw = MacroTerrain.heightMacro(cellCenter(cx), cellCenter(cz));
        // 0063d：只保留真山峰（raw > PEAK_FLOOR）——低丘保留平滑面（谷地连通→河长保持），
        // 高山峰保留原始（治山上河）。全量峰保留曾把谷地也变粗糙→河碎短。
        double r = raw > PEAK_FLOOR ? Math.max(sm, raw - PEAK_KEEP) : sm;
        if (CELLHP.size() > CACHE_MAX) CELLHP.clear();
        CELLHP.put(k, new double[]{r});
        return r;
    }
    static final double PEAK_KEEP = 40.0;
    static final double PEAK_FLOOR = 140.0;   // 0063d：只保留 >180 格的山峰（低丘走平滑面）

    static double precip(int cx, int cz) {
        return MacroClimate.precipitation(cellCenter(cx), cellCenter(cz));
    }

    static HCell store(HCell c, int cx, int cz) {
        CELLS.putIfAbsent(key(cx, cz), c);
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
}
