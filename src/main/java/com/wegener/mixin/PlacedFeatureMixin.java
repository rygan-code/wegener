package com.wegener.mixin;

import com.wegener.worldgen.WegenerChunkGenerator;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 仅在 {@link WegenerChunkGenerator} 维度执行地物装饰时，精准屏蔽被地质成矿与深岩浆系统接管的原版矿石与浅表岩浆；
 * 原版、超平坦、放大化、巨型生物群系等非魏格纳世界完整保留全部原版矿石与岩浆。
 */
@Mixin(PlacedFeature.class)
public abstract class PlacedFeatureMixin {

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
        ResourceLocation.withDefaultNamespace("spring_lava"),
        ResourceLocation.withDefaultNamespace("spring_lava_frozen"),
        ResourceLocation.withDefaultNamespace("spring_water"),
        ResourceLocation.withDefaultNamespace("amethyst_geode"),
        ResourceLocation.withDefaultNamespace("iceberg_packed"),
        ResourceLocation.withDefaultNamespace("iceberg_blue"),
        ResourceLocation.withDefaultNamespace("blue_ice"),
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
        ResourceLocation.fromNamespaceAndPath("wegener", "patch_feather_grass"),
        ResourceLocation.fromNamespaceAndPath("wegener", "patch_cottongrass")
    );

    private static volatile Registry<PlacedFeature> cachedRegistry;
    private static volatile Set<PlacedFeature> cachedSuppressed = Set.of();

    private static synchronized Set<PlacedFeature> resolveSuppressed(Registry<PlacedFeature> registry) {
        if (cachedRegistry == registry) {
            return cachedSuppressed;
        }
        ReferenceOpenHashSet<PlacedFeature> set = new ReferenceOpenHashSet<>(SUPPRESSED_IN_WEGENER.size() * 2);
        for (ResourceLocation key : SUPPRESSED_IN_WEGENER) {
            PlacedFeature feature = registry.get(key);
            if (feature != null) {
                set.add(feature);
            }
        }
        cachedSuppressed = set;
        cachedRegistry = registry;
        return set;
    }

    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"), cancellable = true)
    private void wegener$suppressVanillaOresAndSurfaceLava(WorldGenLevel level, ChunkGenerator generator,
                                                          RandomSource random, BlockPos pos,
                                                          CallbackInfoReturnable<Boolean> cir) {
        if (!(generator instanceof WegenerChunkGenerator)) {
            return;
        }
        Registry<PlacedFeature> registry = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        Set<PlacedFeature> suppressed = cachedRegistry == registry ? cachedSuppressed : resolveSuppressed(registry);
        if (suppressed.contains((PlacedFeature) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
