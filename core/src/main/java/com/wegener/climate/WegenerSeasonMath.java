package com.wegener.climate;

/**
 * 纯 Java 24 节气天文与热力季节公式（零 {@code net.minecraft.*} 依赖，供服务端、客户端与离线单测共用）。
 *
 * <p>物理口径严格继承 {@link MacroClimate} 的一阶辐射能量平衡模型（EBM）：
 * <ul>
 *   <li>年周期相位 {@code northYearFrac ∈ [0, 1)} 以北半球立春（黄经 315°）为 0、春分（0°）为 3/24、夏至（90°）为 9/24、冬至（270°）为 21/24；</li>
 *   <li>跨赤道通过 {@link MacroClimate#hemisphereBlend(double)} 实现 $C^1$ 平滑反季（北夏南冬、赤道振幅归零）；</li>
 *   <li>海陆热力相位滞后 $\delta(c) = \arctan(\omega C_{\text{eff}} / B_{\text{eff}})$：大陆腹地约 27.5°（极值落于大暑/大寒），海洋性海岸约 47°–56°（天然呈现春寒秋暖）；</li>
 *   <li>瞬时降水在夏/冬双季降水（{@code pSumMm} / {@code pWinMm}）间连续摆动，驱动热带旱雨季、地中海夏干冬雨与季风冬干夏雨。</li>
 * </ul></p>
 */
public final class WegenerSeasonMath {
    private WegenerSeasonMath() {}

    public static final int SOLAR_TERMS = 24;
    public static final int DEFAULT_DAYS_PER_YEAR = 96;
    public static final int SPRING_EQUINOX_TERM = 3; // 春分（开局出生半球对齐点）
    public static final int AUTUMN_EQUINOX_TERM = 15; // 秋分（南半球出生时北半球对齐点 -> 南半球恰为春分）

    private static final double TWO_PI = Math.PI * 2.0;
    private static final double B_EFF_SEASON = 4.6;
    private static final double OMEGA_C_LAND = 2.4;
    private static final double OMEGA_C_OCEAN_PHASE = 6.8; // 海洋表层混合层热力滞后上限 ~55.9°（真实地球 ~50-55 天）
    private static final double PRECIP_PHASE_LAG_RAD = 0.24; // 约 13.8° 季风/ITCZ 降水相位滞后
    private static final double CC_P_HALF_MM = 900.0;

    /** 局部旱季干晴阈值（mm/yr 等效瞬时降水率；低于此值时非雨林/季节旱区停止落雨）。 */
    public static final double DRY_SEASON_STOP_MM = 185.0;
    /** 热带稀树草原雨季激活阈值（mm/yr 等效瞬时降水率；原版 savanna 默认不下雨，雨季高过此值恢复阵雨）。 */
    public static final double SAVANNA_WET_RAIN_MM = 420.0;

    /** 玻璃温室等效增温（°C）：透明屋顶遮挡天空 + 方块光照 >= 10。 */
    public static final double GREENHOUSE_WARM_BONUS_C = 18.0;

    /** 24 节气标准 ID（0=立春 .. 23=大寒），对应翻译键 {@code wegener.term.<id>}。 */
    public static final String[] TERM_IDS = {
        "lichun", "yushui", "jingzhe", "chunfen", "qingming", "guyu",
        "lixia", "xiaoman", "mangzhong", "xiazhi", "xiaoshu", "dashu",
        "liqiu", "chushu", "bailu", "qiufen", "hanlu", "shuangjiang",
        "lidong", "xiaoxue", "daxue", "dongzhi", "xiaohan", "dahan"
    };

    /** 四季标准 ID（0=春, 1=夏, 2=秋, 3=冬），对应翻译键 {@code wegener.season.<id>}。 */
    public static final String[] SEASON_IDS = {
        "spring", "summer", "autumn", "winter"
    };

    /** 农作物热力生态三分组。 */
    public enum CropGuild {
        /** 耐寒组（土豆、甜菜、云杉/松树苗）：>= 2°C 满速，-3..2°C 减速，< -3°C 露天休眠。 */
        HARDY(2.0, -3.0, "hardy"),
        /** 温带组（小麦、胡萝卜、橡/桦/樱花树苗）：>= 5°C 满速，0..5°C 减速，< 0°C 露天休眠。 */
        TEMPERATE(5.0, 0.0, "temperate"),
        /** 喜热组（西瓜、南瓜、甘蔗、可可、竹子、丛林/金合欢/红树苗）：>= 12°C 满速，6..12°C 减速，< 6°C 露天休眠。 */
        WARM(12.0, 6.0, "warm");

