package com.wegener.terrain.macro;

import java.util.concurrent.atomic.AtomicLong;

/**
 * W1 宏观构造地形（决策0075 重写：连续板块模型）。
 *
 * <p><b>为什么重写</b>：旧实现（0030–0071）以递归断层 + 离散边界类型（pairKind）为骨架，
 * 每个离散开关（最近断层切换、类型翻面、板块门、盆地门、Wilson 阶段）都是一条潜在台阶，
 * 七十轮逐项连续化后结构探针仍测到单格 115 格墙、数百段墙、山地 p99 坡度 3.4（λ230 平行条纹）。
 * 本版从结构上保证连续：<b>没有任何离散量直接进入高程</b>。</p>
 *
 * <p><b>成因链</b>（全部是 (种子,x,z) 的连续纯函数）：
 * <ol>
 *   <li>板块 = 扭曲坐标下的加性加权 Voronoi（格点抖动站点 + 幂律权重 → 大小板块并存，边界弯曲）。
 *       每个板块带：运动速度矢量、0–2 个大陆块（陆核随板块走）。</li>
 *   <li>边界距离用 F2−F1 型半差 δ<sub>i</sub>=(d<sub>i</sub>−d<sub>min</sub>)/2；板块对 (i,j) 的边界距离
 *       E<sub>ij</sub>=max(δ<sub>i</sub>,δ<sub>j</sub>)。两者跨边界、跨三联点都连续。</li>
 *   <li>边界作用 = 对所有邻近板块对做软最小加权（权重随 E 连续），每对的地貌由
 *       <b>相对速度</b>（汇聚/离散/走滑）与<b>两侧地壳</b>（陆/洋）连续加权：
 *       陆-陆汇聚=碰撞造山+高原+前陆；陆-洋汇聚=海沟+安第斯型海岸山脉；洋-洋汇聚=海沟+岛弧；
 *       洋离散=洋中脊（洋底随离脊距离加深）；陆离散=裂谷，快速离散=新生洋盆；走滑=线状谷。</li>
 *   <li>地壳 = 板块陆核按边界软划分混合 + 构造增减（碰撞增厚、离散减薄）→ 高程基面
 *       （深海平原–陆坡–陆架–海岸平原–内陆，单调光滑曲线）。</li>
 *   <li>山体纹理 = 扭曲脊线 fbm × 包络（幅度∝包络，坡度受控；无平行条纹）。</li>
 * </ol>
 *
 * <p>尺度（P4 游戏性取舍）：水平 1 格≈1.7 km（12000 格极距），垂直夸张；山带宽取真实的数倍
 * （800–2500 格），使 300 格级山体的坡度保持可攀爬。</p>
 */
public final class MacroTerrain {

    // ===== 世界与高程预算 =====
    static final double SEA_LEVEL = 63.0;
    static final double MIN_HEIGHT = -56;     // −64 底 + 8 格基岩带（软钳）
    static final double MAX_HEIGHT = 450;     // 世界顶 511，留建造余量（软钳）。0087 380→450：用户"地形生成的高度上限提高到450格"（方案 A：主造山带 ≈ 阿尔卑斯/落基山级 4.3–4.6 km）
    static final double SOFT_FROM = 400;      // 软钳起点（0087 345→400）
    // 0094 8 → 32：密度只在过零处定地表（final_density 只有 macro_height 一项，地表位置不变）；它的斜率决定原版结构地形适配
    //（Beardifier 往密度上加 ±0.8 量级：村庄/前哨站底下垫地基、嵌进山的部分削开）。斜率 1/8 时 1 格就到 ±0.125，2–3 格外垫不动 →
    // 斜坡上的村庄房屋悬空 3–5 格。原版地表附近斜率 ~0.03/格，取 1/32 与之相当
    static final double SURFACE_TRANSITION = 32.0;

    // ===== 板块镶嵌（0076：层级——细胞并板）=====
    // 细胞 = 3000 格抖动格点 Voronoi；板块 = 细胞按"最近加权板块中心"合并（巨板 + 少量微板块）。
    // 板界由细胞边拼成折线（真实板界的锯齿/阶梯形），各段朝向不同 → 配合局部法向，
    // 垂直运动的段落成洋脊、平行运动的段落成转换断层（脊-转换断层错位结构自然涌现）。
    static final double FINE_GRID = 4000;           // 细胞格距
    static final double FINE_JITTER = 0.90;
    static final int FINE_SEARCH = 5;               // 细胞邻域半径（格）：覆盖 dmin(≤1.34格距) + 2·E_CUT + NORMAL_REACH ≈ 16400 < 4.05 格距
    static final double PLATE_GRID = 8500;          // 板块中心格距（0080：12000→8500，板块数接近地球）
    static final double PLATE_JITTER = 0.85;
    static final double PLATE_WEIGHT_MAX = 1.15;    // 加性权重上限（×格距）；u³ → 少数巨板
    static final double MICRO_GRID = 6000, MICRO_PROB = 0.10, MICRO_WEIGHT = -1500;  // 微板块（碎块）
    static final double WARP_A_AMP = 2200, WARP_A_WL = 9000;   // 板块域长波弯曲（弧形俯冲带）
    static final double WARP_B_AMP = 420, WARP_B_WL = 2400;    // 中波
    static final double WARP_C_AMP = 90, WARP_C_WL = 640;      // 短波

    // ===== 边界作用的空间加权 =====
    static final double E_CUT = 4000;               // 边界作用最远距离（超出后权重连续归零）
    static final double PAIR_TAU0 = 260, PAIR_TAU_K = 0.45;   // 板块对软最小温度（随距离放宽 → 远处过渡宽缓）
    static final double CRUST_TAU = 300;            // 地壳在板块边界处的混合温度（活动陆缘陆坡宽 ~800 格）
    static final double CRUST_JITTER = 420, CRUST_JITTER_WL = 1700;   // 混合带沿边界游移（板块专属噪声）
    static final double NORMAL_EPS = 700;           // 法向软化半径（细胞中心附近梯度连续归零）
    static final double NORMAL_REACH = 3000;        // 法向软最小核 (1−d/R)³ 的半径（拐角处法向在 ~R/2 尺度内连续转向）           // 局部边界法向：板内细胞距离软最小温度（细胞拐角处法向连续转向）

    // ===== 板块运动（0076：欧拉极刚体旋转）=====
    static final double SPEED_MIN = 0.35, SPEED_MAX = 1.0;     // 板块中心处速度
    static final double POLE_DIST_MIN = 1.2, POLE_DIST_MAX = 4.0;   // 欧拉极离板块中心（×板块格距）
    static final double OCEAN_SPEED_FAR = 0.35, OCEAN_SPEED_DIST = 16000;   // 洋板速度随离大陆距离递减（板片拉力）
    static final double CONT_PLATE_SLOW = 0.42;
    static final double DRAGGED_PROB = 0.30, DRAGGED_SPEED_MIN = 0.75;   // 0080d：被拖拽陆块板（印度型）     // 陆块板减速（无俯冲板片拖拽；洋板快——太平洋/纳斯卡型）
    static final double CONV_STRIKE_VAR = 0.10, CONV_STRIKE_WL = 7000;  // 残余小扰动（主变化来自欧拉旋转与板界折线）

    // ===== 板块-大陆耦合（0076）=====
    static final double CONT_SPLIT_PROB = 0.25;     // 大陆被板界撕开的概率（其余整块归一块板，板界绕开）
    static final double CONT_ASSIGN_MARGIN = 0.08;  // 归属判定含陆架外缘（板界落在离岸处）

    // ===== 热点（0076：地幔固定，板块驶过留链）=====
    static final double HS_GRID = 11000, HS_PROB = 0.40;
    static final double HS_TRAIL = 5200;            // 链长（格/单位速度）
    static final int HS_VOLCANOES = 6;              // 每链火山数（由新到老）
    // 0100 火山尺寸统一标定（方案 C，用户选定）：按 1 格 ≈ 0.83 km，原层状火山 ×16、盾状 ×5–6、黄石 ×5–7 倍放大不一——普通火山锥比黄石破火山口还大，
    // 山顶火山口占底座 10–14%（富士 ~1%、夏威夷 ~3–4%）。→ 盾状 380 → 456（×1.2，CAL_W 同比缩，黄石不变），层状 ×0.6、高 ×0.85，山顶火山口 4–6%
    static final double HS_H = 118, HS_R = 456;     // 最新火山高度（自洋底）、底半径
    // 0090 黄石型破火山口（大陆热点上的超级火山）：内陆热点链最年轻的一座在厚陆壳上（0124 calderaKind，原 40% 哈希）不成锥，成宽缓流纹岩熔岩高原 + 中央大破火山口
    // （环形断层陡壁、平底、中央复活穹隆、低处积湖）。高原半径 = 锥底半径 × CAL_W，高 = 锥高 × CAL_H；破火山口半径 CAL_RC（占高原半径）、深 CAL_D（占高原高）
    public static final double CAL_W = 1.7 * 380 / 456, CAL_H = 0.55, CAL_RC = 0.42, CAL_D = 0.50;   // 0100 CAL_W 随 HS_R 反比：破火山口绝对大小不变
    static final double HS_SUBSIDE = 0.80;          // 最老火山相对最新的下沉比例（海山/平顶海山）
    // 陆上热点：0081b 0.35/2.2 → 0.75/1.5——原为宽缓火山高原（高 ~40、底半径 ~840，远看不出是山）；现为盾状火山（高 ~88、底半径 ~570，
    // 夏威夷/乞力马扎罗/提贝斯提型）。用户"经常找不到山峰"：板内山只有古造山带细节
    // 0084：0.75/1.5 → 1.3/1.1——用户"火山是不是太平缓了，看不出一丝一毫的山的感觉"：原峰高 ~75、底半径 ~570，平均坡 ~7°；
    // 现峰高 ~130–190、底半径 ~360，剖面七成凹形三成钟形（山顶突出），平均坡 ~20°（乞力马扎罗型）
    static final double HS_LAND_AMP = 1.9, HS_LAND_WIDEN = 0.95;   // 0085 1.6→1.9：用户"火山可以考虑再加高一点，火山口和山体大小有点不成比例"   // 第二轮：1.3/1.1 时剖面峰顶 ~120 → 400 格外 ~53，平均坡 ~10°，仍不像山
    // 0081b 克拉通穹隆（黑山/欧扎克/阿德朗达克/霍加尔型板内隆起）：3500 格一格、六成格有，半径 400–1100、高 50–120，
    // 只在离板界 600–1800 格以外的大陆内部，避开造山带、沉积盆地里减弱（黑山就在大平原沉积盆地里，不全压掉）；
    // 进构造增量（宏观面也有——水系绕行/放射状水系）
    static final double DOME_GRID = 3500, DOME_PROB = 0.6, DOME_R0 = 400, DOME_R1 = 1100, DOME_H0 = 50, DOME_H1 = 120;

    // ===== 大陆（板块携带：大陆漂移）=====
    // 古大陆场 F 是全局静止场；每块板块按自身位移 D·v 取样 F —— 相邻板块分离处大陆被撕开
    // （两岸形状互补，大西洋型），汇聚处两侧陆壳相撞（缝合带）。海岸多数落在板内（被动陆缘）。
    // F = 抖动格点上的古陆核（每格一个，形状噪声扰动）——窗口内大陆个数稳定，陆地占比不随种子大跳。
    static final double PANGAEA_GRID = 11500;       // 古陆核格距（0080：14000→9500，大陆尺寸接近地球——此前约 1.7 倍）
    static final double PANGAEA_JITTER = 0.70;      // 陆核位置抖动（×格距）
    static final double PANGAEA_R_MIN = 0.24, PANGAEA_R_MAX = 0.55;   // 陆核半径（×格距；u² 重尾：多数中小、少数巨陆相邻并成超大陆）
    static final double PANGAEA_EXIST = 0.92;       // 格点有陆核的概率（空格=大洋盆）
    static final int PANGAEA_LOBES = 2;              // 副瓣数（大陆由主瓣+副瓣拼成）
    static final double LOBE_KINK = -0.45;
    static final double LOBE_M_MIN = 0.2;            // 瓣值系数光滑下限           // 瓣值转折（远低于任何海岸阈值 + 扰动）
    static final int LOBE_STRIDE = 9;
    static final int AGG_CELL = 3;                   // 0080b：陆核聚合簇（3×3 陆核格）
    static final double AGG_PROB = 0.65, AGG_PULL = 0.30, AGG_MAX = 0.30;   // 簇活跃概率 / 向簇心拉拢比例 / 最大位移（×格距，保证 5×5 块仍覆盖）                // 每瓣 {x, z, r, cos, sin, 扁率, 收尖, 类型(0 陆瓣/1 内海), 主瓣半径}
    static final double PANGAEA_TAPER_MAX = 0.75;    // 收尖（0080：一端收窄——南美/非洲/印度型）
    static final double PEN_PROB = 0.55;             // 每个半岛槽位出现的概率（2 个槽位）
    static final double PEN_R_MIN = 0.35, PEN_R_MAX = 0.55;   // 半岛瓣尺度（×主瓣半径；半宽 = 尺度·扁率，半长 = 尺度/扁率）
    static final double PEN_EL_MIN = 0.45, PEN_EL_MAX = 0.60; // 半岛扁率
    static final double SEA_PROB = 0.45;             // 内海/大海湾（负瓣：波罗的海/黑海/哈德逊湾型）
    static final double SEA_R_MIN = 0.24, SEA_R_MAX = 0.42, SEA_DEPTH = 0.32;   // 宽而浅（陆表海：哈德逊湾/波罗的海型），深坑不自然
    static final double PANGAEA_LOBE_DIST_MIN = 0.6, PANGAEA_LOBE_DIST_MAX = 1.1;   // 副瓣偏移（×主瓣半径）
    static final double PANGAEA_LOBE_R_MIN = 0.35, PANGAEA_LOBE_R_MAX = 0.70;      // 副瓣半径（×主瓣半径）
    static final double PANGAEA_SHAPE = 0.46, PANGAEA_SHAPE_WL = 7000;  // 大陆轮廓+海岸分形扰动（1−r/R 单位，λ7000→219 六倍频）
    static final int PANGAEA_SHAPE_OCT = 5;
    static final double PANGAEA_THRESHOLD = 0.0;    // 陆地占比杠杆（越大陆越少）
    static final double PANGAEA_RAMP = 0.16;        // 陆核边缘（±，1−r/R 单位）→ 陆坡+陆架宽 ~1500 格
    /** 古大陆场下限：扰动最大正偏移（≤0.46）+ 边缘 0.16 之外 → 地壳恒 0；取 max 不改变结果、可剪枝。 */
    static final double PANGAEA_FLOOR = -0.75;
    static final double DRIFT = 1500;               // 漂移位移（格/单位速度）

    // ===== 高程基面（地壳 → 高程）=====
    static final double ABYSS = -40;                // 深海平原
    static final double SHELF = 44;                 // 陆架外缘
    static final double SHELF_BREAK = 63 - 200.0 / 30;   // 陆架坡折（−200 m）
    static final double COAST0 = 62.5;              // 海岸线略外
    static final double SHELF_CB_ACTIVE = 0.52, SHELF_CB_PASSIVE = 0.34;
    static final double SLOPE_C0 = 0.04;            // 陆坡起点（地壳值）   // 坡折处的地壳值（越小陆架越宽）
    static final double PASSIVE_LO = 1500, PASSIVE_HI = 3800;   // 离板界距离 → 被动陆缘程度
    static final double LOWLAND = 66;               // 海岸平原（0080：70→66）
    static final double INLAND = 67;                // 大陆内部（0080：92→80，陆地均高回到地球量级）
    static final double SED_WL = 7500, SED_LO = -0.35, SED_HI = 0.30;   // 沉积盆地（大片低平原）
    static final double CRAT_WL = 11000, CRAT_LO = 0.10, CRAT_HI = 0.30, CRAT_H = 28;   // 0080d：克拉通高原；0121 λ11000 场 = 动力地形（抬升 → 地盾高原，否则地台盖层）
    static final double CRAT_CORE_LO = 0.05, CRAT_CORE_HI = 0.30;   // 0121 克拉通范围：陆核深度
    static final double SED_COAST_LO = 0.66, SED_COAST_HI = 0.82;   // 0121 被动陆缘海岸平原（地壳值，海岸 ~0.56）
    static final double SED_FLOOR = 64.8;             // 盆地底面
    static final double COAST_FINE_AMP = 0.45, COAST_FINE_WL = 2000, COAST_FINE_PERSIST = 0.72;   // 海岸分形细节
    static final int COAST_FINE_OCT = 5;            // 2000 → 125 格
    static final double COAST_REL_AMP = 22, COAST_REL_WL = 1024, COAST_REL_PERSIST = 0.78;   // 0080e：海岸带细起伏
    static final int COAST_REL_OCT = 6;             // 1024 → 32 格
    static final double COAST_REL_HB = 30;          // 门控：离海平面 ±30 格钟形带
    static final double COAST_REL_C = 0.55, COAST_REL_CW = 0.42;   // 近岸门：地壳值 0.13–0.97 钟形带（内陆 ≈1 排除）
    static final double COAST_FINE_ACTIVE = 0.12;   // 活动陆缘海岸细节比例
    static final double REGIONAL_AMP = 26, REGIONAL_WL = 6000;  // 大陆区域起伏（盆地/台地）；0125 登记为动力地形代理（③，未模拟的地幔流，见第 8 步）
    static final double HILL_AMP = 14, HILL_WL = 1100;          // 板内丘陵
    static final double ABYSSAL_HILL_AMP = 6, ABYSSAL_HILL_WL = 700;
    static final double PALEO_AMP = 100, PALEO_WL = 9000;   // 0112 0111 的 160 撤回（构造探针 seed 42 陆地均高 1444 m 超 1400、低平原不足）   // 0081b 75→100        // 古造山带（克拉通内残余低山）

    // ===== 边界地貌幅度 =====
    static final double COLL_H_MIN = 180, COLL_H_MAX = 235;     // 碰撞造山（包络峰值，格）
    // 0087 主造山带：汇聚 0.5→0.9 时包络峰值再 ×(1+0.7)（235 → ~400）。用户选方案 A：只给最强的碰撞带加高（阿尔卑斯/落基山级），普通山脉不变
    static final double MAJOR_K = 0.7, MAJOR_CONV_LO = 0.5, MAJOR_CONV_HI = 0.9;
    static final double COLL_CENTER = 420, COLL_W_IN = 1350, COLL_W_OUT = 900;   // 0112 撤回 0111 的 ×1.35（同上；对玩家尺度山地占比几乎无贡献）
    static final double PLATEAU_H = 72;                         // 碰撞高原（青藏型）
    static final double PLATEAU_PROB_LO = 0.45, PLATEAU_PROB_HI = 0.80;   // 0080：高原是少数碰撞带的属性（青藏/阿尔蒂普拉诺）
    static final double PLATEAU_IN = 2000, PLATEAU_FADE_LO = 2600, PLATEAU_FADE_HI = 3800;
    static final double FORELAND_D = 14;
    static final double ANDES_H_MIN = 140, ANDES_H_MAX = 210;   // 安第斯型海岸山脉
    static final double ANDES_CENTER = 780, ANDES_W_IN = 1200, ANDES_W_OUT = 620;
    static final double ALTIPLANO_H = 60;
    static final double FOREARC_D = 22, FOREARC_C = 250, FOREARC_W = 650;   // 0080d：弧前陡坡（仰冲侧，板界外 ~900 格内）
    static final double ARC_CONV_LO = 0.40, ARC_CONV_HI = 0.85;
    static final double STRENGTH_MIN = 0.35;                    // 弱汇聚造山高度下限（×峰值）   // 0080：洋内岛弧的汇聚门槛
    static final double TRENCH_D = 46, TRENCH_CENTER = 240, TRENCH_W = 300;
    static final double ARC_H_MIN = 88, ARC_H_MAX = 122, ARC_CENTER = 600, ARC_W = 480;
    static final double RIDGE_H = 52, RIDGE_FLANK = 3000, RIDGE_CREST_W = 700;
    static final double RIDGE_AXIAL_D = 9, RIDGE_AXIAL_W = 130;
    static final double RIFT_D = 38, RIFT_W = 460, RIFT_SHOULDER_H = 16, RIFT_SHOULDER_C = 880, RIFT_SHOULDER_W = 560;
    static final double TRANSFORM_D = 7, TRANSFORM_W = 190;
    static final double COLL_THICKEN = 0.55, COLL_THICKEN_W = 2600;   // 碰撞带地壳增厚（缝合带成陆）
    static final double ANDES_THICKEN = 0.28;
    static final double OPEN_THIN = 1.0;
    static final double OPEN_JITTER = 900, OPEN_JITTER_WL = 2600;   // 张裂陆缘的不规则度            // 快速离散：新生洋壳（陆核在边界处被撕开）

