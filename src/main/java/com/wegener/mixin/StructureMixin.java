package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateState;
import com.wegener.worldgen.WegenerStructureRules;
import java.util.Optional;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;

/** 对魏格纳主世界的地表结构执行干地/坡度校验与 Jigsaw 剪枝，并隔离非魏格纳维度的结构温度查询。 */
@Mixin(Structure.class)
public abstract class StructureMixin {
    @WrapMethod(method = "findValidGenerationPoint")
    private Optional<Structure.GenerationStub> wegener$filterAndPrune(
            Structure.GenerationContext context,
            Operation<Optional<Structure.GenerationStub>> original) {
        if (!(context.chunkGenerator() instanceof WegenerChunkGenerator)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                return original.call(context);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
        }
        Optional<Structure.GenerationStub> res = original.call(context);
        if (res.isEmpty()) return res;
        return WegenerStructureRules.filterAndPrune((Structure) (Object) this, context, res.get());
    }
}
