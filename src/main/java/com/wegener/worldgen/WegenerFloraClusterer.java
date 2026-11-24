package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import com.wegener.climate.MacroClimate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 全主世界（仅 {@code WegenerChunkGenerator} 维度）生态团簇化草本装饰器：
 * 替代原版 {@code RandomPatchFeature} 均匀撒点，按 {@link FloraClusterField} 的双尺度风向拉长团簇、
 * 核—缘高矮分层、局部微地形凹凸、水边湿润带与林冠荫蔽度真实成簇分布。
 */
public final class WegenerFloraClusterer {
    private WegenerFloraClusterer() {}

    private static final ResourceKey<Biome> K_BOREAL_BOG = modBiome("boreal_bog");
    private static final ResourceKey<Biome> K_TEMPERATE_STEPPE = modBiome("temperate_steppe");
    private static final ResourceKey<Biome> K_REDWOOD_FOREST = modBiome("redwood_forest");
    private static final ResourceKey<Biome> K_EXTINCT_VOLCANO = modBiome("extinct_volcano");
    private static final ResourceKey<Biome> K_VOLCANIC_ISLAND = modBiome("volcanic_island");
    private static final ResourceKey<Biome> K_GEOTHERMAL_CALDERA = modBiome("geothermal_caldera");
    private static final ResourceKey<Biome> K_FOREST_TUNDRA = modBiome("forest_tundra");
    private static final ResourceKey<Biome> K_TUNDRA = modBiome("tundra");

