package com.wegener.content;

import com.mojang.logging.LogUtils;
import com.wegener.Wegener;
import com.wegener.WegenerConfig;
import com.wegener.api.WegenerContentBridge;
import com.wegener.content.advancement.WegenerAdvancementEvents;
import com.wegener.content.advancement.WegenerTrigger;
import com.wegener.content.block.WegenerBlocks;
import com.wegener.content.worldgen.WegenerPeatEvents;
import java.util.function.Supplier;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * 魏格纳内容扩展包入口（{@code wegener_content}，强依赖核心包 {@code wegener}）。
 *
 * <p>为保证与存量存档 100% 兼容，所有 7 种方块、2 种物品、创造物品栏与进度触发器均沿用
 * {@code "wegener"} 注册表命名空间（{@code wegener:peat_block}、{@code wegener:geologist_hammer} 等），
 * 并在构造阶段向 {@link WegenerContentBridge} 注入真实内容提供器。</p>
 */
@Mod(WegenerContentMod.MODID)
public final class WegenerContentMod {

    public static final String MODID = "wegener_content";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static final String STARTER_HANDBOOK_KEY = "wegener_starter_handbook";

    public static final DeferredRegister<CriterionTrigger<?>> TRIGGER_TYPES =
        DeferredRegister.create(Registries.TRIGGER_TYPE, Wegener.MODID);

    public static final Supplier<WegenerTrigger> GEOLOGY_EVENT_TRIGGER =
        TRIGGER_TYPES.register("geology_event", WegenerTrigger::new);

    public WegenerContentMod(IEventBus modEventBus, ModContainer modContainer) {
        WegenerBlocks.BLOCKS.register(modEventBus);
        WegenerBlocks.ITEMS.register(modEventBus);
        WegenerBlocks.CREATIVE_MODE_TABS.register(modEventBus);
        TRIGGER_TYPES.register(modEventBus);
        modEventBus.addListener(WegenerBlocks::onBuildCreativeTab);

        WegenerContentBridge.install(new ContentBridgeProvider());

        NeoForge.EVENT_BUS.addListener(WegenerPeatEvents::onLevelTick);
        NeoForge.EVENT_BUS.addListener(WegenerAdvancementEvents::onPlayerTick);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            WegenerContentClientEvents.register(modEventBus);
        }

        LOGGER.info("Wegener Content (wegener_content) loaded — 7 blocks, Geologist Hammer, Geology Handbook UI & 30 advancements mounted.");
    }

    private static final class ContentBridgeProvider implements WegenerContentBridge.Provider {
        @Override
        public boolean isContentLoaded() {
            return true;
        }

        @Override
        public Block peatBlock() {
            return WegenerBlocks.PEAT_BLOCK.get();
        }

        @Override
        public boolean isPeatBlock(BlockState state) {
            return state.is(WegenerBlocks.PEAT_BLOCK.get());
        }

        @Override
        public Block reindeerLichen() {
            return WegenerBlocks.REINDEER_LICHEN.get();
        }

        @Override
        public boolean isReindeerLichen(BlockState state) {
            return state.is(WegenerBlocks.REINDEER_LICHEN.get());
        }

        @Override
        public BlockState arcticLichenState(Direction attachFace) {
            return WegenerBlocks.ARCTIC_LICHEN.get().defaultBlockState()
                .setValue(MultifaceBlock.getFaceProperty(attachFace), true);
        }

        @Override
        public Block featherGrass() {
            return WegenerBlocks.FEATHER_GRASS.get();
        }

        @Override
        public Block cottongrass() {
            return WegenerBlocks.COTTONGRASS.get();
        }

        @Override
        public Block cattailOnGround(BlockState ground) {
            return WegenerBlocks.CATTAIL.get();
        }

        @Override
        public Block marshReedOnGround(BlockState ground) {
            return WegenerBlocks.MARSH_REED.get();
        }

        @Override
        public boolean placeWaterloggedEmergentReed(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                                    int wx, int y0, int wz, boolean marshReed) {
            Block reed = marshReed ? WegenerBlocks.MARSH_REED.get() : WegenerBlocks.CATTAIL.get();
            chunk.setBlockState(bp.set(wx, y0 + 1, wz), reed.defaultBlockState()
                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER)
                .setValue(BlockStateProperties.WATERLOGGED, true), false);
            chunk.setBlockState(bp.set(wx, y0 + 2, wz), reed.defaultBlockState()
                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER)
                .setValue(BlockStateProperties.WATERLOGGED, false), false);
            return true;
        }

        @Override
        public boolean isCustomSurfaceFlora(BlockState state) {
            return state.is(WegenerBlocks.ARCTIC_LICHEN.get())
                || state.is(WegenerBlocks.REINDEER_LICHEN.get())
                || state.is(WegenerBlocks.FEATHER_GRASS.get())
                || state.is(WegenerBlocks.COTTONGRASS.get())
                || state.is(WegenerBlocks.CATTAIL.get())
                || state.is(WegenerBlocks.MARSH_REED.get());
        }

        @Override
        public boolean isCustomLichen(BlockState state) {
            return state.is(WegenerBlocks.REINDEER_LICHEN.get())
                || state.is(WegenerBlocks.ARCTIC_LICHEN.get());
        }

        @Override
        public void onPlayerJoinedWegenerWorld(ServerPlayer sp) {
            if (!WegenerConfig.giveStarterHandbook()) return;
            CompoundTag root = sp.getPersistentData();
            CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
            if (persisted.getBoolean(STARTER_HANDBOOK_KEY)) {
                return;
            }
            persisted.putBoolean(STARTER_HANDBOOK_KEY, true);
            root.put(Player.PERSISTED_NBT_TAG, persisted);
            ItemStack handbook = new ItemStack(WegenerBlocks.GEOLOGY_HANDBOOK.get());
            if (!sp.getInventory().add(handbook)) {
                sp.drop(handbook, false);
            }
        }
    }
}
