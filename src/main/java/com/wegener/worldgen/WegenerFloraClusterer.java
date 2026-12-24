package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 全主世界（仅 {@code WegenerChunkGenerator} 维度）生态团簇化草本装饰器：
 * 替代原版 {@code RandomPatchFeature} 均匀撒点，按 {@link FloraClusterField} 的双尺度风向拉长团簇、
 * 核—缘高矮分层、局部微地形凹凸/坡度/阴阳坡、水边湿润带与林冠荫蔽度真实成簇分布，
 * 并沿干旱/半干旱区河溪廊道种植河岸廊林。
 */
public final class WegenerFloraClusterer {
    private WegenerFloraClusterer() {}

    private static final ResourceKey<Biome> K_BOREAL_BOG = modBiome("boreal_bog");
    private static final ResourceKey<Biome> K_GREAT_MARSH = modBiome("great_marsh");
    private static final ResourceKey<Biome> K_TEMPERATE_STEPPE = modBiome("temperate_steppe");
    private static final ResourceKey<Biome> K_REDWOOD_FOREST = modBiome("redwood_forest");
    private static final ResourceKey<Biome> K_EXTINCT_VOLCANO = modBiome("extinct_volcano");
    private static final ResourceKey<Biome> K_VOLCANIC_ISLAND = modBiome("volcanic_island");
    private static final ResourceKey<Biome> K_GEOTHERMAL_CALDERA = modBiome("geothermal_caldera");
    private static final ResourceKey<Biome> K_PERIGLACIAL_BARRENS = modBiome("periglacial_barrens");

