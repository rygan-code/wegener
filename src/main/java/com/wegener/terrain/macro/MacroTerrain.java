package com.wegener.terrain.macro;

import java.util.concurrent.atomic.AtomicLong;

/**
 * W1 宏观地形核心（L0 板块场 + L1 均衡/构造高程），决策0029。
 *
 * <p>纯函数：(种子, x, z) → 高程。种子经 {@link #bindSeed} 由生成器 createState 绑定
 *（单主世界假设，已登记决策0029 §三）。线程安全：种子 volatile 读，板块表按种子惰性构建。</p>
 *
 * <p>全部常量在 PARAMETERS.md「魏格纳 W1」登记；本注释不重复数值。</p>
 */
public final class MacroTerrain {

    // ===== 结构参数（PARAMETERS: W1-板块场）=====
    static final int PERIOD = 24000;          // 板块镶嵌周期（两轴）
    static final int CELL = 1500;             // 候选格点边长
    static final int CELLS = PERIOD / CELL;   // 每轴格点数 = 16
    static final int PLATES = 48;
    static final int MAJORS = 7;
    static final int CONTINENTAL_MAJORS = 3;  // 大陆板块配额（3/7×88%≈38% 陆地）
    static final int CONTINENTAL_MINORS = 12; // 小板块中的大陆数
    static final double MINOR_WEIGHT_MIN = 0.15;
    static final double MINOR_WEIGHT_MAX = 0.40;

