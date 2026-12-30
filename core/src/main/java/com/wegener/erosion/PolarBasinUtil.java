package com.wegener.erosion;

/**
 * 共享极坐标闭合盆地几何与岸晕保护工具（纯 Java 确定性，零分配热路径）。
 *
 * <p>统一提供 2/3 次谐波极坐标轮廓 {@code 1 + a1*cos(2θ+p1) + a2*sin(3θ+p2)}、
 * 圆形/椭圆归一化半径 {@code rho}、外缘采样点、平滑刻凹融合及岸晕负起伏限切，
 * 供 {@link KarstTarns}、{@link GlacialCirques}、{@link GlacialPiedmontLakes}、
 * {@link PiedmontSprings}、{@link Ponds} 与 {@link Oxbows} 共用并保持逐位一致。</p>
 */
final class PolarBasinUtil {
    private PolarBasinUtil() {}

    /** 标准 2/3 次极坐标谐波形状因子：{@code 1 + a1*cos(2θ+p1) + a2*sin(3θ+p2)}。 */
    static double harmonicShape(double th, double a1, double p1, double a2, double p2) {
        return 1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2);
    }

    /** 多阶余弦谐波形状因子：{@code 1 + Σ amp[k]*cos((k+2)θ+ph[k])}（供 {@link Ponds} 共用）。 */
    static double cosineHarmonicShape(double th, double[] amp, double[] ph, int harm) {
        double f = 1.0;
        for (int k = 0; k < harm; k++) {
            f += amp[k] * Math.cos((k + 2) * th + ph[k]);
        }
        return f;
    }

    /** 原始候选数组内联版多阶余弦谐波形状因子（零分配）。 */
    static double cosineHarmonicShapeRaw(double th, double[] q, int ampOff, int phOff, int harm) {
        double f = 1.0;
        for (int k = 0; k < harm; k++) {
            f += q[ampOff + k] * Math.cos((k + 2) * th + q[phOff + k]);
        }
        return f;
    }

    /** 圆形谐波盆地归一化半径 {@code rho}（{@code Math.sqrt} 欧氏距）。 */
    static double polarRhoSqrt(double x, double z, double cx, double cz, double r,
                               double ang, double a1, double p1, double a2, double p2) {
        double dx = x - cx, dz = z - cz;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d < 1e-9) return 0.0;
        double th = Math.atan2(dz, dx) - ang;
        return d / (r * harmonicShape(th, a1, p1, a2, p2));
    }

    /** 圆形谐波盆地归一化半径 {@code rho}（{@code Math.hypot} 欧氏距，与原冰斗逐位一致）。 */
    static double polarRhoHypot(double x, double z, double cx, double cz, double r,
                                double ang, double a1, double p1, double a2, double p2) {
        double dx = x - cx, dz = z - cz;
        double d = Math.hypot(dx, dz);
        if (d < 1e-9) return 0.0;
        double th = Math.atan2(dz, dx) - ang;
        return d / (r * harmonicShape(th, a1, p1, a2, p2));
    }

    /** 椭圆谐波盆地归一化半径 {@code rho}（按主轴 {@code (axisX, axisZ)} 与半长/半宽投影，与山麓湖逐位一致）。 */
    static double ellipticRhoHypot(double x, double z, double cx, double cz,
                                   double axisX, double axisZ, double halfLen, double halfWid,
                                   double a1, double p1, double a2, double p2) {
        double dx = x - cx, dz = z - cz;
        double uAxis = dx * axisX + dz * axisZ;
        double uCross = -dx * axisZ + dz * axisX;
        double u = uAxis / halfLen, v = uCross / halfWid;
        double dEll = Math.hypot(u, v);
        if (dEll < 1e-9) return 0.0;
        double th = Math.atan2(v, u);
        return dEll / harmonicShape(th, a1, p1, a2, p2);
    }

    /** 椭圆谐波盆地 {@code (rhoTarget, th)} 处世界坐标。 */
    static double[] ellipticPoint(double cx, double cz, double rhoTarget, double th,
                                  double axisX, double axisZ, double halfLen, double halfWid,
                                  double a1, double p1, double a2, double p2) {
        double rr = rhoTarget * harmonicShape(th, a1, p1, a2, p2);
        double uAxis = rr * Math.cos(th) * halfLen;
        double uCross = rr * Math.sin(th) * halfWid;
        return new double[] {
            cx + uAxis * axisX - uCross * axisZ,
            cz + uAxis * axisZ + uCross * axisX
        };
    }

    /** 偏心旋转余弦谐波盆地归一化半径 {@code rho}（供 {@link Ponds} 共用）。 */
    static double eccentricCosineRho(double x, double z, double cx, double cz, double r,
                                     double cosAng, double sinAng, double ex,
                                     double[] amp, double[] ph, int harm) {
        double dx = x - cx, dz = z - cz;
        double u = (dx * cosAng + dz * sinAng) / ex, v = (-dx * sinAng + dz * cosAng) * ex;
        double d = Math.sqrt(u * u + v * v);
        if (d < 1e-9) return 0.0;
        return d / (r * cosineHarmonicShape(Math.atan2(v, u), amp, ph, harm));
    }

    /** 均分极角采样点方位角 {@code 2π·k / rimN}。 */
    static double rimAngle(int k, int rimN) {
        return (2.0 * Math.PI * k) / rimN;
    }

    /** 平滑刻凹线性融合：{@code h + (target - h) * weight}。 */
    static double smoothCarveBlend(double h, double target, double weight) {
        return h + (target - h) * weight;
    }

    /** 岸晕负起伏硬钳位：防止 {@code withRelief} 将水体岸缘压低至 {@code level + margin} 以下引发漏水。 */
    static double clampShoreNegativeRelief(double r, double level, double margin, double h) {
        if (r >= 0.0) return r;
        double lim = Math.min(0.0, level + margin - h);
        return r < lim ? lim : r;
    }

    /** 岸晕负起伏权重融合钳位（供 {@link Ponds} 宽岸晕渐隐使用）。 */
    static double blendShoreNegativeRelief(double r, double level, double margin, double h, double weight) {
        if (r >= 0.0) return r;
        double lim = Math.min(0.0, level + margin - h);
        return r < lim ? r + (lim - r) * weight : r;
    }

    /** 三次 Hermite 平滑阶跃（支持升降序边界 {@code edge0}→{@code edge1}）。 */
    static double sstep(double edge0, double edge1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }
}
