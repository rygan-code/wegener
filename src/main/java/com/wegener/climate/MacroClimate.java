package com.wegener.climate;

import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;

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
    // 纬度周期 16000（赤道到极地 8000）。平面坐标中 lat01 ∈ [0,1] 本身等价地球从赤道到极点的面积占比 u = sin(θ)；
    // 球面等面积映射 + 极区适度留余（75% 球面角 + 25% 线性角）：热带 0–23.5° 占 ~36–38%、温带 ~45–47%、寒带/极地 ~16–18%。
    static final double LAT_PERIOD = 16000;
    static final double LAT_SPHERE_WEIGHT = 0.75;
    static final double T_EQUATOR = 28.5, T_POLE = -24.0;
    static final double TEMP_LAT_POWER = 1.58;   // 沿等效地理纬度角 θ/90° 的海平面年均温剖面
    // 0114 垂直比例尺统一为 1 格 = 22 m（用户选 A：地形上限 450 ≈ 8.5 km ≈ 珠峰、陆地均高 ≈ 770 m ≈ 地球 840 m）→ 递减率 6.5 °C/km × 0.022 = 0.143 °C/格。
    // 原 0.06 °C/格（隐含 1 格 ≈ 9–11 m）与构造探针的 30 m/格两套口径并存
    static final double LAPSE_PER_BLOCK = 0.143;
    static final double TEMP_NOISE_AMP = 2.0, TEMP_NOISE_WL = 1024;   // 有机边界（不破单调：±2 < 带间差）

    // ===== 降水 =====
    static final double PRECIP_NOISE_AMP = 0.05, PRECIP_NOISE_WL = 2560;   // 0056b：λ1536→2560——群系边界指状交错（碎片化批评）
    static final int WIND_CELLS = 64;                // 0055b：24→64（16384 格=大陆宽度级；短行进够不到远海）
    static final double MOIST_RECHARGE = 0.15;       // 海上每格补水
    static final double LAND_RAINOUT = 0.030;        // 阶段 2 大陆性增强（0.022→0.030）：使 ~8000 格宽大陆内陆可显著耗水，且不过度挤压温带平原
    static final double ORO_DEPLETE_PER_BLOCK = 0.0032;    // 阶段 2 强化迎风地形雨影消耗（0.0022→0.0032）
    static final double ORO_LOCAL_LIFT_PER_BLOCK = 0.0045; // 本格迎风坡增量
    static final double PRECIP_FLOOR = 0.08;               // 阶段 2 下调平地最低残留（0.25→0.08）：打破高纬内陆被强行兜底成湿润的问题
    static final int REALM_CELL = 512;                     // 生物地理区系粗格间距（与水文同尺度，缓存 plateKey）

    // ===== 粗格缓存 =====
    static final int CELL = 256;
    static final int CACHE_MAX = 48_000;             // 超限清空（控制 CHM ≤ 65536 桶，防 2MB Humongous 分配；确定性重算）

    private static final class State {
        final long seed, epoch;
        final double phase;
        final ConcurrentHashMap<Long, Cell> cells = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> hcells = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> realm = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> coast = new ConcurrentHashMap<>();
        State(long seed, long epoch, double phase) {
            this.seed = seed;
            this.epoch = epoch;
            this.phase = phase;
        }
    }

    private static volatile State STATE;

    /** 粗格气候：h=地表高程，t=地表温度°C，p=降水 0..1。 */
    static final class Cell {
        final double h, t, p;
        Cell(double h, double t, double p) { this.h = h; this.t = t; this.p = p; }
    }

    private MacroClimate() {}

    public static void bindSeed(long seed) {
        double ph = hash01(seed, 0x0073L, 0x1A7L) * LAT_PERIOD;   // 0080z 纬度相位（决策0073）
        STATE = new State(seed, com.wegener.util.SeedEpoch.nextClimate(), ph);
    }

    /** 释放静态气候缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
        com.wegener.util.SeedEpoch.nextClimate();
    }

    private static State requireState() {
        State s = STATE;
        if (s == null) {
            throw new IllegalStateException("MacroClimate 种子未绑定"); // P5
        }
        return s;
    }

    public static long seed() {   // 0065：公开（BiomeSource 列记忆的种子失效判据）
        return requireState().seed;
    }

    public static long epoch() {
        return requireState().epoch;
    }

    /** 当前是否已绑定气候种子。 */
    public static boolean isBound() {
        return STATE != null;
    }

    /**
     * 纬度 0=赤道 1=极地（三角波，周期 24000）：lat = |floorMod(z + φ, 24000) − 12000| / 12000。
     * 0080z（决策0073 落地）：φ 随种子在 [0, 24000) 均匀分布，一个 φ 管整个纬度框架（气温、风带、雨带、东西岸、群系同相）。
     * 原 φ ≡ 0：所有种子 z≡0 都是极地，原点附近永远寒带（用户"出生点似乎还是固定在寒带，随种子改变的相位没有发挥作用"——0073 一直停在草案）。
     */
    public static double latitude01(double z) {
        double ph = latPhase();
        double t = Math.floorMod((long) Math.floor(z + ph), (long) LAT_PERIOD);
        return Math.abs(t - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
    }

    /** 0124 按种子直接算的纬度（与 {@link #latitude01(double)} 绑定后同值）——地形层用，不依赖 bindSeed 的先后。 */
    public static double latitude01(long seed, double z) {
        double ph = hash01(seed, 0x0073L, 0x1A7L) * LAT_PERIOD;
        double t = Math.floorMod((long) Math.floor(z + ph), (long) LAT_PERIOD);
        return Math.abs(t - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
    }

    /** 纬度相位 φ（格）。 */
    public static double latPhase() {
        State s = STATE;
        return s != null ? s.phase : 0.0;
    }

    /** 给定世界 z 处朝向极地的 z 方向符号（+1 为 +z 指向极地，-1 为 -z 指向极地）。 */
    public static double poleSignZ(double z) {
        double tz = Math.floorMod((long) Math.floor(z + latPhase()), (long) LAT_PERIOD);
        return tz > LAT_PERIOD * 0.5 ? 1.0 : -1.0;
    }

    /** 离 z=0 最近的赤道 z（门禁/探针按纬度反推窗口用，D5）。 */
    public static double equatorZ() {
        double ph = latPhase();
        double z = Math.floorMod((long) Math.floor(LAT_PERIOD * 0.5 - ph), (long) LAT_PERIOD);
        return z > LAT_PERIOD * 0.5 ? z - LAT_PERIOD : z;
    }

    /** 主导风向的上风单位向量（纯纬向：信风从东、西风从西、极风从东；W2 近似）。 */
    /** 主导风向的上风单位向量（纯纬向：信风从东、西风从西、极风从东；W2 近似；探针/门禁用）。 */
    public static double upwindXPublic(double lat01) {
        return upwindX(lat01);
    }

    /** 将平面等面积纬度 lat01∈[0,1] 映射为等效地理纬度 0..1（对应 0°..90°；75% 球面 arcsin + 25% 线性留余）。 */
    public static double geoLat01(double lat01) {
        double l = lat01 < 0 ? 0 : Math.min(1.0, lat01);
        double asin01 = Math.asin(l) / (Math.PI * 0.5);
        return LAT_SPHERE_WEIGHT * asin01 + (1.0 - LAT_SPHERE_WEIGHT) * l;
    }

    /** 给定世界 z 处的等效地理纬度（0°..90°，供门禁按物理纬度检验）。 */
    public static double geoLatitudeDeg(double z) {
        return 90.0 * geoLat01(latitude01(z));
    }

    static double upwindX(double lat01) {
        double g = geoLat01(lat01);
        boolean tropical = g < 0.35, polar = g > 0.67;
        return (tropical || polar) ? 1.0 : -1.0;   // 带外（兼容旧探针）
    }

    /** 006c：连续风向矢量（信风 θ0 → 西风 θπ → 极风 θ2π，按等效地理纬度 g 过 ~31° 副热带与 ~60° 极锋带平滑旋转）。 */
    static double[] windUpwind(double lat01) {
        return windUpwindG(geoLat01(lat01));
    }

    /** 给定世界 z 处的连续上风单位向量 {ux, uz}（供沙丘、冻原风积雪与地质信息查询复用）。 */
    public static double[] windUpwindPublic(double z) {
        return windUpwind(latitude01(z));
    }

    private static double[] windUpwindG(double g) {
        if (g <= 0.30 || g >= 0.72) return new double[] {1.0, 0.0};
        if (g >= 0.40 && g <= 0.62) return new double[] {-1.0, 0.0};
        double theta = g < 0.40 ? Math.PI * (g - 0.30) / 0.10 : Math.PI + Math.PI * (g - 0.62) / 0.10;
        return new double[] {Math.cos(theta), Math.sin(theta)};
    }

    /** 纬度带基准降水（按等效地理纬度 g：赤道 ITCZ 湿、~23° 副热带干谷、~50–60° 温带/副极地湿肩、>70° 极地冷干锥化）。 */
    public static double latitudePrecip(double lat01) {
        return latitudePrecipG(geoLat01(lat01));
    }

    private static double latitudePrecipG(double g) {
        double p = 0.64 + 0.36 * Math.cos(g * Math.PI * 4.0)   // 副热带低槽与低纬湿带随球面纬度角对齐
            - 0.22 * Math.exp(-Math.pow((g - 0.50) * 6.0, 2))
            + 0.25 * Math.exp(-Math.pow((g - 0.68) * 8.0, 2)); // 55–64° 副极地泰加湿润肩
        double t = Math.min(1, Math.max(0, (g - 0.74) / 0.22));
        return Math.min(1.0, p) * (1 - 0.85 * t * t * (3 - 2 * t)); // 极地锥化（极地荒漠）
    }

    /** 地表温度（°C，含递减与小噪声；按等效地理纬度计算）。 */
    public static double temperature(double x, double z) {
        return temperatureAtHeight(x, z, MacroTerrain.height(x, z));
    }

    /** 以已知地表高程计算温度（与 {@link #temperature(double, double)} 逐位一致，免重复求 MacroTerrain.height 与 coast[] 分配）。 */
    public static double temperatureAtHeight(double x, double z, double h) {
        State st = requireState();
        long seed = st.seed;
        double g = geoLat01(latitude01(z));
        double base = T_EQUATOR + (T_POLE - T_EQUATOR) * Math.pow(g, TEMP_LAT_POWER);
        double noise = TEMP_NOISE_AMP * valueNoise(seed ^ 0xC11A7L, x, z, TEMP_NOISE_WL);
        HMemo m = hMemo(st.epoch);
        coastInto(x, z, m.co);
        return base - LAPSE_PER_BLOCK * Math.max(0, h - 63) + noise + m.co[0];
    }

    /**
     * 0080v 东西岸气候差异（洋流与海陆位置）：{ΔT °C, 降水乘子, 降水增量}，按 256 格粗格心计算、双线性插值（连续）。
     * 用户"气候的西岸东岸的差距好像也没有体现出来"：实测同纬度西岸/东岸年均气温完全相同，降水只差 0.05–0.10。
     * 地球：副热带西岸寒流与上升流——又冷又干、海岸沙漠（阿塔卡马、纳米布、撒哈拉西岸），东岸暖流与季风——暖湿；
     * 中纬度西岸海洋性（西北欧比同纬度东岸年均高好几度、多雨），东岸大陆性冬冷。
     * 西岸度 oW = exp(−到西边最近海洋的距离/1200)（沿 −x 按粗格找，最远 2560 格），东岸度 oE 同理；
     * 副热带权重 = 以纬度 0.29（离赤道 3500 格）为心的钟形，中纬度 = 以 0.58（7000 格）为心。
     */
    public static double[] coast(double x, double z) {
        double[] r = new double[3];
        coastInto(x, z, r);
        return r;
    }

    private static void coastInto(double x, double z, double[] r) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        double[] a = coastCell(cx, cz);
        if (tx == 0.0 && tz == 0.0) {
            r[0] = a[0]; r[1] = a[1]; r[2] = a[2];
            return;
        }
        if (tz == 0.0) {
            double[] b = coastCell(cx + 1, cz);
            for (int k = 0; k < 3; k++) r[k] = a[k] + (b[k] - a[k]) * tx;
            return;
        }
        if (tx == 0.0) {
            double[] c = coastCell(cx, cz + 1);
            for (int k = 0; k < 3; k++) r[k] = a[k] + (c[k] - a[k]) * tz;
            return;
        }
        double[] b = coastCell(cx + 1, cz), c = coastCell(cx, cz + 1), d = coastCell(cx + 1, cz + 1);
        for (int k = 0; k < 3; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r[k] = h0 + (h1 - h0) * tz;
        }
    }

    private static double[] coastCell(int cx, int cz) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 255;
        if (m.cov[slot] != null && m.cok[slot] == kk) return m.cov[slot];
        long k = key(cx, cz);
        double[] v = st.coast.get(k);
        if (v == null) {
            double dW = Double.MAX_VALUE, dE = Double.MAX_VALUE, dMon = Double.MAX_VALUE;
            for (int s = 1; s <= 12; s++) {
                if (dW == Double.MAX_VALUE && cellHeight(st, m, cx - s, cz) < 63) dW = s * CELL - CELL * 0.5;
                if (dE == Double.MAX_VALUE || dMon == Double.MAX_VALUE) {
                    if (cellHeight(st, m, cx + s, cz) < 63) {
                        double d = s * CELL - CELL * 0.5;
                        if (dE == Double.MAX_VALUE) dE = d;
                        if (dMon == Double.MAX_VALUE) dMon = d;
                    } else if (dMon == Double.MAX_VALUE) {
                        int dz = s >> 1;
                        if (dz > 0 && (cellHeight(st, m, cx + s, cz + dz) < 63 || cellHeight(st, m, cx + s, cz - dz) < 63)) {
                            dMon = Math.hypot(s, dz) * CELL - CELL * 0.5;
                        }
                    }
                }
                if (dW != Double.MAX_VALUE && dE != Double.MAX_VALUE && dMon != Double.MAX_VALUE) break;
            }
            double oW = dW == Double.MAX_VALUE ? 0 : Math.exp(-dW / 1200);
            double oE = dE == Double.MAX_VALUE ? 0 : Math.exp(-dE / 1200);
            double oMon = (dMon == Double.MAX_VALUE ? 0 : Math.exp(-dMon / 1500)) * Math.max(0.0, 1.0 - 1.4 * oW);
            double gLat = geoLat01(latitude01(cz * CELL + CELL * 0.5));
            double wSub = Math.exp(-Math.pow((gLat - 0.29) / 0.13, 2)), wMid = Math.exp(-Math.pow((gLat - 0.58) / 0.14, 2));
            double dT = wSub * (-3.0 * oW + 1.5 * oE) + wMid * (4.0 * oW - 3.0 * oE);
            double pMul = 1 - 0.72 * wSub * oW;
            double pAdd = 0.44 * wSub * oMon + 0.18 * wMid * oW - 0.06 * wMid * oE;
            v = new double[]{dT, pMul, pAdd};
            if (st.coast.size() > CACHE_MAX) st.coast.clear();
            st.coast.put(k, v);
        }
        m.cok[slot] = kk;
        m.cov[slot] = v;
        return v;
    }

    /** 降水（0..1，纬度带 × 迎风水分 + 本格迎风坡增量 + 东西岸季风对比）。
     *  0055c：粗格场双线性插值——分段常数曾在群系边界产生 256 格锯齿台阶（用户批评；D5 剖面实证 P 每 256 格一跳）。 */
    public static double precipitation(double x, double z) {
        long seed = seed();
        double g = geoLat01(latitude01(z));
        double[] wind = windUpwindG(g);
        double[] here = cellBilinear(x, z);
        double prevH = heightBilinear(x + wind[0] * CELL, z + wind[1] * CELL);   // 仅取上风格高程（与 cellBilinear[0] 逐位一致，免冗余水分行进）
        double lift = Math.max(0, here[0] - prevH);
        double noise = PRECIP_NOISE_AMP * valueNoise(seed ^ 0xC11B3L, x, z, PRECIP_NOISE_WL);
        double[] co = coast(x, z);   // 0080v / 阶段 2 东西岸季风与冷流
        return clamp01((latitudePrecipG(g) * (PRECIP_FLOOR + (1 - PRECIP_FLOOR) * here[1]) + ORO_LOCAL_LIFT_PER_BLOCK * lift) * co[1] + co[2] + noise);
    }

    /** 以已知高程 {@code hKnown} 零分配同步计算气温与降水 {@code {T, P}}（与分调完全位一致）。 */
    public static void tempAndPrecip(double x, double z, double hKnown, double[] out2) {
        State st = requireState();
        long seed = st.seed;
        HMemo m = hMemo(st.epoch);
        double g = geoLat01(latitude01(z));
        double[] co = m.co;
        coastInto(x, z, co);
        double base = T_EQUATOR + (T_POLE - T_EQUATOR) * Math.pow(g, TEMP_LAT_POWER);
        double tNoise = TEMP_NOISE_AMP * valueNoise(seed ^ 0xC11A7L, x, z, TEMP_NOISE_WL);
        out2[0] = base - LAPSE_PER_BLOCK * Math.max(0, hKnown - 63) + tNoise + co[0];
        double wx, wz;
        if (g <= 0.30 || g >= 0.72) {
            wx = 1.0; wz = 0.0;
        } else if (g >= 0.40 && g <= 0.62) {
            wx = -1.0; wz = 0.0;
        } else {
            double theta = g < 0.40 ? Math.PI * (g - 0.30) / 0.10 : Math.PI + Math.PI * (g - 0.62) / 0.10;
            wx = Math.cos(theta); wz = Math.sin(theta);
        }
        double[] here = m.here;
        cellBilinearInto(x, z, here);
        double prevH = heightBilinear(st, m, x + wx * CELL, z + wz * CELL);
        double lift = Math.max(0, here[0] - prevH);
        double pNoise = PRECIP_NOISE_AMP * valueNoise(seed ^ 0xC11B3L, x, z, PRECIP_NOISE_WL);
        out2[1] = clamp01((latitudePrecipG(g) * (PRECIP_FLOOR + (1 - PRECIP_FLOOR) * here[1]) + ORO_LOCAL_LIFT_PER_BLOCK * lift) * co[1] + co[2] + pNoise);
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
        return classify(x, z, Double.NaN);
    }

    private static ClimateZone volcanoZoneOnly(double x, double z, double h, double[] ventQOut) {
        ClimateZone vz = null;
        double ventQ = Double.MAX_VALUE;
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
            if (q >= 1.35) continue;
            if (vo.length > 7 && vo[7] == 2) {
                if (q < 0.92) {
                    int ct = MacroTerrain.calderaType(vo);
                    if (ct == MacroTerrain.CAL_YELLOWSTONE) vz = ClimateZone.GEOTHERMAL_CALDERA;
                    else if (ct == MacroTerrain.CAL_MEADOW && q < 0.5)
                        vz = temperatureAtHeight(x, z, h) > 18 ? ClimateZone.SAVANNA : ClimateZone.MEADOW;
                }
                continue;
            }
            int kind = MacroTerrain.volcanoKind((int) vo[4]);
            if (kind == MacroTerrain.VOLC_OLD) continue;
            boolean arc = vo[7] == 1, active = kind == MacroTerrain.VOLC_ACTIVE;
            double ext = volcanicExtent(vo, x, z, q, active);
            if (vo[5] > 0.5) {
                double extIsl = Math.max(0.65, Math.min(1.55, 1.0 + 0.45 * (ext - 1.0)));
                double qvIsl = q / extIsl;
                if (active && qvIsl < (arc ? 0.28 : 0.22)) { vz = ClimateZone.ACTIVE_VOLCANO; ventQ = q; break; }
                if (!active && qvIsl < (arc ? 0.18 : 0.15)) vz = ClimateZone.EXTINCT_VOLCANO;
                else if (active && qvIsl < (arc ? 0.44 : 0.36) && vz == null) vz = ClimateZone.VOLCANIC_ISLAND;
            } else {
                double qv = q / ext;
                if (active && qv < (arc ? 0.45 : 0.55)) { vz = ClimateZone.ACTIVE_VOLCANO; ventQ = q; break; }
                if (!active && qv < (arc ? 0.25 : 0.32)) vz = ClimateZone.EXTINCT_VOLCANO;
            }
        }
        if (ventQOut != null) ventQOut[0] = ventQ;
        return vz;
    }

    /**
     * 纯宏观快速群系分类（仅供要塞环搜索等 {@code !findClosest} 场景及粗筛使用）：
     * 仅依赖 {@code MacroTerrain} 与 {@code MacroClimate}，完全不触发水文 {@code computeTile} / 侵蚀 / 小溪 / 小湖求解。
     */
    public static ClimateZone classifyMacroFast(double x, double z) {
        double h = MacroTerrain.height(x, z);
        double[] ventQOut = new double[1];
        ClimateZone vz = volcanoZoneOnly(x, z, h, ventQOut);
        if (vz != null) {
            if (h >= 63.0) {
                if (vz == ClimateZone.VOLCANIC_ISLAND && h < SHORE_TOP) return climateZoneMacroFast(x, z, h);
                return volcanoSnow(vz, climateZoneMacroFast(x, z, h), x, z, h, ventQOut[0]);
            }
            return climateZoneMacroFast(x, z, h);
        }
        return climateZoneMacroFast(x, z, h);
    }

    /** 100% 无水文海岸邻近判定，供 {@code findClosest} 海岸群系粗筛使用。 */
    public static boolean isNearCoastFast(double x, double z) {
        return approxSeaDistance(x, z) <= SHORE_REACH;
    }

    /** 100% 无水文地下洞穴群系候选预筛，供 {@code findClosest} 洞穴群系搜索使用。 */
    public static boolean caveCandidateNoHydro(double x, double z, boolean wantLush, boolean wantDrip, boolean wantDeep) {
        double hM = MacroTerrain.height(x, z);
        if (hM < 10.0 || MacroTerrain.inActiveVolcanoCore(x, z)) return false;
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        if (wantDeep && hM >= 55.0
                && !MacroTerrain.inActiveCalderaMagma(x, z)
                && ((g[12] >= 0.65 && g[1] >= 0.58) || g[0] >= 44.0)) {
            return true;
        }
        if (wantDrip && g[15] >= 0.28 && g[6] >= 0.10) {
            return true;
        }
        return wantLush && hM >= 20.0 && g[6] >= 0.54 && g[5] >= 6.0;
    }

    /**
     * 100% 无水文/侵蚀状态依赖的陆海表面群系候选包络判定（供 {@code WegenerBiomeSource} {@code findClosest} 两阶段预筛使用）：
     * 使用 {@code MacroTerrain} + {@code Relief.noHydroParts} + {@code Relief.tectonicNoHydro} 构造高度与温湿区间，
     * 完全不触发 {@code MacroHydro.computeTile} / {@code Creeks} / {@code Ponds} / {@code A3Dissection}。
     */
    public static boolean matchesLandCandidateNoHydro(double x, double z, java.util.EnumSet<ClimateZone> targetZones) {
        double hM = MacroTerrain.height(x, z);
        ClimateZone vz = volcanoZoneOnly(x, z, hM, null);
        if (vz != null) {
            if (hM >= 45.0 && targetZones.contains(vz)) return true;
            if (vz == ClimateZone.ACTIVE_VOLCANO && hM >= 60.0 && targetZones.contains(ClimateZone.SNOWY_SLOPES)) {
                return true;
            }
        }
        if (hM <= 64.0) {
            double tOcean = temperatureAtHeight(x, z, hM);
            double smO = smoothedHeight(x, z);
            ClimateZone oz = ClimateZone.ocean(tOcean, Math.min(smO, hM));
            if (targetZones.contains(oz)) return true;
            if (oz == ClimateZone.WARM_OCEAN && targetZones.contains(ClimateZone.LUKEWARM_OCEAN)) return true;
            if (hM < -30.0 && targetZones.contains(ClimateZone.ocean(tOcean, -25.0))) return true;
            if (hM <= 50.0) return false;
        }
        double[] rp = com.wegener.terrain.Relief.noHydroParts(x, z, hM);
        double r0 = rp[0] + rp[1];
        double k = Math.max(-1.0, Math.min(1.0, r0 / 6.0));
        double gx = (com.wegener.terrain.Relief.noHydroAt(x + 6.0, z, hM) - com.wegener.terrain.Relief.noHydroAt(x - 6.0, z, hM)) / 12.0
                  + (MacroTerrain.heightMacro(x + 32.0, z) - MacroTerrain.heightMacro(x - 32.0, z)) / 64.0;
        double gz = (com.wegener.terrain.Relief.noHydroAt(x, z + 6.0, hM) - com.wegener.terrain.Relief.noHydroAt(x, z - 6.0, hM)) / 12.0
                  + (MacroTerrain.heightMacro(x, z + 32.0) - MacroTerrain.heightMacro(x, z - 32.0)) / 64.0;
        double slopeL = Math.hypot(gx, gz);
        double tz = Math.floorMod((long) Math.floor(z + latPhase()), (long) LAT_PERIOD);
        double poleSign = tz > LAT_PERIOD * 0.5 ? 1.0 : -1.0;
        double asp = Math.max(-1.0, Math.min(1.0, gz * poleSign / 0.35));
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        double crat = g[1], sed = g[2];
        double dt = -0.8 * Math.max(0.0, -k) - 0.4 * Math.max(0.0, k) + 1.8 * asp;
        double dpDry = -0.10 * k - 0.05 * asp - 0.07 * crat + 0.04 * sed;
        double dv = 0.25 * (crat - 0.5 * sed) + 0.10 * k;

        double tec = com.wegener.terrain.Relief.tectonicNoHydro(x, z, hM);
        double baseR = 0.6 * rp[0] + rp[1];
        double hHigh = Math.min(446.0, hM + Math.max(0.0, tec) + baseR + rp[2] + 8.0);
        double hMid = Math.max(63.5, Math.min(446.0, hM + tec + baseR + 0.55 * rp[2]));
        double hLow = Math.max(63.0, hM + Math.min(0.0, tec) + baseR - 36.0);

        double sm = smoothedHeight(x, z);
        double smUse = sm < 72.0 ? Math.max(sm, 66.0) : sm;
        double plateauWarm = smUse > 125.0 ? 3.8 * Math.min(1.0, (smUse - 125.0) / 135.0) : 0.0;
        double steep = 0.0;
        for (int d = 0; d < 4; d++) {
            double dx = d == 0 ? CELL : d == 1 ? -CELL : 0;
            double dz = d == 2 ? CELL : d == 3 ? -CELL : 0;
            steep = Math.max(steep, Math.abs(smUse - heightBilinear(x + dx, z + dz)));
        }
        double steepN = Math.min(1.0, steep / 120.0);

        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double[] tp = m.tpFast;
        tempAndPrecip(x, z, hMid, tp);
        long s = st.seed;
        double tBaseMid = tp[0] + plateauWarm + 0.6 * valueNoise(s ^ 0xC13F1L, x, z, 600) + dt;
        double pRaw = tp[1] + 0.025 * valueNoise(s ^ 0xC13F2L, x, z, 760);
        double pMid = Math.max(0.02, Math.min(1.0, pRaw + dpDry));
        double pLow = Math.max(0.02, pMid - 0.03);
        double pOasis = pRaw < 0.45 ? Math.min(0.45, pRaw + 0.22) : pRaw;
        double pHigh = Math.max(0.02, Math.min(1.0, pOasis + dpDry + 0.15));
        double vMicro = clamp01(regionVariant(x, z) + dv);
        double vValley = clamp01(vMicro - 0.10 * Math.max(0.0, k + 0.6));

        if (targetZones.contains(ClimateZone.BAMBOO_JUNGLE)) {
            double tAtLow = tBaseMid + LAPSE_PER_BLOCK * Math.max(0.0, hMid - hLow) + 1.0;
            double tAtHigh = tBaseMid - LAPSE_PER_BLOCK * Math.max(0.0, hHigh - hMid) - 1.0;
            if (tAtLow >= 16.0 && tAtHigh <= 28.0 && pHigh >= 0.64 && hHigh >= 68.0 && hLow < 165.0
                    && (vMicro > 0.56 || m.co[2] > 0.12)
                    && valueNoise(s ^ 0xBA4B0L, x, z, 280) > 0.42) {
                return true;
            }
        }

        double[] hs = {hMid, hHigh, 0.5 * (hMid + hHigh), 0.5 * (hLow + hMid), hLow};
        double lMid = Math.max(0.0, hMid - 63.0);
        for (int idx = 0; idx < hs.length; idx++) {
            double hi = hs[idx];
            double ti = tBaseMid - LAPSE_PER_BLOCK * (Math.max(0.0, hi - 63.0) - lMid);
            if (targetZones.contains(ClimateZone.classify(ti, pMid, smUse, steepN, vMicro, k, hi, slopeL))) return true;
            if (targetZones.contains(ClimateZone.classify(ti, pHigh, smUse, steepN, vMicro, k, hi, slopeL))) return true;
            if (targetZones.contains(ClimateZone.classify(ti, pLow, smUse, steepN, vMicro, k, hi, slopeL))) return true;
            if (hi <= hMid && targetZones.contains(
                    ClimateZone.classify(ti + 0.8, pHigh, smUse, steepN, vValley, Math.min(k, -0.5), hi, slopeL))) {
                return true;
            }
            if (hi == hHigh) {
                double kPeak = Math.min(1.0, k + 0.05);
                if (targetZones.contains(ClimateZone.classify(ti - 1.2, pHigh, smUse, steepN, vMicro, kPeak, hi, slopeL + 0.08))) return true;
                if (targetZones.contains(ClimateZone.classify(ti - 1.2, pMid, smUse, steepN, vMicro, kPeak, hi, slopeL + 0.08))) return true;
            }
        }
        return false;
    }

    private static ClimateZone climateZoneMacroFast(double x, double z, double h) {
        double sm = smoothedHeight(x, z);
        if (h <= 62.0) {
            return ClimateZone.ocean(temperatureAtHeight(x, z, h), Math.min(sm, h));
        }
        double smUse = sm < 72.0 ? Math.max(sm, 66.0) : sm;
        double plateauWarm = smUse > 125.0 ? 3.8 * Math.min(1.0, (smUse - 125.0) / 135.0) : 0.0;
        double[] tp = new double[2];
        tempAndPrecip(x, z, h, tp);
        double steep = 0;
        for (int d = 0; d < 4; d++) {
            double dx = d == 0 ? CELL : d == 1 ? -CELL : 0;
            double dz = d == 2 ? CELL : d == 3 ? -CELL : 0;
            steep = Math.max(steep, Math.abs(smUse - heightBilinear(x + dx, z + dz)));
        }
        long s = seed();
        double t = tp[0] + plateauWarm + 0.6 * valueNoise(s ^ 0xC13F1L, x, z, 600);
        double p = clamp01(tp[1] + 0.025 * valueNoise(s ^ 0xC13F2L, x, z, 760));
        double v = regionVariant(x, z);
        return ClimateZone.classify(t, p, smUse, Math.min(1.0, steep / 120.0), v, 0.0, h, 0.0);
    }

    private static ClimateZone classify(double x, double z, double hKnown) {
        // 0061：水系覆盖——水柱→河/冻河；河廊加成→干旱区绿洲带（P→水网→群系单向，无环）
        double wl = com.wegener.hydro.MacroHydro.waterLevel(x, z);
        // 0080t：原地形在海里的不判河流群系——入海段河道在海面上也有水位，群系判成河流，水色与周围海水不同，
        // 游戏里像海里多出一条河（用户"河流有时候错误的被生成在了海里"）
        if (!Double.isNaN(wl) && MacroTerrain.height(x, z) >= 63) {
            return temperature(x, z) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
        }
        double mhOx = MacroTerrain.height(x, z);
        int oxHint = mhOx >= 63 && mhOx <= 150 ? com.wegener.erosion.MacroErosion.oxbowBiomeHint(x, z) : 0;
        if (oxHint == 1) {
            return temperature(x, z) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
        }
        // 0082 火山：陆上锥仍用宽覆盖；大洋火山岛仅在中心火山锥上坡及火口铺活/死火山岩，
        // 中坡火山灰过渡带给 volcanic_island（避开海滨岸带），外围广阔低地交回 climateZone 按纬度生成丛林/森林/草原与沙滩。
        // 0084：逐座看候选火山（任一活火山锥覆盖 → 活火山岩，否则死火山顶 → 死火山，否则中坡过渡 → 火山岛）。
        ClimateZone vz = null;
        double ventQ = Double.MAX_VALUE;   // 0124 所在活火山的归一距离（不含熔岩流舌伸展）——火山口地热区判定
        for (double[] vo : com.wegener.terrain.macro.MacroTerrain.volcanoCandidates(x, z)) {
            double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
            if (q >= 1.35) continue;
            if (vo.length > 7 && vo[7] == 2) {   // 0090 黄石型破火山口高原（不是锥体活火山）
                if (q < 0.92) {
                    // 0110 按类型：黄石型热泉群系；草原穹隆型草甸（暖区稀树草原，恩戈罗恩戈罗）；火山口湖型/中央锥型按本地气候
                    int ct = com.wegener.terrain.macro.MacroTerrain.calderaType(vo);
                    if (ct == com.wegener.terrain.macro.MacroTerrain.CAL_YELLOWSTONE) vz = ClimateZone.GEOTHERMAL_CALDERA;
                    else if (ct == com.wegener.terrain.macro.MacroTerrain.CAL_MEADOW && q < 0.5)
                        vz = temperature(x, z) > 18 ? ClimateZone.SAVANNA : ClimateZone.MEADOW;
                }
                continue;
            }
            int kind = com.wegener.terrain.macro.MacroTerrain.volcanoKind((int) vo[4]);
            if (kind == com.wegener.terrain.macro.MacroTerrain.VOLC_OLD) continue;
            boolean arc = vo[7] == 1, active = kind == com.wegener.terrain.macro.MacroTerrain.VOLC_ACTIVE;
            double ext = volcanicExtent(vo, x, z, q, active);
            if (vo[5] > 0.5) {
                double extIsl = Math.max(0.65, Math.min(1.55, 1.0 + 0.45 * (ext - 1.0)));
                double qvIsl = q / extIsl;
                if (active && qvIsl < (arc ? 0.28 : 0.22)) { vz = ClimateZone.ACTIVE_VOLCANO; ventQ = q; break; }
                if (!active && qvIsl < (arc ? 0.18 : 0.15)) vz = ClimateZone.EXTINCT_VOLCANO;
                else if (active && qvIsl < (arc ? 0.44 : 0.36) && vz == null) vz = ClimateZone.VOLCANIC_ISLAND;
            } else {
                double qv = q / ext;
                if (active && qv < (arc ? 0.45 : 0.55)) { vz = ClimateZone.ACTIVE_VOLCANO; ventQ = q; break; }
                if (!active && qv < (arc ? 0.25 : 0.32)) vz = ClimateZone.EXTINCT_VOLCANO;
            }
        }
        if (vz != null) {
            double hF = Double.isNaN(hKnown) ? com.wegener.erosion.MacroErosion.finalHeight(x, z) : hKnown;
            if (hF >= 63) {
                if (vz == ClimateZone.VOLCANIC_ISLAND && hF < SHORE_TOP) return climateZone(x, z, oxHint, hF);
                return volcanoSnow(vz, climateZone(x, z, oxHint, hF), x, z, hF, ventQ);
            }
            return climateZone(x, z, oxHint, hF);
        }
        return climateZone(x, z, oxHint, hKnown);
    }

    static final double VENT_Q = 0.12;   // 0124 火山口地热区（≈2–3 倍活火山口半径 0.035–0.06）

    static ClimateZone volcanoSnow(ClimateZone vz, ClimateZone base, double x, double z, double hL, double ventQ) {
        boolean coldSnow = ClimateZone.isColdSnowZone(base)
            || temperatureAtHeight(x, z, hL) < ClimateZone.snowLineTemp(precipitation(x, z));
        if (!coldSnow) return vz;
        if (vz == ClimateZone.ACTIVE_VOLCANO) {
            if (ventQ < VENT_Q) return vz;   // 火山口地热区：周围积雪，口内裸岩
            // 冷的锥体：气候分出的若是无树的高山冰雪群系就用它，否则用雪坡——活火山锥上不长林
            switch (base) {
                case SNOWY_SLOPES: case JAGGED_PEAKS: case FROZEN_PEAKS: case ICE_SPIKES: return base;
                default: return ClimateZone.SNOWY_SLOPES;
            }
        }
        return base;
    }

    /** 0124 气候分类（不看火山覆盖）：原 classify 的火山之后部分。 */
    static ClimateZone climateZone(double x, double z) {
        double mh = MacroTerrain.height(x, z);
        int oxHint = mh >= 63 && mh <= 150 ? com.wegener.erosion.MacroErosion.oxbowBiomeHint(x, z) : 0;
        return climateZone(x, z, oxHint, Double.NaN);
    }

    static ClimateZone climateZone(double x, double z, int oxHint) {
        return climateZone(x, z, oxHint, Double.NaN);
    }

    static ClimateZone climateZone(double x, double z, int oxHint, double hKnown) {
        double[] sm = smoothedClassification(x, z);
        double hL = Double.isNaN(hKnown) ? com.wegener.erosion.MacroErosion.finalHeight(x, z) : hKnown;
        // 0080y 三角洲湿地：优先判红树/沼泽及 4 格无根缓冲航道（不因平滑场偏高而在陡岸三角洲跳过）
        if (hL >= 60.0 && hL < 67.0 && sm[0] < 95.0 && com.wegener.erosion.MacroErosion.deltaU(x, z) < 1.0) {
            double td = temperature(x, z);
            if (inMangroveClearChannel(x, z, 4.0)) {
                if (hL <= 62.0) {
                    if (MacroTerrain.height(x, z) < 61.2 && com.wegener.erosion.MacroErosion.deltaU(x, z) > 0.90) {
                        return ClimateZone.ocean(td, Math.min(sm[0], hL));
                    }
                    return td < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                }
                if (td >= 20) return ClimateZone.SWAMP;
            } else {
                if (td >= 20) return ClimateZone.MANGROVE_SWAMP;
                if (td >= 3) return ClimateZone.SWAMP;
            }
        }
        // 0080t/陡崖海脚修复：真海水（hL <= 62）不再受 sm[0] < 72 限制，消除断崖/峡湾脚下真海域误判成陆地群系
        if (hL <= 62.0) {
            double td = temperature(x, z);
            if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) return td < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
            if (com.wegener.terrain.macro.MacroTerrain.heightMacro(x, z) >= 63.5
                    || (com.wegener.terrain.macro.MacroTerrain.height(x, z) >= 62.6
                        && (com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 1.5
                            || com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)))) {
                return td < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
            }
            ClimateZone oz = ClimateZone.ocean(td, Math.min(sm[0], hL));
            if (oz == ClimateZone.WARM_OCEAN && com.wegener.erosion.MacroErosion.deltaU(x, z) < 1.15) {
                return ClimateZone.LUKEWARM_OCEAN;
            }
            return oz;
        }
        if (sm[0] < 72.0 && hL >= 64.2 && isIsolatedOceanIsland(x, z)) return ClimateZone.MUSHROOM_FIELDS;
        double[] cd = null;
        double shoreTop = sm[0] < 72.0 ? 64.2 : SHORE_TOP;
        boolean nearMacroSea = sm[0] < 72.0 || approxSeaDistance(x, z) <= SHORE_REACH;
        if (hL < 90.0 && hL > 62.0) {
            cd = com.wegener.erosion.CoastalDynamics.info(x, z);
            if (cd[0] > 0.35) {
                shoreTop = Math.max(shoreTop, 90.0);
                nearMacroSea = true;
            } else if (Math.max(cd[1], Math.max(cd[2], cd[3])) > 0.25) {
                shoreTop = Math.max(shoreTop, 74.0);
                nearMacroSea = true;
            } else if (cd[4] > 0.35) {
                shoreTop = Math.max(shoreTop, 65.0);
                nearMacroSea = true;
            }
        }
        if (hL < shoreTop && nearMacroSea) {
            ClimateZone sh = shore(x, z, hL, sm, cd);
            if (sh != null) return sh;
        }
        if (sm[0] < 72.0) {
            sm = new double[]{Math.max(sm[0], 66), sm.length > 1 ? sm[1] : 0};
        }
        // 0085 气温按本地实际高度（最终地形）递减，直接复用已求的 hL（省去一次重复 finalHeight 调用）；
        // 高原群体增温效应（Massenerhebung）：宽广高台热边界层抬高雪线与林线，避免高原大片常年积雪
        double plateauWarm = sm[0] > 125.0 ? 3.8 * Math.min(1.0, (sm[0] - 125.0) / 135.0) : 0.0;
        double t = temperature(x, z) + LAPSE_PER_BLOCK * Math.max(0, surfaceHeight(x, z) - 63)
                 - LAPSE_PER_BLOCK * Math.max(0, hL - 63) + plateauWarm;

        double steep = 0;
        for (int d = 0; d < 4; d++) {
            double dx = d == 0 ? CELL : d == 1 ? -CELL : 0;
            double dz = d == 2 ? CELL : d == 3 ? -CELL : 0;
            steep = Math.max(steep, Math.abs(sm[0] - heightBilinear(x + dx, z + dz)));
        }
        double p = precipitation(x, z);
        // 亚格土壤/局地微扰代理（③）：控制在 ≤ ±0.6 °C / ±0.025 P，防止绝对平坦内陆出现直尺般切线，不再大跨度压倒物理水文
        t += 0.6 * valueNoise(seed() ^ 0xC13F1L, x, z, 600);
        p += 0.025 * valueNoise(seed() ^ 0xC13F2L, x, z, 760);
        // 绿洲带：河廊归一距离 <1.4 时湿润加成（尼罗河型绿廊）
        double prox = com.wegener.hydro.MacroHydro.riverProximity(x, z);
        if (prox < 1.4 && p < 0.45) {
            p = Math.min(0.45, p + 0.22 * (1 - prox / 1.4));
        }
        // 0081c 局部小气候（地形位置/坡向、离水远近、土壤与岩性）：只改群系选择用的 t/p/区系变体，不进气温/降水场（水系不变）
        double[] mc = microclimate(x, z, prox);
        double slopeL = mc[4];   // 本地坡度用小气候里已算的梯度（起伏层 + 宏观面）——原另取 4 点最终面，冷启动群系 3→17 ms/chunk
        t += mc[0];
        p = Math.max(0.02, Math.min(1.0, p + mc[1]));
        double vMicro = clamp01(regionVariant(x, z) + mc[2]);
        // 0080y 河漫滩湿地：湿润温暖、低平（256 格内高差 <5）的低地河边（河宽 2 倍以内）判沼泽，按 λ300 噪声成片而非整条河岸。
        // 原湿地只有"降水 ≥0.8 的低地"一条，沼泽只占陆地 0.39%（地球湿地约 6%）
        if (prox < 2 && sm[0] < 76 && steep < 5 && p >= 0.55 && t >= 6 && t <= 24
                && valueNoise(seed() ^ 0xC13F9L, x, z, 300) > 0.0) {
            return ClimateZone.SWAMP;
        }
        // 老年牛轭沼泽半淤浅滩及两端淤塞古河道凹槽：湿润区自然演替为沼泽/湿林
        if (t >= 4 && p >= 0.36 && oxHint == 2) {
            return t >= 23 && p >= 0.50 && vMicro > 0.45 ? ClimateZone.MANGROVE_SWAMP : ClimateZone.SWAMP;
        }
        // 0085 / 阶段 2 竹林斑块：向东岸季风湿热低山（co[2]>0.12）或对应区系（vMicro>0.58）收敛；局部斑块仍记②
        if (t >= 16 && t <= 28 && p >= 0.64 && hL >= 68 && hL < 165
                && (vMicro > 0.58 || coast(x, z)[2] > 0.12)
                && valueNoise(seed() ^ 0xBA4B0L, x, z, 280) > 0.42) return ClimateZone.BAMBOO_JUNGLE;
        // 0088 恶地省（层状台地峡谷型，见 Relief.badlands）：台面=badlands，湿润台地=wooded_badlands，陡壁深谷=eroded_badlands（原版丑柱由 Mixin 屏蔽）
        if (hL < 220) {
            double bw = com.wegener.terrain.Relief.badlands(x, z);
            if (bw > 0.5) {
                if (p >= 0.20 && valueNoise(seed() ^ 0xBAD2L, x, z, 300) > 0.45) return ClimateZone.WOODED_BADLANDS;
                double incDepth = com.wegener.erosion.A3Dissection.depth(x, z);
                if (slopeL > 0.35 || (mc[3] < -0.25 && incDepth >= 16.0) || incDepth >= 19.0) return ClimateZone.ERODED_BADLANDS;
                return ClimateZone.BADLANDS;
            }
        }
        return ClimateZone.classify(t, p, sm[0], Math.min(1, steep / 120), vMicro, mc[3], hL, slopeL);
    }

    /** 100% 无水文的孤立远洋微岛预筛（供 {@code findClosest} 搜索蘑菇岛使用）。 */
    public static boolean isIsolatedOceanIslandNoHydro(double x, double z) {
        return isIsolatedOceanIsland(x, z, false);
    }

    /**
     * 识别远离大陆与活跃火山的孤立远洋微岛（极罕见），用于极低比例放置原版蘑菇岛，补齐主世界全群系清单。
     */
    static boolean isIsolatedOceanIsland(double x, double z) {
        return isIsolatedOceanIsland(x, z, true);
    }

    private static boolean isIsolatedOceanIsland(double x, double z, boolean checkInlandSea) {
        int cx = cellX(x), cz = cellZ(z);
        int mcx = cx, mcz = cz;
        double maxH = -Double.MAX_VALUE;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                double ch = cellHeight(cx + dx, cz + dz);
                if (ch > maxH) {
                    maxH = ch;
                    mcx = cx + dx;
                    mcz = cz + dz;
                }
            }
        }
        if (maxH < 63.0) return false;
        int innerLand = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                double ch = cellHeight(mcx + dx, mcz + dz);
                if (ch >= 62.5) {
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2) return false;
                    innerLand++;
                    if (innerLand > 3) return false;
                }
            }
        }
        if (hash01(seed() ^ 0x4D555348L, mcx, mcz) >= 0.20) return false;
        if (temperature(x, z) < 4.0) return false;
        if (checkInlandSea && com.wegener.hydro.MacroHydro.inlandSea(x, z)) return false;
        return !MacroTerrain.activeVolcanoWithin(x, z, 500.0);
    }

    /**
     * 一次查询同时返回列地表群系与地下洞穴元数据，避免 WegenerBiomeSource 重复求值 MacroErosion.finalHeight。
     */
    public static Object[] columnSpec(double x, double z) {
        double hSurf = com.wegener.erosion.MacroErosion.finalHeight(x, z);
        return new Object[] {classify(x, z, hSurf), caveSpecForHeight(x, z, hSurf)};
    }

    /**
     * 计算 (x, z) 列的地下洞穴群系分层元数据（与地表地质/气候同源，离线可测）：
     * 返回 {caveKind(0=无,1=繁茂,2=溶洞), caveMaxQuartY, deepDarkMaxQuartY}。
     */
    public static int[] caveSpec(double x, double z) {
        return caveSpecForHeight(x, z, com.wegener.erosion.MacroErosion.finalHeight(x, z));
    }

    public static int[] caveSpecForHeight(double x, double z, double hSurf) {
        if (hSurf < 58.0 || MacroTerrain.inActiveVolcanoCore(x, z)) {
            return new int[] {0, Integer.MIN_VALUE, Integer.MIN_VALUE};
        }
        int caveMaxQ = Math.floorDiv((int) Math.floor(hSurf) - 20, 4);
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        double mtn = g[0], temp = g[5], precip = g[6], basement = g[12], carb = g[15];

        int deepMaxQ = Integer.MIN_VALUE;
        if (hSurf >= 126.0
                && !MacroTerrain.inActiveCalderaMagma(x, z)
                && ((basement >= 0.72 && g[1] >= 0.65) || mtn >= 52.0)) {
            deepMaxQ = -1;   // y <= -1（厚结晶克拉通/造山带深根下方，距地表 >=127 格）
        }

        int caveKind = 0;
        if (carb >= 0.36 && precip >= 0.14) {
            caveKind = 2;    // 溶洞：成熟碳酸盐喀斯特区（须有足够渗流水源）
        } else if (hSurf >= 63.0 && precip >= 0.54 && temp >= 6.0) {
            caveKind = 1;    // 繁茂洞穴：湿暖高补给渗透带中浅层地下
        } else if (carb >= 0.28 && precip >= 0.10 && hSurf >= 72.0) {
            caveKind = 2;    // 溶洞：半干旱高地/次级碳酸盐灰岩区
        }
        return new int[] {caveKind, caveMaxQ, deepMaxQ};
    }

    /**
     * 0081c 局部小气候 {Δt °C, Δp, Δ区系变体}。用户"难道说同湿度只有一种生态群系出现吗？地球中也存在有非常多的局部小气候吧"：
     * 实测雪原/雪林/针叶林连片等效直径 2300–3600 格，同一气候里整片同一群系。按地球上决定局部植被的因素在相邻群系间切换：
     * <ul>
     *   <li>地形位置：起伏层值当相对高低（洼地/谷底 = 负）——洼地湿、冷空气沉积（Δt −0.8、Δp +0.10）；山脊风大偏干（Δt −0.4、Δp −0.10）；</li>
     *   <li>坡向：起伏层 + 宏观面合成坡度，向赤道坡暖干（≤ +1.8 °C、−0.05），向极地坡冷湿（相位随种子，向极方向按纬度三角波求）；</li>
     *   <li>离水远近：河道归一距离 &lt;3、溪 30 格内、小湖 rho &lt;2.5 → 河岸/湖滨湿（≤ +0.15）；</li>
     *   <li>土壤与岩性：克拉通结晶岩土层薄偏干（−0.07×克拉通），沉积盆地土层深偏湿（+0.04×沉积）；区系变体随岩性与地形位置偏移
     *       （地盾偏松林/老龄林一侧、深土偏另一侧），选同色系内的兄弟群系。</li>
     * </ul>
     * 都是连续场（起伏层 λ~150、岩性 64 格网格插值），切换成百格级斑块，不出椒盐（D7）。
     */
    static double[] microclimate(double x, double z, double prox) {
        double h = MacroTerrain.height(x, z);
        double r0 = com.wegener.terrain.Relief.at(x, z, h);
        double k = Math.max(-1, Math.min(1, r0 / 6));                 // 相对高低：−1 洼地 … +1 丘顶
        double vn = com.wegener.hydro.MacroHydro.valleyNorm(x, z);
        if (vn < 2) k = Math.min(k, -0.6 * (2 - vn));                 // 河谷底按洼地算
        double gx = (com.wegener.terrain.Relief.at(x + 6, z, h) - com.wegener.terrain.Relief.at(x - 6, z, h)) / 12
                  + (MacroTerrain.heightMacro(x + 32, z) - MacroTerrain.heightMacro(x - 32, z)) / 64;
        double gz = (com.wegener.terrain.Relief.at(x, z + 6, h) - com.wegener.terrain.Relief.at(x, z - 6, h)) / 12
                  + (MacroTerrain.heightMacro(x, z + 32) - MacroTerrain.heightMacro(x, z - 32)) / 64;
        double tz = Math.floorMod((long) Math.floor(z + latPhase()), (long) LAT_PERIOD);
        double poleSign = tz > LAT_PERIOD * 0.5 ? 1 : -1;              // z 增大方向是否朝极地
        double asp = Math.max(-1, Math.min(1, gz * poleSign / 0.35));  // 上坡朝极 = 坡面朝赤道 = 暖
        double wet = Math.max(Math.max(1 - Math.min(1, prox / 3), 0), 0);
        double dc = com.wegener.erosion.Drainage.creekEdgeDistance(x, z);
        if (dc < 30) wet = Math.max(wet, 1 - dc / 30);
        double pr = com.wegener.erosion.MacroErosion.pondRho(x, z);
        if (pr < 2.5) wet = Math.max(wet, Math.min(1, (2.5 - pr) / 1.5));
        double[] g = com.wegener.terrain.Relief.geology(x, z);
        double crat = g[1], sed = g[2];
        double dt = -0.8 * Math.max(0, -k) - 0.4 * Math.max(0, k) + 1.8 * asp;
        double dp = -0.10 * k - 0.05 * asp + 0.15 * wet - 0.07 * crat + 0.04 * sed;
        double dv = 0.25 * (crat - 0.5 * sed) + 0.10 * k;
        return new double[] {dt, dp, dv, k, Math.hypot(gx, gz)};
    }

    /**
     * 0084 火山岩分布范围倍数（按方向）：用户"火山的周围的火山岩的分布太圆形了"——原按归一距离画正圆。现实里火山岩沿熔岩流成舌状向山下伸、
     * 火山灰偏向下风。倍数 = 1 + 轮廓起伏（2/3 次谐波 ±18%）+ 熔岩流舌（3–6 条，宽 ~0.14 弧度、长 +40–110%）+ 下风偏移（+25%）+ 小尺度参差（λ48）。
     * 活火山全幅、死火山减半（老熔岩流已被风化、植被覆盖）。
     */
    static double volcanicExtent(double[] vo, double x, double z, double q, boolean active) {
        long key = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
        double th = Math.atan2(z - vo[1], x - vo[0]);
        double e = 0.18 * Math.sin(2 * th + 6.283 * hash01(key, 11, 0)) + 0.10 * Math.sin(3 * th + 6.283 * hash01(key, 12, 0));
        int nf = 3 + (int) (4 * hash01(key, 13, 0));
        for (int k = 0; k < nf; k++) {
            // 流舌方向随距离左右摆（顺坡蜿蜒）、越往下越宽（熔岩流在缓坡上摊开）
            double phi = 6.283 * hash01(key, 14, k) + 0.35 * Math.sin(5 * q + 6.283 * hash01(key, 16, k)), len = 0.4 + 0.7 * hash01(key, 15, k);
            double dth = Math.atan2(Math.sin(th - phi), Math.cos(th - phi)), sg = 0.08 + 0.10 * q;
            e += len * Math.exp(-(dth * dth) / (2 * sg * sg));
        }
        double[] wind = windUpwind(latitude01(vo[1]));   // 上风方向 → 下风 = 反向
        e += 0.25 * Math.cos(th - Math.atan2(-wind[1], -wind[0]));
        e += 0.12 * valueNoise(key ^ 0x1A7AL, x, z, 48);
        double f = 1 + (active ? 1.0 : 0.5) * e;
        return Math.max(0.5, f);
    }

    /**
     * 0080t 岸带（实际高出海面 0–3 格、10 格内有海）：陡岸（±3 格内高差 > 2）石岸；否则按噪声（λ160）分沙滩 / 石岸 / 植被直到岸边，
     * 寒带沙滩换雪滩。真实海岸沙滩、砾石滩、岩岸、草木到岸交替出现，不是一圈均匀的沙。
     */
    /** 红树林无根航道缓冲判定：覆盖三角洲主/潮沟水道、大河河口与入海溪流及两侧 buf 格岸缘。 */
    private static boolean inMangroveClearChannel(double x, double z, double buf) {
        if (com.wegener.erosion.MacroErosion.inDeltaWaterwayBuffer(x, z, buf)) return true;
        double[] pr = com.wegener.hydro.MacroHydro.channelGeom(x, z);
        if (pr != null && pr[4] < 0.5 && pr[0] <= pr[1] + buf) return true;
        return com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= buf;
    }

    static final double SHORE_TOP = 68.5, SHORE_REACH = 24.0;

    /** 计算列到宏观海面 (<63) 的渐近距离（>24 返回 25.0）：先用 12/24 两圈早退（与原 shore 等开销），命中海后细化插值。 */
    private static double approxSeaDistance(double x, double z) {
        if (MacroTerrain.height(x, z) < 63.0) return 0.5;
        boolean h24 = false, h12 = false;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25), c = Math.cos(a), s = Math.sin(a);
            if (!h12 && MacroTerrain.height(x + 12.0 * c, z + 12.0 * s) < 63.0) { h12 = true; break; }
            if (MacroTerrain.height(x + 24.0 * c, z + 24.0 * s) < 63.0) h24 = true;
        }
        if (!h12 && !h24) return 25.0;
        if (h12) {
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                if (MacroTerrain.height(x + 5.0 * Math.cos(a), z + 5.0 * Math.sin(a)) < 63.0) return 3.0;
            }
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                if (MacroTerrain.height(x + 8.5 * Math.cos(a), z + 8.5 * Math.sin(a)) < 63.0) return 6.75;
            }
            return 10.25;
        }
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            if (MacroTerrain.height(x + 17.5 * Math.cos(a), z + 17.5 * Math.sin(a)) < 63.0) return 14.75;
        }
        return 20.75;
    }

    /** 地质/地形耦合的海岸滩石指数：低值=海湾/被动陆缘/河口砂滩，高值=岬角/活动陆缘/基岩石岸。 */
    private static double coastalShoreIndex(long s, double x, double z) {
        double seaSum = 0.0;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            double h48 = MacroTerrain.heightMacro(x + 48.0 * Math.cos(a), z + 48.0 * Math.sin(a));
            seaSum += sstep(66.0, 60.0, h48);
        }
        double seaFrac = seaSum * 0.125;
        double[] rg = com.wegener.terrain.Relief.geology(x, z);
        double activeMargin = 1.0 - sstep(900.0, 2400.0, rg[9]);
        double lithRock = 0.22 * rg[12] - 0.20 * rg[2];
        double riverSupply = 0.0;
        double du = com.wegener.erosion.MacroErosion.deltaU(x, z);
        if (du < 2.4) {
            riverSupply = 0.42 * (1.0 - sstep(0.9, 2.4, du));
        } else if (com.wegener.hydro.MacroHydro.riverEdgeDistance(x, z) < 120.0) {
            riverSupply = 0.16;
        }
        double org = 0.24 * valueNoise(s ^ 0xBEAC4L, x, z, 180) + 0.10 * valueNoise(s ^ 0xBEAC5L, x, z, 52);
        return (seaFrac - 0.58) * 1.15 + 0.32 * (activeMargin - 0.25) + lithRock - riverSupply + org - 0.12;
    }

    /** 公开海岸沙滩特征 {沙滩强度 0..1, 岸线指数 n, 离海渐近距离 dSea}，供海岸礁石与岬角立柱选址。 */
    public static double[] coastalBeachInfo(double x, double z) {
        double dSea = approxSeaDistance(x, z);
        if (dSea > SHORE_REACH) return new double[]{0.0, 1.0, dSea};
        double n = coastalShoreIndex(seed(), x, z);
        if (n >= 0.08) return new double[]{0.0, n, dSea};
        double ha = com.wegener.erosion.MacroErosion.finalHeight(x, z);
        double slope = 0;
        for (int k = 0; k < 4; k++) {
            double dx = k == 0 ? 3 : k == 1 ? -3 : 0, dz = k == 2 ? 3 : k == 3 ? -3 : 0;
            slope = Math.max(slope, Math.abs(com.wegener.erosion.MacroErosion.finalHeight(x + dx, z + dz) - ha));
        }
        double bInt = sstep(0.08, -0.45, n) * (1.0 - 0.50 * sstep(0.9, 2.0, slope));
        return new double[]{bInt, n, dSea};
    }

    private static ClimateZone shore(double x, double z, double ha, double[] sm, double[] cd) {
        if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) return null;
        double t = temperature(x, z);
        if (cd != null && (cd[0] > 0.35 || cd[1] > 0.25 || cd[2] > 0.25 || cd[3] > 0.25 || cd[4] > 0.35)) {
            if (cd[0] > 0.35 && ha <= 89.5 && cd[5] <= 34.0) {
                return ClimateZone.STONY_SHORE;
            }
            double p = precipitation(x, z);
            if (cd[4] > 0.35 && ha >= 62.2 && ha <= 65.0 && t >= 1.0 && t < 22.0 && p >= 0.22) {
                return ClimateZone.SWAMP;
            }
            if ((cd[1] > 0.25 || cd[2] > 0.25 || (cd[3] > 0.25 && cd[5] <= 38.0)) && ha < 74.0) {
                return t < -2.0 ? ClimateZone.SNOWY_BEACH : ClimateZone.BEACH;
            }
        }
        double dSea = approxSeaDistance(x, z);
        if (dSea > SHORE_REACH) {
            return null;
        }
        double slope = 0;
        for (int k = 0; k < 4; k++) {
            double dx = k == 0 ? 3 : k == 1 ? -3 : 0, dz = k == 2 ? 3 : k == 3 ? -3 : 0;
            slope = Math.max(slope, Math.abs(com.wegener.erosion.MacroErosion.finalHeight(x + dx, z + dz) - ha));
        }
        long s = seed();
        if (slope > 2.0) return ClimateZone.STONY_SHORE;
        double n = coastalShoreIndex(s, x, z);
        double stonyInt = sstep(0.46, 0.78, n);
        if (stonyInt > 0.02 && dSea <= 4.0 + 18.0 * stonyInt && ha < 63.0 + 5.2 * stonyInt) {
            return ClimateZone.STONY_SHORE;
        }
        double p = precipitation(x, z);
        // 热带湿润平岸红树林：宽度随强度平滑收尖，且避开河口/溪口 4 格无根缓冲
        if (t >= 22 && slope < 1.0 && p >= 0.3) {
            double mInt = Math.min(sstep(-0.42, -0.10, n), sstep(0.35, 0.05, n));
            if (mInt > 0.02 && dSea <= 3.0 + 19.0 * mInt && ha < 63.2 + 3.8 * mInt) {
                if (inMangroveClearChannel(x, z, 4.0)) {
                    int wf = com.wegener.worldgen.WaterFill.top((int) Math.floor(x), (int) Math.floor(z));
                    if (wf != com.wegener.worldgen.WaterFill.NONE) return ClimateZone.RIVER;
                    return ClimateZone.SWAMP;
                }
                return ClimateZone.MANGROVE_SWAMP;
            }
        }
        // 月牙渐变沙滩：宽度与上爬高程按噪声强度连续收尖归零，消除垂直海岸的硬切边
        double bInt = sstep(0.08, -0.45, n) * (1.0 - 0.50 * sstep(0.9, 2.0, slope));
        if (bInt > 0.02 && dSea <= SHORE_REACH * bInt && ha < 62.5 + 5.8 * bInt) {
            return t < -2 ? ClimateZone.SNOWY_BEACH : ClimateZone.BEACH;
        }
        return null;
    }

    private static double sstep(double a, double b, double v) {
        return smooth01((v - a) / (b - a));
    }

    /** 阶段 2 生物地理区系 [0,1]：512 格粗格缓存的板块隔离亲缘（plateKey）+ 陆内平滑过渡噪波（替代纯全局 λ7000 噪声，植物传播/隔离史②）。 */
    public static double regionVariant(double x, double z) {
        State st = requireState();
        long s = st.seed;
        double fx = x / REALM_CELL - 0.5, fz = z / REALM_CELL - 0.5;
        int rx = (int) Math.floor(fx), rz = (int) Math.floor(fz);
        double tx = fx - rx, tz = fz - rz;
        HMemo m = hMemo(st.epoch);
        double r00 = realmCell(st, m, rx, rz), r10 = realmCell(st, m, rx + 1, rz);
        double r01 = realmCell(st, m, rx, rz + 1), r11 = realmCell(st, m, rx + 1, rz + 1);
        double a = r00 + (r10 - r00) * tx, b = r01 + (r11 - r01) * tx;
        double plateBias = a + (b - a) * tz;
        return clamp01(0.5 + plateBias + 0.24 * valueNoise(s ^ 0xC11C5L, x, z, 4800) + 0.06 * valueNoise(s ^ 0xC11C6L, x, z, 1800));
    }

    private static double realmCell(State st, HMemo m, int rx, int rz) {
        long kk = ((long) rx << 32) ^ (rz & 0xFFFFFFFFL);
        int slot = ((rx & 15) << 4) | (rz & 15);
        if (m.rkv[slot] && m.rk[slot] == kk) return m.rv[slot];
        long k = key(rx, rz);
        Double v = st.realm.get(k);
        if (v == null) {
            long pk = MacroTerrain.plateKey(rx * REALM_CELL + REALM_CELL * 0.5, rz * REALM_CELL + REALM_CELL * 0.5);
            v = (hash01(st.seed, pk, 0xB106E0L) - 0.5) * 0.46;
            if (st.realm.size() > CACHE_MAX) st.realm.clear();
            st.realm.put(k, v);
        }
        m.rk[slot] = kk;
        m.rv[slot] = v;
        m.rkv[slot] = true;
        return v;
    }

    // ===== 粗格缓存与水分行进 =====

    static int cellX(double x) { return (int) Math.floor(x / CELL); }
    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    static Cell cell(int cx, int cz) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 255;
        if (m.cv[slot] != null && m.ck[slot] == kk) return m.cv[slot];
        if (st.cells.size() > CACHE_MAX) {
            st.cells.clear();   // 确定性重算
        }
        Cell c = st.cells.computeIfAbsent(key(cx, cz), k -> computeCell(st, m, cx, cz));
        m.ck[slot] = kk;
        m.cv[slot] = c;
        return c;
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
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double fx0 = x / CELL - 1.0, fx1 = x / CELL;
        double fz0 = z / CELL - 1.0, fz1 = z / CELL;
        int cx0 = (int) Math.floor(fx0), cx1 = (int) Math.floor(fx1);
        int cz0 = (int) Math.floor(fz0), cz1 = (int) Math.floor(fz1);
        if (cx1 == cx0 + 1 && cz1 == cz0 + 1) {
            double tx0 = fx0 - cx0, tx1 = fx1 - cx1, tz0 = fz0 - cz0, tz1 = fz1 - cz1;
            if (tx0 == 0.0 && tx1 == 0.0 && tz0 == 0.0 && tz1 == 0.0) {
                double c00 = cellHeight(st, m, cx0, cz0);
                double c10 = cellHeight(st, m, cx0 + 1, cz0);
                double c01 = cellHeight(st, m, cx0, cz0 + 1);
                double c11 = cellHeight(st, m, cx0 + 1, cz0 + 1);
                return (((c00 + c01) + c10) + c11) * 0.25;
            }
            long smKey = ((long) cx0 << 32) ^ (cz0 & 0xFFFFFFFFL);
            int smSlot = ((cx0 & 3) << 2) | (cz0 & 3);
            double[] p = m.smv[smSlot];
            if (!m.smkv[smSlot] || m.smk[smSlot] != smKey) {
                p[0] = cellHeight(st, m, cx0, cz0);     p[1] = cellHeight(st, m, cx0 + 1, cz0);     p[2] = cellHeight(st, m, cx0 + 2, cz0);
                p[3] = cellHeight(st, m, cx0, cz0 + 1); p[4] = cellHeight(st, m, cx0 + 1, cz0 + 1); p[5] = cellHeight(st, m, cx0 + 2, cz0 + 1);
                p[6] = cellHeight(st, m, cx0, cz0 + 2); p[7] = cellHeight(st, m, cx0 + 1, cz0 + 2); p[8] = cellHeight(st, m, cx0 + 2, cz0 + 2);
                m.smk[smSlot] = smKey;
                m.smkv[smSlot] = true;
            }
            double c00 = p[0], c10 = p[1], c20 = p[2];
            double c01 = p[3], c11 = p[4], c21 = p[5];
            double c02 = p[6], c12 = p[7], c22 = p[8];
            double h00 = c00 + (c10 - c00) * tx0, h01 = c01 + (c11 - c01) * tx0, h02 = c02 + (c12 - c02) * tx0;
            double h10 = c10 + (c20 - c10) * tx1, h11 = c11 + (c21 - c11) * tx1, h12 = c12 + (c22 - c12) * tx1;
            double hSum = h00 + (h01 - h00) * tz0;
            hSum += h01 + (h02 - h01) * tz1;
            hSum += h10 + (h11 - h10) * tz0;
            hSum += h11 + (h12 - h11) * tz1;
            return hSum * 0.25;
        }
        double hSum = 0;
        for (int a = 0; a < 2; a++) {
            for (int b = 0; b < 2; b++) {
                hSum += heightBilinear(st, m, x + (a - 0.5) * CELL, z + (b - 0.5) * CELL);
            }
        }
        return hSum * 0.25;
    }

    /** cellBilinear 的高程分量（只读格心高程缓存）。 */
    static double heightBilinear(double x, double z) {
        State st = requireState();
        return heightBilinear(st, hMemo(st.epoch), x, z);
    }

    private static double heightBilinear(State st, HMemo m, double x, double z) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        double c00 = cellHeight(st, m, cx, cz);
        if (tx == 0.0) {
            if (tz == 0.0) return c00;
            return c00 + (cellHeight(st, m, cx, cz + 1) - c00) * tz;
        }
        double c10 = cellHeight(st, m, cx + 1, cz);
        double h0 = c00 + (c10 - c00) * tx;
        if (tz == 0.0) return h0;
        double c01 = cellHeight(st, m, cx, cz + 1), c11 = cellHeight(st, m, cx + 1, cz + 1);
        double h1 = c01 + (c11 - c01) * tx;
        return h0 + (h1 - h0) * tz;
    }

    /**
     * 0080s 线程内直接映射小缓存（256 槽）：热路径剖析里 cellHeight 的哈希查表最多——河道扭曲场 meanderScale 每列两次、
     * 每次 4 个平滑高程 × 4 次双线性 × 4 个格心 = 64 次查表，而这些格心落在很小的范围里。值是纯函数（逐位不变），换种子按代号作废。
     */
    private static final class HMemo {
        final long[] k = new long[8192];
        final double[] v = new double[8192];
        final boolean[] kv = new boolean[8192];
        final long[] ck = new long[256];
        final Cell[] cv = new Cell[256];
        final long[] rk = new long[256];
        final double[] rv = new double[256];
        final boolean[] rkv = new boolean[256];
        final long[] cok = new long[256];
        final double[][] cov = new double[256][];
        final double[] co = new double[3];
        final double[] here = new double[2];
        final double[] tpFast = new double[2];
        final long[] smk = new long[16];
        final double[][] smv = new double[16][9];
        final boolean[] smkv = new boolean[16];
        final double[] shBuf = new double[WIND_CELLS + 2];
        final double[] rainBuf = new double[WIND_CELLS + 2];
        long epoch = 0L;
    }
    private static final ThreadLocal<HMemo> HMEMO = ThreadLocal.withInitial(HMemo::new);

    private static HMemo hMemo(long epoch) {
        HMemo m = HMEMO.get();
        if (m.epoch != epoch) {
            java.util.Arrays.fill(m.kv, false);
            java.util.Arrays.fill(m.cv, null);
            java.util.Arrays.fill(m.rkv, false);
            java.util.Arrays.fill(m.cov, null);
            java.util.Arrays.fill(m.smkv, false);
            m.epoch = epoch;
        }
        return m;
    }

    /** 格心地表高程（= computeCell 的 h；已有完整气候格时直接复用）。 */
    static double cellHeight(int cx, int cz) {
        State st = requireState();
        return cellHeight(st, hMemo(st.epoch), cx, cz);
    }

    /** 供 MacroHydro.rawHeight 零开销读取所在 512 粗格内部 2×2 个 256 气候格心的最大高程（均已由 smoothedHeight 写入 HMemo）。 */
    public static double maxCellHeight2x2(int cx2, int cz2) {
        State st = requireState();
        HMemo m = hMemo(st.epoch);
        double a = Math.max(cellHeight(st, m, cx2, cz2), cellHeight(st, m, cx2 + 1, cz2));
        double b = Math.max(cellHeight(st, m, cx2, cz2 + 1), cellHeight(st, m, cx2 + 1, cz2 + 1));
        return Math.max(a, b);
    }

    private static double cellHeight(State st, HMemo m, int cx, int cz) {
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = ((cx & 127) << 6) | (cz & 63);
        if (m.kv[slot] && m.k[slot] == kk) return m.v[slot];
        double h = cellHeightSlow(st, cx, cz);
        m.k[slot] = kk;
        m.v[slot] = h;
        m.kv[slot] = true;
        return h;
    }

    private static double cellHeightSlow(State st, int cx, int cz) {
        long k = key(cx, cz);
        Cell c = st.cells.get(k);
        if (c != null) return c.h;
        Double v = st.hcells.get(k);
        if (v != null) return v;
        if (st.hcells.size() > CACHE_MAX) st.hcells.clear();   // 纯函数缓存
        double h = MacroTerrain.heightMacro(cx * CELL + CELL * 0.5, cz * CELL + CELL * 0.5);
        st.hcells.put(k, h);
        return h;
    }

    static double[] smoothedClassification(double x, double z) {
        return new double[] {smoothedHeight(x, z), 0.0};
    }

    /** 双线性插值粗格采样 → [h, m]（格心对齐；4 邻格查询，命中路径仍为哈希查找）。 */
    static double[] cellBilinear(double x, double z) {
        double[] out2 = new double[2];
        cellBilinearInto(x, z, out2);
        return out2;
    }

    private static void cellBilinearInto(double x, double z, double[] out2) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;   // 格心坐标系
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        Cell c00 = cell(cx, cz);
        if (tx == 0.0 && tz == 0.0) {
            out2[0] = c00.h; out2[1] = c00.p;
            return;
        }
        if (tz == 0.0) {
            Cell c10 = cell(cx + 1, cz);
            out2[0] = c00.h + (c10.h - c00.h) * tx;
            out2[1] = c00.p + (c10.p - c00.p) * tx;
            return;
        }
        if (tx == 0.0) {
            Cell c01 = cell(cx, cz + 1);
            out2[0] = c00.h + (c01.h - c00.h) * tz;
            out2[1] = c00.p + (c01.p - c00.p) * tz;
            return;
        }
        Cell c10 = cell(cx + 1, cz), c01 = cell(cx, cz + 1), c11 = cell(cx + 1, cz + 1);
        double m0 = c00.p + (c10.p - c00.p) * tx, m1 = c01.p + (c11.p - c01.p) * tx;
        double h0 = c00.h + (c10.h - c00.h) * tx, h1 = c01.h + (c11.h - c01.h) * tx;
        out2[0] = h0 + (h1 - h0) * tz;
        out2[1] = m0 + (m1 - m0) * tz;
    }

    static long key(int cx, int cz) {
        return com.wegener.util.HashKeys.of(cx, cz);
    }

    static final double RECYCLE_MAX = 0.5;   // 0117 热带湿润带陆面再循环（蒸腾回送）抵消的陆上损耗份额

    /**
     * 0117 陆面水汽再循环：热带湿润带（ITCZ）雨林蒸腾把降水送回气团，陆上损耗减半——亚马孙/刚果雨林深入内陆 ~3000 km
     * （地球亚马孙降水再循环率 ~25–35%）；副热带干带与中高纬弱（欧亚、北美内陆照常变干）。只按纬度（行进途经点），不读降水——无环。
     */
    static double recycling(double lat01) {
        return recyclingG(geoLat01(lat01));
    }

    private static double recyclingG(double g) {
        double warm = 1 - smooth01((g - 0.10) / 0.12);                          // 物理纬度 9°..20°（覆盖真实赤道雨林蒸腾带）
        if (warm == 0.0) return 0.0;
        double wet = smooth01((latitudePrecipG(g) - 0.60) / 0.35);
        return RECYCLE_MAX * warm * wet;
    }

    private static double smooth01(double t) {
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** 粗格：h=地表高程（格心），moisture=上风行进后的剩余水分 0..1。
     *  0055b：初值 1.0→0——湿气必须从海上挣来（原设计让板内永远满载，大陆性与信风东湿西干均被吞）；
     *  陆上基础损耗 LAND_RAINOUT/格（大陆性梯度）+ 抬升耗水（雨影）；海上补水。 */
    private static Cell computeCell(State st, HMemo m, int cx, int cz) {
        double hx = cx * CELL + CELL * 0.5, hz = cz * CELL + CELL * 0.5;
        double h = cellHeight(st, m, cx, cz);
        double lat = latitude01(hz);
        double[] wind = windUpwind(lat);
        double ux = wind[0], uz = wind[1];
        // 0056b：三线平均（垂直于风向 ±128）——单线行进曾让格间水分跳动 ±0.1-0.2（各线穿越的丘陵不同），
        // 冷温带双阈值区（0.30/0.55）的群系边界成指状交错（用户"碎片化"批评）
        // 0080z 性能：行进采样改在格心高程网格上双线性插值（heightBilinear，格心高程有缓存、相邻格行进路径大量重叠）。
        // 原每步精确求原地形——每格 3×64=192 次、点不在网格上无法复用，冷启动 44% 的时间在这里（湿润温带冷区块 40–90 ms）。
        // 行进步长本就是一个粗格（256），只估粗尺度雨影；格心插值与之同尺度
        double moistureSum = 0;
        double[] shBuf = m.shBuf;
        if (uz == 0.0) {
            int stepX = ux > 0 ? 1 : -1;
            for (int line = -1; line <= 1; line++) {
                int offZ = stepX * line;
                double lz = hz + offZ * CELL * 0.5;
                double latS = latitude01(lz);
                double gs = geoLat01(latS);
                double coldRetain = 0.40 * smooth01((gs - 0.56) / 0.18);
                double rainout = LAND_RAINOUT * (1 - Math.max(recyclingG(gs), coldRetain));
                int cza = cz + (offZ < 0 ? -1 : 0);
                boolean anySea = false, satSea = false, dryZero = false;
                int seaRun = 0, stopAt = WIND_CELLS;
                double cumLoss = 0.0;
                for (int i = 1; i <= WIND_CELLS; i++) {
                    int ix = cx + stepX * i;
                    double sh;
                    if (offZ == 0) {
                        sh = cellHeight(st, m, ix, cz);
                    } else {
                        double ha = cellHeight(st, m, ix, cza);
                        sh = ha + (cellHeight(st, m, ix, cza + 1) - ha) * 0.5;
                    }
                    shBuf[i] = sh;
                    if (i >= 2 && !anySea) {
                        cumLoss += rainout + ORO_DEPLETE_PER_BLOCK * Math.max(0, shBuf[i - 1] - Math.max(63, sh));
                        if (cumLoss >= 1.0 + 1e-9) { dryZero = true; break; }
                    }
                    if (sh < 63) {
                        anySea = true;
                        if (++seaRun == 7) { satSea = true; stopAt = i; break; }
                    } else {
                        seaRun = 0;
                    }
                }
                double moisture;
                if (dryZero) {
                    moisture = 0.0;
                } else {
                    double prevH;
                    int startI;
                    if (satSea) {
                        moisture = 1.0;
                        prevH = 63.0;
                        startI = stopAt - 7;
                    } else {
                        int ix0 = cx + stepX * (WIND_CELLS + 1);
                        if (offZ == 0) {
                            prevH = cellHeight(st, m, ix0, cz);
                        } else {
                            double ha = cellHeight(st, m, ix0, cza);
                            prevH = ha + (cellHeight(st, m, ix0, cza + 1) - ha) * 0.5;
                        }
                        moisture = 0.0;
                        startI = WIND_CELLS;
                    }
                    for (int i = startI; i >= 1; i--) {
                        double sh = shBuf[i];
                        if (sh < 63) {
                            moisture = Math.min(1.0, moisture + MOIST_RECHARGE);
                        } else {
                            moisture -= rainout + ORO_DEPLETE_PER_BLOCK * Math.max(0, sh - Math.max(63, prevH));
                            moisture = Math.max(0, moisture);
                        }
                        prevH = sh;
                    }
                }
                moistureSum += moisture;
            }
        } else {
            double[] rainBuf = m.rainBuf;
            for (int line = -1; line <= 1; line++) {
                double lx = hx - uz * line * CELL * 0.5, lz = hz + ux * line * CELL * 0.5;   // 垂直风向偏移
                // 0117 行进方向改为"远上风 → 本格"（气团的实际行进方向）：由近及远扫上风，连续 7 格海面即达饱和 1.0，或累计干损 ≥1.0 即必归零，均无需再往远上风查网格。
                boolean anySea = false, satSea = false, dryZero = false;
                int seaRun = 0, stopAt = WIND_CELLS;
                double cumLoss = 0.0;
                for (int i = 1; i <= WIND_CELLS; i++) {
                    double sx = lx + ux * i * CELL, sz = lz + uz * i * CELL;   // 沿上风矢量行进
                    double sh = heightBilinear(st, m, sx, sz);
                    shBuf[i] = sh;
                    if (sh >= 63) {
                        double latS = latitude01(sz);
                        double gs = geoLat01(latS);
                        double coldRetain = 0.40 * smooth01((gs - 0.56) / 0.18);   // 低温低蒸发：等效 50°–67° 副极地保留水分供泰加林
                        double retain = Math.max(recyclingG(gs), coldRetain);
                        rainBuf[i] = LAND_RAINOUT * (1 - retain);
                    }
                    if (i >= 2 && !anySea) {
                        cumLoss += rainBuf[i - 1] + ORO_DEPLETE_PER_BLOCK * Math.max(0, shBuf[i - 1] - Math.max(63, sh));
                        if (cumLoss >= 1.0 + 1e-9) { dryZero = true; break; }
                    }
                    if (sh < 63) {
                        anySea = true;
                        if (++seaRun == 7) { satSea = true; stopAt = i; break; }
                    } else {
                        seaRun = 0;
                    }
                }
                double moisture;
                if (dryZero) {
                    moisture = 0.0;
                } else {
                    double prevH;
                    int startI;
                    if (satSea) {
                        moisture = 1.0;
                        prevH = 63.0;
                        startI = stopAt - 7;
                    } else {
                        prevH = heightBilinear(st, m, lx + ux * (WIND_CELLS + 1) * CELL, lz + uz * (WIND_CELLS + 1) * CELL);
                        moisture = 0.0;
                        startI = WIND_CELLS;
                    }
                    for (int i = startI; i >= 1; i--) {
                        double sh = shBuf[i];
                        if (sh < 63) {
                            moisture = Math.min(1.0, moisture + MOIST_RECHARGE);   // 海上补水
                        } else {
                            moisture -= rainBuf[i] + ORO_DEPLETE_PER_BLOCK * Math.max(0, sh - Math.max(63, prevH));
                            moisture = Math.max(0, moisture);
                        }
                        prevH = sh;
                    }
                }
                moistureSum += moisture;
            }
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
