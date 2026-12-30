package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.util.HashKeys;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Exner 沉积填方协作者：山麓冲积扇、入海三角洲扇（含 O'Brien 分汊潮沟与统一河口索引）、
 * 入湖三角洲与河口展宽水道压帽 {@link #mouthCap}（从 {@link MacroErosion} 拆出）。
 */
final class AlluvialDeposit {
    private AlluvialDeposit() {}

    static final double FAN_STEEP = 12.0;
    static final double FAN_R0 = 120.0, FAN_RQ = 30.0;
    static final double FAN_LIP = 8.0;
    static final double FAN_SLOPE_FRAC = 0.5;
    static final double FAN_SLOPE_MIN = 0.02, FAN_SLOPE_MAX = 0.05;
    static final double DELTA_R0 = 592.0, DELTA_RQ = 25.0;
    static final double DELTA_SLOPE = 0.005;
    static final double DELTA_BAND = 24, DELTA_LAND_DEPTH = 3;
    static final double DELTA_LAND_TOP = 0.7, DELTA_LAND_R0 = 60, DELTA_LAND_RQ = 12;
    static final double MFAN_Q = 4, MFAN_R0 = 30, MFAN_RQ = 14, MFAN_TOP = 0.8;
    static final double DELTA_SUB = 1.5;
    static final double DELTA_MAX_DEPTH = 20.0;
    static final double MAX_SED_SCALE = 1.40;
    private static final double[][] NO_DEP_CELLS = new double[0][];

    private static final class State {
        final long epoch;
        final ConcurrentHashMap<Long, List<double[]>> fans = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, List<double[]>> lakeDeltas = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[][]> depCells = new ConcurrentHashMap<>();

        State(long epoch) {
            this.epoch = epoch;
        }
    }

    private static final class DepMemo {
        long epoch = -1L;
        int lastDepCx = Integer.MIN_VALUE, lastDepCz = Integer.MIN_VALUE;
        double[][] lastDepArr = null;
        int lastFansCx = Integer.MIN_VALUE, lastFansCz = Integer.MIN_VALUE;
        List<double[]> lastFansArr = null;
        int lastLakeDCx = Integer.MIN_VALUE, lastLakeDCz = Integer.MIN_VALUE;
        List<double[]> lastLakeDArr = null;
    }

    private static volatile State STATE = new State(0L);
    private static final ThreadLocal<DepMemo> DEP_MEMO = ThreadLocal.withInitial(DepMemo::new);

    static void resetEpoch(long epoch) {
        STATE = new State(epoch);
    }

    private static DepMemo depMemo(State st) {
        DepMemo m = DEP_MEMO.get();
        if (m.epoch != st.epoch) {
            m.lastDepCx = Integer.MIN_VALUE;
            m.lastDepCz = Integer.MIN_VALUE;
            m.lastDepArr = null;
            m.lastFansCx = Integer.MIN_VALUE;
            m.lastFansCz = Integer.MIN_VALUE;
            m.lastFansArr = null;
            m.lastLakeDCx = Integer.MIN_VALUE;
            m.lastLakeDCz = Integer.MIN_VALUE;
            m.lastLakeDArr = null;
            m.epoch = st.epoch;
        }
        return m;
    }

    /** 三角洲穿扇主水道展宽半宽（{@code deposit}、{@code mouthCap} 与 {@code inDeltaWaterwayBuffer} 共用同一口径；已移除与 Savenije 喇叭口重复连乘的双重展宽）。 */
    private static double deltaMouthHalfWidth(double hw0, double fr, double uSea, double seaW, double estW) {
        double widthDamp = 0.30 + 0.70 / (1.0 + Math.pow(Math.max(0.0, hw0) / 28.0, 1.5));
        // hw0 已包含 MacroHydro Piece.mouthFlareAt 的 Savenije 指数展宽，此处仅作离岸射流外缘的温和扩散（不二次倍乘）
        double flare = 1.0 + (0.28 + 0.32 * estW) * widthDamp * MacroErosion.sstep(0.32, 1.0, uSea) * seaW;
        double rawHw = hw0 * flare;
        double maxHw = Math.max(hw0 * 1.20, (0.34 + 0.14 * estW) * fr);
        return Math.min(rawHw, maxHw);
    }

    /** 求三角洲扇内点相对穿扇主水道的有效几何 {@code {dEff, hw0Eff, jetWeight, isJetExt}}（无命中返回 {@code null}；离岸延长段在 0.55·fr 内平顺淡出，避免硬拉笔直运河切穿外扇）。 */
    private static double[] deltaChannelGeom(double[] mo, double[] prof, double x, double z,
                                             double al, double seaW, double preBedOrNaN) {
        boolean hasProf = prof != null && prof[4] < 0.5;
        double dProf = hasProf ? prof[0] : Double.POSITIVE_INFINITY;
        double hwProf = hasProf ? Math.max(1.5, prof[1]) : 0.0;
        if (mo.length >= 12 && al > 0.0 && seaW > 1e-4) {
            double ex = mo[7], ez = mo[8], tx = mo[9], tz = mo[10], endHw = Math.max(1.5, mo[11]);
            double s = (x - ex) * tx + (z - ez) * tz;
            double fr = fanRadius(mo[4], mo.length > 5 ? mo[5] : 1.0);
            if (s > 0.0 && s < 0.65 * fr) {
                double dPerp = Math.abs(-(x - ex) * tz + (z - ez) * tx);
                if (!hasProf || dPerp < dProf) {
                    double preBed = Double.isNaN(preBedOrNaN) ? MacroHydro.finalHeight(x, z) : preBedOrNaN;
                    double jetW = (1.0 - MacroErosion.sstep(61.2, 62.0, preBed))
                        * (1.0 - MacroErosion.sstep(0.18 * fr, 0.65 * fr, s));
                    if (jetW > 1e-4) {
                        return new double[]{dPerp, endHw, jetW, 1.0};
                    }
                }
            }
        }
        return hasProf ? new double[]{dProf, hwProf, 1.0, 0.0} : null;
    }

    /**
     * Leuven et al. (2016) 潮汐/波浪河口沙坝模态统一几何评估（{@code deposit}、{@code mouthCap} 与 {@code inDeltaWaterwayBuffer} 单一真相，彻底消灭三处脱节与裙边削毁）：
     * 返回 {@code {uBarMin, emergent(0=水下浅滩沙脊, 1=露水梭形洲岛), barSurf}}；无命中返回 {@code null}。
     */
    private static double[] evalEstuarineBar(double[] mo, double[] prof, double x, double z) {
        double sedFluxM = mo.length > 12 ? mo[12] : 0.0;
        double estWm = mo.length > 6 ? mo[6] : 0.0;
        if (sedFluxM < 12.0 || mo[4] < 24.0 || estWm < 0.26) return null;
        double mx = mo.length > 8 ? mo[7] : mo[0];
        double mz = mo.length > 8 ? mo[8] : mo[1];
        double tx = mo.length > 10 ? mo[9] : mo[2];
        double tz = mo.length > 10 ? mo[10] : mo[3];
        double hwEnd = mo.length > 11 ? mo[11] : com.wegener.hydro.Discharge.halfWidth(mo[4]);
        double hwRef = (prof != null && prof[4] < 0.5) ? Math.max(hwEnd, prof[1]) : hwEnd;
        if (hwRef < 16.0) return null;
        double scale = mo.length > 5 ? mo[5] : 1.0;
        double fr = fanRadius(mo[4], scale);
        double eAl = (x - mx) * tx + (z - mz) * tz;
        double eAc = -(x - mx) * tz + (z - mz) * tx;
        if (eAl < -1.15 * fr || eAl > 1.25 * fr || Math.abs(eAc) > 1.25 * hwRef) return null;

        // Leuven 2016 模态门槛：仅宽展大河口（hwRef >= 26，露水岛宽 >= 11 格、长宽比 L/W ∈ [3.2, 4.2]）形成露水梭形洲岛；
        // 中等宽河口（16 <= hwRef < 26）处于水下浅滩模态（barSurf <= 61.2），绝不长出细针状木签。
        double emergentW = MacroErosion.sstep(25.0, 31.0, hwRef);
        double sedBarW = MacroErosion.sstep(12.0, 52.0, sedFluxM);
        double ph = Math.sin(mx * 0.0031 + mz * 0.0027);
        double bHw0 = Math.max(5.5, Math.min(16.0, 0.23 * hwRef));
        double bHl0 = 3.4 * bHw0; // 严格满足自然流线型长宽比 L/W = 3.4（杜绝 30:1 细针）
        double al0 = -0.32 * hwRef + 0.14 * fr;
        double ac0 = 0.06 * ph * hwRef;
        int nBars = hwRef >= 36.0 ? 3 : 1;

        double bestU = 999.0;
        double bestSurf = Double.NEGATIVE_INFINITY;
        for (int bi = 0; bi < nBars; bi++) {
            double cAl, cAc, bHw, bHl;
            if (bi == 0) {
                cAl = al0; cAc = ac0; bHw = bHw0; bHl = bHl0;
            } else if (bi == 1) {
                bHw = Math.max(5.2, Math.min(11.5, 0.16 * hwRef));
                bHl = 3.2 * bHw;
                cAl = al0 - 1.15 * bHl0;
                cAc = (ph >= 0.0 ? 1.0 : -1.0) * 0.46 * hwRef;
            } else {
                bHw = Math.max(5.5, Math.min(12.0, 0.17 * hwRef));
                bHl = 3.3 * bHw;
                cAl = al0 + 0.90 * bHl0;
                cAc = (ph >= 0.0 ? -1.0 : 1.0) * 0.46 * hwRef;
            }
            // 纯流体力学梭形/泪滴轮廓（无装饰噪声）：上游迎水端钝圆（du < 0），下游尾流端平顺收尖（du > 0）
            double du = (eAl - cAl) / Math.max(1.0, bHl);
            if (Math.abs(du) >= 1.35) continue;
            double widthProfile = du <= 0.0
                ? Math.sqrt(Math.max(0.0, 1.0 - du * du * 0.85))
                : Math.pow(Math.max(0.0, 1.0 - Math.min(1.0, du)), 0.72) * (1.0 + 0.28 * Math.min(1.0, du));
            double effHw = Math.max(0.6, bHw * Math.max(0.08, widthProfile));
            double dv = (eAc - cAc) / effHw;
            double uBar = Math.sqrt(du * du + dv * dv * (du <= 0.0 ? 0.55 : 0.75));
            if (uBar >= 1.25) continue;
            double crest = emergentW > 0.01
                ? (61.2 + (2.35 + 1.05 * sedBarW) * emergentW)
                : (60.6 + 0.65 * sedBarW);
            double barSurf;
            if (uBar < 0.85) {
                double q = uBar / 0.85;
                barSurf = 63.0 * emergentW + 60.4 * (1.0 - emergentW)
                    + Math.max(0.0, crest - (63.0 * emergentW + 60.4 * (1.0 - emergentW))) * (1.0 - q * q);
            } else {
                double rimH = 63.0 * emergentW + 60.4 * (1.0 - emergentW);
                barSurf = rimH - 2.4 * MacroErosion.sstep(0.85, 1.25, uBar);
            }
            if (uBar < bestU) bestU = uBar;
            if (barSurf > bestSurf) bestSurf = barSurf;
        }
        return bestU < 1.25 ? new double[]{bestU, emergentW, bestSurf} : null;
    }

    /** 0089 河口展宽水道（喇叭口内、沙洲岛外）的地面上限 61.80（y62 保持海水畅通），与 {@link #evalEstuarineBar} 严格同源，绝不削毁露水沙洲裙边。 */
    static double mouthCap(double x, double z, double h) {
        if (h <= 61.80 || h > 63.6) return Double.POSITIVE_INFINITY;
        List<double[]> fans = fansNear((int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0));
        if (fans.isEmpty()) return Double.POSITIVE_INFINITY;
        double[] prof = MacroHydro.channelGeom(x, z);
        double hFade = 1.0 - MacroErosion.sstep(63.1, 63.6, h);
        if (hFade <= 1e-4) return Double.POSITIVE_INFINITY;
        double profLvW = (prof != null && prof[4] < 0.5) ? (1.0 - MacroErosion.sstep(63.02, 63.25, prof[2])) : 1.0;
        double bestCapW = 0.0;
        for (double[] mo : fans) {
            double u = fanU(mo, x, z);
            if (u >= 1.3) continue;
            double scale = mo.length > 5 ? mo[5] : 1.0;
            double fr = fanRadius(mo[4], scale);
            double al = (x - mo[0]) * mo[2] + (z - mo[1]) * mo[3];
            double seaW = MacroErosion.sstep(-0.08 * fr, 0.22 * fr, al);
            if (seaW <= 1e-4) continue;
            double[] dg = deltaChannelGeom(mo, prof, x, z, al, seaW, Double.NaN);
            if (dg == null) continue;
            double lvW = dg[3] > 0.5 ? dg[2] : profLvW;
            double baseW = hFade * lvW;
            if (baseW <= 1e-4) continue;
            double dEff = dg[0], hw0 = dg[1];
            double uSea = Math.max(0.0, al / (1.25 * fr));
            double uFade = 1.0 - MacroErosion.sstep(1.15, 1.30, u);
            double estW = mo.length > 6 ? mo[6] : 0.0;
            double hw = deltaMouthHalfWidth(hw0, fr, uSea, seaW, 0.0);
            double bankFade = 1.0 - MacroErosion.sstep(hw * 0.82, hw * 1.18, dEff);
            double hwEst = estW > 0.01 ? deltaMouthHalfWidth(hw0, fr, uSea, seaW, estW) : hw;
            double bankFadeEst = estW > 0.01 ? (1.0 - MacroErosion.sstep(hwEst * 0.82, hwEst * 1.18, dEff)) : bankFade;
            double effBank = estW > 0.01 ? Math.max(bankFade, bankFadeEst * estW) : bankFade;
            if (effBank <= 0.0) continue;
            double barClear = 1.0;
            // 同步避让纯径流单股拦门沙（estW < 0.26）与宽河口露水潮汐梭形洲岛（evalEstuarineBar）
            if (estW < 0.26) {
                double sedFluxM = mo.length > 12 ? mo[12] : 18.0;
                double sedBarW = MacroErosion.sstep(6.0, 22.0, sedFluxM);
                double barW = 0.34 * hw * MacroErosion.sstep(6.0, 10.0, mo[4]) * (1.0 - MacroErosion.sstep(28.0, 40.0, mo[4]))
                    * sedBarW * MacroErosion.sstep(0.55, 0.78, uSea) * (1.0 - MacroErosion.sstep(1.02, 1.22, uSea)) * seaW;
                if (barW > 0.5) {
                    barClear = 1.0 - MacroErosion.sstep(0.5, 1.5, barW) * (1.0 - MacroErosion.sstep(barW * 0.75, barW * 1.15, dEff));
                }
            } else {
                double[] eb = evalEstuarineBar(mo, prof, x, z);
                if (eb != null && eb[1] > 0.01) {
                    barClear = 1.0 - eb[1] * (1.0 - MacroErosion.sstep(0.85, 1.22, eb[0]));
                }
            }
            bestCapW = Math.max(bestCapW, baseW * uFade * seaW * effBank * barClear);
        }
        return bestCapW > 0.0 ? h + (61.80 - h) * bestCapW : Double.POSITIVE_INFINITY;
    }

    private static double exnerFanScale(double dQsFan) {
        return 0.40 + 1.00 * Math.pow(dQsFan / (dQsFan + 18.0), 0.45);
    }

    private static double exnerDeltaScale(double dQsMouth) {
        if (dQsMouth <= 1e-6) return 0.38;
        return 0.38 + 1.02 * Math.pow(dQsMouth / (dQsMouth + 24.0), 0.45);
    }

    static double fanRadius(double q, double scale) {
        return Math.min(360.0, (MFAN_R0 + MFAN_RQ * Math.sqrt(q)) * scale);
    }

    /** 0080w / 0.9.0 影响粗格 (cx,cz) 的三角洲扇列表（复用 {@link CoastalDynamics#riverMouthRecord} 共享 512m 河口索引）。 */
    static List<double[]> fansNear(int cx, int cz) {
        State st = STATE;
        long k = HashKeys.of(cx, cz);
        List<double[]> v = st.fans.get(k);
        if (v != null) return v;
        v = new ArrayList<>();
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] rec = CoastalDynamics.riverMouthRecord(ax, az);
                if (rec == null || rec[4] < MFAN_Q) continue;
                double mx = rec[0], mz = rec[1], mdx = rec[2], mdz = rec[3], q = rec[4];
                double reach = 1.8 * 1.25 * 1.15 * Math.min(360.0, MAX_SED_SCALE * (MFAN_R0 + MFAN_RQ * Math.sqrt(q)));
                double nx = Math.max(cx * 512.0, Math.min(cx * 512.0 + 512, mx));
                double nz = Math.max(cz * 512.0, Math.min(cz * 512.0 + 512, mz));
                double dxm = nx - mx, dzm = nz - mz, d2m = dxm * dxm + dzm * dzm;
                if (d2m < reach * reach) {
                    double cliffQGate = 1.0 - MacroErosion.sstep(45.0, 73.0, q);
                    double seaCliffW = rec[12] * cliffQGate;
                    if (seaCliffW >= 0.35) continue;
                    double cliffScale = 1.0 - MacroErosion.sstep(0.12, 0.35, seaCliffW);
                    double sedFlux = rec[5];
                    double waveE = rec[11];
                    double sedNorm = MacroErosion.sstep(12.0, 95.0, sedFlux);
                    double estuaryW = MacroErosion.sstep(0.32, 0.72, waveE) * (1.0 - 0.65 * sedNorm);
                    double baseScale = exnerDeltaScale(sedFlux);
                    double scale = Math.max(0.32 * cliffScale, Math.min(MAX_SED_SCALE, baseScale * (1.12 - 0.56 * estuaryW)) * cliffScale);
                    double exactReach = 1.8 * 1.25 * 1.15 * fanRadius(q, scale);
                    if (d2m < exactReach * exactReach) {
                        v.add(new double[]{mx, mz, mdx, mdz, q, scale, estuaryW, rec[6], rec[7], rec[8], rec[9], rec[10], sedFlux});
                    }
                }
            }
        }
        if (st.fans.size() > 48_000) st.fans.clear();
        List<double[]> prev = st.fans.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    /** 三角洲扇的椭圆半径比 u（<1 = 扇面内，1 = 扇缘）。 */
    static double fanU(double[] mo, double x, double z) {
        double fx = x - mo[0], fz = z - mo[1];
        double scale = mo.length > 5 ? mo[5] : 1.0;
        double fr = fanRadius(mo[4], scale);
        double al = fx * mo[2] + fz * mo[3], ac = -fx * mo[3] + fz * mo[2];
        double ang = Math.atan2(ac, al);
        double lobe = 1 + 0.10 * Math.cos(3 * ang + mo[0] * 0.01) + 0.05 * Math.cos(5 * ang + mo[1] * 0.013);
        double aSemi = al >= 0.0 ? (1.25 * fr) : (0.42 * fr);
        double ua = al / aSemi, uc = ac / (0.9 * fr);
        return Math.sqrt(ua * ua + uc * uc) / lobe;
    }

    /** 方向性冲积扇扇区权重 ∈ [0, 1]。 */
    private static double alluvialFanSectorWeight(double[] dc, double x, double z) {
        double vx = x - dc[0], vz = z - dc[1];
        double rFan = Math.max(1.0, dc[3]);
        double fx = dc[8], fz = dc[9];
        double al = vx * fx + vz * fz;
        double ac = -vx * fz + vz * fx;
        double backFade = MacroErosion.sstep(-0.22 * rFan, 0.14 * rFan, al);
        if (backFade <= 0.0) return 0.0;
        double denom = Math.max(0.22 * rFan, Math.max(0.0, al) + 0.18 * rFan);
        double coneW = 1.0 - MacroErosion.sstep(0.60, 1.25, Math.abs(ac) / denom);
        return backFade * coneW;
    }

    /** 返回覆盖 {@code (x, z)} 处最近的非三角洲冲积扇 {@code {u, apexLevel, rFan}}，否则 {@code null}。 */
    static double[] alluvialFanInfo(double x, double z) {
        State st = STATE;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        double[][] deps = depCellsNear(st, cx, cz);
        if (deps.length == 0) return null;
        double bestU = 1.20;
        double bestApex = 0.0;
        double bestR = 0.0;
        boolean found = false;
        for (double[] dc : deps) {
            if (!Double.isNaN(dc[5])) continue;
            if (alluvialFanSectorWeight(dc, x, z) < 0.18) continue;
            double rFan = Math.max(1.0, dc[3]);
            double u = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1])) / rFan;
            if (u < bestU) {
                bestU = u;
                bestApex = dc[4];
                bestR = dc[3];
                found = true;
            }
        }
        return found ? new double[]{bestU, bestApex, bestR} : null;
    }

    /** 0132 冲积扇区内负向剥蚀/负起伏的 C1 连续避让系数 ∈ [0, 1]。 */
    static double alluvialFanReliefFade(double x, double z) {
        State st = STATE;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        DepMemo dm = depMemo(st);
        double[][] deps;
        if (dm.lastDepArr != null && dm.lastDepCx == cx && dm.lastDepCz == cz) {
            deps = dm.lastDepArr;
        } else {
            deps = depCellsNear(st, cx, cz);
            dm.lastDepCx = cx;
            dm.lastDepCz = cz;
            dm.lastDepArr = deps;
        }
        if (deps.length == 0) return 1.0;
        double fade = 1.0;
        for (double[] dc : deps) {
            if (!Double.isNaN(dc[5])) continue;
            double dirW = alluvialFanSectorWeight(dc, x, z);
            if (dirW <= 1e-4) continue;
            double rFan = Math.max(1.0, dc[3]);
            double u = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1])) / rFan;
            if (u < 1.18) {
                double f = 1.0 - dirW * (1.0 - MacroErosion.sstep(0.85, 1.18, u));
                if (f < fade) fade = f;
            }
        }
        return fade;
    }

    /** 0080y 列所在三角洲扇的最小 u（无扇 = +∞）。 */
    static double deltaU(double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        for (double[] mo : fansNear((int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0))) {
            best = Math.min(best, fanU(mo, x, z));
        }
        return best;
    }

    /**
     * 0.9.0 三角洲扇面 O'Brien 分汊潮沟刻深权重 ∈ [0, 1]（仅中大型三角洲扇 {@code q >= 12} 生效），
     * 迁移自原 2-octave fBM 条带噪声，统一由 {@link CoastalDynamics#deltaTidalCreekStrength} 提供树状分汊潮沟几何。
     */
    static double deltaTidalFactor(double x, double z, double[] mo, double u) {
        if (mo == null || mo.length < 5 || mo[4] < 12.0 || u <= 0.10 || u >= 1.16) return 0.0;
        double scale = mo.length > 5 ? mo[5] : 1.0;
        double fr = fanRadius(mo[4], scale);
        return CoastalDynamics.deltaTidalCreekStrength(x, z, mo, fr, u, 0.0);
    }

    /**
     * 判断列是否处于三角洲主水道或 O'Brien 分汊潮沟的 {@code buf} 格无根缓冲带内（中央拦门沙岛保留长红树），
     * 与 {@link CoastalDynamics#deltaTidalCreekStrength} 及 {@link CoastalDynamics#tidalCreekMask(double, double, double)} 统一口径（P3）。
     */
    static boolean inDeltaWaterwayBuffer(double x, double z, double buf) {
        List<double[]> fans = fansNear((int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0));
        if (fans.isEmpty()) return false;
        double[] prof = MacroHydro.channelGeom(x, z);
        double creekThresh = buf <= 0.0 ? 0.35 : 0.05;
        for (double[] mo : fans) {
            double u = fanU(mo, x, z);
            if (u >= 1.25) continue;
            double scale = mo.length > 5 ? mo[5] : 1.0;
            double fr = fanRadius(mo[4], scale);
            double al = (x - mo[0]) * mo[2] + (z - mo[1]) * mo[3];
            double seaW = MacroErosion.sstep(-0.08 * fr, 0.22 * fr, al);
            double uSea = Math.max(0.0, al / (1.25 * fr));
            double[] dg = deltaChannelGeom(mo, prof, x, z, al, seaW, Double.NaN);
            if (dg != null) {
                double estW = mo.length > 6 ? mo[6] : 0.0;
                double hw = deltaMouthHalfWidth(dg[1], fr, uSea, seaW, estW);
                boolean onBar = false;
                if (estW < 0.26) {
                    double sedFluxM = mo.length > 12 ? mo[12] : 18.0;
                    double barW = 0.34 * hw * MacroErosion.sstep(6.0, 10.0, mo[4]) * (1.0 - MacroErosion.sstep(28.0, 40.0, mo[4]))
                        * MacroErosion.sstep(6.0, 22.0, sedFluxM)
                        * MacroErosion.sstep(0.55, 0.78, uSea) * (1.0 - MacroErosion.sstep(1.02, 1.22, uSea)) * seaW;
                    if (barW > 2.5 && dg[0] < barW - 2.0) onBar = true;
                } else {
                    double[] eb = evalEstuarineBar(mo, prof, x, z);
                    if (eb != null && eb[1] > 0.25 && eb[0] < 0.88) onBar = true;
                }
                if (!onBar && dg[0] <= hw + buf) return true;
            }
            if (seaW > 0.15 && mo[4] >= 12.0 && u > 0.10 && u < 1.04) {
                if (CoastalDynamics.deltaTidalCreekStrength(x, z, mo, fr, u, buf) > creekThresh) return true;
            }
        }
        return CoastalDynamics.tidalCreekMask(x, z, buf) > (buf <= 0.0 ? 0.55 : 0.35);
    }

    /** 供山前泉眼快速查询 {@code (x, z)} 所在 512 格邻域的 Exner 沉积单元列表。 */
    static double[][] depCellsNear(double x, double z) {
        return depCellsNear(STATE, (int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0));
    }

    private static double[][] depCellsNear(State st, int cx, int cz) {
        long k = HashKeys.of(cx, cz);
        double[][] v = st.depCells.get(k);
        if (v != null) return v;
        List<double[]> list = null;
        double cellMinX = cx * 512.0, cellMaxX = cellMinX + 512.0;
        double cellMinZ = cz * 512.0, cellMaxZ = cellMinZ + 512.0;
        int[][] nb8 = MacroErosion.NB8;
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                boolean outer = Math.abs(dx) == 3 || Math.abs(dz) == 3;
                int ax = cx + dx, az = cz + dz;
                double cxp = ax * 512.0 + 256.0, czp = az * 512.0 + 256.0;
                double boxD = 0.0;
                if (outer) {
                    if (MacroHydro.isSeaOrLakeCell(cxp, czp)) continue;
                    double bx = Math.max(0.0, Math.max(cellMinX - cxp, cxp - cellMaxX));
                    double bz = Math.max(0.0, Math.max(cellMinZ - czp, czp - cellMaxZ));
                    boxD = Math.sqrt(bx * bx + bz * bz);
                    if (boxD >= 1480.0) continue;
                    double qOuter = MacroHydro.cellQ(ax, az);
                    if (qOuter <= 0.0) continue;
                    double sqOuter = Math.sqrt(qOuter);
                    if (Math.min(1480.0, MAX_SED_SCALE * Math.max(DELTA_R0 + DELTA_RQ * sqOuter, FAN_R0 + FAN_RQ * sqOuter)) <= boxD) continue;
                }
                double[] c = MacroHydro.cellInfo(cxp, czp);
                if (c[3] < 0.5 || c[0] < 0) continue;
                double lvlC = c[2];
                if (Double.isNaN(lvlC)) continue;
                int srcIbKind = MacroHydro.inlandBasinKind(cxp, czp);
                if (srcIbKind == MacroHydro.INLAND_HIGH_OVERFLOW) {
                    double srcIbW = MacroHydro.inlandBasinWaterLevel(cxp, czp);
                    if (Double.isFinite(srcIbW) && lvlC < srcIbW - 0.25) continue;
                }
                double q = Math.max(0, c[1]), sq = Math.sqrt(q);
                double rDelta = DELTA_R0 + DELTA_RQ * sq, rFan = FAN_R0 + FAN_RQ * sq;
                int nx = ax + nb8[(int) c[0]][0], nz = az + nb8[(int) c[0]][1];
                double nxp0 = nx * 512.0 + 256.0, nzp0 = nz * 512.0 + 256.0;
                double[] dn = MacroHydro.cellInfo(nxp0, nzp0);
                int dnIbKind = MacroHydro.INLAND_NONE;
                double deltaW = Double.NaN;
                if (dn[4] > 0.5 && dn[5] < 0.5 && !Double.isNaN(dn[2])) {
                    deltaW = dn[2];
                } else {
                    dnIbKind = MacroHydro.inlandBasinKind(nxp0, nzp0);
                    if (dnIbKind == MacroHydro.INLAND_HIGH_OVERFLOW || dnIbKind == MacroHydro.INLAND_SUB_SEA_LAKE) {
                        double ibW = MacroHydro.inlandBasinWaterLevel(nxp0, nzp0);
                        if (Double.isFinite(ibW)) deltaW = ibW;
                    } else if (dn[0] == -1 && dnIbKind == MacroHydro.INLAND_NONE) {
                        deltaW = 63.0;
                    }
                }
                if (outer) {
                    double maxEffR = Math.min(1480.0, MAX_SED_SCALE * (!Double.isNaN(deltaW) ? rDelta : rFan));
                    if (maxEffR <= 1024.0 || boxD >= maxEffR) continue;
                }
                double dUp = Double.NaN, bestUpX = Double.NaN, bestUpZ = Double.NaN;
                double sedIn = 0.0;
                for (int u = 0; u < 8; u++) {
                    int ux = ax + nb8[u][0], uz = az + nb8[u][1];
                    int ud = MacroHydro.cellDir(ux * 512 + 256, uz * 512 + 256);
                    if (ud < 0 || ux + nb8[ud][0] != ax || uz + nb8[ud][1] != az) continue;
                    sedIn += MacroHydro.cellSedFlux(ux, uz);
                    double uxp = ux * 512.0 + 256.0, uzp = uz * 512.0 + 256.0;
                    double[] up = MacroHydro.cellInfo(uxp, uzp);
                    if (up[3] > 0.5 && !Double.isNaN(up[2])) {
                        double dropUp = up[2] - lvlC;
                        if (Double.isNaN(dUp) || dropUp > dUp) {
                            dUp = dropUp;
                            bestUpX = uxp;
                            bestUpZ = uzp;
                        }
                    }
                }
                double slope = Double.NaN;
                double lvlN = Double.NaN;
                if (Double.isNaN(deltaW)) {
                    lvlN = dn[3] > 0.5 && !Double.isNaN(dn[2]) ? dn[2] : Double.NaN;
                    if (Double.isNaN(lvlN) || lvlC - lvlN < -1.0) continue;
                    if (Double.isNaN(dUp) || dUp < FAN_STEEP) continue;
                    if (lvlC - lvlN > Math.max(2.0, dUp / 5.0)) continue;
                    slope = Math.min(FAN_SLOPE_MAX, Math.max(FAN_SLOPE_MIN, dUp / 512.0 * FAN_SLOPE_FRAC));
                }
                double sedFlux = MacroHydro.cellSedFlux(ax, az);
                double estuaryW = 0.0;
                double seaCliffW = 0.0;
                double fanLipEff = FAN_LIP;
                if (!Double.isNaN(deltaW)) {
                    double nxp = nx * 512.0 + 256.0, nzp = nz * 512.0 + 256.0;
                    double[] mo = MacroHydro.mouthAt(ax, az);
                    double wx = mo != null ? mo[0] : 0.5 * (cxp + nxp);
                    double wz = mo != null ? mo[1] : 0.5 * (czp + nzp);
                    double dxm = mo != null ? mo[2] : nb8[(int) c[0]][0];
                    double dzm = mo != null ? mo[3] : nb8[(int) c[0]][1];
                    boolean isOpenOcean = dn[4] < 0.5 && dn[0] == -1 && dnIbKind == MacroHydro.INLAND_NONE;
                    if (isOpenOcean) {
                        double cliffQGate = 1.0 - MacroErosion.sstep(45.0, 73.0, c[1]);
                        seaCliffW = CoastalDynamics.seaCliffMouthWeight(wx, wz, dxm, dzm) * cliffQGate;
                        if (seaCliffW >= 0.35) continue;
                    }
                    double waveE = CoastalDynamics.mouthWaveEnergy(0.5 * (cxp + nxp), 0.5 * (czp + nzp),
                        nb8[(int) c[0]][0], nb8[(int) c[0]][1]);
                    double sedNorm = MacroErosion.sstep(12.0, 95.0, sedFlux);
                    estuaryW = MacroErosion.sstep(0.32, 0.72, waveE) * (1.0 - 0.65 * sedNorm);
                    double cliffScale = 1.0 - MacroErosion.sstep(0.12, 0.35, seaCliffW);
                    double deltaScale = exnerDeltaScale(sedFlux);
                    rDelta = Math.min(1480.0, rDelta * deltaScale * (1.0 - 0.35 * estuaryW) * cliffScale);
                } else {
                    double sDrop = Math.max(0.0, Math.min(1.0, 1.0 - Math.max(0.0, lvlC - lvlN) / Math.max(1.0, dUp)));
                    double dQsFan = Math.max(0.0, Math.max(sedIn, sedFlux) * sDrop);
                    if (dQsFan <= 0.05) continue;
                    double fanScale = exnerFanScale(dQsFan);
                    rFan = Math.min(1480.0, rFan * fanScale);
                    fanLipEff = FAN_LIP * (0.45 + 0.65 * Math.pow(dQsFan / (dQsFan + 22.0), 0.40)) * MacroErosion.sstep(0.05, 1.2, dQsFan);
                }
                if (outer) {
                    double effR = !Double.isNaN(deltaW) ? rDelta : rFan;
                    if (effR <= 1024.0 || boxD >= effR) continue;
                }
                double ddx = nb8[(int) c[0]][0], ddz = nb8[(int) c[0]][1];
                double ddl = Math.hypot(ddx, ddz);
                double fxDir = ddl > 1e-6 ? ddx / ddl : 1.0;
                double fzDir = ddl > 1e-6 ? ddz / ddl : 0.0;
                if (!Double.isNaN(bestUpX)) {
                    double idx = cxp - bestUpX, idz = czp - bestUpZ;
                    double il = Math.hypot(idx, idz);
                    if (il > 1e-6) {
                        double bx = 0.55 * fxDir + 0.45 * (idx / il);
                        double bz = 0.55 * fzDir + 0.45 * (idz / il);
                        double bl = Math.hypot(bx, bz);
                        if (bl > 1e-6) {
                            fxDir = bx / bl;
                            fzDir = bz / bl;
                        }
                    }
                }
                if (list == null) list = new ArrayList<>(2);
                list.add(new double[]{cxp, czp, rDelta, rFan, lvlC, deltaW, slope, fanLipEff, fxDir, fzDir});
            }
        }
        v = list == null ? NO_DEP_CELLS : list.toArray(new double[0][]);
        if (st.depCells.size() > 48_000) st.depCells.clear();
        double[][] prev = st.depCells.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    private static List<double[]> lakeDeltasNear(State st, int cx, int cz) {
        long k = HashKeys.of(cx, cz);
        List<double[]> v = st.lakeDeltas.get(k);
        if (v != null) return v;
        v = Collections.emptyList();
        ArrayList<double[]> list = null;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                double[] lm = MacroHydro.lakeMouthAt(cx + dx, cz + dz);
                if (lm == null || lm[4] < 3.5 || lm[5] < 6.0) continue;
                double sedNorm = MacroErosion.sstep(6.0, 48.0, lm[5]);
                double lr = Math.min(115.0, 24.0 + 5.6 * Math.sqrt(lm[4]) * (0.60 + 0.65 * sedNorm));
                double reach = 1.75 * 1.35 * 1.25 * lr;
                double nx = Math.max(cx * 512.0, Math.min(cx * 512.0 + 512.0, lm[0]));
                double nz = Math.max(cz * 512.0, Math.min(cz * 512.0 + 512.0, lm[1]));
                double dxm = nx - lm[0], dzm = nz - lm[1];
                if (dxm * dxm + dzm * dzm < reach * reach) {
                    if (list == null) list = new ArrayList<>(4);
                    double lakeDepth = lm.length > 7 ? lm[7] : 6.0;
                    double hwEntry = lm.length > 8 ? lm[8] : Math.max(3.5, com.wegener.hydro.Discharge.halfWidth(lm[4]) * 1.45);
                    list.add(new double[]{lm[0], lm[1], lm[2], lm[3], lm[4], lm[5], lm[6], lr, lakeDepth, hwEntry});
                }
            }
        }
        if (list != null) v = list;
        if (st.lakeDeltas.size() > 48_000) st.lakeDeltas.clear();
        List<double[]> prev = st.lakeDeltas.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    private static double lakeDeltaU(double[] ld, double x, double z) {
        double fx = x - ld[0], fz = z - ld[1];
        double al = fx * ld[2] + fz * ld[3], ac = -fx * ld[3] + fz * ld[2];
        double ua = al / (1.30 * ld[7]), uc = ac / (0.85 * ld[7]);
        return Math.sqrt(ua * ua + uc * uc);
    }

    /** 供 shorelineIrregularity 屏蔽活跃入湖三角洲顶积面与分流槽（防止随机岬角封堵入湖分汊）。 */
    static double lakeDeltaReliefFade(double x, double z) {
        State st = STATE;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        List<double[]> lds = lakeDeltasNear(st, cx, cz);
        if (lds.isEmpty()) return 1.0;
        double minU = Double.POSITIVE_INFINITY;
        for (double[] ld : lds) {
            double u = lakeDeltaU(ld, x, z);
            if (u < minU) minU = u;
        }
        return minU >= 1.45 ? 1.0 : MacroErosion.sstep(0.95, 1.45, minU);
    }

    /** 入湖三角洲查询：返回 {u, lakeLevel, sedFlux, axialNorm}，不在入湖扇区返回 null。 */
    static double[] lacustrineDeltaInfo(double x, double z) {
        State st = STATE;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        List<double[]> lds = lakeDeltasNear(st, cx, cz);
        if (lds.isEmpty()) return null;
        double bestU = 1.25;
        double[] best = null;
        for (double[] ld : lds) {
            double u = lakeDeltaU(ld, x, z);
            if (u < bestU) {
                bestU = u;
                best = ld;
            }
        }
        if (best == null) return null;
        double al = ((x - best[0]) * best[2] + (z - best[1]) * best[3]) / best[7];
        return new double[]{bestU, best[6], best[5], al};
    }

    /** C1 平滑最小：保持对原始床面 h3 的偏导严格落在 [0, 1]，杜绝沉积权重反向放大地形陡崖。 */
    private static double softMin(double a, double b, double k) {
        if (k <= 1e-9) return Math.min(a, b);
        double d = Math.max(0.0, k - Math.abs(a - b)) / k;
        return Math.min(a, b) - 0.25 * k * d * d;
    }

    /** Exner 沉积填方：冲积扇（出山口）+ 入湖/入海三角洲扇（含 O'Brien 分汊潮沟）+ 河口水下楔。 */
    static double deposit(double x, double z, double h3) {
        final double h3Orig = h3;
        State st = STATE;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        DepMemo dm = depMemo(st);
        double[][] deps;
        if (dm.lastDepArr != null && dm.lastDepCx == cx && dm.lastDepCz == cz) {
            deps = dm.lastDepArr;
        } else {
            deps = depCellsNear(st, cx, cz);
            dm.lastDepCx = cx;
            dm.lastDepCz = cz;
            dm.lastDepArr = deps;
        }
        List<double[]> fans;
        if (h3 < 63.0 + MFAN_TOP) {
            if (dm.lastFansArr != null && dm.lastFansCx == cx && dm.lastFansCz == cz) {
                fans = dm.lastFansArr;
            } else {
                fans = fansNear(cx, cz);
                dm.lastFansCx = cx;
                dm.lastFansCz = cz;
                dm.lastFansArr = fans;
            }
        } else {
            fans = Collections.emptyList();
        }
        List<double[]> lakeDs;
        if (dm.lastLakeDArr != null && dm.lastLakeDCx == cx && dm.lastLakeDCz == cz) {
            lakeDs = dm.lastLakeDArr;
        } else {
            lakeDs = lakeDeltasNear(st, cx, cz);
            dm.lastLakeDCx = cx;
            dm.lastLakeDCz = cz;
            dm.lastLakeDArr = lakeDs;
        }
        if (deps.length == 0 && fans.isEmpty() && lakeDs.isEmpty()) return h3;
        if (!lakeDs.isEmpty()) {
            double baseLkH = h3;
            double bestLkH = h3;
            double minChanBed = h3;
            boolean carvedChan = false;
            for (double[] ld : lakeDs) {
                double u = lakeDeltaU(ld, x, z);
                if (u >= 1.55) continue;
                double lakeLv = ld[6], sedFlux = ld[5], lr = ld[7], qLk = ld[4];
                double lakeDepth = ld.length > 8 ? ld[8] : 6.0;
                double hwEntry = ld.length > 9 ? ld[9] : Math.max(3.5, com.wegener.hydro.Discharge.halfWidth(qLk) * 1.45);
                double fx = x - ld[0], fz = z - ld[1];
                double al = fx * ld[2] + fz * ld[3];
                double ac = -fx * ld[3] + fz * ld[2];
                // 第一性流体-泥沙动力学（Bates 湍流射流 + Edmonds–Slingerland 2007 楔形心滩 + 可容空间比 Λ = h_lake/D_river）：
                // ① 紧贴 ChannelNetwork.lakeMouthAt 真实展宽口门半宽 hwEntry 从陆岸线 al=-0.46·lr 焊接向前淤积成连岸天然堤翼，杜绝脱岸悬浮碎岛
                if (al < -0.48 * lr || al > 1.45 * lr) continue;
                double subLkGate = 1.0 - MacroErosion.sstep(lakeLv - 0.10, lakeLv + 1.85, baseLkH);
                if (subLkGate <= 0.0) continue;
                double sedW = MacroErosion.sstep(6.0, 52.0, sedFlux);
                double dRiv = Math.max(1.2, com.wegener.hydro.Discharge.baseMeanDepth(qLk));
                double hwBase = com.wegener.hydro.Discharge.halfWidth(qLk);
                double hwMouth = Math.max(3.5, Math.min(0.45 * lr, hwEntry));
                // 无量纲可容空间比 Λ = h_lake/D_river：仅真浅水宽盆湖（Λ <= 1.85，如 St. Clair/Wax Lake）形成楔形心滩分汊；
                // 深水湖（Λ > 1.85，如 Tasman/贝加尔）呈连岸弧形天然堤翼 + 光滑水下 Gilbert 前积扇坡，不浮出孤立中心圆点
                double lambda = lakeDepth / dRiv;
                double shallowW = (1.0 - MacroErosion.sstep(1.15, 1.85, lambda))
                    * MacroErosion.sstep(18.0, 36.0, qLk) * MacroErosion.sstep(18.0, 42.0, sedFlux);

                // A. 连岸天然堤翼（Levee Wings）：从 al=-0.45·lr 紧贴真实展宽河岸 hwMouth 向湖内平顺伸出，斜交湖岸亦可 100% 焊接连陆
                double jetExpand = hwMouth + 0.14 * Math.max(0.0, al);
                double xTip = Math.max(0.85 * hwMouth, 0.14 * lr);
                double wingLen = Math.max(xTip + 0.30 * lr, (0.46 + 0.36 * sedW) * lr);
                double wingAlEnv = MacroErosion.sstep(-0.46 * lr, -0.08 * lr, al)
                    * (1.0 - MacroErosion.sstep(0.56 * wingLen, 1.12 * wingLen, al));
                double shoreWeldBonus = 0.24 * lr * (1.0 - MacroErosion.sstep(-0.22 * lr, 0.12 * lr, al));
                double wingOuter = jetExpand + shoreWeldBonus
                    + Math.max(12.0, (0.36 + 0.24 * sedW) * lr * (1.0 - 0.48 * MacroErosion.sstep(0.0, wingLen, al)));
                double absAc = Math.abs(ac);
                double wingLatEnv = MacroErosion.sstep(0.86 * jetExpand, 1.20 * jetExpand, absAc)
                    * (1.0 - MacroErosion.sstep(0.68 * wingOuter, 1.18 * wingOuter, absAc));
                double wingW = wingAlEnv * wingLatEnv;

                // B. 真浅湖大河口迎水尖楔形心滩（Chevron Mouth Bar）：特大浅湖大河才露水成洲，中小口门统一呈光滑水下浅滩沙脊（零孤立碎点）
                double barW = 0.0;
                double barEmergentW = 0.0;
                double brMask = 0.0;
                double phLk = Math.sin(ld[0] * 0.0043 + ld[1] * 0.0037);
                double xTail = xTip + (0.48 + 0.26 * sedW) * lr;
                if (shallowW > 0.02 && al >= xTip - 0.16 * lr && al <= xTail + 0.28 * lr) {
                    double uBarX = (al - xTip) / Math.max(1.0, xTail - xTip);
                    double barShift = 0.10 * hwMouth * phLk * Math.max(0.0, Math.min(1.0, uBarX));
                    double wBarMax = Math.max(4.0, Math.min(0.28 * lr, (0.72 + 0.32 * sedW) * hwBase));
                    barEmergentW = MacroErosion.sstep(11.5, 16.0, wBarMax)
                        * MacroErosion.sstep(0.55, 0.85, shallowW)
                        * MacroErosion.sstep(48.0, 72.0, qLk);
                    if (uBarX > 0.0 && uBarX < 1.12) {
                        double chevW = wBarMax * Math.pow(Math.min(1.0, uBarX), 0.62)
                            * (1.0 - MacroErosion.sstep(0.64, 1.12, uBarX));
                        if (chevW > 0.4) {
                            double dChev = Math.abs(ac - barShift) / chevW;
                            barW = shallowW * (1.0 - MacroErosion.sstep(0.45, 1.15, dChev))
                                * MacroErosion.sstep(0.0, 0.16, uBarX);
                        }
                        double hwBr = hwMouth * (0.58 - 0.12 * MacroErosion.sstep(0.0, 0.65, uBarX));
                        double splitC = chevW + 0.92 * hwBr;
                        double dBr = Math.min(Math.abs((ac - barShift) - splitC), Math.abs((ac - barShift) + splitC));
                        brMask = shallowW * (1.0 - MacroErosion.sstep(0.55 * hwBr, 1.38 * hwBr, dBr))
                            * (1.0 - MacroErosion.sstep(0.78, 1.10, uBarX));
                    }
                }
                // C. Gilbert 水下前积弧形底坡（平缓水下浅滩从湖面下 -0.8m 连续斜坡入深湖，杜绝任何 >=4m 陡坎）
                double apronAl = MacroErosion.sstep(-0.14 * lr, 0.10 * lr, al)
                    * (1.0 - MacroErosion.sstep(0.60 * lr, 1.32 * lr, al));
                double apronLat = 1.0 - MacroErosion.sstep(0.50 * lr, 1.15 * lr, absAc);
                double apronW = apronAl * apronLat;

                // 仅保护真实湿航道核心（absAc < jetExpand），严禁用 prof[1]+10 宽缓冲抹除紧岸连陆天然堤翼根部！
                double coreJetOpen = (1.0 - MacroErosion.sstep(0.76 * jetExpand, 1.02 * jetExpand, absAc))
                    * MacroErosion.sstep(-0.34 * lr, -0.10 * lr, al)
                    * (1.0 - MacroErosion.sstep(Math.max(xTip * 1.05, 0.50 * lr), Math.max(xTip * 1.55, 0.95 * lr), al));
                double chanOpen = Math.max(coreJetOpen * (1.0 - 0.85 * barW), brMask);

                double dryBarW = barW * barEmergentW;
                double subaerialW = Math.max(wingW, dryBarW);
                double shoalW = Math.max(apronW, barW * (1.0 - barEmergentW));
                double landWeight = Math.max(0.0, 1.0 - chanOpen);
                double depthBelow = Math.max(0.0, lakeLv - baseLkH);
                double deepFade = 1.0 - MacroErosion.sstep(20.0, 38.0, depthBelow);

                // 露水顶积面（连岸天然堤翼 / 宽口浅湖心滩）与平缓水下前积斜坡（apron）连续衔接，保证前积坡度 <= 0.45
                double topDry = lakeLv + 0.30 + 0.75 * sedW - 0.45 * MacroErosion.sstep(0.0, wingLen, Math.max(0.0, al));
                double apronSurf = lakeLv - 0.90 - 7.2 * MacroErosion.sstep(0.55, 1.42, u) + 0.45 * barW * (1.0 - barEmergentW);
                double surf = subaerialW > 0.01
                    ? (apronSurf + (topDry - apronSurf) * MacroErosion.sstep(0.0, 0.85, subaerialW))
                    : apronSurf;
                double fillEnv = Math.max(subaerialW, 0.68 * shoalW);
                double maxFill = (7.5 + 12.0 * sedW) * fillEnv * deepFade * subLkGate * landWeight;
                if (surf > baseLkH && maxFill > 1e-4) {
                    double cand = baseLkH + Math.max(0.0, softMin(surf - baseLkH, maxFill, Math.min(2.8, maxFill)));
                    if (cand > bestLkH) bestLkH = cand;
                }
                if (chanOpen > 0.05 && al > 0.02 * lr && baseLkH < lakeLv + 0.10) {
                    double minDepth = Math.max(1.5, 0.55 * dRiv);
                    double brBed = lakeLv - minDepth;
                    double targetBed = baseLkH + (Math.min(baseLkH, brBed) - baseLkH) * (chanOpen * subLkGate);
                    if (targetBed < minChanBed) {
                        minChanBed = targetBed;
                        carvedChan = true;
                    }
                }
            }
            h3 = carvedChan ? Math.min(bestLkH, minChanBed) : bestLkH;
        }
        // 严格无损空间与高程预筛：仅当 (x, z, h3) 确实落入任一入海三角洲/河口沙洲/冲积扇/水下楔包络内才调用昂贵的 MacroHydro.channelGeom
        boolean needFan = false;
        if (!fans.isEmpty()) {
            for (double[] mo : fans) {
                if (fanU(mo, x, z) < 1.8) {
                    needFan = true;
                    break;
                }
                if (h3Orig < 63.1) {
                    double mx = mo.length > 8 ? mo[7] : mo[0];
                    double mz = mo.length > 8 ? mo[8] : mo[1];
                    double scale = mo.length > 5 ? mo[5] : 1.0;
                    double barBound = 1.5 * fanRadius(mo[4], scale) + 160.0;
                    double dxB = x - mx, dzB = z - mz;
                    if (dxB * dxB + dzB * dzB < barBound * barBound) {
                        needFan = true;
                        break;
                    }
                }
            }
        }
        boolean needDep = false;
        if (deps.length > 0) {
            for (double[] dc : deps) {
                double dxD = x - dc[0], dzD = z - dc[1];
                double d2 = dxD * dxD + dzD * dzD;
                double deltaW = dc[5];
                if (!Double.isNaN(deltaW)) {
                    if (h3 < deltaW - DELTA_SUB && d2 <= dc[2] * dc[2]) {
                        needDep = true;
                        break;
                    }
                } else if (h3 > 61.0) {
                    double rFan = dc[3];
                    if (d2 <= rFan * rFan && h3 < dc[4] + dc[7] - FAN_SLOPE_MIN * Math.sqrt(d2)
                            && alluvialFanSectorWeight(dc, x, z) > 0.0) {
                        needDep = true;
                        break;
                    }
                }
            }
        }
        if (!needFan && !needDep) return h3;
        double[] prof = MacroHydro.channelGeom(x, z);
        double inThreadW = (prof != null && prof[4] < 0.5)
            ? (1.0 - MacroErosion.sstep(prof[1] + 1.0, prof[1] + 10.0, prof[0])) : 0.0;
        double threadFade = 1.0 - inThreadW * MacroErosion.sstep(61.5, 62.5, h3Orig);
        if (needFan && threadFade > 0.0) {
        for (double[] mo : fans) {
            double scale = mo.length > 5 ? mo[5] : 1.0;
            double estW = mo.length > 6 ? mo[6] : 0.0;
            double fr = fanRadius(mo[4], scale);
            double u = fanU(mo, x, z);
            if (u >= 1.8) continue;
            double al = (x - mo[0]) * mo[2] + (z - mo[1]) * mo[3];
            double fwdW = MacroErosion.sstep(-0.20 * fr, 0.15 * fr, al);
            if (fwdW <= 1e-4) continue;
            double seaW = MacroErosion.sstep(-0.08 * fr, 0.22 * fr, al);
            double uSea = Math.max(0.0, al / (1.25 * fr));
            double effTop = MFAN_TOP * (1.0 - 0.85 * MacroErosion.sstep(0.35, 0.80, estW)) - 0.95 * MacroErosion.sstep(0.50, 0.92, estW);
            double land = u < 1 ? 63.0 - 1.0 + (effTop + 1.0) * (1.0 - u * u) : 63.0 - 1.0 - (u - 1.0) * 0.4 * fr;
            double fdep = (1 - MacroErosion.sstep(32, 48, 63.0 - h3Orig)) * (1 - MacroErosion.sstep(1.25, 1.8, u)) * fwdW * threadFade;
            if (land > h3) {
                double nh = h3 + (land - h3) * fdep;
                double dgFade = 1.0 - MacroErosion.sstep(1.22, 1.52, u);
                double[] dg = dgFade > 1e-4 ? deltaChannelGeom(mo, prof, x, z, al, seaW, h3Orig) : null;
                if (dg != null) {
                    double hw0 = dg[1], d = dg[0], jetW = dg[2];
                    boolean isJetExt = dg[3] > 0.5;
                    double hw = deltaMouthHalfWidth(hw0, fr, uSea, seaW, estW);
                    double flare = Math.max(1.0, hw / hw0);
                    double depth = (1.2 + 0.15 * Math.sqrt(mo[4]) + 1.1 * estW) * (1 - MacroErosion.sstep(0.65, 1.20, uSea) * seaW) / Math.sqrt(flare);
                    double rb = 1.45 * hw + 1.5;
                    double bed = 63.0 - depth + (depth + 1.2) * Math.min(1, (d / rb) * (d / rb));
                    double sedFluxM = mo.length > 12 ? mo[12] : 18.0;
                    double sedBarW = MacroErosion.sstep(6.0, 22.0, sedFluxM);
                    // 单一端元分配：纯径流中小河口（estW < 0.26 且非大型分汊）才起中央拦门沙；宽潮汐河口交由 evalEstuarineBar 统一处理，零叠加
                    double barW = estW < 0.26
                        ? (0.34 * hw * MacroErosion.sstep(6.0, 10.0, mo[4]) * (1.0 - MacroErosion.sstep(28.0, 40.0, mo[4]))
                            * sedBarW * MacroErosion.sstep(0.55, 0.78, uSea) * (1.0 - MacroErosion.sstep(1.02, 1.22, uSea))
                            * (1.0 - MacroErosion.sstep(1.02, 1.24, u)) * seaW)
                        : 0.0;
                    double levee = 0.6 * Math.exp(-Math.pow((d - 1.4 * hw - 1) / (0.7 * hw + 1.5), 2))
                        * (1 - MacroErosion.sstep(0.15, 0.35, u)) * (1.0 - 0.85 * estW) * seaW;
                    double chanW = 1.0 - MacroErosion.sstep(0.85 * hw, 1.15 * hw, d);
                    double clampedBed = bed + (Math.min(bed, 61.80) - bed) * chanW;
                    double rawSideBed = Math.min(nh + levee * fdep, clampedBed);
                    double sideBed = isJetExt ? nh + (Math.max(h3Orig, rawSideBed) - nh) * jetW : rawSideBed;
                    double dgNh;
                    if (barW > 1.0 && d < barW) {
                        double t = d / barW;
                        double barFrac = (1 - t * t) * MacroErosion.sstep(1.0, 2.5, barW) * fdep;
                        dgNh = sideBed + Math.max(0.0, 63.3 - sideBed) * barFrac;
                    } else {
                        dgNh = sideBed;
                    }
                    nh = nh + (dgNh - nh) * dgFade;
                    // 潮沟严格避让全部主河与弯曲分汊航道（prof），且在 u=1.04 前退场避免与外侧 tidalCreekMask 叠切
                    boolean inAnyRiverChannel = prof != null && prof[4] < 0.5 && prof[0] < prof[1] + 8.0;
                    double tidalW = inAnyRiverChannel ? 0.0 : MacroErosion.sstep(rb - 1.5, rb + 2.5, d) * seaW;
                    if (tidalW > 1e-4 && nh > 61.35 && mo[4] >= 12.0 && u < 1.04) {
                        double tf = deltaTidalFactor(x, z, mo, u) * tidalW;
                        if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                    }
                } else if (seaW > 1e-4 && nh > 61.35 && mo[4] >= 12.0 && u < 1.04) {
                    boolean inAnyRiverChannel = prof != null && prof[4] < 0.5 && prof[0] < prof[1] + 8.0;
                    if (!inAnyRiverChannel) {
                        double tf = deltaTidalFactor(x, z, mo, u) * seaW;
                        if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                    }
                }
                // 波浪沿岸漂沙弧形沙堤唇（Danube 型中波能三角洲外缘平滑弧线，水道口门自动断开）
                if (estW > 0.10 && estW < 0.58 && u > 0.78 && u < 1.06 && dg == null) {
                    double waveLipW = MacroErosion.sstep(0.10, 0.28, estW) * (1.0 - MacroErosion.sstep(0.42, 0.58, estW))
                        * Math.exp(-Math.pow((u - 0.92) / 0.075, 2)) * seaW;
                    if (waveLipW > 1e-4 && nh < 63.75) {
                        nh = Math.max(nh, nh + (63.75 - nh) * 0.55 * waveLipW);
                    }
                }
                double fanBlend = MacroErosion.sstep(0.0, 0.5, land - h3);
                h3 = h3 + (nh - h3) * fanBlend;
            }
        }
        }
        // Galloway / Leuven 2016 潮汐-波浪宽河口梭形沙洲（单一真相 evalEstuarineBar：宽口露水梭形岛 L/W≈3.4，中口水下浅滩沙脊）
        if (needFan && h3Orig < 63.1) {
            double estWaterGate = 1.0 - MacroErosion.sstep(62.4, 63.1, h3Orig);
            if (estWaterGate > 1e-4) {
                double estBarTop = h3;
                for (double[] mo : fans) {
                    double[] eb = evalEstuarineBar(mo, prof, x, z);
                    if (eb == null) continue;
                    double uBar = eb[0], barSurf = eb[2];
                    if (barSurf > h3Orig) {
                        double barMask = (1.0 - MacroErosion.sstep(0.80, 1.25, uBar)) * estWaterGate;
                        double maxBarFill = 12.0 * barMask;
                        double cand = h3Orig + Math.max(0.0, softMin(barSurf - h3Orig, maxBarFill, Math.min(2.5, maxBarFill)));
                        if (cand > estBarTop) estBarTop = cand;
                    }
                }
                if (estBarTop > h3) h3 = estBarTop;
            }
        }
        if (!needDep) return h3;
        // 旧 512m 格心水下楔仅作远场前三角洲底坡（自动避让已覆盖的新版口门对齐入海扇与入湖三角洲，杜绝回填分流槽）
        double minModernDeltaU = Double.POSITIVE_INFINITY;
        for (double[] mo : fans) {
            double uu = fanU(mo, x, z);
            if (uu < minModernDeltaU) minModernDeltaU = uu;
        }
        for (double[] ld : lakeDs) {
            double uu = lakeDeltaU(ld, x, z);
            if (uu < minModernDeltaU) minModernDeltaU = uu;
        }
        double legacyWedgeGate = Double.isFinite(minModernDeltaU) ? MacroErosion.sstep(1.35, 1.85, minModernDeltaU) : 1.0;
        double baseDeltaH = h3;
        double bestDeltaH = h3;
        if (legacyWedgeGate > 1e-4) {
            for (double[] dc : deps) {
                double d = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1]));
                double rDelta = dc[2], lvlC = dc[4], deltaW = dc[5];
                if (!Double.isNaN(deltaW)) {
                    if (d <= rDelta && baseDeltaH < deltaW - DELTA_SUB) {
                        double surf = Math.min(deltaW - 1.0 - DELTA_SLOPE * d, deltaW - DELTA_SUB);
                        if (surf > baseDeltaH) {
                            double deltaThreadFade = 1.0 - inThreadW * MacroErosion.sstep(deltaW - 1.5, deltaW - 0.5, h3Orig);
                            double wDep = (1.0 - MacroErosion.sstep(0.65 * rDelta, rDelta, d)) * deltaThreadFade * legacyWedgeGate;
                            double maxWedge = 7.5 * wDep;
                            if (maxWedge > 1e-4) {
                                double cand = baseDeltaH + Math.max(0.0, softMin(surf - baseDeltaH, maxWedge, Math.min(2.5, maxWedge)));
                                if (cand > bestDeltaH) bestDeltaH = cand;
                            }
                        }
                    }
                    continue;
                }
            }
        }
        h3 = bestDeltaH;
        if (threadFade > 0.0) {
            for (double[] dc : deps) {
                if (!Double.isNaN(dc[5])) continue;
                double d = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1]));
                double rFan = dc[3], lvlC = dc[4], slope = dc[6], fanLip = dc[7];
                if (d <= rFan && h3 > 61.0 && h3 < lvlC + fanLip - FAN_SLOPE_MIN * d) {
                    double dirW = alluvialFanSectorWeight(dc, x, z);
                    if (dirW <= 0.0) continue;
                    double lakeFade = MacroHydro.lakeShoreFade(x, z, h3, 12.0) * MacroHydro.lakeProtectFade(x, z, h3, 16.0);
                    double coastalFan = MacroErosion.sstep(61.0, 62.5, h3);
                    double chRamp = (prof != null && prof[4] < 0.5) ? MacroErosion.sstep(prof[1] + 2.0, prof[1] + 34.0, prof[0]) : 1.0;
                    double surf = lvlC + fanLip - slope * d;
                    if (lakeFade > 0.0 && chRamp > 0.0 && coastalFan > 0.0 && surf > h3) {
                        h3 += (Math.min(surf, lvlC + fanLip) - h3) * (1.0 - MacroErosion.sstep(0.7 * rFan, rFan, d)) * dirW * chRamp * coastalFan * lakeFade * threadFade;
                    }
                }
            }
        }
        return h3;
    }
}
