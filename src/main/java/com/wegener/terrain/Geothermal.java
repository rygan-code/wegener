package com.wegener.terrain;

import com.wegener.erosion.MacroErosion;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0124 破火山口地热（热泉/间歇泉/泥泉、钙华阶地）的"哪里有"：由地质与地形推出（清单 ② → ①），区块生成器只按它放方块。
 * 原：热泉 = 破火山口 × λ140 噪声"间歇泉盆地"（取最高 ~15%）、泥泉 = λ120 噪声酸性区；钙华 = 破火山口外坡 × λ160 噪声最高 ~12%。
 * <ul>
 *   <li><b>热液上涌</b>沿断裂：破火山口环形断裂（口沿陡壁脚下 re≈0.80）、复活穹隆边缘断层（穹隆半径 ≈0.38 口径，取 re≈0.42）、口外环断裂（re≈1.12，诺里斯型）。</li>
 *   <li><b>排泄</b>在地下水汇集的低处：本点比周围 40 格均高低 → 液态主导的热泉/间歇泉（黄石间歇泉盆地都在谷底：Firehole 河谷）；
 *       断裂带上的高处地下水位深，沸腾分离出的蒸汽上升凝结、酸蚀地表 → 泥泉/酸性区（泥火山区、诺里斯酸性区）。</li>
 *   <li><b>钙华</b>：热水在口外环断裂带的低处（外坡环线上的局部最低点，最多 3 处）出流，沿外坡往下流、边流边沉积 → 扇形阶地，离出流口越远扇面越宽、越少
 *       （猛犸温泉在破火山口外、沿断裂出流的坡上）。</li>
 * </ul>
 * 仍随机的：泉的具体撒点、大小、是否间歇泉（格点哈希）——单个泉眼位置取决于未模拟的裂隙细节。
 */
public final class Geothermal {
    private Geothermal() {}

    public static final int HS_G = 14;   // 0090 热泉撒点网格（格）

    /** 谷地度：周围 d 格 4 点平均地面 − 本点地面（格，&gt;0 本点在低处）。 */
    public static double valley(double x, double z, double d) {
        double h0 = MacroErosion.finalHeight(x, z);
        double m = 0.25 * (MacroErosion.finalHeight(x + d, z) + MacroErosion.finalHeight(x - d, z)
            + MacroErosion.finalHeight(x, z + d) + MacroErosion.finalHeight(x, z - d));
        return m - h0;
    }

    /** 热液强度 0..1（只按破火山口几何：断裂带）；re = 破火山口归一距离（calderaAt[1]）。 */
    public static double upflow(double re) {
        double ring = Math.exp(-sq((re - 0.80) / 0.08));          // 环形断裂（口沿陡壁 re 0.84–1 脚下的口底一侧）
        double dome = 0.8 * Math.exp(-sq((re - 0.42) / 0.07));    // 复活穹隆边缘断层
        double outer = 0.6 * Math.exp(-sq((re - 1.12) / 0.08));   // 口外环断裂
        return Math.max(ring, Math.max(dome, outer));
    }

