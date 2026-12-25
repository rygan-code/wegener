package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.FluidState;

/**
 * 模块 3：地质驱动型全套地下洞穴、喀斯特充水溶洞/暗河、熔岩管、构造裂隙与封闭含水层。
 *
 * <p>体素规划逻辑见纯 Java {@link DeepCavernsPlanner}；本类负责在 {@code applyCarvers(Carving.AIR)}
 * 阶段全面替代原版洞穴与峡谷雕刻器，将规划结果安全写入 Minecraft 区块。</p>
 */
public final class DeepCaverns {
    private DeepCaverns() {}

    static int[] resolveTrueTerrainFloor(ChunkAccess chunk, int x0, int z0) {
        return resolveTrueTerrainFloor(chunk, x0, z0, ChunkAnalyticsCache.getIfPresent(x0 >> 4, z0 >> 4));
    }

    static int[] resolveTrueTerrainFloor(ChunkAccess chunk, int x0, int z0,
                                         ChunkAnalyticsCache.ChunkAnalytics analytics) {
        int[] surfFloor = new int[256];
        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int y = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y >= 62) {
                    int wx = x0 + lx;
                    BlockState st = chunk.getBlockState(bp.set(wx, y, wz));
                    if ((st.is(Blocks.ICE) || st.is(Blocks.PACKED_ICE) || st.is(Blocks.BLUE_ICE)
                            || st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.SNOW))
                            && com.wegener.terrain.macro.MacroTerrain.height(wx, wz) < 62.5) {
                        double fh = analytics != null
                            ? analytics.fhAt(lx, lz)
                            : com.wegener.erosion.MacroErosion.finalHeight(wx, wz);
                        if (fh < 62.0) {
                            y = Math.min(60, (int) Math.ceil(fh) - 1);
                        }
                    }
                }
                surfFloor[(lz << 4) | lx] = y;
            }
        }
        return surfFloor;
    }

    /** 在指定区块内执行深层 3D 洞穴、喀斯特暗河/水洞与封闭含水层雕刻，并返回复用的真地面高程数组。 */
    public static int[] carve(WorldGenLevel level, long seed, ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int minBuildY = chunk.getMinBuildHeight();
        ChunkAnalyticsCache.ChunkAnalytics analytics = ChunkAnalyticsCache.get(chunk.getPos().x, chunk.getPos().z);
        int[] surfFloor = resolveTrueTerrainFloor(chunk, x0, z0, analytics);
        DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, surfFloor, minBuildY);
        if (plan == null || plan.ySpan == 0) return surfFloor;

        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos np = new BlockPos.MutableBlockPos();
        BlockState caveAir = Blocks.CAVE_AIR.defaultBlockState();
        BlockState lava = Blocks.LAVA.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        BlockState calcite = Blocks.CALCITE.defaultBlockState();
        BlockState dripstoneBlock = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        BlockState smoothBasalt = Blocks.SMOOTH_BASALT.defaultBlockState();
        BlockState basalt = Blocks.BASALT.defaultBlockState();
        BlockState blackstone = Blocks.BLACKSTONE.defaultBlockState();
        BlockState tuff = Blocks.TUFF.defaultBlockState();
        BlockState cobbledDeepslate = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
        BlockState magmaBlock = Blocks.MAGMA_BLOCK.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseOff = colIdx * plan.ySpan;
                int baseCeil = sTop - DeepCavernsPlanner.SURFACE_SHIELD;

                for (int iy = 0; iy < plan.ySpan; iy++) {
                    byte act = plan.actions[baseOff + iy];
                    if (act == DeepCavernsPlanner.ACT_KEEP) continue;
                    int y = plan.minY + iy;
                    bp.set(wx, y, wz);
                    BlockState cur = chunk.getBlockState(bp);
                    if (cur.is(Blocks.BEDROCK)) continue;

                    if (act == DeepCavernsPlanner.ACT_SEAL || act == DeepCavernsPlanner.ACT_KARST_SEAL) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty() || !cur.blocksMotion()) {
                            BlockState sealSt;
                            if (y < 0) {
                                sealSt = deepslate;
                            } else if (act == DeepCavernsPlanner.ACT_KARST_SEAL
                                    && DeepCavernsPlanner.hash01(seed, wx, y, wz, 0xCA1C) < 0.28) {
                                sealSt = calcite;
                            } else {
                                sealSt = stone;
                            }
                            chunk.setBlockState(bp, sealSt, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_WATER) {
                        if (y < sTop && !cur.equals(water)) {
                            chunk.setBlockState(bp, water, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_LAVA) {
                        if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(bp, lava, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_BAKED_ROCK) {
                        if (y <= sTop && !cur.isAir() && cur.getFluidState().isEmpty()) {
                            double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xB45AL, wx, wz + y * 1.7, 7.5, 2, 0.5);
                            BlockState baked = n > 0.14 ? blackstone : smoothBasalt;
                            chunk.setBlockState(bp, baked, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_MAGMA_RIND) {
                        if (y <= sTop && !cur.isAir() && cur.getFluidState().isEmpty()) {
                            double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x9A6AL, wx, wz + y * 1.7, 7.5, 2, 0.5);
                            BlockState rind = n > 0.04 ? magmaBlock : blackstone;
                            chunk.setBlockState(bp, rind, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_LAVA_TUBE_WALL) {
                        if (SurfaceBlockPredicates.isHostRock(cur)) {
                            double r = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0x70B7);
                            chunk.setBlockState(bp, r < 0.45 ? smoothBasalt : (r < 0.78 ? basalt : blackstone), false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_KARST_WALL) {
                        if (SurfaceBlockPredicates.isHostRock(cur)) {
                            double r = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0xCA47);
                            if (r < 0.60) {
                                chunk.setBlockState(bp, r < 0.39 ? calcite : dripstoneBlock, false);
                            }
                        }
                    } else if (act == DeepCavernsPlanner.ACT_FISSURE_WALL) {
                        if (SurfaceBlockPredicates.isHostRock(cur)) {
                            double r = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0xF157);
                            if (r < 0.55) {
                                chunk.setBlockState(bp, r < 0.28 ? tuff : (r < 0.44 ? cobbledDeepslate : basalt), false);
                            }
                        }
                    } else if (act == DeepCavernsPlanner.ACT_AIR) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) continue;
                        if (y > baseCeil) {
                            // 天然洞口区二次安全检查：邻近任何水体或熔岩绝不开口（含跨区块边界）
                            if (analytics.waterTopAt(lx, lz) != WaterFill.NONE
                                    || analytics.isLavaAt(lx, lz)
                                    || hasChunkNeighborFluid(level, chunk, lx, y, lz, wx, wz, np, false)) {
                                continue;
                            }
                        }
                        chunk.setBlockState(bp, caveAir, false);
                        if (y >= sTop - 1) {
                            clearFloatingCoverAbove(chunk, np, wx, y, wz, sTop);
                        }
                    }
                }
            }
        }
        List<com.wegener.hydro.MacroHydro.KarstConduit> conduitsWide =
            com.wegener.hydro.MacroHydro.karstConduitsNear(x0 - 140, z0 - 140, x0 + 155, z0 + 155);
        carveKarstPlan(level, seed, chunk, surfFloor, analytics,
            DeepCavernsPlanner.evaluateKarstResurgences(seed, x0, z0, surfFloor, minBuildY), true, null);
        if (!conduitsWide.isEmpty()) {
            DeepCavernsPlanner.ChunkPlan conduitPlan =
                DeepCavernsPlanner.evaluateKarstConduits(seed, x0, z0, surfFloor, minBuildY, conduitsWide);
            if (conduitPlan != null && conduitPlan.ySpan > 0) {
                List<com.wegener.hydro.MacroHydro.KarstConduit> conduitsForLight = new ArrayList<>(conduitsWide.size());
                for (com.wegener.hydro.MacroHydro.KarstConduit kc : conduitsWide) {
                    if (kc.maxX() >= x0 - 40 && kc.minX() <= x0 + 55 && kc.maxZ() >= z0 - 40 && kc.minZ() <= z0 + 55) {
                        conduitsForLight.add(kc);
                    }
                }
                carveKarstPlan(level, seed, chunk, surfFloor, analytics, conduitPlan, true, conduitsForLight);
            }
        }
        carveKarstPlan(level, seed, chunk, surfFloor, analytics,
            DeepCavernsPlanner.evaluateDryKarstCaves(seed, x0, z0, surfFloor, minBuildY), false, null);
        return surfFloor;
    }

    /** 清理洞口地表削平后残留悬空在 {@code sTop+1..sTop+4} 的雪层、地衣、苔藓垫与松散砂砾。 */
    private static void clearFloatingCoverAbove(ChunkAccess chunk, BlockPos.MutableBlockPos np,
                                                int wx, int y, int wz, int sTop) {
        int yMax = chunk.getMaxBuildHeight() - 1;
        for (int dy = 1; dy <= 4 && y + dy <= yMax; dy++) {
            int uy = y + dy;
            np.set(wx, uy, wz);
            BlockState up = chunk.getBlockState(np);
            if (up.isAir() || !up.getFluidState().isEmpty()) {
                break;
            }
            if (up.getBlock() instanceof FallingBlock) {
                if (uy <= sTop + 1) {
                    chunk.setBlockState(np, Blocks.AIR.defaultBlockState(), false);
                    continue;
                }
                break;
            }
            if (!up.blocksMotion() || up.canBeReplaced()
                    || up.is(Blocks.SNOW) || up.is(Blocks.MOSS_CARPET)
                    || up.is(WegenerBlocks.REINDEER_LICHEN.get())
                    || up.is(WegenerBlocks.ARCTIC_LICHEN.get())
                    || up.is(WegenerBlocks.FEATHER_GRASS.get())
                    || up.is(WegenerBlocks.COTTONGRASS.get())
                    || up.is(WegenerBlocks.CATTAIL.get())
                    || up.is(WegenerBlocks.MARSH_REED.get())) {
                chunk.setBlockState(np, Blocks.AIR.defaultBlockState(), false);
            } else {
                break;
            }
        }
    }

    /** 写入喀斯特有水涌泉、端到端暗河溶洞群或干燥喀斯特山坡大洞体素，并按光带/岩性分层生长钟乳石、石笋及洞口弱光生态。 */
    private static void carveKarstPlan(WorldGenLevel level, long seed, ChunkAccess chunk, int[] surfFloor,
                                       ChunkAnalyticsCache.ChunkAnalytics analytics,
                                       DeepCavernsPlanner.ChunkPlan resPlan, boolean allowPoolMouth,
                                       List<com.wegener.hydro.MacroHydro.KarstConduit> conduitsForLight) {
        if (resPlan == null || resPlan.ySpan <= 0) return;

        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos np = new BlockPos.MutableBlockPos();
        BlockState caveAir = Blocks.CAVE_AIR.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        BlockState calcite = Blocks.CALCITE.defaultBlockState();
        BlockState dripstoneBlock = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        BlockState whiteTerracotta = Blocks.WHITE_TERRACOTTA.defaultBlockState();
        BlockState tuff = Blocks.TUFF.defaultBlockState();
        BlockState gravel = Blocks.GRAVEL.defaultBlockState();
        BlockState clay = Blocks.CLAY.defaultBlockState();
        BlockState cobblestone = Blocks.COBBLESTONE.defaultBlockState();
        BlockState mossyCobblestone = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState mossBlock = Blocks.MOSS_BLOCK.defaultBlockState();

        double[] lightWMap = new double[256];
        java.util.List<double[]> lightSources = null;
        if (conduitsForLight != null && !conduitsForLight.isEmpty()) {
            lightSources = new java.util.ArrayList<>(conduitsForLight.size() * 3);
            for (var kc : conduitsForLight) {
                double[] xs = kc.xs(), zs = kc.zs();
                if (xs.length >= 2) {
                    lightSources.add(new double[]{xs[0], zs[0], 6.0, 40.0});
                    lightSources.add(new double[]{xs[xs.length - 1], zs[zs.length - 1], 6.0, 40.0});
                }
                for (double[] sky : DeepCavernsPlanner.conduitSkylightsInfo(seed, kc)) {
                    double rBase = Math.max(sky[2], sky[4]);
                    lightSources.add(new double[]{sky[0], sky[1], rBase, rBase + 12.0});
                }
            }
        }

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseOff = colIdx * resPlan.ySpan;
                int kWaterY = resPlan.karstWaterY[colIdx];
                double lw = 0.0;
                if (lightSources != null) {
                    for (double[] src : lightSources) {
                        double d = Math.hypot(wx - src[0], wz - src[1]);
                        if (d < src[3]) {
                            double w = d <= src[2] ? 1.0 : Math.max(0.0, 1.0 - (d - src[2]) / Math.max(1.0, src[3] - src[2]));
                            if (w > lw) lw = w;
                        }
                    }
                }
                lightWMap[colIdx] = lw;

                for (int iy = 0; iy < resPlan.ySpan; iy++) {
                    byte act = resPlan.actions[baseOff + iy];
                    if (act == DeepCavernsPlanner.ACT_KEEP) continue;
                    int y = resPlan.minY + iy;
                    bp.set(wx, y, wz);
                    BlockState cur = chunk.getBlockState(bp);
                    if (cur.is(Blocks.BEDROCK)) continue;
                    double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xCA471L, wx, wz + y * 0.7, 9.0, 2, 0.5);
                    if (act == DeepCavernsPlanner.ACT_KARST_SEAL) {
                        if (y > sTop - DeepCavernsPlanner.SURFACE_SHIELD) {
                            if ((y >= sTop && cur.isAir()) || !cur.getFluidState().isEmpty()
                                    || analytics.isLavaAt(lx, lz)
                                    || (!allowPoolMouth && analytics.waterTopAt(lx, lz) != WaterFill.NONE)) {
                                continue;
                            }
                        }
                        if (cur.isAir() || !cur.getFluidState().isEmpty() || !cur.blocksMotion()) {
                            BlockState seal = y < 0 ? deepslate : (n > 0.25 ? calcite : stone);
                            chunk.setBlockState(bp, seal, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_KARST_WALL) {
                        // 0.6.0 双轨真耦合：水位+2以上干壁不回填常规 DeepCaverns 已有 CAVE_AIR，让暗河与所有天然溶洞真实打通；近地表与涉水处维持封堵
                        if (conduitsForLight != null && cur.isAir()
                                && (kWaterY == Integer.MIN_VALUE || y >= kWaterY + 2)
                                && y <= sTop - DeepCavernsPlanner.SURFACE_SHIELD
                                && analytics.waterTopAt(lx, lz) == WaterFill.NONE
                                && !analytics.isLavaAt(lx, lz)
                                && !hasChunkNeighborFluid(level, chunk, lx, y, lz, wx, wz, np, false)) {
                            continue;
                        }
                        if (y > sTop - DeepCavernsPlanner.SURFACE_SHIELD) {
                            if ((y >= sTop && cur.isAir()) || !cur.getFluidState().isEmpty()
                                    || analytics.isLavaAt(lx, lz)
                                    || (!allowPoolMouth && analytics.waterTopAt(lx, lz) != WaterFill.NONE)) {
                                continue;
                            }
                        }
                        if (cur.isAir() || !cur.getFluidState().isEmpty() || SurfaceBlockPredicates.isHostRock(cur)) {
                            BlockState wall;
                            if (kWaterY != Integer.MIN_VALUE && y <= kWaterY + 1) {
                                wall = n > 0.25 ? tuff : (n > -0.15 ? dripstoneBlock : (n < -0.45 ? stone : calcite));
                            } else if (kWaterY != Integer.MIN_VALUE && y <= kWaterY + 6) {
                                double bedN = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xCA472L, wx * 0.45, wz * 0.45 + y * 2.1, 8.0, 2, 0.5);
                                wall = bedN > 0.16 ? calcite : (bedN < -0.16 ? dripstoneBlock : stone);
                            } else {
                                wall = n > 0.12 ? calcite : (n < -0.16 ? dripstoneBlock : stone);
                            }
                            chunk.setBlockState(bp, wall, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_KARST_RIMSTONE) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty() || SurfaceBlockPredicates.isHostRock(cur)) {
                            BlockState rimSt = n > -0.35 ? calcite : (n > -0.60 ? whiteTerracotta : dripstoneBlock);
                            chunk.setBlockState(bp, rimSt, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_KARST_SHOAL) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty() || SurfaceBlockPredicates.isHostRock(cur)) {
                            BlockState shSt = (lw > 0.25 && n < -0.15) ? mossyCobblestone
                                : n > 0.30 ? gravel : (n > -0.05 ? tuff : (n > -0.38 ? clay : cobblestone));
                            chunk.setBlockState(bp, shSt, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_KARST_MOSS_FLOOR) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty() || SurfaceBlockPredicates.isHostRock(cur) || cur.is(Blocks.GRASS_BLOCK) || cur.is(Blocks.DIRT)) {
                            BlockState mfSt = (lw > 0.15 && n > -0.15) ? mossBlock : mossyCobblestone;
                            chunk.setBlockState(bp, mfSt, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_WATER) {
                        if (!cur.equals(water)) {
                            chunk.setBlockState(bp, water, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_AIR) {
                        if (y > sTop - DeepCavernsPlanner.SURFACE_SHIELD) {
                            if (analytics.isLavaAt(lx, lz)
                                    || hasChunkNeighborFluid(level, chunk, lx, y, lz, wx, wz, np, true)) {
                                continue;
                            }
                            if (!allowPoolMouth && (analytics.waterTopAt(lx, lz) != WaterFill.NONE
                                    || hasChunkNeighborFluid(level, chunk, lx, y, lz, wx, wz, np, false))) {
                                continue;
                            }
                        }
                        if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(bp, caveAir, false);
                        }
                        if (y >= sTop - 1) {
                            clearFloatingCoverAbove(chunk, np, wx, y, wz, sTop);
                        }
                    }
                }
            }
        }

        // 在高度充足的伏流大厅与伴生溶道拱顶垂挂 2–7 格长钟乳石簇，干燥底板生长 2–5 格石笋；光合植被严格限定于洞口/天窗弱光带内
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int baseOff = colIdx * resPlan.ySpan;
                double clus = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xD419L, wx, wz, 7.0, 2, 0.5);
                double lw = lightWMap[colIdx];
                for (int iy = resPlan.ySpan - 2; iy >= 4; iy--) {
                    if (resPlan.actions[baseOff + iy] != DeepCavernsPlanner.ACT_AIR) continue;
                    int ceilY = resPlan.minY + iy;
                    if (resPlan.actions[baseOff + iy + 1] == DeepCavernsPlanner.ACT_AIR) continue;
                    bp.set(wx, ceilY + 1, wz);
                    BlockState roofSt = chunk.getBlockState(bp);
                    if (!roofSt.blocksMotion() || roofSt.isAir()) continue;
                    int airRun = 0;
                    for (int dy = 0; dy <= 16 && iy - dy >= 0; dy++) {
                        bp.set(wx, ceilY - dy, wz);
                        if (!chunk.getBlockState(bp).isAir()) break;
                        airRun++;
                    }
                    double stalChance = airRun >= 11 ? 0.50 : 0.42;
                    if (airRun >= 4 && clus > 0.10 && DeepCavernsPlanner.hash01(seed, wx, ceilY, wz, 0xD419) < stalChance) {
                        int maxLen = airRun >= 11 ? 7 : airRun >= 8 ? 5 : airRun >= 6 ? 3 : 2;
                        int len = 1 + (int) Math.floor(maxLen * DeepCavernsPlanner.hash01(seed, wx, ceilY, wz, 0xD41A));
                        for (int k = 0; k < len; k++) {
                            var thick = (k == len - 1) ? net.minecraft.world.level.block.state.properties.DripstoneThickness.TIP
                                : (k == len - 2) ? net.minecraft.world.level.block.state.properties.DripstoneThickness.FRUSTUM
                                : (k == 0) ? net.minecraft.world.level.block.state.properties.DripstoneThickness.BASE
                                : net.minecraft.world.level.block.state.properties.DripstoneThickness.MIDDLE;
                            bp.set(wx, ceilY - k, wz);
                            chunk.setBlockState(bp, Blocks.POINTED_DRIPSTONE.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN)
                                .setValue(net.minecraft.world.level.block.PointedDripstoneBlock.THICKNESS, thick)
                                .setValue(net.minecraft.world.level.block.PointedDripstoneBlock.WATERLOGGED, false), false);
                        }
                    } else if (lw > 0.15 && airRun >= 5 && DeepCavernsPlanner.hash01(seed, wx, ceilY, wz, 0xCA7E) < 0.22 * lw) {
                        // 仅洞口 0-40m 弱光带与天窗光柱内悬挂洞穴藤蔓/少量发光浆果与零星孢子花；深洞零藤蔓
                        if (!roofSt.is(Blocks.BEDROCK)) {
                            chunk.setBlockState(bp.set(wx, ceilY + 1, wz), mossBlock, false);
                        }
                        double temp = com.wegener.climate.MacroClimate.temperature(wx, wz);
                        double precip = com.wegener.climate.MacroClimate.precipitation(wx, wz);
                        if (temp >= 10.0 && precip >= 0.35 && DeepCavernsPlanner.hash01(seed, wx, ceilY, wz, 0x590E) < 0.04) {
                            chunk.setBlockState(bp.set(wx, ceilY, wz), Blocks.SPORE_BLOSSOM.defaultBlockState(), false);
                        } else {
                            int vLen = 2 + (int) Math.floor(Math.min(4, airRun - 3) * DeepCavernsPlanner.hash01(seed, wx, ceilY, wz, 0xCA7F));
                            for (int k = 0; k < vLen; k++) {
                                boolean tip = (k == vLen - 1);
                                boolean berries = DeepCavernsPlanner.hash01(seed, wx, ceilY - k, wz, 0xBE44) < 0.25;
                                bp.set(wx, ceilY - k, wz);
                                chunk.setBlockState(bp, (tip ? Blocks.CAVE_VINES : Blocks.CAVE_VINES_PLANT).defaultBlockState()
                                    .setValue(net.minecraft.world.level.block.CaveVines.BERRIES, berries), false);
                            }
                        }
                    } else if (airRun >= 3 && DeepCavernsPlanner.hash01(seed, wx, ceilY, wz, 0x610A) < 0.06) {
                        bp.set(wx, ceilY, wz);
                        if (chunk.getBlockState(bp).isAir()) {
                            chunk.setBlockState(bp, Blocks.GLOW_LICHEN.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(Direction.UP), true), false);
                        }
                    }
                }
                for (int iy = 1; iy < resPlan.ySpan - 6; iy++) {
                    if (resPlan.actions[baseOff + iy] != DeepCavernsPlanner.ACT_AIR) continue;
                    byte belowAct = resPlan.actions[baseOff + iy - 1];
                    if (belowAct != DeepCavernsPlanner.ACT_KARST_SEAL && belowAct != DeepCavernsPlanner.ACT_KARST_WALL
                            && belowAct != DeepCavernsPlanner.ACT_KARST_RIMSTONE && belowAct != DeepCavernsPlanner.ACT_KARST_MOSS_FLOOR) continue;
                    int floorBaseY = resPlan.minY + iy;
                    bp.set(wx, floorBaseY - 1, wz);
                    BlockState floorSt = chunk.getBlockState(bp);
                    if (!floorSt.blocksMotion() || !floorSt.getFluidState().isEmpty()) continue;
                    if (lw > 0.15 && belowAct == DeepCavernsPlanner.ACT_KARST_MOSS_FLOOR && floorSt.is(Blocks.MOSS_BLOCK)) {
                        if (DeepCavernsPlanner.hash01(seed, wx, floorBaseY, wz, 0x405C) < 0.35 * lw) {
                            chunk.setBlockState(bp.set(wx, floorBaseY, wz), Blocks.MOSS_CARPET.defaultBlockState(), false);
                            continue;
                        }
                    }
                    int airUp = 0;
                    for (int dy = 0; dy <= 10 && iy + dy < resPlan.ySpan; dy++) {
                        bp.set(wx, floorBaseY + dy, wz);
                        if (!chunk.getBlockState(bp).isAir()) break;
                        airUp++;
                    }
                    if (airUp >= 6 && clus > 0.20 && DeepCavernsPlanner.hash01(seed, wx, floorBaseY, wz, 0xD429) < 0.18) {
                        int maxUp = Math.min(airUp >= 10 ? 5 : 3, airUp - 4);
                        int len = 1 + (int) Math.floor(maxUp * DeepCavernsPlanner.hash01(seed, wx, floorBaseY, wz, 0xD42A));
                        for (int k = 0; k < len; k++) {
                            var thick = (k == len - 1) ? net.minecraft.world.level.block.state.properties.DripstoneThickness.TIP
                                : (k == len - 2) ? net.minecraft.world.level.block.state.properties.DripstoneThickness.FRUSTUM
                                : (k == 0) ? net.minecraft.world.level.block.state.properties.DripstoneThickness.BASE
                                : net.minecraft.world.level.block.state.properties.DripstoneThickness.MIDDLE;
                            bp.set(wx, floorBaseY + k, wz);
                            chunk.setBlockState(bp, Blocks.POINTED_DRIPSTONE.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.PointedDripstoneBlock.TIP_DIRECTION, Direction.UP)
                                .setValue(net.minecraft.world.level.block.PointedDripstoneBlock.THICKNESS, thick)
                                .setValue(net.minecraft.world.level.block.PointedDripstoneBlock.WATERLOGGED, false), false);
                        }
                    }
                }
            }
        }

        stampKarstDripstoneBiomes(level, chunk, surfFloor, resPlan);
    }

    /**
     * 将本区块内已雕刻喀斯特洞腔/洞壁/边石/浅滩/水体所在的 4×4×4 群系体素直接标定为 {@code minecraft:dripstone_caves}，
     * 并严格保留地表 4 格屏蔽层（{@code quartTopY <= minSurfTopIn4x4 - 4}），确保洞口上方地表草木绝不串色。
     */
    private static void stampKarstDripstoneBiomes(WorldGenLevel level, ChunkAccess chunk, int[] surfFloor,
                                                  DeepCavernsPlanner.ChunkPlan resPlan) {
        if (level == null || resPlan == null || resPlan.ySpan <= 0) return;
        Holder<Biome> dripHolder = level.registryAccess()
            .registryOrThrow(Registries.BIOME)
            .getHolder(Biomes.DRIPSTONE_CAVES)
            .orElse(null);
        if (dripHolder == null) return;

        int planMinY = Math.max(chunk.getMinBuildHeight(), resPlan.minY);
        int planMaxY = Math.min(chunk.getMaxBuildHeight() - 1, resPlan.minY + resPlan.ySpan - 1);
        if (planMinY > planMaxY) return;

        int minSecIdx = Math.max(0, chunk.getSectionIndex(planMinY));
        int maxSecIdx = Math.min(chunk.getSectionsCount() - 1, chunk.getSectionIndex(planMaxY));
        if (minSecIdx > maxSecIdx) return;

        int[] minSurf4x4 = new int[16];
        for (int lqz = 0; lqz < 4; lqz++) {
            int lz0 = lqz << 2;
            for (int lqx = 0; lqx < 4; lqx++) {
                int lx0 = lqx << 2;
                int minS = Integer.MAX_VALUE;
                for (int dz = 0; dz < 4; dz++) {
                    int row = (lz0 + dz) << 4;
                    for (int dx = 0; dx < 4; dx++) {
                        int s = surfFloor[row | (lx0 + dx)];
                        if (s < minS) minS = s;
                    }
                }
                minSurf4x4[(lqz << 2) | lqx] = minS;
            }
        }

        int ySpan = resPlan.ySpan;
        int resMinY = resPlan.minY;
        byte[] actions = resPlan.actions;

        for (int secIdx = minSecIdx; secIdx <= maxSecIdx; secIdx++) {
            LevelChunkSection section = chunk.getSection(secIdx);
            if (!(section.getBiomes() instanceof PalettedContainer<Holder<Biome>> pc)) continue;
            int secY = chunk.getSectionYFromSectionIndex(secIdx);
            int secBaseY = secY << 4;

            for (int lqy = 0; lqy < 4; lqy++) {
                int quartBotY = secBaseY + (lqy << 2);
                int quartTopY = quartBotY + 3;
                if (quartTopY < planMinY || quartBotY > planMaxY) continue;
                int yLo = Math.max(planMinY, quartBotY);
                int yHi = Math.min(planMaxY, quartTopY);

                for (int lqz = 0; lqz < 4; lqz++) {
                    int lz0 = lqz << 2;
                    for (int lqx = 0; lqx < 4; lqx++) {
                        if (quartTopY > minSurf4x4[(lqz << 2) | lqx] - 4) continue;
                        int lx0 = lqx << 2;
                        boolean hasKarstVoxel = false;
                        scanQuart:
                        for (int dz = 0; dz < 4; dz++) {
                            int row = (lz0 + dz) << 4;
                            for (int dx = 0; dx < 4; dx++) {
                                int baseOff = (row | (lx0 + dx)) * ySpan;
                                for (int y = yLo; y <= yHi; y++) {
                                    byte act = actions[baseOff + (y - resMinY)];
                                    if (isKarstCaveBiomeAction(act)) {
                                        hasKarstVoxel = true;
                                        break scanQuart;
                                    }
                                }
                            }
                        }
                        if (hasKarstVoxel) {
                            Holder<Biome> cur = pc.get(lqx, lqy, lqz);
                            if (cur == null || !cur.is(Biomes.DRIPSTONE_CAVES)) {
                                pc.set(lqx, lqy, lqz, dripHolder);
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean isKarstCaveBiomeAction(byte act) {
        return act == DeepCavernsPlanner.ACT_AIR
            || act == DeepCavernsPlanner.ACT_KARST_WALL
            || act == DeepCavernsPlanner.ACT_KARST_RIMSTONE
            || act == DeepCavernsPlanner.ACT_KARST_SHOAL
            || act == DeepCavernsPlanner.ACT_KARST_MOSS_FLOOR
            || act == DeepCavernsPlanner.ACT_WATER;
    }

    private static boolean hasChunkNeighborFluid(WorldGenLevel level, ChunkAccess chunk, int lx, int y, int lz,
                                                 int wx, int wz, BlockPos.MutableBlockPos np, boolean lavaOnly) {
        if (y + 1 < chunk.getMaxBuildHeight()) {
            FluidState fUp = chunk.getBlockState(np.set(wx, y + 1, wz)).getFluidState();
            if (lavaOnly ? fUp.is(FluidTags.LAVA) : !fUp.isEmpty()) return true;
        }
        if (y - 1 >= chunk.getMinBuildHeight()) {
            FluidState fDn = chunk.getBlockState(np.set(wx, y - 1, wz)).getFluidState();
            if (lavaOnly ? fDn.is(FluidTags.LAVA) : !fDn.isEmpty()) return true;
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            int nx = lx + dir.getStepX();
            int nz = lz + dir.getStepZ();
            int nwx = wx + dir.getStepX();
            int nwz = wz + dir.getStepZ();
            if (nx >= 0 && nx < 16 && nz >= 0 && nz < 16) {
                FluidState fNb = chunk.getBlockState(np.set(nwx, y, nwz)).getFluidState();
                if (lavaOnly ? fNb.is(FluidTags.LAVA) : !fNb.isEmpty()) return true;
            } else if (level != null && level.hasChunk(nwx >> 4, nwz >> 4)) {
                FluidState fNb = level.getBlockState(np.set(nwx, y, nwz)).getFluidState();
                if (lavaOnly ? fNb.is(FluidTags.LAVA) : !fNb.isEmpty()) return true;
            } else {
                if (ChunkAnalyticsCache.isLavaAt(nwx, nwz) && WaterFill.lavaTop(nwx, nwz) >= y) return true;
                if (!lavaOnly) {
                    if (ChunkAnalyticsCache.waterTopAt(nwx, nwz) >= y) return true;
                    if (y <= 62) {
                        double nh = ChunkAnalyticsCache.fhAt(nwx, nwz);
                        int baseW = WaterFill.columnSeaOrInlandTop(nwx, nwz, nh, 63);
                        if (baseW != WaterFill.NONE && baseW >= y && (int) Math.ceil(nh) - 1 < y) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /** 在远古城市周围雕出可探索的深层穹顶大溶洞，并对溶洞外 2 格护壳内的渗水/岩浆做深板岩封堵。 */
    public static void carveAncientCityCaverns(WorldGenRegion level, long seed, StructureManager structureManager, ChunkAccess chunk) {
        Structure ancientCity = structureManager.registryAccess().registryOrThrow(Registries.STRUCTURE)
            .get(BuiltinStructures.ANCIENT_CITY);
        if (ancientCity == null) return;

        int cx = chunk.getPos().x;
        int cz = chunk.getPos().z;
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        List<StructureStart> starts = null;
        if (level != null) {
            it.unimi.dsi.fastutil.longs.LongOpenHashSet seenStarts = null;
            // 原版 STRUCTURE_REFERENCES 仅覆盖 cityBb 相交区块（零外扩），而穹顶过渡壳 + 2 格水封可达 cityBb 外 18–26 格（1–2 区块），
            // 因此在 5×5 邻域（25 区块，较旧 17×17 减少 11.5×）聚合远古城市引用，保证无区块边界直墙切缝。
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    ChunkAccess refChunk;
                    if (dx == 0 && dz == 0) {
                        refChunk = chunk;
                    } else {
                        int rcx = cx + dx, rcz = cz + dz;
                        if (!level.hasChunk(rcx, rcz)) continue;
                        refChunk = level.getChunk(rcx, rcz, ChunkStatus.STRUCTURE_REFERENCES, false);
                        if (refChunk == null) continue;
                    }
                    LongSet refs = refChunk.getAllReferences().get(ancientCity);
                    if (refs == null || refs.isEmpty()) continue;
                    LongIterator it = refs.iterator();
                    while (it.hasNext()) {
                        long packed = it.nextLong();
                        if (seenStarts == null) {
                            seenStarts = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(4);
                        }
                        if (!seenStarts.add(packed)) continue;
                        int nx = ChunkPos.getX(packed);
                        int nz = ChunkPos.getZ(packed);
                        if (!level.hasChunk(nx, nz)) continue;
                        ChunkAccess nb = level.getChunk(nx, nz, ChunkStatus.STRUCTURE_STARTS, false);
                        if (nb == null) continue;
                        StructureStart st = nb.getStartForStructure(ancientCity);
                        if (st == null || !st.isValid()) continue;
                        BoundingBox bb = st.getBoundingBox();
                        double halfW = 0.5 * (bb.maxX() - bb.minX());
                        double halfD = 0.5 * (bb.maxZ() - bb.minZ());
                        double reachX = Math.max(48.0, halfW + 10.0) * 1.12 + 4.0;
                        double reachZ = Math.max(48.0, halfD + 10.0) * 1.12 + 4.0;
                        double centerX = 0.5 * (bb.minX() + bb.maxX());
                        double centerZ = 0.5 * (bb.minZ() + bb.maxZ());
                        if (x0 + 15 < centerX - reachX || x0 > centerX + reachX
                                || z0 + 15 < centerZ - reachZ || z0 > centerZ + reachZ) {
                            continue;
                        }
                        if (starts == null) starts = new ArrayList<>(2);
                        starts.add(st);
                    }
                }
            }
        } else {
            starts = structureManager.startsForStructure(SectionPos.bottomOf(chunk), ancientCity);
        }
        if (starts == null || starts.isEmpty()) return;

        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight() - 1;
        int[] surfFloor = resolveTrueTerrainFloor(chunk, x0, z0, ChunkAnalyticsCache.getIfPresent(x0 >> 4, z0 >> 4));

        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        BlockState caveAir = Blocks.CAVE_AIR.defaultBlockState();
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();

        for (StructureStart start : starts) {
            if (!start.isValid()) continue;
            List<StructurePiece> pieces = start.getPieces();
            if (pieces.isEmpty()) continue;

            BoundingBox cityBb = start.getBoundingBox();
            int[] cityBox = {
                cityBb.minX(), cityBb.minY(), cityBb.minZ(),
                cityBb.maxX(), cityBb.maxY(), cityBb.maxZ()
            };
            StructurePiece root = pieces.get(0);
            BoundingBox rootBb = root.getBoundingBox();
            int rawBaseY = root instanceof PoolElementStructurePiece poolRoot
                ? rootBb.minY() + poolRoot.getGroundLevelDelta()
                : rootBb.minY();
            int cityBaseY = Math.max(minBuildY + 6, Math.min(-40, rawBaseY));

            List<int[]> nearPieces = new ArrayList<>();
            for (StructurePiece p : pieces) {
                BoundingBox bb = p.getBoundingBox();
                if (bb.maxX() < x0 - 14 || bb.minX() > x0 + 29 || bb.maxZ() < z0 - 14 || bb.minZ() > z0 + 29) {
                    continue;
                }
                int groundY = p instanceof PoolElementStructurePiece poolPiece
                    ? Math.max(bb.minY(), Math.min(bb.maxY(), bb.minY() + poolPiece.getGroundLevelDelta()))
                    : bb.minY();
                nearPieces.add(new int[] {bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ(), groundY});
            }

            DeepCavernsPlanner.AncientCityMask mask = DeepCavernsPlanner.computeAncientCityCavern(
                seed, x0, z0, surfFloor, minBuildY, cityBox, cityBaseY, nearPieces.toArray(new int[0][]));

            for (int lz = 0; lz < 16; lz++) {
                int wz = z0 + lz;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = x0 + lx;
                    int selfIdx = (lz + 2) * 20 + (lx + 2);
                    int cMin = mask.minY[selfIdx];
                    int cMax = mask.maxY[selfIdx];
                    boolean selfCarved = cMin <= cMax;

                    int sealMin = Integer.MAX_VALUE;
                    int sealMax = Integer.MIN_VALUE;
                    for (int dz = -2; dz <= 2; dz++) {
                        for (int dx = -2; dx <= 2; dx++) {
                            int nIdx = (lz + dz + 2) * 20 + (lx + dx + 2);
                            int nMin = mask.minY[nIdx];
                            int nMax = mask.maxY[nIdx];
                            if (nMin <= nMax) {
                                sealMin = Math.min(sealMin, nMin - 1);
                                sealMax = Math.max(sealMax, nMax + 2);
                            }
                        }
                    }
                    if (!selfCarved && sealMin > sealMax) continue;

                    int loopMin = selfCarved ? Math.min(cMin, sealMin) : sealMin;
                    int loopMax = selfCarved ? Math.max(cMax, sealMax) : sealMax;
                    loopMin = Math.max(minBuildY, loopMin);
                    loopMax = Math.min(maxBuildY, loopMax);

                    for (int y = loopMin; y <= loopMax; y++) {
                        bp.set(wx, y, wz);
                        BlockState cur = chunk.getBlockState(bp);
                        if (cur.is(Blocks.BEDROCK)) continue;
                        if (selfCarved && y >= cMin && y <= cMax) {
                            if (!cur.isAir() || !cur.getFluidState().isEmpty()) {
                                chunk.setBlockState(bp, caveAir, false);
                            }
                        } else if (!cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(bp, deepslate, false);
                        }
                    }
                }
            }
        }
    }
}
