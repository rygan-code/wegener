package com.wegener.season;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.erosion.Drainage;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.FrozenOceanPlanner;
import com.wegener.worldgen.SurfaceBlockPredicates;
import com.wegener.worldgen.SurfaceMaterialResolver;
import com.wegener.worldgen.WegenerChunkGenerator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.event.level.ChunkEvent;

/**
 * 区块加载与换季分帧双向雪冰追赶引擎（每 tick 限额 48 列，零卡顿、保护永久冰川/永雪线与玩家照明/陆地冰建筑）。
 *
 * <p>策略严格按定稿蓝图（方案 2）：
 * <ul>
 *   <li>世界生成（{@code WorldGenRegion}）保持 P6 静态永雪基线不变；</li>
 *   <li>区块加载进入 {@code ServerLevel} 或节气推进时，若 {@link WegenerSeasonAttachments#LAST_CLIMATE_TERM} 与当前节气不符，
 *       按 FIFO 限额队列逐列双向同步：暖季融净露天非照明薄雪 {@code Blocks.SNOW} 与自然水体上的 {@code Blocks.ICE}；
 *       寒季在满足降雪温湿条件时，按原版露天完整方块规则（{@code canSeeSky && blockLight < 10 && SnowLayerBlock.canSurvive}）
 *       补齐 1 层薄雪，并冻结露天平静非地热河湖表层水面；</li>
 *   <li>绝不融化 {@code SNOW_BLOCK}、{@code PACKED_ICE}、{@code BLUE_ICE}、{@code isAboveSnowLine} 永雪带、极地常年海冰，
 *       以及陆地装饰性冰块（非水体列上的 {@code Blocks.ICE}）。</li>
 * </ul></p>
 */
public final class WegenerSeasonChunkSync {
    private WegenerSeasonChunkSync() {}

    /** 每服务端 tick 最多处理的列数（约 0.1–0.15 ms/tick，零卡服）。 */
    private static final int MAX_COLS_PER_TICK = 48;
    /** 单次换季入队最大缓存区块数上限，防超大视距内存膨胀。 */
    private static final int MAX_QUEUED_CHUNKS = 2048;

    private static final class PendingChunk {
        final int cx;
        final int cz;
        final long key;
        int cursor;

        PendingChunk(int cx, int cz, long key) {
            this.cx = cx;
            this.cz = cz;
            this.key = key;
            this.cursor = 0;
        }
    }

    private static final ArrayDeque<PendingChunk> QUEUE = new ArrayDeque<>();
    private static final LongOpenHashSet QUEUED_KEYS = new LongOpenHashSet();
    private static final double[] LC_SCRATCH = new double[5];
    private static final double[] INST_SCRATCH = new double[6];
    private static final BlockPos.MutableBlockPos BP = new BlockPos.MutableBlockPos();

