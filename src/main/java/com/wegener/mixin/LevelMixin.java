package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 隔离非魏格纳维度上 {@link Level#isRainingAt(BlockPos)} 直接调用群系降水判定时的气候覆写。
 */
@Mixin(Level.class)
public abstract class LevelMixin {

    @WrapMethod(method = "isRainingAt")
    private boolean wegener$guardNonWegenerIsRainingAt(BlockPos pos, Operation<Boolean> original) {
        if ((Object) this instanceof ServerLevel sl && !(sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                return original.call(pos);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
        }
        return original.call(pos);
    }
}
