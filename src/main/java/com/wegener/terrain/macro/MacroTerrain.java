package com.wegener.terrain.macro;

import java.util.concurrent.atomic.AtomicLong;

/**
 * W1 宏观地形核心（决策0030 分形重写）。
 *
 * <p>结构：共用域扭曲 → 分形地壳场（海陆之形，阈值交线=海岸线）+
 * 层级哈希 Voronoi 板块镶嵌（构造之骨，无周期、幂律尺寸涌现）+ 边界构造力
 * （两侧地壳判型、幅度∝√板块尺度）。纯函数 (种子,x,z)→高程；种子经
 * {@link #bindSeed} 绑定（单主世界假设，0029 §三）。全部常量登记 PARAMETERS「W1（0030）」。</p>
 */
public final class MacroTerrain {

    // ===== 域扭曲 =====
    static final double WARP_AMPLITUDE = 1200;
    static final double WARP_WAVELENGTH = 1024;
    static final int WARP_OCTAVES = 3;
    static final double PERSISTENCE = 0.58;

    // ===== 地壳场 =====
    static final double CRUST_WAVELENGTH = 4096;
    static final int CRUST_OCTAVES = 8;   // 4096→32，高频提升海岸线分形维数
    static final double CRUST_THRESHOLD = 0.07;        // 探针标定（陆地占比 35-45 带内，plate_stats.jsh）
    static final double SHELF_WIDTH = 0.06;            // 阈值附近均衡过渡宽（大陆架）
    static final double CONT_BASE = 73;
    static final double OCEAN_BASE = -42;

    // ===== 板块镶嵌：单层格点 + 重尾权重（幂律尺寸涌现，0030 等价实现）=====
    static final double PLATE_LATTICE = 3200;          // 每窗口站点数 ≈ (24000/3200)² ≈ 56
    static final int PLATE_LOOKUP = 3;                 // ±3 格点邻域（覆盖最大权重的势力半径）
    static final double WEIGHT_MIN = 0.35;
    static final double WEIGHT_ALPHA = 1.1;            // Pareto 指数（探针标定 top-7 份额）
    static final double WEIGHT_MAX = 4.0;
    static final double BOUNDARY_FRAC = 0.18;          // 边界接近度归一化：gap/(BOUNDARY_FRAC×格距)
    static final double JITTER_FRAC = 0.4;
    static final double ANISO_MIN = 0.5;             // 各向异性下限（0.5=2:1 长条势力，圆环消除）
    static final double FAULT_WAVELENGTH = 150;      // 边界破碎（断层质感）扰动波长

    // ===== 构造与起伏 =====
    static final double COLLISION_MIN = 150, COLLISION_MAX = 280;
    static final double TRENCH_MIN = 30, TRENCH_MAX = 60;
    static final double ARC_MIN = 80, ARC_MAX = 150;
    static final double RIDGE_TOP_MIN = 50, RIDGE_TOP_MAX = 55;
    static final double SCARP_MIN = 8, SCARP_MAX = 20;
    static final double TRANSFORM_CHANCE = 0.15;
    static final double RELIEF_SCALE_EXP = 0.5;        // 幅度 ∝ (scale/2048)^EXP
    static final double RELIEF_SCALE_REF = 2048;
    static final double UNDULATION_WAVELENGTH = 700;
    static final int UNDULATION_OCTAVES = 3;
    static final double UNDULATION_CONT = 8, UNDULATION_OCEAN = 4;
    static final double MIN_HEIGHT = -60;
    static final double SURFACE_TRANSITION = 8.0;

    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private MacroTerrain() {}

