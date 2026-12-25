package com.wegener.worldgen;

import com.wegener.Wegener;
import java.util.List;
import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;

/**
 * 魏格纳 14 个自定义群系 {@link ResourceKey} 单一真相常量表（供地表涂装、植被群落、水生/火山生物与数据门禁共用）。
 */
public final class WegenerBiomes {
    private WegenerBiomes() {}

    public static final ResourceKey<Biome> ABYSSAL_TRENCH_OCEAN = of("abyssal_trench_ocean");
    public static final ResourceKey<Biome> ACTIVE_VOLCANO = of("active_volcano");
    public static final ResourceKey<Biome> BOREAL_BOG = of("boreal_bog");
    public static final ResourceKey<Biome> EXTINCT_VOLCANO = of("extinct_volcano");
    public static final ResourceKey<Biome> FOREST_TUNDRA = of("forest_tundra");
    public static final ResourceKey<Biome> GEOTHERMAL_CALDERA = of("geothermal_caldera");
    public static final ResourceKey<Biome> GREAT_MARSH = of("great_marsh");
    public static final ResourceKey<Biome> HYDROTHERMAL_RIDGE_OCEAN = of("hydrothermal_ridge_ocean");
    public static final ResourceKey<Biome> KELP_FOREST_OCEAN = of("kelp_forest_ocean");
    public static final ResourceKey<Biome> PERIGLACIAL_BARRENS = of("periglacial_barrens");
    public static final ResourceKey<Biome> REDWOOD_FOREST = of("redwood_forest");
    public static final ResourceKey<Biome> TEMPERATE_STEPPE = of("temperate_steppe");
    public static final ResourceKey<Biome> TUNDRA = of("tundra");
    public static final ResourceKey<Biome> VOLCANIC_ISLAND = of("volcanic_island");

    public static final List<ResourceKey<Biome>> ALL = List.of(
        ABYSSAL_TRENCH_OCEAN,
        ACTIVE_VOLCANO,
        BOREAL_BOG,
        EXTINCT_VOLCANO,
        FOREST_TUNDRA,
        GEOTHERMAL_CALDERA,
        GREAT_MARSH,
        HYDROTHERMAL_RIDGE_OCEAN,
        KELP_FOREST_OCEAN,
        PERIGLACIAL_BARRENS,
        REDWOOD_FOREST,
        TEMPERATE_STEPPE,
        TUNDRA,
        VOLCANIC_ISLAND
    );

    private static final Set<ResourceKey<Biome>> ALL_SET = Set.copyOf(ALL);

    public static ResourceKey<Biome> of(String path) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, path));
    }

    public static boolean isCustomBiome(ResourceKey<Biome> key) {
        return key != null && ALL_SET.contains(key);
    }
}
