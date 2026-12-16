package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.5.0 山前泉眼绿洲（Fan-Toe Oasis Springs）与岩溶陡崖接触泉（Karst Contact Springs）：
 * <ul>
 *   <li><b>干旱/半干旱扇缘泉眼绿洲</b>（{@link #KIND_FAN_TOE}）：位于山前冲积扇扇缘（u ∈ [0.45, 1.25]）或干旱山地渗失河/干河床下游扇裙脚，形成封闭泉池 + 短距严格下坡单调溢出细流与绿洲植被光晕；</li>
 *   <li><b>湿润岩溶接触泉</b>（{@link #KIND_KARST_CONTACT}）：碳酸盐岩（CARBONATE ≥ 0.36）陡崖坡脚接触带（36 格上坡崖差 ≥ 6.5 格），形成清冽灰岩泉池与短距泉流。</li>
 * </ul>
 * 每 {@code 256×256} 格单元至多生成 1 处，池体、泉流与植被光晕严格自包含于本单元内部（距单元边缘 ≥ 18 格），
 * 经过 24 点封闭圈闭校验与逐段银行高程单调约束，零悬水、零崖壁。
 */
public final class PiedmontSprings {
    private PiedmontSprings() {}

    public static final int KIND_FAN_TOE = 1;
    public static final int KIND_KARST_CONTACT = 2;

    static final int GRID = 256;
    private static final double PAD = 56.0;
    private static final double P_KEEP = 0.65;
    private static final int RIM_N = 24;
    private static final double STEP_LEN = 5.0;
    private static final int MAX_STEPS = 7;
    private static final double CELL_SAFE_MARGIN = 18.0;
    private static final int CACHE_MAX = 48_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> springs = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

    static final class SpringSite {
        final int kind;
        final double cx, cz, r, poolLevel, poolDepth;
        final double a1, a2, p1, p2, ang;
        final double[] vx, vz, vl, vw;
        final double haloRadius;
        final double minX, maxX, minZ, maxZ;

        SpringSite(int kind, double cx, double cz, double r, double poolLevel, double poolDepth,
                   double a1, double a2, double p1, double p2, double ang,
                   double[] vx, double[] vz, double[] vl, double[] vw, double haloRadius) {
            this.kind = kind;
            this.cx = cx;
            this.cz = cz;
            this.r = r;
            this.poolLevel = poolLevel;
            this.poolDepth = poolDepth;
            this.a1 = a1;
            this.a2 = a2;
            this.p1 = p1;
            this.p2 = p2;
            this.ang = ang;
            this.vx = vx;
            this.vz = vz;
            this.vl = vl;
            this.vw = vw;
            this.haloRadius = haloRadius;

            double reach = r * 1.25 + haloRadius + 4.0;
            double mnx = cx - reach, mxx = cx + reach;
            double mnz = cz - reach, mxz = cz + reach;
            for (int i = 0; i < vx.length; i++) {
                double sr = vw[i] * 1.35 + haloRadius + 2.0;
                mnx = Math.min(mnx, vx[i] - sr);
                mxx = Math.max(mxx, vx[i] + sr);
                mnz = Math.min(mnz, vz[i] - sr);
                mxz = Math.max(mxz, vz[i] + sr);
            }
            this.minX = mnx;
            this.maxX = mxx;
            this.minZ = mnz;
            this.maxZ = mxz;
        }

        double shape(double th) {
            return 1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2);
        }

        double poolRho(double x, double z) {
            double dx = x - cx, dz = z - cz;
            double d = Math.hypot(dx, dz);
            if (d < 1e-9) return 0.0;
            double th = Math.atan2(dz, dx) - ang;
            return d / (r * shape(th));
        }

        /** 计算点到溢出泉流段的最优参数 {normU = dist/w, segWaterLv, distBlocks}，无泉流则返回 null 语义高值。 */
        void runnelSample(double x, double z, double[] out3) {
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
                    double dist = Math.hypot(x - px, z - pz);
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
    }

    static void bindSeed(long s) {
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** 在连续高程 {@code h} 上刻出山前泉池与严格下坡单调短距溢出细流（零抬升、零悬崖）。 */
    static double carve(double x, double z, double h) {
        if (h <= 63.8 || h >= 184.0) return h;
        SpringSite sp = at(x, z);
        if (sp == null) return h;
        double avoid = Drainage.hydroAvoidFade(x, z, true, 2.0, 10.0)
            * sstep(63.8, 65.8, h) * (1.0 - sstep(172.0, 184.0, h));
        if (avoid <= 1e-4) return h;

        double target = h;
        double confineLv = Double.NaN;
        double rho = sp.poolRho(x, z);
        if (rho < 1.18) {
            double w = rho <= 0.85 ? 1.0 : sstep(1.18, 0.85, rho);
            double bed = sp.poolLevel - sp.poolDepth * Math.max(0.0, 1.0 - rho * rho);
            double pTarget = h + (bed - h) * w;
            if (rho >= 0.98 || pTarget >= sp.poolLevel) {
                pTarget = Math.max(pTarget, Math.min(h, Math.ceil(sp.poolLevel + 0.35) + 0.05));
            }
            if (pTarget < target) {
                target = pTarget;
                confineLv = sp.poolLevel;
            }
        }
        if (sp.vx.length >= 2) {
            double[] rs = new double[3];
            sp.runnelSample(x, z, rs);
            double u = rs[0], lv = rs[1];
            if (u < 1.35 && Double.isFinite(lv)) {
                double w = u <= 0.82 ? 1.0 : sstep(1.35, 0.82, u);
                double rDepth = sp.kind == KIND_FAN_TOE ? 1.55 : 1.85;
                double bed = lv - rDepth * Math.max(0.0, 1.0 - Math.min(1.0, u) * Math.min(1.0, u));
                double rTarget = h + (bed - h) * w;
                if (u >= 0.94 || rTarget >= lv) {
                    rTarget = Math.max(rTarget, Math.min(h, Math.ceil(lv + 0.35) + 0.05));
                }
                if (rTarget < target) {
                    target = rTarget;
                    confineLv = lv;
                }
            }
        }
        if (target >= h) return h;
        double out = h + (target - h) * avoid;
        if (Double.isFinite(confineLv) && avoid < 0.9999 && Double.isNaN(water(x, z, out))) {
            out = Math.max(out, Math.min(h, Math.ceil(confineLv + 0.35) + 0.05));
        }
        return out;
    }

    /** 山前泉池及溢出细流的水面高程；非水柱或床面未低于水面返回 {@code NaN}。 */
    static double water(double x, double z, double ground) {
        SpringSite sp = at(x, z);
        if (sp == null) return Double.NaN;
        if (Drainage.hydroAvoidFade(x, z, true, 2.0, 10.0) <= 0.5) return Double.NaN;

        double rho = sp.poolRho(x, z);
        if (rho < 0.98 && ground < sp.poolLevel) {
            return sp.poolLevel;
        }
        if (sp.vx.length >= 2) {
            double[] rs = new double[3];
            sp.runnelSample(x, z, rs);
            if (rs[0] < 0.94 && Double.isFinite(rs[1]) && ground < rs[1]) {
                return rs[1];
            }
        }
        return Double.NaN;
    }

    /** 查询 {@code (x, z)} 处山前泉眼信息 {@code {kind, poolW, runnelW, haloW, poolLevel}}，无则返回 {@code null}。 */
    public static double[] infoAt(double x, double z) {
        SpringSite sp = at(x, z);
        if (sp == null) return null;
        double rho = sp.poolRho(x, z);
        double poolW = rho < 1.0 ? sstep(1.0, 0.45, rho) : 0.0;
        double[] rs = new double[3];
        sp.runnelSample(x, z, rs);
        double runnelW = rs[0] < 1.0 ? sstep(1.0, 0.25, rs[0]) : 0.0;

        double poolEdgeD = Math.max(0.0, (rho - 1.0) * sp.r);
        double dMin = sp.vx.length >= 2 ? Math.min(poolEdgeD, rs[2]) : poolEdgeD;
        double haloW = dMin <= sp.haloRadius ? (1.0 - sstep(0.0, sp.haloRadius, dMin)) : 0.0;
        if (poolW <= 1e-4 && runnelW <= 1e-4 && haloW <= 1e-4) return null;
        return new double[] {sp.kind, poolW, runnelW, haloW, sp.poolLevel};
    }

    /** 离线探针接口：查询单个 {@code 256×256} 单元的山前泉眼摘要 {@code {cx, cz, kind, r, poolLevel, poolDepth, segs, minLv, maxLv}}。 */
    public static double[] probeCell(int gx, int gz) {
        State st = STATE;
        long s = st.seed;
        long m = cellMix(s, gx, gz);
        if ((m & 0xFFFFL) * (1.0 / 65536.0) >= P_KEEP) return null;
        double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
        double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
        double cx = gx * (double) GRID + PAD + (GRID - 2.0 * PAD) * uX;
        double cz = gz * (double) GRID + PAD + (GRID - 2.0 * PAD) * uZ;
        SpringSite sp = getOrEval(st, gx, gz, cx, cz);
        if (sp == null) return null;
        double minLv = sp.poolLevel, maxLv = sp.poolLevel;
        for (double lv : sp.vl) {
            if (lv < minLv) minLv = lv;
            if (lv > maxLv) maxLv = lv;
        }
        return new double[] {
            sp.cx, sp.cz, sp.kind, sp.r, sp.poolLevel, sp.poolDepth,
            Math.max(0, sp.vx.length - 1), minLv, maxLv
        };
    }

    private static SpringSite at(double x, double z) {
        State st = STATE;
        long s = st.seed;
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        long m = cellMix(s, gx, gz);
        if ((m & 0xFFFFL) * (1.0 / 65536.0) >= P_KEEP) return null;
        double uX = ((m >>> 16) & 0xFFFFL) * (1.0 / 65536.0);
        double uZ = ((m >>> 32) & 0xFFFFL) * (1.0 / 65536.0);
        double cx = gx * (double) GRID + PAD + (GRID - 2.0 * PAD) * uX;
        double cz = gz * (double) GRID + PAD + (GRID - 2.0 * PAD) * uZ;
        if (Math.abs(x - cx) > 62.0 || Math.abs(z - cz) > 62.0) return null;
        SpringSite sp = getOrEval(st, gx, gz, cx, cz);
        if (sp == null) return null;
        if (x < sp.minX || x > sp.maxX || z < sp.minZ || z > sp.maxZ) return null;
        return sp;
    }

    private static SpringSite getOrEval(State st, int gx, int gz, double cx, double cz) {
        long key = HashKeys.of(gx, gz);
        Object cached = st.springs.get(key);
        if (cached == null) {
            SpringSite computed = validate(st.seed, gx, gz, cx, cz);
            cached = computed == null ? REJECT : computed;
            if (st.springs.size() > CACHE_MAX) st.springs.clear();
            Object prev = st.springs.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (SpringSite) cached;
    }

    private static SpringSite validate(long s, int gx, int gz, double cx, double cz) {
        double hm = MacroTerrain.height(cx, cz);
        if (hm < 64.5 || hm > 175.0) return null;
        if (MacroTerrain.inActiveVolcanoCore(cx, cz, 80.0) || MacroTerrain.calderaAt(cx, cz) != null) return null;

        double p = MacroClimate.precipitation(cx, cz);
        double t = MacroClimate.temperature(cx, cz);
        boolean fanCandidate = false;
        if (p < 0.44 && t >= 4.0 && hm <= 155.0) {
            double[] fi = MacroErosion.alluvialFanInfo(cx, cz);
            if (fi != null && fi[0] >= 0.45 && fi[0] <= 1.25) {
                fanCandidate = true;
            } else {
                double[] wh = MacroHydro.nearestAridWashCell(cx, cz);
                if (wh != null) {
                    double upMax = hm;
                    for (double dist = 256.0; dist <= 512.0; dist += 128.0) {
                        double uh = MacroTerrain.heightMacro(cx - wh[2] * dist, cz - wh[3] * dist);
                        if (uh > upMax) upMax = uh;
                    }
                    if (upMax >= hm + 14.0) {
                        fanCandidate = true;
                    }
                }
            }
        }
        boolean karstCandidate = false;
        if (!fanCandidate && p >= 0.30 && t >= 2.0 && hm >= 66.0 && hm <= 170.0) {
            double[] geo = Geology.at(cx, cz);
            karstCandidate = geo[Geology.CARBONATE] >= 0.36 && geo[Geology.VOLC] < 0.25;
        }
        if (!fanCandidate && !karstCandidate) return null;

        if (MacroHydro.openSeaFade(cx, cz) > 0.08 || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))
                || !Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))) return null;
        if (MacroHydro.nearestRiverEdgeWithin(cx, cz, 32.0, true) < 28.0) return null;
        if (Creeks.edgeDistance(cx, cz, 22, false) < 18.0
                || Ponds.anyWithin(cx, cz, 14.0)
                || Oxbows.coastalFade(cx, cz) < 0.99) return null;
        double hc = MacroErosion.postCoastHeight(cx, cz);
        if (hc < 64.5 || hc > 176.0) return null;
        if (SaltPlayas.infoAtForBed(cx, cz, hc, false) != null
                || GlacialCirques.infoAt(cx, cz) != null
                || GlacialPiedmontLakes.infoAt(cx, cz) != null
                || KarstTarns.anyWithin(cx, cz, 32.0)
                || KarstTarns.anySinkholeWithin(cx, cz, 48.0)) {
            return null;
        }

        int kind = fanCandidate ? KIND_FAN_TOE : 0;
        if (kind == 0 && karstCandidate) {
            double maxH36 = Double.NEGATIVE_INFINITY, minH36 = Double.POSITIVE_INFINITY;
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                double h36 = MacroErosion.postCoastHeight(cx + 36.0 * Math.cos(a), cz + 36.0 * Math.sin(a));
                if (h36 > maxH36) maxH36 = h36;
                if (h36 < minH36) minH36 = h36;
            }
            if (maxH36 >= hc + 5.5 && minH36 <= hc + 1.5) {
                kind = KIND_KARST_CONTACT;
            }
        }
        if (kind == 0) return null;

        double uR = hash01(s, gx, gz, 11);
        double uD = hash01(s, gx, gz, 12);
        double r = kind == KIND_FAN_TOE ? (6.5 + 4.5 * uR) : (5.5 + 4.0 * uR);
        double poolDepth = kind == KIND_FAN_TOE ? (2.2 + 1.6 * uD) : (3.2 + 2.2 * uD);
        double a1 = 0.04 + 0.05 * hash01(s, gx, gz, 13);
        double a2 = 0.02 + 0.04 * hash01(s, gx, gz, 14);
        double p1 = 2.0 * Math.PI * hash01(s, gx, gz, 15);
        double p2 = 2.0 * Math.PI * hash01(s, gx, gz, 16);
        double ang = 2.0 * Math.PI * hash01(s, gx, gz, 17);

        double rimMin = Double.POSITIVE_INFINITY, rimMax = Double.NEGATIVE_INFINITY;
        double lowX = 1.0, lowZ = 0.0, lowH = Double.POSITIVE_INFINITY;
        double[] rHeights = new double[RIM_N];
        double[] rThetas = new double[RIM_N];
        for (int k = 0; k < RIM_N; k++) {
            double th = (2.0 * Math.PI * k) / RIM_N;
            double shp = 1.0 + a1 * Math.cos(2.0 * th + p1) + a2 * Math.sin(3.0 * th + p2);
            double rr = r * shp * 1.12;
            double ux = Math.cos(th + ang), uz = Math.sin(th + ang);
            double rx = cx + rr * ux, rz = cz + rr * uz;
            double[] rpn = Ponds.nearWithin(rx, rz, 1.10);
            if (MacroHydro.nearestRiverEdgeWithin(rx, rz, 20.0, true) < 16.0
                    || Creeks.edgeDistance(rx, rz, 8, false) < 6.0
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(rx, rz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(rx, rz))
                    || (rpn != null && rpn[0] < 1.10)
                    || Oxbows.coastalFade(rx, rz) < 0.99) {
                return null;
            }
            double rh = MacroErosion.postCoastHeight(rx, rz);
            if (rh < 64.5) return null;
            if (SaltPlayas.infoAtForBed(rx, rz, rh, false) != null
                    || GlacialCirques.infoAt(rx, rz) != null
                    || GlacialPiedmontLakes.infoAt(rx, rz) != null
                    || KarstTarns.anyWithin(rx, rz, 16.0)
                    || KarstTarns.anySinkholeWithin(rx, rz, 16.0)) {
                return null;
            }
            rHeights[k] = rh;
            rThetas[k] = th + ang;
            if (rh < rimMin) rimMin = rh;
            if (rh > rimMax) rimMax = rh;
            double dh = MacroErosion.postCoastHeight(cx + (r * shp * 1.65) * ux, cz + (r * shp * 1.65) * uz);
            if (dh < lowH) {
                lowH = dh;
                lowX = ux;
                lowZ = uz;
            }
        }
        if (rimMax - rimMin > (kind == KIND_KARST_CONTACT ? 7.0 : 5.5)) return null;
        if (hc > rimMin + 1.5 || hc < rimMin - 3.5) return null;
        double poolLevel = Math.floor(rimMin - 1.2) + 0.5;
        if (poolLevel < 64.0) return null;

        // 沿最平缓下坡出口生成严格单调短距溢出细流（步长 5 格，至多 7 步，全段自包含于本单元内部）
        double safeMinX = gx * (double) GRID + CELL_SAFE_MARGIN;
        double safeMaxX = (gx + 1) * (double) GRID - CELL_SAFE_MARGIN;
        double safeMinZ = gz * (double) GRID + CELL_SAFE_MARGIN;
        double safeMaxZ = (gz + 1) * (double) GRID - CELL_SAFE_MARGIN;

        double[] rawX = new double[MAX_STEPS + 1];
        double[] rawZ = new double[MAX_STEPS + 1];
        double[] rawLv = new double[MAX_STEPS + 1];
        double[] rawW = new double[MAX_STEPS + 1];
        rawX[0] = cx + 0.70 * r * lowX;
        rawZ[0] = cz + 0.70 * r * lowZ;
        rawLv[0] = poolLevel;
        rawW[0] = kind == KIND_FAN_TOE ? 2.6 : 2.9;

        int pts = 1;
        double dirX = lowX, dirZ = lowZ;
        double[] steerAngs = {0.0, 0.38, -0.38, 0.78, -0.78};
        for (int step = 1; step <= MAX_STEPS; step++) {
            double bestScore = Double.POSITIVE_INFINITY;
            double bestNx = 0.0, bestNz = 0.0, bestDx = dirX, bestDz = dirZ;
            boolean foundCand = false;
            for (double da : steerAngs) {
                double ca = Math.cos(da), sa = Math.sin(da);
                double cdx = dirX * ca - dirZ * sa;
                double cdz = dirX * sa + dirZ * ca;
                double nx = rawX[pts - 1] + STEP_LEN * cdx;
                double nz = rawZ[pts - 1] + STEP_LEN * cdz;
                if (nx < safeMinX || nx > safeMaxX || nz < safeMinZ || nz > safeMaxZ) continue;
                double nh = MacroErosion.postCoastHeight(nx, nz);
                double score = nh + 0.35 * Math.abs(da);
                if (score < bestScore) {
                    bestScore = score;
                    bestNx = nx;
                    bestNz = nz;
                    bestDx = cdx;
                    bestDz = cdz;
                    foundCand = true;
                }
            }
            if (!foundCand) break;
            double[] bpn = Ponds.nearWithin(bestNx, bestNz, 1.10);
            if (MacroHydro.nearestRiverEdgeWithin(bestNx, bestNz, 18.0, true) < 14.0
                    || Creeks.edgeDistance(bestNx, bestNz, 14, false) < 10.0
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(bestNx, bestNz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(bestNx, bestNz))
                    || (bpn != null && bpn[0] < 1.10)
                    || Oxbows.coastalFade(bestNx, bestNz) < 0.99) {
                break;
            }
            double wSeg = rawW[0] * (1.0 - 0.58 * (step / (double) MAX_STEPS));
            double px = -bestDz, pz = bestDx;
            double hC = MacroErosion.postCoastHeight(bestNx, bestNz);
            if (SaltPlayas.infoAtForBed(bestNx, bestNz, hC, false) != null
                    || GlacialCirques.infoAt(bestNx, bestNz) != null
                    || GlacialPiedmontLakes.infoAt(bestNx, bestNz) != null
                    || KarstTarns.anyWithin(bestNx, bestNz, 16.0)
                    || KarstTarns.anySinkholeWithin(bestNx, bestNz, 16.0)) {
                break;
            }
            double hL = MacroErosion.postCoastHeight(bestNx + (wSeg + 1.6) * px, bestNz + (wSeg + 1.6) * pz);
            double hR = MacroErosion.postCoastHeight(bestNx - (wSeg + 1.6) * px, bestNz - (wSeg + 1.6) * pz);
            double bankMin = Math.min(hC, Math.min(hL, hR));
            double hFwd1 = MacroErosion.postCoastHeight(bestNx + 3.5 * bestDx, bestNz + 3.5 * bestDz);
            double hFwd2 = MacroErosion.postCoastHeight(bestNx + 6.0 * bestDx, bestNz + 6.0 * bestDz);

            double prevLv = rawLv[pts - 1];
            double lvNext = Math.min(prevLv - 0.18, bankMin - 0.95);
            if (lvNext < 63.8) break;
            if (prevLv - lvNext > 2.2) break;
            if (bankMin > prevLv + 3.0) break;
            if (Math.max(hL, hR) > lvNext + 3.5) break;
            // 保证即使在本步结束，前缘围岩也完全高于水面 >= 0.85 格（零末梢外溢悬水）
            if (hFwd1 < lvNext + 0.85 || hFwd2 < lvNext + 0.85) break;

            rawX[pts] = bestNx;
            rawZ[pts] = bestNz;
            rawLv[pts] = lvNext;
            rawW[pts] = wSeg;
            pts++;
            dirX = bestDx;
            dirZ = bestDz;
        }

        double[] vx = java.util.Arrays.copyOf(rawX, pts);
        double[] vz = java.util.Arrays.copyOf(rawZ, pts);
        double[] vl = java.util.Arrays.copyOf(rawLv, pts);
        double[] vw = java.util.Arrays.copyOf(rawW, pts);
        double haloRadius = kind == KIND_FAN_TOE ? (10.5 + 3.5 * uR) : (4.2 + 1.6 * uR);

        return new SpringSite(kind, cx, cz, r, poolLevel, poolDepth, a1, a2, p1, p2, ang,
            vx, vz, vl, vw, haloRadius);
    }

    private static long cellMix(long s, int gx, int gz) {
        long h = (s ^ 0x5941A6L) * 0x9E3779B97F4A7C15L ^ (gx * 0xBF58476D1CE4E5B9L) ^ (gz * 0x94D049BB133111EBL);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static double hash01(long s, int gx, int gz, int salt) {
        long h = (s ^ 0x5941A6L) * 0x9E3779B97F4A7C15L ^ (gx * 0xBF58476D1CE4E5B9L)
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
