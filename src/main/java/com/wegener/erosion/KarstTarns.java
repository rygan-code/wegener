package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 喀斯特表层封闭落水洞（Doline）：
 * 干式封闭漏斗凹陷，对接 {@link com.wegener.worldgen.DeepCavernsPlanner} 地下暗河洞穴网（per {@code SINK_GRID=160×160} 自包含）。
 * 自 Wave 3 起迁入 Stage 4（{@link MacroErosion#finalNoCrater}，起伏层之前，校验基准统一使用 {@link MacroErosion#baseFinal}），
 * 并通过 {@link #reliefFade} 在起伏层内平滑豁免落水洞坑壁，杜绝水体冲突与陡坡切变。
 * 原独立网格含水喀斯特溶潭已自 0.6.0 第三阶段统一并入 {@link Ponds} {@code GEN_KARST} 物理水文引擎；
 * {@link #anyWithin} 代理至 {@link Ponds#anyKarstWithin} 以兼容成就及避让契约。
 */
final class KarstTarns {
    private KarstTarns() {}

    private static final int SINK_GRID = 160;
    private static final double SINK_PAD = 24.0;
    private static final double SINK_R_MIN = 9.0, SINK_R_MAX = 17.0;
    private static final double SINK_LOBE = 1.16;   // SINK_R_MAX * SINK_LOBE = 19.72 < SINK_PAD(24)，绝对自包含
    private static final double SINK_P_KEEP = 0.68;
    private static final double RELIEF_FADE_IN = 0.90;
    private static final double RELIEF_FADE_OUT = 1.48;
    private static final double RELIEF_SEARCH_PAD = SINK_R_MAX * SINK_LOBE * RELIEF_FADE_OUT + 1.0;
    private static final int CACHE_MAX = 48_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> sinkholes = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }
    private static volatile State STATE = new State(0L);

    static void bindSeed(long s) {
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** Stage 4 刻凹干喀斯特表层落水洞（Doline，位于 {@code withRelief} 之前）；含水喀斯特湖统一由 {@link Ponds} 刻凹。 */
    static double carve(double x, double z, double h) {
        if (h <= 65.5) return h;
        Sinkhole sh = sinkholeAt(x, z);
        if (sh == null) return h;
        double rho = sh.rho(x, z);
        if (rho >= 1.0) return h;
        double avoid = Drainage.hydroAvoidFade(x, z, true, 2.0, 12.0);
        if (avoid <= 0.0) return h;
        double w = PolarBasinUtil.sstep(1.0, 0.0, rho) * PolarBasinUtil.sstep(65.5, 68.0, h) * avoid;
        return Math.max(64.8, h - sh.depth * w);
    }

    /**
     * 起伏层与海岸沉溺喀斯特避让权重 ∈ [0, 1]（落水洞碗内 ρ <= 0.90 为 0，ρ ∈ [0.90, 1.48] C1 平滑恢复至 1）：
     * 防止后置 {@code withRelief} 破坏 Stage-4 落水洞平滑碗壁或将其底面压低于 {@code y = 64.5}。
     */
    static double reliefFade(double x, double z) {
        State st = STATE;
        long s = st.seed;
        int gx0 = Math.floorDiv((int) Math.floor(x), SINK_GRID);
        int gz0 = Math.floorDiv((int) Math.floor(z), SINK_GRID);
        double lx = x - gx0 * (double) SINK_GRID;
        double lz = z - gz0 * (double) SINK_GRID;
        int dxMin = lx < RELIEF_SEARCH_PAD ? -1 : 0;
        int dxMax = lx > SINK_GRID - RELIEF_SEARCH_PAD ? 1 : 0;
        int dzMin = lz < RELIEF_SEARCH_PAD ? -1 : 0;
        int dzMax = lz > SINK_GRID - RELIEF_SEARCH_PAD ? 1 : 0;
        double fade = 1.0;
        for (int dz = dzMin; dz <= dzMax; dz++) {
            for (int dx = dxMin; dx <= dxMax; dx++) {
                int ox = gx0 + dx, oz = gz0 + dz;
                long m = cellMix(s ^ 0x51A4L, ox, oz);
                if ((m & 0xFFFFL) * (1.0 / 65536.0) >= SINK_P_KEEP) continue;
                double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
                double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
                double uR = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
                double cx = ox * (double) SINK_GRID + SINK_PAD + (SINK_GRID - 2.0 * SINK_PAD) * uX;
                double cz = oz * (double) SINK_GRID + SINK_PAD + (SINK_GRID - 2.0 * SINK_PAD) * uZ;
                double r = SINK_R_MIN + (SINK_R_MAX - SINK_R_MIN) * uR;
                double reach = r * SINK_LOBE * RELIEF_FADE_OUT;
                if (Math.abs(x - cx) > reach || Math.abs(z - cz) > reach) continue;
                Sinkhole sh = getOrEvalSinkhole(st, s, ox, oz, cx, cz, r);
                if (sh == null) continue;
                double rho = sh.rho(x, z);
                if (rho < RELIEF_FADE_OUT) {
                    fade *= PolarBasinUtil.sstep(RELIEF_FADE_IN, RELIEF_FADE_OUT, rho);
                    if (fade <= 0.0) return 0.0;
                }
            }
        }
        return fade;
    }

    /** 喀斯特表层封闭落水洞（Doline）描述子：仅做干式封闭漏斗凹陷，不填水、不穿海平面。 */
    private static final class Sinkhole {
        final double cx, cz, r, depth;
        final double ang, a1, a2, p1, p2;

        Sinkhole(double cx, double cz, double r, double depth,
                 double ang, double a1, double a2, double p1, double p2) {
            this.cx = cx; this.cz = cz; this.r = r; this.depth = depth;
            this.ang = ang; this.a1 = a1; this.a2 = a2; this.p1 = p1; this.p2 = p2;
        }

        double shape(double th) {
            return PolarBasinUtil.harmonicShape(th, a1, p1, a2, p2);
        }

        double rho(double x, double z) {
            return PolarBasinUtil.polarRhoSqrt(x, z, cx, cz, r, ang, a1, p1, a2, p2);
        }
    }

    /** 查询 {@code (x, z)} 处地表落水洞状态 {@code {rho, depth, cx, cz}}，不在落水洞内返回 {@code null}。 */
    public static double[] sinkholeInfo(double x, double z) {
        Sinkhole sh = sinkholeAt(x, z);
        if (sh == null) return null;
        double rho = sh.rho(x, z);
        if (rho >= 1.0) return null;
        return new double[] {rho, sh.depth, sh.cx, sh.cz};
    }

    private static Sinkhole sinkholeAt(double x, double z) {
        State st = STATE;
        long s = st.seed;
        int gx = Math.floorDiv((int) Math.floor(x), SINK_GRID);
        int gz = Math.floorDiv((int) Math.floor(z), SINK_GRID);
        long m = cellMix(s ^ 0x51A4L, gx, gz);
        if ((m & 0xFFFFL) * (1.0 / 65536.0) >= SINK_P_KEEP) return null;
        double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
        double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
        double uR = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
        double cx = gx * (double) SINK_GRID + SINK_PAD + (SINK_GRID - 2.0 * SINK_PAD) * uX;
        double cz = gz * (double) SINK_GRID + SINK_PAD + (SINK_GRID - 2.0 * SINK_PAD) * uZ;
        double r = SINK_R_MIN + (SINK_R_MAX - SINK_R_MIN) * uR;
        double reach = r * SINK_LOBE;
        if (Math.abs(x - cx) > reach || Math.abs(z - cz) > reach) return null;
        return getOrEvalSinkhole(st, s, gx, gz, cx, cz, r);
    }

    private static Sinkhole getOrEvalSinkhole(State st, long s, int gx, int gz, double cx, double cz, double r) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.sinkholes.get(key);
        if (cached == null) {
            Sinkhole sh = validateSinkhole(s, gx, gz, cx, cz, r);
            cached = sh == null ? REJECT : sh;
            if (st.sinkholes.size() > CACHE_MAX) st.sinkholes.clear();
            Object prev = st.sinkholes.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Sinkhole) cached;
    }

    /** 查询 {@code (x, z)} 半径 {@code rr} 内是否存在已成型的喀斯特落水洞。 */
    static boolean anySinkholeWithin(double x, double z, double rr) {
        State st = STATE;
        long s = st.seed;
        int gx = Math.floorDiv((int) Math.floor(x), SINK_GRID);
        int gz = Math.floorDiv((int) Math.floor(z), SINK_GRID);
        int span = 1 + (int) Math.ceil(rr / SINK_GRID);
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                int ox = gx + dx, oz = gz + dz;
                long m = cellMix(s ^ 0x51A4L, ox, oz);
                if ((m & 0xFFFFL) * (1.0 / 65536.0) >= SINK_P_KEEP) continue;
                double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
                double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
                double uR = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
                double cx = ox * (double) SINK_GRID + SINK_PAD + (SINK_GRID - 2.0 * SINK_PAD) * uX;
                double cz = oz * (double) SINK_GRID + SINK_PAD + (SINK_GRID - 2.0 * SINK_PAD) * uZ;
                double r = SINK_R_MIN + (SINK_R_MAX - SINK_R_MIN) * uR;
                double reach = r * SINK_LOBE;
                double ddx = x - cx, ddz = z - cz;
                double lim = rr + reach;
                if (ddx * ddx + ddz * ddz > lim * lim) continue;
                if (getOrEvalSinkhole(st, s, ox, oz, cx, cz, r) != null) return true;
            }
        }
        return false;
    }

    private static Sinkhole validateSinkhole(long s, int gx, int gz, double cx, double cz, double r) {
        if (MacroTerrain.height(cx, cz) < 72.0) return null;
        if (MacroTerrain.inActiveVolcanoCore(cx, cz, 80.0)) return null;
        double[] geo = Geology.at(cx, cz);
        if (geo[Geology.CARBONATE] < 0.42 || geo[Geology.VOLC] >= 0.25 || geo[Geology.U] >= 110.0) return null;
        if (MacroClimate.temperature(cx, cz) < 2.0 || MacroClimate.precipitation(cx, cz) < 0.26) return null;
        if (MacroHydro.openSeaFade(cx, cz) > 0.12
                || MacroHydro.valleyNorm(cx, cz) < 1.6
                || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))
                || !Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))
                || MacroHydro.nearestRiverEdgeWithin(cx, cz, r + 18.0, true) < r + 10.0
                || Oxbows.coastalFade(cx, cz) < 0.99
                || GlacialCirques.infoAt(cx, cz) != null
                || GlacialPiedmontLakes.infoAt(cx, cz) != null
                || PiedmontSprings.infoAt(cx, cz) != null) return null;
        if (Creeks.edgeDistance(cx, cz, 12, false) < 12.0 || Ponds.at(cx, cz) != null) return null;
        if (anyWithin(cx, cz, r * SINK_LOBE + 4.0)) return null;
        // Wave 3 Stage-4 契约：校验基准面统一使用已缓存 baseFinal（与 Ponds/Cirques/Springs 对齐，零 Stage-7 级联）
        double hCenter = MacroErosion.baseFinal(cx, cz);
        if (hCenter < 68.5 || SaltPlayas.infoAtForBed(cx, cz, hCenter, false) != null) return null;

        double ang = 2.0 * Math.PI * hash01(s, gx, gz, 24);
        double a1 = 0.04 + 0.05 * hash01(s, gx, gz, 25);
        double a2 = 0.02 + 0.04 * hash01(s, gx, gz, 26);
        double p1 = 2.0 * Math.PI * hash01(s, gx, gz, 27);
        double p2 = 2.0 * Math.PI * hash01(s, gx, gz, 28);

        double rimMin = Double.POSITIVE_INFINITY, rimMax = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < 8; k++) {
            double th = PolarBasinUtil.rimAngle(k, 8);
            double rr = r * PolarBasinUtil.harmonicShape(th, a1, p1, a2, p2);
            double rx = cx + rr * Math.cos(th + ang), rz = cz + rr * Math.sin(th + ang);
            double mx = cx + 0.55 * rr * Math.cos(th + ang), mz = cz + 0.55 * rr * Math.sin(th + ang);
            double[] rpn = Ponds.nearWithin(rx, rz, 1.05);
            if (Creeks.edgeDistance(rx, rz, 8, false) < 5.0
                    || MacroHydro.nearestRiverEdgeWithin(rx, rz, 12.0, true) < 8.0
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(rx, rz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(rx, rz))
                    || (rpn != null && rpn[0] < 1.05)
                    || Ponds.at(mx, mz) != null
                    || PiedmontSprings.infoAt(rx, rz) != null) {
                return null;
            }
            double rh = MacroErosion.baseFinal(rx, rz);
            if (rh < 68.5) return null;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
        }
        if (rimMax - rimMin > 12.0) return null;
        double rawDepth = 5.5 + 6.0 * hash01(s, gx, gz, 29);
        double depth = Math.min(rawDepth, Math.min(0.72 * r, rimMin - 65.0));
        if (depth < 3.0) return null;
        return new Sinkhole(cx, cz, r, depth, ang, a1, a2, p1, p2);
    }

    /** 查询 {@code (x, z)} 半径 {@code rr} 内是否存在已成型的喀斯特溶蚀湖（统一委托至 {@link Ponds#anyKarstWithin}）。 */
    static boolean anyWithin(double x, double z, double rr) {
        return Ponds.anyKarstWithin(x, z, rr);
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
}
