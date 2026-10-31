package com.wegener.terrain.macro;

import java.util.concurrent.atomic.AtomicLong;

/**
 * W1 宏观地形核心（决策0030/0031：分形骨架 + 板块对定型边界动力学）。
 *
 * <p>结构：双域扭曲（板块场温和长波=边界局部近直；地壳场强扭曲=海岸分形）→
 * 分形地壳场（海陆之形）+ 单层重尾各向异性 Voronoi 板块镶嵌（无周期、幂律尺寸）→
 * 按板块对定型的边界动力学（碰撞/俯冲/洋脊/走滑，俯冲极性整段稳定，构造幅度
 * ∝√板块尺度、固定空间宽度窄带）+ 主动/被动边缘（陆架按边界接近度塌缩）。
 * 0050：山系内部脊线在断层坐标系下各向异性生成（平行断层=山成带不成斑）；
 * 深海压平（洋壳正异常不再造浅台地）；小板块山门控（治同心圆残留）；
 * 海平面附近起伏阻尼（浪蚀平面代理）。
 * 纯函数 (种子,x,z)→高程；全部常量登记 PARAMETERS「W1」。</p>
 */
public final class MacroTerrain {

    // ===== 域扭曲（双场分离，0031）=====
    static final double WARP_PLATE_AMP = 3000, WARP_PLATE_WL = 2048;   // 板块场中波弯曲
    static final int WARP_PLATE_OCT = 2;
    static final double ARC_AMP = 2200, ARC_WL = 9000;                // 长波弧度：俯冲带/海沟的弧形基因（0038）
    static final int ARC_OCT = 2;
    static final double WARP_CRUST_AMP = 1200, WARP_CRUST_WL = 2048;  // 0053d：1024→2048——λ512 倍频把海岸在 1km 尺度撕成海岬/港湾链（用户"碎岛感"批评；λ512-1024 岸线粗糙属 W4 浪蚀，D9）
    static final int WARP_CRUST_OCT = 2;
    static final double PERSISTENCE = 0.58;

    // ===== 区域分异场（0032→0053 改道）=====
    static final double REGIME_WAVELENGTH = 6000; // 0053：组织场不再直接偏置地壳——改经根胞概率驱动板块陆壳（大陆群经由板块兑现）
    static final int REGIME_OCTAVES = 2;
    static final double PASSIVE_PAIR_CHANCE = 0.20;      // 被动板块对（无构造带宽、宽陆架）

    // ===== 地壳场（0053：板块携带——用户裁定方向 A）=====
    // 旧慢场（0.7×λ4096 噪声 − 组织/极性偏置）退役：海陆与板块仅 ±0.08 弱耦合，大陆不随板块走
    // （D5 实测：板块内陆地占比无陆洋之分、30.8% 洋中脊穿陆、环形圈闭湖群）。现在：
    // 陆板 = 板内连贯陆核（边缘 falloff = 板内被动陆缘，大西洋型海岸）；洋板 = 深洋值
    // （结构上不可成陆，太平洋型）。海岸纹理仍守 λ≥1024 慢场纪律（0050b，防碎屑岛雾）。
    static final double CONT_THRESHOLD = 0.50;     // 0068：边界类型用陆壳场阈值（越大越偏洋）
    static final double CONT_PLATE_PROB = 0.45;    // 0068：落块用逐板陆壳概率（决定陆地占比）
    static final double CONT_MIN_SCALE = 800, CONT_MAX_SCALE = 3200; // 碎板陆壳概率按尺度衰减（碎板=洋壳残片为主）
    static final double CONT_CORE = 0.42;       // 陆核地壳值（板内恒 > 阈值）
    static final double OCEAN_CORE = -0.35;     // 洋板地壳基值（+纹理后仍 < 阈值——洋板无陆）
    static final double CRUST_TEX_AMP = 0.08, CRUST_TEX_WL = 2048;   // 0053d：0.18→0.08——纹理幅度超过陆架过渡宽（0.10-0.24），海岸游移 ±780 格成群岛感；km 级粗糙归 W4
    static final int CRUST_TEX_OCT = 2;
    static final double BLOB_R_MIN = 2.20, BLOB_R_MAX = 3.20;       // 陆核半径 / 名义 cell（大 R 覆盖整板；海岸由断层减薄带裁决）
    static final double BLOB_R_FLOOR = 11000;                         // 陆核半径绝对地板（中板位点漂移 ~4-5k 需兜底）
    static final double BLOB_EDGE_IN = 0.84, BLOB_EDGE_OUT = 1.25;  // 陆核边缘 falloff 带（板内被动陆缘，宽 ~0.3R）
    static final double CRUST_THRESHOLD = -0.19;    // 0052 重标定（大陆化增陆后回带：8种子均值 40.8%，D5 探针 tools/land_probe.jsh）；0063g 未动（盆地地板接管海岸后阈值与陆地解耦，回陆杠杆=CONT_PROB）
    static final double SHELF_WIDTH = 0.12;           // 0046：0.06→0.12，陆架过渡带加倍（修断崖海岸）
    static final double SHELF_COLLAPSE_NEAR = 0.25, SHELF_COLLAPSE_FAR = 0.85; // 主动边缘塌缩带
    static final double CONT_BASE = 73;
    static final double PLATEAU_AMP = 42, PLATEAU_WL = 3500;  // 0047：大陆高原场（基面 73±25）
    static final double OCEAN_BASE = -42;

    // ===== 板块镶嵌（0037：递归断层分裂——二维分形结构+扰动，用户方案）=====
    static final double ROOT_LATTICE = 25600;           // 0043：2× 原根——周期推到 25600（80000²下~3周期 vs 原6.3）
    static final int SPLIT_MAX_DEPTH = 10;              // 0043：加深（前3层超板块必然分裂，实际板块从第4层起）
    static final double[] SPLIT_BASE_P = {0.97, 0.15, 0.30, 0.18, 0.09, 0.045, 0.022, 0.011, 0.006, 0.003, 0.002}; // 0054：深层谱↓0.4×——板中位4400≈山带宽，山被误读为"板内"（用户#1/#4）；巨板优先
    static final double SPLIT_BELT_GAIN = 1.5;          // 0054：2.3→1.5——活动带碎屑化保留但不再把带内撕到生物群系尺度
    static final double SPLIT_NEARFAULT_BOOST = 1.10;   // 断层邻近分裂加成：变形带碎屑化（防级联过裂）
    static final double CHILD_OFFSET_FRAC = 0.32;       // 0044：0.22→0.32，子代远离断层线（防薄片）
    static final double ROOT_JITTER_FRAC = 0.45;
    static final double ORIENT_WAVELENGTH = 48000;    // 0043：推大——消除走向特征尺度
    static final int ORIENT_OCTAVES = 2;
    static final double ANISO_REG_MIN = 0.72;          // 区域度量椭圆度（统一施加，无圆弧）
    static final double ACTIVITY_WAVELENGTH = 48000;  // 0043：推大——消除碎裂带特征间距
    static final int ACTIVITY_OCTAVES = 2;
    static final double BELT_HALF_WIDTH = 0.28;       // 带半宽（|场值|域值，控制带宽）
    static final double FAULT_ROUGHNESS = 0.08;         // 断层粗糙度：边界=曲线而非直线（0044）
    static final double MIN_ANGLE_DIFF = Math.PI / 9.0;  // 最小父-子断层角差（20°，防薄片）
    static final double SUBDUCT_LIGHTER_BIAS = 0.80;   // 轻板块俯冲的先验概率

    // ===== 边界带空间宽度（固定格数，不再随权重放大，0031）=====
    static final double T_NARROW = 250;   // 海沟/裂谷/前渊
    static final double T_MID = 2200;     // 山带核部（bump 的中心区）
    static final double STRESS_DECAY = 4500;   // 0049：应力衰减尺度——边界力穿透板块内部
    static final double EPEIROGENIC_MAX = 60;  // 0054：高原化残余上限（青藏级抬升≈+60；常数高原不再随板块 scaleF 放大——大板板内曾 +240 成白山）
    static final double STRESS_FLOOR = 0.06;   // 远处残余（古缝合带/板块整体隆升的底）
    static final double T_WIDE = 1300;    // 陆架塌缩（主动/被动边缘）

    // ===== 构造幅度 =====
    static final double FOREDEEP_MIN = 15, FOREDEEP_MAX = 30;        // 碰撞俯冲侧前渊
    static final double TRENCH_MIN = 50, TRENCH_MAX = 90;            // 海沟（深而窄、锋利）
    static final double COLLISION_MIN = 84, COLLISION_MAX = 134;   // 0069：300/480 ×0.28——理论峰值 134×3.54≈474，实测最大 ~380（仅最大板块偶触钳制）
    static final double ARC_MIN = 59, ARC_MAX = 104;                // 0069：210/370 ×0.28（火山弧峰值 104×3.54≈368）
    static final double ISLAND_ARC_AMP_MIN = 90, ISLAND_ARC_AMP_MAX = 150;  // 0068 洋内岛弧幅度（自洋底算，可露海面）
    static final double RIDGE_TOP_MIN = 14, RIDGE_TOP_MAX = 26;   // 0052：50/55→14/26——脊顶水深 37-49（≈真实 2000-2500m），不再贴海面
    static final double RIDGE_FLANK_WL = 650;                     // 0052：脊翼专属归一化（T_NARROW 的 2.6×）——宽缓双翼替代窄堤坝
    static final double RIDGE_AXIAL_MIN = 10, RIDGE_AXIAL_MAX = 15;  // 轴部裂谷
    static final double SCARP_MIN = 8, SCARP_MAX = 20;
    static final double TRANSFORM_CHANCE = 0.08;        // 0046b：更多聚敛边界
    static final double RELIEF_SCALE_EXP = 0.5, RELIEF_SCALE_REF = 2048;
    static final double UNDULATION_WAVELENGTH = 1800;   // 0047：700→1800，缓坡丘陵尺度
    static final int UNDULATION_OCTAVES = 3;
    static final double UNDULATION_CONT = 45;           // 板内丘陵（W4 侵蚀前的构造骨架值；丘陵谱带受 V 形包络结构性压制，登记 D9→W4）
    static final double BELT_LAND_GATE_RISE = 24.0;     // 0052：9→24——海岸带山体渐升更缓（叠加 0052c 宽 shelf 治刀切海岸）
    // 0066 垂直预算：按 SPEC §2.2 恢复原设计——世界改用 wegener:overworld_tall
    //（min_y=−64 / height=576 → 方块 y∈[−64,511]，建造上限 512 排他），地形带 −56..380。
    // 旧值 −80..680 的问题（实测，4 种子 16 万采样，测真正落块的**侵蚀面**）：4.37% 列低于世界底 −64
    //（整列水、无基岩无海床）、0.07% 列高于旧世界顶 319（贴顶截平）。下限留 8 格基岩带（D9：极值仍硬钳）。
    static final double MIN_HEIGHT = -56;    // −64 底 + 8 格基岩带余量
    static final double MAX_HEIGHT = 380;    // SPEC 地形生成上限（世界顶 511，留 131 格建造余量）
    static final double SURFACE_TRANSITION = 8.0;

