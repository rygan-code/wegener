package com.wegener.terrain;

/**
 * 0081a 中小尺度起伏层（10–200 格）公开门面：
 * <ul>
 *   <li>64m 联合地质节点缓存与插值见 {@link GeologyGrid64}；</li>
 *   <li>构造陡坎（断层崖 / 克拉通陡崖 / 大断崖）、喀斯特共轭节理、帽岩与桌山见 {@link TectonicScarpsAndKarst}；</li>
 *   <li>基岩中微起伏、沙丘、冻胀丘、恶地、海底起伏与流域剖析指标见 {@link MicroReliefAndDunes}。</li>
 * </ul>
 */
public final class Relief {
    private Relief() {}

    static final int GEO = GeologyGrid64.GEO;

    /** 水体探针（由 MacroErosion 注入：地形层不反向依赖水系层）：(x,z) 半径 r 内有无河谷/溪/小湖。 */
    public interface WaterProbe {
        boolean wet(double x, double z, double r);
    }

    public static void setWaterProbe(WaterProbe p) {
        GeologyGrid64.setWaterProbe(p);
    }

    /** 释放静态地形起伏/岩性缓存，供关服或测试切换调用。 */
    public static void clearState() {
        GeologyGrid64.clearState();
    }

    // ===== 中小尺度起伏、恶地、沙丘、冻胀丘、海底起伏与流域剖析 =====

    /** 起伏增量（格，有正有负）。h1 = 本列原地形。 */
    public static double at(double x, double z, double h1) {
        double[] p = parts(x, z, h1);
        return p[0] + p[1];
    }

    /** 0083 分项：{随机起伏, 非崖特殊地貌, 0}，都已乘海岸渐隐。 */
    public static double[] parts(double x, double z, double h1) {
        double[] out3 = new double[3];
        MicroReliefAndDunes.partsInto(x, z, h1, true, out3);
        return out3;
    }

    /** 与 {@link #parts} 同口径，写入调用方复用的 {@code out3[3]} 以免热路径分配。 */
    public static void partsInto(double x, double z, double h1, double[] out3) {
        MicroReliefAndDunes.partsInto(x, z, h1, true, out3);
    }

    /** 四分项：{随机起伏, 0, 0, 非崖特殊地貌（沙丘/冻胀丘）}，供 {@code MacroErosion.withRelief} 仅对非崖项施以陡坡阻尼。 */
    public static void partsInto4(double x, double z, double h1, double[] out4) {
        MicroReliefAndDunes.partsInto(x, z, h1, true, out4);
    }

    /** 与 {@link #partsInto4} 同口径但不触发水体探针，供粗尺度 LOD 跳过小溪/小湖缓存使用。 */
    public static void partsInto4Coarse(double x, double z, double h1, double[] out4) {
        MicroReliefAndDunes.partsInto(x, z, h1, false, out4);
    }

    /** 100% 无水文/侵蚀状态依赖的起伏分项，供群系定位候选粗筛使用。 */
    public static double[] noHydroParts(double x, double z, double h1) {
        double[] out3 = new double[3];
        MicroReliefAndDunes.evalNoHydro(x, z, h1, true, out3);
        return out3;
    }

    /** 100% 无水文/侵蚀状态依赖的标量起伏，供梯度采样免分配使用。 */
    public static double noHydroAt(double x, double z, double h1) {
        return MicroReliefAndDunes.evalNoHydro(x, z, h1, false, null);
    }

    /** 气候/生物群系专用的中宏观零均值基岩相对起伏。 */
    public static double climateMesoAt(double x, double z, double h1, boolean noHydro) {
        return MicroReliefAndDunes.climateMesoAt(x, z, h1, noHydro);
    }

    /** {@code Ponds.siteLevel} 专用零开销拒止筛查。 */
    public static double pondMountainDrainOrReject(double x, double z, double h1, double drainMax, double liftMax) {
        return MicroReliefAndDunes.pondMountainDrainOrReject(x, z, h1, drainMax, liftMax);
    }

    /** 计算含海岸渐隐的地质省份崎岖度指标，供 {@code Ponds.buildPond} 复用。 */
    public static double staticDrain(double x, double z, double h1) {
        return MicroReliefAndDunes.staticDrain(x, z, h1);
    }

    /** 64 格节点缓存的流域剖析指标（>= 0）。 */
    public static double dissectionIndex(double x, double z) {
        return MicroReliefAndDunes.dissectionIndex(x, z);
    }

    /** 100% 无水文/解剖依赖的恶地地质与气候前置门控。 */
    public static boolean badlandsPreGate(double x, double z, double h1) {
        return MicroReliefAndDunes.badlandsPreGate(x, z, h1);
    }

