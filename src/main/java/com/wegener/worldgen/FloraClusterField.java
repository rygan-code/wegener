package com.wegener.worldgen;

import com.wegener.terrain.Relief;

/**
 * 纯 Java 双尺度草本团簇空间场（零 {@code net.minecraft.*} 依赖，供 {@code WegenerFloraClusterer} 与离线门禁共用）。
 *
 * <p>结合顺盛行风向拉长的中尺度（44 格，区分草甸富集区与留白草地）与小尺度（11.5 格，紧凑草丛斑块）噪声，
 * 并耦合微地形凹凸度与近水湿度增强，使草本呈现真实的“团簇核心高株 → 外环渐稀矮株 → 团间干净留白”结构。</p>
 */
public final class FloraClusterField {
    private FloraClusterField() {}

    /** 计算 (x, z) 处的生态团簇适生度评分，主要分布在 [0, 1] 并随凹洼/湿度适度上浮。 */
    public static double clusterScore(long seed, double x, double z,
                                      double windX, double windZ,
                                      double concavity, double moistureBoost) {
        double wLen = Math.hypot(windX, windZ);
        double wx = wLen > 1e-6 ? windX / wLen : 1.0;
        double wz = wLen > 1e-6 ? windZ / wLen : 0.0;
        double u = x * wx + z * wz;
        double v = -x * wz + z * wx;

        double macro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xF10A1L, u * 0.72, v, 44.0, 2, 0.5);
        double meso = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xF10A2L, u * 0.82, v * 1.18, 11.5, 2, 0.5);
        double conc = Math.max(-1.0, Math.min(1.0, concavity));
        double moist = Math.max(0.0, Math.min(1.0, moistureBoost));
        return 0.42 * macro + 0.58 * meso + 0.14 * conc + 0.16 * moist;
    }

    /** 含局部坡度剔除与南北向阳/背阴坡微调的生态团簇适生度评分（slope >= 1.15 陡崖直接拒绝返回 -1）。 */
    public static double clusterScore(long seed, double x, double z,
                                      double windX, double windZ,
                                      double concavity, double moistureBoost,
                                      double slope, double aspectEffect) {
        if (slope >= 1.15) return -1.0;
        double base = clusterScore(seed, x, z, windX, windZ, concavity, moistureBoost);
        double slopePen = 0.0;
        if (slope > 0.60) {
            double t = Math.min(1.0, (slope - 0.60) / 0.55);
            slopePen = 0.38 * t * t * (3.0 - 2.0 * t);
        }
        double asp = Math.max(-0.08, Math.min(0.08, aspectEffect));
        return base - slopePen + asp;
    }

    /**
     * 依据适生度与群系门槛判定单格所属团簇带：
     * 0=空隙留白，1=外缘羽化稀环（~24%），2=内环较密带（~64%），3=高株团簇核心（~88%）。
     */
    public static int clusterZone(long seed, int x, int z, double score, double threshold) {
        double r = hash01(seed, x, z, 0xF10A3L);
        if (score >= threshold + 0.17) {
            return r < 0.84 ? 3 : 2;
        }
        if (score >= threshold + 0.03) {
            return r < 0.66 ? 2 : 0;
        }
        if (score >= threshold - 0.06) {
            return r < 0.28 ? 1 : 0;
        }
        if (score >= threshold - 0.15) {
            return r < 0.018 ? 1 : 0;
        }
        return 0;
    }

    /** 确定性 (x, z) 格点哈希 ∈ [0, 1)。 */
    public static double hash01(long seed, long x, long z, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L + x * 0xBF58476D1CE4E5B9L + z * 0x94D049BB133111EBL;
        h ^= h >>> 30;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 27;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
