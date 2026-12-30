package com.wegener.climate;

import com.wegener.util.GeoMath;

/**
 * 纯 Java 物理分带植被季相着色数学（零 {@code net.minecraft.*} 依赖，供客户端草色/叶色处理器与离线单测共用）。
 *
 * <p>严格按生态功能群分化，拒绝全图统一染橘黄：
 * <ul>
 *   <li><b>温带落叶阔叶（白桦/橡/深色橡）</b>：升温春嫩绿 → 盛夏本色 → 降温秋转金桦/琥珀/锈红织锦 → 深冬枯褐；</li>
 *   <li><b>热带稀树草原 / 温带干草原 / 地中海区</b>：随当地瞬时旱雨季降水摆动枯黄与返绿；</li>
 *   <li><b>常绿针叶（云杉/红杉）与热带雨林</b>：全年常绿，仅保留极克制的春梢/冬深松色微调；</li>
 *   <li><b>极地冻原</b>：短暂暖夏微返橄榄绿、夏末秋转丹红褐。</li>
 * </ul></p>
 */
public final class WegenerSeasonColors {
    private WegenerSeasonColors() {}

    /** 局部季相物候因子打包数组索引：{springW, autumnW, winterW, dryW, wetW}。 */
    public static final int IDX_SPRING = 0;
    public static final int IDX_AUTUMN = 1;
    public static final int IDX_WINTER = 2;
    public static final int IDX_DRY = 3;
    public static final int IDX_WET = 4;

