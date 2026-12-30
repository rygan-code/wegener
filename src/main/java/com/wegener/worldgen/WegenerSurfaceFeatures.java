package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.erosion.OceanLandforms;
import com.wegener.erosion.PiedmontSprings;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.BaseCoralPlantTypeBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * 写块级地球地貌表层修饰集合（由 {@link WegenerChunkGenerator} 在 {@code buildSurface} 与 {@code applyBiomeDecoration} 调用）：
 * <ul>
 *   <li>干盐湖白盐壳、多边形盐脊与盐沼缘；</li>
 *   <li>戈壁砾漠/岩漠与风化碎砾；</li>
 *   <li>热带下沉热点珊瑚环礁（白沙礁岛 + 珊瑚礁盘 + 珊瑚砂潟湖）；</li>
 *   <li>阿尔卑斯高山冰斗终碛坝与谷地蓝冰舌；</li>
 *   <li>洋中脊轴深海热液黑烟囱群与气泡柱。</li>
 * </ul>
 */
public final class WegenerSurfaceFeatures {
    private WegenerSurfaceFeatures() {}

    /** {@code buildSurface} 末尾、灌水之前执行的表层方块涂装（兼容无缓存入口）。 */
    public static void applyAll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                int[][] floorH, int minFloor, int maxFloor,
                                int[][] waterTop, boolean[][] lava) {
        applyAll(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava, null, null);
    }

    /** {@code buildSurface} 末尾、灌水之前执行的表层方块涂装（复用预采高度阵与只读 {@link ChunkAnalyticsCache.ChunkAnalytics}）。 */
    public static void applyAll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                int[][] floorH, int minFloor, int maxFloor,
                                int[][] waterTop, boolean[][] lava,
                                ChunkAnalyticsCache.ChunkAnalytics analytics) {
        applyAll(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava, analytics, null);
    }

    /** {@code buildSurface} 末尾、灌水之前执行的表层方块涂装（共享 1×1 {@link WegenerChunkGenerator.SurfaceZoneMap}）。 */
    static void applyAll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                         int[][] floorH, int minFloor, int maxFloor,
                         int[][] waterTop, boolean[][] lava,
                         ChunkAnalyticsCache.ChunkAnalytics analytics,
                         WegenerChunkGenerator.SurfaceZoneMap zoneMap) {
        boolean hasSubSea = analytics != null
            ? analytics.hasSubSeaBasin
            : MacroHydro.chunkMayHaveSubSeaBasin(x0, z0);
        if (maxFloor >= 62 || hasSubSea) {
            saltPlayaSurface(chunk, x0, z0, bp, floorH, hasSubSea);
            aridHamadaSurface(chunk, x0, z0, bp, floorH, waterTop, lava, hasSubSea, analytics);
            aridErgSurface(chunk, x0, z0, bp, floorH, waterTop, lava, hasSubSea, analytics);
        }
        coralAtollSurface(chunk, x0, z0, bp, floorH, minFloor);
        oceanLandformsSurface(chunk, x0, z0, bp, floorH, minFloor, analytics, zoneMap);
        prodeltaPlumeSurface(chunk, x0, z0, bp, floorH, minFloor, waterTop, lava);
        alpineGlacierSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, analytics);
        midOceanHydrothermalVents(chunk, x0, z0, bp, floorH, minFloor);
        alluvialAndDeltaSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, hasSubSea, analytics);
        lakeShoreSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, hasSubSea, analytics);
        piedmontMoraineSurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
        piedmontSpringSurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava, analytics);
        WegenerBiomeLandforms.applySurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava, analytics, zoneMap);
        headwaterSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava);
        biomeHardBorderFeather(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, hasSubSea, analytics, zoneMap);
        glacialPortalSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava);
        if (maxFloor >= 64) {
            activeVolcanoLavaFlows(chunk, x0, z0, bp, floorH, waterTop, lava, analytics);
        }
    }

    /** 兼容入口：自动构造局域 {@link ChunkDecorationContext} 并委托主通道。 */
    public static void postDecoration(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp) {
        postDecoration(ChunkDecorationContext.create(level, chunk, bp));
    }

    /** {@code applyBiomeDecoration} 末尾执行的生物微装饰、统一团簇植被与熔岩悬垂清理（共享 {@link ChunkDecorationContext}）。 */
    public static void postDecoration(ChunkDecorationContext ctx) {
        decorateCoralAtoll(ctx);
        decorateHeadwaters(ctx);
        decorateGlacialPortals(ctx);
        decoratePiedmontSprings(ctx);
        decorateRiverMarginBoulders(ctx);
        activateHydrothermalBubbles(ctx);
        decorateOceanLandforms(ctx);
        WegenerBiomeLandforms.postDecoration(ctx);
        clearLavaFlowOverhangs(ctx);
    }

    private static void saltPlayaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp, int[][] floorH, boolean hasSubSea) {
        if (MacroClimate.precipitation(x0 + 8.0, z0 + 8.0) >= 0.40
                && MacroClimate.precipitation(x0, z0) >= 0.40
                && MacroClimate.precipitation(x0 + 15.0, z0) >= 0.40
                && MacroClimate.precipitation(x0, z0 + 15.0) >= 0.40
                && MacroClimate.precipitation(x0 + 15.0, z0 + 15.0) >= 0.40) {
            return;
        }
        long seed = MacroClimate.seed();
        final double polyCell = 14.0;
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] si = MacroErosion.saltPlayaInfo(x, z);
                if (si == null || si[0] <= 0.05) continue;
                int y0 = floorH[lz][lx];
                if (y0 < 62 && (!hasSubSea || !chunk.getBlockState(bp.set(x, y0 + 1, z)).getFluidState().isEmpty())) continue;
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                if (st.isAir() || !st.getFluidState().isEmpty()) continue;

                double intensity = si[0];
                boolean isBrine = si[1] > 0.5;
                double rho = si[2];
                double wRho = Math.max(0.0, Math.min(1.0,
                    rho + 0.07 * Relief.fbmPublic(seed ^ 0x5A179L, x, z, 24.0, 2, 0.5)));

                if (isBrine) {
                    Block bed = (wRho > 0.42 && Relief.fbmPublic(seed ^ 0x5A17CL, x, z, 18.0, 2, 0.5) > 0.25)
                        ? Blocks.CALCITE : Blocks.WHITE_CONCRETE;
                    chunk.setBlockState(bp, bed.defaultBlockState(), false);
                    bp.set(x, y0 - 1, z);
                    BlockState sub = chunk.getBlockState(bp);
                    if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                        chunk.setBlockState(bp, Blocks.CALCITE.defaultBlockState(), false);
                    }
                    continue;
                }

                if (wRho < 0.72 && intensity >= 0.40) {
                    // 高净度大型多边形洁净结晶盐脊（方解石盐脊 + 平整哑光白盐盘）
                    double wx = x + 1.8 * Relief.fbmPublic(seed ^ 0x5A174L, x, z, 18.0, 2, 0.5);
                    double wz = z + 1.8 * Relief.fbmPublic(seed ^ 0x5A175L, x, z, 18.0, 2, 0.5);
                    long cx0 = (long) Math.floor(wx / polyCell), cz0 = (long) Math.floor(wz / polyCell);
                    double d1 = 1e9, d2 = 1e9;
                    for (long oz = cz0 - 1; oz <= cz0 + 1; oz++) {
                        for (long ox = cx0 - 1; ox <= cx0 + 1; ox++) {
                            double px = (ox + 0.18 + 0.64 * GeoMath.hash01(seed ^ 0x5A176L, ox, oz)) * polyCell;
                            double pz = (oz + 0.18 + 0.64 * GeoMath.hash01(seed ^ 0x5A177L, ox, oz)) * polyCell;
                            double dSq = (wx - px) * (wx - px) + (wz - pz) * (wz - pz);
                            if (dSq < d1) { d2 = d1; d1 = dSq; } else if (dSq < d2) { d2 = dSq; }
                        }
                    }
                    double edge = (Math.sqrt(d2) - Math.sqrt(d1)) / polyCell;
                    Block crust = edge < 0.095
                        ? Blocks.CALCITE
                        : (wRho < 0.56 ? Blocks.WHITE_CONCRETE : Blocks.WHITE_TERRACOTTA);
                    chunk.setBlockState(bp, crust.defaultBlockState(), false);
                    bp.set(x, y0 - 1, z);
                    BlockState sub = chunk.getBlockState(bp);
                    if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                        chunk.setBlockState(bp, Blocks.CALCITE.defaultBlockState(), false);
                    }
                } else if (wRho < 0.86) {
                    double streak = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A17AL, x, z, 18.0, 2, 0.5);
                    Block evap = (wRho < 0.77 && streak > 0.52) ? Blocks.CALCITE
                        : (wRho > 0.82 && streak < 0.46) ? Blocks.SMOOTH_SANDSTONE
                        : Blocks.WHITE_TERRACOTTA;
                    chunk.setBlockState(bp, evap.defaultBlockState(), false);
                    bp.set(x, y0 - 1, z);
                    BlockState sub = chunk.getBlockState(bp);
                    if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                        chunk.setBlockState(bp, Blocks.WHITE_TERRACOTTA.defaultBlockState(), false);
                    }
                } else {
                    double apron = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A17BL, x, z, 18.0, 2, 0.5);
                    if (apron > 0.62) {
                        chunk.setBlockState(bp, Blocks.PACKED_MUD.defaultBlockState(), false);
                    } else if (apron > 0.32) {
                        chunk.setBlockState(bp, Blocks.SMOOTH_SANDSTONE.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    private static void aridHamadaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp, int[][] floorH,
                                          int[][] waterTop, boolean[][] lava, boolean hasSubSea,
                                          ChunkAnalyticsCache.ChunkAnalytics analytics) {
        double pMin = Math.min(MacroClimate.precipitation(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.precipitation(x0, z0), MacroClimate.precipitation(x0 + 15.0, z0)),
                     Math.min(MacroClimate.precipitation(x0, z0 + 15.0), MacroClimate.precipitation(x0 + 15.0, z0 + 15.0))));
        double tMax = Math.max(MacroClimate.temperature(x0 + 8.0, z0 + 8.0),
            Math.max(Math.max(MacroClimate.temperature(x0, z0), MacroClimate.temperature(x0 + 15.0, z0)),
                     Math.max(MacroClimate.temperature(x0, z0 + 15.0), MacroClimate.temperature(x0 + 15.0, z0 + 15.0))));
        if (pMin >= 0.28 || tMax < 6.0) return;

        long seed = MacroClimate.seed();
        boolean hasGeo = analytics != null && analytics.hasGeoTier();
        double[] gTmp = hasGeo ? null : new double[12];
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double erg = Relief.aridErgFactor(x, z);
                if (erg < 0.0 || erg > 0.45) continue;
                double pLoc = MacroClimate.precipitation(x, z);
                double tLoc = MacroClimate.temperature(x, z);
                if (pLoc >= 0.24 || tLoc < 8.0) continue;
                if ((waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx])
                        || MacroHydro.valleyNorm(x, z) < 1.25
                        || Drainage.creekSignedEdgeDistance(x, z) < 4.0) continue;
                if (MacroErosion.saltPlayaInfo(x, z) != null) continue;
                if (Relief.badlands(x, z) > 0.35 || Relief.tablelandGate(x, z) > 0.15) continue;

                int y0 = floorH[lz][lx];
                if (y0 <= 65 && !(y0 < 62 && hasSubSea && chunk.getBlockState(bp.set(x, y0 + 1, z)).getFluidState().isEmpty())) continue;
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                Block b = st.getBlock();
                if (b != Blocks.SAND && b != Blocks.RED_SAND && b != Blocks.GRASS_BLOCK && b != Blocks.DIRT) continue;

                boolean isRed = b == Blocks.RED_SAND;
                double dryFade = GeoMath.sstep01((0.24 - pLoc) / 0.04) * GeoMath.sstep01((tLoc - 8.0) / 2.0);
                double ergEff = 0.45 - (0.45 - erg) * dryFade;
                double colBase = hasGeo
                    ? analytics.geologyAt(lx, lz, Geology.BASEMENT)
                    : Geology.atInto(x, z, gTmp)[Geology.BASEMENT];
                BlockState gSt = SurfaceMaterialResolver.resolveHamadaBlock(seed, x, y0, z, ergEff, colBase, isRed);
                if (gSt == null) continue;
                chunk.setBlockState(bp, gSt, false);

                Block gBlock = gSt.getBlock();
                if (gBlock == Blocks.SANDSTONE || gBlock == Blocks.SMOOTH_SANDSTONE
                        || gBlock == Blocks.DRIPSTONE_BLOCK
                        || gBlock == Blocks.RED_SANDSTONE || gBlock == Blocks.SMOOTH_RED_SANDSTONE) {
                    bp.set(x, y0 - 1, z);
                    Block sub = chunk.getBlockState(bp).getBlock();
                    if (sub == Blocks.SAND || sub == Blocks.RED_SAND) {
                        chunk.setBlockState(bp, (isRed ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE).defaultBlockState(), false);
                    }
                }
            }
        }

        // 每 ~5 个内陆高燥戈壁区块至多放置 1 处 2–3 格低矮风蚀基岩小露头，完全消除 1×1 散粒碎石
        int cx = x0 >> 4, cz = z0 >> 4;
        if (GeoMath.hash01(seed ^ 0x4A3A7L, cx, cz) < 0.20) {
            int lx = 2 + (int) (12 * GeoMath.hash01(seed ^ 0x4A3A8L, cx, cz));
            int lz = 2 + (int) (12 * GeoMath.hash01(seed ^ 0x4A3A9L, cx, cz));
            int ox = x0 + lx, oz = z0 + lz;
            double erg = Relief.aridErgFactor(ox, oz);
            if (erg >= 0.0 && erg <= 0.36
                    && MacroClimate.precipitation(ox, oz) < 0.24
                    && MacroClimate.temperature(ox, oz) >= 8.0
                    && (!lava[lz][lx] && waterTop[lz][lx] == WaterFill.NONE)
                    && MacroHydro.valleyNorm(ox, oz) >= 1.25
                    && Drainage.creekSignedEdgeDistance(ox, oz) >= 4.0
                    && MacroErosion.saltPlayaInfo(ox, oz) == null
                    && Relief.badlands(ox, oz) <= 0.35
                    && Relief.tablelandGate(ox, oz) <= 0.15) {
                int yC = floorH[lz][lx];
                if (yC >= 71 && Math.abs(floorH[lz][lx + 1] - yC) <= 1
                        && Math.abs(floorH[lz][lx - 1] - yC) <= 1
                        && Math.abs(floorH[lz + 1][lx] - yC) <= 1
                        && Math.abs(floorH[lz - 1][lx] - yC) <= 1) {
                    bp.set(ox, yC, oz);
                    Block topB = chunk.getBlockState(bp).getBlock();
                    if (topB == Blocks.PACKED_MUD || topB == Blocks.DRIPSTONE_BLOCK
                            || topB == Blocks.SANDSTONE || topB == Blocks.SMOOTH_SANDSTONE
                            || topB == Blocks.TERRACOTTA || topB == Blocks.RED_SANDSTONE
                            || topB == Blocks.SMOOTH_RED_SANDSTONE) {
                        boolean redCluster = topB == Blocks.RED_SANDSTONE || topB == Blocks.SMOOTH_RED_SANDSTONE;
                        Block rock1 = redCluster ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE;
                        Block rock2 = redCluster ? Blocks.TERRACOTTA : Blocks.DRIPSTONE_BLOCK;
                        int[][] clOff = {{0, 0}, {1, 0}, {0, 1}};
                        int nPut = 2 + (GeoMath.hash01(seed ^ 0x4A3AAL, ox, oz) < 0.5 ? 1 : 0);
                        for (int k = 0; k < nPut; k++) {
                            int px = ox + clOff[k][0], pz = oz + clOff[k][1];
                            int py = floorH[lz + clOff[k][1]][lx + clOff[k][0]];
                            bp.set(px, py, pz);
                            BlockState gSt = chunk.getBlockState(bp);
                            if (gSt.isAir() || !gSt.getFluidState().isEmpty() || !gSt.isFaceSturdy(chunk, bp, Direction.UP)) continue;
                            bp.set(px, py + 1, pz);
                            if (chunk.getBlockState(bp).isAir()) {
                                chunk.setBlockState(bp, (k == 0 ? rock1 : rock2).defaultBlockState(), false);
                                floorH[lz + clOff[k][1]][lx + clOff[k][0]] = py + 1;
                            }
                        }
                    }
                }
            }
        }
    }

    /** 撒哈拉式沙海表层净化：90%+ 保持纯净连贯沙面，仅在极少数平坦丘间风蚀硬底平滑露出同色系磨砂砂岩（复用缓存消除 9×/列 finalHeight）。 */
    private static void aridErgSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp, int[][] floorH,
                                       int[][] waterTop, boolean[][] lava, boolean hasSubSea,
                                       ChunkAnalyticsCache.ChunkAnalytics analytics) {
        double pMin = Math.min(MacroClimate.precipitation(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.precipitation(x0, z0), MacroClimate.precipitation(x0 + 15.0, z0)),
                     Math.min(MacroClimate.precipitation(x0, z0 + 15.0), MacroClimate.precipitation(x0 + 15.0, z0 + 15.0))));
        double tMax = Math.max(MacroClimate.temperature(x0 + 8.0, z0 + 8.0),
            Math.max(Math.max(MacroClimate.temperature(x0, z0), MacroClimate.temperature(x0 + 15.0, z0)),
                     Math.max(MacroClimate.temperature(x0, z0 + 15.0), MacroClimate.temperature(x0 + 15.0, z0 + 15.0))));
        if (pMin >= 0.28 || tMax < 6.0) return;
        double mtnMin;
        if (analytics != null && analytics.hasGeoTier()) {
            mtnMin = Math.min(analytics.reliefGeoAt(8, 8, 0),
                Math.min(Math.min(analytics.reliefGeoAt(0, 0, 0), analytics.reliefGeoAt(15, 0, 0)),
                         Math.min(analytics.reliefGeoAt(0, 15, 0), analytics.reliefGeoAt(15, 15, 0))));
        } else {
            double[] r4 = new double[4];
            Relief.ruggednessInto(x0 + 8.0, z0 + 8.0, r4); mtnMin = r4[0];
            Relief.ruggednessInto(x0, z0, r4); if (r4[0] < mtnMin) mtnMin = r4[0];
            Relief.ruggednessInto(x0 + 15.0, z0, r4); if (r4[0] < mtnMin) mtnMin = r4[0];
            Relief.ruggednessInto(x0, z0 + 15.0, r4); if (r4[0] < mtnMin) mtnMin = r4[0];
            Relief.ruggednessInto(x0 + 15.0, z0 + 15.0, r4); if (r4[0] < mtnMin) mtnMin = r4[0];
        }
        if (mtnMin >= 36.0) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double erg = Relief.aridErgFactor(x, z);
                if (erg < 0.48) continue;
                if ((waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx])
                        || MacroHydro.valleyNorm(x, z) < 1.25
                        || Drainage.creekSignedEdgeDistance(x, z) < 4.0) continue;
                if (MacroErosion.saltPlayaInfo(x, z) != null) continue;
                if (Relief.badlands(x, z) > 0.35 || Relief.tablelandGate(x, z) > 0.15) continue;

                int y0 = floorH[lz][lx];
                if (y0 <= 65 && !(y0 < 62 && hasSubSea && chunk.getBlockState(bp.set(x, y0 + 1, z)).getFluidState().isEmpty())) continue;
                bp.set(x, y0, z);
                Block b = chunk.getBlockState(bp).getBlock();
                boolean isSand = b == Blocks.SAND || b == Blocks.RED_SAND;
                boolean isDriftRock = b == Blocks.SANDSTONE || b == Blocks.RED_SANDSTONE
                    || b == Blocks.GRAVEL || b == Blocks.COARSE_DIRT || b == Blocks.TERRACOTTA;
                if (!isSand && !isDriftRock) continue;

                boolean isRed = b == Blocks.RED_SAND || b == Blocks.RED_SANDSTONE;
                Block pureSand = isRed ? Blocks.RED_SAND : Blocks.SAND;
                if (!isSand) {
                    chunk.setBlockState(bp, pureSand.defaultBlockState(), false);
                }

                double floorPatch = Relief.fbmPublic(seed ^ 0xE26A1L, x, z, 34.0, 2, 0.5);
                if (floorPatch <= 0.30) continue;

                double hC = analytics != null ? analytics.fhAt(lx, lz) : MacroErosion.finalHeight(x, z);
                double hxP = analytics != null ? analytics.fhWithHalo(lx + 1, lz) : MacroErosion.finalHeight(x + 1.0, z);
                double hxM = analytics != null ? analytics.fhWithHalo(lx - 1, lz) : MacroErosion.finalHeight(x - 1.0, z);
                double hzP = analytics != null ? analytics.fhWithHalo(lx, lz + 1) : MacroErosion.finalHeight(x, z + 1.0);
                double hzM = analytics != null ? analytics.fhWithHalo(lx, lz - 1) : MacroErosion.finalHeight(x, z - 1.0);
                double localSlope = 0.5 * Math.hypot(hxP - hxM, hzP - hzM);
                if (localSlope >= 0.35) continue;

                double hRing = 0.25 * (
                    (analytics != null ? analytics.fhWithHalo(lx + 6, lz) : ChunkAnalyticsCache.fhAt(x + 6, z))
                    + (analytics != null ? analytics.fhWithHalo(lx - 6, lz) : ChunkAnalyticsCache.fhAt(x - 6, z))
                    + (analytics != null ? analytics.fhWithHalo(lx, lz + 6) : ChunkAnalyticsCache.fhAt(x, z + 6))
                    + (analytics != null ? analytics.fhWithHalo(lx, lz - 6) : ChunkAnalyticsCache.fhAt(x, z - 6)));
                if (hRing - hC < 1.8) continue;

                Block hardPan = isRed ? Blocks.SMOOTH_RED_SANDSTONE : Blocks.SMOOTH_SANDSTONE;
                chunk.setBlockState(bp, hardPan.defaultBlockState(), false);
                bp.set(x, y0 - 1, z);
                Block sub = chunk.getBlockState(bp).getBlock();
                if (sub == Blocks.SAND || sub == Blocks.RED_SAND) {
                    chunk.setBlockState(bp, (isRed ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE).defaultBlockState(), false);
                }
            }
        }
    }

    private static boolean outsideWarmOceanChunk(int x0, int z0) {
        double hMin = Math.min(MacroTerrain.height(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroTerrain.height(x0, z0), MacroTerrain.height(x0 + 15.0, z0)),
                     Math.min(MacroTerrain.height(x0, z0 + 15.0), MacroTerrain.height(x0 + 15.0, z0 + 15.0))));
        double tMax = Math.max(MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, 63.0),
            Math.max(Math.max(MacroClimate.temperatureAtHeight(x0, z0, 63.0), MacroClimate.temperatureAtHeight(x0 + 15.0, z0, 63.0)),
                     Math.max(MacroClimate.temperatureAtHeight(x0, z0 + 15.0, 63.0), MacroClimate.temperatureAtHeight(x0 + 15.0, z0 + 15.0, 63.0))));
        return hMin >= 72.0 || tMax < 19.0;
    }

    private static Block coralBlockForSpecies(int sp, boolean dead) {
        if (dead) {
            return switch (sp) {
                case 0 -> Blocks.DEAD_TUBE_CORAL_BLOCK;
                case 1 -> Blocks.DEAD_BRAIN_CORAL_BLOCK;
                case 2 -> Blocks.DEAD_BUBBLE_CORAL_BLOCK;
                case 3 -> Blocks.DEAD_FIRE_CORAL_BLOCK;
                default -> Blocks.DEAD_HORN_CORAL_BLOCK;
            };
        }
        return switch (sp) {
            case 0 -> Blocks.TUBE_CORAL_BLOCK;
            case 1 -> Blocks.BRAIN_CORAL_BLOCK;
            case 2 -> Blocks.BUBBLE_CORAL_BLOCK;
            case 3 -> Blocks.FIRE_CORAL_BLOCK;
            default -> Blocks.HORN_CORAL_BLOCK;
        };
    }

    private static Block coralPlantForSpecies(int sp) {
        return switch (sp) {
            case 0 -> Blocks.TUBE_CORAL;
            case 1 -> Blocks.BRAIN_CORAL;
            case 2 -> Blocks.BUBBLE_CORAL;
            case 3 -> Blocks.FIRE_CORAL;
            default -> Blocks.HORN_CORAL;
        };
    }

    private static Block coralFanForSpecies(int sp) {
        return switch (sp) {
            case 0 -> Blocks.TUBE_CORAL_FAN;
            case 1 -> Blocks.BRAIN_CORAL_FAN;
            case 2 -> Blocks.BUBBLE_CORAL_FAN;
            case 3 -> Blocks.FIRE_CORAL_FAN;
            default -> Blocks.HORN_CORAL_FAN;
        };
    }

    private static void coralAtollSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                          int[][] floorH, int minFloor) {
        if (minFloor >= 72 || outsideWarmOceanChunk(x0, z0)) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] ci = MacroErosion.coralAtollInfo(x, z);
                if (ci == null) continue;
                int y0 = floorH[lz][lx];
                int zone = (int) ci[0];
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                if (st.isAir() || !st.getFluidState().isEmpty()) continue;

                boolean turbid = zone == 2 && CoastalDynamics.sedimentPlumeWeight(x, z) >= 0.25;
                BlockState surf = SurfaceMaterialResolver.resolveCoralAtollSurfaceBlock(seed, x, y0, z, zone, turbid);
                if (surf == null) continue;
                chunk.setBlockState(bp, surf, false);

                if (zone == 1 && y0 >= 63) {
                    if (surf.is(Blocks.GRASS_BLOCK)) {
                        bp.set(x, y0 - 1, z);
                        if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, Blocks.DIRT.defaultBlockState(), false);
                        }
                        bp.set(x, y0 - 2, z);
                        if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, Blocks.SANDSTONE.defaultBlockState(), false);
                        }
                    } else {
                        for (int dy = 1; dy <= 2; dy++) {
                            bp.set(x, y0 - dy, z);
                            if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                                chunk.setBlockState(bp, Blocks.SANDSTONE.defaultBlockState(), false);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void decorateCoralAtoll(ChunkDecorationContext ctx) {
        int x0 = ctx.x0(), z0 = ctx.z0();
        if (outsideWarmOceanChunk(x0, z0)) return;

        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int[][] floorY = ctx.oceanFloorGrid();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] ci = MacroErosion.coralAtollInfo(x, z);
                if (ci == null) continue;
                int zone = (int) ci[0];
                int y0 = floorY[lz][lx];

                if (zone == 1 && y0 >= 64) {
                    bp.set(x, y0 + 1, z);
                    if (!chunk.getBlockState(bp).isAir()) continue;
                    bp.set(x, y0, z);
                    if (chunk.getBlockState(bp).is(Blocks.GRASS_BLOCK)) {
                        double roll = GeoMath.hash01(seed ^ 0xC02D3L, x, z);
                        if (roll < 0.30) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.SHORT_GRASS.defaultBlockState(), false);
                        } else if (roll < 0.40) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.FERN.defaultBlockState(), false);
                        }
                    }
                    continue;
                }

                if (zone == 2 && y0 >= 55 && y0 <= 61) {
                    bp.set(x, y0 + 1, z);
                    if (!chunk.getBlockState(bp).is(Blocks.WATER)) continue;
                    bp.set(x, y0, z);
                    BlockState baseSt = chunk.getBlockState(bp);
                    if (!baseSt.isFaceSturdy(chunk, bp, Direction.UP)) continue;
                    Block sub = baseSt.getBlock();
                    boolean turbid = CoastalDynamics.sedimentPlumeWeight(x, z) >= 0.25;
                    if (sub == Blocks.SAND || turbid) {
                        continue;
                    }
                    int sp = SurfaceMaterialResolver.coralColonySpecies(seed, x, z);
                    if (lx >= 2 && lx <= 13 && lz >= 2 && lz <= 13 && y0 <= 59
                            && GeoMath.hash01(seed ^ 0xC02B2L, x, z) < 0.045) {
                        Block colonyBlock = coralBlockForSpecies(sp, false);
                        int headH = GeoMath.hash01(seed ^ 0xC02B4L, x, z) < 0.45 ? 2 : 1;
                        int placedTop = y0;
                        for (int dy = 1; dy <= headH && y0 + dy <= 61; dy++) {
                            bp.set(x, y0 + dy, z);
                            if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                                chunk.setBlockState(bp, colonyBlock.defaultBlockState(), false);
                                placedTop = y0 + dy;
                            }
                        }
                        if (placedTop + 1 <= 61 && chunk.getBlockState(bp.set(x, placedTop + 1, z)).is(Blocks.WATER)) {
                            Block crown = GeoMath.hash01(seed ^ 0xC02B5L, x, z) < 0.55
                                ? coralFanForSpecies(sp) : coralPlantForSpecies(sp);
                            chunk.setBlockState(bp, crown.defaultBlockState()
                                .setValue(BaseCoralPlantTypeBlock.WATERLOGGED, true), false);
                        }
                        int ax = x + (GeoMath.hash01(seed ^ 0xC02B6L, x, z) < 0.5 ? 1 : -1);
                        int ay = floorY[lz][ax - x0] + 1;
                        if (ay <= 61 && chunk.getBlockState(bp.set(ax, ay - 1, z)).isFaceSturdy(chunk, bp, Direction.UP)
                                && chunk.getBlockState(bp.set(ax, ay, z)).is(Blocks.WATER)) {
                            chunk.setBlockState(bp, colonyBlock.defaultBlockState(), false);
                            if (ay + 1 <= 61 && chunk.getBlockState(bp.set(ax, ay + 1, z)).is(Blocks.WATER)) {
                                chunk.setBlockState(bp, coralPlantForSpecies(sp).defaultBlockState()
                                    .setValue(BaseCoralPlantTypeBlock.WATERLOGGED, true), false);
                            }
                        }
                        continue;
                    }
                    double roll = GeoMath.hash01(seed ^ 0xC02A4L, x, z);
                    if (roll < 0.06) {
                        int count = 1 + (int) (3 * GeoMath.hash01(seed ^ 0xC02A5L, x, z));
                        chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.SEA_PICKLE.defaultBlockState()
                            .setValue(SeaPickleBlock.PICKLES, count)
                            .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                    } else if (roll < 0.14) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), coralFanForSpecies(sp).defaultBlockState()
                            .setValue(BaseCoralPlantTypeBlock.WATERLOGGED, true), false);
                    } else if (roll < 0.22) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), coralPlantForSpecies(sp).defaultBlockState()
                            .setValue(BaseCoralPlantTypeBlock.WATERLOGGED, true), false);
                    }
                }
            }
        }

        // 出水白沙礁岛（Motu）稀疏斜倚热带棕榈树（委托 WegenerTreeFeatures，BFS 叶距 + PERSISTENT=false）
        int cx = ctx.cx(), cz = ctx.cz();
        for (int p = 0; p < 2; p++) {
            if (GeoMath.hash01(seed ^ (0xC02D8L + p), cx, cz) >= 0.42) continue;
            int lx = 4 + (p * 4) + (int) (4 * GeoMath.hash01(seed ^ (0xC02DAL + p), cx, cz));
            int lz = 4 + (int) (8 * GeoMath.hash01(seed ^ (0xC02DCL + p), cx, cz));
            lx = GeoMath.clamp(lx, 4, 11);
            lz = GeoMath.clamp(lz, 4, 11);
            int px = x0 + lx, pz = z0 + lz;
            double[] ci = MacroErosion.coralAtollInfo(px, pz);
            if (ci == null || (int) ci[0] != 1) continue;
            int py = floorY[lz][lx];
            if (py < 64) continue;
            BlockState base = chunk.getBlockState(bp.set(px, py, pz));
            if (base.is(Blocks.GRASS_BLOCK) || base.is(Blocks.SAND)) {
                WegenerTreeFeatures.placeAtollPalmTree(level, chunk, x0, z0, px, py, pz, seed ^ (p * 31L), bp);
            }
        }
    }

    private static void alpineGlacierSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                             int[][] h, int maxH, int[][] waterTop, boolean[][] lava,
                                             ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (maxH < 148) return;
        double tMin = Math.min(MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, maxH),
            Math.min(Math.min(MacroClimate.temperatureAtHeight(x0, z0, maxH),
                              MacroClimate.temperatureAtHeight(x0 + 15.0, z0, maxH)),
                     Math.min(MacroClimate.temperatureAtHeight(x0, z0 + 15.0, maxH),
                              MacroClimate.temperatureAtHeight(x0 + 15.0, z0 + 15.0, maxH))));
        if (tMin > -2.0
                && MacroErosion.glacialCirqueInfo(x0 + 8.0, z0 + 8.0) == null
                && MacroErosion.glacialCirqueInfo(x0, z0) == null
                && MacroErosion.glacialCirqueInfo(x0 + 15.0, z0) == null
                && MacroErosion.glacialCirqueInfo(x0, z0 + 15.0) == null
                && MacroErosion.glacialCirqueInfo(x0 + 15.0, z0 + 15.0) == null) {
            return;
        }

        long seed = MacroClimate.seed();
        double[] gTmp = new double[12];
        double[] rgTmp = new double[17];
        int[] snowLayers = new int[1];
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = h[lz][lx];
                if (y0 < 148) continue;
                int x = x0 + lx;
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                if (MacroTerrain.inActiveVolcanoCore(x, z, 32.0)
                        || VolcanicLavaFlows.sample(seed, x, z) != null) continue;

                bp.set(x, y0, z);
                BlockState st0 = chunk.getBlockState(bp);
                if (st0.isAir() || !st0.getFluidState().isEmpty()) continue;

                double tLoc = MacroClimate.temperatureAtHeight(x, z, y0);
                double pLoc = MacroClimate.precipitation(x, z);
                double[] ci = MacroErosion.glacialCirqueInfo(x, z);

                int ym = lx > 0 ? h[lz][lx - 1]
                    : (analytics != null ? analytics.solidTopWithHalo(-1, lz) : (int) Math.ceil(MacroErosion.finalHeight(x - 1, z)) - 1);
                int yp = lx < 15 ? h[lz][lx + 1]
                    : (analytics != null ? analytics.solidTopWithHalo(16, lz) : (int) Math.ceil(MacroErosion.finalHeight(x + 1, z)) - 1);
                int zm = lz > 0 ? h[lz - 1][lx]
                    : (analytics != null ? analytics.solidTopWithHalo(lx, -1) : (int) Math.ceil(MacroErosion.finalHeight(x, z - 1)) - 1);
                int zp = lz < 15 ? h[lz + 1][lx]
                    : (analytics != null ? analytics.solidTopWithHalo(lx, 16) : (int) Math.ceil(MacroErosion.finalHeight(x, z + 1)) - 1);
                double slope = Math.hypot(0.5 * (yp - ym), 0.5 * (zp - zm));
                double concave = 0.25 * (ym + yp + zm + zp) - y0;

                if (ci != null && ci[1] > 0.25) {
                    chunk.setBlockState(bp, SurfaceMaterialResolver.resolveAlpineMoraineTillBlock(seed, x, z), false);
                    if (slope < 0.55 && tLoc < -6.5
                            && Relief.fbmPublic(seed ^ 0x61A3BL, x, z, 16.0, 2, 0.5) > 0.15) {
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).isAir()) {
                            int layers = tLoc < -9.5 ? 2 : 1;
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), false);
                        }
                    }
                    continue;
                }

                if (ci != null && ci[0] >= 0.88 && ci[0] <= 1.05 && slope > 1.15) {
                    if (analytics != null && analytics.hasGeoTier()) {
                        analytics.copyGeologyAt(lx, lz, gTmp);
                        analytics.copyReliefGeoAt(lx, lz, rgTmp);
                    } else {
                        Geology.atInto(x, z, gTmp);
                        Relief.geologyInto(x, z, rgTmp);
                    }
                    chunk.setBlockState(bp, SurfaceMaterialResolver.resolveAlpineCirqueWallBlock(seed, x, y0, z, gTmp, rgTmp), false);
                    continue;
                }

                boolean inCirqueGlacier = ci != null && ci[0] < 0.90 && ci[1] <= 0.25 && slope < 1.15;
                double qIce16 = com.wegener.erosion.MountainFastScape.glacialIceFluxAt(x, z);
                double tW = GeoMath.sstep01((-4.4 - tLoc) / 2.2);
                double pW = GeoMath.sstep01((pLoc - 0.23) / 0.11);
                double hW = GeoMath.sstep01((y0 - 146.0) / 14.0);
                double slpW = 1.0 - GeoMath.sstep01((slope - 0.85) / 0.30);
                double vW = GeoMath.sstep01((MacroHydro.valleyNorm(x, z) - 0.95) / 0.25)
                    * GeoMath.sstep01((Drainage.creekSignedEdgeDistance(x, z) - 1.2) / 1.5);
                double qIceW = GeoMath.sstep01((qIce16 - 1.5) / 8.5);
                double concW = Math.max(qIceW, 0.65 * GeoMath.sstep01((concave - 0.15) / 0.45) * GeoMath.sstep01((qIce16 - 0.25) / 2.0));
                double gW = tW * pW * hW * slpW * vW * concW;
                double edgeNoise = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A3AL, x, z, 22.0, 2, 0.5);
                double gEff = gW + 0.24 * (edgeNoise - 0.5);

                if (inCirqueGlacier || (gW > 0.04 && gEff >= 0.10)) {
                    BlockState glacSt = SurfaceMaterialResolver.resolveAlpineGlacierBlock(
                        seed, x, y0, z, tLoc, slope, concave, ci, qIce16, gEff, inCirqueGlacier, edgeNoise, snowLayers);
                    chunk.setBlockState(bp, glacSt, false);
                    if (inCirqueGlacier || gEff >= 0.72) {
                        for (int dy = 1; dy <= 2; dy++) {
                            bp.set(x, y0 - dy, z);
                            BlockState sub = chunk.getBlockState(bp);
                            if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                                chunk.setBlockState(bp, Blocks.PACKED_ICE.defaultBlockState(), false);
                            }
                        }
                    }
                    bp.set(x, y0 + 1, z);
                    if (snowLayers[0] > 0) {
                        if (chunk.getBlockState(bp).isAir()) {
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, snowLayers[0]), false);
                        }
                    } else if ((inCirqueGlacier || gEff >= 0.42) && chunk.getBlockState(bp).is(Blocks.SNOW)) {
                        chunk.setBlockState(bp, Blocks.AIR.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    private static int[] ridgeVentLocalOffset(long seed, int x0, int z0) {
        if (MacroTerrain.height(x0 + 8.0, z0 + 8.0) >= 38.0) return null;
        double[] geo = MacroTerrain.geology(x0 + 8.0, z0 + 8.0);
        // geo[8] == 2 为洋中脊边界，geo[7] 为 e1 距离
        if ((int) Math.round(geo[8]) != 2 || geo[7] > 180.0) return null;
        int cx = x0 >> 4, cz = z0 >> 4;
        if (GeoMath.hash01(seed ^ 0x21D6E0L, cx, cz) >= 0.34) return null;
        int lx = GeoMath.clamp(4 + (int) (8 * GeoMath.hash01(seed ^ 0x21D6E1L, cx, cz)), 4, 11);
        int lz = GeoMath.clamp(4 + (int) (8 * GeoMath.hash01(seed ^ 0x21D6E2L, cx, cz)), 4, 11);
        return new int[] {lx, lz};
    }

    private static void placeVentWallRim(ChunkAccess chunk, int wx, int y, int wz, boolean blackstone, BlockPos.MutableBlockPos bp) {
        bp.set(wx, y, wz);
        if (chunk.getBlockState(bp).is(Blocks.WATER)) {
            Block wallB = blackstone ? Blocks.BLACKSTONE_WALL : Blocks.COBBLED_DEEPSLATE_WALL;
            chunk.setBlockState(bp, wallB.defaultBlockState().setValue(WallBlock.WATERLOGGED, true), false);
        }
    }

    private static void midOceanHydrothermalVents(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                                  int[][] floorH, int minFloor) {
        if (minFloor >= 36) return;
        long seed = MacroClimate.seed();
        int[] loc = ridgeVentLocalOffset(seed, x0, z0);
        if (loc == null) return;
        int lx = loc[0], lz = loc[1];
        int vx = x0 + lx, vz = z0 + lz;
        if (MacroTerrain.height(vx, vz) >= 36.0) return;
        double[] vGeo = MacroTerrain.geology(vx, vz);
        if ((int) Math.round(vGeo[8]) != 2 || vGeo[7] > 140.0) return;

        int yFloor = floorH[lz][lx];
        if (yFloor >= 36 || yFloor < chunk.getMinBuildHeight() + 8) return;
        bp.set(vx, yFloor + 1, vz);
        if (!chunk.getBlockState(bp).is(Blocks.WATER)) return;

        // 分级堆砌硫化物矿丘底座（半径 <= 3.8）
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                double d2 = dx * dx + dz * dz;
                if (d2 > 13.5) continue;
                int px = vx + dx, pz = vz + dz;
                int py = floorH[lz + dz][lx + dx];
                if (py >= 40) continue;
                bp.set(px, py + 1, pz);
                if (!chunk.getBlockState(bp).is(Blocks.WATER)) continue;

                bp.set(px, py, pz);
                double fMound = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x21D6E3L, px, pz, 6.0, 2, 0.5);
                Block baseB;
                if (d2 <= 5.0 && GeoMath.hash01(seed ^ 0x21D6E4L, px, pz) < 0.05) {
                    double ro = GeoMath.hash01(seed ^ 0x21D6E9L, px, pz);
                    baseB = ro < 0.55 ? Blocks.DEEPSLATE_COPPER_ORE
                        : ro < 0.85 ? Blocks.GILDED_BLACKSTONE : Blocks.DEEPSLATE_GOLD_ORE;
                } else {
                    baseB = fMound < 0.55 ? Blocks.SMOOTH_BASALT : Blocks.TUFF;
                }
                chunk.setBlockState(bp, baseB.defaultBlockState(), false);

                if (d2 <= 3.5 && d2 > 0.1) {
                    int lift = d2 <= 1.5 ? 2 : (fMound > 0.42 ? 1 : 0);
                    for (int dy = 1; dy <= lift; dy++) {
                        bp.set(px, py + dy, pz);
                        if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                            Block mb = fMound > 0.52 ? Blocks.BLACKSTONE : Blocks.BASALT;
                            chunk.setBlockState(bp, mb.defaultBlockState(), false);
                        }
                    }
                }
            }
        }

        // 收分型主烟囱（底层 4 邻扶壁 + 上段细管 + 顶口岩浆喷口与锯齿石墙缘）
        int hChimney = 5 + (int) (5 * GeoMath.hash01(seed ^ 0x21D6E5L, vx, vz));
        int topY = Math.min(54, yFloor + hChimney);
        int buttressTop = Math.min(topY - 2, yFloor + 2 + (int) (2 * GeoMath.hash01(seed ^ 0x21D6E6L, vx, vz)));
        int[][] offs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int k = 0; k < 4; k++) {
            int sx = vx + offs[k][0], sz = vz + offs[k][1];
            int syF = floorH[lz + offs[k][1]][lx + offs[k][0]];
            int kTop = Math.min(buttressTop, syF + 2 + (GeoMath.hash01((seed ^ k) ^ 0x21D6E7L, sx, sz) < 0.5 ? 1 : 0));
            for (int y = syF + 1; y <= kTop; y++) {
                bp.set(sx, y, sz);
                if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                    Block bWall = y == syF + 1 ? Blocks.POLISHED_BASALT
                        : (Relief.fbmPublic(seed ^ 0x21D6F1L, sx + y * 0.65, sz - y * 0.65, 8.0, 2, 0.5) < 0.0
                            ? Blocks.BASALT : Blocks.BLACKSTONE);
                    chunk.setBlockState(bp, bWall.defaultBlockState(), false);
                }
            }
        }
        for (int y = yFloor + 1; y < topY; y++) {
            bp.set(vx, y, vz);
            if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                Block shaft = Relief.fbmPublic(seed ^ 0x21D6F2L, vx + y * 0.65, vz - y * 0.65, 8.0, 2, 0.5) < 0.0
                    ? Blocks.BASALT : Blocks.BLACKSTONE;
                chunk.setBlockState(bp, shaft.defaultBlockState(), false);
            }
        }
        bp.set(vx, topY, vz);
        if (chunk.getBlockState(bp).is(Blocks.WATER)) {
            chunk.setBlockState(bp, Blocks.MAGMA_BLOCK.defaultBlockState(), false);
        }
        int rimPair = GeoMath.hash01(seed ^ 0x21D6E8L, vx, vz) < 0.5 ? 0 : 2;
        placeVentWallRim(chunk, vx + offs[rimPair][0], topY, vz + offs[rimPair][1], true, bp);
        placeVentWallRim(chunk, vx + offs[rimPair + 1][0], topY, vz + offs[rimPair + 1][1], false, bp);

        // 1–2 根伴生小黑烟囱
        int nSat = 1 + (GeoMath.hash01(seed ^ 0x21D6EAL, vx, vz) < 0.55 ? 1 : 0);
        int[][] satOffs = {{2, 2}, {-2, 2}, {2, -2}, {-2, -2}};
        int startIdx = (int) (4 * GeoMath.hash01(seed ^ 0x21D6EBL, vx, vz)) & 3;
        for (int sIdx = 0; sIdx < nSat; sIdx++) {
            int[] so = satOffs[(startIdx + sIdx * 2) & 3];
            int slx = GeoMath.clamp(lx + so[0], 2, 13);
            int slz = GeoMath.clamp(lz + so[1], 2, 13);
            int svx = x0 + slx, svz = z0 + slz;
            int syF = floorH[slz][slx];
            if (syF >= 40) continue;
            int sh = 2 + (int) (3 * GeoMath.hash01((seed ^ sIdx) ^ 0x21D6ECL, svx, svz));
            int sTop = Math.min(topY - 1, syF + sh);
            for (int y = syF + 1; y < sTop; y++) {
                bp.set(svx, y, svz);
                if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                    Block satB = Relief.fbmPublic(seed ^ 0x21D6F3L, svx + y * 0.65, svz - y * 0.65, 8.0, 2, 0.5) < 0.0
                        ? Blocks.BASALT : Blocks.BLACKSTONE;
                    chunk.setBlockState(bp, satB.defaultBlockState(), false);
                }
            }
            bp.set(svx, sTop, svz);
            if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                if (sIdx == 0 && GeoMath.hash01(seed ^ 0x21D6EDL, svx, svz) < 0.55) {
                    chunk.setBlockState(bp, Blocks.MAGMA_BLOCK.defaultBlockState(), false);
                } else {
                    chunk.setBlockState(bp, Blocks.BLACKSTONE_WALL.defaultBlockState().setValue(WallBlock.WATERLOGGED, true), false);
                }
            }
        }
    }

    private static void activateHydrothermalBubbles(ChunkDecorationContext ctx) {
        long seed = ctx.seed();
        int x0 = ctx.x0(), z0 = ctx.z0();
        int[] loc = ridgeVentLocalOffset(seed, x0, z0);
        if (loc == null) return;
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int minBuildY = ctx.minBuildY();
        int lx0 = loc[0], lz0 = loc[1];
        int minLx = Math.max(0, lx0 - 3), maxLx = Math.min(15, lx0 + 3);
        int minLz = Math.max(0, lz0 - 3), maxLz = Math.min(15, lz0 + 3);
        for (int lz = minLz; lz <= maxLz; lz++) {
            for (int lx = minLx; lx <= maxLx; lx++) {
                int vx = x0 + lx, vz = z0 + lz;
                int ySurf = ctx.resolveOceanFloorY(lx, lz);
                for (int y = Math.min(55, ySurf + 12); y >= Math.max(minBuildY, ySurf - 2); y--) {
                    bp.set(vx, y, vz);
                    if (chunk.getBlockState(bp).is(Blocks.MAGMA_BLOCK)) {
                        bp.set(vx, y + 1, vz);
                        if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                            level.scheduleTick(new BlockPos(vx, y, vz), Blocks.MAGMA_BLOCK, 1);
                        }
                        break;
                    }
                }
            }
        }
    }

    private static int borderSafeFloorSlope(int[][] floorH, int x0, int z0, int lx, int lz, int y0,
                                            ChunkAnalyticsCache.ChunkAnalytics analytics) {
        int x = x0 + lx, z = z0 + lz;
        int xL = lx > 0 ? floorH[lz][lx - 1]
            : (analytics != null ? analytics.solidTopWithHalo(-1, lz) : (int) Math.ceil(MacroErosion.finalHeight(x - 1, z)) - 1);
        int xR = lx < 15 ? floorH[lz][lx + 1]
            : (analytics != null ? analytics.solidTopWithHalo(16, lz) : (int) Math.ceil(MacroErosion.finalHeight(x + 1, z)) - 1);
        int zD = lz > 0 ? floorH[lz - 1][lx]
            : (analytics != null ? analytics.solidTopWithHalo(lx, -1) : (int) Math.ceil(MacroErosion.finalHeight(x, z - 1)) - 1);
        int zU = lz < 15 ? floorH[lz + 1][lx]
            : (analytics != null ? analytics.solidTopWithHalo(lx, 16) : (int) Math.ceil(MacroErosion.finalHeight(x, z + 1)) - 1);
        return Math.max(Math.max(Math.abs(y0 - xL), Math.abs(y0 - xR)),
                        Math.max(Math.abs(y0 - zD), Math.abs(y0 - zU)));
    }

    /** 冲积扇（扇顶粗砾→扇中卵石粗土）与三角洲泛滥平原（水道/低洼分选泥沙黏土）克制表层分选。 */
    private static void alluvialAndDeltaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                                int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                                boolean hasSubSea, ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (maxFloor < 62 && !hasSubSea) return;
        boolean hasCandidate = false;
        final double[][] probes = {
            {x0 + 8.0, z0 + 8.0},
            {x0, z0}, {x0 + 15.0, z0}, {x0, z0 + 15.0}, {x0 + 15.0, z0 + 15.0}
        };
        for (double[] pr : probes) {
            if (MacroErosion.alluvialFanInfo(pr[0], pr[1]) != null
                    || MacroErosion.deltaU(pr[0], pr[1]) <= 1.50
                    || MacroErosion.lacustrineDeltaInfo(pr[0], pr[1]) != null) {
                hasCandidate = true;
                break;
            }
        }
        if (!hasCandidate) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = floorH[lz][lx];
                int x = x0 + lx;
                if (y0 < 62 && (!hasSubSea || !chunk.getBlockState(bp.set(x, y0 + 1, z)).getFluidState().isEmpty())) continue;
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                if (borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0, analytics) > 2) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!SurfaceBlockPredicates.isNaturalSoilOrSand(cur)) continue;

                double[] fi = MacroErosion.alluvialFanInfo(x, z);
                if (fi != null && fi[0] < 0.85 && (y0 >= 64 || y0 < 62)) {
                    double u = fi[0];
                    double n1 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xA11F4L, x, z, 22.0, 2, 0.5);
                    double n2 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xA11F5L, x, z, 13.0, 2, 0.5);
                    double m = 0.72 * n1 + 0.28 * n2;
                    if (u < 0.35) {
                        if (m < 0.44) {
                            chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                        } else if (m < 0.68) {
                            chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                        }
                    } else {
                        double w = 1.0 - GeoMath.sstep01((u - 0.35) / 0.50);
                        if (m < 0.34 * w) {
                            chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                        } else if (m < 0.58 * w) {
                            chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                        } else if (MacroClimate.precipitation(x, z) < 0.35 && m < 0.72 * w) {
                            chunk.setBlockState(bp, Blocks.SAND.defaultBlockState(), false);
                        }
                    }
                    continue;
                }

                double du = MacroErosion.deltaU(x, z);
                if (du < 1.05 && y0 >= 62 && y0 <= 66) {
                    boolean nearWay = MacroErosion.inDeltaWaterwayBuffer(x, z, 4.5)
                        || MacroHydro.channelDist(x, z) <= 14.0;
                    double dn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xDE175L, x, z, 18.0, 2, 0.5);
                    double w = 1.0 - GeoMath.sstep01((du - 0.15) / 0.90);
                    if (nearWay && y0 <= 64) {
                        if (dn < 0.22) {
                            chunk.setBlockState(bp, Blocks.CLAY.defaultBlockState(), false);
                        } else if (dn < 0.62) {
                            chunk.setBlockState(bp, Blocks.MUD.defaultBlockState(), false);
                        } else if (dn < 0.78) {
                            chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                        }
                    } else if (y0 <= 65 && w > 0.15) {
                        if (dn < 0.32 * w) {
                            chunk.setBlockState(bp, Blocks.MUD.defaultBlockState(), false);
                        } else if (dn < 0.50 * w) {
                            chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                        }
                    }
                    continue;
                }

                double[] ld = MacroErosion.lacustrineDeltaInfo(x, z);
                if (ld != null && ld[0] < 1.15 && y0 >= (int) Math.floor(ld[1]) - 1 && y0 <= (int) Math.ceil(ld[1]) + 2) {
                    double ldn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A4D3L, x, z, 14.0, 2, 0.5);
                    double lw = 1.0 - GeoMath.sstep01((ld[0] - 0.18) / 0.97);
                    boolean nearChannel = MacroHydro.channelDist(x, z) <= 10.0;
                    if (ld[3] < 0.45) {
                        if (nearChannel || ldn < 0.48 * lw) {
                            chunk.setBlockState(bp, Blocks.SAND.defaultBlockState(), false);
                        } else if (ldn < 0.72 * lw) {
                            chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                        } else if (ldn < 0.88 * lw) {
                            chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                        }
                    } else if (lw > 0.12) {
                        if (ldn < 0.44 * lw) {
                            chunk.setBlockState(bp, Blocks.MUD.defaultBlockState(), false);
                        } else if (ldn < 0.68 * lw) {
                            chunk.setBlockState(bp, Blocks.CLAY.defaultBlockState(), false);
                        } else if (ldn < 0.84 * lw) {
                            chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                        }
                    }
                }
            }
        }
    }

    private static boolean hasChunkGeothermalPotential(int x0, int z0) {
        return Geothermal.hasGeothermalPotential(x0 + 8.0, z0 + 8.0)
            || Geothermal.hasGeothermalPotential(x0 - 16.0, z0 - 16.0)
            || Geothermal.hasGeothermalPotential(x0 + 32.0, z0 + 32.0)
            || Geothermal.hasGeothermalPotential(x0 - 16.0, z0 + 32.0)
            || Geothermal.hasGeothermalPotential(x0 + 32.0, z0 - 16.0);
    }

    private static boolean isGeothermalFeatureAt(long seed, int x, int z, double[] tOut12) {
        double[] ca = MacroTerrain.calderaAt(x, z);
        if (Geothermal.evalTerraceColumn(seed, x, z, ca, tOut12)) {
            return true;
        }
        int gi0 = Math.floorDiv(x, Geothermal.HS_G);
        int gj0 = Math.floorDiv(z, Geothermal.HS_G);
        for (int dj = -2; dj <= 2; dj++) {
            for (int di = -2; di <= 2; di++) {
                double[] sp = Geothermal.spring(seed, gi0 + di, gj0 + dj);
                if (sp == null) continue;
                double reach = sp[2] + 2.0 + sp[5];
                double dx = x - sp[0], dz = z - sp[1];
                if (dx * dx + dz * dz <= reach * reach) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 五类湖岸表层物理分异：退缩咸水蒸发岩带 / 基岩断崖 / 冰砾石滩 / 泥沙芦苇沼 / 沙质湖滩（含 16m 真实湿岸距与地貌互斥保护）。 */
    private static void lakeShoreSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                         int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                         boolean hasSubSea, ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (maxFloor < 60 && !hasSubSea) return;
        double[] lk3 = new double[3];
        boolean mayHaveShore = MacroHydro.nearestWetLakeInfo(x0 + 8.0, z0 + 8.0, 48.0, lk3)
            || MacroErosion.hasPondWithin(x0 + 8.0, z0 + 8.0, 20.0)
            || MacroHydro.lakeShoreContext(x0 + 8.0, z0 + 8.0, floorH[8][8] + 0.5) != null
            || MacroHydro.lakeShoreContext(x0, z0, floorH[0][0] + 0.5) != null
            || MacroHydro.lakeShoreContext(x0 + 15.0, z0, floorH[0][15] + 0.5) != null
            || MacroHydro.lakeShoreContext(x0, z0 + 15.0, floorH[15][0] + 0.5) != null
            || MacroHydro.lakeShoreContext(x0 + 15.0, z0 + 15.0, floorH[15][15] + 0.5) != null;
        if (!mayHaveShore) return;

        long seed = MacroClimate.seed();
        double[] wb = new double[6];
        boolean checkGeo = hasChunkGeothermalPotential(x0, z0);
        double[] geoTmp = checkGeo ? new double[12] : null;
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                int y0 = floorH[lz][lx];
                int x = x0 + lx;
                if (y0 < 62 && (!hasSubSea || !chunk.getBlockState(bp.set(x, y0 + 1, z)).getFluidState().isEmpty())) continue;

                double[] mCtx = MacroHydro.lakeShoreContext(x, z, y0 + 0.5);
                double[] pCtx = mCtx == null ? MacroErosion.pondShoreContext(x, z) : null;
                if (mCtx == null && pCtx == null) continue;

                boolean isMacro = mCtx != null;
                double eqLv = isMacro ? mCtx[0] : pCtx[1];
                double paleoFill = isMacro ? mCtx[1] : eqLv;
                int gen = (int) Math.round(isMacro ? mCtx[2] : pCtx[4]);
                boolean shrinking = isMacro && mCtx[3] > 0.5;
                if (!isMacro && (pCtx[0] < 0.90 || pCtx[0] > 1.24)) continue;

                boolean nearWetMacro = !isMacro || (MacroHydro.nearestWetLakeInfo(x, z, 36.0, lk3) && lk3[0] <= 24.0);
                if (isMacro && !shrinking && !nearWetMacro) continue;

                double above = y0 - eqLv;
                double maxAbove = shrinking ? Math.min(6.5, Math.max(4.5, paleoFill - eqLv)) : 6.5;
                if (above < -1.2 || above > maxAbove + 0.5) continue;

                // 互斥保护：禁止覆写活跃入湖三角洲、干盐滩、热泉/钙华阶地与活跃河槽/溪床
                double[] ldi = MacroErosion.lacustrineDeltaInfo(x, z);
                if (ldi != null && ldi[0] < 1.05) continue;
                double[] si = MacroErosion.saltPlayaInfo(x, z);
                if (si != null && si[0] > 0.25) continue;
                if ((MacroHydro.valleyNorm(x, z) < 0.85 && MacroHydro.riverEdgeDistance(x, z) < 3.0)
                        || Drainage.creekSignedEdgeDistance(x, z) < 2.5) continue;
                if (checkGeo && isGeothermalFeatureAt(seed, x, z, geoTmp)) continue;

                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!SurfaceBlockPredicates.isShoreReplaceable(cur)) continue;

                int slope = borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0, analytics);
                double n1 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E1L, x, z, 15.0, 2, 0.5);
                double n2 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E2L, x, z, 7.0, 2, 0.5);
                double noise = 0.68 * n1 + 0.32 * n2;
                double aboveJit = 0.6 * (n2 - 0.5);

                boolean isGlacial = isMacro ? (gen == MacroHydro.LAKE_GENESIS_GLACIAL) : (gen == 3 || gen == 4);
                boolean isRift = isMacro ? (gen == MacroHydro.LAKE_GENESIS_TECTONIC_RIFT) : (gen == 1);
                boolean isKarst = !isMacro && gen == 2;
                boolean isThermokarst = !isMacro && gen == 5;
                boolean isValleyPool = !isMacro && gen == 6;
                boolean isAlluvialOrStd = isMacro
                    ? (gen == MacroHydro.LAKE_GENESIS_ALLUVIAL || gen == MacroHydro.LAKE_GENESIS_STANDARD)
                    : (gen == 0);

                // 1) 基岩陡岸 / 裂谷断崖 / 喀斯特灰岩峭岸（前置优先于退缩盐滩，陡坡一律露基岩）
                if ((nearWetMacro || above <= paleoFill - eqLv + aboveJit)
                        && (slope >= 3 || ((isRift || isKarst) && slope >= 2))) {
                    Block rock;
                    if (isKarst) {
                        rock = noise < 0.36 ? Blocks.CALCITE
                            : noise < 0.72 ? Blocks.STONE
                            : noise < 0.88 ? Blocks.MOSSY_COBBLESTONE
                            : Blocks.ANDESITE;
                    } else if (isRift && (slope >= 4 || noise < 0.42)) {
                        rock = noise < 0.35 ? Blocks.BASALT
                            : noise < 0.65 ? Blocks.SMOOTH_BASALT
                            : noise < 0.85 ? Blocks.TUFF
                            : Blocks.ANDESITE;
                    } else {
                        rock = noise < 0.42 ? Blocks.STONE : noise < 0.74 ? Blocks.ANDESITE : Blocks.TUFF;
                    }
                    chunk.setBlockState(bp, rock.defaultBlockState(), false);
                    continue;
                }

                double temp = MacroClimate.temperatureAtHeight(x, z, y0);
                // 2) 退缩咸水湖蒸发岩盐滩（共享 SurfaceMaterialResolver 热力学单一真相）
                if (shrinking && above >= -0.5 && slope <= 2) {
                    BlockState evap = SurfaceMaterialResolver.resolveLakeShoreEvaporite(
                        seed, x, y0, z, eqLv, paleoFill, slope, temp, noise, wb);
                    if (evap != null) {
                        chunk.setBlockState(bp, evap, false);
                        continue;
                    }
                }
                if (!nearWetMacro) continue;

                // 2b) 喀斯特缓岸碳酸盐岩滩
                if (isKarst && slope <= 2 && above <= 2.4 + aboveJit) {
                    if (noise < 0.42) {
                        chunk.setBlockState(bp, Blocks.CALCITE.defaultBlockState(), false);
                    } else if (noise < 0.72) {
                        chunk.setBlockState(bp, Blocks.STONE.defaultBlockState(), false);
                    } else if (noise < 0.88) {
                        chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                    }
                    continue;
                }

                // 2c) 多年冻土热喀斯特低温泥炭/冻融碎屑浅岸
                if (isThermokarst && slope <= 2 && above <= 2.2 + aboveJit) {
                    if (noise < 0.36) {
                        chunk.setBlockState(bp, Blocks.MUD.defaultBlockState(), false);
                    } else if (noise < 0.68) {
                        chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                    } else if (noise < 0.88) {
                        chunk.setBlockState(bp, Blocks.PODZOL.defaultBlockState(), false);
                    } else {
                        chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                    }
                    continue;
                }

                // 2d) 山谷小水潭（溪流串珠潭/山间渗流潭）卵石苔岩清岸，绝不误涂海滩沙
                if (isValleyPool && slope <= 2 && above <= 2.4 + aboveJit) {
                    if (above <= 1.2) {
                        chunk.setBlockState(bp, (noise < 0.56 ? Blocks.GRAVEL
                            : noise < 0.82 ? Blocks.COBBLESTONE
                            : Blocks.MOSSY_COBBLESTONE).defaultBlockState(), false);
                    } else if (noise < 0.40) {
                        chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                    } else if (noise < 0.68) {
                        chunk.setBlockState(bp, Blocks.MOSSY_COBBLESTONE.defaultBlockState(), false);
                    } else if (noise < 0.88) {
                        chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                    }
                    continue;
                }

                double tempJit = temp + 1.8 * (n1 - 0.5);
                // 3) 冷区 / 冰川 / 砾石滩岸（近水线 above <= 1.2 保持纯净砾石/圆石，禁止椒盐草土斑点）
                if (slope <= 2 && above <= 2.6 + aboveJit && (tempJit < 7.5 || isGlacial || slope == 2)) {
                    if (above <= 1.2) {
                        chunk.setBlockState(bp, (noise < 0.68 ? Blocks.GRAVEL : Blocks.COBBLESTONE).defaultBlockState(), false);
                    } else if (noise < 0.52) {
                        chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                    } else if (noise < 0.76) {
                        chunk.setBlockState(bp, Blocks.COBBLESTONE.defaultBlockState(), false);
                    } else if (noise < 0.90) {
                        chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                    }
                    continue;
                }

                double precip = MacroClimate.precipitation(x, z);
                double precipJit = precip + 0.08 * (n1 - 0.5);
                // 4) 湿润冲积泥沼苇岸
                if (slope <= 1 && above <= 1.8 + aboveJit && precipJit >= 0.42 && tempJit >= 2.0 && isAlluvialOrStd) {
                    if (noise < 0.38) {
                        chunk.setBlockState(bp, Blocks.MUD.defaultBlockState(), false);
                    } else if (noise < 0.60) {
                        chunk.setBlockState(bp, Blocks.CLAY.defaultBlockState(), false);
                    } else if (noise < 0.78) {
                        chunk.setBlockState(bp, Blocks.MOSS_BLOCK.defaultBlockState(), false);
                    } else if (noise < 0.90) {
                        chunk.setBlockState(bp, Blocks.GRASS_BLOCK.defaultBlockState(), false);
                    }
                    continue;
                }

                // 5) 沙质湖滩（近水线 above <= 1.2 保持纯净沙/砂岩，仅向陆高滩过渡带允许粗土）
                if (slope <= 1 && above <= 2.2 + aboveJit) {
                    if (above <= 1.2) {
                        chunk.setBlockState(bp, (noise < 0.78 ? Blocks.SAND : Blocks.SANDSTONE).defaultBlockState(), false);
                    } else if (noise < 0.62) {
                        chunk.setBlockState(bp, Blocks.SAND.defaultBlockState(), false);
                    } else if (noise < 0.78) {
                        chunk.setBlockState(bp, Blocks.SANDSTONE.defaultBlockState(), false);
                    } else if (noise < 0.90) {
                        chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    /** 山麓冰川指状湖下游弧形终碛堤坝粗砾/冰碛杂砾石表层涂装（含 5 点区块级极速早退）。 */
    private static void piedmontMoraineSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                               int[][] floorH, int minFloor, int maxFloor,
                                               int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 64 || minFloor > 165) return;
        if (MacroErosion.glacialPiedmontInfo(x0 + 8.0, z0 + 8.0) == null
                && MacroErosion.glacialPiedmontInfo(x0, z0) == null
                && MacroErosion.glacialPiedmontInfo(x0 + 15.0, z0) == null
                && MacroErosion.glacialPiedmontInfo(x0, z0 + 15.0) == null
                && MacroErosion.glacialPiedmontInfo(x0 + 15.0, z0 + 15.0) == null) {
            return;
        }
        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                int y0 = floorH[lz][lx];
                if (y0 < 64 || y0 > 165) continue;
                int x = x0 + lx;
                double[] pi = MacroErosion.glacialPiedmontInfo(x, z);
                if (pi == null || pi[1] <= 0.25) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!SurfaceBlockPredicates.isShoreReplaceable(cur)) continue;
                chunk.setBlockState(bp, SurfaceMaterialResolver.resolvePiedmontMoraineBlock(seed, x, z), false);
            }
        }
    }

    private static boolean chunkMayHavePiedmontSpring(int x0, int z0) {
        double[] cell = MacroErosion.piedmontSpringCell(Math.floorDiv(x0, 256), Math.floorDiv(z0, 256));
        if (cell == null) return false;
        double reach = cell[3] * 1.25 + cell[6] * 5.0 + 22.0;
        return x0 + 15.0 >= cell[0] - reach && x0 <= cell[0] + reach
            && z0 + 15.0 >= cell[1] - reach && z0 <= cell[1] + reach;
    }

    /** 0.5.0 山前泉眼绿洲与岩溶接触泉地表介质分选涂装（256m 单元级精确包络早退，零区块缝裁切）。 */
    private static void piedmontSpringSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                              int[][] floorH, int minFloor, int maxFloor,
                                              int[][] waterTop, boolean[][] lava,
                                              ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (maxFloor < 63 || minFloor > 182) return;
        if (!chunkMayHavePiedmontSpring(x0, z0)) return;
        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (lava[lz][lx]) continue;
                int y0 = floorH[lz][lx];
                if (y0 < 58 || y0 > 182) continue;
                int x = x0 + lx;
                double[] si = MacroErosion.piedmontSpringInfo(x, z);
                if (si == null) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!SurfaceBlockPredicates.isShoreReplaceable(cur)) continue;

                boolean fanToe = (int) si[0] == PiedmontSprings.KIND_FAN_TOE;
                boolean submerged = waterTop[lz][lx] != WaterFill.NONE && (si[1] > 0.05 || si[2] > 0.05);
                if (!submerged && (waterTop[lz][lx] != WaterFill.NONE || si[3] <= 0.15
                        || borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0, analytics) > 2)) {
                    continue;
                }
                BlockState springSt = SurfaceMaterialResolver.resolvePiedmontSpringBlock(
                    seed, x, z, fanToe, submerged, si[3]);
                if (springSt != null) {
                    chunk.setBlockState(bp, springSt, false);
                }
            }
        }
    }

    /** Sand↔Grass、Badlands↔Grass/Sand、Snow↔Grass、Ice/Snow↔Barrens、Barrens↔Grass、Ice↔Snow 的 3–5 格干燥缓坡边界跨区块 24×24 羽化（带极速同质区块早退）。 */
    private static void biomeHardBorderFeather(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                               int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                               boolean hasSubSea, ChunkAnalyticsCache.ChunkAnalytics analytics,
                                               WegenerChunkGenerator.SurfaceZoneMap zoneMap) {
        if (maxFloor < 62 && !hasSubSea) return;
        long seed = MacroClimate.seed();
        double[] lk3 = new double[3];
        boolean checkLake = MacroHydro.nearestWetLakeInfo(x0 + 8.0, z0 + 8.0, 22.0, lk3);
        boolean checkPond = MacroErosion.hasPondWithin(x0 + 8.0, z0 + 8.0, 20.0);
        boolean checkPlaya = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0) < 0.40
            || MacroClimate.precipitation(x0, z0) < 0.40
            || MacroClimate.precipitation(x0 + 15.0, z0) < 0.40
            || MacroClimate.precipitation(x0, z0 + 15.0) < 0.40
            || MacroClimate.precipitation(x0 + 15.0, z0 + 15.0) < 0.40;
        boolean checkGeo = hasChunkGeothermalPotential(x0, z0);
        double[] geoTmp = checkGeo ? new double[12] : null;

        byte[][] fam = new byte[24][24]; // 1=GRASS, 2=SAND, 3=BADLANDS, 4=SNOW, 5=BARRENS_ROCK, 6=ICE; -1=未解算外环
        int[][] haloH = new int[24][24];
        for (int hz = 0; hz < 24; hz++) {
            for (int hx = 0; hx < 24; hx++) {
                if (hx < 4 || hx >= 20 || hz < 4 || hz >= 20) fam[hz][hx] = -1;
            }
        }
        int famMask = 0;
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = floorH[lz][lx];
                haloH[lz + 4][lx + 4] = y0;
                int x = x0 + lx;
                if ((y0 < 62 && (!hasSubSea || !chunk.getBlockState(bp.set(x, y0 + 1, z)).getFluidState().isEmpty()))
                        || waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                if (checkLake && MacroHydro.nearestWetLakeInfo(x, z, 10.0, lk3) && y0 <= lk3[1] + 4.0) continue;
                if (checkPond) {
                    double[] pc = MacroErosion.pondShoreContext(x, z);
                    if (pc != null && pc[0] <= 1.24 && y0 <= pc[1] + 3.0) continue;
                }
                if (checkPlaya) {
                    double[] si = MacroErosion.saltPlayaInfo(x, z);
                    if (si != null && si[0] > 0.15) continue;
                }
                if (checkGeo && isGeothermalFeatureAt(seed, x, z, geoTmp)) continue;

                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                byte f = 0;
                if (st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.POWDER_SNOW)) {
                    f = 4;
                } else if (st.is(Blocks.PACKED_ICE) || st.is(Blocks.BLUE_ICE) || st.is(Blocks.ICE)) {
                    f = 6;
                } else if (st.is(Blocks.SAND)) {
                    f = 2;
                } else if (SurfaceBlockPredicates.isBadlandsBlock(st)) {
                    boolean trueBadlands = zoneMap != null
                        ? (ClimateZone.isBadlands(zoneMap.at(lx, lz)) && Relief.badlands(x, z) > 0.25)
                        : Relief.badlands(x, z) > 0.35;
                    if (trueBadlands) {
                        f = 3;
                    }
                } else if (st.is(Blocks.GRASS_BLOCK)) {
                    bp.set(x, y0 + 1, z);
                    BlockState up = chunk.getBlockState(bp);
                    if (up.isAir()) {
                        f = 1;
                    }
                } else if ((st.is(Blocks.STONE) || st.is(Blocks.ANDESITE) || st.is(Blocks.TUFF)
                        || st.is(Blocks.GRAVEL) || st.is(Blocks.COARSE_DIRT))
                        && (y0 >= 115 || MacroClimate.temperatureAtHeight(x, z, y0) < -1.5)) {
                    f = 5;
                }
                if (f != 0) {
                    fam[lz + 4][lx + 4] = f;
                    famMask |= (1 << f);
                }
            }
        }
        if (famMask == 0) return;
        if (Integer.bitCount(famMask) < 2) {
            final int[] ringIdx = {0, 3, 6, 9, 12, 15, 18, 21, 23};
            for (int r : ringIdx) {
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 0, analytics);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 23, analytics);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 0, r, analytics);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 23, r, analytics);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 3, analytics);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 20, analytics);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 3, r, analytics);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 20, r, analytics);
            }
            famMask &= ~1;
        }
        if (Integer.bitCount(famMask) < 2) return;
        boolean pairGrassSand = (famMask & 6) == 6;
        boolean pairGrassBad = (famMask & 10) == 10;
        boolean pairSandBad = (famMask & 12) == 12;
        boolean pairGrassSnow = (famMask & 18) == 18;
        boolean pairIceBarrens = (famMask & ((1 << 6) | (1 << 5))) == ((1 << 6) | (1 << 5));
        boolean pairSnowBarrens = (famMask & ((1 << 4) | (1 << 5))) == ((1 << 4) | (1 << 5));
        boolean pairGrassBarrens = (famMask & ((1 << 1) | (1 << 5))) == ((1 << 1) | (1 << 5));
        boolean pairIceSnow = (famMask & ((1 << 6) | (1 << 4))) == ((1 << 6) | (1 << 4));
        if (!pairGrassSand && !pairGrassBad && !pairSandBad && !pairGrassSnow
                && !pairIceBarrens && !pairSnowBarrens && !pairGrassBarrens && !pairIceSnow) return;

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                byte f = fam[lz + 4][lx + 4];
                if (f == 0) continue;
                int compMask = switch (f) {
                    case 1 -> (1 << 2) | (1 << 3) | (1 << 4) | (1 << 5);
                    case 2 -> (1 << 1) | (1 << 3);
                    case 3 -> (1 << 1) | (1 << 2);
                    case 4 -> (1 << 1) | (1 << 5) | (1 << 6);
                    case 5 -> (1 << 1) | (1 << 4) | (1 << 6);
                    case 6 -> (1 << 4) | (1 << 5);
                    default -> 0;
                };
                if ((famMask & compMask) == 0) continue;

                int y0 = floorH[lz][lx];
                if (borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0, analytics) > 2) continue;
                int x = x0 + lx;
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                if (MacroHydro.valleyNorm(x, z) < 1.35 || Drainage.creekSignedEdgeDistance(x, z) < 6.0) continue;
                if (y0 <= 68 && MacroClimate.coastalBeachInfo(x, z)[0] > 0.05) continue;

                int bestD2 = 99;
                byte nearFam = 0;
                int hx = lx + 4, hz = lz + 4;
                for (int nz = hz - 4; nz <= hz + 4; nz++) {
                    int dz = nz - hz;
                    for (int nx = hx - 4; nx <= hx + 4; nx++) {
                        int dx = nx - hx;
                        int d2 = dx * dx + dz * dz;
                        if (d2 > 20 || d2 >= bestD2) continue;
                        byte nf = haloFamAt(fam, haloH, x0, z0, nx, nz, analytics);
                        if (nf == 0 || (compMask & (1 << nf)) == 0) continue;
                        if (Math.abs(haloH[nz][nx] - y0) <= 2) {
                            bestD2 = d2;
                            nearFam = nf;
                        }
                    }
                }
                if (nearFam == 0) continue;

                double d = Math.sqrt(bestD2);
                double w = 0.62 * (1.0 - GeoMath.sstep01((d - 0.8) / 3.8));
                double roll = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xF3A71L, x, z, 14.0, 2, 0.5);
                if (roll >= w) continue;

                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (f == 2 && nearFam == 1) {
                    chunk.setBlockState(bp, (roll < w * 0.55 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK).defaultBlockState(), false);
                } else if (f == 1 && nearFam == 2) {
                    chunk.setBlockState(bp, (roll < w * 0.45 ? Blocks.SAND : Blocks.COARSE_DIRT).defaultBlockState(), false);
                } else if (f == 3 && (nearFam == 1 || nearFam == 2)) {
                    Block repl = nearFam == 2
                        ? (roll < w * 0.55 ? Blocks.SAND : Blocks.RED_SAND)
                        : (roll < w * 0.55 ? Blocks.COARSE_DIRT : Blocks.RED_SAND);
                    chunk.setBlockState(bp, repl.defaultBlockState(), false);
                } else if ((f == 1 || f == 2) && nearFam == 3) {
                    Block repl = f == 2 ? Blocks.RED_SAND : Blocks.COARSE_DIRT;
                    chunk.setBlockState(bp, repl.defaultBlockState(), false);
                } else if (f == 4 && nearFam == 1 && !cur.is(Blocks.POWDER_SNOW)) {
                    if (cur.is(Blocks.SNOW_BLOCK)) {
                        chunk.setBlockState(bp, Blocks.GRASS_BLOCK.defaultBlockState().setValue(SnowyDirtBlock.SNOWY, true), false);
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).isAir()) {
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1), false);
                        }
                    } else if (cur.is(Blocks.GRASS_BLOCK)) {
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).is(Blocks.SNOW)) {
                            chunk.setBlockState(bp, Blocks.AIR.defaultBlockState(), false);
                            bp.set(x, y0, z);
                            chunk.setBlockState(bp, Blocks.GRASS_BLOCK.defaultBlockState(), false);
                        }
                    }
                } else if (f == 1 && nearFam == 4) {
                    bp.set(x, y0 + 1, z);
                    if (chunk.getBlockState(bp).isAir()) {
                        chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1), false);
                        bp.set(x, y0, z);
                        chunk.setBlockState(bp, Blocks.GRASS_BLOCK.defaultBlockState().setValue(SnowyDirtBlock.SNOWY, true), false);
                    }
                } else if (f == 1 && nearFam == 5) {
                    Block repl = roll < w * 0.55 ? Blocks.COARSE_DIRT
                        : (roll < w * 0.85 ? Blocks.GRAVEL : Blocks.ANDESITE);
                    chunk.setBlockState(bp, repl.defaultBlockState(), false);
                } else if (f == 5 && nearFam == 1) {
                    Block repl = roll < w * 0.48 ? Blocks.COARSE_DIRT
                        : (roll < w * 0.78 ? Blocks.GRAVEL : Blocks.GRASS_BLOCK);
                    chunk.setBlockState(bp, repl.defaultBlockState(), false);
                } else if (f == 6 && nearFam == 4) {
                    if (roll < w * 0.60) {
                        chunk.setBlockState(bp, Blocks.SNOW_BLOCK.defaultBlockState(), false);
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).isAir()) {
                            int layers = roll < w * 0.30 ? 2 : 1;
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), false);
                        }
                    } else if (cur.is(Blocks.BLUE_ICE)) {
                        chunk.setBlockState(bp, Blocks.PACKED_ICE.defaultBlockState(), false);
                    }
                } else if (f == 4 && nearFam == 6 && !cur.is(Blocks.POWDER_SNOW) && cur.is(Blocks.SNOW_BLOCK)) {
                    if (roll < w * 0.55) {
                        chunk.setBlockState(bp, Blocks.PACKED_ICE.defaultBlockState(), false);
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).is(Blocks.SNOW)) {
                            chunk.setBlockState(bp, Blocks.AIR.defaultBlockState(), false);
                        }
                    } else {
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).isAir()) {
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1), false);
                        }
                    }
                } else if (f == 6 && nearFam == 5) {
                    if (roll < w * 0.55) {
                        chunk.setBlockState(bp, Blocks.SNOW_BLOCK.defaultBlockState(), false);
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).isAir()) {
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1), false);
                        }
                    } else {
                        chunk.setBlockState(bp, (roll < w * 0.80 ? Blocks.GRAVEL : Blocks.ANDESITE).defaultBlockState(), false);
                    }
                } else if (f == 5 && (nearFam == 6 || nearFam == 4)) {
                    if (nearFam == 6 && roll < w * 0.35) {
                        chunk.setBlockState(bp, Blocks.SNOW_BLOCK.defaultBlockState(), false);
                    } else {
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).isAir()) {
                            int layers = (nearFam == 6 && roll < w * 0.65) ? 2 : 1;
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), false);
                        }
                    }
                } else if (f == 4 && nearFam == 5 && !cur.is(Blocks.POWDER_SNOW) && cur.is(Blocks.SNOW_BLOCK)) {
                    chunk.setBlockState(bp, (roll < w * 0.50 ? Blocks.GRAVEL : Blocks.ANDESITE).defaultBlockState(), false);
                    bp.set(x, y0 + 1, z);
                    if (chunk.getBlockState(bp).isAir()) {
                        chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1), false);
                    }
                }
            }
        }
    }

    private static byte haloFamAt(byte[][] fam, int[][] haloH, int x0, int z0, int hx, int hz,
                                  ChunkAnalyticsCache.ChunkAnalytics analytics) {
        byte cached = fam[hz][hx];
        if (cached >= 0) return cached;
        int lx = hx - 4, lz = hz - 4;
        int x = x0 + lx, z = z0 + lz;
        int y0 = analytics != null
            ? analytics.solidTopWithHalo(lx, lz)
            : (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1;
        haloH[hz][hx] = y0;
        byte f = SurfaceMaterialResolver.predictHaloFamily(x, z, y0);
        fam[hz][hx] = f;
        return f;
    }

    private static double[] nearestStyledHeadwater(java.util.List<double[]> heads, int x, int z) {
        double[] best = null;
        double bestD2 = 1e18;
        for (int i = 0; i < heads.size(); i++) {
            double[] hw = heads.get(i);
            int kind = (int) hw[5];
            if (kind < Drainage.HEAD_KARST_CAVE || kind > Drainage.HEAD_MARSH) continue;
            double dx = x - hw[0], dz = z - hw[1];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) {
                bestD2 = d2;
                best = hw;
            }
        }
        return best;
    }

    /**
     * Phase 1.4：溪流发源地地质与湿地表层（岩溶伏流钙华、冰川冰舌/冰碛、泉眼卵石苔石、渗水湿地泥炭沼泽）。
     * 采用 12–16 格连续 {@code fbm} 斑块而非逐格椒盐噪声，并按高度护栏跳过洞顶高脊表层。
     */
    private static void headwaterSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                         int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 62) return;
        var heads = Drainage.styledHeadwatersNear(x0, z0, x0 + 15.0, z0 + 15.0, 20.0);
        if (heads.isEmpty()) return;

        boolean anyStyled = false;
        for (int i = 0; i < heads.size(); i++) {
            int k = (int) heads.get(i)[5];
            if (k >= Drainage.HEAD_KARST_CAVE && k <= Drainage.HEAD_MARSH) {
                anyStyled = true;
                break;
            }
        }
        if (!anyStyled) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = floorH[lz][lx];
                if (y0 < 62) continue;

                double[] hw = nearestStyledHeadwater(heads, x, z);
                if (hw == null) continue;
                int kind = (int) hw[5];
                double poolR = hw[6];
                double rx = x - hw[0], rz = z - hw[1];
                double d = Math.hypot(rx, rz);
                double limitR = (kind == Drainage.HEAD_MARSH) ? poolR + 6.5 : poolR + 5.5;
                if (d > limitR) continue;

                double lv0 = hw[4];
                int yCeil = (int) Math.ceil(lv0);
                int maxApronY = (kind == Drainage.HEAD_KARST_CAVE) ? yCeil + 6
                    : (kind == Drainage.HEAD_MARSH) ? yCeil + 3 : yCeil + 5;
                if (y0 > maxApronY) continue;

                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (cur.isAir() || cur.is(Blocks.BEDROCK) || !cur.getFluidState().isEmpty()) continue;
                Block cb = cur.getBlock();

                boolean isWet = !lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE;
                double dx0 = hw[2], dz0 = hw[3];
                double uBack = -(rx * dx0 + rz * dz0);
                double p1 = Relief.fbmPublic(seed ^ 0x4EAD01L, x, z, 12.0, 2, 0.5);
                double p2 = Relief.fbmPublic(seed ^ 0x4EAD02L, x, z, 16.0, 2, 0.5);

                Block paint = null;
                if (kind == Drainage.HEAD_KARST_CAVE) {
                    if (isWet || d <= poolR + 1.0) {
                        paint = (p1 > 0.05) ? Blocks.CALCITE
                            : (p2 > 0.25 ? Blocks.MOSSY_COBBLESTONE : Blocks.STONE);
                        bp.set(x, y0 - 1, z);
                        Block sub = chunk.getBlockState(bp).getBlock();
                        if (sub == Blocks.DIRT || sub == Blocks.GRASS_BLOCK || sub == Blocks.SAND || sub == Blocks.GRAVEL) {
                            chunk.setBlockState(bp, Blocks.STONE.defaultBlockState(), false);
                        }
                        bp.set(x, y0, z);
                    } else if (d <= poolR + 2.4 && p1 > -0.25) {
                        paint = (p1 > -0.05) ? Blocks.CALCITE : Blocks.DRIPSTONE_BLOCK;
                    } else if (d <= poolR + 5.0 && p2 > 0.10
                            && (cb == Blocks.GRASS_BLOCK || cb == Blocks.DIRT || cb == Blocks.STONE || cb == Blocks.GRAVEL)) {
                        paint = (p1 > 0.20) ? Blocks.MOSSY_COBBLESTONE : Blocks.GRAVEL;
                    }
                } else if (kind == Drainage.HEAD_GLACIAL) {
                    if (isWet || d <= poolR + 0.8) {
                        paint = (p1 > 0.20) ? Blocks.STONE : Blocks.GRAVEL;
                    } else if (uBack >= 0.3 && d <= poolR + 3.2 && p1 > -0.22) {
                        paint = (p2 > 0.25 && uBack > 1.4) ? Blocks.BLUE_ICE : Blocks.PACKED_ICE;
                    } else if (d <= poolR + 5.0 && p2 > -0.08
                            && (cb == Blocks.GRASS_BLOCK || cb == Blocks.DIRT || cb == Blocks.SNOW_BLOCK || cb == Blocks.STONE || cb == Blocks.GRAVEL)) {
                        paint = (p1 > 0.22) ? Blocks.COBBLESTONE : Blocks.GRAVEL;
                    }
                } else if (kind == Drainage.HEAD_SPRING) {
                    boolean badlands = SurfaceBlockPredicates.isBadlandsBlock(cur) || Relief.badlands(x, z) > 0.35;
                    double pEnv = MacroClimate.precipitation(x, z);
                    double tEnv = MacroClimate.temperatureAtHeight(x, z, y0);
                    boolean aridSand = !badlands && (pEnv < 0.26 || cb == Blocks.SAND || cb == Blocks.SANDSTONE);
                    if (isWet || d <= poolR + 0.5) {
                        if (badlands) {
                            paint = (p1 > 0.20) ? Blocks.TERRACOTTA
                                : (p2 > 0.10 ? Blocks.GRAVEL : Blocks.RED_SAND);
                        } else if (aridSand) {
                            paint = (p1 > 0.22) ? Blocks.SANDSTONE
                                : (p2 > 0.05 ? Blocks.GRAVEL : Blocks.SAND);
                        } else if (tEnv < 0.0) {
                            paint = (p1 > 0.22) ? Blocks.GRAVEL : Blocks.COARSE_DIRT;
                        } else {
                            paint = (p1 > 0.15) ? Blocks.GRAVEL
                                : (p2 > 0.18 ? Blocks.MOSSY_COBBLESTONE : Blocks.SAND);
                        }
                    } else if (d <= poolR + 2.2 && (p1 + p2) > -0.05) {
                        if (badlands && SurfaceBlockPredicates.isNaturalSoilOrSand(cur)) {
                            if (p1 + p2 > 0.05) paint = p1 > 0.20 ? Blocks.COARSE_DIRT : Blocks.RED_SAND;
                        } else if (aridSand && (cb == Blocks.SAND || cb == Blocks.GRASS_BLOCK || cb == Blocks.DIRT || cb == Blocks.COARSE_DIRT)) {
                            if (p1 + p2 > 0.05) paint = p1 > 0.20 ? Blocks.COARSE_DIRT : Blocks.SAND;
                        } else if (tEnv < 0.0 && (cb == Blocks.GRASS_BLOCK || cb == Blocks.DIRT || cb == Blocks.COARSE_DIRT || cb == Blocks.PODZOL || cb == Blocks.GRAVEL)) {
                            paint = (p1 > 0.18) ? Blocks.GRAVEL
                                : (p2 > 0.15 ? Blocks.COARSE_DIRT : Blocks.PODZOL);
                        } else if (!badlands && !aridSand
                                && (cb == Blocks.GRASS_BLOCK || cb == Blocks.DIRT || cb == Blocks.STONE || cb == Blocks.GRAVEL || cb == Blocks.SAND)) {
                            paint = (p1 > 0.10) ? Blocks.MOSSY_COBBLESTONE
                                : (p2 > 0.18 ? Blocks.GRAVEL : Blocks.MOSS_BLOCK);
                        }
                    }
                } else if (kind == Drainage.HEAD_MARSH) {
                    if (isWet) {
                        paint = (p1 > 0.25) ? Blocks.CLAY
                            : (p2 > -0.22 ? Blocks.MUD : Blocks.SAND);
                    } else if (y0 <= yCeil + 2 && d <= poolR + 5.8
                            && (cb == Blocks.GRASS_BLOCK || cb == Blocks.DIRT || cb == Blocks.SAND || cb == Blocks.COARSE_DIRT)) {
                        if (p1 > 0.12 || d <= poolR + 1.2) {
                            paint = Blocks.MUD;
                        } else if (p2 > 0.12) {
                            paint = Blocks.MOSS_BLOCK;
                        } else if (p1 > -0.18) {
                            paint = Blocks.COARSE_DIRT;
                        }
                    }
                }

                if (paint != null && paint != cb) {
                    chunk.setBlockState(bp, paint.defaultBlockState(), false);
                    if ((paint == Blocks.PACKED_ICE || paint == Blocks.ICE)
                            && y0 + 1 < chunk.getMaxBuildHeight()
                            && chunk.getBlockState(bp.set(x, y0 + 1, z)).is(Blocks.SNOW)) {
                        chunk.setBlockState(bp, Blocks.AIR.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    /**
     * Phase 1.4：发源地微装饰（复用 {@link ChunkDecorationContext} 共享水顶、地高、甘蔗与倒木原语）。
     */
    private static void decorateHeadwaters(ChunkDecorationContext ctx) {
        int x0 = ctx.x0(), z0 = ctx.z0();
        var heads = Drainage.styledHeadwatersNear(x0, z0, x0 + 15.0, z0 + 15.0, 20.0);
        if (heads.isEmpty()) return;

        long seed = ctx.seed();
        ChunkAccess chunk = ctx.chunk();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int[][] floorY = ctx.oceanFloorGrid();
        double[] lc = new double[5];

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (ctx.waterTop(lx, lz) != WaterFill.NONE) continue;
                int x = x0 + lx;

                double[] hw = nearestStyledHeadwater(heads, x, z);
                if (hw == null) continue;
                int kind = (int) hw[5];
                double poolR = hw[6];
                double rx = x - hw[0], rz = z - hw[1];
                double d = Math.hypot(rx, rz);
                if (d > poolR + 5.8) continue;

                int y0 = floorY[lz][lx];
                int yCeil = (int) Math.ceil(hw[4]);
                if (y0 < 62 || y0 > yCeil + 5) continue;

                bp.set(x, y0 + 1, z);
                if (!chunk.getBlockState(bp).isAir()) continue;
                bp.set(x, y0, z);
                BlockState baseSt = chunk.getBlockState(bp);
                if (baseSt.isAir() || !baseSt.getFluidState().isEmpty() || baseSt.is(Blocks.BEDROCK)) continue;
                Block base = baseSt.getBlock();

                double dx0 = hw[2], dz0 = hw[3];
                double uBack = -(rx * dx0 + rz * dz0);
                double vSide = Math.abs(rx * (-dz0) + rz * dx0);
                if (kind == Drainage.HEAD_KARST_CAVE && uBack > -1.5 && vSide < Math.max(4.5, poolR + 1.0)) continue;

                double r1 = GeoMath.hash01(seed ^ 0x4EAD11L, x, z);
                double r2 = GeoMath.hash01(seed ^ 0x4EAD12L, x, z);
                boolean solidBoulderBase = !baseSt.is(Blocks.SNOW) && !baseSt.is(Blocks.POWDER_SNOW)
                    && !baseSt.is(BlockTags.LEAVES) && !baseSt.is(BlockTags.LOGS)
                    && baseSt.isFaceSturdy(chunk, bp, Direction.UP);

                if (kind == Drainage.HEAD_KARST_CAVE) {
                    if (solidBoulderBase && d >= poolR + 0.8 && d <= poolR + 5.2 && y0 <= yCeil + 4 && r1 < 0.048
                            && noAdjacentWater(ctx, x, z)) {
                        Block b = r2 < 0.45 ? Blocks.CALCITE : (r2 < 0.80 ? Blocks.MOSSY_COBBLESTONE : Blocks.DRIPSTONE_BLOCK);
                        chunk.setBlockState(bp.set(x, y0 + 1, z), b.defaultBlockState(), false);
                        if (r2 < 0.30 && chunk.getBlockState(bp.set(x, y0 + 2, z)).isAir()) {
                            chunk.setBlockState(bp, Blocks.MOSS_CARPET.defaultBlockState(), false);
                        }
                    } else if (r1 < 0.13 && isHeadSoilOrMoss(base)) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z),
                            r2 < 0.55 ? Blocks.FERN.defaultBlockState() : Blocks.MOSS_CARPET.defaultBlockState(), false);
                    }
                } else if (kind == Drainage.HEAD_GLACIAL) {
                    if (uBack >= 0.8 && d <= poolR + 4.4 && (base == Blocks.PACKED_ICE || base == Blocks.BLUE_ICE) && r1 < 0.055) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z),
                            (r2 < 0.35 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).defaultBlockState(), false);
                    } else if (solidBoulderBase && d >= poolR + 0.9 && !(uBack >= 0.8 && vSide < 1.5) && r1 < 0.042
                            && noAdjacentWater(ctx, x, z)) {
                        Block b = r2 < 0.5 ? Blocks.ANDESITE : Blocks.MOSSY_COBBLESTONE;
                        chunk.setBlockState(bp.set(x, y0 + 1, z), b.defaultBlockState(), false);
                    }
                } else if (kind == Drainage.HEAD_SPRING) {
                    MacroClimate.localClimateAt(x, z, y0, lc);
                    boolean dryOrBad = SurfaceBlockPredicates.isBadlandsBlock(baseSt) || base == Blocks.SAND || lc[1] < 0.26;
                    if (dryOrBad) {
                        if (d >= poolR + 0.6 && d <= poolR + 4.4 && y0 <= yCeil + 3 && r1 < 0.032
                                && (base == Blocks.SAND || base == Blocks.RED_SAND || base == Blocks.COARSE_DIRT)
                                && noAdjacentWater(ctx, x, z)) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.DEAD_BUSH.defaultBlockState(), false);
                        }
                    } else if (solidBoulderBase && d >= poolR + 0.6 && d <= poolR + 4.8 && y0 <= yCeil + 4 && r1 < 0.062
                            && noAdjacentWater(ctx, x, z)) {
                        Block b = lc[0] < 0.0
                            ? (r2 < 0.55 ? Blocks.ANDESITE : Blocks.GRAVEL)
                            : (r2 < 0.55 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE);
                        chunk.setBlockState(bp.set(x, y0 + 1, z), b.defaultBlockState(), false);
                        if (r2 < 0.45 && lc[0] >= 0.0 && chunk.getBlockState(bp.set(x, y0 + 2, z)).isAir()) {
                            chunk.setBlockState(bp, Blocks.MOSS_CARPET.defaultBlockState(), false);
                        }
                    } else if (r1 < 0.16 && isHeadSoilOrMoss(base)) {
                        if (r2 < 0.24 && chunk.getBlockState(bp.set(x, y0 + 2, z)).isAir()) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.LARGE_FERN.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF, DoubleBlockHalf.LOWER), false);
                            chunk.setBlockState(bp.set(x, y0 + 2, z), Blocks.LARGE_FERN.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), false);
                        } else {
                            chunk.setBlockState(bp.set(x, y0 + 1, z),
                                (r2 < 0.72 ? Blocks.FERN : Blocks.MOSS_CARPET).defaultBlockState(), false);
                        }
                    }
                } else if (kind == Drainage.HEAD_MARSH) {
                    if (y0 > yCeil + 2) continue;
                    if (isReedBase(base) && r1 < 0.24 && ctx.hasSameLevelWaterNeighbor(x, y0, z)) {
                        int ch = r2 < 0.45 ? 2 : 3;
                        if (ctx.tryPlaceSugarCane(x, y0, z, ch)) {
                            continue;
                        }
                    }
                    // 湿地倒木（委托 ChunkDecorationContext.tryPlaceFallenLog）
                    if (lx >= 2 && lx <= 13 && lz >= 2 && lz <= 13 && d >= poolR + 0.5 && d <= poolR + 4.5 && r1 < 0.014) {
                        boolean xAxis = r2 < 0.5;
                        Block logBlock = MacroClimate.temperatureAtHeight(x, z, y0) < 10.0 ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG;
                        if (ctx.tryPlaceFallenLog(lx - (xAxis ? 1 : 0), lz - (xAxis ? 0 : 1), xAxis, 3, y0,
                                logBlock, false, 0.65, 0x4EAD51L, false)) {
                            continue;
                        }
                    }
                    if (r1 < 0.15 && isHeadSoilOrMoss(base)) {
                        Block veg = r2 < 0.45 ? Blocks.FERN : (r2 < 0.75 ? Blocks.SHORT_GRASS : Blocks.MOSS_CARPET);
                        chunk.setBlockState(bp.set(x, y0 + 1, z), veg.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    /**
     * 0.10.0 现代冰川消融带冰舌拱门与冰洞河源（严格绑定 {@link MacroHydro#glacialPortalHeadwatersNear}）：
     * 在冰川融水穿出平衡线（ELA）的河源上方塑造渐变蓝冰/浮冰/雪顶冰舌、拱形冰下溶洞与门檐冰钟乳，
     * 并在两侧与出流口铺展砾石/安山岩冰碛堤；全部几何由连续世界坐标函数确定，零区块边界硬壁。
     */
    private static void glacialPortalSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                             int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 70) return;
        var portals = MacroHydro.glacialPortalHeadwatersNear(x0, z0, x0 + 15.0, z0 + 15.0, 42.0);
        if (portals.isEmpty()) return;

        long seed = MacroClimate.seed();
        int minY = chunk.getMinBuildHeight() + 2;
        int maxY = chunk.getMaxBuildHeight() - 3;
        BlockState blueIce = Blocks.BLUE_ICE.defaultBlockState();
        BlockState packedIce = Blocks.PACKED_ICE.defaultBlockState();
        BlockState iceSt = Blocks.ICE.defaultBlockState();
        BlockState snowBlock = Blocks.SNOW_BLOCK.defaultBlockState();
        BlockState waterSt = Blocks.WATER.defaultBlockState();
        BlockState airSt = Blocks.AIR.defaultBlockState();
        BlockState gravelSt = Blocks.GRAVEL.defaultBlockState();
        BlockState andesiteSt = Blocks.ANDESITE.defaultBlockState();
        BlockState cobbleSt = Blocks.COBBLESTONE.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (lava[lz][lx]) continue;
                int x = x0 + lx;
                int yFloor = floorH[lz][lx];
                if (yFloor < 70) continue;

                double[] best = null;
                double bestD2 = Double.MAX_VALUE;
                for (int i = 0; i < portals.size(); i++) {
                    double[] p = portals.get(i);
                    double dx = x - p[0], dz = z - p[1];
                    double d2 = dx * dx + dz * dz;
                    if (d2 < bestD2) {
                        bestD2 = d2;
                        best = p;
                    }
                }
                if (best == null || bestD2 > 42.0 * 42.0) continue;

                double hx = best[0], hz = best[1];
                double dnUx = best[2], dnUz = best[3];
                double lv = best[4];
                double pw = best[5];
                int yWaterCeil = (int) Math.ceil(lv);
                if (yWaterCeil < 72 || yWaterCeil > maxY - 12) continue;

                // 上游方向 (ux, uz) 深入冰川冰舌，横向 (sx, sz)
                double ux = -dnUx, uz = -dnUz;
                double sx = -dnUz, sz = dnUx;
                double rx = x - hx, rz = z - hz;
                double uBack = rx * ux + rz * uz;
                double vSide = Math.abs(rx * sx + rz * sz);

                double snoutLen = Math.min(34.0, 20.0 + pw * 2.0);
                if (uBack < -12.0 || uBack > snoutLen + 4.0) continue;

                double nEdge = Relief.fbmPublic(seed ^ 0x61AC01L, x, z, 14.0, 2, 0.5);
                double nDetail = Relief.fbmPublic(seed ^ 0x61AC02L, x, z, 6.0, 2, 0.5);
                double uEff = uBack + 1.8 * nEdge;
                double tongueW = pw * (1.45 + 0.55 * GeoMath.sstep01(Math.max(0.0, uBack) / snoutLen)) + 2.2 * nEdge;
                if (vSide > tongueW + 6.0) continue;

                boolean isWet = waterTop[lz][lx] != WaterFill.NONE;
                double archHalfW = pw * 0.92 + 0.45 * nDetail;
                double archLen = Math.min(11.0, 6.5 + pw * 0.7);

                if (uEff >= -0.5 && uEff <= snoutLen && vSide <= tongueW) {
                    double uFront = GeoMath.sstep01((uEff + 0.5) / 5.0);
                    double uBackFade = 1.0 - GeoMath.sstep01((uEff - snoutLen * 0.55) / (snoutLen * 0.45));
                    double vRatio = vSide / Math.max(2.5, tongueW);
                    double vFade = 1.0 - GeoMath.sstep01((vRatio - 0.55) / 0.45);
                    if (uFront * uBackFade * vFade <= 0.02) continue;

                    double crownH = 4.5 + Math.min(3.5, pw * 0.45);
                    double slopeRise = 0.28 * Math.max(0.0, uEff) * uBackFade;
                    double iceDatumTop = lv + (crownH + 3.2 + slopeRise + 1.1 * nEdge + 0.65 * nDetail) * uFront * uBackFade * vFade;
                    double mantleThick = (3.5 + 2.5 * GeoMath.sstep01(uEff / 10.0) + 0.8 * nDetail) * uFront * uBackFade * vFade;
                    double glacierTopF = Math.max(iceDatumTop, yFloor + mantleThick);

                    boolean inPortal = uEff >= -0.3 && uEff <= archLen && vSide < archHalfW;
                    int archCeilingY = yWaterCeil - 1;
                    if (inPortal) {
                        double vArch = vSide / Math.max(1.5, archHalfW);
                        double archProfile = Math.sqrt(Math.max(0.0, 1.0 - vArch * vArch));
                        double uInward = GeoMath.sstep01((uEff - 1.5) / Math.max(3.0, archLen - 1.5));
                        double archClearance = (2.8 + Math.min(2.6, pw * 0.38)) * archProfile * (1.0 - 0.58 * uInward);
                        archCeilingY = yWaterCeil + (int) Math.round(archClearance);
                    }

                    int snoutTopY = Math.min(maxY, (int) Math.round(glacierTopF));
                    if (inPortal && uFront >= 0.35 && archCeilingY >= yWaterCeil + 1) {
                        snoutTopY = Math.min(maxY, Math.max(snoutTopY, archCeilingY + 2 + (int) Math.round(Math.max(0.0, nDetail))));
                    }

                    // 若柱内已有表层河水，严禁冰块堵截水体：强制抬起冰底至水面以上留空拱
                    int safeAirTop = isWet ? Math.max(archCeilingY, waterTop[lz][lx] + 1) : archCeilingY;
                    boolean carveSubglacialCave = inPortal && archCeilingY >= yWaterCeil + 1 && uEff <= archLen;

                    // 1) 冰下拱洞腔体与洞口浅水潭
                    if (carveSubglacialCave) {
                        if (uEff >= 0.0 && uEff <= archLen * 0.68 && vSide <= archHalfW * 0.78
                                && archCeilingY >= yWaterCeil + 2 && yFloor <= yWaterCeil + 4 && yFloor >= minY + 3) {
                            int poolBedY = Math.min(yFloor, yWaterCeil - 2);
                            for (int y = yFloor; y > poolBedY; y--) {
                                bp.set(x, y, z);
                                chunk.setBlockState(bp, airSt, false);
                            }
                            bp.set(x, poolBedY, z);
                            chunk.setBlockState(bp, (nDetail > 0.15 ? andesiteSt : gravelSt), false);
                            for (int y = poolBedY + 1; y <= yWaterCeil - 1; y++) {
                                bp.set(x, y, z);
                                chunk.setBlockState(bp, waterSt, false);
                            }
                            for (int y = yWaterCeil; y <= safeAirTop; y++) {
                                bp.set(x, y, z);
                                if (!chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                                    chunk.setBlockState(bp, airSt, false);
                                }
                            }
                        } else if (yFloor > yWaterCeil - 1 && yFloor <= safeAirTop + 2) {
                            for (int y = Math.max(yWaterCeil, yFloor); y <= safeAirTop; y++) {
                                bp.set(x, y, z);
                                if (!chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                                    chunk.setBlockState(bp, airSt, false);
                                }
                            }
                        }
                    }

                    // 2) 实体冰舌穹顶（拱洞上覆蓝冰/浮冰顶板，两侧及上游实心蓝冰舌向上融入雪坡）
                    int iceBotY = (carveSubglacialCave || isWet)
                        ? Math.max(yWaterCeil + 1, safeAirTop + 1)
                        : Math.max(minY, Math.min(yFloor, yWaterCeil - 1));
                    if (snoutTopY >= iceBotY && snoutTopY > yFloor - 1) {
                        for (int y = iceBotY; y <= snoutTopY; y++) {
                            bp.set(x, y, z);
                            BlockState cur = chunk.getBlockState(bp);
                            if (cur.is(Blocks.BEDROCK)) continue;
                            BlockState st;
                            if (y == snoutTopY) {
                                boolean bareIceTop = uEff < 4.2 || nDetail > 0.22 || (vRatio > 0.82 && nEdge > 0.0);
                                st = bareIceTop ? (nDetail > 0.26 || uEff < 2.2 ? blueIce : packedIce) : snowBlock;
                            } else if ((carveSubglacialCave && y <= iceBotY + 1) || (uEff < 3.5 && y <= yWaterCeil + 3)) {
                                st = blueIce;
                            } else {
                                st = (nDetail > 0.28 || (y == iceBotY && uEff < 8.0)) ? blueIce : packedIce;
                            }
                            chunk.setBlockState(bp, st, false);
                        }
                        if (snoutTopY + 1 <= maxY) {
                            bp.set(x, snoutTopY + 1, z);
                            BlockState above = chunk.getBlockState(bp);
                            if (uEff >= 5.5 && above.isAir() && !above.is(Blocks.SNOW)) {
                                int layers = 1 + (int) Math.floor(2.4 * GeoMath.sstep01((uEff - 5.5) / 14.0) * (0.5 + 0.5 * nDetail));
                                chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, GeoMath.clamp(layers, 1, 3)), false);
                            } else if (uEff < 4.5 && above.is(Blocks.SNOW)) {
                                chunk.setBlockState(bp, airSt, false);
                            }
                        }
                        if (snoutTopY > yFloor) {
                            floorH[lz][lx] = snoutTopY;
                        }
                    }

                    // 3) 洞口外缘稀疏冰钟乳（悬垂 1–2 格且严格高于水面，不挡水）
                    if (carveSubglacialCave && uEff >= 0.2 && uEff <= 2.8 && vSide < archHalfW * 0.82
                            && iceBotY >= yWaterCeil + 3) {
                        double hIc = GeoMath.hash01(seed ^ 0x61AC1CL, x, z);
                        if (hIc < 0.24) {
                            int len = (hIc < 0.08 && iceBotY >= yWaterCeil + 4) ? 2 : 1;
                            for (int k = 1; k <= len; k++) {
                                int iy = iceBotY - k;
                                if (iy <= yWaterCeil) break;
                                bp.set(x, iy, z);
                                if (chunk.getBlockState(bp).isAir()) {
                                    chunk.setBlockState(bp, k == 1 ? packedIce : iceSt, false);
                                }
                            }
                        }
                    }
                    continue;
                }

                // 4) 侧碛/终碛砾石带与冰川出流砂砾河床
                if (uBack >= -11.0 && uBack <= snoutLen * 0.88 && vSide <= tongueW + 5.5 && yFloor <= yWaterCeil + 12) {
                    bp.set(x, yFloor, z);
                    BlockState cur = chunk.getBlockState(bp);
                    if (cur.isAir() || cur.is(Blocks.BEDROCK) || !cur.getFluidState().isEmpty()) continue;
                    Block cb = cur.getBlock();
                    if (isWet && uBack <= 2.5 && vSide <= pw * 1.4) {
                        BlockState bed = nDetail > 0.22 ? cobbleSt : (nEdge > 0.20 ? andesiteSt : gravelSt);
                        chunk.setBlockState(bp, bed, false);
                    } else if (!isWet && (cb == Blocks.GRASS_BLOCK || cb == Blocks.DIRT || cb == Blocks.COARSE_DIRT
                            || cb == Blocks.PODZOL || cb == Blocks.SNOW_BLOCK || cb == Blocks.STONE || cb == Blocks.GRAVEL)) {
                        double morW = 1.0 - GeoMath.sstep01((vSide - tongueW) / 5.5);
                        if (0.5 + 0.5 * nDetail < 0.35 + 0.55 * morW) {
                            BlockState mor = nEdge > 0.26 ? andesiteSt : (nDetail > 0.12 ? cobbleSt : gravelSt);
                            chunk.setBlockState(bp, mor, false);
                        }
                    }
                }
            }
        }
    }

    /** 0.10.0 冰川冰舌拱门终碛漂砾与冰屑微装饰。 */
    private static void decorateGlacialPortals(ChunkDecorationContext ctx) {
        int x0 = ctx.x0(), z0 = ctx.z0();
        var portals = MacroHydro.glacialPortalHeadwatersNear(x0, z0, x0 + 15.0, z0 + 15.0, 42.0);
        if (portals.isEmpty()) return;

        long seed = ctx.seed();
        ChunkAccess chunk = ctx.chunk();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int[][] floorY = ctx.oceanFloorGrid();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (ctx.waterTop(lx, lz) != WaterFill.NONE) continue;
                int x = x0 + lx;
                int y0 = floorY[lz][lx];
                if (y0 < 70 || y0 + 1 >= chunk.getMaxBuildHeight()) continue;

                double[] best = null;
                double bestD2 = Double.MAX_VALUE;
                for (int i = 0; i < portals.size(); i++) {
                    double[] p = portals.get(i);
                    double dx = x - p[0], dz = z - p[1];
                    double d2 = dx * dx + dz * dz;
                    if (d2 < bestD2) {
                        bestD2 = d2;
                        best = p;
                    }
                }
                if (best == null || bestD2 > 42.0 * 42.0) continue;

                double ux = -best[2], uz = -best[3];
                double sx = -best[3], sz = best[2];
                double rx = x - best[0], rz = z - best[1];
                double uBack = rx * ux + rz * uz;
                double vSide = Math.abs(rx * sx + rz * sz);
                double pw = best[5];
                double snoutLen = Math.min(34.0, 20.0 + pw * 2.0);
                if (uBack < -11.0 || uBack > snoutLen * 0.85) continue;

                double tongueW = pw * (1.45 + 0.55 * GeoMath.sstep01(Math.max(0.0, uBack) / snoutLen));
                if (vSide < tongueW - 0.5 && uBack > 0.5) continue;
                if (vSide > tongueW + 5.5) continue;
                if (y0 > (int) Math.ceil(best[4]) + 11) continue;

                bp.set(x, y0 + 1, z);
                if (!chunk.getBlockState(bp).isAir()) continue;
                bp.set(x, y0, z);
                BlockState baseSt = chunk.getBlockState(bp);
                if (baseSt.isAir() || !baseSt.getFluidState().isEmpty() || baseSt.is(Blocks.BEDROCK)) continue;
                if (baseSt.is(Blocks.BLUE_ICE) || baseSt.is(Blocks.PACKED_ICE) || baseSt.is(Blocks.SNOW)) continue;
                if (!baseSt.isFaceSturdy(chunk, bp, Direction.UP)) continue;

                double r1 = GeoMath.hash01(seed ^ 0x61AC31L, x, z);
                double r2 = GeoMath.hash01(seed ^ 0x61AC32L, x, z);
                if (r1 < 0.055 && noAdjacentWater(ctx, x, z)) {
                    Block b = r2 < 0.45 ? Blocks.ANDESITE : (r2 < 0.80 ? Blocks.COBBLESTONE : Blocks.GRAVEL);
                    chunk.setBlockState(bp.set(x, y0 + 1, z), b.defaultBlockState(), false);
                }
            }
        }
    }

    /** 0.5.0 山前泉眼绿洲水边芦苇/草本/棕榈与岩溶接触泉苔藓蕨类微装饰（256m 单元级精确包络早退）。 */
    private static void decoratePiedmontSprings(ChunkDecorationContext ctx) {
        int x0 = ctx.x0(), z0 = ctx.z0();
        if (!chunkMayHavePiedmontSpring(x0, z0)) return;
        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int[][] floorY = ctx.oceanFloorGrid();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] si = MacroErosion.piedmontSpringInfo(x, z);
                if (si == null) continue;
                int y0 = floorY[lz][lx];
                if (y0 < 58 || y0 > 182) continue;

                boolean fanToe = (int) si[0] == PiedmontSprings.KIND_FAN_TOE;
                double r1 = GeoMath.hash01(seed ^ 0x594D1L, x, z);
                double r2 = GeoMath.hash01(seed ^ 0x594D2L, x, z);

                if (chunk.getBlockState(bp.set(x, y0 + 1, z)).is(Blocks.WATER)) {
                    continue;
                }

                if (ctx.waterTop(lx, lz) != WaterFill.NONE || si[3] <= 0.15) continue;
                if (!chunk.getBlockState(bp.set(x, y0 + 1, z)).isAir()) continue;
                Block base = chunk.getBlockState(bp.set(x, y0, z)).getBlock();

                if (fanToe) {
                    if (isReedBase(base) && r1 < 0.20 && ctx.hasSameLevelWaterNeighbor(x, y0, z)) {
                        int ch = r2 < 0.45 ? 2 : 3;
                        if (ctx.tryPlaceSugarCane(x, y0, z, ch)) {
                            continue;
                        }
                    }
                    if (isHeadSoilOrMoss(base) && r1 < 0.28) {
                        if (r2 < 0.34 && chunk.getBlockState(bp.set(x, y0 + 2, z)).isAir()) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.TALL_GRASS.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF, DoubleBlockHalf.LOWER), false);
                            chunk.setBlockState(bp.set(x, y0 + 2, z), Blocks.TALL_GRASS.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), false);
                        } else {
                            chunk.setBlockState(bp.set(x, y0 + 1, z),
                                (r2 < 0.78 ? Blocks.SHORT_GRASS : Blocks.FERN).defaultBlockState(), false);
                        }
                    }
                } else if (isHeadSoilOrMoss(base) && r1 < 0.22) {
                    if (r2 < 0.26 && chunk.getBlockState(bp.set(x, y0 + 2, z)).isAir()) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.LARGE_FERN.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF, DoubleBlockHalf.LOWER), false);
                        chunk.setBlockState(bp.set(x, y0 + 2, z), Blocks.LARGE_FERN.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), false);
                    } else {
                        chunk.setBlockState(bp.set(x, y0 + 1, z),
                            (r2 < 0.62 ? Blocks.MOSS_CARPET : Blocks.FERN).defaultBlockState(), false);
                    }
                }
            }
        }

        int cx = ctx.cx(), cz = ctx.cz();
        for (int p = 0; p < 2; p++) {
            if (GeoMath.hash01(seed ^ (0x5947E1L + p), cx, cz) >= 0.55) continue;
            int lx = 4 + (p * 4) + (int) (4 * GeoMath.hash01(seed ^ (0x5947E3L + p), cx, cz));
            int lz = 4 + (int) (8 * GeoMath.hash01(seed ^ (0x5947E5L + p), cx, cz));
            lx = GeoMath.clamp(lx, 4, 11);
            lz = GeoMath.clamp(lz, 4, 11);
            int px = x0 + lx, pz = z0 + lz;
            double[] si = MacroErosion.piedmontSpringInfo(px, pz);
            if (si == null || (int) si[0] != PiedmontSprings.KIND_FAN_TOE || si[3] <= 0.25) continue;
            if (ctx.waterTop(lx, lz) != WaterFill.NONE) continue;
            int py = floorY[lz][lx];
            if (py < 64 || py > 160) continue;
            BlockState base = chunk.getBlockState(bp.set(px, py, pz));
            if (base.is(Blocks.GRASS_BLOCK) || base.is(Blocks.MOSS_BLOCK) || base.is(Blocks.DIRT)) {
                WegenerTreeFeatures.placeAtollPalmTree(level, chunk, x0, z0, px, py, pz, seed ^ (p * 59L + 0x594L), bp);
            }
        }
    }

    /**
     * Shields 切应力门槛河缘岩砾簇：沿较陡河段或硬岩河谷，按局地岩性仅在浅滩岸缘成小簇散置 1–2 格圆润河砾，严禁阻塞行船通道。
     */
    private static void decorateRiverMarginBoulders(ChunkDecorationContext ctx) {
        int x0 = ctx.x0(), z0 = ctx.z0();
        if (MacroHydro.valleyNorm(x0 + 8.0, z0 + 8.0) >= 1.65
                && MacroHydro.valleyNorm(x0, z0) >= 1.65
                && MacroHydro.valleyNorm(x0 + 15.0, z0) >= 1.65
                && MacroHydro.valleyNorm(x0, z0 + 15.0) >= 1.65
                && MacroHydro.valleyNorm(x0 + 15.0, z0 + 15.0) >= 1.65) {
            return;
        }
        boolean hasSteepOrHardReach = false;
        final int[][] probes = {{8, 8}, {0, 0}, {15, 0}, {0, 15}, {15, 15}};
        for (int[] p : probes) {
            double[] rctx = MacroHydro.riverMicroContext(x0 + p[0], z0 + p[1]);
            if (rctx != null && rctx.length >= 7 && rctx[1] >= 4.0 && (rctx[4] >= 0.012 || rctx[5] >= 0.45)) {
                hasSteepOrHardReach = true;
                break;
            }
        }
        if (!hasSteepOrHardReach) return;

        long seed = ctx.seed();
        ChunkAccess chunk = ctx.chunk();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int maxBuildY = ctx.maxBuildY();
        int[][] floorY = ctx.oceanFloorGrid();
        double[] gTmp = new double[12];
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int lz = 1; lz <= 14; lz++) {
            int z = z0 + lz;
            for (int lx = 1; lx <= 14; lx++) {
                int x = x0 + lx;
                double[] rmc = MacroHydro.riverMicroContext(x, z);
                if (rmc == null || rmc.length < 7) continue;
                double dist = rmc[0];
                double ww = rmc[1];
                double lv = rmc[2];
                double segSlope = rmc[4];
                double rockHard = rmc[5];
                double islandCore = rmc[6];
                if (ww < 4.0 || (segSlope < 0.012 && rockHard < 0.45)) continue;
                if (dist < 0.72 * ww || dist > ww + 3.5) continue;
                if (islandCore > 0.25) continue;

                double slopeW = GeoMath.sstep01((segSlope - 0.010) / 0.025);
                double hardW = GeoMath.sstep01((rockHard - 0.42) / 0.35);
                double w = Math.max(slopeW, 0.80 * hardW);
                if (w <= 0.05) continue;

                double clump = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB01D01L, x, z, 14.0, 2, 0.5);
                if (clump <= 0.52) continue;
                if (GeoMath.hash01(seed ^ 0xB01D02L, x, z) >= 0.036 * w * ((clump - 0.50) / 0.50)) continue;

                int y0 = floorY[lz][lx];
                int lvI = (int) Math.floor(lv);
                if (y0 < lvI - 2 || y0 > lvI + 3 || y0 + 2 >= maxBuildY) continue;
                if (WegenerChunkGenerator.isFallLip(x, z)) continue;

                bp.set(x, y0, z);
                BlockState baseSt = chunk.getBlockState(bp);
                if (!isValidRiverBoulderBase(chunk, bp, baseSt)) continue;

                BlockState up1 = chunk.getBlockState(bp.set(x, y0 + 1, z));
                boolean isWet = up1.is(Blocks.WATER);
                if (!up1.isAir() && !isWet) continue;
                if (isWet) {
                    if (dist < 0.78 * ww) continue;
                    BlockState up2 = chunk.getBlockState(bp.set(x, y0 + 2, z));
                    if (!up2.isAir() && !(up2.is(Blocks.WATER) && y0 + 3 < maxBuildY
                            && chunk.getBlockState(bp.set(x, y0 + 3, z)).isAir())) {
                        continue;
                    }
                }

                ctx.copyGeology(lx, lz, gTmp);
                double tLoc = MacroClimate.temperatureAtHeight(x, z, y0);
                double pLoc = MacroClimate.precipitation(x, z);
                Block boulder = riverBoulderBlock(seed, x, z, gTmp, tLoc, pLoc, y0 <= lvI + 1);
                chunk.setBlockState(bp.set(x, y0 + 1, z), boulder.defaultBlockState(), false);

                if (!isWet && dist >= ww + 0.5 && GeoMath.hash01(seed ^ 0xB01D04L, x, z) < 0.28) {
                    bp.set(x, y0 + 2, z);
                    if (chunk.getBlockState(bp).isAir()) {
                        Block cap = riverBoulderBlock(seed ^ 0x17L, x, z, gTmp, tLoc, pLoc, false);
                        chunk.setBlockState(bp, cap.defaultBlockState(), false);
                    }
                }

                if (GeoMath.hash01(seed ^ 0xB01D05L, x, z) < 0.55) {
                    int di = (int) (4 * GeoMath.hash01(seed ^ 0xB01D06L, x, z)) & 3;
                    int nx = x + dirs4[di][0], nz = z + dirs4[di][1];
                    int nlx = nx - x0, nlz = nz - z0;
                    if (nlx >= 1 && nlx <= 14 && nlz >= 1 && nlz <= 14) {
                        double[] nRmc = MacroHydro.riverMicroContext(nx, nz);
                        if (nRmc != null && nRmc.length >= 7 && nRmc[1] >= 4.0
                                && nRmc[0] >= 0.72 * nRmc[1] && nRmc[0] <= nRmc[1] + 3.5
                                && nRmc[6] <= 0.25 && !WegenerChunkGenerator.isFallLip(nx, nz)) {
                            int ny0 = floorY[nlz][nlx];
                            if (Math.abs(ny0 - y0) <= 1 && ny0 + 2 < maxBuildY) {
                                bp.set(nx, ny0, nz);
                                BlockState nBase = chunk.getBlockState(bp);
                                if (isValidRiverBoulderBase(chunk, bp, nBase)) {
                                    BlockState nUp1 = chunk.getBlockState(bp.set(nx, ny0 + 1, nz));
                                    boolean nWet = nUp1.is(Blocks.WATER);
                                    boolean nOk = nUp1.isAir()
                                        || (nWet && nRmc[0] >= 0.78 * nRmc[1]
                                            && (chunk.getBlockState(bp.set(nx, ny0 + 2, nz)).isAir()
                                                || (chunk.getBlockState(bp).is(Blocks.WATER) && ny0 + 3 < maxBuildY
                                                    && chunk.getBlockState(bp.set(nx, ny0 + 3, nz)).isAir())));
                                    if (nOk) {
                                        Block sat = riverBoulderBlock(seed ^ 0x31L, nx, nz, gTmp, tLoc, pLoc, ny0 <= lvI + 1);
                                        chunk.setBlockState(bp.set(nx, ny0 + 1, nz), sat.defaultBlockState(), false);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean isValidRiverBoulderBase(ChunkAccess chunk, BlockPos bp, BlockState st) {
        if (st.isAir() || !st.getFluidState().isEmpty() || st.is(Blocks.BEDROCK)) return false;
        if (st.is(Blocks.SNOW) || st.is(Blocks.POWDER_SNOW) || st.is(Blocks.ICE)
                || st.is(Blocks.PACKED_ICE) || st.is(Blocks.BLUE_ICE)
                || st.is(BlockTags.LEAVES) || st.is(BlockTags.LOGS)) {
            return false;
        }
        return st.isFaceSturdy(chunk, bp, Direction.UP);
    }

    private static Block riverBoulderBlock(long seed, int x, int z, double[] g, double tLoc, double pLoc, boolean nearWaterLine) {
        boolean mossy = nearWaterLine && tLoc >= 2.0 && pLoc >= 0.35;
        double r = GeoMath.hash01(seed ^ 0xB01D03L, x, z);
        if (g[Geology.VOLC] >= 0.35) {
            return r < 0.56 ? Blocks.BASALT
                : r < 0.82 ? Blocks.ANDESITE
                : (mossy ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE);
        }
        if (g[Geology.CARBONATE] >= 0.35) {
            return r < 0.52 ? Blocks.CALCITE
                : r < 0.80 ? Blocks.ANDESITE
                : (mossy ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE);
        }
        if (g[Geology.BASEMENT] >= 0.35 && g[Geology.SED] < 0.35) {
            return r < 0.52 ? Blocks.GRANITE
                : r < 0.80 ? Blocks.ANDESITE
                : (mossy ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE);
        }
        if (mossy) {
            return r < 0.42 ? Blocks.ANDESITE : (r < 0.78 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE);
        }
        return r < 0.52 ? Blocks.ANDESITE : Blocks.COBBLESTONE;
    }

    private static boolean noAdjacentWater(ChunkDecorationContext ctx, int x, int z) {
        return ctx.waterTopWorld(x + 1, z) == WaterFill.NONE
            && ctx.waterTopWorld(x - 1, z) == WaterFill.NONE
            && ctx.waterTopWorld(x, z + 1) == WaterFill.NONE
            && ctx.waterTopWorld(x, z - 1) == WaterFill.NONE;
    }

    private static boolean isHeadSoilOrMoss(Block b) {
        return b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.COARSE_DIRT
            || b == Blocks.MUD || b == Blocks.MOSS_BLOCK || b == Blocks.PODZOL;
    }

    private static boolean isReedBase(Block b) {
        return b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.COARSE_DIRT
            || b == Blocks.MUD || b == Blocks.MOSS_BLOCK || b == Blocks.SAND || b == Blocks.RED_SAND;
    }

    static boolean hasNearActiveVolcano(int x0, int z0) {
        double mx = x0 + 8.0, mz = z0 + 8.0;
        for (double[] vo : MacroTerrain.volcanoCandidates(mx, mz)) {
            if (vo[4] <= 0.5 && vo[7] != 2 && Math.hypot(mx - vo[0], mz - vo[1]) <= 0.85 * vo[2] + 16.0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLavaOverhangRemovable(BlockState st) {
        return st.is(Blocks.SNOW) || st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.POWDER_SNOW)
            || st.is(Blocks.ICE) || st.is(Blocks.PACKED_ICE) || st.is(Blocks.BLUE_ICE)
            || st.is(WegenerBlocks.ARCTIC_LICHEN.get()) || st.is(WegenerBlocks.REINDEER_LICHEN.get())
            || st.is(WegenerBlocks.FEATHER_GRASS.get()) || st.is(WegenerBlocks.COTTONGRASS.get())
            || st.is(WegenerBlocks.CATTAIL.get()) || st.is(WegenerBlocks.MARSH_REED.get())
            || st.is(Blocks.MOSS_CARPET) || st.is(BlockTags.LEAVES) || st.is(BlockTags.LOGS)
            || (st.canBeReplaced() && st.getFluidState().isEmpty());
    }

    private static void clearColumnOverhang(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                            int x, int yBase, int z, int maxBuildY) {
        BlockState air = Blocks.AIR.defaultBlockState();
        int topY = Math.min(maxBuildY - 1, yBase + 8);
        for (int y = yBase + 1; y <= topY; y++) {
            bp.set(x, y, z);
            BlockState st = chunk.getBlockState(bp);
            if (!st.isAir() && isLavaOverhangRemovable(st)) {
                chunk.setBlockState(bp, air, false);
            }
        }
    }

    private static void activeVolcanoLavaFlows(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                               int[][] floorH, int[][] waterTop, boolean[][] lava,
                                               ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (analytics != null ? !analytics.hasActiveVolcano : !hasNearActiveVolcano(x0, z0)) return;

        long seed = MacroClimate.seed();
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight();
        int[][] origH = new int[16][16];
        for (int lz = 0; lz < 16; lz++) {
            System.arraycopy(floorH[lz], 0, origH[lz], 0, 16);
        }

        int[][] gridY = new int[22][22];
        boolean[][] gridWater = new boolean[22][22];
        int[][] gridKind = new int[22][22];
        double[][] gridDistNorm = new double[22][22];
        int[][] moltenY = new int[22][22];

        for (int gz = 0; gz < 22; gz++) {
            int lz = gz - 3;
            int z = z0 + lz;
            for (int gx = 0; gx < 22; gx++) {
                int lx = gx - 3;
                int x = x0 + lx;
                boolean inChunk = lx >= 0 && lx < 16 && lz >= 0 && lz < 16;
                int y0 = inChunk ? origH[lz][lx]
                    : (analytics != null ? analytics.solidTopWithHalo(lx, lz) : (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1);
                gridY[gz][gx] = y0;
                boolean wet = inChunk
                    ? (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]
                        || !chunk.getBlockState(bp.set(x, Math.min(maxBuildY - 1, y0 + 1), z)).getFluidState().isEmpty())
                    : (ChunkAnalyticsCache.waterTopAt(x, z) != WaterFill.NONE || ChunkAnalyticsCache.isLavaAt(x, z));
                gridWater[gz][gx] = wet;
                moltenY[gz][gx] = Integer.MIN_VALUE;
                if (y0 >= 65 && !wet) {
                    double[] lf = VolcanicLavaFlows.sample(seed, x, z);
                    if (lf != null) {
                        gridKind[gz][gx] = (int) lf[0];
                        gridDistNorm[gz][gx] = lf[1];
                    }
                }
            }
        }

        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int gz = 1; gz <= 20; gz++) {
            for (int gx = 1; gx <= 20; gx++) {
                if (gridKind[gz][gx] != VolcanicLavaFlows.KIND_LAVA || gridWater[gz][gx]) continue;
                int y0 = gridY[gz][gx];
                if (y0 < 65 || y0 + 1 >= maxBuildY || y0 - 2 <= minBuildY) continue;
                boolean canMolten = true;
                for (int[] d : dirs4) {
                    int nx = gx + d[0], nz = gz + d[1];
                    if (gridWater[nz][nx] || y0 - gridY[nz][nx] >= 2) {
                        canMolten = false;
                        break;
                    }
                }
                if (canMolten) {
                    moltenY[gz][gx] = y0 - 1;
                }
            }
        }

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int gz = lz + 3;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int gx = lx + 3;
                int y0 = origH[lz][lx];
                if (y0 + 1 >= maxBuildY || waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]
                        || !chunk.getBlockState(bp.set(x, Math.min(maxBuildY - 1, y0 + 1), z)).getFluidState().isEmpty()) {
                    continue;
                }

                int kind = gridKind[gz][gx];
                if (kind == VolcanicLavaFlows.KIND_LAVA) {
                    clearColumnOverhang(chunk, bp, x, y0, z, maxBuildY);
                    bp.set(x, y0, z);
                    BlockState cur = chunk.getBlockState(bp);
                    if (cur.isAir() || !cur.getFluidState().isEmpty() || cur.is(Blocks.BEDROCK)) continue;

                    int mY = moltenY[gz][gx];
                    if (mY != Integer.MIN_VALUE) {
                        if (mY - 1 > minBuildY) {
                            double r = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A7AF2L, x, z, 9.0, 2, 0.5);
                            chunk.setBlockState(bp.set(x, mY - 1, z),
                                (r < 0.42 ? Blocks.MAGMA_BLOCK : Blocks.BASALT).defaultBlockState(), false);
                        }
                        chunk.setBlockState(bp.set(x, mY, z), Blocks.LAVA.defaultBlockState(), false);
                        chunk.setBlockState(bp.set(x, y0, z), Blocks.AIR.defaultBlockState(), false);
                        floorH[lz][lx] = mY - 1;
                        lava[lz][lx] = true;
                    } else {
                        double r = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A7AF1L, x, z, 9.0, 2, 0.5);
                        if (y0 - 1 > minBuildY) {
                            chunk.setBlockState(bp.set(x, y0 - 1, z), Blocks.BASALT.defaultBlockState(), false);
                        }
                        chunk.setBlockState(bp.set(x, y0, z),
                            (r < 0.56 ? Blocks.MAGMA_BLOCK : Blocks.OBSIDIAN).defaultBlockState(), false);
                        floorH[lz][lx] = y0;
                        lava[lz][lx] = true;
                    }
                    continue;
                }

                int reqLeveeY = Integer.MIN_VALUE;
                for (int[] d : dirs4) {
                    int nbx = gx + d[0], nbz = gz + d[1];
                    int nbM = moltenY[nbz][nbx];
                    if (nbM == Integer.MIN_VALUE) continue;
                    if (nbM > reqLeveeY) reqLeveeY = nbM;
                    for (int[] d2 : dirs4) {
                        int ux = nbx + d2[0], uz = nbz + d2[1];
                        if (ux >= 0 && ux < 22 && uz >= 0 && uz < 22) {
                            int upM = moltenY[uz][ux];
                            if (upM == nbM + 1 && upM > reqLeveeY) {
                                reqLeveeY = upM;
                            }
                        }
                    }
                }

                if (kind == VolcanicLavaFlows.KIND_NONE && reqLeveeY == Integer.MIN_VALUE) continue;
                if (y0 < 64) continue;

                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (cur.isAir() || !cur.getFluidState().isEmpty() || cur.is(Blocks.BEDROCK)) continue;

                if (kind == VolcanicLavaFlows.KIND_GLOW_CRUST && gridDistNorm[gz][gx] <= 1.0) {
                    int minNb = Integer.MAX_VALUE;
                    boolean waterNb = false;
                    for (int[] d : dirs4) {
                        int nbx = gx + d[0], nbz = gz + d[1];
                        if (gridY[nbz][nbx] < minNb) minNb = gridY[nbz][nbx];
                        if (gridWater[nbz][nbx]) waterNb = true;
                    }
                    double r = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A7AF3L, x, z, 10.0, 2, 0.5);
                    Block b = r < 0.48 ? Blocks.MAGMA_BLOCK : (r < 0.68 ? Blocks.OBSIDIAN : Blocks.BLACKSTONE);
                    if (!waterNb && y0 - minNb <= 1 && (reqLeveeY == Integer.MIN_VALUE || y0 - 1 >= reqLeveeY)) {
                        int crustY = y0 - 1;
                        clearColumnOverhang(chunk, bp, x, crustY, z, maxBuildY);
                        if (crustY - 1 > minBuildY) {
                            chunk.setBlockState(bp.set(x, crustY - 1, z), Blocks.BASALT.defaultBlockState(), false);
                        }
                        chunk.setBlockState(bp.set(x, crustY, z), b.defaultBlockState(), false);
                        chunk.setBlockState(bp.set(x, y0, z), Blocks.AIR.defaultBlockState(), false);
                        floorH[lz][lx] = crustY;
                        lava[lz][lx] = true;
                    } else {
                        int targetTop = reqLeveeY != Integer.MIN_VALUE
                            ? Math.max(y0, Math.min(maxBuildY - 2, reqLeveeY)) : y0;
                        clearColumnOverhang(chunk, bp, x, targetTop, z, maxBuildY);
                        for (int y = y0; y < targetTop; y++) {
                            chunk.setBlockState(bp.set(x, y, z), Blocks.BASALT.defaultBlockState(), false);
                        }
                        chunk.setBlockState(bp.set(x, targetTop, z),
                            (reqLeveeY != Integer.MIN_VALUE && targetTop > y0 ? Blocks.BASALT : b).defaultBlockState(), false);
                        if (y0 - 1 > minBuildY) {
                            chunk.setBlockState(bp.set(x, y0 - 1, z), Blocks.BASALT.defaultBlockState(), false);
                        }
                        floorH[lz][lx] = targetTop;
                    }
                } else {
                    int targetTop = reqLeveeY != Integer.MIN_VALUE
                        ? Math.max(y0, Math.min(maxBuildY - 2, reqLeveeY)) : y0;
                    clearColumnOverhang(chunk, bp, x, targetTop, z, maxBuildY);
                    for (int y = y0; y <= targetTop; y++) {
                        double r = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A7AF4L, x + y * 0.45, z - y * 0.45, 9.0, 2, 0.5);
                        Block b = (kind == VolcanicLavaFlows.KIND_GLOW_CRUST && y == targetTop && reqLeveeY == Integer.MIN_VALUE)
                            ? (r < 0.45 ? Blocks.MAGMA_BLOCK : (r < 0.70 ? Blocks.OBSIDIAN : Blocks.BLACKSTONE))
                            : (r < 0.48 ? Blocks.BASALT
                                : (r < 0.72 ? Blocks.SMOOTH_BASALT : (r < 0.90 ? Blocks.BLACKSTONE : Blocks.OBSIDIAN)));
                        chunk.setBlockState(bp.set(x, y, z), b.defaultBlockState(), false);
                    }
                    if (kind == VolcanicLavaFlows.KIND_GLOW_CRUST && y0 - 1 > minBuildY) {
                        chunk.setBlockState(bp.set(x, y0 - 1, z), Blocks.BASALT.defaultBlockState(), false);
                    }
                    floorH[lz][lx] = targetTop;
                }
            }
        }
    }

    private static void clearLavaFlowOverhangs(ChunkDecorationContext ctx) {
        if (!ctx.nearActiveVolcano()) return;
        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        int x0 = ctx.x0(), z0 = ctx.z0();
        int minBuildY = ctx.minBuildY(), maxBuildY = ctx.maxBuildY();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int[][] realLavaY = new int[20][20];
        boolean[][] hasWater = new boolean[20][20];

        for (int gz = 0; gz < 20; gz++) {
            int lz = gz - 2;
            int z = z0 + lz;
            for (int gx = 0; gx < 20; gx++) {
                int lx = gx - 2;
                int x = x0 + lx;
                realLavaY[gz][gx] = Integer.MIN_VALUE;
                if (ctx.isWaterOrLavaWorld(x, z)) {
                    hasWater[gz][gx] = true;
                }
                if (VolcanicLavaFlows.sample(seed, x, z) == null) continue;
                int yEst = (int) Math.ceil(ctx.fhWorld(x, z)) - 1;
                if (yEst < 65) continue;
                int lo = Math.max(minBuildY, yEst - 3);
                int hi = Math.min(maxBuildY - 1, yEst + 2);
                for (int y = hi; y >= lo; y--) {
                    BlockState st = ChunkAccessUtil.readState(level, chunk, x0, z0, x, y, z, bp);
                    if (st.is(Blocks.LAVA)) {
                        realLavaY[gz][gx] = y;
                        break;
                    }
                    if (!st.isAir() && st.blocksMotion() && !isLavaOverhangRemovable(st)) break;
                }
            }
        }

        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // Pass A & Pass B：托底防洞穿漏，并沿块界补充缺失的高出液面玄武岩堤防
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int gz = lz + 2;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int gx = lx + 2;
                int yLava = realLavaY[gz][gx];
                if (yLava != Integer.MIN_VALUE) {
                    clearColumnOverhang(chunk, bp, x, yLava, z, maxBuildY);
                    if (yLava - 1 > minBuildY) {
                        bp.set(x, yLava - 1, z);
                        BlockState below = chunk.getBlockState(bp);
                        if (below.isAir() || !below.blocksMotion() || !below.getFluidState().isEmpty()) {
                            chunk.setBlockState(bp, Blocks.BASALT.defaultBlockState(), false);
                        }
                    }
                    continue;
                }

                if (hasWater[gz][gx]) continue;
                int reqY = Integer.MIN_VALUE;
                for (int[] d : dirs4) {
                    int nbx = gx + d[0], nbz = gz + d[1];
                    int nbL = realLavaY[nbz][nbx];
                    if (nbL == Integer.MIN_VALUE) continue;
                    if (nbL > reqY) reqY = nbL;
                    for (int[] d2 : dirs4) {
                        int ux = nbx + d2[0], uz = nbz + d2[1];
                        if (ux >= 0 && ux < 20 && uz >= 0 && uz < 20) {
                            int upL = realLavaY[uz][ux];
                            if (upL == nbL + 1 && upL > reqY) {
                                reqY = upL;
                            }
                        }
                    }
                }
                if (reqY == Integer.MIN_VALUE) continue;

                int targetTop = Math.min(maxBuildY - 2, reqY);
                boolean hitWater = false;
                for (int y = Math.max(minBuildY, targetTop - 6); y <= targetTop; y++) {
                    if (chunk.getBlockState(bp.set(x, y, z)).getFluidState().is(FluidTags.WATER)) {
                        hitWater = true;
                        break;
                    }
                }
                if (hitWater) continue;

                int fillFrom = targetTop + 1;
                for (int y = targetTop; y >= Math.max(minBuildY, targetTop - 8); y--) {
                    bp.set(x, y, z);
                    BlockState st = chunk.getBlockState(bp);
                    if (!st.isAir() && st.blocksMotion() && st.getFluidState().isEmpty() && !isLavaOverhangRemovable(st)) {
                        break;
                    }
                    fillFrom = y;
                }
                if (fillFrom <= targetTop) {
                    for (int y = fillFrom; y <= targetTop; y++) {
                        double r = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A7AF5L, x + y * 0.45, z - y * 0.45, 9.0, 2, 0.5);
                        Block b = r < 0.55 ? Blocks.BASALT : (r < 0.80 ? Blocks.SMOOTH_BASALT : Blocks.BLACKSTONE);
                        chunk.setBlockState(bp.set(x, y, z), b.defaultBlockState(), false);
                    }
                    clearColumnOverhang(chunk, bp, x, targetTop, z, maxBuildY);
                }
            }
        }

        // Pass C：最终封固兜底——凡四邻出现不可靠边界或无围壁低阶的流动熔岩，直接原地固化，彻底杜绝后续侧溢
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int gz = lz + 2;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int gx = lx + 2;
                int yLava = realLavaY[gz][gx];
                if (yLava == Integer.MIN_VALUE) continue;
                boolean safe = true;
                for (int[] d : dirs4) {
                    int nx = x + d[0], nz = z + d[1];
                    BlockState nb = ChunkAccessUtil.readState(level, chunk, x0, z0, nx, yLava, nz, bp);
                    if (nb.blocksMotion() && nb.getFluidState().isEmpty() && !isLavaOverhangRemovable(nb)) {
                        continue;
                    }
                    if (nb.is(Blocks.LAVA)) {
                        continue;
                    }
                    int nbLavaY = realLavaY[gz + d[1]][gx + d[0]];
                    if (nbLavaY == yLava - 1) {
                        boolean lowerBanked = true;
                        for (int[] d2 : dirs4) {
                            int ux = nx + d2[0], uz = nz + d2[1];
                            if (ux == x && uz == z) continue;
                            BlockState uSt = ChunkAccessUtil.readState(level, chunk, x0, z0, ux, yLava, uz, bp);
                            if ((!uSt.blocksMotion() || !uSt.getFluidState().isEmpty() || isLavaOverhangRemovable(uSt))
                                    && realLavaY[gz + d[1] + d2[1]][gx + d[0] + d2[0]] < yLava) {
                                lowerBanked = false;
                                break;
                            }
                        }
                        if (lowerBanked) continue;
                    }
                    safe = false;
                    break;
                }
                if (!safe) {
                    double r = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A7AF6L, x, z, 9.0, 2, 0.5);
                    chunk.setBlockState(bp.set(x, yLava, z),
                        (r < 0.55 ? Blocks.MAGMA_BLOCK : Blocks.OBSIDIAN).defaultBlockState(), false);
                }
            }
        }
    }

    private static void oceanLandformsSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                              int[][] floorH, int minFloor,
                                              ChunkAnalyticsCache.ChunkAnalytics analytics,
                                              WegenerChunkGenerator.SurfaceZoneMap zoneMap) {
        if (minFloor >= 61) return;
        boolean[] flags = OceanLandforms.chunkHasLandforms(x0, z0);
        boolean hasGuyot = flags[0], hasBlueHole = flags[1], hasColdSeep = flags[2];

        boolean[][] isKelpQ = null, isRidgeQ = null;
        boolean anyKelp = false, anyRidge = false;
        int minBuildY = chunk.getMinBuildHeight();
        if (zoneMap != null) {
            if (zoneMap.singleZone != null) {
                anyKelp = zoneMap.singleZone == ClimateZone.KELP_FOREST_OCEAN;
                anyRidge = zoneMap.singleZone == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN;
            } else {
                ClimateZone[] fine = zoneMap.fine;
                for (int i = 0; i < 256; i++) {
                    ClimateZone zc = fine[i];
                    if (zc == ClimateZone.KELP_FOREST_OCEAN) anyKelp = true;
                    else if (zc == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN) anyRidge = true;
                }
            }
        } else {
            int qSurfY = 60 >> 2;
            for (int qz = 0; qz < 4; qz++) {
                for (int qx = 0; qx < 4; qx++) {
                    var bh = chunk.getNoiseBiome((x0 >> 2) + qx, qSurfY, (z0 >> 2) + qz);
                    if (bh.is(WegenerBiomes.KELP_FOREST_OCEAN)) {
                        if (isKelpQ == null) isKelpQ = new boolean[4][4];
                        isKelpQ[qz][qx] = true;
                        anyKelp = true;
                    } else if (bh.is(WegenerBiomes.HYDROTHERMAL_RIDGE_OCEAN)) {
                        if (isRidgeQ == null) isRidgeQ = new boolean[4][4];
                        isRidgeQ[qz][qx] = true;
                        anyRidge = true;
                    }
                }
            }
        }
        if (!hasGuyot && !hasBlueHole && !hasColdSeep && !anyKelp && !anyRidge) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int qz = lz >> 2;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = floorH[lz][lx];
                if (y0 >= 61 || y0 < minBuildY + 4) continue;
                bp.set(x0 + lx, y0, z);
                BlockState st0 = chunk.getBlockState(bp);
                if (st0.isAir() || !st0.getFluidState().isEmpty() || st0.is(Blocks.BEDROCK)) continue;
                bp.set(x0 + lx, y0 + 1, z);
                boolean inWater = chunk.getBlockState(bp).is(Blocks.WATER);
                bp.set(x0 + lx, y0, z);
                if (!inWater) continue;

                int x = x0 + lx;
                if (hasBlueHole) {
                    double[] bh = MacroErosion.blueHoleInfo(x, z);
                    if (bh != null) {
                        int bz = (int) bh[0];
                        double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB10E9L, x, z, 12.0, 2, 0.5);
                        if (bz == 3) {
                            Block rim = n < 0.45 ? Blocks.CALCITE : (n < 0.80 ? Blocks.SAND : Blocks.SANDSTONE);
                            chunk.setBlockState(bp, rim.defaultBlockState(), false);
                            bp.set(x, y0 - 1, z);
                            if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                                chunk.setBlockState(bp, Blocks.SANDSTONE.defaultBlockState(), false);
                            }
                        } else if (bz == 2) {
                            int band = (Math.floorDiv(y0, 3) + (int) Math.round(n * 2.0)) & 3;
                            Block wall = band == 0 ? Blocks.CALCITE
                                : band == 1 ? Blocks.ANDESITE
                                : band == 2 ? Blocks.STONE : Blocks.TUFF;
                            chunk.setBlockState(bp, wall.defaultBlockState(), false);
                            for (int dy = 1; dy <= 3 && y0 - dy > minBuildY; dy++) {
                                bp.set(x, y0 - dy, z);
                                BlockState sub = chunk.getBlockState(bp);
                                if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                                    chunk.setBlockState(bp, (dy == 1 ? wall : Blocks.STONE).defaultBlockState(), false);
                                }
                            }
                        } else {
                            Block bed = n < 0.48 ? Blocks.MUD : (n < 0.78 ? Blocks.CLAY : Blocks.DEEPSLATE);
                            chunk.setBlockState(bp, bed.defaultBlockState(), false);
                        }
                        continue;
                    }
                }

                if (hasGuyot && y0 < 52) {
                    double[] gi = MacroErosion.guyotInfo(x, z);
                    if (gi != null) {
                        int gz = (int) gi[0];
                        double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x67079L, x, z, 16.0, 2, 0.5);
                        if (gz == 1) {
                            Block cap = n < 0.34 ? Blocks.CALCITE
                                : n < 0.62 ? Blocks.GRAVEL
                                : n < 0.84 ? Blocks.SAND
                                : n < 0.94 ? Blocks.DEAD_BRAIN_CORAL_BLOCK : Blocks.TUFF;
                            chunk.setBlockState(bp, cap.defaultBlockState(), false);
                        } else {
                            Block flank = n < 0.42 ? Blocks.BASALT : (n < 0.76 ? Blocks.SMOOTH_BASALT : Blocks.TUFF);
                            chunk.setBlockState(bp, flank.defaultBlockState(), false);
                        }
                        continue;
                    }
                }

                if (hasColdSeep && y0 <= -8) {
                    double[] cs = MacroErosion.coldSeepInfo(x, z);
                    if (cs != null) {
                        int cz = (int) cs[0];
                        double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xC01D9L, x, z, 10.0, 2, 0.5);
                        if (cz == 1) {
                            boolean soulVent = GeoMath.hash01(seed ^ 0xC01D81L, x, z) < 0.045;
                            Block bed = soulVent ? Blocks.SOUL_SAND
                                : (n < 0.64 ? Blocks.BLACK_CONCRETE : Blocks.MUD);
                            chunk.setBlockState(bp, bed.defaultBlockState(), false);
                        } else if (cz == 2) {
                            chunk.setBlockState(bp, (n < 0.62 ? Blocks.CALCITE : Blocks.CLAY).defaultBlockState(), false);
                        } else {
                            Block rim = n < 0.40 ? Blocks.TUFF : (n < 0.76 ? Blocks.CALCITE : Blocks.DRIPSTONE_BLOCK);
                            chunk.setBlockState(bp, rim.defaultBlockState(), false);
                            if (lx >= 2 && lx <= 13 && lz >= 2 && lz <= 13
                                    && GeoMath.hash01(seed ^ 0xC01D82L, x, z) < 0.018 && y0 + 3 <= 58) {
                                int ch = 2 + (GeoMath.hash01(seed ^ 0xC01D83L, x, z) < 0.45 ? 1 : 0);
                                boolean clear = true;
                                for (int dy = 1; dy <= ch; dy++) {
                                    if (!chunk.getBlockState(bp.set(x, y0 + dy, z)).is(Blocks.WATER)) {
                                        clear = false;
                                        break;
                                    }
                                }
                                if (clear) {
                                    for (int dy = 1; dy < ch; dy++) {
                                        Block cb = Relief.fbmPublic(seed ^ 0xC01D84L, x + dy * 0.65, z - dy * 0.65, 8.0, 2, 0.5) < 0.0
                                            ? Blocks.CALCITE : Blocks.TUFF;
                                        chunk.setBlockState(bp.set(x, y0 + dy, z), cb.defaultBlockState(), false);
                                    }
                                    chunk.setBlockState(bp.set(x, y0 + ch, z), Blocks.SOUL_SAND.defaultBlockState(), false);
                                }
                            }
                        }
                        continue;
                    }
                }

                int qx = lx >> 2;
                boolean isKelpCol = anyKelp && (zoneMap != null
                    ? zoneMap.at(lx, lz) == ClimateZone.KELP_FOREST_OCEAN
                    : isKelpQ[qz][qx]);
                boolean isRidgeCol = anyRidge && (zoneMap != null
                    ? zoneMap.at(lx, lz) == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN
                    : isRidgeQ[qz][qx]);
                if (isKelpCol && y0 >= 22 && y0 <= 60) {
                    if (OceanLandforms.isKelpReefPatch(seed, x, z)) {
                        double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4E19F9L, x, z, 12.0, 2, 0.5);
                        double rPrism = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4E19FAL, x, z, 9.0, 2, 0.5);
                        Block reef = rPrism < 0.22 ? Blocks.PRISMARINE
                            : n < 0.42 ? Blocks.MOSSY_COBBLESTONE
                            : n < 0.75 ? Blocks.ANDESITE : Blocks.GRAVEL;
                        chunk.setBlockState(bp, reef.defaultBlockState(), false);
                    }
                } else if (isRidgeCol && y0 < 46) {
                    double pr = OceanLandforms.pillowRidgeStrength(seed, x, z);
                    double rn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x9110A9L, x, z, 10.0, 2, 0.5);
                    double magmaSpawn = GeoMath.hash01(seed ^ 0x9110AAL, x, z);
                    Block rb;
                    if (pr > 0.76 && borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0, analytics) <= 1 && magmaSpawn < 0.035) {
                        rb = Blocks.MAGMA_BLOCK;
                    } else if (pr > 0.72 && rn < 0.30) {
                        rb = Blocks.OXIDIZED_COPPER;
                    } else if (pr > 0.58) {
                        rb = rn < 0.52 ? Blocks.BLACKSTONE : Blocks.BASALT;
                    } else if (pr > 0.34) {
                        rb = rn < 0.55 ? Blocks.SMOOTH_BASALT : Blocks.TUFF;
                    } else {
                        rb = Blocks.DEEPSLATE;
                    }
                    chunk.setBlockState(bp, rb.defaultBlockState(), false);
                }
            }
        }
    }

    private static void decorateOceanLandforms(ChunkDecorationContext ctx) {
        int x0 = ctx.x0(), z0 = ctx.z0();
        boolean[] flags = OceanLandforms.chunkHasLandforms(x0, z0);
        boolean hasGuyot = flags[0], hasBlueHole = flags[1], hasColdSeep = flags[2];

        WegenerChunkGenerator.SurfaceZoneMap zoneMap = ctx.surfaceZoneMap();
        boolean[][] isKelpQ = null, isRidgeQ = null;
        boolean anyKelp = false, anyRidge = false;
        if (zoneMap != null) {
            if (zoneMap.singleZone != null) {
                anyKelp = zoneMap.singleZone == ClimateZone.KELP_FOREST_OCEAN;
                anyRidge = zoneMap.singleZone == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN;
            } else {
                ClimateZone[] fine = zoneMap.fine;
                for (int i = 0; i < 256; i++) {
                    ClimateZone zc = fine[i];
                    if (zc == ClimateZone.KELP_FOREST_OCEAN) anyKelp = true;
                    else if (zc == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN) anyRidge = true;
                }
            }
        } else {
            Holder<Biome>[][] biomes = ctx.biomes4x4();
            for (int qz = 0; qz < 4; qz++) {
                for (int qx = 0; qx < 4; qx++) {
                    Holder<Biome> bh = biomes[qz][qx];
                    if (bh.is(WegenerBiomes.KELP_FOREST_OCEAN)) {
                        if (isKelpQ == null) isKelpQ = new boolean[4][4];
                        isKelpQ[qz][qx] = true;
                        anyKelp = true;
                    } else if (bh.is(WegenerBiomes.HYDROTHERMAL_RIDGE_OCEAN)) {
                        if (isRidgeQ == null) isRidgeQ = new boolean[4][4];
                        isRidgeQ[qz][qx] = true;
                        anyRidge = true;
                    }
                }
            }
        }
        if (!hasGuyot && !hasBlueHole && !hasColdSeep && !anyKelp && !anyRidge) return;

        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        BlockPos.MutableBlockPos bp = ctx.bp();
        int minBuildY = ctx.minBuildY();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int qz = lz >> 2;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = ctx.resolveOceanFloorY(lx, lz);
                if (y0 >= 61 || y0 < minBuildY + 4) continue;
                bp.set(x, y0, z);
                BlockState baseSt = chunk.getBlockState(bp);
                Block baseB = baseSt.getBlock();
                boolean baseSturdy = baseSt.isFaceSturdy(chunk, bp, Direction.UP);

                if (hasColdSeep && (baseB == Blocks.SOUL_SAND)) {
                    bp.set(x, y0 + 1, z);
                    if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                        level.scheduleTick(new BlockPos(x, y0, z), Blocks.SOUL_SAND, 1);
                    }
                    continue;
                }
                if (hasColdSeep && y0 <= -5) {
                    double[] cs = MacroErosion.coldSeepInfo(x, z);
                    if (cs != null) {
                        bp.set(x, y0 + 1, z);
                        if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                            if (baseSturdy && (int) cs[0] >= 2 && GeoMath.hash01(seed ^ 0xC01DC1L, x, z) < 0.045) {
                                int cnt = 1 + (int) (3 * GeoMath.hash01(seed ^ 0xC01DC2L, x, z));
                                chunk.setBlockState(bp, Blocks.SEA_PICKLE.defaultBlockState()
                                    .setValue(SeaPickleBlock.PICKLES, cnt)
                                    .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                            } else if ((int) cs[0] == 3 && GeoMath.hash01(seed ^ 0xC01DC3L, x, z) < 0.05) {
                                int maxChk = Math.min(58, y0 + 4);
                                for (int y = y0 + 1; y <= maxChk; y++) {
                                    bp.set(x, y, z);
                                    if (chunk.getBlockState(bp).is(Blocks.SOUL_SAND)) {
                                        if (chunk.getBlockState(bp.set(x, y + 1, z)).is(Blocks.WATER)) {
                                            level.scheduleTick(new BlockPos(x, y, z), Blocks.SOUL_SAND, 1);
                                        }
                                        break;
                                    }
                                }
                            }
                        }
                        continue;
                    }
                }

                bp.set(x, y0 + 1, z);
                if (!chunk.getBlockState(bp).is(Blocks.WATER)) continue;

                if (hasBlueHole) {
                    double[] bh = MacroErosion.blueHoleInfo(x, z);
                    if (bh != null) {
                        int bz = (int) bh[0];
                        double r = GeoMath.hash01(seed ^ 0xB10EC1L, x, z);
                        if (bz == 3 && baseSturdy && y0 <= 59 && y0 >= 48) {
                            if (r < 0.07) {
                                int cnt = 1 + (int) (2 * GeoMath.hash01(seed ^ 0xB10EC2L, x, z));
                                chunk.setBlockState(bp, Blocks.SEA_PICKLE.defaultBlockState()
                                    .setValue(SeaPickleBlock.PICKLES, cnt)
                                    .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                            } else if (r < 0.14 && MacroClimate.temperatureAtHeight(x, z, 63.0) >= 18.0
                                    && CoastalDynamics.sedimentPlumeWeight(x, z) < 0.25) {
                                int sp = SurfaceMaterialResolver.coralColonySpecies(seed, x, z);
                                chunk.setBlockState(bp, coralFanForSpecies(sp).defaultBlockState()
                                    .setValue(BaseCoralPlantTypeBlock.WATERLOGGED, true), false);
                            }
                        } else if (bz == 1 && baseSturdy && r < 0.06 && baseB != Blocks.MUD) {
                            chunk.setBlockState(bp, Blocks.GLOW_LICHEN.defaultBlockState()
                                .setValue(MultifaceBlock.getFaceProperty(Direction.DOWN), true)
                                .setValue(BlockStateProperties.WATERLOGGED, true), false);
                        }
                        continue;
                    }
                }

                if (hasGuyot && y0 < 52) {
                    double[] gi = MacroErosion.guyotInfo(x, z);
                    if (gi != null && (int) gi[0] == 1) {
                        if (!baseSturdy) continue;
                        double r = GeoMath.hash01(seed ^ 0x6707C1L, x, z);
                        if (y0 >= 28) {
                            if (r < 0.06) {
                                int cnt = 1 + (int) (2 * GeoMath.hash01(seed ^ 0x6707C2L, x, z));
                                chunk.setBlockState(bp, Blocks.SEA_PICKLE.defaultBlockState()
                                    .setValue(SeaPickleBlock.PICKLES, cnt)
                                    .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                            }
                        } else if (r < 0.05 && baseB != Blocks.SAND && baseB != Blocks.GRAVEL) {
                            chunk.setBlockState(bp, Blocks.GLOW_LICHEN.defaultBlockState()
                                .setValue(MultifaceBlock.getFaceProperty(Direction.DOWN), true)
                                .setValue(BlockStateProperties.WATERLOGGED, true), false);
                        }
                        continue;
                    }
                }

                int qx = lx >> 2;
                boolean isRidgeCol = anyRidge && (zoneMap != null
                    ? zoneMap.at(lx, lz) == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN
                    : isRidgeQ[qz][qx]);
                if (isRidgeCol && baseB == Blocks.MAGMA_BLOCK) {
                    level.scheduleTick(new BlockPos(x, y0, z), Blocks.MAGMA_BLOCK, 1);
                    continue;
                }

                boolean isKelpCol = anyKelp && (zoneMap != null
                    ? zoneMap.at(lx, lz) == ClimateZone.KELP_FOREST_OCEAN
                    : isKelpQ[qz][qx]);
                if (isKelpCol && baseSturdy && y0 >= 24 && y0 <= 57) {
                    if (OceanLandforms.isKelpReefPatch(seed, x, z)) {
                        double r = GeoMath.hash01(seed ^ 0x4E19FC1L, x, z);
                        if (r >= 0.24 && r < 0.29 && baseB != Blocks.GRAVEL) {
                            int cnt = 1 + (int) (2 * GeoMath.hash01(seed ^ 0x4E19FC4L, x, z));
                            chunk.setBlockState(bp, Blocks.SEA_PICKLE.defaultBlockState()
                                .setValue(SeaPickleBlock.PICKLES, cnt)
                                .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                        }
                    }
                }
            }
        }
    }

    /** 0.5.0 河口前缘浑浊泥沙羽流海底（y ∈ [44, 61]）涂装泥/黏土/粉沙（含 5 点极速早退）。 */
    private static void prodeltaPlumeSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                             int[][] floorH, int minFloor, int[][] waterTop, boolean[][] lava) {
        if (minFloor >= 62) return;
        if (CoastalDynamics.sedimentPlumeWeight(x0 + 8.0, z0 + 8.0) < 0.30
                && CoastalDynamics.sedimentPlumeWeight(x0, z0) < 0.30
                && CoastalDynamics.sedimentPlumeWeight(x0 + 15.0, z0) < 0.30
                && CoastalDynamics.sedimentPlumeWeight(x0, z0 + 15.0) < 0.30
                && CoastalDynamics.sedimentPlumeWeight(x0 + 15.0, z0 + 15.0) < 0.30) {
            return;
        }
        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                int y0 = floorH[lz][lx];
                if (y0 < 44 || y0 > 61) continue;
                int x = x0 + lx;
                if (CoastalDynamics.sedimentPlumeWeight(x, z) < 0.35) continue;
                if (!chunk.getBlockState(bp.set(x, y0 + 1, z)).is(Blocks.WATER)) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!SurfaceBlockPredicates.isNaturalSoilOrSand(cur) && !cur.is(Blocks.STONE)) continue;
                double pn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x9103EL, x, z, 20.0, 2, 0.5);
                Block b = pn < 0.48 ? Blocks.MUD : (pn < 0.78 ? Blocks.CLAY : Blocks.SAND);
                chunk.setBlockState(bp, b.defaultBlockState(), false);
            }
        }
    }
}
