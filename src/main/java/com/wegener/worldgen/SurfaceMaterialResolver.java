package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.erosion.OceanLandforms;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 魏格纳表层岩性与地貌材质 P3 单一真相解析器（真区块与 Distant Horizons LOD 同源共用）：
 * <ul>
 *   <li>纯 Java 分析方法（陡坡露石、基底崖岩分层、冷坡岩雪交错、防二次铺雪策略、外环家族预测、火山演化阶段）
 *       不触发任何 Minecraft {@link Blocks} 静态初始化，离线纯 Java 单测与 {@link WaterFill} 转发层可直接调用；</li>
 *   <li>所有 Minecraft {@link BlockState} 常量封入惰性内部类 {@code States}，仅在游戏运行时首次调用方加载，零每列对象分配。</li>
 * </ul>
 */
public final class SurfaceMaterialResolver {
    private SurfaceMaterialResolver() {}

    public static final int ROCK_STONE = 0;
    public static final int ROCK_ANDESITE = 1;
    public static final int ROCK_TUFF = 2;
    public static final int ROCK_DEEPSLATE = 3;
    public static final int ROCK_COBBLED_DEEPSLATE = 4;
    public static final int ROCK_COBBLESTONE = 5;
    public static final int ROCK_DIORITE = 6;
    public static final int ROCK_CALCITE = 7;
    public static final int ROCK_SMOOTH_BASALT = 8;
    public static final int ROCK_GRANITE = 9;

    private static final ThreadLocal<double[]> TL_G12 = ThreadLocal.withInitial(() -> new double[12]);
    private static final ThreadLocal<double[]> TL_RG17 = ThreadLocal.withInitial(() -> new double[17]);

    /** 惰性 BlockState 常量持有人（避免离线纯 Java 路径触发 Minecraft {@link Blocks} 初始化）。 */
    private static final class States {
        static final BlockState AIR = Blocks.AIR.defaultBlockState();
        static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
        static final BlockState WATER = Blocks.WATER.defaultBlockState();
        static final BlockState STONE = Blocks.STONE.defaultBlockState();
        static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
        static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
        static final BlockState DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState();
        static final BlockState COBBLED_DEEPSLATE = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
        static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
        static final BlockState MOSSY_COBBLESTONE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        static final BlockState DIORITE = Blocks.DIORITE.defaultBlockState();
        static final BlockState GRANITE = Blocks.GRANITE.defaultBlockState();
        static final BlockState CALCITE = Blocks.CALCITE.defaultBlockState();
        static final BlockState DRIPSTONE_BLOCK = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        static final BlockState BASALT = Blocks.BASALT.defaultBlockState();
        static final BlockState SMOOTH_BASALT = Blocks.SMOOTH_BASALT.defaultBlockState();
        static final BlockState BLACKSTONE = Blocks.BLACKSTONE.defaultBlockState();
        static final BlockState MAGMA_BLOCK = Blocks.MAGMA_BLOCK.defaultBlockState();
        static final BlockState GRASS_BLOCK = Blocks.GRASS_BLOCK.defaultBlockState();
        static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
        static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
        static final BlockState ROOTED_DIRT = Blocks.ROOTED_DIRT.defaultBlockState();
        static final BlockState PODZOL = Blocks.PODZOL.defaultBlockState();
        static final BlockState MYCELIUM = Blocks.MYCELIUM.defaultBlockState();
        static final BlockState MOSS_BLOCK = Blocks.MOSS_BLOCK.defaultBlockState();
        static final BlockState MUD = Blocks.MUD.defaultBlockState();
        static final BlockState MUDDY_MANGROVE_ROOTS = Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState();
        static final BlockState PACKED_MUD = Blocks.PACKED_MUD.defaultBlockState();
        static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
        static final BlockState SAND = Blocks.SAND.defaultBlockState();
        static final BlockState RED_SAND = Blocks.RED_SAND.defaultBlockState();
        static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
        static final BlockState SANDSTONE = Blocks.SANDSTONE.defaultBlockState();
        static final BlockState SMOOTH_SANDSTONE = Blocks.SMOOTH_SANDSTONE.defaultBlockState();
        static final BlockState RED_SANDSTONE = Blocks.RED_SANDSTONE.defaultBlockState();
        static final BlockState SMOOTH_RED_SANDSTONE = Blocks.SMOOTH_RED_SANDSTONE.defaultBlockState();
        static final BlockState TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState();
        static final BlockState ORANGE_TERRACOTTA = Blocks.ORANGE_TERRACOTTA.defaultBlockState();
        static final BlockState YELLOW_TERRACOTTA = Blocks.YELLOW_TERRACOTTA.defaultBlockState();
        static final BlockState BROWN_TERRACOTTA = Blocks.BROWN_TERRACOTTA.defaultBlockState();
        static final BlockState RED_TERRACOTTA = Blocks.RED_TERRACOTTA.defaultBlockState();
        static final BlockState WHITE_TERRACOTTA = Blocks.WHITE_TERRACOTTA.defaultBlockState();
        static final BlockState LIGHT_GRAY_TERRACOTTA = Blocks.LIGHT_GRAY_TERRACOTTA.defaultBlockState();
        static final BlockState SNOW_BLOCK = Blocks.SNOW_BLOCK.defaultBlockState();
        static final BlockState POWDER_SNOW = Blocks.POWDER_SNOW.defaultBlockState();
        static final BlockState ICE = Blocks.ICE.defaultBlockState();
        static final BlockState PACKED_ICE = Blocks.PACKED_ICE.defaultBlockState();
        static final BlockState BLUE_ICE = Blocks.BLUE_ICE.defaultBlockState();
        static final BlockState[] LIVE_CORAL = {
            Blocks.TUBE_CORAL_BLOCK.defaultBlockState(),
            Blocks.BRAIN_CORAL_BLOCK.defaultBlockState(),
            Blocks.BUBBLE_CORAL_BLOCK.defaultBlockState(),
            Blocks.FIRE_CORAL_BLOCK.defaultBlockState(),
            Blocks.HORN_CORAL_BLOCK.defaultBlockState()
        };
        static final BlockState[] DEAD_CORAL = {
            Blocks.DEAD_TUBE_CORAL_BLOCK.defaultBlockState(),
            Blocks.DEAD_BRAIN_CORAL_BLOCK.defaultBlockState(),
            Blocks.DEAD_BUBBLE_CORAL_BLOCK.defaultBlockState(),
            Blocks.DEAD_FIRE_CORAL_BLOCK.defaultBlockState(),
            Blocks.DEAD_HORN_CORAL_BLOCK.defaultBlockState()
        };
        static BlockState peatBlock() {
            return WegenerBlocks.PEAT_BLOCK.get().defaultBlockState();
        }
    }

    // ==================== 一、纯 Java 地形/表层分析内核（零 MC 静态依赖） ====================

    /** 与旧 {@code colHash01} 逐位一致的 SplitMix64 哈希（保持地形地貌视觉与种源连续性）。 */
    public static double colHash01(long seed, long x, long z, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L + x * 0xBF58476D1CE4E5B9L + z * 0x94D049BB133111EBL;
        h ^= h >>> 30;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 27;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /** 确定性基岩底板判定（与原版 {@code vertical_gradient} {@code y ∈ [minY..minY+4]} 概率梯度 1.0/0.8/0.6/0.4/0.2 一致）。 */
    public static boolean isBedrockFloor(long seed, int x, int y, int z, int minY) {
        int dy = y - minY;
        if (dy <= 0) return true;
        if (dy >= 5) return false;
        long h = GeoMath.mix64(
            (seed ^ 0xBED20C4L)
                ^ (x * 0x9E3779B97F4A7C15L)
                ^ (z * 0xBF58476D1CE4E5B9L)
                ^ (y * 0x94D049BB133111EBL));
        return GeoMath.hash01(h) < (5 - dy) * 0.2;
    }

    /** 近水护岸参考水面：返回须受湿河/溪水际保护的参考水面（含内陆低于海平面流域），{@link WaterFill#NONE} 表示非水际岸。 */
    public static int waterBankReferenceLevel(int x, int z, int ym, int yp, int zm, int zp,
                                              boolean adjWater, int adjWaterY) {
        if (adjWater) return adjWaterY;
        int refWaterY = WaterFill.NONE;
        double rDist = MacroHydro.riverEdgeDistance(x, z);
        if (rDist <= 4.0) {
            double[] cp = MacroHydro.channelGeom(x, z);
            if (cp != null && cp[4] < 0.5 && !Double.isNaN(cp[2])) {
                refWaterY = Math.max(refWaterY, (int) Math.ceil(MacroErosion.softTopCap(cp[2])) - 1);
            }
        }
        double cDist = Drainage.creekSignedEdgeDistance(x, z);
        if (cDist <= 4.0) {
            double clv = Drainage.creekReferenceLevel(x, z);
            if (!Double.isNaN(clv)) {
                refWaterY = Math.max(refWaterY, (int) Math.ceil(clv) - 1);
            }
        }
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && gm[2] <= 4.0 && Double.isFinite(gm[4])) {
            refWaterY = Math.max(refWaterY, (int) Math.ceil(gm[4]) - 1);
        }
        return (refWaterY != WaterFill.NONE && (refWaterY >= WaterFill.SEA - 1 || !MacroHydro.isOpenOceanAt(x, z)))
            ? refWaterY
            : WaterFill.NONE;
    }

