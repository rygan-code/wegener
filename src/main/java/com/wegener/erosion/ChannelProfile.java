package com.wegener.erosion;

/**
 * 共享水道折线距离与断面刻槽几何工具（纯 Java 确定性，零分配热路径）。
 *
 * <p>集中点到线段/折线投影、对称与非对称抛物线河床剖面及岸缘平滑渐隐，
 * 供 {@link Oxbows}、{@link GreatMarshes}、{@link PiedmontSprings} 与 {@link Drainage} 共用并保持逐位一致。</p>
 */
final class ChannelProfile {
    private ChannelProfile() {}

    /** 点 {@code (px, pz)} 到线段 {@code (ax, az)-(bx, bz)} 的最小欧氏距离平方。 */
    static double pointSegDist2(double px, double pz, double ax, double az, double bx, double bz) {
        double vx = bx - ax, vz = bz - az;
        double l2 = vx * vx + vz * vz;
        double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((px - ax) * vx + (pz - az) * vz) / l2)) : 0.0;
        double dx = px - (ax + vx * t), dz = pz - (az + vz * t);
        return dx * dx + dz * dz;
    }

    /** 点 {@code (x, z)} 到预计算边向量折线的最小距离平方（零分配）。 */
    static double polylineDist2Precomp(double[] xs, double[] zs,
                                       double[] segEx, double[] segEz, double[] segInvL2,
                                       double x, double z) {
        double bd2 = Double.POSITIVE_INFINITY;
        int segs = segEx.length;
        for (int k = 0; k < segs; k++) {
            double ax = xs[k], az = zs[k], ex = segEx[k], ez = segEz[k], invL2 = segInvL2[k];
            double t = invL2 == 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((x - ax) * ex + (z - az) * ez) * invL2));
            double dx = ax + ex * t - x, dz = az + ez * t - z;
            double d2 = dx * dx + dz * dz;
            if (d2 < bd2) bd2 = d2;
        }
        return bd2;
    }

    /**
     * 点 {@code (x, z)} 到预计算带方向属性折线的最近采样（零分配），
     * 向 {@code out4} 写入 {@code {dist, sParam, wHalfInterpolated, signedSideVal}}。
     */
    static void nearestOnPolylinePrecompInto(double[] px, double[] pz,
                                             double[] segEx, double[] segEz,
                                             double[] segInvL2, double[] segInvLen,
                                             double[] ps, double[] wArr, double orient,
                                             double x, double z, double[] out4) {
        double bd2 = Double.POSITIVE_INFINITY, bt = 0.0;
        int bi = 0;
        int segs = segEx.length;
        for (int k = 0; k < segs; k++) {
            double ax = px[k], az = pz[k], ex = segEx[k], ez = segEz[k], invL2 = segInvL2[k];
            double t = invL2 == 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((x - ax) * ex + (z - az) * ez) * invL2));
            double dx = ax + ex * t - x, dz = az + ez * t - z;
            double d2 = dx * dx + dz * dz;
            if (d2 < bd2) {
                bd2 = d2;
                bi = k;
                bt = t;
            }
        }
        double sideVal = (segEx[bi] * (z - pz[bi]) - segEz[bi] * (x - px[bi])) * orient * segInvLen[bi];
        double sp = ps[bi] + (ps[bi + 1] - ps[bi]) * bt;
        double wHalf = wArr[bi] + (wArr[bi + 1] - wArr[bi]) * bt;
        out4[0] = Math.sqrt(bd2);
        out4[1] = sp;
        out4[2] = wHalf;
        out4[3] = sideVal;
    }

    /**
     * 沿折线水道采样最近点并插值水位/半宽/深度（零分配），
     * 向 {@code out4} 写入 {@code {bestD2, lv, hw, dep}}（供 {@link GreatMarshes} 复用）。
     */
    static void samplePolylineChannelInto(double x, double z,
                                          double[] xs, double[] zs,
                                          double[] lvs, double[] hws, double[] deps,
                                          double defaultLv, double[] out4) {
        double bestD2 = Double.POSITIVE_INFINITY;
        double lv = defaultLv, hw = 5.0, dep = 2.0;
        for (int i = 0; i + 1 < xs.length; i++) {
            double ax = xs[i], az = zs[i];
            double vx = xs[i + 1] - ax, vz = zs[i + 1] - az;
            double l2 = vx * vx + vz * vz;
            double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((x - ax) * vx + (z - az) * vz) / l2)) : 0.0;
            double px = ax + vx * t, pz = az + vz * t;
            double d2 = (x - px) * (x - px) + (z - pz) * (z - pz);
            if (d2 < bestD2) {
                bestD2 = d2;
                lv = lvs[i] + (lvs[i + 1] - lvs[i]) * t;
                hw = hws[i] + (hws[i + 1] - hws[i]) * t;
                dep = deps[i] + (deps[i + 1] - deps[i]) * t;
            }
        }
        out4[0] = bestD2;
        out4[1] = lv;
        out4[2] = hw;
        out4[3] = dep;
    }

    /**
     * 沿细流折线采样归一化宽距 {@code u = dist / w} 与水位（零分配），
     * 向 {@code out3} 写入 {@code {bestU, bestLv, bestDist}}（供 {@link PiedmontSprings} 复用）。
     */
    static void sampleNormalizedRunnelInto(double x, double z,
                                           double[] vx, double[] vz, double[] vl, double[] vw,
                                           double[] out3) {
        double bestU = Double.POSITIVE_INFINITY;
        double bestLv = Double.NaN;
        double bestDist = Double.POSITIVE_INFINITY;
        int n = vx.length;
        if (n >= 2) {
            for (int i = 0; i < n - 1; i++) {
                double ax = vx[i], az = vz[i], bx = vx[i + 1], bz = vz[i + 1];
                double sx = bx - ax, sz = bz - az;
                double l2 = sx * sx + sz * sz;
                if (l2 < 1e-9) continue;
                double t = Math.max(0.0, Math.min(1.0, ((x - ax) * sx + (z - az) * sz) / l2));
                double px = ax + sx * t, pz = az + sz * t;
                double dx = x - px, dz = z - pz;
                double dist = Math.sqrt(dx * dx + dz * dz);
                double w = vw[i] + (vw[i + 1] - vw[i]) * t;
                double u = dist / Math.max(0.5, w);
                if (u < bestU) {
                    bestU = u;
                    bestLv = vl[i] + (vl[i + 1] - vl[i]) * t;
                    bestDist = dist;
                } else if (dist < bestDist) {
                    bestDist = dist;
                }
            }
        }
        out3[0] = bestU;
        out3[1] = bestLv;
        out3[2] = bestDist;
    }

    /** 标准对称/非对称水道床面高程（转发至 {@link Drainage#carveBed}）。 */
    static double carveBed(double dist, double halfWidth, double level, double depth) {
        return Drainage.carveBed(dist, halfWidth, level, depth);
    }

    /** 带点坝浅滩因子 {@code shoal ∈ [0,1]} 的非对称河床高程（转发至 {@link Drainage#carveBed}）。 */
    static double carveBed(double dist, double halfWidth, double level, double depth, double shoal) {
        return Drainage.carveBed(dist, halfWidth, level, depth, shoal);
    }

    /** 幂律对称抛物槽床面高程：{@code level - max(minDepth, depth * (1 - u^exp))}。 */
    static double parabolicBed(double dist, double halfWidth, double level, double depth, double exp, double minDepth) {
        double u = Math.min(1.0, dist / Math.max(0.5, halfWidth));
        return level - Math.max(minDepth, depth * (1.0 - Math.pow(u, exp)));
    }

    /** 归一化宽度 {@code u} 上的二次抛物槽床面高程：{@code level - depth * max(0, 1 - min(1,u)^2)}。 */
    static double unitParabolicBed(double u, double level, double depth) {
        double uc = Math.min(1.0, u);
        return level - depth * Math.max(0.0, 1.0 - uc * uc);
    }

    /** 非对称弯道断面深度剖面因子 ∈ [0, 1]（外凹岸 {@code outerExp} 陡深、内凸岸 {@code innerExp} 缓斜）。 */
    static double asymmetricCrossProfile(double qCut, double thalweg, double outerExp, double innerExp) {
        double prof = qCut >= thalweg
            ? 1.0 - Math.pow((qCut - thalweg) / (1.0 - thalweg), outerExp)
            : 1.0 - Math.pow((thalweg - qCut) / (1.0 + thalweg), innerExp);
        return Math.max(0.0, prof);
    }

    /** 水道岸缘平滑渐隐因子 ∈ [0, 1]（内缘为 1、外缘为 0）。 */
    static double bankFade(double dist, double innerEdge, double outerEdge) {
        return 1.0 - PolarBasinUtil.sstep(innerEdge, outerEdge, dist);
    }
}
