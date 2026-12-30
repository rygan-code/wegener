package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerTreeEcology;
import com.wegener.worldgen.WegenerTreeFeatures;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.trunkplacers.DarkOakTrunkPlacer;
import net.minecraft.world.level.levelgen.feature.trunkplacers.GiantTrunkPlacer;
import net.minecraft.world.level.levelgen.feature.trunkplacers.TrunkPlacer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 仅在 {@link WegenerChunkGenerator} 区块生成期间（{@link WorldGenRegion}），将原版树木挂接陡崖剔除、河岸沙滩禁树与高山林缘矮化；
 * 玩家在主世界或他维度手动/骨粉催熟树苗（{@code ServerLevel}）完全不受拦截或矮化。
 */
@Mixin(TreeFeature.class)
public abstract class TreeFeatureMixin {

    @Unique
    private static final ThreadLocal<Float> WEGENER_STUNT = new ThreadLocal<>();

    @WrapMethod(method = "place")
    private boolean wegener$applyTreeEcology(FeaturePlaceContext<TreeConfiguration> context,
                                             Operation<Boolean> original) {
        WEGENER_STUNT.remove();
        if (!(context.level() instanceof WorldGenRegion)
                || !(context.chunkGenerator() instanceof WegenerChunkGenerator)) {
            return original.call(context);
        }
        long seed = context.level().getSeed();
        if (!MacroTerrain.isBoundTo(seed)) {
            return original.call(context);
        }
        BlockPos pos = context.origin();
        TrunkPlacer placer = context.config().trunkPlacer;
        boolean is2x2 = placer instanceof GiantTrunkPlacer || placer instanceof DarkOakTrunkPlacer;
        if (WegenerTreeFeatures.isBlockedBySandBeach(context.level(), pos, is2x2)) {
            return false;
        }
        double keep = WegenerTreeEcology.survivalChance(seed, pos.getX(), pos.getY(), pos.getZ());
        if (keep <= 0.0 || (keep < 1.0 && context.random().nextDouble() >= keep)) {
            return false;
        }
        float stuntScale = WegenerTreeEcology.treelineStuntScale(pos.getX(), pos.getY(), pos.getZ());
        if (!is2x2) {
            int pioneerH = WegenerTreeEcology.redwoodPioneerHeight(seed, pos.getX(), pos.getY(), pos.getZ());
            if (pioneerH > 0) {
                int scaledH = WegenerTreeEcology.stuntHeight(pioneerH, stuntScale);
                if (WegenerTreeFeatures.placePioneerYoungRedwood(context.level(), pos, context.random(), scaledH)) {
                    return true;
                }
            }
        }
        WEGENER_STUNT.set(stuntScale);
        try {
            return original.call(context);
        } finally {
            WEGENER_STUNT.remove();
        }
    }

    @Redirect(
        method = "doPlace",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/feature/trunkplacers/TrunkPlacer;getTreeHeight(Lnet/minecraft/util/RandomSource;)I"
        )
    )
    private int wegener$scaleTreeHeight(TrunkPlacer instance, RandomSource random) {
        int h = instance.getTreeHeight(random);
        Float scale = WEGENER_STUNT.get();
        return scale == null ? h : WegenerTreeEcology.stuntHeight(h, scale);
    }
}
