package com.wegener.worldgen;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * Shared registry cache for suppressed vanilla features in {@link WegenerChunkGenerator} dimensions,
 * kept out of the mixin class so lifecycle hooks can release old world registries cleanly.
 */
public final class WegenerFeatureFilters {
    private static final Set<ResourceLocation> SUPPRESSED_IN_WEGENER = Set.of(
        ResourceLocation.withDefaultNamespace("ore_coal_upper"),
        ResourceLocation.withDefaultNamespace("ore_coal_lower"),
        ResourceLocation.withDefaultNamespace("ore_iron_upper"),
        ResourceLocation.withDefaultNamespace("ore_iron_middle"),
        ResourceLocation.withDefaultNamespace("ore_iron_small"),
        ResourceLocation.withDefaultNamespace("ore_gold"),
        ResourceLocation.withDefaultNamespace("ore_gold_lower"),
        ResourceLocation.withDefaultNamespace("ore_gold_extra"),
        ResourceLocation.withDefaultNamespace("ore_redstone"),
        ResourceLocation.withDefaultNamespace("ore_redstone_lower"),
        ResourceLocation.withDefaultNamespace("ore_diamond"),
        ResourceLocation.withDefaultNamespace("ore_diamond_medium"),
        ResourceLocation.withDefaultNamespace("ore_diamond_large"),
        ResourceLocation.withDefaultNamespace("ore_diamond_buried"),
        ResourceLocation.withDefaultNamespace("ore_lapis"),
        ResourceLocation.withDefaultNamespace("ore_lapis_buried"),
        ResourceLocation.withDefaultNamespace("ore_copper"),
        ResourceLocation.withDefaultNamespace("ore_copper_large"),
        ResourceLocation.withDefaultNamespace("ore_emerald"),
        ResourceLocation.withDefaultNamespace("lake_lava_surface"),
        ResourceLocation.withDefaultNamespace("lake_lava_underground"),
        ResourceLocation.withDefaultNamespace("spring_lava"),
        ResourceLocation.withDefaultNamespace("spring_lava_frozen"),
        ResourceLocation.withDefaultNamespace("underwater_magma"),
        ResourceLocation.withDefaultNamespace("spring_water"),
        ResourceLocation.withDefaultNamespace("amethyst_geode"),
        ResourceLocation.withDefaultNamespace("iceberg_packed"),
        ResourceLocation.withDefaultNamespace("iceberg_blue"),
        ResourceLocation.withDefaultNamespace("blue_ice"),
        ResourceLocation.withDefaultNamespace("ice_spike"),
        ResourceLocation.withDefaultNamespace("ice_patch"),
        ResourceLocation.withDefaultNamespace("patch_grass_plain"),
        ResourceLocation.withDefaultNamespace("patch_grass_forest"),
        ResourceLocation.withDefaultNamespace("patch_grass_normal"),
        ResourceLocation.withDefaultNamespace("patch_grass_savanna"),
        ResourceLocation.withDefaultNamespace("patch_grass_taiga"),
        ResourceLocation.withDefaultNamespace("patch_grass_taiga_2"),
        ResourceLocation.withDefaultNamespace("patch_taiga_grass"),
        ResourceLocation.withDefaultNamespace("patch_grass_jungle"),
        ResourceLocation.withDefaultNamespace("patch_grass_badlands"),
        ResourceLocation.withDefaultNamespace("patch_tall_grass"),
        ResourceLocation.withDefaultNamespace("patch_tall_grass_2"),
        ResourceLocation.withDefaultNamespace("patch_large_fern"),
        ResourceLocation.withDefaultNamespace("seagrass_river"),
        ResourceLocation.withDefaultNamespace("seagrass_swamp"),
        ResourceLocation.withDefaultNamespace("seagrass_warm"),
        ResourceLocation.withDefaultNamespace("seagrass_normal"),
        ResourceLocation.withDefaultNamespace("seagrass_cold"),
        ResourceLocation.withDefaultNamespace("seagrass_simple"),
        ResourceLocation.withDefaultNamespace("seagrass_deep"),
        ResourceLocation.withDefaultNamespace("seagrass_deep_warm"),
        ResourceLocation.withDefaultNamespace("seagrass_deep_cold"),
        ResourceLocation.withDefaultNamespace("kelp_cold"),
        ResourceLocation.withDefaultNamespace("kelp_warm"),
        ResourceLocation.withDefaultNamespace("patch_waterlily"),
        ResourceLocation.withDefaultNamespace("patch_dead_bush"),
        ResourceLocation.withDefaultNamespace("patch_dead_bush_2"),
        ResourceLocation.withDefaultNamespace("patch_dead_bush_badlands"),
        ResourceLocation.withDefaultNamespace("patch_sugar_cane"),
        ResourceLocation.withDefaultNamespace("patch_sugar_cane_badlands"),
        ResourceLocation.withDefaultNamespace("patch_sugar_cane_desert"),
        ResourceLocation.withDefaultNamespace("patch_sugar_cane_swamp"),
        ResourceLocation.withDefaultNamespace("patch_berry_common"),
        ResourceLocation.withDefaultNamespace("patch_berry_rare"),
        ResourceLocation.withDefaultNamespace("ore_granite_upper"),
        ResourceLocation.withDefaultNamespace("ore_granite_lower"),
        ResourceLocation.withDefaultNamespace("ore_diorite_upper"),
        ResourceLocation.withDefaultNamespace("ore_diorite_lower"),
        ResourceLocation.withDefaultNamespace("ore_andesite_upper"),
        ResourceLocation.withDefaultNamespace("ore_andesite_lower"),
        ResourceLocation.withDefaultNamespace("ore_tuff"),
        ResourceLocation.withDefaultNamespace("ore_dirt"),
        ResourceLocation.withDefaultNamespace("ore_gravel"),
        ResourceLocation.withDefaultNamespace("disk_sand"),
        ResourceLocation.withDefaultNamespace("disk_clay"),
        ResourceLocation.withDefaultNamespace("disk_gravel"),
        ResourceLocation.fromNamespaceAndPath("wegener", "patch_feather_grass"),
        ResourceLocation.fromNamespaceAndPath("wegener", "patch_cottongrass")
    );

    private record Cache(Registry<PlacedFeature> registry, Set<PlacedFeature> suppressed) {}

    private static volatile Cache cache;

    private WegenerFeatureFilters() {}

    public static boolean isSuppressed(WorldGenLevel level, PlacedFeature feature) {
        Registry<PlacedFeature> registry = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        Cache c = cache;
        Set<PlacedFeature> suppressed = (c != null && c.registry() == registry) ? c.suppressed() : resolveSuppressed(registry);
        return suppressed.contains(feature);
    }

    private static synchronized Set<PlacedFeature> resolveSuppressed(Registry<PlacedFeature> registry) {
        Cache c = cache;
        if (c != null && c.registry() == registry) {
            return c.suppressed();
        }
        ReferenceOpenHashSet<PlacedFeature> set = new ReferenceOpenHashSet<>(SUPPRESSED_IN_WEGENER.size() * 2);
        for (ResourceLocation key : SUPPRESSED_IN_WEGENER) {
            PlacedFeature feature = registry.get(key);
            if (feature != null) {
                set.add(feature);
            }
        }
        cache = new Cache(registry, set);
        return set;
    }

    public static synchronized void clearCache() {
        cache = null;
    }
}
