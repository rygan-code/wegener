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
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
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

    /** {@code buildSurface} 末尾、灌水之前执行的表层方块涂装（每项含极速区块级早退）。 */
    public static void applyAll(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        saltPlayaSurface(chunk, x0, z0, bp);
        aridHamadaSurface(chunk, x0, z0, bp);
        coralAtollSurface(chunk, x0, z0, bp);
        alpineGlacierSurface(chunk, x0, z0, bp);
        midOceanHydrothermalVents(chunk, x0, z0, bp);
    }

    /** {@code applyBiomeDecoration} 末尾执行的生物微装饰与热液烟囱气泡柱激活（严格局限本区块内）。 */
    public static void postDecoration(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        decorateCoralAtoll(chunk, x0, z0, bp);
        activateHydrothermalBubbles(level, chunk, x0, z0, bp);
    }

    private static void saltPlayaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        if (MacroClimate.precipitation(x0 + 8.0, z0 + 8.0) >= 0.24
                && MacroClimate.precipitation(x0, z0) >= 0.24
                && MacroClimate.precipitation(x0 + 15.0, z0) >= 0.24
                && MacroClimate.precipitation(x0, z0 + 15.0) >= 0.24
                && MacroClimate.precipitation(x0 + 15.0, z0 + 15.0) >= 0.24) {
            return;
        }
        long seed = MacroClimate.seed();
        final double polyCell = 9.0;
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] si = MacroErosion.saltPlayaInfo(x, z);
                if (si == null || si[0] <= 0.05) continue;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 64) continue;
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                if (st.isAir() || !st.getFluidState().isEmpty()) continue;

                double intensity = si[0];
                boolean isBrine = si[1] > 0.5;
                double rho = si[2];

                if (isBrine) {
                    Block b = colHash01(seed, x, z, 0x5A172L) < 0.65 ? Blocks.CALCITE : Blocks.CLAY;
                    chunk.setBlockState(bp, b.defaultBlockState(), false);
                    continue;
                }
                if (rho >= 0.84 && intensity < 0.85) {
                    double rRim = colHash01(seed, x, z, 0x5A173L);
                    Block rim = rRim < 0.36 ? Blocks.PACKED_MUD
                        : rRim < 0.64 ? Blocks.COARSE_DIRT
                        : rRim < 0.84 ? Blocks.SAND : Blocks.LIGHT_GRAY_TERRACOTTA;
                    chunk.setBlockState(bp, rim.defaultBlockState(), false);
                    continue;
                }

                // Voronoi 多边形盐脊龟裂纹理
                double wx = x + 1.4 * Relief.fbmPublic(seed ^ 0x5A174L, x, z, 14.0, 2, 0.5);
                double wz = z + 1.4 * Relief.fbmPublic(seed ^ 0x5A175L, x, z, 14.0, 2, 0.5);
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
                double rRoll = colHash01(seed, x, z, 0x5A178L);
                Block crust;
                if (edge < 0.15) {
                    crust = rRoll < 0.58 ? Blocks.CALCITE : Blocks.WHITE_CONCRETE_POWDER;
                } else {
                    crust = rRoll < 0.44 ? Blocks.WHITE_TERRACOTTA
                        : rRoll < 0.78 ? Blocks.LIGHT_GRAY_CONCRETE_POWDER : Blocks.CALCITE;
                }
                chunk.setBlockState(bp, crust.defaultBlockState(), false);
                bp.set(x, y0 - 1, z);
                BlockState sub = chunk.getBlockState(bp);
                if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                    chunk.setBlockState(bp, Blocks.WHITE_TERRACOTTA.defaultBlockState(), false);
                }
            }
        }
    }

    private static void aridHamadaSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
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
                if (WaterFill.top(x, z) != WaterFill.NONE
                        || MacroHydro.valleyNorm(x, z) < 1.25
                        || Drainage.creekSignedEdgeDistance(x, z) < 4.0) continue;
                if (MacroErosion.saltPlayaInfo(x, z) != null) continue;
                if (Relief.badlands(x, z) > 0.35 || Relief.tablelandGate(x, z) > 0.15) continue;

                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 64) continue;
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                Block b = st.getBlock();
                if (b != Blocks.SAND && b != Blocks.RED_SAND && b != Blocks.GRASS_BLOCK && b != Blocks.DIRT) continue;

                double hamW = sstep01((0.45 - erg) / 0.12);
                double patch = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A1L, x, z, 28.0, 2, 0.5);
                if (patch * hamW < 0.36 && colHash01(seed, x, z, 0x4A3A2L) > 0.35) continue;

                double r = colHash01(seed, x, z, 0x4A3A3L);
                Block gBlock = r < 0.36 ? Blocks.GRAVEL
                    : r < 0.64 ? Blocks.COARSE_DIRT
                    : r < 0.84 ? Blocks.SANDSTONE
                    : r < 0.94 ? Blocks.ANDESITE : Blocks.TERRACOTTA;
                chunk.setBlockState(bp, gBlock.defaultBlockState(), false);

                if (lx >= 1 && lx <= 14 && lz >= 1 && lz <= 14 && colHash01(seed, x, z, 0x4A3A4L) < 0.008 * hamW) {
                    bp.set(x, y0 + 1, z);
                    if (chunk.getBlockState(bp).isAir()) {
                        Block mound = r < 0.5 ? Blocks.COBBLESTONE : Blocks.ANDESITE;
                        chunk.setBlockState(bp, mound.defaultBlockState(), false);
                    }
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

    private static void coralAtollSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        if (outsideWarmOceanChunk(x0, z0)) return;

        long seed = MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                double[] ci = MacroErosion.coralAtollInfo(x, z);
                if (ci == null) continue;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                int zone = (int) ci[0];
                bp.set(x, y0, z);
                BlockState st = chunk.getBlockState(bp);
                if (st.isAir() || !st.getFluidState().isEmpty()) continue;

                if (zone == 1 && y0 >= 63) {
                    chunk.setBlockState(bp, Blocks.SAND.defaultBlockState(), false);
                    for (int dy = 1; dy <= 2; dy++) {
                        bp.set(x, y0 - dy, z);
                        if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, Blocks.SANDSTONE.defaultBlockState(), false);
                        }
                    }
                } else if (zone == 2 && y0 >= 55 && y0 <= 62) {
                    double pNoise = Relief.fbmPublic(seed ^ 0xC02A1L, x, z, 12.0, 2, 0.5);
                    if (pNoise > -0.15) {
                        double r = colHash01(seed, x, z, 0xC02A2L);
                        Block coral = r < 0.22 ? Blocks.TUBE_CORAL_BLOCK
                            : r < 0.44 ? Blocks.BRAIN_CORAL_BLOCK
                            : r < 0.64 ? Blocks.BUBBLE_CORAL_BLOCK
                            : r < 0.82 ? Blocks.FIRE_CORAL_BLOCK
                            : r < 0.94 ? Blocks.HORN_CORAL_BLOCK : Blocks.DEAD_BRAIN_CORAL_BLOCK;
                        chunk.setBlockState(bp, coral.defaultBlockState(), false);
                    } else {
                        chunk.setBlockState(bp, Blocks.SAND.defaultBlockState(), false);
                    }
                } else if (zone == 3 && y0 < 62) {
                    Block lag = colHash01(seed, x, z, 0xC02A3L) < 0.85 ? Blocks.SAND : Blocks.CALCITE;
                    chunk.setBlockState(bp, lag.defaultBlockState(), false);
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
                if (ci == null || (int) ci[0] != 2) continue;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 55 || y0 > 61) continue;
                bp.set(x, y0 + 1, z);
                if (!chunk.getBlockState(bp).is(Blocks.WATER)) continue;
                double roll = colHash01(seed, x, z, 0xC02A4L);
                if (roll < 0.08) {
                    int count = 1 + (int) (3 * colHash01(seed, x, z, 0xC02A5L));
                    chunk.setBlockState(bp, Blocks.SEA_PICKLE.defaultBlockState()
                        .setValue(SeaPickleBlock.PICKLES, count)
                        .setValue(SeaPickleBlock.WATERLOGGED, true), false);
                } else if (roll < 0.24) {
                    double fc = colHash01(seed, x, z, 0xC02A6L);
                    Block fan = fc < 0.20 ? Blocks.TUBE_CORAL
                        : fc < 0.40 ? Blocks.BRAIN_CORAL
                        : fc < 0.60 ? Blocks.BUBBLE_CORAL
                        : fc < 0.80 ? Blocks.FIRE_CORAL : Blocks.HORN_CORAL;
                    chunk.setBlockState(bp, fan.defaultBlockState()
                        .setValue(BaseCoralPlantTypeBlock.WATERLOGGED, true), false);
                }
            }
        }
    }

    private static void alpineGlacierSurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        int[][] h = new int[16][16];
        int maxH = Integer.MIN_VALUE;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int y = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                h[lz][lx] = y;
                if (y > maxH) maxH = y;
            }
        }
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
                if (WaterFill.top(x, z) != WaterFill.NONE || WaterFill.lavaTop(x, z) != WaterFill.NONE) continue;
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
                    // 冰斗下坡隆起终碛坝碎石砾石堆
                    double r = colHash01(seed, x, z, 0x61A31L);
                    Block till = r < 0.40 ? Blocks.GRAVEL
                        : r < 0.72 ? Blocks.COBBLESTONE
                        : r < 0.88 ? Blocks.ANDESITE : Blocks.DEEPSLATE;
                    chunk.setBlockState(bp, till.defaultBlockState(), false);
                    continue;
                }

                if (ci != null && ci[0] >= 0.88 && ci[0] <= 1.05 && slope > 1.15) {
                    // 陡峭冰斗后壁裸岩
                    Block wall = colHash01(seed, x, z, 0x61A32L) < 0.55 ? Blocks.STONE : Blocks.ANDESITE;
                    chunk.setBlockState(bp, wall.defaultBlockState(), false);
                    continue;
                }

                // 山谷冰川与冰斗内干冰舌（严避任何常流河/小溪水面）
                boolean inCirqueGlacier = ci != null && ci[0] < 0.90 && ci[1] <= 0.25 && slope < 1.15;
                boolean inValleyGlacier = y0 >= 152 && tLoc < -5.2 && pLoc >= 0.26 && slope < 1.10
                    && MacroHydro.valleyNorm(x, z) > 1.0
                    && Drainage.creekSignedEdgeDistance(x, z) > 1.5
                    && (A3Dissection.depth(x, z) >= 3.0 || concave >= 0.35);

                if (inCirqueGlacier || inValleyGlacier) {
                    double snoutMelt = (tLoc + 5.6) / 1.0;
                    if (!inCirqueGlacier && snoutMelt > 0.4 && snoutMelt < 1.2 && colHash01(seed, x, z, 0x61A33L) < 0.65) {
                        // 冰舌消融末端砾石终碛边缘
                        Block mor = colHash01(seed, x, z, 0x61A34L) < 0.55 ? Blocks.GRAVEL : Blocks.COBBLESTONE;
                        chunk.setBlockState(bp, mor.defaultBlockState(), false);
                        continue;
                    }
                    double iceCore = (inCirqueGlacier && ci[0] < 0.58) || concave >= 0.55 || A3Dissection.depth(x, z) >= 6.0 ? 1.0 : 0.4;
                    double crevasse = Math.sin((x + z) * 0.45 + 3.0 * Relief.fbmPublic(seed ^ 0x61A35L, x, z, 22.0, 2, 0.5));
                    Block iceB = (iceCore > 0.7 || crevasse > 0.55) ? Blocks.BLUE_ICE : Blocks.PACKED_ICE;
                    chunk.setBlockState(bp, iceB.defaultBlockState(), false);
                    for (int dy = 1; dy <= 2; dy++) {
                        bp.set(x, y0 - dy, z);
                        BlockState sub = chunk.getBlockState(bp);
                        if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, Blocks.PACKED_ICE.defaultBlockState(), false);
                        }
                    }
                    bp.set(x, y0 + 1, z);
                    if (crevasse <= 0.45 && chunk.getBlockState(bp).isAir()
                            && Relief.fbmPublic(seed ^ 0x61A36L, x, z, 28.0, 2, 0.5) > -0.10) {
                        int layers = tLoc < -9.0 ? 2 : 1;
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
        int lx = Math.min(12, Math.max(3, 3 + (int) (10 * colHash01(seed, cx, cz, 0x21D6E1L))));
        int lz = Math.min(12, Math.max(3, 3 + (int) (10 * colHash01(seed, cx, cz, 0x21D6E2L))));
        return new int[] {lx, lz};
    }

    private static void midOceanHydrothermalVents(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        long seed = MacroClimate.seed();
        int[] loc = ridgeVentLocalOffset(seed, x0, z0);
        if (loc == null) return;
        int lx = loc[0], lz = loc[1];
        int vx = x0 + lx, vz = z0 + lz;
        if (MacroTerrain.height(vx, vz) >= 36.0) return;
        double[] vGeo = MacroTerrain.geology(vx, vz);
        if ((int) Math.round(vGeo[8]) != 2 || vGeo[7] > 140.0) return;

        int yFloor = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
        if (yFloor >= 36 || yFloor < chunk.getMinBuildHeight() + 8) return;
        bp.set(vx, yFloor + 1, vz);
        if (!chunk.getBlockState(bp).is(Blocks.WATER)) return;

        // 周围 3 格热液基底与少量硫化物矿晕
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                double d2 = dx * dx + dz * dz;
                if (d2 > 10.0) continue;
                int px = vx + dx, pz = vz + dz;
                int py = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx + dx, lz + dz);
                if (py >= 40) continue;
                bp.set(px, py + 1, pz);
                if (!chunk.getBlockState(bp).is(Blocks.WATER)) continue;
                bp.set(px, py, pz);
                double rHalo = colHash01(seed, px, pz, 0x21D6E3L);
                Block baseB;
                if (d2 <= 4.5 && rHalo < 0.08) {
                    baseB = colHash01(seed, px, pz, 0x21D6E4L) < 0.72
                        ? Blocks.DEEPSLATE_COPPER_ORE : Blocks.DEEPSLATE_GOLD_ORE;
                } else {
                    baseB = rHalo < 0.55 ? Blocks.SMOOTH_BASALT : Blocks.TUFF;
                }
                chunk.setBlockState(bp, baseB.defaultBlockState(), false);
            }
        }

        // 黑烟囱主柱（3–9 格）+ 顶口岩浆块
        int hChimney = 3 + (int) (7 * colHash01(seed, vx, vz, 0x21D6E5L));
        int topY = Math.min(54, yFloor + hChimney);
        for (int y = yFloor + 1; y < topY; y++) {
            bp.set(vx, y, vz);
            if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                Block shaft = colHash01(seed ^ y, vx, vz, 0x21D6E6L) < 0.62 ? Blocks.BASALT : Blocks.BLACKSTONE;
                chunk.setBlockState(bp, shaft.defaultBlockState(), false);
            }
        }
        bp.set(vx, topY, vz);
        if (chunk.getBlockState(bp).is(Blocks.WATER)) {
            chunk.setBlockState(bp, Blocks.MAGMA_BLOCK.defaultBlockState(), false);
        }
        // 底座加粗环（半高 1–3 格肩柱）
        int[][] offs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int k = 0; k < 4; k++) {
            if (colHash01(seed ^ k, vx, vz, 0x21D6E7L) < 0.35) continue;
            int sx = vx + offs[k][0], sz = vz + offs[k][1];
            int syF = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx + offs[k][0], lz + offs[k][1]);
            int sTop = Math.min(topY - 1, syF + 1 + (int) (Math.max(1, hChimney / 2) * colHash01(seed ^ (k * 7L), sx, sz, 0x21D6E8L)));
            for (int y = syF + 1; y <= sTop; y++) {
                bp.set(sx, y, sz);
                if (chunk.getBlockState(bp).is(Blocks.WATER)) {
                    chunk.setBlockState(bp, Blocks.BASALT.defaultBlockState(), false);
                }
            }
        }
    }

    private static void activateHydrothermalBubbles(WorldGenLevel level, ChunkAccess chunk,
                                                    int x0, int z0, BlockPos.MutableBlockPos bp) {
        long seed = MacroClimate.seed();
        int[] loc = ridgeVentLocalOffset(seed, x0, z0);
        if (loc == null) return;
        int lx = loc[0], lz = loc[1];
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
