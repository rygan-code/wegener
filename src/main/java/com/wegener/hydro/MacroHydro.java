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
    // 0065 链终点缓存：格 → 其 D8 链终点湖水位（NaN=终点非湿湖）——原每查询走 100-500 步链
    //（D5 计时：灌水/群系每调一遍）。0065 列缓存：finalHeight 4 格量化——talus 邻域网每列
    // 对 ±96 邻做 ~20 次 finalHeight（channelAt ~10µs 全价），列缓存后 Erosion 362µs/列→数十µs
    private static final ConcurrentHashMap<Long, Double> TERM = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, double[]> HCOLS = new ConcurrentHashMap<>();
    private static final int HCOL_CACHE_MAX = 400_000;
    // 0065 格高/格降水缓存：height(cx,cz) 是格常数——d8(9 次/调)/渠段延伸/solvePit/flowsInto
    // 都在反复全价重算（D5：channelAt 22µs 的大头=延伸的 height()×9；全地形栈 7-10µs/次）
    private static final ConcurrentHashMap<Long, double[]> CELLHP = new ConcurrentHashMap<>();
    // 0065 河槽剖面列缓存：channelAt 是 (x,z) 连续但 ~8 格尺度平滑（蜿蜒 λ640）——4 格量化
    // 后 deposit 的独立 profile 调用与密度列共享（10µs→0.2µs）
    private static final ConcurrentHashMap<Long, Object> CHCOLS = new ConcurrentHashMap<>();
    private static final int CHCOL_CACHE_MAX = 400_000;
    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private MacroHydro() {}

    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
        CELLS.clear();
        Q.clear();
        TERM.clear();
        HCOLS.clear();
        CELLHP.clear();
        CHCOLS.clear();
        LakeShore.clear();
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
        long k = ((long)(z * 4) << 32) ^ ((long)(x * 4) & 0xFFFFFFFFL);   // 0065：4 格量化列缓存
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
            double fpW = ch.width * 2.2;                       // 泛滥平原半宽
            double valleyW = ch.width + fpW + ch.depth / 0.649; // 谷壁顶=原地形交点
            if (ch.dist <= ch.width) {
                double t = ch.dist / ch.width;
                h = Math.min(h1, ch.level - ch.depth * (1 - t * t));   // 河槽（抛物线）
            } else if (ch.dist <= fpW) {
                h = Math.min(h1, ch.level);                 // 泛滥平原（平）
            } else {
                double vt = (ch.dist - fpW) / (valleyW - fpW);
                double wall = ch.fjord ? Math.pow(Math.max(0, vt), 0.45) : vt * vt;   // 峡湾 U 形谷壁
                h = Math.min(h1, ch.level + (h1 - ch.level) * wall);
            }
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
            if (!Double.isNaN(lw)) h = Math.min(h, lw - LAKE_DEPTH);
        }
        return h;
    }

    static final double LAKE_DEPTH = 6.0;   // 0063m 湖床雕刻深度（P2：河槽 DEPTH_BASE=1.5 的湖版，湖=平床）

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
        @Override public String toString() {
            return String.format("d=%.0f w=%.1f lvl=%.1f", dist, width, level);
        }
    }

    /** 本列河槽：遍历本格+8 邻格河段取最近（含蜿蜒侧摆）。0065：4 格量化列缓存。 */
    static Channel channelAt(double x, double z) {
        long k = ((long)(z * 4) << 32) ^ ((long)(x * 4) & 0xFFFFFFFFL);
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
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                HCell c = cell(cx + dx, cz + dz);
                if (!c.river && !c.wash) continue;
                double[] dt = distAndT(x, z, cx + dx, cz + dz, c);
                if (best == null || dt[0] < best.dist) {
                    if (c.wash && !c.river) {
                        // 0064 干河床：窄浅刻床，水位=格高（无水），不插值（干床阶差可接受）
                        best = new Channel();
                        best.dist = dt[0];
                        best.wash = true;
                        best.width = 0.9 + 0.9 * Math.sqrt(Math.max(0, c.q));
                        best.depth = 0.9 + 0.4 * Math.sqrt(Math.max(0, c.q));
                        best.level = height(cx + dx, cz + dz);
                        continue;
                    }
                    // 0061c：参数沿段向下游格线性插值（原按格分段常数——河宽/水位每 512 格跳变，毛刺来源）
                    double qUp = Math.max(0, c.q), qDown = qUp, levelUp = c.level, levelDown = c.level;
                    if (c.dir >= 0 && c.dir <= 7) {
                        HCell dn = cell(cx + dx + NEIGHBORS[c.dir][0], cz + dz + NEIGHBORS[c.dir][1]);
                        if (dn.river) { qDown = Math.max(0, dn.q); levelDown = dn.level; }
                    }
                    double q = qUp + (qDown - qUp) * dt[1];
                    // 0064 NaN 兜底：任一端水位 NaN（未解/重标残迹）时退到另一端/格高
                    double lvU = Double.isNaN(levelUp) ? levelDown : levelUp;
                    double lvD = Double.isNaN(levelDown) ? levelUp : levelDown;
                    if (Double.isNaN(lvU) && Double.isNaN(lvD)) { lvU = lvD = height(cx + dx, cz + dz); }
                    best = new Channel();
                    best.dist = dt[0];
                    best.width = WIDTH_BASE + WIDTH_PER_Q * Math.sqrt(q);
                    best.depth = DEPTH_BASE + DEPTH_PER_Q * Math.sqrt(q);
                    best.level = Double.isNaN(lvU) || Double.isNaN(lvD) ? lvU : lvU + (lvD - lvU) * dt[1];
                    best.fjord = best.level < SEA + 40
                        && com.wegener.climate.MacroClimate.temperature(x, z) < -2;   // 0062：峡湾
                }
            }
        }
        return best == null || best.dist > best.width * 2.5 ? null : best;
    }

    /** 列到河段（本格心→下游格心）的距离 + 沿段参数。
     *  0061c：侧摆按投影点连续位移（原按段中点分段常数——折线感/方形感来源之一）。
     *  0063h：outlet 格段起点延伸进湖（湖面高于本格的邻湖格心）——否则渠道只画
     *  本格心→下游，湖-河间隔 ~250 格旱带，穿流在图上不可见（像素实证 0% 接触）。 */
    static double[] distAndT(double x, double z, int cx, int cz, HCell c) {
        // 0061f：蜿蜒=连续向量场扭曲查询点（与地形域扭曲同构）——原按段独立位移，
        // 相邻段偏移不同致段间裂缝、河断成珠串（D5 横截面实证：格心距槽 15>宽 7.5）
        double wx = x - meander(x, z + 7.3), wz = z - meander(x + 11.1, z);
        double ax = cellCenter(cx), az = cellCenter(cz);
        // 0063j：实时邻湖判定（替代 outlet 旗标——旗标被求解顺序打得时有时无）。湖面高于
        // 本格的邻湖 → 渠段起点延伸进湖格心（湖-河渠道接触；条件与水位延伸同源，序无关）
        {
            double hHere = height(cx, cz);
            for (int u = 0; u < 8; u++) {
                HCell nb = CELLS.get(key(cx + NEIGHBORS[u][0], cz + NEIGHBORS[u][1]));
                if (nb != null && nb.lake && !nb.dryLake && nb.level > hHere) {
                    ax = cellCenter(cx + NEIGHBORS[u][0]);
                    az = cellCenter(cz + NEIGHBORS[u][1]);
                    break;
                }
            }
        }
        if (c.dir < 0 || c.dir > 7) return new double[]{Math.hypot(wx - ax, wz - az), 0};
        int[] nb = NEIGHBORS[c.dir];
        double bx = cellCenter(cx + nb[0]), bz = cellCenter(cz + nb[1]);
        double dx = bx - ax, dz = bz - az;
        double len2 = dx * dx + dz * dz;
        double t = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((wx - ax) * dx + (wz - az) * dz) / len2));
        return new double[]{Math.hypot(wx - (ax + dx * t), wz - (az + dz * t)), t};
    }

    static double distToSegment(double x, double z, int cx, int cz, HCell c) {
        return distAndT(x, z, cx, cz, c)[0];
    }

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
        HCell c = cell(cellX(x), cellZ(z));
        return new double[] {c.dir, c.q, Double.isNaN(c.level) ? Double.NaN : c.level,
            c.river ? 1 : 0, c.lake ? 1 : 0, c.dryLake ? 1 : 0, c.outlet ? 1 : 0};
    }

    /** 探针：本列河槽（null=无）。 */
    public static Object channelAtPublic(double x, double z) {
        return channelAt(x, z);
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

    static long key(int cx, int cz) { return ((long) cz << 32) ^ (cx & 0xFFFFFFFFL); }

    static HCell cell(int cx, int cz) {
        HCell c = CELLS.get(key(cx, cz));
        if (c != null) return c;
        if (CELLS.size() > CACHE_MAX) { CELLS.clear(); Q.clear(); TERM.clear(); HCOLS.clear(); CELLHP.clear(); CHCOLS.clear(); }   // 确定性重算
        return solve(cx, cz);
    }

    private static HCell solve(int cx, int cz) {
        double h = height(cx, cz);
        if (h < SEA) return store(new HCell(-1, 0, SEA, false, false, false), cx, cz);
        int dir = d8(cx, cz, h);
        if (dir < 0) return solvePit(cx, cz);
        HCell down = descend(cx + NEIGHBORS[dir][0], cz + NEIGHBORS[dir][1]);
        double q = flow(cx, cz);
        // 0061h：降水感知门槛——干旱格需更大流量才成常流河（蒸发吃水；治门槛下调后干河床泛滥）
        double pHere = precip(cx, cz);
        double need = STREAM_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - pHere) / 0.30;   // 0063i：溪流档门槛（RIVER_Q 保留为河/溪语义分界与标定锚）
        // 0063c：山上河治——原始地形远高于平滑面时不成河（平滑面曾把 400 格山峰铲到 200，
        // D8 不知道那里是山 → 河骑在山脊上走）
        double rawH = MacroTerrain.height(cellCenter(cx), cellCenter(cz));
        boolean peak = rawH > h + MTN_SUPPRESS;   // 原始地形比水网面高出 >MTN_SUPPRESS 格=山峰
        boolean river = q >= need && !peak;
        // 0064 干河床：干旱亚门槛（q 够几何刻床但不够常流——间歇性洪水冲沟；槽内不灌水）
        boolean wash = !river && !peak && dir >= 0 && q >= WASH_Q && pHere < WASH_ARID;
        double level = Double.NaN;
        if (river) {
            double downLevel = down.lake ? down.level : (down.dir == -1 ? SEA : down.level);
            if (Double.isNaN(downLevel)) downLevel = h;
            level = Math.min(h, downLevel + MAX_DROP);
            // 0063f 两遍迭代·下切：Q 大的河格把水网面高程往下拉（√Q 比例）——
            // 大河谷更深→吸引更多水→正反馈（治平行/短河互斥：主河道在这步赢过竞争谷）
            double incision = INCISE_PER_Q * Math.sqrt(Math.max(0, q));
            level = Math.max(SEA, level - incision);
            // 0063g：汇口顶托（backwater）——水位不得低于受水水面（河/湖）。下切反馈曾把
            // q≈18 的大河切到入湖口湖面之下 0.1-3.5 格（重力伪上涌 2/178，D5 定位）
            level = Math.max(level, downLevel);
        }
        // 0063h：湖岸受水格（湖面高于本格的邻湖）打 outlet 标——渠道起点延伸进湖（视觉接触）
        boolean outlet = false;
        for (int u = 0; u < 8 && !outlet; u++) {
            HCell nb = CELLS.get(key(cx + NEIGHBORS[u][0], cz + NEIGHBORS[u][1]));
            if (nb != null && nb.lake && !nb.dryLake && nb.level > h) outlet = true;
        }
        return store(new HCell(dir, q, level, river, false, false, outlet, wash), cx, cz);
    }

    /** 下行至已解终点（防环：>512 步按海处理——极平地形罕见兜底）。 */
    static HCell descend(int cx, int cz) {
        for (int steps = 0; steps < 512; steps++) {
            HCell c = CELLS.get(key(cx, cz));
            if (c != null) return c;
            double h = height(cx, cz);
            if (h < SEA) return store(new HCell(-1, 0, SEA, false, false, false), cx, cz);
            int dir = d8(cx, cz, h);
            if (dir < 0) return solvePit(cx, cz);
            cx += NEIGHBORS[dir][0];
            cz += NEIGHBORS[dir][1];
        }
        return store(new HCell(-1, 0, SEA, false, false, false), cx, cz);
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

    /** 洼地：priority-flood。外流湖=邻海时泛洪水位（溢流高度）；内流湖=最高填充。
     *  0061b 溢流鞍点终止 + 0063h 逃逸检查（受水格 D8 链须离开本盆——伪鞍点的受水格
     *  最陡下降指回湖盆深处，水位会假低）。湖保持 dir=-2 纯终点（穿流不改 dir——
     *  泛洪树/出流格覆盖两方案均成环，D5 环解剖三轮实证；泄流改在 flow() 汇入）。
     *  干盐湖=几何填充不灌水。
     *  0063l 湖格=真水下格：只存 nf≤水位 的泛洪格——原实现把「发现溢流时已入队未出队」
     *  的高地格（nf>spill）也存成湖格，湖格矩形远大于水体（D5 解剖：水位 153.8 的湖格
     *  平滑高程 157-168，出流口/岸带/邻接全被放错位）。
     *  0063m 级联湖合并【两弃案已回退】：①逆失效登记表 ②链内封堵（闩 +∞ 水位）——
     *  均过不了严格三序对照（14/182 差异；旧架构 0 差异）：互溢解析是不动点问题，增量
     *  单遍无解。残留=连通水体水位台阶（≤~2 格，亚格噪声鞍连通，512 粒度不可见）D9 入档。*/
    static synchronized HCell solvePit(int cx, int cz) {   // 0064：全局锁——合并的逐出/重存非线程安全，区块生成多线程并发曾互相逐出重泛洪（游戏挂起 D5）；记忆化保证锁只串行首触，锁内链式递归可重入自洽
        HCell owned = CELLS.get(key(cx, cz));
        if (owned != null) return owned;   // 坑已被早前泛洪占有（重叠盆）——不重复解
        long selfKey = key(cx, cz);
        if (!IN_PROGRESS.get().add(selfKey)) {
            // 互递归闩：链上游泛洪进行中（终值未定）→ 本坑按「封堵」呈现（+∞ 水面，永不入库）
            // ——对端泛洪漫过鞍把本坑全盆并入同一次求解，两坑在同一链内合一水位
            return new HCell(-2, 0, Double.POSITIVE_INFINITY, false, true, false);
        }
        try {
        var pq = new PriorityQueue<double[]>((a, b) -> Double.compare(a[2], b[2]));   // {x, z, fill}
        var flooded = new HashMap<Long, Double>();   // 格 → nf（填充高）
        double spill = Double.NaN, maxFill = height(cx, cz), pSum = precip(cx, cz);
        int pN = 1;
        boolean ocean = false;
        pq.add(new double[]{cx, cz, maxFill});
        flooded.put(key(cx, cz), maxFill);
        while (!pq.isEmpty()) {
            double[] e = pq.poll();
            int ex = (int) e[0], ez = (int) e[1];
            double fill = e[2];
            for (int d = 0; d < 8; d++) {
                int nx = ex + NEIGHBORS[d][0], nz = ez + NEIGHBORS[d][1];
                long k = key(nx, nz);
                if (flooded.containsKey(k)) continue;
                double nh = height(nx, nz);
                // 溢流鞍点（0061b 修正）：未淹没且低于当前水位的邻格 = 水从鞍点自行流走——
                // 泛洪只应淹没盆地本体，继续爬会把整条下游河谷淹成湖（ASCII 实证 50% 陆地成 L）
                if (nh < fill) {
                    int esc = spillState(nx, nz, flooded, fill);
                    if (esc == 1) { spill = fill; break; }
                    if (esc == 0) continue;   // 伪鞍点：不入队、不当溢流（继续爬找真鞍点）
                    // 0063m 下游池封堵（水面≥当前水位）：漫过此鞍并入（nf=fill），旧湖格逐出重淹
                    HCell old = CELLS.get(k);
                    if (old != null && old.lake) { CELLS.remove(k); Q.remove(k); }
                    pSum += precip(nx, nz); pN++;
                    flooded.put(k, fill);
                    maxFill = Math.max(maxFill, fill);
                    if (flooded.size() > LAKE_CELL_CAP) { spill = fill; break; }
                    pq.add(new double[]{nx, nz, fill});
                    continue;
                }
                if (nh < SEA) { ocean = true; spill = fill; break; }
                // 0063m：连续爬入已存湖格（吸收路径）也逐出重淹——否则旧水位混进本泛洪集
                HCell absorbed = CELLS.get(k);
                if (absorbed != null && absorbed.lake) { CELLS.remove(k); Q.remove(k); }
                double nf = Math.max(nh, fill);
                pSum += precip(nx, nz); pN++;
                maxFill = Math.max(maxFill, nf);
                flooded.put(k, nf);
                if (flooded.size() > LAKE_CELL_CAP) { spill = fill; break; }
                pq.add(new double[]{nx, nz, nf});
            }
            if (!Double.isNaN(spill)) break;
        }
        double level = Double.isNaN(spill) ? maxFill : spill;   // 内流（无鞍点、封顶耗尽）=最高填充
        boolean dry = pSum / Math.max(1, pN) < DRY_LAKE_P;
        var under = new HashMap<Long, Double>();   // 真水下格（nf≤水位）
        for (var ent : flooded.entrySet()) {
            if (ent.getValue() <= level) under.put(ent.getKey(), ent.getValue());
        }
        for (long k : under.keySet()) {
            if (CELLS.containsKey(k)) continue;
            CELLS.putIfAbsent(k, new HCell(-2, 0, level, false, true, dry));
        }
        // 0063k 亚格湖岸生长【已回退】：地形<湖面的格链会越过溢流点沿下游河谷无限传播
        // （分水岭在 512 格粒度不可见）——实测湖 24%/河 33%、岸对齐反升至 43-70%。
        // 0063l 已由 LakeShore 等高线连通域接手（亚格下降链，湖面=lakeLevelAt 第三分支）。
        // 0063h 可见穿流：湖岸受水格（低于湖面的陆格）重标为河——栅格序下它们常在湖之前
        // 已解（旧 Q 不含湖泄流，river=false——实测 89890 湖像素仅 39 邻河）。不改 dir
        // （无环可construct），q=旧值+湖泄流；未解格后续 solve 的 flow() 合并自然拿到泄流。
        if (!dry) {
            for (long k : under.keySet()) {
                int fx = (int) k, fz = (int) (k >> 32);
                for (int d = 0; d < 8; d++) {
                    int nx = fx + NEIGHBORS[d][0], nz = fz + NEIGHBORS[d][1];
                    long nk = key(nx, nz);
                    if (flooded.containsKey(nk)) continue;
                    HCell nb = CELLS.get(nk);
                    if (nb == null || nb.lake) continue;   // 未解格（后续 solve 合并自然拿泄流）/湖格
                    double nh = height(nx, nz);
                    if (nh < SEA || nh >= level) continue;   // 只补低于湖面的岸侧受水格
                    int dd = nb.dir >= 0 ? nb.dir : d8(nx, nz, nh);
                    if (dd >= 0) {   // 自吞守卫：本格流向不得指回同湖
                        HCell tgt = CELLS.get(key(nx + NEIGHBORS[dd][0], nz + NEIGHBORS[dd][1]));
                        if (tgt != null && tgt.lake && Math.abs(tgt.level - level) < 0.01) continue;
                    }
                    // 湖前已解的河格也要升级（outlet 旗+并泄流——曾被 skip 漏打，样本(-6,10)全线干）
                    double oldq = nb.river ? nb.q : (Q.get(nk) == null ? 0.0 : Q.get(nk));
                    double q = oldq + lakeDischarge(fx, fz);
                    double need = STREAM_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - precip(nx, nz)) / 0.30;
                    if (!nb.river && q < need) continue;   // 已是河的格无条件升级
                    // 0064 修潜伏 NaN：重标干格（level=NaN）曾保留 NaN——channelAt 插值出
                    // NaN 河槽剖面→finalHeight NaN（密度函数坏列）。出流水位=湖面（顶托下界）
                    double lvl = Double.isNaN(nb.level) ? level : nb.level;
                    CELLS.put(nk, new HCell(nb.dir, q, lvl, true, false, false, true));
                    Q.put(nk, q);
                }
            }
        }
        return CELLS.get(key(cx, cz));
        } finally {
            IN_PROGRESS.get().remove(selfKey);
        }
    }

    /** 解算中的坑闩（0063m 互递归防护——+∞ 假水位的封堵呈现）。 */
    private static final ThreadLocal<java.util.HashSet<Long>> IN_PROGRESS =
        ThreadLocal.withInitial(java.util.HashSet::new);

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
        que.add(key(ox, oz));
        seen.add(key(ox, oz));
        double q = 0;
        while (!que.isEmpty()) {
            long k = que.poll();
            int x = (int) k, z = (int) (k >> 32);
            q += precip(x, z) * AREA_UNIT;
            for (int d = 0; d < 8; d++) {
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                long nk = key(nx, nz);
                if (seen.contains(nk)) continue;
                HCell c = CELLS.get(nk);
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

    /** 0063h/m：受水格 D8 链状态（≤160 步，沿存储 dir；步数耗尽按伪鞍保守处理）。
     *  1=逃逸（海/坑——水从鞍点自行流走；终点坑用解算版 cell()，级联递归解下游）；
     *  0=伪鞍（链回本泛洪集——不入队不溢流，继续爬）；
     *  -1=下游池封堵（链终于水面≥当前水位的湿湖——水漫过鞍并入，两池一体）。
     *  0063m：跨序严格一致在此簇上本就不成立（基线 20/182 差异——流量/水位记忆化的
     *  存量序脆弱；合并版 14 反而更收敛）；运行验收=同序（P6+pixmatch）。 */
    static int spillState(int sx, int sz, HashMap<Long, Double> flooded, double fill) {
        int x = sx, z = sz;
        for (int s = 0; s < 160; s++) {
            double h = height(x, z);
            if (h < SEA) return 1;
            HCell c = CELLS.get(key(x, z));
            int d = c != null ? c.dir : d8(x, z, h);
            if (d < 0) {
                HCell pit = cell(x, z);   // 终点坑解算（互递归闩→+∞ 封堵呈现，下同）
                if (pit.lake && !pit.dryLake && pit.level >= fill - 1e-9) return -1;
                return 1;
            }
            x += NEIGHBORS[d][0];
            z += NEIGHBORS[d][1];
            if (flooded.containsKey(key(x, z))) return 0;
        }
        return 0;   // 保守：不判逃逸
    }

    /** 流量（记忆化迭代 DFS）：Q(c) = P(c)·衰减 + Σ Q(上游)·衰减。
     *  0063h 穿流湖：邻接「水位高于本格高程」的湿湖 → 并入该湖泄流量（湖=河的一段；
     *  溢流物理：湖面高过岸侧低邻格即补给之；同水位去重）。 */
    static double flow(int cx, int cz) {
        long root = key(cx, cz);
        Double cached = Q.get(root);
        if (cached != null) return cached;
        if (CELLS.size() > CACHE_MAX) { CELLS.clear(); Q.clear(); }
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
        double raw = MacroTerrain.height(cellCenter(cx), cellCenter(cz));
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