    private static final double[] NONE = new double[0];

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, double[]> springs = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> outflow = new ConcurrentHashMap<>();
        State(long seed, long epoch) { this.seed = seed; this.epoch = epoch; }
    }
    private static volatile State STATE;

    /** 释放静态地热弹簧与溢出缓存，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
    }

    private static State stateFor(long seed) {
        long e = com.wegener.util.SeedEpoch.world();
        State s = STATE;
        if (s != null && s.seed == seed && s.epoch == e) {
            return s;
        }
        if (seed != com.wegener.climate.MacroClimate.seed()) {
            return new State(seed, e);
        }
        synchronized (Geothermal.class) {
            e = com.wegener.util.SeedEpoch.world();
            s = STATE;
            if (s == null || s.seed != seed || s.epoch != e) {
                s = new State(seed, e);
                STATE = s;
            }
            return s;
        }
    }

    /** 热泉候选（全局格点，跨区块一致）：{x, z, r, 泥泉, -, 硅华裙宽, 优先哈希, 间歇泉}；无 null。按格点缓存（每个候选要被 9 个邻格查重叠）。 */
    public static double[] spring(long seed, int gi, int gj) {
        State st = stateFor(seed);
        long key = ((long) gi << 32) ^ (gj & 0xFFFFFFFFL);
        double[] v = st.springs.get(key);
        if (v == null) {
            v = springRaw(seed, gi, gj);
            if (v == null) v = NONE;
            if (st.springs.size() > 48_000) st.springs.clear();
            st.springs.put(key, v);
        }
        return v.length == 0 ? null : v;
    }

    static double[] springRaw(long seed, int gi, int gj) {
        long h = (seed ^ 0x40750F1L) + gi * 0x9E3779B97F4A7C15L + gj * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
        double u1 = ((h >>> 11) & 0xFFFF) / 65536.0, u2 = ((h >>> 27) & 0xFFFF) / 65536.0, u3 = ((h >>> 43) & 0xFFFF) / 65536.0;
        double sx = Math.floor((gi + 0.2 + 0.6 * u1) * HS_G), sz = Math.floor((gj + 0.2 + 0.6 * u2) * HS_G);
        double[] ca = MacroTerrain.calderaAt(sx, sz);
        if (ca == null) return null;
        // 0110 按破火山口类型：火山口湖型无（被湖淹）、草原穹隆型稀少、中央锥型少量
        int ctype = (int) ca[5];
        double tf = ctype == 0 ? 1.0 : ctype == 1 ? 0.0 : ctype == 2 ? 0.12 : 0.3;
        double zf = tf * (ca[1] < 0.95 ? 1.0 : ca[0] < 0.85 ? 0.6 : 0);   // 口外高原只到高原内缘
        if (u3 >= zf * 0.81) return null;
        double g = upflow(ca[1]);
        double wetB = 0, dryB = 0;
        if (g > 0.25) {   // 断裂带外只有零星背景泉（1%），不必算地形
            double hydro = sstep01((valley(sx, sz, 40) + 1) / 5);   // 低处 1、高处 0
            wetB = sstep01((g * hydro - 0.30) / 0.35);              // 液态主导：热泉、间歇泉
            dryB = sstep01((g * (1 - hydro) - 0.40) / 0.35);        // 汽主导：酸性泥泉
        }
        double basin = Math.max(wetB, 0.6 * dryB);
        if (u3 >= zf * (0.01 + 0.80 * basin)) return null;
        boolean mud = dryB > wetB;
        double ur = (h & 0x7FF) / 2048.0;
        double r = 1.0 + 4.5 * ur * ur;                                   // 偏态：大多小泉，少数大池（大棱镜泉型）
        if (mud) r = Math.min(r, 3.0);                                    // 泥泉多是小坑
        // 0098 间歇泉：液态主导盆地里的小泉约四成——硅华锥 + 喷口方块；0110 只黄石型
        boolean geyser = ctype == 0 && !mud && r < 2.2 && wetB > 0.4 && ((h >>> 52) & 0xFF) < 102;
        if (geyser) r = 1.8;   // 锥半径
        return new double[] {sx, sz, r, mud ? 1 : 0, 0, 2 + 4 * basin, (h >>> 3) & 0xFFFFF, geyser ? 1 : 0};
    }

    // ===== 钙华 =====

    static final double OUT_RE = 1.15;   // 出流环（口外环断裂带）
    static final int OUT_N = 48;

    /**
     * 破火山口外坡的出流口方位（弧度，最多 3 个）：出流环上 48 向地面的局部最低点（比左右各 3 向都低）里最低的 3 个——热水从断裂带最低处溢出。按破火山口缓存。
     */
    static double[] outflows(double cx, double cz, double plateauR) {
        State st = stateFor(com.wegener.climate.MacroClimate.seed());
        long key = Double.doubleToLongBits(cx) * 31 + Double.doubleToLongBits(cz);
        double[] v = st.outflow.get(key);
        if (v != null) return v;
        double[] hs = new double[OUT_N];
        for (int k = 0; k < OUT_N; k++) {
            double a = 2 * Math.PI * k / OUT_N, ca = Math.cos(a), sa = Math.sin(a);
            double r = OUT_RE * MacroTerrain.CAL_RC * plateauR;
            double[] c0 = MacroTerrain.calderaAt(cx + r * ca, cz + r * sa);   // 不规则轮廓：同方位上 re ∝ 距离，一步换算到出流环
            if (c0 != null && c0[1] > 0) r *= OUT_RE / c0[1];
            hs[k] = MacroErosion.finalHeight(cx + r * ca, cz + r * sa);
        }
        java.util.List<double[]> mins = new java.util.ArrayList<>();
        for (int k = 0; k < OUT_N; k++) {
            boolean low = true;
            for (int d = 1; d <= 3 && low; d++) low = hs[k] < hs[(k + d) % OUT_N] && hs[k] < hs[(k - d + OUT_N) % OUT_N];
            if (low) mins.add(new double[] {hs[k], 2 * Math.PI * k / OUT_N});
        }
        mins.sort((p, q) -> Double.compare(p[0], q[0]));
        v = new double[Math.min(3, mins.size())];
        for (int i = 0; i < v.length; i++) v[i] = mins.get(i)[1];
        if (st.outflow.size() > 10_000) st.outflow.clear();
        st.outflow.put(key, v);
        return v;
    }

    /**
     * 钙华扇区度（&gt;0.5 成阶地；坡度另判）：出流口方位上的扇形——半角 0.10 rad（出流口）→ 0.30 rad（re 1.9），re 1.15→1.9 渐淡；
     * 扇缘加 λ22/λ45 小噪声抖动（形态细节）。ca = calderaAt(x, z)。
     */
    public static double travertineZone(long seed, double x, double z, double[] ca) {
        if (ca == null || (int) ca[5] != MacroTerrain.CAL_YELLOWSTONE) return 0;
        double reLo = OUT_RE + 0.10 * (vnoise(seed ^ 0x7EA9L, x, z, 45) - 0.5);
        if (ca[1] < reLo || ca[1] > 1.9) return 0;
        double th = Math.atan2(z - ca[3], x - ca[2]);
        double w = 0.10 + 0.20 * (ca[1] - OUT_RE) / (1.9 - OUT_RE), fan = 0;
        for (double a : outflows(ca[2], ca[3], ca[4])) {
            double d = Math.atan2(Math.sin(th - a), Math.cos(th - a));
            fan = Math.max(fan, Math.exp(-sq(d / w)));
        }
        double raw = fan * (1 - 0.5 * sstep01((ca[1] - 1.5) / 0.4)) + 0.12 * (vnoise(seed ^ 0x7EA8L, x, z, 22) - 0.5);
        // 碳酸盐基岩调控钙华沉积：灰岩/台地覆盖区钙华扇更充分，纯结晶岩地盾略收缩（猛犸温泉富集于灰岩基盘之上）
        double carb = Geology.at(x, z)[Geology.CARBONATE];
        return raw * (0.60 + 0.55 * Math.min(1.0, carb * 1.6));
    }

    // ===== 工具 =====

    static double sq(double v) { return v * v; }

    static double sstep01(double t) { t = Math.max(0, Math.min(1, t)); return t * t * (3 - 2 * t); }

    /** 平滑值噪声 0..1（同区块生成器 vnoise）。 */
    static double vnoise(long seed, double x, double z, double wl) {
        double fx = x / wl, fz = z / wl;
        long i = (long) Math.floor(fx), j = (long) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        tx = tx * tx * (3 - 2 * tx); tz = tz * tz * (3 - 2 * tz);
        double a = h01(seed, i, j), b = h01(seed, i + 1, j), c = h01(seed, i, j + 1), d = h01(seed, i + 1, j + 1);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    static double h01(long seed, long i, long j) {
        long h = seed + i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
        return ((h >>> 11) & 0xFFFFF) / (double) 0x100000;
    }
}
