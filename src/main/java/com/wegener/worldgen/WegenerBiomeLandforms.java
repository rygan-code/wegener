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
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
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
    private static final double BOG_POOL_CELL = 64.0;
    private static final int SITE_CACHE_MAX = 32_768;
    private static final Site NO_SITE = new Site(0, 0, 0, 0, 1, 0, 64, -1, 64);

    private static final ResourceKey<Biome> K_BOREAL_BOG =
        ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("wegener", "boreal_bog"));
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
        if (maxFloor >= 63) {
            paintBiomeSurfacesAndSwampHummocks(seed, chunk, x0, z0, bp, floorH, minFloor, waterTop, lava);
        }
        if (maxFloor >= 66) {
            applyKopjes(seed, chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
            applyGlacialLandforms(seed, chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava);
        }
        if (maxFloor >= 68) {
            applyCenotes(seed, chunk, x0, z0, bp, floorH, minFloor, waterTop, lava);
        }
    }

    /** 在 {@code applyBiomeDecoration} 末尾添加天然井藤蔓/睡莲、高湿老龄林倒木与北方酸沼石蕊地衣。 */
    public static void postDecoration(WorldGenLevel level, ChunkAccess chunk, BlockPos.MutableBlockPos bp) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX();
        int z0 = pos.getMinBlockZ();
        long seed = MacroClimate.seed();
        decorateCenotes(seed, chunk, x0, z0, bp);
        decorateNurseLogs(seed, level, chunk, x0, z0, bp);
        WegenerFloraClusterer.decorate(seed, chunk, x0, z0, bp);
        decorateBorealBog(seed, chunk, x0, z0, bp);
    }

    // ---------- 1. 新群系表层 + 泛洪沼泽丛生泥炭土丘 ----------

    private static void paintBiomeSurfacesAndSwampHummocks(long seed, ChunkAccess chunk, int x0, int z0,
                                                            BlockPos.MutableBlockPos bp, int[][] floorH, int minFloor,
                                                            int[][] waterTop, boolean[][] lava) {
        byte[][] qTag = new byte[4][4];
        int minBuildY = chunk.getMinBuildHeight();
        boolean hasBog = false, hasSteppe = false, hasRedwood = false, hasSwamp = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int sy = Math.max(minBuildY, floorH[qz << 2][qx << 2]);
                Holder<Biome> bh = chunk.getNoiseBiome((x0 >> 2) + qx, sy >> 2, (z0 >> 2) + qz);
                byte t = 0;
                if (bh.is(K_BOREAL_BOG)) { t = 1; hasBog = true; }
                else if (bh.is(K_TEMPERATE_STEPPE)) { t = 2; hasSteppe = true; }
                else if (bh.is(K_REDWOOD_FOREST)) { t = 3; hasRedwood = true; }
                else if (bh.is(Biomes.SWAMP) || bh.is(Biomes.MANGROVE_SWAMP)) { t = 4; hasSwamp = true; }
                qTag[qz][qx] = t;
            }
        }
        if (!hasBog && !hasSteppe && !hasRedwood && !hasSwamp) return;

        // 先扫描北方酸沼浅水池候选中心
        Site bogPool = hasBog ? findEligibleSite(seed, BOG_POOL_CELL, 0xB06901L, x0, z0, (cx, cz, rng) -> {
            if (rng > 0.48) return null;
            if (MacroClimate.classify(cx, cz) != ClimateZone.BOREAL_BOG) return null;
            if (!isDryLandClear(cx, cz, 16.0)) return null;
            double r = 3.0 + 1.8 * hash01(seed, (int) cx, (int) cz, 0xB06911L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * r + 2.0);
            if (rim[0] < 64 || rim[0] > 88 || rim[1] - rim[0] > 1) return null;
            return new Site(cx, cz, r, 0.0, 2.0, 0.0, rim[0], rim[0] - 1, Math.max(62, rim[0] - 3));
        }) : null;

        BlockState peat = WegenerBlocks.PEAT_BLOCK.get().defaultBlockState();
        BlockState mud = Blocks.MUD.defaultBlockState();
        BlockState mudRoots = Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState();
        BlockState moss = Blocks.MOSS_BLOCK.defaultBlockState();
        BlockState podzol = Blocks.PODZOL.defaultBlockState();
        BlockState coarseDirt = Blocks.COARSE_DIRT.defaultBlockState();
        BlockState rootedDirt = Blocks.ROOTED_DIRT.defaultBlockState();
        BlockState packedMud = Blocks.PACKED_MUD.defaultBlockState();
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = floorH[lz][lx];
                int wTop = lava[lz][lx] ? WaterFill.NONE : waterTop[lz][lx];
                byte tag = qTag[lz >> 2][lx >> 2];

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
                                double topRoll = hash01(seed, x, z, 0x5A9902L);
                                BlockState crown = topRoll < 0.45 ? moss : (topRoll < 0.78 ? peat : grass);
                                chunk.setBlockState(bp.set(x, wTop + 1, z), crown, false);
                                floorH[lz][lx] = wTop + 1;
                            }
                        } else if (wTop == WaterFill.NONE && y0 >= 62 && y0 <= 67
                                && !lava[lz][lx]
                                && approxSlope(floorH, lx, lz, x, z, y0) <= 0.45) {
                            double hNoise = Relief.fbmPublic(seed ^ 0x5A9901L, x, z, 9.5, 2, 0.5);
                            if (hNoise > 0.36) {
                                chunk.setBlockState(bp.set(x, y0, z), hNoise > 0.48 ? mudRoots : mud, false);
                                double topRoll = hash01(seed, x, z, 0x5A9902L);
                                BlockState crown = topRoll < 0.45 ? moss : (topRoll < 0.78 ? peat : grass);
                                chunk.setBlockState(bp.set(x, y0 + 1, z), crown, false);
                                floorH[lz][lx] = y0 + 1;
                            }
                        }
                    }
                    continue;
                }

                if (y0 < 63 || waterTop[lz][lx] != WaterFill.NONE) continue;
                bp.set(x, y0, z);
                BlockState cur = chunk.getBlockState(bp);
                if (cur.isAir() || !cur.getFluidState().isEmpty()) continue;

                // (b) 北方酸沼（mud + peat + moss + podzol + grass + roots + 凹沉池塘）
                if (tag == 1 && y0 <= 96) {
                    if (bogPool != null) {
                        double d = warpedDist(seed ^ 0xB06922L, x - bogPool.cx, z - bogPool.cz, 0.22);
                        if (d <= bogPool.r) {
                            carveSealedBasinColumn(chunk, bp, x, z, y0, bogPool.bedY, bogPool.waterY, mud, peat, water);
                            floorH[lz][lx] = bogPool.bedY;
                            continue;
                        } else if (d <= bogPool.r + 1.5) {
                            for (int y = bogPool.bedY - 1; y <= Math.min(y0, bogPool.waterY); y++) {
                                bp.set(x, y, z);
                                if (chunk.getBlockState(bp).isAir() || !chunk.getBlockState(bp).getFluidState().isEmpty()) {
                                    chunk.setBlockState(bp, (y & 1) == 0 ? peat : mud, false);
                                }
                            }
                            chunk.setBlockState(bp.set(x, y0, z), hash01(seed, x, z, 0xB06923L) < 0.6 ? peat : moss, false);
                            continue;
                        }
                    }
                    double slope = approxSlope(floorH, lx, lz, x, z, y0);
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
                } else if (tag == 2 && y0 <= 128) {
                    // (c) 温带干草原风成黄土/板结泥土斑块
                    double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x57E901L, x, z, 24.0, 2, 0.5);
                    double slope = approxSlope(floorH, lx, lz, x, z, y0);
                    if (slope > 0.75 && n > 0.58) {
                        chunk.setBlockState(bp.set(x, y0, z), packedMud, false);
                    } else if (n > 0.72) {
                        chunk.setBlockState(bp.set(x, y0, z), coarseDirt, false);
                    }
                } else if (tag == 3 && y0 <= 125) {
                    // (d) 海岸红木林腐殖土与苔藓地被
                    double slope = approxSlope(floorH, lx, lz, x, z, y0);
                    if (slope > 1.15) continue;
                    double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4ED501L, x, z, 17.0, 2, 0.5);
                    BlockState surf = n < 0.52 ? podzol : (n < 0.72 ? moss : (n < 0.86 ? rootedDirt : coarseDirt));
                    if (cur.is(Blocks.GRASS_BLOCK) || cur.is(Blocks.DIRT) || cur.is(Blocks.PODZOL)) {
                        chunk.setBlockState(bp.set(x, y0, z), surf, false);
                    }
                    if (n > 0.89 && cur.is(Blocks.STONE)) {
                        chunk.setBlockState(bp.set(x, y0, z), mossyCobble, false);
                    }
                }
            }
        }
    }

    // ---------- 2. 花岗岩岛山 / 风化岩突（BASEMENT >= 0.45） ----------

    private static void applyKopjes(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                    int[][] floorH, int minFloor, int maxFloor,
                                    int[][] waterTop, boolean[][] lava) {
        if (maxFloor > 160 || minFloor < 64) return;
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        double tMid = MacroClimate.temperature(x0 + 8.0, z0 + 8.0);
        if (pMid > 0.62 || tMid < 2.0) return;
        Site site = findEligibleSite(seed, KOPJE_CELL, 0x4097E1L, x0, z0, (cx, cz, rng) -> {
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
        });
        if (site == null) return;

        double cosA = Math.cos(site.angle), sinA = Math.sin(site.angle);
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
                if (y0 < 64 || (!lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE)) continue;
                double dx = x - site.cx, dz = z - site.cz;
                double u = (dx * cosA + dz * sinA) / (site.r * 1.15);
                double v = (-dx * sinA + dz * cosA) / (site.r * 0.88);
                double dNorm = Math.hypot(u, v) + 0.14 * Relief.fbmPublic(seed ^ 0x4097F1L, x, z, 8.0, 2, 0.5);
                if (dNorm > 1.32) continue;

                if (dNorm <= 1.0) {
                    // 平缓浑圆花岗岩穹顶，无 1×1 细柱
                    double profile = Math.pow(Math.max(0.0, 1.0 - dNorm * dNorm), 0.72);
                    int targetY = Math.min(site.baseY + (int) Math.round(site.height * profile), y0 + 8);
                    if (targetY > y0) {
                        for (int y = y0; y <= targetY; y++) {
                            double jn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4097F2L, x + y * 0.25, z - y * 0.25, 11.0, 2, 0.5);
                            BlockState blk = jn < 0.45 ? granite : (jn < 0.78 ? stone : andesite);
                            if (y == targetY && dNorm > 0.78 && hash01(seed, x, z, 0x4097F3L) < 0.35) {
                                blk = mossyCobble;
                            }
                            chunk.setBlockState(bp.set(x, y, z), blk, false);
                        }
                        floorH[lz][lx] = targetY;
                    }
                } else {
                    // 掩埋式基脚砾石与风化碎屑裙边
                    double roll = hash01(seed, x, z, 0x4097F4L);
                    chunk.setBlockState(bp.set(x, y0, z), roll < 0.45 ? coarseDirt : mossyCobble, false);
                }
            }
        }
    }

    // ---------- 3. 热带喀斯特天然井 / 天坑（CARBONATE >= 0.40, T >= 18, P >= 0.50） ----------

    private static void applyCenotes(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                     int[][] floorH, int minFloor, int[][] waterTop, boolean[][] lava) {
        if (minFloor < 65) return;
        double tMid = MacroClimate.temperature(x0 + 8.0, z0 + 8.0);
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        if (tMid < 16.0 || pMid < 0.45) return;
        Site site = findEligibleSite(seed, CENOTE_CELL, 0xCE907EL, x0, z0, (cx, cz, rng) -> {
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
        });
        if (site == null) return;

        BlockState calcite = Blocks.CALCITE.defaultBlockState();
        BlockState drip = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState moss = Blocks.MOSS_BLOCK.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int y0 = floorH[lz][lx];
                if (y0 < site.bedY || (!lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE)) continue;
                double d = warpedDist(seed ^ 0xCE9080L, x - site.cx, z - site.cz, 0.20);
                if (d > site.r + 3.0) continue;

                if (d <= site.r) {
                    // 完整洞井深潭：底部双层石灰岩封底防漏水，井壁钙化/滴水石，水体严控 <= waterY (= minRimY - 3)
                    int localBed = (int) Math.round(site.bedY + 2.0 * (d / site.r) * (d / site.r));
                    localBed = Math.min(localBed, site.waterY - 2);
                    for (int y = localBed - 2; y <= localBed; y++) {
                        double ln = hash01(seed, x, y ^ z, 0xCE9081L);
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
                } else {
                    // 紧实灰岩井壁圈与微悬挑井缘（严禁悬空孤块）
                    for (int y = site.bedY - 2; y <= Math.min(y0, site.waterY + 1); y++) {
                        bp.set(x, y, z);
                        BlockState cur = chunk.getBlockState(bp);
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(bp, (y & 1) == 0 ? calcite : stone, false);
                        }
                    }
                    if (d <= site.r + 1.8) {
                        double rRoll = hash01(seed, x, z, 0xCE9082L);
                        chunk.setBlockState(bp.set(x, y0, z), rRoll < 0.45 ? calcite : (rRoll < 0.78 ? mossyCobble : moss), false);
                    }
                }
            }
        }
    }

    // ---------- 4. 第四纪冰蚀壶穴湖与羊背石 / 漂砾（T ∈ [-4, 8]） ----------

    private static void applyGlacialLandforms(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp,
                                              int[][] floorH, int minFloor, int maxFloor,
                                              int[][] waterTop, boolean[][] lava) {
        if (maxFloor > 136 || minFloor < 64) return;
        double tMid = MacroClimate.temperature(x0 + 8.0, z0 + 8.0);
        if (tMid < -5.5 || tMid > 9.5) return;

        // (a) 冰水沉积平原壶穴湖（Kettle Potholes）
        Site kettle = findEligibleSite(seed, KETTLE_CELL, 0x9E771EL, x0, z0, (cx, cz, rng) -> {
            if (rng > 0.24) return null;
            double t = MacroClimate.temperature(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            if (t < -4.0 || t > 8.0 || p < 0.25) return null;
            if (!isDryLandClear(cx, cz, 22.0)) return null;
            double rad = 3.8 + 2.2 * hash01(seed, (int) cx, (int) cz, 0x9E7711L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 66 || rim[0] > 128 || rim[1] - rim[0] > 2) return null;
            int waterY = rim[0] - 1;
            int bedY = Math.max(60, waterY - 3);
            return new Site(cx, cz, rad, 3.0, 1.0, 0.0, rim[0], waterY, bedY);
        });

        // (b) 基底露岩羊背石与漂砾（Roche Moutonnée，BASEMENT >= 0.35）
        Site roche = findEligibleSite(seed, ROCHE_CELL, 0x40C4E1L, x0, z0, (cx, cz, rng) -> {
            if (rng > 0.22) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.BASEMENT] < 0.35 || g[Geology.VOLC] >= 0.30) return null;
            double t = MacroClimate.temperature(cx, cz);
            if (t < -4.0 || t > 8.0) return null;
            if (!isDryLandClear(cx, cz, 22.0)) return null;
            int[] rim = sampleRimElevation(cx, cz, 7.0);
            if (rim[0] < 66 || rim[0] > 128 || rim[1] - rim[0] > 3) return null;
            double len = 6.5 + 2.5 * hash01(seed, (int) cx, (int) cz, 0x40C4E2L);
            double h = 2.6 + 1.4 * hash01(seed, (int) cx, (int) cz, 0x40C4E3L);
            double angle = hash01(seed, (int) cx, (int) cz, 0x40C4E4L) * Math.PI * 2.0;
            return new Site(cx, cz, len, h, 0.55, angle, rim[0], -1, rim[0]);
        });
        if (kettle == null && roche == null) return;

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
                if (y0 < 64 || (!lava[lz][lx] && waterTop[lz][lx] != WaterFill.NONE)) continue;

                if (kettle != null) {
                    double d = warpedDist(seed ^ 0x9E7722L, x - kettle.cx, z - kettle.cz, 0.16);
                    if (d <= kettle.r) {
                        int bY = (int) Math.round(kettle.bedY + 1.6 * (d / kettle.r) * (d / kettle.r));
                        bY = Math.min(bY, kettle.waterY - 1);
                        carveSealedBasinColumn(chunk, bp, x, z, y0, bY, kettle.waterY, mud, clay, water);
                        floorH[lz][lx] = bY;
                        continue;
                    } else if (d <= kettle.r + 1.6) {
                        for (int y = kettle.bedY - 1; y <= Math.min(y0, kettle.waterY); y++) {
                            bp.set(x, y, z);
                            if (chunk.getBlockState(bp).isAir() || !chunk.getBlockState(bp).getFluidState().isEmpty()) {
                                chunk.setBlockState(bp, clay, false);
                            }
                        }
                        chunk.setBlockState(bp.set(x, y0, z), hash01(seed, x, z, 0x9E7731L) < 0.5 ? gravel : mud, false);
                    }
                }

                if (roche != null) {
                    double cosA = Math.cos(roche.angle), sinA = Math.sin(roche.angle);
                    double dx = x - roche.cx, dz = z - roche.cz;
                    double u = (dx * cosA + dz * sinA) / roche.r;       // 沿冰流方向 [-1, 1]
                    double v = (-dx * sinA + dz * cosA) / (roche.r * roche.aspect);
                    if (Math.abs(u) <= 1.0 && Math.abs(v) <= 1.0) {
                        double latEnv = Math.max(0.0, 1.0 - v * v);
                        // 迎冰坡平缓磨光（u < 0.25）、背冰坡陡峭拔蚀（u > 0.25）
                        double longEnv = u < 0.25
                            ? Math.max(0.0, Math.cos(((u - 0.25) / 1.25) * (Math.PI * 0.5)))
                            : Math.max(0.0, 1.0 - Math.pow((u - 0.25) / 0.75, 1.6));
                        int lift = (int) Math.round(roche.height * latEnv * longEnv);
                        int targetY = Math.min(roche.baseY + lift, y0 + 5);
                        if (targetY > y0) {
                            for (int y = y0; y <= targetY; y++) {
                                double rn = hash01(seed, x, y ^ z, 0x40C4F1L);
                                BlockState blk = rn < 0.45 ? stone : (rn < 0.80 ? andesite : diorite);
                                chunk.setBlockState(bp.set(x, y, z), blk, false);
                            }
                            floorH[lz][lx] = targetY;
                        } else if (latEnv * longEnv > 0.05 && hash01(seed, x, z, 0x40C4F2L) < 0.45) {
                            chunk.setBlockState(bp.set(x, y0, z), mossyCobble, false);
                        }
                    }
                }
            }
        }
    }

    // ---------- 5. 装饰阶段：天然井藤蔓/睡莲 & 湿润老龄林倒木 ----------

    private static void decorateCenotes(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        double tMid = MacroClimate.temperature(x0 + 8.0, z0 + 8.0);
        double pMid = MacroClimate.precipitation(x0 + 8.0, z0 + 8.0);
        if (tMid < 16.0 || pMid < 0.45) return;
        Site site = findEligibleSite(seed, CENOTE_CELL, 0xCE907EL, x0, z0, (cx, cz, rng) -> {
            if (rng > 0.30) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.CARBONATE] < 0.40 || g[Geology.VOLC] >= 0.25) return null;
            if (MacroClimate.temperature(cx, cz) < 18.0 || MacroClimate.precipitation(cx, cz) < 0.50) return null;
            if (!isDryLandClear(cx, cz, 28.0)) return null;
            double rad = 6.2 + 2.8 * hash01(seed, (int) cx, (int) cz, 0xCE9071L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 72 || rim[0] > 140 || rim[1] - rim[0] > 4) return null;
            return new Site(cx, cz, rad, 10.0, 1.0, 0.0, rim[0], rim[0] - 3, Math.max(58, rim[0] - 12));
        });
        if (site == null) return;

        Direction[] cardinals = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        for (int lz = 1; lz <= 14; lz++) {
            int z = z0 + lz;
            for (int lx = 1; lx <= 14; lx++) {
                int x = x0 + lx;
                double d = warpedDist(seed ^ 0xCE9080L, x - site.cx, z - site.cz, 0.20);
                if (d > site.r + 0.5) continue;

                // 睡莲点缀水潭
                if (d < site.r - 1.2 && hash01(seed, x, z, 0xCE9091L) < 0.14) {
                    if (chunk.getBlockState(bp.set(x, site.waterY, z)).is(Blocks.WATER)
                            && chunk.getBlockState(bp.set(x, site.waterY + 1, z)).isAir()) {
                        chunk.setBlockState(bp, Blocks.LILY_PAD.defaultBlockState(), false);
                    }
                }

                // 贴近井壁的藤蔓向下垂挂 2–4 格（严格依附邻接实体方块）
                if (d >= site.r - 2.0 && hash01(seed, x, z, 0xCE9092L) < 0.30) {
                    int topY = Math.min(site.baseY, site.waterY + 4);
                    for (Direction dir : cardinals) {
                        BlockState adj = chunk.getBlockState(bp.set(x + dir.getStepX(), topY, z + dir.getStepZ()));
                        if (!adj.blocksMotion()) continue;
                        BlockState vineSt = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(dir), true);
                        int vLen = 2 + (int) (3 * hash01(seed, x, z, 0xCE9093L));
                        for (int dy = 0; dy < vLen; dy++) {
                            int y = topY - dy;
                            if (y <= site.waterY + 1) break;
                            if (chunk.getBlockState(bp.set(x, y, z)).isAir()
                                    && chunk.getBlockState(bp.set(x + dir.getStepX(), y, z + dir.getStepZ())).blocksMotion()) {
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
        if (MacroClimate.precipitation(x0 + 8.0, z0 + 8.0) < 0.55) return;
        int cx = x0 >> 4, cz = z0 >> 4;
        if (hash01(seed, cx, cz, 0x905E71L) >= 0.36) return;

        int yMid = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 8, 8);
        Holder<Biome> bhMid = chunk.getNoiseBiome((x0 >> 2) + 2, Math.max(chunk.getMinBuildHeight(), yMid) >> 2, (z0 >> 2) + 2);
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
        if (y0 < 64 || y0 > 125) return;

        // 全长严格同一水平面 + 非水非树阻挡验证，保证 100% 接地不悬空
        for (int k = 0; k < len; k++) {
            int lx = sx + k * dx, lz = sz + k * dz;
            int wx = x0 + lx, wz = z0 + lz;
            if (WaterFill.top(wx, wz) != WaterFill.NONE) return;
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
            if (decoRoll < 0.62) {
                chunk.setBlockState(bp.set(wx, y0 + 2, wz), Blocks.MOSS_CARPET.defaultBlockState(), false);
            } else if (decoRoll < 0.78) {
                chunk.setBlockState(bp.set(wx, y0 + 2, wz),
                    (decoRoll < 0.70 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState(), false);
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

    private static void decorateBorealBog(long seed, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos bp) {
        int yMid = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 8, 8);
        Holder<Biome> bhMid = chunk.getNoiseBiome((x0 >> 2) + 2, Math.max(chunk.getMinBuildHeight(), yMid) >> 2, (z0 >> 2) + 2);
        if (!bhMid.is(K_BOREAL_BOG)) return;
        BlockState peat = WegenerBlocks.PEAT_BLOCK.get().defaultBlockState();
        BlockState lichen = WegenerBlocks.REINDEER_LICHEN.get().defaultBlockState();
        BlockState mossCarpet = Blocks.MOSS_CARPET.defaultBlockState();
        for (int lz = 1; lz <= 14; lz++) {
            int z = z0 + lz;
            for (int lx = 1; lx <= 14; lx++) {
                int x = x0 + lx;
                int y0 = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                if (y0 < 61 || y0 > 96 || WaterFill.top(x, z) != WaterFill.NONE) continue;
                BlockState floor = chunk.getBlockState(bp.set(x, y0, z));
                if (y0 >= 63 && (floor.is(peat.getBlock()) || floor.is(Blocks.PODZOL) || floor.is(Blocks.MOSS_BLOCK))) {
                    double roll = hash01(seed, x, z, 0xB0631CL);
                    if (roll < 0.10 && chunk.getBlockState(bp.set(x, y0 + 1, z)).isAir()) {
                        chunk.setBlockState(bp.set(x, y0 + 1, z), (roll < 0.06 ? mossCarpet : lichen), false);
                    }
                } else if (hash01(seed, x, z, 0xB0632DL) < 0.16 && chunk.getBlockState(bp.set(x, y0 + 1, z)).is(Blocks.WATER)) {
                    for (int wy = y0 + 1; wy <= y0 + 3; wy++) {
                        if (chunk.getBlockState(bp.set(x, wy, z)).is(Blocks.WATER)
                                && chunk.getBlockState(bp.set(x, wy + 1, z)).isAir()) {
                            chunk.setBlockState(bp.set(x, wy + 1, z), Blocks.LILY_PAD.defaultBlockState(), false);
                            break;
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

    private static Site findEligibleSite(long seed, double cellSize, long salt, int x0, int z0, SiteFactory factory) {
        State st = stateFor(seed);
        int gx0 = Math.floorDiv(x0 - 16, (int) cellSize);
        int gx1 = Math.floorDiv(x0 + 31, (int) cellSize);
        int gz0 = Math.floorDiv(z0 - 16, (int) cellSize);
        int gz1 = Math.floorDiv(z0 + 31, (int) cellSize);
        double midX = x0 + 8.0, midZ = z0 + 8.0;
        Site best = null;
        double bestDist2 = Double.POSITIVE_INFINITY;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                double rng = hash01(seed, gx, gz, salt);
                double jx = 0.22 + 0.56 * hash01(seed, gx, gz, salt + 1);
                double jz = 0.22 + 0.56 * hash01(seed, gx, gz, salt + 2);
                double cx = (gx + jx) * cellSize;
                double cz = (gz + jz) * cellSize;
                double d2 = (cx - midX) * (cx - midX) + (cz - midZ) * (cz - midZ);
                if (d2 > 64.0 * 64.0 || d2 >= bestDist2) continue;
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
                    best = candidate;
                    bestDist2 = d2;
                }
            }
        }
        return best;
    }

    private static boolean isDryLandClear(double x, double z, double hydroMargin) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        if (WaterFill.top(ix, iz) != WaterFill.NONE || WaterFill.lavaTop(ix, iz) != WaterFill.NONE) return false;
        if (!Double.isNaN(MacroHydro.waterLevel(x, z)) || !Double.isNaN(MacroHydro.lakeWaterLevel(x, z))
                || !Double.isNaN(MacroHydro.nearDryLakeLevel(x, z))) {
            return false;
        }
        if (MacroHydro.riverEdgeDistance(x, z) <= hydroMargin) return false;
        if (Drainage.creekSignedEdgeDistance(x, z) < hydroMargin - 6.0) return false;
        if (MacroTerrain.inActiveVolcanoCore(x, z, 28.0)) return false;
        return MacroErosion.saltPlayaInfo(x, z) == null && MacroErosion.glacialCirqueInfo(x, z) == null;
    }

    private static int[] sampleRimElevation(double cx, double cz, double r) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int i = 0; i < 16; i++) {
            double ang = i * (Math.PI * 0.125);
            int y = (int) Math.floor(MacroErosion.finalHeight(cx + r * Math.cos(ang), cz + r * Math.sin(ang)));
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }
        return new int[]{minY, maxY};
    }

    private static void carveSealedBasinColumn(ChunkAccess chunk, BlockPos.MutableBlockPos bp, int x, int z,
                                               int y0, int bedY, int waterY,
                                               BlockState floorMain, BlockState floorAlt, BlockState water) {
        for (int y = bedY - 1; y <= bedY; y++) {
            chunk.setBlockState(bp.set(x, y, z), ((x ^ z ^ y) & 1) == 0 ? floorMain : floorAlt, false);
        }
        for (int y = bedY + 1; y <= waterY; y++) {
            chunk.setBlockState(bp.set(x, y, z), water, false);
        }
        for (int y = waterY + 1; y <= y0; y++) {
            chunk.setBlockState(bp.set(x, y, z), Blocks.AIR.defaultBlockState(), false);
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
        int xm = lx > 0 ? floorH[lz][lx - 1] : y0;
        int xp = lx < 15 ? floorH[lz][lx + 1] : y0;
        int zm = lz > 0 ? floorH[lz - 1][lx] : y0;
        int zp = lz < 15 ? floorH[lz + 1][lx] : y0;
        return Math.hypot(0.5 * (xp - xm), 0.5 * (zp - zm));
    }

    private static Block nurseLogForBiome(Holder<Biome> bh, double temp) {
        if (bh.is(K_REDWOOD_FOREST) || bh.is(Biomes.OLD_GROWTH_PINE_TAIGA) || bh.is(Biomes.OLD_GROWTH_SPRUCE_TAIGA)) {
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
            || st.is(Blocks.COARSE_DIRT) || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MOSS_BLOCK);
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
