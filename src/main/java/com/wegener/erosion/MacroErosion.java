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

    public static void bindSeed(long seed) {
        COLS.clear();
        BCOLS.clear();
        FANS.clear();   // 0080w
        DEP_CELLS.clear();
        Creeks.bindSeed(seed);   // 0080j 小溪层
        Ponds.bindSeed(seed);    // 0080p 小湖层
        Oxbows.bindSeed(seed);   // 0106 牛轭湖
        TALUS_NODES.clear();
        tmemoGen++;
        A3Dissection.bindSeed(seed);   // 0074：解剖层缓存随种子失效（P6）
    }

    // 列级缓存：密度函数对同一列的 16+ 个 y 采样重复调（x,z 相同）——单条缓存消 94%
    private static final java.util.concurrent.ConcurrentHashMap<Long, double[]> COLS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int COL_CACHE_MAX = 200_000;
    private static final java.util.concurrent.ConcurrentHashMap<Long, double[]> BCOLS = new java.util.concurrent.ConcurrentHashMap<>();   // 0080j 刻溪前

    static final double TOP_SOFT = 440, TOP_MAX = 450;

    /** 最终地形高程（密度函数用）：河槽面 + 碎屑坡（两轮迭代递归垫高，列级缓存）− A3 解剖层（0074）。 */
    public static double finalHeight(double x, double z) {
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));   // 0.25 格量化列缓存（0066 修正注释）
        double[] cached = COLS.get(k);
        if (cached != null) return cached[0];
        double result = withCrater(x, z, finalNoCrater(x, z));   // 0082：火山口（液面以下的口内、液面以上的口沿）
        result = Oxbows.carve(x, z, result);   // 0106 牛轭湖（最后叠加；水位按叠加前的面定）
        // 0087 最终地形软上限 450（用户指示）：宏观面已在 400 起软钳，起伏层/峰群在其后叠加，实测种子 42 到 458
        if (result > TOP_SOFT) result = TOP_SOFT + (TOP_MAX - TOP_SOFT) * Math.tanh((result - TOP_SOFT) / (TOP_MAX - TOP_SOFT));
        if (COLS.size() > COL_CACHE_MAX) COLS.clear();
        COLS.put(k, new double[]{result});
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
        double[] rp = com.wegener.terrain.Relief.parts(x, z, h);
        if (rp[0] == 0 && rp[1] == 0 && rp[2] == 0) return h;
        // 0083 谷—岭：离最近水道（河谷边缘 / 溪槽边）越远越高，1 − e^(−d/70) 饱和到谷—岭幅度——水道是谷底、分水岭是山脊；随机起伏降到六成作细节
        // 距离只用溪/干沟（按外扩包围盒算，封顶 DRAIN_MAX，距离场连续）。0084：原也用"到河谷边缘的距离"——河段只在谷内（归一距离 &lt;1）查得到，
        // 谷外即"无河段"，距离从 0 跳到封顶，谷—岭高度在谷边缘跳变（出生点南 (1670,1821) 一格 20 格的墙，叠了断层崖）。河谷本有刻出的谷坡
        double dmin = rp[2] == 0 ? 0 : Creeks.edgeDistance(x, z, DRAIN_MAX);
        double r = 0.6 * rp[0] + rp[1] + rp[2] * (1 - Math.exp(-dmin / DRAIN_L));
        // 原高出海面的地面不被压到 64 以下：海平面下的空气由底盘灌海水，内陆会出一块块"海水洼地"（实测负起伏 −20 把 76 压到 56）
        if (h >= 64) r = Math.max(r, 64 - h);
        return h + WaterMask.relief(x, z, h, r);   // 0115 近水渐隐/保护集中到 WaterMask（规则与沿革见该类）
    }

    // ===== 0082 火山口 =====

    /** 火山口约束之前的最终面（火山口液面按它的口沿算——原按侵蚀前原地形算，侵蚀后实际地面低 ~20 格，口沿保护把整圈垫成平台）。 */
    static double finalNoCrater(double x, double z) {
        double result = Drainage.carve(x, z, baseFinal(x, z));   // 0130：统一水道刻槽阶段
        result = Ponds.carve(x, z, result);                      // 0080p：小湖层在小溪之后（选址用刻溪后的面）
        return withRelief(x, z, result);                         // 0081a：起伏层最后叠（水体全按无起伏面算）
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, Double> CRATER_LV = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long craterSeed = Long.MIN_VALUE;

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
        double rc = com.wegener.terrain.macro.MacroTerrain.craterRadius((long) vo[6], j) * vo[2];
        if (rc <= 0) return null;
        double d = Math.hypot(x - vo[0], z - vo[1]);
        if (d >= 1.6 * rc) return null;
        rc *= com.wegener.terrain.macro.MacroTerrain.craterShape((long) vo[6], j, Math.atan2(z - vo[1], x - vo[0]));   // 不规则轮廓（同地形）
        if (d >= 1.35 * rc) return null;
        long s = com.wegener.climate.MacroClimate.seed();
        if (craterSeed != s) { CRATER_LV.clear(); craterSeed = s; }
        long key = ((long) vo[6]) * 31 + j + (long) vo[7] * 7;
        Double lv = CRATER_LV.get(key);
        if (lv == null) {
            lv = Double.NaN;
            if (j == 0 || com.wegener.terrain.macro.MacroTerrain.volcanoShare(vo) >= 0.45) {
                double mn = Double.MAX_VALUE;
                double rc0 = com.wegener.terrain.macro.MacroTerrain.craterRadius((long) vo[6], j) * vo[2];
                for (int k = 0; k < 36; k++) {
                    double a = k * Math.PI / 18, rr = 1.15 * rc0 * com.wegener.terrain.macro.MacroTerrain.craterShape((long) vo[6], j, a);
                    mn = Math.min(mn, finalNoCrater(vo[0] + rr * Math.cos(a), vo[1] + rr * Math.sin(a)));
                }
                double l = Math.floor(mn - 2) + 0.5;   // 半格：水顶/岩浆顶整格落在液面下
                if (l >= 66) lv = l;
            }
            CRATER_LV.put(key, lv);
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
        long s = com.wegener.climate.MacroClimate.seed();
        if (craterSeed != s) { CRATER_LV.clear(); craterSeed = s; }
        long key = ((long) vo[6]) * 31 + 2 * 7 + 1;
        Double lv = CRATER_LV.get(key);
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
                double shp = 1 + 0.6 * (com.wegener.terrain.macro.MacroTerrain.craterShape((long) vo[6], 0, a) - 1);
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
            CRATER_LV.put(key, lv);
        }
        if (lv.isNaN()) return null;
        return new double[] {lv, 0, ca[1], 2};
    }

    /**
     * 火山口约束：只保证口沿（rc–1.35 rc）不低于液面 +1.5——液体不外溢。0085：去掉"口内一律压到液面下 1 格以下（碗形）"——
     * 它把内壁在液面以上的部分全削平，内壁成口沿处一圈绝壁（用户"火山口里面都是陡壁"）；液体只灌口内低于液面处，内壁保留自然坡度/台阶。
     */
    static double withCrater(double x, double z, double h) {
        double[] c = crater(x, z);
        if (c == null) return h;
        double lv = c[0], q = c[2];
        if (c.length > 3) return h;   // 0090 破火山口：湖只淹盆底低处，不改地形（口沿远高于湖面）
        // 口底中央保证在液面下（0.4 倍口半径内压到液面下 2 格，0.4–0.8 平滑过渡回自然内壁）——口沿外一圈采样被缺口/沟谷拉低时，
        // 液面会低于口底成干火山口（实测活火山口底 130、液面 110.5）；过渡段连续，不在某个半径处切出陡壁
        if (q < 0.8) return Math.min(h, (lv - 2) + (h - (lv - 2)) * sstep(0.4, 0.8, q));
        if (q < 1) return h;
        return Math.max(h, lv + 1.5);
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

    static final double DRAIN_L = 70, DRAIN_MAX = 240;   // 0083 谷—岭 e 折距离 / 距离封顶（格）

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
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));
        double[] cached = BCOLS.get(k);
        if (cached != null) return cached[0];
        double result = A3Dissection.apply(x, z, compute(x, z));   // 0074：解剖层在 W4 面之后（两条 return 路径统一覆盖）
        if (BCOLS.size() > COL_CACHE_MAX) BCOLS.clear();
        BCOLS.put(k, new double[]{result});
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

    /** 0106 牛轭湖水面（湖内且地面低于水面），否则 NaN。 */
    public static double oxbowWater(double x, double z) {
        return Oxbows.water(x, z, finalHeight(x, z));
    }

    /** 0080p 渲染/探针：单元 (gx,gz)（256 格）的小湖 {cx, cz, r, level}。 */
    public static java.util.List<double[]> ponds(int gx, int gz) {
        return Ponds.list(gx, gz);
    }

    /** 0080j 渲染/探针：粗格 (cx,cz) 撒出的溪线，每条 {xs, zs}。 */
    public static java.util.List<double[][]> creekLines(int cx, int cz) {
        return Creeks.polylines(cx, cz);
    }

    static double compute(double x, double z) {
        double h = deposit(x, z, MacroHydro.finalHeight(x, z));
        // 0062b：河谷壁不受 talus 钳制。0080g：原"±300 格探到水即整列跳过"是硬开关（相邻列一跳一不跳 → 6–7 格台阶），
        // 改为按河谷几何连续减弱：河谷内（≤0.6 倍谷宽）不做、0.6–1.0 倍谷宽渐变、谷外照常
        double vwt = MacroHydro.valleyWeight(x, z);
        if (vwt >= 1) return Math.min(h, mouthCap(x, z, h));
        double[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // 0065：撤第二轮迭代（0062b 的递归轮）——邻域网是密度热路径大头（116µs/列）；talus裙门禁下限 30% 余量重标定
        // 0066：原 `round<1` 单圈 + 恒真三元的写法已摊平（另一半是死分支）
        double lift = 0;
        for (double[] d : dirs) {
            double hn = talusRef(x + d[0] * BASE, z + d[1] * BASE);
            double maxDrop = hn - BASE * TALUS_SLOPE;
            if (h < maxDrop && hn > h) {
                lift = Math.max(lift, Math.min(Math.min(maxDrop - h, hn - h), TALUS_MAX_LIFT));
            }
        }
        h += lift * (1 - vwt);
        return Math.min(h, mouthCap(x, z, h));
    }

    /**
     * 0089 河口展宽水道（喇叭口内、沙洲岛外）的地面上限 61.95（顶层实心 ≤ y61，y62 有海水），否则 +∞。
     * 在碎屑坡之后再压一次：扇面只在低于扇面处刻水道、碎屑坡又会把紧贴原河岸的展宽水道边缘垫出水面——两者都在展宽水道中间留下
     * 原河岸成 1–2 格宽的干条（实测 2115 河口干条 416 → 1267 → 1856）。
     */
    static double mouthCap(double x, double z, double h) {
        // 0090 只压"略高出海面"的残留岸（≤63.6）、且河面在海平面（≤63.1）处——原上限 66，扇外缘 u 1.2–1.3 上游河段（河面 64.9）的
        // 65 格岸地被压到 61.95，沿 u=1.3 与展宽半宽两条线夹出尖角水楔、边缘 3 格陡坎
        if (h <= 61.95 || h > 63.6) return Double.POSITIVE_INFINITY;
        double[] prof = MacroHydro.channelGeom(x, z);
        if (prof == null || prof[4] > 0.5 || prof[2] > 63.1) return Double.POSITIVE_INFINITY;
        for (double[] mo : fansNear((int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0))) {
            double u = fanU(mo, x, z);
            if (u >= 1.3) continue;
            double hw = Math.max(1.5, prof[1]) * (1 + 1.5 * sstep(0.35, 1.1, u));
            double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4])) * sstep(0.72, 0.85, u) * (1 - sstep(1.08, 1.22, u));
            if (barW > 1.0 && prof[0] < barW) return Double.POSITIVE_INFINITY;   // 沙洲岛
            if (prof[0] <= hw) return 61.95;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** 0080h：talus 邻点高度 = 水文面在 16 格网格上的双线性插值（网格值缓存）。
     *  talus 比的是 96 格基线上的大尺度坡度；原先每列 4 次逐点水文求值且相邻列互不复用，占冷区块地形求值的 ~40%（W5）。
     *  双线性连续，河谷内 talus 本就被 valleyWeight 压掉，插值误差落在平缓处。 */
    static double talusRef(double x, double z) {
        double u = x / TALUS_GRID, v = z / TALUS_GRID;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double tx = u - i, tz = v - j;
        TalusMemo m = talusMemo();
        double a = talusNode(m, i, j), b = talusNode(m, i + 1, j), c = talusNode(m, i, j + 1), d = talusNode(m, i + 1, j + 1);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    private static final class TalusMemo {
        final long[] k = new long[64];
        final double[] v = new double[64];
        long gen = -1;
    }
    private static final ThreadLocal<TalusMemo> TMEMO = ThreadLocal.withInitial(TalusMemo::new);
    private static volatile long tmemoGen = 0;

    private static TalusMemo talusMemo() {
        TalusMemo m = TMEMO.get();
        if (m.gen != tmemoGen) {
            java.util.Arrays.fill(m.k, Long.MIN_VALUE);
            m.gen = tmemoGen;
        }
        return m;
    }

    private static double talusNode(TalusMemo m, long i, long j) {
        long kk = (i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (((int) i) * 31 + (int) j) & 63;
        if (m.k[slot] == kk) return m.v[slot];
        long k = com.wegener.util.HashKeys.of(i, j);
        Double v = TALUS_NODES.get(k);
        double h;
        if (v != null) {
            h = v;
        } else {
            h = MacroHydro.finalHeight(i * TALUS_GRID, j * TALUS_GRID);
            if (TALUS_NODES.size() > 1 << 20) TALUS_NODES.clear();   // 纯函数缓存
            TALUS_NODES.put(k, h);
        }
        m.k[slot] = kk;
        m.v[slot] = h;
        return h;
    }

    static final double TALUS_GRID = 16;
    private static final java.util.concurrent.ConcurrentHashMap<Long, Double> TALUS_NODES = new java.util.concurrent.ConcurrentHashMap<>();

    /** 0064 沉积填方：冲积扇（出山口）+ 三角洲（河口水下楔）。只抬床（max），
     *  河槽条带内不填（穿扇单股河/河口深槽线），湖面内不填扇（水下归三角洲）。 */
    /** 0080w 影响粗格 (cx,cz) 的三角洲扇（5×5 河格的真实入海点，按扇的外接范围过滤）：{入海点 x, z, 流向 dx, dz, 流量}。按格缓存。 */
    static java.util.List<double[]> fansNear(int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        java.util.List<double[]> v = FANS.get(k);
        if (v != null) return v;
        v = new java.util.ArrayList<>();
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] mo = MacroHydro.mouthAt(ax, az);
                if (mo == null || mo[4] < MFAN_Q) continue;
                double reach = 1.8 * 1.25 * 1.15 * (MFAN_R0 + MFAN_RQ * Math.sqrt(mo[4]));   // 前缘斜坡 u<1.8 × 椭圆长轴 × 起伏
                double nx = Math.max(cx * 512.0, Math.min(cx * 512.0 + 512, mo[0])), nz = Math.max(cz * 512.0, Math.min(cz * 512.0 + 512, mo[1]));
                if (Math.hypot(nx - mo[0], nz - mo[1]) < reach) v.add(mo);
            }
        }
        if (FANS.size() > 200_000) FANS.clear();
        FANS.put(k, v);
        return v;
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, java.util.List<double[]>> FANS = new java.util.concurrent.ConcurrentHashMap<>();

    /** 三角洲扇的椭圆半径比 u（<1 = 扇面内，1 = 扇缘），同 deposit() 的扇形。 */
    static double fanU(double[] mo, double x, double z) {
        double fx = x - mo[0], fz = z - mo[1];
        double fr = MFAN_R0 + MFAN_RQ * Math.sqrt(mo[4]);
        double al = fx * mo[2] + fz * mo[3], ac = -fx * mo[3] + fz * mo[2];
        double ang = Math.atan2(ac, al);
        double lobe = 1 + 0.10 * Math.cos(3 * ang + mo[0] * 0.01) + 0.05 * Math.cos(5 * ang + mo[1] * 0.013);
        return Math.hypot(al / (1.25 * fr), ac / (0.9 * fr)) / lobe;
    }

    /** 0080y 列所在三角洲扇的最小 u（无扇 = +∞）——群系用（三角洲平原判湿地）。 */
    public static double deltaU(double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        for (double[] mo : fansNear((int) Math.floor(x / 512.0), (int) Math.floor(z / 512.0))) best = Math.min(best, fanU(mo, x, z));
        return best;
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, double[][]> DEP_CELLS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final double[][] NO_DEP_CELLS = new double[0][];

    /** 0132 粗格 3×3 窗内有效三角洲/冲积扇描述符 {ax*512+256, az*512+256, rDelta, rFan, lvlC, deltaW, fanSlope}（按粗格缓存，免逐列 9 次 cellInfo）。 */
    private static double[][] depCellsNear(int cx, int cz) {
        long k = com.wegener.util.HashKeys.of(cx, cz);
        double[][] v = DEP_CELLS.get(k);
        if (v != null) return v;
        java.util.List<double[]> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] c = MacroHydro.cellInfo(ax * 512 + 256, az * 512 + 256);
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
                double slope = Double.NaN;
                if (Double.isNaN(deltaW)) {
                    double lvlN = dn[3] > 0.5 && !Double.isNaN(dn[2]) ? dn[2] : Double.NaN;
                    if (Double.isNaN(lvlN) || lvlC - lvlN < -1.0) continue;
                    double dUp = Double.NaN;
                    for (int u = 0; u < 8; u++) {
                        double[] up = MacroHydro.cellInfo((ax + NB8[u][0]) * 512 + 256, (az + NB8[u][1]) * 512 + 256);
                        if (up[3] > 0.5 && up[0] >= 0
                            && (ax + NB8[u][0]) + NB8[(int) up[0]][0] == ax && (az + NB8[u][1]) + NB8[(int) up[0]][1] == az
                            && !Double.isNaN(up[2])) {
                            dUp = Math.max(Double.isNaN(dUp) ? -1e9 : dUp, up[2] - lvlC);
                        }
                    }
                    if (Double.isNaN(dUp) || dUp < FAN_STEEP) continue;
                    if (lvlC - lvlN > Math.max(2.0, dUp / 5.0)) continue;
                    slope = Math.min(FAN_SLOPE_MAX, Math.max(FAN_SLOPE_MIN, dUp / 512.0 * FAN_SLOPE_FRAC));
                }
                if (list == null) list = new java.util.ArrayList<>(2);
                list.add(new double[]{ax * 512 + 256, az * 512 + 256, rDelta, rFan, lvlC, deltaW, slope});
            }
        }
        v = list == null ? NO_DEP_CELLS : list.toArray(new double[0][]);
        if (DEP_CELLS.size() > 200_000) DEP_CELLS.clear();
        DEP_CELLS.put(k, v);
        return v;
    }

    static double deposit(double x, double z, double h3) {
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        double[][] deps = depCellsNear(cx, cz);
        java.util.List<double[]> fans = h3 < 63.0 + MFAN_TOP ? fansNear(cx, cz) : java.util.Collections.emptyList();
        if (deps.length == 0 && fans.isEmpty()) return h3;
        double[] prof = MacroHydro.channelGeom(x, z);
        boolean inThread = prof != null && prof[4] < 0.5 && prof[0] <= prof[1] + 1;
        // 河槽线不填（先出快路径——远离沉积体的列零扫描）。0080u：海里的河槽线只在三角洲扇内不填（汊道穿扇），
        // 扇外照常被水下楔填平——原一律不填，入海段在垫高的海床上留一条深沟，像海里还有条河
        if (inThread && h3 >= 62) return h3;
        // 0080u 三角洲扇：流量 ≥ MFAN_Q 的入海河，以真实入海点为心堆一片略高于海面的扇形低地，河槽线只在扇出水处刻成穿扇水道。
        // 用户"河流在河口对地形的作用似乎没有体现出来"：原三角洲陆地只给 q ≥ 30 的大河、只沿汊道 24 格内、水深 ≤3 格，水下楔又恒低于水面。
        // 0080w：扇按"影响本粗格的扇"清单算（fansNear，查 5×5 河格的真实入海点）——原在 3×3 河格循环里算，入海点所属河格离列一格以上时
        // 扇在 512 格粗格边界上被截成直边（用户"有的河口还是很锐利"；实测 z=4096/4608 两条横直边）
        for (double[] mo : fans) {
                double fr = MFAN_R0 + MFAN_RQ * Math.sqrt(mo[4]);
                // 0080v：沿流向拉长的椭圆（长 1.25R、宽 0.9R）+ 小幅花瓣起伏（原圆 + 0.22/0.12 谐波，外缘成尖瓣）
                double u = fanU(mo, x, z);
                if (u >= 1.8) continue;
                // 扇面：扇心高出水面 MFAN_TOP，椭圆外缘没入水下 1 格；外缘之外是水下前缘斜坡（每格降 ~0.4）缓缓没入深水。
                // 0080v：外形只由椭圆定（原"超过最大水深不堆"沿笔直等深线切出直边），只在极深处（35–45 格）停；
                // 0080w：不再只向海一侧堆——扇只抬高比扇面低的地方（海、被河谷刻到海平面下的溺谷），不垫高陆地（原"只向海"让溺谷把扇和陆地隔开）
                double land = u < 1 ? 63.0 - 1 + (MFAN_TOP + 1) * (1 - u * u) : 63.0 - 1 - (u - 1) * 0.4 * fr;
                double fdep = 1 - sstep(35, 45, 63.0 - h3);
                if (land > h3) {
                    double nh = h3 + (land - h3) * fdep;
                    if (prof != null && prof[4] < 0.5 && u < 1.3) {
                        // 0080x 穿扇水道改成碟形横截面 + 天然堤 + 河口拦门沙。用户"河口处地形不够平滑，就像一块平滑的沙滩突然被扣了一块作为河流"：
                        // 原河槽线内一律压到水面下 1.5 格——实测扇面 63.8 一格内直落 61.5，竖直的墙、平底，且在水下扇上一直延伸成沟。
                        // 现实汊道：岸坡平缓、中间最深；两侧天然堤略高出三角洲平原；到扇的前缘变浅成拦门沙后消失
                        // 0089 喇叭口：扇面内水道向前缘展宽（u 0.35→1.1 半宽 ×1 → ×2.5）——用户"河道冲积扇的前缘变浅，是不是应该要对应着河流的宽度也增加"：
                        // 失去两岸约束、水深变浅 → 水流向两侧摊开（过水断面 ≈ 宽 × 深 大致守恒）；水深同比减小
                        double hw0 = Math.max(1.5, prof[1]), d = prof[0];
                        double flare = 1 + 1.5 * sstep(0.35, 1.1, u);
                        double hw = hw0 * flare;
                        double depth = (1.2 + 0.15 * Math.sqrt(mo[4])) * (1 - sstep(0.7, 1.25, u)) / Math.sqrt(flare);   // 中线水深：扇前缘渐浅
                        double rb = 1.45 * hw + 1.5;                                                   // 岸坡外缘：水边线约在 hw
                        double bed = 63.0 - depth + (depth + 1.2) * Math.min(1, (d / rb) * (d / rb));   // 碟形：中线最深，向两岸抛物线抬升
                        // 0089 河口拦门沙岛：流量 ≥6 的河在扇前缘（u 0.75–1.2）水道中央堆一块高出水面 ~1 格的沙洲（流速骤降、泥沙在河口中间沉积），
                        // 水从两侧绕过 → 两股汊道入海（中等河流的分汊三角洲雏形；q ≥30 的大河另有 MacroHydro 汊道）
                        double barW = 0.38 * hw * sstep(6, 10, mo[4]) * (1 - sstep(24, 30, mo[4]))   // q ≥30 的大河已有 MacroHydro 汊道，叠加成细条纹
                            * sstep(0.72, 0.85, u) * (1 - sstep(1.08, 1.22, u));
                        // 天然堤只在扇根部（u &lt;0.35，未展宽处）——0089 展宽后堤落到扇面低处，堤后低地被海水灌成一格宽的细长水带（成排平行细线）
                        double levee = 0.6 * Math.exp(-Math.pow((d - 1.4 * hw - 1) / (0.7 * hw + 1.5), 2)) * (1 - sstep(0.15, 0.35, u));
                        if (barW > 1.0 && d < barW) {
                            double t = d / barW;
                            nh = 62.0 + 1.3 * (1 - t * t) * sstep(1.0, 2.5, barW);   // 沙洲顶 ~63.3（露出水面一格），边缘没入水下
                        } else {
                            // 0088 水道内河床封顶 61.95（顶层实心 ≤ y61，y62 有一格海水）——拦门沙不得把水道垫出水面（原横跨河口的一排干方块）
                            if (d <= hw) bed = Math.min(bed, 61.95);
                            nh = Math.min(nh + levee * fdep, bed);
                        }
                    }
                    h3 = nh;
                }
            }
        for (double[] dc : deps) {
            double d = Math.hypot(x - dc[0], z - dc[1]);
            double rDelta = dc[2], rFan = dc[3], lvlC = dc[4], deltaW = dc[5], slope = dc[6];
            if (!Double.isNaN(deltaW)) {
                if (d <= rDelta && h3 < deltaW - DELTA_SUB) {
                    double surf = Math.min(deltaW - 1 - DELTA_SLOPE * d, deltaW - DELTA_SUB);
                    if (surf > h3) {
                        double t = (1.0 - sstep(0.72 * rDelta, rDelta, d))
                                 * (1.0 - sstep(0.6 * DELTA_MAX_DEPTH, DELTA_MAX_DEPTH, deltaW - h3));
                        h3 += (surf - h3) * t;
                    }
                }
                continue;
            }
            if (d <= rFan && h3 >= 62.0 && h3 < lvlC + FAN_LIP - FAN_SLOPE_MIN * d
                && Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) {
                double surf = lvlC + FAN_LIP - slope * d;
                if (surf > h3) h3 += (Math.min(surf, lvlC + FAN_LIP) - h3) * (1.0 - sstep(0.7 * rFan, rFan, d));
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
