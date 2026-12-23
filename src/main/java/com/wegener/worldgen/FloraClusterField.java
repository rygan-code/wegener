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

    /**
     * Wave 4H: 全球浅水挺水芦苇荡空间评分 ∈ [0, 1.3]（大泽、平缓河湾/点坝、湖湾、牛轭湖、沼泽共用）：
     * 双尺度各向异性斑块场（26 格芦苇荡团块 × 8.5 格株丛微团），保证芦苇荡成团且团间保留开阔水面与岸线视野。
     */
    public static double emergentReedScore(long seed, double x, double z, double shelterBonus) {
        double macro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xAEED01L, x, z, 26.0, 2, 0.5);
        double micro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xAEED02L, x, z, 8.5, 2, 0.5);
        double sh = Math.max(0.0, Math.min(1.0, shelterBonus));
        return 0.52 * macro + 0.48 * micro + 0.18 * sh;
    }

    /**
     * 挺水芦苇荡团簇带：0=开阔水面/留白，1=外缘稀株（~26%），2=团簇芦苇荡核心（~72%）。
     */
    public static int emergentReedZone(long seed, int x, int z, double score, double threshold) {
        double r = hash01(seed, x, z, 0xAEED03L);
        if (score >= threshold + 0.12) {
            return r < 0.72 ? 2 : 0;
        }
        if (score >= threshold) {
            return r < 0.28 ? 1 : 0;
        }
        return 0;
    }

    /**
     * Wave 4H: 水下海草床团簇评分 ∈ [0, 1.3]（淡水河湖/大泽与海洋大陆架/潟湖统一场）：
     * 结合 32 格海草床大斑块、9.5 格小簇、水流/波浪庇护度与透光水深系数，形成清晰的海草草甸与裸露河床/沙地通道。
     */
    public static double aquaticMeadowScore(long seed, double x, double z, double shelter, double depthFactor) {
        double macro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5EA601L, x, z, 32.0, 2, 0.5);
        double micro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5EA602L, x, z, 9.5, 2, 0.5);
        double sh = Math.max(0.0, Math.min(1.0, shelter));
        double df = Math.max(0.0, Math.min(1.0, depthFactor));
        return (0.48 * macro + 0.52 * micro) * (0.55 + 0.45 * df) + 0.16 * sh;
    }

    /**
     * 水下海草床分带：0=裸露河底/沙地留白，1=边缘矮海草（~26%），2=中密度海草丛（~62%），3=高株海草床核心（~82%）。
     */
    public static int aquaticMeadowZone(long seed, int x, int z, double score, double threshold) {
        double r = hash01(seed, x, z, 0x5EA603L);
        if (score >= threshold + 0.16) {
            return r < 0.82 ? 3 : 2;
        }
        if (score >= threshold + 0.03) {
            return r < 0.62 ? 2 : 0;
        }
        if (score >= threshold - 0.06) {
            return r < 0.26 ? 1 : 0;
        }
        return 0;
    }

    /**
     * Wave 4H: 海带林团簇带（0=开阔游道留白，1=外缘矮海带，2=高大巨藻林核心）。
     */
    public static int kelpStandZone(long seed, int x, int z, double reefBonus, double threshold) {
        double macro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4E1901L, x, z, 38.0, 2, 0.5);
        double micro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4E1902L, x, z, 10.5, 2, 0.5);
        double score = 0.50 * macro + 0.50 * micro + 0.22 * Math.max(0.0, Math.min(1.0, reefBonus));
        double r = hash01(seed, x, z, 0x4E1903L);
        if (score >= threshold + 0.14) {
            return r < 0.52 ? 2 : 0;
        }
        if (score >= threshold) {
            return r < 0.20 ? 1 : 0;
        }
        return 0;
    }

    /**
     * Wave 4H: 静水浅湾睡莲团簇判定（与挺水芦苇荡核心互斥，避免挤进苇丛内部）。
     */
    public static boolean lilyPadCluster(long seed, int x, int z, double shelter, double reedScore) {
        if (reedScore >= 0.62) return false;
        double macro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x111701L, x, z, 18.0, 2, 0.5);
        double micro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x111702L, x, z, 7.0, 2, 0.5);
        double score = 0.55 * macro + 0.45 * micro + 0.14 * Math.max(0.0, Math.min(1.0, shelter));
        double r = hash01(seed, x, z, 0x111703L);
        if (score >= 0.78) return r < 0.48;
        if (score >= 0.66) return r < 0.18;
        return false;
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
