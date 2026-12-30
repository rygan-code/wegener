package com.wegener.worldgen;

import com.wegener.api.WegenerContentBridge;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 装饰阶段（{@code applyBiomeDecoration}）单区块局域可变上下文快照：
 * <ul>
 *   <li>在单次区块装饰内共享 4×4 群系网格、16×16 {@code OCEAN_FLOOR_WG}、惰性 18×18 跨界安全地面高 {@code surfH}、
 *       惰性 20×20 跨界水体掩码 {@code hasWater} 与 {@code nearActiveVolcano} 标志；</li>
 *   <li>持有可选只读 {@link ChunkAnalyticsCache.ChunkAnalytics} 句柄，复用 {@code waterTop}/{@code lava}/{@code fh}/{@code geology}，
 *       避免在装饰阶段重复调用 256× {@code WaterFill.top} 与 {@code MacroErosion.finalHeight}；</li>
 *   <li>集中提供跨界同高水邻域检测、甘蔗种植与全接地倒木放置辅助。</li>
 * </ul>
 * 本对象严格局限于单次 {@code applyBiomeDecoration} 调用栈，绝不跨区块或跨线程缓存。
 */
public final class ChunkDecorationContext {
    private final long seed;
    private final WorldGenLevel level;
    private final ChunkAccess chunk;
    private final int cx;
    private final int cz;
    private final int x0;
    private final int z0;
    private final int minBuildY;
    private final int maxBuildY;
    private final BlockPos.MutableBlockPos bp;
    private final ChunkAnalyticsCache.ChunkAnalytics analytics;

    private int[][] oceanFloorY;
    private Holder<Biome>[][] biomes4x4;
    private WegenerChunkGenerator.SurfaceZoneMap surfaceZoneMap;
    private int[][] surfH;
    private boolean[][] hasWater;
    private byte nearActiveVolcanoState = -1; // -1=uncomputed, 0=false, 1=true

    private ChunkDecorationContext(WorldGenLevel level, ChunkAccess chunk,
                                   ChunkAnalyticsCache.ChunkAnalytics analytics,
                                   BlockPos.MutableBlockPos bp) {
        var pos = chunk.getPos();
        this.seed = MacroClimate.seed();
        this.level = level;
        this.chunk = chunk;
        this.cx = pos.x;
        this.cz = pos.z;
        this.x0 = pos.getMinBlockX();
        this.z0 = pos.getMinBlockZ();
        this.minBuildY = chunk.getMinBuildHeight();
        this.maxBuildY = chunk.getMaxBuildHeight();
        this.bp = bp != null ? bp : new BlockPos.MutableBlockPos();
        this.analytics = analytics != null ? analytics : ChunkAnalyticsCache.getIfPresent(cx, cz);
    }

    public static ChunkDecorationContext create(WorldGenLevel level, ChunkAccess chunk,
                                                ChunkAnalyticsCache.ChunkAnalytics analytics) {
        return new ChunkDecorationContext(level, chunk, analytics, new BlockPos.MutableBlockPos());
    }

    public static ChunkDecorationContext create(WorldGenLevel level, ChunkAccess chunk) {
        return new ChunkDecorationContext(level, chunk, null, new BlockPos.MutableBlockPos());
    }

    public static ChunkDecorationContext create(WorldGenLevel level, ChunkAccess chunk,
                                                BlockPos.MutableBlockPos bp) {
        return new ChunkDecorationContext(level, chunk, null, bp);
    }

    public long seed() { return seed; }
    public WorldGenLevel level() { return level; }
    public ChunkAccess chunk() { return chunk; }
    public int cx() { return cx; }
    public int cz() { return cz; }
    public int x0() { return x0; }
    public int z0() { return z0; }
    public int minBuildY() { return minBuildY; }
    public int maxBuildY() { return maxBuildY; }
    public BlockPos.MutableBlockPos bp() { return bp; }
    public ChunkAnalyticsCache.ChunkAnalytics analytics() { return analytics; }

