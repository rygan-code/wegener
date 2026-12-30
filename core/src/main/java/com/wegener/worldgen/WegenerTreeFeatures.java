package com.wegener.worldgen;

import com.mojang.serialization.Codec;
import com.wegener.api.WegenerContentBridge;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * 模组定制树种与程序化乔木/灌木生成器（红杉云杉生态变体、酸沼矮化云杉、环礁/绿洲棕榈与冻原风旗矮曲木/垫状矮灌木）：
 * <ul>
 *   <li>{@link GiantRedwoodFeature}：35–48 格板根超级红杉巨木；</li>
 *   <li>{@link YoungRedwoodFeature}：14–22 格纤细年轻红杉；</li>
 *   <li>{@link BogSpruceFeature}：6–12 格扭曲矮云杉与苔藓枯立木；</li>
 *   <li>{@link #placeAtollPalmTree} 与 {@link #placeTundraKrummholz}：全部使用 BFS {@code commitLeavesWithDistance} + {@code PERSISTENT=false}，砍伐后树叶自然衰变；</li>
 *   <li>{@link #isBlockedBySandBeach}：供 {@code TreeFeatureMixin} 与 {@code WegenerFloraClusterer} 共享的河岸沙滩禁树护栏。</li>
 * </ul>
 */
public final class WegenerTreeFeatures {
    private WegenerTreeFeatures() {}

    private static final int[][] DIRS4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    public static boolean isSandOrGravel(BlockState st) {
        return st.is(Blocks.SAND) || st.is(Blocks.RED_SAND) || st.is(Blocks.GRAVEL);
    }

    /** 禁树直接基底：沙滩、砾石滩、岸缘砂岩/圆石、钙华/盐壳与岩浆块。 */
    public static boolean isIllegalTreeSubstrate(BlockState st) {
        return st.is(Blocks.SAND) || st.is(Blocks.RED_SAND) || st.is(Blocks.GRAVEL)
            || st.is(Blocks.SANDSTONE) || st.is(Blocks.RED_SANDSTONE) || st.is(Blocks.COBBLESTONE)
            || st.is(Blocks.CALCITE) || st.is(Blocks.WHITE_CONCRETE) || st.is(Blocks.MAGMA_BLOCK);
    }

    private static boolean isShoreRockSubstrate(BlockState st) {
        return st.is(Blocks.SANDSTONE) || st.is(Blocks.RED_SANDSTONE) || st.is(Blocks.COBBLESTONE);
    }

    private static final ThreadLocal<double[]> LK_SCRATCH = ThreadLocal.withInitial(() -> new double[3]);
    private static final ThreadLocal<double[]> REDWOOD_EDGE_SCRATCH = ThreadLocal.withInitial(() -> new double[4]);

    private static boolean isNearShoreSubstrateContext(int wx, int groundY, int wz) {
        if (!MacroClimate.isBound() || !MacroHydro.isBound()) return false;
        if (WegenerTreeEcology.isNearWaterwayBank(wx, wz)) return true;
        if (MacroHydro.nearestWetLakeInfo(wx, wz, 24.0, LK_SCRATCH.get())) return true;
        double[] lctx = MacroHydro.lakeShoreContext(wx, wz, groundY);
        if (lctx != null && lctx.length >= 5 && lctx[4] <= 24.0 && groundY <= lctx[0] + 2.5) {
            return true;
        }
        if (MacroErosion.pondRhoWithin(wx, wz, 1.5) < 1.5) return true;
        return groundY <= 66 && MacroClimate.isNearCoastFast(wx, wz);
    }

    /** 统计四邻地基 [-1..+1] 落差范围内沙/砾及临水砂岩/圆石岸滩格数，≥2 即判定为沙滩/岸滩禁树带（供 Mixin 与廊林共用）。 */
    public static boolean hasSandyBankNeighbors(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                                int wx, int groundY, int wz, boolean includeGravel,
                                                BlockPos.MutableBlockPos bp) {
        int sandyNb = 0;
        int shoreRockNb = 0;
        boolean hasWaterNb = false;
        for (int[] d : DIRS4) {
            int nx = wx + d[0], nz = wz + d[1];
            for (int dy = 1; dy >= -1; dy--) {
                BlockState ns = chunk != null
                    ? ChunkAccessUtil.readState(level, chunk, x0, z0, nx, groundY + dy, nz, bp)
                    : level.getBlockState(bp.set(nx, groundY + dy, nz));
                if (ns.isAir() || ns.is(Blocks.SNOW) || (ns.canBeReplaced() && ns.getFluidState().isEmpty())) continue;
                if (ns.is(Blocks.SAND) || ns.is(Blocks.RED_SAND) || (includeGravel && ns.is(Blocks.GRAVEL))) {
                    sandyNb++;
                } else if (isShoreRockSubstrate(ns)) {
                    shoreRockNb++;
                } else if (!ns.getFluidState().isEmpty()) {
                    hasWaterNb = true;
                }
                break;
            }
            if (sandyNb >= 2) return true;
        }
        if (sandyNb + shoreRockNb >= 2) {
            if (sandyNb >= 1 || hasWaterNb) return true;
            return isNearShoreSubstrateContext(wx, groundY, wz);
        }
        return false;
    }

    /** 统一全地表沙砾岸滩与非法基底禁树判定（供 {@code TreeFeatureMixin} 与定制树种调用，{@code treeOrigin} 为树干底格）。 */
    public static boolean isBlockedBySandBeach(WorldGenLevel level, BlockPos treeOrigin, boolean is2x2Footprint) {
        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        int ox = treeOrigin.getX(), oy = treeOrigin.getY(), oz = treeOrigin.getZ();
        BlockState below = level.getBlockState(bp.set(ox, oy - 1, oz));
        if (below.isAir() || (below.canBeReplaced() && below.getFluidState().isEmpty())) {
            below = level.getBlockState(bp.set(ox, oy - 2, oz));
        }
        if (isIllegalTreeSubstrate(below)) {
            return true;
        }
        if (is2x2Footprint) {
            for (int dz = 0; dz <= 1; dz++) {
                for (int dx = 0; dx <= 1; dx++) {
                    BlockState st = level.getBlockState(bp.set(ox + dx, oy - 1, oz + dz));
                    if (st.isAir() || (st.canBeReplaced() && st.getFluidState().isEmpty())) {
                        st = level.getBlockState(bp.set(ox + dx, oy - 2, oz + dz));
                    }
                    if (!st.getFluidState().isEmpty() || isIllegalTreeSubstrate(st)) {
                        return true;
                    }
                }
            }
        }
        if (hasSandyBankNeighbors(level, null, 0, 0, ox, oy - 1, oz, true, bp)) {
            return true;
        }
        return is2x2Footprint && hasSandyBankNeighbors(level, null, 0, 0, ox + 1, oy - 1, oz + 1, true, bp);
    }

    /** 河岸廊林与河心洲沙砾滩禁树判定（供 {@code WegenerFloraClusterer} 调用，{@code groundY} 为地表实土顶格）。 */
    public static boolean isBlockedBySandBeach(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                               int wx, int groundY, int wz, BlockPos.MutableBlockPos bp) {
        if (isIllegalTreeSubstrate(ChunkAccessUtil.readState(level, chunk, x0, z0, wx, groundY, wz, bp))) {
            return true;
        }
        return hasSandyBankNeighbors(level, chunk, x0, z0, wx, groundY, wz, true, bp);
    }

    /** 热带白沙礁岛（Motu）与山前泉眼绿洲斜倚棕榈树（6 邻域全连通垂梢 + BFS 叶距，{@code PERSISTENT=false}）。 */
    public static void placeAtollPalmTree(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                          int rootX, int rootY, int rootZ, long seed,
                                          BlockPos.MutableBlockPos bp) {
        int h = 4 + (int) (3 * GeoMath.hash01(seed ^ 0xC02D1L, rootX, rootZ));
        if (rootY + h + 2 >= chunk.getMaxBuildHeight()) return;
        for (int dy = 1; dy <= h; dy++) {
            if (!chunk.getBlockState(bp.set(rootX, rootY + dy, rootZ)).isAir()) return;
        }
        int dirIdx = (int) (4 * GeoMath.hash01(seed ^ 0xC02D2L, rootX, rootZ)) & 3;
        int leanX = DIRS4[dirIdx][0], leanZ = DIRS4[dirIdx][1];
        int topX = rootX + (h >= 5 ? 2 * leanX : leanX);
        int topZ = rootZ + (h >= 5 ? 2 * leanZ : leanZ);
        if (topX < x0 + 2 || topX > x0 + 13 || topZ < z0 + 2 || topZ > z0 + 13) return;

        BlockState log = Blocks.JUNGLE_LOG.defaultBlockState();
        BlockState leaf = Blocks.JUNGLE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false);
        List<BlockPos> woods = new ArrayList<>(8);
        HashSet<BlockPos> leaves = new HashSet<>(24);

        int cx = rootX, cz = rootZ;
        for (int dy = 1; dy <= h; dy++) {
            if (dy == 3 || (h >= 5 && dy == h)) {
                cx += leanX;
                cz += leanZ;
            }
            if (cx < x0 || cx > x0 + 15 || cz < z0 || cz > z0 + 15) break;
            bp.set(cx, rootY + dy, cz);
            BlockState cur = chunk.getBlockState(bp);
            if (cur.isAir() || (cur.canBeReplaced() && cur.getFluidState().isEmpty())) {
                chunk.setBlockState(bp, log, false);
                woods.add(bp.immutable());
            }
        }
        if (woods.isEmpty()) return;

        int topY = rootY + h;
        collectLeafSafe(level, chunk, x0, z0, bp.set(cx, topY + 1, cz), leaves);
        for (int[] d : DIRS4) {
            collectLeafSafe(level, chunk, x0, z0, bp.set(cx + d[0], topY, cz + d[1]), leaves);
            collectLeafSafe(level, chunk, x0, z0, bp.set(cx + d[0] * 2, topY, cz + d[1] * 2), leaves);
            // 垂梢在 r=2 下延 1 格再外伸 r=3，确保 6 邻域严格连通（DISTANCE <= 4），砍伐后自然衰变且未砍时不脱落
            collectLeafSafe(level, chunk, x0, z0, bp.set(cx + d[0] * 2, topY - 1, cz + d[1] * 2), leaves);
            collectLeafSafe(level, chunk, x0, z0, bp.set(cx + d[0] * 3, topY - 1, cz + d[1] * 3), leaves);
        }
        commitLeavesWithDistanceSafe(level, chunk, x0, z0, woods, leaves, leaf, true);
    }

    /**
     * 森林冻原风旗矮曲木与苔原垫状矮灌木（严格限制在本区块内，全部使用 {@code PERSISTENT=false} + BFS 叶距）。
     * 垫状矮灌木在中心正下方埋置 1 格木质根茎原木，保证自然状态 {@code DISTANCE <= 2} 绝不误衰变、砍伐后可自然衰变。
     */
    public static void placeTundraKrummholz(long seed, WorldGenLevel level, ChunkAccess chunk,
                                            int x0, int z0, int sx, int y, int sz,
                                            boolean isForestTundra, BlockPos.MutableBlockPos bp) {
        if (isForestTundra && GeoMath.hash01(seed ^ 0x7A24L, sx, sz) < 0.55) {
            int hTree = 1 + (int) (3 * GeoMath.hash01(seed ^ 0x7A25L, sx, sz));
            if (y + hTree + 2 >= chunk.getMaxBuildHeight()) return;
            BlockState log = Blocks.SPRUCE_LOG.defaultBlockState();
            BlockState leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false);
            List<BlockPos> woods = new ArrayList<>(4);
            HashSet<BlockPos> leafSet = new HashSet<>(8);
            for (int dy = 1; dy <= hTree; dy++) {
                bp.set(sx, y + dy, sz);
                BlockState cur = chunk.getBlockState(bp);
                if (cur.isAir() || (cur.canBeReplaced() && cur.getFluidState().isEmpty())) {
                    chunk.setBlockState(bp, log, false);
                    woods.add(bp.immutable());
                }
            }
            if (woods.isEmpty()) return;
            double[] wind = MacroClimate.windUpwindPublic(sz);
            int leeDx = (int) Math.round(-wind[0]);
            int leeDz = (int) Math.round(-wind[1]);
            if (leeDx == 0 && leeDz == 0) leeDx = 1;
            collectLeafSafe(level, chunk, x0, z0, bp.set(sx, y + hTree + 1, sz), leafSet);
            int[][] crown = leeDx != 0
                ? new int[][] {{leeDx, 0}, {0, 1}, {0, -1}}
                : new int[][] {{0, leeDz}, {1, 0}, {-1, 0}};
            for (int[] off : crown) {
                collectLeafSafe(level, chunk, x0, z0, bp.set(sx + off[0], y + hTree, sz + off[1]), leafSet);
            }
            commitLeavesWithDistanceSafe(level, chunk, x0, z0, woods, leafSet, leaves, true);
            return;
        }

        if (y + 2 >= chunk.getMaxBuildHeight()) return;
        bp.set(sx, y + 1, sz);
        BlockState sCur = chunk.getBlockState(bp);
        if (!sCur.isAir() && !(sCur.canBeReplaced() && sCur.getFluidState().isEmpty())) return;

        Block shrubBlk;
        Block rootLogBlk;
        if (isForestTundra) {
            shrubBlk = Blocks.OAK_LEAVES;
            rootLogBlk = Blocks.OAK_LOG;
        } else if (GeoMath.hash01(seed ^ 0x7A28L, sx, sz) < 0.35) {
            shrubBlk = Blocks.AZALEA_LEAVES;
            rootLogBlk = Blocks.OAK_LOG;
        } else {
            shrubBlk = Blocks.SPRUCE_LEAVES;
            rootLogBlk = Blocks.SPRUCE_LOG;
        }
        List<BlockPos> woods = new ArrayList<>(1);
        HashSet<BlockPos> leafSet = new HashSet<>(2);

        bp.set(sx, y, sz);
        chunk.setBlockState(bp, rootLogBlk.defaultBlockState(), false);
        woods.add(bp.immutable());
        leafSet.add(new BlockPos(sx, y + 1, sz));

        int sx2 = sx + (GeoMath.hash01(seed ^ 0x7A27L, sx, sz) < 0.5 ? 1 : -1);
        if (sx2 >= x0 && sx2 <= x0 + 15) {
            BlockState under = chunk.getBlockState(bp.set(sx2, y, sz));
            bp.set(sx2, y + 1, sz);
            BlockState s2Cur = chunk.getBlockState(bp);
            if ((s2Cur.isAir() || (s2Cur.canBeReplaced() && s2Cur.getFluidState().isEmpty()))
                    && under.blocksMotion() && under.getFluidState().isEmpty()
                    && !under.is(Blocks.SNOW) && !under.is(Blocks.POWDER_SNOW) && !under.is(Blocks.ICE)
                    && !under.is(Blocks.PACKED_ICE) && !under.is(Blocks.BLUE_ICE)
                    && !under.is(Blocks.SNOW_BLOCK) && !under.is(Blocks.MAGMA_BLOCK)) {
                leafSet.add(bp.immutable());
            }
        }
        BlockState leaves = shrubBlk.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false);
        commitLeavesWithDistanceSafe(level, chunk, x0, z0, woods, leafSet, leaves, true);
    }

    private static boolean canPlaceLeafState(BlockState st) {
        if (!st.getFluidState().isEmpty()) return false;
        return st.isAir() || st.canBeReplaced() || st.is(Blocks.SNOW);
    }

    private static void collectLeafSafe(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                        BlockPos pos, HashSet<BlockPos> leafSet) {
        if (pos.getY() < chunk.getMinBuildHeight() + 2 || pos.getY() >= chunk.getMaxBuildHeight() - 1) return;
        if (!ChunkAccessUtil.isInChunk(x0, z0, pos.getX(), pos.getZ()) && !ChunkAccessUtil.canWrite(level, pos)) return;
        BlockState st = ChunkAccessUtil.readState(level, chunk, x0, z0, pos);
        if (canPlaceLeafState(st)) {
            leafSet.add(pos.immutable());
        }
    }

    private static void commitLeavesWithDistanceSafe(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                                     List<BlockPos> woods, HashSet<BlockPos> leafSet,
                                                     BlockState baseLeaf, boolean dropDisconnected) {
        if (leafSet.isEmpty()) return;
        HashMap<BlockPos, Integer> distMap = new HashMap<>(woods.size() + leafSet.size());
        ArrayDeque<BlockPos> q = new ArrayDeque<>(woods.size() + leafSet.size());
        for (BlockPos wp : woods) {
            if (distMap.putIfAbsent(wp, 0) == null) {
                q.add(wp);
            }
        }
        Direction[] dirs = Direction.values();
        while (!q.isEmpty()) {
            BlockPos cur = q.poll();
            int d = distMap.get(cur);
            if (d >= 6) continue;
            for (Direction dir : dirs) {
                BlockPos nb = cur.relative(dir);
                if (leafSet.contains(nb) && distMap.putIfAbsent(nb, d + 1) == null) {
                    q.add(nb);
                }
            }
        }
        for (BlockPos lp : leafSet) {
            Integer dist = distMap.get(lp);
            if (dist != null && dist == 0) continue;
            if (dist == null && dropDisconnected) continue;
            if (!canPlaceLeafState(ChunkAccessUtil.readState(level, chunk, x0, z0, lp))) continue;
            int d = dist == null ? 6 : Math.max(1, Math.min(6, dist));
            ChunkAccessUtil.writeBlockQuiet(level, chunk, x0, z0, lp, baseLeaf.setValue(LeavesBlock.DISTANCE, d));
        }
    }

    private static boolean canSoilSupportTree(BlockState st, boolean includeBogSoils) {
        if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
                || st.is(Blocks.PODZOL) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK)
                || st.is(BlockTags.DIRT) || st.is(Blocks.FARMLAND)) {
            return true;
        }
        return includeBogSoils && (WegenerContentBridge.isPeatBlock(st)
            || st.is(Blocks.MUD) || st.is(Blocks.MUDDY_MANGROVE_ROOTS));
    }

    private static boolean canReplaceForWood(BlockState st) {
        if (!st.getFluidState().isEmpty()) return false;
        return st.isAir() || st.canBeReplaced() || st.is(BlockTags.LEAVES) || st.is(BlockTags.SAPLINGS)
            || st.is(BlockTags.REPLACEABLE_BY_TREES) || st.is(BlockTags.FLOWERS)
            || st.is(Blocks.BROWN_MUSHROOM) || st.is(Blocks.RED_MUSHROOM) || st.is(Blocks.SWEET_BERRY_BUSH)
            || st.is(Blocks.SNOW) || st.is(Blocks.MOSS_CARPET) || WegenerContentBridge.isReindeerLichen(st);
    }

    private static boolean canPassUpperTrunk(BlockState st) {
        return canReplaceForWood(st) || st.is(BlockTags.LOGS);
    }

    private static int applyEcologyAndStunt(FeaturePlaceContext<NoneFeatureConfiguration> ctx,
                                            int origHeight, boolean is2x2Footprint) {
        WorldGenLevel level = ctx.level();
        if (!(level instanceof WorldGenRegion)
                || !(ctx.chunkGenerator() instanceof WegenerChunkGenerator)) {
            return origHeight;
        }
        long seed = level.getSeed();
        if (!MacroTerrain.isBoundTo(seed)) {
            return origHeight;
        }
        BlockPos pos = ctx.origin();
        if (isBlockedBySandBeach(level, pos, is2x2Footprint)) {
            return -1;
        }
        double keep = WegenerTreeEcology.survivalChance(seed, pos.getX(), pos.getY(), pos.getZ());
        if (keep <= 0.0 || (keep < 1.0 && ctx.random().nextDouble() >= keep)) {
            return -1;
        }
        return WegenerTreeEcology.stuntHeight(origHeight,
            WegenerTreeEcology.treelineStuntScale(pos.getX(), pos.getY(), pos.getZ()));
    }

    private static boolean canPlaceLeaf(WorldGenLevel level, BlockPos pos) {
        BlockState st = level.getBlockState(pos);
        if (!st.getFluidState().isEmpty()) return false;
        return st.isAir() || st.canBeReplaced() || st.is(Blocks.SNOW);
    }

    private static void placeWood(WorldGenLevel level, BlockPos pos, BlockState woodState, List<BlockPos> woods) {
        level.setBlock(pos, woodState, 18);
        woods.add(pos.immutable());
    }

    private static void collectLeaf(WorldGenLevel level, BlockPos pos, HashSet<BlockPos> leafSet) {
        if (pos.getY() >= level.getMinBuildHeight() + 2 && pos.getY() < level.getMaxBuildHeight() - 1
                && canPlaceLeaf(level, pos)) {
            leafSet.add(pos.immutable());
        }
    }

    private static void commitLeavesWithDistance(WorldGenLevel level, List<BlockPos> woods,
                                                 HashSet<BlockPos> leafSet, BlockState baseLeaf) {
        if (leafSet.isEmpty()) return;
        HashMap<BlockPos, Integer> distMap = new HashMap<>(woods.size() + leafSet.size());
        ArrayDeque<BlockPos> q = new ArrayDeque<>(woods.size() + leafSet.size());
        for (BlockPos wp : woods) {
            if (distMap.putIfAbsent(wp, 0) == null) {
                q.add(wp);
            }
        }
        Direction[] dirs = Direction.values();
        while (!q.isEmpty()) {
            BlockPos cur = q.poll();
            int d = distMap.get(cur);
            if (d >= 6) continue;
            for (Direction dir : dirs) {
                BlockPos nb = cur.relative(dir);
                if (leafSet.contains(nb) && distMap.putIfAbsent(nb, d + 1) == null) {
                    q.add(nb);
                }
            }
        }
        for (BlockPos lp : leafSet) {
            Integer dist = distMap.get(lp);
            if (dist != null && dist == 0) continue;
            if (!canPlaceLeaf(level, lp)) continue;
            int d = dist == null ? 6 : Math.max(1, Math.min(6, dist));
            level.setBlock(lp, baseLeaf.setValue(LeavesBlock.DISTANCE, d), 18);
        }
    }

    private static boolean groundColumn(WorldGenLevel level, BlockPos.MutableBlockPos bp, int x, int startY, int z,
                                        BlockState wood, int maxDrop, List<BlockPos> woods) {
        int minY = level.getMinBuildHeight() + 1;
        int supportDy = -1;
        for (int dy = 0; dy <= maxDrop + 1; dy++) {
            int y = startY - dy;
            if (y < minY) return false;
            bp.set(x, y, z);
            BlockState st = level.getBlockState(bp);
            if (!st.getFluidState().isEmpty()) return false;
            if (!canReplaceForWood(st) && st.blocksMotion()) {
                supportDy = dy;
                break;
            }
            if (!canReplaceForWood(st)) return false;
        }
        if (supportDy < 0) return false;
        for (int dy = 0; dy < supportDy; dy++) {
            bp.set(x, startY - dy, z);
            placeWood(level, bp, wood, woods);
        }
        return true;
    }

    /** 35–48 格超级红杉巨木（2×2 树干渐收至 1×1 塔尖，地面板根下探实体，高耸分层展翼树冠；林缘过渡带按生态适宜度平滑降高并混交年轻红杉与伴生乔木）。 */
    public static final class GiantRedwoodFeature extends Feature<NoneFeatureConfiguration> {
        public GiantRedwoodFeature(Codec<NoneFeatureConfiguration> codec) {
            super(codec);
        }

        @Override
        public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
            WorldGenLevel level = ctx.level();
            BlockPos origin = ctx.origin();
            RandomSource rng = ctx.random();
            int ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();

            int baseHeight = 35 + rng.nextInt(14);
            double suit = 1.0;
            int height;
            boolean worldGen = (level instanceof WorldGenRegion)
                && (ctx.chunkGenerator() instanceof WegenerChunkGenerator)
                && MacroTerrain.isBoundTo(level.getSeed());
            if (worldGen) {
                long seed = level.getSeed();
                double keep = WegenerTreeEcology.survivalChance(seed, ox, oy, oz);
                if (keep <= 0.0 || (keep < 1.0 && rng.nextDouble() >= keep)) return false;

                double[] edge = REDWOOD_EDGE_SCRATCH.get();
                WegenerTreeEcology.redwoodEdgeInfoInto(ox, oy, oz, edge);
                suit = edge[0];
                double openEdgeFrac = edge[1];
                int companionKind = (int) Math.round(edge[2]);

                double openKeep = WegenerTreeEcology.redwoodOpenEdgeKeepChance(suit, openEdgeFrac);
                if (openKeep < 1.0 && rng.nextDouble() >= openKeep) return false;

                double giantKeep = WegenerTreeEcology.redwoodGiantKeepChance(suit);
                if (giantKeep <= 0.0 || (giantKeep < 1.0 && rng.nextDouble() >= giantKeep)) {
                    if (isBlockedBySandBeach(level, origin, false)) return false;
                    double youngShare = 0.25 + 0.55 * GeoMath.clamp01(suit / 0.65);
                    if (rng.nextDouble() < youngShare) {
                        float yScale = Math.min(WegenerTreeEcology.redwoodYoungHeightScale(suit),
                            WegenerTreeEcology.treelineStuntScale(ox, oy, oz));
                        int yh = WegenerTreeEcology.stuntHeight(14 + rng.nextInt(8), yScale);
                        return placeYoungRedwoodStructure(level, origin, rng, yh);
                    }
                    return placeRedwoodCompanionTree(level, origin, rng, companionKind, suit);
                }

                if (isBlockedBySandBeach(level, origin, true)) return false;
                float gScale = Math.min(WegenerTreeEcology.redwoodGiantHeightScale(suit),
                    WegenerTreeEcology.treelineStuntScale(ox, oy, oz));
                height = WegenerTreeEcology.stuntHeight(baseHeight, gScale);
            } else {
                height = baseHeight;
            }
            if (height < 14 || oy + height + 3 >= level.getMaxBuildHeight()) return false;

            BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
            // 校验 2×2 基座土壤（允许微坡落差 <= 1）
            for (int dz = 0; dz <= 1; dz++) {
                for (int dx = 0; dx <= 1; dx++) {
                    bp.set(ox + dx, oy - 1, oz + dz);
                    BlockState soil = level.getBlockState(bp);
                    if (!canSoilSupportTree(soil, true)) {
                        if (!canReplaceForWood(soil)) return false;
                        bp.set(ox + dx, oy - 2, oz + dz);
                        if (!canSoilSupportTree(level.getBlockState(bp), true)) return false;
                    }
                    bp.set(ox + dx, oy, oz + dz);
                    BlockState cur = level.getBlockState(bp);
                    if (!canReplaceForWood(cur)) return false;
                }
            }
            // 预选 1×1 塔尖偏移并严格按实际柱形检验树干净空
            int trunk2End = (int) Math.round(height * 0.62);
            int spireOffX = rng.nextInt(2), spireOffZ = rng.nextInt(2);
            for (int y = 1; y <= height; y++) {
                if (y <= trunk2End) {
                    for (int dz = 0; dz <= 1; dz++) {
                        for (int dx = 0; dx <= 1; dx++) {
                            bp.set(ox + dx, oy + y, oz + dz);
                            BlockState cur = level.getBlockState(bp);
                            boolean ok = y < 10 ? canReplaceForWood(cur) : canPassUpperTrunk(cur);
                            if (!ok) return false;
                        }
                    }
                } else {
                    bp.set(ox + spireOffX, oy + y, oz + spireOffZ);
                    if (!canPassUpperTrunk(level.getBlockState(bp))) return false;
                }
            }

            BlockState logY = Blocks.SPRUCE_LOG.defaultBlockState();
            BlockState bark = Blocks.SPRUCE_WOOD.defaultBlockState();
            BlockState leaf = Blocks.SPRUCE_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.PERSISTENT, false);
            List<BlockPos> woods = new ArrayList<>(256);
            HashSet<BlockPos> leaves = new HashSet<>(512);

            double sizeRatio = GeoMath.clamp((height - 18.0) / 22.0, 0.0, 1.0);
            double crownRScale = 0.68 + 0.32 * sizeRatio;
            float podzolChance = (float) (0.72 * (0.35 + 0.65 * suit));

            // 若树下为草或苔藓，转为红杉落叶灰化土环（林缘随适宜度渐弱）
            for (int dz = -2; dz <= 3; dz++) {
                for (int dx = -2; dx <= 3; dx++) {
                    if (dx * dx + dz * dz > 10) continue;
                    bp.set(ox + dx, oy - 1, oz + dz);
                    BlockState g = level.getBlockState(bp);
                    if ((g.is(Blocks.GRASS_BLOCK) || g.is(Blocks.DIRT)) && rng.nextFloat() < podzolChance) {
                        level.setBlock(bp, Blocks.PODZOL.defaultBlockState(), 18);
                    }
                }
            }

            // 1. 强壮地面板根（按树高比例收束，2–3 格跨度且每根向下锚定实土，杜绝浮空）
            int baseFlare = (int) Math.round(2.5 + 3.0 * sizeRatio) + rng.nextInt(height >= 32 ? 4 : 2);
            int flareH = Math.min(Math.max(2, height - 10), baseFlare);
            int[][] innerButtress = {{-1, 0}, {-1, 1}, {2, 0}, {2, 1}, {0, -1}, {1, -1}, {0, 2}, {1, 2}};
            for (int[] off : innerButtress) {
                int rx = ox + off[0], rz = oz + off[1];
                int hB = Math.max(2, flareH - 1 - rng.nextInt(3));
                if (groundColumn(level, bp, rx, oy, rz, bark, 3, woods)) {
                    for (int y = 1; y <= hB; y++) {
                        bp.set(rx, oy + y, rz);
                        if (canReplaceForWood(level.getBlockState(bp))) {
                            placeWood(level, bp, bark, woods);
                        }
                    }
                }
            }
            if (height >= 30) {
                int[][] outerButtress = {{-2, 0}, {3, 1}, {0, -2}, {1, 3}};
                for (int[] off : outerButtress) {
                    if (rng.nextFloat() < 0.25f) continue;
                    int rx = ox + off[0], rz = oz + off[1];
                    int hB = 1 + rng.nextInt(2);
                    if (groundColumn(level, bp, rx, oy, rz, bark, 3, woods)) {
                        for (int y = 1; y <= hB; y++) {
                            bp.set(rx, oy + y, rz);
                            if (canReplaceForWood(level.getBlockState(bp))) {
                                placeWood(level, bp, bark, woods);
                            }
                        }
                    }
                }
            }

            // 2. 主干（四柱基座向下锚实，底部 2×2 巍峨通直至 62% 树高，上部收为 1×1 树梢）
            for (int dz = 0; dz <= 1; dz++) {
                for (int dx = 0; dx <= 1; dx++) {
                    groundColumn(level, bp, ox + dx, oy - 1, oz + dz, logY, 2, woods);
                }
            }
            for (int y = 0; y <= trunk2End; y++) {
                for (int dz = 0; dz <= 1; dz++) {
                    for (int dx = 0; dx <= 1; dx++) {
                        bp.set(ox + dx, oy + y, oz + dz);
                        placeWood(level, bp, logY, woods);
                    }
                }
            }
            for (int y = trunk2End + 1; y <= height - 2; y++) {
                bp.set(ox + spireOffX, oy + y, oz + spireOffZ);
                placeWood(level, bp, logY, woods);
            }

            // 3. 大教堂式下部小断枝 stubs（保留下部高阔林下空间）
            int stubStart = flareH + 4;
            int crownStart = (int) Math.round(height * 0.36);
            for (int y = stubStart; y < crownStart - 1; y += 3 + rng.nextInt(2)) {
                Direction dir = Direction.Plane.HORIZONTAL.getRandomDirection(rng);
                int sx = (dir.getStepX() > 0 ? 1 : 0) + ox + dir.getStepX();
                int sz = (dir.getStepZ() > 0 ? 1 : 0) + oz + dir.getStepZ();
                BlockState axisWood = Blocks.SPRUCE_WOOD.defaultBlockState();
                bp.set(sx, oy + y, sz);
                if (canReplaceForWood(level.getBlockState(bp))) {
                    placeWood(level, bp, axisWood, woods);
                }
            }

            // 4. 分层错落伸展型伞盖轮生冠（高距错层留出透气隙，末梢微垂；收尖段随 1×1 树梢偏心对齐，冠幅随树高成比例收束）
            for (int y = crownStart; y <= height - 3; y += 3) {
                double t = (double) (y - crownStart) / Math.max(1.0, (height - 3) - crownStart);
                double maxR = (5.4 - 3.3 * Math.pow(t, 0.88)) * crownRScale;
                int yLayer = oy + y + (rng.nextInt(3) - 1);
                if (yLayer <= oy + flareH + 3) continue;
                boolean upperSpire = yLayer > oy + trunk2End;
                double cxCenter = upperSpire ? (ox + spireOffX) : (ox + 0.5);
                double czCenter = upperSpire ? (oz + spireOffZ) : (oz + 0.5);

                // 3–5 条横向主侧枝辐条
                int spokes = t < 0.72 ? (3 + rng.nextInt(3)) : 2;
                double baseAng = rng.nextDouble() * Math.PI * 2.0;
                for (int s = 0; s < spokes; s++) {
                    double ang = baseAng + s * (Math.PI * 2.0 / spokes) + (rng.nextDouble() - 0.5) * 0.45;
                    double rSpoke = maxR * (0.78 + 0.32 * rng.nextDouble());
                    double cos = Math.cos(ang), sin = Math.sin(ang);
                    BlockState limb = (Math.abs(cos) >= Math.abs(sin))
                        ? Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X)
                        : Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z);
                    int subSteps = Math.max(1, (int) Math.ceil(rSpoke * 1.7));
                    int prevBx = Integer.MIN_VALUE, prevBz = Integer.MIN_VALUE;
                    for (int step = 1; step <= subSteps; step++) {
                        double dist = step * 0.5;
                        if (dist > rSpoke * 0.85) break;
                        int bx = (int) Math.round(cxCenter + cos * dist);
                        int bz = (int) Math.round(czCenter + sin * dist);
                        if (prevBx != Integer.MIN_VALUE && bx != prevBx && bz != prevBz) {
                            bp.set(bx, yLayer, prevBz);
                            if (canReplaceForWood(level.getBlockState(bp))) {
                                placeWood(level, bp, limb, woods);
                            }
                        }
                        bp.set(bx, yLayer, bz);
                        if (canReplaceForWood(level.getBlockState(bp))) {
                            placeWood(level, bp, limb, woods);
                        }
                        prevBx = bx;
                        prevBz = bz;
                    }
                    // 侧枝远端舒展羽片与垂梢（所有叶块均紧贴六邻域木质枝条 ≤ 4 格，防止自然衰变）
                    int rCeil = (int) Math.ceil(rSpoke) + 1;
                    for (int dz = -rCeil; dz <= rCeil; dz++) {
                        for (int dx = -rCeil; dx <= rCeil; dx++) {
                            int wx = (int) Math.round(cxCenter + dx);
                            int wz = (int) Math.round(czCenter + dz);
                            double proj = dx * cos + dz * sin;
                            double perp = Math.abs(-dx * sin + dz * cos);
                            if (proj < 0.5 || proj > rSpoke + 0.4 || perp > 1.55 - 0.65 * (proj / Math.max(1.0, rSpoke))) {
                                continue;
                            }
                            bp.set(wx, yLayer, wz);
                            collectLeaf(level, bp, leaves);
                            if (proj < rSpoke * 0.75 && perp < 1.2) {
                                bp.set(wx, yLayer + 1, wz);
                                collectLeaf(level, bp, leaves);
                            }
                            if (proj > rSpoke * 0.70 && rng.nextFloat() < 0.55f) {
                                bp.set(wx, yLayer - 1, wz);
                                collectLeaf(level, bp, leaves);
                            }
                        }
                    }
                }
                // 环干核心绿冠垫
                int coreR = Math.max(1, (int) Math.round(maxR * 0.48));
                int cMinX = upperSpire ? (ox + spireOffX - coreR) : (ox - coreR);
                int cMaxX = upperSpire ? (ox + spireOffX + coreR) : (ox + 1 + coreR);
                int cMinZ = upperSpire ? (oz + spireOffZ - coreR) : (oz - coreR);
                int cMaxZ = upperSpire ? (oz + spireOffZ + coreR) : (oz + 1 + coreR);
                for (int wz = cMinZ; wz <= cMaxZ; wz++) {
                    for (int wx = cMinX; wx <= cMaxX; wx++) {
                        double d = Math.hypot(wx - cxCenter, wz - czCenter);
                        if (d <= maxR * 0.52) {
                            bp.set(wx, yLayer, wz);
                            collectLeaf(level, bp, leaves);
                            if (d <= maxR * 0.35) {
                                bp.set(wx, yLayer + 1, wz);
                                collectLeaf(level, bp, leaves);
                            }
                        }
                    }
                }
            }

            // 5. 高耸收尖塔顶（height - 3 .. height + 1）
            int sx = ox + spireOffX, sz = oz + spireOffZ;
            for (int dy = -2; dy <= 1; dy++) {
                int ty = oy + height + dy;
                int rad = dy <= -1 ? 1 : 0;
                for (int dz = -rad; dz <= rad; dz++) {
                    for (int dx = -rad; dx <= rad; dx++) {
                        if (Math.abs(dx) + Math.abs(dz) > 1) continue;
                        bp.set(sx + dx, ty, sz + dz);
                        collectLeaf(level, bp, leaves);
                    }
                }
            }
            commitLeavesWithDistance(level, woods, leaves, leaf);
            return true;
        }
    }

    /** 14–22 格纤细年轻红杉（1×1 云杉干、疏朗高窄树冠与轻微板根，可由单棵云杉树苗长出；外缘平滑混交伴生乔木）。 */
    public static final class YoungRedwoodFeature extends Feature<NoneFeatureConfiguration> {
        public YoungRedwoodFeature(Codec<NoneFeatureConfiguration> codec) {
            super(codec);
        }

        @Override
        public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
            WorldGenLevel level = ctx.level();
            BlockPos origin = ctx.origin();
            RandomSource rng = ctx.random();
            int ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();

            int baseHeight = 14 + rng.nextInt(9);
            int height;
            boolean worldGen = (level instanceof WorldGenRegion)
                && (ctx.chunkGenerator() instanceof WegenerChunkGenerator)
                && MacroTerrain.isBoundTo(level.getSeed());
            if (worldGen) {
                if (isBlockedBySandBeach(level, origin, false)) return false;
                double keep = WegenerTreeEcology.survivalChance(level.getSeed(), ox, oy, oz);
                if (keep <= 0.0 || (keep < 1.0 && rng.nextDouble() >= keep)) return false;

                double[] edge = REDWOOD_EDGE_SCRATCH.get();
                WegenerTreeEcology.redwoodEdgeInfoInto(ox, oy, oz, edge);
                double suit = edge[0];
                double openEdgeFrac = edge[1];
                int companionKind = (int) Math.round(edge[2]);

                double openKeep = WegenerTreeEcology.redwoodOpenEdgeKeepChance(suit, openEdgeFrac);
                if (openKeep < 1.0 && rng.nextDouble() >= openKeep) return false;

                if (suit < 0.38 && rng.nextDouble() < 0.42 * (1.0 - suit / 0.38)) {
                    return placeRedwoodCompanionTree(level, origin, rng, companionKind, suit);
                }
                float yScale = Math.min(WegenerTreeEcology.redwoodYoungHeightScale(suit),
                    WegenerTreeEcology.treelineStuntScale(ox, oy, oz));
                height = WegenerTreeEcology.stuntHeight(baseHeight, yScale);
            } else {
                height = baseHeight;
            }
            return placeYoungRedwoodStructure(level, origin, rng, height);
        }
    }

    /** 供 {@code TreeFeatureMixin} 在邻接森林外侧 ≤26 格软过渡带放置纤细先锋年轻红杉（全部叶距 BFS、自然衰变）。 */
    public static boolean placePioneerYoungRedwood(WorldGenLevel level, BlockPos origin, RandomSource rng, int height) {
        return placeYoungRedwoodStructure(level, origin, rng, height);
    }

    private static boolean placeYoungRedwoodStructure(WorldGenLevel level, BlockPos origin, RandomSource rng, int height) {
        int ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();
        if (height < 8 || oy + height + 2 >= level.getMaxBuildHeight()) return false;

        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        bp.set(ox, oy - 1, oz);
        if (!canSoilSupportTree(level.getBlockState(bp), true)) return false;
        for (int y = 0; y <= height; y++) {
            bp.set(ox, oy + y, oz);
            BlockState cur = level.getBlockState(bp);
            boolean ok = y < 6 ? canReplaceForWood(cur) : canPassUpperTrunk(cur);
            if (!ok) return false;
        }

        BlockState log = Blocks.SPRUCE_LOG.defaultBlockState();
        BlockState bark = Blocks.SPRUCE_WOOD.defaultBlockState();
        BlockState leaf = Blocks.SPRUCE_LEAVES.defaultBlockState()
            .setValue(LeavesBlock.PERSISTENT, false);
        List<BlockPos> woods = new ArrayList<>(32);
        HashSet<BlockPos> leaves = new HashSet<>(128);

        // 基座 2 条短地面根爪
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            if (rng.nextFloat() < 0.45f) {
                groundColumn(level, bp, ox + dir.getStepX(), oy, oz + dir.getStepZ(), bark, 2, woods);
            }
        }
        for (int y = 0; y <= height - 2; y++) {
            bp.set(ox, oy + y, oz);
            placeWood(level, bp, log, woods);
        }

        double radScale = 0.80 + 0.20 * GeoMath.clamp01((height - 10.0) / 10.0);
        int crownStart = Math.min(Math.max(3, height - 4), 4 + rng.nextInt(3));
        for (int y = crownStart; y <= height - 2; y += 2) {
            double t = (double) (y - crownStart) / Math.max(1.0, (height - 2) - crownStart);
            double rad = (2.6 - 1.5 * Math.pow(t, 0.9)) * radScale;
            int rInt = (int) Math.ceil(rad);
            for (int dz = -rInt; dz <= rInt; dz++) {
                for (int dx = -rInt; dx <= rInt; dx++) {
                    double d = Math.hypot(dx, dz);
                    if (d > rad + 0.15) continue;
                    if (d > rad * 0.72 && rng.nextFloat() < 0.30f) continue;
                    bp.set(ox + dx, oy + y, oz + dz);
                    collectLeaf(level, bp, leaves);
                    if (d >= rad * 0.75 && rng.nextFloat() < 0.40f) {
                        bp.set(ox + dx, oy + y - 1, oz + dz);
                        collectLeaf(level, bp, leaves);
                    }
                }
            }
        }
        for (int dy = -1; dy <= 1; dy++) {
            bp.set(ox, oy + height + dy, oz);
            collectLeaf(level, bp, leaves);
        }
        commitLeavesWithDistance(level, woods, leaves, leaf);
        return true;
    }

    /**
     * 红杉林缘伴生乔木（原版方块，零新方块/零客户端同步，全部 {@code PERSISTENT=false} + BFS 叶距）：
     * 按邻接群系与气温自动生成高大太平洋云杉、温带橡树、深色橡树或白桦，构成平滑的树种混交林缘。
     */
    private static boolean placeRedwoodCompanionTree(WorldGenLevel level, BlockPos origin, RandomSource rng,
                                                     int companionKind, double suit) {
        int ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();
        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        bp.set(ox, oy - 1, oz);
        if (!canSoilSupportTree(level.getBlockState(bp), false)) return false;

        int height = switch (companionKind) {
            case WegenerTreeEcology.COMPANION_SPRUCE -> 10 + rng.nextInt(7) + (suit > 0.35 ? 1 : 0);
            case WegenerTreeEcology.COMPANION_DARK_OAK -> 7 + rng.nextInt(4);
            case WegenerTreeEcology.COMPANION_BIRCH -> 7 + rng.nextInt(5);
            default -> 7 + rng.nextInt(5);
        };
        height = WegenerTreeEcology.stuntHeight(height, WegenerTreeEcology.treelineStuntScale(ox, oy, oz));
        if (height < 5 || oy + height + 2 >= level.getMaxBuildHeight()) return false;

        for (int y = 0; y <= height; y++) {
            bp.set(ox, oy + y, oz);
            BlockState cur = level.getBlockState(bp);
            boolean ok = y < 4 ? canReplaceForWood(cur) : canPassUpperTrunk(cur);
            if (!ok) return false;
        }

        List<BlockPos> woods = new ArrayList<>(24);
        HashSet<BlockPos> leaves = new HashSet<>(96);

        if (companionKind == WegenerTreeEcology.COMPANION_SPRUCE) {
            BlockState log = Blocks.SPRUCE_LOG.defaultBlockState();
            BlockState leaf = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false);
            for (int y = 0; y <= height - 2; y++) {
                bp.set(ox, oy + y, oz);
                placeWood(level, bp, log, woods);
            }
            int crownStart = Math.max(3, height / 3);
            for (int y = crownStart; y <= height - 1; y++) {
                double t = (double) (y - crownStart) / Math.max(1.0, (height - 1) - crownStart);
                boolean whorl = ((y - crownStart) & 1) == 0;
                double rad = (whorl ? 2.5 : 1.7) * (1.0 - 0.62 * t);
                if (y == height - 1) rad = 1.05;
                int rInt = (int) Math.ceil(rad);
                for (int dz = -rInt; dz <= rInt; dz++) {
                    for (int dx = -rInt; dx <= rInt; dx++) {
                        double d = Math.hypot(dx, dz);
                        if (d > rad + 0.15) continue;
                        if (d > rad * 0.78 && rng.nextFloat() < 0.25f) continue;
                        bp.set(ox + dx, oy + y, oz + dz);
                        collectLeaf(level, bp, leaves);
                    }
                }
            }
            for (int dy = 0; dy <= 1; dy++) {
                bp.set(ox, oy + height + dy, oz);
                collectLeaf(level, bp, leaves);
            }
            commitLeavesWithDistance(level, woods, leaves, leaf);
            return true;
        }

        if (companionKind == WegenerTreeEcology.COMPANION_BIRCH) {
            BlockState log = Blocks.BIRCH_LOG.defaultBlockState();
            BlockState leaf = Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false);
            for (int y = 0; y <= height - 2; y++) {
                bp.set(ox, oy + y, oz);
                placeWood(level, bp, log, woods);
            }
            int crownBot = Math.max(3, height - 4);
            for (int y = crownBot; y <= height; y++) {
                int dyTop = height - y;
                double rad = dyTop == 0 ? 1.15 : (dyTop == 1 ? 1.85 : (dyTop == 2 ? 2.35 : 2.15));
                int rInt = (int) Math.ceil(rad);
                for (int dz = -rInt; dz <= rInt; dz++) {
                    for (int dx = -rInt; dx <= rInt; dx++) {
                        double d = Math.hypot(dx, dz);
                        if (d > rad + 0.15) continue;
                        if (d > rad * 0.80 && rng.nextFloat() < 0.30f) continue;
                        bp.set(ox + dx, oy + y, oz + dz);
                        collectLeaf(level, bp, leaves);
                    }
                }
            }
            commitLeavesWithDistance(level, woods, leaves, leaf);
            return true;
        }

        boolean dark = companionKind == WegenerTreeEcology.COMPANION_DARK_OAK;
        BlockState log = (dark ? Blocks.DARK_OAK_LOG : Blocks.OAK_LOG).defaultBlockState();
        BlockState leaf = (dark ? Blocks.DARK_OAK_LEAVES : Blocks.OAK_LEAVES).defaultBlockState()
            .setValue(LeavesBlock.PERSISTENT, false);
        for (int y = 0; y <= height - 2; y++) {
            bp.set(ox, oy + y, oz);
            placeWood(level, bp, log, woods);
        }
        // 上部 2–3 条短主枝，保持所有冠缘叶块 6-邻域距木质 ≤ 4 格
        int branchY = Math.max(3, height - 3);
        int branchCount = dark ? 3 : 2;
        int startDir = rng.nextInt(4);
        for (int i = 0; i < branchCount; i++) {
            Direction d = Direction.from2DDataValue((startDir + i * (dark ? 1 : 2)) & 3);
            BlockState limb = log.setValue(RotatedPillarBlock.AXIS,
                d.getAxis() == Direction.Axis.X ? Direction.Axis.X : Direction.Axis.Z);
            bp.set(ox + d.getStepX(), oy + branchY, oz + d.getStepZ());
            if (canReplaceForWood(level.getBlockState(bp))) {
                placeWood(level, bp, limb, woods);
            }
            if (height >= 9) {
                bp.set(ox + d.getStepX() * 2, oy + branchY + 1, oz + d.getStepZ() * 2);
                if (canReplaceForWood(level.getBlockState(bp))) {
                    placeWood(level, bp, limb, woods);
                }
            }
        }
        int crownBot = Math.max(3, height - (dark ? 3 : 4));
        for (int y = crownBot; y <= height; y++) {
            int dyTop = height - y;
            double rad = dark
                ? (dyTop == 0 ? 2.1 : (dyTop == 1 ? 3.05 : 2.85))
                : (dyTop == 0 ? 1.45 : (dyTop == 1 ? 2.45 : (dyTop == 2 ? 2.95 : 2.35)));
            int rInt = (int) Math.ceil(rad);
            for (int dz = -rInt; dz <= rInt; dz++) {
                for (int dx = -rInt; dx <= rInt; dx++) {
                    double d = Math.hypot(dx, dz);
                    if (d > rad + 0.15) continue;
                    if (d > rad * 0.78 && rng.nextFloat() < 0.28f) continue;
                    bp.set(ox + dx, oy + y, oz + dz);
                    collectLeaf(level, bp, leaves);
                }
            }
        }
        commitLeavesWithDistance(level, woods, leaves, leaf);
        return true;
    }

    /** 6–12 格北方酸沼矮化云杉与苔藓枯立木（含 25% 折断枯树干与微倾根系，扎根泥炭/湿泥）。 */
    public static final class BogSpruceFeature extends Feature<NoneFeatureConfiguration> {
        public BogSpruceFeature(Codec<NoneFeatureConfiguration> codec) {
            super(codec);
        }

        @Override
        public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
            WorldGenLevel level = ctx.level();
            BlockPos origin = ctx.origin();
            RandomSource rng = ctx.random();
            int ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();
            boolean snag = rng.nextFloat() < 0.25f;
            int height = applyEcologyAndStunt(ctx, snag ? (5 + rng.nextInt(5)) : (7 + rng.nextInt(6)), false);
            if (height < 0 || oy + height + 2 >= level.getMaxBuildHeight()) return false;

            // 预选弯折偏移并校验完整曲干及膝部连接块净空
            int leanDx = rng.nextFloat() < 0.45f ? (rng.nextBoolean() ? 1 : -1) : 0;
            int leanDz = (leanDx == 0 && rng.nextFloat() < 0.45f) ? (rng.nextBoolean() ? 1 : -1) : 0;
            int bendY = Math.max(2, height / 2);

            BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
            bp.set(ox, oy - 1, oz);
            if (!canSoilSupportTree(level.getBlockState(bp), true)) return false;
            for (int y = 0; y <= height; y++) {
                int wx = ox + (y >= bendY ? leanDx : 0);
                int wz = oz + (y >= bendY ? leanDz : 0);
                bp.set(wx, oy + y, wz);
                if (!canReplaceForWood(level.getBlockState(bp))) return false;
            }
            if (leanDx != 0 || leanDz != 0) {
                bp.set(ox, oy + bendY, oz);
                if (!canReplaceForWood(level.getBlockState(bp))) return false;
            }

            BlockState log = Blocks.SPRUCE_LOG.defaultBlockState();
            BlockState bark = Blocks.SPRUCE_WOOD.defaultBlockState();
            BlockState leaf = Blocks.SPRUCE_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.PERSISTENT, false);
            List<BlockPos> woods = new ArrayList<>(16);
            HashSet<BlockPos> leaves = new HashSet<>(64);

            for (int y = 0; y <= (snag ? height : height - 1); y++) {
                if (y == bendY && (leanDx != 0 || leanDz != 0)) {
                    bp.set(ox, oy + bendY, oz);
                    if (canReplaceForWood(level.getBlockState(bp))) {
                        placeWood(level, bp, bark, woods);
                    }
                }
                int wx = ox + (y >= bendY ? leanDx : 0);
                int wz = oz + (y >= bendY ? leanDz : 0);
                bp.set(wx, oy + y, wz);
                if (canReplaceForWood(level.getBlockState(bp))) {
                    placeWood(level, bp, y == height && snag ? bark : log, woods);
                }
            }
            if (snag) {
                for (int i = 0; i < 2; i++) {
                    Direction d = Direction.Plane.HORIZONTAL.getRandomDirection(rng);
                    int by = oy + 2 + rng.nextInt(Math.max(1, height - 2));
                    int bx = ox + (by - oy >= bendY ? leanDx : 0) + d.getStepX();
                    int bz = oz + (by - oy >= bendY ? leanDz : 0) + d.getStepZ();
                    bp.set(bx, by, bz);
                    if (canReplaceForWood(level.getBlockState(bp))) {
                        placeWood(level, bp, bark, woods);
                    }
                }
                bp.set(ox + (height >= bendY ? leanDx : 0), oy + height + 1, oz + (height >= bendY ? leanDz : 0));
                if (level.getBlockState(bp).isAir()) {
                    level.setBlock(bp, Blocks.MOSS_CARPET.defaultBlockState(), 18);
                }
                return true;
            }

            for (int y = 3; y <= height; y++) {
                int wx = ox + (y >= bendY ? leanDx : 0);
                int wz = oz + (y >= bendY ? leanDz : 0);
                double rad = y == height ? 0.5 : (y % 2 == 1 ? 1.8 - 0.8 * ((double) y / height) : 1.1);
                int rInt = (int) Math.ceil(rad);
                for (int dz = -rInt; dz <= rInt; dz++) {
                    for (int dx = -rInt; dx <= rInt; dx++) {
                        double d = Math.hypot(dx, dz);
                        if (d > rad + 0.1 || (d > 1.0 && rng.nextFloat() < 0.35f)) continue;
                        bp.set(wx + dx, oy + y, wz + dz);
                        collectLeaf(level, bp, leaves);
                    }
                }
            }
            bp.set(ox + (height >= bendY ? leanDx : 0), oy + height + 1, oz + (height >= bendY ? leanDz : 0));
            collectLeaf(level, bp, leaves);
            commitLeavesWithDistance(level, woods, leaves, leaf);
            return true;
        }
    }
}
