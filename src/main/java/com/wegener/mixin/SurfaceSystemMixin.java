package com.wegener.mixin;

import com.wegener.worldgen.WegenerChunkGenerator;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 仅在 Wegener 维度执行表层构建期间跳过原版 {@code eroded_badlands} 硬编码的随机陶土尖柱延伸，
 * 使 {@link com.wegener.terrain.Relief} 的真实恶地阶梯台地与侵蚀孤丘直接挂接 {@code minecraft:eroded_badlands}。
 */
@Mixin(SurfaceSystem.class)
public abstract class SurfaceSystemMixin {

    @Inject(method = "erodedBadlandsExtension", at = @At("HEAD"), cancellable = true)
    private void wegener$skipErodedBadlandsExtension(BlockColumn column, int x, int z, int maxY, LevelHeightAccessor level, CallbackInfo ci) {
        if (Boolean.TRUE.equals(WegenerChunkGenerator.SUPPRESS_ERODED_PILLARS.get())) {
            ci.cancel();
        }
    }
}
