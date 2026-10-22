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
    static final double CRUST_THRESHOLD = -0.09;      // 探针标定（多种子均值口径）
    static final double SHELF_WIDTH = 0.06;            // 被动边缘陆架宽（最大值）
    static final double SHELF_COLLAPSE_NEAR = 0.25, SHELF_COLLAPSE_FAR = 0.85; // 主动边缘塌缩带
    static final double CONT_BASE = 73;
    static final double OCEAN_BASE = -42;

    // ===== 板块镶嵌（0034 推翻重做：三级等权格点，直线锐角多边形板块）=====
    static final double[] LEVEL_LATTICE = {12800, 4267, 2133};   // 巨/中/残块三级
    static final double[] LEVEL_TERMINAL_Q = {0.55, 0.30, 1.0};  // 各层终止概率（尺寸谱调参）
    static final double JITTER_FRAC = 0.35;
    static final double ORIENT_WAVELENGTH = 16000;     // 区域走向场：统一空间度量（边界保持直线）
    static final int ORIENT_OCTAVES = 2;
    static final double ANISO_REG_MIN = 0.72;          // 区域度量椭圆度（统一施加，无圆弧）
    static final double TEAR_SMOOTH_AMP = 90, TEAR_SMOOTH_WL = 600;  // 边界撕裂-中频（平滑：自然锯齿）
    static final double TEAR_FINE_AMP = 50, TEAR_FINE_WL = 160;      // 边界撕裂-细频（线性=真折角）
    static final double ACTIVITY_WAVELENGTH = 9000;   // 活动带场：微板块沿带碎裂（0035）
    static final int ACTIVITY_OCTAVES = 2;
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

    /** 统一板块域扭曲（平滑长波 + 线性插值撕裂），height/plateKey/crustValue 共用。 */
    private static double[] warpPlate(long seed, double x, double z) {
        double wx = x + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + TEAR_SMOOTH_AMP * noise(seed ^ 0xA39FBL, x, z, TEAR_SMOOTH_WL, 2)
            + TEAR_FINE_AMP * noiseLinear(seed ^ 0xA49FCL, x, z, TEAR_FINE_WL);
        double wz = z + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + TEAR_SMOOTH_AMP * noise(seed ^ 0xA5AFDL, x, z, TEAR_SMOOTH_WL, 2)
            + TEAR_FINE_AMP * noiseLinear(seed ^ 0xA6BFEL, x, z, TEAR_FINE_WL);
        return new double[] {wx, wz};
    }

    private static boolean terminal(long seed, int lvl, long gx, long gz) {
        if (lvl >= LEVEL_LATTICE.length - 1) {
            return true;
        }
        // 活动带场（0035）：带内细分概率放大（微板块沿带碎裂），安静区巨板块完整。
        // t∈[0,1]：0=最安静 1=最活跃；L0 放大最猛（安静区整块成巨板），细层温和。
        double lat = LEVEL_LATTICE[lvl];
        double act = 0.5 + 0.5 * noise(seed ^ 0xADCF1L, (gx + 0.5) * lat, (gz + 0.5) * lat,
            ACTIVITY_WAVELENGTH, ACTIVITY_OCTAVES);
        double gain = lvl == 0 ? lerp(1.55, 0.20, act) : lerp(1.35, 0.35, act);
        double q = Math.max(0.02, Math.min(0.95, LEVEL_TERMINAL_Q[lvl] * gain));
        return hash01(seed, pack(60 + lvl, gx), pack(62 + lvl, gz)) < q;
    }

    private static PlateHit plateAt(long seed, double x, double z) {
        // 统一区域度量（对所有站点一致施加：边界保持直线，板块区域成条带走向）
        double ox = noise(seed ^ 0xF1731L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES);
        double oz = noise(seed ^ 0xF2842L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES);
        double olen = Math.sqrt(ox * ox + oz * oz) + 1e-9;
        ox /= olen; oz /= olen;
        double aniso = lerp(ANISO_REG_MIN, 1.0, 0.5 + 0.5 * noise(seed ^ 0xF3953L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES));

        double bestScore = Double.MAX_VALUE, secondScore = Double.MAX_VALUE;
        long bestId = 0, secondId = 0;
        int bestLevel = 0;

        // 统一可见性：每层 3×3 收集「存在」的站点（存在=父链全部未终止且本层终止）。
        // 不做包含格下降短路——所有层级站点对任意点对称可见，边界一律为垂直平分线段
        // （0034b：修 0030 越界漏洞的镜像问题——巨板块单向不可见细站）。
        for (int lvl = 0; lvl < LEVEL_LATTICE.length; lvl++) {
            double lat = LEVEL_LATTICE[lvl];
            long cx = (long) Math.floor(x / lat);
            long cz = (long) Math.floor(z / lat);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long gx = cx + dx, gz = cz + dz;
                    if (!terminal(seed, lvl, gx, gz)) {
                        continue;                                  // 非终止格自身无站点（其细分站点在细层扫描中出现）
                    }
                    boolean exists = true;
                    for (int pl = lvl - 1; pl >= 0; pl--) {        // 父链全部未终止，站点才存在
                        double plat = LEVEL_LATTICE[pl];
                        if (terminal(seed, pl, (long) Math.floor(gx * lat / plat), (long) Math.floor(gz * lat / plat))) {
                            exists = false;
                            break;
                        }
                    }
                    if (!exists) {
                        continue;
                    }
                    double jx = (hash01(seed, pack(10 * lvl, gx), pack(7 + 10 * lvl, gz)) - 0.5) * JITTER_FRAC * lat;
                    double jz = (hash01(seed, pack(13 + 10 * lvl, gx), pack(19 + 10 * lvl, gz)) - 0.5) * JITTER_FRAC * lat;
                    double sx = (gx + 0.5) * lat + jx;
                    double sz = (gz + 0.5) * lat + jz;
                    double ddx = x - sx, ddz = z - sz;
                    double u = (ddx * ox + ddz * oz) / aniso;
                    double v = (-ddx * oz + ddz * ox) * aniso;
                    double score = Math.sqrt(u * u + v * v);       // 等权重：边界=垂直平分线段（直线）
                    if (score < bestScore) {
                        secondScore = bestScore; secondId = bestId;
                        bestScore = score; bestId = mix(pack(200 + lvl, gx), pack(240 + lvl, gz)); bestLevel = lvl;
                    } else if (score < secondScore) {
                        secondScore = score; secondId = mix(pack(200 + lvl, gx), pack(240 + lvl, gz));
                    }
                }
            }
        }

        PlateHit hit = new PlateHit();
        double gapSpatial = secondScore - bestScore;               // 等权：score 差即空间距离
        hit.tn = Math.min(1.0, gapSpatial / T_NARROW);
        hit.tm = Math.min(1.0, gapSpatial / T_MID);
        hit.tw = Math.min(1.0, gapSpatial / T_WIDE);
        hit.scale = LEVEL_LATTICE[bestLevel];
        hit.pairKey = bestId ^ secondId;
        hit.bestCont = polarity(seed, bestId);
        hit.secondCont = polarity(seed, secondId);
        hit.bestLighter = bestLevel >= 1;                          // 粗层=重，细层=轻（俯冲先验）
        hit.key = bestId;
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
