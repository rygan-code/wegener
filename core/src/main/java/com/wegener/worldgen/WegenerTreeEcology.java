package com.wegener.worldgen;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroGroundwater;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;

/**
 * 纯 Java 树木生态过滤与林线矮化规则（零 {@code net.minecraft.*} 依赖，供运行期 Mixin/树生成器与离线单测共用）。
 *
 * <p>逻辑涵盖陡崖与活火山/盐滩拒刷、高山林缘稀疏与矮化、温带红杉林缘生态过渡带（生物气候适宜度 + 林缘风蔽度 + 伴生树种与双侧软过渡），
 * 以及干旱区河岸/淡水湖缘/浅潜水面绿洲廊林存活放行。</p>
 */
public final class WegenerTreeEcology {
    private WegenerTreeEcology() {}

    /** 红杉过渡带伴生乔木类型编码：云杉/道格拉斯冷杉、橡木、深色橡木、白桦。 */
    public static final int COMPANION_SPRUCE = 0;
    public static final int COMPANION_OAK = 1;
    public static final int COMPANION_DARK_OAK = 2;
    public static final int COMPANION_BIRCH = 3;

    private static final ThreadLocal<double[]> LK_SCRATCH = ThreadLocal.withInitial(() -> new double[3]);
    private static final ThreadLocal<double[]> CLIM5_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);
    private static final ThreadLocal<double[]> BIOME8_SCRATCH = ThreadLocal.withInitial(() -> new double[8]);

    private static final int[][] REDWOOD_INNER_OFFS = {{18, 0}, {-18, 0}, {0, 18}, {0, -18}};
    private static final int[][] REDWOOD_OUTER_OFFS = {{28, 28}, {-28, 28}, {28, -28}, {-28, -28}};
    private static final int[][] PIONEER_FAR_OFFS = {{26, 0}, {-26, 0}, {0, 26}, {0, -26}};
    private static final int[][] PIONEER_NEAR_OFFS = {{12, 0}, {-12, 0}, {0, 12}, {0, -12}};

    /** 计算 (x, z) 处终蚀地形局部坡度（格/格）。 */
    public static double localSlope(int x, int z) {
        double hx = MacroErosion.finalHeight(x + 1, z) - MacroErosion.finalHeight(x - 1, z);
        double hz = MacroErosion.finalHeight(x, z + 1) - MacroErosion.finalHeight(x, z - 1);
        return 0.5 * Math.hypot(hx, hz);
    }

    /** 判定点是否落在常流河（≤14 格）、有水小溪（≤10 格）、大泽湿缘（≤14 格）、淡水湖岸（≤24 格）或非盐滩浅潜水面绿洲（DTW ≤ 3.5 格）生态廊道内。 */
    public static boolean isRiparianCorridor(int x, int z) {
        double[] pr = MacroHydro.channelProfile(x, z);
        if (pr != null && pr[4] < 0.5 && pr[0] - pr[1] <= 14.0) return true;
        if (Drainage.creekSignedEdgeDistance(x, z) <= 10.0) return true;
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && gm[2] > 0.0 && gm[2] <= 14.0) return true;

        double hSurf = MacroErosion.finalHeight(x, z);
        if (hSurf < 62.5 && !MacroHydro.inlandSea(x, z)) return false;
        double[] sp = MacroErosion.saltPlayaInfoForBed(x, z, hSurf, false);
        if (sp != null && sp[0] > 0.25) return false;

        double[] lctx = MacroHydro.lakeShoreContext(x, z, hSurf);
        if (lctx != null && lctx.length >= 5) {
            if (lctx[3] <= 0.5 && lctx[4] <= 24.0 && hSurf <= lctx[0] + 10.0
                    && MacroHydro.nearestWetLakeInfo(x, z, 24.0, LK_SCRATCH.get())) {
                return true;
            }
            if (lctx[3] > 0.5 && hSurf <= lctx[1] + 2.0) {
                return false;
            }
        }
        return MacroGroundwater.depthToWaterTable(x, z, hSurf) <= 3.5;
    }

    /** 返回河岸/湖缘/大泽/浅潜水面绿洲廊林发育倍率 ∈ [0, 1]，盐滩与廊道外返回 0.0。 */
    public static double riparianTreeFactor(int x, int z) {
        double[] sp = MacroErosion.saltPlayaInfo(x, z);
        if (sp != null && sp[0] > 0.25) return 0.0;

        double[] pr = MacroHydro.channelProfile(x, z);
        double base = 0.0;
        if (pr != null && pr[4] < 0.5 && pr[0] - pr[1] <= 14.0) base = 1.0;
        else if (Drainage.creekSignedEdgeDistance(x, z) <= 10.0) base = 1.0;
        else if (pr != null && pr[4] >= 0.5 && pr[0] - pr[1] <= 12.0) base = 0.15;
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && gm[2] > 0.0 && gm[2] <= 14.0) {
            base = Math.max(base, 0.85 * Math.min(1.0, gm[0] * 1.4));
        }
        if (base < 1.0) {
            double hSurf = MacroErosion.finalHeight(x, z);
            if (hSurf >= 62.5 || MacroHydro.inlandSea(x, z)) {
                double[] lctx = MacroHydro.lakeShoreContext(x, z, hSurf);
                boolean salineShore = false;
                if (lctx != null && lctx.length >= 5) {
                    if (lctx[3] <= 0.5 && lctx[4] <= 24.0 && hSurf <= lctx[0] + 10.0) {
                        double[] lk = LK_SCRATCH.get();
                        if (MacroHydro.nearestWetLakeInfo(x, z, 24.0, lk)) {
                            double dist = Math.max(lctx[4], lk[0]);
                            double lakeF = 0.85 * (1.0 - GeoMath.sstep01((dist - 4.0) / 20.0));
                            base = Math.max(base, lakeF);
                        }
                    } else if (lctx[3] > 0.5 && hSurf <= lctx[1] + 2.0) {
                        salineShore = true;
                    }
                }
                if (!salineShore && base < 0.72) {
                    double dtw = MacroGroundwater.depthToWaterTable(x, z, hSurf);
                    if (dtw <= 3.5) {
                        double oasisF = 0.72 * (1.0 - GeoMath.sstep01((dtw - 0.5) / 3.0));
                        base = Math.max(base, oasisF);
                    }
                }
            }
        }
        return base;
    }

    /** 判定点是否处于大河/干河床（≤16 格）或小溪（≤12 格）的近岸边滩检查带内。 */
    public static boolean isNearWaterwayBank(int x, int z) {
        return MacroHydro.riverEdgeDistance(x, z) <= 16.0 || Drainage.creekSignedEdgeDistance(x, z) <= 12.0;
    }

    /**
     * 计算树木在 (x, y, z) 自然群系装饰阶段的成活保留概率 ∈ [0, 1]：
     * 避开活火山核部、熔岩流、干盐滩与 slope ≥ 1.15 陡崖，并在接近高山林线（margin < 3.5 °C）时连续稀疏化。
     */
    public static double survivalChance(long seed, int x, int y, int z) {
        if (MacroTerrain.inActiveVolcanoCore(x, z) || VolcanicLavaFlows.sample(seed, x, z) != null) return 0.0;
        double[] sp = MacroErosion.saltPlayaInfo(x, z);
        if (sp != null && sp[0] > 0.25) return 0.0;
        double slope = localSlope(x, z);
        if (slope >= 1.15) return 0.0;
        double[] lc = new double[5];
        MacroClimate.localClimateAt(x, z, y, lc);
        double tLoc = lc[0];
        double pLoc = lc[1];
        if (pLoc < 0.28 && tLoc >= 20.0
                && MacroErosion.greatMarshInfo(x, z) != null) {
            return 0.0;
        }
        double slopeKeep = slope <= 0.78 ? 1.0 : (1.0 - GeoMath.sstep01((slope - 0.78) / 0.37));
        if (pLoc < 0.35 && isRiparianCorridor(x, z)) {
            return slopeKeep;
        }
        double margin = treelineMarginC(x, y, z, tLoc);
        double treeKeep = 1.0;
        if (y >= 70 && margin < 3.5) {
            treeKeep = 0.28 + 0.72 * GeoMath.sstep01(margin / 3.5);
        }
        return slopeKeep * treeKeep;
    }

    /** 返回接近高山林线（y ≥ 70 且余温 < 4 °C）的树高缩放比例 ∈ [0.58, 1.0]。 */
    public static float treelineStuntScale(int x, int y, int z) {
        if (y < 70) return 1.0f;
        double margin = treelineMarginC(x, y, z);
        if (margin >= 4.0) return 1.0f;
        double scale = 0.58 + 0.42 * GeoMath.sstep01(margin / 4.0);
        return (float) GeoMath.clamp(scale, 0.58, 1.0);
    }

    /** 按比例缩减树高并守住树冠/分枝结构安全下限。 */
    public static int stuntHeight(int origHeight, float scale) {
        if (scale >= 0.99f) return origHeight;
        int minSafe = Math.min(origHeight, origHeight >= 12 ? 8 : 4);
        return Math.max(minSafe, Math.round(origHeight * scale));
    }

    private static double treelineMarginC(int x, int y, int z) {
        return treelineMarginC(x, y, z, MacroClimate.localTemperature(x, z, y));
    }

    private static double treelineMarginC(int x, int y, int z, double tLoc) {
        double cont = MacroClimate.continentality(x, z);
        double tl = -2.5 - 2.2 * (GeoMath.clamp01(cont) - 0.5);
        return tLoc - tl;
    }

    // ---------- 温带红杉林生态过渡带（生物气候适宜度 × 林缘风蔽度 × 伴生树种与双侧软过渡） ----------

    /**
     * O(1) 纯物理红杉生物气候适宜度（零邻域扫描，供 DH 远景 LOD 与实区块共用）：
     * 依据与 {@link ClimateZone#REDWOOD_FOREST} 同源的温度、降水、海洋雾带/区系、高山上限、山地草甸抢占与坡度边界，
     * 按李比希最小因子定律输出 {@code out2[0] = climSuit ∈ [0, 1]} 与 {@code out2[1] = tEff (°C)}。
     */
    public static void redwoodBioclimaticInto(int x, int y, int z, boolean coarse, double[] out2) {
        if (!MacroClimate.isBound() || !MacroHydro.isBound()) {
            out2[0] = 1.0;
            out2[1] = 11.0;
            return;
        }
        double[] bc = BIOME8_SCRATCH.get();
        MacroClimate.biomeClimateAt(x, z, y, coarse, bc);
        double t = bc[0];
        double p = bc[1];
        double amp = bc[2];
        double fSum = bc[3];
        double v = bc[4];
        double topo = bc[5];
        double slopeL = bc[6];
        double steepN = bc[7];

        double elevW = GeoMath.sstep01((y - 108.0) / 48.0);
        double rugW = GeoMath.sstep01((Math.max(steepN * 1.1, Math.max(slopeL * 0.9, Math.abs(topo) * 0.85)) - 0.18) / 0.36);
        boolean alpine = elevW * (0.55 + 0.45 * rugW) >= 0.45;

        // 1. 温度生态幅 [7.0, 15.0) °C 与生长期夏温 >= 10.0 °C（边缘过渡带宽 1.0 °C，守住红杉核部占比）
        double mCold = GeoMath.sstep01((t - 7.0) / 1.0);
        double mWarm = GeoMath.sstep01((15.0 - t) / 1.0);
        double mSum = GeoMath.sstep01((t + amp - 10.0) / 1.4);
        double wTemp = Math.min(Math.min(mCold, mWarm), mSum);

        // 2. 有效湿润度生态幅（低地 >= 0.58，山地 >= 0.60；边缘过渡带宽 0.045）
        double pMin = alpine ? 0.60 : 0.58;
        double wPrecip = GeoMath.sstep01((p - pMin) / 0.045);

        // 3. 区系变体（v > 0.40/0.42）或冷海雾带（maritimeCool: 2*amp < 16 && tWinter > -2.5，暖段需 fSum < 0.48）
        double vMin = alpine ? 0.40 : 0.42;
        double mV = GeoMath.sstep01((v - vMin) / 0.055);
        double tWinter = t - amp;
        double mAmp = GeoMath.sstep01((8.0 - amp) / 1.2);
        double mWin = GeoMath.sstep01((tWinter + 2.5) / 1.5);
        double warmBranchW = GeoMath.sstep01((t - 9.0) / 1.0);
        double mDrySum = 1.0 - warmBranchW * (1.0 - GeoMath.sstep01((0.48 - fSum) / 0.06));
        double mMaritime = Math.min(Math.min(mAmp, mWin), mDrySum);
        double wNiche = Math.max(mV, mMaritime);

        // 4. 山地上限（y < 165）、山地草甸/樱花林抢占边界（y >= 100 && v > 0.56）与冷风高地边界
        double wElevHigh = 1.0 - GeoMath.sstep01((y - 148.0) / 17.0);
        double meadowElevProx = GeoMath.sstep01((y - 90.0) / 10.0);
        double meadowVProx = GeoMath.sstep01((v - 0.52) / 0.04);
        double wNoMeadow = 1.0 - meadowElevProx * meadowVProx;
        double rugRatio = Math.max(steepN / 0.25, Math.max(topo / 0.30, slopeL / 0.50));
        double windCoolProx = GeoMath.sstep01((8.2 - t) / 0.8)
            * GeoMath.sstep01((y - 87.0) / 8.0)
            * GeoMath.sstep01((rugRatio - 0.72) / 0.28);
        double wNoWind = 1.0 - windCoolProx;

        // 5. 海岸咸风带（y ∈ [66, 71]）与局部陡坡限高
        double wCoast = 0.35 + 0.65 * GeoMath.sstep01((y - 65.5) / 5.5);
        double wSlope = 1.0 - 0.45 * GeoMath.sstep01((slopeL - 0.42) / 0.40);

        double minClim = Math.min(Math.min(wTemp, wPrecip),
            Math.min(wNiche, Math.min(wElevHigh, Math.min(wNoMeadow, wNoWind))));
        out2[0] = GeoMath.clamp01(Math.min(minClim, Math.min(wCoast, wSlope)));
        out2[1] = t;
    }

    /** 便捷 O(1) 红杉生物气候适宜度查询（供 DH 与离线探针使用）。 */
    public static double redwoodBioclimaticSuitability(int x, int y, int z, boolean coarse) {
        double[] out2 = CLIM5_SCRATCH.get();
        redwoodBioclimaticInto(x, y, z, coarse, out2);
        return out2[0];
    }

    /**
     * 实区块红杉综合生态过渡带上下文（生物气候适宜度 × 8 点林内风蔽度 + 邻接群系伴生树种投票）：
     * {@code out4 = {suit ∈ [0,1], openEdgeFrac ∈ [0,1], companionKind(0..3), tEff(°C)}}。
     */
    public static void redwoodEdgeInfoInto(int x, int y, int z, double[] out4) {
        if (!MacroClimate.isBound() || !MacroHydro.isBound()) {
            out4[0] = 1.0;
            out4[1] = 0.0;
            out4[2] = COMPANION_SPRUCE;
            out4[3] = 11.0;
            return;
        }
        double[] bio = CLIM5_SCRATCH.get();
        redwoodBioclimaticInto(x, y, z, false, bio);
        double climSuit = bio[0];
        double tEff = bio[1];

        int inMiss = 0;
        int outMiss = 0;
        int nonRedwoodCount = 0;
        int openCount = 0;
        int voteSpruce = 0;
        int voteOak = 0;
        int voteDarkOak = 0;
        int voteBirch = 0;

        for (int i = 0; i < 8; i++) {
            boolean inner = i < 4;
            int[] off = inner ? REDWOOD_INNER_OFFS[i] : REDWOOD_OUTER_OFFS[i - 4];
            int nx = x + off[0];
            int nz = z + off[1];
            double nh = MacroErosion.finalHeight(nx, nz);
            ClimateZone nzZone = MacroClimate.classifyCoarse(nx, nz, nh);
            if (nzZone == ClimateZone.REDWOOD_FOREST) continue;

            if (inner) inMiss++;
            else outMiss++;
            nonRedwoodCount++;
            int w = inner ? 2 : 1;

            switch (nzZone) {
                case TAIGA, OLD_GROWTH_SPRUCE_TAIGA, OLD_GROWTH_PINE_TAIGA,
                     SNOWY_TAIGA, GROVE, WINDSWEPT_FOREST, BOREAL_BOG -> voteSpruce += w;
                case DARK_FOREST -> voteDarkOak += w;
                case FOREST, FLOWER_FOREST, SWAMP, CHERRY_GROVE -> voteOak += w;
                case BIRCH_FOREST, OLD_GROWTH_BIRCH_FOREST -> voteBirch += w;
                case MEADOW, PLAINS, SUNFLOWER_PLAINS, TEMPERATE_STEPPE,
                     WINDSWEPT_HILLS, WINDSWEPT_GRAVELLY_HILLS,
                     BEACH, STONY_SHORE, GREAT_MARSH -> {
                    openCount++;
                    if (tEff < 10.2) voteSpruce += 1;
                    else if (nzZone == ClimateZone.MEADOW || nzZone == ClimateZone.PLAINS) voteBirch += 1;
                    else voteOak += 1;
                }
                default -> {
                    if (nzZone.isOcean() || nzZone == ClimateZone.RIVER || nzZone == ClimateZone.FROZEN_RIVER) {
                        openCount++;
                    }
                }
            }
        }

        double standShelter;
        if (inMiss >= 2) {
            standShelter = 0.12;
        } else if (inMiss == 1) {
            standShelter = outMiss >= 2 ? 0.24 : 0.45;
        } else if (outMiss >= 2) {
            standShelter = 0.66;
        } else if (outMiss == 1) {
            standShelter = 0.84;
        } else {
            standShelter = 1.0;
        }

        int companionKind;
        int bestVote = Math.max(Math.max(voteSpruce, voteOak), Math.max(voteDarkOak, voteBirch));
        if (bestVote <= 0) {
            companionKind = tEff < 10.5 ? COMPANION_SPRUCE : (tEff >= 13.0 ? COMPANION_OAK : COMPANION_BIRCH);
        } else if (voteDarkOak == bestVote) {
            companionKind = COMPANION_DARK_OAK;
        } else if (voteOak == bestVote) {
            companionKind = COMPANION_OAK;
        } else if (voteBirch == bestVote) {
            companionKind = COMPANION_BIRCH;
        } else {
            companionKind = COMPANION_SPRUCE;
        }

        out4[0] = Math.min(climSuit, standShelter);
        out4[1] = nonRedwoodCount > 0 ? (double) openCount / nonRedwoodCount : 0.0;
        out4[2] = companionKind;
        out4[3] = tEff;
    }

    /** 便捷实区块红杉综合适宜度（含生物气候与林缘风蔽，供离线诊断与测试使用）。 */
    public static double redwoodSuitability(int x, int y, int z) {
        double[] out4 = new double[4];
        redwoodEdgeInfoInto(x, y, z, out4);
        return out4[0];
    }

    /** 超级红杉巨木保留概率：核部（suit >= 0.65）保持 100%，外缘（suit <= 0.22）平滑清零。 */
    public static double redwoodGiantKeepChance(double suit) {
        return GeoMath.sstep01((suit - 0.22) / 0.43);
    }

    /** 超级红杉巨木高度倍率：核部（suit >= 0.68）全高 1.0，中过渡带平滑收束至 0.58（~21–28 格）。 */
    public static float redwoodGiantHeightScale(double suit) {
        return (float) (0.58 + 0.42 * GeoMath.sstep01((suit - 0.22) / 0.46));
    }

    /** 年轻红杉高度倍率：核部（suit >= 0.55）全高 1.0（14–22 格），外缘温和矮化至 0.72（~10–16 格）。 */
    public static float redwoodYoungHeightScale(double suit) {
        return (float) (0.72 + 0.28 * GeoMath.sstep01(suit / 0.55));
    }

    /** 面向开阔草甸/平原边界时的外缘稀疏化保留率，防止高密林墙硬切至无树草地。 */
    public static double redwoodOpenEdgeKeepChance(double suit, double openEdgeFrac) {
        if (openEdgeFrac <= 0.05 || suit >= 0.45) return 1.0;
        double edgeW = (1.0 - GeoMath.sstep01(suit / 0.45)) * GeoMath.clamp01(openEdgeFrac);
        return 1.0 - 0.58 * edgeW;
    }

    /**
     * 双侧软过渡：在紧邻 {@code REDWOOD_FOREST} 的兼容森林群系（针叶/橡木/深色橡木/桦木林）外侧 ≤26 格湿润边带内，
     * 以低比例（约 15%）将原版单株树木替换为 11–17 格纤细先锋年轻红杉（绝不生成 40 格巨木）。
     * 采用纯坐标哈希短路径，全球 98%+ 树木零邻域采样且不扰动原版 {@code RandomSource} 序列；返回 0 表示不替换。
     */
    public static int redwoodPioneerHeight(long seed, int x, int y, int z) {
        if (y < 66 || y > 166) return 0;
        if (GeoMath.hash01(seed ^ 0x7ED0F1L, x, z) >= 0.16) return 0;
        if (!MacroClimate.isBound() || !MacroHydro.isBound()) return 0;

        double[] lc = CLIM5_SCRATCH.get();
        MacroClimate.localClimateAt(x, z, y, lc);
        if (lc[0] < 5.2 || lc[0] > 16.8 || lc[1] < 0.48) return 0;

        ClimateZone cur = MacroClimate.classifyCoarse(x, z, y);
        if (!isRedwoodPioneerHostForest(cur)) return 0;

        boolean nearRedwood = false;
        for (int[] off : PIONEER_NEAR_OFFS) {
            int nx = x + off[0], nz = z + off[1];
            if (MacroClimate.classifyCoarse(nx, nz, MacroErosion.finalHeight(nx, nz)) == ClimateZone.REDWOOD_FOREST) {
                nearRedwood = true;
                break;
            }
        }
        if (nearRedwood) {
            return 13 + (int) Math.floor(GeoMath.hash01(seed ^ 0x7ED0F2L, x, z) * 5.0);
        }
        for (int[] off : PIONEER_FAR_OFFS) {
            int nx = x + off[0], nz = z + off[1];
            if (MacroClimate.classifyCoarse(nx, nz, MacroErosion.finalHeight(nx, nz)) == ClimateZone.REDWOOD_FOREST) {
                return 11 + (int) Math.floor(GeoMath.hash01(seed ^ 0x7ED0F2L, x, z) * 4.0);
            }
        }
        return 0;
    }

    private static boolean isRedwoodPioneerHostForest(ClimateZone z) {
        return switch (z) {
            case TAIGA, OLD_GROWTH_SPRUCE_TAIGA, OLD_GROWTH_PINE_TAIGA,
                 FOREST, DARK_FOREST, BIRCH_FOREST, OLD_GROWTH_BIRCH_FOREST,
                 FLOWER_FOREST, WINDSWEPT_FOREST -> true;
            default -> false;
        };
    }
}
