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
            m.epoch = st.epoch;
        }
        return m;
    }

    /** 三角洲穿扇主水道展宽半宽（{@code deposit}、{@code mouthCap} 与 {@code inDeltaWaterwayBuffer} 共用同一口径）。 */
    private static double deltaMouthHalfWidth(double hw0, double fr, double uSea, double seaW, double estW) {
        double widthDamp = 0.25 + 0.75 / (1.0 + Math.pow(Math.max(0.0, hw0) / 24.0, 1.5));
        double flare = 1.0 + (1.5 + 1.2 * estW) * widthDamp * MacroErosion.sstep(0.22, 0.95, uSea) * seaW;
        double rawHw = hw0 * flare;
        double maxHw = Math.max(hw0 * 1.15, (0.34 + 0.14 * estW) * fr);
        return Math.min(rawHw, maxHw);
    }

    /** 求三角洲扇内点相对穿扇主水道的有效几何 {@code {dEff, hw0Eff, jetWeight, isJetExt}}（无命中返回 {@code null}）。 */
    private static double[] deltaChannelGeom(double[] mo, double[] prof, double x, double z,
                                             double al, double seaW, double preBedOrNaN) {
        boolean hasProf = prof != null && prof[4] < 0.5;
        double dProf = hasProf ? prof[0] : Double.POSITIVE_INFINITY;
        double hwProf = hasProf ? Math.max(1.5, prof[1]) : 0.0;
        if (mo.length >= 12 && al > 0.0 && seaW > 1e-4) {
            double ex = mo[7], ez = mo[8], tx = mo[9], tz = mo[10], endHw = Math.max(1.5, mo[11]);
            double s = (x - ex) * tx + (z - ez) * tz;
            if (s > 0.0) {
                double dPerp = Math.abs(-(x - ex) * tz + (z - ez) * tx);
                if (!hasProf || dPerp < dProf) {
                    double preBed = Double.isNaN(preBedOrNaN) ? MacroHydro.finalHeight(x, z) : preBedOrNaN;
                    double jetW = 1.0 - MacroErosion.sstep(61.2, 62.0, preBed);
                    if (jetW > 1e-4) {
                        return new double[]{dPerp, endHw, jetW, 1.0};
                    }
                }
            }
        }
        return hasProf ? new double[]{dProf, hwProf, 1.0, 0.0} : null;
    }

    /** 0089 河口展宽水道（喇叭口内、沙洲岛外）的地面上限 61.80（y62 保持海水畅通），否则 +∞。 */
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
            double barW = 0.38 * hw * MacroErosion.sstep(6, 10, mo[4]) * (1 - MacroErosion.sstep(24, 30, mo[4]))
                * MacroErosion.sstep(0.60, 0.80, uSea) * (1 - MacroErosion.sstep(1.02, 1.18, uSea)) * seaW;
            double barClear = barW > 0.5
                ? (1.0 - MacroErosion.sstep(0.5, 1.5, barW) * (1.0 - MacroErosion.sstep(barW * 0.75, barW * 1.15, dEff)))
                : 1.0;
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
                    double seaCliffW = rec[12];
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
                        v.add(new double[]{mx, mz, mdx, mdz, q, scale, estuaryW, rec[6], rec[7], rec[8], rec[9], rec[10]});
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
                double barW = 0.38 * hw * MacroErosion.sstep(6, 10, mo[4]) * (1 - MacroErosion.sstep(24, 30, mo[4]))
                    * MacroErosion.sstep(0.60, 0.80, uSea) * (1 - MacroErosion.sstep(1.02, 1.18, uSea)) * seaW;
                if (!(barW > 2.5 && dg[0] < barW - 2.0) && dg[0] <= hw + buf) return true;
            }
            if (seaW > 0.15 && mo[4] >= 12.0 && u > 0.10 && u < 1.16) {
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
                        seaCliffW = CoastalDynamics.seaCliffMouthWeight(wx, wz, dxm, dzm);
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
                double lr = Math.min(72.0, 20.0 + 4.2 * Math.sqrt(lm[4]) * (0.65 + 0.55 * sedNorm));
                double reach = 1.75 * 1.30 * 1.25 * lr;
                double nx = Math.max(cx * 512.0, Math.min(cx * 512.0 + 512.0, lm[0]));
                double nz = Math.max(cz * 512.0, Math.min(cz * 512.0 + 512.0, lm[1]));
                double dxm = nx - lm[0], dzm = nz - lm[1];
                if (dxm * dxm + dzm * dzm < reach * reach) {
                    if (list == null) list = new ArrayList<>(4);
                    list.add(new double[]{lm[0], lm[1], lm[2], lm[3], lm[4], lm[5], lm[6], lr});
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
        double ang = Math.atan2(ac, al);
        double lobe = 1.0 + 0.14 * Math.cos(2.0 * ang + ld[0] * 0.013) + 0.08 * Math.cos(3.0 * ang + ld[1] * 0.017);
        double ua = al / (1.30 * ld[7]), uc = ac / (0.85 * ld[7]);
        return Math.sqrt(ua * ua + uc * uc) / lobe;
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
        double[][] deps = depCellsNear(st, cx, cz);
        List<double[]> fans = h3 < 63.0 + MFAN_TOP ? fansNear(cx, cz) : Collections.emptyList();
        List<double[]> lakeDs = lakeDeltasNear(st, cx, cz);
        if (deps.length == 0 && fans.isEmpty() && lakeDs.isEmpty()) return h3;
        double[] prof = MacroHydro.channelGeom(x, z);
        double inThreadW = (prof != null && prof[4] < 0.5)
            ? (1.0 - MacroErosion.sstep(prof[1] + 1.0, prof[1] + 10.0, prof[0])) : 0.0;
        double threadFade = 1.0 - inThreadW * MacroErosion.sstep(61.5, 62.5, h3Orig);
        if (!lakeDs.isEmpty()) {
            double baseLkH = h3;
            double bestLkH = h3;
            for (double[] ld : lakeDs) {
                double u = lakeDeltaU(ld, x, z);
                if (u >= 1.55) continue;
                double lakeLv = ld[6], sedFlux = ld[5], lr = ld[7];
                double al = (x - ld[0]) * ld[2] + (z - ld[1]) * ld[3];
                double fwdW = MacroErosion.sstep(-0.20 * lr, 0.15 * lr, al);
                if (fwdW <= 0.0) continue;
                double lakeThreadFade = 1.0 - inThreadW;
                if (lakeThreadFade <= 0.0) continue;
                double top = lakeLv + 0.25 + 0.42 * MacroErosion.sstep(6.0, 55.0, sedFlux);
                double surf = top - 2.8 * MacroErosion.sstep(0.22, 1.45, u);
                if (surf > baseLkH) {
                    double apW = 1.0 - MacroErosion.sstep(0.35, 1.55, u);
                    double wSpatial = apW * fwdW * lakeThreadFade;
                    double maxFill = (4.5 + 3.5 * MacroErosion.sstep(6.0, 55.0, sedFlux)) * wSpatial;
                    if (maxFill > 1e-4) {
                        double cand = baseLkH + Math.max(0.0, softMin(surf - baseLkH, maxFill, Math.min(2.5, maxFill)));
                        if (cand > bestLkH) bestLkH = cand;
                    }
                }
            }
            h3 = bestLkH;
        }
        if (threadFade > 0.0) {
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
                double[] dg = u < 1.3 ? deltaChannelGeom(mo, prof, x, z, al, seaW, h3Orig) : null;
                if (dg != null) {
                    double hw0 = dg[1], d = dg[0], jetW = dg[2];
                    boolean isJetExt = dg[3] > 0.5;
                    double hw = deltaMouthHalfWidth(hw0, fr, uSea, seaW, estW);
                    double flare = Math.max(1.0, hw / hw0);
                    double depth = (1.2 + 0.15 * Math.sqrt(mo[4]) + 1.1 * estW) * (1 - MacroErosion.sstep(0.65, 1.20, uSea) * seaW) / Math.sqrt(flare);
                    double rb = 1.45 * hw + 1.5;
                    double bed = 63.0 - depth + (depth + 1.2) * Math.min(1, (d / rb) * (d / rb));
                    double barW = 0.38 * hw * MacroErosion.sstep(6, 10, mo[4]) * (1 - MacroErosion.sstep(24, 30, mo[4]))
                        * MacroErosion.sstep(0.60, 0.80, uSea) * (1 - MacroErosion.sstep(1.02, 1.18, uSea)) * seaW;
                    double levee = 0.6 * Math.exp(-Math.pow((d - 1.4 * hw - 1) / (0.7 * hw + 1.5), 2))
                        * (1 - MacroErosion.sstep(0.15, 0.35, u)) * (1.0 - 0.85 * estW) * seaW;
                    double chanW = 1.0 - MacroErosion.sstep(0.85 * hw, 1.15 * hw, d);
                    double clampedBed = bed + (Math.min(bed, 61.80) - bed) * chanW;
                    double rawSideBed = Math.min(nh + levee * fdep, clampedBed);
                    double sideBed = isJetExt ? nh + (Math.max(h3Orig, rawSideBed) - nh) * jetW : rawSideBed;
                    if (barW > 1.0 && d < barW) {
                        double t = d / barW;
                        double barFrac = (1 - t * t) * MacroErosion.sstep(1.0, 2.5, barW) * fdep;
                        nh = sideBed + Math.max(0.0, 63.3 - sideBed) * barFrac;
                    } else {
                        nh = sideBed;
                    }
                    double tidalW = MacroErosion.sstep(rb - 1.5, rb + 2.5, d) * seaW;
                    if (tidalW > 1e-4 && nh > 61.35 && mo[4] >= 12.0 && u < 1.16) {
                        double tf = deltaTidalFactor(x, z, mo, u) * tidalW;
                        if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                    }
                } else if (seaW > 1e-4 && nh > 61.35 && mo[4] >= 12.0 && u < 1.16) {
                    double tf = deltaTidalFactor(x, z, mo, u) * seaW;
                    if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                }
                double fanBlend = MacroErosion.sstep(0.0, 0.5, land - h3);
                h3 = h3 + (nh - h3) * fanBlend;
            }
        }
        }
        double baseDeltaH = h3;
        double bestDeltaH = h3;
        for (double[] dc : deps) {
            double d = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1]));
            double rDelta = dc[2], rFan = dc[3], lvlC = dc[4], deltaW = dc[5], slope = dc[6], fanLip = dc[7];
            if (!Double.isNaN(deltaW)) {
                if (d <= rDelta && baseDeltaH < deltaW - DELTA_SUB) {
                    double surf = Math.min(deltaW - 1.0 - DELTA_SLOPE * d, deltaW - DELTA_SUB);
                    if (surf > baseDeltaH) {
                        double deltaThreadFade = 1.0 - inThreadW * MacroErosion.sstep(deltaW - 1.5, deltaW - 0.5, h3Orig);
                        double wDep = (1.0 - MacroErosion.sstep(0.65 * rDelta, rDelta, d)) * deltaThreadFade;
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
