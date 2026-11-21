package com.wegener.worldgen;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * 模块 3：地质驱动型全套地下洞穴、喀斯特充水溶洞/暗河、熔岩管、构造裂隙与封闭含水层。
 *
 * <p>体素规划逻辑见纯 Java {@link DeepCavernsPlanner}；本类负责在 {@code applyCarvers(Carving.AIR)}
 * 阶段全面替代原版洞穴与峡谷雕刻器，将规划结果安全写入 Minecraft 区块。</p>
 */
public final class DeepCaverns {
    private DeepCaverns() {}

    /** 在指定区块内执行深层 3D 洞穴、喀斯特暗河/水洞与封闭含水层雕刻。 */
    public static void carve(long seed, ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int minBuildY = chunk.getMinBuildHeight();
        int[] surfFloor = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                surfFloor[(lz << 4) | lx] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
            }
        }
        DeepCavernsPlanner.ChunkPlan plan = DeepCavernsPlanner.evaluateChunkActions(seed, x0, z0, surfFloor, minBuildY);
        if (plan == null || plan.ySpan == 0) return;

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
                        if (y < sTop) {
                            double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xB45AL, wx, wz + y * 1.7, 7.5, 2, 0.5);
                            BlockState baked = n > 0.14 ? blackstone : smoothBasalt;
                            chunk.setBlockState(bp, baked, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_MAGMA_RIND) {
                        if (y < sTop) {
                            double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x9A6AL, wx, wz + y * 1.7, 7.5, 2, 0.5);
                            BlockState rind = n > 0.04 ? magmaBlock : blackstone;
                            chunk.setBlockState(bp, rind, false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_LAVA_TUBE_WALL) {
                        if (cur.is(Blocks.STONE) || cur.is(Blocks.DEEPSLATE)) {
                            double r = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0x70B7);
                            chunk.setBlockState(bp, r < 0.45 ? smoothBasalt : (r < 0.78 ? basalt : blackstone), false);
                        }
                    } else if (act == DeepCavernsPlanner.ACT_KARST_WALL) {
                        if (cur.is(Blocks.STONE) || cur.is(Blocks.DEEPSLATE)) {
                            double r = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0xCA47);
                            if (r < 0.60) {
                                chunk.setBlockState(bp, r < 0.39 ? calcite : dripstoneBlock, false);
                            }
                        }
                    } else if (act == DeepCavernsPlanner.ACT_FISSURE_WALL) {
                        if (cur.is(Blocks.STONE) || cur.is(Blocks.DEEPSLATE)) {
                            double r = DeepCavernsPlanner.hash01(seed, wx, y, wz, 0xF157);
                            if (r < 0.55) {
                                chunk.setBlockState(bp, r < 0.28 ? tuff : (r < 0.44 ? cobbledDeepslate : basalt), false);
                            }
                        }
                    } else if (act == DeepCavernsPlanner.ACT_AIR) {
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) continue;
                        if (y > baseCeil) {
                            // 天然洞口区二次安全检查：邻近任何水体绝不开口
                            if (WaterFill.top(wx, wz) != WaterFill.NONE
                                    || WaterFill.lavaTop(wx, wz) != WaterFill.NONE
                                    || hasChunkNeighborFluid(chunk, lx, y, lz, wx, wz, np)) {
                                continue;
                            }
                        }
                        chunk.setBlockState(bp, caveAir, false);
                    }
                }
            }
        }
    }

    private static boolean hasChunkNeighborFluid(ChunkAccess chunk, int lx, int y, int lz,
                                                 int wx, int wz, BlockPos.MutableBlockPos np) {
        if (y + 1 < chunk.getMaxBuildHeight() && !chunk.getBlockState(np.set(wx, y + 1, wz)).getFluidState().isEmpty()) {
            return true;
        }
        if (y - 1 >= chunk.getMinBuildHeight() && !chunk.getBlockState(np.set(wx, y - 1, wz)).getFluidState().isEmpty()) {
            return true;
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            int nx = lx + dir.getStepX();
            int nz = lz + dir.getStepZ();
            if (nx >= 0 && nx < 16 && nz >= 0 && nz < 16) {
                if (!chunk.getBlockState(np.set(wx + dir.getStepX(), y, wz + dir.getStepZ())).getFluidState().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 在远古城市周围雕出可探索的深层穹顶大溶洞，并对溶洞外 2 格护壳内的渗水/岩浆做深板岩封堵。 */
    public static void carveAncientCityCaverns(long seed, StructureManager structureManager, ChunkAccess chunk) {
        Structure ancientCity = structureManager.registryAccess().registryOrThrow(Registries.STRUCTURE)
            .get(BuiltinStructures.ANCIENT_CITY);
        if (ancientCity == null) return;
        List<StructureStart> starts = structureManager.startsForStructure(SectionPos.bottomOf(chunk), ancientCity);
        if (starts.isEmpty()) return;

        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight() - 1;
        int[] surfFloor = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                surfFloor[(lz << 4) | lx] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
            }
        }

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
