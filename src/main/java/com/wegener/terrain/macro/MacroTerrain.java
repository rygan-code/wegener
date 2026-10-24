package com.wegener.terrain.macro;

import java.util.concurrent.atomic.AtomicLong;

/**
 * W1 宏观地形核心（决策0030/0031：分形骨架 + 板块对定型边界动力学）。
 *
 * <p>结构：双域扭曲（板块场温和长波=边界局部近直；地壳场强扭曲=海岸分形）→
 * 分形地壳场（海陆之形）+ 单层重尾各向异性 Voronoi 板块镶嵌（无周期、幂律尺寸）→
 * 按板块对定型的边界动力学（碰撞/俯冲/洋脊/走滑，俯冲极性整段稳定，构造幅度
 * ∝√板块尺度、固定空间宽度窄带）+ 主动/被动边缘（陆架按边界接近度塌缩）。
 * 纯函数 (种子,x,z)→高程；全部常量登记 PARAMETERS「W1」。</p>
 */
public final class MacroTerrain {

    // ===== 域扭曲（双场分离，0031）=====
    static final double WARP_PLATE_AMP = 3000, WARP_PLATE_WL = 2048;   // 板块场中波弯曲
    static final int WARP_PLATE_OCT = 2;
    static final double ARC_AMP = 2200, ARC_WL = 9000;                // 长波弧度：俯冲带/海沟的弧形基因（0038）
    static final int ARC_OCT = 2;
    static final double WARP_CRUST_AMP = 1200, WARP_CRUST_WL = 1024;  // 地壳场：海岸分形
    static final int WARP_CRUST_OCT = 3;
    static final double PERSISTENCE = 0.58;

    // ===== 区域分异场（0032：打破全图统计均质）=====
    static final double REGIME_WAVELENGTH = 12000, REGIME_LAND_BIAS = 0.14; // 海陆组织：大陆群/宽洋盆（承担陆地预算，方差小）
    static final int REGIME_OCTAVES = 2;
    static final double ROUGH_WAVELENGTH = 10000;      // 海岸粗糙分区：简洁海岸/群岛破碎区
    static final int ROUGH_OCTAVES = 2;
    static final double ROUGH_DETAIL_MIN = 0.35, ROUGH_DETAIL_MAX = 1.65;
    static final double PASSIVE_PAIR_CHANCE = 0.20;      // 0046b：更多活动边界    // 0046b：活动边界更多    // 被动板块对（无构造带宽、宽陆架）

    // ===== 地壳场 =====
    static final double CRUST_WAVELENGTH = 4096;
    static final int CRUST_LOW_OCTAVES = 5;            // 4096→256（大轮廓）
    static final double CRUST_HIGH_WAVELENGTH = 128;   // 128→32（细节，受粗糙度分区调制）
    static final int CRUST_HIGH_OCTAVES = 3;
    static final double CRUST_LOW_WEIGHT = 0.7, CRUST_HIGH_WEIGHT = 0.3;
    static final double CRUST_THRESHOLD = -0.075;      // 探针标定（多种子均值口径）
    static final double SHELF_WIDTH = 0.12;           // 0046：0.06→0.12，陆架过渡带加倍（修断崖海岸）
    static final double SHELF_COLLAPSE_NEAR = 0.25, SHELF_COLLAPSE_FAR = 0.85; // 主动边缘塌缩带
    static final double CONT_BASE = 73;
    static final double PLATEAU_AMP = 42, PLATEAU_WL = 3500;  // 0047：大陆高原场（基面 73±25）
    static final double OCEAN_BASE = -42;

