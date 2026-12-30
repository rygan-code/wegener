package com.wegener.worldgen;

import com.wegener.api.WegenerContentBridge;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.util.GeoMath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 全主世界（仅 {@code WegenerChunkGenerator} 维度）统一生态团簇化陆生植物装饰器：
 * <ul>
 *   <li>复用 {@link ChunkDecorationContext} 的共享 4×4 群系网格、18×18 跨界安全地面高、20×20 水体掩码与活火山标记；</li>
 *   <li>合入原分散于 {@code WegenerChunkGenerator.tundraKrummholz} 的冻原草本/苔藓/浆果与矮曲木调度、
 *       {@code WegenerBiomeLandforms.decorateBorealBog} 的酸沼石蕊/羊胡子草微带，以及
 *       {@code WegenerSurfaceFeatures.decorateHamada} 的戈壁砾漠枯灌木通道；</li>
 *   <li>沿干旱/半干旱河溪廊道与植被河心洲点缀气候匹配乔木，统一复走 {@link WegenerTreeFeatures#isBlockedBySandBeach}。</li>
 * </ul>
 */
public final class WegenerFloraClusterer {
    private WegenerFloraClusterer() {}

    private enum Profile {
        NONE(1.0),
        PLAINS(0.54),
        MEADOW(0.47),
        STEPPE(0.58),
        SAVANNA(0.56),
        FOREST(0.55),
        TAIGA(0.51),
        REDWOOD(0.55),
        JUNGLE(0.42),
        SWAMP(0.49),
        GREAT_MARSH(0.56),
        BOREAL_BOG(0.56),
        FOREST_TUNDRA(0.62),
        TUNDRA(0.66),
        SPARSE_HILLS(0.61),
        WOODED_BADLANDS(0.61),
        BADLANDS_ARID(0.66),
        ERODED_BADLANDS_ARID(0.70),
        DESERT_SCRUB(0.66);

        final double threshold;
        Profile(double threshold) { this.threshold = threshold; }
    }

    /** 兼容入口：自动构造局域 {@link ChunkDecorationContext} 并委托主通道。 */
    public static void decorate(long seed, WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                BlockPos.MutableBlockPos bp) {
        decorate(ChunkDecorationContext.create(level, chunk, bp));
    }

    /** 在 {@code applyBiomeDecoration} 后置流程内统一执行河岸廊林、河心洲乔木、全群系草本团簇与冻原矮曲木/灌木。 */
    public static void decorate(ChunkDecorationContext ctx) {
        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        int x0 = ctx.x0(), z0 = ctx.z0();
        int minBuildY = ctx.minBuildY(), maxBuildY = ctx.maxBuildY();
        BlockPos.MutableBlockPos bp = ctx.bp();

        // 复用共享 1×1 SurfaceZoneMap 与 16×16 OCEAN_FLOOR_WG（未知第三方模种群系退回 4×4 群系网格），无草群系零跨区块读取直接早退
        WegenerChunkGenerator.SurfaceZoneMap zoneMap = ctx.surfaceZoneMap();
        boolean useZoneMap = zoneMap != null && zoneMap.allKnownBiomes;
        int[][] floorY = ctx.oceanFloorGrid();
        int minFloor = maxBuildY;
        int maxFloor = minBuildY;
        for (int lz = 0; lz < 16; lz++) {
            int[] row = floorY[lz];
            for (int lx = 0; lx < 16; lx++) {
                int y = row[lx];
                if (y < minFloor) minFloor = y;
                if (y > maxFloor) maxFloor = y;
            }
        }
        Profile singleProf = null;
        Profile[][] qProf = null;
        boolean anyActive = false;
        boolean hasTundra = false;
        if (useZoneMap) {
            if (zoneMap.singleZone != null) {
                singleProf = profileOf(zoneMap.singleZone);
                anyActive = singleProf != Profile.NONE;
                hasTundra = singleProf == Profile.FOREST_TUNDRA || singleProf == Profile.TUNDRA;
            } else {
                for (int i = 0; i < 256; i++) {
                    Profile p = profileOf(zoneMap.fine[i]);
                    if (p != Profile.NONE) anyActive = true;
                    if (p == Profile.FOREST_TUNDRA || p == Profile.TUNDRA) hasTundra = true;
                    if (anyActive && hasTundra) break;
                }
            }
        } else {
            Holder<Biome>[][] biomes = ctx.biomes4x4();
            qProf = new Profile[4][4];
            for (int qz = 0; qz < 4; qz++) {
                for (int qx = 0; qx < 4; qx++) {
                    Profile p = profileOf(biomes[qz][qx]);
                    qProf[qz][qx] = p;
                    if (p != Profile.NONE) anyActive = true;
                    if (p == Profile.FOREST_TUNDRA || p == Profile.TUNDRA) hasTundra = true;
                }
            }
        }
        boolean mayHaveRiparian = maxFloor >= 62
            && (MacroClimate.precipitation(x0 + 8.0, z0 + 8.0) < 0.42
                || MacroClimate.precipitation(x0, z0) < 0.42
                || MacroClimate.precipitation(x0 + 15.0, z0) < 0.42
                || MacroClimate.precipitation(x0, z0 + 15.0) < 0.42
                || MacroClimate.precipitation(x0 + 15.0, z0 + 15.0) < 0.42);
        boolean mayHaveRiverIsland = maxFloor >= 63 && chunkMayHaveRiverIsland(x0, z0);
        boolean mayHaveHamada = !hasTundra && maxFloor >= 66 && chunkMayHaveHamada(x0, z0, minFloor);
        if (!anyActive && !mayHaveRiparian && !mayHaveRiverIsland && !mayHaveHamada) return;

        if (!anyActive && !mayHaveRiverIsland && !mayHaveHamada) {
            decorateRiparianOnly(ctx);
            return;
        }

        int[][] surfH = ctx.surfH();
        boolean[][] hasWater = ctx.hasWater();

        if (mayHaveRiparian) {
            decorateRiparianTrees(ctx, surfH, hasWater);
        }
        if (mayHaveRiverIsland) {
            decorateRiverIslandTrees(ctx, surfH, hasWater);
        }

        double[] wind = MacroClimate.windUpwindPublic(z0 + 8.0);
        double poleSignZ = MacroClimate.poleSignZ(z0 + 8.0);
        boolean hasActiveVolcano = ctx.nearActiveVolcano();
        Block featherGrass = WegenerContentBridge.featherGrass();
        Block cottongrass = WegenerContentBridge.cottongrass();
        Block peatBlock = WegenerContentBridge.peatBlock();
        Block reindeerLichen = WegenerContentBridge.reindeerLichen();
        double[] lc = new double[5];

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                Profile prof = useZoneMap
                    ? (singleProf != null ? singleProf : profileOf(zoneMap.at(lx, lz)))
                    : qProf[lz >> 2][lx >> 2];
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
                if (prof == Profile.NONE && !onRiverIslandCore && !mayHaveHamada) continue;
                if (hasActiveVolcano && VolcanicLavaFlows.sample(seed, wx, wz) != null) continue;

                BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
                if (!chunk.getBlockState(bp.set(wx, y0 + 1, wz)).isAir()) continue;

                // 1) 温暖淡水岸缘团簇甘蔗（排除海水、退缩咸湖、盐滩与地热温泉水，且严格校验原版合法土基）
                if (isSugarCaneSoil(ground) && y0 + 3 < maxBuildY
                        && (y0 > 62 || MacroHydro.inlandSea(wx, wz))
                        && hasPlainWaterNeighbor(ctx, wx, y0, wz)) {
                    MacroClimate.localClimateAt(wx, wz, y0, lc);
                    double[] lctx = lc[0] >= 14.0 ? MacroHydro.lakeShoreContext(wx, wz, y0) : null;
                    boolean salineLake = lctx != null && lctx.length >= 4 && lctx[3] > 0.5;
                    if (lc[0] >= 14.0 && !salineLake && MacroErosion.saltPlayaInfo(wx, wz) == null) {
                        double caneMacro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCA4E01L, wx, wz, 22.0, 2, 0.5);
                        double caneMicro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCA4E02L, wx, wz, 7.5, 2, 0.5);
                        double caneScore = 0.55 * caneMacro + 0.45 * caneMicro;
                        if (caneScore >= 0.62 && GeoMath.hash01(seed ^ 0xCA4E03L, wx, wz) < 0.34) {
                            int caneH = GeoMath.hash01(seed ^ 0xCA4E04L, wx, wz) < 0.48 ? 2 : 3;
                            if (ctx.tryPlaceSugarCane(wx, y0, wz, caneH)) {
                                continue;
                            }
                        }
                    }
                }

                if (onRiverIslandCore && !isGrassGround(ground)) {
                    onRiverIslandCore = false;
                }

                int xm = surfH[lz + 1][lx];
                int xp = surfH[lz + 1][lx + 2];
                int zm = surfH[lz][lx + 1];
                int zp = surfH[lz + 2][lx + 1];
                double gx = 0.5 * (xp - xm);
                double gz = 0.5 * (zp - zm);
                double slope = Math.hypot(gx, gz);
                double concavity = GeoMath.clamp((0.25 * (xm + xp + zm + zp) - y0) * 0.45, -1.0, 1.0);

                // 1a) 合入冻原/森林冻原微地形草本（原 WegenerChunkGenerator.tundraKrummholz 256 列循环，零 MacroClimate.classify 与跨界连续坡度）
                if (!onRiverIslandCore && (prof == Profile.FOREST_TUNDRA || prof == Profile.TUNDRA)) {
                    if (y0 < 62 || y0 > 380) continue;
                    if (ctx.waterTop(lx, lz) != WaterFill.NONE
                            || MacroHydro.isRiverWetColumn(wx, wz)
                            || Drainage.creekSignedEdgeDistance(wx, wz) <= 1.8) {
                        continue;
                    }
                    if (ground.is(Blocks.MOSS_BLOCK)) {
                        double mossClump = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x7A106L, wx, wz, 11.0, 2, 0.5);
                        if (mossClump >= 0.56
                                && GeoMath.hash01(seed ^ 0x7A101L, wx, wz) < 0.42 * ((mossClump - 0.52) / 0.48)) {
                            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.MOSS_CARPET.defaultBlockState(), false);
                        }
                        continue;
                    }
                    if (!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.PODZOL)) continue;
                    double tScore = FloraClusterField.clusterScore(
                        seed ^ 0x7A102L, wx, wz, wind[0], wind[1], concavity, 0.0, slope, 0.0);
                    int tz = FloraClusterField.clusterZone(seed ^ 0x7A103L, wx, wz, tScore, prof.threshold);
                    if (tz == 0) continue;
                    double pick = GeoMath.hash01(seed ^ 0x7A104L, wx, wz);
                    BlockState plant;
                    if (prof == Profile.FOREST_TUNDRA && tz >= 2 && pick < 0.14) {
                        int age = 1 + (int) (2 * GeoMath.hash01(seed ^ 0x7A105L, wx, wz));
                        plant = Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, age);
                    } else if (pick < (tz == 3 ? 0.42 : 0.24)) {
                        plant = Blocks.FERN.defaultBlockState();
                    } else {
                        plant = Blocks.SHORT_GRASS.defaultBlockState();
                    }
                    chunk.setBlockState(bp.set(wx, y0 + 1, wz), plant, false);
                    continue;
                }

                if (!onRiverIslandCore && (prof == Profile.NONE || !isSupportedSoil(ground, prof, peatBlock))) {
                    // 干旱边缘非沙漠群系内被戈壁砾漠覆涂的陶土/砾面仍允许合入的砾漠枯灌木点缀
                    if (mayHaveHamada) {
                        tryPlaceHamadaDeadBush(ctx, lx, lz, wx, y0, wz, ground);
                    }
                    continue;
                }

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

                double moistureBoost = ctx.nearWaterRadius2(lx, lz) ? 1.0 : 0.0;
                boolean shaded = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) > y0 + 2;

                // 1b) 低地植被河心洲核部（islandCore >= 0.45）：丰茂河岸草甸与蕨类
                if (onRiverIslandCore) {
                    if (slope < 0.45) {
                        double iScore = FloraClusterField.clusterScore(
                            seed ^ 0x151F01L, wx, wz, wind[0], wind[1], concavity, 0.85, slope, aspectEffect);
                        int iZone = FloraClusterField.clusterZone(seed ^ 0x151F02L, wx, wz, iScore, 0.47);
                        if (iZone > 0) {
                            MacroClimate.localClimateAt(wx, wz, y0, lc);
                            double r = GeoMath.hash01(seed ^ 0x151F03L, wx, wz);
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

                // 2) 寒温带针叶林/红木林/酸沼边缘团簇甜浆果丛
                if ((prof == Profile.TAIGA || prof == Profile.REDWOOD || prof == Profile.BOREAL_BOG)
                        && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.PODZOL) || ground.is(Blocks.DIRT))
                        && slope < 0.72) {
                    double bMacro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xBE4401L, wx, wz, 22.0, 2, 0.5);
                    double bMicro = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xBE4402L, wx, wz, 6.5, 2, 0.5);
                    double bScore = 0.52 * bMacro + 0.48 * bMicro + (shaded ? -0.05 : 0.06);
                    if (bScore >= 0.74 && GeoMath.hash01(seed ^ 0xBE4403L, wx, wz) < 0.22) {
                        int age = 1 + (int) (3 * GeoMath.hash01(seed ^ 0xBE4404L, wx, wz));
                        chunk.setBlockState(bp.set(wx, y0 + 1, wz),
                            Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, Math.min(3, age)), false);
                        continue;
                    }
                }

                // 3) 干旱荒漠干沟洼地与戈壁砾漠团簇枯死灌木（合并原 WegenerSurfaceFeatures.decorateHamada，排除干盐滩）
                if (prof == Profile.DESERT_SCRUB) {
                    double[] sp = MacroErosion.saltPlayaInfo(wx, wz);
                    if (sp != null && sp[0] > 0.20) continue;
                    double washBonus = 0.0;
                    double[] chp = MacroHydro.channelProfile(wx, wz);
                    if (chp != null && chp[4] >= 0.5 && chp[0] <= chp[1] + 18.0) {
                        washBonus = 0.22;
                    }
                    double dScore = FloraClusterField.clusterScore(
                        seed ^ 0xDEAD01L, wx, wz, wind[0], wind[1], concavity,
                        Math.min(1.0, moistureBoost * 0.6 + washBonus), slope, aspectEffect);
                    int dZone = FloraClusterField.clusterZone(seed ^ 0xDEAD02L, wx, wz, dScore, prof.threshold);
                    if (dZone >= 2 && GeoMath.hash01(seed ^ 0xDEAD03L, wx, wz) < (dZone == 3 ? 0.16 : 0.07)) {
                        chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.DEAD_BUSH.defaultBlockState(), false);
                    } else if (mayHaveHamada) {
                        tryPlaceHamadaDeadBush(ctx, lx, lz, wx, y0, wz, ground);
                    }
                    continue;
                }

                // 3b) 侵蚀恶地：陡壁裸岩 0% 植被，仅平坦凹洼红沙兜极稀疏点缀枯灌木，河谷绿洲水缘允许稀草
                if (prof == Profile.ERODED_BADLANDS_ARID) {
                    if (slope > 0.28) continue;
                    if (moistureBoost > 0.5 && isGrassGround(ground)) {
                        double oScore = FloraClusterField.clusterScore(
                            seed ^ 0xE20D11L, wx, wz, wind[0], wind[1], concavity, moistureBoost, slope, aspectEffect);
                        int oZone = FloraClusterField.clusterZone(seed ^ 0xE20D12L, wx, wz, oScore, 0.60);
                        if (oZone >= 1 && GeoMath.hash01(seed ^ 0xE20D13L, wx, wz) < 0.28) {
                            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.SHORT_GRASS.defaultBlockState(), false);
                        }
                        continue;
                    }
                    if ((ground.is(Blocks.RED_SAND) || ground.is(Blocks.SAND) || ground.is(Blocks.COARSE_DIRT))
                            && concavity > 0.04) {
                        double dScore = FloraClusterField.clusterScore(
                            seed ^ 0xE20D01L, wx, wz, wind[0], wind[1], concavity, moistureBoost * 0.4, slope, aspectEffect);
                        int dZone = FloraClusterField.clusterZone(seed ^ 0xE20D02L, wx, wz, dScore, prof.threshold);
                        if (dZone >= 2 && GeoMath.hash01(seed ^ 0xE20D03L, wx, wz) < 0.015) {
                            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.DEAD_BUSH.defaultBlockState(), false);
                        }
                    }
                    continue;
                }

                // 3c) 常规恶地与疏林恶地下方红沙/陶土坡
                if (prof == Profile.BADLANDS_ARID || (prof == Profile.WOODED_BADLANDS && !isGrassGround(ground))) {
                    if (slope > 0.32) continue;
                    if (prof == Profile.BADLANDS_ARID && moistureBoost > 0.5 && isGrassGround(ground)) {
                        double oScore = FloraClusterField.clusterScore(
                            seed ^ 0xBAD511L, wx, wz, wind[0], wind[1], concavity, moistureBoost, slope, aspectEffect);
                        int oZone = FloraClusterField.clusterZone(seed ^ 0xBAD512L, wx, wz, oScore, 0.58);
                        if (oZone >= 1 && GeoMath.hash01(seed ^ 0xBAD513L, wx, wz) < 0.34) {
                            chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.SHORT_GRASS.defaultBlockState(), false);
                        }
                        continue;
                    }
                    if (prof == Profile.BADLANDS_ARID && ground.is(Blocks.RED_SAND)
                            && slope < 0.25 && concavity >= 0.0
                            && GeoMath.hash01(seed ^ 0xCAC701L, wx, wz) < 0.018) {
                        double hC = ctx.fh(lx, lz);
                        double hRing4 = 0.25 * (ctx.fhWorld(wx - 4, wz) + ctx.fhWorld(wx + 4, wz)
                            + ctx.fhWorld(wx, wz - 4) + ctx.fhWorld(wx, wz + 4));
                        if (hRing4 - hC >= -0.05) {
                            int cactusH = GeoMath.hash01(seed ^ 0xCAC702L, wx, wz) < 0.58 ? 1 : 2;
                            if (y0 + cactusH < maxBuildY
                                    && canPlaceCactus(level, chunk, x0, z0, wx, y0, wz, cactusH, bp)) {
                                for (int dy = 1; dy <= cactusH; dy++) {
                                    chunk.setBlockState(bp.set(wx, y0 + dy, wz), Blocks.CACTUS.defaultBlockState(), false);
                                }
                                continue;
                            }
                        }
                    }
                    if (SurfaceBlockPredicates.isDeadBushGround(ground)) {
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
                                    && GeoMath.hash01(seed ^ 0xBAD503L, wx, wz) < (dZone == 3 ? 0.075 : 0.035)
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
                if (zone == 0) {
                    // 合并原 WegenerBiomeLandforms.decorateBorealBog：在酸沼留白格补点池缘羊胡子草与干燥驯鹿地衣（零二次扫块与跨界读块）
                    if (prof == Profile.BOREAL_BOG && y0 >= 62 && y0 <= 104
                            && ctx.waterTop(lx, lz) == WaterFill.NONE
                            && (ground.is(peatBlock) || ground.is(Blocks.PODZOL)
                                || ground.is(Blocks.MOSS_BLOCK) || ground.is(Blocks.MUD))) {
                        double bogPatch = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB0635AL, wx, wz, 14.0, 2, 0.5);
                        if (ctx.hasAdjacentWaterColumn(lx, lz) && bogPatch > 0.50) {
                            double roll = GeoMath.hash01(seed ^ 0xB0635CL, wx, wz);
                            if (roll < 0.06) {
                                chunk.setBlockState(bp.set(wx, y0 + 1, wz), cottongrass.defaultBlockState(), false);
                            } else if (roll < 0.11) {
                                chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.FERN.defaultBlockState(), false);
                            } else if (roll < 0.15) {
                                chunk.setBlockState(bp.set(wx, y0 + 1, wz), Blocks.MOSS_CARPET.defaultBlockState(), false);
                            }
                        } else if (!ground.is(Blocks.MUD) && bogPatch > 0.56) {
                            double roll = GeoMath.hash01(seed ^ 0xB0631CL, wx, wz);
                            if (roll < 0.08) {
                                Block b = roll < 0.048 ? Blocks.MOSS_CARPET : reindeerLichen;
                                chunk.setBlockState(bp.set(wx, y0 + 1, wz), b.defaultBlockState(), false);
                            }
                        }
                    }
                    continue;
                }

                double roll = GeoMath.hash01(seed ^ 0xF10A4L, wx, wz);
                Block plant = pickSpecies(prof, zone, shaded, ground, peatBlock, featherGrass, cottongrass,
                    concavity, moistureBoost, roll);
                if (plant != null) {
                    placePlant(chunk, bp, wx, y0, wz, maxBuildY, plant);
                }
            }
        }

        // 4) 森林冻原风旗矮曲木与苔原垫状矮灌木（原 WegenerChunkGenerator.tundraKrummholz 后半段，委托 WegenerTreeFeatures BFS 叶距 PERSISTENT=false）
        if (hasTundra) {
            decorateTundraKrummholz(ctx, zoneMap, useZoneMap, singleProf, qProf);
        }
    }

    private static boolean chunkMayHaveHamada(int x0, int z0, int minFloor) {
        double pMin = Math.min(MacroClimate.precipitation(x0 + 8.0, z0 + 8.0),
            Math.min(Math.min(MacroClimate.precipitation(x0, z0), MacroClimate.precipitation(x0 + 15.0, z0)),
                     Math.min(MacroClimate.precipitation(x0, z0 + 15.0), MacroClimate.precipitation(x0 + 15.0, z0 + 15.0))));
        if (pMin >= 0.24) return false;
        double hCheck = Math.max(66.0, minFloor);
        double tMax = Math.max(MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, hCheck),
            Math.max(Math.max(MacroClimate.temperatureAtHeight(x0, z0, hCheck),
                              MacroClimate.temperatureAtHeight(x0 + 15.0, z0, hCheck)),
                     Math.max(MacroClimate.temperatureAtHeight(x0, z0 + 15.0, hCheck),
                              MacroClimate.temperatureAtHeight(x0 + 15.0, z0 + 15.0, hCheck))));
        return tMax >= 8.0;
    }

    private static void tryPlaceHamadaDeadBush(ChunkDecorationContext ctx, int lx, int lz,
                                               int wx, int y0, int wz, BlockState ground) {
        if (y0 < 66) return;
        double[] sp = MacroErosion.saltPlayaInfo(wx, wz);
        if (sp != null && sp[0] > 0.20) return;
        Block base = ground.getBlock();
        if (base != Blocks.SAND && base != Blocks.RED_SAND
                && base != Blocks.COARSE_DIRT && base != Blocks.TERRACOTTA
                && base != Blocks.LIGHT_GRAY_TERRACOTTA) {
            return;
        }
        double erg = Relief.aridErgFactor(wx, wz);
        if (erg < 0.0 || erg > 0.45) return;
        if (Relief.badlands(wx, wz) > 0.35 || Relief.tablelandGate(wx, wz) > 0.15) return;
        if (ctx.waterTop(lx, lz) != WaterFill.NONE) return;
        long seed = ctx.seed();
        double clump = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3ABL, wx, wz, 22.0, 2, 0.5);
        if (clump >= 0.58 && GeoMath.hash01(seed ^ 0x4A3ACL, wx, wz) < 0.045 * ((clump - 0.56) / 0.44)) {
            ctx.chunk().setBlockState(ctx.bp().set(wx, y0 + 1, wz), Blocks.DEAD_BUSH.defaultBlockState(), false);
        }
    }

    private static void decorateTundraKrummholz(ChunkDecorationContext ctx,
                                                WegenerChunkGenerator.SurfaceZoneMap zoneMap,
                                                boolean useZoneMap,
                                                Profile singleProf,
                                                Profile[][] qProf) {
        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        int x0 = ctx.x0(), z0 = ctx.z0();
        int cx = ctx.cx(), cz = ctx.cz();
        boolean checkLava = ctx.nearActiveVolcano();
        BlockPos.MutableBlockPos bp = ctx.bp();

        for (int gLz = 0; gLz < 2; gLz++) {
            for (int gLx = 0; gLx < 2; gLx++) {
                int lx = 2 + gLx * 6 + (int) (5 * GeoMath.hash01(seed ^ 0x7A21L, cx * 2L + gLx, cz * 2L + gLz));
                int lz = 2 + gLz * 6 + (int) (5 * GeoMath.hash01(seed ^ 0x7A22L, cx * 2L + gLx, cz * 2L + gLz));
                lx = GeoMath.clamp(lx, 2, 13);
                lz = GeoMath.clamp(lz, 2, 13);
                Profile p = useZoneMap
                    ? (singleProf != null ? singleProf : profileOf(zoneMap.at(lx, lz)))
                    : qProf[lz >> 2][lx >> 2];
                if (p != Profile.FOREST_TUNDRA && p != Profile.TUNDRA) continue;
                boolean isForestTundra = p == Profile.FOREST_TUNDRA;

                int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz);
                if (y < 62 || y > 380) continue;
                int sx = x0 + lx, sz = z0 + lz;
                double tLoc = MacroClimate.temperatureAtHeight(sx, sz, y);
                double pSite = isForestTundra ? 0.42 : (tLoc > -9.5 ? 0.18 : 0.04);
                if (GeoMath.hash01(seed ^ 0x7A23L, sx, sz) >= pSite) continue;
                if (ctx.waterTop(lx, lz) != WaterFill.NONE
                        || MacroHydro.isRiverWetColumn(sx, sz)
                        || Drainage.creekSignedEdgeDistance(sx, sz) <= 3.5
                        || (checkLava && VolcanicLavaFlows.sample(seed, sx, sz) != null)) {
                    continue;
                }

                BlockState gSt = chunk.getBlockState(bp.set(sx, y, sz));
                if (gSt.is(Blocks.SNOW)) {
                    if (gSt.getValue(SnowLayerBlock.LAYERS) >= 2) continue;
                    BlockState subSt = chunk.getBlockState(bp.set(sx, y - 1, sz));
                    if (!isTundraShrubGround(subSt)) continue;
                    chunk.setBlockState(bp.set(sx, y, sz), Blocks.AIR.defaultBlockState(), false);
                    y--;
                    gSt = subSt;
                    if (gSt.hasProperty(SnowyDirtBlock.SNOWY) && gSt.getValue(SnowyDirtBlock.SNOWY)) {
                        gSt = gSt.setValue(SnowyDirtBlock.SNOWY, false);
                        chunk.setBlockState(bp.set(sx, y, sz), gSt, false);
                    }
                }
                if (!isTundraShrubGround(gSt)) continue;
                WegenerTreeFeatures.placeTundraKrummholz(seed, level, chunk, x0, z0, sx, y, sz, isForestTundra, bp);
            }
        }
    }

    private static boolean isTundraShrubGround(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.PODZOL)
            || st.is(Blocks.COARSE_DIRT) || st.is(Blocks.MOSS_BLOCK);
    }

    private static Profile profileOf(ClimateZone z) {
        if (z == null) return Profile.NONE;
        return switch (z) {
            case BOREAL_BOG -> Profile.BOREAL_BOG;
            case GREAT_MARSH -> Profile.GREAT_MARSH;
            case TEMPERATE_STEPPE -> Profile.STEPPE;
            case FOREST_TUNDRA -> Profile.FOREST_TUNDRA;
            case TUNDRA -> Profile.TUNDRA;
            case REDWOOD_FOREST, OLD_GROWTH_PINE_TAIGA, OLD_GROWTH_SPRUCE_TAIGA -> Profile.REDWOOD;
            case PLAINS, SUNFLOWER_PLAINS -> Profile.PLAINS;
            case MEADOW, CHERRY_GROVE -> Profile.MEADOW;
            case SAVANNA, SAVANNA_PLATEAU, WINDSWEPT_SAVANNA -> Profile.SAVANNA;
            case FOREST, FLOWER_FOREST, BIRCH_FOREST, OLD_GROWTH_BIRCH_FOREST, DARK_FOREST -> Profile.FOREST;
            case TAIGA, SNOWY_TAIGA, GROVE, GEOTHERMAL_CALDERA -> Profile.TAIGA;
            case JUNGLE, BAMBOO_JUNGLE, SPARSE_JUNGLE -> Profile.JUNGLE;
            case SWAMP, MANGROVE_SWAMP -> Profile.SWAMP;
            case DESERT -> Profile.DESERT_SCRUB;
            case ERODED_BADLANDS -> Profile.ERODED_BADLANDS_ARID;
            case BADLANDS -> Profile.BADLANDS_ARID;
            case WOODED_BADLANDS -> Profile.WOODED_BADLANDS;
            case WINDSWEPT_HILLS, WINDSWEPT_GRAVELLY_HILLS, WINDSWEPT_FOREST -> Profile.SPARSE_HILLS;
            default -> Profile.NONE;
        };
    }

    private static Profile profileOf(Holder<Biome> bh) {
        if (bh.is(WegenerBiomes.BOREAL_BOG)) return Profile.BOREAL_BOG;
        if (bh.is(WegenerBiomes.GREAT_MARSH)) return Profile.GREAT_MARSH;
        if (bh.is(WegenerBiomes.TEMPERATE_STEPPE)) return Profile.STEPPE;
        if (bh.is(WegenerBiomes.FOREST_TUNDRA)) return Profile.FOREST_TUNDRA;
        if (bh.is(WegenerBiomes.TUNDRA)) return Profile.TUNDRA;
        if (bh.is(WegenerBiomes.REDWOOD_FOREST) || bh.is(Biomes.OLD_GROWTH_PINE_TAIGA) || bh.is(Biomes.OLD_GROWTH_SPRUCE_TAIGA)) {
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
        if (bh.is(Biomes.TAIGA) || bh.is(Biomes.SNOWY_TAIGA) || bh.is(Biomes.GROVE) || bh.is(WegenerBiomes.GEOTHERMAL_CALDERA)) {
            return Profile.TAIGA;
        }
        if (bh.is(Biomes.JUNGLE) || bh.is(Biomes.BAMBOO_JUNGLE) || bh.is(Biomes.SPARSE_JUNGLE)) {
            return Profile.JUNGLE;
        }
        if (bh.is(Biomes.SWAMP) || bh.is(Biomes.MANGROVE_SWAMP)) return Profile.SWAMP;
        if (bh.is(Biomes.DESERT)) {
            return Profile.DESERT_SCRUB;
        }
        if (bh.is(Biomes.ERODED_BADLANDS)) return Profile.ERODED_BADLANDS_ARID;
        if (bh.is(Biomes.BADLANDS)) return Profile.BADLANDS_ARID;
        if (bh.is(Biomes.WOODED_BADLANDS)) return Profile.WOODED_BADLANDS;
        if (bh.is(Biomes.WINDSWEPT_HILLS) || bh.is(Biomes.WINDSWEPT_GRAVELLY_HILLS)
                || bh.is(Biomes.WINDSWEPT_FOREST)) {
            return Profile.SPARSE_HILLS;
        }
        return Profile.NONE;
    }

    /** 仅需河岸廊林（无草群系）时按需采样候选列，免分配整块 18×18/20×20 栅格。 */
    private static void decorateRiparianOnly(ChunkDecorationContext ctx) {
        long seed = ctx.seed();
        int x0 = ctx.x0(), z0 = ctx.z0();
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double roll = GeoMath.hash01(seed ^ 0x5219A1L, wx, wz);
                if (roll >= 0.024) continue;
                if (MacroClimate.precipitation(wx, wz) >= 0.35) continue;
                double ripFactor = WegenerTreeEcology.riparianTreeFactor(wx, wz);
                if (ripFactor <= 0.0 || roll >= 0.024 * ripFactor) continue;
                int y0 = ctx.resolveSurfaceGroundY(wx, wz);
                if (ctx.isWaterColumnAt(wx, wz, y0)) continue;
                int xm = ctx.resolveSurfaceGroundY(wx - 1, wz);
                int xp = ctx.resolveSurfaceGroundY(wx + 1, wz);
                int zm = ctx.resolveSurfaceGroundY(wx, wz - 1);
                int zp = ctx.resolveSurfaceGroundY(wx, wz + 1);
                tryPlaceRiparianTree(ctx, wx, wz, y0, 0.5 * Math.hypot(xp - xm, zp - zm));
            }
        }
    }

    /** 沿干旱/半干旱常流河道（及零星干河床）廊道种植小规模耐旱河岸廊林（含边坡与纯真土壤检验，严禁在沙滩成林）。 */
    private static void decorateRiparianTrees(ChunkDecorationContext ctx, int[][] surfH, boolean[][] hasWater) {
        long seed = ctx.seed();
        int x0 = ctx.x0(), z0 = ctx.z0();
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double roll = GeoMath.hash01(seed ^ 0x5219A1L, wx, wz);
                if (roll >= 0.024) continue;
                if (hasWater[lz + 2][lx + 2]) continue;
                if (MacroClimate.precipitation(wx, wz) >= 0.35) continue;
                double ripFactor = WegenerTreeEcology.riparianTreeFactor(wx, wz);
                if (ripFactor <= 0.0 || roll >= 0.024 * ripFactor) continue;
                int y0 = surfH[lz + 1][lx + 1];
                double slope = 0.5 * Math.hypot(
                    surfH[lz + 1][lx + 2] - surfH[lz + 1][lx],
                    surfH[lz + 2][lx + 1] - surfH[lz][lx + 1]);
                tryPlaceRiparianTree(ctx, wx, wz, y0, slope);
            }
        }
    }

    private static void tryPlaceRiparianTree(ChunkDecorationContext ctx, int wx, int wz, int y0, double slope) {
        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        int x0 = ctx.x0(), z0 = ctx.z0();
        int minBuildY = ctx.minBuildY(), maxBuildY = ctx.maxBuildY();
        BlockPos.MutableBlockPos bp = ctx.bp();

        if (y0 < 62 || y0 > 135 || y0 + 8 >= maxBuildY || y0 <= minBuildY + 1) return;
        double tempLoc = MacroClimate.localTemperature(wx, wz, y0);
        if (tempLoc < 4.0) return;
        WegenerChunkGenerator.SurfaceZoneMap zm = ctx.surfaceZoneMap();
        ClimateZone zone = (zm != null && zm.allKnownBiomes)
            ? zm.at(wx - x0, wz - z0)
            : MacroClimate.classify(wx, wz, y0);
        if (zone == ClimateZone.BEACH || zone == ClimateZone.SNOWY_BEACH || zone == ClimateZone.STONY_SHORE) return;
        double[] sp = MacroErosion.saltPlayaInfo(wx, wz);
        if (sp != null && sp[0] > 0.20) return;
        if (ctx.nearActiveVolcano() && VolcanicLavaFlows.sample(seed, wx, wz) != null) return;
        if (slope >= 0.72) return;
        double keep = WegenerTreeEcology.survivalChance(seed, wx, y0 + 1, wz);
        if (keep <= 0.0 || (keep < 1.0 && GeoMath.hash01(seed ^ 0x5219A3L, wx, wz) >= keep)) return;

        BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
        if (!ground.getFluidState().isEmpty()) return;
        if (!(ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT)
                || ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.PODZOL)
                || ground.is(Blocks.ROOTED_DIRT) || ground.is(Blocks.MOSS_BLOCK)
                || ground.is(Blocks.CLAY) || ground.is(Blocks.MUD))) {
            return;
        }
        if (WegenerTreeFeatures.isBlockedBySandBeach(level, chunk, x0, z0, wx, y0, wz, bp)) {
            return;
        }
        int trunkH = 4 + (int) (GeoMath.hash01(seed ^ 0x5219A2L, wx, wz) * 3.0);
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
                    placeCanopyLeaf(level, bp, wx + dx, y0 + dy, wz + dz, leafBase,
                        Math.min(6, Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - trunkH))));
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
    private static void decorateRiverIslandTrees(ChunkDecorationContext ctx, int[][] surfH, boolean[][] hasWater) {
        long seed = ctx.seed();
        WorldGenLevel level = ctx.level();
        ChunkAccess chunk = ctx.chunk();
        int x0 = ctx.x0(), z0 = ctx.z0();
        int minBuildY = ctx.minBuildY(), maxBuildY = ctx.maxBuildY();
        boolean checkLava = ctx.nearActiveVolcano();
        BlockPos.MutableBlockPos bp = ctx.bp();
        double[] lc = new double[5];

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double roll = GeoMath.hash01(seed ^ 0x1517E1L, wx, wz);
                if (roll >= 0.028) continue;
                if (ctx.nearWaterRadius2(lx, lz)) continue;
                double[] rmc = MacroHydro.riverMicroContext(wx, wz);
                if (rmc == null || rmc.length < 7 || rmc[6] < 0.45) continue;
                double coreW = Math.min(1.0, (rmc[6] - 0.40) / 0.55);
                if (roll >= 0.026 * coreW) continue;

                int y0 = surfH[lz + 1][lx + 1];
                if (y0 < 63 || y0 < (int) Math.floor(rmc[2]) + 1 || y0 + 10 >= maxBuildY || y0 <= minBuildY + 1) continue;
                if (checkLava && VolcanicLavaFlows.sample(seed, wx, wz) != null) continue;

                double slope = 0.5 * Math.hypot(
                    surfH[lz + 1][lx + 2] - surfH[lz + 1][lx],
                    surfH[lz + 2][lx + 1] - surfH[lz][lx + 1]);
                if (slope >= 0.35) continue;

                BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
                if (!ground.getFluidState().isEmpty() || !isGrassGround(ground)) continue;
                if (WegenerTreeFeatures.isBlockedBySandBeach(level, chunk, x0, z0, wx, y0, wz, bp)) continue;
                if (hasNearbyLog(level, chunk, x0, z0, wx, y0, wz, bp)) continue;

                MacroClimate.localClimateAt(wx, wz, y0, lc);
                if (lc[0] < -2.0) continue;

                tryPlaceRiverIslandTree(seed, level, chunk, wx, wz, y0, lc[0], lc[1], bp);
            }
        }
    }

    private static boolean hasNearbyLog(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                        int wx, int y0, int wz, BlockPos.MutableBlockPos bp) {
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                if (dx == 0 && dz == 0) continue;
                for (int dy = 1; dy <= 3; dy++) {
                    if (ChunkAccessUtil.readState(level, chunk, x0, z0, wx + dx, y0 + dy, wz + dz, bp).is(BlockTags.LOGS)) {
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

        int trunkH = (isSpruce || isJungle ? 5 : 4) + (int) (GeoMath.hash01(seed ^ 0x1517E2L, wx, wz) * 3.0);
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
                        placeCanopyLeaf(level, bp, wx + dx, y0 + dy, wz + dz, leafBase,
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
                        placeCanopyLeaf(level, bp, wx + dx, y0 + dy, wz + dz, leafBase,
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
                    placeCanopyLeaf(level, bp, wx + dx, y0 + dy, wz + dz, leafBase,
                        Math.min(6, Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - trunkH))));
                }
            }
        }
    }

    private static void placeCanopyLeaf(WorldGenLevel level, BlockPos.MutableBlockPos bp,
                                        int x, int y, int z, BlockState leafBase, int dist) {
        bp.set(x, y, z);
        if (!ChunkAccessUtil.canWrite(level, bp)) return;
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
            if (!ChunkAccessUtil.readState(level, chunk, x0, z0, wx + 1, y, wz, bp).isAir()) return false;
            if (!ChunkAccessUtil.readState(level, chunk, x0, z0, wx - 1, y, wz, bp).isAir()) return false;
            if (!ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y, wz + 1, bp).isAir()) return false;
            if (!ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y, wz - 1, bp).isAir()) return false;
        }
        return true;
    }

    private static boolean hasAdjacentCactus(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                             int wx, int y, int wz, BlockPos.MutableBlockPos bp) {
        return ChunkAccessUtil.readState(level, chunk, x0, z0, wx + 1, y, wz, bp).is(Blocks.CACTUS)
            || ChunkAccessUtil.readState(level, chunk, x0, z0, wx - 1, y, wz, bp).is(Blocks.CACTUS)
            || ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y, wz + 1, bp).is(Blocks.CACTUS)
            || ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y, wz - 1, bp).is(Blocks.CACTUS);
    }

    private static boolean isGrassGround(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
            || st.is(Blocks.PODZOL) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK);
    }

    private static boolean hasPlainWaterNeighbor(ChunkDecorationContext ctx, int wx, int y0, int wz) {
        return ctx.readState(wx + 1, y0, wz).is(Blocks.WATER)
            || ctx.readState(wx - 1, y0, wz).is(Blocks.WATER)
            || ctx.readState(wx, y0, wz + 1).is(Blocks.WATER)
            || ctx.readState(wx, y0, wz - 1).is(Blocks.WATER);
    }

    private static boolean isSugarCaneSoil(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
            || st.is(Blocks.SAND) || st.is(Blocks.RED_SAND) || st.is(Blocks.MUD)
            || st.is(Blocks.PODZOL) || st.is(Blocks.ROOTED_DIRT);
    }

    private static boolean isSupportedSoil(BlockState st, Profile prof, Block peatBlock) {
        if (prof == Profile.DESERT_SCRUB) {
            return st.is(Blocks.SAND) || st.is(Blocks.RED_SAND) || st.is(Blocks.COARSE_DIRT)
                || st.is(Blocks.DIRT) || st.is(Blocks.TERRACOTTA) || st.is(Blocks.LIGHT_GRAY_TERRACOTTA)
                || st.is(Blocks.PACKED_MUD);
        }
        if (prof == Profile.BADLANDS_ARID || prof == Profile.ERODED_BADLANDS_ARID || prof == Profile.WOODED_BADLANDS) {
            return isGrassGround(st) || SurfaceBlockPredicates.isDeadBushGround(st);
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
            case GREAT_MARSH:
                if (ground.is(Blocks.SAND) || ground.is(Blocks.CLAY)) {
                    // 沙/黏土基质不满足原版 BushBlock.mayPlaceOn，仅在加载内容扩展包时放置挺水植物香蒲/芦苇
                    if (moistureBoost > 0.5) {
                        if (zone == 3) {
                            if (r < 0.22) return WegenerContentBridge.marshReedOnGround(ground);
                            if (r < 0.36) return WegenerContentBridge.cattailOnGround(ground);
                        } else if (zone == 2) {
                            if (r < 0.12) return WegenerContentBridge.marshReedOnGround(ground);
                            if (r < 0.20) return WegenerContentBridge.cattailOnGround(ground);
                        }
                    }
                    return null;
                }
                if (moistureBoost > 0.5) {
                    if (zone == 3) {
                        if (r < 0.16) return WegenerContentBridge.marshReedOnGround(ground);
                        if (r < 0.26) return WegenerContentBridge.cattailOnGround(ground);
                        if (r < 0.72) return Blocks.TALL_GRASS;
                        return r < 0.92 ? Blocks.SHORT_GRASS : Blocks.BLUE_ORCHID;
                    }
                    if (zone == 2) {
                        if (r < 0.08) return WegenerContentBridge.marshReedOnGround(ground);
                        if (r < 0.14) return WegenerContentBridge.cattailOnGround(ground);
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
            if (plant == Blocks.LARGE_FERN || plant == Blocks.TALL_GRASS) {
                Block fallback = plant == Blocks.LARGE_FERN ? Blocks.FERN : Blocks.SHORT_GRASS;
                chunk.setBlockState(bp.set(wx, y0 + 1, wz), fallback.defaultBlockState(), false);
            }
            return;
        }
        chunk.setBlockState(bp.set(wx, y0 + 1, wz), plant.defaultBlockState(), false);
    }
}
