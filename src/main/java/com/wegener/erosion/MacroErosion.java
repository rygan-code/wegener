package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;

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
        CraterState(long climateEpoch, long erosionEpoch) {
            this.climateEpoch = climateEpoch;
            this.erosionEpoch = erosionEpoch;
        }
    }

    private static final class State {
        final long epoch;
        final com.wegener.util.ChunkDoubleCache colsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> colsFrac = new java.util.concurrent.ConcurrentHashMap<>();
        final com.wegener.util.ChunkDoubleCache bcolsInt = new com.wegener.util.ChunkDoubleCache(2048);
        final java.util.concurrent.ConcurrentHashMap<Long, double[]> bcolsFrac = new java.util.concurrent.ConcurrentHashMap<>();   // 0080j 刻溪前
        final java.util.concurrent.ConcurrentHashMap<Long, java.util.List<double[]>> fans = new java.util.concurrent.ConcurrentHashMap<>();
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
        final double[] rp3 = new double[3];
    }
    private static final ThreadLocal<WorkMemo> WMEMO = ThreadLocal.withInitial(WorkMemo::new);

    private static WorkMemo workMemo(State st) {
        WorkMemo m = WMEMO.get();
        if (m.gen != st.epoch) {
            java.util.Arrays.fill(m.fhOk, false);
            java.util.Arrays.fill(m.bfOk, false);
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
        Ponds.bindSeed(seed);    // 0080p 小湖层（先于 Creeks 绑定以便共享 Ponds.State）
        Creeks.bindSeed(seed);   // 0080j 小溪层
        Oxbows.bindSeed(seed);   // 0106 牛轭湖
        CoralAtolls.bindSeed(seed);
        CoastalDynamics.bindSeed(seed);
        SaltPlayas.bindSeed(seed);
        GlacialCirques.bindSeed(seed);
        KarstTarns.bindSeed(seed);   // 喀斯特封闭溶潭
        A3Dissection.bindSeed(seed);   // 0074：解剖层缓存随种子失效（P6）
    }

    /** 释放侵蚀及子层静态缓存并在纪元计数上推进，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = new State(com.wegener.util.SeedEpoch.nextErosion());
        Ponds.clearState();
        Creeks.clearState();
        Oxbows.clearState();
        CoralAtolls.clearState();
        CoastalDynamics.clearState();
        SaltPlayas.clearState();
        GlacialCirques.clearState();
        KarstTarns.clearState();
        A3Dissection.clearState();
    }

    static final double TOP_SOFT = 398, TOP_MAX = 446;   // 广域 C2 代数收尖：常规高脊维持尖耸不平顶，极端叠加仍保实体 <= 445、雪(+1)/间歇泉(+2)严格 < 450

    /** 喀斯特溶潭刻凹前的连续高程面（供溶潭 24 点封闭圈闭校验，避免自递归）。 */
    static double preTarnHeight(double x, double z) {
        double result = withCrater(x, z, finalNoCrater(x, z));   // 0082：火山口（液面以下的口内、液面以上的口沿）
        return Oxbows.carve(x, z, result);                       // 0106 牛轭湖（最后叠加；水位按叠加前的面定）
    }

    /** 陆内偶发浅凹（非裂谷盆地、周边无粗格海且非湿湖/河/溪处轻微低于 y=63 的构造残洼）平滑微抬至 y=63.3–64.1，避免干燥内陆因局地小凹被灌为海水。 */
    private static double liftShallowInlandSag(double x, double z, double h) {
        if (h <= 51.0 || h >= 64.2) return h;
        double[] rg = com.wegener.terrain.Relief.geology(x, z);
        double crustW = sstep(0.76, 0.86, rg[8]);
        double riftW = 1.0 - sstep(1.2, 2.0, rg[7]);
        double geoW = crustW * riftW;
        if (geoW <= 1e-4) return h;
        boolean enclosed = !MacroHydro.hasCoarseSeaNear(x, z) && MacroHydro.inlandSea(x, z);
        double landMask = enclosed ? 1.0 : sstep(63.6, 65.5, com.wegener.terrain.macro.MacroTerrain.heightMacro(x, z));
        if (landMask <= 1e-4) return h;
        if (!Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) return h;
        double[] pn = Ponds.near(x, z);
        if (pn != null && pn[0] < 1.45) return h;
        double rivW = sstep(2.0, 18.0, MacroHydro.riverEdgeDistance(x, z));
        double crkW = sstep(2.0, 12.0, Drainage.creekSignedEdgeDistance(x, z));
        double depthW = sstep(51.0, 57.5, h);
        double topW = 1.0 - sstep(63.1, 64.2, h);
        double w = geoW * landMask * rivW * crkW * depthW * topW;
        double target = 63.30 + 0.80 * sstep(57.5, 63.5, h);
        return h < target ? h + (target - h) * w : h;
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
            result = preTarnHeight(sx, sz);
            result = liftShallowInlandSag(sx, sz, result);
            result = CoralAtolls.apply(sx, sz, result);
            result = CoastalDynamics.apply(sx, sz, result);
            result = SaltPlayas.carve(sx, sz, result);
            result = GlacialCirques.carve(sx, sz, result);
            result = KarstTarns.carve(sx, sz, result);
            // 0087 最终地形软上限 450（用户指示）：广域 C2 代数收尖代替窄 tanh，防止极高峰顶变成平顶台地
            if (result > TOP_SOFT) {
                double d = result - TOP_SOFT, span = TOP_MAX - TOP_SOFT;
                result = TOP_SOFT + span * d / Math.sqrt(span * span + d * d);
            }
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
        double dk = (h > 45.0 && h < 72.0) ? com.wegener.terrain.Relief.drownedKarstAt(x, z, h) : 0.0;
        double fc = WaterMask.coastFade(h);
        if (fc <= 0 && dk <= 0) return h;
        double riverFade = MacroHydro.riverReliefFade(x, z);
        if (riverFade <= 0) return h;
        double creekDist = Creeks.edgeDistance(x, z, 12, false);
        if (creekDist <= 2.0) return h;
        if (dk > 0) {
            double osFade = MacroHydro.openSeaFade(x, z);
            if (osFade <= 1e-4 || !Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) {
                dk = 0.0;
            } else {
                dk = WaterMask.relief(x, z, h, dk, riverFade, creekDist) * osFade * sstep(1.05, 1.45, deltaU(x, z));
            }
        }
        if (fc <= 0) return h + dk;
        double[] rp = workMemo(STATE).rp3;
        com.wegener.terrain.Relief.partsInto(x, z, h, rp);
        double rp0 = rp[0], rp1 = rp[1], rp2 = rp[2];
        if (rp0 == 0 && rp1 == 0 && rp2 == 0) return h + dk;
        // 0083 谷—岭：离最近水道（河谷边缘 / 溪槽边）越远越高，1 − e^(−d/70) 饱和到谷—岭幅度——水道是谷底、分水岭是山脊；随机起伏降到六成作细节
        // 距离只用溪/干沟（按外扩包围盒算，封顶 DRAIN_MAX，距离场连续）。0084：原也用"到河谷边缘的距离"——河段只在谷内（归一距离 &lt;1）查得到，
        // 谷外即"无河段"，距离从 0 跳到封顶，谷—岭高度在谷边缘跳变（出生点南 (1670,1821) 一格 20 格的墙，叠了断层崖）。河谷本有刻出的谷坡
        double dmin = rp2 == 0 ? 0 : Creeks.edgeDistance(x, z, DRAIN_MAX);
        double r = 0.6 * rp0 + rp1 + rp2 * (1 - Math.exp(-dmin / DRAIN_L));
        // 高山峰顶正起伏按顶部净空以 C2 代数锥渐隐收敛（仅极高 405+ 起柔收，保留常规雪山角峰锐度）
        if (r > 0 && h > 405) {
            double wTop = sstep(405, 435, h);
            double cap = Math.max(12.0, 454.0 - h);
            double rCap = cap * r / Math.sqrt(cap * cap + r * r);
            r = r * (1.0 - wTop) + wTop * rCap;
        }
        // 原高出海面的地面不被压到 64 以下：海平面下的空气由底盘灌海水，内陆会出一块块"海水洼地"（实测负起伏 −20 把 76 压到 56）
        if (h >= 64) r = Math.max(r, 64 - h);
        return h + WaterMask.relief(x, z, h, r, riverFade, creekDist) + dk;   // 0115 近水渐隐/保护集中到 WaterMask（规则与沿革见该类）
    }

    // ===== 0082 火山口 =====

    /** 火山口约束之前的最终面（火山口液面按它的口沿算——原按侵蚀前原地形算，侵蚀后实际地面低 ~20 格，口沿保护把整圈垫成平台）。 */
    static double finalNoCrater(double x, double z) {
        double result = Drainage.carve(x, z, baseFinal(x, z));   // 0130：统一水道刻槽阶段
        result = Ponds.carve(x, z, result);                      // 0080p：小湖层在小溪之后（选址用刻溪后的面）
        return withRelief(x, z, result);                         // 0081a：起伏层最后叠（水体全按无起伏面算）
    }

    private static java.util.concurrent.ConcurrentHashMap<Long, Double> craterCache() {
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
        return s.map;
    }

    /**
     * 火山口信息 {液面, 岩浆(1)/水(0), 到中心距离 / 火山口半径}：在火山口 1.35 倍半径内才有，否则 null。
     * 液面 = 火山口外缘（1.15 倍口半径）一圈 24 点最终面（不含火山口约束）最低处 − 2（按火山的规范中心算，每座缓存——确定性、口内一个平液面）。
     * 液面 &lt;66（贴近/低于海面，老火山沉成海山）或老火山口被相邻年轻火山盖住（中心处本锥占比 &lt;0.45；活火山不判）→ 不算火山口。
     */
    public static double[] crater(double x, double z) {
        double[] vo = com.wegener.terrain.macro.MacroTerrain.volcanoAt(x, z);
        if (vo == null) return null;
        if (vo.length > 7 && vo[7] == 2) return calderaLake(x, z, vo);
        int j = (int) vo[4];
        long vk = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
        double rc = com.wegener.terrain.macro.MacroTerrain.craterRadius(vk, j) * vo[2];
        if (rc <= 0) return null;
        double d = Math.hypot(x - vo[0], z - vo[1]);
        if (d >= 1.85 * rc) return null;
        rc *= com.wegener.terrain.macro.MacroTerrain.craterShape(vk, j, Math.atan2(z - vo[1], x - vo[0]));   // 不规则轮廓（同地形）
        if (d >= 1.35 * rc) return null;
        var cache = craterCache();
        long key = vk * 31 + j + (long) vo[7] * 7;
        Double lv = cache.get(key);
        if (lv == null) {
            lv = Double.NaN;
            if (j == 0 || com.wegener.terrain.macro.MacroTerrain.volcanoShare(vo) >= 0.45) {
                boolean breached = j >= 1 && com.wegener.hydro.MacroHydro.isRiverWetColumn(vo[0], vo[1]);
                double mn = Double.MAX_VALUE;
                double maxRimDrop = 0.0;
                double rc0 = com.wegener.terrain.macro.MacroTerrain.craterRadius(vk, j) * vo[2];
                if (!breached) {
                    for (int k = 0; k < 36; k++) {
                        double a = k * Math.PI / 18, rr = 1.15 * rc0 * com.wegener.terrain.macro.MacroTerrain.craterShape(vk, j, a);
                        double rx = vo[0] + rr * Math.cos(a), rz = vo[1] + rr * Math.sin(a);
                        double fhR = CoastalDynamics.apply(rx, rz, finalNoCrater(rx, rz));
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
                    double fhC = CoastalDynamics.apply(vo[0], vo[1], finalNoCrater(vo[0], vo[1]));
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
        if (lv.isNaN()) return null;
        return new double[] {lv, j == 0 ? 1 : 0, d / rc};
    }

    /**
     * 0090 黄石型破火山口湖：{液面, 0（水）, 归一距离 re, 2（破火山口）}。只淹盆底低处（黄石湖只占破火山口一部分），
     * 不按火山口"口沿最低 − 2"把整个破火山口灌满；0098 液面按盆底高度第 18 百分位定（见下）。
     */
    static double[] calderaLake(double x, double z, double[] vo) {
        double[] ca = com.wegener.terrain.macro.MacroTerrain.calderaAt(x, z);
        if (ca == null || ca[1] >= 1.35) return null;
        var cache = craterCache();
        long vk = com.wegener.terrain.macro.MacroTerrain.volcanoKey(vo);
        long key = vk * 31 + 2 * 7 + 1;
        Double lv = cache.get(key);
        if (lv == null) {
            // 0098 湖面按盆底高度分布定：极坐标 24 向 × 0.1–0.8 倍口径 8 圈 + 中心，取第 18 百分位 + 1（覆盖盆底 ~20%）。
            // 原"最低点 + 4.5"按盆底起伏不同覆盖 2%–79%（15 个破火山口实测）：有的只剩一个小水坑。上限：外溢口（各方向口沿脊的最低者）− 2，不外溢
            double rc = com.wegener.terrain.macro.MacroTerrain.CAL_RC * vo[2];
            double[] hs = new double[48 * 8 + 1];
            int n = 0;
            hs[n++] = finalNoCrater(vo[0], vo[1]);
            double rim = Double.MAX_VALUE;
            for (int k = 0; k < 48; k++) {   // 0110 48 向（火山口湖型灌到外溢口附近，窄缺口不能漏采）
                double a = k * Math.PI / 24;
                double shp = 1 + 0.6 * (com.wegener.terrain.macro.MacroTerrain.craterShape(vk, 0, a) - 1);
                for (int f = 1; f <= 8; f++) {
                    double r = 0.1 * f * rc * shp;
                    hs[n++] = finalNoCrater(vo[0] + r * Math.cos(a), vo[1] + r * Math.sin(a));
                }
                double crest = -Double.MAX_VALUE;   // 本方向的口沿脊：0.9–1.25 倍口径内最高处
                for (double f = 0.9; f <= 1.251; f += 0.05) crest = Math.max(crest, finalNoCrater(vo[0] + f * rc * shp * Math.cos(a), vo[1] + f * rc * shp * Math.sin(a)));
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
        return new double[] {lv, 0, ca[1], 2};
    }

    /**
     * 火山口约束：只保证口沿（rc–1.35 rc）不低于液面 +1.5，且在 [1.12, 1.35] 平滑渐变回自然地形，消除口沿外阶跃。
     */
    static double withCrater(double x, double z, double h) {
        double[] c = crater(x, z);
        if (c == null) return h;
        double lv = c[0], q = c[2];
        if (c.length > 3) return h;   // 0090 破火山口：湖只淹盆底低处，不改地形（口沿远高于湖面）
        if (q < 0.8) return Math.min(h, (lv - 2) + (h - (lv - 2)) * sstep(0.4, 0.8, q));
        if (q < 1.0) return h;
        double collarW = 1.0 - sstep(1.12, 1.35, q);
        return h + Math.max(0.0, (lv + 1.5) - h) * collarW;
    }

    /** 火山口液体顶 y（含）与类型：{顶, 岩浆(1)/水(0)}；不在口内或地面不低于液面 → null。 */
    public static int[] craterFluid(double x, double z) {
        double[] c = crater(x, z);
        if (c == null || c[2] >= 1) return null;
        if (c[0] < 66) return null;   // 液面贴近/低于海面：口内交给海水（底盘默认流体先灌），不在海水上铺岩浆
        int t = (int) Math.ceil(c[0]) - 1;
        if (t < (int) Math.ceil(finalHeight(x, z))) return null;
        return new int[] {t, (int) c[1]};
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

    /** 干盐湖盆心封闭浅卤水镜面水位（无或地面高于水面返回 NaN）。 */
    public static double saltPlayaWater(double x, double z) {
        return SaltPlayas.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判干盐湖浅卤水水位。 */
    public static double saltPlayaWater(double x, double z, double finalBed) {
        return SaltPlayas.water(x, z, finalBed);
    }

    /** 封闭高山冰斗湖水位（无或地面高于水面返回 NaN）。 */
    public static double glacialTarnWater(double x, double z) {
        return GlacialCirques.water(x, z, finalHeight(x, z));
    }

    /** 以已知最终地面判封闭高山冰斗湖水位。 */
    public static double glacialTarnWater(double x, double z, double finalBed) {
        return GlacialCirques.water(x, z, finalBed);
    }

    /** 干盐湖盐滩状态透传，无则返回 null。 */
    public static double[] saltPlayaInfo(double x, double z) {
        return SaltPlayas.infoAt(x, z);
    }

    /** 热带珊瑚环礁状态透传，无则返回 null。 */
    public static double[] coralAtollInfo(double x, double z) {
        return CoralAtolls.infoAt(x, z);
    }

    /** 高山冰斗状态透传，无则返回 null。 */
    public static double[] glacialCirqueInfo(double x, double z) {
        return GlacialCirques.infoAt(x, z);
    }

    /** 构建只读地质勘探与地貌简报（纯 Java 离线可测，供 {@code /wegener info} 复用）。 */
    public static String geologyInfoReport(int x, int z) {
        double hFinal = finalHeight(x, z);
        double[] tg = com.wegener.terrain.macro.MacroTerrain.geology(x, z);
        double[] g = com.wegener.terrain.Geology.at(x, z);
        double temp = com.wegener.climate.MacroClimate.temperature(x, z);
        double precip = com.wegener.climate.MacroClimate.precipitation(x, z);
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
        if (com.wegener.terrain.Geology.provinceScore("kimberlite", x, z) >= 0.62) ores.add("金伯利岩钻石");
        else if (com.wegener.terrain.Geology.provinceScore("craton", x, z) >= 0.42) ores.add("克拉通深层钻石/金/条带铁");
        if (com.wegener.terrain.Geology.provinceScore("collision_suture", x, z) >= 0.26) ores.add("缝合带绿宝石");
        if (com.wegener.terrain.Geology.provinceScore("volcanic", x, z) >= 0.32) ores.add("火山斑岩铜/金矿");
        if (com.wegener.terrain.Geology.provinceScore("orogenic_copper", x, z) >= 0.20) ores.add("造山带热液铜");
        if (com.wegener.terrain.Geology.provinceScore("ridge_vms", x, z) >= 0.32) ores.add("洋脊/岛弧VMS铜金红石");
        else if (com.wegener.terrain.Geology.provinceScore("hydrothermal_active", x, z) >= 0.20) ores.add("活跃热液红石/紫水晶");
        if (com.wegener.terrain.Geology.provinceScore("carbonate_contact", x, z) >= 0.14) ores.add("夕卡岩青金石");
        else if (com.wegener.terrain.Geology.provinceScore("carbonate", x, z) >= 0.28) ores.add("灰岩青金石");
        if (com.wegener.terrain.Geology.provinceScore("sedimentary", x, z) >= 0.36) ores.add("沉积盆地煤/铁矿");
        if (com.wegener.terrain.Geology.provinceScore("peat_shallow", x, z) >= 0.36) ores.add("浅泥炭煤");
        if (com.wegener.terrain.Geology.provinceScore("continental_bg", x, z) >= 0.50) ores.add("陆壳背景基础矿");

        java.util.List<String> features = new java.util.ArrayList<>();
        if (com.wegener.terrain.macro.MacroTerrain.inActiveVolcanoCore(x, z)) features.add("活火山岩浆通道核心");
        if (com.wegener.terrain.macro.MacroTerrain.calderaAt(x, z) != null) features.add("破火山口地热系统");
        if (saltPlayaInfo(x, z) != null) features.add("干盐湖盐滩(Playa)");
        double erg = com.wegener.terrain.Relief.aridErgFactor(x, z);
        if (erg >= 0.5) features.add("风成沙海沙丘");
        else if (erg >= 0.0) features.add("戈壁砾漠(Hamada)");
        if (coralAtollInfo(x, z) != null) features.add("热带珊瑚环礁");
        if (glacialCirqueInfo(x, z) != null) features.add("高山冰斗/终碛");
        if ((int) Math.round(tg[8]) == 2 && tg[7] <= 180.0 && hFinal < 38.0) features.add("洋中脊热液黑烟囱带");
        if (cave[2] >= -1) features.add("地下:深暗之域");
        else if (cave[0] == 1) features.add("地下:繁茂洞穴");
        else if (cave[0] == 2) features.add("地下:溶洞");

        return String.format(
            "[Wegener 地质勘探 @ (%d, %d)] 高程=%.1f 群系=%s | 构造=%s(板界距=%.0f, 地壳=%.2f) | 气候=%.1f°C 降水=%.2f 主导=%s%n"
                + "岩性[基底=%.2f 沉积=%.2f 碳酸盐=%.2f 褶皱=%.2f 火山=%.2f 缝合=%.2f] | 成矿潜力=[%s] | 地貌=[%s]",
            x, z, hFinal, zone.biomeKey, boundary, tg[7], tg[6], temp, precip, windDir,
            g[com.wegener.terrain.Geology.BASEMENT], g[com.wegener.terrain.Geology.SED],
            g[com.wegener.terrain.Geology.CARBONATE], g[com.wegener.terrain.Geology.FOLDBELT],
            g[com.wegener.terrain.Geology.VOLC], g[com.wegener.terrain.Geology.SUTURE],
            ores.isEmpty() ? "一般基岩背景" : String.join(" / ", ores),
            features.isEmpty() ? "常规地貌" : String.join(", ", features));
    }

    /** 牛轭湖生态提示（0=无，1=湖水主槽，2=老年牛轭沼泽浅滩或两端淤塞古河道凹槽），供群系与地表使用。 */
    public static int oxbowBiomeHint(double x, double z) {
        return Oxbows.biomeHint(x, z);
    }

    /** 0080p 渲染/探针：单元 (gx,gz)（256 格）的小湖 {cx, cz, r, level}。 */
    public static java.util.List<double[]> ponds(int gx, int gz) {
        return Ponds.list(gx, gz);
    }

    /** 0080j 渲染/探针：粗格 (cx,cz) 撒出的溪线，每条 {xs, zs}。 */
    public static java.util.List<double[][]> creekLines(int cx, int cz) {
        return Creeks.polylines(cx, cz);
    }

    static double preTalus(State st, double x, double z) {
        double dep = deposit(st, x, z, MacroHydro.finalHeight(x, z));
        double tec = com.wegener.terrain.Relief.tectonic(x, z, dep);
        if (tec < 0) {
            if (dep >= 64.0) tec = Math.max(tec, 64.0 - dep);
            if (MacroHydro.valleyNorm(x, z) < 1.0) {
                double[] cp = MacroHydro.channelProfile(x, z);
                if (cp != null && dep + tec < cp[2] + 0.8) {
                    tec = Math.min(0.0, Math.max(tec, cp[2] + 0.8 - dep));
                }
            }
        }
        return A3Dissection.apply(x, z, dep + tec);
    }

    static double compute(State st, double x, double z) {
        double h = preTalus(st, x, z);
        // 0062b：河谷壁不受 talus 钳制。0080g：原"±300 格探到水即整列跳过"是硬开关（相邻列一跳一不跳 → 6–7 格台阶），
        // 改为按河谷几何连续减弱：河谷内（≤0.6 倍谷宽）不做、0.6–1.0 倍谷宽渐变、谷外照常
        double vwt = MacroHydro.valleyWeight(x, z);
        if (vwt >= 1) return Math.min(h, mouthCap(st, x, z, h));
        // 0065：撤第二轮迭代（0062b 的递归轮）——邻域网是密度热路径大头（116µs/列）；talus裙门禁下限 30% 余量重标定
        // 0066：原 `round<1` 单圈 + 恒真三元的写法已摊平（另一半是死分支）
        double lift = 0, drop = 0;
        for (int i = 0; i < 4; i++) {
            double hn = talusRef(st, x + TALUS_DX[i], z + TALUS_DZ[i]);
            double maxDrop = hn - BASE * TALUS_SLOPE;
            if (h < maxDrop && hn > h) {
                lift = Math.max(lift, Math.min(Math.min(maxDrop - h, hn - h), TALUS_MAX_LIFT));
            }
            double minRise = hn + BASE * TALUS_SLOPE;
            if (h > minRise && hn < h) {
                drop = Math.max(drop, Math.min(Math.min(h - minRise, h - hn), TALUS_MAX_LIFT));
            }
        }
        h += lift * (1 - vwt);
        if (drop > 0.0 && h < 210.0) {
            double[] g = com.wegener.terrain.Geology.at(x, z);
            double softRetreat = sstep(0.45, 0.85, g[com.wegener.terrain.Geology.SOFT])
                * (1.0 - sstep(0.25, 0.55, g[com.wegener.terrain.Geology.BASEMENT]))
                * (1.0 - sstep(160.0, 210.0, h));
            if (softRetreat > 1e-4) {
                double cut = 0.38 * drop * softRetreat * (1 - vwt);
                double nh = h - cut;
                h = (h >= 64.0 && nh < 64.0) ? 64.0 : nh;
            }
        }
        return Math.min(h, mouthCap(st, x, z, h));
    }

    /**
     * 0089 河口展宽水道（喇叭口内、沙洲岛外）的地面上限 61.95（顶层实心 ≤ y61，y62 有海水），否则 +∞。
     * 在碎屑坡之后再压一次：扇面只在低于扇面处刻水道、碎屑坡又会把紧贴原河岸的展宽水道边缘垫出水面——两者都在展宽水道中间留下
     * 原河岸成 1–2 格宽的干条（实测 2115 河口干条 416 → 1267 → 1856）。
     */
    static double mouthCap(State st, double x, double z, double h) {
        if (h <= 61.80 || h > 63.6) return Double.POSITIVE_INFINITY;
        double[] prof = MacroHydro.channelGeom(x, z);
        if (prof == null || prof[4] > 0.5 || prof[2] > 63.1) return Double.POSITIVE_INFINITY;
        for (double[] mo : fansNear(st, (int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0))) {
            double u = fanU(mo, x, z);
            if (u >= 1.3) continue;
            double hw = Math.max(1.5, prof[1]) * (1 + 1.5 * sstep(0.35, 1.1, u));
            double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4])) * sstep(0.72, 0.85, u) * (1 - sstep(1.08, 1.22, u));
            if (barW > 1.0 && prof[0] < barW) return Double.POSITIVE_INFINITY;   // 沙洲岛
            if (prof[0] <= hw) return 61.80;
        }
        return Double.POSITIVE_INFINITY;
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

    /** 上游构造产沙供源系数 ∈ [0.65, 1.40]（抬升 × 可蚀性 U × K，复用辫状河同源地质量）。 */
    private static double sedimentSupplyScale(double x, double z, double upX, double upZ) {
        double[] gl = com.wegener.terrain.Relief.geology(x, z);
        double sup = Math.max(0.0, gl[10] - 10.0) * gl[11];
        if (!Double.isNaN(upX)) {
            double[] gu = com.wegener.terrain.Relief.geology(upX, upZ);
            sup = Math.max(sup, 0.9 * Math.max(0.0, gu[10] - 10.0) * gu[11]);
        }
        return 0.65 + 0.75 * sstep(4.0, 42.0, sup);
    }

    /** 0080w 影响粗格 (cx,cz) 的三角洲扇（5×5 河格的真实入海点，按扇的外接范围过滤）：{入海点 x, z, 流向 dx, dz, 流量, 供沙系数}。按格缓存。 */
    static java.util.List<double[]> fansNear(State st, int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        java.util.List<double[]> v = st.fans.get(k);
        if (v != null) return v;
        v = new java.util.ArrayList<>();
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] mo = MacroHydro.mouthAt(ax, az);
                if (mo == null || mo[4] < MFAN_Q) continue;
                double reach = 1.8 * 1.25 * 1.15 * MAX_SED_SCALE * (MFAN_R0 + MFAN_RQ * Math.sqrt(mo[4]));   // 前缘斜坡 u<1.8 × 椭圆长轴 × 起伏 × 最大供沙系数
                double nx = Math.max(cx * 512.0, Math.min(cx * 512.0 + 512, mo[0])), nz = Math.max(cz * 512.0, Math.min(cz * 512.0 + 512, mo[1]));
                if (Math.hypot(nx - mo[0], nz - mo[1]) < reach) {
                    double scale = sedimentSupplyScale(mo[0], mo[1], mo[0] - mo[2] * 512.0, mo[1] - mo[3] * 512.0);
                    v.add(new double[]{mo[0], mo[1], mo[2], mo[3], mo[4], scale});
                }
            }
        }
        if (st.fans.size() > 48_000) st.fans.clear();
        java.util.List<double[]> prev = st.fans.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    /** 三角洲扇的椭圆半径比 u（<1 = 扇面内，1 = 扇缘），同 deposit() 的扇形。 */
    static double fanU(double[] mo, double x, double z) {
        double fx = x - mo[0], fz = z - mo[1];
        double scale = mo.length > 5 ? mo[5] : 1.0;
        double fr = (MFAN_R0 + MFAN_RQ * Math.sqrt(mo[4])) * scale;
        double al = fx * mo[2] + fz * mo[3], ac = -fx * mo[3] + fz * mo[2];
        double ang = Math.atan2(ac, al);
        double lobe = 1 + 0.10 * Math.cos(3 * ang + mo[0] * 0.01) + 0.05 * Math.cos(5 * ang + mo[1] * 0.013);
        return Math.hypot(al / (1.25 * fr), ac / (0.9 * fr)) / lobe;
    }

    /** 返回覆盖 {@code (x, z)} 处最近的非三角洲冲积扇 {@code {u, apexLevel, rFan}}（{@code u = d / rFan < 1.20}），否则 {@code null}。 */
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
            double rFan = Math.max(1.0, dc[3]);
            double u = Math.hypot(x - dc[0], z - dc[1]) / rFan;
            if (u < bestU) {
                bestU = u;
                bestApex = dc[4];
                bestR = dc[3];
                found = true;
            }
        }
        return found ? new double[]{bestU, bestApex, bestR} : null;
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
            if (prof != null && prof[4] < 0.5) {
                double hw = Math.max(1.5, prof[1]) * (1 + 1.5 * sstep(0.35, 1.1, u));
                double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4]))
                    * sstep(0.72, 0.85, u) * (1 - sstep(1.08, 1.22, u));
                if (!(barW > 2.5 && prof[0] < barW - 2.0) && prof[0] <= hw + buf) return true;
            }
            if (mo[4] >= 12.0 && u > 0.10 && u < 1.16) {
                double[] vn = deltaTidalNoise(s, x, z, mo[4]);
                double b1 = 0.145 + 0.031 * buf;
                double b2 = 0.130 + 0.042 * Math.min(buf, 3.0);
                if (vn[0] < b1 || (mo[4] >= 26.0 && vn[1] < b2)) return true;
            }
        }
        return false;
    }

    private static final double[][] NO_DEP_CELLS = new double[0][];

    /** 0132 粗格 5×5 窗（外环仅采可跨越 512 格边界的 effR > 512 河口/扇顶）有效三角洲/冲积扇描述符 {ax*512+256, az*512+256, rDelta, rFan, lvlC, deltaW, fanSlope, fanLip}。 */
    private static double[][] depCellsNear(State st, int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        double[][] v = st.depCells.get(k);
        if (v != null) return v;
        java.util.List<double[]> list = null;
        double cellMinX = cx * 512.0, cellMaxX = cellMinX + 512.0;
        double cellMinZ = cz * 512.0, cellMaxZ = cellMinZ + 512.0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean outer = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                int ax = cx + dx, az = cz + dz;
                double cxp = ax * 512.0 + 256.0, czp = az * 512.0 + 256.0;
                double boxD = 0.0;
                if (outer) {
                    if (MacroHydro.isSeaOrLakeCell(cxp, czp)) continue;
                    double bx = Math.max(0.0, Math.max(cellMinX - cxp, cxp - cellMaxX));
                    double bz = Math.max(0.0, Math.max(cellMinZ - czp, czp - cellMaxZ));
                    boxD = Math.hypot(bx, bz);
                    double qOuter = MacroHydro.cellQ(ax, az);
                    if (qOuter <= 0.0) continue;
                    double sqOuter = Math.sqrt(qOuter);
                    if (MAX_SED_SCALE * Math.max(DELTA_R0 + DELTA_RQ * sqOuter, FAN_R0 + FAN_RQ * sqOuter) <= boxD) continue;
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
                    double maxEffR = MAX_SED_SCALE * (!Double.isNaN(deltaW) ? rDelta : rFan);
                    if (maxEffR <= 512.0 || boxD >= maxEffR) continue;
                }
                double dUp = Double.NaN, bestUpX = Double.NaN, bestUpZ = Double.NaN;
                for (int u = 0; u < 8; u++) {
                    int ux = ax + NB8[u][0], uz = az + NB8[u][1];
                    int ud = MacroHydro.cellDir(ux * 512 + 256, uz * 512 + 256);
                    if (ud < 0 || ux + NB8[ud][0] != ax || uz + NB8[ud][1] != az) continue;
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
                if (Double.isNaN(deltaW)) {
                    double lvlN = dn[3] > 0.5 && !Double.isNaN(dn[2]) ? dn[2] : Double.NaN;
                    if (Double.isNaN(lvlN) || lvlC - lvlN < -1.0) continue;
                    if (Double.isNaN(dUp) || dUp < FAN_STEEP) continue;
                    if (lvlC - lvlN > Math.max(2.0, dUp / 5.0)) continue;
                    slope = Math.min(FAN_SLOPE_MAX, Math.max(FAN_SLOPE_MIN, dUp / 512.0 * FAN_SLOPE_FRAC));
                }
                double sedScale = sedimentSupplyScale(cxp, czp, bestUpX, bestUpZ);
                rDelta *= sedScale;
                rFan *= sedScale;
                if (outer) {
                    double effR = !Double.isNaN(deltaW) ? rDelta : rFan;
                    if (effR <= 512.0 || boxD >= effR) continue;
                }
                double fanLipEff = FAN_LIP * (0.75 + 0.35 * ((sedScale - 0.65) / 0.75));
                if (list == null) list = new java.util.ArrayList<>(2);
                list.add(new double[]{cxp, czp, rDelta, rFan, lvlC, deltaW, slope, fanLipEff});
            }
        }
        v = list == null ? NO_DEP_CELLS : list.toArray(new double[0][]);
        if (st.depCells.size() > 48_000) st.depCells.clear();
        double[][] prev = st.depCells.putIfAbsent(k, v);
        return prev != null ? prev : v;
    }

    static double deposit(State st, double x, double z, double h3) {
        final double h3Orig = h3;
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        double[][] deps = depCellsNear(st, cx, cz);
        java.util.List<double[]> fans = h3 < 63.0 + MFAN_TOP ? fansNear(st, cx, cz) : java.util.Collections.emptyList();
        if (deps.length == 0 && fans.isEmpty()) return h3;
        double[] prof = MacroHydro.channelGeom(x, z);
        boolean inThread = prof != null && prof[4] < 0.5 && prof[0] <= prof[1] + 1;
        // 河槽线在 61.5..62.5 格处平滑收起（替代 h3 >= 62.0 硬截断），消除河口中央拦门沙与滨海冲积扇台阶
        double threadFade = inThread ? (1.0 - sstep(61.5, 62.5, h3Orig)) : 1.0;
        if (threadFade <= 0.0) return h3;
        // 0080u 三角洲扇：流量 ≥ MFAN_Q 的入海河，以真实入海点为心堆一片略高于海面的扇形低地，河槽线只在扇出水处刻成穿扇水道。
        for (double[] mo : fans) {
                double scale = mo.length > 5 ? mo[5] : 1.0;
                double fr = (MFAN_R0 + MFAN_RQ * Math.sqrt(mo[4])) * scale;
                double u = fanU(mo, x, z);
                if (u >= 1.8) continue;
                double land = u < 1 ? 63.0 - 1 + (MFAN_TOP + 1) * (1 - u * u) : 63.0 - 1 - (u - 1) * 0.4 * fr;
                // 自查修复：扇前缘 u ∈ [1.25, 1.8] 平滑归零，防止 u=1.8 硬截断在海床深水区切出十几格高的垂直水下断崖
                double fdep = (1 - sstep(32, 48, 63.0 - h3Orig)) * (1 - sstep(1.25, 1.8, u)) * threadFade;
                if (land > h3) {
                    double nh = h3 + (land - h3) * fdep;
                    if (prof != null && prof[4] < 0.5 && u < 1.3) {
                        double hw0 = Math.max(1.5, prof[1]), d = prof[0];
                        double flare = 1 + 1.5 * sstep(0.35, 1.1, u);
                        double hw = hw0 * flare;
                        double depth = (1.2 + 0.15 * Math.sqrt(mo[4])) * (1 - sstep(0.7, 1.25, u)) / Math.sqrt(flare);   // 中线水深：扇前缘渐浅
                        double rb = 1.45 * hw + 1.5;                                                   // 岸坡外缘：水边线约在 hw
                        double bed = 63.0 - depth + (depth + 1.2) * Math.min(1, (d / rb) * (d / rb));   // 碟形：中线最深，向两岸抛物线抬升
                        double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4]))
                            * sstep(0.72, 0.85, u) * (1 - sstep(1.08, 1.22, u));
                        double levee = 0.6 * Math.exp(-Math.pow((d - 1.4 * hw - 1) / (0.7 * hw + 1.5), 2)) * (1 - sstep(0.15, 0.35, u));
                        double sideBed = Math.min(nh + levee * fdep, bed);
                        if (barW > 1.0 && d < barW) {
                            double t = d / barW;
                            double barFrac = (1 - t * t) * sstep(1.0, 2.5, barW) * fdep;
                            nh = sideBed + Math.max(0.0, 63.3 - sideBed) * barFrac;
                        } else {
                            if (d <= hw) bed = Math.min(bed, 61.80);
                            nh = Math.min(nh + levee * fdep, bed);
                        }
                        if (d > rb && nh > 61.35 && mo[4] >= 12.0 && u < 1.16) {
                            double tf = deltaTidalFactor(x, z, mo, u);
                            if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                        }
                    } else if (nh > 61.35 && mo[4] >= 12.0 && u < 1.16) {
                        double tf = deltaTidalFactor(x, z, mo, u);
                        if (tf > 0) nh = Math.min(nh, nh + (61.35 - nh) * tf);
                    }
                    h3 = nh;
                }
            }
        for (double[] dc : deps) {
            double d = Math.hypot(x - dc[0], z - dc[1]);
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
            if (d <= rFan && h3 > 61.0 && h3 < lvlC + fanLip - FAN_SLOPE_MIN * d
                && Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) {
                double coastalFan = sstep(61.0, 62.5, h3);
                double chRamp = (prof != null && prof[4] < 0.5) ? sstep(prof[1] + 1.0, prof[1] + 15.0, prof[0]) : 1.0;
                double surf = lvlC + fanLip - slope * d;
                if (chRamp > 0.0 && coastalFan > 0.0 && surf > h3) {
                    h3 += (Math.min(surf, lvlC + fanLip) - h3) * (1.0 - sstep(0.7 * rFan, rFan, d)) * chRamp * coastalFan * threadFade;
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
