package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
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
 * <p>放在小溪层之后（选址用刻溪后的面），纯函数（种子, 单元）→ 湖表；候选按需评估（查询点落进外廓才选址）、按单元缓存，换种子清空。</p>
 */
final class Ponds {
    private Ponds() {}

    static final double SEA = 63.0;
    static final int CELL = 256;
    static final double R_MIN = 3, R_MAX = 140;   // 半径（格；1 格 ≈ 0.83 km → 约 20 km² … 4 万 km²）
    static final double REACH_MAX = 248;          // 外廓上限 < 单元 256（查询看 3×3 单元，外廓再大会被截成直边）
    static final double TRIES = 40;               // 每单元陆上候选数（满密度）：地球 N(≥A) ≈ 3×10⁵/A（全球陆地）→ 每 4.5 万 km² 约 4.5 个 ≥20 km²；按实测通过率标定（0086 11→13：山形重做后通过率降，三档均只到地球比例 0.48–0.64 倍，重标）；0102 13→40：湖面占陆 0.74–0.99% → 1.6–2.0%（地球 ~2%；原报"4.4% 偏多"是 0080i 旧数）
    static final double CHAIN_R_MIN = 6;          // 0080r 湖串：作为汇入目标的最小半径
    static final int RIM_N = 24;                  // 湖岸取样角数
    static final int HARM = 6;                    // 谐波 k = 2..7
    static final double LOBE = 1.45;              // 谐波形状因子上限（Σ 幅度 ≤ 0.42）
    // 原始候选布局
    static final int I_X = 0, I_Z = 1, I_R = 2, I_EX = 3, I_ANG = 4, I_AMP = 5, I_PH = I_AMP + HARM, I_OUT = I_PH + HARM, RAW_N = I_OUT + 1;

    /** 一个湖：中心、名义半径、形状、湖面、深。 */
    static final class Pond {
        final double cx, cz, r, ex, ang, level, depth, island;
        final double[] amp, ph;
        boolean drain;   // 有出流溪（选址时定）
        boolean inflow;  // 0080r 有湖串溪流入
        Pond(double[] q, double level, double depth) {
            this.cx = q[I_X]; this.cz = q[I_Z]; this.r = q[I_R]; this.ex = q[I_EX]; this.ang = q[I_ANG];
            this.amp = java.util.Arrays.copyOfRange(q, I_AMP, I_AMP + HARM);
            this.ph = java.util.Arrays.copyOfRange(q, I_PH, I_PH + HARM);
            this.level = level; this.depth = depth;
            this.island = 1.5 + 0.04 * r;
        }

        /** 归一化半径 ρ（湖岸 = 1）。椭圆长轴沿 ang。 */
        double rho(double x, double z) {
            double dx = x - cx, dz = z - cz;
            double c = Math.cos(ang), s = Math.sin(ang);
            double u = (dx * c + dz * s) / ex, v = (-dx * s + dz * c) * ex;
            double d = Math.hypot(u, v);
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
            double c = Math.cos(ang), s = Math.sin(ang);
            return new double[]{cx + u * c - v * s, cz + u * s + v * c};
        }
    }

    private static volatile long seed;
    static final ConcurrentHashMap<Long, Object[]> EVAL = new ConcurrentHashMap<>();   // 单元 → 各候选的评估结果（Pond / REJECT / null=未评估）
    static final Object REJECT = new Object();
    private static final ConcurrentHashMap<Long, double[][]> RAW = new ConcurrentHashMap<>();

    static void bindSeed(long s) {
        seed = s;
        EVAL.clear();
        ACC.clear();
        TGT.clear();
        MOK.clear();
        RAW.clear();
    }

