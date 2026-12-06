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
 * 0080p 小湖层：粗格（512 ≈ 425 km）湖之下的中小湖泊。
 *
 * <p>用户"几乎没有小湖，全是一大堆的超级大湖，这应该和地球不匹配"：粗格湖最小也是一整格级（~18 万 km²），
 * 实测 89 个湖里 8 个超过 100 万 km²、占湖面 85%。地球湖泊个数随面积成幂律 N(≥A) ≈ 3×10⁵/A（A 以 km² 计，全球陆地），
 * 各数量级面积贡献相近——小湖极多。</p>
 *
 * <p>0080q 两类湖（用户"湖泊是不是都要有河流连接才真实？还是说可以是地下水？但得有个比例"）：
 * <ul>
 * <li><b>排水湖</b>：小溪层从湖的溢出口（宏观面湖岸最低处外侧 ρ=1.15）往下追一条出流溪（最多 240 格，接上溪/河/湖/海才保留），
 *     溪头接在湖内 ρ=0.9；
 *     湖面 = min(湖岸最低处 − 0.5, 溪出湖处水位)，湖水直接接上出流溪，出口不成坝。出流概率 pOut(r)：r=4 为 0 → r ≥ 10 为 1。</li>
 * <li><b>渗流湖</b>：无地表出流（没抽到出流、或出流溪追不出去困在洼地），按地下水 / 亚格尺度的溪处理。
 *     1 格 ≈ 0.83 km，连着小湖的多是几百米宽以下的溪，这个尺度画不出来。</li>
 * </ul>
 * 0080p 实测（全为随机撒点）湖与小溪相连只有 1–2%：小溪层每条都相当于几百米以上的河、几十到几百格一条，按地球密度撒的湖碰不上。
 * 试过把湖心放在已有小溪线上：小溪多在坡上、汇向河谷，通过率太低（876 候选过 113），大湖几乎没了。
 * 寒带的湖朝向随区域一致（冰川湖区成群顺冰流方向排列）。</p>
 *
 * <p>选址：湖岸一圈的地面起伏小（溪槽里的岸点不计）、湖心不高出湖岸、不在河谷/粗格湖里、不贴海；两湖重叠时大的留下。
 * 湖床 = 湖面 − 深·(1 − ρ²)，只刻低不垫高——湖面不高于湖岸（岸取样之间的漏点由装饰阶段垫岸兜住）；湖盆里高出湖面较多的小丘留成岛。
 * 形状：k = 2..7 次谐波（幅度 ∝ k^−0.8）+ 椭圆（面积不变）。</p>
 *
 * <p>选址判定按刻溪前的 {@code baseFinal}（不依赖小溪层以避免和 {@code Creeks} 湖串追踪成环）；成湖 {@code withOutlet} 时结合出流溪与高程，纯函数（种子, 单元）→ 湖表；候选按需评估（查询点落进外廓才选址）、按单元缓存，换种子清空。</p>
 */
final class Ponds {
    private Ponds() {}

