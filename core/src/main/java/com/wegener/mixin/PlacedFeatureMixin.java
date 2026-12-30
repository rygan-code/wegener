package com.wegener.mixin;

import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerFeatureFilters;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 仅在 {@link WegenerChunkGenerator} 维度执行地物装饰时，精准屏蔽被地质成矿与深岩浆系统接管的原版矿石与浅表岩浆；
 * 原版、超平坦、放大化、巨型生物群系等非魏格纳世界完整保留全部原版矿石与岩浆。
 */
@Mixin(PlacedFeature.class)
public abstract class PlacedFeatureMixin {

    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"), cancellable = true)
    private void wegener$suppressVanillaOresAndSurfaceLava(WorldGenLevel level, ChunkGenerator generator,
                                                          RandomSource random, BlockPos pos,
                                                          CallbackInfoReturnable<Boolean> cir) {
        if (!(generator instanceof WegenerChunkGenerator)) {
            return;
        }
        if (WegenerFeatureFilters.isSuppressed(level, (PlacedFeature) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
