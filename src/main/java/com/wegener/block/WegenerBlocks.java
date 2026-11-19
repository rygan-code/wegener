package com.wegener.block;

import com.wegener.Wegener;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 极地与高寒冻原无光地衣植物方块注册：
 * <ul>
 *   <li>{@link #ARCTIC_LICHEN}：多面贴附极地壳状地衣（零光照，避免原版发光地衣夜晚铺岩透光穿帮）；</li>
 *   <li>{@link #REINDEER_LICHEN}：疏林冻原与干爽冻原垄顶的灰白驯鹿石蕊地衣垫。</li>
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

    private WegenerBlocks() {}

    public static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.NATURAL_BLOCKS) {
            event.accept(ARCTIC_LICHEN.get());
            event.accept(REINDEER_LICHEN.get());
        }
    }
}