    /** 区块加载事件：若区块气候节气戳落后于当前节气，则入队分帧追赶。 */
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel sl)) return;
        if (sl.dimension() != Level.OVERWORLD) return;
        if (!WegenerSeasonState.isServerActive()) return;
        if (!(sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return;
        if (!(event.getChunk() instanceof LevelChunk lc)) return;

        int curTerm = currentNorthTerm();
        long recorded = lc.getData(WegenerSeasonAttachments.LAST_CLIMATE_TERM);
        if (recorded != curTerm) {
            enqueueChunk(lc.getPos().x, lc.getPos().z);
        }
    }

    /** 区块卸载事件：及时清理未完成项防冗余查找。 */
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel sl) || sl.dimension() != Level.OVERWORLD) return;
        ChunkPos cp = event.getChunk().getPos();
        QUEUED_KEYS.remove(cp.toLong());
    }

    /** 当节气步进或管理员执行 {@code /wegener season set} 时，将玩家周边已加载区块平滑入队刷新。 */
    public static void enqueueLoadedChunksNearPlayers(ServerLevel overworld) {
        if (!WegenerSeasonState.isServerActive()) return;
        int viewR = Math.min(12, Math.max(4, overworld.getServer().getPlayerList().getViewDistance()));
        int curTerm = currentNorthTerm();
        for (ServerPlayer sp : overworld.players()) {
            int pcx = sp.chunkPosition().x;
            int pcz = sp.chunkPosition().z;
            for (int r = 0; r <= viewR; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dx = -r; dx <= r; dx++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                        int cx = pcx + dx;
                        int cz = pcz + dz;
                        LevelChunk lc = overworld.getChunkSource().getChunkNow(cx, cz);
                        if (lc == null) continue;
                        if (lc.getData(WegenerSeasonAttachments.LAST_CLIMATE_TERM) != curTerm) {
                            enqueueChunk(cx, cz);
                        }
                    }
                }
            }
        }
    }

    /** 服务端每 tick 调用：在预算内处理队列中的待追赶列。 */
    public static void tickBudget(ServerLevel overworld) {
        if (!WegenerSeasonState.isServerActive() || QUEUE.isEmpty()) return;
        if (!MacroClimate.isBound() || !MacroHydro.isBound()) return;

        double northFrac = WegenerSeasonState.serverNorthYearFrac();
        int curTerm = WegenerSeasonMath.solarTermIndex(northFrac);
        long seed = overworld.getSeed();
        int budget = MAX_COLS_PER_TICK;

        while (budget > 0 && !QUEUE.isEmpty()) {
            PendingChunk pc = QUEUE.peekFirst();
            if (!QUEUED_KEYS.contains(pc.key)) {
                QUEUE.pollFirst();
                continue;
            }
            LevelChunk chunk = overworld.getChunkSource().getChunkNow(pc.cx, pc.cz);
            if (chunk == null) {
                QUEUE.pollFirst();
                QUEUED_KEYS.remove(pc.key);
                continue;
            }
            int x0 = pc.cx << 4;
            int z0 = pc.cz << 4;
            while (budget > 0 && pc.cursor < 256) {
                int lx = pc.cursor & 15;
                int lz = (pc.cursor >>> 4) & 15;
                pc.cursor++;
                budget--;
                syncColumn(overworld, chunk, seed, x0 + lx, z0 + lz, northFrac);
            }
            if (pc.cursor >= 256) {
                chunk.setData(WegenerSeasonAttachments.LAST_CLIMATE_TERM, (long) curTerm);
                chunk.setUnsaved(true);
                QUEUE.pollFirst();
                QUEUED_KEYS.remove(pc.key);
            }
        }
    }

    public static void clearQueue() {
        QUEUE.clear();
        QUEUED_KEYS.clear();
    }

    private static int currentNorthTerm() {
        return WegenerSeasonMath.solarTermIndex(WegenerSeasonState.serverNorthYearFrac());
    }

    private static void enqueueChunk(int cx, int cz) {
        if (QUEUE.size() >= MAX_QUEUED_CHUNKS) return;
        long key = ChunkPos.asLong(cx, cz);
        if (QUEUED_KEYS.add(key)) {
            QUEUE.addLast(new PendingChunk(cx, cz, key));
        }
    }

    private static void syncColumn(ServerLevel sl, LevelChunk chunk, long seed, int wx, int wz, double northFrac) {
        int topY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, wx & 15, wz & 15);
        if (topY <= sl.getMinBuildHeight() + 4 || topY >= sl.getMaxBuildHeight() - 2) return;

        BP.set(wx, topY, wz);
        if (!sl.canSeeSky(BP)) return;
        if (sl.getBrightness(LightLayer.BLOCK, BP) >= 10) return;

        boolean abovePermSnow = MacroClimate.isAboveSnowLine(wx, wz, topY);
        MacroClimate.localClimateAt(wx, wz, topY + 0.5, LC_SCRATCH);
        MacroClimate.instantClimateAt(wx, wz, topY + 0.5, northFrac, INST_SCRATCH);
        double tInst = INST_SCRATCH[0];
        double pInstNorm = INST_SCRATCH[1];
        double pInstMm = INST_SCRATCH[2];
        double snowEdge = 0.45 * Relief.fbmPublic(seed ^ 0x5A0E7L, wx, wz, 14.0, 2, 0.5);
        double snowThresh = ClimateZone.snowfallTemp(pInstNorm) + snowEdge;
        boolean drySeason = WegenerSeasonMath.isDrySeason(pInstMm, LC_SCRATCH[3], LC_SCRATCH[4]);

        BlockState atTop = chunk.getBlockState(BP.set(wx, topY, wz));
        BlockState belowTop = chunk.getBlockState(BP.set(wx, topY - 1, wz));

        // 1. 暖季融雪：仅清除非永雪带的薄雪层 Blocks.SNOW（layers <= 3），绝不触碰 SNOW_BLOCK 或玩家厚雪雕塑
        if (!abovePermSnow && tInst > snowThresh + 1.2) {
            if (atTop.is(Blocks.SNOW) && atTop.getValue(SnowLayerBlock.LAYERS) <= 3) {
                sl.setBlock(BP.set(wx, topY, wz), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                atTop = Blocks.AIR.defaultBlockState();
            } else if (belowTop.is(Blocks.SNOW) && belowTop.getValue(SnowLayerBlock.LAYERS) <= 3) {
                sl.setBlock(BP.set(wx, topY - 1, wz), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                belowTop = chunk.getBlockState(BP.set(wx, topY - 2, wz));
                topY--;
                atTop = Blocks.AIR.defaultBlockState();
            }
        }

        // 2. 水体季节封冻与解冻（保护永冻海冰、冰川蓝冰/浮冰、地热温泉、活火山核与陆地装饰冰块）
        if (belowTop.is(Blocks.ICE) || belowTop.is(Blocks.WATER)) {
            int surfY = topY - 1;
            double tRivInst = MacroClimate.instantRiverTemperatureAtHeight(wx, wz, surfY + 0.5, northFrac);
            if (belowTop.is(Blocks.ICE)) {
                if (!abovePermSnow && tRivInst > 0.8
                        && !isPermanentPolarSeaIce(wx, surfY, wz)
                        && isNaturalWaterColumnIce(chunk, wx, surfY, wz)) {
                    if (atTop.is(Blocks.SNOW) && atTop.getValue(SnowLayerBlock.LAYERS) <= 3) {
                        sl.setBlock(BP.set(wx, topY, wz), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                    sl.setBlock(BP.set(wx, surfY, wz), Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
                }
                return;
            }
            // belowTop is WATER
            if (tRivInst <= -0.5 && atTop.isAir()
                    && belowTop.getFluidState().isSource()
                    && sl.getBrightness(LightLayer.BLOCK, BP.set(wx, surfY, wz)) < 10
                    && !isProtectedUnfrozenWater(seed, wx, surfY, wz, tRivInst)) {
                sl.setBlock(BP.set(wx, surfY, wz), Blocks.ICE.defaultBlockState(), Block.UPDATE_ALL);
            }
            return;
        }

        // 3. 寒季补雪（方案 2：按原版露天完整方块规则铺 1 层薄雪，光照 >= 10、耕地、活火山与高陡裸岩自动豁免）
        if (atTop.isAir() && !belowTop.isAir() && belowTop.getFluidState().isEmpty()
                && !drySeason && pInstMm >= 150.0 && tInst <= snowThresh - 0.6) {
            if (MacroTerrain.isBoundTo(seed) && MacroTerrain.inActiveVolcanoCore(wx, wz)) return;
            if (topY >= 64 && SurfaceBlockPredicates.isAlpineExposedRock(belowTop.getBlock())) {
                int policy = SurfaceMaterialResolver.alpineRockSnowPolicy(wx, wz, topY - 1);
                if (policy == 0) return;
                if (policy == 1 && Relief.fbmPublic(seed ^ 0xA1951L, wx, wz, 14.0, 2, 0.5) < 0.28) return;
            }
            BlockState snow1 = Blocks.SNOW.defaultBlockState();
            if (snow1.canSurvive(sl, BP.set(wx, topY, wz))) {
                sl.setBlock(BP.set(wx, topY, wz), snow1, Block.UPDATE_ALL);
            }
        }
    }

    private static boolean isPermanentPolarSeaIce(int wx, int y, int wz) {
        if (y != 62) return false;
        return MacroClimate.summerTemp(wx, wz, 63.0) <= 0.2
            || MacroClimate.glacierMassBalance(wx, wz, 63.0) > 0.0;
    }

    /** 仅允许融化自然水体列上的表层 {@code Blocks.ICE}，保护陆地冰川塔、蓝冰与玩家陆地装饰冰块。 */
    private static boolean isNaturalWaterColumnIce(LevelChunk chunk, int wx, int surfY, int wz) {
        BlockState under = chunk.getBlockState(BP.set(wx, surfY - 1, wz));
        if (under.is(Blocks.PACKED_ICE) || under.is(Blocks.BLUE_ICE) || under.is(Blocks.SNOW_BLOCK)) {
            return false;
        }
        if (under.getFluidState().is(FluidTags.WATER)) {
            return true;
        }
        if (MacroHydro.isRiverWetColumn(wx, wz)) return true;
        double wl = MacroHydro.waterLevel(wx, wz);
        if (Double.isFinite(wl) && Math.abs((int) Math.ceil(wl) - 1 - surfY) <= 2) return true;
        if (Drainage.creekSignedEdgeDistance(wx, wz) <= 1.2) return true;
        return surfY == 62 && MacroTerrain.height(wx, wz) < 62.5;
    }

    private static boolean isProtectedUnfrozenWater(long seed, int wx, int surfY, int wz, double tRivInst) {
        if (surfY == 62 && FrozenOceanPlanner.isOpenLeadWater(wx, wz)) return true;
        if (MacroTerrain.isBoundTo(seed)) {
            if (MacroTerrain.inActiveVolcanoCore(wx, wz)) return true;
            // 黄石型破火山口地热温泉全年不冻
            if (MacroTerrain.calderaAt(wx, wz) != null) return true;
        }
        return tRivInst > -5.0 && MacroHydro.isWaterfallChuteColumn(wx, wz);
    }
}
