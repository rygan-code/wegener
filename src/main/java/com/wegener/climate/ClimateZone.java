package com.wegener.climate;

/**
 * W2 气候-群系分类（决策0055/0056）：(温度, 降水, 高程, 陡度, 区系变体) → 气候区 → 香草群系。
 * 纯函数、离线可测。0056：regionVariant（λ7000 生物地理噪声）在**同色系内**选择区系变体
 * （竹林/繁花/原始林/恶地…——植物区系界代理）；变体阈值只切同族群系（D7：多阈值交线必产细碎三角）。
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
    BAMBOO_JUNGLE("minecraft:bamboo_jungle"),
    SPARSE_JUNGLE("minecraft:sparse_jungle"),
    SAVANNA("minecraft:savanna"),
    SAVANNA_PLATEAU("minecraft:savanna_plateau"),
    WINDSWEPT_SAVANNA("minecraft:windswept_savanna"),
    DESERT("minecraft:desert"),
    BADLANDS("minecraft:badlands"),
    WOODED_BADLANDS("minecraft:wooded_badlands"),
    ERODED_BADLANDS("minecraft:eroded_badlands"),
    SWAMP("minecraft:swamp"),
    MANGROVE_SWAMP("minecraft:mangrove_swamp"),
    PLAINS("minecraft:plains"),
    SUNFLOWER_PLAINS("minecraft:sunflower_plains"),
    BIRCH_FOREST("minecraft:birch_forest"),
    OLD_GROWTH_BIRCH_FOREST("minecraft:old_growth_birch_forest"),
    FOREST("minecraft:forest"),
    FLOWER_FOREST("minecraft:flower_forest"),
    DARK_FOREST("minecraft:dark_forest"),
    TAIGA("minecraft:taiga"),
    OLD_GROWTH_PINE_TAIGA("minecraft:old_growth_pine_taiga"),
    OLD_GROWTH_SPRUCE_TAIGA("minecraft:old_growth_spruce_taiga"),
    SNOWY_TAIGA("minecraft:snowy_taiga"),
    SNOWY_PLAINS("minecraft:snowy_plains"),
    ICE_SPIKES("minecraft:ice_spikes"),
    // 山麓与山地
    MEADOW("minecraft:meadow"),
    CHERRY_GROVE("minecraft:cherry_grove"),
    GROVE("minecraft:grove"),
    // 水面（0061）
    RIVER("minecraft:river"),
    FROZEN_RIVER("minecraft:frozen_river"),
    // 海岸
    BEACH("minecraft:beach"),
    SNOWY_BEACH("minecraft:snowy_beach"),
    STONY_SHORE("minecraft:stony_shore"),
    WINDSWEPT_HILLS("minecraft:windswept_hills"),
    WINDSWEPT_GRAVELLY_HILLS("minecraft:windswept_gravelly_hills"),
    WINDSWEPT_FOREST("minecraft:windswept_forest"),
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
        // 0080y 暖水海洋（原版珊瑚、碧绿水色）只给水深 ≤40 的浅海：现实珊瑚礁只长在透光的浅海/陆架上，原 90 格深的海底也长珊瑚
        if (t > 20) return deep ? LUKEWARM_OCEAN : h >= 23 ? WARM_OCEAN : LUKEWARM_OCEAN;
        if (t > 12) return deep ? DEEP_LUKEWARM_OCEAN : LUKEWARM_OCEAN;
        if (t > 4) return deep ? DEEP_OCEAN : OCEAN;
        if (t > -2) return deep ? DEEP_COLD_OCEAN : COLD_OCEAN;
        return deep ? DEEP_FROZEN_OCEAN : FROZEN_OCEAN;
    }

    /** 分类主体：t=地表温度°C（含递减），p=降水 0..1，h=地表高程，steep=局部陡度 0..1，v=区系变体 0..1。 */
    public static ClimateZone classify(double t, double p, double h, double steep, double v) {
        if (h < 63) {
            return ocean(t, h);
        }
        // 海岸带（63..66）：陡岸石质，冷岸雪滩
        if (h < 66) {
            if (steep > 0.55) return STONY_SHORE;   // 0056c：平滑场下再收紧——石岸抖动曾 646 个孤点
            return t < -2 ? SNOWY_BEACH : BEACH;
        }
        // 山麓过渡带（130..220，山地带之下）：草甸/樱花/雪林线——同色系族内变体
        if (h >= 130 && h < 220) {
            if (t >= -8 && t < 0 && p >= 0.45) return GROVE;                    // 雪线下的针叶林线（南泰加林型）
            if (t < 0 && p >= 0.30) return SNOWY_TAIGA;                          // 0058：寒带山地=泰加林覆盖（斯堪的纳维亚/阿尔泰型）
            if (t >= 3 && p >= 0.6 && v > 0.72) return MEADOW;                  // 温湿山麓草甸
            if (t >= 3 && t < 14 && p >= 0.3 && p < 0.6 && v > 0.90) return CHERRY_GROVE;  // 稀有：丘陵樱原
        }
        // 山地带（≥220）
        if (h >= 220) {
            if (t < -8) return h >= 340 ? (p > 0.5 ? FROZEN_PEAKS : JAGGED_PEAKS) : SNOWY_SLOPES;
            if (t < -3) return h >= 340 ? JAGGED_PEAKS : SNOWY_SLOPES;
            if (t < 3) return h >= 300 ? STONY_PEAKS : WINDSWEPT_HILLS;
            if (h >= 300) return STONY_PEAKS;
            if (p > 0.5) return v > 0.6 ? WINDSWEPT_FOREST : FOREST;
            if (p > 0.3) return v > 0.85 ? WINDSWEPT_GRAVELLY_HILLS : WINDSWEPT_HILLS;
            return WINDSWEPT_HILLS;
        }
        // 低地：湿地特判
        if (p >= 0.8 && h < 82 && t >= 10 && t <= 24) {
            return t >= 21 && v > 0.55 ? MANGROVE_SWAMP : SWAMP;
        }
        // 热带
        if (t >= 22) {
            if (p >= 0.7) return v > 0.85 ? BAMBOO_JUNGLE : JUNGLE;
            if (p >= 0.55) return SPARSE_JUNGLE;
            if (p >= 0.35) {
                if (steep > 0.42 && p < 0.5) return WINDSWEPT_SAVANNA;
                if (h >= 110 && v > 0.72) return SAVANNA_PLATEAU;
                return SAVANNA;
            }
            return desertFamily(p, steep, v);
        }
        // 暖温带（10..22）
        if (t >= 10) {
            if (p >= 0.85) return DARK_FOREST;
            if (p >= 0.55) return v > 0.90 ? FLOWER_FOREST : FOREST;
            if (p >= 0.3) {
                if (t >= 15 && v > 0.88) return SUNFLOWER_PLAINS;
                return t >= 16 ? PLAINS : BIRCH_FOREST;
            }
            return t >= 15 ? desertFamily(p, steep, v) : PLAINS;
        }
        // 冷温带（0..10）
        if (t >= 0) {
            if (p >= 0.55) {
                if (v > 0.85) return OLD_GROWTH_PINE_TAIGA;
                if (v < 0.12) return OLD_GROWTH_SPRUCE_TAIGA;
                return TAIGA;
            }
            if (p >= 0.3) return v < 0.15 ? OLD_GROWTH_BIRCH_FOREST : BIRCH_FOREST;
            return PLAINS;
        }
        // 副极地/极地带（0058：泰加林主导副极地——真实地球最大陆地群系；P≥0.45 在极地锥化后曾不可达，
        // 寒带陆地 95% 是雪原单一色）
        if (t >= -13) {
            return p >= 0.12 ? SNOWY_TAIGA : SNOWY_PLAINS;   // 0060：副极地泰加主导（P≥0.12；真实泰加在干旱大陆内部生长——低温低蒸发+永冻保水；干核心留苔原草原=东北西伯利亚型）；林线 T−13
        }
        return t < -15 && v > 0.88 ? ICE_SPIKES : SNOWY_PLAINS;   // 极地：雪原 + 冰刺（区系稀有）
    }

    /** 热带-副热带干旱族：区系变体选恶地三兄弟（恶地=干热台地侵蚀地貌）。 */
    static ClimateZone desertFamily(double p, double steep, double v) {
        if (v > 0.75) {
            // 0080y：侵蚀恶地（原版陶土石柱）阈值 0.35→0.12，并在区系最偏处（v>0.93）也出——原 0.35 在平滑地形上几乎不可达（占陆地 0.09%）
            if (steep > 0.12 || v > 0.93) return ERODED_BADLANDS;
            return p > 0.2 ? WOODED_BADLANDS : BADLANDS;
        }
        return DESERT;
    }
}
