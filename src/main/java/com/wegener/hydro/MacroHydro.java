package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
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
    static final double SEA = 63.0;
    static final double RIVER_Q = 4.0;           // 0061h：5.5→4——网再密（亚马逊级河网密度）
    static final double STREAM_Q = 1.8;          // 溪流档（0063i 引入，干旱附加同样适用）。0080i 曾 1.8→2.4（治近岸梳状短溪）；0080m 降回 1.8——用户"大多数地方没有河、分布很不均匀"（湿润陆格只 39% 有河、18% 的湿润陆地离河 >400 格）；近岸梳状由短水系规则（SHORT_COAST_Q）管
    static final double ARID_RIVER_EXTRA = 9.0;
    static final double SHORT_COAST_Q = 4.0;     // 0080m：7→4——窄陆地上几乎全是短水系，7 把那里的河删光（用户"分布很不均匀"）     // 0080i：离海 ≤2 格的短水系成河所需河口流量（治梳状平行短河）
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

    private static final int HCOL_FRAC_CACHE_MAX = 16_384;
    private static final int CHCOL_CACHE_MAX = 96_000;

    private static final class TileState {
        final ConcurrentHashMap<Long, Double> fill = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> route = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> basinDepth = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Integer> basinSize = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Long> basinLow = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> tiles = new ConcurrentHashMap<>();
    }

    private static final class State {
        final long seed, epoch;
        volatile TileState tiles = new TileState();
        final Object tileCommitLock = new Object();
        final Object[] tileLocks = new Object[64];
        final ConcurrentHashMap<Long, HCell> cells = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> q = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> fast = new ConcurrentHashMap<>();
        final com.wegener.util.ChunkDoubleCache hcolsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final ConcurrentHashMap<Long, double[]> hcolsFrac = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> cellhp = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> cellp = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> rawH = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> rawEnclosed = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, StraitCell> breach = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, java.util.List<StraitCell>> basinStraits = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Object> chcols = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Integer> d8 = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, WetLake[]> wetBoxes = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> lakeLv = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, WetLake[]> dryBoxes = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> dryLakeLv = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Piece[]> cellPieces = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Piece[]> windows = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> mouths = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Integer> d8in = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Poly> poly = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> branchEnd = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> segf = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> inland = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> headwaters = new ConcurrentHashMap<>();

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

    private static State state() {
        State st = STATE;
        if (st == null) throw new IllegalStateException("MacroHydro 种子未绑定"); // P5
        return st;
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
        double h1 = MacroTerrain.height(x, z);
        Channel ch = channelAt(st, x, z, h1);
        double h;
        double[] cq = CARVE_Q.get();   // 0105 刻槽列坐标（Channel 对象跨列共用，不能存坐标）
        cq[0] = x; cq[1] = z;
        if (ch == null) {
            h = h1;
        } else {
            // 0080g：最近与次近河段各自刻谷、取较低——只按最近者刻时，两河谷交界处"最近者"切换会让谷壁高度跳 5–7 格
            h = carve(st, ch, h1);
            // 0080o：前 TOP_K 段都刻、取最低；0134+自查修复：次近河段的干谷坡/泛滥平原不得把较高主河道的湿槽底及护岸肩掏穿成悬空水渠，
            // 在槽缘外平滑过渡 8..24 格至次近河谷底；唯有另一条河的湿槽真正重叠（汇流/瀑布汇入）时才允许直接切深
            final double hCh = h;
            final double ww = Math.max(1.0, ch.width);
            for (Channel o = ch.second; o != null; o = o.second) {
                double ho = carve(st, o, h1);
                double ow = Math.max(1.0, o.width);
                double drop = ch.level - o.level;
                if (!ch.wash && ho < hCh && (o.wash || o.dist > ow) && drop > 1.0) {
                    double ramp = Math.min(24.0, Math.max(8.0, 4.0 + drop * 1.8));
                    double wKeep = ch.endFade * sstep01((drop - 1.0) / 1.5) * (1.0 - sstep01((ch.dist - ww - 2.0) / ramp));
                    if (!o.wash) wKeep *= sstep01((o.dist - ow) / 4.0);
                    double ref = ch.dist <= ww ? hCh : Math.min(hCh, ch.level + 0.65 + 0.80 * ch.slopeInc);
                    if (ref > ho) {
                        // 仅温和屏蔽 ≤1.0..4.5 格浅层护岸擦碰；若另一独立河谷深切远低于主河须顺滑放手免造高架石堤，
                        // 但下游同河段在 p0 后方的干谷倒灌（o.behindWeight）不得掏穿瀑布上游自身湿槽而触发断流
                        double release = 1.0 - sstep01((ref - ho - 1.5) / 3.5);
                        double behindProtect = o.behindWeight * sstep01((o.dist - ow - 1.0) / 4.0);
                        wKeep *= release + (1.0 - release) * behindProtect;
                        ho += (ref - ho) * wKeep;
                    }
                }
                h = Math.min(h, ho);
            }
        }
        // 连续湖域场（64 角点双线性 + 3×3 距离包络）：无 64/512 格边界台阶，低鞍部平缓收口
        if (wetBoxesAt(st, cellX(x), cellZ(z)).length > 0) {
            h = LakeShore.applyBed(x, z, h, ch);
        }
        return h;
    }

    /** 单条河段刻出的谷面：河槽（抛物线）/ 泛滥平原（平）/ 谷壁；谷外 = 原地形。 */
    static double carve(State st, Channel ch, double h1) {
        double f = ch.endFade;
        if (h1 < SEA) {
            f *= sstep01((h1 - (SEA - 3)) / 3);
        }
        double[] cq = CARVE_Q.get();
        double[] vo = MacroTerrain.volcanoAt(cq[0], cq[1]);
        if (vo != null && vo[4] <= 1.5 && vo[7] != 2 && vo[9] < 0.85) {
            double ageW = vo[4] <= 0.5 ? 1.0 : 0.55;
            double coneW = ageW * sstep01((0.85 - vo[9]) / 0.35);
            double outW = sstep01((ch.dist - (Math.max(1.0, ch.width) + 6.0)) / 24.0);
            f *= (1.0 - coneW * outW);
        }
        if (f <= 0) return h1;
        if (f >= 1) return carveInner(st, ch, h1);
        return h1 + (carveInner(st, ch, h1) - h1) * f;
    }

    private static double carveInner(State st, Channel ch, double h1) {
        double fj = ch.fj;
        if (fj <= 0) return carveRiver(st, ch, h1, valleyHalfWidthRiver(ch, h1));
        if (fj >= 1) {
            double vf = valleyHalfWidthFjord(ch, h1);
            return ch.vdist >= vf && ch.dist >= vf ? h1 : carveFjord(ch, h1, vf);
        }
        double vw = valleyHalfWidth(ch, h1);
        double hf = ch.vdist >= vw && ch.dist >= vw ? h1 : carveFjord(ch, h1, vw);
        double hr = carveRiver(st, ch, h1, vw);
        return hr + (hf - hr) * fj;
    }

    /** 普通河谷剖面。 */
    private static double carveRiver(State st, Channel ch, double h1, double valleyW) {
        if (ch.vdist >= valleyW && ch.dist >= valleyW) return h1;
        double ww = Math.max(1.0, ch.width);
        double seaRamp = sstep01((ch.level - SEA - 0.5) / 2.5);
        double sInc = ch.slopeInc * seaRamp;
        double fpRise = Math.max(0.55 * seaRamp, FP_RISE * ch.relief * 0.85) + 0.85 * sInc;   // 平原与岸基本平齐 (~0.55)；坡度段温和下切
        double sh = ch.shoal(st);
        if (!Double.isNaN(ch.vlevel) && ch.vlevel > ch.level + 1.5) {
            sh *= 1.0 - sstep01((ch.vlevel - ch.level - 1.5) / 2.5);
        }
        sh *= (1.0 - 0.55 * sInc);
        double base = ch.vlevel + fpRise;
        // 若平滑中线水位低于局部水面（如瀑布口上方或弯道上游），紧邻河槽的岸高不得被拉低到水面以下而掏漏河岸
        double edge = ch.level + fpRise * (1.0 - 0.45 * sh);
        double bankW = (2.5 + 3.5 * sInc) * (1.0 + 1.8 * sh);
        if (ch.dist <= ww) {
            double t = ch.dist / ww;
            double bed = com.wegener.erosion.Drainage.carveBed(ch.dist, ww, ch.level, ch.depth);
            double br = braid(st, ch, ww);
            if (br > 0) {
                double shallow = ch.level - Math.max(1.0, 0.55 * ch.depth * (1 - t * t));
                double[] cq = CARVE_Q.get();
                double n = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0], cq[1], BRAID_WL, 2, 0.5);
                double bar = sstep01((n - 0.25) / 0.45) * sstep01((t - 0.18) / 0.22);
                bed += (shallow - bed) * br + br * bar * (ch.level + 1.0 - shallow);
            }
            return Math.min(h1, bed);
        }
        if (ch.dist <= ww + bankW) {
            double u = (ch.dist - ww) / bankW;
            if (!ch.wash) {
                double bankLow = ch.level + (0.15 + 0.90 * sInc) * seaRamp;
                return Math.min(h1, bankLow + (edge - bankLow) * sstep01(u));
            }
            return Math.min(h1, ch.level - 1 + (edge - ch.level + 1) * u);
        }
        // 0080n：谷底 = 整条蜿蜒带 + 河槽/岸/泛滥平原，按到平滑中线的距离量；河在平坦谷底里蜿蜒，谷坡不跟着每个弯走
        //（原先整条谷都按到蜿蜒河道的距离刻，宽谷里距离场处处折角 → 谷壁成放射状细纹）
        double cut = Math.max(0, h1 - base);
        double fpW = clampFloorHalfWidth(floorHalfWidth(ch), valleyW, cut);
        double bw = (BEACH_W + BEACH_WQ * ww) * sh;
        double dOut = ch.dist - ww - bankW;
        double valH;
        if (ch.vdist <= fpW || cut <= 0) {
            valH = base;
        } else {
            double vt = Math.min(1, (ch.vdist - fpW) / Math.max(1e-6, valleyW - fpW));
            double k = canyon(ch, cut);
            double smooth = cut * vt * vt * (3 - 2 * vt);                 // 普通谷坡：S 形
            double steep = cut * vt;                                       // 深切：直坡（陡 V）
            // 干旱沉积岩峡谷台阶（科罗拉多/大峡谷型水平岩层）：读取 Geology 共享非等距沉积/碳酸盐地层序列，
            // 仅在未强烈造山褶皱且非火山/严寒区生效，保证与恶地/桌山岩层及崖壁材质同源对齐
            double kt = ch.arid * sstep01((cut - 14.0) / 14.0);
            if (kt > 0.0) {
                double[] cq = CARVE_Q.get();
                double[] gl = com.wegener.terrain.Relief.geology(cq[0], cq[1]);
                double[] g = com.wegener.terrain.Geology.at(cq[0], cq[1]);
                double strataW = com.wegener.terrain.Geology.strataWeightFrom(
                    g[com.wegener.terrain.Geology.SED], g[com.wegener.terrain.Geology.CARBONATE],
                    g[com.wegener.terrain.Geology.FOLDBELT], g[com.wegener.terrain.Geology.VOLC], gl[0]);
                double wTerr = kt * strataW * sstep01((gl[5] - 1.0) / 5.0) * 0.65;
                if (wTerr > 1e-3) {
                    double delta = com.wegener.terrain.Geology.strataBenchDelta(cq[0], cq[1], base + steep);
                    double slopeTaper = sstep01(vt / 0.12) * (1.0 - sstep01((vt - 0.85) / 0.15));
                    double terr = Math.max(0.0, Math.min(cut, steep + delta * slopeTaper));
                    steep = steep + (terr - steep) * wTerr;
                }
            }
            valH = base + smooth + (steep - smooth) * k;
        }
        double fp;
        if (ch.vdist <= fpW && edge <= base && base - edge <= fpRise + 0.5) {
            double effBw = Math.max(bw, 4.0);
            fp = Math.min(base, edge + (base - edge) * sstep01(dOut / effBw));
        } else {
            // 瀑布冲刷潭（base >> edge）或横向顺平坡岸（vdist 越过 fpW）：自 edge 平滑斜接 valH，杜绝 dist == ww+bankW 处竖直断崖
            double ramp = Math.max(bw, Math.max(Math.min(18.0, 12.0 + 0.5 * ww), Math.min(48.0, Math.abs(valH - edge) * 0.55)));
            double outerV = Math.max(fpW, valleyW - 6.0);
            double u = Math.max(sstep01(dOut / ramp), sstep01((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV)));
            fp = edge + (valH - edge) * u;
        }
        return Math.min(h1, fp);
    }

    /**
     * 0105 辫状度 0..1：山前/山间宽谷（起伏系数 0.35–0.85）、槽半宽 ≥4 格、河面高出海面 ≥8、非干河床、非峡湾——现实辫状河在
     * 冰川外缘与山前（泥沙多、坡度中等、两岸不受约束）：新西兰坎特伯雷平原、阿拉斯加、喜马拉雅山前。
     */
    static final double BRAID_WL = 16;
    private static final ThreadLocal<double[]> CARVE_Q = ThreadLocal.withInitial(() -> new double[2]);

    static double braid(State st, Channel ch, double ww) {
        if (ch.wash || ch.fj > 0.05 || ch.fallSteep >= 1.0 || ww <= 5.5 || ch.level <= SEA + 8) return 0;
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
        // 高山深切峡谷段与瀑布跌水冲刷潭无宽沙洲（只在非陡峭峡谷段按产沙供源强度起辫；陡斜段与倾坡段收起砂砾洲防断流）
        return sstep01((sup - 6) / 14) * (1 - sstep01((ch.relief - 0.75) / 0.1))
             * sstep01((ww - 5.5) / 2.5) * sstep01((ch.level - SEA - 8) / 8) * (1.0 - ch.fallSteep)
             * slopeFade * tiltFade * (1.0 - sstep01((ch.slopeInc - 0.15) / 0.45));
    }

    /** 峡湾（冰川 U 谷）：0080g 原剖面——宽平谷底 + 陡立谷壁。
     *  0080o：与普通河谷同规则——湿槽半宽 ≥1、水面下 ≥1 格（原槽只比水面低零点几格，整数格放不下水 → 图上/游戏里一道无水的深沟，
     *  用户看到的"断层"）；谷底与谷壁按到平滑中线的距离、谷底含蜿蜒带、高度按中线水位（原按到蜿蜒河道的距离 → 谷缘一串圆弧）。 */
    private static double carveFjord(Channel ch, double h1, double valleyW) {
        double ww = Math.max(1.0, ch.width);
        if (ch.dist <= ww) {
            return Math.min(h1, com.wegener.erosion.Drainage.carveBed(ch.dist, ww, ch.level, ch.depth));
        }
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double vw = ch.vwidth > 0 ? ch.vwidth : ch.width;
        double fpW = vw * 2.2;
        double minFloor = FJORD_MIN_FLOOR + (20.0 - FJORD_MIN_FLOOR) * sstep01((lv - (SEA + 36)) / 20.0);
        fpW = Math.min(valleyW - 8, ch.belt + Math.max(fpW + FJORD_FLOOR * Math.max(0, valleyW - ch.belt - fpW), minFloor));
        double valH;
        if (ch.vdist <= fpW) {
            valH = lv;
        } else {
            double vt = Math.max(0, Math.min(1, (ch.vdist - fpW) / Math.max(1e-6, valleyW - fpW)));
            double vt2 = vt * vt, omv = 1 - vt;
            double u = vt2 / (vt2 + 0.14 * omv * omv);
            valH = lv + (h1 - lv) * u;
        }
        double edge = ch.level;
        if (Math.abs(edge - valH) <= 1e-6) return Math.min(h1, valH);
        double dOut = Math.max(0.0, ch.dist - ww);
        double ramp = Math.max(12.0 + 0.5 * ww, Math.min(48.0, Math.abs(valH - edge) * 0.55));
        double outerV = Math.max(fpW, valleyW - 6.0);
        double blend = Math.max(sstep01(dOut / ramp), sstep01((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV)));
        return Math.min(h1, edge + (valH - edge) * blend);
    }

    /** 0080m 峡谷度（0 宽缓河谷 … 1 峡谷）：干旱且切深 > ~12，或任何地方切深 > ~25。真实峡谷多出在干旱抬升区（硬岩、少植被、谷坡不退）。 */
    static double canyon(Channel ch, double cut) {
        // 0086 + 山地缓谷分流：保留干旱区阶梯峡谷；温润山地仅在深切 ≥75 格（~1.6 km）后温和向直坡过渡，常规山谷保持宽缓 S 坡
        return Math.max(ch.arid * sstep01((cut - 12) / 12), 0.42 * sstep01((cut - 75) / 65));
    }

    static final double PLAIN_RUN = 36;   // 0080o：浅切谷坡最小铺开宽度（格）
    static final double V_SLOPE = 0.18, V_SLOPE_CANYON = 0.75;   // 0080m：谷坡"切深/半宽"——普通（~10°）/ 峡谷
    static final double BANK_W = 1.0, FP_W = 1.2;               // 0080m：岸宽 / 泛滥平原宽（×河半宽）
    static final double VALLEY_MAX = 880;                       // 方案 B 放宽谷半宽上限（< 2 粗格 1024，留足极大河摆幅与斜坡带宽；配合 buildWindow 外圈宽谷大河纳入）
    static final double FP_RISE = 1.0;        // 0080k：泛滥平原高出水面（河岸 1 格）
    static final double FJORD_FLOOR = 0.4;    // 0080g：峡湾平底占谷壁宽的比例
    static final double FJORD_MIN_HALF = 64, FJORD_MIN_FLOOR = 44;   // 0080g：峡湾谷半宽 / 平底半宽下限
    static final double LAKE_DEPTH = 6.0;
    static final double LAKE_SHORE_K = 3.0;   // 0080f：湖床刻深 = min(LAKE_DEPTH, K·原水深)   // 0063m 湖床雕刻深度（P2：河槽 DEPTH_BASE=1.5 的湖版，湖=平床）

    /** 水面（河/湖），无水返回 NaN。 */
    public static double waterLevel(double x, double z) {
        return waterLevel(x, z, Double.NaN);
    }

    /**
     * 按调用方提供的真实最终地面 {@code finalBed} 判河/湖水面（灌水热路径传入 {@code MacroErosion.finalHeight}，
     * 避免被小溪/牛轭湖/火山口等后刻层掏穿几十格后仍按旧河床高度在半空灌出水柱；{@code NaN} 表示退回本层 {@link #finalHeight}）。
     */
    public static double waterLevelForBed(double x, double z, double finalBed) {
        return waterLevel(x, z, finalBed);
    }

    private static double waterLevel(double x, double z, double finalBed) {
        State st = state();
        double nw = nearWetLakeLevel(st, x, z);
        double bed = Double.NaN;
        if (!Double.isNaN(nw)) {
            bed = finalHeight(st, x, z);
            if (bed < nw && (Double.isNaN(finalBed) || finalBed < nw)) {
                double lake = lakeLevelAt(x, z, bed);
                if (!Double.isNaN(lake)) {
                    // 若后置雕刻把真实地面掏穿到明显低于湖面/MacroHydro 湖底，或冲积/抬升使真实地面高于 lake 水位，则不悬空/不出水上盖
                    if (Double.isNaN(finalBed) ? bed < lake : (finalBed < lake && finalBed >= bed - 4.0)) return lake;
                }
            }
        }
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        long k = com.wegener.util.HashKeys.of(qx4, qz4);
        Object cached = st.chcols.get(k);
        Channel ch;
        if (cached != null) {
            if (!(cached instanceof Channel cc)) return Double.NaN;
            ch = cc;
        } else {
            long k0 = com.wegener.util.HashKeys.of(((long) Math.floor(x)) * 4, ((long) Math.floor(z)) * 4);
            Object c0 = k0 != k ? st.chcols.get(k0) : null;
            if (c0 instanceof Channel ch0 && ch0.second == null && ch0.dist > Math.max(1.0, ch0.width) + 8.0) return Double.NaN;
            ch = channelAtIfWetHit(st, x, z, 0.0);
            if (ch == null) return Double.NaN;
        }
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash || c.dist >= Math.max(1.0, c.width)) continue;   // 0080m：湿槽半宽 ≥ 1
            double cBed;
            if (!Double.isNaN(finalBed)) {
                cBed = finalBed;
            } else {
                if (Double.isNaN(bed)) bed = finalHeight(st, x, z);
                cBed = bed;
            }
            // 0112 悬河 / 0134 多段重叠：主河被更深河道/溪沟切穿时顺延检查次近湿槽（汇流口不留干断隙）
            if (c.level - cBed > c.depth + 3) continue;
            return c.level;
        }
        return Double.NaN;
    }

    /** 0112 本列河段的峡湾度 0..1（寒带近海 U 谷），无河段 0——起伏层在峡湾谷底整片渐隐用。 */
    public static double fjordness(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        return ch == null ? 0 : ch.fj;
    }

    /** 0081a 河谷归一距离（到本段河谷中线 / 谷半宽；&lt;1 在谷内），无河段 +∞——起伏层谷内渐隐用。 */
    public static double valleyNorm(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        return ch == null ? Double.POSITIVE_INFINITY : ch.norm;
    }

    /** 0086 到河槽边的距离（格；无河段 +∞）——起伏层谷内按绝对距离渐隐用。 */
    public static double riverEdgeDistance(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        return ch == null ? Double.POSITIVE_INFINITY : Math.max(0, ch.dist - Math.max(1.0, ch.width));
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
        final int cx, cz;
        final double level, x0, z0, x1, z1;
        WetLake(int cx, int cz, double level) {
            this.cx = cx; this.cz = cz; this.level = level;
            this.x0 = cx * (double) CELL; this.z0 = cz * (double) CELL;
            this.x1 = x0 + CELL; this.z1 = z0 + CELL;
        }
        double distToBox(double x, double z) {
            double dx = Math.max(0, Math.max(x0 - x, x - x1));
            double dz = Math.max(0, Math.max(z0 - z, z - z1));
            return Math.hypot(dx, dz);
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
                double nb = lakeLevelOf(st, cx + dx, cz + dz);
                if (!Double.isNaN(nb)) {
                    if (found == null) found = new java.util.ArrayList<>(4);
                    found.add(new WetLake(cx + dx, cz + dz, nb));
                }
            }
        }
        WetLake[] res = found == null ? NO_WET_LAKES : found.toArray(NO_WET_LAKES);
        if (st.wetBoxes.size() > CACHE_MAX) st.wetBoxes.clear();
        st.wetBoxes.put(k, res);
        return res;
    }

    /** 3×3 邻域内湿湖最高水位（仅在距湿湖格 < LAKE_SHORE_RANGE 内生效），无湖或超出平滑包络返回 NaN。 */
    public static double nearWetLakeLevel(double x, double z) {
        return nearWetLakeLevel(state(), x, z);
    }

    private static double nearWetLakeLevel(State st, double x, double z) {
        WetLake[] boxes = wetBoxesAt(st, cellX(x), cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double lv = Double.NaN;
        for (WetLake b : boxes) {
            if (b.distToBox(x, z) < LAKE_SHORE_RANGE && (Double.isNaN(lv) || b.level > lv)) lv = b.level;
        }
        return lv;
    }

    private static WetLake[] dryBoxesAt(State st, int cx, int cz) {
        long k = key(cx, cz);
        WetLake[] cached = st.dryBoxes.get(k);
        if (cached != null) return cached;
        java.util.List<WetLake> found = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                double nb = dryLakeLevelOf(st, cx + dx, cz + dz);
                if (!Double.isNaN(nb)) {
                    if (found == null) found = new java.util.ArrayList<>(2);
                    found.add(new WetLake(cx + dx, cz + dz, nb));
                }
            }
        }
        WetLake[] res = found == null ? NO_WET_LAKES : found.toArray(NO_WET_LAKES);
        if (st.dryBoxes.size() > CACHE_MAX) st.dryBoxes.clear();
        st.dryBoxes.put(k, res);
        return res;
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

    /** 连续距离衰减的湖域侵蚀/起伏保护系数 ∈ [0,1]（d=0 全保护，d≥448 平滑恢复至 1.0，消灭 512 边界陡坎）。 */
    public static double lakeProtectFade(double x, double z, double h, double fadeHead) {
        WetLake[] boxes = wetBoxesAt(state(), cellX(x), cellZ(z));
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

    static final class Channel {
        double dist, width, vwidth, level, depth;
        double vlevel;   // 0080n：平滑中线上对应位置的水位（谷底/谷坡用）
        double relief = 1;   // 0080t：起伏系数 = 1 − 低平度（平原 ~0.1 … 山区 ~0.9）——岸高 / 泛滥平原 / 河面余量按它缩放
        double fallSteep; // 瀑布跌水/冲刷潭段抑制掩码（0..1），避免在陡落水帘与潭中堆出干沙洲
        double segSlope;  // 本河段沿程水面纵坡（用于抑制陡斜山区河道起砂砾干洲）
        double slopeInc;  // 坡段岸高下切加强因子（0=平地，1=陡坡）
        double endFade = 1.0; // 入海段过 tMouth+fanLen 后渐隐系数（1 → 0），消除末端硬截断陡崖
        double norm;     // 0080i：dist / 谷半宽（<1 = 在本段河谷内）——选段按它排，与查询窗无关
        double rawLevel = Double.NaN;   // 0080k 探针：逐列封顶前的水位
        volatile double shoal = Double.NaN;    // 0080l：本侧河边是浅滩（1）还是陡岸（0）
        double side, kap, cpx, cpz;            // 0132 惰性求 shoal 参数
        double arid;     // 0080m：干旱度（0 湿 … 1 干；峡谷判据）
        double vdist;    // 0080n：到本段平滑中线（不带蜿蜒）的距离——河谷（谷底宽、谷坡）按它，河槽/岸按 dist（到蜿蜒折线）
        double belt;     // 0080n：本段蜿蜒最大摆幅（谷底须容下整条蜿蜒带）
        double fj;       // 0062：峡湾度（寒带近海 U 谷）；0080o 起 0..1 连续
        double upX, upZ; // 0129：上游段首坐标（辫状河读上游地质产沙）
        boolean wash;    // 0064：干河床（刻床不灌水）
        double behindWeight; // 起点 p0 上游后退倒灌权重（0..1，防瀑布下游干谷反掏上游湿槽）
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
        double[] w = warp(st, x, z);
        double wx = w[0], wz = w[1];
        Piece[] win = window(st, cellX(wx), cellZ(wz));
        return channelAtUncachedWithWarp(st, x, z, wx, wz, win, h1pre);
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

    static final int CH_WIN = 2;   // 0080i 河段查询窗半径（格）

    static final class Piece {
        final double p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, est;
        final boolean wash;
        final HCell c;
        final int taper;
        final double[] jn;
        final Poly pl;
        final double tMouth;
        final double[] mouth;
        final double wMouthX, wMouthZ, wMouthDx, wMouthDz;
        final boolean offshore;
        final double wMax, dMax, vMaxBound, wetReach0, arid, bMinX, bMaxX, bMinZ, bMaxZ;
        final double qMinX, qMaxX, qMinZ, qMaxZ;
        final double fallDrop, fallT, fallHw, fallHwV, fallPoolT, poolDepthMax, poolWidthMax, segSlope;
        final boolean canFjord;
        final boolean isHead;
        Piece(State st, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z, double l0, double l1, double l2,
              double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn, boolean straitPiece, boolean isHead) {
            this.p0x = p0x; this.p0z = p0z; this.p1x = p1x; this.p1z = p1z; this.p2x = p2x; this.p2z = p2z;
            this.l0 = l0; this.l1 = l1; this.l2 = l2; this.q0 = q0; this.q1 = q1; this.q2 = q2;
            this.wash = wash; this.c = c; this.est = est; this.taper = taper; this.jn = jn;
            this.isHead = isHead;
            this.pl = poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, c.q, taper, jn);
            double tm = Double.NaN;
            double[] mo = null;
            boolean off = false;
            boolean nearSea = !wash && !straitPiece && taper != 1
                && Math.min(height(st, cellX(p0x), cellZ(p0z)), Math.min(height(st, cellX(p1x), cellZ(p1z)), height(st, cellX(p2x), cellZ(p2z)))) < SEA + 20;
            if (nearSea) {
                int n = pl.xs.length;
                double[] r0 = unwarp(st, pl.xs[0], pl.zs[0]);
                if (MacroTerrain.height(r0[0], r0[1]) < SEA) {
                    off = taper != 2;   // 汊道（taper 2）从主干的海中段分出，或海峡段不算离岸
                } else {
                    double[] rEnd = unwarp(st, pl.xs[n - 1], pl.zs[n - 1]);
                    if (MacroTerrain.height(rEnd[0], rEnd[1]) < SEA) {
                        int hi = n - 1, lo = -1;
                        for (int i = Math.max(0, n - 1 - MOUTH_STRIDE); ; i = Math.max(0, i - MOUTH_STRIDE)) {
                            double[] r = i == 0 ? r0 : unwarp(st, pl.xs[i], pl.zs[i]);
                            if (MacroTerrain.height(r[0], r[1]) >= SEA) { lo = i; break; }
                            hi = i;
                            if (i == 0) break;
                        }
                        if (lo >= 0) {
                            double[] pr = lo == 0 ? r0 : unwarp(st, pl.xs[lo], pl.zs[lo]);
                            for (int i = lo + 1; i <= hi; i++) {
                                double[] r = i == n - 1 ? rEnd : unwarp(st, pl.xs[i], pl.zs[i]);
                                if (i == hi || MacroTerrain.height(r[0], r[1]) < SEA) {
                                    tm = pl.ts[i];
                                    double dx = r[0] - pr[0], dz = r[1] - pr[1];
                                    double l = Math.max(1e-9, Math.hypot(dx, dz));
                                    mo = new double[]{r[0], r[1], dx / l, dz / l};
                                    break;
                                }
                                pr = r;
                            }
                        }
                    }
                }
            }
            this.tMouth = tm;
            this.mouth = mo;
            if (!Double.isNaN(tm)) {
                double omt = 1.0 - tm;
                double wmx = omt * omt * p0x + 2.0 * omt * tm * p1x + tm * tm * p2x;
                double wmz = omt * omt * p0z + 2.0 * omt * tm * p1z + tm * tm * p2z;
                double mdx = p2x - wmx, mdz = p2z - wmz;
                double ml = Math.hypot(mdx, mdz);
                if (ml < 1.0) {
                    mdx = 2.0 * omt * (p1x - p0x) + 2.0 * tm * (p2x - p1x);
                    mdz = 2.0 * omt * (p1z - p0z) + 2.0 * tm * (p2z - p1z);
                    ml = Math.hypot(mdx, mdz);
                }
                if (ml < 1e-6) { mdx = 1.0; mdz = 0.0; ml = 1.0; }
                this.wMouthX = wmx; this.wMouthZ = wmz;
                this.wMouthDx = mdx / ml; this.wMouthDz = mdz / ml;
            } else {
                this.wMouthX = 0; this.wMouthZ = 0; this.wMouthDx = 1; this.wMouthDz = 0;
            }
            this.offshore = off;
            // 0134 陡降瀑布坎与下游半球椭球冲刷潭（仅非近海大落差河段触发，按宏观地形最陡坡定位跌坎）
            double fDrop = 0, fT = 0.5, fHw = 0.035, fHwV = 0.065, fPoolT = 0.56, pDep = 0, pWid = 0;
            if (!wash && !off && Double.isNaN(tm) && Double.isFinite(l0) && Double.isFinite(l2)
                    && l2 >= SEA + 1.5 && l0 - l2 >= 12.0) {
                double drop = l0 - l2;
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
                double bestSlope = -1;
                for (int k = 1; k < NS - 1; k++) {
                    double lenAB = Math.hypot(rx[k + 1] - rx[k - 1], rz[k + 1] - rz[k - 1]);
                    if (lenAB < 1.0) continue;
                    double slp = (hs[k - 1] - hs[k + 1]) / lenAB;
                    if (slp > bestSlope) { bestSlope = slp; fT = Math.max(0.25, Math.min(0.75, tsS[k])); }
                }
                if (bestSlope >= 0.10 || drop >= 18.0) {
                    fDrop = drop;
                    int pn2 = pl.xs.length;
                    int iLo = Math.min(pn2 - 1, Math.max(0, (int) Math.floor((fT - 0.10) * (pn2 - 1))));
                    int iHi = Math.min(pn2 - 1, Math.max(iLo + 1, (int) Math.ceil((fT + 0.10) * (pn2 - 1))));
                    double locArc = 0.0;
                    for (int k = iLo; k < iHi; k++) {
                        locArc += Math.hypot(pl.xs[k + 1] - pl.xs[k], pl.zs[k + 1] - pl.zs[k]);
                    }
                    double dtLoc = Math.max(1e-3, pl.ts[iHi] - pl.ts[iLo]);
                    double dsDt = Math.max(60.0, locArc / dtLoc);
                    double lMid = Double.isFinite(l1) ? l1 : 0.5 * (l0 + l2);
                    double dlDtw = 2.0 * Math.max(Math.abs(lMid - l0), Math.abs(l2 - lMid));
                    double needHw = 0.5625 * dlDtw / (4.2 * dsDt);
                    double maxHw = Math.min(0.20, Math.min(fT - 0.05, 0.95 - fT));
                    fHw = Math.max(0.035, Math.min(maxHw, needHw));
                    fHwV = Math.max(0.065, Math.min(0.24, fHw + 0.03));
                    fPoolT = Math.min(0.95, fT + Math.max(0.06, fHw + 0.025));
                    pDep = Math.min(9.0, 2.2 + 0.30 * drop);
                    pWid = Math.min(7.0, 1.5 + 0.18 * drop);
                }
            }
            this.fallDrop = fDrop;
            this.fallT = fT;
            this.fallHw = fHw;
            this.fallHwV = fHwV;
            this.fallPoolT = fPoolT;
            this.poolDepthMax = pDep;
            this.poolWidthMax = pWid;
            this.segSlope = (Double.isFinite(l0) && Double.isFinite(l2))
                ? Math.abs(l0 - l2) / Math.max(1.0, this.pl.arcLen) : 0.0;
            double qMax = Math.max(0, Math.max(q0, Math.max(q1, q2)) + jnSum(jn));
            double estBound = !Double.isNaN(tm) ? Math.max(est, EST_SEA) : est;
            this.wMax = Discharge.halfWidth(qMax) * (1 + estBound) * WIDTH_VAR + pWid;
            this.dMax = Discharge.depth(qMax) + pDep;
            boolean lowAny = !(l0 >= SEA + 50 && l1 >= SEA + 50 && l2 >= SEA + 50);
            boolean coldHigh = !wash && !lowAny
                && (MacroClimate.temperature(p1x, p1z) < 6.0 || MacroClimate.temperature(p0x, p0z) < 6.0 || MacroClimate.temperature(p2x, p2z) < 6.0)
                && (MacroClimate.precipitation(p1x, p1z) > 0.14 || MacroClimate.precipitation(p0x, p0z) > 0.14 || MacroClimate.precipitation(p2x, p2z) > 0.14);
            this.canFjord = !wash && (lowAny || coldHigh);
            this.vMaxBound = this.canFjord ? Math.max(VALLEY_MAX, Math.max(3.2 * this.wMax + Math.max(this.dMax / 0.649, 400.0 / 0.6), FJORD_MIN_HALF)) : VALLEY_MAX;
            this.wetReach0 = Math.max(1.0, Discharge.halfWidth(qMax) * (1 + Math.max(est, EST_SEA)) * WIDTH_VAR + pWid);
            this.arid = wash ? 0 : sstep01((ARID_P1 - precip(st, cellX(p1x), cellZ(p1z))) / (ARID_P1 - ARID_P0));
            this.qMinX = Math.min(p0x, Math.min(p1x, p2x));
            this.qMaxX = Math.max(p0x, Math.max(p1x, p2x));
            this.qMinZ = Math.min(p0z, Math.min(p1z, p2z));
            this.qMaxZ = Math.max(p0z, Math.max(p1z, p2z));
            this.bMinX = Math.min(pl.minX, this.qMinX);
            this.bMaxX = Math.max(pl.maxX, this.qMaxX);
            this.bMinZ = Math.min(pl.minZ, this.qMinZ);
            this.bMaxZ = Math.max(pl.maxZ, this.qMaxZ);
        }

        private static final int CROSS_STRIDE = 4;
        private volatile double[] crossMinH;
        private volatile double[] crossMinSlp;

        double crossMinAt(State st, int bi, double bu) {
            double[] tmp = new double[2];
            crossMinAndSlopeAt(st, bi, bu, tmp);
            return tmp[0];
        }

        void crossMinAndSlopeAt(State st, int bi, double bu, double[] out2) {
            double[] arr = this.crossMinH;
            double[] slp = this.crossMinSlp;
            int n = pl.xs.length;
            if (arr == null) {
                int m = n <= 1 ? 1 : ((n - 1) + CROSS_STRIDE - 1) / CROSS_STRIDE + 1;
                arr = new double[m];
                slp = new double[m];
                double dT = !Double.isNaN(tMouth) ? Math.min(0.5, 200.0 / Math.max(1.0, pl.arcLen)) : 0.0;
                double tfPool = fallDrop > 0.0 ? fallPoolT : 0.0;
                for (int s = 0; s < m; s++) {
                    int idx = Math.min(n - 1, s * CROSS_STRIDE);
                    double[] r = unwarp(st, pl.xs[idx], pl.zs[idx]);
                    double rx = r[0], rz = r[1];
                    double tx, tz;
                    if (idx == 0) {
                        tx = p1x - p0x;
                        tz = p1z - p0z;
                        if (Math.hypot(tx, tz) < 1e-6) {
                            tx = p2x - p0x;
                            tz = p2z - p0z;
                        }
                    } else if (idx == n - 1) {
                        tx = p2x - p1x;
                        tz = p2z - p1z;
                        if (Math.hypot(tx, tz) < 1e-6) {
                            tx = p2x - p0x;
                            tz = p2z - p0z;
                        }
                    } else {
                        tx = pl.xs[idx + 1] - pl.xs[idx - 1];
                        tz = pl.zs[idx + 1] - pl.zs[idx - 1];
                    }
                    double tl = Math.hypot(tx, tz);
                    double nx = tl > 1e-9 ? -tz / tl : 0.0;
                    double nz = tl > 1e-9 ? tx / tl : 1.0;
                    double tk = pl.ts[idx];
                    double qk = Math.max(0.0, qAt(tk, q0, q1, q2, jn));
                    double fwk = !Double.isNaN(tMouth)
                        ? 1.0 + EST_SEA * sstep01((tk - (tMouth - dT)) / dT)
                        : 1.0 + est * tk * tk;
                    double poolWk = 0.0;
                    if (fallDrop > 0.0) {
                        double dp = (tk - tfPool) / 0.045;
                        if (dp > -1.0 && dp < 1.0) {
                            double qPool = 1.0 - dp * dp;
                            poolWk = poolWidthMax * qPool * qPool;
                        }
                    }
                    double wk = Math.max(Discharge.HW0, Discharge.halfWidth(qk) * fwk * 1.20) + poolWk + 2.0;
                    double minH = MacroTerrain.height(rx, rz);
                    minH = Math.min(minH, MacroTerrain.height(rx + 0.5 * wk * nx, rz + 0.5 * wk * nz));
                    minH = Math.min(minH, MacroTerrain.height(rx - 0.5 * wk * nx, rz - 0.5 * wk * nz));
                    minH = Math.min(minH, MacroTerrain.height(rx + wk * nx, rz + wk * nz));
                    minH = Math.min(minH, MacroTerrain.height(rx - wk * nx, rz - wk * nz));
                    arr[s] = minH;
                }
                double stepVert = pl.arcLen / Math.max(1.0, n - 1.0);
                for (int s = 0; s < m; s++) {
                    int sLo = Math.max(0, s - 1), sHi = Math.min(m - 1, s + 1);
                    int idxLo = Math.min(n - 1, sLo * CROSS_STRIDE);
                    int idxHi = Math.min(n - 1, sHi * CROSS_STRIDE);
                    double span = Math.max(1.0, (idxHi - idxLo) * stepVert);
                    slp[s] = Math.abs(arr[sHi] - arr[sLo]) / span;
                }
                this.crossMinSlp = slp;
                this.crossMinH = arr;
            }
            int m = arr.length;
            if (m <= 1) {
                out2[0] = arr[0];
                out2[1] = slp != null ? slp[0] : 0.0;
                return;
            }
            double vpos = bi + bu;
            int lastBase = (m - 2) * CROSS_STRIDE;
            if (vpos >= lastBase) {
                double denom = Math.max(1.0, (n - 1) - lastBase);
                double u = Math.max(0.0, Math.min(1.0, (vpos - lastBase) / denom));
                out2[0] = arr[m - 2] + (arr[m - 1] - arr[m - 2]) * u;
                out2[1] = slp[m - 2] + (slp[m - 1] - slp[m - 2]) * u;
                return;
            }
            int s = Math.max(0, (int) (vpos / CROSS_STRIDE));
            double u = Math.max(0.0, Math.min(1.0, (vpos - s * CROSS_STRIDE) / CROSS_STRIDE));
            out2[0] = arr[s] + (arr[s + 1] - arr[s]) * u;
            out2[1] = slp[s] + (slp[s + 1] - slp[s]) * u;
        }
    }

    /** 扭曲空间点 → 真实位置（反解 w = p − meander(p)，不动点迭代）。 */
    static double[] unwarp(State st, double wx, double wz) {
        double px = wx, pz = wz;
        for (int it = 0; it < 8; it++) {
            double nx = wx + meander(st, px, pz + 7.3), nz = wz + meander(st, px + 11.1, pz);
            double dx = nx - px, dz = nz - pz;
            px = nx; pz = nz;
            if (Math.abs(dx) <= 1e-11 && Math.abs(dz) <= 1e-11) break;
        }
        return new double[]{px, pz};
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
                    if (pc.c != c || pc.mouth == null || pc.taper != 0) continue;   // 仅主干入海口（排除支流汇口与汊道）
                    v = new double[]{pc.mouth[0], pc.mouth[1], pc.mouth[2], pc.mouth[3], Math.max(0, c.q)};
                    break;
                }
            }
            if (st.mouths.size() > CACHE_MAX) st.mouths.clear();
            st.mouths.put(k, v);
        }
        return v == NO_MOUTH ? null : v;
    }

    private static final double[] NO_MOUTH = new double[0];
    private static final double[] NO_HEADWATER = new double[0];
    private static final Piece[] NO_PIECES = new Piece[0];

    /** 窗心粗格 (cx,cz) 的 5×5 窗内全部河段（缓存）。 */
    static Piece[] window(State st, int cx, int cz) {
        long k = key(cx, cz);
        Piece[] w = st.windows.get(k);
        if (w != null) return w;
        w = buildWindow(st, cx, cz);
        if (st.windows.size() > CACHE_MAX) st.windows.clear();
        st.windows.put(k, w);
        return w;
    }

    private static void addPiece(State st, java.util.List<Piece> list, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn, boolean straitPiece) {
        addPiece(st, list, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, false);
    }

    private static void addPiece(State st, java.util.List<Piece> list, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn, boolean straitPiece, boolean isHead) {
        Piece pc = new Piece(st, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead);
        if (!pc.offshore) list.add(pc);
    }

    private static final int[][] WIN_OFFSETS = {
        {0, 0},
        {0, -1}, {-1, 0}, {1, 0}, {0, 1},
        {-1, -1}, {1, -1}, {-1, 1}, {1, 1},
        {0, -2}, {-2, 0}, {2, 0}, {0, 2},
        {-1, -2}, {1, -2}, {-2, -1}, {2, -1}, {-2, 1}, {2, 1}, {-1, 2}, {1, 2},
        {-2, -2}, {2, -2}, {-2, 2}, {2, 2}
    };

    private static Piece[] buildWindow(State state, int cx, int cz) {
        java.util.List<Piece> list = new java.util.ArrayList<>();
        double cMinX = cx * (double) CELL, cMaxX = (cx + 1) * (double) CELL;
        double cMinZ = cz * (double) CELL, cMaxZ = (cz + 1) * (double) CELL;
        for (int[] off : WIN_OFFSETS) {
            int dx = off[0], dz = off[1];
            int ccx = cx + dx, ccz = cz + dz;
            boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
            double ch = height(state, ccx, ccz);
            StraitCell sc = straitAt(state, ccx, ccz, ch);
            if (outer && ch < SEA && sc == null) continue;
            HCell c = cell(state, ccx, ccz);
            if (!c.river && !c.wash && sc == null) continue;
            if (outer && c.wash && !c.river && sc == null) continue;
            for (Piece pc : cellPieces(state, ccx, ccz)) {
                if (dx != 0 || dz != 0) {
                    double pad = Math.max(1.000001 * (pc.vMaxBound + pc.pl.amax), Math.max(pc.wMax, pc.wetReach0) + 128.0);
                    if (pc.bMaxX + pad < cMinX || pc.bMinX - pad > cMaxX || pc.bMaxZ + pad < cMinZ || pc.bMinZ - pad > cMaxZ) continue;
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
        double hCell = height(state, ccx, ccz);
        StraitCell scCell = straitAt(state, ccx, ccz, hCell);
        HCell c = cell(state, ccx, ccz);
        if (!c.river && !c.wash && scCell == null) {
            if (state.cellPieces.size() > CACHE_MAX) state.cellPieces.clear();
            state.cellPieces.put(ck, NO_PIECES);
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
            addPiece(state, list, inX, inZ, ccX, ccZ, outX, outZ, SEA, SEA, SEA, scCell.q, scCell.q, scCell.q, false, sc, EST_LAKE, 0, null, true);
            Piece[] p = list.toArray(NO_PIECES);
            if (state.cellPieces.size() > CACHE_MAX) state.cellPieces.clear();
            state.cellPieces.put(ck, p);
            return p;
        }
        boolean wash = c.wash && !c.river;
        double ccX = cellCenter(ccx), ccZ = cellCenter(ccz);
        double lvC = wash ? height(state, ccx, ccz) : c.level;
        double qC = Math.max(0, c.q);
        // 下游端
        double outX = ccX, outZ = ccZ, lvOut = lvC, qOut = qC;
        double est = 0;   // 0080m 河口展宽系数（入海/入湖段：宽 ×(1 + est·t²)）
        if (c.dir >= 0 && c.dir <= 7) {
            int dnx = ccx + NEIGHBORS[c.dir][0], dnz = ccz + NEIGHBORS[c.dir][1];
            outX = 0.5 * (ccX + cellCenter(dnx));
            outZ = 0.5 * (ccZ + cellCenter(dnz));
            if (!wash) {
                HCell dn = cell(state, dnx, dnz);
                if (dn.river) {
                    lvOut = midLevel(state, lvC, dn.level, ccx, ccz, c.dir, 0.5 * (qC + Math.max(0, dn.q)));
                } else if (!dn.lake && dn.dir < 0) {
                    outX = cellCenter(dnx) + 0.48 * (cellCenter(dnx) - ccX);
                    outZ = cellCenter(dnz) + 0.48 * (cellCenter(dnz) - ccZ);
                    lvOut = Math.min(lvC, SEA);
                    est = EST_SEA;
                } else if (dn.lake && !dn.dryLake) {
                    est = EST_LAKE;
                }
            }
        }
        // 上游端（可能多条：各支流一段）；无上游 → 从格心起；外流湿湖溢流至此 → 从湖心起（0063j 湖-河接触）
        int nPieces = 0, nIn = 0;
        double[][] ins = new double[8][];   // 0080i：{inX, inZ, lvIn, qIn, 上游格 q}
        for (int u = -1; u < 8; u++) {
            double inX, inZ, lvIn, qIn;
            if (u < 0) {
                int lk = findSpillingLakeNeighbor(state, ccx, ccz);
                if (lk < 0) continue;
                inX = cellCenter(ccx - NEIGHBORS[lk][0]);
                inZ = cellCenter(ccz - NEIGHBORS[lk][1]);
                lvIn = lvC;
                qIn = qC;
            } else {
                if ((d8InMask(state, ccx, ccz) & (1 << u)) == 0) continue;
                int ux = ccx - NEIGHBORS[u][0], uz = ccz - NEIGHBORS[u][1];   // 邻格 u 沿方向 u 流入本格
                HCell up = cell(state, ux, uz);   // 按需求解并读最新状态（CELLS 有记忆，不缓存其派生量）
                if ((!up.river && !up.wash) || up.dir != u) continue;
                inX = 0.5 * (ccX + cellCenter(ux));
                inZ = 0.5 * (ccZ + cellCenter(uz));
                qIn = Math.max(0, up.q);   // 0080o：格边界流量 = 上游格自身流量
                lvIn = wash || !up.river || Double.isNaN(up.level) ? lvC : midLevel(state, up.level, lvC, ux, uz, u, 0.5 * (qC + qIn));
                ins[nIn++] = new double[]{inX, inZ, lvIn, qIn, Math.max(0, up.q)};
                continue;
            }
            nPieces++;
            addPiece(state, list, inX, inZ, ccX, ccZ, outX, outZ, lvIn, lvC, lvOut, qIn, qC, qOut, wash, c, est, 0, null, false);
        }
        if (nIn > 0) {
            java.util.Arrays.sort(ins, 0, nIn, (p, q) -> Double.compare(q[4], p[4]));
            double[] m = ins[0];
            double[] joins = new double[nIn];
            double[] tmp = new double[2];
            double qTrib = 0;
            for (int k = 1; k < nIn; k++) {
                double[] tr = ins[k];
                double p1x = tr[0] + 0.5 * (ccX - tr[0]), p1z = tr[1] + 0.5 * (ccZ - tr[1]);
                closestOnQuad(p1x, p1z, m[0], m[1], ccX, ccZ, outX, outZ, tmp);
                double tj = Math.max(JOIN_MIN, Math.min(JOIN_MAX, tmp[1] + JOIN_LEAD));
                for (int guard = 0; guard < 8; guard++) {   // 汇合点彼此错开
                    boolean clash = false;
                    for (int j = 1; j < k; j++) if (Math.abs(joins[j] - tj) < JOIN_SEP) { clash = true; break; }
                    if (!clash) break;
                    tj = tj + JOIN_SEP <= JOIN_MAX ? tj + JOIN_SEP : JOIN_MIN + (tj + JOIN_SEP - JOIN_MAX);
                }
                joins[k] = tj;
                qTrib += tr[4];
            }
            double[] jn = nIn > 1 ? new double[2 * (nIn - 1)] : null;
            for (int k = 1; k < nIn; k++) { jn[2 * (k - 1)] = joins[k]; jn[2 * (k - 1) + 1] = ins[k][4]; }
            double qM = m[3], qEnd = Math.max(qM, qC - qTrib);
            nPieces++;
            addPiece(state, list, m[0], m[1], ccX, ccZ, outX, outZ, m[2], lvC, lvOut, qM, qM, qEnd, wash, c, est, 0, jn, false);
            addDelta(state, list, m[0], m[1], ccX, ccZ, outX, outZ, m[2], lvC, lvOut, qM, qM, qEnd, est, wash, c, jn);
            Poly mainPoly = poly(state, m[0], m[1], ccX, ccZ, outX, outZ, qM, qM, qEnd, est, wash, c.q, 0, jn);
            for (int k = 1; k < nIn; k++) {
                double[] tr = ins[k];
                double p1x = tr[0] + 0.5 * (ccX - tr[0]), p1z = tr[1] + 0.5 * (ccZ - tr[1]);
                double tj = joins[k];
                double a0 = (1 - tj) * (1 - tj), a1 = 2 * tj * (1 - tj), a2 = tj * tj;
                double[] jp = polyAt(mainPoly, tj);
                double jx = jp[0], jz = jp[1];
                double lvJ = Double.isNaN(m[2]) || Double.isNaN(lvC) || Double.isNaN(lvOut) ? lvC : a0 * m[2] + a1 * lvC + a2 * lvOut;
                double lvT = Double.isNaN(tr[2]) || Double.isNaN(lvJ) ? lvJ : Math.max(lvJ, 0.5 * (tr[2] + lvJ));
                nPieces++;
                addPiece(state, list, tr[0], tr[1], p1x, p1z, jx, jz,
                                tr[2], lvT, lvJ, tr[4], tr[4], tr[4], wash, c, 0, 1, null, false);
            }
        }
        if (nPieces == 0) {   // 源头：从格心起（退化贝塞尔 = 直线 格心→下游中点）
            addPiece(state, list, ccX, ccZ, ccX, ccZ, outX, outZ, lvC, lvC, lvOut, qC, qC, qOut, wash, c, est, 0, null, false, !wash);
            addDelta(state, list, ccX, ccZ, ccX, ccZ, outX, outZ, lvC, lvC, lvOut, qC, qC, qOut, est, wash, c, null);
        }
        Piece[] p = list.isEmpty() ? NO_PIECES : list.toArray(NO_PIECES);
        if (state.cellPieces.size() > CACHE_MAX) state.cellPieces.clear();
        state.cellPieces.put(ck, p);
        return p;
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
        if (st.d8in.size() > CACHE_MAX) st.d8in.clear();   // 纯函数缓存，清空只影响性能
        st.d8in.put(k, mask);
        return mask;
    }

    /** 候选河段（二次贝塞尔 P0→控制 P1→P2）：比现有最近者更近则构造 Channel。水位/流量沿段同式二次混合（段端与相邻段一致）。 */
    private static Channel consider(State st, Channel best, double wx, double wz, double x, double z, Piece pc, double[] out, double[] h1box, boolean coarse) {
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        double l0 = pc.l0, l1 = pc.l1, l2 = pc.l2, q0 = pc.q0, q1 = pc.q1, q2 = pc.q2, est = pc.est;
        boolean wash = pc.wash;
        HCell c = pc.c;
        double[] jn = pc.jn;
        Poly pl = pc.pl;
        if (pieceSink != null) pieceSink.accept(new Object[]{pl, wash, new double[]{q0, q1, q2, est}, jn});
        // 包围盒剪枝（折线包围盒已含蜿蜒偏移）。0080g：保留最佳与次佳两段；0080i：按 norm = 距离/谷半宽 排序，阈值是次佳者的 norm
        double thr = kthNorm(best);
        double wMax = pc.wMax, dMax = pc.dMax, vMaxBound = pc.vMaxBound;
        double maxD0 = thr * (vMaxBound + pl.amax);
        double ubx = Math.max(0, Math.max(pc.bMinX - wx, wx - pc.bMaxX));
        double ubz = Math.max(0, Math.max(pc.bMinZ - wz, wz - pc.bMaxZ));
        if (ubx * ubx + ubz * ubz >= maxD0 * maxD0) return best;
        // 折线上最近点：分块包围盒早筛（先扫最近块收紧 bd2，再跳过更远块；等距按索引序保位一致）
        int bi = closestOnPoly(pl, wx, wz, out);
        double d = Math.sqrt(out[0]), bu = out[1];
        double[] xs = pl.xs, zs = pl.zs;
        int n = xs.length;
        // 起步折线段独立的上游退后加距：按干旱峡谷权重连续调节纵向收敛速率 kBack = 2.5 - 1.1*arid，防下游低段跨瀑布口倒灌掏穿上游河床且不切陡墙
        double kBack = 2.5 - 1.1 * pc.arid;
        if (bi == 0 && bu <= 1e-6 && n >= 2) {
            double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
            double pl0 = Math.hypot(px0, pz0);
            if (pl0 > 1e-6) {
                double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                if (backD > 0) {
                    double dPen = Math.hypot(d, kBack * backD);
                    double best2 = dPen * dPen;
                    int altBi = bi;
                    double altBu = bu;
                    int nSeg = n - 1;
                    int chunks = pl.chunks;
                    for (int g = 0; g < chunks; g++) {
                        double gx = wx < pl.cMinX[g] ? pl.cMinX[g] - wx : (wx > pl.cMaxX[g] ? wx - pl.cMaxX[g] : 0.0);
                        double gz = wz < pl.cMinZ[g] ? pl.cMinZ[g] - wz : (wz > pl.cMaxZ[g] ? wz - pl.cMaxZ[g] : 0.0);
                        if (gx * gx + gz * gz >= best2) continue;
                        int k0 = Math.max(1, g * POLY_CHUNK), k1 = Math.min(nSeg, (g + 1) * POLY_CHUNK);
                        for (int k = k0; k < k1; k++) {
                            double ax = xs[k], az = zs[k];
                            double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                            double sl2 = ex * ex + ez * ez;
                            double u = sl2 <= 0 ? 0 : Math.max(0, Math.min(1, ((wx - ax) * ex + (wz - az) * ez) / sl2));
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
        double vDenom = vMaxBound + pl.amax;
        if (d / vDenom >= thr) {
            double qbx = Math.max(0, Math.max(pc.qMinX - wx, wx - pc.qMaxX));
            double qbz = Math.max(0, Math.max(pc.qMinZ - wz, wz - pc.qMaxZ));
            double qLim = maxD0 + 1e-6;
            if (qbx * qbx + qbz * qbz >= qLim * qLim) return best;
        }
        closestOnQuad(wx, wz, p0x, p0z, p1x, p1z, p2x, p2z, out);
        double vd = out[0], tv = out[1];
        double behindWeight = 0.0;
        // 禁止河段自起点 p0 向后方（上游）无界放射宽阔谷底/海口碗坑：越过 p0 起步切线往上游退时按 kBack 纵向上坡收敛
        if (tv <= 1e-6) {
            double tx0 = p1x - p0x;
            double tz0 = p1z - p0z;
            double tl0 = Math.hypot(tx0, tz0);
            if (tl0 < 1e-6) { tx0 = p2x - p0x; tz0 = p2z - p0z; tl0 = Math.hypot(tx0, tz0); }
            if (tl0 > 1e-6) {
                double back = ((p0x - wx) * tx0 + (p0z - wz) * tz0) / tl0;
                if (back > 0) {
                    vd = Math.hypot(vd, kBack * back);
                    behindWeight = sstep01((back - 6.0) / 16.0);
                }
            }
        }
        if (Math.min(d, vd) / vDenom >= thr) return best;
        double h1q = h1(h1box, x, z);
        double vMax = Math.min(VALLEY_MAX, 1 + BANK_W * 4 + (FP_W + 1) * wMax + Math.max(PLAIN_RUN, Math.max(0, h1q - SEA) / V_SLOPE));
        if (pc.canFjord) {
            vMax = Math.max(vMax, Math.max(3.2 * wMax + Math.max(dMax / 0.649, Math.max(0, h1q - SEA) / 0.6), FJORD_MIN_HALF));
        }
        if (Math.min(d, vd) / (vMax + pl.amax) >= thr) return best;
        double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
        double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double sgx = pl.xs[bi + 1] - pl.xs[bi], sgz = pl.zs[bi + 1] - pl.zs[bi];
        double cpx = pl.xs[bi] + sgx * bu, cpz = pl.zs[bi] + sgz * bu;
        double side = sgx * (wz - cpz) - sgz * (wx - cpx);                  // 左正
        double kap = pl.kap[bi] + (pl.kap[bi + 1] - pl.kap[bi]) * bu;     // 有符号曲率（左弯正）
        Channel ch = new Channel();
        ch.relief = 1 - ((1 - t) * (1 - t) * pl.lw0 + 2 * t * (1 - t) * pl.lw1 + t * t * pl.lw2);
        ch.dist = d;
        ch.vdist = vd;
        ch.belt = pl.amax;
        ch.upX = p0x;
        ch.upZ = p0z;
        ch.behindWeight = behindWeight;
        if (wash) {
            // 0064 干河床：窄浅刻床，无水
            ch.wash = true;
            ch.width = WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0, c.q));
            ch.vwidth = ch.width;
            ch.depth = 0.9 + 0.4 * Math.sqrt(Math.max(0, c.q));
            ch.level = a0 * l0 + a1 * l1 + a2 * l2;
            ch.vlevel = ch.level;
            return finish(best, ch, h1q, thr);
        }
        double q = qAt(t, q0, q1, q2, jn);
        // 0064 NaN 兜底：任一端水位 NaN 时退到格水位/格高
        double lv, vlvRaw, vlvFj;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = !Double.isNaN(l1) ? l1 : height(st, cellX(p1x), cellZ(p1z));
            vlvRaw = lv;
            vlvFj = lv;
        } else {
            double b0 = (1 - tv) * (1 - tv), b1 = 2 * tv * (1 - tv), b2 = tv * tv;
            vlvFj = b0 * l0 + b1 * l1 + b2 * l2;
            if (pc.fallDrop > 0) {
                double tf = pc.fallT, hw = pc.fallHw, hwV = pc.fallHwV;
                double tw = 0.25 * t + 0.75 * sstep01((t - (tf - hw)) / (2.0 * hw));
                double a0w = (1 - tw) * (1 - tw), a1w = 2 * tw * (1 - tw), a2w = tw * tw;
                lv = a0w * l0 + a1w * l1 + a2w * l2;
                double tvW = 0.30 * tv + 0.70 * sstep01((tv - (tf - hwV)) / (2.0 * hwV));
                double b0w = (1 - tvW) * (1 - tvW), b1w = 2 * tvW * (1 - tvW), b2w = tvW * tvW;
                vlvRaw = b0w * l0 + b1w * l1 + b2w * l2;
            } else {
                lv = a0 * l0 + a1 * l1 + a2 * l2;
                vlvRaw = vlvFj;
            }
        }
        // 0080m 河口展宽；0080u 改按真实入海点：入海前 ~200 格内平滑展成喇叭口，最宽处在海岸线上。
        // 原按段参数 (1+est·t²)，最宽处在已伸进海里的段尾，海里的河槽又渐隐（0080t）→ 河口展宽看不见（用户"河流在河口对地形的作用没有体现出来"）
        double fw, fwV, endFade = 1.0;
        if (!Double.isNaN(pc.tMouth)) {
            double segLen = Math.max(1.0, pl.arcLen);
            // 0080w：沿真实入海口射线做欧氏平滑渐隐，避免大蜿蜒河段在远侧谷壁因最近参数 t 跨中轴跳变切出断崖
            double fanLen = 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, c.q))) + pl.amax + 36.0;
            double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
            if (proj > fanLen) {
                double gSea = sstep01((tv - (pc.tMouth - 0.22)) / 0.14);
                endFade = 1.0 - gSea * sstep01((proj - fanLen) / 96.0);
                if (endFade <= 1e-4) return best;
            }
            double dT = Math.min(0.5, 200.0 / segLen);
            fw = 1 + EST_SEA * sstep01((t - (pc.tMouth - dT)) / dT);
            fwV = 1 + EST_SEA * sstep01((tv - (pc.tMouth - dT)) / dT);
        } else {
            fw = 1 + est * t * t;
            fwV = 1 + est * tv * tv;
        }
        double w0 = Discharge.halfWidth(q);   // 0123 与小溪同一定律
        double w0V = Discharge.halfWidth(qAt(tv, q0, q1, q2, jn));
        // 0108 宽度沿程变化：弯道越急越宽（曲率 × 半宽 0.04→0.24 渐起，最多 +35%）+ 沿河 λ120 固定波长 ±~15%——原同一段河从头到尾等宽，像管子
        double bendW = 1 + 0.35 * sstep01((Math.abs(kap) * w0 - 0.04) / 0.2);
        double dpT = 0, longPool = 0, poolWid = 0, poolWidV = 0;
        if (pc.fallDrop > 0) {
            double tfPool = pc.fallPoolT;
            dpT = (t - tfPool) / 0.045;
            double qPool = dpT > -1.0 && dpT < 1.0 ? 1.0 - dpT * dpT : 0.0;
            longPool = qPool * qPool;
            poolWid = pc.poolWidthMax * longPool;
            double dpTV = (tv - tfPool) / 0.045;
            double qPoolV = dpTV > -1.0 && dpTV < 1.0 ? 1.0 - dpTV * dpTV : 0.0;
            double longPoolV = qPoolV * qPoolV;
            poolWidV = pc.poolWidthMax * longPoolV;
            ch.fallSteep = 1.0 - sstep01((Math.abs(t - pc.fallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
        }
        ch.vwidth = w0V * fwV * 1.15;   // 谷底与峡湾宽度按平滑基宽定，不随局部瀑布潭 poolWidV 外鼓跳变
        ch.vlevel = vlvRaw;
        ch.segSlope = pc.segSlope;
        ch.depth = Discharge.depth(q);
        ch.level = lv;
        ch.arid = pc.arid;
        double sInc0 = Math.max(ch.fallSteep, sstep01((pc.segSlope - 0.012) / 0.036));
        double seaRamp0 = sstep01((h1q - SEA - 1.0) / 3.0);
        double cap0 = Math.max(h1q - Math.max(0.95 * seaRamp0, 0.2 + 0.8 * ch.relief) - 0.95 * sInc0 * seaRamp0, SEA);
        double lvPoint0 = seaSnap(!Double.isNaN(lv) && lv > cap0 ? cap0 : lv);
        double vlvSnap0 = Double.isNaN(ch.vlevel) ? lvPoint0 : seaSnap(Math.min(ch.vlevel, cap0));
        double wub = Math.max(w0 * fw * bendW * 1.15 + poolWid, ch.vwidth);
        double fpWMax = pl.amax + Math.max(1.0, wub) + 9.0 + FP_W * wub;
        double cut0 = Math.max(0, h1q - vlvSnap0 - FP_RISE * ch.relief);
        double kCan0 = canyon(ch, cut0);
        double slp0 = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * kCan0;
        double vBound = Math.min(VALLEY_MAX, fpWMax + Math.max(2, Math.max(cut0 / slp0, PLAIN_RUN * sstep01(cut0 / 1.5))));
        if (pc.canFjord) {
            double lvMinBound = Math.max(SEA, lvPoint0 - 24.0);
            vBound = Math.max(vBound, pl.amax + Math.max(wub + wub * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1q - lvMinBound) / 0.6), FJORD_MIN_HALF));
        }
        if (Math.min(d, vd) / vBound >= thr) return best;
        double varW = 1 + 0.3 * Math.max(-0.5, Math.min(0.5, com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0x81D7L, cpx, cpz, 120, 2, 0.5)));
        double headScale = pc.isHead ? (0.42 + 0.58 * sstep01(t / 0.45)) : 1.0;
        double hwFloor = pc.isHead ? (1.8 + (Discharge.HW0 - 1.8) * sstep01(t / 0.45)) : Discharge.HW0;
        ch.width = Math.max(hwFloor, w0 * fw * bendW * varW * headScale) + poolWid;
        double capEff = cap0;
        double slopeIncEff = sInc0;
        double bankEdge = Math.max(1.0, ch.width) + 1.5;
        if (!coarse && !wash && d <= bankEdge + 16.0) {
            double[] co = cmemo(st).crossOut;
            pc.crossMinAndSlopeAt(st, bi, bu, co);
            double hCross = co[0];
            double locSlope = Math.max(pc.segSlope, co[1]);
            double sInc = Math.max(ch.fallSteep, sstep01((locSlope - 0.012) / 0.036));
            double seaRampC = sstep01((hCross - SEA - 1.0) / 3.0);
            double capC = Math.max(hCross - Math.max(0.95 * seaRampC, 0.2 + 0.8 * ch.relief) - 0.95 * sInc * seaRampC, SEA);
            capC = Math.max(capC, cap0 - 24.0);
            double fade = 1.0 - sstep01((d - bankEdge) / 16.0);
            if (capC < capEff) {
                capEff = cap0 + (capC - cap0) * fade;
            }
            slopeIncEff = sInc0 + (sInc - sInc0) * fade;
        }
        ch.slopeInc = slopeIncEff;
        double lvSnap0 = seaSnap(!Double.isNaN(lv) && lv > capEff ? capEff : lv);
        if (longPool > 0.0) {
            double uTrans = d / Math.max(1.0, ch.width);
            if (uTrans < 1.0) {
                double halfEllip = Math.sqrt(Math.max(0.0, 1.0 - dpT * dpT - uTrans * uTrans));
                ch.depth += pc.poolDepthMax * halfEllip;
            }
        }
        ch.fj = computeFjord(pc, x, z, vlvFj, h1q, coarse);   // 0062 湿润冷岸峡湾 + 雪线湿润高山冰川 U 谷；按无瀑布步阶中线水位 vlvFj 平滑渐变
        ch.rawLevel = lv;
        ch.level = lvSnap0;
        ch.vlevel = vlvSnap0;
        double rawNorm = Math.min(ch.dist, ch.vdist) / valleyHalfWidth(ch, h1q);
        ch.endFade = endFade;
        ch.norm = endFade < 1.0 && rawNorm < 1.0 ? rawNorm + (1.0 - rawNorm) * (1.0 - endFade) : rawNorm;
        if (ch.norm >= thr) return best;
        ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz;
        return insertTopK(best, ch);
    }

    private static double computeFjord(Piece pc, double x, double z, double vlvRaw, double h1q, boolean coarse) {
        boolean needCoastal = vlvRaw < SEA + 50.0;
        boolean needAlpine = pc.canFjord && vlvRaw > SEA + 26;
        if (!needCoastal && !needAlpine) return 0.0;
        double smFj;
        double tFj;
        if (coarse) {
            smFj = h1q;
            if (!(smFj > 64.5)) needCoastal = false;
            if (!(smFj > 140.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
            tFj = MacroClimate.temperature(x, z);
            if (!(tFj < -0.5)) needCoastal = false;
            if (!(tFj < 2.5)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
        } else {
            tFj = MacroClimate.temperatureAtHeight(x, z, h1q);
            if (!(tFj < -0.5)) needCoastal = false;
            if (!(tFj < 2.5)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
            smFj = MacroClimate.smoothedHeight(x, z);
            if (!(smFj > 64.5)) needCoastal = false;
            if (!(smFj > 140.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
        }
        double pFj = MacroClimate.precipitation(x, z);
        double coastalFj = !needCoastal ? 0.0
            : sstep01((SEA + 50.0 - vlvRaw) / 28.0) * sstep01((-0.5 - tFj) / 2.5)
              * sstep01((pFj - 0.14) / 0.10) * sstep01((smFj - 64.5) / 8.0);
        double alpineGlac = !needAlpine ? 0.0
            : 0.85 * sstep01((vlvRaw - (SEA + 26)) / 18) * sstep01((2.5 - tFj) / 4.5)
              * sstep01((pFj - 0.22) / 0.14) * sstep01((smFj - 140.0) / 45.0);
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
        long k = Double.doubleToLongBits(p0x) * 31 + Double.doubleToLongBits(p0z);
        k = k * 31 + Double.doubleToLongBits(p1x); k = k * 31 + Double.doubleToLongBits(p1z);
        k = k * 31 + Double.doubleToLongBits(p2x); k = k * 31 + Double.doubleToLongBits(p2z);
        k = k * 31 + Double.doubleToLongBits(q0); k = k * 31 + Double.doubleToLongBits(q1); k = k * 31 + Double.doubleToLongBits(q2);
        k = k * 31 + Double.doubleToLongBits(est); k = k * 31 + (wash ? 1 : 0); k = k * 31 + taper;
        if (jn != null) for (double v : jn) k = k * 31 + Double.doubleToLongBits(v);
        Poly cached = st.poly.get(k);
        if (cached != null) return cached;
        double len = Math.hypot(p1x - p0x, p1z - p0z) + Math.hypot(p2x - p1x, p2z - p1z);
        // 点距随河宽：最细一层半波长 ~12 倍半宽，点距取其 1/4（夹在 POLY_STEP..12）——大河少点（W5 冷启动余量）
        double wq = Discharge.halfWidth(Math.max(q0, Math.max(q1, q2)) + jnSum(jn));
        double step = Math.max(POLY_STEP, Math.min(12, MEANDER_PER_W * wq / 4));
        int n = Math.max(8, Math.min(200, (int) (len / step)));
        double[] xs = new double[n + 1], zs = new double[n + 1], ts = new double[n + 1], kap = new double[n + 1];
        double ax = p0x - 2 * p1x + p2x, az = p0z - 2 * p1z + p2z, bvx = 2 * (p1x - p0x), bvz = 2 * (p1z - p0z);
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        // 平原系数只在两端与控制点求、二次插值（公共端点处与相邻段同值 → 连续；逐点求 4 次平滑面是冷启动大头）
        double lw0 = lowland(p0x, p0z), lw1 = lowland(p1x, p1z), lw2 = lowland(p2x, p2z);
        double amax = 0;
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n, a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
            double bx = ax * t * t + bvx * t + p0x, bz = az * t * t + bvz * t + p0z;
            double tgx = 2 * ax * t + bvx, tgz = 2 * az * t + bvz, tl = Math.hypot(tgx, tgz);
            if (tl < 1e-9) { tgx = p2x - p0x; tgz = p2z - p0z; tl = Math.max(1e-9, Math.hypot(tgx, tgz)); }
            double q = Math.max(0, qAt(t, q0, q1, q2, jn));
            double w = (wash ? WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0, cq)) : Discharge.halfWidth(q)) * (1 + est * t * t);
            // taper 2（三角洲汊道）0080o 起两端都收：末端在海里，带着蜿蜒偏移会被横推到岸上 → 汊道在离海几十格处断头
            double tf = taper == 1 ? 1 - sstep01((t - 0.6) / 0.4) : taper == 2 ? sstep01(t / 0.4) * (1 - sstep01((t - 0.6) / 0.4)) : 1;
            double nx = -tgz / tl, nz = tgx / tl;
            double lat = meanderOffset(st, bx, bz, w) * (a0 * lw0 + a1 * lw1 + a2 * lw2) * tf;
            double btl = Math.hypot(2 * ax * t + bvx, 2 * az * t + bvz);
            if (btl > 1.0) {
                double kapB = (tgx * (2 * az) - tgz * (2 * ax)) / (btl * btl * btl);
                double prod = lat * kapB;
                if (prod > 0.60) {
                    double iw = sstep01(t / 0.15) * (1.0 - sstep01((t - 0.85) / 0.15));
                    double latLim = 0.60 / kapB;
                    lat += (latLim - lat) * iw;
                }
            }
            amax = Math.max(amax, Math.abs(lat));
            xs[i] = bx + nx * lat;
            zs[i] = bz + nz * lat;
            ts[i] = t;
            minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]); minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
        }
        double arcLen = 0;
        for (int i = 1; i < n; i++) {   // 离散有符号曲率（左弯正）与真实弧长
            double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
            double l1 = Math.hypot(ex1, ez1), l2 = Math.hypot(ex2, ez2);
            arcLen += l1;
            if (i == n - 1) arcLen += l2;
            kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
        }
        if (n == 1) arcLen = Math.hypot(xs[1] - xs[0], zs[1] - zs[0]);
        kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
        Poly pl = new Poly();
        pl.xs = xs; pl.zs = zs; pl.ts = ts; pl.kap = kap;
        pl.minX = minX; pl.maxX = maxX; pl.minZ = minZ; pl.maxZ = maxZ; pl.amax = amax;
        pl.lw0 = lw0; pl.lw1 = lw1; pl.lw2 = lw2;
        pl.arcLen = Math.max(1.0, arcLen);
        int chunks = (n + POLY_CHUNK - 1) / POLY_CHUNK;
        pl.chunks = chunks;
        pl.cMinX = new double[chunks]; pl.cMaxX = new double[chunks];
        pl.cMinZ = new double[chunks]; pl.cMaxZ = new double[chunks];
        for (int g = 0; g < chunks; g++) {
            int i0 = g * POLY_CHUNK, i1 = Math.min(n, i0 + POLY_CHUNK);
            double c0x = Double.MAX_VALUE, c1x = -Double.MAX_VALUE, c0z = Double.MAX_VALUE, c1z = -Double.MAX_VALUE;
            for (int i = i0; i <= i1; i++) {
                double xi = xs[i], zi = zs[i];
                if (xi < c0x) c0x = xi;
                if (xi > c1x) c1x = xi;
                if (zi < c0z) c0z = zi;
                if (zi > c1z) c1z = zi;
            }
            pl.cMinX[g] = c0x; pl.cMaxX[g] = c1x; pl.cMinZ[g] = c0z; pl.cMaxZ[g] = c1z;
        }
        if (st.poly.size() > CACHE_MAX) st.poly.clear();
        st.poly.put(k, pl);
        return pl;
    }

    /** 0080o 沿段流量：二次插值 + 各并入点（jn = {t, 支流流量, …}）处平滑台阶。 */
    static double qAt(double t, double q0, double q1, double q2, double[] jn) {
        double q = (1 - t) * (1 - t) * q0 + 2 * t * (1 - t) * q1 + t * t * q2;
        if (jn != null) for (int i = 0; i + 1 < jn.length; i += 2) q += jn[i + 1] * sstep01((t - jn[i]) / JOIN_RAMP + 0.5);
        return q;
    }

    static double jnSum(double[] jn) {
        double s = 0;
        if (jn != null) for (int i = 1; i < jn.length; i += 2) s += jn[i];
        return s;
    }

    static final double JOIN_RAMP = 0.08;   // 0080o 并入点流量台阶的过渡长度（段参数）

    /** 工具钩子（水文图按游戏同一几何画河线）：非空时每个候选河段交出 {Poly, wash, {q0,q1,q2,est}, jn}。游戏内恒为 null。 */
    static java.util.function.Consumer<Object[]> pieceSink;

    static final int POLY_CHUNK = 8;

    static final class Poly {
        double[] xs, zs, ts, kap;
        double[] cMinX, cMaxX, cMinZ, cMaxZ;
        int chunks;
        double minX, maxX, minZ, maxZ, amax, lw0, lw1, lw2, arcLen;
    }

    private static int closestOnPoly(Poly pl, double wx, double wz, double[] out) {
        double[] xs = pl.xs, zs = pl.zs;
        int nSeg = xs.length - 1, bi = 0;
        double bd2 = Double.MAX_VALUE, bu = 0;
        int chunks = pl.chunks;
        if (chunks <= 2) {
            for (int k = 0; k < nSeg; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double sl2 = ex * ex + ez * ez;
                double u = sl2 <= 0 ? 0 : Math.max(0, Math.min(1, ((wx - ax) * ex + (wz - az) * ez) / sl2));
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
            double sl2 = ex * ex + ez * ez;
            double u = sl2 <= 0 ? 0 : Math.max(0, Math.min(1, ((wx - ax) * ex + (wz - az) * ez) / sl2));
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
                double sl2 = ex * ex + ez * ez;
                double u = sl2 <= 0 ? 0 : Math.max(0, Math.min(1, ((wx - ax) * ex + (wz - az) * ez) / sl2));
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

    /** 蜿蜒偏移：几层固定格距的值噪声，权重按河宽挑（见 poly）。 */
    static double meanderOffset(State st, double x, double z, double w) {
        double pref = MEANDER_PER_W * w, sum = 0, gs = 0;
        for (int k = 0; k < MW_K.length; k++) {
            double u = Math.log(MW_K[k] / pref);
            double g = Math.exp(-u * u / (2 * 0.6 * 0.6));
            if (g < 0.05) continue;   // 权重很小的层不算
            // 0080o：梯度噪声在每个格点处为 0，一个格距内正负各摆一次——半波长 ≈ 格距/2，比设计（≈ 格距）紧一倍，
            // 细河摆幅 ~15 格、半波长 ~12 格 → 锯齿。格点间距取 2 倍 MW_K，半波长回到 ≈ MW_K
            sum += g * MW_K[k] * gradNoise(st.seed ^ (0x3EA1L + 0x9E37L * k), x, z, 2 * MW_K[k]);
            gs += g;
        }
        // 细河摆幅按河宽收（半宽 < MEANDER_FULL_W 时线性减到 0.4 倍）：最细一层格距 24，摆幅 ~20 格对 2–3 格宽的溪太大，弯成锯齿
        return gs < 1e-9 ? 0 : MEANDER_REL * Math.min(1, 0.4 + 0.6 * w / MEANDER_FULL_W) * sum / gs;
    }

    /** 平原系数：1/(1 + 坡度/MEANDER_FLAT)，坡度按平滑面（512 尺度，连续）。 */
    static double lowland(double x, double z) {
        double gx = MacroClimate.smoothedHeight(x + 256, z) - MacroClimate.smoothedHeight(x - 256, z);
        double gz = MacroClimate.smoothedHeight(x, z + 256) - MacroClimate.smoothedHeight(x, z - 256);
        return Math.max(MEANDER_MTN_MIN, 1.0 / (1.0 + Math.hypot(gx, gz) / 512.0 / MEANDER_FLAT));
    }

    static final double[] MW_K = {24, 48, 96, 192, 384};   // 0080n 蜿蜒噪声格距（≈ 半波长）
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
        double s = 0;
        if (side * kap > 0) s = Math.min(1, Math.abs(kap) * SHOAL_R);        // 弯道内侧（0080n：按蜿蜒折线的真实曲率）
        double n = 0.5 + 0.5 * valueNoise(st.seed ^ 0x5A0AL, ptx, ptz, SHOAL_WL);
        s = Math.max(s, sstep01((n - 0.55) / 0.2));                          // 浅滩斑块
        if (lv < SEA + 5.0) s = Math.max(s, 0.8 * sstep01((SEA + 5.0 - lv) / 4.0));   // 低平近海随水位连续渐变，免硬台阶断滩
        return s;
    }

    static double sstep01(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    static final double ARID_P0 = 0.22, ARID_P1 = 0.40;   // 0080m：降水 ≤0.22 全干、≥0.40 全湿
    static final double SHOAL_R = 150, SHOAL_WL = 140, BEACH_W = 4, BEACH_WQ = 0.6;   // 0108 点坝滩宽 (BEACH_W + 0.6·半宽)·浅滩度   // 0080l：满滩的弯道半径 / 浅滩斑块尺度 / 滩宽（×shoal）

    private static double h1(double[] box, double x, double z) {
        if (box[0] == Double.NEGATIVE_INFINITY) box[0] = MacroClimate.smoothedHeight(x, z);
        else if (Double.isNaN(box[0])) box[0] = MacroTerrain.height(x, z);
        return box[0];
    }

    /** 0080n 近海河面压向海平面（连续映射：(63,64] → 63，(64,65] → 63..65）。方块世界里水位 63.0x 的河面要占满 y63 一格，
     *  比海面（y62）高一格——河口处这一格河水挨着海，装饰阶段给海列加盖、水漫过盖子 → 悬空水（0080n 实测 9 列，蜿蜒河道过海岸线
     *  的位置与水位沿程插值到 63 的位置不再重合）。压平后最后一段与海齐平，一格落差挪到上游成普通跌水坎。 */
    public static double seaSnap(double l) {
        return l > SEA && l < SEA + 2 ? SEA + 2 * Math.max(0, l - SEA - 1) : l;
    }

    /** 0130 统一刻槽阶段的河槽钩子（河流谷形与河床现已在 finalHeight 阶段给 A3/小湖使用，此处透传）。 */
    public static double carveChannel(double x, double z, double h) {
        return h;
    }

    /** 河面封顶 + 算 norm + 插入前二。
     *  0080g：河面不得高于本列原地形——粗格插值的水位在细地形低洼处可高出地面 15 格以上，谷面只能挖不能填 → 离地水墙。
     *  有效河面 = min(粗格水位, max(原地形−1, 海平面))。0080i 起在这里逐段做（谷半宽依赖河面，排序前就要定）。 */
    private static Channel finish(Channel best, Channel ch, double h1q, double thr) {
        double seaRamp = sstep01((h1q - SEA - 1.0) / 3.0);
        double cap = Math.max(h1q - Math.max(0.95 * seaRamp, 0.2 + 0.8 * ch.relief), SEA);
        ch.rawLevel = ch.level;
        if (!Double.isNaN(ch.level) && ch.level > cap) ch.level = cap;
        ch.level = seaSnap(ch.level);
        ch.vlevel = Double.isNaN(ch.vlevel) ? ch.vlevel : seaSnap(Math.min(ch.vlevel, cap));
        ch.norm = Math.min(ch.dist, ch.vdist) / valleyHalfWidth(ch, h1q);
        if (ch.norm >= thr) return best;
        return insertTopK(best, ch);
    }


    /**
     * 0080m 三角洲汊道：大河（q ≥ DELTA_Q）入海段在段中点分出左右两条汊道，各偏 DELTA_ANG 弧度、同样向海展宽、水位落到海平面。
     * 用户"河流的入海口应该变宽，而且可能形成三角洲"。三角洲平原由 W4 沉积层堆出（略高于海面），汊道从中刻穿。
     */
    private static void addDelta(State st, java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double qOut, double est,
                                 boolean wash, HCell c, double[] jn) {
        double qMouth = qOut + jnSum(jn);
        // 0080w：不再分汊——汊道是两端不蜿蜒的直线段，在三角洲扇上刻出笔直的水道（用户"有的河口还是很锐利"）；三角洲由扇给、主河道穿扇入海
        if (DELTA_BRANCHES_OFF) return;
        if (wash || est != EST_SEA || qMouth < DELTA_Q) return;
        // 分汊点靠近格心（t=0.3，多在陆上）：入海段一直伸到粗格"海格"里，粗格海岸常比真海岸靠内，段中点已在深水
        double t = 0.3, a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double[] sp = polyAt(poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, qOut, est, false, c.q, 0, jn), t);   // 0080n：主干蜿蜒折线上的点
        double sx = sp[0], sz = sp[1];
        double ls = Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2) ? l1 : a0 * l0 + a1 * l1 + a2 * l2;
        double vx = p2x - sx, vz = p2z - sz;
        for (int sgn = -1; sgn <= 1; sgn += 2) {
            double[] e = branchEnd(st, sx, sz, vx, vz, sgn);
            if (e == null) continue;
            double ex = e[0], ez = e[1];
            addPiece(st, list, sx, sz, 0.5 * (sx + ex), 0.5 * (sz + ez), ex, ez,
                     ls, 0.5 * (ls + SEA), SEA, qMouth * DELTA_QF, qMouth * DELTA_QF, qMouth * DELTA_QF, false, c, est, 2, null, false);
        }
    }

    /**
     * 0080o 汊道终点：主干方向转 ±DELTA_ANG、长 |v|×f。河段几何在扭曲空间，按扭曲空间"转到海里"的终点反解回真实位置可能落在岸上
     * → 汊道在离海几十格处断头（0080o 水文图实证：摆幅一变就落到岸上）。反解后原地形不在海平面 2 格以下就加长（f 到 2），仍不入海不出这条汊道。
     */
    private static double[] branchEnd(State st, double sx, double sz, double vx, double vz, int sgn) {
        long k = Double.doubleToLongBits(sx) * 31 + Double.doubleToLongBits(sz);
        k = k * 31 + Double.doubleToLongBits(vx); k = k * 31 + Double.doubleToLongBits(vz); k = k * 31 + sgn;
        double[] c = st.branchEnd.get(k);
        if (c != null) return c.length == 0 ? null : c;
        double ca = Math.cos(sgn * DELTA_ANG), sa = Math.sin(sgn * DELTA_ANG);
        double rx = vx * ca - vz * sa, rz = vx * sa + vz * ca;
        double[] r = new double[0];
        for (double f = 1; f <= 2.001; f += 0.25) {
            double ex = sx + rx * f, ez = sz + rz * f;
            double px = ex, pz = ez;
            for (int it = 0; it < 8; it++) {   // 反解扭曲 w = p − meander(p)
                double nx = ex + meander(st, px, pz + 7.3), nz = ez + meander(st, px + 11.1, pz);
                px = nx; pz = nz;
            }
            if (MacroTerrain.height(px, pz) < SEA - 2) { r = new double[]{ex, ez}; break; }
        }
        if (st.branchEnd.size() > CACHE_MAX) st.branchEnd.clear();
        st.branchEnd.put(k, r);
        return r.length == 0 ? null : r;
    }

    public static final double DELTA_Q_PUBLIC = 30;               // 给 W4 沉积层用（= DELTA_Q）
    static final double EST_SEA = 2.0, EST_LAKE = 1.0;            // 0080m：入海段到河口宽 ×3、入湖段 ×2
    static final boolean DELTA_BRANCHES_OFF = true;   // 0080w
    static final int MOUTH_STRIDE = 6;                // 0080w 入海点粗扫步长（折线点）
    static final double DELTA_Q = 30, DELTA_ANG = 0.5, DELTA_QF = 0.4;   // 0080m：成三角洲的河口流量 / 汊道偏角 / 汊道流量份额

    static final int TOP_K = 4;   // 0080o：每列保留的河段数（按 norm 升序，经 .second 链起来）

    /** 把候选插入按 norm 升序的前 TOP_K 链（链头 = 最近者）。 */
    private static Channel insertTopK(Channel best, Channel cand) {
        if (best == null) return cand;
        Channel head;
        if (cand.norm < best.norm) {
            cand.second = best;
            head = cand;
        } else {
            Channel p = best;
            while (p.second != null && p.second.norm <= cand.norm) p = p.second;
            cand.second = p.second;
            p.second = cand;
            head = best;
        }
        Channel p = head;
        for (int k = 1; k < TOP_K && p.second != null; k++) p = p.second;
        p.second = null;
        return head;
    }

    /** 链满 TOP_K 时第 K 名的 norm（剪枝阈值），未满仍以 >1 封顶（>1 的段会在 channelAtUncached 被丢弃）。 */
    private static double kthNorm(Channel best) {
        Channel p = best;
        for (int k = 1; k < TOP_K && p != null; k++) p = p.second;
        return p == null ? 1.000001 : Math.min(1.000001, p.norm);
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
        return Math.min(VALLEY_MAX, ch.belt + Math.max(vw + vw * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1 - lv) / 0.6), minHalf));
    }

    /** 保障河谷平底不超过总谷半宽并恒留最小谷坡宽度，避免贴近 VALLEY_MAX 时跳过斜坡形成竖直断崖。 */
    static double clampFloorHalfWidth(double fpW, double valleyW, double cut) {
        double minSlope = cut > 0 ? Math.min(valleyW * 0.45, Math.max(PLAIN_RUN * sstep01(cut / 1.5), cut / V_SLOPE_CANYON)) : 2.0;
        return Math.min(fpW, Math.max(0.0, valleyW - Math.max(2.0, minSlope)));
    }

    static double valleyHalfWidthRiver(Channel ch, double h1) {
        double fpW = floorHalfWidth(ch);
        double cut = Math.max(0, h1 - (Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel) - FP_RISE * ch.relief);
        double k = canyon(ch, cut);
        double slope = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * k;
        double slopeW = Math.max(2, Math.max(cut / slope, PLAIN_RUN * sstep01(cut / 1.5)));
        return Math.min(VALLEY_MAX, fpW + slopeW);
    }

    /** 列到河段（本格心→下游格心）的距离 + 沿段参数。
     *  0061c：侧摆按投影点连续位移（原按段中点分段常数——折线感/方形感来源之一）。
     *  0063h：outlet 格段起点延伸进湖（湖面高于本格的邻湖格心）——否则渠道只画
     *  本格心→下游，湖-河间隔 ~250 格旱带，穿流在图上不可见（像素实证 0% 接触）。 */
    static final double WARP_L_AMP = 70, WARP_L_WL = 5200, WARP_M_AMP = 210, WARP_M_WL = 2200, WARP_S_AMP = 110, WARP_S_WL = 640;

    static double meander(double x, double z) {
        return meander(state(), x, z);
    }

    static double meander(State st, double x, double z) {
        // 0061g/h：双频——大弯 λ2000 + 小弯 λ620；0063j：三频（用户"平地不够弯"）——
        // 平原大摆幅 λ5200 + 中弯 λ2200 + 小弯 λ640，总幅 ≤420（channelAt 3×3 胞窗安全上限）
        double m = WARP_L_AMP * valueNoise(st.seed ^ 0x61ECL, x, z, WARP_L_WL)
             + WARP_M_AMP * valueNoise(st.seed ^ 0x61EAL, x, z, WARP_M_WL)   // 0080i：240→210，总幅 390 + 小尺度蜿蜒（大河 ≤~40）≈ 原 420 胞窗上限
             + WARP_S_AMP * valueNoise(st.seed ^ 0x61EBL, x, z, WARP_S_WL);
        return m * meanderScale(x, z);
    }

    /** 0080k：起伏大处少摆——平原河自由蜿蜒，山区河被谷地夹住；扭曲把河推出粗格谷地、推上高地会切出深峡谷。
     *  按平滑面（512 尺度，连续）坡度：s = 1/(1 + 坡度/MEANDER_SLOPE)，坡度 0.2 时约 0.3。 */
    static double meanderScale(double x, double z) {
        double gx = MacroClimate.smoothedHeight(x + 256, z) - MacroClimate.smoothedHeight(x - 256, z);
        double gz = MacroClimate.smoothedHeight(x, z + 256) - MacroClimate.smoothedHeight(x, z - 256);
        return 1.0 / (1.0 + Math.hypot(gx, gz) / 512.0 / MEANDER_SLOPE);
    }

    static final double MEANDER_SLOPE = 0.08;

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
            TileState ts = st.tiles;
            Double f = ts.fill.get(key(cx, cz));
            if (f != null) lvl = f;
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
        if (ch == null) return 0;
        double t = (ch.norm - 0.6) / 0.4;
        if (t <= 0) return 1;
        if (t >= 1) return 0;
        return 1 - t * t * (3 - 2 * t);
    }

    /** 0132 有水河槽预筛：先查扭曲点是否在最大湿宽 + extraReach 外接框内，再查到折线段的精确距离。 */
    private static boolean mayHitWetChannel(State st, double x, double z, double extraReach) {
        double[] w = warp(st, x, z);
        double wx = w[0], wz = w[1];
        Piece[] win = window(st, cellX(wx), cellZ(wz));
        return mayHitWetChannelInWin(wx, wz, win, extraReach);
    }

    private static boolean mayHitWetChannelInWin(double wx, double wz, Piece[] win, double extraReach) {
        for (Piece pc : win) {
            if (pc.wash) continue;
            double r = Math.max(pc.wMax, pc.wetReach0) + extraReach;
            Poly pl = pc.pl;
            if (wx < pl.minX - r || wx > pl.maxX + r || wz < pl.minZ - r || wz > pl.maxZ + r) continue;
            double r2 = r * r;
            double[] xs = pl.xs, zs = pl.zs;
            int nSeg = xs.length - 1;
            double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
            for (int g = 0, chunks = pl.chunks; g < chunks; g++) {
                if (wx < cMinX[g] - r || wx > cMaxX[g] + r || wz < cMinZ[g] - r || wz > cMaxZ[g] + r) continue;
                int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
                for (int k = k0; k < k1; k++) {
                    double ax = xs[k], az = zs[k], ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                    double l2 = ex * ex + ez * ez;
                    double t = l2 < 1e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) / l2));
                    double dx = wx - (ax + t * ex), dz = wz - (az + t * ez);
                    if (dx * dx + dz * dz <= r2) return true;
                }
            }
        }
        return false;
    }

    private static Channel channelAtIfWetHit(State st, double x, double z, double extraReach) {
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        double sx = qx4 * 0.25, sz = qz4 * 0.25;
        if (sx == x && sz == z) {
            double[] w = warp(st, sx, sz);
            double wx = w[0], wz = w[1];
            Piece[] win = window(st, cellX(wx), cellZ(wz));
            if (!mayHitWetChannelInWin(wx, wz, win, extraReach)) return null;
            Channel r = channelAtUncachedWithWarp(st, sx, sz, wx, wz, win, Double.NaN);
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

    /** 在可能存在干/湿重叠河段（如干河床汇入常流主河）时，优先返回实际含水主槽，与 {@link #waterLevel} 同口径。 */
    private static Channel effectiveChannel(Channel ch) {
        if (ch == null || !ch.wash) return ch;
        for (Channel c = ch.second; c != null; c = c.second) {
            if (!c.wash && c.dist < Math.max(1.0, c.width)) return c;
        }
        return ch;
    }

    /** 0064 公开河槽剖面（MacroErosion 沉积项/探针用）：[dist, width, level, depth, wash(1/0)]，无槽 null。 */
    public static double[] channelProfile(double x, double z) {
        State st = state();
        Channel ch = effectiveChannel(channelAt(st, x, z));
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0, ch.shoal(st)};   // 0108 +浅滩度（点坝）
    }

    /** 0132 是否常流河水柱（与 WaterMask.riverWetColumn 同口径，免 double[] 分配与 shoal 计算）。 */
    public static boolean isRiverWetColumn(double x, double z) {
        for (Channel c = channelAt(state(), x, z); c != null; c = c.second) {
            if (!c.wash && c.dist < Math.max(1.0, c.width)) return true;
        }
        return false;
    }

    /** 0135 瀑布口判定（遍历重叠河段以捕获多河汇流处的次近悬河槽）。 */
    public static boolean isFallLipColumn(double x, double z, double bed) {
        if (bed <= 62.5) return false;
        for (Channel c = channelAt(state(), x, z); c != null; c = c.second) {
            if (c.wash || c.dist > Math.max(1.0, c.width)) continue;
            if (c.level > 63.5 && c.level - bed > c.depth + 3.0) return true;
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
            double vn = sstep01((c.norm - 0.55) / 0.45);
            double red = Math.max(0.0, c.dist - Math.max(1.0, c.width));
            double re = sstep01((red - 12.0) / 58.0) * (1.0 - c.fj);
            double fc = Math.max(vn, re);
            if (fc < minF) minF = fc;
        }
        return minF;
    }

    /** 0132 与 {@link #channelProfile(double, double)} 前 5 项一致，但不计算 {@code shoal}。 */
    public static double[] channelGeom(double x, double z) {
        Channel ch = effectiveChannel(channelAt(state(), x, z));
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0};
    }

    /** 0132 是否存在河槽（免 double[] 分配与 shoal 计算）。 */
    public static boolean hasChannel(double x, double z) {
        return channelAt(state(), x, z) != null;
    }

    /** 0132 到最近河槽中线距离（无河槽 NaN，免 double[] 分配与 shoal 计算）。 */
    public static double channelDist(double x, double z) {
        Channel ch = channelAt(state(), x, z);
        return ch == null ? Double.NaN : ch.dist;
    }

    /** 0132 最近河槽水位（无河槽 NaN，免 double[] 分配与 shoal 计算）。 */
    public static double channelLevel(double x, double z) {
        Channel ch = channelAt(state(), x, z);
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
        double[] w = warp(st, x, z);
        double wx = w[0], wz = w[1];
        Piece[] win = window(st, cellX(wx), cellZ(wz));
        if (win.length == 0 || !mayHitWetChannelInWin(wx, wz, win, pad)) return false;
        if (pieceSink == null) {
            int inBox = 0;
            for (Piece pc : win) {
                double maxD0 = 1.000001 * (pc.vMaxBound + pc.pl.amax);
                double ubx = Math.max(0, Math.max(pc.bMinX - wx, wx - pc.bMaxX));
                double ubz = Math.max(0, Math.max(pc.bMinZ - wz, wz - pc.bMaxZ));
                if (ubx * ubx + ubz * ubz < maxD0 * maxD0 && ++inBox > TOP_K) break;
            }
            if (inBox <= TOP_K) {
                double[] bz = new double[2];
                double[] h1q = {Double.NEGATIVE_INFINITY};
                for (Piece pc : win) {
                    if (isPieceWetCoarse(st, pc, wx, wz, x, z, pad, bz, h1q)) return true;
                }
                return false;
            }
        }
        Channel ch = channelAtUncachedWithWarp(st, x, z, wx, wz, win, Double.NEGATIVE_INFINITY);
        for (Channel c = ch; c != null; c = c.second) {
            if (!c.wash && c.dist <= c.width + pad) return true;
        }
        return false;
    }

    private static boolean isPieceWetCoarse(State st, Piece pc, double wx, double wz, double x, double z, double pad, double[] out, double[] h1box) {
        if (pc.wash) return false;
        Poly pl = pc.pl;
        double r = Math.max(pc.wMax, pc.wetReach0) + pad;
        if (wx < pl.minX - r || wx > pl.maxX + r || wz < pl.minZ - r || wz > pl.maxZ + r) return false;
        double maxD0 = 1.000001 * (pc.vMaxBound + pl.amax);
        double ubx = Math.max(0, Math.max(pc.bMinX - wx, wx - pc.bMaxX));
        double ubz = Math.max(0, Math.max(pc.bMinZ - wz, wz - pc.bMaxZ));
        if (ubx * ubx + ubz * ubz >= maxD0 * maxD0) return false;
        int bi = closestOnPoly(pl, wx, wz, out);
        double d = Math.sqrt(out[0]), bu = out[1];
        double[] xs = pl.xs, zs = pl.zs;
        int n = xs.length;
        if (bi == 0 && bu <= 1e-6 && n >= 2) {
            double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
            double pl0 = Math.hypot(px0, pz0);
            if (pl0 > 1e-6) {
                double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                if (backD > 0) d = Math.hypot(d, 0.9 * backD);
            }
        }
        if (d > pc.wMax + pad) return false;
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        closestOnQuad(wx, wz, p0x, p0z, p1x, p1z, p2x, p2z, out);
        double vd = out[0], tv = out[1];
        if (tv <= 1e-6) {
            double tx0 = p1x - p0x;
            double tz0 = p1z - p0z;
            double tl0 = Math.hypot(tx0, tz0);
            if (tl0 < 1e-6) { tx0 = p2x - p0x; tz0 = p2z - p0z; tl0 = Math.hypot(tx0, tz0); }
            if (tl0 > 1e-6) {
                double back = ((p0x - wx) * tx0 + (p0z - wz) * tz0) / tl0;
                if (back > 0) vd = Math.hypot(vd, 0.9 * back);
            }
        }
        if (Math.min(d, vd) / (pc.vMaxBound + pl.amax) >= 1.000001) return false;
        double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
        double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double sgx = pl.xs[bi + 1] - pl.xs[bi], sgz = pl.zs[bi + 1] - pl.zs[bi];
        double cpx = pl.xs[bi] + sgx * bu, cpz = pl.zs[bi] + sgz * bu;
        double kap = pl.kap[bi] + (pl.kap[bi + 1] - pl.kap[bi]) * bu;
        double[] jn = pc.jn;
        double q0 = pc.q0, q1 = pc.q1, q2 = pc.q2, est = pc.est;
        double q = qAt(t, q0, q1, q2, jn);
        double l0 = pc.l0, l1 = pc.l1, l2 = pc.l2;
        double lv, vlvRaw, vlvFj;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = !Double.isNaN(l1) ? l1 : height(st, cellX(p1x), cellZ(p1z));
            vlvRaw = lv;
            vlvFj = lv;
        } else {
            double b0 = (1 - tv) * (1 - tv), b1 = 2 * tv * (1 - tv), b2 = tv * tv;
            vlvFj = b0 * l0 + b1 * l1 + b2 * l2;
            if (pc.fallDrop > 0) {
                double tf = pc.fallT, hw = pc.fallHw, hwV = pc.fallHwV;
                double tw = 0.25 * t + 0.75 * sstep01((t - (tf - hw)) / (2.0 * hw));
                double a0w = (1 - tw) * (1 - tw), a1w = 2 * tw * (1 - tw), a2w = tw * tw;
                lv = a0w * l0 + a1w * l1 + a2w * l2;
                double tvW = 0.30 * tv + 0.70 * sstep01((tv - (tf - hwV)) / (2.0 * hwV));
                double b0w = (1 - tvW) * (1 - tvW), b1w = 2 * tvW * (1 - tvW), b2w = tvW * tvW;
                vlvRaw = b0w * l0 + b1w * l1 + b2w * l2;
            } else {
                lv = a0 * l0 + a1 * l1 + a2 * l2;
                vlvRaw = vlvFj;
            }
        }
        double fw, fwV, endFade = 1.0;
        if (!Double.isNaN(pc.tMouth)) {
            double segLen = Math.max(1.0, pl.arcLen);
            double fanLen = 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, pc.c.q))) + pl.amax + 36.0;
            double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
            if (proj > fanLen) {
                double gSea = sstep01((tv - (pc.tMouth - 0.22)) / 0.14);
                endFade = 1.0 - gSea * sstep01((proj - fanLen) / 96.0);
                if (endFade <= 1e-4) return false;
            }
            double dT = Math.min(0.5, 200.0 / segLen);
            fw = 1 + EST_SEA * sstep01((t - (pc.tMouth - dT)) / dT);
            fwV = 1 + EST_SEA * sstep01((tv - (pc.tMouth - dT)) / dT);
        } else {
            fw = 1 + est * t * t;
            fwV = 1 + est * tv * tv;
        }
        double w0 = Discharge.halfWidth(q);
        double w0V = Discharge.halfWidth(qAt(tv, q0, q1, q2, jn));
        double bendW = 1 + 0.35 * sstep01((Math.abs(kap) * w0 - 0.04) / 0.2);
        double dpT = 0, longPool = 0, poolWid = 0;
        if (pc.fallDrop > 0) {
            double tfPool = pc.fallPoolT;
            dpT = (t - tfPool) / 0.045;
            double qPool = dpT > -1.0 && dpT < 1.0 ? 1.0 - dpT * dpT : 0.0;
            longPool = qPool * qPool;
            poolWid = pc.poolWidthMax * longPool;
        }
        double varW = 1 + 0.3 * Math.max(-0.5, Math.min(0.5, com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0x81D7L, cpx, cpz, 120, 2, 0.5)));
        double chWidth = Math.max(Discharge.HW0, w0 * fw * bendW * varW) + poolWid;
        if (d > chWidth + pad) return false;
        double h1q = h1(h1box, x, z);
        double vMax = Math.min(VALLEY_MAX, 1 + BANK_W * 4 + (FP_W + 1) * pc.wMax + Math.max(PLAIN_RUN, Math.max(0, h1q - SEA) / V_SLOPE));
        if (pc.canFjord) {
            vMax = Math.max(vMax, Math.max(3.2 * pc.wMax + Math.max(pc.dMax / 0.649, Math.max(0, h1q - SEA) / 0.6), FJORD_MIN_HALF));
        }
        if (Math.min(d, vd) / (vMax + pl.amax) >= 1.000001) return false;
        Channel ch = new Channel();
        ch.relief = 1 - ((1 - t) * (1 - t) * pl.lw0 + 2 * t * (1 - t) * pl.lw1 + t * t * pl.lw2);
        ch.dist = d;
        ch.vdist = vd;
        ch.belt = pl.amax;
        ch.vwidth = w0V * fwV * 1.15;
        ch.width = chWidth;
        ch.depth = Discharge.depth(q);
        if (longPool > 0.0) {
            double uTrans = d / Math.max(1.0, chWidth);
            if (uTrans < 1.0) {
                double halfEllip = Math.sqrt(Math.max(0.0, 1.0 - dpT * dpT - uTrans * uTrans));
                ch.depth += pc.poolDepthMax * halfEllip;
            }
        }
        ch.arid = pc.arid;
        double sInc0 = sstep01((pc.segSlope - 0.012) / 0.036);
        ch.slopeInc = sInc0;
        double seaRamp0 = sstep01((h1q - SEA - 1.0) / 3.0);
        double cap0 = Math.max(h1q - Math.max(0.95 * seaRamp0, 0.2 + 0.8 * ch.relief), SEA);
        double lvSnap0 = seaSnap(!Double.isNaN(lv) && lv > cap0 ? cap0 : lv);
        double vlvSnap0 = Double.isNaN(vlvRaw) ? lvSnap0 : seaSnap(Math.min(vlvRaw, cap0));
        double wub = Math.max(w0 * fw * bendW * 1.15 + poolWid, ch.vwidth);
        double fpWMax = pl.amax + Math.max(1.0, wub) + BANK_W * 4 + FP_W * wub;
        double cut0 = Math.max(0, h1q - vlvSnap0 - FP_RISE * ch.relief);
        double kCan0 = canyon(ch, cut0);
        double slp0 = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * kCan0;
        double vBound = Math.min(VALLEY_MAX, fpWMax + Math.max(2, Math.max(cut0 / slp0, PLAIN_RUN * sstep01(cut0 / 1.5))));
        if (pc.canFjord) {
            vBound = Math.max(vBound, pl.amax + Math.max(wub + wub * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1q - lvSnap0) / 0.6), FJORD_MIN_HALF));
        }
        if (Math.min(d, vd) / vBound >= 1.000001) return false;
        ch.rawLevel = lv;
        ch.level = lvSnap0;
        ch.vlevel = vlvSnap0;
        ch.endFade = endFade;
        ch.fj = computeFjord(pc, x, z, vlvFj, h1q, true);
        double rawNorm = Math.min(d, vd) / valleyHalfWidth(ch, h1q);
        double norm = endFade < 1.0 && rawNorm < 1.0 ? rawNorm + (1.0 - rawNorm) * (1.0 - endFade) : rawNorm;
        return norm <= 1.0;
    }

    /** 0132 A3 湿节点预筛：节点中心 ±reach 内是否存在非干河段折线（跳过远离河道的 25 点采样）。 */
    public static boolean mayHaveChannelWaterNear(double x0, double z0, double reach) {
        State st = state();
        double[] w = warp(st, x0, z0);
        double wx = w[0], wz = w[1];
        Piece[] win = window(st, cellX(wx), cellZ(wz));
        if (win.length == 0) return false;
        for (Piece pc : win) {
            if (pc.wash) continue;
            Poly pl = pc.pl;
            double lim = Math.max(pc.wMax, pc.wetReach0) + reach;
            double bx = Math.max(0, Math.max(pl.minX - wx, wx - pl.maxX));
            double bz = Math.max(0, Math.max(pl.minZ - wz, wz - pl.maxZ));
            if (bx * bx + bz * bz > lim * lim) continue;
            double lim2 = lim * lim;
            double[] xs = pl.xs, zs = pl.zs;
            for (int k = 0; k + 1 < xs.length; k++) {
                double ax = xs[k], az = zs[k], ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double l2 = ex * ex + ez * ez;
                double t = l2 < 1e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) / l2));
                double dx = wx - (ax + t * ex), dz = wz - (az + t * ez);
                if (dx * dx + dz * dz <= lim2) return true;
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

    /**
     * 0129 / 截弯取直重做：在宽阔冲积平原缓弯/曲流主干段（避开汇流口与交叉河段）选址并返回真实河湾锚点：
     * {bx, bz, tx, tz, ox, oz, w, lv, upX, upZ, upTx, upTz, dnX, dnZ, dnTx, dnTz}。
     */
    public static double[] oxbowBendAt(int gx, int gz, double grid) {
        State st = state();
        double xMin = gx * grid, xMax = xMin + grid, zMin = gz * grid, zMax = zMin + grid;
        double cxR = xMin + 0.5 * grid, czR = zMin + 0.5 * grid;
        int hcx = cellX(cxR), hcz = cellZ(czR);
        boolean possible = false;
        for (int dz = -1; dz <= 1 && !possible; dz++) for (int dx = -1; dx <= 1; dx++) {
            double h = height(st, hcx + dx, hcz + dz);
            if (h >= SEA - 2 && h <= 165) possible = true;
        }
        if (!possible) return null;
        double mx = meander(st, cxR, czR + 7.3), mz = meander(st, cxR + 11.1, czR);
        double wcX = cxR - mx, wcZ = czR - mz;
        double pad = grid * 1.5;
        long hCell = com.wegener.util.HashKeys.mix(
            com.wegener.util.HashKeys.of(gx, gz) ^ (st.seed * 0x9E3779B97F4A7C15L) ^ 0x0B0B1L);
        Piece[] win = window(st, hcx, hcz);
        double[] tmpOut = new double[2];
        double bestScore = -1.0;
        Piece bestPc = null;
        int bestI = -1;
        double bestRx = 0, bestRz = 0, bestW = 0, bestLv = 0;
        for (Piece pc : win) {
            if (pc.wash || pc.offshore || pc.taper != 0 || Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) continue;
            Poly pl = pc.pl;
            if (wcX < pl.minX - pad || wcX > pl.maxX + pad || wcZ < pl.minZ - pad || wcZ > pl.maxZ + pad) continue;
            int n = pl.kap.length;
            for (int i = 1; i + 1 < n; i += 2) {
                double t = pl.ts[i];
                if (t < 0.15 || t > 0.85) continue;
                if (!Double.isNaN(pc.tMouth) && t > pc.tMouth - 0.15) continue;
                if (pc.jn != null) {
                    boolean nearJn = false;
                    for (int j = 0; j < pc.jn.length; j += 2) {
                        if (Math.abs(t - pc.jn[j]) < 0.14) { nearJn = true; break; }
                    }
                    if (nearJn) continue;
                }
                double px = pl.xs[i], pz = pl.zs[i];
                double ex = px + mx, ez = pz + mz;
                if (ex < xMin - 48 || ex > xMax + 48 || ez < zMin - 48 || ez > zMax + 48) continue;
                double lw = (1 - t) * (1 - t) * pl.lw0 + 2 * t * (1 - t) * pl.lw1 + t * t * pl.lw2;
                if (lw < 0.45) continue;
                double q = qAt(t, pc.q0, pc.q1, pc.q2, pc.jn);
                double w = Discharge.halfWidth(q);
                if (w < 6.0) continue;
                double kw = Math.abs(pl.kap[i]) * w;
                if (kw > 0.18) continue;
                double jit = ((com.wegener.util.HashKeys.mix(hCell ^ (i * 0x9E3779B97F4A7C15L)) >>> 11) * (1.0 / (1L << 53))) * 0.25;
                double bendPref = 0.65 + 0.55 * sstep01((kw - 0.008) / 0.025) * (1.0 - sstep01((kw - 0.10) / 0.08));
                double score = lw * bendPref + jit;
                if (score <= bestScore) continue;
                boolean nearOther = false;
                for (Piece other : win) {
                    if (other == pc || other.offshore || other.pl == null) continue;
                    Poly opl = other.pl;
                    if (px < opl.minX - 55.0 || px > opl.maxX + 55.0 || pz < opl.minZ - 55.0 || pz > opl.maxZ + 55.0) continue;
                    closestOnPoly(opl, px, pz, tmpOut);
                    if (tmpOut[0] < 55.0 * 55.0) { nearOther = true; break; }
                }
                if (nearOther) continue;
                double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
                double lv = seaSnap(a0 * pc.l0 + a1 * pc.l1 + a2 * pc.l2);
                if (lv < 64.2 || lv > 135.0) continue;
                double[] r = unwarp(st, px, pz);
                double rx = r[0], rz = r[1];
                if (rx < xMin || rx >= xMax || rz < zMin || rz >= zMax) continue;
                bestScore = score;
                bestPc = pc;
                bestI = i;
                bestRx = rx; bestRz = rz; bestW = w; bestLv = lv;
            }
        }
        if (bestPc == null) return null;
        Poly pl = bestPc.pl;
        double[] rPrev = unwarp(st, pl.xs[bestI - 1], pl.zs[bestI - 1]);
        double[] rNext = unwarp(st, pl.xs[bestI + 1], pl.zs[bestI + 1]);
        double tx = rNext[0] - rPrev[0], tz = rNext[1] - rPrev[1];
        double tl = Math.hypot(tx, tz);
        if (tl < 1e-6) return null;
        tx /= tl; tz /= tl;

        double kapBest = pl.kap[bestI];
        double sideSgn;
        if (Math.abs(kapBest) * bestW >= 0.015) {
            sideSgn = kapBest > 0.0 ? -1.0 : 1.0;   // 优先偏向曲线凸岸（外弯甩出自然截弯）
        } else {
            double vPlus = valleyNorm(bestRx - tz * 48.0, bestRz + tx * 48.0);
            double vMinus = valleyNorm(bestRx + tz * 48.0, bestRz - tx * 48.0);
            if (Math.abs(vPlus - vMinus) > 0.02) {
                sideSgn = vPlus < vMinus ? 1.0 : -1.0;
            } else {
                sideSgn = (hCell & 1L) == 0 ? 1.0 : -1.0;
            }
        }
        double ox = -tz * sideSgn, oz = tx * sideSgn;

        double span = Math.min(72.0, Math.max(26.0, 3.6 * bestW));
        int n = pl.xs.length;
        int iUp = bestI;
        double accUp = 0.0;
        while (iUp > 1 && accUp < span) {
            accUp += Math.hypot(pl.xs[iUp] - pl.xs[iUp - 1], pl.zs[iUp] - pl.zs[iUp - 1]);
            iUp--;
        }
        int iDn = bestI;
        double accDn = 0.0;
        while (iDn < n - 2 && accDn < span) {
            accDn += Math.hypot(pl.xs[iDn + 1] - pl.xs[iDn], pl.zs[iDn + 1] - pl.zs[iDn]);
            iDn++;
        }
        double[] rUp = unwarp(st, pl.xs[iUp], pl.zs[iUp]);
        double[] rUpP = unwarp(st, pl.xs[iUp - 1], pl.zs[iUp - 1]);
        double[] rUpN = unwarp(st, pl.xs[iUp + 1], pl.zs[iUp + 1]);
        double upTx = rUpN[0] - rUpP[0], upTz = rUpN[1] - rUpP[1], upTl = Math.hypot(upTx, upTz);
        if (upTl < 1e-6) { upTx = tx; upTz = tz; } else { upTx /= upTl; upTz /= upTl; }

        double[] rDn = unwarp(st, pl.xs[iDn], pl.zs[iDn]);
        double[] rDnP = unwarp(st, pl.xs[iDn - 1], pl.zs[iDn - 1]);
        double[] rDnN = unwarp(st, pl.xs[iDn + 1], pl.zs[iDn + 1]);
        double dnTx = rDnN[0] - rDnP[0], dnTz = rDnN[1] - rDnP[1], dnTl = Math.hypot(dnTx, dnTz);
        if (dnTl < 1e-6) { dnTx = tx; dnTz = tz; } else { dnTx /= dnTl; dnTz /= dnTl; }

        return new double[]{
            bestRx, bestRz, tx, tz, ox, oz, bestW, bestLv,
            rUp[0], rUp[1], upTx, upTz, rDn[0], rDn[1], dnTx, dnTz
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
            res = (!isLakeCell(st, cx, cz, h, fill) || isDryLake(st, cx, cz)) ? Double.NaN : fill;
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
            res = (!isLakeCell(st, cx, cz, h, fill) || !isDryLake(st, cx, cz)) ? Double.NaN : fill;
        }
        if (st.dryLakeLv.size() > CACHE_MAX) st.dryLakeLv.clear();
        st.dryLakeLv.put(k, res);
        return res;
    }

    /** 纯函数判定 (cx,cz) 是否为外流湿湖格（湿湖且所在洼地属外流气候）。 */
    static boolean isExorheicWetLakeCell(State st, int cx, int cz) {
        if (Double.isNaN(lakeLevelOf(st, cx, cz))) return false;
        return isExorheicBasin(st, cx, cz);
    }

    private static boolean isExorheicBasin(State st, int cx, int cz) {
        long k = key(cx, cz);
        TileState ts = st.tiles;
        Long low = ts.basinLow.get(k);
        if (low == null) {
            int tx = Math.floorDiv(cx, TILE), tz = Math.floorDiv(cz, TILE);
            if (!ts.tiles.containsKey(com.wegener.util.HashKeys.of(tx, tz))) {
                computeTile(st, tx, tz);
                ts = st.tiles;
                low = ts.basinLow.get(k);
            }
        }
        double p = low == null ? precip(st, cx, cz) : precip(st, (int) (long) low, (int) (low >> 32));
        return p >= ENDORHEIC_P;
    }

    /** 找出经 D8 溢出至 (cx,cz) 的最大流量外流湿湖邻格在 d8InMask 中的方向下标，无则 -1（自由排水邻格短路跳过 d8InMask）。 */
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
                if ((up.river || up.wash) && up.dir == u) {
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
                double[] rw = unwarp(st, cellCenter(cx), cellCenter(cz));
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
        final long[] k = new long[256];
        final HCell[] v = new HCell[256];
        long gen = -1;
        double wxIn = Double.NaN, wzIn = Double.NaN;
        final double[] wOut = new double[2];
        final long[] fhQx = new long[128], fhQz = new long[128];
        final double[] fhV = new double[128];
        final boolean[] fhOk = new boolean[128];
        final long[] chQx = new long[128], chQz = new long[128];
        final Object[] chV = new Object[128];
        final double[] crossOut = new double[2];
    }
    private static final ThreadLocal<CMemo> CMEMO = ThreadLocal.withInitial(CMemo::new);

    private static int slot128(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 127;
    }

    private static CMemo cmemo(State st) {
        CMemo m = CMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.fhOk, false);
            java.util.Arrays.fill(m.chV, null);
            m.wxIn = Double.NaN;
            m.gen = st.epoch;
        }
        return m;
    }

    private static double[] warp(State st, double x, double z) {
        CMemo m = cmemo(st);
        if (m.wxIn == x && m.wzIn == z) return m.wOut;
        double wx = x - meander(st, x, z + 7.3), wz = z - meander(st, x + 11.1, z);
        m.wxIn = x; m.wzIn = z;
        m.wOut[0] = wx; m.wOut[1] = wz;
        return m.wOut;
    }

    static HCell cell(int cx, int cz) {
        return cell(state(), cx, cz);
    }

    static HCell cell(State st, int cx, int cz) {
        CMemo m = cmemo(st);
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 255;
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
        if (h < SEA) return store(st, new HCell(-1, 0, SEA, false, false, false), cx, cz);
        // 0069 B′：**湖的存在性是纯地形函数**——填充面 fillLevel > 自身高度即湖格。
        // 不再靠"谁先泛洪到"（那会让同一格在两种生成顺序下被河链或湖泛洪认领）。
        double fill = fillLevel(st, cx, cz);
        if (isLakeCell(st, cx, cz, h, fill)) {
            return store(st, new HCell(-2, 0, fill, false, true, isDryLake(st, cx, cz)), cx, cz);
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
                if (chain.isEmpty()) return store(st, new HCell(-1, 0, SEA, false, false, false), x, z);
                anchor = SEA;
                break;
            }
            double fl = fillLevel(st, x, z);
            if (isLakeCell(st, x, z, hh, fl)) {   // 下游是湖（纯函数判定，不依赖是否已入库）
                HCell lc = store(st, new HCell(-2, 0, fl, false, true, isDryLake(st, x, z)), x, z);
                if (chain.isEmpty()) return lc;
                anchor = fl;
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

    /**
     * 0080i 湖判据：所在洼地（同水位淹没连通域）的<b>最深处</b>填充深度 ≥ LAKE_MIN_DEPTH 才成湖，整个洼地都是湖格。
     * 审阅实测：原"凡洼必湖"在 512 粗格平滑面上把大量几格深的噪声浅洼灌成湖（湖格水深中位 2.1 格、70% 浅于 5 格；
     * 湖面占陆 9.6%，地球约 2–4%）。真实地形里这种浅洼被泥沙填平或被河流切开；这里整片浅的洼地不成湖，
     * 流向沿路由面（{@link #route}）走向溢流口——河穿洼而过。按洼地而非逐格判：逐格判会把真湖的浅水边缘也剥掉
     * （W3 内陆湖夹具 30→7 格；北里海、乍得湖、巴尔喀什湖都是大片浅水）。
     */
    static boolean isLakeCell(State st, int cx, int cz, double h, double fill) {
        if (h < SEA || fill <= h + 1e-9) return false;
        long k = key(cx, cz);
        // 0080j：湿润（外流）盆地，越大要越深才留得住——用户"还有很多超级大湖"：审阅实测第 2–5 大湖（5.5–7.6 km²）
        // 平均水深只有 4–5 格。湖满溢出 → 出口河下切 → 大而浅的盆被放干（刚果盆地），留下的大湖都深（贝加尔、坦噶尼喀）。
        // 干旱（内流）盆地蒸发压住水位、根本溢不出去，没有出口可切 → 不受此限（里海、咸海、大盐湖；极干的归干盐湖）
        TileState ts = st.tiles;
        Double depthObj = ts.basinDepth.get(k);
        if (depthObj == null) {
            int tx = Math.floorDiv(cx, TILE), tz = Math.floorDiv(cz, TILE);
            if (ts.tiles.containsKey(com.wegener.util.HashKeys.of(tx, tz))) return false;
            computeTile(st, tx, tz);
            ts = st.tiles;
            depthObj = ts.basinDepth.get(k);
            if (depthObj == null) return false;
        }
        double depth = depthObj;
        if (depth < LAKE_MIN_DEPTH) return false;
        // 气候按洼地最低格（盆心）取——只对够深的候选盆求一次降水（泛洪时逐格求会触发大片气候格计算，W5 实证 +10 ms/chunk）
        Long low = ts.basinLow.get(k);
        double p = low == null ? precip(st, cx, cz) : precip(st, (int) (long) low, (int) (low >> 32));
        boolean exorheic = p >= ENDORHEIC_P;
        int size = ts.basinSize.getOrDefault(k, 1);
        // 0080p：粗格一格 ≈ 18 万 km²，地球最大淡水湖（苏必利尔）8.2 万 km²、最大内流湖（里海）37 万 km²。
        // 用户"全是一大堆的超级大湖"：实测最大 6 个湖都是外流盆地、各 11–39 格（每个 200 万 km² 以上）。
        // 外流盆地超过 LAKE_EXO_MAX 格不成湖（出口下切放干，河穿盆而过）；内流超过 LAKE_ENDO_MAX 格也不留整盆的水。中小湖由小湖层（Ponds）给
        if (size > (exorheic ? LAKE_EXO_MAX : LAKE_ENDO_MAX)) return false;
        double need = LAKE_MIN_DEPTH + (exorheic ? LAKE_AREA_K * Math.sqrt(size) : 0);
        return depth >= need;
    }

    /** 0080i 干盐湖：3×3 粗格均值降水 &lt; DRY_LAKE_P → 不填水（审阅发现 DRY 表自 0069 重写后从未写入，沙漠盆地全灌成了水湖）。 */
    static boolean isDryLake(State st, int cx, int cz) {
        double p = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) p += precip(st, cx + dx, cz + dz);
        return p / 9 < DRY_LAKE_P;
    }

    static final double LAKE_MIN_DEPTH = 6.0;   // 0080i：成湖最小填充深度（粗格）
    static final int LAKE_EXO_MAX = 2, LAKE_ENDO_MAX = 4;   // 0080p：粗格湖盆格数上限（外流 / 内流）
    static final double LAKE_AREA_K = 3.0;      // 0080j：外流盆地成湖所需最深处 = LAKE_MIN_DEPTH + K·√洼地格数
    static final double ENDORHEIC_P = 0.30;     // 0080j：洼地均值降水低于此 = 内流（与河流干旱门槛同值）
    static final double ROUTE_EPS = 1e-5;       // 0080i：路由面泛洪序增量（只定流向，不进水位）

    /** 0080i 路由面：填充面 + 泛洪序 ε（priority-flood+ε，Barnes 2014）。非洼地格 = 粗格高；洼内格的 ε 随"到溢流口的步数"递增，
     *  所以在路由面上最陡下降总能走出洼地。 */
    static double route(State st, int cx, int cz) {
        double h = height(st, cx, cz);
        if (h < SEA) return h;   // 海格按海底深度（试过按海平面：梳状短河只 51→49%，却让岸边格沿海岸斜向入海，W4 三角洲 63% 不过）
        fillLevel(st, cx, cz);
        TileState ts = st.tiles;
        Double r = ts.route.get(key(cx, cz));
        return r == null ? h : r;
    }

    /** 0069 B′：填充面——**区块 priority-flood（Barnes）**，纯地形函数，与求解顺序无关。
     *  ①快速路径：沿纯 D8 能走到海 = 自由排水（水位=自身高度），不触发区块泛洪（性能关键）；
     *  ②进坑才解所在区块：从"区块边界 + 所有 h<SEA 的格"按水位递增向内泛洪，
     *    填充面天然满足"同盆同水位"，且只由地形决定；halo 吸收跨块湖盆。 */
    static final int TILE = 4, HALO = 16, HALO_MAX = 128;   // 0069 A：截断时 halo 加倍，上限 128 兜底。0080i：区块 32→4（halo 仍 16）——流量 DFS 要问洼地邻格的路由面，冷启动更常触发泛洪；单次泛洪 4096→1296 格。halo 不缩：外圈当排水口，本格离外圈至少 16 格才可信（试过 halo 4/8：与整片参考泛洪不一致）

    static double fillLevel(State st, int cx, int cz) {
        long k0 = key(cx, cz);
        TileState ts = st.tiles;
        Double v = ts.fill.get(k0);
        if (v != null) return v;
        double h0 = height(st, cx, cz);
        if (h0 < SEA) { ts.route.put(k0, h0); ts.fill.put(k0, SEA); return SEA; }
        if (drainsRaw(st, cx, cz)) {   // 原始 D8 严格下降到海 → 不在洼地里，填充面 = 路由面 = 自身高
            ts.route.putIfAbsent(k0, h0);
            ts.fill.putIfAbsent(k0, h0);
            return h0;
        }
        int tx = Math.floorDiv(cx, TILE), tz = Math.floorDiv(cz, TILE);
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        for (int attempt = 0; attempt < 2; attempt++) {
            ts = st.tiles;
            if (!ts.tiles.containsKey(tk)) {
                computeTile(st, tx, tz);
                ts = st.tiles;
            }
            Double f = ts.fill.get(k0);
            if (f != null) return f;
        }
        computeTile(st, tx, tz);
        ts = st.tiles;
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
    static void computeTile(State st, int tx, int tz) {
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        if (st.tiles.tiles.containsKey(tk)) return;
        int stripe = (tx * 31 + tz) & 63;
        synchronized (st.tileLocks[stripe]) {
            if (st.tiles.tiles.containsKey(tk)) return;
            int halo = HALO;
            TileFloodResult res;
            while (true) {
                res = floodTile(st, tx, tz, halo);
                if (!res.truncated || halo >= HALO_MAX) break;
                halo *= 2;
            }
            synchronized (st.tileCommitLock) {
                TileState cur = st.tiles;
                if (cur.tiles.containsKey(tk)) return;
                boolean replace = cur.tiles.size() > 3_000;
                TileState ts = replace ? new TileState() : cur;
                for (int i = 0; i < res.keys.length; i++) {
                    if (res.isBasin[i]) ts.basinDepth.put(res.keys[i], res.basinDepth[i]);
                }
                for (int i = 0; i < res.keys.length; i++) {
                    if (res.isBasin[i]) ts.basinSize.put(res.keys[i], res.basinSize[i]);
                }
                for (int i = 0; i < res.keys.length; i++) {
                    if (res.isBasin[i]) ts.basinLow.put(res.keys[i], res.basinLow[i]);
                }
                for (int i = 0; i < res.keys.length; i++) {
                    ts.route.put(res.keys[i], res.routes[i]);
                }
                for (int i = 0; i < res.keys.length; i++) {
                    ts.fill.put(res.keys[i], res.fills[i]);
                }
                ts.tiles.put(tk, 1.0);
                if (replace) st.tiles = ts;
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

    /** 0132 先判是否成河：若不成河（河床干/非河），水位不依赖下游，直接入库并返回（切断向下游追链）；若成河返回 null 并写出流量到 qrOut[0]。 */
    private static HCell solveNonRiverOrNull(State st, int cx, int cz, int dir, double h, double[] qrOut) {
        double q = flow(st, cx, cz);
        // 0061h：降水感知门槛——干旱格需更大流量才成常流河（蒸发吃水；治门槛下调后干河床泛滥）
        double pHere = runoffP(st, cx, cz);
        double need = STREAM_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - pHere) / 0.30;
        // 0063c：山上河治——原始地形远高于平滑面或处于活火山锥核心时不成河
        double ccx = cellCenter(cx), ccz = cellCenter(cz);
        double rawH = MacroTerrain.heightMacro(ccx, ccz);
        double[] vo = MacroTerrain.volcanoAt(ccx, ccz);
        boolean activeVolcCone = vo != null && vo[4] <= 0.5 && vo[7] != 2 && vo[9] < 0.70;
        boolean peak = rawH > h + MTN_SUPPRESS || activeVolcCone;
        boolean river = q >= need && !peak;
        if (river && q < SHORT_COAST_Q) {
            int x = cx, z = cz, d = dir;
            for (int steps = 0; steps < CHAIN_MAX && d >= 0 && d <= 7; steps++) {
                if (steps > 0 && flow(st, x, z) >= SHORT_COAST_Q) break;
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                if (height(st, nx, nz) < SEA) {
                    river = false;   // (x,z) = 河口格，流量一路 < 门槛
                    break;
                }
                double nh = height(st, nx, nz);
                if (isLakeCell(st, nx, nz, nh, fillLevel(st, nx, nz))) break;   // 入湖
                x = nx; z = nz;
                d = d8(st, x, z, nh);
            }
        }
        // 0064 干河床：干旱亚门槛（q 够几何刻床但不够常流）
        boolean wash = !river && !peak && dir >= 0 && q >= WASH_Q && pHere < WASH_ARID;
        // 0080m 不断流：有上游河流进来的格不能"什么都没有"
        if (!river && !wash && dir >= 0 && dir <= 7 && hasRiverInflow(st, cx, cz)) {
            if (peak || pHere < WASH_ARID) wash = true;
            else river = true;
        }
        if (river) {
            qrOut[0] = q;
            return null;
        }
        return store(st, new HCell(dir, q, Double.NaN, false, false, false, isOutletNeighbor(st, cx, cz), wash), cx, cz);
    }

    /** 0069：河格求解（下游水位已知）——复用已算好的 q 计算河道水位与 outlet 标并入库。 */
    private static HCell solveRiver(State st, int cx, int cz, int dir, double q, double downLevel) {
        double h = height(st, cx, cz);
        boolean hasDown = Double.isFinite(downLevel);
        double downCap = hasDown ? downLevel : h;   // 0066：互递归闩的 +∞ 不并入
        double level = Math.min(h, downCap + MAX_DROP);
        // 0063f 下切：Q 大的河格把水网面往下拉（√Q 比例）
        double incision = INCISE_PER_Q * Math.sqrt(Math.max(0, q));
        level = Math.max(SEA, level - incision);
        // 0080k 河岸：水位 ≤ 本格河道沿线细地形最低处 − 岸高
        level = Math.min(level, channelFloor(st, cx, cz, dir) - bankHeight(cx, cz, q));
        level = Math.max(level, SEA);
        // 0063g 汇口顶托：水位不得低于受水水面（→ 沿程单调不升）
        if (hasDown) level = Math.max(level, downLevel);
        return store(st, new HCell(dir, q, level, true, false, false, isOutletNeighbor(st, cx, cz), false), cx, cz);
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
        double ccX = cellCenter(cx), ccZ = cellCenter(cz);
        double m = floorAlong(st, ccX, ccZ, 0.5 * (ccX + cellCenter(cx + NEIGHBORS[dir][0])), 0.5 * (ccZ + cellCenter(cz + NEIGHBORS[dir][1])));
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
    static double segFloor(State st, int cx, int cz, int dir) {
        long k = key(cx, cz) * 31 + dir;
        Double v = st.segf.get(k);
        if (v != null) return v;
        double r = floorAlongFull(st, cellCenter(cx), cellCenter(cz),
                                  cellCenter(cx + NEIGHBORS[dir][0]), cellCenter(cz + NEIGHBORS[dir][1]));
        if (st.segf.size() > CACHE_MAX) st.segf.clear();
        st.segf.put(k, r);
        return r;
    }

    /** 段中点（上游格 u → 下游格）水位：两格水位平均，且不高于两格心连线最低处 − 岸高。
     *  下游格水位已 ≤ 该最低处 − 岸高（岸高按下游格更大的 q）→ 上游 ≥ 中点 ≥ 下游，仍沿程单调。 */
    private static double midLevel(State st, double lvUp, double lvDown, int ux, int uz, int u, double qMid) {
        double avg = 0.5 * (lvUp + lvDown);
        if (Double.isNaN(avg) || u < 0 || u > 7) return avg;
        return Math.max(lvDown, Math.min(avg, Math.max(SEA, segFloor(st, ux, uz, u) - bankHeight(ux, uz, qMid))));
    }

    private static double floorAlongFull(State st, double ax, double az, double bx, double bz) {
        double m = Double.MAX_VALUE;
        for (int k = 0; k <= SEG_SAMPLES; k++) {
            double t = (double) k / SEG_SAMPLES;
            double wx = ax + (bx - ax) * t, wz = az + (bz - az) * t;
            double px = wx, pz = wz;
            for (int it = 0; it < 8; it++) {
                double nx = wx + meander(st, px, pz + 7.3), nz = wz + meander(st, px + 11.1, pz);
                double dx = nx - px, dz = nz - pz;
                px = nx; pz = nz;
                if (Math.abs(dx) <= 1e-11 && Math.abs(dz) <= 1e-11) break;
            }
            m = Math.min(m, MacroTerrain.height(px, pz));
        }
        return m;
    }

    static final int SEG_SAMPLES = 12;   // 两格心连线 13 点（~40–60 格一点）

    private static double floorAlong(State st, double ax, double az, double bx, double bz) {
        double m = Double.MAX_VALUE;
        for (int k = 0; k <= FLOOR_SAMPLES; k++) {
            double t = FLOOR_REACH * k / FLOOR_SAMPLES;
            double wx = ax + (bx - ax) * t, wz = az + (bz - az) * t;
            double px = wx, pz = wz;
            for (int it = 0; it < 8; it++) {   // 反解 w = p − meander(p)
                double nx = wx + meander(st, px, pz + 7.3), nz = wz + meander(st, px + 11.1, pz);
                double dx = nx - px, dz = nz - pz;
                px = nx; pz = nz;
                if (Math.abs(dx) <= 1e-11 && Math.abs(dz) <= 1e-11) break;
            }
            m = Math.min(m, MacroTerrain.height(px, pz));
        }
        return m;
    }

    static final int FLOOR_SAMPLES = 4;          // 每半段 5 点
    static final double FLOOR_REACH = 0.35;      // 只看格心附近（每半段前 35%，~90 格）：格水位是格心处的水位，
                                                 // 取整段最低（陡坡上即下游端）会把格心压到地面下几十格（试过：>30 格深切 0.9→1.8%）

    /** 0080m：有没有"按自身判据会成河"的上游格流进本格（不求解上游格——只用其流量与本地判据，与求解顺序无关）。 */
    static boolean hasRiverInflow(State st, int cx, int cz) {
        int mask = d8InMask(st, cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz)) continue;
            double pu = runoffP(st, ux, uz);
            double needU = STREAM_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - pu) / 0.30;
            if (flow(st, ux, uz) < needU) continue;
            if (!isExorheicWetLakeCell(st, ux, uz)) {
                double hu = height(st, ux, uz);
                if (MacroTerrain.heightMacro(cellCenter(ux), cellCenter(uz)) > hu + MTN_SUPPRESS) continue;
            }
            return true;
        }
        return false;
    }

    /** 0069：一格作为"下游"时贡献的水位（湖=湖面，海=SEA，其余=自身水位）。 */
    private static double downLevelOf(HCell c) {
        return c.lake ? c.level : (c.dir == -1 ? SEA : c.level);
    }

    /**
     * D8 主选（0080i：在路由面上，带谷线偏好）：只在路由面上真下降的邻格里选，得分 = 下降 + 谷线偏好；无下降 -1。
     * 参数 h 保留签名，不再使用。
     *
     * <p>0080i 谷线：审阅实测 51% 河源 ≤2 格直入海、彼此平行（D8 在 512 粗格的均匀斜面上各走各的，梳状）。
     * 真实斜面上河谷由侵蚀反馈逐级汇聚；这里给一张蜿蜒谷线网（值噪声零等值线，λ=3 格），向谷线方向的下降邻格
     * 加分 TROUGH_K·最大下降·Δ谷线权重——斜向下坡汇入谷线可胜过正下坡。只改"在下降邻格里选哪个"：
     * 首版直接把粗格面沿谷线压低，造出大量新洼地，每个都触发区块泛洪（W5 冷启动 15.7→57 ms/chunk）；
     * 现在洼地、湖、填充面都不受影响，每步仍严格沿路由面下降（无环）。</p>
     */
    static int d8(State st, int cx, int cz, double h) {
        long k = key(cx, cz);
        Integer cached = st.d8.get(k);
        if (cached != null) return cached;
        int d = d8Uncached(st, cx, cz);
        if (st.d8.size() > CACHE_MAX) st.d8.clear();
        st.d8.put(k, d);
        return d;
    }

    private static int d8Uncached(State st, int cx, int cz) {
        double r0 = route(st, cx, cz);
        boolean selfFast = drainsRaw(st, cx, cz);
        double[] drop = new double[8];
        double smax = 0;
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double nh = height(st, nx, nz);
            // 不低于本格路由面的邻格（路由面 ≥ 高程）不可能是下降方向：不查它的填充面
            if (nh >= r0) { drop[d] = -1; continue; }
            double rn;
            if (drainsRaw(st, nx, nz)) rn = nh;          // 直下到海的格：路由面 = 高程，不用泛洪
            else if (selfFast) { drop[d] = -1; continue; }
            // ↑ 本格直下到海时只在同样直下到海的邻格里选（原始最陡邻格就在本格的直下链上，至少有它）——
            //   不为"候选邻格恰好排进某个洼地"去泛洪那片洼地（W5 冷启动的大头）
            else rn = route(st, nx, nz);
            drop[d] = (r0 - rn) / (d % 2 == 0 ? 1 : Math.sqrt(2));
            smax = Math.max(smax, drop[d]);
        }
        if (smax <= 1e-12) return -1;
        double v0 = trough(st, cx, cz);
        int dir = -1;
        double best = -Double.MAX_VALUE, tbA = 0;
        for (int d = 0; d < 8; d++) {
            if (drop[d] <= 1e-12) continue;
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double score = drop[d] + TROUGH_K * smax * (trough(st, nx, nz) - v0);
            if (score > best + 1e-12) { best = score; dir = d; tbA = tieBreak(st, nx, nz); }
            else if (Math.abs(score - best) <= 1e-12) {
                double tb = tieBreak(st, nx, nz);
                if (tb > tbA) { dir = d; best = score; tbA = tb; }
            }
        }
        return dir;
    }

    /** 谷线权重（0..1，谷线上 1）：值噪声零等值线附近的窄带。 */
    static double trough(State st, int cx, int cz) {
        double n = Math.abs(valueNoise(st.seed ^ 0x7A0FL, cx, cz, TROUGH_WL));
        double v = Math.max(0, 1 - n / TROUGH_W);
        return v * v;
    }

    static final double TROUGH_K = 0.8, TROUGH_WL = 3.0, TROUGH_W = 0.35;   // 0080i 谷线偏好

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


    /** 流量（记忆化迭代 DFS）：Q(c) = P(c)·衰减 + Σ Q(上游)·衰减。
     *  外流湿湖通过严格递减的路由面 {@code d8} 汇流至溢出格（纯函数、无环、与求解顺序无关）；内流/干盐湖不对外输出径流。 */
    static double flow(State st, int cx, int cz) {
        long root = key(cx, cz);
        Double cached = st.q.get(root);
        if (cached != null) return cached;
        for (int attempt = 0; attempt < 4; attempt++) {
            double rootQ = Double.NaN;
            boolean aborted = false;
            Deque<long[]> stack = new ArrayDeque<>();
            Map<Long, Boolean> onStack = new HashMap<>();
            stack.push(new long[]{cx, cz, 0, 0});
            while (!stack.isEmpty()) {
                long[] e = stack.pop();
                int x = (int) e[0], z = (int) e[1];
                long k = key(x, z);
                if (e[2] == 1) {   // 合并：只吸收真正流向本格的邻格流量（初版漏方向检查→Q 指数爆炸，D5 实证 qMax=3e15）
                    double pRaw = runoffP(st, x, z);
                    double p = pRaw * AREA_UNIT;   // 面积归一：Q 保持 256 格降水单位语义
                    double decay = 1 - EVAP_MAX * Math.max(0, Math.min(1, (0.4 - pRaw) / 0.4));
                    double q = p * decay;
                    int inMask = (int) e[3];
                    boolean missing = false;
                    for (int d = 0; d < 8; d++) {
                        if ((inMask & (1 << d)) == 0) continue;
                        int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                        Double uq = st.q.get(key(ux, uz));
                        if (uq == null) {
                            missing = true;   // 并发清表导致上游缺失，中止本次重算而非递归入栈
                            break;
                        }
                        q += uq * decay;
                    }
                    if (missing) {
                        aborted = true;
                        break;
                    }
                    if (st.q.size() > CACHE_MAX) st.q.clear();
                    st.q.put(k, q);
                    if (k == root) rootQ = q;
                    onStack.remove(k);
                    continue;
                }
                if (onStack.containsKey(k) || st.q.containsKey(k)) continue;
                onStack.put(k, true);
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
                    if (!st.q.containsKey(key(ux, uz)) && !onStack.containsKey(key(ux, uz))) {
                        stack.push(new long[]{ux, uz, 0, 0});
                    }
                }
            }
            if (!aborted) {
                if (!Double.isNaN(rootQ)) return rootQ;
                Double q = st.q.get(root);
                if (q != null) return q;
            }
        }
        Double q = st.q.get(root);
        return q != null ? q : runoffP(st, cx, cz) * AREA_UNIT;
    }

    /** (ux,uz) 是否经 D8 流向 (x,z)（其自身流量未解时才展开——已解格由合并阶段吸收）。 */
    static boolean upstreamOf(State st, int ux, int uz, int x, int z) {
        if (st.q.containsKey(key(ux, uz))) return false;
        return flowsInto(st, ux, uz, x, z);
    }

    /** (ux,uz) 的流向指向 (x,z)？（纯地形与纯湖判定函数，零 CELLS 依赖：内流/干盐湖返回 false，外流湿湖与陆格同按严格递减的 d8）。 */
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
        if (d < 0 || ux + NEIGHBORS[d][0] != x || uz + NEIGHBORS[d][1] != z) return false;
        if (!drainsRaw(st, ux, uz)) {
            double fill = fillLevel(st, ux, uz);
            if (isLakeCell(st, ux, uz, h, fill) && (isDryLake(st, ux, uz) || !isExorheicBasin(st, ux, uz))) return false;
        }
        return true;
    }

    static final int INLAND_MAX = 24;   // 0101 封闭海区上限（粗格数）
    static final int BREACH_MAX_DIST = 4, BREACH_MAX_HOPS = 8, BREACH_MAX_POPS = 64, UPSTREAM_CAP = 32;
    static final double BREACH_MAX_OVER = 16.0;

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
    public static boolean inlandSea(double x, double z) {
        State st = state();
        int cx = cellX(x), cz = cellZ(z);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx != 0 || dz != 0) && height(st, cx, cz) < SEA) continue;   // 本格是海：只看本格
                if (height(st, cx + dx, cz + dz) >= SEA) continue;
                if (!seaEnclosed(st, cx + dx, cz + dz)) return false;
            }
        }
        return true;   // 全是封闭海区，或 3×3 无海格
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

    /** 消除 512 格 {@link #inlandSea} 布尔边界在地形上的硬跳变：跨边界 ±64 格双线性平滑过渡。 */
    public static double openSeaFade(double x, double z) {
        double mx = x - Math.floor(x / 512.0) * 512.0;
        double mz = z - Math.floor(z / 512.0) * 512.0;
        if (mx >= 64.0 && mx <= 448.0 && mz >= 64.0 && mz <= 448.0) {
            return inlandSea(x, z) ? 0.0 : 1.0;
        }
        final double cellF = 64.0;
        double fx = Math.floor(x / cellF), fz = Math.floor(z / cellF);
        double tx = (x - fx * cellF) / cellF, tz = (z - fz * cellF) / cellF;
        double x0 = fx * cellF + 0.5, x1 = (fx + 1.0) * cellF + 0.5;
        double z0 = fz * cellF + 0.5, z1 = (fz + 1.0) * cellF + 0.5;
        double v00 = inlandSea(x0, z0) ? 0.0 : 1.0;
        double v10 = inlandSea(x1, z0) ? 0.0 : 1.0;
        double v01 = inlandSea(x0, z1) ? 0.0 : 1.0;
        double v11 = inlandSea(x1, z1) ? 0.0 : 1.0;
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
        double[] vo = MacroTerrain.volcanoAt(ccx, ccz);
        if (vo != null && vo[4] <= 1.5 && vo[7] != 2 && vo[9] < 0.85) {
            double ageW = vo[4] <= 0.5 ? 1.0 : 0.45;
            double coneW = ageW * sstep01((0.85 - vo[9]) / 0.35);
            double vh = MacroTerrain.heightMacro(ccx, ccz);
            if (vo[9] < 0.50) {
                vh = Math.max(vh, MacroTerrain.heightMacro(vo[0], vo[1]) * (1.0 - 0.35 * vo[9]));
            }
            r = Math.max(r, sm + Math.max(0.0, vh - sm) * coneW);
        }
        if (st.rawH.size() > CACHE_MAX) st.rawH.clear();
        st.rawH.put(k, r);
        return r;
    }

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
                double pSum = 0;
                for (int[] c : comp) pSum += precip(st, c[0], c[1]);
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
                            double rpRaw = runoffP(st, u[0], u[1]);
                            double rp = rpRaw * AREA_UNIT;
                            double dec = 1 - EVAP_MAX * Math.max(0, Math.min(1, (0.4 - rpRaw) / 0.4));
                            eq += rp * dec;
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
                    if (maxEntryQ >= RIVER_Q) {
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

    static double precip(State st, int cx, int cz) {
        // 0080i 按格缓存（纯函数）：流量 DFS、干盐湖判据（3×3）、短水系判据都反复取同一格的降水——W5 剖面里占 35%
        long k = key(cx, cz);
        double[] cached = st.cellp.get(k);
        if (cached != null) return cached[0];
        double cxX = cellCenter(cx), cxZ = cellCenter(cz);
        double p = MacroClimate.precipitation(cxX, cxZ);
        double r = p + mountainRunoff(cxX, cxZ, p);
        if (st.cellp.size() > CACHE_MAX) st.cellp.clear();
        st.cellp.put(k, new double[]{p, r});
        return p;
    }

    /**
     * 0086 产流（有效降水）= 降水 + 山地产流加成：只进流量与成河门槛。湖的内/外流、干盐湖、干旱峡谷仍按气候降水 precip——
     * 干旱盆地周围有雪山也照样内流（青藏、塔里木）；首版把加成并进 precip，内流盆地被判外流，≥1000 km² 大湖 35→32（W3 湖泊分布 FAIL）。
     */
    /** 供小溪/干沟按粗格复用已缓存的 (降水 + 山地产流)，避免重复求值气候与 5 点山地高程。 */
    public static double cellRunoffP(int cx, int cz) {
        return runoffP(state(), cx, cz);
    }

    static double runoffP(State st, int cx, int cz) {
        double[] cached = st.cellp.get(key(cx, cz));
        if (cached != null) return cached[1];
        precip(st, cx, cz);
        double[] c2 = st.cellp.get(key(cx, cz));
        if (c2 != null) return c2[1];
        double cxX = cellCenter(cx), cxZ = cellCenter(cz);
        double p = MacroClimate.precipitation(cxX, cxZ);
        return p + mountainRunoff(cxX, cxZ, p);
    }

    /**
     * 0086 山地产流加成（水文用的"有效降水"，不改气候/群系）：用户"山上的雪山融水会是很多河流的发源"——实测 200 格以上有水 0%：
     * 雨影把整条山脉压到 P 0.11–0.24（迎风低地 0.78），干旱区成河门槛又抬高，山上一条河也出不来。
     * 地球山地是河源：地形抬升降水（迎风坡到山脊最多）、低温少蒸发、积雪/冰川融水（天山、安第斯的河一路流进荒漠）。
     * 原始高度 140→240 格渐起 +0.30；寒冷（年均 5 → −3 °C）再加融水 +0.15。
     */
    public static double mountainRunoff(double x, double z) {
        return mountainRunoff(x, z, MacroClimate.precipitation(x, z));
    }

    private static double mountainRunoff(double x, double z, double climP) {
        double raw = MacroTerrain.heightMacro(x, z);
        if (raw <= 140) return 0;
        double m = sstep01((raw - 140) / 100);
        double t = MacroClimate.temperature(x, z);
        double moistGate = sstep01(climP / 0.16);   // 干旱荒漠（P < 0.16）高峰水汽不足以形成冰川积雪，逐渐削减无源冰雪融水径流
        return m * moistGate * (0.30 + 0.15 * sstep01((5 - t) / 8));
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
}
