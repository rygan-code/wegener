package com.wegener.terrain.macro;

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
    static final double MAX_HEIGHT = 444;     // 世界顶 511，广域 C2 代数收尖兜底（常规峰保持尖耸 ~380–435 内）
    static final double SOFT_FROM = 372;      // 软钳起点（72 格平滑衰减区间，保留峰顶锐度同时杜绝顶部平顶台地）
    // 0094 8 → 32：密度只在过零处定地表（final_density 只有 macro_height 一项，地表位置不变）；它的斜率决定原版结构地形适配
    //（Beardifier 往密度上加 ±0.8 量级：村庄/前哨站底下垫地基、嵌进山的部分削开）。斜率 1/8 时 1 格就到 ±0.125，2–3 格外垫不动 →
    // 斜坡上的村庄房屋悬空 3–5 格。原版地表附近斜率 ~0.03/格，取 1/32 与之相当
    public static final double SURFACE_TRANSITION = 32.0;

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
    static final double PLATE_VEL_CAP = 1.45 * SPEED_MAX;      // 球面欧拉旋转速度饱和上限（防大板块边缘发散至 2.5–3× SPEED_MAX）

    private static double plateVelSat(double vx, double vz) {
        double v2 = vx * vx + vz * vz;
        double c2 = PLATE_VEL_CAP * PLATE_VEL_CAP;
        double r = v2 / c2;
        return 1.0 / Math.sqrt(Math.sqrt(1.0 + r * r));        // C∞ 四阶饱和：v≤0.85 保持 >97% 线性，极远点严格 < PLATE_VEL_CAP
    }
    static final double POLE_DIST_MIN = 1.2, POLE_DIST_MAX = 4.0;   // 欧拉极离板块中心（×板块格距）
    static final double OCEAN_SPEED_FAR = 0.35, OCEAN_SPEED_DIST = 16000;   // 洋板速度随离大陆距离递减（板片拉力）
    static final double CONT_PLATE_SLOW = 0.42;
    static final double DRAGGED_PROB = 0.30, DRAGGED_SPEED_MIN = 0.75;   // 0080d：被拖拽陆块板（印度型）     // 陆块板减速（无俯冲板片拖拽；洋板快——太平洋/纳斯卡型）
    static final double CONV_STRIKE_VAR = 0.10, CONV_STRIKE_WL = 7000;  // 残余小扰动（主变化来自欧拉旋转与板界折线）

    // ===== 板块-大陆耦合（0076）=====
    static final double CONT_SPLIT_PROB = 0.25;     // 大陆被板界撕开的概率（其余整块归一块板，板界绕开）
    static final double CONT_ASSIGN_MARGIN = 0.08;  // 归属判定含陆架外缘（板界落在离岸处）

    // ===== 热点（0076：地幔固定，板块驶过留链）=====
    public static final double HS_GRID = 11000;
    static final double HS_PROB = 0.40;
    static final double HS_TRAIL = 5200;            // 链长（格/单位速度）
    static final int HS_VOLCANOES = 6;              // 每链火山数（由新到老）
    // 0100 火山尺寸统一标定（方案 C，用户选定）：按 1 格 ≈ 0.83 km，原层状火山 ×16、盾状 ×5–6、黄石 ×5–7 倍放大不一——普通火山锥比黄石破火山口还大，
    // 山顶火山口占底座 10–14%（富士 ~1%、夏威夷 ~3–4%）。→ 盾状 380 → 456（×1.2，CAL_W 同比缩，黄石不变），层状 ×0.6、高 ×0.85，山顶火山口 4–6%
    static final double HS_H = 118, HS_R = 456;     // 最新火山高度（自洋底）、底半径
    static final double HS_ISL_W = 1.95;            // 大洋火山岛基座外扩倍数（岛体面积远大于中心火山锥）
    // 0090 黄石型破火山口（大陆热点上的超级火山）：内陆热点链最年轻的一座在厚陆壳上（0124 calderaKind，原 40% 哈希）不成锥，成宽缓流纹岩熔岩高原 + 中央大破火山口
    // （环形断层陡壁、平底、中央复活穹隆、低处积湖）。高原半径 = 锥底半径 × CAL_W，高 = 锥高 × CAL_H；破火山口半径 CAL_RC（占高原半径）、深 CAL_D（占高原高）
    static final double HS_SUBSIDE = 0.72;          // 最老火山相对最新的下沉比例（配热隆起后保留完整达尔文群岛-环礁-海山序列）
    private static final double[] HS_SWELL_DECAY = {1.00, 0.80, 0.58, 0.35, 0.14, 0.0};
    // 第一性原理回撤：此前 HS_LAND_AMP=1.9, HS_LAND_WIDEN=1.32 系为弥补构造造山稀缺而引入的补偿性放大；
    // 随碰撞与板内造山力学回归主体，陆上热点回撤至与地幔柱通量及地球盾状火山匹配的幅度与半径
    static final double HS_LAND_AMP = 1.22, HS_LAND_WIDEN = 0.95;
    public static final double CAL_W = 1.7 * 380 / 456 * (0.95 / HS_LAND_WIDEN), CAL_H = 0.55, CAL_RC = 0.42, CAL_D = 0.50;   // CAL_W * HS_LAND_WIDEN 守恒：保持破火山口绝对尺度
    // 0.6.0：删除 DOME_GRID 随机网格；板内穹隆改由“造山远场挤压拱隆 + 古缝合带重活化核 + 动力地形上涌热穹”三源地质驱动（黑山/天山/欧扎克/霍加尔型）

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
    static final int LOBE_STRIDE = 13;   // {x, z, r, cs, sn, el, tk, sea, rref, perpScale, qMaxPang, reachPang2, reachCore2}
    static final int AGG_CELL = 3;                   // 0080b：陆核聚合簇（3×3 陆核格）
    static final double AGG_PROB = 0.65, AGG_PULL = 0.30, AGG_MAX = 0.30;   // 簇活跃概率 / 向簇心拉拢比例 / 最大位移（×格距，保证 5×5 块仍覆盖）                // 每瓣 {x, z, r, cos, sin, 扁率, 收尖, 类型(0 陆瓣/1 内海), 主瓣半径}
    static final double PANGAEA_TAPER_MAX = 0.75;    // 收尖（0080：一端收窄——南美/非洲/印度型）
    static final double PEN_PROB = 0.55;             // 每个半岛槽位出现的概率（2 个槽位）
    static final double PEN_R_MIN = 0.35, PEN_R_MAX = 0.55;   // 半岛瓣尺度（×主瓣半径；半宽 = 尺度·扁率，半长 = 尺度/扁率）
    static final double PEN_EL_MIN = 0.45, PEN_EL_MAX = 0.60; // 半岛扁率
    static final double SEA_PROB = 0.45;             // 内海/大海湾（负瓣：波罗的海/黑海/哈德逊湾型）
    static final double SEA_R_MIN = 0.24, SEA_R_MAX = 0.42, SEA_DEPTH = 0.32;   // 宽而浅（陆表海：哈德逊湾/波罗的海型），深坑不自然
    static final double MICRO_LOBE_PROB = 0.48;      // 0.6.0 M2：被动陆缘伴生离岸沉没微陆块概率（西兰大陆/豪勋爵海岭型）
    static final double PANGAEA_LOBE_DIST_MIN = 0.6, PANGAEA_LOBE_DIST_MAX = 1.1;   // 副瓣偏移（×主瓣半径）
    static final double PANGAEA_LOBE_R_MIN = 0.35, PANGAEA_LOBE_R_MAX = 0.70;      // 副瓣半径（×主瓣半径）
    static final double PANGAEA_SHAPE = 0.46, PANGAEA_SHAPE_WL = 7000;  // 大陆轮廓+海岸分形扰动（1−r/R 单位，λ7000→219 六倍频）
    static final int PANGAEA_SHAPE_OCT = 5;
    static final double PANGAEA_THRESHOLD = 0.0;    // 陆地占比杠杆（越大陆越少）
    static final double PANGAEA_RAMP = 0.16;        // 陆核边缘（±，1−r/R 单位）→ 陆坡+陆架宽 ~1500 格
    /** 古大陆场下限：扰动最大正偏移（≤0.46）+ 边缘 0.16 之外 → 地壳恒 0；取 max 不改变结果、可剪枝。 */
    static final double PANGAEA_FLOOR = -0.75;
    static final double PANGAEA_CORE_FLOOR = -0.95;
    static final double DRIFT = 1500;               // 漂移位移（格/单位速度）

    // ===== 高程基面（地壳 → 高程）=====
    static final double ABYSS = -40;                // 深海平原
    static final double CRUST_OCEAN_KM = 7.0;       // 标准洋壳参考厚度 (km)
    static final double CRUST_CONT_KM = 35.0;       // 标准稳定陆壳参考厚度 (km)
    static final double CRUST_SHELF_BREAK_KM = 31.2;
    static final double CRUST_COAST_KM = 33.0;
    static final double CRUST_PLAIN_KM = 33.44;
    static final double CRUST_INLAND_KM = 33.58;
    static final double RHO_MANTLE = 3.30;
    static final double RHO_CONT = 2.80;
    static final double RHO_OCEAN = 2.95;
    static final double RHO_BASALT_PLAT = 2.92;
    static final double RHO_ACCR_SED = 2.72;
    static final double RHO_MICRO_CONT = 2.82;
    static final double BUOY_CONT = (RHO_MANTLE - RHO_CONT) / RHO_MANTLE;
    static final double BUOY_OCEAN = (RHO_MANTLE - RHO_OCEAN) / RHO_MANTLE;
    static final double BUOY_PLAT = (RHO_MANTLE - RHO_BASALT_PLAT) / RHO_MANTLE;
    static final double BUOY_ACCR = (RHO_MANTLE - RHO_ACCR_SED) / RHO_MANTLE;
    static final double BUOY_MICRO = (RHO_MANTLE - RHO_MICRO_CONT) / RHO_MANTLE;
    static final double BUOY_ARC = (RHO_MANTLE - 2.83) / RHO_MANTLE;
    static final double GAMMA_LAND = 1000.0 / 22.0;                  // 45.4545.. 格/km → BUOY_CONT * GAMMA_LAND == AIRY_B_PER_KM (~6.887)
    static final double GAMMA_SEA = 24.2;                           // SPEC §0 有界折中①：7 km @ 2.95 映射至 -40 格深海平原
    static final double B_SEA_KM = BUOY_CONT * CRUST_COAST_KM;      // 海平面参考浮力柱 (= 5.00 km)
    static final double AIRY_DB_TRANS = 0.08;                       // 过海平面 C1 光滑半宽 (km)
    static final double OCEAN_AGE_MAX_MA = 180.0;
    static final double OCEAN_AGE_V_SCALE = 28.0;                   // 格/Ma：成熟洋盆双侧 ~5000–7300 格，t=180 Ma 必 < AGE_WIN_HI
    static final double OCEAN_AGE_SOFT_TAU = 22.0;
    static final double AGE_WIN_LO = 6800.0, AGE_WIN_HI = 8350.0;   // 严格 < Block 最小边界距 (12200 − 3600 = 8600)，保证零块边界台阶
    static final double RIDGE_THERM_DB_KM = 2.45;                   // t=0 洋脊热浮力 (km)，Parsons-Sclater 冷却基准，对应 y ≈ +15
    static final double RIFT_THIN_KM = 6.2;                         // 大陆裂谷拉张地壳减薄 (km)
    static final double BACKARC_TARGET_KM = 9.5;                    // 弧后新生洋壳目标厚度 (km)
    static final double LIP_R_MAJ_MIN = 480.0, LIP_R_MAJ_MAX = 780.0;
    static final double LIP_R_MIN_MIN = 360.0, LIP_R_MIN_MAX = 580.0;
    static final double HS_ICE_R_MIN = 420.0, HS_ICE_R_MAX = 680.0;
    static final double AIRY_B_PER_KM = (500.0 / 3300.0) * (1000.0 / 22.0); // Airy 均衡敏感度 (~6.887 格/km)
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
    static final double HILL_AMP = 10, HILL_WL = 1100;          // 板内长波拱穹（② 未模拟地幔/挠曲起伏；收敛并与 hillProv 协调）
    static final double ABYSSAL_HILL_AMP = 6, ABYSSAL_HILL_WL = 700;
    static final double PALEO_AMP = 100, PALEO_WL = 9000;   // 0112 0111 的 160 撤回（构造探针 seed 42 陆地均高 1444 m 超 1400、低平原不足）   // 0081b 75→100        // 古造山带（克拉通内残余低山）

    // ===== 边界地貌幅度 =====
    static final double COLL_H_MIN = 168, COLL_H_MAX = 214;     // 碰撞造山（降平滑包络底座，把高程预算让给 160–500 格中尺度群峰-深鞍并避让极端叠峰平顶）
    static final double MAJOR_K = 0.40, MAJOR_CONV_LO = 0.5, MAJOR_CONV_HI = 0.9;
    static final double COLL_CENTER = 560, COLL_W_IN = 2250, COLL_W_OUT = 1500;
    static final double COLL_FOOT_SHARE = 0.20, COLL_FOOT_IN = 3200, COLL_FOOT_OUT = 1950;   // 双层山麓缓坡裙（前陆让出 1100+ 格褶皱带，内陆总跨度 3880 < 4000）
    static final double PLATEAU_H = 104;                        // 碰撞高原（青藏型，推离主山脊核部至后陆并保持 >4000 m 真高原对比）
    static final double PLATEAU_START = 1050, PLATEAU_IN = 2150, PLATEAU_FADE_LO = 2900, PLATEAU_FADE_HI = 3950;
    static final double FORELAND_D = 14;
    static final double ANDES_H_MIN = 152, ANDES_H_MAX = 212;   // 安第斯型海岸山脉（维持高山峰高与缓坡山麓，腾出峰-鞍起伏预算）
    static final double ANDES_CENTER = 1080, ANDES_W_IN = 1850, ANDES_W_OUT = 1220;
    static final double ANDES_FOOT_SHARE = 0.20, ANDES_FOOT_IN = 2450, ANDES_FOOT_OUT = 1420;
    static final double ALTIPLANO_H = 82;
    static final double ALTIPLANO_START = 1450, ALTIPLANO_IN = 2250, ALTIPLANO_FADE_LO = 2950, ALTIPLANO_FADE_HI = 3850;
    static final double FOREARC_D = 22, FOREARC_C = 250, FOREARC_W = 650;   // 0080d：弧前陡坡（仰冲侧，板界外 ~900 格内）
    static final double ARC_CONV_LO = 0.30, ARC_CONV_HI = 0.72;
    static final double STRENGTH_MIN = 0.40;                    // 中等汇聚造山高度下限（提高普通造山带海拔，不再只靠特强碰撞）
    static final double TRENCH_D = 46, TRENCH_CENTER = 240, TRENCH_W = 300;
    static final double ARC_H_MIN = 88, ARC_H_MAX = 122, ARC_CENTER = 600, ARC_W = 560;
    static final double RIDGE_H = 52, RIDGE_FLANK = 3000, RIDGE_CREST_W = 700;
    static final double RIDGE_AXIAL_D = 9, RIDGE_AXIAL_W = 130;
    static final double RIFT_D = 38, RIFT_W = 460, RIFT_SHOULDER_H = 16, RIFT_SHOULDER_C = 880, RIFT_SHOULDER_W = 560;
    static final double TRANSFORM_D = 7, TRANSFORM_W = 190;
    static final double COLL_THICKEN = 0.55, COLL_THICKEN_W = 3300;   // 碰撞带地壳增厚（与扩宽山系同步）
    static final double ANDES_THICKEN = 0.28;
    static final double OPEN_THIN = 1.0;
    static final double OPEN_JITTER = 900, OPEN_JITTER_WL = 2600;   // 张裂陆缘的不规则度            // 快速离散：新生洋壳（陆核在边界处被撕开）

    // ===== 山体纹理 =====
    static final double MTN_TEX_WL = 920, MTN_TEX_PERSIST = 0.5;
    static final int MTN_TEX_OCT = 3;
    static final double MTN_TEX_WARP = 260, MTN_TEX_WARP_WL = 1100;
    static final double MTN_TEX_SHARE = 0.42;       // 包络中纹理占比（其余为平滑山体）
    static final double MTN_ALONG_VAR = 0.30, MTN_ALONG_WL = 3400;   // 沿走向峰群/鞍部起伏
    // ===== 侵蚀沟谷（0077：沿坡向逐级分叉的枝状水系纹理）=====
    // 山系去碎峰与平滑：主谷间距 840、降低对高原台面的切割(0.24)以凸显主峰-真高原分区对比
    static final double ERO_WL = 840;              // 最粗一级沟谷间距（格）
    static final int ERO_OCT = 4;                  // 级数（840 → 420 → 210 → 105）
    static final double ERO_SHARE = 0.28;          // 沟谷切深占山体包络的比例
    static final double ERO_PEAK_SHARE = 0.12;     // 峰群起伏（各向同性纹理）占比（0086 0.10→0.12）
    static final double ERO_PLATEAU_SHARE = 0.24;  // 高原起伏参与侵蚀的比例（保真内陆高原台面平坦感）
    static final double ERO_DECAY = 0.31;          // 下一级沟谷切深 / 本级（保持中尺度次谷与鞍部）
    static final double ERO_CAP = 28;              // 单级切深上限（格）
    static final double ERO_FEED = 0.18;
    static final double ERO_AXIS_K = 30;              // 备用轴归一常数（山体包络 ≫30 格时≈满强度）
    static final double ERO_COH_K = 0.0018 * 6.25;    // 走向场强度门 κ（|A| 量纲：坡度²）。0086 随备用轴 ε² 同比放大（0.06²→0.15²）：坡向轴与备用轴正交相消处走向急转（种子 42 单格 18 格尖刺）
    static final double ERO_AXIS_EPS2 = 0.15 * 0.15;  // 坡度 < ~0.15 时沟谷走向让位于板界法向（备用轴）。0086 0.06→0.15：沟谷加深加宽（核 780 格）后主脊上走向快速转动被放大成 4–5 格台阶
    static final double ERO_KERNEL = 1.3, ERO_JITTER = 0.6;   // 核半径（×级距）/格点抖动：最近格点 ≤ √2·0.8 < 1.3，±3 格 ≥ 2.2 → 核内恒有点、窗外无点           // 上一级沟谷坡度反馈给下一级的强度（=分叉）
    // ===== 褶皱冲断带（0077：平行于变形前缘的背斜山脊）=====
    static final double FOLD_H = 76;               // 褶皱山脊高度（格；稳定门槛排除边缘杂点，清晰呈现前陆褶皱隆起）
    static final double FOLD_WL = 230;             // 褶皱波长（格；半波长 115 在探针断面内容纳更多完整显著背斜）
    // 0125 褶皱发育度 = 前陆盖层厚度（动力地形场 cv：低 → 厚盖层）× 缩短量（汇聚 + 走滑分量）；原 FOLD_PROB 0.40/0.70 为板块对哈希
    static final double FOLD_CV_LO = -0.30, FOLD_CV_HI = 0.30;     // cv ≤ −0.30 厚盖层（满）… ≥ 0.30 地盾剥露（无盖层；= 克拉通抬升上沿 CRAT_HI）
    static final double FOLD_RATE_LO = 0.20, FOLD_RATE_HI = 0.80, FOLD_OBL = 0.5, FOLD_RATE_BASE = 0.6;   // 缩短量门：conv + 0.5·剪切
    static final double FOLD_DEV_LO = 0.34, FOLD_DEV_HI = 0.43;
    static final double FOLD_COLL_IN = 1100, FOLD_COLL_OUT = 3050;  // 碰撞前陆褶皱带（与外移前陆麓缘对齐）
    static final double FOLD_ANDES_IN = 1200, FOLD_ANDES_OUT = 2900; // 安第斯后陆褶皱冲断带
    static final double FOLD_TAPER = 0.30;          // 离山前越远褶皱越低（外缘保留 70% 幅度以维持 ≥3 列显著背斜）
    // ===== 压扭带平行山系（0079：横断山型——汇聚 + 强剪切 + 陆壳 → 多列平行高山夹深切峡谷）=====
    static final double HD_H_MIN = 142, HD_H_MAX = 182;     // 山列高度（格；加宽山距下保留明显平行山脊同时控坡）
    static final double HD_ERO_DAMP = 0.5;        // 横断型带内侵蚀支沟减弱比例
    static final double HD_BASE = 0.26;            // 峡谷底相对山列的抬升比例（谷底仍高、峡谷深）
    static final double HD_WL = 460;               // 山列间距（格；半波长 230 < 320，保留多列清晰平行山脊且谷壁坡度明显放缓）
    static final double HD_IN = 150, HD_OUT = 2600;  // 陆侧离板界的分布带
    // 间距恒定：相位 s/λ 中 λ 若随位置变，s（最远 3000 格）会把局部间距压缩一倍（实测 7 格/格陡墙）；
    // 帚状撒开改由沿走向的相位漂移承担
    static final double HD_PHASE_VAR = 0.6, HD_PHASE_WL = 4500;
    static final double HD_SEG_MIN = 0.15, HD_SEG_WL = 1700;   // 0080c：单列山沿走向分段（最低降到 15%）
    // ===== 盆岭（0079：弱伸展陆壳 → 掀斜断块山与平底盆地交替）=====
    static final double BR_PHASE_VAR = 0.55, BR_PHASE_WL = 1600, BR_SEG_WL = 1100;   // 0080b：雁列分段
    static final double BR_H = 65;                 // 断块山高度（格）
    static final double BR_WL = 560;               // 山-盆间距（格）
    static final double BR_SKEW = 0.16;            // 掀斜（一侧陡、一侧缓）
    static final double BR_HALF = 2600;            // 伸展带半宽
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

    private static final long GRID4_NAN_XOR = Double.doubleToRawLongBits(Double.NaN);

    private static final class Grid4Tile {
        final long key;
        final int tx, tz;
        final java.util.concurrent.atomic.AtomicLongArray bits = new java.util.concurrent.atomic.AtomicLongArray(256);
        volatile byte volcState; // 0=unchecked, 1=clear of volcano AABBs, 2=intersects volcano AABB

        Grid4Tile(long key, int tx, int tz) {
            this.key = key;
            this.tx = tx;
            this.tz = tz;
        }
    }

    private static final class Grid4Gen {
        static final int CAP = 4096;
        static final int MASK = CAP - 1;
        static final int GEN_MAX = 2048;
        final java.util.concurrent.atomic.AtomicReferenceArray<Grid4Tile> slots =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(CAP);
        final java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger(0);

        Grid4Tile get(long key) {
            int idx = (int) (key ^ (key >>> 32)) & MASK;
            for (int p = 0; p < 16; p++) {
                Grid4Tile t = slots.get((idx + p) & MASK);
                if (t == null) return null;
                if (t.key == key) return t;
            }
            return null;
        }

        Grid4Tile putIfAbsent(Grid4Tile cand) {
            long key = cand.key;
            int idx = (int) (key ^ (key >>> 32)) & MASK;
            for (int p = 0; p < 16; p++) {
                int slot = (idx + p) & MASK;
                Grid4Tile cur = slots.get(slot);
                if (cur == null) {
                    if (slots.compareAndSet(slot, null, cand)) {
                        count.incrementAndGet();
                        return cand;
                    }
                    cur = slots.get(slot);
                }
                if (cur != null && cur.key == key) {
                    return cur;
                }
            }
            return null;
        }
    }

    private static final class Grid4Pair {
        final Grid4Gen hot;
        final Grid4Gen prev;
        Grid4Pair(Grid4Gen hot, Grid4Gen prev) {
            this.hot = hot;
            this.prev = prev;
        }
    }

    private static final class Grid4Cache {
        final java.util.concurrent.atomic.AtomicReference<Grid4Pair> pair =
            new java.util.concurrent.atomic.AtomicReference<>(new Grid4Pair(new Grid4Gen(), null));

        Grid4Tile getIfPresent(int tx, int tz) {
            long key = com.wegener.util.HashKeys.of(tx, tz);
            Grid4Pair p = pair.get();
            Grid4Tile t = p.hot.get(key);
            if (t != null) return t;
            return p.prev != null ? p.prev.get(key) : null;
        }

        Grid4Tile getOrCreate(int tx, int tz) {
            long key = com.wegener.util.HashKeys.of(tx, tz);
            for (int attempt = 0; attempt < 3; attempt++) {
                Grid4Pair p = pair.get();
                Grid4Tile t = p.hot.get(key);
                if (t != null) return t;
                if (p.prev != null) {
                    t = p.prev.get(key);
                    if (t != null) {
                        if (p.hot.count.get() < Grid4Gen.GEN_MAX) {
                            Grid4Tile promoted = p.hot.putIfAbsent(t);
                            if (promoted != null) return promoted;
                        }
                        return t;
                    }
                }
                if (p.hot.count.get() >= Grid4Gen.GEN_MAX) {
                    pair.compareAndSet(p, new Grid4Pair(new Grid4Gen(), p.hot));
                    continue;
                }
                Grid4Tile fresh = new Grid4Tile(key, tx, tz);
                Grid4Tile installed = p.hot.putIfAbsent(fresh);
                if (installed != null) return installed;
                pair.compareAndSet(p, new Grid4Pair(new Grid4Gen(), p.hot));
            }
            return new Grid4Tile(key, tx, tz);
        }
    }

    private static final class State {
        final long seed, epoch;
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> calGeo = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, double[][]> volcSites = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> arcSites = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Double> volcBase = new java.util.concurrent.ConcurrentHashMap<>();
        final Grid4Cache grid4Fine = new Grid4Cache();
        final Grid4Cache grid4Macro = new Grid4Cache();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE;

    private MacroTerrain() {}

    public static void bindSeed(long seed) {
        STATE = new State(seed, com.wegener.util.SeedEpoch.nextTerrain());
    }

    /** 释放静态地形缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
        com.wegener.util.SeedEpoch.nextTerrain();
    }

    /** {@link #clearState()} 兼容别名。 */
    public static void clearCache() {
        clearState();
    }

    public static boolean isBoundTo(long seed) {
        State s = STATE;
        return s != null && s.seed == seed;
    }

    private static State requireState() {
        State s = STATE;
        if (s == null) {
            throw new IllegalStateException("MacroTerrain 种子未绑定"); // P5
        }
        return s;
    }

    private static long requireSeed() {
        return requireState().seed;
    }

    // ===== 公开查询 =====

    public static double height(double x, double z) {
        return evalGrid4(requireState(), x, z, true);
    }

    private static final int MEMO = 32768;

    /** 宏观高程：构造骨架（板块/山体包络/褶皱/横断山列/盆岭/丘陵包络/高原/热点/海陆）与 height 完全相同，
     *  但跳过细节纹理（侵蚀沟谷、峰群、细丘陵、深海丘陵）。供本来就做平滑的粗粒度消费方用
     *  （气候水汽行进、水文 512 格 D8、湖岸平滑链、A3 节点坡度）——它们不需要也不应该看到百格级纹理，
     *  且每次只需约一半的求值成本（W5 冷区块预算）。落块与灌水仍用 {@link #height}。 */
    public static double heightMacro(double x, double z) {
        return evalGrid4(requireState(), x, z, false);
    }

    private static Grid4Tile getGrid4Tile(Work w, State st, int tx, int tz, boolean fine) {
        long epoch = st.epoch;
        int slot = ((tx & 3) << 2) | (tz & 3);
        long key = (((long) tx) << 32) | (tz & 0xFFFFFFFFL);
        if (fine) {
            if (w.g4FineEpoch != epoch) {
                java.util.Arrays.fill(w.g4FineV, null);
                w.g4FineEpoch = epoch;
            }
            Grid4Tile t = w.g4FineV[slot];
            if (t != null && w.g4FineK[slot] == key) return t;
            t = st.grid4Fine.getOrCreate(tx, tz);
            w.g4FineK[slot] = key;
            w.g4FineV[slot] = t;
            return t;
        } else {
            if (w.g4MacroEpoch != epoch) {
                java.util.Arrays.fill(w.g4MacroV, null);
                w.g4MacroEpoch = epoch;
            }
            Grid4Tile t = w.g4MacroV[slot];
            if (t != null && w.g4MacroK[slot] == key) return t;
            t = st.grid4Macro.getOrCreate(tx, tz);
            w.g4MacroK[slot] = key;
            w.g4MacroV[slot] = t;
            return t;
        }
    }

    private static double grid4Node(Work w, State st, Grid4Tile tile, int gx, int gz, boolean fine) {
        int li = ((gz & 15) << 4) | (gx & 15);
        long raw = tile.bits.getOpaque(li);
        if (raw != 0L) {
            return Double.longBitsToDouble(raw ^ GRID4_NAN_XOR);
        }
        double h = eval(st.seed, gx * 4.0, gz * 4.0, null, fine);
        if (Double.isFinite(h)) {
            tile.bits.setOpaque(li, Double.doubleToRawLongBits(h) ^ GRID4_NAN_XOR);
        }
        return h;
    }

    private static double evalExactMemo(Work w, State st, double x, double z, boolean fine) {
        long seed = st.seed, epoch = st.epoch;
        long kx = Double.doubleToLongBits(x), kz = Double.doubleToLongBits(z);
        if (fine) {
            int slot = (int) (mix(mix(seed, kx), kz) & (MEMO - 1));
            if (w.memoEpoch[slot] == epoch && w.memoX[slot] == kx && w.memoZ[slot] == kz) return w.memoH[slot];
            double h = eval(seed, x, z, null, true);
            w.memoX[slot] = kx; w.memoZ[slot] = kz; w.memoEpoch[slot] = epoch; w.memoH[slot] = h;
            return h;
        } else {
            long ms = seed ^ 0x3AC50L;
            int slot = (int) (mix(mix(ms, kx), kz) & (MEMO - 1));
            if (w.memoEpoch2[slot] == epoch && w.memoX2[slot] == kx && w.memoZ2[slot] == kz) return w.memoH2[slot];
            double h = eval(seed, x, z, null, false);
            w.memoX2[slot] = kx; w.memoZ2[slot] = kz; w.memoEpoch2[slot] = epoch; w.memoH2[slot] = h;
            return h;
        }
    }

    private static Grid4Tile getExistingGrid4Tile(Work w, State st, int tx, int tz, boolean fine) {
        long epoch = st.epoch;
        int slot = ((tx & 3) << 2) | (tz & 3);
        long key = (((long) tx) << 32) | (tz & 0xFFFFFFFFL);
        if (fine) {
            if (w.g4FineEpoch != epoch) {
                java.util.Arrays.fill(w.g4FineV, null);
                w.g4FineEpoch = epoch;
            }
            Grid4Tile t = w.g4FineV[slot];
            if (t != null && w.g4FineK[slot] == key) return t;
            t = st.grid4Fine.getIfPresent(tx, tz);
            if (t != null) {
                w.g4FineK[slot] = key;
                w.g4FineV[slot] = t;
            }
            return t;
        } else {
            if (w.g4MacroEpoch != epoch) {
                java.util.Arrays.fill(w.g4MacroV, null);
                w.g4MacroEpoch = epoch;
            }
            Grid4Tile t = w.g4MacroV[slot];
            if (t != null && w.g4MacroK[slot] == key) return t;
            t = st.grid4Macro.getIfPresent(tx, tz);
            if (t != null) {
                w.g4MacroK[slot] = key;
                w.g4MacroV[slot] = t;
            }
            return t;
        }
    }

    /**
     * 0.9.0 世界对齐 4×4 混合双线性插值（火山包围盒外双线性插值，所有火山锥/破火山口/大洋热点与岛弧海山内严格 1m 精确求值）。
     * 世界网格对齐 + 无锁 2 代分块原语缓存，严格满足 P6 区块生成序无关性；
     * 稀疏 4m 整格查询（如气候 256m/水文 512m/地质 64m 节点）零分配复用已有瓦片或线程本地 MEMO，绝不触发瓦片池抖动。
     */
    private static double evalGrid4(State st, double x, double z, boolean fine) {
        long seed = st.seed;
        if (!(x >= -2e8 && x <= 2e8 && z >= -2e8 && z <= 2e8)) {
            return eval(seed, x, z, null, fine);
        }
        Work w = WORK.get();
        // 离散非整格探针（溪流追踪、FastScape 抖动节点、极坐标湖缘、海岸 8 向射线等）彼此间距 ≫ 4 格，
        // 走 4×4 角点反而会触发 4× eval 与稀疏瓦片分配；按纯坐标谓词直走零分配精确 MEMO（100% P6 序无关），
        // 全部整格区块列/LOD/地表查询则走世界对齐 4×4 混合双线性网格（15× 提速）。
        if (x != Math.floor(x) || z != Math.floor(z)) {
            return evalExactMemo(w, st, x, z, fine);
        }
        double fx = x * 0.25, fz = z * 0.25;
        int gx = (int) Math.floor(fx), gz = (int) Math.floor(fz);
        double tx = fx - gx, tz = fz - gz;
        int tileX = gx >> 4, tileZ = gz >> 4;
        if (tx == 0.0 && tz == 0.0) {
            long epoch = st.epoch;
            long kx = Double.doubleToLongBits(x), kz = Double.doubleToLongBits(z);
            if (fine) {
                int slot = (int) (mix(mix(seed, kx), kz) & (MEMO - 1));
                if (w.memoEpoch[slot] == epoch && w.memoX[slot] == kx && w.memoZ[slot] == kz) return w.memoH[slot];
                Grid4Tile existing = getExistingGrid4Tile(w, st, tileX, tileZ, true);
                double h = existing != null ? grid4Node(w, st, existing, gx, gz, true) : eval(seed, x, z, null, true);
                w.memoX[slot] = kx; w.memoZ[slot] = kz; w.memoEpoch[slot] = epoch; w.memoH[slot] = h;
                return h;
            } else {
                long ms = seed ^ 0x3AC50L;
                int slot = (int) (mix(mix(ms, kx), kz) & (MEMO - 1));
                if (w.memoEpoch2[slot] == epoch && w.memoX2[slot] == kx && w.memoZ2[slot] == kz) return w.memoH2[slot];
                Grid4Tile existing = getExistingGrid4Tile(w, st, tileX, tileZ, false);
                double h = existing != null ? grid4Node(w, st, existing, gx, gz, false) : eval(seed, x, z, null, false);
                w.memoX2[slot] = kx; w.memoZ2[slot] = kz; w.memoEpoch2[slot] = epoch; w.memoH2[slot] = h;
                return h;
            }
        }
        Grid4Tile t00 = getGrid4Tile(w, st, tileX, tileZ, fine);
        byte vs = t00.volcState;
        if (vs == 0) {
            vs = (byte) (tileOverlapsVolcano(w, st, tileX, tileZ) ? 2 : 1);
            t00.volcState = vs;
        }
        if (vs == 2 && inVolcanoAABB(w, st, x, z)) {
            return evalExactMemo(w, st, x, z, fine);
        }
        int lx = gx & 15, lz = gz & 15;
        double h00 = grid4Node(w, st, t00, gx, gz, fine);
        if (tz == 0.0) {
            Grid4Tile t10 = (lx < 15) ? t00 : getGrid4Tile(w, st, tileX + 1, tileZ, fine);
            double h10 = grid4Node(w, st, t10, gx + 1, gz, fine);
            return h00 + (h10 - h00) * tx;
        }
        if (tx == 0.0) {
            Grid4Tile t01 = (lz < 15) ? t00 : getGrid4Tile(w, st, tileX, tileZ + 1, fine);
            double h01 = grid4Node(w, st, t01, gx, gz + 1, fine);
            return h00 + (h01 - h00) * tz;
        }
        Grid4Tile t10 = (lx < 15) ? t00 : getGrid4Tile(w, st, tileX + 1, tileZ, fine);
        Grid4Tile t01 = (lz < 15) ? t00 : getGrid4Tile(w, st, tileX, tileZ + 1, fine);
        Grid4Tile t11 = (lx < 15 && lz < 15) ? t00
            : (lx < 15 ? t01 : (lz < 15 ? t10 : getGrid4Tile(w, st, tileX + 1, tileZ + 1, fine)));
        double h10 = grid4Node(w, st, t10, gx + 1, gz, fine);
        double h01 = grid4Node(w, st, t01, gx, gz + 1, fine);
        double h11 = grid4Node(w, st, t11, gx + 1, gz + 1, fine);
        double h0 = h00 + (h10 - h00) * tx;
        double h1 = h01 + (h11 - h01) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static void storeGrid4IfAligned(Work w, State st, double x, double z, double h, boolean fine) {
        if (!Double.isFinite(h) || !(x >= -2e8 && x <= 2e8 && z >= -2e8 && z <= 2e8)) return;
        double fx = x * 0.25, fz = z * 0.25;
        int gx = (int) Math.floor(fx), gz = (int) Math.floor(fz);
        if (fx != gx || fz != gz) return;
        Grid4Tile tile = getExistingGrid4Tile(w, st, gx >> 4, gz >> 4, fine);
        if (tile != null) {
            int li = ((gz & 15) << 4) | (gx & 15);
            tile.bits.setOpaque(li, Double.doubleToRawLongBits(h) ^ GRID4_NAN_XOR);
        }
        long seed = st.seed, epoch = st.epoch;
        long kx = Double.doubleToLongBits(x), kz = Double.doubleToLongBits(z);
        if (fine) {
            int slot = (int) (mix(mix(seed, kx), kz) & (MEMO - 1));
            w.memoX[slot] = kx; w.memoZ[slot] = kz; w.memoEpoch[slot] = epoch; w.memoH[slot] = h;
        } else {
            long ms = seed ^ 0x3AC50L;
            int slot = (int) (mix(mix(ms, kx), kz) & (MEMO - 1));
            w.memoX2[slot] = kx; w.memoZ2[slot] = kz; w.memoEpoch2[slot] = epoch; w.memoH2[slot] = h;
        }
    }

    /** 检查 64×64 网格瓦片 {@code [tx*64..tx*64+64] × [tz*64..tz*64+64]} 是否与任意火山/破火山口/热点海山/岛弧锥的 +8m 扩展 AABB 相交。 */
    private static boolean tileOverlapsVolcano(Work w, State st, int tx, int tz) {
        double x0 = tx * 64.0, x1 = x0 + 64.0;
        double z0 = tz * 64.0, z1 = z0 + 64.0;
        return boxOverlapsVolcano(w, st, x0, x1, z0, z1);
    }

    /** 精确判定点 {@code (x, z)} 是否落入任意热点火山/破火山口/大洋热点海山或岛弧/裂谷火山的 +8m 扩展 AABB 内。 */
    private static boolean inVolcanoAABB(Work w, State st, double x, double z) {
        return boxOverlapsVolcano(w, st, x, x, z, z);
    }

    private static boolean boxOverlapsVolcano(Work w, State st, double x0, double x1, double z0, double z1) {
        long seed = st.seed;
        double cxBox = 0.5 * (x0 + x1), czBox = 0.5 * (z0 + z1);
        double halfBox = 0.5 * (x1 - x0);
        // 1. 热点链（陆上锥 / 破火山口 / 大洋火山岛与海山）
        double maxRScale = Math.max(HS_LAND_WIDEN * CAL_W, HS_ISL_W);
        double maxRm = 1.19 * HS_R * maxRScale + 8.0;
        double reach = HS_TRAIL * SPEED_MAX * 1.45 + maxRm + halfBox;
        int rad = (int) Math.ceil(reach / HS_GRID) + 1;
        long gx0 = (long) Math.floor(cxBox / HS_GRID), gz0 = (long) Math.floor(czBox / HS_GRID);
        double[][] activeSites;
        long[] activeVkeys;
        int activeN;
        if (rad <= 5) {
            activeN = ensureHotspotGrid(w, seed, gx0, gz0, rad);
            activeSites = w.hsActive[0];
            activeVkeys = w.hsActiveVkey[0];
        } else {
            int cap = (2 * rad + 1) * (2 * rad + 1);
            activeSites = new double[cap][];
            activeVkeys = new long[cap];
            activeN = collectHotspotSites(w, seed, gx0, gz0, rad, activeSites, activeVkeys);
        }
        for (int si = 0; si < activeN; si++) {
            double[] hsr = activeSites[si];
            double ox = cxBox - hsr[0], oz = czBox - hsr[1];
            double siteReach = hsr[3 + 2 * HS_VOLCANOES] + maxRm + halfBox + 1.0;
            if (ox * ox + oz * oz > siteReach * siteReach) continue;
            long vkey = activeVkeys[si];
            for (int j = 0; j < HS_VOLCANOES; j++) {
                double vx = hsr[3 + 2 * j], vz = hsr[3 + 2 * j + 1];
                if (Double.isNaN(vx)) break;
                double dx = vx < x0 ? x0 - vx : (vx > x1 ? vx - x1 : 0.0);
                double dz = vz < z0 ? z0 - vz : (vz > z1 ? vz - z1 : 0.0);
                double t = j / (double) (HS_VOLCANOES - 1);
                double rbMax = HS_R * (1.0 - 0.3 * t);
                double maxScaleJ = Math.max(j <= 3 ? HS_ISL_W : 1.0, HS_LAND_WIDEN * CAL_W);
                double limUpper = rbMax * 1.19 * maxScaleJ + 8.0;
                if (dx > limUpper || dz > limUpper) continue;
                double sz = volcSize(vkey, j);
                double limSz = rbMax * Math.sqrt(sz) * maxScaleJ + 8.0;
                if (dx > limSz || dz > limSz) continue;
                double[] cg = calGeo(seed, mix(vkey, 0xC6E0L + j), vx, vz);
                boolean isOcean = 1.0 - smoothstep(0.30, 0.50, cg[0]) > 0.5;
                double widen = isOcean ? 1.0 : HS_LAND_WIDEN;
                boolean oceanIsl = isOcean && j <= 3;
                boolean isCal = !isOcean && calderaKindFromGeo(vkey, cg) >= 0;
                double rmFactor = isCal ? CAL_W : (oceanIsl ? HS_ISL_W : 1.0);
                double halfR = rbMax * widen * Math.sqrt(sz) * rmFactor + 8.0;
                if (dx <= halfR && dz <= halfR) return true;
            }
        }
        // 2. 俯冲岛弧层状火山 / 大洋岛弧基座 / 裂谷玄武岩盾（惰性查询 arcSite，零额外开销）
        long ax0 = (long) Math.floor(cxBox / ARC_GRID), az0 = (long) Math.floor(czBox / ARC_GRID);
        int aslot = ensureArcCell(w, st, seed, ax0, az0);
        int cn = w.arcCandN[aslot];
        double[] cxArr = w.arcCandX[aslot];
        double[] czArr = w.arcCandZ[aslot];
        long[] cgxArr = w.arcCandGx[aslot];
        long[] cgzArr = w.arcCandGz[aslot];
        double[][] csArr = w.arcCandSite[aslot];
        for (int ci = 0; ci < cn; ci++) {
            double sx = cxArr[ci], sz = czArr[ci];
            double dx = sx < x0 ? x0 - sx : (sx > x1 ? sx - x1 : 0.0);
            double dz = sz < z0 ? z0 - sz : (sz > z1 ? sz - z1 : 0.0);
            if (dx > 598.0 || dz > 598.0) continue;
            double[] v = csArr[ci];
            if (v == null) {
                v = arcSite(seed, cgxArr[ci], cgzArr[ci]);
                csArr[ci] = v;
            }
            if (v.length <= 1) continue;
            double halfR = (v[5] > 0.5 ? 2.45 * v[2] : v[2]) + 8.0;
            if (dx <= halfR && dz <= halfR) return true;
        }
        return false;
    }

    /** 有效地壳值（0=洋 … 1=厚陆壳；海岸约 0.53）。 */
    public static double crustValue(double x, double z) {
        return crustValue(requireSeed(), x, z);
    }

    private static double crustValue(long seed, double x, double z) {
        Diag d = new Diag();
        d.mode = 2;
        eval(seed, x, z, d, false);
        return d.crust;
    }

    /** 所在板块键（加权距离最近的站点）。 */
    public static long plateKey(double x, double z) {
        Diag d = new Diag();
        d.mode = 5;
        eval(requireSeed(), x, z, d, false);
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

    /** 地壳物理总厚度 (km)：以洋壳 7 km / 陆壳 35 km 为基底，叠加汇聚、平板俯冲与板内活化/古缝合增厚（无 0..1 截断）。 */
    public static double crustThicknessKm(double x, double z) {
        Diag d = new Diag();
        eval(requireSeed(), x, z, d, false);
        return d.crustThickKm;
    }

    /** 平板俯冲指数 ∈ [0, 1]（诊断/探针用，与岛弧火山空区门控同源）。 */
    public static double flatSlabIndex(double x, double z) {
        Diag d = new Diag();
        d.mode = 3;
        eval(requireSeed(), x, z, d, false);
        return d.platAndes;
    }

    /**
     * 0081a 地质省份分量（起伏层/小气候用，按 64 格网格缓存后插值）：
     * {山体包络高, 克拉通(0..1), 沉积盆地(0..1), 丘陵省(0..1), 高原, 盆岭, 地壳值, 到板块边界距离, 边界类型, 热点(0/1), 褶皱, 汇聚, 穹隆高, 穹隆权重, 裂谷深, 陆核深度(0121), 岛弧火山(0/1), 浅海/台地碳酸盐潜势(0..1)}。
     */
    public static double[] geology(double x, double z) {
        State st = requireState();
        long seed = st.seed;
        Diag d = new Diag();
        double h = eval(seed, x, z, d, true);
        storeGrid4IfAligned(WORK.get(), st, x, z, h, true);
        return new double[] {d.mountain, d.crat, d.sed, d.hillProv, d.plateau, d.basinRange, d.crust, d.e1, d.kind, d.hotspot, d.fold, d.conv, d.dome, d.domeW, d.rift, d.core, d.arcVolc, d.marineSed, d.suture, d.foldEnv, d.accrW, d.backArcW, d.transRidgeW, d.lipW, d.microW, d.plateAge, d.base, d.accrShift, d.landLipW, d.microM1W, d.microM2W, d.iceLipW};
    }

    /** 512m 宏观水文/快速门控专用的轻量地质矢量（fine=false，跳过百格侵蚀沟谷与细脊，构造与板块字段与 geology() 完全一致）。 */
    public static double[] geologyMacro(double x, double z) {
        State st = requireState();
        long seed = st.seed;
        Diag d = new Diag();
        double h = eval(seed, x, z, d, false);
        storeGrid4IfAligned(WORK.get(), st, x, z, h, false);
        return new double[] {d.mountain, d.crat, d.sed, d.hillProv, d.plateau, d.basinRange, d.crust, d.e1, d.kind, d.hotspot, d.fold, d.conv, d.dome, d.domeW, d.rift, d.core, d.arcVolc, d.marineSed, d.suture, d.foldEnv, d.accrW, d.backArcW, d.transRidgeW, d.lipW, d.microW, d.plateAge, d.base, d.accrShift, d.landLipW, d.microM1W, d.microM2W, d.iceLipW};
    }

    /** 极速板块边界距离 e1（仅算 Voronoi 板界距离，跳过地壳/噪声/地貌求值，供 Gabor 断层走向对齐用）。 */
    public static double plateBoundaryDist(double x, double z) {
        Diag d = new Diag();
        d.mode = 6;
        eval(requireSeed(), x, z, d, false);
        return Math.min(1e5, d.e1);
    }

    /** 0126 第 8 步板内起伏（陆上部分；从 eval 拆出——eval 字节码须留在 JVM 8000 字节 JIT 上限以内）。 */
    private static double intraplate(long seed, double x, double z, double wx, double wz, double base, double c, double sed, double land,
                                     double e1, double sutureWide, double mtn, double hillProv, double regRaw, boolean fine) {
        double detail = 0;
        // 0125 登记为"动力地形代理"（③ 未模拟过程）：±26 格（~±570 m）、λ6000（~5000 km）的板内长波隆坳——
        // 地球上对应地幔对流的动力地形（非洲超级隆起、刚果/密歇根/巴黎盆地型克拉通内坳陷，幅 ±0.5–1 km）与岩石圈热沉降，本模型都没有模拟，
        // 不能由 U/L/板界推出（挠曲已由前陆凹陷 foreland 给出，裂谷肩、穹隆各自单列）。不并入 λ11000 场 cv：cv 已决定地盾/地台与褶皱盖层，
        // 再让它定高低会把三者绑成同一张图；两场独立相当于两个波段的地幔流。见 COMPONENT_INVENTORY"区域起伏"
        double regional = REGIONAL_AMP * regRaw;
        if (regional < 0) {
            // 0080b：内陆基面降低后（92→76），−26 的区域洼地会压到海平面下成内陆积水斑。负向软饱和到"基面−66"深
            //（零点两侧斜率都为 1 → C1）
            double rLim = Math.max(0.5, base - 66);
            regional = -rLim * (1 - Math.exp(regional / rLim));
        }
        double coastRise = smoothstep(0.58, 0.88, c);   // 离岸渐起（地壳值门控，同上）
        // 阶段 1 收敛：HILL_AMP 与 hillProv 同在 λ1100，避让丘陵省与活跃造山带以免同频段重复叠加（归档 ② 未模拟板内拱穹）
        double archGate = coastRise * (1 - 0.75 * hillProv) * (1 - smoothstep(20, 80, mtn));
        double hills = fine && archGate > 0 ? HILL_AMP * archGate * perlinFbm(seed ^ 0x5B23FL, x, z, HILL_WL, 3) : 0;
        // 0.6.0：古缝合带宽裙边区域适度放松沉积平原作用于丘陵裙边，使残山从缓坡丘陵裙边自然拔起
        double sedFlat = sed * (1.0 - 0.45 * sutureWide);
        detail += land * (1 - 0.85 * sedFlat) * (regional * smoothstep(0.55, 0.80, c) + hills);
        return detail;
    }

    /** 0126 第 6 步克拉通 / 沉积盆地（从 eval 拆出，见调用处）：返回压低后的基面，{沉积, 克拉通, 克拉通高, 抬升, 克拉通基底, 浅海沉积, 前陆, 海岸} 写进 w.cs。 */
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
        w.cvPt = cv;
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
        double marineSed = land * Math.max(platform, coastal) * (1 - smoothstep(10, 90, mtn)) * (1 - crat);
        double sed = Math.max(marineSed, land * forelandB * (1 - smoothstep(10, 90, mtn)) * (1 - crat));
        base -= sed * Math.max(0, base - SED_FLOOR);
        w.cs[0] = sed; w.cs[1] = crat; w.cs[2] = cratH; w.cs[3] = upl; w.cs[4] = cratExt; w.cs[5] = marineSed;
        w.cs[6] = forelandB; w.cs[7] = coastal;
        return base;
    }

    /** 诊断输出（探针用，生产路径传 null）。 */
    static final class Diag {
        int mode;   // 0=完整诊断, 1=仅混合速度 vbx/vbz, 2=仅地壳值 crust
        long plate;
        boolean plateCont;
        int kind = -1;
        int hotspot;   // 1 = 处于热点火山体内
        int arcVolc;   // 1 = 处于岛弧层状火山体内
        double e1 = Double.MAX_VALUE, e2 = Double.MAX_VALUE;
        double crust, base, tect, detail, mountain;
        double dome, domeW;   // 0.6.0 三源地质穹隆高度 / 权重
        double rift;          // 0081d 裂谷深度（格，≥0；断层崖用）
        double core;          // 0121 陆核深度（陆核形状场，中心 ~1、海岸 ~0）
        double vbx, vbz;      // 0082 混合板块速度（火山链规范中心用）
        double side;   // 主导边界的有向坐标（仰冲/陆壳侧为正）
        double fold, foldEnv;   // 褶皱带高度增量 / 褶皱冲断带包络
        double hd, br, hillProv;   // 压扭平行山系 / 盆岭 / 丘陵省 权重
        double plateau, hillRel, conv, basinRange, crat, sed, marineSed, suture;
        double accrW, accrShift, backArcW, transRidgeW, lipW, microW, plateAge, landLipW, microM1W, microM2W, iceLipW;
        double crustThickKm, platAndes;
        double baseThickKm, riftThinKm, backArcThinKm, openThinFactor, accrThickKm, trThickKm;
    }

    private static double shelfCarbonate(double passive, double c, double mtn) {
        return passive * smoothstep(0.28, 0.44, c) * (1 - smoothstep(0.56, 0.70, c)) * (1 - smoothstep(10, 90, mtn));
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

    /** 板块记录下标（PR_RESERVED 原 PR_AGE 已退役，保留布局位置为零；真实洋壳年龄由空间扩散边界场 oceanAgeNorm 计算）。 */
    private static final int PR_CX = 0, PR_CZ = 1, PR_W = 2, PR_POLE_X = 3, PR_POLE_Z = 4, PR_OMEGA = 5,
        PR_RESERVED = 6, PR_CONT = 7;

    private static final int MAX_RIDGE_SEGS = 256;

    /** 细胞块：11×11 邻域细胞 + 块内板块表 + 发散洋脊边段列表（只随块坐标变化）。 */
    private static final class Block {
        boolean valid, singlePlate;
        long seed, gx, gz;
        final Fine[] fine = new Fine[FINE_N];
        final double[] fx = new double[FINE_N], fz = new double[FINE_N];   // 连续存放（距离热循环）
        final int[] fineB = new int[FINE_N];          // 细胞 → 块内板块下标
        final long[] bPid = new long[FINE_N];
        final double[][] bPr = new double[FINE_N][];
        int bn, kn, rbn, singleCellIdx;
        final double[] kFx = new double[FINE_N], kFz = new double[FINE_N];
        final int[] kFineB = new int[FINE_N], kOrig = new int[FINE_N];
        final long[] rPid = new long[FINE_N];
        final double[][] rPr = new double[FINE_N][];
        int ridgeSegN;
        final int[] rsPlateOff = new int[FINE_N + 1];
        final int[] rsByPlate = new int[MAX_RIDGE_SEGS * 2];
        final double[] rsMx = new double[MAX_RIDGE_SEGS], rsMz = new double[MAX_RIDGE_SEGS];
        final double[] rsTx = new double[MAX_RIDGE_SEGS], rsTz = new double[MAX_RIDGE_SEGS];
        final double[] rsHalfL = new double[MAX_RIDGE_SEGS], rsInvRate = new double[MAX_RIDGE_SEGS];
        final double[] rsDivW = new double[MAX_RIDGE_SEGS], rsMaxD2 = new double[MAX_RIDGE_SEGS];
    }

    private static final int MAX_CBLK_LOBES = 512;
    private static final int CBLK_STRIDE = 14;
    private static final int SUB_STRIDE = 15;
    private static final double[] EMPTY_SUB_DATA = new double[0];
    private static final long[] EMPTY_LONG_DATA = new long[0];

    /** 古陆核块：9×9 格点的全部瓣（紧凑扁平数组 + 平行克拉通 ID 表）。 */
    private static final class ContBlock {
        boolean valid;
        long seed;
        int n;
        double[] data = EMPTY_SUB_DATA;
        long[] cratonIds = EMPTY_LONG_DATA;
        // 0080f：32×32 子格紧凑数组——每个子格直接复制影响椭圆与之相交的瓣参数（按原序号升序 → 结果逐位不变）
        final double[][] sub = new double[SUB * SUB][];   // 按需建立（随机访问时只建用到的子格）
        final long[][] subCratonIds = new long[SUB * SUB][];
        long gx0, gz0;
    }

    private static final int SUB = 32;

    private static final class SiteCache {
        final long[] hsKey = new long[HS_CACHE];
        final double[][] hsVal = new double[HS_CACHE][];
        final long[] fineKeyC = new long[SITE_CACHE];
        final Fine[] fineVal = new Fine[SITE_CACHE];
        final long[] plateKeyC = new long[SITE_CACHE];
        final double[][] plateVal = new double[SITE_CACHE][];
        final long[] contKeyC = new long[SITE_CACHE];
        final double[][] contVal = new double[SITE_CACHE][];
    }

    /** 单次求值的工作区（线程本地复用）。 */
    private static final class Work {
        final SiteCache sites;
        final long[] arcCellEp = new long[16];
        final long[] arcCellK = new long[16];
        final int[] arcCandN = new int[16];
        final double[][] arcCandX = new double[16][9];
        final double[][] arcCandZ = new double[16][9];
        final long[][] arcCandGx = new long[16][9];
        final long[][] arcCandGz = new long[16][9];
        final double[][][] arcCandSite = new double[16][9][];
        final boolean[] hsGridValid = new boolean[1];
        final long[] hsGridSeed = new long[1], hsGx0 = new long[1], hsGz0 = new long[1];
        final int[] hsGridRad = new int[1], hsActiveN = new int[1];
        final double[][][] hsActive = new double[1][121][];
        final long[][] hsActiveVkey = new long[1][121];
        int hsLipN, hsIceN;
        final int[] hsLipIdx = new int[121], hsIceIdx = new int[121];
        final Block[] blocks = new Block[256];
        final double[] d = new double[FINE_N];
        final double[] trkD = new double[FINE_N];
        final int[] trkK = new int[FINE_N];
        final double[] q2 = new double[FINE_N];
        final int[] activeK = new int[FINE_N];
        final double[] fd = new double[1];
        final double[] sc = new double[2];
        final double[] pairE = new double[MAX_PLATES * (MAX_PLATES - 1) / 2];
        double mtn, plateau, trench, ridge, rift, shoulder, transform, dCrust, foreland, forearc;
        double accrW, accrLift, accrShift, backArcW, transRidgeW, plateAge, microM1W, microM1Rel, microM1SpineW, farComp, microField;
        double thickRidgeKm, thickPlatKm, platAndes, riftThinKm, backArcThinW, openThinFactor, trThickKm, accrThickKm;
        double arcThickKm, arcRepW, arcWedgeDb, baStraitThinW, baTransHorstKm;
        double ridgeE, ridgeDiv, ridgeDivW;
        final double[] oceanFeat = new double[9];
        final double[] domeOut = new double[2];
        final double[] pairAcc = new double[28];
        final double[] proxTmp = new double[8];
        final double[] trkOut = new double[6];
        double fold, foldEnv, hdW, brAcc, brW, mgx, mgz, axC, axS, axN, ridgeAxC, ridgeAxS, ridgeAxN;
        double e1, e2, cvPt, bestW, bestSide, bestSlabAge;
        int bestKind;
        final double[] bD = new double[FINE_N];
        final double[] bD2 = new double[FINE_N];
        final double[] bLim2 = new double[FINE_N];
        final int[] bSlot = new int[FINE_N];
        final double[] bS = new double[FINE_N];
        final int[] rsSegB1 = new int[MAX_RIDGE_SEGS], rsSegB2 = new int[MAX_RIDGE_SEGS];
        final int[] rsPlateCnt = new int[FINE_N];
        final double[] lobeV = new double[MAX_CBLK_LOBES];
        final int[] subOrd = new int[MAX_CBLK_LOBES];
        final double[] cblkTmp = new double[MAX_CBLK_LOBES * CBLK_STRIDE];
        final double[] subTmp = new double[MAX_CBLK_LOBES * SUB_STRIDE];
        final long[] cblkCidTmp = new long[MAX_CBLK_LOBES];
        final long[] subCidTmp = new long[MAX_CBLK_LOBES];
        final boolean[] eroValid = new boolean[ERO_OCT];
        final long[] eroSeed = new long[ERO_OCT], eroGx0 = new long[ERO_OCT], eroGz0 = new long[ERO_OCT];
        final double[][] eroCx = new double[ERO_OCT][25], eroCz = new double[ERO_OCT][25];
        // 候选板块
        final long[] pid = new long[MAX_PLATES];
        final double[][] pr = new double[MAX_PLATES][];
        final double[] dP = new double[MAX_PLATES], delta = new double[MAX_PLATES];
        final double[] gx = new double[MAX_PLATES], gz = new double[MAX_PLATES], gw = new double[MAX_PLATES];
        final double[] vx = new double[MAX_PLATES], vz = new double[MAX_PLATES];
        final double[] crust = new double[MAX_PLATES];
        final double[] fRaw = new double[MAX_PLATES], om = new double[MAX_PLATES];   // 陆核场原值 / 地壳混合权
        final double[] gapRaw = new double[MAX_PLATES], secRaw = new double[MAX_PLATES], microRaw = new double[MAX_PLATES];
        final double[] cs = new double[8];   // 0126 cratonSed 输出（[5]=浅海沉积, [6]=forelandB, [7]=coastal）
        double lastGap, lastSec, lastMicro;
        final boolean[] cont = new boolean[MAX_PLATES], crustDone = new boolean[MAX_PLATES];
        final ContBlock[] cblk = new ContBlock[64];
        final Work root;
        boolean velGuard, calGuard, arcGuard, vbaseGuard;
        Work workVel, workCal, workNested, workVbase;
        // 参数缓存（键含 epoch → 换种子自动失效；纯函数记忆，不影响结果；仅主 WORK 分配以节省嵌套栈内存）
        final long[] memoX, memoZ, memoEpoch;
        final double[] memoH;
        final long[] memoX2, memoZ2, memoEpoch2;
        final double[] memoH2;
        long g4FineEpoch = -1L, g4MacroEpoch = -1L;
        final long[] g4FineK, g4MacroK;
        final Grid4Tile[] g4FineV, g4MacroV;
        final long[] hsKey;
        final double[][] hsVal;
        final long[] fineKeyC;
        final Fine[] fineVal;
        final long[] plateKeyC;
        final double[][] plateVal;
        final long[] contKeyC;
        final double[][] contVal;
        Work(SiteCache sites, boolean withMemo, Work root) {
            this.sites = sites;
            this.root = root != null ? root : this;
            if (withMemo) {
                this.memoX = new long[MEMO]; this.memoZ = new long[MEMO]; this.memoEpoch = new long[MEMO];
                this.memoH = new double[MEMO];
                this.memoX2 = new long[MEMO]; this.memoZ2 = new long[MEMO]; this.memoEpoch2 = new long[MEMO];
                this.memoH2 = new double[MEMO];
                this.g4FineK = new long[16]; this.g4FineV = new Grid4Tile[16];
                this.g4MacroK = new long[16]; this.g4MacroV = new Grid4Tile[16];
            } else {
                this.memoX = null; this.memoZ = null; this.memoEpoch = null; this.memoH = null;
                this.memoX2 = null; this.memoZ2 = null; this.memoEpoch2 = null; this.memoH2 = null;
                this.g4FineK = null; this.g4FineV = null;
                this.g4MacroK = null; this.g4MacroV = null;
            }
            this.hsKey = sites.hsKey;
            this.hsVal = sites.hsVal;
            this.fineKeyC = sites.fineKeyC;
            this.fineVal = sites.fineVal;
            this.plateKeyC = sites.plateKeyC;
            this.plateVal = sites.plateVal;
            this.contKeyC = sites.contKeyC;
            this.contVal = sites.contVal;
            java.util.Arrays.fill(arcCellEp, -1L);
        }
        Work getWorkVel() { return workVel != null ? workVel : (workVel = new Work(sites, false, root)); }
        Work getWorkCal() { return workCal != null ? workCal : (workCal = new Work(sites, false, root)); }
        Work getWorkNested() { return workNested != null ? workNested : (workNested = new Work(sites, false, root)); }
        Work getWorkVbase() { return workVbase != null ? workVbase : (workVbase = new Work(sites, false, root)); }
    }

    private static double fastExpm1(double x) {
        if (x >= 0.01 || x <= -0.01) return Math.exp(x) - 1.0;
        return x * (1.0 + x * (0.5 + x * (0.16666666666666666 + x * (0.041666666666666664 + x * 0.008333333333333333))));
    }

    private static double fastLog1p(double x) {
        return x >= 0.01 ? Math.log(1.0 + x) : Math.log1p(x);
    }

    private static double fastTanh(double x) {
        if (x >= 18.0) return 1.0;
        if (x <= -18.0) return -1.0;
        double ax = Math.abs(x);
        if (ax < 0.02) {
            double x2 = x * x;
            return x * (1.0 - x2 * (0.3333333333333333 - x2 * 0.13333333333333333));
        }
        double e2 = Math.exp(2.0 * x);
        return (e2 - 1.0) / (e2 + 1.0);
    }

    private static final int SITE_CACHE = 8192;   // 2 路组相联
    /** 权重截断：低于此值的混合项不求值（归一后高程误差 < 1e-5×幅度）。 */
    private static final double NEGLIGIBLE = 1e-5;
    private static final double CRUST_SKIP = CRUST_TAU * 11.6;   // exp(−11.6) ≈ 1e-5
    private static final double CRUST_SKIP_EXACT = CRUST_TAU * 11.512926;   // −τ·ln(1e-5)：高于此值 exp 必 < 1e-5

    private static void plateVelForRecord(double[] pr, double x, double z, double[] out2) {
        double rvx = -pr[PR_OMEGA] * (z - pr[PR_POLE_Z]);
        double rvz = pr[PR_OMEGA] * (x - pr[PR_POLE_X]);
        double vsat = plateVelSat(rvx, rvz);
        out2[0] = rvx * vsat;
        out2[1] = rvz * vsat;
    }

    /** 0.7.0 提取 Block B（11×11 细胞网格）内部所有真实发散洋中脊 Voronoi 边段（按行主序构建并按板块 CSR 分区，严格 P6 确定性）。 */
    private static void extractRidgeSegments(Block B, Work w) {
        int bw = 2 * FINE_SEARCH + 1;
        int bn = B.bn;
        int[] plateCnt = w.rsPlateCnt;
        for (int b = 0; b < bn; b++) plateCnt[b] = 0;
        int[] segB1 = w.rsSegB1, segB2 = w.rsSegB2;
        double[] v1 = w.sc;
        double vx2 = 0.0, vz2 = 0.0;
        int segN = 0;
        final int[] drs = {0, 1, 1, 1};
        final int[] dcs = {1, 0, 1, -1};
        for (int r = 1; r < bw - 1; r++) {
            for (int c = 1; c < bw - 1; c++) {
                int idx1 = r * bw + c;
                Fine f1 = B.fine[idx1];
                for (int dir = 0; dir < 4; dir++) {
                    int r2 = r + drs[dir], c2 = c + dcs[dir];
                    if (r2 < 1 || r2 >= bw - 1 || c2 < 1 || c2 >= bw - 1) continue;
                    int idx2 = r2 * bw + c2;
                    Fine f2 = B.fine[idx2];
                    if (f1.plate == f2.plate) continue;
                    double dx = f2.x - f1.x, dz = f2.z - f1.z;
                    double l2 = dx * dx + dz * dz;
                    if (l2 < 1.0) continue;
                    double mx = 0.5 * (f1.x + f2.x), mz = 0.5 * (f1.z + f2.z);
                    double rSq = 0.25 * l2 * 0.72;
                    boolean blocked = false;
                    int rLo = Math.max(0, Math.min(r, r2) - 1), rHi = Math.min(bw - 1, Math.max(r, r2) + 1);
                    int cLo = Math.max(0, Math.min(c, c2) - 1), cHi = Math.min(bw - 1, Math.max(c, c2) + 1);
                    for (int rr = rLo; rr <= rHi && !blocked; rr++) {
                        for (int cc = cLo; cc <= cHi; cc++) {
                            int io = rr * bw + cc;
                            if (io == idx1 || io == idx2) continue;
                            double odx = B.fx[io] - mx, odz = B.fz[io] - mz;
                            if (odx * odx + odz * odz < rSq) { blocked = true; break; }
                        }
                    }
                    if (blocked) continue;
                    double invL = 1.0 / Math.sqrt(l2);
                    double nx = dx * invL, nz = dz * invL;
                    plateVelForRecord(f1.pr, mx, mz, v1);
                    double vx1 = v1[0], vz1 = v1[1];
                    plateVelForRecord(f2.pr, mx, mz, v1);
                    vx2 = v1[0]; vz2 = v1[1];
                    double div = -((vx1 - vx2) * nx + (vz1 - vz2) * nz);
                    if (div <= 0.05) continue;
                    if (segN >= MAX_RIDGE_SEGS) break;
                    int b1 = B.fineB[idx1], b2 = B.fineB[idx2];
                    segB1[segN] = b1;
                    segB2[segN] = b2;
                    plateCnt[b1]++;
                    plateCnt[b2]++;
                    B.rsMx[segN] = mx;
                    B.rsMz[segN] = mz;
                    B.rsTx[segN] = -nz;
                    B.rsTz[segN] = nx;
                    B.rsHalfL[segN] = 0.50 * FINE_GRID;
                    double invRate = 1.0 / (Math.max(0.05, 0.5 * div) * OCEAN_AGE_V_SCALE);
                    B.rsInvRate[segN] = invRate;
                    B.rsDivW[segN] = smoothstep(0.05, 0.35, div);
                    double maxD = Math.min(AGE_WIN_HI, OCEAN_AGE_MAX_MA / invRate);
                    B.rsMaxD2[segN] = maxD * (maxD + 120.0);
                    segN++;
                }
            }
        }
        B.ridgeSegN = segN;
        int off = 0;
        for (int b = 0; b < bn; b++) {
            B.rsPlateOff[b] = off;
            off += plateCnt[b];
            plateCnt[b] = B.rsPlateOff[b];
        }
        B.rsPlateOff[bn] = off;
        for (int i = 0; i < segN; i++) {
            B.rsByPlate[plateCnt[segB1[i]]++] = i;
            B.rsByPlate[plateCnt[segB2[i]]++] = i;
        }
    }

    /** 0.7.0 连续 O(1) 空间洋壳年龄场 ∈ [0, 1]（C∞ 加权超额对数汇聚至 180 Ma，距窗口渐隐）。 */
    private static double oceanAgeNorm(Work w, Block B, long pid, int plateSlot, double wx, double wz, int m) {
        double sum = 0.0;
        if (B.ridgeSegN > 0) {
            int pb = -1;
            int bn = B.bn;
            long[] bPid = B.bPid;
            for (int b = 0; b < bn; b++) {
                if (bPid[b] == pid) { pb = b; break; }
            }
            if (pb >= 0) {
                int start = B.rsPlateOff[pb], end = B.rsPlateOff[pb + 1];
                int[] byPlate = B.rsByPlate;
                for (int p = start; p < end; p++) {
                    int i = byPlate[p];
                    double dx = wx - B.rsMx[i], dz = wz - B.rsMz[i];
                    double proj = dx * B.rsTx[i] + dz * B.rsTz[i];
                    double hl = B.rsHalfL[i];
                    if (proj > hl) proj = hl;
                    else if (proj < -hl) proj = -hl;
                    double px = dx - proj * B.rsTx[i], pz = dz - proj * B.rsTz[i];
                    double d2 = px * px + pz * pz;
                    if (d2 >= B.rsMaxD2[i] + 1e-6) continue;
                    double d = Math.sqrt(d2 + 3600.0) - 60.0;
                    if (d >= AGE_WIN_HI) continue;
                    double tRaw = d * B.rsInvRate[i];
                    if (tRaw >= OCEAN_AGE_MAX_MA) continue;
                    double winFade = 1.0 - smoothstep(AGE_WIN_LO, AGE_WIN_HI, d);
                    double wCand = B.rsDivW[i] * winFade;
                    if (wCand > 0.0) {
                        sum += wCand * fastExpm1((OCEAN_AGE_MAX_MA - tRaw) / OCEAN_AGE_SOFT_TAU);
                    }
                }
            }
        }
        if (plateSlot >= 0 && m > 1) {
            for (int b = 0; b < m; b++) {
                if (b == plateSlot || w.delta[b] >= E_CUT * 1.8) continue;
                double e = softMax(w.delta[plateSlot], w.delta[b], SOFT_E);
                if (e >= 0.9 * E_CUT) continue;
                double nx = w.gx[plateSlot] - w.gx[b], nz = w.gz[plateSlot] - w.gz[b];
                double nl = Math.sqrt(nx * nx + nz * nz + 0.25);
                nx /= nl; nz /= nl;
                double div = -((w.vx[plateSlot] - w.vx[b]) * nx + (w.vz[plateSlot] - w.vz[b]) * nz);
                if (div <= 0.05) continue;
                double tRawLoc = e / (Math.max(0.05, 0.5 * div) * OCEAN_AGE_V_SCALE);
                if (tRawLoc >= OCEAN_AGE_MAX_MA) continue;
                double divW = smoothstep(0.05, 0.35, div) * (1.0 - smoothstep(0.55 * E_CUT, 0.9 * E_CUT, e));
                if (divW > 0.0) {
                    sum += divW * fastExpm1((OCEAN_AGE_MAX_MA - tRawLoc) / OCEAN_AGE_SOFT_TAU);
                }
            }
        }
        if (sum <= 0.0) return 1.0;
        double tMa = Math.max(0.0, OCEAN_AGE_MAX_MA - OCEAN_AGE_SOFT_TAU * fastLog1p(sum));
        return tMa / OCEAN_AGE_MAX_MA;
    }

    /** 0.7.0 按候选板块权重混合计算当前列的空间洋壳年龄（仅海洋/过渡热浮力或诊断模式按需调用）。 */
    private static double evalBlendedOceanAge(Work w, Block B, double wx, double wz, double cw, int m) {
        if (m == 1) return oceanAgeNorm(w, B, w.pid[0], -1, wx, wz, 1);
        double acc = 0.0;
        for (int a = 0; a < m; a++) {
            double om = w.om[a];
            if (om > 0.0) acc += om * oceanAgeNorm(w, B, w.pid[a], a, wx, wz, m);
        }
        return acc / cw;
    }

    private static final double THERM_E180 = Math.exp(-0.38 * Math.sqrt(181.0 / 25.0) - 180.0 / 85.0);

    /** 0.7.0 Parsons-Sclater 洋壳冷却热浮力 (等效空气柱 km；t=0 取近 RIDGE_THERM_DB_KM，t=180 Ma 严格归零)。 */
    private static double oceanThermalBuoyancyKm(double ageNorm) {
        double tMa = clamp01(ageNorm) * OCEAN_AGE_MAX_MA;
        double e = Math.exp(-0.38 * Math.sqrt((tMa + 1.0) / 25.0) - tMa / 85.0);
        return RIDGE_THERM_DB_KM * Math.max(0.0, (e - THERM_E180) / (1.0 - THERM_E180));
    }

    /** 0.7.0 海/陆分段阿基米德 Airy 均衡（陆/水载荷分水岭位于 SEA_LEVEL，C∞ 光滑过渡）。 */
    private static double airyElevation(double buoySumKm, double dBThermKm) {
        double db = buoySumKm - B_SEA_KM + dBThermKm;
        double rad = Math.sqrt(db * db + AIRY_DB_TRANS * AIRY_DB_TRANS);
        return SEA_LEVEL
            + 0.5 * (GAMMA_LAND + GAMMA_SEA) * db
            + 0.5 * (GAMMA_LAND - GAMMA_SEA) * (rad - AIRY_DB_TRANS);
    }

    private static void warpCoord(long seed, double x, double z, double[] out2) {
        out2[0] = x + WARP_A_AMP * noise(seed ^ 0xA0FA1L, x, z, WARP_A_WL, 2)
            + WARP_B_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_B_WL, 2)
            + WARP_C_AMP * noise(seed ^ 0xA2C11L, x, z, WARP_C_WL, 1);
        out2[1] = z + WARP_A_AMP * noise(seed ^ 0xA1EB2L, x, z, WARP_A_WL, 2)
            + WARP_B_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_B_WL, 2)
            + WARP_C_AMP * noise(seed ^ 0xA3D07L, x, z, WARP_C_WL, 1);
    }

    /** 0.7.0 无递归 5×5 细胞近邻板块查询（供热点链跨俯冲边界截断判定；5×5 严格覆盖 FINE_JITTER = 0.90）。 */
    private static Fine nearestFineSite(Work w, long seed, double x, double z) {
        warpCoord(seed, x, z, w.sc);
        double wx = w.sc[0], wz = w.sc[1];
        long gx0 = (long) Math.floor(wx / FINE_GRID), gz0 = (long) Math.floor(wz / FINE_GRID);
        Fine best = null;
        double bd2 = Double.MAX_VALUE;
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                Fine f = fineSite(w, seed, gx, gz);
                double dx = wx - f.x, dz = wz - f.z;
                double d2 = dx * dx + dz * dz;
                if (d2 < bd2) { bd2 = d2; best = f; }
            }
        }
        return best;
    }

    /** 候选板块在查询点携带的地壳（大陆漂移：按板块在此处的速度回溯取样；按需计算并记忆）。 */
    private static double candCrust(Work w, long seed, int a, double wx, double wz, double coastN, boolean needSec) {
        if (w.crustDone[a]) return w.crust[a];
        double fx = wx - DRIFT * w.vx[a], fz = wz - DRIFT * w.vz[a];
        double f = pangaea(w, seed, fx, fz, 0.0, needSec) - PANGAEA_THRESHOLD;
        w.fRaw[a] = f;
        w.gapRaw[a] = w.lastGap;
        w.secRaw[a] = w.lastSec;
        w.microRaw[a] = w.lastMicro;
        w.crust[a] = smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, f + coastN);
        w.cont[a] = f > 0;
        w.crustDone[a] = true;
        return w.crust[a];
    }

    /** 候选板块 a 若位于 (x,z) 时携带的地壳（不记忆；前陆褶皱回溯取样用）。 */
    private static double crustAt(Work w, long seed, int a, double x, double z, double coastN) {
        double f = pangaea(w, seed, x - DRIFT * w.vx[a], z - DRIFT * w.vz[a], 0.0, false) - PANGAEA_THRESHOLD;
        return smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, f + coastN);
    }

    /** 板块记录（缓存）：{cx, cz, 加性权重, 欧拉极 x/z, 角速度, 洋壳年龄 0..1, 陆块板 0/1}。 */
    private static double[] plateRecord(Work w, long seed, long id, double cx, double cz, double weight, boolean micro) {
        long key = mix(seed ^ 0x9EC0DL, id);
        int slot = (int) (key & (SITE_CACHE - 2));
        if (w.plateVal[slot] != null && w.plateKeyC[slot] == key) return w.plateVal[slot];
        if (w.plateVal[slot + 1] != null && w.plateKeyC[slot + 1] == key) return w.plateVal[slot + 1];
        // 陆块板 = 板心在陆上，或携带了某个陆核（陆核中心归本板）。只看板心会把"背着大陆、板心在洋里"
        // 的板当成洋板：快速冲向最近的大陆（往往就是自己背着的那块），陆-陆碰撞被系统性高估
        double cont = pangaea(w, seed, cx, cz, 0.0, false) - PANGAEA_THRESHOLD > 0 || carriesCore(w, seed, id, cx, cz) ? 1 : 0;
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
        double[] v = {cx, cz, weight, cx + rp * StrictMath.cos(pa), cz + rp * StrictMath.sin(pa), omega, 0.0, cont};
        if (w.plateVal[slot] != null) {   // 旧条目降到第二路（近似 LRU）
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
        if (w.fineVal[slot] != null && w.fineKeyC[slot] == key) return w.fineVal[slot];
        if (w.fineVal[slot + 1] != null && w.fineKeyC[slot + 1] == key) return w.fineVal[slot + 1];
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
        if (w.fineVal[slot] != null) {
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
        if (w.contVal[slot] != null && w.contKeyC[slot] == key) return w.contVal[slot];
        if (w.contVal[slot + 1] != null && w.contKeyC[slot + 1] == key) return w.contVal[slot + 1];
        if (w.contVal[slot] != null) {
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
            if (hash01(seed, id, 120) < MICRO_LOBE_PROB) {
                double ma = 2.0 * Math.PI * hash01(seed, id, 121);
                double mr = lerp(0.24, 0.42, hash01(seed, id, 122)) * r;
                double mel = lerp(0.48, 0.76, hash01(seed, id, 123));
                double md = lerp(1.58, 2.05, hash01(seed, id, 124)) * r;
                double mang = ma + 0.5 * Math.PI + 0.45 * (hash01(seed, id, 125) - 0.5);
                ls.add(new double[] {sx + md * StrictMath.cos(ma), sz + md * StrictMath.sin(ma), mr,
                    StrictMath.cos(mang), StrictMath.sin(mang), mel, 0.0, 2.0, r});
            }
            v = new double[LOBE_STRIDE * ls.size()];
            for (int l = 0; l < ls.size(); l++) {
                double[] row = ls.get(l);
                int base = LOBE_STRIDE * l;
                System.arraycopy(row, 0, v, base, 9);
                double lr = row[2], el = row[5], tk = row[6], rref = row[8];
                boolean isSpecial = row[7] != 0.0;
                double perpScale = 1.0 / (el * (1.0 + tk));
                double qf = Math.min(el, perpScale);
                double mm = lr * el * (1.0 - tk) / rref;
                double mMin = Math.sqrt(mm * mm + LOBE_M_MIN * LOBE_M_MIN);
                double qMaxPang = isSpecial ? 1.0 : 1.0 - LOBE_KINK / mMin + (LOBE_KINK - PANGAEA_FLOOR + SOFT_PANGAEA);
                double reachPang = qMaxPang * lr / qf;
                double reachPang2 = reachPang * reachPang;
                double qMaxCore = isSpecial ? 0.0 : 1.0 - LOBE_KINK / mMin + (LOBE_KINK - PANGAEA_CORE_FLOOR);
                double reachCore = qMaxCore * lr / qf;
                double reachCore2 = isSpecial ? 0.0 : reachCore * reachCore * 1.000002;
                v[base + 9] = perpScale;
                v[base + 10] = qMaxPang;
                v[base + 11] = reachPang2;
                v[base + 12] = reachCore2;
            }
        }
        w.contKeyC[slot] = key;
        w.contVal[slot] = v;
        return v;
    }

    private static final ThreadLocal<Work> WORK = ThreadLocal.withInitial(() -> new Work(new SiteCache(), true, null));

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
        Work root = WORK.get();
        Work w = (!root.velGuard && !root.calGuard && !root.arcGuard && !root.vbaseGuard) ? root
            : root.velGuard ? root.getWorkVel()
            : root.calGuard ? root.getWorkCal()
            : root.arcGuard ? root.getWorkNested()
            : root.getWorkVbase();   // 0082：岛弧火山选址与基底倾角收敛的嵌套求值各自使用独立缓存
        long gx0 = (long) Math.floor(wx / FINE_GRID), gz0 = (long) Math.floor(wz / FINE_GRID);
        // 细胞块：16×16 直接映射缓存（按需懒分配，覆盖宽气候 sweep 与 floodTile 细胞块窗口不抖动）
        int bslot = (((int) gx0 & 15) << 4) | ((int) gz0 & 15);
        Block B = w.blocks[bslot];
        if (B == null) { B = new Block(); w.blocks[bslot] = B; }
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
            double x0 = gx0 * FINE_GRID, x1 = x0 + FINE_GRID;
            double z0 = gz0 * FINE_GRID, z1 = z0 + FINE_GRID;
            int bw = 2 * FINE_SEARCH + 1;
            double maxDmin = Double.MAX_VALUE;
            for (int r = FINE_SEARCH - 1; r <= FINE_SEARCH + 1; r++) {
                for (int c = FINE_SEARCH - 1; c <= FINE_SEARCH + 1; c++) {
                    int idx = r * bw + c;
                    double mx = Math.max(Math.abs(B.fx[idx] - x0), Math.abs(B.fx[idx] - x1));
                    double mz = Math.max(Math.abs(B.fz[idx] - z0), Math.abs(B.fz[idx] - z1));
                    double dc = Math.sqrt(mx * mx + mz * mz);
                    if (dc < maxDmin) maxDmin = dc;
                }
            }
            double maxLim = maxDmin + 2 * E_CUT + SOFT_D + 16.0;
            double maxLim2 = (maxLim + 1.0) * (maxLim + 1.0);
            double maxReach = maxLim + NORMAL_REACH + 2.0;
            double maxReach2 = maxReach * maxReach;
            double[] boxD2 = w.q2;
            double[] plateMinBoxD2 = w.bD2;
            int[] oldToNew = w.bSlot;
            for (int b = 0; b < B.bn; b++) plateMinBoxD2[b] = Double.MAX_VALUE;
            for (int kk = 0; kk < FINE_N; kk++) {
                double bdx = B.fx[kk] < x0 ? x0 - B.fx[kk] : (B.fx[kk] > x1 ? B.fx[kk] - x1 : 0.0);
                double bdz = B.fz[kk] < z0 ? z0 - B.fz[kk] : (B.fz[kk] > z1 ? B.fz[kk] - z1 : 0.0);
                double d2 = bdx * bdx + bdz * bdz;
                boxD2[kk] = d2;
                int b = B.fineB[kk];
                if (d2 < plateMinBoxD2[b]) plateMinBoxD2[b] = d2;
            }
            B.rbn = 0;
            for (int b = 0; b < B.bn; b++) {
                if (plateMinBoxD2[b] < maxLim2) {
                    oldToNew[b] = B.rbn;
                    B.rPid[B.rbn] = B.bPid[b];
                    B.rPr[B.rbn] = B.bPr[b];
                    B.rbn++;
                } else {
                    oldToNew[b] = -1;
                }
            }
            if (B.rbn == 1) {
                B.singlePlate = true;
                int scIdx = 0;
                for (int kk = 0; kk < FINE_N; kk++) {
                    if (oldToNew[B.fineB[kk]] == 0) { scIdx = kk; break; }
                }
                B.singleCellIdx = scIdx;
                B.kn = 0;
            } else {
                B.singlePlate = false;
                int kn = 0;
                for (int kk = 0; kk < FINE_N; kk++) {
                    int nb = oldToNew[B.fineB[kk]];
                    if (nb >= 0 && boxD2[kk] < maxReach2) {
                        B.kFx[kn] = B.fx[kk];
                        B.kFz[kn] = B.fz[kk];
                        B.kFineB[kn] = nb;
                        B.kOrig[kn] = kk;
                        kn++;
                    }
                }
                B.kn = kn;
            }
            if (B.bn == 1) B.ridgeSegN = 0;
            else extractRidgeSegments(B, w);
            B.seed = seed;
            B.gx = gx0;
            B.gz = gz0;
            B.valid = true;
        }
        if (diag != null && diag.mode == 5) {
            if (B.singlePlate) {
                diag.plate = B.rPid[0];
                return 0.0;
            }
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
            diag.plate = B.fine[imin].plate;
            return 0.0;
        }
        if (B.singlePlate) {
            w.pid[0] = B.rPid[0];
            w.pr[0] = B.rPr[0];
            return evalSinglePlate(w, seed, x, z, wx, wz, B, B.singleCellIdx, diag, fine);
        }
        // 第一遍（纯乘法加法，无 sqrt）：遍历紧缩后格点求最近细胞 dmin2/imin 与各块内板块最小平方距离 bD2
        double[] fx = B.kFx, fz = B.kFz;
        int[] fineB = B.kFineB;
        int kn = B.kn, bn = B.rbn;
        double[] q2Arr = w.q2, bD2 = w.bD2, bLim2 = w.bLim2, bD = w.bD, bS = w.bS;
        int[] bSlot = w.bSlot;
        for (int b = 0; b < bn; b++) { bD2[b] = Double.MAX_VALUE; bSlot[b] = -1; bS[b] = 0; }
        double dmin2 = Double.MAX_VALUE;
        int imin = 0;
        for (int k = 0; k < kn; k++) {
            double ddx = wx - fx[k], ddz = wz - fz[k];
            double q2 = ddx * ddx + ddz * ddz;
            q2Arr[k] = q2;
            if (q2 < dmin2) { dmin2 = q2; imin = k; }
            int b = fineB[k];
            if (q2 < bD2[b]) bD2[b] = q2;
        }
        double dminHard = Math.sqrt(dmin2);
        double lim = dminHard + 2 * E_CUT + SOFT_D + 16.0;
        double limGuard2 = (lim + 1.0) * (lim + 1.0);
        int m = 0;
        for (int b = 0; b < bn; b++) {   // 候选 = d_P < lim 的板块（按块内顺序 → 与查询历史无关）
            double bd2 = bD2[b];
            if (bd2 < limGuard2) {
                double bd = Math.sqrt(bd2);
                bD[b] = bd;
                if (bd < lim && m < MAX_PLATES) {
                    w.pid[m] = B.rPid[b];
                    w.pr[m] = B.rPr[b];
                    bSlot[b] = m;
                    double bl = bd + NORMAL_REACH + 1.0;
                    bLim2[b] = bl * bl;
                    m++;
                } else {
                    bLim2[b] = -1.0;
                }
            } else {
                bLim2[b] = -1.0;
            }
        }
        if (m == 1) {
            return evalSinglePlate(w, seed, x, z, wx, wz, B, B.kOrig[imin], diag, fine);
        }
        double softLim = dminHard + SOFT_D;
        double softLim2 = (softLim + 1e-6) * (softLim + 1e-6);
        double sAll = 0;
        int na = 0;
        // 第二遍：只对距最近细胞 < SOFT_D 或距所属候选板块最小距离 < NORMAL_REACH 的细胞开方
        for (int k = 0; k < kn; k++) {
            double q2 = q2Arr[k];
            int b = fineB[k];
            if (q2 >= bLim2[b] && q2 >= softLim2) continue;
            double d = Math.sqrt(q2);
            if (d < softLim) sAll += softTerm(d - dminHard, SOFT_D);
            if (bSlot[b] >= 0 && q2 < bLim2[b]) {
                w.d[k] = d;
                w.activeK[na++] = k;
                double t = d - bD[b];
                if (t < SOFT_D) bS[b] += softTerm(t, SOFT_D);
            }
        }
        double dmin = softMinFinish(dminHard, sAll, SOFT_D);   // C1：最近细胞交替处坡度不折

        // 3. 细胞并板：板块距离 d_P = min（板内细胞），板界 = {d_P = d_Q}（细胞边拼成的折线）
        for (int b = 0; b < bn; b++) {
            int a = bSlot[b];
            if (a >= 0) w.dP[a] = softMinFinish(bD[b], bS[b], SOFT_D);   // 板块距离软最小（板内细胞交替处 C1）
        }
        // 板块距离梯度（软最小：细胞拐角处连续转向）→ 局部边界法向。
        // 权重在 NORMAL_REACH 内渐隐到 0；窗口覆盖 lim + NORMAL_REACH，细胞进出窗口不跳。
        for (int a = 0; a < m; a++) { w.gx[a] = 0; w.gz[a] = 0; w.gw[a] = 0; }
        for (int i = 0; i < na; i++) {
            int k = w.activeK[i], a = bSlot[fineB[k]];
            double dk = w.d[k], dd = Math.max(0, dk - w.dP[a]);
            if (dd >= NORMAL_REACH) continue;
            double t1 = 1 - dd / NORMAL_REACH;
            double q = t1 * t1 * t1;   // 软最小核 (1−t)³：C1 归零，纯算术（比 exp 快且位精确）
            // 软化单位矢量 (x−s)/√(d²+ε²)：细胞中心处方向无定义，硬归一会在穿过中心时翻转 180°
            //（实测 seed 42 (−9696,−971) 单格 109 格墙）；软化后在中心连续归零
            double inv = q / Math.sqrt(dk * dk + NORMAL_EPS * NORMAL_EPS);
            w.gx[a] += inv * (wx - fx[k]);
            w.gz[a] += inv * (wz - fz[k]);
            w.gw[a] += q;
        }
        for (int a = 0; a < m; a++) {
            if (w.gw[a] > 0) { w.gx[a] /= w.gw[a]; w.gz[a] /= w.gw[a]; }
            w.delta[a] = (w.dP[a] - dmin) * 0.5;
            double[] pr = w.pr[a];
            // 欧拉极刚体旋转：v = ω × (x − pole)
            double rvx = -pr[PR_OMEGA] * (wz - pr[PR_POLE_Z]);
            double rvz = pr[PR_OMEGA] * (wx - pr[PR_POLE_X]);
            double vsat = plateVelSat(rvx, rvz);
            w.vx[a] = rvx * vsat;
            w.vz[a] = rvz * vsat;
            w.crustDone[a] = false;
        }
        if (diag != null && diag.mode == 1) {
            int cands = 0, lastA = 0;
            for (int a = 0; a < m; a++) {
                if (w.delta[a] - CRUST_JITTER <= CRUST_SKIP_EXACT) { cands++; lastA = a; }
            }
            if (cands == 1) {
                diag.vbx = w.vx[lastA];
                diag.vbz = w.vz[lastA];
                return 0.0;
            }
            double cwV = 0, vxV = 0, vzV = 0;
            for (int a = 0; a < m; a++) {
                if (w.delta[a] - CRUST_JITTER > CRUST_SKIP_EXACT) continue;
                double jit = CRUST_JITTER * noise(mix(seed, w.pid[a]), wx, wz, CRUST_JITTER_WL, 2);
                double dj = w.delta[a] + jit;
                if (dj > CRUST_SKIP_EXACT) continue;
                double om = Math.exp(-dj / CRUST_TAU);
                if (om < NEGLIGIBLE) continue;
                vxV += om * w.vx[a];
                vzV += om * w.vz[a];
                cwV += om;
            }
            diag.vbx = vxV / cwV;
            diag.vbz = vzV / cwV;
            return 0.0;
        }
        if (diag != null && diag.mode == 6) {
            diag.e1 = computeE1(w, m);
            return 0.0;
        }
        if (diag != null && diag.mode == 3) {
            double e1Pre = computeE1(w, m);
            if (e1Pre >= 2450.0) {
                diag.kind = -1;
                diag.e1 = e1Pre;
                return 0.0;
            }
        }
        double coastN = PANGAEA_SHAPE * perlinFbm(seed ^ 0x9A27L, wx, wz, PANGAEA_SHAPE_WL, PANGAEA_SHAPE_OCT);

        // 4. 地壳软划分（板界处两侧陆核混合）+ 混合速度（热点链用）；洋壳年龄延迟至 evalRelief 按需计算
        double crust = 0, cw = 0, vbx = 0, vbz = 0, core = 0, gap = 0, sec = 0, microField = 0;
        int cands = 0, lastA = 0;
        for (int a = 0; a < m; a++) {
            w.om[a] = 0;
            if (w.delta[a] - CRUST_JITTER <= CRUST_SKIP_EXACT) { cands++; lastA = a; }
        }
        if (cands == 1) {
            w.om[lastA] = 1.0;
            cw = 1.0;
            crust = candCrust(w, seed, lastA, wx, wz, coastN, true);
            core = w.fRaw[lastA];
            gap = w.gapRaw[lastA];
            sec = w.secRaw[lastA];
            microField = w.microRaw[lastA];
            vbx = w.vx[lastA];
            vbz = w.vz[lastA];
        } else {
            for (int a = 0; a < m; a++) {
                if (w.delta[a] - CRUST_JITTER > CRUST_SKIP_EXACT) continue;   // exp(−(δ+jit)/τ) < 1e-5
                double jit = CRUST_JITTER * noise(mix(seed, w.pid[a]), wx, wz, CRUST_JITTER_WL, 2);
                double dj = w.delta[a] + jit;
                if (dj > CRUST_SKIP_EXACT) continue;
                double om = Math.exp(-dj / CRUST_TAU);
                if (om < NEGLIGIBLE) continue;
                w.om[a] = om;
                crust += om * candCrust(w, seed, a, wx, wz, coastN, true);
                core += om * w.fRaw[a];   // 0121 陆核深度（陆核形状场 1−r/R，中心 ~1、海岸 ~0）——克拉通 = 大陆古老核心
                gap += om * w.gapRaw[a];
                sec += om * w.secRaw[a];
                microField += om * w.microRaw[a];
                vbx += om * w.vx[a];
                vbz += om * w.vz[a];
                cw += om;
            }
            crust /= cw;
            core /= cw;
            gap /= cw;
            sec /= cw;
            microField /= cw;
            vbx /= cw;
            vbz /= cw;
        }
        w.microField = microField;
        // 0121 古缝合带：两陆核瓣接缝（0.6.0 沿走向适度调制宽窄，无缝合带处跳过噪声求值）
        double suture = 0.0, sutureWide = 0.0;
        if (sec > 0.0 && gap < SUTURE_WIDE * SUTURE_W * 1.35) {
            double sutW = SUTURE_W * (0.75 + 0.55 * (0.5 + 0.5 * noise1(seed ^ 0x50711L, wx, wz, 2400.0)));
            suture = bell(gap / sutW) * smoothstep(0.0, 0.15, sec);
            sutureWide = bell(gap / (SUTURE_WIDE * sutW)) * smoothstep(0.0, 0.15, sec);
        }
        if (diag != null) { diag.vbx = vbx; diag.vbz = vbz; diag.suture = suture; }

        // 5. 板块对边界作用（软最小加权，全部连续）
        evalPairs(w, B, seed, wx, wz, coastN, sutureWide, m, diag);
        if (diag != null && (diag.mode == 2 || diag.mode == 4)) {
            diag.crust = clamp01(crust + w.dCrust);
            diag.core = core;
            return 0.0;
        }
        if (diag != null && diag.mode == 6) {
            diag.e1 = computeE1(w, m);
            return 0.0;
        }
        if (diag != null && diag.mode == 3) {
            diag.kind = w.e1 < 3500 ? w.bestKind : -1;
            diag.side = w.bestSide;
            diag.e1 = w.e1;
            diag.crust = clamp01(crust + w.dCrust);
            diag.accrW = w.accrW;
            diag.accrShift = w.accrShift;
            diag.backArcW = w.backArcW;
            diag.platAndes = w.platAndes;
            diag.plateAge = w.bestSlabAge;
            return 0.0;
        }

        // 6. 地壳 → 基面
        return evalRelief(w, seed, x, z, wx, wz, B, B.kOrig[imin], coastN, vbx, vbz, crust, cw, core, suture, sutureWide, m, diag, fine);
    }

    private static double evalSinglePlate(Work w, long seed, double x, double z, double wx, double wz,
            Block B, int imin, Diag diag, boolean fine) {
        w.delta[0] = 0.0;
        double[] pr = w.pr[0];
        double rvx = -pr[PR_OMEGA] * (wz - pr[PR_POLE_Z]);
        double rvz = pr[PR_OMEGA] * (wx - pr[PR_POLE_X]);
        double vsat = plateVelSat(rvx, rvz);
        double vbx = rvx * vsat;
        double vbz = rvz * vsat;
        w.vx[0] = vbx;
        w.vz[0] = vbz;
        w.crustDone[0] = false;
        if (diag != null) {
            if (diag.mode == 1) { diag.vbx = vbx; diag.vbz = vbz; return 0.0; }
            if (diag.mode == 3 || diag.mode == 6) { diag.kind = -1; diag.e1 = Double.MAX_VALUE; diag.platAndes = 0.0; return 0.0; }
        }
        double coastN = PANGAEA_SHAPE * perlinFbm(seed ^ 0x9A27L, wx, wz, PANGAEA_SHAPE_WL, PANGAEA_SHAPE_OCT);
        w.om[0] = 1.0;
        double crust = candCrust(w, seed, 0, wx, wz, coastN, true);
        double core = w.fRaw[0], gap = w.gapRaw[0], sec = w.secRaw[0];
        double suture = 0.0, sutureWide = 0.0;
        if (sec > 0.0 && gap < SUTURE_WIDE * SUTURE_W * 1.35) {
            double sutW = SUTURE_W * (0.75 + 0.55 * (0.5 + 0.5 * noise1(seed ^ 0x50711L, wx, wz, 2400.0)));
            suture = bell(gap / sutW) * smoothstep(0.0, 0.15, sec);
            sutureWide = bell(gap / (SUTURE_WIDE * sutW)) * smoothstep(0.0, 0.15, sec);
        }
        w.microField = w.microRaw[0];
        if (diag != null) {
            diag.vbx = vbx; diag.vbz = vbz; diag.suture = suture;
            if (diag.mode == 4) { diag.crust = crust; diag.core = core; return 0.0; }
            if (diag.mode == 2) { diag.crust = clamp01(crust); return 0.0; }
        }
        w.e1 = Double.MAX_VALUE;
        w.e2 = Double.MAX_VALUE;
        clearPairAccum(w);
        return evalRelief(w, seed, x, z, wx, wz, B, imin, coastN, vbx, vbz, crust, 1.0, core, suture, sutureWide, 1, diag, fine);
    }

    private static void clearPairAccum(Work w) {
        w.mtn = 0; w.plateau = 0; w.trench = 0; w.forearc = 0; w.ridge = 0;
        w.rift = 0; w.shoulder = 0; w.transform = 0; w.dCrust = 0; w.foreland = 0;
        w.accrW = 0; w.accrLift = 0; w.accrShift = 0; w.backArcW = 0; w.transRidgeW = 0;
        w.microM1W = 0; w.microM1Rel = 0; w.microM1SpineW = 0; w.farComp = 0;
        w.thickRidgeKm = 0; w.thickPlatKm = 0; w.platAndes = 0;
        w.riftThinKm = 0; w.backArcThinW = 0; w.openThinFactor = 0; w.trThickKm = 0; w.accrThickKm = 0;
        w.arcThickKm = 0; w.arcRepW = 0; w.arcWedgeDb = 0; w.baStraitThinW = 0; w.baTransHorstKm = 0;
        w.bestSlabAge = 0.5;
        w.mgx = 0; w.mgz = 0; w.fold = 0; w.foldEnv = 0; w.hdW = 0; w.brAcc = 0; w.brW = 0;
        w.axC = 0; w.axS = 0; w.axN = 0;
        w.ridgeAxC = 0; w.ridgeAxS = 0; w.ridgeAxN = 0;
        w.cvPt = Double.NaN; w.bestKind = -1; w.bestSide = 0;
    }

    private static double computeE1(Work w, int m) {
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
        return e1;
    }

    /** 0132 §5 板块对边界作用独立方法：局部标量寄存器累加器 + 辅助方法（零 Arrays.fill、字节码 < 5500 B）。 */
    private static void evalPairs(Work w, Block B, long seed, double wx, double wz, double coastN, double sutureWide, int m, Diag diag) {
        double e1 = computeE1(w, m);
        double tau = PAIR_TAU0 + PAIR_TAU_K * (e1 == Double.MAX_VALUE ? 0 : e1);
        double openJit = Double.NaN;
        w.cvPt = Double.NaN;
        double strikeVar = Double.NaN;
        double sumW = 0;
        double forearc = 0;
        double mtn = 0, plateau = 0, trench = 0, ridge = 0, rift = 0, shoulder = 0, transform = 0, dCrust = 0, foreland = 0;
        double accrW = 0, accrLift = 0, accrShift = 0, backArcW = 0, transRidgeW = 0, microM1W = 0, microM1Rel = 0, farComp = 0;
        double thickRidgeKm = 0, thickPlatKm = 0, platAndes = 0;
        double riftThinKm = 0, backArcThinW = 0, openThinFactor = 0, trThickKm = 0, accrThickKm = 0, microM1SpineW = 0;
        double arcThickKm = 0, arcRepW = 0, arcWedgeDb = 0, baStraitThinW = 0, baTransHorstKm = 0;
        double bestW = 0, bestSide = 0, bestSlabAge = 0.5;
        int bestKind = -1;
        double mgx = 0, mgz = 0;
        double axC = 0, axS = 0, axN = 0, ridgeAxC = 0, ridgeAxS = 0, ridgeAxN = 0;
        double fold = 0, foldEnv = 0;
        double hdW = 0, brAcc = 0, brW = 0;
        double[] fd = w.fd;
        double[] tmp = w.pairAcc;
        double[] dOut = w.proxTmp;
        dOut[4] = Double.NaN; dOut[5] = Double.NaN; dOut[6] = Double.NaN; dOut[7] = Double.NaN;
        int pIdx = 0;
        for (int a = 0; a < m; a++) {
            for (int b = a + 1; b < m; b++) {
                double e = w.pairE[pIdx++];
                if (e >= E_CUT) continue;
                double fade = 1.0 - smoothstep(0.6 * E_CUT, E_CUT, e);
                if (fade <= 0) continue;
                double wt = (e == e1 ? 1.0 : Math.exp(-(e - e1) / tau)) * fade;
                sumW += wt;
                if (wt < NEGLIGIBLE) continue;
                int ia = a, ib = b;
                if (w.pid[ia] > w.pid[ib]) { ia = b; ib = a; }
                double nx = w.gx[ia] - w.gx[ib], nz = w.gz[ia] - w.gz[ib];
                double nl = Math.sqrt(nx * nx + nz * nz + 0.25);
                nx /= nl; nz /= nl;
                double rvx = w.vx[ia] - w.vx[ib], rvz = w.vz[ia] - w.vz[ib];
                if (Double.isNaN(strikeVar)) {
                    strikeVar = CONV_STRIKE_VAR * noise(seed ^ 0x5A1E7L, wx, wz, CONV_STRIKE_WL, 2);
                }
                double conv = rvx * nx + rvz * nz + strikeVar;
                double shear = Math.abs(rvx * nz - rvz * nx);
                double sA = (w.dP[ib] - w.dP[ia]) * 0.5;
                double cA = smoothstep(0.20, 0.75, candCrust(w, seed, ia, wx, wz, coastN, false));
                double cB = smoothstep(0.20, 0.75, candCrust(w, seed, ib, wx, wz, coastN, false));
                double coreA = clamp01(w.fRaw[ia]), coreB = clamp01(w.fRaw[ib]);
                double shearRatio = shear / Math.max(0.18, conv + shear);
                double obl = conv > 0.12 ? smoothstep(0.16, 0.62, shear / Math.max(0.22, conv + shear)) : 0.0;
                double convW = smoothstep(0.05, 0.45, conv);
                double divA = Math.max(0, -conv);
                double divW = smoothstep(0.05, 0.35, divA);
                double open = smoothstep(0.35, 0.85, divA);

                double convPos = Math.max(0.0, conv);
                double collGate = smoothstep(0.05, 0.50, convPos);
                double wColl = collGate * cA * cB;
                double wAndesA = convW * cA * (1 - cB);
                double wAndesB = convW * cB * (1 - cA);
                double wArc = smoothstep(ARC_CONV_LO, ARC_CONV_HI, conv) * (1 - cA) * (1 - cB);
                double wRift = divW * (1 - open) * cA * cB;
                double wOpen = divW * open;
                double wRidge = divW;
                double wTrans = smoothstep(0.3, 0.8, shear) * (1 - convW) * (1 - divW);

                double ageA = 0.5, ageB = 0.5;
                boolean needPairAges = (wAndesA > 0 || wAndesB > 0 || wArc > 0
                    || (conv > 0.14 && obl > 0.05 && Math.abs(sA) < 2360.0 && (cA < 1.0 || cB < 1.0)));
                if (needPairAges) {
                    double sClamp = Math.max(-3600.0, Math.min(3600.0, sA));
                    double tx = wx + sClamp * nx, tz = wz + sClamp * nz;
                    if (cA < 1.0 || wAndesB > 0 || wArc > 0) ageA = oceanAgeNorm(w, B, w.pid[ia], -1, tx, tz, m);
                    if (cB < 1.0 || wAndesA > 0 || wArc > 0) ageB = oceanAgeNorm(w, B, w.pid[ib], -1, tx, tz, m);
                }

                double pm = 0, pmD = 0, pp = 0, ppD = 0, pt = 0, pr = 0, pg = 0, pgs = 0, px = 0, pc = 0, pf = 0;
                double pfold = 0, pfoldEnv = 0, phd = 0, pbr = 0, pbrW = 0, pfa = 0;
                double pAccrW = 0, pAccrLift = 0, pAccrShift = 0, pBackArcW = 0, pTransRidgeW = 0, pMicroM1W = 0, pMicroM1Rel = 0, pFarComp = 0;
                double pThickRidge = 0, pThickPlat = 0, pPlatAndes = 0;
                double pRiftThinKm = 0, pBackArcThinW = 0, pOpenThin = 0, pTrThickKm = 0, pAccrThickKm = 0, pMicroM1SpineW = 0;
                double pArcThickKm = 0, pArcRepW = 0, pArcWedgeDb = 0, pBaStraitThinW = 0, pBaTransHorstKm = 0;
                double foldOrog = smoothstep(0.14, 0.36, convPos);
                double foldDev = 0;
                if (foldOrog > 0) {
                    if (Double.isNaN(w.cvPt)) w.cvPt = noise(seed ^ 0xC8A70L, wx, wz, CRAT_WL, 2);
                    double cover = 0.40 + 0.60 * (1.0 - smoothstep(-0.30, 0.45, w.cvPt));
                    double rate = smoothstep(FOLD_RATE_LO, FOLD_RATE_HI, conv + FOLD_OBL * shear);
                    foldDev = smoothstep(0.18, 0.46, cover * lerp(0.68, 1.0, rate));
                }
                double strength = -1, collUnderA = 0, arcUnderA = -1.0;
                double collUsedA = 0.0, collUsedB = 0.0;
                if (wColl > 0 || collGate * Math.max(cA, cB) > 0) {
                    collUnderA = smoothstep(-0.25, 0.25, pairPush(w.pr[ia], w.pr[ib]));
                    evalPairCollision(w, seed, ia, ib, wx, wz, nx, nz, sA, cA, cB, coreA, coreB,
                        conv, convPos, collGate, obl, shear, shearRatio, collUnderA, coastN,
                        foldOrog, foldDev, fd, tmp);
                    pm += tmp[0]; pmD += tmp[1]; pp += tmp[2]; ppD += tmp[3];
                    pf += tmp[5]; pfold += tmp[6]; pfoldEnv += tmp[7];
                    collUsedA = tmp[8]; collUsedB = tmp[9];
                    pThickRidge += tmp[10]; pThickPlat += tmp[11];
                }
                dOut[0] = 0; dOut[1] = 0; dOut[2] = 0; dOut[3] = 0;
                if (conv > 0.14 && obl > 0.05 && Math.abs(sA) < 2360.0 && (cA < 1.0 || cB < 1.0)
                        && (wArc > 0 || wAndesA > 0 || wAndesB > 0 || (1.0 - cA) * (1.0 - cB) > 0.0)) {
                    if (arcUnderA < 0) arcUnderA = smoothstep(-0.14, 0.14, (ageA - ageB) + 0.35 * pairPush(w.pr[ia], w.pr[ib]));
                    evalPairDoubleArc(w, B, seed, ia, ib, wx, wz, nx, nz, sA, cA, cB, conv, obl, arcUnderA, wArc, wAndesA, wAndesB, coastN, dOut, tmp);
                    pc += tmp[0]; pt += tmp[1]; pfa += tmp[2];
                    pAccrW = tmp[3]; pAccrLift = tmp[4];
                    pAccrThickKm = tmp[3] * 18.0 + tmp[4] / AIRY_B_PER_KM;
                }
                if (wAndesA > 0 || wAndesB > 0) {
                    if (strength < 0) strength = lerp(STRENGTH_MIN, 1.0, smoothstep(0.15, 0.9, conv));
                    evalPairAndes(w, seed, wx, wz, nx, nz, sutureWide, sA, cA, cB, coreA, coreB, ageA, ageB, conv, convW, obl,
                        collUsedA, collUsedB, wAndesA, wAndesB, foldDev, foldOrog, strength, dOut, fd, tmp);
                    pm += tmp[0]; pmD += tmp[1]; pp += tmp[2]; ppD += tmp[3];
                    pt += tmp[4]; pfa += tmp[5]; pc += tmp[6];
                    pfold += tmp[7]; pfoldEnv += tmp[8]; px += tmp[9];
                    pBackArcW = tmp[10]; pAccrShift = Math.max(pAccrShift, tmp[11]);
                    pThickRidge += tmp[12]; pThickPlat += tmp[13]; pPlatAndes += tmp[14];
                    pBackArcThinW = tmp[10];
                    pBaStraitThinW = tmp[15]; pBaTransHorstKm = tmp[16];
                }
                double arcEGate = wArc > 0 ? 1.0 - smoothstep(1900.0, 2500.0, e) : 0.0;
                if (wArc > 0 && arcEGate > 0.0) {
                    if (strength < 0) strength = lerp(STRENGTH_MIN, 1.0, smoothstep(0.15, 0.9, conv));
                    if (arcUnderA < 0) arcUnderA = smoothstep(-0.14, 0.14, (ageA - ageB) + 0.35 * pairPush(w.pr[ia], w.pr[ib]));
                    double downAge = lerp(ageB, ageA, arcUnderA);
                    double diapirN = 0.65 * noise(seed ^ 0xA8C51L, wx, wz, 1500.0, 2)
                        + 0.35 * noise(seed ^ 0xA8C52L, wx, wz, 820.0, 2);
                    double segCore = smoothstep(-0.20, 0.26, diapirN);
                    double ageS = smoothstep(0.15, 0.85, downAge);
                    double tArcBase = lerp(26.0, 28.5, ageS) * (0.90 + 0.10 * strength);
                    double tArcSeg = segCore * lerp(11.5, 14.0, 0.5 * strength + 0.5 * ageS);
                    double wArcEff = wArc * arcEGate;
                    for (int side = 0; side < 2; side++) {
                        double sw = side == 0 ? 1 - arcUnderA : arcUnderA;
                        if (sw <= 0) continue;
                        double s = side == 0 ? sA : -sA;
                        double aShift = side == 0 ? dOut[0] : dOut[1];
                        double arcBand0 = bell((s - ARC_CENTER) / ARC_W);
                        double arcBand1 = bell((s - 1420.0) / 430.0);
                        double arcBand = lerp(arcBand0, arcBand1, aShift);
                        double arcBandD = lerp(bell3D((s - ARC_CENTER) / ARC_W) / ARC_W,
                            bell3D((s - 1420.0) / 430.0) / 430.0, aShift);
                        double rep = wArcEff * sw * arcBand;
                        pArcRepW += rep;
                        pArcThickKm += rep * (tArcBase + tArcSeg);
                        pArcWedgeDb += rep * (0.55 + 0.30 * segCore) * (0.72 + 0.28 * strength);
                        double hiRel = wArcEff * sw * (12.0 + 26.0 * segCore) * strength * arcBand;
                        pm += hiRel;
                        pmD += (side == 0 ? 1 : -1) * wArcEff * sw * (12.0 + 26.0 * segCore) * strength * arcBandD;
                        pt += wArcEff * sw * TRENCH_D * bell((s + TRENCH_CENTER) / TRENCH_W);
                        pAccrShift = Math.max(pAccrShift, wArcEff * sw * aShift);
                    }
                }
                if (wRidge > 0) {
                    double fastRate = smoothstep(0.35, 1.05, divA);
                    double flankW = lerp(2400.0, 3600.0, fastRate);
                    double crestW = lerp(620.0, 880.0, fastRate);
                    double axialD = lerp(12.5, 1.5, fastRate);
                    double axialW = lerp(145.0, 105.0, fastRate);
                    double crest = 0.45 * bell(e / crestW) + 0.55 * (1.0 - smoothstep(0.0, flankW, e));
                    pr += wRidge * RIDGE_H * crest;
                    px -= wRidge * axialD * bell(e / axialW);
                }
                if (wOpen > 0 && Double.isNaN(openJit)) openJit = perlinFbm(seed ^ 0x0BE41L, wx, wz, OPEN_JITTER_WL, 3);
                if (wOpen > 0 || (shear > 0.30 && (1.0 - cA) * (1.0 - cB) > 0.0) || (conv > 0.28 && e > 1450.0 && e < 3950.0)) {
                    evalPairOceanMisc(seed, wx, wz, sA, e, cA, cB, conv, shear, divW, open, wOpen, openJit, pf, tmp);
                    pc += tmp[0]; px += tmp[1];
                    pTransRidgeW = tmp[2]; pMicroM1W = tmp[3]; pFarComp = tmp[4]; pMicroM1Rel = tmp[5];
                    pOpenThin = tmp[6]; pTrThickKm = tmp[7];
                    pMicroM1SpineW += tmp[8];
                }
                if (wRift > 0) {
                    evalPairRift(w, seed, wx, wz, sA, e, coreA, coreB, wRift, tmp);
                    pRiftThinKm = tmp[0]; pgs = tmp[1]; pbr = tmp[2]; pbrW = tmp[3];
                    pg = -pRiftThinKm * AIRY_B_PER_KM;
                }
                if (wTrans > 0) {
                    px -= wTrans * TRANSFORM_D * bell(e / TRANSFORM_W);
                }
                double tp = (conv > 0.16 && shear > 0.30 && shearRatio > 0.56)
                    ? smoothstep(0.16, 0.45, conv) * smoothstep(0.30, 0.72, shear)
                        * smoothstep(0.56, 0.78, shearRatio)
                    : 0.0;
                if (tp > 0) {
                    double pmPrev = pm;
                    evalPairHengduan(w, seed, wx, wz, sA, cA, cB, conv, shear, tp, pm, pmD, tmp);
                    pm = tmp[0]; pmD = tmp[1]; phd = tmp[2];
                    pThickRidge += Math.max(0.0, pm - pmPrev) / AIRY_B_PER_KM;
                }
                double g = fade;
                mtn += wt * g * pm;
                if (pm > 0) {
                    double qn = wt * g * pm;
                    double nn = nx * nx + nz * nz + 1e-12;
                    axC += qn * (nx * nx - nz * nz) / nn;
                    axS += qn * (2 * nx * nz) / nn;
                    axN += qn;
                }
                if (wRidge > 0 && pr > 0) {
                    double rq = wt * g * wRidge * pr;
                    double nn = nx * nx + nz * nz + 1e-12;
                    double tx = -nz, tz = nx;
                    ridgeAxC += rq * (tx * tx - tz * tz) / nn;
                    ridgeAxS += rq * (2.0 * tx * tz) / nn;
                    ridgeAxN += rq;
                }
                double dTot = pmD + ppD;
                if (dTot != 0) {
                    mgx += wt * g * dTot * 0.5 * (w.gx[ib] - w.gx[ia]);
                    mgz += wt * g * dTot * 0.5 * (w.gz[ib] - w.gz[ia]);
                }
                fold += wt * g * pfold;
                foldEnv += wt * g * pfoldEnv;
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
                accrW += wt * g * pAccrW;
                accrLift += wt * g * pAccrLift;
                accrShift += wt * g * pAccrShift;
                backArcW += wt * g * pBackArcW;
                transRidgeW += wt * g * pTransRidgeW;
                riftThinKm += wt * g * pRiftThinKm;
                backArcThinW += wt * g * pBackArcThinW;
                openThinFactor += wt * g * pOpenThin;
                trThickKm += wt * g * pTrThickKm;
                accrThickKm += wt * g * pAccrThickKm;
                microM1W += wt * g * pMicroM1W;
                farComp += wt * g * pFarComp;
                microM1Rel += wt * g * pMicroM1Rel;
                thickRidgeKm += wt * g * pThickRidge;
                thickPlatKm += wt * g * pThickPlat;
                platAndes += wt * g * pPlatAndes;
                microM1SpineW += wt * g * pMicroM1SpineW;
                arcThickKm += wt * g * pArcThickKm;
                arcRepW += wt * g * pArcRepW;
                arcWedgeDb += wt * g * pArcWedgeDb;
                baStraitThinW += wt * g * pBaStraitThinW;
                baTransHorstKm += wt * g * pBaTransHorstKm;

                if (diag != null && wt > bestW) {
                    bestW = wt;
                    diag.conv = conv;
                    double best = 0.15;
                    bestKind = -1;
                    double pcThin = Math.min(0.0, pc);
                    double cDivMean = 0.5 * (Math.max(0.0, cA + pcThin) + Math.max(0.0, cB + pcThin));
                    double wRidgeEff = wRidge * (1.0 - smoothstep(0.28, 0.58, cDivMean));
                    double wRiftEff = Math.max(wRift, wRidge * smoothstep(0.28, 0.58, cDivMean));
                    double[] ks = {wColl, wAndesA + wAndesB, wRidgeEff, wTrans, 0, wRiftEff, 0, wArc * arcEGate};
                    for (int k = 0; k < ks.length; k++) {
                        if (ks[k] > best) { best = ks[k]; bestKind = k; }
                    }
                    bestSide = bestKind == KIND_COLLISION ? (collUnderA < 0.5 ? sA : -sA)
                        : bestKind == KIND_SUBDUCTION ? (wAndesA >= wAndesB ? sA : -sA)
                        : bestKind == KIND_ARC ? (arcUnderA < 0.5 ? sA : -sA) : sA;
                    bestSlabAge = bestKind == KIND_SUBDUCTION ? (wAndesA >= wAndesB ? ageB : ageA)
                        : bestKind == KIND_ARC ? (arcUnderA < 0.5 ? ageB : ageA) : 0.5;
                }
            }
        }
        double denom = Math.max(sumW, Double.MIN_NORMAL);
        mtn /= denom; plateau /= denom; trench /= denom; forearc /= denom; ridge /= denom;
        rift /= denom; shoulder /= denom; transform /= denom; dCrust /= denom; foreland /= denom;
        accrW /= denom; accrLift /= denom; accrShift /= denom; backArcW /= denom; transRidgeW /= denom;
        microM1W /= denom; microM1Rel /= denom; farComp /= denom;
        thickRidgeKm /= denom; thickPlatKm /= denom; platAndes /= denom;
        riftThinKm /= denom; backArcThinW /= denom; openThinFactor /= denom; trThickKm /= denom; accrThickKm /= denom; microM1SpineW /= denom;
        arcThickKm /= denom; arcRepW /= denom; arcWedgeDb /= denom; baStraitThinW /= denom; baTransHorstKm /= denom;
        mgx /= denom; mgz /= denom; fold /= denom; foldEnv /= denom;
        hdW /= denom; brAcc /= denom; brW /= denom;
        w.mtn = mtn; w.plateau = plateau; w.trench = trench; w.forearc = forearc; w.ridge = ridge;
        w.rift = rift; w.shoulder = shoulder; w.transform = transform; w.dCrust = dCrust; w.foreland = foreland;
        w.accrW = accrW; w.accrLift = accrLift; w.accrShift = accrShift; w.backArcW = backArcW; w.transRidgeW = transRidgeW;
        w.microM1W = microM1W; w.microM1Rel = microM1Rel; w.farComp = farComp;
        w.thickRidgeKm = thickRidgeKm; w.thickPlatKm = thickPlatKm; w.platAndes = platAndes;
        w.riftThinKm = riftThinKm; w.backArcThinW = backArcThinW; w.openThinFactor = openThinFactor;
        w.trThickKm = trThickKm; w.accrThickKm = accrThickKm;
        w.microM1SpineW = microM1SpineW;
        w.arcThickKm = arcThickKm; w.arcRepW = arcRepW; w.arcWedgeDb = arcWedgeDb;
        w.baStraitThinW = baStraitThinW; w.baTransHorstKm = baTransHorstKm;
        w.mgx = mgx; w.mgz = mgz; w.fold = fold; w.foldEnv = foldEnv; w.hdW = hdW; w.brAcc = brAcc; w.brW = brW;
        w.axC = axC; w.axS = axS; w.axN = axN;
        w.ridgeAxC = ridgeAxC; w.ridgeAxS = ridgeAxS; w.ridgeAxN = ridgeAxN;
        w.bestKind = bestKind; w.bestSide = bestSide; w.bestSlabAge = bestSlabAge;
    }

    /** 0.6.0/0.7.0 陆内裂谷物理拉张减薄与盆岭拉张省（从 evalPairs 拆出；out[0] 为物理减薄 km，肩部改走热浮力）。 */
    private static void evalPairRift(
            Work w, long seed, double wx, double wz, double sA, double e,
            double coreA, double coreB, double wRift, double[] out4) {
        double pRiftThinKm = wRift * RIFT_THIN_KM * bell(e / RIFT_W);
        double pgs = wRift * RIFT_SHOULDER_H * bell((e - RIFT_SHOULDER_C) / RIFT_SHOULDER_W);
        double pbr = 0.0, pbrW = 0.0;
        if (e > 250.0 && e < BR_HALF) {
            if (Double.isNaN(w.cvPt)) w.cvPt = noise(seed ^ 0xC8A70L, wx, wz, CRAT_WL, 2);
            double wlN = w.proxTmp[7];
            if (Double.isNaN(wlN)) {
                wlN = perlinFbm(seed ^ 0x4B29L, wx, wz, 2600.0, 2);
                w.proxTmp[7] = wlN;
            }
            double coreMean = 0.5 * (coreA + coreB);
            double warmLith = 0.525 + 0.24 * wlN + 0.10 * w.cvPt;
            double weakLith = (1.0 - 0.68 * smoothstep(0.16, 0.54, coreMean)) * smoothstep(0.24, 0.78, warmLith);
            double bd = smoothstep(0.30, 0.64, weakLith);
            double band = bd * (1 - smoothstep(BR_HALF - 800, BR_HALF, e)) * smoothstep(250, 700, e);
            if (band > 0) {
                double brPh = w.proxTmp[4], brSeg;
                if (Double.isNaN(brPh)) {
                    brPh = 1 + BR_PHASE_VAR * noise(seed ^ 0x4B21L, wx, wz, BR_PHASE_WL, 2);
                    brSeg = smoothstep(-0.15, 0.35, noise(seed ^ 0x4B22L, wx, wz, BR_SEG_WL, 2));
                    w.proxTmp[4] = brPh;
                    w.proxTmp[5] = brSeg;
                } else {
                    brSeg = w.proxTmp[5];
                }
                double u = sA / BR_WL + brPh;
                double[] sc2 = w.sc;
                sinCosP(2 * Math.PI * u, sc2);
                double u2 = u + BR_SKEW * sc2[0];
                double r = 0.5 + 0.5 * cosP(2 * Math.PI * u2);
                pbr = wRift * band * r * r * brSeg;
                pbrW = wRift * band;
            }
        }
        out4[0] = pRiftThinKm; out4[1] = pgs; out4[2] = pbr; out4[3] = pbrW;
    }

    /** 0.6.0 压扭平行山系 / 横断山系（原样从 evalPairs 拆出以缩减字节码并保持 0.5.0 公式逐位不变）。 */
    private static void evalPairHengduan(
            Work w, long seed, double wx, double wz, double sA, double cA, double cB,
            double conv, double shear, double tp, double pm, double pmD, double[] out3) {
        double hdPh = w.proxTmp[6];
        if (Double.isNaN(hdPh)) {
            hdPh = HD_PHASE_VAR * noise(seed ^ 0x4D12L, wx, wz, HD_PHASE_WL, 2);
            w.proxTmp[6] = hdPh;
        }
        double hh = lerp(HD_H_MIN, HD_H_MAX, smoothstep(0.70, 1.45, conv + shear))
            * lerp(0.8, 1.0, smoothstep(0.4, 1.2, shear));
        double phd = 0.0;
        for (int side = 0; side < 2; side++) {
            double ww = tp * (2 - tp) * (side == 0 ? cA : cB);
            if (ww <= 0) continue;
            double s = side == 0 ? sA : -sA;
            double band = smoothstep(HD_IN, HD_IN + 400, s) * (1 - smoothstep(HD_OUT - 700, HD_OUT, s));
            if (band <= 0) continue;
            double phi = s / HD_WL + hdPh;
            double c1 = cosP(2 * Math.PI * phi);
            double q = 0.5 * (1 - c1);
            double r = 1 - q * q;
            long kRange = (long) Math.floor(phi + 0.5);
            double segA = HD_SEG_MIN + (1 - HD_SEG_MIN)
                * smoothstep(-0.35, 0.35, noise(mix(seed ^ 0x4D13L, kRange * 0x9E37L), wx, wz, HD_SEG_WL, 2));
            double hdAdd = ww * hh * band * (HD_BASE + (1 - HD_BASE) * r * segA);
            double hdDamp = 1.0 - 0.36 * Math.min(1.0, ww * band) * smoothstep(95.0, 240.0, pm);
            pm = pm * hdDamp + hdAdd;
            pmD = pmD * hdDamp + (side == 0 ? 1 : -1) * ww * hh * 0.7
                * (smootherD(HD_IN, HD_IN + 400, s) * (1 - smoothstep(HD_OUT - 700, HD_OUT, s))
                   - smoothstep(HD_IN, HD_IN + 400, s) * smootherD(HD_OUT - 700, HD_OUT, s));
            phd += ww * band;
        }
        out3[0] = pm; out3[1] = pmD; out3[2] = phd;
    }

    /** 0.6.0 双弧增生楔与四段离岸剖面（从 evalPairs 拆出，零额外堆清理）。 */
    private static void evalPairDoubleArc(
            Work w, Block B, long seed, int ia, int ib, double wx, double wz, double nx, double nz,
            double sA, double cA, double cB, double conv, double obl, double arcUnderA, double wArc,
            double wAndesA, double wAndesB, double coastN, double[] accrOut, double[] out5) {
        double pcD = 0.0, ptD = 0.0, pfaD = 0.0, accrW = 0.0, accrLift = 0.0;
        for (int side = 0; side < 2; side++) {
            double cOver = side == 0 ? cA : cB, cDown = side == 0 ? cB : cA;
            if (cDown >= 1.0) continue;
            double offShore = 1.0 - smoothstep(0.12, 0.44, cOver);
            double shiftOffShore = 1.0 - smoothstep(0.08, 0.56, cOver);
            double swOver = lerp(side == 0 ? (1.0 - arcUnderA) : arcUnderA, 1.0, cOver);
            if (swOver <= 0.0) continue;
            double s = side == 0 ? sA : -sA;
            if (s <= -550.0 || s >= 2360.0) continue;
            double wwAndesSide = side == 0 ? wAndesA : wAndesB;
            if (offShore <= 0.0 && wArc <= 0.0 && (wwAndesSide <= 0.0 || shiftOffShore <= 0.0)) continue;
            if (s >= 1260.0 && wArc <= 0.0 && (wwAndesSide <= 0.0 || shiftOffShore <= 0.0)) continue;
            int over = side == 0 ? ia : ib, down = side == 0 ? ib : ia;
            double marginProx = cOver;
            double marginSed = 0.78 * marginProx * obl;
            double oblScale = 0.35 + 0.65 * obl;
            double sProx = marginSed < 0.56
                ? evalStrikeContProx(w, B, seed, over, down, wx, wz, nx, nz, side, coastN, 0.56 / oblScale)
                : 0.0;
            double sedSource = Math.max(sProx * oblScale, marginSed);
            double aDrv = smoothstep(0.04, 0.56, sedSource) * smoothstep(0.14, 0.44, conv) * smoothstep(0.05, 0.18, obl);
            double sFade = smoothstep(-550.0, -350.0, s) * (1.0 - smoothstep(1850.0, 2350.0, s));
            accrOut[side] = aDrv * sFade;
            accrOut[2 + side] = aDrv * shiftOffShore * sFade;
            double wDouble = aDrv * (1.0 - cDown) * swOver * offShore;
            if (wDouble <= 0.0) continue;
            double tExtra = Math.max(0.0, wDouble - wArc * swOver);
            if (tExtra > 0 && s < 70.0 && s > -550.0) {
                ptD += tExtra * TRENCH_D * bell((s + TRENCH_CENTER) / TRENCH_W);
            }
            if (s > 120.0 && s < 1260.0) {
                double accrBand = bell((s - 440.0) / 240.0);
                if (accrBand > 0) {
                    double plunge = smoothstep(0.06, 0.72, aDrv);
                    double aPhi = (s - 440.0) / 145.0 + 0.55 * noise(seed ^ 0xACC1L, wx, wz, 2200.0, 2);
                    double aWave = 0.5 + 0.5 * cosP(2.0 * Math.PI * aPhi);
                    double aRidge = aWave * aWave;
                    long aCol = (long) Math.floor(aPhi + 0.5);
                    double aSeg = 0.14 + 0.86 * smoothstep(-0.18, 0.42,
                        noise(mix(seed ^ 0xACC2L, aCol * 0x9E37L), wx, wz, 1400.0, 2));
                    pcD += wDouble * accrBand * lerp(0.48, 0.72, plunge);
                    accrLift += wDouble * accrBand * (lerp(12.0, 20.0, plunge) + lerp(48.0, 80.0, plunge) * aRidge * aSeg);
                    accrW += wDouble * accrBand;
                }
                double faBand = bell((s - 940.0) / 260.0);
                if (faBand > 0) {
                    pfaD += wDouble * 36.0 * faBand;
                    pcD -= wDouble * 0.12 * bell((s - 940.0) / 220.0);
                }
            }
        }
        out5[0] = pcD; out5[1] = ptD; out5[2] = pfaD; out5[3] = accrW; out5[4] = accrLift;
    }

    /** 0.6.0 临界楔-重力垮塌碰撞造山带（饱和缩短 + 动态尺度 + 同速双侧单一主峰 + 山麓前陆褶皱带）。 */
    private static void evalPairCollision(
            Work w, long seed, int ia, int ib, double wx, double wz, double nx, double nz,
            double sA, double cA, double cB, double coreA, double coreB,
            double conv, double convPos, double collGate, double obl, double shear, double shearRatio,
            double collUnderA, double coastN, double foldOrog, double foldDev, double[] fd, double[] out12) {
        double pm = 0, pmD = 0, pp = 0, ppD = 0, pc = 0, pf = 0, pfold = 0, pfoldEnv = 0;
        double collUsedA = 0.0, collUsedB = 0.0, pThickRidge = 0.0, pThickPlat = 0.0;
        double collSat = Math.sqrt(convPos / (convPos + 0.22));
        double headOn = 1.0 - 0.65 * smoothstep(0.42, 0.72, shearRatio);
        double oblMod = 1.0 - 0.26 * obl;
        double coreMean = 0.5 * (coreA + coreB);
        double asym = (2.0 * collUnderA - 1.0) * (2.0 * collUnderA - 1.0);
        double megaDrv = smoothstep(0.08, 0.65, collGate * collSat * (0.35 + 0.65 * Math.max(coreA, coreB)) * (0.45 + 0.55 * headOn));
        double wScale = lerp(0.38, 0.96, megaDrv);
        double cCenter = COLL_CENTER * wScale * (0.20 + 0.80 * asym);
        double thickPeakKm = collSat * lerp(24.0, 41.0, smoothstep(0.05, 0.55, coreMean) * oblMod)
            * (0.72 + 0.28 * headOn) * (1.0 + 0.18 * smoothstep(MAJOR_CONV_LO, MAJOR_CONV_HI, convPos));
        double hc = thickPeakKm * AIRY_B_PER_KM;
        double fCollIn = 0.42 * COLL_W_OUT * wScale;
        double fCollOut = fCollIn + lerp(950.0, 1850.0, wScale);
        double pScale = lerp(0.70, 1.0, megaDrv);
        double pStart = PLATEAU_START * pScale, pIn = PLATEAU_IN * pScale;
        double pFadeLo = PLATEAU_FADE_LO * pScale, pFadeHi = PLATEAU_FADE_HI * pScale;
        double platFac = collSat * lerp(10.5, 16.5, smoothstep(0.15, 0.70, coreMean) * oblMod) * (0.65 + 0.35 * headOn);
        for (int side = 0; side < 2; side++) {
            double sw = side == 0 ? 1.0 - collUnderA : collUnderA;
            if (sw <= 0.0) continue;
            double s = side == 0 ? sA : -sA;
            double coreOver = side == 0 ? coreA : coreB;
            double platColl = 1.0 - (1.0 - smoothstep(0.45, 0.84, conv))
                * (1.0 - 0.92 * smoothstep(0.18, 0.48, conv) * smoothstep(0.05, 0.36, coreOver) * headOn);
            double fOpp300 = Double.NaN;
            if (foldDev > 0.0 && foldOrog > 0.0 && -s > fCollIn && -s < fCollOut) {
                double t = -s;
                double band = smoothstep(fCollIn, fCollIn + 200.0, t)
                    * (1.0 - smoothstep(fCollOut - 260.0, fCollOut, t))
                    * (1.0 - FOLD_TAPER * smoothstep(fCollIn, fCollOut, t))
                    * foldOrog;
                double cDown = side == 0 ? cB : cA;
                double foldShare = sw * asym + 0.78 * (1.0 - asym);
                if (band > 0.0 && foldShare * cDown > 0.0) {
                    int over = side == 0 ? ia : ib;
                    double maxD = 0.0026 * (t + 300.0), fH = w.fRaw[over];
                    double fTop = coastN > 0 ? fH + coastN : fH, fBot = coastN < 0 ? fH + coastN : fH;
                    double cOver;
                    if (fTop + maxD <= -0.07) cOver = 0.0;
                    else if (fBot - maxD >= 0.06) cOver = 1.0;
                    else {
                        double sg = side == 0 ? -1 : 1;
                        double bx = wx + sg * nx * (t + 300), bz = wz + sg * nz * (t + 300);
                        fOpp300 = pangaea(w, seed, bx - DRIFT * w.vx[over], bz - DRIFT * w.vz[over], 0.0, false) - PANGAEA_THRESHOLD;
                        cOver = smoothstep(0.20, 0.75, smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, fOpp300 + coastN));
                    }
                    double wf = foldShare * cDown * cOver;
                    if (wf > 0.0) {
                        pfold += wf * foldDev * band * foldWave(seed, wx, wz, t, fd, w.sc);
                        pfoldEnv += wf * foldDev * band;
                    }
                }
            }
            if (s > pStart && s < pFadeHi && platColl > 0.0 && collGate * sw * (side == 0 ? cA : cB) > 0.0) {
                double cOverHere = side == 0 ? cA : cB;
                double cDownBack;
                if (!Double.isNaN(fOpp300)) {
                    cDownBack = smoothstep(0.20, 0.75, smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, fOpp300 + coastN));
                } else {
                    int down = side == 0 ? ib : ia;
                    double maxD = 0.0026 * (s + 300.0), fH = w.fRaw[down];
                    double fTop = coastN > 0 ? fH + coastN : fH, fBot = coastN < 0 ? fH + coastN : fH;
                    if (fTop + maxD <= -0.07) cDownBack = 0.0;
                    else if (fBot - maxD >= 0.06) cDownBack = 1.0;
                    else {
                        double sg = side == 0 ? 1 : -1;
                        double bx = wx + sg * nx * (s + 300), bz = wz + sg * nz * (s + 300);
                        fOpp300 = pangaea(w, seed, bx - DRIFT * w.vx[down], bz - DRIFT * w.vz[down], 0.0, false) - PANGAEA_THRESHOLD;
                        cDownBack = smoothstep(0.20, 0.75, smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, fOpp300 + coastN));
                    }
                }
                double wPl = collGate * sw * cOverHere * cDownBack;
                if (wPl > 0.0) {
                    double platProf = smoothstep(pStart, pIn, s) * (1.0 - smoothstep(pFadeLo, pFadeHi, s));
                    double platThickKm = platColl * platFac;
                    double ph = platThickKm * AIRY_B_PER_KM;
                    pp += wPl * ph * platProf;
                    ppD += (side == 0 ? 1 : -1) * wPl * ph
                        * (smootherD(pStart, pIn, s) * (1.0 - smoothstep(pFadeLo, pFadeHi, s))
                           - smoothstep(pStart, pIn, s) * smootherD(pFadeLo, pFadeHi, s));
                    pThickPlat += wPl * platThickKm * platProf;
                }
            }
            if (s <= -3900.0 || s >= 4000.0) continue;
            double ww = collWeight(w, seed, ia, ib, cA, cB, wx, wz, nx, nz, side, s, collGate, sw, fOpp300);
            if (ww <= 0.0) continue;
            if ((side == 0) == (s >= 0.0)) collUsedA += ww; else collUsedB += ww;
            double prof = collOrogenProfileScaled(s, cCenter, wScale);
            pm += ww * hc * prof;
            pmD += (side == 0 ? 1 : -1) * ww * hc * collOrogenProfileDScaled(s, cCenter, wScale);
            pf += ww * FORELAND_D * bell((-s - 2100.0 * wScale) / (950.0 * wScale));
            pc += ww * COLL_THICKEN * bell(Math.abs(s - cCenter) / (COLL_THICKEN_W * wScale));
            pThickRidge += ww * thickPeakKm * prof;
        }
        out12[0] = pm; out12[1] = pmD; out12[2] = pp; out12[3] = ppD;
        out12[4] = pc; out12[5] = pf; out12[6] = pfold; out12[7] = pfoldEnv;
        out12[8] = collUsedA; out12[9] = collUsedB; out12[10] = pThickRidge; out12[11] = pThickPlat;
    }

    /** 0.6.0 活动陆缘与 Uyeda-Kanamori 弧后边缘海（Airy 地壳增厚 + 平板俯冲带标记 + 平滑斜坡过渡）。 */
    private static void evalPairAndes(
            Work w, long seed, double wx, double wz, double nx, double nz, double sutureWide, double sA, double cA, double cB, double coreA, double coreB,
            double ageA, double ageB, double conv, double convW, double obl, double collUsedA, double collUsedB,
            double wAndesA, double wAndesB, double foldDev, double orogeny, double strength,
            double[] accrOut, double[] fd, double[] out17) {
        double pm = 0, pmD = 0, pp = 0, ppD = 0, pt = 0, pfa = 0, pc = 0, pfold = 0, pfoldEnv = 0, pr = 0;
        double pBackArcW = 0, pAccrShift = 0, pThickRidge = 0, pThickPlat = 0, pPlatAndes = 0;
        double pBaStraitThinW = 0, pBaTransHorstKm = 0;
        double convPos = Math.max(0.0, conv);
        double convSat = Math.sqrt(convPos / (convPos + 0.14));
        for (int side = 0; side < 2; side++) {
            double wwRaw = side == 0 ? wAndesA : wAndesB;
            double ww = Math.max(0.0, Math.min(wwRaw, convW * (side == 0 ? cA : cB) - (side == 0 ? collUsedA : collUsedB)));
            if (ww <= 0) continue;
            double s = side == 0 ? sA : -sA;
            double slabAge = side == 0 ? ageB : ageA;
            double coreOver = side == 0 ? coreA : coreB;
            double youngSlab = 1.0 - smoothstep(0.26, 0.74, slabAge);
            double platAndes = smoothstep(0.24, 0.62, conv) * (0.28 + 0.72 * youngSlab)
                * (1.0 - 0.42 * obl) * smoothstep(0.03, 0.28, coreOver);
            double retreatGate = 1.0 - 0.72 * smoothstep(0.65, 0.95, conv);
            double rollbackDrive = smoothstep(0.24, 0.68, slabAge) * retreatGate;
            double pullApartDrive = smoothstep(0.22, 0.62, obl) * retreatGate * (0.45 + 0.55 * slabAge);
            double baDrive = Math.max(rollbackDrive, 0.95 * pullApartDrive) * (1.0 - 0.65 * platAndes);
            double coreGate = 1.0 - smoothstep(0.32, 0.64, coreOver);
            double baStr = smoothstep(0.08, 0.42, ww * baDrive * coreGate);
            double offSh = accrOut[2 + side];
            double baStart = lerp(1100.0, 1380.0, offSh);
            double baOpen = 0.0;
            double ptExtra = 0.0;
            if (baStr > 1e-4 && s > baStart && s < 3700.0) {
                double baBand = smoothstep(baStart, baStart + 900.0, s) * (1.0 - smoothstep(2900.0, 3700.0, s));
                baOpen = baStr * baBand;
                if (baOpen > 0) {
                    pc -= baOpen * 0.80;
                    ptExtra += smoothstep(0.38, 0.85, baOpen) * 16.0 * bell((s - 2350.0) / 360.0);
                    pBackArcW += baOpen;
                }
            }
            if (baOpen > 0.05 && baOpen < 0.95) {
                double baTrans = 4.0 * baOpen * (1.0 - baOpen);
                double hWave1 = cosP(2.0 * Math.PI * (s / 720.0 + 0.45 * noise(seed ^ 0xAE6E1L, wx, wz, 1400.0, 2)));
                double hWave2 = Math.max(-1.0, Math.min(1.0, 1.55 * noise(seed ^ 0xAE6E2L, wx, wz, 950.0, 2)));
                pBaTransHorstKm += baTrans * (0.55 * hWave1 + 0.45 * hWave2);
            }
            pr += ptExtra;
            double baDamp = 1.0 - 0.96 * baOpen;
            double thickAndesKm = lerp(20.5, 31.5,
                0.65 * youngSlab + 0.35 * smoothstep(0.05, 0.45, coreOver)) * (0.48 + 0.52 * convSat);
            double ha = thickAndesKm * AIRY_B_PER_KM;
            double sShiftInland = s - 280.0 * offSh * (1.0 - baStr);
            double orogProf = andesOrogenProfile(sShiftInland);
            double orogProfD = andesOrogenProfileD(sShiftInland);
            if (baStr > 1e-4) {
                double arcCtr = lerp(740.0, 1120.0, offSh);
                double straitDamp = 1.0;
                if (baStr > 0.15 && s > 250.0 && s < baStart + 450.0) {
                    double stN = noise(seed ^ 0x57A17L, wx, wz, 1750.0, 2);
                    double weakDrive = Math.min(1.0, (0.5 + 0.5 * stN) * (0.65 + 0.35 * obl) + 0.40 * sutureWide);
                    double straitBand = bell((s - arcCtr) / 520.0);
                    double straitW = smoothstep(0.18, 0.60, baStr) * smoothstep(0.50, 0.80, weakDrive) * straitBand;
                    pBaStraitThinW += straitW;
                    straitDamp = 1.0 - 0.88 * straitW;
                }
                double festoon = 0.72 * bell((s - arcCtr) / 360.0) * straitDamp;
                double festoonD = 0.72 * bellD((s - arcCtr) / 360.0) / 360.0 * straitDamp;
                orogProf = lerp(orogProf, festoon, baStr);
                orogProfD = lerp(orogProfD, festoonD, baStr);
            }
            pm += ww * baDamp * ha * orogProf;
            pmD += (side == 0 ? 1 : -1) * ww * baDamp * ha * orogProfD;
            pThickRidge += ww * baDamp * thickAndesKm * orogProf;
            if (foldDev > 0) {
                double band = smoothstep(FOLD_ANDES_IN, FOLD_ANDES_IN + 220, s)
                    * (1 - smoothstep(FOLD_ANDES_OUT - 280, FOLD_ANDES_OUT, s))
                    * (1 - FOLD_TAPER * smoothstep(FOLD_ANDES_IN, FOLD_ANDES_OUT, s))
                    * orogeny;
                if (band > 0) {
                    pfold += ww * baDamp * foldDev * band * foldWave(seed, wx, wz, s, fd, w.sc);
                    pfoldEnv += ww * baDamp * foldDev * band;
                }
            }
            double altThickKm = platAndes * 12.2 * (0.65 + 0.35 * convSat);
            double ah = altThickKm * AIRY_B_PER_KM;
            double altProf = smoothstep(ALTIPLANO_START, ALTIPLANO_IN, s) * (1 - smoothstep(ALTIPLANO_FADE_LO, ALTIPLANO_FADE_HI, s));
            pp += ww * baDamp * ah * altProf;
            ppD += (side == 0 ? 1 : -1) * ww * baDamp * ah
                * (smootherD(ALTIPLANO_START, ALTIPLANO_IN, s) * (1 - smoothstep(ALTIPLANO_FADE_LO, ALTIPLANO_FADE_HI, s))
                   - smoothstep(ALTIPLANO_START, ALTIPLANO_IN, s) * smootherD(ALTIPLANO_FADE_LO, ALTIPLANO_FADE_HI, s));
            pThickPlat += ww * baDamp * altThickKm * altProf;
            pPlatAndes += ww * (1.0 - baOpen) * platAndes;
            pt += ww * TRENCH_D * bell((s + TRENCH_CENTER) / TRENCH_W);
            pfa += ww * FOREARC_D * bell((s - FOREARC_C) / FOREARC_W);
            pAccrShift = Math.max(pAccrShift, ww * offSh);
        }
        out17[0] = pm; out17[1] = pmD; out17[2] = pp; out17[3] = ppD;
        out17[4] = pt; out17[5] = pfa; out17[6] = pc; out17[7] = pfold;
        out17[8] = pfoldEnv; out17[9] = pr; out17[10] = pBackArcW; out17[11] = pAccrShift;
        out17[12] = pThickRidge; out17[13] = pThickPlat; out17[14] = pPlatAndes;
        out17[15] = pBaStraitThinW; out17[16] = pBaTransHorstKm;
    }

    /** 0.6.0 宽洋盆 M1 微陆块 + 大洋压扭转换脊 + 远场挤压拱隆（从 evalPairs 拆出）。 */
    private static void evalPairOceanMisc(
            long seed, double wx, double wz, double sA, double e, double cA, double cB,
            double conv, double shear, double divW, double open, double wOpen, double openJit, double pf, double[] out9) {
        double pc = 0.0, px = 0.0, trW = 0.0, m1W = 0.0, farC = 0.0, m1Rel = 0.0;
        double openThin = 0.0, trThickKm = 0.0, m1SpineW = 0.0;
        if (wOpen > 0) {
            double openW = 500 + 2200 * open;
            double eJ = e + OPEN_JITTER * openJit;
            double thinMask = 1 - smoothstep(0.25 * openW, openW, eJ);
            pc -= wOpen * OPEN_THIN * thinMask;
            openThin = wOpen * thinMask;
            double cSideHere = lerp(cB, cA, smoothstep(-240.0, 240.0, sA));
            double wideOpen = smoothstep(0.28, 0.68, open);
            double riftedCont = wOpen * wideOpen * smoothstep(0.32, 0.72, cSideHere);
            if (riftedCont > 1e-4 && eJ > 0.24 * openW && eJ < 0.94 * openW) {
                double cPreRib = Math.max(0.0, cSideHere - wOpen * OPEN_THIN * thinMask);
                double offGate = 1.0 - smoothstep(0.08, 0.28, cPreRib);
                if (offGate > 0.0) {
                    double ribSeg = smoothstep(-0.04, 0.42, noise1(seed ^ 0x31C11L, wx, wz, 5400.0));
                    if (ribSeg > 0) {
                        double ribBand = bell((eJ - 0.44 * openW) / (0.18 * openW));
                        double troughBand = bell((eJ - 0.68 * openW) / (0.14 * openW));
                        double ribW = riftedCont * ribSeg * ribBand * offGate;
                        double spRib = smoothstep(-0.10, 0.34, noise(seed ^ 0x31C12L, wx, wz, 1300.0, 2))
                            * bell((eJ - 0.44 * openW) / (0.13 * openW));
                        double shelfTarget = 0.37 + 0.19 * spRib;
                        double dLift = Math.max(0.0, shelfTarget - cPreRib);
                        pc += ribW * dLift - riftedCont * ribSeg * troughBand * offGate * 0.78;
                        m1W += ribW;
                        m1SpineW += ribW * spRib;
                        m1Rel += ribW * (2.5 * perlinFbm(seed ^ 0x31C13L, wx, wz, 520.0, 2) + 4.0 * spRib);
                    }
                }
            }
        }
        double ocBoth = (1.0 - cA) * (1.0 - cB);
        if (shear > 0.30 && ocBoth > 0.0) {
            double wOcTrans = smoothstep(0.30, 0.76, shear) * (1.0 - divW) * ocBoth;
            if (wOcTrans > 1e-4) {
                double trComp = smoothstep(-0.08, 0.36, conv);
                double trSeg = 0.22 + 0.78 * smoothstep(-0.24, 0.44, noise1(seed ^ 0x7A451L, wx, wz, 1850.0));
                px -= wOcTrans * 9.0 * bell(e / 155.0);
                double asym = 0.86 + 0.14 * StrictMath.tanh(sA / 160.0);
                double trBand = bell((Math.abs(sA) - 265.0) / 185.0) * asym;
                if (trBand > 0) {
                    double trStr = wOcTrans * (0.35 + 0.65 * trComp) * trSeg * trBand;
                    pc += wOcTrans * trComp * trSeg * 0.38 * trBand;
                    trThickKm += trStr * 12.0;
                    trW += trStr;
                }
            }
        }
        if (conv > 0.28 && e > 1450.0 && e < 3950.0) {
            double cHere = lerp(cB, cA, smoothstep(-250.0, 250.0, sA));
            if (cHere > 0.45) {
                farC += bell((e - 2650.0) / 1050.0)
                    * smoothstep(0.28, 0.68, conv)
                    * smoothstep(0.45, 0.82, cHere)
                    * (1.0 - smoothstep(1.5, 5.5, pf));
            }
        }
        out9[0] = pc; out9[1] = px; out9[2] = trW; out9[3] = m1W; out9[4] = farC; out9[5] = m1Rel;
        out9[6] = openThin; out9[7] = trThickKm; out9[8] = m1SpineW;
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

        double microM1ThickKm = 0.0;

        // 6. 地壳 → 基面（0.6.0/0.7.0：单列物理态 + 分段海/陆 Airy 均衡；c 仅管海陆掩膜与陆架几何）
        double passive = smoothstep(PASSIVE_LO, PASSIVE_HI, e1 == Double.MAX_VALUE ? 1e9 : e1);
        double crustBg = clamp01(crust + dCrust);
        evalHotspotLip(w, seed, x, z, crustBg, ridge, mtn, trench, w.backArcW, w.oceanFeat);
        if (w.microField > 1e-4 && crustBg < 0.20) {
            evalPassiveMicro(seed, wx, wz, w.microField, crustBg, ridge, trench, w.backArcW, w.oceanFeat[2], w.oceanFeat);
        }
        double dCrustOc = w.oceanFeat[0], ocExtraRel = w.oceanFeat[1];
        double oceanLipW = w.oceanFeat[2], microM2W = w.oceanFeat[3];
        double landLipRel = w.oceanFeat[4], landLipW = w.oceanFeat[5], iceLipW = w.oceanFeat[6];
        double lipOcThickKm = w.oceanFeat[7], microM2SpineW = w.oceanFeat[8];
        double landLipThickKm = landLipW * lerp(3.8, 6.2, landLipW);
        double microW = clamp01(Math.max(w.microM1W, microM2W));
        double c0 = dCrustOc > 0.0 ? crustBg + dCrustOc : crust + dCrust;
        double c = clamp01(c0);
        double crustS = 0.0;
        boolean needCs = false;
        if (crust < 1.0 || c0 < 1.0) {
            boolean nearCoast = false;
            for (int a = 0; a < m; a++) {
                if (w.om[a] > 0 && w.fRaw[a] > -0.60) { nearCoast = true; break; }
            }
            if (nearCoast) {
                needCs = true;
                double coastFine = lerp(COAST_FINE_ACTIVE, 1.0, passive) * COAST_FINE_AMP
                    * perlinFbmP(seed ^ 0xC0A57L, wx, wz, COAST_FINE_WL, COAST_FINE_OCT, COAST_FINE_PERSIST);
                for (int a = 0; a < m; a++) {
                    if (w.om[a] > 0) {
                        double cf = coastFine * smoothstep(-0.60, -0.35, w.fRaw[a]);
                        crustS += w.om[a] * smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, w.fRaw[a] + coastN + cf);
                    }
                }
            }
        }
        double cs = c0 >= 1.0 ? 1.0 : (needCs ? clamp01(c0 + (crustS / cw - crust) * (1 - smoothstep(0.72, 1.0, c0))) : clamp01(c0));
        double effPass = Math.max(passive, Math.max(oceanLipW, microW));
        double cb = lerp(SHELF_CB_ACTIVE, SHELF_CB_PASSIVE, effPass);
        double cBase = clamp01(crust);
        double csBase = crust >= 1.0 ? 1.0
            : (needCs ? clamp01(crust + (crustS / cw - crust) * (1.0 - smoothstep(0.72, 1.0, crust))) : cBase);
        double shelfGate = smoothstep(SLOPE_C0, cb, cBase);
        double tBaseKm = CRUST_OCEAN_KM
            + (CRUST_SHELF_BREAK_KM - CRUST_OCEAN_KM) * shelfGate
            + (CRUST_COAST_KM - CRUST_SHELF_BREAK_KM) * smoothstep(cb, 0.56, csBase) * shelfGate
            + (CRUST_PLAIN_KM - CRUST_COAST_KM) * smoothstep(0.53, 0.68, csBase) * shelfGate
            + (CRUST_INLAND_KM - CRUST_PLAIN_KM) * smoothstep(0.64, 0.95, cBase);
        double rhoBase = lerp(RHO_OCEAN, RHO_CONT, smoothstep(0.02, 0.52, cBase));
        double openThinW = clamp01(w.openThinFactor);
        if (openThinW > 1e-4) {
            tBaseKm = lerp(tBaseKm, CRUST_OCEAN_KM, openThinW);
            rhoBase = lerp(rhoBase, RHO_OCEAN, openThinW);
        }
        double baThinW = clamp01(w.backArcThinW);
        double baHorst = Math.max(-1.0, Math.min(1.0, w.baTransHorstKm));
        double baRiftActive = smoothstep(0.24, 0.50, baThinW);
        double baHorstPos = smoothstep(0.12, 0.52, baHorst) * (1.0 - smoothstep(0.68, 0.92, baThinW));
        double baThinEff = baThinW > 1e-4
            ? clamp01(baThinW * (1.0 - 0.92 * baHorstPos) + 0.28 * Math.max(0.0, -baHorst) * baRiftActive)
            : 0.0;
        double baHorstLiftKm = baHorstPos * baRiftActive * 3.8;
        double tBasePreBa = tBaseKm;
        if (baThinEff > 1e-4) {
            tBaseKm = lerp(tBaseKm, Math.min(tBaseKm, BACKARC_TARGET_KM), baThinEff);
            rhoBase = lerp(rhoBase, RHO_OCEAN, baThinEff);
        }
        if (baHorstLiftKm > 1e-4) {
            tBaseKm = Math.min(tBaseKm + baHorstLiftKm, tBasePreBa + 1.5 * baRiftActive);
        }
        if (w.baStraitThinW > 1e-4) {
            tBaseKm = lerp(tBaseKm, Math.min(tBaseKm, 24.5), clamp01(w.baStraitThinW));
        }
        if (w.riftThinKm > 1e-4) {
            tBaseKm = Math.max(CRUST_OCEAN_KM, tBaseKm - w.riftThinKm * smoothstep(0.30, 0.65, cBase));
        }
        double cBaseThin = cBase * (1.0 - openThinW);
        double ocSlot = 1.0 - smoothstep(0.28, 0.58, cBaseThin);
        double uM1 = clamp01(w.microM1W * 2.00);
        double m1Rep = uM1 * (2.0 - uM1) * ocSlot;
        double uM2 = clamp01(microM2W * 1.25);
        double m2Rep = uM2 * (2.0 - uM2) * ocSlot;
        double microRepW = Math.max(m1Rep, m2Rep);
        double tM1 = 32.5 + 9.5 * clamp01(w.microM1SpineW / Math.max(0.06, w.microM1W));
        double tM2 = 29.5 + 9.8 * clamp01(microM2SpineW / Math.max(0.08, microM2W));
        double tMicro = m1Rep >= m2Rep ? tM1 : tM2;
        double uArc = clamp01(w.arcRepW * 1.35);
        double arcRep = uArc * (2.0 - uArc) * ocSlot;
        double tArc = arcRep > 1e-4 ? (w.arcThickKm / Math.max(1e-4, w.arcRepW)) : CRUST_OCEAN_KM;
        double repSum = microRepW + arcRep;
        if (repSum > 1e-4) {
            double repTot = Math.min(1.0, repSum);
            double fMicro = microRepW / repSum, fArc = arcRep / repSum;
            double tRep = fMicro * tMicro + fArc * tArc;
            double rhoRep = fMicro * RHO_MICRO_CONT + fArc * 2.83;
            tBaseKm = lerp(tBaseKm, Math.max(tBaseKm, tRep), repTot);
            rhoBase = lerp(rhoBase, rhoRep, repTot);
        }
        double buoyBase = ((RHO_MANTLE - rhoBase) / RHO_MANTLE) * tBaseKm;
        double oceanMask = (1.0 - smoothstep(0.15, 0.45, cBaseThin)) * (1.0 - baThinEff) * (1.0 - Math.min(1.0, repSum));
        w.plateAge = 0.5;
        double dBOceanTherm = 0.0;
        if (oceanMask > 0.0 || diag != null) {
            double ageNow = evalBlendedOceanAge(w, B, wx, wz, cw, m);
            w.plateAge = ageNow;
            if (oceanMask > 0.0) dBOceanTherm += oceanMask * oceanThermalBuoyancyKm(ageNow);
        }
        if (baThinEff > 0.0) dBOceanTherm += baThinEff * oceanThermalBuoyancyKm(0.28);
        double base = airyElevation(buoyBase, dBOceanTherm);
        double preSagBase = base;
        double land = smoothstep(0.50, 0.66, c);
        double reactThickKm = 0.0;
        if (land > 0.0 && w.farComp > 1e-4) {
            double clearReact = 1.0 - smoothstep(35.0, 110.0, mtn);
            if (clearReact > 1e-4) {
                double sutCore = smoothstep(0.08, 0.48, Math.max(suture, 0.70 * sutureWide));
                double reactShape = 0.04 * smoothstep(0.35, 0.75, w.farComp) + 0.96 * sutCore;
                double reactSeg = 0.20 + 0.80 * smoothstep(-0.22, 0.42, noise(seed ^ 0x9E4C1L, wx, wz, 2200.0, 2));
                reactThickKm = land * smoothstep(0.58, 0.86, c) * clearReact * w.farComp * reactShape * reactSeg * 24.5;
                if (reactThickKm > 1e-4) {
                    mtn += reactThickKm * AIRY_B_PER_KM;
                    w.mtn = mtn;
                }
            }
        }
        double sed = 0, crat = 0, cratH = 0, upl = 0, cratExt = 0, forelandB = 0, coastal = 0;
        if (land > 0) {
            base = cratonSed(w, seed, wx, wz, core, c, mtn, foreland, passive, land, cvPt, base);
            sed = w.cs[0]; crat = w.cs[1]; cratH = w.cs[2]; upl = w.cs[3]; cratExt = w.cs[4];
            forelandB = w.cs[6]; coastal = w.cs[7];
        }
        double sedSag = Math.max(0.0, preSagBase - base);
        double ocean = 1 - smoothstep(0.30, 0.50, c);

        // 7. 构造增量（弧后盆地张开带内强烈衰减邻对残余山脉包络）
        double baSeaMask = 1.0 - 0.96 * clamp01(w.backArcW);
        double along = mtn > 0 ? 1 + MTN_ALONG_VAR * noise(seed ^ 0x3A11EL, wx, wz, MTN_ALONG_WL, 2) : 1;
        double mEnv = mtn * along * baSeaMask;
        double mountain = 0;
        if (mEnv > 0) {
            if (!fine) {
                mountain = mEnv;
            } else {
                double alpW = smoothstep(55.0, 165.0, mEnv) * (1.0 - 0.55 * Math.min(1.0, hdW));
                double lowM = alpW < 1.0
                    ? mEnv * (1.0 + ERO_PEAK_SHARE * (2.0 * mountainTexture(seed, x, z, 0, 1, 1) - 1.0))
                    : 0.0;
                double highM = alpW > 0.0
                    ? mEnv * (0.56 + 0.72 * alpinePeakField(seed, x, z))
                    : 0.0;
                mountain = lowM + (highM - lowM) * alpW;
            }
        }
        double foldShelf = smoothstep(0.36, 0.74, cBase) * lerp(0.42, 1.0, smoothstep(0.48, 0.80, cBase));
        double folds = fold * FOLD_H * foldShelf;
        double basinRange = brAcc * BR_H * land;
        double hillProv = 0, hillRel = 0, hgx = 0, hgz = 0;
        if (land > 0) {
            double sutureBurial = 1.0 - 0.50 * Math.max(forelandB, coastal);
            double sutureHills = smoothstep(0.25, 0.75, sutureWide) * sutureBurial;
            double uplHills = HILL_UPL * upl * (1 - cratExt) * (1 - sed);
            double pv = Math.max(sutureHills, uplHills);
            hillProv = pv * land * smoothstep(0.62, 0.90, c) * (1 - 0.5 * crat) * (1 - smoothstep(40, 140, mtn));
            if (hillProv > 0 && !fine) {
                hillRel = hillProv * HILLS2_AMP * HILLS2_MEAN;
            } else if (hillProv > 0) {
                double f = perlinFbm(seed ^ 0x41118L, x, z, HILLS2_WL, 3);
                hillRel = hillProv * HILLS2_AMP * (HILLS2_MEAN + (1 - HILLS2_MEAN) * f);
                double e0 = 12;
                long hs0 = mix(seed ^ 0x41118L, 9191L);
                double f0 = perlin(hs0, x, z, HILLS2_WL);
                double fx1 = perlin(hs0, x + e0, z, HILLS2_WL);
                double fz1 = perlin(hs0, x, z + e0, HILLS2_WL);
                hgx = hillProv * HILLS2_AMP * (1 - HILLS2_MEAN) * (fx1 - f0) / e0;
                hgz = hillProv * HILLS2_AMP * (1 - HILLS2_MEAN) * (fz1 - f0) / e0;
            }
        }
        // 0.6.0/0.7.0：真古缝合带分级——仅异源 cratonId 静态古缝合带作乌拉尔/阿巴拉契亚型中等造山带
        double paleoThickKm = 0.0, paleoH = 0.0, sutTex = 1.0;
        double paleoShelf = smoothstep(0.34, 0.72, cBase);
        if (paleoShelf > 1e-4 && sutureWide > 1e-4) {
            double sutureBurial = 1.0 - 0.55 * Math.max(forelandB, coastal);
            double eGate = smoothstep(550, 1500, e1 == Double.MAX_VALUE ? 1e9 : e1);
            double interior = eGate * paleoShelf * sutureBurial * (1.0 - smoothstep(30, 95, mtn));
            if (interior > 1e-4) {
                double sutSeg = 0.12 + 0.88 * smoothstep(-0.28, 0.36, perlin(seed ^ 0x9A2F1L, wx, wz, 2600.0));
                double sutShape = 0.72 * suture + 0.28 * sutureWide * smoothstep(0.15, 0.65, sutureWide);
                sutTex = fine ? (0.72 + 0.48 * perlinFbm(seed ^ 0x9A2F3L, x, z, 650.0, 2)) : 1.0;
                paleoThickKm = interior * 14.5 * sutShape * sutSeg;
                paleoH = paleoThickKm * sutTex * AIRY_B_PER_KM;
            }
        }
        double relief = mEnv + ERO_PLATEAU_SHARE * Math.max(0, plateau) + folds + basinRange + hillRel
            + 2.0 * cratH * (1 - crat) + 0.85 * paleoH + 1.2 * (landLipThickKm * AIRY_B_PER_KM) * (1.0 - smoothstep(0.35, 0.85, landLipW));
        if (fine && relief > 0.5 && land > 0) {
            double an = 1 / (axN + ERO_AXIS_K);
            mountain += land * erosionGullies(w, seed, wx, wz, mgx * along + hgx, mgz * along + hgz,
                axC * an, axS * an, relief * (1 - HD_ERO_DAMP * Math.min(1, hdW)));
        }
        double sialThickKm = w.thickRidgeKm * along * baSeaMask + w.thickPlatKm * baSeaMask + reactThickKm + paleoThickKm + landLipThickKm;
        double totalThickKm = tBaseKm + sialThickKm + w.accrThickKm + lipOcThickKm + w.trThickKm;
        double buoyTotal = buoyBase
            + BUOY_CONT * sialThickKm
            + BUOY_ACCR * w.accrThickKm
            + BUOY_PLAT * (lipOcThickKm + w.trThickKm);
        double hsSwellDb = (crustBg < 0.35 && !w.root.velGuard && !w.root.calGuard && !w.root.arcGuard)
            ? hotspotSwellDbKm(w, seed, x, z, crustBg) : 0.0;
        double wedgeDb = arcRep > 1e-4 ? (w.arcWedgeDb / Math.max(1e-4, w.arcRepW)) * arcRep : 0.0;
        double dBTotalTherm = dBOceanTherm + wedgeDb + hsSwellDb + (shoulder * land + cratH) / GAMMA_LAND;
        double isoFull = airyElevation(buoyTotal, dBTotalTherm) - sedSag;
        if (diag != null) {
            diag.crustThickKm = totalThickKm;
            diag.fold = folds;
            diag.foldEnv = w.foldEnv * FOLD_H * foldShelf;
            diag.hd = hdW;
            diag.br = brW;
            diag.hillProv = hillProv;
            diag.plateau = plateau;
            diag.hillRel = hillRel;
            diag.basinRange = basinRange;
            diag.crat = crat;
            diag.sed = sed;
            diag.marineSed = Math.max(land > 0 ? w.cs[5] : 0, shelfCarbonate(Math.max(passive, microW), c, mtn) * (1.0 - 0.70 * oceanLipW));
            diag.accrW = w.accrW;
            diag.accrShift = w.accrShift;
            diag.backArcW = w.backArcW;
            diag.transRidgeW = w.transRidgeW;
            diag.lipW = oceanLipW;
            diag.microW = microW;
            diag.plateAge = w.plateAge;
            diag.landLipW = landLipW;
            diag.microM1W = w.microM1W;
            diag.microM2W = microM2W;
            diag.iceLipW = iceLipW;
            if (w.root.calGuard) { diag.crust = crust; diag.core = core; diag.mountain = mEnv; return base; }
            if (w.root.arcGuard) {
                diag.kind = e1 < 3500 ? bestKind : -1;
                diag.side = bestSide;
                diag.e1 = e1;
                diag.crust = c;
                diag.accrShift = w.accrShift;
                diag.backArcW = w.backArcW;
                return base;
            }
        }
        boolean vbaseMode = w.root.vbaseGuard;
        double hs = vbaseMode ? 0.0 : hotspots(w, seed, x, z);
        double faGate = 1 - smoothstep(0.48, 0.56, cs);
        double regRaw = land > 0 ? noise(seed ^ 0xC7D8EL, wx, wz, REGIONAL_WL, 2) : 0.0;
        double dome = 0.0, domeW = 0.0;
        if (land > 0) {
            evalGeodynamicDomes(seed, wx, wz, land, e1, mtn, plateau, cratExt, upl, suture, sutureWide, w.farComp, w.cvPt, regRaw, landLipW, w.domeOut);
            dome = w.domeOut[0]; domeW = w.domeOut[1];
        }
        if (diag != null) { diag.dome = dome; diag.domeW = domeW; diag.rift = Math.max(0, -rift); }
        double arcV = (vbaseMode || w.root.arcGuard || e1 > 4200 ? 0 : arcVolcanoes(w, seed, x, z))
            * (1.0 - smoothstep(0.05, 0.23, w.accrW)) * (1.0 - smoothstep(0.24, 0.68, w.backArcW));
        double mtnTexFade = smoothstep(0.18, 0.62, Math.max(c, smoothstep(50.0, 68.0, isoFull)));
        double mountainDelta = mtnTexFade * (mountain - mEnv) + paleoThickKm * AIRY_B_PER_KM * (sutTex - 1.0);
        double tectRel = mountainDelta + folds + basinRange + hillRel - trench - forearc * faGate + transform - foreland
            + hs + dome + arcV + ocExtraRel + landLipRel + w.microM1Rel;
        double tect = (isoFull - base) + tectRel;

        // 8. 板内起伏：区域台地/盆地、丘陵、深海丘陵（全部连续门控）
        double detail = land > 0
            ? intraplate(seed, x, z, wx, wz, base, c, sed, land, e1, sutureWide, mtn, hillProv, regRaw, fine)
                * (1.0 - 0.85 * clamp01(w.backArcW))
            : 0;
        double oceanAbyss = ocean * (1.0 - smoothstep(50.0, 63.0, isoFull));
        if (fine && oceanAbyss > 0) {
            detail += oceanAbyss * ABYSSAL_HILL_AMP * noise(seed ^ 0xAB155L, x, z, ABYSSAL_HILL_WL, 2);
        }

        // 0080e：海岸带细起伏
        double cg = bell((base + tect + detail - SEA_LEVEL) / COAST_REL_HB) * bell((cs - COAST_REL_C) / COAST_REL_CW);
        if (cg > 0) detail += cg * COAST_REL_AMP * perlinFbmP(seed ^ 0xC0A58L, x, z, COAST_REL_WL, COAST_REL_OCT, COAST_REL_PERSIST);
        if (vbaseMode) return base + tect + detail;
        long diagPlate = 0L;
        boolean diagPlateCont = false;
        if (diag != null) {
            diagPlate = B.fine[imin].plate;
            diagPlateCont = B.fine[imin].pr[PR_CONT] > 0.5;
        }
        if (hs > 1e-4 || arcV > 1e-4) {
            double nonVolc = base + (tect - hs - arcV) + detail;
            tect += volcanoCoreBaseDelta(seed, x, z, nonVolc);
        }
        double h = base + tect + detail;
        if (h > SOFT_FROM) {
            double d = h - SOFT_FROM, span = MAX_HEIGHT - SOFT_FROM;
            h = SOFT_FROM + span * d / Math.sqrt(span * span + d * d);
        }
        if (h < -36) h = -36 - (-36 - MIN_HEIGHT) * StrictMath.tanh((-36 - h) / (-36 - MIN_HEIGHT));

        if (diag != null) {
            diag.plate = diagPlate;
            diag.plateCont = diagPlateCont;
            diag.hotspot = hs > 5 ? 1 : 0;
            diag.arcVolc = arcV > 5 ? 1 : 0;
            int dk = e1 < 3500 ? bestKind : -1;
            if (dk < 0) {
                if (passive >= 0.45 && c >= 0.15 && c <= 0.80) dk = KIND_PASSIVE;
                else if (land > 0.5 && suture >= 0.30 && e1 >= 550.0) dk = KIND_REMNANT;
            }
            diag.kind = dk;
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

    private static final double TRK_REACH = 1400.0;
    private static final double TRK_SOFT = 650.0;

    /** 0.6.0 Block B 内部双板块 (nbO, nbD) 在追踪点 (px, pz) 处的 C1 软最小距离与梯度（仅读预先筛好的 tk，零二次扫表与分配）。 */
    private static void evalPlatePairDistGrad(Work w, Block B, int ncO, int topD, double px, double pz, double[] out) {
        double[] fx = B.kFx, fz = B.kFz, td = w.trkD;
        int[] tk = w.trkK;
        if (ncO == 0) {
            out[0] = 1e9; out[1] = 0.0; out[2] = 0.0;
        } else {
            double bd2 = Double.MAX_VALUE;
            for (int i = 0; i < ncO; i++) {
                int k = tk[i];
                double dx = px - fx[k], dz = pz - fz[k];
                double q2 = dx * dx + dz * dz;
                if (q2 < bd2) bd2 = q2;
                td[i] = q2;
            }
            double bd = Math.sqrt(bd2);
            double lim = bd + TRK_REACH;
            double lim2 = lim * lim, softLim = bd + TRK_SOFT;
            double bS = 0.0;
            for (int i = 0; i < ncO; i++) {
                double q2 = td[i];
                if (q2 >= lim2) { td[i] = -1.0; continue; }
                double dk = Math.sqrt(q2);
                if (dk < softLim) bS += softTerm(dk - bd, TRK_SOFT);
                td[i] = dk;
            }
            double dP = softMinFinish(bd, bS, TRK_SOFT);
            double gx = 0.0, gz = 0.0, gw = 0.0;
            for (int i = 0; i < ncO; i++) {
                double dk = td[i];
                if (dk < 0.0) continue;
                double dd = Math.max(0.0, dk - dP);
                if (dd >= TRK_REACH) continue;
                double t1 = 1.0 - dd / TRK_REACH;
                double q = t1 * t1 * t1;
                double inv = q / Math.sqrt(dk * dk + NORMAL_EPS * NORMAL_EPS);
                int k = tk[i];
                gx += inv * (px - fx[k]);
                gz += inv * (pz - fz[k]);
                gw += q;
            }
            if (gw > 0.0) { gx /= gw; gz /= gw; }
            out[0] = dP; out[1] = gx; out[2] = gz;
        }
        if (topD == FINE_N) {
            out[3] = 1e9; out[4] = 0.0; out[5] = 0.0;
        } else {
            double bd2 = Double.MAX_VALUE;
            for (int i = topD; i < FINE_N; i++) {
                int k = tk[i];
                double dx = px - fx[k], dz = pz - fz[k];
                double q2 = dx * dx + dz * dz;
                if (q2 < bd2) bd2 = q2;
                td[i] = q2;
            }
            double bd = Math.sqrt(bd2);
            double lim = bd + TRK_REACH;
            double lim2 = lim * lim, softLim = bd + TRK_SOFT;
            double bS = 0.0;
            for (int i = topD; i < FINE_N; i++) {
                double q2 = td[i];
                if (q2 >= lim2) { td[i] = -1.0; continue; }
                double dk = Math.sqrt(q2);
                if (dk < softLim) bS += softTerm(dk - bd, TRK_SOFT);
                td[i] = dk;
            }
            double dP = softMinFinish(bd, bS, TRK_SOFT);
            double gx = 0.0, gz = 0.0, gw = 0.0;
            for (int i = topD; i < FINE_N; i++) {
                double dk = td[i];
                if (dk < 0.0) continue;
                double dd = Math.max(0.0, dk - dP);
                if (dd >= TRK_REACH) continue;
                double t1 = 1.0 - dd / TRK_REACH;
                double q = t1 * t1 * t1;
                double inv = q / Math.sqrt(dk * dk + NORMAL_EPS * NORMAL_EPS);
                int k = tk[i];
                gx += inv * (px - fx[k]);
                gz += inv * (pz - fz[k]);
                gw += q;
            }
            if (gw > 0.0) { gx /= gw; gz /= gw; }
            out[3] = dP; out[4] = gx; out[5] = gz;
        }
    }

    /**
     * 0.6.0 沿弯曲板块边界做单跳（1150 格）贴界追踪：
     * 进循环前仅一次预筛 nbO/nbD 细胞下标（后续只读复用），沿双向弯曲法向/切向检查近岸连续区并支持 sCap 提前终止。
     */
    private static double evalStrikeContProx(
            Work w, Block B, long seed, int over, int down, double wx, double wz, double nx, double nz, int side,
            double coastN, double sCap) {
        double n2 = nx * nx + nz * nz;
        double nGate = smoothstep(0.05, 0.22, n2);
        if (nGate <= 0.0) return 0.0;
        long pidO = w.pid[over], pidD = w.pid[down];
        int nbO = -1, nbD = -1;
        for (int b = 0; b < B.rbn; b++) {
            if (B.rPid[b] == pidO) nbO = b;
            else if (B.rPid[b] == pidD) nbD = b;
        }
        double initBnx = side == 0 ? nx : -nx, initBnz = side == 0 ? nz : -nz;
        double err0 = 600.0 * fastTanh((w.dP[down] - w.dP[over]) / 1200.0);
        double px0 = wx + err0 * initBnx, pz0 = wz + err0 * initBnz;
        double bestProx = 0.0;
        double[] trk = w.trkOut;
        double wDist0 = 0.90;

        boolean canTrack = nbO >= 0 && nbD >= 0 && nbO != nbD;
        int ncO = 0, topD = FINE_N;
        if (canTrack) {
            int[] fineB = B.kFineB, tk = w.trkK;
            int kn = B.kn;
            for (int k = 0; k < kn; k++) {
                int fb = fineB[k];
                if (fb == nbO) tk[ncO++] = k;
                else if (fb == nbD) tk[--topD] = k;
            }
        }
        for (int sgn = 0; sgn < 2; sgn++) {
            double tx = sgn == 0 ? nz : -nz;
            double tz = sgn == 0 ? -nx : nx;
            double px = px0 + 1150.0 * tx, pz = pz0 + 1150.0 * tz;
            double bnx, bnz;
            if (canTrack) {
                evalPlatePairDistGrad(w, B, ncO, topD, px, pz, trk);
                bnx = trk[1] - trk[4]; bnz = trk[2] - trk[5];
                double bnl = Math.sqrt(bnx * bnx + bnz * bnz + 0.25);
                bnx /= bnl; bnz /= bnl;
                double err = 600.0 * fastTanh((trk[3] - trk[0]) / 1200.0);
                px += err * bnx; pz += err * bnz;
            } else {
                bnx = initBnx; bnz = initBnz;
            }
            double bxO = px - 320.0 * bnx, bzO = pz - 320.0 * bnz;
            double fO = pangaea(w, seed, bxO - DRIFT * w.vx[over], bzO - DRIFT * w.vz[over], 0.0, false) - PANGAEA_THRESHOLD;
            double cO = smoothstep(0.20, 0.75, smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, fO + coastN));
            if (cO > 1e-4) {
                double bxD = px + 320.0 * bnx, bzD = pz + 320.0 * bnz;
                double fD = pangaea(w, seed, bxD - DRIFT * w.vx[down], bzD - DRIFT * w.vz[down], 0.0, false) - PANGAEA_THRESHOLD;
                double cD = smoothstep(0.20, 0.75, smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, fD + coastN));
                double prox = wDist0 * nGate * cO * (0.50 + 0.50 * cD);
                if (prox > bestProx) bestProx = prox;
                if (bestProx >= sCap || bestProx >= wDist0 * nGate) return bestProx;
            }
        }
        return bestProx;
    }

    /**
     * 0.6.0 海陆全谱大火成岩省（LIP）：完全消除独立随机网格 lipGrid，全部耦合到既有地幔柱热点体系 {@code hotspotSite}，
     * 并与 {@link #hotspots} 共用同一份 {@code hsSlot = 0} 缓存 + 格点预裁剪列表与包围盒零耗剪枝。
     */
    private static void evalHotspotLip(
            Work w, long seed, double x, double z, double crustBg, double ridge, double mtn, double trench, double backArcW, double[] out9) {
        for (int i = 0; i < 9; i++) out9[i] = 0.0;
        if (w.root.velGuard || w.root.calGuard) return;
        double ocGate = (1.0 - smoothstep(0.14, 0.40, crustBg))
            * (1.0 - smoothstep(8.0, 26.0, trench))
            * (1.0 - smoothstep(0.12, 0.40, backArcW));
        double landLipGate = smoothstep(0.72, 0.90, crustBg) * (1.0 - smoothstep(45.0, 130.0, mtn));
        if (ocGate <= 1e-4 && landLipGate <= 1e-4) return;

        long gx0 = (long) Math.floor(x / HS_GRID), gz0 = (long) Math.floor(z / HS_GRID);
        ensureHotspotGrid(w, seed, gx0, gz0, 2);
        double ridgeCouple = smoothstep(7.0, 20.0, ridge);
        boolean doIce = ocGate > 1e-4 && ridgeCouple > 1e-4;
        int lipN = w.hsLipN, iceN = doIce ? w.hsIceN : 0;
        if (lipN == 0 && iceN == 0) return;

        double[][] activeSites = w.hsActive[0];
        double bestOcDc = 0.0, bestOcRel = 0.0, bestOcW = 0.0, bestIceW = 0.0, bestOcThickKm = 0.0;
        double bestLandRel = 0.0, bestLandW = 0.0;
        double lipWarpRaw = Double.NaN, lipRelTex = Double.NaN;
        double rtx = Double.NaN, rtz = 0.0;
        double[] sc = w.sc;

        for (int li = 0; li < lipN; li++) {
            double[] hsr = activeSites[w.hsLipIdx[li]];
            double px = hsr[18], pz = hsr[19];
            double dx = x - px, dz = z - pz;
            if (dx * dx + dz * dz < hsr[24]) {
                double ca = hsr[20], sa = hsr[21], rMaj = hsr[22], rMin = hsr[23], headStr = hsr[17];
                double ul = dx * ca + dz * sa, us = -dx * sa + dz * ca;
                double u0 = ul / rMaj, v0 = us / rMin;
                if (u0 * u0 + v0 * v0 < 2.02) {
                    double ang = Math.atan2(us, ul);
                    double ph = 0.0013 * px - 0.0009 * pz;
                    sinCosP(2.0 * ang + ph, sc);
                    double s2 = sc[0];
                    sinCosP(3.0 * ang + 1.7 * ph, sc);
                    double lobeMod = 1.0 + 0.12 * s2 + 0.06 * sc[0];
                    if (Double.isNaN(lipWarpRaw)) lipWarpRaw = perlinFbm(seed ^ 0x11B02L, x, z, 820.0, 3);
                    double eL = ul / (rMaj * lobeMod), eS = us / (rMin * lobeMod);
                    double rWarp = Math.sqrt(eL * eL + eS * eS) + 0.20 * StrictMath.tanh(lipWarpRaw);
                    if (rWarp < 1.0) {
                        if (Double.isNaN(lipRelTex)) lipRelTex = perlinFbm(seed ^ 0x11B03L, x, z, 480.0, 2);
                        if (ocGate > 1e-4) {
                            double shapeW = smoothstep(1.0, 0.62, rWarp);
                            double dc = shapeW * lerp(0.22, 0.29, headStr);
                            double thick = shapeW * lerp(9.0, 14.0, headStr);
                            double rel = shapeW * 3.5 * lipRelTex;
                            if (headStr > 0.50) {
                                double crX = px + 0.16 * rMaj * ca - 0.10 * rMaj * sa;
                                double crZ = pz + 0.16 * rMaj * sa + 0.10 * rMaj * ca;
                                double dcx = x - crX, dcz = z - crZ;
                                double uCrL = (dcx * ca + dcz * sa) / (0.38 * rMaj);
                                double uCrS = (-dcx * sa + dcz * ca) / (0.16 * rMin);
                                double rCr = Math.sqrt(uCrL * uCrL + uCrS * uCrS) + 0.22 * StrictMath.tanh(lipWarpRaw);
                                if (rCr < 1.0) {
                                    double cr = smoothstep(1.0, 0.15, rCr) * smoothstep(0.50, 0.92, headStr);
                                    dc += cr * 0.28;
                                    thick += cr * 7.5;
                                }
                            }
                            if (dc > bestOcDc) bestOcDc = dc;
                            if (thick > bestOcThickKm) bestOcThickKm = thick;
                            if (rel > bestOcRel) bestOcRel = rel;
                            if (shapeW > bestOcW) bestOcW = shapeW;
                        }
                        if (landLipGate > 1e-4) {
                            double s1 = smoothstep(1.0, 0.80, rWarp);
                            double s2s = smoothstep(0.64, 0.48, rWarp);
                            double trapProf = 0.58 * s1 + 0.42 * s2s;
                            double landRel = 3.5 * s1 * lipRelTex;
                            double lw = trapProf * lerp(0.62, 1.0, headStr);
                            if (landRel > bestLandRel) bestLandRel = landRel;
                            if (lw > bestLandW) bestLandW = lw;
                        }
                    }
                }
            }
        }
        for (int ii = 0; ii < iceN; ii++) {
            double[] hsr = activeSites[w.hsIceIdx[ii]];
            double hx = hsr[0], hz = hsr[1], ampNorm = hsr[16];
            double rIce = lerp(HS_ICE_R_MIN, HS_ICE_R_MAX, 0.35 + 0.65 * ampNorm);
            double iceLim = 1.82 * rIce;
            double dx = x - hx, dz = z - hz;
            if (dx * dx + dz * dz < iceLim * iceLim) {
                if (Double.isNaN(rtx)) {
                    if (w.ridgeAxN > 1e-4) {
                        double rl = Math.sqrt(w.ridgeAxC * w.ridgeAxC + w.ridgeAxS * w.ridgeAxS) + 1e-12;
                        double c2 = w.ridgeAxC / rl, s2 = w.ridgeAxS / rl;
                        if (c2 >= 0.0) { rtx = Math.sqrt(0.5 * (1.0 + c2)); rtz = s2 / (2.0 * rtx); }
                        else { rtz = Math.sqrt(0.5 * (1.0 - c2)); rtx = s2 / (2.0 * rtz); }
                    } else {
                        rtx = hsr[20]; rtz = hsr[21];
                    }
                }
                double uAlong = dx * rtx + dz * rtz, uAcross = -dx * rtz + dz * rtx;
                double ua = uAlong / (1.38 * rIce), ub = uAcross / (0.82 * rIce);
                double ua2 = ua * ua + ub * ub;
                if (ua2 < 1.60) {
                    if (Double.isNaN(lipWarpRaw)) lipWarpRaw = perlinFbm(seed ^ 0x11B02L, x, z, 820.0, 3);
                    double rW = Math.sqrt(ua2) + 0.26 * StrictMath.tanh(lipWarpRaw);
                    if (rW < 1.0) {
                        if (Double.isNaN(lipRelTex)) lipRelTex = perlinFbm(seed ^ 0x11B03L, x, z, 480.0, 2);
                        double iceShape = smoothstep(1.0, 0.52, rW);
                        double iceBody = iceShape * ridgeCouple;
                        double dc = iceShape * smoothstep(0.0, 0.65, ridgeCouple) * lerp(0.38, 0.50, 0.35 + 0.65 * ampNorm);
                        double iceThick = iceBody * lerp(14.0, 20.0, 0.35 + 0.65 * ampNorm);
                        double axRift = 11.0 * iceBody * bell(uAcross / (0.20 * rIce));
                        double rel = iceBody * (3.2 * lipRelTex) - axRift;
                        if (dc > bestOcDc) bestOcDc = dc;
                        if (iceThick > bestOcThickKm) bestOcThickKm = iceThick;
                        if (rel > bestOcRel) bestOcRel = rel;
                        if (iceBody > bestOcW) bestOcW = iceBody;
                        if (iceBody > bestIceW) bestIceW = iceBody;
                    }
                }
            }
        }
        out9[0] = bestOcDc * ocGate;
        out9[1] = bestOcRel * ocGate;
        out9[2] = bestOcW * ocGate;
        out9[4] = bestLandRel * landLipGate;
        out9[5] = bestLandW * landLipGate;
        out9[6] = bestIceW * ocGate;
        out9[7] = bestOcThickKm * ocGate;
    }

    /**
     * 0.6.0/0.7.0 M2 被动陆缘离岸伴生沉没微陆块（西兰大陆 / 豪勋爵海岭型）：
     * 彻底删除随机网格 {@code mcGrid}，通过 Airy 地壳加厚驱动海底台地，零双算。
     */
    private static void evalPassiveMicro(
            long seed, double wx, double wz, double microField, double crustBg, double ridge,
            double trench, double backArcW, double oceanLipW, double[] out9) {
        if (microField <= 1e-4) return;
        double m2Gate = (1.0 - smoothstep(0.02, 0.20, crustBg))
            * (1.0 - smoothstep(4.0, 32.0, trench))
            * (1.0 - smoothstep(4.0, 24.0, ridge))
            * (1.0 - smoothstep(0.12, 0.42, backArcW))
            * (1.0 - smoothstep(0.20, 0.55, oceanLipW));
        if (m2Gate <= 1e-4) return;
        double mf = microField + 0.18 * smoothstep(0.0, 0.14, microField) * perlinFbm(seed ^ 0x31C22L, wx, wz, 1350.0, 2);
        double mShelf = m2Gate * smoothstep(0.06, 0.42, mf);
        if (mShelf <= 1e-4) return;
        double spNoise = smoothstep(0.18, 0.58, noise(seed ^ 0x31C23L, wx, wz, 1200.0, 2));
        double mSpine = m2Gate * smoothstep(0.38, 0.75, mf) * spNoise;
        out9[0] += mShelf * 0.38 + mSpine * 0.22;
        out9[1] += mShelf * (2.5 * perlinFbm(seed ^ 0x31C04L, wx, wz, 520.0, 2));
        out9[3] = mShelf;
        out9[8] = mSpine;
    }

    /**
     * 0.6.0 三源真实地质板内穹隆（彻底替代 {@code DOME_GRID}）：
     * ① 造山远场挤压拱隆（黑山/天山型）；② 古缝合带重活化核（欧扎克/阿德朗达克型）；③ 动力地形热穹（霍加尔型）。
     */
    private static void evalGeodynamicDomes(
            long seed, double wx, double wz, double land, double e1, double mtn, double plateau,
            double cratExt, double upl, double suture, double sutureWide, double farComp, double cvVal,
            double regRaw, double landLipW, double[] out2) {
        out2[0] = 0.0; out2[1] = 0.0;
        double clearGate = land * (1.0 - smoothstep(30.0, 95.0, mtn))
            * (1.0 - 0.65 * smoothstep(18.0, 65.0, plateau))
            * (1.0 - 0.75 * landLipW);
        if (clearGate <= 1e-4) return;

        double sutDome = 0.0;
        double sutAct = smoothstep(0.18, 0.68, suture) * smoothstep(0.20, 0.72, upl) * smoothstep(0.08, 0.38, cratExt);
        if (sutAct > 1e-4) {
            double sutMod = 0.45 + 0.55 * smoothstep(-0.15, 0.45, noise1(seed ^ 0xD03E2L, wx, wz, 2600.0));
            sutDome = sutAct * sutMod * 40.0;
        }
        double swellDome = 0.0;
        if (cvVal > 0.20 && cratExt > 0.08) {
            double eGate = smoothstep(800.0, 1800.0, e1 == Double.MAX_VALUE ? 1e9 : e1);
            if (eGate > 1e-4) {
                double swellPeak = smoothstep(0.24, 0.66, cvVal) * smoothstep(0.18, 0.62, regRaw)
                    * smoothstep(0.08, 0.36, cratExt) * eGate;
                swellDome = swellPeak * 50.0;
            }
        }
        double rawDome = (sutDome + swellDome) * clearGate;
        if (rawDome > 1e-4) {
            double domeH = 78.0 * rawDome / (78.0 + rawDome);
            out2[0] = domeH;
            out2[1] = clamp01(domeH / 38.0);
        }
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
    static final double CAL_CORE_LO = 0.15, CAL_CORE_HI = 0.42, CAL_CRUST_LO = 0.80, CAL_CRUST_HI = 0.95;
    // 湿度 = 纬度带降水 × 大陆度：≥0.48 火山口湖型、≤0.25 草原穹隆型（半干旱）（破火山口站点湿度 0.11–0.55）
    static final double CAL_WET = 0.48, CAL_DRY = 0.25;
    /**
     * 0124 热点站点 (hx, hz) 处的地质：{地壳值, 陆核深度, 纬度带降水}（按站点键缓存）。嵌套求值用独立缓存且在热点之前返回（不递归）。
     * 降水只取纬度带（MacroClimate.latitudePrecip，种子决定的纬度相位）——完整降水场要用地形高度，地形又要用破火山口类型，成环。
     */
    /** 无损读取火山/破火山口记录中打包的 64 位站点键（低 32 位存 [6]，高 32 位存 [10]，避开 double 53 位尾数截断与 NaN 载荷规约）。 */
    public static long volcanoKey(double[] vo) {
        if (vo.length > 10) {
            return ((long) (int) vo[10] << 32) | ((int) vo[6] & 0xFFFFFFFFL);
        }
        return (long) vo[6];
    }

    static double[] calGeo(long seed, long key, double hx, double hz) {
        State st = STATE;
        var cache = (st != null && st.seed == seed) ? st.calGeo : null;
        double[] g = cache != null ? cache.get(key) : null;
        if (g != null) return g;
        Work root = WORK.get();
        boolean was = root.calGuard;
        Diag d = new Diag();
        d.mode = 4;
        root.calGuard = true;
        try {
            eval(seed, hx, hz, d, false);
        } finally {
            root.calGuard = was;
        }
        g = new double[] {d.crust, d.core, com.wegener.climate.MacroClimate.latitudePrecip(com.wegener.climate.MacroClimate.latitude01(seed, hz))};
        if (cache != null) {
            if (cache.size() > 48_000) cache.clear();
            cache.put(key, g);
        }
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
    private static int calderaKindFromGeo(long key, double[] g) {
        double p = smoothstep(CAL_CORE_LO, CAL_CORE_HI, g[1]) * smoothstep(CAL_CRUST_LO, CAL_CRUST_HI, g[0]);
        if (u01(mix(key, 0xCA1DL)) >= p) return -1;
        double wet = g[2] * (1 - 0.5 * Math.max(0, g[1]));   // 纬度带降水 × 大陆度（陆核越深离海越远越干，同降水场的陆上耗水）
        if (wet >= CAL_WET) return CAL_CRATER_LAKE;
        if (wet <= CAL_DRY) return CAL_MEADOW;
        long z = key + 0x9E3779B97F4A7C15L * 7;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 11) * (1.0 / (1L << 53)) < 0.70 ? CAL_YELLOWSTONE : CAL_CONES;
    }

    static int calderaKind(long seed, long key, double hx, double hz) {
        return calderaKindFromGeo(key, calGeo(seed, mix(key, 0xC6E0L), hx, hz));
    }

    /** 0090/0.7.0 (x,z) 所在活跃（j=0）黄石型破火山口：{高原归一距离 rr, 破火山口归一距离 re（&lt;1 口内）, 中心 x, z, 高原半径, 0110 类型}；古老死破火山口高原或不在其上返回 null。 */
    public static double[] calderaAt(double x, double z) {
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo.length < 8 || vo[7] != 2 || vo[4] > 0.5) continue;
            double dx = x - vo[0], dz = z - vo[1];
            double rr = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (rr >= 1) continue;
            double shp = craterShape(volcanoKey(vo), 0, Math.atan2(dz, dx));
            return new double[] {rr, rr / (1 + 0.6 * (shp - 1)) / CAL_RC, vo[0], vo[1], vo[2], calderaType(vo)};
        }
        return null;
    }

    /** 多火山连续遮罩 1 − ∏(1 − coneW)：在活/年轻火山锥（vo[4] &lt;= 1.5 且非破火山口）内平滑接近 1，防止单胜者切换留断层。 */
    public static double youngVolcanoMask(double x, double z) {
        double retain = 1.0;
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo[4] > 1.5 || (vo.length > 7 && vo[7] == 2)) continue;
            double dx = x - vo[0], dz = z - vo[1];
            double q = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (q >= 0.85) continue;
            double ageW = vo[4] <= 0.5 ? 1.0 : 0.55;
            double coneW = ageW * (1.0 - smoothstep(0.50, 0.85, q));
            retain *= (1.0 - coneW);
        }
        return 1.0 - retain;
    }

    /** 多火山连续保留系数 ∏ smoothstep(qLo, qHi, q)：按所有重叠年轻火山锥共同平滑渐隐。 */
    public static double youngVolcanoFade(double x, double z, double qLo, double qHi, boolean includeCaldera) {
        double f = 1.0;
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo[4] > 1.5 || (!includeCaldera && vo.length > 7 && vo[7] == 2)) continue;
            double dx = x - vo[0], dz = z - vo[1];
            double q = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (q >= qHi) continue;
            f *= smoothstep(qLo, qHi, q);
        }
        return f;
    }

    /** 任意活跃非破火山口火山锥是否覆盖 (x, z) 在归一距离 maxQ 内（独立遍历候选，避免邻近老锥抢走最近胜者）。 */
    public static boolean hasActiveVolcanoConeWithinQ(double x, double z, double maxQ) {
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo[4] <= 0.5 && !(vo.length > 7 && vo[7] == 2)) {
                double dx = x - vo[0], dz = z - vo[1], lim = maxQ * vo[2];
                if (dx * dx + dz * dz < lim * lim) return true;
            }
        }
        return false;
    }

    /** 判定点是否处于陆上活火山上部多孔高渗区（q < 0.52）或死/老火山口保护圈内（抑制凭空刷小溪）。 */
    public static boolean isPorousActiveVolcanoUpper(double x, double z) {
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo[5] > 0.5 || (vo.length > 7 && vo[7] == 2)) continue;
            double dx = x - vo[0], dz = z - vo[1], q = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (vo[4] <= 0.5) {
                if (q < 0.52) return true;
            } else if (vo[4] <= 2.5) {
                long vk = volcanoKey(vo);
                int jj = (int) Math.round(vo[4]);
                double rc = craterRadius(vk, jj);
                if (rc > 0.0 && q < 1.38 * rc * craterShape(vk, jj, Math.atan2(dz, dx))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 陆上活火山近核权重 ∈ [0, 1]（q <= 0.50 取 1，0.50..0.72 渐零，供压低山地随机加密产流）。 */
    public static double activeVolcanoProxWeight(double x, double z) {
        double best = 0.0;
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo[4] > 0.5 || vo[5] > 0.5 || (vo.length > 7 && vo[7] == 2)) continue;
            double dx = x - vo[0], dz = z - vo[1], q = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (q < 0.72) {
                best = Math.max(best, 1.0 - smoothstep(0.50, 0.72, q));
            }
        }
        return best;
    }

    /** 采样单座火山口正下方不含火山体的构造基底高程（独立线程缓存，按火山键缓存以保证零递归与序无关）。 */
    private static double volcCenterBase(long seed, double[] vo) {
        State st = STATE;
        boolean canCache = st != null && st.seed == seed;
        long vk = volcanoKey(vo);
        long jj = Math.round(vo[4]);
        long tp = vo.length > 7 ? Math.round(vo[7]) : 0L;
        long bk = mix(vk, 0x5B0A5EL + jj * 131L + tp * 17L);
        if (canCache) {
            Double cached = st.volcBase.get(bk);
            if (cached != null) return cached;
        }
        Work root = WORK.get();
        boolean was = root.vbaseGuard;
        root.vbaseGuard = true;
        double b0;
        try {
            b0 = eval(seed, vo[0], vo[1], null, false);
        } finally {
            root.vbaseGuard = was;
        }
        if (canCache) {
            if (st.volcBase.size() > 48_000) st.volcBase.clear();
            st.volcBase.put(bk, b0);
        }
        return b0;
    }

    /** 陆上显著火山锥核心区基底倾角平滑收敛：使陡坡/折叠带上的火山口口沿仍构成局部最高点而外围山麓顺滑衔接。 */
    private static double volcanoCoreBaseDelta(long seed, double x, double z, double nonVolc) {
        double sumB = 0.0, sumW2 = 0.0, invProd = 1.0;
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo[4] > 1.5 || vo[5] > 0.5 || (vo.length > 7 && vo[7] == 2) || vo[3] < 45.0) continue;
            double dx = x - vo[0], dz = z - vo[1], q = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (q >= 0.72) continue;
            double ageW = vo[4] <= 0.5 ? 1.0 : 0.70;
            double wv = ageW * smoothstep(0.72, 0.14, q);
            if (wv <= 1e-5) continue;
            double b0 = volcCenterBase(seed, vo);
            double w2 = wv * wv;
            sumB += w2 * b0;
            sumW2 += w2;
            invProd *= (1.0 - wv);
        }
        if (sumW2 <= 1e-12) return 0.0;
        double raw = sumB / sumW2 - nonVolc;
        double adj = raw >= 0.0 ? raw : -4.0 * (-raw / (4.0 - raw));
        return adj * (1.0 - invProd);
    }

    /** 粗格原始高程多火山锥包络抬升（对所有 vo[4] &lt;= 1.5 且非破火山口锥分别求抬升后取 max）。 */
    public static double rawVolcanoPeakHeight(double x, double z, double baseR, double sm) {
        State st = requireState();
        long seed = st.seed;
        Work w = WORK.get();
        long ax0 = (long) Math.floor(x / ARC_GRID), az0 = (long) Math.floor(z / ARC_GRID);
        double cxCell = (ax0 + 0.5) * ARC_GRID, czCell = (az0 + 0.5) * ARC_GRID;
        long gx0 = (long) Math.floor(cxCell / HS_GRID), gz0 = (long) Math.floor(czCell / HS_GRID);
        double out = baseR;
        double vh0 = Double.NaN;
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                double[] hsr = hotspotSite(w, seed, gx, gz);
                if (hsr.length == 1) continue;
                double ox = x - hsr[0], oz = z - hsr[1], reachH = hsr[3 + 2 * HS_VOLCANOES] + 720.0;
                if (ox * ox + oz * oz >= reachH * reachH) continue;
                double dx0 = x - hsr[3], dz0 = z - hsr[4];
                double dx1 = !Double.isNaN(hsr[5]) ? x - hsr[5] : 1e9;
                double dz1 = !Double.isNaN(hsr[6]) ? z - hsr[6] : 1e9;
                if (dx0 * dx0 + dz0 * dz0 >= 720.0 * 720.0 && dx1 * dx1 + dz1 * dz1 >= 720.0 * 720.0) continue;
                for (double[] vo : volcanoChain(gx, gz)) {
                    if (vo[4] > 1.5 || (vo.length > 7 && vo[7] == 2)) continue;
                    double dx = x - vo[0], dz = z - vo[1], lim = 0.92 * vo[2];
                    double d2 = dx * dx + dz * dz;
                    if (d2 >= lim * lim) continue;
                    double q = Math.sqrt(d2) / vo[2];
                    double ageW = vo[4] <= 0.5 ? 1.0 : 0.78;
                    double coneW = ageW * (1.0 - smoothstep(0.55, 0.92, q));
                    if (Double.isNaN(vh0)) vh0 = heightMacro(x, z);
                    double vh = vh0;
                    if (q < 0.50) {
                        vh = Math.max(vh, heightMacro(vo[0], vo[1]) * (1.0 - 0.35 * q));
                    }
                    out = Math.max(out, sm + Math.max(0.0, vh - sm) * coneW);
                }
            }
        }
        for (long gz = az0 - 1; gz <= az0 + 1; gz++) {
            for (long gx = ax0 - 1; gx <= ax0 + 1; gx++) {
                long k = mix(mix(seed ^ 0xA2C0L, gx), gz);
                if (u01(mix(k, 3)) >= 0.55) continue;
                double vx = (gx + 0.2 + 0.6 * u01(mix(k, 1))) * ARC_GRID;
                double vz = (gz + 0.2 + 0.6 * u01(mix(k, 2))) * ARC_GRID;
                double dx = x - vx, dz = z - vz;
                if (dx * dx + dz * dz >= 260.0 * 260.0) continue;
                double[] vo = arcSite(seed, gx, gz);
                if (vo.length <= 1 || vo[4] > 1.5 || (vo.length > 7 && vo[7] == 2)) continue;
                double lim = 0.92 * vo[2], d2 = dx * dx + dz * dz;
                if (d2 >= lim * lim) continue;
                double q = Math.sqrt(d2) / vo[2];
                double ageW = vo[4] <= 0.5 ? 1.0 : 0.78;
                double coneW = ageW * (1.0 - smoothstep(0.55, 0.92, q));
                if (Double.isNaN(vh0)) vh0 = heightMacro(x, z);
                double vh = vh0;
                if (q < 0.50) {
                    vh = Math.max(vh, heightMacro(vo[0], vo[1]) * (1.0 - 0.35 * q));
                }
                out = Math.max(out, sm + Math.max(0.0, vh - sm) * coneW);
            }
        }
        return out;
    }

    /** 破火山口底多口连续保留系数 ∏(keep + (1 − keep) * smoothstep(reLo, reHi, re))（仅活跃 j=0 破火山口）。 */
    public static double calderaFloorFade(double x, double z, double reLo, double reHi, double keep) {
        double f = 1.0;
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo.length < 8 || vo[7] != 2 || vo[4] > 0.5) continue;
            double dx = x - vo[0], dz = z - vo[1];
            double rr = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (rr >= 1.0) continue;
            double shp = craterShape(volcanoKey(vo), 0, Math.atan2(dz, dx));
            double re = rr / (1.0 + 0.6 * (shp - 1.0)) / CAL_RC;
            if (re >= reHi) continue;
            f *= keep + (1.0 - keep) * smoothstep(reLo, reHi, re);
        }
        return f;
    }

    /** 火山口内壁与破火山口环形断崖豁免权重 ∈ [0, 1]（供 {@code SlopeLimiter} 保留陡峭火山口壁，同时允许外坡平滑）。 */
    public static double volcanoCliffMask(double x, double z) {
        double best = 0.0;
        for (double[] vo : volcanoCandidates(x, z)) {
            if (vo.length > 7 && vo[7] == 2) {
                if (vo[4] > 1.5) continue;
                double re = calderaRe(vo[0], vo[1], vo[2], volcanoKey(vo), (int) Math.round(vo[4]), x, z);
                double w = (vo[4] <= 0.5 ? 1.0 : 0.6) * smoothstep(0.55, 0.80, re) * (1.0 - smoothstep(1.25, 1.50, re));
                if (w > best) best = w;
                continue;
            }
            long vk = volcanoKey(vo);
            int j = (int) vo[4];
            double rc = craterRadius(vk, j) * vo[2];
            if (rc <= 0.0) continue;
            double dx = x - vo[0], dz = z - vo[1], lim = 2.25 * rc;
            double d2 = dx * dx + dz * dz;
            if (d2 >= lim * lim) continue;
            double d = Math.sqrt(d2);
            rc *= craterShape(vk, j, Math.atan2(dz, dx));
            double w = 1.0 - smoothstep(1.20 * rc, 1.70 * rc, d);
            if (w > best) best = w;
        }
        return best;
    }

    /** 0090 破火山口高原剖面（以高原高为 1）：rr = 距中心 / 高原半径，re = rr / 轮廓（不规则）。 */
    static double calderaShape(double rr, double re) {
        return calderaShape(rr, re, CAL_YELLOWSTONE, 0, 0, 0, 0);
    }

    /** @param type 0110 类型；(lx, lz) 本点相对中心（以高原半径为单位）；key 站点键（中央锥位置）；ageJ 链序号 */
    static double calderaShape(double rr, double re, int type, double lx, double lz, long key, int ageJ) {
        if (rr >= 1) return 0;
        double plateau = 1 - smoothstep(ageJ >= 3 ? 0.35 : 0.45, 1.0, rr);   // 平顶高原，最老阶段夷平为宽缓流纹岩台地
        double rc = CAL_RC;
        double ageDep = ageJ <= 0 ? 1.0 : ageJ == 1 ? 0.55 : ageJ == 2 ? 0.30 : 0.10;
        double dep = ageDep * CAL_D * (1 - smoothstep(0.84 * rc, rc, re));   // 环形断层：随年龄沉积填浅
        double domeH = type == CAL_MEADOW ? 0.6 : type == CAL_CRATER_LAKE ? 0.45 : 0.35;
        double dome = ageDep * domeH * CAL_D * bell(re / (0.38 * rc));        // 中央复活穹隆
        double cones = 0;
        if (type == CAL_CONES && ageJ <= 2) {
            for (int i = 0; i < 3; i++) {
                double a = 2 * Math.PI * u01(mix(key, 0xC0E0L + i)), r0 = 0.12 + 0.18 * u01(mix(key, 0xC0F0L + i));
                double cdx = lx - r0 * Math.cos(a), cdz = lz - r0 * Math.sin(a);
                double d = Math.sqrt(cdx * cdx + cdz * cdz) / (0.055 * (0.8 + 0.4 * u01(mix(key, 0xC100L + i))));
                if (d < 1) cones = Math.max(cones, ageDep * 0.4 * CAL_D * Math.pow(1 - d, 1.4));
            }
        }
        return plateau - dep + dome + cones;
    }

    private static int collectHotspotSites(Work w, long seed, long gx0, long gz0, int rad, double[][] outSites, long[] outVkeys) {
        int an = 0;
        for (long gz = gz0 - rad; gz <= gz0 + rad; gz++) {
            for (long gx = gx0 - rad; gx <= gx0 + rad; gx++) {
                double[] hsr = hotspotSite(w, seed, gx, gz);
                if (hsr.length == 1) continue;
                outSites[an] = hsr;
                outVkeys[an] = mix(mix(seed ^ 0x7017CL, gx), gz);   // 同 volcanoChain 的站点键（火山口轮廓）
                an++;
            }
        }
        return an;
    }

    private static int ensureHotspotGrid(Work w, long seed, long gx0, long gz0, int rad) {
        if (!w.hsGridValid[0] || w.hsGridSeed[0] != seed || w.hsGx0[0] != gx0 || w.hsGz0[0] != gz0 || w.hsGridRad[0] != rad) {
            int an = collectHotspotSites(w, seed, gx0, gz0, rad, w.hsActive[0], w.hsActiveVkey[0]);
            w.hsActiveN[0] = an;
            double x0 = gx0 * HS_GRID, x1 = x0 + HS_GRID;
            double z0 = gz0 * HS_GRID, z1 = z0 + HS_GRID;
            int ln = 0, in = 0;
            double[][] sites = w.hsActive[0];
            for (int si = 0; si < an; si++) {
                double[] hsr = sites[si];
                double lim2 = hsr[24];
                if (lim2 > 0.0) {
                    double px = hsr[18], pz = hsr[19];
                    double bdx = px < x0 ? x0 - px : (px > x1 ? px - x1 : 0.0);
                    double bdz = pz < z0 ? z0 - pz : (pz > z1 ? pz - z1 : 0.0);
                    if (bdx * bdx + bdz * bdz < lim2) w.hsLipIdx[ln++] = si;
                }
                double hx = hsr[0], hz = hsr[1], rIce = lerp(HS_ICE_R_MIN, HS_ICE_R_MAX, 0.35 + 0.65 * hsr[16]);
                double iceLim = 1.82 * rIce;
                double bdxI = hx < x0 ? x0 - hx : (hx > x1 ? hx - x1 : 0.0);
                double bdzI = hz < z0 ? z0 - hz : (hz > z1 ? hz - z1 : 0.0);
                if (bdxI * bdxI + bdzI * bdzI < iceLim * iceLim) w.hsIceIdx[in++] = si;
            }
            w.hsLipN = ln;
            w.hsIceN = in;
            w.hsGridSeed[0] = seed;
            w.hsGx0[0] = gx0;
            w.hsGz0[0] = gz0;
            w.hsGridRad[0] = rad;
            w.hsGridValid[0] = true;
        }
        return w.hsActiveN[0];
    }

    private static double hotspots(Work w, long seed, double x, double z) {
        double maxRScale = Math.max(HS_LAND_WIDEN * CAL_W, HS_ISL_W);
        double maxRm = 1.19 * HS_R * maxRScale;
        double reach = HS_TRAIL * SPEED_MAX * 1.45 + maxRm;
        int rad = (int) Math.ceil(reach / HS_GRID) + 1;
        long gx0 = (long) Math.floor(x / HS_GRID), gz0 = (long) Math.floor(z / HS_GRID);
        double coneSum4 = 0.0;
        double pedSum4 = 0.0;
        double calDepSum = 0.0;
        double[] crat = null;   // 0082 落在火山口里的锥：{c⁴, 口深, j, 保留} × n——两遍：先 L⁴ 融锥，再按 c⁴/coneSum4 占比挖火山口
        int nc = 0;
        double[][] activeSites;
        long[] activeVkeys;
        int activeN;
        if (rad <= 5) {
            activeN = ensureHotspotGrid(w, seed, gx0, gz0, rad);
            activeSites = w.hsActive[0];
            activeVkeys = w.hsActiveVkey[0];
        } else {
            int cap = (2 * rad + 1) * (2 * rad + 1);
            activeSites = new double[cap][];
            activeVkeys = new long[cap];
            activeN = collectHotspotSites(w, seed, gx0, gz0, rad, activeSites, activeVkeys);
        }
        for (int si = 0; si < activeN; si++) {
            double[] hsr = activeSites[si];
            long vkey = activeVkeys[si];
            double hx = hsr[0], hz = hsr[1];
            double ox = x - hx, oz = z - hz;
            double siteReach = hsr[3 + 2 * HS_VOLCANOES] + maxRm;
            if (ox * ox + oz * oz > siteReach * siteReach) continue;
            double amp = hsr[2];
            double siteCalRr = Double.POSITIVE_INFINITY;
            double olderCraterRetain = 1.0;
            for (int j = 0; j < HS_VOLCANOES; j++) {
                double cx = hsr[3 + 2 * j], cz = hsr[3 + 2 * j + 1];
                if (Double.isNaN(cx)) break;
                double t = j / (double) (HS_VOLCANOES - 1);
                double dx = x - cx, dz = z - cz, d2 = dx * dx + dz * dz;
                double rbMax = HS_R * (1.0 - 0.3 * t);
                double maxScaleJ = Math.max(j <= 3 ? HS_ISL_W : 1.0, HS_LAND_WIDEN * CAL_W);
                double rmMaxUpper = rbMax * 1.19 * maxScaleJ;
                if (d2 >= rmMaxUpper * rmMaxUpper) continue;
                double sz = volcSize(vkey, j);
                double rmMax = rbMax * Math.sqrt(sz) * maxScaleJ;
                if (d2 >= rmMax * rmMax) continue;
                double[] cg = calGeo(seed, mix(vkey, 0xC6E0L + j), cx, cz);
                boolean isOcean = 1.0 - smoothstep(0.30, 0.50, cg[0]) > 0.5;
                double widen = isOcean ? 1.0 : HS_LAND_WIDEN;
                boolean oceanIsl = isOcean && j <= 3;
                int ck = !isOcean ? calderaKindFromGeo(vkey, cg) : -1;
                boolean isCal = ck >= 0;
                double rmFactor = isCal ? CAL_W : (oceanIsl ? HS_ISL_W : 1.0);
                double rb = rbMax * widen * Math.sqrt(sz);
                double rm = rb * rmFactor;
                if (d2 >= rm * rm) continue;
                double dist = Math.sqrt(d2);
                double ampScale = isOcean ? 1.0 : HS_LAND_AMP;
                double subFactor = hotspotSubsideFactor(j);
                if (isCal) {
                    // 0090/0.7.0 硅铝质破火山口序列（黄石—蛇河平原）：高原走 L⁴ 融合，环形断层深度随 j 侵蚀变浅
                    double rr = dist / (rb * CAL_W);
                    if (rr < 1.0) {
                        if (j == 0) siteCalRr = rr;
                        double a = amp * ampScale * subFactor * sz * CAL_H;
                        double shp = craterShape(vkey, j, Math.atan2(z - cz, x - cx));
                        double cr = rb * CAL_W;
                        double calPlat = a * (1.0 - smoothstep(j >= 3 ? 0.35 : 0.45, 1.0, rr));
                        double calFull = a * calderaShape(rr, rr / (1 + 0.6 * (shp - 1)), ck, (x - cx) / cr, (z - cz) / cr, vkey, j);
                        double cp2 = calPlat * calPlat;
                        coneSum4 += cp2 * cp2;
                        double depRetain = j == 0 ? 1.0 : olderCraterRetain;
                        calDepSum += (calFull - calPlat) * depRetain;
                        if (j == 0) olderCraterRetain *= smoothstep(0.35, 0.72, rr);
                        else if (j == 1) olderCraterRetain *= smoothstep(0.28, 0.58, rr);
                    }
                    continue;
                }
                double calAtten = (j > 0 && siteCalRr < 0.95) ? smoothstep(0.55, 0.95, siteCalRr) : 1.0;
                if (calAtten <= 1e-6) continue;
                if (oceanIsl) {
                    double a = amp * ampScale * subFactor * sz;
                    double thOff = 6.2831853 * u01(mix(vkey, 0x151A0L + j));
                    double dOff = (0.20 + 0.16 * u01(mix(vkey, 0x151A1L + j))) * rb;
                    double px = cx + dOff * Math.cos(thOff), pz = cz + dOff * Math.sin(thOff);
                    double angP = Math.atan2(z - pz, x - px);
                    double islLobe = 1.0 + 0.20 * Math.sin(2 * angP + 6.2831853 * u01(mix(vkey, 0x151A2L + j)))
                        + 0.12 * Math.sin(3 * angP + 6.2831853 * u01(mix(vkey, 0x151A3L + j)))
                        + 0.06 * Math.sin(4 * angP + 6.2831853 * u01(mix(vkey, 0x151A4L + j)));
                    double pdx = x - px, pdz = z - pz;
                    double rP = Math.sqrt(pdx * pdx + pdz * pdz) / (1.12 * rb * islLobe);
                    double ped = 0;
                    if (rP < 1.0) {
                        double bP = bell(rP);
                        ped = (j == 3 ? 0.62 : 1.0) * 0.78 * a * (bP * (1.0 - 0.34 * bP) / 0.66) * calAtten;
                        double p2 = ped * ped;
                        pedSum4 += p2 * p2;
                    }
                    double r = dist / rb;
                    double rCone = r / 0.60;
                    if (rCone < 1.0) {
                        double cone = 0.44 * a * (0.55 * bell(rCone) + 0.45 * Math.pow(1.0 - rCone, 1.65));
                        double ang = Math.atan2(z - cz, x - cx);
                        double shp = craterShape(vkey, j, ang), re = r / shp, rcj = craterRadius(vkey, j);
                        double craterRetain = j == 0 ? 1.0 : olderCraterRetain;
                        if (re < rcj && craterRetain > 1e-4) {
                            double shpC = 1 + (shp - 1) * smoothstep(0, 0.6 * rcj, r);
                            double rRim = Math.min(0.99, (rcj * shpC) / 0.60);
                            double rimH = 0.44 * a * (0.55 * bell(rRim) + 0.45 * Math.pow(1.0 - rRim, 1.65));
                            if (rimH < cone) cone = cone + (rimH - cone) * craterRetain;
                        }
                        cone *= volcanicBarrancos(vkey, j, rCone, re, rcj, ang, false);
                        cone *= calAtten;
                        double c2 = cone * cone, c4 = c2 * c2;
                        coneSum4 += c4;
                        if (re < 1.6 * rcj && craterRetain > 1e-4) {
                            if (crat == null) crat = new double[32];
                            if (nc < 8) {
                                crat[nc * 4] = c4;
                                crat[nc * 4 + 1] = a * craterDepth(vkey, j, re, ang, 0.8 * rcj * rb / Math.max(1, a)) * calAtten * craterRetain;
                                crat[nc * 4 + 2] = j;
                                nc++;
                            }
                        }
                    }
                    if (j == 0) olderCraterRetain *= smoothstep(0.22, 0.52, r);
                    else if (j == 1) olderCraterRetain *= smoothstep(0.16, 0.38, r);
                    continue;
                }
                double r = dist / rb;
                if (r < 1) {
                    double a = amp * ampScale * subFactor * sz, cone = a * hsShape(r, widen);
                    double ang = Math.atan2(z - cz, x - cx);
                    double shp = craterShape(vkey, j, ang), re = r / shp, rcj = craterRadius(vkey, j);   // 0082 火山口轮廓不规则
                    double craterRetain = j == 0 ? 1.0 : olderCraterRetain;
                    if (re < rcj && !isOcean && craterRetain > 1e-4) {
                        // 0084 陆上锥（含凹形分量）先在口沿高度截平再挖（同岛弧层状火山），被年轻锥掩埋的老锥平滑退化为索马肩脊而不留假平台
                        double shpC = 1 + (shp - 1) * smoothstep(0, 0.6 * rcj, r);
                        double rimH = a * hsShape(Math.min(0.99, rcj * shpC), widen);
                        if (rimH < cone) cone = cone + (rimH - cone) * craterRetain;
                    }
                    if (!isOcean) {
                        cone *= volcanicBarrancos(vkey, j, r, re, rcj, ang, false);
                    }
                    cone *= calAtten;
                    double c2 = cone * cone, c4 = c2 * c2;
                    coneSum4 += c4;
                    if (re < 1.6 * rcj && craterRetain > 1e-4) {   // 含缺口
                        if (crat == null) crat = new double[32];
                        if (nc < 8) { crat[nc * 4] = c4; crat[nc * 4 + 1] = a * craterDepth(vkey, j, re, ang, 0.8 * rcj * rb / Math.max(1, a)) * calAtten * craterRetain; crat[nc * 4 + 2] = j; nc++; }
                    }
                    if (j == 0) olderCraterRetain *= smoothstep(0.22, 0.52, r);
                    else if (j == 1) olderCraterRetain *= smoothstep(0.16, 0.38, r);
                }
            }
        }
        double sum = (coneSum4 > 0.0 ? Math.pow(coneSum4, 0.25) : 0.0)
            + (pedSum4 > 0.0 ? Math.pow(pedSum4, 0.25) : 0.0)
            + calDepSum;
        // 0082 老火山口按本锥 L⁴ 占比挖（≥0.55 全深、≤0.35 不挖），活火山全深——慢速板块叠加复合火山保留主峰口而不乱咬老坑
        for (int k = 0; k < nc; k++) {
            double share = coneSum4 > 1e-18 ? crat[k * 4] / coneSum4 : 0.0;
            int jj = (int) crat[k * 4 + 2];   // 活火山（链上最年轻）不会被盖住，全深
            sum -= crat[k * 4 + 1] * (jj == 0 ? 1.0 : smoothstep(0.35, 0.55, share));
        }
        return sum;
    }

    /** 大洋地幔柱热隆起（Hotspot Swell）热浮力增量（km；仅大洋区域，复用 HS_GRID 缓存与 calGeo 缓存）。 */
    private static double hotspotSwellDbKm(Work w, long seed, double x, double z, double crustBg) {
        double reach = HS_TRAIL * SPEED_MAX * 1.45 + 1400.0;
        int rad = (int) Math.ceil(reach / HS_GRID) + 1;
        long gx0 = (long) Math.floor(x / HS_GRID), gz0 = (long) Math.floor(z / HS_GRID);
        double[][] activeSites;
        long[] activeVkeys;
        int activeN;
        if (rad <= 5) {
            activeN = ensureHotspotGrid(w, seed, gx0, gz0, rad);
            activeSites = w.hsActive[0];
            activeVkeys = w.hsActiveVkey[0];
        } else {
            int cap = (2 * rad + 1) * (2 * rad + 1);
            activeSites = new double[cap][];
            activeVkeys = new long[cap];
            activeN = collectHotspotSites(w, seed, gx0, gz0, rad, activeSites, activeVkeys);
        }
        double bestSw = 0.0;
        for (int si = 0; si < activeN; si++) {
            double[] hsr = activeSites[si];
            long vkey = activeVkeys[si];
            double ox = x - hsr[0], oz = z - hsr[1];
            double siteReach = hsr[3 + 2 * HS_VOLCANOES] + 1500.0;
            if (ox * ox + oz * oz > siteReach * siteReach) continue;
            double ampNorm = hsr[16];
            for (int j = 0; j < HS_VOLCANOES; j++) {
                double cx = hsr[3 + 2 * j], cz = hsr[3 + 2 * j + 1];
                if (Double.isNaN(cx)) break;
                double dec = HS_SWELL_DECAY[j];
                if (dec <= 0.0) continue;
                double t = j / (double) (HS_VOLCANOES - 1);
                double rSw = lerp(1050.0, 1400.0, ampNorm) * (1.0 - 0.18 * t);
                double dx = x - cx, dz = z - cz, d2 = dx * dx + dz * dz;
                if (d2 >= rSw * rSw) continue;
                double cg0 = calGeo(seed, mix(vkey, 0xC6E0L + j), cx, cz)[0];
                if (1.0 - smoothstep(0.30, 0.50, cg0) <= 0.5) continue;
                double sw = dec * bell(Math.sqrt(d2) / rSw) * lerp(0.80, 1.15, ampNorm);
                if (sw > bestSw) bestSw = sw;
            }
        }
        return bestSw * (1.0 - smoothstep(0.15, 0.35, crustBg));
    }

    /** 碰撞极性判据：A 向 B 推进的速度 − B 向 A 推进的速度（板心速度投影到两板中心连线）。 */
    private static double pairPush(double[] a, double[] b) {
        double nx = b[PR_CX] - a[PR_CX], nz = b[PR_CZ] - a[PR_CZ];
        double l = Math.sqrt(nx * nx + nz * nz);
        if (l < 1e-9) return 0;
        nx /= l; nz /= l;
        double avx = -a[PR_OMEGA] * (a[PR_CZ] - a[PR_POLE_Z]), avz = a[PR_OMEGA] * (a[PR_CX] - a[PR_POLE_X]);
        double bvx = -b[PR_OMEGA] * (b[PR_CZ] - b[PR_POLE_Z]), bvz = b[PR_OMEGA] * (b[PR_CX] - b[PR_POLE_X]);
        double asat = plateVelSat(avx, avz), bsat = plateVelSat(bvx, bvz);
        avx *= asat; avz *= asat;
        bvx *= bsat; bvz *= bsat;
        return (avx * nx + avz * nz) + (bvx * nx + bvz * nz);   // pushA − pushB，pushB = −vB·n
    }

    private static final double[] NO_HOTSPOT = {Double.NaN};

    private static double[] plateVelocityIsolated(Work callerW, long seed, double x, double z) {
        Work root = callerW.root;
        boolean was = root.velGuard;
        root.velGuard = true;
        try {
            return plateVelocity(seed, x, z);
        } finally {
            root.velGuard = was;
        }
    }

    /** 0.7.0 判定以 (wx, wz) 为坐标的异板站点 {@code fOther} 相对基准板块是否跨越了汇聚边界（conv > 0.08）。 */
    private static boolean isConvergentCross(
            Work w, long seed, long basePlate, double[] basePr, double wx, double wz, Fine fOther, double[] velBuf) {
        long gx0 = (long) Math.floor(wx / FINE_GRID), gz0 = (long) Math.floor(wz / FINE_GRID);
        Fine fBase = null, fO = null;
        double d2Base = Double.MAX_VALUE, d2O = Double.MAX_VALUE;
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                Fine f = fineSite(w, seed, gx, gz);
                double dx = wx - f.x, dz = wz - f.z;
                double d2 = dx * dx + dz * dz;
                if (f.plate == basePlate && d2 < d2Base) {
                    d2Base = d2;
                    fBase = f;
                } else if (f.plate == fOther.plate && d2 < d2O) {
                    d2O = d2;
                    fO = f;
                }
            }
        }
        double nx, nz;
        if (fBase != null && fO != null) {
            nx = fO.x - fBase.x;
            nz = fO.z - fBase.z;
        } else {
            nx = fOther.pr[PR_CX] - basePr[PR_CX];
            nz = fOther.pr[PR_CZ] - basePr[PR_CZ];
        }
        double nl = Math.sqrt(nx * nx + nz * nz);
        if (nl < 1e-6) return false;
        nx /= nl;
        nz /= nl;
        plateVelForRecord(basePr, wx, wz, velBuf);
        double bx = velBuf[0], bz = velBuf[1];
        plateVelForRecord(fOther.pr, wx, wz, velBuf);
        return (bx - velBuf[0]) * nx + (bz - velBuf[1]) * nz > 0.08;
    }

    /** 0.7.0 热点格点 {x, z, 幅度, cx0..cz5, maxChainDist, ampNorm, headStr, px, pz, ca, sa, rMaj, rMin, lipLim2, validN}；无热点 {NaN}（缓存）。 */
    private static double[] hotspotSite(Work w, long seed, long gx, long gz) {
        long id = mix(mix(seed ^ 0x407590L, gx), gz);
        int slot = (int) (id & (HS_CACHE - 1));
        if (w.hsVal[slot] != null && w.hsKey[slot] == id) return w.hsVal[slot];
        double[] v;
        if (hash01(seed, id, 1) >= HS_PROB) {
            v = NO_HOTSPOT;
        } else {
            double hx = (gx + 0.5 + 0.8 * (hash01(seed, id, 2) - 0.5)) * HS_GRID;
            double hz = (gz + 0.5 + 0.8 * (hash01(seed, id, 3) - 0.5)) * HS_GRID;
            double amp = lerp(0.7, 1.0, hash01(seed, id, 4)) * HS_H;
            v = new double[3 + 2 * HS_VOLCANOES + 11];
            v[0] = hx;
            v[1] = hz;
            v[2] = amp;
            double[] k1 = new double[2], k2 = new double[2], wb = new double[2];
            Fine fHead = nearestFineSite(w, seed, hx, hz);
            long basePlate = fHead.plate;
            double[] basePr = fHead.pr;
            double hStep = (HS_TRAIL / (HS_VOLCANOES - 1)) / 4.0;
            double tx = hx, tz = hz;
            double maxChainDist = 0.0;
            int validN = 0;
            boolean truncated = false;
            for (int j = 0; j < HS_VOLCANOES; j++) {
                double t = j / (double) (HS_VOLCANOES - 1);
                if (j > 0) {
                    warpCoord(seed, tx, tz, wb);
                    for (int sub = 0; sub < 4; sub++) {
                        plateVelForRecord(basePr, wb[0], wb[1], k1);
                        warpCoord(seed, tx + 0.5 * hStep * k1[0], tz + 0.5 * hStep * k1[1], wb);
                        plateVelForRecord(basePr, wb[0], wb[1], k2);
                        tx += hStep * k2[0];
                        tz += hStep * k2[1];
                        warpCoord(seed, tx, tz, wb);
                        Fine fNow = nearestFineSite(w, seed, tx, tz);
                        if (fNow.plate != basePlate && isConvergentCross(w, seed, basePlate, basePr, wb[0], wb[1], fNow, k1)) {
                            truncated = true;
                            break;
                        }
                    }
                }
                if (truncated) {
                    for (int k = j; k < HS_VOLCANOES; k++) {
                        v[3 + 2 * k] = Double.NaN;
                        v[3 + 2 * k + 1] = Double.NaN;
                    }
                    break;
                }
                double cx = tx, cz = tz;
                if (j > 0) {
                    double ddx = tx - hx, ddz = tz - hz;
                    double cdBase = Math.sqrt(ddx * ddx + ddz * ddz);
                    double ux, uz;
                    if (cdBase > 1e-3) {
                        ux = ddx / cdBase;
                        uz = ddz / cdBase;
                    } else {
                        double a0 = 6.2831853 * u01(mix(id, 99L));
                        ux = Math.cos(a0);
                        uz = Math.sin(a0);
                    }
                    double px = -uz, pz = ux;
                    double latAmp = (110.0 + 95.0 * smoothstep(0.0, 1200.0, cdBase)) * (1.0 - 0.15 * t);
                    double latOff = (2.0 * u01(mix(id, 100L + j)) - 1.0) * latAmp;
                    double lonAmp = Math.min(70.0, 0.16 * cdBase);
                    double lonOff = (2.0 * u01(mix(id, 120L + j)) - 1.0) * lonAmp;
                    cx = tx + px * latOff + ux * lonOff;
                    cz = tz + pz * latOff + uz * lonOff;
                    Fine fJit = nearestFineSite(w, seed, cx, cz);
                    if (fJit.plate != basePlate) {
                        warpCoord(seed, cx, cz, wb);
                        if (isConvergentCross(w, seed, basePlate, basePr, wb[0], wb[1], fJit, k1)) {
                            cx = tx;
                            cz = tz;
                        }
                    }
                }
                v[3 + 2 * j] = cx;
                v[3 + 2 * j + 1] = cz;
                validN++;
                double dx = cx - hx, dz = cz - hz;
                double cd = Math.sqrt(dx * dx + dz * dz);
                if (cd > maxChainDist) maxChainDist = cd;
            }
            v[3 + 2 * HS_VOLCANOES] = maxChainDist;
            double ampNorm = clamp01((amp / HS_H - 0.70) / 0.30);
            double headStr = smoothstep(0.10, 0.62, ampNorm);
            double rMaj = lerp(LIP_R_MAJ_MIN, LIP_R_MAJ_MAX, headStr);
            double rMin = lerp(LIP_R_MIN_MIN, LIP_R_MIN_MAX, headStr);
            v[16] = ampNorm;
            v[17] = headStr;
            if (validN >= 3) {
                int last = validN - 1;
                double oxLast = v[3 + 2 * last], ozLast = v[3 + 2 * last + 1];
                double dirX = oxLast - hx, dirZ = ozLast - hz;
                double dirL = Math.sqrt(dirX * dirX + dirZ * dirZ);
                double px = oxLast + (dirL > 200.0 ? 0.16 * dirX : 0.0);
                double pz = ozLast + (dirL > 200.0 ? 0.16 * dirZ : 0.0);
                Fine fLip = nearestFineSite(w, seed, px, pz);
                if (fLip.plate != basePlate) {
                    warpCoord(seed, px, pz, wb);
                    if (isConvergentCross(w, seed, basePlate, basePr, wb[0], wb[1], fLip, k1)) {
                        px = oxLast;
                        pz = ozLast;
                    }
                }
                double lim = 1.55 * rMaj;
                v[18] = px;
                v[19] = pz;
                v[20] = dirL > 1.0 ? dirX / dirL : 1.0;
                v[21] = dirL > 1.0 ? dirZ / dirL : 0.0;
                v[22] = rMaj;
                v[23] = rMin;
                v[24] = headStr > 1e-4 ? lim * lim : 0.0;
            } else {
                v[18] = hx;
                v[19] = hz;
                v[20] = 1.0;
                v[21] = 0.0;
                v[22] = LIP_R_MAJ_MIN;
                v[23] = LIP_R_MIN_MIN;
                v[24] = 0.0;
            }
            v[25] = validN;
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
        double best = PANGAEA_CORE_FLOOR, bestCx = 0, bestCz = 0;
        boolean found = false;
        for (long gz = gz0 - 4; gz <= gz0 + 4; gz++) {
            for (long gx = gx0 - 4; gx <= gx0 + 4; gx++) {
                double[] c = contSite(w, seed, gx, gz);
                if (c.length == 1) continue;
                for (int o = 0; o < c.length; o += LOBE_STRIDE) {
                    if (c[o + 7] != 0) continue;
                    double dx = x - c[o], dz = z - c[o + 1];
                    if (dx * dx + dz * dz >= c[o + 12]) continue;
                    double val = lobeVal(dx, dz, c[o + 2], c[o + 3], c[o + 4], c[o + 5], c[o + 6], c[o + 8]);
                    if (val > best) { best = val; bestCx = c[0]; bestCz = c[1]; found = true; }
                }
            }
        }
        return found ? new double[] {best, bestCx, bestCz} : null;
    }

    /** 古大陆场：max_k(1 − r_k/R_k) + 轮廓扰动；>0 为陆核内。连续（max 与噪声均连续）。 */
    private static double pangaea(Work w, long seed, double x, double z, double shape, boolean needSec) {
        long gx0 = (long) Math.floor(x / PANGAEA_GRID), gz0 = (long) Math.floor(z / PANGAEA_GRID);
        // 下限 PANGAEA_FLOOR：低于它时 f+扰动 必在陆核边缘之外（地壳恒 0），取 max 不改变结果，
        // 却允许按距离下界剪掉远处陆核（椭圆距离 ≥ 0.75×欧氏距离）
        // 32×32 陆核块，64 槽（8×8）直接映射按需懒分配（覆盖极扁长半岛与簇聚位移最远 3.28 格距外伸；块边界紧包剪枝防数组越界）
        int cslot = (((int) gx0 & 7) << 3) | ((int) gz0 & 7);
        ContBlock blk = w.cblk[cslot];
        if (blk == null) {
            blk = new ContBlock();
            w.cblk[cslot] = blk;
        }
        if (!blk.valid || blk.seed != seed || blk.gx0 != gx0 || blk.gz0 != gz0) {
            double[] tmp = w.cblkTmp;
            long[] cidTmp = w.cblkCidTmp;
            int bn = 0;
            double bx0 = gx0 * PANGAEA_GRID, bx1 = bx0 + PANGAEA_GRID;
            double bz0 = gz0 * PANGAEA_GRID, bz1 = bz0 + PANGAEA_GRID;
            double hbw = 0.5 * PANGAEA_GRID, bcx = bx0 + hbw, bcz = bz0 + hbw;
            for (long gz = gz0 - 4; gz <= gz0 + 4; gz++) {
                for (long gx = gx0 - 4; gx <= gx0 + 4; gx++) {
                    double[] c = contSite(w, seed, gx, gz);
                    if (c.length == 1) continue;
                    long cid = mix(mix(seed ^ 0xC4A704L, gx), gz);
                    for (int o = 0; o < c.length; o += LOBE_STRIDE) {   // 瓣连续存放 + 预计算倒数与单调收尖旋转椭圆裁剪
                        double reach2 = c[o + 11];
                        double bdx = Math.max(0.0, Math.max(bx0 - c[o], c[o] - bx1));
                        double bdz = Math.max(0.0, Math.max(bz0 - c[o + 1], c[o + 1] - bz1));
                        if (bdx * bdx + bdz * bdz >= reach2) continue;
                        double lr = c[o + 2], cs = c[o + 3], sn = c[o + 4], el = c[o + 5], tk = c[o + 6], rref = c[o + 8], ps = c[o + 9], qm = c[o + 10];
                        int lobeType = (int) Math.round(c[o + 7]);
                        boolean isSpecial = lobeType != 0;
                        double invR = 1.0 / lr, invEl = 1.0 / el, elRref = lr * el / rref;
                        double qMaxR = qm * lr, qMaxR2 = qMaxR * qMaxR * 1.000002;
                        double csum = (Math.abs(cs) + Math.abs(sn)) * (1.0 + 1e-6);
                        double dxC = bcx - c[o], dzC = bcz - c[o + 1];
                        double uC = (dxC * cs + dzC * sn) * el;
                        double duMax = hbw * csum * el + 1e-6;
                        double uMinAbs = Math.max(0.0, Math.abs(uC) - duMax);
                        double perpC = -dxC * sn + dzC * cs;
                        double perpMinAbs = Math.max(0.0, Math.abs(perpC) - (hbw * csum + 1e-6));
                        double vScale, qMaxR2Sub;
                        if (tk > 0.0) {
                            double tLo = (uC - duMax) * invR;
                            double wfMax = 1.0 - tk * tLo / Math.sqrt(1.0 + tLo * tLo);
                            vScale = invEl / wfMax;
                            if (isSpecial) {
                                qMaxR2Sub = qMaxR2;
                            } else {
                                double tHi = (uC + duMax) * invR;
                                double wfMin = 1.0 - tk * tHi / Math.sqrt(1.0 + tHi * tHi);
                                double m0Min = elRref * wfMin;
                                double mMinSub = Math.sqrt(m0Min * m0Min + LOBE_M_MIN * LOBE_M_MIN);
                                double qMaxSub = 1.0 - LOBE_KINK / mMinSub + (LOBE_KINK - PANGAEA_FLOOR + SOFT_PANGAEA);
                                double qMaxRSub = qMaxSub * lr;
                                qMaxR2Sub = qMaxRSub * qMaxRSub * 1.000002;
                            }
                        } else {
                            vScale = invEl;
                            qMaxR2Sub = qMaxR2;
                        }
                        double vMin = perpMinAbs * vScale;
                        if (uMinAbs * uMinAbs + vMin * vMin >= qMaxR2Sub * 1.00001) continue;
                        int off = bn * CBLK_STRIDE;
                        tmp[off] = c[o]; tmp[off + 1] = c[o + 1]; tmp[off + 2] = reach2;
                        tmp[off + 3] = cs; tmp[off + 4] = sn; tmp[off + 5] = el;
                        tmp[off + 6] = lr; tmp[off + 7] = ps; tmp[off + 8] = qMaxR2;
                        tmp[off + 9] = invR; tmp[off + 10] = tk; tmp[off + 11] = invEl;
                        tmp[off + 12] = lobeType == 1 ? -1.0 : (lobeType == 2 ? -2.0 : elRref);
                        tmp[off + 13] = qm;
                        cidTmp[bn] = cid;
                        bn++;
                    }
                }
            }
            blk.n = bn;
            blk.data = bn == 0 ? EMPTY_SUB_DATA : java.util.Arrays.copyOf(tmp, bn * CBLK_STRIDE);
            blk.cratonIds = bn == 0 ? EMPTY_LONG_DATA : java.util.Arrays.copyOf(cidTmp, bn);
            blk.seed = seed;
            blk.gx0 = gx0;
            blk.gz0 = gz0;
            java.util.Arrays.fill(blk.sub, null);
            java.util.Arrays.fill(blk.subCratonIds, null);
            blk.valid = true;
        }
        // 两遍：先硬最大，再按 SOFT_PANGAEA 宽度软化（瓣交界处海岸/陆坡不留折痕）；仅异源 cratonId 竞争 secOther
        double best = PANGAEA_FLOOR, secOther = PANGAEA_FLOOR;
        long bestCid = 0L;
        boolean hasBest = false;
        int nv = 0;
        double sea = 0, microVal = 0;
        double swq = PANGAEA_GRID / SUB;
        int qsx = (int) Math.min(SUB - 1, Math.max(0, Math.floor((x - blk.gx0 * PANGAEA_GRID) / swq)));
        int qsz = (int) Math.min(SUB - 1, Math.max(0, Math.floor((z - blk.gz0 * PANGAEA_GRID) / swq)));
        int qs = qsz * SUB + qsx;
        double[] sub = blk.sub[qs];
        if (sub == null) {
            // 子格紧凑列表：圆盘剪枝 + 单调收尖旋转椭圆边界剪枝 + 异源克拉通瓣值上下界静态支配剪枝
            double rx0 = blk.gx0 * PANGAEA_GRID + qsx * swq, rz0 = blk.gz0 * PANGAEA_GRID + qsz * swq;
            double hsw = 0.5 * swq, mcx = rx0 + hsw, mcz = rz0 + hsw;
            double[] bd = blk.data, stmp = w.subTmp;
            long[] bcid = blk.cratonIds, scidTmp = w.subCidTmp;
            int cnt = 0;
            double top1Min = PANGAEA_FLOOR, top2OtherMin = PANGAEA_FLOOR;
            long top1Cid = 0L;
            boolean hasTop1 = false;
            for (int o = 0, bi = 0, oEnd = blk.n * CBLK_STRIDE; o < oEnd; o += CBLK_STRIDE, bi++) {
                double lx = bd[o], lz = bd[o + 1];
                double ddx = Math.max(0, Math.max(rx0 - lx, lx - (rx0 + swq)));
                double ddz = Math.max(0, Math.max(rz0 - lz, lz - (rz0 + swq)));
                if (ddx * ddx + ddz * ddz >= bd[o + 2]) continue;
                double cs = bd[o + 3], sn = bd[o + 4], el = bd[o + 5], lr = bd[o + 6];
                double qMaxR2 = bd[o + 8], invR = bd[o + 9], tk = bd[o + 10], invEl = bd[o + 11], elRref = bd[o + 12];
                boolean isSea = elRref < 0.0;
                double csum = (Math.abs(cs) + Math.abs(sn)) * (1.0 + 1e-6);
                double dxC = mcx - lx, dzC = mcz - lz;
                double uC = (dxC * cs + dzC * sn) * el;
                double duMax = hsw * csum * el + 1e-6;
                double uMinAbs = Math.max(0.0, Math.abs(uC) - duMax);
                double perpC = -dxC * sn + dzC * cs;
                double perpMinAbs = Math.max(0.0, Math.abs(perpC) - (hsw * csum + 1e-6));
                double wfMax, wfMin, vScale, qMaxR2Sub;
                if (tk > 0.0) {
                    double tLo = (uC - duMax) * invR;
                    wfMax = 1.0 - tk * tLo / Math.sqrt(1.0 + tLo * tLo);
                    vScale = invEl / wfMax;
                    double tHi = (uC + duMax) * invR;
                    wfMin = 1.0 - tk * tHi / Math.sqrt(1.0 + tHi * tHi);
                    if (isSea) {
                        qMaxR2Sub = qMaxR2;
                    } else {
                        double m0Min = elRref * wfMin;
                        double mMinSub = Math.sqrt(m0Min * m0Min + LOBE_M_MIN * LOBE_M_MIN);
                        double qMaxSub = 1.0 - LOBE_KINK / mMinSub + (LOBE_KINK - PANGAEA_FLOOR + SOFT_PANGAEA);
                        double qMaxRSub = qMaxSub * lr;
                        qMaxR2Sub = qMaxRSub * qMaxRSub * 1.000002;
                    }
                } else {
                    wfMax = 1.0;
                    wfMin = 1.0;
                    vScale = invEl;
                    qMaxR2Sub = qMaxR2;
                }
                double vMin = perpMinAbs * vScale;
                if (uMinAbs * uMinAbs + vMin * vMin >= qMaxR2Sub * 1.00001) continue;
                int soff = cnt * SUB_STRIDE;
                System.arraycopy(bd, o, stmp, soff, CBLK_STRIDE);
                scidTmp[cnt] = bcid[bi];
                if (isSea) {
                    stmp[soff + 14] = Double.POSITIVE_INFINITY;
                } else {
                    double uMaxAbs = Math.abs(uC) + duMax;
                    double perpMaxAbs = Math.abs(perpC) + (hsw * csum + 1e-6);
                    double qMin = Math.sqrt(uMinAbs * uMinAbs + vMin * vMin) * invR;
                    double vMax = perpMaxAbs * (invEl / wfMin);
                    double qMax = Math.sqrt(uMaxAbs * uMaxAbs + vMax * vMax) * invR;
                    double m0Min = elRref * wfMin, m0Max = elRref * wfMax;
                    double mMin = Math.sqrt(m0Min * m0Min + LOBE_M_MIN * LOBE_M_MIN);
                    double mMax = Math.sqrt(m0Max * m0Max + LOBE_M_MIN * LOBE_M_MIN);
                    double maxA = qMin <= 1.0 ? mMax * (1.0 - qMin) : mMin * (1.0 - qMin);
                    double minA = qMax <= 1.0 ? mMin * (1.0 - qMax) : mMax * (1.0 - qMax);
                    double u1Max = qMin < 1.0 ? 1.0 - qMin : 0.0;
                    double maxB = (qMin < 1.0 && mMin < 1.0) ? (1.0 - Math.max(0.35, mMin)) * smoothstep(0.35, 0.6, mMax) * u1Max * u1Max * u1Max : 0.0;
                    double minB = (qMin < 1.0 && mMax > 1.0) ? (1.0 - mMax) * u1Max * u1Max * u1Max : 0.0;
                    double val0Max = maxA + maxB, val0Min = minA + minB;
                    double kinkMax = LOBE_KINK - (qMin - (1.0 - LOBE_KINK / mMin));
                    double kinkMin = LOBE_KINK - (qMax - (1.0 - LOBE_KINK / mMax));
                    double maxValSub = (val0Max < LOBE_KINK ? kinkMax : val0Max) + 1e-6;
                    double minValSub = (val0Min >= LOBE_KINK ? val0Min : Math.min(val0Min, kinkMin)) - 1e-6;
                    stmp[soff + 14] = maxValSub;
                    long cid = scidTmp[cnt];
                    if (!hasTop1) {
                        hasTop1 = true;
                        top1Cid = cid;
                        top1Min = minValSub;
                    } else if (cid == top1Cid) {
                        if (minValSub > top1Min) top1Min = minValSub;
                    } else if (minValSub > top1Min) {
                        top2OtherMin = top1Min;
                        top1Min = minValSub;
                        top1Cid = cid;
                    } else if (minValSub > top2OtherMin) {
                        top2OtherMin = minValSub;
                    }
                }
                cnt++;
            }
            double subCut = (hasTop1 ? Math.min(top2OtherMin, top1Min - SOFT_PANGAEA) : PANGAEA_FLOOR) - 1e-6;
            if (cnt > 1 && subCut > PANGAEA_FLOOR - SOFT_PANGAEA) {
                int keep = 0;
                for (int i = 0; i < cnt; i++) {
                    int soff = i * SUB_STRIDE;
                    double elR = stmp[soff + 12];
                    if (elR < 0.0 || stmp[soff + 14] >= subCut) {
                        if (keep != i) {
                            System.arraycopy(stmp, soff, stmp, keep * SUB_STRIDE, SUB_STRIDE);
                            scidTmp[keep] = scidTmp[i];
                        }
                        keep++;
                    }
                }
                cnt = keep;
            }
            long[] subCids;
            if (cnt == 0) {
                sub = EMPTY_SUB_DATA;
                subCids = EMPTY_LONG_DATA;
            } else {
                int[] ord = w.subOrd;
                for (int i = 0; i < cnt; i++) {
                    double mv = stmp[i * SUB_STRIDE + 14];
                    int j = i;
                    while (j > 0 && stmp[ord[j - 1] * SUB_STRIDE + 14] < mv) {
                        ord[j] = ord[j - 1];
                        j--;
                    }
                    ord[j] = i;
                }
                sub = new double[cnt * SUB_STRIDE];
                subCids = new long[cnt];
                for (int i = 0; i < cnt; i++) {
                    System.arraycopy(stmp, ord[i] * SUB_STRIDE, sub, i * SUB_STRIDE, SUB_STRIDE);
                    subCids[i] = scidTmp[ord[i]];
                }
            }
            blk.sub[qs] = sub;
            blk.subCratonIds[qs] = subCids;
        }
        long[] subCid = blk.subCratonIds[qs];
        double cut = PANGAEA_FLOOR - SOFT_PANGAEA;
        for (int o = 0, oi = 0, oEnd = sub.length; o < oEnd; o += SUB_STRIDE, oi++) {
            if (sub[o + 14] < cut) break;
            if (!needSec && sub[o + 12] < -1.5) continue;
            double dx = x - sub[o], dz = z - sub[o + 1];
            if (dx * dx + dz * dz >= sub[o + 2]) continue;
            double cs = sub[o + 3], sn = sub[o + 4], el = sub[o + 5], lr = sub[o + 6];
            double u = (dx * cs + dz * sn) * el;
            double perp = -dx * sn + dz * cs;
            double vLower = perp * sub[o + 7];
            double qMaxR2 = sub[o + 8];
            if (u * u + vLower * vLower >= qMaxR2) continue;
            double invR = sub[o + 9], tk = sub[o + 10], invEl = sub[o + 11];
            double wf = 1.0, v;
            if (tk > 0.0) {
                double t = u * invR;
                wf = 1.0 - tk * t / Math.sqrt(1.0 + t * t);
                v = (perp * invEl) / wf;
            } else {
                v = perp * invEl;
            }
            double q2 = u * u + v * v;
            if (tk > 0.0 && q2 >= qMaxR2) continue;
            double elRref = sub[o + 12];
            if (elRref < 0.0) {   // 内海(-1)或离岸沉没微陆块(-2)
                if (q2 < lr * lr * 1.000002) {
                    double q = Math.sqrt(q2) * invR;
                    if (q < 1.0) {
                        if (elRref > -1.5) sea += SEA_DEPTH * bell(q);
                        else {
                            double mv = 1.0 - q;
                            if (mv > microVal) microVal = mv;
                        }
                    }
                }
                continue;
            }
            double m0 = elRref * wf;
            if (tk > 0.0) {
                double qLim = (1.0 - LOBE_KINK / Math.max(m0, LOBE_M_MIN) + (LOBE_KINK - PANGAEA_FLOOR + SOFT_PANGAEA)) * lr;
                if (q2 >= qLim * qLim * 1.000002) continue;
            }
            double q = Math.sqrt(q2) * invR;
            if (q >= sub[o + 13] + 1e-9) continue;
            double m = Math.sqrt(m0 * m0 + LOBE_M_MIN * LOBE_M_MIN);
            double val = m * (1 - q);
            if (q < 1) {
                double u1 = 1 - q;
                val += (1 - m) * smoothstep(0.35, 0.6, m) * u1 * u1 * u1;
            }
            if (val < LOBE_KINK) val = LOBE_KINK - (q - (1 - LOBE_KINK / m));
            if (val > PANGAEA_FLOOR - SOFT_PANGAEA) {
                w.lobeV[nv++] = val;
                long cid = subCid[oi];
                if (!hasBest) {
                    hasBest = true;
                    best = val;
                    bestCid = cid;
                    cut = needSec ? Math.min(secOther, best - SOFT_PANGAEA) : (best - SOFT_PANGAEA);
                } else if (cid == bestCid) {
                    if (val > best) {
                        best = val;
                        cut = needSec ? Math.min(secOther, best - SOFT_PANGAEA) : (best - SOFT_PANGAEA);
                    }
                } else {
                    if (val > best) {
                        secOther = best;
                        best = val;
                        bestCid = cid;
                        cut = needSec ? Math.min(secOther, best - SOFT_PANGAEA) : (best - SOFT_PANGAEA);
                    } else if (val > secOther) {
                        secOther = val;
                        if (needSec) cut = Math.min(secOther, best - SOFT_PANGAEA);
                    }
                }
            }
        }
        w.lastMicro = microVal;
        if (nv == 0) {
            w.lastGap = 0;
            w.lastSec = PANGAEA_FLOOR;
            return PANGAEA_FLOOR - sea + shape;
        }
        if (nv == 1) {
            w.lastGap = best - secOther;
            w.lastSec = secOther;
            return best + SOFT_PANGAEA * softTerm(Math.abs(w.lobeV[0] - PANGAEA_FLOOR), SOFT_PANGAEA) / 6 - sea + shape;
        }
        double sp = softTerm(best - PANGAEA_FLOOR, SOFT_PANGAEA);
        for (int i = 0; i < nv; i++) {
            sp += softTerm(best - w.lobeV[i], SOFT_PANGAEA);
        }
        w.lastGap = best - secOther;
        w.lastSec = secOther;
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
    private static double foldWave(long seed, double wx, double wz, double t, double[] dOut, double[] sc) {
        dOut[0] = 0;
        double phase = FOLD_PHASE_VAR * noise(seed ^ 0xF01D1L, wx, wz, FOLD_PHASE_WL, 2)
                     + 0.45 * noise(seed ^ 0xF01D3L, wx, wz, 800, 2);
        double plunge = smoothstep(-0.10, 0.25, noise(seed ^ 0xF01D2L, wx, wz, FOLD_PLUNGE_WL, 2));
        if (plunge <= 0) return 0;
        double tw = t + 60 * noise(seed ^ 0xF01D4L, wx, wz, 600, 2);
        double u = tw / FOLD_WL + phase;
        sinCosP(2 * Math.PI * u, sc);
        double r = 0.5 + 0.5 * sc[1];
        // 背斜分段：脊序号 k（槽底处 r=0，序号在此切换不留痕）
        long k = (long) Math.floor(u + 0.5);
        double amp = 0.84 + 0.16 * hash01(seed, k, 0xF01D7L);
        // 分段用按脊序号换种子的二维噪声（λ350）——首版用沿走向坐标 along = −wx·nz + wz·nx，远坐标（~10⁶）处法向微变即让 along 大跳、
        // 分段相位乱跳成单格 19 格的墙（构造探针远坐标窗 3831 对）
        double whale = 0.65 + 0.35 * smoothstep(-0.2, 0.3, noise(mix(seed ^ 0xF01D5L, k), wx, wz, 350, 2));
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
    private static double erosionGullies(Work w, long seed, double x, double z, double gx, double gz,
                                         double fallC, double fallS, double env) {
        double h = 0, L = ERO_WL, amp = ERO_SHARE * env, capDecay = 1;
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
            double jh = 0.5 * ERO_JITTER * L;   // 格点在格内的最大偏移
            double invL = 1.0 / L, invR2 = 1.0 / R2, span = R + jh + 1e-6;
            double jScale = ERO_JITTER * (1.0 / (1 << 26)) * L, jOff = (0.5 - 0.5 * ERO_JITTER) * L;
            double[] ecx = w.eroCx[o], ecz = w.eroCz[o];
            if (!w.eroValid[o] || w.eroSeed[o] != seed || w.eroGx0[o] != gx0 || w.eroGz0[o] != gz0) {
                long os = mix(seed ^ 0xE705AL, o);
                int idx = 0;
                for (long jj = gz0 - 2; jj <= gz0 + 2; jj++) {
                    double czBase = jj * L + jOff;
                    for (long ii = gx0 - 2; ii <= gx0 + 2; ii++) {
                        long hv = mix(mix(os, ii), jj);   // 一次混合出两个抖动（高/低 26 位）
                        ecx[idx] = ii * L + jOff + ((hv >>> 38) & 0x3FFFFFF) * jScale;
                        ecz[idx] = czBase + ((hv >>> 6) & 0x3FFFFFF) * jScale;
                        idx++;
                    }
                }
                w.eroSeed[o] = seed;
                w.eroGx0[o] = gx0;
                w.eroGz0[o] = gz0;
                w.eroValid[o] = true;
            }
            long jLo = Math.max(gz0 - 2, (long) Math.ceil((z - span) * invL - 0.5));
            long jHi = Math.min(gz0 + 2, (long) Math.floor((z + span) * invL - 0.5));
            for (long j = jLo; j <= jHi; j++) {
                // 包围盒剔除：格点可能落在 [格心 ± jh] 内，盒到查询点距离 ≥ R 的格子不可能进核（结果不变）
                double bz = Math.max(0, Math.abs(z - (j + 0.5) * L) - jh);
                if (bz >= R) continue;
                double remR2 = R2 - bz * bz;
                double bxSpan = Math.sqrt(remR2) + jh + 1e-6;
                long iLo = Math.max(gx0 - 2, (long) Math.ceil((x - bxSpan) * invL - 0.5));
                long iHi = Math.min(gx0 + 2, (long) Math.floor((x + bxSpan) * invL - 0.5));
                int row = (int) (j - gz0 + 2) * 5;
                for (long i = iLo; i <= iHi; i++) {
                    int idx = row + (int) (i - gx0 + 2);
                    double qx = x - ecx[idx], qz = z - ecz[idx];
                    double q2 = qx * qx + qz * qz;
                    if (q2 >= R2) continue;
                    double r2 = q2 * invR2;
                    double u = 1 - r2;
                    double wgt = u * u * u;
                    double ph = (qx * px + qz * pz) * invL;
                    ph -= Math.floor(ph + 0.5);
                    double hh = Math.PI * ph, h2 = hh * hh;
                    double sv = hh * (1.0 - h2 * (1.0 / 6.0) * (1.0 - h2 * (1.0 / 20.0) * (1.0 - h2 * (1.0 / 42.0) * (1.0 - h2 * (1.0 / 72.0) * (1.0 - h2 * (1.0 / 110.0))))));
                    double cv = 1.0 - h2 * 0.5 * (1.0 - h2 * (1.0 / 12.0) * (1.0 - h2 * (1.0 / 30.0) * (1.0 - h2 * (1.0 / 56.0) * (1.0 - h2 * (1.0 / 90.0) * (1.0 - h2 * (1.0 / 132.0))))));
                    C += wgt * (cv * cv - sv * sv);
                    S += wgt * (2.0 * sv * cv);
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

    private static final double TWO_PI = 2.0 * Math.PI, INV_TWO_PI = 1.0 / TWO_PI;

    /** sin/cos：约化到 [−π, π]，再用半角 [−π/2, π/2] 上的泰勒多项式（误差 ~1e-9）+ 倍角公式。 */
    private static void sinCosP(double t, double[] out) {
        t -= TWO_PI * Math.floor(t * INV_TWO_PI + 0.5);
        double hh = 0.5 * t, h2 = hh * hh;
        double s = hh * (1.0 - h2 * (1.0 / 6.0) * (1.0 - h2 * (1.0 / 20.0) * (1.0 - h2 * (1.0 / 42.0) * (1.0 - h2 * (1.0 / 72.0) * (1.0 - h2 * (1.0 / 110.0))))));
        double c = 1.0 - h2 * 0.5 * (1.0 - h2 * (1.0 / 12.0) * (1.0 - h2 * (1.0 / 30.0) * (1.0 - h2 * (1.0 / 56.0) * (1.0 - h2 * (1.0 / 90.0) * (1.0 - h2 * (1.0 / 132.0))))));
        out[0] = 2.0 * s * c;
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

    /** 活跃造山带中尺度尖峰-刃脊-深鞍场 ∈ [0, 1]（均值 ~0.44）：C∞ 软尖脊平方形成"顶锐麓缓"凹形峰锥，叠加脊交角峰项避免长蚯蚓脊。 */
    private static double alpinePeakField(long seed, double x, double z) {
        double wx = x + 75.0 * noise(seed ^ 0xA1B21L, x, z, 820.0, 2);
        double wz = z + 75.0 * noise(seed ^ 0xA1B22L, x, z, 820.0, 2);
        double c0 = softRidgedOct(seed ^ 0xA1B30L, wx, wz, 500.0, 0, 0.20);
        double c1 = softRidgedOct(seed ^ 0xA1B31L, wx, wz, 270.0, 1, 0.23);
        double c2 = softRidgedOct(seed ^ 0xA1B32L, wx, wz, 160.0, 2, 0.27);
        double sum = 0.68 * c0 + 0.27 * c1 + 0.05 * c2;
        double horn = c0 * c1;
        return clamp01(0.78 * sum + 0.22 * horn);
    }

    private static double softRidgedOct(long os, double x, double z, double wl, int oct, double eps) {
        double ca = OCT_COS[oct], sa = OCT_SIN[oct];
        double rx = x * ca - z * sa, rz = x * sa + z * ca;
        double v = perlin(os, rx, rz, wl) * 1.22;
        double r = 1.0 - Math.sqrt(v * v + eps * eps) + eps;
        if (r <= 0.0) return 0.0;
        if (r > 1.0) r = 1.0;
        return r * (0.28 + 0.72 * r);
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

    private static double collOrogenProfileScaled(double s, double cCenter, double wScale) {
        double wOut = COLL_W_OUT * wScale, wIn = COLL_W_IN * wScale;
        double fOut = 1650.0 * wScale, fIn = 2700.0 * wScale;
        return 0.84 * asymBell(s, cCenter, wOut, wIn)
             + 0.16 * asymBell(s, cCenter + 120.0 * wScale, fOut, fIn);
    }

    private static double collOrogenProfileDScaled(double s, double cCenter, double wScale) {
        double wOut = COLL_W_OUT * wScale, wIn = COLL_W_IN * wScale;
        double fOut = 1650.0 * wScale, fIn = 2700.0 * wScale;
        return 0.84 * dirBellD(s, cCenter, wOut, wIn)
             + 0.16 * dirBellD(s, cCenter + 120.0 * wScale, fOut, fIn);
    }

    /** 碰撞造山带双层包络（中心山脉 + 宽广山麓缓坡裙），消除单钟形外围陡降。 */
    private static double collOrogenProfile(double s) {
        return collOrogenProfileScaled(s, COLL_CENTER, 1.0);
    }

    private static double collOrogenProfileD(double s) {
        return collOrogenProfileDScaled(s, COLL_CENTER, 1.0);
    }

    /** 安第斯俯冲山系双层包络（核心海岸山脉 + 次安第斯山麓缓坡裙）。 */
    private static double andesOrogenProfile(double s) {
        return (1.0 - ANDES_FOOT_SHARE) * asymBell(s, ANDES_CENTER, ANDES_W_OUT, ANDES_W_IN)
             + ANDES_FOOT_SHARE * asymBell(s, ANDES_CENTER + 180.0, ANDES_FOOT_OUT, ANDES_FOOT_IN);
    }

    private static double andesOrogenProfileD(double s) {
        return (1.0 - ANDES_FOOT_SHARE) * dirBellD(s, ANDES_CENTER, ANDES_W_OUT, ANDES_W_IN)
             + ANDES_FOOT_SHARE * dirBellD(s, ANDES_CENTER + 180.0, ANDES_FOOT_OUT, ANDES_FOOT_IN);
    }

    /** 碰撞山脉两侧陆壳门控：远离板界时改读回溯跨界的平滑对侧陆壳，防止古海岸边缘把半山腰腰斩成假断崖。 */
    private static double collWeight(Work w, long seed, int ia, int ib, double cA, double cB,
            double wx, double wz, double nx, double nz, int side, double s, double collGate, double sw, double fOpp300) {
        boolean isA = (side == 0) == (s >= 0.0);
        double cLocal = isA ? cA : cB;
        if (collGate * sw * cLocal <= 0.0) return 0.0;
        double cOppLocal = isA ? cB : cA;
        double absS = Math.abs(s);
        if (absS <= 220.0 || absS >= 3900.0) return collGate * sw * cLocal * cOppLocal;
        double cOppBack;
        if (!Double.isNaN(fOpp300)) {
            cOppBack = smoothstep(0.20, 0.75, smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, fOpp300));
        } else {
            int oppIdx = isA ? ib : ia;
            double distBack = absS + 300.0;
            double maxDelta = 0.0026 * distBack;
            double fHere = w.fRaw[oppIdx];
            if (fHere - maxDelta >= 0.06) {
                cOppBack = 1.0;
            } else if (fHere + maxDelta <= -0.07) {
                cOppBack = 0.0;
            } else {
                double sg = isA ? 1.0 : -1.0;
                double bx = wx + sg * nx * distBack, bz = wz + sg * nz * distBack;
                cOppBack = smoothstep(0.20, 0.75, crustAt(w, seed, oppIdx, bx, bz, 0.0));
            }
        }
        double bBack = smoothstep(220.0, 650.0, absS);
        return collGate * sw * cLocal * (cOppLocal + (cOppBack - cOppLocal) * bBack);
    }

    /** 陆上岛弧层状火山双段剖面：外围宽缓火山碎屑裙 + 中心渐陡火锥。 */
    private static double landArcCone(double q) {
        double qc = q / 0.78;
        return (qc < 1.0 ? 0.62 * Math.pow(1.0 - qc, 1.65) : 0.0) + 0.38 * bell(q);
    }

    /** 大陆裂谷玄武岩盾状火山剖面（宽缓玄武岩熔岩盾）。 */
    private static double riftBasaltCone(double q) {
        return 0.55 * bell(q) + 0.45 * Math.pow(Math.max(0.0, 1.0 - q), 1.5);
    }

    private static double smoothstep(double a, double b, double t) {
        double x = clamp01((t - a) / (b - a));
        return x * x * (3.0 - 2.0 * x);
    }

    // ===== 值噪声基元 =====

    private static double noise(long seed, double x, double z, double baseWavelength, int octaves) {
        double sum = 0, amp = 1, norm = 0, invWl = 1.0 / baseWavelength;
        for (int o = 0; o < octaves; o++) {
            sum += amp * noise1Inv(mix(seed, 7777L + o), x, z, invWl);
            norm += amp;
            amp *= 0.55;
            invWl *= 2.0;
        }
        return sum / norm;
    }

    /** 单倍频值噪声 ∈ [−1,1]（五次平滑插值 → C2，坡度无折痕）。 */
    private static double noise1(long os, double x, double z, double wl) {
        return noise1Inv(os, x, z, 1.0 / wl);
    }

    private static double noise1Inv(long os, double x, double z, double invWl) {
        double xw = x * invWl, zw = z * invWl;
        double gx = Math.floor(xw), gz = Math.floor(zw);
        double fx = quintic(xw - gx), fz = quintic(zw - gz);
        long ix = (long) gx, iz = (long) gz;
        double v00 = lat01(os, ix, iz), v10 = lat01(os, ix + 1, iz);
        double v01 = lat01(os, ix, iz + 1), v11 = lat01(os, ix + 1, iz + 1);
        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz) * 2.0 - 1.0;
    }

    /** 梯度（Perlin）噪声 ∈ ~[−1,1]：零等值线不规则（值噪声的零线是方形蚯蚓环）。 */
    private static double perlin(long os, double x, double z, double wl) {
        return perlinInv(os, x, z, 1.0 / wl);
    }

    private static double perlinInv(long os, double x, double z, double invWl) {
        double px = x * invWl, pz = z * invWl;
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
        double sum = 0, amp = 1, invWl = 1.0 / wl;
        for (int o = 0; o < octaves; o++) {
            sum += amp * perlinInv(mix(seed, 9191L + o), x, z, invWl);
            amp *= persist;
            invWl *= 2.0;
        }
        return sum;
    }

    private static double perlinFbm(long seed, double x, double z, double wl, int octaves) {
        double sum = 0, amp = 1, norm = 0, invWl = 1.0 / wl;
        for (int o = 0; o < octaves; o++) {
            sum += amp * perlinInv(mix(seed, 9191L + o), x, z, invWl);
            norm += amp;
            amp *= 0.5;
            invWl *= 2.0;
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

    /** 热点火山链第 j 座相对初生峰高的下沉剩余系数 (1 - HS_SUBSIDE * t^1.15)，供平顶海山历史波切校验。 */
    public static double hotspotSubsideFactor(int j) {
        double t = Math.max(0.0, Math.min(1.0, j / (double) (HS_VOLCANOES - 1)));
        return 1.0 - HS_SUBSIDE * Math.pow(t, 1.15);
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
        return plateVelocity(requireSeed(), x, z);
    }

    private static double[] plateVelocity(long seed, double x, double z) {
        Diag d = new Diag();
        d.mode = 1;
        eval(seed, x, z, d, false);
        return new double[] {d.vbx, d.vbz};
    }

    public static double[][] volcanoChain(long gx, long gz) {
        State st = requireState();
        long seed = st.seed;
        long k = mix(mix(seed ^ 0x7017CL, gx), gz);
        double[][] v = st.volcSites.get(k);
        if (v != null) return v;
        double[] hsr = hotspotSite(WORK.get(), seed, gx, gz);
        if (hsr.length == 1) {
            v = new double[0][];
        } else {
            int validN = (int) hsr[25];
            v = new double[validN][];
            for (int j = 0; j < validN; j++) {
                double t = j / (double) (HS_VOLCANOES - 1);
                double cx = hsr[3 + 2 * j], cz = hsr[3 + 2 * j + 1];
                double[] cg = calGeo(seed, mix(k, 0xC6E0L + j), cx, cz);
                boolean ocean = 1.0 - smoothstep(0.30, 0.50, cg[0]) > 0.5;
                double widen = ocean ? 1.0 : HS_LAND_WIDEN, sz = volcSize(k, j);
                double peak = hsr[2] * hotspotSubsideFactor(j) * (ocean ? 1 : HS_LAND_AMP) * sz;
                int ck = !ocean ? calderaKindFromGeo(k, cg) : -1;   // 0124/0.7.0 陆上热点按序列依次成破火山口与流纹岩台地
                boolean cal = ck >= 0;
                v[j] = new double[] {cx, cz, HS_R * widen * (1 - 0.3 * t) * Math.sqrt(sz) * (cal ? CAL_W : 1), peak * (cal ? CAL_H : 1), j, ocean ? 1 : 0, (int) k, cal ? 2 : 0, ck, 0.0, (int) (k >>> 32)};
            }
        }
        if (st.volcSites.size() > 50_000) st.volcSites.clear();
        st.volcSites.put(k, v);
        return v;
    }

    /**
     * 0082 覆盖 (x,z) 的火山（中心距 &lt; 1.35 倍底半径）里归一距离最小的一座：
     * {中心 x, z, 底半径, 峰高, j（0 活 / 1–2 死 / ≥3 老）, 洋上, 键低32位, 类型（0 热点 / 1 岛弧层状 / 2 破火山口）, 破火山口类型, 归一距离, 键高32位}；无 null。
     */
    public static double[] volcanoAt(double x, double z) {
        double[] best = null;
        double bq = 1.35;
        for (double[] vo : volcanoCandidates(x, z)) {
            double dx = x - vo[0], dz = z - vo[1];
            double q = Math.sqrt(dx * dx + dz * dz) / vo[2];
            if (q < bq) { bq = q; best = vo; }
        }
        if (best == null) return null;
        double[] r = java.util.Arrays.copyOf(best, Math.max(10, best.length));
        r[9] = bq;   // 0124 第 8 位是破火山口类型，归一距离挪到第 9 位
        return r;
    }

    private static final class VMemo {
        long epoch = 0L;
        final long[] keys = new long[64];
        final double[][][] lists = new double[64][][];
    }
    private static final ThreadLocal<VMemo> VMEMO = ThreadLocal.withInitial(VMemo::new);

    /**
     * 0082 (x,z) 所在 1000 格格子可能覆盖到的全部火山候选（热点链 ±2 热点格 + 岛弧站点 ±1 格），线程内按格子缓存（每列都要查）。
     * 热点站点 ±2 格：火山离自己的站点最远 ~5200 格，查询点离火山 ≤1.35 倍底半径——±1 格在格边界附近会漏。
     */
    public static double[][] volcanoCandidates(double x, double z) {
        State st = requireState();
        long seed = st.seed, epoch = st.epoch;
        long ax0 = (long) Math.floor(x / ARC_GRID), az0 = (long) Math.floor(z / ARC_GRID);
        long key = mix(mix(seed ^ 0x7C4DL, ax0), az0);
        VMemo m = VMEMO.get();
        if (m.epoch != epoch) {
            m.epoch = epoch;
            java.util.Arrays.fill(m.lists, null);
        }
        int slot = (int) ((key ^ (key >>> 32)) & 63);
        if (m.lists[slot] != null && m.keys[slot] == key) return m.lists[slot];
        java.util.List<double[]> l = new java.util.ArrayList<>();
        double cx = (ax0 + 0.5) * ARC_GRID, cz = (az0 + 0.5) * ARC_GRID;
        long gx0 = (long) Math.floor(cx / HS_GRID), gz0 = (long) Math.floor(cz / HS_GRID);
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                // 距离预筛：站点离本格超过该条链实测最大偏移 + 1.55×锥体最大半径的不登记（登记一条链要 ~24 次整套求值，冷启动大头）
                double[] hsr = hotspotSite(WORK.get(), seed, gx, gz);
                if (hsr.length == 1) continue;
                double ox = hsr[0] - cx, oz = hsr[1] - cz;
                double reachLim = hsr[3 + 2 * HS_VOLCANOES] + 1.55 * HS_R * HS_LAND_WIDEN * Math.max(1.0, CAL_W) * 1.19 + ARC_GRID;
                if (ox * ox + oz * oz > reachLim * reachLim) continue;
                boolean anyClose = false;
                for (int j = 0; j < HS_VOLCANOES; j++) {
                    double vxj = hsr[3 + 2 * j];
                    if (Double.isNaN(vxj)) break;
                    if (Math.abs(vxj - cx) < 2126.0 && Math.abs(hsr[3 + 2 * j + 1] - cz) < 2126.0) {
                        anyClose = true;
                        break;
                    }
                }
                if (!anyClose) continue;
                for (double[] vo : volcanoChain(gx, gz)) {
                    if (Math.abs(vo[0] - cx) < 1.55 * vo[2] + ARC_GRID && Math.abs(vo[1] - cz) < 1.55 * vo[2] + ARC_GRID) l.add(vo);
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

    /**
     * 岛弧与裂谷火山站点（1000 格网格随机偏移）：俯冲岩浆通量耦合 + 平板俯冲带禁火山空区；
     * 陆弧底半径 180–270、洋岛弧底半径 165–240，半数活火山（j=0）半数死火山（j=1）。
     */
    static double[] arcSite(long seed, long gx, long gz) {
        State st = STATE;
        var cache = (st != null && st.seed == seed) ? st.arcSites : null;
        long k = mix(mix(seed ^ 0xA2C0L, gx), gz);
        double[] v = cache != null ? cache.get(k) : null;
        if (v != null) return v;
        if (u01(mix(k, 3)) >= 0.60) {
            v = new double[] {Double.NaN};
            if (cache != null) {
                if (cache.size() > 48_000) cache.clear();
                cache.put(k, v);
            }
            return v;
        }
        double cx = (gx + 0.2 + 0.6 * u01(mix(k, 1))) * ARC_GRID, cz = (gz + 0.2 + 0.6 * u01(mix(k, 2))) * ARC_GRID;
        Work root = WORK.get();
        boolean was = root.arcGuard;
        Diag d = new Diag();
        d.mode = 3;
        root.arcGuard = true;
        try {
            eval(seed, cx, cz, d, false);   // 边界类型/侧/距离/地壳值/平板俯冲宏求值即完备
        } finally {
            root.arcGuard = was;
        }
        double prob = u01(mix(k, 3));
        double sh = smoothstep(0.04, 0.32, d.accrShift);
        double sLo = lerp(940.0, 520.0, smoothstep(0.20, 0.80, d.plateAge)) + 520.0 * sh;
        double sHi = sLo + 800.0;
        boolean isOcean = d.crust < 0.5;
        double flatGap = isOcean ? 1.0 : 1.0 - smoothstep(0.42, 0.72, d.platAndes);
        double arcFlux = smoothstep(0.12, 0.55, d.conv) * flatGap;
        double arcProb = (isOcean ? 0.56 : 0.42) * arcFlux;
        boolean okArc = (d.kind == KIND_SUBDUCTION || d.kind == KIND_ARC) && d.side > 0 && d.e1 > sLo && d.e1 < sHi
            && d.accrW < 0.03 && d.backArcW < 0.20 && prob < arcProb;
        boolean okRift = !okArc && d.kind == KIND_RIFT && d.crust >= 0.45 && d.e1 < 650 && prob < 0.24;
        if (okArc) {
            double r = isOcean ? (165.0 + 75.0 * u01(mix(k, 4))) : (180.0 + 90.0 * u01(mix(k, 4)));
            double h = isOcean
                ? ((90.0 + 55.0 * u01(mix(k, 5))) * (0.75 + 0.25 * arcFlux))
                : ((46.0 + 38.0 * u01(mix(k, 5))) * (0.72 + 0.28 * arcFlux));
            int j = u01(mix(k, 6)) < 0.5 ? 0 : 1;
            v = new double[] {cx, cz, r, h, j, isOcean ? 1 : 0, (int) k, 1, -1, 0.0, (int) (k >>> 32)};
        } else if (okRift) {
            double r = 180.0 + 85.0 * u01(mix(k, 4));
            double h = 52.0 + 38.0 * u01(mix(k, 5));
            int j = u01(mix(k, 6)) < 0.45 ? 0 : 1;
            v = new double[] {cx, cz, r, h, j, 0, (int) k, 3, -1, 0.0, (int) (k >>> 32)};
        } else {
            v = new double[] {Double.NaN};
        }
        if (cache != null) {
            if (cache.size() > 48_000) cache.clear();
            cache.put(k, v);
        }
        return v;
    }

    private static int ensureArcCell(Work w, State st, long seed, long gx0, long gz0) {
        long ck = mix(mix(seed ^ 0xA2C1L, gx0), gz0);
        long ep = st != null ? st.epoch : 0L;
        int aslot = (((int) gx0 & 3) << 2) | ((int) gz0 & 3);
        if (w.arcCellEp[aslot] != ep || w.arcCellK[aslot] != ck) {   // 线程内：只记录 3×3 候选格坐标，到逐点距离达阈值时才惰性调用 arcSite
            double xMin = gx0 * ARC_GRID, xMax = xMin + ARC_GRID;
            double zMin = gz0 * ARC_GRID, zMax = zMin + ARC_GRID;
            double[] cxArr = w.arcCandX[aslot];
            double[] czArr = w.arcCandZ[aslot];
            long[] cgxArr = w.arcCandGx[aslot];
            long[] cgzArr = w.arcCandGz[aslot];
            double[][] csArr = w.arcCandSite[aslot];
            int cn = 0;
            for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
                for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                    long k = mix(mix(seed ^ 0xA2C0L, gx), gz);
                    if (u01(mix(k, 3)) >= 0.60) continue;
                    double sx = (gx + 0.2 + 0.6 * u01(mix(k, 1))) * ARC_GRID;
                    double sz = (gz + 0.2 + 0.6 * u01(mix(k, 2))) * ARC_GRID;
                    if (gx != gx0 || gz != gz0) {
                        double ddx = Math.max(0.0, Math.max(xMin - sx, sx - xMax));
                        double ddz = Math.max(0.0, Math.max(zMin - sz, sz - zMax));
                        if (ddx * ddx + ddz * ddz >= 640.0 * 640.0) continue; // 覆盖 2.45*240 + 8m AABB + 32m 瓦片半宽
                    }
                    cxArr[cn] = sx;
                    czArr[cn] = sz;
                    cgxArr[cn] = gx;
                    cgzArr[cn] = gz;
                    csArr[cn] = null;
                    cn++;
                }
            }
            w.arcCandN[aslot] = cn;
            w.arcCellK[aslot] = ck;
            w.arcCellEp[aslot] = ep;
        }
        return aslot;
    }

    /** 岛弧层状火山高度：凹形锥 (1−q)^1.8（山坡陡、山顶尖），顶上火山口（轮廓不规则）。 */
    private static double arcVolcanoes(Work w, long seed, double x, double z) {
        long gx0 = (long) Math.floor(x / ARC_GRID), gz0 = (long) Math.floor(z / ARC_GRID);
        int aslot = ensureArcCell(w, STATE, seed, gx0, gz0);
        double coneSum4 = 0.0;
        double pedSum4 = 0.0;
        double[] crat = null;
        int nc = 0;
        int cn = w.arcCandN[aslot];
        double[] cxArr = w.arcCandX[aslot];
        double[] czArr = w.arcCandZ[aslot];
        long[] cgxArr = w.arcCandGx[aslot];
        long[] cgzArr = w.arcCandGz[aslot];
        double[][] csArr = w.arcCandSite[aslot];
        for (int ci = 0; ci < cn; ci++) {
            double dx = x - cxArr[ci], dz = z - czArr[ci];
            if (dx * dx + dz * dz >= 590.0 * 590.0) continue;
            double[] v = csArr[ci];
            if (v == null) {
                v = arcSite(seed, cgxArr[ci], cgzArr[ci]);
                csArr[ci] = v;
            }
            if (v.length <= 1) continue;
            double q = Math.sqrt(dx * dx + dz * dz) / v[2];
            int j = (int) v[4];
            long vk = volcanoKey(v);
            if (v[5] > 0.5) {
                if (q >= 2.45) continue;
                double thOff = 6.2831853 * u01(mix(vk, 0xA2C4L));
                double dOff = (0.16 + 0.14 * u01(mix(vk, 0xA2C5L))) * v[2];
                double px = v[0] + dOff * Math.cos(thOff), pz = v[1] + dOff * Math.sin(thOff);
                double angP = Math.atan2(z - pz, x - px);
                double islLobe = 1.0 + 0.22 * Math.sin(2 * angP + 6.2831853 * u01(mix(vk, 0xA2C6L)))
                    + 0.12 * Math.sin(3 * angP + 6.2831853 * u01(mix(vk, 0xA2C7L)));
                double rP = Math.sqrt((x - px) * (x - px) + (z - pz) * (z - pz)) / (1.55 * v[2] * islLobe);
                if (rP < 1.0) {
                    double bP = bell(rP);
                    double ped = 0.52 * v[3] * (bP * (1.0 - 0.34 * bP) / 0.66);
                    double p2 = ped * ped;
                    pedSum4 += p2 * p2;
                }
                double qCone = q / 0.60;
                if (qCone < 1.0) {
                    double cone = 0.64 * v[3] * Math.pow(1.0 - qCone, 2.2);
                    double ang = Math.atan2(dz, dx);
                    double shp = craterShape(vk, j, ang), re = q / shp;
                    double rc = craterRadius(vk, j);
                    if (re < rc) {
                        double shpC = 1 + (shp - 1) * smoothstep(0, 0.6 * rc, q);
                        double rRim = Math.min(0.99, (rc * shpC) / 0.60);
                        double rimH = 0.64 * v[3] * Math.pow(1.0 - rRim, 2.2);
                        cone = Math.min(cone, rimH);
                    }
                    cone *= volcanicBarrancos(vk, j, qCone, re, rc, ang, false);
                    double c2 = cone * cone, c4 = c2 * c2;
                    coneSum4 += c4;
                    if (re < 1.6 * rc) {
                        double cd = v[3] * craterDepth(vk, j, re, ang, 0.8 * rc * v[2] / Math.max(1, v[3]));
                        if (cd > 0.0 && nc < 8) {
                            if (crat == null) crat = new double[16];
                            crat[nc * 2] = c4;
                            crat[nc * 2 + 1] = cd;
                            nc++;
                        }
                    }
                }
                continue;
            }
            if (q >= 1) continue;
            boolean isRiftShield = v.length > 7 && v[7] == 3;
            double cone = v[3] * (isRiftShield ? riftBasaltCone(q) : landArcCone(q));
            double ang = Math.atan2(dz, dx);
            double shp = craterShape(vk, j, ang), re = q / shp;
            double rc = craterRadius(vk, j);
            if (re < rc) {
                // 尖锥在火山口半径处已比峰顶低 ~24%：先在口沿高度截平再挖（原直接从锥面减，口底与口沿几乎一样高，火山口只 ~5 格深）
                double shpC = 1 + (shp - 1) * smoothstep(0, 0.6 * rc, q);   // 同热点：中心渐变到平均口沿高度
                double qRim = Math.min(0.99, rc * shpC);
                double rimH = v[3] * (isRiftShield ? riftBasaltCone(qRim) : landArcCone(qRim));
                cone = Math.min(cone, rimH);
            }
            cone *= volcanicBarrancos(vk, j, q, re, rc, ang, isRiftShield);
            double c2 = cone * cone, c4 = c2 * c2;
            coneSum4 += c4;
            if (re < 1.6 * rc) {
                double cd = v[3] * craterDepth(vk, j, re, ang, 0.8 * rc * v[2] / Math.max(1, v[3]));
                if (cd > 0.0 && nc < 8) {
                    if (crat == null) crat = new double[16];
                    crat[nc * 2] = c4;
                    crat[nc * 2 + 1] = cd;
                    nc++;
                }
            }
        }
        double sum = (coneSum4 > 0.0 ? Math.pow(coneSum4, 0.25) : 0.0)
            + (pedSum4 > 0.0 ? Math.pow(pedSum4, 0.25) : 0.0);
        for (int k = 0; k < nc; k++) {
            double share = coneSum4 > 1e-18 ? crat[k * 2] / coneSum4 : 0.0;
            sum -= crat[k * 2 + 1] * share;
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
            double vdx = px - vo[0], vdz = pz - vo[1];
            if (Math.sqrt(vdx * vdx + vdz * vdz) >= 0.7 * vo[2]) continue;
            double h = heightMacro(px, pz);
            if (Double.isNaN(best) || h > best) best = h;
        }
        return best;
    }

    /** 0082 火山 vo（volcanoChain 记录）中心处本锥占所有热点锥 L⁴ 之和的比例（叠加年轻锥近核掩埋率）。 */
    public static double volcanoShare(double[] vo) {
        if (vo.length > 7 && (vo[7] == 1 || vo[7] == 3)) return 1;   // 岛弧层状火山与裂谷火山不按热点链计算份额
        long gx0 = (long) Math.floor(vo[0] / HS_GRID), gz0 = (long) Math.floor(vo[1] / HS_GRID);
        long selfVk = volcanoKey(vo);
        double own = vo[3];
        double own2 = own * own, own4 = own2 * own2;
        double sum4 = 0.0;
        double buryRetain = 1.0;
        for (long gz = gz0 - 2; gz <= gz0 + 2; gz++) {
            for (long gx = gx0 - 2; gx <= gx0 + 2; gx++) {
                for (double[] o : volcanoChain(gx, gz)) {
                    double odx = vo[0] - o[0], odz = vo[1] - o[1];
                    double qo = Math.sqrt(odx * odx + odz * odz) / o[2];
                    if (qo < 1.0) {
                        double c = o[3] * hsShape(qo, o[5] > 0.5 ? 1.0 : HS_LAND_WIDEN);
                        double c2 = c * c;
                        sum4 += c2 * c2;
                    }
                    if (vo[4] >= 0.5 && o[4] < vo[4] && !(o.length > 7 && o[7] == 2) && volcanoKey(o) == selfVk) {
                        if (o[4] <= 0.5) buryRetain *= smoothstep(0.22, 0.52, qo);
                        else if (o[4] <= 1.5) buryRetain *= smoothstep(0.16, 0.38, qo);
                    }
                }
            }
        }
        return (sum4 > 1e-18 ? own4 / sum4 : 0.0) * buryRetain;
    }

    /** 0082 (x,z) 半径 rad 内有无活火山（出生点避让用）。 */
    public static boolean activeVolcanoWithin(double x, double z, double rad) {
        long seed = requireSeed();
        int span = 1 + (int) Math.ceil((rad + 460.0) / ARC_GRID);
        long ax0 = (long) Math.floor(x / ARC_GRID), az0 = (long) Math.floor(z / ARC_GRID);
        for (long gz = az0 - span; gz <= az0 + span; gz++) for (long gx = ax0 - span; gx <= ax0 + span; gx++) {
            double[] vo = arcSite(seed, gx, gz);
            if (vo.length > 1 && vo[4] == 0) {
                double adx = x - vo[0], adz = z - vo[1];
                if (Math.sqrt(adx * adx + adz * adz) < rad + vo[2]) return true;
            }
        }
        int hsSpan = 1 + (int) Math.ceil((rad + HS_R * HS_LAND_WIDEN * CAL_W) / HS_GRID);
        long gx0 = (long) Math.floor(x / HS_GRID), gz0 = (long) Math.floor(z / HS_GRID);
        for (long gz = gz0 - hsSpan; gz <= gz0 + hsSpan; gz++) {
            for (long gx = gx0 - hsSpan; gx <= gx0 + hsSpan; gx++) {
                for (double[] vo : volcanoChain(gx, gz)) {
                    if (vo[4] == 0) {
                        double hdx = x - vo[0], hdz = z - vo[1];
                        if (Math.sqrt(hdx * hdx + hdz * hdz) < rad + vo[2]) return true;
                    }
                }
            }
        }
        return false;
    }

    /** 活跃破火山口深部岩浆库的最大破火山口归一距离 {@code re}（&lt;1 位于破火山口盆内）。 */
    public static final double CALDERA_MAGMA_RE = 0.70;

    /**
     * 区块级活跃岩浆系统描述符，由缓存接口 {@link #activeMagmaSystemForChunk} 返回。
     * {@code kind}: {@code 1} = 活火山锥（含深部岩浆房与垂向通道），{@code 2} = 活跃地热破火山口（含盆底深部岩浆库）。
     */
    public record MagmaSystem(int kind, double cx, double cz, double baseR, double craterR, double chamberR, long key, int calderaType) {}

    /** 判断候选火山记录是否为活火山锥（排除死火山、老火山及全部破火山口）。 */
    public static boolean isActiveVolcanoCone(double[] vo) {
        return vo[4] == 0 && !(vo.length > 7 && vo[7] == 2);
    }

    /** 活火山锥深部岩浆房水平半径（格，16–44 格随火山体量缩放）。 */
    public static double activeVolcanoChamberRadius(double[] vo) {
        return Math.max(16.0, Math.min(44.0, 0.08 * vo[2]));
    }

    /**
     * 活火山锥核心禁洞半径（格）：仅封禁火山口与岩浆通道/深部岩浆房安全壳体（约 38–110 格），
     * 保证核心内至少保留 22 格隔离岩壁同时彻底恢复火山中下坡与周边山地的洞穴和熔岩隧道。
     */
    public static double activeVolcanoCoreRadius(double[] vo) {
        long vk = volcanoKey(vo);
        double rc = craterRadius(vk, 0) * vo[2];
        double rChamber = activeVolcanoChamberRadius(vo);
        return Math.max(rChamber + 22.0, Math.max(1.6 * rc + 24.0, 0.18 * vo[2]));
    }

    /** 0132 (x, z) 是否位于任一活火山锥核心禁洞区内（基于线程缓存 {@link #volcanoCandidates}，不含破火山口）。 */
    public static boolean inActiveVolcanoCore(double x, double z) {
        return inActiveVolcanoCore(x, z, 0.0);
    }

    /** 0132 带附加外扩半径 {@code extraPad} 判定 (x, z) 是否位于活火山锥核心禁洞区内。 */
    public static boolean inActiveVolcanoCore(double x, double z, double extraPad) {
        for (double[] vo : volcanoCandidates(x, z)) {
            if (!isActiveVolcanoCone(vo)) continue;
            double rCore = activeVolcanoCoreRadius(vo) + extraPad;
            double vdx = x - vo[0], vdz = z - vo[1];
            if (Math.sqrt(vdx * vdx + vdz * vdz) < rCore) return true;
        }
        return false;
    }

    /** 是否为具备活跃深部岩浆库的热液破火山口（黄石型 / 中央火山锥型，且须处于活跃 j=0 阶段）。 */
    public static boolean isActiveThermalCaldera(double[] vo) {
        if (vo.length <= 7 || vo[7] != 2 || vo[4] > 0.5) return false;
        int ct = calderaType(vo);
        return ct == CAL_YELLOWSTONE || ct == CAL_CONES;
    }

    /** 计算 (x, z) 相对指定破火山口记录的不规则轮廓归一距离 {@code re}（&lt;1 位于破火山口内）。 */
    public static double calderaRe(double cx, double cz, double baseR, long key, double x, double z) {
        return calderaRe(cx, cz, baseR, key, 0, x, z);
    }

    /** 0.7.0 计算 (x, z) 相对指定链序号破火山口记录的不规则轮廓归一距离 {@code re}。 */
    public static double calderaRe(double cx, double cz, double baseR, long key, int j, double x, double z) {
        double dx = x - cx, dz = z - cz;
        double rr = Math.sqrt(dx * dx + dz * dz) / baseR;
        double shp = craterShape(key, j, Math.atan2(z - cz, x - cx));
        return rr / (1.0 + 0.6 * (shp - 1.0)) / CAL_RC;
    }

    /** 0132 (x, z) 是否落在活跃地热破火山口深部封闭岩浆库安全缓冲域（re &lt; 0.75）内。 */
    public static boolean inActiveCalderaMagma(double x, double z) {
        double[] ca = calderaAt(x, z);
        if (ca == null) return false;
        int ct = (int) ca[5];
        return (ct == CAL_YELLOWSTONE || ct == CAL_CONES) && ca[1] < 0.75;
    }

    /**
     * 0132 查询以 (cx, cz) 为中心、半对角线为 {@code halfDiag} 的区块命中的最近活跃岩浆系统；
     * 非火山核心/破火山口盆底区块直接返回 {@code null}（零额外分配与热循环开销）。
     */
    public static MagmaSystem activeMagmaSystemForChunk(double cx, double cz, double halfDiag) {
        MagmaSystem best = null;
        double bestNorm = Double.MAX_VALUE;
        for (double[] vo : volcanoCandidates(cx, cz)) {
            if (isActiveVolcanoCone(vo)) {
                long vk = volcanoKey(vo);
                double rc = craterRadius(vk, 0) * vo[2];
                double rCh = activeVolcanoChamberRadius(vo);
                double reach = Math.max(rCh + 8.0, 26.0) + halfDiag;
                double ddx = cx - vo[0], ddz = cz - vo[1];
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                if (d < reach) {
                    double norm = d / reach;
                    if (norm < bestNorm) {
                        bestNorm = norm;
                        best = new MagmaSystem(1, vo[0], vo[1], vo[2], rc, rCh, vk, -1);
                    }
                }
            } else if (isActiveThermalCaldera(vo)) {
                double maxBasinR = CAL_RC * vo[2] * 1.35 * 0.78;
                double reach = maxBasinR + halfDiag;
                double ddx = cx - vo[0], ddz = cz - vo[1];
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                if (d < reach) {
                    double norm = d / reach;
                    if (norm < bestNorm) {
                        bestNorm = norm;
                        best = new MagmaSystem(2, vo[0], vo[1], vo[2], CAL_RC * vo[2], 0.0, volcanoKey(vo), calderaType(vo));
                    }
                }
            }
        }
        return best;
    }

    /** 0084 热点火山锥剖面：洋上钟形 (1−r²)²（盾状，夏威夷型）；陆上三成钟形七成凹形 (1−r)²（山顶突出，乞力马扎罗型）。 */
    static double hsShape(double r, double widen) {
        double b = bell(r);
        return widen != 1.0 ? 0.3 * b + 0.7 * Math.pow(Math.max(0, 1 - r), 2.0) : b;
    }

    /** 分龄放射状火山冲沟（barrancos）乘性调制：口沿保护带 re <= max(1.48*rc, 0.16) 内严格为 1，向外随年龄由浅熔岩流脊演化至深切放射脊谷。 */
    private static double volcanicBarrancos(long vkey, int j, double r, double re, double rc, double ang, boolean isRiftShield) {
        double innerStart = Math.max(1.48 * rc, 0.16);
        if (re <= innerStart || r >= 0.98) return 1.0;
        double env = smoothstep(innerStart, innerStart + 0.14, re) * (1.0 - smoothstep(0.74, 0.98, r));
        if (env <= 1e-5) return 1.0;
        long kh = mix(vkey, 0xBA22A0L + j);
        double twist = 0.16 * Math.sin(5.0 * r + 6.2831853 * u01(mix(kh, 1L)))
                     + 0.08 * Math.sin(11.0 * r + 6.2831853 * u01(mix(kh, 2L)));
        double a = ang + twist;
        int n1 = 5 + (int) (4.0 * u01(mix(kh, 3L)));
        int n2 = n1 * 2 + 1;
        double s1 = Math.sin(n1 * a + 6.2831853 * u01(mix(kh, 4L)));
        double s2 = Math.sin(n2 * a + 6.2831853 * u01(mix(kh, 5L)));
        double ridge1 = Math.sqrt(s1 * s1 + 0.06) - 0.62;
        double ridge2 = Math.sqrt(s2 * s2 + 0.08) - 0.63;
        double rBranch = smoothstep(0.28, 0.55, r);
        double pat = 0.72 * ridge1 + 0.36 * rBranch * ridge2;
        double ageAmp;
        if (j <= 0) ageAmp = isRiftShield ? 0.055 : 0.075;
        else if (j == 1) ageAmp = isRiftShield ? 0.095 : 0.145;
        else if (j == 2) ageAmp = 0.195;
        else ageAmp = 0.24;
        return Math.max(0.55, 1.0 + ageAmp * env * pat);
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