    /** 由 WegenerChunkGenerator.createState 调用；先于任何区块生成（0029 §三）。 */
    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
    }

    /** 探针钩子（W1 门禁/标定，tools/plate_stats.jsh 使用）：地壳场值。 */
    public static double crustValue(double x, double z) {
        long seed = requireSeed();
        double wx = x + WARP_AMPLITUDE * noise(seed ^ 0xA17E9L, x, z, WARP_WAVELENGTH, WARP_OCTAVES);
        double wz = z + WARP_AMPLITUDE * noise(seed ^ 0xB28EFL, x, z, WARP_WAVELENGTH, WARP_OCTAVES);
        return crust(seed, wx, wz);
    }

    /** 探针钩子：终端板块键（层级+格坐标，统计板块数量/尺寸分布用）。 */
    public static long plateKey(double x, double z) {
        long seed = requireSeed();
        double wx = x + WARP_AMPLITUDE * noise(seed ^ 0xA17E9L, x, z, WARP_WAVELENGTH, WARP_OCTAVES);
        double wz = z + WARP_AMPLITUDE * noise(seed ^ 0xB28EFL, x, z, WARP_WAVELENGTH, WARP_OCTAVES);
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
        // 共用域扭曲（地壳场与板块场共享 → 边界形状同谱弯曲）
        double wx = x + WARP_AMPLITUDE * noise(seed ^ 0xA17E9L, x, z, WARP_WAVELENGTH, WARP_OCTAVES);
        double wz = z + WARP_AMPLITUDE * noise(seed ^ 0xB28EFL, x, z, WARP_WAVELENGTH, WARP_OCTAVES);

        double crust = crust(seed, wx, wz);
        double land = clamp01((crust - CRUST_THRESHOLD) / SHELF_WIDTH * 0.5 + 0.5); // 0=洋 1=陆，架间平滑
        double h = OCEAN_BASE + (CONT_BASE - OCEAN_BASE) * land;

        PlateHit plate = plateAt(seed, wx, wz);
        if (plate.t < 1.0) {
            double crustOther = crust(seed, plate.nx, plate.nz);
            boolean hereCont = crust >= CRUST_THRESHOLD;
            boolean otherCont = crustOther >= CRUST_THRESHOLD;
            double scaleF = Math.pow(plate.scale / RELIEF_SCALE_REF, RELIEF_SCALE_EXP);
            h += relief(seed, plate, hereCont, otherCont, scaleF, wx, wz, h);
        }

        h += noise(seed ^ 0xD41CCL, wx, wz, UNDULATION_WAVELENGTH, UNDULATION_OCTAVES)
            * (crust >= CRUST_THRESHOLD ? UNDULATION_CONT : UNDULATION_OCEAN);
        return Math.max(MIN_HEIGHT, h);
    }

    // ===== 地壳场 =====

    private static double crust(long seed, double x, double z) {
        return noise(seed ^ 0xC3A5L, x, z, CRUST_WAVELENGTH, CRUST_OCTAVES);
    }

    // ===== 板块层级 =====

    private static final class PlateHit {
        double t;          // 0=边界, ≥1=板内（跨层最小归一化间隙）
        double scale;      // 终止层格距（板块尺度）
        double nx, nz;     // 对侧采样点（邻块站点）
        long pairA, pairB; // 对型哈希用（层号×格子坐标）
        long key;          // 终端板块键（探针统计用）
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
                double cos = Math.cos(theta), sin = Math.sin(theta);
                double u = ddx * cos + ddz * sin;
                double v = -ddx * sin + ddz * cos;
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
        hit.t = Math.min(1.0, (secondScore - bestScore) / (BOUNDARY_FRAC * s));
        hit.nx = (x + secondX) * 0.5;
        hit.nz = (z + secondZ) * 0.5;
        hit.pairA = pack(32, bestCx) ^ pack(33, bestCz);
        hit.pairB = pack(64, secondCx) ^ pack(65, secondCz);
        hit.scale = bestWeight * PLATE_LATTICE;              // 势力直径 ≈ 权重×格距
        hit.key = mix(pack(200, bestCx), pack(240, bestCz));
        return hit;
    }

    /** Pareto 重尾权重：territory ∝ w²，幂律板块尺寸由此涌现。 */
    private static double weight(long seed, long gx, long gz) {
        double u = hash01(seed, pack(31, gx), pack(37, gz));
        double w = WEIGHT_MIN * Math.pow(1.0 - u, -1.0 / WEIGHT_ALPHA);
        return Math.min(w, WEIGHT_MAX);
    }

    private static long pack(int level, long cell) {
        return ((long) level << 40) ^ (cell * 0x9E3779B97F4A7C15L);
    }

    // ===== 构造 relief =====

    private static double relief(long seed, PlateHit p, boolean hereCont, boolean otherCont, double scaleF,
                                 double wx, double wz, double hNow) {
        double fault = 0.7 + 0.6 * (noise(seed ^ 0xE51F7L, wx, wz, FAULT_WAVELENGTH, 2) * 0.5 + 0.5);
        int kind = hereCont && otherCont ? 0 : (!hereCont && !otherCont ? 2 : 1);
        long pair = p.pairA ^ p.pairB;
        if (hash01(seed, pair, 7000) < TRANSFORM_CHANCE) {
            kind = 3;
        }
        double t = p.t;
        switch (kind) {
            case 0:
                return lerp(COLLISION_MIN, COLLISION_MAX, hash01(seed, pair, 7100)) * scaleF * fault * bump(t, 0.25, 0.25);
            case 1:
                if (!hereCont) {
                    return -lerp(TRENCH_MIN, TRENCH_MAX, hash01(seed, pair, 7200)) * scaleF * fault * bump(t, 0.05, 0.15);
                }
                return lerp(ARC_MIN, ARC_MAX, hash01(seed, pair, 7300)) * scaleF * fault * bump(t, 0.35, 0.25);
            case 2: {
                // 轴部完全拉向洋脊顶（原 ×0.5 折半为实现 bug，脊顶只到 +4..8 不可见）
                double top = lerp(RIDGE_TOP_MIN, RIDGE_TOP_MAX, hash01(seed, pair, 7400));
                return (top - hNow) * bump(t, 0.0, 0.5);
            }
            default:
                double sign = hash01(seed, pair, 7500) < 0.5 ? -1.0 : 1.0;
                return sign * lerp(SCARP_MIN, SCARP_MAX, hash01(seed, pair, 7600)) * scaleF * fault * bump(t, 0.15, 0.2);
        }
    }

    private static double bump(double t, double c, double w) {
        double d = Math.abs(t - c);
        return d >= w ? 0.0 : 1.0 - d / w;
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
