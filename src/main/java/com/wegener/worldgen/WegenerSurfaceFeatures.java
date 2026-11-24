package com.wegener.worldgen;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.A3Dissection;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BaseCoralPlantTypeBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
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

    /** {@code buildSurface} 末尾、灌水之前执行的表层方块涂装（复用预采高度阵并含极速区块级早退）。 */
    public static void applyAll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                int[][] floorH, int minFloor, int maxFloor,
                                int[][] waterTop, boolean[][] lava) {
        if (maxFloor >= 64) {
            saltPlayaSurface(chunk, x0, z0, bp, floorH);
            aridHamadaSurface(chunk, x0, z0, bp, floorH, waterTop, lava);
            aridErgSurface(chunk, x0, z0, bp, floorH, waterTop, lava);
        }
        coralAtollSurface(chunk, x0, z0, bp, floorH, minFloor);
        alpineGlacierSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop);
        midOceanHydrothermalVents(chunk, x0, z0, bp, floorH, minFloor);
        alluvialAndDeltaSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava);
        biomeHardBorderFeather(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava);
        headwaterSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava);
        WegenerBiomeLandforms.applySurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
    }

    /** {@code applyBiomeDecoration} 末尾执行的生物微装饰与热液烟囱气泡柱激活（严格局限本区块内）。 */
    public static void postDecoration(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        decorateHamada(chunk, x0, z0, bp);
        decorateCoralAtoll(chunk, x0, z0, bp);
        decorateHeadwaters(chunk, x0, z0, bp);
        activateHydrothermalBubbles(level, chunk, x0, z0, bp);
        WegenerBiomeLandforms.postDecoration(level, chunk, bp);
    }

    private static void saltPlayaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp, int[][] floorH) {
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
                if (y0 < 64) continue;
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
                                          int[][] waterTop, boolean[][] lava) {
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
                if ((!lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE)
                        || MacroHydro.valleyNorm(x, z) < 1.25
                        || Drainage.creekSignedEdgeDistance(x, z) < 4.0) continue;
                if (MacroErosion.saltPlayaInfo(x, z) != null) continue;
                if (Relief.badlands(x, z) > 0.35 || Relief.tablelandGate(x, z) > 0.15) continue;

                int y0 = floorH[lz][lx];
                if (y0 <= 65) continue;
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                Block b = st.getBlock();
                if (b != Blocks.SAND && b != Blocks.RED_SAND && b != Blocks.GRASS_BLOCK && b != Blocks.DIRT) continue;

                double coastFade = sstep01((y0 - 65.5) / 5.5);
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
                    && (lava[lz][lx] || waterTop[lz][lx] == WaterFill.NONE)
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
                                       int[][] waterTop, boolean[][] lava) {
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
                if ((!lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE)
                        || MacroHydro.valleyNorm(x, z) < 1.25
                        || Drainage.creekSignedEdgeDistance(x, z) < 4.0) continue;
                if (MacroErosion.saltPlayaInfo(x, z) != null) continue;
                if (Relief.badlands(x, z) > 0.35 || Relief.tablelandGate(x, z) > 0.15) continue;

                int y0 = floorH[lz][lx];
                if (y0 <= 65) continue;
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
        for (int lz = 1; lz < 15; lz++) {
            int z = z0 + lz;
            for (int lx = 1; lx < 15; lx++) {
                int x = x0 + lx;
                double erg = Relief.aridErgFactor(x, z);
                if (erg < 0.0 || erg > 0.45) continue;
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
                if (colHash01(seed, x, z, 0x4A3ACL) < 0.020 * (0.4 + 1.2 * clump)) {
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
                    double reefPatch = Relief.fbmPublic(seed ^ 0xC02A1L, x, z, 13.0, 2, 0.5);
                    if (reefPatch > -0.05) {
                        int sp = coralColonySpecies(seed, x, z);
                        Block coral = coralBlockForSpecies(sp, y0 >= 62);
                        chunk.setBlockState(bp, coral.defaultBlockState(), false);
                    } else {
                        chunk.setBlockState(bp, Blocks.SAND.defaultBlockState(), false);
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
            if (chunk.getBlockState(bp).isAir() || chunk.getBlockState(bp).canBeReplaced()) {
                chunk.setBlockState(bp, log, false);
            }
        }
        int topY = rootY + h;
        bp.set(cx, topY + 1, cz);
        if (chunk.getBlockState(bp).isAir() || chunk.getBlockState(bp).canBeReplaced()) {
            chunk.setBlockState(bp, leaf, false);
        }
        for (int[] d : dirs) {
            for (int r = 1; r <= 3; r++) {
                int lx = cx + d[0] * r, lz = cz + d[1] * r;
                if (lx < x0 || lx > x0 + 15 || lz < z0 || lz > z0 + 15) break;
                int ly = r == 3 ? topY - 1 : topY;
                bp.set(lx, ly, lz);
                if (chunk.getBlockState(bp).isAir() || chunk.getBlockState(bp).canBeReplaced()) {
                    chunk.setBlockState(bp, leaf, false);
                }
            }
        }
    }

    private static void decorateCoralAtoll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        if (outsideWarmOceanChunk(x0, z0)) return;

        long seed = MacroClimate.seed();
        for (int lz = 1; lz < 15; lz++) {
            int z = z0 + lz;
            for (int lx = 1; lx < 15; lx++) {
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
                    Block sub = chunk.getBlockState(bp).getBlock();
                    if (sub == Blocks.SAND) {
                        if (colHash01(seed, x, z, 0xC02A4L) < 0.22) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.SEAGRASS.defaultBlockState(), false);
                        }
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
                        if (ay <= 61 && chunk.getBlockState(bp.set(ax, ay, z)).is(Blocks.WATER)) {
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
                } else if (zone == 3 && y0 >= 52 && y0 <= 60) {
                    bp.set(x, y0 + 1, z);
                    if (!chunk.getBlockState(bp).is(Blocks.WATER)) continue;
                    double meadow = Relief.fbmPublic(seed ^ 0xC02B3L, x, z, 18.0, 2, 0.5);
                    if (meadow <= 0.08) continue;
                    double roll = colHash01(seed, x, z, 0xC02B7L);
                    if (roll < 0.08 && y0 + 2 <= 61 && chunk.getBlockState(bp.set(x, y0 + 2, z)).is(Blocks.WATER)) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.TALL_SEAGRASS.defaultBlockState()
                            .setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.LOWER), false);
                        chunk.setBlockState(bp.set(x, y0 + 2, z), Blocks.TALL_SEAGRASS.defaultBlockState()
                            .setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.UPPER), false);
                    } else if (roll < 0.32) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.SEAGRASS.defaultBlockState(), false);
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
                                             int[][] h, int maxH, int[][] waterTop) {
        if (maxH < 148) return;

        double minT = Math.min(MacroClimate.temperature(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.temperature(x0, z0), MacroClimate.temperature(x0 + 15.0, z0)),
                     Math.min(MacroClimate.temperature(x0, z0 + 15.0), MacroClimate.temperature(x0 + 15.0, z0 + 15.0))));
        if (minT > -3.5) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = h[lz][lx];
                if (y0 < 148) continue;
                int x = x0 + lx;
                if (waterTop[lz][lx] != WaterFill.NONE) continue;
                if (MacroTerrain.inActiveVolcanoCore(x, z, 32.0)) continue;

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
                    double rw = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A32L, x, z, 12.0, 2, 0.5);
                    Block wall = rw < 0.45 ? Blocks.STONE : rw < 0.78 ? Blocks.ANDESITE : Blocks.TUFF;
                    chunk.setBlockState(bp, wall.defaultBlockState(), false);
                    continue;
                }

                // 山谷冰川与冰斗内干冰舌（粒雪 → 冰川浮雪 → 蓝冰裂缝三段流线分层）
                boolean inCirqueGlacier = ci != null && ci[0] < 0.90 && ci[1] <= 0.25 && slope < 1.15;
                boolean inValleyGlacier = y0 >= 152 && tLoc < -5.2 && pLoc >= 0.26 && slope < 1.10
                    && MacroHydro.valleyNorm(x, z) > 1.0
                    && Drainage.creekSignedEdgeDistance(x, z) > 1.5
                    && (A3Dissection.depth(x, z) >= 3.0 || concave >= 0.35);

                if (inCirqueGlacier || inValleyGlacier) {
                    double snoutMelt = (tLoc + 5.6) / 1.0;
                    double morPatch = Relief.fbmPublic(seed ^ 0x61A33L, x, z, 12.0, 2, 0.5);
                    if (!inCirqueGlacier && snoutMelt + 0.35 * morPatch > 0.65) {
                        double t = 0.5 + 0.45 * Relief.fbmPublic(seed ^ 0x61A34L, x, z, 10.0, 2, 0.5);
                        Block mor = t < 0.40 ? Blocks.ANDESITE : t < 0.72 ? Blocks.TUFF : Blocks.GRAVEL;
                        chunk.setBlockState(bp, mor.defaultBlockState(), false);
                        continue;
                    }
                    double iceCore = (inCirqueGlacier && ci[0] < 0.58) || concave >= 0.55 || A3Dissection.depth(x, z) >= 6.0 ? 1.0 : 0.4;
                    double wx = x + 9.0 * Relief.fbmPublic(seed ^ 0x61A35L, x, z, 28.0, 2, 0.5);
                    double wz = z + 9.0 * Relief.fbmPublic(seed ^ 0x61A37L, x, z, 28.0, 2, 0.5);
                    double crevRidge = 1.0 - Math.abs(Relief.fbmPublic(seed ^ 0x61A38L, wx * 0.7, wz * 1.1, 18.0, 2, 0.5));
                    double firn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A36L, x, z, 26.0, 2, 0.5);

                    Block iceB;
                    boolean allowSnow;
                    int layers = 1;
                    if (crevRidge > 0.90 || (iceCore > 0.75 && firn < 0.36)) {
                        iceB = Blocks.BLUE_ICE;
                        allowSnow = false;
                    } else if (crevRidge > 0.78 || firn < 0.62) {
                        iceB = Blocks.PACKED_ICE;
                        allowSnow = crevRidge <= 0.78 && firn > 0.46;
                        layers = tLoc < -9.0 ? 2 : 1;
                    } else {
                        iceB = Blocks.SNOW_BLOCK;
                        allowSnow = true;
                        layers = tLoc < -9.5 ? 3 : 2;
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
                    if (allowSnow && chunk.getBlockState(bp).isAir()) {
                        chunk.setBlockState(bp, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), false);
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
                        : (k & 1) == 0 ? Blocks.BASALT : Blocks.BLACKSTONE;
                    chunk.setBlockState(bp, bWall.defaultBlockState(), false);
                }
            }
        }
        for (int y = yFloor + 1; y < topY; y++) {
            bp.set(vx, y, vz);
            if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                Block shaft = ((y + vx + vz) & 1) == 0 ? Blocks.BASALT : Blocks.BLACKSTONE;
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
                    chunk.setBlockState(bp, ((y & 1) == 0 ? Blocks.BASALT : Blocks.BLACKSTONE).defaultBlockState(), false);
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
                int ySurf = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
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

    private static boolean isNaturalSoilOrSand(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
            || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.PODZOL) || st.is(Blocks.SAND)
            || st.is(Blocks.RED_SAND) || st.is(Blocks.GRAVEL) || st.is(Blocks.MUD)
            || st.is(Blocks.CLAY) || st.is(Blocks.MYCELIUM);
    }

    private static int localFloorSlope(int[][] floorH, int lx, int lz, int y0) {
        int xL = floorH[lz][Math.max(0, lx - 1)];
        int xR = floorH[lz][Math.min(15, lx + 1)];
        int zD = floorH[Math.max(0, lz - 1)][lx];
        int zU = floorH[Math.min(15, lz + 1)][lx];
        return Math.max(Math.max(Math.abs(y0 - xL), Math.abs(y0 - xR)),
                        Math.max(Math.abs(y0 - zD), Math.abs(y0 - zU)));
    }

    /** 冲积扇（扇顶粗砾→扇中卵石粗土）与三角洲泛滥平原（水道/低洼分选泥沙黏土）克制表层分选。 */
    private static void alluvialAndDeltaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                                int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 62) return;
        double[] cFan = MacroErosion.alluvialFanInfo(x0 + 8.0, z0 + 8.0);
        double cDu = MacroErosion.deltaU(x0 + 8.0, z0 + 8.0);
        if (cFan == null && cDu > 1.45) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = floorH[lz][lx];
                if (y0 < 62) continue;
                int x = x0 + lx;
                if (!lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE) continue;
                if (localFloorSlope(floorH, lx, lz, y0) > 2) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (!isNaturalSoilOrSand(cur)) continue;

                double[] fi = MacroErosion.alluvialFanInfo(x, z);
                if (fi != null && fi[0] < 0.85 && y0 >= 64) {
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

    /** Sand↔Grass、Badlands↔Grass/Sand、Snow↔Grass 的 3–5 格干燥缓坡边界轻度交错羽化（带极速同质区块早退）。 */
    private static void biomeHardBorderFeather(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                               int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 64) return;
        byte[][] fam = new byte[16][16]; // 1=GRASS, 2=SAND, 3=BADLANDS, 4=SNOW
        int famMask = 0;
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = floorH[lz][lx];
                if (y0 < 64) continue;
                int x = x0 + lx;
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                byte f = 0;
                if (st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.POWDER_SNOW)) {
                    f = 4;
                } else if (st.is(Blocks.SAND)) {
                    f = 2;
                } else if (isBadlandsBlock(st)) {
                    f = 3;
                } else if (st.is(Blocks.GRASS_BLOCK)) {
                    bp.set(x, y0 + 1, z);
                    BlockState up = chunk.getBlockState(bp);
                    if (up.is(Blocks.SNOW)) {
                        f = 4;
                    } else if (up.isAir()) {
                        f = 1;
                    }
                }
                if (f != 0) {
                    fam[lz][lx] = f;
                    famMask |= (1 << f);
                }
            }
        }
        if (Integer.bitCount(famMask) < 2) return;
        boolean pairGrassSand = (famMask & 6) == 6;
        boolean pairGrassBad = (famMask & 10) == 10;
        boolean pairSandBad = (famMask & 12) == 12;
        boolean pairGrassSnow = (famMask & 18) == 18;
        if (!pairGrassSand && !pairGrassBad && !pairSandBad && !pairGrassSnow) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                byte f = fam[lz][lx];
                if (f == 0) continue;
                int compMask = switch (f) {
                    case 1 -> (1 << 2) | (1 << 3) | (1 << 4);
                    case 2 -> (1 << 1) | (1 << 3);
                    case 3 -> (1 << 1) | (1 << 2);
                    case 4 -> (1 << 1);
                    default -> 0;
                };
                if ((famMask & compMask) == 0) continue;

                int y0 = floorH[lz][lx];
                if (localFloorSlope(floorH, lx, lz, y0) > 2) continue;
                int x = x0 + lx;
                if (!lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE) continue;
                if (MacroHydro.valleyNorm(x, z) < 1.35 || Drainage.creekSignedEdgeDistance(x, z) < 6.0) continue;
                if (y0 <= 68 && MacroClimate.coastalBeachInfo(x, z)[0] > 0.05) continue;

                int bestD2 = 99;
                byte nearFam = 0;
                int rMinX = Math.max(0, lx - 4), rMaxX = Math.min(15, lx + 4);
                int rMinZ = Math.max(0, lz - 4), rMaxZ = Math.min(15, lz + 4);
                for (int nz = rMinZ; nz <= rMaxZ; nz++) {
                    int dz = nz - lz;
                    for (int nx = rMinX; nx <= rMaxX; nx++) {
                        byte nf = fam[nz][nx];
                        if (nf == 0 || (compMask & (1 << nf)) == 0) continue;
                        int dx = nx - lx;
                        int d2 = dx * dx + dz * dz;
                        if (d2 <= 20 && d2 < bestD2 && Math.abs(floorH[nz][nx] - y0) <= 2) {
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
                }
            }
        }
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
        if (maxFloor < 64) return;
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
                if (y0 < 64) continue;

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
                }
            }
        }
    }

    /**
     * Phase 1.4：发源地微装饰（仅局限当前区块 [1..14]×[1..14]，绝不写入水列或挡住岩溶洞口）。
     */
    private static void decorateHeadwaters(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        var heads = Drainage.styledHeadwatersNear(x0, z0, x0 + 15.0, z0 + 15.0, 20.0);
        if (heads.isEmpty()) return;

        long seed = MacroClimate.seed();
        for (int lz = 1; lz < 15; lz++) {
            int z = z0 + lz;
            for (int lx = 1; lx < 15; lx++) {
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
                if (y0 < 64 || y0 > yCeil + 5) continue;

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

                if (kind == Drainage.HEAD_KARST_CAVE) {
                    if (d >= poolR + 0.8 && d <= poolR + 5.2 && y0 <= yCeil + 4 && r1 < 0.048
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
                    } else if (d >= poolR + 0.9 && !(uBack >= 0.8 && vSide < 1.5) && r1 < 0.042
                            && noAdjacentWater(chunk, bp, x, z, y0)) {
                        Block b = r2 < 0.5 ? Blocks.ANDESITE : Blocks.MOSSY_COBBLESTONE;
                        chunk.setBlockState(bp.set(x, y0 + 1, z), b.defaultBlockState(), false);
                    }
                } else if (kind == Drainage.HEAD_SPRING) {
                    boolean dryOrBad = isBadlandsBlock(baseSt) || base == Blocks.SAND || MacroClimate.precipitation(x, z) < 0.26;
                    if (dryOrBad) {
                        if (d >= poolR + 0.6 && d <= poolR + 4.4 && y0 <= yCeil + 3 && r1 < 0.032
                                && (base == Blocks.SAND || base == Blocks.RED_SAND || base == Blocks.COARSE_DIRT)
                                && noAdjacentWater(chunk, bp, x, z, y0)) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.DEAD_BUSH.defaultBlockState(), false);
                        }
                    } else if (d >= poolR + 0.6 && d <= poolR + 4.8 && y0 <= yCeil + 4 && r1 < 0.062
                            && noAdjacentWater(chunk, bp, x, z, y0)) {
                        Block b = MacroClimate.temperature(x, z) < 0.0
                            ? (r2 < 0.55 ? Blocks.ANDESITE : Blocks.GRAVEL)
                            : (r2 < 0.55 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE);
                        chunk.setBlockState(bp.set(x, y0 + 1, z), b.defaultBlockState(), false);
                        if (r2 < 0.45 && MacroClimate.temperature(x, z) >= 0.0 && chunk.getBlockState(bp.set(x, y0 + 2, z)).isAir()) {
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
                    if (hasSameLevelWaterNeighbor(chunk, bp, x, z, y0) && isReedBase(base) && r1 < 0.24) {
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

    private static boolean noAdjacentWater(ChunkAccess chunk, BlockPos.MutableBlockPos bp, int x, int z, int y0) {
        return WaterFill.top(x + 1, z) == WaterFill.NONE
            && WaterFill.top(x - 1, z) == WaterFill.NONE
            && WaterFill.top(x, z + 1) == WaterFill.NONE
            && WaterFill.top(x, z - 1) == WaterFill.NONE;
    }

    private static boolean hasSameLevelWaterNeighbor(ChunkAccess chunk, BlockPos.MutableBlockPos bp, int x, int z, int y0) {
        return (WaterFill.top(x + 1, z) >= y0 && chunk.getBlockState(bp.set(x + 1, y0, z)).is(Blocks.WATER))
            || (WaterFill.top(x - 1, z) >= y0 && chunk.getBlockState(bp.set(x - 1, y0, z)).is(Blocks.WATER))
            || (WaterFill.top(x, z + 1) >= y0 && chunk.getBlockState(bp.set(x, y0, z + 1)).is(Blocks.WATER))
            || (WaterFill.top(x, z - 1) >= y0 && chunk.getBlockState(bp.set(x, y0, z - 1)).is(Blocks.WATER));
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
}