    /** 0088 / Wave 4H 恶地省权重 0..1。 */
    public static double badlands(double x, double z) {
        return MicroReliefAndDunes.badlands(x, z);
    }

    /** 区块冻土冰核贴图查询：{q, delta, collapsed(0/1), radius}，不在冻胀丘内返回 {@code null}。 */
    public static double[] pingoCoreInfo(double x, double z) {
        return MicroReliefAndDunes.pingoCoreInfo(x, z);
    }

    /** 供 {@code MountainFastScape} 粗节点复用的风成沙海（erg）屏蔽权重 ∈ [0, 1]。 */
    public static double aridErgMaskAt(double x, double z, double[] v) {
        return MicroReliefAndDunes.aridErgMaskAt(x, z, v);
    }

    /** 干旱低地沙海/戈壁砾漠分区权重 ∈ [0, 1]；非干旱低地返回 -1.0。 */
    public static double aridErgFactor(double x, double z) {
        return MicroReliefAndDunes.aridErgFactor(x, z);
    }

    /** 海底中小尺度起伏层（阶段 2，纯函数）。 */
    public static double seafloorRelief(double x, double z, double h) {
        return MicroReliefAndDunes.seafloorRelief(x, z, h);
    }

    // ===== 构造陡坎、喀斯特、帽岩与桌山 =====

    /** 第一性原理统一帽岩完整度场 ∈ [0, 1]。 */
    public static double caprockIntegrity(long seed, double x, double z, double volc) {
        return TectonicScarpsAndKarst.caprockIntegrity(seed, x, z, volc);
    }

    /** 海岸沉溺喀斯特纯负向溶蚀增量（<= 0，桂林/下龙湾/甲米型）。 */
    public static double coastalDrownedKarstDelta(double x, double z, double h1) {
        return TectonicScarpsAndKarst.coastalDrownedKarstDelta(x, z, h1);
    }

    /** 只读喀斯特地貌探针 {inlandKarstW, coastalDrownedW, towerFrac}。 */
    public static double[] karstLandformInfo(double x, double z, double h1) {
        return TectonicScarpsAndKarst.karstLandformInfo(x, z, h1);
    }

    /** 0131 活/年轻火山锥避让系数。 */
    public static double youngVolcanoFade(double x, double z) {
        return TectonicScarpsAndKarst.youngVolcanoFade(x, z);
    }

    /** 前置于 MacroHydro 之前的严格净负向（<= 0）构造断崖、喀斯特溶蚀与克拉通剥蚀面联合高度偏移。 */
    public static double preHydroDenudation(double x, double z, double h0) {
        return TectonicScarpsAndKarst.preHydroDenudation(x, z, h0);
    }

    /** 供 MacroHydro 512m 粗格路由使用的前水文超奈奎斯特尺度净负向剥蚀偏移。 */
    public static double preHydroMacroCellDenudation(double x, double z, double h0) {
        return TectonicScarpsAndKarst.preHydroMacroCellDenudation(x, z, h0);
    }

    /** 供 MountainFastScape 64m 节点对齐的前水文平滑基准高度。 */
    public static double preHydroFastScapeHeight(double x, double z, double[] v) {
        return TectonicScarpsAndKarst.preHydroFastScapeHeight(x, z, v);
    }

    /** 构造陡坎层（断层崖、克拉通陡崖、大断崖）净负向偏移。 */
    public static double tectonic(double x, double z, double h1) {
        return TectonicScarpsAndKarst.tectonic(x, z, h1);
    }

    /** 与 {@link #tectonic} 同口径，供纯宏观群系定位预筛使用。 */
    public static double tectonicNoHydro(double x, double z, double h1) {
        return TectonicScarpsAndKarst.tectonic(x, z, h1);
    }

    /** 构造陡坎层崖面崖壁豁免权重 ∈ [0, 1]。 */
    public static double tectonicCliffMask(double x, double z, double h1) {
        return TectonicScarpsAndKarst.tectonicCliffMask(x, z, h1);
    }

    /** 只读被动陆缘大断崖地貌权重 ∈ [0, 1]（不改变任何地形高度，供地质勘探与定位服务使用）。 */
    public static double greatEscarpmentWeight(double x, double z) {
        double[] g = GeologyGrid64.geo(x, z);
        if (g[GeologyGrid64.IDX_CRUST] < TectonicScarpsAndKarst.GE_C - 0.22
                || g[GeologyGrid64.IDX_CRUST] > TectonicScarpsAndKarst.GE_C + 0.28
                || g[GeologyGrid64.IDX_BOUNDARY_DIST] <= 800.0
                || g[GeologyGrid64.IDX_MTN] >= 80.0
                || g[GeologyGrid64.IDX_SED] >= 0.9) {
            return 0.0;
        }
        double[] wu = TectonicScarpsAndKarst.greatEscarpmentLine(
            com.wegener.climate.MacroClimate.seed(), x, z, g);
        if (wu == null) return 0.0;
        double w = wu[0];
        double u = wu[1];
        double uBack = wu.length > 2 ? wu[2] : u;
        double distFace = Math.min(Math.abs(u), Math.abs(uBack));
        double faceProx = 1.0 - sstep(60.0, 180.0, distFace);
        double decay = 1.0 - sstep(260.0, 420.0, Math.max(0.0, -uBack));
        return w * Math.max(faceProx, 0.55 * decay * (1.0 - sstep(120.0, 260.0, -u)));
    }

