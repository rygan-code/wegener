package com.wegener.season;

import com.wegener.WegenerConfig;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.climate.WegenerSeasonMath.CropGuild;
import com.wegener.worldgen.SurveyTextFormatter;
import com.wegener.worldgen.WegenerChunkGenerator;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.player.BonemealEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.BlockGrowFeatureEvent;
import net.neoforged.neoforge.event.level.block.CropGrowEvent;

/**
 * 魏格纳轻度季节生态农业与零新方块玻璃温室（方案 1）：
 * <ul>
 *   <li>三组生态温带（耐寒 / 温带 / 喜热）温和调控露天作物与树苗自然生长速率，休眠期绝不枯死；</li>
 *   <li>骨粉应急始终可用（记录短时骨粉位置戳，放行树苗与作物催熟）；</li>
 *   <li>透光玻璃顶（上方 ≤16 格内有玻璃方块/玻璃板且未被不透明实心顶遮蔽）+ 方块光照 ≥10 等效增温 +18°C 破冬；</li>
 *   <li>玩家在露天严寒休眠期播种/插苗时，每 30 秒最多发送一次 {@code translatableWithFallback} 轻提示（纯原版客户端可读）。</li>
 * </ul>
 */
public final class WegenerSeasonCropEvents {
    private WegenerSeasonCropEvents() {}

    private static final int GREENHOUSE_SCAN_MAX = 16;
    private static final long HINT_COOLDOWN_MS = 30_000L;
    private static final Long2LongOpenHashMap RECENT_BONEMEAL_TICKS = new Long2LongOpenHashMap();
    private static final ConcurrentHashMap<UUID, Long> LAST_DORMANT_HINT_MS = new ConcurrentHashMap<>();
    private static final double[] INST_SCRATCH = new double[6];

    /** 将原版与常见作物/树苗按耐寒生态归入三组；非农作物返回 null。 */
    public static CropGuild classifyCropGuild(Block block) {
        if (block == Blocks.POTATOES || block == Blocks.BEETROOTS
                || block == Blocks.SWEET_BERRY_BUSH
                || block == Blocks.SPRUCE_SAPLING
                || block == Blocks.TORCHFLOWER_CROP || block == Blocks.PITCHER_CROP) {
            return CropGuild.HARDY;
        }
        if (block == Blocks.WHEAT || block == Blocks.CARROTS
                || block == Blocks.OAK_SAPLING || block == Blocks.BIRCH_SAPLING
                || block == Blocks.DARK_OAK_SAPLING || block == Blocks.CHERRY_SAPLING
                || block == Blocks.AZALEA || block == Blocks.FLOWERING_AZALEA) {
            return CropGuild.TEMPERATE;
        }
        if (block == Blocks.MELON_STEM || block == Blocks.PUMPKIN_STEM
                || block == Blocks.SUGAR_CANE || block == Blocks.COCOA
                || block == Blocks.BAMBOO || block == Blocks.BAMBOO_SAPLING
                || block == Blocks.CACTUS
                || block == Blocks.JUNGLE_SAPLING || block == Blocks.ACACIA_SAPLING
                || block == Blocks.MANGROVE_PROPAGULE) {
            return CropGuild.WARM;
        }
        if (block instanceof CropBlock || block instanceof SaplingBlock) {
            return CropGuild.TEMPERATE;
        }
        return null;
    }

    /** 零新方块玻璃温室判定：上方 ≤16 格内存在透光玻璃顶（未被实心不透明顶截断）且方块光照 ≥ 10。 */
    public static boolean isInGlassGreenhouse(ServerLevel level, BlockPos pos) {
        if (level.getBrightness(LightLayer.BLOCK, pos) < 10) return false;
        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        int maxY = Math.min(level.getMaxBuildHeight() - 1, pos.getY() + GREENHOUSE_SCAN_MAX);
        for (int y = pos.getY() + 1; y <= maxY; y++) {
            BlockState st = level.getBlockState(bp.set(pos.getX(), y, pos.getZ()));
            if (st.isAir()) continue;
            if (isGlassRoofBlock(st)) return true;
            if (st.canOcclude()) return false;
        }
        return false;
    }

    private static boolean isGlassRoofBlock(BlockState st) {
        return st.is(Tags.Blocks.GLASS_BLOCKS)
            || st.is(Tags.Blocks.GLASS_PANES)
            || st.is(Blocks.GLASS)
            || st.is(Blocks.TINTED_GLASS)
            || st.getBlock() instanceof StainedGlassBlock
            || st.getBlock() instanceof StainedGlassPaneBlock;
    }

