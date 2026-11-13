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
    FROZEN_PEAKS("minecraft:frozen_peaks"),
    // 0082 火山（模组自定义群系，data/wegener/worldgen/biome）
    ACTIVE_VOLCANO("wegener:active_volcano"),
    EXTINCT_VOLCANO("wegener:extinct_volcano"),
    GEOTHERMAL_CALDERA("wegener:geothermal_caldera"),   // 0090 黄石型：破火山口熔岩高原（松林、草甸、热泉；陡壁彩色蚀变岩）
    VOLCANIC_ISLAND("wegener:volcanic_island");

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
        return classify(t, p, h, steep, v, 0);
    }

    /** 0081c 带地形位置 topo（−1 洼地/谷底 … +1 丘顶/山脊，见 MacroClimate.microclimate）的分类。 */
    public static ClimateZone classify(double t, double p, double h, double steep, double v, double topo) {
        return classify(t, p, h, steep, v, topo, h, 0);
    }

    // 0085 山区门槛（本地高度）/ 林线、雪线年均气温。0085b：雪线 −8 → 0 °C（项目的雪线标定是 W2"温带 h250 处 T&lt;0"——−8 让温带的山永远到不了雪线，
    // ≥240 格山地积雪群系 ~0%，用户"山好像没有正确积雪"）；林线 −1.5 → +4 °C（雪线下 ~60 格，地球林线与雪线相距 ~600–1000 m）
    // 0114 递减率 0.143 °C/格（1 格 = 22 m）后按地球重标：永久雪线在年均 ~−7.5 °C 处（夏季 ~0 °C；温带 45° 海平面 ~11 °C → ~2.9 km ≈ y195）、
    // 林线 ~−3 °C（~2.1 km ≈ y161）。原 0/+4 °C 配 0.06 °C/格（温带雪线 y≈251、林线 y≈185）；季节积雪带随之 −7.5…−3 °C
    static final double MTN_H = 140, TREE_T = -3, SNOW_T = -7.5;

    /**
     * 0085 带本地实际高度 hL 与本地坡度 slope（格/格）的分类。山区（hL ≥ 140）按气温垂直分带——用户"山的山脊山谷可能也分布着不一样的植被"：
     * 原按 512 格平滑高程 130/220/340 门槛，山脊/山峰被平滑掉，250 格以上的山顶多是平原/桦木林，尖峭/冰封山峰一次没出现。
     * 林线 ~−1.5 °C、雪线 ~−8 °C（t 已按本地高度递减）；山脊（topo&gt;0）林线/雪线往暖移（更早成草甸、岩石），谷地往冷移（森林沿谷深入）；陡坡（&gt;1.1）裸岩。
     */
    public static ClimateZone classify(double t, double p, double h, double steep, double v, double topo, double hL, double slope) {
        return snowConsistent(classifyRaw(t, p, h, steep, v, topo, hL, slope), t, hL);
    }

    /** 0091 原版群系温度（1.21，决定积雪与否）——只列会在可达高度积雪、又可能被分到温暖处的群系。 */
    static double vanillaTemp(ClimateZone z) {
        switch (z) {
            case WINDSWEPT_HILLS: case WINDSWEPT_GRAVELLY_HILLS: case WINDSWEPT_FOREST: return 0.2;
            case TAIGA: case OLD_GROWTH_SPRUCE_TAIGA: return 0.25;
            case OLD_GROWTH_PINE_TAIGA: return 0.3;
            default: return Double.NaN;
        }
    }

    /** 0124 全部群系的原版群系温度（数据包 temperature；模组火山群系按 data/wegener/worldgen/biome/*.json）。 */
    public static double biomeTemp(ClimateZone z) {
        switch (z) {
            case FROZEN_OCEAN: case DEEP_FROZEN_OCEAN: return 0.0;   // 冰冻海洋（deep 原版 0.5 + frozen 修饰，按积雪算）
            case JUNGLE: case BAMBOO_JUNGLE: case SPARSE_JUNGLE: return 0.95;
            case SAVANNA: case SAVANNA_PLATEAU: case WINDSWEPT_SAVANNA: case DESERT:
            case BADLANDS: case WOODED_BADLANDS: case ERODED_BADLANDS: return 2.0;
            case SWAMP: case MANGROVE_SWAMP: case PLAINS: case SUNFLOWER_PLAINS: case BEACH: return 0.8;
            case BIRCH_FOREST: case OLD_GROWTH_BIRCH_FOREST: return 0.6;
            case FOREST: case FLOWER_FOREST: case DARK_FOREST: return 0.7;
            case TAIGA: case OLD_GROWTH_SPRUCE_TAIGA: case GEOTHERMAL_CALDERA: return 0.25;
            case OLD_GROWTH_PINE_TAIGA: return 0.3;
            case SNOWY_TAIGA: return -0.5;
            case SNOWY_PLAINS: case ICE_SPIKES: case FROZEN_RIVER: return 0.0;
            case GROVE: return -0.2;
            case SNOWY_SLOPES: return -0.3;
            case JAGGED_PEAKS: case FROZEN_PEAKS: return -0.7;
            case SNOWY_BEACH: return 0.05;
            case STONY_SHORE: case WINDSWEPT_HILLS: case WINDSWEPT_GRAVELLY_HILLS: case WINDSWEPT_FOREST: case EXTINCT_VOLCANO: return 0.2;
            case STONY_PEAKS: return 1.0;
            case ACTIVE_VOLCANO: return 1.2;
            case VOLCANIC_ISLAND: return 0.9;
            default: return 0.5;   // 海洋、草甸、樱花林、河流
        }
    }

    /** 0124 原版在高度 y 处是否下雪/铺雪（Biome.coldEnoughToSnow：群系温度 − 0.00125·(y − 80) &lt; 0.15；忽略原版 ±8 格温度噪声）。 */
    public static boolean snowsAt(ClimateZone z, double y) {
        return biomeTemp(z) - 0.00125 * Math.max(0, y - 80) < 0.15;
    }

    /**
     * 0091 积雪一致性：原版按"群系温度 − 0.00125·(y − 80) &lt; 0.15"在高处铺雪，与本模组的气温（按本地高度递减）无关。
     * 某群系在本地高度会被原版判下雪、而本地年均气温 ≥8 °C（冬季不成雪盖）→ 换成同类不积雪的群系（风袭森林 → 森林，
     * 风袭丘陵 → 稀树高原/平原，针叶林 → 松木针叶林/森林）。
     */
    static ClimateZone snowConsistent(ClimateZone z, double t, double hL) {
        double vt = vanillaTemp(z);
        if (Double.isNaN(vt) || t < 8) return z;   // 年均 &lt;8 °C 的高地冬季积雪是常态（苏格兰高地年均 ~5 °C），允许原版铺雪
        double ySnow = 80 + (vt - 0.15) / 0.00125;
        if (hL + 1 < ySnow - 4) return z;
        switch (z) {
            case WINDSWEPT_FOREST: return FOREST;
            case WINDSWEPT_HILLS: case WINDSWEPT_GRAVELLY_HILLS: return t >= 15 ? SAVANNA_PLATEAU : PLAINS;
            case TAIGA: case OLD_GROWTH_SPRUCE_TAIGA: return hL + 1 < 196 ? OLD_GROWTH_PINE_TAIGA : FOREST;
            default: return FOREST;
        }
    }

    private static ClimateZone classifyRaw(double t, double p, double h, double steep, double v, double topo, double hL, double slope) {
        if (h < 63) {
            return ocean(t, h);
        }
        // 海岸带（63..66）：陡岸石质，冷岸雪滩
        if (h < 66) {
            if (steep > 0.55) return STONY_SHORE;   // 0056c：平滑场下再收紧——石岸抖动曾 646 个孤点
            return t < -2 ? SNOWY_BEACH : BEACH;
        }
        // 0085 山地垂直分带
        if (hL >= MTN_H) {
            double up = Math.max(0, topo), dn = Math.max(0, -topo);
            double tl = TREE_T + 1.5 * up - 2.0 * dn;   // 林线气温：山脊要更暖才长林，谷地更冷也能长
            double sn = SNOW_T + 1.0 * up;              // 雪线气温：山脊更早积雪/裸露
            boolean rock = slope > 0.9;                 // 陡坡存不住土（坡度取小气候梯度，较平滑）
            if (t < sn) {                               // 永久冰雪带（年均 &lt;0 °C）
                if (rock || up > 0.5) return t < sn - 5 ? FROZEN_PEAKS : JAGGED_PEAKS;
                return SNOWY_SLOPES;
            }
            if (t < tl) {                               // 高山带（林线以上）= 0086 季节积雪带：用户选"加季节积雪带"——年均 0–4 °C 的高山冬春积雪
                if (rock) return t < sn + 2 ? JAGGED_PEAKS : STONY_PEAKS;   // 陡岩：偏冷一半岩缝存雪（尖峭山峰），偏暖裸岩
                if (up > 0.5 && t < sn + 2) return JAGGED_PEAKS;   // 偏冷的山脊：积雪尖脊
                if (p < 0.2) return up > 0.3 ? WINDSWEPT_GRAVELLY_HILLS : WINDSWEPT_HILLS;   // 太干积不起雪
                return SNOWY_SLOPES;
            }
            if (rock && t < 14) return STONY_PEAKS;     // 林带里的陡崖、岩壁
            if (t < tl + 3) {                           // 亚高山（林线下的针叶林带）：偏冷一半冬季雪盖（雪林）
                if (t < tl + 1.5) return p >= 0.3 ? GROVE : WINDSWEPT_HILLS;
                return p >= 0.45 ? TAIGA : WINDSWEPT_FOREST;
            }
            if (t >= 3 && t < 14 && p >= 0.3 && p < 0.6 && v > 0.90) return CHERRY_GROVE;   // 稀有：山地樱花林
            if (t >= 3 && p >= 0.6 && v > 0.80) return MEADOW;                              // 山间草甸
            // 0085b 山地森林带：不再回落低地分类——热带 340 格的山顶曾是平原、桦木林、沙漠
            if (t >= 18) return p >= 0.55 ? JUNGLE : p >= 0.3 ? SPARSE_JUNGLE : WINDSWEPT_SAVANNA;   // 热带山地雨林 / 稀树
            if (t >= 8) {
                if (p >= 0.5) return v > 0.6 ? DARK_FOREST : FOREST;                     // 温带山地阔叶 / 混交林
                // 0091 干山坡不用风袭类（原版群系温度 0.2 → y&gt;120 下雪、长云杉）：用户种子 -2587622184788812479 (-4161,-9351) 一带
                // 本地年均 15 °C 的高原台面（~140 格）成了积雪云杉林
                if (p >= 0.35) return FOREST;
                return t >= 15 ? SAVANNA_PLATEAU : PLAINS;                                 // 暖干高地稀树 / 凉干高地草原
            }
            if (p >= 0.3) return v > 0.5 ? OLD_GROWTH_SPRUCE_TAIGA : TAIGA;              // 冷温带山地针叶林
            return WINDSWEPT_HILLS;
        }
        // 0091 凉温带暴露高地（苏格兰高地、挪威高原、巴塔哥尼亚丘陵型）：年均 2–8 °C、地势高（≥95）且起伏大或在丘顶/山脊 → 风袭类
        //（原只在山地分带里零星出现，且多落在 15 °C 的温暖高原上成积雪云杉林；修正后无处可去——用户"windswept 系列不是基本就没有用武之地了"）
        if (t >= 2 && t < 8 && hL >= 95 && (steep > 0.25 || topo > 0.3 || slope > 0.5)) {
            if (topo > 0.55 || slope > 0.9) return WINDSWEPT_GRAVELLY_HILLS;   // 风蚀山脊、陡坡：碎石裸露
            return p >= 0.45 ? WINDSWEPT_FOREST : WINDSWEPT_HILLS;           // 湿：风剪云杉林；干：草坡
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
                // 0081c 地形位置：干燥丘顶/岩脊（贫瘠沙土、薄土）松林，湿润洼地巨云杉——北方林里树种按地形分布
                if (topo > 0.45) return OLD_GROWTH_PINE_TAIGA;
                if (topo < -0.45) return OLD_GROWTH_SPRUCE_TAIGA;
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
            // 0081c 林-苔原交错带：裸露丘顶/山脊（风大、积雪薄、冻土浅）是苔原，背风谷地与坡地是针叶林——按地形位置分，
            // 越冷越多苔原（−13 °C 端 topo > 0.05 就是，0 °C 端 > 0.65）。原整个副极地带 P ≥ 0.12 一律雪林（连片 2300 格）
            double ridge = 0.05 + 0.6 * Math.min(1, (t + 13) / 13);
            if (topo > ridge) return SNOWY_PLAINS;
            return p >= 0.12 ? SNOWY_TAIGA : SNOWY_PLAINS;   // 0060：副极地泰加主导（P≥0.12；真实泰加在干旱大陆内部生长——低温低蒸发+永冻保水；干核心留苔原草原=东北西伯利亚型）；林线 T−13
        }
        // 0081d 极地：高地/丘顶冰帽与雪原（雪坡：粉雪、雪块——格陵兰/斯瓦尔巴冰帽长在极地高地上），低地苔原雪原，冰刺（区系稀有）。
        // 原极地带整片雪原（连片 2300 格）
        if (topo > 0.35 || h >= 110) return SNOWY_SLOPES;
        return t < -15 && v > 0.88 ? ICE_SPIKES : SNOWY_PLAINS;
    }

    /** 热带-副热带干旱族：区系变体选恶地三兄弟（恶地=干热台地侵蚀地貌）。 */
    static ClimateZone desertFamily(double p, double steep, double v) {
        // 0088 恶地改由恶地省（MacroClimate.classify / Relief.badlands：水平沉积岩层 + 半干旱，成片）给出；沙漠里不再零星出恶地，
        // 侵蚀恶地（原版随机陶土尖柱）不再使用——用户"恶地的柱子现在有点丑了……恶地大多都是沙漠的点缀"
        return DESERT;
    }
}
