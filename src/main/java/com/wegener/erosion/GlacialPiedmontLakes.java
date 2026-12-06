package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.5.0 冰川山麓湖（Piedmont / Finger Trough Lakes）与弧形终碛堤坝（Terminal Moraine）：
 * 在高纬与山麓温冷带（{@code hMacro ∈ [68, 146], T_lgm < 1.5 °C, P >= 0.24}）以 {@code 512×512} 自包含单元
 * 顺古冰流下坡轴向刻出 12–22 格深指状 U 型槽盆，并在下游冰舌端隆起 3.2–6.0 格弧形终碛堤坝；
 * 经 32 点终碛加坝闭合圈闭校验与下游单调递降检验灌入顺冰槽湖泊，严禁拦截主干河网。
 */
public final class GlacialPiedmontLakes {
    private GlacialPiedmontLakes() {}

    static final int GRID = 512;
    private static final double PAD = 128.0;
    private static final double LEN_MIN = 52.0, LEN_MAX = 88.0;
    private static final double WID_MIN = 20.0, WID_MAX = 34.0;
    private static final double LOBE = 1.08;   // LEN_MAX * LOBE * 1.26 = 119.75 < PAD(128)，严格单格自包含
    private static final double P_KEEP = 0.65;
    private static final int RIM_N = 32;
    private static final int CACHE_MAX = 48_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> lakes = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

    static final class Piedmont {
        final double cx, cz, halfLen, halfWid, troughFloor, moraineAmp, lakeLevel, troughDepth;
        final double axisX, axisZ, downX, downZ;
        final double a1, a2, p1, p2;

        Piedmont(double cx, double cz, double halfLen, double halfWid, double troughFloor,
                 double moraineAmp, double lakeLevel, double troughDepth,
                 double axisX, double axisZ, double downX, double downZ,
                 double a1, double a2, double p1, double p2) {
            this.cx = cx;
            this.cz = cz;
            this.halfLen = halfLen;
            this.halfWid = halfWid;
            this.troughFloor = troughFloor;
            this.moraineAmp = moraineAmp;
            this.lakeLevel = lakeLevel;
            this.troughDepth = troughDepth;
            this.axisX = axisX;
            this.axisZ = axisZ;
            this.downX = downX;
            this.downZ = downZ;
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
            double uAxis = dx * axisX + dz * axisZ;
            double uCross = -dx * axisZ + dz * axisX;
            double u = uAxis / halfLen, v = uCross / halfWid;
            double dEll = Math.hypot(u, v);
            if (dEll < 1e-9) return 0.0;
            double th = Math.atan2(v, u);
            return dEll / shape(th);
        }

        double[] pointAt(double rhoTarget, double th) {
            double rr = rhoTarget * shape(th);
            double uAxis = rr * Math.cos(th) * halfLen;
            double uCross = rr * Math.sin(th) * halfWid;
            return new double[] {
                cx + uAxis * axisX - uCross * axisZ,
                cz + uAxis * axisZ + uCross * axisX
            };
        }

        double moraineLiftAt(double x, double z, double rho) {
            if (rho < 0.78 || rho > 1.26) return 0.0;
            double dx = x - cx, dz = z - cz;
            double d = Math.hypot(dx, dz);
            if (d < 1e-9) return 0.0;
            double cosDown = (dx * downX + dz * downZ) / d;
            if (cosDown <= 0.32) return 0.0;
            double u = (rho - 1.02) / 0.24;
            double bell = Math.max(0.0, 1.0 - u * u);
            bell *= bell;
            return moraineAmp * bell * sstep(0.32, 0.78, cosDown);
        }
    }