    /** 纯 Java 单列陡坡露石决策：将湿邻水柱高度钳至水面并保护常规河/溪岸保留群系原生表层。 */
    public static int[] evalSteepExposureDetail(
            int x, int z, int y0,
            int ym, int yp, int zm, int zp,
            double hXm, double hXp, double hZm, double hZp,
            int wXm, int wXp, int wZm, int wZp,
            boolean hasSpan,
            int ym2, int yp2, int zm2, int zp2,
            int wXm2, int wXp2, int wZm2, int wZp2,
            boolean isSurfaceAridSand) {
        if (y0 < 64) {
            if (y0 < -56) return null;
            double hBed = ChunkAnalyticsCache.fhAt(x, z);
            if (WaterFill.columnSeaOrInlandTop(x, z, hBed, WaterFill.SEA) != WaterFill.NONE
                    || WaterFill.topForBed(x, z, hBed, false) != WaterFill.NONE) {
                return null;
            }
        }
        boolean adjWater = false;
        int adjWaterY = WaterFill.NONE;
        if (wXm != WaterFill.NONE) { ym = Math.max(ym, wXm); hXm = Math.max(hXm, wXm + 1.0); adjWater = true; if (wXm > adjWaterY) adjWaterY = wXm; }
        if (wXp != WaterFill.NONE) { yp = Math.max(yp, wXp); hXp = Math.max(hXp, wXp + 1.0); adjWater = true; if (wXp > adjWaterY) adjWaterY = wXp; }
        if (wZm != WaterFill.NONE) { zm = Math.max(zm, wZm); hZm = Math.max(hZm, wZm + 1.0); adjWater = true; if (wZm > adjWaterY) adjWaterY = wZm; }
        if (wZp != WaterFill.NONE) { zp = Math.max(zp, wZp); hZp = Math.max(hZp, wZp + 1.0); adjWater = true; if (wZp > adjWaterY) adjWaterY = wZp; }
        int dMax = Math.max(Math.max(Math.abs(y0 - ym), Math.abs(y0 - yp)),
                            Math.max(Math.abs(y0 - zm), Math.abs(y0 - zp)));
        if (dMax == 0 && !hasSpan) return null;
        double slope = dMax > 0 ? 0.5 * Math.hypot(hXp - hXm, hZp - hZm) : 0.0;
        if (dMax >= 3) slope = Math.max(slope, dMax * 0.75);
        if (hasSpan && slope < 1.55) {
            if (wXm2 != WaterFill.NONE) ym2 = Math.max(ym2, wXm2);
            if (wXp2 != WaterFill.NONE) yp2 = Math.max(yp2, wXp2);
            if (wZm2 != WaterFill.NONE) zm2 = Math.max(zm2, wZm2);
            if (wZp2 != WaterFill.NONE) zp2 = Math.max(zp2, wZp2);
            int dxA = y0 - ym2, dxB = yp2 - y0;
            int dzA = y0 - zm2, dzB = zp2 - y0;
            boolean monoX = (dxA > 0 && dxB > 0 && Math.min(dxA, dxB) >= 2)
                || (dxA < 0 && dxB < 0 && Math.min(-dxA, -dxB) >= 2);
            boolean monoZ = (dzA > 0 && dzB > 0 && Math.min(dzA, dzB) >= 2)
                || (dzA < 0 && dzB < 0 && Math.min(-dzA, -dzB) >= 2);
            if (monoX || monoZ) {
                double spanGrad = 0.25 * Math.hypot(monoX ? (yp2 - ym2) : 0.0, monoZ ? (zp2 - zm2) : 0.0);
                if (spanGrad > slope) slope = spanGrad;
            }
        }
        if (slope < 0.68) return null;
        int refWaterY = waterBankReferenceLevel(x, z, ym, yp, zm, zp, adjWater, adjWaterY);
        if (refWaterY != WaterFill.NONE) {
            if (slope < 1.85 || dMax < 3 || y0 < refWaterY + 5) return null;
        }
        double[] g = TL_G12.get();
        ChunkAnalyticsCache.ChunkAnalytics ca = ChunkAnalyticsCache.getIfPresent(x >> 4, z >> 4);
        if (ca != null && ca.hasGeoTier()) {
            ca.copyGeologyAt(x & 15, z & 15, g);
        } else {
            Geology.atInto(x, z, g);
        }
        boolean warmHumidCarb = g[Geology.VOLC] < 0.35
            && g[Geology.CARBONATE] >= 0.35
            && slope < 2.2
            && MacroClimate.temperatureAtHeight(x, z, y0) >= 6.0
            && MacroClimate.precipitation(x, z) >= 0.34;
        if (!warmHumidCarb && slope < 1.15) return null;
        if (!warmHumidCarb && slope < 2.2 && isSurfaceAridSand
                && Relief.aridErgFactor(x, z) > 0.42) {
            return null;
        }
        double patch = 0.5 + 0.32 * Relief.fbmPublic(
            MacroClimate.seed() ^ 0x510EL, x, z, 28, 2, 0.5);
        if (!warmHumidCarb && slope < 2.2 && slope + 0.65 * patch < 1.55) return null;
        boolean steepRock = warmHumidCarb
            ? (slope >= 1.25 || (slope + 0.55 * patch >= 1.42))
            : (slope >= 1.85 || (slope + 0.55 * patch >= 2.05));
        int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
        int minRockBot = y0 < 64 ? -60 : 60;
        int yBot = steepRock ? Math.max(minRockBot, Math.min(y0 - 2, minNb + 1)) : y0;
        if (refWaterY != WaterFill.NONE) {
            yBot = Math.max(yBot, refWaterY + 2);
            if (yBot > y0) return null;
        }
        return new int[]{steepRock ? 2 : 1, yBot, (int) Math.round(patch * 10000.0)};
    }

    /**
     * 纯 Java 基底变质/结晶岩崖壁岩性分层（严格遵循所属地质省，真区块与 DH LOD 共用）。
     */
    public static int basementCliffRockId(long seed, int x, int y, int z, boolean highDark, boolean coreRock) {
        double[] g = TL_G12.get();
        double[] rg = TL_RG17.get();
        ChunkAnalyticsCache.ChunkAnalytics ca = ChunkAnalyticsCache.getIfPresent(x >> 4, z >> 4);
        if (ca != null && ca.hasGeoTier()) {
            ca.copyGeologyAt(x & 15, z & 15, g);
            ca.copyReliefGeoAt(x & 15, z & 15, rg);
        } else {
            Geology.atInto(x, z, g);
            Relief.geologyInto(x, z, rg);
        }
        return basementCliffRockId(seed, x, y, z, g, rg, coreRock);
    }

    /** 零分配重载：直接消费调用方已查询的 {@code g[12]} 与 {@code rg[17]}。 */
    public static int basementCliffRockId(long seed, int x, int y, int z, double[] g, double[] rg, boolean coreRock) {
        double exhumedW = Geology.exhumedMetamorphicWeight(g, rg);
        boolean isCraton = exhumedW < 0.10
            && g[Geology.BASEMENT] >= 0.35
            && g[Geology.FOLDBELT] < 0.35;

        double warp = 5.5 * Relief.fbmPublic(seed ^ 0xA19B1L, x, z, 68.0, 2, 0.5);
        double dipCoord = y * 0.14 + 0.042 * x - 0.031 * z + warp;
        double strata = 0.5 + 0.34 * Math.sin(dipCoord) + 0.16 * Math.cos(dipCoord * 0.618 + 1.3);
        double macroTone = 0.5 + 0.5 * Relief.fbmPublic(
            seed ^ 0xA19B2L, x + 0.25 * y, z - 0.25 * y, 42.0, 2, 0.5);
        double jointN = 0.5 + 0.5 * Relief.fbmPublic(
            seed ^ 0xA19B3L, x + 0.40 * y, z + 0.15 * y, 18.0, 2, 0.5);

        double veinWave = Math.abs(Math.sin(dipCoord * 0.55 + 1.1));
        if (veinWave < 0.085 && macroTone > 0.40) {
            return (veinWave < 0.028 && jointN > 0.62) ? ROCK_CALCITE : ROCK_DIORITE;
        }
        double tone = 0.50 * strata + 0.50 * macroTone;
        if (isCraton) {
            if (tone < 0.24) return ROCK_TUFF;
            if (tone < 0.48) return ROCK_ANDESITE;
            if (tone < 0.72) return ROCK_STONE;
            return macroTone > 0.58 ? ROCK_GRANITE : ROCK_DIORITE;
        }
        if (exhumedW >= 0.10) {
            double deepThr = 0.32 * exhumedW;
            if (tone < deepThr) return ROCK_DEEPSLATE;
            if (tone < 0.50) return ROCK_TUFF;
            if (tone < 0.75) return ROCK_ANDESITE;
            return tone > 0.88 && jointN > 0.55 ? ROCK_DIORITE : ROCK_STONE;
        }
        if (tone < 0.26) return ROCK_TUFF;
        if (tone < 0.54) return ROCK_ANDESITE;
        if (tone < 0.78) return ROCK_STONE;
        return macroTone > 0.66 && jointN > 0.52 ? ROCK_GRANITE : ROCK_DIORITE;
    }

    /** 纯 Java 高山岩雪交错判定（{@code allowLowPolar=false}）。 */
    public static int[] evalAlpineSnowRockDetail(
            int x, int z, int y0,
            double h0, double hXm, double hXp, double hZm, double hZp,
            double hX4m, double hX4p, double hZ4m, double hZ4p,
            int ym, int yp, int zm, int zp,
            double windUx, double windUz, double poleSignZ, double tempLoc) {
        return evalColdSlopeSnowRockDetail(
            x, z, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
            ym, yp, zm, zp, windUx, windUz, poleSignZ, tempLoc, false);
    }

    /** 纯 Java 高山与极地冷坡岩雪交错判定（真区块、{@code BiomeMixin} 与 DH LOD 三方同源）。 */
    public static int[] evalColdSlopeSnowRockDetail(
            int x, int z, int y0,
            double h0, double hXm, double hXp, double hZm, double hZp,
            double hX4m, double hX4p, double hZ4m, double hZ4p,
            int ym, int yp, int zm, int zp,
            double windUx, double windUz, double poleSignZ, double tempLoc, boolean allowLowPolar) {
        double gx = 0.5 * (hXp - hXm), gz = 0.5 * (hZp - hZm);
        double ridge4 = h0 - 0.25 * (hX4m + hX4p + hZ4m + hZ4p);
        int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
        int[] out = new int[3];
        if (!evalColdSlopeSnowRockFromGrad(
                x, z, y0, gx, gz, ridge4, minNb, windUx, windUz, poleSignZ, tempLoc, allowLowPolar, out)) {
            return null;
        }
        return out;
    }

    /** 零分配梯度入口（供 DH 任意步长 LOD 与区块热路径复用，保证与 {@link #evalColdSlopeSnowRockDetail} 公式逐位一致）。 */
    public static boolean evalColdSlopeSnowRockFromGrad(
            int x, int z, int y0,
            double gx, double gz, double ridge4, int minNb,
            double windUx, double windUz, double poleSignZ, double tempLoc, boolean allowLowPolar,
            int[] out3) {
        if (!allowLowPolar) {
            if (y0 < 145 || tempLoc > -3.5) return false;
        } else {
            if (y0 < 64 || tempLoc > (y0 >= 145 ? -3.5 : -5.5)) return false;
        }
        double slope = Math.hypot(gx, gz);
        if (slope < 0.30 && ridge4 < 0.75) return false;

        double effSlope = slope <= 0.95 ? 0.82 * slope : 0.779 + 0.36 * (slope - 0.95);
        double ridgeTerm = ridge4 >= 0.0
            ? Math.min(1.15, ridge4 / 1.7)
            : Math.max(-1.95, ridge4 / 0.85);
        double aspect = 0.0;
        if (slope > 0.14) {
            double dx = -gx / slope, dz = -gz / slope;
            double windward = dx * windUx + dz * windUz;
            double sunward = dz * (-poleSignZ);
            aspect = 0.18 * windward + 0.10 * sunward;
        }
        double altW = -0.10 * (1.0 - GeoMath.sstep01((y0 - 135.0) / 10.0))
            + 0.08 * GeoMath.sstep01((y0 - 150.0) / 45.0)
            + 0.19 * GeoMath.sstep01((y0 - 220.0) / 65.0);
        double structN = 0.28 * Relief.fbmPublic(
            MacroClimate.seed() ^ 0xA19F1L,
            x + 0.30 * y0, z - 0.30 * y0, 56.0, 2, 0.5);
        double score = effSlope + 0.68 * ridgeTerm + aspect + altW + structN;
        if (ridge4 < -0.28 && slope < 1.35) return false;
        if (score < 0.62 && !(slope >= 1.30 && ridge4 > -0.45)) return false;

        boolean coreRock = score >= 0.80 || (slope >= 1.30 && ridge4 > -0.45);
        int minFloorY = allowLowPolar ? 62 : 138;
        int yBot = coreRock ? Math.max(minFloorY, Math.min(y0 - 3, minNb + (allowLowPolar ? 0 : 1)))
                            : Math.max(minFloorY, Math.min(y0 - 1, minNb + (allowLowPolar ? 0 : 1)));
        out3[0] = coreRock ? 2 : 1;
        out3[1] = yBot;
        out3[2] = (int) Math.round(score * 1000.0);
        return true;
    }

    /** 是否属于冷坡积雪/雪帘涂装允许群系（委托 {@link ClimateZone#isColdSlopeSnow} 单一真相）。 */
    public static boolean isColdSlopeSnowBiome(ClimateZone zone) {
        return ClimateZone.isColdSlopeSnow(zone);
    }

