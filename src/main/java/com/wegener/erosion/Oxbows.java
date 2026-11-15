package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0106 牛轭湖：平原大河泛滥平原上、紧挨河道的弯月形废弃河道湖（截弯取直后留下的旧河曲）。
 *
 * <p>选址（全局 192 格网格，每格一个候选点 P，纯函数——跨区块一致）：P 在大河（槽半宽 ≥3）谷底、离槽边 6–60 格、河面 64–140；
 * 河道方向取槽距离场的梯度。形状：以 P 为弧顶、圆心朝河道一侧（C = P + 指向河道 × R）的 220° 环带，两端收窄成弯月，开口朝河——
 * 像一段被截断的旧河曲。整条弧（内外两圈 + 中线）须在平地（高差 ≤3）、不碰河/溪/湖/海。</p>
 *
 * <p>水位 L = 弧带内外两圈与中线采样的地面（不含牛轭湖的最终面）最低处 − 0.4；湖底刻到 L 下 1–2 格；湖外 2 格内低于 L + 0.6 的洼处垫高——
 * 湖四邻不低于水面，不外溢（不靠采样密度）。作为最终面的最后一步叠加（在起伏层、火山口之后），水位按叠加前的面算，无循环依赖。</p>
 */
final class Oxbows {
    private Oxbows() {}

    static final int GRID = 192;
    static final double R_MIN = 10, R_MAX = 40, SPAN = Math.toRadians(110);   // 弧半径、半张角
    static final double BANK = 2.0;   // 湖外垫岸宽

    /**
     * 一个牛轭湖候选：圆心、半径、带半宽、背河方向（单位矢量）、河槽半宽；水位与验证结果惰性求（只在有列落到弧带附近时——
     * 沿弧验证每点要求一次最终面，全算让冷启动 +57%）。level：NaN = 未验证，−∞ = 验证不过。
     */
    static final class Site {
        final double cx, cz, r, hw, ax, az, chw;
        volatile double level = Double.NaN;
        Site(double cx, double cz, double r, double hw, double ax, double az, double chw) {
            this.cx = cx; this.cz = cz; this.r = r; this.hw = hw; this.ax = ax; this.az = az; this.chw = chw;
        }
        double level() {
            double l = level;
            if (Double.isNaN(l)) { l = validate(this); level = l; }
            return l;
        }
    }

    private static final Site NONE = new Site(0, 0, 0, 0, 1, 0, 0);
    private static final ConcurrentHashMap<Long, Site> SITES = new ConcurrentHashMap<>();
    private static volatile long seed;

    static void bindSeed(long s) {
        seed = s;
        SITES.clear();
    }

