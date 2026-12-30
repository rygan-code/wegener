package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.api.WegenerContentBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.event.entity.player.BonemealEvent;

/**
 * 群系骨粉植被再生事件：
 * 在 {@code wegener:temperate_steppe}（干草原）对草方块施用骨粉会成簇长出金色针茅（原版回退短草）与草原野花；
 * 在 {@code wegener:boreal_bog}（北方酸沼）对草方块、泥炭、灰化土、苔藓或泥巴施用骨粉会长出羊胡子草（原版回退蕨）、蕨与苔藓毯；
 * 在 {@code wegener:great_marsh}（大泽湿地）对草方块、泥巴、粘土或沙子施用骨粉会长出泽苇、香蒲（原版回退高草丛）、高草丛与兰花。
 */
public final class WegenerBonemealEvents {
    private WegenerBonemealEvents() {}

    public static final ResourceKey<Biome> K_TEMPERATE_STEPPE = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "temperate_steppe"));

    public static final ResourceKey<Biome> K_BOREAL_BOG = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "boreal_bog"));

    public static final ResourceKey<Biome> K_GREAT_MARSH = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "great_marsh"));

    public static void onBonemeal(BonemealEvent event) {
        Level level = event.getLevel();
        BlockPos pos = event.getPos();
        BlockState clicked = event.getState();

        boolean steppeGround = clicked.is(Blocks.GRASS_BLOCK);
        boolean bogGround = isBogGround(clicked);
        boolean marshGround = isMarshGround(clicked);
        if (!steppeGround && !bogGround && !marshGround) return;
        if (!level.getBlockState(pos.above()).isAir()) return;

        Holder<Biome> biome = level.getBiome(pos);
        boolean isSteppe = biome.is(K_TEMPERATE_STEPPE) && steppeGround;
        boolean isBog = biome.is(K_BOREAL_BOG) && bogGround;
        boolean isMarsh = biome.is(K_GREAT_MARSH) && marshGround;
        if (!isSteppe && !isBog && !isMarsh) return;

        if (level instanceof ServerLevel sl) {
            RandomSource rng = sl.getRandom();
            BlockPos start = pos.above();
            for (int attempt = 0; attempt < 48; attempt++) {
                BlockPos target = start;
                int steps = attempt / 16;
                for (int s = 0; s < steps; s++) {
                    target = target.offset(rng.nextInt(3) - 1, rng.nextInt(3) - 1, rng.nextInt(3) - 1);
                }
                if (!sl.isInWorldBounds(target) || !sl.isLoaded(target) || !sl.getBlockState(target).isAir()) continue;
                BlockPos below = target.below();
                BlockState ground = sl.getBlockState(below);
                if (isSteppe) {
                    if (!ground.is(Blocks.GRASS_BLOCK)) continue;
                    Block plant = pickSteppePlant(rng);
                    sl.setBlock(target, plant.defaultBlockState(), 3);
                } else if (isBog) {
                    if (!isBogPlacementGround(ground)) continue;
                    Block plant = pickBogPlant(rng, ground);
                    sl.setBlock(target, plant.defaultBlockState(), 3);
                } else {
                    if (!isMarshGround(ground)) continue;
                    Block plant = pickMarshPlant(rng, ground);
                    if (plant == null) continue;
                    if (plant instanceof DoublePlantBlock) {
                        BlockPos up = target.above();
                        if (sl.isInWorldBounds(up) && sl.getBlockState(up).isAir()) {
                            BlockState lower = plant.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER);
                            if (lower.hasProperty(BlockStateProperties.WATERLOGGED)) {
                                lower = lower.setValue(BlockStateProperties.WATERLOGGED, false);
                            }
                            BlockState upper = plant.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
                            if (upper.hasProperty(BlockStateProperties.WATERLOGGED)) {
                                upper = upper.setValue(BlockStateProperties.WATERLOGGED, false);
                            }
                            sl.setBlock(target, lower, 3);
                            sl.setBlock(up, upper, 3);
                        } else {
                            sl.setBlock(target, Blocks.SHORT_GRASS.defaultBlockState(), 3);
                        }
                    } else {
                        sl.setBlock(target, plant.defaultBlockState(), 3);
                    }
                }
            }
            if (!(clicked.getBlock() instanceof net.minecraft.world.level.block.BonemealableBlock)) {
                sl.sendParticles(
                    net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER,
                    pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5,
                    12, 0.55, 0.25, 0.55, 0.02
                );
            }
            if (event.getPlayer() == null || !event.getPlayer().getAbilities().instabuild) {
                event.getStack().shrink(1);
            }
        }
        event.setSuccessful(true);
    }

    private static boolean isBogGround(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK)
            || WegenerContentBridge.isPeatBlock(st)
            || st.is(Blocks.ROOTED_DIRT)
            || st.is(Blocks.PODZOL)
            || st.is(Blocks.MOSS_BLOCK)
            || st.is(Blocks.MUD);
    }

    private static boolean isBogPlacementGround(BlockState st) {
        return isBogGround(st) || st.is(Blocks.MUDDY_MANGROVE_ROOTS);
    }

    private static Block pickSteppePlant(RandomSource rng) {
        double r = rng.nextDouble();
        if (r < 0.58) return WegenerContentBridge.featherGrass();
        if (r < 0.86) return Blocks.SHORT_GRASS;
        int f = rng.nextInt(3);
        return f == 0 ? Blocks.DANDELION : (f == 1 ? Blocks.POPPY : Blocks.CORNFLOWER);
    }

    private static Block pickBogPlant(RandomSource rng, BlockState ground) {
        double r = rng.nextDouble();
        boolean wetSoil = WegenerContentBridge.isPeatBlock(ground)
            || ground.is(Blocks.MUD)
            || ground.is(Blocks.MUDDY_MANGROVE_ROOTS)
            || (!WegenerContentBridge.isContentLoaded() && ground.is(Blocks.ROOTED_DIRT));
        double cottonCut = wetSoil ? 0.55 : 0.42;
        if (r < cottonCut) return WegenerContentBridge.cottongrass();
        if (r < cottonCut + 0.28) return Blocks.FERN;
        if (r < cottonCut + 0.42) return Blocks.SHORT_GRASS;
        return Blocks.MOSS_CARPET;
    }

    private static boolean isMarshGround(BlockState st) {
        if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.MOSS_BLOCK) || st.is(Blocks.MUD)) {
            return true;
        }
        return WegenerContentBridge.isContentLoaded() && (st.is(Blocks.CLAY) || st.is(Blocks.SAND));
    }

    private static Block pickMarshPlant(RandomSource rng, BlockState ground) {
        double r = rng.nextDouble();
        if (r < 0.28) return WegenerContentBridge.marshReedOnGround(ground);
        if (r < 0.48) return WegenerContentBridge.cattailOnGround(ground);
        if (ground.is(Blocks.CLAY) || ground.is(Blocks.SAND)) return null;
        if (r < 0.74) return Blocks.TALL_GRASS;
        if (r < 0.92) return Blocks.SHORT_GRASS;
        return Blocks.BLUE_ORCHID;
    }
}