    // ===== 山体纹理 =====
    static final double MTN_TEX_WL = 760, MTN_TEX_PERSIST = 0.5;
    static final int MTN_TEX_OCT = 3;
    static final double MTN_TEX_WARP = 260, MTN_TEX_WARP_WL = 1100;
    static final double MTN_TEX_SHARE = 0.42;       // 包络中纹理占比（其余为平滑山体）
    static final double MTN_ALONG_VAR = 0.30, MTN_ALONG_WL = 3400;   // 沿走向峰群/鞍部起伏
    // ===== 侵蚀沟谷（0077：沿坡向逐级分叉的枝状水系纹理）=====
    // 0086 山形重做（用户"目前山的形状算不算好"→ 高原化：包络背坡 400–800 格一片 140–150 格的宽肩，沟谷只切十几格）：
    // 主谷间距 420→600、级数 3→4、切深 0.24→0.42 倍包络、单级上限 40→85；切法改不对称（见 erosionGullies）
    static final double ERO_WL = 600;              // 最粗一级沟谷间距（格）
    static final int ERO_OCT = 4;                  // 级数（600 → 300 → 150 → 75）
    static final double ERO_SHARE = 0.42;          // 沟谷切深占山体包络的比例
    static final double ERO_PEAK_SHARE = 0.12;     // 峰群起伏（各向同性纹理）占比（0086 0.10→0.12）
    static final double ERO_PLATEAU_SHARE = 0.5;   // 高原起伏参与侵蚀的比例
    static final double ERO_DECAY = 0.45;          // 下一级沟谷切深 / 本级（0086 0.42→0.45）
    static final double ERO_CAP = 85;              // 单级切深上限（格）——高山上沟谷不成刀刃（0086 40→85；主谷间距同时加大，坡度不变陡太多）
    static final double ERO_FEED = 0.30;
    static final double ERO_AXIS_K = 30;              // 备用轴归一常数（山体包络 ≫30 格时≈满强度）
    static final double ERO_COH_K = 0.0018 * 6.25;    // 走向场强度门 κ（|A| 量纲：坡度²）。0086 随备用轴 ε² 同比放大（0.06²→0.15²）：坡向轴与备用轴正交相消处走向急转（种子 42 单格 18 格尖刺）
    static final double ERO_AXIS_EPS2 = 0.15 * 0.15;  // 坡度 < ~0.15 时沟谷走向让位于板界法向（备用轴）。0086 0.06→0.15：沟谷加深加宽（核 780 格）后主脊上走向快速转动被放大成 4–5 格台阶
    static final double ERO_KERNEL = 1.3, ERO_JITTER = 0.6;   // 核半径（×级距）/格点抖动：最近格点 ≤ √2·0.8 < 1.3，±3 格 ≥ 2.2 → 核内恒有点、窗外无点           // 上一级沟谷坡度反馈给下一级的强度（=分叉）
    // ===== 褶皱冲断带（0077：平行于变形前缘的背斜山脊）=====
    static final double FOLD_H = 58;               // 褶皱山脊高度（格）
    static final double FOLD_WL = 270;             // 褶皱波长（格）
    // 0125 褶皱发育度 = 前陆盖层厚度（动力地形场 cv：低 → 厚盖层）× 缩短量（汇聚 + 走滑分量）；原 FOLD_PROB 0.40/0.70 为板块对哈希
    static final double FOLD_CV_LO = -0.30, FOLD_CV_HI = 0.30;     // cv ≤ −0.30 厚盖层（满）… ≥ 0.30 地盾剥露（无盖层；= 克拉通抬升上沿 CRAT_HI）
    static final double FOLD_RATE_LO = 0.20, FOLD_RATE_HI = 0.80, FOLD_OBL = 0.5, FOLD_RATE_BASE = 0.6;   // 缩短量门：conv + 0.5·剪切
    static final double FOLD_DEV_LO = 0.28, FOLD_DEV_HI = 0.42;
    static final double FOLD_COLL_IN = 650, FOLD_COLL_OUT = 1900;   // 碰撞前陆褶皱带（俯冲侧离板界；紧贴山前）
    static final double FOLD_ANDES_IN = 1750, FOLD_ANDES_OUT = 2700; // 安第斯后陆（次安第斯）褶皱带
    static final double FOLD_TAPER = 0.75;          // 离山前越远褶皱越低（外缘降到 1−0.75）
    // ===== 压扭带平行山系（0079：横断山型——汇聚 + 强剪切 + 陆壳 → 多列平行高山夹深切峡谷）=====
    static final double HD_H_MIN = 160, HD_H_MAX = 210;     // 山列高度（格；与碰撞山体叠加，故低于单列造山）
    static final double HD_ERO_DAMP = 0.5;        // 横断型带内侵蚀支沟减弱比例
    static final double HD_BASE = 0.26;            // 峡谷底相对山列的抬升比例（谷底仍高、峡谷深）
    static final double HD_WL = 380;               // 山列间距（格）
    static final double HD_IN = 150, HD_OUT = 2600;  // 陆侧离板界的分布带
    // 间距恒定：相位 s/λ 中 λ 若随位置变，s（最远 3000 格）会把局部间距压缩一倍（实测 7 格/格陡墙）；
    // 帚状撒开改由沿走向的相位漂移承担
    static final double HD_PHASE_VAR = 0.6, HD_PHASE_WL = 4500;
    static final double HD_PROB_LO = 0.62, HD_PROB_HI = 0.90;
    static final double HD_SEG_MIN = 0.15, HD_SEG_WL = 1700;   // 0080c：单列山沿走向分段（最低降到 15%）   // 板块对发育度
    // ===== 盆岭（0079：弱伸展陆壳 → 掀斜断块山与平底盆地交替）=====
    static final double BR_PHASE_VAR = 0.55, BR_PHASE_WL = 1600, BR_SEG_WL = 1100;   // 0080b：雁列分段
    static final double BR_H = 65;                 // 断块山高度（格）
    static final double BR_WL = 560;               // 山-盆间距（格）
    static final double BR_SKEW = 0.16;            // 掀斜（一侧陡、一侧缓）
    static final double BR_HALF = 2600;            // 伸展带半宽
    static final double BR_PROB_LO = 0.40, BR_PROB_HI = 0.75;
    // ===== 丘陵省（0079：成片低山丘陵——老造山带残余、隆起地台）=====
    static final double SUTURE_W = 0.08, SUTURE_WIDE = 2.5;   // 0121 古缝合带半宽（陆核瓣差，1−r/R 单位；瓣半径 ~2700–6300 格 → ~±200–500 格）/ 丘陵省带倍宽
    static final double HILL_UPL = 0.6;                        // 0121 克拉通外动态抬升高地的丘陵省权重
    static final double HILLS2_AMP = 100, HILLS2_WL = 1100, HILLS2_MEAN = 0.20;
    static final double FOLD_PHASE_VAR = 0.9, FOLD_PHASE_WL = 3200;  // 沿走向相位漂移（雁列）
    static final double FOLD_PLUNGE_WL = 1900;     // 沿走向倾伏（褶皱首尾收敛）
    // ===== C1 连续（0077：消除"最小/最大"处的坡度折痕）=====
    static final double SOFT_D = 500;              // 细胞/板块距离软最小宽度（格）
    static final double SOFT_E = 400;              // 板块对边界距离软最大/软最小宽度（格）
    static final double SOFT_PANGAEA = 0.06;       // 陆核多瓣软最大宽度（1−r/R 单位）