    static void bindSeed(long s) {
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** 在连续高程 {@code h} 上刻出山麓冰蚀指状槽并隆起下游弧形终碛堤坝。 */
    static double carve(double x, double z, double h) {
        if (h < 64.0 || h > 162.0) return h;
        Piedmont c = at(x, z);
        if (c == null) return h;
        double rho = c.rho(x, z);
        if (rho >= 1.26) return h;
        double hFade = sstep(64.0, 72.0, h) * (1.0 - sstep(148.0, 162.0, h))
            * Drainage.hydroAvoidFade(x, z, true, 2.0, 14.0);
        if (hFade <= 0.0) return h;
        double moraine = c.moraineLiftAt(x, z, rho);
        if (rho >= 1.04) {
            return h + moraine * hFade;
        }
        double wTrough = sstep(1.04, 0.28, rho);
        double floorTarget = Math.max(h - 24.0, Math.min(h, c.troughFloor));
        return h + ((floorTarget - h) * wTrough + moraine * (1.0 - wTrough * 0.5)) * hFade;
    }

    /** 山麓冰川湖水面；非湖柱或床高未低于水面返回 {@code NaN}。 */
    static double water(double x, double z, double ground) {
        if (ground < 42.0 || ground > 160.0) return Double.NaN;
        Piedmont c = at(x, z);
        if (c == null || c.rho(x, z) >= 0.94) return Double.NaN;
        double lv = MacroErosion.softTopCap(c.lakeLevel);
        if (ground >= lv || Drainage.hydroAvoidFade(x, z, true, 2.0, 14.0) <= 0.5) return Double.NaN;
        return lv;
    }

    /**
     * 查询 {@code (x, z)} 冰川山麓湖状态：{rho, moraineWeight, troughWeight, lakeLevel, troughDepth, moraineAmp}，无返回 {@code null}。
     */
    public static double[] infoAt(double x, double z) {
        Piedmont c = at(x, z);
        if (c == null) return null;
        double rho = c.rho(x, z);
        if (rho >= 1.26) return null;
        double mLift = c.moraineLiftAt(x, z, rho);
        double moraineW = c.moraineAmp > 1e-6 ? Math.min(1.0, mLift / c.moraineAmp) : 0.0;
        double troughW = sstep(1.04, 0.28, rho);
        return new double[] {rho, moraineW, troughW, c.lakeLevel, c.troughDepth, c.moraineAmp};
    }

    private static Piedmont at(double x, double z) {
        State st = STATE;
        long s = st.seed;
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        long m = cellMix(s, gx, gz);
        if ((m & 0xFFFFL) * (1.0 / 65536.0) >= P_KEEP) return null;
        double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
        double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
        double uL = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
        double cx = gx * (double) GRID + PAD + (GRID - 2.0 * PAD) * uX;
        double cz = gz * (double) GRID + PAD + (GRID - 2.0 * PAD) * uZ;
        double halfLen = LEN_MIN + (LEN_MAX - LEN_MIN) * uL;
        double reach = halfLen * LOBE * 1.26;
        if (Math.abs(x - cx) > reach || Math.abs(z - cz) > reach) return null;
        double halfWid = WID_MIN + (WID_MAX - WID_MIN) * hash01(s, gx, gz, 1);
        return getOrEval(st, gx, gz, cx, cz, halfLen, halfWid);
    }

    private static Piedmont getOrEval(State st, int gx, int gz, double cx, double cz, double halfLen, double halfWid) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.lakes.get(key);
        if (cached == null) {
            Piedmont p = validate(st.seed, gx, gz, cx, cz, halfLen, halfWid);
            cached = p == null ? REJECT : p;
            if (st.lakes.size() > CACHE_MAX) st.lakes.clear();
            Object prev = st.lakes.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Piedmont) cached;
    }