    // ===== 高程参数（PARAMETERS: W1-高程）=====
    static final double CONT_BASE_MIN = 66, CONT_BASE_MAX = 80;
    static final double OCEAN_BASE_MIN = -36, OCEAN_BASE_MAX = -48;
    static final double UNDULATION_WAVELENGTH = 700;
    static final double UNDULATION_CONT = 8, UNDULATION_OCEAN = 4;
    static final double BOUNDARY_WIDTH = 300;        // score 差 → 归一化边界接近度
    static final double COLLISION_MIN = 150, COLLISION_MAX = 280;
    static final double TRENCH_MIN = 30, TRENCH_MAX = 60;
    static final double ARC_MIN = 80, ARC_MAX = 150;
    static final double RIDGE_TOP_MIN = 50, RIDGE_TOP_MAX = 55;
    static final double SCARP_MIN = 8, SCARP_MAX = 20;
    static final double TRANSFORM_CHANCE = 0.15;
    static final double MIN_HEIGHT = -60;             // 不低于世界底
    static final double SURFACE_TRANSITION = 8.0;     // 密度过渡厚度

    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);
    private static volatile long cachedSeed = Long.MIN_VALUE;
    private static volatile Plate[] cachedPlates = null;

    private MacroTerrain() {}

    /** 由 WegenerChunkGenerator.createState 调用；先于任何区块生成（决策0029 §三）。 */
    public static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
    }

    public static double height(double x, double z) {
        long seed = BOUND_SEED.get();
        if (seed == Long.MIN_VALUE) {
            throw new IllegalStateException("MacroTerrain 种子未绑定（应经 createState 在生成前绑定）"); // P5
        }
        Plate[] plates = plates(seed);
        return height(seed, plates, x, z);
    }

    // ===== 板块表 =====

    private static Plate[] plates(long seed) {
        long s = cachedSeed;
        Plate[] plates = cachedPlates;
        if (plates == null || s != seed) {
            plates = buildPlates(seed);
            cachedPlates = plates;
            cachedSeed = seed;
        }
        return plates;
    }

    private static Plate[] buildPlates(long seed) {
        // 256 个格点按种子哈希排序，前 48 个作为板块种子位（互异、无格点偏好）
        int[] order = new int[CELLS * CELLS];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        for (int i = order.length - 1; i > 0; i--) { // 种子化 Fisher-Yates
            int j = (int) (hash01(seed, 1000, i) * (i + 1));
            int t = order[i]; order[i] = order[j]; order[j] = t;
        }
        Plate[] plates = new Plate[PLATES];
        for (int k = 0; k < PLATES; k++) {
            int cellIdx = order[k];
            int ci = cellIdx % CELLS, cj = cellIdx / CELLS;
            double jx = (hash01(seed, 2000, k) - 0.5) * 0.8 * CELL;
            double jz = (hash01(seed, 3000, k) - 0.5) * 0.8 * CELL;
            double sx = ci * CELL + CELL * 0.5 + jx;
            double sz = cj * CELL + CELL * 0.5 + jz;
            boolean major = k < MAJORS;
            double weight = major ? 1.0
                : MINOR_WEIGHT_MIN + (MINOR_WEIGHT_MAX - MINOR_WEIGHT_MIN) * hash01(seed, 4000, k);
            boolean continental = major ? k < CONTINENTAL_MAJORS
                : hash01(seed, 5000, k) < (double) CONTINENTAL_MINORS / (PLATES - MAJORS);
            double base = continental
                ? lerp(CONT_BASE_MIN, CONT_BASE_MAX, hash01(seed, 6000, k))
                : lerp(OCEAN_BASE_MIN, OCEAN_BASE_MAX, hash01(seed, 6000, k));
            plates[k] = new Plate(k, sx, sz, weight, continental, base);
        }
        return plates;
    }

    // ===== 高程 =====

    private static double height(long seed, Plate[] plates, double x, double z) {
        int best = -1, second = -1;
        double bestScore = Double.MAX_VALUE, secondScore = Double.MAX_VALUE;
        for (Plate p : plates) {
            double dx = periodicDelta(x - p.sx);
            double dz = periodicDelta(z - p.sz);
            double score = Math.sqrt(dx * dx + dz * dz) / p.weight;
            if (score < bestScore) {
                second = best; secondScore = bestScore;
                best = p.id; bestScore = score;
            } else if (score < secondScore) {
                second = p.id; secondScore = score;
            }
        }
        Plate p1 = plates[best];
        double h = p1.base + undulation(seed, x, z, p1.continental);

        if (second >= 0) {
            Plate p2 = plates[second];
            double t = Math.min(1.0, (secondScore - bestScore) / BOUNDARY_WIDTH); // 0=边界, 1=板内
            double blend = 0.5 * (1.0 - t);
            h = h * (1.0 - blend) + p2.base * blend;
            h += boundaryRelief(seed, p1, p2, t);
        }
        return Math.max(MIN_HEIGHT, h);
    }

    private static double boundaryRelief(long seed, Plate a, Plate b, double t) {
        long pair = a.id < b.id ? mix(a.id, b.id) : mix(b.id, a.id);
        int kind;
        if (a.continental == b.continental) {
            kind = a.continental ? COLLISION : RIDGE;
        } else {
            kind = SUBDUCTION;
        }
        if (hash01(seed, pair, 7000) < TRANSFORM_CHANCE) {
            kind = TRANSFORM;
        }
        switch (kind) {
            case COLLISION:
                return lerp(COLLISION_MIN, COLLISION_MAX, hash01(seed, pair, 7100)) * bump(t, 0.25, 0.25);
            case SUBDUCTION: {
                // 所在侧：a 为大洋 → 海沟；a 为大陆 → 火山弧
                if (!a.continental) {
                    return -lerp(TRENCH_MIN, TRENCH_MAX, hash01(seed, pair, 7200)) * bump(t, 0.05, 0.15);
                }
                return lerp(ARC_MIN, ARC_MAX, hash01(seed, pair, 7300)) * bump(t, 0.35, 0.25);
            }
            case RIDGE: {
                double top = lerp(RIDGE_TOP_MIN, RIDGE_TOP_MAX, hash01(seed, pair, 7400));
                return (top - a.base) * bump(t, 0.0, 0.5); // 轴部抬向洋脊顶
            }
            default: {
                double sign = hash01(seed, pair, 7500) < 0.5 ? -1.0 : 1.0;
                return sign * lerp(SCARP_MIN, SCARP_MAX, hash01(seed, pair, 7600)) * bump(t, 0.15, 0.2);
            }
        }
    }

    private static final int COLLISION = 0, SUBDUCTION = 1, RIDGE = 2, TRANSFORM = 3;

    /** 三角剖面：中心 c、半宽 w。 */
    private static double bump(double t, double c, double w) {
        double d = Math.abs(t - c);
        return d >= w ? 0.0 : 1.0 - d / w;
    }

    /** 板内起伏：单倍频平滑值噪声。 */
    private static double undulation(long seed, double x, double z, boolean continental) {
        double wl = UNDULATION_WAVELENGTH;
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = smooth(x / wl - gx), fz = smooth(z / wl - gz);
        double v00 = hash01(seed, (long) gx * 31 + 17, (long) gz * 31 + 13);
        double v10 = hash01(seed, (long) (gx + 1) * 31 + 17, (long) gz * 31 + 13);
        double v01 = hash01(seed, (long) gx * 31 + 17, (long) (gz + 1) * 31 + 13);
        double v11 = hash01(seed, (long) (gx + 1) * 31 + 17, (long) (gz + 1) * 31 + 13);
        double n = lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz) * 2.0 - 1.0;
        return n * (continental ? UNDULATION_CONT : UNDULATION_OCEAN);
    }

    // ===== 确定性基元 =====

    /** 周期距离：结果 ∈ [−PERIOD/2, PERIOD/2]。 */
    private static double periodicDelta(double d) {
        double m = d - PERIOD * Math.floor(d / (double) PERIOD);
        return m > PERIOD * 0.5 ? m - PERIOD : m;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** splitmix64 混合。 */
    private static long mix(long a, long b) {
        long h = a * 0x9E3779B97F4A7C15L + b;
        h ^= h >>> 30; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27; h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /** 确定性 [0,1)。 */
    private static double hash01(long seed, long a, long b) {
        long h = mix(mix(seed, a), b);
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static final class Plate {
        final int id;
        final double sx, sz;
        final double weight;
        final boolean continental;
        final double base;

        Plate(int id, double sx, double sz, double weight, boolean continental, double base) {
            this.id = id;
            this.sx = sx;
            this.sz = sz;
            this.weight = weight;
            this.continental = continental;
            this.base = base;
        }
    }
}
