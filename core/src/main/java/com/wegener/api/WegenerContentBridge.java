package com.wegener.api;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.jetbrains.annotations.Nullable;

/**
 * 魏格纳核心引擎（{@code wegener}）与内容扩展包（{@code wegener_content}）之间的零开销 SPI 桥接层。
 *
 * <p>当服务端仅安装 {@code wegener} 核心包时，本桥接层使用纯原版方块回退（{@link #VANILLA_FALLBACK}），
 * 零自定义静态注册表条目、零额外同步协议，保障原版客户端无模组直连；
 * 当同时安装 {@code wegener_content} 扩展包时，扩展包在构造期调用 {@link #install(Provider)} 注入真实自定义方块、
 * 挺水湿地植物与开局手册发放逻辑，恢复完整内容体验。</p>
 */
public final class WegenerContentBridge {

    public interface Provider {
        /** 是否已加载内容扩展包（{@code wegener_content}）。 */
        boolean isContentLoaded();

        /** 泥炭块（原版回退：{@link Blocks#ROOTED_DIRT}，与湿泥/苔藓构成自然纤维泥炭视觉层次）。 */
        Block peatBlock();

        /** 判断方块状态是否为内容扩展包注册的真实泥炭块（纯原版模式下恒为 {@code false}）。 */
        boolean isPeatBlock(BlockState state);

        /** 驯鹿石蕊地衣（原版回退：{@link Blocks#MOSS_CARPET}）。 */
        Block reindeerLichen();

        /** 判断方块状态是否为内容扩展包注册的驯鹿石蕊地衣（纯原版模式下恒为 {@code false}）。 */
        boolean isReindeerLichen(BlockState state);

        /** 极地壳状地衣贴面方块状态（纯原版模式下返回 {@code null} 以避免借用发光地衣造成极地岩石夜间发光）。 */
        @Nullable
        BlockState arcticLichenState(Direction attachFace);

        /** 温带干草原针茅草（原版回退：{@link Blocks#SHORT_GRASS}）。 */
        Block featherGrass();

        /** 北方酸沼羊胡子草（原版回退：{@link Blocks#FERN}）。 */
        Block cottongrass();

        /** 陆生湿地香蒲（原版回退：合法草土上为 {@link Blocks#TALL_GRASS}，沙/粘土上返回 {@code null} 避免掉落）。 */
        @Nullable
        Block cattailOnGround(BlockState ground);

        /** 陆生湿地泽苇（原版回退：合法草土上为 {@link Blocks#TALL_GRASS}，沙/粘土上返回 {@code null} 避免掉落）。 */
        @Nullable
        Block marshReedOnGround(BlockState ground);

        /** 在 1 格浅水柔岸放置两格高含水挺水植物（纯原版模式下返回 {@code false}，交由睡莲与海草自然填充）。 */
        boolean placeWaterloggedEmergentReed(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                             int wx, int y0, int wz, boolean marshReed);

        /** 判断是否为内容扩展包注册的 6 种自定义地表植物/地衣。 */
        boolean isCustomSurfaceFlora(BlockState state);

        /** 判断是否为内容扩展包注册的 2 种自定义地衣（驯鹿石蕊 / 极地壳状地衣）。 */
        boolean isCustomLichen(BlockState state);

        /** 玩家登录魏格纳主世界时的内容包钩子（例如首次静默赠予地质手册；纯原版模式下为空操作）。 */
        void onPlayerJoinedWegenerWorld(ServerPlayer player);
    }

    private static final Provider VANILLA_FALLBACK = new Provider() {
        @Override
        public boolean isContentLoaded() {
            return false;
        }

        @Override
        public Block peatBlock() {
            return Blocks.ROOTED_DIRT;
        }

        @Override
        public boolean isPeatBlock(BlockState state) {
            return false;
        }

        @Override
        public Block reindeerLichen() {
            return Blocks.MOSS_CARPET;
        }

        @Override
        public boolean isReindeerLichen(BlockState state) {
            return false;
        }

        @Override
        public @Nullable BlockState arcticLichenState(Direction attachFace) {
            return null;
        }

        @Override
        public Block featherGrass() {
            return Blocks.SHORT_GRASS;
        }

        @Override
        public Block cottongrass() {
            return Blocks.FERN;
        }

        @Override
        public @Nullable Block cattailOnGround(BlockState ground) {
            return (ground.is(Blocks.SAND) || ground.is(Blocks.CLAY)) ? null : Blocks.TALL_GRASS;
        }

        @Override
        public @Nullable Block marshReedOnGround(BlockState ground) {
            return (ground.is(Blocks.SAND) || ground.is(Blocks.CLAY)) ? null : Blocks.TALL_GRASS;
        }

        @Override
        public boolean placeWaterloggedEmergentReed(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                                    int wx, int y0, int wz, boolean marshReed) {
            return false;
        }

        @Override
        public boolean isCustomSurfaceFlora(BlockState state) {
            return false;
        }

        @Override
        public boolean isCustomLichen(BlockState state) {
            return false;
        }

        @Override
        public void onPlayerJoinedWegenerWorld(ServerPlayer player) {}
    };

    private static volatile Provider provider = VANILLA_FALLBACK;

    private WegenerContentBridge() {}

    /** 由内容扩展包在模组构造阶段安装真实实现。 */
    public static void install(Provider contentProvider) {
        provider = contentProvider != null ? contentProvider : VANILLA_FALLBACK;
    }

    /** 恢复纯原版回退提供器（供离线单测隔离验证使用）。 */
    public static void resetToVanilla() {
        provider = VANILLA_FALLBACK;
    }

    public static Provider current() {
        return provider;
    }

    public static boolean isContentLoaded() {
        return provider.isContentLoaded();
    }

    public static Block peatBlock() {
        return provider.peatBlock();
    }

    public static BlockState peatBlockState() {
        return provider.peatBlock().defaultBlockState();
    }

    public static boolean isPeatBlock(BlockState state) {
        return provider.isPeatBlock(state);
    }

    public static Block reindeerLichen() {
        return provider.reindeerLichen();
    }

    public static BlockState reindeerLichenState() {
        return provider.reindeerLichen().defaultBlockState();
    }

    public static boolean isReindeerLichen(BlockState state) {
        return provider.isReindeerLichen(state);
    }

    public static @Nullable BlockState arcticLichenState(Direction attachFace) {
        return provider.arcticLichenState(attachFace);
    }

    public static Block featherGrass() {
        return provider.featherGrass();
    }

    public static Block cottongrass() {
        return provider.cottongrass();
    }

    public static @Nullable Block cattailOnGround(BlockState ground) {
        return provider.cattailOnGround(ground);
    }

    public static @Nullable Block marshReedOnGround(BlockState ground) {
        return provider.marshReedOnGround(ground);
    }

    public static boolean placeWaterloggedEmergentReed(ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                                       int wx, int y0, int wz, boolean marshReed) {
        return provider.placeWaterloggedEmergentReed(chunk, bp, wx, y0, wz, marshReed);
    }

    public static boolean isCustomSurfaceFlora(BlockState state) {
        return provider.isCustomSurfaceFlora(state);
    }

    public static boolean isCustomLichen(BlockState state) {
        return provider.isCustomLichen(state);
    }

    public static void onPlayerJoinedWegenerWorld(ServerPlayer player) {
        provider.onPlayerJoinedWegenerWorld(player);
    }
}
