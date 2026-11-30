package com.wegener.worldgen;

import com.mojang.serialization.MapCodec;
import com.wegener.Wegener;
import com.wegener.advancement.WegenerTrigger;
import java.util.function.Supplier;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.registries.Registries;
import com.wegener.terrain.macro.WegenerMacroDensity;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 世界生成注册入口（W0 底盘 + W2 气候群系源 + 地质放置过滤器 + 模组树种）。 */
public final class WegenerWorldGen {

    public static final DeferredRegister<MapCodec<? extends ChunkGenerator>> CHUNK_GENERATORS =
        DeferredRegister.create(Registries.CHUNK_GENERATOR, Wegener.MODID);

    public static final Supplier<MapCodec<WegenerChunkGenerator>> WEGENER_NOISE =
        CHUNK_GENERATORS.register("wegener_noise", () -> WegenerChunkGenerator.CODEC);

    public static final DeferredRegister<MapCodec<? extends DensityFunction>> DENSITY_FUNCTION_TYPES =
        DeferredRegister.create(Registries.DENSITY_FUNCTION_TYPE, Wegener.MODID);

    public static final Supplier<MapCodec<WegenerMacroDensity>> MACRO_HEIGHT =
        DENSITY_FUNCTION_TYPES.register("macro_height", () -> WegenerMacroDensity.CODEC.codec());

    public static final DeferredRegister<MapCodec<? extends BiomeSource>> BIOME_SOURCES =
        DeferredRegister.create(Registries.BIOME_SOURCE, Wegener.MODID);

    public static final Supplier<MapCodec<WegenerBiomeSource>> CLIMATE =
        BIOME_SOURCES.register("climate", () -> WegenerBiomeSource.CODEC);

    public static final DeferredRegister<PlacementModifierType<?>> PLACEMENT_MODIFIER_TYPES =
        DeferredRegister.create(Registries.PLACEMENT_MODIFIER_TYPE, Wegener.MODID);

    public static final Supplier<PlacementModifierType<GeologyPlacementFilter>> GEOLOGY_FILTER =
        PLACEMENT_MODIFIER_TYPES.register("geology_filter", () -> GeologyPlacementFilter.TYPE);

    public static final DeferredRegister<Feature<?>> FEATURES =
        DeferredRegister.create(Registries.FEATURE, Wegener.MODID);

    public static final Supplier<Feature<NoneFeatureConfiguration>> GIANT_REDWOOD =
        FEATURES.register("giant_redwood", () -> new WegenerTreeFeatures.GiantRedwoodFeature(NoneFeatureConfiguration.CODEC));

    public static final Supplier<Feature<NoneFeatureConfiguration>> YOUNG_REDWOOD =
        FEATURES.register("young_redwood", () -> new WegenerTreeFeatures.YoungRedwoodFeature(NoneFeatureConfiguration.CODEC));

    public static final Supplier<Feature<NoneFeatureConfiguration>> BOG_SPRUCE =
        FEATURES.register("bog_spruce", () -> new WegenerTreeFeatures.BogSpruceFeature(NoneFeatureConfiguration.CODEC));

    public static final DeferredRegister<CriterionTrigger<?>> TRIGGER_TYPES =
        DeferredRegister.create(Registries.TRIGGER_TYPE, Wegener.MODID);

    public static final Supplier<WegenerTrigger> GEOLOGY_EVENT_TRIGGER =
        TRIGGER_TYPES.register("geology_event", WegenerTrigger::new);

    private WegenerWorldGen() {}
}
