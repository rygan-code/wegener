package com.wegener.climate;

import com.wegener.terrain.macro.MacroTerrain;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * W2 气候层（决策0055）：在宏观地形上计算的纯函数气候场（SPEC §3.4/§5.3——屏障已存在，迎风/背风成立）。
 *
 * <p>温度 = 纬度（周期 24000，赤道→极地 12000 = 4 主带 × 3000，三角波对称）线性 28→−25°C
 * − 递减率 6°C/100格（标定至 W1 高程谱：温带雪线 ≈ h250、极地海平面雪原；SPEC 雪线 140 为
 * 早期原型旧标尺，重标登记 D5）。
 * 降水 = 纬度带（ITCZ 湿-副热带干-温带湿-极地干）× 迎风水分行进：沿上风方向 6144 格逐格结算
 * （陆上地形抬升耗水、海上补水 0.15/格）——雨影在山后成立。风带：信风/西风/极风（纯纬向，W2 近似）。</p>
 *
 * <p>性能：256 格粗格缓存（ConcurrentHashMap，确定性重算，超限清空）——群系查询为每 quart 一次，
 * 命中路径 = 哈希查找 + 分类。纯函数 (种子,x,z)→气候；种子与 MacroTerrain 同生命周期绑定（P6）。</p>
 */
public final class MacroClimate {

    // ===== 纬度与温度（SPEC §3.4）=====
    static final double LAT_PERIOD = 24000;   // 纬度周期：赤道 z≡0 mod 24000，极地 z≡12000
    static final double T_EQUATOR = 28, T_POLE = -25;
    static final double TEMP_LAT_POWER = 1.5;   // 0057：温度-纬度幂曲线（线性曾使寒带占 47%）
    static final double LAPSE_PER_BLOCK = 0.06;      // 6°C/100格（重标定：温带雪线 h≈250）
    static final double TEMP_NOISE_AMP = 2.0, TEMP_NOISE_WL = 1024;   // 有机边界（不破单调：±2 < 带间差）

    // ===== 降水 =====
    static final double PRECIP_NOISE_AMP = 0.05, PRECIP_NOISE_WL = 2560;   // 0056b：λ1536→2560——群系边界指状交错（碎片化批评）
    static final int WIND_CELLS = 64;                // 0055b：24→64（16384 格=大陆宽度级；短行进够不到远海）
    static final double MOIST_RECHARGE = 0.15;       // 海上每格补水
    static final double LAND_RAINOUT = 0.022;        // 0055b：陆上基础降水损耗/格——大陆性的载体（湿气团随距海衰减；平坦陆地原永不缺水）
    static final double ORO_DEPLETE_PER_BLOCK = 0.0022;  // 陆上抬升耗水（每格高差）
    static final double ORO_LOCAL_LIFT_PER_BLOCK = 0.004;  // 本格迎风坡增量

    // ===== 粗格缓存 =====
    static final int CELL = 256;
    static final int CACHE_MAX = 400_000;            // 超限清空（确定性重算，P6 不受影响）
    private static final ConcurrentHashMap<Long, Cell> CELLS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Double> HCELLS = new ConcurrentHashMap<>();   // 0075：格心高程（无水汽）
    private static final AtomicLong BOUND_SEED = new AtomicLong(Long.MIN_VALUE);

    /** 粗格气候：h=地表高程，t=地表温度°C，p=降水 0..1。 */
    static final class Cell {
        final double h, t, p;
        Cell(double h, double t, double p) { this.h = h; this.t = t; this.p = p; }
    }

    private MacroClimate() {}

    public static void bindSeed(long seed) {
        memoGen++;   // 0080s：线程内格心高程小缓存作废
        BOUND_SEED.set(seed);
        HCELLS.clear();
        CELLS.clear();   // 0055b：缓存必须随种子失效——多种子进程（门禁/探针）曾读到跨种子陈旧水分（D5 实证 ΔP 塌缩）
    }

    public static long seed() {   // 0065：公开（BiomeSource 列记忆的种子失效判据）
        long s = BOUND_SEED.get();
        if (s == Long.MIN_VALUE) {
            throw new IllegalStateException("MacroClimate 种子未绑定"); // P5
        }
        return s;
    }

