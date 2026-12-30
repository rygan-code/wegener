package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.6.0 冰川山麓湖（Piedmont / Finger Trough Lakes）与弧形终碛堤坝（Terminal Moraine）：
 * <ol>
 *   <li>严格要求沿冰流反方向（上游 280–1150 格）存在真实高山冰川累积区（高 {@code mtn}、高 {@code hMacro} 且 LGM 雪线寒冷湿润），
 *       废除 {@code lat < 46} 平原豁免，根除无山平原假山麓湖；</li>
 *   <li>全部地形校验迁移至刻溪前 {@code baseFinal} 与 {@link Ponds#acceptedNear}，彻底解除与 {@code Creeks} 的循环依赖；</li>
 *   <li>于终碛堤下游低鞍开出溢流决口（Spillway Breach）并对接 {@link Creeks} 冰川融水出流溪，同时保证起伏层护堤零渗漏。</li>
 * </ol>
 */
public final class GlacialPiedmontLakes {
    private GlacialPiedmontLakes() {}

    static final int GRID = 512;
    private static final double PAD = 128.0;
    private static final double LEN_MIN = 50.0, LEN_MAX = 82.0;
    private static final double WID_MIN = 18.0, WID_MAX = 32.0;
    private static final double LOBE = 1.08;
    private static final double SHIFT_MAX = 14.0; // 跨谷沉底最大位移，(LEN_MAX*LOBE*1.26)=111.6 + 14 < PAD(128)
    private static final int SLOTS = 4; // 4 象限确定性山麓槽位（单元内自包含、每 512 格至多成一湖）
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
        final double axisX, axisZ, downX, downZ, breachX, breachZ;
        final double outInX, outInZ, outOutX, outOutZ;
        final double a1, a2, p1, p2;

        Piedmont(double cx, double cz, double halfLen, double halfWid, double troughFloor,
                 double moraineAmp, double lakeLevel, double troughDepth,
                 double axisX, double axisZ, double downX, double downZ,
                 double breachX, double breachZ,
                 double outInX, double outInZ, double outOutX, double outOutZ,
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
            this.breachX = breachX;
            this.breachZ = breachZ;
            this.outInX = outInX;
            this.outInZ = outInZ;
            this.outOutX = outOutX;
            this.outOutZ = outOutZ;
            this.a1 = a1;
            this.a2 = a2;
            this.p1 = p1;
            this.p2 = p2;
        }

        double shape(double th) {
            return PolarBasinUtil.harmonicShape(th, a1, p1, a2, p2);
        }

        double rho(double x, double z) {
            return PolarBasinUtil.ellipticRhoHypot(x, z, cx, cz, axisX, axisZ, halfLen, halfWid, a1, p1, a2, p2);
        }

        double[] pointAt(double rhoTarget, double th) {
            return PolarBasinUtil.ellipticPoint(cx, cz, rhoTarget, th, axisX, axisZ, halfLen, halfWid, a1, p1, a2, p2);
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
            double cosBreach = (dx * breachX + dz * breachZ) / d;
            double spillwayNotch = 1.0 - 0.88 * sstep(0.92, 0.995, cosBreach);
            return moraineAmp * bell * sstep(0.32, 0.78, cosDown) * spillwayNotch;
        }
    }

    static void bindSeed(long s) {
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** 在刻溪后的连续高程 {@code h} 上刻出山麓冰蚀指状槽并隆起下游弧形终碛堤坝（仅终碛抬升避让溢流溪槽，保持湖盆低床连续）。 */
    static double carve(double x, double z, double h) {
        if (h < 64.0 || h > 184.0) return h;
        Piedmont c = at(x, z);
        if (c == null) return h;
        double rho = c.rho(x, z);
        if (rho >= 1.26) return h;
        double baseFade = sstep(64.0, 72.0, h) * (1.0 - sstep(168.0, 184.0, h))
            * Drainage.riverAvoidFade(x, z, 2.0, 14.0);
        if (baseFade <= 0.0) return h;
        double creekAvoid = Drainage.hydroAvoidFade(x, z, true, 1.5, 10.0);
        double moraine = c.moraineLiftAt(x, z, rho) * creekAvoid;
        if (rho >= 1.04) {
            return h + moraine * baseFade;
        }
        double wTrough = sstep(1.04, 0.28, rho);
        double floorTarget = Math.max(h - 24.0, Math.min(h, c.troughFloor));
        return h + ((floorTarget - h) * wTrough + moraine * (1.0 - wTrough * 0.5)) * baseFade;
    }

    /** 山麓冰川湖水面；非湖柱或床高未低于水面返回 {@code NaN}（与下游出流溪连续交接，仅避让干流）。 */
    static double water(double x, double z, double ground) {
        if (ground < 42.0 || ground > 180.0) return Double.NaN;
        Piedmont c = at(x, z);
        if (c == null || c.rho(x, z) >= 0.94) return Double.NaN;
        double lv = MacroErosion.softTopCap(c.lakeLevel);
        if (ground >= lv || Drainage.riverAvoidFade(x, z, 2.0, 14.0) <= 0.5) return Double.NaN;
        return lv;
    }

    /** 起伏层避让因子：槽内 0，正/负起伏均自 ρ=1.0 至 ρ=1.35 平滑渐起，消除岸线切崖。 */
    static double reliefFactor(double x, double z, double h, boolean positive) {
        Piedmont c = atBox(x, z, 1.38);
        if (c == null) return 1.0;
        double rho = c.rho(x, z);
        if (rho <= 1.0) return 0.0;
        if (rho >= 1.35) return 1.0;
        return sstep(1.0, 1.35, rho);
    }

    /** 终碛岸晕保护水位：ρ ∈ [0.95, 1.30] 内返回 lakeLevel 供起伏层护堤限切，否则 NaN。 */
    static double rimLevelAt(double x, double z) {
        Piedmont c = atBox(x, z, 1.32);
        if (c == null) return Double.NaN;
        double rho = c.rho(x, z);
        return (rho >= 0.94 && rho <= 1.30) ? c.lakeLevel : Double.NaN;
    }

    /** 合并槽内平滑渐隐与终碛岸晕负起伏限切的单次查表入口，消除 WaterMask 重复扫描。 */
    static double applyReliefMask(double x, double z, double h, double r) {
        if (r == 0.0) return 0.0;
        Piedmont c = atBox(x, z, 1.38);
        if (c == null) return r;
        double rho = c.rho(x, z);
        if (rho <= 1.0) return 0.0;
        if (rho < 1.35) {
            r *= sstep(1.0, 1.35, rho);
        }
        if (r < 0.0 && rho <= 1.30) {
            r = PolarBasinUtil.clampShoreNegativeRelief(r, c.lakeLevel, 0.5, h);
        }
        return r;
    }

    /** 供 Creeks 追踪判断溪流是否顺坡汇入冰川山麓湖实际湿水盆地（避免在 ρ ∈ [0.72, 0.90] 干岸坡早停）；src 跳过自身溢出口源湖。 */
    static double joinLevel(double x, double z, double[] src) {
        Piedmont c = atBox(x, z, 0.92);
        if (c == null) return Double.NaN;
        double rho = c.rho(x, z);
        if (rho >= 0.90) return Double.NaN;
        if (src != null && Math.abs(c.cx - src[0]) < 1.0 && Math.abs(c.cz - src[1]) < 1.0) return Double.NaN;
        double h = MacroErosion.baseFinal(x, z);
        if (h <= c.lakeLevel + 1.0) return c.lakeLevel;
        if (rho >= 0.72) return Double.NaN;
        double wTrough = sstep(1.04, 0.28, rho);
        double floorTarget = Math.max(h - 24.0, Math.min(h, c.troughFloor));
        double carvedApprox = h + (floorTarget - h) * wTrough;
        return (carvedApprox < c.lakeLevel || rho < 0.45) ? c.lakeLevel : Double.NaN;
    }

    private static double[] slotParams(long s, int gx, int gz, int slot) {
        long m = cellMix(s ^ (slot * 0x517CC1B727220A95L), gx, gz);
        int qx = slot & 1, qz = (slot >>> 1) & 1;
        double halfSpan = 0.5 * (GRID - 2.0 * PAD);
        double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
        double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
        double uL = ((m >>> 48) & 0xFFFFL) * (1.0 / 65536.0);
        double cx0 = gx * (double) GRID + PAD + (qx + uX) * halfSpan;
        double cz0 = gz * (double) GRID + PAD + (qz + uZ) * halfSpan;
        double uW = hash01(s, gx, gz, slot * 16 + 1);
        return new double[] {cx0, cz0, uL, uW};
    }

    private static boolean slotMacroOk(double cx0, double cz0) {
        double hMacro0 = MacroTerrain.height(cx0, cz0);
        if (hMacro0 < 68.0 || hMacro0 > 172.0) return false;
        double prec = MacroClimate.precipitation(cx0, cz0);
        if (prec < 0.22 || MacroClimate.lgmGlacierMassBalance(cx0, cz0, hMacro0) <= -1800.0) return false;
        if (MacroTerrain.inActiveVolcanoCore(cx0, cz0, 90.0)) return false;
        double mgx = MacroTerrain.heightMacro(cx0 - 56.0, cz0) - MacroTerrain.heightMacro(cx0 + 56.0, cz0);
        double mgz = MacroTerrain.heightMacro(cx0, cz0 - 56.0) - MacroTerrain.heightMacro(cx0, cz0 + 56.0);
        double mgLen = Math.hypot(mgx, mgz);
        if (mgLen < 0.8) return false;
        double uDownX = mgx / mgLen, uDownZ = mgz / mgLen;
        double upHX = cx0 - 600.0 * uDownX, upHZ = cz0 - 600.0 * uDownZ;
        double upH600 = MacroTerrain.heightMacro(upHX, upHZ);
        double upMtn = MacroTerrain.geology(upHX, upHZ)[0];
        return !(upH600 < Math.max(125.0, hMacro0 + 24.0) && upMtn < 24.0);
    }

    /** 快速判定 512 单元内 4 象限山麓槽位是否存在低成本宏观候选（免触发无湖山地单元 baseFinal/FastScape）。 */
    static boolean hasCandidateInCell(int gx, int gz) {
        long s = STATE.seed;
        for (int slot = 0; slot < SLOTS; slot++) {
            double[] p = slotParams(s, gx, gz, slot);
            if (slotMacroOk(p[0], p[1])) return true;
        }
        return false;
    }

    /** 查询 512 单元内已成型的山麓湖融水溢流口 {inX, inZ, outX, outZ, lakeLevel, cx, cz}；无则 null（纯 baseFinal，零小溪依赖）。 */
    static double[] outletInCell(int gx, int gz) {
        Piedmont p = getOrEval(STATE, gx, gz);
        if (p == null) return null;
        return new double[] {p.outInX, p.outInZ, p.outOutX, p.outOutZ, p.lakeLevel, p.cx, p.cz};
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
        return atBox(x, z, 1.26);
    }

    private static boolean nearAnyMacroSlot(long s, int gx, int gz, double x, double z, double rhoPad) {
        double rBound = LEN_MAX * LOBE * rhoPad + SHIFT_MAX;
        for (int slot = 0; slot < SLOTS; slot++) {
            double[] sp = slotParams(s, gx, gz, slot);
            if (Math.abs(x - sp[0]) <= rBound && Math.abs(z - sp[1]) <= rBound && slotMacroOk(sp[0], sp[1])) {
                return true;
            }
        }
        return false;
    }

    private static Piedmont atBox(double x, double z, double rhoPad) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        Object cached = st.lakes.get(HashKeys.of(gx, gz));
        if (cached == REJECT) return null;
        Piedmont p;
        if (cached != null) {
            p = (Piedmont) cached;
        } else {
            if (!nearAnyMacroSlot(st.seed, gx, gz, x, z, rhoPad)) return null;
            p = getOrEval(st, gx, gz);
            if (p == null) return null;
        }
        double reach = p.halfLen * LOBE * rhoPad;
        if (Math.abs(x - p.cx) > reach || Math.abs(z - p.cz) > reach) return null;
        return p;
    }

    private static Piedmont getOrEval(State st, int gx, int gz) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.lakes.get(key);
        if (cached == null) {
            Piedmont p = null;
            for (int slot = 0; slot < SLOTS && p == null; slot++) {
                double[] sp = slotParams(st.seed, gx, gz, slot);
                if (!slotMacroOk(sp[0], sp[1])) continue;
                p = validate(st.seed, gx, gz, slot, sp[0], sp[1], sp[2], sp[3]);
            }
            cached = p == null ? REJECT : p;
            if (st.lakes.size() > CACHE_MAX) st.lakes.clear();
            Object prev = st.lakes.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Piedmont) cached;
    }

    private static Piedmont validate(long s, int gx, int gz, int slot, double cx0, double cz0, double uL, double uW) {
        double hMacro0 = MacroTerrain.height(cx0, cz0);
        if (hMacro0 < 68.0 || hMacro0 > 172.0) return null;
        double prec = MacroClimate.precipitation(cx0, cz0);
        if (prec < 0.22 || MacroClimate.lgmGlacierMassBalance(cx0, cz0, hMacro0) <= -1800.0) return null;

        // 严禁在无山平坦平原生成"山麓湖"：先核验无火山、下坡坡度、600m 上游山地落差与大水体互斥，再读取 FastScape/MacroHydro 统一守恒冰通量 Q_ice 消融末端
        if (MacroTerrain.inActiveVolcanoCore(cx0, cz0, 90.0)) return null;

        double mgx = MacroTerrain.heightMacro(cx0 - 56.0, cz0) - MacroTerrain.heightMacro(cx0 + 56.0, cz0);
        double mgz = MacroTerrain.heightMacro(cx0, cz0 - 56.0) - MacroTerrain.heightMacro(cx0, cz0 + 56.0);
        double mgLen = Math.hypot(mgx, mgz);
        if (mgLen < 0.8) return null;
        double uDownX = mgx / mgLen, uDownZ = mgz / mgLen;

        double upHX = cx0 - 600.0 * uDownX, upHZ = cz0 - 600.0 * uDownZ;
        double upH600 = MacroTerrain.heightMacro(upHX, upHZ);
        double upMtn = MacroTerrain.geology(upHX, upHZ)[0];
        if (upH600 < Math.max(125.0, hMacro0 + 24.0) && upMtn < 24.0) return null;

        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx0, cz0))
                || !Double.isNaN(GreatMarshes.rawWaterLevel(cx0, cz0))) {
            return null;
        }

        double[] ice4 = new double[4];
        if (!MountainFastScape.macroIceTerminusAt(cx0, cz0, ice4)) return null;
        double qIceEff = Math.max(ice4[0], 0.75 * ice4[1]) + 16.0 * MacroHydro.iceFluxAt(cx0, cz0);
        if (qIceEff < 18.0) return null;

        double iceScale = sstep(18.0, 260.0, qIceEff);
        double lenFrac = Math.max(0.0, Math.min(1.0, 0.15 + 0.75 * iceScale + 0.12 * (uL - 0.5)));
        double widFrac = Math.max(0.0, Math.min(1.0, 0.15 + 0.75 * iceScale + 0.12 * (uW - 0.5)));
        double halfLen = LEN_MIN + (LEN_MAX - LEN_MIN) * lenFrac;
        double halfWid = WID_MIN + (WID_MAX - WID_MIN) * widFrac;

        if (MacroHydro.nearestRiverEdgeWithin(cx0, cz0, halfWid + 18.0, true) < halfWid + 12.0
                || Ponds.acceptedNear(cx0, cz0, halfWid + 16.0)) {
            return null;
        }

        // 沿横谷法向（±14 格，纯 baseFinal）微调落入谷槽中心，同时避免跨出 GRID-PAD 自包含边界
        double orthoX = -uDownZ, orthoZ = uDownX;
        double cx = cx0, cz = cz0;
        double bestCrossH = MacroErosion.baseFinal(cx0, cz0);
        double[] shifts = {-14.0, -7.0, 7.0, 14.0};
        for (double sh : shifts) {
            double sx = cx0 + orthoX * sh, sz = cz0 + orthoZ * sh;
            double xMin = gx * (double) GRID + PAD, xMax = (gx + 1) * (double) GRID - PAD;
            double zMin = gz * (double) GRID + PAD, zMax = (gz + 1) * (double) GRID - PAD;
            if (sx < xMin || sx > xMax || sz < zMin || sz > zMax) continue;
            double hs = MacroErosion.baseFinal(sx, sz);
            if (hs < bestCrossH - 0.15) {
                bestCrossH = hs;
                cx = sx;
                cz = sz;
            }
        }
        double hCenter = bestCrossH;
        if (hCenter < 68.0 || hCenter > 174.0) return null;
        double hSideL = MacroErosion.baseFinal(cx - 18.0 * orthoX, cz - 18.0 * orthoZ);
        double hSideR = MacroErosion.baseFinal(cx + 18.0 * orthoX, cz + 18.0 * orthoZ);
        if (hCenter > 0.5 * (hSideL + hSideR) + 2.0) return null;   // 剔除山梁脊凸起

        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))
                || !Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))
                || MacroHydro.nearestRiverEdgeWithin(cx, cz, halfWid + 18.0, true) < halfWid + 12.0
                || Ponds.acceptedNear(cx, cz, halfWid + 14.0)) {
            return null;
        }

        double hxP = MacroErosion.baseFinal(cx + 36.0, cz);
        double hxM = MacroErosion.baseFinal(cx - 36.0, cz);
        double hzP = MacroErosion.baseFinal(cx, cz + 36.0);
        double hzM = MacroErosion.baseFinal(cx, cz - 36.0);
        double gxSlope = hxM - hxP;
        double gzSlope = hzM - hzP;
        double gLen = Math.hypot(gxSlope, gzSlope);
        if (gLen < 1.2 || gLen > 28.0) return null;
        double downX = gxSlope / gLen;
        double downZ = gzSlope / gLen;
        if (downX * uDownX + downZ * uDownZ < 0.25) return null;

        int saltBase = slot * 16;
        double axisJit = (hash01(s, gx, gz, saltBase + 4) - 0.5) * 0.44;   // 顺谷口冰流主轴自然偏转 ±12.6°
        double ca = Math.cos(axisJit), sa = Math.sin(axisJit);
        double axisX = downX * ca - downZ * sa;
        double axisZ = downX * sa + downZ * ca;
        double a1 = 0.02 + 0.03 * hash01(s, gx, gz, saltBase + 5);
        double a2 = 0.01 + 0.02 * hash01(s, gx, gz, saltBase + 6);
        double p1 = 2.0 * Math.PI * hash01(s, gx, gz, saltBase + 7);
        double p2 = 2.0 * Math.PI * hash01(s, gx, gz, saltBase + 8);

        double depthFrac = Math.max(0.0, Math.min(1.0, 0.15 + 0.75 * iceScale + 0.12 * (hash01(s, gx, gz, saltBase + 9) - 0.5)));
        double morFrac = Math.max(0.0, Math.min(1.0, 0.15 + 0.75 * iceScale + 0.12 * (hash01(s, gx, gz, saltBase + 10) - 0.5)));
        double troughDepth = 11.0 + 11.0 * depthFrac;
        double moraineAmp = 3.0 + 3.0 * morFrac;
        Piedmont probe = new Piedmont(cx, cz, halfLen, halfWid, 64.0, moraineAmp, Double.NaN, troughDepth,
            axisX, axisZ, downX, downZ, downX, downZ, 0.0, 0.0, 0.0, 0.0, a1, a2, p1, p2);

        double rimMin = Double.POSITIVE_INFINITY, rimMax = Double.NEGATIVE_INFINITY;
        double downLipH = Double.POSITIVE_INFINITY;
        double breachTh = 0.0, breachX = downX, breachZ = downZ;
        double[] rimH = new double[RIM_N];
        double[] rimX = new double[RIM_N];
        double[] rimZ = new double[RIM_N];
        // Pass 1：先完成全部 32 环点的廉价宏观/水文/小湖互斥预检，避免淘汰候选提前触发远处 Stage-2 baseFinal 瓦片求解
        for (int k = 0; k < RIM_N; k++) {
            double th = (2.0 * Math.PI * k) / RIM_N;
            double[] pt = probe.pointAt(1.02, th);
            double rx = pt[0], rz = pt[1];
            if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx, rz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(rx, rz))
                    || MacroHydro.nearestRiverEdgeWithin(rx, rz, 14.0, true) < 10.0
                    || MacroTerrain.heightMacro(rx, rz) < 64.5) {
                return null;
            }
            if ((k & 3) == 0 && Ponds.acceptedNear(rx, rz, 8.0)) return null;
            rimX[k] = rx;
            rimZ[k] = rz;
        }
        // Pass 2：确认环点全部合法后再采样 baseFinal 实岸高程与溢流口鞍部
        for (int k = 0; k < RIM_N; k++) {
            double th = (2.0 * Math.PI * k) / RIM_N;
            double rx = rimX[k], rz = rimZ[k];
            double rh = MacroErosion.baseFinal(rx, rz);
            if (rh < 66.0) return null;
            rimH[k] = rh;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
            double dx = rx - cx, dz = rz - cz;
            double d = Math.hypot(dx, dz);
            if (d > 1e-6) {
                double cd = (dx * downX + dz * downZ) / d;
                if (cd > 0.45 && rh < downLipH) {
                    downLipH = rh;
                    breachTh = th;
                    breachX = dx / d;
                    breachZ = dz / d;
                }
            }
        }
        if (rimMax - rimMin > 28.0) return null;
        if (Double.isInfinite(downLipH)) downLipH = rimMin;

        double troughFloor = Math.max(Ponds.SEA - 18.0, downLipH - troughDepth);
        Piedmont base = new Piedmont(cx, cz, halfLen, halfWid, troughFloor, moraineAmp, Double.NaN, troughDepth,
            axisX, axisZ, downX, downZ, breachX, breachZ, 0.0, 0.0, 0.0, 0.0, a1, a2, p1, p2);

        // 32 点叠加带决口终碛坝后非决口环闭合圈闭重校，防止终碛外侧低洼溢水漏格
        double closedRimMin = Double.POSITIVE_INFINITY;
        double wInner = sstep(1.04, 0.28, 0.96);
        for (int k = 0; k < RIM_N; k++) {
            double rdx = rimX[k] - cx, rdz = rimZ[k] - cz;
            double rd = Math.hypot(rdx, rdz);
            double cosBreach = rd > 1e-6 ? (rdx * breachX + rdz * breachZ) / rd : 0.0;
            boolean inBreachSector = cosBreach > 0.92;
            double postRh = rimH[k] + base.moraineLiftAt(rimX[k], rimZ[k], 1.02);
            if (!inBreachSector && postRh < closedRimMin) closedRimMin = postRh;

            double th = (2.0 * Math.PI * k) / RIM_N;
            double[] mp = base.pointAt(0.96, th);
            double mdx = mp[0] - cx, mdz = mp[1] - cz;
            double md = Math.hypot(mdx, mdz);
            double mCosB = md > 1e-6 ? (mdx * breachX + mdz * breachZ) / md : 0.0;
            if (mCosB <= 0.92) {
                double pre = MacroErosion.baseFinal(mp[0], mp[1]);
                double floorTarget = Math.max(pre - 24.0, Math.min(pre, troughFloor));
                double carvedM = pre + (floorTarget - pre) * wInner
                    + base.moraineLiftAt(mp[0], mp[1], 0.96) * (1.0 - wInner * 0.5);
                if (carvedM < closedRimMin) closedRimMin = carvedM;
            }
        }
        if (Double.isInfinite(closedRimMin)) closedRimMin = downLipH;

        double lakeLevel = Math.floor(Math.min(downLipH - 0.8, closedRimMin - 1.0)) + 0.5;
        if (lakeLevel < 64.5 || lakeLevel < troughFloor + 5.5) return null;

        double[] outIn = base.pointAt(0.76, breachTh);
        double[] outOut = base.pointAt(1.24, breachTh);
        double hOut = MacroErosion.baseFinal(outOut[0], outOut[1]);
        if (hOut < 64.0 || hOut > lakeLevel + 1.85) return null;

        // 下游溢出廊道单调校验：终碛堤外侧地形必须低于湖面 + 2.0，防止向山崖内逆向蓄水
        for (int mStep = 0; mStep < 3; mStep++) {
            double[] opt = base.pointAt(1.32 + 0.20 * mStep, breachTh);
            if (MacroErosion.baseFinal(opt[0], opt[1]) > lakeLevel + 2.0) return null;
        }

        return new Piedmont(cx, cz, halfLen, halfWid, troughFloor, moraineAmp, lakeLevel, troughDepth,
            axisX, axisZ, downX, downZ, breachX, breachZ, outIn[0], outIn[1], outOut[0], outOut[1], a1, a2, p1, p2);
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
        return PolarBasinUtil.sstep(edge0, edge1, x);
    }
}
