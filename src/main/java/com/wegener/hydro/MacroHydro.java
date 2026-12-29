package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;

/**
 * W3 水系骨架门面（0.9.0 模块化拆分）：保持 100% 对外公开与包内 ABI 及位精确行为不变，
 * 内部职责拆分至 8 个包内协作类：
 * {@link HydroState}、{@link MacroLakes}、{@link ChannelNetwork}、{@link MeanderEngine}、
 * {@link RiverCarver}、{@link HydroSolver}、{@link KarstAndMarshHost}、{@link InlandBasins}。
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

    static volatile State STATE;

    private MacroHydro() {}

    static Piece[] cellPiecesForTest(State st, int cx, int cz) {
        return ChannelNetwork.cellPieces(st, cx, cz);
    }

    static double[] flowPairForTest(State st, int cx, int cz) {
        return HydroSolver.flowPair(st, cx, cz);
    }

    static void evalPieceHydraulicsForTest(Piece pc, double t, double q, double fj, double lv, double relief,
                                            double fallSteep, double locFallSlope, double fw, double poolWid,
                                            boolean applyHeadTaper, double[] outWD) {
        ChannelNetwork.evalPieceHydraulics(pc, t, q, fj, lv, relief, fallSteep, locFallSlope, fw, poolWid, applyHeadTaper, outWD);
    }

    /**
     * 0105 辫状度 0..1：山前/山间宽谷（起伏系数 0.35–0.85）、槽半宽 ≥4 格、河面高出海面 ≥8、非干河床、非峡湾——现实辫状河在
     * 冰川外缘与山前（泥沙多、坡度中等、两岸不受约束）：新西兰坎特伯雷平原、阿拉斯加、喜马拉雅山前。
     */
    static final double BRAID_WL = 16;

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

    /**
     * 瓦片级 3A 河/湖水文快照：仅汇集瓦片 3×3 邻胞与 128m 光晕范围内的主河网河段与湿湖包围盒，
     * 避免 Stage-2 每个节点触发 7×7 window 构建与重复 heightMacro / finalHeight 调用。
     */
    public static final class FastScapeTileHydro {
        private final State st;
        private final Piece[] pieces;
        private final MacroLakes.WetLake[] wetBoxes;
        private final double[] out2 = new double[2];
        private final double[] hyd3 = new double[3];

        FastScapeTileHydro(State st, Piece[] pieces, MacroLakes.WetLake[] wetBoxes) {
            this.st = st;
            this.pieces = pieces;
            this.wetBoxes = wetBoxes;
        }

        public void evalSink(double x, double z, double hm, double[] out4) {
            if (pieces.length == 0) {
                out4[0] = 9999.0; out4[1] = Double.NaN; out4[2] = 0.0; out4[3] = 1.0;
                if (out4.length >= 6) { out4[4] = Double.NaN; out4[5] = 9999.0; }
                return;
            }
            KarstAndMarshHost.evalFastScapePieces(st, pieces, x, z, x, z, hm, out4, out2, hyd3);
        }

        public double lakeWaterLevel(double x, double z, double hm) {
            if (wetBoxes.length == 0) return Double.NaN;
            double nw = Double.NaN;
            for (MacroLakes.WetLake b : wetBoxes) {
                if (b.distToBox(x, z) < LAKE_SHORE_RANGE && (Double.isNaN(nw) || b.level > nw)) {
                    nw = b.level;
                }
            }
            if (Double.isNaN(nw)) return Double.NaN;
            return hm < nw ? MacroLakes.lakeLevelAt(x, z, hm) : Double.NaN;
        }
    }

    static final double LAKE_SHORE_RANGE = 448.0;   // < CELL (512)：在退出 3×3 窗前平滑归零，消灭 512 边界台阶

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
        double smX, smZ;                       // C∞ 平滑河轴参考点（消除曲折 Voronoi 中轴跳变，供分水岭护坡与背山悬崖侧判使用）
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
        long ownOutflowLakeAnchor = Long.MIN_VALUE; // 本河段若为某湖泊自身溢流出湖口，记录该湖 anchorKey，免被 protectLakeDivideFromLowRiver 误当外河筑坝
        Channel second;  // 0080g：次近河段（谷面取两者较低 → 两河谷交界处不跳）
        void reset() {
            dist = 0.0; width = 0.0; vwidth = 0.0; level = 0.0; depth = 0.0;
            vlevel = 0.0;
            relief = 1.0;
            fallSteep = 0.0;
            fallSlope = 0.0;
            segSlope = 0.0;
            slopeInc = 0.0;
            braidSlopeInc = 0.0;
            endFade = 1.0;
            norm = 0.0;
            rawLevel = Double.NaN;
            shoal = Double.NaN;
            side = 0.0; kap = 0.0; cpx = 0.0; cpz = 0.0;
            smX = 0.0; smZ = 0.0;
            tx = 1.0; tz = 0.0;
            arid = 0.0;
            vdist = 0.0;
            belt = 0.0;
            fj = 0.0;
            rockHard = 0.0;
            sedFlux = 0.0;
            fjordSill = 0.0;
            upX = 0.0; upZ = 0.0;
            wash = false;
            subSeaBasin = false;
            behindWeight = 0.0;
            backRise = 0.0;
            backDist = 0.0;
            valleyW = 0.0;
            bedMorph = 0.0;
            valleyMorph = 0.0;
            wetWidth = -1.0;
            waterSurf = Double.NaN;
            slackMaxW = 0.0;
            enclosedTrench = false;
            embankLevel = Double.NaN;
            headPin = 1.0;
            islEnv = 0.0;
            islHalfW = 0.0;
            islOffset = 0.0;
            islCrestMax = 0.0;
            islDMean0 = 0.0;
            islWBase = 0.0;
            islSignedY = 0.0;
            islandCore = 0.0;
            ownOutflowLakeAnchor = Long.MIN_VALUE;
            second = null;
        }
        double shoal() {
            return shoal(HydroState.state());
        }
        double shoal(State st) {
            double s = shoal;
            if (Double.isNaN(s)) shoal = s = wash ? 0 : MeanderEngine.shoalFactor(st, side, kap, cpx, cpz, rawLevel);
            return s;
        }
        @Override public String toString() {
            return String.format("d=%.0f w=%.1f lvl=%.1f", dist, width, level);
        }
    }

    static final int CH_WIN = 3;   // 0080i 河段查询窗半径（格，7×7 窗口配合 dOwner 平滑零渐隐）

    static final class Piece {
        final boolean isCubic;
        final double p0x, p0z, p1x, p1z, p2x, p2z, c1x, c1z, c2x, c2z, l0, l1, l2, q0, q1, q2, est;
        final boolean wash;
        final HCell c;
        final int taper;
        final double[] jn;
        final Poly pl;
        final ChannelNetwork.RiverIsland island;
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
        final double fallDrop, fallT, fallHw, fallHwV, fallPoolT, poolDepthMax, poolWidthMax, segSlope, backwaterT, fallCliffT;
        final boolean upHasWaterfall;
        final double rockHard, sedFlux, qIce, mouthEstScale, seaCliffW;
        final double s0, s1, s2, rh0, rh1, rh2, sf0, sf1, sf2, veg0, veg1, veg2, wet0, wet1, wet2;
        final boolean canFjord;
        final boolean fjordBackFade;
        final double t0x, t0z;
        volatile double[] headWorld;
        final boolean isHead;
        final boolean headTaperWidth;
        final boolean washHeadStart;
        final boolean washTermEnd;
        final boolean deltaBranched;
        final boolean karstResurg;
        final boolean dnKarst;
        final boolean karstHead;
        final boolean glacialPortal;
        final double glacialMeltQ;
        final boolean inIsSpillLake;
        final long ownOutflowLakeAnchor;
        final double lakeExitT;
        final double lakeExitInnerT;
        final double lakeExitFadeLenT;
        final double lakeEntryT;
        final double lakeFadeLenT;
        final double lakeFadeOffset;
        final double mouthFlareDt;
        final double lakeInFlareScale, lakeInFlareAnchorT, lakeInFlareDt;
        final double lakeOutFlareScale, lakeOutFlareAnchorT, lakeOutFlareDt;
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
        Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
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

        Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                      double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                      double l0, double l1, double l2, double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
                      boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                      boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                      boolean karstResurg, boolean dnKarst, boolean karstHead) {
            this(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, isCubic,
                p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn,
                straitPiece, isHead, losingEnd, isConfluenceTrib, headTaperWidth, washTermEnd, deltaBranched, reusePl,
                karstResurg, dnKarst, karstHead, false, 0.0);
        }

        Piece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                      double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                      double l0, double l1, double l2, double q0, double q1, double q2, boolean wash, HCell c, double est, int taper, double[] jn,
                      boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                      boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                      boolean karstResurg, boolean dnKarst, boolean karstHead, boolean glacialPortal, double glacialMeltQ) {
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
            this.glacialPortal = glacialPortal && !wash && isHead;
            this.glacialMeltQ = this.glacialPortal ? Math.max(0.0, glacialMeltQ) : 0.0;
            this.pl = reusePl != null ? reusePl : (isCubic
                ? MeanderEngine.polyCubic(st, p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, q0, q1, q2, est, wash, c.q, taper, jn,
                    ownerCx, ownerCz, inCx, inCz, outCx, outCz)
                : MeanderEngine.poly(st, p0x, p0z, this.p1x, this.p1z, p2x, p2z, q0, q1, q2, est, wash, c.q, taper, jn,
                    ownerCx, ownerCz, inCx, inCz, outCx, outCz));
            double tm = Double.NaN;
            double[] mo = null;
            boolean off = false;
            boolean isTribTaper = taper == 1 || taper == 4 || taper == 5 || taper == 6;
            boolean nearSea = !wash && !straitPiece && !isTribTaper
                && Math.min(InlandBasins.height(st, HydroState.cellX(p0x), HydroState.cellZ(p0z)), Math.min(InlandBasins.height(st, HydroState.cellX(p1x), HydroState.cellZ(p1z)), InlandBasins.height(st, HydroState.cellX(p2x), HydroState.cellZ(p2z)))) < SEA + 20;
            if (nearSea) {
                int n = pl.xs.length;
                double[] r0 = ChannelNetwork.unwarp(st, pl.xs[0], pl.zs[0]);
                if (MacroTerrain.height(r0[0], r0[1]) <= WET_SEA && InlandBasins.isOpenOceanAt(r0[0], r0[1])) {
                    off = taper != 2 && !isTribTaper;   // 汊道（taper 2/6）或支流不误判离岸
                } else {
                    double[] rEnd = ChannelNetwork.unwarp(st, pl.xs[n - 1], pl.zs[n - 1]);
                    if (MacroTerrain.height(rEnd[0], rEnd[1]) <= WET_SEA && InlandBasins.isOpenOceanAt(rEnd[0], rEnd[1])) {
                        int[] se = MeanderEngine.findFirstGenuineSeaEntry(st, pl);
                        if (se != null) {
                            int iEnter = se[0];
                            int iPrev = Math.max(0, iEnter - 1);
                            double[] pr = iPrev == 0 ? r0 : ChannelNetwork.unwarp(st, pl.xs[iPrev], pl.zs[iPrev]);
                            double[] r = ChannelNetwork.unwarp(st, pl.xs[iEnter], pl.zs[iEnter]);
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
                    double[] rPt = ChannelNetwork.unwarp(st, pl.xs[si], pl.zs[si]);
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
            // 对称入湖岸线锚定与湖内平滑退场（统一覆盖 MacroLakes 16m 湿湖与 InlandBasins 高溢流/海下湖）
            double entryT = 1.0;
            double fadeLenT = 0.0;
            double fadeOff = 0.0;
            Object targetLake = (!off && !straitPiece && (taper == 0 || taper == 3 || taper == 5) && this.pl != null && this.pl.xs.length >= 2)
                ? MacroLakes.resolveTargetWetLake(st, ownerCx, ownerCz, outCx, outCz) : null;
            if (targetLake != null) {
                double tLv = MacroLakes.targetLakeLevel(targetLake);
                int pn = this.pl.xs.length;
                int firstWet = -1;
                boolean allWet = true;
                double prevPre = Double.NaN;
                double pre0 = Double.NaN;
                for (int k = 0; k < pn; k++) {
                    double[] rk = ChannelNetwork.unwarp(st, this.pl.xs[k], this.pl.zs[k]);
                    double pre = HydroState.preHydroHeight(rk[0], rk[1]);
                    if (k == 0) pre0 = pre;
                    boolean inLk = MacroLakes.isPointInTargetLake(st, targetLake, rk[0], rk[1], pre);
                    if (inLk) {
                        if (firstWet < 0) firstWet = k;
                    } else {
                        allWet = false;
                    }
                    if (firstWet < 0) prevPre = pre;
                }
                if (firstWet == 0) {
                    if (allWet && Double.isFinite(pre0) && pre0 < tLv - 3.5) {
                        off = true;
                        entryT = 0.0;
                    } else {
                        entryT = 0.0;
                        fadeLenT = Math.min(0.45, 42.0 / Math.max(40.0, this.pl.arcLen));
                        fadeOff = Double.isFinite(pre0) ? Math.max(0.0, Math.min(1.0, (tLv - pre0) / 3.5)) : 0.0;
                    }
                } else if (firstWet > 0) {
                    double t0e = this.pl.ts[firstWet - 1], t1e = this.pl.ts[firstWet];
                    double[] rWet = ChannelNetwork.unwarp(st, this.pl.xs[firstWet], this.pl.zs[firstWet]);
                    double preWet = HydroState.preHydroHeight(rWet[0], rWet[1]);
                    double frac = (Double.isFinite(prevPre) && prevPre > preWet + 1e-6)
                        ? Math.max(0.0, Math.min(1.0, (prevPre - tLv) / (prevPre - preWet))) : 0.5;
                    entryT = Math.max(0.0, Math.min(1.0, t0e + (t1e - t0e) * frac));
                    double qInEst = Math.max(0.0, Math.max(c.q, q2));
                    double fadeBlocks = Math.max(14.0, Math.min(26.0, 1.4 * Discharge.halfWidth(qInEst)));
                    fadeLenT = Math.min(0.32, fadeBlocks / Math.max(40.0, this.pl.arcLen));
                    fadeOff = 0.0;
                }
            }
            this.lakeEntryT = entryT;
            this.lakeFadeLenT = fadeLenT;
            this.lakeFadeOffset = fadeOff;
            this.offshore = off;
            this.rh1 = ChannelNetwork.rockHardnessAt(this.p1x, this.p1z);
            this.rockHard = this.rh1;
            if (wash) {
                this.rh0 = this.rh1;
                this.rh2 = this.rh1;
            } else {
                this.rh0 = ChannelNetwork.rockHardnessAt(p0x, p0z);
                this.rh2 = ChannelNetwork.rockHardnessAt(p2x, p2z);
            }
            boolean hasInCell = inCx != Integer.MIN_VALUE && inCz != Integer.MIN_VALUE;
            boolean inIsSpillLake = hasInCell && MacroLakes.isExorheicWetLakeCell(st, inCx, inCz);
            this.inIsSpillLake = inIsSpillLake;
            double exitT = 0.0;
            double exitDeepT = 0.0;
            double exitShoreT = 0.0;
            long ownOutAnchor = Long.MIN_VALUE;
            if (!wash && inIsSpillLake && Double.isFinite(l0) && this.pl != null && this.pl.xs.length >= 2) {
                MacroLakes.FineLakeBasin srcBas = MacroLakes.fineBasinCachedOrResolve(st, inCx, inCz);
                if (srcBas != null && srcBas != MacroLakes.NO_FINE_BASIN && !srcBas.dry && !srcBas.drained) {
                    ownOutAnchor = srcBas.anchorKey;
                    int pn = this.pl.xs.length;
                    int lastWet = -1;
                    int lastDeepWet = -1;
                    int lastShoreWet = -1;
                    for (int k = 0; k < pn; k++) {
                        double[] rk = ChannelNetwork.unwarp(st, this.pl.xs[k], this.pl.zs[k]);
                        double ws = srcBas.sampleWetS(rk[0], rk[1]);
                        double dLk = srcBas.sampleWetDist(rk[0], rk[1]);
                        if (ws >= 0.04 || dLk < 10.0) {
                            lastWet = k;
                            if (ws >= 0.04) {
                                lastShoreWet = k;
                                if (ws >= 0.35 && HydroState.preHydroHeight(rk[0], rk[1]) < l0 - 2.2) {
                                    lastDeepWet = k;
                                }
                            }
                        } else {
                            if (lastWet >= 0) {
                                exitT = this.pl.ts[k];
                            }
                            break;
                        }
                    }
                    if (lastWet == pn - 1) {
                        exitT = this.pl.ts[pn - 1];
                    }
                    exitT = Math.max(0.0, Math.min(0.85, exitT));
                    exitShoreT = lastShoreWet >= 0 ? Math.min(exitT, this.pl.ts[lastShoreWet]) : exitT;
                    exitDeepT = lastDeepWet >= 0 ? Math.min(exitShoreT, this.pl.ts[lastDeepWet]) : 0.0;
                }
            }
            this.ownOutflowLakeAnchor = ownOutAnchor;
            this.lakeExitT = exitT;
            this.sf2 = !wash ? HydroSolver.cellSedFlux(ownerCx, ownerCz) : 0.0;
            this.sf0 = (!wash && hasInCell) ? HydroSolver.cellSedFlux(inCx, inCz) : this.sf2;
            this.sf1 = 0.5 * (this.sf0 + this.sf2);
            this.sedFlux = this.sf2;
            double qI2 = !wash ? HydroSolver.cellIceFlux(ownerCx, ownerCz) : 0.0;
            double qI0 = (!wash && hasInCell)
                ? HydroSolver.cellIceFlux(inCx, inCz)
                : (!wash ? HydroSolver.maxUpstreamIceFlux(st, ownerCx, ownerCz) : 0.0);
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
            double qMouth = Math.max(0.0, Math.max(c.q, q2 + MeanderEngine.jnPosSum(jn)));
            double rawCliffW = (!wash && !off && !Double.isNaN(tm) && mo != null)
                ? com.wegener.erosion.CoastalDynamics.seaCliffMouthWeight(mo[0], mo[1], mo[2], mo[3]) : 0.0;
            double fjMouth = rawCliffW > 1e-4
                ? ChannelNetwork.computeFjord(this, mo[0], mo[1], SEA, HydroState.preHydroHeight(mo[0], mo[1]), false) : 0.0;
            // 悬谷海蚀崖瀑布由中小河（Q < 45）叠加高位岸崖（l0 >= 70）共同支配；大河（Q >= 45）或已切降至海平面附近的低岸河口则形成溺谷喇叭湾（Ria）
            double hangCliffW = Double.isFinite(l0) ? HydroState.sstep01((l0 - 66.0) / 4.5) : 0.0;
            double qCutStart = 20.0 + 25.0 * hangCliffW;
            double cliffQGate = 1.0 - HydroState.sstep01((qMouth - qCutStart) / 28.0);
            this.seaCliffW = rawCliffW * cliffQGate * (1.0 - HydroState.sstep01((fjMouth - 0.15) / 0.25));
            this.mouthEstScale = ChannelNetwork.computeMouthEstScale(mo, qMouth, this.sedFlux, est, tm, wash, this.seaCliffW, deltaBranched);
            double[] wf = (this.lakeEntryT < 0.32)
                ? null
                : ChannelNetwork.computeWaterfall(st, pl, this.p1x, this.p1z, l0, l1, l2, wash, off, tm, taper, isConfluenceTrib,
                    this.canFjord, this.rockHard, this.seaCliffW, qMouth);
            if (wf != null && this.lakeEntryT < 0.999) {
                double maxFT = this.lakeEntryT - wf[2] - 0.05;
                if (maxFT <= Math.max(0.10, this.lakeExitT + wf[2])) {
                    wf = null;
                } else {
                    if (wf[1] > maxFT) {
                        wf[1] = maxFT;
                        wf[4] = Math.min(this.lakeEntryT - 0.02, wf[1] + Math.max(0.05, wf[2] + 0.02));
                    } else if (wf[4] > this.lakeEntryT - 0.02) {
                        wf[4] = Math.max(wf[1] + 0.02, this.lakeEntryT - 0.02);
                    }
                    if (wf.length > 7 && wf[7] > this.lakeEntryT - 0.02) {
                        wf[7] = Math.max(wf[1], this.lakeEntryT - 0.02);
                    }
                }
            }
            this.fallDrop = wf != null ? wf[0] : 0.0;
            this.fallT = wf != null ? wf[1] : 0.5;
            this.fallHw = wf != null ? wf[2] : 0.035;
            this.fallHwV = wf != null ? wf[3] : 0.065;
            this.fallPoolT = wf != null ? wf[4] : 0.56;
            this.poolDepthMax = wf != null ? wf[5] : 0.0;
            this.poolWidthMax = wf != null ? wf[6] : 0.0;
            this.fallCliffT = wf != null ? (wf.length > 7 ? wf[7] : wf[1]) : 0.5;
            boolean upWf = false;
            if (!wash && !off && hasInCell && !inIsSpillLake && Double.isFinite(l0)) {
                HCell upC = HydroSolver.cell(st, inCx, inCz);
                if (upC.river && !upC.wash && Double.isFinite(upC.level)) {
                    double upLv = HydroSolver.cellLevelPass2(st, inCx, inCz);
                    double ownLv = HydroSolver.cellLevelPass2(st, ownerCx, ownerCz);
                    if (Double.isFinite(upLv) && Double.isFinite(ownLv) && upLv - ownLv >= 8.5) {
                        upWf = true;
                    }
                }
            }
            this.upHasWaterfall = upWf;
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
            if (!wash && this.lakeEntryT < 0.999) {
                double limEntry = Math.max(this.lakeExitT + 0.12, Math.max(0.20, this.lakeEntryT));
                if (limEntry < bwT) bwT = limEntry;
            }
            this.backwaterT = bwT;
            this.segSlope = (Double.isFinite(l0) && Double.isFinite(l2))
                ? Math.abs(l0 - l2) / Math.max(1.0, this.pl.arcLen) : 0.0;
            double sOwn = ChannelNetwork.cellAlluvialSlope(st, ownerCx, ownerCz);
            this.s0 = (hasInCell && !inIsSpillLake) ? 0.5 * (ChannelNetwork.cellAlluvialSlope(st, inCx, inCz) + sOwn) : sOwn;
            boolean hasOutRiver = outCx != Integer.MIN_VALUE && outCz != Integer.MIN_VALUE && HydroSolver.cell(st, outCx, outCz).river;
            boolean mouthEnd = !wash && (est > 0.0 || !Double.isNaN(tm) || c.dir < 0);
            this.s2 = hasOutRiver ? 0.5 * (sOwn + ChannelNetwork.cellAlluvialSlope(st, outCx, outCz))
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
                ChannelNetwork.evalVegWetFromPT(p0c, t0, l0, this.pl.lw0, vwTmp);
                this.veg0 = vwTmp[0]; this.wet0 = vwTmp[1];
                ChannelNetwork.evalVegWetFromPT(p1c, t1, l1, this.pl.lw1, vwTmp);
                this.veg1 = vwTmp[0]; this.wet1 = vwTmp[1];
                ChannelNetwork.evalVegWetFromPT(p2c, t2, l2, this.pl.lw2, vwTmp);
                this.veg2 = vwTmp[0]; this.wet2 = vwTmp[1];
            }

            double arcL = Math.max(40.0, this.pl != null ? this.pl.arcLen : 512.0);
            if (!wash && !Double.isNaN(tm)) {
                double flareLen = Math.min(340.0, 180.0 + 2.8 * Discharge.halfWidth(qMouth));
                this.mouthFlareDt = Math.min(0.65, flareLen / arcL);
            } else {
                this.mouthFlareDt = 0.0;
            }
            if (!wash && Double.isNaN(tm) && (this.lakeEntryT < 0.999 || est > 0.0)) {
                // 入湖 M1 回水曲线与 Bates 射流扩散：锚定真实湿湖岸线 lakeEntryT，展宽长度 L_bw ~ D/S 随入湖比降严格收敛
                double sApproach = Math.max(Discharge.S_MIN, Math.min(0.06, Math.max(this.s2, 0.5 * this.s1)));
                double dRef = Discharge.baseMeanDepth(qMouth);
                double lBw = Math.max(36.0, Math.min(180.0, 0.65 * dRef / sApproach));
                double gentleW = 1.0 - HydroState.sstep01((sApproach - 0.004) / 0.022);
                double sizeW = HydroState.sstep01((qMouth - 1.5) / 14.0);
                this.lakeInFlareScale = (0.18 + 0.68 * gentleW) * (0.55 + 0.45 * sizeW);
                this.lakeInFlareAnchorT = this.lakeEntryT < 0.999 ? this.lakeEntryT : 1.0;
                this.lakeInFlareDt = Math.max(0.05, Math.min(0.55, lBw / arcL));
            } else {
                this.lakeInFlareScale = 0.0;
                this.lakeInFlareAnchorT = 1.0;
                this.lakeInFlareDt = 0.0;
            }
            if (!wash && this.lakeExitT > 0.0) {
                // 出湖二维势流汇水与宽顶堰收敛漏斗：软冲积岸宽缓冲刷，硬基岩峡口紧收；仅在深水湖盆内部（preH < l0 - 2.2）退让河槽深切，保证湖岸溢流口 100% 连通畅通
                double softShore = 1.0 - HydroState.sstep01((this.rh0 - 0.18) / 0.62);
                double qOutW = HydroState.sstep01((this.q0 - 1.5) / 18.0);
                this.lakeOutFlareScale = (0.14 + 0.78 * softShore) * (0.55 + 0.45 * qOutW);
                this.lakeOutFlareAnchorT = exitShoreT;
                double lOut = 42.0 + 78.0 * softShore * (0.55 + 0.45 * qOutW);
                this.lakeOutFlareDt = Math.max(0.06, Math.min(0.42, lOut / arcL));
                this.lakeExitInnerT = exitDeepT;
                double exitFadeBlocks = Math.max(18.0, Math.min(30.0, 1.5 * Discharge.halfWidth(Math.max(0.0, this.q0))));
                this.lakeExitFadeLenT = this.lakeExitInnerT > 1e-4 ? Math.min(0.32, exitFadeBlocks / arcL) : 0.0;
            } else {
                this.lakeOutFlareScale = 0.0;
                this.lakeOutFlareAnchorT = 0.0;
                this.lakeOutFlareDt = 0.0;
                this.lakeExitInnerT = 0.0;
                this.lakeExitFadeLenT = 0.0;
            }

            double qMax = Math.max(0.0, Math.max(q0, Math.max(q1, q2)) + MeanderEngine.jnPosSum(jn));
            double estBound = Math.max(this.mouthFlareMax(), !Double.isNaN(tm) ? Math.max(est, this.mouthEstScale) : est);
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
                    ChannelNetwork.evalPieceHydraulics(this, tt, qMax, 0.0, lvt, relt, 0.0, 0.0, fwBound, 0.0, false, hb);
                    if (hb[0] > wMaxCore) wMaxCore = hb[0];
                    if (hb[1] > dMaxCore) dMaxCore = hb[1];
                    if (this.canFjord) {
                        ChannelNetwork.evalPieceHydraulics(this, tt, qMax, 1.0, lvt, relt, 0.0, 0.0, fwBound, 0.0, false, hb);
                        if (hb[0] > wMaxCore) wMaxCore = hb[0];
                        if (hb[1] > dMaxCore) dMaxCore = hb[1];
                    }
                }
            }
            this.island = ChannelNetwork.computeRiverIsland(st, this, t1, p1c, wMaxCore, tm);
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
                HCell dn = st.cells.get(HydroState.key(outCx, outCz));
                if (dn == null) dn = HydroSolver.cell(st, outCx, outCz);
                boolean dnSubSea = !dn.wash && Double.isFinite(dn.level) && dn.level < SEA - 0.5;
                if (!dnSubSea && !InlandBasins.isRawAtLeastSea(st, outCx, outCz) && InlandBasins.isRawEnclosed(st, outCx, outCz)) {
                    InlandBasins.InlandBasinState dnIbs = InlandBasins.inlandBasinState(st, outCx, outCz);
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
            this.arid = HydroState.sstep01((ARID_P1 - HydroSolver.precip(st, HydroState.cellX(this.p1x), HydroState.cellZ(this.p1z))) / (ARID_P1 - ARID_P0))
                * HydroState.sstep01((MacroClimate.temperature(this.p1x, this.p1z) - 1.0) / 5.0);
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

        double outletEffT(double t) {
            double endT = lakeEntryT < 0.999 ? Math.max(lakeExitT + 0.12, Math.max(0.20, lakeEntryT)) : 1.0;
            if (lakeExitT <= 0.0 && endT >= 0.999) return t;
            if (t <= lakeExitT) return 0.0;
            if (t >= endT) return 1.0;
            double u = Math.min(1.0, (t - lakeExitT) / Math.max(1e-6, endT - lakeExitT));
            if (lakeExitT > 0.0) {
                // C1 宽顶堰平滑起步：出湖口零初斜率柔和起坡，杜绝岸缘 2 格内水位陡跌
                double launch = u < 0.18 ? (u * u / 0.36) : (u - 0.09);
                return Math.min(1.0, launch / 0.91);
            }
            return u;
        }

        double effFallT() {
            double f = lakeExitT > 0.0 ? Math.max(fallT, Math.min(0.92, lakeExitT + fallHw)) : fallT;
            if (lakeEntryT < 0.999) {
                f = Math.min(f, Math.max(lakeExitT + fallHw, lakeEntryT - fallHw - 0.05));
            }
            return f;
        }

        double effFallCliffT() {
            double tf = effFallT();
            double fc = Math.max(tf, fallCliffT);
            if (lakeEntryT < 0.999) {
                fc = Math.min(fc, Math.max(tf, lakeEntryT - 0.02));
            }
            return Math.min(0.96, fc);
        }

        /** 河谷横断面基准水位：普通段为平滑二次贝塞尔；瀑布段同步阶梯陡落并按溯源退缩跌坎 fallCliffT 保持两侧崖顶高位，根除瀑布前凸悬空。 */
        double valleyLevelAt(double tv) {
            if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
                return !Double.isNaN(l1) ? l1 : l2;
            }
            if (lakeEntryT < 0.999 && tv >= lakeEntryT) return l2;
            double tvEff = outletEffT(tv);
            if (fallDrop > 0.0) {
                double tfCliff = effFallCliffT();
                double hwV = fallHwV;
                double uFallV = (tv - (tfCliff - hwV)) / (2.0 * hwV);
                double twV = 0.25 * tvEff + 0.75 * HydroState.sstep01(uFallV);
                double a0v = (1.0 - twV) * (1.0 - twV), a1v = 2.0 * twV * (1.0 - twV), a2v = twV * twV;
                double vCliff = a0v * l0 + a1v * l1 + a2v * l2;
                return Math.max(vCliff, levelAt(tv));
            }
            double b0 = (1.0 - tvEff) * (1.0 - tvEff), b1 = 2.0 * tvEff * (1.0 - tvEff), b2 = tvEff * tvEff;
            return b0 * l0 + b1 * l1 + b2 * l2;
        }

        double nonFallLevelAt(double t) {
            if (lakeEntryT < 0.999 && t >= lakeEntryT) return l2;
            double te = outletEffT(t);
            double tb = (backwaterT < 0.999 && lakeEntryT >= 0.999)
                ? (te >= backwaterT ? 1.0 : HydroState.sstep01(te / backwaterT))
                : (lakeEntryT < 0.999 ? HydroState.sstep01(te) : te);
            double omt = 1.0 - tb;
            return omt * omt * l0 + 2.0 * omt * tb * l1 + tb * tb * l2;
        }

        /** 含瀑布真实阶梯水面的纵剖面水位（供 riverBankFloorLift 保护瀑布上游河岸免被 FastScape 削穿）。 */
        double levelAt(double t) {
            if (lakeEntryT < 0.999 && t >= lakeEntryT) return l2;
            if (fallDrop > 0.0) {
                double tf = effFallT(), hw = fallHw;
                double te = outletEffT(t);
                double uFall = (t - (tf - hw)) / (2.0 * hw);
                double tw = 0.25 * te + 0.75 * HydroState.sstep01(uFall);
                double a0 = (1.0 - tw) * (1.0 - tw), a1 = 2.0 * tw * (1.0 - tw), a2 = tw * tw;
                return a0 * l0 + a1 * l1 + a2 * l2;
            }
            return nonFallLevelAt(t);
        }

        private static final double EXP_FLARE_K = 1.8;
        private static final double EXP_FLARE_INV = 1.0 / (Math.exp(EXP_FLARE_K) - 1.0);

        private static double expTrumpet01(double u) {
            double c = Math.max(0.0, Math.min(1.0, u));
            return (Math.exp(EXP_FLARE_K * c * c) - 1.0) * EXP_FLARE_INV;
        }

        double mouthFlareMax() {
            double m = !Double.isNaN(tMouth) ? mouthEstScale : lakeInFlareScale;
            return Math.max(0.0, Math.max(m, lakeOutFlareScale));
        }

        /** 统一物理河口/入湖/出湖平面展宽倍率（Savenije 指数河口 + M1 回水入湖展宽 + 势流出湖堰口漏斗，C1 无噪声）。 */
        double mouthFlareAt(double t) {
            if (wash) return 1.0;
            double add = 0.0;
            if (!Double.isNaN(tMouth) && mouthEstScale > 1e-6 && mouthFlareDt > 1e-6) {
                double u = (t - (tMouth - mouthFlareDt)) / mouthFlareDt;
                add = mouthEstScale * expTrumpet01(u);
            } else if (lakeInFlareScale > 1e-6 && lakeInFlareDt > 1e-6) {
                double u = (t - (lakeInFlareAnchorT - lakeInFlareDt)) / lakeInFlareDt;
                add = lakeInFlareScale * expTrumpet01(u);
            }
            if (lakeOutFlareScale > 1e-6 && lakeOutFlareDt > 1e-6) {
                double uOut = 1.0 - (t - lakeOutFlareAnchorT) / lakeOutFlareDt;
                double outAdd = lakeOutFlareScale * expTrumpet01(uOut);
                if (outAdd > add) add = outAdd;
            }
            return 1.0 + add;
        }

        boolean hasLakeInteriorFade() {
            return lakeFadeLenT > 1e-6 || lakeExitFadeLenT > 1e-6;
        }

        /** 湖内河槽平滑退场系数 ∈ [0, 1]：入湖岸线后按射流尺度 C1 归零，出湖口越过溢流门槛向深湖内同样 C1 归零，消除湖底直沟。 */
        double lakeInteriorFadeAt(double t) {
            double f = 1.0;
            if (lakeFadeLenT > 1e-6 && (t > lakeEntryT || lakeFadeOffset > 1e-6)) {
                double u = lakeFadeOffset + Math.max(0.0, t - lakeEntryT) / lakeFadeLenT;
                f *= 1.0 - HydroState.sstep01(u);
            }
            if (lakeExitFadeLenT > 1e-6 && t < lakeExitInnerT) {
                double uOut = (lakeExitInnerT - t) / lakeExitFadeLenT;
                f *= 1.0 - HydroState.sstep01(uOut);
            }
            return f;
        }

        static final int CROSS_STRIDE = 4;
        volatile double[] crossMinH;
        volatile double[] crossMinSlp;
        volatile double[] crossWetW;
        volatile double[] monoLv;
        volatile double[] trenchExtraL;
        volatile double[] trenchExtraR;
        volatile double[] worldX;
        volatile double[] worldZ;
        volatile int crossStride = CROSS_STRIDE;
        volatile byte mayBeTrench; // 0=未查, 1=非深槽, 2=可能封闭断层深槽

        double[] headWorld(State st) {
            return ChannelNetwork.pieceHeadWorld(this, st);
        }

        boolean hasTrenchCandidate() {
            return ChannelNetwork.pieceHasTrenchCandidate(this);
        }

        void projectWorldToMono(State st, double x, double z, int bi, double bu, double dRaw, double wwBank, double[] out3) {
            ChannelNetwork.pieceProjectWorldToMono(this, st, x, z, bi, bu, dRaw, wwBank, out3);
        }

        double crossMinAt(State st, int bi, double bu) {
            return ChannelNetwork.pieceCrossMinAt(this, st, bi, bu);
        }

        void crossMinAndSlopeAt(State st, int bi, double bu, double[] out2) {
            ChannelNetwork.pieceCrossMinAndSlopeAt(this, st, bi, bu, out2);
        }

        double monoLevelAt(State st, double t) {
            return ChannelNetwork.pieceMonoLevelAt(this, st, t);
        }

        void crossMinSlopeAndMonoAt(State st, int bi, double bu, double[] out3) {
            ChannelNetwork.pieceCrossMinSlopeAndMonoAt(this, st, bi, bu, out3);
        }

        double trenchWallExtraAt(State st, int bi, double bu, boolean left) {
            return ChannelNetwork.pieceTrenchWallExtraAt(this, st, bi, bu, left);
        }
    }

    static final double JOIN_MIN = 0.2, JOIN_MAX = 0.85, JOIN_LEAD = 0.15, JOIN_SEP = 0.15;   // 0080i 支流并入主干的位置参数

    static final double JOIN_RAMP = 0.08;   // 0080o 并入点流量台阶的过渡长度（段参数）

    /** 工具钩子（水文图按游戏同一几何画河线）：非空时每个候选河段交出 {Poly, wash, {q0,q1,q2,est}, jn}。游戏内恒为 null。 */
    static java.util.function.Consumer<Object[]> pieceSink;

    static final int POLY_CHUNK = 8;

    static final class Poly {
        double[] xs, zs, ts, kap, segLen, invSl2;
        double[] cMinX, cMaxX, cMinZ, cMaxZ;
        int chunks;
        double minX, maxX, minZ, maxZ, amax, lw0, lw1, lw2, arcLen;
        MeanderEngine.CutoffRaw[] cutoffs = MeanderEngine.NO_CUTOFF_RAWS;
    }

    static final double[] MW_K = {24, 48, 96, 192, 384, 768};   // 0080n 蜿蜒噪声格距（含巨河 λ768 档）

    static final double MEANDER_PER_W = 12;                // 偏好格距 = 12 × 半宽（≈ 6 × 全宽）

    static final double MEANDER_REL = 5.0;   // 0108 3.5→5.0：实测蜿蜒度中位 1.29、平原 1.35（真实平原曲流 1.5–2+）                 // 摆幅系数（× 格距 × 噪声；值噪声典型幅度 ~0.45 → 实际摆幅 ~0.9 × 格距）。试过 0.5 / 1.2：实测蜿蜒度中位 1.07 / 1.16

    static final double MEANDER_FULL_W = 4;                // 半宽 ≥4 格才用满摆幅

    static final double MEANDER_FLAT = 0.03;               // 坡度 0.03 时摆幅减半

    static final double MEANDER_MTN_MIN = 0.35;            // 0096 山区下限：坡度 0.15 时原只剩 0.17，河成直槽；真实山溪随交错山嘴弯曲（蜿蜒度 1.1–1.3）

    static final double POLY_STEP = 4;                     // 折线点距（格）——最细一层蜿蜒半波长 ~24 格，点距 8 时一个弯只有几个点、折成尖角

    static final double ARID_P0 = 0.22, ARID_P1 = 0.40;   // 0080m：降水 ≤0.22 全干、≥0.40 全湿

    static final double SHOAL_R = 150, SHOAL_WL = 140, BEACH_W = 4, BEACH_WQ = 0.6;   // 0108 点坝滩宽 (BEACH_W + 0.6·半宽)·浅滩度   // 0080l：满滩的弯道半径 / 浅滩斑块尺度 / 滩宽（×shoal）

    public static final double DELTA_Q_PUBLIC = 40;               // 给 W4 沉积层用（= DELTA_Q）

    static final double EST_SEA = 2.0, EST_LAKE = 1.0;            // 0080m：入海段到河口宽基线 / 入湖段倍率

    static final boolean DELTA_BRANCHES_OFF = false;

    static final int MOUTH_STRIDE = 6;                // 0080w 入海点粗扫步长（折线点）

    static final double DELTA_Q = 40, DELTA_ANG = 0.5, DELTA_QF = 0.4;   // 仅高产沙巨河口（Q>=40, sedFlux>=20）分汊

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

    // ===== 求解器 =====

    static final int[][] NEIGHBORS = {
        {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    static final double LAKE_MIN_DEPTH = 6.0;   // 0080i：成湖最小填充深度（粗格）

    static final int LAKE_P8_SAFETY_CAP = 48;   // Wave 4D：P8 内存/BFS 防爆熔断上限（SPEC 第 3 类有界妥协；取代旧 2/4/8 格伪物理截断）

    static final double ENDORHEIC_P = 0.30;     // 0080j：洼地均值降水低于此 = 内流（与河流干旱门槛同值）

    static final double LAKE_EVAP_MUL = 2.0;    // 0.6.0 B1：开阔水面蒸发倍率（与海下内流湖 L9152 统一口径）

    static final double LAKE_INCISE_K = 4.6;    // Wave 4E (Branch 10): 温和回调外流湖出口下切（6.0→4.6），配合干旱平流蒸发均衡内外流湖比例

    static final double LAKE_ARID_EVAP_BONUS = 0.45; // Wave 4E (Branch 10): Bouchet-Morton 干旱盆地开阔水面干热平流蒸发增量（1.10→1.55×PET）

    static final double LAKE_RIFT_PROTECT = 0.70; // 0.6.0 B1：深裂谷沉降对出口下切的抗蚀保护系数

    static final double ROUTE_EPS = 1e-5;       // 0080i：路由面泛洪序增量（只定流向，不进水位）

    /** 0069 B′：填充面——**区块 priority-flood（Barnes）**，纯地形函数，与求解顺序无关。
     *  ①快速路径：沿纯 D8 能走到海 = 自由排水（水位=自身高度），不触发区块泛洪（性能关键）；
     *  ②进坑才解所在区块：从"区块边界 + 所有 h<SEA 的格"按水位递增向内泛洪，
     *    填充面天然满足"同盆同水位"，且只由地形决定；halo 吸收跨块湖盆。 */
    static final int TILE = 4, HALO = 16, HALO_MAX = 128;   // 0069 A：截断时 halo 加倍，上限 128 兜底。0080i：区块 32→4（halo 仍 16）——流量 DFS 要问洼地邻格的路由面，冷启动更常触发泛洪；单次泛洪 4096→1296 格。halo 不缩：外圈当排水口，本格离外圈至少 16 格才可信（试过 halo 4/8：与整片参考泛洪不一致）

    static final double BANK0 = 1.0, BANK_Q = 0.12;   // 0080k 河岸高（水面低于沿线细地形最低处）。0080m：2/0.25→1/0.12——用户"河都比原地形明显下切好几格"

    static final int SEG_SAMPLES = 12;   // 两格心连线 13 点（~40–60 格一点）

    static final int FLOOR_SAMPLES = 4;          // 每半段 5 点

    static final double FLOOR_REACH = 0.35;      // 只看格心附近（每半段前 35%，~90 格）：格水位是格心处的水位，

    static final int INLAND_MAX = 24;   // 0101 封闭海区上限（粗格数）

    static final int BREACH_MAX_DIST = 4, BREACH_MAX_HOPS = 4, BREACH_MAX_POPS = 64, UPSTREAM_CAP = 32;

    static final double BREACH_MAX_OVER = 4.0;

    static final double PEAK_KEEP = 40.0;

    static final double PEAK_FLOOR = 140.0;   // 0063d：只保留 >180 格的山峰（低丘走平滑面）

    static final class State extends HydroState {
        State(long seed, long epoch) {
            super(seed, epoch);
        }
    }

    static final MeanderEngine.CutoffRaw[] NO_CUTOFF_RAWS = MeanderEngine.NO_CUTOFF_RAWS;

    /** Alias for {@link #clearState()} clearing all hydro state and collaborator caches. */
    public static void clearCache() {
        clearState();
    }

    // ===== Facade delegators (100% public, package-private & test reflection ABI) =====

    public static void bindSeed(long seed) { HydroState.bindSeed(seed); }

    public static void clearState() { HydroState.clearState(); }

    public static boolean isBound() { return HydroState.isBound(); }

    public static double preHydroHeight(double x, double z) { return HydroState.preHydroHeight(x, z); }

    public static double localBaseLevel(double x, double z) { return HydroState.localBaseLevel(x, z); }

    private static State state() { return HydroState.state(); }

    static State stateForTests() { return HydroState.stateForTests(); }

    static long seed() { return HydroState.seed(); }

    public static double finalHeight(double x, double z) { return RiverCarver.finalHeight(x, z); }

    public static double finalHeightProbe(double x, double z) { return RiverCarver.finalHeightProbe(x, z); }

    static double finalHeightUncached(double x, double z) { return RiverCarver.finalHeightUncached(x, z); }

    static double carve(State st, Channel ch, double h1) { return RiverCarver.carve(st, ch, h1); }

    static double braid(State st, Channel ch, double ww) { return RiverCarver.braid(st, ch, ww); }

    public static double braidWeightAt(double x, double z) { return RiverCarver.braidWeightAt(x, z); }

    static double canyon(Channel ch, double cut) { return RiverCarver.canyon(ch, cut); }

    public static double waterLevelRaw(double x, double z) { return RiverCarver.waterLevelRaw(x, z); }

    public static double waterLevel(double x, double z) { return RiverCarver.waterLevel(x, z); }

    public static double waterLevelForBed(double x, double z, double finalBed) {
        return RiverCarver.waterLevelForBed(x, z, finalBed);
    }

    public static double fjordness(double x, double z) { return RiverCarver.fjordness(x, z); }

    public static double valleyNorm(double x, double z) { return RiverCarver.valleyNorm(x, z); }

    public static double riverEdgeDistance(double x, double z) { return RiverCarver.riverEdgeDistance(x, z); }

    public static double nearestRiverEdgeWithin(double x, double z, double maxDist, boolean wetOnly) {
        return RiverCarver.nearestRiverEdgeWithin(x, z, maxDist, wetOnly);
    }

    public static double riverBankFloorLift(double x, double z, double preBaseH, double out0) {
        return RiverCarver.riverBankFloorLift(x, z, preBaseH, out0);
    }

    public static FastScapeTileHydro fastScapeTileHydro(int tx, int tz) {
        return KarstAndMarshHost.fastScapeTileHydro(tx, tz);
    }

    public static double fastScapeMacroSink(double x, double z, double hm) {
        return KarstAndMarshHost.fastScapeMacroSink(x, z, hm);
    }

    public static int fastScapeMacroCellSink(int cx, int cz, double[] outLv) {
        return KarstAndMarshHost.fastScapeMacroCellSink(cx, cz, outLv);
    }

    public static void fastScapeSinkInfo(double x, double z, double[] out4) {
        KarstAndMarshHost.fastScapeSinkInfo(x, z, out4);
    }

    public static double nearestWetRiverLevel(double x, double z, double maxEdgeDist) {
        return RiverCarver.nearestWetRiverLevel(x, z, maxEdgeDist);
    }

    public static double valleyEdgeDistance(double x, double z) { return RiverCarver.valleyEdgeDistance(x, z); }

    static MacroLakes.WetLake[] wetBoxesAt(int cx, int cz) { return MacroLakes.wetBoxesAt(cx, cz); }

    public static double nearWetLakeLevel(double x, double z) { return MacroLakes.nearWetLakeLevel(x, z); }

    public static boolean nearestWetLakeInfo(double x, double z, double maxDist, double[] out3) {
        return MacroLakes.nearestWetLakeInfo(x, z, maxDist, out3);
    }

    public static double lakeBankFloorLift(double x, double z, double preBaseH, double out0) {
        return MacroLakes.lakeBankFloorLift(x, z, preBaseH, out0);
    }

    public static double[] dryLakePlayaInfo(double x, double z) { return MacroLakes.dryLakePlayaInfo(x, z); }

    public static double[] dryLakePrimaryPlaya(double x, double z) { return MacroLakes.dryLakePrimaryPlaya(x, z); }

    public static double nearDryLakeLevel(double x, double z) { return MacroLakes.nearDryLakeLevel(x, z); }

    public static double dryLakePrimaryLevel(double x, double z) { return MacroLakes.dryLakePrimaryLevel(x, z); }

    public static double[] nearDryLakeInfo(double x, double z) { return MacroLakes.nearDryLakeInfo(x, z); }

    public static double[] lakeShoreContext(double x, double z, double hBed) {
        return MacroLakes.lakeShoreContext(x, z, hBed);
    }

    public static double alluvialMarshLakeLevel(double x, double z, double hBed) {
        return MacroLakes.alluvialMarshLakeLevel(x, z, hBed);
    }

    public static double lakeShoreFade(double x, double z, double h, double span) {
        return MacroLakes.lakeShoreFade(x, z, h, span);
    }

    public static double lakeShoreIrregMask(double x, double z, double h) { return MacroLakes.lakeShoreIrregMask(x, z, h); }

    public static double wetBoxLakeProtectFade(double x, double z, double h, double fadeHead) {
        return MacroLakes.wetBoxLakeProtectFade(x, z, h, fadeHead);
    }

    public static double lakeProtectFade(double x, double z, double h, double fadeHead) {
        return MacroLakes.lakeProtectFade(x, z, h, fadeHead);
    }

    public static double lakeWaterLevel(double x, double z) { return MacroLakes.lakeWaterLevel(x, z); }

    public static double coarseLakeLevelForUltraFar(int cx, int cz, boolean computeIfMissing) {
        return MacroLakes.coarseLakeLevelForUltraFar(cx, cz, computeIfMissing);
    }

    static double lakeLevelAt(double x, double z, double h1) { return MacroLakes.lakeLevelAt(x, z, h1); }

    public static double riverProximity(double x, double z) { return RiverCarver.riverProximity(x, z); }

    public static double perennialRiverProximity(double x, double z) { return RiverCarver.perennialRiverProximity(x, z); }

    public static double perennialRiverScale(double x, double z) { return RiverCarver.perennialRiverScale(x, z); }

    public static boolean riverMicroclimateAt(double x, double z, double hSurf, double[] out4) {
        return RiverCarver.riverMicroclimateAt(x, z, hSurf, out4);
    }

    public static boolean lakeFreezeInfo(double x, double z, double[] out4) { return MacroLakes.lakeFreezeInfo(x, z, out4); }

    public static boolean lakeMicroclimateAt(double x, double z, double sumUx, double sumUz,
                                             double winUx, double winUz, double[] out4) {
        return MacroLakes.lakeMicroclimateAt(x, z, sumUx, sumUz, winUx, winUz, out4);
    }

    static Channel channelAt(double x, double z) { return ChannelNetwork.channelAt(x, z); }

    static Channel channelAt(State st, double x, double z, double h1pre) { return ChannelNetwork.channelAt(st, x, z, h1pre); }

    static Channel channelAtUncached(double x, double z) { return ChannelNetwork.channelAtUncached(x, z); }

    static Channel channelAtUncached(double x, double z, double h1pre) {
        return ChannelNetwork.channelAtUncached(x, z, h1pre);
    }

    static double[] unwarp(State st, double wx, double wz) { return ChannelNetwork.unwarp(st, wx, wz); }

    public static double[] mouthAt(int cx, int cz) { return ChannelNetwork.mouthAt(cx, cz); }

    public static double[] lakeMouthAt(int cx, int cz) { return ChannelNetwork.lakeMouthAt(cx, cz); }

    public static double[][] aridWashCellsNear3x3(int cx0, int cz0) { return HydroSolver.aridWashCellsNear3x3(cx0, cz0); }

    public static double[] nearestAridWashCell(double x, double z) { return HydroSolver.nearestAridWashCell(x, z); }

    static Piece[] window(State st, int cx, int cz) { return ChannelNetwork.window(st, cx, cz); }

    private static Piece[] cellPieces(State state, int ccx, int ccz) { return ChannelNetwork.cellPieces(state, ccx, ccz); }

    static int d8InMask(State st, int cx, int cz) { return ChannelNetwork.d8InMask(st, cx, cz); }

    static Poly poly(State st, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn) {
        return MeanderEngine.poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn);
    }

    static Poly poly(State st, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn,
                     int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return MeanderEngine.poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn, selfCx, selfCz, inCx, inCz, outCx, outCz);
    }

    static Poly polyCubic(State st, double p0x, double p0z, double c1x, double c1z, double c2x, double c2z,
                          double p2x, double p2z, double q0, double q1, double q2, double est, boolean wash,
                          double cq, int taper, double[] jn,
                          int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return MeanderEngine.polyCubic(st, p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn, selfCx, selfCz, inCx, inCz, outCx, outCz);
    }

    static double qAt(double t, double q0, double q1, double q2, double[] jn) { return MeanderEngine.qAt(t, q0, q1, q2, jn); }

    static double jnSum(double[] jn) { return MeanderEngine.jnSum(jn); }

    static double jnPosSum(double[] jn) { return MeanderEngine.jnPosSum(jn); }

    static double[] polyAt(Poly pl, double t) { return MeanderEngine.polyAt(pl, t); }

    static double meanderOffset(State st, double x, double z, double w) { return MeanderEngine.meanderOffset(st, x, z, w); }

    public static double lowland(double x, double z) { return MeanderEngine.lowland(x, z); }

    static double shoalFactor(State st, double side, double kap, double ptx, double ptz, double lv) {
        return MeanderEngine.shoalFactor(st, side, kap, ptx, ptz, lv);
    }

    static double sstep01(double t) { return HydroState.sstep01(t); }

    static double rampC1(double t) { return HydroState.rampC1(t); }

    public static double seaSnap(double l) { return RiverCarver.seaSnap(l); }

    static double seaSnapFor(double l, double seaFloor) { return RiverCarver.seaSnapFor(l, seaFloor); }

    static void closestOnQuad(double px, double pz, Piece pc, double[] out) { MeanderEngine.closestOnQuad(px, pz, pc, out); }

    static void closestOnQuad(double px, double pz, double p0x, double p0z, double p1x, double p1z,
                              double p2x, double p2z, double[] out) {
        MeanderEngine.closestOnQuad(px, pz, p0x, p0z, p1x, p1z, p2x, p2z, out);
    }

    static double floorHalfWidth(Channel ch) { return RiverCarver.floorHalfWidth(ch); }

    static double valleyHalfWidth(Channel ch, double h1) { return RiverCarver.valleyHalfWidth(ch, h1); }

    static double valleyHalfWidthFjord(Channel ch, double h1) { return RiverCarver.valleyHalfWidthFjord(ch, h1); }

    static double clampFloorHalfWidth(double fpW, double valleyW, double cut) {
        return RiverCarver.clampFloorHalfWidth(fpW, valleyW, cut);
    }

    static double valleyHalfWidthRiver(Channel ch, double h1) { return RiverCarver.valleyHalfWidthRiver(ch, h1); }

    static double cellCenter(int c) { return HydroState.cellCenter(c); }

    static int cellX(double x) { return HydroState.cellX(x); }

    static int cellZ(double z) { return HydroState.cellZ(z); }

    public static double[] cellInfo(double x, double z) { return RiverCarver.cellInfo(x, z); }

    public static double majorBaseLevel(int cx, int cz, double minQ) { return RiverCarver.majorBaseLevel(cx, cz, minQ); }

    public static boolean isSeaOrLakeCell(double x, double z) { return RiverCarver.isSeaOrLakeCell(x, z); }

    public static int cellDir(double x, double z) { return RiverCarver.cellDir(x, z); }

    public static Object channelAtPublic(double x, double z) { return RiverCarver.channelAtPublic(x, z); }

    public static double valleyWeight(double x, double z) { return RiverCarver.valleyWeight(x, z); }

    public static double channelJoinLevel(double x, double z, double extraReach) {
        return RiverCarver.channelJoinLevel(x, z, extraReach);
    }

    public static double[] channelProfile(double x, double z) { return RiverCarver.channelProfile(x, z); }

    public static double[] riverMicroContext(double x, double z) { return RiverCarver.riverMicroContext(x, z); }

    public static boolean isRiverWetColumn(double x, double z) { return RiverCarver.isRiverWetColumn(x, z); }

    public static boolean isFallLipColumn(double x, double z, double bed) { return RiverCarver.isFallLipColumn(x, z, bed); }

    public static boolean isWaterfallChuteColumn(double x, double z) { return RiverCarver.isWaterfallChuteColumn(x, z); }

    public static double riverReliefFade(double x, double z) { return RiverCarver.riverReliefFade(x, z); }

    public static double riverChannelFade(double x, double z) { return RiverCarver.riverChannelFade(x, z); }

    public static double fjordGlacialWallMask(double x, double z, double h1) {
        return RiverCarver.fjordGlacialWallMask(x, z, h1);
    }

    public static double fjordWeight(double x, double z) { return RiverCarver.fjordWeight(x, z); }

    public static double canyonOrWaterfallMask(double x, double z, double h1) {
        return RiverCarver.canyonOrWaterfallMask(x, z, h1);
    }

    public static double[] channelGeom(double x, double z) { return RiverCarver.channelGeom(x, z); }

    public static boolean channelGeomInto(double x, double z, double[] out5) {
        return RiverCarver.channelGeomInto(x, z, out5);
    }

    public static double[] riverSampleInCell(int cx, int cz) { return RiverCarver.riverSampleInCell(cx, cz); }

    public static boolean hasChannel(double x, double z) { return RiverCarver.hasChannel(x, z); }

    public static double channelDist(double x, double z) { return RiverCarver.channelDist(x, z); }

    public static double[] channelFlowDir(double x, double z) { return RiverCarver.channelFlowDir(x, z); }

    public static double channelLevel(double x, double z) { return RiverCarver.channelLevel(x, z); }

    public static double[] channelProfileCoarse(double x, double z) { return RiverCarver.channelProfileCoarse(x, z); }

    public static boolean isChannelWetCoarse(double x, double z, double pad) {
        return RiverCarver.isChannelWetCoarse(x, z, pad);
    }

    public static boolean mayHaveChannelWaterNear(double x0, double z0, double reach) {
        return RiverCarver.mayHaveChannelWaterNear(x0, z0, reach);
    }

    public static boolean isGridWetCoarse(double x0, double z0, int samples, double step, double pad) {
        return RiverCarver.isGridWetCoarse(x0, z0, samples, step, pad);
    }

    public static double[] shoreInfo() { return MacroLakes.shoreInfo(); }

    public static double cellQ(int cx, int cz) { return RiverCarver.cellQ(cx, cz); }

    public static boolean hasRiverConfluenceOrBranchNear(double wx, double wz, double hostX, double hostZ, double radius) {
        return RiverCarver.hasRiverConfluenceOrBranchNear(wx, wz, hostX, hostZ, radius);
    }

    public static OxbowCutoff[] oxbowCutoffsInGrid(int gx, int gz, double grid) {
        return MeanderEngine.oxbowCutoffsInGrid(gx, gz, grid);
    }

    static long key(int cx, int cz) { return HydroState.key(cx, cz); }

    static long rawKey(int cx, int cz) { return HydroState.rawKey(cx, cz); }

    static double lakeLevelOf(int cx, int cz) { return MacroLakes.lakeLevelOf(cx, cz); }

    static double lakeLevelOf(State st, int cx, int cz) { return MacroLakes.lakeLevelOf(st, cx, cz); }

    static double dryLakeLevelOf(State st, int cx, int cz) { return MacroLakes.dryLakeLevelOf(st, cx, cz); }

    static boolean isExorheicWetLakeCell(State st, int cx, int cz) { return MacroLakes.isExorheicWetLakeCell(st, cx, cz); }

    static int findSpillingLakeNeighbor(State st, int cx, int cz) { return MacroLakes.findSpillingLakeNeighbor(st, cx, cz); }

    public static double[] headwaterInCell(int cx, int cz) { return HydroSolver.headwaterInCell(cx, cz); }

    static HCell cell(int cx, int cz) { return HydroSolver.cell(cx, cz); }

    static HCell cell(State st, int cx, int cz) { return HydroSolver.cell(st, cx, cz); }

    static boolean isCandidateLakeCell(State st, int cx, int cz, double h, double fill) {
        return MacroLakes.isCandidateLakeCell(st, cx, cz, h, fill);
    }

    static boolean isLakeCell(State st, int cx, int cz, double h, double fill) {
        return MacroLakes.isLakeCell(st, cx, cz, h, fill);
    }

    static boolean isDryLake(State st, int cx, int cz) { return MacroLakes.isDryLake(st, cx, cz); }

    static double route(State st, int cx, int cz) { return HydroSolver.route(st, cx, cz); }

    static double fillLevel(State st, int cx, int cz) { return HydroSolver.fillLevel(st, cx, cz); }

    static boolean drainsRaw(State st, int cx, int cz) { return HydroSolver.drainsRaw(st, cx, cz); }

    static HydroState.TileState computeTile(State st, int tx, int tz) { return HydroSolver.computeTile(st, tx, tz); }

    static HydroSolver.TileFloodResult floodTile(State st, int tx, int tz, int halo) {
        return HydroSolver.floodTile(st, tx, tz, halo);
    }

    static double bankHeight(int cx, int cz, double q) { return HydroSolver.bankHeight(cx, cz, q); }

    static double channelFloor(State st, int cx, int cz, int dir) { return HydroSolver.channelFloor(st, cx, cz, dir); }

    static double channelFloor(State st, int cx, int cz, int dir, double q) {
        return HydroSolver.channelFloor(st, cx, cz, dir, q);
    }

    static double segFloor(State st, int cx, int cz, int dir) { return HydroSolver.segFloor(st, cx, cz, dir); }

    static double segMidFloor(State st, int cx, int cz, int dir) { return HydroSolver.segMidFloor(st, cx, cz, dir); }

    static boolean hasRiverInflow(State st, int cx, int cz) { return HydroSolver.hasRiverInflow(st, cx, cz); }

    static boolean hasWashInflow(State st, int cx, int cz) { return HydroSolver.hasWashInflow(st, cx, cz); }

    static int maxUpstreamRiverDepth(State st, int cx, int cz, int maxDepth) {
        return HydroSolver.maxUpstreamRiverDepth(st, cx, cz, maxDepth);
    }

    static int d8(State st, int cx, int cz, double h) { return HydroSolver.d8(st, cx, cz, h); }

    static int d8Raw(State st, int cx, int cz, double h) { return HydroSolver.d8Raw(st, cx, cz, h); }

    static double tieBreak(State st, int x, int z) { return HydroSolver.tieBreak(st, x, z); }

    public static double cellSedFlux(int cx, int cz) { return HydroSolver.cellSedFlux(cx, cz); }

    public static double cellIceFlux(int cx, int cz) { return HydroSolver.cellIceFlux(cx, cz); }

    public static double iceFluxAt(double x, double z) { return HydroSolver.iceFluxAt(x, z); }

    static double flow(State st, int cx, int cz) { return HydroSolver.flow(st, cx, cz); }

    public static java.util.List<KarstConduit> karstConduitsNear(int minX, int minZ, int maxX, int maxZ) {
        return KarstAndMarshHost.karstConduitsNear(minX, minZ, maxX, maxZ);
    }

    public static java.util.List<double[]> karstRiverHeadwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        return KarstAndMarshHost.karstRiverHeadwatersNear(minX, minZ, maxX, maxZ, margin);
    }

    public static java.util.List<double[]> glacialPortalHeadwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        return KarstAndMarshHost.glacialPortalHeadwatersNear(minX, minZ, maxX, maxZ, margin);
    }

    public static MarshCell marshCellAt(int cx, int cz) { return KarstAndMarshHost.marshCellAt(cx, cz); }

    public static MarshHostInfo marshHostInfo(int cx, int cz) { return KarstAndMarshHost.marshHostInfo(cx, cz); }

    static boolean upstreamOf(State st, int ux, int uz, int x, int z) { return HydroSolver.upstreamOf(st, ux, uz, x, z); }

    static boolean flowsInto(State st, int ux, int uz, int x, int z) { return HydroSolver.flowsInto(st, ux, uz, x, z); }

    public static boolean isOpenOceanAt(double x, double z) { return InlandBasins.isOpenOceanAt(x, z); }

    public static double enclosedCoastalPitFade(double x, double z) { return InlandBasins.enclosedCoastalPitFade(x, z); }

    public static boolean isInSeaMouthZone(double x, double z, double radiusBlocks) {
        return InlandBasins.isInSeaMouthZone(x, z, radiusBlocks);
    }

    public static boolean inlandSea(double x, double z) { return InlandBasins.inlandSea(x, z); }

    public static boolean hasCoarseSeaNear(double x, double z) { return InlandBasins.hasCoarseSeaNear(x, z); }

    public static double openSeaFade(double x, double z) { return InlandBasins.openSeaFade(x, z); }

    public static double coarseOpenSeaFade(double x, double z) { return InlandBasins.coarseOpenSeaFade(x, z); }

    public static long[] inlandMaskTelemetrySnapshot(boolean reset) {
        return InlandBasins.inlandMaskTelemetrySnapshot(reset);
    }

    public static boolean chunkMayHaveSubSeaBasin(int x0, int z0) { return InlandBasins.chunkMayHaveSubSeaBasin(x0, z0); }

    public static int inlandBasinInfoForBed(double x, double z, double hBed, double[] eqOut) {
        return InlandBasins.inlandBasinInfoForBed(x, z, hBed, eqOut);
    }

    static double[] inlandBasinCellForTest(State st, int cx, int cz) {
        return InlandBasins.inlandBasinCellForTest(st, cx, cz);
    }

    public static int inlandBasinKind(double x, double z) { return InlandBasins.inlandBasinKind(x, z); }

    public static double inlandBasinWaterLevel(double x, double z) { return InlandBasins.inlandBasinWaterLevel(x, z); }

    public static double inlandBasinProtectFade(double x, double z) { return InlandBasins.inlandBasinProtectFade(x, z); }

    static double rawHeight(State st, int cx, int cz) { return InlandBasins.rawHeight(st, cx, cz); }

    static double height(int cx, int cz) { return InlandBasins.height(cx, cz); }

    static double height(State st, int cx, int cz) { return InlandBasins.height(st, cx, cz); }

    static double precip(State st, int cx, int cz) { return HydroSolver.precip(st, cx, cz); }

    static double cellTemp(State st, int cx, int cz) { return HydroSolver.cellTemp(st, cx, cz); }

    public static double cellRunoffP(int cx, int cz) { return HydroSolver.cellRunoffP(cx, cz); }

    public static double cellRunoffRaw(int cx, int cz) { return HydroSolver.cellRunoffRaw(cx, cz); }

    public static double cellClimP(int cx, int cz) { return HydroSolver.cellClimP(cx, cz); }

    static double runoffP(State st, int cx, int cz) { return HydroSolver.runoffP(st, cx, cz); }

    public static double mountainRunoff(double x, double z) { return HydroSolver.mountainRunoff(x, z); }

    static HCell store(State st, HCell c, int cx, int cz) { return HydroSolver.store(st, c, cx, cz); }

    static double hash01(long seed, long a, long b) { return HydroState.hash01(seed, a, b); }

    static double valueNoise(long seed, double x, double z, double wl) { return HydroState.valueNoise(seed, x, z, wl); }

    static double smooth(double t) { return HydroState.smooth(t); }

    static double gradNoise(long seed, double x, double z, double wl) { return HydroState.gradNoise(seed, x, z, wl); }

    public static int[] auditCellRiverTopology(int cx, int cz) { return ChannelNetwork.auditCellRiverTopology(cx, cz); }

    public static int auditCrossCellLandCrossings(int cxMin, int cxMax, int czMin, int czMax) {
        return ChannelNetwork.auditCrossCellLandCrossings(cxMin, cxMax, czMin, czMax);
    }

}