    /**
     * 高山/极地陡崖裸岩防原版二次铺雪策略（复用 {@link ChunkAnalyticsCache} 4 环高程免除 9 次重复 {@code finalHeight}）：
     * {@code 0}=核心陡岩/刃脊/冰斗后壁（永久禁止铺雪），{@code 1}=过渡岩缘（仅留稀疏残雪），{@code 2}=常规表面（允许落雪）。
     */
    public static int alpineRockSnowPolicy(int x, int z, int ySurface) {
        if (ySurface < 64) return 2;
        boolean lowPolar = ySurface < 145;
        if (lowPolar && MacroClimate.temperatureAtHeight(x, z, ySurface) > -4.5) return 2;

        ChunkAnalyticsCache.ChunkAnalytics ca = ChunkAnalyticsCache.getIfPresent(x >> 4, z >> 4);
        int lx = x & 15, lz = z & 15;
        double h0 = ca != null ? ca.fhAt(lx, lz) : MacroErosion.finalHeight(x, z);
        if (Math.abs(ySurface - ((int) Math.ceil(h0) - 1)) > 2) return 2;
        double temp = MacroClimate.temperatureAtHeight(x, z, h0);
        if (temp > (lowPolar ? -5.5 : -3.5)) return 2;
        if (lowPolar) {
            ClimateZone zone = MacroClimate.classify(x, z, h0);
            if (zone == ClimateZone.FROZEN_RIVER || zone == ClimateZone.RIVER) {
                zone = MacroClimate.classifyMacroFast(x, z);
            }
            if (!isColdSlopeSnowBiome(zone)) return 2;
            if (!MacroClimate.isAboveSnowLine(x, z, h0)) {
                return 2;
            }
        }
        double hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p;
        if (ca != null) {
            double[] h4 = ca.fhHalo4();
            int cx4 = lx + 4, cz4 = lz + 4;
            hXm = h4[cz4 * 24 + (cx4 - 1)];
            hXp = h4[cz4 * 24 + (cx4 + 1)];
            hZm = h4[(cz4 - 1) * 24 + cx4];
            hZp = h4[(cz4 + 1) * 24 + cx4];
            hX4m = h4[cz4 * 24 + (cx4 - 4)];
            hX4p = h4[cz4 * 24 + (cx4 + 4)];
            hZ4m = h4[(cz4 - 4) * 24 + cx4];
            hZ4p = h4[(cz4 + 4) * 24 + cx4];
        } else {
            hXm = ChunkAnalyticsCache.fhAt(x - 1, z);
            hXp = ChunkAnalyticsCache.fhAt(x + 1, z);
            hZm = ChunkAnalyticsCache.fhAt(x, z - 1);
            hZp = ChunkAnalyticsCache.fhAt(x, z + 1);
            hX4m = ChunkAnalyticsCache.fhAt(x - 4, z);
            hX4p = ChunkAnalyticsCache.fhAt(x + 4, z);
            hZ4m = ChunkAnalyticsCache.fhAt(x, z - 4);
            hZ4p = ChunkAnalyticsCache.fhAt(x, z + 4);
        }
        double slope = 0.5 * Math.hypot(hXp - hXm, hZp - hZm);
        if (!lowPolar) {
            double[] ci = MacroErosion.glacialCirqueInfo(x, z);
            if (ci != null && ci[0] >= 0.86 && ci[0] <= 1.06 && slope > 1.05) return 0;
        }
        int ym = (int) Math.ceil(hXm) - 1, yp = (int) Math.ceil(hXp) - 1;
        int zm = (int) Math.ceil(hZm) - 1, zp = (int) Math.ceil(hZp) - 1;
        double[] wind = MacroClimate.windUpwindPublic(z);
        double pole = MacroClimate.poleSignZ(z);
        int[] det = evalColdSlopeSnowRockDetail(
            x, z, ySurface, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
            ym, yp, zm, zp, wind[0], wind[1], pole, temp, lowPolar);
        if (det == null) return 2;
        return det[0] >= 2 ? 0 : 1;
    }

    /** 预测外环列在 {@code buildSurface} 末期的真实表层家族编码（与区块内实块判定同源，消除跨边界雪误判）。 */
    public static byte predictHaloFamily(int x, int z, int y0) {
        ChunkAnalyticsCache.ChunkAnalytics ca = ChunkAnalyticsCache.getIfPresent(x >> 4, z >> 4);
        double h0;
        boolean submerged;
        if (ca != null) {
            int lx = x & 15, lz = z & 15;
            h0 = ca.fhAt(lx, lz);
            submerged = (y0 < 62 && ca.baseWaterTopAt(lx, lz) != WaterFill.NONE)
                || ChunkAnalyticsCache.waterTopAt(x, z) != WaterFill.NONE
                || ChunkAnalyticsCache.isLavaAt(x, z);
        } else {
            h0 = MacroErosion.finalHeight(x, z);
            submerged = (y0 < 62 && WaterFill.columnSeaOrInlandTop(x, z, h0, WaterFill.SEA) != WaterFill.NONE)
                || WaterFill.topForBed(x, z, h0, true) != WaterFill.NONE
                || WaterFill.lavaTopForBed(x, z, h0) != WaterFill.NONE;
        }
        if (submerged) return 0;

        ClimateZone cz = MacroClimate.classify(x, z, h0);
        if (cz.isVolcano() || cz == ClimateZone.RIVER || cz == ClimateZone.FROZEN_RIVER || cz.isOcean()) {
            return 0;
        }
        if (cz == ClimateZone.STONY_SHORE) {
            return (y0 >= 115 || MacroClimate.temperatureAtHeight(x, z, y0) < -1.5) ? (byte) 5 : (byte) 0;
        }
        if (Relief.badlands(x, z) > 0.35 || cz.isBadlands()) {
            return 3;
        }
        if (cz == ClimateZone.DESERT || cz == ClimateZone.BEACH || cz == ClimateZone.SNOWY_BEACH) {
            return 2;
        }
        if (cz == ClimateZone.PERIGLACIAL_BARRENS) {
            return 5;
        }
        if (cz == ClimateZone.STONY_PEAKS) {
            if (y0 >= 145) {
                double tLoc = MacroClimate.temperatureAtHeight(x, z, y0);
                if (tLoc <= -3.5 && MacroClimate.isAboveSnowLine(x, z, y0)
                        && alpineRockSnowPolicy(x, z, y0) != 0) {
                    return 4;
                }
            }
            return 5;
        }
        if (cz == ClimateZone.SNOWY_SLOPES || cz == ClimateZone.JAGGED_PEAKS || cz == ClimateZone.FROZEN_PEAKS) {
            return alpineRockSnowPolicy(x, z, y0) == 0 ? (byte) 5 : (byte) 4;
        }
        if (cz == ClimateZone.GROVE) {
            return 4;
        }
        if (cz == ClimateZone.ICE_SPIKES) {
            int[] bi = BlueIcePlanner.sampleColumnForLod(MacroClimate.seed(), x, z, y0, 0.05);
            if (bi != null && (bi[1] == BlueIcePlanner.ACT_BLUE_ICE
                    || bi[1] == BlueIcePlanner.ACT_PACKED_ICE
                    || bi[1] == BlueIcePlanner.ACT_ICE)) {
                return 6;
            }
            return 4;
        }
        if (cz == ClimateZone.TEMPERATE_STEPPE && y0 <= 220) {
            double elevFade = 1.0 - GeoMath.sstep01((y0 - 200.0) / 20.0);
            double n = (0.5 + 0.5 * Relief.fbmPublic(MacroClimate.seed() ^ 0x57E901L, x, z, 24.0, 2, 0.5)) * elevFade;
            if (n > 0.72) {
                return (y0 >= 115 || MacroClimate.temperatureAtHeight(x, z, y0) < -1.5) ? (byte) 5 : (byte) 0;
            }
            return 1;
        }
        if (cz == ClimateZone.WINDSWEPT_HILLS || cz == ClimateZone.WINDSWEPT_GRAVELLY_HILLS
                || cz == ClimateZone.WINDSWEPT_SAVANNA) {
            double nS = Relief.fbmPublic(MacroClimate.seed() ^ 0x50F01L, x, z, 28.0, 2, 0.5);
            boolean rockyPatch = switch (cz) {
                case WINDSWEPT_HILLS -> nS >= 0.1212;
                case WINDSWEPT_GRAVELLY_HILLS -> nS >= 0.26 || nS < -0.26;
                case WINDSWEPT_SAVANNA -> nS >= 0.06;
                default -> false;
            };
            if (rockyPatch) {
                return (y0 >= 115 || MacroClimate.temperatureAtHeight(x, z, y0) < -1.5) ? (byte) 5 : (byte) 0;
            }
            return 1;
        }
        return 1;
    }

