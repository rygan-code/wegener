package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.MacroErosion;
import com.wegener.erosion.OceanLandforms;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.KelpBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Wave 4H: 全主世界统一水生植物与挺水芦苇荡生态团簇装饰器（替代原版随机海草/海带/睡莲撒点及各群系重复白噪声通道）：
 * <ul>
 *   <li><b>全球挺水芦苇荡</b>：沿大泽湿地、平缓河湾/点坝浅滩、湖湾、牛轭湖与沼泽的 1 格浅水柔岸（{@code T >= 2.5°C}、非盐滩、非冰面、避开急流主槽）
 *       按 {@link FloraClusterField#emergentReedZone} 成团布置水淹泽苇/香蒲，团间保留开阔水面与视野；</li>
 *   <li><b>淡水与海洋海草床</b>：按透光水深、底质与水流/波浪庇护度形成清晰的团簇海草草甸与裸露沙泥通道；</li>
 *   <li><b>海洋巨藻/海带林</b>：在海带林海与温凉陆架形成成团巨藻林并保留开阔游道；</li>
 *   <li><b>静水睡莲湾</b>：在静水浅湾成团分布并与挺水芦苇荡核心互斥。</li>
 * </ul>
 */
public final class WegenerAquaticFloraDecorator {
    private WegenerAquaticFloraDecorator() {}

    private static final ResourceKey<Biome> K_GREAT_MARSH = modBiome("great_marsh");
    private static final ResourceKey<Biome> K_BOREAL_BOG = modBiome("boreal_bog");
    private static final ResourceKey<Biome> K_KELP_FOREST_OCEAN = modBiome("kelp_forest_ocean");

    private static ResourceKey<Biome> modBiome(String path) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", path));
    }

    public static void decorate(long seed, WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                BlockPos.MutableBlockPos bp) {
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight();

        // 快速水体预筛：陆地干区块（无任何水柱覆盖 OCEAN_FLOOR_WG）零生态查询直接早退
        int[][] floorY = new int[16][16];
        boolean[][] wet = new boolean[16][16];
        boolean anyWet = false;
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                floorY[lz][lx] = y0;
                if (y0 >= minBuildY + 1 && y0 + 1 < maxBuildY
                        && chunk.getBlockState(bp.set(x0 + lx, y0 + 1, wz)).is(Blocks.WATER)) {
                    wet[lz][lx] = true;
                    anyWet = true;
                }
            }
        }
        if (!anyWet) return;

        // 4×4 群系缓存
        byte[][] qKind = new byte[4][4]; // 0=other, 1=great_marsh, 2=swamp, 3=boreal_bog, 4=kelp_ocean, 5=frozen_ocean, 6=cold_temp_ocean
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int sy = Math.max(minBuildY, floorY[qz << 2][qx << 2]);
                Holder<Biome> bh = chunk.getNoiseBiome((x0 >> 2) + qx, sy >> 2, (z0 >> 2) + qz);
                byte k = 0;
                if (bh.is(K_GREAT_MARSH)) k = 1;
                else if (bh.is(Biomes.SWAMP) || bh.is(Biomes.MANGROVE_SWAMP)) k = 2;
                else if (bh.is(K_BOREAL_BOG)) k = 3;
                else if (bh.is(K_KELP_FOREST_OCEAN)) k = 4;
                else if (bh.is(Biomes.FROZEN_OCEAN) || bh.is(Biomes.DEEP_FROZEN_OCEAN)) k = 5;
                else if (bh.is(Biomes.COLD_OCEAN) || bh.is(Biomes.DEEP_COLD_OCEAN)
                        || bh.is(Biomes.OCEAN) || bh.is(Biomes.DEEP_OCEAN)
                        || bh.is(Biomes.LUKEWARM_OCEAN) || bh.is(Biomes.DEEP_LUKEWARM_OCEAN)) k = 6;
                qKind[qz][qx] = k;
            }
        }

        double tSeaMid = MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, 63.0);
        boolean mayHaveAtoll = tSeaMid >= 18.0;
        boolean mayHaveLagoon = CoastalDynamics.lagoonWeight(x0 + 8.0, z0 + 8.0) >= 0.15
            || CoastalDynamics.lagoonWeight(x0, z0) >= 0.15
            || CoastalDynamics.lagoonWeight(x0 + 15.0, z0 + 15.0) >= 0.15;
        boolean mayHaveActiveVolcano = WegenerSurfaceFeatures.hasNearActiveVolcano(x0, z0);

        Block marshReed = WegenerBlocks.MARSH_REED.get();
        Block cattail = WegenerBlocks.CATTAIL.get();
        Block peatBlock = WegenerBlocks.PEAT_BLOCK.get();

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (!wet[lz][lx]) continue;
                int wx = x0 + lx;
                int y0 = floorY[lz][lx];
                if (mayHaveActiveVolcano && VolcanicLavaFlows.sample(seed, wx, wz) != null) continue;

                BlockState bedSt = chunk.getBlockState(bp.set(wx, y0, wz));
                if (!bedSt.isFaceSturdy(chunk, bp, Direction.UP) || bedSt.is(Blocks.MAGMA_BLOCK)) continue;
                Block bedB = bedSt.getBlock();
                if (bedB == Blocks.BEDROCK || bedB == Blocks.BLUE_ICE || bedB == Blocks.PACKED_ICE || bedB == Blocks.ICE) {
                    continue;
                }

                // 测量真实连续水深（仅向上扫至多 24 格）与顶盖状态（区分开阔水面与封冻冰盖）
                int depth = 0;
                int yTopWater = y0;
                int maxScan = Math.min(maxBuildY - 2, y0 + 24);
                for (int y = y0 + 1; y <= maxScan; y++) {
                    BlockState ws = chunk.getBlockState(bp.set(wx, y, wz));
                    if (ws.is(Blocks.WATER)) {
                        depth++;
                        yTopWater = y;
                    } else {
                        break;
                    }
                }
                if (depth <= 0) continue;
                BlockState aboveWater = chunk.getBlockState(bp.set(wx, yTopWater + 1, wz));
                boolean openAirTop = aboveWater.isAir();

                byte bKind = qKind[lz >> 2][lx >> 2];
                boolean marine = WegenerAquaticMobEvents.Rules.isMarineWater(wx, y0 + 1, wz);

                if (marine) {
                    decorateMarineColumn(seed, chunk, bp, wx, y0, wz, depth, yTopWater, bKind, bedSt, bedB,
                        tSeaMid, mayHaveAtoll, mayHaveLagoon);
                } else {
                    decorateFreshwaterColumn(seed, chunk, bp, floorY, lx, lz, wx, y0, wz, depth, yTopWater,
                        openAirTop, bKind, bedSt, bedB, maxBuildY, marshReed, cattail, peatBlock);
                }
            }
        }
    }

    private static void decorateMarineColumn(long seed, ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                             int wx, int y0, int wz, int depth, int yTopWater, byte bKind,
                                             BlockState bedSt, Block bedB, double tSeaMid,
                                             boolean mayHaveAtoll, boolean mayHaveLagoon) {
        if (bKind == 5 || tSeaMid < -1.5) return; // 冰洋无海草海带
        if (bedB == Blocks.DEAD_BRAIN_CORAL_BLOCK || bedB == Blocks.DEAD_BUBBLE_CORAL_BLOCK
                || bedB == Blocks.DEAD_FIRE_CORAL_BLOCK || bedB == Blocks.DEAD_HORN_CORAL_BLOCK
                || bedB == Blocks.DEAD_TUBE_CORAL_BLOCK) {
            return;
        }
        // 避开环礁珊瑚礁冠区（zone == 2 已由 WegenerSurfaceFeatures 布置活珊瑚）
        double atollLagoonShelter = 0.0;
        if (mayHaveAtoll && y0 >= 50 && y0 <= 61) {
            double[] ci = MacroErosion.coralAtollInfo(wx, wz);
            if (ci != null) {
                int zId = (int) ci[0];
                if (zId == 2) return;
                if (zId == 3) atollLagoonShelter = 0.72;
            }
        }

        // 1) 团簇海带林（海带林海 + 温凉大陆架；保留清晰游道）
        if ((bKind == 4 || bKind == 6) && y0 >= 24 && y0 <= 56 && depth >= 4 && tSeaMid >= 0.0 && tSeaMid <= 19.5) {
            boolean isKelpBiome = (bKind == 4);
            double reefBonus = (isKelpBiome && OceanLandforms.isKelpReefPatch(seed, wx, wz)) ? 0.85 : 0.0;
            double kelpThr = isKelpBiome ? 0.56 : 0.74;
            int kZone = FloraClusterField.kelpStandZone(seed, wx, wz, reefBonus, kelpThr);
            if (kZone > 0) {
                int maxH = isKelpBiome
                    ? (kZone == 2 ? 10 + (int) (14 * FloraClusterField.hash01(seed, wx, wz, 0x4E1904L))
                                  : 4 + (int) (7 * FloraClusterField.hash01(seed, wx, wz, 0x4E1904L)))
                    : (kZone == 2 ? 5 + (int) (7 * FloraClusterField.hash01(seed, wx, wz, 0x4E1904L))
                                  : 2 + (int) (4 * FloraClusterField.hash01(seed, wx, wz, 0x4E1904L)));
                int topK = Math.min(Math.min(60, yTopWater - 1), y0 + maxH);
                int actualTop = y0;
                for (int y = y0 + 1; y <= topK; y++) {
                    if (!chunk.getBlockState(bp.set(wx, y, wz)).is(Blocks.WATER)) break;
                    actualTop = y;
                }
                if (actualTop > y0) {
                    for (int y = y0 + 1; y < actualTop; y++) {
                        chunk.setBlockState(bp.set(wx, y, wz), Blocks.KELP_PLANT.defaultBlockState(), false);
                    }
                    int age = 18 + (int) (7 * FloraClusterField.hash01(seed, wx, wz, 0x4E1905L));
                    chunk.setBlockState(bp.set(wx, actualTop, wz), Blocks.KELP.defaultBlockState()
                        .setValue(KelpBlock.AGE, age), false);
                    return;
                }
            }
        }

        // 2) 团簇海洋海草床（透光浅海陆架、潟湖与环礁内湖）
        if (y0 < 40 || y0 > 61) return;
        boolean softBed = bedB == Blocks.SAND || bedB == Blocks.GRAVEL || bedB == Blocks.MUD
            || bedB == Blocks.CLAY || bedB == Blocks.DIRT || bedB == Blocks.COARSE_DIRT
            || bedB == Blocks.RED_SAND;
        if (!softBed && bKind != 4) return;
        double lagoonW = mayHaveLagoon ? CoastalDynamics.lagoonWeight(wx, wz) : 0.0;
        double shelter = Math.max(atollLagoonShelter, lagoonW >= 0.25 ? 0.80 : (bKind == 4 ? 0.45 : 0.25));
        double depthFactor = 1.0 - smooth01((60.0 - y0) / 18.0);
        if (depthFactor <= 0.05) return;
        double thr = lagoonW >= 0.25 ? 0.48 : (atollLagoonShelter > 0.5 ? 0.52 : 0.60);
        double mScore = FloraClusterField.aquaticMeadowScore(seed, wx, wz, shelter, depthFactor);
        int mZone = FloraClusterField.aquaticMeadowZone(seed, wx, wz, mScore, thr);
        if (mZone > 0) {
            placeSeagrass(seed, chunk, bp, wx, y0, wz, depth, mZone);
        }
    }

    private static void decorateFreshwaterColumn(long seed, ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                                 int[][] floorY, int lx, int lz, int wx, int y0, int wz,
                                                 int depth, int yTopWater, boolean openAirTop, byte bKind,
                                                 BlockState bedSt, Block bedB, int maxBuildY,
                                                 Block marshReed, Block cattail, Block peatBlock) {
        if (y0 < 52 || y0 > 190) return;
        // 干盐滩卤水池严格禁止水生与挺水植物
        if (MacroErosion.saltPlayaInfo(wx, wz) != null) return;

        double tLoc = MacroClimate.localTemperature(wx, wz, yTopWater);
        if (tLoc < 0.0) return;

        boolean softBed = bedB == Blocks.MUD || bedB == Blocks.CLAY || bedB == Blocks.SAND
            || bedB == Blocks.GRASS_BLOCK || bedB == Blocks.DIRT || bedB == Blocks.COARSE_DIRT
            || bedB == Blocks.PODZOL || bedB == Blocks.ROOTED_DIRT || bedB == Blocks.GRAVEL
            || bedB == peatBlock || bedB == Blocks.MUDDY_MANGROVE_ROOTS || bedB == Blocks.MOSS_BLOCK;
        if (!softBed) return;

        boolean isGreatMarsh = (bKind == 1);
        boolean isSwamp = (bKind == 2);
        boolean isBog = (bKind == 3);
        double[] chp = MacroHydro.channelProfile(wx, wz);
        boolean inRiver = chp != null && chp[4] < 0.5 && chp[0] < chp[1] + 24.0;
        double shoal = (chp != null && inRiver) ? chp[5] : 0.0;
        boolean inMainRapids = inRiver && (MacroHydro.isWaterfallChuteColumn(wx, wz)
            || (chp[0] < chp[1] * 0.58 && shoal < 0.25));
        boolean inLake = Double.isFinite(MacroHydro.lakeWaterLevel(wx, wz));
        boolean inOxbow = Double.isFinite(MacroErosion.oxbowWater(wx, wz));
        boolean inPond = Double.isFinite(MacroErosion.pondWater(wx, wz));

        double slope = localFloorSlope(floorY, lx, lz);
        double reedScore = 0.0;

        // 1) 全球浅水挺水芦苇荡（1 格浅水 + 露空气水面 + 柔和底坡 + 避开急流主航道与酸沼）
        if (depth == 1 && openAirTop && !isBog && !inMainRapids && tLoc >= 2.5
                && slope <= 0.65 && y0 + 2 < maxBuildY) {
            double shelterBonus = 0.0;
            double reedThr = 0.65;
            if (isGreatMarsh) {
                shelterBonus = 0.52;
                reedThr = 0.62;
            } else if (isSwamp || inOxbow || inPond) {
                shelterBonus = 0.48;
                reedThr = 0.63;
            } else if (inLake) {
                shelterBonus = 0.42;
                reedThr = 0.64;
            } else if (inRiver) {
                // 河流优先在平缓弯道点坝（shoal）与浅水岸缘成团生苇，主槽保持通航视野
                shelterBonus = 0.26 + 0.38 * shoal;
                reedThr = 0.65;
            } else {
                // 宽溪/泉池等静浅淡水缘
                shelterBonus = 0.34;
                reedThr = 0.66;
            }
            reedScore = FloraClusterField.emergentReedScore(seed, wx, wz, shelterBonus);
            int rZone = FloraClusterField.emergentReedZone(seed, wx, wz, reedScore, reedThr);
            if (rZone > 0) {
                double kindFbm = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xAEED09L, wx, wz, 26.0, 2, 0.5);
                Block reed = kindFbm < 0.62 ? marshReed : cattail;
                chunk.setBlockState(bp.set(wx, y0 + 1, wz), reed.defaultBlockState()
                    .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER)
                    .setValue(BlockStateProperties.WATERLOGGED, true), false);
                chunk.setBlockState(bp.set(wx, y0 + 2, wz), reed.defaultBlockState()
                    .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER)
                    .setValue(BlockStateProperties.WATERLOGGED, false), false);
                return;
            }
        }

        // 2) 静水浅湾睡莲团簇（与挺水芦苇核心互斥，避开急流河槽）
        if (openAirTop && depth >= 1 && depth <= 3 && tLoc >= 3.5 && (!inRiver || isGreatMarsh || isSwamp || inOxbow)) {
            boolean calmBay = isGreatMarsh || isSwamp || isBog || inOxbow || inPond || (inLake && depth <= 2);
            if (calmBay) {
                double padShelter = (isGreatMarsh || isSwamp || isBog || inOxbow) ? 0.65 : 0.42;
                if (FloraClusterField.lilyPadCluster(seed, wx, wz, padShelter, reedScore)) {
                    chunk.setBlockState(bp.set(wx, yTopWater + 1, wz), Blocks.LILY_PAD.defaultBlockState(), false);
                }
            }
        }

        // 3) 淡水团簇海草床（深度 1..7 格、按水流庇护度与透光度成团，河槽中心/沙洲自然留白）
        if (depth >= 1 && depth <= 7 && tLoc >= 0.5) {
            double depthFactor = depth == 1 ? 0.68 : (depth <= 4 ? 1.0 : 0.62);
            double shelter;
            double thr;
            if (isGreatMarsh || isSwamp || inOxbow || inPond) {
                shelter = 0.60;
                thr = 0.55;
            } else if (isBog) {
                shelter = 0.45;
                thr = 0.60;
            } else if (inLake) {
                shelter = 0.50;
                thr = 0.58;
            } else if (inRiver) {
                if (inMainRapids) return;
                shelter = 0.30 + 0.36 * shoal;
                thr = 0.60;
            } else {
                shelter = 0.38;
                thr = 0.61;
            }
            double mScore = FloraClusterField.aquaticMeadowScore(seed, wx, wz, shelter, depthFactor);
            int mZone = FloraClusterField.aquaticMeadowZone(seed, wx, wz, mScore, thr);
            if (mZone > 0) {
                placeSeagrass(seed, chunk, bp, wx, y0, wz, depth, mZone);
            }
        }
    }

    private static void placeSeagrass(long seed, ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                      int wx, int y0, int wz, int depth, int mZone) {
        boolean canTall = depth >= 2 && chunk.getBlockState(bp.set(wx, y0 + 2, wz)).is(Blocks.WATER);
        double r = FloraClusterField.hash01(seed, wx, wz, 0x5EA607L);
        if (canTall && (mZone == 3 || (mZone == 2 && r < 0.32))) {
            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.TALL_SEAGRASS.defaultBlockState()
                .setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.LOWER), false);
            chunk.setBlockState(bp.set(wx, y0 + 2, wz), Blocks.TALL_SEAGRASS.defaultBlockState()
                .setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.UPPER), false);
        } else {
            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.SEAGRASS.defaultBlockState(), false);
        }
    }

    private static double localFloorSlope(int[][] floorY, int lx, int lz) {
        int c = floorY[lz][lx];
        int xm = lx > 0 ? floorY[lz][lx - 1] : c;
        int xp = lx < 15 ? floorY[lz][lx + 1] : c;
        int zm = lz > 0 ? floorY[lz - 1][lx] : c;
        int zp = lz < 15 ? floorY[lz + 1][lx] : c;
        double gx = (lx > 0 && lx < 15) ? 0.5 * (xp - xm) : (xp - xm);
        double gz = (lz > 0 && lz < 15) ? 0.5 * (zp - zm) : (zp - zm);
        return Math.hypot(gx, gz);
    }

    private static double smooth01(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }
}
