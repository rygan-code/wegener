package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 隔离非魏格纳维度上 {@link ServerLevel#tickPrecipitation(BlockPos)} 直接调用群系降水/炼药锅判定时的气候覆写。
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {

    @WrapMethod(method = "tickPrecipitation")
    private void wegener$guardNonWegenerTickPrecipitation(BlockPos pos, Operation<Void> original) {
        if (!(((ServerLevel) (Object) this).getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                original.call(pos);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
            return;
        }
        original.call(pos);
    }
}
