package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 决策0074：A3 山体解剖层（两尺度局部）。**待集成**——本文件在 build/_probe/lem/pending/ 下，
 * 由 {@code 01-macroerosion.patch} 落到 {@code src/main/java/com/wegener/erosion/A3Dissection.java}。
 *
 * <p><b>场</b>（与 TwoScaleTiming.java / two_scale.py 逐式对应），64 格节点（节点=64 格胞心）上：
 * <pre>
 *   A   = max(1, q512(节点) · 16)              q512 = 512 格累积流量，按 512 胞心双线性
 *   S   = |∇MacroTerrain.height|(节点)          中心差分，步长 ±64
 *   raw = min(CAP, K·√(A/64)·min(2, S/0.12))    节点原始高度 &lt; 海平面 → raw = 0
 *   val = raw + F·max_{8邻} raw                 （谷宽扩散 f=0.35）
 *   dep = 0.5·val + 0.5·mean_{3×3} val          （3×3 平滑；注意 val 不封顶 → 实际最大刻深 ≈ CAP·(1+F) ≈ 54）
 * </pre>
 * 列值 = 4 节点双线性。**无 tile 边界**：节点是全局 64 格格点，任何窗口落在同一格点即得同一值。</p>
 *
 * <p><b>为什么 0074 §六的"冷 q 7.4 s"在集成后不存在</b>：W3 的 {@code MacroHydro.finalHeight}
 * 在 {@code MacroErosion.compute} 第一行就被每列调用，它解出该列 3×3 胞；本层取 q 的 4 个 512 胞心
 * 全部落在这 3×3 内（节点心到列的距离 ≤32 格 ≪ 512），故 q 查询**只命中已解缓存**，不新增水文求解。
 * 实测（build/_probe/lem/WarmQ.java，seed 2115，441 胞）：冷 7385 ms；同样 441 胞在 16384 列
 * {@code waterLevel} 之后 0 ms。集成设计验证：水文热、A3 缓存全清时建 16384 节点仅 197 ms。</p>
 *
 * <p><b>确定性</b>：本类只有记忆化，没有"有记忆的状态"（对比 MacroHydro.CELLS）。全部值都是
 * (seed,x,z) 的纯函数，缓存清空/淘汰只影响性能 → P6 与生成序无关（探针逐位验证 0 差异）。</p>
 */
public final class A3Dissection {

    /** 回退开关：false = 恒不刻（等价 0074 之前的地形，不必删代码）。 */
    static final boolean ENABLED = true;

    // ===== 解剖参数（0074 §一.4；待登记 docs/PARAMETERS.md）=====
    static final double K = 13.0;   // 0127/山系平滑调整：15→13，放缓山脉侧壁下切、凸显顶部刃脊
    static final double CAP = 40.0;        // raw 封顶（不是场的上界：val 再加 0.35×max）
    static final double A0 = 64.0;         // 面积归一
    static final double S0 = 0.19;         // 坡度归一（0.15→0.19，缓山坡少切、陡崖/深谷保留）
    static final double S_MAX = 2.0;       // 坡度增益上限
    static final double F = 0.35;          // 谷宽扩散系数
    static final double SEA = 63.0;
    static final double Q_AREA = 16.0;     // q512 → 64 格当量面积
    static final double A_MIN = 1.0;

    // ===== 守卫参数 =====
    /**
     * 湿列口径。<b>0</b>=不判湿（原型口径，河床被刻 40–54 格）；<b>1</b>=硬掩码（0074 §一.6 字面，
     * 实测 12 条新墙 / 单对 +37.2 格）；<b>2</b>=按河宽归一渐隐（8 条新墙 / +10.4）；
     * <b>3</b>=64 格节点"有水"掩码 + 1 节点膨胀再双线性（推荐：0 条新墙 / +0.82 / 湿列被刻 0 / 保留 81% 刻深）。
     */
    static final int WET_MODE = 3;
    /**
     * 海平面口径。<b>0</b>=硬夹紧 {@code max(out, SEA)}（原型；实测 28.6% 的列被咬住，
     * 平均吞掉 15.83 格刻深、最大 39.15 → 63–117 的谷底被削成 y=63 平面）；
     * <b>1</b>=按离海余量渐隐（推荐：HEAD=64 > 实际最大刻深 54，夹紧不触发）。
     */
    static final int SEA_MODE = 1;
    static final double HEAD = 64.0;       // 软地板余量：> 实际最大刻深 54（留 10 格）；夹紧不触发

