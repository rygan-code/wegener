package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 温暖湿润碳酸盐台地封闭岩溶溶潭（喀斯特天坑水池）：
 * 每 {@code 192×192} 格单元至多生成 1 处（含 32 格安全边距，绝不跨格），
 * 经 24 点封闭圈闭校验（{@code rimMax - rimMin <= 11.5}, {@code level <= rimMin - 1.5}）后平滑刻凹，
 * 并通过 {@link #carve} / {@link #water} / {@link #anyWithin} 接入排水系统。
 */
final class KarstTarns {
    private KarstTarns() {}

    static final int GRID = 192;
    private static final double PAD = 32.0;
    private static final double R_MIN = 14.0, R_MAX = 23.0;
    private static final double LOBE = 1.18;   // R_MAX * LOBE = 27.14 < PAD(32)，绝对自包含于本单元
    private static final double P_KEEP = 0.75;
    private static final int RIM_N = 24;
    private static final int CACHE_MAX = 48_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> tarns = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }
    private static volatile State STATE = new State(0L);

    static final class Tarn {
        final double cx, cz, r, level, depth;
        final double ang, a1, a2, p1, p2;

        Tarn(double cx, double cz, double r, double level, double depth,
             double ang, double a1, double a2, double p1, double p2) {
            this.cx = cx;
            this.cz = cz;
            this.r = r;
            this.level = level;
            this.depth = depth;
            this.ang = ang;
            this.a1 = a1;
            this.a2 = a2;
            this.p1 = p1;
            this.p2 = p2;
        }

        double shape(double th) {
            return 1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2);
        }

        double rho(double x, double z) {
            double dx = x - cx, dz = z - cz;
            double d = Math.hypot(dx, dz);
            if (d < 1e-9) return 0.0;
            double th = Math.atan2(dz, dx) - ang;
            return d / (r * shape(th));
        }
    }

    static void bindSeed(long s) {
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** 快速判定并刻凹喀斯特溶潭；非温湿碳酸盐区或范围外直接返回 {@code h}。 */
    static double carve(double x, double z, double h) {
        if (h <= 65.5) return h;
        Tarn t = at(x, z);
        if (t == null) return h;
        double rho = t.rho(x, z);
        if (rho >= 1.0) return h;
        double w = sstep(1.0, 0.35, rho) * sstep(65.5, 67.5, h);
        double bowl = Math.max(h - 8.5, Math.min(h, t.level - t.depth * (1.0 - rho * rho)));
        return h + (bowl - h) * w;
    }

    /** 喀斯特溶潭水面高程；不在水面或地面未低于水面返回 {@code NaN}。 */
    static double water(double x, double z, double ground) {
        Tarn t = at(x, z);
        if (t == null || t.level <= 63.0 || ground >= t.level || t.rho(x, z) >= 1.0) return Double.NaN;
        return t.level;
    }

    /** 查询 {@code (x, z)} 半径 {@code rr} 内是否存在已成型的喀斯特溶潭。 */
    static boolean anyWithin(double x, double z, double rr) {
        State st = STATE;
        long s = st.seed;
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        int span = 1 + (int) Math.ceil(rr / GRID);
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                int ox = gx + dx, oz = gz + dz;
                long m = cellMix(s, ox, oz);
                if ((m & 0xFFFFL) * (1.0 / 65536.0) >= P_KEEP) continue;
                double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
                double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
                double uR = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
                double cx = ox * (double) GRID + PAD + (GRID - 2.0 * PAD) * uX;
                double cz = oz * (double) GRID + PAD + (GRID - 2.0 * PAD) * uZ;
                double r = R_MIN + (R_MAX - R_MIN) * uR;
                double reach = r * LOBE;
                if (Math.hypot(x - cx, z - cz) > rr + reach) continue;
                Tarn t = getOrEval(st, ox, oz, cx, cz, r);
                if (t != null) return true;
            }
        }
        return false;
    }

    private static Tarn at(double x, double z) {
        State st = STATE;
        long s = st.seed;
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        long m = cellMix(s, gx, gz);
        if ((m & 0xFFFFL) * (1.0 / 65536.0) >= P_KEEP) return null;
        double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
        double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
        double uR = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
        double cx = gx * (double) GRID + PAD + (GRID - 2.0 * PAD) * uX;
        double cz = gz * (double) GRID + PAD + (GRID - 2.0 * PAD) * uZ;
        double r = R_MIN + (R_MAX - R_MIN) * uR;
        double reach = r * LOBE;
        if (Math.abs(x - cx) > reach || Math.abs(z - cz) > reach) return null;
        return getOrEval(st, gx, gz, cx, cz, r);
    }

    private static Tarn getOrEval(State st, int gx, int gz, double cx, double cz, double r) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.tarns.get(key);
        if (cached == null) {
            Tarn t = validate(st.seed, gx, gz, cx, cz, r);
            cached = t == null ? REJECT : t;
            if (st.tarns.size() > CACHE_MAX) st.tarns.clear();
            Object prev = st.tarns.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Tarn) cached;
    }

    private static Tarn validate(long s, int gx, int gz, double cx, double cz, double r) {
        if (MacroTerrain.height(cx, cz) < 68.0) return null;
        double[] geo = Geology.at(cx, cz);
        if (geo[Geology.VOLC] >= 0.35 || geo[Geology.CARBONATE] < 0.30 || geo[Geology.U] >= 95.0) return null;
        if (MacroClimate.temperature(cx, cz) < 6.0 || MacroClimate.precipitation(cx, cz) < 0.34) return null;
        if (MacroHydro.valleyNorm(cx, cz) < 2.2 || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) return null;
        if (Creeks.edgeDistance(cx, cz, 12, false) < 12.0 || Ponds.at(cx, cz) != null) return null;

        double m1 = MacroTerrain.height(cx + r, cz);
        double m2 = MacroTerrain.height(cx - r, cz);
        double m3 = MacroTerrain.height(cx, cz + r);
        double m4 = MacroTerrain.height(cx, cz - r);
        double minMacro = Math.min(Math.min(m1, m2), Math.min(m3, m4));
        double maxMacro = Math.max(Math.max(m1, m2), Math.max(m3, m4));
        if (minMacro < 66.0 || maxMacro - minMacro > 10.5) return null;

        double hCenter = MacroErosion.preTarnHeight(cx, cz);
        if (hCenter < 68.0) return null;

        double ang = 2.0 * Math.PI * hash01(s, gx, gz, 4);
        double a1 = 0.05 + 0.06 * hash01(s, gx, gz, 5);
        double a2 = 0.03 + 0.04 * hash01(s, gx, gz, 6);
        double p1 = 2.0 * Math.PI * hash01(s, gx, gz, 7);
        double p2 = 2.0 * Math.PI * hash01(s, gx, gz, 8);

        double rimMin = Double.POSITIVE_INFINITY, rimMax = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < RIM_N; k++) {
            double th = (2.0 * Math.PI * k) / RIM_N;
            double rr = r * (1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2));
            double rx = cx + rr * Math.cos(th + ang), rz = cz + rr * Math.sin(th + ang);
            if (MacroHydro.valleyNorm(rx, rz) < 1.8 || !Double.isNaN(MacroHydro.lakeWaterLevel(rx, rz))
                    || Creeks.edgeDistance(rx, rz, 12, false) < 4.0) {
                return null;
            }
            double rh = MacroErosion.preTarnHeight(rx, rz);
            if (rh <= 65.5) return null;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
        }
        if (rimMax - rimMin > 6.5) return null;
        if (hCenter > rimMin + 1.5) return null;
        for (int k = 0; k < 4; k++) {
            double th = k * 0.5 * Math.PI;
            double rr = 0.55 * r;
            double mh = MacroErosion.preTarnHeight(cx + rr * Math.cos(th + ang), cz + rr * Math.sin(th + ang));
            if (mh <= 65.5 || mh > rimMin + 3.5) return null;
        }

        double level = rimMin - 1.5;
        if (level < 64.5) return null;
        double depth = 3.0 + 2.2 * hash01(s, gx, gz, 9);
        return new Tarn(cx, cz, r, level, depth, ang, a1, a2, p1, p2);
    }

    private static long cellMix(long s, int gx, int gz) {
        long h = s * 0x9E3779B97F4A7C15L ^ (gx * 0xBF58476D1CE4E5B9L) ^ (gz * 0x94D049BB133111EBL);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static double hash01(long s, int gx, int gz, int salt) {
        long h = s * 0x9E3779B97F4A7C15L ^ (gx * 0xBF58476D1CE4E5B9L)
               ^ (gz * 0x94D049BB133111EBL) ^ (salt * 0x517CC1B727220A95L);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double sstep(double edge0, double edge1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }
}
