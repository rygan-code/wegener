package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0081a 中小尺度起伏层（10–200 格）：按地质省份给样式与幅度，叠在原地形上（MacroHydro 刻河谷之前）。
 *
 * <p>用户"林带都没什么地形起伏……太过单调"，并要求"一定得要符合地质的逻辑"。实测 32×32 窗去平面趋势后的起伏中位只有
 * 0.1–0.4 格、相邻格高差 ≥2 的陡坎 0%——原地形最短起伏波长 ~270 格（褶皱）/420 格（沟谷），玩家尺度上近乎光滑斜面。
 *
 * <p>地质逻辑（省份来自 {@link MacroTerrain#geology}，64 格网格缓存、双线性插值）：
 * <ul>
 *   <li>沉积盆地（层状软岩、冲积平原）：低缓波状起伏（λ~150，幅 ~2 格）——西西伯利亚、北美大平原；其余大陆 ~4 格；</li>
 *   <li>克拉通/地盾（结晶岩）：丘岗与洼地相间的"岩丘地形"（λ~90 脊状，幅 ~6）——加拿大地盾、芬兰；</li>
 *   <li>丘陵省：圆丘（λ~110，幅 ~12）；盆岭：短轴丘（幅 +5）；</li>
 *   <li>造山带：随山体包络加大（0.15×包络高）、脊状（λ~70）——岩脊、山肋；</li>
 *   <li>寒带（年均 &lt; −2 °C）：冰碛丘（λ~35，幅 ≤2.5）——冰川退缩后的丘状冰碛地形；</li>
 *   <li>干旱区：中尺度起伏减弱（风积/洪积平原平坦；沙丘另议）。</li>
 * </ul>
 * 海岸低地（原地形 64–72）渐隐；河谷内与湖边的处理在 MacroHydro（谷内渐隐、湖边只抬不挖，免得水外溢）。纯函数，种子换了缓存作废。
 */
public final class Relief {
    private Relief() {}

    static final int GEO = 64;   // 地质网格（格）
    // P-1 亚格起伏常量（各省份幅度、波长与平缓系数）
    static final double BASE_AMP = 2.5, BASE_SED_DAMP = 0.5, KNOB_AMP = 3.5, KNOB_WL = 135;
    static final double HILL_PROV_AMP = 7.0, BR_RELIEF_AMP = 3.5, MTN_CRAG_SHARE = 0.033, MTN_CRAG_WL = 175, ARID_RELIEF_DAMP = 0.25;
    static final double MESO_WL = 150, MESO_HILL_WL = 160, MESO_PERSIST = 0.5;
    static final int MESO_OCT = 3;
    static final double MICRO_SHARE = 0.3, MICRO_GLAC_AMP = 2.5, MICRO_WL = 35, MICRO_PERSIST = 0.5;
    static final int MICRO_OCT = 2;
    // P-2 低地缓丘常量
    static final double UNDUL_L_AMP = 1.8, UNDUL_L_WL = 64, UNDUL_S_AMP = 0.8, UNDUL_S_WL = 28, UNDUL_PERSIST = 0.5;
    static final int UNDUL_OCT = 2;
    // 阶段 1 喀斯特微地貌常量（峰林/溶蚀洼地游戏尺度代理，③）
    static final double KARST_CARB_LO = 0.25, KARST_CARB_HI = 0.58, KARST_P_LO = 0.34, KARST_P_HI = 0.62;
    static final double KARST_T_LO = 6.0, KARST_T_HI = 16.0, KARST_H_LO = 74.0, KARST_H_HI = 92.0;
    static final double KARST_MTN_LO = 35.0, KARST_MTN_HI = 95.0, KARST_FLOOR_MIN = 66.0;
    static final double KARST_PATCH_WL = 720, KARST_TOWER_WL = 72, KARST_TOWER_H = 22.0;
    static final double KARST_DOLINE_WL = 76, KARST_DOLINE_D = 12.0;
    // 0125 谷—岭抬升下切项 = 0.42·max(0, U − 10)·(0.5 + K)。U0 = 10 格（~220 m）：低于此的抬升（平原上的微弱山体包络、穹隆边缘）河流已近均衡、不深切
    //（原项的 "海拔 − 100" 门槛同义；不减 U0 时平原中位 2 → 7 格，低地起伏整体变多）。系数按 4 种子随机陆地点与原项均值匹配 0.38–0.45；
    // 取 0.42 时 64 格窗高差 ≥14 格（&gt;300 m）40.2% → 43.1%（山地已偏多，见 0122），降到 0.38
    static final double DRAIN_UK = 0.12, DRAIN_U0 = 22, DRAIN_KB = 0.5;   // 0127 按 22 m/格 与地球山地占比 ~25% 标定（U0=22 排除平缓地盾台面），收敛溪畔平抬包络

    /** 起伏增量（格，有正有负）。h1 = 本列原地形。 */
    public static double at(double x, double z, double h1) {
        double[] p = parts(x, z, h1);
        return p[0] + p[1];
    }

    /**
     * 0083 分项：{随机起伏（中尺度+岩丘+岩脊+微起伏）, 陡崖与孤山（含喀斯特）, 谷—岭幅度}，都已乘海岸渐隐。
     * 谷—岭幅度给 MacroErosion：地面随离最近水道（河谷边缘/溪）的距离升高到这个幅度——水道处谷底、分水岭处山脊（树枝状谷—岭），
     * 随机起伏降为细节。用户"水系的形成还是不够真实"：原地形起伏是与水流无关的噪声，河谷是事后挖进去的。
     */
    public static double[] parts(double x, double z, double h1) {
        double[] out3 = new double[3];
        partsInto(x, z, h1, true, out3);
        return out3;
    }

    /** 与 {@link #parts} 同口径，写入调用方复用的 {@code out3[3]} 以免热路径分配。 */
    public static void partsInto(double x, double z, double h1, double[] out3) {
        partsInto(x, z, h1, true, out3);
    }

    /** 四分项：{随机起伏, 真陡崖与孤山, 谷—岭幅度, 非崖特殊地貌（沙丘/冻胀丘/角峰刃脊）}，供 {@code MacroErosion.withRelief} 仅对非崖项施以陡坡阻尼。 */
    public static void partsInto4(double x, double z, double h1, double[] out4) {
        partsInto(x, z, h1, true, out4);
    }

    /** 与 {@link #partsInto4} 同口径但不触发 {@code inselbergs} 水体探针，供粗尺度 LOD 跳过小溪/小湖缓存使用。 */
    public static void partsInto4Coarse(double x, double z, double h1, double[] out4) {
        partsInto(x, z, h1, false, out4);
    }

    /** 与 {@link #parts} 同口径但不触发 {@code inselbergs} 水体探针，供 {@code Ponds} 选址预估 {@code withRelief} 拔高而不成环。 */
    public static double[] staticParts(double x, double z, double h1) {
        double[] out3 = new double[3];
        partsInto(x, z, h1, false, out3);
        return out3;
    }

    /** 100% 无水文/侵蚀状态依赖的起伏分项，供群系定位候选粗筛使用。 */
    public static double[] noHydroParts(double x, double z, double h1) {
        double[] out3 = new double[3];
        evalNoHydro(x, z, h1, true, out3);
        return out3;
    }

    /** 100% 无水文/侵蚀状态依赖的标量起伏，供梯度采样免分配使用。 */
    public static double noHydroAt(double x, double z, double h1) {
        return evalNoHydro(x, z, h1, false, null);
    }

    /** 气候/生物群系专用的中宏观地质起伏（剔除 λ=35 格冰碛微丘、平原缓波、沙丘与冻胀丘以免群系椒盐效应）。 */
    public static double climateMesoAt(double x, double z, double h1, boolean noHydro) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        Memo rm = MEMO.get();
        double[] g = noHydro ? rm.gStaticParts : rm.gParts;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4];
        long s = MacroClimate.seed();
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double flat = 1.0;
        double cliffs = karstRelief(s, x, z, g, h1) + alpineAreteRelief(s, x, z, g, h1);
        if (!noHydro) {
            double[] tb = null;
            if (g[16] > 1e-4) {
                double tableW = g[16] * tablelandDissection(x, z);
                if (tableW > 1e-4) tb = tablelandEval(s, x, z, tableW, h1);
            }
            double badW = badlandsW(s, x, z, g);
            double badEdge = sstep(0.02, 0.06, badW);
            double badTop = badEdge > 0 ? badEdge * badW * sstep(0.35, 0.39, fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5)) : 0;
            flat = 1.0 - 0.85 * Math.max(tb != null ? tb[1] : 0.0, badTop);
            double badR = badEdge <= 0 ? 0.0 : badEdge * badlandsReliefWithW(s, x, z, badW, h1);
            cliffs += (tb != null ? tb[0] : 0.0) + badR + inselbergs(s, x, z);
        }
        double f150 = fbm(s ^ 0x5E11L, x, z, MESO_WL, MESO_OCT, MESO_PERSIST);
        double mh = Math.min(1, hill);
        double mesoN = mh > 0 ? f150 + (fbm(s ^ 0x5E19L, x, z, MESO_HILL_WL, MESO_OCT, MESO_PERSIST) - f150) * mh : f150;
        double meso = flat * (aBase + aHill) * (1 - ARID_RELIEF_DAMP * arid) * mesoN;
        double knob = aKnob > 0 ? aKnob * (ridged(s ^ 0x5E12L, x, z, KNOB_WL) - 0.555) * 2.5 : 0;
        double crag = aMtn > 0 ? aMtn * (ridged(s ^ 0x5E13L, x, z, MTN_CRAG_WL) - 0.555) * 2.5 : 0;
        return fc * (meso + knob + crag + cliffs);
    }

    private static double brWeight(double br) {
        return Math.min(1.0, Math.max(0.0, br / 65.0));
    }

    private static double evalNoHydro(double x, double z, double h1, boolean withDrain, double[] out3) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0) return 0.0;
        double[] g = MEMO.get().gStaticParts;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4], t = g[5], p = g[6];
        long s = MacroClimate.seed();
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double glac = sstep(-2, -9, t) * sstep(0.12, 0.30, p);
        double f150 = fbm(s ^ 0x5E11L, x, z, MESO_WL, MESO_OCT, MESO_PERSIST);
        double mh = Math.min(1, hill);
        double mesoN = mh > 0 ? f150 + (fbm(s ^ 0x5E19L, x, z, MESO_HILL_WL, MESO_OCT, MESO_PERSIST) - f150) * mh : f150;
        double meso = (aBase + aHill) * (1 - ARID_RELIEF_DAMP * arid) * mesoN;
        double knob = aKnob > 0 ? aKnob * (ridged(s ^ 0x5E12L, x, z, KNOB_WL) - 0.555) * 2.5 : 0;
        double crag = aMtn > 0 ? aMtn * (ridged(s ^ 0x5E13L, x, z, MTN_CRAG_WL) - 0.555) * 2.5 : 0;
        double micro = (MICRO_SHARE * (aBase + aHill + aKnob) + MICRO_GLAC_AMP * glac) * fbm(s ^ 0x5E14L, x, z, MICRO_WL, MICRO_OCT, MICRO_PERSIST);
        double lowland = (1 - mh) * (1 - sstep(20, 60, mtn));
        double undul = lowland > 0 ? lowland * (1 - 0.4 * sed) * (1 - ARID_RELIEF_DAMP * arid)
            * (UNDUL_L_AMP * fbm(s ^ 0x5E21L, x, z, UNDUL_L_WL, UNDUL_OCT, UNDUL_PERSIST)
             + UNDUL_S_AMP * fbm(s ^ 0x5E22L, x, z, UNDUL_S_WL, UNDUL_OCT, UNDUL_PERSIST)) : 0;
        double cliffs = karstRelief(s, x, z, g, h1) + alpineAreteRelief(s, x, z, g, h1);
        double p0 = fc * (meso + knob + crag + micro + undul);
        double p1 = fc * cliffs;
        if (out3 != null) {
            double inc = withDrain ? DRAIN_UK * Math.max(0, g[10] - DRAIN_U0) * (DRAIN_KB + g[11]) : 0.0;
            double drain = withDrain ? fc * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - ARID_RELIEF_DAMP * arid) + inc) : 0.0;
            out3[0] = p0;
            out3[1] = p1;
            out3[2] = drain;
        }
        return p0 + p1;
    }

    /** {@code Ponds.siteLevel} 专用零开销拒止筛查：先计算谷—岭幅度 drain 并在超 {@code drainMax} 时跳过随机/孤山噪点，否则校验预估拔高不超 {@code liftMax}（位一致）。 */
    public static double pondMountainDrainOrReject(double x, double z, double h1, double drainMax, double liftMax) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        double[] g = MEMO.get().gPond;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4], t = g[5], p = g[6];
        long s = MacroClimate.seed();
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double[] tb = null;
        if (g[16] > 1e-4) {
            double tableW = g[16] * tablelandDissection(x, z);
            if (tableW > 1e-4) tb = tablelandEval(s, x, z, tableW, h1);
        }
        double badW = badlandsW(s, x, z, g);
        double badTop = badW > 0.02 ? badW * sstep(0.35, 0.39, fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5)) : 0;
        double flat = 1.0 - 0.85 * Math.max(tb != null ? tb[1] : 0.0, badTop);
        double inc = DRAIN_UK * Math.max(0, g[10] - DRAIN_U0) * (DRAIN_KB + g[11]);
        double fcDrain = fc * flat * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - ARID_RELIEF_DAMP * arid) + inc);
        if (fcDrain > drainMax) return -1.0;

        double glac = sstep(-2, -9, t) * sstep(0.12, 0.30, p);
        double f150 = fbm(s ^ 0x5E11L, x, z, MESO_WL, MESO_OCT, MESO_PERSIST);
        double mh = Math.min(1, hill);
        double mesoN = mh > 0 ? f150 + (fbm(s ^ 0x5E19L, x, z, MESO_HILL_WL, MESO_OCT, MESO_PERSIST) - f150) * mh : f150;
        double meso = flat * (aBase + aHill) * (1 - ARID_RELIEF_DAMP * arid) * mesoN;
        double knob = aKnob > 0 ? aKnob * (ridged(s ^ 0x5E12L, x, z, KNOB_WL) - 0.555) * 2.5 : 0;
        double crag = aMtn > 0 ? aMtn * (ridged(s ^ 0x5E13L, x, z, MTN_CRAG_WL) - 0.555) * 2.5 : 0;
        double micro = flat * (MICRO_SHARE * (aBase + aHill + aKnob) + MICRO_GLAC_AMP * glac) * fbm(s ^ 0x5E14L, x, z, MICRO_WL, MICRO_OCT, MICRO_PERSIST);
        double lowland = (1 - mh) * (1 - sstep(20, 60, mtn)) * flat;
        double undul = lowland > 0 ? lowland * (1 - 0.4 * sed) * (1 - ARID_RELIEF_DAMP * arid)
            * (UNDUL_L_AMP * fbm(s ^ 0x5E21L, x, z, UNDUL_L_WL, UNDUL_OCT, UNDUL_PERSIST)
             + UNDUL_S_AMP * fbm(s ^ 0x5E22L, x, z, UNDUL_S_WL, UNDUL_OCT, UNDUL_PERSIST)) : 0;
        double badR = badW <= 0.02 ? 0 : badlandsReliefWithW(s, x, z, badW, h1);
        double cliffs = (tb != null ? tb[0] : 0.0) + badR + karstRelief(s, x, z, g, h1) + alpineAreteRelief(s, x, z, g, h1);
        double p0 = fc * (meso + knob + crag + micro + undul);
        double p1 = fc * cliffs;
        return Math.max(0.0, 0.6 * p0 + p1) + fcDrain > liftMax ? -1.0 : fcDrain;
    }

    /** 仅计算含海岸渐隐的谷—岭幅度 {@code rp[2]}，供 {@code Ponds.buildPond} 复用，免去整套随机/孤山噪点求值（位一致）。 */
    public static double staticDrain(double x, double z, double h1) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        double[] g = MEMO.get().gPond;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4];
        long s = MacroClimate.seed();
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double[] tb = null;
        if (g[16] > 1e-4) {
            double tableW = g[16] * tablelandDissection(x, z);
            if (tableW > 1e-4) tb = tablelandEval(s, x, z, tableW, h1);
        }
        double badW = badlandsW(s, x, z, g);
        double badTop = badW > 0.02 ? badW * sstep(0.35, 0.39, fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5)) : 0;
        double flat = 1.0 - 0.85 * Math.max(tb != null ? tb[1] : 0.0, badTop);
        double inc = DRAIN_UK * Math.max(0, g[10] - DRAIN_U0) * (DRAIN_KB + g[11]);
        return fc * flat * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - ARID_RELIEF_DAMP * arid) + inc);
    }

    private static void partsInto(double x, double z, double h1, boolean probeInselbergs, double[] out) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);   // 海岸低地渐隐（0115 近水掩膜）
        double inlandW = (fc >= 1.0 || h1 <= 62.90) ? 0.0 : com.wegener.erosion.WaterMask.inlandLowlandFade(x, z, h1);
        if (fc <= 0 && inlandW <= 0) {
            out[0] = 0; out[1] = 0; out[2] = 0;
            if (out.length >= 4) out[3] = 0;
            return;
        }
        Memo rm = MEMO.get();
        double[] g = probeInselbergs ? rm.gParts : rm.gStaticParts;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4], t = g[5], p = g[6];
        long s = MacroClimate.seed();
        // 幅度（半峰谷，格）
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);      // 0127 4.0→2.5（22 m/格）
        double aKnob = KNOB_AMP * crat;                           // 0127 6.0→3.5（地盾岩丘 ~50–80 m）
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br); // 0127 18/5→7/3.5（0111 按 11 m/格 翻倍；丘陵省高差回归 110–300 m = 5–14 格）
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);          // 0086 0.15→0.06：λ70 各向同性岩脊在山高 150 处 ±22 格，盖过了定向的岭谷（"橘皮"）
        double arid = g[14];                                      // 0129 共享干旱度 Geology.ARID
        double glac = sstep(-2, -9, t) * sstep(0.12, 0.30, p);   // 寒带湿润冰碛丘（排除高纬极干冷荒漠）
        double[] tb = null;
        double tableGeoW = 0.0;
        if (g[16] > 1e-4) {
            tableGeoW = g[16] * tablelandDissection(x, z);
            if (tableGeoW > 1e-4) tb = tablelandEval(s, x, z, tableGeoW, h1);
        }
        double badW = badlandsW(s, x, z, g);
        double badEdge = sstep(0.02, 0.06, badW);
        double badTop = badEdge > 0 ? badEdge * badW * sstep(0.35, 0.39, fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5)) : 0;
        double flat = 1.0 - 0.85 * Math.max(tb != null ? tb[1] : 0.0, badTop);   // 平顶桌山/恶地台面平整（硬帽岩），丘陵起伏压低
        // 0093 两个固定波长按丘陵权重混合——原 fbm(…, 150 − 40·hill) 波长随空间变：采样坐标 = 世界坐标/波长，世界坐标 ~10⁴ 时波长每格变一点就让采样坐标急移，
        // 等效频率放大几十倍，丘陵省边缘成一排排 ~20 格周期的平行直纹（用户"过直的褶皱带"一问时实测：2115 (−5500,−6650) 一带南北直纹）
        double f150 = fbm(s ^ 0x5E11L, x, z, MESO_WL, MESO_OCT, MESO_PERSIST);
        double mh = Math.min(1, hill);
        double mesoN = mh > 0 ? f150 + (fbm(s ^ 0x5E19L, x, z, MESO_HILL_WL, MESO_OCT, MESO_PERSIST) - f150) * mh : f150;
        double meso = flat * (aBase + aHill) * (1 - ARID_RELIEF_DAMP * arid) * mesoN;
        // 脊状噪声实测均值 0.555、标准差 0.202：居中并缩放到标准差 0.5（不整体抬高地面）
        double knob = aKnob > 0 ? aKnob * (ridged(s ^ 0x5E12L, x, z, KNOB_WL) - 0.555) * 2.5 : 0;
        double crag = aMtn > 0 ? aMtn * (ridged(s ^ 0x5E13L, x, z, MTN_CRAG_WL) - 0.555) * 2.5 : 0;
        double micro = flat * (MICRO_SHARE * (aBase + aHill + aKnob) + MICRO_GLAC_AMP * glac) * fbm(s ^ 0x5E14L, x, z, MICRO_WL, MICRO_OCT, MICRO_PERSIST);
        // 0112 低地缓丘（游戏尺度）：用户"森林平原几乎没有地形起伏，全是平地"——水平 1 格 ≈ 0.83 km，真实平原几十米高、一两公里宽的缓丘不到 2 格画不出，
        // 平原起伏只 ±1–2 格。λ64 + λ28 两层、幅 ~±3–5 格，只给非丘陵/非山地（它们已有起伏），沉积平原、干旱区减弱；水体附近照常渐隐（MacroErosion.withRelief）
        double lowland = (1 - mh) * (1 - sstep(20, 60, mtn)) * flat;
        double undul = lowland > 0 ? lowland * (1 - 0.4 * sed) * (1 - ARID_RELIEF_DAMP * arid)
            * (UNDUL_L_AMP * fbm(s ^ 0x5E21L, x, z, UNDUL_L_WL, UNDUL_OCT, UNDUL_PERSIST)
             + UNDUL_S_AMP * fbm(s ^ 0x5E22L, x, z, UNDUL_S_WL, UNDUL_OCT, UNDUL_PERSIST)) : 0;   // 0127 3.2/1.3→1.8/0.8（22 m/格 下平原缓丘 ~30–60 m）
        // 0131 断层崖 / 克拉通陡崖 / 大断崖已拆分至 Relief.tectonic()，后置于水文与沉积层之后、A3 与 talus 之前
        // 第一性原理耦合：沿桌山外麓碎屑裙（d∈[-42,-12] 约 30 格）按硬岩桌山覆盖度线性淡出沙丘，使 |∇(M·D)| < tan(34°) 干沙休止角且在岩脚前彻底归零
        double tableW = tb != null ? sstep(0.02, 0.25, tableGeoW) * sstep(-42.0, -12.0, tb[2]) : 0.0;
        double badR = badEdge <= 0 ? 0 : badEdge * badlandsReliefWithW(s, x, z, badW, h1);
        double dunes = duneRelief(s, x, z, g, h1, badW, tableW, fc, inlandW);
        double pingos = (probeInselbergs && t < 1.0) ? pingoRelief(s, x, z, h1, fc, inlandW) : 0.0;
        double trueCliffs = (tb != null ? tb[0] : 0.0) + badR
            + (probeInselbergs ? inselbergs(s, x, z) : 0.0)
            + karstRelief(s, x, z, g, h1);
        double wetFlat = Math.min(1.0,
            sstep(0.62, 0.78, p) * sstep(8.0, 12.0, t) * (1.0 - sstep(22.0, 26.0, t))
          + sstep(0.50, 0.62, p) * sstep(-3.0, 0.0, t) * (1.0 - sstep(7.0, 10.0, t)));
        double inlandDryW = inlandW * (1.0 - wetFlat);
        double lowGain = Math.max(0.0, 0.92 * inlandDryW - fc);
        double inlandSwell = 0.0;
        if (lowGain > 1e-4 && lowland > 0.0) {
            double ergDamp = 1.0;
            if (g[5] > 8.0 && g[6] < 0.24 && g[0] < 32.0) {
                double ergDryW = sstep(0.24, 0.10, g[6]) * sstep(8.0, 14.0, g[5]) * (1.0 - sstep(18.0, 32.0, g[0]));
                if (ergDryW > 0.0) {
                    ergDamp = 1.0 - 0.65 * ergDryW * sstep(0.42, 0.62, aridErgFactorWithGeo(s, x, z, g));
                }
            }
            double vn = com.wegener.hydro.MacroHydro.valleyNorm(x, z);
            double fpW = sstep(0.55, 1.05, vn);
            double nL = 0.5 + 0.5 * fbm(s ^ 0x5E21L, x, z, 140.0, 3, 0.52);
            double nM = 0.5 + 0.5 * fbm(s ^ 0x5E22L, x, z, 64.0, 2, 0.50);
            double nS = 0.5 + 0.5 * fbm(s ^ 0x5E14L, x, z, 32.0, 2, 0.50);
            double wave01 = sstep(0.18, 0.84, 0.58 * nL + 0.30 * nM + 0.12 * nS);
            double swellAmp = lowland * (1.0 - 0.15 * sed) * (1.0 - 0.20 * arid);
            double fpAmp = 7.4 + 8.6 * fpW;
            inlandSwell = lowGain * ergDamp * swellAmp * fpAmp * wave01;
        }
        // 谷—岭幅度：同地质省份的起伏幅度（沉积平原 ~3、一般大陆 ~6、丘陵省 ~25、地盾 +6、山地 +0.5×岩脊），干旱区减半、平顶山台面压低
        // 0111 山地 + 0.2×山体包络、高地 + 0.15×(海拔 − 100)：用户"山脉、丘陵比较少，大多数是平原"——玩家尺度（64 格 ≈ 53 km 窗）高差 &gt;300 m
        // 只占陆地 ~10%（地球 ~1/4）：山体是宽缓的大鼓包，缺深切的谷—岭。四种子平均 ~10% → ~21%
        // 0125 抬升下切项改由 U × K 驱动（原 0.28·山体 + 0.2·(海拔 − 100)：海拔是 U 的粗代理，实测二者 R² ≈ 0.9，但与岩性、气候无关）：
        // 谷深 ∝ 被抬起的高度 U（可下切的势能）× (b + K)（下切效率：软岩、湿润、冻融快）——同样抬升的软岩褶皱带/湿润山地沟谷深、干旱结晶岩高原浅。
        // b = 0.5：硬岩也会被切（K 只到 0.1–0.2，纯 U·K 让干旱地盾与山地谷—岭几乎消失：对原项拟合 R² 0.63–0.72，b = 0.5 时 0.81–0.87、减 U0 后相关 0.92–0.96）。干旱由 K 承担，不再乘外层 (1 − 0.5·干旱)
        double inc = DRAIN_UK * Math.max(0, g[10] - DRAIN_U0) * (DRAIN_KB + g[11]);
        double drain = flat * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - ARID_RELIEF_DAMP * arid) + inc);   // 0127 1.6→1.0
        out[0] = fc * (meso + knob + crag + micro + undul) + inlandSwell;
        out[2] = fc * drain;
        double nonCliff = dunes + pingos + fc * alpineAreteRelief(s, x, z, g, h1);
        if (out.length >= 4) {
            out[1] = fc * trueCliffs;
            out[3] = nonCliff;
        } else {
            out[1] = fc * trueCliffs + nonCliff;
        }
    }

    /**
     * 高山（{@code y > 172} 渐起、{@code y >= 248} 满强）凹形角峰-刃脊与雪槽雕琢：
     * 使用 C2 软尖脊函数保真 3–5 格山棱锐度并杜绝单格折痕，活跃造山包络以外（内陆真高原/桌山）维持平坦。
     */
    private static double alpineAreteRelief(long s, double x, double z, double[] g, double h1) {
        if (h1 <= 172.0 || g[0] <= 50.0) return 0.0;
        double hardRock = 0.55 + 0.55 * (1.0 - sstep(0.20, 0.85, g[13])) + 0.15 * g[12];
        double glacial = 0.50 + 0.50 * sstep(4.0, -7.0, g[5]) * (0.45 + 0.55 * sstep(0.12, 0.42, g[6]));
        double env = sstep(172.0, 248.0, h1) * sstep(50.0, 125.0, g[0]) * hardRock * glacial;
        if (env <= 1e-4) return 0.0;
        double wx = x + 13.0 * fbm(s ^ 0xA19E1L, x + 17.3, z - 29.7, 118.0, 2, 0.5);
        double wz = z + 13.0 * fbm(s ^ 0xA19E2L, x - 31.1, z + 13.9, 118.0, 2, 0.5);
        double r1 = softRidged(s ^ 0xA19E3L, wx + 11.7, wz - 17.3, 124.0, 0.24);
        double r2 = softRidged(s ^ 0xA19E4L, wx * 0.85 - wz * 0.52 - 19.1, wx * 0.52 + wz * 0.85 + 23.7, 70.0, 0.28);
        double arete = (r1 - 0.20) * 10.5 + (r2 - 0.26) * 2.2 + 2.2 * (r1 * r2 - 0.10);
        double couloir = -1.2 * sstep(0.42, 0.12, r1) * sstep(0.45, 0.15, r2);
        return env * (arete + couloir);
    }

    /**
     * 阶段 1 喀斯特微地貌：温暖湿润的碳酸盐台地/高地（有足够侵蚀水头 h1 > 74）叠加灰岩峰林与溶蚀洼地；
     * 下切受 KARST_FLOOR_MIN (= 66) 与外围 WaterMask 防悬空约束，绝不刺穿海平面或湖底。
     */
    private static double karstBaseWeight(double[] g, double h1) {
        if (h1 <= 45.0 || g[15] <= KARST_CARB_LO || g[6] <= KARST_P_LO || g[5] <= KARST_T_LO || g[0] >= KARST_MTN_HI) return 0.0;
        return sstep(KARST_CARB_LO, KARST_CARB_HI, g[15])
             * sstep(KARST_P_LO, KARST_P_HI, g[6])
             * sstep(KARST_T_LO, KARST_T_HI, g[5])
             * sstep(45.0, 56.0, h1)
             * (1 - sstep(KARST_MTN_LO, KARST_MTN_HI, g[0]));
    }

    private static double karstTowerAt(long s, double x, double z, double[] g, double h1) {
        double w = karstBaseWeight(g, h1);
        if (w <= 0.02) return 0.0;
        double mature = 0.35 + 0.65 * sstep(-0.3, 0.5, fbm(s ^ 0xCA450L, x, z, KARST_PATCH_WL, 2, 0.5));
        double tower = KARST_TOWER_H * sstep(0.42, 0.90, ridged(s ^ 0xCA451L, x, z, KARST_TOWER_WL));
        return w * mature * tower;
    }

    /** 浅海淹没喀斯特（桂林/下龙湾式沉溺灰岩峰林）：沿 P3 统一高度场在 h ∈ (45, 72) 与 {@link #karstRelief} 无缝衔接。 */
    public static double drownedKarstAt(double x, double z, double h1) {
        if (h1 <= 45.0 || h1 >= 72.0) return 0.0;
        double subW = 1.0 - com.wegener.erosion.WaterMask.coastFade(h1);
        if (subW <= 0.0) return 0.0;
        return subW * karstTowerAt(MacroClimate.seed(), x, z, geo(x, z), h1);
    }

    static double karstRelief(long s, double x, double z, double[] g, double h1) {
        double w = karstBaseWeight(g, h1);
        if (w <= 0.02) return 0;
        double mature = 0.35 + 0.65 * sstep(-0.3, 0.5, fbm(s ^ 0xCA450L, x, z, KARST_PATCH_WL, 2, 0.5));
        double tower = KARST_TOWER_H * sstep(0.42, 0.90, ridged(s ^ 0xCA451L, x, z, KARST_TOWER_WL));
        double pos = w * mature * tower;
        double doline = 0.0;
        if (h1 > KARST_H_LO) {
            double wh = w * sstep(KARST_H_LO, KARST_H_HI, h1);
            doline = wh * mature * KARST_DOLINE_D * sstep(-0.35, -1.10, fbm(s ^ 0xCA452L, x, z, KARST_DOLINE_WL, 2, 0.5))
                   * (1 - 0.7 * Math.min(1, tower / KARST_TOWER_H));
        }
        double delta = pos - doline;
        if (delta < 0 && h1 + delta < KARST_FLOOR_MIN) delta = Math.max(delta, KARST_FLOOR_MIN - h1);
        return delta;
    }

    /** 0131 活/年轻火山锥（vo[4] <= 1.5，含破火山口）避让系数：锥核 <=0.65 全让位、0.65..1.15 平滑恢复；老废火山（>=2）可保留断层切割。 */
    public static double youngVolcanoFade(double x, double z) {
        return MacroTerrain.youngVolcanoFade(x, z, 0.65, 1.15, true);
    }

    /**
     * 0131 构造陡坎层（断层崖、克拉通边缘陡崖、被动陆缘大断崖）：后置于 MacroHydro / deposit 之后、A3 与 talus 之前，
     * 使河流能先确立水口、河湖内平滑渐隐免成坝、活火山锥内不截断，且 A3 切沟与崩积裙真实改造断崖。
     */
    public static double tectonic(double x, double z, double h1) {
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h1);
        if (fcE <= 0) return 0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        double[] g = MEMO.get().gTec;
        geoInto(x, z, g);
        long s = MacroClimate.seed();
        double cliffs = fc > 0 ? fc * (faultScarps(s, x, z, g[4], g[7]) + escarpment(s, x, z, g[1], g[14])) : 0;
        double ge = fcE * greatEscarpment(s, x, z, g);
        double raw = cliffs + ge;
        if (raw == 0) return 0;
        double vf = youngVolcanoFade(x, z);
        if (vf <= 0) return 0;
        return raw * vf * com.wegener.erosion.WaterMask.tectonicFade(x, z, h1);
    }

    /** 与 {@link #tectonic} 同口径但不读取水文掩膜，供纯宏观群系定位预筛使用。 */
    public static double tectonicNoHydro(double x, double z, double h1) {
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h1);
        if (fcE <= 0) return 0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        double[] g = MEMO.get().gTec;
        geoInto(x, z, g);
        long s = MacroClimate.seed();
        double cliffs = fc > 0 ? fc * (faultScarps(s, x, z, g[4], g[7]) + escarpment(s, x, z, g[1], g[14])) : 0;
        double ge = fcE * greatEscarpment(s, x, z, g);
        double raw = cliffs + ge;
        if (raw == 0) return 0;
        double vf = youngVolcanoFade(x, z);
        return vf <= 0 ? 0 : raw * vf;
    }

    /** 构造陡坎层崖面（断层崖 / 克拉通陡崖 / 大断崖陡立迎面，排除平缓背坡）崖壁豁免权重 ∈ [0, 1]。 */
    public static double tectonicCliffMask(double x, double z, double h1) {
        if (com.wegener.erosion.WaterMask.coastFadeEscarp(h1) <= 0.0) return 0.0;
        double h0 = MacroTerrain.height(x, z);
        double t0 = tectonic(x, z, h0);
        if (Math.abs(t0) < 1e-4) return 0.0;
        double gx = (tectonic(x + 4.0, z, MacroTerrain.height(x + 4.0, z))
                   - tectonic(x - 4.0, z, MacroTerrain.height(x - 4.0, z))) * 0.125;
        double gz = (tectonic(x, z + 4.0, MacroTerrain.height(x, z + 4.0))
                   - tectonic(x, z - 4.0, MacroTerrain.height(x, z - 4.0))) * 0.125;
        return sstep(0.28, 0.78, Math.sqrt(gx * gx + gz * gz));
    }

    /** 100% 无水文/解剖依赖的恶地地质与气候前置门控，供群系定位粗筛使用。 */
    public static boolean badlandsPreGate(double x, double z, double h1) {
        if (h1 <= 72.0 || h1 >= 265.0) return false;
        double[] g = MEMO.get().gStaticParts;
        geoInto(x, z, g);
        double sub = Math.max(g[2], 0.8 * g[1]);
        if (sub <= 0.15 || g[14] <= 0.50 || g[5] <= 4.0 || g[0] >= 80.0) return false;
        double preW = sstep(0.15, 0.6, sub)
            * sstep(0.50, 0.88, g[14])
            * sstep(4, 10, g[5])
            * (1.0 - sstep(30, 80, g[0]))
            * sstep(72, 90, h1);
        return preW > 0.5;
    }

    // ===== 0081b 陡崖与孤山（地质逻辑见各函数；都在覆盖层，水体附近由 MacroErosion.withRelief 渐隐）=====

    /**
     * 0088 恶地省权重 0..1（层状台地峡谷型：科罗拉多高原 / 恶地国家公园）。用户"恶地的柱子现在有点丑了，而且现在恶地大多都是沙漠的点缀……大片的那种结构"。
     * 地质逻辑：软硬相间的水平沉积岩层（沉积盆地、克拉通高原）+ 半干旱到干旱（植被稀、暴雨冲刷）+ 温暖；造山带除外。
     * λ2400 区域场切成上千格的成片省份。群系（MacroClimate.classify）与地形共用此权重。
     */
    public static double badlands(double x, double z) {
        return badlandsW(MacroClimate.seed(), x, z, geo(x, z));
    }

    static final double BAD_INC_LO = 6.8, BAD_INC_HI = 11.2;   // 0120 恶地下切门槛（A3 刻深，格）；随 A3 K 15→13 等比同步缩放

    static double badlandsW(long s, double x, double z, double[] g) {
        double sub = Math.max(g[2], 0.8 * g[1]);
        if (sub <= 0.05) return 0;
        // 0091 降水 0.40→0.26 收紧到 0.32→0.20（真实恶地是明显的半干旱草原；0129 改读共享 Geology.ARID g[14]）
        double a = sstep(0.50, 0.88, g[14]) * sstep(4, 10, g[5]) * (1 - sstep(30, 80, g[0]));
        if (a <= 0) return 0;
        // 0091 要有可切割的高差：地面（宏观面）72 以下不成恶地、72→90 渐起——沿海/低平原紧贴侵蚀基准面，切不出冲沟与台阶（同上例：地面 66.6、离海很近）
        a *= sstep(72, 90, MacroTerrain.height(x, z));
        if (a <= 0) return 0;
        // 0120 有无由下切强度决定（原 λ2400 区域场取候选 12–23%）：恶地是软沉积岩被河流快速下切的谷坡（南达科他 White River 恶地、蒙大拿 Missouri Breaks）——
        // 用 A3 解剖层的刻深（汇水面积 × 坡度的河流功率代理）12→20 格（~260→440 m）渐起，取候选 14–32%，恶地沿下切最强的水系带分布
        return sstep(0.15, 0.6, sub) * a * sstep(BAD_INC_LO, BAD_INC_HI, com.wegener.erosion.A3Dissection.depth(x, z));
    }

    /**
     * 0088 恶地地形：阶梯台地（4 级 × 8 格岩层，崖宽 ~2–3 格，崖脚碎石坡）+ 台地边缘外的孤丘（残留方山，有底座）+ 全区细密冲沟（±2）。
     * 取代原版侵蚀恶地的随机陶土尖柱（不再使用 ERODED_BADLANDS）。台面高度按岩层，原版 bandlands 地表规则按绝对高度给陶土分色 → 层状岩壁。
     */
    static double badlandsRelief(long s, double x, double z, double[] g, double h1) {
        double w = badlandsW(s, x, z, g);
        if (w <= 0.02) return 0;
        return badlandsReliefWithW(s, x, z, w, h1);
    }

    private static double badlandsReliefWithW(long s, double x, double z, double w, double h1) {
        // 共享非等距沉积岩层阶梯：软页岩退坡成台、硬砂岩/泥岩钙质硬层出崖，消除固定 LAYER=10 周期机械台阶
        double bench = Geology.strataBenchDelta(x, z, h1);
        double hard = Geology.strataHardness(x, z, h1 + bench);
        double m = fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5);   // 与 mesas 同一侵蚀面（台地轮廓一致）
        double stairs = 0, butte = 0;
        for (int k = 0; k < 4; k++) {
            double tk = 0.40 + 0.09 * k;
            stairs += 8 * sstep(tk - 0.012, tk + 0.012, m);
            // 孤丘：每级崖前 0.05 带内（崖已后退处的残留），λ38 脊状噪声的高值点 → 6–12 格宽、高同一级岩层
            double band = sstep(tk - 0.075, tk - 0.05, m) * (1 - sstep(tk - 0.02, tk - 0.012, m));
            if (band > 0) butte = Math.max(butte, 8 * band * sstep(0.74, 0.80, ridged(s ^ (0xB077L + k), x, z, 38)));
        }
        double talus = 5 * sstep(0.26, 0.40, m);
        // 冲沟优先发育于软岩坡面（1 - hard），硬帽岩台缘保持陡直完整
        double rills = 1.2 * (0.25 + 0.75 * (1.0 - hard)) * (ridged(s ^ 0xB078L, x, z, 22) - 0.555) * 2.5;
        return w * (stairs + talus + butte + rills + bench);
    }

    static final double MESA_WL = 520, MESA_CLIFF_H = 17.0, MESA_TALUS_H = 7.0, MESA_BENCH2_H = 9.0;
    static final double MESA_RIM_T = 0.34, MESA_FGRAD = 1.0 / MESA_WL;
    static final int BUTTE_CELL = 112;
    static final double FAULT_H = 24, FAULT_WARP1_AMP = 160, FAULT_WARP1_WL = 420, FAULT_WARP2_AMP = 45, FAULT_WARP2_WL = 95;
    static final double FAULT_WL1 = 760, FAULT_W2_AMP = 0.14, FAULT_WL2 = 140, FAULT_W3_AMP = 0.05, FAULT_WL3 = 52;
    static final double ESC_WARP_AMP = 130, ESC_WARP_WL = 480;
    static final double ESC_W1_AMP = 0.15, ESC_W1_WL = 1200, ESC_W2_AMP = 0.08, ESC_W2_WL = 150, ESC_W3_AMP = 0.025, ESC_W3_WL = 35;

    private static double tablelandDissection(double x, double z) {
        double a3 = com.wegener.erosion.A3Dissection.depth(x, z);
        double b = Geology.at(x, z)[Geology.B];
        return sstep(0.85, 2.15, a3) * sstep(0.0075, 0.0185, b);
    }

    /** 64 格节点缓存的桌山/方山地质与地形门控（含 A3 下切门控，防低洼无水盆地乱起突兀台地）。 */
    public static double tablelandGate(double x, double z) {
        double preW = geoAt(x, z, 29);
        if (preW <= 1e-4) return 0.0;
        return preW * tablelandDissection(x, z);
    }

    /** 兼容探测/旧接口：返回坐标处平顶桌山/方山形态抬升量。 */
    static double mesas(long s, double x, double z, double sed, double t, double arid) {
        double w = tablelandGate(x, z);
        if (w <= 0.02) return 0.0;
        double[] tb = tablelandEval(s, x, z, w, macroHeightApprox(x, z));
        return tb == null ? 0.0 : tb[0];
    }

    /** 区块地表涂装查询：{w, d, hw, arid, crat, temp, precip}，不在桌山崖麓范围返回 {@code null}。 */
    public static double[] tablelandInfo(double x, double z) {
        double preW = geoAt(x, z, 29);
        if (preW <= 0.04) return null;
        double w = preW * tablelandDissection(x, z);
        if (w <= 0.08) return null;
        double[] tb = tablelandEval(MacroClimate.seed(), x, z, w, macroHeightApprox(x, z));
        if (tb == null || tb[2] < -34.0) return null;
        double[] g = geo(x, z);
        return new double[] {w, tb[2], tb[3], g[14], g[1], g[5], g[6]};
    }

    private static double tableContour(long s, double x, double z) {
        double jx = x + 28.0 * perlin(s ^ 0x3E61L, x / 170.0, z / 170.0)
                      + 14.0 * perlin(s ^ 0x3E62L, x / 64.0, z / 64.0);
        double jz = z + 28.0 * perlin(s ^ 0x3E63L, x / 170.0, z / 170.0)
                      + 14.0 * perlin(s ^ 0x3E64L, x / 64.0, z / 64.0);
        return fbm(s ^ 0x3E5AL, jx, jz, MESA_WL, 2, 0.45) - MESA_RIM_T;
    }

    private static double butteSignedDist(long s, double x, double z) {
        long gx0 = (long) Math.floor(x / BUTTE_CELL), gz0 = (long) Math.floor(z / BUTTE_CELL);
        double best = -1e9;
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                long h = hash(s ^ 0xB07E5L, gx, gz);
                if (u01(h) >= 0.48) continue;
                double cx = (gx + 0.18 + 0.64 * u01(hash(h, 1, 0))) * BUTTE_CELL;
                double cz = (gz + 0.18 + 0.64 * u01(hash(h, 2, 0))) * BUTTE_CELL;
                double dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz > 90.0 * 90.0) continue;
                double parentRaw = tableContour(s, cx, cz) / MESA_FGRAD;
                if (parentRaw < -92.0 || parentRaw > -24.0) continue;
                double rB = 11.0 + 9.0 * u01(hash(h, 3, 0));
                double ex = 0.78 + 0.47 * u01(hash(h, 4, 0));
                double ang = Math.PI * u01(hash(h, 5, 0));
                double p1 = 6.283 * u01(hash(h, 6, 0));
                double p2 = 6.283 * u01(hash(h, 7, 0));
                double ca = Math.cos(ang), sa = Math.sin(ang);
                double u = (dx * ca + dz * sa) / ex, v = (-dx * sa + dz * ca) * ex;
                double ellipDist = Math.sqrt(u * u + v * v);
                double th = Math.atan2(v, u);
                double shape = 1.0 + 0.12 * Math.cos(2.0 * th + p1) + 0.08 * Math.cos(4.0 * th + p2);
                double dB = rB * shape - ellipDist;
                if (dB > best) best = dB;
            }
        }
        return best;
    }

    /**
     * 双体制地球硬帽岩桌山与孤峰评价：干旱/半干旱沉积方山孤峰 + 湿热/温湿克拉通厚硬岩桌山（特普伊/岱崮）。
     * 返回 {heightDelta, flatMask, d, hw}，远外侧返回 {@code null}。
     */
    private static double[] tablelandEval(long s, double x, double z, double w, double h1) {
        double f0 = tableContour(s, x, z);
        double dRaw = f0 / MESA_FGRAD;
        if (dRaw < -600.0) return null;
        final double eps = 3.0;
        double gx = (tableContour(s, x + eps, z) - tableContour(s, x - eps, z)) / (2.0 * eps);
        double gz = (tableContour(s, x, z + eps) - tableContour(s, x, z - eps)) / (2.0 * eps);
        double dMain = f0 / Math.max(0.50 * MESA_FGRAD, Math.sqrt(gx * gx + gz * gz));
        double d = dMain;
        if (dMain < 26.0 && dRaw > -550.0) {
            double db = butteSignedDist(s, x, z);
            if (db > d) d = db;
        }
        if (d < -42.0) return null;

        double wMod = 0.5 + 1.4 * perlin(s ^ 0x3E65L, x / 95.0, z / 95.0);
        double hw = 7.5 + 2.5 * (wMod < 0 ? 0 : wMod > 1 ? 1 : wMod);
        double face = sstep(-hw, hw, d);
        double dToe = d + hw;
        double apron = d >= -hw ? 1.0 : Math.exp(dToe / 14.0) * sstep(-42.0, -hw - 4.0, d);
        double ledgeWin = sstep(0.02, 0.12, face) * (1.0 - sstep(0.88, 0.98, face));
        double yFace = h1 + w * (MESA_TALUS_H * apron + MESA_CLIFF_H * face);
        double bedLedge = ledgeWin > 0.0
            ? ledgeWin * 4.0 * face * (1.0 - face) * 3.2 * (Geology.strataHardness(x, z, yFace) - 0.5)
            : 0.0;
        double bench2 = dMain > 24.0 ? MESA_BENCH2_H * sstep(28.0, 50.0, dMain) : 0.0;
        double capWin = sstep(0.75, 0.92, face);
        double capEtch = capWin > 0.0 ? capWin * 0.9 * perlin(s ^ 0x3E66L, x / 22.0, z / 22.0) : 0.0;
        double h = w * (MESA_TALUS_H * apron + MESA_CLIFF_H * face + bench2 + bedLedge + capEtch);
        double flatMask = w * sstep(-2.0, 3.0, d);
        return new double[] {h, flatMask, d, hw};
    }

    /** 起伏地貌陡壁（桌山/方山岩壁、恶地阶梯、喀斯特塔林、孤立岛山）豁免权重 ∈ [0, 1]，供 {@code SlopeLimiter} 保留陡壁质感。 */
    public static double landformCliffMask(double x, double z, double h1) {
        if (com.wegener.erosion.WaterMask.coastFade(h1) <= 0.0) return 0.0;
        double[] g = MEMO.get().gCliff;
        geoInto(x, z, g);
        long s = MacroClimate.seed();
        double wTb = 0.0;
        if (g[16] > 1e-4) {
            double tw = g[16] * tablelandDissection(x, z);
            if (tw > 0.05) {
                double[] tb = tablelandEval(s, x, z, tw, h1);
                if (tb != null) {
                    wTb = sstep(0.05, 0.22, tw) * Math.max(
                        1.0 - sstep(tb[3] + 4.0, tb[3] + 18.0, Math.abs(tb[2])),
                        sstep(18.0, 26.0, tb[2]) * (1.0 - sstep(48.0, 58.0, tb[2])));
                }
            }
        }
        double wBad = sstep(0.12, 0.35, badlandsW(s, x, z, g));
        double wKarst = sstep(0.10, 0.32, karstBaseWeight(g, h1));
        double wInsG = sstep(0.08, 0.16, g[12]) * sstep(7.5, 10.5, g[5]) * (1.0 - sstep(45.0, 65.0, g[0]));
        double wIns = wInsG > 0.0 ? wInsG * sstep(1.5, 6.0, inselbergs(s, x, z)) : 0.0;
        return Math.max(Math.max(wTb, wBad), Math.max(wKarst, wIns));
    }

    /**
     * 断层崖：拉张区（盆岭区、裂谷带）的正断层——掀斜断块：断层线（λ900 噪声零线）一侧是 ~24 格高、~6 格宽的陡峭断层面，
     * 抬升盘背面向远离断层方向缓缓倾斜下去（~100 格）。0081d：原高度按盆岭权重成比例（大多 2–3 格，游戏里看不出）、漏了裂谷带——
     * 改为拉张区内给足高度（权重只管有无）。
     */
    static double faultScarps(long s, double x, double z, double br, double rift) {
        double w = Math.max(sstep(0.03, 0.15, brWeight(br)), sstep(2, 15, rift));
        if (w <= 1e-4) return 0;
        // 0084：按到断层线的实际距离（噪声值 / 梯度）做；
        // 0131 多尺度域扭曲打破直线断面 + 沿走向断距变化 + 变化坡宽 + 崖面岩阶微起伏
        double n = faultNoise(s, x, z);
        final double fGrad = 1.0 / FAULT_WL1;
        double dBack = n / fGrad;
        double gx = (faultNoise(s, x + 2, z) - n) * 0.5;
        double gz = (faultNoise(s, x, z + 2) - n) * 0.5;
        double d = n / Math.max(0.45 * fGrad, Math.sqrt(gx * gx + gz * gz));   // 断崖面局部归一化距离（|∇n|→0 奇点不影响背坡）
        if (d <= -40.0 && dBack <= -280.0) return 0;
        double st = 0.5 + 1.5 * perlin(s ^ 0xFA31L, x / 220, z / 220);
        double strike = 0.35 + 0.90 * (st < 0 ? 0 : st > 1 ? 1 : st);
        double wf = 0.5 + 1.6 * perlin(s ^ 0xFA32L, x / 90, z / 90);
        double hw = 4.5 + 6.5 * (wf < 0 ? 0 : wf > 1 ? 1 : wf);
        double face = sstep(-hw, hw, d);
        double back = Math.exp(-Math.max(0, dBack) / 100);
        double talus = 0.18 * (1 - face) * sstep(-hw - 16, -hw + 1, d);
        double foot = -0.3 * Math.exp(-Math.max(0, -dBack) / 90) * (1 - sstep(180, 280, -dBack));
        double ledge = face > 0 && face < 1 ? 4 * face * (1 - face) * 2.4 * perlin(s ^ 0xFA33L, x / 26, z / 26) : 0;
        return w * (FAULT_H * strike * (face * (0.4 + 0.6 * back) + talus + foot) + ledge);
    }

    static final double FAULT_GABOR_CELL = 480.0, FAULT_GABOR_R = 590.0;

    static double faultNoise(long s, double x, double z) {
        double wx = x + FAULT_WARP1_AMP * perlin(s ^ 0xFA21L, x / FAULT_WARP1_WL, z / FAULT_WARP1_WL)
                      + FAULT_WARP2_AMP * perlin(s ^ 0xFA23L, x / FAULT_WARP2_WL, z / FAULT_WARP2_WL);
        double wz = z + FAULT_WARP1_AMP * perlin(s ^ 0xFA22L, x / FAULT_WARP1_WL, z / FAULT_WARP1_WL)
                      + FAULT_WARP2_AMP * perlin(s ^ 0xFA24L, x / FAULT_WARP2_WL, z / FAULT_WARP2_WL);
        return gaborFaultPrimary(s, wx, wz)
             + FAULT_W2_AMP * perlin(s ^ 0xFA18L, wx / FAULT_WL2, wz / FAULT_WL2)
             + FAULT_W3_AMP * perlin(s ^ 0xFA19L, x / FAULT_WL3, z / FAULT_WL3);
    }

    /** C2 紧支集局部 Gabor 正断层主场：在固定核中心处读取板界距离梯度 ∇node[9] 对齐主断层走向，避开全球旋转带来的坐标放大锯齿。 */
    private static double gaborFaultPrimary(long s, double wx, double wz) {
        State st = state();
        Memo m = MEMO.get();
        if (m.epoch != st.cacheGen) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.fgOk, false);
            m.epoch = st.cacheGen;
        }
        if (m.fgSeed != s) {
            java.util.Arrays.fill(m.fgOk, false);
            m.fgSeed = s;
        }
        long ix0 = (long) Math.floor(wx / FAULT_GABOR_CELL), iz0 = (long) Math.floor(wz / FAULT_GABOR_CELL);
        double r2Max = FAULT_GABOR_R * FAULT_GABOR_R;
        double sum = 0.0;
        for (long dzC = -1; dzC <= 1; dzC++) {
            for (long dxC = -1; dxC <= 1; dxC++) {
                long ix = ix0 + dxC, iz = iz0 + dzC;
                long key = (ix << 32) ^ (iz & 0xFFFFFFFFL);
                int slot = (((int) ix) * 31 + (int) iz) & 63;
                double cx, cz, nx, nz, phi;
                if (m.fgOk[slot] && m.fgk[slot] == key) {
                    cx = m.fgCx[slot]; cz = m.fgCz[slot];
                    nx = m.fgNx[slot]; nz = m.fgNz[slot];
                    phi = m.fgPhi[slot];
                } else {
                    long h = hash(s ^ 0xFA17L, ix, iz);
                    cx = (ix + 0.25 + 0.50 * u01(hash(h, 1, 0))) * FAULT_GABOR_CELL;
                    cz = (iz + 0.25 + 0.50 * u01(hash(h, 2, 0))) * FAULT_GABOR_CELL;
                    int ci = (int) Math.floor(cx / GEO), cj = (int) Math.floor(cz / GEO);
                    double gx = node(ci + 2, cj)[9] - node(ci - 2, cj)[9];
                    double gz = node(ci, cj + 2)[9] - node(ci, cj - 2)[9];
                    double ang = Math.sqrt(gx * gx + gz * gz) > 8.0
                        ? Math.atan2(gz, gx)
                        : Math.PI * 2.0 * u01(hash(h, 3, 0));
                    ang += (u01(hash(h, 4, 0)) - 0.5) * 0.52;
                    nx = Math.cos(ang); nz = Math.sin(ang);
                    phi = Math.PI * 2.0 * u01(hash(h, 5, 0));
                    m.fgk[slot] = key; m.fgCx[slot] = cx; m.fgCz[slot] = cz;
                    m.fgNx[slot] = nx; m.fgNz[slot] = nz; m.fgPhi[slot] = phi;
                    m.fgOk[slot] = true;
                }
                double dx = wx - cx, dz = wz - cz;
                double r2 = dx * dx + dz * dz;
                if (r2 >= r2Max) continue;
                double w = 1.0 - r2 / r2Max;
                double env = w * w * w;
                sum += env * Math.sin(2.0 * Math.PI * (dx * nx + dz * nz) / FAULT_WL1 + phi);
            }
        }
        return 0.42 * sum;
    }

    /** 高原陡坎：克拉通高原边缘（大断崖型）——把克拉通值的平缓过渡收紧到中点附近（加噪声免直线），台面与低地之间一道 ~20 格陡坎。 */
    static double escarpment(long s, double x, double z, double crat, double arid) {
        double cratEdge = sstep(0.02, 0.08, crat) * (1.0 - sstep(0.92, 0.98, crat));
        if (cratEdge <= 0.0) return 0;
        double rel = cratContrastAt(x, z);
        double gate = cratEdge * (0.5 + 0.5 * arid) * sstep(ESC_REL_LO, ESC_REL_HI, rel) * Math.min(1, rel / ESC_H);   // 0122 崖高不超过台面高差；0129 改读共享 Geology.ARID
        if (gate <= 1e-4) return 0;
        final double eps = 3.0;
        double f = escField(s, x, z, crat);
        double gx = (escField(s, x + eps, z, geoAt(x + eps, z, 1)) - escField(s, x - eps, z, geoAt(x - eps, z, 1))) / (2.0 * eps);
        double gz = (escField(s, x, z + eps, geoAt(x, z + eps, 1)) - escField(s, x, z - eps, geoAt(x, z - eps, 1))) / (2.0 * eps);
        double u = f / Math.max(0.45 * ESC_GRAD, Math.sqrt(gx * gx + gz * gz));   // 崖面局部归一化有向距离
        double uBack = f / ESC_GRAD;
        if ((u < -50 && uBack < -50) || (u > 520 && uBack > 520)) return 0;
        double st = 0.5 + 1.4 * perlin(s ^ 0xE5D1L, x / 240, z / 240);
        double strike = 0.55 + 0.65 * (st < 0 ? 0 : st > 1 ? 1 : st);
        double wf = 0.5 + 1.5 * perlin(s ^ 0xE5D2L, x / 100, z / 100);
        double hw = 7.0 + 8.0 * (wf < 0 ? 0 : wf > 1 ? 1 : wf);
        double face = sstep(-hw, hw, u);
        double back = Math.exp(-Math.max(0, uBack) / 250) * (1 - sstep(320, 500, uBack));
        double talus = 0.15 * (1 - face) * sstep(-hw - 20, -hw, u);
        double ledge = 4 * face * (1 - face) * 2.5 * perlin(s ^ 0xE5D3L, x / 28, z / 28);
        return gate * (ESC_H * strike * (face * back + talus) + ledge);
    }

    private static double escField(long s, double x, double z, double crat) {
        double wx = x + ESC_WARP_AMP * perlin(s ^ 0xE5CCL, x / ESC_WARP_WL, z / ESC_WARP_WL);
        double wz = z + ESC_WARP_AMP * perlin(s ^ 0xE5CDL, x / ESC_WARP_WL, z / ESC_WARP_WL);
        double c = crat + ESC_W1_AMP * perlin(s ^ 0xE5C9L, wx / ESC_W1_WL, wz / ESC_W1_WL)
                        + ESC_W2_AMP * perlin(s ^ 0xE5CAL, wx / ESC_W2_WL, wz / ESC_W2_WL)
                        + ESC_W3_AMP * perlin(s ^ 0xE5CBL, x / ESC_W3_WL, z / ESC_W3_WL);
        return c - 0.5;
    }

    static final double ESC_REL_LO = 12, ESC_REL_HI = 25;   // 0119 内陆断崖台面高差门槛（格）；0122 35/50 → 12/25（地盾比地台只高 ~28 格，边缘高差中位 9–22；地球单面山崖落差 100–600 m）

    /** 0119 克拉通高原边缘高差（格）：64 格节点双线性插值。 */
    static double cratContrastAt(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double a = cratContrast(i, j), b = cratContrast(i + 1, j), c = cratContrast(i, j + 1), d = cratContrast(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    static double cratContrast(int i, int j) {
        State st = state();
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        Double v = st.contr.get(key);
        if (v != null) return v;
        double[] n0 = node(i, j);
        double r = 0;
        // 只取克拉通自身轮廓形成的边缘：克拉通范围另乘"离板界 1200→2600 格"与"非造山带"渐变，这两段边缘平行于板界/造山带（近直线），
        // 地质上是朝活动带缓倾、不成崖（实测直段：弦 2192 km、偏离 0.06）
        double gate = sstep(0.01, 0.05, n0[1]) * (1.0 - sstep(0.95, 0.99, n0[1]))
                    * sstep(0.82, 0.90, n0[8]) * (1.0 - sstep(12.0, 22.0, n0[0])) * sstep(500.0, 750.0, n0[9]);
        if (gate > 0.0) {
            double gx = node(i + 1, j)[1] - node(i - 1, j)[1], gz = node(i, j + 1)[1] - node(i, j - 1)[1], gl = Math.sqrt(gx * gx + gz * gz);
            if (gl > 1e-6) {
                double x = (double) i * GEO, z = (double) j * GEO;
                r = gate * (MacroTerrain.height(x + gx / gl * 400, z + gz / gl * 400) - MacroTerrain.height(x - gx / gl * 400, z - gz / gl * 400));
            }
        }
        if (st.contr.size() > 48_000) st.contr.clear();
        st.contr.put(key, r);
        return r;
    }

    static final double ESC_H = 26, ESC_GRAD = 0.0008;   // 0109 内陆断崖高、克拉通值每格变化（换算格距）

    static final double GE_H = 40, GE_C = 0.655, GE_GRAD = 0.0005;   // 0092 大断崖：崖高（格）、地壳值等值线（离海 ~100–220 格）、地壳值每格变化（换算格距）

    /**
     * 0092 被动陆缘大断崖（南部非洲大断崖 / 德拉肯斯山、西高止山、巴西海岸山脉、澳大利亚东部大断崖）：抬升的被动大陆边缘被侵蚀后退，
     * 离海一两百格处一道平行海岸的连续陡崖，崖顶最高、背坡向内陆缓倾（崖顶 = 分水岭）。等值线取平滑地壳场（大尺度海岸的平行线，不随细碎海湾弯折），
     * 两级噪声让崖线弯曲带凹口；崖面 ~10 格、崖脚碎石坡、背坡 ~300 格降到 0（不抬高整个内陆）。
     * 只在被动陆缘（离板界 800→1800 渐起）、非造山带、非强沉积盆地、λ4000 区域场取约六成海岸。
     */
    static double greatEscarpment(long s, double x, double z, double[] g) {
        double[] wu = greatEscarpmentLine(s, x, z, g);
        if (wu == null) return 0;
        double w = wu[0], u = wu[1], uBack = wu.length > 2 ? wu[2] : u;
        double st = 0.5 + 1.4 * perlin(s ^ 0x6E61L, x / 280, z / 280);
        double strike = 0.55 + 0.65 * (st < 0 ? 0 : st > 1 ? 1 : st);
        double wf = 0.5 + 1.5 * perlin(s ^ 0x6E62L, x / 110, z / 110);
        double hw = 8.0 + 10.0 * (wf < 0 ? 0 : wf > 1 ? 1 : wf);   // 总崖坡宽 ~16..36 格，保持可辨斜坡而非竖直砖墙
        double face = sstep(-hw, hw, u);
        double back = Math.exp(-Math.max(0, uBack) / 300) * (1 - sstep(300, 480, uBack));   // 背坡用全局稳态距离，避免背坡噪声极值 |∇f|→0 导致 u 尖峰成墙
        double talus = 0.15 * (1 - face) * sstep(-hw - 22, -hw, u);
        double ledge = 4 * face * (1 - face) * 3.0 * perlin(s ^ 0x6E63L, x / 32, z / 32);
        return w * (GE_H * strike * (face * back + talus) + ledge);
    }

    /** 大断崖门控权重与到崖线的有向距离 {w, u}（格，内陆为正）；不在大断崖带 → null。探针测崖线长度/弯曲度也用它。 */
    static double[] greatEscarpmentLine(long s, double x, double z, double[] g) {
        double c = g[8], e1 = g[9];
        if (c < GE_C - 0.18) return null;
        // 门控：离板界 800→1800（被动陆缘，只排除紧贴活动陆缘的海岸）、非造山带、只排除很强的沉积盆地（崖前本就是沿海沉积平原）
        double w = sstep(800, 1800, e1) * (1 - sstep(30, 80, g[0])) * (1 - sstep(0.5, 0.9, g[2]));
        if (w <= 1e-4) return null;
        w *= sstep(GE_HINT_LO, GE_HINT_HI, hinterlandAt(x, z));
        if (w <= 1e-4) return null;
        // 阶段 1 修复 fbm 偏置，同时用 C1 平滑的 fbm 取代含尖拐点的 ridged 并按中心差分 |∇f| 归一化有向距离 u（防止 |∇u|>>1 把斜坡压缩成单格直墙）
        final double eps = 3.0;
        double f = geField(s, x, z, g[8], g[11]);
        double uBack = f / GE_GRAD;
        double[] ckpx = new double[2], ckmx = new double[2], ckpz = new double[2], ckmz = new double[2];
        geoCrustAndK(x + eps, z, ckpx);
        geoCrustAndK(x - eps, z, ckmx);
        geoCrustAndK(x, z + eps, ckpz);
        geoCrustAndK(x, z - eps, ckmz);
        final double kScale = GE_RETREAT * GE_GRAD;
        double gcx = ((ckpx[0] - kScale * ckpx[1]) - (ckmx[0] - kScale * ckmx[1])) / (2.0 * eps);
        double gcz = ((ckpz[0] - kScale * ckpz[1]) - (ckmz[0] - kScale * ckmz[1])) / (2.0 * eps);
        double maxGrad = Math.sqrt(gcx * gcx + gcz * gcz) + 0.008;
        if ((uBack >= 485.0 && f >= 20.0 * maxGrad) || f <= -42.0 * Math.max(0.45 * GE_GRAD, maxGrad)) {
            return null;
        }
        double fpx = geField(s, x + eps, z, ckpx[0], ckpx[1]);
        double fmx = geField(s, x - eps, z, ckmx[0], ckmx[1]);
        double fpz = geField(s, x, z + eps, ckpz[0], ckpz[1]);
        double fmz = geField(s, x, z - eps, ckmz[0], ckmz[1]);
        double gx = (fpx - fmx) / (2.0 * eps);
        double gz = (fpz - fmz) / (2.0 * eps);
        double u = f / Math.max(0.45 * GE_GRAD, Math.sqrt(gx * gx + gz * gz));
        if (u <= -42.0 || (u >= 20.0 && uBack >= 485.0)) return null;
        return new double[] {w, u, uBack};
    }

    private static double geField(long s, double x, double z, double c, double k) {
        double cn = c + GE_W1_AMP * fbm(s ^ 0x6E5DL, x, z, GE_W1_WL, 2, 0.5)
                      + GE_W2_AMP * fbm(s ^ 0x6E5FL, x, z, GE_W2_WL, 2, 0.5)
                      + GE_W3_AMP * fbm(s ^ 0x6E5EL, x, z, GE_W3_WL, 2, 0.5);
        double retreat = GE_RETREAT * k + GE_RETREAT_OFFSET;
        return cn - GE_C - retreat * GE_GRAD;
    }

    static final double GE_HINT_LO = 20, GE_HINT_HI = 40;   // 0118 大断崖内陆高（格，高出海面）；0122 30/55 → 20/40（0121 宏观重做后覆盖降到 2.9–3.6%，地球粗估 5–10%；德干高原 600–900 m）
    static final double GE_RETREAT = 320, GE_RETREAT_OFFSET = 10;   // 崖线后退距离 = 320·可蚀性 + 10（格；纠偏 (fbm-0.5) 后等效维持原崖线离岸距）
    static final double GE_W1_AMP = 0.040, GE_W1_WL = 600, GE_W2_AMP = 0.015, GE_W2_WL = 150, GE_W3_AMP = 0.008, GE_W3_WL = 50;

    /** 0118 内陆高（格）：64 格节点双线性插值。 */
    static double hinterlandAt(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double a = hinterland(i, j), b = hinterland(i + 1, j), c = hinterland(i, j + 1), d = hinterland(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    static double hinterland(int i, int j) {
        State st = state();
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        Double v = st.hint.get(key);
        if (v != null) return v;
        double[] n0 = node(i, j);
        double r = 0;
        double gate = sstep(GE_C - 0.25, GE_C - 0.16, n0[8]) * sstep(500.0, 750.0, n0[9]) * (1.0 - sstep(80.0, 105.0, n0[0]));
        if (gate > 0.0) {
            double gx = node(i + 1, j)[8] - node(i - 1, j)[8], gz = node(i, j + 1)[8] - node(i, j - 1)[8], gl = Math.sqrt(gx * gx + gz * gz);
            if (gl > 1e-6) {
                double x = (double) i * GEO, z = (double) j * GEO, m = -1e9;
                for (double d : new double[] {300, 600, 900}) m = Math.max(m, MacroTerrain.height(x + gx / gl * d, z + gz / gl * d));
                r = gate * Math.max(0, m - 63);
            }
        }
        if (st.hint.size() > 48_000) st.hint.clear();
        st.hint.put(key, r);
        return r;
    }

    static final double INS_GRID = 700;

    /** 岛山（乌鲁鲁/糖面包山型 bornhardt）：古老结晶岩基底在湿热/稀树气候下深风化、剥蚀后留下的陡壁圆顶孤丘——非沉积区、年均 ≥8 °C，克拉通上更多。 */
    static double inselbergs(long s, double x, double z) {
        long gx0 = (long) Math.floor(x / INS_GRID), gz0 = (long) Math.floor(z / INS_GRID);
        double sum = 0;
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                long h = hash(s ^ 0x1A5EL, gx, gz);
                double cx = (gx + 0.2 + 0.6 * u01(hash(h, 1, 0))) * INS_GRID, cz = (gz + 0.2 + 0.6 * u01(hash(h, 2, 0))) * INS_GRID;
                double r = 50 + 80 * u01(hash(h, 3, 0));
                double dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz > 6.25 * r * r) continue;
                double[] g = geo(cx, cz);
                // 0120 + 非山地 + 0129 改读共享结晶基底权重 g[12]（排除沉积/褶皱带/火山）：岛山是夷平面上的剥蚀残丘（结晶基底、湿热/稀树深风化、低起伏）
                double prob = g[12] * (0.12 + 0.5 * g[1]) * sstep(8, 16, g[5]) * (1 - sstep(20, 60, g[0]));
                if (u01(hash(h, 4, 0)) >= prob) continue;
                if (!dryFootprint(gx, gz, cx, cz, r)) continue;   // 占地内有河谷/溪/小湖就不放（岛山是剥蚀残留的硬岩，水不会在山体里）
                double hh = 25 + 40 * u01(hash(h, 5, 0));
                double ang = Math.PI * u01(hash(h, 6, 0)), ex = 0.7 + 0.6 * u01(hash(h, 7, 0));
                if (u01(hash(h, 8, 0)) < 0.35) {
                    // 0081d 岩丘群（卡塔丘塔型）：3–5 个穹丘挤在一起，丘间深沟
                    int nd = 3 + (int) (3 * u01(hash(h, 9, 0)));
                    double best = 0;
                    for (int d = 0; d < nd; d++) {
                        double da = 2 * Math.PI * u01(hash(h, 10, d)), dr = 0.55 * r * Math.sqrt(u01(hash(h, 11, d)));
                        double sr = r * (0.35 + 0.2 * u01(hash(h, 12, d))), sh = hh * (0.6 + 0.4 * u01(hash(h, 13, d)));
                        best = Math.max(best, bornhardt(hash(h, 14, d), x, z, cx + dr * Math.cos(da), cz + dr * Math.sin(da), sr, sh, da, 1));
                    }
                    sum += best;
                } else {
                    sum += bornhardt(h, x, z, cx, cz, r, hh, ang, ex);
                }
            }
        }
        return sum;
    }

    /**
     * 0081d 单个岛山（bornhardt）：原椭圆 √(1−q²) 圆顶在游戏里像一个光滑的蛋——改为：轮廓按角度不规则扰动（±15% + 三瓣），
     * 剖面陡壁圆顶 (1−q^2.4)^0.45，表面沿节理的沟槽（片状剥落/节理风化，λ~28 脊状沟）与粗糙起伏，坡脚一圈碎石裙。
     */
    static double bornhardt(long h, double x, double z, double cx, double cz, double r, double hh, double ang, double ex) {
        double dx = x - cx, dz = z - cz;
        if (dx * dx + dz * dz > 3.1 * r * r * Math.max(ex, 1 / ex) * Math.max(ex, 1 / ex)) return 0;
        double ca = Math.cos(ang), sa = Math.sin(ang);
        double u = (dx * ca + dz * sa) / (r * ex), v = (-dx * sa + dz * ca) * ex / r;
        double th = Math.atan2(v, u);
        double rr = 1 + 0.15 * perlin(h, Math.cos(th) * 1.6 + 7.3, Math.sin(th) * 1.6) * 1.6 + 0.08 * Math.cos(3 * th + 6.28 * u01(hash(h, 20, 0)));
        double q = Math.sqrt(u * u + v * v) / rr;
        if (q >= 1.3) return 0;
        if (q >= 1) return hh * 0.06 * (1.3 - q) / 0.3;   // 碎石裙
        double effR = Math.max(1.0, r * Math.min(ex, 1.0 / ex));
        double wRamp = Math.min(0.45, Math.max(0.18, 12.0 / effR));
        double rimFade = sstep(1.0, 1.0 - wRamp, q);
        double skirt = hh * 0.06;
        double base = skirt + hh * 0.94 * Math.pow(1 - Math.pow(q, 2.4), 0.45) * rimFade;
        // 节理沟槽：旋转坐标里沿一个方向的脊状噪声（1−|n|）⁴ 取细沟，越靠顶越深
        double ja = 3.14 * u01(hash(h, 21, 0)), jc = Math.cos(ja), js = Math.sin(ja);
        double gx = (dx * jc + dz * js) / 28, gz = (-dx * js + dz * jc) / 90;
        double groove = 1 - Math.min(1, Math.abs(perlin(h ^ 0x6A0L, gx, gz) * 1.6));
        groove = groove * groove * groove * groove;
        double rough = fbm(h ^ 0x6A1L, x, z, 14, 2, 0.5);
        double texFade = sstep(1.0, 0.92, q);
        return Math.max(skirt, base + texFade * (hh * 0.03 * rough - hh * 0.10 * groove * (1 - q * 0.5)));
    }

    /** 水体探针（由 MacroErosion 注入：地形层不反向依赖水系层）：(x,z) 半径 r 内有无河谷/溪/小湖。 */
    public interface WaterProbe {
        boolean wet(double x, double z, double r);
    }

    private static volatile WaterProbe probe = (x, z, r) -> false;
    private static final java.util.concurrent.atomic.AtomicLong PROBE_GEN = new java.util.concurrent.atomic.AtomicLong(1L);

    public static void setWaterProbe(WaterProbe p) {
        probe = p;
        PROBE_GEN.incrementAndGet();
    }

    static final double PINGO_CELL = 160.0;

    private static boolean dryPingoFootprint(long gx, long gz, double cx, double cz, double r) {
        State st = state();
        long k = com.wegener.util.HashKeys.of(gx, gz);
        Boolean v = st.pingoDry.get(k);
        if (v == null) {
            v = !probe.wet(cx, cz, r * 1.35 + 6.0);
            if (st.pingoDry.size() > 48_000) st.pingoDry.clear();
            st.pingoDry.put(k, v);
        }
        return v;
    }

    /** 静水冻胀丘采样：{q, delta, collapsed(0/1), radius}；不在永久冻土泥砂低地范围返回 {@code null}。 */
    private static double[] pingoSiteAt(long s, double x, double z, boolean checkWater) {
        long gx0 = (long) Math.floor(x / PINGO_CELL), gz0 = (long) Math.floor(z / PINGO_CELL);
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                long h = hash(s ^ 0x91A60L, gx, gz);
                double cx = (gx + 0.20 + 0.60 * u01(hash(h, 1, 0))) * PINGO_CELL;
                double cz = (gz + 0.20 + 0.60 * u01(hash(h, 2, 0))) * PINGO_CELL;
                double r = 14.0 + 10.0 * u01(hash(h, 3, 0));
                double dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz > 2.2 * r * r) continue;
                double[] g = geo(cx, cz);
                double hc = geoAt(cx, cz, 28);
                if (hc < 63.9 || hc > 122.0 || g[5] >= -3.5 || g[0] >= 22.0 || g[3] >= 0.42) continue;
                double env = sstep(-3.5, -7.5, g[5])
                           * (0.25 + 0.75 * Math.max(g[2], sstep(0.25, 0.55, g[13])))
                           * (1.0 - sstep(10.0, 22.0, g[0]))
                           * (1.0 - sstep(0.18, 0.42, g[3]))
                           * Math.max(sstep(64.5, 68.0, hc), com.wegener.erosion.WaterMask.inlandLowlandFade(cx, cz, hc))
                           * (1.0 - sstep(105.0, 122.0, hc));
                if (u01(hash(h, 4, 0)) >= 0.14 * env) continue;
                if (checkWater && !dryPingoFootprint(gx, gz, cx, cz, r)) continue;
                double ex = 0.82 + 0.36 * u01(hash(h, 6, 0));
                double ang = Math.PI * u01(hash(h, 7, 0));
                double p1 = 6.283 * u01(hash(h, 9, 0));
                double ca = Math.cos(ang), sa = Math.sin(ang);
                double u = (dx * ca + dz * sa) / (r * ex), v = (-dx * sa + dz * ca) * ex / r;
                double th = Math.atan2(v, u);
                double shape = 1.0 + 0.08 * Math.cos(2.0 * th + p1);
                double q = Math.sqrt(u * u + v * v) / shape;
                if (q >= 1.0) continue;
                double hp = (4.5 + 5.0 * u01(hash(h, 5, 0))) * Math.min(1.0, 0.55 + 0.55 * env);
                double dome = (1.0 - q * q) * (1.0 - q * q);
                boolean collapsed = hp >= 8.5 && u01(hash(h, 8, 0)) < 0.30;
                double collapse = collapsed ? 0.38 * hp * Math.exp(-(q * q) / 0.09) : 0.0;
                double delta = Math.max(0.0, hp * dome - collapse);
                return new double[]{q, delta, collapsed ? 1.0 : 0.0, r};
            }
        }
        return null;
    }

    static double pingoRelief(long s, double x, double z, double h1, double fc, double inlandW) {
        if (h1 <= 63.8 || h1 >= 125.0) return 0.0;
        double fade = Math.max(fc * sstep(64.2, 66.5, h1), inlandW * sstep(63.8, 64.8, h1));
        if (fade <= 0.0) return 0.0;
        double[] info = pingoSiteAt(s, x, z, true);
        if (info == null) return 0.0;
        return info[1] * fade * (1.0 - sstep(110.0, 125.0, h1));
    }

    /** 区块冻土冰核贴图查询：{q, delta, collapsed(0/1), radius}，不在冻胀丘内返回 {@code null}。 */
    public static double[] pingoCoreInfo(double x, double z) {
        return pingoSiteAt(MacroClimate.seed(), x, z, true);
    }

    /** 岛山站点占地是否无水（按站点缓存）。 */
    static boolean dryFootprint(long gx, long gz, double cx, double cz, double r) {
        State st = state();
        long k = com.wegener.util.HashKeys.of(gx, gz);
        Boolean v = st.dry.get(k);
        if (v == null) {
            v = !probe.wet(cx, cz, r * 1.3);
            if (st.dry.size() > 48_000) st.dry.clear();
            st.dry.put(k, v);
        }
        return v;
    }

    static long hash(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL;
        h ^= h >>> 31; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 32; h *= 0x9E3779B97F4A7C15L; h ^= h >>> 29;
        return h;
    }

    static double u01(long h) {
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    // ===== 地质网格（64 格节点：省份分量 + 节点气温/降水）=====

    /** 公开版 {@link #geo}（小气候用）。 */
    public static double[] geology(double x, double z) {
        return geo(x, z);
    }

    /**
     * 干旱低地沙海/戈壁砾漠分区权重 ∈ [0, 1]（&gt;0.5 沙海沙丘区，≤0.5 戈壁砾漠区）；非干旱低地返回 -1.0。
     */
    public static double aridErgFactor(double x, double z) {
        double[] g = geo(x, z);
        if (g[5] < 8.0 || g[6] >= 0.24 || g[0] >= 32.0) return -1.0;
        double v = aridErgFactorWithGeo(MacroClimate.seed(), x, z, g);
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double aridErgFactorWithGeo(long s, double x, double z, double[] g) {
        double h0 = geoAt(x, z, 28);
        double hAvg = 0.25 * (geoAt(x + 384.0, z, 28) + geoAt(x - 384.0, z, 28)
            + geoAt(x, z + 384.0, 28) + geoAt(x, z - 384.0, 28));
        double basinW = sstep(-12.0, 12.0, hAvg - h0);
        double[] wind = MacroClimate.windUpwindPublic(z);
        double hUp = geoAt(x + 384.0 * wind[0], z + 384.0 * wind[1], 28);
        double leeW = sstep(-10.0, 12.0, hUp - h0);
        double sed = Math.max(0.0, Math.min(1.0, g[2]));
        double crat = Math.max(0.0, Math.min(1.0, g[1]));
        double lowU = 1.0 - sstep(10.0, 36.0, g[10]);
        double lithW = 0.50 * sed + 0.30 * (1.0 - crat) + 0.20 * lowU;
        double patch = 0.5 + 0.5 * fbm(s ^ 0xD04E0L, x, z, 640.0, 2, 0.5);
        return 0.78 * (0.44 * lithW + 0.32 * basinW + 0.24 * leeW) + 0.22 * patch;
    }

    private static double aridSample(double px, double pz) {
        double tS = geoAt(px, pz, 5);
        if (tS < 8.0) return 0.0;
        double pS = geoAt(px, pz, 6);
        if (pS >= 0.24) return 0.0;
        double mS = geoAt(px, pz, 0);
        if (mS >= 42.0) return 0.0;
        return sstep(0.24, 0.12, pS) * sstep(8.0, 14.0, tS) * (1.0 - sstep(22.0, 42.0, mS));
    }

    private static double desertFetchFactor(double x, double z, double ux, double uz) {
        double near4 = 0.25 * (aridSample(x + 384.0, z) + aridSample(x - 384.0, z)
                             + aridSample(x, z + 384.0) + aridSample(x, z - 384.0));
        double far4 = 0.25 * (aridSample(x + 896.0, z) + aridSample(x - 896.0, z)
                            + aridSample(x, z + 896.0) + aridSample(x, z - 896.0));
        double up2 = 0.5 * (aridSample(x + 512.0 * ux, z + 512.0 * uz)
                          + aridSample(x + 1024.0 * ux, z + 1024.0 * uz));
        return Math.max(0.0, Math.min(1.0, 0.35 * near4 + 0.35 * far4 + 0.30 * up2));
    }

    /**
     * 撒哈拉式流畅大沙丘起伏（迎风缓弧 + 背风利落滑落面，λ100 长弧沙垄 + 交错沙列与规模风程复合包络；
     * 沿 512 格纬度带内固定风向旋转并跨带 C1 平滑混合，消除远坐标风向旋转相位剪切混叠）。
     */
    private static double orientedDuneWave(long s, double x, double z, double ux, double uz, double posMode, double fetch) {
        double along = x * ux + z * uz;
        double cross = -x * uz + z * ux;
        double aWarp = along + 34.0 * fbm(s ^ 0xD04E1L, x, z, 210.0, 2, 0.5)
                             + 8.0 * fbm(s ^ 0xD04E3L, x, z, 80.0, 2, 0.5);
        double phase = (aWarp / 126.0) * (2.0 * Math.PI);
        double wave = Math.sin(phase) + 0.28 * Math.sin(2.0 * phase) + 0.04 * Math.sin(3.0 * phase);
        double trainEnv = 0.45 + 0.55 * sstep(-0.55, 0.65, fbm(s ^ 0xD04E2L, along * 0.65, cross * 1.15, 220.0, 2, 0.5));
        double symAmp = 4.4 + 3.6 * fetch;
        double sym = symAmp * trainEnv * wave;
        if (posMode <= 0.0) return sym;
        double posWave = Math.max(0.0, 0.50 * (wave + 1.15));
        double posAmp = 6.5 + 11.5 * fetch;
        double megaSwell = 2.8 * fetch * (0.5 + 0.5 * fbm(s ^ 0xD04E4L, along * 0.5, cross * 0.85, 280.0, 2, 0.5));
        double pos = posAmp * trainEnv * posWave + megaSwell * trainEnv;
        return sym + (pos - sym) * posMode;
    }

    static double duneRelief(long s, double x, double z, double[] g, double h1, double badW, double tableW,
                             double fc, double inlandW) {
        double duneFade = Math.max(fc * sstep(65.5, 68.5, h1), inlandW * sstep(63.4, 64.5, h1));
        if (duneFade <= 0.0 || g[5] < 8.0 || g[6] >= 0.24 || g[0] >= 32.0 || badW >= 0.25 || tableW >= 1.0) {
            return 0.0;
        }
        double erg = aridErgFactorWithGeo(s, x, z, g);
        double ergW = sstep(0.42, 0.62, erg);
        if (ergW <= 0.0) return 0.0;
        double dryW = sstep(0.24, 0.10, g[6]) * sstep(8.0, 14.0, g[5]) * (1.0 - sstep(18.0, 32.0, g[0]));
        if (dryW <= 0.0) return 0.0;
        double maskFade = (1.0 - sstep(0.0, 0.25, badW)) * (1.0 - tableW);
        double posMode = 1.0 - sstep(68.0, 75.0, h1);
        final double DUNE_BAND = 512.0;
        double bz = z / DUNE_BAND - 0.5;
        int k0 = (int) Math.floor(bz);
        double tz = sstep(0.0, 1.0, bz - k0);
        double[] w0 = MacroClimate.windUpwindPublic((k0 + 0.5) * DUNE_BAND);
        double[] w1 = MacroClimate.windUpwindPublic((k0 + 1.5) * DUNE_BAND);
        double fetch0 = desertFetchFactor(x, z, w0[0], w0[1]);
        double val;
        if (Math.abs(w0[0] - w1[0]) < 1e-6 && Math.abs(w0[1] - w1[1]) < 1e-6) {
            val = orientedDuneWave(s, x, z, w0[0], w0[1], posMode, fetch0);
        } else {
            double v0 = orientedDuneWave(s, x, z, w0[0], w0[1], posMode, fetch0);
            double fetch1 = desertFetchFactor(x, z, w1[0], w1[1]);
            double v1 = orientedDuneWave(s, x, z, w1[0], w1[1], posMode, fetch1);
            val = v0 + (v1 - v0) * tz;
        }
        return duneFade * ergW * dryW * maskFade * val;
    }

    /** {山体包络, 克拉通, 沉积, 丘陵省, 盆岭, 年均气温, 降水, 裂谷深, 地壳值, 离板界距离（封顶 1e5）, 0125 U, K, 0129 BASEMENT, SOFT, ARID, 阶段1 碳酸盐 CARBONATE}，双线性插值。 */
    static double[] geo(double x, double z) {
        double[] r = new double[17];
        geoInto(x, z, r);
        return r;
    }

    private static void geoInto(double x, double z, double[] r) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = node(i, j);
            System.arraycopy(a, 0, r, 0, 16);
            r[16] = a[29];
            return;
        }
        if (tx == 0.0) {
            double[] a = node(i, j), c = node(i, j + 1);
            for (int k = 0; k < 16; k++) r[k] = a[k] + (c[k] - a[k]) * tz;
            r[16] = a[29] + (c[29] - a[29]) * tz;
            return;
        }
        if (tz == 0.0) {
            double[] a = node(i, j), b = node(i + 1, j);
            for (int k = 0; k < 16; k++) r[k] = a[k] + (b[k] - a[k]) * tx;
            r[16] = a[29] + (b[29] - a[29]) * tx;
            return;
        }
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        for (int k = 0; k < 16; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r[k] = h0 + (h1 - h0) * tz;
        }
        double tb0 = a[29] + (b[29] - a[29]) * tx, tb1 = c[29] + (d[29] - c[29]) * tx;
        r[16] = tb0 + (tb1 - tb0) * tz;
    }

    private static final java.util.concurrent.atomic.AtomicLong STATE_GEN = new java.util.concurrent.atomic.AtomicLong(1L);

    private static final class RawGeo {
        final double[] g;
        final double hNode;
        RawGeo(double[] g, double hNode) {
            this.g = g;
            this.hNode = hNode;
        }
    }

    private static final class State {
        final long worldEpoch, probeGen, cacheGen;
        final ConcurrentHashMap<Long, double[]> nodes = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, RawGeo> rawGeo = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> contr = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> hint = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> dry = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> pingoDry = new ConcurrentHashMap<>();
        State(long worldEpoch, long probeGen, long cacheGen) {
            this.worldEpoch = worldEpoch;
            this.probeGen = probeGen;
            this.cacheGen = cacheGen;
        }
    }
    private static volatile State STATE;

    /** 释放静态地形起伏/岩性缓存，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
    }

    private static State state() {
        long we = com.wegener.util.SeedEpoch.world();
        long pg = PROBE_GEN.get();
        State s = STATE;
        if (s == null || s.worldEpoch != we || s.probeGen != pg) {
            synchronized (Relief.class) {
                we = com.wegener.util.SeedEpoch.world();
                pg = PROBE_GEN.get();
                s = STATE;
                if (s == null || s.worldEpoch != we || s.probeGen != pg) {
                    s = new State(we, pg, STATE_GEN.incrementAndGet());
                    STATE = s;
                }
            }
        }
        return s;
    }

    /** 线程内直接映射小缓存（同一区块反复查同几个节点）。 */
    private static final class Memo {
        static final int GRAD_MASK = 1023;
        final long[] k = new long[4096];
        final double[][] v = new double[4096][];
        final long[] rk = new long[4096];
        final RawGeo[] rv = new RawGeo[4096];
        final double[] gTec = new double[17];
        final double[] gPond = new double[17];
        final double[] gParts = new double[17];
        final double[] gStaticParts = new double[17];
        final double[] gCliff = new double[17];
        final double[] gOcean = new double[4];
        final double[] tp = new double[2];
        final long[] gh = new long[1024];
        final double[] gc = new double[1024];
        final double[] gs = new double[1024];
        final boolean[] gv = new boolean[1024];
        final long[] fgk = new long[64];
        final boolean[] fgOk = new boolean[64];
        final double[] fgCx = new double[64], fgCz = new double[64], fgNx = new double[64], fgNz = new double[64], fgPhi = new double[64];
        long fgSeed = 0L;
        long epoch = 0L;
    }
    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    private static Memo memo(State st) {
        Memo m = MEMO.get();
        if (m.epoch != st.cacheGen) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.rv, null);
            java.util.Arrays.fill(m.fgOk, false);
            m.epoch = st.cacheGen;
        }
        return m;
    }

    private static RawGeo rawGeoNode(int i, int j) {
        State st = state();
        Memo m = memo(st);
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (i * 31 + j) & 4095;
        if (m.rv[slot] != null && m.rk[slot] == key) return m.rv[slot];
        RawGeo rg = st.rawGeo.get(key);
        if (rg == null) {
            double x = (double) i * GEO, z = (double) j * GEO;
            double[] g = MacroTerrain.geology(x, z);
            double hNode = MacroTerrain.height(x, z);
            RawGeo created = new RawGeo(g, hNode);
            if (st.rawGeo.size() > 48_000) st.rawGeo.clear();
            RawGeo prev = st.rawGeo.putIfAbsent(key, created);
            rg = prev != null ? prev : created;
        }
        m.rk[slot] = key;
        m.rv[slot] = rg;
        return rg;
    }

    /** 海洋构造与海域沉积字段 {@code {地壳crust, 洋脊权重ridgeW, 海沟/岛弧权重trenchW, 浅海碳酸盐潜势marineSed}}，双线性插值免分配。 */
    public static void oceanGeoInto(double x, double z, double[] out4) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] ga = rawGeoNode(i, j).g, gb = rawGeoNode(i + 1, j).g, gc = rawGeoNode(i, j + 1).g, gd = rawGeoNode(i + 1, j + 1).g;
        int ka = (int) Math.round(ga[8]), kb = (int) Math.round(gb[8]), kc = (int) Math.round(gc[8]), kd = (int) Math.round(gd[8]);
        out4[0] = bilerpNode(ga[6], gb[6], gc[6], gd[6], tx, tz);
        out4[1] = bilerpNode(
            ka == 2 ? sstep(480.0, 140.0, ga[7]) : 0.0,
            kb == 2 ? sstep(480.0, 140.0, gb[7]) : 0.0,
            kc == 2 ? sstep(480.0, 140.0, gc[7]) : 0.0,
            kd == 2 ? sstep(480.0, 140.0, gd[7]) : 0.0, tx, tz);
        out4[2] = bilerpNode(
            (ka == 1 || ka == 7) ? sstep(520.0, 180.0, ga[7]) : 0.0,
            (kb == 1 || kb == 7) ? sstep(520.0, 180.0, gb[7]) : 0.0,
            (kc == 1 || kc == 7) ? sstep(520.0, 180.0, gc[7]) : 0.0,
            (kd == 1 || kd == 7) ? sstep(520.0, 180.0, gd[7]) : 0.0, tx, tz);
        out4[3] = bilerpNode(ga[17], gb[17], gc[17], gd[17], tx, tz);
    }

    /** 海洋构造与海域沉积字段（分配新数组便捷版本）。 */
    public static double[] oceanGeo(double x, double z) {
        double[] out4 = new double[4];
        oceanGeoInto(x, z, out4);
        return out4;
    }

    /**
     * 海底中小尺度起伏层（阶段 2，纯函数）：
     * 按板块构造环境刻画深海丘陵/断裂纹理、洋中脊张裂断块脊、陆架沙脊浅滩与陆坡海底峡谷、俯冲海沟阶地；
     * 在浅水接近海面处平滑渐隐并在 -55.2 以上软钳，绝不刺穿海面或基岩底层。
     */
    public static double seafloorRelief(double x, double z, double h) {
        if (h >= 60.5) return 0.0;
        double depthFade = sstep(60.5, 52.0, h);
        double floorFade = sstep(-55.0, -45.0, h);
        if (depthFade <= 1e-4 || floorFade <= 1e-4) return 0.0;
        double[] og = MEMO.get().gOcean;
        oceanGeoInto(x, z, og);
        double crust = og[0], ridgeW = og[1], trenchW = og[2];
        double marineMask = 1.0 - sstep(0.56, 0.72, crust);
        if (marineMask <= 1e-4) return 0.0;

        long s = MacroClimate.seed();
        double abyssW = (1.0 - sstep(0.18, 0.42, crust)) * (1.0 - 0.55 * ridgeW);
        double abyss = abyssW > 0.01
            ? abyssW * (3.6 * fbm(s ^ 0x5EA11L, x, z, 112.0, 2, 0.5)
                + 2.4 * (softRidged(s ^ 0x5EA12L, x, z, 54.0, 0.28) - 0.56) * 2.2
                + 1.1 * fbm(s ^ 0x5EA13L, x, z, 28.0, 2, 0.5))
            : 0.0;
        double ridge = ridgeW > 0.01
            ? ridgeW * (6.2 * (softRidged(s ^ 0x5EA21L, x, z, 74.0, 0.25) - 0.54) * 2.0
                + 2.2 * fbm(s ^ 0x5EA22L, x, z, 34.0, 2, 0.5))
            : 0.0;
        double shelfW = sstep(0.22, 0.48, crust) * sstep(16.0, 34.0, h);
        double shelf = shelfW > 0.01
            ? shelfW * (2.8 * fbm(s ^ 0x5EA31L, x, z, 94.0, 2, 0.5)
                + 1.5 * fbm(s ^ 0x5EA32L, x, z, 38.0, 2, 0.5))
            : 0.0;
        double slopeW = sstep(0.12, 0.34, crust) * (1.0 - sstep(0.50, 0.68, crust))
            * sstep(-32.0, -14.0, h) * (1.0 - sstep(28.0, 44.0, h));
        double slopeCanyon = slopeW > 0.01
            ? slopeW * (4.6 * (softRidged(s ^ 0x5EA33L, x, z, 82.0, 0.28) - 0.56) * 2.0)
            : 0.0;
        double trench = trenchW > 0.01
            ? trenchW * (4.4 * (softRidged(s ^ 0x5EA41L, x, z, 68.0, 0.28) - 0.56) * 2.0
                + 1.4 * fbm(s ^ 0x5EA42L, x, z, 32.0, 2, 0.5))
            : 0.0;

        double delta = (abyss + ridge + shelf + slopeCanyon + trench) * marineMask * depthFade * floorFade;
        if (delta > 0.0) {
            double cap = Math.max(0.0, 60.2 - h);
            delta = cap > 0.0 ? cap * delta / Math.sqrt(cap * cap + delta * delta) : 0.0;
        } else if (delta < 0.0) {
            double room = Math.max(0.0, h - (-55.2));
            delta = room > 0.0 ? -room * (-delta) / Math.sqrt(room * room + delta * delta) : 0.0;
        }
        return delta;
    }

    /** 宏观高程近似（双线性插值 64 格节点底层数据）。 */
    public static double macroHeightApprox(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        return bilerpNode(rawGeoNode(i, j).hNode, rawGeoNode(i + 1, j).hNode,
            rawGeoNode(i, j + 1).hNode, rawGeoNode(i + 1, j + 1).hNode, tx, tz);
    }

    /** 火山喷发前深部古海相碳酸盐基盘权重（不受表层 1-wVolc 火山岩遮蔽），供地热钙华/硅华分异复用。 */
    static double buriedCarbonateSubstrateAt(double x, double z) {
        double marineSed = geoAt(x, z, 33);
        if (marineSed <= 1e-4) return 0.0;
        double t = geoAt(x, z, 5);
        double up = geoAt(x, z, 10);
        double tSea = t + 0.055 * up;
        double carbFactor = Math.max(0.25 + 0.75 * sstep(-2.0, 16.0, tSea), 0.78 * sstep(20.0, 75.0, up));
        return Math.max(0.0, Math.min(1.0, marineSed)) * carbFactor;
    }

    /** 同包 {@link Geology} 复用 64 格节点底层数据（含 fromGeology 与 hNode），免重复求值 MacroTerrain.geology。 */
    static double[] geologyNodeBase(int i, int j) {
        return node(i, j);
    }

    /** 64 格缓存地质-地貌联合节点（供 FastScape 免重复采样 MacroTerrain.geology 直接复用）。 */
    public static double[] fastScapeNode(int i, int j) {
        return node(i, j);
    }

    /** 双线性采样山地/高原/盆岭/褶皱包络 {mtn, br, plateau, foldEnv}，供水文域扭曲阻尼与谷底寻优复用。 */
    public static void ruggednessInto(double x, double z, double[] out4) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = rawGeoNode(i, j).g;
            out4[0] = a[0]; out4[1] = a[5]; out4[2] = a[4]; out4[3] = a.length > 19 ? a[19] : Math.abs(a[10]);
            return;
        }
        double[] a = rawGeoNode(i, j).g, b = rawGeoNode(i + 1, j).g, c = rawGeoNode(i, j + 1).g, d = rawGeoNode(i + 1, j + 1).g;
        out4[0] = bilerpNode(a[0], b[0], c[0], d[0], tx, tz);
        out4[1] = bilerpNode(a[5], b[5], c[5], d[5], tx, tz);
        out4[2] = bilerpNode(a[4], b[4], c[4], d[4], tx, tz);
        out4[3] = bilerpNode(
            a.length > 19 ? a[19] : Math.abs(a[10]),
            b.length > 19 ? b[19] : Math.abs(b[10]),
            c.length > 19 ? c[19] : Math.abs(c[10]),
            d.length > 19 ? d[19] : Math.abs(d[10]), tx, tz);
    }

    /** 双线性采样共享 64 格节点的高程与褶皱起伏 {height, fold}，供水文谷底寻优免重复求值 MacroTerrain.eval()。 */
    public static void heightAndFoldInto(double x, double z, double[] out2) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            RawGeo a = rawGeoNode(i, j);
            out2[0] = a.hNode; out2[1] = a.g[10];
            return;
        }
        RawGeo a = rawGeoNode(i, j), b = rawGeoNode(i + 1, j), c = rawGeoNode(i, j + 1), d = rawGeoNode(i + 1, j + 1);
        out2[0] = bilerpNode(a.hNode, b.hNode, c.hNode, d.hNode, tx, tz);
        out2[1] = bilerpNode(a.g[10], b.g[10], c.g[10], d.g[10], tx, tz);
    }

    private static double bilerpNode(double a, double b, double c, double d, double tx, double tz) {
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    /** 读取共享 64 格节点沉积层理平缓起伏偏移。 */
    public static double bedWarpAt(double x, double z) {
        return geoAt(x, z, 30);
    }

    private static double geoAt(double x, double z, int idx) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double a = node(i, j)[idx], b = node(i + 1, j)[idx], c = node(i, j + 1)[idx], d = node(i + 1, j + 1)[idx];
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static void geoCrustAndK(double x, double z, double[] out2) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        double c0 = a[8] + (b[8] - a[8]) * tx, c1 = c[8] + (d[8] - c[8]) * tx;
        out2[0] = c0 + (c1 - c0) * tz;
        double k0 = a[11] + (b[11] - a[11]) * tx, k1 = c[11] + (d[11] - c[11]) * tx;
        out2[1] = k0 + (k1 - k0) * tz;
    }

    static double[] node(int i, int j) {
        State st = state();
        long s = MacroClimate.seed();
        Memo m = memo(st);
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (i * 31 + j) & 4095;
        if (m.v[slot] != null && m.k[slot] == key) return m.v[slot];
        double[] v = st.nodes.get(key);
        if (v == null) {
            double x = (double) i * GEO, z = (double) j * GEO;
            RawGeo rg = rawGeoNode(i, j);
            double[] g = rg.g;
            double hNode = rg.hNode;
            double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[5];
            MacroClimate.tempAndPrecip(x, z, hNode, m.tp);
            double t = m.tp[0], p = m.tp[1];
            double[] q = Geology.fromGeology(g, p, t);   // 0125 U、K + 0129 BASEMENT、SOFT、ARID
            double tablePreW = 0.0;
            if (hNode > 78.0 && q[Geology.U] > 10.0 && mtn < 65.0 && t > 4.0) {
                double wArid = q[Geology.SED] * sstep(0.75, 0.95, q[Geology.ARID])
                    * sstep(6.0, 13.0, t) * sstep(78.0, 98.0, hNode) * sstep(10.0, 24.0, q[Geology.U]);
                double capLith = Math.max(q[Geology.SED], Math.max(q[Geology.CARBONATE],
                    0.55 * crat * (1.0 - 0.60 * q[Geology.BASEMENT])));
                double wHumid = sstep(0.42, 0.76, crat) * sstep(0.30, 0.68, capLith)
                    * (1.0 - sstep(0.55, 0.80, q[Geology.ARID])) * sstep(5.0, 13.0, t)
                    * sstep(106.0, 134.0, hNode) * sstep(22.0, 44.0, q[Geology.U]);
                tablePreW = Math.max(wArid, wHumid)
                          * (1.0 - sstep(25.0, 65.0, mtn))
                          * (1.0 - sstep(0.18, 0.55, q[Geology.FOLDBELT]));
            }
            double foldDipW = q[Geology.FOLDBELT] * (1.0 - 0.5 * q[Geology.VOLC]);
            double dipWave = foldDipW > 1e-4 ? 22.0 * fbm(s ^ 0x57A7D1L, x, z, 640.0, 2, 0.5) : 0.0;
            double domeArch = Math.min(48.0, 0.35 * Math.max(0.0, g[12]) + 0.12 * Math.max(0.0, mtn));
            double bedWarp = 6.0 * fbm(s ^ 0x57A7A1L, x, z, 420.0, 2, 0.5)
                           + 2.0 * fbm(s ^ 0x57A7A2L, x, z, 210.0, 1, 0.5)
                           + foldDipW * dipWave
                           - domeArch;
            int bKind = (int) Math.round(g[8]);
            double ridgeW = (bKind == 2) ? sstep(480.0, 140.0, g[7]) : 0.0;
            double trenchW = (bKind == 1 || bKind == 7) ? sstep(520.0, 180.0, g[7]) : 0.0;
            v = new double[] {mtn, crat, sed, hill, br, t, p, g[14], g[6], Math.min(1e5, g[7]),
                q[Geology.U], q[Geology.K], q[Geology.BASEMENT], q[Geology.SOFT], q[Geology.ARID], q[Geology.CARBONATE],
                q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], q[8], q[9], q[10], q[11], hNode, tablePreW, bedWarp,
                ridgeW, trenchW, g[17],
                g[4], Math.min(1e5, g[7]), g[9], g[10], g.length > 16 ? g[16] : 0.0, g.length > 18 ? g[18] : 0.0, g.length > 19 ? g[19] : Math.abs(g[10]), q[Geology.VOLC]};
            if (st.nodes.size() > 48_000) st.nodes.clear();
            st.nodes.put(key, v);
        }
        m.k[slot] = key;
        m.v[slot] = v;
        return v;
    }

    // ===== 噪声 =====

    static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** 0096 供别的包用（小溪域扭曲）。 */
    public static double fbmPublic(long seed, double x, double z, double wl, int oct, double persist) {
        return fbm(seed, x, z, wl, oct, persist);
    }

    /** 分形梯度噪声 ∈ 约 [−1,1]。 */
    static double fbm(long seed, double x, double z, double wl, int oct, double persist) {
        Memo m = MEMO.get();
        double sum = 0, amp = 1, norm = 0;
        for (int o = 0; o < oct; o++) {
            sum += amp * perlin(m, seed + o * 0x9E37L, x / wl, z / wl);
            norm += amp;
            amp *= persist;
            wl *= 0.5;
        }
        return sum / norm * 3.5;   // 实测：归一化后标准差 0.226（三倍频）/ 0.257（两倍频）→ ×3.5 后约 0.5，峰值约 ±1.7
    }

    /** 脊状噪声 ∈ [0,1]：1 − |n|，两倍频。 */
    static double ridged(long seed, double x, double z, double wl) {
        Memo m = MEMO.get();
        double a = 1 - Math.abs(perlin(m, seed, x / wl, z / wl) * 1.6);
        double b = 1 - Math.abs(perlin(m, seed + 0x51L, x / (wl * 0.5), z / (wl * 0.5)) * 1.6);
        a = Math.max(0, a);
        b = Math.max(0, b);
        return (a * a * 0.7 + b * b * 0.3);
    }

    /** C2 软尖脊 ∈ [0, 1]：脊顶按 eps 保留 3–5 格宽棱角（杜绝 1 格折痕），平方形成凹形刃脊剖面。 */
    private static double softRidged(long seed, double x, double z, double wl, double eps) {
        Memo m = MEMO.get();
        double v1 = perlin(m, seed, x / wl, z / wl) * 1.55;
        double a = Math.max(0.0, Math.min(1.0, 1.0 - Math.sqrt(v1 * v1 + eps * eps) + eps));
        double v2 = perlin(m, seed + 0x51L, x / (wl * 0.5), z / (wl * 0.5)) * 1.55;
        double b = Math.max(0.0, Math.min(1.0, 1.0 - Math.sqrt(v2 * v2 + eps * eps) + eps));
        return a * a * 0.90 + b * b * 0.10;
    }

    static double perlin(long seed, double x, double z) {
        return perlin(MEMO.get(), seed, x, z);
    }

    private static double perlin(Memo m, long seed, double x, double z) {
        long ix = (long) Math.floor(x), iz = (long) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double u = fx * fx * fx * (fx * (fx * 6 - 15) + 10), v = fz * fz * fz * (fz * (fz * 6 - 15) + 10);
        double n00 = grad(m, seed, ix, iz, fx, fz), n10 = grad(m, seed, ix + 1, iz, fx - 1, fz);
        double n01 = grad(m, seed, ix, iz + 1, fx, fz - 1), n11 = grad(m, seed, ix + 1, iz + 1, fx - 1, fz - 1);
        double a = n00 + (n10 - n00) * u, b = n01 + (n11 - n01) * u;
        return a + (b - a) * v;
    }

    private static double grad(Memo m, long seed, long ix, long iz, double dx, double dz) {
        long h = seed * 0x9E3779B97F4A7C15L + ix * 0xBF58476D1CE4E5B9L + iz * 0x94D049BB133111EBL;
        h ^= h >>> 31; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 32;
        int slot = (int) h & Memo.GRAD_MASK;
        if (m.gv[slot] && m.gh[slot] == h) {
            return m.gc[slot] * dx + m.gs[slot] * dz;
        }
        double ang = (h >>> 11) * (1.0 / (1L << 53)) * Math.PI * 2;
        double c = Math.cos(ang), s = Math.sin(ang);
        m.gh[slot] = h;
        m.gc[slot] = c;
        m.gs[slot] = s;
        m.gv[slot] = true;
        return c * dx + s * dz;
    }
}
