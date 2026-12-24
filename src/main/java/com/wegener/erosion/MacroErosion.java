package com.wegener.erosion;

import com.wegener.climate.ClimateZone;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.ElevationCap;

/**
 * W4 侵蚀与沉积（决策0062 骨架 + 0064 关闭轮）：纯函数分层——在 W3 河槽面（height₃）
 * 之上施加沉积填方（冲积扇/三角洲）与山麓碎屑坡。
 *
 * <p><b>冲积扇</b>（0064）：河格坡度骤减（上游降 ≥FAN_STEEP/格、下游降 ≤1/5）= 出山口，
 * 下游半圆锥面 S(d)=水位+FAN_LIP−坡×d 填方 max(h₃,S)；河槽条带内不填（单股河穿扇）；
 * 湖面内不填（水下归三角洲）；扇坡 ≤0.5×供流坡（体量与来源挂钩——材料账本供给上限）。
 * <b>三角洲</b>（0064）：河口格（下游=湿湖/海）水下楔 S(d)=W−1−坡×d，填到恒低于水面
 * DELTA_SUB（不出干岛），河口深槽线保持。
 * <b>talus</b>（热力侵蚀近似）：坡度超休止角处松散下行垫高低侧（决策0062；幅度封顶，
 * 坡面来源未做转移式扣减——材料账本单列近似项）。</p>
 *
 * <p>材料账本（0064 定案，简化版）：挖方=河槽+湖盆雕刻（h₁−h₃）；填方=扇+三角洲+talus
 * （h₃−h₄）；门禁=沉积填方 ≤ 挖方（填方不得凭空）+ 特征存在率。全流域沉积路由递延 D9。
 * 纯函数 (种子,x,z)→最终落块高程；气候/水网在未侵蚀面算（D6）。
 * P6：与 MacroTerrain 同种子生命周期。</p>
 */
public final class MacroErosion {