    /** 区块级共享活火山邻域判定（优先复用 {@link ChunkAnalyticsCache.ChunkAnalytics#hasActiveVolcano}，替换 4 处重复查询）。 */
    public boolean nearActiveVolcano() {
        if (nearActiveVolcanoState < 0) {
            boolean near = analytics != null
                ? analytics.hasActiveVolcano
                : WegenerSurfaceFeatures.hasNearActiveVolcano(x0, z0);
            nearActiveVolcanoState = near ? (byte) 1 : (byte) 0;
        }
        return nearActiveVolcanoState == 1;
    }

    /** 懒加载 16×16 {@code OCEAN_FLOOR_WG} 高度快照。 */
    public int[][] oceanFloorGrid() {
        if (oceanFloorY == null) {
            int[][] g = new int[16][16];
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    g[lz][lx] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                }
            }
            oceanFloorY = g;
        }
        return oceanFloorY;
    }

    public int oceanFloorY(int lx, int lz) {
        return oceanFloorGrid()[lz][lx];
    }

    /** 穿透极地海冰/积雪覆层的真实海底固体顶 y（复读共享 {@code oceanFloorY} 与 {@code analytics.fh}）。 */
    public int resolveOceanFloorY(int lx, int lz) {
        int y = oceanFloorY(lx, lz);
        if (y >= 62) {
            int x = x0 + lx, z = z0 + lz;
            BlockState st = chunk.getBlockState(bp.set(x, y, z));
            if ((st.is(Blocks.ICE) || st.is(Blocks.PACKED_ICE) || st.is(Blocks.BLUE_ICE)
                    || st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.SNOW))
                    && MacroTerrain.height(x, z) < 62.5) {
                double fhVal = fh(lx, lz);
                if (fhVal < 62.0) {
                    return Math.min(60, (int) Math.ceil(fhVal) - 1);
                }
            }
        }
        return y;
    }

    /** 共享 4×4 表层群系网格（全装饰阶段仅采 16 次 {@code getNoiseBiome}，统一以 {@code max(60, oceanFloorY)} 规避深海洞穴群系串扰）。 */
    @SuppressWarnings("unchecked")
    public Holder<Biome>[][] biomes4x4() {
        if (biomes4x4 == null) {
            int[][] floor = oceanFloorGrid();
            Holder<Biome>[][] grid = (Holder<Biome>[][]) new Holder<?>[4][4];
            int qx0 = x0 >> 2, qz0 = z0 >> 2;
            int yHi = maxBuildY - 1;
            for (int qz = 0; qz < 4; qz++) {
                for (int qx = 0; qx < 4; qx++) {
                    int sy = Math.max(minBuildY, Math.min(yHi, Math.max(60, floor[qz << 2][qx << 2])));
                    grid[qz][qx] = chunk.getNoiseBiome(qx0 + qx, sy >> 2, qz0 + qz);
                }
            }
            biomes4x4 = grid;
        }
        return biomes4x4;
    }

    public Holder<Biome> biomeAtQuart(int qx, int qz) {
        return biomes4x4()[qz][qx];
    }

    public Holder<Biome> biomeAtLocal(int lx, int lz) {
        return biomes4x4()[lz >> 2][lx >> 2];
    }

    /** 懒加载 1×1 表层群系映射（同质区块零开销单值快路径；跨边界子格逐列精算消除 4×4 群系锯齿）。 */
    WegenerChunkGenerator.SurfaceZoneMap surfaceZoneMap() {
        if (surfaceZoneMap == null) {
            surfaceZoneMap = WegenerChunkGenerator.resolveForDecoration(chunk, x0, z0, analytics);
        }
        return surfaceZoneMap;
    }

    /** 惰性 18×18 跨界安全地面高 {@code surfH[lz + 1][lx + 1]}（{@code lx, lz ∈ [-1..16]}，穿透树冠木叶并探测抬岸覆土）。 */
    public int[][] surfH() {
        if (surfH == null) {
            int[][] h = new int[18][18];
            for (int lz = -1; lz <= 16; lz++) {
                int wz = z0 + lz;
                for (int lx = -1; lx <= 16; lx++) {
                    h[lz + 1][lx + 1] = resolveSurfaceGroundY(x0 + lx, wz);
                }
            }
            surfH = h;
        }
        return surfH;
    }

    /** 惰性 20×20 跨界水体/冰盖掩码 {@code hasWater[lz + 2][lx + 2]}（{@code lx, lz ∈ [-2..17]}）。 */
    public boolean[][] hasWater() {
        if (hasWater == null) {
            int[][] sh = surfH();
            boolean[][] w = new boolean[20][20];
            for (int lz = -2; lz <= 17; lz++) {
                int wz = z0 + lz;
                for (int lx = -2; lx <= 17; lx++) {
                    int wx = x0 + lx;
                    boolean inSurf = lx >= -1 && lx <= 16 && lz >= -1 && lz <= 16;
                    int y0 = inSurf ? sh[lz + 1][lx + 1] : resolveSurfaceGroundY(wx, wz);
                    w[lz + 2][lx + 2] = isWaterColumnAt(wx, wz, y0);
                }
            }
            hasWater = w;
        }
        return hasWater;
    }

    /** 5×5（半径 2 格）近水探测，复用共享 {@code hasWater[20][20]}。 */
    public boolean nearWaterRadius2(int lx, int lz) {
        boolean[][] w = hasWater();
        int czIdx = lz + 2, cxIdx = lx + 2;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (w[czIdx + dz][cxIdx + dx]) return true;
            }
        }
        return false;
    }

    /** 四邻（半径 1 格）水柱探测，复用共享 {@code hasWater[20][20]}。 */
    public boolean hasAdjacentWaterColumn(int lx, int lz) {
        boolean[][] w = hasWater();
        int czIdx = lz + 2, cxIdx = lx + 2;
        return w[czIdx][cxIdx - 1] || w[czIdx][cxIdx + 1]
            || w[czIdx - 1][cxIdx] || w[czIdx + 1][cxIdx];
    }

    /** 按需解析单列地面高（无须分配整块 18×18 栅格，供纯河岸廊林等早退路径使用）。 */
    public int resolveSurfaceGroundY(int wx, int wz) {
        boolean inChunk = ChunkAccessUtil.isInChunk(x0, z0, wx, wz);
        int y = inChunk
            ? chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx - x0, wz - z0)
            : level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz) - 1;
        y = Math.max(minBuildY, Math.min(maxBuildY - 3, y));
        BlockState cur = ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y, wz, bp);
        if (cur.is(BlockTags.LOGS) || cur.is(BlockTags.LEAVES) || cur.isAir()) {
            for (int step = 0; step < 64 && y > minBuildY; step++) {
                cur = ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y, wz, bp);
                if (!cur.isAir() && !cur.is(BlockTags.LOGS) && !cur.is(BlockTags.LEAVES)) break;
                y--;
            }
        }
        for (int step = 0; step < 6 && y + 1 < maxBuildY - 2; step++) {
            BlockState above = ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y + 1, wz, bp);
            if (!isGroundFillBlock(above)) break;
            y++;
        }
        return y;
    }

    public boolean isWaterColumnAt(int wx, int wz, int y0) {
        BlockState st0 = y0 >= minBuildY
            ? ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y0, wz, bp)
            : Blocks.AIR.defaultBlockState();
        BlockState st1 = y0 + 1 < maxBuildY
            ? ChunkAccessUtil.readState(level, chunk, x0, z0, wx, y0 + 1, wz, bp)
            : Blocks.AIR.defaultBlockState();
        return st1.is(Blocks.WATER) || st1.is(Blocks.ICE)
            || !st1.getFluidState().isEmpty() || !st0.getFluidState().isEmpty() || st0.is(Blocks.ICE);
    }

    private static boolean isGroundFillBlock(BlockState st) {
        if (st.isAir() || !st.getFluidState().isEmpty() || !st.blocksMotion()) return false;
        return !st.is(BlockTags.LOGS) && !st.is(BlockTags.LEAVES)
            && !st.is(Blocks.ICE) && !st.is(Blocks.PACKED_ICE) && !st.is(Blocks.BLUE_ICE)
            && !st.is(Blocks.SNOW) && !st.is(Blocks.SNOW_BLOCK);
    }

    /** 复用只读 {@link ChunkAnalyticsCache.ChunkAnalytics} 的水面高（无缓存时回落 {@link WaterFill#top}）。 */
    public int waterTop(int lx, int lz) {
        if (analytics != null) return analytics.waterTopAt(lx, lz);
        return WaterFill.top(x0 + lx, z0 + lz);
    }

    public boolean isLava(int lx, int lz) {
        if (analytics != null) return analytics.isLavaAt(lx, lz);
        return nearActiveVolcano() && WaterFill.lavaTop(x0 + lx, z0 + lz) != WaterFill.NONE;
    }

    public int waterTopWorld(int wx, int wz) {
        if (ChunkAccessUtil.isInChunk(x0, z0, wx, wz)) {
            return waterTop(wx - x0, wz - z0);
        }
        return ChunkAnalyticsCache.waterTopAt(wx, wz);
    }

    public boolean isWaterOrLavaWorld(int wx, int wz) {
        if (ChunkAccessUtil.isInChunk(x0, z0, wx, wz)) {
            int lx = wx - x0, lz = wz - z0;
            return waterTop(lx, lz) != WaterFill.NONE || isLava(lx, lz);
        }
        return ChunkAnalyticsCache.waterTopAt(wx, wz) != WaterFill.NONE || ChunkAnalyticsCache.isLavaAt(wx, wz);
    }

    public double fh(int lx, int lz) {
        if (analytics != null) return analytics.fhAt(lx, lz);
        return MacroErosion.finalHeight(x0 + lx, z0 + lz);
    }

    public double fhWorld(int wx, int wz) {
        int lx = wx - x0, lz = wz - z0;
        if (analytics != null && lx >= -4 && lx <= 19 && lz >= -4 && lz <= 19) {
            return analytics.fhWithHalo(lx, lz);
        }
        return ChunkAnalyticsCache.fhAt(wx, wz);
    }

    public void copyGeology(int lx, int lz, double[] out12) {
        if (analytics != null) {
            analytics.copyGeologyAt(lx, lz, out12);
        } else {
            Geology.atInto(x0 + lx, z0 + lz, out12);
        }
    }

    public BlockState readState(int wx, int wy, int wz) {
        return ChunkAccessUtil.readState(level, chunk, x0, z0, wx, wy, wz, bp);
    }

    // ---------- 共享装饰放置原语（甘蔗、同高水邻域、倒木） ----------

    /** 跨区块安全四邻同高真实水体检测（O(1) 直接读实际方块，覆盖酸沼池/泉池/天坑及大河湖）。 */
    public boolean hasSameLevelWaterNeighbor(int wx, int y0, int wz) {
        return readState(wx + 1, y0, wz).getFluidState().is(FluidTags.WATER)
            || readState(wx - 1, y0, wz).getFluidState().is(FluidTags.WATER)
            || readState(wx, y0, wz + 1).getFluidState().is(FluidTags.WATER)
            || readState(wx, y0, wz - 1).getFluidState().is(FluidTags.WATER);
    }

    /** 校验上方净空并种植 2–3 格甘蔗（统一原 {@code WegenerFloraClusterer} / {@code decorateHeadwaters} / {@code decoratePiedmontSprings} 三份实现）。 */
    public boolean tryPlaceSugarCane(int wx, int y0, int wz, int height) {
        if (y0 + height >= maxBuildY) return false;
        for (int dy = 1; dy <= height; dy++) {
            if (!chunk.getBlockState(bp.set(wx, y0 + dy, wz)).isAir()) {
                return false;
            }
        }
        BlockState cane = Blocks.SUGAR_CANE.defaultBlockState();
        for (int dy = 1; dy <= height; dy++) {
            chunk.setBlockState(bp.set(wx, y0 + dy, wz), cane, false);
        }
        return true;
    }

    public static boolean isFallenLogGround(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.PODZOL) || st.is(Blocks.DIRT)
            || st.is(Blocks.COARSE_DIRT) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK)
            || WegenerContentBridge.isPeatBlock(st) || st.is(Blocks.MUD);
    }

    /**
     * 统一全接地倒木放置器（合并 {@code WegenerBiomeLandforms.decorateNurseLogs} 与 {@code WegenerSurfaceFeatures.tryPlaceFallenMarshLog}）：
     * 严格要求整段落在区块内 {@code [1..14]}、同一水平面 {@code y0}、无水无熔岩、地面为合法森林/湿地土层、上方两格通畅，
     * 并可按概率在原木顶覆苔藓毯及在侧缘落地放置蕨类。
     */
    public boolean tryPlaceFallenLog(int startLx, int startLz, boolean xAxis, int len, int y0,
                                     Block logBlock, boolean allowReplaceableAbove,
                                     double mossChance, long mossSalt, boolean placeSideFerns) {
        if (y0 + 2 >= maxBuildY) return false;
        int dx = xAxis ? 1 : 0;
        int dz = xAxis ? 0 : 1;
        boolean checkLava = nearActiveVolcano();
        int[][] floor = oceanFloorGrid();

        for (int k = 0; k < len; k++) {
            int lx = startLx + k * dx;
            int lz = startLz + k * dz;
            if (lx < 1 || lx > 14 || lz < 1 || lz > 14) return false;
            int wx = x0 + lx, wz = z0 + lz;
            if (waterTop(lx, lz) != WaterFill.NONE) return false;
            if (checkLava && VolcanicLavaFlows.sample(seed, wx, wz) != null) return false;
            if (floor[lz][lx] != y0) return false;
            if (!isFallenLogGround(chunk.getBlockState(bp.set(wx, y0, wz)))) return false;
            BlockState above1 = chunk.getBlockState(bp.set(wx, y0 + 1, wz));
            if (!above1.isAir() && !(allowReplaceableAbove && above1.canBeReplaced())) return false;
            BlockState above2 = chunk.getBlockState(bp.set(wx, y0 + 2, wz));
            if (!above2.isAir() && !(allowReplaceableAbove && above2.canBeReplaced())) return false;
        }

        BlockState logSt = logBlock.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, xAxis ? Direction.Axis.X : Direction.Axis.Z);
        BlockState mossSt = Blocks.MOSS_CARPET.defaultBlockState();
        BlockState fernSt = Blocks.FERN.defaultBlockState();
        for (int k = 0; k < len; k++) {
            int lx = startLx + k * dx;
            int lz = startLz + k * dz;
            int wx = x0 + lx, wz = z0 + lz;
            chunk.setBlockState(bp.set(wx, y0 + 1, wz), logSt, false);
            double decoRoll = GeoMath.hash01(seed ^ mossSalt, wx, wz);
            if (decoRoll < mossChance) {
                chunk.setBlockState(bp.set(wx, y0 + 2, wz), mossSt, false);
            }
            if (placeSideFerns && decoRoll > 0.76) {
                int slx = lx + (xAxis ? 0 : 1);
                int slz = lz + (xAxis ? 1 : 0);
                if (slx <= 14 && slz <= 14 && floor[slz][slx] == y0) {
                    int swx = x0 + slx, swz = z0 + slz;
                    if (isFallenLogGround(chunk.getBlockState(bp.set(swx, y0, swz)))
                            && chunk.getBlockState(bp.set(swx, y0 + 1, swz)).isAir()) {
                        chunk.setBlockState(bp.set(swx, y0 + 1, swz), fernSt, false);
                    }
                }
            }
        }
        return true;
    }
}
