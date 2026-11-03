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
    static final double DELTA_SLOPE = 0.015;   // 水下楔坡
    static final double DELTA_SUB = 1.5;       // 楔顶恒低于水面（不出干岛）
    static final double DELTA_MAX_DEPTH = 20.0;   // 0069：只在浅水成洲（水深 ≤20）——原实现把 -54 的深海底也填到 55（110 格厚假陆架）
    static final int[][] NB8 = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};

    private MacroErosion() {}

    public static void bindSeed(long seed) {
        COLS.clear();
        A3Dissection.bindSeed(seed);   // 0074：解剖层缓存随种子失效（P6）
    }

    // 列级缓存：密度函数对同一列的 16+ 个 y 采样重复调（x,z 相同）——单条缓存消 94%
    private static final java.util.concurrent.ConcurrentHashMap<Long, double[]> COLS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int COL_CACHE_MAX = 200_000;

    /** 最终地形高程（密度函数用）：河槽面 + 碎屑坡（两轮迭代递归垫高，列级缓存）− A3 解剖层（0074）。 */
    public static double finalHeight(double x, double z) {
        long k = com.wegener.util.HashKeys.of((long) (x * 4), (long) (z * 4));   // 0.25 格量化列缓存（0066 修正注释）
        double[] cached = COLS.get(k);
        if (cached != null) return cached[0];
        double result = A3Dissection.apply(x, z, compute(x, z));   // 0074：解剖层在 W4 面之后（两条 return 路径统一覆盖）
        if (COLS.size() > COL_CACHE_MAX) COLS.clear();
        COLS.put(k, new double[]{result});
        return result;
    }

    static double compute(double x, double z) {
        double h = deposit(x, z, MacroHydro.finalHeight(x, z));
        // 0062b：河谷壁不受 talus 钳制（±300 检测——±200 曾漏检窄河谷壁，碎屑坡曾堆 340 格墙）
        if (!Double.isNaN(MacroHydro.waterLevel(x + 300, z)) || !Double.isNaN(MacroHydro.waterLevel(x - 300, z))
            || !Double.isNaN(MacroHydro.waterLevel(x, z + 300)) || !Double.isNaN(MacroHydro.waterLevel(x, z - 300))) {
            return h;
        }
        double[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // 0065：撤第二轮迭代（0062b 的递归轮）——邻域网是密度热路径大头（116µs/列）；talus裙门禁下限 30% 余量重标定
        // 0066：原 `round<1` 单圈 + 恒真三元的写法已摊平（另一半是死分支）
        double lift = 0;
        for (double[] d : dirs) {
            double hn = MacroHydro.finalHeight(x + d[0] * BASE, z + d[1] * BASE);
            double maxDrop = hn - BASE * TALUS_SLOPE;
            if (h < maxDrop && hn > h) {
                lift = Math.max(lift, Math.min(Math.min(maxDrop - h, hn - h), TALUS_MAX_LIFT));
            }
        }
        h += lift;
        return h;
    }

    /** 0064 沉积填方：冲积扇（出山口）+ 三角洲（河口水下楔）。只抬床（max），
     *  河槽条带内不填（穿扇单股河/河口深槽线），湖面内不填扇（水下归三角洲）。 */
    static double deposit(double x, double z, double h3) {
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        double[] prof = MacroHydro.channelProfile(x, z);
        boolean inThread = prof != null && prof[4] < 0.5 && prof[0] <= prof[1] + 1;
        if (inThread) return h3;   // 河槽线不填（先出快路径——远离沉积体的列零扫描）
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] c = MacroHydro.cellInfo(ax * 512 + 256, az * 512 + 256);
                if (c[3] < 0.5 || c[0] < 0) continue;   // 河格
                // 下游格
                int nx = ax + NB8[(int) c[0]][0], nz = az + NB8[(int) c[0]][1];
                double[] dn = MacroHydro.cellInfo(nx * 512 + 256, nz * 512 + 256);
                double lvlC = c[2];
                if (Double.isNaN(lvlC)) continue;
                // 三角洲：下游=湿湖/海 → 水下楔（湖面按湖水位，海面按 SEA）
                double deltaW = Double.NaN;
                if (dn[4] > 0.5 && dn[5] < 0.5 && !Double.isNaN(dn[2])) deltaW = dn[2];
                else if (dn[0] == -1) deltaW = 63.0;
                if (!Double.isNaN(deltaW)) {
                    double w = deltaW;
                    double r = DELTA_R0 + DELTA_RQ * Math.sqrt(Math.max(0, c[1]));
                    double d = Math.hypot(x - (ax * 512 + 256), z - (az * 512 + 256));
                    // 0071：两处硬截断（半径 d<=r、水深 w-h3<=DELTA_MAX_DEPTH）改成渐隐因子。
                    //   原写法在扇缘留下 7~15 格墙：实测 (1943,−4096) 从 57.54 直落 42.12（15.4 格）——
                    //   那一格恰好越过 20 格水深门，扇面整块消失。渐隐后 lift 随 d 与水深连续趋于 0。
                    if (d <= r && h3 < w - DELTA_SUB) {
                        double surf = Math.min(w - 1 - DELTA_SLOPE * d, w - DELTA_SUB);
                        if (surf > h3) {
                            double t = (1.0 - sstep(0.72 * r, r, d))
                                     * (1.0 - sstep(0.6 * DELTA_MAX_DEPTH, DELTA_MAX_DEPTH, w - h3));
                            h3 += (surf - h3) * t;
                        }
                    }
                    continue;
                }
                // 冲积扇：坡度骤减（上游陡、下游平）
                double lvlN = dn[3] > 0.5 && !Double.isNaN(dn[2]) ? dn[2] : Double.NaN;
                // 上游降差=所有入流邻格的最大降（首邻曾在不同求解序下给 0.1/29.5 两值——序脆弱 D5）
                double dUp = Double.NaN;
                for (int u = 0; u < 8; u++) {
                    double[] up = MacroHydro.cellInfo((ax + NB8[u][0]) * 512 + 256, (az + NB8[u][1]) * 512 + 256);
                    if (up[3] > 0.5 && up[0] >= 0
                        && (ax + NB8[u][0]) + NB8[(int) up[0]][0] == ax && (az + NB8[u][1]) + NB8[(int) up[0]][1] == az
                        && !Double.isNaN(up[2])) {
                        dUp = Math.max(Double.isNaN(dUp) ? -1e9 : dUp, up[2] - lvlC);
                    }
                }
                if (Double.isNaN(lvlN) || Double.isNaN(dUp) || dUp < FAN_STEEP) continue;
                double dDown = lvlC - lvlN;
                if (dDown > Math.max(2.0, dUp / 5.0) || dDown < -1.0) continue;   // 下游仍陡=非出山口
                double q = Math.max(0, c[1]);
                double r = FAN_R0 + FAN_RQ * Math.sqrt(q);
                double d = Math.hypot(x - (ax * 512 + 256), z - (az * 512 + 256));
                if (d > r) continue;
                if (!Double.isNaN(MacroHydro.lakeWaterLevel(x, z)) || h3 < 62.0) continue;   // 湖面/海内不填扇（水下归三角洲）
                double slope = Math.min(FAN_SLOPE_MAX, Math.max(FAN_SLOPE_MIN, dUp / 512.0 * FAN_SLOPE_FRAC));
                double surf = lvlC + FAN_LIP - slope * d;
                // 0071：扇缘同样渐隐（原 `d>r` 硬截断在扇缘留 ≤5.6 格台阶）
                if (surf > h3) h3 += (Math.min(surf, lvlC + FAN_LIP) - h3) * (1.0 - sstep(0.7 * r, r, d));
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
