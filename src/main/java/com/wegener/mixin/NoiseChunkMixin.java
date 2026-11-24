package com.wegener.mixin;

import com.wegener.erosion.MacroErosion;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.terrain.macro.WegenerMacroDensity;
import net.minecraft.server.level.ColumnPos;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseSettings;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Computes {@link NoiseChunk#computePreliminarySurfaceLevel(long)} in O(1) closed form when
 * {@code initialDensityNoJaggedness} is {@link WegenerMacroDensity}, avoiding 72 vertical steps
 * and context allocations across the 576-block height range.
 */
@Mixin(NoiseChunk.class)
public abstract class NoiseChunkMixin {

    @Shadow
    @Final
    private NoiseSettings noiseSettings;

    @Shadow
    @Final
    private DensityFunction initialDensityNoJaggedness;

    @Shadow
    @Final
    int cellHeight;

    @Inject(method = "computePreliminarySurfaceLevel", at = @At("HEAD"), cancellable = true)
    private void wegener$fastPreliminarySurfaceLevel(long packedColumnPos, CallbackInfoReturnable<Integer> cir) {
        if (!(this.initialDensityNoJaggedness instanceof WegenerMacroDensity)) {
            return;
        }
        int minY = this.noiseSettings.minY();
        int topY = minY + this.noiseSettings.height();
        int ch = this.cellHeight;
        if (ch <= 0 || topY < minY) {
            cir.setReturnValue(Integer.MAX_VALUE);
            return;
        }
        int x = ColumnPos.getX(packedColumnPos);
        int z = ColumnPos.getZ(packedColumnPos);
        double h = MacroErosion.finalHeight(x, z);
        double threshold = h - 0.390625D * MacroTerrain.SURFACE_TRANSITION;
        int maxSteps = (topY - minY) / ch + 1;
        double est = (topY - threshold) / ch;
        int k = est <= 1.0D ? 0 : Math.min(maxSteps, (int) Math.floor(est) - 1);
        for (int y = topY - k * ch; y >= minY; y -= ch) {
            double d = Math.max(-1.0D, Math.min(1.0D, (h - y) / MacroTerrain.SURFACE_TRANSITION));
            if (d > 0.390625D) {
                cir.setReturnValue(y);
                return;
            }
        }
        cir.setReturnValue(Integer.MAX_VALUE);
    }
}
