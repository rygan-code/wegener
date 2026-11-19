package com.wegener.mixin;

import com.wegener.worldgen.WegenerStructureRules;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 仅针对魏格纳世界结构状态拦截村庄分布放置器，无锁零 ThreadLocal 泄漏重定向临水吸附/内陆抑制位置。 */
@Mixin(RandomSpreadStructurePlacement.class)
public abstract class RandomSpreadStructurePlacementMixin {
    @Shadow
    @Final
    private int spacing;

    @Shadow
    @Final
    private int separation;

    @Shadow
    @Final
    private RandomSpreadType spreadType;

    @Unique
    private ChunkPos wegener$vanillaPotentialChunk(long seed, int rx, int rz) {
        WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
        rng.setLargeFeatureWithSalt(seed, rx, rz, ((StructurePlacementAccessor) this).wegener$getSalt());
        int bound = this.spacing - this.separation;
        int ox = this.spreadType.evaluate(rng, bound);
        int oz = this.spreadType.evaluate(rng, bound);
        return new ChunkPos(rx * this.spacing + ox, rz * this.spacing + oz);
    }

    @Inject(method = "isPlacementChunk", at = @At("HEAD"), cancellable = true)
    private void wegener$isVillagePlacementChunk(ChunkGeneratorStructureState state, int chunkX, int chunkZ,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (this.spacing != WegenerStructureRules.VILLAGE_SPACING
                || this.separation != WegenerStructureRules.VILLAGE_SEPARATION) {
            return;
        }
        if (!WegenerStructureRules.isWegenerState(state)) return;
        if (((StructurePlacementAccessor) this).wegener$getSalt() != WegenerStructureRules.VILLAGE_SALT) return;
        int rx = Math.floorDiv(chunkX, this.spacing);
        int rz = Math.floorDiv(chunkZ, this.spacing);
        ChunkPos vanillaPos = wegener$vanillaPotentialChunk(state.getLevelSeed(), rx, rz);
        ChunkPos adjusted = WegenerStructureRules.adjustVillageChunkOrNull(state.getLevelSeed(), rx, rz, vanillaPos);
        cir.setReturnValue(adjusted != null && adjusted.x == chunkX && adjusted.z == chunkZ);
    }

    @Inject(method = "getPotentialStructureChunk", at = @At("RETURN"), cancellable = true)
    private void wegener$adjustVillageChunk(long seed, int chunkX, int chunkZ, CallbackInfoReturnable<ChunkPos> cir) {
        if (this.spacing != WegenerStructureRules.VILLAGE_SPACING
                || this.separation != WegenerStructureRules.VILLAGE_SEPARATION) {
            return;
        }
        if (!WegenerStructureRules.inLocate()) return;
        if (((StructurePlacementAccessor) this).wegener$getSalt() != WegenerStructureRules.VILLAGE_SALT) return;
        int rx = Math.floorDiv(chunkX, WegenerStructureRules.VILLAGE_SPACING);
        int rz = Math.floorDiv(chunkZ, WegenerStructureRules.VILLAGE_SPACING);
        ChunkPos adjusted = WegenerStructureRules.adjustVillageChunk(seed, rx, rz, cir.getReturnValue());
        if (!adjusted.equals(cir.getReturnValue())) {
            cir.setReturnValue(adjusted);
        }
    }
}