    private static final ThreadLocal<double[]> LC_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);
    private static final ThreadLocal<double[]> PHENO_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    /** 纯数学物候权重计算（零世界绑定依赖，可直接单元测试）。 */
    public static void computePhenologyWeights(double tMean, double amp, double pSumMm, double pWinMm,
                                               double cont, double hemBlend, double northYearFrac,
                                               double[] out5) {
        double wave = WegenerSeasonMath.thermalWave(northYearFrac, hemBlend, cont);
        double trend = WegenerSeasonMath.thermalTrend(northYearFrac, hemBlend, cont);
        double tInst = tMean + amp * wave;
        double pInstMm = WegenerSeasonMath.instantPrecipMm(pSumMm, pWinMm, northYearFrac, hemBlend);
        double pMeanMm = 0.5 * (pSumMm + pWinMm);

        // 温带明显季节起伏权重（赤道低振幅与纯热带高年均温平滑归零）
        double ampW = GeoMath.sstep01((amp - 3.2) / 5.2);
        double notTropical = GeoMath.sstep01((21.0 - tMean) / 4.8);
        double decW = ampW * notTropical;

        double springW = decW
            * GeoMath.sstep01(trend / 0.42)
            * (1.0 - GeoMath.sstep01((Math.abs(wave + 0.08) - 0.14) / 0.48));
        double autumnW = decW
            * GeoMath.sstep01(-trend / 0.36)
            * (1.0 - GeoMath.sstep01((Math.abs(wave + 0.16) - 0.18) / 0.48));
        double winterW = decW
            * GeoMath.sstep01((-wave - 0.38) / 0.44)
            * GeoMath.sstep01((4.5 - tInst) / 5.8);

        // 干湿季草原/地中海草色摆动（真荒漠 pMean < 110 保持原貌，湿润常雨带不强旱化）
        double dryW = GeoMath.sstep01((320.0 - pInstMm) / 210.0)
            * GeoMath.sstep01((pMeanMm - 110.0) / 140.0);
        double wetW = GeoMath.sstep01((pInstMm - Math.max(380.0, pMeanMm * 1.12)) / 260.0)
            * GeoMath.sstep01((1050.0 - pMeanMm) / 480.0);

        out5[IDX_SPRING] = GeoMath.clamp01(springW);
        out5[IDX_AUTUMN] = GeoMath.clamp01(autumnW);
        out5[IDX_WINTER] = GeoMath.clamp01(winterW);
        out5[IDX_DRY] = GeoMath.clamp01(dryW);
        out5[IDX_WET] = GeoMath.clamp01(wetW);
    }

    /** 基于绑定世界坐标计算物候权重；未绑定时清零返回 false。 */
    public static boolean samplePhenologyAt(double x, double y, double z, double northYearFrac, double[] out5) {
        if (!MacroClimate.isBound()) {
            for (int i = 0; i < 5; i++) out5[i] = 0.0;
            return false;
        }
        double[] lc = LC_SCRATCH.get();
        MacroClimate.localClimateAt(x, z, y, lc);
        double cont = MacroClimate.continentality(x, z);
        double hem = MacroClimate.hemisphereBlend(z);
        computePhenologyWeights(lc[0], lc[2], lc[3], lc[4], cont, hem, northYearFrac, out5);
        return true;
    }

    /** 群系草地季相着色（含温带四季、热带/地中海旱雨季与冻原三季微调）。 */
    public static int tintGrass(int baseRgb, double x, double y, double z, double northYearFrac, boolean isTundra) {
        double[] ph = PHENO_SCRATCH.get();
        if (!samplePhenologyAt(x, y, z, northYearFrac, ph)) return baseRgb;
        return tintGrassFromWeights(baseRgb, ph, isTundra);
    }

    public static int tintGrassFromWeights(int baseRgb, double[] ph, boolean isTundra) {
        int col = baseRgb & 0xFFFFFF;
        if (isTundra) {
            // 极地冻原：暖夏略显苔藓橄榄绿，秋转丹红褐，严冬淡灰褐
            double summerW = Math.max(0.0, 1.0 - ph[IDX_AUTUMN] - ph[IDX_WINTER] - ph[IDX_SPRING] * 0.5);
            col = lerpRgb(col, 0x738548, summerW * 0.24);
            col = lerpRgb(col, 0x8F492C, ph[IDX_AUTUMN] * 0.42);
            col = lerpRgb(col, 0x787264, ph[IDX_WINTER] * 0.45);
            return col;
        }
        col = lerpRgb(col, 0x6AA33B, ph[IDX_WET] * 0.52);
        col = lerpRgb(col, 0xC2A756, ph[IDX_DRY] * 0.58);
        col = lerpRgb(col, 0x85C752, ph[IDX_SPRING] * 0.28);
        col = lerpRgb(col, 0xA88D44, ph[IDX_AUTUMN] * 0.46);
        col = lerpRgb(col, 0x7B7358, ph[IDX_WINTER] * 0.62);
        return col;
    }

    /** 白桦林叶色（标志性金黄秋冠 + 斑块层次微变）。 */
    public static int tintBirchLeaves(int baseRgb, double x, double y, double z, double northYearFrac) {
        double[] ph = PHENO_SCRATCH.get();
        if (!samplePhenologyAt(x, y, z, northYearFrac, ph)) return baseRgb;
        double patch = spatialPatch01(x, z, 18.0, 0xB18C1L);
        return tintBirchFromWeights(baseRgb, ph, patch);
    }

    public static int tintBirchFromWeights(int baseRgb, double[] ph, double patch01) {
        int col = baseRgb & 0xFFFFFF;
        int autumnGold = lerpRgb(0xD89B24, 0xECC63A, patch01);
        col = lerpRgb(col, 0x97C95B, ph[IDX_SPRING] * 0.30);
        col = lerpRgb(col, autumnGold, ph[IDX_AUTUMN] * 0.86);
        col = lerpRgb(col, 0x8D7A52, ph[IDX_WINTER] * 0.65);
        return col;
    }

    /** 橡树与深色橡树落叶林叶色（按树冠斑块自然交织金黄、琥珀橙与枫叶锈红）。 */
    public static int tintDeciduousLeaves(int baseRgb, double x, double y, double z, double northYearFrac, boolean darkOak) {
        double[] ph = PHENO_SCRATCH.get();
        if (!samplePhenologyAt(x, y, z, northYearFrac, ph)) return baseRgb;
        double patch = spatialPatch01(x, z, 20.0, darkOak ? 0xDA4C1L : 0x0A1C1L);
        return tintDeciduousFromWeights(baseRgb, ph, patch, darkOak);
    }

    public static int tintDeciduousFromWeights(int baseRgb, double[] ph, double patch01, boolean darkOak) {
        int col = baseRgb & 0xFFFFFF;
        int autumnCol;
        if (patch01 < 0.40) {
            autumnCol = lerpRgb(0xB54222, 0xCE6D24, patch01 / 0.40); // 锈红 -> 琥珀橙
        } else {
            autumnCol = lerpRgb(0xCE6D24, 0xD69E2B, (patch01 - 0.40) / 0.60); // 琥珀橙 -> 暖金黄
        }
        if (darkOak) {
            autumnCol = lerpRgb(autumnCol, 0x8F3B1F, 0.30);
        }
        col = lerpRgb(col, darkOak ? 0x6AA340 : 0x8AC74F, ph[IDX_SPRING] * 0.25);
        col = lerpRgb(col, autumnCol, ph[IDX_AUTUMN] * (darkOak ? 0.72 : 0.82));
        col = lerpRgb(col, darkOak ? 0x66503A : 0x7D6144, ph[IDX_WINTER] * (darkOak ? 0.56 : 0.64));
        return col;
    }

    /** 云杉与温带红杉常绿针叶（全年常绿，绝不染秋橘，仅春梢微亮、深冬冷松微暗）。 */
    public static int tintEvergreenLeaves(int baseRgb, double x, double y, double z, double northYearFrac) {
        double[] ph = PHENO_SCRATCH.get();
        if (!samplePhenologyAt(x, y, z, northYearFrac, ph)) return baseRgb;
        return tintEvergreenFromWeights(baseRgb, ph);
    }

    public static int tintEvergreenFromWeights(int baseRgb, double[] ph) {
        int col = baseRgb & 0xFFFFFF;
        col = lerpRgb(col, 0x6A965B, ph[IDX_SPRING] * 0.12);
        col = lerpRgb(col, 0x486454, ph[IDX_WINTER] * 0.16);
        return col;
    }

    /** 金合欢叶色（热带稀树草原旱雨季枯绿交替）。 */
    public static int tintSavannaLeaves(int baseRgb, double x, double y, double z, double northYearFrac) {
        double[] ph = PHENO_SCRATCH.get();
        if (!samplePhenologyAt(x, y, z, northYearFrac, ph)) return baseRgb;
        int col = baseRgb & 0xFFFFFF;
        col = lerpRgb(col, 0x6BA038, ph[IDX_WET] * 0.48);
        col = lerpRgb(col, 0xB2A155, ph[IDX_DRY] * 0.48);
        return col;
    }

    /** 返回当前气候与位置对应的冬季寒雾强度 ∈ [0, 1]（低温覆雪区轻柔显现，极高山巅渐隐保通透）。 */
    public static double winterFogTargetWeight(double tInst, double y) {
        double coldW = GeoMath.sstep01((-1.5 - tInst) / 9.5);
        double altFade = 1.0 - GeoMath.sstep01((y - 210.0) / 85.0);
        return GeoMath.clamp01(coldW * altFade);
    }

    private static double spatialPatch01(double x, double z, double wl, long salt) {
        double sx = x / wl, sz = z / wl;
        int ix = (int) Math.floor(sx), iz = (int) Math.floor(sz);
        double fx = sx - ix, fz = sz - iz;
        double ux = fx * fx * (3.0 - 2.0 * fx);
        double uz = fz * fz * (3.0 - 2.0 * fz);
        double v00 = GeoMath.hash01(salt, ix, iz);
        double v10 = GeoMath.hash01(salt, ix + 1, iz);
        double v01 = GeoMath.hash01(salt, ix, iz + 1);
        double v11 = GeoMath.hash01(salt, ix + 1, iz + 1);
        double a = v00 + (v10 - v00) * ux;
        double b = v01 + (v11 - v01) * ux;
        return GeoMath.clamp01(a + (b - a) * uz);
    }

    public static int lerpRgb(int c0, int c1, double t) {
        t = GeoMath.clamp01(t);
        int r0 = (c0 >>> 16) & 0xFF, g0 = (c0 >>> 8) & 0xFF, b0 = c0 & 0xFF;
        int r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int r = (int) Math.round(r0 + (r1 - r0) * t);
        int g = (int) Math.round(g0 + (g1 - g0) * t);
        int b = (int) Math.round(b0 + (b1 - b0) * t);
        return (r << 16) | (g << 8) | b;
    }
}