    /**
     * 火山岩性演化阶段码（与 {@code MacroHydro}/{@code Relief.youngVolcanoFade} 的 {@code j} 年龄轴对齐）：
     * 0=背景古火山残余，3=破火山口；10/11=活火山(热点/岛弧)；20/21=轻侵蚀死火山(热点/岛弧)；30/31=深度侵蚀老死火山(外坡/中央火山颈)。
     */
    public static int volcanoLithologyStage(int x, int z) {
        int bestStage = 0;
        int bestPrio = -1;
        double bestQ = Double.MAX_VALUE;
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
            int stage;
            int prio;
            if (vo.length > 7 && vo[7] == 2) {
                double re = MacroTerrain.calderaRe(vo[0], vo[1], vo[2], MacroTerrain.volcanoKey(vo), x, z);
                if (re >= 1.35 && q >= 1.0) continue;
                stage = 3;
                prio = 3;
                q = Math.min(q, re);
            } else {
                if (q >= 1.0) continue;
                int j = (int) Math.round(vo[4]);
                boolean isArc = vo.length > 7 && vo[7] == 1;
                if (j == 0) {
                    stage = isArc ? 11 : 10;
                    prio = 5;
                } else if (j == 1) {
                    stage = isArc ? 21 : 20;
                    prio = 4;
                } else if (!isArc && q < 0.28) {
                    stage = 31;
                    prio = 2;
                } else {
                    stage = 30;
                    prio = 1;
                }
            }
            if (prio > bestPrio || (prio == bestPrio && q < bestQ)) {
                bestPrio = prio;
                bestQ = q;
                bestStage = stage;
            }
        }
        return bestStage;
    }

    // ==================== 二、统一 MC BlockState 材质解析（真区块与 DH LOD 单一真相） ====================

    /** 将 {@link #basementCliffRockId} 返回值映射为对应方块状态。 */
    public static BlockState basementRockState(int rockId) {
        return switch (rockId) {
            case ROCK_ANDESITE -> States.ANDESITE;
            case ROCK_TUFF -> States.TUFF;
            case ROCK_DEEPSLATE -> States.DEEPSLATE;
            case ROCK_COBBLED_DEEPSLATE -> States.COBBLED_DEEPSLATE;
            case ROCK_COBBLESTONE -> States.COBBLESTONE;
            case ROCK_DIORITE -> States.DIORITE;
            case ROCK_CALCITE -> States.CALCITE;
            case ROCK_SMOOTH_BASALT -> States.SMOOTH_BASALT;
            case ROCK_GRANITE -> States.GRANITE;
            default -> States.STONE;
        };
    }

    /**
     * 统一陡崖 / 高山 / 海蚀崖基岩解析器（合并原 {@code slopeRockBlock}、{@code alpineRockBlock} 与 DH {@code pickCliffRockBlock}）：
     * <ul>
     *   <li>{@code volcanoStage < 0} 时在火山岩省内自动求取 {@link #volcanoLithologyStage(int, int)}；</li>
     *   <li>彻底消除原先 3 处碳酸盐、碎屑沉积与火山崖壁岩性漂移，并修复 {@code alpineRockBlock} 死变量 {@code highDark=false}。</li>
     * </ul>
     */
    public static BlockState resolveCliffRock(long seed, int x, int y, int z,
                                              double[] g, double[] rg,
                                              boolean steepRock, boolean coreRock, boolean alpineMode,
                                              double scoreOrPatch, int volcanoStage) {
        boolean volc = g[Geology.VOLC] >= 0.35;
        boolean carbonate = !volc && g[Geology.CARBONATE] >= 0.35;
        boolean sed = !volc && !carbonate && g[Geology.SED] >= 0.45
            && (!alpineMode || (g[Geology.FOLDBELT] < 0.30 && g[Geology.SUTURE] < 0.30));
        int vStage = volc ? (volcanoStage >= 0 ? volcanoStage : volcanoLithologyStage(x, z)) : 0;

        if (!steepRock) {
            double rockN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x510FL, x, z, 18.0, 2, 0.5);
            if (volc) {
                if (vStage == 10) {
                    return rockN < 0.42 ? States.TUFF : rockN < 0.82 ? States.BASALT : States.BLACKSTONE;
                }
                if (vStage == 11 || vStage == 20) {
                    return rockN < 0.40 ? States.TUFF : rockN < 0.68 ? States.ANDESITE
                        : rockN < 0.88 ? States.BASALT : States.GRAVEL;
                }
                return rockN < 0.45 ? States.ANDESITE : rockN < 0.72 ? States.TUFF
                    : rockN < 0.90 ? States.STONE : States.GRAVEL;
            }
            if (carbonate) {
                return rockN < 0.52 ? States.STONE : rockN < 0.84 ? States.CALCITE : States.GRAVEL;
            }
            if (sed) {
                return rockN < 0.52 ? States.SANDSTONE
                    : rockN < 0.82 ? (g[Geology.ARID] >= 0.45 ? States.TERRACOTTA : States.STONE)
                    : States.GRAVEL;
            }
            return rockN < 0.54 ? States.STONE : rockN < 0.84 ? States.ANDESITE : States.GRAVEL;
        }

        if (volc) {
            if (alpineMode) {
                double macroTone = 0.5 + 0.5 * Relief.fbmPublic(
                    seed ^ 0xA19B2L, x + 0.2 * y, z - 0.2 * y, 42.0, 2, 0.5);
                if (vStage == 10 || vStage == 11 || vStage == 20 || vStage == 31) {
                    if (coreRock && scoreOrPatch >= 1.15) {
                        return macroTone < 0.35 ? States.BLACKSTONE
                            : macroTone < 0.78 ? States.BASALT : States.TUFF;
                    }
                    return macroTone < 0.52 ? States.BASALT
                        : macroTone < 0.84 ? States.TUFF : States.ANDESITE;
                }
                return macroTone < 0.42 ? States.ANDESITE
                    : macroTone < 0.74 ? States.TUFF
                    : macroTone < 0.90 ? States.BASALT : States.STONE;
            }
            double bodyN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5110L, x + 0.25 * y, z - 0.25 * y, 26.0, 2, 0.5);
            int colCell = Math.floorMod((x * 73856093) ^ (z * 19349663), 17);
            int tierBand = (Geology.strataBand(x, z, y) + Math.floorDiv(y, 12)) & 3;
            if (vStage == 10 || vStage == 20 || vStage == 31) {
                if (tierBand == 1 && colCell < 10) return States.BASALT;
                if (colCell < 5) return States.SMOOTH_BASALT;
                if (colCell < 12) return States.BASALT;
                if (vStage == 10) {
                    return colCell < 15 ? States.BLACKSTONE : States.TUFF;
                }
                return colCell < 15 ? States.TUFF : States.ANDESITE;
            }
            if (vStage == 11) {
                return bodyN < 0.45 ? States.ANDESITE : bodyN < 0.78 ? States.BASALT : States.TUFF;
            }
            if (vStage == 21 && colCell < 2) {
                return States.SMOOTH_BASALT;
            }
            return bodyN < 0.44 ? States.ANDESITE : bodyN < 0.74 ? States.TUFF : States.STONE;
        }

        if (carbonate) {
            int band = Geology.strataBand(x, z, y);
            return band == 0 ? States.CALCITE
                : band == 3 ? States.ANDESITE
                : band == 2 ? States.DIORITE
                : States.STONE;
        }

        if (sed) {
            int sBand = Geology.strataBand(x, z, y);
            boolean aridSed = g[Geology.ARID] >= 0.55;
            boolean semiArid = g[Geology.ARID] >= 0.45;
            if (alpineMode) {
                return sBand == 0 ? (aridSed ? States.RED_SANDSTONE : States.SANDSTONE)
                    : sBand == 1 ? States.STONE
                    : sBand == 2 ? States.TUFF
                    : (aridSed ? States.RED_SANDSTONE : States.SANDSTONE);
            }
            return sBand == 0 ? (aridSed ? States.SMOOTH_RED_SANDSTONE : States.SMOOTH_SANDSTONE)
                : sBand == 1 ? (aridSed ? States.RED_SANDSTONE : States.SANDSTONE)
                : sBand == 3 ? (aridSed ? States.SMOOTH_RED_SANDSTONE : States.TERRACOTTA)
                : (semiArid ? States.TERRACOTTA : States.STONE);
        }

        return basementRockState(basementCliffRockId(seed, x, y, z, g, rg, coreRock));
    }

    /** 退缩咸水湖蒸发岩盐滩热力学统一门控（Wave 4E/4F：{@code AI < 0.28 + T >= 2..6°C + PET >= 650..900}，真区块与 DH 零漂移）。 */
    public static BlockState resolveLakeShoreEvaporite(long seed, int x, int y0, int z,
                                                       double eqLv, double paleoFill, double slope,
                                                       double tempLoc, double[] wbScratch) {
        double n1 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E1L, x, z, 15.0, 2, 0.5);
        double n2 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E2L, x, z, 7.0, 2, 0.5);
        double noise = 0.68 * n1 + 0.32 * n2;
        return resolveLakeShoreEvaporite(seed, x, y0, z, eqLv, paleoFill, slope, tempLoc, noise, wbScratch);
    }

    /** 复用调用方已计算的岸线噪声 {@code noise} 的蒸发岩盐滩热力学门控（不触发返回 {@code null}）。 */
    public static BlockState resolveLakeShoreEvaporite(long seed, int x, int y0, int z,
                                                       double eqLv, double paleoFill, double slope,
                                                       double tempLoc, double noise, double[] wbScratch) {
        double above = y0 - eqLv;
        if (above < -0.5 || slope > 2.0 || tempLoc < 2.0) return null;
        MacroClimate.waterBalanceMmInto(x, z, y0, wbScratch);
        double petMm = wbScratch[1];
        double ai = wbScratch[0] / Math.max(15.0, petMm);
        double aiT = GeoMath.clamp01((0.28 - ai) / 0.16);
        double tempT = GeoMath.clamp01((tempLoc - 2.0) / 4.0);
        double petT = GeoMath.clamp01((petMm - 650.0) / 250.0);
        double evapW = GeoMath.sstep01(aiT) * GeoMath.sstep01(tempT) * GeoMath.sstep01(petT);
        if (evapW <= 0.05) return null;
        double capH = Math.min(4.0, Math.max(0.0, paleoFill - eqLv)) * evapW;
        double outerEdge = capH + 0.75 * (noise - 0.5);
        if (above > outerEdge) return null;
        double innerLim = 1.8 * evapW + 0.45 * (noise - 0.5);
        if (above <= innerLim && slope <= 1.0) {
            double crustN = noise + 0.12 * (above / Math.max(0.5, innerLim));
            return crustN < 0.64 ? States.CALCITE
                : crustN < 0.86 ? States.CLAY
                : States.SAND;
        }
        double outFrac = GeoMath.clamp01((above - innerLim) / Math.max(0.6, capH - innerLim));
        if (noise > outFrac * 0.72) {
            return outFrac < 0.35
                ? (noise < 0.45 ? States.CLAY : (noise < 0.78 ? States.SAND : States.CALCITE))
                : (noise < 0.52 ? States.SAND : States.PACKED_MUD);
        }
        return null;
    }

    /** 干旱戈壁砾漠/岩漠统一材质解析（覆盖度不足返回 {@code null}，真区块与 DH 同源）。 */
    public static BlockState resolveHamadaBlock(long seed, int x, int y0, int z,
                                                double erg, double chunkBasement, boolean isRedSand) {
        if (erg < 0.0 || erg > 0.45) return null;
        double coastFade = y0 < 62 ? 1.0 : GeoMath.sstep01((y0 - 65.5) / 5.5);
        double hamW = GeoMath.sstep01((0.45 - erg) / 0.14);
        double effW = hamW * coastFade;
        if (effW <= 0.04) return null;

        double drift = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A1L, x * 0.68, z * 1.12, 56.0, 2, 0.5);
        double cover = effW * (0.35 + 0.95 * drift);
        if (cover < 0.38) return null;

        double matN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A2L, x * 0.78, z * 1.05, 26.0, 2, 0.5);
        double detail = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A3L, x, z, 9.0, 2, 0.5);
        double jit = (colHash01(seed, x, z, 0x4A3A4L) - 0.5) * 0.07;
        double m = GeoMath.clamp01(0.68 * matN + 0.32 * detail + jit);
        double edgeBias = GeoMath.sstep01((cover - 0.38) / 0.32);
        double v = m * (0.28 + 0.72 * edgeBias);

        if (isRedSand) {
            return v < 0.24 ? States.SMOOTH_RED_SANDSTONE
                : v < 0.46 ? States.RED_SANDSTONE
                : v < 0.65 ? States.ORANGE_TERRACOTTA
                : v < 0.82 ? States.TERRACOTTA
                : v < 0.93 ? States.PACKED_MUD
                : (y0 >= 70 ? States.COARSE_DIRT : States.BROWN_TERRACOTTA);
        }
        return v < 0.24 ? States.SMOOTH_SANDSTONE
            : v < 0.46 ? States.SANDSTONE
            : v < 0.63 ? States.LIGHT_GRAY_TERRACOTTA
            : v < 0.79 ? States.PACKED_MUD
            : v < 0.89 ? (chunkBasement > 0.55 ? States.DRIPSTONE_BLOCK : States.TERRACOTTA)
            : v < 0.95 ? (y0 >= 72 ? States.COARSE_DIRT : States.PACKED_MUD)
            : (y0 >= 82 && erg <= 0.32 ? States.GRAVEL : States.PACKED_MUD);
    }

    /** 桌山/方山/特普伊悬崖立面统一材质（真区块与 DH 同源）。 */
    public static BlockState resolveTablelandCliffBlock(long seed, int x, int y, int z, boolean aridMesa, boolean tepui) {
        int band = Geology.strataBand(x, z, y);
        double hard = Geology.strataHardness(x, z, y);
        if (aridMesa) {
            return switch (band) {
                case 0 -> States.SMOOTH_SANDSTONE;
                case 1 -> States.SANDSTONE;
                case 3 -> hard > 0.72 ? States.SMOOTH_RED_SANDSTONE : States.ORANGE_TERRACOTTA;
                default -> hard < 0.22 ? States.BROWN_TERRACOTTA : States.TERRACOTTA;
            };
        }
        if (tepui) {
            if (Relief.fbmPublic(seed ^ 0x7E901L, x, z, 14.0, 2, 0.5) > 0.35) {
                return States.MOSSY_COBBLESTONE;
            }
            return band == 0 ? States.SMOOTH_SANDSTONE
                : (band == 1 || band == 3) ? States.SANDSTONE
                : States.STONE;
        }
        return band == 0 ? States.CALCITE
            : band == 3 ? States.DRIPSTONE_BLOCK
            : band == 2 ? States.LIGHT_GRAY_TERRACOTTA
            : States.STONE;
    }

    /** 桌山/方山/特普伊平顶帽岩统一材质（真区块与 DH 同源）。 */
    public static BlockState resolveTablelandSummitBlock(long seed, int x, int z, double d, boolean aridMesa, boolean tepui) {
        double r = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCA90C1L, x, z, 20.0, 2, 0.5);
        if (aridMesa) {
            return r < 0.32 ? States.SMOOTH_SANDSTONE
                : r < 0.62 ? States.SANDSTONE
                : r < 0.86 ? States.TERRACOTTA
                : States.RED_SAND;
        }
        if (tepui) {
            return r < 0.30 ? States.SMOOTH_SANDSTONE
                : r < 0.54 ? States.SANDSTONE
                : r < 0.86 ? States.MOSS_BLOCK
                : States.PODZOL;
        }
        if (d < 7.0) {
            return r < 0.50 ? States.STONE : r < 0.80 ? States.CALCITE : States.GRAVEL;
        }
        return r < 0.58 ? States.GRASS_BLOCK : r < 0.82 ? States.MOSS_BLOCK : States.COARSE_DIRT;
    }

    /** 桌山麓坡碎石裙统一材质（未触发返回 {@code null}）。 */
    public static BlockState resolveTablelandScreeBlock(long seed, int x, int z, double w, double d, double hw, boolean aridMesa) {
        if (d < -34.0) return null;
        double pScree = 0.76 * w * GeoMath.sstep01((d + 34.0) / Math.max(2.0, 34.0 - hw - 1.5));
        double sEdge = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x7A105L, x, z, 16.0, 2, 0.5);
        if (sEdge >= pScree) return null;
        if (aridMesa) {
            return sEdge < pScree * 0.55 ? States.SANDSTONE : States.GRAVEL;
        }
        return sEdge < pScree * 0.55 ? States.ANDESITE : States.GRAVEL;
    }

    /** 恶地彩色陶瓦层带（与 3D {@code Geology.strataWarp} 同源）。 */
    public static BlockState resolveBadlandsTerracottaBand(int x, int y, int z) {
        int bandY = Math.floorMod(y + (int) Math.round(Geology.strataWarp(x, z) * 0.5), 16);
        return switch (bandY) {
            case 0, 7, 13 -> States.ORANGE_TERRACOTTA;
            case 2, 10 -> States.YELLOW_TERRACOTTA;
            case 4 -> States.WHITE_TERRACOTTA;
            case 5, 11 -> States.RED_TERRACOTTA;
            case 8 -> States.LIGHT_GRAY_TERRACOTTA;
            case 9, 14 -> States.BROWN_TERRACOTTA;
            default -> States.TERRACOTTA;
        };
    }

    /**
     * 恶地三群系顶面统一解析（供 DH LOD 与真区块表层分异共用，彻底消除 DH 恶地单色平刷）：
     * <ul>
     *   <li>{@code ERODED_BADLANDS}：全高程彩色陶瓦条带 + {@code strataHardness >= 0.72} 红砂岩硬帽；</li>
     *   <li>{@code BADLANDS}：低谷（{@code y < 76}）保留宽阔红沙，高台陡坡露彩色条带陶瓦与红砂岩脊；</li>
     *   <li>{@code WOODED_BADLANDS}：平顶（{@code y >= 95 && slope <= 0.65}）草土/粗泥土林帽，陡崖对称剥露条带陶瓦与红砂岩。</li>
     * </ul>
     */
    public static BlockState resolveBadlandsSurface(long seed, ClimateZone badlandsZone, int x, int y0, int z,
                                                    double slope, int surfaceDepth) {
        double hard = Geology.strataHardness(x, z, y0);
        if (badlandsZone == ClimateZone.ERODED_BADLANDS) {
            if (y0 >= 64) {
                if (hard >= 0.72) {
                    return hard >= 0.82 ? States.SMOOTH_RED_SANDSTONE : States.RED_SANDSTONE;
                }
                return resolveBadlandsTerracottaBand(x, y0, z);
            }
            return States.RED_SAND;
        }
        if (badlandsZone == ClimateZone.WOODED_BADLANDS) {
            if (y0 >= 95 + surfaceDepth && slope <= 0.65) {
                double sn = Relief.fbmPublic(seed ^ 0xB4D101L, x, z, 28.0, 2, 0.5);
                if (inBadlandsCoarseStripe(sn)) return States.COARSE_DIRT;
                return States.GRASS_BLOCK;
            }
            if (slope > 0.65 || y0 >= 76 + surfaceDepth) {
                if (hard >= 0.75) return States.RED_SANDSTONE;
                return resolveBadlandsTerracottaBand(x, y0, z);
            }
            return States.RED_SAND;
        }
        // BADLANDS
        if (y0 >= 76 + surfaceDepth) {
            if (slope >= 0.75 && hard >= 0.78) return States.RED_SANDSTONE;
            double sn = Relief.fbmPublic(seed ^ 0xB4D101L, x, z, 28.0, 2, 0.5);
            if (inBadlandsCoarseStripe(sn)) return States.TERRACOTTA;
            return resolveBadlandsTerracottaBand(x, y0, z);
        }
        return States.RED_SAND;
    }

    private static boolean inBadlandsCoarseStripe(double sn) {
        return (sn >= -0.909 && sn <= -0.5454)
            || (sn >= -0.1818 && sn <= 0.1818)
            || (sn >= 0.5454 && sn <= 0.909);
    }

    /** 按母岩岩性与气候分异选取海滩 / 障壁岛 / 沙嘴 / 前沙丘沉积方块（真区块与 DH LOD 共用）。 */
    public static BlockState resolveCoastalSediment(long seed, int x, int y, int z, double[] g, double temp,
                                                    boolean subsurface, boolean foredune, boolean forceVolcanic) {
        double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5EDB4L, x, z, 15.0, 2, 0.5);
        if (forceVolcanic || g[Geology.VOLC] >= 0.45) {
            if (subsurface) return States.GRAVEL;
            int vStage = volcanoLithologyStage(x, z);
            if (forceVolcanic || vStage == 10 || vStage == 11 || vStage == 20) {
                if (foredune) {
                    return n < 0.68 ? States.GRAVEL : n < 0.88 ? States.BASALT : States.TUFF;
                }
                return n < 0.48 ? States.GRAVEL : n < 0.76 ? States.BASALT
                    : n < 0.90 ? States.BLACKSTONE : States.TUFF;
            }
            return n < 0.62 ? States.GRAVEL : n < 0.86 ? States.BASALT : States.TUFF;
        }
        if (temp < 3.0) {
            if (subsurface) return States.GRAVEL;
            if (foredune) {
                return n < 0.84 ? States.GRAVEL : States.COARSE_DIRT;
            }
            return n < 0.72 ? States.GRAVEL : n < 0.88 ? States.ANDESITE : States.STONE;
        }
        if (g[Geology.ARID] >= 0.55 && g[Geology.SED] >= 0.35 && g[Geology.CARBONATE] < 0.35) {
            return n < 0.78 ? States.RED_SAND : States.SAND;
        }
        if (!subsurface && !foredune && g[Geology.CARBONATE] >= 0.38 && temp >= 16.0 && n > 0.82) {
            return States.CALCITE;
        }
        return States.SAND;
    }

    /** 珊瑚环礁群落种号（5 种原版珊瑚按 Voronoi 斑块同源分布）。 */
    public static int coralColonySpecies(long seed, int x, int z) {
        final double cell = 11.0;
        double wx = x + 1.5 * Relief.fbmPublic(seed ^ 0xC02C0L, x, z, 14.0, 2, 0.5);
        double wz = z + 1.5 * Relief.fbmPublic(seed ^ 0xC02C1L, x, z, 14.0, 2, 0.5);
        long cx0 = (long) Math.floor(wx / cell), cz0 = (long) Math.floor(wz / cell);
        double dBest = 1e9;
        long bestX = cx0, bestZ = cz0;
        for (long oz = cz0 - 1; oz <= cz0 + 1; oz++) {
            for (long ox = cx0 - 1; ox <= cx0 + 1; ox++) {
                double px = (ox + 0.20 + 0.60 * colHash01(seed, ox, oz, 0xC02C2L)) * cell;
                double pz = (oz + 0.20 + 0.60 * colHash01(seed, ox, oz, 0xC02C3L)) * cell;
                double dSq = (wx - px) * (wx - px) + (wz - pz) * (wz - pz);
                if (dSq < dBest) {
                    dBest = dSq;
                    bestX = ox;
                    bestZ = oz;
                }
            }
        }
        return (int) (colHash01(seed, bestX, bestZ, 0xC02C4L) * 5.0) % 5;
    }

    /** 热带下沉热点珊瑚环礁分带表层材质（1=出水白沙/草皮礁岛，2=珊瑚礁盘，3=珊瑚砂/方解石潟湖；不命中返回 {@code null}）。 */
    public static BlockState resolveCoralAtollSurfaceBlock(long seed, int x, int y0, int z, int atollZone, boolean turbid) {
        if (atollZone == 1 && y0 >= 63) {
            double green = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xC02B1L, x, z, 14.0, 2, 0.5);
            return (y0 >= 65 || (y0 == 64 && green > 0.44)) ? States.GRASS_BLOCK : States.SAND;
        }
        if (atollZone == 2 && y0 >= 55 && y0 <= 62) {
            double reefPatch = Relief.fbmPublic(seed ^ 0xC02A1L, x, z, 13.0, 2, 0.5);
            if (!turbid && reefPatch > -0.05) {
                int sp = coralColonySpecies(seed, x, z);
                return y0 >= 62 ? States.DEAD_CORAL[sp] : States.LIVE_CORAL[sp];
            }
            return turbid ? States.MUD : States.SAND;
        }
        if (atollZone == 3 && y0 < 62) {
            double bar = Relief.fbmPublic(seed ^ 0xC02A3L, x, z, 22.0, 2, 0.5);
            return bar > 0.38 ? States.CALCITE : States.SAND;
        }
        return null;
    }

    /** 山麓冰川指状湖下游弧形终碛堤坝表层统一材质（真区块与 DH 同源）。 */
    public static BlockState resolvePiedmontMoraineBlock(long seed, int x, int z) {
        double t = 0.5 + 0.34 * Relief.fbmPublic(seed ^ 0x91ED2L, x, z, 18.0, 2, 0.5)
            + 0.16 * Relief.fbmPublic(seed ^ 0x91ED3L, x, z, 8.0, 2, 0.5);
        return t < 0.28 ? States.GRAVEL
            : t < 0.48 ? States.COBBLESTONE
            : t < 0.70 ? States.ANDESITE
            : t < 0.86 ? States.TUFF
            : States.COARSE_DIRT;
    }

    /** 山前泉眼绿洲与岩溶接触泉表层统一材质（真区块与 DH 同源，不覆盖返回 {@code null}）。 */
    public static BlockState resolvePiedmontSpringBlock(long seed, int x, int z,
                                                        boolean fanToe, boolean submerged, double springW) {
        double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x594E51L, x, z, 11.0, 2, 0.5);
        if (submerged) {
            return fanToe
                ? (n < 0.48 ? States.SAND : (n < 0.80 ? States.CLAY : States.GRAVEL))
                : (n < 0.44 ? States.CALCITE : (n < 0.78 ? States.GRAVEL : States.COBBLESTONE));
        }
        if (springW <= 0.15) return null;
        if (fanToe) {
            if (springW + 0.25 * (n - 0.5) <= 0.22) return null;
            return n < 0.52 ? States.GRASS_BLOCK
                : n < 0.72 ? States.MOSS_BLOCK
                : n < 0.88 ? States.MUD : States.COARSE_DIRT;
        }
        return n < 0.34 ? States.CALCITE
            : n < 0.62 ? States.MOSS_BLOCK
            : n < 0.84 ? States.MOSSY_COBBLESTONE : States.GRAVEL;
    }

    /** 阿尔卑斯冰斗终碛岩带表层材质（真区块与 DH 同源）。 */
    public static BlockState resolveAlpineMoraineTillBlock(long seed, int x, int z) {
        double t = 0.5 + 0.34 * Relief.fbmPublic(seed ^ 0x61A31L, x, z, 20.0, 2, 0.5)
            + 0.16 * Relief.fbmPublic(seed ^ 0x61A39L, x, z, 9.0, 2, 0.5);
        return t < 0.30 ? States.STONE
            : t < 0.60 ? States.ANDESITE
            : t < 0.82 ? States.TUFF
            : States.GRAVEL;
    }

    /** 冰斗陡峭后壁裸岩材质（真区块与 DH 同源）。 */
    public static BlockState resolveAlpineCirqueWallBlock(long seed, int x, int y0, int z, double[] g, double[] rg) {
        if (g[Geology.VOLC] < 0.35 && g[Geology.CARBONATE] < 0.35) {
            return basementRockState(basementCliffRockId(seed, x, y0, z, g, rg, true));
        }
        double rw = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A32L, x, z, 12.0, 2, 0.5);
        return rw < 0.45 ? States.STONE : rw < 0.78 ? States.ANDESITE : States.TUFF;
    }

    /**
     * 山谷冰川与冰斗干冰舌统一材质解析（真区块与 DH 同源）：
     * 返回地表方块，若 {@code outSnowLayers1 != null} 则写入建议顶雪层数（{@code 0} 表示无雪或清雪）。
     */
    public static BlockState resolveAlpineGlacierBlock(long seed, int x, int y0, int z,
                                                       double tempLoc, double slope, double concave,
                                                       double[] ci, double qIce16, double gEff,
                                                       boolean inCirqueGlacier, double edgeNoise,
                                                       int[] outSnowLayers1) {
        double firn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A36L, x, z, 26.0, 2, 0.5);
        if (!inCirqueGlacier && gEff < 0.72) {
            if (gEff < 0.42) {
                BlockState res;
                if (gEff > 0.28 && edgeNoise > 0.55) {
                    res = States.SNOW_BLOCK;
                } else {
                    double morPatch = 0.5 + 0.45 * Relief.fbmPublic(seed ^ 0x61A33L, x, z, 12.0, 2, 0.5);
                    res = morPatch < 0.40 ? States.ANDESITE : morPatch < 0.72 ? States.TUFF : States.GRAVEL;
                }
                if (outSnowLayers1 != null) {
                    outSnowLayers1[0] = (gEff > 0.20 || edgeNoise > 0.45) ? (gEff > 0.30 ? 2 : 1) : 0;
                }
                return res;
            }
            BlockState midB = firn < 0.32 ? States.PACKED_ICE : States.SNOW_BLOCK;
            if (outSnowLayers1 != null) {
                outSnowLayers1[0] = midB == States.SNOW_BLOCK ? (tempLoc < -9.0 ? 2 : 1) : 0;
            }
            return midB;
        }
        double iceCore = (inCirqueGlacier && ci != null && ci[0] < 0.58) || qIce16 >= 8.0 || concave >= 0.55 ? 1.0 : 0.4;
        double wx = x + 9.0 * Relief.fbmPublic(seed ^ 0x61A35L, x, z, 28.0, 2, 0.5);
        double wz = z + 9.0 * Relief.fbmPublic(seed ^ 0x61A37L, x, z, 28.0, 2, 0.5);
        double crevRidge = 1.0 - Math.abs(Relief.fbmPublic(seed ^ 0x61A38L, wx * 0.7, wz * 1.1, 18.0, 2, 0.5));
        if (crevRidge > 0.90 || (iceCore > 0.75 && firn < 0.36)) {
            if (outSnowLayers1 != null) outSnowLayers1[0] = 0;
            return States.BLUE_ICE;
        }
        if (crevRidge > 0.78 || firn < 0.46) {
            if (outSnowLayers1 != null) outSnowLayers1[0] = 0;
            return States.PACKED_ICE;
        }
        if (outSnowLayers1 != null) {
            outSnowLayers1[0] = firn < 0.62 ? (tempLoc < -9.0 ? 2 : 1) : (tempLoc < -9.5 ? 3 : 2);
        }
        return States.SNOW_BLOCK;
    }

    /** 辫状河心滩、植被河心洲、月牙点坝与牛轭沼泽统一表层材质解析（不命中返回 {@code null}，真区块与 DH 共用）。 */
    public static BlockState resolveBraidBarBlock(long seed, int x, int z, double[] rmc, double h0,
                                                  double tLoc, double pLoc, boolean badlandsEnv, boolean oxbowMarsh) {
        boolean inRiv = rmc != null && rmc.length >= 7;
        double islandCore = inRiv ? rmc[6] : 0.0;
        boolean riverIsland = islandCore > 0.0 && h0 >= rmc[2] - 0.15;
        boolean bar = !riverIsland && inRiv && rmc[0] <= rmc[1];
        double pSand = 0.0;
        if (!riverIsland && inRiv && !bar) {
            double sh = rmc[3];
            double uSand = GeoMath.sstep01((sh - 0.36) / 0.50);
            if (uSand > 0.0) {
                double jit = 0.80 + 0.30 * Relief.fbmPublic(seed ^ 0x5A2DL, x, z, 14.0, 2, 0.5);
                double sandReach = (2.6 + 0.45 * rmc[1]) * uSand * jit;
                double rem = sandReach - (rmc[0] - rmc[1]);
                if (rem > 0.0) {
                    double hDiff = h0 - rmc[2];
                    if (hDiff <= 1.45) {
                        pSand = GeoMath.sstep01(rem / 1.4) * (1.0 - GeoMath.sstep01((hDiff - 0.65) / 0.80));
                    }
                }
            }
        }
        boolean pointBar = false;
        boolean pointBarFringe = false;
        if (pSand > 0.0) {
            double edgeN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A2EL, x, z, 10.0, 2, 0.5);
            double score = pSand + 0.28 * (edgeN - 0.5);
            pointBar = pSand >= 0.85 || score >= 0.52;
            pointBarFringe = !pointBar && score >= 0.26;
        }
        if (!riverIsland && !bar && !pointBar && !pointBarFringe && !oxbowMarsh) return null;

        double hDiffSafe = inRiv ? (h0 - rmc[2]) : 1.0;
        if (riverIsland) {
            if (islandCore >= 0.32 && hDiffSafe >= 0.8) {
                double mi = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x151A02L, x, z, 13.0, 2, 0.5);
                if (tLoc < 2.0) {
                    return mi < 0.55 ? States.COARSE_DIRT : States.GRASS_BLOCK;
                }
                return mi < 0.78 ? States.GRASS_BLOCK : States.COARSE_DIRT;
            }
            double mr = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x151A01L, x, z, 11.0, 2, 0.5);
            if (badlandsEnv) return mr < 0.45 ? States.TERRACOTTA : States.RED_SAND;
            if (hDiffSafe < 0.35) {
                return mr < 0.34 ? States.CLAY : mr < 0.68 ? States.MUD : mr < 0.86 ? States.SAND : States.GRAVEL;
            }
            return mr < 0.34 ? States.SAND : mr < 0.68 ? States.GRAVEL : mr < 0.86 ? States.CLAY : States.MUD;
        }
        if (bar) {
            double mb = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB4A1DL, x, z, 12.0, 2, 0.5);
            if (badlandsEnv) return mb < 0.45 ? States.TERRACOTTA : States.RED_SAND;
            if (tLoc < 2.0) {
                if (hDiffSafe < 0.35 && mb > 0.72) return States.CLAY;
                return mb < 0.52 ? States.GRAVEL : mb < 0.76 ? States.COARSE_DIRT : States.ANDESITE;
            }
            if (pLoc < 0.36) {
                return mb < 0.46 ? States.SAND : mb < 0.84 ? States.GRAVEL : States.COARSE_DIRT;
            }
            if (hDiffSafe < 0.35 && mb > 0.78) return States.MUD;
            return mb < 0.48 ? States.GRAVEL : mb < 0.72 ? States.SAND : States.COARSE_DIRT;
        }
        if (pointBar) {
            double mc = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB4A1EL, x, z, 10.0, 2, 0.5);
            if (badlandsEnv) return mc < 0.25 ? States.TERRACOTTA : States.RED_SAND;
            if (tLoc < 2.0) return mc < 0.65 ? States.GRAVEL : States.COARSE_DIRT;
            if (pLoc >= 0.45) {
                if (hDiffSafe < 0.45 && mc > 0.68) return States.CLAY;
                return mc < 0.34 ? States.SAND : mc < 0.64 ? States.GRAVEL
                    : mc < 0.84 ? States.MUD : States.COARSE_DIRT;
            }
            return (pLoc < 0.25 || mc < 0.78) ? States.SAND : States.GRAVEL;
        }
        if (pointBarFringe) {
            double mf = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xF12A6EL, x, z, 8.0, 2, 0.5);
            if (pLoc >= 0.45 && tLoc >= 2.0) {
                return mf < 0.45 ? States.COARSE_DIRT : mf < 0.80 ? States.MUD : States.GRAVEL;
            }
            return mf < 0.70 ? States.COARSE_DIRT : States.GRAVEL;
        }
        double mOx = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x0B0C1L, x, z, 16.0, 2, 0.5);
        if (tLoc < 2.0) return mOx < 0.55 ? States.GRAVEL : States.COARSE_DIRT;
        return mOx < 0.58 ? States.MUD : mOx < 0.86 ? States.CLAY : States.COARSE_DIRT;
    }

    /** 冻原/冰缘寒漠表面微纹理与风积雪斑统一解析（供 DH LOD 与真区块 {@code tundraPeriglacialSurface} 对齐）。 */
    public static BlockState resolveTundraSurfaceAccent(long seed, ClimateZone zone, int x, int y0, int z,
                                                        double gx, double gz, double slope, double concave,
                                                        double tLoc, double pLoc, double windUx, double windUz) {
        double cold;
        double baseCov;
        if (zone == ClimateZone.FOREST_TUNDRA) {
            cold = GeoMath.sstep01((-tLoc + 0.5) / 8.0);
            baseCov = 0.18;
        } else if (zone == ClimateZone.PERIGLACIAL_BARRENS) {
            cold = GeoMath.sstep01((-tLoc - 2.0) / 8.5);
            baseCov = 0.28;
        } else {
            cold = GeoMath.sstep01((-tLoc - 1.5) / 9.0);
            baseCov = 0.34;
        }
        if (cold > 0.02) {
            double lee = Math.max(0.0, -(gx * windUx + gz * windUz));
            double wetSnow = 0.45 + 0.55 * GeoMath.sstep01((pLoc - 0.04) / 0.22);
            double patch = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A0DFL, x * 1.1, z * 0.85, 42.0, 2, 0.5);
            double snowCov = cold * wetSnow * (baseCov + 0.42 * GeoMath.sstep01(Math.max(0.0, concave - 0.35) / 1.2)
                + 0.34 * GeoMath.sstep01(lee / 0.9) + 0.42 * (patch - 0.5));
            if (zone == ClimateZone.PERIGLACIAL_BARRENS && concave < 0.05 && slope > 0.45 && lee < 0.1) {
                snowCov *= 0.48;
            }
            if (snowCov > 0.36) {
                return States.SNOW_BLOCK;
            }
        }
        if ((zone == ClimateZone.PERIGLACIAL_BARRENS || tLoc < -5.0) && slope < 0.55) {
            final double polyCell = 14.0;
            double wx = x + 1.8 * Relief.fbmPublic(seed ^ 0x90171L, x, z, 18.0, 2, 0.5);
            double wz = z + 1.8 * Relief.fbmPublic(seed ^ 0x90172L, x, z, 18.0, 2, 0.5);
            long cx0 = (long) Math.floor(wx / polyCell), cz0 = (long) Math.floor(wz / polyCell);
            double d1 = 1e9, d2 = 1e9;
            for (long oz = cz0 - 1; oz <= cz0 + 1; oz++) {
                for (long ox = cx0 - 1; ox <= cx0 + 1; ox++) {
                    double px = (ox + 0.18 + 0.64 * colHash01(seed, ox, oz, 0x90173L)) * polyCell;
                    double pz = (oz + 0.18 + 0.64 * colHash01(seed, ox, oz, 0x90174L)) * polyCell;
                    double dSq = (wx - px) * (wx - px) + (wz - pz) * (wz - pz);
                    if (dSq < d1) { d2 = d1; d1 = dSq; } else if (dSq < d2) { d2 = dSq; }
                }
            }
            double edge = (Math.sqrt(d2) - Math.sqrt(d1)) / polyCell;
            if (edge < 0.125) {
                double rm = 0.5 + 0.45 * Relief.fbmPublic(seed ^ 0x90175L, x, z, 22.0, 2, 0.5);
                if (zone == ClimateZone.PERIGLACIAL_BARRENS) {
                    return rm < 0.55 ? States.ANDESITE : States.TUFF;
                }
                return rm < 0.50 ? States.ANDESITE : States.COARSE_DIRT;
            }
        }
        if (zone == ClimateZone.PERIGLACIAL_BARRENS) {
            double pn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x90176L, x, z, 24.0, 2, 0.5);
            if (pn > 0.64) return pn < 0.80 ? States.GRAVEL : States.COARSE_DIRT;
            return Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5) > -0.35 ? States.STONE : States.GRAVEL;
        }
        double mossN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x7055L, x, z, 24.0, 2, 0.5);
        if (concave >= 0.65 || mossN > 0.64) {
            return States.MOSS_BLOCK;
        }
        double sn = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
        double podThr = zone == ClimateZone.TUNDRA ? 0.28 : 0.24;
        double coarseThr = zone == ClimateZone.TUNDRA ? -0.68 : -0.62;
        if (sn > podThr) return States.PODZOL;
        if (sn > coarseThr) return States.GRASS_BLOCK;
        return States.COARSE_DIRT;
    }

    // ==================== 三、全 64 群系基础表层与浅表土解析（替代原版 overworld.json + NoiseChunk） ====================

    /** 计算每列基础表层深度（对齐原版 {@code SurfaceSystem.getSurfaceDepth} 1..5 格平滑分布）。 */
    public static int biomeSurfaceDepth(long seed, int x, int z) {
        double sn = Relief.fbmPublic(seed ^ 0x50F00L, x, z, 36.0, 2, 0.5);
        double j = colHash01(seed, x, z, 0x50F09L);
        int d = (int) Math.floor(sn * 2.25 + 3.0 + j * 0.25);
        return Math.max(1, Math.min(5, d));
    }

    /**
     * 全 64 群系基础表层涂装（严格对齐 {@code overworld.json} 规则，零 {@code NoiseChunk} 分配）：
     * <ul>
     *   <li>{@code waterDepth = 0} 代表陆上干列；{@code waterDepth > 0} 为水下深度 {@code waterTop - yTop + 1}；</li>
     *   <li>{@code outSub[0]} 返回对应浅表下垫层方块（若为 {@code null} 则保持深层岩性不动）。</li>
     * </ul>
     */
    public static BlockState resolveBiomeBaseColumn(long seed, ClimateZone zone, int x, int y0, int z,
                                                    int waterDepth, int surfaceDepth, boolean steep,
                                                    BlockState[] outSub1) {
        double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
        boolean dryOrShallow1 = waterDepth <= 1;
        boolean dry = waterDepth == 0;
        boolean shallowSub = waterDepth <= 6 + surfaceDepth;

        // 1. 魏格纳自定义火山与冻原群系
        switch (zone) {
            case ACTIVE_VOLCANO -> {
                double nG = Relief.fbmPublic(seed ^ 0x50F02L, x, z, 18.0, 2, 0.5);
                outSub1[0] = States.BASALT;
                if (nG > 0.62) return States.MAGMA_BLOCK;
                if (nS > 0.25) return States.TUFF;
                if (nS > -0.30) return States.BASALT;
                return States.BLACKSTONE;
            }
            case GEOTHERMAL_CALDERA -> {
                if (steep) {
                    BlockState b = resolveBadlandsTerracottaBand(x, y0, z);
                    outSub1[0] = b;
                    return b;
                }
                // 缓坡交由通用草/土逻辑
            }
            case FOREST_TUNDRA -> {
                outSub1[0] = States.COARSE_DIRT;
                if (!dryOrShallow1) return States.COARSE_DIRT;
                if (nS > 0.24) return States.PODZOL;
                if (nS > -0.62) return States.GRASS_BLOCK;
                return States.COARSE_DIRT;
            }
            case TUNDRA -> {
                outSub1[0] = States.COARSE_DIRT;
                if (!dryOrShallow1) return States.COARSE_DIRT;
                if (nS > 0.28) return States.PODZOL;
                if (nS > -0.68) return States.GRASS_BLOCK;
                return States.COARSE_DIRT;
            }
            case PERIGLACIAL_BARRENS -> {
                outSub1[0] = States.GRAVEL;
                return nS > -0.35 ? States.STONE : States.GRAVEL;
            }
            case ERODED_BADLANDS -> {
                if (y0 >= 64) {
                    outSub1[0] = null; // 恶地条带在调用方按逐 y 带涂装
                    return resolveBadlandsTerracottaBand(x, y0, z);
                }
                if (dryOrShallow1) {
                    outSub1[0] = States.RED_SANDSTONE;
                    return States.RED_SAND;
                }
                outSub1[0] = shallowSub ? States.WHITE_TERRACOTTA : null;
                return shallowSub ? States.WHITE_TERRACOTTA : States.GRAVEL;
            }
            case BADLANDS, WOODED_BADLANDS -> {
                if (zone == ClimateZone.WOODED_BADLANDS && y0 >= 95 + surfaceDepth && !steep) {
                    outSub1[0] = null;
                    if (inBadlandsCoarseStripe(nS)) return States.COARSE_DIRT;
                    return dry ? States.GRASS_BLOCK : States.DIRT;
                }
                if (y0 >= 76 + surfaceDepth) {
                    outSub1[0] = null;
                    if (inBadlandsCoarseStripe(nS)) return States.TERRACOTTA;
                    return resolveBadlandsTerracottaBand(x, y0, z);
                }
                if (dryOrShallow1) {
                    outSub1[0] = States.RED_SANDSTONE;
                    return States.RED_SAND;
                }
                outSub1[0] = shallowSub ? States.WHITE_TERRACOTTA : null;
                return shallowSub ? States.WHITE_TERRACOTTA : States.GRAVEL;
            }
            default -> {}
        }

        // 2. 深水海底（waterDepth > 6 + surfaceDepth）
        if (!shallowSub) {
            outSub1[0] = null;
            return switch (zone) {
                case FROZEN_PEAKS, JAGGED_PEAKS -> States.STONE;
                case WARM_OCEAN, LUKEWARM_OCEAN, DEEP_LUKEWARM_OCEAN -> States.SAND;
                case HYDROTHERMAL_RIDGE_OCEAN -> States.TUFF;
                case ABYSSAL_TRENCH_OCEAN -> States.DEEPSLATE;
                default -> States.GRAVEL;
            };
        }

        // 3. 陆上与浅水区（对齐 overworld.json 主表层规则）
        BlockState sub = switch (zone) {
            case FROZEN_PEAKS -> {
                double nP = Relief.fbmPublic(seed ^ 0x50F03L, x, z, 26.0, 2, 0.5);
                if (nP >= -0.50 && nP <= 0.20) yield States.PACKED_ICE;
                double nI = Relief.fbmPublic(seed ^ 0x50F04L, x, z, 18.0, 2, 0.5);
                if (nI >= -0.0625 && nI <= 0.025) yield States.ICE;
                yield dry ? States.SNOW_BLOCK : States.STONE;
            }
            case SNOWY_SLOPES -> {
                double nPS = Relief.fbmPublic(seed ^ 0x50F05L, x, z, 20.0, 2, 0.5);
                if (dry && nPS >= 0.45 && nPS <= 0.58) yield States.POWDER_SNOW;
                yield dry ? States.SNOW_BLOCK : States.DIRT;
            }
            case JAGGED_PEAKS -> States.STONE;
            case GROVE -> {
                double nPS = Relief.fbmPublic(seed ^ 0x50F05L, x, z, 20.0, 2, 0.5);
                yield (dry && nPS >= 0.45 && nPS <= 0.58) ? States.POWDER_SNOW : States.DIRT;
            }
            case STONY_PEAKS -> {
                double nC = Relief.fbmPublic(seed ^ 0x50F06L, x, z, 22.0, 2, 0.5);
                yield (nC >= -0.0125 && nC <= 0.0125) ? States.CALCITE : States.STONE;
            }
            case STONY_SHORE -> {
                double nG = Relief.fbmPublic(seed ^ 0x50F02L, x, z, 18.0, 2, 0.5);
                yield (nG >= -0.05 && nG <= 0.05) ? States.GRAVEL : States.STONE;
            }
            case WINDSWEPT_HILLS -> nS >= 0.1212 ? States.STONE : States.DIRT;
            case WARM_OCEAN, BEACH, SNOWY_BEACH, DESERT -> States.SAND;
            case WINDSWEPT_SAVANNA -> nS >= 0.34 ? States.STONE : States.DIRT;
            case WINDSWEPT_GRAVELLY_HILLS -> nS >= 0.26 ? States.STONE : (nS >= -0.26 ? States.DIRT : States.GRAVEL);
            case MANGROVE_SWAMP -> States.MUD;
            default -> States.DIRT;
        };
        outSub1[0] = sub;

        if (!dryOrShallow1) {
            return sub;
        }

        return switch (zone) {
            case FROZEN_PEAKS -> {
                double nP = Relief.fbmPublic(seed ^ 0x50F03L, x, z, 26.0, 2, 0.5);
                if (nP >= 0.0 && nP <= 0.20) yield States.PACKED_ICE;
                double nI = Relief.fbmPublic(seed ^ 0x50F04L, x, z, 18.0, 2, 0.5);
                if (nI >= 0.0 && nI <= 0.025) yield States.ICE;
                yield dry ? States.SNOW_BLOCK : States.STONE;
            }
            case SNOWY_SLOPES, GROVE -> {
                double nPS = Relief.fbmPublic(seed ^ 0x50F05L, x, z, 20.0, 2, 0.5);
                if (dry && nPS >= 0.35 && nPS <= 0.60) yield States.POWDER_SNOW;
                yield dry ? States.SNOW_BLOCK : States.DIRT;
            }
            case JAGGED_PEAKS -> dry ? States.SNOW_BLOCK : States.STONE;
            case STONY_PEAKS -> {
                double nC = Relief.fbmPublic(seed ^ 0x50F06L, x, z, 22.0, 2, 0.5);
                yield (nC >= -0.0125 && nC <= 0.0125) ? States.CALCITE : States.STONE;
            }
            case STONY_SHORE -> {
                double nG = Relief.fbmPublic(seed ^ 0x50F02L, x, z, 18.0, 2, 0.5);
                yield (nG >= -0.05 && nG <= 0.05) ? States.GRAVEL : States.STONE;
            }
            case WINDSWEPT_HILLS -> nS >= 0.1212 ? States.STONE : (dry ? States.GRASS_BLOCK : States.DIRT);
            case WARM_OCEAN, BEACH, SNOWY_BEACH, DESERT -> States.SAND;
            case WINDSWEPT_SAVANNA -> nS >= 0.34 ? States.STONE
                : nS >= 0.06 ? States.COARSE_DIRT
                : (dry ? States.GRASS_BLOCK : States.DIRT);
            case WINDSWEPT_GRAVELLY_HILLS -> nS >= 0.26 ? States.STONE
                : nS >= -0.26 ? (dry ? States.GRASS_BLOCK : States.DIRT)
                : States.GRAVEL;
            case OLD_GROWTH_PINE_TAIGA, OLD_GROWTH_SPRUCE_TAIGA -> nS >= 0.2121 ? States.COARSE_DIRT
                : nS >= -0.1151 ? States.PODZOL
                : (dry ? States.GRASS_BLOCK : States.DIRT);
            case ICE_SPIKES -> dry ? States.SNOW_BLOCK : States.DIRT;
            case MANGROVE_SWAMP -> States.MUD;
            case MUSHROOM_FIELDS -> States.MYCELIUM;
            default -> dry ? States.GRASS_BLOCK : States.DIRT;
        };
    }

    /** 沼泽/红树林浅水沼泽洼地水坑判定（对齐 {@code overworld.json} {@code surface_swamp} 规则）。 */
    public static boolean isSwampSurfacePuddle(long seed, ClimateZone zone, int x, int y0, int z) {
        if (zone == ClimateZone.SWAMP && y0 == 62) {
            return Relief.fbmPublic(seed ^ 0x50F07L, x, z, 22.0, 2, 0.5) >= 0.0;
        }
        if (zone == ClimateZone.MANGROVE_SWAMP && y0 >= 60 && y0 <= 62) {
            return Relief.fbmPublic(seed ^ 0x50F07L, x, z, 22.0, 2, 0.5) >= 0.0;
        }
        return false;
    }

    /** 水下海床/河床底质统一解析（供 DH LOD 与真区块灌水河床同源）。 */
    public static BlockState resolveSubmergedBedBlock(long seed, ClimateZone zone, int x, int z) {
        double bn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xBED1L, x, z, 20.0, 2, 0.5);
        if (zone == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN) {
            return bn < 0.36 ? States.BASALT : (bn < 0.72 ? States.TUFF : States.DEEPSLATE);
        }
        if (zone == ClimateZone.ABYSSAL_TRENCH_OCEAN) {
            return bn < 0.55 ? States.DEEPSLATE : (bn < 0.80 ? States.MUD : States.CLAY);
        }
        if (zone == ClimateZone.KELP_FOREST_OCEAN) {
            if (OceanLandforms.isKelpReefPatch(seed, x, z)) {
                return bn < 0.45 ? States.MOSSY_COBBLESTONE : States.ANDESITE;
            }
            return bn < 0.42 ? States.GRAVEL : (bn < 0.78 ? States.SAND : States.ANDESITE);
        }
        return bn < 0.44 ? States.SAND : (bn < 0.86 ? States.GRAVEL : States.CLAY);
    }

    /**
     * DH 中近景 LOD（{@code effDetail <= 4}）淡水湖岸表层材质解析（与 {@code WegenerSurfaceFeatures.lakeShoreSurface} 同源）：
     * <ul>
     *   <li>复用 {@code 0x5A09E1L / 0x5A09E2L} 岸线双频噪声；</li>
     *   <li>{@code slope >= 3.0}（或裂谷湖 {@code slope >= 2.0}）前置暴露基岩峭岸；</li>
     *   <li>冷区砾石滩（{@code temp < 7.5}）与湿润泥沼苇岸（{@code precip >= 0.42}）按噪声羽化过渡；</li>
     *   <li>紧贴水缘湿润带（{@code above <= 1.2}）保持连续湿砾/湿泥/湿沙，不留孤立草块/粗泥土杂点。</li>
     * </ul>
     * 不触发湖岸覆盖返回 {@code null}。
     */
    public static BlockState resolveDhFreshwaterLakeShore(long seed, int x, int y0, int z,
                                                          double eqLv, int genesis,
                                                          double slope, double tempLoc, double precipLoc) {
        double above = y0 - eqLv;
        if (above < -1.2 || above > 3.0) return null;

        double n1 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E1L, x, z, 15.0, 2, 0.5);
        double n2 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E2L, x, z, 7.0, 2, 0.5);
        double noise = 0.68 * n1 + 0.32 * n2;

        boolean isGlacial = genesis == MacroHydro.LAKE_GENESIS_GLACIAL;
        boolean isRift = genesis == MacroHydro.LAKE_GENESIS_TECTONIC_RIFT;
        boolean isAlluvialOrStd = genesis == MacroHydro.LAKE_GENESIS_ALLUVIAL
            || genesis == MacroHydro.LAKE_GENESIS_STANDARD;

        if (slope >= 3.0 || (isRift && slope >= 2.0)) {
            if (isRift && (slope >= 4.0 || noise < 0.42)) {
                return noise < 0.35 ? States.BASALT
                    : noise < 0.65 ? States.SMOOTH_BASALT
                    : noise < 0.85 ? States.TUFF
                    : States.ANDESITE;
            }
            return noise < 0.42 ? States.STONE : (noise < 0.74 ? States.ANDESITE : States.TUFF);
        }

        boolean wetBand = above <= 1.2;
        double aboveJit = 0.6 * (n2 - 0.5);
        double tempFeather = tempLoc + 1.8 * (n1 - 0.5);
        double precipFeather = precipLoc + 0.08 * (n1 - 0.5);

        if (slope <= 2.2 && above <= 2.6 + aboveJit && (tempFeather < 7.5 || isGlacial || slope >= 1.5)) {
            if (wetBand) {
                return noise < 0.68 ? States.GRAVEL : States.COBBLESTONE;
            }
            if (noise < 0.52) return States.GRAVEL;
            if (noise < 0.76) return States.COBBLESTONE;
            if (noise < 0.90) return States.COARSE_DIRT;
            return null;
        }

        if (slope <= 1.2 && above <= 1.8 + aboveJit && precipFeather >= 0.42 && tempFeather >= 2.0 && isAlluvialOrStd) {
            if (wetBand) {
                return noise < 0.48 ? States.MUD : (noise < 0.78 ? States.CLAY : States.MOSS_BLOCK);
            }
            if (noise < 0.38) return States.MUD;
            if (noise < 0.60) return States.CLAY;
            if (noise < 0.78) return States.MOSS_BLOCK;
            if (noise < 0.90) return States.GRASS_BLOCK;
            return null;
        }

        if (slope <= 1.2 && above <= 2.2 + aboveJit) {
            if (wetBand) {
                return noise < 0.78 ? States.SAND : States.SANDSTONE;
            }
            if (noise < 0.62) return States.SAND;
            if (noise < 0.78) return States.SANDSTONE;
            if (noise < 0.90) return States.COARSE_DIRT;
            return null;
        }
        return null;
    }

    /** DH LOD 兜底群系默认表层（与真区块 {@link #resolveBiomeBaseColumn} 及 {@code WegenerBiomeLandforms} 斑块规则保持逐格一致）。 */
    public static BlockState resolveDhFallbackBiomeSurface(long seed, ClimateZone zone, int x, int y0, int z,
                                                           double slope, double[] gScratch, double tempLoc,
                                                           boolean forceVolcSpit) {
        return switch (zone) {
            case DESERT -> States.SAND;
            case BEACH -> resolveCoastalSediment(seed, x, y0, z, gScratch, tempLoc, false, false, forceVolcSpit);
            case SNOWY_BEACH, SNOWY_PLAINS, SNOWY_TAIGA, SNOWY_SLOPES, GROVE, FROZEN_PEAKS, ICE_SPIKES -> States.SNOW_BLOCK;
            case BADLANDS, WOODED_BADLANDS, ERODED_BADLANDS -> resolveBadlandsSurface(seed, zone, x, y0, z, slope, 3);
            case STONY_SHORE -> {
                double nG = Relief.fbmPublic(seed ^ 0x50F02L, x, z, 18.0, 2, 0.5);
                yield (nG >= -0.05 && nG <= 0.05) ? States.GRAVEL : States.STONE;
            }
            case STONY_PEAKS -> {
                double nC = Relief.fbmPublic(seed ^ 0x50F06L, x, z, 22.0, 2, 0.5);
                yield (nC >= -0.0125 && nC <= 0.0125) ? States.CALCITE : States.STONE;
            }
            case JAGGED_PEAKS -> (y0 >= 145 && tempLoc <= -3.5 && slope < 0.90) ? States.SNOW_BLOCK : States.STONE;
            case TEMPERATE_STEPPE -> {
                if (y0 <= 220) {
                    double elevFade = 1.0 - GeoMath.sstep01((y0 - 200.0) / 20.0);
                    double n = (0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x57E901L, x, z, 24.0, 2, 0.5)) * elevFade;
                    if (slope > 0.75 && n > 0.58) yield States.PACKED_MUD;
                    if (n > 0.72) yield States.COARSE_DIRT;
                }
                yield States.GRASS_BLOCK;
            }
            case PERIGLACIAL_BARRENS -> {
                double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
                yield nS > -0.35 ? States.STONE : States.GRAVEL;
            }
            case WINDSWEPT_GRAVELLY_HILLS -> {
                double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
                yield nS >= 0.26 ? States.STONE : (nS >= -0.26 ? States.GRASS_BLOCK : States.GRAVEL);
            }
            case WINDSWEPT_HILLS -> {
                double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
                yield nS >= 0.1212 ? States.STONE : States.GRASS_BLOCK;
            }
            case WINDSWEPT_SAVANNA -> {
                double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
                yield nS >= 0.34 ? States.STONE : (nS >= 0.06 ? States.COARSE_DIRT : States.GRASS_BLOCK);
            }
            case OLD_GROWTH_PINE_TAIGA, OLD_GROWTH_SPRUCE_TAIGA -> {
                double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
                yield nS >= 0.2121 ? States.COARSE_DIRT : (nS >= -0.1151 ? States.PODZOL : States.GRASS_BLOCK);
            }
            case TUNDRA -> {
                double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
                yield nS > 0.28 ? States.PODZOL : (nS > -0.68 ? States.GRASS_BLOCK : States.COARSE_DIRT);
            }
            case FOREST_TUNDRA -> {
                double nS = Relief.fbmPublic(seed ^ 0x50F01L, x, z, 28.0, 2, 0.5);
                yield nS > 0.24 ? States.PODZOL : (nS > -0.62 ? States.GRASS_BLOCK : States.COARSE_DIRT);
            }
            case MUSHROOM_FIELDS -> States.MYCELIUM;
            case REDWOOD_FOREST -> {
                if (y0 <= 165 && slope <= 1.15) {
                    double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4ED501L, x, z, 17.0, 2, 0.5);
                    yield n < 0.52 ? States.PODZOL
                        : (n < 0.72 ? States.MOSS_BLOCK
                        : (n < 0.86 ? States.ROOTED_DIRT : States.COARSE_DIRT));
                }
                yield States.GRASS_BLOCK;
            }
            case MANGROVE_SWAMP -> States.MUD;
            case BOREAL_BOG -> {
                double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06501L, x, z, 15.0, 2, 0.5);
                yield n < 0.30 ? States.peatBlock()
                    : (n < 0.56 ? States.MOSS_BLOCK
                    : (n < 0.74 ? States.PODZOL
                    : (n < 0.84 ? States.GRASS_BLOCK
                    : (n < 0.94 ? States.MUD : States.MUDDY_MANGROVE_ROOTS))));
            }
            case GREAT_MARSH -> {
                if (y0 <= 118 && slope <= 0.72) {
                    double[] gm = MacroErosion.greatMarshInfo(x, z);
                    double dWater = gm != null ? gm[2] : 12.0;
                    double wetW = gm != null ? gm[0] : 0.6;
                    double pLoc = MacroClimate.precipitation(x, z);
                    if (dWater <= 2.5 || (gm != null && gm[1] > 0.0)) {
                        double nWet = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A751L, x, z, 20.0, 2, 0.5);
                        yield pLoc < 0.28
                            ? (nWet < 0.44 ? States.MUD : (nWet < 0.68 ? States.CLAY : States.SAND))
                            : (nWet < 0.54 ? States.MUD : (nWet < 0.82 ? States.CLAY : States.SAND));
                    }
                    double nDry = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A753L, x, z, 24.0, 2, 0.5);
                    if (pLoc < 0.28 && wetW < 0.62) {
                        double aridEdge = GeoMath.sstep01((0.28 - pLoc) / 0.12)
                            * GeoMath.sstep01((0.62 - wetW) / 0.37);
                        double mix = nDry + 0.45 * aridEdge;
                        yield mix < 0.58 ? States.GRASS_BLOCK
                            : (mix < 0.76 ? States.MUD
                            : (mix < 0.90 ? States.COARSE_DIRT : States.SAND));
                    }
                    yield nDry < 0.74 ? States.GRASS_BLOCK : (nDry < 0.90 ? States.MUD : States.CLAY);
                }
                yield States.GRASS_BLOCK;
            }
            default -> States.GRASS_BLOCK;
        };
    }
}
