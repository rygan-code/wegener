package com.wegener.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * 区块边界安全的方块读写辅助工具：区块内走 {@link ChunkAccess} 零查找快路径，跨界时自动回落 {@link WorldGenLevel}。
 */
public final class ChunkAccessUtil {
    private ChunkAccessUtil() {}

    public static boolean isInChunk(int x0, int z0, int wx, int wz) {
        return wx >= x0 && wx < x0 + 16 && wz >= z0 && wz < z0 + 16;
    }

    public static BlockGetter blockGetter(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, int wx, int wz) {
        return isInChunk(x0, z0, wx, wz) ? chunk : level;
    }

    public static BlockState readState(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, BlockPos pos) {
        if (isInChunk(x0, z0, pos.getX(), pos.getZ())) {
            return chunk.getBlockState(pos);
        }
        return level.getBlockState(pos);
    }

    public static BlockState readState(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                       int wx, int wy, int wz, BlockPos.MutableBlockPos bp) {
        bp.set(wx, wy, wz);
        if (isInChunk(x0, z0, wx, wz)) {
            return chunk.getBlockState(bp);
        }
        return level.getBlockState(bp);
    }

    /** {@link #readState(WorldGenLevel, ChunkAccess, int, int, BlockPos)} 语义别名。 */
    public static BlockState readBlock(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, BlockPos pos) {
        return readState(level, chunk, x0, z0, pos);
    }

    /** 校验跨区块写块安全性（{@link WorldGenRegion} 严格遵守可写半径）。 */
    public static boolean canWrite(WorldGenLevel level, BlockPos pos) {
        return !(level instanceof WorldGenRegion wgr) || wgr.ensureCanWrite(pos);
    }

    /** 区块内直写 {@code chunk}，跨界且可写时经 {@code level.setBlock(..., 18)} 静默写入。 */
    public static boolean writeBlockQuiet(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                          BlockPos pos, BlockState state) {
        if (isInChunk(x0, z0, pos.getX(), pos.getZ())) {
            chunk.setBlockState(pos, state, false);
            return true;
        }
        if (canWrite(level, pos)) {
            level.setBlock(pos, state, 18);
            return true;
        }
        return false;
    }
}
