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
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BaseCoralPlantTypeBlock;
import net.minecraft.world.level.block.KelpBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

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

    private static final ResourceKey<Biome> K_KELP_FOREST_OCEAN =
        ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", "kelp_forest_ocean"));
    private static final ResourceKey<Biome> K_HYDROTHERMAL_RIDGE_OCEAN =
        ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", "hydrothermal_ridge_ocean"));

    /** {@code buildSurface} 末尾、灌水之前执行的表层方块涂装（复用预采高度阵并含极速区块级早退）。 */
    public static void applyAll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                int[][] floorH, int minFloor, int maxFloor,
                                int[][] waterTop, boolean[][] lava) {
        boolean hasSubSea = MacroHydro.chunkMayHaveSubSeaBasin(x0, z0);
        if (maxFloor >= 62 || hasSubSea) {
            saltPlayaSurface(chunk, x0, z0, bp, floorH, hasSubSea);
            aridHamadaSurface(chunk, x0, z0, bp, floorH, waterTop, lava, hasSubSea);
            aridErgSurface(chunk, x0, z0, bp, floorH, waterTop, lava, hasSubSea);
        }
        coralAtollSurface(chunk, x0, z0, bp, floorH, minFloor);
        oceanLandformsSurface(chunk, x0, z0, bp, floorH, minFloor);
        prodeltaPlumeSurface(chunk, x0, z0, bp, floorH, minFloor, waterTop, lava);
        alpineGlacierSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava);
        midOceanHydrothermalVents(chunk, x0, z0, bp, floorH, minFloor);
        alluvialAndDeltaSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, hasSubSea);
        lakeShoreSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, hasSubSea);
        piedmontMoraineSurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
        piedmontSpringSurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
        WegenerBiomeLandforms.applySurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
        headwaterSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava);
        biomeHardBorderFeather(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, hasSubSea);
        if (maxFloor >= 64) {
            activeVolcanoLavaFlows(chunk, x0, z0, bp, floorH, waterTop, lava);
        }
    }

    /** {@code applyBiomeDecoration} 末尾执行的生物微装饰与热液烟囱气泡柱激活（严格局限本区块内）。 */
    public static void postDecoration(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        decorateHamada(chunk, x0, z0, bp);
        decorateCoralAtoll(chunk, x0, z0, bp);
        decorateHeadwaters(level, chunk, x0, z0, bp);
        decoratePiedmontSprings(level, chunk, x0, z0, bp);
        decorateRiverMarginBoulders(chunk, x0, z0, bp);
        activateHydrothermalBubbles(level, chunk, x0, z0, bp);
        decorateOceanLandforms(level, chunk, x0, z0, bp);
        WegenerBiomeLandforms.postDecoration(level, chunk, bp);
        clearLavaFlowOverhangs(level, chunk, x0, z0, bp);
    }

    private static void saltPlayaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp, int[][] floorH, boolean hasSubSea) {
        if (MacroClimate.precipitation(x0 + 8.0, z0 + 8.0) >= 0.24
                && MacroClimate.precipitation(x0, z0) >= 0.24
                && MacroClimate.precipitation(x0 + 15.0, z0) >= 0.24
                && MacroClimate.precipitation(x0, z0 + 15.0) >= 0.24
                && MacroClimate.precipitation(x0 + 15.0, z0 + 15.0) >= 0.24) {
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
                            double px = (ox + 0.18 + 0.64 * colHash01(seed, ox, oz, 0x5A176L)) * polyCell;
                            double pz = (oz + 0.18 + 0.64 * colHash01(seed, ox, oz, 0x5A177L)) * polyCell;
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
                                          int[][] waterTop, boolean[][] lava, boolean hasSubSea) {
        double pMin = Math.min(MacroClimate.precipitation(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.precipitation(x0, z0), MacroClimate.precipitation(x0 + 15.0, z0)),
                     Math.min(MacroClimate.precipitation(x0, z0 + 15.0), MacroClimate.precipitation(x0 + 15.0, z0 + 15.0))));
        double tMax = Math.max(MacroClimate.temperature(x0 + 8.0, z0 + 8.0),
            Math.max(Math.max(MacroClimate.temperature(x0, z0), MacroClimate.temperature(x0 + 15.0, z0)),
                     Math.max(MacroClimate.temperature(x0, z0 + 15.0), MacroClimate.temperature(x0 + 15.0, z0 + 15.0))));
        if (pMin >= 0.24 || tMax < 8.0) return;

        long seed = MacroClimate.seed();
        double chunkBase = Geology.at(x0 + 8.0, z0 + 8.0)[Geology.BASEMENT];
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double erg = Relief.aridErgFactor(x, z);
                if (erg < 0.0 || erg > 0.45) continue;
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

                double coastFade = y0 < 62 ? 1.0 : sstep01((y0 - 65.5) / 5.5);
                double hamW = sstep01((0.45 - erg) / 0.14);
                double effW = hamW * coastFade;
                if (effW <= 0.04) continue;

                double drift = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A1L, x * 0.68, z * 1.12, 56.0, 2, 0.5);
                double cover = effW * (0.35 + 0.95 * drift);
                if (cover < 0.38) continue;

                double matN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A2L, x * 0.78, z * 1.05, 26.0, 2, 0.5);
                double detail = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A3L, x, z, 9.0, 2, 0.5);
                double jit = (colHash01(seed, x, z, 0x4A3A4L) - 0.5) * 0.07;
                double m = Math.max(0.0, Math.min(1.0, 0.68 * matN + 0.32 * detail + jit));
                double edgeBias = sstep01((cover - 0.38) / 0.32);
                double v = m * (0.28 + 0.72 * edgeBias);

                boolean isRed = b == Blocks.RED_SAND;
                Block gBlock;
                if (isRed) {
                    gBlock = v < 0.24 ? Blocks.SMOOTH_RED_SANDSTONE
                        : v < 0.46 ? Blocks.RED_SANDSTONE
                        : v < 0.65 ? Blocks.ORANGE_TERRACOTTA
                        : v < 0.82 ? Blocks.TERRACOTTA
                        : v < 0.93 ? Blocks.PACKED_MUD
                        : (y0 >= 70 ? Blocks.COARSE_DIRT : Blocks.BROWN_TERRACOTTA);
                } else {
                    gBlock = v < 0.24 ? Blocks.SMOOTH_SANDSTONE
                        : v < 0.46 ? Blocks.SANDSTONE
                        : v < 0.63 ? Blocks.LIGHT_GRAY_TERRACOTTA
                        : v < 0.79 ? Blocks.PACKED_MUD
                        : v < 0.89 ? (chunkBase > 0.55 ? Blocks.DRIPSTONE_BLOCK : Blocks.TERRACOTTA)
                        : v < 0.95 ? (y0 >= 72 ? Blocks.COARSE_DIRT : Blocks.PACKED_MUD)
                        : (y0 >= 82 && erg <= 0.32 ? Blocks.GRAVEL : Blocks.PACKED_MUD);
                }
                chunk.setBlockState(bp, gBlock.defaultBlockState(), false);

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
        if (colHash01(seed, cx, cz, 0x4A3A7L) < 0.20) {
            int lx = 2 + (int) (12 * colHash01(seed, cx, cz, 0x4A3A8L));
            int lz = 2 + (int) (12 * colHash01(seed, cx, cz, 0x4A3A9L));
            int ox = x0 + lx, oz = z0 + lz;
            double erg = Relief.aridErgFactor(ox, oz);
            if (erg >= 0.0 && erg <= 0.36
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
                        int nPut = 2 + (colHash01(seed, ox, oz, 0x4A3AAL) < 0.5 ? 1 : 0);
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

    /** 撒哈拉式沙海表层净化：90%+ 保持纯净连贯沙面，仅在极少数平坦丘间风蚀硬底平滑露出同色系磨砂砂岩。 */
    private static void aridErgSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp, int[][] floorH,
                                       int[][] waterTop, boolean[][] lava, boolean hasSubSea) {
        double pMin = Math.min(MacroClimate.precipitation(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.precipitation(x0, z0), MacroClimate.precipitation(x0 + 15.0, z0)),
                     Math.min(MacroClimate.precipitation(x0, z0 + 15.0), MacroClimate.precipitation(x0 + 15.0, z0 + 15.0))));
        double tMax = Math.max(MacroClimate.temperature(x0 + 8.0, z0 + 8.0),
            Math.max(Math.max(MacroClimate.temperature(x0, z0), MacroClimate.temperature(x0 + 15.0, z0)),
                     Math.max(MacroClimate.temperature(x0, z0 + 15.0), MacroClimate.temperature(x0 + 15.0, z0 + 15.0))));
        if (pMin >= 0.24 || tMax < 8.0) return;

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

                double hC = MacroErosion.finalHeight(x, z);
                double hxP = MacroErosion.finalHeight(x + 1.0, z);
                double hxM = MacroErosion.finalHeight(x - 1.0, z);
                double hzP = MacroErosion.finalHeight(x, z + 1.0);
                double hzM = MacroErosion.finalHeight(x, z - 1.0);
                double localSlope = 0.5 * Math.hypot(hxP - hxM, hzP - hzM);
                if (localSlope >= 0.35) continue;

                double hRing = 0.25 * (MacroErosion.finalHeight(x + 6.0, z) + MacroErosion.finalHeight(x - 6.0, z)
                    + MacroErosion.finalHeight(x, z + 6.0) + MacroErosion.finalHeight(x, z - 6.0));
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

    private static void decorateHamada(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        double pMin = Math.min(MacroClimate.precipitation(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.precipitation(x0, z0), MacroClimate.precipitation(x0 + 15.0, z0)),
                     Math.min(MacroClimate.precipitation(x0, z0 + 15.0), MacroClimate.precipitation(x0 + 15.0, z0 + 15.0))));
        double tMax = Math.max(MacroClimate.temperature(x0 + 8.0, z0 + 8.0),
            Math.max(Math.max(MacroClimate.temperature(x0, z0), MacroClimate.temperature(x0 + 15.0, z0)),
                     Math.max(MacroClimate.temperature(x0, z0 + 15.0), MacroClimate.temperature(x0 + 15.0, z0 + 15.0))));
        if (pMin >= 0.24 || tMax < 8.0) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double erg = Relief.aridErgFactor(x, z);
                if (erg < 0.0 || erg > 0.45) continue;
                if (Relief.badlands(x, z) > 0.35 || Relief.tablelandGate(x, z) > 0.15) continue;
                if (WaterFill.top(x, z) != WaterFill.NONE) continue;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 66) continue;
                bp.set(x, y0 + 1, z);
                if (!chunk.getBlockState(bp).isAir()) continue;
                bp.set(x, y0, z);
                Block base = chunk.getBlockState(bp).getBlock();
                if (base != Blocks.SAND && base != Blocks.RED_SAND
                        && base != Blocks.COARSE_DIRT && base != Blocks.TERRACOTTA
                        && base != Blocks.LIGHT_GRAY_TERRACOTTA) {
                    continue;
                }
                double clump = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3ABL, x, z, 22.0, 2, 0.5);
                if (clump >= 0.58 && colHash01(seed, x, z, 0x4A3ACL) < 0.045 * ((clump - 0.56) / 0.44)) {
                    chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.DEAD_BUSH.defaultBlockState(), false);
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

    private static int coralColonySpecies(long seed, int x, int z) {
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

                if (zone == 1 && y0 >= 63) {
                    double green = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xC02B1L, x, z, 14.0, 2, 0.5);
                    if (y0 >= 65 || (y0 == 64 && green > 0.44)) {
                        chunk.setBlockState(bp, Blocks.GRASS_BLOCK.defaultBlockState(), false);
                        bp.set(x, y0 - 1, z);
                        if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, Blocks.DIRT.defaultBlockState(), false);
                        }
                        bp.set(x, y0 - 2, z);
                        if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, Blocks.SANDSTONE.defaultBlockState(), false);
                        }
                    } else {
                        chunk.setBlockState(bp, Blocks.SAND.defaultBlockState(), false);
                        for (int dy = 1; dy <= 2; dy++) {
                            bp.set(x, y0 - dy, z);
                            if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                                chunk.setBlockState(bp, Blocks.SANDSTONE.defaultBlockState(), false);
                            }
                        }
                    }
                } else if (zone == 2 && y0 >= 55 && y0 <= 62) {
                    boolean turbid = CoastalDynamics.sedimentPlumeWeight(x, z) >= 0.25;
                    double reefPatch = Relief.fbmPublic(seed ^ 0xC02A1L, x, z, 13.0, 2, 0.5);
                    if (!turbid && reefPatch > -0.05) {
                        int sp = coralColonySpecies(seed, x, z);
                        Block coral = coralBlockForSpecies(sp, y0 >= 62);
                        chunk.setBlockState(bp, coral.defaultBlockState(), false);
                    } else {
                        chunk.setBlockState(bp, (turbid ? Blocks.MUD : Blocks.SAND).defaultBlockState(), false);
                    }
                } else if (zone == 3 && y0 < 62) {
                    double bar = Relief.fbmPublic(seed ^ 0xC02A3L, x, z, 22.0, 2, 0.5);
                    Block lag = bar > 0.38 ? Blocks.CALCITE : Blocks.SAND;
                    chunk.setBlockState(bp, lag.defaultBlockState(), false);
                }
            }
        }
    }

    private static void placeAtollPalmTree(ChunkAccess chunk, int x0, int z0, int rootX, int rootY, int rootZ,
                                           long seed, BlockPos.MutableBlockPos bp) {
        int h = 4 + (int) (3 * colHash01(seed, rootX, rootZ, 0xC02D1L));
        for (int dy = 1; dy <= h; dy++) {
            if (!chunk.getBlockState(bp.set(rootX, rootY + dy, rootZ)).isAir()) return;
        }
        int dirIdx = (int) (4 * colHash01(seed, rootX, rootZ, 0xC02D2L)) & 3;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int leanX = dirs[dirIdx][0], leanZ = dirs[dirIdx][1];
        int topX = rootX + (h >= 5 ? 2 * leanX : leanX);
        int topZ = rootZ + (h >= 5 ? 2 * leanZ : leanZ);
        if (topX < x0 + 2 || topX > x0 + 13 || topZ < z0 + 2 || topZ > z0 + 13) return;

        BlockState log = Blocks.JUNGLE_LOG.defaultBlockState();
        BlockState leaf = Blocks.JUNGLE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);

        int cx = rootX, cz = rootZ;
        for (int dy = 1; dy <= h; dy++) {
            if (dy == 3 || (h >= 5 && dy == h)) {
                cx += leanX;
                cz += leanZ;
            }
            if (cx < x0 || cx > x0 + 15 || cz < z0 || cz > z0 + 15) break;
            bp.set(cx, rootY + dy, cz);
            BlockState cur = chunk.getBlockState(bp);
            if (cur.isAir() || (cur.canBeReplaced() && cur.getFluidState().isEmpty())) {
                chunk.setBlockState(bp, log, false);
            }
        }
        int topY = rootY + h;
        bp.set(cx, topY + 1, cz);
        BlockState topCur = chunk.getBlockState(bp);
        if (topCur.isAir() || (topCur.canBeReplaced() && topCur.getFluidState().isEmpty())) {
            chunk.setBlockState(bp, leaf, false);
        }
        for (int[] d : dirs) {
            for (int r = 1; r <= 3; r++) {
                int lx = cx + d[0] * r, lz = cz + d[1] * r;
                if (lx < x0 || lx > x0 + 15 || lz < z0 || lz > z0 + 15) break;
                int ly = r == 3 ? topY - 1 : topY;
                bp.set(lx, ly, lz);
                BlockState cur = chunk.getBlockState(bp);
                if (cur.isAir() || (cur.canBeReplaced() && cur.getFluidState().isEmpty())) {
                    chunk.setBlockState(bp, leaf, false);
                }
            }
        }
    }

    private static void decorateCoralAtoll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        if (outsideWarmOceanChunk(x0, z0)) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] ci = MacroErosion.coralAtollInfo(x, z);
                if (ci == null) continue;
                int zone = (int) ci[0];
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);

                if (zone == 1 && y0 >= 64) {
                    bp.set(x, y0 + 1, z);
                    if (!chunk.getBlockState(bp).isAir()) continue;
                    bp.set(x, y0, z);
                    if (chunk.getBlockState(bp).is(Blocks.GRASS_BLOCK)) {
                        double roll = colHash01(seed, x, z, 0xC02D3L);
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
                    int sp = coralColonySpecies(seed, x, z);
                    if (lx >= 2 && lx <= 13 && lz >= 2 && lz <= 13 && y0 <= 59
                            && colHash01(seed, x, z, 0xC02B2L) < 0.045) {
                        Block colonyBlock = coralBlockForSpecies(sp, false);
                        int headH = colHash01(seed, x, z, 0xC02B4L) < 0.45 ? 2 : 1;
                        int placedTop = y0;
                        for (int dy = 1; dy <= headH && y0 + dy <= 61; dy++) {
                            bp.set(x, y0 + dy, z);
                            if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                                chunk.setBlockState(bp, colonyBlock.defaultBlockState(), false);
                                placedTop = y0 + dy;
                            }
                        }
                        if (placedTop + 1 <= 61 && chunk.getBlockState(bp.set(x, placedTop + 1, z)).is(Blocks.WATER)) {
                            Block crown = colHash01(seed, x, z, 0xC02B5L) < 0.55
                                ? coralFanForSpecies(sp) : coralPlantForSpecies(sp);
                            chunk.setBlockState(bp, crown.defaultBlockState()
                                .setValue(BaseCoralPlantTypeBlock.WATERLOGGED, true), false);
                        }
                        int ax = x + (colHash01(seed, x, z, 0xC02B6L) < 0.5 ? 1 : -1);
                        int ay = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, ax - x0, lz) + 1;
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
                    double roll = colHash01(seed, x, z, 0xC02A4L);
                    if (roll < 0.06) {
                        int count = 1 + (int) (3 * colHash01(seed, x, z, 0xC02A5L));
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

        // 出水白沙礁岛（Motu）稀疏斜倚热带棕榈树（树冠严格落在区块内部）
        int cx = x0 >> 4, cz = z0 >> 4;
        for (int p = 0; p < 2; p++) {
            if (colHash01(seed, cx, cz, 0xC02D8L + p) >= 0.42) continue;
            int lx = 4 + (p * 4) + (int) (4 * colHash01(seed, cx, cz, 0xC02DAL + p));
            int lz = 4 + (int) (8 * colHash01(seed, cx, cz, 0xC02DCL + p));
            lx = Math.min(11, Math.max(4, lx));
            lz = Math.min(11, Math.max(4, lz));
            int px = x0 + lx, pz = z0 + lz;
            double[] ci = MacroErosion.coralAtollInfo(px, pz);
            if (ci == null || (int) ci[0] != 1) continue;
            int py = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
            if (py < 64) continue;
            BlockState base = chunk.getBlockState(bp.set(px, py, pz));
            if (base.is(Blocks.GRASS_BLOCK) || base.is(Blocks.SAND)) {
                placeAtollPalmTree(chunk, x0, z0, px, py, pz, seed ^ (p * 31L), bp);
            }
        }
    }

    private static void alpineGlacierSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                             int[][] h, int maxH, int[][] waterTop, boolean[][] lava) {
        if (maxH < 148) return;

        if (MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, maxH) > -2.5) return;

        long seed = MacroClimate.seed();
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

                double tLoc = MacroClimate.temperature(x, z);
                double pLoc = MacroClimate.precipitation(x, z);
                double[] ci = MacroErosion.glacialCirqueInfo(x, z);

                int ym = lx > 0 ? h[lz][lx - 1] : (int) Math.ceil(MacroErosion.finalHeight(x - 1, z)) - 1;
                int yp = lx < 15 ? h[lz][lx + 1] : (int) Math.ceil(MacroErosion.finalHeight(x + 1, z)) - 1;
                int zm = lz > 0 ? h[lz - 1][lx] : (int) Math.ceil(MacroErosion.finalHeight(x, z - 1)) - 1;
                int zp = lz < 15 ? h[lz + 1][lx] : (int) Math.ceil(MacroErosion.finalHeight(x, z + 1)) - 1;
                double slope = Math.hypot(0.5 * (yp - ym), 0.5 * (zp - zm));
                double concave = 0.25 * (ym + yp + zm + zp) - y0;

                if (ci != null && ci[1] > 0.25) {
                    // 成片冰碛岩带（高山页岩/安山岩/凝灰岩，缓凹洼地覆薄雪）
                    double t = 0.5 + 0.34 * Relief.fbmPublic(seed ^ 0x61A31L, x, z, 20.0, 2, 0.5)
                        + 0.16 * Relief.fbmPublic(seed ^ 0x61A39L, x, z, 9.0, 2, 0.5);
                    Block till = t < 0.30 ? Blocks.STONE
                        : t < 0.60 ? Blocks.ANDESITE
                        : t < 0.82 ? Blocks.TUFF
                        : Blocks.GRAVEL;
                    chunk.setBlockState(bp, till.defaultBlockState(), false);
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
                    // 陡峭冰斗后壁成带裸岩
                    double[] g = Geology.at(x, z);
                    if (g[Geology.VOLC] < 0.35 && g[Geology.CARBONATE] < 0.35) {
                        chunk.setBlockState(bp, WegenerChunkGenerator.basementRockState(
                            WaterFill.basementCliffRockId(seed, x, y0, z, false, true)), false);
                    } else {
                        double rw = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A32L, x, z, 12.0, 2, 0.5);
                        Block wall = rw < 0.45 ? Blocks.STONE : rw < 0.78 ? Blocks.ANDESITE : Blocks.TUFF;
                        chunk.setBlockState(bp, wall.defaultBlockState(), false);
                    }
                    continue;
                }

                // 山谷冰川与冰斗内干冰舌（由 FastScape 16m 守恒冰通量 Q_ice 与 LGM 热力共同驱动，替代单一剖切代理）
                boolean inCirqueGlacier = ci != null && ci[0] < 0.90 && ci[1] <= 0.25 && slope < 1.15;
                double qIce16 = com.wegener.erosion.MountainFastScape.glacialIceFluxAt(x, z);
                double tW = sstep01((-4.4 - tLoc) / 2.2);
                double pW = sstep01((pLoc - 0.23) / 0.11);
                double hW = sstep01((y0 - 146.0) / 14.0);
                double slpW = 1.0 - sstep01((slope - 0.85) / 0.30);
                double vW = sstep01((MacroHydro.valleyNorm(x, z) - 0.95) / 0.25)
                    * sstep01((Drainage.creekSignedEdgeDistance(x, z) - 1.2) / 1.5);
                double qIceW = sstep01((qIce16 - 1.5) / 8.5);
                double concW = Math.max(qIceW, 0.65 * sstep01((concave - 0.15) / 0.45) * sstep01((qIce16 - 0.25) / 2.0));
                double gW = tW * pW * hW * slpW * vW * concW;
                double edgeNoise = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A3AL, x, z, 22.0, 2, 0.5);
                double gEff = gW + 0.24 * (edgeNoise - 0.5);

                if (inCirqueGlacier || (gW > 0.04 && gEff >= 0.10)) {
                    double firn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A36L, x, z, 26.0, 2, 0.5);
                    if (!inCirqueGlacier && gEff < 0.72) {
                        if (gEff < 0.42) {
                            if (gEff > 0.28 && edgeNoise > 0.55) {
                                chunk.setBlockState(bp, Blocks.SNOW_BLOCK.defaultBlockState(), false);
                            } else {
                                double morPatch = 0.5 + 0.45 * Relief.fbmPublic(seed ^ 0x61A33L, x, z, 12.0, 2, 0.5);
                                Block mor = morPatch < 0.40 ? Blocks.ANDESITE : morPatch < 0.72 ? Blocks.TUFF : Blocks.GRAVEL;
                                chunk.setBlockState(bp, mor.defaultBlockState(), false);
                            }
                            bp.set(x, y0 + 1, z);
                            if (chunk.getBlockState(bp).isAir() && (gEff > 0.20 || edgeNoise > 0.45)) {
                                int layers = gEff > 0.30 ? 2 : 1;
                                chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), false);
                            }
                        } else {
                            Block midB = firn < 0.32 ? Blocks.PACKED_ICE : Blocks.SNOW_BLOCK;
                            chunk.setBlockState(bp, midB.defaultBlockState(), false);
                            bp.set(x, y0 + 1, z);
                            if (midB == Blocks.SNOW_BLOCK) {
                                if (chunk.getBlockState(bp).isAir()) {
                                    int layers = tLoc < -9.0 ? 2 : 1;
                                    chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), false);
                                }
                            } else if (chunk.getBlockState(bp).is(Blocks.SNOW)) {
                                chunk.setBlockState(bp, Blocks.AIR.defaultBlockState(), false);
                            }
                        }
                        continue;
                    }
                    double iceCore = (inCirqueGlacier && ci[0] < 0.58) || qIce16 >= 8.0 || concave >= 0.55 ? 1.0 : 0.4;
                    double wx = x + 9.0 * Relief.fbmPublic(seed ^ 0x61A35L, x, z, 28.0, 2, 0.5);
                    double wz = z + 9.0 * Relief.fbmPublic(seed ^ 0x61A37L, x, z, 28.0, 2, 0.5);
                    double crevRidge = 1.0 - Math.abs(Relief.fbmPublic(seed ^ 0x61A38L, wx * 0.7, wz * 1.1, 18.0, 2, 0.5));

                    Block iceB;
                    boolean allowSnow;
                    int layers = 1;
                    if (crevRidge > 0.90 || (iceCore > 0.75 && firn < 0.36)) {
                        iceB = Blocks.BLUE_ICE;
                        allowSnow = false;
                    } else if (crevRidge > 0.78 || firn < 0.46) {
                        iceB = Blocks.PACKED_ICE;
                        allowSnow = false;
                    } else {
                        iceB = Blocks.SNOW_BLOCK;
                        allowSnow = true;
                        layers = firn < 0.62 ? (tLoc < -9.0 ? 2 : 1) : (tLoc < -9.5 ? 3 : 2);
                    }
                    chunk.setBlockState(bp, iceB.defaultBlockState(), false);
                    for (int dy = 1; dy <= 2; dy++) {
                        bp.set(x, y0 - dy, z);
                        BlockState sub = chunk.getBlockState(bp);
                        if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, Blocks.PACKED_ICE.defaultBlockState(), false);
                        }
                    }
                    bp.set(x, y0 + 1, z);
                    if (allowSnow) {
                        if (chunk.getBlockState(bp).isAir()) {
                            chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), false);
                        }
                    } else if (chunk.getBlockState(bp).is(Blocks.SNOW)) {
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
        if (colHash01(seed, cx, cz, 0x21D6E0L) >= 0.34) return null;
        int lx = Math.min(11, Math.max(4, 4 + (int) (8 * colHash01(seed, cx, cz, 0x21D6E1L))));
        int lz = Math.min(11, Math.max(4, 4 + (int) (8 * colHash01(seed, cx, cz, 0x21D6E2L))));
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
                if (d2 <= 5.0 && colHash01(seed, px, pz, 0x21D6E4L) < 0.05) {
                    double ro = colHash01(seed, px, pz, 0x21D6E9L);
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
        int hChimney = 5 + (int) (5 * colHash01(seed, vx, vz, 0x21D6E5L));
        int topY = Math.min(54, yFloor + hChimney);
        int buttressTop = Math.min(topY - 2, yFloor + 2 + (int) (2 * colHash01(seed, vx, vz, 0x21D6E6L)));
        int[][] offs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int k = 0; k < 4; k++) {
            int sx = vx + offs[k][0], sz = vz + offs[k][1];
            int syF = floorH[lz + offs[k][1]][lx + offs[k][0]];
            int kTop = Math.min(buttressTop, syF + 2 + (colHash01(seed ^ k, sx, sz, 0x21D6E7L) < 0.5 ? 1 : 0));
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
        int rimPair = colHash01(seed, vx, vz, 0x21D6E8L) < 0.5 ? 0 : 2;
        placeVentWallRim(chunk, vx + offs[rimPair][0], topY, vz + offs[rimPair][1], true, bp);
        placeVentWallRim(chunk, vx + offs[rimPair + 1][0], topY, vz + offs[rimPair + 1][1], false, bp);

        // 1–2 根伴生小黑烟囱
        int nSat = 1 + (colHash01(seed, vx, vz, 0x21D6EAL) < 0.55 ? 1 : 0);
        int[][] satOffs = {{2, 2}, {-2, 2}, {2, -2}, {-2, -2}};
        int startIdx = (int) (4 * colHash01(seed, vx, vz, 0x21D6EBL)) & 3;
        for (int sIdx = 0; sIdx < nSat; sIdx++) {
            int[] so = satOffs[(startIdx + sIdx * 2) & 3];
            int slx = Math.min(13, Math.max(2, lx + so[0]));
            int slz = Math.min(13, Math.max(2, lz + so[1]));
            int svx = x0 + slx, svz = z0 + slz;
            int syF = floorH[slz][slx];
            if (syF >= 40) continue;
            int sh = 2 + (int) (3 * colHash01(seed ^ sIdx, svx, svz, 0x21D6ECL));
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
                if (sIdx == 0 && colHash01(seed, svx, svz, 0x21D6EDL) < 0.55) {
                    chunk.setBlockState(bp, Blocks.MAGMA_BLOCK.defaultBlockState(), false);
                } else {
                    chunk.setBlockState(bp, Blocks.BLACKSTONE_WALL.defaultBlockState().setValue(WallBlock.WATERLOGGED, true), false);
                }
            }
        }
    }

    private static void activateHydrothermalBubbles(WorldGenLevel level, ChunkAccess chunk,
                                                    int x0, int z0, BlockPos.MutableBlockPos bp) {
        long seed = MacroClimate.seed();
        int[] loc = ridgeVentLocalOffset(seed, x0, z0);
        if (loc == null) return;
        int lx0 = loc[0], lz0 = loc[1];
        int minLx = Math.max(0, lx0 - 3), maxLx = Math.min(15, lx0 + 3);
        int minLz = Math.max(0, lz0 - 3), maxLz = Math.min(15, lz0 + 3);
        for (int lz = minLz; lz <= maxLz; lz++) {
            for (int lx = minLx; lx <= maxLx; lx++) {
                int vx = x0 + lx, vz = z0 + lz;
                int ySurf = resolveOceanFloorY(chunk, lx, lz, vx, vz, bp);
                for (int y = Math.min(55, ySurf + 12); y >= Math.max(chunk.getMinBuildHeight(), ySurf - 2); y--) {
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

    /** 解析穿透极地海冰/积雪覆层的真实海底固体顶 y（海冰抬高 {@code OCEAN_FLOOR_WG} 时回退宏观终面）。 */
    private static int resolveOceanFloorY(ChunkAccess chunk, int lx, int lz, int x, int z, BlockPos.MutableBlockPos bp) {
        int y = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
        if (y >= 62) {
            BlockState st = chunk.getBlockState(bp.set(x, y, z));
            if ((st.is(Blocks.ICE) || st.is(Blocks.PACKED_ICE) || st.is(Blocks.BLUE_ICE)
                    || st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.SNOW))
                    && MacroTerrain.height(x, z) < 62.5) {
                double fh = MacroErosion.finalHeight(x, z);
                if (fh < 62.0) {
                    return Math.min(60, (int) Math.ceil(fh) - 1);
                }
            }
        }
        return y;
    }

    private static boolean isNaturalSoilOrSand(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
            || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.PODZOL) || st.is(Blocks.SAND)
            || st.is(Blocks.RED_SAND) || st.is(Blocks.GRAVEL) || st.is(Blocks.MUD)
            || st.is(Blocks.CLAY) || st.is(Blocks.MYCELIUM);
    }

    private static int borderSafeFloorSlope(int[][] floorH, int x0, int z0, int lx, int lz, int y0) {
        int x = x0 + lx, z = z0 + lz;
        int xL = lx > 0 ? floorH[lz][lx - 1] : (int) Math.ceil(MacroErosion.finalHeight(x - 1, z)) - 1;
        int xR = lx < 15 ? floorH[lz][lx + 1] : (int) Math.ceil(MacroErosion.finalHeight(x + 1, z)) - 1;
        int zD = lz > 0 ? floorH[lz - 1][lx] : (int) Math.ceil(MacroErosion.finalHeight(x, z - 1)) - 1;
        int zU = lz < 15 ? floorH[lz + 1][lx] : (int) Math.ceil(MacroErosion.finalHeight(x, z + 1)) - 1;
        return Math.max(Math.max(Math.abs(y0 - xL), Math.abs(y0 - xR)),
                        Math.max(Math.abs(y0 - zD), Math.abs(y0 - zU)));
    }

    /** 冲积扇（扇顶粗砾→扇中卵石粗土）与三角洲泛滥平原（水道/低洼分选泥沙黏土）克制表层分选。 */
    private static void alluvialAndDeltaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                                int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                                boolean hasSubSea) {
        if (maxFloor < 62 && !hasSubSea) return;
        double[] cFan = MacroErosion.alluvialFanInfo(x0 + 8.0, z0 + 8.0);
        double cDu = MacroErosion.deltaU(x0 + 8.0, z0 + 8.0);
        if (cFan == null && cDu > 1.45
                && MacroErosion.lacustrineDeltaInfo(x0 + 8.0, z0 + 8.0) == null
                && MacroErosion.lacustrineDeltaInfo(x0, z0) == null
                && MacroErosion.lacustrineDeltaInfo(x0 + 15.0, z0 + 15.0) == null) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = floorH[lz][lx];
                int x = x0 + lx;
                if (y0 < 62 && (!hasSubSea || !chunk.getBlockState(bp.set(x, y0 + 1, z)).getFluidState().isEmpty())) continue;
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                if (borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0) > 2) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!isNaturalSoilOrSand(cur)) continue;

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
                        double w = 1.0 - sstep01((u - 0.35) / 0.50);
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
                    double w = 1.0 - sstep01((du - 0.15) / 0.90);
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
                    double lw = 1.0 - sstep01((ld[0] - 0.18) / 0.97);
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

    private static boolean hasLakeShoreHint(int x, int z, int y0) {
        return MacroHydro.lakeShoreContext(x, z, y0 + 0.5) != null
            || MacroErosion.pondShoreContext(x, z) != null;
    }

    private static boolean isShoreReplaceable(BlockState st) {
        return isNaturalSoilOrSand(st) || isBadlandsBlock(st)
            || st.is(Blocks.STONE) || st.is(Blocks.DEEPSLATE)
            || st.is(Blocks.ANDESITE) || st.is(Blocks.TUFF) || st.is(Blocks.SANDSTONE);
    }

    /** 五类湖岸表层物理分异：退缩咸水蒸发岩带 / 基岩断崖 / 冰砾石滩 / 泥沙芦苇沼 / 沙质湖滩（含 5 点区块级极速早退）。 */
    private static void lakeShoreSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                         int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                         boolean hasSubSea) {
        if (maxFloor < 60 && !hasSubSea) return;
        if (!hasLakeShoreHint(x0 + 8, z0 + 8, floorH[8][8])
                && !hasLakeShoreHint(x0, z0, floorH[0][0])
                && !hasLakeShoreHint(x0 + 15, z0, floorH[0][15])
                && !hasLakeShoreHint(x0, z0 + 15, floorH[15][0])
                && !hasLakeShoreHint(x0 + 15, z0 + 15, floorH[15][15])) {
            return;
        }
        long seed = MacroClimate.seed();
        double[] wb = new double[6];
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

                double above = y0 - eqLv;
                double maxAbove = shrinking ? Math.min(6.5, Math.max(4.5, paleoFill - eqLv)) : 6.5;
                if (above < -1.2 || above > maxAbove) continue;

                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!isShoreReplaceable(cur)) continue;

                int slope = borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0);
                double n1 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E1L, x, z, 15.0, 2, 0.5);
                double n2 = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A09E2L, x, z, 7.0, 2, 0.5);
                double noise = 0.68 * n1 + 0.32 * n2;

                boolean isGlacial = isMacro ? (gen == MacroHydro.LAKE_GENESIS_GLACIAL) : (gen == 3 || gen == 4);
                boolean isRift = isMacro ? (gen == MacroHydro.LAKE_GENESIS_TECTONIC_RIFT) : (gen == 1);
                boolean isRiftOrCrater = isMacro
                    ? (gen == MacroHydro.LAKE_GENESIS_TECTONIC_RIFT)
                    : (gen == 1);
                boolean isKarst = !isMacro && gen == 2;
                boolean isThermokarst = !isMacro && gen == 5;
                boolean isAlluvialOrStd = isMacro
                    ? (gen == MacroHydro.LAKE_GENESIS_ALLUVIAL || gen == MacroHydro.LAKE_GENESIS_STANDARD)
                    : (gen == 0);

                // 1) 基岩陡岸 / 裂谷断崖 / 喀斯特灰岩峭岸（Wave 4E Branch 5：前置优先于退缩盐滩，陡坡一律露基岩）
                if (slope >= 3 || ((isRiftOrCrater || isKarst) && slope >= 2)) {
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

                // 2) 退缩咸水湖蒸发岩盐滩（Wave 4E Branch 5 + Wave 4F Branch 3：坡度<=2 + 严格暖干热力学/地球化学门控
                //    AI < 0.28 + T >= 2..6 °C + PET >= 650..900 mm/yr，杜绝极地 -19 °C 冻湖与半湿润草原湖出现白盐壳）
                if (shrinking && above >= -0.5 && slope <= 2) {
                    double shoreTemp = MacroClimate.temperatureAtHeight(x, z, y0);
                    MacroClimate.waterBalanceMmInto(x, z, y0, wb);
                    double petMm = wb[1];
                    double ai = wb[0] / Math.max(15.0, petMm);
                    double aiT = Math.max(0.0, Math.min(1.0, (0.28 - ai) / 0.16));
                    double tempT = Math.max(0.0, Math.min(1.0, (shoreTemp - 2.0) / 4.0));
                    double petT = Math.max(0.0, Math.min(1.0, (petMm - 650.0) / 250.0));
                    double evapW = (aiT * aiT * (3.0 - 2.0 * aiT))
                        * (tempT * tempT * (3.0 - 2.0 * tempT))
                        * (petT * petT * (3.0 - 2.0 * petT));
                    double capH = Math.min(4.0, Math.max(0.0, paleoFill - eqLv)) * evapW;
                    double outerEdge = capH + 0.75 * (noise - 0.5);
                    if (evapW > 0.05 && above <= outerEdge) {
                        double innerLim = 1.8 * evapW + 0.45 * (noise - 0.5);
                        if (above <= innerLim && slope <= 1) {
                            // 紧岸毛细卤水结晶盐壳：纯天然矿物 CALCITE（主盐壳）+ CLAY（浅灰湿盐泥）+ SAND
                            double crustN = noise + 0.12 * (above / Math.max(0.5, innerLim));
                            Block b = crustN < 0.64 ? Blocks.CALCITE
                                : crustN < 0.86 ? Blocks.CLAY
                                : Blocks.SAND;
                            chunk.setBlockState(bp, b.defaultBlockState(), false);
                            continue;
                        }
                        double outFrac = Math.max(0.0, Math.min(1.0, (above - innerLim) / Math.max(0.6, capH - innerLim)));
                        // 外缘按噪声平滑退隐融入周边荒漠/草原地表
                        if (noise > outFrac * 0.72) {
                            Block b = outFrac < 0.35
                                ? (noise < 0.45 ? Blocks.CLAY : (noise < 0.78 ? Blocks.SAND : Blocks.CALCITE))
                                : (noise < 0.52 ? Blocks.SAND : Blocks.PACKED_MUD);
                            chunk.setBlockState(bp, b.defaultBlockState(), false);
                            continue;
                        }
                    }
                }

                // 2b) 喀斯特缓岸碳酸盐岩滩
                if (isKarst && slope <= 2 && above <= 2.4) {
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
                if (isThermokarst && slope <= 2 && above <= 2.2) {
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

                double temp = MacroClimate.temperatureAtHeight(x, z, y0);
                // 3) 冷区 / 冰川 / 砾石滩岸
                if (slope <= 2 && above <= 2.6 && (temp < 7.5 || isGlacial || slope == 2)) {
                    if (noise < 0.52) {
                        chunk.setBlockState(bp, Blocks.GRAVEL.defaultBlockState(), false);
                    } else if (noise < 0.76) {
                        chunk.setBlockState(bp, Blocks.COBBLESTONE.defaultBlockState(), false);
                    } else if (noise < 0.90) {
                        chunk.setBlockState(bp, Blocks.COARSE_DIRT.defaultBlockState(), false);
                    }
                    continue;
                }

                double precip = MacroClimate.precipitation(x, z);
                // 4) 湿润冲积泥沼苇岸
                if (slope <= 1 && above <= 1.8 && precip >= 0.42 && temp >= 2.0 && isAlluvialOrStd) {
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

                // 5) 沙质湖滩
                if (slope <= 1 && above <= 2.2) {
                    if (noise < 0.62) {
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
                if (!isShoreReplaceable(cur)) continue;
                double t = 0.5 + 0.34 * Relief.fbmPublic(seed ^ 0x91ED2L, x, z, 18.0, 2, 0.5)
                    + 0.16 * Relief.fbmPublic(seed ^ 0x91ED3L, x, z, 8.0, 2, 0.5);
                Block till = t < 0.28 ? Blocks.GRAVEL
                    : t < 0.48 ? Blocks.COBBLESTONE
                    : t < 0.70 ? Blocks.ANDESITE
                    : t < 0.86 ? Blocks.TUFF
                    : Blocks.COARSE_DIRT;
                chunk.setBlockState(bp, till.defaultBlockState(), false);
            }
        }
    }

    /** 0.5.0 山前泉眼绿洲与岩溶接触泉地表介质分选涂装（含 5 点极速早退）。 */
    private static void piedmontSpringSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                              int[][] floorH, int minFloor, int maxFloor,
                                              int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 63 || minFloor > 182) return;
        if (MacroErosion.piedmontSpringInfo(x0 + 8.0, z0 + 8.0) == null
                && MacroErosion.piedmontSpringInfo(x0, z0) == null
                && MacroErosion.piedmontSpringInfo(x0 + 15.0, z0) == null
                && MacroErosion.piedmontSpringInfo(x0, z0 + 15.0) == null
                && MacroErosion.piedmontSpringInfo(x0 + 15.0, z0 + 15.0) == null) {
            return;
        }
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
                if (!isShoreReplaceable(cur)) continue;

                boolean fanToe = (int) si[0] == PiedmontSprings.KIND_FAN_TOE;
                double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x594E51L, x, z, 11.0, 2, 0.5);
                if (waterTop[lz][lx] != WaterFill.NONE && (si[1] > 0.05 || si[2] > 0.05)) {
                    Block bed = fanToe
                        ? (n < 0.48 ? Blocks.SAND : (n < 0.80 ? Blocks.CLAY : Blocks.GRAVEL))
                        : (n < 0.44 ? Blocks.CALCITE : (n < 0.78 ? Blocks.GRAVEL : Blocks.COBBLESTONE));
                    chunk.setBlockState(bp, bed.defaultBlockState(), false);
                    continue;
                }
                if (waterTop[lz][lx] == WaterFill.NONE && si[3] > 0.15) {
                    if (borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0) > 2) continue;
                    if (fanToe) {
                        if (si[3] + 0.25 * (n - 0.5) > 0.22) {
                            Block b = n < 0.52 ? Blocks.GRASS_BLOCK
                                : n < 0.72 ? Blocks.MOSS_BLOCK
                                : n < 0.88 ? Blocks.MUD : Blocks.COARSE_DIRT;
                            chunk.setBlockState(bp, b.defaultBlockState(), false);
                        }
                    } else {
                        Block b = n < 0.34 ? Blocks.CALCITE
                            : n < 0.62 ? Blocks.MOSS_BLOCK
                            : n < 0.84 ? Blocks.MOSSY_COBBLESTONE : Blocks.GRAVEL;
                        chunk.setBlockState(bp, b.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    private static boolean isBadlandsBlock(BlockState st) {
        return st.is(Blocks.RED_SAND) || st.is(Blocks.TERRACOTTA) || st.is(Blocks.WHITE_TERRACOTTA)
            || st.is(Blocks.ORANGE_TERRACOTTA) || st.is(Blocks.YELLOW_TERRACOTTA)
            || st.is(Blocks.BROWN_TERRACOTTA) || st.is(Blocks.RED_TERRACOTTA)
            || st.is(Blocks.LIGHT_GRAY_TERRACOTTA);
    }

    /** Sand↔Grass、Badlands↔Grass/Sand、Snow↔Grass、Ice/Snow↔Barrens 的 3–5 格干燥缓坡边界跨区块 24×24 羽化（带极速同质区块早退）。 */
    private static void biomeHardBorderFeather(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                               int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                               boolean hasSubSea) {
        if (maxFloor < 62 && !hasSubSea) return;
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
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                byte f = 0;
                if (st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.POWDER_SNOW)) {
                    f = 4;
                } else if (st.is(Blocks.PACKED_ICE) || st.is(Blocks.BLUE_ICE) || st.is(Blocks.ICE)) {
                    f = 6;
                } else if (st.is(Blocks.SAND)) {
                    f = 2;
                } else if (isBadlandsBlock(st)) {
                    f = 3;
                } else if (st.is(Blocks.GRASS_BLOCK)) {
                    bp.set(x, y0 + 1, z);
                    BlockState up = chunk.getBlockState(bp);
                    if (up.isAir()) {
                        f = 1;
                    }
                } else if ((st.is(Blocks.STONE) || st.is(Blocks.ANDESITE) || st.is(Blocks.TUFF)
                        || st.is(Blocks.GRAVEL) || st.is(Blocks.COARSE_DIRT))
                        && (y0 >= 115 || MacroClimate.temperature(x, z) < -1.5)) {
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
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 0);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 23);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 0, r);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 23, r);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 3);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, r, 20);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 3, r);
                famMask |= 1 << haloFamAt(fam, haloH, x0, z0, 20, r);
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
        if (!pairGrassSand && !pairGrassBad && !pairSandBad && !pairGrassSnow && !pairIceBarrens && !pairSnowBarrens) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                byte f = fam[lz + 4][lx + 4];
                if (f == 0) continue;
                int compMask = switch (f) {
                    case 1 -> (1 << 2) | (1 << 3) | (1 << 4);
                    case 2 -> (1 << 1) | (1 << 3);
                    case 3 -> (1 << 1) | (1 << 2);
                    case 4 -> (1 << 1) | (1 << 5);
                    case 5 -> (1 << 4) | (1 << 6);
                    case 6 -> (1 << 5);
                    default -> 0;
                };
                if ((famMask & compMask) == 0) continue;

                int y0 = floorH[lz][lx];
                if (borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0) > 2) continue;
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
                        byte nf = haloFamAt(fam, haloH, x0, z0, nx, nz);
                        if (nf == 0 || (compMask & (1 << nf)) == 0) continue;
                        if (Math.abs(haloH[nz][nx] - y0) <= 2) {
                            bestD2 = d2;
                            nearFam = nf;
                        }
                    }
                }
                if (nearFam == 0) continue;

                double d = Math.sqrt(bestD2);
                double w = 0.62 * (1.0 - sstep01((d - 0.8) / 3.8));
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

    private static byte haloFamAt(byte[][] fam, int[][] haloH, int x0, int z0, int hx, int hz) {
        byte cached = fam[hz][hx];
        if (cached >= 0) return cached;
        int x = x0 + hx - 4, z = z0 + hz - 4;
        int y0 = (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1;
        haloH[hz][hx] = y0;
        byte f = WaterFill.predictHaloFamily(x, z, y0);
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
                    boolean badlands = isBadlandsBlock(cur) || Relief.badlands(x, z) > 0.35;
                    double pEnv = MacroClimate.precipitation(x, z);
                    double tEnv = MacroClimate.temperature(x, z);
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
                        if (badlands && isNaturalSoilOrSand(cur)) {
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
     * Phase 1.4：发源地微装饰（覆写 [0..15]×[0..15]，水邻域判读跨区块无缝衔接）。
     */
    private static void decorateHeadwaters(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                           BlockPos.MutableBlockPos bp) {
        var heads = Drainage.styledHeadwatersNear(x0, z0, x0 + 15.0, z0 + 15.0, 20.0);
        if (heads.isEmpty()) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                if (WaterFill.top(x, z) != WaterFill.NONE) continue;

                double[] hw = nearestStyledHeadwater(heads, x, z);
                if (hw == null) continue;
                int kind = (int) hw[5];
                double poolR = hw[6];
                double rx = x - hw[0], rz = z - hw[1];
                double d = Math.hypot(rx, rz);
                if (d > poolR + 5.8) continue;

                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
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

                double r1 = colHash01(seed, x, z, 0x4EAD11L);
                double r2 = colHash01(seed, x, z, 0x4EAD12L);
                boolean solidBoulderBase = !baseSt.is(Blocks.SNOW) && !baseSt.is(Blocks.POWDER_SNOW)
                    && !baseSt.is(BlockTags.LEAVES) && !baseSt.is(BlockTags.LOGS)
                    && baseSt.isFaceSturdy(chunk, bp, Direction.UP);

                if (kind == Drainage.HEAD_KARST_CAVE) {
                    if (solidBoulderBase && d >= poolR + 0.8 && d <= poolR + 5.2 && y0 <= yCeil + 4 && r1 < 0.048
                            && noAdjacentWater(chunk, bp, x, z, y0)) {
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
                            && noAdjacentWater(chunk, bp, x, z, y0)) {
                        Block b = r2 < 0.5 ? Blocks.ANDESITE : Blocks.MOSSY_COBBLESTONE;
                        chunk.setBlockState(bp.set(x, y0 + 1, z), b.defaultBlockState(), false);
                    }
                } else if (kind == Drainage.HEAD_SPRING) {
                    double[] lc = new double[5];
                    MacroClimate.localClimateAt(x, z, y0, lc);
                    boolean dryOrBad = isBadlandsBlock(baseSt) || base == Blocks.SAND || lc[1] < 0.26;
                    if (dryOrBad) {
                        if (d >= poolR + 0.6 && d <= poolR + 4.4 && y0 <= yCeil + 3 && r1 < 0.032
                                && (base == Blocks.SAND || base == Blocks.RED_SAND || base == Blocks.COARSE_DIRT)
                                && noAdjacentWater(chunk, bp, x, z, y0)) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.DEAD_BUSH.defaultBlockState(), false);
                        }
                    } else if (solidBoulderBase && d >= poolR + 0.6 && d <= poolR + 4.8 && y0 <= yCeil + 4 && r1 < 0.062
                            && noAdjacentWater(chunk, bp, x, z, y0)) {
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
                    // 水边芦苇（SUAGR_CANE 需要下层同高 y0 四邻有真水且基座为合法土/泥/沙）
                    if (hasSameLevelWaterNeighbor(level, chunk, bp, x0, z0, x, z, y0) && isReedBase(base) && r1 < 0.24) {
                        int ch = r2 < 0.45 ? 2 : 3;
                        boolean clear = true;
                        for (int dy = 1; dy <= ch; dy++) {
                            if (!chunk.getBlockState(bp.set(x, y0 + dy, z)).isAir()) {
                                clear = false;
                                break;
                            }
                        }
                        if (clear) {
                            for (int dy = 1; dy <= ch; dy++) {
                                chunk.setBlockState(bp.set(x, y0 + dy, z), Blocks.SUGAR_CANE.defaultBlockState(), false);
                            }
                            continue;
                        }
                    }
                    // 湿地倒木（安全局限 lx,lz in [2..13] 内，三格同高无水方才放置）
                    if (lx >= 2 && lx <= 13 && lz >= 2 && lz <= 13 && d >= poolR + 0.5 && d <= poolR + 4.5
                            && r1 < 0.014 && tryPlaceFallenMarshLog(chunk, bp, x0, z0, x, z, y0, seed, r2)) {
                        continue;
                    }
                    if (r1 < 0.15 && isHeadSoilOrMoss(base)) {
                        Block veg = r2 < 0.45 ? Blocks.FERN : (r2 < 0.75 ? Blocks.SHORT_GRASS : Blocks.MOSS_CARPET);
                        chunk.setBlockState(bp.set(x, y0 + 1, z), veg.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    /** 0.5.0 山前泉眼绿洲水边芦苇/草本/棕榈与岩溶接触泉苔藓蕨类微装饰（5 点极速早退）。 */
    private static void decoratePiedmontSprings(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                                BlockPos.MutableBlockPos bp) {
        if (MacroErosion.piedmontSpringInfo(x0 + 8.0, z0 + 8.0) == null
                && MacroErosion.piedmontSpringInfo(x0, z0) == null
                && MacroErosion.piedmontSpringInfo(x0 + 15.0, z0) == null
                && MacroErosion.piedmontSpringInfo(x0, z0 + 15.0) == null
                && MacroErosion.piedmontSpringInfo(x0 + 15.0, z0 + 15.0) == null) {
            return;
        }
        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] si = MacroErosion.piedmontSpringInfo(x, z);
                if (si == null) continue;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 58 || y0 > 182) continue;

                boolean fanToe = (int) si[0] == PiedmontSprings.KIND_FAN_TOE;
                double r1 = colHash01(seed, x, z, 0x594D1L);
                double r2 = colHash01(seed, x, z, 0x594D2L);

                if (chunk.getBlockState(bp.set(x, y0 + 1, z)).is(Blocks.WATER)) {
                    // 泉池水下海草与静水睡莲已统一交由 WegenerAquaticFloraDecorator 团簇生成
                    continue;
                }

                if (WaterFill.top(x, z) != WaterFill.NONE || si[3] <= 0.15) continue;
                if (!chunk.getBlockState(bp.set(x, y0 + 1, z)).isAir()) continue;
                Block base = chunk.getBlockState(bp.set(x, y0, z)).getBlock();

                if (fanToe) {
                    if (hasSameLevelWaterNeighbor(level, chunk, bp, x0, z0, x, z, y0) && isReedBase(base) && r1 < 0.20) {
                        int ch = r2 < 0.45 ? 2 : 3;
                        boolean clear = true;
                        for (int dy = 1; dy <= ch; dy++) {
                            if (!chunk.getBlockState(bp.set(x, y0 + dy, z)).isAir()) {
                                clear = false;
                                break;
                            }
                        }
                        if (clear) {
                            for (int dy = 1; dy <= ch; dy++) {
                                chunk.setBlockState(bp.set(x, y0 + dy, z), Blocks.SUGAR_CANE.defaultBlockState(), false);
                            }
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

        int cx = x0 >> 4, cz = z0 >> 4;
        for (int p = 0; p < 2; p++) {
            if (colHash01(seed, cx, cz, 0x5947E1L + p) >= 0.55) continue;
            int lx = 4 + (p * 4) + (int) (4 * colHash01(seed, cx, cz, 0x5947E3L + p));
            int lz = 4 + (int) (8 * colHash01(seed, cx, cz, 0x5947E5L + p));
            lx = Math.min(11, Math.max(4, lx));
            lz = Math.min(11, Math.max(4, lz));
            int px = x0 + lx, pz = z0 + lz;
            double[] si = MacroErosion.piedmontSpringInfo(px, pz);
            if (si == null || (int) si[0] != PiedmontSprings.KIND_FAN_TOE || si[3] <= 0.25) continue;
            if (WaterFill.top(px, pz) != WaterFill.NONE) continue;
            int py = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
            if (py < 64 || py > 160) continue;
            BlockState base = chunk.getBlockState(bp.set(px, py, pz));
            if (base.is(Blocks.GRASS_BLOCK) || base.is(Blocks.MOSS_BLOCK) || base.is(Blocks.DIRT)) {
                placeAtollPalmTree(chunk, x0, z0, px, py, pz, seed ^ (p * 59L + 0x594L), bp);
            }
        }
    }

    /**
     * Shields 切应力门槛河缘岩砾簇：沿较陡河段（{@code segSlope >= 0.012}）或硬岩河谷（{@code rockHard >= 0.45}），
     * 按局地岩性（{@code Geology.at}）仅在浅滩岸缘（{@code dist ∈ [0.72*ww, ww+3.5]}，{@code ww >= 4.0}）成小簇散置 1–2 格圆润河砾，
     * 严禁侵占中央通航深泓（{@code dist < 0.65*ww}）或阻塞行船通道。
     */
    private static void decorateRiverMarginBoulders(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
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
            double[] ctx = MacroHydro.riverMicroContext(x0 + p[0], z0 + p[1]);
            if (ctx != null && ctx.length >= 7 && ctx[1] >= 4.0 && (ctx[4] >= 0.012 || ctx[5] >= 0.45)) {
                hasSteepOrHardReach = true;
                break;
            }
        }
        if (!hasSteepOrHardReach) return;

        long seed = MacroClimate.seed();
        int maxBuildY = chunk.getMaxBuildHeight();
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

                double slopeW = sstep01((segSlope - 0.010) / 0.025);
                double hardW = sstep01((rockHard - 0.42) / 0.35);
                double w = Math.max(slopeW, 0.80 * hardW);
                if (w <= 0.05) continue;

                double clump = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB01D01L, x, z, 14.0, 2, 0.5);
                if (clump <= 0.52) continue;
                if (colHash01(seed, x, z, 0xB01D02L) >= 0.036 * w * ((clump - 0.50) / 0.50)) continue;

                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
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
                    // 湿浅缘再加宽通航护道并限浅水（<=2 格），绝不阻挡行船
                    if (dist < 0.78 * ww) continue;
                    BlockState up2 = chunk.getBlockState(bp.set(x, y0 + 2, z));
                    if (!up2.isAir() && !(up2.is(Blocks.WATER) && y0 + 3 < maxBuildY
                            && chunk.getBlockState(bp.set(x, y0 + 3, z)).isAir())) {
                        continue;
                    }
                }

                double[] g = Geology.at(x, z);
                double tLoc = MacroClimate.temperatureAtHeight(x, z, y0);
                double pLoc = MacroClimate.precipitation(x, z);
                Block boulder = riverBoulderBlock(seed, x, z, g, tLoc, pLoc, y0 <= lvI + 1);
                chunk.setBlockState(bp.set(x, y0 + 1, z), boulder.defaultBlockState(), false);

                if (!isWet && dist >= ww + 0.5 && colHash01(seed, x, z, 0xB01D04L) < 0.28) {
                    bp.set(x, y0 + 2, z);
                    if (chunk.getBlockState(bp).isAir()) {
                        Block cap = riverBoulderBlock(seed ^ 0x17L, x, z, g, tLoc, pLoc, false);
                        chunk.setBlockState(bp, cap.defaultBlockState(), false);
                    }
                }

                // 55% 概率沿岸缘伴生 1 格相邻卵石形成自然小岩簇（同样严守岸缘与通航护道）
                if (colHash01(seed, x, z, 0xB01D05L) < 0.55) {
                    int di = (int) (4 * colHash01(seed, x, z, 0xB01D06L)) & 3;
                    int nx = x + dirs4[di][0], nz = z + dirs4[di][1];
                    int nlx = nx - x0, nlz = nz - z0;
                    if (nlx >= 1 && nlx <= 14 && nlz >= 1 && nlz <= 14) {
                        double[] nRmc = MacroHydro.riverMicroContext(nx, nz);
                        if (nRmc != null && nRmc.length >= 7 && nRmc[1] >= 4.0
                                && nRmc[0] >= 0.72 * nRmc[1] && nRmc[0] <= nRmc[1] + 3.5
                                && nRmc[6] <= 0.25 && !WegenerChunkGenerator.isFallLip(nx, nz)) {
                            int ny0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, nlx, nlz);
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
                                        Block sat = riverBoulderBlock(seed ^ 0x31L, nx, nz, g, tLoc, pLoc, ny0 <= lvI + 1);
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
        double r = colHash01(seed, x, z, 0xB01D03L);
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

    private static boolean noAdjacentWater(ChunkAccess chunk, BlockPos.MutableBlockPos bp, int x, int z, int y0) {
        return WaterFill.top(x + 1, z) == WaterFill.NONE
            && WaterFill.top(x - 1, z) == WaterFill.NONE
            && WaterFill.top(x, z + 1) == WaterFill.NONE
            && WaterFill.top(x, z - 1) == WaterFill.NONE;
    }

    private static boolean hasSameLevelWaterNeighbor(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                                     int x0, int z0, int x, int z, int y0) {
        return isSameLevelWaterAt(level, chunk, bp, x0, z0, x + 1, y0, z)
            || isSameLevelWaterAt(level, chunk, bp, x0, z0, x - 1, y0, z)
            || isSameLevelWaterAt(level, chunk, bp, x0, z0, x, y0, z + 1)
            || isSameLevelWaterAt(level, chunk, bp, x0, z0, x, y0, z - 1);
    }

    private static boolean isSameLevelWaterAt(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                              int x0, int z0, int x, int y0, int z) {
        if (WaterFill.top(x, z) < y0) return false;
        bp.set(x, y0, z);
        boolean inChunk = x >= x0 && x < x0 + 16 && z >= z0 && z < z0 + 16;
        return (inChunk ? chunk.getBlockState(bp) : level.getBlockState(bp)).getFluidState().is(FluidTags.WATER);
    }

    private static boolean isHeadSoilOrMoss(Block b) {
        return b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.COARSE_DIRT
            || b == Blocks.MUD || b == Blocks.MOSS_BLOCK || b == Blocks.PODZOL;
    }

    private static boolean isReedBase(Block b) {
        return b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.COARSE_DIRT
            || b == Blocks.MUD || b == Blocks.MOSS_BLOCK || b == Blocks.SAND || b == Blocks.RED_SAND;
    }

    private static boolean tryPlaceFallenMarshLog(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                                  int x0, int z0, int x, int z, int y0, long seed, double r2) {
        boolean xAxis = r2 < 0.5;
        int dx = xAxis ? 1 : 0, dz = xAxis ? 0 : 1;
        for (int k = -1; k <= 1; k++) {
            int nx = x + k * dx, nz = z + k * dz;
            int nlx = nx - x0, nlz = nz - z0;
            if (nlx < 1 || nlx > 14 || nlz < 1 || nlz > 14) return false;
            if (WaterFill.top(nx, nz) != WaterFill.NONE) return false;
            if (chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, nlx, nlz) != y0) return false;
            Block nb = chunk.getBlockState(bp.set(nx, y0, nz)).getBlock();
            if (!isHeadSoilOrMoss(nb)) return false;
            if (!chunk.getBlockState(bp.set(nx, y0 + 1, nz)).isAir()) return false;
            if (!chunk.getBlockState(bp.set(nx, y0 + 2, nz)).isAir()) return false;
        }
        Block logBlock = MacroClimate.temperature(x, z) < 10.0 ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG;
        Direction.Axis axis = xAxis ? Direction.Axis.X : Direction.Axis.Z;
        BlockState logSt = logBlock.defaultBlockState()
            .setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS, axis);
        for (int k = -1; k <= 1; k++) {
            int nx = x + k * dx, nz = z + k * dz;
            chunk.setBlockState(bp.set(nx, y0 + 1, nz), logSt, false);
            if (colHash01(seed, nx, nz, 0x4EAD51L) < 0.65) {
                chunk.setBlockState(bp.set(nx, y0 + 2, nz), Blocks.MOSS_CARPET.defaultBlockState(), false);
            }
        }
        return true;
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
                                               int[][] floorH, int[][] waterTop, boolean[][] lava) {
        if (!hasNearActiveVolcano(x0, z0)) return;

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
                int y0 = inChunk ? origH[lz][lx] : (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1;
                gridY[gz][gx] = y0;
                boolean wet = inChunk
                    ? (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]
                        || !chunk.getBlockState(bp.set(x, Math.min(maxBuildY - 1, y0 + 1), z)).getFluidState().isEmpty())
                    : (WaterFill.top(x, z) != WaterFill.NONE || WaterFill.lavaTop(x, z) != WaterFill.NONE);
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

    private static void clearLavaFlowOverhangs(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                               BlockPos.MutableBlockPos bp) {
        if (!hasNearActiveVolcano(x0, z0)) return;
        long seed = MacroClimate.seed();
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight();
        int[][] realLavaY = new int[20][20];
        boolean[][] hasWater = new boolean[20][20];

        for (int gz = 0; gz < 20; gz++) {
            int lz = gz - 2;
            int z = z0 + lz;
            for (int gx = 0; gx < 20; gx++) {
                int lx = gx - 2;
                int x = x0 + lx;
                realLavaY[gz][gx] = Integer.MIN_VALUE;
                boolean inChunk = lx >= 0 && lx < 16 && lz >= 0 && lz < 16;
                if (WaterFill.top(x, z) != WaterFill.NONE || WaterFill.lavaTop(x, z) != WaterFill.NONE) {
                    hasWater[gz][gx] = true;
                }
                if (VolcanicLavaFlows.sample(seed, x, z) == null) continue;
                int yEst = (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1;
                if (yEst < 65) continue;
                int lo = Math.max(minBuildY, yEst - 3);
                int hi = Math.min(maxBuildY - 1, yEst + 2);
                for (int y = hi; y >= lo; y--) {
                    bp.set(x, y, z);
                    BlockState st = inChunk ? chunk.getBlockState(bp) : level.getBlockState(bp);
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
                    if (chunk.getBlockState(bp.set(x, y, z)).getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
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
                    int nlx = lx + d[0], nlz = lz + d[1];
                    boolean inChunk = nlx >= 0 && nlx < 16 && nlz >= 0 && nlz < 16;
                    bp.set(nx, yLava, nz);
                    BlockState nb = inChunk ? chunk.getBlockState(bp) : level.getBlockState(bp);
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
                            int ulx = ux - x0, ulz = uz - z0;
                            boolean uIn = ulx >= 0 && ulx < 16 && ulz >= 0 && ulz < 16;
                            bp.set(ux, yLava, uz);
                            BlockState uSt = uIn ? chunk.getBlockState(bp) : level.getBlockState(bp);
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

    private static double sstep01(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double colHash01(long seed, long x, long z, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L + x * 0xBF58476D1CE4E5B9L + z * 0x94D049BB133111EBL;
        h ^= h >>> 30;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 27;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static void oceanLandformsSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                              int[][] floorH, int minFloor) {
        if (minFloor >= 61) return;
        boolean[] flags = OceanLandforms.chunkHasLandforms(x0, z0);
        boolean hasGuyot = flags[0], hasBlueHole = flags[1], hasColdSeep = flags[2];

        boolean[][] isKelpQ = null, isRidgeQ = null;
        boolean anyKelp = false, anyRidge = false;
        int minBuildY = chunk.getMinBuildHeight();
        int qSurfY = 60 >> 2;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                var bh = chunk.getNoiseBiome((x0 >> 2) + qx, qSurfY, (z0 >> 2) + qz);
                if (bh.is(K_KELP_FOREST_OCEAN)) {
                    if (isKelpQ == null) isKelpQ = new boolean[4][4];
                    isKelpQ[qz][qx] = true;
                    anyKelp = true;
                } else if (bh.is(K_HYDROTHERMAL_RIDGE_OCEAN)) {
                    if (isRidgeQ == null) isRidgeQ = new boolean[4][4];
                    isRidgeQ[qz][qx] = true;
                    anyRidge = true;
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
                            boolean soulVent = colHash01(seed, x, z, 0xC01D81L) < 0.045;
                            Block bed = soulVent ? Blocks.SOUL_SAND
                                : (n < 0.64 ? Blocks.BLACK_CONCRETE : Blocks.MUD);
                            chunk.setBlockState(bp, bed.defaultBlockState(), false);
                        } else if (cz == 2) {
                            chunk.setBlockState(bp, (n < 0.62 ? Blocks.CALCITE : Blocks.CLAY).defaultBlockState(), false);
                        } else {
                            Block rim = n < 0.40 ? Blocks.TUFF : (n < 0.76 ? Blocks.CALCITE : Blocks.DRIPSTONE_BLOCK);
                            chunk.setBlockState(bp, rim.defaultBlockState(), false);
                            if (lx >= 2 && lx <= 13 && lz >= 2 && lz <= 13
                                    && colHash01(seed, x, z, 0xC01D82L) < 0.018 && y0 + 3 <= 58) {
                                int ch = 2 + (colHash01(seed, x, z, 0xC01D83L) < 0.45 ? 1 : 0);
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
                if (anyKelp && isKelpQ[qz][qx] && y0 >= 22 && y0 <= 60) {
                    if (OceanLandforms.isKelpReefPatch(seed, x, z)) {
                        double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4E19F9L, x, z, 12.0, 2, 0.5);
                        double rPrism = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4E19FAL, x, z, 9.0, 2, 0.5);
                        Block reef = rPrism < 0.22 ? Blocks.PRISMARINE
                            : n < 0.42 ? Blocks.MOSSY_COBBLESTONE
                            : n < 0.75 ? Blocks.ANDESITE : Blocks.GRAVEL;
                        chunk.setBlockState(bp, reef.defaultBlockState(), false);
                    }
                } else if (anyRidge && isRidgeQ[qz][qx] && y0 < 46) {
                    double pr = OceanLandforms.pillowRidgeStrength(seed, x, z);
                    double rn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x9110A9L, x, z, 10.0, 2, 0.5);
                    double magmaSpawn = colHash01(seed, x, z, 0x9110AAL);
                    Block rb;
                    if (pr > 0.76 && borderSafeFloorSlope(floorH, x0, z0, lx, lz, y0) <= 1 && magmaSpawn < 0.035) {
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

    private static void decorateOceanLandforms(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                               BlockPos.MutableBlockPos bp) {
        int hMid = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 8, 8);
        int h00 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 0, 0);
        int h10 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 15, 0);
        int h01 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 0, 15);
        int h11 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 15, 15);
        int minCorner = Math.min(hMid, Math.min(Math.min(h00, h10), Math.min(h01, h11)));
        boolean[] flags = OceanLandforms.chunkHasLandforms(x0, z0);
        boolean hasGuyot = flags[0], hasBlueHole = flags[1], hasColdSeep = flags[2];

        boolean[][] isKelpQ = null, isRidgeQ = null;
        boolean anyKelp = false, anyRidge = false;
        int qSurfY = 60 >> 2;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                var bh = chunk.getNoiseBiome((x0 >> 2) + qx, qSurfY, (z0 >> 2) + qz);
                if (bh.is(K_KELP_FOREST_OCEAN)) {
                    if (isKelpQ == null) isKelpQ = new boolean[4][4];
                    isKelpQ[qz][qx] = true;
                    anyKelp = true;
                } else if (bh.is(K_HYDROTHERMAL_RIDGE_OCEAN)) {
                    if (isRidgeQ == null) isRidgeQ = new boolean[4][4];
                    isRidgeQ[qz][qx] = true;
                    anyRidge = true;
                }
            }
        }
        if (!hasGuyot && !hasBlueHole && !hasColdSeep && !anyKelp && !anyRidge) return;

        long seed = MacroClimate.seed();
        int minBuildY = chunk.getMinBuildHeight();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int qz = lz >> 2;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = resolveOceanFloorY(chunk, lx, lz, x, z, bp);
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
                            if (baseSturdy && (int) cs[0] >= 2 && colHash01(seed, x, z, 0xC01DC1L) < 0.045) {
                                int cnt = 1 + (int) (3 * colHash01(seed, x, z, 0xC01DC2L));
                                chunk.setBlockState(bp, Blocks.SEA_PICKLE.defaultBlockState()
                                    .setValue(SeaPickleBlock.PICKLES, cnt)
                                    .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                            } else if ((int) cs[0] == 3 && colHash01(seed, x, z, 0xC01DC3L) < 0.05) {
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
                        double r = colHash01(seed, x, z, 0xB10EC1L);
                        if (bz == 3 && baseSturdy && y0 <= 59 && y0 >= 48) {
                            if (r < 0.07) {
                                int cnt = 1 + (int) (2 * colHash01(seed, x, z, 0xB10EC2L));
                                chunk.setBlockState(bp, Blocks.SEA_PICKLE.defaultBlockState()
                                    .setValue(SeaPickleBlock.PICKLES, cnt)
                                    .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                            } else if (r < 0.14 && MacroClimate.temperatureAtHeight(x, z, 63.0) >= 18.0
                                    && CoastalDynamics.sedimentPlumeWeight(x, z) < 0.25) {
                                int sp = coralColonySpecies(seed, x, z);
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
                        double r = colHash01(seed, x, z, 0x6707C1L);
                        if (y0 >= 28) {
                            if (r < 0.06) {
                                int cnt = 1 + (int) (2 * colHash01(seed, x, z, 0x6707C2L));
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
                if (anyRidge && isRidgeQ[qz][qx] && baseB == Blocks.MAGMA_BLOCK) {
                    level.scheduleTick(new BlockPos(x, y0, z), Blocks.MAGMA_BLOCK, 1);
                    continue;
                }

                if (anyKelp && isKelpQ[qz][qx] && baseSturdy && y0 >= 24 && y0 <= 57) {
                    if (OceanLandforms.isKelpReefPatch(seed, x, z)) {
                        double r = colHash01(seed, x, z, 0x4E19FC1L);
                        if (r >= 0.24 && r < 0.29 && baseB != Blocks.GRAVEL) {
                            int cnt = 1 + (int) (2 * colHash01(seed, x, z, 0x4E19FC4L));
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
                if (!isNaturalSoilOrSand(cur) && !cur.is(Blocks.STONE)) continue;
                double pn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x9103EL, x, z, 20.0, 2, 0.5);
                Block b = pn < 0.48 ? Blocks.MUD : (pn < 0.78 ? Blocks.CLAY : Blocks.SAND);
                chunk.setBlockState(bp, b.defaultBlockState(), false);
            }
        }
    }
}
