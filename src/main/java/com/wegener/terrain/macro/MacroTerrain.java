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
    static final double WARP_PLATE_AMP = 500, WARP_PLATE_WL = 2048;   // 板块场中波弯曲
    static final int WARP_PLATE_OCT = 2;
    static final double ARC_AMP = 2600, ARC_WL = 16000;               // 长波弧度（0040 加强：长条带大弧度弯曲）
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
    static final double PASSIVE_PAIR_CHANCE = 0.45;    // 被动板块对（无构造带宽、宽陆架）

    // ===== 地壳场 =====
    static final double CRUST_WAVELENGTH = 4096;
    static final int CRUST_LOW_OCTAVES = 5;            // 4096→256（大轮廓）
    static final double CRUST_HIGH_WAVELENGTH = 128;   // 128→32（细节，受粗糙度分区调制）
    static final int CRUST_HIGH_OCTAVES = 3;
    static final double CRUST_LOW_WEIGHT = 0.7, CRUST_HIGH_WEIGHT = 0.3;
    static final double CRUST_THRESHOLD = -0.04;      // 探针标定（多种子均值口径）
    static final double SHELF_WIDTH = 0.06;            // 被动边缘陆架宽（最大值）
    static final double SHELF_COLLAPSE_NEAR = 0.25, SHELF_COLLAPSE_FAR = 0.85; // 主动边缘塌缩带
    static final double CONT_BASE = 73;
    static final double OCEAN_BASE = -42;

    // ===== 板块镶嵌（0037：递归断层分裂——二维分形结构+扰动，用户方案）=====
    static final double ROOT_LATTICE = 12800;           // 根层粗 Voronoi 胞元尺度
    static final int SPLIT_MAX_DEPTH = 7;               // 最大分裂深度（最小板块 ~100 格）
    static final double[] SPLIT_BASE_P = {0.50, 0.62, 0.42, 0.24, 0.13, 0.07, 0.03, 0.01}; // p0=不分裂概率的补：整根巨板（安静）；带内深裂（计数）
    static final double SPLIT_BELT_GAIN = 2.3;          // 活动带内分裂概率放大上限（带内深裂供计数）
    static final double SPLIT_NEARFAULT_BOOST = 1.10;   // 断层邻近分裂加成：变形带碎屑化（防级联过裂）
    static final double STRAND_WL = 600;                // 山链/海沟沿走向股束间断（治绝境长城）
    static final double CHILD_OFFSET_FRAC = 0.22;       // 子代代表点沿法向偏移（保持分裂线穿胞内）
    static final double ROOT_JITTER_FRAC = 0.45;
    static final double ORIENT_WAVELENGTH = 16000;     // 区域走向场：统一空间度量（边界保持直线）
    static final int ORIENT_OCTAVES = 2;
    static final double ANISO_REG_MIN = 0.72;          // 区域度量椭圆度（统一施加，无圆弧）
    static final double STRESS_WL = 22000;             // 区域应力场（0041：放宽——15000 致面条化，0039 的 20000 最好）
    static final int STRESS_OCT = 2;
    static final double STRESS_DEV = Math.PI / 4.0;    // 断层角偏差（±45°，0041：打破平行面条）
    static final double STRESS_INHERIT = 0.28;         // 子断层向父拉近（0041：降低——0.4 传播过强致面条）
    static final double ROUGH_PLATE_WL = 8000;         // 中频粗糙度分区（大凹凸；0040 双频段）
    static final double ROUGH_PLATE_MIN = 0.2, ROUGH_PLATE_MAX = 2.2;
    static final double ROUGH_FINE_WL = 2500;          // 细裂纹粗糙度分区（独立于中频）
    static final double ROUGH_FINE_MIN = 0.25, ROUGH_FINE_MAX = 2.0;
    static final double TEAR1_AMP = 260, TEAR1_WL = 900;   // 撕裂三尺度（全线性插值=真折点，犬牙交错）
    static final double TEAR2_AMP = 130, TEAR2_WL = 280;
    static final double TEAR3_AMP = 60, TEAR3_WL = 90;
    static final double ACTIVITY_WAVELENGTH = 12000;  // 活动带场（0036：零等值线=蜿蜒构造带）
    static final int ACTIVITY_OCTAVES = 1;            // 单倍频：带=长而光滑的 sweeping 曲线（0039）
    static final double BELT_HALF_WIDTH = 0.28;       // 带半宽（|场值|域值，控制带宽）
    static final double POLARITY_LAND_BIAS = 0.08;     // 极性-地壳耦合（定性不定量：因果保留，方差让位于组织场）
    static final double PLATE_CONT_CHANCE = 0.40;      // 板块大陆极性概率（动力学用，与地壳场独立）
    static final double SUBDUCT_LIGHTER_BIAS = 0.80;   // 轻板块俯冲的先验概率

    // ===== 边界带空间宽度（固定格数，不再随权重放大，0031）=====
    static final double T_NARROW = 250;   // 海沟/裂谷/前渊
    static final double T_MID = 450;      // 山系
    static final double T_WIDE = 1300;    // 陆架塌缩（主动/被动边缘）

    // ===== 构造幅度 =====
    static final double COLLISION_MIN = 200, COLLISION_MAX = 330;    // 仰冲侧山系
    static final double FOREDEEP_MIN = 15, FOREDEEP_MAX = 30;        // 碰撞俯冲侧前渊
    static final double TRENCH_MIN = 50, TRENCH_MAX = 90;            // 海沟（深而窄、锋利）
    static final double ARC_MIN = 120, ARC_MAX = 220;                // 火山弧（偏内陆侧）
    static final double RIDGE_TOP_MIN = 50, RIDGE_TOP_MAX = 55;
    static final double RIDGE_AXIAL_MIN = 10, RIDGE_AXIAL_MAX = 15;  // 轴部裂谷
    static final double SCARP_MIN = 8, SCARP_MAX = 20;
    static final double TRANSFORM_CHANCE = 0.15;
    static final double RELIEF_SCALE_EXP = 0.5, RELIEF_SCALE_REF = 2048;
    static final double FAULT_WAVELENGTH = 150;
    static final double SUTURE_W = 500;              // 古缝合线半宽（巨板内部隐伏裂痕，0040）
    static final double SUTURE_MIN = 3, SUTURE_MAX = 10;  // 缝合线幅度
    static final double SUTURE_MIN_SCALE = 1500;     // 小于此尺度不留缝合线
    static final double UNDULATION_WAVELENGTH = 700;
    static final int UNDULATION_OCTAVES = 3;
    static final double UNDULATION_CONT = 6, UNDULATION_OCEAN = 1.5; // 深海平原近平
    static final double MIN_HEIGHT = -80;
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
        double polarityEase = smoothstep(0.15, 0.85, hit.tw);
        double crust = crust(seed, cwx, cwz) - regimeBias(seed, cwx, cwz)
            - (hit.bestCont ? -1.0 : 1.0) * POLARITY_LAND_BIAS * polarityEase;

        // 主动/被动边缘：仅活动边界塌缩陆架（安第斯型直插海沟）；被动板块对（大西洋型）宽架
        double tw = hit.passive ? 1.0 : hit.tw;
        double shelf = SHELF_WIDTH * (0.12 + 0.88 * smoothstep(SHELF_COLLAPSE_NEAR, SHELF_COLLAPSE_FAR, tw));
        double land01 = clamp01((crust - CRUST_THRESHOLD) / shelf * 0.5 + 0.5);
        double h = OCEAN_BASE + (CONT_BASE - OCEAN_BASE) * land01;

        if (hit.tn < 1.0 && !hit.passive) {
            double scaleF = Math.pow(hit.scale / RELIEF_SCALE_REF, RELIEF_SCALE_EXP);
            h += relief(seed, hit, scaleF, pwx, pwz, h);
        }

        h += noise(seed ^ 0xD41CCL, cwx, cwz, UNDULATION_WAVELENGTH, UNDULATION_OCTAVES)
            * (crust >= CRUST_THRESHOLD ? UNDULATION_CONT : UNDULATION_OCEAN);

        // 古缝合线（0040）：巨板内部的隐伏裂痕——时脊时谷的淡线状起伏，沿未分裂胞元的应力取向
        if (hit.sutureDist < SUTURE_W) {
            double amp = lerp(SUTURE_MIN, SUTURE_MAX, hash01(seed, hit.sutureKey, 9001));
            double sign = hash01(seed, hit.sutureKey, 9002) < 0.5 ? -1.0 : 1.0;
            double fade = 1.0 - hit.sutureDist / SUTURE_W;
            h += sign * amp * fade * faultFactorForSuture(seed, pwx, pwz);
        }
        return Math.max(MIN_HEIGHT, h);
    }

    // ===== 地壳场 =====

    private static double crust(long seed, double x, double z) {
        double low = noise(seed ^ 0xC3A5L, x, z, CRUST_WAVELENGTH, CRUST_LOW_OCTAVES);
        double rough = noise(seed ^ 0xC4B6DL, x, z, ROUGH_WAVELENGTH, ROUGH_OCTAVES) * 0.5 + 0.5; // 0..1
        double detailScale = lerp(ROUGH_DETAIL_MIN, ROUGH_DETAIL_MAX, rough);
        double high = noise(seed ^ 0xC5C7EL, x, z, CRUST_HIGH_WAVELENGTH, CRUST_HIGH_OCTAVES);
        return CRUST_LOW_WEIGHT * low + CRUST_HIGH_WEIGHT * detailScale * high;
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
        double sutureDist = Double.MAX_VALUE;  // 古缝合线距离（0040：未分裂胞元的隐伏断层）
        long sutureKey;
        double sutureScale;
    }

    /** 统一板块域扭曲（平滑长波 + 线性插值撕裂），height/plateKey/crustValue 共用。 */
    private static double[] warpPlate(long seed, double x, double z) {
        double roughM = lerp(ROUGH_PLATE_MIN, ROUGH_PLATE_MAX,
            0.5 + 0.5 * noise(seed ^ 0xA8EF5L, x, z, ROUGH_PLATE_WL, 2));
        double roughF = lerp(ROUGH_FINE_MIN, ROUGH_FINE_MAX,
            0.5 + 0.5 * noise(seed ^ 0xA9FA6L, x, z, ROUGH_FINE_WL, 2));
        double wx = x + ARC_AMP * noise(seed ^ 0xA0FA1L, x, z, ARC_WL, ARC_OCT)
            + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + roughM * TEAR1_AMP * noiseLinear(seed ^ 0xA39FBL, x, z, TEAR1_WL)
            + roughF * TEAR2_AMP * noiseLinear(seed ^ 0xA49FCL, x, z, TEAR2_WL)
            + roughF * roughF * TEAR3_AMP * noiseLinear(seed ^ 0xA6BFEL, x, z, TEAR3_WL);
        double wz = z + ARC_AMP * noise(seed ^ 0xA1EB2L, x, z, ARC_WL, ARC_OCT)
            + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + roughM * TEAR1_AMP * noiseLinear(seed ^ 0xA5AFDL, x, z, TEAR1_WL)
            + roughF * TEAR2_AMP * noiseLinear(seed ^ 0xA6CD3L, x, z, TEAR2_WL)
            + roughF * roughF * TEAR3_AMP * noiseLinear(seed ^ 0xA7DE4L, x, z, TEAR3_WL);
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
        double parentAng = Double.NaN;                      // 父断层角（断裂带跨胞传播，0039）
        PlateHit hit0 = new PlateHit();
        for (int d = 0; d < SPLIT_MAX_DEPTH; d++) {
            double p = Math.min(0.97, SPLIT_BASE_P[d] * (1.0 + SPLIT_BELT_GAIN * beltActivity(seed, px, pz)));
            if (nearFault && d >= 2) {                 // 仅深层碎屑化：巨板主体保住，边缘扇贝化
                p = Math.min(0.97, p * SPLIT_NEARFAULT_BOOST);
            }
            if (hash01(seed, id, 3001) >= p) {
                if (cell >= SUTURE_MIN_SCALE) {             // 古缝合线：未分裂胞元的隐伏断层（0040）
                    double sang = faultAngle(seed, id, px, pz, parentAng);
                    double sd = Math.abs((x - px) * Math.cos(sang) + (z - pz) * Math.sin(sang));
                    if (sd < hit0.sutureDist) {
                        hit0.sutureDist = sd;
                        hit0.sutureKey = id;
                        hit0.sutureScale = cell;
                    }
                }
                break;                                      // 不再分裂：叶子=板块
            }
            // 断层取向（0039 方向性）：区域应力角 + ±30° 有界偏差 + 父断层继承——
            // 局部断层近平行（狭长板块/平行微板块条带），边界链成贯穿性长线理
            double ang = faultAngle(seed, id, px, pz, parentAng);
            parentAng = ang;
            double nx2 = Math.cos(ang), nz2 = Math.sin(ang);
            double side = (x - px) * nx2 + (z - pz) * nz2;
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

        PlateHit hit = hit0;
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

    /** 断层取向：区域应力角+±30°有界偏差+父继承（0039/0040 共用）。 */
    private static double faultAngle(long seed, long id, double px, double pz, double parentAng) {
        double stressAng = Math.atan2(
            noise(seed ^ 0xB1B2CL, px, pz, STRESS_WL, STRESS_OCT),
            noise(seed ^ 0xB2C3DL, px, pz, STRESS_WL, STRESS_OCT));
        double dev = (hash01(seed, id, 3002) - 0.5) * 2.0 * STRESS_DEV;
        double ang = stressAng + dev;
        if (!Double.isNaN(parentAng)) {
            double delta = ang - parentAng;
            while (delta > Math.PI) {
                delta -= 2.0 * Math.PI;
            }
            while (delta < -Math.PI) {
                delta += 2.0 * Math.PI;
            }
            ang = parentAng + (1.0 - STRESS_INHERIT) * delta;
        }
        return ang;
    }

    private static boolean polarity(long seed, long plateId) {
        return hash01(seed, plateId, 55) < PLATE_CONT_CHANCE;
    }

    private static long pack(int level, long cell) {
        return ((long) level << 40) ^ (cell * 0x9E3779B97F4A7C15L);
    }

    // ===== 边界动力学（按板块对定型，整段稳定，0031）=====

    private static double relief(long seed, PlateHit p, double scaleF, double wx, double wz, double hNow) {
        // 股束间断（0038）：λ600 走向门控 + λ150 破碎——连续长墙变断续山链段
        double strand = smoothstep(0.06, 0.30, Math.abs(noise(seed ^ 0xE61F8L, wx, wz, STRAND_WL, 2)));
        double fault = (0.5 + 0.5 * strand) * (0.7 + 0.6 * (noise(seed ^ 0xE51F7L, wx, wz, FAULT_WAVELENGTH, 2) * 0.5 + 0.5));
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
                    return lerp(COLLISION_MIN, COLLISION_MAX, hash01(seed, p.pairKey, 7100))
                        * scaleF * fault * bump(p.tm, 0.30, 0.40);
                }
                return -lerp(FOREDEEP_MIN, FOREDEEP_MAX, hash01(seed, p.pairKey, 7150)) * bump(p.tn, 0.05, 0.10);
            case 1: // 俯冲：俯冲侧深窄海沟，仰冲侧火山弧（偏内陆）——安第斯型对峙
                if (bestSubducts) {
                    return -lerp(TRENCH_MIN, TRENCH_MAX, hash01(seed, p.pairKey, 7200))
                        * scaleF * fault * bump(p.tn, 0.06, 0.08);
                }
                return lerp(ARC_MIN, ARC_MAX, hash01(seed, p.pairKey, 7300))
                    * scaleF * fault * bump(p.tn, 0.45, 0.35);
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

    private static double faultFactorForSuture(long seed, double wx, double wz) {
        double strand = smoothstep(0.10, 0.35, Math.abs(noise(seed ^ 0xE72F9L, wx, wz, 900, 2)));
        return 0.4 + 0.6 * strand;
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