    /** 叠加牛轭湖后的地面（h = 叠加前的最终面）。 */
    static double carve(double x, double z, double h) {
        if (MacroHydro.valleyNorm(x, z) > 1.35) return h;
        double out = h;
        int gx = Math.floorDiv((int) Math.floor(x), GRID), gz = Math.floorDiv((int) Math.floor(z), GRID);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Site s = site(gx + dx, gz + dz);
                if (s == NONE) continue;
                double e = edge(s, x, z);   // <0 湖内（-半宽..0），>0 湖外
                if (e > BANK) continue;
                double lv = s.level();
                if (lv == Double.NEGATIVE_INFINITY) continue;
                if (e < 0) {
                    double t = -e / Math.max(0.5, halfWidth(s, x, z));
                    out = Math.min(out, lv - 1.0 - 0.8 * Math.min(1, t));
                } else {
                    out = Math.max(out, lv + 0.6);   // 垫岸（只抬洼处，原地面已不低于 L + 0.4 的不变）
                }
            }
        }
        return out;
    }

    /** 牛轭湖水面：湖内且地面低于水面 → 水位，否则 NaN。 */
    static double water(double x, double z, double ground) {
        if (MacroHydro.valleyNorm(x, z) > 1.35) return Double.NaN;
        int gx = Math.floorDiv((int) Math.floor(x), GRID), gz = Math.floorDiv((int) Math.floor(z), GRID);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Site s = site(gx + dx, gz + dz);
                if (s == NONE || edge(s, x, z) >= 0) continue;
                double lv = s.level();
                if (lv != Double.NEGATIVE_INFINITY && ground < lv) return lv;
            }
        }
        return Double.NaN;
    }

    /** 到弧带边的有符号距离（负 = 带内）。带半宽随角度收窄（两端成尖），张角外按端点圆帽算。 */
    private static double edge(Site s, double x, double z) {
        double dx = x - s.cx, dz = z - s.cz, d = Math.hypot(dx, dz);
        if (d > s.r + s.hw + BANK + 1 || d < s.r - s.hw - BANK - 1) return Double.MAX_VALUE;
        double ang = angle(s, dx, dz);
        if (ang > SPAN) return Double.MAX_VALUE;
        return Math.abs(d - s.r) - halfWidth(s, x, z);
    }

    private static double halfWidth(Site s, double x, double z) {
        double ang = angle(s, x - s.cx, z - s.cz) / SPAN;   // 0 弧顶 … 1 端点
        return s.hw * Math.sqrt(Math.max(0, 1 - ang * ang * ang * ang));
    }

    /** (dx,dz) 与背河方向的夹角（弧度，0..π）。 */
    private static double angle(Site s, double dx, double dz) {
        double l = Math.hypot(dx, dz);
        if (l < 1e-9) return Math.PI;
        return Math.acos(Math.max(-1, Math.min(1, (dx * s.ax + dz * s.az) / l)));
    }

    // ===== 选址 =====

    private static Site site(int gx, int gz) {
        long k = com.wegener.util.HashKeys.of(gx, gz);
        Site s = SITES.get(k);
        if (s != null) return s;
        s = build(gx, gz);
        if (SITES.size() > 100_000) SITES.clear();
        SITES.put(k, s);
        return s;
    }

    private static Site build(int gx, int gz) {
        // 0129 改由河流蜿蜒折线曲率峰驱动（外岸弯道极大处才可能截弯取直成牛轭湖），只在尺寸/离槽距保留哈希变化
        double[] bend = MacroHydro.oxbowBendAt(gx, gz, GRID);
        if (bend == null) return NONE;
        double bx = bend[0], bz = bend[1], ox = bend[2], oz = bend[3], chw = bend[4];
        double r = Math.max(R_MIN, Math.min(R_MAX, 1.6 * chw + 6 + 10 * hash01(gx, gz, 3)));
        double gap = Math.max(6 + 50 * hash01(gx, gz, 4), r - 0.5 * chw);   // 离槽边 6–56 格且圆心不越河中线
        if (gap > 60) return NONE;
        double px = bx + ox * (chw + gap), pz = bz + oz * (chw + gap);
        if (MacroHydro.valleyNorm(px, pz) >= 0.9) return NONE;
        double hw = Math.max(1.5, Math.min(4, 0.6 * chw));
        double cx = px - ox * r, cz = pz - oz * r;
        return new Site(cx, cz, r, hw, ox, oz, chw);   // 背河方向 = 弯道外法向
    }

    /** 沿弧验证（每 10°，内外两圈与中线）：先查廉价的水体条件，全过再求地形；返回水位或 −∞。 */
    private static double validate(Site s) {
        double base = Math.atan2(s.az, s.ax);
        java.util.List<double[]> pts = new java.util.ArrayList<>();
        for (double th = -SPAN; th <= SPAN + 1e-9; th += Math.toRadians(10)) {
            double ca = Math.cos(base + th), sa = Math.sin(base + th);
            double w = s.hw * Math.sqrt(Math.max(0, 1 - Math.pow(Math.abs(th) / SPAN, 4)));
            for (double rr : new double[] {s.r - w - 1.5, s.r, s.r + w + 1.5}) pts.add(new double[] {s.cx + ca * rr, s.cz + sa * rr});
        }
        for (double[] p : pts) {
            double[] q = MacroHydro.channelProfile(p[0], p[1]);
            if (q != null && q[0] < q[1] + 3) return Double.NEGATIVE_INFINITY;                     // 碰河
            if (!Double.isNaN(MacroHydro.waterLevel(p[0], p[1]))) return Double.NEGATIVE_INFINITY;   // 河/湖水
            double[] pn = Ponds.near(p[0], p[1]);
            if (pn != null && pn[0] < 1.3) return Double.NEGATIVE_INFINITY;                         // 小湖
        }
        for (double[] p : pts) {
            if (Creeks.edgeDistance(p[0], p[1], 4, false) < 3) return Double.NEGATIVE_INFINITY;      // 小溪
        }
        double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
        for (double[] p : pts) {
            double g = MacroErosion.withCrater(p[0], p[1], MacroErosion.finalNoCrater(p[0], p[1]));
            if (g < 64.5) return Double.NEGATIVE_INFINITY;                                          // 近海
            mn = Math.min(mn, g); mx = Math.max(mx, g);
            if (mx - mn > 3) return Double.NEGATIVE_INFINITY;                                       // 不平
        }
        double level = mn - 0.4;
        return level < 64.2 ? Double.NEGATIVE_INFINITY : level;
    }

    private static double hash01(long a, long b, long c) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL + c * 0x2545F4914F6CDD1DL + 0x0B0B0L;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