    /** 桌山/方山台地门控。 */
    public static double tablelandGate(double x, double z) {
        return TectonicScarpsAndKarst.tablelandGate(x, z);
    }

    /** 区块地表涂装查询：{w, d, hw, arid, crat, temp, precip}，不在桌山崖麓范围返回 {@code null}。 */
    public static double[] tablelandInfo(double x, double z) {
        return TectonicScarpsAndKarst.tablelandInfo(x, z);
    }

    /** 起伏地貌陡壁豁免权重 ∈ [0, 1]，供 {@code SlopeLimiter} 保留陡壁质感。 */
    public static double landformCliffMask(double x, double z, double h1) {
        return TectonicScarpsAndKarst.landformCliffMask(x, z, h1);
    }

    // ===== 64m 地质网格委托与噪声原语 =====

    /** 公开版 64m 地质属性双线性插值（分配新 17 槽数组）。 */
    public static double[] geology(double x, double z) {
        return GeologyGrid64.geology(x, z);
    }

    /** 零分配版 {@link #geology(double, double)}：写入复用数组 {@code out}（至少 17 槽）并返回之。 */
    public static double[] geologyInto(double x, double z, double[] out) {
        return GeologyGrid64.geologyInto(x, z, out);
    }

    static double[] geo(double x, double z) {
        return GeologyGrid64.geo(x, z);
    }

    /** 海洋构造与海域沉积字段 {@code {crust, ridgeW, trenchW, marineSed}}，双线性插值免分配。 */
    public static void oceanGeoInto(double x, double z, double[] out4) {
        GeologyGrid64.oceanGeoInto(x, z, out4);
    }

    /** 海洋构造与海域沉积字段（分配新数组便捷版本）。 */
    public static double[] oceanGeo(double x, double z) {
        return GeologyGrid64.oceanGeo(x, z);
    }

    /** 宏观高程近似（双线性插值 64 格节点底层数据）。 */
    public static double macroHeightApprox(double x, double z) {
        return GeologyGrid64.macroHeightApprox(x, z);
    }

    /** 火山喷发前深部古海相碳酸盐基盘权重，供地热钙华/硅华分异复用。 */
    static double buriedCarbonateSubstrateAt(double x, double z) {
        return GeologyGrid64.buriedCarbonateSubstrateAt(x, z);
    }

    /** 同包 {@link Geology} 复用 64 格节点底层数据。 */
    static double[] geologyNodeBase(int i, int j) {
        return GeologyGrid64.geologyNodeBase(i, j);
    }

    /** 64 格缓存地质-地貌联合节点（供 FastScape 复用）。 */
    public static double[] fastScapeNode(int i, int j) {
        return GeologyGrid64.fastScapeNode(i, j);
    }

    /** 双线性采样山地/高原/盆岭/褶皱包络 {mtn, br, plateau, foldEnv}。 */
    public static void ruggednessInto(double x, double z, double[] out4) {
        GeologyGrid64.ruggednessInto(x, z, out4);
    }

    /** 双线性采样共享 64 格节点的高程与褶皱起伏 {height, fold}。 */
    public static void heightAndFoldInto(double x, double z, double[] out2) {
        GeologyGrid64.heightAndFoldInto(x, z, out2);
    }

    /** 读取共享 64 格节点沉积层理平缓起伏偏移。 */
    public static double bedWarpAt(double x, double z) {
        return GeologyGrid64.bedWarpAt(x, z);
    }

    /** 读取共享 64 格节点活动岩浆与热液动力学场 {hotOrArc, rift, backArcW, conv}。 */
    static void activeThermalInto(double x, double z, double[] out4) {
        GeologyGrid64.activeThermalInto(x, z, out4);
    }

    static double[] node(int i, int j) {
        return GeologyGrid64.node(i, j);
    }

    static double sstep(double a, double b, double v) {
        return GeologyGrid64.sstep(a, b, v);
    }

    /** 0096 供别的包用（小溪域扭曲等）。 */
    public static double fbmPublic(long seed, double x, double z, double wl, int oct, double persist) {
        return GeologyGrid64.fbm(seed, x, z, wl, oct, persist);
    }
}
