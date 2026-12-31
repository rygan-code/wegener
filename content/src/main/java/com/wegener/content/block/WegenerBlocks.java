package com.wegener.content.block;

import com.mojang.serialization.MapCodec;
import com.wegener.Wegener;
import com.wegener.content.item.GeologistHammerItem;
import com.wegener.content.item.GeologyHandbookItem;
import com.wegener.content.worldgen.WegenerPeatEvents;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

/**
 * 模组自然植物与土壤方块注册：
 * <ul>
 *   <li>{@link #ARCTIC_LICHEN} / {@link #REINDEER_LICHEN}：极地冻原壳状与石蕊地衣；</li>
 *   <li>{@link #FEATHER_GRASS}：温带干草原专属金色针茅草；</li>
 *   <li>{@link #COTTONGRASS}：北方酸沼专属羊胡子草；</li>
 *   <li>{@link #CATTAIL} / {@link #MARSH_REED}：大泽湿地两格高挺水湿生植物（香蒲与泽苇）；</li>
 *   <li>{@link #PEAT_BLOCK}：北方酸沼纤维泥炭块（可作熔炉燃料）。</li>
 * </ul>
 */
public final class WegenerBlocks {

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Wegener.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Wegener.MODID);
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Wegener.MODID);

    /** 收录本模组全部注册物品的数据包标签（#wegener:items）。 */
    public static final TagKey<Item> WEGENER_ITEMS =
        TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "items"));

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

    /** 大泽湿地两格高挺水植物：下半截可含水生于 1 格浅水淤泥/粘土/沙底，上半截须处于空气中。 */
    public static final class EmergentMarshPlantBlock extends DoublePlantBlock implements SimpleWaterloggedBlock {
        public static final MapCodec<EmergentMarshPlantBlock> CODEC = simpleCodec(EmergentMarshPlantBlock::new);
        public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

        public EmergentMarshPlantBlock(BlockBehaviour.Properties properties) {
            super(properties);
            this.registerDefaultState(this.stateDefinition.any()
                .setValue(HALF, DoubleBlockHalf.LOWER)
                .setValue(WATERLOGGED, false));
        }

        @Override
        public MapCodec<EmergentMarshPlantBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(HALF, WATERLOGGED);
        }

        @Override
        protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos) {
            return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.PODZOL) || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.MUD)
                || state.is(Blocks.CLAY) || state.is(Blocks.SAND) || state.is(Blocks.GRAVEL)
                || state.is(Blocks.MUDDY_MANGROVE_ROOTS) || state.is(Blocks.MOSS_BLOCK)
                || state.is(PEAT_BLOCK.get());
        }

        @Override
        protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            if (state.getValue(HALF) == DoubleBlockHalf.UPPER) {
                if (state.getValue(WATERLOGGED)) {
                    return false;
                }
                return super.canSurvive(state, level, pos);
            }
            return mayPlaceOn(level.getBlockState(pos.below()), level, pos.below())
                && (!state.getValue(WATERLOGGED) || level.getFluidState(pos).is(Fluids.WATER));
        }

        @Override
        @Nullable
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockPos pos = context.getClickedPos();
            Level level = context.getLevel();
            if (pos.getY() >= level.getMaxBuildHeight() - 1) {
                return null;
            }
            if (!level.getBlockState(pos.above()).canBeReplaced(context)
                    || !level.getFluidState(pos.above()).isEmpty()) {
                return null;
            }
            FluidState fs = level.getFluidState(pos);
            boolean wet = fs.is(Fluids.WATER) && fs.isSource();
            if (!fs.isEmpty() && !wet) {
                return null;
            }
            return this.defaultBlockState().setValue(HALF, DoubleBlockHalf.LOWER).setValue(WATERLOGGED, wet);
        }

        @Override
        public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
            level.setBlock(pos.above(), this.defaultBlockState()
                .setValue(HALF, DoubleBlockHalf.UPPER)
                .setValue(WATERLOGGED, false), 3);
        }

        @Override
        protected BlockState updateShape(BlockState state, Direction facing, BlockState facingState,
                                         LevelAccessor level, BlockPos currentPos, BlockPos facingPos) {
            if (state.getValue(WATERLOGGED)) {
                level.scheduleTick(currentPos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
            }
            return super.updateShape(state, facing, facingState, level, currentPos, facingPos);
        }

        @Override
        protected FluidState getFluidState(BlockState state) {
            return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
        }

        @Override
        public boolean canPlaceLiquid(@Nullable Player player, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
            return state.getValue(HALF) == DoubleBlockHalf.LOWER
                && SimpleWaterloggedBlock.super.canPlaceLiquid(player, level, pos, state, fluid);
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
            .mapColor(MapColor.TERRACOTTA_LIGHT_GRAY)
            .strength(0.1F)
            .sound(SoundType.MOSS_CARPET)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> REINDEER_LICHEN_ITEM =
        ITEMS.registerSimpleBlockItem(REINDEER_LICHEN);

    public static final DeferredBlock<WegenerPlantBlock> FEATHER_GRASS = BLOCKS.register("feather_grass",
        () -> new WegenerPlantBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.SAND)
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
            .mapColor(MapColor.PLANT)
            .replaceable()
            .noCollission()
            .instabreak()
            .sound(SoundType.GRASS)
            .offsetType(BlockBehaviour.OffsetType.XZ)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> COTTONGRASS_ITEM =
        ITEMS.registerSimpleBlockItem(COTTONGRASS);

    public static final DeferredBlock<EmergentMarshPlantBlock> CATTAIL = BLOCKS.register("cattail",
        () -> new EmergentMarshPlantBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.PLANT)
            .noCollission()
            .instabreak()
            .sound(SoundType.GRASS)
            .offsetType(BlockBehaviour.OffsetType.XZ)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> CATTAIL_ITEM =
        ITEMS.registerSimpleBlockItem(CATTAIL);

    public static final DeferredBlock<EmergentMarshPlantBlock> MARSH_REED = BLOCKS.register("marsh_reed",
        () -> new EmergentMarshPlantBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.PLANT)
            .noCollission()
            .instabreak()
            .sound(SoundType.GRASS)
            .offsetType(BlockBehaviour.OffsetType.XZ)
            .ignitedByLava()
            .pushReaction(PushReaction.DESTROY)));

    public static final DeferredItem<BlockItem> MARSH_REED_ITEM =
        ITEMS.registerSimpleBlockItem(MARSH_REED);

    /** 含水厌氧腐殖泥炭方块：黑暗封闭环境下缓慢向水平邻接浸水湿泥蔓延。 */
    public static final class PeatBlock extends Block {
        public PeatBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            Direction dir = Direction.Plane.HORIZONTAL.getRandomDirection(random);
            WegenerPeatEvents.tryConvertMudToPeat(level, pos.relative(dir), true);
        }
    }

    public static final DeferredBlock<Block> PEAT_BLOCK = BLOCKS.register("peat_block",
        () -> new PeatBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_BROWN)
            .strength(0.6F)
            .sound(SoundType.MUD)
            .randomTicks()));

    public static final DeferredItem<BlockItem> PEAT_BLOCK_ITEM = ITEMS.register("peat_block",
        () -> new BlockItem(PEAT_BLOCK.get(), new Item.Properties()) {
            @Override
            public int getBurnTime(ItemStack stack, @Nullable RecipeType<?> recipeType) {
                return 600;
            }

            @Override
            public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                tooltip.add(Component.translatable("block.wegener.peat_block.tooltip").withStyle(ChatFormatting.GRAY));
            }
        });

    public static final DeferredItem<GeologistHammerItem> GEOLOGIST_HAMMER = ITEMS.register("geologist_hammer",
        () -> new GeologistHammerItem(new Item.Properties().durability(250).attributes(GeologistHammerItem.createAttributes())));

    public static final DeferredItem<GeologyHandbookItem> GEOLOGY_HANDBOOK = ITEMS.register("geology_handbook",
        () -> new GeologyHandbookItem(new Item.Properties().stacksTo(1)));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> WEGENER_TAB = CREATIVE_MODE_TABS.register(
        "wegener",
        () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.wegener"))
            .icon(() -> new ItemStack(GEOLOGIST_HAMMER.get()))
            .displayItems((parameters, output) -> {
                output.accept(GEOLOGIST_HAMMER.get());
                output.accept(GEOLOGY_HANDBOOK.get());
                for (var entry : ITEMS.getEntries()) {
                    if (entry != GEOLOGIST_HAMMER && entry != GEOLOGY_HANDBOOK) {
                        output.accept(entry.get());
                    }
                }
            })
            .build()
    );

    private WegenerBlocks() {}

    public static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.NATURAL_BLOCKS) {
            event.accept(ARCTIC_LICHEN.get());
            event.accept(REINDEER_LICHEN.get());
            event.accept(FEATHER_GRASS.get());
            event.accept(COTTONGRASS.get());
            event.accept(CATTAIL.get());
            event.accept(MARSH_REED.get());
            event.accept(PEAT_BLOCK.get());
        } else if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(GEOLOGIST_HAMMER.get());
            event.accept(GEOLOGY_HANDBOOK.get());
        }
    }
}