    /** 岩屑休止角（碎屑坡最大坡度）。 */
    static final double TALUS_SLOPE = Math.tan(Math.toRadians(33.0));
    /** 坡度基线（格）——大于此尺度的坡不受 talus 钳制（构造陡崖保留）。 */
    static final int BASE = 96;   // 0062b：64→96——基线加大（短基线只碰噪声毛刺，不触丘陵带）
    static final double TALUS_MAX_LIFT = 35.0;   // 0062b：碎屑裙垫高上限（无上限曾堆 340 格墙）
    // 0064 沉积地貌参数（P2）
    static final double FAN_STEEP = 12.0;      // 出山口上游降门槛（格/512 格）
    static final double FAN_R0 = 120.0, FAN_RQ = 30.0;   // 扇半径 = R0+RQ√q
    static final double FAN_LIP = 8.0;         // 扇缘高于河口水位（扇体高于轴部平原=perched fan；原 2 被 W3 泛滥平原占满容积，实测最大填仅 2.2）
    static final double FAN_SLOPE_FRAC = 0.5;  // 扇坡 ≤ 供流坡 × 此系数（体量供给上限）
    static final double FAN_SLOPE_MIN = 0.02, FAN_SLOPE_MAX = 0.05;
    static final double DELTA_R0 = 592.0, DELTA_RQ = 25.0;   // 三角洲半径（592=格尺度偏移 512+80——河口格心到受水水缘）
    static final double DELTA_SLOPE = 0.005;   // 水下楔坡。0080i：0.015→0.005——真实三角洲顶积层近平（≤0.001）；原坡 400 格就低于水面 6 格，河口浅陆架（水深 2–6）整片高于楔面、永远不填
    static final double DELTA_BAND = 24, DELTA_LAND_DEPTH = 3;   // 0080m 三角洲平原离河槽的最大距离
    static final double DELTA_LAND_TOP = 0.7, DELTA_LAND_R0 = 60, DELTA_LAND_RQ = 12;   // 0080m 三角洲平原：顶高出海面 / 半径
    static final double MFAN_Q = 4, MFAN_R0 = 30, MFAN_RQ = 14, MFAN_TOP = 0.8;   // 0080u 三角洲扇：最小流量 / 半径 R0+RQ·√q / 扇心高出水面（0080v 去掉水深上限，外形只由椭圆定）
    static final double DELTA_SUB = 1.5;       // 楔顶恒低于水面（不出干岛）
    static final double DELTA_MAX_DEPTH = 20.0;   // 0069：只在浅水成洲（水深 ≤20）——原实现把 -54 的深海底也填到 55（110 格厚假陆架）
    static final int[][] NB8 = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};

    private MacroErosion() {}

    private static final class CraterState {
        final long climateEpoch, erosionEpoch;
        final java.util.concurrent.ConcurrentHashMap<Long, Double> map = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Double> coarseMap = new java.util.concurrent.ConcurrentHashMap<>();
        CraterState(long climateEpoch, long erosionEpoch) {
            this.climateEpoch = climateEpoch;
            this.erosionEpoch = erosionEpoch;
        }
    }

    static final class State {
        final long epoch;
        final com.wegener.util.ChunkDoubleCache colsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> colsFrac = new java.util.concurrent.ConcurrentHashMap<>();
        final com.wegener.util.ChunkDoubleCache bcolsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> bcolsFrac = new java.util.concurrent.ConcurrentHashMap<>();   // 0080j 刻溪前
        final java.util.concurrent.ConcurrentHashMap<Long, java.util.List<double[]>> fans = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, java.util.List<double[]>> lakeDeltas = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, double[][]> depCells = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Double> talusNodes = new java.util.concurrent.ConcurrentHashMap<>();
        volatile CraterState craterState;
        State(long epoch) { this.epoch = epoch; }
    }

    private static final int FRAC_CACHE_MAX = 16_384;
    private static final double[] TALUS_DX = {BASE, -BASE, 0.0, 0.0};
    private static final double[] TALUS_DZ = {0.0, 0.0, BASE, -BASE};

    private static final class WorkMemo {
        long gen = -1;
        final long[] fhQx = new long[1024], fhQz = new long[1024];
        final double[] fhV = new double[1024];
        final boolean[] fhOk = new boolean[1024];
        final long[] bfQx = new long[1024], bfQz = new long[1024];
        final double[] bfV = new double[1024];
        final boolean[] bfOk = new boolean[1024];
        final double[] rp4 = new double[4];
        final double[] fsReg = new double[1];
        final double[] st2 = new double[2];
        int lastDepCx = Integer.MIN_VALUE, lastDepCz = Integer.MIN_VALUE;
        double[][] lastDepArr = null;
    }
    private static final ThreadLocal<WorkMemo> WMEMO = ThreadLocal.withInitial(WorkMemo::new);

    private static WorkMemo workMemo(State st) {
        WorkMemo m = WMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.fhOk, false);
            java.util.Arrays.fill(m.bfOk, false);
            m.lastDepCx = Integer.MIN_VALUE;
            m.lastDepCz = Integer.MIN_VALUE;
            m.lastDepArr = null;
            m.gen = st.epoch;
        }
        return m;
    }

    private static int memoSlot1024(long qx, long qz) {
        long h = qx * 0x9E3779B97F4A7C15L ^ qz * 0xBF58476D1CE4E5B9L;
        return (int) ((h >>> 32) ^ (h >>> 48)) & 1023;
    }

    private static volatile State STATE = new State(com.wegener.util.SeedEpoch.erosion());

    /** 当前侵蚀状态纪元号（供密度函数线程缓存失效判定）。 */
    public static long epoch() {
        return STATE.epoch;
    }

    public static void bindSeed(long seed) {
        long epoch = com.wegener.util.SeedEpoch.nextErosion();
        STATE = new State(epoch);
        Ponds.bindSeed(seed);    // 0080p 小湖层（先于 Creeks / GlacialPiedmontLakes 绑定）
        GlacialPiedmontLakes.bindSeed(seed);
        Creeks.bindSeed(seed);   // 0080j 小溪层（复用 Ponds / GlacialPiedmontLakes 无环出口）
        Oxbows.bindSeed(seed);   // 0106 牛轭湖
        CoralAtolls.bindSeed(seed);
        OceanLandforms.bindSeed(seed);
        CoastalDynamics.bindSeed(seed);
        SaltPlayas.bindSeed(seed);
        GlacialCirques.bindSeed(seed);
        GreatMarshes.bindSeed(seed);
        KarstTarns.bindSeed(seed);   // 喀斯特封闭溶潭
        PiedmontSprings.bindSeed(seed);
        MountainFastScape.bindSeed(seed);
        BiomeMicroLandforms.clearState();
    }

    /** 释放侵蚀及子层静态缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = new State(com.wegener.util.SeedEpoch.nextErosion());
        Ponds.clearState();
        Creeks.clearState();
        Oxbows.clearState();
        CoralAtolls.clearState();
        OceanLandforms.clearState();
        CoastalDynamics.clearState();
        SaltPlayas.clearState();
        GlacialCirques.clearState();
        GlacialPiedmontLakes.clearState();
        GreatMarshes.clearState();
        KarstTarns.clearState();
        PiedmontSprings.clearState();
        MountainFastScape.clearState();
        BiomeMicroLandforms.clearState();
    }

    static final double TOP_SOFT = ElevationCap.TOP_SOFT, TOP_MAX = ElevationCap.TOP_MAX;   // 广域 C2 代数收尖：常规高脊维持尖耸不平顶，极端叠加仍保实体 <= 445、雪(+1)/间歇泉(+2)严格 < 450

    /** 全局高程 C² 软上限收尖（{@code h <= 398} 恒等），供地形与水体层统一高程基准。 */
    public static double softTopCap(double h) {
        return ElevationCap.softTopCap(h);
    }

    /** 喀斯特溶潭 / 冰斗 / 盐盘刻凹前的连续高程面（已含海岸动力学与海洋地貌，供闭合圈闭校验，避免自递归）。 */
    static double postCoastHeight(double x, double z) {
        double result = preTarnHeight(x, z);
        result = liftShallowInlandSag(x, z, result);
        result = CoralAtolls.apply(x, z, result);
        result = CoastalDynamics.apply(x, z, result);
        return OceanLandforms.apply(x, z, result);
    }

    /** 喀斯特溶潭刻凹前的连续高程面（火山口叠加；牛轭湖已迁至起伏层前 baseFinal 段）。 */
    static double preTarnHeight(double x, double z) {
        return withCrater(x, z, finalNoCrater(x, z));
    }

    /** 陆内偶发浅凹（非裂谷盆地、与开阔海连续分离且平滑远离湿湖/河/溪/小湖处轻微低于 y=63 的构造残洼）平滑微抬至 y=63.3–64.1，避免干燥内陆因局地小凹被灌为海水。 */
    private static double liftShallowInlandSag(double x, double z, double h) {
        return liftShallowInlandSagInternal(x, z, h, true);
    }

    private static double liftShallowInlandSagCoarse(double x, double z, double h) {
        return liftShallowInlandSagInternal(x, z, h, false);
    }

    private static double liftShallowInlandSagInternal(double x, double z, double h, boolean includeFineHydro) {
        if (h <= 36.0 || h >= 64.5) return h;
        double[] rg = com.wegener.terrain.Relief.geology(x, z);
        double riftW = 1.0 - sstep(1.2, 2.0, rg[7]);
        if (riftW <= 1e-4) return h;
        double crustW = sstep(0.76, 0.86, rg[8]);
        double geoW = crustW * riftW;
        double pitGeoW = sstep(0.35, 0.55, rg[8]) * riftW;
        double osFade = MacroHydro.openSeaFade(x, z);
        double coarseOs = MacroHydro.coarseOpenSeaFade(x, z);
        double pitFade = (pitGeoW > 1e-4 && coarseOs > 1e-4) ? MacroHydro.enclosedCoastalPitFade(x, z) * coarseOs : 0.0;
        double landMask = 0.0;
        if (h > 51.0 && h < 64.2 && geoW > 1e-4) {
            double macroLandW = sstep(63.6, 65.5, com.wegener.terrain.macro.MacroTerrain.heightMacro(x, z));
            double inlandW = 1.0 - osFade;
            landMask = macroLandW + (1.0 - macroLandW) * inlandW;
        }
        if (landMask * geoW <= 1e-4 && pitFade * pitGeoW <= 1e-4) return h;
        double lakeW = MacroHydro.wetBoxLakeProtectFade(x, z, h, 3.0);
        if (lakeW <= 1e-4) return h;
        double pondW = 1.0;
        double crkW = 1.0;
        double oxW = 1.0;
        if (includeFineHydro) {
            double[] pn = Ponds.nearWithin(x, z, 1.65);
            pondW = pn == null ? 1.0 : sstep(1.30, 1.65, pn[0]);
            if (pondW <= 1e-4) return h;
            crkW = sstep(2.0, 12.0, Drainage.creekSignedEdgeDistance(x, z));
            if (crkW <= 1e-4) return h;
            oxW = Oxbows.coastalFade(x, z);
            if (oxW <= 1e-4) return h;
            oxW *= SaltPlayas.sagProtectFade(x, z) * PiedmontSprings.sagProtectFade(x, z);
            if (oxW <= 1e-4) return h;
        } else {
            oxW = SaltPlayas.sagProtectFadeCoarse(x, z);
            if (oxW <= 1e-4) return h;
        }
        double rivW = sstep(2.0, 18.0, MacroHydro.riverEdgeDistance(x, z));
        double deltaProtect = sstep(1.15, 1.35, deltaU(x, z));
        double marshProtect = GreatMarshes.reliefFade(x, z);
        double chanW = lakeW * pondW * rivW * crkW * oxW * deltaProtect * marshProtect;
        if (chanW <= 1e-4) return h;

        double sagLift = 0.0;
        if (h > 51.0 && h < 64.2 && geoW * landMask > 1e-4) {
            double depthW = sstep(51.0, 57.5, h);
            double basinLiftMask = MacroHydro.inlandBasinProtectFade(x, z);
            double sagW = geoW * landMask * chanW * depthW * basinLiftMask;
            if (sagW > 1e-4) {
                double sagTarget = smoothFloor(h, 63.35, 0.85);
                sagLift = (sagTarget - h) * sagW;
            }
        }
        double pitLift = 0.0;
        if (pitFade > 1e-4 && pitGeoW > 1e-4) {
            double pitDepthW = sstep(36.0, 46.0, h);
            double pitW = pitGeoW * pitFade * chanW * pitDepthW * MacroHydro.inlandBasinProtectFade(x, z);
            if (pitW > 1e-4) {
                double pitTarget = smoothFloor(h, 63.55, 0.95);
                pitLift = (pitTarget - h) * pitW;
            }
        }
        double lift = Math.max(sagLift, pitLift);
        return lift > 0.0 ? h + lift : h;
    }

    /** C1 单调光滑下限抬升（h <= floor - delta 取 floor，h >= floor + delta 保持 h，中间二次衔接严格非递减）。 */
    private static double smoothFloor(double h, double floor, double delta) {
        if (h >= floor + delta) return h;
        if (h <= floor - delta) return floor;
        double t = h - (floor - delta);
        return floor + (t * t) / (4.0 * delta);
    }

    /** 最终地形高程（密度函数用）：河槽面 + 碎屑坡（两轮迭代递归垫高，列级缓存）− A3 解剖层（0074）。 */
    public static double finalHeight(double x, double z) {
        State st = STATE;
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        WorkMemo wm = workMemo(st);
        int slot = memoSlot1024(qx, qz);
        if (wm.fhOk[slot] && wm.fhQx[slot] == qx && wm.fhQz[slot] == qz) return wm.fhV[slot];
        long k = com.wegener.util.HashKeys.of(qx, qz);   // 0.25 格网统一取样点：跨线程/跨调用同桶位完全序无关
        long lbx = qx >> 2, lbz = qz >> 2;
        boolean intCol = (qx & 3L) == 0L && (qz & 3L) == 0L && lbx == (int) lbx && lbz == (int) lbz;
        double result;
        double cInt = intCol ? st.colsInt.get((int) lbx, (int) lbz) : Double.NaN;
        if (!Double.isNaN(cInt)) {
            result = cInt;
        } else {
            double[] fracCached = intCol ? null : st.colsFrac.get(k);
            if (fracCached != null) {
                result = fracCached[0];
            } else {
                double sx = intCol ? (double) (int) lbx : qx * 0.25;
                double sz = intCol ? (double) (int) lbz : qz * 0.25;
            result = postCoastHeight(sx, sz);
            result = KarstTarns.carve(sx, sz, result);
            // 0087 最终地形软上限 450（用户指示）：广域 C2 代数收尖代替窄 tanh，防止极高峰顶变成平顶台地
            result = softTopCap(result);
                if (intCol) {
                    st.colsInt.put((int) lbx, (int) lbz, result);
                } else {
                    if (st.colsFrac.size() > FRAC_CACHE_MAX) st.colsFrac.clear();
                    st.colsFrac.put(k, new double[]{result});
                }
            }
        }
        wm.fhQx[slot] = qx; wm.fhQz[slot] = qz; wm.fhV[slot] = result; wm.fhOk[slot] = true;
        return result;
    }

    /**
     * 0081a 中小尺度起伏层（见 {@link com.wegener.terrain.Relief}）作为最后一层覆盖：河、湖、小溪、小湖全按无起伏面算（行为不变），
     * 起伏在水体附近渐隐——河谷半宽 1 倍内 0、2 倍外全幅；小溪槽 +2 格内 0、+12 格外全幅；小湖 rho&lt;1 为 0，正起伏 rho 1–1.6 渐起。
     * 原试叠在刻河谷之前：小溪沿地形追踪，起伏的小洼地把溪截断（离线实测窗内主溪消失）。
     * 0081b 防水外溢：湖/小湖附近，负起伏按"高出湖面多少"连续缩小（高出 0.5 格内为 0、12 格外全幅；小湖 rho 1.5–2 外恢复全幅），
     * 地面不会低于湖面、处处连续。原"附近只抬不挖"按距离硬切换，小湖外一圈成环（离线图像火山口）、大湖按 512 格粗格成直线接缝；
     * 试过硬下限（不低于湖面 +0.5）：查询方框内被截平成方形台地。
     */
    static double withRelief(double x, double z, double h) {
        long seed = com.wegener.climate.MacroClimate.seed();
        double dk = (h > 62.0 && h < 98.0) ? com.wegener.terrain.Relief.coastalDrownedKarstDelta(x, z, h) : 0.0;
        double sf = h < 60.5 ? com.wegener.terrain.Relief.seafloorRelief(x, z, h) : 0.0;
        double fc = WaterMask.inlandReliefFade(x, z, h);
        if (fc <= 0 && dk >= 0 && sf == 0.0) {
            double hBase = h + shorelineIrregularity(seed, x, z, h, Double.NaN, Double.NaN, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, Double.NaN, Double.NaN, false);
            return hBase + salinePaleoTerrace(x, z, hBase, Double.NaN);
        }
        double osFade = -1.0;
        double seaMask = 1.0;
        boolean maskReady = false;
        if (sf != 0.0) {
            double maskBlend = sstep(40.0, 48.0, h);
            if (maskBlend > 0.0) {
                osFade = MacroHydro.openSeaFade(x, z);
                double lf = MacroHydro.lakeShoreFade(x, z, h, 12.0);
                seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
                maskReady = true;
                sf *= (1.0 - maskBlend) + maskBlend * seaMask;
            }
        }
        if (fc <= 0 && dk >= 0) {
            double hBase = h + sf + shorelineIrregularity(seed, x, z, h, Double.NaN, Double.NaN, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, Double.NaN, Double.NaN, false);
            return hBase + salinePaleoTerrace(x, z, hBase, Double.NaN);
        }
        double riverFade = MacroHydro.riverReliefFade(x, z);
        if (riverFade <= 0) return h + sf;
        double creekDist = Creeks.edgeDistance(x, z, 68.0, false);
        if (creekDist <= 6.0) return h + sf;
        if (dk < 0.0) {
            if (!maskReady) {
                osFade = MacroHydro.openSeaFade(x, z);
                double lf = MacroHydro.lakeShoreFade(x, z, h, 12.0);
                seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
            }
            if (seaMask <= 1e-4) {
                dk = 0.0;
            } else {
                double creekFade = sstep(6.0, 18.0, creekDist);
                double lp = MacroHydro.lakeProtectFade(x, z, h, 14.0);
                dk *= riverFade * creekFade * WaterMask.calderaFloor(x, z, 0.3)
                    * WaterMask.youngVolcanoConeFade(x, z) * lp * seaMask
                    * GreatMarshes.reliefFade(x, z) * alluvialFanReliefFade(STATE, x, z);
            }
        }
        if (fc <= 0) {
            double hBase = h + dk + sf + shorelineIrregularity(seed, x, z, h, riverFade, creekDist, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, riverFade, creekDist, false);
            return hBase + salinePaleoTerrace(x, z, hBase, riverFade);
        }
        WorkMemo wm = workMemo(STATE);
        double[] rp = wm.rp4;
        com.wegener.terrain.Relief.partsInto4(x, z, h, rp);
        double[] fsReg = wm.fsReg;
        double fsDetail = MountainFastScape.samplePlayerDetail(x, z, h, riverFade, creekDist, fsReg);
        double rp0 = rp[0], rp1 = rp[1], rp3 = rp[3];
        if (rp0 == 0 && rp1 == 0 && rp3 == 0 && fsDetail == 0.0) {
            double hBase = h + dk + sf + shorelineIrregularity(seed, x, z, h, riverFade, creekDist, false)
                + inlandFlatBasinMicroRelief(seed, x, z, h, riverFade, creekDist, false);
            return hBase + salinePaleoTerrace(x, z, hBase, riverFade);
        }
        double fsDamp = 1.0 - 0.65 * fsReg[0];
        rp0 *= fsDamp;
        rp3 *= fsDamp;
        double r = 0.6 * rp0 + rp1 + rp3 + fsDetail;
        if (r < 0.0) {
            if (h < 76.0) {
                double du = deltaU(x, z);
                if (du < 1.35) r *= sstep(1.05, 1.35, du);
            }
            r *= alluvialFanReliefFade(STATE, x, z);
        }
        // 高山峰顶正起伏按顶部净空以 C2 代数锥渐隐收敛（仅极高 405+ 起柔收，保留常规雪山角峰锐度）
        if (r > 0 && h > 405) {
            double wTop = sstep(405, 435, h);
            double cap = Math.max(12.0, 454.0 - h);
            double rCap = cap * r / Math.sqrt(cap * cap + r * r);
            r = r * (1.0 - wTop) + wTop * rCap;
        }
        if (r > 0 && h < 102.0) {
            double inlandW = WaterMask.inlandLowlandFade(x, z, h);
            double wCoast = 1.0 - sstep(74.0, 102.0, h);
            double clearanceW = sstep(63.25, 69.00, h);
            double capCoast = 1.5 + (1.1 + 17.4 * clearanceW) * inlandW + 0.45 * Math.max(0.0, h - 64.0);
            double rCoast = capCoast * r / Math.sqrt(capCoast * capCoast + r * r);
            r = r + (rCoast - r) * wCoast;
        }
        // 原高出海面的地面不被压到 64 以下：海平面下的空气由底盘灌海水，内陆会出一块块"海水洼地"（实测负起伏 −20 把 76 压到 56）
        if (h >= 62.95) r = Math.max(r, Math.min(64.0, h) - h);
        double res = h + WaterMask.relief(x, z, h, r, riverFade, creekDist) + dk + sf;   // 0115 近水渐隐/保护集中到 WaterMask（规则与沿革见该类）
        double shoreJit = shorelineIrregularity(seed, x, z, h, riverFade, creekDist, false);
        double basinMicro = inlandFlatBasinMicroRelief(seed, x, z, h, riverFade, creekDist, false);
        double out = res + shoreJit + basinMicro;
        return out + salinePaleoTerrace(x, z, out, riverFade);
    }

    /** 退缩内流咸水湖古湖岸波切阶地（仅在退缩环带内以单调保序小幅正弦台阶显现，零悬崖）。 */
    private static double salinePaleoTerrace(double x, double z, double h, double riverFade) {
        double[] ctx = MacroHydro.lakeShoreContext(x, z, h);
        if (ctx == null || ctx[3] <= 0.5) return 0.0;
        double above = h - ctx[0];
        double span = Math.min(9.5, ctx[1] - ctx[0]);
        if (above <= 0.6 || above >= span) return 0.0;
        double rf = Double.isNaN(riverFade) ? MacroHydro.riverReliefFade(x, z) : riverFade;
        if (rf <= 1e-4) return 0.0;
        double env = sstep(0.6, 1.6, above) * (1.0 - sstep(span - 1.5, span, above)) * rf;
        return 0.32 * Math.sin(2.0 * Math.PI * above / 2.8) * env;
    }

    /** 深内陆平缓低盆地（y=62..63）温和纯正向微起伏：打破大面积平贴草地，绝不把地面压低至水面以下。 */
    private static double inlandFlatBasinMicroRelief(long seed, double x, double z, double h,
                                                     double riverFade, double creekDist, boolean coarse) {
        double f = WaterMask.inlandFlatBasinFade(x, z, h);
        if (f <= 1e-4) return 0.0;
        if (Double.isNaN(riverFade)) riverFade = MacroHydro.riverReliefFade(x, z);
        if (riverFade <= 1e-4) return 0.0;
        double crkW = 1.0;
        if (!coarse) {
            if (Double.isNaN(creekDist)) creekDist = Creeks.edgeDistance(x, z, 68.0, false);
            crkW = sstep(6.0, 20.0, creekDist);
            if (crkW <= 1e-4) return 0.0;
        }
        double pondW = coarse ? 1.0 : Ponds.reliefFactor(x, z, h, true);
        if (pondW <= 1e-4) return 0.0;
        double lakeW = Math.min(MacroHydro.lakeProtectFade(x, z, h, 16.0), MacroHydro.lakeShoreFade(x, z, h, 15.5));
        if (lakeW <= 1e-4) return 0.0;
        double mask = f * riverFade * crkW * pondW * lakeW
            * GreatMarshes.reliefFade(x, z)
            * WaterMask.calderaFloor(x, z, 0.3) * WaterMask.youngVolcanoConeFade(x, z);
        if (mask <= 1e-4) return 0.0;
        double n1 = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xB06F1L, x, z, 96.0, 3, 0.52);
        double n2 = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xB06F2L, x, z, 36.0, 2, 0.5);
        return 1.85 * sstep(0.32, 0.85, 0.68 * n1 + 0.32 * n2) * mask;
    }

    /** 破除湖泊与内陆海在缓坡地形下“过于圆润”的椭圆岸线：叠加多尺度弯曲海湾/半岛微起伏，保持非水体平滑并严防外溢。 */
    private static double shorelineIrregularity(long seed, double x, double z, double h,
                                                double riverFade, double creekDist, boolean coarse) {
        if (h < 56.5 || (Double.isFinite(riverFade) && riverFade <= 1e-4)) return 0.0;
        double lkEnv = MacroHydro.lakeShoreIrregMask(x, z, h);
        boolean highLake = lkEnv > 1e-4;
        boolean inlandSeaBand = !highLake && h >= 57.5 && h <= 65.5
            && MacroHydro.hasCoarseSeaNear(x, z) && MacroHydro.inlandSea(x, z);
        if (!highLake && !inlandSeaBand) return 0.0;

        double env = highLake
            ? lkEnv
            : sstep(57.5, 61.5, h) * (1.0 - sstep(63.4, 65.5, h));
        if (env <= 1e-4) return 0.0;

        if (Double.isNaN(riverFade)) {
            riverFade = MacroHydro.riverReliefFade(x, z);
            if (riverFade <= 1e-4) return 0.0;
        }
        double crkW = 1.0;
        if (!coarse) {
            if (Double.isNaN(creekDist)) creekDist = Creeks.edgeDistance(x, z, 68.0, false);
            crkW = sstep(6.0, 20.0, creekDist);
            if (crkW <= 1e-4) return 0.0;
        }
        double pondW = coarse ? 1.0 : Ponds.reliefFactor(x, z, h, true);
        double mask = env * riverFade * crkW * pondW
            * GreatMarshes.reliefFade(x, z)
            * WaterMask.calderaFloor(x, z, 0.3) * WaterMask.youngVolcanoConeFade(x, z);
        if (mask <= 1e-4) return 0.0;

        double wx = x + 45.0 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x540E1L, x, z, 140.0, 2, 0.5);
        double wz = z + 45.0 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x540E2L, x, z, 140.0, 2, 0.5);
        double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x540E3L, wx, wz, 210.0, 3, 0.52);
        double cape;
        if (highLake) {
            // 高位湖严格仅抬升半岛/岛屿/浅滩（>=0），绝不压低湖盆边缘造成水体溢出
            cape = 3.6 * Math.max(0.0, n);
        } else {
            // Y=63 内陆海在浅水区允许略深湾槽与半岛突刺，陆上沿 63.6..64.2 平滑收零防岸边突变或压进海平面以下
            double raw = 3.4 * n - 0.15;
            double negFade = 1.0 - sstep(63.6, 64.2, h);
            cape = raw >= 0.0 ? raw : raw * negFade;
        }
        return cape * mask;
    }

    // ===== 0082 火山口 =====

    /** 起伏层前统一刻槽阶段：小溪 -> 小湖 -> 山麓湖 -> 牛轭湖 -> 干盐盘 -> 冰斗 -> 山前泉，后接 withRelief。 */
    static double finalNoCrater(double x, double z) {
        double result = Drainage.carve(x, z, baseFinal(x, z));
        result = Ponds.carve(x, z, result);
        result = GlacialPiedmontLakes.carve(x, z, result);
        result = Oxbows.carve(x, z, result);
        result = SaltPlayas.carve(x, z, result);
        result = GlacialCirques.carve(x, z, result);
        result = PiedmontSprings.carve(x, z, result);
        return withRelief(x, z, result);
    }

    private static CraterState craterStateObj() {
        State st = STATE;
        long ce = com.wegener.climate.MacroClimate.epoch();
        CraterState s = st.craterState;
        if (s == null || s.climateEpoch != ce || s.erosionEpoch != st.epoch) {
            synchronized (st) {
                s = st.craterState;
                if (s == null || s.climateEpoch != ce || s.erosionEpoch != st.epoch) {
                    s = new CraterState(ce, st.epoch);
                    st.craterState = s;
                }
            }
        }
        return s;
    }

    private static java.util.concurrent.ConcurrentHashMap<Long, Double> craterCache() {
        return craterStateObj().map;
    }

    private static java.util.concurrent.ConcurrentHashMap<Long, Double> craterCacheCoarse() {
        return craterStateObj().coarseMap;
    }

    /**
     * 火山口信息 {液面, 岩浆(1)/水(0), 到中心距离 / 火山口半径}：在火山口 1.35 倍半径内才有，否则 null。
     * 液面 = 火山口外缘（1.15 倍口半径）一圈 24 点最终面（不含火山口约束）最低处 − 2（按火山的规范中心算，每座缓存——确定性、口内一个平液面）。
     * 液面 &lt;66（贴近/低于海面，老火山沉成海山）或老火山口被相邻年轻火山盖住（中心处本锥占比 &lt;0.45；活火山不判）→ 不算火山口。
     */
    public static double[] crater(double x, double z) {
        return craterInternal(x, z, false);
    }

    private static double[] craterCoarse(double x, double z) {
        return craterInternal(x, z, true);
    }

    private static double[] craterInternal(double x, double z, boolean coarse) {
        double[] best = null;
        double bestQ = Double.MAX_VALUE;
        for (double[] vo : com.wegener.terrain.macro.MacroTerrain.volcanoCandidates(x, z)) {
            if (vo.length > 7 && vo[7] == 2) {
                if (vo[4] > 0.5) continue;
                long vk = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
                double re = com.wegener.terrain.macro.MacroTerrain.calderaRe(vo[0], vo[1], vo[2], vk, x, z);
                if (re >= 1.35 || re >= bestQ) continue;
                double[] cal = calderaLakeInternal(vo, re, coarse);
                if (cal != null) {
                    best = cal;
                    bestQ = re;
                }
                continue;
            }
            int j = (int) vo[4];
            long vk = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
            double rc0 = com.wegener.terrain.macro.MacroTerrain.craterRadius(vk, j) * vo[2];
            if (rc0 <= 0) continue;
            double d = Math.sqrt((x - vo[0]) * (x - vo[0]) + (z - vo[1]) * (z - vo[1]));
            if (d >= 1.85 * rc0) continue;
            double rc = rc0 * com.wegener.terrain.macro.MacroTerrain.craterShape(vk, j, Math.atan2(z - vo[1], x - vo[0]));   // 不规则轮廓（同地形）
            double q = d / rc;
            if (q >= 1.35 || q >= bestQ) continue;
            var cache = coarse ? craterCacheCoarse() : craterCache();
            long key = (vk * 31 + j + (long) vo[7] * 7) << 1;
            Double lv = cache.get(key);
            if (lv == null) {
                lv = Double.NaN;
                if (j == 0 || com.wegener.terrain.macro.MacroTerrain.volcanoShare(vo) >= 0.45) {
                    boolean breached = j >= 1 && com.wegener.hydro.MacroHydro.isRiverWetColumn(vo[0], vo[1]);
                    double mn = Double.MAX_VALUE;
                    double maxRimDrop = 0.0;
                    if (!breached) {
                        State stCur = STATE;
                        for (int k = 0; k < 36; k++) {
                            double a = k * Math.PI / 18, rr = 1.15 * rc0 * com.wegener.terrain.macro.MacroTerrain.craterShape(vk, j, a);
                            double rx = vo[0] + rr * Math.cos(a), rz = vo[1] + rr * Math.sin(a);
                            double fhR = coarse
                                ? CoastalDynamics.applyCoarse(rx, rz, coarsePreCrater(stCur, rx, rz))
                                : CoastalDynamics.apply(rx, rz, finalNoCrater(rx, rz));
                            mn = Math.min(mn, fhR);
                            if (j >= 1) {
                                if (com.wegener.hydro.MacroHydro.isRiverWetColumn(rx, rz)) {
                                    breached = true;
                                    break;
                                }
                                double drop = com.wegener.terrain.macro.MacroTerrain.height(rx, rz) - fhR;
                                if (drop > maxRimDrop) maxRimDrop = drop;
                            }
                        }
                    }
                    if (!breached && j >= 1) {
                        double fhC = coarse
                            ? CoastalDynamics.applyCoarse(vo[0], vo[1], coarsePreCrater(STATE, vo[0], vo[1]))
                            : CoastalDynamics.apply(vo[0], vo[1], finalNoCrater(vo[0], vo[1]));
                        double centerDrop = com.wegener.terrain.macro.MacroTerrain.height(vo[0], vo[1]) - fhC;
                        if (maxRimDrop > 18.0 || centerDrop > 18.0) breached = true;
                    }
                    if (!breached) {
                        double l = Math.floor(mn - 2) + 0.5;   // 半格：水顶/岩浆顶整格落在液面下
                        if (l >= 66) lv = l;
                    }
                }
                if (cache.size() > 48_000) cache.clear();
                cache.put(key, lv);
            }
            if (!lv.isNaN()) {
                best = new double[] {lv, j == 0 ? 1 : 0, q};
                bestQ = q;
            }
        }
        return best;
    }

    /**
     * 0090 黄石型破火山口湖：{液面, 0（水）, 归一距离 re, 2（破火山口）}。只淹盆底低处（黄石湖只占破火山口一部分），
     * 不按火山口"口沿最低 − 2"把整个破火山口灌满；0098 液面按盆底高度第 18 百分位定（见下）。
     */
    static double[] calderaLake(double[] vo, double re) {
        return calderaLakeInternal(vo, re, false);
    }

    private static double[] calderaLakeInternal(double[] vo, double re, boolean coarse) {
        if (re >= 1.35) return null;
        var cache = coarse ? craterCacheCoarse() : craterCache();
        long vk = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
        long key = (vk * 31 + 15L) << 1 | 1L;
        Double lv = cache.get(key);
        if (lv == null) {
            // 0098 湖面按盆底高度分布定：极坐标 24 向 × 0.1–0.8 倍口径 8 圈 + 中心，取第 18 百分位 + 1（覆盖盆底 ~20%）。
            // 原"最低点 + 4.5"按盆底起伏不同覆盖 2%–79%（15 个破火山口实测）：有的只剩一个小水坑。上限：外溢口（各方向口沿脊的最低者）− 2，不外溢
            double rc = com.wegener.terrain.macro.MacroTerrain.CAL_RC * vo[2];
            double[] hs = new double[48 * 8 + 1];
            int n = 0;
            State stCur = STATE;
            hs[n++] = coarse ? coarsePreCrater(stCur, vo[0], vo[1]) : finalNoCrater(vo[0], vo[1]);
            double rim = Double.MAX_VALUE;
            for (int k = 0; k < 48; k++) {   // 0110 48 向（火山口湖型灌到外溢口附近，窄缺口不能漏采）
                double a = k * Math.PI / 24;
                double shp = 1 + 0.6 * (com.wegener.terrain.macro.MacroTerrain.craterShape(vk, 0, a) - 1);
                for (int f = 1; f <= 8; f++) {
                    double r = 0.1 * f * rc * shp;
                    double px = vo[0] + r * Math.cos(a), pz = vo[1] + r * Math.sin(a);
                    hs[n++] = coarse ? coarsePreCrater(stCur, px, pz) : finalNoCrater(px, pz);
                }
                double crest = -Double.MAX_VALUE;   // 本方向的口沿脊：0.9–1.25 倍口径内最高处
                for (double f = 0.9; f <= 1.251; f += 0.05) {
                    double rx = vo[0] + f * rc * shp * Math.cos(a), rz = vo[1] + f * rc * shp * Math.sin(a);
                    double rv = coarse ? coarsePreCrater(stCur, rx, rz) : finalNoCrater(rx, rz);
                    crest = Math.max(crest, rv);
                }
                rim = Math.min(rim, crest);
            }
            java.util.Arrays.sort(hs, 0, n);
            // 0110 按类型：火山口湖型灌到外溢口 − 2；草原穹隆型无湖；中央锥型第 10 百分位小湖；黄石型第 18 百分位
            int type = com.wegener.terrain.macro.MacroTerrain.calderaType(vo);
            double l = type == com.wegener.terrain.macro.MacroTerrain.CAL_CRATER_LAKE ? Math.floor(rim - 3) + 0.5
                : type == com.wegener.terrain.macro.MacroTerrain.CAL_MEADOW ? Double.NaN
                : Math.floor(Math.min(hs[(int) ((type == com.wegener.terrain.macro.MacroTerrain.CAL_CONES ? 0.10 : 0.18) * n)] + 1, rim - 2)) + 0.5;
            lv = !Double.isNaN(l) && l >= 66 ? l : Double.NaN;
            if (cache.size() > 48_000) cache.clear();
            cache.put(key, lv);
        }
        if (lv.isNaN()) return null;
        return new double[] {lv, 0, re, 2};
    }

    /**
     * 火山口约束：只保证口沿（rc–1.35 rc）不低于液面 +1.5，且在 [0.92, 1.00] / [1.12, 1.35] 平滑渐变回自然地形，消除口沿台阶并严防穿漏。
     */
    static double withCrater(double x, double z, double h) {
        return withCraterInternal(x, z, h, false);
    }

    private static double withCraterCoarse(double x, double z, double h) {
        return withCraterInternal(x, z, h, true);
    }

    private static double withCraterInternal(double x, double z, double h, boolean coarse) {
        double[] c = coarse ? craterCoarse(x, z) : crater(x, z);
        if (c == null) return h;
        double lv = c[0], q = c[2];
        if (c.length > 3) return h;   // 0090 破火山口：湖只淹盆底低处，不改地形（口沿远高于湖面）
        if (q < 0.8) return Math.min(h, (lv - 2) + (h - (lv - 2)) * sstep(0.4, 0.8, q));
        if (q < 0.92) return h;
        double collarW = sstep(0.92, 1.00, q) * (1.0 - sstep(1.12, 1.35, q));
        return h + Math.max(0.0, (lv + 1.5) - h) * collarW;
    }

    /** 火山口液体顶 y（含）与类型：{顶, 岩浆(1)/水(0)}；不在口内或地面不低于液面 → null。 */
    public static int[] craterFluid(double x, double z) {
        return craterFluidForBed(x, z, Double.NaN);
    }

    /** 以已知最终地面 {@code finalBed} 判定火山口液体顶（避免 LOD 热路径重复求 {@link #finalHeight}）。 */
    public static int[] craterFluidForBed(double x, double z, double finalBed) {
        return craterFluidForBedInternal(x, z, finalBed, false);
    }

    /** 粗尺度 LOD 专用火山口液体顶判定：不触发精尺度 {@code finalNoCrater} 细水文缓存。 */
    public static int[] craterFluidForBedCoarse(double x, double z, double finalBed) {
        return craterFluidForBedInternal(x, z, finalBed, true);
    }

    private static int[] craterFluidForBedInternal(double x, double z, double finalBed, boolean coarse) {
        double[] c = coarse ? craterCoarse(x, z) : crater(x, z);
        if (c == null || c[2] >= 1) return null;
        if (c[0] < 66) return null;   // 液面贴近/低于海面：口内交给海水（底盘默认流体先灌），不在海水上铺岩浆
        double lv = softTopCap(c[0]);
        int t = (int) Math.ceil(lv) - 1;
        double hBed = Double.isNaN(finalBed) ? (coarse ? coarseLodHeight(x, z) : finalHeight(x, z)) : finalBed;
        if (t < (int) Math.ceil(hBed)) return null;
        return new int[] {t, (int) c[1]};
    }

    /**
     * 粗尺度 LOD（detailLevel >= 2 / 步长 >= 4 或 HorizonFill 预览瓦片）专用高程：
     * 跳过小溪、小湖、牛轭湖、喀斯特溶潭与逐格缓存写入，保留宏地形、水文主干/峡湾/湖盆、海岸、干盐湖、珊瑚环礁与火山口，
     * 消除远景大跨度采样导致的跨区块缓存抖动。
     */
    public static double coarseLodHeight(double x, double z) {
        State st = STATE;
        double result = coarsePreCrater(st, x, z);
        result = withCraterCoarse(x, z, result);
        result = liftShallowInlandSagCoarse(x, z, result);
        result = CoralAtolls.apply(x, z, result);
        result = CoastalDynamics.applyCoarse(x, z, result);
        result = OceanLandforms.applyCoarse(x, z, result);
        result = SaltPlayas.carveCoarse(x, z, result);
        return softTopCap(result);
    }

    /** 刻溪/微水系之前的基础侵蚀终面（供主河干流定位跳过完整 {@code Creeks} 构建以保持纯水文判定一致）。 */
    public static double baseFinalHeight(double x, double z) {
        return baseFinal(x, z);
    }

    private static double coarsePreCrater(State st, double x, double z) {
        double result = GreatMarshes.carve(x, z, preTalus(st, x, z));
        if (result < 60.5) {
            double sf = com.wegener.terrain.Relief.seafloorRelief(x, z, result);
            if (sf != 0.0) {
                double maskBlend = sstep(40.0, 48.0, result);
                if (maskBlend > 0.0) {
                    double osFade = MacroHydro.openSeaFade(x, z);
                    double lf = MacroHydro.lakeShoreFade(x, z, result, 12.0);
                    double seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
                    sf *= (1.0 - maskBlend) + maskBlend * seaMask;
                }
            }
            result += sf;
        }
        double hPreRelief = result;
        double fc = WaterMask.inlandReliefFade(x, z, result);
        if (fc > 0.0) {
            double riverFade = MacroHydro.riverReliefFade(x, z);
            if (riverFade > 0.0) {
                double[] rp = workMemo(st).rp4;
                com.wegener.terrain.Relief.partsInto4Coarse(x, z, result, rp);
                double fsDamp = result >= 63.5 ? (1.0 - 0.65 * MountainFastScape.regimeWeight(x, z)) : 1.0;
                rp[0] *= fsDamp;
                rp[3] *= fsDamp;
                double r = 0.6 * rp[0] + rp[1] + rp[3];
                if (r < 0.0) {
                    if (result < 76.0) {
                        double du = deltaU(x, z);
                        if (du < 1.35) r *= sstep(1.05, 1.35, du);
                    }
                    r *= alluvialFanReliefFade(st, x, z);
                }
                if (r != 0.0) {
                    if (r > 0 && result > 405) {
                        double wTop = sstep(405, 435, result);
                        double cap = Math.max(12.0, 454.0 - result);
                        double rCap = cap * r / Math.sqrt(cap * cap + r * r);
                        r = r * (1.0 - wTop) + wTop * rCap;
                    }
                    if (r > 0 && result < 102.0) {
                        double inlandW = WaterMask.inlandLowlandFade(x, z, result);
                        double wCoast = 1.0 - sstep(74.0, 102.0, result);
                        double clearanceW = sstep(63.25, 65.00, result);
                        double capCoast = 1.5 + (1.1 + 17.4 * clearanceW) * inlandW + 1.15 * Math.max(0.0, result - 64.0);
                        double rCoast = capCoast * r / Math.sqrt(capCoast * capCoast + r * r);
                        r = r + (rCoast - r) * wCoast;
                    }
                    if (result >= 62.95) r = Math.max(r, Math.min(64.0, result) - result);
                    r *= riverFade * WaterMask.calderaFloor(x, z, 0.3) * WaterMask.youngVolcanoReliefFade(x, z);
                    if (r != 0.0) r = GreatMarshes.applyReliefMask(x, z, result, r);
                    if (r < 0) {
                        r *= MacroHydro.lakeProtectFade(x, z, result, 12.0) * MacroHydro.lakeShoreFade(x, z, result, 12.0);
                    } else if (r > 0) {
                        double lp = MacroHydro.lakeProtectFade(x, z, result, 16.0);
                        lp = Math.min(lp, MacroHydro.lakeShoreFade(x, z, result, 15.5));
                        r *= lp;
                    }
                    result += r;
                }
            }
        }
        if (hPreRelief > 62.0 && hPreRelief < 98.0) {
            double dk = com.wegener.terrain.Relief.coastalDrownedKarstDelta(x, z, hPreRelief);
            if (dk < 0.0) {
                double osFade = MacroHydro.openSeaFade(x, z);
                double lf = MacroHydro.lakeShoreFade(x, z, hPreRelief, 12.0);
                double seaMask = osFade * lf * sstep(1.05, 1.45, deltaU(x, z));
                if (seaMask > 1e-4) {
                    double riverFade = MacroHydro.riverReliefFade(x, z);
                    if (riverFade > 0.0) {
                        double lp = MacroHydro.lakeProtectFade(x, z, hPreRelief, 14.0);
                        result += dk * riverFade * WaterMask.calderaFloor(x, z, 0.3)
                            * WaterMask.youngVolcanoConeFade(x, z) * lp * seaMask
                            * GreatMarshes.reliefFade(x, z) * alluvialFanReliefFade(STATE, x, z);
                    }
                }
            }
        }
        long seed = com.wegener.climate.MacroClimate.seed();
        double riverFadeCoarse = MacroHydro.riverReliefFade(x, z);
        result += shorelineIrregularity(seed, x, z, hPreRelief, riverFadeCoarse, 999.0, true)
            + inlandFlatBasinMicroRelief(seed, x, z, hPreRelief, riverFadeCoarse, 999.0, true);
        return result + salinePaleoTerrace(x, z, result, riverFadeCoarse);
    }

    static final double DRAIN_L = 130, DRAIN_MAX = 240;   // 0083 谷—岭 e 折距离 / 距离封顶（格；100→130 放缓溪畔上坡度，保持窗口 240 不增加搜索开销）

    /** 0081c 小气候用：到最近小溪槽边的距离（无 +∞）。 */
    public static double creekDistance(double x, double z) {
        double[] c = Creeks.at(x, z);
        return c[0] == Double.MAX_VALUE ? Double.POSITIVE_INFINITY : Math.max(0, c[0] - c[1]);
    }

    /** 0081c 小气候用：最近小湖的归一化距离 rho（无 +∞）。 */
    public static double pondRho(double x, double z) {
        double[] pn = Ponds.near(x, z);
        return pn == null ? Double.POSITIVE_INFINITY : pn[0];
    }

    /** 0081c 小气候用：最近小湖的归一化距离 rho（仅搜索 ρ &lt; maxRho；无 → +∞）。 */
    public static double pondRhoWithin(double x, double z, double maxRho) {
        double[] pn = Ponds.nearWithin(x, z, maxRho);
        return pn == null ? Double.POSITIVE_INFINITY : pn[0];
    }

    /** 半径 {@code r} 内是否存在成型小湖。 */
    public static boolean hasPondWithin(double x, double z, double r) {
        return Ponds.anyWithin(x, z, r);
    }

    /** 0081b 岛山选址用：(x,z) 半径 r 内（中心 + 两圈 8 点）有无河谷（归一距离 &lt;2）、溪（槽外 12 格内）、小湖（rho &lt;1.8）、湖。 */
    static boolean wetWithin(double x, double z, double r) {
        for (int ring = 0; ring <= 2; ring++) {
            int n = ring == 0 ? 1 : 8;
            for (int k = 0; k < n; k++) {
                double a = k * Math.PI / 4, rr = r * ring / 2.0;
                double px = x + rr * Math.cos(a), pz = z + rr * Math.sin(a);
                if (MacroHydro.valleyNorm(px, pz) < 2) return true;
                double[] c = Creeks.at(px, pz);
                if (c[0] != Double.MAX_VALUE && c[0] < c[1] + 12) return true;
                if (!Double.isNaN(MacroHydro.lakeWaterLevel(px, pz))) return true;
            }
        }
        return Ponds.anyWithin(x, z, r);   // 小湖比抽样点间距还小：按湖心 + 湖半径直接查
    }

    static {
        com.wegener.terrain.Relief.setWaterProbe(MacroErosion::wetWithin);
    }

    /** 刻溪前的最终面：河槽面 + 沉积 + 碎屑坡 − A3 解剖层。小溪沿它追踪。 */
    static double baseFinal(double x, double z) {
        State st = STATE;
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        WorkMemo wm = workMemo(st);
        int slot = memoSlot1024(qx, qz);
        if (wm.bfOk[slot] && wm.bfQx[slot] == qx && wm.bfQz[slot] == qz) return wm.bfV[slot];
        long lbx = qx >> 2, lbz = qz >> 2;
        double result;
        if ((qx & 3L) == 0L && (qz & 3L) == 0L && lbx == (int) lbx && lbz == (int) lbz) {
            int bx = (int) lbx, bz = (int) lbz;
            double cached = st.bcolsInt.get(bx, bz);
            if (!Double.isNaN(cached)) {
                result = cached;
            } else {
                result = compute(st, bx, bz);
                st.bcolsInt.put(bx, bz, result);
            }
        } else {
            long k = com.wegener.util.HashKeys.of(qx, qz);
            double[] cached = st.bcolsFrac.get(k);
            if (cached != null) {
                result = cached[0];
            } else {
                result = compute(st, qx * 0.25, qz * 0.25);
                if (st.bcolsFrac.size() > FRAC_CACHE_MAX) st.bcolsFrac.clear();
                st.bcolsFrac.put(k, new double[]{result});
            }
        }
        wm.bfQx[slot] = qx; wm.bfQz[slot] = qz; wm.bfV[slot] = result; wm.bfOk[slot] = true;
        return result;
    }

    /** 0080j 小溪水面（溪槽半宽内），无溪 NaN。河/湖水由 {@code MacroHydro.waterLevel} 给。 */
    public static double creekWater(double x, double z) {
        return Creeks.water(x, z);
    }

    /** 0080p 小湖水面（湖内且地面低于湖面），否则 NaN。 */
    public static double pondWater(double x, double z) {
        return Ponds.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判小湖水面，避免灌水热路径重复求 {@link #finalHeight}。 */
    public static double pondWater(double x, double z, double finalBed) {
        return Ponds.water(x, z, finalBed);
    }

    /** 小湖岸线上下文：{rho, level, radius, depth, genesis}，超出湖岸邻域返回 {@code null}。 */
    public static double[] pondShoreContext(double x, double z) {
        return Ponds.shoreContext(x, z);
    }

    /** 0106 牛轭湖水面（湖内且地面低于水面），否则 NaN。 */
    public static double oxbowWater(double x, double z) {
        return Oxbows.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判牛轭湖水面，避免灌水热路径重复求 {@link #finalHeight}。 */
    public static double oxbowWater(double x, double z, double finalBed) {
        return Oxbows.water(x, z, finalBed);
    }

    /** 喀斯特溶潭水面（潭内且地面低于水面），否则 NaN。 */
    public static double karstTarnWater(double x, double z) {
        return KarstTarns.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判喀斯特溶潭水面，避免灌水热路径重复求 {@link #finalHeight}。 */
    public static double karstTarnWater(double x, double z, double finalBed) {
        return KarstTarns.water(x, z, finalBed);
    }

    /** 查询半径 r 内是否存在成型喀斯特溶潭。 */
    public static boolean hasKarstTarnWithin(double x, double z, double r) {
        return KarstTarns.anyWithin(x, z, r);
    }

    /** 喀斯特表层落水洞（Doline）状态透传 {rho, depth, cx, cz}，无则返回 null。 */
    public static double[] karstSinkholeInfo(double x, double z) {
        return KarstTarns.sinkholeInfo(x, z);
    }

    /** 干盐湖盆心封闭浅卤水镜面水位（无或地面高于水面返回 NaN）。 */
    public static double saltPlayaWater(double x, double z) {
        return SaltPlayas.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判干盐湖浅卤水水位。 */
    public static double saltPlayaWater(double x, double z, double finalBed) {
        return SaltPlayas.water(x, z, finalBed);
    }

    /** 粗尺度 LOD 专用干盐湖浅卤水水位（仅检宏观干盐湖且不触发小溪/小湖缓存）。 */
    public static double saltPlayaWaterCoarse(double x, double z, double finalBed) {
        return SaltPlayas.waterCoarse(x, z, finalBed);
    }

    /** 封闭高山冰斗湖水位（无或地面高于水面返回 NaN）。 */
    public static double glacialTarnWater(double x, double z) {
        return GlacialCirques.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判封闭高山冰斗湖水位。 */
    public static double glacialTarnWater(double x, double z, double finalBed) {
        return GlacialCirques.water(x, z, finalBed);
    }

    /** 封闭山麓冰川指状湖水位（无或地面高于水面返回 NaN）。 */
    public static double piedmontLakeWater(double x, double z) {
        return GlacialPiedmontLakes.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判封闭山麓冰川指状湖水位。 */
    public static double piedmontLakeWater(double x, double z, double finalBed) {
        return GlacialPiedmontLakes.water(x, z, finalBed);
    }

    /** 干盐湖盐滩状态透传，无则返回 null。 */
    public static double[] saltPlayaInfo(double x, double z) {
        return SaltPlayas.infoAt(x, z);
    }

    /** 基于已知地面高程查询干盐湖盐滩状态，{@code coarse=true} 时仅判宏观内流盆以免 LOD 触发微缓存。 */
    public static double[] saltPlayaInfoForBed(double x, double z, double hBed, boolean coarse) {
        return SaltPlayas.infoAtForBed(x, z, hBed, coarse);
    }

    /** 热带珊瑚环礁状态透传，无则返回 null。 */
    public static double[] coralAtollInfo(double x, double z) {
        return CoralAtolls.infoAt(x, z);
    }

    /** 平顶海山分带信息透传，无则返回 null。 */
    public static double[] guyotInfo(double x, double z) {
        return OceanLandforms.guyotInfo(x, z);
    }

    /** 碳酸盐海洋蓝洞分带信息透传，无则返回 null。 */
    public static double[] blueHoleInfo(double x, double z) {
        return OceanLandforms.blueHoleInfo(x, z);
    }

    /** 深海冷泉卤水池分带信息透传，无则返回 null。 */
    public static double[] coldSeepInfo(double x, double z) {
        return OceanLandforms.coldSeepInfo(x, z);
    }

    /** 高山冰斗状态透传，无则返回 null。 */
    public static double[] glacialCirqueInfo(double x, double z) {
        return GlacialCirques.infoAt(x, z);
    }

    /** 山麓冰川湖/终碛状态透传，无则返回 null。 */
    public static double[] glacialPiedmontInfo(double x, double z) {
        return GlacialPiedmontLakes.infoAt(x, z);
    }

    /** 山前泉眼绿洲/岩溶接触泉水面（无或地面未低于水面返回 NaN）。 */
    public static double piedmontSpringWater(double x, double z) {
        return PiedmontSprings.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判山前泉眼/接触泉水面。 */
    public static double piedmontSpringWater(double x, double z, double finalBed) {
        return PiedmontSprings.water(x, z, finalBed);
    }

    /** 山前泉眼绿洲/岩溶接触泉状态透传，无则返回 null。 */
    public static double[] piedmontSpringInfo(double x, double z) {
        return PiedmontSprings.infoAt(x, z);
    }

    /** 山前泉眼单元探针摘要透传。 */
    public static double[] piedmontSpringCell(int gx, int gz) {
        return PiedmontSprings.probeCell(gx, gz);
    }

    /** 0.5.0 大泽湿地水位（主大泽浅湖/伴生泊/分汊水道内且低于水面 → 水位，否则 NaN）。 */
    public static double greatMarshWater(double x, double z) {
        return GreatMarshes.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判大泽湿地水面。 */
    public static double greatMarshWater(double x, double z, double finalBed) {
        return GreatMarshes.water(x, z, finalBed);
    }

    /** Wave 4F (Branch 6): 穿泽/贴泽河流水面与大泽潜水面平滑对齐，消除 1 格垫岸。 */
    public static double alignRiverWithGreatMarsh(double x, double z, double riverWL, double finalBed) {
        return GreatMarshes.alignRiverWater(x, z, riverWL, finalBed);
    }

    /** 0.5.0 大泽湿地地貌状态透传 {wetlandWeight, waterDepth, distToWaterEdge, mode, marshWL}，无则返回 null。 */
    public static double[] greatMarshInfo(double x, double z) {
        return GreatMarshes.infoAt(x, z);
    }

    /** 0.5.0 大泽湿地粗格摘要透传（供单测与水文预览使用）。 */
    public static double[] greatMarshCellSummary(int cx, int cz) {
        return GreatMarshes.cellSummary(cx, cz);
    }

    /** 结构化地质勘探采样结果（纯 Java 离线可测，供地质锤、/wegener info 与服务端同步包统一复用）。 */
    public record GeologySurvey(
        int x, int z, int surfaceY, int sampleY,
        double temperatureC, double precipitation,
        String tectonicCode,
        String primaryRockCode, String secondaryRockCode,
        String depthRockCode,
        String oreProvinceCode, String extraOreCodes, int oreTier, int oreAccentRgb,
        String landformCode, String secondaryLandformCode,
        String macroContextCodes, String caveCode,
        String biomeId
    ) {}

    /**
     * 统一只读实体地貌探测引擎（单一事实源，零 Minecraft 依赖）：
     * 按显著度返回当前坐标全部可见实体地貌编码列表（地质锤取主+至多1次地貌，/wegener info 同源展示并附宏观构造背景与地下洞穴）。
     */
    private static java.util.List<String> detectVisibleLandforms(
            int x, int y, int z, double hFinal, double[] tg, double[] g, ClimateZone zone) {
        java.util.List<String> list = new java.util.ArrayList<>(4);
        long seed = com.wegener.climate.MacroClimate.seed();
        if (com.wegener.terrain.macro.MacroTerrain.inActiveVolcanoCore(x, z)) list.add("active_volcano_core");
        if (com.wegener.terrain.macro.MacroTerrain.calderaAt(x, z) != null) list.add("caldera");
        if (com.wegener.worldgen.VolcanicLavaFlows.sample(seed, x, z) != null) list.add("lava_flow");
        String micro = BiomeMicroLandforms.detectMicroLandform(seed, x, z);
        if ("cenote".equals(micro)) list.add("cenote");
        if (saltPlayaInfo(x, z) != null) list.add("salt_playa");
        if (coralAtollInfo(x, z) != null) list.add("coral_atoll");
        if (blueHoleInfo(x, z) != null) list.add("blue_hole");
        if (guyotInfo(x, z) != null) list.add("seamount_guyot");
        if (coldSeepInfo(x, z) != null) list.add("cold_seep");
        if (glacialCirqueInfo(x, z) != null) list.add("glacial_cirque");
        if (glacialPiedmontInfo(x, z) != null) list.add("glacial_piedmont");
        if (piedmontSpringInfo(x, z) != null) list.add("piedmont_spring");
        if (oxbowBiomeHint(x, z) != 0) list.add("oxbow_lake");
        if (greatMarshInfo(x, z) != null) list.add("great_marsh");
        if ("kettle_lake".equals(micro)) list.add("kettle_lake");
        if ("roche_moutonnee".equals(micro)) list.add("roche_moutonnee");
        if ("kopje".equals(micro)) list.add("kopje");
        double[] ki = com.wegener.terrain.Relief.karstLandformInfo(x, z, hFinal);
        if (ki[1] >= 0.20) list.add("drowned_karst");
        else if (ki[0] >= 0.22) list.add("karst_tower");
        if (hasKarstTarnWithin(x, z, 28.0)) list.add("karst_tarn");
        if (karstSinkholeInfo(x, z) != null) list.add("karst_sinkhole");
        if (g[com.wegener.terrain.Geology.CARBONATE] >= 0.35 && !MacroHydro.karstConduitsNear(x - 18, z - 18, x + 18, z + 18).isEmpty()) {
            list.add("karst_conduit");
        }
        String karstCave = com.wegener.worldgen.DeepCavernsPlanner.detectKarstCaveLandform(seed, x, y, z);
        if (!karstCave.isEmpty()) {
            if (y < (int) Math.floor(hFinal) - 3) list.add(0, karstCave);
            else list.add(karstCave);
        }
        if (alluvialFanInfo(x, z) != null) list.add("alluvial_fan");
        if (lacustrineDeltaInfo(x, z) != null) list.add("lacustrine_delta");
        else if (deltaU(x, z) <= 1.05 && hFinal >= 58.0 && hFinal <= 70.0) list.add("river_delta");
        if (MacroHydro.braidWeightAt(x, z) >= 0.30) list.add("braided_river");
        if (MacroHydro.fjordWeight(x, z) >= 0.35) list.add("fjord");
        double[] cd = CoastalDynamics.info(x, z);
        if (cd[1] >= 0.22 || CoastalDynamics.lagoonWeight(x, z) >= 0.25) list.add("barrier_island");
        if (cd[2] >= 0.22 || CoastalDynamics.volcanoLeeSpitWeight(x, z) >= 0.25) list.add("coastal_spit");
        if (cd[0] >= 0.28 && Math.abs(cd[5]) <= 36.0) list.add("sea_cliff");
        if (cd[4] >= 0.28) list.add("tidal_flat");
        if ((int) Math.round(tg[8]) == 2 && tg[7] <= 180.0 && hFinal < 38.0) list.add("hydrothermal_ridge");
        else if (zone == ClimateZone.KELP_FOREST_OCEAN) list.add("kelp_reef");
        else if (zone == ClimateZone.ABYSSAL_TRENCH_OCEAN) list.add("abyssal_trench");
        if (com.wegener.terrain.Relief.pingoCoreInfo(x, z) != null) list.add("pingo");
        if (com.wegener.terrain.Relief.tablelandGate(x, z) >= 0.25 && hFinal > 72.0) list.add("tableland");
        if (com.wegener.terrain.Relief.badlands(x, z) >= 0.35 && hFinal > 72.0) list.add("badlands");
        double erg = com.wegener.terrain.Relief.aridErgFactor(x, z);
        if (erg >= 0.5) list.add("sand_erg");
        else if (erg >= 0.0) list.add("hamada");
        if (hFinal >= 400.0) list.add("ultra_peak");
        return list;
    }

    private static java.util.List<String> detectMacroBackground(double[] tg) {
        java.util.List<String> bg = new java.util.ArrayList<>(3);
        if (tg.length > 31) {
            if (tg[28] > 0.35) bg.add("lip");
            if (tg[31] > 0.35) bg.add("icelandic_ridge");
            else if (tg[23] > 0.35) bg.add("oceanic_plateau");
            if (tg[20] > 0.35) bg.add("accretionary_wedge");
            if (tg[21] > 0.35) bg.add("backarc_basin");
            if (tg[24] > 0.35) bg.add("microcontinent");
        }
        return bg;
    }

    private static String detectCaveCode(int[] cave) {
        if (cave[2] >= -1) return "deep_dark";
        if (cave[0] == 1) return "lush_caves";
        if (cave[0] == 2) return "dripstone_caves";
        return "";
    }

    private static String landformLabelZh(String code) {
        return switch (code) {
            case "active_volcano_core" -> "活火山岩浆通道核心";
            case "caldera" -> "破火山口地热系统";
            case "lava_flow" -> "火山玄武岩熔岩流";
            case "cenote" -> "热带喀斯特天然井(Cenote)";
            case "salt_playa" -> "干盐湖盐滩(Playa)";
            case "coral_atoll" -> "热带珊瑚环礁";
            case "blue_hole" -> "海洋蓝洞(Blue Hole)";
            case "seamount_guyot" -> "平顶海山(Guyot)";
            case "cold_seep" -> "深海冷泉盐池(Cold Seep)";
            case "glacial_cirque" -> "高山冰斗/终碛";
            case "glacial_piedmont" -> "冰川山麓湖/终碛";
            case "piedmont_spring" -> "山前泉眼绿洲/岩溶接触泉";
            case "oxbow_lake" -> "曲流牛轭湖";
            case "great_marsh" -> "大型冲积湿地(大泽)";
            case "kettle_lake" -> "冰蚀壶穴湖";
            case "roche_moutonnee" -> "冰川羊背石";
            case "kopje" -> "花岗岩岛山(Kopje)";
            case "drowned_karst" -> "海岸沉溺喀斯特峰林";
            case "karst_tower" -> "喀斯特锥状峰林";
            case "karst_tarn" -> "喀斯特岩溶溶潭";
            case "karst_sinkhole" -> "喀斯特落水洞(Doline)";
            case "karst_conduit" -> "喀斯特地下伏流暗河";
            case "karst_dry_cave" -> "喀斯特山坡溶洞";
            case "karst_resurgence" -> "喀斯特涌泉溶洞";
            case "alluvial_fan" -> "山前冲积扇";
            case "lacustrine_delta" -> "入湖三角洲";
            case "river_delta" -> "入海河口三角洲";
            case "braided_river" -> "山前/冰川辫状河";
            case "fjord" -> "冰川U型峡湾";
            case "barrier_island" -> "离岸障壁岛/潟湖";
            case "coastal_spit" -> "沿岸沙嘴";
            case "sea_cliff" -> "海蚀崖与海蚀平台";
            case "tidal_flat" -> "潮坪与分汊潮沟";
            case "hydrothermal_ridge" -> "洋中脊热液黑烟囱带";
            case "kelp_reef" -> "巨藻岩礁带";
            case "abyssal_trench" -> "俯冲深渊海沟";
            case "pingo" -> "多年冻土冰核丘(Pingo)";
            case "tableland" -> "桌山/方山台地";
            case "badlands" -> "干旱红层恶地";
            case "sand_erg" -> "风成沙海沙丘";
            case "hamada" -> "戈壁砾漠(Hamada)";
            case "ultra_peak" -> "板块造山极峰";
            case "lip" -> "大陆洪泛玄武岩(LIP)";
            case "icelandic_ridge" -> "洋脊火山台地(冰岛型)";
            case "oceanic_plateau" -> "大洋火成岩省(海台)";
            case "accretionary_wedge" -> "俯冲增生楔";
            case "backarc_basin" -> "弧后海盆";
            case "microcontinent" -> "微陆块/陆架台地";
            case "deep_dark" -> "地下:深暗之域";
            case "lush_caves" -> "地下:繁茂洞穴";
            case "dripstone_caves" -> "地下:溶洞";
            default -> code;
        };
    }

    /** 构建只读地质勘探与地貌简报（纯 Java 离线可测，复用统一地貌探测引擎，供 {@code /wegener info} 与离线探针使用）。 */
    public static String geologyInfoReport(int x, int z) {
        double hFinal = finalHeight(x, z);
        double[] tg = com.wegener.terrain.macro.MacroTerrain.geology(x, z);
        double[] g = com.wegener.terrain.Geology.at(x, z);
        double[] lc = new double[5];
        com.wegener.climate.MacroClimate.localClimateAt(x, z, hFinal, lc);
        double temp = lc[0];
        double precip = lc[1];
        double[] wind = com.wegener.climate.MacroClimate.windUpwindPublic(z);
        var zone = com.wegener.climate.MacroClimate.classify(x, z);
        int[] cave = com.wegener.climate.MacroClimate.caveSpecForHeight(x, z, hFinal);

        String boundary = switch ((int) Math.round(tg[8])) {
            case 0 -> "陆陆碰撞造山带";
            case 1 -> "俯冲消减带";
            case 2 -> "洋中脊扩张带";
            case 3 -> "转换走滑断层";
            case 4 -> "残余造山带";
            case 5 -> "大陆裂谷带";
            case 6 -> "被动大陆边缘";
            case 7 -> "岛弧带";
            default -> "板内稳定区";
        };
        String windDir = Math.abs(wind[0]) >= Math.abs(wind[1])
            ? (wind[0] > 0 ? "偏东风" : "偏西风")
            : (wind[1] > 0 ? "偏南风" : "偏北风");

        java.util.List<String> ores = new java.util.ArrayList<>();
        if (com.wegener.terrain.Geology.provinceScore("kimberlite", x, z) >= 0.62) ores.add("金伯利岩筒钻石");
        else if (com.wegener.terrain.Geology.provinceScore("craton", x, z) >= 0.42) ores.add("克拉通深层钻石/金/条带铁");
        if (com.wegener.terrain.Geology.provinceScore("collision_suture", x, z) >= 0.26) ores.add("缝合带绿宝石");
        if (com.wegener.terrain.Geology.provinceScore("volcanic", x, z) >= 0.32) ores.add("火山斑岩铜/金矿");
        if (com.wegener.terrain.Geology.provinceScore("orogenic_copper", x, z) >= 0.20) ores.add("造山带热液铜");
        if (com.wegener.terrain.Geology.provinceScore("ridge_vms", x, z) >= 0.32) ores.add("洋脊/岛弧VMS铜金红石");
        else if (com.wegener.terrain.Geology.provinceScore("hydrothermal_active", x, z) >= 0.20) ores.add("活跃热液红石/紫水晶");
        if (com.wegener.terrain.Geology.provinceScore("carbonate_contact", x, z) >= 0.14) ores.add("夕卡岩青金石");
        else if (com.wegener.terrain.Geology.provinceScore("carbonate", x, z) >= 0.28) ores.add("灰岩青金石");
        if (com.wegener.terrain.Geology.provinceScore3D("placer_gold", x, (int) Math.floor(hFinal) - 3, z) >= 0.28) {
            ores.add("冲积砂金");
        }
        if (com.wegener.terrain.Geology.provinceScore("sedimentary", x, z) >= 0.36) ores.add("沉积盆地煤/铁矿");
        if (com.wegener.terrain.Geology.provinceScore("peat_shallow", x, z) >= 0.36) ores.add("浅埋泥炭煤");
        if (com.wegener.terrain.Geology.provinceScore("continental_bg", x, z) >= 0.50) ores.add("陆壳微量痕量矿(无煤)");

        java.util.List<String> features = new java.util.ArrayList<>();
        java.util.List<String> visForInfo = detectVisibleLandforms(x, (int) Math.floor(hFinal), z, hFinal, tg, g, zone);
        for (String lf : visForInfo) {
            features.add(landformLabelZh(lf));
        }
        for (String bg : detectMacroBackground(tg)) {
            features.add(landformLabelZh(bg));
        }
        String caveCode = detectCaveCode(cave);
        if (caveCode.isEmpty() && (visForInfo.contains("karst_dry_cave")
                || visForInfo.contains("karst_resurgence")
                || visForInfo.contains("karst_conduit"))) {
            caveCode = "dripstone_caves";
        }
        if (!caveCode.isEmpty()) features.add(landformLabelZh(caveCode));

        return String.format(
            java.util.Locale.ROOT,
            "[Wegener 地质勘探 @ (%d, %d)] 高程=%.1f 深板岩顶=%.1f 群系=%s | 构造=%s(板界距=%.0f, 地壳=%.2f) | 气候=%.1f°C 降水=%.2f 主导=%s%n"
                + "岩性[基底=%.2f 沉积=%.2f 碳酸盐=%.2f 褶皱=%.2f 火山=%.2f 缝合=%.2f] | 成矿潜力=[%s] | 地貌=[%s]",
            x, z, hFinal, com.wegener.terrain.Geology.deepslateTopY(x, z), zone.biomeKey, boundary, Math.min(99999.0, tg[7]), tg[6], temp, precip, windDir,
            g[com.wegener.terrain.Geology.BASEMENT], g[com.wegener.terrain.Geology.SED],
            g[com.wegener.terrain.Geology.CARBONATE], g[com.wegener.terrain.Geology.FOLDBELT],
            g[com.wegener.terrain.Geology.VOLC], g[com.wegener.terrain.Geology.SUTURE],
            ores.isEmpty() ? "一般基岩背景" : String.join(" / ", ores),
            features.isEmpty() ? "常规地貌" : String.join(", ", features));
    }

    /** 构建地表列级结构化地质勘探数据（向下兼容二维入口，转发至三维采样版本）。 */
    public static GeologySurvey geologySurvey(int x, int z) {
        return geologySurvey(x, (int) Math.floor(finalHeight(x, z)), z);
    }

    /** 构建三维坐标结构化地质勘探数据（含采样深度围岩岩性、高优先级不掩蔽矿省排序与共存叠加矿省）。 */
    public static GeologySurvey geologySurvey(int x, int y, int z) {
        double hFinal = finalHeight(x, z);
        int surfaceY = (int) Math.floor(hFinal);
        double[] tg = com.wegener.terrain.macro.MacroTerrain.geology(x, z);
        double[] g = com.wegener.terrain.Geology.at(x, z);
        double[] lc = new double[5];
        com.wegener.climate.MacroClimate.localClimateAt(x, z, hFinal, lc);
        double temp = lc[0];
        double precip = lc[1];
        var zone = com.wegener.climate.MacroClimate.classify(x, z);

        String tectonicCode = switch ((int) Math.round(tg[8])) {
            case 0 -> "collision";
            case 1 -> "subduction";
            case 2 -> "ridge";
            case 3 -> "transform";
            case 4 -> "remnant_orogen";
            case 5 -> "rift";
            case 6 -> "passive_margin";
            case 7 -> "island_arc";
            default -> "intraplate";
        };

        String[] rockCodes = {"basement", "sedimentary", "carbonate", "foldbelt", "volcanic", "suture"};
        double[] rockVals = {
            g[com.wegener.terrain.Geology.BASEMENT],
            g[com.wegener.terrain.Geology.SED],
            g[com.wegener.terrain.Geology.CARBONATE],
            g[com.wegener.terrain.Geology.FOLDBELT],
            g[com.wegener.terrain.Geology.VOLC],
            g[com.wegener.terrain.Geology.SUTURE]
        };
        int i1 = 0;
        for (int i = 1; i < rockVals.length; i++) {
            if (rockVals[i] > rockVals[i1]) i1 = i;
        }
        int i2 = -1;
        for (int i = 0; i < rockVals.length; i++) {
            if (i != i1 && (i2 < 0 || rockVals[i] > rockVals[i2])) i2 = i;
        }
        String primaryRock = rockVals[i1] > 0.0 ? rockCodes[i1] : "basement";
        String secondaryRock = (i2 >= 0 && rockVals[i2] >= 0.18) ? rockCodes[i2] : "";
        String depthRockCode = com.wegener.terrain.Geology.subsurfaceRockCode(
            com.wegener.terrain.Geology.subsurfaceRockId(com.wegener.climate.MacroClimate.seed(), x, y, z, surfaceY));

        boolean actKim = com.wegener.terrain.Geology.provinceScore3D("kimberlite", x, Math.min(y, 16), z) >= 0.62;
        boolean actSut = com.wegener.terrain.Geology.provinceScore("collision_suture", x, z) >= 0.26;
        boolean actVms = com.wegener.terrain.Geology.provinceScore("ridge_vms", x, z) >= 0.32;
        boolean actVol = com.wegener.terrain.Geology.provinceScore("volcanic", x, z) >= 0.32;
        boolean actSkarn = com.wegener.terrain.Geology.provinceScore("carbonate_contact", x, z) >= 0.14;
        boolean actPlacer = com.wegener.terrain.Geology.provinceScore3D("placer_gold", x, y, z) >= 0.28;
        boolean actCraton = com.wegener.terrain.Geology.provinceScore("craton", x, z) >= 0.42;
        boolean actOrogCu = com.wegener.terrain.Geology.provinceScore("orogenic_copper", x, z) >= 0.20;
        boolean actHydro = com.wegener.terrain.Geology.provinceScore("hydrothermal_active", x, z) >= 0.20;
        boolean actCarb = com.wegener.terrain.Geology.provinceScore("carbonate", x, z) >= 0.28;
        boolean actSed = com.wegener.terrain.Geology.provinceScore("sedimentary", x, z) >= 0.36;
        boolean actPeat = com.wegener.terrain.Geology.provinceScore("peat_shallow", x, z) >= 0.36;

        String oreCode;
        int oreTier;
        int oreRgb;
        if (actKim) {
            oreCode = "kimberlite"; oreTier = 2; oreRgb = 0x38D9F5;
        } else if (actSut) {
            oreCode = "collision_suture"; oreTier = 2; oreRgb = 0x22C55E;
        } else if (actVms) {
            oreCode = "ridge_vms"; oreTier = 2; oreRgb = 0xF59E0B;
        } else if (actVol) {
            oreCode = "volcanic"; oreTier = 2; oreRgb = 0xEA580C;
        } else if (actSkarn) {
            oreCode = "carbonate_contact"; oreTier = 2; oreRgb = 0x3B82F6;
        } else if (actPlacer) {
            oreCode = "placer_gold"; oreTier = 2; oreRgb = 0xFACC15;
        } else if (actCraton) {
            oreCode = "craton"; oreTier = 1; oreRgb = 0x60A5FA;
        } else if (actOrogCu) {
            oreCode = "orogenic_copper"; oreTier = 1; oreRgb = 0xD97706;
        } else if (actHydro) {
            oreCode = "hydrothermal_active"; oreTier = 1; oreRgb = 0xA855F7;
        } else if (actCarb) {
            oreCode = "carbonate"; oreTier = 1; oreRgb = 0x2563EB;
        } else if (actSed) {
            oreCode = "sedimentary"; oreTier = 1; oreRgb = 0x94A3B8;
        } else if (actPeat) {
            oreCode = "peat_shallow"; oreTier = 1; oreRgb = 0x78716C;
        } else if (com.wegener.terrain.Geology.provinceScore("continental_bg", x, z) >= 0.50) {
            oreCode = "continental_bg"; oreTier = 0; oreRgb = 0x9CA3AF;
        } else {
            oreCode = "background"; oreTier = 0; oreRgb = 0x9CA3AF;
        }

        String[] candNames = {
            "kimberlite", "collision_suture", "ridge_vms", "volcanic", "carbonate_contact", "placer_gold",
            "craton", "orogenic_copper", "hydrothermal_active", "carbonate", "sedimentary", "peat_shallow"
        };
        boolean[] candActive = {
            actKim, actSut, actVms, actVol, actSkarn, actPlacer,
            actCraton && !actKim, actOrogCu, actHydro, actCarb && !actSkarn, actSed, actPeat
        };
        StringBuilder extraSb = new StringBuilder();
        int extraCount = 0;
        for (int i = 0; i < candNames.length && extraCount < 2; i++) {
            if (candActive[i] && !candNames[i].equals(oreCode)) {
                if (extraCount > 0) extraSb.append(',');
                extraSb.append(candNames[i]);
                extraCount++;
            }
        }

        java.util.List<String> visLandforms = detectVisibleLandforms(x, y, z, hFinal, tg, g, zone);
        String landform = visLandforms.isEmpty() ? "standard" : visLandforms.get(0);
        String secondaryLandform = visLandforms.size() >= 2 ? visLandforms.get(1) : "";
        java.util.List<String> macroBg = detectMacroBackground(tg);
        String macroContextCodes = macroBg.isEmpty() ? "" : String.join(",", macroBg);
        int[] cave = com.wegener.climate.MacroClimate.caveSpecForHeight(x, z, hFinal);
        String caveCode = detectCaveCode(cave);
        if (caveCode.isEmpty() && (visLandforms.contains("karst_dry_cave")
                || visLandforms.contains("karst_resurgence")
                || visLandforms.contains("karst_conduit"))) {
            caveCode = "dripstone_caves";
        }

        return new GeologySurvey(
            x, z, surfaceY, y, temp, precip,
            tectonicCode, primaryRock, secondaryRock, depthRockCode,
            oreCode, extraSb.toString(), oreTier, oreRgb,
            landform, secondaryLandform, macroContextCodes, caveCode,
            zone.biomeKey
        );
    }

    /** 牛轭湖生态提示（0=无，1=湖水主槽，2=老年牛轭沼泽浅滩或两端淤塞古河道凹槽），供群系与地表使用。 */
    public static int oxbowBiomeHint(double x, double z) {
        return Oxbows.biomeHint(x, z);
    }

    /** 0080p 渲染/探针：单元 (gx,gz)（256 格）的小湖 {cx, cz, r, level}。 */
    public static java.util.List<double[]> ponds(int gx, int gz) {
        return Ponds.list(gx, gz);
    }

    /** 0.5.0 探针：单元 (gx,gz) 的小湖成因深度与水量平衡详情。 */
    public static java.util.List<double[]> pondDetails(int gx, int gz) {
        return Ponds.listDetails(gx, gz);
    }

    /** 0080j 渲染/探针：粗格 (cx,cz) 撒出的溪线，每条 {xs, zs}。 */
    public static java.util.List<double[][]> creekLines(int cx, int cz) {
        return Creeks.polylines(cx, cz);
    }

    static double preTalusForMarsh(double x, double z, double hydroH) {
        return preTalusFromHydro(STATE, x, z, hydroH);
    }

    static double preTalus(State st, double x, double z) {
        return preTalusFromHydro(st, x, z, MacroHydro.finalHeight(x, z));
    }

    /** 仅供 Ponds 选址预筛使用的 Stage-1 基准面（免触发外围 Stage-2 FastScape 瓦片求解风暴）。 */
    static double macroBaseForPondScreen(double x, double z) {
        State st = STATE;
        double hydroH = MacroHydro.finalHeight(x, z);
        double dep = deposit(st, x, z, hydroH);
        double fsBase = MountainFastScape.applyMacroBaseForPond(x, z, hydroH, dep, 0.0);
        return applyStage2Denudation(x, z, hydroH, dep, fsBase);
    }

    private static double preTalusFromHydro(State st, double x, double z, double hydroH) {
        double dep = deposit(st, x, z, hydroH);
        double fsBase = MountainFastScape.applyBase(x, z, hydroH, dep, 0.0);
        return applyStage2Denudation(x, z, hydroH, dep, fsBase);
    }

    /** Stage 2 桌山/恶地与克拉通深风化剥蚀已统一并入 {@link MountainFastScape}，此处零开销直通。 */
    static double applyStage2Denudation(double x, double z, double hydroH, double dep, double fsBase) {
        return fsBase;
    }

    static double compute(State st, double x, double z) {
        return GreatMarshes.carve(x, z, computePreMarsh(st, x, z));
    }

    private static double computePreMarsh(State st, double x, double z) {
        double h = preTalus(st, x, z);
        // 0062b：河谷壁不受 talus 钳制。0080g：原"±300 格探到水即整列跳过"是硬开关（相邻列一跳一不跳 → 6–7 格台阶），
        // 改为按河谷几何连续减弱：河谷内（≤0.6 倍谷宽）不做、0.6–1.0 倍谷宽渐变、谷外照常
        double vwt = MacroHydro.valleyWeight(x, z);
        if (vwt >= 1) return Math.min(h, mouthCap(st, x, z, h));
        double fsReg = h >= 63.5 ? MountainFastScape.regimeWeight(x, z) : 0.0;
        double talusYield = 1.0 - 0.85 * fsReg;
        // 0065：撤第二轮迭代（0062b 的递归轮）——邻域网是密度热路径大头（116µs/列）；talus裙门禁下限 30% 余量重标定
        // 0066：原 `round<1` 单圈 + 恒真三元的写法已摊平（另一半是死分支）
        double lift = 0, drop = 0;
        for (int i = 0; i < 4; i++) {
            double hn = talusRef(st, x + TALUS_DX[i], z + TALUS_DZ[i]);
            double maxDrop = hn - BASE * TALUS_SLOPE;
            if (h < maxDrop && hn > h) {
                double raw = Math.min(maxDrop - h, hn - h);
                lift = Math.max(lift, (raw * TALUS_MAX_LIFT) / (TALUS_MAX_LIFT + raw));
            }
            double minRise = hn + BASE * TALUS_SLOPE;
            if (h > minRise && hn < h) {
                double raw = Math.min(h - minRise, h - hn);
                drop = Math.max(drop, (raw * TALUS_MAX_LIFT) / (TALUS_MAX_LIFT + raw));
            }
        }
        h += lift * (1 - vwt) * talusYield;
        if (drop > 0.0 && h < 210.0) {
            double[] g = com.wegener.terrain.Geology.at(x, z);
            double softRetreat = sstep(0.45, 0.85, g[com.wegener.terrain.Geology.SOFT])
                * (1.0 - sstep(0.25, 0.55, g[com.wegener.terrain.Geology.BASEMENT]))
                * (1.0 - sstep(160.0, 210.0, h));
            double subaerial = sstep(64.0, 66.5, h);
            if (softRetreat > 1e-4 && subaerial > 0.0) {
                double cut = 0.38 * drop * softRetreat * (1 - vwt) * subaerial * talusYield;
                h = Math.max(64.0, h - cut);
            }
        }
        return Math.min(h, mouthCap(st, x, z, h));
    }

    /**
     * 三角洲穿扇主水道展宽半宽（含大河口宽高比阻尼，避免本已宽阔的干流河口在三角洲内无限膨胀成巨型圆湾）。
     * {@code deposit()}、{@code mouthCap()} 与 {@code inDeltaWaterwayBuffer()} 共用同一口径（P3）。
     */
    private static double deltaMouthHalfWidth(double hw0, double fr, double uSea, double seaW, double estW) {
        double widthDamp = 0.25 + 0.75 / (1.0 + Math.pow(Math.max(0.0, hw0) / 24.0, 1.5));
        double flare = 1.0 + (1.5 + 1.2 * estW) * widthDamp * sstep(0.22, 0.95, uSea) * seaW;
        double rawHw = hw0 * flare;
        double maxHw = Math.max(hw0 * 1.15, (0.34 + 0.14 * estW) * fr);
        return Math.min(rawHw, maxHw);
    }

    /**
     * 求三角洲扇内点 {@code (x, z)} 相对穿扇主水道的有效几何 {@code {dEff, hw0Eff, jetWeight}}（无命中返回 {@code null}）：
     * 在主河折线末端以前直接使用 {@code prof}；越过截断端点 {@code s > 0}（如窄湾提前裁剪或短尾河口）后，
     * 沿折线末端真实切向量 {@code (endTx, endTz)} C¹ 连续延拓射流通道，并以原始海床高程门控保护真实岛屿/岬角。
     */
    private static double[] deltaChannelGeom(double[] mo, double[] prof, double x, double z,
                                             double al, double seaW, double preBedOrNaN) {
        boolean hasProf = prof != null && prof[4] < 0.5;
        double dProf = hasProf ? prof[0] : Double.POSITIVE_INFINITY;
        double hwProf = hasProf ? Math.max(1.5, prof[1]) : 0.0;
        if (mo.length >= 12 && al > 0.0 && seaW > 1e-4) {
            double ex = mo[7], ez = mo[8], tx = mo[9], tz = mo[10], endHw = Math.max(1.5, mo[11]);
            double s = (x - ex) * tx + (z - ez) * tz;
            if (s > 0.0) {
                double dPerp = Math.abs(-(x - ex) * tz + (z - ez) * tx);
                if (!hasProf || dPerp < dProf) {
                    double preBed = Double.isNaN(preBedOrNaN) ? MacroHydro.finalHeight(x, z) : preBedOrNaN;
                    double jetW = 1.0 - sstep(61.2, 62.0, preBed);
                    if (jetW > 1e-4) {
                        return new double[]{dPerp, endHw, jetW, 1.0};
                    }
                }
            }
        }
        return hasProf ? new double[]{dProf, hwProf, 1.0, 0.0} : null;
    }

    /**
     * 0089 河口展宽水道（喇叭口内、沙洲岛外）的地面上限 61.95（顶层实心 ≤ y61，y62 有海水），否则 +∞。
     * 在碎屑坡之后再压一次：扇面只在低于扇面处刻水道、碎屑坡又会把紧贴原河岸的展宽水道边缘垫出水面——两者都在展宽水道中间留下
     * 原河岸成 1–2 格宽的干条（实测 2115 河口干条 416 → 1267 → 1856）。
     */
    static double mouthCap(State st, double x, double z, double h) {
        if (h <= 61.80 || h > 63.6) return Double.POSITIVE_INFINITY;
        java.util.List<double[]> fans = fansNear(st, (int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0));
        if (fans.isEmpty()) return Double.POSITIVE_INFINITY;
        double[] prof = MacroHydro.channelGeom(x, z);
        double hFade = 1.0 - sstep(63.1, 63.6, h);
        if (hFade <= 1e-4) return Double.POSITIVE_INFINITY;
        double profLvW = (prof != null && prof[4] < 0.5) ? (1.0 - sstep(63.02, 63.25, prof[2])) : 1.0;
        double bestCapW = 0.0;
        for (double[] mo : fans) {
            double u = fanU(mo, x, z);
            if (u >= 1.3) continue;
            double scale = mo.length > 5 ? mo[5] : 1.0;
            double fr = fanRadius(mo[4], scale);
            double al = (x - mo[0]) * mo[2] + (z - mo[1]) * mo[3];
            double seaW = sstep(-0.08 * fr, 0.22 * fr, al);
            if (seaW <= 1e-4) continue;
            double[] dg = deltaChannelGeom(mo, prof, x, z, al, seaW, Double.NaN);
            if (dg == null) continue;
            double lvW = dg[3] > 0.5 ? dg[2] : profLvW;
            double baseW = hFade * lvW;
            if (baseW <= 1e-4) continue;
            double dEff = dg[0], hw0 = dg[1];
            double uSea = Math.max(0.0, al / (1.25 * fr));
            double uFade = 1.0 - sstep(1.15, 1.30, u);
            double estW = mo.length > 6 ? mo[6] : 0.0;
            double hw = deltaMouthHalfWidth(hw0, fr, uSea, seaW, 0.0);
            double bankFade = 1.0 - sstep(hw * 0.82, hw * 1.18, dEff);
            double hwEst = estW > 0.01 ? deltaMouthHalfWidth(hw0, fr, uSea, seaW, estW) : hw;
            double bankFadeEst = estW > 0.01 ? (1.0 - sstep(hwEst * 0.82, hwEst * 1.18, dEff)) : bankFade;
            double effBank = estW > 0.01 ? Math.max(bankFade, bankFadeEst * estW) : bankFade;
            if (effBank <= 0.0) continue;
            double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4]))
                * sstep(0.60, 0.80, uSea) * (1 - sstep(1.02, 1.18, uSea)) * seaW;
            double barClear = barW > 0.5
                ? (1.0 - sstep(0.5, 1.5, barW) * (1.0 - sstep(barW * 0.75, barW * 1.15, dEff)))
                : 1.0;
            bestCapW = Math.max(bestCapW, baseW * uFade * seaW * effBank * barClear);
        }
        return bestCapW > 0.0 ? h + (61.80 - h) * bestCapW : Double.POSITIVE_INFINITY;
    }

    /** 0080h：talus 邻点高度 = 水文面在 16 格网格上的双线性插值（网格值缓存）。
     *  talus 比的是 96 格基线上的大尺度坡度；原先每列 4 次逐点水文求值且相邻列互不复用，占冷区块地形求值的 ~40%（W5）。
     *  双线性连续，河谷内 talus 本就被 valleyWeight 压掉，插值误差落在平缓处。 */
    static double talusRef(State st, double x, double z) {
        double u = x / TALUS_GRID, v = z / TALUS_GRID;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double tx = u - i, tz = v - j;
        TalusMemo m = talusMemo(st);
        double a = talusNode(st, m, i, j);
        if (tx == 0 && tz == 0) return a;
        if (tz == 0) {
            double b = talusNode(st, m, i + 1, j);
            return a + (b - a) * tx;
        }
        if (tx == 0) {
            double c = talusNode(st, m, i, j + 1);
            return a + (c - a) * tz;
        }
        double b = talusNode(st, m, i + 1, j), c = talusNode(st, m, i, j + 1), d = talusNode(st, m, i + 1, j + 1);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    private static final class TalusMemo {
        final long[] k = new long[64];
        final double[] v = new double[64];
        final boolean[] valid = new boolean[64];
        long gen = -1;
    }
    private static final ThreadLocal<TalusMemo> TMEMO = ThreadLocal.withInitial(TalusMemo::new);

    private static TalusMemo talusMemo(State st) {
        TalusMemo m = TMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.valid, false);
            m.gen = st.epoch;
        }
        return m;
    }

    private static double talusNode(State st, TalusMemo m, long i, long j) {
        long kk = (i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (((int) i) * 31 + (int) j) & 63;
        if (m.valid[slot] && m.k[slot] == kk) return m.v[slot];
        long k = com.wegener.util.HashKeys.of(i, j);
        Double v = st.talusNodes.get(k);
        double h;
        if (v != null) {
            h = v;
        } else {
            h = preTalus(st, i * TALUS_GRID, j * TALUS_GRID);
            if (st.talusNodes.size() > 48_000) st.talusNodes.clear();   // 纯函数缓存
            Double prev = st.talusNodes.putIfAbsent(k, h);
            h = prev != null ? prev : h;
        }
        m.k[slot] = kk;
        m.v[slot] = h;
        m.valid[slot] = true;
        return h;
    }

    static final double TALUS_GRID = 32;   // 0131 32 格采样后置 preTalus（96 格基线的 1/3、对齐 A3 64 格二分），大幅减少冷块边缘求值

    /** 0064 沉积填方：冲积扇（出山口）+ 三角洲（河口水下楔）。只抬床（max），
     *  河槽条带内不填（穿扇单股河/河口深槽线），湖面内不填扇（水下归三角洲）。 */
    static java.util.List<double[]> fansNear(int cx, int cz) {
        return fansNear(STATE, cx, cz);
    }

    static final double MAX_SED_SCALE = 1.40;

    /** Exner 冲积扇尺度系数：按出山口通量散度 ΔQs = Qs_in · (1 - S_down / S_up) 单调标度。 */
    private static double exnerFanScale(double dQsFan) {
        return 0.40 + 1.00 * Math.pow(dQsFan / (dQsFan + 18.0), 0.45);
    }

    /** Exner 河口三角洲尺度系数：按入海/入湖输沙通量 ΔQs = Qs_mouth 单调标度（∈ [0.38, 1.40]）。 */
    private static double exnerDeltaScale(double dQsMouth) {
        if (dQsMouth <= 1e-6) return 0.38;
        return 0.38 + 1.02 * Math.pow(dQsMouth / (dQsMouth + 24.0), 0.45);
    }

    private static double fanRadius(double q, double scale) {
        return Math.min(360.0, (MFAN_R0 + MFAN_RQ * Math.sqrt(q)) * scale);
    }

    /** 0080w 影响粗格 (cx,cz) 的三角洲扇（7×7 河格的真实入海点，按扇的外接范围过滤）：{入海点 x, z, 流向 dx, dz, 流量, 供沙系数, 波浪溺谷权重}。按格缓存。 */
    static java.util.List<double[]> fansNear(State st, int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        java.util.List<double[]> v = st.fans.get(k);
        if (v != null) return v;
        v = new java.util.ArrayList<>();
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] mo = MacroHydro.mouthAt(ax, az);
                if (mo == null || mo[4] < MFAN_Q) continue;
                double reach = 1.8 * 1.25 * 1.15 * Math.min(360.0, MAX_SED_SCALE * (MFAN_R0 + MFAN_RQ * Math.sqrt(mo[4])));   // 前缘斜坡 u<1.8 × 椭圆长轴 × 起伏 × 封顶扇半径
                double nx = Math.max(cx * 512.0, Math.min(cx * 512.0 + 512, mo[0])), nz = Math.max(cz * 512.0, Math.min(cz * 512.0 + 512, mo[1]));
                double dxm = nx - mo[0], dzm = nz - mo[1], d2m = dxm * dxm + dzm * dzm;
                if (d2m < reach * reach) {
                    double seaCliffW = CoastalDynamics.seaCliffMouthWeight(mo[0], mo[1], mo[2], mo[3]);
                    if (seaCliffW >= 0.35) continue;
                    double cliffScale = 1.0 - sstep(0.12, 0.35, seaCliffW);
                    double sedFlux = mo.length > 5 ? mo[5] : MacroHydro.cellSedFlux(ax, az);
                    double waveE = CoastalDynamics.mouthWaveEnergy(mo[0], mo[1], mo[2], mo[3]);
                    double sedNorm = sstep(12.0, 95.0, sedFlux);
                    double estuaryW = sstep(0.32, 0.72, waveE) * (1.0 - 0.65 * sedNorm);
                    double baseScale = exnerDeltaScale(sedFlux);
                    double scale = Math.max(0.32 * cliffScale, Math.min(MAX_SED_SCALE, baseScale * (1.12 - 0.56 * estuaryW)) * cliffScale);
                    double exactReach = 1.8 * 1.25 * 1.15 * fanRadius(mo[4], scale);
                    if (d2m < exactReach * exactReach) {
                        double endX = mo.length > 10 ? mo[6] : mo[0];
                        double endZ = mo.length > 10 ? mo[7] : mo[1];
                        double endTx = mo.length > 10 ? mo[8] : mo[2];
                        double endTz = mo.length > 10 ? mo[9] : mo[3];
                        double endHw = mo.length > 10 ? mo[10] : com.wegener.hydro.Discharge.halfWidth(mo[4]);
                        v.add(new double[]{mo[0], mo[1], mo[2], mo[3], mo[4], scale, estuaryW, endX, endZ, endTx, endTz, endHw});
                    }
                }
            }
        }
        if (st.fans.size() > 48_000) st.fans.clear();
        java.util.List<double[]> prev = st.fans.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    /** 三角洲扇的椭圆半径比 u（<1 = 扇面内，1 = 扇缘），同 deposit() 的扇形。Wave 4E (Branch 1): 向海前伸非对称椭圆，al=0 处 C1 连续。 */
    static double fanU(double[] mo, double x, double z) {
        double fx = x - mo[0], fz = z - mo[1];
        double scale = mo.length > 5 ? mo[5] : 1.0;
        double fr = fanRadius(mo[4], scale);
        double al = fx * mo[2] + fz * mo[3], ac = -fx * mo[3] + fz * mo[2];
        double ang = Math.atan2(ac, al);
        double lobe = 1 + 0.10 * Math.cos(3 * ang + mo[0] * 0.01) + 0.05 * Math.cos(5 * ang + mo[1] * 0.013);
        double aSemi = al >= 0.0 ? (1.25 * fr) : (0.42 * fr);
        double ua = al / aSemi, uc = ac / (0.9 * fr);
        return Math.sqrt(ua * ua + uc * uc) / lobe;
    }

    /** 方向性冲积扇扇区权重 ∈ [0, 1]（出山口后方平滑归零，下游按扇面展开，全局 C1 连续）。 */
    private static double alluvialFanSectorWeight(double[] dc, double x, double z) {
        double vx = x - dc[0], vz = z - dc[1];
        double rFan = Math.max(1.0, dc[3]);
        double fx = dc[8], fz = dc[9];
        double al = vx * fx + vz * fz;
        double ac = -vx * fz + vz * fx;
        double backFade = sstep(-0.22 * rFan, 0.14 * rFan, al);
        if (backFade <= 0.0) return 0.0;
        double denom = Math.max(0.22 * rFan, Math.max(0.0, al) + 0.18 * rFan);
        double coneW = 1.0 - sstep(0.60, 1.25, Math.abs(ac) / denom);
        return backFade * coneW;
    }

    /** 返回覆盖 {@code (x, z)} 处最近的非三角洲冲积扇 {@code {u, apexLevel, rFan}}（{@code u = d / rFan < 1.20} 且处于下游扇区），否则 {@code null}。 */
    public static double[] alluvialFanInfo(double x, double z) {
        State st = STATE;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        double[][] deps = depCellsNear(st, cx, cz);
        if (deps.length == 0) return null;
        double bestU = 1.20;
        double bestApex = 0.0;
        double bestR = 0.0;
        boolean found = false;
        for (double[] dc : deps) {
            if (!Double.isNaN(dc[5])) continue;
            if (alluvialFanSectorWeight(dc, x, z) < 0.18) continue;
            double rFan = Math.max(1.0, dc[3]);
            double u = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1])) / rFan;
            if (u < bestU) {
                bestU = u;
                bestApex = dc[4];
                bestR = dc[3];
                found = true;
            }
        }
        return found ? new double[]{bestU, bestApex, bestR} : null;
    }

    /** 0132 冲积扇区内负向剥蚀/负起伏的 C1 连续避让系数 ∈ [0, 1]（扇心近 0，u ∈ [0.85, 1.18] 与扇区边平缓恢复 1）。 */
    private static double alluvialFanReliefFade(State st, double x, double z) {
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        WorkMemo wm = workMemo(st);
        double[][] deps;
        if (wm.lastDepArr != null && wm.lastDepCx == cx && wm.lastDepCz == cz) {
            deps = wm.lastDepArr;
        } else {
            deps = depCellsNear(st, cx, cz);
            wm.lastDepCx = cx;
            wm.lastDepCz = cz;
            wm.lastDepArr = deps;
        }
        if (deps.length == 0) return 1.0;
        double fade = 1.0;
        for (double[] dc : deps) {
            if (!Double.isNaN(dc[5])) continue;
            double dirW = alluvialFanSectorWeight(dc, x, z);
            if (dirW <= 1e-4) continue;
            double rFan = Math.max(1.0, dc[3]);
            double u = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1])) / rFan;
            if (u < 1.18) {
                double f = 1.0 - dirW * (1.0 - sstep(0.85, 1.18, u));
                if (f < fade) fade = f;
            }
        }
        return fade;
    }

    /** 0080y 列所在三角洲扇的最小 u（无扇 = +∞）——群系用（三角洲平原判湿地）。 */
    public static double deltaU(double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        for (double[] mo : fansNear((int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0))) best = Math.min(best, fanU(mo, x, z));
        return best;
    }

    /** 三角洲弯曲潮沟原始场 {|fbm_main|, |fbm_sub|}，供雕刻与群系无根缓冲共用。 */
    private static double[] deltaTidalNoise(long s, double x, double z, double q) {
        double wx = x + 26.0 * com.wegener.terrain.Relief.fbmPublic(s ^ 0xDE17AL, x, z, 96, 2, 0.5);
        double wz = z + 26.0 * com.wegener.terrain.Relief.fbmPublic(s ^ 0xDE17BL, x, z, 96, 2, 0.5);
        double v1 = Math.abs(com.wegener.terrain.Relief.fbmPublic(s ^ 0xDE17CL, wx, wz, 112, 2, 0.5) - 0.18);
        double v2 = q >= 26.0 ? Math.abs(com.wegener.terrain.Relief.fbmPublic(s ^ 0xDE17DL, wx, wz, 72, 2, 0.5) + 0.35) : 1.0;
        return new double[]{v1, v2};
    }

    /** 三角洲扇面弯曲潮沟刻深权重 ∈ [0,1]（仅中大型三角洲扇 q≥12 生效）。 */
    public static double deltaTidalFactor(double x, double z, double[] mo, double u) {
        if (mo[4] < 12.0 || u <= 0.10 || u >= 1.16) return 0.0;
        long s = com.wegener.climate.MacroClimate.seed();
        double[] vn = deltaTidalNoise(s, x, z, mo[4]);
        double env = sstep(10.0, 18.0, mo[4]) * sstep(0.10, 0.26, u) * (1.0 - sstep(0.95, 1.16, u));
        double c1 = 1.0 - sstep(0.0, 0.145, vn[0]);
        double c2 = mo[4] >= 26.0 ? 0.78 * (1.0 - sstep(0.0, 0.130, vn[1])) : 0.0;
        return env * Math.max(c1, c2);
    }

    /** 判断列是否处于三角洲主水道或弯曲潮沟的 buf 格无根缓冲带内（中央拦门沙岛保留长红树）。 */
    public static boolean inDeltaWaterwayBuffer(double x, double z, double buf) {
        java.util.List<double[]> fans = fansNear((int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0));
        if (fans.isEmpty()) return false;
        double[] prof = MacroHydro.channelGeom(x, z);
        long s = com.wegener.climate.MacroClimate.seed();
        for (double[] mo : fans) {
            double u = fanU(mo, x, z);
            if (u >= 1.25) continue;
            double scale = mo.length > 5 ? mo[5] : 1.0;
            double fr = fanRadius(mo[4], scale);
            double al = (x - mo[0]) * mo[2] + (z - mo[1]) * mo[3];
            double seaW = sstep(-0.08 * fr, 0.22 * fr, al);
            double uSea = Math.max(0.0, al / (1.25 * fr));
            double[] dg = deltaChannelGeom(mo, prof, x, z, al, seaW, Double.NaN);
            if (dg != null) {
                double estW = mo.length > 6 ? mo[6] : 0.0;
                double hw = deltaMouthHalfWidth(dg[1], fr, uSea, seaW, estW);
                double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4]))
                    * sstep(0.60, 0.80, uSea) * (1 - sstep(1.02, 1.18, uSea)) * seaW;
                if (!(barW > 2.5 && dg[0] < barW - 2.0) && dg[0] <= hw + buf) return true;
            }
            if (seaW > 0.15 && mo[4] >= 12.0 && u > 0.10 && u < 1.16) {
                double[] vn = deltaTidalNoise(s, x, z, mo[4]);
                double b1 = 0.145 + 0.031 * buf;
                double b2 = 0.130 + 0.042 * Math.min(buf, 3.0);
                if (vn[0] < b1 || (mo[4] >= 26.0 && vn[1] < b2)) return true;
            }
        }
        return false;
    }

    /** 供山前泉眼快速查询 {@code (x, z)} 所在 512 格邻域的 Exner 沉积单元列表。 */
    static double[][] depCellsNear(double x, double z) {
        return depCellsNear(STATE, (int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0));
    }

    private static final double[][] NO_DEP_CELLS = new double[0][];

    /** 0132 粗格 7×7 窗（外环仅采可跨越 1280 格边界且半径封顶 < 1480 的河口/扇顶）有效三角洲/冲积扇描述符 {ax*512+256, az*512+256, rDelta, rFan, lvlC, deltaW, fanSlope, fanLip}。 */
    private static double[][] depCellsNear(State st, int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        double[][] v = st.depCells.get(k);
        if (v != null) return v;
        java.util.List<double[]> list = null;
        double cellMinX = cx * 512.0, cellMaxX = cellMinX + 512.0;
        double cellMinZ = cz * 512.0, cellMaxZ = cellMinZ + 512.0;
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                boolean outer = Math.abs(dx) == 3 || Math.abs(dz) == 3;
                int ax = cx + dx, az = cz + dz;
                double cxp = ax * 512.0 + 256.0, czp = az * 512.0 + 256.0;
                double boxD = 0.0;
                if (outer) {
                    if (MacroHydro.isSeaOrLakeCell(cxp, czp)) continue;
                    double bx = Math.max(0.0, Math.max(cellMinX - cxp, cxp - cellMaxX));
                    double bz = Math.max(0.0, Math.max(cellMinZ - czp, czp - cellMaxZ));
                    boxD = Math.sqrt(bx * bx + bz * bz);
                    if (boxD >= 1480.0) continue;
                    double qOuter = MacroHydro.cellQ(ax, az);
                    if (qOuter <= 0.0) continue;
                    double sqOuter = Math.sqrt(qOuter);
                    if (Math.min(1480.0, MAX_SED_SCALE * Math.max(DELTA_R0 + DELTA_RQ * sqOuter, FAN_R0 + FAN_RQ * sqOuter)) <= boxD) continue;
                }
                double[] c = MacroHydro.cellInfo(cxp, czp);
                if (c[3] < 0.5 || c[0] < 0) continue;
                double lvlC = c[2];
                if (Double.isNaN(lvlC)) continue;
                double q = Math.max(0, c[1]), sq = Math.sqrt(q);
                double rDelta = DELTA_R0 + DELTA_RQ * sq, rFan = FAN_R0 + FAN_RQ * sq;
                int nx = ax + NB8[(int) c[0]][0], nz = az + NB8[(int) c[0]][1];
                double[] dn = MacroHydro.cellInfo(nx * 512 + 256, nz * 512 + 256);
                double deltaW = Double.NaN;
                if (dn[4] > 0.5 && dn[5] < 0.5 && !Double.isNaN(dn[2])) deltaW = dn[2];
                else if (dn[0] == -1) deltaW = 63.0;
                if (outer) {
                    double maxEffR = Math.min(1480.0, MAX_SED_SCALE * (!Double.isNaN(deltaW) ? rDelta : rFan));
                    if (maxEffR <= 1024.0 || boxD >= maxEffR) continue;
                }
                double dUp = Double.NaN, bestUpX = Double.NaN, bestUpZ = Double.NaN;
                double sedIn = 0.0;
                for (int u = 0; u < 8; u++) {
                    int ux = ax + NB8[u][0], uz = az + NB8[u][1];
                    int ud = MacroHydro.cellDir(ux * 512 + 256, uz * 512 + 256);
                    if (ud < 0 || ux + NB8[ud][0] != ax || uz + NB8[ud][1] != az) continue;
                    sedIn += MacroHydro.cellSedFlux(ux, uz);
                    double uxp = ux * 512.0 + 256.0, uzp = uz * 512.0 + 256.0;
                    double[] up = MacroHydro.cellInfo(uxp, uzp);
                    if (up[3] > 0.5 && !Double.isNaN(up[2])) {
                        double dropUp = up[2] - lvlC;
                        if (Double.isNaN(dUp) || dropUp > dUp) {
                            dUp = dropUp;
                            bestUpX = uxp;
                            bestUpZ = uzp;
                        }
                    }
                }
                double slope = Double.NaN;
                double lvlN = Double.NaN;
                if (Double.isNaN(deltaW)) {
                    lvlN = dn[3] > 0.5 && !Double.isNaN(dn[2]) ? dn[2] : Double.NaN;
                    if (Double.isNaN(lvlN) || lvlC - lvlN < -1.0) continue;
                    if (Double.isNaN(dUp) || dUp < FAN_STEEP) continue;
                    if (lvlC - lvlN > Math.max(2.0, dUp / 5.0)) continue;
                    slope = Math.min(FAN_SLOPE_MAX, Math.max(FAN_SLOPE_MIN, dUp / 512.0 * FAN_SLOPE_FRAC));
                }
                double sedFlux = MacroHydro.cellSedFlux(ax, az);
                double estuaryW = 0.0;
                double seaCliffW = 0.0;
                double fanLipEff = FAN_LIP;
                if (!Double.isNaN(deltaW)) {
                    double nxp = nx * 512.0 + 256.0, nzp = nz * 512.0 + 256.0;
                    double[] mo = MacroHydro.mouthAt(ax, az);
                    double wx = mo != null ? mo[0] : 0.5 * (cxp + nxp);
                    double wz = mo != null ? mo[1] : 0.5 * (czp + nzp);
                    double dxm = mo != null ? mo[2] : NB8[(int) c[0]][0];
                    double dzm = mo != null ? mo[3] : NB8[(int) c[0]][1];
                    if (dn[4] < 0.5) {
                        seaCliffW = CoastalDynamics.seaCliffMouthWeight(wx, wz, dxm, dzm);
                        if (seaCliffW >= 0.35) continue;
                    }
                    double waveE = CoastalDynamics.mouthWaveEnergy(0.5 * (cxp + nxp), 0.5 * (czp + nzp),
                        NB8[(int) c[0]][0], NB8[(int) c[0]][1]);
                    double sedNorm = sstep(12.0, 95.0, sedFlux);
                    estuaryW = sstep(0.32, 0.72, waveE) * (1.0 - 0.65 * sedNorm);
                    double cliffScale = 1.0 - sstep(0.12, 0.35, seaCliffW);
                    double deltaScale = exnerDeltaScale(sedFlux);
                    rDelta = Math.min(1480.0, rDelta * deltaScale * (1.0 - 0.35 * estuaryW) * cliffScale);
                } else {
                    double sDrop = Math.max(0.0, Math.min(1.0, 1.0 - Math.max(0.0, lvlC - lvlN) / Math.max(1.0, dUp)));
                    double dQsFan = Math.max(0.0, Math.max(sedIn, sedFlux) * sDrop);
                    if (dQsFan <= 0.05) continue;
                    double fanScale = exnerFanScale(dQsFan);
                    rFan = Math.min(1480.0, rFan * fanScale);
                    fanLipEff = FAN_LIP * (0.45 + 0.65 * Math.pow(dQsFan / (dQsFan + 22.0), 0.40)) * sstep(0.05, 1.2, dQsFan);
                }
                if (outer) {
                    double effR = !Double.isNaN(deltaW) ? rDelta : rFan;
                    if (effR <= 1024.0 || boxD >= effR) continue;
                }
                double ddx = NB8[(int) c[0]][0], ddz = NB8[(int) c[0]][1];
                double ddl = Math.hypot(ddx, ddz);
                double fxDir = ddl > 1e-6 ? ddx / ddl : 1.0;
                double fzDir = ddl > 1e-6 ? ddz / ddl : 0.0;
                if (!Double.isNaN(bestUpX)) {
                    double idx = cxp - bestUpX, idz = czp - bestUpZ;
                    double il = Math.hypot(idx, idz);
                    if (il > 1e-6) {
                        double bx = 0.55 * fxDir + 0.45 * (idx / il);
                        double bz = 0.55 * fzDir + 0.45 * (idz / il);
                        double bl = Math.hypot(bx, bz);
                        if (bl > 1e-6) {
                            fxDir = bx / bl;
                            fzDir = bz / bl;
                        }
                    }
                }
                if (list == null) list = new java.util.ArrayList<>(2);
                list.add(new double[]{cxp, czp, rDelta, rFan, lvlC, deltaW, slope, fanLipEff, fxDir, fzDir});
            }
        }
        v = list == null ? NO_DEP_CELLS : list.toArray(new double[0][]);
        if (st.depCells.size() > 48_000) st.depCells.clear();
        double[][] prev = st.depCells.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    private static java.util.List<double[]> lakeDeltasNear(State st, int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        java.util.List<double[]> v = st.lakeDeltas.get(k);
        if (v != null) return v;
        v = java.util.Collections.emptyList();
        java.util.ArrayList<double[]> list = null;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                double[] lm = MacroHydro.lakeMouthAt(cx + dx, cz + dz);
                if (lm == null || lm[4] < 3.5 || lm[5] < 6.0) continue;
                double sedNorm = sstep(6.0, 48.0, lm[5]);
                double lr = Math.min(72.0, 20.0 + 4.2 * Math.sqrt(lm[4]) * (0.65 + 0.55 * sedNorm));
                double reach = 1.75 * 1.30 * 1.25 * lr;
                double nx = Math.max(cx * 512.0, Math.min(cx * 512.0 + 512.0, lm[0]));
                double nz = Math.max(cz * 512.0, Math.min(cz * 512.0 + 512.0, lm[1]));
                double dxm = nx - lm[0], dzm = nz - lm[1];
                if (dxm * dxm + dzm * dzm < reach * reach) {
                    if (list == null) list = new java.util.ArrayList<>(4);
                    list.add(new double[]{lm[0], lm[1], lm[2], lm[3], lm[4], lm[5], lm[6], lr});
                }
            }
        }
        if (list != null) v = list;
        if (st.lakeDeltas.size() > 48_000) st.lakeDeltas.clear();
        java.util.List<double[]> prev = st.lakeDeltas.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    private static double lakeDeltaU(double[] ld, double x, double z) {
        double fx = x - ld[0], fz = z - ld[1];
        double al = fx * ld[2] + fz * ld[3], ac = -fx * ld[3] + fz * ld[2];
        double ang = Math.atan2(ac, al);
        double lobe = 1.0 + 0.14 * Math.cos(2.0 * ang + ld[0] * 0.013) + 0.08 * Math.cos(3.0 * ang + ld[1] * 0.017);
        double ua = al / (1.30 * ld[7]), uc = ac / (0.85 * ld[7]);
        return Math.sqrt(ua * ua + uc * uc) / lobe;
    }

    /** 入湖三角洲查询：返回 {u, lakeLevel, sedFlux, axialNorm}，不在入湖扇区返回 null。 */
    public static double[] lacustrineDeltaInfo(double x, double z) {
        State st = STATE;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        java.util.List<double[]> lds = lakeDeltasNear(st, cx, cz);
        if (lds.isEmpty()) return null;
        double bestU = 1.25;
        double[] best = null;
        for (double[] ld : lds) {
            double u = lakeDeltaU(ld, x, z);
            if (u < bestU) {
                bestU = u;
                best = ld;
            }
        }
        if (best == null) return null;
        double al = ((x - best[0]) * best[2] + (z - best[1]) * best[3]) / best[7];
        return new double[]{bestU, best[6], best[5], al};
    }

    static double deposit(State st, double x, double z, double h3) {
        final double h3Orig = h3;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        double[][] deps = depCellsNear(st, cx, cz);
        java.util.List<double[]> fans = h3 < 63.0 + MFAN_TOP ? fansNear(st, cx, cz) : java.util.Collections.emptyList();
        java.util.List<double[]> lakeDs = lakeDeltasNear(st, cx, cz);
        if (deps.length == 0 && fans.isEmpty() && lakeDs.isEmpty()) return h3;
        double[] prof = MacroHydro.channelGeom(x, z);
        double inThreadW = (prof != null && prof[4] < 0.5)
            ? (1.0 - sstep(prof[1] + 0.5, prof[1] + 4.5, prof[0])) : 0.0;
        // 河槽线在 61.5..62.5 格处按槽缘距离平滑收起（替代二值 inThread + 硬截断），消除河口中央拦门沙与滨海冲积扇台阶
        double threadFade = 1.0 - inThreadW * sstep(61.5, 62.5, h3Orig);
        if (threadFade <= 0.0 && lakeDs.isEmpty()) return h3;
        for (double[] ld : lakeDs) {
            double u = lakeDeltaU(ld, x, z);
            if (u >= 1.55) continue;
            double lakeLv = ld[6], sedFlux = ld[5], lr = ld[7];
            double al = (x - ld[0]) * ld[2] + (z - ld[1]) * ld[3];
            double fwdW = sstep(-0.20 * lr, 0.15 * lr, al);
            if (fwdW <= 0.0) continue;
            double upCap = 1.0 - sstep(lakeLv + 0.2, lakeLv + 2.5, h3);
            if (upCap <= 0.0) continue;
            double lakeThreadFade = 1.0 - inThreadW;
            if (lakeThreadFade <= 0.0) continue;
            double depthFade = sstep(lakeLv - 18.0, lakeLv - 3.0, h3);
            if (depthFade <= 0.0) continue;
            double top = lakeLv + 0.25 + 0.42 * sstep(6.0, 55.0, sedFlux);
            double surf = top - 2.8 * sstep(0.22, 1.45, u);
            if (surf > h3) {
                double apW = 1.0 - sstep(0.35, 1.55, u);
                h3 += (surf - h3) * apW * fwdW * upCap * depthFade * lakeThreadFade;
            }
        }
        if (threadFade <= 0.0) return h3;
        // 0080u 三角洲扇：流量 ≥ MFAN_Q 的入海河，以真实入海点为心堆一片略高于海面的扇形低地，河槽线只在扇出水处刻成穿扇水道。
        for (double[] mo : fans) {
                double scale = mo.length > 5 ? mo[5] : 1.0;
                double estW = mo.length > 6 ? mo[6] : 0.0;
                double fr = fanRadius(mo[4], scale);
                double u = fanU(mo, x, z);
                if (u >= 1.8) continue;
                // Wave 4E (Branch 1): 单向向海前向门控，杜绝河口上游侧垂直膨胀与倒浅
                double al = (x - mo[0]) * mo[2] + (z - mo[1]) * mo[3];
                double fwdW = sstep(-0.20 * fr, 0.15 * fr, al);
                if (fwdW <= 1e-4) continue;
                double seaW = sstep(-0.08 * fr, 0.22 * fr, al);
                double uSea = Math.max(0.0, al / (1.25 * fr));
                double effTop = MFAN_TOP * (1.0 - 0.85 * sstep(0.35, 0.80, estW)) - 0.95 * sstep(0.50, 0.92, estW);
                double land = u < 1 ? 63.0 - 1.0 + (effTop + 1.0) * (1.0 - u * u) : 63.0 - 1.0 - (u - 1.0) * 0.4 * fr;
                // 自查修复：扇前缘 u ∈ [1.25, 1.8] 平滑归零，防止 u=1.8 硬截断在海床深水区切出十几格高的垂直水下断崖
                double fdep = (1 - sstep(32, 48, 63.0 - h3Orig)) * (1 - sstep(1.25, 1.8, u)) * fwdW * threadFade;
                if (land > h3) {
                    double nh = h3 + (land - h3) * fdep;
                    double[] dg = u < 1.3 ? deltaChannelGeom(mo, prof, x, z, al, seaW, h3Orig) : null;
                    if (dg != null) {
                        double hw0 = dg[1], d = dg[0], jetW = dg[2];
                        boolean isJetExt = dg[3] > 0.5;
                        double hw = deltaMouthHalfWidth(hw0, fr, uSea, seaW, estW);
                        double flare = Math.max(1.0, hw / hw0);
                        double depth = (1.2 + 0.15 * Math.sqrt(mo[4]) + 1.1 * estW) * (1 - sstep(0.65, 1.20, uSea) * seaW) / Math.sqrt(flare);   // 中线水深：仅向海前缘渐浅
                        double rb = 1.45 * hw + 1.5;                                                   // 岸坡外缘：水边线约在 hw
                        double bed = 63.0 - depth + (depth + 1.2) * Math.min(1, (d / rb) * (d / rb));   // 碟形：中线最深，向两岸抛物线抬升
                        double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4]))
                            * sstep(0.60, 0.80, uSea) * (1 - sstep(1.02, 1.18, uSea)) * seaW;
                        double levee = 0.6 * Math.exp(-Math.pow((d - 1.4 * hw - 1) / (0.7 * hw + 1.5), 2))
                            * (1 - sstep(0.15, 0.35, u)) * (1.0 - 0.85 * estW) * seaW;
                        double chanW = 1.0 - sstep(0.85 * hw, 1.15 * hw, d);
                        double clampedBed = bed + (Math.min(bed, 61.80) - bed) * chanW;
                        double rawSideBed = Math.min(nh + levee * fdep, clampedBed);
                        double sideBed = isJetExt ? nh + (Math.max(h3Orig, rawSideBed) - nh) * jetW : rawSideBed;
                        if (barW > 1.0 && d < barW) {
                            double t = d / barW;
                            double barFrac = (1 - t * t) * sstep(1.0, 2.5, barW) * fdep;
                            nh = sideBed + Math.max(0.0, 63.3 - sideBed) * barFrac;
                        } else {
                            nh = sideBed;
                        }
                        double tidalW = sstep(rb - 1.5, rb + 2.5, d) * seaW;
                        if (tidalW > 1e-4 && nh > 61.35 && mo[4] >= 12.0 && u < 1.16) {
                            double tf = deltaTidalFactor(x, z, mo, u) * tidalW;
                            if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                        }
                    } else if (seaW > 1e-4 && nh > 61.35 && mo[4] >= 12.0 && u < 1.16) {
                        double tf = deltaTidalFactor(x, z, mo, u) * seaW;
                        if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                    }
                    double fanBlend = sstep(0.0, 0.5, land - h3);
                    h3 = h3 + (nh - h3) * fanBlend;
                }
            }
        for (double[] dc : deps) {
            double d = Math.sqrt((x - dc[0]) * (x - dc[0]) + (z - dc[1]) * (z - dc[1]));
            double rDelta = dc[2], rFan = dc[3], lvlC = dc[4], deltaW = dc[5], slope = dc[6], fanLip = dc[7];
            if (!Double.isNaN(deltaW)) {
                if (d <= rDelta && h3 < deltaW - DELTA_SUB) {
                    double surf = Math.min(deltaW - 1 - DELTA_SLOPE * d, deltaW - DELTA_SUB);
                    if (surf > h3) {
                        double t = (1.0 - sstep(0.72 * rDelta, rDelta, d))
                                 * (1.0 - sstep(0.45 * DELTA_MAX_DEPTH, DELTA_MAX_DEPTH, deltaW - h3Orig))
                                 * threadFade;
                        h3 += (surf - h3) * t;
                    }
                }
                continue;
            }
            if (d <= rFan && h3 > 61.0 && h3 < lvlC + fanLip - FAN_SLOPE_MIN * d) {
                double dirW = alluvialFanSectorWeight(dc, x, z);
                if (dirW <= 0.0) continue;
                double lakeFade = MacroHydro.lakeShoreFade(x, z, h3, 12.0) * MacroHydro.lakeProtectFade(x, z, h3, 16.0);
                double coastalFan = sstep(61.0, 62.5, h3);
                double chRamp = (prof != null && prof[4] < 0.5) ? sstep(prof[1] + 2.0, prof[1] + 34.0, prof[0]) : 1.0;
                double surf = lvlC + fanLip - slope * d;
                if (lakeFade > 0.0 && chRamp > 0.0 && coastalFan > 0.0 && surf > h3) {
                    h3 += (Math.min(surf, lvlC + fanLip) - h3) * (1.0 - sstep(0.7 * rFan, rFan, d)) * dirW * chRamp * coastalFan * lakeFade * threadFade;
                }
            }
        }
        return h3;
    }

    /** 三次平滑阶跃（0..1），用于把硬截断改成连续渐隐。 */
    static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * (3 - 2 * t);
    }

}