    /** 纬度 0=赤道 1=极地（三角波，周期 24000）。 */
    public static double latitude01(double z) {
        double t = Math.floorMod((long) z, (long) LAT_PERIOD);
        return Math.abs(t - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
    }

    /** 主导风向的上风单位向量（纯纬向：信风从东、西风从西、极风从东；W2 近似）。 */
    /** 主导风向的上风单位向量（纯纬向：信风从东、西风从西、极风从东；W2 近似；探针/门禁用）。 */
    public static double upwindXPublic(double lat01) {
        return upwindX(lat01);
    }

    static double upwindX(double lat01) {
        boolean tropical = lat01 < 0.375, polar = lat01 > 0.625;
        return (tropical || polar) ? 1.0 : -1.0;   // 带外（兼容旧探针）
    }

    /** 006c：连续风向矢量（信风 θ0 → 西风 θπ → 极风 θ2π，经副热带高压/极锋带平滑旋转）——
     *  硬切换曾在 lat01=0.375/0.625 产生全图降水跳线（|ΔP|≈0.33，用户"奇怪的线"）。 */
    static double[] windUpwind(double lat01) {
        double theta;
        if (lat01 <= 0.325) theta = 0;
        else if (lat01 < 0.425) theta = Math.PI * (lat01 - 0.325) / 0.10;
        else if (lat01 <= 0.575) theta = Math.PI;
        else if (lat01 < 0.675) theta = Math.PI + Math.PI * (lat01 - 0.575) / 0.10;
        else theta = 2 * Math.PI;
        return new double[] {Math.cos(theta), Math.sin(theta)};
    }

    /** 纬度带基准降水（赤道/温带湿，副热带/亚极地干，极地荒漠锥化——cos 四峰在极点取峰值曾让极地最湿，D5 实证雪针叶环带）。 */
    static double latitudePrecip(double lat01) {
        double p = 0.55 + 0.45 * Math.cos(lat01 * Math.PI * 4.0)   // 赤道/温带湿，副热带/亚极地干
            - 0.25 * Math.exp(-Math.pow((lat01 - 0.5) * 6.0, 2))   // 副极地小谷
            + 0.30 * Math.exp(-Math.pow((lat01 - 0.75) * 8.0, 2)); // 0058：副极地降水肩——真实 60-70° 低温低蒸发，泰加林覆盖（cos 干谷曾压到 0.19 使雪泰加不可达）
        double t = Math.min(1, Math.max(0, (lat01 - 0.80) / 0.20));
        return p * (1 - 0.85 * t * t * (3 - 2 * t));               // 极地锥化到 15%（极地荒漠）
    }

    /** 地表温度（°C，含递减与小噪声）。 */
    public static double temperature(double x, double z) {
        long seed = seed();
        double lat = latitude01(z);
        double base = T_EQUATOR + (T_POLE - T_EQUATOR) * Math.pow(lat, TEMP_LAT_POWER);
        // 0057：线性→幂 1.5（用户"寒带减少一点"）——线性 T<0 占 47%，幂曲线 34%（≈真实地球年均零下纬度占比；
        // 辐射-纬度关系本身凸形：赤道端平、极地端陡）
        double h = MacroTerrain.height(x, z);
        double noise = TEMP_NOISE_AMP * valueNoise(seed ^ 0xC11A7L, x, z, TEMP_NOISE_WL);
        return base - LAPSE_PER_BLOCK * Math.max(0, h - 63) + noise;
    }

    /** 降水（0..1，纬度带 × 迎风水分 + 本格迎风坡增量）。
     *  0055c：粗格场双线性插值——分段常数曾在群系边界产生 256 格锯齿台阶（用户批评；D5 剖面实证 P 每 256 格一跳）。 */
    public static double precipitation(double x, double z) {
        long seed = seed();
        double lat = latitude01(z);
        double[] wind = windUpwind(lat);
        double[] here = cellBilinear(x, z);
        double[] prev = cellBilinear(x + wind[0] * CELL, z + wind[1] * CELL);   // 上风格（沿风向矢量）
        double lift = Math.max(0, here[0] - prev[0]);
        double noise = PRECIP_NOISE_AMP * valueNoise(seed ^ 0xC11B3L, x, z, PRECIP_NOISE_WL);
        return clamp01(latitudePrecip(lat) * (0.25 + 0.75 * here[1]) + ORO_LOCAL_LIFT_PER_BLOCK * lift + noise);
    }

    /** 地表高程（地形层透传）。 */
    public static double surfaceHeight(double x, double z) {
        return MacroTerrain.height(x, z);
    }

    /** 局部陡度 0..1（±128 格邻域最大高差 / 120 归一——海岸石滩与山地判定用）。 */
    public static double steepness(double x, double z) {
        double h = MacroTerrain.height(x, z);
        double m = 0;
        for (int d = 0; d < 4; d++) {
            double a = d * Math.PI / 2;
            m = Math.max(m, Math.abs(MacroTerrain.height(x + Math.cos(a) * 128, z + Math.sin(a) * 128) - h));
        }
        return Math.min(1, m / 120);
    }

    /** 气候区（分类主体在 ClimateZone.classify——离线可测）。
     *  0056c：高程/陡度输入用平滑场（cellBilinear）——精确高程在地形噪声下于深度阈值（−30）和
     *  山地带阈值附近抖动，曾产深洋变体孤点 745 个/石岸 646 个（用户"散点"批评）。地形渲染层不受影响。 */
    public static ClimateZone classify(double x, double z) {
        // 0061：水系覆盖——水柱→河/冻河；河廊加成→干旱区绿洲带（P→水网→群系单向，无环）
        double wl = com.wegener.hydro.MacroHydro.waterLevel(x, z);
        if (!Double.isNaN(wl)) {
            return temperature(x, z) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
        }
        double[] sm = smoothedClassification(x, z);
        double t = temperature(x, z) + LAPSE_PER_BLOCK * Math.max(0, surfaceHeight(x, z) - 63)
                 - LAPSE_PER_BLOCK * Math.max(0, sm[0] - 63);   // 温度换算到平滑高程（公开接口保持精确高程口径）
        double steep = 0;
        for (int d = 0; d < 2; d++) {
            double dx = d == 0 ? CELL : 0, dz = d == 0 ? 0 : CELL;
            steep = Math.max(steep, Math.abs(sm[0] - cellBilinear(x + dx, z + dz)[0]));
        }
        double p = precipitation(x, z);
        // 0063j 中尺度群系马赛克（用户"4096² 只见少数群系"游戏性批评）：同气候带内加温湿斑块
        // 噪声（λ600/λ760——真实 MC 的群系拼片尺度 100-300 格）。幅度守门：不出带（T±1.6°C /
        // P±0.07 只在分类树邻近枝间切换——森林↔花木↔桦木、平原↔灌丛，D7 散点教训不跨色系族）；
        // 不进水文（precip() 供 Q/绿洲的原场不动，D6 单真值）
        t += 3.2 * valueNoise(seed() ^ 0xC13F1L, x, z, 600);
        p += 0.12 * valueNoise(seed() ^ 0xC13F2L, x, z, 760);
        // 绿洲带：河廊归一距离 <1.4 时湿润加成（尼罗河型绿廊）
        double prox = com.wegener.hydro.MacroHydro.riverProximity(x, z);
        if (prox < 1.4 && p < 0.45) {
            p = Math.min(0.45, p + 0.22 * (1 - prox / 1.4));
        }
        return ClimateZone.classify(t, p, sm[0], Math.min(1, steep / 120), regionVariant(x, z));
    }

    /** 006 生物地理区域噪声 [0,1)（λ7000——同气候带内的区系变体选择：植物区系界代理；变体只在同色系内切换，D7 散点教训）。 */
    public static double regionVariant(double x, double z) {
        return clamp01(0.5 + 0.5 * valueNoise(seed() ^ 0xC11C5L, x, z, 7000));
    }

    // ===== 粗格缓存与水分行进 =====

    static int cellX(double x) { return (int) Math.floor(x / CELL); }
    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    static Cell cell(int cx, int cz) {
        if (CELLS.size() > CACHE_MAX) {
            CELLS.clear();   // 确定性重算
        }
        return CELLS.computeIfAbsent(key(cx, cz), k -> computeCell(cx, cz));
    }

    /** 0059：分类专用高程——512 格帐篷滤波（4×bilinear 平均）。山地阈值带（130/220）在 256 尺度
     *  起伏下被频繁穿越，切割山地的垂向群系带曾碎成椒盐（用户"山地嘈杂"批评）；真实山地的
     *  植被带跟随区域海拔而非每条山肋。 */
    /** 0061b：公开平滑高程（512 帐篷滤波，与群系分类同面）——水网 D8/湖泛洪在此面上算
     *  （原始高程的 λ450 起伏曾把流向场碎成随机迷宫：水流数格入洼，汇水区 ~20 格，湖泊成汤）。 */
    public static double smoothedHeight(double x, double z) {
        // 0075：只取高程分量——不触发水汽行进（每格 192 次地形查询）。水文冷 tile 泛洪对 4096 个粗格
        // 求平滑高程，原路径会顺带算 ~1.6 万个气候格的水汽（实测单 tile 数秒、W5 冷区块 660 ms）。
        // 与 smoothedClassification(x,z)[0] 逐位相同（同一格心高程、同一插值算术顺序）。
        double hSum = 0;
        for (int a = 0; a < 2; a++) {
            for (int b = 0; b < 2; b++) {
                hSum += heightBilinear(x + a * CELL, z + b * CELL);
            }
        }
        return hSum * 0.25;
    }

    /** cellBilinear 的高程分量（只读格心高程缓存）。 */
    static double heightBilinear(double x, double z) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        double c00 = cellHeight(cx, cz), c10 = cellHeight(cx + 1, cz), c01 = cellHeight(cx, cz + 1), c11 = cellHeight(cx + 1, cz + 1);
        double h0 = c00 + (c10 - c00) * tx, h1 = c01 + (c11 - c01) * tx;
        return h0 + (h1 - h0) * tz;
    }

