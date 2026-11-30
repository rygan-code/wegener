package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateState;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Intercepts {@link NoiseBasedChunkGenerator#fillFromNoise} for {@link WegenerChunkGenerator}
 * and isolates non-Wegener dimensions during {@link NoiseBasedChunkGenerator#buildSurface}.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseBasedChunkGeneratorMixin {

    @WrapMethod(
        method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V"
    )
    private void wegener$guardNonWegenerBuildSurface(
            WorldGenRegion level,
            StructureManager structureManager,
            RandomState randomState,
            ChunkAccess chunk,
            Operation<Void> original) {
        if (!((Object) this instanceof WegenerChunkGenerator)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                original.call(level, structureManager, randomState, chunk);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
            return;
        }
        original.call(level, structureManager, randomState, chunk);
    }

    @Inject(method = "fillFromNoise", at = @At("HEAD"), cancellable = true)
    private void wegener$fastFillFromNoise(
            Blender blender,
            RandomState randomState,
            StructureManager structureManager,
            ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if ((Object) this instanceof WegenerChunkGenerator wg) {
            CompletableFuture<ChunkAccess> fast = wg.tryFastFillFromNoise(blender, randomState, structureManager, chunk);
            if (fast != null) {
                cir.setReturnValue(fast);
            }
        }
    }
}