    // ===== 板块镶嵌（0037：递归断层分裂——二维分形结构+扰动，用户方案）=====
    static final double ROOT_LATTICE = 25600;           // 0043：2× 原根——周期推到 25600（80000²下~3周期 vs 原6.3）
    static final int SPLIT_MAX_DEPTH = 10;              // 0043：加深（前3层超板块必然分裂，实际板块从第4层起）
    static final double[] SPLIT_BASE_P = {0.97, 0.25, 0.45, 0.30, 0.15, 0.08, 0.04, 0.02, 0.01, 0.005, 0.003}; // 0043：[0]=强制分裂(25600→12800)，[1+]原谱平移
    static final double SPLIT_BELT_GAIN = 2.3;          // 活动带内分裂概率放大上限（带内深裂供计数）
    static final double SPLIT_NEARFAULT_BOOST = 1.10;   // 断层邻近分裂加成：变形带碎屑化（防级联过裂）
    static final double STRAND_WL = 600;                // 山链/海沟沿走向股束间断（治绝境长城）
    static final double CHILD_OFFSET_FRAC = 0.32;       // 0044：0.22→0.32，子代远离断层线（防薄片）
    static final double ROOT_JITTER_FRAC = 0.45;
    static final double ORIENT_WAVELENGTH = 48000;    // 0043：推大——消除走向特征尺度
    static final int ORIENT_OCTAVES = 2;
    static final double ANISO_REG_MIN = 0.72;          // 区域度量椭圆度（统一施加，无圆弧）
    static final double TEAR1_AMP = 260, TEAR1_WL = 900;   // 撕裂三尺度（全线性插值=真折点，犬牙交错）
    static final double TEAR2_AMP = 130, TEAR2_WL = 280;
    static final double TEAR3_AMP = 60, TEAR3_WL = 90;
    static final double ACTIVITY_WAVELENGTH = 48000;  // 0043：推大——消除碎裂带特征间距
    static final int ACTIVITY_OCTAVES = 2;
    static final double BELT_HALF_WIDTH = 0.28;       // 带半宽（|场值|域值，控制带宽）
    static final double POLARITY_LAND_BIAS = 0.08;     // 极性-地壳耦合（定性不定量：因果保留，方差让位于组织场）
    static final double FAULT_ROUGHNESS = 0.08;         // 断层粗糙度：边界=曲线而非直线（0044）
    static final double MIN_ANGLE_DIFF = Math.PI / 9.0;  // 最小父-子断层角差（20°，防薄片）
    static final double PLATE_CONT_CHANCE = 0.50;      // 0046b：双陆碰撞概率 16%→25%      // 板块大陆极性概率（动力学用，与地壳场独立）
    static final double SUBDUCT_LIGHTER_BIAS = 0.80;   // 轻板块俯冲的先验概率

    // ===== 边界带空间宽度（固定格数，不再随权重放大，0031）=====
    static final double T_NARROW = 250;   // 海沟/裂谷/前渊
    static final double T_MID = 2200;     // 山带核部（bump 的中心区）
    static final double STRESS_DECAY = 4500;   // 0049：应力衰减尺度——边界力穿透板块内部
    static final double STRESS_FLOOR = 0.06;   // 远处残余（古缝合带/板块整体隆升的底）
    static final double T_WIDE = 1300;    // 陆架塌缩（主动/被动边缘）

