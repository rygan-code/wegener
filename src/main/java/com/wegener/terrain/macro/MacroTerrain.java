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
    static final double WARP_PLATE_AMP = 500, WARP_PLATE_WL = 2048;   // 板块场：边界局部近直
    static final int WARP_PLATE_OCT = 2;
    static final double WARP_CRUST_AMP = 1200, WARP_CRUST_WL = 1024;  // 地壳场：海岸分形
    static final int WARP_CRUST_OCT = 3;
    static final double PERSISTENCE = 0.58;

    // ===== 区域分异场（0032：打破全图统计均质）=====
    static final double REGIME_WAVELENGTH = 12000, REGIME_LAND_BIAS = 0.10; // 海陆组织：大陆群/宽洋盆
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
    static final double CRUST_THRESHOLD = -0.005;      // 探针标定（0033 极性耦合后重标，35-45 带内下段）
    static final double SHELF_WIDTH = 0.06;            // 被动边缘陆架宽（最大值）
    static final double SHELF_COLLAPSE_NEAR = 0.25, SHELF_COLLAPSE_FAR = 0.85; // 主动边缘塌缩带
    static final double CONT_BASE = 73;
    static final double OCEAN_BASE = -42;

    // ===== 板块镶嵌 =====
    static final double PLATE_LATTICE = 3200;
    static final int PLATE_LOOKUP = 4;                 // 覆盖 WEIGHT_MAX 势力半径（0033）
    static final double WEIGHT_MIN = 0.35, WEIGHT_ALPHA = 1.0, WEIGHT_MAX = 5.0; // 重尾更重（0033）
    static final double ANISO_MIN = 0.5;
    static final double ORIENT_WAVELENGTH = 16000;     // 区域走向场：边界成条带走向（0033）
    static final int ORIENT_OCTAVES = 2;
    static final double ORIENT_BLEND = 0.5;            // 板块朝向向区域场对齐的比例
    static final double POLARITY_LAND_BIAS = 0.15;     // 极性-地壳耦合强度（0033：修因果断裂）
    static final double JITTER_FRAC = 0.4;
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
        double pwx = x + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
        double pwz = z + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
        PlateHit hit = plateAt(seed, pwx, pwz);
        double polarityEase = smoothstep(0.15, 0.85, hit.tw);
        return crust(seed, wx, wz) - regimeBias(seed, wx, wz)
            - (hit.bestCont ? -1.0 : 1.0) * POLARITY_LAND_BIAS * polarityEase;
    }

    /** 探针钩子：终端板块键。 */
    public static long plateKey(double x, double z) {
        long seed = requireSeed();
        double wx = x + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
        double wz = z + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
        return plateAt(seed, wx, wz).key;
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
        double pwx = x + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
        double pwz = z + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT);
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
    }

    private static PlateHit plateAt(long seed, double x, double z) {
        double s = PLATE_LATTICE;
        long cx = (long) Math.floor(x / s);
        long cz = (long) Math.floor(z / s);
        double bestScore = Double.MAX_VALUE, secondScore = Double.MAX_VALUE;
        double bestX = 0, bestZ = 0, secondX = 0, secondZ = 0;
        long bestCx = 0, bestCz = 0, secondCx = 0, secondCz = 0;
        double bestWeight = WEIGHT_MIN;
        for (int dx = -PLATE_LOOKUP; dx <= PLATE_LOOKUP; dx++) {
            for (int dz = -PLATE_LOOKUP; dz <= PLATE_LOOKUP; dz++) {
                long gx = cx + dx, gz = cz + dz;
                double jx = (hash01(seed, pack(0, gx), pack(7, gz)) - 0.5) * JITTER_FRAC * s;
                double jz = (hash01(seed, pack(13, gx), pack(19, gz)) - 0.5) * JITTER_FRAC * s;
                double sx = (gx + 0.5) * s + jx;
                double sz = (gz + 0.5) * s + jz;
                double w = weight(seed, gx, gz);
                double ddx = x - sx, ddz = z - sz;
                double theta = 2.0 * Math.PI * hash01(seed, pack(41, gx), pack(43, gz));
                double aniso = lerp(ANISO_MIN, 1.0, hash01(seed, pack(45, gx), pack(47, gz)));
                // 区域走向场：板块长轴向区域走向对齐一半（边界成条带，0033）
                double ox = noise(seed ^ 0xF1731L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES);
                double oz = noise(seed ^ 0xF2842L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES);
                double ax = Math.cos(theta) * (1.0 - ORIENT_BLEND) + ox * ORIENT_BLEND;
                double az = Math.sin(theta) * (1.0 - ORIENT_BLEND) + oz * ORIENT_BLEND;
                double alen = Math.sqrt(ax * ax + az * az) + 1e-9;
                ax /= alen; az /= alen;
                double u = ddx * ax + ddz * az;
                double v = -ddx * az + ddz * ax;
                double d2 = (u / aniso) * (u / aniso) + (v * aniso) * (v * aniso);
                double score = Math.sqrt(d2) / w;
                if (score < bestScore) {
                    secondScore = bestScore;
                    secondX = bestX; secondZ = bestZ; secondCx = bestCx; secondCz = bestCz;
                    bestScore = score; bestX = sx; bestZ = sz; bestCx = gx; bestCz = gz; bestWeight = w;
                } else if (score < secondScore) {
                    secondScore = score; secondX = sx; secondZ = sz; secondCx = gx; secondCz = gz;
                }
            }
        }
        PlateHit hit = new PlateHit();
        // 固定空间宽度（score 差 × 本板块权重 ≈ 空间距离，不再随权重放大成光环）
        double gapSpatial = (secondScore - bestScore) * bestWeight;
        hit.tn = Math.min(1.0, gapSpatial / T_NARROW);
        hit.tm = Math.min(1.0, gapSpatial / T_MID);
        hit.tw = Math.min(1.0, gapSpatial / T_WIDE);
        hit.scale = bestWeight * PLATE_LATTICE;
        hit.pairKey = mix(pack(200, bestCx), pack(240, bestCz)) ^ mix(pack(200, secondCx), pack(240, secondCz));
        hit.bestCont = polarity(seed, bestCx, bestCz);
        hit.secondCont = polarity(seed, secondCx, secondCz);
        hit.bestLighter = bestWeight <= weight(seed, secondCx, secondCz);
        hit.key = mix(pack(200, bestCx), pack(240, bestCz));
        hit.passive = hash01(seed, hit.pairKey, 7001) < PASSIVE_PAIR_CHANCE; // 板块对活动性（沿界稳定）
        return hit;
    }

    private static double weight(long seed, long gx, long gz) {
        double u = hash01(seed, pack(31, gx), pack(37, gz));
        return Math.min(WEIGHT_MIN * Math.pow(1.0 - u, -1.0 / WEIGHT_ALPHA), WEIGHT_MAX);
    }

    private static boolean polarity(long seed, long gx, long gz) {
        return hash01(seed, pack(51, gx), pack(53, gz)) < PLATE_CONT_CHANCE;
    }

    private static long pack(int level, long cell) {
        return ((long) level << 40) ^ (cell * 0x9E3779B97F4A7C15L);
    }

    // ===== 边界动力学（按板块对定型，整段稳定，0031）=====

    private static double relief(long seed, PlateHit p, double scaleF, double wx, double wz, double hNow) {
        double fault = 0.7 + 0.6 * (noise(seed ^ 0xE51F7L, wx, wz, FAULT_WAVELENGTH, 2) * 0.5 + 0.5);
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