    /** 本列小湖湖床（刻低后的地面）：不在湖内返回 h。 */
    static double carve(double x, double z, double h) {
        Pond p = at(x, z);
        if (p == null) return h;
        double rho = p.rho(x, z);
        // 湖内高出湖面 e 的地面：e ≤ c0 刻到湖面下（越高刻得越浅），e > c0 留成湖心岛（岸线在 e = c0 处，连续）
        // 0080q：c0 在湖缘（ρ 0.85→1）收到 0——湖缘外地面与湖内刻面连续（原在 ρ=1 处可有 ~c0 格的台阶）
        double e = h - p.level, c0 = p.island * Math.min(1, (1 - rho) / 0.15);
        if (e > c0) return Math.min(h, p.level + 2 * (e - c0));
        if (c0 <= 1e-9) return h;
        // 0080q：湖区内湖底至少在湖面下 1 格——原刻深随 e 渐浅到 0，缓坡上的湖大半只刻到湖面下零点几格、整数格放不下水，图上只剩一圈湖岸
        return Math.min(h, p.level - Math.max(1.0, p.depth * (1 - rho * rho) * (1 - Math.max(0, e) / c0)));
    }

    /** 小湖水面：湖内且地面低于湖面 → 湖面，否则 NaN。 */
    static double water(double x, double z, double ground) {
        Pond p = at(x, z);
        if (p == null || ground >= p.level) return Double.NaN;
        return p.level;
    }

