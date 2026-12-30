package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.6.0 小湖层（地质第一性原理重构）：粗格（512 ≈ 425 km）湖之下的中小湖泊，严格由 6 类真实地球动力学/水文成因省驱动：
 * <ol>
 *   <li>{@code GEN_GLACIAL_SHIELD(3)}：更新世冰盖刨蚀结晶盾地湖（克拉通/基底 × 降雪支撑冰盖 × 间冰期夏季融化，顺冰流成群拉长）；</li>
 *   <li>{@code GEN_GLACIAL_MORAINE(4)}：LGM 冰缘冰碛/锅穴湖（冰盖前缘过渡带 × 沉积低地）；</li>
 *   <li>{@code GEN_THERMOKARST(5)}：未冰川化多年冻土热喀斯特浅湖（平坦沉积低地 × 年均温 &lt; -0.5°C × 夏季融冻层 {@code summerTemp > 1.5°C}）；</li>
 *   <li>{@code GEN_ALLUVIAL(0)}：冲积泛滥平原/背沼湖（低海拔沉积平原 × 临近河谷泛滥带）；</li>
 *   <li>{@code GEN_RIFT(1)}：真活跃裂谷/盆岭断陷深湖（严格门控活跃裂谷 {@code tg[14]} 与强 {@code basinRange} 地堑，沿走向拉长）；</li>
 *   <li>{@code GEN_KARST(2)}：温暖湿润碳酸盐岩溶蚀湖/坡立谷（统一承接含水喀斯特溶潭，以地下落水洞排泄为主）。</li>
 * </ol>
 *
 * <p>极地常年封冻冰盖核心区与极地荒漠平滑退化；取消无成因背景底噪；先定成因与形态并经宏观面顺坡沉底、差异化凹度校验，
 * 再由刻溪前的 {@code baseFinal} 与 {@link com.wegener.erosion.Creeks} 经 Budyko 水分盈余无环接通出流溪。</p>
 */
final class Ponds {
    private Ponds() {}

    static final double SEA = 63.0;
    static final int CELL = 256;
    static final double R_MIN = 3, R_MAX = 92;
    static final double REACH_MAX = 248;          // 外廓上限 < 单元 256（查询看 3×3/5×5 单元，防越界裁剪）
    static final double TRIES = 34;               // 每单元最大基准候选数（随各成因省权重与点级拒绝采样连续缩放）
    static final double CHAIN_R_MIN = 18;         // 0080r 湖串：作为汇入目标的最小半径（杜绝小水洼吞溪成内流短河）
    static final int RIM_N = 24;                  // 湖岸取样角数
    static final int HARM = 6;                    // 谐波 k = 2..7
    static final double LOBE = 1.45;              // 谐波形状因子上限（Σ 幅度 ≤ 0.43）
    static final double MTN_DRAIN_MAX = 24.0, MTN_LIFT_MAX = 28.0;   // 预估 withRelief 强正拔高上限（剔除谷—岭陡坎穿坑）
    // 0.6.0–0.10.0 七类地质水文成因（与 WegenerSurfaceFeatures 岸线装饰编码保持一致）
    static final byte GEN_ALLUVIAL = 0, GEN_RIFT = 1, GEN_KARST = 2, GEN_GLACIAL_SHIELD = 3,
        GEN_GLACIAL_MORAINE = 4, GEN_THERMOKARST = 5, GEN_VALLEY_POOL = 6;
    static final int GEN_COUNT = 7;
    static final double VALLEY_POOL_JOIN_R = 5.5; // 山谷小水潭允许细溪汇入/串珠的最小半径（r ∈ [4.2, 14.0]）
    // 原始候选布局
    static final int I_X = 0, I_Z = 1, I_R = 2, I_EX = 3, I_ANG = 4, I_AMP = 5, I_PH = I_AMP + HARM,
        I_OUT = I_PH + HARM, I_ANG_JIT = I_OUT + 1, I_GEN = I_ANG_JIT + 1, RAW_N = I_GEN + 1;

    /** 一个湖：中心、名义半径、形状、湖面、深、成因。 */
    static final class Pond {
        final State state;
        final RawCell cell;
        final double cx, cz, r, ex, ang, level, depth, island;
        final byte genesis;
        final double[] amp, ph;
        final double[] rawQ;
        final int cellGx, cellGz, candIdx;
        final double cosAng, sinAng;
        private volatile byte drainState;   // 0=未算, 1=无出流溪, 2=有出流溪
        private volatile byte inflowState;  // 0=未算, 1=无湖串入流, 2=有湖串入流
        Pond(State state, double[] q, double level, double depth) {
            this(state, null, q, level, depth, q != null && q.length > I_GEN ? (byte) Math.round(q[I_GEN]) : GEN_ALLUVIAL, 0, 0, -1);
        }
        Pond(State state, RawCell cell, double[] q, double level, double depth, int gx, int gz, int idx) {
            this(state, cell, q, level, depth, q != null && q.length > I_GEN ? (byte) Math.round(q[I_GEN]) : GEN_ALLUVIAL, gx, gz, idx);
        }
        Pond(State state, RawCell cell, double[] q, double level, double depth, byte genesis, int gx, int gz, int idx) {
            this.state = state;
            this.cell = cell;
            this.rawQ = q;
            this.cellGx = gx; this.cellGz = gz; this.candIdx = idx;
            this.cx = q[I_X]; this.cz = q[I_Z]; this.r = q[I_R]; this.ex = q[I_EX]; this.ang = ensureAng(q);
            this.cosAng = Math.cos(ang); this.sinAng = Math.sin(ang);
            this.amp = java.util.Arrays.copyOfRange(q, I_AMP, I_AMP + HARM);
            this.ph = java.util.Arrays.copyOfRange(q, I_PH, I_PH + HARM);
            this.level = level; this.depth = depth;
            this.genesis = genesis;
            this.island = 1.5 + 0.04 * r;
        }

        boolean hasDrain() {
            byte st = drainState;
            if (st == 0) {
                st = (byte) (computeDrain(rawQ) ? 2 : 1);
                drainState = st;
            }
            return st == 2;
        }

        boolean hasInflow() {
            byte st = inflowState;
            if (st == 0) {
                boolean in = allowsInflowCreek(rawQ) && candIdx >= 0 && cell != null
                    && chainTarget(state, cell, cellGx, cellGz, candIdx) && !Double.isNaN(inflowLevel(rawQ));
                st = (byte) (in ? 2 : 1);
                inflowState = st;
            }
            return st == 2;
        }

        /** 归一化半径 ρ（湖岸 = 1）。椭圆长轴沿 ang。 */
        double rho(double x, double z) {
            return PolarBasinUtil.eccentricCosineRho(x, z, cx, cz, r, cosAng, sinAng, ex, amp, ph, HARM);
        }

        double shape(double th) {
            return PolarBasinUtil.cosineHarmonicShape(th, amp, ph, HARM);
        }

        /** 归一化坐标 (ρ, θ) 处的世界坐标。 */
        double[] point(double rho, double th) {
            double rr = rho * r * shape(th);
            double u = rr * Math.cos(th) * ex, v = rr * Math.sin(th) / ex;
            return new double[]{cx + u * cosAng - v * sinAng, cz + u * sinAng + v * cosAng};
        }
    }

    private static final VarHandle OBJ_ARR = MethodHandles.arrayElementVarHandle(Object[].class);
    private static final VarHandle DBL_ARR = MethodHandles.arrayElementVarHandle(double[].class);
    private static final VarHandle BYTE_ARR = MethodHandles.arrayElementVarHandle(byte[].class);

    private static double ensureAng(double[] q) {
        double a = (double) DBL_ARR.getAcquire(q, I_ANG);
        if (Double.isNaN(a)) {
            byte gen = (byte) Math.round(q[I_GEN]);
            double cx = q[I_X], cz = q[I_Z];
            if (gen == GEN_RIFT) {
                a = riftStrike(cx, cz) + q[I_ANG_JIT];
            } else if (gen == GEN_THERMOKARST) {
                double[] wu = MacroClimate.windUpwindPublic(cz);
                a = Math.atan2(wu[1], wu[0]) + Math.PI * 0.5 + q[I_ANG_JIT];
            } else {
                a = iceFlow(cx, cz) + q[I_ANG_JIT];
            }
            DBL_ARR.setRelease(q, I_ANG, a);
        }
        return a;
    }

    /** 零分配计算原始候选的归一化半径 ρ（与 {@link Pond#rho} 严格等价）。 */
    static double rawRho(double[] q, double x, double z) {
        double dx = x - q[I_X], dz = z - q[I_Z];
        double ang = ensureAng(q);
        double c = Math.cos(ang), s = Math.sin(ang);
        double ex = q[I_EX];
        double u = (dx * c + dz * s) / ex, v = (-dx * s + dz * c) * ex;
        double d = Math.sqrt(u * u + v * v);
        if (d < 1e-9) return 0;
        double th = Math.atan2(v, u);
        double f = PolarBasinUtil.cosineHarmonicShapeRaw(th, q, I_AMP, I_PH, HARM);
        return d / (q[I_R] * f);
    }

    private static final Object[] NO_EVAL = new Object[0];
    private static final double[] NO_ACC = new double[0];
    private static final byte[] NO_BYTE = new byte[0];

    private static final double[] NO_R = new double[0];

    static final class RawCell {
        final double[][] q;
        final double[] baseReach;
        final double[] infReach;
        final Object[] eval;
        final double[] acc;
        final byte[] mok;
        final byte[] tgt;
        final double maxReach;       // max(reach(c) * (1 + 40 / r))，用于 ±2 环 near / reliefFactor 门控
        final double maxBaseReach;   // max(reach(c))，用于 ±2 环 overlapsBigger / nearRho 门控
        final double minBaseX, maxBaseX, minBaseZ, maxBaseZ;
        final double minR16X, maxR16X, minR16Z, maxR16Z;
        final double minInfX, maxInfX, minInfZ, maxInfZ;
        RawCell(double[][] q, double[] baseReach, double[] infReach, double maxReach, double maxBaseReach,
                double minBaseX, double maxBaseX, double minBaseZ, double maxBaseZ,
                double minR16X, double maxR16X, double minR16Z, double maxR16Z,
                double minInfX, double maxInfX, double minInfZ, double maxInfZ) {
            this.q = q; this.baseReach = baseReach; this.infReach = infReach;
            this.maxReach = maxReach; this.maxBaseReach = maxBaseReach;
            this.minBaseX = minBaseX; this.maxBaseX = maxBaseX; this.minBaseZ = minBaseZ; this.maxBaseZ = maxBaseZ;
            this.minR16X = minR16X; this.maxR16X = maxR16X; this.minR16Z = minR16Z; this.maxR16Z = maxR16Z;
            this.minInfX = minInfX; this.maxInfX = maxInfX; this.minInfZ = minInfZ; this.maxInfZ = maxInfZ;
            int n = q.length;
            if (n == 0) {
                this.eval = NO_EVAL;
                this.acc = NO_ACC;
                this.mok = NO_BYTE;
                this.tgt = NO_BYTE;
            } else {
                this.eval = new Object[n];
                this.acc = new double[n];
                java.util.Arrays.fill(this.acc, UNSET);
                this.mok = new byte[n];
                this.tgt = new byte[n];
            }
        }
    }

    static final class BigRawCell {
        final double[][] q;
        final double[] baseReach;
        final byte[] landOk;
        final double maxBaseReach;
        final double minBaseX, maxBaseX, minBaseZ, maxBaseZ;
        BigRawCell(double[][] q, double[] baseReach, byte[] landOk, double maxBaseReach,
                   double minBaseX, double maxBaseX, double minBaseZ, double maxBaseZ) {
            this.q = q; this.baseReach = baseReach; this.landOk = landOk; this.maxBaseReach = maxBaseReach;
            this.minBaseX = minBaseX; this.maxBaseX = maxBaseX; this.minBaseZ = minBaseZ; this.maxBaseZ = maxBaseZ;
        }
    }

    private static final class RawMemo {
        final long[] k = new long[64];
        final RawCell[] v = new RawCell[64];
        long gen = -1;
    }
    private static final class BigRawMemo {
        final long[] k = new long[64];
        final BigRawCell[] v = new BigRawCell[64];
        long gen = -1;
    }
    private static final ThreadLocal<RawMemo> RAW_MEMO = ThreadLocal.withInitial(RawMemo::new);
    private static final ThreadLocal<BigRawMemo> BIG_RAW_MEMO = ThreadLocal.withInitial(BigRawMemo::new);
    private static final ThreadLocal<double[]> PT2_SCRATCH = ThreadLocal.withInitial(() -> new double[2]);
    private static final java.util.concurrent.atomic.AtomicLong EPOCH = new java.util.concurrent.atomic.AtomicLong();

    private static double hypotFast(double a, double b) {
        return Math.sqrt(a * a + b * b);
    }

    private static final double[] ZERO_DENS = new double[GEN_COUNT];
    private static final int CORNER_CACHE_MAX = 64_000;

