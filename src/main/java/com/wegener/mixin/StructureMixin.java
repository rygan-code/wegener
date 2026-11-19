package com.wegener.mixin;

import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerStructureRules;
import java.util.Optional;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 对魏格纳主世界的地表结构执行干地/坡度校验，并对地表 Jigsaw 结构执行外围入水/悬空件剪枝。 */
@Mixin(Structure.class)
public abstract class StructureMixin {
    @Inject(method = "findValidGenerationPoint", at = @At("RETURN"), cancellable = true)
    private void wegener$filterAndPrune(Structure.GenerationContext context,
                                        CallbackInfoReturnable<Optional<Structure.GenerationStub>> cir) {
        if (!(context.chunkGenerator() instanceof WegenerChunkGenerator)) return;
        Optional<Structure.GenerationStub> res = cir.getReturnValue();
        if (res.isEmpty()) return;
        cir.setReturnValue(WegenerStructureRules.filterAndPrune((Structure) (Object) this, context, res.get()));
    }
}