    /** 0081b 最近小湖 {ρ, 湖面, 半径}（只查外廓 2 倍 + 24 格内的候选；无 → null）——起伏层湖边渐隐、地面不低于湖面用。 */
    static double[] near(double x, double z) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double best = Double.POSITIVE_INFINITY, lv = Double.NaN, rad = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ox = gx + dx, oz = gz + dz;
                double[][] raw = raw(ox, oz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    double reach = 2 * reach(q) + 24;
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    Pond p = eval(ox, oz, i);
                    if (p == null) continue;
                    double rho = p.rho(x, z);
                    if (rho < best) { best = rho; lv = p.level; rad = p.r; }
                }
            }
        }
        return Double.isNaN(lv) ? null : new double[] {best, lv, rad};
    }

    /** 0081b 圆 (x,z,R) 内有无已选中的小湖（湖心距 &lt; R + 湖的外廓）——岛山选址用。 */
    static boolean anyWithin(double x, double z, double rr) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        int span = 1 + (int) Math.ceil(rr / CELL);
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                int ox = gx + dx, oz = gz + dz;
                double[][] raw = raw(ox, oz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    double reach = reach(q);
                    if (Math.hypot(x - q[I_X], z - q[I_Z]) > rr + reach) continue;
                    if (eval(ox, oz, i) != null) return true;
                }
            }
        }
        return false;
    }

    /** 0081a 最近小湖的归一化距离 ρ（只查外廓 1.6 倍内的候选；无 → +∞）。 */
    static double nearRho(double x, double z) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        double best = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ox = gx + dx, oz = gz + dz;
                double[][] raw = raw(ox, oz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    double reach = 1.6 * reach(q);
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    Pond p = eval(ox, oz, i);
                    if (p != null) best = Math.min(best, p.rho(x, z));
                }
            }
        }
        return best;
    }

    /** 覆盖 (x,z) 的湖（ρ < 1），无则 null。候选按需评估：查询点落进某候选外廓才对它选址。 */
    static Pond at(double x, double z) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ox = gx + dx, oz = gz + dz;
                double[][] raw = raw(ox, oz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    double reach = reach(q);
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    Pond p = eval(ox, oz, i);
                    if (p != null && p.rho(x, z) < 1) return p;
                }
            }
        }
        return null;
    }

    /**
     * 0085 小溪追踪用：(x,z) 落进某个能成湖的小湖（半径 ≥6、宏观预筛过、成湖判定只看地形）ρ &lt; 0.9 内 → 该湖的基础湖面（小溪在此汇入），否则 NaN。
     * 只用候选自身几何与 accepted（不依赖小溪层），小溪追踪里调用无循环。src = 出流溪的源湖中心（跳过自己的湖）。
     */
    static double pondJoin(double x, double z, double[] src) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ox = gx + dx, oz = gz + dz;
                double[][] raw = raw(ox, oz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    if (q[I_R] < 6) continue;
                    double reach = reach(q);
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    if (src != null && Math.abs(q[I_X] - src[0]) < 1 && Math.abs(q[I_Z] - src[1]) < 1) continue;
                    // 先判几何（廉价），真进了湖再做成湖判定——成湖判定要沿湖岸一圈求高程，溪每走一步都对路过的候选算一遍会让冷启动 ×3
                    if (new Pond(q, 0, 0).rho(x, z) >= 0.9) continue;
                    double lv = accepted(ox, oz, i);
                    if (!Double.isNaN(lv)) return lv;
                }
            }
        }
        return Double.NaN;
    }

    static double reach(double[] q) {
        return q[I_R] * LOBE * Math.max(q[I_EX], 1 / q[I_EX]);
    }

    private static Object[] evalArr(int gx, int gz, int len) {
        long k = com.wegener.util.HashKeys.of(gx, gz);
        Object[] ev = EVAL.get(k);
        if (ev == null) {
            ev = new Object[len];
            if (EVAL.size() > 100_000) EVAL.clear();
            Object[] prev = EVAL.putIfAbsent(k, ev);
            if (prev != null) ev = prev;
        }
        return ev;
    }

    /** 候选 i 的评估结果（缓存）：让位 / 选址不过 → null。 */
    static Pond eval(int gx, int gz, int i) {
        Object[] ev = evalArr(gx, gz, raw(gx, gz).length);
        Object o = ev[i];
        if (o == null) {
            double[] q = raw(gx, gz)[i];
            double lv0 = accepted(gx, gz, i);
            // 0080r：有湖串溪流入的目标湖，选址不过也成湖（不然溪流进一片空地）：湖面 = 湖岸最低处 − 0.5，
            // 坡上的只在低处成湖（carve 的岛/岸规则）
            double in = q[I_R] >= CHAIN_R_MIN && chainTarget(gx, gz, i) ? inflowLevel(q) : Double.NaN;
            if (Double.isNaN(lv0) && !Double.isNaN(in)) lv0 = rimMin(q) - 0.5;
            Pond p = Double.isNaN(lv0) ? null : withOutlet(q, lv0);
            if (p != null) p.inflow = !Double.isNaN(in);
            o = p == null ? REJECT : p;
            ev[i] = o;
        }
        return o == REJECT ? null : (Pond) o;
    }

    private static final ConcurrentHashMap<Long, double[]> ACC = new ConcurrentHashMap<>();   // 单元 → 各候选的基础湖面（NaN = 不成湖；UNSET = 未算）
    private static final double UNSET = -1e300;

    /**
     * 0080r 候选 i 能否成湖、基础湖面（湖岸最低处 − 0.5）——<b>不依赖小溪层</b>（选址用刻溪前的面）。
     * 小溪的出流溪追踪要问"前面是不是湖"（湖串），若成湖与否又依赖小溪就成了循环；拆开后：成湖与否、基础湖面只看地形，
     * 出流只决定最终湖面（取两者小）。小溪穿过湖岸处湖面高出溪水——那条溪就是湖的天然出口（水接水）。
     */
    static double accepted(int gx, int gz, int i) {
        long k = com.wegener.util.HashKeys.of(gx, gz);
        double[] ac = ACC.get(k);
        if (ac == null) {
            ac = new double[raw(gx, gz).length];
            java.util.Arrays.fill(ac, UNSET);
            if (ACC.size() > 100_000) ACC.clear();
            double[] prev = ACC.putIfAbsent(k, ac);
            if (prev != null) ac = prev;
        }
        double v = ac[i];
        if (v == UNSET) {
            double[] q = raw(gx, gz)[i];
            v = (overlapsBigger(gx, gz, i, q) || !macroOk(gx, gz, i, q)) ? Double.NaN : siteLevel(q);
            ac[i] = v;
        }
        return v;
    }

    private static final ConcurrentHashMap<Long, byte[]> MOK = new ConcurrentHashMap<>();

    static boolean macroOk(int gx, int gz, int i, double[] q) {
        long k = com.wegener.util.HashKeys.of(gx, gz);
        byte[] m = MOK.get(k);
        if (m == null) {
            m = new byte[raw(gx, gz).length];
            if (MOK.size() > 100_000) MOK.clear();
            byte[] prev = MOK.putIfAbsent(k, m);
            if (prev != null) m = prev;
        }
        byte b = m[i];
        if (b == 0) {
            b = (byte) (macroOk(q) ? 2 : 1);
            m[i] = b;
        }
        return b == 2;
    }

    /**
     * 0080r 湖串：(x,z) 落在某个可作汇入目标的候选的 ρ < 0.9 内（源湖除外）→ true，出流溪追到这里就汇入。
     * 只做廉价判断（半径 ≥ CHAIN_R_MIN、宏观面预筛、没被更大的候选挤掉、湖心不在河谷）——追踪时对途经候选做完整选址
     * 要在远处求最终面（W5 实测冷启动 ×2.3）。目标湖自己选址不过也会因"有溪流入"被强制成湖（见 eval / inflowLevel）。
     */
    static boolean chainHit(double x, double z, double srcX, double srcZ) {
        int gx = Math.floorDiv((int) Math.floor(x), CELL), gz = Math.floorDiv((int) Math.floor(z), CELL);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ox = gx + dx, oz = gz + dz;
                double[][] raw = raw(ox, oz);
                for (int i = 0; i < raw.length; i++) {
                    double[] q = raw[i];
                    if (q[I_R] < CHAIN_R_MIN) continue;
                    if (q[I_X] == srcX && q[I_Z] == srcZ) continue;
                    double reach = reach(q);
                    if (Math.abs(x - q[I_X]) > reach || Math.abs(z - q[I_Z]) > reach) continue;
                    if (new Pond(q, 0, 0).rho(x, z) >= 0.9) continue;
                    if (chainTarget(ox, oz, i)) return true;
                }
            }
        }
        return false;
    }

    private static final ConcurrentHashMap<Long, byte[]> TGT = new ConcurrentHashMap<>();   // 单元 → 各候选能否作汇入目标（0 未算 / 1 否 / 2 是）

    /** 可作汇入目标（廉价、确定、不依赖小溪）。 */
    static boolean chainTarget(int gx, int gz, int i) {
        long k = com.wegener.util.HashKeys.of(gx, gz);
        byte[] t = TGT.get(k);
        if (t == null) {
            t = new byte[raw(gx, gz).length];
            if (TGT.size() > 100_000) TGT.clear();
            byte[] prev = TGT.putIfAbsent(k, t);
            if (prev != null) t = prev;
        }
        if (t[i] == 0) {
            double[] q = raw(gx, gz)[i];
            boolean ok = q[I_R] >= CHAIN_R_MIN && !overlapsBigger(gx, gz, i, q) && macroOk(gx, gz, i, q)
                && !MacroHydro.hasChannel(q[I_X], q[I_Z]) && Double.isNaN(MacroHydro.lakeWaterLevel(q[I_X], q[I_Z]));
            t[i] = (byte) (ok ? 2 : 1);
        }
        return t[i] == 2;
    }

    /** 流入本湖的湖串溪（出流溪追到本湖汇入）末端的最低水位；没有 → NaN。 */
    static double inflowLevel(double[] q) {
        Pond sh = new Pond(q, 0, 0);
        int c0x = Math.floorDiv((int) Math.floor(q[I_X]), Creeks.CELL), c0z = Math.floorDiv((int) Math.floor(q[I_Z]), Creeks.CELL);
        double lv = Double.NaN;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (Creeks.Creek c : Creeks.creeksOf(c0x + dx, c0z + dz)) {
                    if (c.joinLv != Double.NEGATIVE_INFINITY) continue;          // 只看湖串溪
                    int n = c.xs.length - 1;
                    if (sh.rho(c.xs[n], c.zs[n]) >= 0.95) continue;
                    double e = c.eff()[n];
                    lv = Double.isNaN(lv) ? e : Math.min(lv, e);
                }
            }
        }
        return lv;
    }

    /**
     * 原始候选（只看种子、解析宏观面与小溪线，不看最终地形——判重叠用，避免互相依赖）。
     * 排水湖：本单元内的小溪节点按 P_NODE 放；渗流湖：均匀撒 TRIES_SEEP 个、按 seepKeep(r) 留。
     */
    static double[][] raw(int gx, int gz) {
        long key = com.wegener.util.HashKeys.of(gx, gz);
        double[][] cached = RAW.get(key);
        if (cached != null) return cached;
        double dens = climate(gx, gz);
        List<double[]> out = new ArrayList<>();
        int n = (int) Math.floor(TRIES * dens + hash01(gx, gz, 999));
        double cold = coldness(gx, gz);
        for (int i = 0; i < n; i++) {
            double r = radius(hash01(gx, gz, 10 * i + 1));
            if (r < 0) continue;
            double cx = (gx + hash01(gx, gz, 10 * i + 2)) * CELL, cz = (gz + hash01(gx, gz, 10 * i + 3)) * CELL;
            if (MacroTerrain.height(cx, cz) < SEA + 2) continue;   // 海上的候选不占位（解析面，廉价）
            double ratio = 1 + 1.5 * hash01(gx, gz, 10 * i + 4);
            double ang = Math.PI * hash01(gx, gz, 10 * i + 5);
            if (cold > 0.5) ang = iceFlow(cx, cz) + 0.35 * (hash01(gx, gz, 10 * i + 7) - 0.5);   // 冰川湖区：顺冰流方向成群
            out.add(shapeOf(gx, gz, 1_000_000L + i, cx, cz, r, ratio, ang));
        }
        cached = out.toArray(new double[0][]);
        if (RAW.size() > 100_000) RAW.clear();
        RAW.put(key, cached);
        return cached;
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
    static double pOut(double r) {
        return sstep((r - 8) / 7);   // r ≤ 8（~140 km²）为 0 → r ≥ 15 为 1。0080r 试过 6→12：中等湖相连 8%→20%，但出流溪追踪量翻倍、W5 冷启动 ×2
    }

    /** 出口：宏观面上湖岸（ρ=1.15，24 点）最低的方向，{湖内 ρ=0.9 点, 湖岸外 ρ=1.15 溢出点}。只用原始候选（Creeks 撒溪源用，不能依赖选址）。 */
    static double[][] outletStart(double[] q) {
        Pond sh = new Pond(q, 0, 0);
        double best = Double.MAX_VALUE, bt = 0;
        for (int k = 0; k < RIM_N; k++) {
            double th = 2 * Math.PI * k / RIM_N;
            double[] p = sh.point(1.15, th);
            double h = MacroTerrain.height(p[0], p[1]);
            if (h < best) { best = h; bt = th; }
        }
        return new double[][]{sh.point(0.9, bt), sh.point(1.15, bt)};
    }

    /** 宏观面预筛（与 site 同口径）：明显不会成湖的候选不撒出口溪（省追踪）。 */
    static boolean macroOk(double[] q) {
        Pond sh = new Pond(q, 0, 0);
        double r = q[I_R], tol = 1.2 * rimTol(r) + 2;
        double hc0 = MacroTerrain.height(q[I_X], q[I_Z]), cTolM = 1.2 * centerTol(r) + 2;
        double mlo = Double.MAX_VALUE, mhi = -Double.MAX_VALUE;
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < RIM_N; k++) {
                if ((pass == 0) != ((k & 3) == 0)) continue;
                double[] p = sh.point(1.1, 2 * Math.PI * k / RIM_N);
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

    private static double[] shapeOf(int gx, int gz, long tag, double cx, double cz, double r, double ratio, double ang) {
        double[] q = new double[RAW_N];
        q[I_X] = cx; q[I_Z] = cz; q[I_R] = r;
        double cap = Math.pow(REACH_MAX / (LOBE * r), 2);                 // 外廓 ≤ REACH_MAX
        q[I_EX] = Math.sqrt(Math.max(1, Math.min(ratio, cap)));
        q[I_ANG] = ang;
        for (int k = 0; k < HARM; k++) {
            q[I_AMP + k] = 0.15 / Math.pow(k + 1, 0.8) * hash01(gx, gz, tag * 31 + 101 + k);
            q[I_PH + k] = 2 * Math.PI * hash01(gx, gz, tag * 31 + 201 + k);
        }
        q[I_OUT] = hash01(gx, gz, tag * 31 + 301) < pOut(r) ? 1 : 0;
        return q;
    }

    /** 密度系数：降水 0.30→0.55 由 0 升到 1；寒冷（冰川湖区）再 ×(1 + 1.5·冷度)。 */
    static double climate(int gx, int gz) {
        double x = (gx + 0.5) * CELL, z = (gz + 0.5) * CELL;
        // 0109 0.30–0.55 → 0.38–0.68（用户选 A：湖集中在湿润/寒冷区）：TRIES 40 后新增的湖多落在半干旱区（降水 0.3–0.5），无大河的半干旱高原上
        // 小湖成片、小溪全围着小湖一簇簇长（用户种子 4974871473676422092 (1720,5466)"河流集中的地方很集中，分散的地方又很分散"）
        // 0117 0.38–0.68 → 0.27–0.56：降水行进方向修正后分布整体变干，按同分位映射（旧阈值在陆地降水第 51 / 88 百分位，4 种子），湖仍集中在湿润一半的陆地
        double wet = sstep((MacroClimate.precipitation(x, z) - 0.27) / 0.29);
        return wet * (1 + 3.0 * coldness(gx, gz));   // 0109 寒冷加权 1.5→3（地球的湖多在曾受冰川作用的寒冷区）
    }

    static double coldness(int gx, int gz) {
        return sstep((6 - MacroClimate.temperature((gx + 0.5) * CELL, (gz + 0.5) * CELL)) / 10);
    }

    /** 区域冰流方向（~8000 格尺度平滑变化的角度场）。 */
    static double iceFlow(double x, double z) {
        double u = x / 8192, v = z / 8192;
        long ix = (long) Math.floor(u), iz = (long) Math.floor(v);
        double fx = u - ix, fz = v - iz;
        fx = fx * fx * (3 - 2 * fx); fz = fz * fz * (3 - 2 * fz);
        double sx = 0, sz = 0;
        for (int b = 0; b <= 1; b++) {
            for (int a = 0; a <= 1; a++) {
                double w = (a == 0 ? 1 - fx : fx) * (b == 0 ? 1 - fz : fz);
                double t = 2 * Math.PI * hash01(ix + a, iz + b, 0x1CEL);
                sx += w * Math.cos(t); sz += w * Math.sin(t);
            }
        }
        return Math.atan2(sz, sx);
    }

    /** 与更大的原始候选（半径大者优先，同半径按单元序、编号）外廓相交 → 让位。只看原始候选 → 无递归依赖。 */
    static boolean overlapsBigger(int gx, int gz, int i, double[] q) {
        double rq = reach(q);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ox = gx + dx, oz = gz + dz;
                boolean earlierCell = oz < gz || (oz == gz && ox < gx), same = ox == gx && oz == gz;
                double[][] other = raw(ox, oz);
                for (int j = 0; j < other.length; j++) {
                    if (same && j == i) continue;
                    double[] o = other[j];
                    boolean wins = o[I_R] > q[I_R] || (o[I_R] == q[I_R] && (earlierCell || (same && j < i)));
                    if (!wins) continue;
                    if (Math.hypot(o[I_X] - q[I_X], o[I_Z] - q[I_Z]) < rq + reach(o) + 4) return true;
                }
            }
        }
        return false;
    }

    /** 选址。通过则定湖面与深。 */
    /** 选址（只看地形，不看小溪）：通过则返回基础湖面，否则 NaN。 */
    private static double siteLevel(double[] q) {
        double cx = q[I_X], cz = q[I_Z], r = q[I_R];
        // 廉价预筛（只用解析宏观面，不碰水文）：最终面在宏观面上再刻沟谷、起伏只增不减，宏观面就已超限的不必再算。
        // 大湖岸点离区块远（~100–250 格），每个点求最终面都要连带求解新的水文粗格——W5 实测一个 r=101 的候选让冷启动 +45 ms/chunk
        if (MacroHydro.hasChannel(cx, cz)) return Double.NaN;
        if (!Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) return Double.NaN;
        Pond shape = new Pond(q, 0, 0);
        double[] rx = new double[RIM_N], rz = new double[RIM_N];
        for (int k = 0; k < RIM_N; k += 4) {
            double[] p = shape.point(1.1, 2 * Math.PI * k / RIM_N);
            rx[k] = p[0]; rz[k] = p[1];
            if (MacroHydro.hasChannel(rx[k], rz[k])) return Double.NaN;
            if (!Double.isNaN(MacroHydro.lakeWaterLevel(rx[k], rz[k]))) return Double.NaN;
        }
        double hc = surf(cx, cz);
        if (hc < SEA + 3) return Double.NaN;
        double rTol = rimTol(r), cTol = centerTol(r);
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < RIM_N; k++) {
                if ((pass == 0) != ((k & 3) == 0)) continue;
                if (pass != 0) {
                    double[] p = shape.point(1.1, 2 * Math.PI * k / RIM_N);
                    rx[k] = p[0]; rz[k] = p[1];
                }
                double h = surf(rx[k], rz[k]);
                if (h - 0.5 < SEA + 2) return Double.NaN;
                lo = Math.min(lo, h); hi = Math.max(hi, h);
                if (hi - lo > rTol) return Double.NaN;                    // 湖岸起伏大 = 坡上，不是洼地
                if (hc > lo + cTol) return Double.NaN;                 // 湖心高出湖岸 = 小丘
            }
        }
        return lo - 0.5;
    }

    /** 湖岸（ρ=1.1，24 点）最低地面。 */
    private static double rimMin(double[] q) {
        Pond shape = new Pond(q, 0, 0);
        double lo = Double.MAX_VALUE;
        for (int k = 0; k < RIM_N; k++) {
            double[] p = shape.point(1.1, 2 * Math.PI * k / RIM_N);
            lo = Math.min(lo, surf(p[0], p[1]));
        }
        return lo;
    }

    /**
     * 接出流：本湖出口为源的出流溪（Creeks 追出的、接上溪/河/湖/海才有）→ 标记有出流。
     * 0080r：湖面不再取"min(湖岸最低处 − 0.5, 溪出湖处水位)"——溪水位按廉价面追踪、比真实地面低几格（LOCAL_CUT 3），
     * 湖面跟着降 2–3 格，平地上的湖内地面大多高出这么多，湖几乎消失（水文图实证）。出湖处溪水比湖面低一点，成出口跌水。
     */
    private static Pond withOutlet(double[] q, double level0) {
        double cx = q[I_X], cz = q[I_Z];
        Pond shape = new Pond(q, 0, 0);
        double level = level0;
        boolean drain = false;
        if (q[I_OUT] > 0.5) {
            double[] st = outletStart(q)[0];
            for (Creeks.Creek c : Creeks.creeksOf(Math.floorDiv((int) Math.floor(cx), Creeks.CELL), Math.floorDiv((int) Math.floor(cz), Creeks.CELL))) {
                if (Math.abs(c.xs[0] - st[0]) > 1e-6 || Math.abs(c.zs[0] - st[1]) > 1e-6) continue;
                double[] eff = c.eff();
                for (int j = 0; j < c.xs.length; j++) {
                    if (shape.rho(c.xs[j], c.zs[j]) >= 1) { drain = true; break; }
                }
                break;
            }
        }
        if (level < SEA + 2) return null;
        Pond p = new Pond(q, level, Math.min(14, 1.5 + 0.12 * q[I_R]));
        p.drain = drain;
        return p;
    }

    private static double rimTol(double r) { return 2 + 0.15 * r; }

    private static double centerTol(double r) { return 1.5 + 0.06 * r; }

    /** 选址用的面：刻溪前的最终面（0080r：不依赖小溪层，见 accepted）。 */
    private static double surf(double x, double z) {
        return MacroErosion.baseFinal(x, z);
    }

    /** 渲染/探针：单元 (gx,gz) 的湖 {cx, cz, r, level, 有出流?1:0, 有湖串入流?1:0}。 */
    static List<double[]> list(int gx, int gz) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < raw(gx, gz).length; i++) {
            Pond p = eval(gx, gz, i);
            if (p != null) out.add(new double[]{p.cx, p.cz, p.r, p.level, p.drain ? 1 : 0, p.inflow ? 1 : 0});
        }
        return out;
    }

    static double hash01(long a, long b, long c) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL + c * 0x2545F4914F6CDD1DL + 0x50D5L;
        h ^= h >>> 31; h *= 0x7FB5D329728EA185L; h ^= h >>> 27; h *= 0x81DADEF4BC2DD44DL; h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    static double sstep(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }
}
