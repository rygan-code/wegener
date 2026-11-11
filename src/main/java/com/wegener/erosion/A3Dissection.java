package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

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
    static final double K = 24.0;   // 0111 18→24（高地河谷下切加深）         // 解剖强度（激进备选 24/50）
    static final double CAP = 40.0;        // raw 封顶（不是场的上界：val 再加 0.35×max）
    static final double A0 = 64.0;         // 面积归一
    static final double S0 = 0.12;         // 坡度归一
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

    /** 缓存上限（每节点 4096 格² → 300k ≈ 1.2e9 格²，远超单存档探索面）。 */
    static final int NODE_CACHE_MAX = 300_000;
    static final int WET_CACHE_MAX = 200_000;

    private static final ConcurrentHashMap<Long, Double> RAW = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> DEPTH = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> WETN = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Boolean> HASW = new ConcurrentHashMap<>();   // 0080j
    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    private A3Dissection() {}

    /** P6：与 MacroTerrain/MacroHydro/MacroErosion 同种子生命周期（由 MacroErosion.bindSeed 转调）。 */
    static void bindSeed(long seed) {
        BOUND_SEED.set(seed);
        warpSeed = seed;
        RAW.clear();
        DEPTH.clear();
        WETN.clear();
        HASW.clear();
    }

    private static void requireBound() {
        if (BOUND_SEED.get() == Long.MIN_VALUE) throw new IllegalStateException("A3Dissection 种子未绑定"); // P5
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
        double d = depth(x, z);
        if (d <= 0) return h;
        double w = wet(x, z, wetMode);
        if (w <= 0) return h;                           // 湿列：完全不刻
        double dd = d * w;
        if (seaMode == 1) dd *= MacroErosion.sstep(0.0, HEAD, h - SEA);   // 离海余量渐隐
        // 0090 破火山口底不解剖（湖相沉积平原）：口径 1.1 倍内 0、1.4 倍外全幅——64 格节点刻深 + 湿节点整格屏蔽在平坦盆底露出方岛、直边沟，
        // 破火山口湖一淹就成方形小岛与直边水汊（实测 2115 (5190,7640)：A3 刻低 11–15 格）
        double[] ca = com.wegener.terrain.macro.MacroTerrain.calderaAt(x, z);
        if (ca != null) dd *= MacroErosion.sstep(1.1, 1.4, ca[1]);
        double out = h - dd;
        return out < SEA ? SEA : out;                   // 数值兜底（SEA_MODE=1 下不会触发）
    }

    /** 列刻深（64 格节点场，三次 B 样条）。公开：门禁/墙普查按"是否被 A3 刻过"分类时用。
     *  0080e：原为双线性——高度连续但坡度在 64 格格线上折（刻深 ~54 格 → 光照下成棋盘方块纹）。
     *  B 样条 C2、权重非负（不过冲、刻深不出负值），代价是 4×4 节点（节点有缓存）。 */
    public static double depth(double x0, double z0) {
        double x = x0 + warpX(x0, z0), z = z0 + warpZ(x0, z0);
        double u = (x - HALF) / STEP, v = (z - HALF) / STEP;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double[] wx = bspline(u - i), wz = bspline(v - j);
        double sum = 0;
        for (int b = 0; b < 4; b++) {
            double row = 0;
            for (int a = 0; a < 4; a++) row += wx[a] * node(i - 1 + a, j - 1 + b);
            sum += wz[b] * row;
        }
        return sum;
    }

    /**
     * 0096 节点场查询点域扭曲（刻深与湿掩码共用同一场，保护区跟着移）：B 样条仍沿 64 格轴向，平坦浅水处
     * 刻深等值线 = 水岸线，露出方岛、直边水汊；扭曲 ±~6 格（峰 ~18）把轴向打散。
     */
    static final double WARP_A = 12, WARP_WL = 220;
    private static volatile long warpSeed;

    static double warpX(double x, double z) {
        return WARP_A * com.wegener.terrain.Relief.fbmPublic(warpSeed ^ 0xA3E1L, x, z, WARP_WL, 2, 0.5);
    }

    static double warpZ(double x, double z) {
        return WARP_A * com.wegener.terrain.Relief.fbmPublic(warpSeed ^ 0xA3E2L, x, z, WARP_WL, 2, 0.5);
    }

    /** 均匀三次 B 样条权重（节点 i−1..i+2，t∈[0,1)），和为 1、恒非负。 */
    static double[] bspline(double t) {
        double t2 = t * t, t3 = t2 * t, m = 1 - t;
        return new double[] {m * m * m / 6, (3 * t3 - 6 * t2 + 4) / 6, (-3 * t3 + 3 * t2 + 3 * t + 1) / 6, t3 / 6};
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

    /** 与 {@code MacroHydro.waterLevel} 的河道分支同口径（不含湖：湖要链式求解，太贵——见设计 §7 风险 R4）。 */
    static boolean isWetColumn(double x, double z) {
        double[] prof = MacroHydro.channelProfile(x, z);   // CHCOLS 缓存，1 次查表
        return prof != null && prof[4] < 0.5 && prof[0] <= prof[1] - 1.0;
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

    private static double node(long i, long j) {
        long k = key(i, j);
        Double c = DEPTH.get(k);
        if (c != null) return c;
        double v = nodeUncached(i, j);
        if (DEPTH.size() > NODE_CACHE_MAX) DEPTH.clear();
        DEPTH.put(k, v);
        return v;
    }

    /** {@code 0.5·val(自) + 0.5·mean(3×3 val)}；val 只需 3×3、raw 只需 5×5 → 局部函数。 */
    private static double nodeUncached(long i, long j) {
        double self = valley(i, j);
        double sum = self;
        for (int dj = -1; dj <= 1; dj++) {
            for (int di = -1; di <= 1; di++) {
                if (di == 0 && dj == 0) continue;
                sum += valley(i + di, j + dj);
            }
        }
        return 0.5 * self + 0.5 * sum / 9.0;
    }

    private static double valley(long i, long j) {
        double r = raw(i, j);
        double mx = 0;
        for (int dj = -1; dj <= 1; dj++) {
            for (int di = -1; di <= 1; di++) {
                if (di == 0 && dj == 0) continue;
                mx = Math.max(mx, raw(i + di, j + dj));
            }
        }
        return r + F * mx;
    }

    private static double raw(long i, long j) {
        long k = key(i, j);
        Double c = RAW.get(k);
        if (c != null) return c;
        double v = rawUncached(i, j);
        if (RAW.size() > NODE_CACHE_MAX) RAW.clear();
        RAW.put(k, v);
        return v;
    }

    /** 节点原始刻深：q512 双线性 × 64 格局部坡度。 */
    private static double rawUncached(long i, long j) {
        requireBound();
        double x = i * (double) STEP + HALF, z = j * (double) STEP + HALF;
        double hc = MacroTerrain.height(x, z);
        if (hc < SEA) return 0.0;                                  // 水下节点不刻
        double gx = (MacroTerrain.height(x + STEP, z) - MacroTerrain.height(x - STEP, z)) / (2.0 * STEP);
        double gz = (MacroTerrain.height(x, z + STEP) - MacroTerrain.height(x, z - STEP)) / (2.0 * STEP);
        double s = Math.hypot(gx, gz);
        double a = Math.max(A_MIN, qBilinear(x, z) * Q_AREA);
        double d = K * Math.sqrt(a / A0) * Math.min(S_MAX, s / S0);
        return d < CAP ? d : CAP;
    }

    /** q512 在 512 胞心格上双线性（与 TwoScaleTiming 同式序）。 */
    private static double qBilinear(double x, double z) {
        double u = (x - CELL_HALF) / CELL, v = (z - CELL_HALF) / CELL;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double tx = u - i, tz = v - j;
        double q00 = q512(i, j), q10 = q512(i + 1, j);
        double q01 = q512(i, j + 1), q11 = q512(i + 1, j + 1);
        double a = q00 + (q10 - q00) * tx;
        double b = q01 + (q11 - q01) * tx;
        return a + (b - a) * tz;
    }

    /** 512 胞累积流量（MacroHydro 已解缓存命中；cellInfo[1] 即 q）。 */
    private static double q512(long ci, long cj) {
        return MacroHydro.cellInfo((ci + 0.5) * CELL, (cj + 0.5) * CELL)[1];
    }

    // ===== 节点"有水"掩码（WET_MODE=3）=====

    /** 节点掩码双线性：1=可刻，0=膨胀邻域内有水。 */
    static double wetField(double x0, double z0) {
        double x = x0 + warpX(x0, z0), z = z0 + warpZ(x0, z0);
        double u = (x - HALF) / STEP, v = (z - HALF) / STEP;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double[] wx = bspline(u - i), wz = bspline(v - j);   // 0080e：同 depth，双线性 → B 样条（去格线折痕）
        double sum = 0;
        for (int b = 0; b < 4; b++) {
            double row = 0;
            for (int a = 0; a < 4; a++) row += wx[a] * wetNode(i - 1 + a, j - 1 + b);
            sum += wz[b] * row;
        }
        return sum;
    }

    private static double wetNode(long i, long j) {
        long k = key(i, j);
        Double c = WETN.get(k);
        if (c != null) return c;
        double val = 1.0;
        outer:
        for (int dj = -WET_DILATE; dj <= WET_DILATE; dj++) {
            for (int di = -WET_DILATE; di <= WET_DILATE; di++) {
                if (nodeHasWater(i + di, j + dj)) { val = 0.0; break outer; }
            }
        }
        if (WETN.size() > WET_CACHE_MAX) WETN.clear();
        WETN.put(k, val);
        return val;
    }

    /** 节点 ±24 内 5×5 采样判"有水"（保守：容差 WET_PAD，宁可多抹也不漏）。 */
    private static boolean nodeHasWater(long i, long j) {
        // 0080j 按节点缓存：wetNode 的 3×3 膨胀让相邻湿节点互相重算对方的 25 点采样（每节点最多算 9 遍）
        long k = key(i, j);
        Boolean c = HASW.get(k);
        if (c != null) return c;
        boolean r = nodeHasWaterUncached(i, j);
        if (HASW.size() > WET_CACHE_MAX) HASW.clear();
        HASW.put(k, r);
        return r;
    }

    private static boolean nodeHasWaterUncached(long i, long j) {
        double x0 = i * (double) STEP + HALF, z0 = j * (double) STEP + HALF;
        for (int a = -WET_SAMPLES; a <= WET_SAMPLES; a++) {
            for (int b = -WET_SAMPLES; b <= WET_SAMPLES; b++) {
                // 0097 粗查询（平滑面代替细地形，不进列缓存）：原逐点求细地形占冷启动细地形求值近一半；判定与精确查询 16 万点仅 3 点不同
                double[] prof = MacroHydro.channelProfileCoarse(x0 + a * WET_STEP, z0 + b * WET_STEP);
                if (prof != null && prof[4] < 0.5 && prof[0] <= prof[1] + WET_PAD) return true;
            }
        }
        return false;
    }

    private static long key(long i, long j) {
        return com.wegener.util.HashKeys.of(i, j);
    }
}
