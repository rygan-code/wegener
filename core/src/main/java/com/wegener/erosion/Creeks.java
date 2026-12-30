package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.util.HashKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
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

    private static double hypotFast(double a, double b) {
        return Math.sqrt(a * a + b * b);
    }

    static final double SEA = 63.0;
    static final int CELL = 512;
    static final double STEP = 24;          // 追踪步长（12→24：追踪成本是冷启动大头）
    static final int MAX_STEPS = 36;        // 全域统一 5×5 窗安全追迹步数（36 * 24 = 864 格，显式登记为 SPEC P8 O(1) 局部窗边界）
    static final int MIN_STEPS = 2;         // 最短 48 格
    static final int OUT_STEPS = 42; // 湖出流溪最多步数（42 步 = 1008 格，受 bound5x5 安全内边距 SAFE_5X5_PAD=127 严格限幅于 5×5 窗内，完整跨过结晶盾地 800–1050 格宽分水岭）
    static final double OUT_TRACE_BOUND = 1220.0;
    static final int GP_OUT_STEPS = 15; // 山麓冰川湖终碛溢流溪（15 步 = 360 格）
    static final double GP_OUT_TRACE_BOUND = 460.0;
    static final int SEA_MIN_STEPS = 14;    // 兼容常量：直接入海参考步长（实际入海门控改由连续 Montgomery–Dietrich 最小集水冲刷长度 L_min(R_eff, slope) 驱动）
    static final int ISO_SEA_MIN_STEPS = 8; // 兼容常量：无干流半岛参考步长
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
    static final double P_MIN = 0.14;       // 连续 Fu–Budyko 有效径流起溪光滑起点（R_eff <= 0.14 时 C1 归零，取代旧 0.28 硬悬崖）
    static final double SEEDS_PER_P = 8;    // 每格溪源标度基数（结合连续 Fu–Budyko 径流曲线、坡度与岩性不透水度定起溪密度；见 PARAMETERS.md P-9）
    // 0085：2.0/1.0 → 3.0/1.5（水面 6–9 格宽）——用户"河流/小溪的宽度可以再加宽"
    static final double W0 = 2.25, W1 = 2.25; // 半宽 = W0 + W1·√(上游长/W_LREF)（封顶 1）。0080t 用户"水面得差不多 5 格宽"；0107 原按本溪自身长度的比例渐宽
                                              // （48 格的短溪末端也 9 格宽，像大流量）→ 按离源实际距离 + 已汇入支流总长：短溪 ~4.5 格、长溪/汇流后到 9 格
    static final double W_LREF = 800;   // 0123 只剩蜿蜒幅度的参考半宽用（溪宽改由 Discharge 按流量定）
    static final double W_MAX = 12.0;     // 小溪最大半宽（对齐 0.8.1 河流展宽及河源 D8 真实流量守恒主支溪），查询外扩用
    static final double MEANDER_K = 1.2, MEANDER_A0 = 2.0, MEANDER_SLOPE = 0.012;   // 0107 小溪蜿蜒：幅 (A0 + K·半宽)·平地系数，坡 0.012 时减半
    static final double MEANDER_LAM_BASE = 32, MEANDER_LAM_W = 8;
    static final double MEANDER_MAIN_SHARE = 0.75, MEANDER_HARM_SHARE = 0.25, MEANDER_HARM_RATIO = 0.47;
    static final double D0 = 1.3, D1 = 0.5; // 深：源头 → 汇口（0085：1.0/0.4 → 1.3/0.5，随宽加深）
    static final double WALL = 0.85;         // 岸坡（< 1.0 缓坡防超限）
    static final double MARGIN = 79.0;       // 查询包围盒外扩（79 格：包络 ≥40 格深峡与 W_MAX=12 宽支溪，且严守 5×5 窗界）
    static final double TRACE_BOUND = 996.0;   // 全域统一 5×5 窗可达包络半径（总追迹+海岸延伸 <= 900 + 79 MARGIN + ~17 蜿蜒 = 996 < 2*CELL = 1024）
    static final int MTN_MAX_STEPS = 42;       // 山地溪安全追迹步数（42 * 24 = 1008 格，与 OUT_STEPS=42 同级并受 bound5x5 + SAFE_5X5_PAD 严控于 5×5 窗内）
    static final double MTN_TRACE_BOUND = 1120.0; // 山地溪可达包络半径（<= 1008 + 16 海岸余量 + 79 MARGIN + ~17 蜿蜒）
    static final double SAFE_5X5_PAD = MARGIN + 48.0; // 127 格安全内边距（保证 5×5 查询窗内 [cx-2..cx+3] 外扩与摆动绝不越出 ring<=2 窗）
    static final double HW_MAX_REACH = 420.0;  // 干流源头山区支流最大放源半径
    static final double HW_LOW_REACH = 680.0;  // 河源普通支流实际最大包络（164 + 16*STEP + 132）
    static final double HW_MTN_REACH = 1010.0; // 河源山地支流实际最大包络（350 + 22*STEP + 132）
    static final double MTN_SNOW_P_MIN = 0.145; // 中高海拔冰雪融水起溪有效降水阈值

    /** 一条溪：节点坐标、水位、包围盒。 */
    static final class Creek {
        final State state;
        final double[] xs, zs, lv;
        final double joinLv;      // 汇入的河/湖/海水位（并入别的溪时不用）
        final boolean fromLake;   // 从小湖/冰川湖溢出口接出的出流溪（口部保持足够宽度）
        final double lakeEvapLoss; // 0.5.0 源湖 Budyko P/PET 蒸发损耗分数 ∈ [0, 0.85]
        final double lakeRadius;   // 0.7.0 源湖名义半径（供湖出流溪按集水面积折算初始水量）
        final double headCapLv;    // 若源头为固定水位冰川山麓湖则限定水位上限（否则 NaN）
        double p = 0.5;           // 0123 源格降水 + 山地产流（流量换算用；build 末尾统一赋值）
        double headShareQ = 0.0;  // 河源汇源主溪承接的上游 D8 子流域真实径流份额（ΣheadShareQ = Q_河源）
        final Creek into;         // 并入的溪（本格先追出的，或 0126 更高优先级邻格的终稿溪），否则 null
        final int intoSeg;        // 并入点所在段与段内参数
        final double intoT;
        int cellX, cellZ, idx;    // 0126 本溪的稳定键（所在单元 + 在该单元数组里的序号）；建格时入表前赋值
        final int intoCellX, intoCellZ, intoIdx;   // 0126 并入目标的稳定键（不按对象身份认——缓存可清空重建）
        final double minX, maxX, minZ, maxZ;
        final double[] sx, sz, sp;   // 0096 切角平滑后的几何（查询用）与各点在原折线上的参数（节点序号 + 段内比例）；0107 含蜿蜒偏移
        final double[] cum;          // 0107 原节点离源头的累计长度
        private volatile double[] tribCum;   // 0107 各节点处汇入的支流上游总长（0126 改为首次查宽时按键收集本格 + 低优先级邻格的支流，存前缀和）
        private volatile double[] tribHeadQ; // 汇入本溪的河源主支溪实流量份额前缀和（保证支流合并后仍 ΣQ = Q_河源）
        private volatile double[] eff;
        private volatile float[] slopeInc;
        private volatile float[] smoothSlope;
        private volatile double[] hydroAttrs;
        private volatile HeadMeta headMeta;
        private volatile double karstQ = -1.0;
        final double minRawLv;
        Creek(State state, double[] xs, double[] zs, double[] lv, double joinLv, Creek into, int intoSeg, double intoT, boolean fromLake) {
            this(state, xs, zs, lv, joinLv, into, intoSeg, intoT, fromLake, 0.0, Double.NaN);
        }

        Creek(State state, double[] xs, double[] zs, double[] lv, double joinLv, Creek into, int intoSeg, double intoT, boolean fromLake, double lakeEvapLoss) {
            this(state, xs, zs, lv, joinLv, into, intoSeg, intoT, fromLake, lakeEvapLoss, Double.NaN);
        }

        Creek(State state, double[] xs, double[] zs, double[] lv, double joinLv, Creek into, int intoSeg, double intoT, boolean fromLake, double lakeEvapLoss, double headCapLv) {
            this(state, xs, zs, lv, joinLv, into, intoSeg, intoT, fromLake, lakeEvapLoss, headCapLv, 0.0);
        }

        Creek(State state, double[] xs, double[] zs, double[] lv, double joinLv, Creek into, int intoSeg, double intoT, boolean fromLake, double lakeEvapLoss, double headCapLv, double lakeRadius) {
            this.state = state;
            this.fromLake = fromLake;
            this.lakeEvapLoss = lakeEvapLoss;
            this.headCapLv = headCapLv;
            this.lakeRadius = lakeRadius;
            if (into != null) {   // 0107 并入点落到下游溪蜿蜒后的实际位置（原按其原折线定，蜿蜒后会偏开几格）
                double[] q = into.pointAt(intoSeg + intoT);
                int nPts = xs.length;
                xs[nPts - 1] = q[0]; zs[nPts - 1] = q[1];
                if (nPts >= 3) {
                    int ti0 = Math.min(into.xs.length - 2, Math.max(0, intoSeg));
                    double tx = into.xs[ti0 + 1] - into.xs[ti0];
                    double tz = into.zs[ti0 + 1] - into.zs[ti0];
                    double tl = hypotFast(tx, tz);
                    if (tl > 1e-6) {
                        tx /= tl; tz /= tl;
                        double sxv = xs[nPts - 1] - xs[nPts - 2];
                        double szv = zs[nPts - 1] - zs[nPts - 2];
                        double segLen = hypotFast(sxv, szv);
                        if (segLen > 1e-6 && (sxv * tx + szv * tz) / segLen < 0.25) {
                            xs[nPts - 2] -= tx * (0.35 * segLen);
                            zs[nPts - 2] -= tz * (0.35 * segLen);
                        }
                    }
                }
            }
            this.xs = xs; this.zs = zs; this.lv = lv;
            this.joinLv = joinLv; this.into = into; this.intoSeg = intoSeg; this.intoT = intoT;
            intoCellX = into != null ? into.cellX : 0; intoCellZ = into != null ? into.cellZ : 0; intoIdx = into != null ? into.idx : -1;
            double a = Double.MAX_VALUE, b = -Double.MAX_VALUE, c = Double.MAX_VALUE, d = -Double.MAX_VALUE, mLv = Double.MAX_VALUE;
            for (int i = 0; i < xs.length; i++) {
                a = Math.min(a, xs[i]); b = Math.max(b, xs[i]); c = Math.min(c, zs[i]); d = Math.max(d, zs[i]);
                if (lv[i] < mLv) mLv = lv[i];
            }
            minRawLv = MacroHydro.seaSnap(mLv);
            int n = xs.length;
            cum = new double[n];
            for (int i = 1; i < n; i++) {
                double dxC = xs[i] - xs[i - 1], dzC = zs[i] - zs[i - 1];
                cum[i] = cum[i - 1] + Math.sqrt(dxC * dxC + dzC * dzC);
            }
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
            double f = Math.max(0.0, Math.min(1.0, pp - i));
            double L = cum[i] + (cum[i + 1] - cum[i]) * f;
            double[] tc = tribCum();
            double s = f * f * (3.0 - 2.0 * f);
            double t0 = tc[i], t1 = tc[Math.min(n - 1, i + 1)];
            return L + t0 + (t1 - t0) * s;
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
            double[] tq = new double[n];
            int r = rank(state, cellX, cellZ);
            double bx0 = minX + MARGIN - MERGE_D, bx1 = maxX - MARGIN + MERGE_D;
            double bz0 = minZ + MARGIN - MERGE_D, bz1 = maxZ - MARGIN + MERGE_D;
            int mask = 0;
            int unbuilt = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = cellX + dx, nz = cellZ + dz;
                    if (rank(state, nx, nz) >= r) continue;
                    if (!canCellReachBox(state, nx, nz, bx0, bx1, bz0, bz1)) continue;
                    int bit = 1 << ((dz + 1) * 3 + (dx + 1));
                    mask |= bit;
                    if (state.cells.get(HashKeys.of(nx, nz)) == null) unbuilt |= bit;
                }
            }
            if (unbuilt != 0) {
                int start = (int) ((Thread.currentThread().getId() * 7L) & 0x7FFFFFFFL) % 9;
                for (int rr = r - 1; rr >= 0; rr--) {
                    for (int step = 0; step < 9; step++) {
                        int idx9 = (start + step) % 9;
                        int bit = 1 << idx9;
                        if ((unbuilt & bit) == 0) continue;
                        int nx = cellX + (idx9 % 3) - 1, nz = cellZ + (idx9 / 3) - 1;
                        if (rank(state, nx, nz) != rr) continue;
                        long nk = HashKeys.of(nx, nz);
                        if (state.cells.get(nk) == null && !state.cellInFlight.containsKey(nk)) {
                            creeksOf(state, nx, nz);
                        }
                    }
                }
            }
            collectTribs(t, tq, creeksOf(state, cellX, cellZ));
            if (mask != 0) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int bit = 1 << ((dz + 1) * 3 + (dx + 1));
                        if ((mask & bit) != 0) {
                            collectTribs(t, tq, creeksOf(state, cellX + dx, cellZ + dz));
                        }
                    }
                }
            }
            for (int k = 1; k < n; k++) {
                t[k] += t[k - 1];
                tq[k] += tq[k - 1];
            }
            tribHeadQ = tq;
            tribCum = t;
            return t;
        }

        private void collectTribs(double[] t, double[] tq, Creek[] cs) {
            for (Creek d : cs) {
                if (d.into == null || d.intoIdx != idx || d.intoCellX != cellX || d.intoCellZ != cellZ) continue;
                int kNode = Math.min(t.length - 1, d.intoSeg + (d.intoT > 0.5 ? 1 : 0));
                t[kNode] += d.totalUp();
                double dhq = d.totalHeadQ();
                if (dhq > 0.0) tq[kNode] += dhq;
            }
        }

        double totalHeadQ() {
            tribCum();
            double[] tq = tribHeadQ;
            return headShareQ + (tq != null && tq.length > 0 ? tq[tq.length - 1] : 0.0);
        }

        private double tribHeadQAt(double pp) {
            tribCum();
            double[] tq = tribHeadQ;
            if (tq == null || tq.length == 0) return 0.0;
            int n = tq.length, i = Math.min(n - 2, Math.max(0, (int) pp));
            double f = Math.max(0.0, Math.min(1.0, pp - i));
            double s = f * f * (3.0 - 2.0 * f);
            double q0 = tq[i], q1 = tq[Math.min(n - 1, i + 1)];
            return q0 + (q1 - q0) * s;
        }

        double dischargeAt(double pp) {
            int n = cum.length, i = Math.min(n - 2, Math.max(0, (int) pp));
            double f = Math.max(0.0, Math.min(1.0, pp - i));
            double selfLen = cum[i] + (cum[i + 1] - cum[i]) * f;
            double L = upLen(pp);
            double qLen = q(L);
            double qHeadSelf = 0.0;
            if (headShareQ > 0.0) {
                double uSelf = Math.max(0.0, Math.min(1.0, selfLen / Math.max(1.0, cum[n - 1])));
                qHeadSelf = headShareQ * (0.06 + 0.94 * Math.pow(uSelf, 1.25));
            }
            double tqAt = tribHeadQAt(pp);
            double qFlow = (qHeadSelf > 0.0 || tqAt > 0.0) ? Math.max(qLen, qHeadSelf + tqAt) : qLen;
            return (qFlow + lakeBaseQ()) * flowScale() + karstBaseQ();
        }

        private double[] hydroAttrs() {
            double[] h = hydroAttrs;
            if (h != null) return h;
            int mid = xs.length / 2;
            double mx = xs[mid], mz = zs[mid];
            double[] rg = com.wegener.terrain.Relief.geology(mx, mz);
            double rh = Math.max(0.0, Math.min(1.0, (1.0 - rg[13]) * 0.72 + rg[12] * 0.18 + rg[15] * 0.15));
            double tM = rg[5];
            double pM = rg[6];
            double veg = sstep01((pM - 0.14) / 0.34) * sstep01((tM + 4.0) / 10.0);
            double wet = 0.65 * sstep01((pM - 0.42) / 0.30) * sstep01((tM + 1.0) / 8.0)
                * (1.0 - sstep01((lv[mid] - SEA - 12.0) / 20.0));
            int mcx = Math.floorDiv((int) Math.floor(mx), CELL);
            int mcz = Math.floorDiv((int) Math.floor(mz), CELL);
            double sedCell = Math.max(0.0, MacroHydro.cellSedFlux(mcx, mcz));
            h = new double[]{rh, veg, wet, sedCell};
            hydroAttrs = h;
            return h;
        }

        /** 喀斯特暗河涌泉基准实流量 Q_karst（统一走 Discharge(Q, S) 定宽深，消除涌泉口与下游溪道宽度台阶）。 */
        double karstBaseQ() {
            double k = karstQ;
            if (k >= 0.0) return k;
            if (fromLake) {
                karstQ = 0.0;
                return 0.0;
            }
            double[] geo = com.wegener.terrain.Geology.at(xs[0], zs[0]);
            if (geo[com.wegener.terrain.Geology.CARBONATE] < 0.28 || geo[com.wegener.terrain.Geology.VOLC] >= 0.30) {
                karstQ = 0.0;
                return 0.0;
            }
            HeadMeta hm = headMeta();
            k = hm.kind == Drainage.HEAD_KARST_CAVE
                ? Math.max(0.35, 0.14 * Math.max(5.0, hm.poolR) * Math.max(0.45, p))
                : 0.0;
            karstQ = k;
            return k;
        }

        /** 外流湖上游集水区基准流量（按湖沼学典型集水面积比 D_R ≈ 16 折算 A_catch = 16·π·R²，再经 flowScale 扣减湖面 Budyko 蒸发损耗）。 */
        double lakeBaseQ() {
            if (!fromLake || lakeRadius <= 0.0) return 0.0;
            return Math.max(0.0, p) * (16.0 * Math.PI * lakeRadius * lakeRadius / (256.0 * 256.0));
        }

        double karstExitHalfW() {
            return karstBaseQ() > 0.0 ? halfWidth(0.0) : 0.0;
        }

        double halfWidth(double pp) {
            double L = upLen(pp);
            double kbq = karstBaseQ();
            double qq = dischargeAt(pp);
            double slp = smoothSlopeAt(pp);
            double[] ha = hydroAttrs();
            double sedEff = ha[3] * (0.35 + 0.65 * sstep01(qq / 3.0));
            double n = com.wegener.hydro.Discharge.bedRoughness(slp, ha[0], ha[2], qq);
            double rW = com.wegener.hydro.Discharge.aspectRatioRW(ha[0], sedEff, ha[1]);
            double fullW = com.wegener.hydro.Discharge.manningHalfWidth(qq, slp, n, rW);
            if (kbq > 0.0) return Math.min(W_MAX, fullW);
            if (fromLake) {
                if (lakeRadius > 0.0) return Math.min(W_MAX, fullW);
                double fL = sstep01(L / 90.0);
                double wMin = Math.min(2.2, fullW);
                return Math.min(W_MAX, wMin + (fullW - wMin) * fL);
            }
            double taperSpan = headShareQ > 0.0 ? Math.min(145.0, Math.max(24.0, 0.75 * cum[cum.length - 1])) : 145.0;
            double u = Math.max(0.0, Math.min(1.0, L / taperSpan));
            double fU = 0.20 * u + 0.80 * sstep01(u);
            double wMin = Math.min(0.92, fullW);
            return Math.min(W_MAX, wMin + (fullW - wMin) * fU);
        }

        double depthAt(double pp) {
            double L = upLen(pp);
            double kbq = karstBaseQ();
            double qq = dischargeAt(pp);
            double slp = smoothSlopeAt(pp);
            double[] ha = hydroAttrs();
            double sedEff = ha[3] * (0.35 + 0.65 * sstep01(qq / 3.0));
            double n = com.wegener.hydro.Discharge.bedRoughness(slp, ha[0], ha[2], qq);
            double rW = com.wegener.hydro.Discharge.aspectRatioRW(ha[0], sedEff, ha[1]);
            double fullD = com.wegener.hydro.Discharge.thalwegDepth(
                com.wegener.hydro.Discharge.manningMeanDepth(qq, slp, n, rW));
            if (kbq > 0.0) return fullD;
            if (fromLake) {
                if (lakeRadius > 0.0) return fullD;
                double fL = sstep01(L / 90.0);
                return fullD * (0.85 + 0.15 * fL);
            }
            double taperSpan = headShareQ > 0.0 ? Math.min(145.0, Math.max(24.0, 0.75 * cum[cum.length - 1])) : 145.0;
            double u = Math.max(0.0, Math.min(1.0, L / taperSpan));
            double fU = 0.20 * u + 0.80 * sstep01(u);
            return fullD * (0.75 + 0.25 * fU);
        }

        /** 0123 上游长度 → 流量（Hack 定律，同河流的流量单位与宽深定律）。 */
        double q(double upLen) {
            return com.wegener.hydro.Discharge.fromLength(upLen, p);
        }

        double flowScale() {
            return fromLake ? Math.max(0.15, 1.0 - 0.55 * lakeEvapLoss) : 1.0;
        }

        double outletDischarge() {
            double qEnd = Math.max(q(totalUp()), totalHeadQ());
            return (qEnd + lakeBaseQ()) * flowScale() + karstBaseQ();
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
        private static final double[] INVALID_EFF = new double[0];

        boolean isStage2Invalid() {
            return eff().length == 0;
        }

        private boolean passesStage2Geometry(double[] gs, double end) {
            int n = xs.length;
            if (n < 2) return true;
            int iStart = fromLake ? 1 : 0;
            int iEnd = (into == null && n >= 3) ? n - 2 : n - 1;
            if (iEnd < iStart) return true;
            boolean alpineHead = gs[iStart] >= 150.0;
            double bfTol = alpineHead ? 1.0 : 2.0;
            double cutLim = 12.0;
            double bfRunMin = Double.POSITIVE_INFINITY;
            double bfFirstLand = Double.NaN, bfLastLand = Double.NaN;
            for (int i = iStart; i <= iEnd; i++) {
                double bf = gs[i];
                boolean inMacroWater = !Double.isNaN(MacroHydro.waterLevelRaw(xs[i], zs[i]));
                if (!inMacroWater) {
                    if (Double.isNaN(bfFirstLand)) {
                        bfFirstLand = bf;
                        if (!fromLake && end > SEA + 0.5 && bf < end + INSET) return false;
                    }
                    bfLastLand = bf;
                    if (end > SEA + 0.5 && bf < end - bfTol) return false;
                    if (bf < bfRunMin) {
                        bfRunMin = bf;
                    } else if (bf - bfRunMin > cutLim) {
                        return false;
                    }
                }
            }
            if (Double.isFinite(bfFirstLand) && Double.isFinite(bfLastLand) && bfLastLand > bfFirstLand + 2.0) {
                return false;
            }
            if (!fromLake && gs[1] > gs[0] + 0.5 && estimateKarstBaseQ(gs[0]) <= 0.0) {
                double hdx = xs[1] - xs[0], hdz = zs[1] - zs[0];
                double hdl = hypotFast(hdx, hdz);
                if (hdl > 1e-6) {
                    double hBack16 = MacroErosion.baseFinal(xs[0] - 16.0 * hdx / hdl, zs[0] - 16.0 * hdz / hdl);
                    if (hBack16 < gs[0] - 4.0) return false;
                }
            }
            return true;
        }

        double[] eff() {
            double[] e = eff;
            if (e != null) return e;
            if (into != null && into.isStage2Invalid()) {
                this.eff = INVALID_EFF;
                return INVALID_EFF;
            }
            double[] tc = tribCum();
            double[] tq = tribHeadQ;
            double rawJoin = (joinLv > SEA && joinLv < SEA + 2.0) ? (SEA + 1.0 + 0.5 * (joinLv - SEA)) : joinLv;
            double end = into != null ? into.rawLevelAt(intoSeg, intoT) : rawJoin;
            if (!Double.isFinite(end)) {
                this.eff = INVALID_EFF;
                return INVALID_EFF;
            }
            return effSlow(end, tc, tq);
        }

        /** 无锁无 eff() 递归的追踪期近似水位下界（供 trace() 内 headCapLv 检验，杜绝 cellInFlight 死锁与 P6 序依赖）。 */
        double approxLevelAt(int seg, double t) {
            int i = Math.min(lv.length - 2, Math.max(0, seg));
            double v = lv[i] + (lv[i + 1] - lv[i]) * t;
            double rawJoin = (joinLv > SEA && joinLv < SEA + 2.0) ? (SEA + 1.0 + 0.5 * (joinLv - SEA)) : joinLv;
            double end = into != null ? into.approxLevelAt(intoSeg, intoT) : rawJoin;
            return Math.max(v, end);
        }

        /** 无递归喀斯特涌泉基准流量估算（与 headMeta/karstBaseQ 同判据，不回调 headMeta/eff/creeksOf）。 */
        private double estimateKarstBaseQ(double h0) {
            if (fromLake || h0 < SEA + 7.0) return 0.0;
            double hx = xs[0], hz = zs[0];
            double[] geo = com.wegener.terrain.Geology.at(hx, hz);
            if (geo[com.wegener.terrain.Geology.CARBONATE] < 0.28 || geo[com.wegener.terrain.Geology.VOLC] >= 0.30) {
                return 0.0;
            }
            double dx = sx.length > 1 ? sx[1] - sx[0] : (xs.length > 1 ? xs[1] - xs[0] : 1.0);
            double dz = sx.length > 1 ? sz[1] - sz[0] : (zs.length > 1 ? zs[1] - zs[0] : 0.0);
            double dl = Math.sqrt(dx * dx + dz * dz);
            double ux = dl > 1e-9 ? -dx / dl : -1.0;
            double uz = dl > 1e-9 ? -dz / dl : 0.0;
            double lvEst = Math.min(lv[0], h0 - INSET);
            if (lvEst < SEA + 2.5) return 0.0;
            double hBack14 = MacroErosion.baseFinal(hx + 14.0 * ux, hz + 14.0 * uz);
            double hBack24 = MacroErosion.baseFinal(hx + 24.0 * ux, hz + 24.0 * uz);
            if (hBack14 >= lvEst + 3.6 && hBack24 >= lvEst + 4.8) {
                double baseR = 5.8 + 2.6 * sstep01((hBack24 - lvEst - 6.0) / 14.0);
                return Math.max(0.35, 0.14 * Math.max(5.0, baseR) * Math.max(0.45, p));
            }
            return 0.0;
        }

        private synchronized double[] effSlow(double end, double[] tc, double[] tq) {
            double[] e = eff;
            if (e != null) return e;
            int n = xs.length;
            e = new double[n];
            double[] gs = new double[n];
            boolean seaMouth = into == null && Math.abs(joinLv - SEA) < 0.05;
            for (int i = 0; i < n; i++) {
                double g0 = MacroErosion.baseFinal(xs[i], zs[i]);
                if (seaMouth && g0 < 215.0) {
                    g0 = CoastalDynamics.seaCliffEffectiveGround(xs[i], zs[i], g0);
                }
                gs[i] = g0;
            }
            // Stage-2 惰性低向高倒汇/穿岭/崖边反爬兜底剔除（高山已直接沿 Stage-2 追踪，此处作重力与背崖安全网，放行已入河/湖深槽的汇口末节点）
            if (!passesStage2Geometry(gs, end)) {
                this.eff = INVALID_EFF;
                return INVALID_EFF;
            }
            double[] rawSlp = new double[n];
            for (int i = 0; i < n; i++) {
                int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
                double segLen = Math.max(12.0, cum[i1] - cum[i0]);
                rawSlp[i] = Math.max(0.0, (gs[i0] - gs[i1]) / segLen);
            }
            float[] sIncArr = new float[n];
            double[] gCross = new double[n];
            double[] dynCut = new double[n];
            double[] dynInsetArr = new double[n];
            double[] ha = hydroAttrs();
            double lkBaseQ = lakeBaseQ();
            double kBaseQ = estimateKarstBaseQ(gs[0]);
            double fScale = flowScale();
            double taperSpan = headShareQ > 0.0 ? Math.min(145.0, Math.max(24.0, 0.75 * cum[n - 1])) : 145.0;
            for (int i = 0; i < n; i++) {
                double slp = n == 1 ? 0.0
                    : (i == 0 ? 0.7 * rawSlp[0] + 0.3 * rawSlp[1]
                    : i == n - 1 ? 0.3 * rawSlp[n - 2] + 0.7 * rawSlp[n - 1]
                    : 0.25 * rawSlp[i - 1] + 0.5 * rawSlp[i] + 0.25 * rawSlp[i + 1]);
                int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
                double tx = xs[i1] - xs[i0], tz = zs[i1] - zs[i0];
                double tl = Math.sqrt(tx * tx + tz * tz);
                double nx = tl > 1e-9 ? -tz / tl : 0.0;
                double nz = tl > 1e-9 ? tx / tl : 1.0;
                double Li = cum[i] + (tc != null && i < tc.length ? tc[i] : 0.0);
                double qLen = q(Li);
                double qHeadSelf = headShareQ > 0.0
                    ? headShareQ * (0.06 + 0.94 * Math.pow(Math.max(0.0, Math.min(1.0, cum[i] / Math.max(1.0, cum[n - 1]))), 1.25))
                    : 0.0;
                double tqAt = (tq != null && i < tq.length) ? tq[i] : 0.0;
                double qFlow = (qHeadSelf > 0.0 || tqAt > 0.0) ? Math.max(qLen, qHeadSelf + tqAt) : qLen;
                double qi = (qFlow + lkBaseQ) * fScale + kBaseQ;
                double sedEffi = ha[3] * (0.35 + 0.65 * sstep01(qi / 3.0));
                double ni = com.wegener.hydro.Discharge.bedRoughness(slp, ha[0], ha[2], qi);
                double rWi = com.wegener.hydro.Discharge.aspectRatioRW(ha[0], sedEffi, ha[1]);
                double fullW = com.wegener.hydro.Discharge.manningHalfWidth(qi, slp, ni, rWi);
                double estW;
                if (kBaseQ > 0.0 || (fromLake && lakeRadius > 0.0)) {
                    estW = Math.min(W_MAX, fullW);
                } else if (fromLake) {
                    double wMin = Math.min(2.2, fullW);
                    estW = Math.min(W_MAX, wMin + (fullW - wMin) * sstep01(Li / 90.0));
                } else {
                    double uW = Math.max(0.0, Math.min(1.0, Li / taperSpan));
                    double wMin = Math.min(0.92, fullW);
                    estW = Math.min(W_MAX, wMin + (fullW - wMin) * (0.20 * uW + 0.80 * sstep01(uW)));
                }
                double ws = Math.min(W_MAX, Math.max(estW, Math.min(7.0, 1.3 + 4.0 * sstep01(Li / 145.0)))) + 1.5;
                double h1c = com.wegener.terrain.macro.MacroTerrain.height(xs[i], zs[i]);
                double h1L = com.wegener.terrain.macro.MacroTerrain.height(xs[i] + ws * nx, zs[i] + ws * nz);
                double h1R = com.wegener.terrain.macro.MacroTerrain.height(xs[i] - ws * nx, zs[i] - ws * nz);
                double gc, cSlp;
                if (slp < 0.012 && Math.abs(h1c - gs[i]) < 2.5 && Math.abs(h1L - h1R) < 0.8 && Math.min(h1L, h1R) >= h1c - 0.8) {
                    gc = Math.min(gs[i], gs[i] + Math.min(h1L, h1R) - h1c);
                    cSlp = Math.abs(h1L - h1R) / (2.0 * ws);
                } else {
                    double gL = MacroErosion.baseFinal(xs[i] + ws * nx, zs[i] + ws * nz);
                    double gR = MacroErosion.baseFinal(xs[i] - ws * nx, zs[i] - ws * nz);
                    // 同时探测水缘外 3.5 格处侧坡高度，防止陡山腰侧向落差迫使 applyBankSealing 垫出 ≥4 格挡水壁
                    double wsOut = ws + 3.5;
                    double gL2 = MacroErosion.baseFinal(xs[i] + wsOut * nx, zs[i] + wsOut * nz);
                    double gR2 = MacroErosion.baseFinal(xs[i] - wsOut * nx, zs[i] - wsOut * nz);
                    double gSideMin = Math.min(Math.min(gL, gR), Math.min(gL2, gR2) + 1.2);
                    double maxDrop = Math.min(11.0, Math.max(5.5, ws * 1.45));
                    gc = Math.max(gs[i] - maxDrop, Math.min(gs[i], gSideMin));
                    cSlp = Math.abs(gL - gR) / (2.0 * ws);
                }
                gCross[i] = gc;
                float si;
                double seaRamp = sstep01((gc - SEA - 0.8) / 2.5);
                if (fromLake && i == 0) {
                    si = 0.0f;
                    dynInsetArr[i] = INSET;
                } else {
                    si = (float) (Math.max(sstep01((slp - 0.012) / 0.036), sstep01((cSlp - 0.060) / 0.105)) * seaRamp);
                    dynInsetArr[i] = INSET + 0.45 * seaRamp + 1.15 * si;
                }
                sIncArr[i] = si;
                dynCut[i] = LOCAL_CUT + 3.2 * si;
            }
            boolean cutCoastBar = false;
            if (into == null && Math.abs(joinLv - SEA) < 0.05) {
                int iCoast = -1;
                for (int i = n - 1; i >= 0; i--) {
                    if (gs[i] >= SEA) { iCoast = i; break; }
                }
                if (iCoast >= 0) {
                    int iBack = iCoast;
                    while (iBack > 0 && cum[iCoast] - cum[iBack] < 24.0) iBack--;
                    double drop = gs[iBack] - SEA;
                    double lenSpan = Math.max(12.0, cum[iCoast] - cum[iBack]);
                    // 缓/中坡及低海蚀崖（<70.5，对齐 MacroHydro 悬谷门槛）切穿平顺入海；高陡海蚀崖（>=70.5）保持崖顶悬谷水头，交由瀑布跌入大海
                    if (drop < 7.5 && drop / lenSpan < 0.34) cutCoastBar = true;
                }
            }
            double run = Double.MAX_VALUE;
            double totLen = cum[n - 1];
            for (int i = 0; i < n; i++) {
                double localCut = dynCut[i];
                double lvFloor = Math.min(lv[i] - 1.05 * sIncArr[i], gCross[i] - dynInsetArr[i]);
                if (cutCoastBar) {
                    double rem = totLen - cum[i];
                    localCut += 4.5 * sstep01((64.0 - rem) / 48.0);
                    if (gs[i] < SEA + 2.2) lvFloor = Math.min(lvFloor, SEA);
                }
                double cand = Math.max(lvFloor, Math.min(gs[i], gCross[i]) - localCut);
                if (sIncArr[i] > 0.05 && gs[i] > SEA + 0.5) {
                    double hugCeil = Math.min(gs[i] - 0.25, gCross[i] + 0.85);
                    if (cand > hugCeil) {
                        double hugW = sstep01((sIncArr[i] - 0.05) / 0.25) * sstep01((gs[i] - (SEA + 0.5)) / 2.0);
                        cand = cand + (hugCeil - cand) * hugW;
                    }
                }
                run = Math.min(run, cand);
                if (i == 0 && Double.isFinite(headCapLv)) run = Math.min(run, headCapLv);
                e[i] = Math.max(run, end);
            }
            float[] ss = new float[n];
            if (n > 1) {
                double[] segSlp = new double[n - 1];
                for (int i = 0; i < n - 1; i++) {
                    double dLv = Math.max(0.0, MacroHydro.seaSnap(e[i]) - MacroHydro.seaSnap(e[i + 1]));
                    double sRaw = dLv / Math.max(4.0, cum[i + 1] - cum[i]);
                    segSlp[i] = Math.min(com.wegener.hydro.Discharge.S_MAX, sRaw);
                }
                for (int i = 0; i < n; i++) {
                    double sNode = i == 0 ? segSlp[0]
                        : (i == n - 1 ? segSlp[n - 2] : 0.5 * (segSlp[i - 1] + segSlp[i]));
                    ss[i] = (float) sNode;
                }
                float[] ss0 = ss.clone();
                for (int i = 0; i < n; i++) {
                    double sL = i > 0 ? ss0[i - 1] : ss0[i];
                    double sR = i + 1 < n ? ss0[i + 1] : ss0[i];
                    ss[i] = (float) (0.25 * sL + 0.5 * ss0[i] + 0.25 * sR);
                }
            }
            this.smoothSlope = ss;
            this.slopeInc = sIncArr;
            this.eff = e;
            return e;
        }

        double smoothSlopeAt(double pp) {
            float[] ss = this.smoothSlope;
            if (ss == null) {
                eff();
                ss = this.smoothSlope;
            }
            if (ss == null || ss.length == 0) return com.wegener.hydro.Discharge.S_REF;
            int n = ss.length;
            if (n == 1) return ss[0];
            int i = Math.min(n - 2, Math.max(0, (int) pp));
            double f = Math.max(0.0, Math.min(1.0, pp - i));
            return ss[i] + (ss[i + 1] - ss[i]) * f;
        }

        double levelAt(int seg, double t) {
            double[] e = eff();
            if (e.length < 2) return Double.NaN;
            int i = Math.min(seg, e.length - 2);
            return MacroHydro.seaSnap(e[i] + (e[i + 1] - e[i]) * t);
        }

        double rawLevelAt(int seg, double t) {
            double[] e = eff();
            if (e.length < 2) return Double.NaN;
            int i = Math.min(seg, e.length - 2);
            return e[i] + (e[i + 1] - e[i]) * t;
        }

        double waterSlopeAt(int seg) {
            return waterSlopeAt(seg, 0.5);
        }

        double waterSlopeAt(int seg, double t) {
            double[] e = eff();
            if (e.length < 2) return 0.0;
            int lastSeg = e.length - 2;
            int i = Math.min(seg, lastSeg);
            double sCur = Math.max(0.0, (MacroHydro.seaSnap(e[i]) - MacroHydro.seaSnap(e[i + 1])) / Math.max(4.0, cum[i + 1] - cum[i]));
            if (t < 0.5 && i > 0) {
                double sPrev = Math.max(0.0, (MacroHydro.seaSnap(e[i - 1]) - MacroHydro.seaSnap(e[i])) / Math.max(4.0, cum[i] - cum[i - 1]));
                return sPrev + (sCur - sPrev) * (t + 0.5);
            }
            if (t > 0.5 && i < lastSeg) {
                double sNext = Math.max(0.0, (MacroHydro.seaSnap(e[i + 1]) - MacroHydro.seaSnap(e[i + 2])) / Math.max(4.0, cum[i + 2] - cum[i + 1]));
                return sCur + (sNext - sCur) * (t - 0.5);
            }
            return sCur;
        }

        double slopeIncAt(int seg, double t) {
            float[] s = this.slopeInc;
            if (s == null) {
                eff();
                s = this.slopeInc;
            }
            if (s == null || s.length < 2) return 0.0;
            int i = Math.min(seg, s.length - 2);
            return s[i] + (s[i + 1] - s[i]) * t;
        }

        private boolean hasHeadTributary() {
            int maxHeadSeg = cum.length - 1;
            for (Creek d : creeksOf(state, cellX, cellZ)) {
                if (d.into != null && d.intoIdx == idx && d.intoCellX == cellX && d.intoCellZ == cellZ
                        && Math.min(maxHeadSeg, d.intoSeg + (d.intoT > 0.5 ? 1 : 0)) == 0) {
                    return true;
                }
            }
            int r = rank(state, cellX, cellZ);
            double hx = xs[0], hz = zs[0];
            int mask = 0;
            int unbuilt = 0;
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = cellX + dx, nz = cellZ + dz;
                    if (rank(state, nx, nz) >= r) continue;
                    if (!canCellReach(state, nx, nz, hx, hz, 16.0)) continue;
                    int bit = 1 << ((dz + 2) * 5 + (dx + 2));
                    mask |= bit;
                    if (state.cells.get(HashKeys.of(nx, nz)) == null) unbuilt |= bit;
                }
            }
            if (unbuilt != 0) {
                int start = (int) ((Thread.currentThread().getId() * 7L) & 0x7FFFFFFFL) % 25;
                for (int rr = r - 1; rr >= 0; rr--) {
                    for (int step = 0; step < 25; step++) {
                        int idx25 = (start + step) % 25;
                        int bit = 1 << idx25;
                        if ((unbuilt & bit) == 0) continue;
                        int nx = cellX + (idx25 % 5) - 2, nz = cellZ + (idx25 / 5) - 2;
                        if (rank(state, nx, nz) != rr) continue;
                        long nk = HashKeys.of(nx, nz);
                        if (state.cells.get(nk) == null && !state.cellInFlight.containsKey(nk)) {
                            creeksOf(state, nx, nz);
                        }
                    }
                }
            }
            if (mask != 0) {
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int bit = 1 << ((dz + 2) * 5 + (dx + 2));
                        if ((mask & bit) == 0) continue;
                        for (Creek d : creeksOf(state, cellX + dx, cellZ + dz)) {
                            if (d.into != null && d.intoIdx == idx && d.intoCellX == cellX && d.intoCellZ == cellZ
                                    && Math.min(maxHeadSeg, d.intoSeg + (d.intoT > 0.5 ? 1 : 0)) == 0) {
                                return true;
                            }
                        }
                    }
                }
            }
            return false;
        }

        HeadMeta headMeta() {
            HeadMeta hm = headMeta;
            if (hm != null) return hm;
            // 锁外先判源头支流归属并算有效水位，避免持有 this 锁期间触发跨单元 creeksOf
            boolean headTrib = !fromLake && hasHeadTributary();
            double[] e = eff();
            synchronized (this) {
                hm = this.headMeta;
                if (hm != null) return hm;
                if (e.length == 0) {
                    hm = new HeadMeta(Drainage.HEAD_RILL, xs[0], zs[0], 1.0, 0.0, lv[0], 0.0, 0.0);
                    this.headMeta = hm;
                    return hm;
                }
                double hx = xs[0], hz = zs[0], lv0 = e[0];
                double dx = sx.length > 1 ? sx[1] - sx[0] : (xs.length > 1 ? xs[1] - xs[0] : 1.0);
                double dz = sx.length > 1 ? sz[1] - sz[0] : (zs.length > 1 ? zs[1] - zs[0] : 0.0);
                double dl = Math.sqrt(dx * dx + dz * dz);
                double dx0 = dl > 1e-9 ? dx / dl : 1.0;
                double dz0 = dl > 1e-9 ? dz / dl : 0.0;
                double ux = -dx0, uz = -dz0;
                if (fromLake) {
                    hm = new HeadMeta(Drainage.HEAD_LAKE, hx, hz, dx0, dz0, lv0, 0.0, 0.0);
                    this.headMeta = hm;
                    return hm;
                }
                if (headTrib) {
                    hm = new HeadMeta(Drainage.HEAD_RILL, hx, hz, dx0, dz0, lv0, 0.0, 0.0);
                    this.headMeta = hm;
                    return hm;
                }
                double h0 = MacroErosion.baseFinal(hx, hz);
                double hBack14 = MacroErosion.baseFinal(hx + 14.0 * ux, hz + 14.0 * uz);
                double hBack24 = MacroErosion.baseFinal(hx + 24.0 * ux, hz + 24.0 * uz);
                double upSlope = Math.max(0.0, (hBack14 - h0) / 14.0);
                int kind;
                double baseR = 0.0;
                if (lv0 < SEA + 2.5) {
                    kind = Drainage.HEAD_RILL;
                } else {
                    double[] geo = com.wegener.terrain.Geology.at(hx, hz);
                    double temp = MacroClimate.temperature(hx, hz);
                    double precip = MacroClimate.precipitation(hx, hz);
                    if (geo[com.wegener.terrain.Geology.CARBONATE] >= 0.28
                            && geo[com.wegener.terrain.Geology.VOLC] < 0.30
                            && hBack14 >= lv0 + 3.6 && hBack24 >= lv0 + 4.8
                            && h0 >= SEA + 7.0) {
                        kind = Drainage.HEAD_KARST_CAVE;
                        baseR = 5.8 + 2.6 * sstep01((hBack24 - lv0 - 6.0) / 14.0);
                    } else if (isGlacialHead(hx, hz, h0, temp)) {
                        kind = Drainage.HEAD_GLACIAL;
                        baseR = 2.9;
                    } else if (upSlope < 0.035 && h0 < 115.0 && precip >= 0.30) {
                        kind = Drainage.HEAD_MARSH;
                        baseR = 4.6;
                    } else {
                        kind = Drainage.HEAD_SPRING;
                        baseR = 2.6;
                    }
                }
                double poolR = baseR;
                if (baseR > 0.0) {
                    double bx = hx + 0.5 * ux, bz = hz + 0.5 * uz;
                    double rCheck = kind == Drainage.HEAD_KARST_CAVE ? Math.min(baseR, 6.2) + 1.0 : baseR + 1.0;
                    double minRim = Double.MAX_VALUE;
                    for (int k = 0; k < 8; k++) {
                        double ang = k * (Math.PI * 0.25);
                        double cx = Math.cos(ang), cz = Math.sin(ang);
                        if (cx * dx0 + cz * dz0 > 0.45) continue;
                        minRim = Math.min(minRim, MacroErosion.baseFinal(bx + rCheck * cx, bz + rCheck * cz));
                    }
                    double clearance = minRim - lv0;
                    if (clearance < 0.3) {
                        poolR = 0.0;
                    } else if (clearance < 1.1) {
                        double floorR = kind == Drainage.HEAD_KARST_CAVE ? 3.5 : 1.4;
                        poolR = Math.max(floorR, baseR * ((clearance - 0.3) / 0.8));
                    }
                }
                hm = new HeadMeta(kind, hx, hz, dx0, dz0, lv0, poolR, upSlope);
                this.headMeta = hm;
                return hm;
            }
        }
    }

    private static boolean isGlacialHead(double hx, double hz, double h0, double temp) {
        if (temp >= 3.5) return false;
        if (h0 >= 145.0 && temp < 1.5 && MacroClimate.lgmGlacierMassBalance(hx, hz, h0) > 0.0) return true;
        if (MacroHydro.iceFluxAt(hx, hz) >= 1.0) return true;
        return MountainFastScape.macroIceFluxAt(hx, hz) >= 12.0;
    }

    private static final class HeadMeta {
        final int kind;
        final double hx, hz, dx0, dz0, lv0, poolR, upSlope;
        HeadMeta(int kind, double hx, double hz, double dx0, double dz0, double lv0, double poolR, double upSlope) {
            this.kind = kind; this.hx = hx; this.hz = hz;
            this.dx0 = dx0; this.dz0 = dz0; this.lv0 = lv0;
            this.poolR = poolR; this.upSlope = upSlope;
        }
    }

    private static final class VerifiedSeed {
        static final VerifiedSeed INVALID = new VerifiedSeed(false, 0, 0, 0);
        final boolean valid;
        final double sx, sz, reach, dnCos, dnSin, dnMaxProj;
        VerifiedSeed(boolean valid, double sx, double sz, double reach) {
            this(valid, sx, sz, reach, 0.0, 0.0, Double.POSITIVE_INFINITY);
        }
        VerifiedSeed(boolean valid, double sx, double sz, double reach,
                     double dnCos, double dnSin, double dnMaxProj) {
            this.valid = valid; this.sx = sx; this.sz = sz; this.reach = reach;
            this.dnCos = dnCos; this.dnSin = dnSin; this.dnMaxProj = dnMaxProj;
        }
    }

    private static final class SeedEntry {
        final double initX, initZ, initReach;
        final Ponds.RawCell pondCell;
        final int gx, gz, idx, kind;
        volatile VerifiedSeed verified;

        SeedEntry(double sx, double sz, double reach) {
            this.initX = sx; this.initZ = sz; this.initReach = reach;
            this.pondCell = null;
            this.gx = 0; this.gz = 0; this.idx = 0; this.kind = -1;
        }

        SeedEntry(double initX, double initZ, double initReach, Ponds.RawCell pondCell, int gx, int gz, int idx, int kind) {
            this.initX = initX; this.initZ = initZ; this.initReach = initReach;
            this.pondCell = pondCell;
            this.gx = gx; this.gz = gz; this.idx = idx; this.kind = kind;
        }

        VerifiedSeed verify(State st) {
            VerifiedSeed v = verified;
            if (v != null) return v;
            synchronized (this) {
                v = verified;
                if (v != null) return v;
                if (kind < 0) {
                    // 纯宏观零水文无损预筛（绝不回调 MacroHydro.channelAt 以免在远格误建 7×7 水文窗）：
                    // 真海域（MacroTerrain.height < SEA - 0.5）、多孔活火山上部及退蚀海崖波切台在 trace 入口必拒，直接标无效。
                    double[] cr5V = cellMemo(st).cr5;
                    double initH = com.wegener.terrain.macro.MacroTerrain.height(initX, initZ);
                    if (initH < SEA - 0.5
                            || com.wegener.terrain.macro.MacroTerrain.isPorousActiveVolcanoUpper(initX, initZ)
                            || (initH < 112.0 && CoastalDynamics.seaCliffRetreatInto(initX, initZ, cr5V)
                                && cr5V[0] >= 0.35 && cr5V[1] <= 2.0)) {
                        v = VerifiedSeed.INVALID;
                    } else {
                        v = new VerifiedSeed(true, initX, initZ, initReach);
                    }
                } else if (kind == 0) {
                    double[] q = pondCell.q[idx];
                    if (Double.isNaN(Ponds.accepted(st.ponds, pondCell, gx, gz, idx))) {
                        v = VerifiedSeed.INVALID;
                    } else {
                        double[][] os = Ponds.outletStart(q);
                        v = new VerifiedSeed(true, os[1][0], os[1][1], OUT_TRACE_BOUND);
                    }
                } else if (kind == 1) {
                    double[] q = pondCell.q[idx];
                    if (!Ponds.allowsInflowCreek(q)
                            || Double.isNaN(Ponds.accepted(st.ponds, pondCell, gx, gz, idx))) {
                        v = VerifiedSeed.INVALID;
                    } else {
                        double p = MacroHydro.cellRunoffP(gx >> 1, gz >> 1);
                        int nIn = p < 0.58 ? Math.min(2, 1 + (int) (q[Ponds.I_R] / 16)) : Math.min(4, 1 + (int) (q[Ponds.I_R] / 12));
                        double px0 = snap(q[Ponds.I_X]), pz0 = snap(q[Ponds.I_Z]);
                        double ugx = dirSurf(st, px0 + GRAD, pz0) - dirSurf(st, px0 - GRAD, pz0);
                        double ugz = dirSurf(st, px0, pz0 + GRAD) - dirSurf(st, px0, pz0 - GRAD);
                        double up = Math.atan2(ugz, ugx);
                        double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
                        double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
                        for (int k = 0; k < nIn; k++) {
                            double ang = up + (nIn == 1 ? 0 : -1.05 + 2.1 * k / (nIn - 1)) + 0.3 * (hash01(st.seed, gx, gz * 17L + idx, 7002 + k) - 0.5);
                            double dist = Ponds.reach(q) + 40 + 50 * hash01(st.seed, gx, gz, 7100 + 13 * idx + k);
                            double ix = q[Ponds.I_X] + dist * Math.cos(ang), iz = q[Ponds.I_Z] + dist * Math.sin(ang);
                            if (ix < bMinX) bMinX = ix;
                            if (ix > bMaxX) bMaxX = ix;
                            if (iz < bMinZ) bMinZ = iz;
                            if (iz > bMaxZ) bMaxZ = iz;
                        }
                        v = new VerifiedSeed(true, 0.5 * (bMinX + bMaxX), 0.5 * (bMinZ + bMaxZ),
                            0.5 * hypotFast(bMaxX - bMinX, bMaxZ - bMinZ) + TRACE_BOUND + 96.0);
                    }
                } else if (kind == 3) {
                    double[] po = GlacialPiedmontLakes.outletInCell(gx, gz);
                    v = po == null ? VerifiedSeed.INVALID : new VerifiedSeed(true, po[2], po[3], GP_OUT_TRACE_BOUND);
                } else {
                    double[] hw = MacroHydro.headwaterInCell(gx, gz);
                    if (hw == null) {
                        v = VerifiedSeed.INVALID;
                    } else {
                        boolean mtnHw = hw[6] >= 115.0;
                        int nHw = (int) hw[2];
                        boolean hasDn = hw.length > 7;
                        double dnAng = hasDn ? hw[7] : 0.0;
                        double hwMinX = (gx - 2) * (double) CELL + SAFE_5X5_PAD;
                        double hwMaxX = (gx + 3) * (double) CELL - SAFE_5X5_PAD;
                        double hwMinZ = (gz - 2) * (double) CELL + SAFE_5X5_PAD;
                        double hwMaxZ = (gz + 3) * (double) CELL - SAFE_5X5_PAD;
                        double hwReach = 92.0 + 16.0 * STEP + 132.0;
                        double dnMax = hasDn
                            ? (56.0 * (-Math.cos(1.35)) + 16.0 * STEP + STEP + 132.0)
                            : Double.POSITIVE_INFINITY;
                        for (int k = 0; k < nHw; k++) {
                            double baseAng = hw[3 + k] + 0.22 * (hash01(st.seed, gx, gz, 8100 + k) - 0.5);
                            double mDist = 220.0 + 130.0 * hash01(st.seed, gx, gz, 8250 + k);
                            double dist1 = 96.0 + 68.0 * hash01(st.seed, gx, gz, 8200 + k);
                            double dist2 = 54.0 + 26.0 * hash01(st.seed, gx, gz, 8300 + k);
                            for (int cIdx = 0; cIdx < 3; cIdx++) {
                                double candAng = cIdx == 0 ? baseAng : (cIdx == 1 ? baseAng + 0.42 : baseAng - 0.42);
                                double projCos = hasDn ? Math.cos(candAng - dnAng) : 1.0;
                                if (hasDn && projCos > 0.15) continue;
                                if (mtnHw) {
                                    double msx = hw[0] + mDist * Math.cos(candAng);
                                    double msz = hw[1] + mDist * Math.sin(candAng);
                                    if (msx >= hwMinX && msx <= hwMaxX && msz >= hwMinZ && msz <= hwMaxZ) {
                                        double rMtn = mDist + 22.0 * STEP + 132.0;
                                        if (rMtn > hwReach) hwReach = rMtn;
                                        if (hasDn) {
                                            double pMtn = mDist * projCos + 22.0 * STEP + STEP + 132.0;
                                            if (pMtn > dnMax) dnMax = pMtn;
                                        }
                                    }
                                }
                                double rLow = dist1 + 16.0 * STEP + 132.0;
                                if (rLow > hwReach) hwReach = rLow;
                                if (hasDn) {
                                    double startProj = Math.max(dist1 * projCos, dist2 * projCos);
                                    double pLow = startProj + 16.0 * STEP + STEP + 132.0;
                                    if (pLow > dnMax) dnMax = pLow;
                                }
                            }
                        }
                        if (hasDn) {
                            v = new VerifiedSeed(true, hw[0], hw[1], hwReach,
                                Math.cos(dnAng), Math.sin(dnAng), dnMax);
                        } else {
                            v = new VerifiedSeed(true, hw[0], hw[1], hwReach);
                        }
                    }
                }
                verified = v;
                return v;
            }
        }
    }

    private static final class State {
        final long seed, epoch;
        final Ponds.State ponds;
        final int[] rank;
        final ConcurrentHashMap<Long, Creek[]> cells = new ConcurrentHashMap<>(1024);
        final ConcurrentHashMap<Long, CompletableFuture<Creek[]>> cellInFlight = new ConcurrentHashMap<>(256);
        final ConcurrentHashMap<Long, SeedEntry[]> seeds = new ConcurrentHashMap<>(1024);
        volatile ConcurrentHashMap<Long, double[]> colsHot = new ConcurrentHashMap<>(8192);
        volatile ConcurrentHashMap<Long, double[]> colsPrev;
        final Object colsRotateLock = new Object();
        final ConcurrentHashMap<Long, Double> dirs = new ConcurrentHashMap<>(8192);     // 0132 追踪廉价面 dirSurf 缓存
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
            this.ponds = Ponds.stateFor(seed);
            this.rank = rankPerm(seed);
        }

        double[] getCol(long k) {
            double[] v = colsHot.get(k);
            if (v != null) return v;
            ConcurrentHashMap<Long, double[]> p = colsPrev;
            return p != null ? p.get(k) : null;
        }

        void putCol(long k, double[] v) {
            ConcurrentHashMap<Long, double[]> h = colsHot;
            if (h.size() >= COL_CACHE_GEN_MAX) {
                synchronized (colsRotateLock) {
                    h = colsHot;
                    if (h.size() >= COL_CACHE_GEN_MAX) {
                        colsPrev = h;
                        h = new ConcurrentHashMap<>(8192);
                        colsHot = h;
                    }
                }
            }
            h.put(k, v);
        }
    }

    private static final class TileEd {
        final int tx, tz;
        final double maxD;
        final int nC, nH;
        final Creek[] cObj;
        final int[] cSeg;
        final double[] cAx, cAz, cEx, cEz, cL2;
        final double[] hpX, hpZ, hpR;
        TileEd(int tx, int tz, double maxD,
               Creek[] cObj, int[] cSeg, double[] cAx, double[] cAz, double[] cEx, double[] cEz, double[] cL2,
               double[] hpX, double[] hpZ, double[] hpR) {
            this.tx = tx; this.tz = tz; this.maxD = maxD;
            this.nC = cObj.length;
            this.cObj = cObj; this.cSeg = cSeg;
            this.cAx = cAx; this.cAz = cAz; this.cEx = cEx; this.cEz = cEz; this.cL2 = cL2;
            this.nH = hpX.length;
            this.hpX = hpX; this.hpZ = hpZ; this.hpR = hpR;
        }

        double eval(double x, double z) {
            if (nC == 0 && nH == 0) return maxD;
            double edge = maxD;
            for (int i = 0; i < nH; i++) {
                double px = x - hpX[i], pz = z - hpZ[i];
                double lim = edge + hpR[i];
                double d2 = px * px + pz * pz;
                if (d2 >= lim * lim) continue;
                double d = Math.sqrt(d2) - hpR[i];
                if (d < edge) {
                    edge = Math.max(0.0, d);
                    if (edge <= 0.0) return 0.0;
                }
            }
            for (int i = 0; i < nC; i++) {
                double ax = cAx[i], az = cAz[i], ex = cEx[i], ez = cEz[i], l2 = cL2[i];
                double t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
                double px = ax + ex * t - x, pz = az + ez * t - z;
                double d2 = px * px + pz * pz;
                double lim = edge + EDGE_W_BOUND;
                if (d2 >= lim * lim) continue;
                Creek c = cObj[i];
                int k = cSeg[i];
                double d = Math.sqrt(d2) - c.halfWidth(c.sp[k] + (c.sp[k + 1] - c.sp[k]) * t);
                if (d < edge) {
                    edge = Math.max(0, d);
                    if (edge <= 0) return 0;
                }
            }
            return edge;
        }
    }

    private static final Creek[] NONE = new Creek[0];
    private static final SeedEntry[] NONE_SEEDS = new SeedEntry[0];
    private static final double[] NO_D = new double[0];
    private static final Creek[] NO_C = new Creek[0];
    private static final int[] NO_I = new int[0];
    private static final double[] NO_CREEK = {Double.MAX_VALUE, 0.0, 0.0, 0.0, Double.MAX_VALUE, 0.0, Double.NaN};
    private static final double TILE_R = hypotFast(8.0, 8.0) + 1e-6;
    private static final int COL_CACHE_GEN_MAX = 48_000;
    private static final double EDGE_W_BOUND = 13.5;   // 0132 粗预筛安全半宽上界（实际 W_MAX=12.0）
    private static final java.util.concurrent.atomic.AtomicLong EPOCH = new java.util.concurrent.atomic.AtomicLong();
    private static volatile State STATE = new State(0L, 0L);

    private static final class CellMemo {
        final long[] ck = new long[64];
        final Creek[][] cv = new Creek[64][];
        final long[] chunkK = new long[16];
        final Creek[][] chunkV = new Creek[16][];
        final long[] dk = new long[256];
        final double[] dv = new double[256];
        final boolean[] dvValid = new boolean[256];
        final long[] atQx = new long[128], atQz = new long[128];
        final double[][] atV = new double[128][];
        final TileEd[] tiles = new TileEd[16];
        final double[] cg5 = new double[5];
        final double[] lkInfo3 = new double[3];
        final double[] pdRim2 = new double[2];
        final double[] cr5 = new double[5];
        final double[] cr5Prev = new double[5];
        double[] brE = new double[64], brP = new double[64], brW = new double[64];
        int[] capIdx = new int[64];
        double[] fadSk = new double[16], fadF = new double[16];
        long gen = -1;
    }
    private static final ThreadLocal<CellMemo> CMEMO = ThreadLocal.withInitial(CellMemo::new);

    private static int slot128(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 127;
    }

    private static CellMemo cellMemo(State st) {
        CellMemo m = CMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.cv, null);
            java.util.Arrays.fill(m.chunkV, null);
            java.util.Arrays.fill(m.dvValid, false);
            java.util.Arrays.fill(m.atV, null);
            java.util.Arrays.fill(m.tiles, null);
            m.gen = st.epoch;
        }
        return m;
    }

    static void bindSeed(long s) {
        STATE = new State(s, EPOCH.incrementAndGet());
    }

    static void clearState() {
        State old = STATE;
        STATE = new State(0L, EPOCH.incrementAndGet());
        if (old != null) {
            old.cells.clear();
            old.cellInFlight.clear();
            old.seeds.clear();
            old.colsHot.clear();
            ConcurrentHashMap<Long, double[]> prevCols = old.colsPrev;
            if (prevCols != null) prevCols.clear();
            old.dirs.clear();
        }
    }

    // ===== 查询 =====

    /** 斜坡/陡谷小溪防悬空水位：若插值水位高于刻溪前原地面 preCreek−0.25，按坡度或悬高权重平滑贴回地面下切，且严格不低于下游节点 floorLv 及干流/湖泊/沼泽/山麓湖/小湖水位（根除平段倒坡跳变）。 */
    private static double effectiveCreekWaterLevel(double x, double z, double lv, double sInc, double preCreek, double floorLv) {
        if (lv <= preCreek - 0.25 || preCreek <= SEA + 0.5) return lv;
        double slopeHug = sInc > 0.05 ? sstep01((sInc - 0.05) / 0.25) : 0.0;
        double perchHug = sstep01((lv - preCreek - 0.80) / 1.40);
        double hugW = Math.max(slopeHug, perchHug) * sstep01((preCreek - (SEA + 0.5)) / 2.0);
        if (hugW <= 1e-5) return lv;
        double target = preCreek - 0.25;
        if (Double.isFinite(floorLv)) target = Math.max(target, floorLv);
        double mhWl = MacroHydro.waterLevelRaw(x, z);
        if (!Double.isNaN(mhWl)) target = Math.max(target, mhWl);
        if (target < lv - 1e-6) {
            double gmWl = GreatMarshes.rawWaterLevel(x, z);
            if (!Double.isNaN(gmWl)) target = Math.max(target, gmWl);
            double gpWl = GlacialPiedmontLakes.joinLevel(x, z, null);
            if (!Double.isNaN(gpWl)) target = Math.max(target, gpWl);
            double pdWl = Ponds.pondJoin(STATE.ponds, x, z, null);
            if (!Double.isNaN(pdWl)) target = Math.max(target, pdWl);
        }
        return lv + (Math.min(lv, target) - lv) * hugW;
    }

    /** 刻溪后的地面（h = 本列刻溪前的真实地面）。 */
    static double carve(double x, double z, double h) {
        State st = STATE;
        double[] r = at(st, x, z);
        double d = r[0];
        if (d == Double.MAX_VALUE) return h;
        double w = r[1], lv = r[2];
        double wCore = Math.max(1.2, w);
        double out = h;
        if (d > wCore) {
            // 0096 天然堤（极轻微兜底，仅对 <4 格浅低洼作 ≤2 格过渡，避免斜坡外侧凸堤）
            double lw = LEVEE_W + 1.0;
            if (d < wCore + lw && h >= SEA - 0.5 && lv > SEA - 0.5 && h < lv && lv - h < 4.0
                    && com.wegener.terrain.macro.MacroTerrain.height(x, z) >= SEA - 0.25
                    && Double.isNaN(MacroHydro.waterLevelRaw(x, z))) {
                double fade = (1.0 - sstep01((d - wCore) / lw))
                    * sstep01((h - (SEA - 0.5)) / 1.5)
                    * sstep01((lv - (SEA - 0.5)) / 1.5)
                    * (1.0 - sstep01(((lv - h) - 2.5) / 1.5))
                    * (1.0 - sstep01((r[5] - 0.05) / 0.25));
                if (fade > 0.0) {
                    double[] ch = cellMemo(st).cg5;
                    if (MacroHydro.channelGeomInto(x, z, ch) && ch[4] < 0.5 && !Double.isNaN(ch[2])) {
                        fade *= sstep01(((ch[0] - ch[1]) - 2.0) / (STEP * 0.6 - 2.0));
                    }
                    fade *= GreatMarshes.reliefFade(x, z);
                    out = h + Math.min(2.0, Math.max(0.0, lv + LEVEE_H - h) * fade);
                }
            }
        }
        double carved = r[4];
        if (r.length > 7) {
            for (int k = 7; k + 1 < r.length; k += 2) {
                double sk = r[k], fade = r[k + 1];
                if (sk < h && sk < carved) {
                    double eff = h - (h - sk) * (1.0 - fade);
                    if (eff < carved) carved = eff;
                }
            }
        }
        // 细蜿蜒溪中轴线保湿下切：保证平滑蜿蜒中线 d <= max(1.2, w) 恒至少下切至有效水面下 >=1.0 格（严格 >=0.65），消除 1 格干斑
        if (d <= wCore) {
            double effLv = lv;
            if (lv > h - 0.25 && h > SEA + 0.5 && (r[5] > 0.05 || lv > h + 0.80)) {
                effLv = effectiveCreekWaterLevel(x, z, lv, r[5], h, r[6]);
            }
            double minBed = Drainage.carveBed(d, wCore, effLv, Math.max(0.65, r[3]));
            if (minBed < carved) carved = minBed;
        }
        // 外岸护堤抬升严格限于本溪湿槽外缘（d > wCore），严禁在 Yazoo 平行小溪自身湿槽内回填堵干
        if (carved < out && d > wCore) {
            double crEdge = d - wCore;
            double bankMask = sstep01(crEdge / 4.0);
            if (bankMask > 1e-6) {
                double[] ch = cellMemo(st).cg5;
                if (MacroHydro.channelGeomInto(x, z, ch) && ch[4] < 0.5 && !Double.isNaN(ch[2])) {
                    double mhEdge = ch[0] - Math.max(1.0, ch[1]);
                    double underCut = (ch[2] + 1.0) - carved;
                    if (underCut > 0.0) {
                        double carveDepth = out - carved;
                        double baseLift = Math.min(carveDepth, underCut);
                        double fullBank = sstep01((crEdge - 7.0) / 10.0);
                        double extraLift = (carveDepth - baseLift) * fullBank;
                        double wDropBase = sstep01(underCut / 2.0);
                        double wDropExtra = extraLift > 1e-6 ? sstep01(underCut / Math.max(2.0, extraLift * 1.25)) : 0.0;
                        double effLift = baseLift * wDropBase + extraLift * wDropExtra;
                        double mhSpan = Math.max(16.0, (baseLift + extraLift) * 1.85);
                        double wMh = (1.0 - sstep01((mhEdge - 2.0) / mhSpan))
                            * (1.0 - sstep01((MacroHydro.valleyNorm(x, z) - 0.82) / 0.18));
                        carved = carved + effLift * (wMh * bankMask);
                    }
                }
                if (out <= 122.0) {
                    double[] gm = GreatMarshes.infoAt(x, z);
                    if (gm != null && gm[2] > 0.0 && gm[2] <= 8.0 && Double.isFinite(gm[4])) {
                        double wGm = sstep01(gm[2] / 2.0) * (1.0 - sstep01((gm[2] - 2.0) / 6.0));
                        if (wGm > 1e-6) {
                            double minRim = gm[4] + 0.45;
                            double underCutGm = minRim - carved;
                            if (underCutGm > 0.0) {
                                double carveDepth = out - carved;
                                if (carveDepth > 0.0) {
                                    double lift = Math.min(carveDepth, underCutGm);
                                    carved = carved + lift * (wGm * bankMask);
                                }
                            }
                        }
                    }
                }
                double[] lk = cellMemo(st).lkInfo3;
                if (MacroHydro.nearestWetLakeInfo(x, z, 14.0, lk)) {
                    double dLk = lk[0], lkLv = lk[1];
                    if (dLk > 0.0 && dLk <= 14.0 && Double.isFinite(lkLv) && lv < lkLv - 0.35) {
                        double wLk = sstep01(dLk / 2.5) * (1.0 - sstep01((dLk - 4.0) / 10.0));
                        if (wLk > 1e-6) {
                            double minRim = lkLv + 0.45;
                            double underCutLk = minRim - carved;
                            if (underCutLk > 0.0) {
                                double carveDepth = out - carved;
                                if (carveDepth > 0.0) {
                                    double lift = Math.min(carveDepth, underCutLk);
                                    carved = carved + lift * (wLk * bankMask);
                                }
                            }
                        }
                    }
                }
                double[] pdRim = cellMemo(st).pdRim2;
                if (Ponds.acceptedRimContext(st.ponds, x, z, pdRim)) {
                    double dPd = pdRim[0], pdLv = pdRim[1];
                    if (lv < pdLv - 0.25) {
                        double wPd = 1.0 - sstep01((dPd - 2.0) / 14.0);
                        if (wPd > 1e-6) {
                            double minRim = pdLv + 0.35;
                            double underCutPd = minRim - carved;
                            if (underCutPd > 0.0) {
                                double carveDepth = out - carved;
                                if (carveDepth > 0.0) {
                                    double lift = Math.min(carveDepth, underCutPd);
                                    carved = carved + lift * (wPd * bankMask);
                                }
                            }
                        }
                    }
                }
            }
        }
        return Math.min(out, carved);
    }

    static final double LEVEE_W = 1.5, LEVEE_H = 0.0;

    /** 溪水面，无溪 NaN（只在溪槽半宽内；0130 对齐 MacroHydro.waterLevel 的被更低河谷刻穿兜底）。 */
    static double water(double x, double z) {
        return waterForBed(x, z, Double.NaN);
    }

    /** 仅当所在溪槽水力半宽 ≥ {@code minHalfWidth} 时返回溪水面，否则 NaN（供宽常流支流群系定色与水生刷怪）。 */
    static double waterIfWide(double x, double z, double minHalfWidth) {
        return waterIfWideForBed(x, z, minHalfWidth, Double.NaN);
    }

    static double waterIfWideForBed(double x, double z, double minHalfWidth, double finalBed) {
        double[] r = at(STATE, x, z);
        if (r[0] >= r[1] || r[1] < minHalfWidth) return Double.NaN;
        return waterForBed(x, z, finalBed);
    }

    static double referenceLevel(double x, double z) {
        double[] r = at(STATE, x, z);
        if (r[0] == Double.MAX_VALUE) return Double.NaN;
        double lv = r[2];
        double wWet = Math.max(1.2, r[1]);
        if (r[0] <= wWet && (r[5] > 0.05 || lv > SEA + 1.5)) {
            double preCreek = MacroErosion.baseFinal(x, z);
            if (r[5] > 0.05 || lv > preCreek + 0.80) {
                lv = effectiveCreekWaterLevel(x, z, lv, r[5], preCreek, r[6]);
            }
        }
        return MacroErosion.softTopCap(lv);
    }

    /** 以已知最终地面 {@code finalBed} 判溪水面（{@code NaN} 时退回刻溪前地面 {@link MacroErosion#baseFinal}）。 */
    static double waterForBed(double x, double z, double finalBed) {
        double[] r = at(STATE, x, z);
        double wWet = Math.max(1.2, r[1]);
        if (r[0] >= wWet) return Double.NaN;
        double rawWl = r[2];
        double preCreek = Double.NaN;
        if (r[5] > 0.05 || rawWl > SEA + 1.5) {
            preCreek = MacroErosion.baseFinal(x, z);
            if (rawWl > preCreek - 0.25 && preCreek > SEA + 0.5 && (r[5] > 0.05 || rawWl > preCreek + 0.80)) {
                double effLv = effectiveCreekWaterLevel(x, z, rawWl, r[5], preCreek, r[6]);
                if (effLv < rawWl - 1e-6) {
                    rawWl = effLv;
                }
            }
        }
        double rawBedRef = Math.min(r[4], Drainage.carveBed(r[0], wWet, rawWl, Math.max(0.65, r[3])));
        double wl = MacroErosion.softTopCap(rawWl);
        double bed = Double.isNaN(finalBed)
            ? MacroErosion.softTopCap(Double.isNaN(preCreek) ? MacroErosion.baseFinal(x, z) : preCreek)
            : finalBed;
        if (wl - bed > r[3] + 3) {
            if (Double.isNaN(finalBed) || bed < MacroErosion.softTopCap(rawBedRef) - 2.0) return Double.NaN;
            if (Double.isNaN(preCreek)) preCreek = MacroErosion.baseFinal(x, z);
            boolean floorClamped = Double.isFinite(r[6]) && rawWl <= r[6] + 0.05;
            double maxPerch = floorClamped ? (r[3] + 6.0) : (r[3] + 3.5);
            if (rawWl - preCreek > maxPerch) return Double.NaN;
            double qNorm = Math.min(1.0, r[0] / Math.max(1e-6, wWet));
            double cascadeDepth = Math.max(1.05, r[3] * (1.0 - 0.35 * qNorm * qNorm));
            return Math.min(wl, bed + cascadeDepth);
        }
        // 入海末梢已落在真海水海床或退蚀海崖海下波切台（bed < 61.98 → y=62 确有底盘海水）时水面压平至海平面，防止近岸水丘悬在海上
        if (wl <= SEA + 4.5 && bed < SEA) {
            boolean openSeaBed = com.wegener.terrain.macro.MacroTerrain.height(x, z) < SEA - 0.5
                && com.wegener.hydro.MacroHydro.isOpenOceanAt(x, z);
            if (!openSeaBed) {
                double[] crW = cellMemo(STATE).cr5;
                if (CoastalDynamics.seaCliffRetreatInto(x, z, crW) && crW[0] >= 0.35 && crW[1] <= -1.0) {
                    openSeaBed = true;
                }
            }
            if (openSeaBed) {
                if (bed < SEA - 1.02) return SEA;
                return Math.min(wl, SEA);
            }
        }
        return wl;
    }

    /** 到最近湿溪槽缘的有符号距离（格；负 = 溪槽内，+∞ = 无溪）。 */
    static double signedEdgeDistance(double x, double z) {
        double[] r = at(STATE, x, z);
        return r[0] == Double.MAX_VALUE ? Double.POSITIVE_INFINITY : r[0] - r[1];
    }

    /** 渲染/探针：本格的溪线（每条 {xs, zs}）。 */
    static List<double[][]> polylines(int cx, int cz) {
        List<double[][]> out = new ArrayList<>();
        for (Creek c : creeksOf(STATE, cx, cz)) out.add(new double[][]{c.sx, c.sz});
        return out;
    }

    /** 查询与 [minX..maxX, minZ..maxZ] 外扩 margin 格窗口重叠的溪源元数据 {hx, hz, dx0, dz0, lv0, kind, poolR}。 */
    static final int HEAD_FILTER_ALL = 0;
    static final int HEAD_FILTER_STYLED = 1;
    static final int HEAD_FILTER_KARST = 2;

    static List<double[]> headwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        return headwatersNear(minX, minZ, maxX, maxZ, margin, HEAD_FILTER_ALL);
    }

    static List<double[]> headwatersNear(double minX, double minZ, double maxX, double maxZ, double margin, int filterMode) {
        State st = STATE;
        double xLo = minX - margin, xHi = maxX + margin;
        double zLo = minZ - margin, zHi = maxZ + margin;
        int cx0 = Math.floorDiv((int) Math.floor(xLo - HW_MAX_REACH), CELL);
        int cx1 = Math.floorDiv((int) Math.floor(xHi + HW_MAX_REACH), CELL);
        int cz0 = Math.floorDiv((int) Math.floor(zLo - HW_MAX_REACH), CELL);
        int cz1 = Math.floorDiv((int) Math.floor(zHi + HW_MAX_REACH), CELL);
        List<double[]> out = null;
        for (int cz = cz0; cz <= cz1; cz++) {
            for (int cx = cx0; cx <= cx1; cx++) {
                long k = com.wegener.util.HashKeys.of(cx, cz);
                Creek[] cs = st.cells.get(k);
                if (cs == null) {
                    boolean hit = false;
                    for (SeedEntry s : cellSeeds(st, cx, cz)) {
                        if (filterMode >= HEAD_FILTER_STYLED && s.kind == 0) continue;
                        if (s.kind < 0) {
                            if (s.initX >= xLo && s.initX <= xHi && s.initZ >= zLo && s.initZ <= zHi) {
                                if (filterMode == HEAD_FILTER_KARST) {
                                    double[] geo = com.wegener.terrain.Geology.at(s.initX, s.initZ);
                                    if (geo[com.wegener.terrain.Geology.CARBONATE] < 0.28
                                            || geo[com.wegener.terrain.Geology.VOLC] >= 0.30) {
                                        continue;
                                    }
                                }
                                hit = true;
                                break;
                            }
                        } else if (s.kind == 2) {
                            double cPad = 256.0 + HW_MAX_REACH;
                            if (s.initX >= xLo - cPad && s.initX <= xHi + cPad && s.initZ >= zLo - cPad && s.initZ <= zHi + cPad) {
                                VerifiedSeed v = s.verified;
                                if (v == null) v = s.verify(st);
                                double vPad = v.reach - MARGIN;
                                if (v.valid && v.sx >= xLo - vPad && v.sx <= xHi + vPad && v.sz >= zLo - vPad && v.sz <= zHi + vPad) {
                                    hit = true;
                                    break;
                                }
                            }
                        } else {
                            double pad = s.kind == 3 ? (256.0 + 12.0)
                                : (s.kind == 0 ? (s.initReach - OUT_TRACE_BOUND + 12.0) : (s.initReach - TRACE_BOUND + 12.0));
                            if (s.initX >= xLo - pad && s.initX <= xHi + pad && s.initZ >= zLo - pad && s.initZ <= zHi + pad) {
                                VerifiedSeed v = s.verified;
                                if (v == null) v = s.verify(st);
                                if (v.valid) {
                                    hit = true;
                                    break;
                                }
                            }
                        }
                    }
                    if (!hit) continue;
                    cs = creeksOf(st, cx, cz);
                }
                for (Creek c : cs) {
                    double hx = c.xs[0], hz = c.zs[0];
                    if (hx < xLo || hx > xHi || hz < zLo || hz > zHi) continue;
                    if (c.isStage2Invalid()) continue;
                    if (filterMode >= HEAD_FILTER_STYLED && c.fromLake) continue;
                    if (filterMode == HEAD_FILTER_KARST) {
                        double[] geo = com.wegener.terrain.Geology.at(hx, hz);
                        if (geo[com.wegener.terrain.Geology.CARBONATE] < 0.28
                                || geo[com.wegener.terrain.Geology.VOLC] >= 0.30) {
                            continue;
                        }
                    }
                    HeadMeta hm = c.headMeta();
                    if (filterMode >= HEAD_FILTER_STYLED && hm.kind < Drainage.HEAD_KARST_CAVE) continue;
                    if (filterMode == HEAD_FILTER_KARST && hm.kind != Drainage.HEAD_KARST_CAVE) continue;
                    if (out == null) out = new ArrayList<>(2);
                    out.add(new double[]{hm.hx, hm.hz, hm.dx0, hm.dz0, hm.lv0, hm.kind, hm.poolR});
                }
            }
        }
        return out == null ? java.util.Collections.emptyList() : out;
    }

    static double[] at(double x, double z) {
        return at(STATE, x, z);
    }

    private static boolean canCellReachChunk(State st, int cx, int cz,
                                             double x0, double x1, double z0, double z1) {
        Creek[] built = st.cells.get(HashKeys.of(cx, cz));
        if (built != null) {
            for (Creek c : built) {
                if (c.maxX >= x0 && c.minX <= x1 && c.maxZ >= z0 && c.minZ <= z1) return true;
            }
            return false;
        }
        for (SeedEntry s : cellSeeds(st, cx, cz)) {
            VerifiedSeed v = s.verified;
            if (v == null) {
                double r0 = s.initReach;
                if (r0 <= 0.0) continue;
                double dx0 = Math.max(0.0, Math.max(x0 - s.initX, s.initX - x1));
                double dz0 = Math.max(0.0, Math.max(z0 - s.initZ, s.initZ - z1));
                if (dx0 * dx0 + dz0 * dz0 > r0 * r0) continue;
                v = s.verify(st);
            }
            if (!v.valid) continue;
            double sr = v.reach;
            if (sr <= 0.0) continue;
            double dx = Math.max(0.0, Math.max(x0 - v.sx, v.sx - x1));
            double dz = Math.max(0.0, Math.max(z0 - v.sz, v.sz - z1));
            if (dx * dx + dz * dz <= sr * sr) {
                if (v.dnMaxProj == Double.POSITIVE_INFINITY) return true;
                double minProj = ((v.dnCos >= 0.0 ? x0 : x1) - v.sx) * v.dnCos
                               + ((v.dnSin >= 0.0 ? z0 : z1) - v.sz) * v.dnSin;
                if (minProj <= v.dnMaxProj) return true;
            }
        }
        return false;
    }

    private static Creek[] chunkCreeks(State st, CellMemo m, int chunkX, int chunkZ) {
        long ck = HashKeys.of(chunkX, chunkZ);
        int slot = (chunkX * 31 + chunkZ) & 15;
        Creek[] cached = m.chunkV[slot];
        if (cached != null && m.chunkK[slot] == ck) return cached;
        double x0 = chunkX * 16.0, x1 = x0 + 16.0;
        double z0 = chunkZ * 16.0, z1 = z0 + 16.0;
        int cx = chunkX >> 5, cz = chunkZ >> 5;
        int reachMask = 0;
        int unbuiltMask = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int gx = cx + dx, gz = cz + dz;
                int bit = 1 << ((dz + 2) * 5 + (dx + 2));
                if ((dx == 0 && dz == 0) || canCellReachChunk(st, gx, gz, x0, x1, z0, z1)) {
                    reachMask |= bit;
                    if (st.cells.get(HashKeys.of(gx, gz)) == null) {
                        unbuiltMask |= bit;
                    }
                }
            }
        }
        if (unbuiltMask != 0) {
            int start = (int) ((Thread.currentThread().getId() * 7L) & 0x7FFFFFFFL) % 25;
            for (int r = 3; r >= 0; r--) {
                for (int step = 0; step < 25; step++) {
                    int idx = (start + step) % 25;
                    int bit = 1 << idx;
                    if ((unbuiltMask & bit) == 0) continue;
                    int gx = cx + (idx % 5) - 2;
                    int gz = cz + (idx / 5) - 2;
                    if (rank(st, gx, gz) != r) continue;
                    long cellKey = HashKeys.of(gx, gz);
                    if (st.cells.get(cellKey) == null && !st.cellInFlight.containsKey(cellKey)) {
                        creeksOf(st, gx, gz);
                    }
                }
            }
        }
        List<Creek> out = null;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int bit = 1 << ((dz + 2) * 5 + (dx + 2));
                if ((reachMask & bit) == 0) continue;
                for (Creek c : creeksOf(st, cx + dx, cz + dz)) {
                    if (c.maxX < x0 || c.minX > x1 || c.maxZ < z0 || c.minZ > z1) continue;
                    if (out == null) out = new ArrayList<>(4);
                    out.add(c);
                }
            }
        }
        Creek[] res = out == null ? NONE : out.toArray(NONE);
        m.chunkK[slot] = ck;
        m.chunkV[slot] = res;
        return res;
    }

    private static double[] at(State st, double x, double z) {
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        CellMemo m = cellMemo(st);
        int slot = slot128(qx, qz);
        double[] mv = m.atV[slot];
        if (mv != null && m.atQx[slot] == qx && m.atQz[slot] == qz) return mv;
        Creek[] cc = chunkCreeks(st, m, (int) (qx >> 6), (int) (qz >> 6));
        if (cc.length == 0) {
            m.atQx[slot] = qx; m.atQz[slot] = qz; m.atV[slot] = NO_CREEK;
            return NO_CREEK;
        }
        long k = HashKeys.of(qx, qz);
        double[] r = st.getCol(k);
        if (r == null) {
            r = atUncached(st, m, qx * 0.25, qz * 0.25, cc);
            st.putCol(k, r);
        }
        m.atQx[slot] = qx; m.atQz[slot] = qz; m.atV[slot] = r;
        return r;
    }

    /**
     * 0083 到最近溪槽边的距离（格），封顶 maxD（没有溪或更远都 = maxD）——谷—岭用。包围盒外扩 maxD 再判，距离场连续
     *（at() 只在溪的包围盒内算，盒外一律"无溪"，谷—岭高度在盒边跳变成直线/方框）。
     */
    static double edgeDistance(double x, double z, double maxD) {
        return edgeDistance(x, z, maxD, false);
    }

    /** 0090 仅计算有水小溪槽边距离（干沟子系统已移除；保留 boolean 签名兼容现有调用点）。 */
    static double edgeDistance(double x, double z, double maxD, boolean withGullies) {
        State st = STATE;
        if (maxD <= MARGIN - EDGE_W_BOUND) {
            double[] r = at(st, x, z);
            return Math.min(maxD, Math.max(0.0, r[0] - r[1]));
        }
        int tx = Math.floorDiv((int) Math.floor(x), 16);
        int tz = Math.floorDiv((int) Math.floor(z), 16);
        CellMemo m = cellMemo(st);
        int slot = (tx * 31 + tz) & 15;
        TileEd tile = m.tiles[slot];
        if (tile == null || tile.tx != tx || tile.tz != tz || tile.maxD != maxD) {
            tile = buildTileEd(st, tx, tz, maxD);
            m.tiles[slot] = tile;
        }
        return tile.eval(x, z);
    }

    private static TileEd buildTileEd(State st, int tx, int tz, double maxD) {
        double tx0 = tx * 16.0, tx1 = tx0 + 16.0;
        double tz0 = tz * 16.0, tz1 = tz0 + 16.0;
        double pcx = tx0 + 8.0, pcz = tz0 + 8.0;
        int cx = Math.floorDiv(tx, 32), cz = Math.floorDiv(tz, 32);
        int qx = (pcx - cx * CELL < CELL * 0.5) ? -1 : 1;
        int qz = (pcz - cz * CELL < CELL * 0.5) ? -1 : 1;
        double tileUpper = maxD;
        List<Creek> candC = null;
        int checkedMask = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int ord = 0; ord < RING_DX.length; ord++) {
                int bit = 1 << ord;
                if ((checkedMask & bit) != 0) continue;
                int gx = cx + RING_DX[ord] * qx, gz = cz + RING_DZ[ord] * qz;
                if (pass == 0 && ord > 0 && st.cells.get(HashKeys.of(gx, gz)) == null) continue;
                checkedMask |= bit;
                double cPadCenter = tileUpper + TILE_R + EDGE_W_BOUND - MARGIN;
                if (ord == 0 || canCellReach(st, gx, gz, pcx, pcz, cPadCenter)) {
                    for (Creek c : creeksOf(st, gx, gz)) {
                        double cPadTile = tileUpper + EDGE_W_BOUND - MARGIN;
                        if (tx1 < c.minX - cPadTile || tx0 > c.maxX + cPadTile || tz1 < c.minZ - cPadTile || tz0 > c.maxZ + cPadTile) continue;
                        if (candC == null) candC = new ArrayList<>();
                        candC.add(c);
                        int ns = c.sx.length;
                        double minC2 = Double.MAX_VALUE;
                        for (int k = 0; k + 1 < ns; k++) {
                            double ax = c.sx[k], az = c.sz[k], ex = c.sx[k + 1] - ax, ez = c.sz[k + 1] - az;
                            double l2 = ex * ex + ez * ez;
                            double t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((pcx - ax) * ex + (pcz - az) * ez) / l2));
                            double px = ax + ex * t - pcx, pz = az + ez * t - pcz;
                            double d2 = px * px + pz * pz;
                            if (d2 < minC2) minC2 = d2;
                        }
                        if (minC2 < Double.MAX_VALUE) {
                            double bound = Math.sqrt(minC2) + TILE_R + 1e-4;
                            if (bound < tileUpper) tileUpper = bound;
                        }
                    }
                }
            }
        }
        if (tileUpper + TILE_R + EDGE_W_BOUND > 85.0) {
            for (int ord = 0; ord < RING3_DX.length; ord++) {
                double rLim = tileUpper + TILE_R + EDGE_W_BOUND;
                if (rLim <= 85.0) break;
                int gx = cx + RING3_DX[ord] * qx, gz = cz + RING3_DZ[ord] * qz;
                double safeX0 = (gx - 2) * (double) CELL + 85.0, safeX1 = (gx + 3) * (double) CELL - 85.0;
                double safeZ0 = (gz - 2) * (double) CELL + 85.0, safeZ1 = (gz + 3) * (double) CELL - 85.0;
                double sdx = Math.max(0.0, Math.max(safeX0 - pcx, pcx - safeX1));
                double sdz = Math.max(0.0, Math.max(safeZ0 - pcz, pcz - safeZ1));
                if (sdx * sdx + sdz * sdz > rLim * rLim) continue;
                double cPadCenter = rLim - MARGIN;
                if (canCellReach(st, gx, gz, pcx, pcz, cPadCenter)) {
                    for (Creek c : creeksOf(st, gx, gz)) {
                        double cPadTile = tileUpper + EDGE_W_BOUND - MARGIN;
                        if (tx1 < c.minX - cPadTile || tx0 > c.maxX + cPadTile || tz1 < c.minZ - cPadTile || tz0 > c.maxZ + cPadTile) continue;
                        if (candC == null) candC = new ArrayList<>();
                        candC.add(c);
                        int ns = c.sx.length;
                        double minC2 = Double.MAX_VALUE;
                        for (int k = 0; k + 1 < ns; k++) {
                            double ax = c.sx[k], az = c.sz[k], ex = c.sx[k + 1] - ax, ez = c.sz[k + 1] - az;
                            double l2 = ex * ex + ez * ez;
                            double t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((pcx - ax) * ex + (pcz - az) * ez) / l2));
                            double px = ax + ex * t - pcx, pz = az + ez * t - pcz;
                            double d2 = px * px + pz * pz;
                            if (d2 < minC2) minC2 = d2;
                        }
                        if (minC2 < Double.MAX_VALUE) {
                            double bound = Math.sqrt(minC2) + TILE_R + 1e-4;
                            if (bound < tileUpper) tileUpper = bound;
                        }
                    }
                }
            }
        }
        int cCnt = 0;
        double cTol = tileUpper + EDGE_W_BOUND + 1e-4;
        double cTol2 = cTol * cTol;
        double cPadFinal = tileUpper + EDGE_W_BOUND - MARGIN + 1e-4;
        if (candC != null) {
            for (Creek c : candC) {
                if (tx1 < c.minX - cPadFinal || tx0 > c.maxX + cPadFinal || tz1 < c.minZ - cPadFinal || tz0 > c.maxZ + cPadFinal) continue;
                int ns = c.sx.length;
                for (int k = 0; k + 1 < ns; k++) {
                    double x0 = c.sx[k], x1 = c.sx[k + 1], z0 = c.sz[k], z1 = c.sz[k + 1];
                    double dx = Math.max(0.0, Math.max(Math.min(x0, x1) - tx1, tx0 - Math.max(x0, x1)));
                    double dz = Math.max(0.0, Math.max(Math.min(z0, z1) - tz1, tz0 - Math.max(z0, z1)));
                    if (dx * dx + dz * dz <= cTol2) cCnt++;
                }
            }
        }
        Creek[] cObj = cCnt == 0 ? NO_C : new Creek[cCnt];
        int[] cSeg = cCnt == 0 ? NO_I : new int[cCnt];
        double[] cAx = cCnt == 0 ? NO_D : new double[cCnt];
        double[] cAz = cCnt == 0 ? NO_D : new double[cCnt];
        double[] cEx = cCnt == 0 ? NO_D : new double[cCnt];
        double[] cEz = cCnt == 0 ? NO_D : new double[cCnt];
        double[] cL2 = cCnt == 0 ? NO_D : new double[cCnt];
        if (cCnt > 0) {
            int ci = 0;
            for (Creek c : candC) {
                if (tx1 < c.minX - cPadFinal || tx0 > c.maxX + cPadFinal || tz1 < c.minZ - cPadFinal || tz0 > c.maxZ + cPadFinal) continue;
                int ns = c.sx.length;
                for (int k = 0; k + 1 < ns; k++) {
                    double x0 = c.sx[k], x1 = c.sx[k + 1], z0 = c.sz[k], z1 = c.sz[k + 1];
                    double dx = Math.max(0.0, Math.max(Math.min(x0, x1) - tx1, tx0 - Math.max(x0, x1)));
                    double dz = Math.max(0.0, Math.max(Math.min(z0, z1) - tz1, tz0 - Math.max(z0, z1)));
                    if (dx * dx + dz * dz <= cTol2) {
                        double ex = x1 - x0, ez = z1 - z0;
                        cObj[ci] = c; cSeg[ci] = k;
                        cAx[ci] = x0; cAz[ci] = z0; cEx[ci] = ex; cEz[ci] = ez; cL2[ci] = ex * ex + ez * ez;
                        ci++;
                    }
                }
            }
        }
        double[] hpX = NO_D, hpZ = NO_D, hpR = NO_D;
        if (candC != null) {
            double hPad = tileUpper + 12.0;
            int hCnt = 0;
            for (Creek c : candC) {
                if (c.fromLake) continue;
                double hx0 = c.xs[0], hz0 = c.zs[0];
                if (hx0 < tx0 - hPad || hx0 > tx1 + hPad || hz0 < tz0 - hPad || hz0 > tz1 + hPad) continue;
                HeadMeta hm = c.headMeta();
                if (hm.poolR > 0.0) hCnt++;
            }
            if (hCnt > 0) {
                hpX = new double[hCnt];
                hpZ = new double[hCnt];
                hpR = new double[hCnt];
                int hi = 0;
                for (Creek c : candC) {
                    if (c.fromLake) continue;
                    double hx0 = c.xs[0], hz0 = c.zs[0];
                    if (hx0 < tx0 - hPad || hx0 > tx1 + hPad || hz0 < tz0 - hPad || hz0 > tz1 + hPad) continue;
                    HeadMeta hm = c.headMeta();
                    if (hm.poolR > 0.0) {
                        hpX[hi] = hm.hx - 0.5 * hm.dx0;
                        hpZ[hi] = hm.hz - 0.5 * hm.dz0;
                        hpR[hi] = hm.poolR;
                        hi++;
                    }
                }
            }
        }
        return new TileEd(tx, tz, maxD, cObj, cSeg, cAx, cAz, cEx, cEz, cL2, hpX, hpZ, hpR);
    }

    private static final int[] RING_DX = {
        0, 1, 0, 1, -1, 0, -1, 1, -1,
        2, 0, 2, 1, 2, -2, 0, -2, 1, -1, 2, -2, -1, -2, 2, -2
    };
    private static final int[] RING_DZ = {
        0, 0, 1, 1, 0, -1, 1, -1, -1,
        0, 2, 1, 2, 2, 0, -2, 1, -2, 2, -1, -1, -2, 2, -2, -2
    };

    private static final int[] RING3_DX = {
        3, 0, 3, 1, 3, 2, 3, -3, 0, -3, 1, -1, 3, -3, -1, -3, 2, -2, 3, -3, -2, -3, 3, -3
    };
    private static final int[] RING3_DZ = {
        0, 3, 1, 3, 2, 3, 3, 0, -3, 1, -3, 3, -1, -1, -3, 2, -3, 3, -2, -2, -3, 3, -3, -3
    };

    /** 0132 预筛单元 (cx,cz) 的所有潜在溪源条目，免建不可达远邻格。 */
    private static SeedEntry[] cellSeeds(State st, int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        SeedEntry[] cached = st.seeds.get(k);
        if (cached != null) return cached;
        double ccx = cx * CELL + CELL / 2.0, ccz = cz * CELL + CELL / 2.0;
        if (MacroHydro.isSeaOrLakeCell(ccx, ccz)) {
            if (st.cells.size() > 48_000) st.cells.clear();
            if (st.seeds.size() > 48_000) st.seeds.clear();
            st.cells.putIfAbsent(k, NONE);
            SeedEntry[] prev = st.seeds.putIfAbsent(k, NONE_SEEDS);
            return prev != null ? prev : NONE_SEEDS;
        }
        double p = MacroHydro.cellRunoffP(cx, cz);
        double rawR = MacroHydro.cellRunoffRaw(cx, cz);
        double mtnF = Math.max(0, Math.min(1, (com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz) - 140) / 100));
        int n = creekSeedCount(st.seed, cx, cz, ccx, ccz, rawR, mtnF);
        java.util.List<double[]> vSprings = p >= 0.10 ? volcanoBasalSpringsInCell(st, cx, cz, p) : java.util.Collections.emptyList();
        double climP = MacroHydro.cellClimP(cx, cz);
        boolean allowPondOut = pondOutCellAllowed(cx, cz, p, climP);
        boolean hasPiedmontCand = GlacialPiedmontLakes.hasCandidateInCell(cx, cz);
        if (n == 0 && vSprings.isEmpty() && !allowPondOut && !hasPiedmontCand) {
            SeedEntry[] hwOnly = {new SeedEntry(ccx, ccz, 364.0 + HW_MTN_REACH + MARGIN, null, cx, cz, 0, 2)};
            if (st.seeds.size() > 48_000) st.seeds.clear();
            SeedEntry[] prev = st.seeds.putIfAbsent(k, hwOnly);
            return prev != null ? prev : hwOnly;
        }
        boolean mtnFlank = isMtnFlankCell(ccx, ccz, mtnF);
        double normalBound = mtnFlank ? MTN_TRACE_BOUND : TRACE_BOUND;
        List<SeedEntry> list = new ArrayList<>(n + vSprings.size() + 6);
        for (int i = 0; i < n; i++) {
            double sx = cx * CELL + hash01(st.seed, cx, cz, 2 * i + 1) * CELL;
            double sz = cz * CELL + hash01(st.seed, cx, cz, 2 * i + 2) * CELL;
            list.add(new SeedEntry(sx, sz, normalBound));
        }
        for (double[] sp : vSprings) {
            list.add(new SeedEntry(sp[0], sp[1], normalBound));
        }
        if (allowPondOut) {
            boolean allowPondIn = pondInCellAllowed(cx, cz, p, climP);
            for (int gz = 2 * cz; gz <= 2 * cz + 1; gz++) {
                for (int gx = 2 * cx; gx <= 2 * cx + 1; gx++) {
                    Ponds.RawCell rc = Ponds.rawCell(st.ponds, gx, gz);
                    double[][] raw = rc.q;
                    for (int i = 0; i < raw.length; i++) {
                        double[] q = raw[i];
                        if (q[Ponds.I_OUT] < 0.5 && !(allowPondIn && Ponds.allowsInflowCreek(q))) continue;
                        if (!Ponds.macroOk(st.ponds, rc, gx, gz, i)) continue;
                        if (q[Ponds.I_OUT] >= 0.5) list.add(new SeedEntry(q[Ponds.I_X], q[Ponds.I_Z], Ponds.reach(q) * 1.15 + OUT_TRACE_BOUND, rc, gx, gz, i, 0));
                        if (allowPondIn && Ponds.allowsInflowCreek(q)) {
                            list.add(new SeedEntry(q[Ponds.I_X], q[Ponds.I_Z], Ponds.reach(q) + 90.0 + TRACE_BOUND, rc, gx, gz, i, 1));
                        }
                    }
                }
            }
        }
        if (hasPiedmontCand) {
            list.add(new SeedEntry(ccx, ccz, 256.0 + GP_OUT_TRACE_BOUND, null, cx, cz, 0, 3));
        }
        list.add(new SeedEntry(ccx, ccz, 364.0 + HW_MTN_REACH + MARGIN, null, cx, cz, 0, 2));
        if (list.isEmpty()) {
            if (st.cells.size() > 48_000) st.cells.clear();
            if (st.seeds.size() > 48_000) st.seeds.clear();
            st.cells.putIfAbsent(k, NONE);
            SeedEntry[] prev = st.seeds.putIfAbsent(k, NONE_SEEDS);
            return prev != null ? prev : NONE_SEEDS;
        }
        list.sort((a, b) -> Integer.compare(seedOrder(a.kind), seedOrder(b.kind)));
        SeedEntry[] res = list.toArray(NONE_SEEDS);
        if (st.seeds.size() > 48_000) st.seeds.clear();
        SeedEntry[] prev = st.seeds.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    private static int seedOrder(int kind) {
        return kind < 0 ? 0 : (kind == 3 ? 1 : (kind == 2 ? 2 : (kind == 0 ? 3 : 4)));
    }

    /** 点 (x, z) 到已构建溪流包围盒或未构建种子最大欧氏半径内（reach 已含 MARGIN，不再重复扣除并消除方形对角线膨胀）。 */
    private static boolean canCellReach(State st, int cx, int cz, double x, double z, double extra) {
        Creek[] built = st.cells.get(com.wegener.util.HashKeys.of(cx, cz));
        if (built != null) {
            for (Creek c : built) {
                if (x >= c.minX - extra && x <= c.maxX + extra && z >= c.minZ - extra && z <= c.maxZ + extra) return true;
            }
            return false;
        }
        for (SeedEntry s : cellSeeds(st, cx, cz)) {
            VerifiedSeed v = s.verified;
            if (v == null) {
                double r0 = s.initReach + extra;
                if (r0 <= 0) continue;
                double dx0 = x - s.initX, dz0 = z - s.initZ;
                if (dx0 * dx0 + dz0 * dz0 > r0 * r0) continue;
                v = s.verify(st);
            }
            if (!v.valid) continue;
            double sr = v.reach + extra;
            if (sr <= 0) continue;
            double dx = x - v.sx, dz = z - v.sz;
            if (dx * dx + dz * dz <= sr * sr
                    && (v.dnMaxProj == Double.POSITIVE_INFINITY
                        || dx * v.dnCos + dz * v.dnSin <= v.dnMaxProj + extra)) {
                return true;
            }
        }
        return false;
    }

    private static boolean canCellReachBox(State st, int cx, int cz, double minX, double maxX, double minZ, double maxZ) {
        Creek[] built = st.cells.get(com.wegener.util.HashKeys.of(cx, cz));
        if (built != null) {
            for (Creek c : built) {
                if (c.maxX >= minX && c.minX <= maxX && c.maxZ >= minZ && c.minZ <= maxZ) return true;
            }
            return false;
        }
        // v.reach 已包含 MARGIN（与 canCellReachChunk 一致），此处不再重复外扩 MARGIN，避免双计 79 格触发多余 ring=2 建格
        for (SeedEntry s : cellSeeds(st, cx, cz)) {
            VerifiedSeed v = s.verified;
            if (v == null) {
                double dx0 = Math.max(0.0, Math.max(minX - s.initX, s.initX - maxX));
                double dz0 = Math.max(0.0, Math.max(minZ - s.initZ, s.initZ - maxZ));
                if (dx0 * dx0 + dz0 * dz0 > s.initReach * s.initReach) continue;
                v = s.verify(st);
            }
            if (!v.valid) continue;
            double sr = v.reach;
            double dx = Math.max(0.0, Math.max(minX - v.sx, v.sx - maxX));
            double dz = Math.max(0.0, Math.max(minZ - v.sz, v.sz - maxZ));
            if (dx * dx + dz * dz <= sr * sr) return true;
        }
        return false;
    }

    /** 离水缘 ed>0 格的 C1 连续缓坡岸曲线（近水缘 1–2 格平缓起步免 +2 陡坎，再平滑过渡为自然溪谷坡）。 */
    private static double creekBankRise(double ed, double vW) {
        if (ed <= 0.0) return 0.0;
        double s0 = 0.12 + 0.10 * vW;
        double s1 = WALL + 0.25 * vW;
        return ed <= 7.0 ? ed * (s0 + (s1 - s0) * (ed / 14.0)) : 3.5 * (s0 + s1) + (ed - 7.0) * s1;
    }

    /** 喀斯特暗河涌泉洞口（HEAD_KARST_CAVE）专属基岩陡坎护顶曲线（维持溶洞出口岩壁与深洞顶板连续连通）。 */
    private static double karstHeadWallRise(double ed, double vW) {
        if (ed <= 0.0) return 0.0;
        double s0 = 0.32 + 0.33 * vW;
        double s1 = WALL + 0.25 * vW;
        return ed <= 6.0 ? ed * (s0 + (s1 - s0) * (ed / 12.0)) : 3.0 * (s0 + s1) + (ed - 6.0) * s1;
    }

    /** 离高溪岸缘 ed 格处的保护面降深（近岸保持 0.55 缓坡护岸，远岸 C1 渐增至 1.15 防高溪跨 75 格误抬低溪）。 */
    private static double bankFloorDrop(double ed) {
        return ed <= 20.0 ? ed * (0.55 + 0.60 * (ed / 40.0)) : 17.0 + (ed - 20.0) * 1.15;
    }

    private static double pairCap(double ga, double ea, double sk, double eb, double pb, double wb) {
        double safeb = pb > sk ? Math.min(ga, pb - sk) : 0.0;
        double exb = ga - safeb;
        if (exb <= 0.0) return ga;
        double span = Math.min(Math.min(40.0, Math.max(3.0, exb * 1.85)), Math.max(Math.max(1.5, exb * 0.35), ea + eb));
        double capFull = safeb + exb * sstep01(eb / span);
        return wb < 1.0 ? ga + (capFull - ga) * wb : capFull;
    }

    private static double liftBankFloor(double sk, int nBr, double[] brE, double[] brP, double[] brW,
                                        int nCap, int[] capIdx) {
        double maxLift = 0.0;
        if (nCap == 0) {
            for (int i = 0; i < nBr; i++) {
                double lifti = (brP[i] - sk) * brW[i];
                if (lifti > maxLift) maxLift = lifti;
            }
            return sk + maxLift;
        }
        for (int i = 0; i < nBr; i++) {
            double pi = brP[i];
            double gi = pi - sk;
            if (gi <= maxLift) continue;
            double wi = brW[i];
            if (gi * wi <= maxLift) continue;
            double ei = brE[i];
            double cap = gi;
            for (int c = 0; c < nCap; c++) {
                int j = capIdx[c];
                double pj = brP[j];
                if (pj >= pi) continue;
                double cVal = pairCap(gi, ei, sk, brE[j], pj, brW[j]);
                if (cVal < cap) {
                    cap = cVal;
                    if (cap * wi <= maxLift) break;
                }
            }
            double lifti = cap * wi;
            if (lifti > maxLift) maxLift = lifti;
        }
        return sk + maxLift;
    }

    private static double[] atUncached(State st, CellMemo m, double x, double z, Creek[] cc) {
        double best = Double.MAX_VALUE, bw = 0, blv = 0, bd = 0, bsInc = 0, bFloorLv = Double.NaN, edge = Double.MAX_VALUE, minS0 = Double.MAX_VALUE;
        double[] brE = m.brE, brP = m.brP, brW = m.brW;
        int[] capIdx = m.capIdx;
        int nBr = 0, nCap = 0;
        double maxBrP = -Double.MAX_VALUE;
        final double margin2 = MARGIN * MARGIN;
        double[] fadSk = m.fadSk, fadF = m.fadF;
        int nFad = 0;
        for (Creek c : cc) {
                    if (x < c.minX || x > c.maxX || z < c.minZ || z > c.maxZ) continue;
                    boolean nearHead = Math.abs(x - c.xs[0]) <= 32.0 && Math.abs(z - c.zs[0]) <= 32.0;
                    if (nearHead) {
                        if (c.isStage2Invalid()) continue;
                        HeadMeta hm = c.headMeta();
                        if (hm.poolR > 0.5) {
                            double bx = hm.hx - 0.5 * hm.dx0, bz = hm.hz - 0.5 * hm.dz0;
                            double ddx = x - bx, ddz = z - bz;
                            double dB = Math.sqrt(ddx * ddx + ddz * ddz);
                            double rEff = hm.poolR;
                            if (hm.kind == Drainage.HEAD_MARSH && dB > 1e-6) {
                                double th = Math.atan2(ddz, ddx);
                                double ph = hm.hx * 0.031 + hm.hz * 0.017;
                                rEff *= (1.0 + 0.16 * Math.cos(2.0 * th + ph) + 0.10 * Math.sin(3.0 * th - ph));
                            }
                            if (dB <= rEff + 22.0) {
                                double winB = 1.0 - sstep01((dB - (rEff + 6.0)) / 16.0);
                                double seaR = sstep01((hm.lv0 - SEA - 0.5) / 2.5);
                                double sIncB = c.slopeIncAt(0, 0.0) * seaR;
                                double steepB = sstep01((c.waterSlopeAt(0, 0.0) - 0.08) / 0.24) * seaR;
                                double depB = hm.kind == Drainage.HEAD_KARST_CAVE ? 2.6 : (hm.kind == Drainage.HEAD_MARSH ? 1.15 : 1.75);
                                double bankLiftB = hm.kind == Drainage.HEAD_MARSH ? 0.10 * seaR
                                    : (hm.kind == Drainage.HEAD_KARST_CAVE
                                        ? Math.max(0.35 * seaR, 0.80 * sIncB + 0.55 * steepB)
                                        : (0.12 + 0.18 * sIncB + 0.20 * steepB) * seaR);
                                double wallRise = hm.kind == Drainage.HEAD_MARSH ? (dB - rEff) * 0.45
                                    : (hm.kind == Drainage.HEAD_KARST_CAVE
                                        ? karstHeadWallRise(dB - rEff, Math.max(sIncB, steepB))
                                        : creekBankRise(dB - rEff, Math.max(sIncB, steepB)));
                                double skB = dB <= rEff
                                    ? Drainage.carveBed(dB, rEff, hm.lv0, depB)
                                    : hm.lv0 + bankLiftB + wallRise;
                                if (dB <= rEff + 6.0) {
                                    if (skB < minS0) minS0 = skB;
                                } else {
                                    double fadeB = sstep01((dB - (rEff + 6.0)) / 16.0);
                                    if (fadeB < 1.0) {
                                        if (nFad == fadSk.length) {
                                            fadSk = java.util.Arrays.copyOf(fadSk, nFad * 2);
                                            fadF = java.util.Arrays.copyOf(fadF, nFad * 2);
                                            m.fadSk = fadSk; m.fadF = fadF;
                                        }
                                        fadSk[nFad] = skB; fadF[nFad] = fadeB; nFad++;
                                    }
                                }
                                double bEdge = dB - rEff;
                                if (winB > 0.0) {
                                    double bEdgeEff = winB < 1.0 ? bEdge + 34.0 * (1.0 - winB) : bEdge;
                                    double headFloor = dB <= rEff ? skB : (hm.lv0 + bankLiftB);
                                    double ep = Math.max(0.0, bEdgeEff);
                                    double hp = headFloor - bankFloorDrop(ep);
                                    if (nBr == brE.length) {
                                        brE = java.util.Arrays.copyOf(brE, nBr * 2);
                                        brP = java.util.Arrays.copyOf(brP, nBr * 2);
                                        brW = java.util.Arrays.copyOf(brW, nBr * 2);
                                        m.brE = brE; m.brP = brP; m.brW = brW;
                                    }
                                    brE[nBr] = ep; brP[nBr] = hp; brW[nBr] = winB;
                                    if (ep < 40.0) {
                                        if (nCap == capIdx.length) {
                                            capIdx = java.util.Arrays.copyOf(capIdx, nCap * 2);
                                            m.capIdx = capIdx;
                                        }
                                        capIdx[nCap++] = nBr;
                                    }
                                    if (hp > maxBrP) maxBrP = hp;
                                    nBr++;
                                }
                                double lvHead = MacroHydro.seaSnap(hm.lv0);
                                boolean takeHead;
                                if (bEdge < 0.0 && edge < 0.0) {
                                    takeHead = lvHead < blv - 1e-4 || (Math.abs(lvHead - blv) <= 1e-4 && bEdge < edge);
                                } else {
                                    takeHead = bEdge < edge;
                                }
                                if (takeHead) {
                                    edge = bEdge;
                                    best = dB;
                                    bw = rEff;
                                    bd = depB;
                                    blv = lvHead;
                                    bsInc = sIncB;
                                    bFloorLv = c.xs.length > 1 ? c.levelAt(0, 1.0) : lvHead;
                                }
                            }
                        }
                    }
                    int n = c.xs.length, ns = c.sx.length;
                    double[] csx = c.sx, csz = c.sz, csp = c.sp;
                    for (int k = 0; k + 1 < ns; k++) {
                        double ax = csx[k], az = csz[k], bx = csx[k + 1], bz = csz[k + 1];
                        if (x < (ax < bx ? ax : bx) - MARGIN || x > (ax > bx ? ax : bx) + MARGIN
                                || z < (az < bz ? az : bz) - MARGIN || z > (az > bz ? az : bz) + MARGIN) continue;
                        double ex = bx - ax, ez = bz - az;
                        double l2 = ex * ex + ez * ez;
                        double tk = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
                        double px = ax + ex * tk - x, pz = az + ez * tk - z;
                        double d2 = px * px + pz * pz;
                        if (d2 >= margin2) continue;
                        if (c.isStage2Invalid()) break;
                        double d = Math.sqrt(d2);
                        double pp = csp[k] + (csp[k + 1] - csp[k]) * tk;   // 原折线参数
                        int i = Math.min(n - 2, (int) pp);
                        double t = pp - i;
                        double w = c.halfWidth(pp);
                        double lv = c.levelAt(i, t);
                        double dep = (d <= Math.max(1.2, w) || d - w < edge) ? c.depthAt(pp) : 0;
                        double seaR = sstep01((lv - SEA - 0.5) / 2.5);
                        double seaZeroC = Math.abs(lv - SEA) <= 1e-4 ? 1.0 : 0.0;
                        double sInc = c.slopeIncAt(i, t) * seaR;
                        double steepC = sstep01((c.waterSlopeAt(i, t) - 0.08) / 0.24) * seaR;
                        double bankLift = (0.04 + 0.14 * sInc + 0.18 * steepC) * seaR;
                        double sk = d <= w ? Drainage.carveBed(d, w, lv, dep)
                            : (lv - 0.55 * seaZeroC) + bankLift + creekBankRise(d - w, Math.max(sInc, steepC));
                        double segWin;
                        if (d <= MARGIN - 32.0) {
                            if (sk < minS0) minS0 = sk;
                            segWin = 1.0;
                        } else {
                            double fade = sstep01((d - (MARGIN - 32.0)) / 32.0);
                            segWin = 1.0 - fade;
                            if (fade < 1.0) {
                                if (nFad == fadSk.length) {
                                    fadSk = java.util.Arrays.copyOf(fadSk, nFad * 2);
                                    fadF = java.util.Arrays.copyOf(fadF, nFad * 2);
                                    m.fadSk = fadSk; m.fadF = fadF;
                                }
                                fadSk[nFad] = sk; fadF[nFad] = fade; nFad++;
                            }
                        }
                        double sEdge = d - w;
                        if (segWin > 0.0) {
                            double ep = Math.max(0.0, sEdge);
                            double segFloor = d <= w ? sk : ((lv - 0.55 * seaZeroC) + bankLift);
                            double segP = segFloor - bankFloorDrop(ep);
                            if (nBr == brE.length) {
                                brE = java.util.Arrays.copyOf(brE, nBr * 2);
                                brP = java.util.Arrays.copyOf(brP, nBr * 2);
                                brW = java.util.Arrays.copyOf(brW, nBr * 2);
                                m.brE = brE; m.brP = brP; m.brW = brW;
                            }
                            brE[nBr] = ep; brP[nBr] = segP; brW[nBr] = segWin;
                            if (ep < 40.0) {
                                if (nCap == capIdx.length) {
                                    capIdx = java.util.Arrays.copyOf(capIdx, nCap * 2);
                                    m.capIdx = capIdx;
                                }
                                capIdx[nCap++] = nBr;
                            }
                            if (segP > maxBrP) maxBrP = segP;
                            nBr++;
                        }
                        // 按"距水缘"（距离 − 半宽）选：两溪相汇处细溪的中线可能更近，按中线距离选会把宽的那条水丢掉；同在水槽内时优先更低水面防交叉倒坡
                        boolean take;
                        if (sEdge < 0.0 && edge < 0.0) {
                            take = lv < blv - 1e-4 || (Math.abs(lv - blv) <= 1e-4 && sEdge < edge);
                        } else {
                            take = sEdge < edge;
                        }
                        if (take) {
                            edge = sEdge;
                            best = d;
                            bw = w;
                            bd = dep;
                            blv = lv;
                            bsInc = sInc;
                            bFloorLv = c.levelAt(i, 1.0);
                        }
                    }
        }
        if (minS0 < Double.MAX_VALUE && nBr > 0 && maxBrP > minS0) {
            minS0 = liftBankFloor(minS0, nBr, brE, brP, brW, nCap, capIdx);
        }
        int keepFad = 0;
        if (nFad > 0) {
            for (int k = 0; k < nFad; k++) {
                double skL = (nBr > 0 && maxBrP > fadSk[k])
                    ? liftBankFloor(fadSk[k], nBr, brE, brP, brW, nCap, capIdx) : fadSk[k];
                if (skL < minS0) {
                    fadSk[keepFad] = skL;
                    fadF[keepFad] = fadF[k];
                    keepFad++;
                }
            }
        }
        if (keepFad == 0) {
            if (best == Double.MAX_VALUE && minS0 == Double.MAX_VALUE) return NO_CREEK;
            return new double[]{best, bw, blv, bd, minS0, bsInc, bFloorLv};
        }
        double[] res = new double[7 + 2 * keepFad];
        res[0] = best; res[1] = bw; res[2] = blv; res[3] = bd; res[4] = minS0; res[5] = bsInc; res[6] = bFloorLv;
        for (int k = 0; k < keepFad; k++) {
            res[7 + 2 * k] = fadSk[k];
            res[7 + 2 * k + 1] = fadF[k];
        }
        return res;
    }

    // ===== 生成 =====

    static Creek[] creeksOf(int cx, int cz) {
        return creeksOf(STATE, cx, cz);
    }

    static Creek[] creeksOf(State st, int cx, int cz) {
        CellMemo m = cellMemo(st);
        long k = HashKeys.of(cx, cz);
        int slot = (cx * 31 + cz) & 63;
        if (m.ck[slot] == k && m.cv[slot] != null) return m.cv[slot];
        Creek[] c = st.cells.get(k);
        if (c == null) {
            CompletableFuture<Creek[]> existing = st.cellInFlight.get(k);
            if (existing != null) {
                c = existing.join();
            } else {
                CompletableFuture<Creek[]> mine = new CompletableFuture<>();
                existing = st.cellInFlight.putIfAbsent(k, mine);
                if (existing != null) {
                    c = existing.join();
                } else {
                    try {
                        c = st.cells.get(k);
                        if (c == null) {
                            c = build(st, cx, cz);
                            if (st.cells.size() > 48_000) st.cells.clear();
                            Creek[] prev = st.cells.putIfAbsent(k, c);
                            if (prev != null) c = prev;
                        }
                        mine.complete(c);
                    } catch (Throwable t) {
                        mine.completeExceptionally(t);
                        throw t;
                    } finally {
                        st.cellInFlight.remove(k, mine);
                    }
                }
            }
        }
        m.ck[slot] = k;
        m.cv[slot] = c;
        return c;
    }

    private static boolean isMtnFlankCell(double ccx, double ccz, double mtnF) {
        return mtnF >= 0.30;
    }

    /** 活火山山麓环状冷泉涌出点列表 {sx, sz, tagBitsAsDouble}（仅依宏观火山信息，避免递归最终地形，且与 cellSeeds 同源）。 */
    private static java.util.List<double[]> volcanoBasalSpringsInCell(State st, int cx, int cz, double p) {
        double x0 = cx * CELL, x1 = x0 + CELL, z0 = cz * CELL, z1 = z0 + CELL;
        double ccx = x0 + 0.5 * CELL, ccz = z0 + 0.5 * CELL;
        java.util.List<double[]> out = null;
        for (double[] vo : com.wegener.terrain.macro.MacroTerrain.volcanoCandidates(ccx, ccz)) {
            if (vo[4] > 0.5 || vo[5] > 0.5 || (vo.length > 7 && vo[7] == 2)) continue;
            double rMax = 0.78 * vo[2];
            if (vo[0] + rMax < x0 || vo[0] - rMax > x1 || vo[1] + rMax < z0 || vo[1] - rMax > z1) continue;
            double summitH = com.wegener.terrain.macro.MacroTerrain.heightMacro(vo[0], vo[1]);
            if (p < 0.18 && summitH < 220.0) continue;
            long vk = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
            double rc0 = com.wegener.terrain.macro.MacroTerrain.craterRadius(vk, 0) * vo[2];
            double bestRimA = Double.NaN;
            if (rc0 > 0.0 && summitH >= 95.0) {
                double bestRimH = Double.POSITIVE_INFINITY;
                for (int m = 0; m < 16; m++) {
                    double a = m * (Math.PI * 0.125);
                    double rr = 1.05 * rc0 * com.wegener.terrain.macro.MacroTerrain.craterShape(vk, 0, a);
                    double rh = com.wegener.terrain.macro.MacroTerrain.heightMacro(vo[0] + rr * Math.cos(a), vo[1] + rr * Math.sin(a));
                    if (rh < bestRimH) {
                        bestRimH = rh;
                        bestRimA = a;
                    }
                }
            }
            int nSprings = p >= 0.45 ? 6 : (p >= 0.25 ? 5 : 4);
            double basePhase = 6.2831853 * hash01(st.seed, vk, 0x5911L, 0L);
            for (int k = 0; k < nSprings; k++) {
                double ang = basePhase + (2.0 * Math.PI * k) / nSprings
                    + 0.38 * (hash01(st.seed, vk, 0x5912L, k) - 0.5);
                if (!Double.isNaN(bestRimA)) {
                    double dAng = Math.atan2(Math.sin(ang - bestRimA), Math.cos(ang - bestRimA));
                    if (Math.abs(dAng) < 0.14) ang += dAng >= 0.0 ? 0.22 : -0.22;
                }
                double qRing = 0.56 + 0.18 * hash01(st.seed, vk, 0x5913L, k);
                double sx = vo[0] + qRing * vo[2] * Math.cos(ang);
                double sz = vo[1] + qRing * vo[2] * Math.sin(ang);
                if (sx >= x0 && sx < x1 && sz >= z0 && sz < z1) {
                    if (out == null) out = new java.util.ArrayList<>(nSprings);
                    long tag = vk ^ (0x5914L + k * 31L);
                    out.add(new double[]{sx, sz, Double.longBitsToDouble(tag)});
                }
            }
        }
        return out == null ? java.util.Collections.emptyList() : out;
    }

    private static final ThreadLocal<double[]> WB_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    /** 连续 Montgomery–Dietrich 沟头起溪密度：由无截断 Fu–Budyko 有效径流比 rawR C1 光滑驱动 × 坡度 × 岩性不透水度（废除旧 0.28 硬悬崖与 borealSurplus 补丁）。 */
    private static int creekSeedCount(long seed, int cx, int cz, double ccx, double ccz, double rawR, double mtnF) {
        double rEx = Math.max(0.0, rawR - P_MIN);
        if (rEx <= 1e-6) return 0;
        double rDrive = (rEx * rEx) / (rEx * rEx + 0.36 * rEx + 0.045);
        double carb = com.wegener.terrain.Relief.geology(ccx, ccz)[15];
        double karstSuppress = 1.0 - 0.62 * sstep01((carb - 0.34) / 0.36);
        double activeVolcW = com.wegener.terrain.macro.MacroTerrain.activeVolcanoProxWeight(ccx, ccz);
        double effMtnF = mtnF * (1.0 - 0.85 * activeVolcW);
        return (int) Math.floor(SEEDS_PER_P * rDrive * (0.95 + 2.25 * effMtnF) * karstSuppress + hash01(seed, cx, cz, 0));
    }

    /** 按 Wave 2 Fu–Budyko 水分盈余放行寒温带冰蚀盾地及湿润区湖泊地表出流溪。 */
    static boolean pondOutCellAllowed(int cx, int cz, double p, double climP) {
        if (climP < 0.14) return false;
        double ccx = cx * (double) CELL + CELL * 0.5, ccz = cz * (double) CELL + CELL * 0.5;
        double[] wb = WB_SCRATCH.get();
        MacroClimate.waterBalanceMmInto(ccx, ccz, com.wegener.terrain.macro.MacroTerrain.height(ccx, ccz), wb);
        return wb[0] / Math.max(60.0, wb[1]) >= 0.72;
    }

    static boolean pondInCellAllowed(int cx, int cz, double p, double climP) {
        if (climP < 0.18) return false;
        double ccx = cx * (double) CELL + CELL * 0.5, ccz = cz * (double) CELL + CELL * 0.5;
        double[] wb = WB_SCRATCH.get();
        MacroClimate.waterBalanceMmInto(ccx, ccz, com.wegener.terrain.macro.MacroTerrain.height(ccx, ccz), wb);
        return wb[0] / Math.max(60.0, wb[1]) >= 0.95;
    }

    private static Creek[] build(State state, int cx, int cz) {
        double ccx = cx * CELL + CELL / 2.0, ccz = cz * CELL + CELL / 2.0;
        if (MacroHydro.isSeaOrLakeCell(ccx, ccz)) return NONE;   // 海 / 湖格
        double p = MacroHydro.cellRunoffP(cx, cz);
        double rawR = MacroHydro.cellRunoffRaw(cx, cz);
        double effP = Math.max(0.08, rawR);   // 0.9.1 无截断 Fu–Budyko 径流比（保留雨林~3.0至旱地~0.10的真实溪宽分化）
        double[] hw = MacroHydro.headwaterInCell(cx, cz);
        // 0088 山区溪源加密：山地坡陡产流快，一级小溪密度明显高于平原
        double mtnF = Math.max(0, Math.min(1, (com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz) - 140) / 100));
        int n = creekSeedCount(state.seed, cx, cz, ccx, ccz, rawR, mtnF);
        java.util.List<double[]> vSprings = p >= 0.10 ? volcanoBasalSpringsInCell(state, cx, cz, p) : java.util.Collections.emptyList();
        double climP = MacroHydro.cellClimP(cx, cz);
        boolean allowPondOut = pondOutCellAllowed(cx, cz, p, climP);
        boolean hasPiedmontCand = GlacialPiedmontLakes.hasCandidateInCell(cx, cz);
        if (n == 0 && hw == null && vSprings.isEmpty() && !allowPondOut && !hasPiedmontCand) return NONE;
        List<Creek> out = new ArrayList<>();
        Creek[][] extCells = new Creek[25][];   // 0132 按 5×5 邻格按需惰性取终稿溪 + 可达距离预筛（免触发远处级联建格）
        if (hw != null) {
            // 独立大河源头定向汇源支流：严格限定在上游半平面内，沿 D8 入流最陡高程方位生成 2–3 条支流并平滑接入河源
            int nHw = (int) hw[2];
            boolean hasDn = hw.length > 7;
            double dnAng = hasDn ? hw[7] : 0.0;
            double[] aim = hasDn
                ? new double[]{hw[0] + 3.0 * Math.cos(dnAng), hw[1] + 3.0 * Math.sin(dnAng)}
                : new double[]{hw[0], hw[1]};
            double upBase = dnAng + Math.PI;
            double hwMinX = (cx - 2) * CELL + SAFE_5X5_PAD, hwMaxX = (cx + 3) * CELL - SAFE_5X5_PAD;
            double hwMinZ = (cz - 2) * CELL + SAFE_5X5_PAD, hwMaxZ = (cz + 3) * CELL - SAFE_5X5_PAD;
            double qHeadTot = hw.length > 8 ? Math.max(0.0, hw[8]) : 0.0;
            List<Creek> hwFeeders = new ArrayList<>(4);
            double[] hwWeights = new double[4];
            int feedersOk = 0;
            for (int k = 0; k < nHw; k++) {
                double baseAng = hw[3 + k] + 0.22 * (hash01(state.seed, cx, cz, 8100 + k) - 0.5);
                double bestAng = Double.NaN;
                double bestH = -1e9;
                for (int cIdx = 0; cIdx < 3; cIdx++) {
                    double candAng = cIdx == 0 ? baseAng : (cIdx == 1 ? baseAng + 0.42 : baseAng - 0.42);
                    if (hasDn && Math.cos(candAng - dnAng) > 0.15) continue;
                    double hs = dirSurf(state, hw[0] + 100.0 * Math.cos(candAng), hw[1] + 100.0 * Math.sin(candAng));
                    if (hs > bestH) { bestH = hs; bestAng = candAng; }
                }
                if (Double.isNaN(bestAng)) continue;
                long tag = 0x5EEDL * 1_000_003L + cx * 7919L + cz * 104729L + k;
                Creek cr = null;
                double mDist = 220.0 + 130.0 * hash01(state.seed, cx, cz, 8250 + k);
                double msx = hw[0] + mDist * Math.cos(bestAng), msz = hw[1] + mDist * Math.sin(bestAng);
                if (hw[6] >= 115.0 && msx >= hwMinX && msx <= hwMaxX && msz >= hwMinZ && msz <= hwMaxZ) {
                    double hUp240 = dirSurf(state, hw[0] + 240.0 * Math.cos(bestAng), hw[1] + 240.0 * Math.sin(bestAng));
                    double hUpM = dirSurf(state, msx, msz);
                    if (Math.max(hUp240, hUpM) >= hw[6] + 15.0) {
                        cr = trace(state, msx, msz, tag ^ 0x51A7L, out, cx, cz, extCells, 22, null, null, aim);
                    }
                }
                if (cr == null) {
                    double dist = 96.0 + 68.0 * hash01(state.seed, cx, cz, 8200 + k);
                    cr = trace(state, hw[0] + dist * Math.cos(bestAng), hw[1] + dist * Math.sin(bestAng),
                               tag, out, cx, cz, extCells, 16, null, null, aim);
                }
                if (cr == null) {
                    double dist2 = 54.0 + 26.0 * hash01(state.seed, cx, cz, 8300 + k);
                    cr = trace(state, hw[0] + dist2 * Math.cos(bestAng), hw[1] + dist2 * Math.sin(bestAng),
                               tag ^ 0x9E37L, out, cx, cz, extCells, 16, null, null, aim);
                }
                if (cr != null) {
                    add(out, cr, cx, cz);
                    double wk = (hw.length > 9 + k && hw[9 + k] > 1e-6) ? hw[9 + k] : Math.max(0.25, qHeadTot / Math.max(1, nHw));
                    if (hwFeeders.size() < hwWeights.length) hwWeights[hwFeeders.size()] = wk;
                    hwFeeders.add(cr);
                    feedersOk++;
                }
            }
            if (feedersOk < 2) {
                double[] cAng = {upBase, upBase + 0.45, upBase - 0.45, upBase + 0.90, upBase - 0.90, upBase + 1.35, upBase - 1.35};
                double[] cSurf = new double[cAng.length];
                for (int cIdx = 0; cIdx < cAng.length; cIdx++) {
                    cSurf[cIdx] = dirSurf(state, hw[0] + 85.0 * Math.cos(cAng[cIdx]), hw[1] + 85.0 * Math.sin(cAng[cIdx]));
                }
                for (int i = 0; i < cAng.length; i++) {
                    for (int j = i + 1; j < cAng.length; j++) {
                        if (cSurf[j] > cSurf[i]) {
                            double ts = cSurf[i]; cSurf[i] = cSurf[j]; cSurf[j] = ts;
                            double ta = cAng[i]; cAng[i] = cAng[j]; cAng[j] = ta;
                        }
                    }
                }
                for (int cIdx = 0; cIdx < cAng.length && feedersOk < 2; cIdx++) {
                    if (hasDn && Math.cos(cAng[cIdx] - dnAng) > 0.15) continue;
                    long tag = 0x5EEDL * 1_000_003L + cx * 7919L + cz * 104729L + 100L + cIdx;
                    Creek cr = trace(state, hw[0] + 92.0 * Math.cos(cAng[cIdx]), hw[1] + 92.0 * Math.sin(cAng[cIdx]),
                                     tag, out, cx, cz, extCells, 16, null, null, aim);
                    if (cr == null) {
                        cr = trace(state, hw[0] + 56.0 * Math.cos(cAng[cIdx]), hw[1] + 56.0 * Math.sin(cAng[cIdx]),
                                   tag ^ 0xA55AL, out, cx, cz, extCells, 16, null, null, aim);
                    }
                    if (cr == null) {
                        cr = trace(state, hw[0] + 34.0 * Math.cos(cAng[cIdx]), hw[1] + 34.0 * Math.sin(cAng[cIdx]),
                                   tag ^ 0x5A33L, out, cx, cz, extCells, 16, null, null, aim);
                    }
                    if (cr != null) {
                        add(out, cr, cx, cz);
                        if (hwFeeders.size() < hwWeights.length) hwWeights[hwFeeders.size()] = Math.max(0.25, qHeadTot * 0.35);
                        hwFeeders.add(cr);
                        feedersOk++;
                    }
                }
            }
            if (qHeadTot > 0.0 && !hwFeeders.isEmpty()) {
                // 仅对真正接入本河源（落点距河源 <= 64m 或并入本组另一汇源主溪）的支流归一化分配 Q_河源，保证河源汇口 ΣQ == Q_河源
                boolean[] delivers = new boolean[hwFeeders.size()];
                int nDeliv = 0;
                for (int fi = 0; fi < hwFeeders.size(); fi++) {
                    Creek fc = hwFeeders.get(fi);
                    if (fc.into == null) {
                        int last = fc.xs.length - 1;
                        double dEnd = hypotFast(fc.xs[last] - hw[0], fc.zs[last] - hw[1]);
                        if (dEnd <= 64.0) { delivers[fi] = true; nDeliv++; }
                    } else if (hwFeeders.contains(fc.into)) {
                        delivers[fi] = true; nDeliv++;
                    }
                }
                double wSum = 0.0;
                double[] lenW = new double[hwFeeders.size()];
                for (int fi = 0; fi < hwFeeders.size(); fi++) {
                    if (nDeliv == 0 || delivers[fi]) {
                        Creek fc = hwFeeders.get(fi);
                        double fcLen = Math.max(24.0, fc.cum[fc.cum.length - 1]);
                        lenW[fi] = hwWeights[fi] * Math.sqrt(fcLen / 120.0);
                        wSum += lenW[fi];
                    }
                }
                if (wSum > 1e-9) {
                    // 河源总起流量由表面汇源小溪（~72%）与河源泉眼地下水基流（~28%）闭合，保留 Hack 长度上限防短溪异常膨胀
                    double surfaceShareTot = qHeadTot * 0.72;
                    for (int fi = 0; fi < hwFeeders.size(); fi++) {
                        if (nDeliv == 0 || delivers[fi]) {
                            Creek fc = hwFeeders.get(fi);
                            double fcLen = fc.cum[fc.cum.length - 1];
                            double rawShare = surfaceShareTot * (lenW[fi] / wSum);
                            // 短汇源溪受实际汇水长度与 Hack 定律物理流量上限约束，杜绝 35m 极短溪强行膨胀十余倍；余量由河源地下水泉眼补齐
                            double qNat = com.wegener.hydro.Discharge.fromLength(fcLen, effP);
                            double maxShare = Math.max(0.45, qNat * 1.65 + 0.30 * Math.sqrt(Math.max(0.0, qNat)));
                            double lenGate = sstep01((fcLen - 20.0) / 140.0);
                            double shareCap = qNat + (maxShare - qNat) * (0.25 + 0.75 * lenGate);
                            fc.headShareQ = Math.min(rawShare, shareCap);
                        }
                    }
                }
            }
        }
        boolean mtnFlank = isMtnFlankCell(ccx, ccz, mtnF);
        int seedSteps = mtnFlank ? MTN_MAX_STEPS : MAX_STEPS;
        for (int i = 0; i < n; i++) {
            double sx = cx * CELL + hash01(state.seed, cx, cz, 2 * i + 1) * CELL;
            double sz = cz * CELL + hash01(state.seed, cx, cz, 2 * i + 2) * CELL;
            Creek cr = trace(state, sx, sz, cx * 1_000_003L + cz * 7919L + i, out, cx, cz, extCells, seedSteps, null, null, null, null, Double.NaN, mtnFlank, effP);
            add(out, cr, cx, cz);
        }
        for (double[] sp : vSprings) {
            Creek cr = trace(state, sp[0], sp[1], Double.doubleToRawLongBits(sp[2]),
                out, cx, cz, extCells, seedSteps, null, null, null, null, Double.NaN, mtnFlank, effP);
            add(out, cr, cx, cz);
        }
        // 0080q 湖的出流溪：本格内（4 个 256 小湖单元）抽到出流、过了宏观预筛的候选湖，以出口为溪源（按 Budyko 水分盈余放行寒带）。
        if (allowPondOut) {
            boolean allowPondIn = pondInCellAllowed(cx, cz, p, climP);
            for (int gz = 2 * cz; gz <= 2 * cz + 1; gz++) {
                for (int gx = 2 * cx; gx <= 2 * cx + 1; gx++) {
                    Ponds.RawCell rc = Ponds.rawCell(state.ponds, gx, gz);
                    double[][] raw = rc.q;
                    for (int i = 0; i < raw.length; i++) {
                        if (raw[i][Ponds.I_OUT] < 0.5) continue;
                        double pondLv = Ponds.accepted(state.ponds, rc, gx, gz, i);
                        if (Double.isNaN(pondLv)) continue;
                        double[][] st = Ponds.outletStart(raw[i], pondLv);   // {湖内点 + pondLv, 湖岸外溢出点}
                        // 从湖岸外的溢出点往下追（湖本在洼地里，从湖内追会困在湖盆）；最多 OUT_STEPS 步——只需接上最近的溪/河，接不上就是渗流湖
                        Creek cr = trace(state, st[1][0], st[1][1], 0x0D0DL * 1_000_003L + gx * 7919L + gz * 104729L + i, out, cx, cz, extCells, OUT_STEPS, st[0],
                                         new double[]{raw[i][Ponds.I_X], raw[i][Ponds.I_Z], raw[i][Ponds.I_R]});
                        add(out, cr, cx, cz);
                    }
                }
            }
            // 0085 入湖溪：大湖（半径 ≥ CHAIN_R_MIN）四周较高的坡上撒入湖溪，按 Budyko 水分盈余门控
            if (allowPondIn) {
                for (int gz = 2 * cz; gz <= 2 * cz + 1; gz++) {
                    for (int gx = 2 * cx; gx <= 2 * cx + 1; gx++) {
                        Ponds.RawCell rc = Ponds.rawCell(state.ponds, gx, gz);
                        double[][] raw = rc.q;
                        for (int i = 0; i < raw.length; i++) {
                            double[] q = raw[i];
                            if (!Ponds.allowsInflowCreek(q)) continue;
                            double pondLv = Ponds.accepted(state.ponds, rc, gx, gz, i);
                            if (Double.isNaN(pondLv)) continue;
                            int nIn = p < 0.58 ? Math.min(2, 1 + (int) (q[Ponds.I_R] / 16)) : Math.min(4, 1 + (int) (q[Ponds.I_R] / 12));
                            // 溪源放在湖的上坡方向 ±60°（取向面梯度的反向）、湖外 40–90 格：顺坡就流向湖盆
                            double px0 = snap(q[Ponds.I_X]), pz0 = snap(q[Ponds.I_Z]);
                            double ugx = dirSurf(state, px0 + GRAD, pz0) - dirSurf(state, px0 - GRAD, pz0);
                            double ugz = dirSurf(state, px0, pz0 + GRAD) - dirSurf(state, px0, pz0 - GRAD);
                            double up = Math.atan2(ugz, ugx);
                            for (int k = 0; k < nIn; k++) {
                                double ang = up + (nIn == 1 ? 0 : -1.05 + 2.1 * k / (nIn - 1)) + 0.3 * (hash01(state.seed, gx, gz * 17L + i, 7002 + k) - 0.5);
                                double dist = Ponds.reach(q) + 40 + 50 * hash01(state.seed, gx, gz, 7100 + 13 * i + k);
                                double sx = q[Ponds.I_X] + dist * Math.cos(ang), sz = q[Ponds.I_Z] + dist * Math.sin(ang);
                                Creek cr = trace(state, sx, sz, 0x1A5EL * 1_000_003L + gx * 7919L + gz * 104729L + i * 31L + k,
                                    out, cx, cz, extCells, MAX_STEPS, null, null, null, q, pondLv);
                                add(out, cr, cx, cz);
                            }
                        }
                    }
                }
            }
        }
        // 0.6.0 冰川山麓湖终碛决口融水出流溪（严格单向从山麓湖溢出口追迹下泄）
        if (hasPiedmontCand) {
            double[] po = GlacialPiedmontLakes.outletInCell(cx, cz);
            if (po != null) {
                Creek cr = trace(state, po[2], po[3], 0x61AC1AL * 1_000_003L + cx * 7919L + cz * 104729L,
                    out, cx, cz, extCells, GP_OUT_STEPS, new double[]{po[0], po[1], po[4]},
                    new double[]{po[5], po[6], 60.0});
                add(out, cr, cx, cz);
            }
        }
        // 0107 支流上游长度（下游溪在汇口以下按"本溪 + 全部上游支流"的总长加宽）：0126 起不在建格时回填，改由 Creek.tribCum 首次查宽时按键收集
        //（跨格支流并入的是邻格已缓存的终稿溪，不能改它）
        for (Creek c : out) c.p = effP;   // 0123 / 0.9.1 无截断 Fu–Budyko 径流换算用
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
     */
    static int rank(State st, int cx, int cz) {
        return st.rank[(cx & 1) | ((cz & 1) << 1)];
    }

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

    private static Creek trace(State state, double x, double z, long tag, List<Creek> earlier, int cx, int cz, Creek[][] extCells) {
        return trace(state, x, z, tag, earlier, cx, cz, extCells, MAX_STEPS, null, null, null);
    }

    private static Creek trace(State state, double x, double z, long tag, List<Creek> earlier, int cx, int cz, Creek[][] extCells, int maxSteps, double[] head, double[] src) {
        return trace(state, x, z, tag, earlier, cx, cz, extCells, maxSteps, head, src, null);
    }

    private static Creek trace(State state, double x, double z, long tag, List<Creek> earlier, int cx, int cz, Creek[][] extCells, int maxSteps, double[] head, double[] src, double[] aimTarget) {
        return trace(state, x, z, tag, earlier, cx, cz, extCells, maxSteps, head, src, aimTarget, null, Double.NaN);
    }

    private static Creek trace(State state, double x, double z, long tag, List<Creek> earlier, int cx, int cz, Creek[][] extCells, int maxSteps, double[] head, double[] src, double[] aimTarget, double[] targetPondQ, double targetPondLv) {
        return trace(state, x, z, tag, earlier, cx, cz, extCells, maxSteps, head, src, aimTarget, targetPondQ, targetPondLv, false, Math.max(0.08, MacroHydro.cellRunoffRaw(cx, cz)));
    }

    /** maxSteps：最多步数；head：非空时作为溪的第 0 个节点（湖的出流溪从湖内接出，见 build）；
     *  src：出流溪的源湖中心——0080r 湖串：追到别的湖（Ponds.chainLevel）就汇入；
     *  aimTarget：非空时温柔引导干流源头支流朝 {hx, hz} 汇入；
     *  targetPondQ / targetPondLv：入湖溪允许顺坡流入的目标小湖；
     *  mtnFlank：真实山地高起伏区标记（与全域统一 5×5 窗步长解耦）。 */
    private static Creek trace(State state, double x, double z, long tag, List<Creek> earlier, int cx, int cz, Creek[][] extCells, int maxSteps, double[] head, double[] src, double[] aimTarget, double[] targetPondQ, double targetPondLv, boolean mtnFlank, double effP) {
        if (inWater(x, z)) return null;
        if (head == null && aimTarget == null
                && com.wegener.terrain.macro.MacroTerrain.isPorousActiveVolcanoUpper(x, z)) {
            return null;
        }
        double bfInit = MacroHydro.finalHeightProbe(snap(x), snap(z));
        if (bfInit < SEA + (aimTarget != null ? 0.4 : 2.0)) return null;   // 海/海边（陆海按河槽面判，见下；吸附格点与 dirSurf 共用缓存）
        double[] cr5 = cellMemo(state).cr5;
        if (head == null && aimTarget == null && bfInit < 112.0
                && CoastalDynamics.seaCliffRetreatInto(x, z, cr5)
                && cr5[0] >= 0.35 && cr5[1] <= 2.0) {
            return null;
        }
        double h = dirSurf(state, x, z);
        boolean mtnTrace = head == null && mtnFlank;
        boolean longReach = head == null && maxSteps > 20;
        int stepCap = (mtnTrace || longReach) ? maxSteps * 2 : maxSteps;
        double[] xs = new double[stepCap + 24], zs = new double[stepCap + 24], hs = new double[stepCap + 24];
        int n = 0;
        double dx = 0, dz = 0, lvMin = h - INSET, join = Double.NaN;
        // 与 Stage-2 终验 cutLim = 12.0 严格同口径（含 INSET=0.25 即沿程爬升 <= 11.75m），
        // 杜绝追踪期放行 12..15m 穿脊溪沦为僵尸溪并连坐下游正常支流
        double cutMax = MAX_CUT;
        Creek into = null;
        int intoSeg = 0;
        double intoT = 0;
        boolean stuck = false;
        int spillFrom = -1;   // 0086 溢出模式起点（-1 = 未进入）
        int spillCount = 0;
        double spillH = Double.MAX_VALUE;
        double spillUx = 0.0, spillUz = 0.0;
        boolean hasSpillDir = false;
        int yazooSteps = 0;
        final int YAZOO_MAX_STEPS = 8;
        double yazooMinBase = Double.POSITIVE_INFINITY;
        boolean bound5x5 = maxSteps > 20;
        double minSafeX = (cx - 2) * CELL + SAFE_5X5_PAD, maxSafeX = (cx + 3) * CELL - SAFE_5X5_PAD;
        double minSafeZ = (cz - 2) * CELL + SAFE_5X5_PAD, maxSafeZ = (cz + 3) * CELL - SAFE_5X5_PAD;
        double headCapLv = (head != null && head.length >= 3 && Double.isFinite(head[2])) ? head[2] : Double.NaN;
        if (head != null) { xs[n] = head[0]; zs[n] = head[1]; hs[n] = Double.isFinite(headCapLv) ? Math.min(h, headCapLv + INSET) : h; n++; }
        double distTraveled = 0.0;
        double maxDist = maxSteps * STEP;
        double foldW = 0.0;
        for (int step = 0; step <= stepCap && (!(mtnTrace || longReach) || distTraveled <= maxDist); step++) {
            xs[n] = x; zs[n] = z; hs[n] = h; n++;
            if ((step & 7) == 0) {
                foldW = Math.min(1.0, Math.max(0.0, com.wegener.terrain.macro.MacroTerrain.geology(x, z)[19] / 68.0));
            }
            double aimDist = Double.POSITIVE_INFINITY;
            if (aimTarget != null && step > 0) {
                double adx = aimTarget[0] - x, adz = aimTarget[1] - z;
                aimDist = Math.sqrt(adx * adx + adz * adz);
            }
            if (aimDist <= 26.0) {
                double jAimRaw = MacroHydro.channelLevel(aimTarget[0], aimTarget[1]);
                double jAim = resolveLandingJoinLevel(aimTarget[0], aimTarget[1], jAimRaw);
                if (!Double.isNaN(jAim)) {
                    join = jAim;
                    if (aimDist > 12.0) {
                        double mx = 0.5 * (x + aimTarget[0]), mz = 0.5 * (z + aimTarget[1]);
                        double hm = Math.max(jAim + INSET, dirSurf(state, mx, mz));
                        xs[n] = mx; zs[n] = mz; hs[n] = hm; n++;
                    }
                    xs[n] = aimTarget[0]; zs[n] = aimTarget[1]; hs[n] = jAim + INSET; n++;
                    break;
                }
            }
            double jl = step == 0 ? Double.NaN : joinLevel(x, z);   // 0132 step=0 的 (x,z) 已在入口 inWater 验证非水
            if (step > 0 && n >= 2 && Double.isNaN(jl)) {
                double mx = 0.5 * (xs[n - 2] + x), mz = 0.5 * (zs[n - 2] + z);
                double jlMid = joinLevel(mx, mz);
                if (!Double.isNaN(jlMid)) {
                    x = mx;
                    z = mz;
                    xs[n - 1] = mx;
                    zs[n - 1] = mz;
                    jl = jlMid;
                }
            }
            if (Double.isNaN(jl) && step > 0) {
                if (targetPondQ != null && Ponds.allowsInflowCreek(targetPondQ)
                        && Ponds.inPondInterior(targetPondQ, x, z, targetPondLv)) {
                    join = targetPondLv;
                    break;
                }
                double pj = Ponds.pondJoin(state.ponds, x, z, src);
                if (Double.isNaN(pj) && n >= 2) {
                    double mx = 0.5 * (xs[n - 2] + x), mz = 0.5 * (zs[n - 2] + z);
                    double pjMid = Ponds.pondJoin(state.ponds, mx, mz, src);
                    if (!Double.isNaN(pjMid)) {
                        x = mx; z = mz;
                        xs[n - 1] = mx; zs[n - 1] = mz;
                        pj = pjMid;
                    }
                }
                if (!Double.isNaN(pj)) { join = pj; break; }
                double gpj = h <= 186.0 ? GlacialPiedmontLakes.joinLevel(x, z, src) : Double.NaN;
                if (Double.isNaN(gpj) && h <= 186.0 && n >= 2) {
                    double mx = 0.5 * (xs[n - 2] + x), mz = 0.5 * (zs[n - 2] + z);
                    double gpjMid = GlacialPiedmontLakes.joinLevel(mx, mz, src);
                    if (!Double.isNaN(gpjMid)) {
                        x = mx; z = mz;
                        xs[n - 1] = mx; zs[n - 1] = mz;
                        gpj = gpjMid;
                    }
                }
                if (!Double.isNaN(gpj)) { join = gpj; break; }
            }
            boolean yazooSteer = false;
            double[] yazooFd = null;
            if (!Double.isNaN(jl)) {
                // 0080o：到达判据是"离河槽边 ≤ 半步"，沿溪走向补落进实湿河槽，并按最终落点重采真实河/湖水面（防瀑布崖顶错锁高水位与干三角洲翅早停）。
                double[] e = toChannel(x, z, dx, dz);
                double jx = e != null ? e[0] : x, jz = e != null ? e[1] : z;
                double jlActual = resolveLandingJoinLevel(jx, jz, jl);
                boolean flatBody = !Double.isNaN(actualLakeWaterLevel(jx, jz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(jx, jz));
                double bfCur = MacroHydro.finalHeight(x, z);
                double bfPrev = n >= 2 ? MacroHydro.finalHeight(xs[n - 2], zs[n - 2]) : bfCur;
                yazooMinBase = Math.min(yazooMinBase, Math.min(bfCur, bfPrev));
                double trueFloor = Math.min(lvMin, yazooMinBase - INSET);
                double riseTol = aimTarget != null ? 1.5 : 0.75;
                if (!flatBody && jlActual > trueFloor + riseTol) {
                    if (jlActual > trueFloor + 10.0) {
                        return null;
                    }
                    // Yazoo 顺谷延迟汇入：当前河面高于本溪实际可达水位，拒绝强行抬升，改沿干流下游切向平行走一段寻找低位汇口
                    double[] fdY = MacroHydro.channelFlowDir(x, z);
                    if (fdY != null && yazooSteps < YAZOO_MAX_STEPS && step < stepCap) {
                        yazooSteer = true;
                        yazooFd = fdY;
                        yazooSteps++;
                    } else {
                        return null;
                    }
                } else {
                    if (flatBody && jlActual > trueFloor + (aimTarget != null ? 2.0 : JOIN_RISE)) {
                        return null;
                    }
                    if (!mtnTrace && aimTarget == null && MacroHydro.isInSeaMouthZone(jx, jz, 220.0)) {
                        return null;
                    }
                    join = jlActual;
                    if (e != null) {
                        if (hypotFast(e[0] - x, e[1] - z) > 20.0 && n + 1 < xs.length) {
                            double mx = 0.5 * (x + e[0]), mz = 0.5 * (z + e[1]);
                            xs[n] = mx; zs[n] = mz; hs[n] = Math.max(jlActual + INSET, dirSurf(state, mx, mz)); n++;
                        }
                        if (n < xs.length) { xs[n] = e[0]; zs[n] = e[1]; hs[n] = jlActual + INSET; n++; }
                    }
                    break;
                }
            }
            // 并入本格先追出的溪（同一条谷里的几条溪不再并排平行走——0080j 水文图实证）。格内追踪顺序固定，结果与求解顺序无关。
            // 0126 也并入 8 邻域（3×3，恰与 4-着色 rank 正常着色严格对应）里更高优先级邻格的终稿溪（ext）。
            if (step == 0 && aimTarget == null && head == null && src == null) {
                if (nearCreek(state, earlier, cx, cz, extCells, x, z, false) != null) return null;
            }
            if (step > 0 && (aimTarget == null || (aimTarget[0] - x) * (aimTarget[0] - x) + (aimTarget[1] - z) * (aimTarget[1] - z) > 48.0 * 48.0)) {
                Object[] m = nearCreek(state, earlier, cx, cz, extCells, x, z, true);
                if (m != null) {
                    double[] p = (double[]) m[1];
                    into = (Creek) m[0]; intoSeg = (int) p[3]; intoT = p[4];
                    xs[n] = p[0]; zs[n] = p[1]; hs[n] = p[2] + INSET; n++; join = p[2];
                    break;
                }
            }
            if ((spillFrom < 0 || n - spillFrom >= STUCK_N) && stuck(xs, zs, n, mtnTrace)) {
                // 0086 灌满溢出：困在小洼里打转时先单次探测 FastScape 真实低谷出口，若无明显下泄谷口再按粗格流向（D8）走出洼地；走出洼地后最多重触发一次。
                if (spillFrom >= 0 || (mtnTrace && spillCount >= 2)) { stuck = true; break; }
                spillFrom = n;
                spillH = h;
                spillCount++;
                hasSpillDir = false;
                if (aimTarget == null && (mtnTrace || h > SEA + 12.0)) {
                    int cdirSpill = MacroHydro.cellDir(x, z);
                    boolean cdirDownOk = false;
                    double hMidC = Double.POSITIVE_INFINITY;
                    if (cdirSpill >= 0 && cdirSpill <= 7) {
                        int[] nbC = MacroErosion.NB8[cdirSpill];
                        double nblC = Math.sqrt(nbC[0] * nbC[0] + nbC[1] * nbC[1]);
                        double uxC = nbC[0] / nblC, uzC = nbC[1] / nblC;
                        hMidC = dirSurf(state, snap(x + uxC * 64.0), snap(z + uzC * 64.0));
                        if (hMidC <= lvMin + Math.min(11.5, cutMax * 0.80)) {
                            double hFarC = dirSurf(state, snap(x + uxC * 112.0), snap(z + uzC * 112.0));
                            if (hFarC < h - 1.50) {
                                cdirDownOk = true;
                            }
                        }
                    }
                    if (!cdirDownOk) {
                        double bestScore = Double.POSITIVE_INFINITY;
                        double bestFar = Double.POSITIVE_INFINITY;
                        double bestRim = Double.POSITIVE_INFINITY;
                        double bestUx = 0.0, bestUz = 0.0;
                        // 溢流鞍部探测严格守住 <= 11.5m 不穿山梁红线，且在 48/96/160m 三圈寻最低天然溢流垭口，避免 cdir 强推溪流爬山壁
                        double rimLimSpill = lvMin + Math.min(11.5, cutMax * 0.80);
                        boolean hasPrevDir = step > 0 && (dx * dx + dz * dz) > 1e-6;
                        for (int pass = 0; pass < 2 && !hasSpillDir; pass++) {
                            for (int k = 0; k < 8; k++) {
                                int[] nb = MacroErosion.NB8[k];
                                double nbl = Math.sqrt(nb[0] * nb[0] + nb[1] * nb[1]);
                                double ux = nb[0] / nbl, uz = nb[1] / nbl;
                                boolean backDir = hasPrevDir && (ux * dx + uz * dz) < -0.35;
                                if ((pass == 0) == backDir) continue;
                                double h48 = dirSurf(state, snap(x + ux * 48.0), snap(z + uz * 48.0));
                                if (h48 > rimLimSpill) continue;
                                double h96 = dirSurf(state, snap(x + ux * 96.0), snap(z + uz * 96.0));
                                double rimH = Math.max(h48, h96);
                                if (rimH > rimLimSpill) continue;
                                double hFar = dirSurf(state, snap(x + ux * 160.0), snap(z + uz * 160.0));
                                double score = hFar + 0.50 * Math.max(0.0, rimH - h);
                                if (score < bestScore) {
                                    bestScore = score;
                                    bestFar = hFar;
                                    bestRim = rimH;
                                    bestUx = ux;
                                    bestUz = uz;
                                }
                            }
                            if (bestFar < h - 0.50
                                    || (mtnTrace && bestRim <= rimLimSpill && hMidC > bestRim + 4.0)) {
                                spillUx = bestUx;
                                spillUz = bestUz;
                                hasSpillDir = true;
                            }
                        }
                        if (mtnTrace && !hasSpillDir && hMidC > lvMin + 12.0) {
                            stuck = true;
                            break;
                        }
                    }
                }
            }
            // 方向用廉价面（见 dirSurf）：平原吸附 8m 格点；山地深切窄 V 谷改用 16m 对齐的 ±16m 对称中心差分，
            // 直接命中 Stage-2 16m FastScape 格网节点（消除 +24m 单侧差分横弹并使相邻步/相邻溪高效复用缓存）
            double px = mtnTrace ? snap16(x) : snap(x), pz = mtnTrace ? snap16(z) : snap(z);
            double gx, gz, gradSpan;
            if (mtnTrace) {
                gx = dirSurf(state, px + 16.0, pz) - dirSurf(state, px - 16.0, pz);
                gz = dirSurf(state, px, pz + 16.0) - dirSurf(state, px, pz - 16.0);
                gradSpan = 32.0;
            } else {
                double s0 = dirSurf(state, px, pz);
                gx = dirSurf(state, px + GRAD, pz) - s0;
                gz = dirSurf(state, px, pz + GRAD) - s0;
                gradSpan = GRAD;
            }
            double gl = Math.sqrt(gx * gx + gz * gz);
            double localSlope = gl / gradSpan;
            double nx, nz;
            if (gl < 1e-6) {
                if (yazooSteer && yazooFd != null) {
                    nx = yazooFd[0]; nz = yazooFd[1];
                } else if (aimTarget != null) {
                    double ax = aimTarget[0] - x, az = aimTarget[1] - z, da = Math.sqrt(ax * ax + az * az);
                    if (da < 1e-6) return null;
                    nx = ax / da; nz = az / da;
                } else {
                    // 平谷/缓坡基准面零局部梯度时，先试 48m 宽距中心差分，再顺粗格 D8 流向或保持惯性续追，避免误杀山间宽谷溪源
                    double gxw = dirSurf(state, px + 2.0 * GRAD, pz) - dirSurf(state, px - 2.0 * GRAD, pz);
                    double gzw = dirSurf(state, px, pz + 2.0 * GRAD) - dirSurf(state, px, pz - 2.0 * GRAD);
                    double glw = Math.sqrt(gxw * gxw + gzw * gzw);
                    if (glw >= 1e-6) {
                        nx = -gxw / glw; nz = -gzw / glw;
                    } else {
                        int cdirFlat = MacroHydro.cellDir(x, z);
                        if (cdirFlat >= 0 && cdirFlat <= 7) {
                            int[] ddF = MacroErosion.NB8[cdirFlat];
                            double dlF = Math.sqrt(ddF[0] * ddF[0] + ddF[1] * ddF[1]);
                            nx = ddF[0] / dlF; nz = ddF[1] / dlF;
                        } else if (step > 0 && (dx * dx + dz * dz) > 1e-6) {
                            nx = dx; nz = dz;
                        } else {
                            return null;
                        }
                    }
                }
            } else {
                nx = -gx / gl; nz = -gz / gl;
            }
            // 0080m 平地按粗格流向走：细坡度弱时溪在微洼里打转被丢弃，平原上就没有溪（用户"大多数地方没有河"）。
            // 坡度越缓越偏向本格粗格流向（D8 方向），一路走到河/海；越过的小隆起由 MAX_CUT 兜住
            int cdir = MacroHydro.cellDir(x, z);
            boolean spillSteered = false;
            if (mtnTrace && spillFrom >= 0 && aimTarget == null) {
                double[] cg = cellMemo(state).cg5;
                if (MacroHydro.channelGeomInto(x, z, cg) && cg[4] < 0.5 && !Double.isNaN(cg[2]) && cg[2] <= lvMin + JOIN_RISE && cg[0] > cg[1] + 2.0) {
                    double da = MacroHydro.channelDist(x + 6, z), db = MacroHydro.channelDist(x - 6, z);
                    double dc = MacroHydro.channelDist(x, z + 6), dd = MacroHydro.channelDist(x, z - 6);
                    if (!Double.isNaN(da) && !Double.isNaN(db) && !Double.isNaN(dc) && !Double.isNaN(dd)) {
                        double inX = -(da - db), inZ = -(dc - dd), inL = Math.sqrt(inX * inX + inZ * inZ);
                        if (inL > 1e-4) {
                            inX /= inL; inZ /= inL;
                            double tx = inZ, tz = -inX;
                            double l1 = MacroHydro.channelLevel(x + 12 * tx, z + 12 * tz), l2 = MacroHydro.channelLevel(x - 12 * tx, z - 12 * tz);
                            if (!Double.isNaN(l1) && !Double.isNaN(l2) && Math.abs(l1 - l2) > 1e-3) {
                                if (l1 > l2) { tx = -tx; tz = -tz; }
                                double sx = 0.75 * inX + 0.50 * tx, sz = 0.75 * inZ + 0.50 * tz;
                                double sl = Math.sqrt(sx * sx + sz * sz);
                                if (sl > 1e-6) { nx = sx / sl; nz = sz / sl; spillSteered = true; }
                            } else {
                                nx = inX; nz = inZ; spillSteered = true;
                            }
                        }
                    }
                }
            }
            if (!spillSteered && spillFrom >= 0 && hasSpillDir && aimTarget == null) {
                nx = spillUx;
                nz = spillUz;
                spillSteered = true;
            }
            if (!spillSteered && cdir >= 0 && cdir <= 7) {
                int[] dd = MacroErosion.NB8[cdir];
                double dl = Math.sqrt(dd[0] * dd[0] + dd[1] * dd[1]);
                double wc = spillFrom >= 0 ? 1.0 : 1.0 / (1.0 + localSlope / FLAT_SLOPE);
                if (spillFrom < 0 && mtnTrace && localSlope > 0.04) {
                    // 深切 V 谷中粗格 D8 方向常斜穿峡谷陡壁，随局地细坡度平滑收弱横向拉扯，贴真实谷底顺坡下行
                    wc *= 1.0 - 0.85 * sstep01((localSlope - 0.04) / 0.14);
                }
                if (spillFrom < 0 && foldW > 0.20) {
                    wc *= 1.0 - 0.65 * sstep01((foldW - 0.20) / 0.45);
                }
                nx = (1 - wc) * nx + wc * dd[0] / dl;
                nz = (1 - wc) * nz + wc * dd[1] / dl;
                double l = Math.sqrt(nx * nx + nz * nz);
                if (l < 1e-6) return null;
                nx /= l; nz /= l;
            } else if (!spillSteered && cdir < 0) {
                // 临海粗格陆角（格心入海致 D8 cdir == -1，但格角仍在岸上 100–300m）：顺解析宏观地形下坡梯度入海，杜绝溢流期在岸角打转折返
                double mgx = com.wegener.terrain.macro.MacroTerrain.height(x + 48.0, z)
                           - com.wegener.terrain.macro.MacroTerrain.height(x - 48.0, z);
                double mgz = com.wegener.terrain.macro.MacroTerrain.height(x, z + 48.0)
                           - com.wegener.terrain.macro.MacroTerrain.height(x, z - 48.0);
                double mgl = Math.sqrt(mgx * mgx + mgz * mgz);
                if (mgl > 1e-4) {
                    double wc = spillFrom >= 0 ? 1.0 : 1.0 / (1.0 + localSlope / FLAT_SLOPE);
                    nx = (1 - wc) * nx + wc * (-mgx / mgl);
                    nz = (1 - wc) * nz + wc * (-mgz / mgl);
                    double l = Math.sqrt(nx * nx + nz * nz);
                    if (l < 1e-6) return null;
                    nx /= l; nz /= l;
                }
            }
            if (aimTarget != null) {
                double ax = aimTarget[0] - x, az = aimTarget[1] - z, da = Math.sqrt(ax * ax + az * az);
                double aimRad = mtnTrace ? 420.0 : 260.0;
                // Wave 4D 防倒钩逆汇：一旦小溪已进入受水河谷且越过锚点下游侧、或吸向固定锚点将逆着主河切向 fd（>90° 倒钩）
                // 或爬向更高水位点，立即解除静态定点磁吸，交由下方 in + fd 顺流锐角汇入
                double vnAim = MacroHydro.valleyNorm(x, z);
                if (vnAim < 0.90) {
                    double[] fdAim = MacroHydro.channelFlowDir(x, z);
                    if (fdAim != null) {
                        double alongFromAim = (x - aimTarget[0]) * fdAim[0] + (z - aimTarget[1]) * fdAim[1];
                        double aimDotFlow = da > 1e-6 ? ((ax / da) * fdAim[0] + (az / da) * fdAim[1]) : -1.0;
                        if (alongFromAim > -12.0 || aimDotFlow < 0.05) {
                            aimTarget = null;
                        }
                    }
                }
                if (aimTarget != null && da > 1e-6 && da <= aimRad) {
                    double aimW = da <= 75.0 ? 0.82 : (mtnTrace && da > 180.0 ? 0.38 : 0.60);
                    nx = (1.0 - aimW) * nx + aimW * (ax / da);
                    nz = (1.0 - aimW) * nz + aimW * (az / da);
                    double l = Math.sqrt(nx * nx + nz * nz);
                    if (l > 1e-6) { nx /= l; nz /= l; }
                }
            }
            // 0107 斜向汇入：大河谷底（谷归一距离 <0.8）里偏向河的下游方向（最多 45°）——用户"小溪经常垂直于河流"：谷坡最陡方向垂直于河，
            // 真实支流多以 40–70° 锐角朝下游汇入（宽谷里先在泛滥平原上顺河走一段）；源头指向汇入支流与河口区禁用以免强推入河口
            if (aimTarget == null) {
                double vn = MacroHydro.valleyNorm(x, z);
                if (vn < 0.8 && !MacroHydro.isInSeaMouthZone(x, z, 280.0)) {
                    double wb = sstep01((0.8 - vn) / 0.5);
                    double[] fd = wb > 1e-4 ? MacroHydro.channelFlowDir(x, z) : null;
                    if (fd != null) {
                        nx += wb * fd[0]; nz += wb * fd[1];
                        double l = Math.sqrt(nx * nx + nz * nz);
                        if (l > 1e-6) { nx /= l; nz /= l; }
                    }
                    double da = MacroHydro.channelDist(x + 3, z), db = MacroHydro.channelDist(x - 3, z);
                    double dc = MacroHydro.channelDist(x, z + 3), dd = MacroHydro.channelDist(x, z - 3);
                    if (!Double.isNaN(da) && !Double.isNaN(db) && !Double.isNaN(dc) && !Double.isNaN(dd)) {
                        double inX = -(da - db), inZ = -(dc - dd), inL = Math.sqrt(inX * inX + inZ * inZ);
                        if (fd == null) {
                            double tx = -(dc - dd), tz = da - db, tl = Math.sqrt(tx * tx + tz * tz);
                            if (tl > 1e-6) {
                                tx /= tl; tz /= tl;
                                double l1 = MacroHydro.channelLevel(x + 12 * tx, z + 12 * tz), l2 = MacroHydro.channelLevel(x - 12 * tx, z - 12 * tz);
                                if (!Double.isNaN(l1) && !Double.isNaN(l2) && Math.abs(l1 - l2) > 1e-3) {
                                    if (l1 > l2) { tx = -tx; tz = -tz; }   // 指向水位低的一侧（下游）
                                    nx += wb * tx; nz += wb * tz;
                                    double l = Math.sqrt(nx * nx + nz * nz);
                                    if (l > 1e-6) { nx /= l; nz /= l; }
                                }
                            }
                        }
                        if (mtnTrace && inL > 1e-6) {
                            inX /= inL; inZ /= inL;
                            if (nx * inX + nz * inZ < 0.35) {
                                double[] cg = cellMemo(state).cg5;
                                if (MacroHydro.channelGeomInto(x, z, cg) && cg[4] < 0.5 && !Double.isNaN(cg[2]) && cg[2] <= lvMin + JOIN_RISE) {
                                    nx += 0.65 * wb * inX;
                                    nz += 0.65 * wb * inZ;
                                    double l = Math.sqrt(nx * nx + nz * nz);
                                    if (l > 1e-6) { nx /= l; nz /= l; }
                                }
                            }
                        }
                    }
                }
            }
            if (yazooSteer && yazooFd != null) {
                double yx = yazooFd[0], yz = yazooFd[1];
                double da = MacroHydro.channelDist(x + 3, z), db = MacroHydro.channelDist(x - 3, z);
                double dc = MacroHydro.channelDist(x, z + 3), dd = MacroHydro.channelDist(x, z - 3);
                if (!Double.isNaN(da) && !Double.isNaN(db) && !Double.isNaN(dc) && !Double.isNaN(dd)) {
                    double outX = da - db, outZ = dc - dd, outL = Math.sqrt(outX * outX + outZ * outZ);
                    double[] cgY = cellMemo(state).cg5;
                    double curDist = MacroHydro.channelGeomInto(x, z, cgY) ? (cgY[0] - cgY[1]) : 12.0;
                    if (outL > 1e-4 && curDist < 10.0) {
                        double push = 0.45 * (1.0 - Math.max(0.0, curDist) / 10.0);
                        yx += push * (outX / outL);
                        yz += push * (outZ / outL);
                    }
                }
                double yl = Math.sqrt(yx * yx + yz * yz);
                if (yl > 1e-6) { nx = yx / yl; nz = yz / yl; }
            }
            if (step > 0) {                                   // 惯性：溪不急转；陡峭窄 V 谷弯道略降惯性避免冲上对岸谷壁
                double inert = (mtnTrace && localSlope > 0.14) ? 0.32 : 0.50;
                nx = (1.0 - inert) * nx + inert * dx;
                nz = (1.0 - inert) * nz + inert * dz;
                double l = Math.sqrt(nx * nx + nz * nz);
                if (l < 1e-6) return null;
                nx /= l; nz /= l;
            }
            // 轻微摆动（±~15°），沿程连续
            double ang = 0.26 * (2 * valueNoise(state.seed, x, z, tag) - 1);
            double ca = Math.cos(ang), sa = Math.sin(ang);
            double rx = nx * ca - nz * sa, rz = nx * sa + nz * ca;
            dx = rx; dz = rz;
            double st = (((mtnTrace ? localSlope : (gl / (2 * GRAD))) > 0.15) && !yazooSteer) ? STEP * 0.5 : STEP;   // 陡坡减半步长（不越过窄谷底）
            double nextX = x + rx * st, nextZ = z + rz * st;
            if (bound5x5 && (nextX < minSafeX || nextX > maxSafeX || nextZ < minSafeZ || nextZ > maxSafeZ)) {
                break;
            }
            if (yazooSteer) {
                double rdx0 = nextX - xs[0], rdz0 = nextZ - zs[0];
                if (rdx0 * rdx0 + rdz0 * rdz0 > maxDist * maxDist) break;
            }
            x = nextX;
            z = nextZ;
            distTraveled += st;
            if (head == null && aimTarget == null && (step & 3) == 0
                    && com.wegener.terrain.macro.MacroTerrain.hasActiveVolcanoConeWithinQ(x, z, 0.35)) {
                return null;
            }
            double hn = dirSurf(state, x, z);
            // 入海按河槽面判：A3 从不刻到海平面以下，陆海由它定；廉价面按"全干满刻深"算，内陆近河处会低于海平面，
            // 首版拿它判海 → 溪在陆地中间"入海"收尾，成一截截孤立短线（0080j 水文图实证）。
            // Montgomery–Dietrich 物理最小集水冲刷长度 L_min(R_eff, slope)：多雨陡岸短谷即可成谷入海，干缓岸需更长集水距离；彻底废除随机掷骰子 keepProb。
            double coastSlopeBoost = 0.85 + 0.65 * sstep01((hs[0] - SEA - 8.0) / 36.0);
            double coastRunoffBoost = Math.pow(Math.max(0.15, Math.min(3.0, effP)), 0.35);
            double seaMinDist = Math.max(168.0, Math.min(432.0, 260.0 / (coastRunoffBoost * coastSlopeBoost)));
            boolean seaLenOk = distTraveled >= seaMinDist;
            // 统一活动退蚀海崖入海口径（与 MacroHydro 共享海崖退蚀线与 seaCliffWaterfallGate）：
            // 高海蚀崖（>=70.5 且低流量）在退蚀崖壁处收口成内嵌海崖瀑布；低矮海蚀崖（<70.5）或大流量则在退蚀岸线处平滑下切至海面，杜绝海中悬空水渠
            if (aimTarget == null && hn < 112.0
                    && CoastalDynamics.seaCliffRetreatInto(x, z, cr5)
                    && cr5[0] >= 0.35 && cr5[1] <= 2.0
                    && com.wegener.hydro.MacroHydro.isOpenOceanAt(x + 80.0 * cr5[3], z + 80.0 * cr5[4])) {
                double pxPrev = xs[Math.max(0, n - 1)], pzPrev = zs[Math.max(0, n - 1)];
                double mpx = 0.5 * (pxPrev + x), mpz = 0.5 * (pzPrev + z);
                double jlPre = step > 0 ? joinLevel(mpx, mpz) : Double.NaN;
                if (!Double.isNaN(jlPre)) {
                    double[] e = toChannel(mpx, mpz, dx, dz);
                    double jx = e != null ? e[0] : mpx, jz = e != null ? e[1] : mpz;
                    double jlPreActual = resolveLandingJoinLevel(jx, jz, jlPre);
                    boolean flatPre = !Double.isNaN(actualLakeWaterLevel(jx, jz))
                        || !Double.isNaN(GreatMarshes.rawWaterLevel(jx, jz));
                    double bfPre = Math.min(MacroHydro.finalHeightProbe(mpx, mpz), MacroHydro.finalHeightProbe(pxPrev, pzPrev));
                    double floorPre = Math.min(lvMin, Math.min(yazooMinBase, bfPre) - INSET);
                    double tolPre = flatPre ? JOIN_RISE : 0.75;
                    if (jlPreActual > floorPre + tolPre) return null;
                    if (!mtnTrace && MacroHydro.isInSeaMouthZone(jx, jz, 220.0)) return null;
                    join = jlPreActual;
                    if (n < xs.length) {
                        xs[n] = mpx; zs[n] = mpz;
                        hs[n] = Math.max(jlPreActual + INSET, dirSurf(state, mpx, mpz));
                        n++;
                    }
                    if (e != null && n < xs.length) { xs[n] = e[0]; zs[n] = e[1]; hs[n] = jlPreActual + INSET; n++; }
                    break;
                }
                if (head == null && !seaLenOk) return null;
                if (head == null && !mtnTrace && !com.wegener.hydro.MacroHydro.inlandSea(x, z)
                        && com.wegener.hydro.MacroHydro.riverEdgeDistance(x, z) <= 260.0) {
                    return null;
                }
                double[] crPrev = cellMemo(state).cr5Prev;
                double dEffPrev = CoastalDynamics.seaCliffRetreatInto(pxPrev, pzPrev, crPrev)
                    ? crPrev[1] : Math.max(8.0, cr5[1] + hypotFast(x - pxPrev, z - pzPrev));
                double tLip = dEffPrev > 4.0
                    ? Math.max(0.0, Math.min(1.0, (dEffPrev - 4.0) / Math.max(1e-3, dEffPrev - cr5[1])))
                    : 0.0;
                double lipX = pxPrev + (x - pxPrev) * tLip;
                double lipZ = pzPrev + (z - pzPrev) * tLip;
                double dLip = CoastalDynamics.seaCliffRetreatInto(lipX, lipZ, crPrev) ? crPrev[1] : 4.0;
                double hTop = Math.min(lvMin + INSET, Math.min(hs[Math.max(0, n - 1)], dirSurf(state, lipX, lipZ)));
                double qEst = com.wegener.hydro.Discharge.fromLength(Math.max(48.0, distTraveled), effP);
                double wfGate = CoastalDynamics.seaCliffWaterfallGate(cr5[0], hTop, qEst);
                double seaNx = cr5[3], seaNz = cr5[4];
                double cux = rx, cuz = rz;
                double dotSea = cux * seaNx + cuz * seaNz;
                if (dotSea < 0.55) {
                    cux = 0.45 * cux + 0.85 * seaNx;
                    cuz = 0.45 * cuz + 0.85 * seaNz;
                    double cl = hypotFast(cux, cuz);
                    if (cl > 1e-6) { cux /= cl; cuz /= cl; } else { cux = seaNx; cuz = seaNz; }
                    dotSea = Math.max(0.55, cux * seaNx + cuz * seaNz);
                }
                double stepRun = Math.max(6.0, Math.min(18.0, (Math.max(2.0, dLip) + 2.0) / dotSea));
                if ((lipX - pxPrev) * (lipX - pxPrev) + (lipZ - pzPrev) * (lipZ - pzPrev) >= 9.0 && n + 5 < xs.length) {
                    xs[n] = lipX; zs[n] = lipZ; hs[n] = hTop; n++;
                }
                boolean highCliffWf = wfGate >= 0.35 && hTop >= SEA + 7.5;
                int cliffSteps = highCliffWf ? 4 : 3;
                double hDropStart = highCliffWf ? hTop : Math.min(hTop, SEA + 4.5);
                for (int ks = 1; ks <= cliffSteps && n < xs.length; ks++) {
                    double u = ks / (double) cliffSteps;
                    double dropS = highCliffWf ? (u * u * (3.0 - 2.0 * u)) : u;
                    xs[n] = lipX + cux * stepRun * u;
                    zs[n] = lipZ + cuz * stepRun * u;
                    hs[n] = hDropStart + (SEA + INSET - hDropStart) * dropS;
                    n++;
                }
                join = SEA;
                break;
            }
            boolean seaLowSurf = hn < SEA + 28.0 && dirSurf(state, snap(x), snap(z)) < SEA - 1.0;
            boolean seaLowMacro = !seaLowSurf && hn < SEA + 20.0
                && com.wegener.terrain.macro.MacroTerrain.height(x, z) < SEA - 1.0;
            boolean seaHit = seaLowSurf || (seaLowMacro && seaLenOk);
            if (seaHit) {   // 入海：够长才留（近岸短溪不要，免得又成梳状）
                double pxPrev = xs[Math.max(0, n - 1)], pzPrev = zs[Math.max(0, n - 1)];
                double mpx = 0.5 * (pxPrev + x), mpz = 0.5 * (pzPrev + z);
                double jlPre = step > 0 ? joinLevel(mpx, mpz) : Double.NaN;
                if (!Double.isNaN(jlPre)) {
                    double[] e = toChannel(mpx, mpz, dx, dz);
                    double jx = e != null ? e[0] : mpx, jz = e != null ? e[1] : mpz;
                    double jlPreActual = resolveLandingJoinLevel(jx, jz, jlPre);
                    boolean flatPre = !Double.isNaN(actualLakeWaterLevel(jx, jz))
                        || !Double.isNaN(GreatMarshes.rawWaterLevel(jx, jz));
                    double bfPre = Math.min(MacroHydro.finalHeightProbe(mpx, mpz), MacroHydro.finalHeightProbe(pxPrev, pzPrev));
                    double floorPre = Math.min(lvMin, Math.min(yazooMinBase, bfPre) - INSET);
                    double tolPre = flatPre ? (aimTarget != null ? 2.0 : JOIN_RISE) : (aimTarget != null ? 1.5 : 0.75);
                    if (jlPreActual > floorPre + tolPre) return null;
                    if (!mtnTrace && aimTarget == null && MacroHydro.isInSeaMouthZone(jx, jz, 220.0)) {
                        return null;
                    }
                    join = jlPreActual;
                    if (n < xs.length) {
                        xs[n] = mpx; zs[n] = mpz;
                        hs[n] = Math.max(jlPreActual + INSET, dirSurf(state, mpx, mpz));
                        n++;
                    }
                    if (e != null) {
                        if (hypotFast(e[0] - mpx, e[1] - mpz) > 20.0 && n + 1 < xs.length) {
                            double mmx = 0.5 * (mpx + e[0]), mmz = 0.5 * (mpz + e[1]);
                            xs[n] = mmx; zs[n] = mmz; hs[n] = Math.max(jlPreActual + INSET, dirSurf(state, mmx, mmz)); n++;
                        }
                        if (n < xs.length) { xs[n] = e[0]; zs[n] = e[1]; hs[n] = jlPreActual + INSET; n++; }
                    }
                    break;
                }
                double jlEndPre = step > 0 ? joinLevel(x, z) : Double.NaN;
                if (!Double.isNaN(jlEndPre)) {
                    double[] e = toChannel(x, z, dx, dz);
                    double jx = e != null ? e[0] : x, jz = e != null ? e[1] : z;
                    double jlEndActual = resolveLandingJoinLevel(jx, jz, jlEndPre);
                    boolean flatEnd = !Double.isNaN(actualLakeWaterLevel(jx, jz))
                        || !Double.isNaN(GreatMarshes.rawWaterLevel(jx, jz));
                    double bfEnd = Math.min(MacroHydro.finalHeightProbe(x, z), MacroHydro.finalHeightProbe(pxPrev, pzPrev));
                    double floorEnd = Math.min(lvMin, Math.min(yazooMinBase, bfEnd) - INSET);
                    double tolEnd = flatEnd ? (aimTarget != null ? 2.0 : JOIN_RISE) : (aimTarget != null ? 1.5 : 0.75);
                    if (jlEndActual > floorEnd + tolEnd) return null;
                    if (!mtnTrace && aimTarget == null && MacroHydro.isInSeaMouthZone(jx, jz, 220.0)) {
                        return null;
                    }
                    join = jlEndActual;
                    if (n < xs.length) {
                        xs[n] = x; zs[n] = z;
                        hs[n] = Math.max(jlEndActual + INSET, dirSurf(state, x, z));
                        n++;
                    }
                    if (e != null) {
                        if (hypotFast(e[0] - x, e[1] - z) > 20.0 && n + 1 < xs.length) {
                            double mmx = 0.5 * (x + e[0]), mmz = 0.5 * (z + e[1]);
                            xs[n] = mmx; zs[n] = mmz; hs[n] = Math.max(jlEndActual + INSET, dirSurf(state, mmx, mmz)); n++;
                        }
                        if (n < xs.length) { xs[n] = e[0]; zs[n] = e[1]; hs[n] = jlEndActual + INSET; n++; }
                    }
                    break;
                }
                if (head == null && !seaLenOk) {
                    return null;
                }
                if (!com.wegener.hydro.MacroHydro.isOpenOceanAt(x, z)) {
                    double[] eqChk = new double[1];
                    int bKindPre = com.wegener.hydro.MacroHydro.inlandBasinInfoForBed(x, z,
                        Math.min(SEA - 0.5, com.wegener.terrain.macro.MacroTerrain.height(x, z)), eqChk);
                    if (bKindPre == com.wegener.hydro.MacroHydro.INLAND_DRY_DEPRESSION) return null;
                }
                // 仅在干流河口物理影响带（<= 260m）内禁止平行直排入海（应汇入主河口），其余海岸完全由物理集水冲刷长度 seaMinDist 与地形汇流自然裁决，无随机删溪
                if (head == null && !mtnTrace && !com.wegener.hydro.MacroHydro.inlandSea(x, z)
                        && com.wegener.hydro.MacroHydro.riverEdgeDistance(x, z) <= 260.0) {
                    return null;
                }
                // 在陡/缓海岸跨步中点加密一个节点，防止 24 格跨步把崖顶高水位直接悬吊拉长到海水上方
                double px0 = xs[n - 1], pz0 = zs[n - 1];
                double dpx0 = x - px0, dpz0 = z - pz0;
                double qEstSea = com.wegener.hydro.Discharge.fromLength(Math.max(48.0, distTraveled), effP);
                double cliWRaw = n > 0 && hs[n - 1] >= SEA + 6.0
                    ? com.wegener.erosion.CoastalDynamics.seaCliffMouthWeight(x, z, rx, rz) : 0.0;
                double cliW = n > 0
                    ? com.wegener.erosion.CoastalDynamics.seaCliffWaterfallGate(cliWRaw, hs[n - 1], qEstSea) : 0.0;
                if (cliW >= 0.35 && hs[n - 1] >= SEA + 7.5) {
                    // 海蚀崖入海口：不向外延伸 96 格平缓沙嘴坡道，直接在崖边 12–16 格陡降成瀑布跌入大海
                    double hTop = hs[n - 1];
                    double dirLen = hypotFast(dpx0, dpz0);
                    double stepRun = Math.max(12.0, Math.min(20.0, dirLen));
                    double cux = dirLen > 1e-6 ? dpx0 / dirLen : rx;
                    double cuz = dirLen > 1e-6 ? dpz0 / dirLen : rz;
                    final int cliffSteps = 4;
                    for (int ks = 1; ks <= cliffSteps; ks++) {
                        double u = ks / (double) cliffSteps;
                        double dropS = u * u * (3.0 - 2.0 * u);
                        xs[n] = px0 + cux * stepRun * u;
                        zs[n] = pz0 + cuz * stepRun * u;
                        hs[n] = hTop + (SEA + INSET - hTop) * dropS;
                        n++;
                    }
                    join = SEA;
                    break;
                }
                if (dpx0 * dpx0 + dpz0 * dpz0 >= 14.0 * 14.0) {
                    double mx = 0.5 * (px0 + x), mz = 0.5 * (pz0 + z);
                    xs[n] = mx; zs[n] = mz; hs[n] = dirSurf(state, mx, mz); n++;
                }
                // 0112 沿惯性 + 宏观下坡梯度穿过滨海沙嘴直至 <60.2 真海（最多 24×4=96 格，每 12 格落一中间点）
                boolean openOceanMarch = com.wegener.hydro.MacroHydro.isOpenOceanAt(x, z);
                double marchFloor = SEA;
                if (!openOceanMarch) {
                    double[] eqB = new double[1];
                    int bKind = com.wegener.hydro.MacroHydro.inlandBasinInfoForBed(x, z, com.wegener.terrain.macro.MacroTerrain.height(x, z), eqB);
                    if (bKind == com.wegener.hydro.MacroHydro.INLAND_SUB_SEA_LAKE && Double.isFinite(eqB[0])) {
                        marchFloor = eqB[0];
                    }
                }
                double hx = rx, hz = rz;
                double seaMinX = (cx - 2) * CELL + MARGIN + 18.0, seaMaxX = (cx + 3) * CELL - MARGIN - 18.0;
                double seaMinZ = (cz - 2) * CELL + MARGIN + 18.0, seaMaxZ = (cz + 3) * CELL - MARGIN - 18.0;
                boolean joinedRiverInMarch = false;
                boolean hitBound = false;
                double seaMarchCap = maxDist + 32.0;
                for (int k = 0; k < 24 && (!(mtnTrace || longReach) || distTraveled + (k + 1) * 4.0 <= seaMarchCap) && (com.wegener.terrain.macro.MacroTerrain.height(x, z) >= marchFloor - 2.8 || dirSurf(state, snap(x), snap(z)) >= marchFloor - 1.4); k++) {
                    double gxH = com.wegener.terrain.macro.MacroTerrain.height(x + 12, z) - com.wegener.terrain.macro.MacroTerrain.height(x - 12, z);
                    double gzH = com.wegener.terrain.macro.MacroTerrain.height(x, z + 12) - com.wegener.terrain.macro.MacroTerrain.height(x, z - 12);
                    double glH = Math.sqrt(gxH * gxH + gzH * gzH);
                    if (glH > 1e-4) {
                        double sxH = 0.6 * hx - 0.4 * (gxH / glH);
                        double szH = 0.6 * hz - 0.4 * (gzH / glH);
                        double slH = Math.sqrt(sxH * sxH + szH * szH);
                        if (slH > 1e-6) { hx = sxH / slH; hz = szH / slH; }
                    }
                    double sxNext = x + hx * 4.0, szNext = z + hz * 4.0;
                    if (bound5x5 && (sxNext < seaMinX || sxNext > seaMaxX || szNext < seaMinZ || szNext > seaMaxZ)) {
                        hitBound = true;
                        break;
                    }
                    double jlMarch = joinLevel(sxNext, szNext);
                    if (!Double.isNaN(jlMarch)) {
                        double[] e = toChannel(sxNext, szNext, hx, hz);
                        double jx = e != null ? e[0] : sxNext, jz = e != null ? e[1] : szNext;
                        double jlMarchActual = resolveLandingJoinLevel(jx, jz, jlMarch);
                        boolean flatMarch = !Double.isNaN(actualLakeWaterLevel(jx, jz))
                            || !Double.isNaN(GreatMarshes.rawWaterLevel(jx, jz));
                        double bfMarch = Math.min(MacroHydro.finalHeightProbe(sxNext, szNext), MacroHydro.finalHeightProbe(x, z));
                        double floorMarch = Math.min(lvMin, Math.min(yazooMinBase, bfMarch) - INSET);
                        double tolMarch = flatMarch ? (aimTarget != null ? 2.0 : JOIN_RISE) : (aimTarget != null ? 1.5 : 0.75);
                        if (jlMarchActual > floorMarch + tolMarch) return null;
                        if (!mtnTrace && aimTarget == null && MacroHydro.isInSeaMouthZone(jx, jz, 220.0)) {
                            return null;
                        }
                        if (n < xs.length) {
                            xs[n] = sxNext; zs[n] = szNext;
                            hs[n] = Math.max(jlMarchActual + INSET, dirSurf(state, sxNext, szNext));
                            n++;
                        }
                        if (e != null) {
                            if (hypotFast(e[0] - sxNext, e[1] - szNext) > 20.0 && n + 1 < xs.length) {
                                double mmx = 0.5 * (sxNext + e[0]), mmz = 0.5 * (szNext + e[1]);
                                xs[n] = mmx; zs[n] = mmz; hs[n] = Math.max(jlMarchActual + INSET, dirSurf(state, mmx, mmz)); n++;
                            }
                            if (n < xs.length) { xs[n] = e[0]; zs[n] = e[1]; hs[n] = jlMarchActual + INSET; n++; }
                        }
                        join = jlMarchActual;
                        joinedRiverInMarch = true;
                        break;
                    }
                    x = sxNext;
                    z = szNext;
                    if ((k % 3) == 2) {
                        xs[n] = x; zs[n] = z; hs[n] = Math.max(marchFloor + INSET, dirSurf(state, x, z)); n++;
                    }
                }
                if (!joinedRiverInMarch) {
                    double endMacroH = com.wegener.terrain.macro.MacroTerrain.height(x, z);
                    if (endMacroH >= marchFloor - 0.5) {
                        return null;
                    }
                    if (!com.wegener.hydro.MacroHydro.isOpenOceanAt(x, z)) {
                        double[] eqB = new double[1];
                        int bKind = com.wegener.hydro.MacroHydro.inlandBasinInfoForBed(x, z, endMacroH, eqB);
                        if (bKind == com.wegener.hydro.MacroHydro.INLAND_DRY_DEPRESSION) {
                            return null;
                        }
                        if (bKind == com.wegener.hydro.MacroHydro.INLAND_SUB_SEA_LAKE && Double.isFinite(eqB[0])) {
                            double hEndProbe = MacroHydro.finalHeightProbe(x, z);
                            if (endMacroH >= eqB[0] - 0.25 || hEndProbe >= eqB[0] || AlluvialDeposit.deposit(x, z, hEndProbe) >= eqB[0]) {
                                return null;
                            }
                            xs[n] = x; zs[n] = z; hs[n] = eqB[0] + INSET; n++;
                            join = eqB[0];
                            break;
                        }
                    }
                    if (endMacroH >= SEA - 0.5) {
                        return null;
                    }
                    xs[n] = x; zs[n] = z; hs[n] = SEA + INSET; n++;
                    join = SEA;
                }
                break;
            }
            // 细地形的小隆起直接切过去（切深上限 MAX_CUT 兜住真山梁）
            h = hn;
            if (spillFrom >= 0 && spillCount < 2 && n - spillFrom >= 2 && h < spillH - 1.5) {
                spillFrom = -1;
                hasSpillDir = false;
            }
            lvMin = Math.min(lvMin, h - INSET);
            if (h - lvMin > cutMax) return null;              // 要切穿山梁
        }
        // 困在封闭小洼的溪不留（试过就地成塘：39% 的溪以塘收尾，图上成一截截孤立短线，像断头溪）——每条溪都汇入河/湖/海
        if (stuck || Double.isNaN(join)) return null;
        if (n - 1 < MIN_STEPS || (mtnTrace && aimTarget == null && distTraveled < MIN_STEPS * STEP * 0.75)) return null;
        // 0091 不往上汇：汇入的河/湖/海水位比本溪沿程溪床（廉价面 − INSET 的最低处）高出 JOIN_RISE 以上 → 舍弃。原按"沿程最低与汇入水位取大"
        // 把整条溪的水面抬到汇入水位，溪面高出两岸数格，游戏里垫岸成一道堤上的悬空河（用户种子 -2587622184788812479 (-4926,-11544)：
        // 溪床 139–145、汇入水位 147）；2115 汇入河湖海的小溪 35% 高出 &gt;2 格
        if (join > lvMin + (aimTarget != null ? 2.5 : JOIN_RISE)) return null;
        if (Double.isFinite(headCapLv)) {
            double endLv = into != null ? into.approxLevelAt(intoSeg, intoT) : join;
            if (endLv > headCapLv - 0.02 || join > headCapLv - 0.02) return null;
        }
        // 零 baseFinal 开销的追踪期净爬升早筛：防止上坡僵尸溪进入 out 后被后续正常支流并入而连坐失效
        int iSChk = head != null ? 1 : 0;
        int iEChk = (into == null && n >= 3) ? n - 2 : n - 1;
        if (iEChk > iSChk && hs[iEChk] > hs[iSChk] + 2.0) return null;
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
        double lakeR = (head != null && src != null && src.length >= 3 && Double.isFinite(src[2])) ? Math.max(0.0, src[2]) : 0.0;
        double evapLoss = lakeR > 0.0 ? Ponds.chainEvapLossFraction(src[0], src[1], lakeR) : 0.0;
        return new Creek(state, sx, sz, lv, join, into, intoSeg, intoT, head != null, evapLoss, headCapLv, lakeR);
    }

    static double dirSurf(double x, double z) {
        return dirSurf(STATE, x, z);
    }

    /** 追踪用的廉价面：河槽面 − A3 满刻深（按全干算，跳过 A3 的近水判断——它要在每个新地方算一批湿节点，
     *  是追踪成本的 ~70%，W5 实证）。它恒 ≤ 真实地面（侵蚀只垫高、A3 近水少刻），所以按它定的水位不会悬空；
     *  反过来的"刻太深"由 {@link Creek#eff} 按溪节点的真实地面限住。 */
    static double dirSurf(State st, double x, double z) {
        // 0091 用实际施加的 A3（含湿区屏蔽、离海渐隐）——原减满额刻深，河边（A3 不刻）的廉价面比实际地面低 8–10 格，溪"以为"一路下坡到河，实际要爬坡
        // 0132 按 0.25 格网记忆（slope / trace / eff 大量命中 8 格对齐格点）
        long kx = (long) Math.floor(x * 4.0), kz = (long) Math.floor(z * 4.0);
        long k = com.wegener.util.HashKeys.of(kx, kz);
        CellMemo m = cellMemo(st);
        int slot = (((int) kx) * 31 + (int) kz) & 255;
        if (m.dvValid[slot] && m.dk[slot] == k) return m.dv[slot];
        Double cached = st.dirs.get(k);
        double v;
        if (cached != null) {
            v = cached;
        } else {
            double sx = kx * 0.25, sz = kz * 0.25;
            double hm = MacroHydro.finalHeightProbe(sx, sz);
            v = MountainFastScape.applyCreekGuideBase(sx, sz, hm);
            if (st.dirs.size() > 48_000) st.dirs.clear();
            Double prev = st.dirs.putIfAbsent(k, v);
            if (prev != null) v = prev;
        }
        m.dk[slot] = k;
        m.dv[slot] = v;
        m.dvValid[slot] = true;
        return v;
    }

    static double snap(double v) { return Math.floor(v / 8 + 0.5) * 8; }
    static double snap16(double v) { return Math.floor(v * 0.0625 + 0.5) * 16.0; }

    /** 离 (x,z) MERGE_D 以内的先前溪线（本格先追出的 + 0126 8 邻域高优先级邻格的）上的最近点：{那条溪, {x, z, 廉价面水位, 段号, 段内参数}}，没有则 null。 */
    private static Object[] nearCreek(State st, List<Creek> cs, int cx, int cz, Creek[][] extCells,
                                      double x, double z, boolean sweepDownstream) {
        double[] best = {MERGE_D};
        Object[] r = null;
        for (int i = 0, n = cs.size(); i < n; i++) r = checkCreek(cs.get(i), x, z, best, r);
        int rk = rank(st, cx, cz);
        // 4-着色 rank 严格为 8 邻域（3×3）正常着色，避免 5×5 跨格马步产生 3 跳 6 格（3 km）级联触发远端 FastScape 宏瓦片
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx == 0 && dz == 0) || rank(st, cx + dx, cz + dz) <= rk) continue;
                int nx = cx + dx, nz = cz + dz;
                if (!canCellReach(st, nx, nz, x, z, MERGE_D - MARGIN)) continue;
                int idx = (dz + 2) * 5 + (dx + 2);
                Creek[] nb = extCells[idx];
                if (nb == null) {
                    nb = creeksOf(st, nx, nz);
                    extCells[idx] = nb;
                }
                for (Creek c : nb) r = checkCreek(c, x, z, best, r);
            }
        }
        if (sweepDownstream && r != null && best[0] > 1.0) {
            Creek target = (Creek) r[0];
            double[] p = (double[]) r[1];
            double remLead = Math.min(0.65 * best[0], 14.0);
            int seg = (int) p[3];
            double t = p[4];
            double cx0 = p[0], cz0 = p[1];
            while (remLead > 1e-6 && seg + 1 < target.xs.length) {
                double ex = target.xs[seg + 1] - cx0;
                double ez = target.zs[seg + 1] - cz0;
                double remSeg = hypotFast(ex, ez);
                double segLenTotal = hypotFast(target.xs[seg + 1] - target.xs[seg], target.zs[seg + 1] - target.zs[seg]);
                if (remSeg >= remLead && segLenTotal > 1e-9) {
                    t = Math.min(1.0, t + remLead / segLenTotal);
                    cx0 = target.xs[seg] + (target.xs[seg + 1] - target.xs[seg]) * t;
                    cz0 = target.zs[seg] + (target.zs[seg + 1] - target.zs[seg]) * t;
                    remLead = 0.0;
                } else {
                    remLead -= remSeg;
                    if (seg + 2 < target.xs.length) {
                        seg++;
                        t = 0.0;
                        cx0 = target.xs[seg];
                        cz0 = target.zs[seg];
                    } else {
                        t = 1.0;
                        cx0 = target.xs[seg + 1];
                        cz0 = target.zs[seg + 1];
                        break;
                    }
                }
            }
            p[0] = cx0;
            p[1] = cz0;
            p[2] = target.lv[seg] + (target.lv[Math.min(target.lv.length - 1, seg + 1)] - target.lv[seg]) * t;
            p[3] = seg;
            p[4] = t;
        }
        return r;
    }

    private static Object[] checkCreek(Creek c, double x, double z, double[] best, Object[] r) {
        if (x < c.minX - MERGE_D || x > c.maxX + MERGE_D || z < c.minZ - MERGE_D || z > c.maxZ + MERGE_D) return r;   // 0085 包围盒外扩
        for (int i = 0; i + 1 < c.xs.length; i++) {
            double ax = c.xs[i], az = c.zs[i], ex = c.xs[i + 1] - ax, ez = c.zs[i + 1] - az;
            double l2 = ex * ex + ez * ez;
            double t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
            double px = ax + ex * t, pz = az + ez * t;
            double dpx = px - x, dpz = pz - z, d2 = dpx * dpx + dpz * dpz;
            if (d2 < best[0] * best[0]) {
                best[0] = Math.sqrt(d2);
                r = new Object[]{c, new double[]{px, pz, c.lv[i] + (c.lv[i + 1] - c.lv[i]) * t, i, t}};
            }
        }
        return r;
    }

    /** 精确判别是否有非本湖合法出/入流的活溪段穿过或破堤侵占湖域（全半径覆盖；对已有合法出/入流的大池仅在直穿内盆时否决，外岸则由 Creeks.carve 护堤防破）。 */
    static boolean hasNonJoiningCreekCrossing(double[] q, double reach, double pondLevel) {
        State st = STATE;
        double cx = q[Ponds.I_X], cz = q[Ponds.I_Z], r = Math.max(3.0, q[Ponds.I_R]);
        boolean joinable = Ponds.canJoinPond(q);
        double pad = reach + W_MAX + 20.0;
        double bx0 = cx - pad, bx1 = cx + pad, bz0 = cz - pad, bz1 = cz + pad;
        double breachLim = 1.0 + (W_MAX + 18.0) / r;
        int c0x = Math.floorDiv((int) Math.floor(cx), CELL), c0z = Math.floorDiv((int) Math.floor(cz), CELL);
        double[] rp = new double[2];
        boolean hasLinked = false;
        boolean hasRimCross = false;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int gx = c0x + dx, gz = c0z + dz;
                if ((dx != 0 || dz != 0) && !canCellReachBox(st, gx, gz, bx0, bx1, bz0, bz1)) continue;
                for (Creek c : creeksOf(st, gx, gz)) {
                    if (c.maxX < bx0 || c.minX > bx1 || c.maxZ < bz0 || c.minZ > bz1) continue;
                    if (c.fromLake && Ponds.rawRho(q, c.xs[0], c.zs[0]) < 1.02) {
                        hasLinked = true;
                        continue;
                    }
                    int last = c.xs.length - 1;
                    if (c.into == null && Ponds.rawRho(q, c.xs[last], c.zs[last]) < 0.98) {
                        hasLinked = true;
                        continue;
                    }
                    double[] sx = c.sx, sz = c.sz, sp = c.sp;
                    for (int k = 0; k + 1 < sx.length; k++) {
                        double ax = sx[k], az = sz[k], bx = sx[k + 1], bz = sz[k + 1];
                        if (Math.max(ax, bx) < bx0 || Math.min(ax, bx) > bx1
                                || Math.max(az, bz) < bz0 || Math.min(az, bz) > bz1) continue;
                        double segL = hypotFast(bx - ax, bz - az);
                        int steps = Math.max(1, (int) Math.ceil(segL / 3.0));
                        for (int s = (k == 0 ? 0 : 1); s <= steps; s++) {
                            double t = s / (double) steps;
                            double px = ax + (bx - ax) * t;
                            double pz = az + (bz - az) * t;
                            double rho = Ponds.rawRho(q, px, pz);
                            if (rho > breachLim) continue;
                            if (rho < 0.92) return true;
                            double pp = sp[k] + (sp[k + 1] - sp[k]) * t;
                            double w = c.halfWidth(pp);
                            double tightLim = joinable ? (1.0 + (w + 0.5) / r) : (1.0 + (w + 2.5) / r);
                            if (rho < tightLim) {
                                if (!joinable) return true;
                                hasRimCross = true;
                            }
                            if (rho < 1.0 + (w + 18.0) / r) {
                                int rawSeg = Math.min(c.xs.length - 2, Math.max(0, (int) pp));
                                double rawT = Math.max(0.0, Math.min(1.0, pp - rawSeg));
                                if (c.levelAt(rawSeg, rawT) < pondLevel - 0.25) {
                                    Ponds.rimPointToward(q, 1.08, px, pz, rp);
                                    if (carve(rp[0], rp[1], MacroErosion.baseFinal(rp[0], rp[1])) < pondLevel + 0.15) {
                                        if (!joinable) return true;
                                        hasRimCross = true;
                                    }
                                    Ponds.rimPointToward(q, 1.25, px, pz, rp);
                                    if (carve(rp[0], rp[1], MacroErosion.baseFinal(rp[0], rp[1])) < pondLevel + 0.05) {
                                        if (!joinable) return true;
                                        hasRimCross = true;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return hasRimCross && !(joinable && hasLinked);
    }

    /** 最近 STUCK_N 步净位移过短（常规平地按 STUCK_NET*STEP；山地按 STUCK_NET/STUCK_N 实际路径比例以兼容陡坡半步长）：困在封闭小洼里打转。 */
    private static boolean stuck(double[] xs, double[] zs, int n, boolean mtnTrace) {
        if (n <= STUCK_N) return false;
        double ndx = xs[n - 1] - xs[n - 1 - STUCK_N], ndz = zs[n - 1] - zs[n - 1 - STUCK_N];
        double net = Math.sqrt(ndx * ndx + ndz * ndz);
        if (!mtnTrace) return net < STUCK_NET * STEP;
        double path = 0.0;
        for (int i = n - STUCK_N; i < n; i++) {
            double pdx = xs[i] - xs[i - 1], pdz = zs[i] - zs[i - 1];
            path += Math.sqrt(pdx * pdx + pdz * pdz);
        }
        return net < (STUCK_NET / STUCK_N) * path;
    }

    /** 仅在湖盆实际含水（Stage-1 冲积基底 < 湖水位，非露出水面的入湖三角洲干翅，且零 Stage-2 solveTile 开销）时返回湖水位，否则 NaN。 */
    private static double actualLakeWaterLevel(double x, double z) {
        double lk = MacroHydro.lakeWaterLevel(x, z);
        if (Double.isNaN(lk)) return Double.NaN;
        double lkEff = lk > 445.0 ? MacroErosion.softTopCap(lk) : lk;
        double hProbe = MacroHydro.finalHeightProbe(x, z);
        if (hProbe >= lkEff) return Double.NaN;
        return AlluvialDeposit.deposit(x, z, hProbe) < lkEff ? lk : Double.NaN;
    }

    /** 0080o 从 (x,z) 沿纯湿河向内梯度与宿主河道下游切向的混合向量延入真实湿河槽并校核落水；在实湿湖/泽或已深入主槽 → null。 */
    private static double[] toChannel(double x, double z, double dx, double dz) {
        if (!Double.isNaN(actualLakeWaterLevel(x, z))) return null;
        if (!Double.isNaN(GreatMarshes.rawWaterLevel(x, z))) return null;
        double[] cg = new double[5];
        boolean hasCg = MacroHydro.channelGeomInto(x, z, cg) && cg[4] < 0.5 && Double.isFinite(cg[2]);
        if (!Double.isNaN(MacroHydro.channelJoinLevel(x, z, 0.0))) {
            if (!hasCg || cg[0] <= Math.max(0.5, cg[1] - 1.5) || cg[0] > cg[1] + 2.0) return null;
        }
        double edgeD = MacroHydro.nearestRiverEdgeWithin(x, z, STEP * 1.5 + 16.0, true);
        if (!Double.isFinite(edgeD)) {
            double dRaw = MacroHydro.channelDist(x, z);
            if (Double.isNaN(dRaw) || dRaw < 0.5) return null;
            edgeD = dRaw;
        }
        double epx = MacroHydro.nearestRiverEdgeWithin(x + 2.0, z, STEP * 1.5 + 24.0, true);
        double emx = MacroHydro.nearestRiverEdgeWithin(x - 2.0, z, STEP * 1.5 + 24.0, true);
        double epz = MacroHydro.nearestRiverEdgeWithin(x, z + 2.0, STEP * 1.5 + 24.0, true);
        double emz = MacroHydro.nearestRiverEdgeWithin(x, z - 2.0, STEP * 1.5 + 24.0, true);
        double inX = 0.0, inZ = 0.0;
        boolean hasGrad = false;
        if (Double.isFinite(epx) && Double.isFinite(emx) && Double.isFinite(epz) && Double.isFinite(emz)) {
            double gx = epx - emx, gz = epz - emz;
            double gl = Math.sqrt(gx * gx + gz * gz);
            if (gl > 1e-4) {
                inX = -gx / gl;
                inZ = -gz / gl;
                hasGrad = true;
            }
        }
        if (!hasGrad) {
            double dpx = MacroHydro.channelDist(x + 2.0, z);
            double dmx = MacroHydro.channelDist(x - 2.0, z);
            double dpz = MacroHydro.channelDist(x, z + 2.0);
            double dmz = MacroHydro.channelDist(x, z - 2.0);
            if (!Double.isNaN(dpx) && !Double.isNaN(dmx) && !Double.isNaN(dpz) && !Double.isNaN(dmz)) {
                double gx = dpx - dmx, gz = dpz - dmz;
                double gl = Math.sqrt(gx * gx + gz * gz);
                if (gl > 1e-4) {
                    inX = -gx / gl;
                    inZ = -gz / gl;
                    hasGrad = true;
                }
            }
        }
        if (!hasGrad) {
            double dl = Math.sqrt(dx * dx + dz * dz);
            if (dl <= 1e-6) return null;
            inX = dx / dl;
            inZ = dz / dl;
        }
        double wRiver = hasCg ? Math.max(1.5, cg[1]) : 4.0;
        double targetIn = edgeD + Math.min(Math.max(2.0, 0.45 * wRiver), 4.5);
        double ux = inX, uz = inZ;
        double[] fd = MacroHydro.channelFlowDir(x, z);
        if (fd != null) {
            double dotFd = inX * fd[0] + inZ * fd[1];
            double fdWeight = dotFd < -0.6 ? 0.45 * Math.max(0.0, (1.0 + dotFd) / 0.4) : 0.45;
            double mx = 0.88 * inX + fdWeight * fd[0], mz = 0.88 * inZ + fdWeight * fd[1];
            double ml = hypotFast(mx, mz);
            if (ml > 1e-6) {
                ux = mx / ml;
                uz = mz / ml;
            }
        }
        double inDot = Math.max(0.65, ux * inX + uz * inZ);
        double maxReach = STEP * 1.85;
        double reach = Math.min(maxReach, targetIn / inDot);
        double tx = x + ux * reach, tz = z + uz * reach;
        double stepRem = maxReach - reach;
        for (int iter = 0; iter < 4 && Double.isNaN(MacroHydro.channelJoinLevel(tx, tz, 0.0)); iter++) {
            double edT = MacroHydro.nearestRiverEdgeWithin(tx, tz, STEP * 1.5, true);
            if (!Double.isFinite(edT)) break;
            double stepIn = Math.min(Math.max(3.0, edT + 2.5), Math.max(3.0, stepRem));
            if (stepIn <= 0.5) break;
            double nx = inX, nz = inZ;
            double px1 = MacroHydro.nearestRiverEdgeWithin(tx + 2.0, tz, STEP * 1.5 + 8.0, true);
            double mx1 = MacroHydro.nearestRiverEdgeWithin(tx - 2.0, tz, STEP * 1.5 + 8.0, true);
            double pz1 = MacroHydro.nearestRiverEdgeWithin(tx, tz + 2.0, STEP * 1.5 + 8.0, true);
            double mz1 = MacroHydro.nearestRiverEdgeWithin(tx, tz - 2.0, STEP * 1.5 + 8.0, true);
            if (Double.isFinite(px1) && Double.isFinite(mx1) && Double.isFinite(pz1) && Double.isFinite(mz1)) {
                double gx = px1 - mx1, gz = pz1 - mz1;
                double gl = Math.sqrt(gx * gx + gz * gz);
                if (gl > 1e-4) { nx = -gx / gl; nz = -gz / gl; }
            }
            double candX = tx + nx * stepIn, candZ = tz + nz * stepIn;
            if (hypotFast(candX - x, candZ - z) > maxReach) break;
            tx = candX; tz = candZ;
            stepRem = Math.max(0.0, maxReach - hypotFast(tx - x, tz - z));
        }
        return new double[]{tx, tz};
    }

    /** 在最终入河落点重采真实河/湖/大泽水面，消除提前半步触发时锁死瀑布崖顶/陡坎高水位及干三角洲翅错判。 */
    private static double resolveLandingJoinLevel(double x, double z, double fallbackJl) {
        double lk = actualLakeWaterLevel(x, z);
        if (!Double.isNaN(lk)) return lk;
        double gm = GreatMarshes.rawWaterLevel(x, z);
        if (!Double.isNaN(gm)) return gm;
        double ch0 = MacroHydro.channelJoinLevel(x, z, 0.0);
        if (!Double.isNaN(ch0)) return ch0;
        double ch = MacroHydro.channelJoinLevel(x, z, STEP * 0.6);
        return !Double.isNaN(ch) ? ch : fallbackJl;
    }

    /** 走到真实河/湖/大泽水里则返回汇入水位，否则 NaN。河槽很细（半宽 1–7 格），步长 24 → 按"距河槽 ≤ 半步"判到达。 */
    private static double joinLevel(double x, double z) {
        double lk = actualLakeWaterLevel(x, z);
        if (!Double.isNaN(lk)) return lk;
        double gm = GreatMarshes.rawWaterLevel(x, z);
        if (!Double.isNaN(gm)) return gm;
        return MacroHydro.channelJoinLevel(x, z, STEP * 0.6);
    }

    private static boolean inWater(double x, double z) {
        if (com.wegener.terrain.macro.MacroTerrain.height(x, z) < SEA - 0.25) return true;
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
        for (int i = 1; i < m; i++) {
            double dxS = x[i] - x[i - 1], dzS = z[i] - z[i - 1];
            s[i] = s[i - 1] + Math.sqrt(dxS * dxS + dzS * dzS);
        }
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
            double lam = MEANDER_LAM_BASE + MEANDER_LAM_W * hw;
            double off = amp * (MEANDER_MAIN_SHARE * Math.sin(2 * Math.PI * s[k] / lam + phase)
                + MEANDER_HARM_SHARE * Math.sin(2 * Math.PI * s[k] / (MEANDER_HARM_RATIO * lam) + 1.7 * phase));
            double tx = x[k + 1] - x[k - 1], tz = z[k + 1] - z[k - 1], tl = Math.sqrt(tx * tx + tz * tz);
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

    static double hash01(long seedVal, long a, long b, long c) {
        long h = seedVal * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL + c * 0x2545F4914F6CDD1DL + 0x0C5EEC5L;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /** 值噪声（λ=60 格），每条溪自己的相位（tag）。 */
    static double valueNoise(long seedVal, double x, double z, long tag) {
        double wl = 60;
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = x / wl - gx, fz = z / wl - gz;
        fx = fx * fx * (3 - 2 * fx); fz = fz * fz * (3 - 2 * fz);
        double v00 = hash01(seedVal, (long) gx, (long) gz, tag), v10 = hash01(seedVal, (long) gx + 1, (long) gz, tag);
        double v01 = hash01(seedVal, (long) gx, (long) gz + 1, tag), v11 = hash01(seedVal, (long) gx + 1, (long) gz + 1, tag);
        double a = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
        return a + (b - a) * fz;
    }
}
