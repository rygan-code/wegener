package com.wegener.climate;

/**
 * W2 气候-群系分类（决策0055）：(温度, 降水, 高程, 陡度) → 气候区 → 香草群系（映射表在 WegenerBiomeSource）。
 * 纯函数、离线可测（不依赖 MC 注册表）。阈值标定至 W1 高程谱（海平面 63，平原 ~100，山 250-480）。
 */
public enum ClimateZone {
    // 海洋（按温度与深度）
    WARM_OCEAN("minecraft:warm_ocean"),
    LUKEWARM_OCEAN("minecraft:lukewarm_ocean"),
    OCEAN("minecraft:ocean"),
    COLD_OCEAN("minecraft:cold_ocean"),
    FROZEN_OCEAN("minecraft:frozen_ocean"),
    DEEP_LUKEWARM_OCEAN("minecraft:deep_lukewarm_ocean"),
    DEEP_OCEAN("minecraft:deep_ocean"),
    DEEP_COLD_OCEAN("minecraft:deep_cold_ocean"),
    DEEP_FROZEN_OCEAN("minecraft:deep_frozen_ocean"),
    // 低地
    JUNGLE("minecraft:jungle"),
    SAVANNA("minecraft:savanna"),
    DESERT("minecraft:desert"),
    SWAMP("minecraft:swamp"),
    PLAINS("minecraft:plains"),
    BIRCH_FOREST("minecraft:birch_forest"),
    FOREST("minecraft:forest"),
    DARK_FOREST("minecraft:dark_forest"),
    TAIGA("minecraft:taiga"),
    SNOWY_TAIGA("minecraft:snowy_taiga"),
    SNOWY_PLAINS("minecraft:snowy_plains"),
    // 海岸
    BEACH("minecraft:beach"),
    SNOWY_BEACH("minecraft:snowy_beach"),
    STONY_SHORE("minecraft:stony_shore"),
    // 山地
    WINDSWEPT_HILLS("minecraft:windswept_hills"),
    STONY_PEAKS("minecraft:stony_peaks"),
    SNOWY_SLOPES("minecraft:snowy_slopes"),
    JAGGED_PEAKS("minecraft:jagged_peaks"),
    FROZEN_PEAKS("minecraft:frozen_peaks");

    public final String biomeKey;

    ClimateZone(String biomeKey) {
        this.biomeKey = biomeKey;
    }

    /** 海洋按温度带与深度。 */
    static ClimateZone ocean(double t, double h) {
        boolean deep = h < -30;
        if (t > 20) return deep ? LUKEWARM_OCEAN : WARM_OCEAN;   // 暖洋无 deep 变体（香草口径）
        if (t > 12) return deep ? DEEP_LUKEWARM_OCEAN : LUKEWARM_OCEAN;
        if (t > 4) return deep ? DEEP_OCEAN : OCEAN;
        if (t > -2) return deep ? DEEP_COLD_OCEAN : COLD_OCEAN;
        return deep ? DEEP_FROZEN_OCEAN : FROZEN_OCEAN;
    }

    /** 分类主体：t=地表温度°C（含递减），p=降水 0..1，h=地表高程，steep=局部陡度 0..1。 */
    public static ClimateZone classify(double t, double p, double h, double steep) {
        if (h < 63) {
            return ocean(t, h);
        }
        // 海岸带（63..66）：陡岸石质，冷岸雪滩
        if (h < 66) {
            if (steep > 0.45) return STONY_SHORE;
            return t < -2 ? SNOWY_BEACH : BEACH;
        }
        // 山地带：高山按温度（递减后）裁决——极地海平面即雪原，温带高山雪线 ~250，赤道仅极峰
        if (h >= 220) {
            if (t < -8) return h >= 340 ? (p > 0.5 ? FROZEN_PEAKS : JAGGED_PEAKS) : SNOWY_SLOPES;
            if (t < -3) return h >= 340 ? JAGGED_PEAKS : SNOWY_SLOPES;
            if (t < 3) return h >= 300 ? STONY_PEAKS : WINDSWEPT_HILLS;
            return h >= 300 ? STONY_PEAKS : (p > 0.5 ? FOREST : WINDSWEPT_HILLS);
        }
        // 低地：先湿地特判，后温度-降水矩阵
        if (p >= 0.8 && h < 82 && t >= 10 && t <= 24) {
            return SWAMP;
        }
        if (t >= 22) {
            if (p >= 0.7) return JUNGLE;
            return p >= 0.35 ? SAVANNA : DESERT;
        }
        if (t >= 10) {
            if (p >= 0.85) return DARK_FOREST;
            if (p >= 0.55) return FOREST;
            if (p >= 0.3) return t >= 16 ? PLAINS : BIRCH_FOREST;
            return t >= 15 ? DESERT : PLAINS;
        }
        if (t >= 0) {
            if (p >= 0.55) return TAIGA;
            return p >= 0.3 ? BIRCH_FOREST : PLAINS;   // 0055d：冷温带白桦/森林合并（T=5 子分带与 P=0.30 交线曾切出孤立森林点，用户"散点"批评）
        }
        return p >= 0.45 ? SNOWY_TAIGA : SNOWY_PLAINS;
    }
}
