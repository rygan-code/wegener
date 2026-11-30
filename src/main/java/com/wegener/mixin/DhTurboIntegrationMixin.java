package com.wegener.mixin;

import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.wegener.compat.dh.DhTurboBridge;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 魏格纳与 DH Turbo 运行期桥接 Mixin：
 * <ul>
 *   <li>拦截 {@code DhIntegration.chooseGenerator}，对 {@code WegenerChunkGenerator} 维度直接登记
 *       {@code TerrainSupport.drawnByUs} 与 {@code HorizonFill.generates}，消除“DH Turbo 不识别地形”告警，
 *       且不干扰其他维度或原版世界；</li>
 *   <li>扩展 {@code DhIntegration.tilesInFlight} 识别 {@code WegenerDhWorldGenerator}，解锁 DH Turbo
 *       {@code 2×核心} 在途瓦片调度与视野优先/预览加速。</li>
 * </ul>
 */
@Pseudo
@Mixin(targets = "com.pockyl.dhturbo.dh.DhIntegration", remap = false)
public abstract class DhTurboIntegrationMixin {

    @Inject(method = "chooseGenerator", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void wegener$claimWegenerDimension(
            IDhApiLevelWrapper wrapper,
            ServerLevel level,
            CallbackInfo ci) {
        if (DhTurboBridge.onWegenerDimensionLoaded(wrapper, level)) {
            ci.cancel();
        }
    }

    @Inject(method = "tilesInFlight", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void wegener$enableTurboInFlightQueue(
            Object generator,
            CallbackInfoReturnable<Integer> cir) {
        int inFlight = DhTurboBridge.tilesInFlight(generator);
        if (inFlight > 0) {
            cir.setReturnValue(inFlight);
        }
    }
}