    static final double SEA = 63.0;
    static final int CELL = 256;
    static final double R_MIN = 3, R_MAX = 96;    // 0134 上限由 140 收紧至 96，既留住 1000+ km² 大湖尾部又抑制异常巨湖
    static final double REACH_MAX = 248;          // 外廓上限 < 单元 256（查询看 3×3 单元，外廓再大会被截成直边）
    static final double TRIES = 34;               // 每单元陆上候选数（全纬带地球幂律 N(≥A) ≈ 3×10⁵/A 校准 + Budyko/冰蚀分带调制）
    static final double CHAIN_R_MIN = 18;         // 0080r 湖串：作为汇入目标的最小半径（杜绝小水洼吞溪成内流短河）
    static final int RIM_N = 24;                  // 湖岸取样角数
    static final int HARM = 6;                    // 谐波 k = 2..7
    static final double LOBE = 1.45;              // 谐波形状因子上限（Σ 幅度 ≤ 0.42）
    static final double MTN_DRAIN_MAX = 24.0, MTN_LIFT_MAX = 28.0;   // 阶段 3：预估 withRelief 强正拔高上限（剔除谷—岭陡坎穿坑）
    static final double DEPTH_BASE = 1.5, DEPTH_K = 0.12, DEPTH_CAP = 14.0, DEPTH_MTN_CAP = 5.5;   // 阶段 3：山地最大刻深收窄
    // 0.5.0 成因分类（断陷深盆 / 陨石破火口深坑 / 冰蚀洼槽 / 冲积泛滥浅池 / 标准坡面凹地）
    static final byte GEN_ALLUVIAL = 0, GEN_RIFT = 1, GEN_CRATER = 2, GEN_GLACIAL = 3, GEN_STANDARD = 4;
    // 原始候选布局
    static final int I_X = 0, I_Z = 1, I_R = 2, I_EX = 3, I_ANG = 4, I_AMP = 5, I_PH = I_AMP + HARM, I_OUT = I_PH + HARM, I_ANG_JIT = I_OUT + 1, RAW_N = I_ANG_JIT + 1;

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
            this(state, null, q, level, depth, GEN_STANDARD, 0, 0, -1);
        }
        Pond(State state, RawCell cell, double[] q, double level, double depth, int gx, int gz, int idx) {
            this(state, cell, q, level, depth, GEN_STANDARD, gx, gz, idx);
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
                boolean in = rawQ[I_R] >= CHAIN_R_MIN && rawQ[I_OUT] > 0.5 && candIdx >= 0 && cell != null
                    && chainTarget(state, cell, cellGx, cellGz, candIdx) && !Double.isNaN(inflowLevel(rawQ));
                st = (byte) (in ? 2 : 1);
                inflowState = st;
            }
            return st == 2;
        }

        /** 归一化半径 ρ（湖岸 = 1）。椭圆长轴沿 ang。 */
        double rho(double x, double z) {
            double dx = x - cx, dz = z - cz;
            double u = (dx * cosAng + dz * sinAng) / ex, v = (-dx * sinAng + dz * cosAng) * ex;
            double d = Math.sqrt(u * u + v * v);
            if (d < 1e-9) return 0;
            return d / (r * shape(Math.atan2(v, u)));
        }

        double shape(double th) {
            double f = 1;
            for (int k = 0; k < HARM; k++) f += amp[k] * Math.cos((k + 2) * th + ph[k]);
            return f;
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
            a = iceFlow(q[I_X], q[I_Z]) + q[I_ANG_JIT];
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
        double f = 1;
        for (int k = 0; k < HARM; k++) f += q[I_AMP + k] * Math.cos((k + 2) * th + q[I_PH + k]);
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
    private static final java.util.concurrent.atomic.AtomicLong EPOCH = new java.util.concurrent.atomic.AtomicLong();

    static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, RawCell> raw = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, BigRawCell> bigRaw = new ConcurrentHashMap<>();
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
        if (old != null) old.raw.clear();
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
        double rhoPow = (p.genesis == GEN_RIFT || p.genesis == GEN_CRATER)
            ? Math.pow(rho, 2.4)
            : (p.genesis == GEN_ALLUVIAL ? Math.pow(rho, 1.5) : rho * rho);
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
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double best = Double.POSITIVE_INFINITY, lv = Double.NaN, rad = 0;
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
                    best = rho; lv = p.level; rad = p.r;
                }
            }
        }
        return Double.isNaN(lv) ? null : new double[] {best, lv, rad};
    }

    /** 小湖岸线与成因上下文：{rho, level, radius, depth, genesis}（无 ρ ≤ 1.28 命中则返回 null）。 */
    static double[] shoreContext(double x, double z) {
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double best = 1.28, lv = Double.NaN, rad = 0.0, dep = 0.0;
        byte gen = GEN_STANDARD;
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

    static boolean inPondInterior(double[] q, double x, double z) {
        return rawRho(q, x, z) < 0.9;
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
                    if (q[I_R] < CHAIN_R_MIN || q[I_OUT] <= 0.5) continue;
                    double reach = baseR[i];
                    if (outer && reach <= CELL) continue;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    if (src != null && Math.abs(q[I_X] - src[0]) < 1 && Math.abs(q[I_Z] - src[1]) < 1) continue;
                    // 先判几何（廉价），真进了湖再做地形陆海检验与成湖判定
                    if (rawRho(q, x, z) >= 0.9) continue;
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
                            if (!Double.isNaN(lv)) return lv;
                            break;
                        }
                    }
                }
            }
        }
        return Double.NaN;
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
            if (!macroOk(st, rc, gx, gz, i)
                    || MacroHydro.hasChannel(q[I_X], q[I_Z])
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(q[I_X], q[I_Z]))
                    || !Double.isNaN(GreatMarshes.rawWaterLevel(q[I_X], q[I_Z]))
                    || overlapsBigger(st, gx, gz, i, q)) {
                v = Double.NaN;
            } else {
                v = siteLevel(q);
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
                    if (q[I_R] < CHAIN_R_MIN) continue;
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
            boolean ok = q[I_R] >= CHAIN_R_MIN && macroOk(st, rc, gx, gz, i)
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
                    double e = c.eff()[n];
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
     * 原始候选（只看种子、解析宏观面与小溪线，不看最终地形——判重叠用，避免互相依赖）。
     */
    static RawCell rawCell(State st, int gx, int gz) {
        RawMemo rm = RAW_MEMO.get();
        if (rm.gen != st.epoch) {
            java.util.Arrays.fill(rm.v, null);
            rm.gen = st.epoch;
        }
        long kk = ((long) gx << 32) ^ (gz & 0xFFFFFFFFL);
        int slot = (gx * 31 + gz) & 63;
        RawCell hit = rm.v[slot];
        if (hit != null && rm.k[slot] == kk) return hit;
        long key = com.wegener.util.HashKeys.of(gx, gz);
        RawCell rc = st.raw.get(key);
        if (rc != null) {
            rm.k[slot] = kk; rm.v[slot] = rc;
            return rc;
        }
        double cold = coldness(gx, gz);
        double dens = climate(gx, gz, cold);
        List<double[]> out = new ArrayList<>();
        int n = (int) Math.floor(TRIES * dens + hash01(st.seed, gx, gz, 999));
        double maxReach = 0.0, maxBaseReach = 0.0;
        double minBaseX = 1e300, maxBaseX = -1e300, minBaseZ = 1e300, maxBaseZ = -1e300;
        double minR16X = 1e300, maxR16X = -1e300, minR16Z = 1e300, maxR16Z = -1e300;
        double minInfX = 1e300, maxInfX = -1e300, minInfZ = 1e300, maxInfZ = -1e300;
        for (int i = 0; i < n; i++) {
            double r = radius(hash01(st.seed, gx, gz, 10 * i + 1));
            if (r < 0) continue;
            double cx = (gx + hash01(st.seed, gx, gz, 10 * i + 2)) * CELL, cz = (gz + hash01(st.seed, gx, gz, 10 * i + 3)) * CELL;
            if (MacroTerrain.height(cx, cz) < SEA + 2) continue;   // 海上的候选不占位（解析面，廉价）
            double ratio = 1 + 1.5 * hash01(st.seed, gx, gz, 10 * i + 4);
            double ang, angJit;
            if (cold > 0.5) {
                ang = Double.NaN;
                angJit = 0.35 * (hash01(st.seed, gx, gz, 10 * i + 7) - 0.5);
            } else {
                ang = Math.PI * hash01(st.seed, gx, gz, 10 * i + 5);
                angJit = 0.0;
            }
            double[] q = shapeOf(st.seed, gx, gz, 1_000_000L + i, cx, cz, r, ratio, ang, angJit);
            out.add(q);
            double baseR = reach(q);
            if (baseR > maxBaseReach) maxBaseReach = baseR;
            double infR = baseR * (1.0 + 40.0 / r);
            if (infR > maxReach) maxReach = infR;
            double r16 = 1.6 * baseR;
            minBaseX = Math.min(minBaseX, cx - baseR); maxBaseX = Math.max(maxBaseX, cx + baseR);
            minBaseZ = Math.min(minBaseZ, cz - baseR); maxBaseZ = Math.max(maxBaseZ, cz + baseR);
            minR16X = Math.min(minR16X, cx - r16); maxR16X = Math.max(maxR16X, cx + r16);
            minR16Z = Math.min(minR16Z, cz - r16); maxR16Z = Math.max(maxR16Z, cz + r16);
            minInfX = Math.min(minInfX, cx - infR); maxInfX = Math.max(maxInfX, cx + infR);
            minInfZ = Math.min(minInfZ, cz - infR); maxInfZ = Math.max(maxInfZ, cz + infR);
        }
        int sz = out.size();
        double[] baseReachArr = sz == 0 ? NO_R : new double[sz];
        double[] infReachArr = sz == 0 ? NO_R : new double[sz];
        for (int i = 0; i < sz; i++) {
            double[] q = out.get(i);
            double b = reach(q);
            baseReachArr[i] = b;
            infReachArr[i] = b * (1.0 + 40.0 / q[I_R]);
        }
        rc = new RawCell(out.toArray(new double[0][]), baseReachArr, infReachArr, maxReach, maxBaseReach,
                         minBaseX, maxBaseX, minBaseZ, maxBaseZ,
                         minR16X, maxR16X, minR16Z, maxR16Z,
                         minInfX, maxInfX, minInfZ, maxInfZ);
        if (st.raw.size() > 48_000) st.raw.clear();
        RawCell prev = st.raw.putIfAbsent(key, rc);
        RawCell outRc = prev != null ? prev : rc;
        rm.k[slot] = kk; rm.v[slot] = outRc;
        return outRc;
    }

    /** 专供 pondJoin 快速过滤的 ≥6 格大湖索引：不预扫 r<6 候选，也不对几何未命中的海/陆候选求 MacroTerrain.height。 */
    private static BigRawCell bigRawCell(State st, int gx, int gz) {
        BigRawMemo bm = BIG_RAW_MEMO.get();
        if (bm.gen != st.epoch) {
            java.util.Arrays.fill(bm.v, null);
            bm.gen = st.epoch;
        }
        long kk = ((long) gx << 32) ^ (gz & 0xFFFFFFFFL);
        int slot = (gx * 31 + gz) & 63;
        BigRawCell hit = bm.v[slot];
        if (hit != null && bm.k[slot] == kk) return hit;
        long key = com.wegener.util.HashKeys.of(gx, gz);
        BigRawCell brc = st.bigRaw.get(key);
        if (brc != null) {
            bm.k[slot] = kk; bm.v[slot] = brc;
            return brc;
        }

        List<double[]> out = new ArrayList<>();
        boolean fromRaw = false;
        RawCell rc = st.raw.get(key);
        if (rc != null) {
            fromRaw = true;
            for (double[] q : rc.q) {
                if (q[I_R] >= CHAIN_R_MIN && q[I_OUT] > 0.5) out.add(q);
            }
        } else {
            double cold = coldness(gx, gz);
            double dens = climate(gx, gz, cold);
            int n = (int) Math.floor(TRIES * dens + hash01(st.seed, gx, gz, 999));
            for (int i = 0; i < n; i++) {
                double r = radius(hash01(st.seed, gx, gz, 10 * i + 1));
                if (r < CHAIN_R_MIN) continue;
                double cx = (gx + hash01(st.seed, gx, gz, 10 * i + 2)) * CELL;
                double cz = (gz + hash01(st.seed, gx, gz, 10 * i + 3)) * CELL;
                double ratio = 1 + 1.5 * hash01(st.seed, gx, gz, 10 * i + 4);
                double ang, angJit;
                if (cold > 0.5) {
                    ang = Double.NaN;
                    angJit = 0.35 * (hash01(st.seed, gx, gz, 10 * i + 7) - 0.5);
                } else {
                    ang = Math.PI * hash01(st.seed, gx, gz, 10 * i + 5);
                    angJit = 0.0;
                }
                double[] cand = shapeOf(st.seed, gx, gz, 1_000_000L + i, cx, cz, r, ratio, ang, angJit);
                if (cand[I_OUT] > 0.5) out.add(cand);
            }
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
        bm.k[slot] = kk; bm.v[slot] = outBrc;
        return outBrc;
    }

    /** 幂律半径 N(>r) ∝ r⁻²；超上限返回 −1。 */
    private static double radius(double u) {
        double r = R_MIN / Math.sqrt(Math.max(1e-9, u));
        return r > R_MAX ? -1 : r;
    }

    /**
     * 有出流溪的概率：r=4（~35 km²）为 0 → r ≥ 10（~220 km²）为 1。湿润气候里几十 km² 以上的湖水量有盈余，几乎都有出流；
     * 但 1 格 ≈ 0.83 km，连着小湖的多是几百米宽以下的溪，在这个尺度上画不出来（小溪层每条都相当于几百米以上的河）——
     * 最小一档按地下水 / 亚格尺度的溪处理，不画出流。
     */
    /** Budyko 区域水分盈余比（降水实径流补给 / 潜在蒸发）。 */
    static double budykoSurplusRatio(double cx, double cz, double r) {
        double p = MacroClimate.precipitation(cx, cz);
        double t = MacroClimate.temperature(cx, cz);
        double runoff = Math.min(1.0, MacroHydro.budykoRunoff(p, t));
        double pet = Math.max(0.06, MacroHydro.budykoPotentialEvap(t, p));
        double catchF = 1.0 + 0.35 * sstep((r - 8.0) / 16.0);
        return (p * (0.60 + 0.60 * runoff) * catchF) / pet;
    }

    /** 有出流溪的概率：几何尺度 sstep((r-8)/7) × Budyko P/PET 水分盈余门槛（半干旱 P/PET < 0.85 截断至 0）。 */
    static double pOut(double r, double cx, double cz) {
        double sizeProb = sstep((r - 8) / 7);
        if (sizeProb <= 0.0) return 0.0;
        return sizeProb * sstep((budykoSurplusRatio(cx, cz, r) - 0.85) / 0.75);
    }

    /** 出流溪沿程湖泊蒸发损耗分数 ∈ [0, 0.85]。 */
    static double chainEvapLossFraction(double cx, double cz, double r) {
        double ratio = budykoSurplusRatio(cx, cz, r);
        return Math.max(0.0, Math.min(0.85, 1.0 / Math.max(1.0, ratio)));
    }

    /** 出口：宏观面上湖岸（ρ=1.15，24 点）最低的方向，{湖内 ρ=0.9 点, 湖岸外 ρ=1.15 溢出点}。只用原始候选（Creeks 撒溪源用，不能依赖选址）。 */
    static double[][] outletStart(double[] q) {
        Pond sh = new Pond(null, q, 0, 0);
        double best = Double.MAX_VALUE, bt = 0;
        for (int k = 0; k < RIM_N; k++) {
            double th = 2 * Math.PI * k / RIM_N;
            double[] p = sh.point(1.15, th);
            double h = MacroTerrain.height(p[0], p[1]);
            if (h < best) { best = h; bt = th; }
        }
        return new double[][]{sh.point(0.9, bt), sh.point(1.15, bt)};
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
        double r = q[I_R], tol = 1.2 * rimTol(r) + 2;
        double hc0 = MacroTerrain.height(q[I_X], q[I_Z]), cTolM = 1.2 * centerTol(r) + 2;
        double mlo = Double.MAX_VALUE, mhi = -Double.MAX_VALUE;
        double[] p = new double[2];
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

    private static double[] shapeOf(long seedVal, int gx, int gz, long tag, double cx, double cz, double r, double ratio, double ang, double angJit) {
        double[] q = new double[RAW_N];
        q[I_X] = cx; q[I_Z] = cz; q[I_R] = r;
        double cap = Math.pow(REACH_MAX / (LOBE * r), 2);                 // 外廓 ≤ REACH_MAX
        q[I_EX] = Math.sqrt(Math.max(1, Math.min(ratio, cap)));
        q[I_ANG] = ang;
        q[I_ANG_JIT] = angJit;
        for (int k = 0; k < HARM; k++) {
            q[I_AMP + k] = 0.15 / Math.pow(k + 1, 0.8) * hash01(seedVal, gx, gz, tag * 31 + 101 + k);
            q[I_PH + k] = 2 * Math.PI * hash01(seedVal, gx, gz, tag * 31 + 201 + k);
        }
        q[I_OUT] = hash01(seedVal, gx, gz, tag * 31 + 301) < pOut(r, cx, cz) ? 1 : 0;
        return q;
    }

    /** 密度系数：按水分盈余（P / PET）判湿——暖区保持 P=0.20..0.44 干旱截断（与 MacroHydro.WASH_ARID 对齐），寒带低蒸发冰川盾地平滑降至 P=0.12..0.36，再 ×(1 + 3.6·冷度)。 */
    static double climate(int gx, int gz) {
        return climate(gx, gz, coldness(gx, gz));
    }

    private static double climate(int gx, int gz, double cold) {
        double x = (gx + 0.5) * CELL, z = (gz + 0.5) * CELL;
        double p = MacroClimate.precipitation(x, z);
        double t = MacroClimate.temperature(x, z);
        double pet = Math.max(0.06, MacroHydro.budykoPotentialEvap(t, p));
        double wet = sstep((p / pet - 0.35) / 0.85);
        if (wet <= 0.0) return 0.0;
        double lat = MacroClimate.geoLatitudeDeg(z);
        double lgmIce = Math.max(cold, sstep((lat - 44.0) / 14.0) * sstep((11.0 - t) / 9.0));
        double[] tg = MacroTerrain.geology(x, z);
        double hM = MacroTerrain.heightMacro(x, z);
        double alluvialB = 0.35 * sstep((tg[2] - 0.30) / 0.35)
            * (1.0 - sstep((tg[0] - 0.15) / 0.25)) * (1.0 - sstep((hM - 78.0) / 24.0));
        double riftSig = Math.max(tg[14], Math.max(Math.round(tg[8]) == 5 ? 0.85 : 0.0,
            Math.max(0.75 * tg[5], 0.80 * tg[18])));
        double riftB = 0.45 * sstep((riftSig - 0.25) / 0.40);
        double karstB = 0.28 * sstep((tg[17] - 0.35) / 0.35);
        double geomBase = 0.22 + Math.max(alluvialB, Math.max(riftB, karstB));
        return wet * (geomBase + 3.6 * lgmIce);
    }

    static double coldness(int gx, int gz) {
        return sstep((8.5 - MacroClimate.temperature((gx + 0.5) * CELL, (gz + 0.5) * CELL)) / 10);
    }

    /** 区域冰流方向（由 MacroTerrain 区域地形下坡梯度与极地-赤道冰盖总坡共同驱动）。 */
    static double iceFlow(double x, double z) {
        double dx = MacroTerrain.heightMacro(x - 768, z) - MacroTerrain.heightMacro(x + 768, z);
        double dz = MacroTerrain.heightMacro(x, z - 768) - MacroTerrain.heightMacro(x, z + 768);
        double latGrad = (MacroClimate.latitude01(z - 256) - MacroClimate.latitude01(z + 256)) * 280.0;
        dz += latGrad;
        if (Math.abs(dx) < 1e-6 && Math.abs(dz) < 1e-6) return 0.0;
        return Math.atan2(dz, dx);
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
        return 1.15 * q[I_R] * maxF / Math.hypot(lx / ex, lz * ex);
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

    /** 选址（只看地形，不看小溪）：通过则返回基础湖面，否则 NaN。 */
    private static double siteLevel(double[] q) {
        double cx = q[I_X], cz = q[I_Z], r = q[I_R];
        // 廉价预筛（只用解析宏观面，不碰水文）：最终面在宏观面上再刻沟谷、起伏只增不减，宏观面就已超限的不必再算。
        // 大湖岸点离区块远（~100–250 格），每个点求最终面都要连带求解新的水文粗格——W5 实测一个 r=101 的候选让冷启动 +45 ms/chunk
        if (MacroHydro.hasChannel(cx, cz)
                || MacroHydro.nearestRiverEdgeWithin(cx, cz, 10.0, true) < 8.0) return Double.NaN;
        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) return Double.NaN;
        if (!Double.isNaN(GreatMarshes.rawWaterLevel(cx, cz))) return Double.NaN;
        double[] p = new double[2];
        double[] rx = new double[RIM_N], rz = new double[RIM_N];
        for (int k = 0; k < RIM_N; k += 4) {
            rawPoint(q, 1.1, 2 * Math.PI * k / RIM_N, p);
            rx[k] = p[0]; rz[k] = p[1];
            if (MacroHydro.hasChannel(rx[k], rz[k])
                    || MacroHydro.nearestRiverEdgeWithin(rx[k], rz[k], 10.0, true) < 8.0) return Double.NaN;
            if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx[k], rz[k]))) return Double.NaN;
            if (!Double.isNaN(GreatMarshes.rawWaterLevel(rx[k], rz[k]))) return Double.NaN;
        }
        double hc = surf(cx, cz);
        if (hc < SEA + 3) return Double.NaN;
        double drainC = Relief.pondMountainDrainOrReject(cx, cz, hc, MTN_DRAIN_MAX, MTN_LIFT_MAX);
        if (drainC < 0.0) return Double.NaN;
        double mtnDamp = sstep((drainC - 14.0) / 12.0);
        double rTol = rimTol(r) * (1.0 - 0.20 * mtnDamp), cTol = centerTol(r);
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < RIM_N; k++) {
                if ((pass == 0) != ((k & 3) == 0)) continue;
                if (pass != 0) {
                    rawPoint(q, 1.1, 2 * Math.PI * k / RIM_N, p);
                    rx[k] = p[0]; rz[k] = p[1];
                    if (MacroHydro.hasChannel(rx[k], rz[k])
                            || MacroHydro.nearestRiverEdgeWithin(rx[k], rz[k], 10.0, true) < 8.0) return Double.NaN;
                    if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx[k], rz[k]))) return Double.NaN;
                    if (!Double.isNaN(GreatMarshes.rawWaterLevel(rx[k], rz[k]))) return Double.NaN;
                }
                double h = surf(rx[k], rz[k]);
                if (h - 0.5 < SEA + 2) return Double.NaN;
                lo = Math.min(lo, h); hi = Math.max(hi, h);
                if (hi - lo > rTol) return Double.NaN;                    // 湖岸起伏大 = 坡上，不是洼地
                if (hc > lo + cTol) return Double.NaN;                    // 湖心高出湖岸 = 小丘
                if (pass == 0) {
                    if (Relief.pondMountainDrainOrReject(rx[k], rz[k], h, MTN_DRAIN_MAX, MTN_LIFT_MAX) < 0.0) return Double.NaN;
                }
            }
        }
        return lo - 0.5;
    }

    /** 湖岸（ρ=1.1，24 点）最低地面。 */
    private static double rimMin(double[] q) {
        Pond shape = new Pond(null, q, 0, 0);
        double lo = Double.MAX_VALUE;
        for (int k = 0; k < RIM_N; k++) {
            double[] p = shape.point(1.1, 2 * Math.PI * k / RIM_N);
            lo = Math.min(lo, surf(p[0], p[1]));
        }
        return lo;
    }

    /**
     * 接出流：本湖出口为源的出流溪（Creeks 追出的、接上溪/河/湖/海才有）→ 标记有出流。
     */
    private static Pond buildPond(State st, RawCell rc, int gx, int gz, int idx, double[] q, double level) {
        if (level < SEA + 2) return null;
        double cx = q[I_X], cz = q[I_Z];
        if (q[I_R] < CHAIN_R_MIN || q[I_OUT] <= 0.5) {
            boolean breachCheck = false;
            double[] cr = Creeks.at(cx, cz);
            if (cr[0] <= cr[1] + 2.0 && cr[2] < level - 1.0) return null;
            if (Double.isFinite(cr[0]) && cr[0] <= reach(q) + cr[1] + 16.0 && cr[2] < level - 0.25) {
                breachCheck = true;
            }
            double[] rp = new double[2];
            for (int k = 0; k < 12; k++) {
                rawPoint(q, 1.08, 2.0 * Math.PI * k / 12.0, rp);
                double[] rcr = Creeks.at(rp[0], rp[1]);
                if (Double.isFinite(rcr[0]) && rcr[0] < 1e9) {
                    if (rcr[0] <= rcr[1] + 4.0) return null;
                    if (rcr[0] <= rcr[1] + 24.0 && rcr[2] < level - 0.25) {
                        breachCheck = true;
                    }
                }
            }
            if (breachCheck) {
                for (int k = 0; k < 12; k++) {
                    double ang = 2.0 * Math.PI * k / 12.0;
                    rawPoint(q, 1.08, ang, rp);
                    if (Creeks.carve(rp[0], rp[1], surf(rp[0], rp[1])) < level + 0.15) return null;
                    rawPoint(q, 1.25, ang, rp);
                    if (Creeks.carve(rp[0], rp[1], surf(rp[0], rp[1])) < level + 0.05) return null;
                }
            }
        }
        double drainU = Relief.staticDrain(cx, cz, level);
        double mtnDamp = sstep((drainU - 8.0) / 14.0);
        double[] tg = MacroTerrain.geology(cx, cz);
        double[] ca = MacroTerrain.calderaAt(cx, cz);
        double cold = coldness(gx, gz);
        double temp = MacroClimate.temperature(cx, cz);
        double lat = MacroClimate.geoLatitudeDeg(cz);
        byte genesis;
        double cap, baseD, kD;
        if (tg[14] >= 0.28 || Math.round(tg[8]) == 5 || tg[5] >= 0.45 || tg[18] >= 0.45) {
            genesis = GEN_RIFT;
            cap = 22.0 - 6.0 * mtnDamp;
            baseD = 4.0;
            kD = 0.36;
        } else if ((ca != null && ca[1] < 2.2) || tg[9] > 0.5 || tg[16] > 0.5) {
            genesis = GEN_CRATER;
            cap = 16.0 - 4.0 * mtnDamp;
            baseD = 3.5;
            kD = 0.28;
        } else if (cold >= 0.38 || (temp < 2.5 && (lat >= 46.0 || tg[0] >= 0.32))) {
            genesis = GEN_GLACIAL;
            cap = 15.0 - 4.0 * mtnDamp;
            baseD = 2.8;
            kD = 0.24;
        } else if (tg[2] >= 0.32 && tg[0] < 0.28 && level < 92.0) {
            genesis = GEN_ALLUVIAL;
            cap = 4.2;
            baseD = 1.4;
            kD = 0.08;
        } else {
            genesis = GEN_STANDARD;
            cap = DEPTH_CAP - (DEPTH_CAP - DEPTH_MTN_CAP) * mtnDamp;
            baseD = DEPTH_BASE;
            kD = DEPTH_K;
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
            c.eff();
            for (int j = 0; j < c.xs.length; j++) {
                if (rawRho(q, c.xs[j], c.zs[j]) >= 1) return true;
            }
            break;
        }
        return false;
    }

    // 0134：严控中小湖岸差与凹度，剔除陡坡台阶伪湖，同时为 ≥1000 km² 缓平盆地保留合理出口容差
    private static double rimTol(double r) { return Math.min(10.0, 1.0 + 0.12 * r); }

    private static double centerTol(double r) { return Math.min(3.8, 0.45 + 0.05 * r); }

    /** 选址用的面：刻溪前的最终面（0080r：不依赖小溪层，见 accepted）。 */
    private static double surf(double x, double z) {
        return MacroErosion.baseFinal(x, z);
    }

    /** 单湖实时水量平衡 {qIn, eLake, qOut, surplusRatio}（非递归汇总 3×3 单元终端入流小溪）。 */
    static double[] pondWaterBudget(Pond p) {
        double pClim = MacroClimate.precipitation(p.cx, p.cz);
        double t = MacroClimate.temperature(p.cx, p.cz);
        double runoff = Math.min(1.0, MacroHydro.budykoRunoff(pClim, t));
        double pet = Math.max(0.06, MacroHydro.budykoPotentialEvap(t, pClim));
        double catchF = 1.0 + 0.35 * sstep((p.r - 8.0) / 16.0);
        double area = Math.PI * p.r * p.r;
        double qDirect = area * pClim * (0.60 + 0.60 * runoff) * catchF * 0.004;
        double eLake = area * pet * 0.004;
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
