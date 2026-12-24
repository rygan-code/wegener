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
    static final double KARST_PATCH_WL = 720, KARST_TOWER_WL = 92, KARST_TOWER_H = 32.0;
    static final double KARST_DOLINE_WL = 84, KARST_DOLINE_D = 15.0;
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

    /** 气候/生物群系专用的中宏观零均值基岩相对起伏（剔除崖体重算与高频微丘，快速供 microclimate 求相对高低）。 */
    public static double climateMesoAt(double x, double z, double h1, boolean noHydro) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        Memo rm = memo(state());
        double[] g = noHydro ? rm.gStaticParts : rm.gParts;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4];
        long s = MacroClimate.seed();
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double f150 = fbm(s ^ 0x5E11L, x, z, MESO_WL, MESO_OCT, MESO_PERSIST);
        double mh = Math.min(1, hill);
        double mesoN = mh > 0 ? f150 + (fbm(s ^ 0x5E19L, x, z, MESO_HILL_WL, MESO_OCT, MESO_PERSIST) - f150) * mh : f150;
        double meso = (aBase + aHill) * (1 - ARID_RELIEF_DAMP * arid) * mesoN;
        double knob = aKnob > 0 ? aKnob * (ridged(s ^ 0x5E12L, x, z, KNOB_WL) - 0.555) * 2.5 : 0;
        double crag = aMtn > 0 ? aMtn * (ridged(s ^ 0x5E13L, x, z, MTN_CRAG_WL) - 0.555) * 2.5 : 0;
        return fc * (meso + knob + crag);
    }

    private static double brWeight(double br) {
        return Math.min(1.0, Math.max(0.0, br / 65.0));
    }

    private static double evalNoHydro(double x, double z, double h1, boolean withDrain, double[] out3) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        double inlandW = (fc >= 1.0 || h1 <= 64.5) ? 0.0
            : sstep(0.28, 0.55, MacroClimate.continentality(x, z));
        double undulEnv = Math.max(fc, inlandW * sstep(64.5, 68.0, h1));
        if (undulEnv <= 0) {
            if (out3 != null) { out3[0] = 0.0; out3[1] = 0.0; out3[2] = 0.0; }
            return 0.0;
        }
        double[] g = memo(state()).gStaticParts;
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
        double p0 = undulEnv * (meso + knob + crag + micro + undul);
        if (out3 != null) {
            out3[0] = p0;
            out3[1] = 0.0;
            out3[2] = 0.0;
        }
        return p0;
    }

    /** {@code Ponds.siteLevel} 专用零开销拒止筛查：评估地形起伏崎岖度，超 {@code drainMax} 或预估波动超 {@code liftMax} 时拒止。 */
    public static double pondMountainDrainOrReject(double x, double z, double h1, double drainMax, double liftMax) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        double[] g = memo(state()).gPond;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4], t = g[5], p = g[6];
        long s = MacroClimate.seed();
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double inc = DRAIN_UK * Math.max(0, g[10] - DRAIN_U0) * (DRAIN_KB + g[11]);
        double fcDrain = fc * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - ARID_RELIEF_DAMP * arid) + inc);
        if (fcDrain > drainMax) return -1.0;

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
        double p0 = fc * (meso + knob + crag + micro + undul);
        return Math.max(0.0, 0.6 * p0) + fcDrain > liftMax ? -1.0 : fcDrain;
    }

    /** 计算含海岸渐隐的地质省份崎岖度指标，供 {@code Ponds.buildPond} 计算盆深阻尼复用。 */
    public static double staticDrain(double x, double z, double h1) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        double[] g = memo(state()).gPond;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4];
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double inc = DRAIN_UK * Math.max(0, g[10] - DRAIN_U0) * (DRAIN_KB + g[11]);
        return fc * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - ARID_RELIEF_DAMP * arid) + inc);
    }

    private static void partsInto(double x, double z, double h1, boolean probeInselbergs, double[] out) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);   // 海岸低地渐隐（0115 近水掩膜）
        double inlandW = (fc >= 1.0 || h1 <= 62.90) ? 0.0 : com.wegener.erosion.WaterMask.inlandLowlandFade(x, z, h1);
        double undulEnv = Math.max(fc, inlandW * sstep(64.5, 68.0, h1));
        if (undulEnv <= 0 && inlandW <= 0) {
            out[0] = 0; out[1] = 0; out[2] = 0;
            if (out.length >= 4) out[3] = 0;
            return;
        }
        Memo rm = memo(state());
        double[] g = probeInselbergs ? rm.gParts : rm.gStaticParts;
        geoInto(x, z, g);
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4], t = g[5], p = g[6];
        long s = MacroClimate.seed();
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[14];
        double glac = sstep(-2, -9, t) * sstep(0.12, 0.30, p);
        double flat = 1.0 - 0.70 * sstep(0.12, 0.55, g[16]);   // 平顶桌山/台地顶面保持平整，基岩微起伏压低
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
        // 非崖堆积/冻胀地貌进 out[3]；仅在暖干低地惰性评估恶地/桌山掩膜以抑制沙海内的岩崖沙丘重叠
        double dunes = (t >= 8.0 && p < 0.24 && mtn < 32.0) ? duneReliefLazy(s, x, z, g, h1, fc, inlandW) : 0.0;
        double pingos = (probeInselbergs && t < 1.0) ? pingoRelief(s, x, z, h1, fc, inlandW) : 0.0;
        out[0] = undulEnv * (meso + knob + crag + micro + undul);
        out[2] = 0.0;
        double nonCliff = dunes + pingos;
        if (out.length >= 4) {
            out[1] = 0.0;
            out[3] = nonCliff;
        } else {
            out[1] = nonCliff;
        }
    }

    /**
     * 阶段 1 喀斯特微地貌：温暖湿润的碳酸盐台地/高地（有足够侵蚀水头 h1 > 74）叠加灰岩峰林与溶蚀洼地；
     * 下切受 KARST_FLOOR_MIN (= 66) 与外围 WaterMask 防悬空约束，绝不刺穿海平面或湖底。
     */
    /** 阶段 1 喀斯特基础权重：温暖湿润的碳酸盐台地/低山（排除高造山带）；单级最小融合（零连乘塌缩、零二次 smoothstep 边界陡阶）。 */
    private static double karstBaseWeight(double[] g, double h1) {
        if (h1 <= 62.0 || g[15] <= KARST_CARB_LO || g[6] <= KARST_P_LO || g[5] <= KARST_T_LO || g[0] >= KARST_MTN_HI) return 0.0;
        return Math.min(
            Math.min(sstep(KARST_CARB_LO, KARST_CARB_HI, g[15]), sstep(KARST_P_LO, KARST_P_HI, g[6])),
            Math.min(sstep(KARST_T_LO, KARST_T_HI, g[5]), 1.0 - sstep(KARST_MTN_LO, KARST_MTN_HI, g[0])));
    }

    private static final double KARST_FRAME_CELL = 512.0;

    private static KarstFrame karstFrame(State st, Memo m, long s, int ix, int iz) {
        if (m.kfSeed != s) {
            java.util.Arrays.fill(m.kfOk, false);
            m.kfSeed = s;
        }
        long key = ((long) ix << 32) ^ (iz & 0xFFFFFFFFL);
        int slot = (ix * 31 + iz) & 63;
        if (m.kfOk[slot] && m.kfk[slot] == key) return m.kfV[slot];
        KarstFrame kf = st.karstFrames.get(key);
        if (kf == null || kf.seed != s) {
            double ox = ix * KARST_FRAME_CELL, oz = iz * KARST_FRAME_CELL;
            double gx = MacroTerrain.plateBoundaryDist(ox + 192.0, oz) - MacroTerrain.plateBoundaryDist(ox - 192.0, oz);
            double gz = MacroTerrain.plateBoundaryDist(ox, oz + 192.0) - MacroTerrain.plateBoundaryDist(ox, oz - 192.0);
            double ang = Math.hypot(gx, gz) > 8.0
                ? Math.atan2(gz, gx)
                : Math.PI * 2.0 * u01(hash(s ^ 0xCA470L, ix, iz));
            ang += (u01(hash(s ^ 0xCA471L, ix, iz)) - 0.5) * 0.24;
            double n1x = Math.cos(ang), n1z = Math.sin(ang);
            if (n1x < 0.0 || (n1x == 0.0 && n1z < 0.0)) { n1x = -n1x; n1z = -n1z; }
            double conjOff = (Math.PI / 3.0) + (u01(hash(s ^ 0xCA472L, ix, iz)) - 0.5) * 0.20;
            double ang2 = Math.atan2(n1z, n1x) + conjOff;
            double n2x = Math.cos(ang2), n2z = Math.sin(ang2);
            double ph1x = 19.3 * u01(hash(s ^ 0xCA473L, ix, iz));
            double ph1z = 19.3 * u01(hash(s ^ 0xCA474L, ix, iz));
            double ph2x = 19.3 * u01(hash(s ^ 0xCA475L, ix, iz));
            double ph2z = 19.3 * u01(hash(s ^ 0xCA476L, ix, iz));
            kf = new KarstFrame(s, ox, oz, n1x, n1z, n2x, n2z, ph1x, ph1z, ph2x, ph2z);
            if (st.karstFrames.size() > 32_000) st.karstFrames.clear();
            KarstFrame prev = st.karstFrames.putIfAbsent(key, kf);
            if (prev != null && prev.seed == s) kf = prev;
        }
        m.kfk[slot] = key;
        m.kfV[slot] = kf;
        m.kfOk[slot] = true;
        return kf;
    }

    /**
     * 第一性原理板块应力共轭节理溶蚀网络（主节理垂直/平行板块应力梯度 + ~60° 共轭剪节理 + 多尺度构造扭曲，零正交网格周期性）：
     * 向 {@code out3} 写入 {@code {d1(距主节理距离), d2(距共轭节理距离), solBias(区域灰岩纯度/溶蚀偏置)}}。
     */
    private static void karstConjugateFracturesInto(long s, double x, double z, double[] out3) {
        State st = state();
        Memo m = memo(st);
        double wx = x + 24.0 * fbm(s ^ 0xCA453L, x, z, 190.0, 2, 0.5)
                      + 8.0 * fbm(s ^ 0xCA455L, x, z, 68.0, 2, 0.5);
        double wz = z + 24.0 * fbm(s ^ 0xCA454L, x, z, 190.0, 2, 0.5)
                      + 8.0 * fbm(s ^ 0xCA456L, x, z, 68.0, 2, 0.5);
        double fx = wx / KARST_FRAME_CELL, fz = wz / KARST_FRAME_CELL;
        int ix0 = (int) Math.floor(fx), iz0 = (int) Math.floor(fz);
        double ux = sstep(0.0, 1.0, fx - ix0), uz = sstep(0.0, 1.0, fz - iz0);
        double w00 = (1.0 - ux) * (1.0 - uz), w10 = ux * (1.0 - uz);
        double w01 = (1.0 - ux) * uz, w11 = ux * uz;
        double invNorm = 1.0 / Math.sqrt(w00 * w00 + w10 * w10 + w01 * w01 + w11 * w11);

        double p1 = 0.0, p2 = 0.0;
        for (int cj = 0; cj <= 1; cj++) {
            for (int ci = 0; ci <= 1; ci++) {
                double w = (cj == 0 ? (ci == 0 ? w00 : w10) : (ci == 0 ? w01 : w11));
                if (w <= 1e-9) continue;
                KarstFrame kf = karstFrame(st, m, s, ix0 + ci, iz0 + cj);
                double dx = wx - kf.ox, dz = wz - kf.oz;
                double u1 = dx * kf.n1x + dz * kf.n1z;
                double v1 = -dx * kf.n1z + dz * kf.n1x;
                double u2 = dx * kf.n2x + dz * kf.n2z;
                double v2 = -dx * kf.n2z + dz * kf.n2x;
                p1 += w * perlin(m, s ^ 0xCA481L, u1 / 86.0 + kf.ph1x, v1 / 225.0 + kf.ph1z);
                p2 += w * perlin(m, s ^ 0xCA482L, u2 / 92.0 + kf.ph2x, v2 / 240.0 + kf.ph2z);
            }
        }
        p1 *= 2.60 * invNorm;
        p2 *= 2.60 * invNorm;
        out3[0] = Math.sqrt(p1 * p1 + 0.0036) - 0.06;
        out3[1] = Math.sqrt(p2 * p2 + 0.0036) - 0.06;
        out3[2] = fbm(s ^ 0xCA461L, wx, wz, 220.0, 2, 0.5);
    }

    /**
     * 第一性原理统一帽岩完整度场 ∈ [0, 1]（0 = 共轭剪节理破碎走廊/易下切退缩，1 = 未破碎完整多边形帽岩或古洪泛玄武岩 LIP 硬盖）：
     * 复用 512 格缓存的板块应力主轴框架 {@link #karstFrame}（~60° 共轭节理 + 轻度域扭曲，~60–110 格多边形块体尺度，零正交网格感），
     * 并叠加古玄武岩/LIP 盖层硬度加成（Karoo / Deccan 玄武岩方山）。
     */
    public static double caprockIntegrity(long seed, double x, double z, double volc) {
        State st = state();
        Memo m = memo(st);
        double wx = x + 15.0 * perlin(m, seed ^ 0xCA9F11L, x / 165.0, z / 165.0)
                      + 4.5 * perlin(m, seed ^ 0xCA9F12L, x / 54.0, z / 54.0);
        double wz = z + 15.0 * perlin(m, seed ^ 0xCA9F13L, x / 165.0, z / 165.0)
                      + 4.5 * perlin(m, seed ^ 0xCA9F14L, x / 54.0, z / 54.0);
        double fx = wx / KARST_FRAME_CELL, fz = wz / KARST_FRAME_CELL;
        int ix0 = (int) Math.floor(fx), iz0 = (int) Math.floor(fz);
        double ux = sstep(0.0, 1.0, fx - ix0), uz = sstep(0.0, 1.0, fz - iz0);
        double w00 = (1.0 - ux) * (1.0 - uz), w10 = ux * (1.0 - uz);
        double w01 = (1.0 - ux) * uz, w11 = ux * uz;
        double invNorm = 1.0 / Math.sqrt(w00 * w00 + w10 * w10 + w01 * w01 + w11 * w11);

        double p1 = 0.0, p2 = 0.0;
        for (int cj = 0; cj <= 1; cj++) {
            for (int ci = 0; ci <= 1; ci++) {
                double w = (cj == 0 ? (ci == 0 ? w00 : w10) : (ci == 0 ? w01 : w11));
                if (w <= 1e-9) continue;
                KarstFrame kf = karstFrame(st, m, seed, ix0 + ci, iz0 + cj);
                double dx = wx - kf.ox, dz = wz - kf.oz;
                double u1 = dx * kf.n1x + dz * kf.n1z;
                double v1 = -dx * kf.n1z + dz * kf.n1x;
                double u2 = dx * kf.n2x + dz * kf.n2z;
                double v2 = -dx * kf.n2z + dz * kf.n2x;
                p1 += w * perlin(m, seed ^ 0xCA9F81L, u1 / 74.0 + kf.ph1x, v1 / 195.0 + kf.ph1z);
                p2 += w * perlin(m, seed ^ 0xCA9F82L, u2 / 84.0 + kf.ph2x, v2 / 215.0 + kf.ph2z);
            }
        }
        p1 *= 2.65 * invNorm;
        p2 *= 2.65 * invNorm;
        double d1 = Math.sqrt(p1 * p1 + 0.0036) - 0.06;
        double d2 = Math.sqrt(p2 * p2 + 0.0036) - 0.06;
        double dJoint = Math.max(0.0, 0.5 * (d1 + d2 - Math.sqrt((d1 - d2) * (d1 - d2) + 0.0064)));
        double blockVar = perlin(m, seed ^ 0xCA9F15L, wx / 260.0, wz / 260.0);
        double jointIntact = sstep(0.05, 0.42, dJoint + 0.08 * blockVar);
        double basaltBoost = volc > 0.10 ? (0.30 * sstep(0.10, 0.50, volc) * sstep(0.03, 0.20, dJoint)) : 0.0;
        double v = jointIntact * (1.0 - 0.14 * sstep(0.25, -0.35, blockVar)) + basaltBoost;
        return v <= 0.0 ? 0.0 : (v >= 1.0 ? 1.0 : v);
    }

    /** 化学溶蚀成熟度 M ∈ [0, 1]：由碳酸盐纯度 × 暖湿碳酸酸通量 × 相对基准面水头与临基位势连续驱动。 */
    private static double karstMaturity(long s, double x, double z, double[] g, double h1, double baseFloor, double coastW) {
        double carbW = sstep(KARST_CARB_LO, KARST_CARB_HI, g[15]);
        double acidFlux = sstep(KARST_P_LO, 0.72, g[6]) * sstep(KARST_T_LO, 21.0, g[5]);
        double head = Math.max(0.0, h1 - baseFloor);
        double headReady = sstep(2.0, 14.0, head);
        double baseProx = 0.34 + 0.66 * Math.max(coastW, 1.0 - sstep(84.0, 118.0, h1));
        double ageStage = 0.25 + 0.75 * sstep(-0.55, 0.55, fbm(s ^ 0xCA450L, x, z, KARST_PATCH_WL, 2, 0.5));
        double m = carbW * (0.24 + 0.76 * acidFlux) * headReady * baseProx * ageStage * 1.42;
        return m <= 0.0 ? 0.0 : (m >= 1.0 ? 1.0 : m);
    }

    /**
     * 喀斯特三阶段连续溶蚀残峰保留率 ∈ [0, 1]（0 = 溶蚀谷地/溶盆/溶蚀平原，1 = 未溶蚀灰岩台面或残峰顶）：
     * 低 M → 溶沟(grike)与节理交汇漏斗落水洞高原；中 M → 峰丛洼地(fengcong/cockpit)；高 M → 孤立陡峭峰林(fenglin/下龙湾)。
     */
    private static double karstKeepFrac(double d1, double d2, double solBias, double m) {
        if (m <= 1e-4) return 1.0;
        double dBlock = Math.max(0.0, 0.5 * (d1 + d2 - Math.sqrt((d1 - d2) * (d1 - d2) + 0.0064)));
        double dInter = Math.hypot(d1, d2);
        double poljeShift = sstep(0.45, 0.92, m) * (-0.16 * solBias);
        double floorCut = 0.02 + 0.34 * m + poljeShift;
        double rimWidth = 0.22 + 0.16 * (1.0 - 0.40 * m);
        double blockRaw = sstep(floorCut, floorCut + rimWidth, dBlock);
        double saddleBoost = sstep(0.20, 0.52, m) * (1.0 - sstep(0.62, 0.92, m))
            * 0.32 * sstep(0.20, 0.55, Math.max(d1, d2));
        double towerShape = blockRaw > 0.0 ? blockRaw * Math.pow(blockRaw, 0.28) : 0.0;
        double peakVar = 1.0 - sstep(0.45, 0.90, m) * 0.22 * sstep(0.50, -0.50, solBias);
        double corridorKeep = Math.min(1.0, Math.max(towerShape * peakVar, saddleBoost));
        double corridorDepthFrac = sstep(0.02, 0.78, m);
        double keepAfterCorridor = 1.0 - corridorDepthFrac * (1.0 - corridorKeep);
        double dolineRadius = 0.24 + 0.20 * sstep(0.15, 0.60, m);
        double dolineCut = sstep(dolineRadius, 0.02, dInter);
        double dolineAmp = (0.36 + 0.30 * sstep(0.10, 0.55, m)) * (1.0 - 0.65 * sstep(0.65, 0.95, m));
        double keep = keepAfterCorridor * (1.0 - dolineAmp * dolineCut * sstep(0.02, 0.22, m));
        return keep < 0.0 ? 0.0 : (keep > 1.0 ? 1.0 : keep);
    }

    /** 海岸带碳酸盐陆块对开阔海洋的临海权重 ∈ [0, 1]（0 = 内陆，1 = 近岸海侵淹没带），C1 平滑、仅查宏观地形 O(1) 无环。 */
    private static double coastalKarstSeaProx(double x, double z) {
        double nearHits = 0.0, farHits = 0.0;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25), ca = Math.cos(a), sa = Math.sin(a);
            nearHits += sstep(64.5, 58.0, MacroTerrain.heightMacro(x + 64.0 * ca, z + 64.0 * sa));
            farHits += sstep(64.5, 58.0, MacroTerrain.heightMacro(x + 144.0 * ca, z + 144.0 * sa));
        }
        double wNear = sstep(0.5, 2.8, nearHits);
        double wFar = 0.65 * sstep(1.0, 3.8, farHits);
        return Math.max(wNear, wFar);
    }

    /** 已废除海底正向加高伪峰林（始终返回 0）；真实海岸沉溺峰林改由 {@link #coastalDrownedKarstDelta} 以纯负向溶蚀实现。 */
    public static double drownedKarstAt(double x, double z, double h1) {
        return 0.0;
    }

    /**
     * 海岸沉溺喀斯特纯负向溶蚀增量（<= 0，桂林/下龙湾/甲米型）：
     * 与内陆喀斯特共用同一套板块应力共轭节理溶蚀网络与化学成熟度基准：末次冰期低海面溶蚀基准面由内陆 {@code y = 69.5}
     * 平滑下倾至近海 {@code y ≈ 56.5}，全新世海侵后共轭节理溶蚀廊道被海水淹没，未溶蚀的灰岩残峰孤立于海面之上。
     */
    public static double coastalDrownedKarstDelta(double x, double z, double h1) {
        if (h1 <= 62.0 || h1 >= 98.0) return 0.0;
        Memo rm = memo(state());
        double[] g = rm.gKarst;
        geoInto(x, z, g);
        double w = karstBaseWeight(g, h1);
        if (w <= 1e-4) return 0.0;
        double coastW = coastalKarstSeaProx(x, z) * (1.0 - sstep(84.0, 98.0, h1));
        if (coastW <= 1e-4) return 0.0;
        double targetFloor = 69.5 - 13.0 * coastW; // 内陆溶盆基座 69.5 -> 近海 56.5（海侵淹没）
        double maxDissolve = Math.max(0.0, h1 - targetFloor);
        if (maxDissolve <= 1e-4) return 0.0;
        long s = MacroClimate.seed();
        double maturity = karstMaturity(s, x, z, g, h1, targetFloor, coastW);
        if (maturity <= 0.12) return 0.0;
        double[] frac = rm.kf3;
        karstConjugateFracturesInto(s, x, z, frac);
        double towerFrac = karstKeepFrac(frac[0], frac[1], frac[2], Math.min(1.0, maturity + 0.25 * coastW));
        double valleyMask = 1.0 - towerFrac;
        if (valleyMask <= 1e-4) return 0.0;
        double effW = Math.min(w, sstep(0.12, 0.58, maturity)) * coastW;
        double dissolve = effW * Math.min(maxDissolve, (KARST_TOWER_H + 8.0) * valleyMask);
        return -Math.min(maxDissolve, dissolve);
    }

    /** 只读喀斯特地貌探针 {inlandKarstW, coastalDrownedW, towerFrac}，供地质锤与 /wegener info 统一探测引擎使用。 */
    public static double[] karstLandformInfo(double x, double z, double h1) {
        if (h1 <= 54.0 || h1 >= 150.0) return new double[]{0.0, 0.0, 0.0};
        Memo rm = memo(state());
        double[] g = rm.gKarst;
        geoInto(x, z, g);
        if (g[15] <= KARST_CARB_LO || g[6] <= KARST_P_LO || g[5] <= KARST_T_LO || g[0] >= KARST_MTN_HI) {
            return new double[]{0.0, 0.0, 0.0};
        }
        double hRef = Math.max(h1, 65.0);
        double w = karstBaseWeight(g, hRef);
        if (w <= 1e-4) return new double[]{0.0, 0.0, 0.0};
        boolean wasEmergent = h1 > 62.0 || MacroTerrain.heightMacro(x, z) > 62.0;
        double coastW = (wasEmergent && h1 < 96.0 && (!com.wegener.hydro.MacroHydro.isBound() || !com.wegener.hydro.MacroHydro.inlandSea(x, z)))
            ? coastalKarstSeaProx(x, z) * (1.0 - sstep(84.0, 96.0, h1)) : 0.0;
        double baseFloor = coastW > 1e-4 ? (69.5 - 13.0 * coastW) : (69.5 + 0.15 * Math.max(0.0, hRef - 74.0));
        long s = MacroClimate.seed();
        double maturity = karstMaturity(s, x, z, g, hRef, baseFloor, coastW);
        double strength = Math.min(w, sstep(0.06, 0.42, maturity));
        if (strength <= 0.05) return new double[]{0.0, 0.0, 0.0};
        double[] frac = rm.kf3;
        karstConjugateFracturesInto(s, x, z, frac);
        double towerFrac = karstKeepFrac(frac[0], frac[1], frac[2], Math.min(1.0, maturity + 0.25 * coastW));
        double coastalDrownedW = strength * coastW;
        double inlandKarstW = strength * (1.0 - coastW) * sstep(KARST_FLOOR_MIN, KARST_H_LO + 4.0, h1);
        return new double[]{inlandKarstW, coastalDrownedW, towerFrac};
    }

    /** 净负向喀斯特差异溶蚀（<= 0）：板块应力共轭节理溶蚀网络驱动高原溶沟→峰丛洼地→孤立峰林全谱演化，下限受内陆溶蚀基座（>= 69.5）约束。 */
    static double karstRelief(long s, double x, double z, double[] g, double h1) {
        double inlandFloor = 69.5 + 0.15 * Math.max(0.0, h1 - 74.0);
        if (h1 <= inlandFloor) return 0.0;
        double w = karstBaseWeight(g, h1);
        if (w <= 1e-4) return 0.0;
        double maturity = karstMaturity(s, x, z, g, h1, inlandFloor, 0.0);
        if (maturity <= 0.02) return 0.0;
        double elevFade = sstep(KARST_FLOOR_MIN, KARST_H_LO + 8.0, h1);
        double[] frac = memo(state()).kf3;
        karstConjugateFracturesInto(s, x, z, frac);
        double keepFrac = karstKeepFrac(frac[0], frac[1], frac[2], maturity);
        double dissolveFrac = 1.0 - keepFrac;
        if (dissolveFrac <= 1e-5) return 0.0;
        double effW = Math.min(w, sstep(0.02, 0.30, maturity));
        double drop = effW * KARST_TOWER_H * elevFade * dissolveFrac;
        return -Math.min(Math.max(0.0, h1 - inlandFloor), drop);
    }

    private static double q512Bilinear(Memo m, double x, double z) {
        if (!com.wegener.hydro.MacroHydro.isBound()) return 0.0;
        double u = (x - 256.0) / 512.0, v = (z - 256.0) / 512.0;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double tx = u - i, tz = v - j;
        double q00 = q512Cached(m, i, j), q10 = q512Cached(m, i + 1, j);
        double q01 = q512Cached(m, i, j + 1), q11 = q512Cached(m, i + 1, j + 1);
        double a = q00 + (q10 - q00) * tx;
        double b = q01 + (q11 - q01) * tx;
        return a + (b - a) * tz;
    }

    private static double q512Cached(Memo m, int ci, int cj) {
        long kk = ((long) ci << 32) ^ (cj & 0xFFFFFFFFL);
        int slot = (ci * 31 + cj) & 63;
        if (m.qOk[slot] && m.qk[slot] == kk) return m.qv[slot];
        double q = com.wegener.hydro.MacroHydro.cellQ(ci, cj);
        m.qk[slot] = kk;
        m.qv[slot] = q;
        m.qOk[slot] = true;
        return q;
    }

    private static int cellRawPreFlags(double x, double z, Memo m) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            RawGeo a = rawGeoNode(i, j);
            m.preMinHNode = a.hNode;
            m.preMaxHNode = a.hNode;
            return a.rawPreFlags;
        }
        if (tx == 0.0) {
            RawGeo a = rawGeoNode(i, j), c = rawGeoNode(i, j + 1);
            m.preMinHNode = Math.min(a.hNode, c.hNode);
            m.preMaxHNode = Math.max(a.hNode, c.hNode);
            int flags = a.rawPreFlags | c.rawPreFlags;
            double[] ga = a.g, gc = c.g;
            double minCrat = Math.min(ga[1], gc[1]), maxCrat = Math.max(ga[1], gc[1]);
            double minCrust = Math.min(ga[6], gc[6]), maxCrust = Math.max(ga[6], gc[6]);
            double minMtn = Math.min(ga[0], gc[0]), maxE1 = Math.max(ga[7], gc[7]);
            if (minCrat < 0.99 && maxCrat > 0.01 && maxCrust > 0.74 && minMtn < 26.0 && maxE1 > 450.0) flags |= 2;
            if (maxCrust >= GE_C - 0.24 && minCrust <= GE_C + 0.275 && maxE1 > 750.0 && minMtn < 85.0 && Math.min(ga[2], gc[2]) < 0.95) flags |= 4;
            return flags;
        }
        if (tz == 0.0) {
            RawGeo a = rawGeoNode(i, j), b = rawGeoNode(i + 1, j);
            m.preMinHNode = Math.min(a.hNode, b.hNode);
            m.preMaxHNode = Math.max(a.hNode, b.hNode);
            int flags = a.rawPreFlags | b.rawPreFlags;
            double[] ga = a.g, gb = b.g;
            double minCrat = Math.min(ga[1], gb[1]), maxCrat = Math.max(ga[1], gb[1]);
            double minCrust = Math.min(ga[6], gb[6]), maxCrust = Math.max(ga[6], gb[6]);
            double minMtn = Math.min(ga[0], gb[0]), maxE1 = Math.max(ga[7], gb[7]);
            if (minCrat < 0.99 && maxCrat > 0.01 && maxCrust > 0.74 && minMtn < 26.0 && maxE1 > 450.0) flags |= 2;
            if (maxCrust >= GE_C - 0.24 && minCrust <= GE_C + 0.275 && maxE1 > 750.0 && minMtn < 85.0 && Math.min(ga[2], gb[2]) < 0.95) flags |= 4;
            return flags;
        }
        RawGeo a = rawGeoNode(i, j), b = rawGeoNode(i + 1, j), c = rawGeoNode(i, j + 1), d = rawGeoNode(i + 1, j + 1);
        m.preMinHNode = Math.min(Math.min(a.hNode, b.hNode), Math.min(c.hNode, d.hNode));
        m.preMaxHNode = Math.max(Math.max(a.hNode, b.hNode), Math.max(c.hNode, d.hNode));
        int flags = a.rawPreFlags | b.rawPreFlags | c.rawPreFlags | d.rawPreFlags;
        double[] ga = a.g, gb = b.g, gc = c.g, gd = d.g;
        double minCrat = Math.min(Math.min(ga[1], gb[1]), Math.min(gc[1], gd[1]));
        double maxCrat = Math.max(Math.max(ga[1], gb[1]), Math.max(gc[1], gd[1]));
        double minCrust = Math.min(Math.min(ga[6], gb[6]), Math.min(gc[6], gd[6]));
        double maxCrust = Math.max(Math.max(ga[6], gb[6]), Math.max(gc[6], gd[6]));
        double minMtn = Math.min(Math.min(ga[0], gb[0]), Math.min(gc[0], gd[0]));
        double maxE1 = Math.max(Math.max(ga[7], gb[7]), Math.max(gc[7], gd[7]));
        if (minCrat < 0.99 && maxCrat > 0.01 && maxCrust > 0.74 && minMtn < 26.0 && maxE1 > 450.0) flags |= 2;
        if (maxCrust >= GE_C - 0.24 && minCrust <= GE_C + 0.275 && maxE1 > 750.0 && minMtn < 85.0
                && Math.min(Math.min(ga[2], gb[2]), Math.min(gc[2], gd[2])) < 0.95) {
            flags |= 4;
        }
        return flags;
    }

    private static int cellDenudFlags(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return (int) node(i, j)[42];
        if (tx == 0.0) {
            double[] a = node(i, j), c = node(i, j + 1);
            int flags = ((int) a[42]) | ((int) c[42]);
            if (Math.min(a[1], c[1]) < 0.99 && Math.max(a[1], c[1]) > 0.01) flags |= 2;
            if (Math.max(a[8], c[8]) >= GE_C - 0.24 && Math.min(a[8], c[8]) <= GE_C + 0.30) flags |= 4;
            return flags;
        }
        if (tz == 0.0) {
            double[] a = node(i, j), b = node(i + 1, j);
            int flags = ((int) a[42]) | ((int) b[42]);
            if (Math.min(a[1], b[1]) < 0.99 && Math.max(a[1], b[1]) > 0.01) flags |= 2;
            if (Math.max(a[8], b[8]) >= GE_C - 0.24 && Math.min(a[8], b[8]) <= GE_C + 0.30) flags |= 4;
            return flags;
        }
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        int flags = ((int) a[42]) | ((int) b[42]) | ((int) c[42]) | ((int) d[42]);
        double minCrat = Math.min(Math.min(a[1], b[1]), Math.min(c[1], d[1]));
        double maxCrat = Math.max(Math.max(a[1], b[1]), Math.max(c[1], d[1]));
        if (minCrat < 0.99 && maxCrat > 0.01) flags |= 2;
        double minCrust = Math.min(Math.min(a[8], b[8]), Math.min(c[8], d[8]));
        double maxCrust = Math.max(Math.max(a[8], b[8]), Math.max(c[8], d[8]));
        if (maxCrust >= GE_C - 0.24 && minCrust <= GE_C + 0.30) flags |= 4;
        return flags;
    }

    /** 替代原 A3Dissection：64 格节点缓存的流域剖析指标（融合水系流功率代理与 FastScape Stage-1 负向下切深度，>= 0）。 */
    public static double dissectionIndex(double x, double z) {
        State st = state();
        Memo m = memo(st);
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return dissectNode(st, m, i, j);
        if (tx == 0.0) {
            double a = dissectNode(st, m, i, j);
            return a + (dissectNode(st, m, i, j + 1) - a) * tz;
        }
        if (tz == 0.0) {
            double a = dissectNode(st, m, i, j);
            return a + (dissectNode(st, m, i + 1, j) - a) * tx;
        }
        double a = dissectNode(st, m, i, j), b = dissectNode(st, m, i + 1, j);
        double c = dissectNode(st, m, i, j + 1), d = dissectNode(st, m, i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static double dissectNode(State st, Memo m, int i, int j) {
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (i * 31 + j) & 4095;
        if (m.dOk[slot] && m.dk[slot] == key) return m.dv[slot];
        Double cached = st.dissectNodes.get(key);
        double v;
        if (cached != null) {
            v = cached;
        } else {
            double[] n0 = node(i, j);
            double hc = n0[28];
            if (hc <= 63.0) {
                v = 0.0;
            } else {
                double gx = (node(i + 1, j)[28] - node(i - 1, j)[28]) / 128.0;
                double gz = (node(i, j + 1)[28] - node(i, j - 1)[28]) / 128.0;
                double s = Math.hypot(gx, gz);
                double x = (double) i * GEO, z = (double) j * GEO;
                double vf = youngVolcanoFade(x, z);
                double sp = 0.0;
                if (s > 0.0 && vf > 0.0) {
                    Geology.atKB(x, z, m.kb);
                    double geoMod = (0.58 + 0.85 * m.kb[0]) * (0.72 + 1.6 * Math.min(0.45, m.kb[1]));
                    double a = Math.max(1.0, q512Bilinear(m, x, z) * 16.0);
                    double alpAtten = 1.0 - 0.40 * sstep(145.0, 250.0, hc);
                    sp = Math.min(48.0, 17.55 * geoMod * alpAtten * vf * Math.sqrt(a / 64.0) * Math.min(2.0, s / 0.19));
                }
                double fsCut = (hc > 75.0 && (n0[0] > 4.0 || n0[3] > 0.05 || n0[4] > 2.0 || n0[1] > 0.25
                    || (n0[2] > 0.18 && n0[14] > 0.42) || n0[29] > 0.04))
                    ? com.wegener.erosion.MountainFastScape.macroIncisionDepth(x, z)
                    : 0.0;
                v = Math.min(48.0, Math.max(sp, fsCut));
            }
            if (st.dissectNodes.size() > 48_000) st.dissectNodes.clear();
            Double prev = st.dissectNodes.putIfAbsent(key, v);
            if (prev != null) v = prev;
        }
        m.dk[slot] = key;
        m.dv[slot] = v;
        m.dOk[slot] = true;
        return v;
    }

    /** 0131 活/年轻火山锥（vo[4] <= 1.5，含破火山口）避让系数：锥核 <=0.65 全让位、0.65..1.15 平滑恢复；老废火山（>=2）可保留断层切割。 */
    public static double youngVolcanoFade(double x, double z) {
        return MacroTerrain.youngVolcanoFade(x, z, 0.65, 1.15, true);
    }

    private static double preHydroFaultOnly(long s, double x, double z, double h0, double hAvail, double fc) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double br, rift;
        if (tx == 0.0 && tz == 0.0) {
            double[] g0 = rawGeoNode(i, j).g;
            br = g0[5]; rift = g0[14];
        } else if (tx == 0.0) {
            double[] ga = rawGeoNode(i, j).g, gc = rawGeoNode(i, j + 1).g;
            br = ga[5] + (gc[5] - ga[5]) * tz;
            rift = ga[14] + (gc[14] - ga[14]) * tz;
        } else if (tz == 0.0) {
            double[] ga = rawGeoNode(i, j).g, gb = rawGeoNode(i + 1, j).g;
            br = ga[5] + (gb[5] - ga[5]) * tx;
            rift = ga[14] + (gb[14] - ga[14]) * tx;
        } else {
            double[] ga = rawGeoNode(i, j).g, gb = rawGeoNode(i + 1, j).g;
            double[] gc = rawGeoNode(i, j + 1).g, gd = rawGeoNode(i + 1, j + 1).g;
            br = bilerpNode(ga[5], gb[5], gc[5], gd[5], tx, tz);
            rift = bilerpNode(ga[14], gb[14], gc[14], gd[14], tx, tz);
        }
        if (br <= 1.95 && rift <= 2.0) return 0.0;
        double rawF = fc * faultScarps(s, x, z, br, rift, h0);
        if (rawF >= -1e-6) return 0.0;
        double vf = youngVolcanoFade(x, z);
        return vf <= 0.0 ? 0.0 : Math.max(-hAvail, rawF * vf);
    }

    /** 前置于 MacroHydro 之前的严格净负向（<= 0）构造断崖、喀斯特溶蚀与克拉通剥蚀面联合高度偏移。 */
    public static double preHydroDenudation(double x, double z, double h0) {
        if (h0 <= 63.5) return 0.0;
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h0);
        if (fcE <= 0.0) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        Memo m = memo(state());
        int mask = cellRawPreFlags(x, z, m);
        if (mask == 0) return 0.0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h0);
        long s = MacroClimate.seed();
        if (mask == 1) {
            return fc <= 0.0 ? 0.0 : preHydroFaultOnly(s, x, z, h0, hAvail, fc);
        }
        boolean mayEsc = (mask & 2) != 0 && fc > 0.0;
        if (mayEsc) {
            double cratRaw = rawGeoAt(x, z, 1);
            if (cratRaw <= 0.02 || cratRaw >= 0.98 || cratContrastAt(x, z) <= ESC_REL_LO) mayEsc = false;
        }
        boolean mayGe = (mask & 4) != 0;
        if (mayGe) {
            double crustRaw = rawGeoAt(x, z, 6);
            if (crustRaw < GE_C - 0.22 || crustRaw > GE_C + 0.255) {
                mayGe = false;
            } else {
                double cn = crustRaw + GE_W1_AMP * fbm(s ^ 0x6E5DL, x, z, GE_W1_WL, 2, 0.5)
                                     + GE_W2_AMP * fbm(s ^ 0x6E5FL, x, z, GE_W2_WL, 2, 0.5)
                                     + GE_W3_AMP * fbm(s ^ 0x6E5EL, x, z, GE_W3_WL, 2, 0.5);
                if (cn - GE_C - (GE_RETREAT + GE_RETREAT_OFFSET) * GE_GRAD >= 0.065
                        || (cn - GE_C - GE_RETREAT_OFFSET * GE_GRAD) / GE_GRAD <= -445.0
                        || hinterlandAt(x, z) <= GE_HINT_LO) {
                    mayGe = false;
                }
            }
        }
        double tempHi = ((mask & 8) != 0 && fc > 0.0)
            ? maxTempUpperBound(z, Math.max(63.0, m.preMinHNode), m.preMaxHNode, 0.008)
            : 0.0;
        boolean mayKarst = (mask & 8) != 0 && fc > 0.0 && h0 > KARST_FLOOR_MIN
            && tempHi > KARST_T_LO;
        if (!mayEsc && !mayGe && !mayKarst) {
            return ((mask & 1) != 0 && fc > 0.0) ? preHydroFaultOnly(s, x, z, h0, hAvail, fc) : 0.0;
        }
        if (MacroClimate.isBound() && !mayEsc && !mayGe && mayKarst) {
            double hProbe = Math.max(63.0, m.preMinHNode);
            double platMargin = (m.preMaxHNode > 100.0 && hProbe < 140.0) ? 3.6
                : (m.preMaxHNode > 100.0 ? 1.5 : 0.0);
            double tSingleHi = MacroClimate.temperatureAtHeight(x, z, hProbe) + platMargin + 3.0;
            if (tSingleHi <= KARST_T_LO) {
                return ((mask & 1) != 0 && fc > 0.0) ? preHydroFaultOnly(s, x, z, h0, hAvail, fc) : 0.0;
            }
        }
        double[] g = m.gTec;
        geoInto(x, z, g);
        double tecDelta = 0.0;
        if (fc > 0.0) {
            if ((mask & 1) != 0 && (g[4] > 1.95 || g[7] > 2.0)) tecDelta += faultScarps(s, x, z, g[4], g[7], h0);
            if (mayEsc && g[1] > 0.02 && g[1] < 0.98 && g[8] > 0.75 && g[0] < 24.0 && g[9] > 480.0) {
                tecDelta += escarpment(s, x, z, g[1], g[14], g[8], h0);
            }
            tecDelta *= fc;
        }
        if (mayGe && g[8] >= GE_C - 0.22 && g[8] <= GE_C + 0.28 && g[9] > 800.0 && g[0] < 80.0 && g[2] < 0.9) {
            tecDelta += fcE * greatEscarpment(s, x, z, g, h0);
        }
        double karstDelta = 0.0;
        if (mayKarst && g[15] > KARST_CARB_LO && g[6] > KARST_P_LO && g[5] > KARST_T_LO && g[0] < KARST_MTN_HI) {
            karstDelta = fc * karstRelief(s, x, z, g, h0);
        }
        double raw = tecDelta + karstDelta;
        if (raw >= -1e-6) return 0.0;
        double vf = youngVolcanoFade(x, z);
        if (vf <= 0.0) return 0.0;
        return Math.max(-hAvail, raw * vf);
    }

    /** 供 MacroHydro 512m 粗格路由使用的前水文超奈奎斯特尺度净负向剥蚀偏移（严格仅算陡崖，零 Relief.node/st.hint/coastCell）。 */
    public static double preHydroMacroCellDenudation(double x, double z, double h0) {
        if (h0 <= 63.5) return 0.0;
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h0);
        if (fcE <= 0.0) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h0);
        double[] tg = null;
        double fx = x / GEO, fz = z / GEO;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        if (fx == ix && fz == iz) {
            RawGeo rg = state().rawGeo.get(((long) ix << 32) ^ (iz & 0xFFFFFFFFL));
            if (rg != null) tg = rg.g;
        }
        if (tg == null) tg = MacroTerrain.geologyMacro(x, z);
        long s = MacroClimate.seed();

        boolean needEsc = false;
        if (fc > 0.0 && tg[1] > 0.02 && tg[1] < 0.98 && tg[6] > 0.75 && tg[0] < 24.0 && tg[7] > 480.0
                && cratContrastAt(x, z) > ESC_REL_LO) {
            final double eps = 3.0;
            double ef = escField(s, x, z, tg[1]);
            double egx = (escField(s, x + eps, z, rawGeoAt(x + eps, z, 1)) - escField(s, x - eps, z, rawGeoAt(x - eps, z, 1))) / (2.0 * eps);
            double egz = (escField(s, x, z + eps, rawGeoAt(x, z + eps, 1)) - escField(s, x, z - eps, rawGeoAt(x, z - eps, 1))) / (2.0 * eps);
            double eu = ef / Math.max(0.45 * ESC_GRAD, Math.sqrt(egx * egx + egz * egz));
            double euBack = ef / ESC_GRAD;
            if (!((eu >= 30.0 && euBack >= 30.0) || (eu <= -440.0 && euBack <= -440.0))) {
                needEsc = true;
            }
        }
        boolean needGe = false;
        double hintVal = 0.0;
        if (tg[6] >= GE_C - 0.22 && tg[7] > 800.0 && tg[0] < 80.0 && tg[2] < 0.9) {
            double kMax = maxKFromRawGeo(tg);
            if (tg[6] - GE_C - (GE_RETREAT * kMax + GE_RETREAT_OFFSET) * GE_GRAD <= 0.09) {
                double cn = tg[6] + GE_W1_AMP * fbm(s ^ 0x6E5DL, x, z, GE_W1_WL, 2, 0.5)
                                  + GE_W2_AMP * fbm(s ^ 0x6E5FL, x, z, GE_W2_WL, 2, 0.5)
                                  + GE_W3_AMP * fbm(s ^ 0x6E5EL, x, z, GE_W3_WL, 2, 0.5);
                double fMin = cn - GE_C - (GE_RETREAT * kMax + GE_RETREAT_OFFSET) * GE_GRAD;
                if (fMin < 0.045 && (cn - GE_C - GE_RETREAT_OFFSET * GE_GRAD) / GE_GRAD > -445.0) {
                    hintVal = hinterlandMacro(x, z, tg[6], tg[7], tg[0]);
                    if (hintVal > GE_HINT_LO) {
                        needGe = true;
                    }
                }
            }
        }
        if (!needEsc && !needGe) return 0.0;

        double lat01 = MacroClimate.isBound() ? MacroClimate.latitude01(z) : MacroClimate.latitude01(s, z);
        double gLat = MacroClimate.geoLat01(lat01);
        double tSea = MacroClimate.ebmZonalTemp(gLat);
        double lapse = 0.143 * (0.86 + 0.22 * sstep(18.0, -8.0, tSea));
        double tZonal = tSea - lapse * Math.max(0.0, h0 - 63.0);
        double pZonal = MacroClimate.latitudePrecip(lat01);
        double[] q = Geology.fromGeology(tg, pZonal, tZonal);
        double tecDelta = 0.0;
        if (needEsc && tg[1] > 0.02 && tg[1] < 0.98 && tg[6] > 0.75 && tg[0] < 24.0 && tg[7] > 480.0) {
            tecDelta += fc * escarpment(s, x, z, tg[1], q[Geology.ARID], tg[6], h0);
        }
        if (needGe && tg[6] >= GE_C - 0.22 && tg[6] <= GE_C + 0.28 && tg[7] > 800.0 && tg[0] < 80.0 && tg[2] < 0.9) {
            tecDelta += fcE * greatEscarpmentMacro(s, x, z, tg, q[Geology.K], hintVal, h0);
        }
        if (tecDelta >= -1e-6) return 0.0;
        double vf = youngVolcanoFade(x, z);
        if (vf <= 0.0) return 0.0;
        return Math.max(-hAvail, tecDelta * vf);
    }

    /** 供 MountainFastScape 64m 节点对齐的前水文平滑基准高度（含构造断崖与平均喀斯特溶蚀基准，消除 λ=72 峰林混叠与二次叠加下切）。 */
    public static double preHydroFastScapeHeight(double x, double z, double[] v) {
        double h0 = v[28];
        if (h0 <= 63.5) return h0;
        int flags = (int) v[42];
        if ((flags & 15) == 0) return h0;
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h0);
        if (fcE <= 0.0) return h0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return h0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h0);
        long s = MacroClimate.seed();
        double tecDelta = 0.0;
        if (fc > 0.0) {
            if ((flags & 1) != 0 && (v[4] > 1.95 || v[7] > 2.0)) tecDelta += faultScarps(s, x, z, v[4], v[7], h0);
            if ((flags & 2) != 0 && v[1] > 0.02 && v[1] < 0.98 && v[8] > 0.75 && v[0] < 24.0 && v[9] > 480.0) {
                tecDelta += escarpment(s, x, z, v[1], v[14], v[8], h0);
            }
            tecDelta *= fc;
        }
        if ((flags & 4) != 0 && v[8] >= GE_C - 0.22 && v[8] <= GE_C + 0.28 && v[9] > 800.0 && v[0] < 80.0 && v[2] < 0.9) {
            double[] g = memo(state()).gTec;
            System.arraycopy(v, 0, g, 0, 16);
            g[16] = v[29];
            tecDelta += fcE * greatEscarpment(s, x, z, g, h0);
        }
        double karstDelta = 0.0;
        if ((flags & 8) != 0 && fc > 0.0 && h0 > KARST_FLOOR_MIN
                && v[15] > KARST_CARB_LO && v[6] > KARST_P_LO && v[5] > KARST_T_LO && v[0] < KARST_MTN_HI) {
            double kw = karstBaseWeight(v, h0);
            if (kw > 1e-4) {
                double inlandFloor = 69.5 + 0.15 * Math.max(0.0, h0 - 74.0);
                double maturity = karstMaturity(s, x, z, v, h0, inlandFloor, 0.0);
                if (maturity > 0.02) {
                    double elevFade = sstep(KARST_FLOOR_MIN, KARST_H_LO + 8.0, h0);
                    double effW = Math.min(kw, sstep(0.02, 0.30, maturity));
                    double avgDissolveFrac = 0.14 * maturity + 0.44 * maturity * maturity;
                    double drop = effW * avgDissolveFrac * KARST_TOWER_H * elevFade;
                    karstDelta = -fc * Math.min(Math.max(0.0, h0 - inlandFloor), drop);
                }
            }
        }
        double raw = tecDelta + karstDelta;
        if (raw >= -1e-6) return h0;
        double vf = youngVolcanoFade(x, z);
        return vf <= 0.0 ? h0 : Math.max(64.2, h0 + Math.max(-hAvail, raw * vf));
    }

    /** Stage 2 已统一并入三维地层 {@link com.wegener.erosion.MountainFastScape} 物理侵蚀引擎，此处零开销直退。 */
    public static boolean stage2DenudationInto(double x, double z, double hBase, double[] out2) {
        out2[0] = 0.0;
        out2[1] = 0.0;
        return false;
    }

    /** Stage 2 已统一并入 {@link com.wegener.erosion.MountainFastScape}，恒返回 0。 */
    public static double stage2Denudation(double x, double z, double hBase) {
        return 0.0;
    }

    /** 构造陡坎层（断层崖、克拉通陡崖、大断崖）净负向偏移：现已前置于 MacroHydro，本接口供无环候选取样与崖面梯度掩膜复用。 */
    public static double tectonic(double x, double z, double h1) {
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h1);
        if (fcE <= 0.0) return 0.0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        double[] g = memo(state()).gTec;
        geoInto(x, z, g);
        long s = MacroClimate.seed();
        double cliffs = fc > 0.0 ? fc * (faultScarps(s, x, z, g[4], g[7], h1)
            + (g[1] > 0.02 && g[1] < 0.98 && g[8] > 0.75 && g[0] < 24.0 && g[9] > 480.0 ? escarpment(s, x, z, g[1], g[14], g[8], h1) : 0.0)) : 0.0;
        double ge = (g[8] >= GE_C - 0.22 && g[8] <= GE_C + 0.28 && g[9] > 800.0 && g[0] < 80.0 && g[2] < 0.9)
            ? fcE * greatEscarpment(s, x, z, g, h1) : 0.0;
        double raw = cliffs + ge;
        if (raw >= -1e-6) return 0.0;
        double vf = youngVolcanoFade(x, z);
        return vf <= 0.0 ? 0.0 : Math.max(-Math.max(0.0, h1 - 64.2), raw * vf);
    }

    /** 与 {@link #tectonic} 同口径，供纯宏观群系定位预筛使用。 */
    public static double tectonicNoHydro(double x, double z, double h1) {
        return tectonic(x, z, h1);
    }

    /** 构造陡坎层崖面（断层崖 / 克拉通陡崖 / 大断崖陡立迎面，排除平缓背坡）崖壁豁免权重 ∈ [0, 1]。 */
    public static double tectonicCliffMask(double x, double z, double h1) {
        double h0 = MacroTerrain.height(x, z);
        if (com.wegener.erosion.WaterMask.coastFadeEscarp(Math.max(h1, h0)) <= 0.0) return 0.0;
        double hXm = MacroTerrain.height(x - 4.0, z), hXp = MacroTerrain.height(x + 4.0, z);
        double hZm = MacroTerrain.height(x, z - 4.0), hZp = MacroTerrain.height(x, z + 4.0);
        double gx = (tectonic(x + 4.0, z, hXp) - tectonic(x - 4.0, z, hXm)) * 0.125;
        double gz = (tectonic(x, z + 4.0, hZp) - tectonic(x, z - 4.0, hZm)) * 0.125;
        return sstep(0.28, 0.78, Math.sqrt(gx * gx + gz * gz));
    }

    /** 100% 无水文/解剖依赖的恶地地质与气候前置门控（严格为 {@link #badlands} > 0.5 的超集），供群系定位粗筛使用。 */
    public static boolean badlandsPreGate(double x, double z, double h1) {
        if (h1 <= 72.0 || h1 >= 265.0) return false;
        double[] g = MEMO.get().gStaticParts;
        geoInto(x, z, g);
        double sub = Math.max(g[2], 0.8 * g[1]);
        if (sub <= 0.15 || g[14] <= 0.50 || g[5] <= 4.0 || g[0] >= 80.0) return false;
        double m = Math.min(sstep(0.15, 0.55, sub),
            Math.min(Math.min(sstep(0.50, 0.82, g[14]), sstep(4.0, 10.0, g[5])),
                     Math.min(1.0 - sstep(35.0, 80.0, g[0]), sstep(72.0, 92.0, h1))));
        return m > 0.50;
    }

    // ===== 0081b 陡崖与孤山（地质逻辑见各函数；都在覆盖层，水体附近由 MacroErosion.withRelief 渐隐）=====

    /**
     * 0088 / Wave 4H 恶地省权重 0..1（层状台地峡谷型：科罗拉多高原 / 恶地国家公园）。
     * 地质逻辑：软硬相间水平沉积岩（沉积盆地/克拉通台地）+ 干旱/半干旱 + 足够抬升水头（h0 > 72）；
     * 驱动下切同时涵盖稳定径流/FastScape（dissectionIndex）与干旱台地暴雨超渗径流（Hortonian flash-flood dissection）。
     */
    public static double badlands(double x, double z) {
        return badlandsW(MacroClimate.seed(), x, z, geo(x, z));
    }

    static final double BAD_INC_LO = 14.5, BAD_INC_HI = 25.0;   // 统一 FastScape 真实恶地峡谷剖析门槛（真实局地高差 + 坡度 + 宏观流域剖析）

    static double badlandsW(long s, double x, double z, double[] g) {
        double sub = Math.max(g[2], 0.8 * g[1]);
        if (sub <= 0.15 || g[14] <= 0.50 || g[5] <= 4.0 || g[0] >= 80.0) return 0.0;
        double h0 = MacroTerrain.height(x, z);
        if (h0 <= 72.0) return 0.0;
        double provW = Math.min(sstep(0.15, 0.55, sub),
            Math.min(Math.min(sstep(0.50, 0.82, g[14]), sstep(4.0, 10.0, g[5])),
                     Math.min(1.0 - sstep(35.0, 80.0, g[0]), sstep(72.0, 92.0, h0))));
        if (provW <= 0.0) return 0.0;
        // 沉积型风成沙海（erg）与流水下切恶地峡谷物理互斥：先排沙海免触发无谓瓦片查询
        double ergKeep = 1.0;
        if (g[5] > 8.0 && g[6] < 0.24 && g[0] < 32.0) {
            double ergMask = sstep(8.0, 12.0, g[5])
                * sstep(0.24, 0.18, g[6])
                * (1.0 - sstep(24.0, 32.0, g[0]))
                * sstep(0.46, 0.62, aridErgFactorWithGeo(s, x, z, g));
            if (ergMask >= 1.0) return 0.0;
            ergKeep = 1.0 - ergMask;
        }
        // 统一由真实 MountainFastScape Stage-1 (128m 共享宏瓦片) 活跃峡谷高差与坡度剖析驱动（零 Stage-2 瓦片风暴，排除宽缓剥蚀谷底）
        double fsSignal = 0.0;
        double sl128 = 0.0;
        double[] fs4 = memo(state()).fs4;
        if (com.wegener.erosion.MountainFastScape.sampleMacroDissectionInto(x, z, fs4)) {
            double incHere = Math.max(0.0, -fs4[0]);
            sl128 = fs4[1];
            double localReliefC = fs4[3];
            double slopeGate = 0.42 + 0.58 * sstep(0.050, 0.115, sl128);
            double trueInc = Math.min(incHere, 1.25 * localReliefC);
            fsSignal = Math.max(Math.max(trueInc, 0.90 * localReliefC) * slopeGate,
                62.0 * sl128 * sstep(0.055, 0.175, sl128));
        }
        double di = dissectionIndex(x, z);
        double diEff = sl128 > 0.0 ? di * (0.50 + 0.50 * sstep(0.045, 0.110, sl128)) : di;
        double incW = sstep(BAD_INC_LO, BAD_INC_HI, Math.max(fsSignal, diEff));
        if (incW <= 0.0) return 0.0;
        // 完整硬帽岩干旱桌山台地优先归桌山，仅深陡切红层峡谷归恶地
        double tableYield = 1.0 - 0.68 * sstep(0.30, 0.65, g[16]) * (1.0 - sstep(0.14, 0.28, sl128));
        return provW * incW * ergKeep * tableYield;
    }

    static final double FAULT_H = 24, FAULT_WARP1_AMP = 160, FAULT_WARP1_WL = 420, FAULT_WARP2_AMP = 45, FAULT_WARP2_WL = 95;
    static final double FAULT_WL1 = 760, FAULT_W2_AMP = 0.14, FAULT_WL2 = 140, FAULT_W3_AMP = 0.05, FAULT_WL3 = 52;
    static final double ESC_WARP_AMP = 130, ESC_WARP_WL = 480;
    static final double ESC_W1_AMP = 0.15, ESC_W1_WL = 1200, ESC_W2_AMP = 0.08, ESC_W2_WL = 150, ESC_W3_AMP = 0.025, ESC_W3_WL = 35;

    private static double tablelandDissection(double x, double z) {
        double a3 = dissectionIndex(x, z);
        double hNode = geoAt(x, z, 28);
        double b = Geology.at(x, z)[Geology.B];
        double dA = sstep(0.30, 1.35, Math.max(a3, 1.35 * sstep(84.0, 110.0, hNode)));
        double dB = sstep(0.0050, 0.0155, b);
        return Math.min(dA, dB);
    }

    /** 桌山/方山台地门控：结合地质平层前提与真实 {@code MountainFastScape} Stage-1 活跃峡谷高差（O(1) 缓存，零 Stage-2 瓦片风暴）。 */
    public static double tablelandGate(double x, double z) {
        double preW = geoAt(x, z, 29);
        if (preW <= 1e-4) return 0.0;
        double[] fs4 = memo(state()).fs4;
        if (com.wegener.erosion.MountainFastScape.sampleMacroDissectionInto(x, z, fs4)) {
            double localReliefC = fs4[3];
            double trueInc = Math.min(Math.max(0.0, -fs4[0]), 1.35 * localReliefC);
            double cutSignal = Math.max(localReliefC, Math.max(trueInc, 48.0 * fs4[1] * sstep(0.04, 0.16, fs4[1])));
            double disW = sstep(3.0, 10.5, Math.max(cutSignal, 1.25 * dissectionIndex(x, z)));
            return preW * disW;
        }
        return preW * tablelandDissection(x, z);
    }

    /**
     * 区块地表涂装查询：{w, d, hw, arid, crat, temp, precip}，不在桌山崖麓范围返回 {@code null}。
     * 直接由真实 {@code MountainFastScape} 演化地形（zDelta, slope16, localCut, zEvolved）、三维地层硬度与帽岩完整度映射顶面/崖壁/多边形孤峰/碎屑裙。
     */
    public static double[] tablelandInfo(double x, double z) {
        double preW = geoAt(x, z, 29);
        if (preW <= 0.04) return null;
        double[] fs7 = memo(state()).fs7;
        if (!com.wegener.erosion.MountainFastScape.sampleDissectionInto(x, z, fs7)) return null;
        double incHere = Math.max(0.0, -fs7[0]);
        double sl16 = fs7[1];
        double zEv = fs7[2];
        double localCut = fs7[6];
        double cutSignal = Math.max(incHere, Math.max(localCut, 32.0 * sl16));
        double w = preW * sstep(2.5, 9.5, Math.max(cutSignal, 1.35 * dissectionIndex(x, z)));
        if (w <= 0.08) return null;

        final double hw = 9.0;
        double denom = Math.max(8.0, localCut);
        double relDrop = incHere / denom;
        double volc = geoAt(x, z, 41);
        double ci = caprockIntegrity(MacroClimate.seed(), x, z, volc);
        boolean butteRim = localCut >= 8.0 && relDrop < 0.62 && ci >= 0.34 && ci <= 0.62;
        boolean butteTop = localCut >= 8.0 && relDrop < 0.60 && ci > 0.62;
        double d;
        if (sl16 >= 0.22 || butteRim) {
            // 真实 FastScape 陡崖面与多边形孤峰帽岩缘：映射至 [-hw - 1.0, +2.0] 供 tablelandSurface 铺设水平岩层陡壁
            double rimFrac = butteRim ? sstep(0.62, 0.34, ci) : sstep(0.10, 0.85, relDrop);
            d = 2.0 - (hw + 3.0) * rimFrac;
        } else {
            double hardY = Geology.strataHardness(x, z, zEv);
            if (butteTop || relDrop < 0.48 || (hardY >= 0.55 && relDrop < 0.72 && sl16 < 0.22)) {
                // 残留/剥露硬帽岩平顶（d > 2.5，内部台顶 > 7.0）
                double topScore = Math.max(butteTop ? 0.85 : 0.0,
                    Math.max(1.0 - relDrop / 0.60, sstep(0.55, 0.82, hardY) * (1.0 - sl16 / 0.24)));
                d = 3.2 + 20.0 * Math.max(0.0, Math.min(1.0, topScore));
            } else if (relDrop < 0.92 && (sl16 >= 0.07 || localCut >= 10.0)) {
                // 崖麓碎石裙（-31 .. -11）
                d = -hw - 2.0 - 20.0 * sstep(0.45, 0.92, relDrop);
            } else {
                return null;
            }
        }
        double[] g = geo(x, z);
        return new double[] {w, d, hw, g[14], g[1], g[5], g[6]};
    }

    /** 起伏地貌陡壁（真实 FastScape 桌山/多边形孤峰/恶地与石林岩壁、喀斯特塔林、克拉通岛山陡坡）豁免权重 ∈ [0, 1]，供 {@code SlopeLimiter} 保留陡壁质感。 */
    public static double landformCliffMask(double x, double z, double h1) {
        double hRef = Math.max(h1, MacroTerrain.height(x, z));
        if (com.wegener.erosion.WaterMask.coastFade(hRef) <= 0.0) return 0.0;
        Memo rm = memo(state());
        double[] g = rm.gCliff;
        geoInto(x, z, g);
        long s = MacroClimate.seed();
        double wTb = 0.0;
        double wIns = 0.0;
        if (com.wegener.erosion.MountainFastScape.sampleDissectionInto(x, z, rm.fs7)) {
            double sl16 = rm.fs7[1];
            double strataW = rm.fs7[3];
            double etchW = rm.fs7[4];
            double inselCore = rm.fs7[5];
            double localCut = rm.fs7[6];
            double stratEff = Math.max(strataW, g[16]);
            if (stratEff > 0.05) {
                double wWall = sstep(0.05, 0.22, stratEff) * sstep(0.08, 0.28, sl16);
                double wHoodoo = wWall >= 0.99 ? wWall : sstep(0.05, 0.22, strataW) * sstep(8.0, 16.0, localCut) * sstep(0.08, 0.24, sl16);
                wTb = Math.max(wWall, wHoodoo);
                if (wTb < 0.99 && localCut > 5.5) {
                    double ci = caprockIntegrity(s, x, z, geoAt(x, z, 41));
                    double rimBand = sstep(0.18, 0.34, ci) * (1.0 - sstep(0.60, 0.80, ci));
                    double wButte = sstep(0.05, 0.22, stratEff) * sstep(5.5, 13.0, localCut) * rimBand;
                    if (wButte > wTb) wTb = wButte;
                }
            }
            if (wTb < 0.99 && etchW > 0.05) {
                double iEff = inselCore >= 0.28 ? inselCore : Math.max(inselCore, com.wegener.erosion.MountainFastScape.inselbergCoreField(s, x, z));
                wIns = sstep(0.05, 0.22, etchW) * sstep(0.07, 0.28, iEff)
                    * Math.max(sstep(0.07, 0.26, sl16), sstep(3.5, 10.0, localCut));
            }
        }
        double best = Math.max(wTb, wIns);
        if (best >= 0.99) return best;
        double wBad = sstep(0.08, 0.28, badlandsW(s, x, z, g));
        if (wBad > best) best = wBad;
        if (best >= 0.99) return best;
        double wKarst = sstep(0.08, 0.28, karstBaseWeight(g, hRef));
        return Math.max(best, wKarst);
    }

    /** 断层崖（严格净负向 <= 0）：上盘保留原 Airy 高程，下盘半地堑光滑下陷。 */
    static double faultScarps(long s, double x, double z, double br, double rift, double h0) {
        double w = Math.max(sstep(0.03, 0.15, brWeight(br)), sstep(2, 15, rift));
        if (w <= 1e-4) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double n = faultNoise(s, x, z);
        final double fGrad = 1.0 / FAULT_WL1;
        double dBack = n / fGrad;
        double gx = (faultNoise(s, x + 2, z) - n) * 0.5;
        double gz = (faultNoise(s, x, z + 2) - n) * 0.5;
        double d = n / Math.max(0.45 * fGrad, Math.sqrt(gx * gx + gz * gz));
        if ((d >= 40.0 && dBack >= 40.0) || (d <= -360.0 && dBack <= -360.0)) return 0.0;
        double st = 0.5 + 1.5 * perlin(s ^ 0xFA31L, x / 220, z / 220);
        double strike = 0.35 + 0.90 * (st < 0 ? 0 : st > 1 ? 1 : st);
        double wf = 0.5 + 1.6 * perlin(s ^ 0xFA32L, x / 90, z / 90);
        double hw = 4.5 + 6.5 * (wf < 0 ? 0 : wf > 1 ? 1 : wf);
        double face = sstep(-hw, hw, d);
        double dropFrac = 0.85 * (1.0 - face) + 0.15 * (1.0 - sstep(-hw - 20.0, hw, d));
        double hangDecay = (0.35 + 0.65 * Math.exp(-Math.max(0.0, -dBack) / 140.0))
                         * (1.0 - sstep(200.0, 340.0, -dBack));
        double ledge = face > 0.0 && face < 1.0 ? 4.0 * face * (1.0 - face) * 1.6 * (0.5 + 0.5 * perlin(s ^ 0xFA33L, x / 26, z / 26)) : 0.0;
        double rawDrop = w * Math.max(0.0, FAULT_H * strike * dropFrac * hangDecay + ledge);
        return -Math.min(hAvail, rawDrop);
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

    /** C2 紧支集局部 Gabor 正断层主场：以全局缓存 Gabor 核并基于轻量板界距离 e1 梯度对齐走向，避开 Relief.node/MacroClimate 级联。 */
    private static double gaborFaultPrimary(long s, double wx, double wz) {
        State st = state();
        Memo m = memo(st);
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
                int slot = (((int) ix) * 31 + (int) iz) & 255;
                double cx, cz, nx, nz, phi;
                if (m.fgOk[slot] && m.fgk[slot] == key) {
                    cx = m.fgCx[slot]; cz = m.fgCz[slot];
                    nx = m.fgNx[slot]; nz = m.fgNz[slot];
                    phi = m.fgPhi[slot];
                } else {
                    FaultKernel fk = st.faultKernels.get(key);
                    if (fk == null || fk.seed != s) {
                        long h = hash(s ^ 0xFA17L, ix, iz);
                        double fcx = (ix + 0.25 + 0.50 * u01(hash(h, 1, 0))) * FAULT_GABOR_CELL;
                        double fcz = (iz + 0.25 + 0.50 * u01(hash(h, 2, 0))) * FAULT_GABOR_CELL;
                        double gx = MacroTerrain.plateBoundaryDist(fcx + 128.0, fcz) - MacroTerrain.plateBoundaryDist(fcx - 128.0, fcz);
                        double gz = MacroTerrain.plateBoundaryDist(fcx, fcz + 128.0) - MacroTerrain.plateBoundaryDist(fcx, fcz - 128.0);
                        double ang = Math.sqrt(gx * gx + gz * gz) > 8.0
                            ? Math.atan2(gz, gx)
                            : Math.PI * 2.0 * u01(hash(h, 3, 0));
                        ang += (u01(hash(h, 4, 0)) - 0.5) * 0.52;
                        double fnx = Math.cos(ang), fnz = Math.sin(ang);
                        double fphi = Math.PI * 2.0 * u01(hash(h, 5, 0));
                        fk = new FaultKernel(s, fcx, fcz, fnx, fnz, fphi);
                        if (st.faultKernels.size() > 48_000) st.faultKernels.clear();
                        FaultKernel prev = st.faultKernels.putIfAbsent(key, fk);
                        if (prev != null && prev.seed == s) fk = prev;
                    }
                    cx = fk.cx; cz = fk.cz; nx = fk.nx; nz = fk.nz; phi = fk.phi;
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

    /** 高原陡坎（严格净负向 <= 0）：克拉通内部保持原 Airy 高程，外侧剥蚀低地向下退缩。 */
    static double escarpment(long s, double x, double z, double crat, double arid, double h0) {
        return escarpment(s, x, z, crat, arid, geoAt(x, z, 8), h0);
    }

    static double escarpment(long s, double x, double z, double crat, double arid, double crust, double h0) {
        double cratEdge = sstep(0.02, 0.08, crat) * (1.0 - sstep(0.92, 0.98, crat)) * sstep(0.75, 0.82, crust);
        if (cratEdge <= 0.0) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double rel = cratContrastAt(x, z);
        double gate = cratEdge * (0.65 + 0.35 * arid) * sstep(ESC_REL_LO, ESC_REL_HI, rel);
        if (gate <= 1e-4) return 0.0;
        final double eps = 3.0;
        double f = escField(s, x, z, crat);
        double gx = (escField(s, x + eps, z, rawGeoAt(x + eps, z, 1)) - escField(s, x - eps, z, rawGeoAt(x - eps, z, 1))) / (2.0 * eps);
        double gz = (escField(s, x, z + eps, rawGeoAt(x, z + eps, 1)) - escField(s, x, z - eps, rawGeoAt(x, z - eps, 1))) / (2.0 * eps);
        double u = f / Math.max(0.45 * ESC_GRAD, Math.sqrt(gx * gx + gz * gz));
        double uBack = f / ESC_GRAD;
        if ((u >= 30.0 && uBack >= 30.0) || (u <= -440.0 && uBack <= -440.0)) return 0.0;
        double st = 0.5 + 1.4 * perlin(s ^ 0xE5D1L, x / 240, z / 240);
        double strike = 0.62 + 0.58 * (st < 0 ? 0 : st > 1 ? 1 : st);
        double wf = 0.5 + 1.5 * perlin(s ^ 0xE5D2L, x / 100, z / 100);
        double hw = 7.0 + 8.0 * (wf < 0 ? 0 : wf > 1 ? 1 : wf);
        double face = sstep(-hw, hw, u);
        double dropFrac = 0.85 * (1.0 - face) + 0.15 * (1.0 - sstep(-hw - 20.0, hw, u));
        double foreDecay = (0.35 + 0.65 * Math.exp(-Math.max(0.0, -uBack) / 220.0))
                         * (1.0 - sstep(260.0, 420.0, -uBack));
        double ledge = face > 0.0 && face < 1.0 ? 4.0 * face * (1.0 - face) * 2.0 * (0.5 + 0.5 * perlin(s ^ 0xE5D3L, x / 28, z / 28)) : 0.0;
        double effEscH = Math.min(ESC_H, rel * 1.15);
        double rawDrop = gate * Math.max(0.0, effEscH * strike * dropFrac * foreDecay + ledge);
        return -Math.min(hAvail, rawDrop);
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
        if (tx == 0.0 && tz == 0.0) return cratContrast(i, j);
        if (tx == 0.0) {
            double a = cratContrast(i, j), c = cratContrast(i, j + 1);
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = cratContrast(i, j), b = cratContrast(i + 1, j);
            return a + (b - a) * tx;
        }
        double a = cratContrast(i, j), b = cratContrast(i + 1, j), c = cratContrast(i, j + 1), d = cratContrast(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    static double cratContrast(int i, int j) {
        State st = state();
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        Double v = st.contr.get(key);
        if (v != null) return v;
        double[] g0 = rawGeoNode(i, j).g;
        double r = 0;
        // 只取克拉通自身轮廓形成的边缘：克拉通范围另乘"离板界 1200→2600 格"与"非造山带"渐变，这两段边缘平行于板界/造山带（近直线），
        // 地质上是朝活动带缓倾、不成崖（实测直段：弦 2192 km、偏离 0.06）
        double gate = sstep(0.01, 0.05, g0[1]) * (1.0 - sstep(0.95, 0.99, g0[1]))
                    * sstep(0.82, 0.90, g0[6]) * (1.0 - sstep(12.0, 22.0, g0[0])) * sstep(500.0, 750.0, Math.min(1e5, g0[7]));
        if (gate > 0.0) {
            double gx = rawGeoNode(i + 1, j).g[1] - rawGeoNode(i - 1, j).g[1];
            double gz = rawGeoNode(i, j + 1).g[1] - rawGeoNode(i, j - 1).g[1];
            double gl = Math.sqrt(gx * gx + gz * gz);
            if (gl > 1e-6) {
                double x = (double) i * GEO, z = (double) j * GEO;
                r = gate * (MacroTerrain.height(x + gx / gl * 400, z + gz / gl * 400) - MacroTerrain.height(x - gx / gl * 400, z - gz / gl * 400));
            }
        }
        if (st.contr.size() > 48_000) st.contr.clear();
        st.contr.put(key, r);
        return r;
    }

    static final double ESC_H = 34, ESC_GRAD = 0.0008;   // Wave 4H 内陆断崖高、克拉通值每格变化（换算格距）

    static final double GE_H = 52, GE_C = 0.655, GE_GRAD = 0.0005;   // Wave 4H 被动陆缘大断崖：崖高（格）、地壳值等值线、梯度换算

    /**
     * 0092 被动陆缘大断崖（南部非洲大断崖 / 德拉肯斯山、西高止山、巴西海岸山脉、澳大利亚东部大断崖）：抬升的被动大陆边缘被侵蚀后退，
     * 离海一两百格处一道平行海岸的连续陡崖，崖顶最高、背坡向内陆缓倾（崖顶 = 分水岭）。等值线取平滑地壳场（大尺度海岸的平行线，不随细碎海湾弯折），
     * 两级噪声让崖线弯曲带凹口；崖面 ~10 格、崖脚碎石坡、背坡 ~300 格降到 0（不抬高整个内陆）。
     * 只在被动陆缘（离板界 800→1800 渐起）、非造山带、非强沉积盆地、λ4000 区域场取约六成海岸。
     */
    /** 被动陆缘大断崖（严格净负向 <= 0）：内陆抬升高原保留 Airy 高程，向海一侧滨海低地向下剥蚀退缩（无伪造沿海山脊）。 */
    static double greatEscarpment(long s, double x, double z, double[] g, double h0) {
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double[] wu = greatEscarpmentLine(s, x, z, g);
        if (wu == null) return 0.0;
        double w = wu[0], u = wu[1], uBack = wu.length > 2 ? wu[2] : u;
        return greatEscarpmentProfile(s, x, z, hAvail, w, u, uBack);
    }

    private static double greatEscarpmentMacro(long s, double x, double z, double[] tg, double k, double hintVal, double h0) {
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double c = tg[6], e1 = Math.min(1e5, tg[7]);
        if (c < GE_C - 0.22) return 0.0;
        if (c - GE_C - (GE_RETREAT * k + GE_RETREAT_OFFSET) * GE_GRAD > 0.09) return 0.0;
        double mGe = Math.min(sstep(GE_C - 0.22, GE_C - 0.10, c),
            Math.min(Math.min(sstep(800, 1800, e1), 1.0 - sstep(30, 80, tg[0])),
                     Math.min(1.0 - sstep(0.5, 0.9, tg[2]), sstep(GE_HINT_LO, GE_HINT_HI, hintVal))));
        double w = sstep(0.0, 0.50, mGe);
        if (w <= 1e-4) return 0.0;
        final double eps = 3.0;
        double f = geField(s, x, z, c, k);
        double uBack = f / GE_GRAD;
        double cpx = MacroTerrain.crustValue(x + eps, z), cmx = MacroTerrain.crustValue(x - eps, z);
        double cpz = MacroTerrain.crustValue(x, z + eps), cmz = MacroTerrain.crustValue(x, z - eps);
        double gcx = (cpx - cmx) / (2.0 * eps);
        double gcz = (cpz - cmz) / (2.0 * eps);
        double maxGrad = Math.sqrt(gcx * gcx + gcz * gcz) + 0.008;
        if ((uBack >= 30.0 && f >= 25.0 * maxGrad) || (uBack <= -445.0 && f <= -440.0 * Math.max(0.45 * GE_GRAD, maxGrad))) {
            return 0.0;
        }
        double fpx = geField(s, x + eps, z, cpx, k);
        double fmx = geField(s, x - eps, z, cmx, k);
        double fpz = geField(s, x, z + eps, cpz, k);
        double fmz = geField(s, x, z - eps, cmz, k);
        double gx = (fpx - fmx) / (2.0 * eps);
        double gz = (fpz - fmz) / (2.0 * eps);
        double u = f / Math.max(0.45 * GE_GRAD, Math.sqrt(gx * gx + gz * gz));
        if ((u >= 25.0 && uBack >= 25.0) || (u <= -440.0 && uBack <= -440.0)) return 0.0;
        return greatEscarpmentProfile(s, x, z, hAvail, w, u, uBack);
    }

    private static double greatEscarpmentProfile(long s, double x, double z, double hAvail, double w, double u, double uBack) {
        double st = 0.5 + 1.4 * perlin(s ^ 0x6E61L, x / 280, z / 280);
        double strike = 0.55 + 0.65 * (st < 0 ? 0 : st > 1 ? 1 : st);
        double wf = 0.5 + 1.5 * perlin(s ^ 0x6E62L, x / 110, z / 110);
        double hw = 8.0 + 10.0 * (wf < 0 ? 0 : wf > 1 ? 1 : wf);
        double face = sstep(-hw, hw, u);
        double dropFrac = 0.85 * (1.0 - face) + 0.15 * (1.0 - sstep(-hw - 22.0, hw, u));
        double seaDecay = (0.40 + 0.60 * Math.exp(-Math.max(0.0, -uBack) / 280.0))
                        * (1.0 - sstep(260.0, 420.0, -uBack));
        double ledge = face > 0.0 && face < 1.0 ? 4.0 * face * (1.0 - face) * 2.0 * (0.5 + 0.5 * perlin(s ^ 0x6E63L, x / 32, z / 32)) : 0.0;
        double rawDrop = w * Math.max(0.0, GE_H * strike * dropFrac * seaDecay + ledge);
        return -Math.min(hAvail, rawDrop);
    }

    private static double hinterlandMacro(double x, double z, double c, double e1, double mtn) {
        double gate = sstep(GE_C - 0.25, GE_C - 0.16, c) * sstep(500.0, 750.0, Math.min(1e5, e1)) * (1.0 - sstep(80.0, 105.0, mtn));
        if (gate <= 0.0) return 0.0;
        double gx = MacroTerrain.crustValue(x + GEO, z) - MacroTerrain.crustValue(x - GEO, z);
        double gz = MacroTerrain.crustValue(x, z + GEO) - MacroTerrain.crustValue(x, z - GEO);
        double gl = Math.sqrt(gx * gx + gz * gz);
        if (gl <= 1e-6) return 0.0;
        double m = -1e9;
        for (double d : new double[] {300, 600, 900}) {
            m = Math.max(m, MacroTerrain.heightMacro(x + gx / gl * d, z + gz / gl * d));
        }
        return gate * Math.max(0.0, m - 63.0);
    }

    /** 大断崖门控权重与到崖线的有向距离 {w, u, uBack}（格，内陆为正）；不在退缩坡带 → null。 */
    static double[] greatEscarpmentLine(long s, double x, double z, double[] g) {
        double c = g[8], e1 = g[9];
        if (c < GE_C - 0.22) return null;
        if (c - GE_C - (GE_RETREAT * g[11] + GE_RETREAT_OFFSET) * GE_GRAD > 0.09) return null;
        double mGe = Math.min(sstep(GE_C - 0.22, GE_C - 0.10, c),
            Math.min(Math.min(sstep(800, 1800, e1), 1.0 - sstep(30, 80, g[0])),
                     Math.min(1.0 - sstep(0.5, 0.9, g[2]), sstep(GE_HINT_LO, GE_HINT_HI, hinterlandAt(x, z)))));
        double w = sstep(0.0, 0.50, mGe);
        if (w <= 1e-4) return null;
        final double eps = 3.0;
        double f = geField(s, x, z, g[8], g[11]);
        double uBack = f / GE_GRAD;
        Memo m = memo(state());
        double[] ckpx = m.geCkpx, ckmx = m.geCkmx, ckpz = m.geCkpz, ckmz = m.geCkmz;
        geoCrustAndK(x + eps, z, ckpx);
        geoCrustAndK(x - eps, z, ckmx);
        geoCrustAndK(x, z + eps, ckpz);
        geoCrustAndK(x, z - eps, ckmz);
        final double kScale = GE_RETREAT * GE_GRAD;
        double gcx = ((ckpx[0] - kScale * ckpx[1]) - (ckmx[0] - kScale * ckmx[1])) / (2.0 * eps);
        double gcz = ((ckpz[0] - kScale * ckpz[1]) - (ckmz[0] - kScale * ckmz[1])) / (2.0 * eps);
        double maxGrad = Math.sqrt(gcx * gcx + gcz * gcz) + 0.008;
        if ((uBack >= 30.0 && f >= 25.0 * maxGrad) || (uBack <= -445.0 && f <= -440.0 * Math.max(0.45 * GE_GRAD, maxGrad))) {
            return null;
        }
        double fpx = geField(s, x + eps, z, ckpx[0], ckpx[1]);
        double fmx = geField(s, x - eps, z, ckmx[0], ckmx[1]);
        double fpz = geField(s, x, z + eps, ckpz[0], ckpz[1]);
        double fmz = geField(s, x, z - eps, ckmz[0], ckmz[1]);
        double gx = (fpx - fmx) / (2.0 * eps);
        double gz = (fpz - fmz) / (2.0 * eps);
        double u = f / Math.max(0.45 * GE_GRAD, Math.sqrt(gx * gx + gz * gz));
        if ((u >= 25.0 && uBack >= 25.0) || (u <= -440.0 && uBack <= -440.0)) return null;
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
        if (tx == 0.0 && tz == 0.0) return hinterland(i, j);
        if (tx == 0.0) {
            double a = hinterland(i, j), c = hinterland(i, j + 1);
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = hinterland(i, j), b = hinterland(i + 1, j);
            return a + (b - a) * tx;
        }
        double a = hinterland(i, j), b = hinterland(i + 1, j), c = hinterland(i, j + 1), d = hinterland(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static double rawCrustAtNode(State st, int i, int j) {
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        RawGeo rg = st.rawGeo.get(key);
        if (rg != null) return rg.g[6];
        return MacroTerrain.crustValue((double) i * GEO, (double) j * GEO);
    }

    static double hinterland(int i, int j) {
        State st = state();
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        Double v = st.hint.get(key);
        if (v != null) return v;
        double[] g0 = rawGeoNode(i, j).g;
        double r = 0;
        double gate = sstep(GE_C - 0.25, GE_C - 0.16, g0[6]) * sstep(500.0, 750.0, Math.min(1e5, g0[7])) * (1.0 - sstep(80.0, 105.0, g0[0]));
        if (gate > 0.0) {
            double gx = rawCrustAtNode(st, i + 1, j) - rawCrustAtNode(st, i - 1, j);
            double gz = rawCrustAtNode(st, i, j + 1) - rawCrustAtNode(st, i, j - 1);
            double gl = Math.sqrt(gx * gx + gz * gz);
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
     * 供 {@code MountainFastScape} 粗节点复用的风成沙海（erg）屏蔽权重 ∈ [0, 1]（沙海内风沙掩埋初期细沟，抑制暴雨恶地下切）。
     */
    public static double aridErgMaskAt(double x, double z, double[] v) {
        if (v[5] <= 8.0 || v[6] >= 0.24 || v[0] >= 32.0) return 0.0;
        double erg = aridErgFactorWithGeo(MacroClimate.seed(), x, z, v);
        return sstep(8.0, 12.0, v[5])
            * sstep(0.24, 0.18, v[6])
            * (1.0 - sstep(24.0, 32.0, v[0]))
            * sstep(0.46, 0.62, erg);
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

    private static double duneReliefLazy(long s, double x, double z, double[] g, double h1, double fc, double inlandW) {
        double duneFade = Math.max(fc * sstep(65.5, 68.5, h1), inlandW * sstep(63.4, 64.5, h1));
        if (duneFade <= 0.0) return 0.0;
        double erg = aridErgFactorWithGeo(s, x, z, g);
        double ergW = sstep(0.42, 0.62, erg);
        if (ergW <= 0.0) return 0.0;
        double dryW = sstep(0.24, 0.10, g[6]) * sstep(8.0, 14.0, g[5]) * (1.0 - sstep(18.0, 32.0, g[0]));
        if (dryW <= 0.0) return 0.0;
        double badW = (h1 > 72.0 && g[14] > 0.50) ? badlandsW(s, x, z, g) : 0.0;
        if (badW >= 0.25) return 0.0;
        double tableW = (h1 > 72.0 && g[16] > 0.04) ? sstep(0.04, 0.25, tablelandGate(x, z)) : 0.0;
        if (tableW >= 1.0) return 0.0;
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

    private static double maxVolcFromRawGeo(double[] tg) {
        double hot = tg[9];
        double arcVolc = tg.length > 16 ? tg[16] : 0.0;
        double lipW = tg.length > 23 ? tg[23] : 0.0;
        double landLipW = tg.length > 28 ? tg[28] : 0.0;
        double v = Math.max(Math.max(hot, arcVolc), Math.max(0.85 * lipW, 0.85 * landLipW));
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }

    private static double maxKFromRawGeo(double[] tg) {
        double wVolc = maxVolcFromRawGeo(tg);
        double rem = 1.0 - wVolc;
        double sed = tg[2], fold = tg[10];
        double marineSed = tg.length > 17 ? tg[17] : sed;
        double foldEnv = tg.length > 19 ? tg[19] : Math.abs(fold);
        double accrW = tg.length > 20 ? tg[20] : 0.0;
        double sedMax = Math.max(0.0, Math.min(1.0, Math.max(Math.max(sed, marineSed), 0.55 * accrW)));
        double sedMin = Math.max(0.0, Math.min(1.0, Math.max(sed, 0.55 * accrW)));
        double wSedMax = rem * sedMax;
        double foldW = sstep(1.5, 8.0, Math.max(Math.abs(fold), foldEnv));
        double foldSignal = Math.max(foldW, 0.75 * accrW);
        double wFoldMax = rem * (1.0 - sedMin) * sstep(0.05, 0.85, foldSignal);
        double softMax = Math.min(1.0, wSedMax + 0.6 * wFoldMax + 0.4 * wVolc + 0.15 * rem);
        return Math.min(1.0, (0.25 + 0.75 * softMax) + 0.15);
    }

    private static double maxTempUpperBound(double z, double hLapseFloor, double hMax, double cellLatMargin) {
        if (!MacroClimate.isBound()) return 99.0;
        double lat01 = MacroClimate.latitude01(z);
        double lat01Warm = Math.max(0.0, lat01 - cellLatMargin);
        double g = MacroClimate.geoLat01(lat01Warm);
        double gHi = MacroClimate.geoLat01(Math.min(1.0, lat01 + 0.064 + cellLatMargin));
        double rossbyMax = (0.088 + 0.037 * sstep(0.48, 0.62, gHi)) * sstep(0.34, 0.50, gHi);
        double gMin = Math.max(0.0, g - rossbyMax);
        double tSeaMax = MacroClimate.ebmZonalTemp(gMin) + 7.8;
        double lapseMin = 0.143 * (0.86 + 0.22 * sstep(18.0, -8.0, tSeaMax));
        double platMax = hMax > 100.0 ? 3.4 : 0.0;
        return tSeaMax - lapseMin * Math.max(0.0, hLapseFloor - 63.0) + platMax + 5.6;
    }

    private static final class RawGeo {
        final double[] g;
        final double hNode;
        final int rawPreFlags;
        RawGeo(double[] g, double hNode, double z) {
            this.g = g;
            this.hNode = hNode;
            int rf = 0;
            if (g[5] > 1.5 || g[14] > 1.5) rf |= 1;
            if (g[1] > 0.01 && g[1] < 0.99 && g[6] > 0.78 && g[0] < 26.0 && g[7] > 450.0) rf |= 2;
            if (g[6] >= GE_C - 0.24 && g[6] <= GE_C + (GE_RETREAT * maxKFromRawGeo(g) + GE_RETREAT_OFFSET) * GE_GRAD + 0.11
                    && g[7] > 750.0 && g[0] < 85.0 && g[2] < 0.95) rf |= 4;
            double tempHi = maxTempUpperBound(z, Math.max(63.0, hNode), hNode, 0.0);
            if (hNode > KARST_FLOOR_MIN - 2.0 && g[0] < KARST_MTN_HI && g.length > 17 && g[17] > 0.20
                    && tempHi > KARST_T_LO - 0.1) rf |= 8;
            this.rawPreFlags = rf;
        }
    }

    private static final class FaultKernel {
        final long seed;
        final double cx, cz, nx, nz, phi;
        FaultKernel(long seed, double cx, double cz, double nx, double nz, double phi) {
            this.seed = seed;
            this.cx = cx; this.cz = cz;
            this.nx = nx; this.nz = nz;
            this.phi = phi;
        }
    }

    private static final class KarstFrame {
        final long seed;
        final double ox, oz, n1x, n1z, n2x, n2z, ph1x, ph1z, ph2x, ph2z;
        KarstFrame(long seed, double ox, double oz, double n1x, double n1z, double n2x, double n2z,
                   double ph1x, double ph1z, double ph2x, double ph2z) {
            this.seed = seed;
            this.ox = ox; this.oz = oz;
            this.n1x = n1x; this.n1z = n1z;
            this.n2x = n2x; this.n2z = n2z;
            this.ph1x = ph1x; this.ph1z = ph1z;
            this.ph2x = ph2x; this.ph2z = ph2z;
        }
    }

    private static final class State {
        final long worldEpoch, probeGen, cacheGen;
        final ConcurrentHashMap<Long, double[]> nodes = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, RawGeo> rawGeo = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, FaultKernel> faultKernels = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, KarstFrame> karstFrames = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> contr = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> hint = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> dissectNodes = new ConcurrentHashMap<>();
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
        final long[] dk = new long[4096];
        final double[] dv = new double[4096];
        final boolean[] dOk = new boolean[4096];
        final double[] gTec = new double[17];
        final double[] gBad = new double[17];
        final double[] gIns = new double[17];
        final double[] gKarst = new double[17];
        final double[] gPond = new double[17];
        final double[] gParts = new double[17];
        final double[] gStaticParts = new double[17];
        final double[] gCliff = new double[17];
        final double[] gOcean = new double[4];
        final double[] geCkpx = new double[2], geCkmx = new double[2], geCkpz = new double[2], geCkmz = new double[2];
        final double[] tp = new double[2];
        final double[] st2 = new double[2];
        final double[] kb = new double[2];
        final double[] kf3 = new double[3];
        final double[] fs4 = new double[4];
        final double[] fs7 = new double[7];
        final long[] qk = new long[64];
        final double[] qv = new double[64];
        final boolean[] qOk = new boolean[64];
        final long[] gh = new long[1024];
        final double[] gc = new double[1024];
        final double[] gs = new double[1024];
        final boolean[] gv = new boolean[1024];
        final long[] fgk = new long[256];
        final boolean[] fgOk = new boolean[256];
        final double[] fgCx = new double[256], fgCz = new double[256], fgNx = new double[256], fgNz = new double[256], fgPhi = new double[256];
        final long[] kfk = new long[64];
        final boolean[] kfOk = new boolean[64];
        final KarstFrame[] kfV = new KarstFrame[64];
        double preMinHNode = 63.0, preMaxHNode = 63.0;
        long fgSeed = 0L;
        long kfSeed = 0L;
        long epoch = 0L;
    }
    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    private static Memo memo(State st) {
        Memo m = MEMO.get();
        if (m.epoch != st.cacheGen) {
            java.util.Arrays.fill(m.v, null);
            java.util.Arrays.fill(m.rv, null);
            java.util.Arrays.fill(m.dOk, false);
            java.util.Arrays.fill(m.fgOk, false);
            java.util.Arrays.fill(m.kfOk, false);
            java.util.Arrays.fill(m.qOk, false);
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
            RawGeo created = new RawGeo(g, hNode, z);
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

    /** 读取共享 64 格节点沉积层理平缓起伏偏移（含真实构造背斜/向斜倾伏与穹隆拱曲）。 */
    public static double bedWarpAt(double x, double z) {
        return geoAt(x, z, 30);
    }

    /** 读取共享 64 格节点活动岩浆与热液动力学场 {hotOrArc, rift, backArcW, conv}（剔除冷古缝合线与冷古 LIP）。 */
    static void activeThermalInto(double x, double z, double[] out4) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = node(i, j);
            out4[0] = Math.max(a[36], a[38]);
            out4[1] = a[7];
            out4[2] = a[43];
            out4[3] = a[44];
            return;
        }
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        out4[0] = bilerpNode(Math.max(a[36], a[38]), Math.max(b[36], b[38]),
            Math.max(c[36], c[38]), Math.max(d[36], d[38]), tx, tz);
        out4[1] = bilerpNode(a[7], b[7], c[7], d[7], tx, tz);
        out4[2] = bilerpNode(a[43], b[43], c[43], d[43], tx, tz);
        out4[3] = bilerpNode(a[44], b[44], c[44], d[44], tx, tz);
    }

    private static double rawGeoAt(double x, double z, int rawIdx) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return rawGeoNode(i, j).g[rawIdx];
        if (tx == 0.0) {
            double a = rawGeoNode(i, j).g[rawIdx], c = rawGeoNode(i, j + 1).g[rawIdx];
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = rawGeoNode(i, j).g[rawIdx], b = rawGeoNode(i + 1, j).g[rawIdx];
            return a + (b - a) * tx;
        }
        double a = rawGeoNode(i, j).g[rawIdx], b = rawGeoNode(i + 1, j).g[rawIdx];
        double c = rawGeoNode(i, j + 1).g[rawIdx], d = rawGeoNode(i + 1, j + 1).g[rawIdx];
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static double geoAt(double x, double z, int idx) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return node(i, j)[idx];
        if (tx == 0.0) {
            double a = node(i, j)[idx], c = node(i, j + 1)[idx];
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = node(i, j)[idx], b = node(i + 1, j)[idx];
            return a + (b - a) * tx;
        }
        double a = node(i, j)[idx], b = node(i + 1, j)[idx], c = node(i, j + 1)[idx], d = node(i + 1, j + 1)[idx];
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static void geoCrustAndK(double x, double z, double[] out2) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) {
            double[] a = node(i, j);
            out2[0] = a[8];
            out2[1] = a[11];
            return;
        }
        if (tx == 0.0) {
            double[] a = node(i, j), c = node(i, j + 1);
            out2[0] = a[8] + (c[8] - a[8]) * tz;
            out2[1] = a[11] + (c[11] - a[11]) * tz;
            return;
        }
        if (tz == 0.0) {
            double[] a = node(i, j), b = node(i + 1, j);
            out2[0] = a[8] + (b[8] - a[8]) * tx;
            out2[1] = a[11] + (b[11] - a[11]) * tx;
            return;
        }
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
            if (hNode > 76.0 && q[Geology.U] > 6.0 && mtn < 65.0 && t > 4.0) {
                double activeV = Math.max(g[9], g.length > 16 ? g[16] : 0.0);
                double lipCool = Math.max(0.0, q[Geology.VOLC] - activeV);
                double aridSub = Math.max(q[Geology.SED], 0.72 * lipCool);
                double wArid = Math.min(sstep(0.15, 0.52, aridSub),
                    Math.min(Math.min(sstep(0.62, 0.86, q[Geology.ARID]), sstep(5.0, 12.0, t)),
                             Math.min(sstep(76.0, 102.0, hNode), sstep(6.0, 20.0, q[Geology.U]))));
                double capLith = Math.max(Math.max(q[Geology.SED], 0.72 * lipCool), Math.max(q[Geology.CARBONATE],
                    0.55 * crat * (1.0 - 0.60 * q[Geology.BASEMENT])));
                double wHumid = Math.min(
                    Math.min(sstep(0.35, 0.68, Math.max(crat, 0.85 * lipCool)), sstep(0.28, 0.62, capLith)),
                    Math.min(Math.min(1.0 - sstep(0.55, 0.80, q[Geology.ARID]), sstep(5.0, 13.0, t)),
                             Math.min(sstep(90.0, 120.0, hNode), sstep(12.0, 32.0, q[Geology.U]))));
                double structFlat = Math.min(1.0 - sstep(25.0, 65.0, mtn), 1.0 - sstep(0.18, 0.55, q[Geology.FOLDBELT]));
                tablePreW = Math.min(Math.max(wArid, wHumid), structFlat);
            }
            double foldDipW = q[Geology.FOLDBELT] * (1.0 - 0.5 * q[Geology.VOLC]);
            // 真实局部褶皱倾伏：直接耦合 MacroTerrain 沿板块走向的背斜/向斜褶皱波 g[10]（背斜核部上拱出露老岩层，向斜槽部下凹），平滑限幅保倾角梯度 <= 0.40
            double foldWave = 24.0 * Math.tanh(-g[10] / 14.0);
            double dipMod = foldDipW > 1e-4 ? 8.0 * fbm(s ^ 0x57A7D1L, x, z, 640.0, 2, 0.5) : 0.0;
            double domeArch = Math.min(48.0, 0.35 * Math.max(0.0, g[12]) + 0.12 * Math.max(0.0, mtn));
            double bedWarp = 6.0 * fbm(s ^ 0x57A7A1L, x, z, 420.0, 2, 0.5)
                           + 2.0 * fbm(s ^ 0x57A7A2L, x, z, 210.0, 1, 0.5)
                           + (0.35 + 0.65 * foldDipW) * foldWave
                           + foldDipW * dipMod
                           - domeArch;
            double backArcW = g.length > 21 ? g[21] : 0.0;
            double convW = g[11];
            int bKind = (int) Math.round(g[8]);
            double ridgeW = (bKind == 2) ? sstep(480.0, 140.0, g[7]) : 0.0;
            double trenchW = (bKind == 1 || bKind == 7) ? sstep(520.0, 180.0, g[7]) : 0.0;
            int denudFlags = 0;
            if (br > 1.5 || g[14] > 1.5) denudFlags |= 1;
            if (crat > 0.01 && crat < 0.99) denudFlags |= 2;
            if (g[6] >= GE_C - 0.24 && g[6] <= GE_C + 0.30 && g[7] > 750.0 && mtn < 85.0 && sed < 0.95) denudFlags |= 4;
            if (q[Geology.CARBONATE] > KARST_CARB_LO * 0.8 && p > KARST_P_LO * 0.8 && t > KARST_T_LO - 1.0 && mtn < KARST_MTN_HI) denudFlags |= 8;
            if (crat > 0.15 && q[Geology.BASEMENT] > 0.22 && t > 10.0 && mtn < 52.0 && hNode > 66.0) denudFlags |= 16;
            if (tablePreW > 1e-4 || (q[Geology.ARID] > 0.42 && t > 3.2 && mtn < 85.0 && (sed > 0.03 || crat > 0.04))) denudFlags |= 32;
            v = new double[] {mtn, crat, sed, hill, br, t, p, g[14], g[6], Math.min(1e5, g[7]),
                q[Geology.U], q[Geology.K], q[Geology.BASEMENT], q[Geology.SOFT], q[Geology.ARID], q[Geology.CARBONATE],
                q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], q[8], q[9], q[10], q[11], hNode, tablePreW, bedWarp,
                ridgeW, trenchW, g[17],
                g[4], Math.min(1e5, g[7]), g[9], g[10], g.length > 16 ? g[16] : 0.0, g.length > 18 ? g[18] : 0.0, g.length > 19 ? g[19] : Math.abs(g[10]), q[Geology.VOLC], (double) denudFlags,
                backArcW, convW};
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
