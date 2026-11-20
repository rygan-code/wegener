package com.wegener.mixin;

import com.wegener.climate.MacroClimate;
import com.wegener.climate.TundraColors;
import com.wegener.worldgen.WegenerChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 冻原/冰缘寒漠群系的天气—地面解耦与动态三色草色呈色，同时屏蔽温带山丘在海平面气温偏低处的原版海拔假积雪：
 * <ul>
 *   <li>保留 {@code temperature < 0.15} 使高纬天空中降水表现为飘雪；</li>
 *   <li>在任意海拔（全高度解耦，含 {@code y >= 230} 高原冻原/冰缘荒原）阻止原版 {@code shouldSnow}/{@code shouldFreeze} 在挂机或生成时把裸露冻原草丘全白覆盖或全塘冻死（风积残雪与岸冰由区块后处理按纬度冷度精确定向铺设）；</li>
 *   <li>对基础温度 {@code >= 0.15F} 的非寒冷群系，结合 {@link MacroClimate#temperatureAtHeight} 阻止温带丘陵（如 {@code y ≈ 113} 风蚀沙砾丘陵）因原版每格 0.00125 递减跌破 0.15 阈值而被错刷积雪结冰；</li>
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

    @Inject(method = "shouldSnow", at = @At("HEAD"), cancellable = true)
    private void wegener$tundraShouldSnow(LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        var opt = specialEffects.getGrassColorOverride();
        if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
            cir.setReturnValue(false);
            return;
        }
        if (((Biome) (Object) this).getBaseTemperature() >= 0.15F && MacroClimate.isBound() && isWegenerOverworld(level)) {
            if (MacroClimate.temperatureAtHeight(pos.getX(), pos.getZ(), pos.getY()) > -1.5) {
                cir.setReturnValue(false);
            }
        }
    }

    @Inject(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z", at = @At("HEAD"), cancellable = true)
    private void wegener$tundraShouldFreeze(LevelReader level, BlockPos pos, boolean mustBeAtEdge, CallbackInfoReturnable<Boolean> cir) {
        var opt = specialEffects.getGrassColorOverride();
        if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
            cir.setReturnValue(false);
            return;
        }
        if (((Biome) (Object) this).getBaseTemperature() >= 0.15F && MacroClimate.isBound() && isWegenerOverworld(level)) {
            if (MacroClimate.temperatureAtHeight(pos.getX(), pos.getZ(), pos.getY()) > -1.5) {
                cir.setReturnValue(false);
            }
        }
    }

    @Inject(method = "getGrassColor", at = @At("HEAD"), cancellable = true)
    private void wegener$tundraGrassColor(double x, double z, CallbackInfoReturnable<Integer> cir) {
        var opt = specialEffects.getGrassColorOverride();
        if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
            cir.setReturnValue(TundraColors.mixTundraGrass(opt.get(), x, z));
        }
    }
}
