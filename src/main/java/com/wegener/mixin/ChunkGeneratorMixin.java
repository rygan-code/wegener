package com.wegener.mixin;

import com.mojang.datafixers.util.Pair;
import com.wegener.worldgen.WegenerStructureRules;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 阻止 /locate structure 对已抑制村庄哨兵坐标触发同步区块加载。 */
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {
    @Inject(method = "getStructureGeneratingAt", at = @At("HEAD"), cancellable = true)
    private static void wegener$skipSuppressedVillageSentinel(
            Set<Holder<Structure>> structures,
            LevelReader level,
            StructureManager structureManager,
            boolean skipKnownStructures,
            StructurePlacement placement,
            ChunkPos pos,
            CallbackInfoReturnable<Pair<BlockPos, Holder<Structure>>> cir) {
        if (WegenerStructureRules.inLocate() && WegenerStructureRules.isSuppressedVillageSentinel(placement, pos)) {
            cir.setReturnValue(null);
        }
    }
}
