package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0080j 小溪层：粗格（512）河网之下的支流。
 *
 * <p>用户"都只有大江大河，没有小溪，河网只有干流没支流"：粗格河网每 512 格只有一条河道，画不出小溪；
 * 真实湿润区每几百米就有一条一级溪流，逐级汇入干流。这里在有河的格子附近撒溪源，沿<b>最终地形</b>
 * （侵蚀 + A3 解剖之后、刻溪之前的面）最陡下坡逐步追踪，追到河水或湖才保留——所以每条溪都是某条河/湖的支流；
 * 同一条谷里的几条溪自然并到一起，成树状。</p>
 *
 * <p>为什么放在侵蚀层之后：A3 解剖层会把非河道列整体刻低（最深 ~50 格）；溪若在水文层刻，
 * 之后被 A3 刻低的地面会让溪水悬空。放在最后，溪沿着解剖出来的谷走（真实小溪就在这种谷里）。</p>
 *
 * <p>水位：从源头往下逐节点取 min(上一节点水位, 地面 − INSET)——沿程只降不升、不高于地面；
 * 再不低于汇入点的河/湖水位。追踪全在廉价面（见 dirSurf）上做；首次查询时按溪节点的真实地面限切深（Creek.eff）。
 * 入海够长才留；困在封闭小洼里打转、所需切深超过 MAX_CUT、或走满步数还没到水都放弃——每条溪都汇入河/湖/海。</p>
 *
 * <p>纯函数（种子, 格）→ 溪线；按格缓存，换种子清空。</p>
 */
final class Creeks {
    private Creeks() {}

    static final double SEA = 63.0;
    static final int CELL = 512;
    static final double STEP = 24;          // 追踪步长（12→24：追踪成本是冷启动大头）
    static final int MAX_STEPS = 20;        // 最长 480 格（< 1 格 → 查询窗 3×3；0080m 试过 768/5×5：冷启动 +~20 ms/chunk，密度提升主要来自溪流门槛）
    static final int MIN_STEPS = 2;         // 最短 48 格
    static final int OUT_STEPS = MAX_STEPS; // 0080q 湖出流溪最多步数（480 格；试过 240：多数湖接不上任何溪/河/海）
    static final int SEA_MIN_STEPS = 8;     // 直接入海的溪最短 192 格（0112 4→8：用户 4974871473676422092 (1649,10961)"大量平行河流"——海岸坡上一排短溪各自入海成梳状）
    static final int STUCK_N = 5;           // 打转判据：最近 5 步
    static final double STUCK_NET = 2.5;    //           净位移 < 2.5 步长
    static final double GRAD = 24;          // 坡度差分半距（6 时溪会困在细地形的噪声小洼里打转；24 跟大一点尺度的坡）
    static final double INSET = 0.25;       // 水面低于地面（0080t：1→0.25——用户"平原小溪应该和河岸一样高"）
    static final double JOIN_RISE = 1.5;    // 0091 汇入水位最多高出沿程溪床这么多（格）
    static final double MAX_CUT = 12;       // 允许的最大切深（超过=要穿山梁，放弃）
    static final double MAX_CUT_MTN = 32;   // 0086 山地溪允许切深（溪源 140→240 格渐增）：山溪本就下切成峡谷；12 格时高山区的溪遇峰群起伏就整条丢弃（200 格以上有水 0%）
    static final double LOCAL_CUT = 1.5;    // 0080t：3 → 1.5（平原小溪与岸齐平）      // 溪面最多低于（溪节点处的）真实地面这么多（见 Creek.eff）
    static final double FLAT_SLOPE = 0.02;  // 0080m：坡度 ≈ 此值时粗格流向与细坡度各占一半
    static final double MERGE_D = 28;       // 0112 16→28：相邻溪更早并入（同上）；0085 8→16
    static final double P_MIN = 0.2;        // 降水下限（干旱区无常流溪）
    static final double SEEDS_PER_P = 8;    // 每格溪源数 ≈ SEEDS_PER_P · 降水（河网密度目标 ~2 km/km²，地球湿润区 1–3）
    // 0085：2.0/1.0 → 3.0/1.5（水面 6–9 格宽）——用户"河流/小溪的宽度可以再加宽"
    static final double W0 = 2.25, W1 = 2.25; // 半宽 = W0 + W1·√(上游长/W_LREF)（封顶 1）。0080t 用户"水面得差不多 5 格宽"；0107 原按本溪自身长度的比例渐宽
                                              // （48 格的短溪末端也 9 格宽，像大流量）→ 按离源实际距离 + 已汇入支流总长：短溪 ~4.5 格、长溪/汇流后到 9 格
    static final double W_LREF = 800;   // 0123 只剩蜿蜒幅度的参考半宽用（溪宽改由 Discharge 按流量定）
    static final double W_MAX = 3.5;      // 0123 小溪最大半宽（Discharge：q ≤ ~0.5 → ≤ 2.0 + 1.3·0.5^0.4 ≈ 3.0），查询外扩用
    static final double MEANDER_K = 1.2, MEANDER_A0 = 2.0, MEANDER_SLOPE = 0.012;   // 0107 小溪蜿蜒：幅 (A0 + K·半宽)·平地系数，坡 0.012 时减半
    static final double D0 = 1.3, D1 = 0.5; // 深：源头 → 汇口（0085：1.0/0.4 → 1.3/0.5，随宽加深）
    static final double WALL = 1.0;         // 岸坡（45°）
    static final double MARGIN = 2 * W_MAX + MAX_CUT_MTN / WALL + 2;   // 查询包围盒外扩（0086 按山地切深上限）

    /** 一条溪：节点坐标、水位、包围盒。 */
    static final class Creek {
        final double[] xs, zs, lv;
        final double joinLv;      // 汇入的河/湖/海水位（并入别的溪时不用）
        double p = 0.5;           // 0123 源格降水 + 山地产流（流量换算用；build 末尾统一赋值）
        final Creek into;         // 并入的溪（本格先追出的，或 0126 更高优先级邻格的终稿溪），否则 null
        final int intoSeg;        // 并入点所在段与段内参数
        final double intoT;
        int cellX, cellZ, idx;    // 0126 本溪的稳定键（所在单元 + 在该单元数组里的序号）；建格时入表前赋值
        final int intoCellX, intoCellZ, intoIdx;   // 0126 并入目标的稳定键（不按对象身份认——缓存可清空重建）
        final double minX, maxX, minZ, maxZ;
        final double[] sx, sz, sp;   // 0096 切角平滑后的几何（查询用）与各点在原折线上的参数（节点序号 + 段内比例）；0107 含蜿蜒偏移
        final double[] cum;          // 0107 原节点离源头的累计长度
        private volatile double[] tribCum;   // 0107 各节点处汇入的支流上游总长（0126 改为首次查宽时按键收集本格 + 低优先级邻格的支流，存前缀和）
        private volatile double[] eff;
        Creek(double[] xs, double[] zs, double[] lv, double joinLv, Creek into, int intoSeg, double intoT) {
            if (into != null) {   // 0107 并入点落到下游溪蜿蜒后的实际位置（原按其原折线定，蜿蜒后会偏开几格）
                double[] q = into.pointAt(intoSeg + intoT);
                xs[xs.length - 1] = q[0]; zs[zs.length - 1] = q[1];
            }
            this.xs = xs; this.zs = zs; this.lv = lv;
            this.joinLv = joinLv; this.into = into; this.intoSeg = intoSeg; this.intoT = intoT;
            intoCellX = into != null ? into.cellX : 0; intoCellZ = into != null ? into.cellZ : 0; intoIdx = into != null ? into.idx : -1;
            double a = Double.MAX_VALUE, b = -Double.MAX_VALUE, c = Double.MAX_VALUE, d = -Double.MAX_VALUE;
            for (int i = 0; i < xs.length; i++) {
                a = Math.min(a, xs[i]); b = Math.max(b, xs[i]); c = Math.min(c, zs[i]); d = Math.max(d, zs[i]);
            }
            int n = xs.length;
            cum = new double[n];
            for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
            double[][] sm = meander(smooth(xs, zs), lv, cum, xs[0] * 0.0137 + zs[0] * 0.0291);
            sx = sm[0]; sz = sm[1]; sp = sm[2];
            for (int i = 0; i < sx.length; i++) {
                a = Math.min(a, sx[i]); b = Math.max(b, sx[i]); c = Math.min(c, sz[i]); d = Math.max(d, sz[i]);
            }
            minX = a - MARGIN; maxX = b + MARGIN; minZ = c - MARGIN; maxZ = d + MARGIN;
        }

