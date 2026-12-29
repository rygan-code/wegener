package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import static com.wegener.hydro.MacroHydro.*;

/**
 * Polyline generation, Howard-Knutson super-reach meander evolution, neck cutoffs & oxbow
 * extraction, quadratic/cubic curve projections, corridor clearance, and sea-mouth trimming.
 */
final class MeanderEngine {
    private MeanderEngine() {}

    /**
     * 0080n 蜿蜒河道折线（扭曲空间；按段缓存）：二次贝塞尔中线沿法向偏移 m 后的折线，到它求真实距离。
     * 用户"河流的蜿蜒程度还是不够"：审阅实测 3 格河段蜿蜒度中位 1.05（真实一般河流 1.1–1.5、平原曲流 1.5–2+）。
     * 原小尺度蜿蜒摆幅 ≤ 2.5 倍半宽（≤~18 格）、波长 ~240 格，正弦估算只多 ~2%；且按"法向偏移后的法向距离"算，摆幅一大弯道处距离失真。
     * <ul>
     * <li>偏移 m = Σ_k a_k·noise_k(中线点)：固定格距 MW_K 的几层值噪声，权重按河宽挑（格距 ≈ 12 倍半宽 = 真实曲流半波长 ~6 倍全宽），
     *     a_k ≈ MEANDER_REL·格距——摆幅约半个半波长；格距不随河宽连续变 → 相位不跳（0080i 锯齿的教训）；</li>
     * <li>× 平原系数 1/(1 + 坡度/MEANDER_FLAT)：平原大弯、山区少弯；</li>
     * <li>taper：1 = 段尾收到 0（支流并入主干那一点）、2 = 两端收到 0（三角洲汊道从主干分出、末端入海）。</li>
     * </ul>
     * 中线点、法向、河宽在相邻段的公共端点处一致（C1 衔接、流量同式插值）→ 偏移连续。
     */
    /** 干河床（Wadi/Arroyo）暴洪满岸行洪带平面标度半宽（Leopold–Wolman λ ∝ W_bf），与聚流入口/拓扑审计唯一同源。 */
    static double washPlanformWidth(double q) {
        return 4.2 + 2.0 * Math.sqrt(Math.max(0.0, q));
    }

    /** 干河床温和摆动系数（保持宽浅干谷典型低-中蜿蜒度 ~1.12–1.25，不长湿润大河 Ω 弯），与聚流入口/拓扑审计唯一同源。 */
    static double planformLatScale(boolean wash) {
        return wash ? 0.72 : 1.0;
    }

    static Poly poly(State st, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn) {
        return poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn,
            Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
    }

    static Poly poly(State st, double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn,
                     int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return polyInternal(st, false, p0x, p0z, p1x, p1z, p1x, p1z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn,
            selfCx, selfCz, inCx, inCz, outCx, outCz);
    }

    static Poly polyCubic(State st, double p0x, double p0z, double c1x, double c1z, double c2x, double c2z,
                          double p2x, double p2z, double q0, double q1, double q2, double est, boolean wash,
                          double cq, int taper, double[] jn,
                          int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return polyInternal(st, true, p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, q0, q1, q2, est, wash, cq, taper, jn,
            selfCx, selfCz, inCx, inCz, outCx, outCz);
    }