    private static ResourceKey<Biome> modBiome(String path) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", path));
    }

    private enum Profile {
        NONE(1.0),
        PLAINS(0.54),
        MEADOW(0.47),
        STEPPE(0.50),
        SAVANNA(0.56),
        FOREST(0.55),
        TAIGA(0.51),
        REDWOOD(0.47),
        JUNGLE(0.42),
        SWAMP(0.49),
        BOREAL_BOG(0.50),
        SPARSE_HILLS(0.61);

        final double threshold;
        Profile(double threshold) { this.threshold = threshold; }
    }

    /** 在 {@code applyBiomeDecoration} 后置流程内按团簇生态规律种植草本。 */
    public static void decorate(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight();

        int[][] surfH = new int[16][16];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                surfH[lz][lx] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
            }
        }

        Profile[][] qProf = new Profile[4][4];
        boolean anyActive = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int sy = Math.max(minBuildY, surfH[qz << 2][qx << 2]);
                Profile p = profileOf(chunk.getNoiseBiome((x0 >> 2) + qx, sy >> 2, (z0 >> 2) + qz));
                qProf[qz][qx] = p;
                if (p != Profile.NONE) anyActive = true;
            }
        }
        if (!anyActive) return;

        boolean[][] hasWater = new boolean[16][16];
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int y0 = surfH[lz][lx];
                var st0 = y0 >= minBuildY ? chunk.getBlockState(bp.set(wx, y0, wz)) : Blocks.AIR.defaultBlockState();
                var st1 = y0 + 1 < maxBuildY ? chunk.getBlockState(bp.set(wx, y0 + 1, wz)) : Blocks.AIR.defaultBlockState();
                hasWater[lz][lx] = st1.is(Blocks.WATER) || st1.is(Blocks.ICE)
                    || !st1.getFluidState().isEmpty() || st0.is(Blocks.ICE);
            }
        }

        double[] wind = MacroClimate.windUpwindPublic(z0 + 8.0);
        Block featherGrass = WegenerBlocks.FEATHER_GRASS.get();
        Block cottongrass = WegenerBlocks.COTTONGRASS.get();
        Block peatBlock = WegenerBlocks.PEAT_BLOCK.get();

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                Profile prof = qProf[lz >> 2][lx >> 2];
                if (prof == Profile.NONE) continue;
                int y0 = surfH[lz][lx];
                if (y0 < 63 || y0 >= maxBuildY - 3 || hasWater[lz][lx]) continue;
                int wx = x0 + lx;

                BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
                if (!isSupportedSoil(ground, prof, peatBlock)) continue;
                if (!chunk.getBlockState(bp.set(wx, y0 + 1, wz)).isAir()) continue;

                int xm = surfH[lz][Math.max(0, lx - 1)];
                int xp = surfH[lz][Math.min(15, lx + 1)];
                int zm = surfH[Math.max(0, lz - 1)][lx];
                int zp = surfH[Math.min(15, lz + 1)][lx];
                double concavity = Math.max(-1.0, Math.min(1.0, (0.25 * (xm + xp + zm + zp) - y0) * 0.45));

                double moistureBoost = nearWater(hasWater, lx, lz) ? 1.0 : 0.0;
                boolean shaded = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) > y0 + 2;

                double score = FloraClusterField.clusterScore(seed, wx, wz, wind[0], wind[1], concavity, moistureBoost);
                int zone = FloraClusterField.clusterZone(seed, wx, wz, score, prof.threshold);
                if (zone == 0) continue;

                double roll = FloraClusterField.hash01(seed, wx, wz, 0xF10A4L);
                Block plant = pickSpecies(prof, zone, shaded, ground, peatBlock, featherGrass, cottongrass,
                    concavity, moistureBoost, roll);
                placePlant(chunk, bp, wx, y0, wz, maxBuildY, plant);
            }
        }
    }

    private static Profile profileOf(Holder<Biome> bh) {
        if (bh.is(K_BOREAL_BOG)) return Profile.BOREAL_BOG;
        if (bh.is(K_TEMPERATE_STEPPE)) return Profile.STEPPE;
        if (bh.is(K_REDWOOD_FOREST) || bh.is(Biomes.OLD_GROWTH_PINE_TAIGA) || bh.is(Biomes.OLD_GROWTH_SPRUCE_TAIGA)) {
            return Profile.REDWOOD;
        }
        if (bh.is(Biomes.PLAINS) || bh.is(Biomes.SUNFLOWER_PLAINS)) return Profile.PLAINS;
        if (bh.is(Biomes.MEADOW) || bh.is(Biomes.CHERRY_GROVE)) return Profile.MEADOW;
        if (bh.is(Biomes.SAVANNA) || bh.is(Biomes.SAVANNA_PLATEAU) || bh.is(Biomes.WINDSWEPT_SAVANNA)) {
            return Profile.SAVANNA;
        }
        if (bh.is(Biomes.FOREST) || bh.is(Biomes.FLOWER_FOREST) || bh.is(Biomes.BIRCH_FOREST)
                || bh.is(Biomes.OLD_GROWTH_BIRCH_FOREST) || bh.is(Biomes.DARK_FOREST)) {
            return Profile.FOREST;
        }
        if (bh.is(Biomes.TAIGA) || bh.is(Biomes.SNOWY_TAIGA) || bh.is(Biomes.GROVE) || bh.is(K_GEOTHERMAL_CALDERA)) {
            return Profile.TAIGA;
        }
        if (bh.is(Biomes.JUNGLE) || bh.is(Biomes.BAMBOO_JUNGLE) || bh.is(Biomes.SPARSE_JUNGLE)) {
            return Profile.JUNGLE;
        }
        if (bh.is(Biomes.SWAMP) || bh.is(Biomes.MANGROVE_SWAMP)) return Profile.SWAMP;
        if (bh.is(K_EXTINCT_VOLCANO) || bh.is(K_VOLCANIC_ISLAND) || bh.is(K_FOREST_TUNDRA) || bh.is(K_TUNDRA)
                || bh.is(Biomes.WINDSWEPT_HILLS) || bh.is(Biomes.WINDSWEPT_GRAVELLY_HILLS)
                || bh.is(Biomes.WINDSWEPT_FOREST) || bh.is(Biomes.BADLANDS)
                || bh.is(Biomes.WOODED_BADLANDS) || bh.is(Biomes.ERODED_BADLANDS)) {
            return Profile.SPARSE_HILLS;
        }
        return Profile.NONE;
    }

    private static boolean isSupportedSoil(BlockState st, Profile prof, Block peatBlock) {
        if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
                || st.is(Blocks.PODZOL) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK)) {
            return true;
        }
        return (prof == Profile.BOREAL_BOG || prof == Profile.SWAMP)
            && (st.is(peatBlock) || st.is(Blocks.MUD) || st.is(Blocks.MUDDY_MANGROVE_ROOTS));
    }

    private static boolean nearWater(boolean[][] hasWater, int lx, int lz) {
        int xMin = Math.max(0, lx - 2), xMax = Math.min(15, lx + 2);
        int zMin = Math.max(0, lz - 2), zMax = Math.min(15, lz + 2);
        for (int z = zMin; z <= zMax; z++) {
            for (int x = xMin; x <= xMax; x++) {
                if (hasWater[z][x]) return true;
            }
        }
        return false;
    }

    private static Block pickSpecies(Profile prof, int zone, boolean shaded, BlockState ground,
                                     Block peatBlock, Block featherGrass, Block cottongrass,
                                     double concavity, double moistureBoost, double r) {
        switch (prof) {
            case PLAINS:
                return (zone == 3 && r < 0.55) ? Blocks.TALL_GRASS : Blocks.SHORT_GRASS;
            case MEADOW:
                return (zone == 3 && r < 0.65) ? Blocks.TALL_GRASS : Blocks.SHORT_GRASS;
            case STEPPE:
                if (zone == 3) {
                    if ((moistureBoost > 0.5 || concavity > 0.15) && r < 0.22) return Blocks.TALL_GRASS;
                    return r < 0.85 ? featherGrass : Blocks.SHORT_GRASS;
                }
                if (zone == 2) return r < 0.60 ? featherGrass : Blocks.SHORT_GRASS;
                return r < 0.35 ? featherGrass : Blocks.SHORT_GRASS;
            case SAVANNA:
                return (zone == 3 && r < 0.58) ? Blocks.TALL_GRASS : Blocks.SHORT_GRASS;
            case FOREST:
                if (shaded) {
                    if (zone == 3 && r < 0.22) return Blocks.LARGE_FERN;
                    return r < 0.66 ? Blocks.FERN : Blocks.SHORT_GRASS;
                }
                return (zone == 3 && r < 0.40) ? Blocks.TALL_GRASS : Blocks.SHORT_GRASS;
            case TAIGA:
            case REDWOOD:
                if (zone == 3) {
                    return r < 0.52 ? Blocks.LARGE_FERN : (r < 0.88 ? Blocks.FERN : Blocks.SHORT_GRASS);
                }
                return r < 0.68 ? Blocks.FERN : Blocks.SHORT_GRASS;
            case JUNGLE:
                if (zone == 3) {
                    return r < 0.45 ? Blocks.LARGE_FERN : (r < 0.75 ? Blocks.TALL_GRASS : Blocks.FERN);
                }
                return r < 0.55 ? Blocks.FERN : Blocks.SHORT_GRASS;
            case SWAMP:
                if (zone == 3) {
                    return r < 0.48 ? Blocks.TALL_GRASS : (r < 0.80 ? Blocks.SHORT_GRASS : Blocks.FERN);
                }
                return r < 0.70 ? Blocks.SHORT_GRASS : Blocks.FERN;
            case BOREAL_BOG: {
                boolean wetSoil = ground.is(peatBlock) || ground.is(Blocks.MUD) || ground.is(Blocks.MUDDY_MANGROVE_ROOTS);
                if (zone == 3) {
                    if (wetSoil) {
                        return r < 0.52 ? cottongrass
                            : (r < 0.80 ? Blocks.FERN
                            : (r < 0.92 ? Blocks.LARGE_FERN : Blocks.SHORT_GRASS));
                    }
                    return r < 0.38 ? Blocks.FERN
                        : (r < 0.66 ? cottongrass
                        : (r < 0.90 ? Blocks.SHORT_GRASS : Blocks.MOSS_CARPET));
                }
                return r < 0.38 ? Blocks.FERN
                    : (r < 0.70 ? Blocks.SHORT_GRASS
                    : (r < 0.88 ? cottongrass
                    : (r < 0.96 ? Blocks.MOSS_CARPET
                    : (r < 0.98 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM))));
            }
            case SPARSE_HILLS:
            default:
                if (zone == 3) return r < 0.70 ? Blocks.SHORT_GRASS : Blocks.FERN;
                return r < 0.78 ? Blocks.SHORT_GRASS : Blocks.FERN;
        }
    }

    private static void placePlant(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                   int wx, int y0, int wz, int maxBuildY, Block plant) {
        if (plant == Blocks.TALL_GRASS || plant == Blocks.LARGE_FERN) {
            if (y0 + 2 < maxBuildY && chunk.getBlockState(bp.set(wx, y0 + 2, wz)).isAir()) {
                chunk.setBlockState(bp.set(wx, y0 + 1, wz),
                    plant.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER), false);
                chunk.setBlockState(bp.set(wx, y0 + 2, wz),
                    plant.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), false);
                return;
            }
            Block fallback = plant == Blocks.LARGE_FERN ? Blocks.FERN : Blocks.SHORT_GRASS;
            chunk.setBlockState(bp.set(wx, y0 + 1, wz), fallback.defaultBlockState(), false);
            return;
        }
        chunk.setBlockState(bp.set(wx, y0 + 1, wz), plant.defaultBlockState(), false);
    }
}
