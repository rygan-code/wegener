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
    static final double WIDTH_VAR = 1.6;   // 0108 宽度变化（弯道 ≤+35%、沿程 ±15%）上界——剪枝用的最大宽要乘上它   // 0080j：1.2/1.9→0.6/0.35——用户"河宽相对长度太宽"：8.7 km 长的河宽 72 格、最细的溪 8 格（真实约 5–15 m / 1–2 m）；现最细 ~2 格、最大河 ~14 格（仍约真实 2 倍，留可玩性）   // 0063i：3/2.2→1.2/1.9——溪流细（q=1.8→宽 ~3.7，q=4→5.0）；大河微收（q=50→14.6）
    static final double WASH_W0 = 0.9, WASH_WQ = 0.9;   // 干河床半宽（0064；0080j 试过随常流河同比收窄——错：间歇河由洪水塑形，真实的就是宽而浅，W4 干河床 73→28 列）
    static final double DEPTH_BASE = 1.5, DEPTH_PER_Q = 0.35;   // 0083：随河宽加深（1.0/0.2→1.3/0.3）；0085 → 1.5/0.35   // 0080j：随河宽一起收（1.5/0.35→1.0/0.2），宽深比 ~3
    static final double MAX_DROP = 200.0;        // 单格水面最大落差。0080k：30→200（实质放开）——审阅实测深切（>30 格）取样 74% 出在
                                                 // "格水位比粗格高程低 >20"处：陡山上地形每格降 >30，封顶把水位压到地面下，切出 60 格峡谷；真实山溪随坡急降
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
    /** 0080i：路由面（填充面 + 泛洪序 ε）——浅洼不成湖时，洼内流向沿它走向溢流口。 */
    private static final ConcurrentHashMap<Long, Double> ROUTE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Boolean> FAST = new ConcurrentHashMap<>();   // 0080i 原始 D8 能否直下到海
    /** 0080i：洼地（同水位淹没连通域）的最大填充深度，按格登记；非洼地格无条目。 */
    private static final ConcurrentHashMap<Long, Double> BASIN_DEPTH = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Integer> BASIN_SIZE = new ConcurrentHashMap<>();   // 0080j：洼地格数
    private static final ConcurrentHashMap<Long, Long> BASIN_LOW = new ConcurrentHashMap<>();       // 0080j：洼地最低格（rawKey）
    private static final ConcurrentHashMap<Long, Double> TILES = new ConcurrentHashMap<>();   // 0069：已解区块
    // 0065 列缓存：finalHeight / 格高 / 河槽剖面——都是 (x,z) 纯函数，清空只影响性能不影响结果。
    // 0066：原 0065 计划里的 TERM（D8 链终点缓存）从落地至今从未被读写过，死字段已删（决策0066 §三）。
    private static final ConcurrentHashMap<Long, double[]> HCOLS = new ConcurrentHashMap<>();
    private static final int HCOL_CACHE_MAX = 400_000;
    // 0065 格高/格降水缓存：height(cx,cz) 是格常数——d8(9 次/调)/渠段延伸/solvePit/flowsInto
    // 都在反复全价重算（D5：channelAt 22µs 的大头=延伸的 height()×9；全地形栈 7-10µs/次）
    private static final ConcurrentHashMap<Long, double[]> CELLHP = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, double[]> CELLP = new ConcurrentHashMap<>();   // 0080i 格降水缓存
    // 0065 河槽剖面列缓存：channelAt 是 (x,z) 连续但 ~8 格尺度平滑（蜿蜒 λ640）——0.25 格量化
    // 后 deposit 的独立 profile 调用与密度列共享（10µs→0.2µs）
    private static final ConcurrentHashMap<Long, Object> CHCOLS = new ConcurrentHashMap<>();
    private static final int CHCOL_CACHE_MAX = 400_000;
    private static final ConcurrentHashMap<Long, Integer> D8 = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> WET_NEAR = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> LAKE_LV = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Piece[]> CELL_PIECES = new ConcurrentHashMap<>();
    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private MacroHydro() {}

    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
        CELLS.clear();
        Q.clear();
        HCOLS.clear();
        CELLHP.clear();
        INLAND.clear();
        CHCOLS.clear();
        D8.clear();
        WET_NEAR.clear();
        LAKE_LV.clear();
        CELL_PIECES.clear();
        D8IN.clear();
        LakeShore.clear();
        FILL.clear();    // 0069 B′：填充面/区块/干盐湖标记必须随种子失效（否则跨种子串味）
        ROUTE.clear();
        FAST.clear();
        POLY.clear();
        WINDOWS.clear();
        MOUTHS.clear();
        cmemoGen++;   // 0080s：线程内水文格小缓存作废
        BRANCH_END.clear();
        SEGF.clear();
        CELLP.clear();
        BASIN_DEPTH.clear();
        BASIN_SIZE.clear();
        BASIN_LOW.clear();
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
        CMemo m = cmemo();
        if (k != Long.MIN_VALUE && m.lastFhKey == k) return m.lastFh;
        double[] cached = HCOLS.get(k);
        double r;
        if (cached != null) {
            r = cached[0];
        } else {
            r = finalHeightUncached(x, z);
            if (HCOLS.size() > HCOL_CACHE_MAX) HCOLS.clear();
            HCOLS.put(k, new double[]{r});
        }
        m.lastFhKey = k;
        m.lastFh = r;
        return r;
    }

    static double finalHeightUncached(double x, double z) {
        double h1 = MacroTerrain.height(x, z);
        Channel ch = channelAt(x, z, h1);
        double h;
        double[] cq = CARVE_Q.get();   // 0105 刻槽列坐标（Channel 对象跨列共用，不能存坐标）
        cq[0] = x; cq[1] = z;
        if (ch == null) {
            h = h1;
        } else {
            // 0080g：最近与次近河段各自刻谷、取较低——只按最近者刻时，两河谷交界处"最近者"切换会让谷壁高度跳 5–7 格
            h = carve(ch, h1);
            // 0080o：前 TOP_K 段都刻、取最低（原只取前二：汇流口有干流上下段、支流、汊道多段河谷重叠，
            // 第三段进出前二时谷面跳一下 → 谷底上的直线"断层"）
            for (Channel o = ch.second; o != null; o = o.second) h = Math.min(h, carve(o, h1));
        }
        // 0063m / 0132 快路径门：3×3 内无湿湖或床高 ≥ 邻域最高湿湖面直接返回（免触发 LakeShore）
        double nw = nearWetLakeLevel(x, z);
        if (!Double.isNaN(nw) && h < nw) {
            double lw = lakeLevelAt(x, z, h);
            // 0080f：刻深随原水深渐增（岸边几乎不刻 → 不再有 6 格水下台坎；刚好在湖面上下的相邻列也不再一刻一不刻）
            if (!Double.isNaN(lw)) h = Math.min(h, lw - Math.min(LAKE_DEPTH, LAKE_SHORE_K * Math.max(0, lw - h)));
        }
        return h;
    }

    /** 单条河段刻出的谷面：河槽（抛物线）/ 泛滥平原（平）/ 谷壁；谷外 = 原地形。 */
    static double carve(Channel ch, double h1) {
        // 0080t：入海段河槽在海里（原地形低于海面）随水深渐隐——原沿入海延伸段一路刻进海床、两侧再被水下楔垫高，
        // 游戏里像一条带岸的河伸进海里（用户"河流有时候错误的被生成在了海里"）
        if (h1 < SEA) {
            double f = sstep01((h1 - (SEA - 3)) / 3);
            if (f <= 0) return h1;
            return h1 + (carveInner(ch, h1) - h1) * f;
        }
        return carveInner(ch, h1);
    }

    private static double carveInner(Channel ch, double h1) {
        // 0080o：峡湾度 fj 连续（按气温、水位渐变），两种谷形按 fj 插值。原为开关（气温 < −2 且水位 < 海平面+40）：
        // 峡湾谷底与水面齐平、普通河谷高水面 1 格，谷形也不同 → 沿 −2 °C 等温线一道长直的谷面断层（用户"奇怪的断层"）
        double fj = ch.fj;
        if (fj <= 0) return carveRiver(ch, h1, valleyHalfWidthRiver(ch, h1));
        double vf = valleyHalfWidthFjord(ch, h1);
        double hf = ch.vdist >= vf && ch.dist >= vf ? h1 : carveFjord(ch, h1, vf);
        if (fj >= 1) return hf;
        double hr = carveRiver(ch, h1, valleyHalfWidthRiver(ch, h1));
        return hr + (hf - hr) * fj;
    }

    /** 普通河谷剖面。 */
    private static double carveRiver(Channel ch, double h1, double valleyW) {
        if (ch.vdist >= valleyW && ch.dist >= valleyW) return h1;
        // 0080m 剖面（自内向外）：
        //  ① 湿槽（半宽 ww ≥ 1）：水面下至少 1 格——用户"有的河流在落差处断开"：0080k 的槽壁直升到岸高，细河湿宽 < 1 格，
        //     河床与水面落在同一整数格里的列放不下水，河断成一截截；
        //  ② 岸（BANK_W，浅滩侧放宽成缓坡）：从水面下 1 格升到槽边（陡岸 = 水面 + FP_RISE；浅滩 = 水面）；
        //  ③ 泛滥平原（浅滩侧先一段缓坡升到 水面 + FP_RISE）；
        //  ④ 谷坡：普通河谷宽缓（平均坡度 V_SLOPE，S 形）；干旱区深切 / 任何地方很深的切成峡谷——更陡、陡崖与平台相间（见 canyon）。
        //     用户"河流都有相较于原始地形明显的好几格的下切……不像正常的河流；峡谷也不像真实的峡谷"：原谷坡 0.6、vt² 剖面（最陡 ~50°），
        //     河只要比四周低几格就刻成一道窄沟
        double ww = Math.max(1.0, ch.width);
        // 0080n：谷底/谷坡高度按平滑中线上的水位（vlevel）——按"最近的蜿蜒河道点"的水位，谷底上沿河走时最近点在相邻弯道间跳，
        // 谷底高度一跳一跳 → 谷底与谷坡上一道道横纹；河槽与岸仍按蜿蜒河道上的水位
        double fpRise = FP_RISE * ch.relief;   // 0080t：泛滥平原高出水面按起伏缩放——平原河与岸齐平
        double sh = ch.shoal();
        double base = ch.vlevel + fpRise;
        double edge = Math.min(base, ch.level + fpRise * (1 - sh));
        double bankW = BANK_W * (1 + 3 * sh);
        if (ch.dist <= ww) {
            double t = ch.dist / ww;
            double bed = com.wegener.erosion.Drainage.carveBed(ch.dist, ww, ch.level, ch.depth);
            double br = braid(ch, ww);
            if (br > 0) {
                // 0105 辫状河：槽内河床变浅，按块状噪声抬出砾石滩（最高出水面 ~1 格、约三成面积），水在滩间分股流；
                // 河宽、水面不变（灌水范围不变、不悬空）。滩面换砾石在 WegenerChunkGenerator.dryBeds
                double shallow = ch.level - Math.max(1.0, 0.55 * ch.depth * (1 - t * t));
                double[] cq = CARVE_Q.get();
                double n = com.wegener.terrain.Relief.fbmPublic(BOUND_SEED.get() ^ 0xB2A1DL, cq[0], cq[1], BRAID_WL, 2, 0.5);   // 固定波长（随河宽变的波长在远坐标处等于逐列随机——0093 同型 bug）
                // 中线 ±~20% 槽宽不起滩（主流线连通——沙洲横跨全槽时河被截断）；门槛 0.25：沙洲约占两侧三成
                double bar = sstep01((n - 0.25) / 0.45) * sstep01((t - 0.18) / 0.22);
                bed += (shallow - bed) * br + br * bar * (ch.level + 1.0 - shallow);
            }
            return Math.min(h1, bed);
        }
        if (ch.dist <= ww + bankW) {
            double u = (ch.dist - ww) / bankW;
            return Math.min(h1, ch.level - 1 + (edge - ch.level + 1) * u);
        }
        // 0080n：谷底 = 整条蜿蜒带 + 河槽/岸/泛滥平原，按到平滑中线的距离量；河在平坦谷底里蜿蜒，谷坡不跟着每个弯走
        //（原先整条谷都按到蜿蜒河道的距离刻，宽谷里距离场处处折角 → 谷壁成放射状细纹）
        double fpW = floorHalfWidth(ch);
        double bw = (BEACH_W + BEACH_WQ * ww) * sh;
        double fp = bw > 1e-6 ? Math.min(base, edge + (base - edge) * (ch.dist - ww - bankW) / bw) : base;
        if (ch.vdist <= fpW) return Math.min(h1, fp);
        double cut = h1 - base;
        if (cut <= 0) return Math.min(h1, fp);
        double vt = Math.min(1, (ch.vdist - fpW) / Math.max(1e-6, valleyW - fpW));
        double k = canyon(ch, cut);
        double smooth = cut * vt * vt * (3 - 2 * vt);                 // 普通谷坡：S 形
        double steep = cut * vt;                                       // 深切：直坡（陡 V）
        // 干旱峡谷：再按绝对高程分台阶（崖-台由水平岩层定，台阶沿等高线走）。只给干旱的——湿润区陡坡河段的河面沿程降得快，
        // 等高线斜切谷壁成密集斜纹；真实的层状峡谷也基本在干旱区
        double kt = ch.arid * sstep01((cut - 12) / 12);
        if (kt > 0) {
            double hl = base + steep;
            double fl = Math.floor(hl / TERRACE_H);
            double terr = TERRACE_H * (fl + sstep01((hl / TERRACE_H - fl - 0.5) / 0.5)) - base;
            terr = Math.max(0, Math.min(cut, terr));
            terr = terr + (cut - terr) * sstep01((vt - 0.85) / 0.15);      // 谷缘收口到原地形
            steep = steep + (terr - steep) * kt;
        }
        return Math.min(h1, base + smooth + (steep - smooth) * k);
    }

    /**
     * 0105 辫状度 0..1：山前/山间宽谷（起伏系数 0.35–0.85）、槽半宽 ≥4 格、河面高出海面 ≥8、非干河床、非峡湾——现实辫状河在
     * 冰川外缘与山前（泥沙多、坡度中等、两岸不受约束）：新西兰坎特伯雷平原、阿拉斯加、喜马拉雅山前。
     */
    static final double BRAID_WL = 16;
    private static final ThreadLocal<double[]> CARVE_Q = ThreadLocal.withInitial(() -> new double[2]);

    static double braid(Channel ch, double ww) {
        if (ch.wash || ch.fj > 0.05 || ww <= 3.5 || ch.level <= SEA + 8) return 0;
        double[] cq = CARVE_Q.get();
        double[] gl = com.wegener.terrain.Relief.geology(cq[0], cq[1]);
        double sup = Math.max(0, gl[10] - 15) * gl[11];   // 0129 改由地质产沙（抬升 × 可蚀性）驱动
        if (sup < 20) {
            double[] up = unwarp(ch.upX, ch.upZ);
            double[] gu = com.wegener.terrain.Relief.geology(up[0], up[1]);
            sup = Math.max(sup, 0.8 * Math.max(0, gu[10] - 15) * gu[11]);
        }
        // 高山深切峡谷段无宽沙洲（只在非陡峭峡谷段按产沙供源强度起辫）
        return sstep01((sup - 6) / 14) * (1 - sstep01((ch.relief - 0.75) / 0.1))
             * sstep01((ww - 3.5) / 2.5) * sstep01((ch.level - SEA - 8) / 8);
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
        double fpW = ch.width * 2.2;
        fpW = Math.min(valleyW - 8, ch.belt + Math.max(fpW + FJORD_FLOOR * Math.max(0, valleyW - ch.belt - fpW), FJORD_MIN_FLOOR));
        if (ch.vdist <= fpW) return Math.min(h1, Math.max(lv, ch.level));
        double vt = (ch.vdist - fpW) / (valleyW - fpW);
        return Math.min(h1, lv + (h1 - lv) * Math.pow(Math.max(0, Math.min(1, vt)), 0.45));
    }

    /** 0080m 峡谷度（0 宽缓河谷 … 1 峡谷）：干旱且切深 > ~12，或任何地方切深 > ~25。真实峡谷多出在干旱抬升区（硬岩、少植被、谷坡不退）。 */
    static double canyon(Channel ch, double cut) {
        // 0086 + 0.35·sstep((切深−60)/60)：山区河（产流加成后河源上到山里）切 100+ 格时谷坡 0.52 → 谷半宽 ~290、谷底 ~200 格被 S 形剖面压成平板；
        // 真实山区河谷越深越窄越 V（深切峡谷）
        return Math.max(ch.arid * sstep01((cut - 12) / 12), 0.6 * sstep01((cut - 25) / 25) + 0.35 * sstep01((cut - 60) / 60));
    }

    static final double PLAIN_RUN = 36;   // 0080o：浅切谷坡最小铺开宽度（格）
    static final double V_SLOPE = 0.18, V_SLOPE_CANYON = 0.75;   // 0080m：谷坡"切深/半宽"——普通（~10°）/ 峡谷
    static final double TERRACE_H = 5;                          // 0080m：峡谷台阶高
    static final double BANK_W = 1.0, FP_W = 1.2;               // 0080m：岸宽 / 泛滥平原宽（×河半宽）
    static final double VALLEY_MAX = 400;                       // 0080m：谷半宽上限——须 < 一整格（512）：查询窗外圈与窗心格至少隔一格，
                                                                // 更宽的谷会伸出查询窗、在窗边被截成直线折痕（试过 640，山区图实证）
    static final double FP_RISE = 1.0;        // 0080k：泛滥平原高出水面（河岸 1 格）
    static final double FJORD_FLOOR = 0.4;    // 0080g：峡湾平底占谷壁宽的比例
    static final double FJORD_MIN_HALF = 64, FJORD_MIN_FLOOR = 44;   // 0080g：峡湾谷半宽 / 平底半宽下限
    static final double LAKE_DEPTH = 6.0;
    static final double LAKE_SHORE_K = 3.0;   // 0080f：湖床刻深 = min(LAKE_DEPTH, K·原水深)   // 0063m 湖床雕刻深度（P2：河槽 DEPTH_BASE=1.5 的湖版，湖=平床）

    /** 水面（河/湖），无水返回 NaN。 */
    public static double waterLevel(double x, double z) {
        // 0063l：深度测试用 finalHeight（河床）——灌水面对玩家所见的床（D6：finalHeight
        // 仅供密度与灌水）。湖面回水淹没出流/入流河口段（床已挖到水位之下=湖臂，治接触）。
        double nw = nearWetLakeLevel(x, z);
        double bed = Double.NaN;
        if (!Double.isNaN(nw)) {
            bed = finalHeight(x, z);
            if (bed < nw) {
                double lake = lakeLevelAt(x, z, bed);
                if (!Double.isNaN(lake)) return lake;
            }
        }
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));
        if (CHCOLS.get(k) == null) {
            long k0 = com.wegener.util.HashKeys.of(((long) Math.floor(x)) * 4, ((long) Math.floor(z)) * 4);
            Object c0 = CHCOLS.get(k0);
            if (c0 instanceof NullMark) return Double.NaN;
            if (c0 instanceof Channel ch0 && ch0.second == null && ch0.dist > Math.max(1.0, ch0.width) + 6.0) return Double.NaN;
            if (!mayHitWetChannel(x, z, 0.0)) return Double.NaN;
        }
        Channel ch = channelAt(x, z);
        if (ch == null || ch.wash || ch.dist >= Math.max(1.0, ch.width)) return Double.NaN;   // 0080m：湿槽半宽 ≥ 1
        // 0112 悬河：床面比本河河床（水面 − 河深）还低 3 格以上 = 这里被别的（更低的）河谷刻穿了，本河的水不灌（停在谷缘）
        if (Double.isNaN(bed)) bed = finalHeight(x, z);
        if (ch.level - bed > ch.depth + 3) return Double.NaN;
        return ch.level;
    }

    /** 0112 本列河段的峡湾度 0..1（寒带近海 U 谷），无河段 0——起伏层在峡湾谷底整片渐隐用。 */
    public static double fjordness(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch == null ? 0 : ch.fj;
    }

    /** 0081a 河谷归一距离（到本段河谷中线 / 谷半宽；&lt;1 在谷内），无河段 +∞——起伏层谷内渐隐用。 */
    public static double valleyNorm(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch == null ? Double.POSITIVE_INFINITY : ch.norm;
    }

    /** 0086 到河槽边的距离（格；无河段 +∞）——起伏层谷内按绝对距离渐隐用。 */
    public static double riverEdgeDistance(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch == null ? Double.POSITIVE_INFINITY : Math.max(0, ch.dist - Math.max(1.0, ch.width));
    }

    /** 0083 到河谷边缘的距离（格；谷内 0，无河段 +∞）——起伏层"谷—岭"用。norm = min(dist, vdist)/谷半宽。 */
    public static double valleyEdgeDistance(double x, double z) {
        Channel ch = channelAt(x, z);
        if (ch == null) return Double.POSITIVE_INFINITY;
        if (ch.norm <= 1) return 0;
        double m = Math.min(ch.dist, ch.vdist);
        return m - m / ch.norm;
    }

    /** 0081b 本格与 8 邻格中湿湖的最高湖面，无 NaN——起伏层"地面不低于湖面"用（0132 改走纯湖判定 lakeLevelOf + 按粗格缓存，免触发非湖邻格 solve）。 */
    public static double nearWetLakeLevel(double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
        long k = key(cx, cz);
        Double cached = WET_NEAR.get(k);
        if (cached != null) return cached;
        double lv = Double.NaN;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                double nb = lakeLevelOf(cx + dx, cz + dz);
                if (!Double.isNaN(nb) && (Double.isNaN(lv) || nb > lv)) lv = nb;
            }
        }
        if (WET_NEAR.size() > CACHE_MAX) WET_NEAR.clear();
        WET_NEAR.put(k, lv);
        return lv;
    }

    /** 湖面水位（渲染/度量用，不含河道水），非湖 NaN。 */
    public static double lakeWaterLevel(double x, double z) {
        double nw = nearWetLakeLevel(x, z);
        if (Double.isNaN(nw)) return Double.NaN;
        double bed = finalHeight(x, z);
        return bed < nw ? lakeLevelAt(x, z, bed) : Double.NaN;
    }

    /** 湖面判定：本格湖 → 流域链终点湖（0061e）→ 亚格连通分量（0063l 环带）。h=床高。 */
    static double lakeLevelAt(double x, double z, double h1) {
        int cx = cellX(x), cz = cellZ(z);
        double cLvl = lakeLevelOf(cx, cz);
        if (!Double.isNaN(cLvl) && h1 < cLvl) return cLvl;   // 本格即湖
        // 0080i：删去 0061e"链终点法"（本格流向链终于湖且低于湖面即灌湖水）——它不查连通，审阅实测 46% 的湖面由它产生、
        // 其中约四分之一离湖本体 ≥512 格（把流域里所有低于湖面的洼地都灌了）。湖外的水只由下面的连通域判定给出。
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
        double vlevel;   // 0080n：平滑中线上对应位置的水位（谷底/谷坡用）
        double relief = 1;   // 0080t：起伏系数 = 1 − 低平度（平原 ~0.1 … 山区 ~0.9）——岸高 / 泛滥平原 / 河面余量按它缩放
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
        Channel second;  // 0080g：次近河段（谷面取两者较低 → 两河谷交界处不跳）
        double shoal() {
            double s = shoal;
            if (Double.isNaN(s)) shoal = s = wash ? 0 : shoalFactor(side, kap, cpx, cpz, rawLevel);
            return s;
        }
        @Override public String toString() {
            return String.format("d=%.0f w=%.1f lvl=%.1f", dist, width, level);
        }
    }

    /** 本列河槽：遍历本格+8 邻格河段取最近（含蜿蜒侧摆）。0065 列缓存（0.25 格量化）。 */
    static Channel channelAt(double x, double z) {
        return channelAt(x, z, Double.NaN);
    }

    static Channel channelAt(double x, double z, double h1pre) {
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));
        CMemo m = cmemo();
        if (k != Long.MIN_VALUE && m.lastChKey == k) return m.lastCh instanceof Channel cc ? cc : null;
        Object cached = CHCOLS.get(k);
        if (cached == null) {
            Channel r = channelAtUncached(x, z, h1pre);
            cached = r != null ? r : NULL_MARK;
            if (CHCOLS.size() > CHCOL_CACHE_MAX) CHCOLS.clear();
            CHCOLS.put(k, cached);
        }
        m.lastChKey = k;
        m.lastCh = cached;
        return cached instanceof Channel cc ? cc : null;
    }

    private static final NullMark NULL_MARK = new NullMark();
    private static final class NullMark {}

    static Channel channelAtUncached(double x, double z) {
        return channelAtUncached(x, z, Double.NaN);
    }

    /** @param h1pre 本列原地形的预填值（NaN = 惰性求细地形）。 */
    static Channel channelAtUncached(double x, double z, double h1pre) {
        Channel best = null;
        // 蜿蜒：连续向量场扭曲查询点（0061f），对所有河段一致
        double[] w = warp(x, z);
        double wx = w[0], wz = w[1];
        // 0080i：窗以扭曲后的点所在格为中心（河段几何定义在扭曲空间）、半径 CH_WIN=2。原以未扭曲点定 3×3 窗：
        // 扭曲（≤390 格）会让河谷落到窗外；且出海延伸段（0080f）伸出本格 1.5 格、横穿下一格，3×3 窗本就装不下
        // → 河谷在格边界被齐刷刷截断（0080i 水文图实证）
        int cx = cellX(wx), cz = cellZ(wz);
        double[] bz = new double[2];
        double[] h1q = {h1pre};   // 0080j：本列原地形，惰性求（窗内没有河段的查询——大多数——不必算，W5/小溪实证）
        Piece[] win = window(cx, cz);
        for (Piece pc : win) best = consider(best, wx, wz, x, z, pc, bz, h1q);
        // 0080e：截断改为谷壁全宽（原 2.5×河宽 < 谷壁宽 3.2×河宽+1.54×河深 → 谷壁总在 2.5 倍河宽处被齐切，留陡坎/干槽）
        // 0080i：段按"距离 / 本段谷半宽"排序（consider 内已算好 norm），最佳者在其谷外即无河槽。
        // 原按绝对距离取最近两段、再看是否在谷内：3×3 查询窗随所在格变化，窗边多出的小溪会把真正所在的大河谷挤出前二
        // → 相邻两格对同一点给出"有谷/无谷"，河谷在 512 格边界上被齐刷刷截断（0080i 水文图实证）
        if (best == null || best.norm > 1) return null;
        for (Channel o = best; o != null; o = o.second) if (o.second != null && o.second.norm > 1) o.second = null;
        return best;
    }

    static final int CH_WIN = 2;   // 0080i 河段查询窗半径（格）

    /**
     * 0080s 一段候选河段（二次贝塞尔 + 水位/流量/汇入点 + 蜿蜒折线）。
     * 热路径剖析：每列都在 5×5 粗格窗里逐格查格子、上下游、入流掩码、折线缓存，哈希查表占 ~28%；
     * 同一区块的列几乎都落在一两个窗里——窗内全部河段只拼一次（按窗心缓存），每列只遍历清单。
     */
    static final class Piece {
        final double p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, est;
        final boolean wash;
        final HCell c;
        final int taper;
        final double[] jn;
        final Poly pl;
        /** 0080u 河道从陆入海（真实原地形由 ≥ 海平面变为 < 海平面）处的段参数，没有 NaN；mouth = {真实 x, z, 流向单位矢量 dx, dz}。
         *  0080w：对所有近海河段求（原只对"下游是海格"的段——粗格海岸常比真海岸靠外，真入海点在上游格的段上）。 */
        final double tMouth;
        final double[] mouth;
        /** 0080w 离岸段：段首就在海里（粗格算陆、细地形是海）——整段不用。 */
        final boolean offshore;
        final double wMax, dMax, vMaxBound, wetReach0, arid, bMinX, bMaxX, bMinZ, bMaxZ;
        final boolean canFjord;
        Piece(double p0x, double p0z, double p1x, double p1z, double p2x, double p2z, double l0, double l1, double l2,
              double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn) {
            this.p0x = p0x; this.p0z = p0z; this.p1x = p1x; this.p1z = p1z; this.p2x = p2x; this.p2z = p2z;
            this.l0 = l0; this.l1 = l1; this.l2 = l2; this.q0 = q0; this.q1 = q1; this.q2 = q2;
            this.wash = wash; this.c = c; this.est = est; this.taper = taper; this.jn = jn;
            this.pl = poly(p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, c.q, taper, jn);
            double tm = Double.NaN;
            double[] mo = null;
            boolean off = false;
            // 只查近海段（端点与控制点所在粗格有一个离海平面 ≤20）：反解扭曲 + 求原地形逐点做，冷启动成本
            boolean nearSea = !wash && Math.min(height(cellX(p0x), cellZ(p0z)), Math.min(height(cellX(p1x), cellZ(p1z)), height(cellX(p2x), cellZ(p2z)))) < SEA + 20;
            if (nearSea) {
                // 沿蜿蜒折线（扭曲空间）找第一个反解到真实位置后原地形低于海平面的点；段首就在海里 = 离岸段。
                // 先查段首、再每 MOUTH_STRIDE 点粗扫、在命中的一跨里逐点细找（逐点全扫让 W5 冷启动 25→39 ms）
                int n = pl.xs.length;
                double[] r0 = unwarp(pl.xs[0], pl.zs[0]);
                if (MacroTerrain.height(r0[0], r0[1]) < SEA) {
                    off = taper != 2;   // 汊道（taper 2）从主干的海中段分出，不算离岸
                } else {
                    int lo = 0, hi = -1;
                    for (int i = Math.min(MOUTH_STRIDE, n - 1); ; i = Math.min(i + MOUTH_STRIDE, n - 1)) {
                        double[] r = unwarp(pl.xs[i], pl.zs[i]);
                        if (MacroTerrain.height(r[0], r[1]) < SEA) { hi = i; break; }
                        lo = i;
                        if (i == n - 1) break;
                    }
                    if (hi > 0) {
                        double[] pr = unwarp(pl.xs[lo], pl.zs[lo]);
                        for (int i = lo + 1; i <= hi; i++) {
                            double[] r = i == hi ? unwarp(pl.xs[hi], pl.zs[hi]) : unwarp(pl.xs[i], pl.zs[i]);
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
            this.tMouth = tm;
            this.mouth = mo;
            this.offshore = off;
            double qMax = Math.max(0, Math.max(q0, Math.max(q1, q2)) + jnSum(jn));
            this.wMax = Discharge.halfWidth(qMax) * (1 + est) * WIDTH_VAR;
            this.dMax = Discharge.depth(qMax);
            this.canFjord = !wash && !(l0 >= SEA + 40 && l1 >= SEA + 40 && l2 >= SEA + 40);
            this.vMaxBound = this.canFjord ? Math.max(VALLEY_MAX, Math.max(3.2 * this.wMax + Math.max(this.dMax / 0.649, 400.0 / 0.6), FJORD_MIN_HALF)) : VALLEY_MAX;
            this.wetReach0 = Math.max(1.0, Discharge.halfWidth(qMax) * (1 + Math.max(est, EST_SEA)) * WIDTH_VAR);
            this.arid = wash ? 0 : sstep01((ARID_P1 - precip(cellX(p1x), cellZ(p1z))) / (ARID_P1 - ARID_P0));
            this.bMinX = Math.min(pl.minX, Math.min(p0x, Math.min(p1x, p2x)));
            this.bMaxX = Math.max(pl.maxX, Math.max(p0x, Math.max(p1x, p2x)));
            this.bMinZ = Math.min(pl.minZ, Math.min(p0z, Math.min(p1z, p2z)));
            this.bMaxZ = Math.max(pl.maxZ, Math.max(p0z, Math.max(p1z, p2z)));
        }
    }

    private static final ConcurrentHashMap<Long, Piece[]> WINDOWS = new ConcurrentHashMap<>();

    /** 扭曲空间点 → 真实位置（反解 w = p − meander(p)，不动点迭代）。 */
    static double[] unwarp(double wx, double wz) {
        double px = wx, pz = wz;
        for (int it = 0; it < 8; it++) {
            double nx = wx + meander(px, pz + 7.3), nz = wz + meander(px + 11.1, pz);
            px = nx; pz = nz;
        }
        return new double[]{px, pz};
    }

    /**
     * 0080u 粗格 (cx,cz) 的入海口：{真实 x, z, 流向 dx, dz, 流量}；不是入海格或河道没穿过海岸线 → null。
     * 给 W4 沉积层堆三角洲扇（以真实入海点为心，不再按粗格心 → 海格心的 3/4 处估——粗格海岸常比真海岸靠内上百格）。
     */
    public static double[] mouthAt(int cx, int cz) {
        long k = key(cx, cz);
        double[] v = MOUTHS.get(k);
        if (v == null) {
            v = NO_MOUTH;
            // 内陆格（3×3 粗格都高出海平面 20 以上）不会有入海点，免建窗口（W5 冷启动）
            boolean near = false;
            for (int dz = -1; dz <= 1 && !near; dz++) for (int dx = -1; dx <= 1; dx++) if (height(cx + dx, cz + dz) < SEA + 20) { near = true; break; }
            HCell c = near ? cell(cx, cz) : null;
            if (c != null && c.river && !c.wash) {
                for (Piece pc : cellPieces(cx, cz)) {
                    if (pc.c != c || pc.mouth == null || pc.taper == 2) continue;
                    v = new double[]{pc.mouth[0], pc.mouth[1], pc.mouth[2], pc.mouth[3], Math.max(0, c.q)};
                    if (pc.taper == 0) break;   // 主干优先
                }
            }
            if (MOUTHS.size() > CACHE_MAX) MOUTHS.clear();
            MOUTHS.put(k, v);
        }
        return v == NO_MOUTH ? null : v;
    }

    private static final ConcurrentHashMap<Long, double[]> MOUTHS = new ConcurrentHashMap<>();
    private static final double[] NO_MOUTH = new double[0];
    private static final Piece[] NO_PIECES = new Piece[0];

    /** 窗心粗格 (cx,cz) 的 5×5 窗内全部河段（缓存）。水文格求解后不变、且与求解顺序无关（0069），清单是纯函数。 */
    static Piece[] window(int cx, int cz) {
        long k = key(cx, cz);
        Piece[] w = WINDOWS.get(k);
        if (w != null) return w;
        w = buildWindow(cx, cz);
        if (WINDOWS.size() > CACHE_MAX) WINDOWS.clear();
        WINDOWS.put(k, w);
        return w;
    }

    private static void addPiece(java.util.List<Piece> list, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn) {
        Piece pc = new Piece(p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn);
        // 0080w：离岸段（段首就在海里）不用——粗格算陆、细地形是海的格上的河段整段在海里：堆在它"入海点"的三角洲成了离岸孤岛，
        // 近乎笔直的段的河谷擦到岸边又把陆地刻平到海平面、刻出笔直的海岸线（用户"有的河口还是很锐利……河流和海洋的衔接不太好"）
        if (!pc.offshore) list.add(pc);
    }

    private static Piece[] buildWindow(int cx, int cz) {
        java.util.List<Piece> list = new java.util.ArrayList<>();
        double cMinX = cx * (double) CELL, cMaxX = (cx + 1) * (double) CELL;
        double cMinZ = cz * (double) CELL, cMaxZ = (cz + 1) * (double) CELL;
        for (int dz = -CH_WIN; dz <= CH_WIN; dz++) {
            for (int dx = -CH_WIN; dx <= CH_WIN; dx++) {
                int ccx = cx + dx, ccz = cz + dz;
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                // 外圈（距窗心 2 格）只有出海延伸段够得着（普通段不出本格，离窗心格至少隔一整格）：
                // 先用粗格高廉价排除不临海的格，免得为确认而求解它（求解要算流量/流向）
                if (outer) {
                    double ch = height(ccx, ccz);
                    if (ch < SEA) continue;
                    boolean coastal = false;
                    for (int u = 0; u < 8 && !coastal; u++) coastal = height(ccx + NEIGHBORS[u][0], ccz + NEIGHBORS[u][1]) < SEA;
                    if (!coastal) continue;
                    int cd = d8(ccx, ccz, ch);
                    if (cd < 0 || height(ccx + NEIGHBORS[cd][0], ccz + NEIGHBORS[cd][1]) >= SEA) continue;
                }
                HCell c = cell(ccx, ccz);
                if (!c.river && !c.wash) continue;
                if (outer && !(c.river && c.dir >= 0 && c.dir <= 7 && height(ccx + NEIGHBORS[c.dir][0], ccz + NEIGHBORS[c.dir][1]) < SEA)) continue;
                for (Piece pc : cellPieces(ccx, ccz)) {
                    if (dx != 0 || dz != 0) {
                        double pad = Math.max(1.000001 * (pc.vMaxBound + pc.pl.amax), Math.max(pc.wMax, pc.wetReach0) + 128.0);
                        if (pc.bMaxX + pad < cMinX || pc.bMinX - pad > cMaxX || pc.bMaxZ + pad < cMinZ || pc.bMinZ - pad > cMaxZ) continue;
                    }
                    list.add(pc);
                }
            }
        }
        return list.isEmpty() ? NO_PIECES : list.toArray(NO_PIECES);
    }

    /** 0132 按单格缓存河段（5×5 查询窗高度重叠，免重复构造 Poly/贝塞尔折线与近海反解）。 */
    private static Piece[] cellPieces(int ccx, int ccz) {
        long ck = key(ccx, ccz);
        Piece[] cached = CELL_PIECES.get(ck);
        if (cached != null) return cached;
        HCell c = cell(ccx, ccz);
        if (!c.river && !c.wash) {
            if (CELL_PIECES.size() > CACHE_MAX) CELL_PIECES.clear();
            CELL_PIECES.put(ck, NO_PIECES);
            return NO_PIECES;
        }
        java.util.List<Piece> list = new java.util.ArrayList<>();
        boolean wash = c.wash && !c.river;
        // 0080f：河道几何由"格心折线"改为分段二次贝塞尔——本格一段 = 上游段中点 → (控制点=本格心) → 下游段中点。
        // 相邻段在中点处位置与切线都连续（C1），格心处不再有折角；支流各自一段，汇入下游段中点时切线一致。
        double ccX = cellCenter(ccx), ccZ = cellCenter(ccz);
        double lvC = wash ? height(ccx, ccz) : c.level;
        double qC = Math.max(0, c.q);
        // 下游端
        double outX = ccX, outZ = ccZ, lvOut = lvC, qOut = qC;
        double est = 0;   // 0080m 河口展宽系数（入海/入湖段：宽 ×(1 + est·t²)）
        if (c.dir >= 0 && c.dir <= 7) {
            int dnx = ccx + NEIGHBORS[c.dir][0], dnz = ccz + NEIGHBORS[c.dir][1];
            outX = 0.5 * (ccX + cellCenter(dnx));
            outZ = 0.5 * (ccZ + cellCenter(dnz));
            if (!wash) {
                HCell dn = cell(dnx, dnz);
                if (dn.river) {
                    // 0080o：格边界上的流量 = 上游（本格）自身流量；原取两格平均 → 干流在汇流点之前就变宽、支流在格边界先被撑宽再收细
                    //（用户"河流在交汇处突然变细，实则应该变粗"）。岸高仍按原平均流量（水位不变）
                    lvOut = midLevel(lvC, dn.level, ccx, ccz, c.dir, 0.5 * (qC + Math.max(0, dn.q)));
                } else if (!dn.lake && dn.dir < 0) {
                    // 0080f：下游是出海口格——其格心可能仍在陆上（粗格海岸），原先河道止于两格心中点，
                    // 离真海岸还差一两百格成"断头河"。延伸到出海格心再外推半格、末端水位落到海平面
                    outX = cellCenter(dnx) + 0.5 * (cellCenter(dnx) - ccX);
                    outZ = cellCenter(dnz) + 0.5 * (cellCenter(dnz) - ccZ);
                    lvOut = Math.min(lvC, SEA);
                    est = EST_SEA;
                } else if (dn.lake && !dn.dryLake) {
                    est = EST_LAKE;
                }
            }
        }
        // 上游端（可能多条：各支流一段）；无上游 → 从格心起；湖面高于本格的邻湖 → 从湖心起（0063j 湖-河接触）
        int nPieces = 0, nIn = 0;
        double hHere = height(ccx, ccz);
        double[][] ins = new double[8][];   // 0080i：{inX, inZ, lvIn, qIn, 上游格 q}
        for (int u = -1; u < 8; u++) {
            double inX, inZ, lvIn, qIn;
            if (u < 0) {
                // 邻湖起点
                int lk = -1;
                for (int v = 0; v < 8; v++) {
                    // 0080s：邻格是否为（湿）湖按纯地形函数判（lakeLevelOf）。原 CELLS.get 只认已解格 → 结果依赖求解先后，
                    // 河段清单按窗口缓存后会把那时的状态冻结；改用 cell() 又要沿河链求解邻格，冷启动 ×2.3
                    double nl = lakeLevelOf(ccx + NEIGHBORS[v][0], ccz + NEIGHBORS[v][1]);
                    if (!Double.isNaN(nl) && nl > hHere) { lk = v; break; }                            HCell nb = CELLS.get(key(ccx + NEIGHBORS[v][0], ccz + NEIGHBORS[v][1]));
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
                qIn = Math.max(0, up.q);   // 0080o：格边界流量 = 上游格自身流量
                lvIn = wash || !up.river || Double.isNaN(up.level) ? lvC : midLevel(up.level, lvC, ux, uz, u, 0.5 * (qC + qIn));
                ins[nIn++] = new double[]{inX, inZ, lvIn, qIn, Math.max(0, up.q)};
                continue;
            }
            nPieces++;
            addPiece(list, inX, inZ, ccX, ccZ, outX, outZ, lvIn, lvC, lvOut, qIn, qC, qOut, wash, c, est, 0, null);
        }
        if (nIn > 0) {
            // 0080i 两两汇合：审阅实测 24% 的汇合点是 ≥3 条同汇一点（各上游段都经格心连到同一下游中点 → 星形）。
            // 改为：流量最大的上游是主干（上游中点 → 格心 → 下游中点，与原来相同）；其余支流按流量依次在主干的
            // 不同位置并入。支流段起点切线仍指向格心（与上游格的段 C1 衔接），终点落在主干上。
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
            // 0080o 主干流量：上游端 = 主干上游格自身流量，每个并入点处平滑加上该支流流量（JOIN_RAMP），本格产流沿程加，段尾 = qC
            double[] jn = nIn > 1 ? new double[2 * (nIn - 1)] : null;
            for (int k = 1; k < nIn; k++) { jn[2 * (k - 1)] = joins[k]; jn[2 * (k - 1) + 1] = ins[k][4]; }
            double qM = m[3], qEnd = Math.max(qM, qC - qTrib);
            nPieces++;
            addPiece(list, m[0], m[1], ccX, ccZ, outX, outZ, m[2], lvC, lvOut, qM, qM, qEnd, wash, c, est, 0, jn);
            addDelta(list, m[0], m[1], ccX, ccZ, outX, outZ, m[2], lvC, lvOut, qM, qM, qEnd, est, wash, c, jn);
            Poly mainPoly = poly(m[0], m[1], ccX, ccZ, outX, outZ, qM, qM, qEnd, est, wash, c.q, 0, jn);
            for (int k = 1; k < nIn; k++) {
                double[] tr = ins[k];
                double p1x = tr[0] + 0.5 * (ccX - tr[0]), p1z = tr[1] + 0.5 * (ccZ - tr[1]);
                double tj = joins[k];
                double a0 = (1 - tj) * (1 - tj), a1 = 2 * tj * (1 - tj), a2 = tj * tj;
                double[] jp = polyAt(mainPoly, tj);   // 0080n：并入点取主干蜿蜒折线上的点（取贝塞尔中线点会与弯曲的主干脱开）
                double jx = jp[0], jz = jp[1];
                double lvJ = Double.isNaN(m[2]) || Double.isNaN(lvC) || Double.isNaN(lvOut) ? lvC : a0 * m[2] + a1 * lvC + a2 * lvOut;
                double lvT = Double.isNaN(tr[2]) || Double.isNaN(lvJ) ? lvJ : Math.max(lvJ, 0.5 * (tr[2] + lvJ));
                nPieces++;
                addPiece(list, tr[0], tr[1], p1x, p1z, jx, jz,
                                tr[2], lvT, lvJ, tr[4], tr[4], tr[4], wash, c, 0, 1, null);   // 0080o：支流全程自身流量
            }
        }
        if (nPieces == 0) {   // 源头：从格心起（退化贝塞尔 = 直线 格心→下游中点）
            addPiece(list, ccX, ccZ, ccX, ccZ, outX, outZ, lvC, lvC, lvOut, qC, qC, qOut, wash, c, est, 0, null);
            addDelta(list, ccX, ccZ, ccX, ccZ, outX, outZ, lvC, lvC, lvOut, qC, qC, qOut, est, wash, c, null);
        }
        Piece[] p = list.isEmpty() ? NO_PIECES : list.toArray(NO_PIECES);
        if (CELL_PIECES.size() > CACHE_MAX) CELL_PIECES.clear();
        CELL_PIECES.put(ck, p);
        return p;
    }
    static final double JOIN_MIN = 0.2, JOIN_MAX = 0.85, JOIN_LEAD = 0.15, JOIN_SEP = 0.15;   // 0080i 支流并入主干的位置参数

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
    private static Channel consider(Channel best, double wx, double wz, double x, double z, Piece pc, double[] out, double[] h1box) {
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
        // 折线上最近点（先求几何距离，再按阈值惰性求细地形 h1，避免谷外无谓的 MacroTerrain.height）
        int n = pl.xs.length, bi = 0;
        double bd2 = Double.MAX_VALUE, bu = 0;
        int ck = 0;
        double cd = Double.MAX_VALUE;
        for (int k = 0; k < n; k += 4) {   // 粗找：隔 4 点（点距 8 → 32 格）
            double ddx = pl.xs[k] - wx, ddz = pl.zs[k] - wz, dd = ddx * ddx + ddz * ddz;
            if (dd < cd) { cd = dd; ck = k; }
        }
        // 细找：粗找最近点前后各 8 段（蜿蜒摆幅 < 32 格时最近段必在其中；更大摆幅时最近点仍是一个合理的局部最近）
        for (int k = Math.max(0, ck - 8); k + 1 < Math.min(n, ck + 9); k++) {
            double ax = pl.xs[k], az = pl.zs[k], ex = pl.xs[k + 1] - ax, ez = pl.zs[k + 1] - az;
            double sl2 = ex * ex + ez * ez;
            double u = sl2 <= 0 ? 0 : Math.max(0, Math.min(1, ((wx - ax) * ex + (wz - az) * ez) / sl2));
            double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
            if (d2 < bd2) { bd2 = d2; bi = k; bu = u; }
        }
        double d = Math.sqrt(bd2);
        closestOnQuad(wx, wz, p0x, p0z, p1x, p1z, p2x, p2z, out);
        double vd = out[0], tv = out[1];
        if (Math.min(d, vd) / (vMaxBound + pl.amax) >= thr) return best;
        double h1q = h1(h1box, x, z);
        double vMax = Math.min(VALLEY_MAX, 1 + BANK_W * 4 + (FP_W + 1) * wMax + Math.max(PLAIN_RUN, Math.max(0, h1q - SEA) / V_SLOPE));
        if (pc.canFjord) {
            vMax = Math.max(vMax, Math.max(3.2 * wMax + Math.max(dMax / 0.649, Math.max(0, h1q - SEA) / 0.6), FJORD_MIN_HALF));
        }
        if (Math.min(d, vd) / (vMax + pl.amax) >= thr) return best;
        if (thr != Double.MAX_VALUE && vd / (vMax + pl.amax) >= thr) return best;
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
        if (wash) {
            // 0064 干河床：窄浅刻床，无水
            ch.wash = true;
            ch.width = WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0, c.q));
            ch.depth = 0.9 + 0.4 * Math.sqrt(Math.max(0, c.q));
            ch.level = a0 * l0 + a1 * l1 + a2 * l2;
            ch.vlevel = ch.level;
            return finish(best, ch, h1q, thr);
        }
        double q = qAt(t, q0, q1, q2, jn);
        // 0064 NaN 兜底：任一端水位 NaN 时退到格水位/格高
        double lv;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = !Double.isNaN(l1) ? l1 : height(cellX(p1x), cellZ(p1z));
        } else {
            lv = a0 * l0 + a1 * l1 + a2 * l2;
        }
        // 0080m 河口展宽；0080u 改按真实入海点：入海前 ~200 格内平滑展成喇叭口，最宽处在海岸线上。
        // 原按段参数 (1+est·t²)，最宽处在已伸进海里的段尾，海里的河槽又渐隐（0080t）→ 河口展宽看不见（用户"河流在河口对地形的作用没有体现出来"）
        double fw;
        if (!Double.isNaN(pc.tMouth)) {
            double segLen = Math.max(1, pl.ts.length * POLY_STEP);
            // 0080w：越过入海点、穿出三角洲扇（扇沿流向半长 1.25R，R = 30+14√q，同 MacroErosion）再 20 格以外不再参与——
            // 海里河槽本就渐隐；段的河谷沿海岸擦过时会把岸刻平成直边。试过 40 格：大河的河道截在扇中间，河没穿出三角洲
            double fanLen = 1.25 * (30 + 14 * Math.sqrt(Math.max(0, c.q))) + 20;
            if (t > pc.tMouth + fanLen / segLen) return best;
            double dT = Math.min(0.5, 200 / segLen);
            fw = 1 + EST_SEA * sstep01((t - (pc.tMouth - dT)) / dT);
        } else {
            fw = 1 + est * t * t;
        }
        double w0 = Discharge.halfWidth(q);   // 0123 与小溪同一定律
        // 0108 宽度沿程变化：弯道越急越宽（曲率 × 半宽 0.04→0.24 渐起，最多 +35%）+ 沿河 λ120 固定波长 ±~15%——原同一段河从头到尾等宽，像管子
        double bendW = 1 + 0.35 * sstep01((Math.abs(kap) * w0 - 0.04) / 0.2);
        double b0 = (1 - tv) * (1 - tv), b1 = 2 * tv * (1 - tv), b2 = tv * tv;
        ch.vlevel = Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2) ? lv : b0 * l0 + b1 * l1 + b2 * l2;
        ch.depth = Discharge.depth(q);
        ch.level = lv;
        ch.arid = pc.arid;
        double cap0 = Math.max(h1q - (0.2 + 0.8 * ch.relief), SEA);
        double lvSnap0 = seaSnap(!Double.isNaN(lv) && lv > cap0 ? cap0 : lv);
        double vlvSnap0 = Double.isNaN(ch.vlevel) ? lvSnap0 : seaSnap(Math.min(ch.vlevel, cap0));
        double wub = w0 * fw * bendW * 1.15;
        double fpWMax = pl.amax + Math.max(1.0, wub) + BANK_W * 4 + FP_W * wub;
        double cut0 = Math.max(0, h1q - vlvSnap0 - FP_RISE * ch.relief);
        double kCan0 = canyon(ch, cut0);
        double slp0 = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * kCan0;
        double vBound = Math.min(VALLEY_MAX, fpWMax + Math.max(2, Math.max(cut0 / slp0, PLAIN_RUN * sstep01(cut0 / 1.5))));
        if (lv < SEA + 40) {
            vBound = Math.max(vBound, pl.amax + Math.max(wub + wub * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1q - lvSnap0) / 0.6), FJORD_MIN_HALF));
        }
        if (Math.min(d, vd) / vBound >= thr) return best;
        double varW = 1 + 0.3 * Math.max(-0.5, Math.min(0.5, com.wegener.terrain.Relief.fbmPublic(seed() ^ 0x81D7L, cpx, cpz, 120, 2, 0.5)));
        // 0112 河源收窄：流量 2→10 宽度 0.45→1 倍——原河一出现（q≈4）就 6 格多宽、上游无渐细，看着像断流（用户 (4192,11503)）
        // 0123 去掉河源收窄（0112 headW）：统一定律下河源 q≈4 本就 ~8.5 格、与最大的小溪连续
        ch.width = w0 * fw * bendW * varW;
        ch.fj = lv >= SEA + 40 ? 0 : sstep01((SEA + 40 - lv) / 10) * sstep01((-1 - com.wegener.climate.MacroClimate.temperature(x, z)) / 2);   // 0062 峡湾；0080o 渐变（−1→−3 °C、水位 海平面+40→+30）
        ch.rawLevel = lv;
        ch.level = lvSnap0;
        ch.vlevel = vlvSnap0;
        ch.norm = Math.min(ch.dist, ch.vdist) / valleyHalfWidth(ch, h1q);
        if (ch.norm >= thr) return best;
        ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz;
        return insertTopK(best, ch);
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
    static Poly poly(double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn) {
        long k = Double.doubleToLongBits(p0x) * 31 + Double.doubleToLongBits(p0z);
        k = k * 31 + Double.doubleToLongBits(p1x); k = k * 31 + Double.doubleToLongBits(p1z);
        k = k * 31 + Double.doubleToLongBits(p2x); k = k * 31 + Double.doubleToLongBits(p2z);
        k = k * 31 + Double.doubleToLongBits(q0); k = k * 31 + Double.doubleToLongBits(q1); k = k * 31 + Double.doubleToLongBits(q2);
        k = k * 31 + Double.doubleToLongBits(est); k = k * 31 + (wash ? 1 : 0); k = k * 31 + taper;
        if (jn != null) for (double v : jn) k = k * 31 + Double.doubleToLongBits(v);
        Poly cached = POLY.get(k);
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
            double m = meanderOffset(bx, bz, w) * (a0 * lw0 + a1 * lw1 + a2 * lw2) * tf;
            amax = Math.max(amax, Math.abs(m));
            xs[i] = bx - tgz / tl * m;
            zs[i] = bz + tgx / tl * m;
            ts[i] = t;
            minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]); minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
        }
        for (int i = 1; i < n; i++) {   // 离散有符号曲率（左弯正）
            double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
            double l1 = Math.hypot(ex1, ez1), l2 = Math.hypot(ex2, ez2);
            kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
        }
        kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
        Poly pl = new Poly();
        pl.xs = xs; pl.zs = zs; pl.ts = ts; pl.kap = kap;
        pl.minX = minX; pl.maxX = maxX; pl.minZ = minZ; pl.maxZ = maxZ; pl.amax = amax;
        pl.lw0 = lw0; pl.lw1 = lw1; pl.lw2 = lw2;
        if (POLY.size() > CACHE_MAX) POLY.clear();
        POLY.put(k, pl);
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

    static final class Poly { double[] xs, zs, ts, kap; double minX, maxX, minZ, maxZ, amax, lw0, lw1, lw2; }
    private static final ConcurrentHashMap<Long, Poly> POLY = new ConcurrentHashMap<>();

    /** 折线上参数 t 处的点（支流并入点、汊道分出点）。 */
    static double[] polyAt(Poly pl, double t) {
        int n = pl.xs.length - 1;
        double f = Math.max(0, Math.min(n, t * n));
        int i = Math.min(n - 1, (int) f);
        double u = f - i;
        return new double[]{pl.xs[i] + (pl.xs[i + 1] - pl.xs[i]) * u, pl.zs[i] + (pl.zs[i + 1] - pl.zs[i]) * u};
    }

    /** 蜿蜒偏移：几层固定格距的值噪声，权重按河宽挑（见 poly）。 */
    static double meanderOffset(double x, double z, double w) {
        double pref = MEANDER_PER_W * w, sum = 0, gs = 0;
        for (int k = 0; k < MW_K.length; k++) {
            double u = Math.log(MW_K[k] / pref);
            double g = Math.exp(-u * u / (2 * 0.6 * 0.6));
            if (g < 0.05) continue;   // 权重很小的层不算
            // 0080o：梯度噪声在每个格点处为 0，一个格距内正负各摆一次——半波长 ≈ 格距/2，比设计（≈ 格距）紧一倍，
            // 细河摆幅 ~15 格、半波长 ~12 格 → 锯齿。格点间距取 2 倍 MW_K，半波长回到 ≈ MW_K
            sum += g * MW_K[k] * gradNoise(seed() ^ (0x3EA1L + 0x9E37L * k), x, z, 2 * MW_K[k]);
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
    static double shoalFactor(double side, double kap, double ptx, double ptz, double lv) {
        double s = 0;
        if (side * kap > 0) s = Math.min(1, Math.abs(kap) * SHOAL_R);        // 弯道内侧（0080n：按蜿蜒折线的真实曲率）
        double n = 0.5 + 0.5 * valueNoise(seed() ^ 0x5A0AL, ptx, ptz, SHOAL_WL);
        s = Math.max(s, sstep01((n - 0.55) / 0.2));                          // 浅滩斑块
        if (lv < SEA + 3) s = Math.max(s, 0.8);                               // 低平近海
        return s;
    }

    private static double sstep01(double t) {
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
        // 0080t：河面低于本列原地形的余量按起伏缩放（平原 ~0.2 格 → 与岸齐平；山区 ~1 格）。用户"平原河流、小溪应该和河岸一样高"
        double cap = Math.max(h1q - (0.2 + 0.8 * ch.relief), SEA);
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
    private static void addDelta(java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double qOut, double est,
                                 boolean wash, HCell c, double[] jn) {
        double qMouth = qOut + jnSum(jn);
        // 0080w：不再分汊——汊道是两端不蜿蜒的直线段，在三角洲扇上刻出笔直的水道（用户"有的河口还是很锐利"）；三角洲由扇给、主河道穿扇入海
        if (DELTA_BRANCHES_OFF) return;
        if (wash || est != EST_SEA || qMouth < DELTA_Q) return;
        // 分汊点靠近格心（t=0.3，多在陆上）：入海段一直伸到粗格"海格"里，粗格海岸常比真海岸靠内，段中点已在深水
        double t = 0.3, a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double[] sp = polyAt(poly(p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, qOut, est, false, c.q, 0, jn), t);   // 0080n：主干蜿蜒折线上的点
        double sx = sp[0], sz = sp[1];
        double ls = Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2) ? l1 : a0 * l0 + a1 * l1 + a2 * l2;
        double vx = p2x - sx, vz = p2z - sz;
        for (int sgn = -1; sgn <= 1; sgn += 2) {
            double[] e = branchEnd(sx, sz, vx, vz, sgn);
            if (e == null) continue;
            double ex = e[0], ez = e[1];
            addPiece(list, sx, sz, 0.5 * (sx + ex), 0.5 * (sz + ez), ex, ez,
                     ls, 0.5 * (ls + SEA), SEA, qMouth * DELTA_QF, qMouth * DELTA_QF, qMouth * DELTA_QF, false, c, est, 2, null);
        }
    }

    /**
     * 0080o 汊道终点：主干方向转 ±DELTA_ANG、长 |v|×f。河段几何在扭曲空间，按扭曲空间"转到海里"的终点反解回真实位置可能落在岸上
     * → 汊道在离海几十格处断头（0080o 水文图实证：摆幅一变就落到岸上）。反解后原地形不在海平面 2 格以下就加长（f 到 2），仍不入海不出这条汊道。
     */
    private static double[] branchEnd(double sx, double sz, double vx, double vz, int sgn) {
        long k = Double.doubleToLongBits(sx) * 31 + Double.doubleToLongBits(sz);
        k = k * 31 + Double.doubleToLongBits(vx); k = k * 31 + Double.doubleToLongBits(vz); k = k * 31 + sgn;
        double[] c = BRANCH_END.get(k);
        if (c != null) return c.length == 0 ? null : c;
        double ca = Math.cos(sgn * DELTA_ANG), sa = Math.sin(sgn * DELTA_ANG);
        double rx = vx * ca - vz * sa, rz = vx * sa + vz * ca;
        double[] r = new double[0];
        for (double f = 1; f <= 2.001; f += 0.25) {
            double ex = sx + rx * f, ez = sz + rz * f;
            double px = ex, pz = ez;
            for (int it = 0; it < 8; it++) {   // 反解扭曲 w = p − meander(p)
                double nx = ex + meander(px, pz + 7.3), nz = ez + meander(px + 11.1, pz);
                px = nx; pz = nz;
            }
            if (MacroTerrain.height(px, pz) < SEA - 2) { r = new double[]{ex, ez}; break; }
        }
        if (BRANCH_END.size() > CACHE_MAX) BRANCH_END.clear();
        BRANCH_END.put(k, r);
        return r.length == 0 ? null : r;
    }

    private static final ConcurrentHashMap<Long, double[]> BRANCH_END = new ConcurrentHashMap<>();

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
    /** 0080n 谷底半宽（量到平滑中线）：蜿蜒带 + 湿槽 + 岸 + 泛滥平原。 */
    static double floorHalfWidth(Channel ch) {
        // 岸宽取上限（不随浅滩度变）：浅滩度随最近折线段的曲率正负翻转，谷底宽跟着跳 → 谷壁上一道道横纹
        return ch.belt + Math.max(1.0, ch.width) + BANK_W * 4 + FP_W * ch.width;
    }

    static double valleyHalfWidth(Channel ch, double h1) {
        if (ch.fj >= 1) return valleyHalfWidthFjord(ch, h1);
        if (ch.fj <= 0) return valleyHalfWidthRiver(ch, h1);
        return Math.max(valleyHalfWidthFjord(ch, h1), valleyHalfWidthRiver(ch, h1));
    }

    /** 0080g：冰川槽谷宽，平底宽度不随切深变。 */
    static double valleyHalfWidthFjord(Channel ch, double h1) {
        return ch.belt + Math.max(ch.width + ch.width * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1 - ch.level) / 0.6), FJORD_MIN_HALF);
    }

    static double valleyHalfWidthRiver(Channel ch, double h1) {
        double fpW = floorHalfWidth(ch);
        double cut = Math.max(0, h1 - (Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel) - FP_RISE * ch.relief);
        double k = canyon(ch, cut);
        double slope = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * k;
        // 0080o：浅切（平原）时谷坡至少铺开 PLAIN_RUN·sstep(切深/1.5)——原按坡 0.18 只铺 ~6 格，平原上谷底边缘成一道
        // 长直的 1 格陡坎（用户"河谷切口在平原不够平滑"）
        return Math.min(VALLEY_MAX, fpW + Math.max(2, Math.max(cut / slope, PLAIN_RUN * sstep01(cut / 1.5))));
    }

    /** 列到河段（本格心→下游格心）的距离 + 沿段参数。
     *  0061c：侧摆按投影点连续位移（原按段中点分段常数——折线感/方形感来源之一）。
     *  0063h：outlet 格段起点延伸进湖（湖面高于本格的邻湖格心）——否则渠道只画
     *  本格心→下游，湖-河间隔 ~250 格旱带，穿流在图上不可见（像素实证 0% 接触）。 */
    static double meander(double x, double z) {
        // 0061g/h：双频——大弯 λ2000 + 小弯 λ620；0063j：三频（用户"平地不够弯"）——
        // 平原大摆幅 λ5200 + 中弯 λ2200 + 小弯 λ640，总幅 ≤420（channelAt 3×3 胞窗安全上限）
        double m = 70 * valueNoise(seed() ^ 0x61ECL, x, z, 5200)
             + 210 * valueNoise(seed() ^ 0x61EAL, x, z, 2200)   // 0080i：240→210，总幅 390 + 小尺度蜿蜒（大河 ≤~40）≈ 原 420 胞窗上限
             + 110 * valueNoise(seed() ^ 0x61EBL, x, z, 640);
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

    /** 0132 是否海格或湖格（不触发下游河链与流量求解；Creeks 建格/干沟预筛用）。 */
    public static boolean isSeaOrLakeCell(double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
        HCell c = CELLS.get(key(cx, cz));
        if (c != null) return c.dir == -1 || c.lake;
        double h = height(cx, cz);
        if (h < SEA) return true;
        return isLakeCell(cx, cz, h, fillLevel(cx, cz));
    }

    /** 0132 粗格 D8 流向（−1 海，−2 湖/无去向，0..7 邻格方向——不触发上游汇水区与下游河链求解）。 */
    public static int cellDir(double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
        HCell c = CELLS.get(key(cx, cz));
        if (c != null) return c.dir;
        double h = height(cx, cz);
        if (h < SEA) return -1;
        if (isLakeCell(cx, cz, h, fillLevel(cx, cz))) return -2;
        int d = d8(cx, cz, h);
        return d < 0 ? -2 : d;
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
        double t = (ch.norm - 0.6) / 0.4;
        if (t <= 0) return 1;
        if (t >= 1) return 0;
        return 1 - t * t * (3 - 2 * t);
    }

    /** 0132 有水河槽预筛：先查扭曲点是否在最大湿宽 + extraReach 外接框内，再查到折线段的精确距离。 */
    private static boolean mayHitWetChannel(double x, double z, double extraReach) {
        double[] w = warp(x, z);
        double wx = w[0], wz = w[1];
        Piece[] win = window(cellX(wx), cellZ(wz));
        for (Piece pc : win) {
            if (pc.wash) continue;
            double r = Math.max(pc.wMax, pc.wetReach0) + extraReach;
            Poly pl = pc.pl;
            if (wx < pl.minX - r || wx > pl.maxX + r || wz < pl.minZ - r || wz > pl.maxZ + r) continue;
            double r2 = r * r;
            double[] xs = pl.xs, zs = pl.zs;
            for (int k = 0; k + 1 < xs.length; k++) {
                double ax = xs[k], az = zs[k], ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double l2 = ex * ex + ez * ez;
                double t = l2 < 1e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) / l2));
                double dx = wx - (ax + t * ex), dz = wz - (az + t * ez);
                if (dx * dx + dz * dz <= r2) return true;
            }
        }
        return false;
    }

    /** 0132 小溪汇入大河查询（带湿槽包围盒+折线预筛，非河槽附近免走 full channelAt）。 */
    public static double channelJoinLevel(double x, double z, double extraReach) {
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));
        Object cached = CHCOLS.get(k);
        if (cached instanceof NullMark) return Double.NaN;
        if (cached == null && !mayHitWetChannel(x, z, extraReach)) return Double.NaN;
        Channel ch = cached instanceof Channel cc ? cc : channelAt(x, z);
        return (ch != null && !ch.wash && ch.dist <= ch.width + extraReach && !Double.isNaN(ch.level)) ? ch.level : Double.NaN;
    }

    /** 0064 公开河槽剖面（MacroErosion 沉积项/探针用）：[dist, width, level, depth, wash(1/0)]，无槽 null。 */
    public static double[] channelProfile(double x, double z) {
        Channel ch = channelAt(x, z);
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0, ch.shoal()};   // 0108 +浅滩度（点坝）
    }

    /** 0132 是否常流河水柱（与 WaterMask.riverWetColumn 同口径，免 double[] 分配与 shoal 计算）。 */
    public static boolean isRiverWetColumn(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch != null && !ch.wash && ch.dist <= ch.width - 1.0;
    }

    /** 0132 与 {@link #channelProfile(double, double)} 前 5 项一致，但不计算 {@code shoal}。 */
    public static double[] channelGeom(double x, double z) {
        Channel ch = channelAt(x, z);
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0};
    }

    /** 0132 是否存在河槽（免 double[] 分配与 shoal 计算）。 */
    public static boolean hasChannel(double x, double z) {
        return channelAt(x, z) != null;
    }

    /** 0132 到最近河槽中线距离（无河槽 NaN，免 double[] 分配与 shoal 计算）。 */
    public static double channelDist(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch == null ? Double.NaN : ch.dist;
    }

    /** 0132 最近河槽水位（无河槽 NaN，免 double[] 分配与 shoal 计算）。 */
    public static double channelLevel(double x, double z) {
        Channel ch = channelAt(x, z);
        return ch == null ? Double.NaN : ch.level;
    }

    /**
     * 0097 A3 湿节点采样专用：只问"离河槽多远、河多宽"（[dist, width, level, depth, wash]），原地形用平滑面代替细地形，
     * 不读写列缓存。细地形只进谷半宽估计（剪枝与谷外判定）与河面封顶，槽边几十格内的距离/河宽与 channelProfile 相同。
     * 原走 channelProfile：每个 64 格节点 25 个采样点各求一次细地形（冷启动细地形求值的近一半，W5 剖析）。
     */
    public static double[] channelProfileCoarse(double x, double z) {
        Channel ch = channelAtUncached(x, z, Double.NEGATIVE_INFINITY);
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0, ch.shoal()};
    }

    /** 0132 A3 湿节点粗查询：先过湿槽包围盒预筛，再求 coarse 河槽是否在其湿宽 + pad 内。 */
    public static boolean isChannelWetCoarse(double x, double z, double pad) {
        if (!mayHitWetChannel(x, z, pad)) return false;
        Channel ch = channelAtUncached(x, z, Double.NEGATIVE_INFINITY);
        return ch != null && !ch.wash && ch.dist <= ch.width + pad;
    }

    /** 0132 A3 湿节点预筛：节点中心 ±reach 内是否存在非干河段折线（跳过远离河道的 25 点采样）。 */
    public static boolean mayHaveChannelWaterNear(double x0, double z0, double reach) {
        double[] w = warp(x0, z0);
        double wx = w[0], wz = w[1];
        Piece[] win = window(cellX(wx), cellZ(wz));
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
        return cell(cx, cz).q;
    }

    /**
     * 0129 查找网格 (gx,gz)（格距 grid）内河流蜿蜒折线上曲率×半宽（|κ|·w）的局地极大弯道点。
     * 返回 {bx, bz, ox, oz, w, lv}：真实空间河心点 (bx,bz)、指向弯道外侧（凸岸泛滥平原）的单位法向 (ox,oz)、
     * 河槽半宽 w、河面水位 lv；无合格弯道 → null（牛轭湖只在真曲流外岸产生）。
     */
    public static double[] oxbowBendAt(int gx, int gz, double grid) {
        double xMin = gx * grid, xMax = xMin + grid, zMin = gz * grid, zMax = zMin + grid;
        double cxR = xMin + 0.5 * grid, czR = zMin + 0.5 * grid;
        int hcx = cellX(cxR), hcz = cellZ(czR);
        boolean possible = false;
        for (int dz = -1; dz <= 1 && !possible; dz++) for (int dx = -1; dx <= 1; dx++) {
            double h = height(hcx + dx, hcz + dz);
            if (h >= SEA - 2 && h <= 165) possible = true;
        }
        if (!possible) return null;
        double mx = meander(cxR, czR + 7.3), mz = meander(cxR + 11.1, czR);
        double wcX = cxR - mx, wcZ = czR - mz;
        double pad = grid * 1.5;
        double bestScore = 0;
        Piece bestPc = null;
        int bestI = -1;
        double bestRx = 0, bestRz = 0, bestW = 0, bestLv = 0;
        for (Piece pc : window(hcx, hcz)) {
            if (pc.wash || pc.offshore || Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) continue;
            Poly pl = pc.pl;
            if (wcX < pl.minX - pad || wcX > pl.maxX + pad || wcZ < pl.minZ - pad || wcZ > pl.maxZ + pad) continue;
            int n = pl.kap.length;
            for (int i = 1; i + 1 < n; i++) {
                double ex = pl.xs[i] + mx, ez = pl.zs[i] + mz;
                if (ex < xMin - 36 || ex > xMax + 36 || ez < zMin - 36 || ez > zMax + 36) continue;
                double k0 = pl.kap[i], ka = Math.abs(k0);
                if (ka < 1e-4) continue;
                double kp = Math.abs(pl.kap[i - 1]), kn = Math.abs(pl.kap[i + 1]);
                if (ka < kp || ka < kn || (ka == kp && ka == kn)) continue;
                double t = pl.ts[i];
                double q = qAt(t, pc.q0, pc.q1, pc.q2, pc.jn);
                double w = Discharge.halfWidth(q);
                double score = ka * w;
                if (score < 0.04 || w < 3 || score <= bestScore) continue;
                double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
                double lv = a0 * pc.l0 + a1 * pc.l1 + a2 * pc.l2;
                if (lv < 64 || lv > 140) continue;
                double[] r = unwarp(pl.xs[i], pl.zs[i]);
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
        double tx = pl.xs[bestI + 1] - pl.xs[bestI - 1], tz = pl.zs[bestI + 1] - pl.zs[bestI - 1];
        double tl = Math.hypot(tx, tz);
        if (tl < 1e-9) return null;
        double sgn = pl.kap[bestI] > 0 ? 1 : -1;
        double[] rOut = unwarp(pl.xs[bestI] + sgn * tz / tl * 4, pl.zs[bestI] - sgn * tx / tl * 4);
        double ox = rOut[0] - bestRx, oz = rOut[1] - bestRz;
        double ol = Math.hypot(ox, oz);
        if (ol < 1e-9) return null;
        return new double[]{bestRx, bestRz, ox / ol, oz / ol, bestW, bestLv};
    }

    // ===== 求解器 =====

    static final int[][] NEIGHBORS = {
        {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    static long key(int cx, int cz) { return com.wegener.util.HashKeys.of(cx, cz); }   // 0080f：混合键（桶均匀）

    /** 未混合的打包（可反解；湖 BFS 队列用）。 */
    static long rawKey(int cx, int cz) { return ((long) cz << 32) ^ (cx & 0xFFFFFFFFL); }

    /** 0080s 粗格若为湿湖则其湖面，否则 NaN——与 solve() 的湖判定同式（格高 / 填充面 / 湖判据 / 干盐湖），不沿河链求解。 */
    static double lakeLevelOf(int cx, int cz) {
        long k = key(cx, cz);
        Double cached = LAKE_LV.get(k);
        if (cached != null) return cached;
        HCell c = CELLS.get(k);
        double res;
        if (c != null) {
            res = c.lake && !c.dryLake ? c.level : Double.NaN;
        } else {
            double h = height(cx, cz);
            if (h < SEA) {
                res = Double.NaN;
            } else {
                double fill = fillLevel(cx, cz);
                res = (!isLakeCell(cx, cz, h, fill) || isDryLake(cx, cz)) ? Double.NaN : fill;
            }
        }
        if (LAKE_LV.size() > CACHE_MAX) LAKE_LV.clear();
        LAKE_LV.put(k, res);
        return res;
    }

    /** 0080s 线程内直接映射小缓存（256 槽）：水文格求解后不变（字段只在构造时写），换种子按代号作废。热路径剖析 cell 查表 ~4%。 */
    private static final class CMemo {
        final long[] k = new long[256];
        final HCell[] v = new HCell[256];
        long gen = -1;
        double wxIn = Double.NaN, wzIn = Double.NaN;
        final double[] wOut = new double[2];
        long lastFhKey = Long.MIN_VALUE;
        double lastFh;
        long lastChKey = Long.MIN_VALUE;
        Object lastCh;
    }
    private static final ThreadLocal<CMemo> CMEMO = ThreadLocal.withInitial(CMemo::new);
    private static volatile long cmemoGen = 0;

    private static CMemo cmemo() {
        CMemo m = CMEMO.get();
        if (m.gen != cmemoGen) {
            java.util.Arrays.fill(m.v, null);
            m.wxIn = Double.NaN;
            m.lastFhKey = Long.MIN_VALUE;
            m.lastChKey = Long.MIN_VALUE;
            m.lastCh = null;
            m.gen = cmemoGen;
        }
        return m;
    }

    private static double[] warp(double x, double z) {
        CMemo m = cmemo();
        if (m.wxIn == x && m.wzIn == z) return m.wOut;
        double wx = x - meander(x, z + 7.3), wz = z - meander(x + 11.1, z);
        m.wxIn = x; m.wzIn = z;
        m.wOut[0] = wx; m.wOut[1] = wz;
        return m.wOut;
    }

    static HCell cell(int cx, int cz) {
        CMemo m = cmemo();
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 255;
        HCell hit = m.v[slot];
        if (hit != null && m.k[slot] == kk) return hit;
        HCell c = cellSlow(cx, cz);
        m.k[slot] = kk;
        m.v[slot] = c;
        return c;
    }

    private static HCell cellSlow(int cx, int cz) {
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
        if (isLakeCell(cx, cz, h, fill)) {
            return store(new HCell(-2, 0, fill, false, true, isDryLake(cx, cz)), cx, cz);
        }
        int dir = d8(cx, cz, h);
        if (dir < 0) return store(new HCell(-2, 0, h, false, true, true), cx, cz);   // 兜底（理论到不了）
        // 0069：**链式求解**——沿 D8 收集整条未解链，走到锚点（已解格/海/湖），再从最下游倒推逐格定水位。
        // 链上每格只用**它的直接下游** → 结果只由地形决定，与查询顺序无关。
        var chain = new java.util.ArrayList<long[]>();   // {x, z, dir, qBits}
        int x = cx, z = cz;
        double anchor;
        int guard = 0;
        double[] qrOut = new double[1];
        while (true) {
            HCell s = CELLS.get(key(x, z));
            if (s != null) { anchor = downLevelOf(s); break; }
            double hh = height(x, z);
            if (hh < SEA) { anchor = SEA; break; }
            double fl = fillLevel(x, z);
            if (isLakeCell(x, z, hh, fl)) {   // 下游是湖（纯函数判定，不依赖是否已入库）
                anchor = fl;
                CELLS.putIfAbsent(key(x, z), new HCell(-2, 0, fl, false, true, isDryLake(x, z)));
                break;
            }
            int dd = d8(x, z, hh);
            if (dd < 0) { anchor = hh; break; }
            // 0132 非河格水位恒 NaN（不用 downLevel），当场入库并切断下游河链——不再为边坡非河小格追到海口解整条干流
            if (solveNonRiverOrNull(x, z, dd, hh, qrOut) != null) {
                anchor = Double.NaN;
                break;
            }
            chain.add(new long[]{x, z, dd, Double.doubleToRawLongBits(qrOut[0])});
            x += NEIGHBORS[dd][0];
            z += NEIGHBORS[dd][1];
            if (++guard > CHAIN_MAX) { anchor = SEA; break; }   // 防环/极平地形兜底
        }
        for (int i = chain.size() - 1; i >= 0; i--) {
            long[] e = chain.get(i);
            anchor = downLevelOf(solveRiver((int) e[0], (int) e[1], (int) e[2], Double.longBitsToDouble(e[3]), anchor));
        }
        return CELLS.get(key(cx, cz));
    }

    /**
     * 0080i 湖判据：所在洼地（同水位淹没连通域）的<b>最深处</b>填充深度 ≥ LAKE_MIN_DEPTH 才成湖，整个洼地都是湖格。
     * 审阅实测：原"凡洼必湖"在 512 粗格平滑面上把大量几格深的噪声浅洼灌成湖（湖格水深中位 2.1 格、70% 浅于 5 格；
     * 湖面占陆 9.6%，地球约 2–4%）。真实地形里这种浅洼被泥沙填平或被河流切开；这里整片浅的洼地不成湖，
     * 流向沿路由面（{@link #route}）走向溢流口——河穿洼而过。按洼地而非逐格判：逐格判会把真湖的浅水边缘也剥掉
     * （W3 内陆湖夹具 30→7 格；北里海、乍得湖、巴尔喀什湖都是大片浅水）。
     */
    static boolean isLakeCell(int cx, int cz, double h, double fill) {
        if (fill <= h + 1e-9) return false;
        long k = key(cx, cz);
        // 0080j：湿润（外流）盆地，越大要越深才留得住——用户"还有很多超级大湖"：审阅实测第 2–5 大湖（5.5–7.6 km²）
        // 平均水深只有 4–5 格。湖满溢出 → 出口河下切 → 大而浅的盆被放干（刚果盆地），留下的大湖都深（贝加尔、坦噶尼喀）。
        // 干旱（内流）盆地蒸发压住水位、根本溢不出去，没有出口可切 → 不受此限（里海、咸海、大盐湖；极干的归干盐湖）
        double depth = BASIN_DEPTH.getOrDefault(k, 0.0);
        if (depth < LAKE_MIN_DEPTH) return false;
        // 气候按洼地最低格（盆心）取——只对够深的候选盆求一次降水（泛洪时逐格求会触发大片气候格计算，W5 实证 +10 ms/chunk）
        Long low = BASIN_LOW.get(k);
        double p = low == null ? precip(cx, cz) : precip((int) (long) low, (int) (low >> 32));
        boolean exorheic = p >= ENDORHEIC_P;
        int size = BASIN_SIZE.getOrDefault(k, 1);
        // 0080p：粗格一格 ≈ 18 万 km²，地球最大淡水湖（苏必利尔）8.2 万 km²、最大内流湖（里海）37 万 km²。
        // 用户"全是一大堆的超级大湖"：实测最大 6 个湖都是外流盆地、各 11–39 格（每个 200 万 km² 以上）。
        // 外流盆地超过 LAKE_EXO_MAX 格不成湖（出口下切放干，河穿盆而过）；内流超过 LAKE_ENDO_MAX 格也不留整盆的水。中小湖由小湖层（Ponds）给
        if (size > (exorheic ? LAKE_EXO_MAX : LAKE_ENDO_MAX)) return false;
        double need = LAKE_MIN_DEPTH + (exorheic ? LAKE_AREA_K * Math.sqrt(size) : 0);
        return depth >= need;
    }

    /** 0080i 干盐湖：3×3 粗格均值降水 &lt; DRY_LAKE_P → 不填水（审阅发现 DRY 表自 0069 重写后从未写入，沙漠盆地全灌成了水湖）。 */
    static boolean isDryLake(int cx, int cz) {
        double p = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) p += precip(cx + dx, cz + dz);
        return p / 9 < DRY_LAKE_P;
    }

    static final double LAKE_MIN_DEPTH = 6.0;   // 0080i：成湖最小填充深度（粗格）
    static final int LAKE_EXO_MAX = 2, LAKE_ENDO_MAX = 4;   // 0080p：粗格湖盆格数上限（外流 / 内流）
    static final double LAKE_AREA_K = 3.0;      // 0080j：外流盆地成湖所需最深处 = LAKE_MIN_DEPTH + K·√洼地格数
    static final double ENDORHEIC_P = 0.30;     // 0080j：洼地均值降水低于此 = 内流（与河流干旱门槛同值）
    static final double ROUTE_EPS = 1e-5;       // 0080i：路由面泛洪序增量（只定流向，不进水位）

    /** 0080i 路由面：填充面 + 泛洪序 ε（priority-flood+ε，Barnes 2014）。非洼地格 = 粗格高；洼内格的 ε 随"到溢流口的步数"递增，
     *  所以在路由面上最陡下降总能走出洼地。 */
    static double route(int cx, int cz) {
        double h = height(cx, cz);
        if (h < SEA) return h;   // 海格按海底深度（试过按海平面：梳状短河只 51→49%，却让岸边格沿海岸斜向入海，W4 三角洲 63% 不过）
        fillLevel(cx, cz);
        Double r = ROUTE.get(key(cx, cz));
        return r == null ? h : r;
    }

    /** 0069 B′：填充面——**区块 priority-flood（Barnes）**，纯地形函数，与求解顺序无关。
     *  ①快速路径：沿纯 D8 能走到海 = 自由排水（水位=自身高度），不触发区块泛洪（性能关键）；
     *  ②进坑才解所在区块：从"区块边界 + 所有 h<SEA 的格"按水位递增向内泛洪，
     *    填充面天然满足"同盆同水位"，且只由地形决定；halo 吸收跨块湖盆。 */
    static final int TILE = 4, HALO = 16, HALO_MAX = 128;   // 0069 A：截断时 halo 加倍，上限 128 兜底。0080i：区块 32→4（halo 仍 16）——流量 DFS 要问洼地邻格的路由面，冷启动更常触发泛洪；单次泛洪 4096→1296 格。halo 不缩：外圈当排水口，本格离外圈至少 16 格才可信（试过 halo 4/8：与整片参考泛洪不一致）

    static double fillLevel(int cx, int cz) {
        long k0 = key(cx, cz);
        Double v = FILL.get(k0);
        if (v != null) return v;
        double h0 = height(cx, cz);
        if (h0 < SEA) { FILL.put(k0, SEA); ROUTE.put(k0, h0); return SEA; }
        if (drainsRaw(cx, cz)) {   // 原始 D8 严格下降到海 → 不在洼地里，填充面 = 路由面 = 自身高
            FILL.putIfAbsent(k0, h0);
            ROUTE.putIfAbsent(k0, h0);
            return h0;
        }
        int tx = Math.floorDiv(cx, TILE), tz = Math.floorDiv(cz, TILE);
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        if (!TILES.containsKey(tk)) computeTile(tx, tz);
        Double f = FILL.get(k0);
        return f == null ? h0 : f;
    }

    /** 原始 D8 最陡下降链能否严格下降到海（纯地形函数；整条链同一结论，一并登记）。 */
    static boolean drainsRaw(int cx, int cz) {
        Boolean b = FAST.get(key(cx, cz));
        if (b != null) return b;
        if (height(cx, cz) < SEA) return true;
        var path = new java.util.ArrayList<Long>();
        int x = cx, z = cz;
        boolean ok = false;
        for (int s = 0; s < CHAIN_MAX; s++) {
            double hh = height(x, z);
            if (hh < SEA) { ok = true; break; }
            Boolean known = FAST.get(key(x, z));
            if (known != null) { ok = known; break; }
            path.add(key(x, z));
            int d = d8Raw(x, z, hh);
            if (d < 0) break;   // 进坑
            x += NEIGHBORS[d][0];
            z += NEIGHBORS[d][1];
        }
        for (long k : path) FAST.putIfAbsent(k, ok);
        return ok;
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
        int w = x1 - x0, gh = z1 - z0, n = w * gh;
        double[] hGrid = new double[n];
        double[] fill = new double[n];
        double[] rte = new double[n];
        boolean[] fromEdge = new boolean[n];
        boolean[] done = new boolean[n];
        var pq = new java.util.PriorityQueue<double[]>((a, b) -> Double.compare(a[1], b[1]));
        for (int z = z0; z < z1; z++) {
            int row = (z - z0) * w;
            boolean zEdge = z == z0 || z == z1 - 1;
            for (int x = x0; x < x1; x++) {
                int idx = row + (x - x0);
                double h = height(x, z);
                hGrid[idx] = h;
                if (!(zEdge || x == x0 || x == x1 - 1) && h >= SEA) continue;
                done[idx] = true;
                fill[idx] = h;
                rte[idx] = h;
                pq.add(new double[]{idx, h});
                if (h >= SEA) fromEdge[idx] = true;
            }
        }
        while (!pq.isEmpty()) {
            double[] e = pq.poll();
            int idx = (int) e[0];
            int x = x0 + idx % w, z = z0 + idx / w;
            double rv = e[1], lv = fill[idx];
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
                pq.add(new double[]{nidx, nr});
            }
        }
        for (int z = tz * TILE; z < (tz + 1) * TILE; z++) {
            int row = (z - z0) * w;
            for (int x = tx * TILE; x < (tx + 1) * TILE; x++) {
                int idx = row + (x - x0);
                long k = key(x, z);
                FILL.put(k, fill[idx]);
                ROUTE.put(k, rte[idx]);
            }
        }
        boolean[] seenB = new boolean[n];
        int[] que = new int[n], comp = new int[n];
        for (int z = tz * TILE; z < (tz + 1) * TILE; z++) {
            int row = (z - z0) * w;
            for (int x = tx * TILE; x < (tx + 1) * TILE; x++) {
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
                    if (ex >= tx * TILE && ex < (tx + 1) * TILE && ez >= tz * TILE && ez < (tz + 1) * TILE) {
                        long ck = key(ex, ez);
                        BASIN_DEPTH.put(ck, maxD);
                        BASIN_SIZE.put(ck, cs);
                        BASIN_LOW.put(ck, lowKey);
                    }
                }
            }
        }
        for (int z = tz * TILE; z < (tz + 1) * TILE; z++) {
            int row = (z - z0) * w;
            for (int x = tx * TILE; x < (tx + 1) * TILE; x++) {
                int idx = row + (x - x0);
                if (fill[idx] > hGrid[idx] + 1e-9 && fromEdge[idx]) return true;
            }
        }
        return false;
    }

    /** 0132 先判是否成河：若不成河（河床干/非河），水位不依赖下游，直接入库并返回（切断向下游追链）；若成河返回 null 并写出流量到 qrOut[0]。 */
    private static HCell solveNonRiverOrNull(int cx, int cz, int dir, double h, double[] qrOut) {
        double q = flow(cx, cz);
        // 0061h：降水感知门槛——干旱格需更大流量才成常流河（蒸发吃水；治门槛下调后干河床泛滥）
        double pHere = runoffP(cx, cz);
        double need = STREAM_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - pHere) / 0.30;
        // 0063c：山上河治——原始地形远高于平滑面时不成河
        double rawH = MacroTerrain.heightMacro(cellCenter(cx), cellCenter(cz));
        boolean peak = rawH > h + MTN_SUPPRESS;
        boolean river = q >= need && !peak;
        if (river && q < SHORT_COAST_Q) {
            int x = cx, z = cz, d = dir;
            for (int steps = 0; steps < CHAIN_MAX && d >= 0 && d <= 7; steps++) {
                if (steps > 0 && flow(x, z) >= SHORT_COAST_Q) break;
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                if (height(nx, nz) < SEA) {
                    river = false;   // (x,z) = 河口格，流量一路 < 门槛
                    break;
                }
                double nh = height(nx, nz);
                if (isLakeCell(nx, nz, nh, fillLevel(nx, nz))) break;   // 入湖
                x = nx; z = nz;
                d = d8(x, z, nh);
            }
        }
        // 0064 干河床：干旱亚门槛（q 够几何刻床但不够常流）
        boolean wash = !river && !peak && dir >= 0 && q >= WASH_Q && pHere < WASH_ARID;
        // 0080m 不断流：有上游河流进来的格不能"什么都没有"
        if (!river && !wash && dir >= 0 && dir <= 7 && hasRiverInflow(cx, cz)) {
            if (peak || pHere < WASH_ARID) wash = true;
            else river = true;
        }
        if (river) {
            qrOut[0] = q;
            return null;
        }
        return store(new HCell(dir, q, Double.NaN, false, false, false, isOutletNeighbor(cx, cz, h), wash), cx, cz);
    }

    /** 0069：河格求解（下游水位已知）——复用已算好的 q 计算河道水位与 outlet 标并入库。 */
    private static HCell solveRiver(int cx, int cz, int dir, double q, double downLevel) {
        double h = height(cx, cz);
        if (!Double.isFinite(downLevel)) downLevel = h;   // 0066：互递归闩的 +∞ 不并入
        double level = Math.min(h, downLevel + MAX_DROP);
        // 0063f 下切：Q 大的河格把水网面往下拉（√Q 比例）
        double incision = INCISE_PER_Q * Math.sqrt(Math.max(0, q));
        level = Math.max(SEA, level - incision);
        // 0080k 河岸：水位 ≤ 本格河道沿线细地形最低处 − 岸高
        level = Math.min(level, channelFloor(cx, cz, dir) - bankHeight(cx, cz, q));
        level = Math.max(level, SEA);
        // 0063g 汇口顶托：水位不得低于受水水面（→ 沿程单调不升）
        level = Math.max(level, downLevel);
        return store(new HCell(dir, q, level, true, false, false, isOutletNeighbor(cx, cz, h), false), cx, cz);
    }

    private static boolean isOutletNeighbor(int cx, int cz, double h) {
        for (int u = 0; u < 8; u++) {
            HCell nb = CELLS.get(key(cx + NEIGHBORS[u][0], cz + NEIGHBORS[u][1]));
            if (nb != null && nb.lake && !nb.dryLake && nb.level > h) return true;
        }
        return false;
    }

    /** 0080t 岸高（水面低于沿线细地形最低处）按粗格起伏缩放：平原 ~0.1 倍（与岸齐平），山区 ~0.9 倍。 */
    static double bankHeight(int cx, int cz, double q) {
        double relief = 1 - lowland(cellCenter(cx), cellCenter(cz));
        return (BANK0 + BANK_Q * Math.sqrt(Math.max(0, q))) * relief;
    }

    static final double BANK0 = 1.0, BANK_Q = 0.12;   // 0080k 河岸高（水面低于沿线细地形最低处）。0080m：2/0.25→1/0.12——用户"河都比原地形明显下切好几格"

    /**
     * 0080k：本格格心附近河道沿线（格心 → 下游段中点、格心 → 各入流段中点方向各走 FLOOR_REACH；扭曲空间里的直线段，
     * 反解到真实坐标）细地形的最低处。
     * 河段几何是这几个点之间的二次贝塞尔（控制点 = 格心），直线段足够近似。入流只取流量够成溪的邻格。
     */
    static double channelFloor(int cx, int cz, int dir) {
        double ccX = cellCenter(cx), ccZ = cellCenter(cz);
        double m = floorAlong(ccX, ccZ, 0.5 * (ccX + cellCenter(cx + NEIGHBORS[dir][0])), 0.5 * (ccZ + cellCenter(cz + NEIGHBORS[dir][1])));
        int mask = d8InMask(cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(ux, uz, cx, cz) || flow(ux, uz) < STREAM_Q * 0.8) continue;
            m = Math.min(m, segFloor(ux, uz, u));   // 上游格心 → 本格心整条连线：其间的洼由本格（下游）切穿
        }
        return m;
    }

    /**
     * 0080k：格 (cx,cz) 心 → 下游格心整条连线上细地形的最低处（按格缓存）。
     * 格水位只定在格心，段中点原取两格水位平均——两格心之间的洼看不见，下游格心若在小梁上，"不低于下游"会把上游水位托起来，
     * 悬在洼上（逐列封顶又把它压成贴地，随地形爬升 → 顺流水面上升）。用它约束两处：下游格的水位、段中点的水位。
     */
    static double segFloor(int cx, int cz, int dir) {
        long k = key(cx, cz) * 31 + dir;
        Double v = SEGF.get(k);
        if (v != null) return v;
        double r = floorAlongFull(cellCenter(cx), cellCenter(cz),
                                  cellCenter(cx + NEIGHBORS[dir][0]), cellCenter(cz + NEIGHBORS[dir][1]));
        if (SEGF.size() > CACHE_MAX) SEGF.clear();
        SEGF.put(k, r);
        return r;
    }

    private static final ConcurrentHashMap<Long, Double> SEGF = new ConcurrentHashMap<>();

    /** 段中点（上游格 u → 下游格）水位：两格水位平均，且不高于两格心连线最低处 − 岸高。
     *  下游格水位已 ≤ 该最低处 − 岸高（岸高按下游格更大的 q）→ 上游 ≥ 中点 ≥ 下游，仍沿程单调。 */
    private static double midLevel(double lvUp, double lvDown, int ux, int uz, int u, double qMid) {
        double avg = 0.5 * (lvUp + lvDown);
        if (Double.isNaN(avg) || u < 0 || u > 7) return avg;
        return Math.max(lvDown, Math.min(avg, Math.max(SEA, segFloor(ux, uz, u) - bankHeight(ux, uz, qMid))));
    }

    private static double floorAlongFull(double ax, double az, double bx, double bz) {
        double m = Double.MAX_VALUE;
        for (int k = 0; k <= SEG_SAMPLES; k++) {
            double t = (double) k / SEG_SAMPLES;
            double wx = ax + (bx - ax) * t, wz = az + (bz - az) * t;
            double px = wx, pz = wz;
            for (int it = 0; it < 8; it++) {
                double nx = wx + meander(px, pz + 7.3), nz = wz + meander(px + 11.1, pz);
                px = nx; pz = nz;
            }
            m = Math.min(m, MacroTerrain.height(px, pz));
        }
        return m;
    }

    static final int SEG_SAMPLES = 12;   // 两格心连线 13 点（~40–60 格一点）

    private static double floorAlong(double ax, double az, double bx, double bz) {
        double m = Double.MAX_VALUE;
        for (int k = 0; k <= FLOOR_SAMPLES; k++) {
            double t = FLOOR_REACH * k / FLOOR_SAMPLES;
            double wx = ax + (bx - ax) * t, wz = az + (bz - az) * t;
            double px = wx, pz = wz;
            for (int it = 0; it < 8; it++) {   // 反解 w = p − meander(p)
                double nx = wx + meander(px, pz + 7.3), nz = wz + meander(px + 11.1, pz);
                px = nx; pz = nz;
            }
            m = Math.min(m, MacroTerrain.height(px, pz));
        }
        return m;
    }

    static final int FLOOR_SAMPLES = 4;          // 每半段 5 点
    static final double FLOOR_REACH = 0.35;      // 只看格心附近（每半段前 35%，~90 格）：格水位是格心处的水位，
                                                 // 取整段最低（陡坡上即下游端）会把格心压到地面下几十格（试过：>30 格深切 0.9→1.8%）

    /** 0080m：有没有"按自身判据会成河"的上游格流进本格（不求解上游格——只用其流量与本地判据，与求解顺序无关）。 */
    static boolean hasRiverInflow(int cx, int cz) {
        int mask = d8InMask(cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(ux, uz, cx, cz)) continue;
            double pu = runoffP(ux, uz);
            double needU = STREAM_Q + ARID_RIVER_EXTRA * Math.max(0, 0.30 - pu) / 0.30;
            if (flow(ux, uz) < needU) continue;
            double hu = height(ux, uz);
            if (MacroTerrain.heightMacro(cellCenter(ux), cellCenter(uz)) > hu + MTN_SUPPRESS) continue;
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
    static int d8(int cx, int cz, double h) {
        long k = key(cx, cz);
        Integer cached = D8.get(k);
        if (cached != null) return cached;
        int d = d8Uncached(cx, cz);
        if (D8.size() > CACHE_MAX) D8.clear();
        D8.put(k, d);
        return d;
    }

    private static int d8Uncached(int cx, int cz) {
        double r0 = route(cx, cz);
        boolean selfFast = drainsRaw(cx, cz);
        double[] drop = new double[8];
        double smax = 0;
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double nh = height(nx, nz);
            // 不低于本格路由面的邻格（路由面 ≥ 高程）不可能是下降方向：不查它的填充面
            if (nh >= r0) { drop[d] = -1; continue; }
            double rn;
            if (drainsRaw(nx, nz)) rn = nh;          // 直下到海的格：路由面 = 高程，不用泛洪
            else if (selfFast) { drop[d] = -1; continue; }
            // ↑ 本格直下到海时只在同样直下到海的邻格里选（原始最陡邻格就在本格的直下链上，至少有它）——
            //   不为"候选邻格恰好排进某个洼地"去泛洪那片洼地（W5 冷启动的大头）
            else rn = route(nx, nz);
            drop[d] = (r0 - rn) / (d % 2 == 0 ? 1 : Math.sqrt(2));
            smax = Math.max(smax, drop[d]);
        }
        if (smax <= 1e-12) return -1;
        double v0 = trough(cx, cz);
        int dir = -1;
        double best = -Double.MAX_VALUE, tbA = 0;
        for (int d = 0; d < 8; d++) {
            if (drop[d] <= 1e-12) continue;
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double score = drop[d] + TROUGH_K * smax * (trough(nx, nz) - v0);
            if (score > best + 1e-12) { best = score; dir = d; tbA = tieBreak(nx, nz); }
            else if (Math.abs(score - best) <= 1e-12) {
                double tb = tieBreak(nx, nz);
                if (tb > tbA) { dir = d; best = score; tbA = tb; }
            }
        }
        return dir;
    }

    /** 谷线权重（0..1，谷线上 1）：值噪声零等值线附近的窄带。 */
    static double trough(int cx, int cz) {
        double n = Math.abs(valueNoise(seed() ^ 0x7A0FL, cx, cz, TROUGH_WL));
        double v = Math.max(0, 1 - n / TROUGH_W);
        return v * v;
    }

    static final double TROUGH_K = 0.8, TROUGH_WL = 3.0, TROUGH_W = 0.35;   // 0080i 谷线偏好

    /** 原始高程上的 D8（填充面快路径用：严格下降到海 ⇔ 不在洼地里）。 */
    static int d8Raw(int cx, int cz, double h) {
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
        if (o == null) return runoffP(ox, oz) * AREA_UNIT;
        // 0063m 重入门：两湖两格互喂（A 溢 X→X 流入 B；B 溢 Y→Y 流入 A）时
        // flow↔lakeDischarge 互拉无限递归（w2Check StackOverflow 实证）——按水位
        // 线程本地去重，重入返回本格降水份（截断一层嵌套；跨序取值差异入 D9 口径）
        if (!DISCHARGING.get().add(o.level)) return runoffP(ox, oz) * AREA_UNIT;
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
            q += runoffP(x, z) * AREA_UNIT;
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
                double p = runoffP(x, z) * AREA_UNIT;   // 面积归一：Q 保持 256 格降水单位语义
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
        return q == null ? runoffP(cx, cz) : q;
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
        if (c == null && h <= height(x, z) && drainsRaw(ux, uz)) return false;
        int d = c != null ? c.dir : d8(ux, uz, h);
        return d >= 0 && ux + NEIGHBORS[d][0] == x && uz + NEIGHBORS[d][1] == z;
    }

    static final int INLAND_MAX = 24;   // 0101 封闭海区上限（粗格数）
    private static final ConcurrentHashMap<Long, Boolean> INLAND = new ConcurrentHashMap<>();

    /**
     * 0101 (x,z) 处低于海平面的水是否属于封闭的内陆洼地（不连外洋）：从所在粗格（本格是陆则取 3×3 邻格中的海格）沿粗格高程 &lt;63 的 8 邻 BFS，
     * 连通区 &lt;INLAND_MAX 格即封闭；3×3 内没有海格（细地形低洼、粗格全陆）也算封闭。群系用：原一律判海洋群系——
     * 内陆洼地成暖水海洋（珊瑚礁）、冰冻海洋（冰山）（3 种子 11 处实测）。按连通区缓存（区内各格同结果）。
     * 局限：窄于粗格的海峡分辨不出，经窄峡相连的小边缘海也会判成封闭。
     */
    public static boolean inlandSea(double x, double z) {
        int cx = cellX(x), cz = cellZ(z);
        boolean any = false;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx != 0 || dz != 0) && height(cx, cz) < SEA) continue;   // 本格是海：只看本格
                if (height(cx + dx, cz + dz) >= SEA) continue;
                any = true;
                if (!seaEnclosed(cx + dx, cz + dz)) return false;
            }
        }
        return true;   // 全是封闭海区，或 3×3 无海格
    }

    private static boolean seaEnclosed(int cx, int cz) {
        Boolean c = INLAND.get(key(cx, cz));
        if (c != null) return c;
        java.util.List<long[]> seen = new java.util.ArrayList<>();
        java.util.Set<Long> vis = new java.util.HashSet<>();
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{cx, cz});
        vis.add(key(cx, cz));
        boolean enclosed = true;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            seen.add(new long[]{p[0], p[1]});
            if (vis.size() >= INLAND_MAX) { enclosed = false; break; }
            for (int[] d : NEIGHBORS) {
                int nx = p[0] + d[0], nz = p[1] + d[1];
                if (height(nx, nz) >= SEA || !vis.add(key(nx, nz))) continue;
                q.add(new int[]{nx, nz});
            }
        }
        if (enclosed) for (long[] e : seen) INLAND.put(key((int) e[0], (int) e[1]), true);
        else INLAND.put(key(cx, cz), false);
        return enclosed;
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
        // 0082 火山锥（活/死，底半径 0.7 倍内）按格内离火山中心最近点的高程抬高本格——512 格粗格把火山锥平滑掉，河从火山群中间横穿
        double vp = MacroTerrain.volcanoPeakInBox(cx * CELL, cz * CELL, cx * CELL + CELL, cz * CELL + CELL);
        if (!Double.isNaN(vp)) r = Math.max(r, vp - 5);   // 不减 PEAK_KEEP（40）：减了抬不够，河照样从火山群中间穿
        if (CELLHP.size() > CACHE_MAX) CELLHP.clear();
        CELLHP.put(k, new double[]{r});
        return r;
    }
    static final double PEAK_KEEP = 40.0;
    static final double PEAK_FLOOR = 140.0;   // 0063d：只保留 >180 格的山峰（低丘走平滑面）

    static double precip(int cx, int cz) {
        // 0080i 按格缓存（纯函数）：流量 DFS、干盐湖判据（3×3）、短水系判据都反复取同一格的降水——W5 剖面里占 35%
        long k = key(cx, cz);
        double[] cached = CELLP.get(k);
        if (cached != null) return cached[0];
        double p = MacroClimate.precipitation(cellCenter(cx), cellCenter(cz));
        double r = p + mountainRunoff(cellCenter(cx), cellCenter(cz));
        if (CELLP.size() > CACHE_MAX) CELLP.clear();
        CELLP.put(k, new double[]{p, r});
        return p;
    }

    /**
     * 0086 产流（有效降水）= 降水 + 山地产流加成：只进流量与成河门槛。湖的内/外流、干盐湖、干旱峡谷仍按气候降水 precip——
     * 干旱盆地周围有雪山也照样内流（青藏、塔里木）；首版把加成并进 precip，内流盆地被判外流，≥1000 km² 大湖 35→32（W3 湖泊分布 FAIL）。
     */
    static double runoffP(int cx, int cz) {
        double[] cached = CELLP.get(key(cx, cz));
        if (cached != null) return cached[1];
        precip(cx, cz);
        double[] c2 = CELLP.get(key(cx, cz));
        return c2 != null ? c2[1] : MacroClimate.precipitation(cellCenter(cx), cellCenter(cz)) + mountainRunoff(cellCenter(cx), cellCenter(cz));
    }

    /**
     * 0086 山地产流加成（水文用的"有效降水"，不改气候/群系）：用户"山上的雪山融水会是很多河流的发源"——实测 200 格以上有水 0%：
     * 雨影把整条山脉压到 P 0.11–0.24（迎风低地 0.78），干旱区成河门槛又抬高，山上一条河也出不来。
     * 地球山地是河源：地形抬升降水（迎风坡到山脊最多）、低温少蒸发、积雪/冰川融水（天山、安第斯的河一路流进荒漠）。
     * 原始高度 140→240 格渐起 +0.30；寒冷（年均 5 → −3 °C）再加融水 +0.15。
     */
    public static double mountainRunoff(double x, double z) {
        double raw = MacroTerrain.heightMacro(x, z);
        if (raw <= 140) return 0;
        double m = sstep01((raw - 140) / 100);
        double t = MacroClimate.temperature(x, z);
        return m * (0.30 + 0.15 * sstep01((5 - t) / 8));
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
