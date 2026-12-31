package com.wegener.content.worldgen;

import com.wegener.content.block.WegenerBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * 泥炭块生存期缓慢黑暗厌氧腐殖机制（零 ServerLevel Mixin）：
 * <p>仅当原版泥巴（{@code mud}）或沾泥红树根（{@code muddy_mangrove_roots}）处于完全遮光封闭环境中
 * （正上方为 {@code moss_block} 或 {@code peat_block}、不透天且上覆天空光为 0，
 * 同时水平四邻至少一格为天光 0 且不透天的积水）时，方可随时间缓慢厌氧转化为 {@link WegenerBlocks#PEAT_BLOCK}；
 * 露天自然湿地/酸沼/红树林中天光大于 0，绝不意外转化。</p>
 */
public final class WegenerPeatEvents {

    private static final Direction[] HORIZONTAL = {
        Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    private WegenerPeatEvents() {}

    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel sl)) return;
        int rts = sl.getGameRules().getInt(GameRules.RULE_RANDOMTICKING);
        if (rts <= 0) return;
        int samples = Math.min(rts * 2, 16);
        RandomSource rand = sl.getRandom();
        for (ServerPlayer player : sl.players()) {
            BlockPos center = player.blockPosition();
            for (int i = 0; i < samples; i++) {
                int dx = rand.nextIntBetweenInclusive(-20, 20);
                int dy = rand.nextIntBetweenInclusive(-8, 8);
                int dz = rand.nextIntBetweenInclusive(-20, 20);
                BlockPos pos = center.offset(dx, dy, dz);
                if (!sl.isLoaded(pos)) continue;
                tryConvertMudToPeat(sl, pos, false);
            }
        }
    }

    /** 尝试将满足黑暗封闭浸水厌氧条件的有机湿泥转化为泥炭块；成功返回 {@code true}。 */
    public static boolean tryConvertMudToPeat(ServerLevel sl, BlockPos pos, boolean fromPeatSpread) {
        if (!sl.isLoaded(pos)) return false;
        BlockState state = sl.getBlockState(pos);
        if (!state.is(Blocks.MUD) && !state.is(Blocks.MUDDY_MANGROVE_ROOTS)) return false;

        BlockPos above = pos.above();
        if (!sl.isLoaded(above)) return false;
        BlockState aboveSt = sl.getBlockState(above);
        if (!aboveSt.is(Blocks.MOSS_BLOCK) && !aboveSt.is(WegenerBlocks.PEAT_BLOCK.get())) return false;

        BlockPos above2 = above.above();
        if (sl.canSeeSky(above) || !sl.isLoaded(above2) || sl.getBrightness(LightLayer.SKY, above2) != 0) {
            return false;
        }
        if (!hasDarkHorizontalWaterNeighbor(sl, pos)) return false;

        float chance = fromPeatSpread ? 0.15F : 0.30F;
        if (sl.getRandom().nextFloat() >= chance) return false;

        sl.setBlock(pos, WegenerBlocks.PEAT_BLOCK.get().defaultBlockState(), 3);
        sl.sendParticles(ParticleTypes.MYCELIUM, pos.getX() + 0.5, pos.getY() + 2.05, pos.getZ() + 0.5, 4, 0.25, 0.05, 0.25, 0.01);
        sl.sendParticles(ParticleTypes.SPLASH, pos.getX() + 0.5, pos.getY() + 2.05, pos.getZ() + 0.5, 3, 0.20, 0.05, 0.20, 0.02);
        sl.playSound(null, pos, SoundEvents.MUD_PLACE, SoundSource.BLOCKS, 0.35F, 0.85F);
        return true;
    }

    private static boolean hasDarkHorizontalWaterNeighbor(ServerLevel sl, BlockPos pos) {
        for (Direction dir : HORIZONTAL) {
            BlockPos wp = pos.relative(dir);
            if (sl.isLoaded(wp)
                    && sl.getFluidState(wp).is(FluidTags.WATER)
                    && !sl.canSeeSky(wp)
                    && sl.getBrightness(LightLayer.SKY, wp) == 0) {
                return true;
            }
        }
        return false;
    }
}
