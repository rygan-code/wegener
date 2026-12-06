package com.wegener.worldgen;

import com.wegener.block.WegenerBlocks;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.SeedEpoch;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 3 个新增气候群系专属表层与 5 组地质/气候驱动的微地貌与生物微装饰：
 * <ul>
 *   <li>表层：北方酸沼泥炭/泥根/凹池地衣、温带草原风成黄土/粘泥斑块、海岸红木林腐殖泥土苔藓林地；</li>
 *   <li>地貌：花岗岩岛山/风化岩突（BASEMENT ≥ 0.45）、热带喀斯特天然井/天坑（CARBONATE ≥ 0.40 且暖湿）、
 *       第四纪冰蚀壶穴湖与羊背石/漂砾（-4..8°C 冰期遗迹）、泛洪沼泽丛生泥炭土丘；</li>
 *   <li>生态装饰：天然井悬垂藤蔓/睡莲、高湿老龄林全接地腐木倒木。</li>
 * </ul>
 * 全部特征在离散粗网格自包含，具备极速区块早退且水体严格盆封不漏水。
 */
public final class WegenerBiomeLandforms {

    private static final double KOPJE_CELL = 96.0;
    private static final double CENOTE_CELL = 112.0;
    private static final double KETTLE_CELL = 80.0;
    private static final double ROCHE_CELL = 88.0;
    private static final double BOG_POOL_CELL = 24.0;
    private static final int SITE_CACHE_MAX = 32_768;
    private static final Site NO_SITE = new Site(0, 0, 0, 0, 1, 0, 64, -1, 64);

    private static final ResourceKey<Biome> K_BOREAL_BOG =
        ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", "boreal_bog"));
    private static final ResourceKey<Biome> K_GREAT_MARSH =
        ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", "great_marsh"));
    private static final ResourceKey<Biome> K_TEMPERATE_STEPPE =
        ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", "temperate_steppe"));
    private static final ResourceKey<Biome> K_REDWOOD_FOREST =
        ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", "redwood_forest"));

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, Site> sites = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE;

    private static State stateFor(long seed) {
        long e = SeedEpoch.world();
        State s = STATE;
        if (s != null && s.seed == seed && s.epoch == e) return s;
        if (!MacroTerrain.isBoundTo(seed)) return new State(seed, e);
        synchronized (WegenerBiomeLandforms.class) {
            e = SeedEpoch.world();
            s = STATE;
            if (s == null || s.seed != seed || s.epoch != e) {
                s = new State(seed, e);
                STATE = s;
            }
            return s;
        }
    }

    /** 释放微地貌粗网格选址缓存，供关服或测试切换调用。 */
    public static void clearState() {
        STATE = null;
    }

    private WegenerBiomeLandforms() {}

    /** 在 {@code buildSurface} 末尾、原水系灌水前绘制群系专属表层与地质地貌（更新 {@code floorH}）。 */
    public static void applySurface(ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                    int[][] floorH, int minFloor, int maxFloor,
                                    int[][] waterTop, boolean[][] lava) {
        long seed = MacroClimate.seed();
        if (maxFloor >= 62) {
            paintBiomeSurfacesAndSwampHummocks(seed, chunk, x0, z0, bp, floorH, minFloor, waterTop, lava);
            applyKopjes(seed, chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
            applyGlacialLandforms(seed, chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
            applyCenotes(seed, chunk, x0, z0, bp, floorH, minFloor, waterTop, lava);
        }
    }

    /** 在 {@code applyBiomeDecoration} 末尾添加天然井藤蔓/睡莲、高湿老龄林倒木与北方酸沼石蕊地衣。 */
    public static void postDecoration(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX();
        int z0 = pos.getMinBlockZ();
        long seed = MacroClimate.seed();
        decorateCenotes(seed, level, chunk, x0, z0, bp);
        decorateNurseLogs(seed, level, chunk, x0, z0, bp);
        WegenerFloraClusterer.decorate(seed, level, chunk, x0, z0, bp);
        decorateBorealBog(seed, level, chunk, x0, z0, bp);
        decorateGreatMarsh(seed, level, chunk, x0, z0, bp);
    }

    // ---------- 1. 新群系表层 + 泛洪沼泽丛生泥炭土丘 ----------

    private static void paintBiomeSurfacesAndSwampHummocks(long seed, ChunkAccess chunk, int x0, int z0,
                                                            BlockPos.MutableBlockPos bp, int[][] floorH, int minFloor,
                                                            int[][] waterTop, boolean[][] lava) {
        byte[][] qTag = new byte[4][4];
        int minBuildY = chunk.getMinBuildHeight();
        boolean hasBog = false, hasSteppe = false, hasRedwood = false, hasSwamp = false, hasGreatMarsh = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int sy = Math.max(minBuildY, floorH[qz << 2][qx << 2]);
                Holder<Biome> bh = chunk.getNoiseBiome((x0 >> 2) + qx, sy >> 2, (z0 >> 2) + qz);
                byte t = 0;
                if (bh.is(K_BOREAL_BOG)) { t = 1; hasBog = true; }
                else if (bh.is(K_TEMPERATE_STEPPE)) { t = 2; hasSteppe = true; }
                else if (bh.is(K_REDWOOD_FOREST)) { t = 3; hasRedwood = true; }
                else if (bh.is(Biomes.SWAMP) || bh.is(Biomes.MANGROVE_SWAMP)) { t = 4; hasSwamp = true; }
                else if (bh.is(K_GREAT_MARSH)) { t = 5; hasGreatMarsh = true; }
                qTag[qz][qx] = t;
            }
        }
        double tMid = MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, 63.0);
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        boolean checkBogPools = hasBog || (tMid <= 16.0 && pMid >= 0.35);
        if (!hasBog && !hasSteppe && !hasRedwood && !hasSwamp && !hasGreatMarsh && !checkBogPools) return;

        // 先扫描北方酸沼浅水潭候选中心（涵盖跨群系/跨区块水池堤岸包封）；大泽浅水盆地已由 GreatMarshes 在底层地形生成
        java.util.List<Site> bogPools = checkBogPools ? findBogPoolsForChunk(seed, x0, z0) : null;

        BlockState peat = WegenerBlocks.PEAT_BLOCK.get().defaultBlockState();
        BlockState mud = Blocks.MUD.defaultBlockState();
        BlockState clay = Blocks.CLAY.defaultBlockState();
        BlockState sand = Blocks.SAND.defaultBlockState();
        BlockState mudRoots = Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState();
        BlockState moss = Blocks.MOSS_BLOCK.defaultBlockState();
        BlockState podzol = Blocks.PODZOL.defaultBlockState();
        BlockState coarseDirt = Blocks.COARSE_DIRT.defaultBlockState();
        BlockState rootedDirt = Blocks.ROOTED_DIRT.defaultBlockState();
        BlockState packedMud = Blocks.PACKED_MUD.defaultBlockState();
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        int[][] origFloorH = new int[16][16];
        for (int lz = 0; lz < 16; lz++) {
            System.arraycopy(floorH[lz], 0, origFloorH[lz], 0, 16);
        }

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = floorH[lz][lx];
                int wTop = lava[lz][lx] ? WaterFill.NONE : waterTop[lz][lx];
                byte tag = qTag[lz >> 2][lx >> 2];