    /**
     * 0080s 线程内直接映射小缓存（256 槽）：热路径剖析里 cellHeight 的哈希查表最多——河道扭曲场 meanderScale 每列两次、
     * 每次 4 个平滑高程 × 4 次双线性 × 4 个格心 = 64 次查表，而这些格心落在很小的范围里。值是纯函数（逐位不变），换种子按代号作废。
     */
    private static final class HMemo {
        final long[] k = new long[256];
        final double[] v = new double[256];
        long gen = -1;
    }
    private static final ThreadLocal<HMemo> HMEMO = ThreadLocal.withInitial(HMemo::new);
    private static volatile long memoGen = 0;

    /** 格心地表高程（= computeCell 的 h；已有完整气候格时直接复用）。 */
    static double cellHeight(int cx, int cz) {
        HMemo m = HMEMO.get();
        if (m.gen != memoGen) { java.util.Arrays.fill(m.k, Long.MIN_VALUE); m.gen = memoGen; }
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (int) ((cx * 31 + cz) & 255);
        if (m.k[slot] == kk) return m.v[slot];
        double h = cellHeightSlow(cx, cz);
        m.k[slot] = kk;
        m.v[slot] = h;
        return h;
    }

    private static double cellHeightSlow(int cx, int cz) {
        long k = key(cx, cz);
        Cell c = CELLS.get(k);
        if (c != null) return c.h;
        Double v = HCELLS.get(k);
        if (v != null) return v;
        if (HCELLS.size() > CACHE_MAX) HCELLS.clear();   // 纯函数缓存
        double h = MacroTerrain.heightMacro(cx * CELL + CELL * 0.5, cz * CELL + CELL * 0.5);
        HCELLS.put(k, h);
        return h;
    }

