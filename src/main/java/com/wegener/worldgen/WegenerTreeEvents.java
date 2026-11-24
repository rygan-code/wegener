package com.wegener.worldgen;

import com.wegener.Wegener;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.neoforged.neoforge.event.level.BlockGrowFeatureEvent;

/**
 * 红杉群系专属云杉苗转化事件：
 * 仅在 {@code wegener:redwood_forest} 群系内种植云杉树苗（1×1 或 2×2）时，
 * 分别转化为年轻红杉或超级红杉巨木；在其他任何群系保持原版云杉生长。
 */
public final class WegenerTreeEvents {
    private WegenerTreeEvents() {}

    public static final ResourceKey<Biome> REDWOOD_FOREST_KEY = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "redwood_forest"));

    public static final ResourceKey<ConfiguredFeature<?, ?>> GIANT_REDWOOD_CF = ResourceKey.create(
        Registries.CONFIGURED_FEATURE, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "giant_redwood"));

    public static final ResourceKey<ConfiguredFeature<?, ?>> YOUNG_REDWOOD_CF = ResourceKey.create(
        Registries.CONFIGURED_FEATURE, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "young_redwood"));

    public static void onBlockGrowFeature(BlockGrowFeatureEvent event) {
        var featureHolder = event.getFeature();
        if (featureHolder == null) return;
        boolean isMegaSpruce = featureHolder.is(TreeFeatures.MEGA_SPRUCE) || featureHolder.is(TreeFeatures.MEGA_PINE);
        boolean isSingleSpruce = featureHolder.is(TreeFeatures.SPRUCE);
        if (!isMegaSpruce && !isSingleSpruce) return;
        var level = event.getLevel();
        var pos = event.getPos();
        boolean inRedwood = level.getBiome(pos).is(REDWOOD_FOREST_KEY);
        if (!inRedwood && isMegaSpruce) {
            for (int dz = -1; dz <= 1 && !inRedwood; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    if (level.getBiome(pos.offset(dx, 0, dz)).is(REDWOOD_FOREST_KEY)) {
                        inRedwood = true;
                        break;
                    }
                }
            }
        }
        if (!inRedwood) return;

        var targetKey = isMegaSpruce ? GIANT_REDWOOD_CF : YOUNG_REDWOOD_CF;
        level.registryAccess()
            .registryOrThrow(Registries.CONFIGURED_FEATURE)
            .getHolder(targetKey)
            .ifPresent(event::setFeature);
    }
}
