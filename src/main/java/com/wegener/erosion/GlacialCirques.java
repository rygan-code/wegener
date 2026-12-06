package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 重度阿尔卑斯高山冰川冰斗（Cirque）、弧形终碛坝（Terminal Moraine）与封闭高山冰斗湖（Tarn）：
 * 在雪线以上湿冷高山（{@code h >= 165, T < -6.5 °C, P >= 0.30}）以 {@code 256×256} 自包含单元刻出 10–15.5 格深冰斗碗，
 * 于下坡倾泻口沿隆起 3.5–5.8 格终碛坝，并经 24 点封闭圈闭校验灌入严防悬空水的封闭高山冰斗湖。
 */
public final class GlacialCirques {
    private GlacialCirques() {}

    static final int GRID = 256;
    private static final double PAD = 60.0;
    private static final double R_MIN = 28.0, R_MAX = 40.0;
    private static final double LOBE = 1.15;   // R_MAX * LOBE * 1.26 = 57.96 < PAD(60)，绝不跨格
    private static final double P_KEEP = 0.92;
    private static final int RIM_N = 24;
    private static final int CACHE_MAX = 48_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> cirques = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

    static final class Cirque {
        final double cx, cz, r, bowlFloor, moraineAmp, tarnLevel, downX, downZ;
        final boolean hasTarn;
        final double ang, a1, a2, p1, p2;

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
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** 在连续未刻溶潭地形 {@code h} 上刻凹高山冰斗碗并堆叠下坡弧形终碛坝。 */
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
        double reach = r * LOBE * 1.26;
        if (Math.abs(x - cx) > reach || Math.abs(z - cz) > reach) return null;
        return getOrEval(st, gx, gz, cx, cz, r);
    }

    private static Cirque getOrEval(State st, int gx, int gz, double cx, double cz, double r) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.cirques.get(key);
        if (cached == null) {
            Cirque c = validate(st.seed, gx, gz, cx, cz, r);
            cached = c == null ? REJECT : c;
            if (st.cirques.size() > CACHE_MAX) st.cirques.clear();
            Object prev = st.cirques.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Cirque) cached;
    }

    private static Cirque validate(long s, int gx, int gz, double cx, double cz, double r) {
        if (MacroTerrain.height(cx, cz) < 145.0) return null;
        double prec = MacroClimate.precipitation(cx, cz);
        double lgmDrop = 4.5 * sstep(35.0, 55.0, MacroClimate.geoLatitudeDeg(cz)) * sstep(0.28, 0.55, prec);
        if (MacroClimate.temperature(cx, cz) - lgmDrop >= -6.0 || prec < 0.30) return null;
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

        double hCenter = MacroErosion.postCoastHeight(cx, cz);
        if (hCenter < 145.0) return null;
        if (SaltPlayas.infoAtForBed(cx, cz, hCenter, false) != null) return null;

        // 局部下坡方向（冰川倾泻口朝向）
        double hxP = MacroErosion.postCoastHeight(cx + 22.0, cz);
        double hxM = MacroErosion.postCoastHeight(cx - 22.0, cz);
        double hzP = MacroErosion.postCoastHeight(cx, cz + 22.0);
        double hzM = MacroErosion.postCoastHeight(cx, cz - 22.0);
        double gxSlope = hxM - hxP;   // 下坡指向
        double gzSlope = hzM - hzP;
        double gLen = Math.hypot(gxSlope, gzSlope);
        if (gLen < 1.8) return null;
        double downX = gxSlope / gLen;
        double downZ = gzSlope / gLen;

        // 朝极阴坡（少日照融雪）+ 背风积雪（下风坡雪窝）物理定向：决定冰斗选址与深度
        double poleSign = MacroClimate.poleSignZ(cz);
        double shade = downZ * poleSign;
        double[] windUp = MacroClimate.windUpwindPublic(cz);
        double lee = -(downX * windUp[0] + downZ * windUp[1]);
        double aspectW = 0.55 * sstep(-0.35, 0.65, shade) + 0.45 * sstep(-0.35, 0.65, lee);
        if (aspectW < 0.18 || hash01(s, gx, gz, 12) >= 0.48 + 0.52 * aspectW) return null;

        double ang = 2.0 * Math.PI * hash01(s, gx, gz, 4);
        double a1 = 0.04 + 0.05 * hash01(s, gx, gz, 5);
        double a2 = 0.02 + 0.04 * hash01(s, gx, gz, 6);
        double p1 = 2.0 * Math.PI * hash01(s, gx, gz, 7);
        double p2 = 2.0 * Math.PI * hash01(s, gx, gz, 8);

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
                    || Creeks.edgeDistance(rx, rz, 12, false) < 5.0) {
                return null;
            }
            double[] rpn = Ponds.near(rx, rz);
            if ((rpn != null && rpn[0] < 1.05)
                    || ((k & 1) == 0 && Ponds.at(cx + 0.55 * rr * ux, cz + 0.55 * rr * uz) != null)) {
                return null;
            }
            if (!atUValley) {
                if (MacroHydro.valleyNorm(rx, rz) < 1.8) return null;
            } else {
                if (MacroHydro.valleyNorm(rx, rz) < 0.45) return null;
            }
            double rh = MacroErosion.postCoastHeight(rx, rz);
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
        if (rimMax - rimMin > (atUValley ? 30.0 : 22.0)) return null;
        if (Double.isInfinite(downLipH)) downLipH = rimMin;

        double bowlDepth = (10.0 + 5.5 * hash01(s, gx, gz, 9)) * (0.80 + 0.28 * aspectW);
        double bowlFloor = downLipH - bowlDepth;
        if (bowlFloor < 126.0) return null;
        double moraineAmp = 3.5 + 2.3 * hash01(s, gx, gz, 10);

        Cirque base = new Cirque(cx, cz, r, bowlFloor, moraineAmp, false, Double.NaN, downX, downZ, ang, a1, a2, p1, p2);
        // 叠加终碛坝后 24 点封闭圈闭重校，确定无悬空水的封闭冰斗湖上限水位
        double closedRimMin = Double.POSITIVE_INFINITY;
        for (int k = 0; k < RIM_N; k++) {
            double postRh = rimH[k] + base.moraineLiftAt(rimX[k], rimZ[k], 1.0);
            if (postRh < closedRimMin) closedRimMin = postRh;

            double th = (2.0 * Math.PI * k) / RIM_N;
            double rr = 0.90 * r * base.shape(th);
            double mx = cx + rr * Math.cos(th + ang), mz = cz + rr * Math.sin(th + ang);
            double pre = MacroErosion.postCoastHeight(mx, mz);
            double wBowl = sstep(1.05, 0.35, 0.90);
            double carvedM = pre + (Math.max(pre - 18.0, Math.min(pre, bowlFloor)) - pre) * wBowl
                + base.moraineLiftAt(mx, mz, 0.90) * (1.0 - wBowl * 0.5);
            if (carvedM < closedRimMin) closedRimMin = carvedM;
        }

        double tarnLevel = Math.floor(Math.min(downLipH - 1.5, closedRimMin - 1.8)) + 0.5;
        boolean hasTarn = hash01(s, gx, gz, 11) < 0.75 && tarnLevel >= bowlFloor + 2.5;
        if (!hasTarn) tarnLevel = Double.NaN;
        return new Cirque(cx, cz, r, bowlFloor, moraineAmp, hasTarn, tarnLevel, downX, downZ, ang, a1, a2, p1, p2);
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