    static final int KIND_COLLISION = 0, KIND_SUBDUCTION = 1, KIND_RIDGE = 2, KIND_TRANSFORM = 3,
        KIND_REMNANT = 4, KIND_RIFT = 5, KIND_PASSIVE = 6, KIND_ARC = 7;

    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private MacroTerrain() {}

    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
    }

    private static long requireSeed() {
        long seed = BOUND_SEED.get();
        if (seed == Long.MIN_VALUE) {
            throw new IllegalStateException("MacroTerrain 种子未绑定"); // P5
        }
        return seed;
    }

    // ===== 公开查询 =====

    public static double height(double x, double z) {
        long seed = requireSeed();
        // 精确坐标结果记忆（线程本地直接映射；纯函数，命中与否不影响结果）：气候/水文/侵蚀
        // 各自在相同坐标上重复查询（格心、列心、温度点）
        Work w = WORK.get();
        long kx = Double.doubleToLongBits(x), kz = Double.doubleToLongBits(z);
        int slot = (int) (mix(mix(seed, kx), kz) & (MEMO - 1));
        if (w.memoX[slot] == kx && w.memoZ[slot] == kz && w.memoSeed[slot] == seed) return w.memoH[slot];
        double h = eval(seed, x, z, null, true);
        w.memoX[slot] = kx; w.memoZ[slot] = kz; w.memoSeed[slot] = seed; w.memoH[slot] = h;
        return h;
    }

    private static final int MEMO = 16384;

    /** 宏观高程：构造骨架（板块/山体包络/褶皱/横断山列/盆岭/丘陵包络/高原/热点/海陆）与 height 完全相同，
     *  但跳过细节纹理（侵蚀沟谷、峰群、细丘陵、深海丘陵）。供本来就做平滑的粗粒度消费方用
     *  （气候水汽行进、水文 512 格 D8、湖岸平滑链、A3 节点坡度）——它们不需要也不应该看到百格级纹理，
     *  且每次只需约一半的求值成本（W5 冷区块预算）。落块与灌水仍用 {@link #height}。 */
    public static double heightMacro(double x, double z) {
        long seed = requireSeed();
        Work w = WORK.get();
        long kx = Double.doubleToLongBits(x), kz = Double.doubleToLongBits(z);
        long ms = seed ^ 0x3AC50L;   // 与 height 的记忆分开
        int slot = (int) (mix(mix(ms, kx), kz) & (MEMO - 1));
        if (w.memoX2[slot] == kx && w.memoZ2[slot] == kz && w.memoSeed2[slot] == ms) return w.memoH2[slot];
        double h = eval(seed, x, z, null, false);
        w.memoX2[slot] = kx; w.memoZ2[slot] = kz; w.memoSeed2[slot] = ms; w.memoH2[slot] = h;
        return h;
    }

    /** 有效地壳值（0=洋 … 1=厚陆壳；海岸约 0.53）。 */
    public static double crustValue(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.crust;
    }

    /** 所在板块键（加权距离最近的站点）。 */
    public static long plateKey(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.plate;
    }

    /** 主导边界类型（权重最大的板块对；离边界 >3500 格或作用微弱 → −1 板内/被动）。 */
    public static int plateKind(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.kind;
    }

    /** 到最近板块边界的距离（格，F2−F1 半差口径）。 */
    public static double faultDist(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.e1;
    }

    /** [最近, 次近] 板块对边界距离。 */
    public static double[] faultDists(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return new double[] {d.e1, d.e2};
    }

    /** 所在板块是否携带陆核。 */
    public static boolean contPayload(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.plateCont;
    }

    /** 主导边界的有向坐标（格；仰冲/陆壳侧为正），探针分侧剖面用。 */
    public static double boundarySide(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.side;
    }

    /** 褶皱冲断带高度增量（探针用）。 */
    public static double foldHeight(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.fold;
    }

    /** [压扭平行山系权重, 盆岭权重, 丘陵省权重]（探针用）。 */
    public static double[] landformWeights(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return new double[] {d.hd, d.br, d.hillProv};
    }

    /** 是否处于热点火山体内（探针用）。 */
    public static boolean inHotspot(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, true);
        return d.hotspot == 1;
    }

    /** 诊断分量 [基面, 构造增量, 纹理/丘陵增量, 最终]。 */
    public static double[] lastComponents(double x, double z) {
        Diag d = new Diag();
        double h = eval(requireSeed(), x, z, d, true);
        return new double[] {d.base, d.tect, d.detail, h, d.mountain, d.plateau, d.fold, d.hillRel, d.conv, d.basinRange, d.crat, d.sed, d.hillProv};
    }

    /**
     * 0081a 地质省份分量（起伏层/小气候用，按 64 格网格缓存后插值）：
     * {山体包络高, 克拉通(0..1), 沉积盆地(0..1), 丘陵省(0..1), 高原, 盆岭, 地壳值, 到板块边界距离, 边界类型, 热点(0/1), 褶皱, 汇聚, 穹隆高, 穹隆权重, 裂谷深, 陆核深度(0121)}。
     */
    public static double[] geology(double x, double z) {
        long seed = requireSeed();
        Diag d = new Diag();
        double h = eval(seed, x, z, d, true);
        Work w = WORK.get();
        long kx = Double.doubleToLongBits(x), kz = Double.doubleToLongBits(z);
        int slot = (int) (mix(mix(seed, kx), kz) & (MEMO - 1));
        w.memoX[slot] = kx; w.memoZ[slot] = kz; w.memoSeed[slot] = seed; w.memoH[slot] = h;
        return new double[] {d.mountain, d.crat, d.sed, d.hillProv, d.plateau, d.basinRange, d.crust, d.e1, d.kind, d.hotspot, d.fold, d.conv, d.dome, d.domeW, d.rift, d.core};
    }

    /** 0126 第 8 步板内起伏（陆上部分；从 eval 拆出——eval 字节码须留在 JVM 8000 字节 JIT 上限以内）。 */
    private static double intraplate(long seed, double x, double z, double wx, double wz, double base, double c, double sed, double land,
                                     double e1, double suture, boolean fine) {
        double detail = 0;
        // 0125 登记为"动力地形代理"（③ 未模拟过程）：±26 格（~±570 m）、λ6000（~5000 km）的板内长波隆坳——
        // 地球上对应地幔对流的动力地形（非洲超级隆起、刚果/密歇根/巴黎盆地型克拉通内坳陷，幅 ±0.5–1 km）与岩石圈热沉降，本模型都没有模拟，
        // 不能由 U/L/板界推出（挠曲已由前陆凹陷 foreland 给出，裂谷肩、穹隆各自单列）。不并入 λ11000 场 cv：cv 已决定地盾/地台与褶皱盖层，
        // 再让它定高低会把三者绑成同一张图；两场独立相当于两个波段的地幔流。见 COMPONENT_INVENTORY"区域起伏"
        double regional = REGIONAL_AMP * noise(seed ^ 0xC7D8EL, wx, wz, REGIONAL_WL, 2);
        if (regional < 0) {
            // 0080b：内陆基面降低后（92→76），−26 的区域洼地会压到海平面下成内陆积水斑。负向软饱和到"基面−66"深
            //（零点两侧斜率都为 1 → C1）
            double rLim = Math.max(0.5, base - 66);
            regional = -rLim * (1 - StrictMath.exp(regional / rLim));
        }
        double coastRise = smoothstep(0.58, 0.88, c);   // 离岸渐起（地壳值门控，同上）
        double hills = fine && coastRise > 0 ? HILL_AMP * perlinFbm(seed ^ 0x5B23FL, x, z, HILL_WL, 3) : 0;
        detail += land * (1 - 0.85 * sed) * (regional * smoothstep(0.55, 0.80, c) + hills * coastRise);
        double interior = land * smoothstep(1200, 3000, e1 == Double.MAX_VALUE ? 1e9 : e1) * coastRise * (1 - sed);
        if (interior > 0) {
            double band = suture;   // 0121 古造山带沿陆核瓣接缝（古缝合线）；原 λ9000 噪声零线带 bell(pn/0.30)
            if (band > 0) {
                detail += interior * PALEO_AMP * band * (0.7 + 0.6 * noise(seed ^ 0x9A2F1L, wx, wz, 2200, 2));
            }
        }
        return detail;
    }

    /** 0126 第 6 步克拉通 / 沉积盆地（从 eval 拆出，见调用处）：返回压低后的基面，{沉积, 克拉通, 克拉通高, 抬升, 克拉通基底} 写进 w.cs。 */
    private static double cratonSed(Work w, long seed, double wx, double wz, double core, double c, double mtn, double foreland,
                                    double passive, double land, double cvPt, double base) {
        // 0080d：克拉通高原（非洲/伊朗/蒙古/科罗拉多型）——大陆内部、远离板界与造山带的平顶高地，
        // 边缘 ~200 格陡坎（大断崖型）。1–2 km 的陆地应以高原为主，而不是被抬高的丘陵
        // 0121 范围由陆核深度决定（克拉通 = 大陆古老稳定核心，在大陆内部）：原范围是 λ11000 噪声斑块，与陆核深度无关（各深度区间均 4–8%）。
        // λ11000 场改为只调高度（0.25–1.2 倍）：克拉通有高有低（非洲高原 ~1000 m+、加拿大地盾 ~300 m），取决于地幔上涌（动力地形，未模拟 → 随机）
        // 克拉通基底范围 = 陆核内部 × 远离造山带与活动边界。λ11000 场 = 动力地形（地幔上涌/下沉，未模拟 → 随机）把它一分为二：
        // 抬升部分剥去盖层、露出地盾 = 克拉通高原（crat）；未抬升部分保留沉积盖层 = 地台平原（俄罗斯地台、北美内陆平原）→ 计入沉积盆地。
        // 两者之间的剥蚀边缘即内陆单面山崖（尼亚加拉断崖型）
        double cv = Double.isNaN(cvPt) ? noise(seed ^ 0xC8A70L, wx, wz, CRAT_WL, 2) : cvPt;
        // 0122 去掉"离板界 600→1800 格"渐变：克拉通不受现今板界距离约束（非洲、巴西克拉通直抵被动陆缘），活动带附近的地壳改造由"非造山带"处理；
        // 该渐变平行于近直线的板界，造出直线边缘（内陆断崖须整片排除，有崖边缘只剩 1–10%）
        double cratExt = smoothstep(CRAT_CORE_LO, CRAT_CORE_HI, core) * smoothstep(0.70, 0.90, c) * (1 - smoothstep(10, 60, mtn));
        double upl = smoothstep(CRAT_LO, CRAT_HI, cv);
        double crat = cratExt * upl, cratH = 0;
        if (crat > 0) cratH = crat * CRAT_H * (0.8 + 0.4 * (0.5 + 0.5 * noise(seed ^ 0xC8A71L, wx, wz, 6000, 1)));
        // 0121 沉积盆地按成因（原 λ7500 噪声斑块，与构造无关）：① 地台盖层（克拉通未抬升部分）；② 前陆盆地（造山带前方凹陷，恒河平原/磨拉石盆地）；
        // ③ 被动陆缘海岸平原（美国大西洋/墨西哥湾岸，离岸 ~100–300 格）
        double platform = cratExt * (1 - upl);
        double forelandB = smoothstep(1.0, 7.0, foreland);
        double coastal = passive * (1 - smoothstep(SED_COAST_LO, SED_COAST_HI, c));
        double sed = land * Math.max(platform, Math.max(forelandB, coastal)) * (1 - smoothstep(10, 90, mtn)) * (1 - crat);
        base -= sed * Math.max(0, base - SED_FLOOR);
        w.cs[0] = sed; w.cs[1] = crat; w.cs[2] = cratH; w.cs[3] = upl; w.cs[4] = cratExt;
        return base;
    }

    /** 诊断输出（探针用，生产路径传 null）。 */
    static final class Diag {
        long plate;
        boolean plateCont;
        int kind = -1;
        int hotspot;   // 1 = 处于热点火山体内
        double e1 = Double.MAX_VALUE, e2 = Double.MAX_VALUE;
        double crust, base, tect, detail, mountain;
        double dome, domeW;   // 0081b 克拉通穹隆高度 / 权重
        double rift;          // 0081d 裂谷深度（格，≥0；断层崖用）
        double core;          // 0121 陆核深度（陆核形状场，中心 ~1、海岸 ~0）
        double vbx, vbz;      // 0082 混合板块速度（火山链规范中心用）
        double side;   // 主导边界的有向坐标（仰冲/陆壳侧为正）
        double fold;   // 褶皱带高度增量
        double hd, br, hillProv;   // 压扭平行山系 / 盆岭 / 丘陵省 权重
        double plateau, hillRel, conv, basinRange, crat, sed;
    }

    // ===== 细胞与板块 =====

    private static final int FINE_N = (2 * FINE_SEARCH + 1) * (2 * FINE_SEARCH + 1);
    private static final int MAX_PLATES = 24;

    /** 细胞：位置 + 所属板块。 */
    private static final class Fine {
        double x, z;
        long plate;
        double[] pr;   // 板块记录
    }

    /** 板块记录下标。 */
    private static final int PR_CX = 0, PR_CZ = 1, PR_W = 2, PR_POLE_X = 3, PR_POLE_Z = 4, PR_OMEGA = 5,
        PR_AGE = 6, PR_CONT = 7;

    /** 细胞块：13×13 邻域细胞 + 块内板块表（只随块坐标变化）。 */
    private static final class Block {
        boolean valid;
        long seed, gx, gz;
        final Fine[] fine = new Fine[FINE_N];
        final double[] fx = new double[FINE_N], fz = new double[FINE_N];   // 连续存放（距离热循环）
        final int[] fineB = new int[FINE_N];          // 细胞 → 块内板块下标
        final long[] bPid = new long[FINE_N];
        final double[][] bPr = new double[FINE_N][];
        int bn;
    }

    /** 古陆核块：5×5 格点的全部瓣（连续数组）。 */
    private static final class ContBlock {
        long key = Long.MIN_VALUE;
        int n;
        final double[] lx = new double[200], lz = new double[200], lr = new double[200];
        final double[] lc = new double[200], ls = new double[200], le = new double[200], lreach2 = new double[200];
        final double[] lk = new double[200], lref = new double[200];
        // 0080f：8×8 子格索引——每个子格列出影响半径与之相交的瓣（按原序号升序 → 求和顺序不变，结果逐位不变）
        final int[][] sub = new int[SUB * SUB][];   // 按需建立（随机访问时只建用到的子格）
        final int[] subLen = new int[SUB * SUB];
        long gx0, gz0;
        final boolean[] lsea = new boolean[200];
    }

    private static final int CB_WAYS = 8;
    private static final int SUB = 8;

    /** 单次求值的工作区（线程本地复用）。 */
    private static final class Work {
        long arcCell = Long.MIN_VALUE;   // 0082 岛弧火山站点线程内缓存（当前 1000 格格子）
        double[][] arcSites;
        final Block[] blocks = new Block[16];
        final double[] d = new double[FINE_N];
        final int[] activeK = new int[FINE_N];
        final double[] fd = new double[1];
        final double[] sc = new double[2];
        final double[] pairE = new double[MAX_PLATES * (MAX_PLATES - 1) / 2];
        double mtn, plateau, trench, ridge, rift, shoulder, transform, dCrust, foreland, forearc;
        double fold, hdW, brAcc, brW, mgx, mgz, axC, axS, axN;
        double e1, e2, cvPt, bestW, bestSide;
        int bestKind;
        final double[] bD = new double[FINE_N];
        final int[] bSlot = new int[FINE_N];
        final double[] bS = new double[FINE_N];
        final double[] lobeV = new double[200];
        // 候选板块
        final long[] pid = new long[MAX_PLATES];
        final double[][] pr = new double[MAX_PLATES][];
        final double[] dP = new double[MAX_PLATES], delta = new double[MAX_PLATES];
        final double[] gx = new double[MAX_PLATES], gz = new double[MAX_PLATES], gw = new double[MAX_PLATES];
        final double[] vx = new double[MAX_PLATES], vz = new double[MAX_PLATES];
        final double[] crust = new double[MAX_PLATES];
        final double[] fRaw = new double[MAX_PLATES], om = new double[MAX_PLATES];   // 陆核场原值 / 地壳混合权
        final double[] gapRaw = new double[MAX_PLATES], secRaw = new double[MAX_PLATES];
        final double[] cs = new double[5];   // 0126 cratonSed 输出   // 0121 最大瓣与次大瓣之差 / 次大瓣值（古缝合线）
        double lastGap, lastSec;
        final boolean[] cont = new boolean[MAX_PLATES], crustDone = new boolean[MAX_PLATES];
        final ContBlock[] cblk = new ContBlock[CB_WAYS];
        int cbNext;
        // 参数缓存（键含种子 → 换种子自动失效；纯函数记忆，不影响结果）
        final long[] memoX = new long[MEMO], memoZ = new long[MEMO], memoSeed = new long[MEMO];
        final double[] memoH = new double[MEMO];
        final long[] memoX2 = new long[MEMO], memoZ2 = new long[MEMO], memoSeed2 = new long[MEMO];
        final double[] memoH2 = new double[MEMO];
        final long[] hsKey = new long[HS_CACHE];
        final double[][] hsVal = new double[HS_CACHE][];
        final long[] fineKeyC = new long[SITE_CACHE];
        final Fine[] fineVal = new Fine[SITE_CACHE];
        final long[] plateKeyC = new long[SITE_CACHE];
        final double[][] plateVal = new double[SITE_CACHE][];
        final long[] contKeyC = new long[SITE_CACHE];
        final double[][] contVal = new double[SITE_CACHE][];
        Work() {
            for (int q = 0; q < blocks.length; q++) blocks[q] = new Block();
            java.util.Arrays.fill(fineKeyC, Long.MIN_VALUE);
            java.util.Arrays.fill(hsKey, Long.MIN_VALUE);
            java.util.Arrays.fill(memoSeed, Long.MIN_VALUE);
            java.util.Arrays.fill(memoSeed2, Long.MIN_VALUE);
            for (int q = 0; q < CB_WAYS; q++) cblk[q] = new ContBlock();
            java.util.Arrays.fill(plateKeyC, Long.MIN_VALUE);
            java.util.Arrays.fill(contKeyC, Long.MIN_VALUE);
        }
    }

    private static final int SITE_CACHE = 8192;   // 2 路组相联
    /** 权重截断：低于此值的混合项不求值（归一后高程误差 < 1e-5×幅度）。 */
    private static final double NEGLIGIBLE = 1e-5;
    private static final double CRUST_SKIP = CRUST_TAU * 11.6;   // exp(−11.6) ≈ 1e-5

    /** 候选板块在查询点携带的地壳（大陆漂移：按板块在此处的速度回溯取样；按需计算并记忆）。 */
    private static double candCrust(Work w, long seed, int a, double wx, double wz, double coastN) {
        if (w.crustDone[a]) return w.crust[a];
        double fx = wx - DRIFT * w.vx[a], fz = wz - DRIFT * w.vz[a];
        double f = pangaea(w, seed, fx, fz, 0.0) - PANGAEA_THRESHOLD;
        w.fRaw[a] = f;
        w.gapRaw[a] = w.lastGap;
        w.secRaw[a] = w.lastSec;
        w.crust[a] = smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, f + coastN);
        w.cont[a] = f > 0;
        w.crustDone[a] = true;
        return w.crust[a];
    }

    /** 候选板块 a 若位于 (x,z) 时携带的地壳（不记忆；前陆褶皱回溯取样用）。 */
    private static double crustAt(Work w, long seed, int a, double x, double z, double coastN) {
        double f = pangaea(w, seed, x - DRIFT * w.vx[a], z - DRIFT * w.vz[a], 0.0) - PANGAEA_THRESHOLD;
        return smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, f + coastN);
    }

    /** 板块记录（缓存）：{cx, cz, 加性权重, 欧拉极 x/z, 角速度, 洋壳年龄 0..1, 陆块板 0/1}。 */
    private static double[] plateRecord(Work w, long seed, long id, double cx, double cz, double weight, boolean micro) {
        long key = mix(seed ^ 0x9EC0DL, id);
        int slot = (int) (key & (SITE_CACHE - 2));
        if (w.plateKeyC[slot] == key) return w.plateVal[slot];
        if (w.plateKeyC[slot + 1] == key) return w.plateVal[slot + 1];
        // 陆块板 = 板心在陆上，或携带了某个陆核（陆核中心归本板）。只看板心会把"背着大陆、板心在洋里"
        // 的板当成洋板：快速冲向最近的大陆（往往就是自己背着的那块），陆-陆碰撞被系统性高估
        double cont = pangaea(w, seed, cx, cz, 0.0) - PANGAEA_THRESHOLD > 0 || carriesCore(w, seed, id, cx, cz) ? 1 : 0;
        double sp = lerp(SPEED_MIN, SPEED_MAX, hash01(seed, id, 22)) * (cont > 0 ? CONT_PLATE_SLOW : 1.0);
        double rp = lerp(POLE_DIST_MIN, POLE_DIST_MAX, hash01(seed, id, 24)) * PLATE_GRID;
        double sgn = hash01(seed, id, 25) < 0.5 ? -1 : 1;
        double pa, omega;
        // 0080d：约 30% 的陆块板是"被板片拖拽型"（印度/澳洲型：板块大半是洋壳，前缘俯冲拖着大陆走）——
        // 以近洋板速度冲向最近的另一块大陆 → 少数快速陆-陆碰撞（喜马拉雅 + 青藏高原）。其余陆块板慢、方向随机
        boolean dragged = cont > 0 && hash01(seed, id, 27) < DRAGGED_PROB;
        double[] dir = cont > 0 ? (dragged ? nearestOtherContinentDir(w, seed, id, cx, cz) : null)
            : nearestContinentDir(w, seed, cx, cz);
        if (dir != null) {
            // 离俯冲大陆越近的洋板被板片拉得越快 → 同向运动的相邻洋板彼此拉开（洋脊/转换），而不是相互挤压出洋内岛弧
            sp = dragged ? lerp(DRAGGED_SPEED_MIN, SPEED_MAX, hash01(seed, id, 22))
                : lerp(SPEED_MAX, OCEAN_SPEED_FAR, smoothstep(0, OCEAN_SPEED_DIST, dir[2])) * lerp(0.85, 1.0, hash01(seed, id, 22));
            // 洋板：板心速度指向最近的大陆（板片在大陆边缘俯冲、拖着洋板走）→ 两块大陆之间的洋板背向分开，
            // 洋中脊落在洋盆中线、连成网；俯冲带集中在大洋边缘（环太平洋型），洋内岛弧变少。
            double dx = dir[0], dz = dir[1];
            double dev = 0.5 * (hash01(seed, id, 23) - 0.5);   // ±14° 偏差
            double cd = StrictMath.cos(dev), sd = StrictMath.sin(dev);
            double ex = dx * cd - dz * sd, ez = dx * sd + dz * cd;
            // pole = c + rp·sgn·rot90(e)，rot90(a,b)=(−b,a)；v(c) = ω·rot90(c − pole) = ω·rp·sgn·e → ω = sgn·sp/rp
            pa = StrictMath.atan2(sgn * ex, -sgn * ez);
            omega = sgn * sp / rp;
        } else {
            pa = 2 * Math.PI * hash01(seed, id, 23);
            omega = sgn * sp / rp;
        }
        double age = micro ? 0.2 * hash01(seed, id, 26)
            : 0.55 * hash01(seed, id, 26) + 0.45 * Math.min(1.0, weight / (PLATE_WEIGHT_MAX * PLATE_GRID));
        double[] v = {cx, cz, weight, cx + rp * StrictMath.cos(pa), cz + rp * StrictMath.sin(pa), omega, age, cont};
        if (w.plateKeyC[slot] != Long.MIN_VALUE) {   // 旧条目降到第二路（近似 LRU）
            w.plateKeyC[slot + 1] = w.plateKeyC[slot];
            w.plateVal[slot + 1] = w.plateVal[slot];
        }
        w.plateKeyC[slot] = key;
        w.plateVal[slot] = v;
        return v;
    }

    /** 离 (x,z) 最近、且不由板块 id 携带的陆核主瓣方向（被拖拽陆块板的碰撞目标）。 */
    private static double[] nearestOtherContinentDir(Work w, long seed, long id, double x, double z) {
        long gx0 = (long) Math.floor(x / PANGAEA_GRID), gz0 = (long) Math.floor(z / PANGAEA_GRID);
        double best = Double.MAX_VALUE, bx = 0, bz = 0;
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                double[] c = contSite(w, seed, gx, gz);
                if (c.length == 1 || plateIdAt(seed, c[0], c[1]) == id) continue;
                double dx = c[0] - x, dz = c[1] - z;
                double dl = Math.sqrt(dx * dx + dz * dz);
                if (dl - c[2] < best && dl > 1) { best = dl - c[2]; bx = dx / dl; bz = dz / dl; }
            }
        }
        return best == Double.MAX_VALUE ? null : new double[] {bx, bz, best};
    }

    /** 板块 id 是否携带某个陆核（陆核主瓣中心按归板规则落在此板）。 */
    private static boolean carriesCore(Work w, long seed, long id, double x, double z) {
        long gx0 = (long) Math.floor(x / PANGAEA_GRID), gz0 = (long) Math.floor(z / PANGAEA_GRID);
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                double[] c = contSite(w, seed, gx, gz);
                if (c.length == 1) continue;
                if (plateIdAt(seed, c[0], c[1]) == id) return true;
            }
        }
        return false;
    }

    /** 点 (x,z) 所在板块 id（与 assignPlate 相同的规则，但不建板块记录——避免递归）。 */
    private static long plateIdAt(long seed, double x, double z) {
        double best = Double.MAX_VALUE;
        long bid = 0;
        long gx0 = (long) Math.floor(x / PLATE_GRID), gz0 = (long) Math.floor(z / PLATE_GRID);
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                long id = mix(mix(seed ^ 0x91A7EL, gx), gz);
                double cx = (gx + 0.5 + PLATE_JITTER * (hash01(seed, id, 11) - 0.5)) * PLATE_GRID;
                double cz = (gz + 0.5 + PLATE_JITTER * (hash01(seed, id, 12) - 0.5)) * PLATE_GRID;
                double u = hash01(seed, id, 13);
                double c = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz)) - PLATE_WEIGHT_MAX * PLATE_GRID * u * u * u;
                if (c < best) { best = c; bid = id; }
            }
        }
        long mx0 = (long) Math.floor(x / MICRO_GRID), mz0 = (long) Math.floor(z / MICRO_GRID);
        for (long gz = mz0 - 1; gz <= mz0 + 1; gz++) {
            for (long gx = mx0 - 1; gx <= mx0 + 1; gx++) {
                long id = mix(mix(seed ^ 0x3C40EL, gx), gz);
                if (hash01(seed, id, 10) >= MICRO_PROB) continue;
                double cx = (gx + 0.5 + 0.8 * (hash01(seed, id, 11) - 0.5)) * MICRO_GRID;
                double cz = (gz + 0.5 + 0.8 * (hash01(seed, id, 12) - 0.5)) * MICRO_GRID;
                double c = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz)) - MICRO_WEIGHT;
                if (c < best) { best = c; bid = id; }
            }
        }
        return bid;
    }

    /** 离 (x,z) 最近的大陆瓣（按 欧氏距离 − 半径）方向单位矢量；周围无大陆返回 null。 */
    private static double[] nearestContinentDir(Work w, long seed, double x, double z) {
        long gx0 = (long) Math.floor(x / PANGAEA_GRID), gz0 = (long) Math.floor(z / PANGAEA_GRID);
        double best = Double.MAX_VALUE, bx = 0, bz = 0;
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                double[] c = contSite(w, seed, gx, gz);
                if (c.length == 1) continue;
                for (int o = 0; o < c.length; o += LOBE_STRIDE) {
                    if (c[o + 7] != 0) continue;
                    double dx = c[o] - x, dz = c[o + 1] - z;
                    double dl = Math.sqrt(dx * dx + dz * dz);
                    if (dl - c[o + 2] < best && dl > 1) { best = dl - c[o + 2]; bx = dx / dl; bz = dz / dl; }
                }
            }
        }
        return best == Double.MAX_VALUE ? null : new double[] {bx, bz, best};
    }

    /** 点 (x,z) 归哪块板：最近加权中心（巨板格点 + 微板块格点）。结果写入 f。 */
    private static void assignPlate(Work w, long seed, double x, double z, Fine f) {
        double best = Double.MAX_VALUE;
        long bid = 0;
        double bcx = 0, bcz = 0, bw = 0;
        boolean bmicro = false;
        long gx0 = (long) Math.floor(x / PLATE_GRID), gz0 = (long) Math.floor(z / PLATE_GRID);
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                long id = mix(mix(seed ^ 0x91A7EL, gx), gz);
                double cx = (gx + 0.5 + PLATE_JITTER * (hash01(seed, id, 11) - 0.5)) * PLATE_GRID;
                double cz = (gz + 0.5 + PLATE_JITTER * (hash01(seed, id, 12) - 0.5)) * PLATE_GRID;
                double u = hash01(seed, id, 13);
                double wt = PLATE_WEIGHT_MAX * PLATE_GRID * u * u * u;
                double c = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz)) - wt;
                if (c < best) { best = c; bid = id; bcx = cx; bcz = cz; bw = wt; bmicro = false; }
            }
        }
        long mx0 = (long) Math.floor(x / MICRO_GRID), mz0 = (long) Math.floor(z / MICRO_GRID);
        for (long gz = mz0 - 1; gz <= mz0 + 1; gz++) {
            for (long gx = mx0 - 1; gx <= mx0 + 1; gx++) {
                long id = mix(mix(seed ^ 0x3C40EL, gx), gz);
                if (hash01(seed, id, 10) >= MICRO_PROB) continue;
                double cx = (gx + 0.5 + 0.8 * (hash01(seed, id, 11) - 0.5)) * MICRO_GRID;
                double cz = (gz + 0.5 + 0.8 * (hash01(seed, id, 12) - 0.5)) * MICRO_GRID;
                double c = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz)) - MICRO_WEIGHT;
                if (c < best) { best = c; bid = id; bcx = cx; bcz = cz; bw = 0; bmicro = true; }
            }
        }
        f.plate = bid;
        f.pr = plateRecord(w, seed, bid, bcx, bcz, bw, bmicro);
    }

    /** 细胞（缓存）：位置 + 板块归属。未分裂的大陆整块归其主陆核所在的板（板界绕开大陆）。 */
    private static Fine fineSite(Work w, long seed, long gx, long gz) {
        long key = mix(mix(seed ^ 0xF1E5L, gx), gz);
        int slot = (int) (key & (SITE_CACHE - 2));
        if (w.fineKeyC[slot] == key) return w.fineVal[slot];
        if (w.fineKeyC[slot + 1] == key) return w.fineVal[slot + 1];
        Fine f = new Fine();
        f.x = (gx + 0.5 + FINE_JITTER * (hash01(seed, key, 1) - 0.5)) * FINE_GRID;
        f.z = (gz + 0.5 + FINE_JITTER * (hash01(seed, key, 2) - 0.5)) * FINE_GRID;
        double ax = f.x, az = f.z;
        double shape = PANGAEA_SHAPE * perlinFbm(seed ^ 0x9A27L, f.x, f.z, PANGAEA_SHAPE_WL, 3);
        double[] core = pangaeaCore(w, seed, f.x, f.z);
        if (core != null && core[0] + shape - PANGAEA_THRESHOLD > -CONT_ASSIGN_MARGIN
            && hash01(seed, mix(Double.doubleToLongBits(core[1]), Double.doubleToLongBits(core[2])), 77) >= CONT_SPLIT_PROB) {
            ax = core[1];   // 大陆整块：按主陆核中心归板
            az = core[2];
        }
        assignPlate(w, seed, ax, az, f);
        if (w.fineKeyC[slot] != Long.MIN_VALUE) {
            w.fineKeyC[slot + 1] = w.fineKeyC[slot];
            w.fineVal[slot + 1] = w.fineVal[slot];
        }
        w.fineKeyC[slot] = key;
        w.fineVal[slot] = f;
        return f;
    }

    /** 古陆核 {sx, sz, r, cos, sin, el}×瓣；无陆核返回 {NaN}（缓存）。 */
    private static double[] contSite(Work w, long seed, long gx, long gz) {
        long id = mix(gx * 0x2545F4914F6CDD1DL, gz ^ 0x9A26EAL);
        long key = mix(seed ^ 0x5EEDC0L, id);
        int slot = (int) (key & (SITE_CACHE - 2));
        if (w.contKeyC[slot] == key) return w.contVal[slot];
        if (w.contKeyC[slot + 1] == key) return w.contVal[slot + 1];
        if (w.contKeyC[slot] != Long.MIN_VALUE) {
            w.contKeyC[slot + 1] = w.contKeyC[slot];
            w.contVal[slot + 1] = w.contVal[slot];
        }
        double[] v;
        if (hash01(seed, id, 6) >= PANGAEA_EXIST) {
            v = new double[] {Double.NaN};
        } else {
            double sx = (gx + 0.5 + PANGAEA_JITTER * (hash01(seed, id, 1) - 0.5)) * PANGAEA_GRID;
            double sz = (gz + 0.5 + PANGAEA_JITTER * (hash01(seed, id, 2) - 0.5)) * PANGAEA_GRID;
            // 陆核聚合：同簇陆核向簇心靠拢 → 瓣互相重叠、拼成大陆块（欧亚+非洲、南北美型），簇间留出大洋
            long cgx = Math.floorDiv(gx, AGG_CELL), cgz = Math.floorDiv(gz, AGG_CELL);
            long cid = mix(mix(seed ^ 0xA66C1L, cgx), cgz);
            if (hash01(seed, cid, 1) < AGG_PROB) {
                double ccx = (cgx + 0.25 + 0.5 * hash01(seed, cid, 2)) * AGG_CELL * PANGAEA_GRID;
                double ccz = (cgz + 0.25 + 0.5 * hash01(seed, cid, 3)) * AGG_CELL * PANGAEA_GRID;
                double ddx = AGG_PULL * (ccx - sx), ddz = AGG_PULL * (ccz - sz);
                double dl = Math.sqrt(ddx * ddx + ddz * ddz), lim = AGG_MAX * PANGAEA_GRID;
                if (dl > lim) { ddx *= lim / dl; ddz *= lim / dl; }
                sx += ddx;
                sz += ddz;
            }
            double ur = hash01(seed, id, 3);
            double r = lerp(PANGAEA_R_MIN, PANGAEA_R_MAX, ur * ur) * PANGAEA_GRID;
            // 主瓣 + 2 个错开的副瓣（大陆由几块拼成）；每瓣可一端收尖（南美/非洲/印度型）；
            // 0–2 个细长半岛瓣从陆缘伸出（意大利/朝鲜/下加利福尼亚型）；0–1 个内海负瓣（黑海/波罗的海/哈德逊湾型）
            java.util.ArrayList<double[]> ls = new java.util.ArrayList<>();
            for (int l = 0; l <= PANGAEA_LOBES; l++) {
                double lx = sx, lz = sz, lr = r;
                if (l > 0) {
                    double la = 2 * Math.PI * hash01(seed, id, 50 + l);
                    double ld = lerp(PANGAEA_LOBE_DIST_MIN, PANGAEA_LOBE_DIST_MAX, hash01(seed, id, 60 + l)) * r;
                    lx += ld * StrictMath.cos(la);
                    lz += ld * StrictMath.sin(la);
                    lr = lerp(PANGAEA_LOBE_R_MIN, PANGAEA_LOBE_R_MAX, hash01(seed, id, 70 + l)) * r;
                }
                double ang = 2 * Math.PI * hash01(seed, id, 4 + 10 * l), el = lerp(0.6, 1.0, hash01(seed, id, 5 + 10 * l));
                double tk = PANGAEA_TAPER_MAX * hash01(seed, id, 8 + 10 * l);
                ls.add(new double[] {lx, lz, lr, StrictMath.cos(ang), StrictMath.sin(ang), el, tk, 0, r});
            }
            for (int pn = 0; pn < 2; pn++) {
                if (hash01(seed, id, 90 + pn) >= PEN_PROB) continue;
                double pa = 2 * Math.PI * hash01(seed, id, 92 + pn);
                double pr = lerp(PEN_R_MIN, PEN_R_MAX, hash01(seed, id, 94 + pn)) * r;
                double pel = lerp(PEN_EL_MIN, PEN_EL_MAX, hash01(seed, id, 96 + pn));
                double len = pr / pel;                                     // 沿轴半长
                double off = lerp(0.70, 0.95, hash01(seed, id, 98 + pn)) * r;   // 根部在陆缘附近
                double cx = sx + (off + 0.55 * len) * StrictMath.cos(pa), cz = sz + (off + 0.55 * len) * StrictMath.sin(pa);
                double ang = pa + 0.6 * (hash01(seed, id, 100 + pn) - 0.5);   // 半岛轴略偏离径向
                // 轴向 u 乘扁率 → 沿轴拉长；收尖朝外（+u 一端变窄）
                ls.add(new double[] {cx, cz, pr, StrictMath.cos(ang), StrictMath.sin(ang), pel, 0.55, 0, r});
            }
            if (hash01(seed, id, 110) < SEA_PROB) {
                double qa = 2 * Math.PI * hash01(seed, id, 111);
                double qd = lerp(0.45, 0.95, hash01(seed, id, 112)) * r;   // 偏陆缘：常与外海相通成大海湾
                double qr = lerp(SEA_R_MIN, SEA_R_MAX, hash01(seed, id, 113)) * r;
                double qang = 2 * Math.PI * hash01(seed, id, 114), qel = lerp(0.55, 1.0, hash01(seed, id, 115));
                ls.add(new double[] {sx + qd * StrictMath.cos(qa), sz + qd * StrictMath.sin(qa), qr,
                    StrictMath.cos(qang), StrictMath.sin(qang), qel, 0, 1, r});
            }
            v = new double[LOBE_STRIDE * ls.size()];
            for (int l = 0; l < ls.size(); l++) System.arraycopy(ls.get(l), 0, v, LOBE_STRIDE * l, LOBE_STRIDE);
        }
        w.contKeyC[slot] = key;
        w.contVal[slot] = v;
        return v;
    }

    private static final ThreadLocal<Work> WORK = ThreadLocal.withInitial(Work::new);
    private static final ThreadLocal<Work> WORK_NESTED = ThreadLocal.withInitial(Work::new);
    private static final ThreadLocal<boolean[]> ARC_GUARD = ThreadLocal.withInitial(() -> new boolean[1]);
    private static final ThreadLocal<Work> WORK_CAL = ThreadLocal.withInitial(Work::new);
    private static final ThreadLocal<boolean[]> CAL_GUARD = ThreadLocal.withInitial(() -> new boolean[1]);

    // ===== 核心求值 =====

    private static double eval(long seed, double x, double z, Diag diag, boolean fine) {
        // 1. 板块域扭曲（三层，幅度递减；最短波 ≪ 山带宽）
        double wx = x + WARP_A_AMP * noise(seed ^ 0xA0FA1L, x, z, WARP_A_WL, 2)
            + WARP_B_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_B_WL, 2)
            + WARP_C_AMP * noise(seed ^ 0xA2C11L, x, z, WARP_C_WL, 1);
        double wz = z + WARP_A_AMP * noise(seed ^ 0xA1EB2L, x, z, WARP_A_WL, 2)
            + WARP_B_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_B_WL, 2)
            + WARP_C_AMP * noise(seed ^ 0xA3D07L, x, z, WARP_C_WL, 1);

        // 2. 邻域细胞（块缓存）与距离
        Work w = CAL_GUARD.get()[0] ? WORK_CAL.get() : ARC_GUARD.get()[0] ? WORK_NESTED.get() : WORK.get();   // 0082：岛弧火山选址的嵌套求值用独立缓存；0124 破火山口地质另一份
        long gx0 = (long) Math.floor(wx / FINE_GRID), gz0 = (long) Math.floor(wz / FINE_GRID);
        // 细胞块：4×4 直接映射缓存（水文/气候按粗网格查询时跨块来回跳，覆盖整个 floodTile 窗口）
        int bslot = (((int) gx0 & 3) << 2) | ((int) gz0 & 3);
        Block B = w.blocks[bslot];
        if (!B.valid || B.seed != seed || B.gx != gx0 || B.gz != gz0) {
            int k = 0;
            B.bn = 0;
            for (long gz = gz0 - FINE_SEARCH; gz <= gz0 + FINE_SEARCH; gz++) {
                for (long gx = gx0 - FINE_SEARCH; gx <= gx0 + FINE_SEARCH; gx++) {
                    Fine f = fineSite(w, seed, gx, gz);
                    B.fine[k] = f;
                    B.fx[k] = f.x;
                    B.fz[k] = f.z;
                    int b = 0;   // 块内板块下标（每块只查一次，查询时免线性查找）
                    while (b < B.bn && B.bPid[b] != f.plate) b++;
                    if (b == B.bn) { B.bPid[b] = f.plate; B.bPr[b] = f.pr; B.bn++; }
                    B.fineB[k] = b;
                    k++;
                }
            }
            B.seed = seed;
            B.gx = gx0;
            B.gz = gz0;
            B.valid = true;
        }
        // 最近细胞必在中心 5×5 内（抖动 0.45 格距 → 最近距离 ≤ 1.34 格距）；先求 dmin，
        // 其余细胞超出 dmin + 2·E_CUT + NORMAL_REACH 的不开方（记为 +∞，后续判据都会跳过它）
        double dmin2 = Double.MAX_VALUE;
        int imin = 0;
        int bw = 2 * FINE_SEARCH + 1;
        for (int r = FINE_SEARCH - 2; r <= FINE_SEARCH + 2; r++) {
            for (int c = FINE_SEARCH - 2; c <= FINE_SEARCH + 2; c++) {
                int k = r * bw + c;
                double ddx = wx - B.fx[k], ddz = wz - B.fz[k];
                double q2 = ddx * ddx + ddz * ddz;
                if (q2 < dmin2) { dmin2 = q2; imin = k; }
            }
        }
        double dmin = Math.sqrt(dmin2);
        double far = dmin + 2 * E_CUT + NORMAL_REACH, far2 = far * far;
        double sAll = 0, softLim = dmin + SOFT_D;
        for (int b = 0; b < B.bn; b++) { w.bD[b] = Double.MAX_VALUE; w.bSlot[b] = -1; w.bS[b] = 0; }
        int na = 0;
        for (int k = 0; k < FINE_N; k++) {   // 一遍：距离 + 板块硬最小 + 全局软最小项
            double ddx = wx - B.fx[k], ddz = wz - B.fz[k];
            double q2 = ddx * ddx + ddz * ddz;
            if (q2 >= far2) continue;
            double d = Math.sqrt(q2);
            w.d[k] = d;
            w.activeK[na++] = k;
            int b = B.fineB[k];
            if (d < w.bD[b]) w.bD[b] = d;
            if (d < softLim) sAll += softTerm(d - dmin, SOFT_D);
        }
        double dminHard = dmin;
        dmin = softMinFinish(dmin, sAll, SOFT_D);   // C1：最近细胞交替处坡度不折

        // 3. 细胞并板：板块距离 d_P = min（板内细胞），板界 = {d_P = d_Q}（细胞边拼成的折线）
        double lim = dminHard + 2 * E_CUT;
        for (int i = 0; i < na; i++) {
            int k = w.activeK[i], b = B.fineB[k];
            double t = w.d[k] - w.bD[b];
            if (t < SOFT_D) w.bS[b] += softTerm(t, SOFT_D);
        }
        int m = 0;
        for (int b = 0; b < B.bn; b++) {   // 候选 = d_P < lim 的板块（按块内顺序 → 与查询历史无关）
            if (w.bD[b] >= lim || m == MAX_PLATES) continue;
            w.pid[m] = B.bPid[b]; w.pr[m] = B.bPr[b];
            w.dP[m] = softMinFinish(w.bD[b], w.bS[b], SOFT_D);   // 板块距离软最小（板内细胞交替处 C1）
            w.bSlot[b] = m;
            m++;
        }
        // 板块距离梯度（软最小：细胞拐角处连续转向）→ 局部边界法向。
        // 权重在 NORMAL_REACH 内渐隐到 0；窗口覆盖 lim + NORMAL_REACH，细胞进出窗口不跳。
        for (int a = 0; a < m; a++) { w.gx[a] = 0; w.gz[a] = 0; w.gw[a] = 0; }
        for (int i = 0; i < na; i++) {
            int k = w.activeK[i], a = w.bSlot[B.fineB[k]];
            if (a < 0) continue;
            double dk = w.d[k], dd = Math.max(0, dk - w.dP[a]);
            if (dd >= NORMAL_REACH) continue;
            double t1 = 1 - dd / NORMAL_REACH;
            double q = t1 * t1 * t1;   // 软最小核 (1−t)³：C1 归零，纯算术（比 exp 快且位精确）
            // 软化单位矢量 (x−s)/√(d²+ε²)：细胞中心处方向无定义，硬归一会在穿过中心时翻转 180°
            //（实测 seed 42 (−9696,−971) 单格 109 格墙）；软化后在中心连续归零
            double inv = q / Math.sqrt(dk * dk + NORMAL_EPS * NORMAL_EPS);
            w.gx[a] += inv * (wx - B.fx[k]);
            w.gz[a] += inv * (wz - B.fz[k]);
            w.gw[a] += q;
        }
        for (int a = 0; a < m; a++) {
            if (w.gw[a] > 0) { w.gx[a] /= w.gw[a]; w.gz[a] /= w.gw[a]; }
            w.delta[a] = (w.dP[a] - dmin) * 0.5;
            double[] pr = w.pr[a];
            // 欧拉极刚体旋转：v = ω × (x − pole)
            w.vx[a] = -pr[PR_OMEGA] * (wz - pr[PR_POLE_Z]);
            w.vz[a] = pr[PR_OMEGA] * (wx - pr[PR_POLE_X]);
            w.crustDone[a] = false;
        }
        double coastN = PANGAEA_SHAPE * perlinFbm(seed ^ 0x9A27L, wx, wz, PANGAEA_SHAPE_WL, PANGAEA_SHAPE_OCT);

        // 4. 地壳软划分（板界处两侧陆核混合）+ 混合速度（热点链用）
        double crust = 0, cw = 0, vbx = 0, vbz = 0, core = 0, gap = 0, sec = 0;
        for (int a = 0; a < m; a++) {
            w.om[a] = 0;
            if (w.delta[a] - CRUST_JITTER > CRUST_SKIP) continue;   // exp(−(δ+jit)/τ) < 1e-5
            double jit = CRUST_JITTER * noise(mix(seed, w.pid[a]), wx, wz, CRUST_JITTER_WL, 2);
            double om = StrictMath.exp(-(w.delta[a] + jit) / CRUST_TAU);
            if (om < NEGLIGIBLE) continue;
            w.om[a] = om;
            crust += om * candCrust(w, seed, a, wx, wz, coastN);
            core += om * w.fRaw[a];   // 0121 陆核深度（陆核形状场 1−r/R，中心 ~1、海岸 ~0）——克拉通 = 大陆古老核心
            gap += om * w.gapRaw[a];
            sec += om * w.secRaw[a];
            vbx += om * w.vx[a];
            vbz += om * w.vz[a];
            cw += om;
        }
        crust /= cw;
        core /= cw;
        gap /= cw;
        sec /= cw;
        // 0121 古缝合带：两陆核瓣接缝（差小、次大瓣也在陆内）。窄带 = 古造山带残山，宽带 = 两侧丘陵省
        double suture = bell(gap / SUTURE_W) * smoothstep(0.0, 0.15, sec);
        double sutureWide = bell(gap / (SUTURE_WIDE * SUTURE_W)) * smoothstep(0.0, 0.15, sec);
        vbx /= cw;
        vbz /= cw;
        if (diag != null) { diag.vbx = vbx; diag.vbz = vbz; }

        // 5. 板块对边界作用（软最小加权，全部连续）
        evalPairs(w, seed, wx, wz, coastN, m, diag);

        // 6. 地壳 → 基面
        return evalRelief(w, seed, x, z, wx, wz, B, imin, coastN, vbx, vbz, crust, cw, core, suture, sutureWide, m, diag, fine);
    }

    /** 0132 §5 板块对边界作用独立方法：与 eval/evalRelief 拆开，确保三者字节码均远小于 JIT 内联与编译上限。 */
    private static void evalPairs(Work w, long seed, double wx, double wz, double coastN, int m, Diag diag) {
        int np = 0;
        double e1 = Double.MAX_VALUE, e2 = Double.MAX_VALUE;
        for (int a = 0; a < m; a++) {
            for (int b = a + 1; b < m; b++) {
                double e = softMax(w.delta[a], w.delta[b], SOFT_E);
                w.pairE[np++] = e;
                if (e < e1) { e2 = e1; e1 = e; } else if (e < e2) { e2 = e; }
            }
        }
        if (e1 != Double.MAX_VALUE) {   // e1 软最小（τ 随 e1 变，硬最小会在最近边界交替处留折痕）
            double se = 0;
            for (int p = 0; p < np; p++) {
                se += softTerm(w.pairE[p] - e1, SOFT_E);
            }
            e1 = Math.max(0, softMinFinish(e1, se, SOFT_E));
        }
        w.e1 = e1;
        w.e2 = e2;
        double tau = PAIR_TAU0 + PAIR_TAU_K * (e1 == Double.MAX_VALUE ? 0 : e1);
        double openJit = Double.NaN;   // 按需（只有快速离散边界用）
        double cvPt = Double.NaN;      // 0125 动力地形场（按需；褶皱盖层与第 6 步克拉通共用）
        double strikeVar = CONV_STRIKE_VAR * noise(seed ^ 0x5A1E7L, wx, wz, CONV_STRIKE_WL, 2);
        double sumW = 0;
        double forearc = 0;   // 0080d：弧前陡坡（活动陆缘陆架窄）
        double mtn = 0, plateau = 0, trench = 0, ridge = 0, rift = 0, shoulder = 0, transform = 0, dCrust = 0, foreland = 0;
        double bestW = 0, bestSide = 0;
        int bestKind = -1;
        double mgx = 0, mgz = 0;   // 山体包络的坡度矢量（解析：Σ dpm/ds · ∇s），侵蚀沟谷的起始坡向
        double axC = 0, axS = 0, axN = 0;   // 板界法向的倍角轴（按山体加权）——坡度为 0 的主脊上沟谷的备用走向
        double fold = 0;           // 褶皱冲断带
        double hdW = 0, brAcc = 0, brW = 0;   // 压扭平行山系权重 / 盆岭起伏 / 盆岭权重
        double hdWl = Double.NaN, hdPh = 0, brPh = 0, brSeg = 0;   // 按需
        double[] fd = w.fd;
        int pIdx = 0;
        for (int a = 0; a < m; a++) {
            for (int b = a + 1; b < m; b++) {
                double e = w.pairE[pIdx++];   // C1（硬 max 在两侧距离相等处折）
                double fade = 1.0 - smoothstep(0.6 * E_CUT, E_CUT, e);
                if (fade <= 0) continue;
                double wt = StrictMath.exp(-(e - e1) / tau) * fade;
                sumW += wt;
                if (wt < NEGLIGIBLE) continue;   // 归一后贡献 < 1e-5×幅度，省去地壳求值
                // 规范方向：A = id 较小者（两侧求值得到同一对、同一方向）
                int ia = a, ib = b;
                if (w.pid[ia] > w.pid[ib]) { ia = b; ib = a; }
                long pairKey = mix(w.pid[ia], w.pid[ib]);
                // 局部法向 A→B：∇d_A − ∇d_B（细胞边垂线，随板界折线逐段转向；退化处不归一 → 连续）
                double nx = w.gx[ia] - w.gx[ib], nz = w.gz[ia] - w.gz[ib];
                double nl = Math.sqrt(nx * nx + nz * nz + 0.25);   // 退化处不归一（光滑版 max(0.5,|n|)）
                nx /= nl; nz /= nl;
                double rvx = w.vx[ia] - w.vx[ib], rvz = w.vz[ia] - w.vz[ib];
                double conv = rvx * nx + rvz * nz + strikeVar;        // >0 汇聚
                double shear = Math.abs(rvx * nz - rvz * nx);
                double sA = (w.dP[ib] - w.dP[ia]) * 0.5;                // A 侧为正的边界坐标
                double cA = smoothstep(0.20, 0.75, candCrust(w, seed, ia, wx, wz, coastN));   // 两侧陆性（连续）
                double cB = smoothstep(0.20, 0.75, candCrust(w, seed, ib, wx, wz, coastN));
                double convW = smoothstep(0.05, 0.45, conv);
                double divA = Math.max(0, -conv);
                double divW = smoothstep(0.05, 0.35, divA);
                double open = smoothstep(0.35, 0.85, divA);

                double wColl = convW * cA * cB;
                double wAndesA = convW * cA * (1 - cB);                 // B 洋壳俯冲到 A 陆壳下
                double wAndesB = convW * cB * (1 - cA);
                // 洋-洋俯冲要更强的汇聚才启动（俯冲起始阻力；慢速汇聚在洋底只是弥散变形）
                double wArc = smoothstep(ARC_CONV_LO, ARC_CONV_HI, conv) * (1 - cA) * (1 - cB);
                double wRift = divW * (1 - open) * cA * cB;
                double wOpen = divW * open;
                double wRidge = divW;
                double wTrans = smoothstep(0.3, 0.8, shear) * (1 - convW) * (1 - divW);

                double pm = 0, pmD = 0, pp = 0, ppD = 0, pt = 0, pr = 0, pg = 0, pgs = 0, px = 0, pc = 0, pf = 0;
                double pfold = 0, phd = 0, pbr = 0, pbrW = 0, pfa = 0;
                // 褶皱冲断带只在强汇聚造山带前发育（弱汇聚边界前没有山，也不该有前陆褶皱）
                // 0080：陆块板变慢后陆陆汇聚多在 0.2–0.6；褶皱冲断带在中等汇聚下就普遍发育（扎格罗斯/侏罗/谷岭区）
                double orogeny = smoothstep(0.18, 0.5, conv) * smoothstep(0.4, 0.9, convW);
                // 0125 褶皱发育度由地质决定（原 hash(pairKey,130) 板块对属性、约三成造山带发育，与前陆是什么岩石无关）：
                // 薄皮褶皱冲断带要前陆有厚沉积盖层（滑脱面在盖层底部的软岩/膏盐里）——扎格罗斯（阿拉伯被动陆缘 10 km+ 盖层）、侏罗山、
                // 次安第斯玻利维亚段（厚古生界）发育；前陆是出露的地盾时（印度地盾南缘、加拿大地盾）不发育、只有基底卷入的断块。
                // 盖层厚度 = 本点（前陆/后陆）动力地形场 cv（λ11000，0121 克拉通高原/地台的同一场）：下沉区保留厚盖层，抬升区剥露基底；
                // 缩短量 = 汇聚 + 走滑分量（斜向汇聚总相对位移大、楔体宽：扎格罗斯、次安第斯弯段）。沿走向随 cv 分段（同一造山带有的段发育、有的段不发育）
                double foldDev = 0;
                if (orogeny > 0) {
                    if (Double.isNaN(cvPt)) cvPt = noise(seed ^ 0xC8A70L, wx, wz, CRAT_WL, 2);
                    double cover = 1 - smoothstep(FOLD_CV_LO, FOLD_CV_HI, cvPt);
                    double rate = smoothstep(FOLD_RATE_LO, FOLD_RATE_HI, conv + FOLD_OBL * shear);
                    foldDev = smoothstep(FOLD_DEV_LO, FOLD_DEV_HI, cover * lerp(FOLD_RATE_BASE, 1.0, rate));
                }
                double strength = -1, platDev = -1, collUnderA = 0, arcUnderA = 0;
                if (wColl > 0 || convW * Math.max(cA, cB) > 0) {
                    // 造山高度随汇聚速率（0080：下限 0.65→0.35——慢速/弱汇聚只成低山，喜马拉雅级只在快速汇聚处）
                    strength = lerp(STRENGTH_MIN, 1.0, smoothstep(0.15, 0.9, conv));
                    // 高原发育度（板块对属性：青藏/阿尔蒂普拉诺是少数，大多数造山带背后不是 4000 m 高原）
                    // 0080d：快速汇聚的碰撞必然隆起高原（印度-亚洲 → 青藏）；地球 >4000 m 的陆地主要就是这类高原
                    platDev = 1 - (1 - smoothstep(PLATEAU_PROB_LO, PLATEAU_PROB_HI, hash01(seed, pairKey, 103)))
                        * (1 - smoothstep(0.50, 0.90, conv));
                    // 俯冲极性（连续加权，不翻面）：碰撞 = 向对方推进更快的一侧下插（印度板块型）。
                    collUnderA = smoothstep(-0.25, 0.25, pairPush(w.pr[ia], w.pr[ib]));
                    double hc = lerp(COLL_H_MIN, COLL_H_MAX, hash01(seed, pairKey, 102)) * strength
                        * (1 + MAJOR_K * smoothstep(MAJOR_CONV_LO, MAJOR_CONV_HI, conv));   // 0087 主造山带：快速陆陆碰撞（印度—亚洲型）加高
                    for (int side = 0; side < 2; side++) {
                        double sw = side == 0 ? 1 - collUnderA : collUnderA;   // side0：A 仰冲
                        if (sw <= 0) continue;
                        double s = side == 0 ? sA : -sA;                         // 仰冲侧为正
                        double ww = wColl * sw;
                        // 前陆褶皱：查询点在俯冲侧板内 650–1900 格，仰冲板的陆壳在这里往往"不存在"（大陆没延伸到这），
                        // cA·cB 会把褶皱带整个抹掉。改用 俯冲侧此处陆壳 × 仰冲侧在板界内 300 格处的陆壳
                        if (foldDev > 0 && orogeny > 0 && -s > FOLD_COLL_IN) {
                            double t = -s;
                            double band = smoothstep(FOLD_COLL_IN, FOLD_COLL_IN + 350, t)
                                * (1 - smoothstep(FOLD_COLL_OUT - 500, FOLD_COLL_OUT, t))
                                * (1 - FOLD_TAPER * smoothstep(FOLD_COLL_IN, FOLD_COLL_OUT, t))
                                * orogeny;
                            double cDown = side == 0 ? cB : cA;
                            if (band > 0 && convW * sw * cDown > 0) {   // 0080f：系数为 0 时不做回溯取样（pangaea 很贵）
                                int over = side == 0 ? ia : ib;
                                double sg = side == 0 ? -1 : 1;   // 法向 n 由 A 指向 B；回到仰冲侧 = 朝 −n（A 仰冲）或 +n（B 仰冲）
                                double bx = wx + sg * nx * (t + 300), bz = wz + sg * nz * (t + 300);
                                double cOver = smoothstep(0.20, 0.75, crustAt(w, seed, over, bx, bz, coastN));
                                double wf = convW * sw * cDown * cOver;
                                if (wf > 0) pfold += wf * foldDev * band * foldWave(seed, wx, wz, t, fd);
                            }
                        }
                        // 碰撞高原：仰冲侧板内 300–3800 格。同前陆褶皱——俯冲板的陆壳延伸不到这里，cA·cB 会把高原抹掉
                        //（0080d 实测：高原加成提到 110 格，>4000 m 陆地几乎不变）。改用 仰冲侧此处陆壳 × 俯冲侧板界外 300 格陆壳
                        double wPl = 0;
                        double cOverHere = side == 0 ? cA : cB;
                        if (s > 300 && s < PLATEAU_FADE_HI && platDev > 0 && convW * sw * cOverHere > 0) {   // 0080f：同上
                            int down = side == 0 ? ib : ia;
                            double sg = side == 0 ? 1 : -1;   // 朝俯冲侧：A 仰冲 → +n
                            double bx = wx + sg * nx * (s + 300), bz = wz + sg * nz * (s + 300);
                            wPl = convW * sw * cOverHere * smoothstep(0.20, 0.75, crustAt(w, seed, down, bx, bz, coastN));
                            pp += wPl * platDev * PLATEAU_H * strength * smoothstep(300, PLATEAU_IN, s)
                                * (1 - smoothstep(PLATEAU_FADE_LO, PLATEAU_FADE_HI, s));
                            ppD += (side == 0 ? 1 : -1) * wPl * platDev * PLATEAU_H * strength
                                * (smootherD(300, PLATEAU_IN, s) * (1 - smoothstep(PLATEAU_FADE_LO, PLATEAU_FADE_HI, s))
                                   - smoothstep(300, PLATEAU_IN, s) * smootherD(PLATEAU_FADE_LO, PLATEAU_FADE_HI, s));
                        }
                        if (ww <= 0) continue;
                        pm += ww * hc * asymBell(s, COLL_CENTER, COLL_W_OUT, COLL_W_IN);
                        pmD += (side == 0 ? 1 : -1) * ww * hc * dirBellD(s, COLL_CENTER, COLL_W_OUT, COLL_W_IN);
                        pf += ww * FORELAND_D * bell((-s - 1500) / 800);
                        pc += ww * COLL_THICKEN * bell(Math.abs(s - COLL_CENTER) / COLL_THICKEN_W);
                    }
                }
                if (wAndesA > 0 || wAndesB > 0) {
                    if (strength < 0) strength = lerp(STRENGTH_MIN, 1.0, smoothstep(0.15, 0.9, conv));
                    if (platDev < 0) platDev = 1 - (1 - smoothstep(PLATEAU_PROB_LO, PLATEAU_PROB_HI, hash01(seed, pairKey, 103)))
                        * (1 - smoothstep(0.50, 0.90, conv));
                    for (int side = 0; side < 2; side++) {
                        double ww = side == 0 ? wAndesA : wAndesB;
                        if (ww <= 0) continue;
                        double s = side == 0 ? sA : -sA;                 // 陆壳（仰冲）侧为正
                        double ha = lerp(ANDES_H_MIN, ANDES_H_MAX, hash01(seed, pairKey, 110 + side)) * strength;
                        pm += ww * ha * asymBell(s, ANDES_CENTER, ANDES_W_OUT, ANDES_W_IN);
                        pmD += (side == 0 ? 1 : -1) * ww * ha * dirBellD(s, ANDES_CENTER, ANDES_W_OUT, ANDES_W_IN);
                        // 次安第斯褶皱冲断带：陆侧山脉之后（后陆）
                        if (foldDev > 0) {
                            double band = smoothstep(FOLD_ANDES_IN, FOLD_ANDES_IN + 350, s)
                                * (1 - smoothstep(FOLD_ANDES_OUT - 500, FOLD_ANDES_OUT, s))
                                * (1 - FOLD_TAPER * smoothstep(FOLD_ANDES_IN, FOLD_ANDES_OUT, s))
                                * orogeny;
                            if (band > 0) {
                                pfold += ww * foldDev * band * foldWave(seed, wx, wz, s, fd);
                            }
                        }
                        pp += ww * platDev * ALTIPLANO_H * strength * smoothstep(500, 1500, s) * (1 - smoothstep(2200, 3200, s));
                        ppD += (side == 0 ? 1 : -1) * ww * platDev * ALTIPLANO_H * strength
                            * (smootherD(500, 1500, s) * (1 - smoothstep(2200, 3200, s))
                               - smoothstep(500, 1500, s) * smootherD(2200, 3200, s));
                        pt += ww * TRENCH_D * bell((s + TRENCH_CENTER) / TRENCH_W);
                        pfa += ww * FOREARC_D * bell((s - FOREARC_C) / FOREARC_W);
                        pc += ww * ANDES_THICKEN * bell((s - ANDES_CENTER) / 1700);
                    }
                }
                if (wArc > 0) {
                    if (strength < 0) strength = lerp(STRENGTH_MIN, 1.0, smoothstep(0.15, 0.9, conv));
                    // 洋-洋 = 更老（更重）的洋壳下沉。arcUnderA = A 侧下插的权重。
                    arcUnderA = smoothstep(-0.15, 0.15, w.pr[ia][PR_AGE] - w.pr[ib][PR_AGE]);
                    double hi = lerp(ARC_H_MIN, ARC_H_MAX, hash01(seed, pairKey, 122)) * strength;
                    for (int side = 0; side < 2; side++) {
                        double sw = side == 0 ? 1 - arcUnderA : arcUnderA;
                        if (sw <= 0) continue;
                        double s = side == 0 ? sA : -sA;
                        pm += wArc * sw * hi * bell((s - ARC_CENTER) / ARC_W);
                        pmD += (side == 0 ? 1 : -1) * wArc * sw * hi * bell3D((s - ARC_CENTER) / ARC_W) / ARC_W;
                        pt += wArc * sw * TRENCH_D * bell((s + TRENCH_CENTER) / TRENCH_W);
                    }
                }
                if (wRidge > 0) {
                    double crest = 0.45 * bell(e / RIDGE_CREST_W) + 0.55 * (1 - smoothstep(0, RIDGE_FLANK, e));
                    pr += wRidge * (RIDGE_H * crest - RIDGE_AXIAL_D * bell(e / RIDGE_AXIAL_W));
                }
                if (wOpen > 0) {
                    double openW = 500 + 2200 * open;
                    // 裂开的陆缘不规则（真实张裂沿先存薄弱带走，岸线不是板界直线）
                    if (Double.isNaN(openJit)) openJit = perlinFbm(seed ^ 0x0BE41L, wx, wz, OPEN_JITTER_WL, 3);
                    double eJ = e + OPEN_JITTER * openJit;
                    pc -= wOpen * OPEN_THIN * (1 - smoothstep(0.25 * openW, openW, eJ));
                }
                if (wRift > 0) {
                    pg -= wRift * RIFT_D * bell(e / RIFT_W);
                    pgs += wRift * RIFT_SHOULDER_H * bell((e - RIFT_SHOULDER_C) / RIFT_SHOULDER_W);
                    // 盆岭：宽伸展带内一列列掀斜断块山与平底盆地（有向坐标 sA → 同一伸展带掀斜方向一致）
                    double bd = smoothstep(BR_PROB_LO, BR_PROB_HI, hash01(seed, pairKey, 150));
                    double band = bd * (1 - smoothstep(BR_HALF - 800, BR_HALF, e)) * smoothstep(250, 700, e);
                    if (band > 0) {
                        if (brPh == 0) {
                            // 雁列：相位沿走向漂移更快（相邻断块错开），断块按 λ~1100 分段（每段两端收敛）
                            brPh = 1 + BR_PHASE_VAR * noise(seed ^ 0x4B21L, wx, wz, BR_PHASE_WL, 2);
                            brSeg = smoothstep(-0.15, 0.35, noise(seed ^ 0x4B22L, wx, wz, BR_SEG_WL, 2));
                        }
                        double u = sA / BR_WL + brPh;
                        double[] sc2 = w.sc;
                        sinCosP(2 * Math.PI * u, sc2);
                        double u2 = u + BR_SKEW * sc2[0];                 // 相位扭曲 → 一侧陡、一侧缓
                        double r = 0.5 + 0.5 * cosP(2 * Math.PI * u2);
                        pbr += wRift * band * r * r * brSeg;               // r²：山窄、盆宽平；× 分段
                        pbrW += wRift * band;
                    }
                }
                if (wTrans > 0) {
                    px -= wTrans * TRANSFORM_D * bell(e / TRANSFORM_W);
                }
                // 压扭带（横断山型）：汇聚 + 强剪切，陆壳一侧被挤成多列平行于板界的高山，
                // 列间是沿走滑断裂深切的峡谷（三江并流）。山列形如 1−((1−cos)/2)³：山体宽厚、峡谷窄深。
                // 0080c：门槛退回 0078（0079 为过探针下调 → 横断带占山区 5%→13%，过多）
                double tp = conv > 0.20 && shear > 0.35
                    ? smoothstep(0.20, 0.55, conv) * smoothstep(0.35, 0.80, shear)
                        * smoothstep(HD_PROB_LO, HD_PROB_HI, hash01(seed, pairKey, 140))
                    : 0;
                if (tp > 0) {
                    if (Double.isNaN(hdWl)) {
                        hdWl = HD_WL;
                        hdPh = HD_PHASE_VAR * noise(seed ^ 0x4D12L, wx, wz, HD_PHASE_WL, 2);
                    }
                    // 压扭带起伏由剪切驱动（汇聚在这里本就中等）：用剪切强度缩放，而不是汇聚强度
                    double hh = lerp(HD_H_MIN, HD_H_MAX, hash01(seed, pairKey, 141))
                        * lerp(0.8, 1.0, smoothstep(0.4, 1.2, shear));
                    for (int side = 0; side < 2; side++) {
                        // 上凸 tp(2−tp)：中等压扭也成清晰的山列（线性时中等权重的山列突出不到 40 格，被丘陵/沟谷淹没）
                        double ww = tp * (2 - tp) * (side == 0 ? cA : cB);
                        if (ww <= 0) continue;
                        double s = side == 0 ? sA : -sA;
                        double band = smoothstep(HD_IN, HD_IN + 400, s) * (1 - smoothstep(HD_OUT - 700, HD_OUT, s));
                        if (band <= 0) continue;
                        double phi = s / hdWl + hdPh;
                        double c1 = cosP(2 * Math.PI * phi);
                        double q = 0.5 * (1 - c1);
                        double r = 1 - q * q * q;
                        // 0080c：每列山各自沿走向起伏/中断（真实横断山各列宽窄高低不一、会断开错列）。
                        // 列序号在谷底（φ=k+½）切换，那里 r 的值与斜率都为 0 → 连续
                        long kRange = (long) Math.floor(phi + 0.5);
                        double segA = HD_SEG_MIN + (1 - HD_SEG_MIN)
                            * smoothstep(-0.35, 0.35, noise(mix(seed ^ 0x4D13L, kRange * 0x9E37L + pairKey), wx, wz, HD_SEG_WL, 2));
                        pm += ww * hh * band * (HD_BASE + (1 - HD_BASE) * r * segA);
                        // 定向只用带包络（山列起伏每半间距翻转，喂进去会相位飞转）
                        pmD += (side == 0 ? 1 : -1) * ww * hh * 0.7
                            * (smootherD(HD_IN, HD_IN + 400, s) * (1 - smoothstep(HD_OUT - 700, HD_OUT, s))
                               - smoothstep(HD_IN, HD_IN + 400, s) * smootherD(HD_OUT - 700, HD_OUT, s));
                        phd += ww * band;
                    }
                }
                double g = fade;   // 作用随距离连续归零（权重归一后仍须乘，保证候选进出不跳）
                mtn += wt * g * pm;
                if (pm > 0) {
                    double qn = wt * g * pm;
                    double nn = nx * nx + nz * nz + 1e-12;
                    axC += qn * (nx * nx - nz * nz) / nn;
                    axS += qn * (2 * nx * nz) / nn;
                    axN += qn;
                }
                // 侵蚀坡向只取大尺度起伏（山体+高原）：褶皱坡向每半波长翻转，喂进去会让条纹相位飞转成刀刃；
                // 水系横切褶皱山脊 = 真实褶皱带的"水口"（横向河）
                double dTot = pmD + ppD;
                if (dTot != 0) {   // ∇s_A = (∇d_B − ∇d_A)/2
                    mgx += wt * g * dTot * 0.5 * (w.gx[ib] - w.gx[ia]);
                    mgz += wt * g * dTot * 0.5 * (w.gz[ib] - w.gz[ia]);
                }
                fold += wt * g * pfold;
                hdW += wt * g * phd;
                brAcc += wt * g * pbr;
                brW += wt * g * pbrW;
                plateau += wt * g * pp;
                trench += wt * g * pt;
                forearc += wt * g * pfa;
                ridge += wt * g * pr;
                rift += wt * g * pg;
                shoulder += wt * g * pgs;
                transform += wt * g * px;
                dCrust += wt * g * pc;
                foreland += wt * g * pf;

                if (diag != null && wt > bestW) {
                    bestW = wt;
                    diag.conv = conv;
                    double best = 0.15;
                    bestKind = -1;
                    double[] ks = {wColl, wAndesA + wAndesB, wRidge * (1 - Math.max(cA, cB)), wTrans, 0, wRift + wRidge * Math.min(cA, cB), 0, wArc};
                    for (int k = 0; k < ks.length; k++) {
                        if (ks[k] > best) { best = ks[k]; bestKind = k; }
                    }
                    bestSide = bestKind == KIND_COLLISION ? (collUnderA < 0.5 ? sA : -sA)
                        : bestKind == KIND_SUBDUCTION ? (wAndesA >= wAndesB ? sA : -sA)
                        : bestKind == KIND_ARC ? (arcUnderA < 0.5 ? sA : -sA) : sA;
                }
            }
        }
        if (sumW > 0) {
            mtn /= sumW; plateau /= sumW; trench /= sumW; forearc /= sumW; ridge /= sumW;
            rift /= sumW; shoulder /= sumW; transform /= sumW; dCrust /= sumW; foreland /= sumW;
            mgx /= sumW; mgz /= sumW; fold /= sumW;
            hdW /= sumW; brAcc /= sumW; brW /= sumW;
        }
        w.mtn = mtn; w.plateau = plateau; w.trench = trench; w.forearc = forearc; w.ridge = ridge;
        w.rift = rift; w.shoulder = shoulder; w.transform = transform; w.dCrust = dCrust; w.foreland = foreland;
        w.mgx = mgx; w.mgz = mgz; w.fold = fold; w.hdW = hdW; w.brAcc = brAcc; w.brW = brW;
        w.axC = axC; w.axS = axS; w.axN = axN;
        w.cvPt = cvPt; w.bestKind = bestKind; w.bestSide = bestSide;
    }

    /** 0132 §6-8 地壳基面 + 构造增量 + 板内起伏独立方法（保持字节码可完全内联）。 */
    private static double evalRelief(Work w, long seed, double x, double z, double wx, double wz,
            Block B, int imin, double coastN, double vbx, double vbz, double crust, double cw,
            double core, double suture, double sutureWide, int m, Diag diag, boolean fine) {
        double e1 = w.e1, e2 = w.e2, cvPt = w.cvPt;
        double mtn = w.mtn, plateau = w.plateau, trench = w.trench, forearc = w.forearc, ridge = w.ridge;
        double rift = w.rift, shoulder = w.shoulder, transform = w.transform, dCrust = w.dCrust, foreland = w.foreland;
        double mgx = w.mgx, mgz = w.mgz, fold = w.fold, hdW = w.hdW, brAcc = w.brAcc, brW = w.brW;
        double axC = w.axC, axS = w.axS, axN = w.axN, bestSide = w.bestSide;
        int bestKind = w.bestKind;

        // 6. 地壳 → 基面
        double c = clamp01(crust + dCrust);
        // 陆架分型：被动陆缘（离板界远，大西洋型）坡折在地壳值 0.24 → 宽陆架；活动陆缘（安第斯型）0.52 → 窄陆架
        double passive = smoothstep(PASSIVE_LO, PASSIVE_HI, e1 == Double.MAX_VALUE ? 1e9 : e1);
        // 海岸分形细节（持续度 0.68 → 海湾、半岛、岛屿逐级出现）：加在陆核场上、只进基面用的地壳值 cs，
        // 不进板块/山体门控（进了会把 44 格波长的细噪声乘上上百格的山体权重 → 成片陡墙）。
        // 活动陆缘海岸本就平直（智利/加州），减弱。
        // 细节只在真正的海岸过渡带起作用：增厚（dCrust）已把地壳推到陆上饱和处（c0≥1）时不再动，
        // 否则会在山区内部造出"虚拟海岸"（基面骤降 + 丘陵门控跟着掉 → 30 格墙）
        double c0 = crust + dCrust;
        double cs;
        if (c0 >= 1.0) {
            cs = 1.0;
        } else {
            double coastFine = lerp(COAST_FINE_ACTIVE, 1.0, passive) * COAST_FINE_AMP
                * perlinFbmP(seed ^ 0xC0A57L, wx, wz, COAST_FINE_WL, COAST_FINE_OCT, COAST_FINE_PERSIST);
            double crustS = 0;
            for (int a = 0; a < m; a++) {
                if (w.om[a] > 0) crustS += w.om[a] * smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, w.fRaw[a] + coastN + coastFine);
            }
            cs = clamp01(c0 + (crustS / cw - crust) * (1 - smoothstep(0.72, 1.0, c0)));
        }
        double cb = lerp(SHELF_CB_ACTIVE, SHELF_CB_PASSIVE, passive);
        double base = ABYSS
            + (SHELF_BREAK - ABYSS) * smoothstep(SLOPE_C0, cb, c)    // 陆坡：平滑地壳值（细节噪声进陆坡会切出水下陡谷）；起点固定 → 宽度 ≥0.30
            + (COAST0 - SHELF_BREAK) * smoothstep(cb, 0.56, cs)
            + (LOWLAND - COAST0) * smoothstep(0.53, 0.68, cs)
            + (INLAND - LOWLAND) * smoothstep(0.64, 0.95, c);
        double land = smoothstep(0.50, 0.66, c);       // 陆性（内陆起伏门）
        // 沉积盆地：大片低平原（亚马逊/西西伯利亚/北美内陆平原型）——内陆基面压到 SED_FLOOR、板内起伏抹平；
        // 只在造山带以外（山前盆地由前陆凹陷另算）
        // 0126 克拉通 / 沉积盆地拆成独立方法（cratonSed）：eval 字节码超过 JVM 8000 字节上限后不再 JIT 编译、整体解释执行（0124+0125 合并后 8053 字节，冷启动 ×3.5）
        double sed = 0, crat = 0, cratH = 0, upl = 0, cratExt = 0;
        if (land > 0) {
            base = cratonSed(w, seed, wx, wz, core, c, mtn, foreland, passive, land, cvPt, base);
            sed = w.cs[0]; crat = w.cs[1]; cratH = w.cs[2]; upl = w.cs[3]; cratExt = w.cs[4];
        }
        double ocean = 1 - smoothstep(0.30, 0.50, c);  // 洋性（洋脊/深海丘陵门）

        // 7. 构造增量
        double along = mtn > 0 ? 1 + MTN_ALONG_VAR * noise(seed ^ 0x3A11EL, wx, wz, MTN_ALONG_WL, 2) : 1;
        double mEnv = mtn * along;
        double mountain = 0;
        if (mEnv > 0) {
            double peaks = fine ? mountainTexture(seed, x, z, 0, 1, 1) : 0.5;   // 峰群起伏（各向同性，小幅）
            mountain = mEnv * (1 + ERO_PEAK_SHARE * (2 * peaks - 1));
        }
        // 褶皱只在陆上（海里的褶皱带被沉积覆盖；也避免浅海出细长岛链）
        double folds = fold * FOLD_H * land;
        // 枝状侵蚀沟谷：作用于 山体 + 高原 + 褶皱 的总起伏（褶皱翼上的支沟 = 格子状水系；
        // 高原边缘被溯源侵蚀切割），切深 ∝ 起伏高度
        double basinRange = brAcc * BR_H * land;
        // 丘陵省：大尺度区域场划出的成片低山丘陵（老造山带残余/隆起地台），离岸渐起
        double hillProv = 0, hillRel = 0, hgx = 0, hgz = 0;
        if (land > 0) {
            // 0121 丘陵省按成因（原 λ9000 噪声斑块）：古缝合带两侧的残余低山丘陵 + 克拉通以外被动态抬升、被切割的高地（欧扎克/阿巴拉契亚高原型）
            double pv = Math.max(smoothstep(0.25, 0.75, sutureWide), HILL_UPL * upl * (1 - cratExt));
            // 门控用平滑地壳值 c，不用基面：丘陵起伏 ~70 格，按基面门控会把基面的坡度放大 ~10 倍（海岸细节/沉积盆地处成墙）
            hillProv = pv * land * smoothstep(0.62, 0.90, c) * (1 - sed) * (1 - 0.5 * crat);   // 高原台面允许被切割（科罗拉多型）
            if (hillProv > 0 && !fine) {
                hillRel = hillProv * HILLS2_AMP * HILLS2_MEAN;   // 宏观：丘陵包络取均值
            } else if (hillProv > 0) {
                double f = perlinFbm(seed ^ 0x41118L, x, z, HILLS2_WL, 3);
                hillRel = hillProv * HILLS2_AMP * (HILLS2_MEAN + (1 - HILLS2_MEAN) * f);   // 均值低、起伏保留
                // 定向：首倍频的有限差分坡度（光滑，避免细倍频让沟谷相位飞转）
                double e0 = 12;
                long hs0 = mix(seed ^ 0x41118L, 9191L);
                double f0 = perlin(hs0, x, z, HILLS2_WL);   // 前向差分（2 次求值；首倍频足够光滑）
                double fx1 = perlin(hs0, x + e0, z, HILLS2_WL);
                double fz1 = perlin(hs0, x, z + e0, HILLS2_WL);
                hgx = hillProv * HILLS2_AMP * (1 - HILLS2_MEAN) * (fx1 - f0) / e0;
                hgz = hillProv * HILLS2_AMP * (1 - HILLS2_MEAN) * (fz1 - f0) / e0;
            }
        }
        // 高原陡坎参与侵蚀（只在边缘：4·crat·(1−crat)），台面保持平坦
        double relief = mEnv + ERO_PLATEAU_SHARE * Math.max(0, plateau) + folds + basinRange + hillRel
            + 2.0 * cratH * (1 - crat);
        if (fine && relief > 0.5 && land > 0) {
            // 备用轴随山体量平滑消失：axN 小时比值 axC/axN 是"两个趋于 0 的量之比"、会乱跳
            //（实测山体边缘上千处单格台阶），分母加常数使其在山体边缘连续归零
            double an = 1 / (axN + ERO_AXIS_K);
            // 横断型带内山列-峡谷本身就是主排水格局，支沟切深减半（否则平行山列被沟谷纹理冲淡）
            mountain += land * erosionGullies(seed, wx, wz, mgx * along + hgx, mgz * along + hgz,
                axC * an, axS * an, relief * (1 - HD_ERO_DAMP * Math.min(1, hdW)));
        }
        if (diag != null) {
            diag.fold = folds;
            diag.hd = hdW;
            diag.br = brW;
            diag.hillProv = hillProv;
            diag.plateau = plateau;
            diag.hillRel = hillRel;
            diag.basinRange = basinRange;
            diag.crat = crat;
            diag.sed = sed;
            // 0124 破火山口地质的嵌套求值：只要板块陆壳值（未计板界增厚/减薄——大陆裂谷里仍是陆壳，东非裂谷带有众多破火山口）与陆核深度，
            // 到此返回（不进热点/岛弧火山——它们正要问这一结果）
            if (CAL_GUARD.get()[0]) { diag.crust = crust; diag.core = core; diag.mountain = mEnv; return base; }
            if (ARC_GUARD.get()[0]) {
                diag.kind = e1 < 3500 ? bestKind : -1;
                diag.side = bestSide;
                diag.e1 = e1;
                diag.crust = c;
                return base;
            }
        }
        // 裂谷肩只在陆上隆起（浅水里会成细长针岛）
        // 洋中脊=把洋底抬向脊顶深度（只抬比脊顶深的洋底；陆架/新生洋盆边的浅水不被顶出水面）
        double ridgeLift = Math.max(0, softMax(base, ABYSS + ridge, 6.0) - base);
        // 热点链：地幔固定热点 + 板块（混合）速度 → 由新到老、逐个下沉的火山链
        // 洋上 = 火山岛/海山链；陆上 = 盾状火山（0081b：锥体放宽 1.5 倍、幅度 0.75；原 2.2 倍、0.35 的宽缓火山高原远看不出是山）
        // 0082：热点火山改在世界坐标（原在板块扭曲坐标）——火山口液面要按每座火山的确定中心算，扭曲坐标反解不稳
        double hs = (ocean > 0 ? ocean * hotspots(w, seed, x, z, vbx, vbz, 1.0) : 0)
            + (ocean < 1 ? (1 - ocean) * HS_LAND_AMP * hotspots(w, seed, x, z, vbx, vbz, HS_LAND_WIDEN) : 0);
        // 弧前陡坡只加深水下部分（cs 低于海岸值处）：活动陆缘离岸即陡降，陆架窄（地球 ~30 km）
        double faGate = 1 - smoothstep(0.48, 0.56, cs);
        // 离板界 600–1800 格渐起：板块网格 8500，板内离边界 >3500 的陆地实测 0–11%（原门 1500–3500 让穹隆几乎全被压掉）
        double domeW = land * smoothstep(600, 1800, e1 == Double.MAX_VALUE ? 1e9 : e1) * (1 - 0.4 * sed) * (1 - smoothstep(20, 60, mtn));
        double dome = domeW > 0 ? domeW * domes(seed, wx, wz) : 0;   // 0081b 克拉通穹隆
        if (diag != null) { diag.dome = dome; diag.domeW = domeW; diag.rift = Math.max(0, -rift); }
        // 0082 俯冲带层状火山。0084：离板界 >3500 格的点跳过（火山前缘带 ≤1400 + 锥半径 ≤450 + 站点格内偏移 ≤1000，再留余量；
        // 站点处的板界距离与本点相差不超过两点距离）——岛弧火山查表占冷启动 ~15%，绝大多数点离俯冲带很远
        double arcV = ARC_GUARD.get()[0] || e1 > 3500 ? 0 : arcVolcanoes(w, seed, x, z);
        double tect = mountain + folds + basinRange + hillRel + cratH + plateau - trench - forearc * faGate + ridgeLift * ocean + rift + shoulder * land + transform - foreland + hs + dome + arcV;

        // 8. 板内起伏：区域台地/盆地、丘陵、古造山带、深海丘陵（全部连续门控）
        // 门控为 0 时不求值（乘 0 的项跳过不影响连续性）
        double detail = land > 0 ? intraplate(seed, x, z, wx, wz, base, c, sed, land, e1, suture, fine) : 0;   // 0126 拆出（eval 字节码上限，见 cratonSed）
        if (fine && ocean > 0) {
            detail += ocean * ABYSSAL_HILL_AMP * noise(seed ^ 0xAB155L, x, z, ABYSSAL_HILL_WL, 2);
        }

        // 0080e：海岸带细起伏——海岸附近地面很平（陆架/海岸平原），几格起伏就让海平面等高线大幅弯折 →
        // 海湾、岬角、离岸小岛逐级出现（海岸分形维数）。
        // 门控按"加起伏前的高度离海平面多远"：海岸线的地壳值分布很散（构造项把它推到 0.3–1.0），按地壳值门控漏掉一半；
        // 带宽 ±20 格 → 门控梯度对原坡度的放大 ≤ ~0.75 倍
        // × 近岸门（地壳值宽带 0.25–0.85）：只按高度门控时，内陆近海平面的低平原也会被搅成满地水塘
        double cg = bell((base + tect + detail - SEA_LEVEL) / COAST_REL_HB) * bell((cs - COAST_REL_C) / COAST_REL_CW);
        if (cg > 0) detail += cg * COAST_REL_AMP * perlinFbmP(seed ^ 0xC0A58L, x, z, COAST_REL_WL, COAST_REL_OCT, COAST_REL_PERSIST);
        double h = base + tect + detail;
        // 软钳：极值渐近，不出平顶/平底
        if (h > SOFT_FROM) h = SOFT_FROM + (MAX_HEIGHT - SOFT_FROM) * StrictMath.tanh((h - SOFT_FROM) / (MAX_HEIGHT - SOFT_FROM));
        if (h < -36) h = -36 - (-36 - MIN_HEIGHT) * StrictMath.tanh((-36 - h) / (-36 - MIN_HEIGHT));

        if (diag != null) {
            diag.plate = B.fine[imin].plate;
            diag.plateCont = false;
            for (int a = 0; a < m; a++) if (w.pid[a] == diag.plate) { candCrust(w, seed, a, wx, wz, coastN); diag.plateCont = w.cont[a]; }
            diag.hotspot = hs > 5 ? 1 : 0;
            diag.kind = e1 < 3500 ? bestKind : -1;
            diag.e1 = e1;
            diag.e2 = e2;
            diag.crust = c;
            diag.core = core;
            diag.base = base;
            diag.tect = tect;
            diag.detail = detail;
            diag.mountain = mountain;
            diag.side = bestSide;
        }
        return h;
    }

    /** 热点火山链高度增量：热点相对地幔固定；板块以速度 v 驶过，地壳上 t 时刻前的火山位于
     *  H + v·HS_TRAIL·t。火山由新到老线性下沉（夏威夷-天皇型），圆锥用 (1−r²)² 凸包（光滑）。 */
    /**
     * 0110 破火山口类型（用户"破火山口基本上只有一种结构"）：0 黄石型（热泉区、局部湖）、1 火山口湖型（火山口湖/十和田：湖几乎灌满）、
     * 2 草原穹隆型（瓦耶斯/恩戈罗恩戈罗：开阔草地 + 加高的复活穹隆、无湖、热泉稀少）、3 中央火山锥型（阿苏：口底 2–3 座小锥、小湖）。
     * 0124 有无与类型由 {@link #calderaKind} 按地质/气候定，写进登记表第 8 位（{@link #calderaType(double[])} 读）。
     */
    public static final int CAL_YELLOWSTONE = 0, CAL_CRATER_LAKE = 1, CAL_MEADOW = 2, CAL_CONES = 3;

    /** 0124 登记表记录（volcanoCandidates / volcanoAt）的破火山口类型；非破火山口 −1。 */
    public static int calderaType(double[] vo) {
        return vo.length > 8 ? (int) vo[8] : -1;
    }

    // 0124 破火山口地质门槛：陆核深度（大陆内部厚而老的陆壳）与地壳值（陆壳饱和）。见 calderaKind
    // 6 种子 ±40000 陆上 j=0 热点 54 座：陆核深度 0.2→0.5 时破火山口 ~4 成（同原 40%），只落在大陆内部；海岸带（陆壳值 &lt;0.8）的热点一律成盾状火山
    static final double CAL_CORE_LO = 0.2, CAL_CORE_HI = 0.5, CAL_CRUST_LO = 0.80, CAL_CRUST_HI = 0.95;
    // 湿度 = 纬度带降水 × 大陆度：≥0.48 火山口湖型、≤0.25 草原穹隆型（半干旱）（破火山口站点湿度 0.11–0.55）
    static final double CAL_WET = 0.48, CAL_DRY = 0.25;
    private static final java.util.concurrent.ConcurrentHashMap<Long, double[]> CAL_GEO = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long calSeed = Long.MIN_VALUE;

    /**
     * 0124 热点站点 (hx, hz) 处的地质：{地壳值, 陆核深度, 纬度带降水}（按站点键缓存）。嵌套求值用独立缓存且在热点之前返回（不递归）。
     * 降水只取纬度带（MacroClimate.latitudePrecip，种子决定的纬度相位）——完整降水场要用地形高度，地形又要用破火山口类型，成环。
     */
    static double[] calGeo(long seed, long key, double hx, double hz) {
        if (calSeed != seed) { CAL_GEO.clear(); calSeed = seed; }
        long k = (long) (double) key;
        double[] g = CAL_GEO.get(k);
        if (g != null) return g;
        boolean[] gd = CAL_GUARD.get();
        boolean was = gd[0];
        Diag d = new Diag();
        gd[0] = true;
        try {
            eval(seed, hx, hz, d, false);
        } finally {
            gd[0] = was;
        }
        g = new double[] {d.crust, d.core, com.wegener.climate.MacroClimate.latitudePrecip(com.wegener.climate.MacroClimate.latitude01(seed, hz))};
        CAL_GEO.put(k, g);
        return g;
    }

    /**
     * 0124 陆上热点链最年轻一座（j=0）是否成破火山口、成哪一型：−1 盾状/层状锥，否则类型。原有无按站点键 40% 哈希、类型按键 40/25/20/15% 哈希（清单 ②）。
     * <ul>
     *   <li><b>有无</b>：流纹质超级火山要热点玄武岩浆在厚陆壳底部积聚、熔融地壳（黄石、托巴、陶波在厚/老陆壳上；薄壳与洋壳上的热点出玄武岩盾 = 夏威夷、冰岛）
     *       → 陆核深度 CAL_CORE_LO→HI × 地壳值 CAL_CRUST_LO→HI。渐变带内按站点键取舍——那一段取决于地壳成分、岩浆通量史，未模拟。</li>
     *   <li><b>类型</b>：纬度带降水 ≥ CAL_WET → 火山口湖型（湿润区口内积水成湖：火山口湖、十和田、托巴）；≤ CAL_DRY → 草原穹隆型（半干旱：瓦耶斯、恩戈罗恩戈罗）；
     *       之间黄石型 / 中央锥型按站点键 70/30——取决于岩浆房现今状态（热液活动强弱 vs 口内再喷发成锥），未模拟，保留随机。</li>
     * </ul>
     */
    static int calderaKind(long seed, long key, double hx, double hz) {
        double[] g = calGeo(seed, key, hx, hz);
        double p = smoothstep(CAL_CORE_LO, CAL_CORE_HI, g[1]) * smoothstep(CAL_CRUST_LO, CAL_CRUST_HI, g[0]);
        if (u01(mix(key, 0xCA1DL)) >= p) return -1;
        double wet = g[2] * (1 - 0.5 * Math.max(0, g[1]));   // 纬度带降水 × 大陆度（陆核越深离海越远越干，同降水场的陆上耗水）
        if (wet >= CAL_WET) return CAL_CRATER_LAKE;
        if (wet <= CAL_DRY) return CAL_MEADOW;
        // SplitMix64 终结器：double 往返后键的低位全 0，mix 对它混不开（同 0110）
        long z = (long) (double) key + 0x9E3779B97F4A7C15L * 7;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 11) * (1.0 / (1L << 53)) < 0.70 ? CAL_YELLOWSTONE : CAL_CONES;
    }

    /** 0090 (x,z) 所在黄石型破火山口：{高原归一距离 rr, 破火山口归一距离 re（&lt;1 口内）, 中心 x, z, 高原半径, 0110 类型}；不在任何破火山口高原上 null。 */
    public static double[] calderaAt(double x, double z) {
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo.length < 8 || vo[7] != 2) continue;
            double d = Math.hypot(x - vo[0], z - vo[1]), rr = d / vo[2];
            if (rr >= 1) continue;
            double shp = craterShape((long) vo[6], 0, Math.atan2(z - vo[1], x - vo[0]));
            return new double[] {rr, rr / (1 + 0.6 * (shp - 1)) / CAL_RC, vo[0], vo[1], vo[2], calderaType(vo)};
        }
        return null;
    }

    /** 0090 破火山口高原剖面（以高原高为 1）：rr = 距中心 / 高原半径，re = rr / 轮廓（不规则）。 */
    static double calderaShape(double rr, double re) {
        return calderaShape(rr, re, CAL_YELLOWSTONE, 0, 0, 0);
    }

    /** @param type 0110 类型；(lx, lz) 本点相对中心（以高原半径为单位）；key 站点键（中央锥位置） */
    static double calderaShape(double rr, double re, int type, double lx, double lz, long key) {
        if (rr >= 1) return 0;
        double plateau = 1 - smoothstep(0.45, 1.0, rr);   // 平顶高原，外缘缓坡（流纹岩熔岩流前缘）
        double rc = CAL_RC;
        double dep = CAL_D * (1 - smoothstep(0.84 * rc, rc, re));   // 环形断层：口沿内侧 16% 半径带内陡降
        double domeH = type == CAL_MEADOW ? 0.6 : type == CAL_CRATER_LAKE ? 0.45 : 0.35;   // 草原型穹隆加高；火山口湖型穹隆成湖心岛
        double dome = domeH * CAL_D * bell(re / (0.38 * rc));        // 中央复活穹隆
        double cones = 0;
        if (type == CAL_CONES) {   // 0110 阿苏型：口底 3 座小锥（距中心 0.12–0.30 高原半径、底半径 0.055、高 0.4 倍口深）
            long k = (long) (double) key;
            for (int i = 0; i < 3; i++) {
                double a = 2 * Math.PI * u01(mix(k, 0xC0E0L + i)), r0 = 0.12 + 0.18 * u01(mix(k, 0xC0F0L + i));
                double d = Math.hypot(lx - r0 * Math.cos(a), lz - r0 * Math.sin(a)) / (0.055 * (0.8 + 0.4 * u01(mix(k, 0xC100L + i))));
                if (d < 1) cones = Math.max(cones, 0.4 * CAL_D * Math.pow(1 - d, 1.4));
            }
        }
        return plateau - dep + dome + cones;
    }

    private static double hotspots(Work w, long seed, double x, double z, double vx, double vz, double widen) {
        double reach = HS_TRAIL * Math.sqrt(vx * vx + vz * vz) + HS_R * widen * CAL_W;
        int rad = (int) Math.ceil(reach / HS_GRID) + 1;
        long gx0 = (long) Math.floor(x / HS_GRID), gz0 = (long) Math.floor(z / HS_GRID);
        double sum = 0;
        double[] crat = null;   // 0082 落在火山口里的锥：{锥值, 峰高, j, 归一距离} × n——两遍：先叠锥，再按本锥占比挖火山口
        int nc = 0;
        for (long gz = gz0 - rad; gz <= gz0 + rad; gz++) {
            for (long gx = gx0 - rad; gx <= gx0 + rad; gx++) {
                double[] hsr = hotspotSite(w, seed, gx, gz);
                if (hsr.length == 1) continue;
                double hx = hsr[0], hz = hsr[1];
                double ox = x - hx, oz = z - hz;
                if (ox * ox + oz * oz > reach * reach) continue;
                double amp = hsr[2];
                long vkey = mix(mix(seed ^ 0x7017CL, gx), gz);   // 同 volcanoChain 的站点键（火山口轮廓）
                for (int j = 0; j < HS_VOLCANOES; j++) {
                    double t = j / (double) (HS_VOLCANOES - 1);
                    double cx = hx + vx * HS_TRAIL * t, cz = hz + vz * HS_TRAIL * t;
                    double sz = volcSize(vkey, j);
                    double rb = HS_R * widen * (1 - 0.3 * t) * Math.sqrt(sz);
                    double dx = x - cx, dz = z - cz, d2 = dx * dx + dz * dz;
                    double rm = rb * (widen != 1.0 && j == 0 ? CAL_W : 1.0);
                    if (d2 >= rm * rm) continue;
                    double dist = Math.sqrt(d2);
                    int ck = widen != 1.0 && j == 0 ? calderaKind(seed, vkey, hx, hz) : -1;   // 0124 由地质定（站点即 j=0 火山中心）
                    if (ck >= 0) {
                        // 0090 黄石型：高原 + 破火山口（不挖锥体火山口）
                        double rr = dist / (rb * CAL_W);
                        if (rr < 1) {
                            double a = amp * (1 - HS_SUBSIDE * t) * sz * CAL_H;
                            double shp = craterShape(vkey, j, Math.atan2(z - cz, x - cx));
                            double cr = rb * CAL_W;
                            sum += a * calderaShape(rr, rr / (1 + 0.6 * (shp - 1)), ck, (x - cx) / cr, (z - cz) / cr, vkey);
                        }
                        continue;
                    }
                    double r = dist / rb;
                    if (r < 1) {
                        double a = amp * (1 - HS_SUBSIDE * t) * sz, cone = a * hsShape(r, widen);
                        sum += cone;
                        double ang = Math.atan2(z - cz, x - cx);
                        double shp = craterShape(vkey, j, ang), re = r / shp, rcj = craterRadius(vkey, j);   // 0082 火山口轮廓不规则
                        if (re < rcj && widen != 1.0) {
                            // 0084 陆上锥（含凹形分量）先在口沿高度截平再挖（同岛弧层状火山），火山口才有深度
                            // 口沿截平高度随方向（不规则轮廓），往中心渐变到平均口沿高度——否则各方向的截平高度在中心汇成一个点状深坑/尖刺（0085 构造探针墙）
                            double shpC = 1 + (shp - 1) * smoothstep(0, 0.6 * rcj, r);
                            double rimH = a * hsShape(Math.min(0.99, rcj * shpC), widen);
                            sum += Math.min(cone, rimH) - cone;
                            cone = Math.min(cone, rimH);
                        }
                        if (re < 1.6 * rcj) {   // 含缺口
                            if (crat == null) crat = new double[32];
                            // 0100 口深上限按最终高度算：陆上整体再 ×HS_LAND_AMP（调用方），原上限没算这一倍——火山口缩小后口深达 0.8×半径×1.9，
                            // 口壁成墙（构造探针 seed 7 (8225,6204) 4 格落差 26.9）
                            double fin = a * (widen != 1.0 ? HS_LAND_AMP : 1);
                            if (nc < 8) { crat[nc * 4] = cone; crat[nc * 4 + 1] = a * craterDepth(vkey, j, re, ang, 0.8 * rcj * rb / Math.max(1, fin)); crat[nc * 4 + 2] = j; nc++; }
                        }
                    }
                }
            }
        }
        // 0082 老火山口按本锥在此处的占比挖（≥0.55 全深、≤0.35 不挖），活火山全深——被年轻火山盖住的老火山口自然消失（原一律挖，老火山口在相邻新锥上咬出正圆坑）
        for (int k = 0; k < nc; k++) {
            double share = sum > 1e-9 ? crat[k * 4] / sum : 0;
            int jj = (int) crat[k * 4 + 2];   // 活火山（链上最年轻）不会被盖住，全深
            sum -= crat[k * 4 + 1] * (jj == 0 ? 1 : smoothstep(0.35, 0.55, share));
        }
        return sum;
    }

    /** 碰撞极性判据：A 向 B 推进的速度 − B 向 A 推进的速度（板心速度投影到两板中心连线）。 */
    private static double pairPush(double[] a, double[] b) {
        double nx = b[PR_CX] - a[PR_CX], nz = b[PR_CZ] - a[PR_CZ];
        double l = Math.sqrt(nx * nx + nz * nz);
        if (l < 1e-9) return 0;
        nx /= l; nz /= l;
        double avx = -a[PR_OMEGA] * (a[PR_CZ] - a[PR_POLE_Z]), avz = a[PR_OMEGA] * (a[PR_CX] - a[PR_POLE_X]);
        double bvx = -b[PR_OMEGA] * (b[PR_CZ] - b[PR_POLE_Z]), bvz = b[PR_OMEGA] * (b[PR_CX] - b[PR_POLE_X]);
        return (avx * nx + avz * nz) + (bvx * nx + bvz * nz);   // pushA − pushB，pushB = −vB·n
    }

    /** 热点格点 {x, z, 幅度}；无热点 {NaN}（缓存）。 */
    private static double[] hotspotSite(Work w, long seed, long gx, long gz) {
        long id = mix(mix(seed ^ 0x407590L, gx), gz);
        int slot = (int) (id & (HS_CACHE - 1));
        if (w.hsKey[slot] == id) return w.hsVal[slot];
        double[] v;
        if (hash01(seed, id, 1) >= HS_PROB) {
            v = new double[] {Double.NaN};
        } else {
            v = new double[] {(gx + 0.5 + 0.8 * (hash01(seed, id, 2) - 0.5)) * HS_GRID,
                (gz + 0.5 + 0.8 * (hash01(seed, id, 3) - 0.5)) * HS_GRID,
                lerp(0.7, 1.0, hash01(seed, id, 4)) * HS_H};
        }
        w.hsKey[slot] = id;
        w.hsVal[slot] = v;
        return v;
    }

    private static final int HS_CACHE = 4096;

    /** 瓣的归一化椭圆距离 q/R（带收尖：沿轴 +u 一端宽度乘 1−k·t/√(1+t²)，光滑、恒正）。 */
    private static double lobeQ(double dx, double dz, double r, double cs, double sn, double el, double tk) {
        double proj = dx * cs + dz * sn, perp = -dx * sn + dz * cs;
        double u = proj * el;
        double wf = 1;
        if (tk > 0) {
            double t = u / r;
            wf = 1 - tk * t / Math.sqrt(1 + t * t);
        }
        double v = perp / (el * wf);
        return Math.sqrt(u * u + v * v) / r;
    }

    /** 陆瓣值：(短轴半宽/主瓣半径)·(1−q) ≈ 到瓣边的短轴向距离 / 主瓣半径。
     *  直接用 1−q 时窄瓣（半岛、收尖端）的梯度 ∝ 1/宽度（90 格宽的半岛是主陆块的 ~25 倍）→
     *  地壳过渡带压到十几格 → 海岸陡墙。远处（值 < −0.45，地壳恒 0）改回 1−q 的斜率以限制作用半径。 */
    private static double lobeVal(double dx, double dz, double r, double cs, double sn, double el, double tk, double rref) {
        double proj = dx * cs + dz * sn, perp = -dx * sn + dz * cs;
        double u = proj * el;
        double wf = 1;
        if (tk > 0) {
            double t = u / r;
            wf = 1 - tk * t / Math.sqrt(1 + t * t);
        }
        double v = perp / (el * wf);
        double q = Math.sqrt(u * u + v * v) / r;
        double m0 = r * el * wf / rref;
        double m = Math.sqrt(m0 * m0 + LOBE_M_MIN * LOBE_M_MIN);   // 光滑下限：窄瓣梯度至多 ~2 倍主陆块，且作用半径有界（性能）
        double val = m * (1 - q);
        if (q < 1) {
            // 0080b：主体瓣内部抬回 ~1（三次项在边缘 q=1 处值与斜率都为 0 → 海岸梯度不变）；
            // 窄瓣（m<0.35，半岛/收尖端）不抬，否则其地壳过渡带变陡
            double u1 = 1 - q;
            val += (1 - m) * smoothstep(0.35, 0.6, m) * u1 * u1 * u1;
        }
        if (val < LOBE_KINK) val = LOBE_KINK - (q - (1 - LOBE_KINK / m));
        return val;
    }

    /** 主导陆核：{值 max(1−r/R), 主瓣中心 x, z}；无则 null（细胞归板用，不含扰动）。 */
    private static double[] pangaeaCore(Work w, long seed, double x, double z) {
        long gx0 = (long) Math.floor(x / PANGAEA_GRID), gz0 = (long) Math.floor(z / PANGAEA_GRID);
        double best = PANGAEA_FLOOR;
        double[] out = null;
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                double[] c = contSite(w, seed, gx, gz);
                if (c.length == 1) continue;
                for (int o = 0; o < c.length; o += LOBE_STRIDE) {
                    if (c[o + 7] != 0) continue;
                    double val = lobeVal(x - c[o], z - c[o + 1], c[o + 2], c[o + 3], c[o + 4], c[o + 5], c[o + 6], c[o + 8]);
                    if (val > best) { best = val; out = new double[] {val, c[0], c[1]}; }
                }
            }
        }
        return out;
    }

    /** 古大陆场：max_k(1 − r_k/R_k) + 轮廓扰动；>0 为陆核内。连续（max 与噪声均连续）。 */
    private static double pangaea(Work w, long seed, double x, double z, double shape) {
        long gx0 = (long) Math.floor(x / PANGAEA_GRID), gz0 = (long) Math.floor(z / PANGAEA_GRID);
        // 下限 PANGAEA_FLOOR：低于它时 f+扰动 必在陆核边缘之外（地壳恒 0），取 max 不改变结果，
        // 却允许按距离下界剪掉远处陆核（椭圆距离 ≥ 0.75×欧氏距离）
        double best = PANGAEA_FLOOR;
        // 5×5 陆核块，4 路缓存（各候选板块漂移后可能落在相邻块，单路会来回刷新）
        long bkey = mix(mix(seed ^ 0xB10CL, gx0), gz0);   // 两次混合（a·K^b 在负坐标下 (1,−1)/(−1,1) 碰撞）
        ContBlock blk = null;
        for (int q = 0; q < CB_WAYS; q++) if (w.cblk[q].key == bkey) { blk = w.cblk[q]; break; }
        if (blk == null) {
            blk = w.cblk[w.cbNext];
            w.cbNext = (w.cbNext + 1) % CB_WAYS;
            blk.n = 0;
            for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {   // 半径 2：最大影响半径 ~1.7 格距 < 跨三格最近距离
                for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                    double[] c = contSite(w, seed, gx, gz);
                    if (c.length == 1) continue;
                    for (int o = 0; o < c.length; o += LOBE_STRIDE) {   // 瓣连续存放 + 预算剪枝半径²
                        int i = blk.n++;
                        blk.lx[i] = c[o]; blk.lz[i] = c[o + 1]; blk.lr[i] = c[o + 2];
                        blk.lc[i] = c[o + 3]; blk.ls[i] = c[o + 4]; blk.le[i] = c[o + 5];
                        blk.lk[i] = c[o + 6]; blk.lsea[i] = c[o + 7] != 0; blk.lref[i] = c[o + 8];
                        // q ≥ min(扁率, 1/(扁率·(1+收尖)))×欧氏距离/R；陆瓣值 ≥ FLOOR ⇔ q ≤ 1 − KINK/m_min + (KINK − FLOOR)
                        double qf = Math.min(c[o + 5], 1 / (c[o + 5] * (1 + c[o + 6])));
                        double mm = c[o + 2] * c[o + 5] * (1 - c[o + 6]) / c[o + 8];
                        double mMin = Math.sqrt(mm * mm + LOBE_M_MIN * LOBE_M_MIN);
                        double qMax = blk.lsea[i] ? 1.0 : 1 - LOBE_KINK / mMin + (LOBE_KINK - PANGAEA_FLOOR);
                        double reach = qMax * c[o + 2] / qf;
                        blk.lreach2[i] = reach * reach;
                    }
                }
            }
            blk.gx0 = gx0;
            blk.gz0 = gz0;
            java.util.Arrays.fill(blk.sub, null);
            blk.key = bkey;
        }
        // 两遍：先硬最大，再按 SOFT_PANGAEA 宽度软化（瓣交界处海岸/陆坡不留折痕）；下限本身也算一个元素
        int nv = 0;
        double sea = 0;
        double swq = PANGAEA_GRID / SUB;
        int qsx = (int) Math.min(SUB - 1, Math.max(0, Math.floor((x - blk.gx0 * PANGAEA_GRID) / swq)));
        int qsz = (int) Math.min(SUB - 1, Math.max(0, Math.floor((z - blk.gz0 * PANGAEA_GRID) / swq)));
        int qs = qsz * SUB + qsx;
        if (blk.sub[qs] == null) {
            // 子格列表：影响半径与子格相交的瓣（子格内任何点都在剪枝半径外的瓣可安全略去），保持原序
            double rx0 = blk.gx0 * PANGAEA_GRID + qsx * swq, rz0 = blk.gz0 * PANGAEA_GRID + qsz * swq;
            int[] list = new int[blk.n];
            int cnt = 0;
            for (int i = 0; i < blk.n; i++) {
                double ddx = Math.max(0, Math.max(rx0 - blk.lx[i], blk.lx[i] - (rx0 + swq)));
                double ddz = Math.max(0, Math.max(rz0 - blk.lz[i], blk.lz[i] - (rz0 + swq)));
                if (ddx * ddx + ddz * ddz < blk.lreach2[i]) list[cnt++] = i;
            }
            blk.sub[qs] = list;
            blk.subLen[qs] = cnt;
        }
        int[] list = blk.sub[qs];
        for (int k = 0, kEnd = blk.subLen[qs]; k < kEnd; k++) {
            int i = list[k];
            double dx = x - blk.lx[i], dz = z - blk.lz[i];
            if (dx * dx + dz * dz >= blk.lreach2[i]) continue;
            if (blk.lsea[i]) {   // 内海：负瓣（bell 光滑归零）
                double q = lobeQ(dx, dz, blk.lr[i], blk.lc[i], blk.ls[i], blk.le[i], blk.lk[i]);
                if (q < 1) sea += SEA_DEPTH * bell(q);
                continue;
            }
            double val = lobeVal(dx, dz, blk.lr[i], blk.lc[i], blk.ls[i], blk.le[i], blk.lk[i], blk.lref[i]);
            if (val > PANGAEA_FLOOR - SOFT_PANGAEA) {
                w.lobeV[nv++] = val;
                if (val > best) best = val;
            }
        }
        if (nv == 0) {
            w.lastGap = 0;
            w.lastSec = PANGAEA_FLOOR;
            return PANGAEA_FLOOR - sea + shape;
        }
        double sp = softTerm(best - PANGAEA_FLOOR, SOFT_PANGAEA);
        // 0121 次大瓣：陆块由陆核瓣拼成，相邻两瓣的接缝 = 古缝合线（古造山带：阿巴拉契亚/乌拉尔型）
        double sec = PANGAEA_FLOOR;
        boolean skipped = false;
        for (int i = 0; i < nv; i++) {
            double v = w.lobeV[i];
            sp += softTerm(best - v, SOFT_PANGAEA);
            if (!skipped && v == best) { skipped = true; continue; }
            if (v > sec) sec = v;
        }
        w.lastGap = best - sec;
        w.lastSec = sec;
        return best + SOFT_PANGAEA * (sp - 1) / 6 - sea + shape;
    }

    private static final double[] COS2K = new double[4], SIN2K = new double[4];
    private static final double[] FRAME_COS = new double[4], FRAME_SIN = new double[4];
    private static final double[] OCT_COS = new double[8], OCT_SIN = new double[8];
    static {
        for (int k = 0; k < 4; k++) {
            FRAME_COS[k] = StrictMath.cos(k * Math.PI / 4);
            FRAME_SIN[k] = StrictMath.sin(k * Math.PI / 4);
            COS2K[k] = StrictMath.cos(2 * k * Math.PI / 4);
            SIN2K[k] = StrictMath.sin(2 * k * Math.PI / 4);
        }
        for (int o = 0; o < 8; o++) {
            OCT_COS[o] = StrictMath.cos(0.61 * (o + 1));
            OCT_SIN[o] = StrictMath.sin(0.61 * (o + 1));
        }
    }

    // ===== C1 软最小/软最大（0077）=====
    // 对称软最小：S = Σ φ((d_i − dmin)/k)，φ(t) = (1−t)³（t≥1 为 0）；softmin = dmin − k(S−1)/6。
    // 与求和顺序无关；两元素相等处左右导数都等于两梯度的平均（φ'(0) = −3 与 1/6 相消）→ C1，
    // 且只有一个元素时退化为精确最小值。软最大同理取负。

    private static double softTerm(double t, double k) {
        if (t >= k) return 0;
        double u = 1 - Math.max(0, t) / k;
        return u * u * u;
    }

    private static double softMinFinish(double hardMin, double sum, double k) {
        return hardMin - k * (Math.max(1, sum) - 1) / 6;
    }

    /** bell 的导数 d/dt (1−t²)²。 */
    private static double bellD(double t) {
        if (t >= 1 || t <= -1) return 0;
        return -4 * t * (1 - t * t);
    }

    /** asymBell 对 s 的导数。 */
    private static double asymBellD(double s, double c, double wl, double wr) {
        return s < c ? -bellD((c - s) / wl) / wl : bellD((s - c) / wr) / wr;
    }

    // ===== 褶皱冲断带（0077）=====

    /** 平行于变形前缘的背斜山脊：t = 离板界的有向距离（其等值线与板界平行），
     *  ((1+cos)/2)² → 背斜窄圆、向斜宽缓（扎格罗斯型）；沿走向相位漂移（雁列）与倾伏（首尾收敛）。 */
    /**
     * 褶皱波（0..1）。0093：原按到板界距离 t 画正弦 + 大尺度相位漂移（λ3200）/倾伏（λ1900），在玩家尺度上是几千格长、等间距的笔直平行线
     * （用户"过直的褶皱带是什么意思"→"做吧"）。真实褶皱带（扎格罗斯、阿巴拉契亚岭谷、侏罗山）：鲸背状背斜，长十几到几十公里、两端倾伏，
     * 相邻背斜雁列错开，整体弧形弯曲、间距不一。→ ① t 随 λ600 噪声左右扭 ±60 格（山脊弯曲）；② 相位再加 λ800 ±0.45 波长（雁列错开）；
     * ③ 每条背斜（按脊序号 k）用各自种子的 λ350 二维噪声分段，段间倾伏到 45%（剖面仍可数出 ≥3 条，构造探针）；高度 0.75–1.0 倍。
     */
    private static double foldWave(long seed, double wx, double wz, double t, double[] dOut) {
        dOut[0] = 0;
        double phase = FOLD_PHASE_VAR * noise(seed ^ 0xF01D1L, wx, wz, FOLD_PHASE_WL, 2)
                     + 0.45 * noise(seed ^ 0xF01D3L, wx, wz, 800, 2);
        double plunge = smoothstep(-0.25, 0.35, noise(seed ^ 0xF01D2L, wx, wz, FOLD_PLUNGE_WL, 2));
        if (plunge <= 0) return 0;
        double tw = t + 60 * noise(seed ^ 0xF01D4L, wx, wz, 600, 2);
        double u = tw / FOLD_WL + phase;
        double[] sc = new double[2];
        sinCosP(2 * Math.PI * u, sc);
        double r = 0.5 + 0.5 * sc[1];
        // 背斜分段：脊序号 k（槽底处 r=0，序号在此切换不留痕）
        long k = (long) Math.floor(u + 0.5);
        double amp = 0.75 + 0.25 * hash01(seed, k, 0xF01D7L);
        // 分段用按脊序号换种子的二维噪声（λ350）——首版用沿走向坐标 along = −wx·nz + wz·nx，远坐标（~10⁶）处法向微变即让 along 大跳、
        // 分段相位乱跳成单格 19 格的墙（构造探针远坐标窗 3831 对）
        double whale = 0.45 + 0.55 * smoothstep(-0.2, 0.3, noise(mix(seed ^ 0xF01D5L, k), wx, wz, 350, 2));
        double g = 1.25 * plunge * whale * amp;   // ×1.25：分段与高度差使平均降到 ~0.6，补回大半（背斜核部最高 ~1.25 倍原高）
        dOut[0] = g * 2 * r * (-0.5 * sc[0]) * 2 * Math.PI / FOLD_WL;   // d/dt（忽略分段与扭曲的导数：只用于沟谷定向）
        return g * r * r;
    }

    // ===== 沟谷定向用的坡度替代（0078）=====
    // 坡度场只给侵蚀沟谷定方向，不必与高度逐点一致，但必须足够光滑：脊顶处坡度≈0、方向对任何
    // 二阶导跳变都极敏感（bell 边缘、不对称山体两侧曲率不同、smoothstep 端点），会被放大成一条
    // 贯穿主脊的坡度折线（晕渲中的"白线"）。故用 C2 的对称替代：(1−t²)³ 与五次 smootherstep 的导数。

    /** d/dt (1−t²)³（C1：端点与中心的二阶行为连续）。 */
    private static double bell3D(double t) {
        if (t >= 1 || t <= -1) return 0;
        double q = 1 - t * t;
        return -6 * t * q * q;
    }

    /** 不对称山体的定向替代：以平均半宽的对称 (1−t²)³ 求导（脊顶两侧曲率一致）。 */
    private static double dirBellD(double s, double c, double wl, double wr) {
        double wa = 0.5 * (wl + wr);
        return bell3D((s - c) / wa) / wa;
    }

    /** 五次 smootherstep 的导数（端点处一、二阶都为 0）。 */
    private static double smootherD(double a, double b, double t) {
        double x = (t - a) / (b - a);
        if (x <= 0 || x >= 1) return 0;
        return 30 * x * x * (1 - x) * (1 - x) / (b - a);
    }

    // ===== 枝状侵蚀沟谷（0077）=====

    /** 沿坡向逐级分叉的沟谷（侵蚀滤波）：每一级在 5×5 抖动格点上铺"平行于坡向"的条纹
     *  （沟谷顺坡而下），按距离核加权平均；本级条纹的坡度回加到坡向上，下一级（半波长）
     *  的沟谷就沿"大沟谷的谷坡"走向主谷——逐级汇入，形成枝状水系的外观。
     *  g = 起始坡度矢量（山体包络的解析坡度，格/格）；返回高度增量（格），切深 ∝ 山高。 */
    private static double erosionGullies(long seed, double x, double z, double gx, double gz,
                                         double fallC, double fallS, double env) {
        double h = 0, L = ERO_WL, amp = ERO_SHARE * env, capDecay = 1;
        double[] sc = new double[2];
        for (int o = 0; o < ERO_OCT; o++) {
            double gl = Math.sqrt(gx * gx + gz * gz);
            // 走向用"轴"（条纹是偶函数，方向正负无关）：倍角矢量 A = (gx²−gz², 2gxgz) + ε²·备用轴。
            // 坡度沿一条线过 0（主脊/鞍部）时 A 连续、轴不变；有符号单位矢量在那里会塌缩/翻转
            //（实测主脊上 16 格内冒出 66 格尖脊）。备用轴 = 板界法向 → 主脊上沟谷垂直山脉跨脊延续。
            double ax = gx * gx - gz * gz + ERO_AXIS_EPS2 * fallC;
            double ay = 2 * gx * gz + ERO_AXIS_EPS2 * fallS;
            double al = Math.sqrt(ax * ax + ay * ay) + 1e-12;
            double c2 = ax / al, s2 = ay / al;
            double dx, dz;   // 半角还原（两分支在交界只差整体符号 → 偶函数条纹连续）
            if (c2 >= 0) {
                dx = Math.sqrt(0.5 * (1 + c2));
                dz = s2 / (2 * dx);
            } else {
                dz = Math.sqrt(0.5 * (1 - c2));
                dx = s2 / (2 * dz);
            }
            double px = -dz, pz = dx;                            // 等高线方向：条纹沿坡向、跨等高线变化
            double steep = 0.9 + 0.1 * smoothstep(0.0, 0.10, gl);   // 脊顶/平顶也被切（0086 下限 0.5→0.9：包络宽肩平缓处原只切一半，高山区成台地）
            double R = ERO_KERNEL * L, R2 = R * R;   // 核小 → 方向转动引起的相位飞转小（相位 ∝ |q|）
            long gx0 = (long) Math.floor(x / L), gz0 = (long) Math.floor(z / L);
            double C = 0, S = 0, W = 0;
            long os = mix(seed ^ 0xE705AL, o);
            double jh = 0.5 * ERO_JITTER * L;   // 格点在格内的最大偏移
            for (long j = gz0 - 2; j <= gz0 + 2; j++) {
                // 包围盒剔除：格点可能落在 [格心 ± jh] 内，盒到查询点距离 ≥ R 的格子不可能进核（结果不变）
                double bz = Math.max(0, Math.abs(z - (j + 0.5) * L) - jh);
                if (bz >= R) continue;
                for (long i = gx0 - 2; i <= gx0 + 2; i++) {
                    double bx = Math.max(0, Math.abs(x - (i + 0.5) * L) - jh);
                    if (bx * bx + bz * bz >= R2) continue;
                    long hv = mix(mix(os, i), j);   // 一次混合出两个抖动（高/低 26 位）
                    double cx = (i + 0.5 + ERO_JITTER * (((hv >>> 38) & 0x3FFFFFF) * (1.0 / (1 << 26)) - 0.5)) * L;
                    double cz = (j + 0.5 + ERO_JITTER * (((hv >>> 6) & 0x3FFFFFF) * (1.0 / (1 << 26)) - 0.5)) * L;
                    double qx = x - cx, qz = z - cz;
                    double r2 = (qx * qx + qz * qz) / R2;
                    if (r2 >= 1) continue;
                    double u = 1 - r2;
                    double wgt = u * u * u;
                    sinCosP(2 * Math.PI * (qx * px + qz * pz) / L, sc);
                    C += wgt * sc[1];
                    S += wgt * sc[0];
                    W += wgt;
                }
            }
            double inv = 1 / (W + 1e-6);
            double val = C * inv;                                // +1 脊，−1 沟
            double k = -S * inv * 2 * Math.PI / L;               // ∂val/∂(q·p)
            double cap = ERO_CAP * capDecay;
            // 走向场强度门：方向场在孤立点上必然为 0（拓扑奇点），绕奇点条纹走向旋转、越近越快，
            // 经过附近的断面会出现单格几十格的跳变（实测 30 格）。强度弱处按 |A|/(|A|+κ) 连续压低切深。
            double coh = (al - 1e-12) / (al + ERO_COH_K);
            double a = amp / Math.sqrt(1 + (amp / cap) * (amp / cap)) * steep * coh;   // 光滑饱和（硬 min 会沿等高线留折线）
            capDecay *= ERO_DECAY;
            // 0086 不对称：岭只比包络高 0.4a、谷切到 −a（真实山地 = 抬升的块体被河谷切开，山脊高度≈包络，谷才是"减出来的"）。
            // 原对称 ±a 时岭谷高差只有 2a 且岭也被抬高——高山区成"抬高的台地 + 小鼓包"
            h += a * (0.7 * val - 0.3);
            gx += ERO_FEED * a * k * px;
            gz += ERO_FEED * a * k * pz;
            L *= 0.5;
            amp *= ERO_DECAY;
        }
        return h;
    }

    // ===== 位精确三角（纯算术多项式；StrictMath 太慢，Math.* 在 JIT 前后可差 1 ulp）=====

    private static double cosP(double t) {
        double tp = 2 * Math.PI;
        t -= tp * Math.floor(t / tp + 0.5);
        double hh = 0.5 * t, h2 = hh * hh;
        double s = hh * (1 - h2 / 6 * (1 - h2 / 20 * (1 - h2 / 42 * (1 - h2 / 72 * (1 - h2 / 110)))));
        double c = 1 - h2 / 2 * (1 - h2 / 12 * (1 - h2 / 30 * (1 - h2 / 56 * (1 - h2 / 90 * (1 - h2 / 132)))));
        return c * c - s * s;
    }

    /** sin/cos：约化到 [−π, π]，再用半角 [−π/2, π/2] 上的泰勒多项式（误差 ~1e-9）+ 倍角公式。 */
    private static void sinCosP(double t, double[] out) {
        double tp = 2 * Math.PI;
        t -= tp * Math.floor(t / tp + 0.5);
        double hh = 0.5 * t, h2 = hh * hh;
        double s = hh * (1 - h2 / 6 * (1 - h2 / 20 * (1 - h2 / 42 * (1 - h2 / 72 * (1 - h2 / 110)))));
        double c = 1 - h2 / 2 * (1 - h2 / 12 * (1 - h2 / 30 * (1 - h2 / 56 * (1 - h2 / 90 * (1 - h2 / 132)))));
        out[0] = 2 * s * c;
        out[1] = c * c - s * s;
    }

    /** 山体纹理 ∈ [0,1]，均值 ~0.5：扭曲域上的侵蚀型 fbm（圆顶脊 + 软化 V 谷，无平行条纹）。
     *  th = 谷向朝向下标（×45°），stA/stC = 沿谷/跨谷的波长倍数。 */
    private static double mountainTexture(long seed, double x, double z, int th, double stA, double stC) {
        double wx0 = x + MTN_TEX_WARP * noise(seed ^ 0x7E1A1L, x, z, MTN_TEX_WARP_WL, 2);
        double wz0 = z + MTN_TEX_WARP * noise(seed ^ 0x7E2B2L, x, z, MTN_TEX_WARP_WL, 2);
        double ct = FRAME_COS[th], st = FRAME_SIN[th];   // 朝向 th·45°
        double ux = (wx0 * ct + wz0 * st) / stA;
        double uz = (-wx0 * st + wz0 * ct) / stC;
        double sum = 0, amp = 1, norm = 0, wl = MTN_TEX_WL;
        for (int o = 0; o < MTN_TEX_OCT; o++) {
            // 每倍频旋转（打破值噪声的轴向格纹）
            double ca = OCT_COS[o], sa = OCT_SIN[o];
            double rx = ux * ca - uz * sa, rz = ux * sa + uz * ca;
            double nv = perlin(mix(seed, 0x51D6EL + o), rx, rz, wl);
            // 侵蚀型：|n| 零线=V 形谷（软化成窄谷底），极值=圆顶山脊——山脊宽圆、谷窄，
            // 与真实被河流切割的山地同型（旧版 1−|n| 是孤立蚯蚓脊）
            double r = Math.sqrt(nv * nv + 0.004);
            sum += amp * r;
            norm += amp;
            amp *= MTN_TEX_PERSIST;
            wl *= 0.5;
        }
        return clamp01(sum / norm / 0.95);
    }

    /** 光滑最大值（k=过渡宽度，C1）。 */
    private static double softMax(double a, double b, double k) {
        double h = Math.max(k - Math.abs(a - b), 0) / k;
        return Math.max(a, b) + h * h * k * 0.25;
    }

    /** 光滑凸包 (1−t²)²，|t|≥1 为 0（C1）。 */
    private static double bell(double t) {
        double a = Math.abs(t);
        if (a >= 1) return 0;
        double q = 1 - a * a;
        return q * q;
    }

    /** 不对称凸包：中心 c，左宽 wl（s<c），右宽 wr（s>c）。 */
    private static double asymBell(double s, double c, double wl, double wr) {
        return s < c ? bell((c - s) / wl) : bell((s - c) / wr);
    }

    private static double smoothstep(double a, double b, double t) {
        double x = clamp01((t - a) / (b - a));
        return x * x * (3.0 - 2.0 * x);
    }

    // ===== 值噪声基元 =====

    private static double noise(long seed, double x, double z, double baseWavelength, int octaves) {
        double sum = 0, amp = 1, norm = 0, wl = baseWavelength;
        for (int o = 0; o < octaves; o++) {
            sum += amp * noise1(mix(seed, 7777L + o), x, z, wl);
            norm += amp;
            amp *= 0.55;
            wl *= 0.5;
        }
        return sum / norm;
    }

    /** 单倍频值噪声 ∈ [−1,1]（五次平滑插值 → C2，坡度无折痕）。 */
    private static double noise1(long os, double x, double z, double wl) {
        double xw = x / wl, zw = z / wl;
        double gx = Math.floor(xw), gz = Math.floor(zw);
        double fx = quintic(xw - gx), fz = quintic(zw - gz);
        long ix = (long) gx, iz = (long) gz;
        double v00 = lat01(os, ix, iz), v10 = lat01(os, ix + 1, iz);
        double v01 = lat01(os, ix, iz + 1), v11 = lat01(os, ix + 1, iz + 1);
        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz) * 2.0 - 1.0;
    }

    /** 梯度（Perlin）噪声 ∈ ~[−1,1]：零等值线不规则（值噪声的零线是方形蚯蚓环）。 */
    private static double perlin(long os, double x, double z, double wl) {
        double px = x / wl, pz = z / wl;
        double gx = Math.floor(px), gz = Math.floor(pz);
        double fx = px - gx, fz = pz - gz;
        long ix = (long) gx, iz = (long) gz;
        double n00 = grad(os, ix, iz, fx, fz), n10 = grad(os, ix + 1, iz, fx - 1, fz);
        double n01 = grad(os, ix, iz + 1, fx, fz - 1), n11 = grad(os, ix + 1, iz + 1, fx - 1, fz - 1);
        double u = quintic(fx), v = quintic(fz);
        return lerp(lerp(n00, n10, u), lerp(n01, n11, u), v) * 1.42;
    }

    private static final double[] GX = new double[16], GZ = new double[16];
    static {
        for (int i = 0; i < 16; i++) {
            double a = 2 * Math.PI * (i + 0.5) / 16;
            GX[i] = StrictMath.cos(a);
            GZ[i] = StrictMath.sin(a);
        }
    }

    private static double grad(long os, long ix, long iz, double dx, double dz) {
        int g = (int) (mix(os, ix * 0x9E3779B97F4A7C15L ^ iz) >>> 60);   // 16 向量表（省 cos/sin）
        return GX[g] * dx + GZ[g] * dz;
    }

    /** 不归一的 Perlin fBm（首倍频幅度 1，逐级 ×persist）。 */
    private static double perlinFbmP(long seed, double x, double z, double wl, int octaves, double persist) {
        double sum = 0, amp = 1;
        for (int o = 0; o < octaves; o++) {
            sum += amp * perlin(mix(seed, 9191L + o), x, z, wl);
            amp *= persist;
            wl *= 0.5;
        }
        return sum;
    }

    private static double perlinFbm(long seed, double x, double z, double wl, int octaves) {
        double sum = 0, amp = 1, norm = 0;
        for (int o = 0; o < octaves; o++) {
            sum += amp * perlin(mix(seed, 9191L + o), x, z, wl);
            norm += amp;
            amp *= 0.5;
            wl *= 0.5;
        }
        return sum / norm;
    }

    /** 噪声格点值 ∈ [0,1)（单次混合；格点坐标先乘大奇数再异或，避免 (ix,iz) 对称碰撞）。 */
    private static double lat01(long os, long ix, long iz) {
        return (mix(os, ix * 0x9E3779B97F4A7C15L ^ iz) >>> 11) * (1.0 / (1L << 53));
    }

    private static double quintic(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : Math.min(1.0, v);
    }

    // ===== 0082 火山 =====

    /** 火山年龄类型：链上第 0 座（最年轻）活火山，第 1、2 座死火山（破火山口），更老的没有火山口。 */
    public static final int VOLC_ACTIVE = 0, VOLC_EXTINCT = 1, VOLC_OLD = 2;

    public static int volcanoKind(int j) {
        return j == 0 ? VOLC_ACTIVE : j <= 2 ? VOLC_EXTINCT : VOLC_OLD;
    }

    /**
     * 火山口半径（占锥体底半径的比例），按火山键随机：活火山口 6–14%，死火山破火山口 10–26%（偏小、偶有大破火山口）。
     * 0085：原一律 14% / 20%——用户"火山口和火山的山体大小有点不成比例……火山口的大小是不是都是一样的"。
     */
    public static double craterRadius(long key, int j) {
        if (j > 2) return 0;
        double u = u01(mix(key, 0xC7A0L + j));
        // 0100 0.06–0.14 / 0.10–0.26 → 0.035–0.06 / 0.04–0.14（多数 ~5%，死火山偶有大火山口）：原火山口占底座 10–14%，每座火山顶都像破火山口
        return j == 0 ? 0.035 + 0.025 * u : 0.04 + 0.10 * u * u * u;
    }

    /** 0085 火山大小系数 0.6–1.4（峰高 ×系数、底半径 ×√系数）——有大有小。 */
    public static double volcSize(long key, int j) {
        return 0.6 + 0.8 * u01(mix(key, 0x51E0L + j));
    }

    /**
     * 火山口深度（占峰高比例），re = 归一距离 / 轮廓倍数。0085：用户"火山口里面都是陡壁，要有一点的变化"——
     * 内壁两段（中间一级塌陷台阶，台阶位置与内壁宽度随方向变）；40% 的死火山口在一侧有缺口（口沿降低 ~0.6 倍口深，马蹄形）。
     */
    static double craterDepth(long key, int j, double re, double ang, double maxD) {
        double rc = craterRadius(key, j);
        if (rc <= 0 || re >= 1.6 * rc) return 0;
        // 口深（占峰高）不超过 maxD（调用方按"0.8 × 火山口半径（格）/ 峰高"给）——火山口变小、山体加高后，按峰高比例的口深让内壁成墙
        //（构造探针：岛弧层状火山 4 格落差 ≥24）
        double d = Math.min(j == 0 ? 0.22 : 0.30, maxD);
        double v = 0;
        if (re < rc) {
            double t = 1 - re / rc;   // 0 口沿 … 1 中心
            double b = 0.35 + 0.15 * Math.sin(2 * ang + 6.283 * u01(mix(key, 0xB0L + j)));
            double steep = 0.8 + 0.4 * (0.5 + 0.5 * Math.sin(3 * ang + 6.283 * u01(mix(key, 0xB1L + j))));
            double tt = 1 - Math.pow(1 - t, steep);   // 口沿 0 → 中心 1（任何方向在中心都到 1；原 min(1, t·steep) 中心随方向不同，成一个点状深坑）
            v = d * (0.55 * smoothstep(0, b, tt) + 0.45 * smoothstep(b + 0.12, Math.min(1, b + 0.5), tt));
        }
        if (j >= 1 && u01(mix(key, 0xB2L + j)) < 0.4) {   // 缺口只给死火山（活火山的岩浆会从缺口溢出）
            double ba = 6.283 * u01(mix(key, 0xB3L + j));
            double dth = Math.atan2(Math.sin(ang - ba), Math.cos(ang - ba));
            v = Math.max(v, d * 0.6 * Math.exp(-(dth * dth) / (2 * 0.3 * 0.3)) * smoothstep(1.6 * rc, 0.9 * rc, re));
        }
        return v;
    }

    /** 0082 混合板块速度（火山链规范中心用；整套求值，只在火山登记时调用）。 */
    public static double[] plateVelocity(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, false);
        return new double[] {d.vbx, d.vbz};
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, double[][]> VOLC_SITES = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long volcSeed = Long.MIN_VALUE;

    /**
     * 0082 热点站点 (gx,gz) 的火山链：每座 {中心 x, z, 锥体底半径（格）, 峰高（自基面）, 链序号 j, 洋上(1)/陆上(0), 站点键, 类型（0 锥 / 2 破火山口）, 0124 破火山口类型（−1 非）}；无站点 → 空。
     * 规范中心：c = 站点 + v(c)·链长·t（地形里每点用本点的混合速度，锥体附近与 v(c) 一致；三次不动点迭代，确定性）。
     * 洋/陆按中心地壳值（洋性 &gt; 0.5 为洋上火山：底半径 ×1、峰高 ×1；陆上 ×1.5、×0.75，同 eval 的两路热点）。
     */
    public static double[][] volcanoChain(long gx, long gz) {
        long seed = requireSeed();
        if (volcSeed != seed) { VOLC_SITES.clear(); volcSeed = seed; }
        long k = mix(mix(seed ^ 0x7017CL, gx), gz);
        double[][] v = VOLC_SITES.get(k);
        if (v != null) return v;
        double[] hsr = hotspotSite(WORK.get(), seed, gx, gz);
        if (hsr.length == 1) {
            v = new double[0][];
        } else {
            v = new double[HS_VOLCANOES][];
            for (int j = 0; j < HS_VOLCANOES; j++) {
                double t = j / (double) (HS_VOLCANOES - 1);
                double cx = hsr[0], cz = hsr[1];
                for (int it = 0; it < 3; it++) {
                    double[] vel = plateVelocity(cx, cz);
                    cx = hsr[0] + vel[0] * HS_TRAIL * t;
                    cz = hsr[1] + vel[1] * HS_TRAIL * t;
                }
                double c = crustValue(cx, cz);
                boolean ocean = 1 - smoothstep(0.30, 0.50, c) > 0.5;
                double widen = ocean ? 1.0 : HS_LAND_WIDEN, sz = volcSize(k, j);
                double peak = hsr[2] * (1 - HS_SUBSIDE * t) * (ocean ? 1 : HS_LAND_AMP) * sz;
                int ck = !ocean && j == 0 ? calderaKind(seed, k, cx, cz) : -1;   // 0124 由地质定（同 hotspots）
                boolean cal = ck >= 0;   // 0090 类型 2 = 黄石型破火山口：底半径 = 高原半径，峰高 = 高原高
                v[j] = new double[] {cx, cz, HS_R * widen * (1 - 0.3 * t) * Math.sqrt(sz) * (cal ? CAL_W : 1), peak * (cal ? CAL_H : 1), j, ocean ? 1 : 0, k, cal ? 2 : 0, ck};
            }
        }
        if (VOLC_SITES.size() > 50_000) VOLC_SITES.clear();
        VOLC_SITES.put(k, v);
        return v;
    }

    /**
     * 0082 覆盖 (x,z) 的火山（中心距 &lt; 1.35 倍底半径）里归一距离最小的一座：
     * {中心 x, z, 底半径, 峰高, j（0 活 / 1–2 死 / ≥3 老）, 洋上, 键, 类型（0 热点 / 1 岛弧层状 / 2 破火山口）, 破火山口类型, 归一距离（0124 第 9 位）}；无 null。
     */
    public static double[] volcanoAt(double x, double z) {
        double[] best = null;
        double bq = 1.35;
        for (double[] vo : volcanoCandidates(x, z)) {
            double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
            if (q < bq) { bq = q; best = vo; }
        }
        if (best == null) return null;
        double[] r = java.util.Arrays.copyOf(best, 10);
        r[9] = bq;   // 0124 第 8 位是破火山口类型，归一距离挪到第 9 位
        return r;
    }

    private static final class VMemo {
        long seed = Long.MIN_VALUE;
        final long[] keys = new long[64];
        final double[][][] lists = new double[64][][];
        VMemo() { java.util.Arrays.fill(keys, Long.MIN_VALUE); }
    }
    private static final ThreadLocal<VMemo> VMEMO = ThreadLocal.withInitial(VMemo::new);

    /**
     * 0082 (x,z) 所在 1000 格格子可能覆盖到的全部火山候选（热点链 ±2 热点格 + 岛弧站点 ±1 格），线程内按格子缓存（每列都要查）。
     * 热点站点 ±2 格：火山离自己的站点最远 ~5200 格，查询点离火山 ≤1.35 倍底半径——±1 格在格边界附近会漏。
     */
    public static double[][] volcanoCandidates(double x, double z) {
        long seed = requireSeed();
        long ax0 = (long) Math.floor(x / ARC_GRID), az0 = (long) Math.floor(z / ARC_GRID);
        long key = mix(mix(seed ^ 0x7C4DL, ax0), az0);
        VMemo m = VMEMO.get();
        if (m.seed != seed) {
            m.seed = seed;
            java.util.Arrays.fill(m.keys, Long.MIN_VALUE);
        }
        int slot = (int) ((key ^ (key >>> 32)) & 63);
        if (m.keys[slot] == key && m.lists[slot] != null) return m.lists[slot];
        java.util.List<double[]> l = new java.util.ArrayList<>();
        double cx = (ax0 + 0.5) * ARC_GRID, cz = (az0 + 0.5) * ARC_GRID;
        long gx0 = (long) Math.floor(cx / HS_GRID), gz0 = (long) Math.floor(cz / HS_GRID);
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                // 距离预筛：站点离本格超过链长 + 锥体半径的不登记（登记一条链要 ~24 次整套求值，冷启动大头）
                double[] hsr = hotspotSite(WORK.get(), seed, gx, gz);
                if (hsr.length == 1 || Math.hypot(hsr[0] - cx, hsr[1] - cz) > HS_TRAIL * 1.2 + HS_R * HS_LAND_WIDEN * 1.35 + ARC_GRID) continue;
                for (double[] vo : volcanoChain(gx, gz)) {
                    if (Math.abs(vo[0] - cx) < 1.35 * vo[2] + ARC_GRID && Math.abs(vo[1] - cz) < 1.35 * vo[2] + ARC_GRID) l.add(vo);
                }
            }
        }
        for (long gz = az0 - 1; gz <= az0 + 1; gz++) {
            for (long gx = ax0 - 1; gx <= ax0 + 1; gx++) {
                double[] vo = arcSite(seed, gx, gz);
                if (vo.length > 1) l.add(vo);
            }
        }
        double[][] arr = l.toArray(new double[0][]);
        m.keys[slot] = key;
        m.lists[slot] = arr;
        return arr;
    }

    // ===== 0082 俯冲带层状火山（富士山/安第斯/日本岛弧型）=====

    static final double ARC_GRID = 1000;   // 火山弧上火山间距密（实测洋–陆俯冲+岛弧上覆侧火山前缘带只占陆海 1.8–2.6%，1800 格网格 ±14000 内只 3 座）
    private static final java.util.concurrent.ConcurrentHashMap<Long, double[]> ARC_SITES = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long arcSeed = Long.MIN_VALUE;

    /**
     * 岛弧火山站点（1000 格一格，格内随机一点）：站点处主导边界是洋–陆俯冲（安第斯型）或洋–洋岛弧，位于上覆板块一侧（有向坐标 &gt;0）、
     * 离边界 200–1400 格（火山前缘带）→ 75% 的合格站点有火山；底半径 180–270、高 95–165（0100），半数活火山（j=0）半数死火山（j=1）；洋上（岛弧）冒出海面成火山岛。
     * 记录同 volcanoChain：{x, z, 底半径, 峰高, j, 洋上, 键, 类型 1, −1}；无 {NaN}。站点判定要整套求值——在求值里调用时用嵌套标记 + 独立缓存，嵌套求值里不再算岛弧火山。
     */
    static double[] arcSite(long seed, long gx, long gz) {
        if (arcSeed != seed) { ARC_SITES.clear(); arcSeed = seed; }
        long k = mix(mix(seed ^ 0xA2C0L, gx), gz);
        double[] v = ARC_SITES.get(k);
        if (v != null) return v;
        if (u01(mix(k, 3)) >= 0.75) {
            v = new double[] {Double.NaN};
            if (ARC_SITES.size() > 200_000) ARC_SITES.clear();
            ARC_SITES.put(k, v);
            return v;
        }
        double cx = (gx + 0.2 + 0.6 * u01(mix(k, 1))) * ARC_GRID, cz = (gz + 0.2 + 0.6 * u01(mix(k, 2))) * ARC_GRID;
        boolean[] g = ARC_GUARD.get();
        boolean was = g[0];
        Diag d = new Diag();
        g[0] = true;
        try {
            eval(seed, cx, cz, d, false);   // 边界类型/侧/距离/地壳值宏观求值就有（省一半）
        } finally {
            g[0] = was;
        }
        boolean ok = (d.kind == KIND_SUBDUCTION || d.kind == KIND_ARC) && d.side > 0 && d.e1 > 200 && d.e1 < 1400
            && u01(mix(k, 3)) < 0.75;
        if (ok) {
            double r = 180 + 90 * u01(mix(k, 4)), h = 95 + 70 * u01(mix(k, 5));   // 0085 高 80–140 → 110–190；0100 半径 300–450 → 180–270、高 → 95–165（层状火山原放大 ×16，比黄石还大）
            int j = u01(mix(k, 6)) < 0.5 ? 0 : 1;
            v = new double[] {cx, cz, r, h, j, d.crust < 0.5 ? 1 : 0, k, 1, -1};
        } else {
            v = new double[] {Double.NaN};
        }
        if (ARC_SITES.size() > 200_000) ARC_SITES.clear();
        ARC_SITES.put(k, v);
        return v;
    }

    /** 岛弧层状火山高度：凹形锥 (1−q)^1.8（山坡陡、山顶尖），顶上火山口（轮廓不规则）。 */
    private static double arcVolcanoes(Work w, long seed, double x, double z) {
        long gx0 = (long) Math.floor(x / ARC_GRID), gz0 = (long) Math.floor(z / ARC_GRID);
        long ck = mix(mix(seed ^ 0xA2C1L, gx0), gz0);
        if (w.arcCell != ck || w.arcSites == null) {   // 线程内：同一 1000 格格子的 9 个站点只查一次（求值是最热路径）
            java.util.List<double[]> l = new java.util.ArrayList<>(2);
            for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
                for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                    double[] v = arcSite(seed, gx, gz);
                    if (v.length > 1) l.add(v);
                }
            }
            w.arcSites = l.toArray(new double[0][]);
            w.arcCell = ck;
        }
        double sum = 0;
        for (double[] v : w.arcSites) {
            double dx = x - v[0], dz = z - v[1];
            double q = Math.sqrt(dx * dx + dz * dz) / v[2];
            if (q >= 1) continue;
            int j = (int) v[4];
            double cone = v[3] * Math.pow(1 - q, 1.8);
            double ang = Math.atan2(dz, dx);
            double shp = craterShape((long) v[6], j, ang), re = q / shp;
            double rc = craterRadius((long) v[6], j);
            if (re < rc) {
                // 尖锥在火山口半径处已比峰顶低 ~24%：先在口沿高度截平再挖（原直接从锥面减，口底与口沿几乎一样高，火山口只 ~5 格深）
                double shpC = 1 + (shp - 1) * smoothstep(0, 0.6 * rc, q);   // 同热点：中心渐变到平均口沿高度
                double rimH = v[3] * Math.pow(1 - Math.min(0.99, rc * shpC), 1.8);
                cone = Math.min(cone, rimH);
            }
            sum += cone - v[3] * craterDepth((long) v[6], j, re, ang, 0.8 * rc * v[2] / Math.max(1, v[3]));
        }
        return sum;
    }

    /** 0082 火山口轮廓（按角度的半径倍数 0.75–1.3，三个谐波，相位随火山键）——地形与液面约束同一函数，两边吻合。 */
    public static double craterShape(long key, int j, double ang) {
        long h = mix(key, 0xC4A7L + j);
        return 1 + 0.16 * Math.sin(2 * ang + 6.283 * u01(mix(h, 1))) + 0.10 * Math.sin(3 * ang + 6.283 * u01(mix(h, 2)))
                 + 0.06 * Math.sin(5 * ang + 6.283 * u01(mix(h, 3)));
    }

    /** 0082 河网用：与方框 [x0,x1]×[z0,z1] 相交的火山锥上、框内离火山中心最近点的宏观高程最大值（无火山 NaN）——粗格水系不再从火山锥上穿过。 */
    public static double volcanoPeakInBox(double x0, double z0, double x1, double z1) {
        double cx = (x0 + x1) / 2, cz = (z0 + z1) / 2;
        double best = Double.NaN;
        for (double[] vo : volcanoCandidates(cx, cz)) {
            if (vo[4] > 2) continue;   // 老火山（沉没/侵蚀）不挡河
            double px = Math.max(x0, Math.min(x1, vo[0])), pz = Math.max(z0, Math.min(z1, vo[1]));
            if (Math.hypot(px - vo[0], pz - vo[1]) >= 0.7 * vo[2]) continue;
            double h = heightMacro(px, pz);
            if (Double.isNaN(best) || h > best) best = h;
        }
        return best;
    }

    /** 0082 火山 vo（volcanoChain 记录）中心处本锥占所有热点锥之和的比例（被相邻年轻火山盖住的老火山口 &lt;0.6）。 */
    public static double volcanoShare(double[] vo) {
        if (vo.length > 7 && vo[7] == 1) return 1;   // 岛弧层状火山不与热点链重叠
        long gx0 = (long) Math.floor(vo[0] / HS_GRID), gz0 = (long) Math.floor(vo[1] / HS_GRID);
        double own = vo[3], sum = 0;
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                for (double[] o : volcanoChain(gx, gz)) {
                    double q = Math.hypot(vo[0] - o[0], vo[1] - o[1]) / o[2];
                    if (q < 1) sum += o[3] * bell(q);
                }
            }
        }
        return sum > 1e-9 ? own / sum : 0;
    }

    /** 0082 (x,z) 半径 rad 内有无活火山（出生点避让用）。 */
    public static boolean activeVolcanoWithin(double x, double z, double rad) {
        long seed = requireSeed();
        int span = 1 + (int) Math.ceil(rad / ARC_GRID);
        long ax0 = (long) Math.floor(x / ARC_GRID), az0 = (long) Math.floor(z / ARC_GRID);
        for (long gz = az0 - span; gz <= az0 + span; gz++) for (long gx = ax0 - span; gx <= ax0 + span; gx++) {
            double[] vo = arcSite(seed, gx, gz);
            if (vo.length > 1 && vo[4] == 0 && Math.hypot(x - vo[0], z - vo[1]) < rad + vo[2]) return true;
        }
        long gx0 = (long) Math.floor(x / HS_GRID), gz0 = (long) Math.floor(z / HS_GRID);
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                for (double[] vo : volcanoChain(gx, gz)) {
                    if (vo[4] == 0 && Math.hypot(x - vo[0], z - vo[1]) < rad + vo[2]) return true;
                }
            }
        }
        return false;
    }

    /** 0084 热点火山锥剖面：洋上钟形 (1−r²)²（盾状，夏威夷型）；陆上三成钟形七成凹形 (1−r)²（山顶突出，乞力马扎罗型）。 */
    static double hsShape(double r, double widen) {
        double b = bell(r);
        return widen != 1.0 ? 0.3 * b + 0.7 * Math.pow(Math.max(0, 1 - r), 2.0) : b;
    }

    /** 0081b 克拉通穹隆高度（3×3 格内的穹隆站点，(1−q²)² 平滑穹顶，略呈椭圆）。 */
    private static double domes(long seed, double x, double z) {
        long gx0 = (long) Math.floor(x / DOME_GRID), gz0 = (long) Math.floor(z / DOME_GRID);
        double sum = 0;
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                long h = mix(mix(seed ^ 0xD03EL, gx), gz);
                if (u01(h) >= DOME_PROB) continue;
                double cx = (gx + 0.15 + 0.7 * u01(mix(h, 1))) * DOME_GRID, cz = (gz + 0.15 + 0.7 * u01(mix(h, 2))) * DOME_GRID;
                double r = DOME_R0 + (DOME_R1 - DOME_R0) * u01(mix(h, 3)), hh = DOME_H0 + (DOME_H1 - DOME_H0) * u01(mix(h, 4));
                double ang = Math.PI * u01(mix(h, 5)), ex = 0.75 + 0.5 * u01(mix(h, 6));
                double dx = x - cx, dz = z - cz, ca = Math.cos(ang), sa = Math.sin(ang);
                double u = (dx * ca + dz * sa) / (r * ex), v = (-dx * sa + dz * ca) * ex / r;
                double q2 = u * u + v * v;
                if (q2 < 1) sum += hh * (1 - q2) * (1 - q2);
            }
        }
        return sum;
    }

    private static double u01(long h) {
        return (h >>> 11) * (1.0 / (1L << 53));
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
