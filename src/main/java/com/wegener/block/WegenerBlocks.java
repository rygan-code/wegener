package com.wegener.block;

import com.mojang.serialization.MapCodec;
import com.wegener.Wegener;
import com.wegener.worldgen.WegenerTreeEvents;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

/**
 * 模组自然植物与土壤方块注册：
 * <ul>
 *   <li>{@link #ARCTIC_LICHEN} / {@link #REINDEER_LICHEN}：极地冻原壳状与石蕊地衣；</li>
 *   <li>{@link #FEATHER_GRASS}：温带干草原专属金色针茅草；</li>
 *   <li>{@link #COTTONGRASS}：北方酸沼专属羊胡子草；</li>
 *   <li>{@link #PEAT_BLOCK}：北方酸沼纤维泥炭块（可作熔炉燃料）。</li>
 * </ul>
 */
public final class WegenerBlocks {

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Wegener.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Wegener.MODID);

    /** 多面极地地衣：使用自身物品做 {@code canBeReplaced} 判定，解耦原版发光地衣。 */
    public static final class ArcticLichenBlock extends GlowLichenBlock {
        public ArcticLichenBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
            if (!context.getItemInHand().is(this.asItem())) {
                return true;
            }
            for (Direction dir : DIRECTIONS) {
                if (!hasFace(state, dir)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 温带草原与酸沼草本植物（可生于草/泥炭/苔藓/湿泥及泥根上）。 */
    public static final class WegenerPlantBlock extends BushBlock {
        public static final MapCodec<WegenerPlantBlock> CODEC = simpleCodec(WegenerPlantBlock::new);

        public WegenerPlantBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        protected MapCodec<? extends BushBlock> codec() {
            return CODEC;
        }

        @Override
        protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos) {
            return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.PODZOL) || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.MUD)
                || state.is(Blocks.MUDDY_MANGROVE_ROOTS) || state.is(Blocks.MOSS_BLOCK)
                || state.is(PEAT_BLOCK.get());
        }
    }

    public static final DeferredBlock<GlowLichenBlock> ARCTIC_LICHEN = BLOCKS.register("arctic_lichen",
        () -> new ArcticLichenBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.GLOW_LICHEN)
            .replaceable()
            .noCollission()
            .strength(0.2F)
            .sound(SoundType.GLOW_LICHEN)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> ARCTIC_LICHEN_ITEM =
        ITEMS.registerSimpleBlockItem(ARCTIC_LICHEN);

    public static final DeferredBlock<CarpetBlock> REINDEER_LICHEN = BLOCKS.register("reindeer_lichen",
        () -> new CarpetBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.QUARTZ)
            .strength(0.1F)
            .sound(SoundType.MOSS_CARPET)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> REINDEER_LICHEN_ITEM =
        ITEMS.registerSimpleBlockItem(REINDEER_LICHEN);

    public static final DeferredBlock<WegenerPlantBlock> FEATHER_GRASS = BLOCKS.register("feather_grass",
        () -> new WegenerPlantBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.PLANT)
            .replaceable()
            .noCollission()
            .instabreak()
            .sound(SoundType.GRASS)
            .offsetType(BlockBehaviour.OffsetType.XZ)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> FEATHER_GRASS_ITEM =
        ITEMS.registerSimpleBlockItem(FEATHER_GRASS);

    public static final DeferredBlock<WegenerPlantBlock> COTTONGRASS = BLOCKS.register("cottongrass",
        () -> new WegenerPlantBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.SNOW)
            .replaceable()
            .noCollission()
            .instabreak()
            .sound(SoundType.GRASS)
            .offsetType(BlockBehaviour.OffsetType.XZ)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> COTTONGRASS_ITEM =
        ITEMS.registerSimpleBlockItem(COTTONGRASS);

    public static final DeferredBlock<Block> PEAT_BLOCK = BLOCKS.register("peat_block",
        () -> new Block(BlockBehaviour.Properties.of()
            .mapColor(MapColor.DIRT)
            .strength(0.6F)
            .sound(SoundType.MUD)));

    public static final DeferredItem<BlockItem> PEAT_BLOCK_ITEM = ITEMS.register("peat_block",
        () -> new BlockItem(PEAT_BLOCK.get(), new Item.Properties()) {
            @Override
            public int getBurnTime(ItemStack stack, @Nullable RecipeType<?> recipeType) {
                return 600;
            }
        });

    public static final TreeGrower REDWOOD_TREE_GROWER = new TreeGrower(
        Wegener.MODID + ":redwood",
        Optional.of(WegenerTreeEvents.GIANT_REDWOOD_CF),
        Optional.of(WegenerTreeEvents.YOUNG_REDWOOD_CF),
        Optional.empty()
    );

    public static final DeferredBlock<SaplingBlock> REDWOOD_SAPLING = BLOCKS.register("redwood_sapling",
        () -> new SaplingBlock(REDWOOD_TREE_GROWER, BlockBehaviour.Properties.of()
            .mapColor(MapColor.PLANT)
            .noCollission()
            .randomTicks()
            .instabreak()
            .sound(SoundType.GRASS)
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> REDWOOD_SAPLING_ITEM =
        ITEMS.registerSimpleBlockItem(REDWOOD_SAPLING);

    private WegenerBlocks() {}

    public static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.NATURAL_BLOCKS) {
            event.accept(ARCTIC_LICHEN.get());
            event.accept(REINDEER_LICHEN.get());
            event.accept(FEATHER_GRASS.get());
            event.accept(COTTONGRASS.get());
            event.accept(PEAT_BLOCK.get());
            event.accept(REDWOOD_SAPLING.get());
        }
    }
}