    static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, RawCell> raw = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, BigRawCell> bigRaw = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> corners = new ConcurrentHashMap<>();
        State(long seed, long epoch) { this.seed = seed; this.epoch = epoch; }
    }

    private static volatile State STATE = new State(0L, EPOCH.incrementAndGet());
    static final Object REJECT = new Object();
    private static final double UNSET = -1e300;
    private static final double MAX_RELIEF_REACH_BOUND = 360.0;

    static void bindSeed(long s) {
        STATE = new State(s, EPOCH.incrementAndGet());
    }

    static void clearState() {
        State old = STATE;
        STATE = new State(0L, EPOCH.incrementAndGet());
        if (old != null) {
            old.raw.clear();
            old.bigRaw.clear();
            old.corners.clear();
        }
    }

    static State stateFor(long seed) {
        State s = STATE;
        return (s != null && s.seed == seed) ? s : new State(seed, EPOCH.incrementAndGet());
    }

    /** 本列小湖湖床（刻低后的地面）：不在湖内返回 h。 */
    static double carve(double x, double z, double h) {
        Pond p = at(STATE, x, z);
        if (p == null) return h;
        double rho = p.rho(x, z);
        // 湖内高出湖面 e 的地面：e ≤ c0 刻到湖面下（越高刻得越浅），e > c0 留成湖心岛（岸线在 e = c0 处，连续）
        // 0080q：c0 在湖缘（ρ 0.85→1）收到 0——湖缘外地面与湖内刻面连续（原在 ρ=1 处可有 ~c0 格的台阶）
        double edgeW = Math.min(0.45, Math.max(0.15, 3.5 / Math.max(3.0, p.r)));
        double edgeFade = Math.min(1.0, Math.max(0.0, (1.0 - rho) / edgeW));
        double e = h - p.level, c0 = p.island * edgeFade;
        if (e > c0) return Math.min(h, p.level + 2 * (e - c0));
        if (c0 <= 1e-9) return h;
        // 0080q：湖区内湖底至少在湖面下 1 格——湖缘 ρ 0.85→1 与岛屿岸线 e→c0 双双平滑收零，消除 1 格阶跃台阶
        double islandFrac = Math.max(0.0, 1.0 - Math.max(0.0, e) / c0);
        double minBed = edgeFade * islandFrac;
        double rhoPow;
        if (p.genesis == GEN_RIFT) {
            rhoPow = Math.pow(rho, 2.4);
        } else if (p.genesis == GEN_KARST) {
            rhoPow = Math.pow(rho, 2.3);
        } else if (p.genesis == GEN_GLACIAL_SHIELD) {
            rhoPow = rho * rho;
        } else if (p.genesis == GEN_GLACIAL_MORAINE) {
            rhoPow = Math.pow(rho, 1.8);
        } else if (p.genesis == GEN_VALLEY_POOL) {
            rhoPow = Math.pow(rho, 1.85);
        } else if (p.genesis == GEN_ALLUVIAL) {
            rhoPow = Math.pow(rho, 1.5);
        } else {
            rhoPow = Math.pow(rho, 1.4);
        }
        return Math.min(h, p.level - Math.max(minBed, p.depth * (1.0 - rhoPow) * islandFrac));
    }

    /** 小湖水面：湖内且地面低于湖面 → 湖面（施加全局高程软上限以对齐最终地面），否则 NaN。 */
    static double water(double x, double z, double ground) {
        Pond p = at(STATE, x, z);
        if (p == null) return Double.NaN;
        double lv = MacroErosion.softTopCap(p.level);
        if (ground >= lv) return Double.NaN;
        return lv;
    }

    private static double cellAxisDist(double v, int cellCoord) {
        double c0 = cellCoord * (double) CELL;
        return Math.max(0.0, Math.max(c0 - v, v - (c0 + CELL)));
    }

    /** 0081b 最近小湖 {ρ, 湖面, 半径}（只查安全包络内的候选；无 → null）——供牛轭湖避让与小气候查询。 */
    static double[] near(double x, double z) {
        return nearWithin(x, z, Double.POSITIVE_INFINITY);
    }

    /** 0081b 带归一化半径上限 {@code maxRho} 的最近小湖查询（ρ &lt; maxRho，无或 maxRho ≤ 0 → null）。 */
    static double[] nearWithin(double x, double z, double maxRho) {
        double[] out3 = new double[3];
        return nearWithinInto(x, z, maxRho, out3) ? out3 : null;
    }

    /** 零分配版 {@link #nearWithin}：命中写入 {@code out3 = {ρ, level, r}} 并返回 {@code true}。 */
    static boolean nearWithinInto(double x, double z, double maxRho, double[] out3) {
        if (maxRho <= 0.0) return false;
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        boolean finiteCap = Double.isFinite(maxRho);
        double outerBound = finiteCap ? Math.min(MAX_RELIEF_REACH_BOUND, maxRho * REACH_MAX) : MAX_RELIEF_REACH_BOUND;
        double best = maxRho, lv = Double.NaN, rad = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= outerBound || cdz >= outerBound) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x < rc.minInfX || x > rc.maxInfX || z < rc.minInfZ || z > rc.maxInfZ) continue;
                if (finiteCap && maxRho <= 1.6 && (x < rc.minR16X || x > rc.maxR16X || z < rc.minR16Z || z > rc.maxR16Z)) continue;
                double cellMaxR = finiteCap ? Math.min(rc.maxReach, maxRho * rc.maxBaseReach) : rc.maxReach;
                if (outer && (cellMaxR <= CELL || cdx > cellMaxR || cdz > cellMaxR)) continue;
                Object[] ev = rc.eval;
                double[] infR = rc.infReach;
                double[] baseR = rc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    Object o = OBJ_ARR.getAcquire(ev, i);
                    if (o == REJECT) continue;
                    double[] q = raw[i];
                    double reach = finiteCap ? Math.min(infR[i], maxRho * baseR[i]) : infR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    double rho;
                    Pond p;
                    if (o != null) {
                        p = (Pond) o;
                        rho = p.rho(x, z);
                        if (rho >= best) continue;
                    } else {
                        rho = rawRho(q, x, z);
                        if (rho >= best) continue;
                        p = eval(st, rc, ox, oz, i);
                        if (p == null) continue;
                    }
                    best = rho; lv = p.level; rad = p.r;
                }
            }
        }
        if (Double.isNaN(lv)) return false;
        out3[0] = best; out3[1] = lv; out3[2] = rad;
        return true;
    }

    /** 零分配早退判别是否存在小湖满足 {@code rho < maxRho}（等价于 {@code nearWithin(x, z, maxRho) != null}）。 */
    static boolean hasPondWithin(double x, double z, double maxRho) {
        if (maxRho <= 0.0) return false;
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        boolean finiteCap = Double.isFinite(maxRho);
        double outerBound = finiteCap ? Math.min(MAX_RELIEF_REACH_BOUND, maxRho * REACH_MAX) : MAX_RELIEF_REACH_BOUND;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= outerBound || cdz >= outerBound) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x < rc.minInfX || x > rc.maxInfX || z < rc.minInfZ || z > rc.maxInfZ) continue;
                if (finiteCap && maxRho <= 1.6 && (x < rc.minR16X || x > rc.maxR16X || z < rc.minR16Z || z > rc.maxR16Z)) continue;
                double cellMaxR = finiteCap ? Math.min(rc.maxReach, maxRho * rc.maxBaseReach) : rc.maxReach;
                if (outer && (cellMaxR <= CELL || cdx > cellMaxR || cdz > cellMaxR)) continue;
                Object[] ev = rc.eval;
                double[] infR = rc.infReach;
                double[] baseR = rc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    Object o = OBJ_ARR.getAcquire(ev, i);
                    if (o == REJECT) continue;
                    double[] q = raw[i];
                    double reach = finiteCap ? Math.min(infR[i], maxRho * baseR[i]) : infR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    if (o != null) {
                        if (((Pond) o).rho(x, z) < maxRho) return true;
                    } else {
                        if (rawRho(q, x, z) >= maxRho) continue;
                        if (eval(st, rc, ox, oz, i) != null) return true;
                    }
                }
            }
        }
        return false;
    }

    /** 小湖岸线与成因上下文：{rho, level, radius, depth, genesis}（无 ρ ≤ 1.28 命中则返回 null）。 */
    static double[] shoreContext(double x, double z) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double best = 1.28, lv = Double.NaN, rad = 0.0, dep = 0.0;
        byte gen = GEN_ALLUVIAL;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= MAX_RELIEF_REACH_BOUND || cdz >= MAX_RELIEF_REACH_BOUND) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x < rc.minInfX || x > rc.maxInfX || z < rc.minInfZ || z > rc.maxInfZ) continue;
                if (outer && (rc.maxReach <= CELL || cdx > rc.maxReach || cdz > rc.maxReach)) continue;
                Object[] ev = rc.eval;
                double[] infR = rc.infReach;
                for (int i = 0; i < raw.length; i++) {
                    Object o = OBJ_ARR.getAcquire(ev, i);
                    if (o == REJECT) continue;
                    double[] q = raw[i];
                    double reach = infR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    double rho;
                    Pond p;
                    if (o != null) {
                        p = (Pond) o;
                        rho = p.rho(x, z);
                        if (rho >= best) continue;
                    } else {
                        rho = rawRho(q, x, z);
                        if (rho >= best) continue;
                        p = eval(st, rc, ox, oz, i);
                        if (p == null) continue;
                    }
                    best = rho; lv = p.level; rad = p.r; dep = p.depth; gen = p.genesis;
                }
            }
        }
        return Double.isNaN(lv) ? null : new double[] {best, lv, rad, dep, gen};
    }

    /**
     * 起伏层多湖连续渐隐与负起伏限切单次入口：单遍 5×5 遍历内同时计算所有小湖的平滑渐隐连乘与最近小湖岸线钳位，
     * 彻底消除 {@link WaterMask} 原先串联调用 {@code reliefFactor + nearWithin(13.0)} 导致的双遍 5×5 扫描。
     */
    static double applyReliefMask(double x, double z, double h, double r) {
        if (r == 0.0) return 0.0;
        boolean positive = r > 0.0;
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double factor = 1.0;
        double bestRho = 13.0;
        double bestLv = Double.NaN, bestR = 0.0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= MAX_RELIEF_REACH_BOUND || cdz >= MAX_RELIEF_REACH_BOUND) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x < rc.minInfX || x > rc.maxInfX || z < rc.minInfZ || z > rc.maxInfZ) continue;
                if (outer && (rc.maxReach <= CELL || cdx > rc.maxReach || cdz > rc.maxReach)) continue;
                Object[] ev = rc.eval;
                double[] infR = rc.infReach;
                for (int i = 0; i < raw.length; i++) {
                    Object o = OBJ_ARR.getAcquire(ev, i);
                    if (o == REJECT) continue;
                    double[] q = raw[i];
                    double maxReach = infR[i];
                    if (outer && maxReach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > maxReach || Math.abs(z - q[I_Z]) > maxReach) continue;
                    double rho;
                    Pond p;
                    if (o != null) {
                        p = (Pond) o;
                        rho = p.rho(x, z);
                    } else {
                        rho = rawRho(q, x, z);
                        if ((rho - 1.0) * q[I_R] >= 36.0) continue;
                        p = eval(st, rc, ox, oz, i);
                        if (p == null) continue;
                    }
                    if (rho < 1.0) return 0.0;
                    double de = (rho - 1.0) * p.r;
                    if (de < 36.0) {
                        if (positive) {
                            factor *= MacroErosion.sstep(0.0, 36.0, de);
                            if (factor <= 0.0) return 0.0;
                        } else {
                            double f = Math.max(MacroErosion.sstep(p.level + 0.5, p.level + 12.0, h),
                                                MacroErosion.sstep(18.0, 36.0, de))
                                     * MacroErosion.sstep(0.0, 12.0, de);
                            factor *= f;
                            if (factor <= 0.0) return 0.0;
                            if (rho < bestRho) {
                                bestRho = rho;
                                bestLv = p.level;
                                bestR = p.r;
                            }
                        }
                    }
                }
            }
        }
        r *= factor;
        if (!positive && r < 0.0 && !Double.isNaN(bestLv)) {
            double de = (bestRho - 1.0) * bestR;
            double wP = 1.0 - MacroErosion.sstep(18.0, 36.0, de);
            r = PolarBasinUtil.blendShoreNegativeRelief(r, bestLv, 0.5, h, wP);
        }
        return r;
    }

    /**
     * 起伏层多湖连续渐隐因子 ∈ [0, 1]：遍历安全包络 {@code reach(q) * (1 + 40/r)} 内全部小湖，
     * 按各自物理岸距 {@code de = (rho - 1) * r} 独立计算平滑渐隐并连乘融合，
     * 避免原 {@link #near} 按归一化 {@code rho} 抢夺单一胜出者时在远巨湖与近小池间单格突变。
     */
    static double reliefFactor(double x, double z, double h, boolean positive) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double factor = 1.0;
        double deLimit = positive ? 36.0 : 36.0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= MAX_RELIEF_REACH_BOUND || cdz >= MAX_RELIEF_REACH_BOUND) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x < rc.minInfX || x > rc.maxInfX || z < rc.minInfZ || z > rc.maxInfZ) continue;
                if (outer && (rc.maxReach <= CELL || cdx > rc.maxReach || cdz > rc.maxReach)) continue;
                Object[] ev = rc.eval;
                double[] infR = rc.infReach;
                for (int i = 0; i < raw.length; i++) {
                    Object o = OBJ_ARR.getAcquire(ev, i);
                    if (o == REJECT) continue;
                    double[] q = raw[i];
                    double maxReach = infR[i];
                    if (outer && maxReach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > maxReach || Math.abs(z - q[I_Z]) > maxReach) continue;
                    double rho;
                    Pond p;
                    if (o != null) {
                        p = (Pond) o;
                        rho = p.rho(x, z);
                    } else {
                        rho = rawRho(q, x, z);
                        if ((rho - 1.0) * q[I_R] >= deLimit) continue;
                        p = eval(st, rc, ox, oz, i);
                        if (p == null) continue;
                    }
                    if (rho < 1.0) return 0.0;
                    double de = (rho - 1.0) * p.r;
                    if (positive) {
                        if (de < 36.0) {
                            factor *= MacroErosion.sstep(0.0, 36.0, de);
                            if (factor <= 0.0) return 0.0;
                        }
                    } else if (de < 36.0) {
                        double f = Math.max(MacroErosion.sstep(p.level + 0.5, p.level + 12.0, h),
                                            MacroErosion.sstep(18.0, 36.0, de))
                                 * MacroErosion.sstep(0.0, 12.0, de);
                        factor *= f;
                        if (factor <= 0.0) return 0.0;
                    }
                }
            }
        }
        return factor;
    }

    /** 0081b 圆 (x,z,R) 内有无已选中的小湖（湖心距 &lt; R + 湖的外廓）——岛山选址用。 */
    static boolean anyWithin(double x, double z, double rr) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        int span = 1 + (int) Math.ceil(rr / CELL);
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                int ox = gx + dx, oz = gz + dz;
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    double reach = reach(q);
                    double dxp = x - q[I_X], dzp = z - q[I_Z], lim = rr + reach;
                    if (dxp * dxp + dzp * dzp > lim * lim) continue;
                    if (eval(st, rc, ox, oz, i) != null) return true;
                }
            }
        }
        return false;
    }

    /** 圆 (x,z,R) 内有无已成型的喀斯特溶蚀湖（GEN_KARST）——供 {@link KarstTarns#anyWithin} 兼容成就与出生避让。 */
    static boolean anyKarstWithin(double x, double z, double rr) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        int span = 1 + (int) Math.ceil(rr / CELL);
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                int ox = gx + dx, oz = gz + dz;
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    if ((byte) Math.round(q[I_GEN]) != GEN_KARST) continue;
                    double reach = reach(q);
                    double dxp = x - q[I_X], dzp = z - q[I_Z], lim = rr + reach;
                    if (dxp * dxp + dzp * dzp > lim * lim) continue;
                    if (eval(st, rc, ox, oz, i) != null) return true;
                }
            }
        }
        return false;
    }

    /** 仅基于 {@code baseFinal} 判 (x,z) 及其 {@code margin} 邻域内是否有已通过地形选址的小湖（零小溪依赖，供山麓冰川湖无环避让）。 */
    static boolean acceptedNear(double x, double z, double margin) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        int span = 2 + (margin > 128.0 ? (int) Math.ceil(margin / CELL) : 0);
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                int ox = gx + dx, oz = gz + dz;
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x + margin < rc.minBaseX || x - margin > rc.maxBaseX
                        || z + margin < rc.minBaseZ || z - margin > rc.maxBaseZ) continue;
                double[] baseR = rc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    double rLim = baseR[i] + margin;
                    if (Math.abs(x - q[I_X]) > rLim || Math.abs(z - q[I_Z]) > rLim) continue;
                    double rho = rawRho(q, x, z);
                    if (rho > 1.0 + margin / Math.max(3.0, q[I_R])) continue;
                    if (!Double.isNaN(accepted(st, rc, ox, oz, i))) return true;
                }
            }
        }
        return false;
    }

    /** 0081a 最近小湖的归一化距离 ρ（只查外廓 1.6 倍内的候选；无 → +∞）。 */
    static double nearRho(double x, double z) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double best = Double.POSITIVE_INFINITY;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= 1.6 * REACH_MAX || cdz >= 1.6 * REACH_MAX) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x < rc.minR16X || x > rc.maxR16X || z < rc.minR16Z || z > rc.maxR16Z) continue;
                if (outer && (1.6 * rc.maxBaseReach <= CELL || cdx > 1.6 * rc.maxBaseReach || cdz > 1.6 * rc.maxBaseReach)) continue;
                Object[] ev = rc.eval;
                double[] baseR = rc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    Object o = OBJ_ARR.getAcquire(ev, i);
                    if (o == REJECT) continue;
                    double[] q = raw[i];
                    double reach = 1.6 * baseR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    double rho;
                    if (o != null) {
                        rho = ((Pond) o).rho(x, z);
                        if (rho < best) best = rho;
                    } else {
                        rho = rawRho(q, x, z);
                        if (rho >= best) continue;
                        if (eval(st, rc, ox, oz, i) != null) best = rho;
                    }
                }
            }
        }
        return best;
    }

    /** 覆盖 (x,z) 的湖（ρ < 1），无则 null。候选按需评估：查询点落进某候选外廓才对它选址。 */
    static Pond at(double x, double z) {
        return at(STATE, x, z);
    }

    private static Pond at(State st, double x, double z) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        Pond best = null;
        double bestRho = 1.0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= REACH_MAX || cdz >= REACH_MAX) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0) continue;
                if (x < rc.minBaseX || x > rc.maxBaseX || z < rc.minBaseZ || z > rc.maxBaseZ) continue;
                if (outer && (rc.maxBaseReach <= CELL || cdx > rc.maxBaseReach || cdz > rc.maxBaseReach)) continue;
                Object[] ev = rc.eval;
                double[] baseR = rc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    Object o = OBJ_ARR.getAcquire(ev, i);
                    if (o == REJECT) continue;
                    double[] q = raw[i];
                    double reach = baseR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    if (o != null) {
                        Pond p = (Pond) o;
                        double rho = p.rho(x, z);
                        if (rho < bestRho) { best = p; bestRho = rho; }
                    } else {
                        double rho = rawRho(q, x, z);
                        if (rho >= bestRho) continue;
                        Pond p = eval(st, rc, ox, oz, i);
                        if (p != null) { best = p; bestRho = rho; }
                    }
                }
            }
        }
        return best;
    }

    /**
     * 0085 小溪追踪用：(x,z) 落进某个能成湖的小湖（半径 ≥6、宏观预筛过、成湖判定只看地形）ρ &lt; 0.9 内 → 该湖的基础湖面（小溪在此汇入），否则 NaN。
     * 只用候选自身几何与 accepted（不依赖小溪层），小溪追踪里调用无循环。src = 出流溪的源湖中心（跳过自己的湖）。
     */
    static double pondJoin(double x, double z, double[] src) {
        return pondJoin(STATE, x, z, src);
    }

    static boolean canJoinPond(double[] q) {
        byte gen = (byte) Math.round(q[I_GEN]);
        if (gen == GEN_VALLEY_POOL) {
            return q[I_R] >= VALLEY_POOL_JOIN_R;
        }
        return q[I_R] >= CHAIN_R_MIN && (q[I_OUT] > 0.5 || gen == GEN_KARST);
    }

    static boolean allowsInflowCreek(double[] q) {
        byte gen = (byte) Math.round(q[I_GEN]);
        if (gen == GEN_VALLEY_POOL) {
            return q[I_R] >= 7.0 && q[I_OUT] > 0.5;
        }
        return q[I_R] >= CHAIN_R_MIN && q[I_OUT] > 0.5;
    }

    static boolean inPondInterior(double[] q, double x, double z) {
        return rawRho(q, x, z) < 0.94;
    }

    static boolean inPondInterior(double[] q, double x, double z, double pondLv) {
        double rho = rawRho(q, x, z);
        return rho < 0.94 && (rho < 0.78 || (Double.isFinite(pondLv) && siteSurf(x, z) < pondLv));
    }

    static double pondJoin(State st, double x, double z, double[] src) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= REACH_MAX || cdz >= REACH_MAX) continue;
                }
                BigRawCell brc = bigRawCell(st, ox, oz);
                double[][] raw = brc.q;
                if (raw.length == 0 || x < brc.minBaseX || x > brc.maxBaseX || z < brc.minBaseZ || z > brc.maxBaseZ) continue;
                if (outer && (brc.maxBaseReach <= CELL || cdx > brc.maxBaseReach || cdz > brc.maxBaseReach)) continue;
                double[] baseR = brc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    if (!canJoinPond(q)) continue;
                    double reach = baseR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    if (src != null && Math.abs(q[I_X] - src[0]) < 1 && Math.abs(q[I_Z] - src[1]) < 1) continue;
                    // 先判几何（廉价），真进了湖再做地形陆海检验与成湖判定，且要求触及真实水面或深入盆心（rho < 0.78）防干岸早停
                    double rho = rawRho(q, x, z);
                    if (rho >= 0.94) continue;
                    byte lo = brc.landOk[i];
                    if (lo == 0) {
                        lo = MacroTerrain.height(q[I_X], q[I_Z]) >= SEA + 2 ? (byte) 1 : (byte) -1;
                        brc.landOk[i] = lo;
                    }
                    if (lo < 0) continue;
                    RawCell rc = rawCell(st, ox, oz);
                    double[][] full = rc.q;
                    for (int j = 0; j < full.length; j++) {
                        if (full[j][I_X] == q[I_X] && full[j][I_Z] == q[I_Z] && full[j][I_R] == q[I_R]) {
                            double lv = accepted(st, rc, ox, oz, j);
                            if (!Double.isNaN(lv) && (rho < 0.78 || siteSurf(x, z) < lv)) return lv;
                            break;
                        }
                    }
                }
            }
        }
        return Double.NaN;
    }

    /** 无环湖岸堤晕查询（仅用 accepted，绝不触发 eval/Creeks）：若 (x,z) 位于可汇入大池湖岸外 0..16m 内，写入 {rimDist, pondLv} 并返回 true。 */
    static boolean acceptedRimContext(State st, double x, double z, double[] out2) {
        final double rimPad = 16.0;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double bestDist = Double.POSITIVE_INFINITY, bestLv = Double.NaN;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= REACH_MAX + rimPad || cdz >= REACH_MAX + rimPad) continue;
                }
                BigRawCell brc = bigRawCell(st, ox, oz);
                double[][] raw = brc.q;
                if (raw.length == 0
                        || x < brc.minBaseX - rimPad || x > brc.maxBaseX + rimPad
                        || z < brc.minBaseZ - rimPad || z > brc.maxBaseZ + rimPad) continue;
                if (outer && (brc.maxBaseReach + rimPad <= CELL
                        || cdx > brc.maxBaseReach + rimPad || cdz > brc.maxBaseReach + rimPad)) continue;
                double[] baseR = brc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    if (!canJoinPond(q)) continue;
                    double reach = baseR[i] + rimPad;
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    double rho = rawRho(q, x, z);
                    if (rho < 0.94) continue;
                    double rimDist = (rho - 1.0) * q[I_R];
                    if (rimDist > rimPad) continue;
                    double effDist = Math.max(0.0, rimDist);
                    if (effDist >= bestDist) continue;
                    byte lo = brc.landOk[i];
                    if (lo == 0) {
                        lo = MacroTerrain.height(q[I_X], q[I_Z]) >= SEA + 2 ? (byte) 1 : (byte) -1;
                        brc.landOk[i] = lo;
                    }
                    if (lo < 0) continue;
                    RawCell rc = rawCell(st, ox, oz);
                    double[][] full = rc.q;
                    for (int j = 0; j < full.length; j++) {
                        if (full[j][I_X] == q[I_X] && full[j][I_Z] == q[I_Z] && full[j][I_R] == q[I_R]) {
                            double lv = accepted(st, rc, ox, oz, j);
                            if (!Double.isNaN(lv)) {
                                bestDist = effDist;
                                bestLv = lv;
                            }
                            break;
                        }
                    }
                }
            }
        }
        if (bestDist <= rimPad && Double.isFinite(bestLv)) {
            out2[0] = bestDist;
            out2[1] = bestLv;
            return true;
        }
        return false;
    }

    static double reach(double[] q) {
        return q[I_R] * LOBE * Math.max(q[I_EX], 1 / q[I_EX]);
    }

    /** 候选 i 的评估结果（缓存）：让位 / 选址不过 → null。 */
    static Pond eval(State st, int gx, int gz, int i) {
        return eval(st, rawCell(st, gx, gz), gx, gz, i);
    }

    static Pond eval(State st, RawCell rc, int gx, int gz, int i) {
        Object[] ev = rc.eval;
        Object o = OBJ_ARR.getAcquire(ev, i);
        if (o == null) {
            double[] q = rc.q[i];
            double lv0 = accepted(st, rc, gx, gz, i);
            Pond p = Double.isNaN(lv0) ? null : buildPond(st, rc, gx, gz, i, q, lv0);
            o = p == null ? REJECT : p;
            OBJ_ARR.setRelease(ev, i, o);
        }
        return o == REJECT ? null : (Pond) o;
    }

    static double accepted(int gx, int gz, int i) {
        State st = STATE;
        return accepted(st, rawCell(st, gx, gz), gx, gz, i);
    }

    static double accepted(State st, int gx, int gz, int i) {
        return accepted(st, rawCell(st, gx, gz), gx, gz, i);
    }

    /**
     * 0080r 候选 i 能否成湖、基础湖面（湖岸最低处 − 0.5）——<b>不依赖小溪层</b>（选址用刻溪前的面）。
     * 小溪的出流溪追踪要问"前面是不是湖"（湖串），若成湖与否又依赖小溪就成了循环；拆开后：成湖与否、基础湖面只看地形，
     * 出流只决定最终湖面（取两者小）。小溪穿过湖岸处湖面高出溪水——那条溪就是湖的天然出口（水接水）。
     */
    static double accepted(State st, RawCell rc, int gx, int gz, int i) {
        double[] ac = rc.acc;
        double v = (double) DBL_ARR.getAcquire(ac, i);
        if (v == UNSET) {
            double[] q = rc.q[i];
            double cx = q[I_X], cz = q[I_Z];
            byte gen = (byte) Math.round(q[I_GEN]);
            if (!macroOk(st, rc, gx, gz, i)
                    || overlapsBigger(st, gx, gz, i, q)
                    || MacroTerrain.inActiveVolcanoCore(cx, cz, 50.0)
                    || !nonHydroHostOk(cx, cz, gen)
                    || !preHydroCardinalMountainOk(q)
                    || MacroHydro.hasChannel(cx, cz)
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))) {
                v = Double.NaN;
            } else {
                v = siteLevel(q, cx, cz, gen);
            }
            DBL_ARR.setRelease(ac, i, v);
        }
        return v;
    }

    static boolean macroOk(int gx, int gz, int i, double[] q) {
        State st = STATE;
        return macroOk(st, rawCell(st, gx, gz), gx, gz, i);
    }

    static boolean macroOk(State st, int gx, int gz, int i, double[] q) {
        return macroOk(st, rawCell(st, gx, gz), gx, gz, i);
    }

    static boolean macroOk(State st, RawCell rc, int gx, int gz, int i) {
        byte[] m = rc.mok;
        byte b = (byte) BYTE_ARR.getAcquire(m, i);
        if (b == 0) {
            b = (byte) (macroOk(rc.q[i]) ? 2 : 1);
            BYTE_ARR.setRelease(m, i, b);
        }
        return b == 2;
    }

    /**
     * 0080r 湖串：(x,z) 落在某个可作汇入目标的候选的 ρ < 0.9 内（源湖除外）→ true，出流溪追到这里就汇入。
     * 只做廉价判断（半径 ≥ CHAIN_R_MIN、宏观面预筛、没被更大的候选挤掉、湖心不在河谷）——追踪时对途经候选做完整选址
     * 要在远处求最终面（W5 实测冷启动 ×2.3）。目标湖自己选址不过也会因"有溪流入"被强制成湖（见 eval / inflowLevel）。
     */
    static boolean chainHit(double x, double z, double srcX, double srcZ) {
        return chainHit(STATE, x, z, srcX, srcZ);
    }

    static boolean chainHit(State st, double x, double z, double srcX, double srcZ) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ox = gx + dx, oz = gz + dz;
                double cdx = 0.0, cdz = 0.0;
                if (outer) {
                    cdx = cellAxisDist(x, ox);
                    cdz = cellAxisDist(z, oz);
                    if (cdx >= REACH_MAX || cdz >= REACH_MAX) continue;
                }
                RawCell rc = rawCell(st, ox, oz);
                double[][] raw = rc.q;
                if (raw.length == 0 || x < rc.minBaseX || x > rc.maxBaseX || z < rc.minBaseZ || z > rc.maxBaseZ) continue;
                if (outer && (rc.maxBaseReach <= CELL || cdx > rc.maxBaseReach || cdz > rc.maxBaseReach)) continue;
                double[] baseR = rc.baseReach;
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    byte gen = (byte) Math.round(q[I_GEN]);
                    double minR = gen == GEN_VALLEY_POOL ? VALLEY_POOL_JOIN_R : CHAIN_R_MIN;
                    if (q[I_R] < minR) continue;
                    if (q[I_X] == srcX && q[I_Z] == srcZ) continue;
                    double reach = baseR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    if (rawRho(q, x, z) >= 0.9) continue;
                    if (chainTarget(st, rc, ox, oz, i)) return true;
                }
            }
        }
        return false;
    }

    /** 可作汇入目标（廉价、确定、不依赖小溪）。 */
    static boolean chainTarget(State st, int gx, int gz, int i) {
        return chainTarget(st, rawCell(st, gx, gz), gx, gz, i);
    }

    static boolean chainTarget(State st, RawCell rc, int gx, int gz, int i) {
        byte[] t = rc.tgt;
        byte b = (byte) BYTE_ARR.getAcquire(t, i);
        if (b == 0) {
            double[] q = rc.q[i];
            byte gen = (byte) Math.round(q[I_GEN]);
            double minR = gen == GEN_VALLEY_POOL ? VALLEY_POOL_JOIN_R : CHAIN_R_MIN;
            boolean ok = q[I_R] >= minR && macroOk(st, rc, gx, gz, i)
                && !MacroHydro.hasChannel(q[I_X], q[I_Z]) && Double.isNaN(MacroHydro.lakeWaterLevel(q[I_X], q[I_Z]))
                && Double.isNaN(GreatMarshes.rawWaterLevel(q[I_X], q[I_Z]))
                && !overlapsBigger(st, gx, gz, i, q);
            b = (byte) (ok ? 2 : 1);
            BYTE_ARR.setRelease(t, i, b);
        }
        return b == 2;
    }

    /** 流入本湖的湖串溪（出流溪追到本湖汇入）末端的最低水位；没有 → NaN。 */
    static double inflowLevel(double[] q) {
        int c0x = Math.floorDiv((int) Math.floor(q[I_X]), Creeks.CELL), c0z = Math.floorDiv((int) Math.floor(q[I_Z]), Creeks.CELL);
        double lv = Double.NaN;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (Creeks.Creek c : Creeks.creeksOf(c0x + dx, c0z + dz)) {
                    if (!c.fromLake) continue;          // 只看湖出流/湖串溪
                    int n = c.xs.length - 1;
                    if (rawRho(q, c.xs[n], c.zs[n]) >= 0.95) continue;
                    double[] ce = c.eff();
                    if (ce.length <= n) continue;
                    double e = ce[n];
                    lv = Double.isNaN(lv) ? e : Math.min(lv, e);
                }
            }
        }
        return lv;
    }

    static double[][] raw(int gx, int gz) {
        return raw(STATE, gx, gz);
    }

    private static double[][] raw(State st, int gx, int gz) {
        return rawCell(st, gx, gz).q;
    }

    /**
     * 原始候选（只看种子、解析宏观面与地质/气候省，不看最终地形或小溪，避免互相依赖）。
     */
    static RawCell rawCell(State st, int gx, int gz) {
        RawMemo rm = RAW_MEMO.get();
        if (rm.gen != st.epoch) {
            java.util.Arrays.fill(rm.v, null);
            rm.gen = st.epoch;
        }
        long key = com.wegener.util.HashKeys.of(gx, gz);
        int slot = (gx * 31 + gz) & 63;
        RawCell hit = rm.v[slot];
        if (hit != null && rm.k[slot] == key) return hit;
        RawCell rc = st.raw.get(key);
        if (rc != null) {
            rm.k[slot] = key; rm.v[slot] = rc;
            return rc;
        }
        List<double[]> out = new ArrayList<>();
        generateCandidates(st, gx, gz, 0.0, true, out);
        double maxReach = 0.0, maxBaseReach = 0.0;
        double minBaseX = 1e300, maxBaseX = -1e300, minBaseZ = 1e300, maxBaseZ = -1e300;
        double minR16X = 1e300, maxR16X = -1e300, minR16Z = 1e300, maxR16Z = -1e300;
        double minInfX = 1e300, maxInfX = -1e300, minInfZ = 1e300, maxInfZ = -1e300;
        int sz = out.size();
        double[] baseReachArr = sz == 0 ? NO_R : new double[sz];
        double[] infReachArr = sz == 0 ? NO_R : new double[sz];
        for (int i = 0; i < sz; i++) {
            double[] q = out.get(i);
            double cx = q[I_X], cz = q[I_Z], r = q[I_R];
            double baseR = reach(q);
            baseReachArr[i] = baseR;
            if (baseR > maxBaseReach) maxBaseReach = baseR;
            double infR = baseR * (1.0 + 40.0 / r);
            infReachArr[i] = infR;
            if (infR > maxReach) maxReach = infR;
            double r16 = 1.6 * baseR;
            minBaseX = Math.min(minBaseX, cx - baseR); maxBaseX = Math.max(maxBaseX, cx + baseR);
            minBaseZ = Math.min(minBaseZ, cz - baseR); maxBaseZ = Math.max(maxBaseZ, cz + baseR);
            minR16X = Math.min(minR16X, cx - r16); maxR16X = Math.max(maxR16X, cx + r16);
            minR16Z = Math.min(minR16Z, cz - r16); maxR16Z = Math.max(maxR16Z, cz + r16);
            minInfX = Math.min(minInfX, cx - infR); maxInfX = Math.max(maxInfX, cx + infR);
            minInfZ = Math.min(minInfZ, cz - infR); maxInfZ = Math.max(maxInfZ, cz + infR);
        }
        rc = new RawCell(out.toArray(new double[0][]), baseReachArr, infReachArr, maxReach, maxBaseReach,
                         minBaseX, maxBaseX, minBaseZ, maxBaseZ,
                         minR16X, maxR16X, minR16Z, maxR16Z,
                         minInfX, maxInfX, minInfZ, maxInfZ);
        if (st.raw.size() > 48_000) st.raw.clear();
        RawCell prev = st.raw.putIfAbsent(key, rc);
        RawCell outRc = prev != null ? prev : rc;
        rm.k[slot] = key; rm.v[slot] = outRc;
        return outRc;
    }

    /** 专供 pondJoin 快速过滤的 ≥18 格大湖索引：复用同源成因生成器，不预扫 r<18 候选，也不对几何未命中候选求 MacroTerrain.height。 */
    private static BigRawCell bigRawCell(State st, int gx, int gz) {
        BigRawMemo bm = BIG_RAW_MEMO.get();
        if (bm.gen != st.epoch) {
            java.util.Arrays.fill(bm.v, null);
            bm.gen = st.epoch;
        }
        long key = com.wegener.util.HashKeys.of(gx, gz);
        int slot = (gx * 31 + gz) & 63;
        BigRawCell hit = bm.v[slot];
        if (hit != null && bm.k[slot] == key) return hit;
        BigRawCell brc = st.bigRaw.get(key);
        if (brc != null) {
            bm.k[slot] = key; bm.v[slot] = brc;
            return brc;
        }

        List<double[]> out = new ArrayList<>();
        boolean fromRaw = false;
        RawCell rc = st.raw.get(key);
        if (rc != null) {
            fromRaw = true;
            for (double[] q : rc.q) {
                if (canJoinPond(q)) out.add(q);
            }
        } else {
            generateCandidates(st, gx, gz, VALLEY_POOL_JOIN_R, false, out);
        }

        int sz = out.size();
        double[] baseReachArr = sz == 0 ? NO_R : new double[sz];
        byte[] landOk = sz == 0 ? NO_BYTE : new byte[sz];
        if (fromRaw && sz > 0) java.util.Arrays.fill(landOk, (byte) 1);
        double maxBaseReach = 0.0;
        double minBaseX = 1e300, maxBaseX = -1e300, minBaseZ = 1e300, maxBaseZ = -1e300;
        for (int i = 0; i < sz; i++) {
            double[] q = out.get(i);
            double baseR = reach(q);
            baseReachArr[i] = baseR;
            if (baseR > maxBaseReach) maxBaseReach = baseR;
            minBaseX = Math.min(minBaseX, q[I_X] - baseR); maxBaseX = Math.max(maxBaseX, q[I_X] + baseR);
            minBaseZ = Math.min(minBaseZ, q[I_Z] - baseR); maxBaseZ = Math.max(maxBaseZ, q[I_Z] + baseR);
        }
        brc = new BigRawCell(sz == 0 ? new double[0][] : out.toArray(new double[0][]),
            baseReachArr, landOk, maxBaseReach, minBaseX, maxBaseX, minBaseZ, maxBaseZ);
        if (st.bigRaw.size() > 48_000) st.bigRaw.clear();
        BigRawCell prev = st.bigRaw.putIfAbsent(key, brc);
        BigRawCell outBrc = prev != null ? prev : brc;
        bm.k[slot] = key; bm.v[slot] = outBrc;
        return outBrc;
    }

    /** 统一确定性候选生成器（rawCell 与 bigRawCell 严格共用，4 角点双线性采样杜绝坐标与成因偏差）。 */
    private static void generateCandidates(State st, int gx, int gz, double minRFilter, boolean checkLand, List<double[]> out) {
        double[] c00 = cornerDensities(st, gx, gz);
        double[] c10 = cornerDensities(st, gx + 1, gz);
        double[] c01 = cornerDensities(st, gx, gz + 1);
        double[] c11 = cornerDensities(st, gx + 1, gz + 1);
        double[] cellMax = new double[GEN_COUNT];
        double totalDens = 0.0;
        for (int g = 0; g < GEN_COUNT; g++) {
            double mx = Math.max(Math.max(c00[g], c10[g]), Math.max(c01[g], c11[g]));
            cellMax[g] = mx;
            totalDens += mx;
        }
        if (totalDens <= 1e-6) return;
        int n = (int) Math.floor(TRIES * totalDens + hash01(st.seed, gx, gz, 999));
        if (n <= 0) return;
        for (int i = 0; i < n; i++) {
            double uGen = hash01(st.seed, gx, gz, 10 * i + 8) * totalDens;
            byte gen = GEN_GLACIAL_SHIELD;
            double acc = 0.0;
            for (byte g = 0; g < GEN_COUNT; g++) {
                acc += cellMax[g];
                if (uGen <= acc || g == GEN_COUNT - 1) { gen = g; break; }
            }
            double r = radius(gen, hash01(st.seed, gx, gz, 10 * i + 1));
            if (r < minRFilter) continue;
            if (!checkLand && gen != GEN_VALLEY_POOL && r < CHAIN_R_MIN) continue;
            double u = hash01(st.seed, gx, gz, 10 * i + 2);
            double v = hash01(st.seed, gx, gz, 10 * i + 3);
            double dPt = (1.0 - u) * (1.0 - v) * c00[gen]
                + u * (1.0 - v) * c10[gen]
                + (1.0 - u) * v * c01[gen]
                + u * v * c11[gen];
            double acceptProb = dPt / Math.max(1e-6, cellMax[gen]);
            if (acceptProb <= 0.0 || hash01(st.seed, gx, gz, 10 * i + 9) >= acceptProb) continue;
            double cx = (gx + u) * CELL;
            double cz = (gz + v) * CELL;
            if (checkLand && MacroTerrain.height(cx, cz) < SEA + 2) continue;
            if (MacroClimate.geoLatitudeDeg(cz) > 71.0) {
                double tSumPt = MacroClimate.summerTemp(cx, cz, Math.max(SEA, MacroTerrain.heightMacro(cx, cz)));
                if (tSumPt <= 2.2) continue;
            }
            if (gen == GEN_VALLEY_POOL) {
                // 融合下坡沉底与谷底尺度（±24m / ±12..16m）陡坡/凸脊预筛（全 4m 格网对齐复用缓存，单次淘汰 >90% 山坡无效候选）
                double sx0 = Math.rint(cx * 0.25) * 4.0, sz0 = Math.rint(cz * 0.25) * 4.0;
                double h0 = MacroTerrain.heightMacro(sx0, sz0);
                if (h0 < SEA + 6.0 || h0 > 265.0) continue;
                if (h0 > 235.0 && MacroClimate.lgmGlacierMassBalance(sx0, sz0, h0) >= 0.0) continue;
                double hE24 = MacroTerrain.heightMacro(sx0 + 24.0, sz0);
                double hW24 = MacroTerrain.heightMacro(sx0 - 24.0, sz0);
                double hS24 = MacroTerrain.heightMacro(sx0, sz0 + 24.0);
                double hN24 = MacroTerrain.heightMacro(sx0, sz0 - 24.0);
                double gxS = hE24 - hW24, gzS = hS24 - hN24;
                double gLen = hypotFast(gxS, gzS);
                if (gLen > 20.0) continue; // 陡壁斜坡（>22°），单步下移不可能落入平缓凹谷底
                boolean moved = false;
                if (gLen > 1e-4) {
                    double xMin = gx * (double) CELL + 4.0, xMax = (gx + 1) * (double) CELL - 4.0;
                    double zMin = gz * (double) CELL + 4.0, zMax = (gz + 1) * (double) CELL - 4.0;
                    double nx = Math.max(xMin, Math.min(xMax, cx - (gxS / gLen) * 24.0));
                    double nz = Math.max(zMin, Math.min(zMax, cz - (gzS / gLen) * 24.0));
                    double nx4 = Math.rint(nx * 0.25) * 4.0, nz4 = Math.rint(nz * 0.25) * 4.0;
                    double h1 = MacroTerrain.heightMacro(nx4, nz4);
                    if (h1 < h0 - 0.15 && h1 >= SEA + 6.0) {
                        cx = nx; cz = nz;
                        sx0 = nx4; sz0 = nz4;
                        h0 = h1;
                        moved = true;
                    }
                }
                if (h0 < SEA + 6.0 || h0 > 255.0) continue;
                if (h0 > 230.0 && MacroClimate.lgmGlacierMassBalance(sx0, sz0, h0) >= 0.0) continue;
                double dr = Math.max(12.0, Math.rint(1.1 * r * 0.25) * 4.0);
                double hE, hW, hS, hN;
                if (!moved && dr >= 20.0) {
                    hE = hE24; hW = hW24; hS = hS24; hN = hN24;
                } else {
                    hE = MacroTerrain.heightMacro(sx0 + dr, sz0);
                    hW = MacroTerrain.heightMacro(sx0 - dr, sz0);
                    hS = MacroTerrain.heightMacro(sx0, sz0 + dr);
                    hN = MacroTerrain.heightMacro(sx0, sz0 - dr);
                }
                double loM = Math.min(Math.min(hE, hW), Math.min(hS, hN));
                double hiM = Math.max(Math.max(hE, hW), Math.max(hS, hN));
                double avgM = 0.25 * (hE + hW + hS + hN);
                double scale = dr / Math.max(4.0, 1.1 * r);
                if (hiM - loM > (1.2 * rimTol(r, GEN_VALLEY_POOL) + 1.4) * scale
                        || h0 > loM + (1.2 * centerTol(r, GEN_VALLEY_POOL) + 1.4) * scale
                        || h0 > avgM + 0.45) {
                    continue;
                }
            } else if (gen == GEN_RIFT || r >= 10.0) {
                double[] settled = downhillSettle(gx, gz, cx, cz, r, gen);
                cx = settled[0];
                cz = settled[1];
            }

            double uEx = hash01(st.seed, gx, gz, 10 * i + 4);
            double uAng = hash01(st.seed, gx, gz, 10 * i + 5);
            double uJit = hash01(st.seed, gx, gz, 10 * i + 7);
            double ratio, ang, angJit, ampScale;
            if (gen == GEN_GLACIAL_SHIELD) {
                ratio = 1.4 + 1.8 * uEx;
                ang = Double.NaN;
                angJit = 0.56 * (uJit - 0.5);
                ampScale = 0.15;
            } else if (gen == GEN_GLACIAL_MORAINE) {
                ratio = 1.0 + 0.7 * uEx;
                ang = Math.PI * uAng;
                angJit = 0.0;
                ampScale = 0.12;
            } else if (gen == GEN_THERMOKARST) {
                ratio = 1.0 + 0.55 * uEx;
                ang = Double.NaN;
                angJit = 0.36 * (uJit - 0.5);
                ampScale = 0.07;
            } else if (gen == GEN_ALLUVIAL) {
                ratio = 1.1 + 1.1 * uEx;
                ang = Math.PI * uAng;
                angJit = 0.0;
                ampScale = 0.10;
            } else if (gen == GEN_RIFT) {
                ratio = 2.0 + 2.2 * uEx;
                ang = Double.NaN;
                angJit = 0.28 * (uJit - 0.5);
                ampScale = 0.09;
            } else if (gen == GEN_VALLEY_POOL) {
                ratio = 1.05 + 0.65 * uEx;
                ang = Math.PI * uAng;
                angJit = 0.0;
                ampScale = 0.11;
            } else {
                ratio = 1.0 + 0.85 * uEx;
                ang = Math.PI * uAng;
                angJit = 0.0;
                ampScale = 0.11;
            }
            double[] q = shapeOf(st.seed, gx, gz, 1_000_000L + i, cx, cz, r, ratio, ang, angJit, ampScale, gen);
            if (!checkLand && !canJoinPond(q)) continue;
            out.add(q);
        }
    }

    /** 幂律半径 N(>r) ∝ r⁻²（按成因物理上限裁剪）；超上限返回 −1。 */
    private static double radius(byte gen, double u) {
        double rMin = gen == GEN_VALLEY_POOL ? 4.2
            : (gen == GEN_RIFT ? 5.0 : (gen == GEN_KARST ? 4.0 : (gen == GEN_ALLUVIAL ? 3.5 : R_MIN)));
        double rMax = gen == GEN_GLACIAL_SHIELD ? 92.0
            : gen == GEN_RIFT ? 88.0
            : gen == GEN_ALLUVIAL ? 48.0
            : gen == GEN_GLACIAL_MORAINE ? 38.0
            : gen == GEN_KARST ? 36.0
            : gen == GEN_VALLEY_POOL ? 14.0
            : 24.0;
        double r = rMin / Math.sqrt(Math.max(1e-9, u));
        return r > rMax ? -1 : r;
    }

    /** 对活跃裂谷、山谷水潭及中大型湖泊候选在宏观解析面上沿最陡下坡沉底（严格钳在单元内部，防跨格裁剪）。 */
    private static double[] downhillSettle(int gx, int gz, double cx, double cz, double r, byte gen) {
        double xMin = gx * (double) CELL + 4.0, xMax = (gx + 1) * (double) CELL - 4.0;
        double zMin = gz * (double) CELL + 4.0, zMax = (gz + 1) * (double) CELL - 4.0;
        double ds = gen == GEN_VALLEY_POOL ? 24.0 : Math.max(20.0, Math.min(64.0, 1.4 * r));
        double sx = gen == GEN_VALLEY_POOL ? Math.rint(cx * 0.25) * 4.0 : cx;
        double sz = gen == GEN_VALLEY_POOL ? Math.rint(cz * 0.25) * 4.0 : cz;
        double h0 = MacroTerrain.heightMacro(sx, sz);
        double gxS = MacroTerrain.heightMacro(sx + ds, sz) - MacroTerrain.heightMacro(sx - ds, sz);
        double gzS = MacroTerrain.heightMacro(sx, sz + ds) - MacroTerrain.heightMacro(sx, sz - ds);
        double gLen = hypotFast(gxS, gzS);
        if (gLen <= 1e-4) return new double[]{cx, cz};
        double step = Math.min(36.0, gen == GEN_RIFT ? Math.max(20.0, 0.95 * r)
            : (gen == GEN_VALLEY_POOL ? 24.0 : 0.85 * r));
        double nx = Math.max(xMin, Math.min(xMax, cx - (gxS / gLen) * step));
        double nz = Math.max(zMin, Math.min(zMax, cz - (gzS / gLen) * step));
        double h1 = gen == GEN_VALLEY_POOL
            ? MacroTerrain.heightMacro(Math.rint(nx * 0.25) * 4.0, Math.rint(nz * 0.25) * 4.0)
            : MacroTerrain.heightMacro(nx, nz);
        if (h1 < h0 - 0.15 && h1 >= SEA + 0.5) {
            return new double[]{nx, nz};
        }
        return new double[]{cx, cz};
    }

    private static final ThreadLocal<double[]> WB_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    /**
     * Fu–Budyko 区域水分盈余比（降水+汇流净补给 / 开阔水面蒸发）。
     */
    static double budykoSurplusRatio(double cx, double cz, double r) {
        double[] wb = WB_SCRATCH.get();
        double hClim = MacroTerrain.heightMacro(Math.rint(cx * 0.25) * 4.0, Math.rint(cz * 0.25) * 4.0);
        MacroClimate.waterBalanceMmInto(cx, cz, hClim, wb);
        double catchExtra = 0.35 + 0.55 * sstep((r - 8.0) / 16.0);
        double qDirectMm = wb[0] + catchExtra * wb[2];
        double eOpenMm = Math.max(60.0, MacroClimate.PAN_EVAP_K * wb[1]);
        return qDirectMm / eOpenMm;
    }

    /** 有出流溪的概率：按成因区分地表开放出流与地下伏流/渗流门槛，并由 Budyko 盈余与最低降水双门控。 */
    static double pOut(double r, double cx, double cz) {
        return pOut(r, cx, cz, GEN_GLACIAL_SHIELD);
    }

    static double pOut(double r, double cx, double cz, byte gen) {
        double pClim = MacroClimate.precipitation(cx, cz);
        if (pClim < 0.14) return 0.0;
        double surplus = budykoSurplusRatio(cx, cz, r);
        if (surplus <= 0.85) return 0.0;
        double surplusW = sstep((surplus - 0.85) / 0.65);
        double precipW = sstep((pClim - 0.14) / 0.12);
        if (gen == GEN_VALLEY_POOL) {
            // 山谷小水潭严守 Budyko 水量平衡：湿润带高概率起出流溪形成串珠潭，半干旱/旱谷自然保留为终端渗流潭
            return 0.90 * sstep((surplus - 0.85) / 0.40) * sstep((pClim - 0.16) / 0.14);
        }
        if (gen == GEN_KARST) {
            // 喀斯特以地下落水洞/伏流排泄为主，仅极端湿润的大岩溶坡立谷偶发溢流
            return 0.25 * sstep((r - 20.0) / 14.0) * sstep((surplus - 1.35) / 0.70) * precipW;
        }
        if (gen == GEN_GLACIAL_MORAINE || gen == GEN_THERMOKARST) {
            // 冰碛锅穴与热喀斯特浅湖以浅层渗流/封闭为主，较大盆地在湿润带才起地表出流溪
            return 0.70 * sstep((r - 8.0) / 6.0) * surplusW * precipW;
        }
        // 冰蚀盾地、活跃裂谷与冲积背沼湖：开放型 r=5..11 过渡到高比例地表出流
        return sstep((r - 5.0) / 6.0) * surplusW * precipW;
    }

    /** 出流溪沿程湖泊蒸发损耗分数 ∈ [0, 0.85]。 */
    static double chainEvapLossFraction(double cx, double cz, double r) {
        double ratio = budykoSurplusRatio(cx, cz, r);
        return Math.max(0.0, Math.min(0.85, 1.0 / Math.max(1.0, ratio)));
    }

    private static boolean preHydroCardinalMountainOk(double[] q) {
        double[] p = PT2_SCRATCH.get();
        for (int k = 0; k < RIM_N; k += 4) {
            rawPoint(q, 1.1, 2.0 * Math.PI * k / RIM_N, p);
            double hPre = MacroHydro.preHydroHeight(p[0], p[1]);
            if (hPre >= 96.0 && Relief.pondMountainDrainOrReject(p[0], p[1], hPre, MTN_DRAIN_MAX, MTN_LIFT_MAX) < 0.0) {
                return false;
            }
        }
        return true;
    }

    /** 出口：Stage-2 基准面上湖岸（ρ=1.15，8 粗测 + 2 邻角精修至 15°）最低的方向，{湖内 ρ=0.9 点[, pondLevel], 湖岸外 ρ=1.15 溢出点}。 */
    static double[][] outletStart(double[] q) {
        return outletStart(q, Double.NaN);
    }

    static double[][] outletStart(double[] q, double pondLevel) {
        double[] p = PT2_SCRATCH.get();
        double best = Double.MAX_VALUE, bt0 = 0;
        for (int k = 0; k < 8; k++) {
            double th = 2 * Math.PI * k / 8.0;
            rawPoint(q, 1.15, th, p);
            double h = siteSurf(p[0], p[1]);
            if (h < best) { best = h; bt0 = th; }
        }
        double bt = bt0, fineStep = 2 * Math.PI / RIM_N;
        for (int s = -1; s <= 1; s += 2) {
            double th = bt0 + s * fineStep;
            rawPoint(q, 1.15, th, p);
            double h = siteSurf(p[0], p[1]);
            if (h < best) { best = h; bt = th; }
        }
        double[] pInTmp = new double[2], pOut = new double[2];
        rawPoint(q, 0.9, bt, pInTmp);
        rawPoint(q, 1.15, bt, pOut);
        double[] pIn = Double.isFinite(pondLevel)
            ? new double[]{pInTmp[0], pInTmp[1], pondLevel}
            : pInTmp;
        return new double[][]{pIn, pOut};
    }

    static void rimPointToward(double[] q, double rho, double x, double z, double[] out) {
        double ang = ensureAng(q);
        double c = Math.cos(ang), s = Math.sin(ang);
        double dx = x - q[I_X], dz = z - q[I_Z];
        double ex = q[I_EX];
        double u = (dx * c + dz * s) / ex, v = (-dx * s + dz * c) * ex;
        rawPoint(q, rho, Math.atan2(v, u), out);
    }

    private static void rawPoint(double[] q, double rho, double th, double[] out) {
        double f = 1;
        for (int k = 0; k < HARM; k++) f += q[I_AMP + k] * Math.cos((k + 2) * th + q[I_PH + k]);
        double rr = rho * q[I_R] * f;
        double ex = q[I_EX];
        double u = rr * Math.cos(th) * ex, v = rr * Math.sin(th) / ex;
        double ang = ensureAng(q);
        double c = Math.cos(ang), s = Math.sin(ang);
        out[0] = q[I_X] + u * c - v * s;
        out[1] = q[I_Z] + u * s + v * c;
    }

    /** 宏观面预筛（与 site 同口径）：明显不会成湖的候选不撒出口溪（省追踪）。 */
    static boolean macroOk(double[] q) {
        double r = q[I_R];
        byte gen = (byte) Math.round(q[I_GEN]);
        double tol = 1.2 * rimTol(r, gen) + 2;
        double hc0 = MacroTerrain.height(q[I_X], q[I_Z]), cTolM = 1.2 * centerTol(r, gen) + 2;
        if (Relief.pondMountainDrainOrReject(q[I_X], q[I_Z], hc0, MTN_DRAIN_MAX, MTN_LIFT_MAX) < 0.0) return false;
        double mlo = Double.MAX_VALUE, mhi = -Double.MAX_VALUE;
        double[] p = PT2_SCRATCH.get();
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < RIM_N; k++) {
                if ((pass == 0) != ((k & 3) == 0)) continue;
                rawPoint(q, 1.1, 2 * Math.PI * k / RIM_N, p);
                double h = MacroTerrain.height(p[0], p[1]);
                mlo = Math.min(mlo, h); mhi = Math.max(mhi, h);
                if (mhi - mlo > tol || hc0 > mlo + cTolM) return false;
            }
        }
        // 0090 破火山口内（1.3 倍口径内）不选址：放到廉价高度筛查之后，避免淘汰候选反复触发火山表查询
        double[] ca = MacroTerrain.calderaAt(q[I_X], q[I_Z]);
        if (ca != null && ca[1] < 1.3 + q[I_R] / Math.max(1, MacroTerrain.CAL_RC * ca[4])) return false;
        return true;
    }

    private static double[] shapeOf(long seedVal, int gx, int gz, long tag, double cx, double cz,
                                    double r, double ratio, double ang, double angJit, double ampScale, byte gen) {
        double[] q = new double[RAW_N];
        q[I_X] = cx; q[I_Z] = cz; q[I_R] = r;
        double cap = Math.pow(REACH_MAX / (LOBE * r), 2);                 // 外廓 ≤ REACH_MAX
        q[I_EX] = Math.sqrt(Math.max(1, Math.min(ratio, cap)));
        q[I_ANG] = ang;
        q[I_ANG_JIT] = angJit;
        q[I_GEN] = gen;
        for (int k = 0; k < HARM; k++) {
            q[I_AMP + k] = ampScale / Math.pow(k + 1, 0.8) * hash01(seedVal, gx, gz, tag * 31 + 101 + k);
            q[I_PH + k] = 2 * Math.PI * hash01(seedVal, gx, gz, tag * 31 + 201 + k);
        }
        q[I_OUT] = hash01(seedVal, gx, gz, tag * 31 + 301) < pOut(r, cx, cz, gen) ? 1 : 0;
        return q;
    }

    /** 单元总成因密度权重上界（共享格网四角点极大值，供 TRIES 候选预算与双线性采样共用）。 */
    static double climate(int gx, int gz) {
        return cellProvinceDensities(STATE, gx, gz, new double[GEN_COUNT]);
    }

    private static double[] cornerDensities(State st, int vx, int vz) {
        long key = com.wegener.util.HashKeys.of(vx, vz);
        double[] d = st.corners.get(key);
        if (d != null) return d;
        double[] calc = new double[GEN_COUNT];
        pointProvinceDensities(st.seed, vx * (double) CELL, vz * (double) CELL, calc);
        boolean nonZero = false;
        for (int g = 0; g < GEN_COUNT; g++) {
            if (calc[g] > 0.0) { nonZero = true; break; }
        }
        double[] res = nonZero ? calc : ZERO_DENS;
        if (st.corners.size() > CORNER_CACHE_MAX) st.corners.clear();
        double[] prev = st.corners.putIfAbsent(key, res);
        return prev != null ? prev : res;
    }

    private static double cellProvinceDensities(State st, int gx, int gz, double[] out6) {
        double[] c00 = cornerDensities(st, gx, gz);
        double[] c10 = cornerDensities(st, gx + 1, gz);
        double[] c01 = cornerDensities(st, gx, gz + 1);
        double[] c11 = cornerDensities(st, gx + 1, gz + 1);
        double sum = 0.0;
        for (int g = 0; g < GEN_COUNT; g++) {
            double mx = Math.max(Math.max(c00[g], c10[g]), Math.max(c01[g], c11[g]));
            out6[g] = mx;
            sum += mx;
        }
        return sum;
    }

    /** 单点 6 大地质-气候-水文成因省物理密度权重。 */
    static void pointProvinceDensities(long seed, double x, double z, double[] out6) {
        java.util.Arrays.fill(out6, 0.0);
        double hM = MacroTerrain.heightMacro(x, z);
        if (hM < SEA - 12.0) return;
        double p = MacroClimate.precipitation(x, z);
        if (p < 0.08) return;
        double hClim = Math.max(SEA, hM);
        double[] wb = WB_SCRATCH.get();
        MacroClimate.waterBalanceMmInto(x, z, hClim, wb);
        double t = wb[3];
        double eOpenMm = Math.max(60.0, MacroClimate.PAN_EVAP_K * wb[1]);
        double wet = sstep((wb[0] / eOpenMm - 0.35) / 0.85) * sstep((p - 0.08) / 0.12);
        if (wet <= 1e-4) return;

        double tSum = MacroClimate.summerTemp(x, z, hClim);
        double iceFreeSummer = sstep((tSum - 2.2) / 4.5);   // 常年封冻极地冰盖核心区平滑退化至 0

        double[] tg = MacroTerrain.geology(x, z);
        double[] geo = com.wegener.terrain.Geology.fromGeology(tg, p, t);
        double mtn = tg[0], crat = tg[1], br = tg[5], rift = tg[14];

        double permafrostWindow = sstep((-0.5 - t) / 4.0) * (1.0 - sstep((-15.0 - t) / 6.0)) * sstep((tSum - 2.2) / 4.5);

        // 统一归口 LGM 质量平衡（含大陆冰盖 ~2.1 km 穹隆抬升反馈 Δh=96 格 ≈ 2110m，对应劳伦泰/芬诺斯坎底亚冰盖）+ 512m/128m 守恒冰通量 Q_ice
        double pIceW = sstep((p - 0.16) / 0.20);
        double lgmSheet = 0.0;
        if (pIceW > 0.0 && mtn < 56.0 && (iceFreeSummer > 0.0 || permafrostWindow > 0.0)) {
            double lgmBalBare = MacroClimate.lgmGlacierMassBalance(x, z, hClim);
            double lgmBalDome = MacroClimate.lgmGlacierMassBalance(x, z, hClim + 96.0);
            double sig = Math.max(sstep((lgmBalBare + 220.0) / 520.0), sstep((lgmBalDome + 420.0) / 720.0));
            if (sig < 1.0) {
                double qIce512 = MacroHydro.iceFluxAt(x, z);
                sig = Math.max(sig, sstep(qIce512 / 1.8));
            }
            if (sig < 1.0 && mtn >= 22.0 && t < 6.0 && lgmBalBare > -1600.0) {
                double qIce128 = MountainFastScape.macroIceFluxAt(x, z);
                sig = Math.max(sig, sstep(qIce128 / 35.0));
            }
            lgmSheet = sig * pIceW;
        }
        double wSed = geo[com.wegener.terrain.Geology.SED];
        double wBase = geo[com.wegener.terrain.Geology.BASEMENT];
        double wVolc = geo[com.wegener.terrain.Geology.VOLC];
        double wCarb = geo[com.wegener.terrain.Geology.CARBONATE];
        double uUp = geo[com.wegener.terrain.Geology.U];

        double marginBand = sstep((lgmSheet - 0.08) / 0.25) * (1.0 - 0.55 * sstep((lgmSheet - 0.72) / 0.28));

        // 区域性湖群包络（破除全陆均匀撒点：盾地湖群、冰碛带、热喀斯特湖群呈真实空间集聚；仅当气候/冰盖门控非零时求 fbm）
        double shieldCluster = 0.25;
        if (lgmSheet > 1e-4 && iceFreeSummer > 1e-4) {
            double shieldN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x51E1DL, x, z, 1800.0, 2, 0.5);
            shieldCluster += 1.15 * sstep((shieldN - 0.34) / 0.38);
        }
        double moraineCluster = 0.20;
        if (marginBand > 1e-4 && iceFreeSummer > 1e-4) {
            double moraineN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x40A1E1L, x, z, 1500.0, 2, 0.5);
            moraineCluster += 1.15 * sstep((moraineN - 0.35) / 0.38);
        }
        double thermoCluster = 0.20;
        if (permafrostWindow > 1e-4) {
            double thermoN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x74E201L, x, z, 1400.0, 2, 0.5);
            thermoCluster += 1.25 * sstep((thermoN - 0.36) / 0.38);
        }

        // 1) 冰蚀结晶盾地湖（加拿大盾地/芬兰模式：限中低起伏基底盾地 mtn<56，高山交由 Cirques/PiedmontLakes）
        out6[GEN_GLACIAL_SHIELD] = wet * iceFreeSummer * lgmSheet
            * sstep((Math.max(wBase, 0.85 * crat) - 0.28) / 0.40)
            * (1.0 - sstep((mtn - 32.0) / 24.0))
            * shieldCluster * 1.85;

        // 2) LGM 冰缘冰碛/锅穴湖
        out6[GEN_GLACIAL_MORAINE] = wet * iceFreeSummer * marginBand
            * sstep((wSed - 0.20) / 0.40)
            * (1.0 - sstep((mtn - 25.0) / 30.0))
            * moraineCluster * 1.35;

        // 3) 未冰川化多年冻土热喀斯特浅湖（平坦冷沉积低地 + 夏季融冻层，极地干冷冰盖区归零）
        out6[GEN_THERMOKARST] = wet * permafrostWindow
            * (1.0 - 0.75 * sstep((lgmSheet - 0.35) / 0.45))
            * sstep((wSed - 0.20) / 0.35)
            * (1.0 - sstep((mtn - 12.0) / 18.0))
            * (1.0 - sstep((hM - 98.0) / 22.0))
            * thermoCluster * 0.90;

        // 4) 冲积泛滥平原/三角洲背沼湖
        out6[GEN_ALLUVIAL] = wet * iceFreeSummer
            * sstep((wSed - 0.20) / 0.35)
            * (1.0 - sstep((mtn - 14.0) / 18.0))
            * (1.0 - sstep((hM - 100.0) / 22.0))
            * 0.90;

        // 5) 真活跃裂谷 / 盆岭地堑深湖（严禁使用无距离约束的 tg[8]==5 与古缝合线 tg[18]；限伸展谷地 mtn<57，排除高造山挤压带）
        double brGrabenSig = (Math.round(tg[8]) == 5 && tg[7] < 2600.0 && br < 14.0) ? extensionalTroughSignal(x, z, hM) : 0.0;
        double riftSig = Math.max(sstep((rift - 3.0) / 14.0), brGrabenSig);
        out6[GEN_RIFT] = wet * iceFreeSummer * riftSig * (1.0 - sstep((mtn - 35.0) / 22.0)) * 1.15;

        // 6) 温暖湿润碳酸盐岩喀斯特溶蚀湖/坡立谷（统一承接含水喀斯特溶潭）
        out6[GEN_KARST] = wet * iceFreeSummer
            * sstep((wCarb - 0.28) / 0.24)
            * (1.0 - sstep((wVolc - 0.20) / 0.18))
            * (1.0 - sstep((uUp - 85.0) / 30.0))
            * sstep((t - 3.5) / 6.5)
            * sstep((p - 0.30) / 0.20)
            * 1.20;

        // 7) 丘陵与中山凹谷小水潭（仅限真山地/丘陵 mtn>=10；古冰川高山于 185..230 退让给冰斗湖，暖湿无冰川高山平滑延展至 ~255 且严守凹谷底校验）
        double vpHill = sstep((mtn - 10.0) / 16.0);
        double vpAlt;
        if (hM <= 185.0) {
            vpAlt = 1.0;
        } else {
            double lgmB = MacroClimate.lgmGlacierMassBalance(x, z, hClim);
            double glacW = sstep((lgmB + 600.0) / 900.0);
            double glacAlt = 1.0 - sstep((hM - 185.0) / 45.0);
            double warmAlt = 1.0 - sstep((hM - 220.0) / 35.0);
            vpAlt = warmAlt + (glacAlt - warmAlt) * glacW;
        }
        double vpShieldDamp = 1.0 - 0.55 * sstep((out6[GEN_GLACIAL_SHIELD] - 0.30) / 0.60);
        out6[GEN_VALLEY_POOL] = wet * iceFreeSummer * sstep((p - 0.14) / 0.16)
            * vpHill * vpAlt * vpShieldDamp * 0.20;
    }

    /** 判别伸展带（e1<2600）地堑槽谷特征（须呈两侧高、中间低的 U/地堑横截面，排斥地垒山脊）。 */
    private static double extensionalTroughSignal(double x, double z, double h0) {
        final double d = 280.0;
        double hE = MacroTerrain.heightMacro(x + d, z), hW = MacroTerrain.heightMacro(x - d, z);
        double hS = MacroTerrain.heightMacro(x, z + d), hN = MacroTerrain.heightMacro(x, z - d);
        double dipX = 0.5 * (hE + hW) - h0;
        double dipZ = 0.5 * (hS + hN) - h0;
        double maxDip = Math.max(dipX, dipZ);
        return 0.70 * sstep((maxDip - 6.0) / 14.0);
    }

    static double coldness(int gx, int gz) {
        return sstep((8.5 - MacroClimate.temperature((gx + 0.5) * CELL, (gz + 0.5) * CELL)) / 10);
    }

    /** 区域冰流方向（由地形下坡梯度 + 守恒冰通量 Q_ice 输运梯度 + LGM 冰帽物质平衡梯度共同驱动）。 */
    static double iceFlow(double x, double z) {
        double dx = (MacroTerrain.heightMacro(x - 768, z) - MacroTerrain.heightMacro(x + 768, z))
            + 14.0 * (MacroHydro.iceFluxAt(x + 512, z) - MacroHydro.iceFluxAt(x - 512, z))
            + 0.06 * (MacroClimate.lgmGlacierMassBalance(x - 512, z, 64.0) - MacroClimate.lgmGlacierMassBalance(x + 512, z, 64.0));
        double dz = (MacroTerrain.heightMacro(x, z - 768) - MacroTerrain.heightMacro(x, z + 768))
            + 14.0 * (MacroHydro.iceFluxAt(x, z + 512) - MacroHydro.iceFluxAt(x, z - 512))
            + 0.06 * (MacroClimate.lgmGlacierMassBalance(x, z - 512, 64.0) - MacroClimate.lgmGlacierMassBalance(x, z + 512, 64.0));
        if (Math.abs(dx) < 1e-6 && Math.abs(dz) < 1e-6) return 0.0;
        return Math.atan2(dz, dx);
    }

    /** 裂谷/地堑长轴走向角（沿宏观谷底最小曲率特征方向对齐，零水平谷壁斜穿）。 */
    static double riftStrike(double x, double z) {
        final double d = 192.0;
        double h0 = MacroTerrain.heightMacro(x, z);
        double hE = MacroTerrain.heightMacro(x + d, z), hW = MacroTerrain.heightMacro(x - d, z);
        double hS = MacroTerrain.heightMacro(x, z + d), hN = MacroTerrain.heightMacro(x, z - d);
        double hNE = MacroTerrain.heightMacro(x + d, z + d), hNW = MacroTerrain.heightMacro(x - d, z + d);
        double hSE = MacroTerrain.heightMacro(x + d, z - d), hSW = MacroTerrain.heightMacro(x - d, z - d);
        double dxx = hE + hW - 2.0 * h0;
        double dzz = hS + hN - 2.0 * h0;
        double dxz = 0.25 * (hNE - hNW - hSE + hSW);
        double diff = 0.5 * (dxx - dzz);
        if (diff * diff + dxz * dxz > 1e-4) {
            return 0.5 * Math.atan2(-dxz, -diff);
        }
        double gx = hE - hW, gz = hS - hN;
        if (gx * gx + gz * gz > 1e-6) {
            return Math.atan2(-gx, gz);
        }
        return 0.0;
    }

    private static double dirBound(double[] q, double dx, double dz, double d) {
        double maxF = 1.0 + q[I_AMP] + q[I_AMP + 1] + q[I_AMP + 2]
            + q[I_AMP + 3] + q[I_AMP + 4] + q[I_AMP + 5];
        if (d < 1e-6) return 1.15 * q[I_R] * maxF * q[I_EX];
        double ang = ensureAng(q);
        double c = Math.cos(ang), s = Math.sin(ang);
        double lx = (dx * c + dz * s) / d;
        double lz = (-dx * s + dz * c) / d;
        double ex = q[I_EX];
        return 1.15 * q[I_R] * maxF / hypotFast(lx / ex, lz * ex);
    }

    /** 与通过宏观预筛 macroOk 的更大候选（半径大者优先，同半径按单元序、编号）外廓相交 → 让位（±2 环按 maxBaseReach + rq + 4 > 256 门控）。只看纯地形缓存 macroOk → 无递归/水文依赖，避免山地失效巨候选空占谷地小湖位。 */
    static boolean overlapsBigger(State st, int gx, int gz, int i, double[] q) {
        double rq = reach(q);
        for (int ring = 0; ring <= 2; ring++) {
            boolean outer = ring == 2;
            for (int dz = -ring; dz <= ring; dz++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int ox = gx + dx, oz = gz + dz;
                    double cdx = 0.0, cdz = 0.0;
                    if (outer) {
                        cdx = cellAxisDist(q[I_X], ox);
                        cdz = cellAxisDist(q[I_Z], oz);
                        if (cdx >= rq + REACH_MAX + 4.0 || cdz >= rq + REACH_MAX + 4.0) continue;
                    }
                    RawCell rc = rawCell(st, ox, oz);
                    double[][] other = rc.q;
                    if (other.length == 0) continue;
                    if (q[I_X] + rq + 4.0 < rc.minBaseX || q[I_X] - rq - 4.0 > rc.maxBaseX
                            || q[I_Z] + rq + 4.0 < rc.minBaseZ || q[I_Z] - rq - 4.0 > rc.maxBaseZ) continue;
                    double outerLim = rc.maxBaseReach + rq + 4.0;
                    if (outer && (outerLim <= CELL || cdx * cdx + cdz * cdz >= outerLim * outerLim)) continue;
                    boolean earlierCell = oz < gz || (oz == gz && ox < gx), same = ox == gx && oz == gz;
                    double[] baseR = rc.baseReach;
                    for (int j = 0; j < other.length; j++) {
                        if (same && j == i) continue;
                        double[] o = other[j];
                        boolean wins = o[I_R] > q[I_R] || (o[I_R] == q[I_R] && (earlierCell || (same && j < i)));
                        if (!wins) continue;
                        double dxo = o[I_X] - q[I_X], dzo = o[I_Z] - q[I_Z], limO = rq + baseR[j] + 4;
                        double d2 = dxo * dxo + dzo * dzo;
                        if (d2 < limO * limO) {
                            double d = Math.sqrt(d2);
                            if (d < dirBound(o, dxo, dzo, d) + dirBound(q, dxo, dzo, d) + 4.0
                                    && macroOk(st, rc, ox, oz, j)) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean nonHydroHostOk(double cx, double cz, byte gen) {
        if (gen == GEN_RIFT) {
            double[] tg = MacroTerrain.geology(cx, cz);
            if (tg[0] >= 48.0) return false;
            if (tg[14] < 2.5) {
                double hM = MacroTerrain.heightMacro(cx, cz);
                if (!(Math.round(tg[8]) == 5 && tg[7] < 2600.0 && tg[5] < 14.0 && extensionalTroughSignal(cx, cz, hM) > 0.12)) {
                    return false;
                }
            }
            return true;
        }
        if (gen == GEN_GLACIAL_SHIELD) {
            return MacroTerrain.geology(cx, cz)[0] < 48.0;
        }
        if (gen == GEN_KARST) {
            double hM = MacroTerrain.heightMacro(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            double t = MacroClimate.temperatureAtHeight(cx, cz, Math.max(SEA, hM));
            if (t < 3.5 || p < 0.30) return false;
            double[] tg = MacroTerrain.geology(cx, cz);
            double[] geo = com.wegener.terrain.Geology.fromGeology(tg, p, t);
            return !(geo[com.wegener.terrain.Geology.CARBONATE] < 0.28 || geo[com.wegener.terrain.Geology.VOLC] >= 0.35
                    || geo[com.wegener.terrain.Geology.U] >= 100.0);
        }
        if (gen == GEN_THERMOKARST) {
            double hM = MacroTerrain.heightMacro(cx, cz);
            double t = MacroClimate.temperatureAtHeight(cx, cz, Math.max(SEA, hM));
            double tSum = MacroClimate.summerTemp(cx, cz, Math.max(SEA, hM));
            return !(t >= -0.5 || tSum <= 1.2 || MacroTerrain.geology(cx, cz)[0] >= 20.0);
        }
        if (gen == GEN_VALLEY_POOL) {
            double hM = MacroTerrain.heightMacro(cx, cz);
            if (hM < SEA + 6.0 || hM > 255.0 || MacroTerrain.geology(cx, cz)[0] < 10.0) return false;
            return hM <= 230.0 || MacroClimate.lgmGlacierMassBalance(cx, cz, hM) < 0.0;
        }
        return true;
    }

    /** 选址（只看地形与成因宿主契约，不看小溪）：通过则返回基础湖面，否则 NaN。 */
    private static double siteLevel(double[] q, double cx, double cz, byte gen) {
        double r = q[I_R];
        // 无损早筛前置：先验中心与湖岸 24 点 siteSurf 洼地/凹度几何，淘汰 ~90% 山坡/凸丘后再查 MacroHydro 与 GreatMarshes 24 点避让
        double hc = siteSurf(cx, cz);
        if (hc < SEA + 3) return Double.NaN;
        if (gen == GEN_ALLUVIAL && hc >= 122.0) return Double.NaN;
        if (gen == GEN_THERMOKARST && hc >= 122.0) return Double.NaN;
        double drainC = Relief.pondMountainDrainOrReject(cx, cz, hc, MTN_DRAIN_MAX, MTN_LIFT_MAX);
        if (drainC < 0.0) return Double.NaN;
        double mtnDamp = sstep((drainC - 14.0) / 12.0);
        double rTol = rimTol(r, gen) * (1.0 - 0.20 * mtnDamp), cTol = centerTol(r, gen);
        double[] p = PT2_SCRATCH.get();
        double[] rx = new double[RIM_N], rz = new double[RIM_N];
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE, rimSum = 0.0;
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < RIM_N; k++) {
                if ((pass == 0) != ((k & 3) == 0)) continue;
                rawPoint(q, 1.1, 2 * Math.PI * k / RIM_N, p);
                rx[k] = p[0]; rz[k] = p[1];
                double h = siteSurf(rx[k], rz[k]);
                if (h - 0.5 < SEA + 2) return Double.NaN;
                lo = Math.min(lo, h); hi = Math.max(hi, h);
                rimSum += h;
                if (hi - lo > rTol) return Double.NaN;                    // 湖岸起伏大 = 坡上，不是洼地
                if (hc > lo + cTol) return Double.NaN;                    // 湖心高出湖岸 = 凸丘，禁强挖
                if (pass == 0) {
                    if (Relief.pondMountainDrainOrReject(rx[k], rz[k], h, MTN_DRAIN_MAX, MTN_LIFT_MAX) < 0.0) return Double.NaN;
                }
            }
        }
        double rimAvg = rimSum / RIM_N;
        if (gen == GEN_RIFT && hc > rimAvg + 0.35) return Double.NaN;     // 裂谷湖严禁挂在地垒峰巅/高肩之上
        if (gen == GEN_VALLEY_POOL && hc > rimAvg + 0.05) return Double.NaN; // 山谷水潭严格限于真实凹谷底（排斥凸坡/山肩）

        if (MacroHydro.nearestRiverEdgeWithin(cx, cz, 10.0, true) < 8.0) return Double.NaN;
        if (gen == GEN_ALLUVIAL && MacroHydro.nearestRiverEdgeWithin(cx, cz, 240.0, true) > 220.0
                && MacroTerrain.heightMacro(cx, cz) > 72.0) {
            return Double.NaN;
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < RIM_N; k++) {
                if ((pass == 0) != ((k & 3) == 0)) continue;
                if (MacroHydro.hasChannel(rx[k], rz[k])
                        || MacroHydro.nearestRiverEdgeWithin(rx[k], rz[k], 10.0, true) < 8.0) return Double.NaN;
                if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx[k], rz[k]))) return Double.NaN;
                if (!Double.isNaN(GreatMarshes.rawWaterLevel(rx[k], rz[k]))) return Double.NaN;
            }
        }
        return lo - 0.5;
    }

    /**
     * 接出流并依预设地质成因省赋予物理湖盆深度参数（Stage-2 实岸校验，防山地悬空盆并保持 accepted/outletStart 零外围瓦片风暴）。
     */
    private static Pond buildPond(State st, RawCell rc, int gx, int gz, int idx, double[] q, double level) {
        double[] rp = PT2_SCRATCH.get();
        double surfLo = Double.MAX_VALUE;
        for (int k = 0; k < RIM_N; k++) {
            rawPoint(q, 1.1, 2.0 * Math.PI * k / RIM_N, rp);
            surfLo = Math.min(surfLo, surf(rp[0], rp[1]));
        }
        level = Math.min(level, surfLo - 0.5);
        if (level < SEA + 2) return null;
        double cx = q[I_X], cz = q[I_Z];
        if (Creeks.hasNonJoiningCreekCrossing(q, reach(q), level)) return null;
        double drainU = Relief.staticDrain(cx, cz, level);
        double mtnDamp = sstep((drainU - 8.0) / 14.0);
        byte genesis = (byte) Math.round(q[I_GEN]);
        double cap, baseD, kD;
        if (genesis == GEN_RIFT) {
            cap = 22.0 - 6.0 * mtnDamp;
            baseD = 4.5;
            kD = 0.36;
        } else if (genesis == GEN_KARST) {
            cap = 13.0 - 3.5 * mtnDamp;
            baseD = 3.0;
            kD = 0.22;
        } else if (genesis == GEN_GLACIAL_SHIELD) {
            cap = 15.0 - 4.0 * mtnDamp;
            baseD = 2.8;
            kD = 0.24;
        } else if (genesis == GEN_GLACIAL_MORAINE) {
            cap = 8.0 - 2.0 * mtnDamp;
            baseD = 2.0;
            kD = 0.16;
        } else if (genesis == GEN_THERMOKARST) {
            cap = 2.8;
            baseD = 1.2;
            kD = 0.06;
        } else if (genesis == GEN_VALLEY_POOL) {
            cap = 5.5 - 1.2 * mtnDamp;
            baseD = 1.8;
            kD = 0.16;
        } else {
            cap = 4.0;
            baseD = 1.4;
            kD = 0.08;
        }
        double depth = Math.min(cap, baseD + Math.max(0.02, kD - 0.05 * mtnDamp) * q[I_R]);
        return new Pond(st, rc, q, level, depth, genesis, gx, gz, idx);
    }

    private static boolean computeDrain(double[] q) {
        if (q[I_OUT] <= 0.5) return false;
        double cx = q[I_X], cz = q[I_Z];
        double[] st = outletStart(q)[0];
        for (Creeks.Creek c : Creeks.creeksOf(Math.floorDiv((int) Math.floor(cx), Creeks.CELL), Math.floorDiv((int) Math.floor(cz), Creeks.CELL))) {
            if (Math.abs(c.xs[0] - st[0]) > 1e-6 || Math.abs(c.zs[0] - st[1]) > 1e-6) continue;
            if (c.eff().length == 0) break;
            for (int j = 0; j < c.xs.length; j++) {
                if (rawRho(q, c.xs[j], c.zs[j]) >= 1) return true;
            }
            break;
        }
        return false;
    }

    // 0.6.0：按成因省差异化收紧岸差与中心凸度容差，严禁在普通坡/凸丘强挖浴缸
    private static double rimTol(double r, byte gen) {
        if (gen == GEN_ALLUVIAL || gen == GEN_THERMOKARST) return Math.min(4.5, 0.8 + 0.07 * r);
        if (gen == GEN_VALLEY_POOL) return Math.min(5.2, 0.9 + 0.12 * r);
        if (gen == GEN_RIFT) return Math.min(7.5, 1.0 + 0.09 * r);
        if (gen == GEN_KARST) return Math.min(6.5, 1.0 + 0.09 * r);
        return Math.min(7.0, 1.0 + 0.09 * r);
    }

    private static double centerTol(double r, byte gen) {
        if (gen == GEN_ALLUVIAL || gen == GEN_THERMOKARST) return Math.min(0.75, 0.25 + 0.015 * r);
        if (gen == GEN_VALLEY_POOL) return Math.min(0.65, 0.20 + 0.015 * r);
        if (gen == GEN_RIFT) return Math.min(0.95, 0.30 + 0.015 * r);
        if (gen == GEN_KARST) return Math.min(1.00, 0.35 + 0.020 * r);
        return Math.min(1.50, 0.40 + 0.025 * r);
    }

    /** 选址预筛面：Stage-1 MacroFastScape + 沉积 + Stage-2 剥蚀（零 Stage-2 外围瓦片求解，防 Creeks.build 跨 25 邻格 solveTile 风暴）。 */
    private static double siteSurf(double x, double z) {
        return MacroErosion.macroBaseForPondScreen(x, z);
    }

    /** 选址用的面：刻溪前的最终面（0080r：不依赖小溪层，见 accepted）。 */
    private static double surf(double x, double z) {
        return MacroErosion.baseFinal(x, z);
    }

    /** 单湖实时水量平衡 {qIn, eLake, qOut, surplusRatio}（非递归汇总 3×3 单元终端入流小溪）。 */
    static double[] pondWaterBudget(Pond p) {
        double[] wb = WB_SCRATCH.get();
        MacroClimate.waterBalanceMmInto(p.cx, p.cz, MacroTerrain.height(p.cx, p.cz), wb);
        double catchExtra = 0.35 + 0.55 * sstep((p.r - 8.0) / 16.0);
        double qDirectMm = wb[0] + catchExtra * wb[2];
        double eOpenMm = Math.max(60.0, MacroClimate.PAN_EVAP_K * wb[1]);
        double area = Math.PI * p.r * p.r;
        double qDirect = area * (qDirectMm / MacroClimate.HYDRO_MM_UNIT) * 0.004;
        double eLake = area * (eOpenMm / MacroClimate.HYDRO_MM_UNIT) * 0.004;
        double qInflow = 0.0;
        int c0x = Math.floorDiv((int) Math.floor(p.cx), Creeks.CELL);
        int c0z = Math.floorDiv((int) Math.floor(p.cz), Creeks.CELL);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (Creeks.Creek c : Creeks.creeksOf(c0x + dx, c0z + dz)) {
                    int n = c.xs.length - 1;
                    if (n < 1) continue;
                    if (rawRho(p.rawQ, c.xs[n], c.zs[n]) < 0.95
                            && rawRho(p.rawQ, c.xs[0], c.zs[0]) >= 0.98) {
                        qInflow += c.outletDischarge();
                    }
                }
            }
        }
        double qIn = qDirect + qInflow;
        double qOut = Math.max(0.0, qIn - eLake);
        double surplusRatio = qIn / Math.max(1e-9, eLake);
        return new double[] {qIn, eLake, qOut, surplusRatio};
    }

    /** 渲染/探针：单元 (gx,gz) 的湖 {cx, cz, r, level, 有出流?1:0, 有湖串入流?1:0}。 */
    static List<double[]> list(int gx, int gz) {
        State st = STATE;
        RawCell rc = rawCell(st, gx, gz);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < rc.q.length; i++) {
            Pond p = eval(st, rc, gx, gz, i);
            if (p != null) out.add(new double[]{p.cx, p.cz, p.r, p.level, p.hasDrain() ? 1 : 0, p.hasInflow() ? 1 : 0});
        }
        return out;
    }

    /** 探针详情：单元 (gx,gz) 的湖 {cx, cz, r, level, depth, genesis, hasDrain?1:0, qIn, eLake, qOut, surplusRatio}。 */
    static List<double[]> listDetails(int gx, int gz) {
        State st = STATE;
        RawCell rc = rawCell(st, gx, gz);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < rc.q.length; i++) {
            Pond p = eval(st, rc, gx, gz, i);
            if (p != null) {
                double[] wb = pondWaterBudget(p);
                out.add(new double[]{
                    p.cx, p.cz, p.r, p.level, p.depth, p.genesis, p.hasDrain() ? 1.0 : 0.0,
                    wb[0], wb[1], wb[2], wb[3]
                });
            }
        }
        return out;
    }

    static double hash01(long seedVal, long a, long b, long c) {
        long h = seedVal * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL + c * 0x2545F4914F6CDD1DL + 0x50D5L;
        h ^= h >>> 31; h *= 0x7FB5D329728EA185L; h ^= h >>> 27; h *= 0x81DADEF4BC2DD44DL; h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    static double sstep(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }
}
