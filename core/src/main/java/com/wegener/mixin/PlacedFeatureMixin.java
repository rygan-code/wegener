package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.WegenerConfig;
import com.wegener.api.WegenerOreCompatApi;
import com.wegener.api.WegenerOreCompatApi.EvaluationResult;
import com.wegener.api.WegenerOreCompatApi.OreCompatRule;
import com.wegener.erosion.MacroErosion;
import com.wegener.util.GeoMath;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerFeatureFilters;
import com.wegener.worldgen.WegenerOreCompatLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * 仅在 {@link WegenerChunkGenerator} 维度执行地物装饰时：
 * <ul>
 *   <li>精准屏蔽被地质成矿与深岩浆系统接管的原版矿石与浅表岩浆；</li>
 *   <li>按 {@link WegenerOreCompatApi} 对已安装的第三方模组矿石执行地质成矿省重塑（主矿省倍增 + 高山露头延展、
 *       非目标陆壳痕量防软锁、荒瘠洋壳归零）；</li>
 *   <li>原版、超平坦、下界、末地等非魏格纳世界完全零介入。</li>
 * </ul>
 */
@Mixin(PlacedFeature.class)
public abstract class PlacedFeatureMixin {

    @Unique
    private static final ThreadLocal<Boolean> WEGENER_IN_ORE_COMPAT = new ThreadLocal<>();

    @WrapMethod(method = "placeWithBiomeCheck")
    private boolean wegener$filterAndRemapOres(WorldGenLevel level, ChunkGenerator generator,
                                               RandomSource random, BlockPos pos,
                                               Operation<Boolean> original) {
        if (!(generator instanceof WegenerChunkGenerator)) {
            return original.call(level, generator, random, pos);
        }
        PlacedFeature self = (PlacedFeature) (Object) this;
        if (WegenerFeatureFilters.isSuppressed(level, self)) {
            return false;
        }
        if (!WegenerConfig.enableModOreCompat() || Boolean.TRUE.equals(WEGENER_IN_ORE_COMPAT.get())) {
            return original.call(level, generator, random, pos);
        }
        WegenerOreCompatLoader.MatchedFeature matched = WegenerOreCompatLoader.matchFeature(level, self);
        if (matched == null) {
            return original.call(level, generator, random, pos);
        }
        OreCompatRule rule = matched.rule();

        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        long seed = level.getSeed();
        EvaluationResult res = WegenerOreCompatApi.evaluateChunk(
            rule, seed, cx, cz, WegenerConfig.modOreCompatBackgroundScale());
        if (res.basePasses() <= 0) {
            return false;
        }

        boolean anyPlaced = false;
        WEGENER_IN_ORE_COMPAT.set(Boolean.TRUE);
        try {
            for (int i = 0; i < res.basePasses(); i++) {
                if (original.call(level, generator, random, pos)) {
                    anyPlaced = true;
                }
            }
            // 高世界（Y > 104）造山/斑岩/夕卡岩山区露头延展：直接复用该模组自带 ConfiguredFeature 向上投射
            if (res.mountainExtraPasses() > 0 && res.mountainMaxY() > 82) {
                var cfHolder = self.feature();
                if (cfHolder != null && cfHolder.isBound() && cfHolder.value().config() instanceof OreConfiguration) {
                    int x0 = cx << 4, z0 = cz << 4;
                    double surfY = MacroErosion.finalHeight(x0 + 8, z0 + 8);
                    int hiTop = Math.min((int) Math.floor(surfY) - 4, res.mountainMaxY());
                    if (surfY > 104.0 && hiTop >= 78) {
                        long mSalt = seed ^ matched.featureSalt() ^ (rule.id().hashCode() * 0xBF58476D1CE4E5B9L) ^ 0x4D7A01L;
                        for (int k = 0; k < res.mountainExtraPasses(); k++) {
                            int ox = x0 + (int) Math.floor(GeoMath.hash01(mSalt + k * 31L, cx, cz) * 16.0);
                            int oz = z0 + (int) Math.floor(GeoMath.hash01(mSalt + k * 31L + 7L, cx, cz) * 16.0);
                            int oy = 76 + (int) Math.floor(GeoMath.hash01(mSalt + k * 31L + 13L, cx, cz) * (hiTop - 75));
                            if (cfHolder.value().place(level, generator, random, new BlockPos(ox, oy, oz))) {
                                anyPlaced = true;
                            }
                        }
                    }
                }
            }
        } finally {
            WEGENER_IN_ORE_COMPAT.remove();
        }
        return anyPlaced;
    }
}