    // ===== 山系化与海岸形态（0050）=====
    static final double RANGE_ALONG_WL = 2800, RANGE_ACROSS_WL = 230;  // 碰撞山系内部脊线：平行断层走向（≈12:1 伸长）
    static final double ARC_ALONG_WL = 2200, ARC_ACROSS_WL = 200;      // 火山弧内部脊线
    static final double MTN_PLATE_MIN = 700, MTN_PLATE_MAX = 1400;     // 小板块不出山带（治整胞同心隆升残留）
    static final double SEA_LEVEL = 63.0;                              // 原版对照
    static final double UNDULATION_SEA_CAP = 1.0;                      // 0051：0.8→1.0——amp ≤ |h−63|，触线由贴面吸附裁决（仍无穿海尖点）；放宽丘陵带
    static final double UNDULATION_COAST_BAND = 64.0;                  // 陆侧 tanh 渐升带宽（海岸平原）
    // ===== 造山带支脊与丘陵垄岗（0063）=====
    static final double VALLEY_AMP = 70;
    static final double VALLEY_WL_ALONG = 1600;
    static final double VALLEY_WL_ACROSS = 500;
    static final double HILLS_AMP = 65;
    static final double HILLS_WL = 1100;
    static final int HILLS_OCT = 2;
    // ===== 板内倾斜盆地（0063g：倾斜半管=轴槽收拢+沿轴单向倾斜+沉积平化）=====
    // 治河短/分叉少/平行流的共同根因：大陆内部原为「平基面+零均值噪声」——分水岭随机
    // 居中、干流被中途截断（0063f 残留：最长干流 2048）。v1 纯倾斜面实测不收敛：每条河
    // 垂直海岸直奔入海（平行排水，断因=海）。v2 亚马逊解构=前陆盆地轴部河：
    // 盆地板 = 沿轴单向倾斜（整盆东流）× 垂轴 V 形轴槽（两侧汇入轴向）——干流=轴长≈板长。
    // 低陆面（plateau 低地=沉积盆地载体）混合到该面；高地（山地/盾地）不混合、丘陵保留
    // ——「屏障+整盆东流」在屏障恰好位于高端的板块涌现。沉积盖层平滑：平原残余丘陵/
    // 起伏压到 BASIN_RESIDUAL（盆地填平=丘陵谱带填充，D9 清账）。
    static final double BASIN_FLOOR_MIN = 66.0;        // 盆地板低端口径（出海口基面，恒>海平面）
    static final double BASIN_TILT_MIN = 55, BASIN_TILT_MAX = 100;  // 沿轴板端到端落差（哈希）
    static final double BASIN_TROUGH_MIN = 20, BASIN_TROUGH_MAX = 42;  // 轴槽深度（V 形收拢；哈希）
    static final double BASIN_HALF_FRAC = 0.36;        // 沿轴倾斜名义半宽 / 板块尺度（端部斜坡延伸）
    static final double BASIN_TROUGH_HALF = 0.32;      // 轴槽半宽 / 板块尺度（V 壁到此抬满）
    static final double BASIN_GATE_LO = 88.0, BASIN_GATE_HI = 125.0;  // 平原门（丘陵前高程带）
    static final double BASIN_CORR_IN = 0.10, BASIN_CORR_OUT = 0.22;  // 轴廊半宽/板块尺度（干流切穿盾地拱）
    static final double BASIN_FLAT = 0.94;             // 地板混合强度（盖层换盖——残余须≪坡度信号）
    static final double BASIN_RESIDUAL = 0.02;         // 平原残余起伏系数（近零地板=无坑平原，坑即泛洪大湖）
    static final double BASIN_AXIS_UND = 5.5;          // 0063h 沿轴长波起伏：水平面∩倾斜平面=直线岸（矩形湖根因）；0063j 3.5→5.5（用户"湖仍有直角"）
    static final double BASIN_AXIS_WL_FRAC = 0.15;     // 0063j 0.18→0.15——更短波长摆动（~1900 @scale12800）
    static final double BASIN_SCALE_MIN = 1600, BASIN_SCALE_MAX = 3600;  // 小板块不出盆地
    // ===== 山系内部结构（0051，用户第三轮批评：指纹平行/奥利奥对称/圈闭海沟）=====
    static final double RIDGE_PERSISTENCE = 0.45;                      // 主脊支配（0.55→0.45：次脊让位，主次分明）
    static final double IMBRICATE_ROT_1 = Math.toRadians(22), IMBRICATE_ROT_2 = Math.toRadians(-16);  // 次脊斜交角（叠瓦状逆冲席/背冲席）
    static final double TRENCH_LAND_FADE = 25.0;                       // 海沟在陆基上的衰减带宽（陆上→前陆洼陷，治圈闭圆湖）

    // ===== 造山带大陆化（0052，用户第四轮批评：造山被独立海陆场吞掉→平行海岸断崖）=====
    // 因果链单向（D1 无环）：plateAt（不依赖地壳）→ 带型/极性 → 地壳偏置 → 海陆 → 高程。
    // 缝合带=已闭合洋盆（陆壳）；陆壳仰冲侧=安第斯（陆）；洋壳仰冲侧=列岛弧（窄带强偏置成岛链）；
    // 俯冲侧反偏置=海沟外隆保持洋壳。海岸不再切穿山带核部——治「山被海吞」的刀切线。
    static final double ORO_SUTURE_BIAS = 0.55;    // 陆陆缝合带全带宽大陆化（核部成陆率 ~97%——缝合带=已闭合洋盆，山链不再被海切段）
    static final double ORO_ARC_BIAS = 0.36;       // 陆壳仰冲侧（安第斯型）弧带大陆化（前弧归零，弧核 fd≈900）
    static final double ORO_FOREARC_BIAS = 0.15;   // 0052d：前弧压制（弧侧断层带短暂偏洋——沿海平原/前弧海的载体，隔开海沟与山弧）
    static final double ORO_TRENCH_BIAS = 0.15;    // 俯冲侧反偏置：抑制陆壳越过断层（海沟深度由 relief 海沟支承担，不靠地壳压深）

    // ===== 0067 边界类型：地壳状态（B）+ Wilson 阶段（A）+ 裂谷/残余海（C）=====
    // 旧模型：板块对类型 = 两侧"陆板/洋板"布尔（bestCont==secondCont）→ 陆-陆只有造山一条路，
    // 且布尔由各自叶子哈希决定 → 同一条边界两侧判定不一致（实测 pairKey 仅 25% 对称、38% 类型翻转）。
    // 新模型：类型改看**边界两侧的地壳状态**（断层层两个兄弟胞，在距断层面 PROBE_DIST 处取地壳值，
    // 两侧可一致计算）；陆-陆/过渡-过渡再按**沿走向的阶段噪声**分 造山/残余海/裂谷/已裂开。
    static final double PROBE_DIST = 600;          // 边界两侧地壳取样距离（格）
    static final double CONT_STATE_HI = -0.05;     // 地壳值 ≥ 此 = 陆壳
    static final double CONT_STATE_LO = -0.28;     // 地壳值 ≤ 此 = 洋壳；中间 = 过渡（陆缘）
    static final double STAGE_WL = 6000;           // Wilson 阶段沿走向波长（格）
    static final int STAGE_OCT = 2;
    static final double STAGE_COLLISION = -0.05;    // stage > 此：碰撞造山
    static final double STAGE_REMNANT = -0.30;     // (REMNANT, COLLISION]：残余海（地中海型）
    static final double STAGE_PASSIVE = -0.60;     // stage ≤ 此：已裂开（被动陆缘）；中间：裂谷（红海型）
    static final double STAGE_MARGIN = -0.10;     // 0068：混合边界的收缩/张开分界（负值偏俯冲）
    static final double PAYLOAD_JITTER = 0.15;     // 陆壳属性抖动幅度（场为主、板块只小幅扰动 = 粗层继承的软版本）
    static final double REMNANT_HALF = 900;        // 残余海半宽（格）
    static final double REMNANT_DEPTH = 30;        // 残余海床深于海平面（格）
    static final double RIFT_HALF = 700;           // 地堑半宽（格）
    static final double RIFT_DEPTH = 55;           // 地堑深度（格）
    static final double RIFT_FLOOR_UND = 22;       // 地堑底沿走向起伏（格）——起伏成串珠盆地=裂谷湖
    static final double RIFT_UND_WL = 2600;
    static final double POLARITY_MIN_DIFF = 0.12;  // 两侧地壳差 > 此 → 洋壳侧确定俯冲

    static final int KIND_COLLISION = 0, KIND_SUBDUCTION = 1, KIND_RIDGE = 2, KIND_TRANSFORM = 3,
        KIND_REMNANT = 4, KIND_RIFT = 5, KIND_PASSIVE = 6, KIND_ARC = 7;   // 0068：KIND_ARC = 洋-洋俯冲岛弧

