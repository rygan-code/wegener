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
        if (trenchW >= 0.22 && h < -34.0) return ABYSSAL_TRENCH_OCEAN;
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
    private static final double FU_OMEGA = 2.6;

    /**
     * 0085 带本地实际高度 hL 与本地坡度 slope（格/格）的分类（默认 cont=0.5 解析补全双季气候场）。
     */
    public static ClimateZone classify(double t, double p, double h, double steep, double v, double topo, double hL, double slope) {
        return classify(t, p, h, steep, v, topo, hL, slope, 0.5);
    }

    /** 带热力大陆度 cont∈[0,1] 的兼容分类（解析推导夏/冬温、Fu–Budyko 潜在蒸发与 PDD 冰川平衡后转入完整双季核心）。 */
    public static ClimateZone classify(double t, double p, double h, double steep, double v, double topo, double hL, double slope, double cont) {
        double c = Math.max(0.0, Math.min(1.0, cont));
        double pClamped = Math.max(0.01, Math.min(0.985, p));
        double pAnnMm = 950.0 * pClamped / (1.0 - pClamped);
        double amp = 8.9 + 5.2 * Math.pow(c, 1.8);
        double estG = Math.max(0.08, Math.min(0.95, 0.56 - t / 66.0));
        double petMm = MacroClimate.potentialEvapMm(t, amp, estG);
        double balMm = MacroClimate.glacierMassBalanceMm(t, amp, pAnnMm, pAnnMm);
        return classifyRawFull(t, p, h, steep, v, topo, hL, slope, t + amp, t - amp, pAnnMm, pAnnMm, petMm, balMm);
    }

    /**
     * Wave 2 完整双季热力学 + PDD 冰川物质平衡 + Fu–Budyko 干燥度生态分类入口。
     */
    public static ClimateZone classify(
            double t, double p, double h, double steep, double v, double topo, double hL, double slope,
            double tSummer, double tWinter, double pSumMm, double pWinMm, double petMm, double glacierBalMm) {
        return classifyRawFull(t, p, h, steep, v, topo, hL, slope, tSummer, tWinter, pSumMm, pWinMm, petMm, glacierBalMm);
    }

    /** 永久积雪带基准年均温门槛（湿区 -8.5 °C，干区降至 -13.5 °C），供纯数值诊断对照。 */
    public static double permanentSnowLineTemp(double p) {
        return SNOW_T - 5.0 * sstep01((0.42 - p) / 0.30);
    }

    /** 天空雨/雪湿球转换气温门槛（湿区 +0.5 °C，干区因蒸发潜热冷却升至 +2.5 °C），供 BiomeMixin 统一降水形态。 */
    public static double snowfallTemp(double p) {
        return 0.5 + 2.0 * sstep01((0.45 - p) / 0.35);
    }

    /** 物理地面永久雪线气温（湿区 -4.5 °C，干区因降雪不足降至 -8.5 °C）。 */
    public static double snowLineTemp(double p) {
        return -4.5 - 4.0 * sstep01((0.40 - p) / 0.28);
    }

    /** Fu (1981) 解析 Budyko 流域水热偶合蒸散发比例 E/P = 1 + Φ − (1 + Φ^ϖ)^(1/ϖ)。 */
    public static double fuEvapRatio(double phi) {
        double f = Math.max(0.0, phi);
        return 1.0 + f - Math.pow(1.0 + Math.pow(f, FU_OMEGA), 1.0 / FU_OMEGA);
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

    private static ClimateZone classifyRawFull(
            double t, double p, double h, double steep, double v, double topo, double hL, double slope,
            double tSummer, double tWinter, double pSumMm, double pWinMm, double petMm, double glacierBalMm) {
        if (h <= 62.0) {
            return ocean(t, h);
        }
        // 海岸带（63..66）：陡岸石质，冷岸雪滩
        if (h < 66) {
            if (steep > 0.55) return STONY_SHORE;
            return t < -2 ? SNOWY_BEACH : BEACH;
        }

        double pAnnMm = Math.max(1.0, 0.5 * (pSumMm + pWinMm));
        double fSum = pSumMm / Math.max(1.0, pSumMm + pWinMm);
        double phi = petMm / Math.max(10.0, pAnnMm);           // Fu–Budyko 干燥度 Φ = PET / P
        double runoffFrac = Math.max(0.0, 1.0 - fuEvapRatio(phi));
        boolean mediterranean = fSum < 0.40 && tWinter > 1.5 && t >= 9.0 && t < 20.5;
        boolean monsoon = fSum > 0.56 && p >= 0.45;
        boolean maritimeCool = (tSummer - tWinter) < 16.0 && tWinter > -2.5;

        // 0085 山地垂直分带：海拔 × 起伏连续过渡，以解析 PDD 物质平衡判雪线、以最暖月夏温 tSummer 判林线
        double elevW = sstep01((hL - 108.0) / 48.0);
        double rugW = sstep01((Math.max(steep * 1.1, Math.max(slope * 0.9, Math.abs(topo) * 0.85)) - 0.18) / 0.36);
        boolean alpine = elevW * (0.55 + 0.45 * rugW) >= 0.45;
        if (alpine) {
            double up = Math.max(0, topo), dn = Math.max(0, -topo);
            double balTopo = glacierBalMm - 220.0 * up + 260.0 * dn;
            double tsEff = tSummer + 1.4 * up - 1.8 * dn;      // 山脊风大偏冷、谷底静风略暖
            boolean rock = slope > 0.9;
            if (balTopo > 0.0) {                               // PDD 永久冰川与万年积雪带（B > 0）
                if (rock || up > 0.45) return balTopo > 450.0 ? FROZEN_PEAKS : JAGGED_PEAKS;
                if (balTopo <= 160.0 && t >= -14.0 && p >= 0.34 && up < 0.22 && slope < 0.55) return GROVE;
                return SNOWY_SLOPES;
            }
            if (balTopo > -280.0 && p >= 0.34 && t < -2.0) {   // 近平衡线湿冷雪坡与亚高山雪林（GROVE）
                if (rock) return balTopo > -140.0 ? JAGGED_PEAKS : STONY_PEAKS;
                if (balTopo > -180.0) {
                    return (p >= 0.36 && up < 0.28 && slope < 0.55) ? GROVE : SNOWY_SLOPES;
                }
            }
            if (tsEff < 7.8) {                                 // 最暖月低于高寒灌丛界：高寒寒漠 -> 泥炭苔原 -> 亚高山雪林 / 高山草甸
                if (rock) return STONY_PEAKS;
                if (tsEff >= 6.0 && t >= -14.0 && t <= -2.5 && tWinter <= -9.5 && p >= 0.38 && up < 0.35 && slope < 0.60) return GROVE;
                if (tsEff < 4.5 || t < -5.5) {
                    return (p >= 0.24 && up < 0.35 && slope < 0.55) ? TUNDRA : PERIGLACIAL_BARRENS;
                }
                if (tsEff >= 6.8 && p >= 0.44 && up < 0.32 && slope < 0.50) return MEADOW;
                if (p >= 0.08 && up < 0.42 && slope < 0.62) return TUNDRA;
                return PERIGLACIAL_BARRENS;
            }
            if (rock && t < 14) return STONY_PEAKS;            // 林带陡崖与裸岩脊
            if (tsEff < 10.6) {                                // Körner 亚高山林线过渡带（最暖月 ~7.8..10.6 °C）
                if (t >= -14.0 && t <= -2.5 && tWinter <= -9.5 && p >= 0.38 && up < 0.35 && slope < 0.60) return GROVE;
                if (tsEff < 9.6) {
                    if (p >= 0.12) return FOREST_TUNDRA;
                    if (p >= 0.08 && up < 0.42 && slope < 0.62) return TUNDRA;
                    return PERIGLACIAL_BARRENS;
                }
                if (p >= 0.36) return TAIGA;
                if (p >= 0.20) return WINDSWEPT_FOREST;
                if (p >= 0.12) return FOREST_TUNDRA;
                return t >= 1.5 ? TEMPERATE_STEPPE : PERIGLACIAL_BARRENS;
            }
            if (t >= 5 && t < 15 && p >= 0.40 && p < 0.78 && v > (monsoon ? 0.68 : 0.76) && topo > -0.08 && topo < 0.32) {
                return CHERRY_GROVE;
            }
            if (t >= 3 && p >= 0.40 && (v > 0.56 || phi > 1.25)) return MEADOW;
            if (t >= 18) return p >= 0.55 ? JUNGLE : p >= 0.28 ? SPARSE_JUNGLE : WINDSWEPT_SAVANNA;
            if (t >= 8) {
                if (t < 15 && p >= 0.60 && (v > 0.40 || maritimeCool) && hL < 165) return REDWOOD_FOREST;
                if (!mediterranean && p >= 0.48) return (p >= 0.68 || v < 0.24) ? DARK_FOREST : FOREST;
                if (p >= 0.34 && !mediterranean) return FOREST;
                if (t < 15 && (p < 0.25 || phi > 2.2)) return TEMPERATE_STEPPE;
                return t >= 15 ? SAVANNA_PLATEAU : PLAINS;
            }
            if (p >= 0.50) {
                if (t >= 7.0 && p >= 0.60 && (v > 0.40 || maritimeCool) && hL < 165) return REDWOOD_FOREST;
                if (up > 0.45 || v > 0.85) return OLD_GROWTH_PINE_TAIGA;
                return v > 0.5 ? OLD_GROWTH_SPRUCE_TAIGA : TAIGA;
            }
            if (t >= 5.5 && p >= 0.34 && v < 0.30) return BIRCH_FOREST;
            if (p >= 0.28) return v > 0.5 ? OLD_GROWTH_SPRUCE_TAIGA : TAIGA;
            if (p < 0.25 || phi > 2.2) {
                if (t >= 1.5) return TEMPERATE_STEPPE;
                return (p >= 0.08 && up < 0.42 && slope < 0.62) ? TUNDRA : PERIGLACIAL_BARRENS;
            }
            return WINDSWEPT_HILLS;
        }

        // 0091 凉温带风袭高地（苏格兰高地、挪威高原、巴塔哥尼亚丘陵型）
        if (t >= 2 && t < 8 && hL >= 95 && (steep > 0.25 || topo > 0.3 || slope > 0.5)) {
            if (p < 0.25 || phi > 2.1) return TEMPERATE_STEPPE;
            if (topo > 0.55 || slope > 0.9) return WINDSWEPT_GRAVELLY_HILLS;
            return p >= 0.44 ? WINDSWEPT_FOREST : WINDSWEPT_HILLS;
        }
        if (hL >= 100 && t >= 5 && t < 15 && p >= 0.40 && p < 0.78 && v > (monsoon ? 0.68 : 0.76)
                && topo > -0.08 && topo < 0.32 && (topo > -0.05 || slope > 0.10)) {
            return CHERRY_GROVE;
        }
        if (hL >= 100 && t >= 3 && p >= 0.40 && v > 0.56 && v <= 0.76) {
            return MEADOW;
        }
        if (hL >= 120.0 && t >= -12.5 && t <= -2.5 && tSummer >= 6.0 && tSummer < 10.6
                && tWinter <= -9.5 && p >= 0.42 && topo < 0.35 && slope < 0.60) {
            return GROVE;
        }
        // 低地湿地特判（暖湿红树/沼泽 + 寒温带 Fu 湿润泥炭酸沼）
        if (p >= 0.76 && h < 82 && t >= 10 && t <= 24) {
            return t >= 21 && v > 0.55 ? MANGROVE_SWAMP : SWAMP;
        }
        if (glacierBalMm <= 0.0 && t >= -2.5 && t <= 7.5 && (p >= 0.54 || runoffFrac >= 0.58) && p >= 0.44
                && h < 98.0 && steep < 0.16 && slope < 0.15) {
            return BOREAL_BOG;
        }

        // 热带 + 副热带暖湿 / 稀树 / 荒漠带（t ≥ 17.5，结合 Fu–Budyko 干燥度 Φ）
        if (t >= 20.5) {
            if (p >= 0.60 && phi < 1.35) return (v > 0.76 || (monsoon && v > 0.55)) ? BAMBOO_JUNGLE : JUNGLE;
            if (p >= 0.44 && phi < 2.0) return SPARSE_JUNGLE;
            if (p >= 0.26 && phi < 3.6) {
                if (steep > 0.42 && p < 0.46) return WINDSWEPT_SAVANNA;
                if (h >= 105 && v > 0.68) return SAVANNA_PLATEAU;
                return SAVANNA;
            }
            return desertFamily(p, steep, v);
        }
        if (t >= 17.5) {
            if (p >= 0.58 && phi < 1.35) return (t >= 19.5 && p >= 0.70) ? JUNGLE : SPARSE_JUNGLE;
            if (p >= 0.27 && p < 0.54 && phi < 3.6) {
                if (steep > 0.42 && p < 0.42) return WINDSWEPT_SAVANNA;
                if (h >= 105 && v > 0.68) return SAVANNA_PLATEAU;
                return SAVANNA;
            }
            if (p < 0.27 || phi >= 3.6) return desertFamily(p, steep, v);
        }

        // 暖温带（9.5..20.5 °C，嵌入地中海夏干型 fSum<0.40 与海洋性温带雨林分异）
        if (t >= 9.5) {
            if (t < 15.0 && p >= 0.58 && (v > 0.42 || (maritimeCool && fSum < 0.48))) return REDWOOD_FOREST;
            if (p >= 0.70 && phi < 0.95) return DARK_FOREST;
            if (p >= 0.42 && phi < 1.50 && !mediterranean) {
                if (v >= 0.26 && v <= 0.42 && topo < 0.22 && t >= 10.5) return FLOWER_FOREST;
                return v < 0.22 ? DARK_FOREST : FOREST;
            }
            if (mediterranean) {
                if (p < 0.24 || phi >= 3.2) return t >= 15.5 ? desertFamily(p, steep, v) : TEMPERATE_STEPPE;
                if (p >= 0.50 && v < 0.42) return FOREST;
                if (t >= 14.5) return (v > 0.70 && h >= 100) ? SAVANNA_PLATEAU : SAVANNA;
                return v > 0.62 ? SUNFLOWER_PLAINS : PLAINS;
            }
            if (p >= 0.26 && phi < 3.2) {
                if (t >= 16.0 && p < 0.42) return v > 0.70 && h >= 100 ? SAVANNA_PLATEAU : SAVANNA;
                if (t >= 13 && v > 0.76) return SUNFLOWER_PLAINS;
                if (t < 15.0 || v > 0.46) return v < 0.16 ? OLD_GROWTH_BIRCH_FOREST : BIRCH_FOREST;
                return PLAINS;
            }
            return t >= 15.5 ? desertFamily(p, steep, v) : ((p < 0.25 || phi >= 2.2) ? TEMPERATE_STEPPE : PLAINS);
        }

        // 永久冰盖域（严格以 PDD 年净物质平衡 glacierBalMm > 0 为界）
        if (glacierBalMm > 0.0) {
            if (h >= 120.0 || steep >= 0.32 || slope >= 0.38) return SNOWY_SLOPES;
            // Wave 4F (Branch 4): 极寒下降风蓝冰内陆核与剪切吹蚀带（南极蓝冰区 BIA 物理判据，占比收束至极地冰盖 ~6%–8%）
            if (t < -19.2 && glacierBalMm <= 20.0) return ICE_SPIKES;
            if (t < -17.2 && glacierBalMm <= 26.0 && (slope >= 0.075 || steep >= 0.16)) return ICE_SPIKES;
            return SNOWY_PLAINS;
        }

        // 季节融雪寒温带 / 泰加针叶林 / 亚北极林线 / 苔原 / 极地寒漠（严格由生长期夏温 tSummer、冬寒 tWinter 与水分驱动）
        if (tSummer >= 10.0) {
            // 西伯利亚/雅库茨克型强冬寒多年冻土针叶林（夏暖 >= 10 °C 可成林，冬极寒雪期长入 SNOWY_TAIGA）
            if (t < -4.0 && tWinter <= -18.0) {
                if (p >= 0.24) return SNOWY_TAIGA;
                if (p >= 0.14) return FOREST_TUNDRA;
                return PERIGLACIAL_BARRENS;
            }
            if (t >= 7.0 && p >= 0.58 && (v > 0.42 || maritimeCool)) return REDWOOD_FOREST;
            if (p >= 0.46 || (phi < 1.0 && p >= 0.38)) {
                if (topo > 0.45) return OLD_GROWTH_PINE_TAIGA;
                if (topo < -0.45) return OLD_GROWTH_SPRUCE_TAIGA;
                if (v > 0.85) return OLD_GROWTH_PINE_TAIGA;
                if (v < 0.12) return OLD_GROWTH_SPRUCE_TAIGA;
                return TAIGA;
            }
            if (t >= 0.5 && p >= 0.27) return v < 0.16 ? OLD_GROWTH_BIRCH_FOREST : BIRCH_FOREST;
            if (p >= 0.27) return TAIGA;
            if (tSummer < 11.2 && hL >= 105.0) {
                if (p >= 0.12) return FOREST_TUNDRA;
                if (p >= 0.08 && slope < 0.62) return TUNDRA;
                return PERIGLACIAL_BARRENS;
            }
            if (t >= 2.0 && (p < 0.25 || phi >= 2.1)) return TEMPERATE_STEPPE;
            return t >= -2.0 ? PLAINS : (p >= 0.16 ? FOREST_TUNDRA : TUNDRA);
        }

        // 亚北极林线过渡带（tSummer ∈ [6.5, 10.0)）：湿冷积雪带入 SNOWY_TAIGA，近林线入 FOREST_TUNDRA，偏凉干入 TUNDRA
        if (tSummer >= 6.5) {
            if (p >= 0.36 && (tSummer >= 7.8 || tWinter <= -8.5)) {
                return SNOWY_TAIGA;
            }
            if (tSummer >= 7.8) {
                if (p >= 0.20) return FOREST_TUNDRA;
                return (p >= 0.12 && slope < 0.55) ? TUNDRA : PERIGLACIAL_BARRENS;
            }
            return (p >= 0.14 && slope < 0.55) ? TUNDRA : PERIGLACIAL_BARRENS;
        }

        // 北极多年冻土苔原（tSummer ∈ [3.5, 6.5)）与高北极冰缘寒漠（tSummer < 3.5 或干旱/陡岩）
        if (tSummer >= 3.5 && p >= 0.16 && slope < 0.55) {
            return TUNDRA;
        }
        return PERIGLACIAL_BARRENS;
    }

    /** 热带-副热带干旱族：恶地由地质层控台地单独接管，干旱平原归沙漠。 */
    static ClimateZone desertFamily(double p, double steep, double v) {
        return DESERT;
    }
}