    // ===== 构造幅度 =====
    static final double COLLISION_MIN = 260, COLLISION_MAX = 430;    // 0046b：抬升（絮状占比不足）
    static final double FOREDEEP_MIN = 15, FOREDEEP_MAX = 30;        // 碰撞俯冲侧前渊
    static final double TRENCH_MIN = 50, TRENCH_MAX = 90;            // 海沟（深而窄、锋利）
    static final double ARC_MIN = 180, ARC_MAX = 330;                // 0046b：弧抬升
    static final double RIDGE_TOP_MIN = 50, RIDGE_TOP_MAX = 55;
    static final double RIDGE_AXIAL_MIN = 10, RIDGE_AXIAL_MAX = 15;  // 轴部裂谷
    static final double SCARP_MIN = 8, SCARP_MAX = 20;
    static final double TRANSFORM_CHANCE = 0.08;        // 0046b：更多聚敛边界
    static final double RELIEF_SCALE_EXP = 0.5, RELIEF_SCALE_REF = 2048;
    static final double FAULT_WAVELENGTH = 150;
    static final double UNDULATION_WAVELENGTH = 1800;   // 0047：700→1800，缓坡丘陵尺度
    static final int UNDULATION_OCTAVES = 3;
    static final double UNDULATION_CONT = 45, UNDULATION_OCEAN = 1.5; // 0047：±6→±45，板内丘陵高原（填 90-150 谱）
    static final double MIN_HEIGHT = -80;
    static final double MAX_HEIGHT = 680;    // SPEC 地形上限 380+余量（碰撞极值钳制，登记 D9）
    static final double SURFACE_TRANSITION = 8.0;

    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private MacroTerrain() {}

    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
    }

    /** 探针钩子（plate_stats.jsh）：有效地壳值（含组织偏置与极性耦合，与 height 阈值判定一致）。 */
    public static double crustValue(double x, double z) {
        long seed = requireSeed();
        double wx = x + WARP_CRUST_AMP * noise(seed ^ 0xB28EFL, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);
        double wz = z + WARP_CRUST_AMP * noise(seed ^ 0xB39FA1L, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);
        double[] pw = warpPlate(seed, x, z);
        PlateHit hit = plateAt(seed, pw[0], pw[1]);
        double polarityEase = smoothstep(0.15, 0.85, hit.tw);
        return crust(seed, wx, wz) - regimeBias(seed, wx, wz)
            - (hit.bestCont ? -1.0 : 1.0) * POLARITY_LAND_BIAS * polarityEase;
    }

    /** 探针钩子：终端板块键。 */
    public static long plateKey(double x, double z) {
        long seed = requireSeed();
        double[] pw = warpPlate(seed, x, z);
        return plateAt(seed, pw[0], pw[1]).key;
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
        // 双域扭曲：板块场温和长波（边界局部近直），地壳场强扭曲（海岸分形）
        double[] pw = warpPlate(seed, x, z);
        double pwx = pw[0], pwz = pw[1];
        double cwx = x + WARP_CRUST_AMP * noise(seed ^ 0xB28EFL, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);
        double cwz = z + WARP_CRUST_AMP * noise(seed ^ 0xB39FA1L, x, z, WARP_CRUST_WL, WARP_CRUST_OCT);

        PlateHit hit = plateAt(seed, pwx, pwz);
        // 极性-地壳耦合（0033）：大陆地壳向大陆极性板块聚集——山脉/海沟/洋脊与海陆分布因果一致
        double polarityEase = smoothstep(0.30, 0.95, hit.tw);   // 0046：边界带内偏置归零（陆架过渡的空间载体）
        double crust = crust(seed, cwx, cwz) - regimeBias(seed, cwx, cwz)
            - (hit.bestCont ? -1.0 : 1.0) * POLARITY_LAND_BIAS * polarityEase;

        // 主动/被动边缘：仅活动边界塌缩陆架（安第斯型直插海沟）；被动板块对（大西洋型）宽架
        double tw = hit.passive ? 1.0 : hit.tw;
        double shelf = SHELF_WIDTH * (0.12 + 0.88 * smoothstep(SHELF_COLLAPSE_NEAR, SHELF_COLLAPSE_FAR, tw));
        double land01 = clamp01((crust - CRUST_THRESHOLD) / shelf * 0.5 + 0.5);
        // 0046：大陆架空间过渡——边界附近大洋基面向大陆基面渐进（宽 ~T_WIDE），
        // 修「跨边界瞬间从 -42 跳 73」的断崖海岸；被活动边界塌缩（安第斯型例外）
        double shelfRamp = 1.0 - tw;   // 0=板内, 1=边界
        double baseMix = OCEAN_BASE + (CONT_BASE - OCEAN_BASE) * 0.22 * shelfRamp;  // 边界处基面抬到大洋与大陆之间的浅海
        double plateau = PLATEAU_AMP * noise(seed ^ 0xC7D8EL, cwx, cwz, PLATEAU_WL, 2);
        double contBase = CONT_BASE + plateau;
        double h = baseMix + (contBase - baseMix) * land01;

        // 0047：relief 在平滑域上取边界距离；门控用 tm（山带全宽）不用 tn（窄带）
        double[] pwS = warpPlateSmooth(seed, x, z);
        PlateHit hitS = plateAt(seed, pwS[0], pwS[1]);
        if (!hitS.passive) {   // 0049：应力穿透全板块（不再限制在山带内）
            double scaleF = Math.pow(hitS.scale / RELIEF_SCALE_REF, RELIEF_SCALE_EXP);
            h += relief(seed, hitS, scaleF, pwS[0], pwS[1], h);
        }

        h += noise(seed ^ 0xD41CCL, cwx, cwz, UNDULATION_WAVELENGTH, UNDULATION_OCTAVES)
            * (crust >= CRUST_THRESHOLD ? UNDULATION_CONT : UNDULATION_OCEAN);
        return Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, h));  // 0045: clamp 到 SPEC 地形带
    }

    // ===== 地壳场 =====

    private static double crust(long seed, double x, double z) {
        double low = noise(seed ^ 0xC3A5L, x, z, CRUST_WAVELENGTH, CRUST_LOW_OCTAVES);
        double rough = noise(seed ^ 0xC4B6DL, x, z, ROUGH_WAVELENGTH, ROUGH_OCTAVES) * 0.5 + 0.5;
        double detailScale = lerp(ROUGH_DETAIL_MIN, ROUGH_DETAIL_MAX, rough);
        double high = noise(seed ^ 0xC5C7EL, x, z, CRUST_HIGH_WAVELENGTH, CRUST_HIGH_OCTAVES);
        // 0048：海岸平滑——阈值附近高频衰减（|low|<0.12 时 detail→0），
        // 高频只在远海/内陆起作用 → 海岸线由低频主导（大块曲折，不絮状）
        double coastFade = smoothstep(0.05, 0.12, Math.abs(low));
        return CRUST_LOW_WEIGHT * low + CRUST_HIGH_WEIGHT * detailScale * coastFade * high;
    }

    /** 区域海陆组织偏置：大陆群（偏陆）与宽阔洋盆（偏洋）的万格尺度分异。 */
    private static double regimeBias(long seed, double x, double z) {
        return REGIME_LAND_BIAS * noise(seed ^ 0xD5E8FL, x, z, REGIME_WAVELENGTH, REGIME_OCTAVES);
    }

    // ===== 板块镶嵌 =====

    private static final class PlateHit {
        double tn, tm, tw;    // 窄/中/宽带归一化边界接近度（0=边界）
        double scale;         // 板块势力直径（构造幅度尺度）
        long pairKey;         // 板块对键（类型/极性沿界稳定）
        boolean bestCont, secondCont, bestLighter, passive;
        long key;             // 终端板块键（探针）
        double faultDist;     // 到最近断层的距离（0049 应力穿透用）
    }

    /** 统一板块域扭曲（平滑长波 + 线性插值撕裂），height/plateKey/crustValue 共用。 */
    private static double[] warpPlate(long seed, double x, double z) {
        double wx = x + ARC_AMP * noise(seed ^ 0xA0FA1L, x, z, ARC_WL, ARC_OCT)
            + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + TEAR1_AMP * noiseLinear(seed ^ 0xA39FBL, x, z, TEAR1_WL)
            + TEAR2_AMP * noiseLinear(seed ^ 0xA49FCL, x, z, TEAR2_WL)
            + TEAR3_AMP * noiseLinear(seed ^ 0xA6BFEL, x, z, TEAR3_WL);
        double wz = z + ARC_AMP * noise(seed ^ 0xA1EB2L, x, z, ARC_WL, ARC_OCT)
            + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + TEAR1_AMP * noiseLinear(seed ^ 0xA5AFDL, x, z, TEAR1_WL)
            + TEAR2_AMP * noiseLinear(seed ^ 0xA6CD3L, x, z, TEAR2_WL)
            + TEAR3_AMP * noiseLinear(seed ^ 0xA7DE4L, x, z, TEAR3_WL);
        return new double[] {wx, wz};
    }

    /** 0046b：平滑域（无撕裂）——板块归属用撕碎边界，relief 用平滑距离（山形完整）。 */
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

    private static PlateHit plateAt(long seed, double x, double z) {
        // 根层：粗抖动等权 Voronoi（边界=任意角度直线，非轴对齐）
        double bestDist = Double.MAX_VALUE, secondDist = Double.MAX_VALUE;
        double bestX = 0, bestZ = 0;
        long bestRoot = 0, secondRoot = 0;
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
                    secondDist = bestDist; secondRoot = bestRoot;
                    bestDist = d; bestX = sx; bestZ = sz; bestRoot = mix(pack(200, gx), pack(240, gz));
                } else if (d < secondDist) {
                    secondDist = d; secondRoot = mix(pack(200, gx), pack(240, gz));
                }
            }
        }

        // 递归断层分裂（0037）：每层一条哈希角度/位置的直线断层把胞元劈两半；
        // 分裂概率随深度衰减 × 活动带加成；叶子=板块。分形尺寸谱+扰动直线边界。
        long id = bestRoot;
        double px = bestX, pz = bestZ, cell = ROOT_LATTICE;
        double faultDist = (secondDist - bestDist) * 0.5;   // 根边界（Voronoi 边）距离近似
        long partner = secondRoot;
        double partnerScale = ROOT_LATTICE;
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
            double side = (x - px) * nx2 + (z - pz) * nz2
                + FAULT_ROUGHNESS * cell * noise(seed ^ id ^ 0xF5A3BL, x, z, cell * 0.25, 3);
            if (Math.abs(side) < faultDist) {               // 最近断层=本层（对侧=兄弟子树）
                faultDist = Math.abs(side);
                partner = id * 2 + (side >= 0 ? 0 : 1);
                partnerScale = cell;
            }
            nearFault = Math.abs(side) < 0.12 * cell;        // 子代贴近断层 → 深裂成碎屑
            int bit = side >= 0 ? 1 : 0;
            id = id * 2 + bit;
            px += nx2 * CHILD_OFFSET_FRAC * cell * (bit == 1 ? 1 : -1);
            pz += nz2 * CHILD_OFFSET_FRAC * cell * (bit == 1 ? 1 : -1);
            cell *= 0.5;
        }

        PlateHit hit = new PlateHit();
        hit.faultDist = faultDist;
        hit.tn = Math.min(1.0, faultDist / T_NARROW);       // 到断层面的真实距离
        hit.tm = Math.min(1.0, faultDist / T_MID);
        hit.tw = Math.min(1.0, faultDist / T_WIDE);
        hit.scale = cell;                                   // 叶子尺度（板块尺寸）
        hit.pairKey = id ^ partner;
        hit.bestCont = polarity(seed, id);
        hit.secondCont = polarity(seed, partner);
        hit.bestLighter = cell < partnerScale;              // 叶子比断层胞元小=轻（俯冲先验）
        hit.key = id;
        hit.passive = hash01(seed, hit.pairKey, 7001) < PASSIVE_PAIR_CHANCE;
        return hit;
    }

    private static boolean polarity(long seed, long plateId) {
        return hash01(seed, plateId, 55) < PLATE_CONT_CHANCE;
    }

    private static long pack(int level, long cell) {
        return ((long) level << 40) ^ (cell * 0x9E3779B97F4A7C15L);
    }

    // ===== 边界动力学（按板块对定型，整段稳定，0031）=====

    private static double relief(long seed, PlateHit p, double scaleF, double wx, double wz, double hNow) {
        // 0046d：山系高度调制——低频 λ2000（山系级渐变），
        // 去掉 λ600 strand 门控和 λ150 fault 打碎（它们把山切成 50-100 格碎片）
        double fault = 0.75 + 0.5 * (noise(seed ^ 0xE51F7L, wx, wz, 2000, 2) * 0.5 + 0.5);
        int kind = p.bestCont == p.secondCont ? (p.bestCont ? 0 : 2) : 1;
        if (hash01(seed, p.pairKey, 7000) < TRANSFORM_CHANCE) {
            kind = 3;
        }
        // 俯冲/仰冲极性：板块对哈希稳定（轻板块俯冲有先验偏置）
        boolean bestSubducts = hash01(seed, p.pairKey, 7050)
            < (p.bestLighter ? SUBDUCT_LIGHTER_BIAS : 1.0 - SUBDUCT_LIGHTER_BIAS);
        switch (kind) {
            case 0: // 陆陆碰撞：仰冲侧窄高山系，俯冲侧前渊——不对称
                if (!bestSubducts) {
                    double ridge = ridgedNoise(seed, wx, wz, 900, 4);
                    double carry = stressCarry(p.faultDist, p.scale);  // 0049：应力向板块内部衰减传递
                    return lerp(COLLISION_MIN, COLLISION_MAX, hash01(seed, p.pairKey, 7100))
                        * scaleF * fault * ridge * bump(p.tm, 0.30, 0.70) * (1.0 - carry)
                        + lerp(COLLISION_MIN, COLLISION_MAX, hash01(seed, p.pairKey, 7100))
                        * scaleF * 0.35 * carry;  // 远端：高原化残余（非零）
                }
                return -lerp(FOREDEEP_MIN, FOREDEEP_MAX, hash01(seed, p.pairKey, 7150)) * bump(p.tn, 0.05, 0.10);
            case 1: // 俯冲：俯冲侧深窄海沟，仰冲侧火山弧（偏内陆）——安第斯型对峙
                if (bestSubducts) {
                    return -lerp(TRENCH_MIN, TRENCH_MAX, hash01(seed, p.pairKey, 7200))
                        * scaleF * fault * bump(p.tn, 0.06, 0.08);
                }
                double ridgeA = ridgedNoise(seed, wx, wz, 700, 4);
                double carryA = stressCarry(p.faultDist, p.scale);
                return lerp(ARC_MIN, ARC_MAX, hash01(seed, p.pairKey, 7300))
                    * scaleF * fault * ridgeA * bump(p.tm, 0.30, 0.70) * (1.0 - carryA)
                    + lerp(ARC_MIN, ARC_MAX, hash01(seed, p.pairKey, 7300))
                    * scaleF * 0.30 * carryA;
            case 2: { // 洋中脊：陡边脊顶 + 轴部裂谷 + 沿界分段（转换断层感）
                double top = lerp(RIDGE_TOP_MIN, RIDGE_TOP_MAX, hash01(seed, p.pairKey, 7400));
                double crest = smoothstep(0.02, 0.12, p.tn) * (1.0 - smoothstep(0.45, 0.75, p.tn));
                double segment = 0.55 + 0.45 * smoothstep(0.0, 0.2,
                    Math.abs(noise(seed ^ 0xF62E8L, wx, wz, 400, 2)));
                double axial = -lerp(RIDGE_AXIAL_MIN, RIDGE_AXIAL_MAX, hash01(seed, p.pairKey, 7450))
                    * bump(p.tn, 0.0, 0.05);
                return (top - hNow) * crest * segment + axial;
            }
            default: { // 走滑
                double sign = hash01(seed, p.pairKey, 7500) < 0.5 ? -1.0 : 1.0;
                return sign * lerp(SCARP_MIN, SCARP_MAX, hash01(seed, p.pairKey, 7600))
                    * scaleF * fault * bump(p.tn, 0.15, 0.2);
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

    /** 线性插值值噪声：一阶不连续，用于边界撕裂（真折角而非圆滑弯）。 */
    private static double noiseLinear(long seed, double x, double z, double wl) {
        long os = mix(seed, 4242L);
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = x / wl - gx, fz = z / wl - gz;
        double v00 = lattice(os, gx, gz), v10 = lattice(os, gx + 1, gz);
        double v01 = lattice(os, gx, gz + 1), v11 = lattice(os, gx + 1, gz + 1);
        return (v00 + (v10 - v00) * fx + (v01 - v00) * fz + (v00 - v10 - v01 + v11) * fx * fz) * 2.0 - 1.0;
    }

    /** 脊线噪声（0048）：1-|noise| 多倍频——山脊尖、谷地宽，山的内部结构。 */
    private static double ridgedNoise(long seed, double x, double z, double wl, int oct) {
        double sum = 0, amp = 1, norm = 0;
        for (int o = 0; o < oct; o++) {
            long os = mix(seed, 8888L + o);
            double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
            double fx = smooth(x / wl - gx), fz = smooth(z / wl - gz);
            double v00 = lattice(os, gx, gz), v10 = lattice(os, gx + 1, gz);
            double v01 = lattice(os, gx, gz + 1), v11 = lattice(os, gx + 1, gz + 1);
            double n = lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz) * 2.0 - 1.0;
            double ridge = 1.0 - Math.abs(n);   // 脊线
            ridge *= ridge;                       // 锐化
            sum += amp * ridge;
            norm += amp;
            amp *= 0.55;
            wl *= 0.5;
        }
        return sum / norm;   // 0..1，脊线处=1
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
