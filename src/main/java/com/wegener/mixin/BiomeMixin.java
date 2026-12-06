package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.GreatMarshColors;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.TundraColors;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.WaterFill;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateState;
import com.wegener.worldgen.WegenerClimateSync;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 双端气候降水—地面降雪统一及冻原动态三色草色呈色：
 * <ul>
 *   <li>通过 {@code warmEnoughToRain} 统一接管单人与专服的天空雨/雪判定、降雪与结冰门槛，直读 {@link MacroClimate#temperatureAtHeight} 与 {@link ClimateZone#snowLineTemp}，彻底淘汰群系强换补丁；</li>
 *   <li>冻原/冰缘寒漠三群系保持全高度 {@code shouldSnow}/{@code shouldFreeze} 解耦（防裸露冻原全白覆盖），同时天空雨雪跟随局地气温（{@code t <= 0.5 °C} 飘雪）；</li>
 *   <li>活火山地热核心（{@link MacroTerrain#inActiveVolcanoCore}）强制保持无雪液态降水，高山陡岩按 {@link WaterFill#alpineRockSnowPolicy} 分异留岩；</li>
 *   <li>用 {@link TundraColors#mixTundraGrass} 对冻原群系草方块执行空间三色混合。</li>
 * </ul>
 */
@Mixin(Biome.class)
public abstract class BiomeMixin {

    @Shadow
    @Final
    private BiomeSpecialEffects specialEffects;

    private static boolean isWegenerOverworld(LevelReader level) {
        if (level instanceof ServerLevel sl) {
            return sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator;
        }
        if (level instanceof WorldGenRegion wgr) {
            return wgr.getLevel().getChunkSource().getGenerator() instanceof WegenerChunkGenerator;
        }
        return false;
    }

    private static boolean isNonWegenerServerLevel(LevelReader level) {
        return (level instanceof ServerLevel || level instanceof WorldGenRegion) && !isWegenerOverworld(level);
    }

    private static boolean isAlpineExposedRock(Block b) {
        return b == Blocks.STONE || b == Blocks.ANDESITE || b == Blocks.TUFF
            || b == Blocks.DEEPSLATE || b == Blocks.COBBLED_DEEPSLATE
            || b == Blocks.COBBLESTONE || b == Blocks.DIORITE
            || b == Blocks.SMOOTH_BASALT || b == Blocks.BASALT
            || b == Blocks.BLACKSTONE || b == Blocks.CALCITE
            || b == Blocks.LIGHT_GRAY_TERRACOTTA;
    }

    @Inject(method = "warmEnoughToRain", at = @At("HEAD"), cancellable = true)
    private void wegener$warmEnoughToRain(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        Biome self = (Biome) (Object) this;
        if (!self.hasPrecipitation() || !WegenerClimateSync.isWegenerClimateActiveForBiomeQuery()) {
            return;
        }
        try {
            double t = MacroClimate.temperatureAtHeight(pos.getX(), pos.getZ(), pos.getY());
            if (MacroTerrain.isBoundTo(MacroClimate.seed()) && MacroTerrain.inActiveVolcanoCore(pos.getX(), pos.getZ())) {
                cir.setReturnValue(true);
                return;
            }
            var opt = specialEffects.getGrassColorOverride();
            if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
                cir.setReturnValue(t > 0.5);
                return;
            }
            if (self.getBaseTemperature() <= 0.0F && specialEffects.getWaterColor() == 3750089) {
                double tr = MacroClimate.riverTemperatureAtHeight(pos.getX(), pos.getZ(), pos.getY());
                cir.setReturnValue(tr > 0.0);
                return;
            }
            double p = MacroClimate.precipitation(pos.getX(), pos.getZ());
            double thresh = ClimateZone.snowfallTemp(p);
            if (self.getBaseTemperature() < 0.15F) {
                thresh = Math.min(0.0, thresh + 1.5);
            }
            cir.setReturnValue(t > thresh);
        } catch (IllegalStateException ignored) {
            return;
        }
    }

    @WrapMethod(method = "shouldSnow")
    private boolean wegener$tundraShouldSnow(LevelReader level, BlockPos pos, Operation<Boolean> original) {
        if (isNonWegenerServerLevel(level)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                return original.call(level, pos);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
        }
        var opt = specialEffects.getGrassColorOverride();
        if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
            return false;
        }
        try {
            if (MacroClimate.isBound() && isWegenerOverworld(level)) {
                double t = MacroClimate.temperatureAtHeight(pos.getX(), pos.getZ(), pos.getY());
                double p = MacroClimate.precipitation(pos.getX(), pos.getZ());
                double groundSnowThresh = ((Biome) (Object) this).getBaseTemperature() < 0.15F
                    ? Math.max(-2.0, ClimateZone.snowLineTemp(p))
                    : ClimateZone.snowLineTemp(p);
                if (t > groundSnowThresh) {
                    return false;
                }
            }
            if (pos.getY() >= 64 && MacroClimate.isBound() && isWegenerOverworld(level)) {
                Block below = level.getBlockState(pos.below()).getBlock();
                if (isAlpineExposedRock(below)) {
                    int policy = WaterFill.alpineRockSnowPolicy(pos.getX(), pos.getZ(), pos.getY() - 1);
                    if (policy == 0) {
                        return false;
                    }
                    if (policy == 1) {
                        double n = Relief.fbmPublic(
                            MacroClimate.seed() ^ 0xA1951L, pos.getX(), pos.getZ(), 14.0, 2, 0.5);
                        if (n < 0.28) {
                            return false;
                        }
                    }
                }
            }
        } catch (IllegalStateException ignored) {
            return original.call(level, pos);
        }
        return original.call(level, pos);
    }

    @WrapMethod(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z")
    private boolean wegener$tundraShouldFreeze(LevelReader level, BlockPos pos, boolean mustBeAtEdge, Operation<Boolean> original) {
        if (isNonWegenerServerLevel(level)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                return original.call(level, pos, mustBeAtEdge);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
        }
        try {
            var opt = specialEffects.getGrassColorOverride();
            if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
                if (!MacroClimate.isBound() || !isWegenerOverworld(level)) {
                    return false;
                }
                double tTundra = MacroClimate.temperatureAtHeight(pos.getX(), pos.getZ(), pos.getY());
                if (tTundra >= -4.5) {
                    return false;
                }
            }
            if (pos.getY() == 62 && MacroClimate.isBound() && isWegenerOverworld(level)
                    && com.wegener.worldgen.FrozenOceanPlanner.isOpenLeadWater(pos.getX(), pos.getZ())) {
                return false;
            }
            if (((Biome) (Object) this).getBaseTemperature() >= 0.15F && MacroClimate.isBound() && isWegenerOverworld(level)) {
                double t = MacroClimate.riverTemperatureAtHeight(pos.getX(), pos.getZ(), pos.getY());
                if (t > -2.0) {
                    return false;
                }
            }
        } catch (IllegalStateException ignored) {
            return original.call(level, pos, mustBeAtEdge);
        }
        return original.call(level, pos, mustBeAtEdge);
    }

    @Inject(method = "getGrassColor", at = @At("HEAD"), cancellable = true)
    private void wegener$tundraGrassColor(double x, double z, CallbackInfoReturnable<Integer> cir) {
        var opt = specialEffects.getGrassColorOverride();
        if (opt.isPresent()) {
            int base = opt.get();
            if (TundraColors.isTundraGrassSentinel(base)) {
                cir.setReturnValue(TundraColors.mixTundraGrass(base, x, z));
                return;
            }
            if (WegenerClimateSync.isWegenerClimateActiveForBiomeQuery()
                    && GreatMarshColors.isGreatMarshGrassSentinel(base)) {
                cir.setReturnValue(GreatMarshColors.mixGreatMarshGrass(base, x, z));
            }
        }
    }
}