    private static Piedmont validate(long s, int gx, int gz, double cx, double cz, double halfLen, double halfWid) {
        double hMacro = MacroTerrain.height(cx, cz);
        if (hMacro < 68.0 || hMacro > 146.0) return null;
        double prec = MacroClimate.precipitation(cx, cz);
        if (prec < 0.24) return null;
        double lat = MacroClimate.geoLatitudeDeg(cz);
        double lgmDrop = 5.5 * sstep(34.0, 54.0, lat) * sstep(0.24, 0.50, prec);
        if (MacroClimate.temperature(cx, cz) - lgmDrop >= 1.5) return null;
        double[] tg = MacroTerrain.geology(cx, cz);
        if (tg[0] < 0.20 && lat < 46.0) return null;
        if (MacroTerrain.inActiveVolcanoCore(cx, cz, 90.0)) return null;

        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))
                || !Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))
                || MacroHydro.nearestRiverEdgeWithin(cx, cz, halfWid + 14.0, true) < halfWid + 10.0
                || Creeks.edgeDistance(cx, cz, 16, false) < 16.0
                || Ponds.at(cx, cz) != null
                || Oxbows.coastalFade(cx, cz) < 0.99
                || GlacialCirques.infoAt(cx, cz) != null) {
            return null;
        }

        double hCenter = MacroErosion.postCoastHeight(cx, cz);
        if (hCenter < 68.0 || hCenter > 150.0) return null;
        if (SaltPlayas.infoAtForBed(cx, cz, hCenter, false) != null) return null;

        double hxP = MacroErosion.postCoastHeight(cx + 36.0, cz);
        double hxM = MacroErosion.postCoastHeight(cx - 36.0, cz);
        double hzP = MacroErosion.postCoastHeight(cx, cz + 36.0);
        double hzM = MacroErosion.postCoastHeight(cx, cz - 36.0);
        double gxSlope = hxM - hxP;
        double gzSlope = hzM - hzP;
        double gLen = Math.hypot(gxSlope, gzSlope);
        if (gLen < 1.2 || gLen > 28.0) return null;
        double downX = gxSlope / gLen;
        double downZ = gzSlope / gLen;

        double axisJit = (hash01(s, gx, gz, 4) - 0.5) * 0.52;   // 顺冰流主轴允许 ±15° 自然偏转
        double ca = Math.cos(axisJit), sa = Math.sin(axisJit);
        double axisX = downX * ca - downZ * sa;
        double axisZ = downX * sa + downZ * ca;
        double a1 = 0.02 + 0.03 * hash01(s, gx, gz, 5);
        double a2 = 0.01 + 0.02 * hash01(s, gx, gz, 6);
        double p1 = 2.0 * Math.PI * hash01(s, gx, gz, 7);
        double p2 = 2.0 * Math.PI * hash01(s, gx, gz, 8);

        double troughDepth = 12.0 + 10.0 * hash01(s, gx, gz, 9);
        double moraineAmp = 3.2 + 2.8 * hash01(s, gx, gz, 10);
        Piedmont probe = new Piedmont(cx, cz, halfLen, halfWid, 64.0, moraineAmp, Double.NaN, troughDepth,
            axisX, axisZ, downX, downZ, a1, a2, p1, p2);

        double rimMin = Double.POSITIVE_INFINITY, rimMax = Double.NEGATIVE_INFINITY;
        double downLipH = Double.POSITIVE_INFINITY;
        double[] rimH = new double[RIM_N];
        double[] rimX = new double[RIM_N];
        double[] rimZ = new double[RIM_N];
        for (int k = 0; k < RIM_N; k++) {
            double th = (2.0 * Math.PI * k) / RIM_N;
            double[] pt = probe.pointAt(1.02, th);
            double rx = pt[0], rz = pt[1];
            if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx, rz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(rx, rz))
                    || MacroHydro.nearestRiverEdgeWithin(rx, rz, 14.0, true) < 10.0
                    || Creeks.edgeDistance(rx, rz, 10, false) < 8.0
                    || Oxbows.coastalFade(rx, rz) < 0.99
                    || GlacialCirques.infoAt(rx, rz) != null) {
                return null;
            }
            double[] rpn = Ponds.near(rx, rz);
            if (rpn != null && rpn[0] < 1.05) return null;
            if ((k & 3) == 0) {
                double[] midPt = probe.pointAt(0.55, th);
                if (Ponds.at(midPt[0], midPt[1]) != null) return null;
            }
            double rh = MacroErosion.postCoastHeight(rx, rz);
            if (rh < 66.0) return null;
            rimH[k] = rh;
            rimX[k] = rx;
            rimZ[k] = rz;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
            double dx = rx - cx, dz = rz - cz;
            double d = Math.hypot(dx, dz);
            if (d > 1e-6 && (dx * downX + dz * downZ) / d > 0.45 && rh < downLipH) {
                downLipH = rh;
            }
        }
        if (rimMax - rimMin > 24.0) return null;
        if (Double.isInfinite(downLipH)) downLipH = rimMin;

        double troughFloor = Math.max(Ponds.SEA - 18.0, downLipH - troughDepth);
        Piedmont base = new Piedmont(cx, cz, halfLen, halfWid, troughFloor, moraineAmp, Double.NaN, troughDepth,
            axisX, axisZ, downX, downZ, a1, a2, p1, p2);

        // 32 点叠加终碛坝后闭合圈闭重校
        double closedRimMin = Double.POSITIVE_INFINITY;
        double wInner = sstep(1.04, 0.28, 0.90);
        for (int k = 0; k < RIM_N; k++) {
            double postRh = rimH[k] + base.moraineLiftAt(rimX[k], rimZ[k], 1.02);
            if (postRh < closedRimMin) closedRimMin = postRh;

            double th = (2.0 * Math.PI * k) / RIM_N;
            double[] mp = base.pointAt(0.90, th);
            double pre = MacroErosion.postCoastHeight(mp[0], mp[1]);
            double floorTarget = Math.max(pre - 24.0, Math.min(pre, troughFloor));
            double carvedM = pre + (floorTarget - pre) * wInner
                + base.moraineLiftAt(mp[0], mp[1], 0.90) * (1.0 - wInner * 0.5);
            if (carvedM < closedRimMin) closedRimMin = carvedM;
        }

        double lakeLevel = Math.floor(Math.min(downLipH - 1.2, closedRimMin - 1.6)) + 0.5;
        if (lakeLevel < 64.5 || lakeLevel < troughFloor + 5.5) return null;

        // 下游溢出廊道单调校验：终碛堤外侧地形必须低于湖面 + 1.5，防止向山崖内逆向蓄水
        for (int mStep = 0; mStep < 3; mStep++) {
            double distOut = halfLen * (1.35 + 0.25 * mStep);
            double ox = cx + distOut * downX, oz = cz + distOut * downZ;
            if (MacroErosion.postCoastHeight(ox, oz) > lakeLevel + 1.5) return null;
        }

        return new Piedmont(cx, cz, halfLen, halfWid, troughFloor, moraineAmp, lakeLevel, troughDepth,
            axisX, axisZ, downX, downZ, a1, a2, p1, p2);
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
