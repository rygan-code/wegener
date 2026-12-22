package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.SeedEpoch;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阿尔卑斯高山冰川冰斗（Cirque）、弧形终碛坝（Terminal Moraine）与封闭高山冰斗湖（Tarn）：
 * 直接由 {@link MountainFastScape#cirqueHeadsInTile(int, int)} 从 16m Stage-2 瓦片缓存提取
 * 真实高坡低汇水 LGM 冰斗源头拓扑，以统一 `Q_ice` / 质量平衡驱动尺度，并在 {@code baseFinal}
 * 与 {@link WaterMask} 起伏层之前求值，彻底废除 256m 随机哈希撒点与 Stage 7 未缓存级联。
 */
public final class GlacialCirques {
    private GlacialCirques() {}

    static final int GRID = MountainFastScape.TILE; // 512，与 MountainFastScape 瓦片一一对齐
    private static final double R_MIN = 28.0, R_MAX = 41.0;
    private static final double LOBE = 1.15;
    private static final double SEARCH_PAD = 47.0;  // R_MAX * LOBE * 1.32 - 16.0 = 46.24 < SEARCH_PAD < BLEND_MARGIN(48.0)
    private static final int RIM_N = 24;
    private static final int CACHE_MAX = 48_000;
    private static final Cirque[] EMPTY_TILE = new Cirque[0];

    private static final class State {
        final long seed;
        final long epoch;
        final int[] rank;
        final ConcurrentHashMap<Long, Cirque[]> tiles = new ConcurrentHashMap<>();

        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
            this.rank = rankPerm(seed);
        }
    }

    private static volatile State STATE = new State(0L, 0L);

    private static final class TileMemo {
        long epoch = Long.MIN_VALUE;
        int tx, tz;
        Cirque[] list = EMPTY_TILE;
    }
    private static final ThreadLocal<TileMemo> TILE_MEMO = ThreadLocal.withInitial(TileMemo::new);
    private static final ThreadLocal<double[]> WB_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    static final class Cirque {
        final double cx, cz, r, bowlFloor, moraineAmp, tarnLevel, downX, downZ;
        final boolean hasTarn;
        final double ang, a1, a2, p1, p2, reach;

        Cirque(double cx, double cz, double r, double bowlFloor, double moraineAmp,
               boolean hasTarn, double tarnLevel, double downX, double downZ,
               double ang, double a1, double a2, double p1, double p2) {
            this.cx = cx;
            this.cz = cz;
            this.r = r;
            this.bowlFloor = bowlFloor;
            this.moraineAmp = moraineAmp;
            this.hasTarn = hasTarn;
            this.tarnLevel = tarnLevel;
            this.downX = downX;
            this.downZ = downZ;
            this.ang = ang;
            this.a1 = a1;
            this.a2 = a2;
            this.p1 = p1;
            this.p2 = p2;
            this.reach = r * LOBE * 1.32;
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

        double moraineLiftAt(double x, double z, double rho) {
            if (rho < 0.74 || rho > 1.26) return 0.0;
            double dx = x - cx, dz = z - cz;
            double d = Math.hypot(dx, dz);
            if (d < 1e-9) return 0.0;
            double cosDown = (dx * downX + dz * downZ) / d;
            if (cosDown <= 0.15) return 0.0;
            double u = (rho - 1.0) / 0.26;
            double bell = Math.max(0.0, 1.0 - u * u);
            bell *= bell;
            return moraineAmp * bell * sstep(0.15, 0.65, cosDown);
        }
    }

    static void bindSeed(long s) {
        STATE = new State(s, SeedEpoch.nextErosion());
    }

    static void clearState() {
        STATE = new State(0L, SeedEpoch.nextErosion());
    }

    private static int rank(State st, int tx, int tz) {
        return st.rank[(tx & 1) | ((tz & 1) << 1)];
    }

    private static int[] rankPerm(long s) {
        int[] r = {0, 1, 2, 3};
        long h = s ^ 0xC1903L;
        for (int i = 3; i > 0; i--) {
            h += 0x9E3779B97F4A7C15L;
            long z = h;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z ^= z >>> 31;
            int j = (int) Long.remainderUnsigned(z, i + 1);
            int tmp = r[i]; r[i] = r[j]; r[j] = tmp;
        }
        return r;
    }

    /** 在连续高程 {@code h} 上刻凹高山冰斗碗并堆叠下坡弧形终碛坝（运行于 withRelief 之前）。 */
    static double carve(double x, double z, double h) {
        if (h < 124.0) return h;
        Cirque c = at(x, z);
        if (c == null) return h;
        double rho = c.rho(x, z);
        if (rho >= 1.26) return h;
        double hFade = sstep(124.0, 134.0, h) * Drainage.hydroAvoidFade(x, z, true, 2.0, 12.0);
        if (hFade <= 0.0) return h;
        double moraine = c.moraineLiftAt(x, z, rho);
        if (rho >= 1.05) {
            return h + moraine * hFade;
        }
        double wBowl = sstep(1.05, 0.35, rho);
        double floorTarget = Math.max(h - 18.0, Math.min(h, c.bowlFloor));
        return h + ((floorTarget - h) * wBowl + moraine * (1.0 - wBowl * 0.5)) * hFade;
    }

    /** 封闭高山冰斗湖水位；非冰斗湖柱或床高未低于水面返回 {@code NaN}。 */
    static double water(double x, double z, double ground) {
        if (ground < 120.0) return Double.NaN;
        Cirque c = at(x, z);
        if (c == null || !c.hasTarn || c.rho(x, z) >= 0.92) return Double.NaN;
        double lv = MacroErosion.softTopCap(c.tarnLevel);
        if (ground >= lv) return Double.NaN;
        return lv;
    }

    /** 起伏层掩膜：保护冰斗碗底与终碛岸晕不被 withRelief 破坏，并在湖缘钳制负起伏防漏水。 */
    static double applyReliefMask(double x, double z, double h, double r) {
        if (r == 0.0 || h < 120.0) return r;
        Cirque c = atBox(x, z, 1.32);
        if (c == null) return r;
        double rho = c.rho(x, z);
        if (rho >= 1.32) return r;
        double out = r * sstep(0.95, 1.32, rho);
        if (out < 0.0 && c.hasTarn && rho >= 0.88 && rho <= 1.30) {
            double lim = Math.min(0.0, c.tarnLevel + 0.5 - h);
            if (out < lim) out = lim;
        }
        return out;
    }

    /**
     * 查询 {@code (x, z)} 冰斗状态：{rho, moraineWeight, bowlWeight, hasTarn(0/1), downX, downZ}，无返回 {@code null}。
     */
    public static double[] infoAt(double x, double z) {
        Cirque c = at(x, z);
        if (c == null) return null;
        double rho = c.rho(x, z);
        if (rho >= 1.26) return null;
        double mLift = c.moraineLiftAt(x, z, rho);
        double moraineW = c.moraineAmp > 1e-6 ? Math.min(1.0, mLift / c.moraineAmp) : 0.0;
        double bowlW = sstep(1.05, 0.35, rho);
        return new double[] {rho, moraineW, bowlW, c.hasTarn ? 1.0 : 0.0, c.downX, c.downZ};
    }

    private static Cirque at(double x, double z) {
        return atBox(x, z, 1.26);
    }

    private static Cirque[] getOrEvalTileCached(State st, int tx, int tz) {
        TileMemo tm = TILE_MEMO.get();
        if (tm.epoch == st.epoch && tm.tx == tx && tm.tz == tz) return tm.list;
        Cirque[] list = getOrEvalTile(st, tx, tz);
        tm.epoch = st.epoch;
        tm.tx = tx;
        tm.tz = tz;
        tm.list = list;
        return list;
    }

    private static Cirque atBox(double x, double z, double rhoPad) {
        State st = STATE;
        int tx = Math.floorDiv((int) Math.floor(x), GRID);
        int tz = Math.floorDiv((int) Math.floor(z), GRID);
        Cirque best = null;
        double bestRho = Double.POSITIVE_INFINITY;
        Cirque[] center = getOrEvalTileCached(st, tx, tz);
        for (Cirque c : center) {
            double reach = c.r * LOBE * rhoPad;
            if (Math.abs(x - c.cx) > reach || Math.abs(z - c.cz) > reach) continue;
            double rho = c.rho(x, z);
            if (rho < rhoPad && rho < bestRho) {
                bestRho = rho;
                best = c;
            }
        }
        double lx = x - tx * (double) GRID;
        double lz = z - tz * (double) GRID;
        int dxMin = lx < SEARCH_PAD ? -1 : 0;
        int dxMax = lx > GRID - SEARCH_PAD ? 1 : 0;
        int dzMin = lz < SEARCH_PAD ? -1 : 0;
        int dzMax = lz > GRID - SEARCH_PAD ? 1 : 0;
        for (int dz = dzMin; dz <= dzMax; dz++) {
            for (int dx = dxMin; dx <= dxMax; dx++) {
                if (dx == 0 && dz == 0) continue;
                for (Cirque c : getOrEvalTile(st, tx + dx, tz + dz)) {
                    double reach = c.r * LOBE * rhoPad;
                    if (Math.abs(x - c.cx) > reach || Math.abs(z - c.cz) > reach) continue;
                    double rho = c.rho(x, z);
                    if (rho < rhoPad && rho < bestRho) {
                        bestRho = rho;
                        best = c;
                    }
                }
            }
        }
        return best;
    }

    private static Cirque[] getOrEvalTile(State st, int tx, int tz) {
        long key = HashKeys.of(tx, tz);
        Cirque[] cached = st.tiles.get(key);
        if (cached != null) return cached;
        double[][] heads = MountainFastScape.cirqueHeadsInTile(tx, tz);
        Cirque[] built;
        if (heads.length == 0) {
            built = EMPTY_TILE;
        } else {
            Cirque[] buf = new Cirque[heads.length];
            int cnt = 0;
            int rk = rank(st, tx, tz);
            for (int hi = 0; hi < heads.length; hi++) {
                Cirque c = validateHead(st.seed, tx, tz, hi, heads[hi]);
                if (c == null) continue;
                if (overlapsHigherRankNeighbor(st, tx, tz, rk, c)) continue;
                buf[cnt++] = c;
            }
            built = cnt == 0 ? EMPTY_TILE : java.util.Arrays.copyOf(buf, cnt);
        }
        if (st.tiles.size() > CACHE_MAX) st.tiles.clear();
        Cirque[] prev = st.tiles.putIfAbsent(key, built);
        return prev != null ? prev : built;
    }

    private static boolean overlapsHigherRankNeighbor(State st, int tx, int tz, int rk, Cirque c) {
        double lx = c.cx - tx * (double) GRID;
        double lz = c.cz - tz * (double) GRID;
        int dxMin = lx < 96.0 ? -1 : 0;
        int dxMax = lx > GRID - 96.0 ? 1 : 0;
        int dzMin = lz < 96.0 ? -1 : 0;
        int dzMax = lz > GRID - 96.0 ? 1 : 0;
        for (int dz = dzMin; dz <= dzMax; dz++) {
            for (int dx = dxMin; dx <= dxMax; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = tx + dx, nz = tz + dz;
                if (rank(st, nx, nz) <= rk) continue;
                for (Cirque nb : getOrEvalTile(st, nx, nz)) {
                    double minDist = (c.r + nb.r) * LOBE * 1.26 + 16.0;
                    double ddx = c.cx - nb.cx, ddz = c.cz - nb.cz;
                    if (ddx * ddx + ddz * ddz < minDist * minDist) return true;
                }
            }
        }
        return false;
    }

    private static Cirque validateHead(long s, int tx, int tz, int hi, double[] head) {
        double cx = head[0], cz = head[1];
        double downX = head[2], downZ = head[3];
        double lgmBal = head[4], qIce = head[5], aspectW = head[6];

        double hMacro = MacroTerrain.height(cx, cz);
        if (hMacro < 135.0 || lgmBal < 180.0 || MacroClimate.precipitation(cx, cz) < 0.22) return null;
        double iceW = sstep(160.0, 680.0, lgmBal) * 0.60 + sstep(0.15, 4.5, qIce) * 0.40;
        double r = R_MIN + (R_MAX - R_MIN) * (0.20 + 0.80 * iceW);

        for (double[] vo : MacroTerrain.volcanoCandidates(cx, cz)) {
            double dv = Math.hypot(cx - vo[0], cz - vo[1]);
            if (vo.length > 7 && vo[7] == 2) {
                if (dv < 1.15 * vo[2] + r) return null;
            } else if (MacroTerrain.volcanoKind((int) vo[4]) != MacroTerrain.VOLC_OLD) {
                if (dv < 0.35 * vo[2] + r + 40.0) return null;
            }
        }
        double fjW = MacroHydro.fjordWeight(cx, cz);
        boolean atUValley = fjW >= 0.35;
        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))
                || !Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))) return null;
        if (!atUValley) {
            if (MacroHydro.valleyNorm(cx, cz) < 2.2
                    || MacroHydro.nearestRiverEdgeWithin(cx, cz, r + 12.0, true) < r + 8.0) return null;
        } else {
            if (MacroHydro.valleyNorm(cx, cz) < 0.65
                    || MacroHydro.nearestRiverEdgeWithin(cx, cz, r + 12.0, true) < r + 8.0) return null;
        }
        if (Creeks.edgeDistance(cx, cz, 14, false) < 14.0
                || Ponds.at(cx, cz) != null
                || Oxbows.coastalFade(cx, cz) < 0.99) return null;

        double hCenter = MacroErosion.baseFinal(cx, cz);
        if (hCenter < 145.0) return null;
        if (SaltPlayas.infoAtForBed(cx, cz, hCenter, false) != null) return null;

        double ang = Math.atan2(downZ, downX) + (hash01(s, tx, tz, hi * 16 + 4) - 0.5) * 0.35;
        double a1 = 0.04 + 0.05 * hash01(s, tx, tz, hi * 16 + 5);
        double a2 = 0.02 + 0.04 * hash01(s, tx, tz, hi * 16 + 6);
        double p1 = 2.0 * Math.PI * hash01(s, tx, tz, hi * 16 + 7);
        double p2 = 2.0 * Math.PI * hash01(s, tx, tz, hi * 16 + 8);

        double rimMin = Double.POSITIVE_INFINITY, rimMax = Double.NEGATIVE_INFINITY;
        double downLipH = Double.POSITIVE_INFINITY;
        double[] rimH = new double[RIM_N];
        double[] rimX = new double[RIM_N];
        double[] rimZ = new double[RIM_N];
        for (int k = 0; k < RIM_N; k++) {
            double th = (2.0 * Math.PI * k) / RIM_N;
            double rr = r * (1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2));
            double cAng = th + ang;
            double ux = Math.cos(cAng), uz = Math.sin(cAng);
            double rx = cx + rr * ux, rz = cz + rr * uz;
            if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx, rz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(rx, rz))
                    || MacroHydro.nearestRiverEdgeWithin(rx, rz, 12.0, true) < 8.0
                    || Creeks.edgeDistance(rx, rz, 12, false) < 5.0
                    || Oxbows.coastalFade(rx, rz) < 0.99) {
                return null;
            }
            double[] rpn = Ponds.nearWithin(rx, rz, 1.05);
            if ((rpn != null && rpn[0] < 1.05)
                    || ((k & 1) == 0 && Ponds.at(cx + 0.55 * rr * ux, cz + 0.55 * rr * uz) != null)) {
                return null;
            }
            if (!atUValley) {
                if (MacroHydro.valleyNorm(rx, rz) < 1.8) return null;
            } else {
                if (MacroHydro.valleyNorm(rx, rz) < 0.45) return null;
            }
            double rh = MacroErosion.baseFinal(rx, rz);
            if (rh < 130.0) return null;
            rimH[k] = rh;
            rimX[k] = rx;
            rimZ[k] = rz;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
            double cosDown = ux * downX + uz * downZ;
            if (cosDown > 0.50 && rh < downLipH) {
                downLipH = rh;
            }
        }
        if (rimMax - rimMin > (atUValley ? 38.0 : 32.0)) return null;
        if (Double.isInfinite(downLipH)) downLipH = rimMin;

        double bowlDepth = (10.0 + 5.5 * (0.25 + 0.75 * iceW)) * (0.80 + 0.28 * aspectW);
        double bowlFloor = downLipH - bowlDepth;
        if (bowlFloor < 126.0) return null;
        double moraineAmp = 2.6 + 3.0 * iceW;

        Cirque base = new Cirque(cx, cz, r, bowlFloor, moraineAmp, false, Double.NaN, downX, downZ, ang, a1, a2, p1, p2);
        // 叠加终碛坝后 24 点封闭圈闭重校，确定无悬空水的封闭冰斗湖上限水位
        double closedRimMin = Double.POSITIVE_INFINITY;
        for (int k = 0; k < RIM_N; k++) {
            double postRh = rimH[k] + base.moraineLiftAt(rimX[k], rimZ[k], 1.0);
            if (postRh < closedRimMin) closedRimMin = postRh;

            double th = (2.0 * Math.PI * k) / RIM_N;
            double rr = 0.90 * r * base.shape(th);
            double mx = cx + rr * Math.cos(th + ang), mz = cz + rr * Math.sin(th + ang);
            double pre = MacroErosion.baseFinal(mx, mz);
            double wBowl = sstep(1.05, 0.35, 0.90);
            double carvedM = pre + (Math.max(pre - 18.0, Math.min(pre, bowlFloor)) - pre) * wBowl
                + base.moraineLiftAt(mx, mz, 0.90) * (1.0 - wBowl * 0.5);
            if (carvedM < closedRimMin) closedRimMin = carvedM;
        }

        double tarnLevel = Math.floor(Math.min(downLipH - 1.5, closedRimMin - 1.8)) + 0.5;
        double[] wb = WB_SCRATCH.get();
        MacroClimate.waterBalanceMmInto(cx, cz, Math.max(64.0, tarnLevel), wb);
        double tarnSupplyMm = wb[0] + wb[2];
        double tarnDemandMm = MacroClimate.PAN_EVAP_K * wb[1] + 100.0;
        boolean hasTarn = tarnLevel >= bowlFloor + 2.5
            && tarnSupplyMm >= tarnDemandMm
            && moraineAmp >= 3.6;
        if (!hasTarn) tarnLevel = Double.NaN;
        return new Cirque(cx, cz, r, bowlFloor, moraineAmp, hasTarn, tarnLevel, downX, downZ, ang, a1, a2, p1, p2);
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
