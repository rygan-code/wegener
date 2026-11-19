package com.wegener.mixin;

import com.wegener.climate.TundraColors;
import net.minecraft.core.BlockPos;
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
 * 冻原/冰缘寒漠群系的天气—地面解耦与动态三色草色呈色：
 * <ul>
 *   <li>保留 {@code temperature < 0.15} 使高纬天空中降水表现为飘雪；</li>
 *   <li>在任意海拔（全高度解耦，含 {@code y >= 230} 高原冻原/冰缘荒原）阻止原版 {@code shouldSnow}/{@code shouldFreeze} 在挂机或生成时把裸露冻原草丘全白覆盖或全塘冻死（风积残雪与岸冰由区块后处理按纬度冷度精确定向铺设）；</li>
 *   <li>用 {@link TundraColors#mixTundraGrass} 对冻原群系草方块执行空间三色混合。</li>
 * </ul>
 */
@Mixin(Biome.class)
public abstract class BiomeMixin {

    @Shadow
    @Final
    private BiomeSpecialEffects specialEffects;

    @Inject(method = "shouldSnow", at = @At("HEAD"), cancellable = true)
    private void wegener$tundraShouldSnow(LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        var opt = specialEffects.getGrassColorOverride();
        if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z", at = @At("HEAD"), cancellable = true)
    private void wegener$tundraShouldFreeze(LevelReader level, BlockPos pos, boolean mustBeAtEdge, CallbackInfoReturnable<Boolean> cir) {
        var opt = specialEffects.getGrassColorOverride();
        if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
            cir.setReturnValue(false);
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
