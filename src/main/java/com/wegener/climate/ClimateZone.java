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
    KELP_FOREST_OCEAN("wegener:kelp_forest_ocean"),
    HYDROTHERMAL_RIDGE_OCEAN("wegener:hydrothermal_ridge_ocean"),
    ABYSSAL_TRENCH_OCEAN("wegener:abyssal_trench_ocean"),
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
    FOREST_TUNDRA("wegener:forest_tundra"),
    TUNDRA("wegener:tundra"),
    PERIGLACIAL_BARRENS("wegener:periglacial_barrens"),
    BOREAL_BOG("wegener:boreal_bog"),
    GREAT_MARSH("wegener:great_marsh"),
    TEMPERATE_STEPPE("wegener:temperate_steppe"),
    REDWOOD_FOREST("wegener:redwood_forest"),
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
    FROZEN_PEAKS("minecraft:frozen_peaks"),
    MUSHROOM_FIELDS("minecraft:mushroom_fields"),
    // 0082 火山（模组自定义群系，data/wegener/worldgen/biome）
    ACTIVE_VOLCANO("wegener:active_volcano"),
    EXTINCT_VOLCANO("wegener:extinct_volcano"),
    GEOTHERMAL_CALDERA("wegener:geothermal_caldera"),   // 0090 黄石型：破火山口熔岩高原（松林、草甸、热泉；陡壁彩色蚀变岩）
    VOLCANIC_ISLAND("wegener:volcanic_island");

    public final String biomeKey;

    ClimateZone(String biomeKey) {
        this.biomeKey = biomeKey;
    }

    /** 判断给定群系是否属于任意海洋/深海/海底地形分带。 */
    public static boolean isOcean(ClimateZone z) {
        return switch (z) {
            case WARM_OCEAN, LUKEWARM_OCEAN, OCEAN, COLD_OCEAN, FROZEN_OCEAN,
                 DEEP_LUKEWARM_OCEAN, DEEP_OCEAN, DEEP_COLD_OCEAN, DEEP_FROZEN_OCEAN,
                 KELP_FOREST_OCEAN, HYDROTHERMAL_RIDGE_OCEAN, ABYSSAL_TRENCH_OCEAN -> true;
            default -> false;
        };
    }

    /** 海洋按温度带与深度。 */
    static ClimateZone ocean(double t, double h) {
        boolean deep = h < -30;
        // 0080y 暖水海洋（原版珊瑚、碧绿水色）只给水深 ≤40 的浅海：现实珊瑚礁只长在透光的浅海/陆架上，原 90 格深的海底也长珊瑚
        if (t > 20) return deep ? DEEP_LUKEWARM_OCEAN : h >= 23 ? WARM_OCEAN : LUKEWARM_OCEAN;
        if (t > 12) return deep ? DEEP_LUKEWARM_OCEAN : LUKEWARM_OCEAN;
        if (t > 4) return deep ? DEEP_OCEAN : OCEAN;
        if (t > -2) return deep ? DEEP_COLD_OCEAN : COLD_OCEAN;
        return deep ? DEEP_FROZEN_OCEAN : FROZEN_OCEAN;
    }

    /** 海洋按构造格局（海沟 / 洋中脊 / 温凉近海陆架巨藻林）与温度带、深度综合分带。 */
    static ClimateZone ocean(double t, double h, double crust, double ridgeW, double trenchW) {
        if ((trenchW >= 0.25 && h < -32.0) || h < -44.5) return ABYSSAL_TRENCH_OCEAN;
        if (ridgeW >= 0.35 && h <= 46.0 && t >= -2.5) return HYDROTHERMAL_RIDGE_OCEAN;
        if (h >= 28.0 && crust >= 0.28 && t >= 1.5 && t <= 13.5) return KELP_FOREST_OCEAN;
        return ocean(t, h);
    }

    /** 分类主体：t=地表温度°C（含递减），p=降水 0..1，h=地表高程，steep=局部陡度 0..1，v=区系变体 0..1。 */
    public static ClimateZone classify(double t, double p, double h, double steep, double v) {
        return classify(t, p, h, steep, v, 0);
    }

    /** 0081c 带地形位置 topo（−1 洼地/谷底 … +1 丘顶/山脊，见 MacroClimate.microclimate）的分类。 */
    public static ClimateZone classify(double t, double p, double h, double steep, double v, double topo) {
        return classify(t, p, h, steep, v, topo, h, 0);
    }

    static final double TREE_T = -2.5, SNOW_T = -8.5;

    /**
     * 0085 带本地实际高度 hL 与本地坡度 slope（格/格）的分类。山区由地形高度与起伏连续平滑接入垂直分带，
     * 不再以原版 0.00125 递减补丁 {@code snowConsistent} 改判群系——双端雨雪/积雪由 {@code BiomeMixin} 统一直读模组气候场。
     */
    public static ClimateZone classify(double t, double p, double h, double steep, double v, double topo, double hL, double slope) {
        return classifyRaw(t, p, h, steep, v, topo, hL, slope, 0.5);
    }

    /** 带热力大陆度 cont∈[0,1] 的群系分类（海洋岛屿凉夏压低林线为冻原，深内陆暖夏抬高耐寒林线）。 */
    public static ClimateZone classify(double t, double p, double h, double steep, double v, double topo, double hL, double slope, double cont) {
        return classifyRaw(t, p, h, steep, v, topo, hL, slope, cont);
    }

    /** 永久积雪带基准年均温门槛（湿区 -8.5 °C，干区降至 -13.5 °C），供高山冰雪带分类使用。 */
    public static double permanentSnowLineTemp(double p) {
        return SNOW_T - 5.0 * sstep01((0.42 - p) / 0.30);
    }

    /** 天空雨/雪转换气温门槛（湿区 -1.5 °C，干区降至 -4.5 °C），供 BiomeMixin 统一降水形态。 */
    public static double snowfallTemp(double p) {
        return -1.5 - 3.0 * sstep01((0.38 - p) / 0.28);
    }

    /** 物理年均温降雪/积雪门槛（湿区 -4.5 °C，干区降至 -8.5 °C），供 BiomeMixin 双端积雪与火山积雪共用。 */
    public static double snowLineTemp(double p) {
        return -4.5 - 4.0 * sstep01((0.40 - p) / 0.28);
    }

    /** 是否属于常年/季节性原版积雪群系家族（用于火山覆盖气候判定，非原版降雪公式补丁）。 */
    public static boolean isColdSnowZone(ClimateZone z) {
        return switch (z) {
            case SNOWY_SLOPES, JAGGED_PEAKS, FROZEN_PEAKS, GROVE,
                 SNOWY_TAIGA, SNOWY_PLAINS, ICE_SPIKES, SNOWY_BEACH -> true;
            default -> false;
        };
    }

    private static double sstep01(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    private static ClimateZone classifyRaw(double t, double p, double h, double steep, double v, double topo, double hL, double slope, double cont) {
        if (h < 63) {
            return ocean(t, h);
        }
        // 海岸带（63..66）：陡岸石质，冷岸雪滩
        if (h < 66) {
            if (steep > 0.55) return STONY_SHORE;   // 0056c：平滑场下再收紧——石岸抖动曾 646 个孤点
            return t < -2 ? SNOWY_BEACH : BEACH;
        }
        double contShift = 2.2 * (Math.max(0.0, Math.min(1.0, cont)) - 0.5);
        // 0085 山地垂直分带（海拔 × 起伏连续过渡替代 MTN_H=140 阶跃，区分林线、泥炭苔原/寒漠、干燥雪线与冰雪带）
        double elevW = sstep01((hL - 108.0) / 48.0);
        double rugW = sstep01((Math.max(steep * 1.1, Math.max(slope * 0.9, Math.abs(topo) * 0.85)) - 0.18) / 0.36);
        boolean alpine = elevW * (0.55 + 0.45 * rugW) >= 0.45;
        if (alpine) {
            double up = Math.max(0, topo), dn = Math.max(0, -topo);
            double tl = TREE_T - contShift + 1.5 * up - 2.0 * dn;   // 林线气温（含大陆性最暖月夏温修正）
            double sn = permanentSnowLineTemp(p) + 1.0 * up;         // 永久雪线气温（湿区 -8.5 °C，干区 -13.5 °C）
            boolean rock = slope > 0.9;
            if (t < sn) {                               // 永久冰雪带（下缘缓湿凹坡过渡为亚高山雪林 GROVE）
                if (rock || up > 0.45) return t < sn - 4.0 ? FROZEN_PEAKS : JAGGED_PEAKS;
                if (t >= sn - 0.8 && p >= 0.36 && up < 0.22 && slope < 0.55) return GROVE;
                return SNOWY_SLOPES;
            }
            if (t < sn + 2.2 && p >= 0.34) {            // 湿冷近雪线过渡带（凹谷积雪针叶林 GROVE / 湿冷雪坡）
                if (rock) return t < sn + 1.0 ? JAGGED_PEAKS : STONY_PEAKS;
                if (t < sn + 1.1) {
                    return (p >= 0.36 && up < 0.28 && slope < 0.55) ? GROVE : SNOWY_SLOPES;
                }
            }
            if (t < tl) {                               // 无常年积雪的冰缘寒漠 -> 泥炭苔原（高山冻原）/ 高山草甸过渡带
                if (rock) return STONY_PEAKS;
                if (t < tl - 3.2) {
                    return (p >= 0.24 && up < 0.35 && slope < 0.55) ? TUNDRA : PERIGLACIAL_BARRENS;
                }
                if (t >= tl - 1.0 && p >= 0.44 && up < 0.32 && slope < 0.50) return MEADOW;
                if (p >= 0.08 && up < 0.42 && slope < 0.62) return TUNDRA;
                return PERIGLACIAL_BARRENS;
            }
            if (rock && t < 14) return STONY_PEAKS;     // 林带里的陡崖、岩壁
            if (t < tl + 3.0) {                         // 亚高山林缘带：冰缘寒漠 -> 泥炭苔原 -> 疏林冻原 -> 针叶林/山地森林
                if (t < tl + 2.0) {
                    if (p >= 0.12) return FOREST_TUNDRA;
                    if (p >= 0.08 && up < 0.42 && slope < 0.62) return TUNDRA;
                    return PERIGLACIAL_BARRENS;
                }
                if (p >= 0.36) return TAIGA;
                if (p >= 0.20) return WINDSWEPT_FOREST;
                if (p >= 0.12) return FOREST_TUNDRA;
                return t >= 1.5 ? TEMPERATE_STEPPE : PERIGLACIAL_BARRENS;
            }
            if (t >= 5 && t < 15 && p >= 0.42 && p < 0.76 && v > 0.76 && topo > -0.08 && topo < 0.32) return CHERRY_GROVE;   // 稀有：温湿山地局部樱花林
            if (t >= 3 && p >= 0.42 && v > 0.56) return MEADOW;                              // 山间草甸
            // 0085b 山地森林带：不再回落低地分类——热带 340 格的山顶曾是平原、桦木林、沙漠
            if (t >= 18) return p >= 0.55 ? JUNGLE : p >= 0.3 ? SPARSE_JUNGLE : WINDSWEPT_SAVANNA;   // 热带山地雨林 / 稀树
            if (t >= 8) {
                if (t < 15 && p >= 0.62 && v > 0.42 && hL < 165) return REDWOOD_FOREST;
                if (p >= 0.5) return (p >= 0.70 || v < 0.24) ? DARK_FOREST : FOREST;     // 温带山地阔叶 / 阴湿暗黑深林（与 hL<140 同号连续）
                if (p >= 0.35) return FOREST;
                if (t < 15 && p < 0.25) return TEMPERATE_STEPPE;
                return t >= 15 ? SAVANNA_PLATEAU : PLAINS;                                 // 暖干高地稀树 / 凉干高地草原
            }
            if (p >= 0.50) {
                if (t >= 7.0 && p >= 0.62 && v > 0.42 && hL < 165) return REDWOOD_FOREST;
                if (up > 0.45 || v > 0.85) return OLD_GROWTH_PINE_TAIGA;
                return v > 0.5 ? OLD_GROWTH_SPRUCE_TAIGA : TAIGA;
            }
            if (t >= 5.5 && p >= 0.35 && v < 0.30) return BIRCH_FOREST;
            if (p >= 0.3) return v > 0.5 ? OLD_GROWTH_SPRUCE_TAIGA : TAIGA;              // 冷温带山地针叶林
            if (p < 0.25) {
                if (t >= 1.5) return TEMPERATE_STEPPE;
                return (p >= 0.08 && up < 0.42 && slope < 0.62) ? TUNDRA : PERIGLACIAL_BARRENS;
            }
            return WINDSWEPT_HILLS;
        }
        // 0091 凉温带暴露高地（苏格兰高地、挪威高原、巴塔哥尼亚丘陵型）：年均 2–8 °C、地势高（≥95）且起伏大或在丘顶/山脊 → 风袭类
        if (t >= 2 && t < 8 && hL >= 95 && (steep > 0.25 || topo > 0.3 || slope > 0.5)) {
            if (p < 0.25) return TEMPERATE_STEPPE;
            if (topo > 0.55 || slope > 0.9) return WINDSWEPT_GRAVELLY_HILLS;   // 风蚀山脊、陡坡：碎石裸露
            return p >= 0.45 ? WINDSWEPT_FOREST : WINDSWEPT_HILLS;
        }
        // 山麓高台（100..140）：暖湿局部斑块出樱花林与高山草甸，保持稀有可遇见
        if (hL >= 100 && t >= 5 && t < 15 && p >= 0.42 && p < 0.76 && v > 0.76 && topo > -0.08 && topo < 0.32 && (topo > -0.05 || slope > 0.10)) {
            return CHERRY_GROVE;
        }
        if (hL >= 100 && t >= 3 && p >= 0.42 && v > 0.56 && v <= 0.76) {
            return MEADOW;
        }
        // 低地：湿地特判（暖湿地沼泽 + 北方寒温带泥炭酸沼）
        if (p >= 0.8 && h < 82 && t >= 10 && t <= 24) {
            return t >= 21 && v > 0.55 ? MANGROVE_SWAMP : SWAMP;
        }
        if (t >= -2.0 && t <= 8.0 && p >= 0.56 && h < 102 && topo < 0.08 && slope < 0.22) {
            return BOREAL_BOG;
        }
        // 热带 + 副热带暖湿/稀树缘（t ≥ 17.5）
        if (t >= 20.5) {
            if (p >= 0.62) return v > 0.78 ? BAMBOO_JUNGLE : JUNGLE;
            if (p >= 0.46) return SPARSE_JUNGLE;
            if (p >= 0.27) {
                if (steep > 0.42 && p < 0.46) return WINDSWEPT_SAVANNA;
                if (h >= 105 && v > 0.68) return SAVANNA_PLATEAU;
                return SAVANNA;
            }
            return desertFamily(p, steep, v);
        }
        if (t >= 17.5) {
            if (p >= 0.60) return (t >= 19.5 && p >= 0.74) ? JUNGLE : SPARSE_JUNGLE;
            if (p >= 0.28 && p < 0.54) {
                if (steep > 0.42 && p < 0.42) return WINDSWEPT_SAVANNA;
                if (h >= 105 && v > 0.68) return SAVANNA_PLATEAU;
                return SAVANNA;
            }
            if (p < 0.28) return desertFamily(p, steep, v);
        }
        // 暖温带（9.5..20.5 含过渡湿润林地与温带干草原）
        if (t >= 9.5) {
            if (t < 15.0 && p >= 0.62 && v > 0.42) return REDWOOD_FOREST;
            if (p >= 0.72) return DARK_FOREST;
            if (p >= 0.44) {
                if (v >= 0.26 && v <= 0.42 && topo < 0.22 && t >= 10.5) return FLOWER_FOREST;
                return v < 0.22 ? DARK_FOREST : FOREST;
            }
            if (p >= 0.27) {
                if (t >= 16.0 && p < 0.42) return v > 0.70 && h >= 100 ? SAVANNA_PLATEAU : SAVANNA;
                if (t >= 13 && v > 0.76) return SUNFLOWER_PLAINS;
                if (t < 15.0 || v > 0.46) return v < 0.16 ? OLD_GROWTH_BIRCH_FOREST : BIRCH_FOREST;
                return PLAINS;
            }
            return t >= 15.5 ? desertFamily(p, steep, v) : (p < 0.25 ? TEMPERATE_STEPPE : PLAINS);
        }
        // 凉温带 / 泰加针叶林 / 温带红杉 / 干草原 → 疏林冻原 → 泥炭苔原过渡带（含大陆度调制的林线移动）
        double borealTl = -2.5 - contShift;
        double tundraBot = -5.5 - 0.8 * contShift;
        if (t >= tundraBot) {
            if (t >= borealTl) {
                if (t >= 7.0 && p >= 0.62 && v > 0.42) return REDWOOD_FOREST;
                if (p >= 0.50) {
                    if (topo > 0.45) return OLD_GROWTH_PINE_TAIGA;
                    if (topo < -0.45) return OLD_GROWTH_SPRUCE_TAIGA;
                    if (v > 0.85) return OLD_GROWTH_PINE_TAIGA;
                    if (v < 0.12) return OLD_GROWTH_SPRUCE_TAIGA;
                    return TAIGA;
                }
                if (t >= 0.5 && p >= 0.28) return v < 0.16 ? OLD_GROWTH_BIRCH_FOREST : BIRCH_FOREST;
                if (p >= 0.28) return TAIGA;
                if (t < borealTl + 2.0 && hL >= 105.0) {
                    if (p >= 0.12) return FOREST_TUNDRA;
                    if (p >= 0.08 && topo < 0.42 && slope < 0.62) return TUNDRA;
                    return PERIGLACIAL_BARRENS;
                }
                return (t >= 2.0 && p < 0.25) ? TEMPERATE_STEPPE : PLAINS;
            }
            if (p >= 0.36 && topo < 0.16 && v < 0.68) return SNOWY_TAIGA;
            if (p >= 0.22) return FOREST_TUNDRA;
            return (p >= 0.08 && topo < 0.42 && slope < 0.62) ? TUNDRA : PERIGLACIAL_BARRENS;
        }
        // 高纬多年冻土苔原与冰缘寒漠带（-12.5..-5.5）
        if (t >= -12.5) {
            if (p >= 0.18 && topo < 0.36 && slope < 0.55) return TUNDRA;
            return PERIGLACIAL_BARRENS;
        }
        // 极地冰盖与极旱冰缘干谷（<-12.5）
        if (p < 0.16 && topo > -0.15) return PERIGLACIAL_BARRENS;
        if (topo > 0.38 || h >= 120) return SNOWY_SLOPES;
        return (t < -13.8 && p < 0.42 && topo < -0.03) ? ICE_SPIKES : SNOWY_PLAINS;
    }

    /** 热带-副热带干旱族：区系变体选恶地三兄弟（恶地=干热台地侵蚀地貌）。 */
    static ClimateZone desertFamily(double p, double steep, double v) {
        // 0088 恶地改由恶地省（MacroClimate.classify / Relief.badlands：水平沉积岩层 + 半干旱，成片）给出；沙漠里不再零星出恶地，
        // 侵蚀恶地（原版随机陶土尖柱）不再使用——用户"恶地的柱子现在有点丑了……恶地大多都是沙漠的点缀"
        return DESERT;
    }
}
