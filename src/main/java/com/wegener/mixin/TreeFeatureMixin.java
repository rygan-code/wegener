package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerTreeEcology;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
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

    @Unique
    private static boolean wegener$isSandOrGravel(BlockState st) {
        return st.is(Blocks.SAND) || st.is(Blocks.RED_SAND) || st.is(Blocks.GRAVEL);
    }

    @Unique
    private static boolean wegener$isBlockedBySandBeach(WorldGenLevel level, BlockPos pos, TrunkPlacer placer) {
        if (wegener$isSandOrGravel(level.getBlockState(pos.below()))) {
            return true;
        }
        if (placer instanceof GiantTrunkPlacer || placer instanceof DarkOakTrunkPlacer) {
            for (int dz = 0; dz <= 1; dz++) {
                for (int dx = 0; dx <= 1; dx++) {
                    BlockPos p1 = pos.offset(dx, -1, dz);
                    BlockState st = level.getBlockState(p1);
                    if (st.isAir() || (st.canBeReplaced() && st.getFluidState().isEmpty())) {
                        st = level.getBlockState(pos.offset(dx, -2, dz));
                    }
                    if (!st.getFluidState().isEmpty() || wegener$isSandOrGravel(st)) {
                        return true;
                    }
                }
            }
        }
        if (WegenerTreeEcology.isNearWaterwayBank(pos.getX(), pos.getZ())) {
            int sandyNb = 0;
            final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs4) {
                for (int dy = 0; dy >= -2; dy--) {
                    BlockState ns = level.getBlockState(pos.offset(d[0], dy, d[1]));
                    if (ns.isAir() || (ns.canBeReplaced() && ns.getFluidState().isEmpty())) continue;
                    if (ns.is(Blocks.SAND) || ns.is(Blocks.RED_SAND)) {
                        sandyNb++;
                    }
                    break;
                }
                if (sandyNb >= 2) return true;
            }
        }
        return false;
    }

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
        if (wegener$isBlockedBySandBeach(context.level(), pos, context.config().trunkPlacer)) {
            return false;
        }
        double keep = WegenerTreeEcology.survivalChance(seed, pos.getX(), pos.getY(), pos.getZ());
        if (keep <= 0.0 || (keep < 1.0 && context.random().nextDouble() >= keep)) {
            return false;
        }
        WEGENER_STUNT.set(WegenerTreeEcology.treelineStuntScale(pos.getX(), pos.getY(), pos.getZ()));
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
