package com.wegener.hydro;

/**
 * 0123 水系统一 + 完整 Manning 明渠连续性定律：河流与小溪共用的"流量、坡度、糙率、岩性/沙/植被 → 宽、深"定律。
 *
 * <p>基础幂律（Leopold–Maddock 低底宽尺度代理）：半宽 {@code HW0 + HWK·q^HWE}（1.4 + 3.45·q^0.48），
 * 均深 {@code baseMeanDepth(q)}（1.15 + 0.62·q^0.30，带大河缓封顶），经完整 Manning 明渠连续性
 * {@code Q = (1/n) · W · D̄^(5/3) · S_eff^(1/2)} 调制（{@code α=0.25, β=0.15, α + 5/3·β = 0.50}），
 * 并由岩性/产沙/植被共同控制宽深比 {@code r_W}（严格保持 {@code W · D̄^(5/3)} 不变）。</p>
 *
 * <p>流量单位同 MacroHydro：q = Σ 上游产流（格²当量）。小溪的上游面积按 Hack 定律由上游河长反推：
 * L(km) = 1.4·A(km²)^0.6，1 格 ≈ 0.83 km。</p>
 */
public final class Discharge {
    private Discharge() {}

    public static final double HW0 = 1.4, HWK = 3.45, HWE = 0.48;
    public static final double D0 = 1.15, DK = 0.62, DE = 0.30;
    public static final double S_REF = 0.008, S_MIN = 0.0015, S_MAX = 0.06;
    public static final double N_REF = 0.035, N_MIN = 0.022, N_MAX = 0.060;
    public static final double MANNING_ALPHA = 0.25, MANNING_BETA = 0.15;
    public static final double THALWEG_MULT = 1.54; // 与 Drainage.carveBed 抛物槽 (1 - u^1.85) 截面积守恒：D_max / D̄ = (1.85+1)/1.85 ≈ 1.5405
    public static final double RW_MIN = 0.72, RW_MAX = 1.38;
    static final double KM_PER_BLOCK = 0.83, HACK_C = 1.4, HACK_E = 0.6, Q_AREA = 256.0 * 256.0;

    public static double halfWidth(double q) {
        return HW0 + HWK * Math.pow(Math.max(0.0, q), HWE);
    }

    public static double baseMeanDepth(double q) {
        double raw = D0 + DK * Math.pow(Math.max(0.0, q), DE);
        return raw <= 4.2 ? raw : 4.2 + 2.8 * (raw - 4.2) / (2.8 + (raw - 4.2));
    }

    public static double depth(double q) {
        return thalwegDepth(baseMeanDepth(q));
    }

    public static double effectiveSlope(double slope) {
        return Math.max(S_MIN, Math.min(S_MAX, Math.hypot(Math.max(0.0, slope), S_MIN)));
    }

    public static double bedRoughness(double slope, double rockHard, double wetlandW, double q) {
        double rh = clamp01(rockHard);
        double wet = clamp01(wetlandW);
        double coarseW = Math.max(sstep01((slope - 0.004) / 0.036), 0.55 * rh * sstep01((slope - 0.002) / 0.015));
        double nBed = N_MIN + 0.033 * coarseW;
        double smallCh = 1.0 - sstep01((q - 8.0) / 32.0);
        return Math.min(N_MAX, nBed + (N_MAX - nBed) * wet * (0.25 + 0.75 * smallCh));
    }

    public static double aspectRatioRW(double rockHard, double sedFlux, double vegCohesion) {
        double rRock = 1.15 - 0.37 * clamp01(rockHard);
        double rSed = 0.88 + 0.28 * sstep01((sedFlux - 6.0) / 74.0);
        double rVeg = 1.12 - 0.22 * clamp01(vegCohesion);
        return Math.max(RW_MIN, Math.min(RW_MAX, rRock * rSed * rVeg));
    }

    public static double manningScaleM(double slope, double n) {
        double nc = Math.max(N_MIN, Math.min(N_MAX, n));
        return (nc / N_REF) * Math.sqrt(S_REF / effectiveSlope(slope));
    }

    public static double manningHalfWidth(double q, double slope, double n, double rW) {
        double rc = Math.max(RW_MIN, Math.min(RW_MAX, rW));
        return halfWidth(q) * Math.sqrt(manningScaleM(slope, n)) * rc;
    }

    public static double manningMeanDepth(double q, double slope, double n, double rW) {
        double rc = Math.max(RW_MIN, Math.min(RW_MAX, rW));
        return baseMeanDepth(q) * Math.pow(manningScaleM(slope, n), 2.0 * MANNING_BETA) * Math.pow(rc, -0.6);
    }

    public static void manningWidthAndMeanDepth(double q, double slope, double n, double rW, double[] out2) {
        double rc = Math.max(RW_MIN, Math.min(RW_MAX, rW));
        double m = manningScaleM(slope, n);
        out2[0] = halfWidth(q) * Math.sqrt(m) * rc;
        out2[1] = baseMeanDepth(q) * Math.pow(m, 2.0 * MANNING_BETA) * Math.pow(rc, -0.6);
    }

    public static double thalwegDepth(double meanDepth) {
        return THALWEG_MULT * Math.max(0.5, meanDepth);
    }

    /** 上游河长（格）与降水 → 流量（Hack 定律反推上游面积）。 */
    public static double fromLength(double lenBlocks, double precip) {
        double lkm = KM_PER_BLOCK * Math.max(0, lenBlocks);
        double akm2 = Math.pow(lkm / HACK_C, 1 / HACK_E);
        return Math.max(0, precip) * akm2 / (KM_PER_BLOCK * KM_PER_BLOCK) / Q_AREA;
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double sstep01(double t) {
        double c = clamp01(t);
        return c * c * (3.0 - 2.0 * c);
    }
}
