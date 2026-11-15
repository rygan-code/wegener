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
    // 纬度周期：极地 z+φ≡0，赤道 z+φ≡周期/2（φ 随种子，见 latitude01）。0081a：24000→16000（赤道到极地 12000→8000）——
    // 用户"一个气候带平均多宽，好像有点太宽了"：实测各带 2000–3700 格（热带合计 4800），雪原/雪林连片等效直径 3700–3900 格（原版群系几百格）；
    // 用户选缩到 2/3：各带约 1300–2500 格，一块大陆跨 2–3 种气候
    static final double LAT_PERIOD = 16000;
    static final double T_EQUATOR = 28, T_POLE = -25;
    static final double TEMP_LAT_POWER = 1.5;   // 0057：温度-纬度幂曲线（线性曾使寒带占 47%）
    // 0114 垂直比例尺统一为 1 格 = 22 m（用户选 A：地形上限 450 ≈ 8.5 km ≈ 珠峰、陆地均高 ≈ 770 m ≈ 地球 840 m）→ 递减率 6.5 °C/km × 0.022 = 0.143 °C/格。
    // 原 0.06 °C/格（隐含 1 格 ≈ 9–11 m）与构造探针的 30 m/格两套口径并存
    static final double LAPSE_PER_BLOCK = 0.143;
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
        COAST.clear();   // 0080v
        memoGen++;   // 0080s：线程内格心高程小缓存作废
        BOUND_SEED.set(seed);
        phase = hash01(seed, 0x0073L, 0x1A7L) * LAT_PERIOD;   // 0080z 纬度相位（决策0073）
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

    /**
     * 纬度 0=赤道 1=极地（三角波，周期 24000）：lat = |floorMod(z + φ, 24000) − 12000| / 12000。
     * 0080z（决策0073 落地）：φ 随种子在 [0, 24000) 均匀分布，一个 φ 管整个纬度框架（气温、风带、雨带、东西岸、群系同相）。
     * 原 φ ≡ 0：所有种子 z≡0 都是极地，原点附近永远寒带（用户"出生点似乎还是固定在寒带，随种子改变的相位没有发挥作用"——0073 一直停在草案）。
     */
    public static double latitude01(double z) {
        double t = Math.floorMod((long) Math.floor(z + phase), (long) LAT_PERIOD);
        return Math.abs(t - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
    }

    private static volatile double phase = 0;

    /** 0124 按种子直接算的纬度（与 {@link #latitude01(double)} 绑定后同值）——地形层用，不依赖 bindSeed 的先后。 */
    public static double latitude01(long seed, double z) {
        double ph = hash01(seed, 0x0073L, 0x1A7L) * LAT_PERIOD;
        double t = Math.floorMod((long) Math.floor(z + ph), (long) LAT_PERIOD);
        return Math.abs(t - LAT_PERIOD * 0.5) / (LAT_PERIOD * 0.5);
    }

    /** 纬度相位 φ（格）。 */
    public static double latPhase() {
        return phase;
    }

    /** 离 z=0 最近的赤道 z（门禁/探针按纬度反推窗口用，D5）。 */
    public static double equatorZ() {
        double z = Math.floorMod((long) Math.floor(LAT_PERIOD * 0.5 - phase), (long) LAT_PERIOD);
        return z > LAT_PERIOD * 0.5 ? z - LAT_PERIOD : z;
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
    public static double latitudePrecip(double lat01) {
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
        return base - LAPSE_PER_BLOCK * Math.max(0, h - 63) + noise + coast(x, z)[0];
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
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        double[] a = coastCell(cx, cz), b = coastCell(cx + 1, cz), c = coastCell(cx, cz + 1), d = coastCell(cx + 1, cz + 1);
        double[] r = new double[3];
        for (int k = 0; k < 3; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r[k] = h0 + (h1 - h0) * tz;
        }
        return r;
    }

    private static final ConcurrentHashMap<Long, double[]> COAST = new ConcurrentHashMap<>();

    private static double[] coastCell(int cx, int cz) {
        long k = key(cx, cz);
        double[] v = COAST.get(k);
        if (v != null) return v;
        double dW = Double.MAX_VALUE, dE = Double.MAX_VALUE;
        for (int s = 1; s <= 10; s++) {
            if (dW == Double.MAX_VALUE && cellHeight(cx - s, cz) < 63) dW = s * CELL - CELL * 0.5;
            if (dE == Double.MAX_VALUE && cellHeight(cx + s, cz) < 63) dE = s * CELL - CELL * 0.5;
        }
        double oW = dW == Double.MAX_VALUE ? 0 : Math.exp(-dW / 1200), oE = dE == Double.MAX_VALUE ? 0 : Math.exp(-dE / 1200);
        double lat = latitude01(cz * CELL + CELL * 0.5);
        double wSub = Math.exp(-Math.pow((lat - 0.29) / 0.11, 2)), wMid = Math.exp(-Math.pow((lat - 0.58) / 0.14, 2));
        double dT = wSub * (-3.0 * oW + 1.5 * oE) + wMid * (4.0 * oW - 3.0 * oE);
        double pMul = 1 - 0.6 * wSub * oW;
        double pAdd = 0.20 * wSub * oE + 0.18 * wMid * oW - 0.05 * wMid * oE;
        v = new double[]{dT, pMul, pAdd};
        if (COAST.size() > CACHE_MAX) COAST.clear();
        COAST.put(k, v);
        return v;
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
        double[] co = coast(x, z);   // 0080v 东西岸
        return clamp01((latitudePrecip(lat) * (0.25 + 0.75 * here[1]) + ORO_LOCAL_LIFT_PER_BLOCK * lift) * co[1] + co[2] + noise);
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
        // 0080t：原地形在海里的不判河流群系——入海段河道在海面上也有水位，群系判成河流，水色与周围海水不同，
        // 游戏里像海里多出一条河（用户"河流有时候错误的被生成在了海里"）
        if (!Double.isNaN(wl) && MacroTerrain.height(x, z) >= 63) {
            return temperature(x, z) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
        }
        // 0082 火山：活火山上半锥（归一距离 <0.55）裸岩火山灰；年轻火山岛的下半锥（洋上活火山 <1.0）熔岩低地；
        // 死火山破火山口及口沿（<0.32）。都只在海面以上（水下部分照常是海洋群系）
        // 岛弧层状火山（凹形锥，山体窄）：活火山上部 <0.45、死火山顶 <0.25
        // 0084：逐座看候选火山（原只看归一距离最近的一座——活火山与相邻死火山之间按"谁近"一刀切成直线）：任一活火山覆盖 → 活火山岩，
        // 否则任一死火山顶覆盖 → 死火山，否则洋上活火山下半锥 → 火山岛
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
            double qv = q / volcanicExtent(vo, x, z, q, active);
            if (active && qv < (arc ? 0.45 : 0.55)) { vz = ClimateZone.ACTIVE_VOLCANO; ventQ = q; break; }
            if (!active && qv < (arc ? 0.25 : 0.32)) vz = ClimateZone.EXTINCT_VOLCANO;
            else if (active && vo[5] > 0.5 && q < 1.0 && vz == null) vz = ClimateZone.VOLCANIC_ISLAND;
        }
        if (vz != null) {
            double hF = com.wegener.erosion.MacroErosion.finalHeight(x, z);
            if (hF >= 63) return volcanoSnow(vz, climateZone(x, z), hF, ventQ);
        }
        return climateZone(x, z);
    }

    /**
     * 0124 火山群系按本地气候积雪（用户"有些我们新设置的火山地形不会降雪，也不会有雪的覆盖，空中飘着一些灰尘颗粒"）。
     * 火山群系是数据包里的固定群系，原版积雪只看"群系温度 − 0.00125·(y − 80) &lt; 0.15"：活火山 1.2、火山岛 0.9 在任何可达高度都不下雪，
     * 寒带/高山上的活火山整座光秃（周围雪坡、雪林）；死火山 0.2 在 y&gt;120、黄石型 0.25 在 y&gt;160 一律下雪，与纬度无关（热带高原上的死火山口也积雪）。
     * 改为：火山群系与同一列的气候群系（不看火山时的分类，雪线/林线/季节积雪带都按本地气温）积雪与否不一致时，让位于气候——
     * 活火山只留火山口地热区（归一距离 &lt;{@link #VENT_Q}：喷气孔、热地面融雪，埃里伯斯/维拉利卡口沿常年无雪）裸岩，锥体其余换成无树的高山积雪群系；
     * 火山岛下坡、死火山口、破火山口高原直接用气候群系（热泉/钙华由区块生成器按破火山口位置放，不依赖群系）。
     */
    static final double VENT_Q = 0.12;   // 0124 火山口地热区（≈2–3 倍活火山口半径 0.035–0.06）

    static ClimateZone volcanoSnow(ClimateZone vz, ClimateZone base, double hL, double ventQ) {
        if (ClimateZone.snowsAt(vz, hL) == ClimateZone.snowsAt(base, hL)) return vz;
        if (vz == ClimateZone.ACTIVE_VOLCANO) {
            if (ventQ < VENT_Q) return vz;   // 火山口地热区：周围积雪，口内裸岩
            // 冷的锥体：气候分出的若是无树的高山冰雪群系就用它，否则（针叶林、雪原等有树/草的群系）用雪坡——活火山锥上不长林
            switch (base) {
                case SNOWY_SLOPES: case JAGGED_PEAKS: case FROZEN_PEAKS: case ICE_SPIKES: return base;
                default: return ClimateZone.SNOWY_SLOPES;
            }
        }
        return base;
    }

    /** 0124 气候分类（不看火山覆盖）：原 classify 的火山之后部分。 */
    static ClimateZone climateZone(double x, double z) {
        double[] sm = smoothedClassification(x, z);
        // 0080t 海岸按实际地面判：原只看 256 格平滑高程——①平滑场 63–66 一圈全判沙滩，大片均匀、光滑；
        // ②实际已高出海面、平滑场仍低于 63 的岸判成海洋群系（寒带 frozen ocean），陆上铺草方块（用户第 5、6 条）。
        if (sm[0] < 72) {
            double ha = com.wegener.erosion.MacroErosion.finalHeight(x, z);
            // 0080y 三角洲湿地：扇面上（含水深 ≤3 的潮间浅水）热带判红树林沼泽、温带判沼泽，寒带照常（北极三角洲是苔原）。
            // 原三角洲平原高出海面 <3 格，全判沙滩/石岸——现实大河三角洲是湿地（恒河孙德尔本斯红树林、密西西比/多瑙河沼泽）
            if (ha >= 60 && ha < 67 && com.wegener.erosion.MacroErosion.deltaU(x, z) < 1.0) {
                double td = temperature(x, z);
                if (td >= 20) return ClimateZone.MANGROVE_SWAMP;
                if (td >= 3) return ClimateZone.SWAMP;
            }
            // 0091 顶块 y = ⌈ha⌉−1：62 < ha < 63 的列顶块在 y62、与海面齐平且露天（不在水下），原判海洋群系 → 海洋群系地表规则在露天陆地铺草，
            // 沙滩外缘一圈草方块把沙滩与海隔开（用户"beach 的外侧有一层草方块隔绝了海洋和沙滩"；出生点一带 1200² 这样的列 11841，89% 判暖水海洋）
            if (ha <= 62) {
                // 0101 封闭的内陆低洼水体（不连外洋）是湖，不是海：同大湖判河流/冻河群系（原成暖水海洋珊瑚礁、冰冻海洋冰山）
                if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) return temperature(x, z) < 0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                return ClimateZone.ocean(temperature(x, z), Math.min(sm[0], ha));
            }
            if (ha < SHORE_TOP) return shore(x, z, ha, sm);
            sm = new double[]{Math.max(sm[0], 66), sm.length > 1 ? sm[1] : 0};
        }
        // 0085 气温按本地实际高度（最终地形）递减——原换算到 512 格平滑高程，山峰与山谷同温，垂直分带出不来
        double hL = com.wegener.erosion.MacroErosion.finalHeight(x, z);
        double t = temperature(x, z) + LAPSE_PER_BLOCK * Math.max(0, surfaceHeight(x, z) - 63)
                 - LAPSE_PER_BLOCK * Math.max(0, hL - 63);

        double steep = 0;
        for (int d = 0; d < 2; d++) {
            double dx = d == 0 ? CELL : 0, dz = d == 0 ? 0 : CELL;
            steep = Math.max(steep, Math.abs(sm[0] - heightBilinear(x + dx, z + dz)));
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
        // 0081c 局部小气候（地形位置/坡向、离水远近、土壤与岩性）：只改群系选择用的 t/p/区系变体，不进气温/降水场（水系不变）
        double[] mc = microclimate(x, z, prox);
        double slopeL = mc[4];   // 本地坡度用小气候里已算的梯度（起伏层 + 宏观面）——原另取 4 点最终面，冷启动群系 3→17 ms/chunk
        t += mc[0];
        p += mc[1];
        double vMicro = clamp01(regionVariant(x, z) + mc[2]);
        // 0080y 河漫滩湿地：湿润温暖、低平（256 格内高差 <5）的低地河边（河宽 2 倍以内）判沼泽，按 λ300 噪声成片而非整条河岸。
        // 原湿地只有"降水 ≥0.8 的低地"一条，沼泽只占陆地 0.39%（地球湿地约 6%）
        if (prox < 2 && sm[0] < 76 && steep < 5 && p >= 0.55 && t >= 6 && t <= 24
                && valueNoise(seed() ^ 0xC13F9L, x, z, 300) > 0.0) {
            return ClimateZone.SWAMP;
        }
        // 0085 竹林斑块：湿热/亚热带湿润（≥16 °C、P ≥0.72）、山区以下，按 λ280 噪声成片——用户"发现竹林没有生成"：原只在区系变体 >0.85
        //（λ7000 大区域）的湿热区出，竹林占陆地 0.61%、出生点（赤道雨林）最近一片在 5762 格外。现实竹林多是镶嵌在湿润森林里的斑块（东南亚/华南）
        if (t >= 16 && p >= 0.72 && hL < 140 && valueNoise(seed() ^ 0xBA4B0L, x, z, 280) > 0.45) return ClimateZone.BAMBOO_JUNGLE;
        // 0088 恶地省（层状台地峡谷型，见 Relief.badlands）：成片；较湿润（P ≥0.24）时一半台面成疏林恶地
        if (hL < 220) {
            double bw = com.wegener.terrain.Relief.badlands(x, z);
            if (bw > 0.5) return p >= 0.24 && valueNoise(seed() ^ 0xBAD2L, x, z, 300) > 0.5 ? ClimateZone.WOODED_BADLANDS : ClimateZone.BADLANDS;
        }
        return ClimateZone.classify(t, p, sm[0], Math.min(1, steep / 120), vMicro, mc[3], hL, slopeL);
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
        double tz = Math.floorMod((long) Math.floor(z + phase), (long) LAT_PERIOD);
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
        long key = (long) vo[6];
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
    // 0104 沙滩加宽（用户"沙滩宽度确实可以增大"）：岸带上限 高出海面 3 → 5 格（66 → 68）、离海 10 → 18 格。
    // 实测原沙滩占海岸线 26–29%（地球沙质海岸 ~31%），射线量宽平均 13–16 格；缓坡海岸上岸带随之约宽一倍，陡岸（坡 &gt;2 → 石岸）不变
    static final double SHORE_TOP = 68, SHORE_REACH = 18;

    private static ClimateZone shore(double x, double z, double ha, double[] sm) {
        double t = temperature(x, z);
        // 只在海边成岸带：10 格内（8 个方向）有海（宏观面低于海平面）。原只看高度——三角洲平原、海边低平原整片高出海面 <3 格，
        // 全判成沙滩（寒带三角洲窗 200 多格见方一片沙）
        boolean nearSea = false;
        for (int k = 0; k < 16 && !nearSea; k++) {   // 0104 两圈（9 / 18 格）
            double a = (k & 7) * Math.PI / 4, rr = k < 8 ? SHORE_REACH / 2 : SHORE_REACH;
            nearSea = MacroTerrain.height(x + rr * Math.cos(a), z + rr * Math.sin(a)) < 63;
        }
        if (!nearSea) return ClimateZone.classify(t, precipitation(x, z), Math.max(sm[0], SHORE_TOP), 0, regionVariant(x, z));
        double slope = 0;
        for (int k = 0; k < 4; k++) {
            double dx = k == 0 ? 3 : k == 1 ? -3 : 0, dz = k == 2 ? 3 : k == 3 ? -3 : 0;
            slope = Math.max(slope, Math.abs(com.wegener.erosion.MacroErosion.finalHeight(x + dx, z + dz) - ha));
        }
        double n = valueNoise(seed() ^ 0xBEAC4L, x, z, 160) + 0.35 * valueNoise(seed() ^ 0xBEAC5L, x, z, 48);
        if (slope > 2.0 || n > 0.55) return ClimateZone.STONY_SHORE;
        // 0080y 热带低平湿润海岸一部分成红树林（现实红树林占热带海岸线约 1/4–1/3；原红树林沼泽全世界 0 格）
        if (t >= 22 && slope < 1.0 && n > -0.45 && n < 0.35 && precipitation(x, z) >= 0.3) return ClimateZone.MANGROVE_SWAMP;
        if (n < 0.0) return t < -2 ? ClimateZone.SNOWY_BEACH : ClimateZone.BEACH;
        // 植被直到岸边：按本地气候分类（高程抬到岸带之上，不再落回沙滩带）
        double p = precipitation(x, z);
        return ClimateZone.classify(t, p, Math.max(sm[0], 66), 0, regionVariant(x, z));
    }

    /** 006 生物地理区域噪声 [0,1)（λ7000——同气候带内的区系变体选择：植物区系界代理；变体只在同色系内切换，D7 散点教训）。 */
    public static double regionVariant(double x, double z) {
        return clamp01(0.5 + 0.5 * valueNoise(seed() ^ 0xC11C5L, x, z, 7000));
    }

    // ===== 粗格缓存与水分行进 =====

    static int cellX(double x) { return (int) Math.floor(x / CELL); }
    static int cellZ(double z) { return (int) Math.floor(z / CELL); }

    static Cell cell(int cx, int cz) {
        HMemo m = hMemo();
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = (cx * 31 + cz) & 255;
        if (m.ck[slot] == kk && m.cv[slot] != null) return m.cv[slot];
        if (CELLS.size() > CACHE_MAX) {
            CELLS.clear();   // 确定性重算
        }
        Cell c = CELLS.computeIfAbsent(key(cx, cz), k -> computeCell(cx, cz));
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
        HMemo m = hMemo();
        double fx0 = x / CELL - 0.5, fx1 = (x + CELL) / CELL - 0.5;
        double fz0 = z / CELL - 0.5, fz1 = (z + CELL) / CELL - 0.5;
        int cx0 = (int) Math.floor(fx0), cx1 = (int) Math.floor(fx1);
        int cz0 = (int) Math.floor(fz0), cz1 = (int) Math.floor(fz1);
        if (cx1 == cx0 + 1 && cz1 == cz0 + 1) {
            double tx0 = fx0 - cx0, tx1 = fx1 - cx1, tz0 = fz0 - cz0, tz1 = fz1 - cz1;
            double c00 = cellHeight(m, cx0, cz0),     c10 = cellHeight(m, cx0 + 1, cz0),     c20 = cellHeight(m, cx0 + 2, cz0);
            double c01 = cellHeight(m, cx0, cz0 + 1), c11 = cellHeight(m, cx0 + 1, cz0 + 1), c21 = cellHeight(m, cx0 + 2, cz0 + 1);
            double c02 = cellHeight(m, cx0, cz0 + 2), c12 = cellHeight(m, cx0 + 1, cz0 + 2), c22 = cellHeight(m, cx0 + 2, cz0 + 2);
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
                hSum += heightBilinear(m, x + a * CELL, z + b * CELL);
            }
        }
        return hSum * 0.25;
    }

    /** cellBilinear 的高程分量（只读格心高程缓存）。 */
    static double heightBilinear(double x, double z) {
        return heightBilinear(hMemo(), x, z);
    }

    private static double heightBilinear(HMemo m, double x, double z) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        double c00 = cellHeight(m, cx, cz), c10 = cellHeight(m, cx + 1, cz), c01 = cellHeight(m, cx, cz + 1), c11 = cellHeight(m, cx + 1, cz + 1);
        double h0 = c00 + (c10 - c00) * tx, h1 = c01 + (c11 - c01) * tx;
        return h0 + (h1 - h0) * tz;
    }

    /**
     * 0080s 线程内直接映射小缓存（256 槽）：热路径剖析里 cellHeight 的哈希查表最多——河道扭曲场 meanderScale 每列两次、
     * 每次 4 个平滑高程 × 4 次双线性 × 4 个格心 = 64 次查表，而这些格心落在很小的范围里。值是纯函数（逐位不变），换种子按代号作废。
     */
    private static final class HMemo {
        final long[] k = new long[4096];
        final double[] v = new double[4096];
        final long[] ck = new long[256];
        final Cell[] cv = new Cell[256];
        long gen = -1;
    }
    private static final ThreadLocal<HMemo> HMEMO = ThreadLocal.withInitial(HMemo::new);
    private static volatile long memoGen = 0;

    private static HMemo hMemo() {
        HMemo m = HMEMO.get();
        if (m.gen != memoGen) {
            java.util.Arrays.fill(m.k, Long.MIN_VALUE);
            java.util.Arrays.fill(m.ck, Long.MIN_VALUE);
            java.util.Arrays.fill(m.cv, null);
            m.gen = memoGen;
        }
        return m;
    }

    /** 格心地表高程（= computeCell 的 h；已有完整气候格时直接复用）。 */
    static double cellHeight(int cx, int cz) {
        return cellHeight(hMemo(), cx, cz);
    }

    private static double cellHeight(HMemo m, int cx, int cz) {
        long kk = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        int slot = ((cx & 63) << 6) | (cz & 63);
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
        return new double[] {smoothedHeight(x, z), 0.0};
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

    static final double RECYCLE_MAX = 0.5;   // 0117 热带湿润带陆面再循环（蒸腾回送）抵消的陆上损耗份额

    /**
     * 0117 陆面水汽再循环：热带湿润带（ITCZ）雨林蒸腾把降水送回气团，陆上损耗减半——亚马孙/刚果雨林深入内陆 ~3000 km
     * （地球亚马孙降水再循环率 ~25–35%）；副热带干带与中高纬弱（欧亚、北美内陆照常变干）。只按纬度（行进途经点），不读降水——无环。
     */
    static double recycling(double lat01) {
        double warm = 1 - smooth01((lat01 - 0.10) / 0.12);                          // 南北纬 ~9° 内全额、~20° 外为 0
        double wet = smooth01((latitudePrecip(lat01) - 0.60) / 0.35);
        return RECYCLE_MAX * warm * wet;
    }

    private static double smooth01(double t) {
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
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
        // 0080z 性能：行进采样改在格心高程网格上双线性插值（heightBilinear，格心高程有缓存、相邻格行进路径大量重叠）。
        // 原每步精确求原地形——每格 3×64=192 次、点不在网格上无法复用，冷启动 44% 的时间在这里（湿润温带冷区块 40–90 ms）。
        // 行进步长本就是一个粗格（256），只估粗尺度雨影；格心插值与之同尺度
        HMemo m = hMemo();
        double moistureSum = 0;
        for (int line = -1; line <= 1; line++) {
            double lx = hx - uz * line * CELL * 0.5, lz = hz + ux * line * CELL * 0.5;   // 垂直风向偏移
            // 0117 行进方向改为"远上风 → 本格"（气团的实际行进方向）。原从本格往上风走、取最远端的水分——结果与离海远近无关
            //（实测上风连续陆地 >4000 km 的深内陆水分 0.80–0.84，比海岸 0.72–0.80 还湿），大陆性只剩纬度带（解释降水方差 63–73%）
            double moisture = 0.0;
            double prevH = heightBilinear(m, lx + ux * (WIND_CELLS + 1) * CELL, lz + uz * (WIND_CELLS + 1) * CELL);
            for (int i = WIND_CELLS; i >= 1; i--) {
                double sx = lx + ux * i * CELL, sz = lz + uz * i * CELL;   // 沿上风矢量行进
                double sh = heightBilinear(m, sx, sz);
                if (sh < 63) {
                    moisture = Math.min(1.0, moisture + MOIST_RECHARGE);   // 海上补水
                } else {
                    moisture -= LAND_RAINOUT * (1 - recycling(latitude01(sz))) + ORO_DEPLETE_PER_BLOCK * Math.max(0, sh - Math.max(63, prevH));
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