        public final double fullSpeedTempC;
        public final double dormantTempC;
        public final String id;

        CropGuild(double fullSpeedTempC, double dormantTempC, String id) {
            this.fullSpeedTempC = fullSpeedTempC;
            this.dormantTempC = dormantTempC;
            this.id = id;
        }
    }

    /** 将任意实数归一化至 [0, 1)。 */
    public static double wrap01(double x) {
        double r = x - Math.floor(x);
        return r >= 1.0 ? 0.0 : r;
    }

    /** 由北半球年相位 [0, 1) 与当地半球标志得到当地年相位 [0, 1)（南半球平移 0.5 年）。 */
    public static double localYearFrac(double northYearFrac, boolean northernHemisphere) {
        return wrap01(northernHemisphere ? northYearFrac : (northYearFrac + 0.5));
    }

    /** 当地年相位 [0, 1) 对应的 24 节气编号 0..23（0=立春, 3=春分, 9=夏至, 15=秋分, 21=冬至）。 */
    public static int solarTermIndex(double localYearFrac) {
        int idx = (int) Math.floor(wrap01(localYearFrac) * SOLAR_TERMS);
        return Math.max(0, Math.min(SOLAR_TERMS - 1, idx));
    }

    /** 当地年相位对应的四季编号 0..3（0=春, 1=夏, 2=秋, 3=冬）。 */
    public static int seasonIndex(double localYearFrac) {
        return solarTermIndex(localYearFrac) / 6;
    }

    /** 半节气量化步号 0..47（每 2 游戏日步进 1 档，用于客户端色彩低频刷新判定）。 */
    public static int halfSolarTermStep(double northYearFrac) {
        int step = (int) Math.floor(wrap01(northYearFrac) * (SOLAR_TERMS * 2));
        return Math.max(0, Math.min(SOLAR_TERMS * 2 - 1, step));
    }

