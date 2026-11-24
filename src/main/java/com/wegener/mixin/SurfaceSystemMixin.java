package com.wegener.mixin;

import com.wegener.worldgen.WegenerChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 仅在 Wegener 维度执行表层构建期间跳过原版 {@code eroded_badlands} 随机陶土尖柱延伸与
 * 原版 {@code frozenOceanExtension} 杂乱浮冰柱，交由物理地貌与 {@code FrozenOceanPlanner} 统一刻画。
 */
@Mixin(SurfaceSystem.class)
public abstract class SurfaceSystemMixin {

    @Inject(method = "erodedBadlandsExtension", at = @At("HEAD"), cancellable = true)
    private void wegener$skipErodedBadlandsExtension(BlockColumn column, int x, int z, int maxY, LevelHeightAccessor level, CallbackInfo ci) {
        if (Boolean.TRUE.equals(WegenerChunkGenerator.SUPPRESS_ERODED_PILLARS.get())) {
            ci.cancel();
        }
    }

    @Inject(method = "frozenOceanExtension", at = @At("HEAD"), cancellable = true)
    private void wegener$skipFrozenOceanExtension(int minY, Biome biome, BlockColumn column,
                                                   BlockPos.MutableBlockPos pos, int x, int z, int maxY, CallbackInfo ci) {
        if (Boolean.TRUE.equals(WegenerChunkGenerator.SUPPRESS_ERODED_PILLARS.get())) {
            ci.cancel();
        }
    }
}
