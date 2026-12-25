package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import com.wegener.terrain.Geology;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 阶段 2B 海岸 3D 体素雕刻器：在 {@code applyCarvers(Carving.AIR)} 阶段写入海蚀洞、海蚀拱与波切底蚀凹槽，
 * 并对顶板松散砂砾做岩性固结加固，防止海蚀洞拱顶塌陷。
 */
public final class CoastalCarver {
    private CoastalCarver() {}

    /** 在 {@code applyCarvers(Carving.AIR)} 阶段雕刻海蚀洞/海蚀拱与崖脚波切槽。 */
    public static void carve(long seed, ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        carve(seed, chunk, DeepCaverns.resolveTrueTerrainFloor(chunk, x0, z0));
    }

    /** 复用已解析的 {@code surfFloor} 执行海岸 3D 雕刻，避免与深层洞穴重复扫描区块顶面。 */
    public static void carve(long seed, ChunkAccess chunk, int[] surfFloor) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int minBuildY = chunk.getMinBuildHeight();
        CoastalCarverPlanner.ChunkPlan plan = CoastalCarverPlanner.evaluateChunk(seed, x0, z0, surfFloor, minBuildY);
        if (plan == null || plan.ySpan == 0) return;

        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos np = new BlockPos.MutableBlockPos();
        BlockState caveAir = Blocks.CAVE_AIR.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        boolean[] colCarved = new boolean[256];
        BlockState[] colRoofRock = new BlockState[256];
        double[] gScratch = new double[12];
        ChunkAnalyticsCache.ChunkAnalytics analytics = ChunkAnalyticsCache.getIfPresent(x0 >> 4, z0 >> 4);
        boolean hasCachedGeo = analytics != null && analytics.hasGeoTier();

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                BlockState solidRoof = null;
                int baseOff = colIdx * plan.ySpan;
                for (int iy = 0; iy < plan.ySpan; iy++) {
                    byte act = plan.actions[baseOff + iy];
                    if (act == CoastalCarverPlanner.ACT_KEEP) continue;
                    int y = plan.minY + iy;
                    bp.set(wx, y, wz);
                    BlockState cur = chunk.getBlockState(bp);
                    if (cur.is(Blocks.BEDROCK)) continue;

                    if (act == CoastalCarverPlanner.ACT_AIR || act == CoastalCarverPlanner.ACT_WATER) {
                        if (cur.is(Blocks.ICE) || cur.is(Blocks.PACKED_ICE) || cur.is(Blocks.BLUE_ICE)) continue;
                        if (act == CoastalCarverPlanner.ACT_AIR) {
                            if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                                chunk.setBlockState(bp, caveAir, false);
                            } else {
                                continue;
                            }
                        } else {
                            chunk.setBlockState(bp, water, false);
                            if (iy == 0 && y - 1 > minBuildY) {
                                BlockState below = chunk.getBlockState(np.set(wx, y - 1, wz));
                                if (!below.is(Blocks.BEDROCK) && !below.blocksMotion() && below.getFluidState().isEmpty()) {
                                    if (solidRoof == null) solidRoof = roofRock(lookupGeo(analytics, hasCachedGeo, lx, lz, wx, wz, gScratch));
                                    chunk.setBlockState(np, solidRoof, false);
                                }
                            }
                        }
                        colCarved[colIdx] = true;
                        if (y >= sTop - 1) clearFloatingCoverAbove(chunk, np, wx, y, wz, sTop);
                    } else if (act == CoastalCarverPlanner.ACT_SOLIDIFY_ROOF) {
                        if (SurfaceBlockPredicates.isLooseCover(cur)) {
                            if (solidRoof == null) solidRoof = roofRock(lookupGeo(analytics, hasCachedGeo, lx, lz, wx, wz, gScratch));
                            chunk.setBlockState(bp, solidRoof, false);
                        }
                    } else if (act == CoastalCarverPlanner.ACT_SEAL_WATER) {
                        if (cur.is(Blocks.CAVE_AIR) || (!cur.blocksMotion() && cur.getFluidState().isEmpty() && y < sTop)) {
                            if (solidRoof == null) solidRoof = roofRock(lookupGeo(analytics, hasCachedGeo, lx, lz, wx, wz, gScratch));
                            chunk.setBlockState(bp, solidRoof, false);
                        }
                    }
                }
                if (solidRoof != null) {
                    colRoofRock[colIdx] = solidRoof;
                }
            }
        }
        solidifyCarvedRoofs(chunk, x0, z0, bp, surfFloor, colCarved, colRoofRock, analytics, hasCachedGeo, gScratch);
    }

    private static double[] lookupGeo(ChunkAnalyticsCache.ChunkAnalytics analytics, boolean hasCachedGeo,
                                      int lx, int lz, int wx, int wz, double[] gScratch) {
        if (hasCachedGeo) {
            analytics.copyGeologyAt(lx, lz, gScratch);
            return gScratch;
        }
        return Geology.atInto(wx, wz, gScratch);
    }

    private static void solidifyCarvedRoofs(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                            int[] surfFloor, boolean[] colCarved, BlockState[] colRoofRock,
                                            ChunkAnalyticsCache.ChunkAnalytics analytics, boolean hasCachedGeo,
                                            double[] gScratch) {
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int colIdx = (lz << 4) | lx;
                if (!colCarved[colIdx]) continue;
                int yTop = surfFloor[colIdx];
                if (yTop < 65 || yTop > 180) continue;
                int wx = x0 + lx;
                BlockState solidRoof = colRoofRock[colIdx];
                int maxY = Math.min(84, yTop);
                for (int y = 63; y <= maxY; y++) {
                    bp.set(wx, y, wz);
                    BlockState cur = chunk.getBlockState(bp);
                    if (!SurfaceBlockPredicates.isLooseCover(cur)) continue;
                    boolean nearCaveAir = false;
                    int solidBelow = 0;
                    for (int dy = 1; dy <= 3 && y - dy >= 60; dy++) {
                        bp.set(wx, y - dy, wz);
                        BlockState belowSt = chunk.getBlockState(bp);
                        if (belowSt.is(Blocks.CAVE_AIR)) {
                            nearCaveAir = true;
                            break;
                        }
                        if (!belowSt.isAir() && belowSt.getFluidState().isEmpty() && !SurfaceBlockPredicates.isLooseCover(belowSt)) {
                            solidBelow++;
                        }
                    }
                    if (nearCaveAir && (!cur.is(Blocks.GRASS_BLOCK) || solidBelow < 3)) {
                        if (solidRoof == null) solidRoof = roofRock(lookupGeo(analytics, hasCachedGeo, lx, lz, wx, wz, gScratch));
                        bp.set(wx, y, wz);
                        chunk.setBlockState(bp, solidRoof, false);
                    }
                }
            }
        }
    }

    private static void clearFloatingCoverAbove(ChunkAccess chunk, BlockPos.MutableBlockPos np,
                                                int wx, int y, int wz, int sTop) {
        int yMax = chunk.getMaxBuildHeight() - 1;
        for (int dy = 1; dy <= 3 && y + dy <= yMax; dy++) {
            int uy = y + dy;
            np.set(wx, uy, wz);
            BlockState up = chunk.getBlockState(np);
            if (up.isAir() || !up.getFluidState().isEmpty()) break;
            if (up.getBlock() instanceof FallingBlock) {
                if (uy <= sTop + 1) {
                    chunk.setBlockState(np, Blocks.AIR.defaultBlockState(), false);
                    continue;
                }
                break;
            }
            if (!up.blocksMotion() || up.canBeReplaced()
                    || up.is(Blocks.SNOW) || up.is(Blocks.MOSS_CARPET)
                    || up.is(WegenerBlocks.REINDEER_LICHEN.get())
                    || up.is(WegenerBlocks.ARCTIC_LICHEN.get())
                    || up.is(WegenerBlocks.FEATHER_GRASS.get())
                    || up.is(WegenerBlocks.COTTONGRASS.get())
                    || up.is(WegenerBlocks.CATTAIL.get())
                    || up.is(WegenerBlocks.MARSH_REED.get())) {
                chunk.setBlockState(np, Blocks.AIR.defaultBlockState(), false);
            } else {
                break;
            }
        }
    }

    private static BlockState roofRock(double[] g) {
        if (g[Geology.VOLC] >= 0.35) return Blocks.BASALT.defaultBlockState();
        if (g[Geology.CARBONATE] >= 0.35) return Blocks.CALCITE.defaultBlockState();
        if (g[Geology.SED] >= 0.45 && g[Geology.ARID] >= 0.45) return Blocks.SANDSTONE.defaultBlockState();
        return Blocks.STONE.defaultBlockState();
    }
}