        /** 0107 原折线参数 pp 处的上游长度（离源距离 + 上游已汇入支流的总长）。 */
        double upLen(double pp) {
            int n = cum.length, i = Math.min(n - 2, Math.max(0, (int) pp));
            double L = cum[i] + (cum[i + 1] - cum[i]) * (pp - i);
            int k = (int) Math.floor(pp);
            if (k >= 0) L += tribCum()[Math.min(n - 1, k)];
            return L;
        }

        /**
         * 0126 支流上游长度的前缀和（节点 k 处 = 节点 0..k 汇入的全部支流的 totalUp 之和），首次查宽时求。
         * 支流只可能来自：本格后追出的溪（格内并入只看先追出的），或优先级更低的邻格（跨格只并入更高优先级的）——
         * 按并入目标的稳定键（单元 + 序号）认领。低优先级邻格的建格只依赖更高优先级的格（含本格），不查宽度 → 无环；
         * 支流的 totalUp 再递归到更低一级，深度受 4 级优先级所限。
         */
        double[] tribCum() {
            double[] t = tribCum;
            if (t != null) return t;
            int n = cum.length;
            t = new double[n];
            collectTribs(t, creeksOf(cellX, cellZ));
            int r = rank(cellX, cellZ);
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if ((dx != 0 || dz != 0) && rank(cellX + dx, cellZ + dz) < r
                            && canCellReachBox(cellX + dx, cellZ + dz, minX + MARGIN - MERGE_D, maxX - MARGIN + MERGE_D,
                                               minZ + MARGIN - MERGE_D, maxZ - MARGIN + MERGE_D)) {
                        collectTribs(t, creeksOf(cellX + dx, cellZ + dz));
                    }
                }
            }
            for (int k = 1; k < n; k++) t[k] += t[k - 1];
            tribCum = t;
            return t;
        }

        private void collectTribs(double[] t, Creek[] cs) {
            for (Creek d : cs) {
                if (d.into == null || d.intoIdx != idx || d.intoCellX != cellX || d.intoCellZ != cellZ) continue;
                t[Math.min(t.length - 1, d.intoSeg + (d.intoT > 0.5 ? 1 : 0))] += d.totalUp();
            }
        }

        double halfWidth(double pp) {
            return com.wegener.hydro.Discharge.halfWidth(q(upLen(pp)));
        }

        /** 0123 上游长度 → 流量（Hack 定律，同河流的流量单位与宽深定律）。 */
        double q(double upLen) {
            return com.wegener.hydro.Discharge.fromLength(upLen, p);
        }

        /** 本溪全长 + 汇入它的支流总长（计入下游溪的上游长度）。 */
        double totalUp() {
            double[] t = tribCum();
            return cum[cum.length - 1] + t[t.length - 1];
        }

        /** 0107 原折线参数处的实际（含蜿蜒）位置——支流并入点落在这里。 */
        double[] pointAt(double pp) {
            for (int k = 0; k + 1 < sp.length; k++) {
                if (sp[k + 1] >= pp) {
                    double t = sp[k + 1] - sp[k] < 1e-9 ? 0 : (pp - sp[k]) / (sp[k + 1] - sp[k]);
                    return new double[] {sx[k] + (sx[k + 1] - sx[k]) * t, sz[k] + (sz[k + 1] - sz[k]) * t};
                }
            }
            return new double[] {sx[sx.length - 1], sz[sz.length - 1]};
        }

        /**
         * 0080k 有效水位（逐节点，首次查询时算）：max(廉价面水位, 节点真实地面 − LOCAL_CUT)，再从源头往下取累计最小（只降不升），
         * 且不低于汇入水位（并入别的溪时取那条溪在并入点的有效水位——汇口不留台阶）。
         * 原先按"本列"真实地面逐列限切深：溪面随每列地面跳、同一横断面上也不一样高 → 装饰阶段的跌水坎把 ~27% 的溪水列填成实心。
         * 真实地面只在溪自己的节点上求（溪被查询时，附近地形本就在生成），不在追踪时求（那是冷启动成本大头）。
         */
        double[] eff() {
            double[] e = eff;
            if (e != null) return e;
            int n = xs.length;
            e = new double[n];
            double end = into != null ? into.levelAt(intoSeg, intoT) : joinLv;
            double run = Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                double g = MacroErosion.baseFinal(xs[i], zs[i]);
                run = Math.min(run, Math.max(lv[i], g - LOCAL_CUT));
                e[i] = MacroHydro.seaSnap(Math.max(run, end));
            }
            eff = e;
            return e;
        }

        double levelAt(int seg, double t) {
            double[] e = eff();
            int i = Math.min(seg, e.length - 2);
            return e[i] + (e[i + 1] - e[i]) * t;
        }
    }

    private static final Creek[] NONE = new Creek[0];
    private static final double[][] NONE_SEEDS = new double[0][];
    private static final ConcurrentHashMap<Long, Creek[]> CELLS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, double[][]> SEEDS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, double[]> COLS = new ConcurrentHashMap<>();   // 列结果 {dist, 半宽, 水位, 深}，无溪 dist=+∞
    private static final ConcurrentHashMap<Long, Double> DIRS = new ConcurrentHashMap<>();     // 0132 追踪廉价面 dirSurf 缓存
    private static final int COL_CACHE_MAX = 400_000;
    private static final double EDGE_W_BOUND = 6.0;   // 0132 粗预筛安全半宽上界（实际 W_MAX=3.5）
    private static volatile long seed;

    private static final class CellMemo {
        final long[] ck = new long[64];
        final Creek[][] cv = new Creek[64][];
        final long[] gk = new long[64];
        final double[][][][] gv = new double[64][][][];
        final long[] dk = new long[256];
        final double[] dv = new double[256];
        long lastAtKey = Long.MIN_VALUE;
        double[] lastAt;
        int lastEdCx = Integer.MIN_VALUE, lastEdCz = Integer.MIN_VALUE;
        double lastEdX, lastEdZ, lastEdVal;
        long gen = -1;
    }
    private static final ThreadLocal<CellMemo> CMEMO = ThreadLocal.withInitial(CellMemo::new);
    private static volatile long memoGen = 0;

    private static CellMemo cellMemo() {
        CellMemo m = CMEMO.get();
        if (m.gen != memoGen) {
            java.util.Arrays.fill(m.ck, Long.MIN_VALUE);
            java.util.Arrays.fill(m.cv, null);
            java.util.Arrays.fill(m.gk, Long.MIN_VALUE);
            java.util.Arrays.fill(m.gv, null);
            java.util.Arrays.fill(m.dk, Long.MIN_VALUE);
            m.lastAtKey = Long.MIN_VALUE;
            m.lastAt = null;
            m.lastEdCx = Integer.MIN_VALUE;
            m.gen = memoGen;
        }
        return m;
    }

    static void bindSeed(long s) {
        seed = s;
        RANK = rankPerm(s);   // 0126
        memoGen++;
        CELLS.clear();
        SEEDS.clear();
        GULLIES.clear();   // 0083
        COLS.clear();
        DIRS.clear();
    }

    // ===== 查询 =====

    /** 刻溪后的地面（h = 本列刻溪前的真实地面）。 */
    static double carve(double x, double z, double h) {
        double[] r = at(x, z);
        double d = r[0];
        if (d == Double.MAX_VALUE) return h;
        double w = r[1], lv = r[2], dep = r[3];
        double s;
        if (d <= w) {
            s = Drainage.carveBed(d, w, lv, dep);   // 0130 统一用 Drainage.carveBed（溪槽内水面下至少 1 格）
        } else {
            s = lv + (d - w) * WALL;
            // 0096 天然堤：槽外 LEVEE_W 格内原地面低于溪面（溪水位按节点处地面定，节点之间、侧旁地面更低）→ 垫到溪面 +0.6，
            // 否则游戏里溪水漫出槽缘、高出岸地 1–3 格（实测约一成溪段）。河/湖水域里不垫（汇口不能堵）
            if (d < w + LEVEE_W && h < lv && !inWater(x, z)) return lv + LEVEE_H;
        }
        return Math.min(h, s);
    }

    static final double LEVEE_W = 2.5, LEVEE_H = 0.6;

    /** 溪水面，无溪 NaN（只在溪槽半宽内；0130 对齐 MacroHydro.waterLevel 的被更低河谷刻穿兜底）。 */
    static double water(double x, double z) {
        double[] r = at(x, z);
        if (r[0] >= r[1]) return Double.NaN;
        if (r[2] - MacroErosion.baseFinal(x, z) > r[3] + 3) return Double.NaN;
        return r[2];
    }

    /** 渲染/探针：本格的溪线（每条 {xs, zs}）。 */
    static List<double[][]> polylines(int cx, int cz) {
        List<double[][]> out = new ArrayList<>();
        for (Creek c : creeksOf(cx, cz)) out.add(new double[][]{c.sx, c.sz});
        return out;
    }

    static double[] at(double x, double z) {
        long k = com.wegener.util.HashKeys.of((long) Math.floor(x * 4), (long) Math.floor(z * 4));
        CellMemo m = cellMemo();
        if (k != Long.MIN_VALUE && m.lastAtKey == k) return m.lastAt;
        double[] cached = COLS.get(k);
        if (cached != null) {
            m.lastAtKey = k;
            m.lastAt = cached;
            return cached;
        }
        double[] r = atUncached(x, z);
        if (COLS.size() > COL_CACHE_MAX) COLS.clear();
        COLS.put(k, r);
        m.lastAtKey = k;
        m.lastAt = r;
        return r;
    }

    /**
     * 0083 到最近溪槽边的距离（格），封顶 maxD（没有溪或更远都 = maxD）——谷—岭用。包围盒外扩 maxD 再判，距离场连续
     *（at() 只在溪的包围盒内算，盒外一律"无溪"，谷—岭高度在盒边跳变成直线/方框）。
     */
    static double edgeDistance(double x, double z, double maxD) {
        return edgeDistance(x, z, maxD, true);
    }

    /** 0090 withGullies=false：只算有水小溪（起伏层渐隐用——干沟无水，不需要渐隐）。 */
    static double edgeDistance(double x, double z, double maxD, boolean withGullies) {
        if (!withGullies && maxD <= MARGIN - EDGE_W_BOUND) {
            double[] r = at(x, z);
            return Math.min(maxD, Math.max(0.0, r[0] - r[1]));
        }
        double[] cached = COLS.get(com.wegener.util.HashKeys.of((long) Math.floor(x * 4), (long) Math.floor(z * 4)));
        double edge = maxD;
        if (cached != null) {
            edge = Math.min(edge, Math.max(0.0, cached[0] - cached[1]));
            if (edge <= 0) return 0;
        }
        boolean checkCreeks = cached == null || maxD > MARGIN - EDGE_W_BOUND;
        int cx = Math.floorDiv((int) Math.floor(x), CELL), cz = Math.floorDiv((int) Math.floor(z), CELL);
        CellMemo em = withGullies ? cellMemo() : null;
        if (em != null && em.lastEdCx == cx && em.lastEdCz == cz) {
            edge = Math.min(edge, em.lastEdVal + Math.hypot(x - em.lastEdX, z - em.lastEdZ) + 1e-6);
        }
        int qx = (x - cx * CELL < CELL * 0.5) ? -1 : 1;
        int qz = (z - cz * CELL < CELL * 0.5) ? -1 : 1;
        for (int ord = 0; ord < 9; ord++) {
            int odx = switch (ord) { case 1, 3, 7 -> qx; case 4, 6, 8 -> -qx; default -> 0; };
            int odz = switch (ord) { case 2, 3, 6 -> qz; case 5, 7, 8 -> -qz; default -> 0; };
            int gx = cx + odx, gz = cz + odz;
            {
                double gReach = GULLY_STEPS * GULLY_STEP + edge;
                double gdx = Math.max(0.0, Math.max(gx * CELL - x, x - (gx + 1) * CELL));
                double gdz = Math.max(0.0, Math.max(gz * CELL - z, z - (gz + 1) * CELL));
                if (withGullies && gdx * gdx + gdz * gdz <= gReach * gReach)
                for (double[][] g : gulliesOf(gx, gz)) {   // 干沟（无水），宽 0
                    double edge2 = edge * edge;
                    double bdx = Math.max(0.0, Math.max(g[2][0] - x, x - g[2][1]));
                    double bdz = Math.max(0.0, Math.max(g[2][2] - z, z - g[2][3]));
                    if (bdx * bdx + bdz * bdz >= edge2) continue;
                    double[] xs = g[0], zs = g[1];
                    for (int i = 0; i + 1 < xs.length; i++) {
                        double ax = xs[i], az = zs[i], ex = xs[i + 1] - ax, ez = zs[i + 1] - az;
                        double l2 = ex * ex + ez * ez;
                        double t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
                        double px = ax + ex * t - x, pz = az + ez * t - z;
                        double d2 = px * px + pz * pz;
                        if (d2 < edge2) {
                            edge = Math.sqrt(d2);
                            edge2 = d2;
                        }
                    }
                }
                double cPad = edge + EDGE_W_BOUND - MARGIN;
                if (checkCreeks && (ord == 0 || canCellReach(gx, gz, x, z, cPad))) for (Creek c : creeksOf(gx, gz)) {
                    if (x < c.minX - cPad || x > c.maxX + cPad || z < c.minZ - cPad || z > c.maxZ + cPad) continue;
                    int ns = c.sx.length;
                    for (int k = 0; k + 1 < ns; k++) {
                        double ax = c.sx[k], az = c.sz[k], ex = c.sx[k + 1] - ax, ez = c.sz[k + 1] - az;
                        double l2 = ex * ex + ez * ez;
                        double t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
                        double px = ax + ex * t - x, pz = az + ez * t - z;
                        double d2 = px * px + pz * pz;
                        double lim = edge + EDGE_W_BOUND;
                        if (d2 >= lim * lim) continue;
                        double d = Math.sqrt(d2) - c.halfWidth(c.sp[k] + (c.sp[k + 1] - c.sp[k]) * t);
                        if (d < edge) {
                            edge = Math.max(0, d);
                            if (edge <= 0) {
                                if (em != null) {
                                    em.lastEdCx = cx; em.lastEdCz = cz;
                                    em.lastEdX = x; em.lastEdZ = z; em.lastEdVal = 0;
                                }
                                return 0;
                            }
                        }
                    }
                    cPad = edge + EDGE_W_BOUND - MARGIN;
                }
            }
        }
        if (em != null && edge < maxD) {
            em.lastEdCx = cx; em.lastEdCz = cz;
            em.lastEdX = x; em.lastEdZ = z; em.lastEdVal = edge;
        }
        return edge;
    }

    // ===== 0083 干沟（季节性/无水的一级沟谷）=====

    static final double GULLY_PER_P = 22, GULLY_STEP = 20;   // 每格沟源 ≈ 22·降水（小溪 8·降水）；每步 20 格
    static final int GULLY_STEPS = 12;                      // 最长 240 格（< 1 格，查询窗 3×3）
    private static final ConcurrentHashMap<Long, double[][][]> GULLIES = new ConcurrentHashMap<>();
    private static final double[][][] NO_GULLY = new double[0][][];

    /**
     * 粗格 (cx,cz) 的干沟：{xs, zs, 包围盒 {minX, maxX, minZ, maxZ}}。从格内随机沟源沿廉价面下坡追（同小溪的取向面），碰到河/溪/湖或停滞即止。
     * 只给谷—岭地形用（不灌水、不下刻）：现实里一级沟谷大多是季节性干沟，地形上照样是一条条汇聚的沟——小溪太稀，谷—岭只在少数溪旁成形。
     */
    static double[][][] gulliesOf(int cx, int cz) {
        CellMemo m = cellMemo();
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 63;
        if (m.gk[slot] == kk && m.gv[slot] != null) return m.gv[slot];
        long k = com.wegener.util.HashKeys.of(cx, cz);
        double[][][] g = GULLIES.get(k);
        if (g == null) {
            g = buildGullies(cx, cz);
            if (GULLIES.size() > 100_000) GULLIES.clear();
            GULLIES.put(k, g);
        }
        m.gk[slot] = kk;
        m.gv[slot] = g;
        return g;
    }

    private static double[][][] buildGullies(int cx, int cz) {
        double ccx = cx * CELL + CELL / 2.0, ccz = cz * CELL + CELL / 2.0;
        if (MacroHydro.isSeaOrLakeCell(ccx, ccz)) return NO_GULLY;
        double p = MacroClimate.precipitation(ccx, ccz) + MacroHydro.mountainRunoff(ccx, ccz);   // 0086 山地产流
        int n = (int) Math.floor(GULLY_PER_P * Math.max(0.08, p) + hash01(cx, cz, 9001));
        List<double[][]> out = new ArrayList<>();
        double[] xs = new double[GULLY_STEPS + 1], zs = new double[GULLY_STEPS + 1];
        for (int i = 0; i < n; i++) {
            double x = cx * CELL + hash01(cx, cz, 9003 + 2 * i) * CELL, z = cz * CELL + hash01(cx, cz, 9004 + 2 * i) * CELL;
            int m = 0;
            for (int step = 0; step <= GULLY_STEPS; step++) {
                xs[m] = x; zs[m] = z; m++;
                if (step == GULLY_STEPS || !Double.isNaN(joinLevel(x, z))) break;
                double px = snap(x), pz = snap(z), s0 = dirSurf(px, pz);
                if (s0 < SEA + 1) break;
                double gx = dirSurf(px + GRAD, pz) - s0, gz = dirSurf(px, pz + GRAD) - s0, gl = Math.hypot(gx, gz);
                if (gl < 0.05) break;   // 平地/洼地：停
                x -= gx / gl * GULLY_STEP;
                z -= gz / gl * GULLY_STEP;
            }
            if (m < 3) continue;
            double[][] sm = smooth(java.util.Arrays.copyOf(xs, m), java.util.Arrays.copyOf(zs, m));   // 0096 切角平滑
            double[] gx2 = sm[0], gz2 = sm[1];
            m = gx2.length;
            double mnx = Double.MAX_VALUE, mxx = -Double.MAX_VALUE, mnz = Double.MAX_VALUE, mxz = -Double.MAX_VALUE;
            for (int j = 0; j < m; j++) { mnx = Math.min(mnx, gx2[j]); mxx = Math.max(mxx, gx2[j]); mnz = Math.min(mnz, gz2[j]); mxz = Math.max(mxz, gz2[j]); }
            out.add(new double[][] {gx2, gz2, {mnx, mxx, mnz, mxz}});
        }
        return out.toArray(NO_GULLY);
    }

    /** 0132 预筛单元 (cx,cz) 的所有潜在溪源圆 {sx, sz, traceReach}，免建不可达远邻格。 */
    private static double[][] cellSeeds(int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        double[][] cached = SEEDS.get(k);
        if (cached != null) return cached;
        double ccx = cx * CELL + CELL / 2.0, ccz = cz * CELL + CELL / 2.0;
        if (MacroHydro.isSeaOrLakeCell(ccx, ccz)) {
            CELLS.putIfAbsent(k, NONE);
            SEEDS.put(k, NONE_SEEDS);
            return NONE_SEEDS;
        }
        double p = MacroClimate.precipitation(ccx, ccz) + MacroHydro.mountainRunoff(ccx, ccz);
        if (p < P_MIN) {
            CELLS.putIfAbsent(k, NONE);
            SEEDS.put(k, NONE_SEEDS);
            return NONE_SEEDS;
        }
        double mtnF = Math.max(0, Math.min(1, (com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz) - 140) / 100));
        int n = (int) Math.floor(SEEDS_PER_P * p * (0.75 + 1.75 * mtnF) + hash01(cx, cz, 0));
        double traceBound = 544.0;
        List<double[]> list = new ArrayList<>(n + 4);
        for (int i = 0; i < n; i++) {
            double sx = cx * CELL + hash01(cx, cz, 2 * i + 1) * CELL;
            double sz = cz * CELL + hash01(cx, cz, 2 * i + 2) * CELL;
            list.add(new double[] {sx, sz, traceBound, 1});
        }
        for (int gz = 2 * cz; gz <= 2 * cz + 1; gz++) {
            for (int gx = 2 * cx; gx <= 2 * cx + 1; gx++) {
                double[][] raw = Ponds.raw(gx, gz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    if (q[Ponds.I_OUT] >= 0.5) list.add(new double[] {q[Ponds.I_X], q[Ponds.I_Z], Ponds.reach(q) * 1.15 + traceBound, 0, gx, gz, i, 0});
                    if (q[Ponds.I_R] >= 6.0) list.add(new double[] {q[Ponds.I_X], q[Ponds.I_Z], Ponds.reach(q) + 90.0 + traceBound, 0, gx, gz, i, 1});
                }
            }
        }
        if (list.isEmpty()) {
            CELLS.putIfAbsent(k, NONE);
            SEEDS.put(k, NONE_SEEDS);
            return NONE_SEEDS;
        }
        double[][] res = list.toArray(NONE_SEEDS);
        if (SEEDS.size() > 100_000) SEEDS.clear();
        SEEDS.put(k, res);
        return res;
    }

    /** 点 (x, z) 到已构建溪流包围盒或未构建种子最大欧氏半径内（s[2] 已含 MARGIN，不再重复扣除并消除方形对角线膨胀）。 */
    private static boolean canCellReach(int cx, int cz, double x, double z, double extra) {
        Creek[] built = CELLS.get(com.wegener.util.HashKeys.of(cx, cz));
        if (built != null) {
            for (Creek c : built) {
                if (x >= c.minX - extra && x <= c.maxX + extra && z >= c.minZ - extra && z <= c.maxZ + extra) return true;
            }
            return false;
        }
        for (double[] s : cellSeeds(cx, cz)) {
            if (s[3] < 0) continue;
            if (s[3] == 0) {
                double r0 = s[2] + extra;
                if (r0 <= 0) continue;
                double dx0 = x - s[0], dz0 = z - s[1];
                if (dx0 * dx0 + dz0 * dz0 > r0 * r0) continue;
                if (!verifySeed(s)) continue;
            }
            double sx = s[0], sz = s[1], sr = s[2] + extra;
            if (sr <= 0) continue;
            double dx = x - sx, dz = z - sz;
            if (dx * dx + dz * dz <= sr * sr) return true;
        }
        return false;
    }

    private static boolean verifySeed(double[] s) {
        synchronized (s) {
            if (s[3] == 0) {
                int gx = (int) s[4], gz = (int) s[5], idx = (int) s[6], kind = (int) s[7];
                double[] q = Ponds.raw(gx, gz)[idx];
                if (kind == 0) {
                    if (!Ponds.macroOk(gx, gz, idx, q)) { s[3] = -1; return false; }
                    double[][] os = Ponds.outletStart(q);
                    s[0] = os[1][0]; s[1] = os[1][1]; s[2] = 544.0; s[3] = 1;
                } else {
                    if (Double.isNaN(Ponds.accepted(gx, gz, idx))) { s[3] = -1; return false; }
                    int nIn = Math.min(4, 1 + (int) (q[Ponds.I_R] / 12));
                    double px0 = snap(q[Ponds.I_X]), pz0 = snap(q[Ponds.I_Z]);
                    double ugx = dirSurf(px0 + GRAD, pz0) - dirSurf(px0 - GRAD, pz0), ugz = dirSurf(px0, pz0 + GRAD) - dirSurf(px0, pz0 - GRAD);
                    double up = Math.atan2(ugz, ugx);
                    double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
                    double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
                    for (int k = 0; k < nIn; k++) {
                        double ang = up + (nIn == 1 ? 0 : -1.05 + 2.1 * k / (nIn - 1)) + 0.3 * (hash01(gx, gz * 17L + idx, 7002 + k) - 0.5);
                        double dist = Ponds.reach(q) + 40 + 50 * hash01(gx, gz, 7100 + 13 * idx + k);
                        double ix = q[Ponds.I_X] + dist * Math.cos(ang), iz = q[Ponds.I_Z] + dist * Math.sin(ang);
                        if (ix < bMinX) bMinX = ix;
                        if (ix > bMaxX) bMaxX = ix;
                        if (iz < bMinZ) bMinZ = iz;
                        if (iz > bMaxZ) bMaxZ = iz;
                    }
                    s[0] = 0.5 * (bMinX + bMaxX);
                    s[1] = 0.5 * (bMinZ + bMaxZ);
                    s[2] = 0.5 * Math.hypot(bMaxX - bMinX, bMaxZ - bMinZ) + 544.0;
                    s[3] = 1;
                }
            }
            return s[3] >= 0;
        }
    }

    private static boolean canCellReachBox(int cx, int cz, double minX, double maxX, double minZ, double maxZ) {
        Creek[] built = CELLS.get(com.wegener.util.HashKeys.of(cx, cz));
        if (built != null) {
            for (Creek c : built) {
                if (c.maxX >= minX && c.minX <= maxX && c.maxZ >= minZ && c.minZ <= maxZ) return true;
            }
            return false;
        }
        double mx0 = minX - MARGIN, mx1 = maxX + MARGIN;
        double mz0 = minZ - MARGIN, mz1 = maxZ + MARGIN;
        for (double[] s : cellSeeds(cx, cz)) {
            if (s[3] < 0) continue;
            if (s[3] == 0) {
                double dx0 = Math.max(0.0, Math.max(mx0 - s[0], s[0] - mx1));
                double dz0 = Math.max(0.0, Math.max(mz0 - s[1], s[1] - mz1));
                if (dx0 * dx0 + dz0 * dz0 > s[2] * s[2]) continue;
                if (!verifySeed(s)) continue;
            }
            double sx = s[0], sz = s[1], sr = s[2];
            double dx = Math.max(0.0, Math.max(mx0 - sx, sx - mx1));
            double dz = Math.max(0.0, Math.max(mz0 - sz, sz - mz1));
            if (dx * dx + dz * dz <= sr * sr) return true;
        }
        return false;
    }

    private static double[] atUncached(double x, double z) {
        int cx = Math.floorDiv((int) Math.floor(x), CELL), cz = Math.floorDiv((int) Math.floor(z), CELL);
        double best = Double.MAX_VALUE, bw = 0, blv = 0, bd = 0, edge = Double.MAX_VALUE;
        // 溪最长 480 格 < 1 格：源格在 ±1 格内
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx != 0 || dz != 0) && !canCellReach(cx + dx, cz + dz, x, z, 0.0)) continue;
                for (Creek c : creeksOf(cx + dx, cz + dz)) {
                    if (x < c.minX || x > c.maxX || z < c.minZ || z > c.maxZ) continue;
                    int n = c.xs.length, ns = c.sx.length;
                    for (int k = 0; k + 1 < ns; k++) {
                        double ax = c.sx[k], az = c.sz[k], ex = c.sx[k + 1] - ax, ez = c.sz[k + 1] - az;
                        double l2 = ex * ex + ez * ez;
                        double tk = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
                        double px = ax + ex * tk - x, pz = az + ez * tk - z;
                        double d2 = px * px + pz * pz;
                        double lim = Math.max(0.0, Math.min(edge, MARGIN) + EDGE_W_BOUND);
                        if (d2 >= lim * lim) continue;
                        double d = Math.sqrt(d2);
                        double pp = c.sp[k] + (c.sp[k + 1] - c.sp[k]) * tk;   // 原折线参数
                        int i = Math.min(n - 2, (int) pp);
                        double t = pp - i;
                        double qq = c.q(c.upLen(pp));   // 0123 按流量（与河流同一定律）
                        double w = com.wegener.hydro.Discharge.halfWidth(qq);
                        // 按"距水缘"（距离 − 半宽）选：两溪相汇处细溪的中线可能更近，按中线距离选会把宽的那条水丢掉
                        if (d - w < edge) {
                            edge = d - w;
                            best = d;
                            bw = w;
                            bd = com.wegener.hydro.Discharge.depth(qq);
                            blv = c.levelAt(i, t);
                        }
                    }
                }
            }
        }
        return new double[]{best, bw, blv, bd};
    }

    // ===== 生成 =====

    static Creek[] creeksOf(int cx, int cz) {
        CellMemo m = cellMemo();
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 63;
        if (m.ck[slot] == kk && m.cv[slot] != null) return m.cv[slot];
        long k = com.wegener.util.HashKeys.of(cx, cz);
        Creek[] c = CELLS.get(k);
        if (c == null) {
            c = build(cx, cz);
            CELLS.put(k, c);
        }
        m.ck[slot] = kk;
        m.cv[slot] = c;
        return c;
    }

    private static Creek[] build(int cx, int cz) {
        double ccx = cx * CELL + CELL / 2.0, ccz = cz * CELL + CELL / 2.0;
        if (MacroHydro.isSeaOrLakeCell(ccx, ccz)) return NONE;   // 海 / 湖格
        double p = MacroClimate.precipitation(ccx, ccz) + MacroHydro.mountainRunoff(ccx, ccz);   // 0086 山地产流（高山是河源）
        if (p < P_MIN) return NONE;
        // 0088 山区溪源加密 ×(1 + 1.5·山地度)：用户"山脉的河流、小溪还是太少了"——山地坡陡产流快，一级小溪密度明显高于平原
        double mtnF = Math.max(0, Math.min(1, (com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz) - 140) / 100));
        // 0112 平原 ×0.75（山区不变：0.75 + 1.75·山地度，山地度 1 时仍 ×2.5）——用户 (1649,10961)"大量平行河流"：按 0.83 km/格，每条溪都相当于几百 km 的河，
        // 平原上溪太密、跨单元又不合并，成一排排平行线
        int n = (int) Math.floor(SEEDS_PER_P * p * (0.75 + 1.75 * mtnF) + hash01(cx, cz, 0));
        List<Creek> out = new ArrayList<>();
        Creek[][] extCells = new Creek[9][];   // 0132 按邻格按需惰性取终稿溪 + 可达距离预筛（免触发远处级联建格）
        for (int i = 0; i < n; i++) {
            double sx = cx * CELL + hash01(cx, cz, 2 * i + 1) * CELL;
            double sz = cz * CELL + hash01(cx, cz, 2 * i + 2) * CELL;
            Creek cr = trace(sx, sz, cx * 1_000_003L + cz * 7919L + i, out, cx, cz, extCells);
            add(out, cr, cx, cz);
        }
        // 0080q 湖的出流溪：本格内（4 个 256 小湖单元）抽到出流、过了宏观预筛的候选湖，以出口为溪源。湖若选址不过，这条就是普通的溪
        for (int gz = 2 * cz; gz <= 2 * cz + 1; gz++) {
            for (int gx = 2 * cx; gx <= 2 * cx + 1; gx++) {
                double[][] raw = Ponds.raw(gx, gz);
                for (int i = 0; i < raw.length; i++) {
                    if (raw[i][Ponds.I_OUT] < 0.5 || !Ponds.macroOk(gx, gz, i, raw[i])) continue;   // 抽到出流的只有 r ≥ 8 的（少），预筛开销可忽略
                    double[][] st = Ponds.outletStart(raw[i]);   // {湖内点, 湖岸外溢出点}
                    // 从湖岸外的溢出点往下追（湖本在洼地里，从湖内追会困在湖盆）；最多 OUT_STEPS 步——只需接上最近的溪/河，接不上就是渗流湖
                    Creek cr = trace(st[1][0], st[1][1], 0x0D0DL * 1_000_003L + gx * 7919L + gz * 104729L + i, out, cx, cz, extCells, OUT_STEPS, st[0],
                                     new double[]{raw[i][Ponds.I_X], raw[i][Ponds.I_Z]});
                    add(out, cr, cx, cz);
                }
            }
        }
        // 0085 入湖溪：半径 ≥6 的小湖（成湖判定只看地形、不依赖小溪层——无循环）四周较高的坡上撒 1–4 个溪源，顺坡流进湖盆、在湖里停下。
        // 用户"现在的湖泊只能接一条河流吗？"：原小湖只有从溢出口追出的一条出流溪，别的溪只是碰巧流入（多进一出才是常态）
        for (int gz = 2 * cz; gz <= 2 * cz + 1; gz++) {
            for (int gx = 2 * cx; gx <= 2 * cx + 1; gx++) {
                double[][] raw = Ponds.raw(gx, gz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    if (q[Ponds.I_R] < 6 || Double.isNaN(Ponds.accepted(gx, gz, i))) continue;
                    int nIn = Math.min(4, 1 + (int) (q[Ponds.I_R] / 12));
                    // 溪源放在湖的上坡方向 ±60°（取向面梯度的反向）、湖外 40–90 格：顺坡就流向湖盆
                    double px0 = snap(q[Ponds.I_X]), pz0 = snap(q[Ponds.I_Z]);
                    double ugx = dirSurf(px0 + GRAD, pz0) - dirSurf(px0 - GRAD, pz0), ugz = dirSurf(px0, pz0 + GRAD) - dirSurf(px0, pz0 - GRAD);
                    double up = Math.atan2(ugz, ugx);
                    for (int k = 0; k < nIn; k++) {
                        double ang = up + (nIn == 1 ? 0 : -1.05 + 2.1 * k / (nIn - 1)) + 0.3 * (hash01(gx, gz * 17L + i, 7002 + k) - 0.5);
                        double dist = Ponds.reach(q) + 40 + 50 * hash01(gx, gz, 7100 + 13 * i + k);
                        double sx = q[Ponds.I_X] + dist * Math.cos(ang), sz = q[Ponds.I_Z] + dist * Math.sin(ang);
                        Creek cr = trace(sx, sz, 0x1A5EL * 1_000_003L + gx * 7919L + gz * 104729L + i * 31L + k, out, cx, cz, extCells);
                        add(out, cr, cx, cz);
                    }
                }
            }
        }
        // 0107 支流上游长度（下游溪在汇口以下按"本溪 + 全部上游支流"的总长加宽）：0126 起不在建格时回填，改由 Creek.tribCum 首次查宽时按键收集
        //（跨格支流并入的是邻格已缓存的终稿溪，不能改它）
        for (Creek c : out) c.p = Math.max(P_MIN, p);   // 0123 流量换算用
        return out.toArray(NONE);
    }

    private static void add(List<Creek> out, Creek cr, int cx, int cz) {
        if (cr == null) return;
        cr.cellX = cx; cr.cellZ = cz; cr.idx = out.size();
        out.add(cr);
    }

    // ===== 0126 跨单元合并的单元优先级 =====

    /**
     * 0126 单元优先级：按 (cx&1, cz&1) 分 4 类（王步邻接下相邻格必不同类——8 邻域的正常着色），4 类的先后按种子 SplitMix 打乱。
     * 建格时追踪可并入 8 邻域里优先级更高的格的终稿溪；更低的格看不见（它们反过来并入本格）。依赖成 DAG（链长 ≤ 3），与求解顺序无关。
     * 为什么不按 (种子, cx, cz) 的散列随机定优先级：随机序上"单调升序路径"不封顶——模拟 2000 格，冷建一格平均要连带建 15 格、最多 93 格；
     * 4 类着色平均 8 格、最多 17 格（与原本查询必建的 3×3 相当）。
     */
    static int rank(int cx, int cz) {
        return RANK[(cx & 1) | ((cz & 1) << 1)];
    }

    private static volatile int[] RANK = rankPerm(0);

    private static int[] rankPerm(long s) {
        int[] r = {0, 1, 2, 3};
        long h = s ^ 0x6A09E667F3BCC909L;   // 去相关盐
        for (int i = 3; i > 0; i--) {
            h += 0x9E3779B97F4A7C15L;
            long z = h;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z ^= z >>> 31;
            int j = (int) Long.remainderUnsigned(z, i + 1);
            int tmp = r[i]; r[i] = r[j]; r[j] = tmp;
        }
        return r;
    }

    private static Creek trace(double x, double z, long tag, List<Creek> earlier, int cx, int cz, Creek[][] extCells) {
        return trace(x, z, tag, earlier, cx, cz, extCells, MAX_STEPS, null, null);
    }

    /** maxSteps：最多步数；head：非空时作为溪的第 0 个节点（湖的出流溪从湖内接出，见 build）；
     *  src：出流溪的源湖中心——0080r 湖串：追到别的湖（Ponds.chainLevel）就汇入。 */
    private static Creek trace(double x, double z, long tag, List<Creek> earlier, int cx, int cz, Creek[][] extCells, int maxSteps, double[] head, double[] src) {
        if (inWater(x, z)) return null;
        if (MacroHydro.finalHeight(snap(x), snap(z)) < SEA + 2) return null;   // 海/海边（陆海按河槽面判，见下；吸附格点与 dirSurf 共用缓存）
        double h = dirSurf(x, z);
        double[] xs = new double[maxSteps + 3], zs = new double[maxSteps + 3], hs = new double[maxSteps + 3];
        int n = 0;
        double dx = 0, dz = 0, lvMin = h - INSET, join = Double.NaN;
        double cutMax = MAX_CUT + (MAX_CUT_MTN - MAX_CUT) * Math.max(0, Math.min(1, (h - 140) / 100));   // 0086 按溪源高度
        Creek into = null;
        int intoSeg = 0;
        double intoT = 0;
        boolean stuck = false;
        int spillFrom = -1;   // 0086 溢出模式起点（-1 = 未进入）
        if (head != null) { xs[n] = head[0]; zs[n] = head[1]; hs[n] = h; n++; }
        for (int step = 0; step <= maxSteps; step++) {
            xs[n] = x; zs[n] = z; hs[n] = h; n++;
            double jl = step == 0 ? Double.NaN : joinLevel(x, z);   // 0132 step=0 的 (x,z) 已在入口 inWater 验证非水
            if (Double.isNaN(jl) && src != null && step > 0 && Ponds.chainHit(x, z, src[0], src[1])) {
                join = Double.NEGATIVE_INFINITY;   // 0080r 湖串：汇入下游湖（湖面由目标湖按入湖溪末端水位定，这里不设下限）
                break;
            }
            if (Double.isNaN(jl) && step > 0) {
                // 0085 流进小湖就汇入（湖面 = 该湖基础湖面）——原卡在湖盆里判"停滞"整条丢掉，入湖溪一条也留不下
                double pj = Ponds.pondJoin(x, z, src);
                if (!Double.isNaN(pj)) { join = pj; break; }
            }
            if (!Double.isNaN(jl)) {
                join = jl;
                // 0080o：到达判据是"离河槽边 ≤ 半步"，溪在河边几格外就停 → 图上溪没接上河（用户"很多河流实际没有相连"）。
                // 沿溪的走向再补一段（长 = 到河道的距离），落进河槽
                double[] e = toChannel(x, z, dx, dz);
                if (e != null) { xs[n] = e[0]; zs[n] = e[1]; hs[n] = jl + INSET; n++; }
                break;
            }
            // 并入本格先追出的溪（同一条谷里的几条溪不再并排平行走——0080j 水文图实证）。格内追踪顺序固定，结果与求解顺序无关。
            // 0126 也并入更高优先级邻格的终稿溪（ext）：原只看本格，跨格的溪互相看不见，均匀坡上一排排平行（用户 4974871473676422092 (1649,10961)）
            if (step > 0) {
                Object[] m = nearCreek(earlier, cx, cz, extCells, x, z);
                if (m != null) {
                    double[] p = (double[]) m[1];
                    into = (Creek) m[0]; intoSeg = (int) p[3]; intoT = p[4];
                    xs[n] = p[0]; zs[n] = p[1]; hs[n] = p[2] + INSET; n++; join = p[2];
                    break;
                }
            }
            if ((spillFrom < 0 || n - spillFrom >= STUCK_N) && stuck(xs, zs, n)) {
                // 0086 灌满溢出：困在小洼里打转时改按粗格流向（D8，指向下游）走出去，越过的鞍部仍受切深上限约束；溢出后还打转才放弃。
                // 实测种子 20 山区 34 条溪 21 条因打转被丢（山地起伏多封闭小洼），高山上留不下溪
                if (spillFrom >= 0) { stuck = true; break; }
                spillFrom = n;
            }
            // 方向用廉价面（见 dirSurf），取样点吸附到 8 格格点（相邻溪/相邻步复用）
            double px = snap(x), pz = snap(z), s0 = dirSurf(px, pz);
            double gx = dirSurf(px + GRAD, pz) - s0;
            double gz = dirSurf(px, pz + GRAD) - s0;
            double gl = Math.hypot(gx, gz);
            if (gl < 1e-6) return null;                       // 平底无去向
            double nx = -gx / gl, nz = -gz / gl;
            // 0080m 平地按粗格流向走：细坡度弱时溪在微洼里打转被丢弃，平原上就没有溪（用户"大多数地方没有河"）。
            // 坡度越缓越偏向本格粗格流向（D8 方向），一路走到河/海；越过的小隆起由 MAX_CUT 兜住
            int cdir = MacroHydro.cellDir(x, z);
            if (cdir >= 0 && cdir <= 7) {
                int[] dd = MacroErosion.NB8[cdir];
                double dl = Math.hypot(dd[0], dd[1]);
                double wc = spillFrom >= 0 ? 1.0 : 1.0 / (1.0 + (gl / GRAD) / FLAT_SLOPE);
                nx = (1 - wc) * nx + wc * dd[0] / dl;
                nz = (1 - wc) * nz + wc * dd[1] / dl;
                double l = Math.hypot(nx, nz);
                if (l < 1e-6) return null;
                nx /= l; nz /= l;
            }
            // 0107 斜向汇入：大河谷底（谷归一距离 <0.8）里偏向河的下游方向（最多 45°）——用户"小溪经常垂直于河流"：谷坡最陡方向垂直于河，
            // 真实支流多以 40–70° 锐角朝下游汇入（宽谷里先在泛滥平原上顺河走一段）
            double vn = MacroHydro.valleyNorm(x, z);
            if (vn < 0.8) {
                double da = MacroHydro.channelDist(x + 3, z), db = MacroHydro.channelDist(x - 3, z);
                double dc = MacroHydro.channelDist(x, z + 3), dd = MacroHydro.channelDist(x, z - 3);
                if (!Double.isNaN(da) && !Double.isNaN(db) && !Double.isNaN(dc) && !Double.isNaN(dd)) {
                    double tx = -(dc - dd), tz = da - db, tl = Math.hypot(tx, tz);
                    if (tl > 1e-6) {
                        tx /= tl; tz /= tl;
                        double l1 = MacroHydro.channelLevel(x + 12 * tx, z + 12 * tz), l2 = MacroHydro.channelLevel(x - 12 * tx, z - 12 * tz);
                        if (!Double.isNaN(l1) && !Double.isNaN(l2) && Math.abs(l1 - l2) > 1e-3) {
                            if (l1 > l2) { tx = -tx; tz = -tz; }   // 指向水位低的一侧（下游）
                            double wb = sstep01((0.8 - vn) / 0.5);
                            nx += wb * tx; nz += wb * tz;
                            double l = Math.hypot(nx, nz);
                            if (l > 1e-6) { nx /= l; nz /= l; }
                        }
                    }
                }
            }
            if (step > 0) {                                   // 惯性：溪不急转（0080m：0.35→0.5——窄 V 谷里每步在两壁间来回翻，走成锯齿）
                nx = 0.5 * nx + 0.5 * dx;
                nz = 0.5 * nz + 0.5 * dz;
                double l = Math.hypot(nx, nz);
                if (l < 1e-6) return null;
                nx /= l; nz /= l;
            }
            // 轻微摆动（±~15°），沿程连续
            double ang = 0.26 * (2 * valueNoise(x, z, tag) - 1);
            double ca = Math.cos(ang), sa = Math.sin(ang);
            double rx = nx * ca - nz * sa, rz = nx * sa + nz * ca;
            dx = rx; dz = rz;
            double st = gl / (2 * GRAD) > 0.15 ? STEP * 0.5 : STEP;   // 陡坡减半步长（不越过窄谷底）
            x += rx * st;
            z += rz * st;
            double hn = dirSurf(x, z);
            // 入海按河槽面判：A3 从不刻到海平面以下，陆海由它定；廉价面按"全干满刻深"算，内陆近河处会低于海平面，
            // 首版拿它判海 → 溪在陆地中间"入海"收尾，成一截截孤立短线（0080j 水文图实证）
            if (dirSurf(snap(x), snap(z)) < SEA) {                                   // 入海：够长才留（近岸短溪不要，免得又成梳状）
                if (n < SEA_MIN_STEPS) return null;
                // 0112 沿原方向再走到真海里（原地形 &lt;61，起伏层/沿海断崖在那里已渐隐）——水系层地面先落到海平面下，但最终面近岸还有起伏/石岸，
                // 溪尾停在离水 10–30 格处、像一道坝（用户 (1742,10236)）
                for (int k = 0; k < 12 && com.wegener.terrain.macro.MacroTerrain.height(x, z) >= 61; k++) { x += rx * 4; z += rz * 4; }
                xs[n] = x; zs[n] = z; hs[n] = SEA + INSET; n++;
                join = SEA;
                break;
            }
            // 细地形的小隆起直接切过去（切深上限 MAX_CUT 兜住真山梁）
            h = hn;
            lvMin = Math.min(lvMin, h - INSET);
            if (h - lvMin > cutMax) return null;              // 要切穿山梁
        }
        // 困在封闭小洼的溪不留（试过就地成塘：39% 的溪以塘收尾，图上成一截截孤立短线，像断头溪）——每条溪都汇入河/湖/海
        if (stuck || Double.isNaN(join)) return null;
        if (n - 1 < MIN_STEPS) return null;
        // 0091 不往上汇：汇入的河/湖/海水位比本溪沿程溪床（廉价面 − INSET 的最低处）高出 JOIN_RISE 以上 → 舍弃。原按"沿程最低与汇入水位取大"
        // 把整条溪的水面抬到汇入水位，溪面高出两岸数格，游戏里垫岸成一道堤上的悬空河（用户种子 -2587622184788812479 (-4926,-11544)：
        // 溪床 139–145、汇入水位 147）；2115 汇入河湖海的小溪 35% 高出 &gt;2 格
        if (join > lvMin + JOIN_RISE) return null;
        double[] lv = new double[n];
        double cur = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            cur = Math.min(cur, hs[i] - INSET);
            lv[i] = Math.max(cur, join);
        }
        // 0080m：磨圆一次（Chaikin 切角：内部节点向两邻点各收 1/4），去掉残余折角；首尾不动（汇入点位置不变）
        double[] sx = java.util.Arrays.copyOf(xs, n), sz = java.util.Arrays.copyOf(zs, n);
        for (int i = 1; i + 1 < n; i++) {
            sx[i] = 0.5 * xs[i] + 0.25 * (xs[i - 1] + xs[i + 1]);
            sz[i] = 0.5 * zs[i] + 0.25 * (zs[i - 1] + zs[i + 1]);
        }
        return new Creek(sx, sz, lv, join, into, intoSeg, intoT);
    }

    /** 追踪用的廉价面：河槽面 − A3 满刻深（按全干算，跳过 A3 的近水判断——它要在每个新地方算一批湿节点，
     *  是追踪成本的 ~70%，W5 实证）。它恒 ≤ 真实地面（侵蚀只垫高、A3 近水少刻），所以按它定的水位不会悬空；
     *  反过来的"刻太深"由 {@link Creek#eff} 按溪节点的真实地面限住。 */
    static double dirSurf(double x, double z) {
        // 0091 用实际施加的 A3（含湿区屏蔽、离海渐隐）——原减满额刻深，河边（A3 不刻）的廉价面比实际地面低 8–10 格，溪"以为"一路下坡到河，实际要爬坡
        // 0132 按 0.25 格网记忆（slope / trace / eff 大量命中 8 格对齐格点）
        long kx = (long) Math.rint(x * 4), kz = (long) Math.rint(z * 4);
        long k = com.wegener.util.HashKeys.of(kx, kz);
        CellMemo m = cellMemo();
        int slot = (((int) kx) * 31 + (int) kz) & 255;
        if (k != Long.MIN_VALUE && m.dk[slot] == k) return m.dv[slot];
        Double cached = DIRS.get(k);
        double v;
        if (cached != null) {
            v = cached;
        } else {
            v = A3Dissection.apply(x, z, MacroHydro.finalHeight(x, z));
            if (DIRS.size() > 200_000) DIRS.clear();
            DIRS.put(k, v);
        }
        m.dk[slot] = k;
        m.dv[slot] = v;
        return v;
    }

    static double snap(double v) { return Math.floor(v / 8 + 0.5) * 8; }

    /** 离 (x,z) MERGE_D 以内的先前溪线（本格先追出的 + 0126 高优先级邻格的）上的最近点：{那条溪, {x, z, 廉价面水位, 段号, 段内参数}}，没有则 null。 */
    private static Object[] nearCreek(List<Creek> cs, int cx, int cz, Creek[][] extCells, double x, double z) {
        double[] best = {MERGE_D};
        Object[] r = null;
        for (int i = 0, n = cs.size(); i < n; i++) r = checkCreek(cs.get(i), x, z, best, r);
        int rk = rank(cx, cz);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx == 0 && dz == 0) || rank(cx + dx, cz + dz) <= rk) continue;
                int nx = cx + dx, nz = cz + dz;
                if (!canCellReach(nx, nz, x, z, MERGE_D - MARGIN)) continue;
                int idx = (dz + 1) * 3 + (dx + 1);
                Creek[] nb = extCells[idx];
                if (nb == null) {
                    nb = creeksOf(nx, nz);
                    extCells[idx] = nb;
                }
                for (Creek c : nb) r = checkCreek(c, x, z, best, r);
            }
        }
        return r;
    }

    private static Object[] checkCreek(Creek c, double x, double z, double[] best, Object[] r) {
        if (x < c.minX - MERGE_D || x > c.maxX + MERGE_D || z < c.minZ - MERGE_D || z > c.maxZ + MERGE_D) return r;   // 0085 包围盒外扩
        for (int i = 0; i + 1 < c.xs.length; i++) {
            double ax = c.xs[i], az = c.zs[i], ex = c.xs[i + 1] - ax, ez = c.zs[i + 1] - az;
            double l2 = ex * ex + ez * ez;
            double t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
            double px = ax + ex * t, pz = az + ez * t, d = Math.hypot(px - x, pz - z);
            if (d < best[0]) {
                best[0] = d;
                r = new Object[]{c, new double[]{px, pz, c.lv[i] + (c.lv[i + 1] - c.lv[i]) * t, i, t}};
            }
        }
        return r;
    }

    /** 最近 STUCK_N 步净位移不到 STUCK_NET 步长：困在封闭小洼里打转。 */
    private static boolean stuck(double[] xs, double[] zs, int n) {
        if (n <= STUCK_N) return false;
        return Math.hypot(xs[n - 1] - xs[n - 1 - STUCK_N], zs[n - 1] - zs[n - 1 - STUCK_N]) < STUCK_NET * STEP;
    }

    /** 0080o 从 (x,z) 沿溪的走向 (dx,dz) 前进"到河道的距离"那么远的点；在湖里、第一步就到或已在槽里 → null。
     *  不另求距离梯度（每条溪多 4 次河段查询，冷启动 +~1–2 ms/chunk）；溪本就朝河走，偏角不大时终点落在槽内。 */
    private static double[] toChannel(double x, double z, double dx, double dz) {
        if (dx == 0 && dz == 0) return null;
        if (!Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) return null;
        double d = MacroHydro.channelDist(x, z);
        if (Double.isNaN(d) || d < 0.5) return null;
        return new double[]{x + dx * d, z + dz * d};
    }

    /** 走到河/湖水里则返回汇入水位，否则 NaN。河槽很细（半宽 1–7 格），步长 12 → 按"距河槽 ≤ 半步"判到达。 */
    private static double joinLevel(double x, double z) {
        double lk = MacroHydro.lakeWaterLevel(x, z);
        if (!Double.isNaN(lk)) return lk;
        return MacroHydro.channelJoinLevel(x, z, STEP * 0.6);
    }

    private static boolean inWater(double x, double z) {
        return !Double.isNaN(joinLevel(x, z));
    }

    /**
     * 0096 Chaikin 切角两遍（保留两端点）：溪/干沟每段 20–24 格是直线、节点处折角，近看成折线；两遍后每个折角变成 4 段的圆弧，
     * 端点不动（汇口、并入点不变）。返回 {xs, zs, 参数}，参数 = 原折线上的"节点序号 + 段内比例"（水位、宽度按它插值）。
     */
    static double[][] smooth(double[] xs, double[] zs) {
        int n = xs.length;
        double[] p = new double[n];
        for (int i = 0; i < n; i++) p[i] = i;
        double[][] cur = {xs, zs, p};
        for (int pass = 0; pass < 2 && cur[0].length >= 3; pass++) {
            int m = cur[0].length;
            double[] ox = new double[2 * m], oz = new double[2 * m], op = new double[2 * m];
            int k = 0;
            ox[k] = cur[0][0]; oz[k] = cur[1][0]; op[k] = cur[2][0]; k++;
            for (int i = 0; i + 1 < m; i++) {
                double[] a = cur[0], b = cur[1], c = cur[2];
                if (i > 0) { ox[k] = 0.75 * a[i] + 0.25 * a[i + 1]; oz[k] = 0.75 * b[i] + 0.25 * b[i + 1]; op[k] = 0.75 * c[i] + 0.25 * c[i + 1]; k++; }
                if (i + 2 < m) { ox[k] = 0.25 * a[i] + 0.75 * a[i + 1]; oz[k] = 0.25 * b[i] + 0.75 * b[i + 1]; op[k] = 0.25 * c[i] + 0.75 * c[i + 1]; k++; }
            }
            ox[k] = cur[0][m - 1]; oz[k] = cur[1][m - 1]; op[k] = cur[2][m - 1]; k++;
            cur = new double[][] {java.util.Arrays.copyOf(ox, k), java.util.Arrays.copyOf(oz, k), java.util.Arrays.copyOf(op, k)};
        }
        return cur;
    }

    /**
     * 0107 小溪蜿蜒：在切角平滑后的溪线上沿法向叠加不规则正弦摆动（两个波长叠加），幅 (A0 + K·半宽)·平地系数 1/(1 + 坡/0.012)，
     * 波长 24 + 8·半宽（~42–60 格）；两端 30 格内渐收到 0（源头与汇口不动）。用户"河流是蜿蜒的，很多小溪是直插的直来直去的"——
     * 原只有每段 20–24 格的直线（0096 磨圆了折角）。半宽按未回填支流的离源距离估（建线时支流还没并入）。
     */
    static double[][] meander(double[][] sm, double[] lv, double[] cum, double phase) {
        double[] x = sm[0], z = sm[1], p = sm[2];
        int m = x.length, n = lv.length;
        if (m < 3) return sm;
        double[] s = new double[m];
        for (int i = 1; i < m; i++) s[i] = s[i - 1] + Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        double total = s[m - 1];
        double[] ox = x.clone(), oz = z.clone();
        for (int k = 1; k + 1 < m; k++) {
            int i = Math.min(n - 2, Math.max(0, (int) p[k]));
            double seg = Math.max(1e-6, cum[i + 1] - cum[i]);
            double slope = Math.max(0, lv[i] - lv[i + 1]) / seg;
            double L = cum[i] + (cum[i + 1] - cum[i]) * (p[k] - i);
            double hw = W0 + W1 * Math.min(1, Math.sqrt(L / W_LREF));
            double amp = (MEANDER_A0 + MEANDER_K * hw) / (1 + slope / MEANDER_SLOPE)
                * sstep01(s[k] / 30) * sstep01((total - s[k]) / 30);
            double lam = 24 + 8 * hw;
            double off = amp * (0.75 * Math.sin(2 * Math.PI * s[k] / lam + phase) + 0.25 * Math.sin(2 * Math.PI * s[k] / (0.47 * lam) + 1.7 * phase));
            double tx = x[k + 1] - x[k - 1], tz = z[k + 1] - z[k - 1], tl = Math.hypot(tx, tz);
            if (tl < 1e-9) continue;
            ox[k] = x[k] - tz / tl * off;
            oz[k] = z[k] + tx / tl * off;
        }
        return new double[][] {ox, oz, p};
    }

    private static double sstep01(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    // ===== 基元 =====

    static double hash01(long a, long b, long c) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL + c * 0x2545F4914F6CDD1DL + 0x0C5EEC5L;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /** 值噪声（λ=60 格），每条溪自己的相位（tag）。 */
    static double valueNoise(double x, double z, long tag) {
        double wl = 60;
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = x / wl - gx, fz = z / wl - gz;
        fx = fx * fx * (3 - 2 * fx); fz = fz * fz * (3 - 2 * fz);
        double v00 = hash01((long) gx, (long) gz, tag), v10 = hash01((long) gx + 1, (long) gz, tag);
        double v01 = hash01((long) gx, (long) gz + 1, tag), v11 = hash01((long) gx + 1, (long) gz + 1, tag);
        double a = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
        return a + (b - a) * fz;
    }
}