    /** 节点间距（64 格）。节点 i 的 x = i·STEP + HALF（=64 格胞心）。 */
    static final int STEP = 64;
    static final double HALF = STEP * 0.5;
    /** W3 粗格（512）与胞心偏移。 */
    static final double CELL = 512.0, CELL_HALF = CELL * 0.5;
    /** 渐隐带（WET_MODE=2）：dist−width 归一 0→WET_FRAC·width；1.5 使支撑边界（2.5·width）处恰为 1。 */
    static final double WET_FRAC = 1.5;
    /** 节点"有水"判定：采样点到河心的容差（格）。宽一点=更保守（多抹刻深），不会造墙。 */
    static final double WET_PAD = 6.0;
    /** 节点内采样半径与步数：5×5，间距 12 格，覆盖节点 ±24（外侧 8 格由 WET_PAD 兜住）。 */
    static final int WET_SAMPLES = 2;
    static final double WET_STEP = 12.0;
    /** 节点掩码膨胀半径（节点数）。1 → 湿节点周围 64 格内不刻。 */
    static final int WET_DILATE = 1;

    /** 缓存上限（控制 CHM ≤ 65536 桶，避免 2MB G1 Humongous 分配）。 */
    static final int NODE_CACHE_MAX = 48_000;
    static final int WET_CACHE_MAX = 48_000;

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, Double> raw = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> valley = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> h64 = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> depth = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> wetn = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Boolean> hasw = new ConcurrentHashMap<>();   // 0080j
        State(long seed, long epoch) { this.seed = seed; this.epoch = epoch; }
    }

    private static volatile State STATE;

    private A3Dissection() {}

    /** P6：与 MacroTerrain/MacroHydro/MacroErosion 同种子生命周期（由 MacroErosion.bindSeed 转调）。 */
    static void bindSeed(long seed) {
        STATE = new State(seed, com.wegener.util.SeedEpoch.nextErosion());
    }

    static void clearState() {
        STATE = null;
    }

    private static State requireState() {
        State s = STATE;
        if (s == null) throw new IllegalStateException("A3Dissection 种子未绑定"); // P5
        return s;
    }

    // ===== 对外（同包 + 门禁）=====

    /** 在 W4 面 {@code h} 之上施加解剖层（用默认口径）。 */
    static double apply(double x, double z, double h) {
        return apply(x, z, h, WET_MODE, SEA_MODE);
    }

    /**
     * 在 W4 面 {@code h} 之上施加解剖层：{@code h − dep·wet·(海余量渐隐)}，海平面兜底。
     * 两条 return 路径（谷壁早退 / talus 之后）都由 {@code MacroErosion.finalHeight} 统一包住。
     *
     * @param h W4 面（{@code MacroErosion.compute} 的返回值，未刻）
     */
    static double apply(double x, double z, double h, int wetMode, int seaMode) {
        if (!ENABLED || h < SEA) return h;              // 海面下不刻（与原型同口径）
        State st = requireState();
        double d, w;
        if (wetMode == 3) {
            double wxCoord = x + warpX(st.seed, x, z), wzCoord = z + warpZ(st.seed, x, z);
            double u = (wxCoord - HALF) / STEP, v = (wzCoord - HALF) / STEP;
            long i = (long) Math.floor(u), j = (long) Math.floor(v);
            NodeMemo m = nMemo(st.epoch);
            double[] wx = m.bwx, wz = m.bwz;
            bspline(u - i, wx);
            bspline(v - j, wz);
            d = 0;
            for (int b = 0; b < 4; b++) {
                double row = 0;
                for (int a = 0; a < 4; a++) row += wx[a] * node(st, m, i - 1 + a, j - 1 + b);
                d += wz[b] * row;
            }
            if (d <= 0) return h;
            if (isWetColumn(x, z)) return h;
            w = 0;
            for (int b = 0; b < 4; b++) {
                double row = 0;
                for (int a = 0; a < 4; a++) row += wx[a] * wetNode(st, m, i - 1 + a, j - 1 + b);
                w += wz[b] * row;
            }
            if (w <= 0) return h;
        } else {
            d = depth(x, z);
            if (d <= 0) return h;
            w = wet(x, z, wetMode);
            if (w <= 0) return h;                           // 湿列：完全不刻
        }
        double dd = d * w;
        if (seaMode == 1) dd *= MacroErosion.sstep(0.0, HEAD, h - SEA);   // 离海余量渐隐
        // 0090 破火山口底不解剖（湖相沉积平原）；0128 纳入大湖岸渐隐（0.5–12 格）并与起伏层共用 CAL_LO..CAL_HI
        dd *= WaterMask.a3LakeFade(x, z, h);
        dd *= WaterMask.calderaFloor(x, z, 0);
        double out = h - dd;
        return out < SEA ? SEA : out;                   // 数值兜底（SEA_MODE=1 下不会触发）
    }

    /** 列刻深（64 格节点场，三次 B 样条）。公开：门禁/墙普查按"是否被 A3 刻过"分类时用。
     *  0080e：原为双线性——高度连续但坡度在 64 格格线上折（刻深 ~54 格 → 光照下成棋盘方块纹）。
     *  B 样条 C2、权重非负（不过冲、刻深不出负值），代价是 4×4 节点（节点有缓存）。 */
    public static double depth(double x0, double z0) {
        State st = requireState();
        double x = x0 + warpX(st.seed, x0, z0), z = z0 + warpZ(st.seed, x0, z0);
        double u = (x - HALF) / STEP, v = (z - HALF) / STEP;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        NodeMemo m = nMemo(st.epoch);
        double[] wx = m.bwx, wz = m.bwz;
        bspline(u - i, wx);
        bspline(v - j, wz);
        double sum = 0;
        for (int b = 0; b < 4; b++) {
            double row = 0;
            for (int a = 0; a < 4; a++) row += wx[a] * node(st, m, i - 1 + a, j - 1 + b);
            sum += wz[b] * row;
        }
        return sum;
    }

    /**
     * 0096 节点场查询点域扭曲（刻深与湿掩码共用同一场，保护区跟着移）：B 样条仍沿 64 格轴向，平坦浅水处
     * 刻深等值线 = 水岸线，露出方岛、直边水汊；扭曲 ±~6 格（峰 ~18）把轴向打散。
     */
    static final double WARP_A = 12, WARP_WL = 220;

    static double warpX(long warpSeed, double x, double z) {
        return WARP_A * com.wegener.terrain.Relief.fbmPublic(warpSeed ^ 0xA3E1L, x, z, WARP_WL, 2, 0.5);
    }

    static double warpZ(long warpSeed, double x, double z) {
        return WARP_A * com.wegener.terrain.Relief.fbmPublic(warpSeed ^ 0xA3E2L, x, z, WARP_WL, 2, 0.5);
    }

    /** 均匀三次 B 样条权重（节点 i−1..i+2，t∈[0,1)），和为 1、恒非负。 */
    static double[] bspline(double t) {
        double[] out = new double[4];
        bspline(t, out);
        return out;
    }

    static void bspline(double t, double[] out) {
        double t2 = t * t, t3 = t2 * t, m = 1 - t;
        out[0] = m * m * m / 6;
        out[1] = (3 * t3 - 6 * t2 + 4) / 6;
        out[2] = (-3 * t3 + 3 * t2 + 3 * t + 1) / 6;
        out[3] = t3 / 6;
    }

    /** 湿列权重：1=可刻，0=不刻。 */
    static double wet(double x, double z, int mode) {
        switch (mode) {
            case 0: return 1.0;
            case 1: return isWetColumn(x, z) ? 0.0 : 1.0;
            case 2: return widthFade(x, z);
            default: {
                double f = wetField(x, z);
                return isWetColumn(x, z) ? 0.0 : f;     // 硬掩码兜底：节点掩码漏检时仍不刻水列
            }
        }
    }

    /** 与 {@code MacroHydro.waterLevel} 的河道分支同口径（大湖由 apply 中的 a3LakeFade 按高程余量屏蔽，不走 LakeShore 链式求解）。 */
    static boolean isWetColumn(double x, double z) {
        return WaterMask.riverWetColumn(x, z);   // 0115 同口径移到 WaterMask
    }

    /** WET_MODE=2：按河宽归一渐隐。 */
    static double widthFade(double x, double z) {
        double[] prof = MacroHydro.channelProfile(x, z);
        if (prof == null) return 1.0;
        double over = prof[0] - prof[1];
        if (over <= 0) return 0.0;
        return MacroErosion.sstep(0.0, WET_FRAC * prof[1], over);
    }

    // ===== 64 格节点场 =====

    private static final class NodeMemo {
        final long[] dk = new long[256];
        final double[] dv = new double[256];
        final boolean[] dOk = new boolean[256];
        final long[] wk = new long[256];
        final double[] wv = new double[256];
        final boolean[] wOk = new boolean[256];
        final long[] vk = new long[256];
        final double[] vv = new double[256];
        final boolean[] vOk = new boolean[256];
        final long[] rk = new long[256];
        final double[] rv = new double[256];
        final boolean[] rOk = new boolean[256];
        final long[] hk = new long[256];
        final double[] hv = new double[256];
        final boolean[] hOk = new boolean[256];
        final long[] qk = new long[256];
        final double[] qv = new double[256];
        final boolean[] qOk = new boolean[256];
        final double[] bwx = new double[4];
        final double[] bwz = new double[4];
        final double[] kb = new double[2];
        long epoch = 0L;
    }
    private static final ThreadLocal<NodeMemo> NMEMO = ThreadLocal.withInitial(NodeMemo::new);

    private static NodeMemo nMemo(long epoch) {
        NodeMemo m = NMEMO.get();
        if (m.epoch != epoch) {
            java.util.Arrays.fill(m.dOk, false);
            java.util.Arrays.fill(m.wOk, false);
            java.util.Arrays.fill(m.vOk, false);
            java.util.Arrays.fill(m.rOk, false);
            java.util.Arrays.fill(m.hOk, false);
            java.util.Arrays.fill(m.qOk, false);
            m.epoch = epoch;
        }
        return m;
    }

    private static double node(State st, NodeMemo m, long i, long j) {
        long kk = (i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (((int) i) * 31 + (int) j) & 255;
        if (m.dOk[slot] && m.dk[slot] == kk) return m.dv[slot];
        long k = key(i, j);
        Double c = st.depth.get(k);
        double v;
        if (c != null) {
            v = c;
        } else {
            v = nodeUncached(st, m, i, j);
            if (st.depth.size() > NODE_CACHE_MAX) st.depth.clear();
            st.depth.put(k, v);
        }
        m.dk[slot] = kk;
        m.dv[slot] = v;
        m.dOk[slot] = true;
        return v;
    }

    private static double wetNode(State st, NodeMemo m, long i, long j) {
        long kk = (i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (((int) i) * 31 + (int) j) & 255;
        if (m.wOk[slot] && m.wk[slot] == kk) return m.wv[slot];
        double v = wetNode(st, i, j);
        m.wk[slot] = kk;
        m.wv[slot] = v;
        m.wOk[slot] = true;
        return v;
    }

    /** {@code 0.5·val(自) + 0.5·mean(3×3 val)}；val 只需 3×3、raw 只需 5×5 → 局部函数。 */
    private static double nodeUncached(State st, NodeMemo m, long i, long j) {
        double self = valley(st, m, i, j);
        double sum = self;
        for (int dj = -1; dj <= 1; dj++) {
            for (int di = -1; di <= 1; di++) {
                if (di == 0 && dj == 0) continue;
                sum += valley(st, m, i + di, j + dj);
            }
        }
        return 0.5 * self + 0.5 * sum / 9.0;
    }

    private static double valley(State st, NodeMemo m, long i, long j) {
        long kk = (i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (((int) i) * 31 + (int) j) & 255;
        if (m.vOk[slot] && m.vk[slot] == kk) return m.vv[slot];
        long k = key(i, j);
        Double c = st.valley.get(k);
        double v;
        if (c != null) {
            v = c;
        } else {
            double r = raw(st, m, i, j);
            double mx = 0;
            for (int dj = -1; dj <= 1; dj++) {
                for (int di = -1; di <= 1; di++) {
                    if (di == 0 && dj == 0) continue;
                    mx = Math.max(mx, raw(st, m, i + di, j + dj));
                }
            }
            v = r + F * mx;
            if (st.valley.size() > NODE_CACHE_MAX) st.valley.clear();
            st.valley.put(k, v);
        }
        m.vk[slot] = kk;
        m.vv[slot] = v;
        m.vOk[slot] = true;
        return v;
    }

    private static double raw(State st, NodeMemo m, long i, long j) {
        long kk = (i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (((int) i) * 31 + (int) j) & 255;
        if (m.rOk[slot] && m.rk[slot] == kk) return m.rv[slot];
        long k = key(i, j);
        Double c = st.raw.get(k);
        double v;
        if (c != null) {
            v = c;
        } else {
            v = rawUncached(st, m, i, j);
            if (st.raw.size() > NODE_CACHE_MAX) st.raw.clear();
            st.raw.put(k, v);
        }
        m.rk[slot] = kk;
        m.rv[slot] = v;
        m.rOk[slot] = true;
        return v;
    }

    private static double nodeH(State st, NodeMemo m, long i, long j) {
        long kk = (i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (((int) i) * 31 + (int) j) & 255;
        if (m.hOk[slot] && m.hk[slot] == kk) return m.hv[slot];
        long k = key(i, j);
        Double c = st.h64.get(k);
        double h;
        if (c != null) {
            h = c;
        } else {
            double px = i * (double) STEP + HALF, pz = j * (double) STEP + HALF;
            double h1 = MacroTerrain.height(px, pz);
            h = h1 + com.wegener.terrain.Relief.tectonic(px, pz, h1);
            if (st.h64.size() > NODE_CACHE_MAX) st.h64.clear();
            st.h64.put(k, h);
        }
        m.hk[slot] = kk;
        m.hv[slot] = h;
        m.hOk[slot] = true;
        return h;
    }

    /** 节点原始刻深：q512 双线性 × 64 格局部坡度。 */
    private static double rawUncached(State st, NodeMemo m, long i, long j) {
        double hc = nodeH(st, m, i, j);
        if (hc < SEA) return 0.0;                                  // 水下节点不刻
        double x = i * (double) STEP + HALF, z = j * (double) STEP + HALF;
        double gx = (nodeH(st, m, i + 1, j) - nodeH(st, m, i - 1, j)) / (2.0 * STEP);
        double gz = (nodeH(st, m, i, j + 1) - nodeH(st, m, i, j - 1)) / (2.0 * STEP);
        double s = Math.hypot(gx, gz);
        if (s <= 0.0) return 0.0;
        double a = Math.max(A_MIN, qBilinear(m, x, z) * Q_AREA);
        com.wegener.terrain.Geology.atKB(x, z, m.kb);
        double geoMod = (0.58 + 0.85 * m.kb[0])
                      * (0.72 + 1.6 * Math.min(0.45, m.kb[1]));
        double vf = com.wegener.terrain.Relief.youngVolcanoFade(x, z);
        if (vf <= 0.0) return 0.0;
        double alpAtten = 1.0 - 0.40 * MacroErosion.sstep(145.0, 250.0, hc);
        double d = K * geoMod * alpAtten * vf * Math.sqrt(a / A0) * Math.min(S_MAX, s / S0);
        return d < CAP ? d : CAP;
    }

    /** q512 在 512 胞心格上双线性（与 TwoScaleTiming 同式序）。 */
    private static double qBilinear(NodeMemo m, double x, double z) {
        double u = (x - CELL_HALF) / CELL, v = (z - CELL_HALF) / CELL;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double tx = u - i, tz = v - j;
        double q00 = q512(m, i, j), q10 = q512(m, i + 1, j);
        double q01 = q512(m, i, j + 1), q11 = q512(m, i + 1, j + 1);
        double a = q00 + (q10 - q00) * tx;
        double b = q01 + (q11 - q01) * tx;
        return a + (b - a) * tz;
    }

    /** 512 胞累积流量（0132 只查流量，不触发河链水位求解；同步进 NodeMemo）。 */
    private static double q512(NodeMemo m, long ci, long cj) {
        long kk = (ci << 32) ^ (cj & 0xFFFFFFFFL);
        int slot = (((int) ci) * 31 + (int) cj) & 255;
        if (m.qOk[slot] && m.qk[slot] == kk) return m.qv[slot];
        double q = MacroHydro.cellQ((int) ci, (int) cj);
        m.qk[slot] = kk;
        m.qv[slot] = q;
        m.qOk[slot] = true;
        return q;
    }

    // ===== 节点"有水"掩码（WET_MODE=3）=====

    /** 节点掩码双线性：1=可刻，0=膨胀邻域内有水。 */
    static double wetField(double x0, double z0) {
        State st = requireState();
        double x = x0 + warpX(st.seed, x0, z0), z = z0 + warpZ(st.seed, x0, z0);
        double u = (x - HALF) / STEP, v = (z - HALF) / STEP;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        NodeMemo m = nMemo(st.epoch);
        double[] wx = m.bwx, wz = m.bwz;
        bspline(u - i, wx);
        bspline(v - j, wz);   // 0080e：同 depth，双线性 → B 样条（去格线折痕）
        double sum = 0;
        for (int b = 0; b < 4; b++) {
            double row = 0;
            for (int a = 0; a < 4; a++) row += wx[a] * wetNode(st, m, i - 1 + a, j - 1 + b);
            sum += wz[b] * row;
        }
        return sum;
    }

    private static double wetNode(State st, long i, long j) {
        long k = key(i, j);
        Double c = st.wetn.get(k);
        if (c != null) return c;
        double val = 1.0;
        outer:
        for (int dj = -WET_DILATE; dj <= WET_DILATE; dj++) {
            for (int di = -WET_DILATE; di <= WET_DILATE; di++) {
                if (nodeHasWater(st, i + di, j + dj)) { val = 0.0; break outer; }
            }
        }
        if (st.wetn.size() > WET_CACHE_MAX) st.wetn.clear();
        st.wetn.put(k, val);
        return val;
    }

    /** 节点 ±24 内 5×5 采样判"有水"（保守：容差 WET_PAD，宁可多抹也不漏）。 */
    private static boolean nodeHasWater(State st, long i, long j) {
        // 0080j 按节点缓存：wetNode 的 3×3 膨胀让相邻湿节点互相重算对方的 25 点采样（每节点最多算 9 遍）
        long k = key(i, j);
        Boolean c = st.hasw.get(k);
        if (c != null) return c;
        boolean r = nodeHasWaterUncached(i, j);
        if (st.hasw.size() > WET_CACHE_MAX) st.hasw.clear();
        st.hasw.put(k, r);
        return r;
    }

    private static boolean nodeHasWaterUncached(long i, long j) {
        double x0 = i * (double) STEP + HALF, z0 = j * (double) STEP + HALF;
        if (!MacroHydro.mayHaveChannelWaterNear(x0, z0, WET_PAD + 96.0)) return false;
        if (MacroHydro.isChannelWetCoarse(x0, z0, WET_PAD)) return true;
        for (int a = -WET_SAMPLES; a <= WET_SAMPLES; a++) {
            for (int b = -WET_SAMPLES; b <= WET_SAMPLES; b++) {
                if (a == 0 && b == 0) continue;
                // 0097 粗查询（平滑面代替细地形，不进列缓存）：原逐点求细地形占冷启动细地形求值近一半；判定与精确查询 16 万点仅 3 点不同
                if (MacroHydro.isChannelWetCoarse(x0 + a * WET_STEP, z0 + b * WET_STEP, WET_PAD)) return true;
            }
        }
        return false;
    }

    private static long key(long i, long j) {
        return com.wegener.util.HashKeys.of(i, j);
    }
}