                // (0) 跨群系/跨河边界的北方酸沼浅水潭及其外缘包封护堤（先于海岸沼泽分支处理，防止邻接沼泽切漏酸沼池）
                if (bogPools != null && y0 >= 61 && waterTop[lz][lx] == WaterFill.NONE && !lava[lz][lx]) {
                    if (applySealedShallowPool(seed, chunk, bp, floorH, waterTop, lx, lz, x, z, y0, tag == 1,
                            104, bogPools, mud, peat, moss, grass, water)) {
                        continue;
                    }
                }
                // (0b) 大泽湿地水下浅湖/水道底质分带（连续 FBM 淤泥/粘土/沙，无 1×1 棋盘格或苔藓）
                if (hasGreatMarsh && tag == 5 && wTop != WaterFill.NONE && !lava[lz][lx] && y0 >= 54 && y0 <= 116) {
                    double bn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A752L, x, z, 22.0, 2, 0.5);
                    BlockState bedSt = bn < 0.56 ? mud : (bn < 0.84 ? clay : sand);
                    chunk.setBlockState(bp.set(x, y0, z), bedSt, false);
                    continue;
                }

                // (a) 泛洪沼泽丛生泥炭土丘（平缓漫滩抬升 1 格泥炭苔藓丘，兼顾静止浅水沼池草墩，严避河道/溪沟）
                if (hasSwamp && minFloor <= 67 && tag == 4) {
                    if (MacroHydro.riverEdgeDistance(x, z) > 15.0
                            && Drainage.creekSignedEdgeDistance(x, z) >= 12.0) {
                        if (wTop != WaterFill.NONE && y0 >= wTop - 2 && y0 < wTop) {
                            double hNoise = Relief.fbmPublic(seed ^ 0x5A9901L, x, z, 9.5, 2, 0.5);
                            if (hNoise > 0.32) {
                                for (int y = y0 + 1; y <= wTop; y++) {
                                    chunk.setBlockState(bp.set(x, y, z), (y == wTop && hNoise > 0.42) ? mudRoots : mud, false);
                                }
                                double crownN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A9902L, x, z, 10.0, 2, 0.5);
                                BlockState crown = crownN < 0.45 ? moss : (crownN < 0.78 ? peat : grass);
                                chunk.setBlockState(bp.set(x, wTop + 1, z), crown, false);
                                floorH[lz][lx] = wTop + 1;
                                waterTop[lz][lx] = WaterFill.NONE;
                            }
                        } else if (wTop == WaterFill.NONE && y0 >= 62 && y0 <= 67
                                && !lava[lz][lx]
                                && approxSlope(origFloorH, lx, lz, x, z, origFloorH[lz][lx]) <= 0.45) {
                            double hNoise = Relief.fbmPublic(seed ^ 0x5A9901L, x, z, 9.5, 2, 0.5);
                            if (hNoise > 0.36) {
                                chunk.setBlockState(bp.set(x, y0, z), hNoise > 0.48 ? mudRoots : mud, false);
                                double crownN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x5A9902L, x, z, 10.0, 2, 0.5);
                                BlockState crown = crownN < 0.45 ? moss : (crownN < 0.78 ? peat : grass);
                                chunk.setBlockState(bp.set(x, y0 + 1, z), crown, false);
                                floorH[lz][lx] = y0 + 1;
                            }
                        }
                    }
                    continue;
                }

                if (y0 < 62 || waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (cur.isAir() || !cur.getFluidState().isEmpty()) continue;

                // (b) 北方酸沼（mud + peat + moss + podzol + grass + roots + 稀疏泥炭苔藓微丘）
                if (tag == 1 && y0 <= 104) {
                    double slope = approxSlope(origFloorH, lx, lz, x, z, origFloorH[lz][lx]);
                    if (slope > 0.85) continue;
                    double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06501L, x, z, 15.0, 2, 0.5);
                    BlockState surf = n < 0.30 ? peat
                        : (n < 0.56 ? moss
                        : (n < 0.74 ? podzol
                        : (n < 0.84 ? grass
                        : (n < 0.94 ? mud : mudRoots))));
                    chunk.setBlockState(bp.set(x, y0, z), surf, false);
                    if (surf == peat && y0 > 60) {
                        chunk.setBlockState(bp.set(x, y0 - 1, z), peat, false);
                    }
                    if (slope <= 0.45 && y0 <= 102
                            && MacroHydro.riverEdgeDistance(x, z) > 8.0
                            && Drainage.creekSignedEdgeDistance(x, z) > 8.0
                            && chunk.getBlockState(bp.set(x, y0 + 1, z)).isAir()) {
                        double humN = Relief.fbmPublic(seed ^ 0xB06771L, x, z, 13.0, 2, 0.5);
                        if (humN > 0.44) {
                            chunk.setBlockState(bp.set(x, y0, z), humN > 0.54 ? peat : mud, false);
                            double crownN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06772L, x, z, 10.0, 2, 0.5);
                            BlockState crown = crownN < 0.52 ? moss : (crownN < 0.82 ? peat : podzol);
                            chunk.setBlockState(bp.set(x, y0 + 1, z), crown, false);
                            floorH[lz][lx] = y0 + 1;
                        }
                    }
                } else if (tag == 2 && y0 <= 128) {
                    // (c) 温带干草原风成黄土/板结泥土斑块
                    double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x57E901L, x, z, 24.0, 2, 0.5);
                    double slope = approxSlope(origFloorH, lx, lz, x, z, origFloorH[lz][lx]);
                    if (slope > 0.75 && n > 0.58) {
                        chunk.setBlockState(bp.set(x, y0, z), packedMud, false);
                    } else if (n > 0.72) {
                        chunk.setBlockState(bp.set(x, y0, z), coarseDirt, false);
                    }
                } else if (tag == 3 && y0 <= 125) {
                    // (d) 海岸红木林腐殖土与苔藓地被
                    double slope = approxSlope(origFloorH, lx, lz, x, z, origFloorH[lz][lx]);
                    if (slope > 1.15) continue;
                    double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4ED501L, x, z, 17.0, 2, 0.5);
                    BlockState surf = n < 0.52 ? podzol : (n < 0.72 ? moss : (n < 0.86 ? rootedDirt : coarseDirt));
                    if (cur.is(Blocks.GRASS_BLOCK) || cur.is(Blocks.DIRT) || cur.is(Blocks.PODZOL)) {
                        chunk.setBlockState(bp.set(x, y0, z), surf, false);
                    }
                    if (n > 0.89 && cur.is(Blocks.STONE)) {
                        chunk.setBlockState(bp.set(x, y0, z), mossyCobble, false);
                    }
                } else if (tag == 5 && y0 <= 118) {
                    // (e) 大泽湿地水文分带表层：近水湿滩连续淤泥/粘土/沙带，暖干绿洲外缘经泥/粗泥土渐渡到沙漠（零苔藓、零 1×1 棋盘格）
                    double slope = approxSlope(origFloorH, lx, lz, x, z, origFloorH[lz][lx]);
                    if (slope > 0.72) continue;
                    double[] gm = MacroErosion.greatMarshInfo(x, z);
                    double dWater = gm != null ? gm[2] : 12.0;
                    double wetW = gm != null ? gm[0] : 0.6;
                    double pLoc = MacroClimate.precipitation(x, z);
                    if (dWater <= 2.5) {
                        double nWet = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A751L, x, z, 20.0, 2, 0.5);
                        BlockState surf = pLoc < 0.28
                            ? (nWet < 0.44 ? mud : (nWet < 0.68 ? clay : sand))
                            : (nWet < 0.54 ? mud : (nWet < 0.82 ? clay : sand));
                        chunk.setBlockState(bp.set(x, y0, z), surf, false);
                    } else {
                        double nDry = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A753L, x, z, 24.0, 2, 0.5);
                        BlockState surf;
                        if (pLoc < 0.28 && wetW < 0.62) {
                            double tP = Math.max(0.0, Math.min(1.0, (0.28 - pLoc) / 0.12));
                            double tW = Math.max(0.0, Math.min(1.0, (0.62 - wetW) / 0.37));
                            double aridEdge = (tP * tP * (3.0 - 2.0 * tP)) * (tW * tW * (3.0 - 2.0 * tW));
                            double mix = nDry + 0.45 * aridEdge;
                            surf = mix < 0.58 ? grass : (mix < 0.76 ? mud : (mix < 0.90 ? coarseDirt : sand));
                        } else {
                            surf = nDry < 0.74 ? grass : (nDry < 0.90 ? mud : clay);
                        }
                        chunk.setBlockState(bp.set(x, y0, z), surf, false);
                    }
                }
            }
        }
    }

    private static boolean applySealedShallowPool(long seed, ChunkAccess chunk, BlockPos.MutableBlockPos bp,
                                                  int[][] floorH, int[][] waterTop, int lx, int lz, int x, int z, int y0,
                                                  boolean biomeMatches, int maxCarveY, java.util.List<Site> pools,
                                                  BlockState mud, BlockState peat,
                                                  BlockState moss, BlockState grass, BlockState water) {
        bp.set(x, y0, z);
        BlockState cur = chunk.getBlockState(bp);
        if (cur.isAir() || !cur.getFluidState().isEmpty()) return false;
        Site insidePool = null;
        double insideRawD = 0.0;
        boolean nearRim = false;
        int rimWaterMax = Integer.MIN_VALUE;
        int rimBedMin = Integer.MAX_VALUE;
        for (Site pool : pools) {
            double d = bogPoolDist(seed, pool, x, z);
            if (d <= pool.r) {
                if (insidePool == null || d < insideRawD) {
                    insideRawD = d;
                    insidePool = pool;
                }
            } else if (d <= pool.r + 2.6) {
                nearRim = true;
                if (pool.waterY > rimWaterMax) rimWaterMax = pool.waterY;
                if (pool.bedY < rimBedMin) rimBedMin = pool.bedY;
            }
        }
        boolean allowCarve = biomeMatches && y0 >= 62 && y0 <= maxCarveY
            && Drainage.creekSignedEdgeDistance(x, z) > 2.5
            && MacroHydro.riverEdgeDistance(x, z) > 4.0;
        if (insidePool != null) {
            boolean crossConflict = false;
            int maxConflictWaterY = insidePool.waterY;
            for (Site other : pools) {
                if (other != insidePool && other.waterY != insidePool.waterY
                        && bogPoolDist(seed, other, x, z) <= other.r + 2.8) {
                    crossConflict = true;
                    if (other.waterY > maxConflictWaterY) maxConflictWaterY = other.waterY;
                }
            }
            boolean tussock = insidePool.r >= 6.0 && insideRawD < insidePool.r - 1.5
                && Relief.fbmPublic(seed ^ 0xB06955L, x, z, 7.5, 2, 0.5) > 0.56;
            if (allowCarve && !crossConflict && !tussock) {
                carveSealedBasinColumn(seed, chunk, bp, x, z, y0, insidePool.bedY, insidePool.waterY, mud, peat, water);
                bp.set(x, insidePool.waterY + 1, z);
                if (chunk.getBlockState(bp).is(Blocks.SNOW)) {
                    chunk.setBlockState(bp, Blocks.AIR.defaultBlockState(), false);
                }
                floorH[lz][lx] = insidePool.bedY;
                waterTop[lz][lx] = insidePool.waterY;
                return true;
            }
            int sealTop = Math.max(y0, maxConflictWaterY + 1);
            for (int y = Math.min(y0, insidePool.bedY); y < sealTop; y++) {
                bp.set(x, y, z);
                if (y > y0 || chunk.getBlockState(bp).isAir() || !chunk.getBlockState(bp).getFluidState().isEmpty()) {
                    BlockState sealBlk = Relief.fbmPublic(seed ^ 0xB06921L, x + y * 0.35, z - y * 0.35, 9.0, 2, 0.5) < 0.05
                        ? peat : mud;
                    chunk.setBlockState(bp, sealBlk, false);
                }
            }
            double bN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06924L, x, z, 11.0, 2, 0.5);
            BlockState crown = (allowCarve && tussock)
                ? (bN < 0.55 ? moss : (bN < 0.85 ? peat : grass))
                : (bN < 0.55 ? peat : mud);
            chunk.setBlockState(bp.set(x, sealTop, z), crown, false);
            floorH[lz][lx] = sealTop;
            return true;
        } else if (nearRim) {
            int sealTop = Math.max(y0, rimWaterMax + 1);
            for (int y = Math.min(y0, rimBedMin - 1); y < sealTop; y++) {
                bp.set(x, y, z);
                if (y > y0 || chunk.getBlockState(bp).isAir() || !chunk.getBlockState(bp).getFluidState().isEmpty()) {
                    BlockState sealBlk = Relief.fbmPublic(seed ^ 0xB06921L, x + y * 0.35, z - y * 0.35, 9.0, 2, 0.5) < 0.05
                        ? peat : mud;
                    chunk.setBlockState(bp, sealBlk, false);
                }
            }
            double rN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06923L, x, z, 13.0, 2, 0.5);
            BlockState rimSt = rN < 0.52 ? peat : (rN < 0.80 ? moss : mud);
            chunk.setBlockState(bp.set(x, sealTop, z), rimSt, false);
            floorH[lz][lx] = sealTop;
            return true;
        }
        return false;
    }

    // ---------- 2. 花岗岩岛山 / 风化岩突（BASEMENT >= 0.45） ----------

    private static SiteFactory kopjeSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.24) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.BASEMENT] < 0.45 || g[Geology.VOLC] >= 0.30) return null;
            double p = MacroClimate.precipitation(cx, cz);
            double t = MacroClimate.temperature(cx, cz);
            if (p > 0.56 || t < 4.0) return null;
            if (!isDryLandClear(cx, cz, 24.0)) return null;
            double rad = 5.2 + 2.4 * hash01(seed, (int) cx, (int) cz, 0x4097E2L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 66 || rim[0] > 148 || rim[1] - rim[0] > 4) return null;
            double h = 3.5 + 3.2 * hash01(seed, (int) cx, (int) cz, 0x4097E3L);
            double angle = hash01(seed, (int) cx, (int) cz, 0x4097E4L) * Math.PI * 2.0;
            return new Site(cx, cz, rad, h, 1.35, angle, rim[0], -1, rim[0]);
        };
    }

    private static void applyKopjes(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                    int[][] floorH, int minFloor, int maxFloor,
                                    int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 64) return;
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        double tSea = MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, 63.0);
        if (pMid > 0.64 || tSea < 3.5) return;
        java.util.List<Site> sites = findEligibleSites(seed, KOPJE_CELL, 0x4097E1L, x0, z0, 24.0, 0.24, false, kopjeSiteFactory(seed));
        if (sites == null) return;

        BlockState granite = Blocks.GRANITE.defaultBlockState();
        BlockState andesite = Blocks.ANDESITE.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState coarseDirt = Blocks.COARSE_DIRT.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = floorH[lz][lx];
                if (y0 < 64 || waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                Site site = null;
                double dNorm = Double.MAX_VALUE;
                double noisePerturb = 0.14 * Relief.fbmPublic(seed ^ 0x4097F1L, x, z, 8.0, 2, 0.5);
                for (Site cand : sites) {
                    double cosA = Math.cos(cand.angle), sinA = Math.sin(cand.angle);
                    double dx = x - cand.cx, dz = z - cand.cz;
                    double u = (dx * cosA + dz * sinA) / (cand.r * 1.15);
                    double v = (-dx * sinA + dz * cosA) / (cand.r * 0.88);
                    double dn = Math.hypot(u, v) + noisePerturb;
                    if (dn <= 1.32 && dn < dNorm) {
                        dNorm = dn;
                        site = cand;
                    }
                }
                if (site == null) continue;

                if (dNorm <= 1.0) {
                    // 平缓浑圆花岗岩穹顶，无 1×1 细柱
                    double profile = Math.pow(Math.max(0.0, 1.0 - dNorm * dNorm), 0.72);
                    int targetY = Math.min(site.baseY + (int) Math.round(site.height * profile), y0 + 8);
                    if (targetY > y0) {
                        for (int y = y0; y <= targetY; y++) {
                            double jn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4097F2L, x + y * 0.25, z - y * 0.25, 11.0, 2, 0.5);
                            BlockState blk = jn < 0.45 ? granite : (jn < 0.78 ? stone : andesite);
                            if (y == targetY && dNorm > 0.78 && Relief.fbmPublic(seed ^ 0x4097F3L, x, z, 8.5, 2, 0.5) > 0.15) {
                                blk = mossyCobble;
                            }
                            chunk.setBlockState(bp.set(x, y, z), blk, false);
                        }
                        floorH[lz][lx] = targetY;
                    }
                } else {
                    // 掩埋式基脚砾石与风化碎屑裙边
                    double roll = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4097F4L, x, z, 9.5, 2, 0.5);
                    chunk.setBlockState(bp.set(x, y0, z), roll < 0.48 ? coarseDirt : mossyCobble, false);
                }
            }
        }
    }

    // ---------- 3. 热带喀斯特天然井 / 天坑（CARBONATE >= 0.40, T >= 18, P >= 0.50） ----------

    private static SiteFactory cenoteSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.30) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.CARBONATE] < 0.40 || g[Geology.VOLC] >= 0.25) return null;
            double t = MacroClimate.temperature(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            if (t < 18.0 || p < 0.50) return null;
            if (!isDryLandClear(cx, cz, 28.0)) return null;
            double rad = 6.2 + 2.8 * hash01(seed, (int) cx, (int) cz, 0xCE9071L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 72 || rim[0] > 140 || rim[1] - rim[0] > 4) return null;
            int waterY = rim[0] - 3;
            int depth = 10 + (int) (4 * hash01(seed, (int) cx, (int) cz, 0xCE9072L));
            int bedY = Math.max(58, rim[0] - depth);
            if (waterY <= bedY + 2) return null;
            double angle = hash01(seed, (int) cx, (int) cz, 0xCE9073L) * Math.PI * 2.0;
            return new Site(cx, cz, rad, depth, 1.0, angle, rim[0], waterY, bedY);
        };
    }

    private static void applyCenotes(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                     int[][] floorH, int minFloor, int[][] waterTop, boolean[][] lava) {
        double tSea = MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, 63.0);
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        if (tSea < 17.5 || pMid < 0.42) return;
        java.util.List<Site> sites = findEligibleSites(seed, CENOTE_CELL, 0xCE907EL, x0, z0, 24.0, 0.30, false, cenoteSiteFactory(seed));
        if (sites == null) return;

        BlockState calcite = Blocks.CALCITE.defaultBlockState();
        BlockState drip = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState moss = Blocks.MOSS_BLOCK.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        int[][] origFloorH = new int[16][16];
        for (int lz = 0; lz < 16; lz++) {
            System.arraycopy(floorH[lz], 0, origFloorH[lz], 0, 16);
        }

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = floorH[lz][lx];
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                Site site = null;
                double d = 0.0;
                double bestNorm = Double.MAX_VALUE;
                for (Site cand : sites) {
                    double dc = warpedDist(seed ^ 0xCE9080L, x - cand.cx, z - cand.cz, 0.20);
                    if (dc <= cand.r + 3.0) {
                        double q = dc / cand.r;
                        if (q < bestNorm) {
                            bestNorm = q;
                            d = dc;
                            site = cand;
                        }
                    }
                }
                if (site == null) continue;

                if (d <= site.r) {
                    if (y0 < site.bedY) continue;
                    // 完整洞井深潭：底部双层石灰岩封底防漏水，井壁钙化/滴水石，水体严控 <= waterY (= minRimY - 3)
                    int localBed = (int) Math.round(site.bedY + 2.0 * (d / site.r) * (d / site.r));
                    localBed = Math.min(localBed, site.waterY - 2);
                    for (int y = localBed - 2; y <= localBed; y++) {
                        double ln = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCE9081L, x + y * 0.3, z - y * 0.3, 9.0, 2, 0.5);
                        chunk.setBlockState(bp.set(x, y, z), ln < 0.55 ? calcite : (ln < 0.85 ? stone : drip), false);
                    }
                    for (int y = localBed + 1; y <= site.waterY; y++) {
                        chunk.setBlockState(bp.set(x, y, z), water, false);
                    }
                    int clearTop = Math.max(y0, site.baseY + 2);
                    for (int y = site.waterY + 1; y <= clearTop; y++) {
                        chunk.setBlockState(bp.set(x, y, z), Blocks.AIR.defaultBlockState(), false);
                    }
                    floorH[lz][lx] = localBed;
                    waterTop[lz][lx] = site.waterY;
                } else {
                    // 紧实灰岩井壁圈与微悬挑井缘（升足至 waterY+1 防止微凹漏水）
                    int sealTop = Math.max(y0, site.waterY + 1);
                    for (int y = site.bedY - 2; y <= sealTop; y++) {
                        bp.set(x, y, z);
                        BlockState cur = chunk.getBlockState(bp);
                        if (y > y0 || cur.isAir() || !cur.getFluidState().isEmpty()) {
                            BlockState wallSt = Relief.fbmPublic(seed ^ 0xCE9083L, x + y * 0.4, z - y * 0.4, 8.5, 2, 0.5) < 0.05
                                ? calcite : stone;
                            chunk.setBlockState(bp, wallSt, false);
                        }
                    }
                    if (d <= site.r + 1.8 || sealTop > y0) {
                        double rRoll = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCE9082L, x, z, 9.0, 2, 0.5);
                        chunk.setBlockState(bp.set(x, sealTop, z), rRoll < 0.48 ? calcite : (rRoll < 0.78 ? mossyCobble : moss), false);
                    }
                    floorH[lz][lx] = sealTop;
                }
            }
        }
    }

    // ---------- 4. 第四纪冰蚀壶穴湖与羊背石 / 漂砾（T ∈ [-4, 8]） ----------

    private static SiteFactory kettleSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.24) return null;
            double t = MacroClimate.temperature(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            if (t < -4.0 || t > 8.0 || p < 0.25) return null;
            if (!isDryLandClear(cx, cz, 22.0)) return null;
            double rad = 3.8 + 2.2 * hash01(seed, (int) cx, (int) cz, 0x9E7711L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 64 || rim[0] > 128 || rim[1] - rim[0] > 2) return null;
            int waterY = rim[0] - 1;
            int bedY = Math.max(59, waterY - 3);
            return new Site(cx, cz, rad, 3.0, 1.0, 0.0, rim[0], waterY, bedY);
        };
    }

    private static SiteFactory rocheSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.22) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.BASEMENT] < 0.35 || g[Geology.VOLC] >= 0.30) return null;
            double t = MacroClimate.temperature(cx, cz);
            if (t < -4.0 || t > 8.0) return null;
            if (!isDryLandClear(cx, cz, 22.0)) return null;
            int[] rim = sampleRimElevation(cx, cz, 7.0);
            if (rim[0] < 62 || rim[0] > 128 || rim[1] - rim[0] > 3) return null;
            if (rim[0] < 64 && MacroHydro.openSeaFade(cx, cz) >= 0.05) return null;
            double len = 6.5 + 2.5 * hash01(seed, (int) cx, (int) cz, 0x40C4E2L);
            double h = 2.6 + 1.4 * hash01(seed, (int) cx, (int) cz, 0x40C4E3L);
            double angle = hash01(seed, (int) cx, (int) cz, 0x40C4E4L) * Math.PI * 2.0;
            return new Site(cx, cz, len, h, 0.55, angle, rim[0], -1, rim[0]);
        };
    }

    private static void applyGlacialLandforms(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                              int[][] floorH, int minFloor, int maxFloor,
                                              int[][] waterTop, boolean[][] lava) {
        if (maxFloor < 62) return;
        double tSea = MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, 63.0);
        if (tSea < -5.0 || tSea > 19.0) return;

        // (a) 冰水沉积平原壶穴湖（Kettle Potholes）
        java.util.List<Site> kettles = findEligibleSites(seed, KETTLE_CELL, 0x9E771EL, x0, z0, 24.0, 0.24, false, kettleSiteFactory(seed));

        // (b) 基底露岩羊背石与漂砾（Roche Moutonnée，BASEMENT >= 0.35）
        java.util.List<Site> roches = findEligibleSites(seed, ROCHE_CELL, 0x40C4E1L, x0, z0, 24.0, 0.22, false, rocheSiteFactory(seed));
        if (kettles == null && roches == null) return;

        BlockState clay = Blocks.CLAY.defaultBlockState();
        BlockState gravel = Blocks.GRAVEL.defaultBlockState();
        BlockState mud = Blocks.MUD.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState andesite = Blocks.ANDESITE.defaultBlockState();
        BlockState diorite = Blocks.DIORITE.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = floorH[lz][lx];
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;

                if (kettles != null) {
                    Site kettle = null;
                    double d = 0.0, bestKNorm = Double.MAX_VALUE;
                    for (Site cand : kettles) {
                        double dc = warpedDist(seed ^ 0x9E7722L, x - cand.cx, z - cand.cz, 0.16);
                        if (dc <= cand.r + 1.6) {
                            double q = dc / cand.r;
                            if (q < bestKNorm) { bestKNorm = q; d = dc; kettle = cand; }
                        }
                    }
                    if (kettle != null) {
                        if (d <= kettle.r) {
                            if (y0 < 63) continue;
                            int bY = (int) Math.round(kettle.bedY + 1.6 * (d / kettle.r) * (d / kettle.r));
                            bY = Math.min(bY, kettle.waterY - 1);
                            carveSealedBasinColumn(seed, chunk, bp, x, z, y0, bY, kettle.waterY, mud, clay, water);
                            floorH[lz][lx] = bY;
                            waterTop[lz][lx] = kettle.waterY;
                            continue;
                        } else if (y0 >= kettle.bedY - 2) {
                            int sealTop = Math.max(y0, kettle.waterY + 1);
                            for (int y = kettle.bedY - 1; y < sealTop; y++) {
                                bp.set(x, y, z);
                                BlockState cur = chunk.getBlockState(bp);
                                if (y > y0 || cur.isAir() || !cur.getFluidState().isEmpty()) {
                                    chunk.setBlockState(bp, clay, false);
                                }
                            }
                            double kRim = Relief.fbmPublic(seed ^ 0x9E7731L, x, z, 9.0, 2, 0.5);
                            chunk.setBlockState(bp.set(x, sealTop, z), kRim < 0.0 ? gravel : mud, false);
                            floorH[lz][lx] = sealTop;
                            continue;
                        }
                    }
                }

                if (y0 >= 62 && roches != null) {
                    Site roche = null;
                    double bestU = 0.0, bestLatEnv = 0.0, bestLongEnv = 0.0;
                    double bestQ2 = Double.MAX_VALUE;
                    for (Site cand : roches) {
                        double cosA = Math.cos(cand.angle), sinA = Math.sin(cand.angle);
                        double dx = x - cand.cx, dz = z - cand.cz;
                        double u = (dx * cosA + dz * sinA) / cand.r;
                        double v = (-dx * sinA + dz * cosA) / (cand.r * cand.aspect);
                        if (Math.abs(u) <= 1.0 && Math.abs(v) <= 1.0) {
                            double q2 = u * u + v * v;
                            if (q2 < bestQ2) {
                                bestQ2 = q2;
                                roche = cand;
                                bestU = u;
                                bestLatEnv = Math.max(0.0, 1.0 - v * v);
                                bestLongEnv = u < 0.25
                                    ? Math.max(0.0, Math.cos(((u - 0.25) / 1.25) * (Math.PI * 0.5)))
                                    : Math.max(0.0, 1.0 - Math.pow((u - 0.25) / 0.75, 1.6));
                            }
                        }
                    }
                    if (roche != null) {
                        int lift = (int) Math.round(roche.height * bestLatEnv * bestLongEnv);
                        int targetY = Math.min(roche.baseY + lift, y0 + 5);
                        if (targetY > y0) {
                            for (int y = y0; y <= targetY; y++) {
                                double rn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x40C4F1L, x + y * 0.35, z - y * 0.35, 9.5, 2, 0.5);
                                BlockState blk = rn < 0.48 ? stone : (rn < 0.80 ? andesite : diorite);
                                chunk.setBlockState(bp.set(x, y, z), blk, false);
                            }
                            floorH[lz][lx] = targetY;
                        } else if (bestLatEnv * bestLongEnv > 0.05 && Relief.fbmPublic(seed ^ 0x40C4F2L, x, z, 10.0, 2, 0.5) > 0.08) {
                            chunk.setBlockState(bp.set(x, y0, z), mossyCobble, false);
                        }
                    }
                }
            }
        }
    }

    // ---------- 5. 装饰阶段：天然井藤蔓/睡莲 & 湿润老龄林倒木 ----------

    private static void decorateCenotes(long seed, WorldGenLevel level, ChunkAccess chunk,
                                        int x0, int z0, BlockPos.MutableBlockPos bp) {
        double tSea = MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, 63.0);
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        if (tSea < 17.5 || pMid < 0.42) return;
        java.util.List<Site> sites = findEligibleSites(seed, CENOTE_CELL, 0xCE907EL, x0, z0, 24.0, 0.30, false, cenoteSiteFactory(seed));
        if (sites == null) return;

        Direction[] cardinals = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                Site site = null;
                double d = 0.0, bestNorm = Double.MAX_VALUE;
                for (Site cand : sites) {
                    double dc = warpedDist(seed ^ 0xCE9080L, x - cand.cx, z - cand.cz, 0.20);
                    if (dc <= cand.r + 0.5) {
                        double q = dc / cand.r;
                        if (q < bestNorm) { bestNorm = q; d = dc; site = cand; }
                    }
                }
                if (site == null) continue;

                // 睡莲点缀水潭
                if (d < site.r - 1.2 && hash01(seed, x, z, 0xCE9091L) < 0.14) {
                    if (chunk.getBlockState(bp.set(x, site.waterY, z)).is(Blocks.WATER)
                            && chunk.getBlockState(bp.set(x, site.waterY + 1, z)).isAir()) {
                        chunk.setBlockState(bp, Blocks.LILY_PAD.defaultBlockState(), false);
                    }
                }

                // 贴近井壁的藤蔓向下垂挂 2–4 格（严格依附邻接整面实体方块）
                if (d >= site.r - 2.0 && hash01(seed, x, z, 0xCE9092L) < 0.30) {
                    int topY = Math.min(site.baseY, site.waterY + 4);
                    for (Direction dir : cardinals) {
                        if (!canAttachVine(level, chunk, x0, z0, bp.set(x + dir.getStepX(), topY, z + dir.getStepZ()), dir)) {
                            continue;
                        }
                        BlockState vineSt = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(dir), true);
                        int vLen = 2 + (int) (3 * hash01(seed, x, z, 0xCE9093L));
                        for (int dy = 0; dy < vLen; dy++) {
                            int y = topY - dy;
                            if (y <= site.waterY + 1) break;
                            if (chunk.getBlockState(bp.set(x, y, z)).isAir()
                                    && canAttachVine(level, chunk, x0, z0, bp.set(x + dir.getStepX(), y, z + dir.getStepZ()), dir)) {
                                chunk.setBlockState(bp.set(x, y, z), vineSt, false);
                            }
                        }
                        break;
                    }
                }
            }
        }
    }

    private static void decorateNurseLogs(long seed, WorldGenLevel level, ChunkAccess chunk,
                                          int x0, int z0, BlockPos.MutableBlockPos bp) {
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        if (pMid < 0.42) return;
        int cx = x0 >> 4, cz = z0 >> 4;
        if (hash01(seed, cx, cz, 0x905E71L) >= 0.36) return;

        int yMid = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 8, 8);
        Holder<Biome> bhMid = chunk.getNoiseBiome((x0 >> 2) + 2, Math.max(chunk.getMinBuildHeight(), yMid) >> 2, (z0 >> 2) + 2);
        if (!bhMid.is(K_BOREAL_BOG) && pMid < 0.55) return;
        Block logBlk = nurseLogForBiome(bhMid, MacroClimate.temperature(x0 + 8.0, z0 + 8.0));
        if (logBlk == null) return;

        boolean xAxis = hash01(seed, cx, cz, 0x905E72L) < 0.5;
        int dx = xAxis ? 1 : 0, dz = xAxis ? 0 : 1;
        int len = 4 + (int) (3 * hash01(seed, cx, cz, 0x905E73L)); // 4..6 格
        int sx = 3 + (int) (6 * hash01(seed, cx, cz, 0x905E74L));
        int sz = 3 + (int) (6 * hash01(seed, cx, cz, 0x905E75L));
        if (xAxis && sx + len > 14) sx = 14 - len;
        if (!xAxis && sz + len > 14) sz = 14 - len;

        int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, sx, sz);
        if (y0 < 62 || y0 > 125) return;

        // 全长严格同一水平面 + 非水非树阻挡验证，保证 100% 接地不悬空
        for (int k = 0; k < len; k++) {
            int lx = sx + k * dx, lz = sz + k * dz;
            int wx = x0 + lx, wz = z0 + lz;
            if (WaterFill.top(wx, wz) != WaterFill.NONE) return;
            if (VolcanicLavaFlows.sample(seed, wx, wz) != null) return;
            if (chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz) != y0) return;
            BlockState ground = chunk.getBlockState(bp.set(wx, y0, wz));
            if (!isNurseGround(ground)) return;
            BlockState above1 = chunk.getBlockState(bp.set(wx, y0 + 1, wz));
            if (!above1.isAir() && !above1.canBeReplaced()) return;
            BlockState above2 = chunk.getBlockState(bp.set(wx, y0 + 2, wz));
            if (!above2.isAir() && !above2.canBeReplaced()) return;
        }

        BlockState logSt = logBlk.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, xAxis ? Direction.Axis.X : Direction.Axis.Z);
        for (int k = 0; k < len; k++) {
            int wx = x0 + sx + k * dx, wz = z0 + sz + k * dz;
            chunk.setBlockState(bp.set(wx, y0 + 1, wz), logSt, false);
            double decoRoll = hash01(seed, wx, wz, 0x905E76L);
            if (decoRoll < 0.78) {
                chunk.setBlockState(bp.set(wx, y0 + 2, wz), Blocks.MOSS_CARPET.defaultBlockState(), false);
            }
            // 原木侧缘落地蕨草（绝不放置在原木顶面防方块更新脱落）
            if (decoRoll > 0.76) {
                int slx = (sx + k * dx) + (xAxis ? 0 : 1);
                int slz = (sz + k * dz) + (xAxis ? 1 : 0);
                if (slx <= 14 && slz <= 14 && chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, slx, slz) == y0) {
                    int swx = x0 + slx, swz = z0 + slz;
                    if (isNurseGround(chunk.getBlockState(bp.set(swx, y0, swz)))
                            && chunk.getBlockState(bp.set(swx, y0 + 1, swz)).isAir()) {
                        chunk.setBlockState(bp.set(swx, y0 + 1, swz), Blocks.FERN.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    private static boolean canAttachVine(WorldGenLevel level, ChunkAccess chunk, int x0, int z0,
                                         BlockPos pos, Direction attachedDir) {
        int wx = pos.getX(), wz = pos.getZ();
        net.minecraft.world.level.BlockGetter getter =
            (wx >= x0 && wx < x0 + 16 && wz >= z0 && wz < z0 + 16) ? chunk : level;
        BlockState st = getter.getBlockState(pos);
        return !st.isAir() && Block.isFaceFull(st.getCollisionShape(getter, pos), attachedDir.getOpposite());
    }

    private static BlockState readBlock(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, BlockPos pos) {
        int wx = pos.getX(), wz = pos.getZ();
        if (wx >= x0 && wx < x0 + 16 && wz >= z0 && wz < z0 + 16) {
            return chunk.getBlockState(pos);
        }
        return level.getBlockState(pos);
    }

    private static void decorateBorealBog(long seed, WorldGenLevel level, ChunkAccess chunk,
                                          int x0, int z0, BlockPos.MutableBlockPos bp) {
        int minBuildY = chunk.getMinBuildHeight();
        boolean[][] bogQ = new boolean[4][4];
        boolean hasBog = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int sy = Math.max(minBuildY, chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, qx << 2, qz << 2));
                if (chunk.getNoiseBiome((x0 >> 2) + qx, sy >> 2, (z0 >> 2) + qz).is(K_BOREAL_BOG)) {
                    bogQ[qz][qx] = true;
                    hasBog = true;
                }
            }
        }
        if (!hasBog) return;
        BlockState peat = WegenerBlocks.PEAT_BLOCK.get().defaultBlockState();
        BlockState lichen = WegenerBlocks.REINDEER_LICHEN.get().defaultBlockState();
        BlockState mossCarpet = Blocks.MOSS_CARPET.defaultBlockState();
        BlockState cottongrass = WegenerBlocks.COTTONGRASS.get().defaultBlockState();
        BlockState fern = Blocks.FERN.defaultBlockState();
        BlockState seagrass = Blocks.SEAGRASS.defaultBlockState();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (!bogQ[lz >> 2][lx >> 2]) continue;
                int x = x0 + lx;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 58 || y0 > 104 || WaterFill.top(x, z) != WaterFill.NONE) continue;
                if (VolcanicLavaFlows.sample(seed, x, z) != null) continue;
                BlockState floor = chunk.getBlockState(bp.set(x, y0, z));
                if (chunk.getBlockState(bp.set(x, y0 + 1, z)).is(Blocks.WATER)) {
                    if (y0 < 61 && !floor.is(Blocks.MUD) && !floor.is(peat.getBlock())) continue;
                    if (chunk.getBlockState(bp.set(x, y0 + 2, z)).is(Blocks.WATER)
                            && hash01(seed, x, z, 0xB0634BL) < 0.24) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), seagrass, false);
                    }
                    double padPatch = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB0633AL, x, z, 14.0, 2, 0.5);
                    if (hash01(seed, x, z, 0xB0632DL) < 0.14 + 0.18 * padPatch) {
                        for (int wy = y0 + 1; wy <= y0 + 3; wy++) {
                            if (chunk.getBlockState(bp.set(x, wy, z)).is(Blocks.WATER)
                                    && chunk.getBlockState(bp.set(x, wy + 1, z)).isAir()) {
                                chunk.setBlockState(bp.set(x, wy + 1, z), Blocks.LILY_PAD.defaultBlockState(), false);
                                break;
                            }
                        }
                    }
                } else if (y0 >= 62
                        && (floor.is(peat.getBlock()) || floor.is(Blocks.PODZOL)
                            || floor.is(Blocks.MOSS_BLOCK) || floor.is(Blocks.MUD))
                        && chunk.getBlockState(bp.set(x, y0 + 1, z)).isAir()) {
                    boolean nearWater = isWaterState(readBlock(level, chunk, x0, z0, bp.set(x - 1, y0, z)))
                        || isWaterState(readBlock(level, chunk, x0, z0, bp.set(x + 1, y0, z)))
                        || isWaterState(readBlock(level, chunk, x0, z0, bp.set(x, y0, z - 1)))
                        || isWaterState(readBlock(level, chunk, x0, z0, bp.set(x, y0, z + 1)))
                        || isWaterState(readBlock(level, chunk, x0, z0, bp.set(x - 1, y0 - 1, z)))
                        || isWaterState(readBlock(level, chunk, x0, z0, bp.set(x + 1, y0 - 1, z)))
                        || isWaterState(readBlock(level, chunk, x0, z0, bp.set(x, y0 - 1, z - 1)))
                        || isWaterState(readBlock(level, chunk, x0, z0, bp.set(x, y0 - 1, z + 1)));
                    if (nearWater) {
                        double roll = hash01(seed, x, z, 0xB0635CL);
                        if (roll < 0.09) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), cottongrass, false);
                        } else if (roll < 0.17) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), fern, false);
                        } else if (roll < 0.24) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), mossCarpet, false);
                        }
                    } else if (!floor.is(Blocks.MUD)) {
                        double roll = hash01(seed, x, z, 0xB0631CL);
                        if (roll < 0.10) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), (roll < 0.06 ? mossCarpet : lichen), false);
                        }
                    }
                }
            }
        }
    }

    private static void decorateGreatMarsh(long seed, WorldGenLevel level, ChunkAccess chunk,
                                           int x0, int z0, BlockPos.MutableBlockPos bp) {
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight();
        boolean[][] marshQ = new boolean[4][4];
        boolean hasMarsh = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int sy = Math.max(minBuildY, chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, qx << 2, qz << 2));
                if (chunk.getNoiseBiome((x0 >> 2) + qx, sy >> 2, (z0 >> 2) + qz).is(K_GREAT_MARSH)) {
                    marshQ[qz][qx] = true;
                    hasMarsh = true;
                }
            }
        }
        if (!hasMarsh) return;

        Block cattail = WegenerBlocks.CATTAIL.get();
        Block marshReed = WegenerBlocks.MARSH_REED.get();
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (!marshQ[lz >> 2][lx >> 2]) continue;
                int x = x0 + lx;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 54 || y0 > 118) continue;
                if (VolcanicLavaFlows.sample(seed, x, z) != null) continue;
                BlockState floor = chunk.getBlockState(bp.set(x, y0, z));
                BlockState atY1 = y0 + 1 < maxBuildY ? chunk.getBlockState(bp.set(x, y0 + 1, z)) : Blocks.AIR.defaultBlockState();
                BlockState atY2 = y0 + 2 < maxBuildY ? chunk.getBlockState(bp.set(x, y0 + 2, z)) : Blocks.AIR.defaultBlockState();

                if (atY1.is(Blocks.WATER)) {
                    if (!floor.is(Blocks.MUD) && !floor.is(Blocks.CLAY)
                            && !floor.is(Blocks.SAND) && !floor.is(Blocks.GRASS_BLOCK)) continue;
                    double rWater = hash01(seed, x, z, 0x94A74BL);
                    boolean deep2 = y0 + 2 < maxBuildY && atY2.is(Blocks.WATER);
                    if (!deep2 && atY2.isAir() && MacroHydro.riverEdgeDistance(x, z) > 1.5) {
                        // 1 格浅水挺水苇荡带：成团缀生水淹香蒲与泽苇，保留开阔水面
                        double beltFbm = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A761L, x, z, 18.0, 2, 0.5);
                        if (beltFbm > 0.56 && rWater < 0.26 * Math.min(1.0, (beltFbm - 0.50) * 2.2)) {
                            double kindFbm = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A762L, x, z, 28.0, 2, 0.5);
                            Block reed = kindFbm < 0.62 ? marshReed : cattail;
                            chunk.setBlockState(bp.set(x, y0 + 1, z), reed.defaultBlockState()
                                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER)
                                .setValue(BlockStateProperties.WATERLOGGED, true), false);
                            chunk.setBlockState(bp.set(x, y0 + 2, z), reed.defaultBlockState()
                                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER)
                                .setValue(BlockStateProperties.WATERLOGGED, false), false);
                            continue;
                        }
                    }
                    if (deep2) {
                        if (rWater < 0.14) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.TALL_SEAGRASS.defaultBlockState()
                                .setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.LOWER), false);
                            chunk.setBlockState(bp.set(x, y0 + 2, z), Blocks.TALL_SEAGRASS.defaultBlockState()
                                .setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.UPPER), false);
                        } else if (rWater < 0.38) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.SEAGRASS.defaultBlockState(), false);
                        }
                    } else if (rWater < 0.26) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.SEAGRASS.defaultBlockState(), false);
                    }
                    double padPatch = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A73AL, x, z, 16.0, 2, 0.5);
                    if (!deep2 && padPatch > 0.60 && hash01(seed, x, z, 0x94A72DL) < 0.08 + 0.06 * padPatch) {
                        for (int wy = y0 + 1; wy <= Math.min(maxBuildY - 2, y0 + 2); wy++) {
                            if (chunk.getBlockState(bp.set(x, wy, z)).is(Blocks.WATER)
                                    && chunk.getBlockState(bp.set(x, wy + 1, z)).isAir()) {
                                chunk.setBlockState(bp.set(x, wy + 1, z), Blocks.LILY_PAD.defaultBlockState(), false);
                                break;
                            }
                        }
                    }
                } else if (y0 >= 62 && y0 + 2 < maxBuildY && atY1.isAir() && atY2.isAir()) {
                    boolean sameWater = false;
                    boolean lowWater = false;
                    for (int[] d : dirs4) {
                        if (isWaterState(readBlock(level, chunk, x0, z0, bp.set(x + d[0], y0, z + d[1])))) {
                            sameWater = true;
                        }
                        if (isWaterState(readBlock(level, chunk, x0, z0, bp.set(x + d[0], y0 - 1, z + d[1])))) {
                            lowWater = true;
                        }
                    }
                    boolean marshSoil = floor.is(Blocks.GRASS_BLOCK) || floor.is(Blocks.DIRT)
                        || floor.is(Blocks.COARSE_DIRT) || floor.is(Blocks.MUD)
                        || floor.is(Blocks.CLAY) || floor.is(Blocks.SAND);
                    if (sameWater && marshSoil) {
                        double caneFbm = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A75CL, x, z, 14.0, 2, 0.5);
                        if (caneFbm > 0.62 && hash01(seed, x, z, 0x94A75DL) < 0.08) {
                            int ch = hash01(seed, x, z, 0x94A75AL) < 0.45 ? 2 : 3;
                            boolean clear = true;
                            for (int dy = 1; dy <= ch && y0 + dy < maxBuildY; dy++) {
                                if (!chunk.getBlockState(bp.set(x, y0 + dy, z)).isAir()) {
                                    clear = false;
                                    break;
                                }
                            }
                            if (clear && y0 + ch < maxBuildY) {
                                for (int dy = 1; dy <= ch; dy++) {
                                    chunk.setBlockState(bp.set(x, y0 + dy, z), Blocks.SUGAR_CANE.defaultBlockState(), false);
                                }
                                continue;
                            }
                        }
                    }
                    if ((lowWater || floor.is(Blocks.GRASS_BLOCK) || floor.is(Blocks.MUD) || floor.is(Blocks.CLAY))
                            && !floor.is(Blocks.SAND)) {
                        double strandFbm = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A765L, x, z, 20.0, 2, 0.5);
                        double roll = hash01(seed, x, z, 0x94A75EL);
                        double density = lowWater ? 0.12 : 0.05;
                        if (strandFbm > 0.54 && roll < density) {
                            double kindFbm = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x94A766L, x, z, 26.0, 2, 0.5);
                            Block tall = kindFbm < 0.44 ? marshReed : (kindFbm < 0.72 ? cattail : Blocks.TALL_GRASS);
                            BlockState lower = tall.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER);
                            if (lower.hasProperty(BlockStateProperties.WATERLOGGED)) {
                                lower = lower.setValue(BlockStateProperties.WATERLOGGED, false);
                            }
                            BlockState upper = tall.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
                            if (upper.hasProperty(BlockStateProperties.WATERLOGGED)) {
                                upper = upper.setValue(BlockStateProperties.WATERLOGGED, false);
                            }
                            chunk.setBlockState(bp.set(x, y0 + 1, z), lower, false);
                            chunk.setBlockState(bp.set(x, y0 + 2, z), upper, false);
                        } else if (roll > 0.94 && (lowWater || floor.is(Blocks.GRASS_BLOCK))) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z), Blocks.BLUE_ORCHID.defaultBlockState(), false);
                        }
                    }
                }
            }
        }
    }

    // ---------- 共享空间查找与几何安全助手 ----------

    @FunctionalInterface
    private interface SiteFactory {
        Site create(double cx, double cz, double rng);
    }

    private record Site(double cx, double cz, double r, double height, double aspect,
                        double angle, int baseY, int waterY, int bedY) {}

    private static java.util.List<Site> findEligibleSites(long seed, double cellSize, long salt, int x0, int z0,
                                                          double searchPad, double maxRng, boolean strictLess,
                                                          SiteFactory factory) {
        State st = stateFor(seed);
        int padInt = (int) Math.ceil(searchPad);
        int gx0 = Math.floorDiv(x0 - padInt, (int) cellSize);
        int gx1 = Math.floorDiv(x0 + 15 + padInt, (int) cellSize);
        int gz0 = Math.floorDiv(z0 - padInt, (int) cellSize);
        int gz1 = Math.floorDiv(z0 + 15 + padInt, (int) cellSize);
        double midX = x0 + 8.0, midZ = z0 + 8.0;
        double maxR2 = (searchPad + 16.0) * (searchPad + 16.0);
        java.util.List<Site> list = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                double rng = hash01(seed, gx, gz, salt);
                if (strictLess ? rng >= maxRng : rng > maxRng) continue;
                double jx = 0.22 + 0.56 * hash01(seed, gx, gz, salt + 1);
                double jz = 0.22 + 0.56 * hash01(seed, gx, gz, salt + 2);
                double cx = (gx + jx) * cellSize;
                double cz = (gz + jz) * cellSize;
                double d2 = (cx - midX) * (cx - midX) + (cz - midZ) * (cz - midZ);
                if (d2 > maxR2) continue;
                long cacheKey = HashKeys.of(gx, gz) ^ (salt * 0x9E3779B97F4A7C15L);
                Site candidate = st.sites.get(cacheKey);
                if (candidate == null) {
                    Site computed = factory.create(cx, cz, rng);
                    candidate = computed != null ? computed : NO_SITE;
                    if (st.sites.size() > SITE_CACHE_MAX) st.sites.clear();
                    Site prev = st.sites.putIfAbsent(cacheKey, candidate);
                    if (prev != null) candidate = prev;
                }
                if (candidate != NO_SITE) {
                    if (list == null) list = new java.util.ArrayList<>(4);
                    list.add(candidate);
                }
            }
        }
        return list;
    }

    private static java.util.List<Site> findBogPoolsForChunk(long seed, int x0, int z0) {
        return findEligibleSites(seed, BOG_POOL_CELL, 0xB06900L, x0, z0, 16.0, 0.72, true, (cx, cz, rng) -> {
            if (rng >= 0.72) return null;
            if (MacroClimate.classify(cx, cz) != ClimateZone.BOREAL_BOG) return null;
            long ix = (long) Math.floor(cx), iz = (long) Math.floor(cz);
            double r = 4.2 + 5.6 * hash01(seed, ix, iz, 0xB06901L);
            if (!isDryLandClear(cx, cz, r * 1.22 + 4.0)) return null;
            int[] rim = sampleRimElevation(cx, cz, r + 1.5);
            if (rim[0] < 62 || rim[1] > 103 || (rim[1] - rim[0]) > 2) return null;
            if (rim[0] < 64 && MacroHydro.openSeaFade(cx, cz) >= 0.05) return null;
            int waterY = rim[0] - 1;
            int depth = (r >= 6.8 && hash01(seed, ix, iz, 0xB06902L) < 0.60) ? 2 : 1;
            int bedY = waterY - depth;
            double aspect = 0.65 + 0.35 * hash01(seed, ix, iz, 0xB06903L);
            double angle = hash01(seed, ix, iz, 0xB06904L) * Math.PI;
            return new Site(cx, cz, r, depth, aspect, angle, rim[0], waterY, bedY);
        });
    }

    /** 出生点微地貌净空判定（复用缓存工厂，排除北方酸沼浅池、大泽湿地水体与浅滩、喀斯特天坑、冰蚀壶穴湖、岛山与羊背石）。 */
    public static boolean isSpawnSafe(long seed, int x, int z) {
        int x0 = x & ~15, z0 = z & ~15;
        double tSea = MacroClimate.temperatureAtHeight(x, z, 63.0);
        double p = MacroClimate.precipitation(x, z);
        if (tSea <= 16.0 && p >= 0.35) {
            var bogPools = findBogPoolsForChunk(seed, x0, z0);
            if (bogPools != null) {
                for (Site pool : bogPools) {
                    if (bogPoolDist(seed, pool, x, z) <= pool.r + 2.6) return false;
                }
            }
        }
        double[] gm = MacroErosion.greatMarshInfo(x, z);
        if (gm != null && (gm[1] > 0.05 || gm[2] <= 2.5)) return false;
        if (Double.isFinite(MacroErosion.greatMarshWater(x, z, MacroErosion.finalHeight(x, z)))) return false;
        if (tSea >= 17.5 && p >= 0.42) {
            var cenotes = findEligibleSites(seed, CENOTE_CELL, 0xCE907EL, x0, z0, 24.0, 0.30, false, cenoteSiteFactory(seed));
            if (cenotes != null) {
                for (Site cand : cenotes) {
                    if (warpedDist(seed ^ 0xCE9080L, x - cand.cx, z - cand.cz, 0.20) <= cand.r + 3.0) return false;
                }
            }
        }
        if (tSea >= -5.0 && tSea <= 19.0) {
            var kettles = findEligibleSites(seed, KETTLE_CELL, 0x9E771EL, x0, z0, 24.0, 0.24, false, kettleSiteFactory(seed));
            if (kettles != null) {
                for (Site cand : kettles) {
                    if (warpedDist(seed ^ 0x9E7722L, x - cand.cx, z - cand.cz, 0.16) <= cand.r + 2.0) return false;
                }
            }
            var roches = findEligibleSites(seed, ROCHE_CELL, 0x40C4E1L, x0, z0, 24.0, 0.22, false, rocheSiteFactory(seed));
            if (roches != null) {
                for (Site cand : roches) {
                    double dx = x - cand.cx, dz = z - cand.cz;
                    double cosA = Math.cos(cand.angle), sinA = Math.sin(cand.angle);
                    double u = (dx * cosA + dz * sinA) / cand.r;
                    double v = (-dx * sinA + dz * cosA) / (cand.r * cand.aspect);
                    if (u * u + v * v <= 1.25) return false;
                }
            }
        }
        if (p <= 0.64 && tSea >= 3.5) {
            var kopjes = findEligibleSites(seed, KOPJE_CELL, 0x4097E1L, x0, z0, 24.0, 0.24, false, kopjeSiteFactory(seed));
            if (kopjes != null) {
                for (Site cand : kopjes) {
                    double dx = x - cand.cx, dz = z - cand.cz;
                    double cosA = Math.cos(cand.angle), sinA = Math.sin(cand.angle);
                    double u = (dx * cosA + dz * sinA) / (cand.r * 1.15);
                    double v = (-dx * sinA + dz * cosA) / (cand.r * 0.88);
                    if (Math.hypot(u, v) <= 1.35) return false;
                }
            }
        }
        return true;
    }

    private static double bogPoolDist(long seed, Site pool, int x, int z) {
        double dx = x - pool.cx, dz = z - pool.cz;
        double cos = Math.cos(pool.angle), sin = Math.sin(pool.angle);
        double rx = (dx * cos + dz * sin) / pool.aspect;
        double rz = -dx * sin + dz * cos;
        long salt = seed ^ Double.doubleToLongBits(pool.cx) ^ (Double.doubleToLongBits(pool.cz) * 31L);
        return warpedDist(salt, rx, rz, 0.24);
    }

    private static boolean isWaterState(BlockState st) {
        return st.getFluidState().is(FluidTags.WATER);
    }

    private static boolean isDryLandClear(double x, double z, double hydroMargin) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        if (WaterFill.top(ix, iz) != WaterFill.NONE || WaterFill.lavaTop(ix, iz) != WaterFill.NONE) return false;
        if (!Double.isNaN(MacroHydro.waterLevel(x, z)) || !Double.isNaN(MacroHydro.lakeWaterLevel(x, z))
                || !Double.isNaN(MacroHydro.nearDryLakeLevel(x, z))) {
            return false;
        }
        if (MacroHydro.nearestRiverEdgeWithin(x, z, hydroMargin + 2.0, true) <= hydroMargin) return false;
        if (Drainage.creekSignedEdgeDistance(x, z) < hydroMargin - 6.0) return false;
        if (MacroErosion.hasPondWithin(x, z, Math.max(18.0, hydroMargin))) return false;
        if (MacroErosion.oxbowBiomeHint(x, z) != 0) return false;
        if (MacroTerrain.inActiveVolcanoCore(x, z, 28.0) || MacroTerrain.calderaAt(x, z) != null) return false;
        if (VolcanicLavaFlows.sample(MacroClimate.seed(), ix, iz) != null) return false;
        return MacroErosion.saltPlayaInfo(x, z) == null
            && MacroErosion.glacialCirqueInfo(x, z) == null
            && MacroErosion.glacialPiedmontInfo(x, z) == null
            && MacroErosion.piedmontSpringInfo(x, z) == null
            && !MacroErosion.hasKarstTarnWithin(x, z, Math.max(16.0, hydroMargin))
            && MacroErosion.karstSinkholeInfo(x, z) == null
            && MacroErosion.greatMarshInfo(x, z) == null;
    }

    private static int[] sampleRimElevation(double cx, double cz, double r) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int i = 0; i < 16; i++) {
            double ang = i * (Math.PI * 0.125);
            double rx = cx + r * Math.cos(ang), rz = cz + r * Math.sin(ang);
            double fh = MacroErosion.finalHeight(rx, rz);
            if (WaterFill.isSubmergedColumn((int) Math.floor(rx), (int) Math.floor(rz), fh)) {
                return new int[]{-9999, 9999};
            }
            int y = (int) Math.ceil(fh) - 1;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }
        return new int[]{minY, maxY};
    }

    private static void carveSealedBasinColumn(long seed, ChunkAccess chunk, BlockPos.MutableBlockPos bp, int x, int z,
                                               int y0, int bedY, int waterY,
                                               BlockState floorMain, BlockState floorAlt, BlockState water) {
        double bedN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06F10L, x, z, 12.0, 2, 0.5);
        BlockState bedSt = bedN < 0.58 ? floorMain : floorAlt;
        for (int y = bedY - 1; y <= bedY; y++) {
            chunk.setBlockState(bp.set(x, y, z), bedSt, false);
        }
        for (int y = bedY + 1; y <= waterY; y++) {
            chunk.setBlockState(bp.set(x, y, z), water, false);
        }
        for (int y = waterY + 1; y <= y0; y++) {
            chunk.setBlockState(bp.set(x, y, z), Blocks.AIR.defaultBlockState(), false);
        }
        if (y0 + 1 < chunk.getMaxBuildHeight()) {
            BlockState above = chunk.getBlockState(bp.set(x, y0 + 1, z));
            if (!above.isAir() && above.getFluidState().isEmpty()
                    && (above.is(Blocks.SNOW) || above.is(Blocks.SNOW_BLOCK) || above.is(Blocks.POWDER_SNOW)
                        || above.is(Blocks.MOSS_CARPET)
                        || above.is(com.wegener.block.WegenerBlocks.REINDEER_LICHEN.get())
                        || above.is(com.wegener.block.WegenerBlocks.ARCTIC_LICHEN.get())
                        || above.canBeReplaced())) {
                chunk.setBlockState(bp, Blocks.AIR.defaultBlockState(), false);
            }
        }
    }

    private static double warpedDist(long saltSeed, double dx, double dz, double warpAmp) {
        double d = Math.hypot(dx, dz);
        if (d < 1e-6) return 0.0;
        double theta = Math.atan2(dz, dx);
        double phi = (saltSeed & 0xFF) * 0.024;
        double warp = 1.0 + warpAmp * Math.cos(2.0 * theta + phi) + (warpAmp * 0.55) * Math.sin(3.0 * theta - phi * 1.3);
        warp = Math.min(1.18, Math.max(0.75, warp));
        return d / warp;
    }

    private static double approxSlope(int[][] floorH, int lx, int lz, int x, int z, int y0) {
        int xm = lx > 0 ? floorH[lz][lx - 1] : (int) Math.ceil(MacroErosion.finalHeight(x - 1, z)) - 1;
        int xp = lx < 15 ? floorH[lz][lx + 1] : (int) Math.ceil(MacroErosion.finalHeight(x + 1, z)) - 1;
        int zm = lz > 0 ? floorH[lz - 1][lx] : (int) Math.ceil(MacroErosion.finalHeight(x, z - 1)) - 1;
        int zp = lz < 15 ? floorH[lz + 1][lx] : (int) Math.ceil(MacroErosion.finalHeight(x, z + 1)) - 1;
        return Math.hypot(0.5 * (xp - xm), 0.5 * (zp - zm));
    }

    private static Block nurseLogForBiome(Holder<Biome> bh, double temp) {
        if (bh.is(K_BOREAL_BOG) || bh.is(K_REDWOOD_FOREST)
                || bh.is(Biomes.OLD_GROWTH_PINE_TAIGA) || bh.is(Biomes.OLD_GROWTH_SPRUCE_TAIGA)) {
            return Blocks.SPRUCE_LOG;
        }
        if (bh.is(Biomes.OLD_GROWTH_BIRCH_FOREST)) return Blocks.BIRCH_LOG;
        if (bh.is(Biomes.DARK_FOREST)) return Blocks.DARK_OAK_LOG;
        if (bh.is(Biomes.JUNGLE) || bh.is(Biomes.SPARSE_JUNGLE) || bh.is(Biomes.BAMBOO_JUNGLE)) return Blocks.JUNGLE_LOG;
        if (bh.is(Biomes.FOREST)) return temp < 8.0 ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG;
        return null;
    }

    private static boolean isNurseGround(BlockState st) {
        return st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.PODZOL) || st.is(Blocks.DIRT)
            || st.is(Blocks.COARSE_DIRT) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK)
            || st.is(WegenerBlocks.PEAT_BLOCK.get()) || st.is(Blocks.MUD);
    }

    private static double hash01(long seed, long x, long z, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L + x * 0xBF58476D1CE4E5B9L + z * 0x94D049BB133111EBL;
        h ^= h >>> 30;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 27;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