    private static double effectivePlantTempC(ServerLevel sl, BlockPos pos) {
        double northFrac = WegenerSeasonState.serverNorthYearFrac();
        MacroClimate.instantClimateAt(pos.getX(), pos.getZ(), pos.getY() + 0.5, northFrac, INST_SCRATCH);
        double t = INST_SCRATCH[0];
        if (isInGlassGreenhouse(sl, pos)) {
            t += WegenerSeasonMath.GREENHOUSE_WARM_BONUS_C;
        }
        return t;
    }

    private static boolean isActiveCropOverworld(Object levelObj) {
        if (!WegenerConfig.enableCropSeasons() || !WegenerSeasonState.isServerActive()) return false;
        if (!(levelObj instanceof ServerLevel sl)) return false;
        if (sl.dimension() != Level.OVERWORLD) return false;
        return sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator && MacroClimate.isBound();
    }

    /** 标记骨粉催熟坐标，保障树苗骨粉应急始终可用而不被自然随机刻拦截。 */
    public static void onBonemealMark(BonemealEvent event) {
        if (!isActiveCropOverworld(event.getLevel())) return;
        ServerLevel sl = (ServerLevel) event.getLevel();
        if (RECENT_BONEMEAL_TICKS.size() > 128) {
            RECENT_BONEMEAL_TICKS.clear();
        }
        RECENT_BONEMEAL_TICKS.put(event.getPos().asLong(), sl.getGameTime());
    }

    /** 农作物自然随机刻生长温控（休眠仅阻断当次自然生长，绝不枯死，骨粉不走此事件）。 */
    public static void onCropGrowPre(CropGrowEvent.Pre event) {
        if (!isActiveCropOverworld(event.getLevel())) return;
        CropGuild guild = classifyCropGuild(event.getState().getBlock());
        if (guild == null) return;
        ServerLevel sl = (ServerLevel) event.getLevel();
        double effT = effectivePlantTempC(sl, event.getPos());
        double factor = WegenerSeasonMath.cropGrowthFactor(guild, effT);
        if (factor <= 0.0 || (factor < 1.0 && sl.random.nextDouble() >= factor)) {
            event.setResult(CropGrowEvent.Pre.Result.DO_NOT_GROW);
        }
    }

    /** 树苗自然成树温控（若刚经玩家骨粉催熟则直接放行）。 */
    public static void onSaplingGrow(BlockGrowFeatureEvent event) {
        if (!isActiveCropOverworld(event.getLevel())) return;
        ServerLevel sl = (ServerLevel) event.getLevel();
        BlockPos pos = event.getPos();
        long key = pos.asLong();
        if (RECENT_BONEMEAL_TICKS.containsKey(key)) {
            long dt = sl.getGameTime() - RECENT_BONEMEAL_TICKS.get(key);
            if (dt >= 0L && dt <= 2L) return;
        }
        CropGuild guild = classifyCropGuild(sl.getBlockState(pos).getBlock());
        if (guild == null) return;
        double effT = effectivePlantTempC(sl, pos);
        double factor = WegenerSeasonMath.cropGrowthFactor(guild, effT);
        if (factor <= 0.0 || (factor < 1.0 && event.getRandom().nextDouble() >= factor)) {
            event.setCanceled(true);
        }
    }

    /** 玩家在露天严寒休眠期播种/插苗时发送带冷却的 ActionBar 轻提示（纯原版客户端亦清晰可读）。 */
    public static void onEntityPlacePlant(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) return;
        if (!isActiveCropOverworld(event.getLevel())) return;
        CropGuild guild = classifyCropGuild(event.getPlacedBlock().getBlock());
        if (guild == null) return;
        ServerLevel sl = (ServerLevel) event.getLevel();
        double effT = effectivePlantTempC(sl, event.getPos());
        if (WegenerSeasonMath.cropGrowthFactor(guild, effT) > 0.0) return;

        long now = System.currentTimeMillis();
        Long last = LAST_DORMANT_HINT_MS.get(sp.getUUID());
        if (last != null && now - last < HINT_COOLDOWN_MS) return;
        LAST_DORMANT_HINT_MS.put(sp.getUUID(), now);
        sp.displayClientMessage(
            SurveyTextFormatter.tr("wegener.crop.dormant_hint", SurveyTextFormatter.formatTempC(effT)),
            true
        );
    }

    public static void clearRuntimeState() {
        RECENT_BONEMEAL_TICKS.clear();
        LAST_DORMANT_HINT_MS.clear();
    }
}