    // ===== 0070 边界类型混合 =====
    // 根因：pairKind 是按"离我最近的断层"判定的**离散分类**，在两条断层距离相近处翻面；
    // 其下游四项（造山偏置/relief 包络/谷地刻蚀/盆地门）全部挂在 kind 上 → 同时跳变
    // （实测 (848..864, 2672)：8 格内 60.4→133.6，73 格墙）。修法不是把四项各自连续化
    // （四条错路见 0070），而是让 kind 本身可混合：次近断层也构造一份等价 hit，
    // 两套 kind 相关量按距离加权——d2≫d1 时退化为旧行为，d1≈d2 时两侧各半。
    static final double KIND_BLEND_BAND = 350;   // 混合带宽（格）：d2-d1 ≥ 此值 → 纯最近断层

    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    // 探针分解钩子（tools 诊断用；生产恒 false，无代价）
    static volatile boolean TRACE = false;
    static final double[] LAST = new double[4];   // 0=base, 1=relief, 2=und, 3=final
    static final double[] LASTB = new double[2];  // 0063g 探针：0=basinMix, 1=plain 门
    /** 0070 命中式内联追踪（HeightTrace）：生产恒 NaN，比较代价为零；命中才记录实现自己的中间量。 */
    static volatile double TRACE_X = Double.NaN, TRACE_Z = Double.NaN;
    static final java.util.List<String> TRACE_LOG = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    private MacroTerrain() {}

    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
    }

    /** 探针钩子（plate_stats.jsh）：有效地壳值（板块携带陆核 + 造山大陆化，与 height 阈值判定一致，D6）。 */
    public static double crustValue(double x, double z) {
        long seed = requireSeed();
        double wx = x + WARP_CRUST_AMP * noise(seed ^ 0xB28EFL, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);
        double wz = z + WARP_CRUST_AMP * noise(seed ^ 0xB39FA1L, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);
        double[] pw = warpPlateSmooth(seed, x, z);   // 0050b：与 height 同域（D6）
        PlateHit hit = plateAt(seed, pw[0], pw[1]);
        // 0070：与 height 同式——造山偏置按 kind 混合权重加权（D6；此前这里只算最近断层那套）
        double wB = kindBlendWeight(hit);
        PlateHit hit2 = altHit(seed, hit, wB);
        if (hit2 == null) {
            wB = 0.0;
        }
        return plateCrust(seed, hit, wx, wz)
            + (1.0 - wB) * orogenicCrustBias(seed, hit)
            + (hit2 == null ? 0.0 : wB * orogenicCrustBias(seed, hit2));   // 0053b：与 height 同式同向
    }

    /** 探针钩子：终端板块键。 */
    public static long plateKey(double x, double z) {
        long seed = requireSeed();
        double[] pw = warpPlateSmooth(seed, x, z);   // 0050b：与 height 同域（D6）
        return plateAt(seed, pw[0], pw[1]).key;
    }

    /** 探针钩子（0052 诊断）：板块对边界类型（-1 被动 / 0 碰撞 / 1 俯冲 / 2 洋中脊 / 3 走滑）。 */
    public static int plateKind(double x, double z) {
        long seed = requireSeed();
        double[] pw = warpPlateSmooth(seed, x, z);
        PlateHit hit = plateAt(seed, pw[0], pw[1]);
        return hit.passive ? -1 : pairKind(seed, hit);
    }

    /** 探针钩子（0053 诊断）：到最近断层的距离（格）。 */
    public static double faultDist(double x, double z) {
        long seed = requireSeed();
        double[] pw = warpPlateSmooth(seed, x, z);
        return plateAt(seed, pw[0], pw[1]).faultDist;
    }

    /** 探针钩子（0070 诊断）：[最近断层距离, 次近断层距离]（格）。 */
    public static double[] faultDists(double x, double z) {
        long seed = requireSeed();
        double[] pw = warpPlateSmooth(seed, x, z);
        PlateHit hit = plateAt(seed, pw[0], pw[1]);
        return new double[] {hit.faultDist, hit.fault2Dist};
    }

    /** 探针钩子（0053 诊断）：所在板块是否携带陆壳（payload）。 */
    public static boolean contPayload(double x, double z) {
        long seed = requireSeed();
        double[] pw = warpPlateSmooth(seed, x, z);
        return plateAt(seed, pw[0], pw[1]).bestCont;
    }

    /** 探针钩子（0053 诊断）：板块锚点与尺度 [centerX, centerZ, scale]。 */
    public static double[] plateAnchor(double x, double z) {
        long seed = requireSeed();
        double[] pw = warpPlateSmooth(seed, x, z);
        PlateHit h = plateAt(seed, pw[0], pw[1]);
        return new double[] {h.centerX, h.centerZ, h.scale};
    }

    /** 探针钩子（0052 诊断）：基面（relief/起伏叠加前，LAST[0]）。 */
    public static double baseValue(double x, double z) {
        boolean prev = TRACE;
        TRACE = true;
        double h = height(x, z);
        double base = LAST[0];
        TRACE = prev;
        return base;
    }

    /** 探针钩子（0053c 诊断）：分量 [base, relief, und, final]（同一次 height 的 TRACE 分解）。 */
    public static double[] lastComponents(double x, double z) {
        boolean prev = TRACE;
        TRACE = true;
        height(x, z);
        TRACE = prev;
        return new double[] {LAST[0], LAST[1], LAST[2], LAST[3]};
    }

    /** 探针钩子（0063g 诊断）：[basinMix, plain 门]（同一次 height 的 TRACE 分解）。 */
    public static double[] lastBasin(double x, double z) {
        boolean prev = TRACE;
        TRACE = true;
        height(x, z);
        TRACE = prev;
        return new double[] {LASTB[0], LASTB[1]};
    }

    private static long requireSeed() {
        long seed = BOUND_SEED.get();
        if (seed == Long.MIN_VALUE) {
            throw new IllegalStateException("MacroTerrain 种子未绑定"); // P5
        }
        return seed;
    }

    public static double height(double x, double z) {
        long seed = requireSeed();
        // 0050b：单一平滑板块域（D6）——撕裂域的 λ90 抖动会经 tw/polarityEase/shelfRamp
        // 在边界带内制造海平面附近的碎屑岛；边界锯齿由 FAULT_ROUGHNESS（0044）承担
        double[] pw = warpPlateSmooth(seed, x, z);
        double pwx = pw[0], pwz = pw[1];
        double cwx = x + WARP_CRUST_AMP * noise(seed ^ 0xB28EFL, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);
        double cwz = z + WARP_CRUST_AMP * noise(seed ^ 0xB39FA1L, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);

        PlateHit hit = plateAt(seed, pwx, pwz);
        // 0070：边界类型混合权重——次近断层与最近断层的距离差归一。
        //   d2 ≫ d1（板内深处）→ wB=0，完全退化到"只用最近断层"的旧行为；
        //   d1 ≈ d2（两条断层距离相近 = 类型交界）→ **两侧各半**（wA=wB=0.5）。
        // 注意：交界处"最近/次近"的**角色会互换**，所以权重必须在对交点取 0.5 才能连续
        //（0070 交接文档 4.2 写的 wB=1−(d2−d1)/BAND 在对交点给出 wB=1，即整块取次近kind——
        // 角色互换后同一点会跳到另一套 kind，仍是台阶；这里按文档正文"两侧各半"的意图取半权）。
        // 四个下游量（造山偏置 / relief 包络 / 谷地刻蚀 / 盆地门）全部改吃这两套 kind 的加权，
        // 于是交界处不再有"某一项整块消失"的台阶（0070 根因：离散分类，逐项连续化只是把台阶推走）。
        double wB = kindBlendWeight(hit);
        PlateHit hit2 = altHit(seed, hit, wB);
        if (hit2 == null) {
            wB = 0.0;
        }
        double wA = 1.0 - wB;
        // 0053b 修正：造山偏置方向。0052 语义 = 偏置**加**到地壳（正=大陆化）；0053 首写误作减号，
        // 缝合带核部 90% 落深渊值（D5 signcheck：陆壳仅 2.7%），山体靠 relief 在衰减带硬拔成碎块
        // （用户批评「缝合莫名抬升一块」）。阈值 −0.16 是围绕反号系统标定的，随本修复重标。
        double crust = plateCrust(seed, hit, cwx, cwz)
            + wA * orogenicCrustBias(seed, hit)
            + (hit2 == null ? 0.0 : wB * orogenicCrustBias(seed, hit2));

        // 主动/被动边缘：活动边界窄架（安第斯型）、被动板块对（大西洋型）宽架。
        // 0052c：地板 0.12→0.42——原极窄架（0.0144）叠山门控形成平行海岸刀切线；活动陆缘留窄但非墙的过渡
        // 0070：tw 也是 kind 派生量（被动=1.0 宽架），同样按 wA/wB 混合——否则类型交界处海岸突变
        double tw = hit.passive ? 1.0 : hit.tw;
        if (hit2 != null) {
            tw = wA * tw + wB * (hit2.passive ? 1.0 : hit2.tw);
        }
        double shelf = SHELF_WIDTH * (0.42 + 0.58 * smoothstep(SHELF_COLLAPSE_NEAR, SHELF_COLLAPSE_FAR, tw));
        double land01 = clamp01((crust - CRUST_THRESHOLD) / shelf * 0.5 + 0.5);
        if (crust < CRUST_THRESHOLD) {
            double l = land01;
            land01 = 4.0 * l * l * l;   // 0050 深海压平；0069：×4 让阈值处（l=0.5）连续——原 l³ 在阈值给 0.125、上方给 0.5，跳 0.375（≈43 格墙）
        }
        // 0046：大陆架空间过渡——边界附近大洋基面向大陆基面渐进（宽 ~T_WIDE），
        // 修「跨边界瞬间从 -42 跳 73」的断崖海岸；被活动边界塌缩（安第斯型例外）
        double shelfRamp = 1.0 - tw;   // 0=板内, 1=边界
        double baseMix = OCEAN_BASE + (CONT_BASE - OCEAN_BASE) * 0.22 * shelfRamp;  // 边界处基面抬到大洋与大陆之间的浅海
        double plateau = PLATEAU_AMP * noise(seed ^ 0xC7D8EL, cwx, cwz, PLATEAU_WL, 2);
        double contBase = CONT_BASE + plateau;
        double h = baseMix + (contBase - baseMix) * land01;
        double hBase = h;   // 0063g：基面（盆地平原门的 gateH 组成分；不可用 LAST[0]——那是 TRACE 专用槽，生产恒 false 会读到陈旧值）
        if (TRACE) LAST[0] = h;

        // 0047：relief 在同一平滑域上取边界距离；门控用 tm（山带全宽）不用 tn（窄带）
        // 0070：两套 kind 各算一份 relief（{山体, 平滑包络}），按 wA/wB 混合后统一叠加。
        // 被动/裂谷/走滑 kind 的 relief 恒 {0,0} → 混合天然给出连续过渡（不再用 !hit.passive 硬开关）。
        double reliefEnv = 0.0;   // 0063g：relief 平滑包络（幅度×剖面，无脊线/断股噪声——盆地平原门控用）
        {
            double scaleFA = Math.pow(hit.scale / RELIEF_SCALE_REF, RELIEF_SCALE_EXP);
            double[] relA = relief(seed, hit, scaleFA, pwx, pwz, h);
            double dh = wA * relA[0];
            double env = wA * relA[1];
            if (hit2 != null) {
                double scaleFB = Math.pow(hit2.scale / RELIEF_SCALE_REF, RELIEF_SCALE_EXP);
                double[] relB = relief(seed, hit2, scaleFB, pwx, pwz, h);
                dh += wB * relB[0];
                env += wB * relB[1];
            }
            h += dh;
            reliefEnv = env;
            if (TRACE) LAST[1] = h - LAST[0];
        }

        // 0063g：板内倾斜盆地面——整盆单向坡度。门=低陆面（plateau 低地）×陆壳；
        // 高地（山地 relief/盾地 plateau 高地）不混合。方向/幅度按板块键哈希：板内
        // 恒定（跨查询点无缝），跨板边界随 land01 门自然衰减（无刀切跳变，D1 无环）。
        double basinMix = 0.0, basinPlain = 0.0;
        if (hit.bestCont) {
            double scaleGate = smoothstep(BASIN_SCALE_MIN, BASIN_SCALE_MAX, hit.scale);
            if (scaleGate > 0.0) {
                double theta = 2.0 * Math.PI * hash01(seed, hit.key, 7801);
                double amp = lerp(BASIN_TILT_MIN, BASIN_TILT_MAX, hash01(seed, hit.key, 7800));
                double trough = lerp(BASIN_TROUGH_MIN, BASIN_TROUGH_MAX, hash01(seed, hit.key, 7802));
                double ct = Math.cos(theta), st = Math.sin(theta);
                double du = (pwx - hit.centerX) * ct + (pwz - hit.centerZ) * st;   // 沿轴坐标
                double dv = -(pwx - hit.centerX) * st + (pwz - hit.centerZ) * ct;  // 垂轴坐标
                double adv = Math.abs(dv);
                double s = Math.max(-0.3, Math.min(1.3, du / (BASIN_HALF_FRAC * hit.scale)));
                double vc = Math.min(1.0, adv / (BASIN_TROUGH_HALF * hit.scale));
                // 平原门（低陆面=plateau 低地）∪ 轴廊（干流走廊以沉积充填切穿盾地拱——
                // 治轴上坝湖链：槽轴穿 plateau 高地时被坝成湖串，廊内地板接管）。
                // 0063g 关键：门控看 relief 平滑包络而非 h——山脊纹理（λ230 ridged）曾让
                // 门在相邻 512 格间 0↔1 翻转，地板/山地斑驳交错成 ±80 新噪声源（D5 断面实证）
                double gateH = hBase + reliefEnv;
                // 0063g 陆架门：平原=板内相——land01 平滑阶跃（沉积平原不到海岸，陆架剖面
                // 0046/0052 不被地板抬出水；全陆面线性门曾把陆地占比推出 49.7%>带 45）
                double inland = smoothstep(0.55, 0.82, land01);
                double plain = inland * (1.0 - smoothstep(BASIN_GATE_LO, BASIN_GATE_HI, gateH)) * scaleGate;
                double corridor = inland
                    * (1.0 - smoothstep(BASIN_CORR_IN * hit.scale, BASIN_CORR_OUT * hit.scale, adv))
                    * (1.0 - smoothstep(140.0, 220.0, gateH)) * scaleGate;
                plain = Math.max(plain, corridor);
                basinPlain = plain;
                if (TRACE) { LASTB[0] = 0; LASTB[1] = plain; }
                if (plain > 0.0) {
                    double floorH = BASIN_FLOOR_MIN + amp * 0.5 * (1.0 + s) + trough * vc
                        + BASIN_AXIS_UND * (1.0 - 0.5 * vc)
                        * noise(seed ^ 0x5B24AL, du, 0.0, BASIN_AXIS_WL_FRAC * hit.scale, 2);   // 0063h 沿轴起伏
                    // 0069：**盆地面只能是地板**——原允许 floorH(66~166) 高于地形(~90)，
                    // 门控边缘 10~20 格内就从地面跳到盆地板（(2736,3984) 实测 5.3 格/格）。
                    floorH = Math.min(floorH, h);
                    basinMix = BASIN_FLAT * plain;
                    h = lerp(h, floorH, basinMix);
                    if (TRACE) LASTB[0] = basinMix;
                }
            }
        }
        // 0063e：造山带谷地网络——独立层，从地形面往下挖（谷吸引汇流，不阻断河道）
        // 0070：门控改用**混合后的 reliefEnv** 连续化（原来的 kind==0||kind==1 是第二处离散开关注入
        // 的台阶：交界一侧整块 −60 格、另一侧 0）；谷剖面也按 wA/wB 混合（山/弧交替处连续）。
        // 被动/裂谷/走滑 kind 的 reliefEnv=0 → 门自动关闭，不需要再写 !hit.passive。
        double vProfile = valleyProfile(seed, hit);
        if (hit2 != null) {
            vProfile = wA * vProfile + wB * valleyProfile(seed, hit2);
        }
        double valleyW = smoothstep(0.5, 8.0, reliefEnv);
        if (vProfile > 0.0 && valleyW > 0.0) {
            double valley = ridgedNoiseAniso(seed ^ 0x5B21DL,
                hit.faultDist, hit.alongAxis, VALLEY_WL_ACROSS, VALLEY_WL_ALONG, 3);
            // 0063g：盆地板覆盖处谷地按平原度衰减（平原的汇流结构改由轴槽承担；
            // 谷地层保留在山带/盾地——λ500 ridged 在平原=对 D8 的主噪声源，D5 分解实证）
            double after = h - VALLEY_AMP * valley * vProfile * valleyW * (1.0 - 0.90 * basinPlain);
            if (after > SEA_LEVEL - 5) h = after;   // 0063f：谷地不挖穿海平面（治河进海）
        }
        // 0063：板内丘陵垄岗——512 格尺度的脊谷交替（给 D8 提供树状汇流种子）；
        // 0063g：盆地内压到 BASIN_RESIDUAL（沉积盖层平滑——平原上坡度信号让位给倾斜面）
        double basinKeep = 1.0 - (1.0 - BASIN_RESIDUAL) * basinMix;
        h += HILLS_AMP * basinKeep * noise(seed ^ 0x5B23FL, cwx, cwz, HILLS_WL, HILLS_OCT);
        // 0050c：起伏幅度单一公式——海平面死区 V 形包络（两侧对称：amp ≤ CAP×|h−63|）：
        // 海平面处严格 0（浪蚀平原，贴海平原不被切成陆地纸屑/潟湖纸屑），
        // 陆侧渐升到完整丘陵（W4 侵蚀前的 W1 近似，登记 D9）
        double tUnd = (h - SEA_LEVEL) / UNDULATION_COAST_BAND;
        double undAmp = UNDULATION_CONT * 0.5 * (1.0 + Math.tanh(tUnd));
        undAmp = Math.min(undAmp, UNDULATION_SEA_CAP * Math.abs(h - SEA_LEVEL)) * basinKeep;
        h += noise(seed ^ 0xD41CCL, cwx, cwz, UNDULATION_WAVELENGTH, UNDULATION_OCTAVES) * undAmp;
        // 0067 Wilson 阶段地貌：裂谷=地堑（底沿走向起伏 → 串珠盆地 → 交给水文成湖）；
        // 残余海=沿边界压到海平面以下的窄海（地中海型）。都放在起伏之后刻蚀，交给灌水/湖网。
        if (!hit.passive) {
            int wk = pairKind(seed, hit);
            if (wk == KIND_RIFT) {
                double band = 1.0 - smoothstep(0.0, RIFT_HALF, hit.faultDist);
                if (band > 0.0) {
                    double und = RIFT_FLOOR_UND * noise(seed ^ 0x7A31L, hit.alongAxis, 0.0, RIFT_UND_WL, 2);
                    h -= (RIFT_DEPTH + und) * band;
                }
            } else if (wk == KIND_REMNANT) {
                double band = 1.0 - smoothstep(0.0, REMNANT_HALF, hit.faultDist);
                if (band > 0.0) {
                    h = lerp(h, Math.min(h, SEA_LEVEL - REMNANT_DEPTH), band);
                }
            }
        }
        // 0071：撤掉 0050c 的 ±1.5 贴面吸附。它是**硬吸附**：|h−63|<1.5 的整条带被压到
        //   64.5 或 61.5，带边缘因此出现**恒定 3 格的墙**（实测海岸逐格坡度 79.9% 落在 3-5 桶、
        //   0.8-1.0 桶 0 个样本——真实坡面被墙完全掩盖）。0050 已登记该项"W4 侵蚀到位后可撤"。
        //   去抖需求改由 W4 侵蚀层承担（见 docs/decisions/0071-coast-slope.md）。
        if (TRACE) { LAST[2] = h - LAST[0] - LAST[1]; LAST[3] = h; }
        if (x == TRACE_X && z == TRACE_Z) {   // 0070 内联追踪：记录实现自己算出的中间量（不重算）
            TRACE_LOG.add(String.format(java.util.Locale.ROOT,
                "wB=%.3f crust=%.4f land01=%.3f hBase=%.2f reliefEnv=%.2f basinMix=%.3f h=%.2f",
                wB, crust, land01, hBase, reliefEnv, basinMix, h));
        }
        return Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, h));  // 0066: clamp 到世界可承载带 [-56, 300]
    }

    // ===== 地壳场（0053：板块携带）=====

    /** 0053：板块携带的地壳场。陆板 = 陆核（位点锚定、大 R 覆盖整板）× 断层减薄（大陆向
     *  活动边界减薄——海岸退到板内，被动陆缘；安第斯弧带由 0052 +0.36 弧偏置重新造陆，
     *  缝合带 +0.55 压过减薄——三者经同一 crust 标量组合）；洋板 = 深洋基值（结构上无陆）。
     *  距离取在 WARP_CRUST 扭曲域 → 海岸继承分形摆动（D6：纹理域与旧慢场一致）。 */
    private static double plateCrust(long seed, PlateHit p, double cwx, double cwz) {
        double tex = CRUST_TEX_AMP * noise(seed ^ 0xC3A5L, cwx, cwz, CRUST_TEX_WL, CRUST_TEX_OCT);
        if (!p.bestCont) {
            return OCEAN_CORE + tex;
        }
        double r = p.scale * lerp(BLOB_R_MIN, BLOB_R_MAX, hash01(seed, p.key, 7912));
        r = Math.max(r, BLOB_R_FLOOR + 0.5 * p.scale);   // 位点漂移是 ~4-5k 的绝对量（首层 0.32×12800 主导）——中板需绝对地板兜底
        double d = Math.hypot(cwx - p.centerX, cwz - p.centerZ) / r;
        double thin = smoothstep(0.0, Math.min(0.25 * p.scale, 1600.0), p.faultDist);  // 断层减薄带
        double core = (1.0 - smoothstep(BLOB_EDGE_IN, BLOB_EDGE_OUT, d)) * thin;
        return lerp(OCEAN_CORE, CONT_CORE, core) + tex;
    }

    // ===== 板块镶嵌 =====

    /** 0070：一条断层在查询点处的完整几何——用于给"次近断层"重建一份等价 hit。
     *  只含与查询点无关的构造量（父胞几何/法向/本侧位/本层沿轴坐标）；pair 信息由
     *  {@link #fillPair} 重算（blobCrustNoThin 是纯函数，不需要重跑 plateAt）。 */
    private static final class FaultGeom {
        int level = -1;      // -1 = 根层 Voronoi 对；≥0 = 递归层号
        long parent;         // 断层层父 id（根层未用）
        double cell;         // 父胞尺度
        double px, pz;       // 断层线过点（父胞中心；根层未用）
        double nx, nz;       // 单位法向
        int bit;             // 本侧在法向正侧=1
        double alongAxis;    // 该断层坐标系下的沿轴坐标（查询点处）
        double dist;         // 到该断层面的距离（格）
        // 根层专用：Voronoi 两站点（重建根层 pair 用）
        long rootBestId, rootSecondId;
        double rootBestX, rootBestZ, rootSecondX, rootSecondZ;
    }

    private static final class PlateHit {
        double tn, tm, tw;    // 窄/中/宽带归一化边界接近度（0=边界）
        double scale;         // 板块势力直径（构造幅度尺度）
        long pairKey;         // 0067：板块对身份（断层层父 id+层号；两侧共享 → 对称）
        boolean bestCont;     // 本叶子的陆壳 payload（落块/地壳用；不再参与边界类型）
        boolean passive;      // 0067：Wilson 阶段"已裂开"（被动陆缘：无构造地形、宽陆架）
        long key;             // 终端板块键（探针）
        double faultDist;     // 到最近断层的距离（0049 应力穿透用）
        double alongAxis;     // 断层坐标系沿轴坐标（0050：山系脊线平行断层；0067：Wilson 阶段相位）
        double centerX, centerZ;  // 0053：陆核锚点（递归位点；同板块收敛一致）
        // 0067：断层层几何 + 两侧地壳状态
        double contA, contB;  // 边界两侧（本侧/对侧）地壳值，取自距断层面 PROBE_DIST 处
        int faultBit;         // 本侧在断层法向正侧=1（两侧互补 → 极性恰好一侧）

        double faultPointX, faultPointZ;   // 断层上的取样原点（Wilson 阶段场的全局坐标）
        // 0070：次近断层（kind 混合用）
        double fault2Dist = Double.MAX_VALUE;   // 次近断层距离（无次近 = MAX_VALUE → 混合权重 0）
        FaultGeom fault2Geom;                   // 次近断层几何（构造等价 hit；无 = null）
    }

    /** 0050b：唯一板块域扭曲（平滑长波；撕裂域已随其 λ90 碎屑源一并退役，D6）。 */
    private static double[] warpPlateSmooth(long seed, double x, double z) {
        double wx = x + ARC_AMP * noise(seed ^ 0xA0FA1L, x, z, ARC_WL, ARC_OCT)
            + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
        double wz = z + ARC_AMP * noise(seed ^ 0xA1EB2L, x, z, ARC_WL, ARC_OCT)
            + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
        return new double[] {wx, wz};
    }

    /** 活动带场（0036/0037）：零等值线 |n|≈0 为蜿蜒构造带，act=1 带内 → 0 带外。 */
    private static double beltActivity(long seed, double x, double z) {
        double n = noise(seed ^ 0xADCF1L, x, z, ACTIVITY_WAVELENGTH, ACTIVITY_OCTAVES);
        return 1.0 - Math.min(1.0, Math.abs(n) / BELT_HALF_WIDTH);
    }

    /** 0070：根层候选边界几何——最近站点与"另一站点"之间的 Voronoi 中垂线。
     *  dist 沿用既有近似式 (dOther − dBest)/2（根边界距离代理）；沿轴坐标=该中垂线的切向。 */
    private static FaultGeom rootGeom(long bestId, long otherId,
                                      double bx, double bz, double ox, double oz,
                                      double dist, double x, double z) {
        FaultGeom g = new FaultGeom();
        g.level = -1;
        g.cell = ROOT_LATTICE;
        g.rootBestId = bestId;
        g.rootSecondId = otherId;
        g.rootBestX = bx; g.rootBestZ = bz;
        g.rootSecondX = ox; g.rootSecondZ = oz;
        g.px = (bx + ox) * 0.5; g.pz = (bz + oz) * 0.5;
        g.dist = dist;
        double dx = ox - bx, dz = oz - bz;
        double l = Math.sqrt(dx * dx + dz * dz);
        if (l > 1e-9) {
            g.alongAxis = (x - g.px) * -dz / l + (z - g.pz) * dx / l;
        }
        return g;
    }

    private static PlateHit plateAt(long seed, double x, double z) {
        // 根层：粗抖动等权 Voronoi（边界=任意角度直线，非轴对齐）
        // 0070：同时维护第三近站点——根层有两条"候选边界"（最近站点与第二/第三近站点之间的
        // Voronoi 边）。极点实测：类型翻转就发生在"第二近站点被第三近站点顶掉"处（两条候选边
        // 距离相等，(848..864,2672) 的 73 格墙即此），只记最近一条根本看不到交界。
        double bestDist = Double.MAX_VALUE, secondDist = Double.MAX_VALUE, thirdDist = Double.MAX_VALUE;
        double bestX = 0, bestZ = 0, secondX = 0, secondZ = 0, thirdX = 0, thirdZ = 0;
        long bestRoot = 0, secondRoot = 0, thirdRoot = 0;
        long cx = (long) Math.floor(x / ROOT_LATTICE);
        long cz = (long) Math.floor(z / ROOT_LATTICE);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long gx = cx + dx, gz = cz + dz;
                double jx = (hash01(seed, pack(0, gx), pack(7, gz)) - 0.5) * ROOT_JITTER_FRAC * ROOT_LATTICE;
                double jz = (hash01(seed, pack(13, gx), pack(19, gz)) - 0.5) * ROOT_JITTER_FRAC * ROOT_LATTICE;
                double sx = (gx + 0.5) * ROOT_LATTICE + jx;
                double sz = (gz + 0.5) * ROOT_LATTICE + jz;
                double ddx = x - sx, ddz = z - sz;
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                if (d < bestDist) {
                    thirdDist = secondDist; thirdRoot = secondRoot; thirdX = secondX; thirdZ = secondZ;
                    secondDist = bestDist; secondRoot = bestRoot; secondX = bestX; secondZ = bestZ;
                    bestDist = d; bestX = sx; bestZ = sz; bestRoot = mix(pack(200, gx), pack(240, gz));
                } else if (d < secondDist) {
                    thirdDist = secondDist; thirdRoot = secondRoot; thirdX = secondX; thirdZ = secondZ;
                    secondDist = d; secondRoot = mix(pack(200, gx), pack(240, gz)); secondX = sx; secondZ = sz;
                } else if (d < thirdDist) {
                    thirdDist = d; thirdRoot = mix(pack(200, gx), pack(240, gz)); thirdX = sx; thirdZ = sz;
                }
            }
        }
        // 递归断层分裂（0037）：每层一条哈希角度/位置的直线断层把胞元劈两半；
        // 分裂概率随深度衰减 × 活动带加成；叶子=板块。分形尺寸谱+扰动直线边界。
        long id = bestRoot;
        double px = bestX, pz = bestZ, cell = ROOT_LATTICE;
        // 0070：最近/次近断层的几何记录（根层 = Voronoi 对：最近站点×第二近/第三近站点）。
        // 断层几何只由"路径 + 查询点"决定 → 次近断层无需重跑 plateAt，直接留档即可。
        FaultGeom nearest = rootGeom(bestRoot, secondRoot, bestX, bestZ, secondX, secondZ,
            (secondDist - bestDist) * 0.5, x, z);          // 根边界（Voronoi 边）距离近似
        FaultGeom second = rootGeom(bestRoot, thirdRoot, bestX, bestZ, thirdX, thirdZ,
            (thirdDist - bestDist) * 0.5, x, z);           // 根层第二条候选边（0070）
        if (second.dist < nearest.dist) {                  // 恒 d1 ≤ d2（近似式下应恒成立，钳一下）
            FaultGeom t = nearest; nearest = second; second = t;
        }
        double faultDist = nearest.dist;
        double fault2Dist = second.dist;
        boolean nearFault = false;                          // 上一层的断层邻近标记（变形带碎屑化）
        double parentAng = Double.NaN;                      // 父断层角（0044 角度多样性）
        for (int d = 0; d < SPLIT_MAX_DEPTH; d++) {
            double p = Math.min(0.97, SPLIT_BASE_P[d] * (1.0 + SPLIT_BELT_GAIN * beltActivity(seed, px, pz)));
            if (nearFault && d >= 2) {                 // 仅深层碎屑化：巨板主体保住，边缘扇贝化
                p = Math.min(0.97, p * SPLIT_NEARFAULT_BOOST);
            }
            if (hash01(seed, id, 3001) >= p) {
                break;                                      // 不再分裂：叶子=板块
            }
            double ang = Math.PI * hash01(seed, id, 3002);  // 断层法向角
            // 角度多样性：与父角太近时降低分裂概率（防连续同向切薄片）
            if (!Double.isNaN(parentAng)) {
                double dAng = Math.abs(ang - parentAng);
                dAng = Math.min(dAng, Math.PI - dAng);  // 归一到 [0, π/2]
                if (dAng < MIN_ANGLE_DIFF) {
                    p *= 0.3;  // 大幅降低同向分裂概率
                }
            }
            parentAng = ang;
            double nx2 = Math.cos(ang), nz2 = Math.sin(ang);
            // 0050b：粗糙度单倍频 + λ400 下限——多倍频下深层小胞元的最短波长(λ25)曾让断层线
            // 以碎屑尺度扭动，海沟/前渊窄带沿海岸把陆地切成纸屑
            double side = (x - px) * nx2 + (z - pz) * nz2
                + FAULT_ROUGHNESS * cell * noise(seed ^ id ^ 0xF5A3BL, x, z, Math.max(cell * 0.25, 400.0), 1);
            if (Math.abs(side) < faultDist) {               // 最近断层=本层（对侧=兄弟子树）
                double ad = Math.abs(side);
                // 0070：原最近断层降为次近（插入式维护，两者恒 d1 ≤ d2）
                second = nearest;
                fault2Dist = faultDist;
                nearest = new FaultGeom();
                nearest.level = d; nearest.parent = id; nearest.cell = cell;
                nearest.px = px; nearest.pz = pz;
                nearest.nx = nx2; nearest.nz = nz2;
                nearest.bit = side >= 0 ? 1 : 0;
                nearest.alongAxis = (x - px) * -nz2 + (z - pz) * nx2;  // 0050：断层坐标系沿轴（脊线走向）
                nearest.dist = ad;
                faultDist = ad;
            } else if (Math.abs(side) < fault2Dist) {       // 0070：次近断层（kind 混合的备选）
                double ad = Math.abs(side);
                second = new FaultGeom();
                second.level = d; second.parent = id; second.cell = cell;
                second.px = px; second.pz = pz;
                second.nx = nx2; second.nz = nz2;
                second.bit = side >= 0 ? 1 : 0;
                second.alongAxis = (x - px) * -nz2 + (z - pz) * nx2;
                second.dist = ad;
                fault2Dist = ad;
            }
            nearFault = Math.abs(side) < 0.12 * cell;        // 子代贴近断层 → 深裂成碎屑
            int bit = side >= 0 ? 1 : 0;
            id = id * 2 + bit;
            px += nx2 * CHILD_OFFSET_FRAC * cell * (bit == 1 ? 1 : -1);
            pz += nz2 * CHILD_OFFSET_FRAC * cell * (bit == 1 ? 1 : -1);
            cell *= 0.5;
        }

        // 0053：陆核锚点=递归位点（同板块收敛一致、~80% 落板内但贴断层角）。路径半空间的
        // 投影定心已两试皆败（根尺度 25600 的推/夹权重远超实际半板宽，板内率 80%→6%/21%）。
        // 定案：贴角偏移由大 R 吸收（陆核覆盖整板），海岸位置改由断层减薄（plateCrust 内
        // core×smoothstep(faultDist)）+ 0052 造山偏置共同裁决，不依赖锚点居中。
        PlateHit hit = new PlateHit();
        hit.faultDist = nearest.dist;
        hit.alongAxis = nearest.alongAxis;
        hit.tn = Math.min(1.0, hit.faultDist / T_NARROW);   // 到断层面的真实距离
        hit.tm = Math.min(1.0, hit.faultDist / T_MID);
        hit.tw = Math.min(1.0, hit.faultDist / T_WIDE);
        hit.scale = cell;                                   // 叶子尺度（板块尺寸）
        hit.centerX = px; hit.centerZ = pz;                 // 0053：陆核锚点=递归位点
        hit.key = id;
        // 0053：陆壳货物 payload——概率取自板块**根站点坐标**的 λ12000 概率场（组织场经板块兑现）。
        // 一致性：概率场必须按板块属性而非查询点位置采样——域扭曲会让同板块的点跨根格点边界
        // （实测 cz 翻转→p 跳变→payload 板内翻转）。根站点 bestX/bestZ 是板块恒同坐标：
        // 深分裂兄弟共享本站点；根边界对侧=secondX/secondZ（对侧板内自算亦得同站点）。
        double smallGate = smoothstep(CONT_MIN_SCALE, CONT_MAX_SCALE, cell);  // 碎板多为洋壳残片
        hit.bestCont = plateCont(seed, id, smallGate);   // 0068：场采样点=板块中心（根站点间距 25600 会把 λ6000 场混叠成随机块）

        fillPair(seed, hit, nearest);
        // 0070：次近断层留档（等价 hit 在 height() 里按需构造——混合带宽外零开销）
        hit.fault2Dist = fault2Dist;
        hit.fault2Geom = second;
        return hit;
    }

    /** 0067 ①②③：给一条断层几何填「板块对身份 + 两侧地壳状态 + 被动判定」。
     *  只用两侧共享的量（断层层父 id+层号 / 根层两个根 id 的规范序）→ 同一条边界两侧算出的值相同。
     *  0070 抽出成方法：次近断层可以用同一段代码重建等价 hit（blobCrustNoThin 是纯函数）。 */
    private static void fillPair(long seed, PlateHit p, FaultGeom g) {
        long sibPlus, sibMinus;
        double plusCx, plusCz, minusCx, minusCz, sibScale;
        double fcx, fcz, fnx, fnz;
        int faultBit;
        if (g.level >= 0) {
            p.pairKey = mix(mix(seed, g.parent), 0x6067L + g.level);
            sibScale = g.cell * 0.5;                                 // 子胞尺度
            double off = CHILD_OFFSET_FRAC * g.cell;                 // 子胞中心相对父胞中心（与递归同式）
            sibPlus = g.parent * 2 + 1;
            sibMinus = g.parent * 2;
            plusCx = g.px + g.nx * off; plusCz = g.pz + g.nz * off;
            minusCx = g.px - g.nx * off; minusCz = g.pz - g.nz * off;
            fcx = g.px; fcz = g.pz; fnx = g.nx; fnz = g.nz;
            faultBit = g.bit;
        } else {
            // 根层（Voronoi 中垂线）：按根 id 规范序定正负侧，两侧算出的法向/位一致
            long lo = Math.min(g.rootBestId, g.rootSecondId), hi = Math.max(g.rootBestId, g.rootSecondId);
            boolean bestIsHi = g.rootBestId == hi;
            double ddx = g.rootSecondX - g.rootBestX, ddz = g.rootSecondZ - g.rootBestZ;
            if (!bestIsHi) { ddx = -ddx; ddz = -ddz; }
            double dl = Math.sqrt(ddx * ddx + ddz * ddz);
            fnx = dl > 1e-9 ? ddx / dl : 1.0;
            fnz = dl > 1e-9 ? ddz / dl : 0.0;
            fcx = (g.rootBestX + g.rootSecondX) * 0.5; fcz = (g.rootBestZ + g.rootSecondZ) * 0.5;
            p.pairKey = mix(mix(seed, lo), hi);
            faultBit = bestIsHi ? 1 : 0;
            sibScale = ROOT_LATTICE;
            sibPlus = hi; sibMinus = lo;
            plusCx = bestIsHi ? g.rootBestX : g.rootSecondX; plusCz = bestIsHi ? g.rootBestZ : g.rootSecondZ;
            minusCx = bestIsHi ? g.rootSecondX : g.rootBestX; minusCz = bestIsHi ? g.rootSecondZ : g.rootBestZ;
        }
        // 0067 ②：边界两侧的地壳状态——兄弟胞站点外 PROBE_DIST 处的地壳值（不含断层减薄；
        // 两侧用同一对兄弟胞与同一对取样点 → 判定对称）。落块/陆核仍用叶子自己的 bestCont。
        // 0068：Wilson 阶段的取样点 = **父胞中心**（断层线过父胞中心，两侧共享 → 逐位一致）。
        // 逐点取样时两侧查询点差几十格就会在阈值上翻转（实测不一致率 25.3% → 10.7% → 现在只剩三叉点）。
        // 地壳判据同理取**兄弟胞中心**（两侧逐位一致）；段内不随走向变化，段长 6400-25600 已大于 λ6000。
        p.faultPointX = fcx; p.faultPointZ = fcz;
        double contPlus = blobCrustNoThin(seed, sibPlus, plusCx, plusCz, sibScale, plusCx, plusCz);
        double contMinus = blobCrustNoThin(seed, sibMinus, minusCx, minusCz, sibScale, minusCx, minusCz);
        p.faultBit = faultBit;
        p.contA = faultBit == 1 ? contPlus : contMinus;
        p.contB = faultBit == 1 ? contMinus : contPlus;

        // 0067 ③：被动边缘 = Wilson 阶段"已裂开"，不再是随机掷骰（PASSIVE_PAIR_CHANCE 退役）
        p.passive = pairKind(seed, p) == KIND_PASSIVE;
    }

    /** 0070：把"次近断层"构造成一份等价 hit——kind 相关量（造山偏置/relief/谷地剖面）用它
     *  与最近断层的那套按距离加权混合。构造幅度尺度/陆壳 payload/锚点仍取本叶板块（同板同源）；
     * 只有 pair 身份与断层距离换成次近断层的（够 pairKind / orogenicCrustBias / relief 使用）。 */
    /** 0070：kind 混合权重——次近断层相对最近断层的"可比程度"。
     *  d2-d1 ≥ KIND_BLEND_BAND → 0（纯最近断层，旧行为）；d1≈d2 → 0.5（两侧各半，对交点连续）。
     *  取半权的依据：交界处"最近/次近"角色互换，只有 0.5/0.5 的对称权重才能让同一位置的
     *  两套 kind 加权和与标注无关（wB=1−(d2−d1)/BAND 会整块取次近 kind，互换后反而跳变）。 */
    private static double kindBlendWeight(PlateHit p) {
        return 0.5 * (1.0 - smoothstep(0.0, KIND_BLEND_BAND, p.fault2Dist - p.faultDist));
    }

    private static PlateHit altHit(long seed, PlateHit p, double wB) {
        if (wB <= 0.0 || p.fault2Geom == null) {
            return null;
        }
        FaultGeom g = p.fault2Geom;
        PlateHit q = new PlateHit();
        q.faultDist = g.dist;
        q.alongAxis = g.alongAxis;
        q.tn = Math.min(1.0, g.dist / T_NARROW);
        q.tm = Math.min(1.0, g.dist / T_MID);
        q.tw = Math.min(1.0, g.dist / T_WIDE);
        q.scale = p.scale;           // 同一叶板块的构造幅度尺度
        q.key = p.key;
        q.bestCont = p.bestCont;
        q.centerX = p.centerX; q.centerZ = p.centerZ;
        fillPair(seed, q, g);
        return q;
    }

    /** 0068：**落块/陆核**的陆壳属性——逐板哈希（均匀、低方差，陆地占比稳定）。 */
    private static boolean plateCont(long seed, long plateId, double smallGate) {
        return hash01(seed, plateId, 7900) < CONT_PLATE_PROB * smallGate;
    }

    /** 0068：**边界类型**用的地壳状态——空间场（λ6000）+ 小抖动：沿边界连贯，只在省份边缘两侧不同。
     *  与落块属性分两路：落块要稳定占比，边界要连贯性（二者冲突，分开各自最优）。 */
    private static boolean fieldCont(long seed, long plateId, double x, double z, double smallGate) {
        double f = 0.5 + 0.5 * noise(seed ^ 0xD5E8FL, x, z, REGIME_WAVELENGTH, REGIME_OCTAVES);
        double score = f + PAYLOAD_JITTER * (hash01(seed, plateId, 7900) - 0.5);
        return score * smallGate > CONT_THRESHOLD;
    }

    private static long pack(int level, long cell) {
        return ((long) level << 40) ^ (cell * 0x9E3779B97F4A7C15L);
    }

    // ===== 边界动力学（按板块对定型，整段稳定，0031）=====

    /** 0067：某板块（站点/尺度）在查询点处的地壳值——**不含断层减薄**（减薄会让断层面恒为洋壳）。
     *  用于判定"边界这一侧是陆壳/过渡/洋壳"；两侧用同一对兄弟胞与同一对取样点，结果可一致复现。 */
    private static double blobCrustNoThin(long seed, long plateId,
                                          double centerX, double centerZ, double scale,
                                          double qx, double qz) {
        double gate = smoothstep(CONT_MIN_SCALE, CONT_MAX_SCALE, scale);
        // 0068：场在**查询点**采样（不是板块中心）——两侧各自反映自己那一侧 600 格处的地壳，
        // 只有省份边界落在两点之间时两侧才不同 → 混合率随省份边缘长度，而不是随板块中心间距混叠。
        if (!fieldCont(seed, plateId, qx, qz, gate)) {
            return OCEAN_CORE;   // 洋板/碎板：结构上无陆
        }
        double r = scale * lerp(BLOB_R_MIN, BLOB_R_MAX, hash01(seed, plateId, 7912));
        r = Math.max(r, BLOB_R_FLOOR + 0.5 * scale);
        double d = Math.hypot(qx - centerX, qz - centerZ) / r;
        double core = 1.0 - smoothstep(BLOB_EDGE_IN, BLOB_EDGE_OUT, d);
        return lerp(OCEAN_CORE, CONT_CORE, core);
    }

    /** 0067：地壳状态分档（0=洋壳 1=过渡陆缘 2=陆壳）。 */
    private static int crustClass(double c) {
        if (c >= CONT_STATE_HI) return 2;
        if (c <= CONT_STATE_LO) return 0;
        return 1;
    }

    /** 0067：Wilson 阶段场——沿边界走向的**全局**坐标（断层点），λ6000。
     *  用局部 alongAxis 会退化：各断层的局部原点不同，噪声几乎恒为 noise(0)（实测碰撞占 52%、被动恒 0）。 */
    private static double stageNoise(long seed, PlateHit p) {
        return noise(seed ^ 0x7A11L, p.faultPointX, p.faultPointZ, STAGE_WL, STAGE_OCT);
    }

    /** 0067：板块对边界类型（relief 与造山带大陆化共用判定，D6 单一真相）。
     *  判据换成**边界两侧的地壳状态**（不再用板块布尔），并给陆-陆加 Wilson 阶段。 */
    private static int pairKind(long seed, PlateHit p) {
        if (hash01(seed, p.pairKey, 7000) < TRANSFORM_CHANCE) return KIND_TRANSFORM;
        int ca = crustClass(p.contA), cb = crustClass(p.contB);
        double st = stageNoise(seed, p);   // 0068：统一收敛轴——正=收缩（汇聚），负=张开（扩张）
        if (ca == 2 && cb == 2) {          // 陆-陆：碰撞 / 残余海 / 裂谷 / 已裂开
            if (st > STAGE_COLLISION) return KIND_COLLISION;
            if (st > STAGE_REMNANT) return KIND_REMNANT;
            if (st > STAGE_PASSIVE) return KIND_RIFT;
            return KIND_PASSIVE;
        }
        if (ca == 0 && cb == 0) {          // 洋-洋：收缩=洋内俯冲岛弧，张开=洋中脊
            return st > 0.0 ? KIND_ARC : KIND_RIDGE;
        }
        // 混合（陆-洋 / 陆-过渡 / 过渡-洋 / 过渡-过渡）：收缩=活动陆缘俯冲，张开=被动陆缘（大西洋型）
        return st > STAGE_MARGIN ? KIND_SUBDUCTION : KIND_PASSIVE;
    }

    /** 0067：陆-陆的 Wilson 阶段分档（造山 / 残余海 / 裂谷 / 已裂开）。 */
    private static int contContKind(long seed, PlateHit p) {
        double st = stageNoise(seed, p);
        if (st > STAGE_COLLISION) return KIND_COLLISION;
        if (st > STAGE_REMNANT) return KIND_REMNANT;
        if (st > STAGE_PASSIVE) return KIND_RIFT;
        return KIND_PASSIVE;
    }

    /** 0067：俯冲极性——地壳差显著时洋壳侧俯冲（确定、两侧互补）；否则按对称哈希选一侧。
     *  `faultBit` 在断层法向两侧互补，所以 `myBit == chosenBit` 保证恰好一侧俯冲。 */
    private static boolean subducts(long seed, PlateHit p) {
        if (p.contA - p.contB > POLARITY_MIN_DIFF) return false;   // 我这边更陆 → 我不俯冲
        if (p.contB - p.contA > POLARITY_MIN_DIFF) return true;    // 我这边更洋 → 我俯冲
        return (p.faultBit == 1) == (hash01(seed, p.pairKey, 7050) < 0.5);
    }

    /**
     * 0052a 造山带大陆化：构造极性单遍反馈到地壳场。因果链（D1 无环）：
     * plateAt（不依赖地壳）→ 带型/极性 → 地壳偏置 → 海陆 → 高程。
     * 缝合带（陆陆）两侧大陆化；仰冲侧按弧下地壳定型——陆壳→安第斯型连续大陆化，
     * 洋壳→窄带强偏置成岛链（弧幅度经 landGate 只在成陆段出山）；
     * 俯冲侧反偏置保洋（海沟-外隆带）。偏置在断层线归零（tm→0）——跨断层不产生地壳阶跃。
     */
    private static double orogenicCrustBias(long seed, PlateHit p) {
        if (p.passive) {
            return 0;
        }
        switch (pairKind(seed, p)) {
            case KIND_COLLISION:  // 陆陆缝合带：全幅平顶；衰减用 faultDist 宽窗（1800→3200）——衰减带成陆率渐降，
                // 海岸落在山麓丘陵带（foot 尾），不与山核（fd<1230）相邻
                return ORO_SUTURE_BIAS * (1.0 - smoothstep(1800.0, 3200.0, p.faultDist));
            case KIND_SUBDUCTION:
                if (subducts(seed, p)) {
                    return -ORO_TRENCH_BIAS * bump(p.tm, 0.30, 0.55);   // 俯冲侧：海沟-外隆保持洋壳
                }
                if (!p.bestCont) {
                    return 0;   // 洋壳仰冲侧不出岛弧——火山岛弧为 W4 递延项（D9 已登记）
                }
                // 0052d 安第斯型：前弧（fd<440）压制偏洋 → 弧带（fd 440-1650）大陆化；
                // 山弧核（arcProfile tm0.52 ≈ fd 1150）排在典型海岸带（fd 600-950）之外 → 前弧-沿海平原缓冲
                return -ORO_FOREARC_BIAS * (1.0 - smoothstep(0.05, 0.40, p.tm))
                    + ORO_ARC_BIAS * smoothstep(0.20, 0.50, p.tm) * (1.0 - smoothstep(0.70, 1.00, p.tm));
            default:  // 洋中脊/走滑：维持海陆场（陆上脊=裂谷谷地，海上脊=洋中脊）
                return 0;
        }
    }


    /** relief 返回 [带噪声值, 平滑包络]（0063g：包络=幅度×剖面×门，无脊线/断股噪声——
     *  盆地平原门控用；山脊纹理在 512 格尺度 ±100 跳变，门控看它会斑驳翻转）。 */
    private static double[] relief(long seed, PlateHit p, double scaleF, double wx, double wz, double hNow) {
        // 0046d：山系高度调制——低频 λ2000（山系级渐变），
        // 去掉 λ600 strand 门控和 λ150 fault 打碎（它们把山切成 50-100 格碎片）
        double fault = 0.75 + 0.5 * (noise(seed ^ 0xE51F7L, wx, wz, 2000, 2) * 0.5 + 0.5);
        int kind = pairKind(seed, p);          // 0052：与造山带大陆化共用判定（D6）
        boolean bestSubducts = subducts(seed, p);
        switch (kind) {
            case KIND_COLLISION: // 陆陆碰撞：仰冲侧窄高山系，俯冲侧前渊——不对称
                if (!bestSubducts) {
                    // 0050：各向异性脊线噪声（断层坐标系）——脊线平行断层，山成带不成斑
                    double ridge = ridgedNoiseAniso(seed, p.alongAxis, p.faultDist, RANGE_ALONG_WL, RANGE_ACROSS_WL, 4);
                    double carry = stressCarry(p.faultDist, p.scale);  // 0049：应力向板块内部衰减传递
                    double mtn = smoothstep(MTN_PLATE_MIN, MTN_PLATE_MAX, p.scale);  // 0050：小板块不出山带
                    double landGate = smoothstep(SEA_LEVEL, SEA_LEVEL + BELT_LAND_GATE_RISE, hNow);  // 0050b：海下严格 0（无穿海尖点）
                    double amp = lerp(COLLISION_MIN, COLLISION_MAX, hash01(seed, p.pairKey, 7100));
                    double body = amp * scaleF * mtn * landGate * orogenyProfile(p.tm) * (1.0 - carry);
                    double epe = EPEIROGENIC_MAX * carry * landGate;  // 0054：高原化残余剥离 scaleF（大板板内曾 +240 白山级）——epeirogenic 不随构造幅度放大
                    return new double[] {body * fault * ridge + epe, body + epe};
                }
                double foredeep = -lerp(FOREDEEP_MIN, FOREDEEP_MAX, hash01(seed, p.pairKey, 7150)) * bump(p.tn, 0.05, 0.10);
                return new double[] {foredeep, Math.min(0, foredeep)};
            case KIND_SUBDUCTION: // 俯冲：俯冲侧深窄海沟，仰冲侧火山弧（偏内陆）——安第斯型对峙
                if (bestSubducts) {
                    // 0050c：海沟带 35→90 格宽（bump 0.06/0.08→0.08/0.12）——窄于采样步长时
                    // 斜切海岸产生混叠，把岬角切成单格碎片；90 格仍在真实海沟量级
                    // 0051：海沟只在海洋基面上全幅发育；陆基上衰减为前陆洼陷（FOREDEEP 级）——
                    // 内陆圈闭的深海沟曾被环形山脊包成无出口圆湖（用户批评 #2 靶眼）
                    double marineGate = 1.0 - smoothstep(SEA_LEVEL, SEA_LEVEL + TRENCH_LAND_FADE, hNow);
                    double trench = lerp(TRENCH_MIN, TRENCH_MAX, hash01(seed, p.pairKey, 7200));
                    double fd = lerp(FOREDEEP_MIN, FOREDEEP_MAX, hash01(seed, p.pairKey, 7250));
                    double depth = trench * marineGate + fd * (1.0 - marineGate);
                    double v = -depth * scaleF * fault * bump(p.tn, 0.08, 0.12);
                    return new double[] {v, Math.min(0, v)};
                }
                double ridgeA = ridgedNoiseAniso(seed, p.alongAxis, p.faultDist, ARC_ALONG_WL, ARC_ACROSS_WL, 4);
                double carryA = stressCarry(p.faultDist, p.scale);
                double mtnA = smoothstep(MTN_PLATE_MIN, MTN_PLATE_MAX, p.scale);
                double landGateA = smoothstep(SEA_LEVEL, SEA_LEVEL + BELT_LAND_GATE_RISE, hNow);  // 0050b
                double ampA = lerp(ARC_MIN, ARC_MAX, hash01(seed, p.pairKey, 7300));
                double subRidgeA = ridgedNoiseAniso(seed ^ 0x5B22EL,
                    p.faultDist, p.alongAxis, VALLEY_WL_ACROSS, VALLEY_WL_ALONG, 3);
                double bodyA = ampA * scaleF * mtnA * landGateA * arcProfile(p.tm) * (1.0 - carryA);
                double epeA = EPEIROGENIC_MAX * 0.9 * carryA * landGateA;
                return new double[] {bodyA * fault * (ridgeA - 0.35 * subRidgeA) + epeA, bodyA * 0.83 + epeA};
            case KIND_RIDGE: { // 洋中脊（0052b 重塑）：宽缓双翼 + 沿走向脊顶起伏 + 轴部裂谷——
                // 原 190 格宽/97 格高的「等高堤坝」改为 ~470 格宽缓隆起、脊顶水下 37-49（真实 2000-2500m）
                double mtnR = smoothstep(MTN_PLATE_MIN, MTN_PLATE_MAX, p.scale);  // 0050b：微洋块不出环形脊
                double tnR = p.faultDist / RIDGE_FLANK_WL;                       // 脊专属归一化（2.6× T_NARROW）
                double top = lerp(RIDGE_TOP_MIN, RIDGE_TOP_MAX, hash01(seed, p.pairKey, 7400));
                double hMod = 0.75 + 0.4 * noise(seed ^ 0xF73A1L, p.alongAxis, 0.0, 2800, 2);  // 脊顶沿走向起伏
                double crest = smoothstep(0.03, 0.25, tnR) * (1.0 - smoothstep(0.30, 0.72, tnR));
                double segment = 0.55 + 0.45 * smoothstep(0.0, 0.2,
                    Math.abs(noise(seed ^ 0xF62E8L, wx, wz, 650, 2)));           // 0052：λ400→650（分段更长，脊成体系）
                double axial = -lerp(RIDGE_AXIAL_MIN, RIDGE_AXIAL_MAX, hash01(seed, p.pairKey, 7450))
                    * bump(tnR, 0.0, 0.06);                                      // 轴部裂谷 ~40 格
                double v2 = ((top - hNow) * crest * hMod * segment + axial) * mtnR;
                return new double[] {v2, 0.0};   // 洋脊在洋域（land01 门已抑制平原），包络 0
            }
            case KIND_ARC: // 0068 洋-洋俯冲：俯冲侧海沟，仰冲侧**洋内岛弧**（不用 landGate——从洋底升起）
                if (bestSubducts) {
                    double trenchI = lerp(TRENCH_MIN, TRENCH_MAX, hash01(seed, p.pairKey, 7200));
                    double vI = -trenchI * scaleF * fault * bump(p.tn, 0.08, 0.12);
                    return new double[] {vI, Math.min(0, vI)};
                }
                double ridgeI = ridgedNoiseAniso(seed, p.alongAxis, p.faultDist, ARC_ALONG_WL, ARC_ACROSS_WL, 4);
                double ampI = lerp(ISLAND_ARC_AMP_MIN, ISLAND_ARC_AMP_MAX, hash01(seed, p.pairKey, 7300));
                double bodyI = ampI * arcProfile(p.tm);
                return new double[] {bodyI * fault * ridgeI, bodyI};
            case KIND_REMNANT:
            case KIND_RIFT:
            case KIND_PASSIVE:
                return new double[] {0.0, 0.0};   // 0067：地堑/残余海在 height() 里刻蚀（不在这里出山）
            default: { // 走滑
                double sign = hash01(seed, p.pairKey, 7500) < 0.5 ? -1.0 : 1.0;
                double scarp = lerp(SCARP_MIN, SCARP_MAX, hash01(seed, p.pairKey, 7600)) * scaleF * fault;
                double landGateT = smoothstep(SEA_LEVEL, SEA_LEVEL + BELT_LAND_GATE_RISE, hNow);  // 0050b：正断层崖海上不出尖点
                double v = sign * scarp * bump(p.tn, 0.15, 0.2);
                v = v > 0 ? v * landGateT : v;
                return new double[] {v, Math.max(0, v)};
            }
        }
    }

    private static double bump(double t, double c, double w) {
        double d = Math.abs(t - c);
        return d >= w ? 0.0 : 1.0 - d / w;
    }

    private static double smoothstep(double a, double b, double t) {
        double x = clamp01((t - a) / (b - a));
        return x * x * (3.0 - 2.0 * x);
    }

    // ===== 值噪声基元 =====

    private static double noise(long seed, double x, double z, double baseWavelength, int octaves) {
        double sum = 0, amp = 1, norm = 0, wl = baseWavelength;
        for (int o = 0; o < octaves; o++) {
            long os = mix(seed, 7777L + o);
            double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
            double fx = smooth(x / wl - gx), fz = smooth(z / wl - gz);
            double v00 = lattice(os, gx, gz), v10 = lattice(os, gx + 1, gz);
            double v01 = lattice(os, gx, gz + 1), v11 = lattice(os, gx + 1, gz + 1);
            double n = lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz) * 2.0 - 1.0;
            sum += amp * n;
            norm += amp;
            amp *= PERSISTENCE;
            wl *= 0.5;
        }
        return sum / norm;
    }

    private static double lattice(long seed, double gx, double gz) {
        return hash01(seed, (long) (gx * 3129871.0) ^ (long) gz, (long) gz * 116129781L ^ (long) gx);
    }

    /** 各向异性脊线噪声（0050/0051）：域沿断层走向拉伸——脊线平行断层，山系成带不成斑。
     *  0051：次级倍频逐级斜交（叠瓦状逆冲席 +22°/背冲席 −16°）——打破完美平行的指纹感，
     *  persistence 0.55→0.45 让主脊支配（主次分明的山脊结构）。 */
    private static double ridgedNoiseAniso(long seed, double along, double across, double wlAlong, double wlAcross, int oct) {
        double sum = 0, amp = 1, norm = 0, la = wlAlong, lc = wlAcross;
        for (int o = 0; o < oct; o++) {
            long os = mix(seed, 8888L + o);
            double al = along, ac = across;
            if (o == 1) {          // 0051：次脊斜交（逆冲席前缘）
                double c = Math.cos(IMBRICATE_ROT_1), s = Math.sin(IMBRICATE_ROT_1);
                al = along * c - across * s;
                ac = along * s + across * c;
            } else if (o == 2) {   // 0051：三级脊反斜交（背冲席）
                double c = Math.cos(IMBRICATE_ROT_2), s = Math.sin(IMBRICATE_ROT_2);
                al = along * c - across * s;
                ac = along * s + across * c;
            }
            double gx = Math.floor(al / la), gz = Math.floor(ac / lc);
            double fx = smooth(al / la - gx), fz = smooth(ac / lc - gz);
            double v00 = lattice(os, gx, gz), v10 = lattice(os, gx + 1, gz);
            double v01 = lattice(os, gx, gz + 1), v11 = lattice(os, gx + 1, gz + 1);
            double n = lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz) * 2.0 - 1.0;
            double ridge = 1.0 - Math.abs(n);   // 脊线
            ridge *= ridge;                       // 锐化
            sum += amp * ridge;
            norm += amp;
            amp *= RIDGE_PERSISTENCE;
            la *= 0.5;
            lc *= 0.5;
        }
        return sum / norm;   // 0..1，脊线处=1
    }

    /** 0051：不对称山带横向剖面——弧前（靠断层）陡起，弧后（板内）长缓尾（山麓带）。
     *  治「奥利奥」对称膨胀与「平原→陡山」生硬过渡（用户批评 #4/#5：断块山不对称+山麓渐变）。 */
    private static double orogenyProfile(double tm) {
        double core = bump(tm, 0.30, 0.26);                                       // 主山体：靠断层侧窄陡（弧前）
        double foot = 0.50 * bump(tm, 0.66, 0.44) * smoothstep(0.25, 0.40, tm);   // 山麓：远侧长缓尾（弧后/前陆）
        return Math.max(core, foot);
    }

    /** 0052d：火山弧剖面——弧核外推至海岸带之外（tm 0.52 ≈ fd 1150）。
     *  前弧-沿海平原（fd 0-850）无山弧：隔开海沟与山弧（治跨断层刀切跳变，安第斯真实几何）。 */
    private static double arcProfile(double tm) {
        double core = bump(tm, 0.52, 0.16);                                       // 弧核：fd 790-1510，峰 1150
        double foot = 0.50 * bump(tm, 0.78, 0.36) * smoothstep(0.35, 0.50, tm);   // 弧后缓尾
        return Math.max(core, foot);
    }

    /** 0070：谷地刻蚀的横向剖面权重——只有造山（碰撞）与俯冲两类出谷（与 0063e 原口径一致），
     *  其余 kind 返回 0（此时 reliefEnv 门也基本关闭）。供 wA/wB 加权混合。 */
    private static double valleyProfile(long seed, PlateHit p) {
        int k = pairKind(seed, p);
        if (k == KIND_COLLISION) {
            return orogenyProfile(p.tm);
        }
        if (k == KIND_SUBDUCTION) {
            return arcProfile(p.tm);
        }
        return 0.0;
    }

    /** 0049：应力穿透——0=山带核部（bump主导），1=板内远端（高原残余）。 */
    private static double stressCarry(double faultDist, double plateScale) {
        double decay = STRESS_DECAY * Math.min(1.0, plateScale / 12800.0);  // 0049b：衰减∝板块尺度
        if (faultDist <= T_MID) return 0.0;
        return Math.min(1.0, 1.0 - Math.exp(-(faultDist - T_MID) / decay)) + STRESS_FLOOR * Math.min(1.0, faultDist / decay);
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : Math.min(1.0, v);
    }

    private static long mix(long a, long b) {
        long h = a * 0x9E3779B97F4A7C15L + b;
        h ^= h >>> 30; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27; h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static double hash01(long seed, long a, long b) {
        long h = mix(mix(seed, a), b);
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}

