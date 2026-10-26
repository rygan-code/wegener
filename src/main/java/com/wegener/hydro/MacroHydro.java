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
    static final double ARID_RIVER_EXTRA = 9.0;
    static final double MTN_SUPPRESS = 30.0;
    static final double INCISE_PER_Q = 0.3;   // 0063f：下切系数（水位随√Q 降低——大河优先切深谷）   // 0063c：原始地形比水网面高出此值=山峰→不成河   // 0061h：干旱格附加门槛（p=0 时需 q≥13——常流河不吃干河床）
    static final double DRY_LAKE_P = 0.10;       // 干盐湖阈值（盆地均值降水）
    static final double EVAP_MAX = 0.04;         // 干旱格沿程蒸发衰减（乘性）
    static final double WIDTH_BASE = 3, WIDTH_PER_Q = 2.2;   // 0061f：1.1→2.2——河更醒目（q=16→宽12；q=50→宽19）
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
        HCell(int dir, double q, double level, boolean river, boolean lake, boolean dryLake) {
            this.dir = dir; this.q = q; this.level = level; this.river = river;
            this.lake = lake; this.dryLake = dryLake;
        }
    }

    private static final ConcurrentHashMap<Long, HCell> CELLS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> Q = new ConcurrentHashMap<>();
    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private MacroHydro() {}

    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
        CELLS.clear();
        Q.clear();
    }

    static long seed() {
        long s = BOUND_SEED.get();
        if (s == Long.MIN_VALUE) throw new IllegalStateException("MacroHydro 种子未绑定"); // P5
        return s;
    }

    // ===== 公开查询 =====

    /** 最终地形高程（密度函数/灌水用）：height₁ 与河谷剖面的最小值。
     *  0062：抛物线最小河槽 → 流量定律河谷（V 谷+泛滥平原）：谷深 ∝√Q（下切），
     *  槽外接泛滥平原平坦带（FP_W∝√Q），再外谷壁 33° 休止角升至原地形。 */
    public static double finalHeight(double x, double z) {
        double h1 = MacroTerrain.height(x, z);
        Channel ch = channelAt(x, z);
        if (ch == null) return h1;
        double fpW = ch.width * 2.2;                       // 泛滥平原半宽
        double valleyW = ch.width + fpW + ch.depth / 0.649; // 谷壁顶=原地形交点
        if (ch.dist <= ch.width) {
            double t = ch.dist / ch.width;
            return Math.min(h1, ch.level - ch.depth * (1 - t * t));   // 河槽（抛物线）
        }
        if (ch.dist <= fpW) {
            return Math.min(h1, ch.level);                 // 泛滥平原（平）
        }
        double vt = (ch.dist - fpW) / (valleyW - fpW);
        double wall = ch.fjord ? Math.pow(Math.max(0, vt), 0.45) : vt * vt;   // 峡湾 U 形谷壁
        return Math.min(h1, ch.level + (h1 - ch.level) * wall);
    }

    /** 水面（河/湖），无水返回 NaN。 */
    public static double waterLevel(double x, double z) {
        double h1 = MacroTerrain.height(x, z);
        HCell c = cell(cellX(x), cellZ(z));
        // 0061e：湖岸终极方案——丢掩码丢搜索半径（9×9 环曾在半径处裁出直线断层，用户实证）。
        // 判据 = 本格 D8 流向链的终点：终于湖（同流域）且 h1<湖面 → 水下。流域内真地形湖，无界连续。
        int cx = cellX(x), cz = cellZ(z);
        HCell t = c;
        for (int steps = 0; steps < 512 && t.dir >= 0; steps++) {
            int d = t.dir;   // 先取方向再前进（曾先前进后取——坐标与链分家，D5）
            cx += NEIGHBORS[d][0];
            cz += NEIGHBORS[d][1];
            t = cell(cx, cz);
        }
        if (t.lake && !t.dryLake && h1 < t.level) return t.level;
        if (c.lake && !c.dryLake && h1 < c.level) return c.level;   // 本格即湖
        Channel ch = channelAt(x, z);
        if (ch == null || ch.dist > ch.width - 1) return Double.NaN;   // 槽内必水（0061h：原用原始 h1 判定——起伏低于床处成干坑=河断续）
        return ch.level;
    }

    /** 河廊归一距离（绿洲带用；2=远离河）。 */
    public static double riverProximity(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch == null ? 2 : Math.min(2, ch.dist / ch.width);
    }

    static final class Channel {
        double dist, width, level, depth;
        boolean fjord;   // 0062：峡湾段（寒带近海 U 谷）
        @Override public String toString() {
            return String.format("d=%.0f w=%.1f lvl=%.1f", dist, width, level);
        }
    }

    /** 本列河槽：遍历本格+8 邻格河段取最近（含蜿蜒侧摆）。 */
    static Channel channelAt(double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
        Channel best = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                HCell c = cell(cx + dx, cz + dz);
                if (!c.river) continue;
                double[] dt = distAndT(x, z, cx + dx, cz + dz, c);
                if (best == null || dt[0] < best.dist) {
                    // 0061c：参数沿段向下游格线性插值（原按格分段常数——河宽/水位每 512 格跳变，毛刺来源）
                    double qUp = Math.max(0, c.q), qDown = qUp, levelUp = c.level, levelDown = c.level;
                    if (c.dir >= 0 && c.dir <= 7) {
                        HCell dn = cell(cx + dx + NEIGHBORS[c.dir][0], cz + dz + NEIGHBORS[c.dir][1]);
                        if (dn.river) { qDown = Math.max(0, dn.q); levelDown = dn.level; }
                    }
                    double q = qUp + (qDown - qUp) * dt[1];
                    best = new Channel();
                    best.dist = dt[0];
                    best.width = WIDTH_BASE + WIDTH_PER_Q * Math.sqrt(q);
                    best.depth = DEPTH_BASE + DEPTH_PER_Q * Math.sqrt(q);
                    best.level = levelUp + (levelDown - levelUp) * dt[1];
                    best.fjord = best.level < SEA + 40
                        && com.wegener.climate.MacroClimate.temperature(x, z) < -2;   // 0062：峡湾
                }
            }
        }
        return best == null || best.dist > best.width * 2.5 ? null : best;
    }

    /** 列到河段（本格心→下游格心）的距离 + 沿段参数。
     *  0061c：侧摆按投影点连续位移（原按段中点分段常数——折线感/方形感来源之一）。 */
    static double[] distAndT(double x, double z, int cx, int cz, HCell c) {
        // 0061f：蜿蜒=连续向量场扭曲查询点（与地形域扭曲同构）——原按段独立位移，
        // 相邻段偏移不同致段间裂缝、河断成珠串（D5 横截面实证：格心距槽 15>宽 7.5）
        double wx = x - meander(x, z + 7.3), wz = z - meander(x + 11.1, z);
        double ax = cellCenter(cx), az = cellCenter(cz);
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
        // 0061g/h：双频蜿蜒——大弯 λ2000±220 + 小弯 λ620±80（幅度两轮加码：单频150仍显直）
        return 220 * valueNoise(seed() ^ 0x61EAL, x, z, 2000)
             + 80 * valueNoise(seed() ^ 0x61EBL, x, z, 620);
    }

    static double cellCenter(int c) { return c * CELL + CELL * 0.5; }
    static int cellX(double x) { return (int) Math.floor(x / CELL); }
    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    /** 探针钩子（W3 门禁/渲染）：所在粗格水文 [dir, q, level, river(1/0), lake, dry]。 */
    public static double[] cellInfo(double x, double z) {
        HCell c = cell(cellX(x), cellZ(z));
        return new double[] {c.dir, c.q, Double.isNaN(c.level) ? Double.NaN : c.level,
            c.river ? 1 : 0, c.lake ? 1 : 0, c.dryLake ? 1 : 0};
    }

    /** 探针：本列河槽（null=无）。 */
    public static Object channelAtPublic(double x, double z) {
        return channelAt(x, z);
    }

    // ===== 求解器 =====

    static final int[][] NEIGHBORS = {
        {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    static long key(int cx, int cz) { return ((long) cz << 32) ^ (cx & 0xFFFFFFFFL); }

    static HCell cell(int cx, int cz) {
        HCell c = CELLS.get(key(cx, cz));
        if (c != null) return c;
        if (CELLS.size() > CACHE_MAX) { CELLS.clear(); Q.clear(); }   // 确定性重算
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
        double need = RIVER_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - pHere) / 0.30;
        // 0063c：山上河治——原始地形远高于平滑面时不成河（平滑面曾把 400 格山峰铲到 200，
        // D8 不知道那里是山 → 河骑在山脊上走）
        double rawH = MacroTerrain.height(cellCenter(cx), cellCenter(cz));
        boolean peak = rawH > h + MTN_SUPPRESS;   // 原始地形比水网面高出 >MTN_SUPPRESS 格=山峰
        boolean river = q >= need && !peak;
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
        return store(new HCell(dir, q, level, river, false, false), cx, cz);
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

    /** 洼地：priority-flood。外流湖=邻海时泛洪水位（溢流高度）；内流湖=最高填充。 */
    static HCell solvePit(int cx, int cz) {
        var pq = new PriorityQueue<double[]>((a, b) -> Double.compare(a[2], b[2]));   // {x, z, fill}
        var flooded = new HashMap<Long, Boolean>();
        double spill = Double.NaN, maxFill = height(cx, cz), pSum = precip(cx, cz);
        int pN = 1;
        boolean ocean = false;
        pq.add(new double[]{cx, cz, maxFill});
        flooded.put(key(cx, cz), true);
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
                if (nh < fill) { spill = fill; break; }
                if (nh < SEA) { ocean = true; spill = fill; break; }
                flooded.put(k, true);
                pSum += precip(nx, nz); pN++;
                double nf = Math.max(nh, fill);
                maxFill = Math.max(maxFill, nf);
                if (flooded.size() > LAKE_CELL_CAP) { spill = fill; break; }
                pq.add(new double[]{nx, nz, nf});
            }
            if (!Double.isNaN(spill)) break;
        }
        double level = Double.isNaN(spill) ? maxFill : spill;   // 内流（无鞍点、封顶耗尽）=最高填充
        boolean dry = pSum / Math.max(1, pN) < DRY_LAKE_P;
        for (long k : flooded.keySet()) {
            if (CELLS.containsKey(k)) continue;
            int lx = (int) k, lz = (int) (k >> 32);
            CELLS.putIfAbsent(k, new HCell(-2, 0, level, false, true, dry));
        }
        return CELLS.get(key(cx, cz));
    }

    /** 流量（记忆化迭代 DFS）：Q(c) = P(c)·衰减 + Σ Q(上游)·衰减。 */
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

    /** (ux,uz) 的 D8 指向 (x,z)？ */
    static boolean flowsInto(int ux, int uz, int x, int z) {
        double h = height(ux, uz);
        if (h < SEA) return false;
        int d = d8(ux, uz, h);
        return d >= 0 && ux + NEIGHBORS[d][0] == x && uz + NEIGHBORS[d][1] == z;
    }

    /** 粗格高程：平滑面 + 峰保留（0063c：max(平滑, 原始-PEAK_KEEP)——平滑面曾把 400 格山峰
     *  铲到 200 → D8 不知道是山 → 河骑山脊。峰保留让 D8 看到真山峰，同时谷地仍由平滑面提供）。 */
    static double height(int cx, int cz) {
        double sm = MacroClimate.smoothedHeight(cellCenter(cx), cellCenter(cz));
        double raw = MacroTerrain.height(cellCenter(cx), cellCenter(cz));
        // 0063d：只保留真山峰（raw > PEAK_FLOOR）——低丘保留平滑面（谷地连通→河长保持），
        // 高山峰保留原始（治山上河）。全量峰保留曾把谷地也变粗糙→河碎短。
        if (raw > PEAK_FLOOR) {
            return Math.max(sm, raw - PEAK_KEEP);
        }
        return sm;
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