    static double[] smoothedClassification(double x, double z) {
        double hSum = 0;
        for (int a = 0; a < 2; a++) {
            for (int b = 0; b < 2; b++) {
                hSum += cellBilinear(x + a * CELL, z + b * CELL)[0];
            }
        }
        double[] c = cellBilinear(x, z);
        return new double[] {hSum * 0.25, c[1]};
    }

    /** 双线性插值粗格采样 → [h, m]（格心对齐；4 邻格查询，命中路径仍为哈希查找）。 */
    static double[] cellBilinear(double x, double z) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;   // 格心坐标系
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        Cell c00 = cell(cx, cz), c10 = cell(cx + 1, cz), c01 = cell(cx, cz + 1), c11 = cell(cx + 1, cz + 1);
        double m0 = c00.p + (c10.p - c00.p) * tx, m1 = c01.p + (c11.p - c01.p) * tx;
        double h0 = c00.h + (c10.h - c00.h) * tx, h1 = c01.h + (c11.h - c01.h) * tx;
        return new double[] {h0 + (h1 - h0) * tz, m0 + (m1 - m0) * tz};
    }

    static long key(int cx, int cz) {
        return com.wegener.util.HashKeys.of(cx, cz);
    }

    /** 粗格：h=地表高程（格心），moisture=上风行进后的剩余水分 0..1。
     *  0055b：初值 1.0→0——湿气必须从海上挣来（原设计让板内永远满载，大陆性与信风东湿西干均被吞）；
     *  陆上基础损耗 LAND_RAINOUT/格（大陆性梯度）+ 抬升耗水（雨影）；海上补水。 */
    private static Cell computeCell(int cx, int cz) {
        double hx = cx * CELL + CELL * 0.5, hz = cz * CELL + CELL * 0.5;
        double h = MacroTerrain.heightMacro(hx, hz);
        double lat = latitude01(hz);
        double[] wind = windUpwind(lat);
        double ux = wind[0], uz = wind[1];
        // 0056b：三线平均（垂直于风向 ±128）——单线行进曾让格间水分跳动 ±0.1-0.2（各线穿越的丘陵不同），
        // 冷温带双阈值区（0.30/0.55）的群系边界成指状交错（用户"碎片化"批评）
        double moistureSum = 0;
        for (int line = -1; line <= 1; line++) {
            double lx = hx - uz * line * CELL * 0.5, lz = hz + ux * line * CELL * 0.5;   // 垂直风向偏移
            double moisture = 0.0;
            double prevH = MacroTerrain.heightMacro(lx, lz);
            for (int i = 1; i <= WIND_CELLS; i++) {
                double sx = lx + ux * i * CELL, sz = lz + uz * i * CELL;   // 沿上风矢量行进
                double sh = MacroTerrain.heightMacro(sx, sz);
                if (sh < 63) {
                    moisture = Math.min(1.0, moisture + MOIST_RECHARGE);   // 海上补水
                } else {
                    moisture -= LAND_RAINOUT + ORO_DEPLETE_PER_BLOCK * Math.max(0, sh - Math.max(63, prevH));
                    moisture = Math.max(0, moisture);
                }
                prevH = sh;
            }
            moistureSum += moisture;
        }
        return new Cell(h, 0, clamp01(moistureSum / 3));   // t 存 0：温度按查询点实时算（含 x,z 噪声）
    }

    // ===== 基元 =====

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(1, v);
    }

    /** 简单值噪声（双线性哈希格点，±amp 由调用方乘）。 */
    static double valueNoise(long seed, double x, double z, double wl) {
        double gx = Math.floor(x / wl), gz = Math.floor(z / wl);
        double fx = smooth(x / wl - gx), fz = smooth(z / wl - gz);
        double v00 = hash01(seed, (long) gx, (long) gz), v10 = hash01(seed, (long) gx + 1, (long) gz);
        double v01 = hash01(seed, (long) gx, (long) gz + 1), v11 = hash01(seed, (long) gx + 1, (long) gz + 1);
        double a = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
        return (a + (b - a) * fz) * 2.0 - 1.0;
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    static double hash01(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        return (h >>> 11) * (1.0 / (1L << 53));   // 无符号 11 位右移归一到 [0,1)（初写漏掉此步，噪声幅度 ×2^11）
    }
}