    static Poly polyInternal(State st, boolean cubic, double p0x, double p0z, double c1x, double c1z,
                                     double c2x, double c2z, double p2x, double p2z,
                                     double q0, double q1, double q2, double est, boolean wash, double cq, int taper, double[] jn,
                                     int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        long k = Double.doubleToLongBits(p0x) * 31 + Double.doubleToLongBits(p0z);
        k = k * 31 + Double.doubleToLongBits(c1x); k = k * 31 + Double.doubleToLongBits(c1z);
        if (cubic) {
            k = k * 31 + 0xC0B1C5L;
            k = k * 31 + Double.doubleToLongBits(c2x); k = k * 31 + Double.doubleToLongBits(c2z);
        }
        k = k * 31 + Double.doubleToLongBits(p2x); k = k * 31 + Double.doubleToLongBits(p2z);
        k = k * 31 + Double.doubleToLongBits(q0); k = k * 31 + Double.doubleToLongBits(q1); k = k * 31 + Double.doubleToLongBits(q2);
        k = k * 31 + Double.doubleToLongBits(est); k = k * 31 + (wash ? 1 : 0); k = k * 31 + taper;
        k = k * 31 + selfCx; k = k * 31 + selfCz;
        k = k * 31 + inCx; k = k * 31 + inCz;
        k = k * 31 + outCx; k = k * 31 + outCz;
        if (jn != null) for (double v : jn) k = k * 31 + Double.doubleToLongBits(v);
        k = HashKeys.mix(k);
        Poly cached = st.poly.get(k);
        if (cached != null) return cached;
        double len;
        if (cubic) {
            len = HydroState.hypotFast(c1x - p0x, c1z - p0z)
                + HydroState.hypotFast(c2x - c1x, c2z - c1z)
                + HydroState.hypotFast(p2x - c2x, p2z - c2z);
        } else {
            double dp10x = c1x - p0x, dp10z = c1z - p0z, dp21x = p2x - c1x, dp21z = p2z - c1z;
            len = Math.sqrt(dp10x * dp10x + dp10z * dp10z) + Math.sqrt(dp21x * dp21x + dp21z * dp21z);
        }
        // 点距随河宽：最细一层半波长 ~12 倍半宽，点距取其 1/4（夹在 POLY_STEP..12）——大河少点（W5 冷启动余量）
        double wq = HydroSolver.planformHalfWidth(Math.max(q0, Math.max(q1, q2)) + jnPosSum(jn));
        double step = Math.max(POLY_STEP, Math.min(12, MEANDER_PER_W * wq / 4));
        int n = Math.max(8, Math.min(200, (int) (len / step)));
        double[] xs = new double[n + 1], zs = new double[n + 1], ts = new double[n + 1], kap = new double[n + 1];
        double ax = p0x - 2 * c1x + p2x, az = p0z - 2 * c1z + p2z, bvx = 2 * (c1x - p0x), bvz = 2 * (c1z - p0z);
        double cax = cubic ? (-p0x + 3.0 * c1x - 3.0 * c2x + p2x) : 0.0;
        double caz = cubic ? (-p0z + 3.0 * c1z - 3.0 * c2z + p2z) : 0.0;
        double cbx = cubic ? (3.0 * (p0x - 2.0 * c1x + c2x)) : 0.0;
        double cbz = cubic ? (3.0 * (p0z - 2.0 * c1z + c2z)) : 0.0;
        double ccx = cubic ? (3.0 * (c1x - p0x)) : 0.0;
        double ccz = cubic ? (3.0 * (c1z - p0z)) : 0.0;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        // 平原系数只在两端与控制点求、二次插值（公共端点处与相邻段同值 → 连续；逐点求 4 次平滑面是冷启动大头）
        double lw0 = lowland(p0x, p0z);
        double lw1 = cubic ? lowland(0.5 * (c1x + c2x), 0.5 * (c1z + c2z)) : lowland(c1x, c1z);
        double lw2 = lowland(p2x, p2z);
        boolean useCorridor = selfCx != Integer.MIN_VALUE;
        double selfMinX = useCorridor ? selfCx * (double) CELL : 0.0, selfMaxX = selfMinX + CELL;
        double selfMinZ = useCorridor ? selfCz * (double) CELL : 0.0, selfMaxZ = selfMinZ + CELL;
        double amax = 0;
        double[] bxArr = new double[n + 1], bzArr = new double[n + 1];
        double[] txArr = new double[n + 1], tzArr = new double[n + 1];
        double[] nxArr = new double[n + 1], nzArr = new double[n + 1];
        double[] latArr = new double[n + 1], corCapArr = new double[n + 1];
        double[] kapBArr = new double[n + 1];
        double[] lwArr = new double[n + 1], tfArr = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n, a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
            double bx, bz, tgx, tgz, ddx, ddz;
            if (cubic) {
                bx = ((cax * t + cbx) * t + ccx) * t + p0x;
                bz = ((caz * t + cbz) * t + ccz) * t + p0z;
                tgx = (3.0 * cax * t + 2.0 * cbx) * t + ccx;
                tgz = (3.0 * caz * t + 2.0 * cbz) * t + ccz;
                ddx = 6.0 * cax * t + 2.0 * cbx;
                ddz = 6.0 * caz * t + 2.0 * cbz;
            } else {
                bx = ax * t * t + bvx * t + p0x;
                bz = az * t * t + bvz * t + p0z;
                tgx = 2 * ax * t + bvx;
                tgz = 2 * az * t + bvz;
                ddx = 2 * ax;
                ddz = 2 * az;
            }
            double btl = Math.sqrt(tgx * tgx + tgz * tgz);
            double tl = btl;
            if (tl < 1e-9) { tgx = p2x - p0x; tgz = p2z - p0z; tl = Math.max(1e-9, Math.sqrt(tgx * tgx + tgz * tgz)); }
            double q = Math.max(0, qAt(t, q0, q1, q2, jn));
            // 干河床（Wadi/Arroyo）平面曲流波长按暴洪满岸行洪带宽度（Leopold–Wolman λ ∝ W_bf）标度，避免 2m 细沟尺度钉死在 512m 正交网格弦线上
            double w = wash ? washPlanformWidth(q) : HydroSolver.planformHalfWidth(q);
            // taper 2（三角洲汊道）0080o 起两端都收；taper 6（有机弯曲分流汉道）起于主干(=0)、中段自由弯曲、末尾收零落入外海
            double tf = taper == 1 ? 1 - HydroState.sstep01((t - 0.6) / 0.4)
                : taper == 2 ? HydroState.sstep01(t / 0.4) * (1 - HydroState.sstep01((t - 0.6) / 0.4))
                : taper == 3 ? HydroState.sstep01(t / 0.35)
                : taper == 4 ? 1 - HydroState.sstep01(t / 0.45)
                : taper == 5 ? 0.0
                : taper == 6 ? HydroState.sstep01(t / 0.30) * (1 - HydroState.sstep01((t - 0.70) / 0.30))
                : 1;
            double lw = a0 * lw0 + a1 * lw1 + a2 * lw2;
            if (est == EST_SEA && (taper == 0 || taper == 3)) {
                // 平原入海段（lw 高）保留 42% 残余惯性弯曲消除尺画运河；陡崖海岸（lw 低）仍完整压直保持悬崖瀑布入海口
                double plainSeaW = HydroState.sstep01((lw - 0.35) / 0.35);
                double seaDamp = 1.0 - 0.42 * plainSeaW;
                double tStart = 0.45 + 0.10 * plainSeaW;
                tf *= 1.0 - seaDamp * HydroState.sstep01((t - tStart) / (1.0 - tStart));
            } else if ((est == EST_LAKE
                    || (outCx != Integer.MIN_VALUE && outCz != Integer.MIN_VALUE
                        && HydroSolver.cell(st, outCx, outCz).lake && !HydroSolver.cell(st, outCx, outCz).dryLake))
                    && (taper == 0 || taper == 3)) {
                tf *= 1.0 - HydroState.sstep01((t - 0.55) / 0.45);
            }
            if (taper == 0 && inCx != Integer.MIN_VALUE && inCz != Integer.MIN_VALUE && MacroLakes.isExorheicWetLakeCell(st, inCx, inCz)) {
                tf *= HydroState.sstep01(t / 0.35);
            }
            if ((taper == 0 || taper == 3) && inCx != Integer.MIN_VALUE && inCz != Integer.MIN_VALUE
                    && KarstAndMarshHost.isKarstStaticCandidate(st, inCx, inCz) && HydroSolver.cell(st, inCx, inCz).karst) {
                tf *= HydroState.sstep01(t / 0.35);
            }
            if ((taper == 0 || taper == 1) && outCx != Integer.MIN_VALUE && outCz != Integer.MIN_VALUE
                    && KarstAndMarshHost.isKarstStaticCandidate(st, outCx, outCz) && HydroSolver.cell(st, outCx, outCz).karst) {
                tf *= 1.0 - HydroState.sstep01((t - 0.65) / 0.35);
            }
            double tx = tgx / tl, tz = tgz / tl;
            double nx = -tz, nz = tx;
            double lat = meanderOffset(st, bx, bz, w) * planformLatScale(wash) * lw * tf;
            double absLat = Math.abs(lat);
            double corCap = 220.0;
            if (useCorridor && absLat > 5.6) {
                boolean skipByInterior = absLat <= 154.0
                    && bx >= selfMinX && bx <= selfMaxX && bz >= selfMinZ && bz <= selfMaxZ
                    && Math.min(Math.min(bx - selfMinX, selfMaxX - bx), Math.min(bz - selfMinZ, selfMaxZ - bz)) >= absLat * (1.0 / 0.294);
                if (!skipByInterior) {
                    double wOut = HydroState.sstep01((t - 0.15) / 0.70);
                    double dCorridor;
                    if (wOut <= 0.0) {
                        dCorridor = corridorClearance(st, bx, bz, inCx, inCz, selfCx, selfCz);
                    } else if (wOut >= 1.0) {
                        dCorridor = corridorClearance(st, bx, bz, selfCx, selfCz, outCx, outCz);
                    } else {
                        double d0 = corridorClearance(st, bx, bz, inCx, inCz, selfCx, selfCz);
                        double d1 = corridorClearance(st, bx, bz, selfCx, selfCz, outCx, outCz);
                        dCorridor = (1.0 - wOut) * d0 + wOut * d1;
                    }
                    if (Double.isFinite(dCorridor) && dCorridor < 1e6) {
                        corCap = Math.min(corCap, Math.max(8.0, 0.42 * dCorridor));
                    }
                    lat = clampMeanderLat(lat, dCorridor);
                } else if (bx >= selfMinX && bx <= selfMaxX && bz >= selfMinZ && bz <= selfMaxZ) {
                    double cellMargin = Math.min(Math.min(bx - selfMinX, selfMaxX - bx), Math.min(bz - selfMinZ, selfMaxZ - bz));
                    corCap = Math.min(corCap, Math.max(8.0, 0.42 * cellMargin));
                }
            } else if (absLat > 154.0) {
                lat = clampMeanderLat(lat, Double.POSITIVE_INFINITY);
            }
            if (btl > 1.0) {
                double kapB = (tgx * ddz - tgz * ddx) / (btl * btl * btl);
                kapBArr[i] = kapB;
                double prod = lat * kapB;
                if (prod > 0.45) {
                    double iw = HydroState.sstep01(t / 0.15) * (1.0 - HydroState.sstep01((t - 0.85) / 0.15));
                    double softProd = 0.45 + 0.15 * Math.tanh((prod - 0.45) / 0.15);
                    double latLim = softProd / kapB;
                    lat += (latLim - lat) * iw;
                }
            }
            bxArr[i] = bx; bzArr[i] = bz;
            txArr[i] = tx; tzArr[i] = tz;
            nxArr[i] = nx; nzArr[i] = nz;
            latArr[i] = lat; corCapArr[i] = corCap;
            lwArr[i] = lw; tfArr[i] = tf;
            ts[i] = t;
        }
        // 0.6.0：Run-15 1D DP（S=16, K=15）沿地形谷底寻优（干河床同时对缓坡洪积扇/微地形浅槽开放，消除 512m 网格直尺线）
        double dpLwCap = wash ? 0.992 : 0.90;
        if (!cubic && taper != 5 && taper != 6 && n >= 8 && Math.min(lw0, Math.min(lw1, lw2)) < dpLwCap) {
            final int dpS = 16;
            final int dpHalfK = 7;
            final int dpK = 15;
            double[] stCap = new double[dpS + 1];
            double[] maxR = new double[dpS + 1];
            double[] hillArr = new double[dpS + 1];
            double[] hBaseArr = new double[dpS + 1];
            double[] foldEnvArr = new double[dpS + 1];
            double[][] bxSt = new double[dpS + 1][2];
            int[] idxSt = new int[dpS + 1];
            stCap[0] = 154.0;
            stCap[dpS] = 154.0;
            double maxActiveR = 0.0;
            double[] rug = new double[4];
            double[] hf = new double[2];
            for (int sk = 1; sk < dpS; sk++) {
                double stT = sk / (double) dpS;
                int idx = Math.max(1, Math.min(n - 1, (int) Math.round(stT * n)));
                idxSt[sk] = idx;
                stCap[sk] = 154.0;
                double corFade = 1.0;
                if (useCorridor) {
                    double wOut = HydroState.sstep01((ts[idx] - 0.15) / 0.70);
                    double dCorridor;
                    if (wOut <= 0.0) {
                        dCorridor = corridorClearance(st, bxArr[idx], bzArr[idx], inCx, inCz, selfCx, selfCz);
                    } else if (wOut >= 1.0) {
                        dCorridor = corridorClearance(st, bxArr[idx], bzArr[idx], selfCx, selfCz, outCx, outCz);
                    } else {
                        double d0 = corridorClearance(st, bxArr[idx], bzArr[idx], inCx, inCz, selfCx, selfCz);
                        double d1 = corridorClearance(st, bxArr[idx], bzArr[idx], selfCx, selfCz, outCx, outCz);
                        dCorridor = (1.0 - wOut) * d0 + wOut * d1;
                    }
                    if (Double.isFinite(dCorridor) && dCorridor < 1e6) {
                        stCap[sk] = Math.min(154.0, Math.max(0.0, 0.36 * dCorridor));
                        corFade = HydroState.sstep01((dCorridor - 24.0) / 40.0);
                    }
                }
                double hillW = 1.0 - lwArr[idx];
                double effHillW = wash ? Math.max(hillW, 0.55 * HydroState.sstep01((0.992 - lwArr[idx]) / 0.14)) : hillW;
                hillArr[sk] = effHillW;
                if (effHillW <= 0.08 || tfArr[idx] <= 0.05 || corFade <= 1e-3) continue;
                double env = HydroState.sstep01(stT / 0.14) * (1.0 - HydroState.sstep01((stT - 0.86) / 0.14));
                if (env <= 1e-3) continue;
                double bxW = bxArr[idx], bzW = bzArr[idx];
                bxSt[sk][0] = bxW;
                bxSt[sk][1] = bzW;
                com.wegener.terrain.Relief.heightAndFoldInto(bxW, bzW, hf);
                double hBase = hf[0];
                hBaseArr[sk] = hBase;
                if (hBase <= SEA + 3.0 || Double.isFinite(MacroLakes.nearWetLakeLevel(st, bxW, bzW))) continue;
                com.wegener.terrain.Relief.ruggednessInto(bxW, bzW, rug);
                foldEnvArr[sk] = rug[3];
                double span = (rug[3] > 6.0 || rug[1] > 6.0) ? (48.0 + 92.0 * effHillW) : (38.0 + 78.0 * effHillW);
                double rSk = Math.min(0.45 * stCap[sk], span) * tfArr[idx] * corFade * HydroState.sstep01((effHillW - 0.08) / 0.35) * env;
                maxR[sk] = rSk;
                if (rSk > maxActiveR) maxActiveR = rSk;
            }
            stCap[0] = stCap[1];
            stCap[dpS] = stCap[dpS - 1];
            if (maxActiveR >= 2.0) {
                double[][] uGrid = new double[dpS + 1][dpK];
                double[][] hEff = new double[dpS + 1][dpK];
                double[] hMin = new double[dpS + 1];
                double[][] dp = new double[dpS + 1][dpK];
                int[][] prev = new int[dpS + 1][dpK];
                for (int sk = 0; sk <= dpS; sk++) {
                    java.util.Arrays.fill(dp[sk], 1e18);
                    java.util.Arrays.fill(prev[sk], dpHalfK);
                    if (sk == 0 || sk == dpS || maxR[sk] < 2.0) {
                        hMin[sk] = 0.0;
                        continue;
                    }
                    int idx = idxSt[sk];
                    double rSk = maxR[sk];
                    double bxW = bxSt[sk][0], bzW = bxSt[sk][1];
                    double hBase = hBaseArr[sk], foldEnv = foldEnvArr[sk];
                    double mn = 1e18;
                    for (int dk = 0; dk < dpK; dk++) {
                        double u = ((dk - dpHalfK) / (double) dpHalfK) * rSk;
                        uGrid[sk][dk] = u;
                        double px = bxW + u * nxArr[idx];
                        double pz = bzW + u * nzArr[idx];
                        com.wegener.terrain.Relief.heightAndFoldInto(px, pz, hf);
                        double hCand = hf[0];
                        double foldPen = foldEnv > 6.0 ? 2.20 * hf[1] : 0.0;
                        double coastPen = (hBase > SEA + 3.0 && hCand < SEA + 1.0) ? 300.0 : 0.0;
                        double he = hCand + foldPen + coastPen;
                        hEff[sk][dk] = he;
                        if (he < mn) mn = he;
                    }
                    hMin[sk] = mn < 1e17 ? mn : 0.0;
                }
                dp[0][dpHalfK] = 0.0;
                double dsSeg = Math.max(16.0, HydroState.hypotFast(p2x - p0x, p2z - p0z) / dpS);
                for (int sk = 1; sk <= dpS; sk++) {
                    boolean activeS = sk < dpS && maxR[sk] >= 2.0;
                    double wElev = 0.85 + 2.2 * hillArr[sk];
                    for (int dk = 0; dk < dpK; dk++) {
                        if (!activeS && dk != dpHalfK) continue;
                        double uk = uGrid[sk][dk];
                        double elevCost = activeS ? wElev * Math.max(0.0, hEff[sk][dk] - hMin[sk]) : 0.0;
                        double cent = activeS ? 0.0022 * uk * uk / (1.0 + 2.0 * hillArr[sk]) : 0.0;
                        int jLo = Math.max(0, dk - 3), jHi = Math.min(dpK - 1, dk + 3);
                        for (int j = jLo; j <= jHi; j++) {
                            if (dp[sk - 1][j] >= 1e17) continue;
                            double du = uk - uGrid[sk - 1][j];
                            double bend = 0.45 * (du * du) / Math.max(8.0, dsSeg);
                            double cand = dp[sk - 1][j] + dsSeg + bend + elevCost + cent;
                            if (cand < dp[sk][dk]) {
                                dp[sk][dk] = cand;
                                prev[sk][dk] = j;
                            }
                        }
                    }
                }
                double[] uPath = new double[dpS + 1];
                int curK = dpHalfK;
                for (int sk = dpS; sk >= 0; sk--) {
                    uPath[sk] = uGrid[sk][curK];
                    curK = prev[sk][curK];
                }
                double[] uSm = new double[dpS + 1];
                for (int pass = 0; pass < 3; pass++) {
                    uSm[0] = 0.0;
                    uSm[dpS] = 0.0;
                    for (int sk = 1; sk < dpS; sk++) {
                        uSm[sk] = 0.25 * uPath[sk - 1] + 0.50 * uPath[sk] + 0.25 * uPath[sk + 1];
                    }
                    System.arraycopy(uSm, 0, uPath, 0, dpS + 1);
                }
                double[] thArr = new double[n + 1];
                for (int i = 1; i < n; i++) {
                    double fK = ts[i] * dpS;
                    int ks = Math.max(0, Math.min(dpS - 1, (int) fK));
                    double uK = Math.max(0.0, Math.min(1.0, fK - ks));
                    double p0 = uPath[Math.max(0, ks - 1)];
                    double p1 = uPath[ks];
                    double p2 = uPath[ks + 1];
                    double p3 = uPath[Math.min(dpS, ks + 2)];
                    double u2 = uK * uK, u3 = u2 * uK;
                    thArr[i] = 0.5 * ((2.0 * p1)
                            + (-p0 + p2) * uK
                            + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * u2
                            + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * u3);
                }
                double[] thSm = new double[n + 1];
                for (int pass = 0; pass < 2; pass++) {
                    thSm[0] = 0.0;
                    thSm[n] = 0.0;
                    for (int i = 1; i < n; i++) {
                        thSm[i] = 0.25 * thArr[i - 1] + 0.50 * thArr[i] + 0.25 * thArr[i + 1];
                    }
                    System.arraycopy(thSm, 0, thArr, 0, n + 1);
                }
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double fK = t * dpS;
                    int ks = Math.max(0, Math.min(dpS - 1, (int) fK));
                    double uK = Math.max(0.0, Math.min(1.0, fK - ks));
                    double thDelta = thArr[i];
                    double capI = stCap[ks] + (stCap[ks + 1] - stCap[ks]) * uK;
                    // thDelta 已以无蜿蜒基线 (bxW,bzW) 为原点寻得谷底，山地段以两端 C1 平滑包络抑制原随机蜿蜒避免越谷上脊与过零跳变
                    double seekEnv = HydroState.sstep01(t / 0.14) * (1.0 - HydroState.sstep01((t - 0.86) / 0.14));
                    double seekW = seekEnv * HydroState.sstep01(((1.0 - lwArr[i]) - 0.12) / 0.38);
                    if (Math.abs(thDelta) > 1e-9 || seekW > 1e-6) {
                        double thCap = Math.max(Math.abs(latArr[i]), Math.min(capI, 154.0));
                        double latNew = Math.max(-thCap, Math.min(thCap, thDelta + latArr[i] * (1.0 - 0.80 * seekW)));
                        double kapB = kapBArr[i];
                        if (kapB != 0.0) {
                            double prod = latNew * kapB;
                            if (prod > 0.45) {
                                double iw = HydroState.sstep01(t / 0.15) * (1.0 - HydroState.sstep01((t - 0.85) / 0.15));
                                double softProd = 0.45 + 0.15 * Math.tanh((prod - 0.45) / 0.15);
                                double latLim = softProd / kapB;
                                latNew += (latLim - latNew) * iw;
                            }
                        }
                        latArr[i] = latNew;
                        if (corCapArr[i] < thCap) corCapArr[i] = thCap;
                    }
                }
            }
        }
        double[] lonArr = new double[n + 1];
        double lonMax = 0.0;
        double reachChord = Math.max(64.0, HydroState.hypotFast(p2x - p0x, p2z - p0z));
        for (int i = 1; i < n; i++) {
            double t = ts[i];
            double iw = HydroState.sstep01(t / 0.18) * (1.0 - HydroState.sstep01((t - 0.82) / 0.18));
            double kinoW = iw * tfArr[i] * HydroState.sstep01((lwArr[i] - 0.45) / 0.40);
            if (kinoW <= 1e-4) continue;
            double ds = Math.max(1.0, 0.5 * (
                HydroState.hypotFast(bxArr[i] - bxArr[i - 1], bzArr[i] - bzArr[i - 1])
                + HydroState.hypotFast(bxArr[i + 1] - bxArr[i], bzArr[i + 1] - bzArr[i])));
            double dLatDs = Math.max(-1.6, Math.min(1.6, (latArr[i + 1] - latArr[i - 1]) / (2.0 * ds)));
            double absL = Math.abs(latArr[i]);
            double lonOmega = -0.42 * latArr[i] * dLatDs;
            double lonSkew = 0.24 * (absL * absL) / (absL + 18.0);
            double lonRaw = (lonOmega + lonSkew) * kinoW;
            double lonCorBound = Math.sqrt(Math.max(0.0, corCapArr[i] * corCapArr[i] - latArr[i] * latArr[i]));
            double endCap = lonRaw >= 0.0 ? 0.55 * (1.0 - t) * reachChord : 0.55 * t * reachChord;
            double lonLim = Math.min(Math.min(0.65 * absL + 12.0, lonCorBound), endCap);
            double lon = lonLim > 1e-6 ? lonLim * Math.tanh(lonRaw / lonLim) : 0.0;
            lonArr[i] = lon;
            if (Math.abs(lon) > lonMax) lonMax = Math.abs(lon);
        }
        double lonScale = 1.0;
        double minClr = Math.max(8.0, 2.5 * wq);
        double minClr2 = minClr * minClr;
        // 冲积平原牛轭湖截弯统一仅由本征 Kinoshita 切角积分引擎产出（彻底禁用旧笛卡尔截弯路径）
        boolean cutApplied = false;
        CutoffRaw[] cutoffs = NO_CUTOFF_RAWS;
        {
            int segIdxGap = Math.max(3, (int) Math.ceil((2.4 * minClr) / Math.max(1.0, step)));
            for (int attempt = 0; attempt < 4; attempt++) {
                for (int i = 0; i <= n; i++) {
                    double l = lonArr[i] * lonScale;
                    xs[i] = bxArr[i] + nxArr[i] * latArr[i] + txArr[i] * l;
                    zs[i] = bzArr[i] + nzArr[i] * latArr[i] + tzArr[i] * l;
                }
                if (lonScale <= 0.0 || lonMax <= 1.0) break;
                boolean conflict = false;
                for (int i = 0; i < n - 1 && !conflict; i++) {
                    double ax0 = xs[i], az0 = zs[i], ax1 = xs[i + 1], az1 = zs[i + 1];
                    double sMinX = Math.min(ax0, ax1), sMaxX = Math.max(ax0, ax1);
                    double sMinZ = Math.min(az0, az1), sMaxZ = Math.max(az0, az1);
                    for (int j = i + 2; j < n; j++) {
                        double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                        if (Math.max(bx0, bx1) >= sMinX && Math.min(bx0, bx1) <= sMaxX
                                && Math.max(bz0, bz1) >= sMinZ && Math.min(bz0, bz1) <= sMaxZ
                                && segIntersectParam(ax0, az0, ax1, az1, bx0, bz0, bx1, bz1) != null) {
                            conflict = true;
                            break;
                        }
                    }
                }
                for (int i = 0; i <= n && !conflict; i++) {
                    double px = xs[i], pz = zs[i];
                    for (int j = 0; j < n; j++) {
                        if (j > i - segIdxGap && j < i + segIdxGap) continue;
                        double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                        if (px < Math.min(bx0, bx1) - minClr || px > Math.max(bx0, bx1) + minClr
                                || pz < Math.min(bz0, bz1) - minClr || pz > Math.max(bz0, bz1) + minClr) {
                            continue;
                        }
                        double ex = bx1 - bx0, ez = bz1 - bz0;
                        double l2 = ex * ex + ez * ez;
                        double u = l2 > 0.0 ? Math.max(0.0, Math.min(1.0, ((px - bx0) * ex + (pz - bz0) * ez) / l2)) : 0.0;
                        double dx = bx0 + ex * u - px, dz = bz0 + ez * u - pz;
                        if (dx * dx + dz * dz < minClr2) {
                            conflict = true;
                            break;
                        }
                    }
                }
                if (!conflict) break;
                lonScale = attempt == 2 ? 0.0 : lonScale * 0.5;
            }
            for (int i = 0; i <= n; i++) {
                amax = Math.max(amax, HydroState.hypotFast(latArr[i], lonArr[i] * lonScale));
                minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]); minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
            }
        }
        double arcLen = 0;
        for (int i = 1; i < n; i++) {   // 离散有符号曲率（左弯正）与真实弧长
            double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
            double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
            arcLen += l1;
            if (i == n - 1) arcLen += l2;
            kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
        }
        if (n == 1) {
            double sx1 = xs[1] - xs[0], sz1 = zs[1] - zs[0];
            arcLen = Math.sqrt(sx1 * sx1 + sz1 * sz1);
        }
        kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
        // 巨河急弯曲率限幅：前 2 遍有界抑制内部弯幅，后续对内部折线节点做有界光顺，保证 |κ|·W < 0.70（端点 i=0,n 严格锚定不变）
        for (int cPass = 0; cPass < 6 && n >= 3; cPass++) {
            double maxKW = 0.0;
            for (int i = 1; i < n; i++) {
                if (ts[i] < 0.15 || ts[i] > 0.85) continue;
                double wEst = 1.35 * Discharge.halfWidth(qAt(ts[i], q0, q1, q2, jn));
                double kw = Math.abs(kap[i]) * wEst;
                if (kw > maxKW) maxKW = kw;
            }
            if (maxKW <= 0.68) break;
            if (!cutApplied && cPass < 2) {
                double damp = 0.66 / maxKW;
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double iw = HydroState.sstep01(t / 0.15) * (1.0 - HydroState.sstep01((t - 0.85) / 0.15));
                    double fScale = 1.0 - (1.0 - damp) * iw;
                    double latBase = (1.0 - t) * latArr[0] + t * latArr[n];
                    double capI = corCapArr[i];
                    if (latBase > capI) latBase = capI;
                    else if (latBase < -capI) latBase = -capI;
                    latArr[i] = latBase + (latArr[i] - latBase) * fScale;
                    lonArr[i] *= fScale;
                    double l = lonArr[i] * lonScale;
                    xs[i] = bxArr[i] + nxArr[i] * latArr[i] + txArr[i] * l;
                    zs[i] = bzArr[i] + nzArr[i] * latArr[i] + tzArr[i] * l;
                }
            } else {
                double alpha = Math.min(0.45, 0.50 * (1.0 - 0.64 / maxKW));
                double[] smX = new double[n + 1], smZ = new double[n + 1];
                smX[0] = xs[0]; smZ[0] = zs[0];
                smX[n] = xs[n]; smZ[n] = zs[n];
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double iw = HydroState.sstep01(t / 0.15) * (1.0 - HydroState.sstep01((t - 0.85) / 0.15));
                    double w = alpha * iw;
                    smX[i] = xs[i] + (0.5 * (xs[i - 1] + xs[i + 1]) - xs[i]) * w;
                    smZ[i] = zs[i] + (0.5 * (zs[i - 1] + zs[i + 1]) - zs[i]) * w;
                }
                System.arraycopy(smX, 1, xs, 1, n - 1);
                System.arraycopy(smZ, 1, zs, 1, n - 1);
            }
            minX = Double.MAX_VALUE; maxX = -Double.MAX_VALUE; minZ = Double.MAX_VALUE; maxZ = -Double.MAX_VALUE;
            amax = 0.0;
            for (int i = 0; i <= n; i++) {
                int biRef = cutApplied ? Math.min(bxArr.length - 1, Math.max(0, (int) Math.round(ts[i] * (bxArr.length - 1)))) : i;
                amax = Math.max(amax, HydroState.hypotFast(xs[i] - bxArr[biRef], zs[i] - bzArr[biRef]));
                minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
                minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
            }
            arcLen = 0.0;
            for (int i = 1; i < n; i++) {
                double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
                double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                arcLen += l1;
                if (i == n - 1) arcLen += l2;
                kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
            }
            kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
        }
        // 若基础贝塞尔急拐（如 135° D8 折角）在弯幅归零后仍致巨河 |κ|·W > 0.68，对内部节点做有界对称拉普拉斯光顺（端点严格锚定）
        if (n >= 4) {
            double[] tmpX = null, tmpZ = null;
            for (int sPass = 0; sPass < 24; sPass++) {
                double maxIntKW = 0.0;
                for (int i = 1; i < n; i++) {
                    if (ts[i] < 0.15 || ts[i] > 0.85) continue;
                    double wEst = 1.35 * Discharge.halfWidth(qAt(ts[i], q0, q1, q2, jn));
                    double kw = Math.abs(kap[i]) * wEst;
                    if (kw > maxIntKW) maxIntKW = kw;
                }
                if (maxIntKW <= 0.68) break;
                if (tmpX == null) {
                    tmpX = new double[n + 1];
                    tmpZ = new double[n + 1];
                }
                double cwMax = Math.min(0.18, 0.24 * (1.0 - 0.65 / maxIntKW));
                tmpX[0] = xs[0]; tmpZ[0] = zs[0];
                tmpX[n] = xs[n]; tmpZ[n] = zs[n];
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double cw = cwMax * HydroState.sstep01(t / 0.18) * (1.0 - HydroState.sstep01((t - 0.82) / 0.18));
                    double cxPt = (1.0 - t) * xs[0] + t * xs[n];
                    double czPt = (1.0 - t) * zs[0] + t * zs[n];
                    tmpX[i] = xs[i] + (cxPt - xs[i]) * cw;
                    tmpZ[i] = zs[i] + (czPt - zs[i]) * cw;
                }
                System.arraycopy(tmpX, 1, xs, 1, n - 1);
                System.arraycopy(tmpZ, 1, zs, 1, n - 1);
                for (int i = 1; i < n; i++) {
                    double t = ts[i];
                    double rw = 0.5 * HydroState.sstep01(t / 0.08) * (1.0 - HydroState.sstep01((t - 0.92) / 0.08));
                    double mx = 0.5 * (xs[i - 1] + xs[i + 1]);
                    double mz = 0.5 * (zs[i - 1] + zs[i + 1]);
                    tmpX[i] = xs[i] + (mx - xs[i]) * rw;
                    tmpZ[i] = zs[i] + (mz - zs[i]) * rw;
                }
                System.arraycopy(tmpX, 1, xs, 1, n - 1);
                System.arraycopy(tmpZ, 1, zs, 1, n - 1);
                minX = Double.MAX_VALUE; maxX = -Double.MAX_VALUE; minZ = Double.MAX_VALUE; maxZ = -Double.MAX_VALUE;
                amax = 0.0;
                for (int i = 0; i <= n; i++) {
                    int biRef = cutApplied ? Math.min(bxArr.length - 1, Math.max(0, (int) Math.round(ts[i] * (bxArr.length - 1)))) : i;
                    amax = Math.max(amax, HydroState.hypotFast(xs[i] - bxArr[biRef], zs[i] - bzArr[biRef]));
                    minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
                    minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
                }
                arcLen = 0.0;
                for (int i = 1; i < n; i++) {
                    double ex1 = xs[i] - xs[i - 1], ez1 = zs[i] - zs[i - 1], ex2 = xs[i + 1] - xs[i], ez2 = zs[i + 1] - zs[i];
                    double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                    arcLen += l1;
                    if (i == n - 1) arcLen += l2;
                    kap[i] = l1 < 1e-9 || l2 < 1e-9 ? 0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
                }
                kap[0] = kap[Math.min(1, n)]; kap[n] = kap[Math.max(0, n - 1)];
            }
        }
        Poly pl = finalizePoly(xs, zs, ts, kap, minX, maxX, minZ, maxZ, amax, lw0, lw1, lw2, arcLen, cutoffs);
        if (st.poly.size() > CACHE_MAX) st.poly.clear();
        st.poly.put(k, pl);
        return pl;
    }

    static Poly finalizePoly(double[] xs, double[] zs, double[] ts, double[] kap,
                                     double minX, double maxX, double minZ, double maxZ, double amax,
                                     double lw0, double lw1, double lw2, double arcLen, CutoffRaw[] cutoffs) {
        int n = xs.length - 1;
        Poly pl = new Poly();
        pl.xs = xs; pl.zs = zs; pl.ts = ts; pl.kap = kap;
        double[] segLen = new double[n], invSl2 = new double[n];
        for (int i = 0; i < n; i++) {
            double ex = xs[i + 1] - xs[i], ez = zs[i + 1] - zs[i];
            double sl2 = ex * ex + ez * ez;
            segLen[i] = Math.sqrt(sl2);
            invSl2[i] = sl2 > 0.0 ? 1.0 / sl2 : 0.0;
        }
        pl.segLen = segLen;
        pl.invSl2 = invSl2;
        pl.minX = minX; pl.maxX = maxX; pl.minZ = minZ; pl.maxZ = maxZ; pl.amax = amax;
        pl.lw0 = lw0; pl.lw1 = lw1; pl.lw2 = lw2;
        pl.arcLen = Math.max(1.0, arcLen);
        pl.cutoffs = cutoffs != null ? cutoffs : NO_CUTOFF_RAWS;
        int chunks = (n + POLY_CHUNK - 1) / POLY_CHUNK;
        pl.chunks = chunks;
        pl.cMinX = new double[chunks]; pl.cMaxX = new double[chunks];
        pl.cMinZ = new double[chunks]; pl.cMaxZ = new double[chunks];
        for (int g = 0; g < chunks; g++) {
            int i0 = g * POLY_CHUNK, i1 = Math.min(n, i0 + POLY_CHUNK);
            double gMinX = Double.MAX_VALUE, gMaxX = -Double.MAX_VALUE, gMinZ = Double.MAX_VALUE, gMaxZ = -Double.MAX_VALUE;
            for (int i = i0; i <= i1; i++) {
                double xi = xs[i], zi = zs[i];
                if (xi < gMinX) gMinX = xi;
                if (xi > gMaxX) gMaxX = xi;
                if (zi < gMinZ) gMinZ = zi;
                if (zi > gMaxZ) gMaxZ = zi;
            }
            pl.cMinX[g] = gMinX; pl.cMaxX[g] = gMaxX; pl.cMinZ[g] = gMinZ; pl.cMaxZ[g] = gMaxZ;
        }
        return pl;
    }

    /** 0080o 沿段流量：二次/线性插值 + 各并入/分流点（jn = {t, ΔQ, …}）处平滑台阶（守恒扣流可为负，整体非负）。 */
    static double qAt(double t, double q0, double q1, double q2, double[] jn) {
        double q = (1 - t) * (1 - t) * q0 + 2 * t * (1 - t) * q1 + t * t * q2;
        if (jn != null) for (int i = 0; i + 1 < jn.length; i += 2) q += jn[i + 1] * HydroState.sstep01((t - jn[i]) / JOIN_RAMP + 0.5);
        return Math.max(0.0, q);
    }

    static double jnSum(double[] jn) {
        double s = 0;
        if (jn != null) for (int i = 1; i < jn.length; i += 2) s += jn[i];
        return s;
    }

    static double jnPosSum(double[] jn) {
        double s = 0;
        if (jn != null) for (int i = 1; i < jn.length; i += 2) if (jn[i] > 0.0) s += jn[i];
        return s;
    }

    static final CutoffRaw[] NO_CUTOFF_RAWS = new CutoffRaw[0];

    static final class CutoffRaw {
        final double[] rawX, rawZ;
        final double orient, t0, t1, tMid, lwMid;
        final double midX, midZ, upX, upZ, upTx, upTz, dnX, dnZ, dnTx, dnTz;
        final double neckMidX, neckMidZ, outNx, outNz, lobeDepth, neckDist, loopArcLen;
        final double minX, maxX, minZ, maxZ;
        final double lv, lvDrop, q, sedFlux, cutoffAge;
        CutoffRaw(double[] rawX, double[] rawZ, double orient, double t0, double t1, double tMid, double lwMid,
                  double midX, double midZ, double upX, double upZ, double upTx, double upTz,
                  double dnX, double dnZ, double dnTx, double dnTz,
                  double neckMidX, double neckMidZ, double outNx, double outNz,
                  double lobeDepth, double neckDist, double loopArcLen,
                  double minX, double maxX, double minZ, double maxZ,
                  double lv, double lvDrop, double q, double sedFlux, double cutoffAge) {
            this.rawX = rawX; this.rawZ = rawZ; this.orient = orient;
            this.t0 = t0; this.t1 = t1; this.tMid = tMid; this.lwMid = lwMid;
            this.midX = midX; this.midZ = midZ;
            this.upX = upX; this.upZ = upZ; this.upTx = upTx; this.upTz = upTz;
            this.dnX = dnX; this.dnZ = dnZ; this.dnTx = dnTx; this.dnTz = dnTz;
            this.neckMidX = neckMidX; this.neckMidZ = neckMidZ; this.outNx = outNx; this.outNz = outNz;
            this.lobeDepth = lobeDepth; this.neckDist = neckDist; this.loopArcLen = loopArcLen;
            this.minX = minX; this.maxX = maxX; this.minZ = minZ; this.maxZ = maxZ;
            this.lv = lv; this.lvDrop = lvDrop; this.q = q; this.sedFlux = sedFlux;
            this.cutoffAge = cutoffAge;
        }
    }

    static final class SuperReachSlice {
        final int inCx, inCz, outCx, outCz;
        final double p0x, p0z, p1x, p1z, p2x, p2z;
        final double l0, l1, l2, q0, q1, q2;
        final Poly pl;
        SuperReachSlice(int inCx, int inCz, int outCx, int outCz,
                        double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                        double l0, double l1, double l2, double q0, double q1, double q2, Poly pl) {
            this.inCx = inCx; this.inCz = inCz; this.outCx = outCx; this.outCz = outCz;
            this.p0x = p0x; this.p0z = p0z; this.p1x = p1x; this.p1z = p1z; this.p2x = p2x; this.p2z = p2z;
            this.l0 = l0; this.l1 = l1; this.l2 = l2; this.q0 = q0; this.q1 = q1; this.q2 = q2;
            this.pl = pl;
        }
    }

    static final SuperReachSlice[] NO_SUPER_SLICES = new SuperReachSlice[0];

    static int[] dominantPlainInflow(State st, int cx, int cz) {
        int dMask = ChannelNetwork.d8InMask(st, cx, cz);
        double bestQ = -1.0;
        int bestUx = 0, bestUz = 0;
        boolean bestClean = false;
        for (int u = 0; u < 8; u++) {
            if ((dMask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            HCell up = HydroSolver.cell(st, ux, uz);
            if (up.lake) {
                if (!up.dryLake && MacroLakes.isExorheicWetLakeCell(st, ux, uz)) {
                    double qL = HydroSolver.flow(st, ux, uz);
                    if (qL >= SUSTAIN_Q && qL > bestQ) {
                        bestQ = qL;
                        bestClean = false;
                    }
                }
                continue;
            }
            if ((up.river || up.wash || up.karst) && up.dir == u) {
                double qIn = Math.max(0.0, up.q);
                if (qIn > bestQ) {
                    bestQ = qIn;
                    bestUx = ux;
                    bestUz = uz;
                    bestClean = up.river && !up.wash && !up.lake && !up.dryLake && !up.karst
                        && !KarstAndMarshHost.isKarstStaticCandidate(st, ux, uz) && InlandBasins.height(st, ux, uz) >= SEA + 1.8;
                }
            }
        }
        return bestClean ? new int[] {bestUx, bestUz} : null;
    }

    static boolean isPlainSuperNode(State st, int cx, int cz) {
        double hC = InlandBasins.height(st, cx, cz);
        if (hC < SEA + 1.8 || hC > 118.0) return false;
        HCell c = HydroSolver.cell(st, cx, cz);
        if (!c.river || c.wash || c.lake || c.dryLake || c.karst || c.dir < 0 || c.dir > 7) return false;
        if (HydroSolver.planformHalfWidth(c.q) < 4.5 || !Double.isFinite(c.level)) return false;
        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
        if (InlandBasins.isOpenOceanAt(ccx, ccz) || lowland(ccx, ccz) < 0.68 || KarstAndMarshHost.marshCellAt(st, cx, cz) != null) return false;
        if (KarstAndMarshHost.isKarstStaticCandidate(st, cx, cz)) return false;

        int dnx = cx + NEIGHBORS[c.dir][0], dnz = cz + NEIGHBORS[c.dir][1];
        double dnH = InlandBasins.height(st, dnx, dnz);
        if (dnH < SEA + 1.8 || dnH > 118.0) return false;
        HCell dn = HydroSolver.cell(st, dnx, dnz);
        if (!dn.river || dn.wash || dn.lake || dn.dryLake || dn.karst || dn.dir < 0 || !Double.isFinite(dn.level)) return false;
        double lvC2 = HydroSolver.cellLevelPass2(st, cx, cz);
        double lvDn2 = HydroSolver.cellLevelPass2(st, dnx, dnz);
        if (lvC2 - lvDn2 > 3.2 || KarstAndMarshHost.marshCellAt(st, dnx, dnz) != null || KarstAndMarshHost.isKarstStaticCandidate(st, dnx, dnz)) return false;

        return dominantPlainInflow(st, cx, cz) != null;
    }

    static SuperReachSlice resolvePlainSuperSlice(State st, int cx, int cz) {
        if (!isPlainSuperNode(st, cx, cz)) return null;
        final int maxWalk = 24;
        int[][] back = new int[maxWalk + 1][2];
        int bCnt = 0;
        int curX = cx, curZ = cz;
        while (bCnt < maxWalk) {
            int[] up = dominantPlainInflow(st, curX, curZ);
            if (up == null || !isPlainSuperNode(st, up[0], up[1])) break;
            boolean loop = (up[0] == cx && up[1] == cz);
            for (int k = 0; k < bCnt && !loop; k++) {
                if (back[k][0] == up[0] && back[k][1] == up[1]) loop = true;
            }
            if (loop) break;
            curX = up[0]; curZ = up[1];
            back[bCnt][0] = curX; back[bCnt][1] = curZ;
            bCnt++;
        }
        int maxChain = 48;
        int[] chainX = new int[maxChain], chainZ = new int[maxChain];
        int m = 0;
        for (int k = bCnt - 1; k >= 0 && m < maxChain; k--) {
            chainX[m] = back[k][0]; chainZ[m] = back[k][1]; m++;
        }
        chainX[m] = cx; chainZ[m] = cz;
        int selfIdx = m++;
        curX = cx; curZ = cz;
        while (m < maxChain) {
            HCell hc = HydroSolver.cell(st, curX, curZ);
            if (hc.dir < 0 || hc.dir > 7) break;
            int nx = curX + NEIGHBORS[hc.dir][0], nz = curZ + NEIGHBORS[hc.dir][1];
            if (!isPlainSuperNode(st, nx, nz)) break;
            int[] dnDom = dominantPlainInflow(st, nx, nz);
            if (dnDom == null || dnDom[0] != curX || dnDom[1] != curZ) break;
            boolean loop = false;
            for (int k = 0; k < m; k++) {
                if (chainX[k] == nx && chainZ[k] == nz) { loop = true; break; }
            }
            if (loop) break;
            chainX[m] = nx; chainZ[m] = nz; m++;
            curX = nx; curZ = nz;
        }
        if (m < 1) return null;

        // 规范划分 1–4 格冲积本征超段（P6 序无关：优先 3–4 格组段以容纳 Leopold–Wolman 8.5–10.5B 完整大曲流，孤立格走 K=1）
        int chunkStart = -1, chunkLen = 0;
        int pos = 0;
        while (pos < m) {
            int rem = m - pos;
            int take = (rem <= 4) ? rem : ((rem <= 6) ? 3 : 4);
            if (selfIdx >= pos && selfIdx < pos + take) {
                chunkStart = pos;
                chunkLen = take;
                break;
            }
            pos += take;
        }
        if (chunkStart < 0 || chunkLen < 1) return null;

        int anchorCx = chainX[chunkStart], anchorCz = chainZ[chunkStart];
        long sKey = HydroState.key(anchorCx, anchorCz) ^ (chunkLen * 0x9E3779B97F4A7C15L);
        SuperReachSlice[] slices = st.superReaches.get(sKey);
        if (slices == null) {
            int[] subX = new int[chunkLen], subZ = new int[chunkLen];
            System.arraycopy(chainX, chunkStart, subX, 0, chunkLen);
            System.arraycopy(chainZ, chunkStart, subZ, 0, chunkLen);
            SuperReachSlice[] built = buildPlainSuperReach(st, subX, subZ);
            if (st.superReaches.size() > CACHE_MAX) st.superReaches.clear();
            SuperReachSlice[] prev = st.superReaches.putIfAbsent(sKey, built);
            slices = prev != null ? prev : built;
        }
        return slices.length == 0 ? null : slices[selfIdx - chunkStart];
    }

    static SuperReachSlice[] buildPlainSuperReach(State st, int[] subX, int[] subZ) {
        int K = subX.length;
        int[] upEnd = dominantPlainInflow(st, subX[0], subZ[0]);
        if (upEnd == null) return NO_SUPER_SLICES;
        int upCx = upEnd[0], upCz = upEnd[1];
        HCell lastC = HydroSolver.cell(st, subX[K - 1], subZ[K - 1]);
        int dnCx = subX[K - 1] + NEIGHBORS[lastC.dir][0], dnCz = subZ[K - 1] + NEIGHBORS[lastC.dir][1];

        int[] inCxA = new int[K], inCzA = new int[K], outCxA = new int[K], outCzA = new int[K];
        double[] p0xA = new double[K], p0zA = new double[K], p1xA = new double[K], p1zA = new double[K], p2xA = new double[K], p2zA = new double[K];
        double[] l0A = new double[K], l1A = new double[K], l2A = new double[K], q0A = new double[K], q1A = new double[K], q2A = new double[K];
        double[] sfA = new double[K];
        double[] cenX = new double[K], cenZ = new double[K];
        HCell[] hcA = new HCell[K];
        for (int m = 0; m < K; m++) {
            hcA[m] = HydroSolver.cell(st, subX[m], subZ[m]);
            double[] sn = ChannelNetwork.snappedCenter(st, subX[m], subZ[m]);
            cenX[m] = sn[0]; cenZ[m] = sn[1];
            sfA[m] = HydroSolver.cellSedFlux(subX[m], subZ[m]);
        }
        double[] snUp = ChannelNetwork.snappedCenter(st, upCx, upCz);
        HCell hcUp = HydroSolver.cell(st, upCx, upCz);
        double[] snDn = ChannelNetwork.snappedCenter(st, dnCx, dnCz);
        HCell hcDn = HydroSolver.cell(st, dnCx, dnCz);
        for (int m = 0; m < K; m++) {
            inCxA[m] = (m == 0) ? upCx : subX[m - 1];
            inCzA[m] = (m == 0) ? upCz : subZ[m - 1];
            outCxA[m] = (m == K - 1) ? dnCx : subX[m + 1];
            outCzA[m] = (m == K - 1) ? dnCz : subZ[m + 1];
            double uxS = (m == 0) ? snUp[0] : cenX[m - 1];
            double uzS = (m == 0) ? snUp[1] : cenZ[m - 1];
            double dxS = (m == K - 1) ? snDn[0] : cenX[m + 1];
            double dzS = (m == K - 1) ? snDn[1] : cenZ[m + 1];
            HCell uCell = (m == 0) ? hcUp : hcA[m - 1];
            HCell dCell = (m == K - 1) ? hcDn : hcA[m + 1];
            p0xA[m] = 0.5 * (uxS + cenX[m]); p0zA[m] = 0.5 * (uzS + cenZ[m]);
            p1xA[m] = cenX[m]; p1zA[m] = cenZ[m];
            p2xA[m] = 0.5 * (cenX[m] + dxS); p2zA[m] = 0.5 * (cenZ[m] + dzS);
            double lvM = HydroSolver.cellLevelPass2(st, subX[m], subZ[m]);
            double lvD = (m == K - 1) ? HydroSolver.cellLevelPass2(st, dnCx, dnCz) : HydroSolver.cellLevelPass2(st, subX[m + 1], subZ[m + 1]);
            l1A[m] = lvM;
            l0A[m] = (m == 0)
                ? HydroSolver.midLevel(st, HydroSolver.cellLevelPass2(st, inCxA[m], inCzA[m]), lvM, inCxA[m], inCzA[m], uCell.dir, 0.5 * (hcA[m].q + uCell.q))
                : l2A[m - 1];
            l2A[m] = HydroSolver.midLevel(st, lvM, lvD, subX[m], subZ[m], hcA[m].dir, 0.5 * (hcA[m].q + dCell.q));
            q0A[m] = Math.max(0.0, uCell.q);
            q2A[m] = Math.max(0.0, hcA[m].q);
            q1A[m] = 0.5 * (q0A[m] + q2A[m]);
        }

        double maxQ = q2A[K - 1];
        double wq = HydroSolver.planformHalfWidth(maxQ);
        // 1. 构造分段二次 Bezier 河谷基线表（nBase = K * 48）与精确边界偏移锚点（保障与邻格 0.000m 零缝隙拼接）
        int segBase = 48;
        int nBase = K * segBase;
        double[] bxB = new double[nBase + 1], bzB = new double[nBase + 1];
        double[] nxB = new double[nBase + 1], nzB = new double[nBase + 1];
        double[] kapB = new double[nBase + 1], lwB = new double[nBase + 1], wB = new double[nBase + 1];
        double[] corCapB = new double[nBase + 1], sBase = new double[nBase + 1];
        double[] lw0A = new double[K], lw1A = new double[K], lw2A = new double[K];
        for (int m = 0; m < K; m++) {
            lw0A[m] = m == 0 ? lowland(p0xA[m], p0zA[m]) : lw2A[m - 1];
            lw1A[m] = lowland(p1xA[m], p1zA[m]);
            lw2A[m] = lowland(p2xA[m], p2zA[m]);
        }
        double dCorStart = Double.POSITIVE_INFINITY, dCorEnd = Double.POSITIVE_INFINITY;
        for (int i = 0; i <= nBase; i++) {
            int m = i == nBase ? K - 1 : i / segBase;
            double tl = i == nBase ? 1.0 : (i - m * segBase) / (double) segBase;
            double a0 = (1.0 - tl) * (1.0 - tl), a1 = 2.0 * tl * (1.0 - tl), a2 = tl * tl;
            double ax = p0xA[m] - 2.0 * p1xA[m] + p2xA[m], az = p0zA[m] - 2.0 * p1zA[m] + p2zA[m];
            double bvx = 2.0 * (p1xA[m] - p0xA[m]), bvz = 2.0 * (p1zA[m] - p0zA[m]);
            double bx = ax * tl * tl + bvx * tl + p0xA[m];
            double bz = az * tl * tl + bvz * tl + p0zA[m];
            double tgx = 2.0 * ax * tl + bvx, tgz = 2.0 * az * tl + bvz;
            double ddx = 2.0 * ax, ddz = 2.0 * az;
            double btl = HydroState.hypotFast(tgx, tgz);
            double tlen = btl;
            if (tlen < 1e-9) {
                tgx = p2xA[m] - p0xA[m]; tgz = p2zA[m] - p0zA[m];
                tlen = Math.max(1e-9, HydroState.hypotFast(tgx, tgz));
            }
            double tx = tgx / tlen, tz = tgz / tlen;
            bxB[i] = bx; bzB[i] = bz;
            nxB[i] = -tz; nzB[i] = tx;
            kapB[i] = btl > 1.0 ? (tgx * ddz - tgz * ddx) / (btl * btl * btl) : 0.0;
            lwB[i] = a0 * lw0A[m] + a1 * lw1A[m] + a2 * lw2A[m];
            double q = Math.max(0.0, a0 * q0A[m] + a1 * q1A[m] + a2 * q2A[m]);
            wB[i] = HydroSolver.planformHalfWidth(q);
            double dCor = corridorClearanceTrunk(st, bx, bz, inCxA[m], inCzA[m], subX[m], subZ[m], outCxA[m], outCzA[m]);
            if (i == 0) dCorStart = corridorClearance(st, bx, bz, inCxA[0], inCzA[0], subX[0], subZ[0]);
            if (i == nBase) dCorEnd = corridorClearance(st, bx, bz, subX[K - 1], subZ[K - 1], outCxA[K - 1], outCzA[K - 1]);
            double corCap = 260.0;
            if (Double.isFinite(dCor) && dCor < 1e6) {
                corCap = Math.min(corCap, Math.max(12.0, 0.45 * dCor));
            }
            corCapB[i] = corCap;
            if (i > 0) sBase[i] = sBase[i - 1] + HydroState.hypotFast(bx - bxB[i - 1], bz - bzB[i - 1]);
        }
        double sTotal = sBase[nBase];
        if (sTotal < 64.0) return NO_SUPER_SLICES;
        double latBdry0 = clampMeanderLat(meanderOffset(st, bxB[0], bzB[0], wB[0]) * lwB[0], dCorStart);
        double latBdryN = clampMeanderLat(meanderOffset(st, bxB[nBase], bzB[nBase], wB[nBase]) * lwB[nBase], dCorEnd);

        // 2. Howard–Knutson (1984) / Ikeda–Parker–Sawai (1981) 非均质冲积漫滩曲率驱动河曲演化（IMEX 隐式-显式算子分裂）
        // 真实复现宽幅/波长高度不规则的非周期河曲、非对称胖圆弯道、动态颈缩截弯取直与多代迁移牛轭湖
        double[] lvDropA = new double[K];
        double sumLw = 0.0, sumLvDrop = 0.0;
        for (int m = 0; m < K; m++) {
            lvDropA[m] = Math.max(0.0, l0A[m] - l2A[m]);
            sumLvDrop += lvDropA[m];
            sumLw += (lw0A[m] + lw1A[m] + lw2A[m]) / 3.0;
        }
        double meanLw = sumLw / K;
        double meanLvDrop = sumLvDrop / K;
        double wMean = 0.5 * (wB[0] + wB[nBase]);
        double wScale = Math.min(28.0, wMean <= 18.0 ? wMean : 18.0 + 10.0 * Math.log(1.0 + (wMean - 18.0) / 10.0));
        double bEff = Math.max(16.0, 2.0 * wScale);
        double dsTarget = Math.max(8.0, Math.min(18.0, 0.52 * bEff));
        int maxVerts = Math.min(480, Math.max(180, K * 115));

        double startX = bxB[0] + nxB[0] * latBdry0, startZ = bzB[0] + nzB[0] * latBdry0;
        double endX = bxB[nBase] + nxB[nBase] * latBdryN, endZ = bzB[nBase] + nzB[nBase] * latBdryN;

        // 沿 Bezier 谷底基线铺设多尺度非周期初始沙坝微扰（端点严格锚定 0.000m 零缝隙）
        int initM = Math.max(24, Math.min(maxVerts - 1, (int) Math.round(sTotal / dsTarget)));
        double[] xs = new double[initM + 1], zs = new double[initM + 1];
        xs[0] = startX; zs[0] = startZ;
        xs[initM] = endX; zs[initM] = endZ;
        int bCursor = 0;
        for (int i = 1; i < initM; i++) {
            double u = (double) i / initM;
            double sQ = u * sTotal;
            while (bCursor < nBase - 1 && sBase[bCursor + 1] < sQ) bCursor++;
            double sp = Math.max(1e-9, sBase[bCursor + 1] - sBase[bCursor]);
            double uSeg = Math.max(0.0, Math.min(1.0, (sQ - sBase[bCursor]) / sp));
            double bx = bxB[bCursor] + (bxB[bCursor + 1] - bxB[bCursor]) * uSeg;
            double bz = bzB[bCursor] + (bzB[bCursor + 1] - bzB[bCursor]) * uSeg;
            double nx = nxB[bCursor] + (nxB[bCursor + 1] - nxB[bCursor]) * uSeg;
            double nz = nzB[bCursor] + (nzB[bCursor + 1] - nzB[bCursor]) * uSeg;
            double nl = Math.max(1e-9, HydroState.hypotFast(nx, nz));
            nx /= nl; nz /= nl;
            double corHere = corCapB[bCursor] + (corCapB[bCursor + 1] - corCapB[bCursor]) * uSeg;
            double lwHere = lwB[bCursor] + (lwB[bCursor + 1] - lwB[bCursor]) * uSeg;
            double plainW = HydroState.sstep01((lwHere - 0.56) / 0.16);
            double iw = HydroState.sstep01(u / 0.05) * (1.0 - HydroState.sstep01((u - 0.92) / 0.08));
            double initAmp = Math.min(0.28 * corHere, Math.min(34.0, 1.55 * bEff)) * plainW;
            double pert = iw * initAmp * (
                0.55 * HydroState.gradNoise(st.seed ^ 0xA1101L, bx, bz, 4.8 * bEff)
              + 0.50 * HydroState.gradNoise(st.seed ^ 0xA1102L, bx, bz, 9.5 * bEff)
              + 0.45 * HydroState.gradNoise(st.seed ^ 0xA1103L, bx, bz, 20.0 * bEff)
            );
            double latBdry = latBdry0 + (latBdryN - latBdry0) * u;
            double latInit = pert + latBdry * (1.0 - iw);
            double maxInitLat = Math.max(8.0, 0.58 * corHere);
            if (latInit > maxInitLat) latInit = maxInitLat;
            else if (latInit < -maxInitLat) latInit = -maxInitLat;
            xs[i] = bx + nx * latInit;
            zs[i] = bz + nz * latInit;
        }

        // 物理演化时长 τ_target：由冲积低平度、纵比降、流域盆地演化阶段与流段自由度共同决定（零温度硬截断）
        double midBx = bxB[nBase / 2], midBz = bzB[nBase / 2];
        double flatBonus = 1.0 - HydroState.sstep01((meanLvDrop - 0.30) / 2.20);
        double plainBonus = HydroState.sstep01((meanLw - 0.68) / 0.22);
        double basinStage = 0.5 + 0.5 * HydroState.gradNoise(st.seed ^ 0x4E11L, midBx, midBz, 1250.0);
        double kScale = K == 1 ? 0.56 : (K == 2 ? 0.86 : 1.0);
        double tauTarget = kScale * (19.0 + 7.5 * flatBonus + 4.5 * plainBonus + 9.0 * basinStage);
        // 超巨型河道（q >= 45）按真实大宽深比保持宏阔平缓摆幅
        if (maxQ >= 45.0) {
            double giantDamp = 1.0 - 0.35 * HydroState.sstep01((maxQ - 45.0) / 90.0);
            tauTarget *= giantDamp;
        }

        // Howard–Knutson 经典参数：lagLen = max(26m, 1.55*B) 对应主导弧波长 ~12.8B，天然形成胖圆 Ω 曲流与截弯
        double lagLen = Math.max(26.0, 1.55 * bEff);
        double minLoopL = Math.max(105.0, 11.5 * wScale);
        double maxLoopL = Math.max(660.0, 44.0 * wScale);
        double dBreach = Math.max(22.0, 4.6 * wScale);
        double minNeck = Math.max(18.0, 2.8 * wScale);
        double curDs = sTotal / initM;

        java.util.ArrayList<EvoCutoff> evoCuts = null;
        double[] projOut = new double[7]; // {uProg, lat, corCap, lw, kapBase, nxBase, nzBase}
        double[][] resBuf = new double[2][];
        double tau = 0.0;
        int maxSteps = K == 1 ? 45 : 88;
        int step = 0;

        while (tau < tauTarget && step < maxSteps) {
            int n = xs.length;
            double[] r0 = new double[n];
            double[] eArr = new double[n];
            double[] satArr = new double[n];
            double[] nxA = new double[n], nzA = new double[n];
            double[] dsA = new double[n];
            double[] uProgA = new double[n], latA = new double[n], corA = new double[n], kapBaseA = new double[n];
            double[] bxNA = new double[n], bzNA = new double[n];

            for (int i = 1; i < n - 1; i++) {
                double ax = xs[i] - xs[i - 1], az = zs[i] - zs[i - 1];
                double bx = xs[i + 1] - xs[i], bz = zs[i + 1] - zs[i];
                double cx = xs[i + 1] - xs[i - 1], cz = zs[i + 1] - zs[i - 1];
                double l1 = HydroState.hypotFast(ax, az), l2 = HydroState.hypotFast(bx, bz), l3 = HydroState.hypotFast(cx, cz);
                dsA[i] = 0.5 * (l1 + l2);
                double tl = Math.max(1e-9, l3);
                double tx = cx / tl, tz = cz / tl;
                nxA[i] = tz; nzA[i] = -tx;
                double cross = ax * bz - az * bx;
                double kap = 2.0 * cross / Math.max(1e-6, l1 * l2 * l3);
                double kB = kap * bEff;
                // Hickin–Nanson (1975) / Howard–Knutson (1984) 弯道流分离非线性饱和
                double satF = 1.0 / (1.0 + 0.45 * kB * kB);
                double kSat = kB * satF;
                satArr[i] = satF;

                projectOnSuperBaseline(xs[i], zs[i], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
                double uProg = projOut[0], lat = projOut[1], corHere = projOut[2], lwHere = projOut[3];
                double kapBase = projOut[4], nxBase = projOut[5], nzBase = projOut[6];
                uProgA[i] = uProg; latA[i] = lat; corA[i] = corHere; kapBaseA[i] = kapBase;
                bxNA[i] = nxBase; bzNA[i] = nzBase;

                // 非均质漫滩岸坡抗蚀性 E(x, z)（疏松河漫滩砂 vs 黏性古泥岩透镜体）
                double n1 = HydroState.gradNoise(st.seed ^ 0xE201L, xs[i], zs[i], Math.max(115.0, 6.2 * bEff));
                double n2 = HydroState.gradNoise(st.seed ^ 0xE202L, xs[i], zs[i], Math.max(52.0, 2.8 * bEff));
                double eHet = Math.exp(0.70 * n1 + 0.40 * n2);
                // 冲积漫滩边界与基岩谷壁抗蚀性约束（Howard 1992）
                double plainW = HydroState.sstep01((lwHere - 0.54) / 0.16);
                eHet *= (0.08 + 0.92 * plainW);
                double latAbs = Math.abs(lat);
                if (latAbs > 0.58 * corHere) {
                    double bluff = 1.0 - HydroState.sstep01((latAbs - 0.58 * corHere) / (0.30 * corHere));
                    eHet *= (0.06 + 0.94 * bluff);
                }
                double innerFold = lat * kapBase;
                if (innerFold > 0.34) {
                    double foldDamp = 1.0 - HydroState.sstep01((innerFold - 0.34) / 0.24);
                    eHet *= (0.12 + 0.88 * foldDamp);
                }
                // 废弃牛轭湖黏土栓记忆：降低已被淤塞古河道的再侵蚀速率（自然偏转现行河道）
                if (evoCuts != null) {
                    double plugR2 = (2.1 * bEff) * (2.1 * bEff);
                    for (int oc = 0; oc < evoCuts.size(); oc++) {
                        EvoCutoff ec = evoCuts.get(oc);
                        for (int a = 0; a < ec.anchorX.length; a++) {
                            double odx = xs[i] - ec.anchorX[a], odz = zs[i] - ec.anchorZ[a];
                            if (odx * odx + odz * odz < plugR2) {
                                eHet *= 0.28;
                                break;
                            }
                        }
                    }
                }
                eArr[i] = eHet;
                r0[i] = eHet * kSat;
            }

            // 下游指数滞后卷积 R_lag（Howard–Knutson 核心不稳定项 +Γ·R_lag）
            double[] rLagA = new double[n];
            double[] iwA = new double[n];
            double num = r0[Math.min(n - 2, 2)] * 0.85, den = 0.85;
            double maxForce = 0.0;
            double endTaperIn = K == 1 ? 0.11 : 0.075;
            double endTaperOut = K == 1 ? 0.12 : 0.085;
            for (int i = 1; i < n - 1; i++) {
                double decay = Math.exp(-dsA[i] / lagLen);
                num = num * decay + r0[i] * (1.0 - decay);
                den = den * decay + (1.0 - decay);
                double rLag = den > 1e-6 ? (num / den) : r0[i];
                rLagA[i] = rLag;
                double uEnd = (double) i / (n - 1);
                double iw = HydroState.sstep01(uEnd / endTaperIn) * (1.0 - HydroState.sstep01((uEnd - (1.0 - endTaperOut)) / endTaperOut));
                iwA[i] = iw;
                double fMag = Math.abs(2.5 * rLag * iw);
                if (fMag > maxForce) maxForce = fMag;
            }

            // 全局统一自适应时间步（零逐点 Eikonal 截断，严格保持 Howard–Knutson 连续偏微分方程）
            double dtMaxMove = 0.85 * curDs / Math.max(0.20, maxForce);
            double dtEff = Math.min(Math.min(0.85 * bEff, dtMaxMove), (tauTarget - tau) * bEff);
            if (dtEff < 1e-6) break;

            double tx0 = nzB[0], tz0 = -nxB[0];
            double txN = nzB[nBase], tzN = -nxB[nBase];
            double[] rhsX = new double[n], rhsZ = new double[n], diffC = new double[n];
            rhsX[0] = startX; rhsZ[0] = startZ;
            rhsX[n - 1] = endX; rhsZ[n - 1] = endZ;
            for (int i = 1; i < n - 1; i++) {
                double move = (2.5 * rLagA[i]) * dtEff * iwA[i];
                double dx = move * nxA[i], dz = move * nzA[i];
                double nxBase = bxNA[i], nzBase = bzNA[i];
                double txBase = nzBase, tzBase = -nxBase;
                double lat = latA[i], corHere = corA[i];
                double latAbs = Math.abs(lat);
                double vLat = dx * nxBase + dz * nzBase;
                double vAlong = dx * txBase + dz * tzBase;
                if (latAbs > 0.66 * corHere && (lat * vLat > 0.0)) {
                    double res = 1.0 - HydroState.sstep01((latAbs - 0.66 * corHere) / (0.18 * corHere));
                    vLat *= res;
                    vAlong *= (0.35 + 0.65 * res);
                }
                double innerFold = lat * kapBaseA[i];
                if (innerFold > 0.40 && (lat * vLat > 0.0)) {
                    double resF = 1.0 - HydroState.sstep01((innerFold - 0.40) / 0.14);
                    vLat *= resF;
                }
                // 双向端界纵向防倒卷：禁止超段首尾弯道越界侵入相邻超段格界（根除连续超段边界互穿）
                if (uProgA[i] < 0.12 && vAlong < 0.0) {
                    vAlong *= HydroState.sstep01((uProgA[i] - 0.02) / 0.10);
                }
                if (uProgA[i] > 0.88 && vAlong > 0.0) {
                    vAlong *= 1.0 - HydroState.sstep01((uProgA[i] - 0.88) / 0.10);
                }
                double rx = xs[i] + vLat * nxBase + vAlong * txBase;
                double rz = zs[i] + vLat * nzBase + vAlong * tzBase;
                // 严格走廊与端界半空间护栏：保证任何顶点既不越过 corCap 也不跨出首尾正交界平面
                double newLat = lat + vLat;
                double maxLatHard = Math.max(8.0, 0.85 * corHere);
                if (Math.abs(newLat) > maxLatHard) {
                    double pull = Math.signum(newLat) * maxLatHard - newLat;
                    rx += pull * nxBase;
                    rz += pull * nzBase;
                }
                if (uProgA[i] < 0.20) {
                    double fwd0 = (rx - startX) * tx0 + (rz - startZ) * tz0;
                    if (fwd0 < 1.5) {
                        rx += (1.5 - fwd0) * tx0;
                        rz += (1.5 - fwd0) * tz0;
                    }
                }
                if (uProgA[i] > 0.80) {
                    double bwdN = (rx - endX) * txN + (rz - endZ) * tzN;
                    if (bwdN > -1.5) {
                        rx -= (bwdN + 1.5) * txN;
                        rz -= (bwdN + 1.5) * tzN;
                    }
                }
                rhsX[i] = rx;
                rhsZ[i] = rz;
                double diffSat = 0.28 + 0.72 * satArr[i];
                double eDiff = Math.max(0.30, eArr[i]);
                diffC[i] = 1.0 * eDiff * bEff * diffSat * dtEff * iwA[i];
            }

            // IMEX 第 2 步：无条件稳定 O(M) 三对角隐式曲线缩短扩散（|Ω| = 1.0）
            double invDs2 = 1.0 / Math.max(1.0, curDs * curDs);
            double[] nextX = new double[n], nextZ = new double[n];
            solveTridiagCurveDiffusion(rhsX, diffC, invDs2, nextX);
            solveTridiagCurveDiffusion(rhsZ, diffC, invDs2, nextZ);

            double[] meta = resampleSuperCurve(nextX, nextZ, dsTarget, maxVerts, resBuf);
            xs = resBuf[0]; zs = resBuf[1];
            curDs = meta[1];
            tau += dtEff / bEff;
            step++;

            // 动态颈缩截弯取直（Sylvester et al. 2019 实时截弯：每步循环切除所有颈宽 <= dBreach 的环，杜绝自交堆叠）
            if (tau >= 3.5) {
                for (int cutIter = 0; cutIter < 4; cutIter++) {
                    int m = xs.length - 1;
                    double[] cum = new double[m + 1];
                    for (int i = 1; i <= m; i++) cum[i] = cum[i - 1] + HydroState.hypotFast(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
                    int iMin = Math.max(4, (int) Math.ceil((K > 1 ? 0.05 : 0.09) * m));
                    int iMax = Math.min(m - 4, (int) Math.floor((K > 1 ? 0.95 : 0.91) * m));
                    int minSpan = Math.max(7, (int) Math.ceil(minLoopL / Math.max(4.0, curDs)));
                    if (iMax - iMin <= minSpan) break;
                    int stride = m > 150 ? 2 : 1;
                    int bestI = -1, bestJ = -1;
                    double bestNeck = Double.POSITIVE_INFINITY;
                    for (int i = iMin; i <= iMax - minSpan; i += stride) {
                        double xi = xs[i], zi = zs[i];
                        for (int j = i + minSpan; j <= iMax; j += stride) {
                            double dx = xs[j] - xi;
                            if (Math.abs(dx) > dBreach) continue;
                            double dz = zs[j] - zi;
                            if (Math.abs(dz) > dBreach) continue;
                            double loopL = cum[j] - cum[i];
                            if (loopL < minLoopL) continue;
                            double nk = HydroState.hypotFast(dx, dz);
                            if (nk <= dBreach && nk < bestNeck) {
                                bestNeck = nk; bestI = i; bestJ = j;
                            }
                        }
                    }
                    if (bestI < 0) break;
                    if (stride > 1) {
                        int rI0 = Math.max(iMin, bestI - 1), rI1 = Math.min(iMax - minSpan, bestI + 1);
                        int rJ0 = Math.max(iMin + minSpan, bestJ - 1), rJ1 = Math.min(iMax, bestJ + 1);
                        for (int ii = rI0; ii <= rI1; ii++) {
                            for (int jj = Math.max(ii + minSpan, rJ0); jj <= rJ1; jj++) {
                                double nk = HydroState.hypotFast(xs[jj] - xs[ii], zs[jj] - zs[ii]);
                                if (nk < bestNeck && (cum[jj] - cum[ii]) >= minLoopL) {
                                    bestNeck = nk; bestI = ii; bestJ = jj;
                                }
                            }
                        }
                    }
                    int s0 = bestI, s1 = bestJ;
                    while ((HydroState.hypotFast(xs[s1] - xs[s0], zs[s1] - zs[s0]) < minNeck
                            || (cum[s1] - cum[s0]) / Math.max(1.0, HydroState.hypotFast(xs[s1] - xs[s0], zs[s1] - zs[s0])) > 7.8)
                            && s0 > iMin && s1 < iMax) {
                        s0--; s1++;
                    }
                    double neck = HydroState.hypotFast(xs[s1] - xs[s0], zs[s1] - zs[s0]);
                    double loopL = cum[s1] - cum[s0];
                    double ratio = loopL / Math.max(1.0, neck);

                    // 判定是否符合经典单叶牛轭湖形态（不符合的复合自靠环仍照常截弯以保活河道零自交，但不入牛轭湖列表）
                    double[] lobe = evalLoopLobe(xs, zs, s0, s1);
                    int pIn = Math.max(0, s0 - 2), pOut = Math.min(m, s1 + 2);
                    double utx = xs[s0] - xs[pIn], utz = zs[s0] - zs[pIn];
                    double utl = Math.max(1e-9, HydroState.hypotFast(utx, utz)); utx /= utl; utz /= utl;
                    double dtx = xs[pOut] - xs[s1], dtz = zs[pOut] - zs[s1];
                    double dtl = Math.max(1e-9, HydroState.hypotFast(dtx, dtz)); dtx /= dtl; dtz /= dtl;

                    if (lobe != null && loopL <= maxLoopL && ratio >= 2.95 && ratio <= 9.0
                            && lobe[0] >= Math.max(36.0, 3.6 * wScale) && lobe[1] <= 0.34 * lobe[0]
                            && lobe[0] / Math.max(neck, 2.0 * wScale) >= 0.65
                            && (evoCuts == null || evoCuts.size() < 6)) {
                        int lenRaw = s1 - s0 + 1;
                        double[] rx = new double[lenRaw], rz = new double[lenRaw];
                        System.arraycopy(xs, s0, rx, 0, lenRaw);
                        System.arraycopy(zs, s0, rz, 0, lenRaw);
                        int peakLocal = Math.max(1, Math.min(lenRaw - 2, (int) lobe[2] - s0));
                        if (evoCuts == null) evoCuts = new java.util.ArrayList<>(4);
                        evoCuts.add(new EvoCutoff(
                            rx, rz, tau, loopL, neck, lobe[0], peakLocal,
                            utx, utz, dtx, dtz
                        ));
                    }

                    // 三次 Hermite 平滑桥接截弯取直段并重采样，活河道继续向下一步演化
                    double hdl = 0.34 * neck;
                    double h1x = xs[s0] + hdl * utx, h1z = zs[s0] + hdl * utz;
                    double h2x = xs[s1] - hdl * dtx, h2z = zs[s1] - hdl * dtz;
                    int bm = Math.max(3, Math.min(48, (int) Math.ceil(neck / Math.max(4.0, curDs))));
                    int newN = s0 + bm + (m - s1);
                    double[] nxs = new double[newN + 1], nzs = new double[newN + 1];
                    System.arraycopy(xs, 0, nxs, 0, s0 + 1);
                    System.arraycopy(zs, 0, nzs, 0, s0 + 1);
                    for (int k = 1; k < bm; k++) {
                        double u = (double) k / bm, om = 1.0 - u;
                        nxs[s0 + k] = om * om * om * xs[s0] + 3.0 * om * om * u * h1x + 3.0 * om * u * u * h2x + u * u * u * xs[s1];
                        nzs[s0 + k] = om * om * om * zs[s0] + 3.0 * om * om * u * h1z + 3.0 * om * u * u * h2z + u * u * u * zs[s1];
                    }
                    System.arraycopy(xs, s1, nxs, s0 + bm, m - s1 + 1);
                    System.arraycopy(zs, s1, nzs, s0 + bm, m - s1 + 1);
                    double[] m2 = resampleSuperCurve(nxs, nzs, dsTarget, maxVerts, resBuf);
                    xs = resBuf[0]; zs = resBuf[1];
                    curDs = m2[1];
                }
            }
        }

        // 演化收尾：2 遍温和三对角曲率圆顺（消除最后一步截弯桥接折角，严格锚定两端点）
        for (int pass = 0; pass < 2; pass++) {
            int n = xs.length;
            double[] diffEnd = new double[n];
            double dVal = 0.42 * curDs * curDs;
            for (int i = 1; i < n - 1; i++) diffEnd[i] = dVal;
            double[] sx = new double[n], sz = new double[n];
            double invD2 = 1.0 / Math.max(1.0, curDs * curDs);
            solveTridiagCurveDiffusion(xs, diffEnd, invD2, sx);
            solveTridiagCurveDiffusion(zs, diffEnd, invD2, sz);
            xs = sx; zs = sz;
        }
        xs[0] = startX; zs[0] = startZ;
        xs[xs.length - 1] = endX; zs[zs.length - 1] = endZ;

        // 自交安全复核：若短环偶发贴近，做最多 3 轮附加平滑，仍冲突则回退单格基线
        double minClr = Math.max(8.0, 2.5 * wq);
        double minClr2 = minClr * minClr;
        if (hasSelfConflict(xs, zs, minClr, minClr2)) {
            boolean fixed = false;
            for (int rPass = 0; rPass < 3; rPass++) {
                int n = xs.length;
                double[] diffFix = new double[n];
                double dVal = 1.25 * curDs * curDs;
                for (int i = 1; i < n - 1; i++) diffFix[i] = dVal;
                double[] sx = new double[n], sz = new double[n];
                double invD2 = 1.0 / Math.max(1.0, curDs * curDs);
                solveTridiagCurveDiffusion(xs, diffFix, invD2, sx);
                solveTridiagCurveDiffusion(zs, diffFix, invD2, sz);
                xs = sx; zs = sz;
                if (!hasSelfConflict(xs, zs, minClr, minClr2)) { fixed = true; break; }
            }
            if (!fixed) return NO_SUPER_SLICES;
        }

        // 实点走廊净空复核：检验最终折线实点到邻近异脉/旁支的距离，防止大河摆动侵入邻格汇入支流
        for (int i = 1; i < xs.length - 1; i++) {
            projectOnSuperBaseline(xs[i], zs[i], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
            int cm = Math.min(K - 1, Math.max(0, (int) Math.floor(projOut[0] * K)));
            double dCorPt = corridorClearanceTrunk(st, xs[i], zs[i], inCxA[cm], inCzA[cm], subX[cm], subZ[cm], outCxA[cm], outCzA[cm]);
            if (Double.isFinite(dCorPt) && dCorPt < Math.max(18.0, 1.35 * wq)) {
                return NO_SUPER_SLICES;
            }
        }

        // 重建严格单调推进参数 resTs ∈ [0, 1]（融合基线投影与弧长推进，保障每格边界 m/K 唯一零缝隙切片）
        int finalN = xs.length - 1;
        double[] resTs = new double[finalN + 1];
        double[] cumFinal = new double[finalN + 1];
        for (int i = 1; i <= finalN; i++) {
            cumFinal[i] = cumFinal[i - 1] + HydroState.hypotFast(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        double totalFinalArc = Math.max(1e-6, cumFinal[finalN]);
        resTs[0] = 0.0;
        resTs[finalN] = 1.0;
        for (int i = 1; i < finalN; i++) {
            projectOnSuperBaseline(xs[i], zs[i], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
            double uMix = 0.72 * projOut[0] + 0.28 * (cumFinal[i] / totalFinalArc);
            double minT = resTs[i - 1] + 1e-6;
            double maxT = 1.0 - (finalN - i) * 1e-6;
            resTs[i] = Math.max(minT, Math.min(maxT, uMix));
        }

        // 3. 对演化全程截弯提取的候选古河曲做地质存续复核（冲积平原平坦度 + 现行河道再侵蚀淘汰 + 真实物理 cutoffAge）
        CutoffRaw[] raws = NO_CUTOFF_RAWS;
        if (evoCuts != null && !evoCuts.isEmpty()) {
            java.util.ArrayList<CutoffRaw> valid = new java.util.ArrayList<>(evoCuts.size());
            double finalTau = Math.max(8.0, tau);
            for (int cIdx = 0; cIdx < evoCuts.size(); cIdx++) {
                EvoCutoff ec = evoCuts.get(cIdx);
                CutoffRaw cr = validateEvolvedCutoff(
                    st, K, ec, finalTau, xs, zs, wq,
                    nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal,
                    l0A, l1A, l2A, q0A, q1A, q2A, sfA, valid, projOut
                );
                if (cr != null) valid.add(cr);
            }
            if (!valid.isEmpty()) {
                valid.sort((a, b) -> Double.compare(a.tMid, b.tMid));
                raws = valid.toArray(NO_CUTOFF_RAWS);
            }
        }

        return sliceSuperPoly(K, xs, zs, resTs, raws,
            inCxA, inCzA, outCxA, outCzA,
            p0xA, p0zA, p1xA, p1zA, p2xA, p2zA,
            l0A, l1A, l2A, q0A, q1A, q2A, lw0A, lw1A, lw2A);
    }

    static final class EvoCutoff {
        final double[] rawX, rawZ;
        final double[] anchorX, anchorZ;
        final double cutTau, loopArcLen, neckDist, lobeDepth;
        final int peakIdx;
        final double upTx, upTz, dnTx, dnTz;
        EvoCutoff(double[] rawX, double[] rawZ, double cutTau, double loopArcLen, double neckDist,
                  double lobeDepth, int peakIdx, double upTx, double upTz, double dnTx, double dnTz) {
            this.rawX = rawX; this.rawZ = rawZ;
            this.cutTau = cutTau; this.loopArcLen = loopArcLen; this.neckDist = neckDist;
            this.lobeDepth = lobeDepth; this.peakIdx = peakIdx;
            this.upTx = upTx; this.upTz = upTz; this.dnTx = dnTx; this.dnTz = dnTz;
            int n = rawX.length;
            this.anchorX = new double[5]; this.anchorZ = new double[5];
            for (int a = 0; a < 5; a++) {
                int idx = Math.max(0, Math.min(n - 1, (int) Math.round((0.20 + 0.15 * a) * (n - 1))));
                this.anchorX[a] = rawX[idx]; this.anchorZ[a] = rawZ[idx];
            }
        }
    }

    /** O(M) Thomas 三对角求解器：(I - diffC * d²/ds²) u = rhs，两端点 Dirichlet 严格锚定。 */
    static void solveTridiagCurveDiffusion(double[] rhs, double[] diffCoeff, double invDs2, double[] out) {
        int n = rhs.length;
        out[0] = rhs[0];
        out[n - 1] = rhs[n - 1];
        if (n <= 2) return;
        double[] cPrime = new double[n];
        double[] dPrime = new double[n];
        cPrime[0] = 0.0;
        dPrime[0] = rhs[0];
        for (int i = 1; i < n - 1; i++) {
            double r = diffCoeff[i] * invDs2;
            double a = -r, b = 1.0 + 2.0 * r, c = -r;
            double denom = b - a * cPrime[i - 1];
            cPrime[i] = c / denom;
            dPrime[i] = (rhs[i] - a * dPrime[i - 1]) / denom;
        }
        for (int i = n - 2; i >= 1; i--) {
            out[i] = dPrime[i] - cPrime[i] * out[i + 1];
        }
    }

    /** 等弧长重采样，返回 {totalArcLen, actualDs}，并把新折线写入 out[0]/out[1]。 */
    static double[] resampleSuperCurve(double[] xs, double[] zs, double dsTarget, int maxVerts, double[][] out) {
        int n = xs.length;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + HydroState.hypotFast(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        double total = Math.max(1e-6, cum[n - 1]);
        int m = Math.max(16, Math.min(maxVerts - 1, (int) Math.round(total / dsTarget)));
        double[] nx = new double[m + 1], nz = new double[m + 1];
        nx[0] = xs[0]; nz[0] = zs[0];
        nx[m] = xs[n - 1]; nz[m] = zs[n - 1];
        int j = 0;
        for (int i = 1; i < m; i++) {
            double s = total * i / m;
            while (j < n - 2 && cum[j + 1] < s) j++;
            double span = Math.max(1e-9, cum[j + 1] - cum[j]);
            double u = (s - cum[j]) / span;
            nx[i] = xs[j] + (xs[j + 1] - xs[j]) * u;
            nz[i] = zs[j] + (zs[j + 1] - zs[j]) * u;
        }
        out[0] = nx; out[1] = nz;
        return new double[] {total, total / m};
    }

    /** 将世界点 (px, pz) 快速投影到超级流段 Bezier 谷底基线，输出 {uProg, lat, corCap, lw, kapBase, nxBase, nzBase}。 */
    static void projectOnSuperBaseline(double px, double pz, int nBase,
                                               double[] bxB, double[] bzB, double[] nxB, double[] nzB,
                                               double[] corCapB, double[] lwB, double[] kapB,
                                               double[] sBase, double sTotal, double[] out) {
        int bestC = 0;
        double bestD2 = Double.POSITIVE_INFINITY;
        for (int b = 0; b <= nBase; b += 4) {
            double dx = px - bxB[b], dz = pz - bzB[b];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; bestC = b; }
        }
        if (nBase % 4 != 0) {
            double dx = px - bxB[nBase], dz = pz - bzB[nBase];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; bestC = nBase; }
        }
        int bLo = Math.max(0, bestC - 4), bHi = Math.min(nBase, bestC + 4);
        int bestB = bestC;
        for (int b = bLo; b <= bHi; b++) {
            double dx = px - bxB[b], dz = pz - bzB[b];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; bestB = b; }
        }
        int segIdx = Math.min(nBase - 1, bestB);
        double bestU = 0.0;
        double bestSegD2 = Double.POSITIVE_INFINITY;
        int sFrom = Math.max(0, bestB - 1), sTo = Math.min(nBase - 1, bestB);
        for (int s = sFrom; s <= sTo; s++) {
            double ax = bxB[s], az = bzB[s];
            double ex = bxB[s + 1] - ax, ez = bzB[s + 1] - az;
            double l2 = ex * ex + ez * ez;
            double u = l2 > 1e-12 ? Math.max(0.0, Math.min(1.0, ((px - ax) * ex + (pz - az) * ez) / l2)) : 0.0;
            double dx = px - (ax + ex * u), dz = pz - (az + ez * u);
            double d2 = dx * dx + dz * dz;
            if (d2 < bestSegD2) { bestSegD2 = d2; segIdx = s; bestU = u; }
        }
        double bx = bxB[segIdx] + (bxB[segIdx + 1] - bxB[segIdx]) * bestU;
        double bz = bzB[segIdx] + (bzB[segIdx + 1] - bzB[segIdx]) * bestU;
        double nx = nxB[segIdx] + (nxB[segIdx + 1] - nxB[segIdx]) * bestU;
        double nz = nzB[segIdx] + (nzB[segIdx + 1] - nzB[segIdx]) * bestU;
        double nl = Math.max(1e-9, HydroState.hypotFast(nx, nz));
        nx /= nl; nz /= nl;
        double sQ = sBase[segIdx] + (sBase[segIdx + 1] - sBase[segIdx]) * bestU;
        out[0] = Math.max(0.0, Math.min(1.0, sQ / sTotal));
        out[1] = (px - bx) * nx + (pz - bz) * nz;
        out[2] = corCapB[segIdx] + (corCapB[segIdx + 1] - corCapB[segIdx]) * bestU;
        out[3] = lwB[segIdx] + (lwB[segIdx + 1] - lwB[segIdx]) * bestU;
        out[4] = kapB[segIdx] + (kapB[segIdx + 1] - kapB[segIdx]) * bestU;
        out[5] = nx;
        out[6] = nz;
    }

    /** 复核演化中截断的废弃河曲：检验平坦冲积地貌、现行河道后期再侵蚀存续性及古河道互斥，输出 CutoffRaw。 */
    static CutoffRaw validateEvolvedCutoff(State st, int K, EvoCutoff ec, double finalTau,
                                                   double[] actX, double[] actZ, double wq,
                                                   int nBase, double[] bxB, double[] bzB, double[] nxB, double[] nzB,
                                                   double[] corCapB, double[] lwB, double[] kapB,
                                                   double[] sBase, double sTotal,
                                                   double[] l0A, double[] l1A, double[] l2A,
                                                   double[] q0A, double[] q1A, double[] q2A, double[] sfA,
                                                   java.util.ArrayList<CutoffRaw> kept, double[] projOut) {
        double[] rawX = ec.rawX, rawZ = ec.rawZ;
        int lenRaw = rawX.length;
        if (lenRaw < 5) return null;

        // 1. 现行活河道后期再侵蚀淘汰：若主河道后续摆动重新吞没该废弃环主体（残留连续净弧不足），视为已被地质抹除
        double minClr = Math.max(12.0, 1.55 * wq);
        double minClr2 = minClr * minClr;
        double curRun = 0.0, maxRun = 0.0;
        int actSegs = actX.length - 1;
        for (int k = 1; k < lenRaw - 1; k++) {
            double rx = rawX[k], rz = rawZ[k];
            boolean clear = true;
            for (int j = 0; j < actSegs; j++) {
                double ax = actX[j], az = actZ[j], bx = actX[j + 1], bz = actZ[j + 1];
                if (rx < Math.min(ax, bx) - minClr || rx > Math.max(ax, bx) + minClr
                        || rz < Math.min(az, bz) - minClr || rz > Math.max(az, bz) + minClr) continue;
                double ex = bx - ax, ez = bz - az;
                double l2 = ex * ex + ez * ez;
                double u = l2 > 1e-12 ? Math.max(0.0, Math.min(1.0, ((rx - ax) * ex + (rz - az) * ez) / l2)) : 0.0;
                double dx = ax + ex * u - rx, dz = az + ez * u - rz;
                if (dx * dx + dz * dz < minClr2) { clear = false; break; }
            }
            if (clear) {
                curRun += HydroState.hypotFast(rx - rawX[k - 1], rz - rawZ[k - 1]);
                if (curRun > maxRun) maxRun = curRun;
            } else {
                curRun = 0.0;
            }
        }
        if (maxRun < Math.max(58.0, 8.2 * wq)) return null;

        // 2. 与同一超段已保留的更早/更晚古河曲保持非叠压间距
        double minOxSep2 = Math.pow(Math.max(22.0, 2.0 * wq), 2);
        for (int p = 0; p < kept.size(); p++) {
            CutoffRaw prev = kept.get(p);
            for (int k = 1; k < lenRaw - 1; k += 2) {
                for (int j = 1; j < prev.rawX.length - 1; j += 2) {
                    double dx = rawX[k] - prev.rawX[j], dz = rawZ[k] - prev.rawZ[j];
                    if (dx * dx + dz * dz < minOxSep2) return null;
                }
            }
        }

        // 3. 真冲积平原地貌复核（海拔、起伏 <= 6.5m、低平度 >= 0.68 / 均值 >= 0.725、无海洋/火山）
        double minH = Double.POSITIVE_INFINITY, maxH = Double.NEGATIVE_INFINITY;
        double minLwLoop = 1.0, sumLwLoop = 0.0;
        for (int s = 0; s < 7; s++) {
            int k = (int) Math.round(((lenRaw - 1) * s) / 6.0);
            double px = rawX[k], pz = rawZ[k];
            if (InlandBasins.isOpenOceanAt(px, pz) || MacroTerrain.inActiveVolcanoCore(px, pz, 120.0) || MacroTerrain.calderaAt(px, pz) != null) {
                return null;
            }
            double h = MacroTerrain.height(px, pz);
            if (h < SEA + 1.2 || h > 118.0) return null;
            if (h < minH) minH = h;
            if (h > maxH) maxH = h;
            double lwP = lowland(px, pz);
            if (lwP < minLwLoop) minLwLoop = lwP;
            sumLwLoop += lwP;
        }
        double p0x = rawX[0], p0z = rawZ[0], p3x = rawX[lenRaw - 1], p3z = rawZ[lenRaw - 1];
        double neckMidX = 0.5 * (p0x + p3x), neckMidZ = 0.5 * (p0z + p3z);
        double hNeck = MacroTerrain.height(neckMidX, neckMidZ);
        if (hNeck < SEA + 1.2 || hNeck > 118.0) return null;
        minH = Math.min(minH, hNeck);
        maxH = Math.max(maxH, hNeck);
        if (maxH - minH > 6.5) return null;
        double meanLwLoop = sumLwLoop / 7.0;
        if (minLwLoop < 0.68 || meanLwLoop < 0.725) return null;

        // 4. 映射至超段基线参数 t0/t1/tMid 并计算水力属性与真实物理截弯历时 cutoffAge ∈ [0, 1]
        projectOnSuperBaseline(p0x, p0z, nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
        double ts0 = projOut[0];
        projectOnSuperBaseline(p3x, p3z, nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
        double ts1 = projOut[0];
        int peakIdx = ec.peakIdx;
        projectOnSuperBaseline(rawX[peakIdx], rawZ[peakIdx], nBase, bxB, bzB, nxB, nzB, corCapB, lwB, kapB, sBase, sTotal, projOut);
        double tMid = projOut[0];

        double lv0 = evalSuperChainParam(l0A, l1A, l2A, K, ts0);
        double lv1 = evalSuperChainParam(l0A, l1A, l2A, K, ts1);
        double crLvDrop = Math.abs(lv0 - lv1);
        if (crLvDrop > 2.6) return null;
        double crLv = evalSuperChainParam(l0A, l1A, l2A, K, tMid);
        double crQ = evalSuperChainParam(q0A, q1A, q2A, K, tMid);
        int midCell = Math.min(K - 1, Math.max(0, (int) Math.floor(tMid * K)));
        double crSf = sfA[midCell];

        double rMinX = Double.POSITIVE_INFINITY, rMaxX = Double.NEGATIVE_INFINITY;
        double rMinZ = Double.POSITIVE_INFINITY, rMaxZ = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < lenRaw; k++) {
            if (rawX[k] < rMinX) rMinX = rawX[k];
            if (rawX[k] > rMaxX) rMaxX = rawX[k];
            if (rawZ[k] < rMinZ) rMinZ = rawZ[k];
            if (rawZ[k] > rMaxZ) rMaxZ = rawZ[k];
        }
        double outDx = rawX[peakIdx] - neckMidX, outDz = rawZ[peakIdx] - neckMidZ;
        double outDl = Math.max(1e-9, HydroState.hypotFast(outDx, outDz));
        double outNx = outDx / outDl, outNz = outDz / outDl;
        int akPrev = Math.max(0, peakIdx - 1), akNext = Math.min(lenRaw - 1, peakIdx + 1);
        double apTx = rawX[akNext] - rawX[akPrev], apTz = rawZ[akNext] - rawZ[akPrev];
        double orient = ((-apTz * outNx + apTx * outNz) >= 0.0) ? 1.0 : -1.0;
        double cutoffAge = Math.max(0.0, Math.min(1.0, (finalTau - ec.cutTau) / finalTau));

        return new CutoffRaw(
            rawX, rawZ, orient, Math.min(ts0, ts1), Math.max(ts0, ts1), tMid, meanLwLoop,
            rawX[peakIdx], rawZ[peakIdx], p0x, p0z, ec.upTx, ec.upTz, p3x, p3z, ec.dnTx, ec.dnTz,
            neckMidX, neckMidZ, outNx, outNz, ec.lobeDepth, ec.neckDist, ec.loopArcLen,
            rMinX, rMaxX, rMinZ, rMaxZ, crLv, crLvDrop, crQ, crSf, cutoffAge
        );
    }

    static SuperReachSlice[] sliceSuperPoly(int K, double[] xs, double[] zs, double[] ts, CutoffRaw[] raws,
                                                    int[] inCxA, int[] inCzA, int[] outCxA, int[] outCzA,
                                                    double[] p0xA, double[] p0zA, double[] p1xA, double[] p1zA, double[] p2xA, double[] p2zA,
                                                    double[] l0A, double[] l1A, double[] l2A, double[] q0A, double[] q1A, double[] q2A,
                                                    double[] lw0A, double[] lw1A, double[] lw2A) {
        // 先在超级流段边界 t = m / K 处插入精确共享节点，保障邻格片断零缝隙拼接
        int totalN = xs.length - 1;
        java.util.ArrayList<Double> exList = new java.util.ArrayList<>(totalN + K + 2);
        java.util.ArrayList<Double> ezList = new java.util.ArrayList<>(totalN + K + 2);
        java.util.ArrayList<Double> etList = new java.util.ArrayList<>(totalN + K + 2);
        int nextB = 1;
        for (int i = 0; i <= totalN; i++) {
            double ti = ts[i];
            while (nextB < K) {
                double tb = nextB / (double) K;
                if (ti > tb + 1e-9 && i > 0) {
                    double prevT = ts[i - 1];
                    double span = Math.max(1e-12, ti - prevT);
                    double u = Math.max(0.0, Math.min(1.0, (tb - prevT) / span));
                    exList.add(xs[i - 1] + (xs[i] - xs[i - 1]) * u);
                    ezList.add(zs[i - 1] + (zs[i] - zs[i - 1]) * u);
                    etList.add(tb);
                    nextB++;
                } else if (Math.abs(ti - tb) <= 1e-9) {
                    nextB++;
                } else {
                    break;
                }
            }
            exList.add(xs[i]);
            ezList.add(zs[i]);
            etList.add(ti);
        }

        int mPts = exList.size();
        int[] bIdx = new int[K + 1];
        bIdx[0] = 0;
        bIdx[K] = mPts - 1;
        for (int m = 1; m < K; m++) {
            double tb = m / (double) K;
            int bi = bIdx[m - 1] + 1;
            while (bi < mPts - 1 && etList.get(bi) < tb - 1e-9) bi++;
            bIdx[m] = bi;
        }

        @SuppressWarnings("unchecked")
        java.util.ArrayList<CutoffRaw>[] bySlice = new java.util.ArrayList[K];
        if (raws != null) {
            for (CutoffRaw cr : raws) {
                int ownerM = Math.min(K - 1, Math.max(0, (int) Math.floor(cr.tMid * K)));
                if (bySlice[ownerM] == null) bySlice[ownerM] = new java.util.ArrayList<>(2);
                bySlice[ownerM].add(cr);
            }
        }

        SuperReachSlice[] slices = new SuperReachSlice[K];
        for (int m = 0; m < K; m++) {
            int i0 = bIdx[m], i1 = bIdx[m + 1];
            double qCellMax = Math.max(q0A[m], Math.max(q1A[m], q2A[m]));
            double wCell = HydroSolver.planformHalfWidth(qCellMax);
            double minStep = Math.max(8.0, Math.min(12.0, 0.75 * wCell));
            double minStep2 = minStep * minStep;
            double tBase = m / (double) K;
            int rawCnt = i1 - i0 + 1;
            int[] keepIdx = new int[rawCnt];
            int kCnt = 0;
            keepIdx[kCnt++] = i0;
            double lastX = exList.get(i0), lastZ = ezList.get(i0);
            for (int idx = i0 + 1; idx < i1; idx++) {
                double vx = exList.get(idx), vz = ezList.get(idx);
                double dx = vx - lastX, dz = vz - lastZ;
                if (dx * dx + dz * dz >= minStep2) {
                    keepIdx[kCnt++] = idx;
                    lastX = vx; lastZ = vz;
                }
            }
            if (kCnt > 1) {
                double ex = exList.get(i1) - lastX, ez = ezList.get(i1) - lastZ;
                if (ex * ex + ez * ez < 0.16 * minStep2) kCnt--;
            }
            keepIdx[kCnt++] = i1;
            int sn = kCnt - 1;
            double[] sx = new double[sn + 1], sz = new double[sn + 1], stArr = new double[sn + 1], skap = new double[sn + 1];
            double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
            double amax = 0.0, arcLen = 0.0;
            for (int k = 0; k <= sn; k++) {
                int src = keepIdx[k];
                double vx = exList.get(src), vz = ezList.get(src);
                double locT = (k == 0) ? 0.0 : (k == sn ? 1.0 : Math.max(0.0, Math.min(1.0, (etList.get(src) - tBase) * K)));
                sx[k] = vx; sz[k] = vz; stArr[k] = locT;
                if (vx < minX) minX = vx; if (vx > maxX) maxX = vx;
                if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz;
                double omt = 1.0 - locT;
                double spX = omt * omt * p0xA[m] + 2.0 * omt * locT * p1xA[m] + locT * locT * p2xA[m];
                double spZ = omt * omt * p0zA[m] + 2.0 * omt * locT * p1zA[m] + locT * locT * p2zA[m];
                amax = Math.max(amax, HydroState.hypotFast(vx - spX, vz - spZ));
            }
            for (int k = 1; k < sn; k++) {
                double ex1 = sx[k] - sx[k - 1], ez1 = sz[k] - sz[k - 1], ex2 = sx[k + 1] - sx[k], ez2 = sz[k + 1] - sz[k];
                double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                arcLen += l1;
                if (k == sn - 1) arcLen += l2;
                skap[k] = l1 < 1e-9 || l2 < 1e-9 ? 0.0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
            }
            if (sn == 1) arcLen = HydroState.hypotFast(sx[1] - sx[0], sz[1] - sz[0]);
            skap[0] = skap[Math.min(1, sn)];
            skap[sn] = skap[Math.max(0, sn - 1)];

            // 巨河急弯曲率限幅（端点 0/sn 严格锚定，保证 |κ|·W < 0.72；极端 D8 135° 折角仍超限则回退 NO_SUPER_SLICES）
            if (qCellMax >= 45.0 && sn >= 4) {
                double[] tmpX = null, tmpZ = null;
                double wEst = 1.35 * wCell;
                double finalIntKW = 0.0;
                for (int sPass = 0; sPass < 64; sPass++) {
                    double maxIntKW = 0.0;
                    for (int k = 1; k < sn; k++) {
                        if (stArr[k] < 0.14 || stArr[k] > 0.86) continue;
                        double kw = Math.abs(skap[k]) * wEst;
                        if (kw > maxIntKW) maxIntKW = kw;
                    }
                    finalIntKW = maxIntKW;
                    if (maxIntKW <= 0.65) break;
                    if (tmpX == null) { tmpX = new double[sn + 1]; tmpZ = new double[sn + 1]; }
                    double cwMax = Math.min(0.22, 0.28 * (1.0 - 0.60 / maxIntKW));
                    tmpX[0] = sx[0]; tmpZ[0] = sz[0];
                    tmpX[sn] = sx[sn]; tmpZ[sn] = sz[sn];
                    for (int k = 1; k < sn; k++) {
                        double t = stArr[k];
                        double cw = cwMax * HydroState.sstep01(t / 0.16) * (1.0 - HydroState.sstep01((t - 0.84) / 0.16));
                        double cxPt = (1.0 - t) * sx[0] + t * sx[sn];
                        double czPt = (1.0 - t) * sz[0] + t * sz[sn];
                        tmpX[k] = sx[k] + (cxPt - sx[k]) * cw;
                        tmpZ[k] = sz[k] + (czPt - sz[k]) * cw;
                    }
                    System.arraycopy(tmpX, 1, sx, 1, sn - 1);
                    System.arraycopy(tmpZ, 1, sz, 1, sn - 1);
                    for (int k = 1; k < sn; k++) {
                        double t = stArr[k];
                        double rw = 0.5 * HydroState.sstep01(t / 0.08) * (1.0 - HydroState.sstep01((t - 0.92) / 0.08));
                        double mx = 0.5 * (sx[k - 1] + sx[k + 1]);
                        double mz = 0.5 * (sz[k - 1] + sz[k + 1]);
                        tmpX[k] = sx[k] + (mx - sx[k]) * rw;
                        tmpZ[k] = sz[k] + (mz - sz[k]) * rw;
                    }
                    System.arraycopy(tmpX, 1, sx, 1, sn - 1);
                    System.arraycopy(tmpZ, 1, sz, 1, sn - 1);
                    minX = Double.MAX_VALUE; maxX = -Double.MAX_VALUE; minZ = Double.MAX_VALUE; maxZ = -Double.MAX_VALUE;
                    amax = 0.0; arcLen = 0.0;
                    for (int k = 0; k <= sn; k++) {
                        double vx = sx[k], vz = sz[k], locT = stArr[k], omt = 1.0 - locT;
                        if (vx < minX) minX = vx; if (vx > maxX) maxX = vx;
                        if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz;
                        double spX = omt * omt * p0xA[m] + 2.0 * omt * locT * p1xA[m] + locT * locT * p2xA[m];
                        double spZ = omt * omt * p0zA[m] + 2.0 * omt * locT * p1zA[m] + locT * locT * p2zA[m];
                        amax = Math.max(amax, HydroState.hypotFast(vx - spX, vz - spZ));
                    }
                    for (int k = 1; k < sn; k++) {
                        double ex1 = sx[k] - sx[k - 1], ez1 = sz[k] - sz[k - 1], ex2 = sx[k + 1] - sx[k], ez2 = sz[k + 1] - sz[k];
                        double l1 = Math.sqrt(ex1 * ex1 + ez1 * ez1), l2 = Math.sqrt(ex2 * ex2 + ez2 * ez2);
                        arcLen += l1;
                        if (k == sn - 1) arcLen += l2;
                        skap[k] = l1 < 1e-9 || l2 < 1e-9 ? 0.0 : (ex1 * ez2 - ez1 * ex2) / (l1 * l2) / (0.5 * (l1 + l2));
                    }
                    skap[0] = skap[Math.min(1, sn)];
                    skap[sn] = skap[Math.max(0, sn - 1)];
                }
                if (finalIntKW > 0.65) return NO_SUPER_SLICES;
            }

            CutoffRaw[] sliceCuts = bySlice[m] == null ? NO_CUTOFF_RAWS : bySlice[m].toArray(NO_CUTOFF_RAWS);
            Poly slicePoly = finalizePoly(sx, sz, stArr, skap, minX, maxX, minZ, maxZ, amax, lw0A[m], lw1A[m], lw2A[m], arcLen, sliceCuts);
            slices[m] = new SuperReachSlice(
                inCxA[m], inCzA[m], outCxA[m], outCzA[m],
                p0xA[m], p0zA[m], p1xA[m], p1zA[m], p2xA[m], p2zA[m],
                l0A[m], l1A[m], l2A[m], q0A[m], q1A[m], q2A[m],
                slicePoly
            );
        }
        return slices;
    }

    static double evalSuperChainParam(double[] a0, double[] a1, double[] a2, int K, double tGlob) {
        double uGlob = Math.max(0.0, Math.min(1.0, tGlob)) * K;
        int m = Math.min(K - 1, Math.max(0, (int) Math.floor(uGlob)));
        double tl = Math.max(0.0, Math.min(1.0, uGlob - m));
        return ChannelNetwork.quadLevel(a0[m], a1[m], a2[m], tl);
    }

    static boolean hasSelfConflict(double[] xs, double[] zs, double minClr, double minClr2) {
        int n = xs.length - 1;
        for (int i = 0; i < n - 1; i++) {
            double ax0 = xs[i], az0 = zs[i], ax1 = xs[i + 1], az1 = zs[i + 1];
            double sMinX = Math.min(ax0, ax1), sMaxX = Math.max(ax0, ax1);
            double sMinZ = Math.min(az0, az1), sMaxZ = Math.max(az0, az1);
            for (int j = i + 2; j < n; j++) {
                double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                if (Math.max(bx0, bx1) >= sMinX && Math.min(bx0, bx1) <= sMaxX
                        && Math.max(bz0, bz1) >= sMinZ && Math.min(bz0, bz1) <= sMaxZ
                        && segIntersectParam(ax0, az0, ax1, az1, bx0, bz0, bx1, bz1) != null) {
                    return true;
                }
            }
        }
        double[] cum = new double[n + 1];
        for (int i = 1; i <= n; i++) {
            cum[i] = cum[i - 1] + HydroState.hypotFast(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        double minArcGap = 2.4 * minClr;
        for (int i = 0; i <= n; i++) {
            double px = xs[i], pz = zs[i];
            for (int j = 0; j < n; j++) {
                double arcDist = j < i ? (cum[i] - cum[j + 1]) : (cum[j] - cum[i]);
                if (arcDist < minArcGap) continue;
                double bx0 = xs[j], bz0 = zs[j], bx1 = xs[j + 1], bz1 = zs[j + 1];
                if (px < Math.min(bx0, bx1) - minClr || px > Math.max(bx0, bx1) + minClr
                        || pz < Math.min(bz0, bz1) - minClr || pz > Math.max(bz0, bz1) + minClr) {
                    continue;
                }
                double ex = bx1 - bx0, ez = bz1 - bz0;
                double l2 = ex * ex + ez * ez;
                double u = l2 > 0.0 ? Math.max(0.0, Math.min(1.0, ((px - bx0) * ex + (pz - bz0) * ez) / l2)) : 0.0;
                double dx = bx0 + ex * u - px, dz = bz0 + ez * u - pz;
                if (dx * dx + dz * dz < minClr2) return true;
            }
        }
        return false;
    }

    static boolean cutoffIntersectsJoin(double[] jn, double t0, double t1) {
        if (jn == null) return false;
        for (int jj = 0; jj < jn.length; jj += 2) {
            if (jn[jj] >= t0 - 0.14 && jn[jj] <= t1 + 0.14) return true;
        }
        return false;
    }

    static double[] evalLoopLobe(double[] xs, double[] zs, int i, int j) {
        double chx = xs[j] - xs[i], chz = zs[j] - zs[i];
        double chl = HydroState.hypotFast(chx, chz);
        if (chl < 2.0) return null;
        double ux = chx / chl, uz = chz / chl;
        double maxPos = 0.0, maxNeg = 0.0;
        int kPos = (i + j) / 2, kNeg = kPos;
        for (int k = i + 1; k < j; k++) {
            double side = (xs[k] - xs[i]) * (-uz) + (zs[k] - zs[i]) * ux;
            if (side > maxPos) { maxPos = side; kPos = k; }
            if (-side > maxNeg) { maxNeg = -side; kNeg = k; }
        }
        boolean posDom = maxPos >= maxNeg;
        return new double[]{posDom ? maxPos : maxNeg, posDom ? maxNeg : maxPos, posDom ? kPos : kNeg};
    }

    /** 若折线上所有分段距 (wx,wz) 均 ≥ √limit2 则提前返回 -1（与 closestOnPoly 100% 位等价）。 */
    static int closestOnPolyBounded(Poly pl, double wx, double wz, double limit2, double[] out) {
        double[] xs = pl.xs, zs = pl.zs, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1, bi = -1;
        double bd2 = limit2, bu = 0;
        int chunks = pl.chunks;
        if (chunks <= 2) {
            for (int k = 0; k < nSeg; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
                if (d2 < bd2) { bd2 = d2; bi = k; bu = u; }
            }
            if (bi < 0) return -1;
            out[0] = bd2;
            out[1] = bu;
            return bi;
        }
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        int bestG = -1;
        double bestG2 = limit2;
        for (int g = 0; g < chunks; g++) {
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            double g2 = gx * gx + gz * gz;
            if (g2 < bestG2) {
                bestG2 = g2; bestG = g;
                if (g2 == 0.0) break;
            }
        }
        if (bestG < 0) return -1;
        int k0b = bestG * POLY_CHUNK, k1b = Math.min(nSeg, k0b + POLY_CHUNK);
        for (int k = k0b; k < k1b; k++) {
            double ax = xs[k], az = zs[k];
            double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
            double isl2 = invSl2[k];
            double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
            double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
            if (d2 < bd2) { bd2 = d2; bi = k; bu = u; }
        }
        double tol = bi >= 0 ? (bd2 * (1.0 + 1e-12) + 1e-12) : limit2;
        for (int g = 0; g < chunks; g++) {
            if (g == bestG) continue;
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            if (gx * gx + gz * gz > tol) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
                if (d2 < bd2 || (bi >= 0 && d2 == bd2 && k < bi)) {
                    bd2 = d2; bi = k; bu = u;
                    tol = bd2 * (1.0 + 1e-12) + 1e-12;
                }
            }
        }
        if (bi < 0) return -1;
        out[0] = bd2;
        out[1] = bu;
        return bi;
    }

    static int closestOnPoly(Poly pl, double wx, double wz, double[] out) {
        double[] xs = pl.xs, zs = pl.zs, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1, bi = 0;
        double bd2 = Double.MAX_VALUE, bu = 0;
        int chunks = pl.chunks;
        if (chunks <= 2) {
            for (int k = 0; k < nSeg; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
                if (d2 < bd2) { bd2 = d2; bi = k; bu = u; }
            }
            out[0] = bd2;
            out[1] = bu;
            return bi;
        }
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        int bestG = 0;
        double bestG2 = Double.MAX_VALUE;
        for (int g = 0; g < chunks; g++) {
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            double g2 = gx * gx + gz * gz;
            if (g2 < bestG2) {
                bestG2 = g2; bestG = g;
                if (g2 == 0.0) break;
            }
        }
        int k0b = bestG * POLY_CHUNK, k1b = Math.min(nSeg, k0b + POLY_CHUNK);
        for (int k = k0b; k < k1b; k++) {
            double ax = xs[k], az = zs[k];
            double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
            double isl2 = invSl2[k];
            double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
            double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
            if (d2 < bd2) { bd2 = d2; bi = k; bu = u; }
        }
        double tol = bd2 * (1.0 + 1e-12) + 1e-12;
        for (int g = 0; g < chunks; g++) {
            if (g == bestG) continue;
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            if (gx * gx + gz * gz > tol) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double px = ax + ex * u - wx, pz = az + ez * u - wz, d2 = px * px + pz * pz;
                if (d2 < bd2 || (d2 == bd2 && k < bi)) {
                    bd2 = d2; bi = k; bu = u;
                    tol = bd2 * (1.0 + 1e-12) + 1e-12;
                }
            }
        }
        out[0] = bd2;
        out[1] = bu;
        return bi;
    }

    /** 折线上参数 t 处的点（支流并入点、汊道分出点）。 */
    static double[] polyAt(Poly pl, double t) {
        int n = pl.xs.length - 1;
        double f = Math.max(0, Math.min(n, t * n));
        int i = Math.min(n - 1, (int) f);
        double u = f - i;
        return new double[]{pl.xs[i] + (pl.xs[i + 1] - pl.xs[i]) * u, pl.zs[i] + (pl.zs[i + 1] - pl.zs[i]) * u};
    }

    /** 蜿蜒偏移：几层固定格距的值噪声 + 低频域扭曲与间歇包络，打破正弦波感（见 poly）。 */
    static double meanderOffset(State st, double x, double z, double w) {
        double pref = MEANDER_PER_W * w, sum = 0, gs = 0;
        for (int k = 0; k < MW_K.length; k++) {
            double u = Math.log(MW_K[k] / pref);
            double g = Math.exp(-u * u / (2 * 0.6 * 0.6));
            double gEff = g * HydroState.sstep01((g - 0.02) / 0.06);
            if (gEff <= 0.0) continue;   // 权重在 [0.02, 0.08] 平滑归零再跳过
            double dwX = 0.30 * MW_K[k] * HydroState.gradNoise(st.seed ^ (0x7B21L + 0x9E37L * k), x, z, 4.0 * MW_K[k]);
            double dwZ = 0.30 * MW_K[k] * HydroState.gradNoise(st.seed ^ (0x5C43L + 0x9E37L * k), x, z, 4.0 * MW_K[k]);
            sum += gEff * MW_K[k] * HydroState.gradNoise(st.seed ^ (0x3EA1L + 0x9E37L * k), x + dwX, z + dwZ, 2 * MW_K[k]);
            gs += gEff;
        }
        if (gs < 1e-9) return 0;
        double envN = 0.5 + 0.5 * HydroState.gradNoise(st.seed ^ 0x4E11L, x, z, 960.0);
        double env = 0.32 + 0.92 * HydroState.sstep01((envN - 0.16) / 0.68);
        return env * MEANDER_REL * Math.min(1, 0.4 + 0.6 * w / MEANDER_FULL_W) * sum / gs;
    }

    /** 平原系数：1/(1 + 坡度/MEANDER_FLAT)，坡度按平滑面（512 尺度，连续）。 */
    public static double lowland(double x, double z) {
        double gx = MacroClimate.smoothedHeight(x + 256, z) - MacroClimate.smoothedHeight(x - 256, z);
        double gz = MacroClimate.smoothedHeight(x, z + 256) - MacroClimate.smoothedHeight(x, z - 256);
        return Math.max(MEANDER_MTN_MIN, 1.0 / (1.0 + Math.sqrt(gx * gx + gz * gz) * (1.0 / (512.0 * MEANDER_FLAT))));
    }

    /**
     * 0080l 河边是浅滩还是陡岸（0 陡岸 … 1 浅滩）。用户"不一定都是河岸，有的地方河边是有浅滩的"。
     * 真实曲流：弯道外侧被冲成切岸，内侧淤出边滩/点坝；低平近海河段和部分直段两岸都是缓滩。取以下最大者：
     * <ul>
     * <li>弯道内侧：蜿蜒折线的有符号曲率，强度 = |曲率| × SHOAL_R（半径 ≤ SHOAL_R 记满；0080n 前分小尺度蜿蜒/贝塞尔两项估）；</li>
     * <li>沿河的浅滩斑块（值噪声，λ=SHOAL_WL，约 1/4–1/3 的河段两岸都是滩）；</li>
     * <li>低平近海河段（水面 < 海平面 + 3）：0.8。</li>
     * </ul>
     * @param side 本点在河道哪一侧（左正）
     */
    static double shoalFactor(State st, double side, double kap, double ptx, double ptz, double lv) {
        double bend = Math.min(1.0, Math.abs(kap) * SHOAL_R);
        double s = (side * kap > 0) ? bend : 0.0;                            // 弯道内侧凸岸堆积（0080n：按蜿蜒折线的真实曲率）
        double cutSuppress = (side * kap < 0) ? (1.0 - 0.85 * bend) : 1.0;   // 凹岸深槽侵蚀，压制边滩斑块
        long bankSalt = (side >= 0) ? 0x5A0AL : 0x5A0BL;                     // 左右两岸独立噪声盐，避免双岸对称出滩
        double n = 0.5 + 0.5 * HydroState.valueNoise(st.seed ^ bankSalt, ptx, ptz, SHOAL_WL);
        s = Math.max(s, cutSuppress * HydroState.sstep01((n - 0.58) / 0.22));           // 浅滩斑块
        if (lv < SEA + 2.5) {
            s = Math.max(s, cutSuppress * 0.65 * HydroState.sstep01((SEA + 2.5 - lv) / 2.2));   // 仅近海低平处缓增，免中游全线强行铺滩
        }
        return s;
    }

    /** 远距离平滑谷中线参数 tv（vd > 48 时经 Boltzmann 9 采样软平均，消除高弯折角处 tv 从 ~0.9 突跳至 ~0.0）。 */
    static double smoothQuadParam(double px, double pz, double p0x, double p0z,
                                          double p1x, double p1z, double p2x, double p2z,
                                          double vd, double tvHard) {
        if (vd <= 48.0) return tvHard;
        double blend = HydroState.sstep01((vd - 48.0) / 48.0);
        double sig = Math.max(24.0, 0.25 * vd);
        double inv2s2 = 1.0 / (2.0 * sig * sig);
        double vd2 = vd * vd;
        double wSum = 0.0, tSum = 0.0;
        for (int k = 0; k <= 8; k++) {
            double tk = k / 8.0;
            double omt = 1.0 - tk;
            double bx = omt * omt * p0x + 2.0 * omt * tk * p1x + tk * tk * p2x;
            double bz = omt * omt * p0z + 2.0 * omt * tk * p1z + tk * tk * p2z;
            double ex = bx - px, ez = bz - pz;
            double d2 = ex * ex + ez * ez;
            double wt = Math.exp(-Math.max(0.0, d2 - vd2) * inv2s2);
            wSum += wt;
            tSum += wt * tk;
        }
        double tvSoft = wSum > 0.0 ? tSum / wSum : tvHard;
        return tvHard + (tvSoft - tvHard) * blend;
    }

    static double smoothQuadParam(double px, double pz, Piece pc, double vd, double tvHard) {
        if (vd <= 48.0) return tvHard;
        double blend = HydroState.sstep01((vd - 48.0) / 48.0);
        double sig = Math.max(24.0, 0.25 * vd);
        double inv2s2 = 1.0 / (2.0 * sig * sig);
        double vd2 = vd * vd;
        double[] qSx = pc.qSx, qSz = pc.qSz;
        double wSum = 0.0, tSum = 0.0;
        for (int k = 0; k <= 8; k++) {
            double ex = qSx[k] - px, ez = qSz[k] - pz;
            double d2 = ex * ex + ez * ez;
            double arg = Math.max(0.0, d2 - vd2) * inv2s2;
            if (arg >= 18.0) continue;
            double wt = Math.exp(-arg);
            wSum += wt;
            tSum += wt * (k * 0.125);
        }
        double tvSoft = wSum > 0.0 ? tSum / wSum : tvHard;
        return tvHard + (tvSoft - tvHard) * blend;
    }

    /** 点到二次/三次贝塞尔的最近距离与参数（复用预采样 9 点）：粗采样 + 牛顿细化。out = {dist, t}。 */
    static void closestOnQuad(double px, double pz, Piece pc, double[] out) {
        if (pc.isCubic) {
            closestOnCubic(px, pz, pc, out);
            return;
        }
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        double[] qSx = pc.qSx, qSz = pc.qSz;
        double bestT = 0.0, bestD2 = Double.MAX_VALUE;
        for (int k = 0; k <= 8; k++) {
            double ex = qSx[k] - px, ez = qSz[k] - pz;
            double d2 = ex * ex + ez * ez;
            if (d2 < bestD2) { bestD2 = d2; bestT = k * 0.125; }
        }
        double ax = p0x - 2 * p1x + p2x, az = p0z - 2 * p1z + p2z;
        double bvx = 2 * (p1x - p0x), bvz = 2 * (p1z - p0z);
        double p0mx = p0x - px, p0mz = p0z - pz, ax2 = 2 * ax, az2 = 2 * az;
        double t = bestT;
        for (int it = 0; it < 4; it++) {
            double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
            double dx = ax2 * t + bvx, dz = az2 * t + bvz;
            double f = ex * dx + ez * dz;
            double fp = dx * dx + dz * dz + ex * ax2 + ez * az2;
            if (fp <= 1e-12) break;
            double nt = Math.max(0, Math.min(1, t - f / fp));
            if (Math.abs(nt - t) <= 1e-11) { t = nt; break; }
            t = nt;
        }
        double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
        double d2 = ex * ex + ez * ez;
        if (d2 > bestD2) { t = bestT; d2 = bestD2; }
        out[0] = Math.sqrt(d2);
        out[1] = t;
    }

    /** 点到三次贝塞尔的最近距离与参数（复用预采样 9 点）：粗采样 + 牛顿细化。out = {dist, t}。 */
    static void closestOnCubic(double px, double pz, Piece pc, double[] out) {
        double p0x = pc.p0x, p0z = pc.p0z, c1x = pc.c1x, c1z = pc.c1z, c2x = pc.c2x, c2z = pc.c2z, p2x = pc.p2x, p2z = pc.p2z;
        double[] qSx = pc.qSx, qSz = pc.qSz;
        double bestT = 0.0, bestD2 = Double.MAX_VALUE;
        for (int k = 0; k <= 8; k++) {
            double ex = qSx[k] - px, ez = qSz[k] - pz;
            double d2 = ex * ex + ez * ez;
            if (d2 < bestD2) { bestD2 = d2; bestT = k * 0.125; }
        }
        double cax = -p0x + 3.0 * c1x - 3.0 * c2x + p2x, caz = -p0z + 3.0 * c1z - 3.0 * c2z + p2z;
        double cbx = 3.0 * (p0x - 2.0 * c1x + c2x), cbz = 3.0 * (p0z - 2.0 * c1z + c2z);
        double ccx = 3.0 * (c1x - p0x), ccz = 3.0 * (c1z - p0z);
        double p0mx = p0x - px, p0mz = p0z - pz;
        double t = bestT;
        for (int it = 0; it < 4; it++) {
            double ex = ((cax * t + cbx) * t + ccx) * t + p0mx;
            double ez = ((caz * t + cbz) * t + ccz) * t + p0mz;
            double dx = (3.0 * cax * t + 2.0 * cbx) * t + ccx;
            double dz = (3.0 * caz * t + 2.0 * cbz) * t + ccz;
            double ddx = 6.0 * cax * t + 2.0 * cbx;
            double ddz = 6.0 * caz * t + 2.0 * cbz;
            double f = ex * dx + ez * dz;
            double fp = dx * dx + dz * dz + ex * ddx + ez * ddz;
            if (fp <= 1e-12) break;
            double nt = Math.max(0.0, Math.min(1.0, t - f / fp));
            if (Math.abs(nt - t) <= 1e-11) { t = nt; break; }
            t = nt;
        }
        double ex = ((cax * t + cbx) * t + ccx) * t + p0mx;
        double ez = ((caz * t + cbz) * t + ccz) * t + p0mz;
        double d2 = ex * ex + ez * ez;
        if (d2 > bestD2) { t = bestT; d2 = bestD2; }
        out[0] = Math.sqrt(d2);
        out[1] = t;
    }

    /** 点到二次贝塞尔的最近距离与参数：粗采样 + 牛顿细化（曲线平缓：转角 ≤135°）。out = {dist, t}。 */
    static void closestOnQuad(double px, double pz, double p0x, double p0z, double p1x, double p1z,
                              double p2x, double p2z, double[] out) {
        double ax = p0x - 2 * p1x + p2x, az = p0z - 2 * p1z + p2z;   // B(t) = A t² + Bv t + P0
        double bvx = 2 * (p1x - p0x), bvz = 2 * (p1z - p0z);
        double p0mx = p0x - px, p0mz = p0z - pz, ax2 = 2 * ax, az2 = 2 * az;
        double bestT = 0, bestD2 = Double.MAX_VALUE;
        for (int k = 0; k <= 8; k++) {
            double t = k / 8.0;
            double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
            double d2 = ex * ex + ez * ez;
            if (d2 < bestD2) { bestD2 = d2; bestT = t; }
        }
        double t = bestT;
        for (int it = 0; it < 4; it++) {
            double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;   // B − P
            double dx = ax2 * t + bvx, dz = az2 * t + bvz;                               // B'
            double f = ex * dx + ez * dz;                                                // ½ d/dt |B−P|²
            double fp = dx * dx + dz * dz + ex * ax2 + ez * az2;
            if (fp <= 1e-12) break;
            double nt = Math.max(0, Math.min(1, t - f / fp));
            if (Math.abs(nt - t) <= 1e-11) { t = nt; break; }
            t = nt;
        }
        double ex = ax * t * t + bvx * t + p0mx, ez = az * t * t + bvz * t + p0mz;
        double d2 = ex * ex + ez * ez;
        if (d2 > bestD2) { t = bestT; d2 = bestD2; }
        out[0] = Math.sqrt(d2);
        out[1] = t;
    }

    static final OxbowCutoff[] NO_OXBOW_CUTOFFS = new OxbowCutoff[0];

    /**
     * 检索中心点落入格元 {@code [gx*grid, (gx+1)*grid) × [gz*grid, (gz+1)*grid)} 内的所有真冲积平原颈缩截弯古河曲环。
     */
    public static OxbowCutoff[] oxbowCutoffsInGrid(int gx, int gz, double grid) {
        State st = HydroState.state();
        double xMin = gx * grid, xMax = xMin + grid, zMin = gz * grid, zMax = zMin + grid;
        double cxR = xMin + 0.5 * grid, czR = zMin + 0.5 * grid;
        int hcx = HydroState.cellX(cxR), hcz = HydroState.cellZ(czR);
        boolean possible = false;
        for (int dz = -1; dz <= 1 && !possible; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                double h = InlandBasins.height(st, hcx + dx, hcz + dz);
                if (h >= SEA - 2 && h <= 145) { possible = true; break; }
            }
        }
        if (!possible) return NO_OXBOW_CUTOFFS;
        Piece[] win = ChannelNetwork.window(st, hcx, hcz);
        java.util.ArrayList<OxbowCutoff> out = null;
        double[] tmpOut = new double[2];
        double[] hydOx = new double[3];
        java.util.HashSet<Poly> seenPolys = null;
        java.util.HashSet<CutoffRaw> seenCutoffs = null;
        for (Piece pc : win) {
            if (pc.wash || pc.offshore || pc.taper != 0 || pc.pl == null || pc.pl.cutoffs.length == 0) continue;
            if (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) continue;
            if (seenPolys == null) seenPolys = new java.util.HashSet<>();
            if (!seenPolys.add(pc.pl)) continue;
            for (CutoffRaw cr : pc.pl.cutoffs) {
                if (cr.midX < xMin || cr.midX >= xMax || cr.midZ < zMin || cr.midZ >= zMax) continue;
                if (seenCutoffs == null) seenCutoffs = new java.util.HashSet<>();
                if (!seenCutoffs.add(cr)) continue;
                if (Double.isNaN(cr.lv) && !Double.isNaN(pc.tMouth) && cr.t1 > pc.tMouth - 0.15) continue;
                double lvRawMid = Double.isFinite(cr.lv) ? cr.lv : ChannelNetwork.quadLevel(pc.l0, pc.l1, pc.l2, cr.tMid);
                double lvDrop = Double.isFinite(cr.lvDrop) ? cr.lvDrop
                    : Math.abs(ChannelNetwork.quadLevel(pc.l0, pc.l1, pc.l2, cr.t0) - ChannelNetwork.quadLevel(pc.l0, pc.l1, pc.l2, cr.t1));
                if (lvDrop > 2.6) continue;
                double lv = RiverCarver.seaSnap(lvRawMid);
                if (lv < 64.2 || lv > 118.0) continue;
                double q = Double.isFinite(cr.q) ? cr.q : qAt(cr.tMid, pc.q0, pc.q1, pc.q2, pc.jn);
                double sf = Double.isFinite(cr.sedFlux) ? cr.sedFlux : pc.sedFlux;
                double tEval = Double.isFinite(cr.lv) ? 0.5 : cr.tMid;
                ChannelNetwork.evalPieceHydraulics(pc, tEval, q, 0.0, lvRawMid, 1.0 - cr.lwMid, 0.0, 0.0, 1.0, 0.0, false, hydOx);
                double w = hydOx[0];
                if (w < 4.5) continue;
                if (cutoffNearConflict(win, pc, cr, w, tmpOut)) continue;
                if (out == null) out = new java.util.ArrayList<>(2);
                out.add(new OxbowCutoff(
                    cr.rawX, cr.rawZ, cr.orient, w, lv, lvDrop, cr.lwMid, q, sf, cr.cutoffAge,
                    cr.midX, cr.midZ, cr.upX, cr.upZ, cr.upTx, cr.upTz,
                    cr.dnX, cr.dnZ, cr.dnTx, cr.dnTz,
                    cr.neckMidX, cr.neckMidZ, cr.outNx, cr.outNz,
                    cr.lobeDepth, cr.neckDist, cr.loopArcLen, cr.t0, cr.t1, cr.tMid
                ));
            }
        }
        if (out == null || out.isEmpty()) return NO_OXBOW_CUTOFFS;
        if (out.size() > 1) {
            out.sort((a, b) -> {
                int cmp = Double.compare(b.loopArcLen / Math.max(1.0, b.neckDist), a.loopArcLen / Math.max(1.0, a.neckDist));
                if (cmp != 0) return cmp;
                cmp = Double.compare(a.midX, b.midX);
                return cmp != 0 ? cmp : Double.compare(a.midZ, b.midZ);
            });
        }
        return out.toArray(new OxbowCutoff[0]);
    }

    static boolean cutoffNearConflict(Piece[] win, Piece hostPc, CutoffRaw cr, double hostW, double[] tmpOut) {
        double pad = 115.0;
        for (Piece other : win) {
            if (other.offshore || other.pl == null) continue;
            Poly opl = other.pl;
            if (other.jn != null) {
                for (int j = 0; j < other.jn.length; j += 2) {
                    double jt = other.jn[j];
                    int k = Math.min(opl.xs.length - 1, Math.max(0, (int) Math.round(jt * (opl.xs.length - 1))));
                    double jx = opl.xs[k], jz = opl.zs[k];
                    double dApex2 = (jx - cr.midX) * (jx - cr.midX) + (jz - cr.midZ) * (jz - cr.midZ);
                    double dNeck2 = (jx - cr.neckMidX) * (jx - cr.neckMidX) + (jz - cr.neckMidZ) * (jz - cr.neckMidZ);
                    if (dApex2 < 110.0 * 110.0 || dNeck2 < 105.0 * 105.0) return true;
                }
            }
            if (other == hostPc) continue;
            boolean isCont = other.taper == 0 && (
                HydroState.hypotFast(other.p2x - hostPc.p0x, other.p2z - hostPc.p0z) < 12.0
                || HydroState.hypotFast(other.p0x - hostPc.p2x, other.p0z - hostPc.p2z) < 12.0);
            if (isCont) continue;
            if (cr.maxX < opl.minX - pad || cr.minX > opl.maxX + pad || cr.maxZ < opl.minZ - pad || cr.minZ > opl.maxZ + pad) continue;
            int stepK = Math.max(1, cr.rawX.length / 8);
            int kStart = Math.max(1, cr.rawX.length / 6);
            int kEnd = Math.min(cr.rawX.length - 2, (cr.rawX.length * 5) / 6);
            for (int k = kStart; k <= kEnd; k += stepK) {
                closestOnPoly(opl, cr.rawX[k], cr.rawZ[k], tmpOut);
                if (tmpOut[0] < 95.0 * 95.0) return true;
            }
        }
        return false;
    }

    static int[] findFirstGenuineSeaEntry(State st, Poly pl) {
        int n = pl.xs.length;
        int runStart = -1;
        double minH = Double.MAX_VALUE;
        for (int i = 1; i < n; i++) {
            double[] r = ChannelNetwork.unwarp(st, pl.xs[i], pl.zs[i]);
            double h = HydroState.preHydroHeight(r[0], r[1]);
            boolean seaPt = h <= WET_SEA && InlandBasins.isOpenOceanAt(r[0], r[1]);
            if (seaPt) {
                if (runStart < 0) {
                    runStart = i;
                    minH = h;
                } else if (h < minH) {
                    minH = h;
                }
                if (i == n - 1 && (minH < SEA - 1.5 || i - runStart >= 2)) {
                    return new int[]{runStart, i};
                }
            } else if (runStart >= 0) {
                if (minH < SEA - 1.5) {
                    return new int[]{runStart, i - 1};
                }
                runStart = -1;
                minH = Double.MAX_VALUE;
            }
        }
        return null;
    }

    static boolean hasDoubleSeaMouth(State st, Poly pl) {
        boolean seenSea = false, seenLand = false;
        double[] xs = pl.xs, zs = pl.zs;
        for (int i = 0; i < xs.length; i++) {
            double[] u = ChannelNetwork.unwarp(st, xs[i], zs[i]);
            double h1 = HydroState.preHydroHeight(u[0], u[1]);
            boolean seaPt = h1 < SEA - 1.5 && InlandBasins.isOpenOceanAt(u[0], u[1]);
            if (!seenSea && seaPt) seenSea = true;
            else if (seenSea && !seenLand && h1 >= 64.5) seenLand = true;
            else if (seenLand && seaPt) return true;
        }
        return false;
    }

    static double[] rescaleJn(double[] jn, double tCut) {
        if (jn == null || jn.length == 0 || tCut <= 1e-6) return jn;
        double[] scaled = new double[jn.length];
        int m = 0;
        double inv = 1.0 / tCut;
        for (int i = 0; i + 1 < jn.length; i += 2) {
            if (jn[i] < tCut + 0.5 * JOIN_RAMP) {
                scaled[m++] = Math.min(1.0, jn[i] * inv);
                scaled[m++] = jn[i + 1];
            }
        }
        return m == 0 ? null : (m == scaled.length ? scaled : java.util.Arrays.copyOf(scaled, m));
    }

    static double[] trimDoubleSeaMouth(State st,
                                               double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                               double l0, double l1, double l2, double q0, double q1, double q2,
                                               double est, boolean wash, HCell c, int taper,
                                               int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        return trimDoubleSeaMouth(st, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            est, wash, c, taper, selfCx, selfCz, inCx, inCz, outCx, outCz, null);
    }

    static double[] trimDoubleSeaMouth(State st,
                                               double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                               double l0, double l1, double l2, double q0, double q1, double q2,
                                               double est, boolean wash, HCell c, int taper,
                                               int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz,
                                               double[] jn) {
        double[] res = trimDoubleSeaMouthOnce(st, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, est, wash, c, taper,
            selfCx, selfCz, inCx, inCz, outCx, outCz, false, jn);
        if (res == null) return null;
        double tCum = res[8];
        double[] curJn = rescaleJn(jn, res[8]);
        double passEst = (est == EST_SEA || est == EST_LAKE) ? est : EST_SEA;
        for (int pass = 1; pass <= 3; pass++) {
            double[] next = trimDoubleSeaMouthOnce(st, p0x, p0z, res[0], res[1], res[2], res[3],
                l0, res[4], res[5], q0, res[6], res[7], passEst, wash, c, taper,
                selfCx, selfCz, inCx, inCz, outCx, outCz, true, curJn);
            if (next == null) break;
            tCum *= next[8];
            curJn = rescaleJn(curJn, next[8]);
            res = next;
        }
        res[8] = Math.max(0.06, Math.min(0.98, tCum));
        return res;
    }

    static double[] trimDoubleSeaMouthOnce(State st,
                                                   double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                                   double l0, double l1, double l2, double q0, double q1, double q2,
                                                   double est, boolean wash, HCell c, int taper,
                                                   int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz,
                                                   boolean onlyIfClimbs, double[] jn) {
        if (wash || taper == 1 || taper == 4 || taper == 5 || taper == 6) return null;
        boolean mouthEst = (est == EST_SEA || est == EST_LAKE);
        if (!mouthEst && Math.min(InlandBasins.height(st, HydroState.cellX(p0x), HydroState.cellZ(p0z)),
                Math.min(InlandBasins.height(st, HydroState.cellX(p1x), HydroState.cellZ(p1z)), InlandBasins.height(st, HydroState.cellX(p2x), HydroState.cellZ(p2z)))) >= SEA + 20.0) {
            return null;
        }
        Poly pl = poly(st, p0x, p0z, p1x, p1z, p2x, p2z, q0, q1, q2, est, false, c.q, taper, jn,
            selfCx, selfCz, inCx, inCz, outCx, outCz);
        int n = pl.xs.length;
        if (n < 3) return null;
        if (!mouthEst) {
            double[] rTail = ChannelNetwork.unwarp(st, pl.xs[n - 1], pl.zs[n - 1]);
            if (!(HydroState.preHydroHeight(rTail[0], rTail[1]) <= WET_SEA && InlandBasins.isOpenOceanAt(rTail[0], rTail[1]))) return null;
        }
        double[] r0 = ChannelNetwork.unwarp(st, pl.xs[0], pl.zs[0]);
        double h0 = HydroState.preHydroHeight(r0[0], r0[1]);
        if (h0 <= WET_SEA && InlandBasins.isOpenOceanAt(r0[0], r0[1])) return null;

        int iEnter = -1, iRunEnd = -1, iDeepest = -1;
        double minRunH = Double.MAX_VALUE, minDeepH = Double.MAX_VALUE;
        double runLen = 0.0;
        double[] hs = new double[n];
        boolean[] openSea = new boolean[n];
        hs[0] = h0;
        for (int i = 1; i < n; i++) {
            double[] r = ChannelNetwork.unwarp(st, pl.xs[i], pl.zs[i]);
            double h = HydroState.preHydroHeight(r[0], r[1]);
            hs[i] = h;
            boolean seaPt = h <= WET_SEA && InlandBasins.isOpenOceanAt(r[0], r[1]);
            openSea[i] = seaPt;
            if (iRunEnd < 0) {
                if (seaPt) {
                    if (iEnter < 0) {
                        iEnter = i;
                        minRunH = h;
                        minDeepH = h;
                        iDeepest = i;
                        runLen = 0.0;
                    } else {
                        runLen += HydroState.hypotFast(pl.xs[i] - pl.xs[i - 1], pl.zs[i] - pl.zs[i - 1]);
                        if (h < minRunH) minRunH = h;
                        if (runLen <= 120.0 && h < minDeepH) {
                            minDeepH = h;
                            iDeepest = i;
                        }
                    }
                    if (i == n - 1 && minRunH < SEA - 1.5) {
                        iRunEnd = i;
                    }
                } else if (iEnter >= 0) {
                    if (minRunH < SEA - 1.5) {
                        iRunEnd = i - 1;
                    } else {
                        iEnter = -1;
                        minRunH = Double.MAX_VALUE;
                        minDeepH = Double.MAX_VALUE;
                        iDeepest = -1;
                        runLen = 0.0;
                    }
                }
            }
        }
        if (iEnter < 0 || iRunEnd < 0) return null;

        boolean climbsBackToLand = false;
        if (iRunEnd < n - 1) {
            for (int i = iRunEnd + 1; i < n; i++) {
                if (hs[i] >= SEA + 0.5 || !openSea[i]) {
                    climbsBackToLand = true;
                    break;
                }
            }
        }
        if (onlyIfClimbs && !climbsBackToLand) return null;
        double seaTailLen = 0.0;
        for (int i = iEnter + 1; i <= iRunEnd; i++) {
            seaTailLen += HydroState.hypotFast(pl.xs[i] - pl.xs[i - 1], pl.zs[i] - pl.zs[i - 1]);
        }
        double targetLen = 100.0;
        if (!climbsBackToLand) {
            if (!mouthEst) return null;
            double qMo = Math.max(c.q, Math.max(q0, Math.max(q1, q2)));
            double deltaSeaReach = 0.0;
            if (qMo >= 6.0) {
                double sf = HydroSolver.cellSedFlux(selfCx, selfCz);
                double baseScale = sf <= 1e-6 ? 0.38 : 0.38 + 1.02 * Math.pow(sf / (sf + 24.0), 0.45);
                double scaleUb = Math.min(1.40, baseScale * 1.12);
                double frUb = Math.min(360.0, (30.0 + 14.0 * Math.sqrt(qMo)) * scaleUb);
                deltaSeaReach = 1.25 * frUb;
            }
            targetLen = Math.max(110.0, deltaSeaReach + 56.0);
            if (seaTailLen <= targetLen + 50.0) return null;
        }

        int iCut = iDeepest;
        double distFromEnter = 0.0;
        for (int i = iEnter + 1; i <= iRunEnd; i++) {
            distFromEnter += HydroState.hypotFast(pl.xs[i] - pl.xs[i - 1], pl.zs[i] - pl.zs[i - 1]);
            if (i >= iDeepest && distFromEnter <= targetLen && openSea[i] && hs[i] < SEA - 1.5) {
                iCut = i;
            }
        }
        if (!openSea[iCut] || hs[iCut] >= SEA - 1.5) {
            for (int i = iEnter; i <= iRunEnd; i++) {
                if (openSea[i] && hs[i] < SEA - 1.5) { iCut = i; break; }
            }
        }
        iCut = Math.min(iRunEnd, Math.max(iCut, Math.min(iRunEnd, iEnter + 1)));
        double tCut = Math.max(0.06, Math.min(0.98, pl.ts[iCut]));
        double omt = 1.0 - tCut;
        double np1x = omt * p0x + tCut * p1x, np1z = omt * p0z + tCut * p1z;
        double np2x = omt * omt * p0x + 2.0 * omt * tCut * p1x + tCut * tCut * p2x;
        double np2z = omt * omt * p0z + 2.0 * omt * tCut * p1z + tCut * tCut * p2z;
        double nl1 = (Double.isNaN(l0) || Double.isNaN(l1)) ? l1 : omt * l0 + tCut * l1;
        double nl2 = Math.min(SEA, (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
            ? SEA : omt * omt * l0 + 2.0 * omt * tCut * l1 + tCut * tCut * l2);
        double nq2 = omt * omt * q0 + 2.0 * omt * tCut * q1 + tCut * tCut * q2;
        double nq1 = 0.5 * (q0 + nq2);
        if (est == EST_SEA || !mouthEst) {
            double[] rNewEnd = ChannelNetwork.unwarp(st, np2x, np2z);
            if (!(HydroState.preHydroHeight(rNewEnd[0], rNewEnd[1]) < SEA - 1.5 && InlandBasins.isOpenOceanAt(rNewEnd[0], rNewEnd[1]))) {
                double candX = pl.xs[iCut], candZ = pl.zs[iCut];
                double[] rCand = ChannelNetwork.unwarp(st, candX, candZ);
                if (HydroState.preHydroHeight(rCand[0], rCand[1]) < SEA - 1.5 && InlandBasins.isOpenOceanAt(rCand[0], rCand[1])) {
                    np2x = candX;
                    np2z = candZ;
                } else {
                    return null;
                }
            }
        }
        return new double[]{np1x, np1z, np2x, np2z, nl1, nl2, nq1, nq2, tCut};
    }

    static double distPointToSeg(double px, double pz, double ax, double az, double bx, double bz) {
        double abx = bx - ax, abz = bz - az;
        double len2 = abx * abx + abz * abz;
        if (len2 <= 1e-12) return HydroState.hypotFast(px - ax, pz - az);
        double t = Math.max(0.0, Math.min(1.0, ((px - ax) * abx + (pz - az) * abz) / len2));
        return HydroState.hypotFast(px - (ax + t * abx), pz - (az + t * abz));
    }

    static double boxDistToCell(double x, double z, int kx, int kz) {
        double minX = kx * (double) CELL, maxX = minX + CELL;
        double minZ = kz * (double) CELL, maxZ = minZ + CELL;
        double dx = x < minX ? minX - x : (x > maxX ? x - maxX : 0.0);
        double dz = z < minZ ? minZ - z : (z > maxZ ? z - maxZ : 0.0);
        return HydroState.hypotFast(dx, dz);
    }

    /** 供本征超段主干河道使用的走廊净空：跳过自身上下游延续主干，保留对所有旁脉与汇入支流骨架的净空约束。 */
    static double corridorClearanceTrunk(State st, double x, double z,
                                                 int skipInX, int skipInZ, int skipSelfX, int skipSelfZ, int skipOutX, int skipOutZ) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        double best = 525.0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int kx = cx + dx, kz = cz + dz;
                boolean isSkipIn = (kx == skipInX && kz == skipInZ);
                boolean isSkipSelf = (kx == skipSelfX && kz == skipSelfZ);
                boolean isSkipOut = (kx == skipOutX && kz == skipOutZ);
                if (boxDistToCell(x, z, kx, kz) >= best) continue;
                HCell kc = HydroSolver.cell(st, kx, kz);
                if (!kc.river && !kc.wash) continue;
                double ccx = HydroState.cellCenter(kx), ccz = HydroState.cellCenter(kz);
                if (!isSkipIn && !isSkipSelf && !isSkipOut && kc.dir >= 0 && kc.dir <= 7) {
                    int dnx = kx + NEIGHBORS[kc.dir][0], dnz = kz + NEIGHBORS[kc.dir][1];
                    double ox = 0.5 * (ccx + HydroState.cellCenter(dnx)), oz = 0.5 * (ccz + HydroState.cellCenter(dnz));
                    double d = distPointToSeg(x, z, ccx, ccz, ox, oz);
                    if (d < best) best = d;
                }
                int mask = ChannelNetwork.d8InMask(st, kx, kz);
                for (int u = 0; u < 8; u++) {
                    if ((mask & (1 << u)) == 0) continue;
                    int ux = kx - NEIGHBORS[u][0], uz = kz - NEIGHBORS[u][1];
                    if (isSkipSelf && ux == skipInX && uz == skipInZ) continue;
                    if (isSkipOut && ux == skipSelfX && uz == skipSelfZ) continue;
                    if (isSkipIn) continue;
                    double ix = 0.5 * (ccx + HydroState.cellCenter(ux)), iz = 0.5 * (ccz + HydroState.cellCenter(uz));
                    double d = isSkipSelf ? HydroState.hypotFast(x - ix, z - iz) : distPointToSeg(x, z, ix, iz, ccx, ccz);
                    if (d >= best) continue;
                    HCell uc = HydroSolver.cell(st, ux, uz);
                    if ((uc.river || uc.wash) && uc.dir == u) best = d;
                }
            }
        }
        double dLk = MacroLakes.foreignWetLakeDist(st, x, z, skipInX, skipInZ, skipOutX, skipOutZ);
        if (dLk < best) best = dLk;
        return best;
    }

    /** 到非本支脉静态 D8 骨架走廊与非连通湿湖的最近距离（只读 cell、d8InMask 与湿湖距离场，严格几何剪枝以防外扩冷求解）。 */
    static double corridorClearance(State st, double x, double z, int skipAx, int skipAz, int skipBx, int skipBz) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        double best = 525.0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int kx = cx + dx, kz = cz + dz;
                if (kx == skipAx && kz == skipAz) continue;
                boolean isSkipB = (kx == skipBx && kz == skipBz);
                if (boxDistToCell(x, z, kx, kz) >= best) continue;
                HCell kc = HydroSolver.cell(st, kx, kz);
                if (!kc.river && !kc.wash) continue;
                double ccx = HydroState.cellCenter(kx), ccz = HydroState.cellCenter(kz);
                if (!isSkipB && kc.dir >= 0 && kc.dir <= 7) {
                    int dnx = kx + NEIGHBORS[kc.dir][0], dnz = kz + NEIGHBORS[kc.dir][1];
                    double ox = 0.5 * (ccx + HydroState.cellCenter(dnx)), oz = 0.5 * (ccz + HydroState.cellCenter(dnz));
                    double d = distPointToSeg(x, z, ccx, ccz, ox, oz);
                    if (d < best) best = d;
                }
                int mask = ChannelNetwork.d8InMask(st, kx, kz);
                for (int u = 0; u < 8; u++) {
                    if ((mask & (1 << u)) == 0) continue;
                    int ux = kx - NEIGHBORS[u][0], uz = kz - NEIGHBORS[u][1];
                    if (isSkipB && ux == skipAx && uz == skipAz) continue;
                    double ix = 0.5 * (ccx + HydroState.cellCenter(ux)), iz = 0.5 * (ccz + HydroState.cellCenter(uz));
                    double d = distPointToSeg(x, z, ix, iz, ccx, ccz);
                    if (d >= best) continue;
                    HCell uc = HydroSolver.cell(st, ux, uz);
                    if ((uc.river || uc.wash) && uc.dir == u) best = d;
                }
            }
        }
        double dLk = MacroLakes.foreignWetLakeDist(st, x, z, skipAx, skipAz, skipBx, skipBz);
        if (dLk < best) best = dLk;
        return best;
    }

    static double softSat(double x, double cap) {
        double a = Math.abs(x);
        double t0 = 0.72 * cap;
        if (a <= t0) return x;
        double span = Math.max(1e-6, cap - t0);
        double soft = t0 + span * Math.tanh((a - t0) / span);
        return x >= 0.0 ? soft : -soft;
    }

    static double clampMeanderLat(double lat, double dCorridor) {
        double cap = 220.0;
        if (Double.isFinite(dCorridor) && dCorridor < 1e6) {
            cap = Math.min(cap, Math.max(8.0, 0.42 * dCorridor));
        }
        double a = Math.abs(lat);
        if (a <= 0.7 * cap) return lat;
        double soft = 0.7 * cap + 0.3 * cap * Math.tanh((a - 0.7 * cap) / (0.3 * cap));
        return lat >= 0.0 ? soft : -soft;
    }

    static double[] polyTangentAt(Poly pl, double t) {
        double dt = Math.min(0.05, 24.0 / Math.max(1.0, pl.arcLen));
        double[] a = polyAt(pl, Math.max(0.0, t - dt));
        double[] b = polyAt(pl, Math.min(1.0, t + dt));
        double tx = b[0] - a[0], tz = b[1] - a[1];
        double tl = HydroState.hypotFast(tx, tz);
        if (tl <= 1e-6 && pl.xs.length >= 2) {
            tx = pl.xs[pl.xs.length - 1] - pl.xs[0];
            tz = pl.zs[pl.zs.length - 1] - pl.zs[0];
            tl = HydroState.hypotFast(tx, tz);
        }
        return tl > 1e-6 ? new double[]{tx / tl, tz / tl} : new double[]{1.0, 0.0};
    }

    static double[] computeConfluenceCubicHandles(double sx, double sz, double dirX, double dirZ,
                                                          double jx, double jz, Poly targetPoly, double targetT,
                                                          double armScale) {
        double dxJ = jx - sx, dzJ = jz - sz;
        double distJ = HydroState.hypotFast(dxJ, dzJ);
        if (distJ < 2.0 || armScale <= 1e-4) {
            return new double[]{
                sx + dxJ / 3.0, sz + dzJ / 3.0,
                sx + (2.0 * dxJ) / 3.0, sz + (2.0 * dzJ) / 3.0
            };
        }
        double bx = dxJ / distJ, bz = dzJ / distJ;
        double dotIn = dirX * bx + dirZ * bz;
        double wDir = (0.38 + 0.44 * HydroState.sstep01((dotIn + 0.35) / 1.15)) * (0.45 + 0.55 * armScale);
        if (dotIn < -0.35) {
            wDir *= HydroState.sstep01((dotIn + 0.85) / 0.50);
        }
        double c1dx = bx * (1.0 - wDir) + dirX * wDir;
        double c1dz = bz * (1.0 - wDir) + dirZ * wDir;
        double c1dl = HydroState.hypotFast(c1dx, c1dz);
        if (c1dl > 1e-6) { c1dx /= c1dl; c1dz /= c1dl; } else { c1dx = bx; c1dz = bz; }
        double h1 = Math.min(0.36 * distJ, 125.0) * armScale;
        double c1x = sx + c1dx * h1;
        double c1z = sz + c1dz * h1;

        double[] mTan = polyTangentAt(targetPoly, targetT);
        double mTx = mTan[0], mTz = mTan[1];
        double rx = sx - jx, rz = sz - jz;
        double cross = mTx * rz - mTz * rx;
        if (Math.abs(cross) < 1e-4 * distJ) cross = mTx * dirZ - mTz * dirX;
        double sideSign = cross >= 0.0 ? 1.0 : -1.0;
        double sideNx = sideSign * (-mTz), sideNz = sideSign * mTx;
        final double theta = Math.toRadians(26.0);
        double cosT = Math.cos(theta), sinT = Math.sin(theta);
        double backRawX = -mTx * cosT + sideNx * sinT;
        double backRawZ = -mTz * cosT + sideNz * sinT;

        double chordDotMain = bx * mTx + bz * mTz;
        double wMerge = HydroState.sstep01((chordDotMain + 0.25) / 0.50) * (0.35 + 0.65 * armScale);
        double b2x = (-bx) * (1.0 - wMerge) + backRawX * wMerge;
        double b2z = (-bz) * (1.0 - wMerge) + backRawZ * wMerge;
        double b2l = HydroState.hypotFast(b2x, b2z);
        if (b2l > 1e-6) { b2x /= b2l; b2z /= b2l; } else { b2x = -bx; b2z = -bz; }
        if (b2x * (-bx) + b2z * (-bz) < 0.25) {
            b2x = 0.5 * (b2x - bx);
            b2z = 0.5 * (b2z - bz);
            double b2l2 = HydroState.hypotFast(b2x, b2z);
            if (b2l2 > 1e-6) { b2x /= b2l2; b2z /= b2l2; } else { b2x = -bx; b2z = -bz; }
        }
        double h2 = Math.min(0.38 * distJ, 130.0) * armScale;
        double c2x = jx + b2x * h2;
        double c2z = jz + b2z * h2;
        return new double[]{c1x, c1z, c2x, c2z};
    }

    static double firstPolySegmentConflict(Poly trib, double ax, double az, double bx, double bz, double clr) {
        double[] xs = trib.xs, zs = trib.zs;
        int nSeg = xs.length - 1;
        for (int i = 0; i < nSeg; i++) {
            double[] uv = segIntersectParam(xs[i], zs[i], xs[i + 1], zs[i + 1], ax, az, bx, bz);
            if (uv != null) return i + uv[0];
        }
        if (clr <= 0.0 || xs.length < 4) return -1.0;
        double segDx = bx - ax, segDz = bz - az;
        double segL2 = segDx * segDx + segDz * segDz;
        if (segL2 <= 1e-6) return -1.0;
        double clr2 = clr * clr, skip2 = 16.0 * 16.0;
        double sx = xs[0], sz = zs[0], ex = xs[nSeg], ez = zs[nSeg];
        for (int i = 1; i < nSeg; i++) {
            double px = xs[i], pz = zs[i];
            if ((px - sx) * (px - sx) + (pz - sz) * (pz - sz) < skip2) continue;
            if ((px - ex) * (px - ex) + (pz - ez) * (pz - ez) < skip2) continue;
            double u = Math.max(0.0, Math.min(1.0, ((px - ax) * segDx + (pz - az) * segDz) / segL2));
            double dx = ax + u * segDx - px, dz = az + u * segDz - pz;
            if (dx * dx + dz * dz < clr2) return (double) i;
        }
        return -1.0;
    }

    static double[] closestOnPolyVec(Poly pl, double wx, double wz) {
        double[] out = new double[2];
        int bi = closestOnPoly(pl, wx, wz, out);
        double d = Math.sqrt(out[0]);
        double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * out[1];
        return new double[]{d, t};
    }

    static double[] segIntersectParam(double x1, double y1, double x2, double y2,
                                              double x3, double y3, double x4, double y4) {
        double rx = x2 - x1, ry = y2 - y1;
        double sx = x4 - x3, sy = y4 - y3;
        double den = rx * sy - ry * sx;
        if (Math.abs(den) <= 1e-12) return null;
        double qpx = x3 - x1, qpy = y3 - y1;
        double u = (qpx * sy - qpy * sx) / den;
        double v = (qpx * ry - qpy * rx) / den;
        if (u > 1e-6 && u < 1.0 - 1e-6 && v >= -1e-6 && v <= 1.0 + 1e-6) {
            return new double[]{u, Math.max(0.0, Math.min(1.0, v))};
        }
        return null;
    }

    static double[] firstRayHitOnPoly(double sx, double sz, double ex, double ez, Poly target) {
        double[] tx = target.xs, tz = target.zs, tt = target.ts;
        double bestR = Double.POSITIVE_INFINITY, bestT = 0.0;
        for (int i = 0; i < tx.length - 1; i++) {
            double[] uv = segIntersectParam(sx, sz, ex, ez, tx[i], tz[i], tx[i + 1], tz[i + 1]);
            if (uv != null && uv[0] > 0.01 && uv[0] < 0.999 && uv[0] < bestR) {
                bestR = uv[0];
                bestT = tt[i] + (tt[i + 1] - tt[i]) * uv[1];
            }
        }
        return Double.isFinite(bestR) ? new double[]{bestR, bestT} : null;
    }

    static double[] firstPolyCrossing(Poly trib, Poly target, boolean sameTargetEnd, double targetEndT) {
        double[] bx = trib.xs, bz = trib.zs;
        double[] tx = target.xs, tz = target.zs, tt = target.ts;
        int jLim = bx.length - 1;
        for (int j = 0; j < jLim; j++) {
            double bestU = Double.POSITIVE_INFINITY;
            double bestT = 0.0, hx = 0.0, hz = 0.0;
            for (int i = 0; i < tx.length - 1; i++) {
                if (sameTargetEnd && j == jLim - 1 && tt[i] <= targetEndT + 0.03 && tt[i + 1] >= targetEndT - 0.03) {
                    continue;
                }
                double[] uv = segIntersectParam(bx[j], bz[j], bx[j + 1], bz[j + 1], tx[i], tz[i], tx[i + 1], tz[i + 1]);
                if (uv != null && uv[0] < bestU) {
                    bestU = uv[0];
                    bestT = tt[i] + (tt[i + 1] - tt[i]) * uv[1];
                    hx = bx[j] + (bx[j + 1] - bx[j]) * uv[0];
                    hz = bz[j] + (bz[j + 1] - bz[j]) * uv[0];
                }
            }
            if (Double.isFinite(bestU)) {
                return new double[]{j + bestU, bestT, hx, hz};
            }
        }
        return null;
    }

    static double[] firstPolyConflict(Poly trib, Poly target, double touchClr) {
        double[] cross = firstPolyCrossing(trib, target, false, 0.0);
        if (cross != null) return cross;
        if (touchClr <= 0.0 || trib.xs.length < 4) return null;
        double[] bx = trib.xs, bz = trib.zs;
        double sx = bx[0], sz = bz[0];
        double ex = bx[bx.length - 1], ez = bz[bz.length - 1];
        double endSkip = Math.min(0.45 * trib.arcLen, Math.max(28.0, 3.1 * touchClr));
        double endSkip2 = endSkip * endSkip;
        double startSkip2 = 18.0 * 18.0;
        for (int j = 1; j < bx.length - 2; j++) {
            double px = bx[j], pz = bz[j];
            double ds2 = (px - sx) * (px - sx) + (pz - sz) * (pz - sz);
            if (ds2 < startSkip2) continue;
            double de2 = (px - ex) * (px - ex) + (pz - ez) * (pz - ez);
            if (de2 < endSkip2) continue;
            double[] cp = closestOnPolyVec(target, px, pz);
            if (cp[0] < touchClr) {
                double[] tp = polyAt(target, cp[1]);
                return new double[]{j, cp[1], tp[0], tp[1]};
            }
        }
        return null;
    }

    static double[] trimToStrait(State st, Poly dnStraitPl,
                                         double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                         double est, boolean wash, HCell c, int taper,
                                         double q0, double q1, double q2,
                                         int selfCx, int selfCz, int inCx, int inCz, int outCx, int outCz) {
        if (dnStraitPl == null) return null;
        double cP1x = p1x, cP1z = p1z, cP2x = p2x, cP2z = p2z;
        int cTaper = taper;
        for (int iter = 0; iter < 5; iter++) {
            Poly cand = poly(st, p0x, p0z, cP1x, cP1z, cP2x, cP2z, q0, q1, q2, est, wash, c.q, cTaper, null,
                selfCx, selfCz, inCx, inCz, outCx, outCz);
            double[] cross = null;
            double[] cx = cand.xs, cz = cand.zs;
            double[] sx = dnStraitPl.xs, sz = dnStraitPl.zs;
            outer:
            for (int j = 0; j < cx.length - 1; j++) {
                for (int i = 0; i < sx.length - 1; i++) {
                    double[] uv = segIntersectParam(cx[j], cz[j], cx[j + 1], cz[j + 1], sx[i], sz[i], sx[i + 1], sz[i + 1]);
                    if (uv == null) continue;
                    double hx = cx[j] + (cx[j + 1] - cx[j]) * uv[0];
                    double hz = cz[j] + (cz[j + 1] - cz[j]) * uv[0];
                    if (HydroState.hypotFast(hx - cx[cx.length - 1], hz - cz[cz.length - 1]) < 1.0) continue;
                    cross = new double[]{hx, hz};
                    break outer;
                }
            }
            if (cross == null) {
                return iter == 0 ? null : new double[]{cP1x, cP1z, cP2x, cP2z, cTaper};
            }
            cP2x = cross[0];
            cP2z = cross[1];
            cP1x = p0x + 0.55 * (cP1x - p0x);
            cP1z = p0z + 0.55 * (cP1z - p0z);
            if (cTaper == 0) cTaper = 1;
            else if (cTaper == 3) cTaper = 2;
            else if (iter >= 2) cTaper = (cTaper == 1 || cTaper == 4) ? 4 : 5;
        }
        return new double[]{cP1x, cP1z, cP2x, cP2z, cTaper};
    }

}
