package com.wegener.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 模块 3：地质驱动型全套地下洞穴、喀斯特充水溶洞/暗河、熔岩管、构造裂隙与封闭含水层。
 *
 * <p>体素规划逻辑见纯 Java {@link DeepCavernsPlanner}；本类负责在 {@code applyCarvers(Carving.AIR)}
 * 阶段全面替代原版洞穴与峡谷雕刻器，将规划结果安全写入 Minecraft 区块。</p>
 */
public final class DeepCaverns {
    private DeepCaverns() {}

    /** 在指定区块内执行深层 3D 洞穴、喀斯特暗河/水洞与封闭含水层雕刻。 */
    public static void carve(long seed, ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int minBuildY = chunk.getMinBuildHeight();
        int[] surfFloor = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                surfFloor[(lz << 4) | lx] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
            }
        }
        DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, surfFloor, minBuildY);
        if (plan == null || plan.ySpan == 0) return;

        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos np = new BlockPos.MutableBlockPos();
        BlockState caveAir = Blocks.CAVE_AIR.defaultBlockState();
        BlockState lava = Blocks.LAVA.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        BlockState calcite = Blocks.CALCITE.defaultBlockState();
        BlockState smoothBasalt = Blocks.SMOOTH_BASALT.defaultBlockState();
        BlockState blackstone = Blocks.BLACKSTONE.defaultBlockState();
        BlockState magmaBlock = Blocks.MAGMA_BLOCK.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseOff = colIdx * plan.ySpan;
                int baseCeil = sTop - DeepCavernsPlanner.SURFACE_SHIELD;

                for (int iy = 0; iy < plan.ySpan; iy++) {
                    byte act = plan.actions[baseOff + iy];
                    if (act == DeepCavernsPlanner.ACT_KEEP) continue;
                    int y = plan.minY + iy;
                    bp.set(wx, y, wz);
                    BlockState cur = chunk.getBlockState(bp);
                    if (cur.is(Blocks.BEDROCK)) continue;

                    if (act == DeepCavernsPlanner.ACT_SEAL || act == DeepCavernsPlanner.ACT_KARST_SEAL) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty() || !cur.blocksMotion()) {
                            BlockState sealSt;
                            if (y < 0) {
                                sealSt = deepslate;
                            } else if (act == DeepCavernsPlanner.ACT_KARST_SEAL
                                    && DeepCavernsPlanner.hash01(seed, wx, y, wz, 0xCA1C) < 0.28) {
                                sealSt = calcite;
                            } else {
                                sealSt = stone;
                            }
                            chunk.setBlockState(bp, sealSt, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_WATER) {
                        if (y < sTop && !cur.equals(water)) {
                            chunk.setBlockState(bp, water, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_LAVA) {
                        if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(bp, lava, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_BAKED_ROCK) {
                        if (y < sTop) {
                            BlockState baked = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0xB45A) < 0.35
                                ? blackstone : smoothBasalt;
                            chunk.setBlockState(bp, baked, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_MAGMA_RIND) {
                        if (y < sTop) {
                            BlockState rind = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0x9A6A) < 0.48
                                ? magmaBlock : blackstone;
                            chunk.setBlockState(bp, rind, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_AIR) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) continue;
                        if (y > baseCeil) {
                            // 天然洞口区二次安全检查：邻近任何水体绝不开口
                            if (WaterFill.top(wx, wz) != WaterFill.NONE
                                    || WaterFill.lavaTop(wx, wz) != WaterFill.NONE
                                    || hasChunkNeighborFluid(chunk, lx, y, lz, wx, wz, np)) {
                                continue;
                            }
                        }
                        chunk.setBlockState(bp, caveAir, false);
                    }
                }
            }
        }
    }

    private static boolean hasChunkNeighborFluid(ChunkAccess chunk, int lx, int y, int lz,
                                                 int wx, int wz, BlockPos.MutableBlockPos np) {
        if (y + 1 < chunk.getMaxBuildHeight() && !chunk.getBlockState(np.set(wx, y + 1, wz)).getFluidState().isEmpty()) {
            return true;
        }
        if (y - 1 >= chunk.getMinBuildHeight() && !chunk.getBlockState(np.set(wx, y - 1, wz)).getFluidState().isEmpty()) {
            return true;
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            int nx = lx + dir.getStepX();
            int nz = lz + dir.getStepZ();
            if (nx >= 0 && nx < 16 && nz >= 0 && nz < 16) {
                if (!chunk.getBlockState(np.set(wx + dir.getStepX(), y, wz + dir.getStepZ())).getFluidState().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }
}
