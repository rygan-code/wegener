package com.wegener.worldgen;

import com.mojang.serialization.Codec;
import com.wegener.block.WegenerBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * 模组定制树种生成器（红杉云杉生态变体 + 酸沼矮化云杉与枯立木）：
 * <ul>
 *   <li>{@link GiantRedwoodFeature}：35–48 格板根超级红杉巨木；</li>
 *   <li>{@link YoungRedwoodFeature}：14–22 格纤细年轻红杉；</li>
 *   <li>{@link BogSpruceFeature}：6–12 格扭曲矮云杉与苔藓枯立木。</li>
 * </ul>
 */
public final class WegenerTreeFeatures {
    private WegenerTreeFeatures() {}

    private static boolean canSoilSupportTree(BlockState st, boolean includeBogSoils) {
        if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT)
                || st.is(Blocks.PODZOL) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK)
                || st.is(BlockTags.DIRT) || st.is(Blocks.FARMLAND)) {
            return true;
        }
        return includeBogSoils && (st.is(WegenerBlocks.PEAT_BLOCK.get())
            || st.is(Blocks.MUD) || st.is(Blocks.MUDDY_MANGROVE_ROOTS));
    }

    private static boolean canReplaceForWood(BlockState st) {
        return st.isAir() || st.canBeReplaced() || st.is(BlockTags.LEAVES) || st.is(BlockTags.SAPLINGS)
            || st.is(BlockTags.REPLACEABLE_BY_TREES) || st.is(BlockTags.FLOWERS)
            || st.is(Blocks.BROWN_MUSHROOM) || st.is(Blocks.RED_MUSHROOM) || st.is(Blocks.SWEET_BERRY_BUSH)
            || st.is(Blocks.SNOW) || st.is(Blocks.MOSS_CARPET) || st.is(WegenerBlocks.REINDEER_LICHEN.get());
    }

    private static boolean canPassUpperTrunk(BlockState st) {
        return canReplaceForWood(st) || st.is(BlockTags.LOGS);
    }

    private static boolean canPlaceLeaf(WorldGenLevel level, BlockPos pos) {
        BlockState st = level.getBlockState(pos);
        return st.isAir() || st.canBeReplaced() || st.is(Blocks.SNOW);
    }

    private static void placeLeaf(WorldGenLevel level, BlockPos pos, BlockState leafState) {
        if (pos.getY() >= level.getMinBuildHeight() + 2 && pos.getY() < level.getMaxBuildHeight() - 1
                && canPlaceLeaf(level, pos)) {
            level.setBlock(pos, leafState, 2);
        }
    }

    private static void groundColumn(WorldGenLevel level, BlockPos.MutableBlockPos bp, int x, int startY, int z,
                                     BlockState wood, int maxDrop) {
        for (int dy = 0; dy <= maxDrop; dy++) {
            bp.set(x, startY - dy, z);
            BlockState st = level.getBlockState(bp);
            if (!st.isAir() && !st.canBeReplaced() && !st.is(BlockTags.SAPLINGS) && !st.is(BlockTags.LEAVES)) {
                break;
            }
            level.setBlock(bp, wood, 2);
        }
    }

    /** 35–48 格超级红杉巨木（2×2 树干渐收至 1×1 塔尖，地面板根下探实体，高耸分层展翼树冠）。 */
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
            int height = 35 + rng.nextInt(14);
            if (oy + height + 3 >= level.getMaxBuildHeight()) return false;

            BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
            // 校验 2×2 基座土壤（允许微坡落差 <= 1）
            for (int dz = 0; dz <= 1; dz++) {
                for (int dx = 0; dx <= 1; dx++) {
                    bp.set(ox + dx, oy - 1, oz + dz);
                    BlockState soil = level.getBlockState(bp);
                    if (!canSoilSupportTree(soil, true)) {
                        bp.set(ox + dx, oy - 2, oz + dz);
                        if (!canSoilSupportTree(level.getBlockState(bp), true)) return false;
                    }
                    bp.set(ox + dx, oy, oz + dz);
                    BlockState cur = level.getBlockState(bp);
                    if (!canReplaceForWood(cur)) return false;
                }
            }
            // 校验树干净空（y=1..height；下部禁止穿接地面主干，上部允许穿透邻树横向枝条）
            for (int y = 1; y <= height; y++) {
                int rChk = y < 10 ? 1 : (y < height - 5 ? 1 : 0);
                for (int dz = 0; dz <= rChk; dz++) {
                    for (int dx = 0; dx <= rChk; dx++) {
                        bp.set(ox + dx, oy + y, oz + dz);
                        BlockState cur = level.getBlockState(bp);
                        boolean ok = y < 10 ? canReplaceForWood(cur) : canPassUpperTrunk(cur);
                        if (!ok) return false;
                    }
                }
            }

            BlockState logY = Blocks.SPRUCE_LOG.defaultBlockState();
            BlockState bark = Blocks.SPRUCE_WOOD.defaultBlockState();
            BlockState leaf = Blocks.SPRUCE_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.DISTANCE, 1)
                .setValue(LeavesBlock.PERSISTENT, false);

            // 若树下为草或苔藓，转为红杉落叶灰化土环
            for (int dz = -2; dz <= 3; dz++) {
                for (int dx = -2; dx <= 3; dx++) {
                    if (dx * dx + dz * dz > 10) continue;
                    bp.set(ox + dx, oy - 1, oz + dz);
                    BlockState g = level.getBlockState(bp);
                    if ((g.is(Blocks.GRASS_BLOCK) || g.is(Blocks.DIRT)) && rng.nextFloat() < 0.72f) {
                        level.setBlock(bp, Blocks.PODZOL.defaultBlockState(), 2);
                    }
                }
            }

            // 1. 强壮地面板根（2–3 格跨度且每根向下锚定实土，杜绝浮空）
            int flareH = 5 + rng.nextInt(4);
            int[][] innerButtress = {{-1, 0}, {-1, 1}, {2, 0}, {2, 1}, {0, -1}, {1, -1}, {0, 2}, {1, 2}};
            for (int[] off : innerButtress) {
                int rx = ox + off[0], rz = oz + off[1];
                int hB = Math.max(2, flareH - 1 - rng.nextInt(3));
                groundColumn(level, bp, rx, oy, rz, bark, 3);
                for (int y = 1; y <= hB; y++) {
                    bp.set(rx, oy + y, rz);
                    if (canReplaceForWood(level.getBlockState(bp))) {
                        level.setBlock(bp, bark, 2);
                    }
                }
            }
            int[][] outerButtress = {{-2, 0}, {3, 1}, {0, -2}, {1, 3}};
            for (int[] off : outerButtress) {
                if (rng.nextFloat() < 0.25f) continue;
                int rx = ox + off[0], rz = oz + off[1];
                int hB = 1 + rng.nextInt(2);
                groundColumn(level, bp, rx, oy, rz, bark, 3);
                for (int y = 1; y <= hB; y++) {
                    bp.set(rx, oy + y, rz);
                    if (canReplaceForWood(level.getBlockState(bp))) {
                        level.setBlock(bp, bark, 2);
                    }
                }
            }

            // 2. 主干（底部 2×2 巍峨通直至 60% 树高，上部收为 1×1 树梢）
            int trunk2End = (int) Math.round(height * 0.62);
            for (int y = 0; y <= trunk2End; y++) {
                for (int dz = 0; dz <= 1; dz++) {
                    for (int dx = 0; dx <= 1; dx++) {
                        bp.set(ox + dx, oy + y, oz + dz);
                        level.setBlock(bp, logY, 2);
                    }
                }
            }
            int spireOffX = rng.nextInt(2), spireOffZ = rng.nextInt(2);
            for (int y = trunk2End + 1; y <= height - 2; y++) {
                bp.set(ox + spireOffX, oy + y, oz + spireOffZ);
                level.setBlock(bp, logY, 2);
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
                    level.setBlock(bp, axisWood, 2);
                }
            }

            // 4. 分层错落伸展型伞盖轮生冠（高距错层留出透气隙，末梢微垂）
            double cxCenter = ox + 0.5, czCenter = oz + 0.5;
            for (int y = crownStart; y <= height - 3; y += 3) {
                double t = (double) (y - crownStart) / Math.max(1.0, (height - 3) - crownStart);
                double maxR = 5.4 - 3.3 * Math.pow(t, 0.88);
                int yLayer = oy + y + (rng.nextInt(3) - 1);
                if (yLayer <= oy + flareH + 4) continue;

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
                    for (int step = 1; step <= (int) Math.floor(rSpoke * 0.75); step++) {
                        int bx = (int) Math.round(cxCenter + cos * step);
                        int bz = (int) Math.round(czCenter + sin * step);
                        bp.set(bx, yLayer, bz);
                        if (canReplaceForWood(level.getBlockState(bp))) {
                            level.setBlock(bp, limb, 2);
                        }
                    }
                    // 侧枝远端舒展羽片与垂梢
                    int rCeil = (int) Math.ceil(rSpoke) + 1;
                    for (int dz = -rCeil; dz <= rCeil; dz++) {
                        for (int dx = -rCeil; dx <= rCeil; dx++) {
                            int wx = (int) Math.round(cxCenter + dx);
                            int wz = (int) Math.round(czCenter + dz);
                            double proj = dx * cos + dz * sin;
                            double perp = Math.abs(-dx * sin + dz * cos);
                            if (proj < 0.5 || proj > rSpoke + 0.8 || perp > 1.85 - 0.8 * (proj / Math.max(1.0, rSpoke))) {
                                continue;
                            }
                            bp.set(wx, yLayer, wz);
                            placeLeaf(level, bp, leaf);
                            if (proj < rSpoke * 0.75 && perp < 1.2) {
                                bp.set(wx, yLayer + 1, wz);
                                placeLeaf(level, bp, leaf);
                            }
                            if (proj > rSpoke * 0.70 && rng.nextFloat() < 0.55f) {
                                bp.set(wx, yLayer - 1, wz);
                                placeLeaf(level, bp, leaf);
                            }
                        }
                    }
                }
                // 环干核心绿冠垫
                int coreR = Math.max(1, (int) Math.round(maxR * 0.48));
                for (int dz = -coreR; dz <= coreR + 1; dz++) {
                    for (int dx = -coreR; dx <= coreR + 1; dx++) {
                        double d = Math.hypot((ox + dx) - cxCenter, (oz + dz) - czCenter);
                        if (d <= maxR * 0.52) {
                            bp.set(ox + dx, yLayer, oz + dz);
                            placeLeaf(level, bp, leaf);
                            if (d <= maxR * 0.35) {
                                bp.set(ox + dx, yLayer + 1, oz + dz);
                                placeLeaf(level, bp, leaf);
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
                        placeLeaf(level, bp, leaf);
                    }
                }
            }
            return true;
        }
    }

    /** 14–22 格纤细年轻红杉（1×1 云杉干、疏朗高窄树冠与轻微板根，可由单棵云杉树苗长出）。 */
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
            int height = 14 + rng.nextInt(9);
            if (oy + height + 2 >= level.getMaxBuildHeight()) return false;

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
                .setValue(LeavesBlock.DISTANCE, 1)
                .setValue(LeavesBlock.PERSISTENT, false);

            // 基座 2 条短地面根爪
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                if (rng.nextFloat() < 0.45f) {
                    groundColumn(level, bp, ox + dir.getStepX(), oy, oz + dir.getStepZ(), bark, 2);
                }
            }
            for (int y = 0; y <= height - 2; y++) {
                bp.set(ox, oy + y, oz);
                level.setBlock(bp, log, 2);
            }

            int crownStart = 5 + rng.nextInt(3);
            for (int y = crownStart; y <= height - 2; y += 2) {
                double t = (double) (y - crownStart) / Math.max(1.0, (height - 2) - crownStart);
                double rad = 2.6 - 1.5 * Math.pow(t, 0.9);
                int rInt = (int) Math.ceil(rad);
                for (int dz = -rInt; dz <= rInt; dz++) {
                    for (int dx = -rInt; dx <= rInt; dx++) {
                        double d = Math.hypot(dx, dz);
                        if (d > rad + 0.15) continue;
                        if (d > rad * 0.72 && rng.nextFloat() < 0.30f) continue;
                        bp.set(ox + dx, oy + y, oz + dz);
                        placeLeaf(level, bp, leaf);
                        if (d >= rad * 0.75 && rng.nextFloat() < 0.40f) {
                            bp.set(ox + dx, oy + y - 1, oz + dz);
                            placeLeaf(level, bp, leaf);
                        }
                    }
                }
            }
            for (int dy = -1; dy <= 1; dy++) {
                bp.set(ox, oy + height + dy, oz);
                placeLeaf(level, bp, leaf);
            }
            return true;
        }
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
            int height = snag ? (5 + rng.nextInt(5)) : (7 + rng.nextInt(6));
            if (oy + height + 2 >= level.getMaxBuildHeight()) return false;

            BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
            bp.set(ox, oy - 1, oz);
            if (!canSoilSupportTree(level.getBlockState(bp), true)) return false;
            for (int y = 0; y <= height; y++) {
                bp.set(ox, oy + y, oz);
                if (!canReplaceForWood(level.getBlockState(bp))) return false;
            }

            BlockState log = Blocks.SPRUCE_LOG.defaultBlockState();
            BlockState bark = Blocks.SPRUCE_WOOD.defaultBlockState();
            BlockState leaf = Blocks.SPRUCE_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.DISTANCE, 1)
                .setValue(LeavesBlock.PERSISTENT, false);

            int leanDx = rng.nextFloat() < 0.45f ? (rng.nextBoolean() ? 1 : -1) : 0;
            int leanDz = (leanDx == 0 && rng.nextFloat() < 0.45f) ? (rng.nextBoolean() ? 1 : -1) : 0;
            int bendY = Math.max(2, height / 2);

            for (int y = 0; y <= (snag ? height : height - 1); y++) {
                int wx = ox + (y >= bendY ? leanDx : 0);
                int wz = oz + (y >= bendY ? leanDz : 0);
                bp.set(wx, oy + y, wz);
                if (canReplaceForWood(level.getBlockState(bp))) {
                    level.setBlock(bp, y == height && snag ? bark : log, 2);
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
                        level.setBlock(bp, bark, 2);
                    }
                }
                bp.set(ox + (height >= bendY ? leanDx : 0), oy + height + 1, oz + (height >= bendY ? leanDz : 0));
                if (level.getBlockState(bp).isAir()) {
                    level.setBlock(bp, Blocks.MOSS_CARPET.defaultBlockState(), 2);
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
                        placeLeaf(level, bp, leaf);
                    }
                }
            }
            bp.set(ox + (height >= bendY ? leanDx : 0), oy + height + 1, oz + (height >= bendY ? leanDz : 0));
            placeLeaf(level, bp, leaf);
            return true;
        }
    }
}