    private static ResourceKey<Biome> modBiome(String path) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", path));
    }

    private enum Profile {
        NONE(1.0),
        PLAINS(0.54),
        MEADOW(0.47),
        // Wave 4F (Branch 7): 新增群系草本门槛回调对齐原版 Minecraft 舒朗视觉（STEPPE/REDWOOD/GREAT_MARSH/BOREAL_BOG）
        STEPPE(0.58),
        SAVANNA(0.56),
        FOREST(0.55),
        TAIGA(0.51),
        REDWOOD(0.55),
        JUNGLE(0.42),
        SWAMP(0.49),
        GREAT_MARSH(0.56),
        BOREAL_BOG(0.56),
        SPARSE_HILLS(0.61),
        WOODED_BADLANDS(0.61),
        BADLANDS_ARID(0.66),
        ERODED_BADLANDS_ARID(0.70),
        DESERT_SCRUB(0.66);

        final double threshold;
        Profile(double threshold) { this.threshold = threshold; }
    }

    /** 在 {@code applyBiomeDecoration} 后置流程内先补植干旱河谷廊林，再按团簇生态规律种植草本。 */
    public static void decorate(long seed, WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                BlockPos.MutableBlockPos bp) {
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight();

        // 先行 4×4 群系早退探测：海洋、冻原与湿润无草群系零跨区块读取
        Profile[][] qProf = new Profile[4][4];
        boolean anyActive = false;
        int maxQ = minBuildY;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int qy = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, qx << 2, qz << 2);
                if (qy > maxQ) maxQ = qy;
                Profile p = profileOf(chunk.getNoiseBiome((x0 >> 2) + qx, Math.max(minBuildY, qy) >> 2, (z0 >> 2) + qz));
                qProf[qz][qx] = p;
                if (p != Profile.NONE) anyActive = true;
            }
        }
        boolean mayHaveRiparian = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0) < 0.40 && maxQ >= 62;
        boolean mayHaveRiverIsland = maxQ >= 63 && chunkMayHaveRiverIsland(x0, z0);
        if (!anyActive && !mayHaveRiparian && !mayHaveRiverIsland) return;

        if (!anyActive && !mayHaveRiverIsland) {
            decorateRiparianOnly(seed, level, chunk, x0, z0, minBuildY, maxBuildY, bp);
            return;
        }

        // [-1..16] 含 1 格邻域地面高（穿落树冠木叶并探测抬岸覆土），保证区块接缝坡度与凹凸度连续
        int[][] surfH = new int[18][18];
        for (int lz = -1; lz <= 16; lz++) {
            int wz = z0 + lz;
            for (int lx = -1; lx <= 16; lx++) {
                surfH[lz + 1][lx + 1] = resolveSurfaceGroundY(
                    level, chunk, x0, z0, x0 + lx, wz, minBuildY, maxBuildY, bp);
            }
        }

        // [-2..17] 含 2 格邻域水体/冰盖掩码，消除区块边界近水湿度切线
        boolean[][] hasWater = new boolean[20][20];
        for (int lz = -2; lz <= 17; lz++) {
            int wz = z0 + lz;
            for (int lx = -2; lx <= 17; lx++) {
                int wx = x0 + lx;
                boolean inSurf = lx >= -1 && lx <= 16 && lz >= -1 && lz <= 16;
                int y0 = inSurf
                    ? surfH[lz + 1][lx + 1]
                    : resolveSurfaceGroundY(level, chunk, x0, z0, wx, wz, minBuildY, maxBuildY, bp);
                hasWater[lz + 2][lx + 2] = isWaterColumnAt(level, chunk, x0, z0, wx, wz, y0, minBuildY, maxBuildY, bp);
            }
        }

        if (mayHaveRiparian) {
            decorateRiparianTrees(seed, level, chunk, x0, z0, surfH, hasWater, minBuildY, maxBuildY, bp);
        }
        if (mayHaveRiverIsland) {
            decorateRiverIslandTrees(seed, level, chunk, x0, z0, surfH, hasWater, minBuildY, maxBuildY, bp);
        }

        double[] wind = MacroClimate.windUpwindPublic(z0 + 8.0);
        double poleSignZ = MacroClimate.poleSignZ(z0 + 8.0);
        boolean hasActiveVolcano = WegenerSurfaceFeatures.hasNearActiveVolcano(x0, z0);
        Block featherGrass = WegenerBlocks.FEATHER_GRASS.get();
        Block cottongrass = WegenerBlocks.COTTONGRASS.get();
        Block cattail = WegenerBlocks.CATTAIL.get();
        Block marshReed = WegenerBlocks.MARSH_REED.get();
        Block peatBlock = WegenerBlocks.PEAT_BLOCK.get();
        double[] lc = new double[5];

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                Profile prof = qProf[lz >> 2][lx >> 2];
                int y0 = surfH[lz + 1][lx + 1];
                if (y0 <= minBuildY + 1 || y0 >= maxBuildY - 3 || hasWater[lz + 2][lx + 2]) continue;
                int wx = x0 + lx;
                boolean onRiverIslandCore = false;
                if (mayHaveRiverIsland) {
                    double[] rmc = MacroHydro.riverMicroContext(wx, wz);
                    if (rmc != null && rmc.length > 6 && rmc[6] >= 0.45 && y0 >= (int) Math.floor(rmc[2]) + 1) {
                        onRiverIslandCore = true;
                    }
                }
                if (prof == Profile.NONE && !onRiverIslandCore) continue;
                if (hasActiveVolcano && VolcanicLavaFlows.sample(seed, wx, wz) != null) continue;

                BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
                if (!chunk.getBlockState(bp.set(wx, y0 + 1, wz)).isAir()) continue;

                // 1) 温暖岸缘团簇甘蔗（保障生存造纸体验，要求 y0 四邻同高有真水且 T_local >= 14°C、非盐滩）
                boolean adjacentSameWater = isSameLevelWaterNeighbor(level, chunk, x0, z0, wx, y0, wz, bp);
                if (adjacentSameWater && isSugarCaneSoil(ground) && y0 >= 62 && y0 + 3 < maxBuildY) {
                    MacroClimate.localClimateAt(wx, wz, y0, lc);
                    if (lc[0] >= 14.0 && MacroErosion.saltPlayaInfo(wx, wz) == null) {
                        double caneMacro = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xCA4E01L, wx, wz, 22.0, 2, 0.5);
                        double caneMicro = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xCA4E02L, wx, wz, 7.5, 2, 0.5);
                        double caneScore = 0.55 * caneMacro + 0.45 * caneMicro;
                        if (caneScore >= 0.62 && FloraClusterField.hash01(seed, wx, wz, 0xCA4E03L) < 0.34) {
                            int caneH = FloraClusterField.hash01(seed, wx, wz, 0xCA4E04L) < 0.48 ? 2 : 3;
                            boolean clear = true;
                            for (int dy = 1; dy <= caneH; dy++) {
                                if (!chunk.getBlockState(bp.set(wx, y0 + dy, wz)).isAir()) {
                                    clear = false;
                                    break;
                                }
                            }
                            if (clear) {
                                for (int dy = 1; dy <= caneH; dy++) {
                                    chunk.setBlockState(bp.set(wx, y0 + dy, wz), Blocks.SUGAR_CANE.defaultBlockState(), false);
                                }
                                continue;
                            }
                        }
                    }
                }

                if (onRiverIslandCore && !isGrassGround(ground)) {
                    onRiverIslandCore = false;
                }
                if (!onRiverIslandCore && (prof == Profile.NONE || !isSupportedSoil(ground, prof, peatBlock))) continue;

                int xm = surfH[lz + 1][lx];
                int xp = surfH[lz + 1][lx + 2];
                int zm = surfH[lz][lx + 1];
                int zp = surfH[lz + 2][lx + 1];
                double gx = 0.5 * (xp - xm);
                double gz = 0.5 * (zp - zm);
                double slope = Math.hypot(gx, gz);
                double concavity = Math.max(-1.0, Math.min(1.0, (0.25 * (xm + xp + zm + zp) - y0) * 0.45));

                double aspectEffect = 0.0;
                if (slope > 0.14) {
                    double sunward = (-gz / slope) * (-poleSignZ);
                    double wSlope = Math.min(1.0, (slope - 0.14) / 0.35);
                    MacroClimate.localClimateAt(wx, wz, y0, lc);
                    if (lc[0] < 8.0) {
                        aspectEffect = 0.06 * sunward * wSlope;
                    } else if (lc[1] < 0.48) {
                        aspectEffect = -0.06 * sunward * wSlope;
                    }
                }

                double moistureBoost = nearWater(hasWater, lx, lz) ? 1.0 : 0.0;
                boolean shaded = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) > y0 + 2;

                // 1b) 低地植被河心洲核部（islandCore >= 0.45）：丰茂河岸草甸与蕨类
                if (onRiverIslandCore) {
                    if (slope < 0.45) {
                        double iScore = FloraClusterField.clusterScore(
                            seed ^ 0x151F01L, wx, wz, wind[0], wind[1], concavity, 0.85, slope, aspectEffect);
                        int iZone = FloraClusterField.clusterZone(seed ^ 0x151F02L, wx, wz, iScore, 0.47);
                        if (iZone > 0) {
                            MacroClimate.localClimateAt(wx, wz, y0, lc);
                            double r = FloraClusterField.hash01(seed, wx, wz, 0x151F03L);
                            Block plant;
                            if (iZone == 3) {
                                if (lc[0] >= 18.0 && lc[1] >= 0.52) {
                                    plant = r < 0.34 ? Blocks.LARGE_FERN : (r < 0.68 ? Blocks.TALL_GRASS : Blocks.FERN);
                                } else if (lc[0] < 8.0) {
                                    plant = r < 0.48 ? Blocks.FERN : Blocks.SHORT_GRASS;
                                } else {
                                    plant = r < 0.48 ? Blocks.TALL_GRASS : Blocks.SHORT_GRASS;
                                }
                            } else if (iZone == 2) {
                                if (lc[0] < 8.0 || (lc[0] >= 18.0 && lc[1] >= 0.52)) {
                                    plant = r < 0.38 ? Blocks.FERN : Blocks.SHORT_GRASS;
                                } else {
                                    plant = r < 0.20 ? Blocks.TALL_GRASS : Blocks.SHORT_GRASS;
                                }
                            } else {
                                plant = Blocks.SHORT_GRASS;
                            }
                            placePlant(chunk, bp, wx, y0, wz, maxBuildY, plant);
                        }
                    }
                    continue;
                }

                // 2) 寒温带针叶林/红木林边缘团簇甜浆果丛（替代原版随机 patch_berry）
                if ((prof == Profile.TAIGA || prof == Profile.REDWOOD || prof == Profile.BOREAL_BOG)
                        && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.PODZOL) || ground.is(Blocks.DIRT))
                        && slope < 0.72) {
                    double bMacro = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xBE4401L, wx, wz, 22.0, 2, 0.5);
                    double bMicro = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xBE4402L, wx, wz, 6.5, 2, 0.5);
                    double bScore = 0.52 * bMacro + 0.48 * bMicro + (shaded ? -0.05 : 0.06);
                    if (bScore >= 0.74 && FloraClusterField.hash01(seed, wx, wz, 0xBE4403L) < 0.22) {
                        int age = 1 + (int) (3 * FloraClusterField.hash01(seed, wx, wz, 0xBE4404L));
                        chunk.setBlockState(bp.set(wx, y0 + 1, wz),
                            Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, Math.min(3, age)), false);
                        continue;
                    }
                }

                // 3) 干旱荒漠干沟洼地团簇枯死灌木（沿干河床/凹洼成簇，避开裸露流动沙丘脊）
                if (prof == Profile.DESERT_SCRUB) {
                    double washBonus = 0.0;
                    double[] chp = MacroHydro.channelProfile(wx, wz);
                    if (chp != null && chp[4] >= 0.5 && chp[0] <= chp[1] + 18.0) {
                        washBonus = 0.22;
                    }
                    double dScore = FloraClusterField.clusterScore(
                        seed ^ 0xDEAD01L, wx, wz, wind[0], wind[1], concavity, Math.min(1.0, moistureBoost * 0.6 + washBonus), slope, aspectEffect);
                    int dZone = FloraClusterField.clusterZone(seed ^ 0xDEAD02L, wx, wz, dScore, prof.threshold);
                    if (dZone >= 2 && FloraClusterField.hash01(seed, wx, wz, 0xDEAD03L) < (dZone == 3 ? 0.16 : 0.07)) {
                        chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.DEAD_BUSH.defaultBlockState(), false);
                    }
                    continue;
                }

                // 3b) 侵蚀恶地：陡壁裸岩 0% 植被（slope > 0.28 全清），仅平坦凹洼红沙兜极稀疏（<=1.5%）点缀枯灌木，河谷绿洲水缘允许稀草
                if (prof == Profile.ERODED_BADLANDS_ARID) {
                    if (slope > 0.28) continue;
                    if (moistureBoost > 0.5 && isGrassGround(ground)) {
                        double oScore = FloraClusterField.clusterScore(
                            seed ^ 0xE20D11L, wx, wz, wind[0], wind[1], concavity, moistureBoost, slope, aspectEffect);
                        int oZone = FloraClusterField.clusterZone(seed ^ 0xE20D12L, wx, wz, oScore, 0.60);
                        if (oZone >= 1 && FloraClusterField.hash01(seed, wx, wz, 0xE20D13L) < 0.28) {
                            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.SHORT_GRASS.defaultBlockState(), false);
                        }
                        continue;
                    }
                    if ((ground.is(Blocks.RED_SAND) || ground.is(Blocks.SAND) || ground.is(Blocks.COARSE_DIRT))
                            && concavity > 0.04) {
                        double dScore = FloraClusterField.clusterScore(
                            seed ^ 0xE20D01L, wx, wz, wind[0], wind[1], concavity, moistureBoost * 0.4, slope, aspectEffect);
                        int dZone = FloraClusterField.clusterZone(seed ^ 0xE20D02L, wx, wz, dScore, prof.threshold);
                        if (dZone >= 2 && FloraClusterField.hash01(seed, wx, wz, 0xE20D03L) < 0.015) {
                            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.DEAD_BUSH.defaultBlockState(), false);
                        }
                    }
                    continue;
                }

                // 3c) 常规恶地与疏林恶地下方红沙/陶土坡：slope > 0.32 零植被；仅凹洼干沟/坡麓极稀疏枯灌木，平坦红沙谷底稀疏仙人掌，常流绿洲水缘稀短草
                if (prof == Profile.BADLANDS_ARID || (prof == Profile.WOODED_BADLANDS && !isGrassGround(ground))) {
                    if (slope > 0.32) continue;
                    if (prof == Profile.BADLANDS_ARID && moistureBoost > 0.5 && isGrassGround(ground)) {
                        double oScore = FloraClusterField.clusterScore(
                            seed ^ 0xBAD511L, wx, wz, wind[0], wind[1], concavity, moistureBoost, slope, aspectEffect);
                        int oZone = FloraClusterField.clusterZone(seed ^ 0xBAD512L, wx, wz, oScore, 0.58);
                        if (oZone >= 1 && FloraClusterField.hash01(seed, wx, wz, 0xBAD513L) < 0.34) {
                            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.SHORT_GRASS.defaultBlockState(), false);
                        }
                        continue;
                    }
                    if (prof == Profile.BADLANDS_ARID && ground.is(Blocks.RED_SAND)
                            && slope < 0.25 && concavity >= 0.0
                            && FloraClusterField.hash01(seed, wx, wz, 0xCAC701L) < 0.018) {
                        double hC = MacroErosion.finalHeight(wx, wz);
                        double hRing4 = 0.25 * (MacroErosion.finalHeight(wx - 4, wz) + MacroErosion.finalHeight(wx + 4, wz)
                            + MacroErosion.finalHeight(wx, wz - 4) + MacroErosion.finalHeight(wx, wz + 4));
                        if (hRing4 - hC >= -0.05) {
                            int cactusH = FloraClusterField.hash01(seed, wx, wz, 0xCAC702L) < 0.58 ? 1 : 2;
                            if (y0 + cactusH < maxBuildY
                                    && canPlaceCactus(level, chunk, x0, z0, wx, y0, wz, cactusH, bp)) {
                                for (int dy = 1; dy <= cactusH; dy++) {
                                    chunk.setBlockState(bp.set(wx, y0 + dy, wz), Blocks.CACTUS.defaultBlockState(), false);
                                }
                                continue;
                            }
                        }
                    }
                    if (isDeadBushGround(ground)) {
                        double washBonus = 0.0;
                        double[] chp = MacroHydro.channelProfile(wx, wz);
                        if (chp != null && chp[4] >= 0.5 && chp[0] <= chp[1] + 18.0) {
                            washBonus = 0.24;
                        }
                        if (concavity > 0.0 || washBonus > 0.0) {
                            double dScore = FloraClusterField.clusterScore(
                                seed ^ 0xBAD501L, wx, wz, wind[0], wind[1], concavity,
                                Math.min(1.0, moistureBoost * 0.5 + washBonus), slope, aspectEffect);
                            int dZone = FloraClusterField.clusterZone(
                                seed ^ 0xBAD502L, wx, wz, dScore, Profile.BADLANDS_ARID.threshold);
                            if (dZone >= 2
                                    && FloraClusterField.hash01(seed, wx, wz, 0xBAD503L) < (dZone == 3 ? 0.075 : 0.035)
                                    && !hasAdjacentCactus(level, chunk, x0, z0, wx, y0 + 1, wz, bp)) {
                                chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.DEAD_BUSH.defaultBlockState(), false);
                            }
                        }
                    }
                    continue;
                }

                double score = FloraClusterField.clusterScore(
                    seed, wx, wz, wind[0], wind[1], concavity, moistureBoost, slope, aspectEffect);
                int zone = FloraClusterField.clusterZone(seed, wx, wz, score, prof.threshold);
                if (zone == 0) continue;

                double roll = FloraClusterField.hash01(seed, wx, wz, 0xF10A4L);
                Block plant = pickSpecies(prof, zone, shaded, ground, peatBlock, featherGrass, cottongrass,
                    cattail, marshReed, concavity, moistureBoost, roll);
                placePlant(chunk, bp, wx, y0, wz, maxBuildY, plant);
            }
        }
    }

    private static Profile profileOf(Holder<Biome> bh) {
        if (bh.is(K_BOREAL_BOG)) return Profile.BOREAL_BOG;
        if (bh.is(K_GREAT_MARSH)) return Profile.GREAT_MARSH;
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
        if (bh.is(Biomes.DESERT) || bh.is(K_PERIGLACIAL_BARRENS)) {
            return Profile.DESERT_SCRUB;
        }
        if (bh.is(Biomes.ERODED_BADLANDS)) return Profile.ERODED_BADLANDS_ARID;
        if (bh.is(Biomes.BADLANDS)) return Profile.BADLANDS_ARID;
        if (bh.is(Biomes.WOODED_BADLANDS)) return Profile.WOODED_BADLANDS;
        if (bh.is(K_EXTINCT_VOLCANO) || bh.is(K_VOLCANIC_ISLAND)
                || bh.is(Biomes.WINDSWEPT_HILLS) || bh.is(Biomes.WINDSWEPT_GRAVELLY_HILLS)
                || bh.is(Biomes.WINDSWEPT_FOREST)) {
            return Profile.SPARSE_HILLS;
        }
        return Profile.NONE;
    }

    private static BlockState readState(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, BlockPos pos) {
        int wx = pos.getX(), wz = pos.getZ();
        if (wx >= x0 && wx < x0 + 16 && wz >= z0 && wz < z0 + 16) {
            return chunk.getBlockState(pos);
        }
        return level.getBlockState(pos);
    }

    private static boolean isGroundFillBlock(BlockState st) {
        if (st.isAir() || !st.getFluidState().isEmpty() || !st.blocksMotion()) return false;
        return !st.is(BlockTags.LOGS) && !st.is(BlockTags.LEAVES)
            && !st.is(Blocks.ICE) && !st.is(Blocks.PACKED_ICE) && !st.is(Blocks.BLUE_ICE)
            && !st.is(Blocks.SNOW) && !st.is(Blocks.SNOW_BLOCK);
    }

    private static boolean isWaterColumnAt(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                           int wx, int wz, int y0, int minBuildY, int maxBuildY,
                                           BlockPos.MutableBlockPos bp) {
        var st0 = y0 >= minBuildY ? readState(level, chunk, x0, z0, bp.set(wx, y0, wz))
            : Blocks.AIR.defaultBlockState();
        var st1 = y0 + 1 < maxBuildY ? readState(level, chunk, x0, z0, bp.set(wx, y0 + 1, wz))
            : Blocks.AIR.defaultBlockState();
        return st1.is(Blocks.WATER) || st1.is(Blocks.ICE)
            || !st1.getFluidState().isEmpty() || !st0.getFluidState().isEmpty() || st0.is(Blocks.ICE);
    }

    private static int resolveSurfaceGroundY(WorldGenLevel level, ChunkAccess chunk,
                                             int x0, int z0, int wx, int wz,
                                             int minBuildY, int maxBuildY,
                                             BlockPos.MutableBlockPos bp) {
        boolean inChunk = wx >= x0 && wx < x0 + 16 && wz >= z0 && wz < z0 + 16;
        int y = inChunk
            ? chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx - x0, wz - z0)
            : level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz) - 1;
        y = Math.max(minBuildY, Math.min(maxBuildY - 3, y));
        BlockState cur = readState(level, chunk, x0, z0, bp.set(wx, y, wz));
        if (cur.is(BlockTags.LOGS) || cur.is(BlockTags.LEAVES) || cur.isAir()) {
            for (int step = 0; step < 64 && y > minBuildY; step++) {
                cur = readState(level, chunk, x0, z0, bp.set(wx, y, wz));
                if (!cur.isAir() && !cur.is(BlockTags.LOGS) && !cur.is(BlockTags.LEAVES)) break;
                y--;
            }
        }
        for (int step = 0; step < 6 && y + 1 < maxBuildY - 2; step++) {
            BlockState above = readState(level, chunk, x0, z0, bp.set(wx, y + 1, wz));
            if (!isGroundFillBlock(above)) break;
            y++;
        }
        return y;
    }

    /** 仅需河岸廊林（如沙漠/恶地无草群系）时按需采样候选列，免分配整块 18×18/20×20 栅格。 */
    private static void decorateRiparianOnly(long seed, WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                             int minBuildY, int maxBuildY, BlockPos.MutableBlockPos bp) {
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double roll = FloraClusterField.hash01(seed, wx, wz, 0x5219A1L);
                if (roll >= 0.024) continue;
                if (MacroClimate.precipitation(wx, wz) >= 0.35) continue;
                double ripFactor = WegenerTreeEcology.riparianTreeFactor(wx, wz);
                if (ripFactor <= 0.0 || roll >= 0.024 * ripFactor) continue;
                int y0 = resolveSurfaceGroundY(level, chunk, x0, z0, wx, wz, minBuildY, maxBuildY, bp);
                if (isWaterColumnAt(level, chunk, x0, z0, wx, wz, y0, minBuildY, maxBuildY, bp)) continue;
                int xm = resolveSurfaceGroundY(level, chunk, x0, z0, wx - 1, wz, minBuildY, maxBuildY, bp);
                int xp = resolveSurfaceGroundY(level, chunk, x0, z0, wx + 1, wz, minBuildY, maxBuildY, bp);
                int zm = resolveSurfaceGroundY(level, chunk, x0, z0, wx, wz - 1, minBuildY, maxBuildY, bp);
                int zp = resolveSurfaceGroundY(level, chunk, x0, z0, wx, wz + 1, minBuildY, maxBuildY, bp);
                tryPlaceRiparianTree(seed, level, chunk, wx, wz, y0, 0.5 * Math.hypot(xp - xm, zp - zm), maxBuildY, minBuildY, bp);
            }
        }
    }

    /** 沿干旱/半干旱常流河道（及零星干河床）廊道种植小规模耐旱河岸廊林（含边坡与纯真土壤检验，严禁在沙滩成林）。 */
    private static void decorateRiparianTrees(long seed, WorldGenLevel level, ChunkAccess chunk,
                                              int x0, int z0, int[][] surfH, boolean[][] hasWater,
                                              int minBuildY, int maxBuildY, BlockPos.MutableBlockPos bp) {
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double roll = FloraClusterField.hash01(seed, wx, wz, 0x5219A1L);
                if (roll >= 0.024) continue;
                if (hasWater[lz + 2][lx + 2]) continue;
                if (MacroClimate.precipitation(wx, wz) >= 0.35) continue;
                double ripFactor = WegenerTreeEcology.riparianTreeFactor(wx, wz);
                if (ripFactor <= 0.0 || roll >= 0.024 * ripFactor) continue;
                int y0 = surfH[lz + 1][lx + 1];
                double slope = 0.5 * Math.hypot(
                    surfH[lz + 1][lx + 2] - surfH[lz + 1][lx],
                    surfH[lz + 2][lx + 1] - surfH[lz][lx + 1]);
                tryPlaceRiparianTree(seed, level, chunk, wx, wz, y0, slope, maxBuildY, minBuildY, bp);
            }
        }
    }

    private static void tryPlaceRiparianTree(long seed, WorldGenLevel level, ChunkAccess chunk,
                                             int wx, int wz, int y0, double slope,
                                             int maxBuildY, int minBuildY, BlockPos.MutableBlockPos bp) {
        if (y0 < 62 || y0 > 135 || y0 + 8 >= maxBuildY || y0 <= minBuildY + 1) return;
        double tempLoc = MacroClimate.localTemperature(wx, wz, y0);
        if (tempLoc < 4.0) return;
        var zone = MacroClimate.classify(wx, wz);
        if (zone == com.wegener.climate.ClimateZone.BEACH
                || zone == com.wegener.climate.ClimateZone.SNOWY_BEACH) {
            return;
        }
        if (VolcanicLavaFlows.sample(seed, wx, wz) != null) return;
        if (slope >= 0.72) return;

        BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
        if (!ground.getFluidState().isEmpty()) return;
        if (!(ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT)
                || ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.PODZOL)
                || ground.is(Blocks.ROOTED_DIRT) || ground.is(Blocks.MOSS_BLOCK)
                || ground.is(Blocks.CLAY) || ground.is(Blocks.MUD))) {
            return;
        }
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        int sandyNb = 0;
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : dirs4) {
            int nx = wx + d[0], nz = wz + d[1];
            for (int dy = 1; dy >= -1; dy--) {
                BlockState ns = readState(level, chunk, x0, z0, bp.set(nx, y0 + dy, nz));
                if (ns.isAir() || (ns.canBeReplaced() && ns.getFluidState().isEmpty())) continue;
                if (ns.is(Blocks.SAND) || ns.is(Blocks.RED_SAND) || ns.is(Blocks.GRAVEL)) {
                    sandyNb++;
                }
                break;
            }
            if (sandyNb >= 2) return;
        }
        int trunkH = 4 + (int) (FloraClusterField.hash01(seed, wx, wz, 0x5219A2L) * 3.0);
        for (int dy = 1; dy <= trunkH + 2; dy++) {
            BlockState cur = chunk.getBlockState(bp.set(wx, y0 + dy, wz));
            if (!cur.getFluidState().isEmpty()) return;
            if (!cur.isAir() && !cur.canBeReplaced() && !cur.is(BlockTags.LEAVES)) return;
        }

        BlockState log = tempLoc >= 20.0 ? Blocks.ACACIA_LOG.defaultBlockState()
            : (tempLoc >= 10.0 ? Blocks.OAK_LOG.defaultBlockState() : Blocks.BIRCH_LOG.defaultBlockState());
        BlockState leafBase = (tempLoc >= 20.0 ? Blocks.ACACIA_LEAVES
            : (tempLoc >= 10.0 ? Blocks.OAK_LEAVES : Blocks.BIRCH_LEAVES))
            .defaultBlockState().setValue(LeavesBlock.PERSISTENT, false);

        for (int dy = 1; dy <= trunkH; dy++) {
            chunk.setBlockState(bp.set(wx, y0 + dy, wz), log, false);
        }
        for (int dy = trunkH - 1; dy <= trunkH + 1; dy++) {
            int rad = dy == trunkH + 1 ? 1 : 2;
            for (int dz = -rad; dz <= rad; dz++) {
                for (int dx = -rad; dx <= rad; dx++) {
                    if (rad == 2 && Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                    if (dx == 0 && dz == 0 && dy <= trunkH) continue;
                    bp.set(wx + dx, y0 + dy, wz + dz);
                    if (level instanceof WorldGenRegion wgr && !wgr.ensureCanWrite(bp)) continue;
                    BlockState cur = level.getBlockState(bp);
                    if (!cur.getFluidState().isEmpty()) continue;
                    if (cur.isAir() || cur.canBeReplaced() || cur.is(Blocks.SNOW)) {
                        int dist = Math.min(6, Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - trunkH)));
                        level.setBlock(bp, leafBase.setValue(LeavesBlock.DISTANCE, dist), 18);
                    }
                }
            }
        }
    }

    private static boolean chunkMayHaveRiverIsland(int x0, int z0) {
        if (MacroHydro.valleyNorm(x0 + 8.0, z0 + 8.0) >= 1.65
                && MacroHydro.valleyNorm(x0, z0) >= 1.65
                && MacroHydro.valleyNorm(x0 + 15.0, z0) >= 1.65
                && MacroHydro.valleyNorm(x0, z0 + 15.0) >= 1.65
                && MacroHydro.valleyNorm(x0 + 15.0, z0 + 15.0) >= 1.65) {
            return false;
        }
        final int[] pts = {0, 8, 15};
        for (int pz : pts) {
            for (int px : pts) {
                double[] rmc = MacroHydro.riverMicroContext(x0 + px, z0 + pz);
                if (rmc != null && rmc.length > 6 && rmc[6] > 0.0) return true;
            }
        }
        return false;
    }

    /** 在低地植被河心洲核部（islandCore >= 0.45，平坦干地且距水 >= 2 格）点缀气候匹配乔木。 */
    private static void decorateRiverIslandTrees(long seed, WorldGenLevel level, ChunkAccess chunk,
                                                 int x0, int z0, int[][] surfH, boolean[][] hasWater,
                                                 int minBuildY, int maxBuildY, BlockPos.MutableBlockPos bp) {
        double[] lc = new double[5];
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double roll = FloraClusterField.hash01(seed, wx, wz, 0x1517E1L);
                if (roll >= 0.028) continue;
                if (nearWater(hasWater, lx, lz)) continue;
                double[] rmc = MacroHydro.riverMicroContext(wx, wz);
                if (rmc == null || rmc.length < 7 || rmc[6] < 0.45) continue;
                double coreW = Math.min(1.0, (rmc[6] - 0.40) / 0.55);
                if (roll >= 0.026 * coreW) continue;

                int y0 = surfH[lz + 1][lx + 1];
                if (y0 < 63 || y0 < (int) Math.floor(rmc[2]) + 1 || y0 + 10 >= maxBuildY || y0 <= minBuildY + 1) continue;
                if (VolcanicLavaFlows.sample(seed, wx, wz) != null) continue;

                double slope = 0.5 * Math.hypot(
                    surfH[lz + 1][lx + 2] - surfH[lz + 1][lx],
                    surfH[lz + 2][lx + 1] - surfH[lz][lx + 1]);
                if (slope >= 0.35) continue;

                BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
                if (!ground.getFluidState().isEmpty() || !isGrassGround(ground)) continue;

                if (hasNearbyLog(level, chunk, x0, z0, wx, y0, wz, bp)) continue;

                MacroClimate.localClimateAt(wx, wz, y0, lc);
                double tempLoc = lc[0];
                double precLoc = lc[1];
                if (tempLoc < -2.0) continue;

                tryPlaceRiverIslandTree(seed, level, chunk, wx, wz, y0, tempLoc, precLoc, bp);
            }
        }
    }

    private static boolean hasNearbyLog(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                        int wx, int y0, int wz, BlockPos.MutableBlockPos bp) {
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                if (dx == 0 && dz == 0) continue;
                for (int dy = 1; dy <= 3; dy++) {
                    if (readState(level, chunk, x0, z0, bp.set(wx + dx, y0 + dy, wz + dz)).is(BlockTags.LOGS)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void tryPlaceRiverIslandTree(long seed, WorldGenLevel level, ChunkAccess chunk,
                                                int wx, int wz, int y0, double tempLoc, double precLoc,
                                                BlockPos.MutableBlockPos bp) {
        boolean isSpruce = tempLoc < 6.0;
        boolean isBirch = !isSpruce && tempLoc < 12.0;
        boolean isJungle = tempLoc >= 20.0 && precLoc >= 0.52;
        boolean isAcacia = tempLoc >= 20.0 && !isJungle;

        int trunkH = (isSpruce || isJungle ? 5 : 4) + (int) (FloraClusterField.hash01(seed, wx, wz, 0x1517E2L) * 3.0);
        for (int dy = 1; dy <= trunkH + 2; dy++) {
            BlockState cur = chunk.getBlockState(bp.set(wx, y0 + dy, wz));
            if (!cur.getFluidState().isEmpty()) return;
            if (!cur.isAir() && !cur.canBeReplaced() && !cur.is(BlockTags.LEAVES)) return;
        }

        BlockState log = (isSpruce ? Blocks.SPRUCE_LOG
            : isBirch ? Blocks.BIRCH_LOG
            : isJungle ? Blocks.JUNGLE_LOG
            : isAcacia ? Blocks.ACACIA_LOG : Blocks.OAK_LOG).defaultBlockState();
        BlockState leafBase = (isSpruce ? Blocks.SPRUCE_LEAVES
            : isBirch ? Blocks.BIRCH_LEAVES
            : isJungle ? Blocks.JUNGLE_LEAVES
            : isAcacia ? Blocks.ACACIA_LEAVES : Blocks.OAK_LEAVES)
            .defaultBlockState().setValue(LeavesBlock.PERSISTENT, false);

        for (int dy = 1; dy <= trunkH; dy++) {
            chunk.setBlockState(bp.set(wx, y0 + dy, wz), log, false);
        }

        if (isSpruce) {
            for (int dy = 2; dy <= trunkH + 2; dy++) {
                int rad = dy == trunkH + 2 ? 0 : (dy >= trunkH ? 1 : (dy >= trunkH - 2 ? 2 : 1));
                for (int dz = -rad; dz <= rad; dz++) {
                    for (int dx = -rad; dx <= rad; dx++) {
                        if (rad == 2 && Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                        if (dx == 0 && dz == 0 && dy <= trunkH) continue;
                        placeIslandLeaf(level, bp, wx + dx, y0 + dy, wz + dz, leafBase,
                            Math.min(6, Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - trunkH))));
                    }
                }
            }
            return;
        }

        if (isAcacia) {
            for (int dy = trunkH; dy <= trunkH + 1; dy++) {
                int rad = dy == trunkH ? 3 : 2;
                for (int dz = -rad; dz <= rad; dz++) {
                    for (int dx = -rad; dx <= rad; dx++) {
                        if (Math.abs(dx) == rad && Math.abs(dz) == rad) continue;
                        if (rad == 3 && Math.abs(dx) + Math.abs(dz) > 4) continue;
                        if (dx == 0 && dz == 0 && dy <= trunkH) continue;
                        placeIslandLeaf(level, bp, wx + dx, y0 + dy, wz + dz, leafBase,
                            Math.min(6, Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - trunkH))));
                    }
                }
            }
            return;
        }

        for (int dy = trunkH - 1; dy <= trunkH + 1; dy++) {
            int rad = dy == trunkH + 1 ? 1 : 2;
            for (int dz = -rad; dz <= rad; dz++) {
                for (int dx = -rad; dx <= rad; dx++) {
                    if (rad == 2 && Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                    if (dx == 0 && dz == 0 && dy <= trunkH) continue;
                    placeIslandLeaf(level, bp, wx + dx, y0 + dy, wz + dz, leafBase,
                        Math.min(6, Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - trunkH))));
                }
            }
        }
    }

    private static void placeIslandLeaf(WorldGenLevel level, BlockPos.MutableBlockPos bp,
                                        int x, int y, int z, BlockState leafBase, int dist) {
        bp.set(x, y, z);
        if (level instanceof WorldGenRegion wgr && !wgr.ensureCanWrite(bp)) return;
        BlockState cur = level.getBlockState(bp);
        if (!cur.getFluidState().isEmpty()) return;
        if (cur.isAir() || cur.canBeReplaced() || cur.is(Blocks.SNOW)) {
            level.setBlock(bp, leafBase.setValue(LeavesBlock.DISTANCE, dist), 18);
        }
    }

    private static boolean canPlaceCactus(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                          int wx, int y0, int wz, int cactusH, BlockPos.MutableBlockPos bp) {
        for (int dy = 1; dy <= cactusH; dy++) {
            int y = y0 + dy;
            if (!chunk.getBlockState(bp.set(wx, y, wz)).isAir()) return false;
            if (!readState(level, chunk, x0, z0, bp.set(wx + 1, y, wz)).isAir()) return false;
            if (!readState(level, chunk, x0, z0, bp.set(wx - 1, y, wz)).isAir()) return false;
            if (!readState(level, chunk, x0, z0, bp.set(wx, y, wz + 1)).isAir()) return false;
            if (!readState(level, chunk, x0, z0, bp.set(wx, y, wz - 1)).isAir()) return false;
        }
        return true;
    }

    private static boolean hasAdjacentCactus(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                             int wx, int y, int wz, BlockPos.MutableBlockPos bp) {
        return readState(level, chunk, x0, z0, bp.set(wx + 1, y, wz)).is(Blocks.CACTUS)
            || readState(level, chunk, x0, z0, bp.set(wx - 1, y, wz)).is(Blocks.CACTUS)
            || readState(level, chunk, x0, z0, bp.set(wx, y, wz + 1)).is(Blocks.CACTUS)
            || readState(level, chunk, x0, z0, bp.set(wx, y, wz - 1)).is(Blocks.CACTUS);
    }

    private static boolean isGrassGround(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
            || st.is(Blocks.PODZOL) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK);
    }

    private static boolean isDeadBushGround(BlockState st) {
        return st.is(Blocks.RED_SAND) || st.is(Blocks.SAND)
            || st.is(Blocks.TERRACOTTA) || st.is(Blocks.ORANGE_TERRACOTTA)
            || st.is(Blocks.YELLOW_TERRACOTTA) || st.is(Blocks.BROWN_TERRACOTTA)
            || st.is(Blocks.RED_TERRACOTTA) || st.is(Blocks.WHITE_TERRACOTTA)
            || st.is(Blocks.LIGHT_GRAY_TERRACOTTA)
            || st.is(Blocks.COARSE_DIRT) || st.is(Blocks.DIRT) || st.is(Blocks.MUD);
    }

    private static boolean isSameLevelWaterNeighbor(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                                    int wx, int y0, int wz, BlockPos.MutableBlockPos bp) {
        return readState(level, chunk, x0, z0, bp.set(wx + 1, y0, wz)).is(Blocks.WATER)
            || readState(level, chunk, x0, z0, bp.set(wx - 1, y0, wz)).is(Blocks.WATER)
            || readState(level, chunk, x0, z0, bp.set(wx, y0, wz + 1)).is(Blocks.WATER)
            || readState(level, chunk, x0, z0, bp.set(wx, y0, wz - 1)).is(Blocks.WATER);
    }

    private static boolean isSugarCaneSoil(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
            || st.is(Blocks.SAND) || st.is(Blocks.RED_SAND) || st.is(Blocks.MUD)
            || st.is(Blocks.CLAY) || st.is(Blocks.PODZOL) || st.is(Blocks.ROOTED_DIRT);
    }

    private static boolean isSupportedSoil(BlockState st, Profile prof, Block peatBlock) {
        if (prof == Profile.DESERT_SCRUB) {
            return st.is(Blocks.SAND) || st.is(Blocks.RED_SAND) || st.is(Blocks.COARSE_DIRT)
                || st.is(Blocks.DIRT) || st.is(Blocks.TERRACOTTA) || st.is(Blocks.LIGHT_GRAY_TERRACOTTA)
                || st.is(Blocks.PACKED_MUD);
        }
        if (prof == Profile.BADLANDS_ARID || prof == Profile.ERODED_BADLANDS_ARID || prof == Profile.WOODED_BADLANDS) {
            return isGrassGround(st) || isDeadBushGround(st);
        }
        if (isGrassGround(st)) {
            return true;
        }
        if (prof == Profile.GREAT_MARSH && (st.is(Blocks.CLAY) || st.is(Blocks.SAND))) {
            return true;
        }
        return (prof == Profile.BOREAL_BOG || prof == Profile.SWAMP || prof == Profile.GREAT_MARSH)
            && (st.is(peatBlock) || st.is(Blocks.MUD) || st.is(Blocks.MUDDY_MANGROVE_ROOTS));
    }

    private static boolean nearWater(boolean[][] hasWater, int lx, int lz) {
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (hasWater[lz + 2 + dz][lx + 2 + dx]) return true;
            }
        }
        return false;
    }

    private static Block pickSpecies(Profile prof, int zone, boolean shaded, BlockState ground,
                                     Block peatBlock, Block featherGrass, Block cottongrass,
                                     Block cattail, Block marshReed,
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
            case GREAT_MARSH:
                // Wave 4H: 仅紧邻水缘（moistureBoost > 0.5）保留轻盈泽苇/香蒲点缀，干台草坪退回短草/高草保持开阔视野（挺水苇荡统一归入浅水区）
                if (moistureBoost > 0.5) {
                    if (zone == 3) {
                        if (r < 0.16) return marshReed;
                        if (r < 0.26) return cattail;
                        if (r < 0.72) return Blocks.TALL_GRASS;
                        return r < 0.92 ? Blocks.SHORT_GRASS : Blocks.BLUE_ORCHID;
                    }
                    if (zone == 2) {
                        if (r < 0.08) return marshReed;
                        if (r < 0.14) return cattail;
                        if (r < 0.52) return Blocks.TALL_GRASS;
                        return r < 0.88 ? Blocks.SHORT_GRASS : Blocks.FERN;
                    }
                    return r < 0.84 ? Blocks.SHORT_GRASS : Blocks.FERN;
                }
                if (zone == 3) {
                    if (r < 0.52) return Blocks.TALL_GRASS;
                    return r < 0.92 ? Blocks.SHORT_GRASS : Blocks.BLUE_ORCHID;
                }
                return r < 0.82 ? Blocks.SHORT_GRASS : Blocks.FERN;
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
                    : (r < 0.96 || (!ground.is(Blocks.PODZOL) && !ground.is(Blocks.MYCELIUM))
                        ? Blocks.MOSS_CARPET
                        : (r < 0.98 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM))));
            }
            case WOODED_BADLANDS:
                return (shaded && r < 0.18) ? Blocks.FERN : Blocks.SHORT_GRASS;
            case SPARSE_HILLS:
            default:
                if (zone == 3) return r < 0.70 ? Blocks.SHORT_GRASS : Blocks.FERN;
                return r < 0.78 ? Blocks.SHORT_GRASS : Blocks.FERN;
        }
    }

    private static void placePlant(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                   int wx, int y0, int wz, int maxBuildY, Block plant) {
        if (plant instanceof DoublePlantBlock) {
            if (y0 + 2 < maxBuildY && chunk.getBlockState(bp.set(wx, y0 + 2, wz)).isAir()) {
                BlockState lower = plant.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER);
                if (lower.hasProperty(BlockStateProperties.WATERLOGGED)) {
                    lower = lower.setValue(BlockStateProperties.WATERLOGGED, false);
                }
                BlockState upper = plant.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
                if (upper.hasProperty(BlockStateProperties.WATERLOGGED)) {
                    upper = upper.setValue(BlockStateProperties.WATERLOGGED, false);
                }
                chunk.setBlockState(bp.set(wx, y0 + 1, wz), lower, false);
                chunk.setBlockState(bp.set(wx, y0 + 2, wz), upper, false);
                return;
            }
            Block fallback = plant == Blocks.LARGE_FERN ? Blocks.FERN : Blocks.SHORT_GRASS;
            chunk.setBlockState(bp.set(wx, y0 + 1, wz), fallback.defaultBlockState(), false);
            return;
        }
        chunk.setBlockState(bp.set(wx, y0 + 1, wz), plant.defaultBlockState(), false);
    }
}