    /** 按节气 ID 或英文/数字索引解析节气编号 0..23，未匹配返回 -1。 */
    public static int parseTermIndex(String token) {
        if (token == null || token.isEmpty()) return -1;
        String t = token.trim().toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < TERM_IDS.length; i++) {
            if (TERM_IDS[i].equals(t)) return i;
        }
        return switch (t) {
            case "spring" -> SPRING_EQUINOX_TERM;
            case "summer" -> 9;
            case "autumn", "fall" -> AUTUMN_EQUINOX_TERM;
            case "winter" -> 21;
            default -> -1;
        };
    }

    /** 由热力大陆度 c ∈ [0, 1] 计算海陆热力相位滞后 δ(c)（弧度）：内陆 ~0.481 rad (27.5°)，海洋 ~0.976 rad (55.9°)。 */
    public static double thermalPhaseLagRad(double continentality) {
        double c = Math.max(0.0, Math.min(1.0, continentality));
        double omegaC = OMEGA_C_LAND + (OMEGA_C_OCEAN_PHASE - OMEGA_C_LAND) * Math.pow(1.0 - c, 1.5);
        return Math.atan2(omegaC, B_EFF_SEASON);
    }

    /**
     * 北半球相对夏至（term 9）的轨道角 θ_N（弧度）：
     * 夏至（frac = 9/24）为 0，秋分（15/24）为 +π/2，冬至（21/24）为 π，春分（3/24）为 -π/2。
     */
    public static double northSolsticeAngleRad(double northYearFrac) {
        return TWO_PI * (wrap01(northYearFrac) - 9.0 / 24.0);
    }

    /**
     * 计算瞬时温度热力谐波因子 ∈ [-1, +1]（+1 = 当地最热极值，-1 = 当地最冷极值）：
     * 已耦合南北半球反季权重 {@code hemBlend ∈ [-1, +1]} 与海陆热力滞后 {@code thermalPhaseLagRad(cont)}。
     */
    public static double thermalWave(double northYearFrac, double hemBlend, double continentality) {
        double thetaN = northSolsticeAngleRad(northYearFrac);
        double lag = thermalPhaseLagRad(continentality);
        return Math.cos(thetaN - lag) * hemBlend;
    }

    /**
     * 瞬时气温（°C）：T(x,z,y,φ) = T_local + A_local · cos(θ_N − δ(c)) · hemBlend。
     */
    public static double instantTemperature(double tMeanLocal, double ampLocal,
                                            double northYearFrac, double hemBlend, double continentality) {
        return tMeanLocal + ampLocal * thermalWave(northYearFrac, hemBlend, continentality);
    }

    /**
     * 瞬时温度变化率符号（>0 表示当地处于升温春夏段，<0 表示降温秋冬段），
     * 用于区分“春嫩绿”与“秋金红”（同样温度下升温春与降温秋物候截然不同）。
     */
    public static double thermalTrend(double northYearFrac, double hemBlend, double continentality) {
        double thetaN = northSolsticeAngleRad(northYearFrac);
        double lag = thermalPhaseLagRad(continentality);
        return -Math.sin(thetaN - lag) * hemBlend;
    }

    /**
     * 瞬时等效年降水率（mm/yr）：在双季降水（{@code pSumMm} / {@code pWinMm}）间按半球轨道相位平滑摆动。
     */
    public static double instantPrecipMm(double pSumMm, double pWinMm, double northYearFrac, double hemBlend) {
        double pMean = 0.5 * (pSumMm + pWinMm);
        double pHalfDiff = 0.5 * (pSumMm - pWinMm);
        double wave = Math.cos(northSolsticeAngleRad(northYearFrac) - PRECIP_PHASE_LAG_RAD) * hemBlend;
        return Math.max(0.0, pMean + pHalfDiff * wave);
    }

    /** 将等效年降水率（mm/yr）归一化至与 {@link MacroClimate} 同源的 [0, 1] 湿润度。 */
    public static double precipMmToNorm(double pMm) {
        double m = Math.max(0.0, pMm);
        return m / (m + CC_P_HALF_MM);
    }

    /** 判定当前瞬时降水是否处于明显旱季干晴期（如热带旱季、地中海夏干或强季风冬干）。 */
    public static boolean isDrySeason(double pInstantMm, double pSumMm, double pWinMm) {
        double pMean = 0.5 * (pSumMm + pWinMm);
        // 仅当存在明显季节干湿分化或本身干燥且瞬时降水低于旱季阈值时停雨
        return pInstantMm < DRY_SEASON_STOP_MM && (pMean < 240.0 || pInstantMm < pMean * 0.52);
    }

    /**
     * 农作物/树苗按生态温带分组的生长保留概率 ∈ [0, 1]（绝不枯死）：
     * 低于 {@code dormantTempC} 返回 0（露天休眠），高于 {@code fullSpeedTempC} 返回 1（原版满速），中间线性平滑减速。
     */
    public static double cropGrowthFactor(CropGuild guild, double effectiveTempC) {
        if (effectiveTempC >= guild.fullSpeedTempC) return 1.0;
        if (effectiveTempC <= guild.dormantTempC) return 0.0;
        double u = (effectiveTempC - guild.dormantTempC) / (guild.fullSpeedTempC - guild.dormantTempC);
        return u * u * (3.0 - 2.0 * u);
    }

    /** 返回当前温度下最适宜的作物温带编码（供 HUD / 地质手册 / 指令展示）。 */
    public static String suitableCropBandId(double tempC) {
        if (tempC >= CropGuild.WARM.fullSpeedTempC) return "all";
        if (tempC >= CropGuild.TEMPERATE.fullSpeedTempC) return "temperate_hardy";
        if (tempC >= CropGuild.HARDY.fullSpeedTempC) return "hardy_only";
        if (tempC >= CropGuild.HARDY.dormantTempC) return "hardy_slow";
        return "dormant";
    }

    /** 返回当前瞬时干湿季状态编码（dry / wet / normal）。 */
    public static String moisturePhaseId(double pInstantMm, double pSumMm, double pWinMm) {
        double pMean = Math.max(1.0, 0.5 * (pSumMm + pWinMm));
        if (isDrySeason(pInstantMm, pSumMm, pWinMm)) return "dry";
        if (pInstantMm >= Math.max(SAVANNA_WET_RAIN_MM, pMean * 1.28)) return "wet";
        return "normal";
    }
}
