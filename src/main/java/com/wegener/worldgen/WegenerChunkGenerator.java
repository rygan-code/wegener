package com.wegener.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;

/**
 * 魏格纳主世界区块生成器（{@code wegener:wegener_noise}）：
 * <ul>
 *   <li><b>NOISE</b>：无结构微调（非 beardifier）区块通过 {@link #tryFastFillFromNoise} 单遍直写基岩底板、深层构造围岩岩性
 *       （{@link com.wegener.terrain.Geology#subsurfaceRockIdCol}）与海面/内陆海下盆地水体，跳过原版 576 格 {@code NoiseChunk}；</li>
 *   <li><b>SURFACE</b>：非 beardifier 区块直接运行基于 {@link SurfaceMaterialResolver} 与 {@link ChunkAnalyticsCache}
 *       的快速基础表层 + 分组地貌涂装（陡坡露岩、风化剖面、恶地/高山/桌山/海岸/冻原/热泉/钙华/冰川与河湖灌水），仅表层薄壳补涂围岩；
 *       结构 beardifier 区块保留原版 {@code super.buildSurface} + {@code overworld.json} 与全深度 {@code paintSubsurfaceLithology} 兜底；</li>
 *   <li><b>CARVERS / FEATURES</b>：地质 3D 洞穴与海岸海蚀洞雕刻、两阶段增量河湖垫岸护堤（{@code raiseBanks}）及统一后置生态装饰。</li>
 * </ul>
 */
public final class WegenerChunkGenerator extends NoiseBasedChunkGenerator {

    /** 表层阶段仅在本维度激活期间通过 Mixin 抑制原版 eroded_badlands 随机陶土竖柱。 */
    public static final ThreadLocal<Boolean> SUPPRESS_ERODED_PILLARS = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static final MapCodec<WegenerChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
        instance -> instance.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(g -> g.biomeSource),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(g -> g.settings)
        ).apply(instance, instance.stable(WegenerChunkGenerator::new))
    );

    private final Holder<NoiseGeneratorSettings> settings;

    public WegenerChunkGenerator(BiomeSource biomeSource, Holder<NoiseGeneratorSettings> settings) {
        super(biomeSource, settings);
        this.settings = settings;
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    public Holder<NoiseGeneratorSettings> settings() {
        return this.settings;
    }

    /**
     * 全面停用原版地表/地下雕刻器（cave / cave_extra_underground / canyon），
     * 改由 {@link DeepCaverns} 在 {@link net.minecraft.world.level.levelgen.GenerationStep.Carving#AIR} 阶段统一生成地质洞穴、喀斯特暗河与封闭含水层。
     */
    @Override
    public net.minecraft.world.level.biome.BiomeGenerationSettings getBiomeGenerationSettings(
            Holder<net.minecraft.world.level.biome.Biome> biome) {
        return NO_CARVERS.computeIfAbsent(biome, b -> {
            var base = super.getBiomeGenerationSettings(b);
            return new net.minecraft.world.level.biome.BiomeGenerationSettings(java.util.Map.of(), base.features());
        });
    }

    private final java.util.concurrent.ConcurrentHashMap<Holder<net.minecraft.world.level.biome.Biome>,
        net.minecraft.world.level.biome.BiomeGenerationSettings> NO_CARVERS = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public void applyCarvers(net.minecraft.server.level.WorldGenRegion level, long seed, RandomState random,
                             net.minecraft.world.level.biome.BiomeManager biomeManager,
                             net.minecraft.world.level.StructureManager structureManager,
                             net.minecraft.world.level.chunk.ChunkAccess chunk,
                             net.minecraft.world.level.levelgen.GenerationStep.Carving step) {
        if (step == net.minecraft.world.level.levelgen.GenerationStep.Carving.AIR) {
            int[] surfFloor = DeepCaverns.carve(level, seed, chunk);
            DeepCaverns.carveAncientCityCaverns(level, seed, structureManager, chunk);
            CoastalCarver.carve(seed, chunk, surfFloor);
        }
    }

    private static boolean isPureMacroSettings(NoiseGeneratorSettings s) {
        if (s.isAquifersEnabled() || s.oreVeinsEnabled()) return false;
        var df = s.noiseRouter().finalDensity();
        while (df instanceof net.minecraft.world.level.levelgen.DensityFunctions.HolderHolder hh) {
            df = hh.function().value();
        }
        return df instanceof com.wegener.terrain.macro.WegenerMacroDensity;
    }

    @Override
    public int getBaseHeight(int x, int z, net.minecraft.world.level.levelgen.Heightmap.Types type,
                             net.minecraft.world.level.LevelHeightAccessor level, RandomState randomState) {
        NoiseGeneratorSettings s = this.settings.value();
        if (!isPureMacroSettings(s)) {
            return super.getBaseHeight(x, z, type, level, randomState);
        }
        var ns = s.noiseSettings().clampToHeightAccessor(level);
        int cellH = ns.getCellHeight();
        int cellCountY = net.minecraft.util.Mth.floorDiv(ns.height(), cellH);
        if (cellCountY <= 0) {
            return level.getMinBuildHeight();
        }
        int cellMinY = net.minecraft.util.Mth.floorDiv(ns.minY(), cellH);
        int botY = cellMinY * cellH;
        int topY = (cellMinY + cellCountY) * cellH - 1;
        double h = ChunkAnalyticsCache.fhAt(x, z);
        int solidTop = Math.min(topY, (int) Math.ceil(h) - 1);
        var pred = type.isOpaque();
        int seaLevel = s.seaLevel();

        int baseWaterTop = WaterFill.columnSeaOrInlandTop(x, z, h, seaLevel);
        int waterTop = baseWaterTop != WaterFill.NONE ? Math.min(topY, baseWaterTop) : Integer.MIN_VALUE;
        int waterBot = Math.max(botY, solidTop + 1);
        if (waterTop >= waterBot && pred.test(s.defaultFluid())) {
            return waterTop + 1;
        }
        if (solidTop >= botY && pred.test(s.defaultBlock())) {
            return solidTop + 1;
        }
        return level.getMinBuildHeight();
    }

    @Override
    public net.minecraft.world.level.NoiseColumn getBaseColumn(int x, int z,
                                                               net.minecraft.world.level.LevelHeightAccessor level,
                                                               RandomState randomState) {
        NoiseGeneratorSettings s = this.settings.value();
        if (!isPureMacroSettings(s)) {
            return super.getBaseColumn(x, z, level, randomState);
        }
        var ns = s.noiseSettings().clampToHeightAccessor(level);
        int cellH = ns.getCellHeight();
        int minY = ns.minY();
        int cellCountY = net.minecraft.util.Mth.floorDiv(ns.height(), cellH);
        if (cellCountY <= 0) {
            return new net.minecraft.world.level.NoiseColumn(minY, new net.minecraft.world.level.block.state.BlockState[0]);
        }
        int cellMinY = net.minecraft.util.Mth.floorDiv(minY, cellH);
        int botY = cellMinY * cellH;
        int topY = (cellMinY + cellCountY) * cellH - 1;
        var states = new net.minecraft.world.level.block.state.BlockState[ns.height()];
        java.util.Arrays.fill(states, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());

        double h = ChunkAnalyticsCache.fhAt(x, z);
        int solidTop = Math.min(topY, (int) Math.ceil(h) - 1);
        int seaLevel = s.seaLevel();

        if (solidTop >= botY) {
            int sStart = Math.max(0, botY - minY);
            int sEnd = Math.min(states.length, solidTop - minY + 1);
            if (sEnd > sStart) {
                java.util.Arrays.fill(states, sStart, sEnd, s.defaultBlock());
            }
        }
        int baseWaterTop = WaterFill.columnSeaOrInlandTop(x, z, h, seaLevel);
        int waterBot = Math.max(botY, solidTop + 1);
        int waterTop = baseWaterTop != WaterFill.NONE ? Math.min(topY, baseWaterTop) : Integer.MIN_VALUE;
        if (waterTop >= waterBot) {
            int wStart = Math.max(0, waterBot - minY);
            int wEnd = Math.min(states.length, waterTop - minY + 1);
            if (wEnd > wStart) {
                java.util.Arrays.fill(states, wStart, wEnd, s.defaultFluid());
            }
        }
        return new net.minecraft.world.level.NoiseColumn(minY, states);
    }

    /**
     * 由 {@link com.wegener.mixin.NoiseBasedChunkGeneratorMixin} 在 {@code NoiseBasedChunkGenerator#fillFromNoise}
     * 入口调用；不在本类直接覆写 {@code fillFromNoise}，以保持与 DH Turbo {@code TerrainCheck} 兼容
     * （其反射检测子类是否声明 {@code fillFromNoise}，而本快路径与 {@code WegenerMacroDensity} 逐格完全等价）。
     */
    public java.util.concurrent.CompletableFuture<net.minecraft.world.level.chunk.ChunkAccess> tryFastFillFromNoise(
            net.minecraft.world.level.levelgen.blending.Blender blender,
            RandomState randomState,
            net.minecraft.world.level.StructureManager structureManager,
            net.minecraft.world.level.chunk.ChunkAccess chunk) {
        NoiseGeneratorSettings s = this.settings.value();
        if (blender != net.minecraft.world.level.levelgen.blending.Blender.empty() || !isPureMacroSettings(s)) {
            return null;
        }
        var ns = s.noiseSettings().clampToHeightAccessor(chunk.getHeightAccessorForGeneration());
        int cellH = ns.getCellHeight();
        int cellMinY = net.minecraft.util.Mth.floorDiv(ns.minY(), cellH);
        int cellCountY = net.minecraft.util.Mth.floorDiv(ns.height(), cellH);
        if (cellCountY <= 0) {
            return java.util.concurrent.CompletableFuture.completedFuture(chunk);
        }
        var beardifier = net.minecraft.world.level.levelgen.Beardifier.forStructuresInChunk(structureManager, chunk.getPos());
        var acc = (com.wegener.mixin.BeardifierAccessor) (Object) beardifier;
        if (acc.wegener$getPieceIterator().hasNext() || acc.wegener$getJunctionIterator().hasNext()) {
            return null;
        }
        return java.util.concurrent.CompletableFuture.supplyAsync(
            net.minecraft.Util.wrapThreadWithTaskName("wgen_fill_noise",
                () -> fastFillFromNoise(chunk, s, cellMinY * cellH, (cellMinY + cellCountY) * cellH - 1)),
            net.minecraft.Util.backgroundExecutor()
        );
    }

    private static final int SURFACE_SKIN_DEPTH = 6;

    private static net.minecraft.world.level.chunk.ChunkAccess fastFillFromNoise(
            net.minecraft.world.level.chunk.ChunkAccess chunk,
            NoiseGeneratorSettings settings,
            int botY, int topY) {
        var oceanFloor = chunk.getOrCreateHeightmapUnprimed(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG);
        var worldSurface = chunk.getOrCreateHeightmapUnprimed(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG);
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        int seaLevel = settings.seaLevel();
        var defaultBlock = settings.defaultBlock();
        var defaultFluid = settings.defaultFluid();
        var bedrockSt = net.minecraft.world.level.block.Blocks.BEDROCK.defaultBlockState();
        var deepslateSt = SUBSURFACE_STATES[com.wegener.terrain.Geology.ROCK_DEEPSLATE];

        ChunkAnalyticsCache.ChunkAnalytics analytics = ChunkAnalyticsCache.get(pos.x, pos.z);
        double[] fhArr = analytics.fh;
        int[] cachedBaseWater = analytics.baseWaterTop;
        boolean standardSea = seaLevel == WaterFill.SEA;

        int[] solidTop = new int[256];
        int[] baseWaterTop = new int[256];
        int maxNonAirY = botY - 1;
        int maxDeepRockY = botY - 1;
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int rowOff = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int idx = rowOff | lx;
                double h = fhArr[idx];
                int stY = Math.min(topY, (int) Math.ceil(h) - 1);
                solidTop[idx] = stY;
                if (stY > maxNonAirY) maxNonAirY = stY;
                int deepCap = stY - SURFACE_SKIN_DEPTH - 1;
                if (deepCap > maxDeepRockY) maxDeepRockY = deepCap;
                int wtY = standardSea
                    ? cachedBaseWater[idx]
                    : (stY < seaLevel - 1 ? WaterFill.columnSeaOrInlandTop(x0 + lx, z, h, seaLevel) : WaterFill.NONE);
                if (wtY != WaterFill.NONE) {
                    wtY = Math.min(topY, wtY);
                    if (wtY > maxNonAirY) maxNonAirY = wtY;
                }
                baseWaterTop[idx] = wtY;
            }
        }
        if (maxNonAirY < botY) {
            return chunk;
        }

        long seed = com.wegener.climate.MacroClimate.seed();
        int deepMinY = botY + 5;
        boolean fuseDeepSubsurface = maxDeepRockY >= deepMinY;
        ChunkAnalyticsCache.GeoTier geoTier = null;
        double[] colDeepTop = null;
        double[] colBedOff = null;
        com.wegener.terrain.Geology.ColStrata[] colStrata = null;
        double[] colPlutonN = null;
        double[] colFaciesN = null;
        double[][] colKimPipe = null;
        double[] gTmp = null;
        double[] rgTmp = null;
        if (fuseDeepSubsurface) {
            geoTier = analytics.geoTier();
            colDeepTop = new double[256];
            colBedOff = new double[256];
            colStrata = new com.wegener.terrain.Geology.ColStrata[256];
            colPlutonN = new double[256];
            colFaciesN = new double[256];
            colKimPipe = new double[256][];
            gTmp = new double[12];
            rgTmp = new double[17];
            for (int lz = 0; lz < 16; lz++) {
                int z = z0 + lz;
                int rowOff = lz << 4;
                for (int lx = 0; lx < 16; lx++) {
                    int idx = rowOff | lx;
                    int sy = solidTop[idx];
                    if (sy - SURFACE_SKIN_DEPTH - 1 < deepMinY) continue;
                    int x = x0 + lx;
                    System.arraycopy(geoTier.geology, idx * 12, gTmp, 0, 12);
                    System.arraycopy(geoTier.reliefGeo, idx * 17, rgTmp, 0, 17);
                    double warp = com.wegener.terrain.Geology.strataWarp(x, z);
                    colDeepTop[idx] = com.wegener.terrain.Geology.deepslateTopYFrom(gTmp, rgTmp, warp);
                    colBedOff[idx] = warp - 0.60 * com.wegener.terrain.Geology.strataBenchDelta(x, z, sy);
                    colStrata[idx] = com.wegener.terrain.Geology.columnStrata(x, z);
                    colPlutonN[idx] = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x91070L, x, z, 176.0, 2, 0.5);
                    colFaciesN[idx] = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x91071L, x, z, 96.0, 2, 0.5);
                    colKimPipe[idx] = com.wegener.terrain.Geology.kimberlitePipeColumn(x, z, gTmp, rgTmp);
                }
            }
        }

        int minSec = chunk.getSectionIndex(botY);
        int maxTouchSec = chunk.getSectionIndex(maxNonAirY);
        var acquired = new net.minecraft.world.level.chunk.LevelChunkSection[maxTouchSec - minSec + 1];
        try {
            for (int si = minSec; si <= maxTouchSec; si++) {
                var sec = chunk.getSection(si);
                sec.acquire();
                acquired[si - minSec] = sec;
            }
            for (int si = maxTouchSec; si >= minSec; si--) {
                var sec = acquired[si - minSec];
                int secBaseY = chunk.getSectionYFromSectionIndex(si) << 4;
                int lyStart = Math.max(0, botY - secBaseY);
                int lyEnd = Math.min(15, maxNonAirY - secBaseY);
                int secLoY = secBaseY + lyStart;
                int secHiY = secBaseY + lyEnd;
                for (int lz = 0; lz < 16; lz++) {
                    int z = z0 + lz;
                    int rowOff = lz << 4;
                    for (int lx = 0; lx < 16; lx++) {
                        int idx = rowOff | lx;
                        int stY = solidTop[idx];
                        int wtY = baseWaterTop[idx];
                        int colMaxY = wtY != WaterFill.NONE ? Math.max(stY, wtY) : stY;
                        if (colMaxY < secLoY) continue;

                        int x = x0 + lx;
                        int skinBotY = stY - SURFACE_SKIN_DEPTH;
                        int colHiLy = Math.min(lyEnd, colMaxY - secBaseY);
                        boolean needGeoInSec = fuseDeepSubsurface && secHiY >= deepMinY && secLoY < skinBotY;
                        if (needGeoInSec) {
                            System.arraycopy(geoTier.geology, idx * 12, gTmp, 0, 12);
                            System.arraycopy(geoTier.reliefGeo, idx * 17, rgTmp, 0, 17);
                        }
                        for (int ly = lyStart; ly <= colHiLy; ly++) {
                            int y = secBaseY + ly;
                            if (y <= stY) {
                                if (y < deepMinY) {
                                    sec.setBlockState(lx, ly, lz,
                                        SurfaceMaterialResolver.isBedrockFloor(seed, x, y, z, botY) ? bedrockSt : deepslateSt,
                                        false);
                                } else if (y < skinBotY) {
                                    int rockId = com.wegener.terrain.Geology.subsurfaceRockIdCol(
                                        seed, x, y, z, stY,
                                        gTmp, rgTmp, colDeepTop[idx],
                                        colBedOff[idx], colStrata[idx], colPlutonN[idx], colFaciesN[idx], colKimPipe[idx]);
                                    sec.setBlockState(lx, ly, lz, SUBSURFACE_STATES[rockId], false);
                                } else {
                                    sec.setBlockState(lx, ly, lz, defaultBlock, false);
                                }
                            } else if (y < seaLevel && y <= wtY) {
                                sec.setBlockState(lx, ly, lz, defaultFluid, false);
                            }
                        }
                    }
                }
            }
        } finally {
            for (var sec : acquired) {
                if (sec != null) sec.release();
            }
        }

        for (int lz = 0; lz < 16; lz++) {
            int rowOff = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int idx = rowOff | lx;
                int stY = solidTop[idx];
                if (stY >= botY) {
                    oceanFloor.update(lx, stY, lz, defaultBlock);
                    worldSurface.update(lx, stY, lz, defaultBlock);
                }
                int wtY = baseWaterTop[idx];
                int wBot = Math.max(botY, stY + 1);
                if (wtY != WaterFill.NONE && wtY >= wBot) {
                    oceanFloor.update(lx, wtY, lz, defaultFluid);
                    worldSurface.update(lx, wtY, lz, defaultFluid);
                }
            }
        }
        return chunk;
    }

    private static void preDrainSubSeaFallback(net.minecraft.world.level.chunk.ChunkAccess chunk,
                                               int x0, int z0, int seaLevel,
                                               ChunkAnalyticsCache.ChunkAnalytics analytics) {
        int maxFluidY = seaLevel - 1;
        var bp = new net.minecraft.core.BlockPos.MutableBlockPos();
        var airSt = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        var waterBlk = net.minecraft.world.level.block.Blocks.WATER;
        var lavaBlk = net.minecraft.world.level.block.Blocks.LAVA;
        boolean standardSea = seaLevel == WaterFill.SEA;
        boolean drained = false;
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int solidY = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                int surfY = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, lx, lz);
                if (solidY >= maxFluidY || surfY <= solidY) continue;
                int x = x0 + lx;
                int allowedTop = standardSea
                    ? analytics.baseWaterTopAt(lx, lz)
                    : WaterFill.columnSeaOrInlandTop(x, z, analytics.fhAt(lx, lz), seaLevel);
                int clearFrom = allowedTop == WaterFill.NONE ? (solidY + 1) : (allowedTop + 1);
                int clearTop = Math.min(surfY, maxFluidY);
                for (int y = clearTop; y >= clearFrom; y--) {
                    bp.set(x, y, z);
                    var curSt = chunk.getBlockState(bp);
                    if (curSt.is(waterBlk) || curSt.is(lavaBlk)) {
                        chunk.setBlockState(bp, airSt, false);
                        drained = true;
                    }
                }
            }
        }
        if (drained) {
            net.minecraft.world.level.levelgen.Heightmap.primeHeightmaps(
                chunk, java.util.EnumSet.of(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG));
        }
    }

    /**
     * 区块表层群系 1×1 混合解析表（供基础表层、恶地分异、冻原冰缘与蓝冰冰川四阶段共享）：
     * 同质区块（6×6 quart 外环与 4×4 本块完全一致，约 85–90%）零开销直返单群系；
     * 跨边界区块仅对 3×3 quart 邻域存在群系变化的 4×4 子格逐格调用 {@link com.wegener.climate.MacroClimate#classify}，
     * 彻底消除雪块、冻原风积雪斑、蓝冰与恶地边界的 4×4 矩形台阶且保持跨区块零接缝。
     */
    static final class SurfaceZoneMap {
        final com.wegener.climate.ClimateZone singleZone;
        final com.wegener.climate.ClimateZone[] fine;
        final boolean allKnownBiomes;
        final boolean hasBadlandsOrCaldera;
        final boolean hasTundra;
        final boolean hasIceSpikes;

        SurfaceZoneMap(com.wegener.climate.ClimateZone singleZone,
                       com.wegener.climate.ClimateZone[] fine,
                       boolean allKnownBiomes,
                       boolean hasBadlandsOrCaldera,
                       boolean hasTundra,
                       boolean hasIceSpikes) {
            this.singleZone = singleZone;
            this.fine = fine;
            this.allKnownBiomes = allKnownBiomes;
            this.hasBadlandsOrCaldera = hasBadlandsOrCaldera;
            this.hasTundra = hasTundra;
            this.hasIceSpikes = hasIceSpikes;
        }

        com.wegener.climate.ClimateZone at(int lx, int lz) {
            return singleZone != null ? singleZone : fine[(lz << 4) | lx];
        }
    }

    /** 供装饰阶段复用的 1×1 表层群系解析入口（优先复用 {@code analytics}；缺失时读 {@code OCEAN_FLOOR_WG} 且仅在跨边界 4×4 子格逐列求值）。 */
    static SurfaceZoneMap resolveForDecoration(net.minecraft.world.level.chunk.ChunkAccess chunk,
                                               int x0, int z0,
                                               ChunkAnalyticsCache.ChunkAnalytics analytics) {
        return resolveSurfaceZoneMap(chunk, x0, z0, analytics,
            chunk.getMinBuildHeight(), chunk.getMaxBuildHeight() - 1);
    }

    private static SurfaceZoneMap resolveSurfaceZoneMap(net.minecraft.world.level.chunk.ChunkAccess chunk,
                                                        int x0, int z0,
                                                        ChunkAnalyticsCache.ChunkAnalytics analytics,
                                                        int minBuildY, int maxBuildY) {
        if (analytics != null) {
            SurfaceZoneMap cached = analytics.surfaceZoneMap;
            if (cached != null) return cached;
        }
        com.wegener.climate.ClimateZone[][] qZone = new com.wegener.climate.ClimateZone[4][4];
        boolean allKnown = true;
        boolean allSame = true;
        com.wegener.climate.ClimateZone first = null;
        int qx0 = x0 >> 2, qz0 = z0 >> 2;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                int rawY = analytics != null
                    ? analytics.solidTopAt(qx << 2, qz << 2)
                    : Math.max(60, chunk.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, qx << 2, qz << 2));
                int sy = Math.max(minBuildY, Math.min(maxBuildY, rawY));
                var bh = chunk.getNoiseBiome(qx0 + qx, sy >> 2, qz0 + qz);
                var keyOpt = bh.unwrapKey();
                com.wegener.climate.ClimateZone cz = null;
                if (keyOpt.isPresent()) {
                    String id = keyOpt.get().location().toString();
                    cz = com.wegener.climate.ClimateZone.byBiomeKey(id);
                    if (cz == null && ("minecraft:dripstone_caves".equals(id)
                            || "minecraft:lush_caves".equals(id)
                            || "minecraft:deep_dark".equals(id))) {
                        cz = com.wegener.climate.ClimateZone.STONY_PEAKS;
                    }
                }
                if (cz == null) {
                    allKnown = false;
                    allSame = false;
                } else {
                    if (first == null) first = cz;
                    else if (cz != first) allSame = false;
                }
                qZone[qz][qx] = cz;
            }
        }

        com.wegener.climate.ClimateZone[][] halo = new com.wegener.climate.ClimateZone[6][6];
        for (int gz = 0; gz < 6; gz++) {
            int qzW = qz0 + gz - 1;
            for (int gx = 0; gx < 6; gx++) {
                var hz = WegenerBiomeLocator.columnAt(qx0 + gx - 1, qzW).surface();
                halo[gz][gx] = hz;
                if (allSame && hz != first) {
                    allSame = false;
                }
            }
        }

        if (allSame && first != null) {
            boolean badOrCal = first.isBadlands() || first == com.wegener.climate.ClimateZone.GEOTHERMAL_CALDERA;
            SurfaceZoneMap res = new SurfaceZoneMap(first, null, allKnown, badOrCal,
                first.isTundra(), first == com.wegener.climate.ClimateZone.ICE_SPIKES);
            if (analytics != null && allKnown) {
                analytics.surfaceZoneMap = res;
            }
            return res;
        }

        com.wegener.climate.ClimateZone[] fine = new com.wegener.climate.ClimateZone[256];
        boolean hasBadOrCal = false;
        boolean hasTundra = false;
        boolean hasIceSpikes = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                com.wegener.climate.ClimateZone z00 = qZone[qz][qx];
                boolean uniformSub = z00 != null;
                if (uniformSub) {
                    subCheck:
                    for (int dz = 0; dz <= 2; dz++) {
                        for (int dx = 0; dx <= 2; dx++) {
                            if (halo[qz + dz][qx + dx] != z00) {
                                uniformSub = false;
                                break subCheck;
                            }
                        }
                    }
                }
                int bx = qx << 2, bz = qz << 2;
                if (uniformSub) {
                    if (z00.isBadlands() || z00 == com.wegener.climate.ClimateZone.GEOTHERMAL_CALDERA) hasBadOrCal = true;
                    if (z00.isTundra()) hasTundra = true;
                    if (z00 == com.wegener.climate.ClimateZone.ICE_SPIKES) hasIceSpikes = true;
                    for (int dz = 0; dz < 4; dz++) {
                        int row = (bz + dz) << 4;
                        for (int dx = 0; dx < 4; dx++) {
                            fine[row | (bx + dx)] = z00;
                        }
                    }
                } else {
                    for (int dz = 0; dz < 4; dz++) {
                        int lz = bz + dz;
                        int wz = z0 + lz;
                        int row = lz << 4;
                        for (int dx = 0; dx < 4; dx++) {
                            int lx = bx + dx;
                            double fh = analytics != null
                                ? analytics.fhAt(lx, lz)
                                : com.wegener.erosion.MacroErosion.finalHeight(x0 + lx, wz);
                            com.wegener.climate.ClimateZone fz = com.wegener.climate.MacroClimate.classify(
                                x0 + lx, wz, fh);
                            fine[row | lx] = fz;
                            if (fz.isBadlands() || fz == com.wegener.climate.ClimateZone.GEOTHERMAL_CALDERA) hasBadOrCal = true;
                            if (fz.isTundra()) hasTundra = true;
                            if (fz == com.wegener.climate.ClimateZone.ICE_SPIKES) hasIceSpikes = true;
                        }
                    }
                }
            }
        }
        SurfaceZoneMap res = new SurfaceZoneMap(null, fine, allKnown, hasBadOrCal, hasTundra, hasIceSpikes);
        if (analytics != null && allKnown) {
            analytics.surfaceZoneMap = res;
        }
        return res;
    }

    /**
     * 快速魏格纳基础表层涂装（替代非 beardifier 区块上的原版 {@code super.buildSurface} 与 576 格 {@code NoiseChunk} 分配）：
     * 若区块内全部 4×4 群系均为魏格纳/原版已知 {@link com.wegener.climate.ClimateZone}，则直接按 {@link SurfaceMaterialResolver}
     * 结合 {@link SurfaceZoneMap} 逐格边界精算涂装全 64 群系基础顶面、浅表土与恶地条带；遇未知第三方模种群系时返回 {@code false} 优雅退回 {@code super.buildSurface}。
     */
    private static boolean applyWegenerBaseSurface(net.minecraft.world.level.chunk.ChunkAccess chunk,
                                                   int x0, int z0,
                                                   net.minecraft.core.BlockPos.MutableBlockPos bp,
                                                   ChunkAnalyticsCache.ChunkAnalytics analytics,
                                                   long seed,
                                                   SurfaceZoneMap zoneMap) {
        if (!zoneMap.allKnownBiomes) return false;
        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight() - 1;
        int deepMinY = minBuildY + 5;
        boolean anyBadlandsOrCaldera = zoneMap.hasBadlandsOrCaldera;

        double[] h2 = analytics.fhHalo2();
        var subOut = new net.minecraft.world.level.block.state.BlockState[1];
        var stoneBlk = net.minecraft.world.level.block.Blocks.STONE;
        var waterSt = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        var redSandstoneSt = net.minecraft.world.level.block.Blocks.RED_SANDSTONE.defaultBlockState();
        var orangeTerraSt = net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int hz = lz + 2;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int hx = lx + 2;
                int yTop = Math.min(maxBuildY, analytics.solidTopAt(lx, lz));
                if (yTop < deepMinY) continue;
                com.wegener.climate.ClimateZone zone = zoneMap.at(lx, lz);

                int ym = (int) Math.ceil(h2[hz * 20 + (hx - 1)]) - 1;
                int yp = (int) Math.ceil(h2[hz * 20 + (hx + 1)]) - 1;
                int zm = (int) Math.ceil(h2[(hz - 1) * 20 + hx]) - 1;
                int zp = (int) Math.ceil(h2[(hz + 1) * 20 + hx]) - 1;
                boolean steep = Math.abs(yp - ym) >= 4 || Math.abs(zp - zm) >= 4;

                int baseW = analytics.baseWaterTopAt(lx, lz);
                int waterDepth = (baseW != WaterFill.NONE && baseW > yTop) ? (baseW - yTop) : 0;
                int surfDepth = SurfaceMaterialResolver.biomeSurfaceDepth(seed, x, z);

                if (waterDepth == 0 && SurfaceMaterialResolver.isSwampSurfacePuddle(seed, zone, x, yTop, z)) {
                    chunk.setBlockState(bp.set(x, yTop, z), waterSt, false);
                    yTop--;
                    if (yTop < deepMinY) continue;
                    waterDepth = 1;
                }

                subOut[0] = null;
                var topSt = SurfaceMaterialResolver.resolveBiomeBaseColumn(
                    seed, zone, x, yTop, z, waterDepth, surfDepth, steep, subOut);
                if (!topSt.is(stoneBlk)) {
                    chunk.setBlockState(bp.set(x, yTop, z), topSt, false);
                }

                if (anyBadlandsOrCaldera && zone.isBadlands()) {
                    int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
                    int bandBot = Math.max(deepMinY, Math.min(yTop - surfDepth, Math.max(63 - surfDepth, minNb)));
                    if (zone == com.wegener.climate.ClimateZone.ERODED_BADLANDS) {
                        for (int y = yTop - 1; y >= bandBot; y--) {
                            if (y >= 63 - surfDepth) {
                                chunk.setBlockState(bp.set(x, y, z), SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, y, z), false);
                            } else if (subOut[0] != null && y >= yTop - surfDepth) {
                                chunk.setBlockState(bp.set(x, y, z), subOut[0], false);
                            }
                        }
                    } else {
                        for (int y = yTop - 1; y >= bandBot; y--) {
                            int d = yTop - y;
                            if (y >= 63 && y < 76 + surfDepth) {
                                chunk.setBlockState(bp.set(x, y, z), d == 1 ? redSandstoneSt : orangeTerraSt, false);
                            } else if (y >= 63 - surfDepth) {
                                chunk.setBlockState(bp.set(x, y, z), SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, y, z), false);
                            } else if (subOut[0] != null && d <= surfDepth) {
                                chunk.setBlockState(bp.set(x, y, z), subOut[0], false);
                            }
                        }
                    }
                } else if (anyBadlandsOrCaldera && zone == com.wegener.climate.ClimateZone.GEOTHERMAL_CALDERA && steep) {
                    int subBot = Math.max(deepMinY, yTop - surfDepth);
                    for (int y = yTop - 1; y >= subBot; y--) {
                        chunk.setBlockState(bp.set(x, y, z), SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, y, z), false);
                    }
                } else if (subOut[0] != null && !subOut[0].is(stoneBlk)) {
                    int subBot = Math.max(deepMinY, yTop - surfDepth);
                    for (int y = yTop - 1; y >= subBot; y--) {
                        chunk.setBlockState(bp.set(x, y, z), subOut[0], false);
                    }
                }
            }
        }
        return true;
    }

    /** 0061：表层涂装与河湖灌水后处理（共享 {@link ChunkAnalyticsCache} 与 {@link SurfaceMaterialResolver}）。 */
    @Override
    public void buildSurface(net.minecraft.server.level.WorldGenRegion level,
                             net.minecraft.world.level.StructureManager structureManager,
                             net.minecraft.world.level.levelgen.RandomState randomState,
                             net.minecraft.world.level.chunk.ChunkAccess chunk) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        long seed = com.wegener.climate.MacroClimate.seed();
        ChunkAnalyticsCache.ChunkAnalytics analytics = ChunkAnalyticsCache.get(pos.x, pos.z);
        boolean hasSubSeaBasin = analytics.hasSubSeaBasin;
        net.minecraft.core.BlockPos.MutableBlockPos bp = new net.minecraft.core.BlockPos.MutableBlockPos();

        int minBuildY = chunk.getMinBuildHeight();
        int maxBuildY = chunk.getMaxBuildHeight() - 1;
        SurfaceZoneMap zoneMap = resolveSurfaceZoneMap(chunk, x0, z0, analytics, minBuildY, maxBuildY);

        boolean alreadyFastFused = isPureMacroSettings(this.settings.value())
            && chunk.getBlockState(bp.set(x0, minBuildY, z0))
                .is(net.minecraft.world.level.block.Blocks.BEDROCK);
        if (alreadyFastFused) {
            if (!applyWegenerBaseSurface(chunk, x0, z0, bp, analytics, seed, zoneMap)) {
                alreadyFastFused = false;
                if (hasSubSeaBasin) {
                    preDrainSubSeaFallback(chunk, x0, z0, this.settings.value().seaLevel(), analytics);
                }
                SUPPRESS_ERODED_PILLARS.set(Boolean.TRUE);
                try {
                    super.buildSurface(level, structureManager, randomState, chunk);
                } finally {
                    SUPPRESS_ERODED_PILLARS.remove();
                }
            }
        } else {
            if (hasSubSeaBasin) {
                preDrainSubSeaFallback(chunk, x0, z0, this.settings.value().seaLevel(), analytics);
            }
            SUPPRESS_ERODED_PILLARS.set(Boolean.TRUE);
            try {
                super.buildSurface(level, structureManager, randomState, chunk);
            } finally {
                SUPPRESS_ERODED_PILLARS.remove();
            }
        }

        int deepMinY = minBuildY + 5;
        int[][] floorH = new int[16][16];
        int[] minSkinY = alreadyFastFused ? new int[256] : null;
        int minFloor = Integer.MAX_VALUE, maxFloor = Integer.MIN_VALUE;
        for (int lz = 0; lz < 16; lz++) {
            int row = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int y = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
                floorH[lz][lx] = y;
                if (y < minFloor) minFloor = y;
                if (y > maxFloor) maxFloor = y;
                if (minSkinY != null) {
                    minSkinY[row | lx] = Math.max(deepMinY, Math.min(y, analytics.solidTopAt(lx, lz)) - SURFACE_SKIN_DEPTH);
                }
            }
        }

        ChunkAnalyticsCache.WaterTier wtTier = analytics.waterTier();
        int[][] waterTop = new int[16][16];
        boolean[][] lava = new boolean[16][16];
        for (int lz = 0; lz < 16; lz++) {
            int row = lz << 4;
            System.arraycopy(wtTier.waterTop, row, waterTop[lz], 0, 16);
            System.arraycopy(wtTier.lava, row, lava[lz], 0, 16);
        }
        boolean any = wtTier.anyFluid;
        boolean hasVolcano = analytics.hasVolcano;

        // 阶段 1：宏观地形露岩、风化剖面、恶地/高山/桌山/干谷/热泉/钙华
        if (maxFloor >= 62 || hasSubSeaBasin) {
            steepSlopeExposure(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, analytics, zoneMap);
            applyWeatheringProfile(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, analytics);
            badlandsSurfaceDifferentiation(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, analytics, zoneMap);
            alpineSnowRockSurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava, hasVolcano, analytics);
            tablelandSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, analytics);
            dryBeds(chunk, x0, z0, bp, waterTop, lava, analytics);
            hotSprings(chunk, x0, z0, bp, floorH, waterTop, lava, analytics);
            travertine(chunk, x0, z0, bp, floorH, waterTop, lava, analytics);
        }
        // 阶段 2：河流沙洲、海岸动力学、礁石/海蚀凹槽与冻原冰缘表层
        braidBars(chunk, x0, z0, bp, waterTop, analytics);
        coastalDynamicsSurface(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, analytics);
        coastalReefs(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, analytics, zoneMap);
        marineKarstNotches(chunk, x0, z0, bp, floorH, maxFloor, analytics);
        if (maxFloor >= 62 || hasSubSeaBasin) {
            tundraPeriglacialSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, analytics, zoneMap);
        }
        // 阶段 3：地球地貌表层修饰、河弯凹岸陡坎与极地冰雪冰川
        WegenerSurfaceFeatures.applyAll(chunk, x0, z0, bp, floorH, minFloor, maxFloor, waterTop, lava, analytics, zoneMap);
        outerCutBankBluffs(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, hasSubSeaBasin, analytics, minSkinY);
        frozenOceanSurface(chunk, x0, z0, bp, floorH, minFloor, waterTop, lava);
        blueIceGlacierSurface(chunk, x0, z0, bp, floorH, maxFloor, waterTop, lava, zoneMap);

        // 阶段 4：地下围岩补涂（快速融合区块仅扫描表层薄壳；beardifier 兜底区块全深度扫描）+ 河湖灌水
        minFloor = Integer.MAX_VALUE;
        maxFloor = Integer.MIN_VALUE;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int fh = floorH[lz][lx];
                if (fh < minFloor) minFloor = fh;
                if (fh > maxFloor) maxFloor = fh;
            }
        }
        if (alreadyFastFused) {
            paintSubsurfaceSkinOnly(chunk, x0, z0, floorH, minSkinY, maxFloor, analytics);
        } else {
            paintSubsurfaceLithology(chunk, x0, z0, floorH, minFloor, maxFloor, analytics);
        }
        if (!any) return;
        int yMax = level.getMaxBuildHeight() - 2, yMin = minBuildY;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                int t = waterTop[lz][lx];
                if (t == WaterFill.NONE) continue;
                for (int y = Math.min(t, yMax); y >= yMin; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir()) {
                        chunk.setBlockState(bp, (lava[lz][lx] ? net.minecraft.world.level.block.Blocks.LAVA
                            : net.minecraft.world.level.block.Blocks.WATER).defaultBlockState(), false);
                    } else {
                        if (y < t && !lava[lz][lx] && (st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                                || st.is(net.minecraft.world.level.block.Blocks.PODZOL)
                                || st.is(net.minecraft.world.level.block.Blocks.MYCELIUM)
                                || st.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK))) {
                            chunk.setBlockState(bp,
                                SurfaceMaterialResolver.resolveSubmergedBedBlock(seed, com.wegener.climate.ClimateZone.RIVER, x, z),
                                false);
                        }
                        break;
                    }
                }
            }
        }
    }

    private static final net.minecraft.world.level.block.state.BlockState[] SUBSURFACE_STATES = {
        net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.DEEPSLATE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.GRANITE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.DIORITE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.ANDESITE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.TUFF.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.BASALT.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.SMOOTH_BASALT.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.BLACKSTONE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.CALCITE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.DRIPSTONE_BLOCK.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.SANDSTONE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.RED_SANDSTONE.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.TERRACOTTA.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.LIGHT_GRAY_TERRACOTTA.defaultBlockState(),
        net.minecraft.world.level.block.Blocks.PACKED_MUD.defaultBlockState()
    };

    /** 判断方块是否属于 Wegener 地下构造围岩（委托 {@link SurfaceBlockPredicates#isHostRock} 单一真相）。 */
    public static boolean isHostRock(net.minecraft.world.level.block.Block b) {
        return SurfaceBlockPredicates.isHostRock(b);
    }

    /** 快速融合区块的表层薄壳围岩补涂：仅扫描被表层规则/风化/凹岸写回 {@code STONE} 的顶层薄壳（跳过已融合的 8–24 个深层区块段）。 */
    private static void paintSubsurfaceSkinOnly(net.minecraft.world.level.chunk.ChunkAccess chunk,
                                                int x0, int z0, int[][] floorH, int[] minSkinY,
                                                int maxFloor, ChunkAnalyticsCache.ChunkAnalytics analytics) {
        int minY = chunk.getMinBuildHeight() + 5;
        int topBound = Math.min(chunk.getMaxBuildHeight() - 1, maxFloor);
        if (topBound < minY) return;
        int skinLoBound = topBound + 1;
        for (int idx = 0; idx < 256; idx++) {
            int sy = floorH[idx >> 4][idx & 15];
            int lo = Math.max(minY, minSkinY[idx]);
            if (lo <= sy && lo < skinLoBound) {
                skinLoBound = lo;
            }
        }
        if (skinLoBound > topBound) return;

        long seed = com.wegener.climate.MacroClimate.seed();
        ChunkAnalyticsCache.GeoTier geoTier = analytics.geoTier();
        double[] gTmp = new double[12];
        double[] rgTmp = new double[17];
        var stoneBlock = net.minecraft.world.level.block.Blocks.STONE;
        var bp = new net.minecraft.core.BlockPos.MutableBlockPos();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int rowOff = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int idx = rowOff | lx;
                int sy = Math.min(topBound, floorH[lz][lx]);
                int lo = Math.max(minY, minSkinY[idx]);
                if (lo > sy) continue;
                int x = x0 + lx;
                boolean colPrepared = false;
                double deepTop = 0.0, bedOff = 0.0, plutonN = 0.0, faciesN = 0.0;
                com.wegener.terrain.Geology.ColStrata cs = null;
                double[] kimPipe = null;
                for (int y = sy; y >= lo; y--) {
                    bp.set(x, y, z);
                    if (!chunk.getBlockState(bp).is(stoneBlock)) continue;
                    if (!colPrepared) {
                        System.arraycopy(geoTier.geology, idx * 12, gTmp, 0, 12);
                        System.arraycopy(geoTier.reliefGeo, idx * 17, rgTmp, 0, 17);
                        double warp = com.wegener.terrain.Geology.strataWarp(x, z);
                        deepTop = com.wegener.terrain.Geology.deepslateTopYFrom(gTmp, rgTmp, warp);
                        bedOff = warp - 0.60 * com.wegener.terrain.Geology.strataBenchDelta(x, z, sy);
                        cs = com.wegener.terrain.Geology.columnStrata(x, z);
                        plutonN = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x91070L, x, z, 176.0, 2, 0.5);
                        faciesN = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x91071L, x, z, 96.0, 2, 0.5);
                        kimPipe = com.wegener.terrain.Geology.kimberlitePipeColumn(x, z, gTmp, rgTmp);
                        colPrepared = true;
                    }
                    int rockId = com.wegener.terrain.Geology.subsurfaceRockIdCol(
                        seed, x, y, z, sy,
                        gTmp, rgTmp, deepTop, bedOff, cs, plutonN, faciesN, kimPipe);
                    if (rockId != com.wegener.terrain.Geology.ROCK_STONE) {
                        chunk.setBlockState(bp, SUBSURFACE_STATES[rockId], false);
                    }
                }
            }
        }
    }

    /** 结构 beardifier 区块全深度兜底地下围岩涂装（复用 {@link ChunkAnalyticsCache.GeoTier}，仅替换 {@code STONE}）。 */
    private static void paintSubsurfaceLithology(net.minecraft.world.level.chunk.ChunkAccess chunk,
                                                 int x0, int z0, int[][] floorH,
                                                 int minFloor, int maxFloor,
                                                 ChunkAnalyticsCache.ChunkAnalytics analytics) {
        int minY = chunk.getMinBuildHeight() + 5;
        int topBound = Math.min(chunk.getMaxBuildHeight() - 1, maxFloor);
        if (topBound < minY) return;
        long seed = com.wegener.climate.MacroClimate.seed();
        ChunkAnalyticsCache.GeoTier geoTier = analytics.geoTier();
        double[] colDeepTop = new double[256];
        double[] colBedOff = new double[256];
        com.wegener.terrain.Geology.ColStrata[] colStrata = new com.wegener.terrain.Geology.ColStrata[256];
        double[] colPlutonN = new double[256];
        double[] colFaciesN = new double[256];
        double[][] colKimPipe = new double[256][];
        double[] gTmp = new double[12];
        double[] rgTmp = new double[17];
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int rowOff = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx;
                int idx = rowOff | lx;
                int sy = floorH[lz][lx];
                System.arraycopy(geoTier.geology, idx * 12, gTmp, 0, 12);
                System.arraycopy(geoTier.reliefGeo, idx * 17, rgTmp, 0, 17);
                double warp = com.wegener.terrain.Geology.strataWarp(x, z);
                colDeepTop[idx] = com.wegener.terrain.Geology.deepslateTopYFrom(gTmp, rgTmp, warp);
                colBedOff[idx] = warp - 0.60 * com.wegener.terrain.Geology.strataBenchDelta(x, z, sy);
                colStrata[idx] = com.wegener.terrain.Geology.columnStrata(x, z);
                colPlutonN[idx] = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x91070L, x, z, 176.0, 2, 0.5);
                colFaciesN[idx] = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x91071L, x, z, 96.0, 2, 0.5);
                colKimPipe[idx] = com.wegener.terrain.Geology.kimberlitePipeColumn(x, z, gTmp, rgTmp);
            }
        }
        int minSec = chunk.getSectionIndex(minY);
        int maxSec = chunk.getSectionIndex(topBound);
        var acquired = new net.minecraft.world.level.chunk.LevelChunkSection[maxSec - minSec + 1];
        try {
            for (int si = minSec; si <= maxSec; si++) {
                var sec = chunk.getSection(si);
                sec.acquire();
                acquired[si - minSec] = sec;
            }
            var stoneBlock = net.minecraft.world.level.block.Blocks.STONE;
            for (int si = maxSec; si >= minSec; si--) {
                var sec = acquired[si - minSec];
                int secBaseY = chunk.getSectionYFromSectionIndex(si) << 4;
                int lyStart = Math.max(0, minY - secBaseY);
                int lyEnd = Math.min(15, topBound - secBaseY);
                int secLoY = secBaseY + lyStart;
                for (int lz = 0; lz < 16; lz++) {
                    int z = z0 + lz;
                    int rowOff = lz << 4;
                    for (int lx = 0; lx < 16; lx++) {
                        int sy = floorH[lz][lx];
                        if (sy < secLoY) continue;
                        int idx = rowOff | lx;
                        int x = x0 + lx;
                        System.arraycopy(geoTier.geology, idx * 12, gTmp, 0, 12);
                        System.arraycopy(geoTier.reliefGeo, idx * 17, rgTmp, 0, 17);
                        int colHiLy = Math.min(lyEnd, sy - secBaseY);
                        for (int ly = lyStart; ly <= colHiLy; ly++) {
                            if (!sec.getBlockState(lx, ly, lz).is(stoneBlock)) continue;
                            int y = secBaseY + ly;
                            int rockId = com.wegener.terrain.Geology.subsurfaceRockIdCol(
                                seed, x, y, z, sy,
                                gTmp, rgTmp, colDeepTop[idx],
                                colBedOff[idx], colStrata[idx], colPlutonN[idx], colFaciesN[idx], colKimPipe[idx]);
                            if (rockId != com.wegener.terrain.Geology.ROCK_STONE) {
                                sec.setBlockState(lx, ly, lz, SUBSURFACE_STATES[rockId], false);
                            }
                        }
                    }
                }
            }
        } finally {
            for (var sec : acquired) {
                if (sec != null) sec.release();
            }
        }
    }

    /** 极地冻洋分区海冰（固定冰与挤压冰脊、多边形浮冰盘+通航裂隙航道、桌状与斜棱冰山）覆写层。 */
    private static void frozenOceanSurface(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                           net.minecraft.core.BlockPos.MutableBlockPos bp,
                                           int[][] floorH, int minFloor, int[][] waterTop, boolean[][] lava) {
        if (minFloor >= 62) return;
        int[] flat = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                flat[(lz << 4) | lx] = (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx])
                    ? Math.max(62, floorH[lz][lx])
                    : floorH[lz][lx];
            }
        }
        FrozenOceanPlanner.ChunkPlan plan = FrozenOceanPlanner.evaluateChunk(
            com.wegener.climate.MacroClimate.seed(), x0, z0, flat);
        if (plan == null) return;

        var iceSt = net.minecraft.world.level.block.Blocks.ICE.defaultBlockState();
        var packedSt = net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState();
        var blueSt = net.minecraft.world.level.block.Blocks.BLUE_ICE.defaultBlockState();
        var snowSt = net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState();
        var waterSt = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        var airSt = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                for (int y = plan.minY; y <= plan.maxY; y++) {
                    byte act = plan.actionAt(lx, y, lz);
                    if (act == FrozenOceanPlanner.ACT_NONE) continue;
                    bp.set(wx, y, wz);
                    var cur = chunk.getBlockState(bp);
                    if (cur.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;
                    switch (act) {
                        case FrozenOceanPlanner.ACT_ICE -> chunk.setBlockState(bp, iceSt, false);
                        case FrozenOceanPlanner.ACT_PACKED_ICE -> chunk.setBlockState(bp, packedSt, false);
                        case FrozenOceanPlanner.ACT_BLUE_ICE -> chunk.setBlockState(bp, blueSt, false);
                        case FrozenOceanPlanner.ACT_SNOW_BLOCK -> chunk.setBlockState(bp, snowSt, false);
                        case FrozenOceanPlanner.ACT_SNOW_LAYER -> {
                            int layers = Math.max(1, Math.min(8, plan.snowLayers[colIdx]));
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, layers), false);
                        }
                        case FrozenOceanPlanner.ACT_OPEN_WATER -> {
                            chunk.setBlockState(bp, waterSt, false);
                            bp.set(wx, y + 1, wz);
                            if (chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.SNOW)
                                    || chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.ICE)) {
                                chunk.setBlockState(bp, airSt, false);
                            }
                        }
                    }
                }
            }
        }
    }

    /** Wave 4F (Branch 4): 极寒下降风蓝冰原、顺风雪浪脊、拉张浅裂隙与剪切带分层冰塔林（取代原版卡通冰锥）。 */
    private static void blueIceGlacierSurface(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                              net.minecraft.core.BlockPos.MutableBlockPos bp,
                                              int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                              SurfaceZoneMap zoneMap) {
        if (maxFloor < 65) return;
        double hCheck = Math.max(72.0, maxFloor);
        double tAtMaxFloor = com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, hCheck);
        if (!zoneMap.hasIceSpikes) {
            if (tAtMaxFloor > -12.0) return;
        } else if (tAtMaxFloor > -9.5
                && com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0, hCheck) > -9.5
                && com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 15.0, z0, hCheck) > -9.5
                && com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0 + 15.0, hCheck) > -9.5
                && com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 15.0, z0 + 15.0, hCheck) > -9.5) {
            return;
        }
        int minBuildY = chunk.getMinBuildHeight();
        boolean[][] isIceSpikesCol = new boolean[16][16];
        if (zoneMap.hasIceSpikes) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    isIceSpikesCol[lz][lx] = zoneMap.at(lx, lz) == com.wegener.climate.ClimateZone.ICE_SPIKES;
                }
            }
        }
        BlueIcePlanner.ChunkPlan plan = BlueIcePlanner.evaluateChunk(
            com.wegener.climate.MacroClimate.seed(), x0, z0, floorH, waterTop, lava, isIceSpikesCol);
        if (plan == null) return;

        var blueSt = net.minecraft.world.level.block.Blocks.BLUE_ICE.defaultBlockState();
        var packedSt = net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState();
        var iceSt = net.minecraft.world.level.block.Blocks.ICE.defaultBlockState();
        var snowSt = net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState();
        var airSt = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        int maxBuildY = chunk.getMaxBuildHeight() - 1;
        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int yMaxP = Math.min(maxBuildY, plan.maxY);
                for (int y = Math.max(minBuildY + 1, plan.minY); y <= yMaxP; y++) {
                    byte act = plan.actionAt(lx, y, lz);
                    if (act == BlueIcePlanner.ACT_NONE) continue;
                    bp.set(wx, y, wz);
                    var cur = chunk.getBlockState(bp);
                    if (cur.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;
                    switch (act) {
                        case BlueIcePlanner.ACT_BLUE_ICE -> chunk.setBlockState(bp, blueSt, false);
                        case BlueIcePlanner.ACT_PACKED_ICE -> chunk.setBlockState(bp, packedSt, false);
                        case BlueIcePlanner.ACT_ICE -> chunk.setBlockState(bp, iceSt, false);
                        case BlueIcePlanner.ACT_SNOW_BLOCK -> chunk.setBlockState(bp, snowSt, false);
                        case BlueIcePlanner.ACT_SNOW_LAYER -> {
                            int layers = Math.max(1, Math.min(8, plan.snowLayers[colIdx]));
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, layers), false);
                        }
                        case BlueIcePlanner.ACT_AIR -> chunk.setBlockState(bp, airSt, false);
                    }
                }
                int newTop = plan.topSolidY[colIdx];
                if (newTop > floorH[lz][lx]) {
                    floorH[lz][lx] = newTop;
                }
            }
        }
    }

    /** 0088 干谷河床（季节性干河道 / wadi）：干旱区（降水 &lt;~0.24）的谷底与干河床铺砂砾/沙。用户"空有河谷没有填水是对的吗"——
     * 干旱区山谷本就多是干谷，但谷底与坡上一样长草，看着像漏了水的河；真实干河道谷底是洪水带下来的砾石与沙。
     * 谷底 = 四个方向任一条轴上比两侧 10 格都低 ≥2.5 格（含山体侵蚀沟谷），或主河网干河床（wash）槽内。在地物之前，谷底不再长草。
     */
    /** 0105 辫状河砾石滩、月牙渐变点坝边滩与老年牛轭沼泽泥滩（共享 {@link SurfaceMaterialResolver#resolveBraidBarBlock}）。 */
    private static void braidBars(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                  net.minecraft.core.BlockPos.MutableBlockPos bp, int[][] waterTop,
                                  ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (com.wegener.hydro.MacroHydro.valleyNorm(x0 + 8.0, z0 + 8.0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0, z0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0 + 15.0, z0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0, z0 + 15.0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0 + 15.0, z0 + 15.0) >= 1.85) {
            return;
        }
        long seed = com.wegener.climate.MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                if (waterTop[lz][lx] != WaterFill.NONE) continue;
                int x = x0 + lx, z = z0 + lz;
                double[] rmc = com.wegener.hydro.MacroHydro.riverMicroContext(x, z);
                boolean inRiv = rmc != null && rmc.length >= 7;
                double h0 = analytics.fhAt(lx, lz);
                boolean riverIsland = inRiv && rmc[6] > 0.0 && h0 >= rmc[2] - 0.15;
                boolean bar = !riverIsland && inRiv && rmc[0] <= rmc[1];
                boolean oxMarsh = !inRiv && com.wegener.erosion.MacroErosion.oxbowBiomeHint(x, z) == 2;
                if (!inRiv && !oxMarsh) continue;
                double tLoc = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, h0);
                double pLoc = com.wegener.climate.MacroClimate.precipitation(x, z);
                boolean badlandsEnv = com.wegener.terrain.Relief.badlands(x, z) > 0.35;
                var barBlock = SurfaceMaterialResolver.resolveBraidBarBlock(
                    seed, x, z, rmc, h0, tLoc, pLoc, badlandsEnv, oxMarsh);
                if (barBlock == null) {
                    if (inRiv && com.wegener.erosion.MacroErosion.oxbowBiomeHint(x, z) == 2) {
                        barBlock = SurfaceMaterialResolver.resolveBraidBarBlock(
                            seed, x, z, null, h0, tLoc, pLoc, badlandsEnv, true);
                    }
                    if (barBlock == null) continue;
                }
                boolean deepSub = riverIsland || bar || (inRiv && rmc[3] > 0.36);
                for (int y = (int) Math.ceil(h0) + 3, yEnd = (int) Math.floor(h0) - 3; y >= yEnd; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir() || st.is(net.minecraft.world.level.block.Blocks.SNOW)) continue;
                    if (st.canBeReplaced() && st.getFluidState().isEmpty()) {
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        continue;
                    }
                    if (SurfaceBlockPredicates.isNaturalSoilOrSand(st)
                            || st.is(net.minecraft.world.level.block.Blocks.TERRACOTTA)
                            || (riverIsland && st.is(net.minecraft.world.level.block.Blocks.STONE))) {
                        chunk.setBlockState(bp, barBlock, false);
                        if (deepSub) {
                            int ySub = y - 1;
                            if (ySub >= chunk.getMinBuildHeight() + 2) {
                                bp.set(x, ySub, z);
                                var sub = chunk.getBlockState(bp);
                                if (SurfaceBlockPredicates.isNaturalSoilOrSand(sub)
                                        || sub.is(net.minecraft.world.level.block.Blocks.TERRACOTTA)
                                        || (riverIsland && sub.is(net.minecraft.world.level.block.Blocks.STONE))) {
                                    bp.set(x, y - 2, z);
                                    var base2 = chunk.getBlockState(bp);
                                    boolean overhang = !base2.blocksMotion() || !base2.getFluidState().isEmpty();
                                    var subBlock = barBlock.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                                        ? net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState()
                                        : barBlock;
                                    if (overhang) {
                                        if (subBlock.is(net.minecraft.world.level.block.Blocks.SAND)) {
                                            subBlock = net.minecraft.world.level.block.Blocks.SANDSTONE.defaultBlockState();
                                        } else if (subBlock.is(net.minecraft.world.level.block.Blocks.RED_SAND)) {
                                            subBlock = net.minecraft.world.level.block.Blocks.RED_SANDSTONE.defaultBlockState();
                                        } else if (subBlock.is(net.minecraft.world.level.block.Blocks.GRAVEL)) {
                                            subBlock = net.minecraft.world.level.block.Blocks.COARSE_DIRT.defaultBlockState();
                                        }
                                    }
                                    bp.set(x, ySub, z);
                                    chunk.setBlockState(bp, subBlock, false);
                                }
                            }
                        }
                    }
                    break;
                }
            }
        }
    }

    private static final int REEF_G = 24;

    /** 海岸沙滩单格边缘羽化 + 潮间带矮礁石簇（1–4 格）与沙滩岬角端海蚀立柱（5–9 格，按地质岩性配石+水际苔石）。 */
    private static void coastalReefs(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                     net.minecraft.core.BlockPos.MutableBlockPos bp,
                                     int[][] floorH, int minFloor, int maxFloor, int[][] waterTop,
                                     ChunkAnalyticsCache.ChunkAnalytics analytics,
                                     SurfaceZoneMap zoneMap) {
        if (minFloor > 78 || maxFloor < 45) return;
        double hC = MacroTerrain.height(x0 + 8.0, z0 + 8.0);
        double h00 = MacroTerrain.height(x0, z0), h10 = MacroTerrain.height(x0 + 15.0, z0);
        double h01 = MacroTerrain.height(x0, z0 + 15.0), h11 = MacroTerrain.height(x0 + 15.0, z0 + 15.0);
        double minH = Math.min(hC, Math.min(Math.min(h00, h10), Math.min(h01, h11)));
        double maxH = Math.max(hC, Math.max(Math.max(h00, h10), Math.max(h01, h11)));
        if (minH > 78.0 || maxH < 45.0) return;

        long seed = com.wegener.climate.MacroClimate.seed();
        boolean useZoneMap = zoneMap != null && zoneMap.allKnownBiomes;
        // ① 沙滩内缘 1.5 格单格羽化（消除 4×4 quart 群系格边界锯齿；内陆低地早退跳过）
        if (minFloor <= 68 && maxFloor >= 62) {
            boolean maybeNearBeach = minH < 63.0
                || com.wegener.climate.MacroClimate.isNearCoastFast(x0 + 8.0, z0 + 8.0)
                || com.wegener.climate.MacroClimate.isNearCoastFast(x0, z0)
                || com.wegener.climate.MacroClimate.isNearCoastFast(x0 + 15.0, z0)
                || com.wegener.climate.MacroClimate.isNearCoastFast(x0, z0 + 15.0)
                || com.wegener.climate.MacroClimate.isNearCoastFast(x0 + 15.0, z0 + 15.0);
            if (!maybeNearBeach) {
                if (useZoneMap) {
                    if (zoneMap.singleZone != null) {
                        var cz = zoneMap.singleZone;
                        if (cz.isShore() || cz.isOcean() || cz == com.wegener.climate.ClimateZone.MANGROVE_SWAMP) {
                            maybeNearBeach = true;
                        }
                    } else {
                        for (int i = 0; i < 256; i++) {
                            var cz = zoneMap.fine[i];
                            if (cz != null && (cz.isShore() || cz.isOcean()
                                    || cz == com.wegener.climate.ClimateZone.MANGROVE_SWAMP)) {
                                maybeNearBeach = true;
                                break;
                            }
                        }
                    }
                } else {
                    int minBuildY = chunk.getMinBuildHeight();
                    for (int qz = 0; qz < 4 && !maybeNearBeach; qz++) {
                        for (int qx = 0; qx < 4; qx++) {
                            int sy = Math.max(minBuildY, floorH[qz << 2][qx << 2]);
                            var bh = chunk.getNoiseBiome((x0 >> 2) + qx, sy >> 2, (z0 >> 2) + qz);
                            if (bh.is(net.minecraft.tags.BiomeTags.IS_BEACH)
                                    || bh.is(net.minecraft.tags.BiomeTags.IS_OCEAN)
                                    || bh.is(net.minecraft.world.level.biome.Biomes.STONY_SHORE)
                                    || bh.is(net.minecraft.world.level.biome.Biomes.MANGROVE_SWAMP)) {
                                maybeNearBeach = true;
                                break;
                            }
                        }
                    }
                }
            }
            if (maybeNearBeach) {
                double[] gTmp = new double[12];
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int x = x0 + lx, z = z0 + lz;
                        int yTop = floorH[lz][lx];
                        if (yTop < 60 || yTop > 70) continue;
                        if (waterTop[lz][lx] != WaterFill.NONE) continue;
                        bp.set(x, yTop, z);
                        var curSt = chunk.getBlockState(bp);
                        var curBlk = curSt.getBlock();
                        boolean isGrass = curBlk == net.minecraft.world.level.block.Blocks.GRASS_BLOCK;
                        boolean isSand = curBlk == net.minecraft.world.level.block.Blocks.SAND;
                        if (!isGrass && !isSand) continue;
                        if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) continue;
                        if (com.wegener.erosion.MacroErosion.deltaU(x, z) < 1.0) continue;
                        if (isSand) {
                            boolean isBeachCol;
                            if (useZoneMap) {
                                var cz = zoneMap.at(lx, lz);
                                isBeachCol = cz == com.wegener.climate.ClimateZone.BEACH
                                    || cz == com.wegener.climate.ClimateZone.SNOWY_BEACH;
                            } else {
                                isBeachCol = chunk.getNoiseBiome(x >> 2, yTop >> 2, z >> 2)
                                    .is(net.minecraft.tags.BiomeTags.IS_BEACH);
                            }
                            if (!isBeachCol) continue;
                            double tLoc = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, 63.0);
                            analytics.copyGeologyAt(lx, lz, gTmp);
                            boolean volcSpit = com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x, z) > 0.22;
                            var sedSurf = SurfaceMaterialResolver.resolveCoastalSediment(seed, x, yTop, z, gTmp, tLoc, false, false, volcSpit);
                            if (sedSurf.getBlock() != net.minecraft.world.level.block.Blocks.SAND) {
                                chunk.setBlockState(bp, sedSurf, false);
                                var sedSub = SurfaceMaterialResolver.resolveCoastalSediment(seed, x, yTop - 1, z, gTmp, tLoc, true, false, volcSpit);
                                for (int dy = 1; dy <= 2; dy++) {
                                    bp.set(x, yTop - dy, z);
                                    if (chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.SAND)) {
                                        chunk.setBlockState(bp, sedSub, false);
                                    }
                                }
                            }
                            continue;
                        }
                        if (yTop < 62 || yTop > 68) continue;
                        boolean blockedGrassCol;
                        if (useZoneMap) {
                            var cz = zoneMap.at(lx, lz);
                            blockedGrassCol = cz == com.wegener.climate.ClimateZone.SWAMP
                                || cz == com.wegener.climate.ClimateZone.MANGROVE_SWAMP
                                || cz == com.wegener.climate.ClimateZone.STONY_SHORE
                                || cz == com.wegener.climate.ClimateZone.GREAT_MARSH;
                        } else {
                            var colBiome = chunk.getNoiseBiome(x >> 2, yTop >> 2, z >> 2);
                            blockedGrassCol = colBiome.is(net.minecraft.world.level.biome.Biomes.SWAMP)
                                || colBiome.is(net.minecraft.world.level.biome.Biomes.MANGROVE_SWAMP)
                                || colBiome.is(net.minecraft.world.level.biome.Biomes.STONY_SHORE)
                                || colBiome.is(WegenerBiomes.GREAT_MARSH);
                        }
                        if (blockedGrassCol) continue;
                        double h0 = analytics.fhAt(lx, lz);
                        if (h0 < 62.0 || h0 > 68.5) continue;
                        double tLoc = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, 63.0);
                        if (tLoc < -2.0) continue;
                        double[] bi = com.wegener.climate.MacroClimate.coastalBeachInfo(x, z);
                        if (bi[0] <= 0.05 || bi[2] > 24.0 * bi[0]) continue;
                        if (h0 >= 62.5 + 5.8 * bi[0]) continue;
                        double edgeDist = 24.0 * bi[0] - bi[2];
                        double pFeather = edgeDist > 2.2 ? 1.0 : com.wegener.util.GeoMath.sstep01(edgeDist / 2.2);
                        if (pFeather < 1.0) {
                            double fN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xBEAC9L, x, z, 11.0, 2, 0.5);
                            if (pFeather + 0.30 * (fN - 0.5) < 0.50) continue;
                        }
                        analytics.copyGeologyAt(lx, lz, gTmp);
                        chunk.setBlockState(bp, SurfaceMaterialResolver.resolveCoastalSediment(seed, x, yTop, z, gTmp, tLoc, false, false, false), false);
                    }
                }
            }
        }

        // ② 跨区块一致收集重叠本区块的潮间带礁石簇与海蚀立柱
        java.util.List<double[]> mounds = null;   // {rx, rz, radius, height, isStack(0/1), ph1, ph2}
        int gi0 = Math.floorDiv(x0 - 12, REEF_G), gi1 = Math.floorDiv(x0 + 27, REEF_G);
        int gj0 = Math.floorDiv(z0 - 12, REEF_G), gj1 = Math.floorDiv(z0 + 27, REEF_G);
        for (int gj = gj0; gj <= gj1; gj++) {
            for (int gi = gi0; gi <= gi1; gi++) {
                double roll = SurfaceMaterialResolver.colHash01(seed, gi, gj, 3);
                if (roll >= 0.36) continue;
                double sx = (gi + 0.18 + 0.64 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 1)) * REEF_G;
                double sz = (gj + 0.18 + 0.64 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 2)) * REEF_G;
                double mh = MacroTerrain.height(sx, sz);
                if (mh < 54.0 || mh > 71.0) continue;
                if (com.wegener.climate.MacroClimate.temperatureAtHeight(sx, sz, 63.0) <= -1.5) continue;
                if (com.wegener.hydro.MacroHydro.inlandSea(sx, sz)) continue;
                double[] bi = com.wegener.climate.MacroClimate.coastalBeachInfo(sx, sz);
                if (bi[2] > 20.0) continue;
                double h = com.wegener.erosion.MacroErosion.finalHeight(sx, sz);
                if (h < 59.5 || h > 66.2) continue;
                double[] cd = com.wegener.erosion.CoastalDynamics.info(sx, sz);
                boolean eroStack = cd[0] >= 0.38 && cd[5] >= -26.0 && cd[5] <= -3.0 && h >= 58.0 && h <= 63.2;
                boolean headlandZone = !eroStack && bi[1] >= -0.22 && bi[1] <= 0.28 && bi[2] <= 16.0 && h >= 60.0 && h <= 65.5;
                boolean beachShoalZone = !eroStack && bi[0] > 0.15 && bi[2] <= 15.0 && h >= 59.8 && h <= 65.0;
                if (!eroStack && !headlandZone && !beachShoalZone) continue;
                boolean isStack;
                boolean tallEroStack = false;
                if (eroStack && roll < 0.32) {
                    isStack = true;
                    tallEroStack = true;
                } else if (headlandZone && roll < 0.22 && isTrueHeadland(sx, sz)) {
                    isStack = true;
                } else if (beachShoalZone && roll < 0.36
                        && com.wegener.terrain.Relief.fbmPublic(seed ^ 0x2EEF1L, sx, sz, 140, 2, 0.5) > -0.15) {
                    isStack = false;
                } else {
                    continue;
                }
                if (com.wegener.hydro.MacroHydro.isRiverWetColumn(sx, sz)) continue;
                if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(sx, sz) <= 7.0) continue;
                if (com.wegener.erosion.MacroErosion.deltaU(sx, sz) <= 1.2) continue;

                if (mounds == null) mounds = new java.util.ArrayList<>(6);
                double uR = SurfaceMaterialResolver.colHash01(seed, gi, gj, 4);
                double uH = SurfaceMaterialResolver.colHash01(seed, gi, gj, 5);
                double ph1 = 6.283 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 6);
                double ph2 = 6.283 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 7);
                double rMain = tallEroStack ? 2.6 + 2.0 * uR : (isStack ? 2.2 + 1.5 * uR : 2.0 + 1.4 * uR);
                double hMain = tallEroStack ? (62.0 - h) + 9.0 + 9.0 * uH
                    : (isStack ? (Math.max(63.0, h) - h) + 5.0 + 4.0 * uH : 1.4 + 2.2 * uH);
                mounds.add(new double[]{sx, sz, rMain, hMain, isStack ? (tallEroStack ? 2.0 : 1.0) : 0.0, ph1, ph2});

                int nSub = isStack ? 1 + (SurfaceMaterialResolver.colHash01(seed, gi, gj, 8) > 0.5 ? 1 : 0)
                                   : 1 + (int) (SurfaceMaterialResolver.colHash01(seed, gi, gj, 8) * 2.99);
                for (int k = 0; k < nSub; k++) {
                    double ang = 6.283 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 20L + k);
                    double dist = rMain + (isStack ? 1.4 : 1.5) + (isStack ? 1.8 : 3.2) * SurfaceMaterialResolver.colHash01(seed, gi, gj, 30L + k);
                    double rSub = 1.05 + 0.85 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 40L + k);
                    double hSub = 1.0 + 1.3 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 50L + k);
                    mounds.add(new double[]{
                        sx + dist * Math.cos(ang), sz + dist * Math.sin(ang), rSub, hSub, 0.0,
                        6.283 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 60L + k),
                        6.283 * SurfaceMaterialResolver.colHash01(seed, gi, gj, 70L + k)
                    });
                }
            }
        }
        if (mounds == null) return;

        for (double[] md : mounds) {
            double rx = md[0], rz = md[1], rad = md[2], mh = md[3], isStack = md[4], ph1 = md[5], ph2 = md[6];
            double pad = rad * 1.35 + 1.0;
            int minX = Math.max(x0, (int) Math.floor(rx - pad)), maxX = Math.min(x0 + 15, (int) Math.ceil(rx + pad));
            int minZ = Math.max(z0, (int) Math.floor(rz - pad)), maxZ = Math.min(z0 + 15, (int) Math.ceil(rz + pad));
            if (minX > maxX || minZ > maxZ) continue;
            double[] g = com.wegener.terrain.Geology.at(rx, rz);
            boolean volc = g[com.wegener.terrain.Geology.VOLC] >= 0.35;
            boolean carb = !volc && g[com.wegener.terrain.Geology.CARBONATE] >= 0.35;
            double temp = com.wegener.climate.MacroClimate.temperatureAtHeight(rx, rz, 63.0);

            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    double dx = x - rx, dz = z - rz, dist = Math.hypot(dx, dz);
                    double ang = Math.atan2(dz, dx);
                    double shp = 1.0 + 0.18 * Math.cos(2.0 * ang + ph1) + 0.12 * Math.sin(3.0 * ang + ph2);
                    double q = dist / (rad * shp);
                    if (q >= 1.0) continue;
                    if (waterTop[z - z0][x - x0] != WaterFill.NONE) continue;
                    if (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)) continue;
                    if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 4.0) continue;

                    double fh = analytics.fhAt(x - x0, z - z0);
                    int yFloor = Integer.MIN_VALUE;
                    for (int y = (int) Math.ceil(fh) + 2; y >= 56; y--) {
                        bp.set(x, y, z);
                        var st = chunk.getBlockState(bp);
                        if (!st.isAir() && st.getFluidState().isEmpty() && !st.canBeReplaced()) {
                            yFloor = y;
                            break;
                        }
                    }
                    if (yFloor < 58) continue;

                    double prof = isStack > 1.5
                        ? Math.max(0.0, 1.0 - 0.85 * Math.pow(q, 1.45))
                        : isStack > 0.5
                            ? Math.max(0.0, 1.0 - 0.88 * Math.pow(q, 1.55))
                            : Math.max(0.0, 1.0 - Math.pow(q, 1.8));
                    int rockTop = Math.min(isStack > 1.5 ? 82 : 76, (int) Math.floor(yFloor + mh * prof));
                    if (rockTop <= yFloor) continue;
                    for (int y = rockTop + 2; y > rockTop; y--) {
                        bp.set(x, y, z);
                        var up = chunk.getBlockState(bp);
                        if (up.canBeReplaced() && up.getFluidState().isEmpty()) {
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        }
                    }
                    for (int y = yFloor; y <= rockTop; y++) {
                        if (isStack > 1.5 && y > yFloor + 1 && y < rockTop - 2) {
                            double waist = 0.24 * Math.exp(-Math.pow((y - 63.2) / 2.2, 2.0));
                            if (q / Math.max(0.4, 1.0 - waist) >= 1.0) continue;
                        }
                        bp.set(x, y, z);
                        var cur = chunk.getBlockState(bp);
                        if (!cur.isAir() && cur.getFluidState().isEmpty() && y > yFloor) continue;
                        chunk.setBlockState(bp, reefBlock(seed, x, y, z, y == rockTop, volc, carb, temp), false);
                    }
                    int rlx = x - x0, rlz = z - z0;
                    if (rockTop > floorH[rlz][rlx]) floorH[rlz][rlx] = rockTop;
                }
            }
        }
    }

    /** 阶段 2B 海岸动力学地表材质同步：波切岩台、海蚀崖露岩层、低波能潮坪泥滩、障壁岛/沙嘴/前沙丘洁净海沙及浅水潟湖淤泥底质。 */
    private static void coastalDynamicsSurface(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                               net.minecraft.core.BlockPos.MutableBlockPos bp,
                                               int[][] h, int minFloor, int maxFloor, int[][] waterTop,
                                               ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (minFloor > 215 || maxFloor < 57) return;
        double[] cMid = com.wegener.erosion.CoastalDynamics.info(x0 + 8.0, z0 + 8.0);
        double[] c00 = com.wegener.erosion.CoastalDynamics.info(x0, z0);
        double[] c10 = com.wegener.erosion.CoastalDynamics.info(x0 + 15.0, z0);
        double[] c01 = com.wegener.erosion.CoastalDynamics.info(x0, z0 + 15.0);
        double[] c11 = com.wegener.erosion.CoastalDynamics.info(x0 + 15.0, z0 + 15.0);
        double maxAny = 0.0;
        for (double[] c : new double[][]{cMid, c00, c10, c01, c11}) {
            for (int k = 0; k < 5; k++) if (c[k] > maxAny) maxAny = c[k];
        }
        double maxVolcSpit = Math.max(com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x0 + 8.0, z0 + 8.0),
            Math.max(Math.max(com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x0, z0),
                              com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x0 + 15.0, z0)),
                     Math.max(com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x0, z0 + 15.0),
                              com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x0 + 15.0, z0 + 15.0))));
        if (maxAny < 0.22 && maxVolcSpit < 0.22) return;

        long seed = com.wegener.climate.MacroClimate.seed();
        double[] gTmp = new double[12];
        double[] rgTmp = new double[17];
        double[] cdTmp = new double[15];
        double[] h2 = analytics.fhHalo2();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                if (waterTop[lz][lx] != WaterFill.NONE) continue;
                int yTop = h[lz][lx];
                if (yTop < 57 || yTop > 215) continue;
                int x = x0 + lx;
                double[] cd = com.wegener.erosion.CoastalDynamics.infoInto(x, z, cdTmp);
                double er = cd[0], bar = cd[1], spt = cd[2], bdn = cd[3], tfl = cd[4], dCoast = cd[5];
                double dEff = dCoast - cd[10];
                double volcSpitW = maxVolcSpit >= 0.22 ? com.wegener.erosion.CoastalDynamics.volcanoLeeSpitWeight(x, z) : 0.0;
                if (er <= 0.35 && bar <= 0.24 && spt <= 0.28 && bdn <= 0.28 && tfl <= 0.35 && volcSpitW <= 0.22) continue;

                analytics.copyGeologyAt(lx, lz, gTmp);
                double cliffReach = Math.min(54.0, 14.0 + 0.42 * Math.max(0.0, yTop - 63.0));
                double browJit = 2.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xC11FB1L, x, z, 22.0, 2, 0.5);
                if (er > 0.35 && dCoast >= -28.0 && dEff <= cliffReach + browJit) {
                    int xL = lx > 0 ? h[lz][lx - 1] : (int) Math.ceil(h2[(lz + 2) * 20 + (lx + 1)]) - 1;
                    int xR = lx < 15 ? h[lz][lx + 1] : (int) Math.ceil(h2[(lz + 2) * 20 + (lx + 3)]) - 1;
                    int zD = lz > 0 ? h[lz - 1][lx] : (int) Math.ceil(h2[(lz + 1) * 20 + (lx + 2)]) - 1;
                    int zU = lz < 15 ? h[lz + 1][lx] : (int) Math.ceil(h2[(lz + 3) * 20 + (lx + 2)]) - 1;
                    int minNb = Math.min(Math.min(xL, xR), Math.min(zD, zU));
                    double locSlope = Math.hypot(0.5 * (xR - xL), 0.5 * (zU - zD));
                    boolean exposeCliff = yTop <= 72
                        || locSlope >= 0.72
                        || (yTop - minNb) >= 2
                        || dEff <= 8.0 + 0.26 * (yTop - 63.0) + browJit;
                    if (exposeCliff) {
                        analytics.copyReliefGeoAt(lx, lz, rgTmp);
                        int vStage = analytics.hasVolcano && gTmp[com.wegener.terrain.Geology.VOLC] >= 0.35
                            ? SurfaceMaterialResolver.volcanoLithologyStage(x, z) : 0;
                        int yBot = Math.max(58, Math.min(yTop - 3, minNb));
                        for (int y = yTop; y >= yBot; y--) {
                            bp.set(x, y, z);
                            var st = chunk.getBlockState(bp);
                            if (st.isAir() || !st.getFluidState().isEmpty()) continue;
                            var blk = st.getBlock();
                            if (SurfaceBlockPredicates.isExposeSoil(blk, true) || SurfaceBlockPredicates.isHostRock(blk)) {
                                chunk.setBlockState(bp,
                                    SurfaceMaterialResolver.resolveCliffRock(seed, x, y, z, gTmp, rgTmp, true, true, false, 0.0, vStage),
                                    false);
                            }
                        }
                    }
                } else if (bar > 0.24 && yTop >= 57 && yTop <= 61) {
                    double lagW = com.wegener.erosion.CoastalDynamics.lagoonWeight(x, z);
                    if (lagW > 0.25 && chunk.getBlockState(bp.set(x, yTop + 1, z)).is(net.minecraft.world.level.block.Blocks.WATER)) {
                        bp.set(x, yTop, z);
                        var blk = chunk.getBlockState(bp).getBlock();
                        if (blk == net.minecraft.world.level.block.Blocks.SAND
                                || blk == net.minecraft.world.level.block.Blocks.GRAVEL
                                || blk == net.minecraft.world.level.block.Blocks.DIRT
                                || blk == net.minecraft.world.level.block.Blocks.COARSE_DIRT
                                || blk == net.minecraft.world.level.block.Blocks.STONE
                                || blk == net.minecraft.world.level.block.Blocks.GRASS_BLOCK) {
                            double lN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x1A605L, x, z, 18.0, 2, 0.5);
                            var lagB = (lN < 0.44 ? net.minecraft.world.level.block.Blocks.MUD
                                : lN < 0.74 ? net.minecraft.world.level.block.Blocks.CLAY
                                : net.minecraft.world.level.block.Blocks.SAND).defaultBlockState();
                            chunk.setBlockState(bp, lagB, false);
                        }
                    }
                } else if (tfl > 0.35 && yTop >= 60 && yTop <= 65 && dCoast >= -28.0 && dCoast <= 32.0) {
                    double mN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x71D43L, x, z, 16.0, 2, 0.5);
                    var mudB = (mN < 0.56 ? net.minecraft.world.level.block.Blocks.MUD
                        : mN < 0.84 ? net.minecraft.world.level.block.Blocks.CLAY
                        : net.minecraft.world.level.block.Blocks.COARSE_DIRT).defaultBlockState();
                    bp.set(x, yTop, z);
                    var st = chunk.getBlockState(bp);
                    if (!st.isAir() && st.getFluidState().isEmpty() && SurfaceBlockPredicates.isExposeSoil(st, false)) {
                        chunk.setBlockState(bp, mudB, false);
                    }
                } else if ((volcSpitW > 0.22 || bar > 0.28 || spt > 0.28 || (bdn > 0.28 && dCoast >= 6.0 && dCoast <= 36.0))
                        && yTop >= 61 && yTop <= 73) {
                    bp.set(x, yTop, z);
                    var st = chunk.getBlockState(bp);
                    var blk = st.getBlock();
                    if (blk == net.minecraft.world.level.block.Blocks.GRASS_BLOCK
                            || blk == net.minecraft.world.level.block.Blocks.DIRT
                            || blk == net.minecraft.world.level.block.Blocks.COARSE_DIRT
                            || blk == net.minecraft.world.level.block.Blocks.GRAVEL
                            || blk == net.minecraft.world.level.block.Blocks.SAND) {
                        double dN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xD0AE2L, x, z, 14.0, 2, 0.5);
                        boolean foredune = !(volcSpitW > 0.22 || bar > 0.28 || spt > 0.28) && dCoast > 12.0;
                        if (volcSpitW > 0.22 || bar > 0.28 || spt > 0.28 || dCoast <= 26.0 || dN > 0.32) {
                            double temp = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, yTop);
                            boolean forceVolc = volcSpitW > 0.22;
                            var sedSurf = SurfaceMaterialResolver.resolveCoastalSediment(seed, x, yTop, z, gTmp, temp, false, foredune, forceVolc);
                            if (sedSurf.getBlock() != blk) {
                                chunk.setBlockState(bp, sedSurf, false);
                            }
                            if (sedSurf.getBlock() != net.minecraft.world.level.block.Blocks.SAND) {
                                var sedSub = SurfaceMaterialResolver.resolveCoastalSediment(seed, x, yTop - 1, z, gTmp, temp, true, foredune, forceVolc);
                                for (int dy = 1; dy <= 2; dy++) {
                                    bp.set(x, yTop - dy, z);
                                    if (chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.SAND)) {
                                        chunk.setBlockState(bp, sedSub, false);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** 兼容转发至 {@link SurfaceMaterialResolver#resolveCoastalSediment}。 */
    public static net.minecraft.world.level.block.state.BlockState coastalSedimentBlock(
            long seed, int x, int y, int z, double[] g, double temp, boolean subsurface, boolean foredune) {
        return SurfaceMaterialResolver.resolveCoastalSediment(seed, x, y, z, g, temp, subsurface, foredune, false);
    }

    public static net.minecraft.world.level.block.state.BlockState coastalSedimentBlock(
            long seed, int x, int y, int z, double[] g, double temp, boolean subsurface, boolean foredune, boolean forceVolcanic) {
        return SurfaceMaterialResolver.resolveCoastalSediment(seed, x, y, z, g, temp, subsurface, foredune, forceVolcanic);
    }

    private static boolean isTrueHeadland(double sx, double sz) {
        int seaCount = 0;
        double maxLandH = -1e9;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            double h = com.wegener.erosion.MacroErosion.finalHeight(sx + 22.0 * Math.cos(a), sz + 22.0 * Math.sin(a));
            if (h < 62.2) seaCount++;
            if (h > maxLandH) maxLandH = h;
        }
        return seaCount >= 5 && maxLandH >= 67.5;
    }

    private static net.minecraft.world.level.block.state.BlockState reefBlock(
            long seed, int x, int y, int z, boolean topFace, boolean volc, boolean carb, double temp) {
        double r = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x2EEFB1L, x + y * 0.5, z - y * 0.5, 10.0, 2, 0.5);
        if (!volc && temp >= 2.0 && y <= 63 && r < 0.44) {
            return net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        }
        if (volc) {
            int vStage = SurfaceMaterialResolver.volcanoLithologyStage(x, z);
            if (vStage == 10 || vStage == 11 || vStage == 20) {
                return (r < 0.42 ? net.minecraft.world.level.block.Blocks.BLACKSTONE
                    : r < 0.78 ? net.minecraft.world.level.block.Blocks.BASALT
                    : net.minecraft.world.level.block.Blocks.TUFF).defaultBlockState();
            }
            if (temp >= 2.0 && y <= 63 && r < 0.24) {
                return net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            }
            return (r < 0.46 ? net.minecraft.world.level.block.Blocks.ANDESITE
                : r < 0.80 ? net.minecraft.world.level.block.Blocks.TUFF
                : net.minecraft.world.level.block.Blocks.STONE).defaultBlockState();
        }
        if (carb) {
            return (r < 0.48 ? net.minecraft.world.level.block.Blocks.CALCITE
                : r < 0.78 ? net.minecraft.world.level.block.Blocks.STONE
                : net.minecraft.world.level.block.Blocks.ANDESITE).defaultBlockState();
        }
        return (r < 0.38 ? net.minecraft.world.level.block.Blocks.ANDESITE
            : r < 0.76 ? net.minecraft.world.level.block.Blocks.STONE
            : net.minecraft.world.level.block.Blocks.TUFF).defaultBlockState();
    }

    /**
     * 温暖湿润碳酸盐潮间带溶蚀海蚀凹槽（Tidal Notch）：
     * 仅在温暖湿润、非内陆海且非火山区的碳酸盐灰岩海岸崖脚（yFloor >= 65 紧邻 y=62 海水）刻出 1 格波浪底蚀凹槽，并铺陈方解石/灰岩/滴水石露头。
     */
    private static void marineKarstNotches(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                           net.minecraft.core.BlockPos.MutableBlockPos bp,
                                           int[][] h, int maxFloor, ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (maxFloor < 65) return;
        double h00 = MacroTerrain.height(x0, z0), h10 = MacroTerrain.height(x0 + 15.0, z0);
        double h01 = MacroTerrain.height(x0, z0 + 15.0), h11 = MacroTerrain.height(x0 + 15.0, z0 + 15.0);
        double hC = MacroTerrain.height(x0 + 8.0, z0 + 8.0);
        double minH = Math.min(hC, Math.min(Math.min(h00, h10), Math.min(h01, h11)));
        double maxH = Math.max(hC, Math.max(Math.max(h00, h10), Math.max(h01, h11)));
        if (minH > 80.0 || maxH < 58.0) return;

        long seed = com.wegener.climate.MacroClimate.seed();
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        double[] gTmp = new double[12];
        for (int lz = 0; lz <= 15; lz++) {
            for (int lx = 0; lx <= 15; lx++) {
                int yTop = h[lz][lx];
                if (yTop < 65) continue;
                int x = x0 + lx, z = z0 + lz;
                boolean seaNeighbor = false;
                for (int[] d : dirs4) {
                    int nx = lx + d[0], nz = lz + d[1];
                    boolean isWater;
                    if (nx >= 0 && nx < 16 && nz >= 0 && nz < 16) {
                        int nbH = h[nz][nx];
                        if (nbH > 62) continue;
                        bp.set(x + d[0], 62, z + d[1]);
                        isWater = chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.WATER);
                    } else {
                        isWater = analytics.fhWithHalo(nx, nz) <= 62.0
                            && !com.wegener.hydro.MacroHydro.inlandSea(x + d[0], z + d[1]);
                    }
                    if (isWater) {
                        seaNeighbor = true;
                        break;
                    }
                }
                if (!seaNeighbor) continue;
                analytics.copyGeologyAt(lx, lz, gTmp);
                if (gTmp[com.wegener.terrain.Geology.VOLC] >= 0.35 || gTmp[com.wegener.terrain.Geology.CARBONATE] < 0.30) continue;
                if (com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, 63.0) < 8.0) continue;
                if (com.wegener.climate.MacroClimate.precipitation(x, z) < 0.34) continue;
                if (com.wegener.hydro.MacroHydro.inlandSea(x, z)) continue;
                if (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)) continue;

                bp.set(x, 61, z);
                var stFloor = chunk.getBlockState(bp);
                if (!stFloor.blocksMotion()) continue;
                chunk.setBlockState(bp, karstNotchBlock(seed, x, 61, z, true), false);

                bp.set(x, 63, z);
                var stRoof = chunk.getBlockState(bp);
                if (stRoof.is(net.minecraft.world.level.block.Blocks.SAND)
                        || stRoof.is(net.minecraft.world.level.block.Blocks.RED_SAND)
                        || stRoof.is(net.minecraft.world.level.block.Blocks.GRAVEL)) {
                    chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.CALCITE.defaultBlockState(), false);
                }

                bp.set(x, 62, z);
                chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), false);

                for (int y = 63; y <= Math.min(65, yTop); y++) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (!st.isAir() && st.getFluidState().isEmpty() && SurfaceBlockPredicates.isTableReplaceable(st, true)) {
                        chunk.setBlockState(bp, karstNotchBlock(seed, x, y, z, y == 63), false);
                    }
                }
            }
        }
    }

    private static net.minecraft.world.level.block.state.BlockState karstNotchBlock(
            long seed, int x, int y, int z, boolean wetLine) {
        double r = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xCA4588L, x + y * 0.5, z, 10.0, 2, 0.5);
        if (wetLine && r < 0.32) return net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        if (r < 0.56) return net.minecraft.world.level.block.Blocks.CALCITE.defaultBlockState();
        if (r < 0.78) return net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        return net.minecraft.world.level.block.Blocks.ANDESITE.defaultBlockState();
    }

    private static final int WT_UNSET = Integer.MIN_VALUE + 1;

    private static int cachedWT(int[][] wtPad, int x0, int z0, int lx, int lz) {
        int i = lx + 2, j = lz + 2;
        int v = wtPad[j][i];
        if (v == WT_UNSET) {
            v = ChunkAnalyticsCache.waterTopAt(x0 + lx, z0 + lz);
            wtPad[j][i] = v;
        }
        return v;
    }

    /**
     * 0131 陡坎岩面与碎石裙裸露：构造陡坎/峡谷壁等陡坡剥离表土（草皮/泥土/沙），按地质岩性与斑块噪声裸露岩石地层与碎石；
     * 后续 {@link #applyBiomeDecoration} 自然不在岩石上刷植被，实现崖面破碎林冠/植被间隙，平坦/海洋区块零额外求解开销。
     */
    private static void steepSlopeExposure(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                           net.minecraft.core.BlockPos.MutableBlockPos bp,
                                           int[][] h, int minH, int maxH, int[][] waterTop,
                                           ChunkAnalyticsCache.ChunkAnalytics analytics,
                                           SurfaceZoneMap zoneMap) {
        boolean subSeaCand = minH < 64 && analytics.hasSubSeaBasin;
        if (maxH < 64 && !subSeaCand) return;
        if (maxH - minH <= 2) {
            boolean edgeCliff = false;
            int[] ilx = {-1, 16, -1, 16, -1, 16, 0, 7, 15, 0, 7, 15};
            int[] ilz = {0, 0, 7, 7, 15, 15, -1, -1, -1, 16, 16, 16};
            for (int k = 0; k < 12; k++) {
                int eh = (int) Math.ceil(ChunkAnalyticsCache.fhAt(x0 + ilx[k], z0 + ilz[k])) - 1;
                if (maxH - eh >= 3 || eh - minH >= 3) {
                    edgeCliff = true;
                    break;
                }
            }
            if (!edgeCliff) return;
        }
        double[] h2 = analytics.fhHalo2();
        int[][] wtPad = new int[20][20];
        for (int[] row : wtPad) java.util.Arrays.fill(row, WT_UNSET);
        for (int lz = 0; lz < 16; lz++) System.arraycopy(waterTop[lz], 0, wtPad[lz + 2], 2, 16);
        long seed = com.wegener.climate.MacroClimate.seed();
        double[] gTmp = new double[12];
        double[] rgTmp = new double[17];
        for (int lz = 0; lz < 16; lz++) {
            int row2 = (lz + 2) * 20;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = h[lz][lx];
                if (y0 < 64 && !subSeaCand) continue;
                if (waterTop[lz][lx] != WaterFill.NONE) continue;
                int x = x0 + lx, z = z0 + lz;
                if (y0 < 64 && WaterFill.columnSeaOrInlandTop(x, z, analytics.fhAt(lx, lz), 63) != WaterFill.NONE) {
                    continue;
                }
                int ym = lx > 0 ? h[lz][lx - 1] : (int) Math.ceil(h2[row2 + (lx + 1)]) - 1;
                int yp = lx < 15 ? h[lz][lx + 1] : (int) Math.ceil(h2[row2 + (lx + 3)]) - 1;
                int zm = lz > 0 ? h[lz - 1][lx] : (int) Math.ceil(h2[(lz + 1) * 20 + (lx + 2)]) - 1;
                int zp = lz < 15 ? h[lz + 1][lx] : (int) Math.ceil(h2[(lz + 3) * 20 + (lx + 2)]) - 1;
                int wXm = cachedWT(wtPad, x0, z0, lx - 1, lz);
                int wXp = cachedWT(wtPad, x0, z0, lx + 1, lz);
                int wZm = cachedWT(wtPad, x0, z0, lx, lz - 1);
                int wZp = cachedWT(wtPad, x0, z0, lx, lz + 1);
                int cYm = wXm != WaterFill.NONE ? Math.max(ym, wXm) : ym;
                int cYp = wXp != WaterFill.NONE ? Math.max(yp, wXp) : yp;
                int cZm = wZm != WaterFill.NONE ? Math.max(zm, wZm) : zm;
                int cZp = wZp != WaterFill.NONE ? Math.max(zp, wZp) : zp;
                int dMax = Math.max(Math.max(Math.abs(y0 - cYm), Math.abs(y0 - cYp)),
                                    Math.max(Math.abs(y0 - cZm), Math.abs(y0 - cZp)));
                int ym2 = lx >= 2 ? h[lz][lx - 2] : (int) Math.ceil(h2[row2 + lx]) - 1;
                int yp2 = lx <= 13 ? h[lz][lx + 2] : (int) Math.ceil(h2[row2 + (lx + 4)]) - 1;
                int zm2 = lz >= 2 ? h[lz - 2][lx] : (int) Math.ceil(h2[lz * 20 + (lx + 2)]) - 1;
                int zp2 = lz <= 13 ? h[lz + 2][lx] : (int) Math.ceil(h2[(lz + 4) * 20 + (lx + 2)]) - 1;
                int wXm2 = cachedWT(wtPad, x0, z0, lx - 2, lz);
                int wXp2 = cachedWT(wtPad, x0, z0, lx + 2, lz);
                int wZm2 = cachedWT(wtPad, x0, z0, lx, lz - 2);
                int wZp2 = cachedWT(wtPad, x0, z0, lx, lz + 2);
                if (dMax == 0
                        && Math.abs(Math.max(yp2, wXp2 != WaterFill.NONE ? wXp2 : yp2) - Math.max(ym2, wXm2 != WaterFill.NONE ? wXm2 : ym2)) < 4
                        && Math.abs(Math.max(zp2, wZp2 != WaterFill.NONE ? wZp2 : zp2) - Math.max(zm2, wZm2 != WaterFill.NONE ? wZm2 : zm2)) < 4) {
                    continue;
                }
                double hXm = 0.0, hXp = 0.0, hZm = 0.0, hZp = 0.0;
                if (dMax > 0) {
                    hXm = h2[row2 + (lx + 1)];
                    hXp = h2[row2 + (lx + 3)];
                    hZm = h2[(lz + 1) * 20 + (lx + 2)];
                    hZp = h2[(lz + 3) * 20 + (lx + 2)];
                }
                bp.set(x, y0, z);
                var topCur = chunk.getBlockState(bp).getBlock();
                boolean isSand = topCur == net.minecraft.world.level.block.Blocks.SAND
                    || topCur == net.minecraft.world.level.block.Blocks.RED_SAND;
                int[] det = SurfaceMaterialResolver.evalSteepExposureDetail(
                    x, z, y0,
                    ym, yp, zm, zp,
                    hXm, hXp, hZm, hZp,
                    wXm, wXp, wZm, wZp,
                    true,
                    ym2, yp2, zm2, zp2,
                    wXm2, wXp2, wZm2, wZp2,
                    isSand);
                if (det == null) continue;
                if (zoneMap != null && zoneMap.allKnownBiomes) {
                    if (zoneMap.hasBadlandsOrCaldera) {
                        var cz = zoneMap.at(lx, lz);
                        if (cz != null && cz.isBadlands()) continue;
                    }
                } else {
                    var steepBiome = chunk.getNoiseBiome(x >> 2, y0 >> 2, z >> 2);
                    if (steepBiome.is(net.minecraft.world.level.biome.Biomes.BADLANDS)
                            || steepBiome.is(net.minecraft.world.level.biome.Biomes.ERODED_BADLANDS)
                            || steepBiome.is(net.minecraft.world.level.biome.Biomes.WOODED_BADLANDS)) {
                        continue;
                    }
                }
                boolean steepRock = det[0] >= 2;
                int yBot = det[1];
                double patch = det[2] * 0.0001;
                analytics.copyGeologyAt(lx, lz, gTmp);
                analytics.copyReliefGeoAt(lx, lz, rgTmp);
                int vStage = analytics.hasVolcano && gTmp[com.wegener.terrain.Geology.VOLC] >= 0.35
                    ? SurfaceMaterialResolver.volcanoLithologyStage(x, z) : 0;
                for (int y = y0; y >= yBot; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir() || !st.getFluidState().isEmpty()) continue;
                    var blk = st.getBlock();
                    if (!SurfaceBlockPredicates.isExposeSoil(blk, steepRock)
                            && !(steepRock && SurfaceBlockPredicates.isHostRock(blk))) continue;
                    chunk.setBlockState(bp,
                        SurfaceMaterialResolver.resolveCliffRock(seed, x, y, z, gTmp, rgTmp, steepRock, steepRock, false, patch, vStage),
                        false);
                }
            }
        }
    }

    /**
     * 自上而下真实风化剖面（Jenny 1941 / Heimsath 1997：O/A 表土 → B 底土 → C 腐岩/母岩碎屑 → R 新鲜基岩）：
     * 覆盖全部 5 类母岩省，由温度/降水化学风化率、母岩抗蚀性与局地坡度共同决定土壤深度 {@code dSoil} 与腐岩厚度 {@code dReg}；
     * C/R 层下方一切残余原版 {@code DIRT} 全部清回 {@code STONE}（交后续 {@code paintSubsurfaceSkinOnly}/{@code paintSubsurfaceLithology} 涂为连续母岩），
     * 根除倒置“硬岩压泥土”夹层；同时在非沉积基岩沙漠下将风成沙收束至浅盖层，让基岩/腐岩直接衔接。
     */
    private static void applyWeatheringProfile(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                               net.minecraft.core.BlockPos.MutableBlockPos bp,
                                               int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                               ChunkAnalyticsCache.ChunkAnalytics analytics) {
        boolean subSeaCand = analytics.hasSubSeaBasin;
        if (maxFloor < 62 && !subSeaCand) return;

        double[] gTmp = new double[12];
        double[] tp = new double[2];
        boolean climateInit = false;
        boolean hasHigh = maxFloor > 100;
        double tBase00 = 0.0, tBase10 = 0.0, tBase01 = 0.0, tBase11 = 0.0;
        double lapse00 = 0.0, lapse10 = 0.0, lapse01 = 0.0, lapse11 = 0.0;
        double p00 = 0.0, p10 = 0.0, p01 = 0.0, p11 = 0.0;
        double plat00 = 0.0, plat10 = 0.0, plat01 = 0.0, plat11 = 0.0;

        double[] h2 = analytics.fhHalo2();
        long seed = com.wegener.climate.MacroClimate.seed();
        int minBuildY = chunk.getMinBuildHeight() + 5;
        var stoneSt = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int row2 = (lz + 2) * 20;
            double fz = lz * (1.0 / 16.0);
            for (int lx = 0; lx < 16; lx++) {
                int y0 = floorH[lz][lx];
                if (y0 < 62 && !subSeaCand) continue;
                if (y0 > 180 || waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                int x = x0 + lx;
                if (y0 < 62 && WaterFill.columnSeaOrInlandTop(x, z, analytics.fhAt(lx, lz), 63) != WaterFill.NONE) {
                    continue;
                }
                bp.set(x, y0, z);
                var topSt = chunk.getBlockState(bp);
                boolean isSoilTop = SurfaceBlockPredicates.isSoilTop(topSt);
                boolean isDesertSand = !isSoilTop && y0 >= 66
                    && (topSt.is(net.minecraft.world.level.block.Blocks.SAND)
                        || topSt.is(net.minecraft.world.level.block.Blocks.RED_SAND));
                if (!isSoilTop && !isDesertSand) continue;

                if (!climateInit) {
                    climateInit = true;
                    final double hA = 63.01, hB = 100.0, invDh = 1.0 / (hB - hA);
                    com.wegener.climate.MacroClimate.tempAndPrecip(x0, z0, hA, tp);
                    double tA = tp[0]; p00 = tp[1];
                    double tB = com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0, hB);
                    lapse00 = (tA - tB) * invDh;
                    tBase00 = tA + lapse00 * 0.01;
                    if (hasHigh) {
                        plat00 = com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0, 140.0)
                            - (tBase00 - lapse00 * 77.0);
                    }
                    com.wegener.climate.MacroClimate.tempAndPrecip(x0 + 16.0, z0, hA, tp);
                    tA = tp[0]; p10 = tp[1];
                    tB = com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 16.0, z0, hB);
                    lapse10 = (tA - tB) * invDh;
                    tBase10 = tA + lapse10 * 0.01;
                    if (hasHigh) {
                        plat10 = com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 16.0, z0, 140.0)
                            - (tBase10 - lapse10 * 77.0);
                    }
                    com.wegener.climate.MacroClimate.tempAndPrecip(x0, z0 + 16.0, hA, tp);
                    tA = tp[0]; p01 = tp[1];
                    tB = com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0 + 16.0, hB);
                    lapse01 = (tA - tB) * invDh;
                    tBase01 = tA + lapse01 * 0.01;
                    if (hasHigh) {
                        plat01 = com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0 + 16.0, 140.0)
                            - (tBase01 - lapse01 * 77.0);
                    }
                    com.wegener.climate.MacroClimate.tempAndPrecip(x0 + 16.0, z0 + 16.0, hA, tp);
                    tA = tp[0]; p11 = tp[1];
                    tB = com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 16.0, z0 + 16.0, hB);
                    lapse11 = (tA - tB) * invDh;
                    tBase11 = tA + lapse11 * 0.01;
                    if (hasHigh) {
                        plat11 = com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 16.0, z0 + 16.0, 140.0)
                            - (tBase11 - lapse11 * 77.0);
                    }
                }

                analytics.copyGeologyAt(lx, lz, gTmp);
                byte dom;
                if (gTmp[com.wegener.terrain.Geology.VOLC] >= 0.35) dom = 1;
                else if (gTmp[com.wegener.terrain.Geology.CARBONATE] >= 0.35
                        && !(gTmp[com.wegener.terrain.Geology.SED] >= 0.35 && gTmp[com.wegener.terrain.Geology.ARID] >= 0.55)) dom = 2;
                else if (gTmp[com.wegener.terrain.Geology.SED] >= 0.35) dom = 3;
                else if (gTmp[com.wegener.terrain.Geology.FOLDBELT] >= 0.30 || gTmp[com.wegener.terrain.Geology.SUTURE] >= 0.30) dom = 4;
                else dom = 5;

                double fx = lx * (1.0 / 16.0);
                double tBase = (tBase00 + (tBase01 - tBase00) * fz)
                    + ((tBase10 + (tBase11 - tBase10) * fz) - (tBase00 + (tBase01 - tBase00) * fz)) * fx;
                double lapse = (lapse00 + (lapse01 - lapse00) * fz)
                    + ((lapse10 + (lapse11 - lapse10) * fz) - (lapse00 + (lapse01 - lapse00) * fz)) * fx;
                double prec = (p00 + (p01 - p00) * fz)
                    + ((p10 + (p11 - p10) * fz) - (p00 + (p01 - p00) * fz)) * fx;
                double plat = 0.0;
                if (hasHigh && y0 > 100) {
                    double plL = plat00 + (plat01 - plat00) * fz;
                    double plR = plat10 + (plat11 - plat10) * fz;
                    plat = (plL + (plR - plL) * fx) * com.wegener.util.GeoMath.sstep01((y0 - 100.0) / 40.0);
                }
                double temp = tBase - lapse * Math.max(0.0, y0 - 63.0) + plat;
                int ym = lx > 0 ? floorH[lz][lx - 1] : (int) Math.ceil(h2[row2 + (lx + 1)]) - 1;
                int yp = lx < 15 ? floorH[lz][lx + 1] : (int) Math.ceil(h2[row2 + (lx + 3)]) - 1;
                int zm = lz > 0 ? floorH[lz - 1][lx] : (int) Math.ceil(h2[(lz + 1) * 20 + (lx + 2)]) - 1;
                int zp = lz < 15 ? floorH[lz + 1][lx] : (int) Math.ceil(h2[(lz + 3) * 20 + (lx + 2)]) - 1;
                int dMax = Math.max(Math.max(Math.abs(y0 - ym), Math.abs(y0 - yp)),
                                    Math.max(Math.abs(y0 - zm), Math.abs(y0 - zp)));

                if (isDesertSand) {
                    // 干旱非沉积基岩沙漠（克拉通/火山/灰岩/褶皱带）保留浅薄风成沙盖层，下方直接转为腐岩与真实基岩
                    if (dom == 3 || prec >= 0.32) continue;
                    int dSand = dMax >= 2 ? 1 : (dMax == 1 ? 2 : 3);
                    double rReg = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x9E0501L, x, z, 14.0, 2, 0.5);
                    var regBlk = switch (dom) {
                        case 1 -> rReg < 0.55 ? net.minecraft.world.level.block.Blocks.TUFF : net.minecraft.world.level.block.Blocks.BASALT;
                        case 2 -> rReg < 0.58 ? net.minecraft.world.level.block.Blocks.CALCITE : net.minecraft.world.level.block.Blocks.ANDESITE;
                        case 4 -> rReg < 0.55 ? net.minecraft.world.level.block.Blocks.ANDESITE : net.minecraft.world.level.block.Blocks.TUFF;
                        default -> rReg < 0.52 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.GRANITE;
                    };
                    for (int d = dSand + 1; d <= 6; d++) {
                        int y = y0 - d;
                        if (y < minBuildY) break;
                        bp.set(x, y, z);
                        var cur = chunk.getBlockState(bp);
                        if (!cur.is(net.minecraft.world.level.block.Blocks.SAND)
                                && !cur.is(net.minecraft.world.level.block.Blocks.RED_SAND)
                                && !cur.is(net.minecraft.world.level.block.Blocks.DIRT)
                                && !cur.is(net.minecraft.world.level.block.Blocks.COARSE_DIRT)) {
                            continue;
                        }
                        chunk.setBlockState(bp, d == dSand + 1 ? regBlk.defaultBlockState() : stoneSt, false);
                    }
                    continue;
                }

                // Heimsath (1997) 化学风化产土与坡面蠕移剥蚀平衡
                double chemW = com.wegener.util.GeoMath.sstep01((temp + 4.0) / 26.0)
                    * com.wegener.util.GeoMath.sstep01((prec - 0.08) / 0.57);
                double lithW = switch (dom) {
                    case 3 -> 0.95; // 碎屑沉积岩最易风化成深厚土壤
                    case 1 -> 0.78; // 火山灰/玄武岩易风化为肥沃火山灰土
                    case 2 -> 0.72; // 碳酸盐溶蚀红壤/石灰土
                    case 4 -> 0.60; // 褶皱带变质岩
                    default -> 0.48; // 结晶花岗岩克拉通抗风化最强
                };
                double slopeFactor = 1.0 / (1.0 + 0.85 * dMax * dMax);
                double rSub = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x9E0501L, x, z, 12.0, 2, 0.5);
                int dSoil = Math.max(0, Math.min(3, (int) Math.floor((0.60 + 2.30 * chemW * (0.45 + 0.55 * lithW)) * slopeFactor + 0.35 * rSub)));
                int dReg = dMax >= 3 ? 0 : (chemW >= 0.42 && dMax <= 1 ? 2 : 1);
                boolean warm = temp >= 14.0;
                boolean arid = prec < 0.28;

                // B 层（风化粘土/壤土底土，严格软于 C 层与基岩）
                var bBlk = switch (dom) {
                    case 1 -> (warm && !arid)
                        ? (rSub < 0.55 ? net.minecraft.world.level.block.Blocks.ROOTED_DIRT : net.minecraft.world.level.block.Blocks.DIRT)
                        : (rSub < 0.55 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.DIRT);
                    case 2 -> warm
                        ? (rSub < 0.58 ? net.minecraft.world.level.block.Blocks.TERRACOTTA : net.minecraft.world.level.block.Blocks.COARSE_DIRT)
                        : (rSub < 0.55 ? net.minecraft.world.level.block.Blocks.DIRT : net.minecraft.world.level.block.Blocks.COARSE_DIRT);
                    case 3 -> arid
                        ? (rSub < 0.55 ? net.minecraft.world.level.block.Blocks.PACKED_MUD : net.minecraft.world.level.block.Blocks.COARSE_DIRT)
                        : net.minecraft.world.level.block.Blocks.DIRT;
                    default -> (chemW < 0.32 || rSub < 0.45)
                        ? net.minecraft.world.level.block.Blocks.COARSE_DIRT
                        : net.minecraft.world.level.block.Blocks.DIRT;
                };
                // C 层（半风化腐岩/母岩碎屑过渡带）
                var cBlk = switch (dom) {
                    case 1 -> rSub < 0.58 ? net.minecraft.world.level.block.Blocks.TUFF : net.minecraft.world.level.block.Blocks.COARSE_DIRT;
                    case 2 -> rSub < 0.55 ? net.minecraft.world.level.block.Blocks.ANDESITE : net.minecraft.world.level.block.Blocks.CALCITE;
                    case 3 -> rSub < 0.55 ? net.minecraft.world.level.block.Blocks.PACKED_MUD : net.minecraft.world.level.block.Blocks.COARSE_DIRT;
                    case 4 -> rSub < 0.55 ? net.minecraft.world.level.block.Blocks.TUFF : net.minecraft.world.level.block.Blocks.COARSE_DIRT;
                    default -> rSub < 0.50 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.GRANITE;
                };

                // 严格自上而下写入：d ∈ [1..dSoil] B层 -> d ∈ [dSoil+1..dSoil+dReg] C层 -> d > dSoil+dReg 全部清回 STONE（杜绝倒置夹层）
                for (int d = 1; d <= 6; d++) {
                    int y = y0 - d;
                    if (y < minBuildY) break;
                    bp.set(x, y, z);
                    var cur = chunk.getBlockState(bp);
                    boolean isVanillaSoil = cur.is(net.minecraft.world.level.block.Blocks.DIRT)
                        || cur.is(net.minecraft.world.level.block.Blocks.COARSE_DIRT);
                    if (!isVanillaSoil && !(d <= dSoil + dReg && cur.is(net.minecraft.world.level.block.Blocks.STONE))) {
                        continue;
                    }
                    if (d <= dSoil) {
                        chunk.setBlockState(bp, bBlk.defaultBlockState(), false);
                    } else if (d <= dSoil + dReg) {
                        chunk.setBlockState(bp, cBlk.defaultBlockState(), false);
                    } else if (isVanillaSoil) {
                        chunk.setBlockState(bp, stoneSt, false);
                    }
                }

                // 缓坡（dMax >= 1，平地全绿）偶发 C 层母岩碎屑露头斑块
                if (dMax < 1 || !topSt.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)) continue;
                double patch = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x9E0502L, x, z, 18.0, 2, 0.5);
                if (patch <= 0.78) continue;
                double rTop = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x9E0503L, x, z, 9.0, 2, 0.5);
                var topBlk = switch (dom) {
                    case 1 -> rTop < 0.58 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.TUFF;
                    case 2 -> warm
                        ? (rTop < 0.58 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.TERRACOTTA)
                        : (rTop < 0.58 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.CALCITE);
                    case 3 -> rTop < 0.62 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.PACKED_MUD;
                    default -> rTop < 0.62 ? net.minecraft.world.level.block.Blocks.COARSE_DIRT : net.minecraft.world.level.block.Blocks.GRAVEL;
                };
                chunk.setBlockState(bp.set(x, y0, z), topBlk.defaultBlockState(), false);
            }
        }
    }

    /**
     * 恶地三群系表层精细分异（与 {@code overworld.json} / {@link SurfaceMaterialResolver} 分流互补，带 4×4 群系极速早退）：
     * <ul>
     *   <li>{@code eroded_badlands}：近乎彻底剥除 {@code y >= 64} 浮红沙，裸露全高程彩色条带陶瓦与高硬度（{@code strataHardness >= 0.72}）红砂岩/平滑红砂岩硬帽岩阶；</li>
     *   <li>{@code badlands}：保留宽阔低谷红沙/红砂岩裙带，在高台阶陡壁露红砂岩硬岩脊；</li>
     *   <li>{@code wooded_badlands}：缓坡平顶（{@code y >= 95}）保留草土/粗泥土林盖，四向陡壁对称剥露条带陶瓦与红砂岩悬崖。</li>
     * </ul>
     */
    private static void badlandsSurfaceDifferentiation(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                                       net.minecraft.core.BlockPos.MutableBlockPos bp,
                                                       int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                                       ChunkAnalyticsCache.ChunkAnalytics analytics,
                                                       SurfaceZoneMap zoneMap) {
        if (maxFloor < 63 || !zoneMap.hasBadlandsOrCaldera) return;

        double[] h2 = analytics.fhHalo2();
        long seed = com.wegener.climate.MacroClimate.seed();
        var redSandstone = net.minecraft.world.level.block.Blocks.RED_SANDSTONE.defaultBlockState();
        var smoothRedSandstone = net.minecraft.world.level.block.Blocks.SMOOTH_RED_SANDSTONE.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int row2 = (lz + 2) * 20;
            for (int lx = 0; lx < 16; lx++) {
                var zCol = zoneMap.at(lx, lz);
                byte tag = zCol == com.wegener.climate.ClimateZone.ERODED_BADLANDS ? (byte) 2
                    : (zCol == com.wegener.climate.ClimateZone.BADLANDS ? (byte) 1
                        : (zCol == com.wegener.climate.ClimateZone.WOODED_BADLANDS ? (byte) 3 : (byte) 0));
                if (tag == 0) continue;
                int y0 = floorH[lz][lx];
                if (y0 < 63 || waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                int x = x0 + lx;
                if (com.wegener.terrain.Relief.tablelandGate(x, z) > 0.25) continue;

                int ym = lx > 0 ? floorH[lz][lx - 1] : (int) Math.ceil(h2[row2 + (lx + 1)]) - 1;
                int yp = lx < 15 ? floorH[lz][lx + 1] : (int) Math.ceil(h2[row2 + (lx + 3)]) - 1;
                int zm = lz > 0 ? floorH[lz - 1][lx] : (int) Math.ceil(h2[(lz + 1) * 20 + (lx + 2)]) - 1;
                int zp = lz < 15 ? floorH[lz + 1][lx] : (int) Math.ceil(h2[(lz + 3) * 20 + (lx + 2)]) - 1;
                int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
                int dMax = Math.max(Math.max(Math.abs(y0 - ym), Math.abs(y0 - yp)),
                                    Math.max(Math.abs(y0 - zm), Math.abs(y0 - zp)));
                double slope = 0.5 * Math.hypot(yp - ym, zp - zm);

                if (tag == 2) {
                    // eroded_badlands：剥露浮沙 + 按 3D 真实岩层硬度刷出红砂岩硬帽岩阶，顶部至谷底全彩条带
                    int yBot = Math.max(63, Math.min(y0 - 3, minNb));
                    double concave = 0.25 * (ym + yp + zm + zp) - y0;
                    for (int y = y0; y >= yBot; y--) {
                        bp.set(x, y, z);
                        var st = chunk.getBlockState(bp);
                        if (st.isAir() || !st.getFluidState().isEmpty() || st.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;
                        double hard = com.wegener.terrain.Geology.strataHardness(x, z, y);
                        if (y == y0 && st.is(net.minecraft.world.level.block.Blocks.RED_SAND)) {
                            boolean tinyPocket = y0 < 72 && slope <= 0.25 && concave >= 0.35
                                && (0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xE20D01L, x, z, 11.0, 2, 0.5)) > 0.65;
                            if (!tinyPocket) {
                                chunk.setBlockState(bp, hard >= 0.68
                                    ? (hard >= 0.80 ? smoothRedSandstone : redSandstone)
                                    : SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, y, z), false);
                            }
                            continue;
                        }
                        if (y >= 64 && (SurfaceBlockPredicates.isBadlandsTerracotta(st) || st.is(net.minecraft.world.level.block.Blocks.RED_SAND)
                                || SurfaceBlockPredicates.isHostRock(st))) {
                            if (hard >= 0.72) {
                                chunk.setBlockState(bp, hard >= 0.82 ? smoothRedSandstone : redSandstone, false);
                            } else if (st.is(net.minecraft.world.level.block.Blocks.RED_SAND)) {
                                chunk.setBlockState(bp, redSandstone, false);
                            }
                        }
                    }
                } else if (tag == 1) {
                    // badlands：低谷保留宽阔红沙/红砂岩裙，高台阶陡坡露出硬红砂岩岩阶
                    if (dMax >= 1 && y0 >= 74) {
                        int yBot = Math.max(64, Math.min(y0 - 2, minNb));
                        for (int y = y0; y >= yBot; y--) {
                            if (y == y0 && slope < 0.75) continue;
                            bp.set(x, y, z);
                            var st = chunk.getBlockState(bp);
                            if (st.isAir() || !st.getFluidState().isEmpty() || st.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;
                            if (com.wegener.terrain.Geology.strataHardness(x, z, y) >= 0.78
                                    && (SurfaceBlockPredicates.isBadlandsTerracotta(st) || st.is(net.minecraft.world.level.block.Blocks.RED_SAND))) {
                                chunk.setBlockState(bp, redSandstone, false);
                            }
                        }
                    }
                } else {
                    // wooded_badlands：平顶（y >= 95 且缓坡）保留草土林帽，陡崖四向对称剥露条带陶瓦与红砂岩
                    if (slope > 0.65 || dMax >= 2) {
                        int yBot = Math.max(63, Math.min(y0 - 3, minNb));
                        for (int y = y0; y >= yBot; y--) {
                            bp.set(x, y, z);
                            var st = chunk.getBlockState(bp);
                            if (st.isAir() || !st.getFluidState().isEmpty() || st.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;
                            if (SurfaceBlockPredicates.isSoilTop(st)
                                    || st.is(net.minecraft.world.level.block.Blocks.PACKED_MUD)) {
                                double hard = com.wegener.terrain.Geology.strataHardness(x, z, y);
                                chunk.setBlockState(bp, hard >= 0.75 ? redSandstone : SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, y, z), false);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 河弯凹岸基岩陡坎（Cut-Bank Bedrock Bluff）：
     * 当外弯凹岸（{@code shoal < 0.25}）侧蚀切入高坡（{@code h0 > level + 4.5} 且局地坡度 {@code >= 1.0}）时，
     * 剥离表土与浅层风化土回写为 {@code STONE}（并下延 {@code minSkinY} 供 {@link #paintSubsurfaceSkinOnly} 按 {@code Geology.subsurfaceRockId}
     * 涂为真本地基岩：灰岩/砂岩/红砂岩/花岗岩/方解石/玄武岩；恶地省直接露陶瓦与红砂岩）。
     */
    private static void outerCutBankBluffs(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                           net.minecraft.core.BlockPos.MutableBlockPos bp,
                                           int[][] floorH, int maxFloor, int[][] waterTop, boolean[][] lava,
                                           boolean hasSubSeaBasin, ChunkAnalyticsCache.ChunkAnalytics analytics,
                                           int[] minSkinY) {
        if (maxFloor < 66 && !hasSubSeaBasin) return;
        if (com.wegener.hydro.MacroHydro.valleyNorm(x0 + 8.0, z0 + 8.0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0, z0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0 + 15.0, z0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0, z0 + 15.0) >= 1.85
                && com.wegener.hydro.MacroHydro.valleyNorm(x0 + 15.0, z0 + 15.0) >= 1.85) {
            return;
        }
        double[] h2 = analytics.fhHalo2();
        int minBuildY = chunk.getMinBuildHeight() + 5;
        int maxBuildY = chunk.getMaxBuildHeight();
        var stoneSt = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        var redSandstoneSt = net.minecraft.world.level.block.Blocks.RED_SANDSTONE.defaultBlockState();
        var airSt = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int z = z0 + lz;
            int row2 = (lz + 2) * 20;
            int rowIdx = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                int y0 = floorH[lz][lx];
                if (y0 < minBuildY) continue;
                int x = x0 + lx;
                int ym = lx > 0 ? floorH[lz][lx - 1] : (int) Math.ceil(h2[row2 + (lx + 1)]) - 1;
                int yp = lx < 15 ? floorH[lz][lx + 1] : (int) Math.ceil(h2[row2 + (lx + 3)]) - 1;
                int zm = lz > 0 ? floorH[lz - 1][lx] : (int) Math.ceil(h2[(lz + 1) * 20 + (lx + 2)]) - 1;
                int zp = lz < 15 ? floorH[lz + 1][lx] : (int) Math.ceil(h2[(lz + 3) * 20 + (lx + 2)]) - 1;
                double slope = 0.5 * Math.hypot(yp - ym, zp - zm);
                if (slope < 1.0) continue;

                double[] rmc = com.wegener.hydro.MacroHydro.riverMicroContext(x, z);
                if (rmc == null || rmc.length < 7) continue;
                if (rmc[3] >= 0.25 || rmc[6] > 0.0) continue;   // 仅外弯凹岸，非河心洲
                if (rmc[0] < rmc[1] - 1.0) continue;            // 河槽外侧岸坡

                double h0 = analytics.fhAt(lx, lz);
                if (h0 <= rmc[2] + 4.5) continue;

                int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
                int yBot = Math.max(Math.max(minBuildY, (int) Math.floor(rmc[2])), Math.min(y0 - 3, minNb));
                boolean isBadlands = com.wegener.terrain.Relief.badlands(x, z) > 0.35;

                int colIdx = rowIdx | lx;
                for (int y = y0; y >= yBot; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir() || !st.getFluidState().isEmpty() || st.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;
                    var blk = st.getBlock();
                    if (!SurfaceBlockPredicates.isExposeSoil(blk, slope >= 1.35)
                            && blk != net.minecraft.world.level.block.Blocks.ROOTED_DIRT
                            && blk != net.minecraft.world.level.block.Blocks.PACKED_MUD) {
                        continue;
                    }
                    if (isBadlands) {
                        double hard = com.wegener.terrain.Geology.strataHardness(x, z, y);
                        chunk.setBlockState(bp, hard >= 0.68 ? redSandstoneSt : SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, y, z), false);
                    } else {
                        chunk.setBlockState(bp, stoneSt, false);
                        if (minSkinY != null && y < minSkinY[colIdx]) {
                            minSkinY[colIdx] = y;
                        }
                    }
                }
                if (slope >= 1.35 && y0 + 1 < maxBuildY) {
                    bp.set(x, y0 + 1, z);
                    if (chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.SNOW)) {
                        chunk.setBlockState(bp, airSt, false);
                    }
                }
            }
        }
    }

    /** 高山/极地雪岩交错表层涂装：坡度、脊槽曲率与迎风向阳分异剥露分层岩壁并厚铺侧面雪帘，护住冰斗/冰舌与非苔原低地。 */
    private static void alpineSnowRockSurface(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                              net.minecraft.core.BlockPos.MutableBlockPos bp,
                                              int[][] h, int minH, int maxH,
                                              int[][] waterTop, boolean[][] lava, boolean hasVolcano,
                                              ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (maxH < 64) return;
        double minT = com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, maxH);
        if (minT > -2.5) return;
        if (maxH < 145 && minT > -4.5) return;

        double[] wind = com.wegener.climate.MacroClimate.windUpwindPublic(z0 + 8.0);
        double pole = com.wegener.climate.MacroClimate.poleSignZ(z0 + 8.0);
        long seed = com.wegener.climate.MacroClimate.seed();
        double[] h4 = analytics.fhHalo4();
        double[] gTmp = new double[12];
        double[] rgTmp = new double[17];

        for (int lz = 0; lz < 16; lz++) {
            int row4 = (lz + 4) * 24;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = h[lz][lx];
                if (y0 < 64 || waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                boolean polarLow = y0 < 145;
                int x = x0 + lx, z = z0 + lz;
                if (hasVolcano && MacroTerrain.inActiveVolcanoCore(x, z, 28.0)) continue;
                double tempLoc = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, y0);
                if (tempLoc > (polarLow ? -5.5 : -3.5)) continue;

                bp.set(x, y0, z);
                var topCur = chunk.getBlockState(bp).getBlock();
                boolean topIsTarget = SurfaceBlockPredicates.isAlpineTopTarget(topCur);
                boolean topIsSoil = topCur == net.minecraft.world.level.block.Blocks.GRASS_BLOCK
                    || topCur == net.minecraft.world.level.block.Blocks.DIRT
                    || topCur == net.minecraft.world.level.block.Blocks.PODZOL
                    || topCur == net.minecraft.world.level.block.Blocks.COARSE_DIRT;
                if (!topIsTarget && !topIsSoil) continue;
                if (polarLow && !topIsTarget && maxH - minH <= 1) continue;

                if (!polarLow) {
                    double[] ci = com.wegener.erosion.MacroErosion.glacialCirqueInfo(x, z);
                    if (ci != null && ci[0] < 0.88 && ci[1] <= 0.25) continue;
                }

                double hXm = h4[row4 + (lx + 3)];
                double hXp = h4[row4 + (lx + 5)];
                double hZm = h4[(lz + 3) * 24 + (lx + 4)];
                double hZp = h4[(lz + 5) * 24 + (lx + 4)];
                int ym = lx > 0 ? h[lz][lx - 1] : (int) Math.ceil(hXm) - 1;
                int yp = lx < 15 ? h[lz][lx + 1] : (int) Math.ceil(hXp) - 1;
                int zm = lz > 0 ? h[lz - 1][lx] : (int) Math.ceil(hZm) - 1;
                int zp = lz < 15 ? h[lz + 1][lx] : (int) Math.ceil(hZp) - 1;

                int wXm = lx > 0 ? waterTop[lz][lx - 1] : (ym < y0 ? ChunkAnalyticsCache.waterTopAt(x - 1, z) : WaterFill.NONE);
                int wXp = lx < 15 ? waterTop[lz][lx + 1] : (yp < y0 ? ChunkAnalyticsCache.waterTopAt(x + 1, z) : WaterFill.NONE);
                int wZm = lz > 0 ? waterTop[lz - 1][lx] : (zm < y0 ? ChunkAnalyticsCache.waterTopAt(x, z - 1) : WaterFill.NONE);
                int wZp = lz < 15 ? waterTop[lz + 1][lx] : (zp < y0 ? ChunkAnalyticsCache.waterTopAt(x, z + 1) : WaterFill.NONE);

                int cYm = wXm != WaterFill.NONE ? Math.max(ym, wXm) : ym;
                int cYp = wXp != WaterFill.NONE ? Math.max(yp, wXp) : yp;
                int cZm = wZm != WaterFill.NONE ? Math.max(zm, wZm) : zm;
                int cZp = wZp != WaterFill.NONE ? Math.max(zp, wZp) : zp;
                int minNbVis = Math.min(Math.min(cYm, cYp), Math.min(cZm, cZp));
                if (!topIsTarget && (y0 - minNbVis) < 2) continue;

                double h0 = h4[row4 + (lx + 4)];
                var zone = com.wegener.climate.MacroClimate.classify(x, z, h0);
                if (zone == com.wegener.climate.ClimateZone.FROZEN_RIVER || zone == com.wegener.climate.ClimateZone.RIVER) {
                    zone = com.wegener.climate.MacroClimate.classifyMacroFast(x, z);
                }
                if (zone.isTundra()) continue;
                boolean coldSnowZone = SurfaceMaterialResolver.isColdSlopeSnowBiome(zone);
                boolean belowSnowLine = com.wegener.climate.MacroClimate.isAboveSnowLine(x, z, y0);
                if (polarLow && (!coldSnowZone || !belowSnowLine)) continue;
                boolean treelessSnow = zone.isAlpineTreelessSnow();

                double hX4m = h4[row4 + lx];
                double hX4p = h4[row4 + (lx + 8)];
                double hZ4m = h4[lz * 24 + (lx + 4)];
                double hZ4p = h4[(lz + 8) * 24 + (lx + 4)];

                int[] det = SurfaceMaterialResolver.evalColdSlopeSnowRockDetail(
                    x, z, y0, h0, hXm, hXp, hZm, hZp, hX4m, hX4p, hZ4m, hZ4p,
                    ym, yp, zm, zp, wind[0], wind[1], pole, tempLoc, polarLow);
                double slope = 0.5 * Math.hypot(hXp - hXm, hZp - hZm);
                double ridge4 = h0 - 0.25 * (hX4m + hX4p + hZ4m + hZ4p);
                int minSnowY = polarLow ? 64 : 138;
                int minRockY = polarLow ? 63 : 138;
                boolean canSnowCap = SurfaceBlockPredicates.isAlpineSnowOrIce(topCur) || (coldSnowZone && belowSnowLine);

                if (det == null) {
                    if (!canSnowCap) continue;
                    boolean keepIce = false;
                    if (topCur == net.minecraft.world.level.block.Blocks.PACKED_ICE
                            || topCur == net.minecraft.world.level.block.Blocks.ICE) {
                        double iceN = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xA19C1L, x, z, 28.0, 2, 0.5);
                        keepIce = iceN < -0.45;
                    }
                    if (!keepIce && !(topIsSoil && !treelessSnow && slope < 0.90)
                            && topCur != net.minecraft.world.level.block.Blocks.SNOW_BLOCK
                            && topCur != net.minecraft.world.level.block.Blocks.POWDER_SNOW) {
                        bp.set(x, y0, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState(), false);
                    }
                    if (y0 - minNbVis >= 2) {
                        int maxDrape = (ridge4 < -0.25 || slope < 1.30) ? 6 : 4;
                        int drapeBot = Math.max(minSnowY, Math.max(y0 - maxDrape, minNbVis + 1));
                        for (int y = y0 - 1; y >= drapeBot; y--) {
                            bp.set(x, y, z);
                            var st = chunk.getBlockState(bp);
                            if (st.isAir() || !st.getFluidState().isEmpty()) continue;
                            var blk = st.getBlock();
                            if (SurfaceBlockPredicates.isAlpineTopTarget(blk)
                                    || SurfaceBlockPredicates.isHostRock(blk)
                                    || blk == net.minecraft.world.level.block.Blocks.DIRT
                                    || blk == net.minecraft.world.level.block.Blocks.GRASS_BLOCK
                                    || blk == net.minecraft.world.level.block.Blocks.COARSE_DIRT
                                    || blk == net.minecraft.world.level.block.Blocks.PODZOL
                                    || blk == net.minecraft.world.level.block.Blocks.GRAVEL) {
                                chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState(), false);
                            }
                        }
                        int rockTop = drapeBot - 1;
                        int rockBot = Math.max(minRockY, minNbVis);
                        if (rockTop >= rockBot) {
                            analytics.copyGeologyAt(lx, lz, gTmp);
                            analytics.copyReliefGeoAt(lx, lz, rgTmp);
                            int vStage = hasVolcano && gTmp[com.wegener.terrain.Geology.VOLC] >= 0.35
                                ? SurfaceMaterialResolver.volcanoLithologyStage(x, z) : 0;
                            for (int y = rockTop; y >= rockBot; y--) {
                                bp.set(x, y, z);
                                var st = chunk.getBlockState(bp);
                                if (st.isAir() || !st.getFluidState().isEmpty()) continue;
                                var blk = st.getBlock();
                                if (SurfaceBlockPredicates.isAlpineTopTarget(blk)
                                        || SurfaceBlockPredicates.isHostRock(blk)
                                        || blk == net.minecraft.world.level.block.Blocks.DIRT
                                        || blk == net.minecraft.world.level.block.Blocks.GRAVEL) {
                                    chunk.setBlockState(bp,
                                        SurfaceMaterialResolver.resolveCliffRock(seed, x, y, z, gTmp, rgTmp, true, false, true, 0.72, vStage),
                                        false);
                                }
                            }
                        }
                    }
                    continue;
                }

                boolean coreRock = det[0] >= 2;
                int yBot = Math.max(minRockY, Math.min(det[1], minNbVis));
                double score = det[2] * 0.001;
                analytics.copyGeologyAt(lx, lz, gTmp);
                analytics.copyReliefGeoAt(lx, lz, rgTmp);
                int vStage = hasVolcano && gTmp[com.wegener.terrain.Geology.VOLC] >= 0.35
                    ? SurfaceMaterialResolver.volcanoLithologyStage(x, z) : 0;
                int startY = y0;
                if (!coreRock && canSnowCap && !(topIsSoil && !treelessSnow && slope < 0.90)) {
                    if (topCur != net.minecraft.world.level.block.Blocks.SNOW_BLOCK) {
                        bp.set(x, y0, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState(), false);
                    }
                    startY = y0 - 1;
                    if ((ridge4 < 0.15 || score < 0.88) && (y0 - minNbVis >= 3) && (y0 - 1 >= minSnowY)) {
                        bp.set(x, y0 - 1, z);
                        var sub = chunk.getBlockState(bp);
                        var sBlk = sub.getBlock();
                        if (!sub.isAir() && sub.getFluidState().isEmpty()
                                && (SurfaceBlockPredicates.isAlpineTopTarget(sBlk)
                                    || SurfaceBlockPredicates.isHostRock(sBlk)
                                    || sBlk == net.minecraft.world.level.block.Blocks.DIRT
                                    || sBlk == net.minecraft.world.level.block.Blocks.COARSE_DIRT
                                    || sBlk == net.minecraft.world.level.block.Blocks.GRAVEL)) {
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState(), false);
                            startY = y0 - 2;
                        }
                    }
                }
                for (int y = startY; y >= yBot; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir() || !st.getFluidState().isEmpty()) continue;
                    var blk = st.getBlock();
                    if (!SurfaceBlockPredicates.isAlpineTopTarget(blk)
                            && !SurfaceBlockPredicates.isHostRock(blk)
                            && blk != net.minecraft.world.level.block.Blocks.DIRT
                            && blk != net.minecraft.world.level.block.Blocks.COARSE_DIRT
                            && blk != net.minecraft.world.level.block.Blocks.GRAVEL
                            && !(y == y0 && blk == net.minecraft.world.level.block.Blocks.GRASS_BLOCK)) continue;
                    chunk.setBlockState(bp,
                        SurfaceMaterialResolver.resolveCliffRock(seed, x, y, z, gTmp, rgTmp, true, coreRock, true, score, vStage),
                        false);
                }
                if (coreRock && y0 + 1 < chunk.getMaxBuildHeight()) {
                    bp.set(x, y0 + 1, z);
                    if (chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.SNOW)) {
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    /** 兼容转发至 {@link SurfaceMaterialResolver#basementRockState(int)}。 */
    public static net.minecraft.world.level.block.state.BlockState basementRockState(int rockId) {
        return SurfaceMaterialResolver.basementRockState(rockId);
    }

    /** 桌山/方山/孤峰表层涂装：干旱红层方山、湿热特普伊桌山、温湿岱崮台地分带铺设岩层陡壁、帽岩平顶与麓坡碎石。 */
    private static void tablelandSurface(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                         net.minecraft.core.BlockPos.MutableBlockPos bp,
                                         int[][] h, int maxH, int[][] waterTop, boolean[][] lava,
                                         ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (maxH < 64) return;
        if (com.wegener.terrain.Relief.tablelandGate(x0 + 8, z0 + 8) <= 0.08
                && com.wegener.terrain.Relief.tablelandGate(x0, z0) <= 0.08
                && com.wegener.terrain.Relief.tablelandGate(x0 + 15, z0) <= 0.08
                && com.wegener.terrain.Relief.tablelandGate(x0, z0 + 15) <= 0.08
                && com.wegener.terrain.Relief.tablelandGate(x0 + 15, z0 + 15) <= 0.08) {
            return;
        }
        double[] h2 = analytics.fhHalo2();
        long seed = com.wegener.climate.MacroClimate.seed();
        for (int lz = 0; lz < 16; lz++) {
            int row2 = (lz + 2) * 20;
            for (int lx = 0; lx < 16; lx++) {
                int y0 = h[lz][lx];
                if (y0 < 64) continue;
                int x = x0 + lx, z = z0 + lz;
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                if (com.wegener.hydro.MacroHydro.valleyNorm(x, z) < 1.3) continue;
                if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 2.5) continue;
                double[] ti = com.wegener.terrain.Relief.tablelandInfo(x, z);
                if (ti == null || ti[0] <= 0.15) continue;

                double w = ti[0], d = ti[1], hw = ti[2], arid = ti[3], temp = ti[5], precip = ti[6];
                boolean aridMesa = arid >= 0.52;
                boolean tepui = !aridMesa && temp >= 16.0 && precip >= 0.52;

                if (d >= -hw - 1.5 && d <= 2.5) {
                    int ym = lx > 0 ? h[lz][lx - 1] : (int) Math.ceil(h2[row2 + (lx + 1)]) - 1;
                    int yp = lx < 15 ? h[lz][lx + 1] : (int) Math.ceil(h2[row2 + (lx + 3)]) - 1;
                    int zm = lz > 0 ? h[lz - 1][lx] : (int) Math.ceil(h2[(lz + 1) * 20 + (lx + 2)]) - 1;
                    int zp = lz < 15 ? h[lz + 1][lx] : (int) Math.ceil(h2[(lz + 3) * 20 + (lx + 2)]) - 1;
                    int minNb = Math.min(Math.min(ym, yp), Math.min(zm, zp));
                    int yBot = Math.max(62, Math.min(y0 - 3, minNb));
                    for (int y = y0; y >= yBot; y--) {
                        bp.set(x, y, z);
                        var st = chunk.getBlockState(bp);
                        if (st.isAir() || !st.getFluidState().isEmpty() || !SurfaceBlockPredicates.isTableReplaceable(st.getBlock(), true)) continue;
                        chunk.setBlockState(bp, SurfaceMaterialResolver.resolveTablelandCliffBlock(seed, x, y, z, aridMesa, tepui), false);
                    }
                } else if (d > 2.5) {
                    bp.set(x, y0, z);
                    var st0 = chunk.getBlockState(bp);
                    if (!st0.isAir() && st0.getFluidState().isEmpty() && SurfaceBlockPredicates.isTableReplaceable(st0.getBlock(), true)) {
                        var topSt = SurfaceMaterialResolver.resolveTablelandSummitBlock(seed, x, z, d, aridMesa, tepui);
                        chunk.setBlockState(bp, topSt, false);
                        if (y0 > 64) {
                            bp.set(x, y0 - 1, z);
                            var sub = chunk.getBlockState(bp);
                            if (sub.is(net.minecraft.world.level.block.Blocks.SAND)
                                    || sub.is(net.minecraft.world.level.block.Blocks.RED_SAND)
                                    || sub.is(net.minecraft.world.level.block.Blocks.DIRT)) {
                                chunk.setBlockState(bp, (aridMesa ? net.minecraft.world.level.block.Blocks.SANDSTONE
                                    : net.minecraft.world.level.block.Blocks.STONE).defaultBlockState(), false);
                            }
                        }
                    }
                } else if (d >= -34.0) {
                    var screeSt = SurfaceMaterialResolver.resolveTablelandScreeBlock(seed, x, z, w, d, hw, aridMesa);
                    if (screeSt != null) {
                        bp.set(x, y0, z);
                        var st0 = chunk.getBlockState(bp);
                        if (!st0.isAir() && st0.getFluidState().isEmpty() && SurfaceBlockPredicates.isExposeSoil(st0.getBlock(), false)) {
                            chunk.setBlockState(bp, screeSt, false);
                        }
                    }
                }
            }
        }
    }

    private static void dryBeds(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                net.minecraft.core.BlockPos.MutableBlockPos bp,
                                int[][] waterTop, boolean[][] lava,
                                ChunkAnalyticsCache.ChunkAnalytics analytics) {
        double p00 = com.wegener.climate.MacroClimate.precipitation(x0, z0), p10 = com.wegener.climate.MacroClimate.precipitation(x0 + 16, z0);
        double p01 = com.wegener.climate.MacroClimate.precipitation(x0, z0 + 16), p11 = com.wegener.climate.MacroClimate.precipitation(x0 + 16, z0 + 16);
        if (Math.min(Math.min(p00, p10), Math.min(p01, p11)) >= 0.28) return;
        long seed = com.wegener.climate.MacroClimate.seed();
        final int[][] AX = {{10, 0}, {0, 10}, {7, 7}, {7, -7}};
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                double u = lx / 16.0, v = lz / 16.0;
                double pp = (p00 * (1 - u) + p10 * u) * (1 - v) + (p01 * (1 - u) + p11 * u) * v;
                if (pp >= 0.26) continue;
                double dryN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xD27BDL, x, z, 18.0, 2, 0.5);
                if (pp >= 0.22 + 0.04 * dryN) continue;
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                double h0 = analytics.fhAt(lx, lz);
                if (h0 < 62.05 && WaterFill.columnSeaOrInlandTop(x, z, h0, 63) != WaterFill.NONE) continue;
                boolean isWash = false;
                double[] pr = com.wegener.hydro.MacroHydro.channelProfile(x, z);
                if (pr != null && pr[4] > 0.5 && pr[0] <= pr[1] + 1) isWash = true;
                boolean bed = isWash;
                if (!bed && com.wegener.terrain.Relief.aridErgFactor(x, z) <= 0.42) {
                    for (int k = 0; k < 4 && !bed; k++) {
                        double ha = analytics.fhWithHalo(lx + AX[k][0], lz + AX[k][1]);
                        double hb = analytics.fhWithHalo(lx - AX[k][0], lz - AX[k][1]);
                        if (Math.min(ha, hb) - h0 >= 2.5) bed = true;
                    }
                }
                if (!bed) continue;
                // 自地形面上方往下扫到首个非空气方块（不依赖 WG 高度图——首版用 OCEAN_FLOOR_WG，实测干谷窗一格都没换）
                var st = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
                for (int y = (int) Math.ceil(h0) + 4, yEnd = (int) Math.floor(h0) - 4; y >= yEnd; y--) {
                    bp.set(x, y, z);
                    st = chunk.getBlockState(bp);
                    if (!st.isAir()) break;
                }
                boolean soil = st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || st.is(net.minecraft.world.level.block.Blocks.DIRT)
                    || st.is(net.minecraft.world.level.block.Blocks.COARSE_DIRT) || st.is(net.minecraft.world.level.block.Blocks.PODZOL);
                boolean sand = st.is(net.minecraft.world.level.block.Blocks.SAND) || st.is(net.minecraft.world.level.block.Blocks.RED_SAND);
                if (!soil && !sand) continue;
                var nb = sand ? (dryN < 0.56 ? net.minecraft.world.level.block.Blocks.GRAVEL : st.getBlock())
                              : (dryN < 0.56 ? net.minecraft.world.level.block.Blocks.GRAVEL : net.minecraft.world.level.block.Blocks.SAND);
                chunk.setBlockState(bp, nb.defaultBlockState(), false);
            }
        }
    }

    static final int HS_G = com.wegener.terrain.Geothermal.HS_G;   // 0090 热泉撒点网格（格）；0124 撒点逻辑移到 Geothermal

    /**
     * 0098 热水（热泉池、钙华阶地池）：含水的光源方块（光照 0，不发光）。原版只冻结"液体方块"形式的水（Biome.shouldFreeze 判 LiquidBlock）——
     * 热泉区多在高海拔寒冷处，生成时的地表冻结与游戏里下雪都会把池子冻成冰（实测阶地池大片成冰）；含水方块的水外观相同、永不结冰。
     */
    static net.minecraft.world.level.block.state.BlockState hotWater() {
        return net.minecraft.world.level.block.Blocks.LIGHT.defaultBlockState()
            .setValue(net.minecraft.world.level.block.LightBlock.LEVEL, 0)
            .setValue(net.minecraft.world.level.block.LightBlock.WATERLOGGED, true);
    }

    /** 0090 热泉候选：{x, z, r, 泥泉, -, 硅华裙宽, 优先哈希, 间歇泉}；无 null。0124 改由地质推出（断裂带 × 地下水排泄低处），见 {@link com.wegener.terrain.Geothermal}。 */
    static double[] springRaw(long seed, int gi, int gj) {
        return com.wegener.terrain.Geothermal.spring(seed, gi, gj);
    }

    /**
     * 0090 黄石型破火山口热泉区：铺地表后在破火山口内（及高原上零星）撒热泉池与泥泉。热泉池：水面与池区最低地面齐平（四周不低于水面，不外溢），
     * 中心水深 2、池底方解石、中心岩浆块（冒泡）；外圈黄陶土（嗜热菌席）→ 橙陶土 → 方解石/白陶土（硅华裙边）。泥泉：泥块 + 棕陶土 + 夯实泥。
     * 只放在平坦处（周围高差 ≤2），避开河湖。站点按全局网格哈希，跨区块一致。
     */
    private static void hotSprings(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                   net.minecraft.core.BlockPos.MutableBlockPos bp,
                                   int[][] floorH, int[][] waterTop, boolean[][] lava,
                                   ChunkAnalyticsCache.ChunkAnalytics analytics) {
        if (!com.wegener.terrain.Geothermal.hasGeothermalPotential(x0 + 8, z0 + 8)
            && !com.wegener.terrain.Geothermal.hasGeothermalPotential(x0 - 16, z0 - 16)
            && !com.wegener.terrain.Geothermal.hasGeothermalPotential(x0 + 32, z0 + 32)
            && !com.wegener.terrain.Geothermal.hasGeothermalPotential(x0 - 16, z0 + 32)
            && !com.wegener.terrain.Geothermal.hasGeothermalPotential(x0 + 32, z0 - 16)) return;
        long seed = com.wegener.climate.MacroClimate.seed();
        java.util.List<double[]> sites = new java.util.ArrayList<>();   // {x, z, r, 水面 L, 泥泉, 裙宽, 间歇泉, 坡麓护唇标志}
        for (int gj = Math.floorDiv(z0 - 22, HS_G); gj <= Math.floorDiv(z0 + 38, HS_G); gj++) {
            for (int gi = Math.floorDiv(x0 - 22, HS_G); gi <= Math.floorDiv(x0 + 38, HS_G); gi++) {
                double[] c = springRaw(seed, gi, gj);
                if (c == null) continue;
                // 邻格较大候选重叠抑制（含 ±2 格以适配 r <= 9.5 的大棱镜热泉池），严格跨区块一致
                boolean drop = false;
                for (int dj = -2; dj <= 2 && !drop; dj++) {
                    for (int di = -2; di <= 2 && !drop; di++) {
                        if (di == 0 && dj == 0) continue;
                        double[] o = springRaw(seed, gi + di, gj + dj);
                        if (o == null) continue;
                        if ((o[2] > c[2] || (o[2] == c[2] && o[6] > c[6])) && Math.hypot(o[0] - c[0], o[1] - c[1]) < c[2] + o[2] + 2.5) drop = true;
                    }
                }
                if (drop) continue;
                double sx = c[0], sz = c[1], r = c[2];
                double[] caHere = com.wegener.terrain.macro.MacroTerrain.calderaAt(sx, sz);
                if (com.wegener.terrain.Geothermal.travertineZone(seed, sx, sz, caHere) >= 0.25) continue;
                if (VolcanicLavaFlows.sample(seed, sx, sz) != null) continue;
                int pSx = (int) Math.floor(sx), pSz = (int) Math.floor(sz);
                if (WaterFill.top(pSx, pSz) != WaterFill.NONE
                        || WaterFill.lavaTop(pSx, pSz) != WaterFill.NONE
                        || com.wegener.hydro.MacroHydro.isRiverWetColumn(sx, sz)) continue;
                double rd = r * 0.71;
                double[][] ringPts = {
                    {sx + r, sz}, {sx - r, sz}, {sx, sz + r}, {sx, sz - r},
                    {sx + rd, sz + rd}, {sx + rd, sz - rd}, {sx - rd, sz + rd}, {sx - rd, sz - rd}
                };
                boolean wetRim = false;
                for (double[] rp : ringPts) {
                    int rx = (int) Math.floor(rp[0]), rz = (int) Math.floor(rp[1]);
                    if (WaterFill.top(rx, rz) != WaterFill.NONE
                            || WaterFill.lavaTop(rx, rz) != WaterFill.NONE
                            || com.wegener.hydro.MacroHydro.isRiverWetColumn(rp[0], rp[1])
                            || VolcanicLavaFlows.sample(seed, rp[0], rp[1]) != null
                            || com.wegener.terrain.Geothermal.travertineZone(
                                seed, rp[0], rp[1], com.wegener.terrain.macro.MacroTerrain.calderaAt(rp[0], rp[1])) >= 0.25) {
                        wetRim = true;
                        break;
                    }
                }
                if (!wetRim && c[7] > 0.5) {
                    int[][] gDirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                    for (int[] gd : gDirs) {
                        int nx = pSx + gd[0], nz = pSz + gd[1];
                        if (WaterFill.top(nx, nz) != WaterFill.NONE
                                || WaterFill.lavaTop(nx, nz) != WaterFill.NONE
                                || com.wegener.hydro.MacroHydro.isRiverWetColumn(nx, nz)) {
                            wetRim = true;
                            break;
                        }
                    }
                }
                if (wetRim) continue;
                int lv = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                int R = (int) Math.ceil(r + 2);
                for (int dz = -R; dz <= R; dz++) {
                    for (int dx = -R; dx <= R; dx++) {
                        double d = Math.hypot(dx, dz);
                        if (d > r + 2.0) continue;
                        int top = (int) Math.ceil(com.wegener.erosion.MacroErosion.finalHeight(sx + dx, sz + dz)) - 1;
                        lv = Math.min(lv, top);
                        hi = Math.max(hi, top);
                    }
                }
                int span = hi - lv;
                if (lv < 64) continue;
                boolean mud = c[3] > 0.5, geyser = c[7] > 0.5;
                boolean slopingFoothill = false;
                int poolL = lv;
                if (span > 2) {
                    if (!mud && !geyser && span <= 6 && lv >= 65 && (caHere == null || caHere[1] >= 0.70)) {
                        r = Math.min(r, 4.2);
                        poolL = Math.min(lv + 2, (lv + hi) / 2);
                        slopingFoothill = true;
                    } else {
                        continue;
                    }
                }
                sites.add(new double[] {sx, sz, r, poolL, c[3], c[5], c[7], slopingFoothill ? 1.0 : 0.0});
            }
        }
        if (sites.isEmpty()) return;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]) continue;
                int x = x0 + lx, z = z0 + lz;
                if (VolcanicLavaFlows.sample(seed, x, z) != null) continue;
                double[] best = null;
                double bd = Double.MAX_VALUE;
                for (double[] st : sites) {
                    double d = Math.hypot(x - st[0], z - st[1]);
                    if (d <= st[2] + 2.0 + st[5] && d - st[2] < bd) { bd = d - st[2]; best = st; }
                }
                if (best == null) continue;
                double d = Math.hypot(x - best[0], z - best[1]), r = best[2];
                int L = (int) best[3];
                boolean mud = best[4] > 0.5;
                boolean sloping = best[7] > 0.5;
                double h0 = analytics.fhAt(lx, lz);
                int top = Integer.MIN_VALUE;
                net.minecraft.world.level.block.state.BlockState stTop = null;
                for (int y = (int) Math.ceil(h0) + 4, yEnd = (int) Math.floor(h0) - 4; y >= yEnd; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (!st.isAir()) { top = y; stTop = st; break; }
                }
                if (top == Integer.MIN_VALUE || !stTop.getFluidState().isEmpty()) continue;
                if (best[6] > 0.5 && d <= r) {
                    int B = (int) Math.ceil(com.wegener.erosion.MacroErosion.finalHeight(best[0], best[1])) - 1;
                    if (B >= 447) continue;
                    int capY = Math.min(448, d < 0.71 ? B : d < 1.2 ? B + 2 : B + 1);
                    for (int y = top + 1; y <= capY; y++) {
                        bp.set(x, y, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.CALCITE.defaultBlockState(), false);
                    }
                    if (capY > floorH[lz][lx]) floorH[lz][lx] = capY;
                    if (d < 0.71) {
                        bp.set(x, B + 1, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SOUL_SAND.defaultBlockState(), false);
                        bp.set(x, B + 2, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BubbleColumnBlock.DRAG_DOWN, false), false);
                        for (int y = B + 3; y <= B + 6; y++) {
                            bp.set(x, y, z);
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        }
                        floorH[lz][lx] = B + 1;
                        waterTop[lz][lx] = B + 2;
                    }
                    continue;
                }
                if (d <= r) {
                    int depth = mud ? 1 : (r >= 4.5 ? (d < 0.35 * r ? 3 : d < 0.72 * r ? 2 : 1) : (d < 0.48 * r ? 2 : 1));
                    for (int y = top; y > L; y--) { bp.set(x, y, z); chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false); }
                    int bedY = L - depth;
                    for (int y = Math.min(top, bedY - 1) + 1; y < bedY; y++) {
                        bp.set(x, y, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.CALCITE.defaultBlockState(), false);
                    }
                    for (int y = L; y > bedY; y--) {
                        bp.set(x, y, z);
                        var state = mud ? net.minecraft.world.level.block.Blocks.MUD.defaultBlockState()
                            : (d < 1.0 ? net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.BubbleColumnBlock.DRAG_DOWN, true)
                                : hotWater());
                        chunk.setBlockState(bp, state, false);
                    }
                    double rimN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x407593L, x, z, 6.0, 2, 0.5);
                    bp.set(x, bedY, z);
                    var bedBlk = mud ? net.minecraft.world.level.block.Blocks.MUD
                        : d < 1.0 ? net.minecraft.world.level.block.Blocks.MAGMA_BLOCK
                        : (r >= 4.5 && d >= 0.65 * r) ? (rimN < 0.35 ? net.minecraft.world.level.block.Blocks.YELLOW_TERRACOTTA
                            : rimN < 0.65 ? net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA : net.minecraft.world.level.block.Blocks.CALCITE)
                        : net.minecraft.world.level.block.Blocks.CALCITE;
                    chunk.setBlockState(bp, bedBlk.defaultBlockState(), false);
                    floorH[lz][lx] = bedY;
                    if (!mud) waterTop[lz][lx] = L;
                } else {
                    double e = d - r;
                    double rimFbm = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x407591L, x, z, 8.5, 2, 0.5);
                    double rimKind = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x407592L, x, z, 10.0, 2, 0.5);
                    if (sloping && e <= 1.8 && top < L) {
                        for (int y = top + 1; y < L; y++) {
                            bp.set(x, y, z);
                            chunk.setBlockState(bp, (rimKind < 0.50 ? net.minecraft.world.level.block.Blocks.TUFF
                                : net.minecraft.world.level.block.Blocks.CALCITE).defaultBlockState(), false);
                        }
                        top = L;
                        floorH[lz][lx] = L;
                    }
                    var nb = e <= 1 ? (mud ? net.minecraft.world.level.block.Blocks.BROWN_TERRACOTTA
                            : sloping ? (rimKind < 0.45 ? net.minecraft.world.level.block.Blocks.TUFF : net.minecraft.world.level.block.Blocks.CALCITE)
                            : net.minecraft.world.level.block.Blocks.YELLOW_TERRACOTTA)
                        : e <= 2 ? (mud ? net.minecraft.world.level.block.Blocks.PACKED_MUD
                            : sloping ? (rimKind < 0.55 ? net.minecraft.world.level.block.Blocks.ANDESITE : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA)
                            : net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA)
                        : (rimFbm < (1.0 - 0.6 * (e - 2.0) / best[5]) ? (mud ? net.minecraft.world.level.block.Blocks.COARSE_DIRT
                            : rimKind < 0.45 ? net.minecraft.world.level.block.Blocks.CALCITE
                            : rimKind < 0.78 ? net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA : net.minecraft.world.level.block.Blocks.TUFF) : null);
                    if (nb == null) continue;
                    bp.set(x, top, z);
                    chunk.setBlockState(bp, nb.defaultBlockState(), false);
                }
            }
        }
    }

    /**
     * 0098/0.6.0 双化学地热钙华（方解石叠瓦新月池瓣 + 嗜热菌流纹 + 滴水石垂壁 + 干矿物裙）与硅华低缓台地：
     * 使用全局纯函数判定 4 邻密封池缘（严格无跨区块漏水、无孤立草土柱、无 raiseBanks 糊土堤）。
     */
    private static void travertine(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                   net.minecraft.core.BlockPos.MutableBlockPos bp,
                                   int[][] floorH, int[][] waterTop, boolean[][] lava,
                                   ChunkAnalyticsCache.ChunkAnalytics analytics) {
        long seed = com.wegener.climate.MacroClimate.seed();
        double[] tOut = new double[12];
        double[][] probePts = {
            {x0 + 8.0, z0 + 8.0},
            {x0, z0}, {x0 + 15.0, z0}, {x0, z0 + 15.0}, {x0 + 15.0, z0 + 15.0},
            {x0 + 8.0, z0}, {x0 + 8.0, z0 + 15.0}, {x0, z0 + 8.0}, {x0 + 15.0, z0 + 8.0}
        };
        boolean hasNear = false;
        for (double[] pp : probePts) {
            double[] ca = com.wegener.terrain.macro.MacroTerrain.calderaAt(pp[0], pp[1]);
            if (com.wegener.terrain.Geothermal.evalTerraceColumn(seed, (int) pp[0], (int) pp[1], ca, tOut)) {
                hasNear = true;
                break;
            }
            if (com.wegener.terrain.Geothermal.travertineZone(seed, pp[0], pp[1], ca) >= 0.08) {
                hasNear = true;
                break;
            }
        }
        if (!hasNear) return;

        double[] nbOut = new double[12];
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                double h0 = analytics.fhAt(lx, lz);
                if (waterTop[lz][lx] != WaterFill.NONE || lava[lz][lx]
                        || WaterFill.isSubmergedColumn(x, z, h0)
                        || com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                        || VolcanicLavaFlows.sample(seed, x, z) != null) continue;
                double[] ca = com.wegener.terrain.macro.MacroTerrain.calderaAt(x, z);
                if (!com.wegener.terrain.Geothermal.evalTerraceColumn(seed, x, z, ca, tOut)) continue;
                int t = Integer.MIN_VALUE;
                net.minecraft.world.level.block.state.BlockState stTop = null;
                for (int y = (int) Math.ceil(h0) + 4, yEnd = (int) Math.floor(h0) - 5; y >= yEnd; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (!st.isAir() && !st.is(net.minecraft.world.level.block.Blocks.SNOW) && !st.canBeReplaced()) {
                        t = y;
                        stTop = st;
                        break;
                    }
                }
                if (t == Integer.MIN_VALUE || !stTop.getFluidState().isEmpty() || stTop.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;

                int zoneKind = (int) tOut[0];
                int L = (int) Math.round(tOut[1]);
                boolean isCarb = tOut[2] > 0.5;
                double sFrac = tOut[3], dLobe = tOut[4], distVent = tOut[5], flowAxisW = tOut[10];
                double nVal = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x7A4E71L, x, z, 10.0, 2, 0.5);
                double nFine = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x7A4E72L, x, z, 4.5, 2, 0.5);

                if (zoneKind == 0) {
                    for (int y = t + 3; y > t; y--) {
                        bp.set(x, y, z);
                        var up = chunk.getBlockState(bp);
                        if (up.is(net.minecraft.world.level.block.Blocks.SNOW) || !up.blocksMotion() || up.canBeReplaced()) {
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        }
                    }
                    var apronTop = isCarb
                        ? (nVal < 0.44 ? net.minecraft.world.level.block.Blocks.CALCITE
                            : nVal < 0.72 ? net.minecraft.world.level.block.Blocks.DRIPSTONE_BLOCK
                            : nVal < 0.88 ? net.minecraft.world.level.block.Blocks.LIGHT_GRAY_TERRACOTTA
                            : net.minecraft.world.level.block.Blocks.TUFF)
                        : (nVal < 0.45 ? net.minecraft.world.level.block.Blocks.TUFF
                            : nVal < 0.76 ? net.minecraft.world.level.block.Blocks.LIGHT_GRAY_TERRACOTTA
                            : nVal < 0.90 ? net.minecraft.world.level.block.Blocks.ANDESITE
                            : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA);
                    var apronSub = isCarb ? net.minecraft.world.level.block.Blocks.CALCITE : net.minecraft.world.level.block.Blocks.TUFF;
                    chunk.setBlockState(bp.set(x, t, z), apronTop.defaultBlockState(), false);
                    if (t - 1 >= chunk.getMinBuildHeight() + 2 && !chunk.getBlockState(bp.set(x, t - 1, z)).is(net.minecraft.world.level.block.Blocks.BEDROCK)) {
                        chunk.setBlockState(bp, apronSub.defaultBlockState(), false);
                    }
                    floorH[lz][lx] = t;
                    continue;
                }

                if (zoneKind == 2) {
                    int capMound = Math.min(446, (int) Math.round(L - 0.5 * dLobe));
                    if (distVent <= 1.25 && L < 448) {
                        for (int y = Math.min(t, L - 2) + 1; y <= L - 2; y++) {
                            bp.set(x, y, z);
                            chunk.setBlockState(bp, (isCarb ? net.minecraft.world.level.block.Blocks.CALCITE
                                : net.minecraft.world.level.block.Blocks.TUFF).defaultBlockState(), false);
                        }
                        bp.set(x, L - 1, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SOUL_SAND.defaultBlockState(), false);
                        bp.set(x, L, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BubbleColumnBlock.DRAG_DOWN, false), false);
                        for (int y = Math.max(t + 2, L + 5); y > L; y--) {
                            bp.set(x, y, z);
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        }
                        floorH[lz][lx] = L - 1;
                        waterTop[lz][lx] = L;
                    } else {
                        int mTop = Math.max(t, capMound);
                        for (int y = Math.max(t + 2, mTop + 4); y > mTop; y--) {
                            bp.set(x, y, z);
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        }
                        var mBlk = nFine < 0.45 ? net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA
                            : (dLobe < 0.55 ? net.minecraft.world.level.block.Blocks.YELLOW_TERRACOTTA
                            : (isCarb ? net.minecraft.world.level.block.Blocks.CALCITE : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA));
                        var mFill = isCarb ? net.minecraft.world.level.block.Blocks.CALCITE : net.minecraft.world.level.block.Blocks.TUFF;
                        for (int y = Math.min(t - 1, mTop - 3); y < mTop; y++) {
                            bp.set(x, y, z);
                            if (!chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.BEDROCK)) {
                                chunk.setBlockState(bp, mFill.defaultBlockState(), false);
                            }
                        }
                        chunk.setBlockState(bp.set(x, mTop, z), mBlk.defaultBlockState(), false);
                        floorH[lz][lx] = mTop;
                    }
                    continue;
                }

                // zoneKind == 1：严格 4 邻全局判断防水池缘（零区块边缘切缝）
                boolean isRim = false;
                boolean isDownslopeLip = false;
                for (int[] d : dirs4) {
                    int nx = x + d[0], nz = z + d[1];
                    double hNb = analytics.fhWithHalo(lx + d[0], lz + d[1]);
                    if (WaterFill.isSubmergedColumn(nx, nz, hNb)
                            || WaterFill.lavaTop(nx, nz) != WaterFill.NONE
                            || com.wegener.hydro.MacroHydro.isRiverWetColumn(nx, nz)) {
                        isRim = true;
                        break;
                    }
                    double[] caNb = com.wegener.terrain.macro.MacroTerrain.calderaAt(nx, nz);
                    if (!com.wegener.terrain.Geothermal.evalTerraceColumn(seed, nx, nz, caNb, nbOut) || nbOut[0] < 0.5) {
                        isRim = true;
                        if (hNb < L - 0.2) isDownslopeLip = true;
                    } else if ((int) nbOut[0] == 1 && (int) Math.round(nbOut[1]) < L) {
                        isRim = true;
                        isDownslopeLip = true;
                    } else if ((int) nbOut[0] == 2 && (int) Math.round(nbOut[1]) < L) {
                        isRim = true;
                        isDownslopeLip = true;
                    }
                }

                for (int y = Math.max(t + 2, L + 4); y > L; y--) {
                    bp.set(x, y, z);
                    chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                }

                if (isRim) {
                    var rimTopBlk = isCarb
                        ? ((isDownslopeLip && sFrac < 0.72 && flowAxisW > 0.35 && nFine < 0.32)
                            ? (nVal < 0.5 ? net.minecraft.world.level.block.Blocks.YELLOW_TERRACOTTA
                                : net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA)
                            : (nVal < 0.72 ? net.minecraft.world.level.block.Blocks.CALCITE
                                : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA))
                        : (nVal < 0.46 ? net.minecraft.world.level.block.Blocks.TUFF
                            : nVal < 0.80 ? net.minecraft.world.level.block.Blocks.LIGHT_GRAY_TERRACOTTA
                            : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA);
                    bp.set(x, L, z);
                    chunk.setBlockState(bp, rimTopBlk.defaultBlockState(), false);
                    int wallBot = Math.max(chunk.getMinBuildHeight() + 2, Math.min(t - 1, L - 5));
                    for (int y = L - 1; y >= wallBot; y--) {
                        bp.set(x, y, z);
                        if (chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.BEDROCK)) break;
                        net.minecraft.world.level.block.Block wBlk;
                        if (isCarb) {
                            if (isDownslopeLip && flowAxisW > 0.35 && nFine < 0.28) {
                                wBlk = ((x + y) & 1) == 0 ? net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA
                                    : net.minecraft.world.level.block.Blocks.YELLOW_TERRACOTTA;
                            } else {
                                double fN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0xCA17EL, x + y * 0.25, z - y * 0.25, 6.0, 2, 0.5);
                                wBlk = fN < 0.50 ? net.minecraft.world.level.block.Blocks.CALCITE
                                    : fN < 0.85 ? net.minecraft.world.level.block.Blocks.DRIPSTONE_BLOCK
                                    : net.minecraft.world.level.block.Blocks.SMOOTH_SANDSTONE;
                            }
                        } else {
                            wBlk = nVal < 0.50 ? net.minecraft.world.level.block.Blocks.TUFF
                                : nVal < 0.85 ? net.minecraft.world.level.block.Blocks.LIGHT_GRAY_TERRACOTTA
                                : net.minecraft.world.level.block.Blocks.CALCITE;
                        }
                        chunk.setBlockState(bp, wBlk.defaultBlockState(), false);
                    }
                    floorH[lz][lx] = L;
                } else {
                    int depth = (isCarb && dLobe < 0.48 && L >= 66) ? 2 : 1;
                    int bedY = L - depth;
                    for (int y = L; y > bedY; y--) {
                        bp.set(x, y, z);
                        chunk.setBlockState(bp, hotWater(), false);
                    }
                    net.minecraft.world.level.block.Block bedTop = isCarb
                        ? ((sFrac < 0.68 && flowAxisW > 0.42 && nFine < 0.36)
                            ? (nVal < 0.55 ? net.minecraft.world.level.block.Blocks.YELLOW_TERRACOTTA
                                : net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA)
                            : (nVal < 0.75 ? net.minecraft.world.level.block.Blocks.CALCITE
                                : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA))
                        : (nVal < 0.55 ? net.minecraft.world.level.block.Blocks.LIGHT_GRAY_TERRACOTTA
                            : nVal < 0.85 ? net.minecraft.world.level.block.Blocks.TUFF
                            : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA);
                    var subBlk = isCarb ? net.minecraft.world.level.block.Blocks.CALCITE : net.minecraft.world.level.block.Blocks.TUFF;
                    bp.set(x, bedY, z);
                    chunk.setBlockState(bp, bedTop.defaultBlockState(), false);
                    int sealBot = Math.max(chunk.getMinBuildHeight() + 2, Math.min(t - 1, bedY - 2));
                    for (int y = bedY - 1; y >= sealBot; y--) {
                        bp.set(x, y, z);
                        if (chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.BEDROCK)) break;
                        if (chunk.getBlockState(bp).isAir() || y >= bedY - 1) {
                            chunk.setBlockState(bp, subBlk.defaultBlockState(), false);
                        }
                    }
                    floorH[lz][lx] = bedY;
                    waterTop[lz][lx] = L;
                }
            }
        }
    }

    /** 0080h：装饰（FEATURES）阶段先垫岸再放原版与 Wegener 统一装饰（共享 {@link ChunkAnalyticsCache} 与 {@link ChunkDecorationContext}）。
     *  此时四邻区块已到 CARVERS（灌水在 SURFACE 已完成），只读四邻真实方块；二次补垫仅重扫 {@code [-2..17]²} 脏窗口，零改动直接 O(1) 早退。 */
    @Override
    public void applyBiomeDecoration(net.minecraft.world.level.WorldGenLevel level,
                                     net.minecraft.world.level.chunk.ChunkAccess chunk,
                                     net.minecraft.world.level.StructureManager structureManager) {
        var pos = chunk.getPos();
        ChunkAnalyticsCache.ChunkAnalytics analytics = ChunkAnalyticsCache.get(pos.x, pos.z);
        BankPassState bankState = raiseBanksPass1(level, chunk);   // 跌水坎 + 垫岸
        super.applyBiomeDecoration(level, chunk, structureManager);
        ChunkDecorationContext decoCtx = ChunkDecorationContext.create(level, chunk, analytics);
        WegenerSurfaceFeatures.postDecoration(decoCtx);
        if (bankState != null) {
            raiseBanksPass2(level, chunk, bankState);              // 0131 装饰后差量补垫（仅重扫 [-2..17]²，有改动才全窗封岸）
        }
    }

    private static boolean chunkOutsideTundraRange(int x0, int z0, int maxH) {
        double hCheck = Math.max(63.0, maxH);
        return com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 8.0, z0 + 8.0, hCheck) >= 13.5
            && com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0, hCheck) >= 13.5
            && com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 15.0, z0, hCheck) >= 13.5
            && com.wegener.climate.MacroClimate.temperatureAtHeight(x0, z0 + 15.0, hCheck) >= 13.5
            && com.wegener.climate.MacroClimate.temperatureAtHeight(x0 + 15.0, z0 + 15.0, hCheck) >= 13.5;
    }

    /** 冻原三带与冰缘寒漠表面后处理：冻胀丘冰核/热融坑疤、永久冻土冰楔、多边形冻胀环、热融湖苔原岸、冰川漂砾与地衣、风积雪斑。 */
    private static void tundraPeriglacialSurface(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                                 net.minecraft.core.BlockPos.MutableBlockPos bp,
                                                 int[][] h, int maxH, int[][] waterTop,
                                                 ChunkAnalyticsCache.ChunkAnalytics analytics,
                                                 SurfaceZoneMap zoneMap) {
        boolean subSeaCand = analytics.hasSubSeaBasin;
        if ((maxH < 62 && !subSeaCand) || !zoneMap.hasTundra || chunkOutsideTundraRange(x0, z0, maxH)) return;

        double[] h2 = analytics.fhHalo2();
        int[][] hPad = new int[18][18];
        for (int lz = 0; lz < 16; lz++) {
            System.arraycopy(h[lz], 0, hPad[lz + 1], 1, 16);
        }
        for (int k = -1; k <= 16; k++) {
            hPad[0][k + 1] = (int) Math.ceil(h2[20 + (k + 2)]) - 1;
            hPad[17][k + 1] = (int) Math.ceil(h2[18 * 20 + (k + 2)]) - 1;
            if (k >= 0 && k < 16) {
                hPad[k + 1][0] = (int) Math.ceil(h2[(k + 2) * 20 + 1]) - 1;
                hPad[k + 1][17] = (int) Math.ceil(h2[(k + 2) * 20 + 18]) - 1;
            }
        }

        long seed = com.wegener.climate.MacroClimate.seed();
        final double POLY_CELL = 14.0;

        // 1. 静水冻胀丘冰核、热融湖边泥炭缘、Voronoi 多边形冻胀分选土石环、永冻冰楔与地衣
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int y0 = h[lz][lx];
                if (y0 < 62 && !subSeaCand) continue;
                var zone = zoneMap.at(lx, lz);
                if (zone == null || !zone.isTundra()) continue;
                int x = x0 + lx, z = z0 + lz;
                if (waterTop[lz][lx] != WaterFill.NONE) continue;
                if (y0 < 62 && WaterFill.columnSeaOrInlandTop(x, z, analytics.fhAt(lx, lz), 63) != WaterFill.NONE) {
                    continue;
                }
                if (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                        || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 1.5
                        || VolcanicLavaFlows.sample(seed, x, z) != null) continue;

                bp.set(x, y0, z);
                var st0 = chunk.getBlockState(bp);
                if (st0.isAir() || !st0.getFluidState().isEmpty()) continue;

                double tLoc = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, y0);
                int ym = hPad[lz + 1][lx], yp = hPad[lz + 1][lx + 2];
                int zm = hPad[lz][lx + 1], zp = hPad[lz + 2][lx + 1];
                double gx = 0.5 * (yp - ym), gz = 0.5 * (zp - zm);
                double slope = Math.hypot(gx, gz);
                boolean onStoneRim = false;

                double[] pingo = com.wegener.terrain.Relief.pingoCoreInfo(x, z);
                if (pingo != null && pingo[0] < 0.78) {
                    int coreDepth = 2 + (int) Math.round(6.0 * (1.0 - pingo[0] / 0.78));
                    var iceSt = (pingo[0] < 0.35 ? net.minecraft.world.level.block.Blocks.BLUE_ICE
                        : net.minecraft.world.level.block.Blocks.PACKED_ICE).defaultBlockState();
                    for (int dy = 2; dy <= coreDepth + 1 && y0 - dy >= 58; dy++) {
                        bp.set(x, y0 - dy, z);
                        var sub = chunk.getBlockState(bp);
                        if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(net.minecraft.world.level.block.Blocks.BEDROCK)) {
                            chunk.setBlockState(bp, iceSt, false);
                        }
                    }
                    if (pingo[2] > 0.5 && pingo[0] < 0.36) {
                        double rs = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x91A61L, x, z, 12.0, 2, 0.5);
                        chunk.setBlockState(bp.set(x, y0, z),
                            (rs < 0.42 ? net.minecraft.world.level.block.Blocks.GRAVEL
                                : rs < 0.75 ? net.minecraft.world.level.block.Blocks.MUD
                                : net.minecraft.world.level.block.Blocks.COARSE_DIRT).defaultBlockState(), false);
                        onStoneRim = true;
                    }
                }

                if (!onStoneRim && tLoc < 0.0) {
                    double rho = com.wegener.erosion.MacroErosion.pondRhoWithin(x, z, Math.nextUp(1.45));
                    if (rho >= 1.0 && rho <= 1.45) {
                        double rw = com.wegener.util.GeoMath.sstep01((1.45 - rho) / 0.45);
                        double rh = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x7E201L, x, z, 14.0, 2, 0.5);
                        if (rh < 0.78 * rw) {
                            var rimSt = (rh < 0.28 ? net.minecraft.world.level.block.Blocks.MUD
                                : rh < 0.56 ? net.minecraft.world.level.block.Blocks.PODZOL
                                : net.minecraft.world.level.block.Blocks.MOSS_BLOCK).defaultBlockState();
                            chunk.setBlockState(bp.set(x, y0, z), rimSt, false);
                            if (tLoc < -7.0 && rh < 0.16 * rw && y0 >= 65) {
                                bp.set(x, y0 - 2, z);
                                var sub = chunk.getBlockState(bp);
                                if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(net.minecraft.world.level.block.Blocks.BEDROCK)) {
                                    chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState(), false);
                                }
                            }
                        }
                    }
                }

                if (zone == com.wegener.climate.ClimateZone.PERIGLACIAL_BARRENS || tLoc < -5.0) {
                    if (slope < 0.55) {
                        double wx = x + 1.8 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x90171L, x, z, 18.0, 2, 0.5);
                        double wz = z + 1.8 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x90172L, x, z, 18.0, 2, 0.5);
                        double uSlope = slope >= 0.35 ? 0.35 * com.wegener.util.GeoMath.sstep01((slope - 0.35) / 0.80) : 0.0;
                        double sxU = slope > 1e-4 ? gx / slope : 1.0, szU = slope > 1e-4 ? gz / slope : 0.0;
                        long cx0 = (long) Math.floor(wx / POLY_CELL), cz0 = (long) Math.floor(wz / POLY_CELL);
                        double d1 = 1e9, d2 = 1e9;
                        for (long oz = cz0 - 1; oz <= cz0 + 1; oz++) {
                            for (long ox = cx0 - 1; ox <= cx0 + 1; ox++) {
                                double px = (ox + 0.18 + 0.64 * SurfaceMaterialResolver.colHash01(seed, ox, oz, 0x90173L)) * POLY_CELL;
                                double pz = (oz + 0.18 + 0.64 * SurfaceMaterialResolver.colHash01(seed, ox, oz, 0x90174L)) * POLY_CELL;
                                double dx = wx - px, dz = wz - pz;
                                if (uSlope > 0.0) {
                                    double proj = dx * sxU + dz * szU;
                                    dx -= uSlope * proj * sxU;
                                    dz -= uSlope * proj * szU;
                                }
                                double dSq = dx * dx + dz * dz;
                                if (dSq < d1) { d2 = d1; d1 = dSq; } else if (dSq < d2) { d2 = dSq; }
                            }
                        }
                        double edge = (Math.sqrt(d2) - Math.sqrt(d1)) / POLY_CELL;
                        if (edge < 0.125) {
                            onStoneRim = true;
                            double rm = 0.5 + 0.45 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x90175L, x, z, 22.0, 2, 0.5);
                            var rimB = zone == com.wegener.climate.ClimateZone.PERIGLACIAL_BARRENS
                                ? (rm < 0.55 ? net.minecraft.world.level.block.Blocks.ANDESITE
                                    : net.minecraft.world.level.block.Blocks.TUFF)
                                : (rm < 0.50 ? net.minecraft.world.level.block.Blocks.ANDESITE
                                    : net.minecraft.world.level.block.Blocks.COARSE_DIRT);
                            bp.set(x, y0, z);
                            if (SurfaceBlockPredicates.isExposeSoil(chunk.getBlockState(bp).getBlock(), false)
                                    || chunk.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.STONE)) {
                                chunk.setBlockState(bp, rimB.defaultBlockState(), false);
                            }
                            if (edge < 0.11 && tLoc < -4.0 && y0 >= 65) {
                                int wedgeDepth = (edge < 0.08 && tLoc < -7.5) ? 3 : 2;
                                for (int dy = 2; dy <= wedgeDepth; dy++) {
                                    bp.set(x, y0 - dy, z);
                                    var sub = chunk.getBlockState(bp);
                                    if (!sub.isAir() && sub.getFluidState().isEmpty() && !sub.is(net.minecraft.world.level.block.Blocks.BEDROCK)) {
                                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState(), false);
                                    }
                                }
                            }
                        }
                    }
                    if (!onStoneRim && zone == com.wegener.climate.ClimateZone.PERIGLACIAL_BARRENS && slope < 0.65
                            && chunk.getBlockState(bp.set(x, y0, z)).is(net.minecraft.world.level.block.Blocks.STONE)) {
                        double pn = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x90176L, x, z, 24.0, 2, 0.5);
                        if (pn > 0.64) {
                            chunk.setBlockState(bp.set(x, y0, z),
                                (pn < 0.80 ? net.minecraft.world.level.block.Blocks.GRAVEL
                                    : net.minecraft.world.level.block.Blocks.COARSE_DIRT).defaultBlockState(), false);
                        }
                    }
                }

                // 湿润洼地与泥炭斑块替换为苔藓块（阴湿泥炭藓垫基底）
                double concaveCol = Math.max(0.0, 0.25 * (ym + yp + zm + zp) - y0);
                if (!onStoneRim && (zone == com.wegener.climate.ClimateZone.FOREST_TUNDRA || zone == com.wegener.climate.ClimateZone.TUNDRA)
                        && y0 >= 62 && SurfaceBlockPredicates.isExposeSoil(st0.getBlock(), false)) {
                    double mossN = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x7055L, x, z, 24.0, 2, 0.5);
                    if (concaveCol >= 0.65 || mossN > 0.64) {
                        chunk.setBlockState(bp.set(x, y0, z), net.minecraft.world.level.block.Blocks.MOSS_BLOCK.defaultBlockState(), false);
                    }
                }

                // 地衣：顺鹿地衣与贴岩寒漠地衣（需上方空气）
                bp.set(x, y0 + 1, z);
                if (chunk.getBlockState(bp).isAir()) {
                    var topCur = chunk.getBlockState(bp.set(x, y0, z));
                    var topBlk = topCur.getBlock();
                    if (!onStoneRim && (zone == com.wegener.climate.ClimateZone.FOREST_TUNDRA || zone == com.wegener.climate.ClimateZone.TUNDRA)
                            && (topBlk == net.minecraft.world.level.block.Blocks.GRASS_BLOCK
                                || topBlk == net.minecraft.world.level.block.Blocks.PODZOL
                                || topBlk == net.minecraft.world.level.block.Blocks.MOSS_BLOCK
                                || topBlk == net.minecraft.world.level.block.Blocks.COARSE_DIRT)) {
                        double ln = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x11C4EL, x, z, 22.0, 2, 0.5);
                        double thr = zone == com.wegener.climate.ClimateZone.TUNDRA ? 0.12 : 0.24;
                        if (ln > thr && SurfaceMaterialResolver.colHash01(seed, x, z, 0x11C41L) < 0.42) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z),
                                com.wegener.block.WegenerBlocks.REINDEER_LICHEN.get().defaultBlockState(), false);
                        }
                    } else if (topBlk == net.minecraft.world.level.block.Blocks.STONE
                            || topBlk == net.minecraft.world.level.block.Blocks.ANDESITE
                            || topBlk == net.minecraft.world.level.block.Blocks.GRANITE
                            || topBlk == net.minecraft.world.level.block.Blocks.COBBLESTONE
                            || topBlk == net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE
                            || topBlk == net.minecraft.world.level.block.Blocks.GRAVEL) {
                        double aln = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xA2C71L, x, z, 19.0, 2, 0.5);
                        if (aln > 0.10 && SurfaceMaterialResolver.colHash01(seed, x, z, 0xA2C72L) < 0.36) {
                            chunk.setBlockState(bp.set(x, y0 + 1, z),
                                com.wegener.block.WegenerBlocks.ARCTIC_LICHEN.get().defaultBlockState()
                                    .setValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(net.minecraft.core.Direction.DOWN), true),
                                false);
                        }
                    }
                }
            }
        }

        // 2. 散落圆石冰川漂砾簇（3–5 格自然石堆与附着极地壳状地衣，严格落在 [1..14]，免跨区块切割）
        int bCellX = Math.floorDiv(x0 + 8, 16), bCellZ = Math.floorDiv(z0 + 8, 16);
        if (SurfaceMaterialResolver.colHash01(seed, bCellX, bCellZ, 0xE22A71L) < 0.28) {
            int lxB = 2 + (int) (12 * SurfaceMaterialResolver.colHash01(seed, bCellX, bCellZ, 0xE22A72L));
            int lzB = 2 + (int) (12 * SurfaceMaterialResolver.colHash01(seed, bCellX, bCellZ, 0xE22A73L));
            int bx = x0 + lxB, bz = z0 + lzB;
            int yB = h[lzB][lxB];
            if ((yB >= 62 || (subSeaCand && WaterFill.columnSeaOrInlandTop(bx, bz, yB + 0.5, 63) == WaterFill.NONE))
                    && zoneMap.at(lxB, lzB) != null && zoneMap.at(lxB, lzB).isTundra()
                    && waterTop[lzB][lxB] == WaterFill.NONE
                    && !com.wegener.hydro.MacroHydro.isRiverWetColumn(bx, bz)
                    && com.wegener.erosion.Drainage.creekSignedEdgeDistance(bx, bz) > 2.5
                    && VolcanicLavaFlows.sample(seed, bx, bz) == null) {
                var ground = chunk.getBlockState(bp.set(bx, yB, bz));
                if (!ground.isAir() && ground.getFluidState().isEmpty() && ground.blocksMotion()) {
                    double rRock = SurfaceMaterialResolver.colHash01(seed, bx, bz, 0xE22A74L);
                    var coreRock = (rRock < 0.45 ? net.minecraft.world.level.block.Blocks.STONE
                        : rRock < 0.80 ? net.minecraft.world.level.block.Blocks.ANDESITE
                        : net.minecraft.world.level.block.Blocks.TUFF).defaultBlockState();
                    var mossRock = net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                    var lichen = com.wegener.block.WegenerBlocks.ARCTIC_LICHEN.get().defaultBlockState()
                        .setValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(net.minecraft.core.Direction.DOWN), true);

                    int[][] bOffs = {{0, 0}, {1, 0}, {0, 1}, {-1, 0}, {0, -1}};
                    int clusterN = 3 + (int) (3 * SurfaceMaterialResolver.colHash01(seed, bx, bz, 0xE22A75L));
                    int rot = (int) (4 * SurfaceMaterialResolver.colHash01(seed, bx, bz, 0xE22A76L)) & 3;
                    for (int k = 0; k < clusterN; k++) {
                        int[] bo = k == 0 ? bOffs[0] : bOffs[1 + ((k - 1 + rot) & 3)];
                        int pxL = lxB + bo[0], pzL = lzB + bo[1];
                        if (pxL < 1 || pxL > 14 || pzL < 1 || pzL > 14) continue;
                        int py = h[pzL][pxL];
                        if (Math.abs(py - yB) > 1) continue;
                        int px = x0 + pxL, pz = z0 + pzL;
                        if (waterTop[pzL][pxL] != WaterFill.NONE
                                || com.wegener.hydro.MacroHydro.isRiverWetColumn(px, pz)
                                || VolcanicLavaFlows.sample(seed, px, pz) != null) continue;
                        var pGround = chunk.getBlockState(bp.set(px, py, pz));
                        if (pGround.isAir() || !pGround.getFluidState().isEmpty() || !pGround.blocksMotion()) continue;

                        int capY = py + (k == 0 ? 2 : 1);
                        for (int ry = py + 1; ry <= capY; ry++) {
                            chunk.setBlockState(bp.set(px, ry, pz),
                                (k > 1 && SurfaceMaterialResolver.colHash01(seed, px, pz, 0xE22A77L) < 0.40) ? mossRock : coreRock, false);
                        }
                        bp.set(px, capY + 1, pz);
                        if (chunk.getBlockState(bp).isAir() && (k == 0 || SurfaceMaterialResolver.colHash01(seed, px, pz, 0xE22A78L) < 0.65)) {
                            chunk.setBlockState(bp, lichen, false);
                        }
                        h[pzL][pxL] = capY;
                        hPad[pzL + 1][pxL + 1] = capY;
                    }
                }
            }
        }

        // 3. 风向驱动冻原风积雪斑（迎风高脊裸露，背风坡与微洼地聚雪，保留三色冻原与石环基底并同步 snowy=true）
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int y0 = h[lz][lx];
                if (y0 < 62 && !subSeaCand) continue;
                var zone = zoneMap.at(lx, lz);
                if (zone == null || !zone.isTundra()) continue;
                int x = x0 + lx, z = z0 + lz;
                if (waterTop[lz][lx] != WaterFill.NONE) continue;
                if (y0 < 62 && WaterFill.columnSeaOrInlandTop(x, z, analytics.fhAt(lx, lz), 63) != WaterFill.NONE) {
                    continue;
                }
                if (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                        || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 1.5
                        || VolcanicLavaFlows.sample(seed, x, z) != null) continue;
                bp.set(x, y0 + 1, z);
                if (!chunk.getBlockState(bp).isAir()) continue;
                bp.set(x, y0, z);
                var st0 = chunk.getBlockState(bp);
                if (st0.isAir() || !st0.getFluidState().isEmpty()
                        || !st0.isFaceSturdy(chunk, bp, net.minecraft.core.Direction.UP)
                        || st0.is(net.minecraft.tags.BlockTags.SNOW_LAYER_CANNOT_SURVIVE_ON)) continue;

                double tLoc = com.wegener.climate.MacroClimate.temperatureAtHeight(x, z, y0);
                double pLoc = com.wegener.climate.MacroClimate.precipitation(x, z);
                double cold;
                double baseCov;
                if (zone == com.wegener.climate.ClimateZone.FOREST_TUNDRA) {
                    cold = com.wegener.util.GeoMath.sstep01((-tLoc + 0.5) / 8.0);
                    baseCov = 0.18;
                } else if (zone == com.wegener.climate.ClimateZone.PERIGLACIAL_BARRENS) {
                    cold = com.wegener.util.GeoMath.sstep01((-tLoc - 2.0) / 8.5);
                    baseCov = 0.28;
                } else {
                    cold = com.wegener.util.GeoMath.sstep01((-tLoc - 1.5) / 9.0);
                    baseCov = 0.34;
                }
                if (cold <= 0.02) continue;

                int ym = hPad[lz + 1][lx], yp = hPad[lz + 1][lx + 2];
                int zm = hPad[lz][lx + 1], zp = hPad[lz + 2][lx + 1];
                double gx = ((hPad[lz][lx + 2] + 2.0 * yp + hPad[lz + 2][lx + 2])
                           - (hPad[lz][lx] + 2.0 * ym + hPad[lz + 2][lx])) * 0.125;
                double gz = ((hPad[lz + 2][lx] + 2.0 * zp + hPad[lz + 2][lx + 2])
                           - (hPad[lz][lx] + 2.0 * zm + hPad[lz][lx + 2])) * 0.125;
                double slope = Math.hypot(gx, gz);
                double concave = Math.max(0.0, 0.25 * (ym + yp + zm + zp) - y0 - 0.35);
                double[] wind = com.wegener.climate.MacroClimate.windUpwindPublic(z);
                double lee = Math.max(0.0, -(gx * wind[0] + gz * wind[1]));

                double wetSnow = 0.45 + 0.55 * com.wegener.util.GeoMath.sstep01((pLoc - 0.04) / 0.22);
                double patch = 0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(seed ^ 0x5A0DFL, x * 1.1, z * 0.85, 42.0, 2, 0.5);
                double snowCov = cold * wetSnow * (baseCov + 0.42 * com.wegener.util.GeoMath.sstep01(concave / 1.2)
                    + 0.34 * com.wegener.util.GeoMath.sstep01(lee / 0.9) + 0.42 * (patch - 0.5));
                if (zone == com.wegener.climate.ClimateZone.PERIGLACIAL_BARRENS && concave < 0.05 && slope > 0.45 && lee < 0.1) {
                    snowCov *= 0.48;   // 寒漠高脊风蚀面保持碎石/地衣裸露
                }
                if (snowCov > 0.24) {
                    net.minecraft.world.level.block.state.BlockState snowSt;
                    if (snowCov > 0.86) {
                        snowSt = net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState();
                    } else {
                        int layers = snowCov > 0.70 ? 4 : snowCov > 0.54 ? 3 : snowCov > 0.38 ? 2 : 1;
                        snowSt = net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, layers);
                    }
                    if (st0.hasProperty(net.minecraft.world.level.block.SnowyDirtBlock.SNOWY)) {
                        chunk.setBlockState(bp, st0.setValue(net.minecraft.world.level.block.SnowyDirtBlock.SNOWY, true), false);
                    }
                    chunk.setBlockState(bp.set(x, y0 + 1, z), snowSt, false);
                }
            }
        }
    }

    /**
     * 不许悬空水。三条规则，都只看四邻的<b>真实</b>方块：
     * <ol>
     * <li><b>托底</b>：本区块水列里，水面以下被原版洞穴雕刻掏空的空气用河床材料填实（雕刻在灌水之后，否则河水悬在洞顶上漏下去）。</li>
     * <li><b>跌水坎</b>：本区块的水列若低于某个四邻水列的水面（河面逐级下降的台阶、湖泊出口、入海河口），把本列从河床填实到
     *     邻列水面高度。否则高处的水越过台阶流上低处水面，流动水同时挨两格水源时按"无限水"规则就地生成新水源，
     *     整片相连的低水面会被一路抬到高水位、再漫上按低水位垫的岸（实测）。填成坎后高低两水面不接触，没有流动。</li>
     * <li><b>垫岸</b>：本区块的无水列若低于某个四邻水列的水面，用本列表层方块垫到该水面（天然堤）。
     *     垫高范围内不阻挡运动的方块（邻区块先装饰时种下的草、花）一并换掉——实测一朵虞美人就让水漫了过去。</li>
     * </ol>
     * 规则只改本区块、只读四邻真实方块（装饰阶段四邻已灌完水）→ 不依赖水文函数（其粗格状态有记忆、不同区块不同时刻算同一列可差 1–2 格）。
     */
    private static final int BANK_R = 16;
    private static final int BANK_W = 16 + 2 * BANK_R;

    /** 单次 {@code applyBiomeDecoration} 内共享的 48×48 垫岸窗口快照（二轮仅差量重扫 {@code [-2..17]²}，免重复全窗扫描）。 */
    private static final class BankPassState {
        final net.minecraft.world.level.chunk.ChunkAccess[][] chunks;
        final int[][] chunkMaxWetY;
        final int[][] wt;
        final int[][] of;
        final int[][] icefallTop;
        final boolean[][] hasTopIce;
        final int minActiveWaterY;
        final int minY;
        final int yMax;

        BankPassState(net.minecraft.world.level.chunk.ChunkAccess[][] chunks, int[][] chunkMaxWetY,
                      int[][] wt, int[][] of, int[][] icefallTop, boolean[][] hasTopIce,
                      int minActiveWaterY, int minY, int yMax) {
            this.chunks = chunks;
            this.chunkMaxWetY = chunkMaxWetY;
            this.wt = wt;
            this.of = of;
            this.icefallTop = icefallTop;
            this.hasTopIce = hasTopIce;
            this.minActiveWaterY = minActiveWaterY;
            this.minY = minY;
            this.yMax = yMax;
        }
    }

    /**
     * 判别 (x, y, z) 处的 {@code Blocks.ICE} 是否为真实结冰水面盖层，而非陆地冰川冰塔（{@code BlueIcePlanner}）、
     * 冰山或已雕琢冰瀑帘的固态冰块：
     * <ul>
     *   <li>下方紧邻液态水源块（{@code WATER && isSource}）→ 真封冰水面；</li>
     *   <li>下方为 {@code PACKED_ICE}/{@code BLUE_ICE}/{@code SNOW_BLOCK}/{@code POWDER_SNOW}/{@code ICE}/{@code AIR} → 固态冰川/冰瀑/冰锥，绝非水面；</li>
     *   <li>1 格浅溪/浅河整格冻透坐落于河床时，核验 {@link ChunkAnalyticsCache#waterTopAt} 或海面/海下内陆湖基准水顶 ≥ y。</li>
     * </ul>
     */
    private static boolean isFrozenWaterSurfaceIce(net.minecraft.world.level.chunk.ChunkAccess c,
                                                   int x, int y, int z, int minY,
                                                   net.minecraft.core.BlockPos.MutableBlockPos bp) {
        if (y - 1 >= minY) {
            bp.set(x, y - 1, z);
            var below = c.getBlockState(bp);
            var bfs = below.getFluidState();
            if (bfs.is(net.minecraft.tags.FluidTags.WATER) && bfs.isSource()) {
                return true;
            }
            if (below.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)
                    || below.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)
                    || below.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK)
                    || below.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                    || below.is(net.minecraft.world.level.block.Blocks.ICE)
                    || below.isAir()) {
                return false;
            }
        }
        int wtAna = ChunkAnalyticsCache.waterTopAt(x, z);
        if (wtAna != WaterFill.NONE && y <= wtAna) {
            return true;
        }
        if (y <= WaterFill.SEA - 1) {
            double fh = ChunkAnalyticsCache.fhAt(x, z);
            int baseW = WaterFill.columnSeaOrInlandTop(x, z, fh, WaterFill.SEA);
            if (baseW != WaterFill.NONE && y <= baseW) {
                return true;
            }
        }
        return false;
    }

    private static void scanBankColumn(net.minecraft.world.level.chunk.ChunkAccess c, int x, int z,
                                       int minY, int yMax, int minActiveWaterY, int colWetCap,
                                       net.minecraft.core.BlockPos.MutableBlockPos bp,
                                       int[] outTF, boolean[] outIce) {
        int f = c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, x, z) + 1;
        boolean strippedCover = false;
        while (f > minY) {
            int cy = f - 1;
            bp.set(x, cy, z);
            var fb = c.getBlockState(bp);
            if (fb.is(net.minecraft.world.level.block.Blocks.SNOW)
                    || fb.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                    || (fb.is(net.minecraft.world.level.block.Blocks.ICE)
                        && isFrozenWaterSurfaceIce(c, x, cy, z, minY, bp))
                    || fb.is(net.minecraft.world.level.block.Blocks.LILY_PAD)
                    || fb.is(net.minecraft.world.level.block.Blocks.MANGROVE_ROOTS)
                    || fb.is(net.minecraft.tags.BlockTags.LEAVES)) {
                f--;
                strippedCover = true;
            } else if (strippedCover && (fb.isAir() || !fb.getFluidState().isEmpty())) {
                f--;
            } else {
                break;
            }
        }
        int t = Integer.MIN_VALUE;
        boolean topIce = false;
        if (colWetCap >= minActiveWaterY - 1) {
            int ws = Math.max(
                c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, x, z),
                c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z));
            if (ws >= f) {
                int yHi = Math.min(colWetCap, Math.min(ws, yMax));
                for (int y = yHi; y >= f; y--) {
                    bp.set(x, y, z);
                    var bsY = c.getBlockState(bp);
                    if (bsY.is(net.minecraft.world.level.block.Blocks.ICE)) {
                        if (isFrozenWaterSurfaceIce(c, x, y, z, minY, bp)) {
                            t = y;
                            topIce = true;
                            break;
                        }
                        continue;
                    }
                    var fs = bsY.getFluidState();
                    // 只认水源块高度作为真水面；忽略悬空瀑布（LEVEL=8）或流动水（LEVEL=1），防止跨区块或二次补垫把瀑布水帘当水源水平扩淹
                    if (fs.is(net.minecraft.tags.FluidTags.WATER) && fs.isSource()) {
                        t = y;
                        break;
                    }
                }
            }
        }
        int sculptedIceTop = Integer.MIN_VALUE;
        if (t == Integer.MIN_VALUE && f - 1 >= minActiveWaterY) {
            bp.set(x, f - 1, z);
            var topSt = c.getBlockState(bp);
            if (topSt.is(net.minecraft.world.level.block.Blocks.ICE)
                    || topSt.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)
                    || topSt.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)) {
                boolean dryCand = isDryFallCandidate(x, z) || com.wegener.hydro.MacroHydro.isWaterfallChuteColumn(x, z);
                boolean wetCand = !dryCand && (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                    || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6);
                if (dryCand || wetCand) {
                    int origAirY = (int) Math.ceil(ChunkAnalyticsCache.fhAt(x, z));
                    int minTop = dryCand ? origAirY : (origAirY + 1);
                    if (f - 1 >= minTop
                            && com.wegener.climate.MacroClimate.riverTemperatureAtHeight(x, z, (f - 1) + 0.5) <= -5.0) {
                        sculptedIceTop = f - 1;
                    }
                }
            }
        }
        outTF[0] = t;
        outTF[1] = f;
        outTF[2] = sculptedIceTop;
        outIce[0] = topIce;
    }

    private static BankPassState raiseBanksPass1(net.minecraft.world.level.WorldGenLevel level,
                                                 net.minecraft.world.level.chunk.ChunkAccess chunk) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        int yMax = level.getMaxBuildHeight() - 2;
        int minY = level.getMinBuildHeight();

        boolean subSeaRiver = com.wegener.hydro.MacroHydro.chunkMayHaveSubSeaBasin(x0 - 16, z0 - 16)
            || com.wegener.hydro.MacroHydro.chunkMayHaveSubSeaBasin(x0 + 16, z0 - 16)
            || com.wegener.hydro.MacroHydro.chunkMayHaveSubSeaBasin(x0 - 16, z0 + 16)
            || com.wegener.hydro.MacroHydro.chunkMayHaveSubSeaBasin(x0 + 16, z0 + 16);
        int minActiveWaterY = subSeaRiver ? (minY + 1) : WaterFill.SEA;

        // 预扫 3×3 区块在 minActiveWaterY 以上的区块段：海洋仅在 SEA - 1 (62) 处含水，常态块检查 SEA 切片 O(1) 免分配跳过纯洋区
        var chunks = new net.minecraft.world.level.chunk.ChunkAccess[3][3];
        int[][] chunkMaxWetY = new int[3][3];
        int globalMaxWetY = Integer.MIN_VALUE;
        int seaSec = Math.max(0, chunk.getSectionIndex(WaterFill.SEA));
        int seaSliceY = WaterFill.SEA & 15;
        for (int dzc = -1; dzc <= 1; dzc++) {
            for (int dxc = -1; dxc <= 1; dxc++) {
                var c = (dxc == 0 && dzc == 0) ? chunk : level.getChunk(pos.x + dxc, pos.z + dzc);
                chunks[dxc + 1][dzc + 1] = c;
                var secs = c.getSections();
                int cMax = Integer.MIN_VALUE;
                int hiBoundSec = subSeaRiver ? -1 : seaSec;
                for (int si = secs.length - 1; si > hiBoundSec; si--) {
                    var sec = secs[si];
                    if (sec != null && !sec.hasOnlyAir()
                            && sec.maybeHas(s -> !s.getFluidState().isEmpty() || s.is(net.minecraft.world.level.block.Blocks.ICE))) {
                        cMax = Math.min(yMax, (c.getSectionYFromSectionIndex(si) << 4) + 15);
                        break;
                    }
                }
                if (!subSeaRiver && cMax == Integer.MIN_VALUE && seaSec < secs.length) {
                    var seaS = secs[seaSec];
                    if (seaS != null && !seaS.hasOnlyAir()
                            && seaS.maybeHas(s -> !s.getFluidState().isEmpty() || s.is(net.minecraft.world.level.block.Blocks.ICE))) {
                        boolean wetAtSea = false;
                        outerSea:
                        for (int lzs = 0; lzs < 16; lzs++) {
                            for (int lxs = 0; lxs < 16; lxs++) {
                                var bs = seaS.getBlockState(lxs, seaSliceY, lzs);
                                if (!bs.getFluidState().isEmpty() || bs.is(net.minecraft.world.level.block.Blocks.ICE)) {
                                    wetAtSea = true;
                                    break outerSea;
                                }
                            }
                        }
                        int seaSecTop = (c.getSectionYFromSectionIndex(seaSec) << 4) + 15;
                        cMax = wetAtSea ? Math.min(yMax, seaSecTop) : Math.min(yMax, WaterFill.SEA - 1);
                    }
                }
                chunkMaxWetY[dxc + 1][dzc + 1] = cMax;
                if (cMax > globalMaxWetY) globalMaxWetY = cMax;
            }
        }
        if (globalMaxWetY < minActiveWaterY) return null;

        // 0080t/0135：窗口外扩 R=16 格（利用 3×3 已加载区块完整边界 [-16..31]）——覆住跌水横向铺开、斜坡河无穷水连锁晋升与宽瀑布整条跌槽
        var bp = new net.minecraft.core.BlockPos.MutableBlockPos();
        int[][] wt = new int[BANK_W][BANK_W];
        int[][] of = new int[BANK_W][BANK_W];
        int[][] icefallTop = new int[BANK_W][BANK_W];
        boolean[][] hasTopIce = new boolean[BANK_W][BANK_W];
        int[] outTF = new int[3];
        boolean[] outIce = new boolean[1];
        boolean any = false;
        for (int j = 0; j < BANK_W; j++) {
            int z = z0 + j - BANK_R;
            int cj = (z >> 4) - pos.z + 1;
            for (int i = 0; i < BANK_W; i++) {
                int x = x0 + i - BANK_R;
                int ci = (x >> 4) - pos.x + 1;
                scanBankColumn(chunks[ci][cj], x, z, minY, yMax, minActiveWaterY, chunkMaxWetY[ci][cj], bp, outTF, outIce);
                int t = outTF[0];
                wt[j][i] = t;
                of[j][i] = outTF[1];
                icefallTop[j][i] = outTF[2];
                hasTopIce[j][i] = outIce[0];
                if (t != Integer.MIN_VALUE && t >= minActiveWaterY) any = true;
            }
        }
        if (!any) return null;   // 探测范围内无待处理活跃水位 → 不可能有台阶或溢流

        BankPassState state = new BankPassState(chunks, chunkMaxWetY, wt, of, icefallTop, hasTopIce, minActiveWaterY, minY, yMax);
        applyBankSealing(level, chunk, x0, z0, bp, state);
        return state;
    }

    /** 装饰后差量补垫：仅重扫 {@code [-2..17]²}（400 列 vs 原 2,304 列），若水位/冰盖/近水岸高均未变化则 O(1) 直接返回。 */
    private static void raiseBanksPass2(net.minecraft.world.level.WorldGenLevel level,
                                        net.minecraft.world.level.chunk.ChunkAccess chunk,
                                        BankPassState state) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        var bp = new net.minecraft.core.BlockPos.MutableBlockPos();
        int[] outTF = new int[3];
        boolean[] outIce = new boolean[1];
        int[][] wt = state.wt;
        int[][] of = state.of;
        int[][] icefallTop = state.icefallTop;
        boolean[][] hasTopIce = state.hasTopIce;
        boolean anyRelevantChange = false;

        for (int lz = -2; lz <= 17; lz++) {
            int j = lz + BANK_R;
            int z = z0 + lz;
            int cj = (z >> 4) - pos.z + 1;
            for (int lx = -2; lx <= 17; lx++) {
                int i = lx + BANK_R;
                int x = x0 + lx;
                int ci = (x >> 4) - pos.x + 1;
                int oldT = wt[j][i];
                int oldF = of[j][i];
                int oldIcefall = icefallTop[j][i];
                boolean oldIce = hasTopIce[j][i];
                scanBankColumn(state.chunks[ci][cj], x, z, state.minY, state.yMax, state.minActiveWaterY, state.yMax, bp, outTF, outIce);
                int t = outTF[0];
                int f = outTF[1];
                int scIce = outTF[2];
                boolean topIce = outIce[0];
                wt[j][i] = t;
                of[j][i] = f;
                icefallTop[j][i] = scIce;
                hasTopIce[j][i] = topIce;
                if (t != oldT || topIce != oldIce || scIce != oldIcefall || f < oldF || (t != Integer.MIN_VALUE && f != oldF)) {
                    anyRelevantChange = true;
                } else if (f > oldF && (wt[j][i - 1] != Integer.MIN_VALUE || wt[j][i + 1] != Integer.MIN_VALUE
                        || wt[j - 1][i] != Integer.MIN_VALUE || wt[j + 1][i] != Integer.MIN_VALUE)) {
                    anyRelevantChange = true;
                }
            }
        }
        if (!anyRelevantChange) return;
        applyBankSealing(level, chunk, x0, z0, bp, state);
    }

    private static void applyBankSealing(net.minecraft.world.level.WorldGenLevel level,
                                         net.minecraft.world.level.chunk.ChunkAccess chunk,
                                         int x0, int z0,
                                         net.minecraft.core.BlockPos.MutableBlockPos bp,
                                         BankPassState state) {
        final int R = BANK_R, W = BANK_W;
        int[][] wt = state.wt;
        int[][] of = state.of;
        int[][] icefallTop = state.icefallTop;
        boolean[][] hasTopIce = state.hasTopIce;
        int minActiveWaterY = state.minActiveWaterY;
        int minY = state.minY;
        int yMax = state.yMax;
        long seed = com.wegener.climate.MacroClimate.seed();
        int[][] cascadeTop = new int[W][W];
        int[][] cascadeBot = new int[W][W];
        for (int[] row : cascadeTop) java.util.Arrays.fill(row, Integer.MIN_VALUE);
        for (int[] row : cascadeBot) java.util.Arrays.fill(row, Integer.MAX_VALUE);
        byte[][] cascadeMode = new byte[W][W];   // 0=none, 1=warm(>=0°C), 2=mild(-5..0°C), 3=severe(<=-5°C)

        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        boolean hasStep = false;
        int[][] wtProm = new int[W][W];
        for (int j = 0; j < W; j++) System.arraycopy(wt[j], 0, wtProm[j], 0, W);
        for (int j = 0; j < W && !hasStep; j++) {
            for (int i = 0; i < W; i++) {
                int t = wt[j][i];
                if (t < minActiveWaterY - 1) continue;
                if ((i > 0 && wt[j][i - 1] > t && wt[j][i - 1] >= minActiveWaterY)
                        || (i + 1 < W && wt[j][i + 1] > t && wt[j][i + 1] >= minActiveWaterY)
                        || (j > 0 && wt[j - 1][i] > t && wt[j - 1][i] >= minActiveWaterY)
                        || (j + 1 < W && wt[j + 1][i] > t && wt[j + 1][i] >= minActiveWaterY)) {
                    hasStep = true;
                    break;
                }
            }
        }
        // 使用纯确定性温度判据 severeFrozen（tRiv <= -5°C）替代依赖区块装饰先后序的 hasTopIce，消除 Pass1/Pass2 跨区块筑堤缝
        boolean[][] severeFrozen = null;
        if (hasStep) {
            severeFrozen = new boolean[W][W];
            for (int j = 0; j < W; j++) {
                int z = z0 + j - R;
                for (int i = 0; i < W; i++) {
                    int t = wt[j][i];
                    if (t < minActiveWaterY - 1) continue;
                    int x = x0 + i - R;
                    if (com.wegener.climate.MacroClimate.riverTemperatureAtHeight(x, z, t + 0.5) <= -5.0) {
                        severeFrozen[j][i] = true;
                    }
                }
            }
            promoteInfiniteWaterSources(W, wtProm, of, severeFrozen, minActiveWaterY);
        }
        int[][] eff = computeEffectiveWater(W, wtProm, severeFrozen, hasStep, minActiveWaterY);

        // ① 托底：本区块水列里，水面以下被洞穴掏空的空气用河床材料填实（否则河水悬空、向洞里漏）
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int t = wt[lz + R][lx + R];
            if (t == Integer.MIN_VALUE || t < minActiveWaterY) continue;
            int x = x0 + lx, z = z0 + lz;
            net.minecraft.world.level.block.state.BlockState bed = null;
            for (int y = of[lz + R][lx + R] - 1; y >= of[lz + R][lx + R] - 2 && bed == null; y--) {
                bp.set(x, y, z);
                var b = chunk.getBlockState(bp);
                if (!b.isAir() && b.getFluidState().isEmpty()) bed = b;
            }
            if (bed == null) bed = net.minecraft.world.level.block.Blocks.GRAVEL.defaultBlockState();
            boolean waterAbove = false;
            for (int y = t; y >= of[lz + R][lx + R]; y--) {
                bp.set(x, y, z);
                var b = chunk.getBlockState(bp);
                if (!b.getFluidState().isEmpty()) { waterAbove = true; continue; }
                if (waterAbove && b.isAir()) chunk.setBlockState(bp, bed, false);
            }
        }
        // 预先按整片连通跌水口泛洪识别"真正在河/溪槽内部且连通下游水域的干跌坎"：不跳过封冰水邻，跨区块与二轮完全对称
        int[][] fallUpperW = computeFallCols(x0, z0, R, W, wt, wtProm, of, icefallTop, minActiveWaterY);
        boolean anyColdCascade = false;
        for (int j = 1; j <= W - 2; j++) for (int i = 1; i <= W - 2; i++) {
            int nbMaxW = Integer.MIN_VALUE;
            int nbMaxWithIcefall = Integer.MIN_VALUE;
            int maxFallNbFloor = Integer.MIN_VALUE;
            for (int[] d : dirs4) {
                int ni = i + d[0], nj = j + d[1];
                int wn = wtProm[nj][ni];
                if (wn > nbMaxW) nbMaxW = wn;
                int wIce = Math.max(wn, icefallTop[nj][ni]);
                if (wIce > nbMaxWithIcefall) nbMaxWithIcefall = wIce;
                if (fallUpperW[nj][ni] != Integer.MIN_VALUE && of[nj][ni] > maxFallNbFloor) {
                    maxFallNbFloor = of[nj][ni];
                }
            }
            int x = x0 + i - R, z = z0 + j - R;
            int t = wtProm[j][i];
            if (t == Integer.MIN_VALUE) {
                int compUp = fallUpperW[j][i];
                if (compUp != Integer.MIN_VALUE && compUp >= minActiveWaterY) {
                    int upperY = Integer.MIN_VALUE;
                    if (nbMaxWithIcefall >= minActiveWaterY && nbMaxWithIcefall >= of[j][i]) {
                        upperY = nbMaxWithIcefall;
                    } else if (maxFallNbFloor > of[j][i]) {
                        upperY = Math.min(compUp, maxFallNbFloor + 1);
                    }
                    if (upperY >= of[j][i]) {
                        cascadeTop[j][i] = upperY;
                        cascadeBot[j][i] = of[j][i];
                        double tRiv = com.wegener.climate.MacroClimate.riverTemperatureAtHeight(x, z, upperY + 0.5);
                        byte mode = tRiv <= -5.0 ? (byte) 3 : (tRiv < 0.0 ? (byte) 2 : (byte) 1);
                        cascadeMode[j][i] = mode;
                        if (mode >= 2) anyColdCascade = true;
                    }
                } else if (icefallTop[j][i] != Integer.MIN_VALUE) {
                    int origAirY = (int) Math.ceil(ChunkAnalyticsCache.fhAt(x, z));
                    if (icefallTop[j][i] >= origAirY) {
                        cascadeTop[j][i] = icefallTop[j][i];
                        cascadeBot[j][i] = origAirY;
                        cascadeMode[j][i] = (byte) 3;
                        anyColdCascade = true;
                    }
                }
                continue;
            }
            if (t < minActiveWaterY - 1) continue;
            if (nbMaxW >= t + 2 && (t >= minActiveWaterY
                    || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6
                    || com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z))) {
                cascadeTop[j][i] = nbMaxW;
                cascadeBot[j][i] = t;
                double tRiv = com.wegener.climate.MacroClimate.riverTemperatureAtHeight(x, z, nbMaxW + 0.5);
                byte mode = tRiv <= -5.0 ? (byte) 3 : (tRiv < 0.0 ? (byte) 2 : (byte) 1);
                cascadeMode[j][i] = mode;
                if (mode >= 2) anyColdCascade = true;
            }
        }
        // ② 跌水坎 + 垫岸；-5°C 以上跌水保持液态贯通（-5..0°C 侧翼雕挂冰柱），-5°C 及以下严寒雕琢实心冰瀑帘（永不筑土坝）
        var fallingWater = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState()
            .setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 8);
        var topCascadeWater = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState()
            .setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 1);
        var liquidSourceWater = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int i = lx + R, j = lz + R, t = wt[j][i];
            if (t < minActiveWaterY - 1) continue;
            int x = x0 + lx, z = z0 + lz;
            int nbMaxW = Integer.MIN_VALUE, wx = 0, wz = 0;
            boolean brinkDown = false;
            for (int[] d : dirs4) {
                int ni = i + d[0], nj = j + d[1];
                int wn = wt[nj][ni];
                if (wn > nbMaxW) { nbMaxW = wn; wx = d[0]; wz = d[1]; }
                if ((wn != Integer.MIN_VALUE && wn <= t - 2) || (wn == Integer.MIN_VALUE && fallUpperW[nj][ni] != Integer.MIN_VALUE)) {
                    brinkDown = true;
                }
            }
            if (brinkDown && t >= minActiveWaterY) {
                double tRivBrink = com.wegener.climate.MacroClimate.riverTemperatureAtHeight(x, z, t + 0.5);
                if (tRivBrink > -5.0) {
                    bp.set(x, t, z);
                    if (hasTopIce[j][i]) {
                        chunk.setBlockState(bp, liquidSourceWater, false);
                        hasTopIce[j][i] = false;
                    }
                    var fs = level.getFluidState(bp);
                    if (!fs.isEmpty()) level.scheduleTick(bp.immutable(), fs.getType(), 1);
                }
            }
            // 下游湿列或冲刷潭紧挨上游跌坎时：>-5°C 清除孤立冰盖并贯通下落液态水，≤-5°C 雕琢实心竖向冰瀑帘
            if (nbMaxW >= t + 2 && (t >= minActiveWaterY
                    || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6
                    || com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z))) {
                double tRiv = com.wegener.climate.MacroClimate.riverTemperatureAtHeight(x, z, nbMaxW + 0.5);
                if (tRiv <= -5.0) {
                    sculptSevereIcefallColumn(seed, chunk, x, z, t + 1, Math.min(nbMaxW, yMax), yMax, true, t, bp);
                } else {
                    if (hasTopIce[j][i]) {
                        bp.set(x, t, z);
                        chunk.setBlockState(bp, liquidSourceWater, false);
                        hasTopIce[j][i] = false;
                    }
                    for (int y = t + 1; y <= Math.min(nbMaxW, yMax); y++) {
                        bp.set(x, y, z);
                        var cur = chunk.getBlockState(bp);
                        if (cur.isAir() || cur.is(net.minecraft.world.level.block.Blocks.SNOW)) {
                            chunk.setBlockState(bp, fallingWater, false);
                        }
                    }
                    bp.set(x + wx, nbMaxW, z + wz);
                    var fs = level.getFluidState(bp);
                    if (!fs.isEmpty()) level.scheduleTick(bp.immutable(), fs.getType(), 1);
                }
            }
        }
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int i = lx + R, j = lz + R;
            int t = wt[j][i];
            // 0080t：本列有水就不动——水接水的落差留给原版流体或上述冰瀑分支，只处理干列
            if (t != Integer.MIN_VALUE) continue;
            int need = Math.max(Math.max(eff[j][i - 1], eff[j][i + 1]), Math.max(eff[j - 1][i], eff[j + 1][i]));
            int from = of[j][i];                                 // 河床/地面之上第一格
            boolean fallChannel = fallUpperW[j][i] != Integer.MIN_VALUE;
            int nbMaxW = Integer.MIN_VALUE;
            int nbMaxWithIcefall = Integer.MIN_VALUE;
            for (int[] d : dirs4) {
                int ni = i + d[0], nj = j + d[1];
                int wn = wt[nj][ni];
                if (wn > nbMaxW) nbMaxW = wn;
                int wIce = Math.max(wn, icefallTop[nj][ni]);
                if (wIce > nbMaxWithIcefall) nbMaxWithIcefall = wIce;
            }
            int x = x0 + lx, z = z0 + lz;
            // Wave 4D/冻结瀑布统一：严禁在活跃湿河/溪槽内部（含封冰上游邻列）垫筑实体土坝
            if (!fallChannel && nbMaxW >= from
                    && (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                        || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6)) {
                fallChannel = true;
            }
            if (!fallChannel) {
                // 紧邻槽内干跌水台阶或湿跌水帘时，筑起不低于跌水底面的侧壁防横向溅水外逃；cascadeTop 仅封崖唇（不将低矮潭岸拔成通天土墙）
                for (int[] d : dirs4) {
                    int ni = i + d[0], nj = j + d[1];
                    if (fallUpperW[nj][ni] != Integer.MIN_VALUE && cascadeMode[nj][ni] != 3 && of[nj][ni] > need) {
                        need = of[nj][ni];
                    }
                    if (cascadeTop[nj][ni] > need && from >= cascadeTop[nj][ni] - 2) {
                        need = cascadeTop[nj][ni];
                    }
                }
            }
            if (!fallChannel && (need < minActiveWaterY || need < from)) continue;
            // 0113/0134 真正在河/溪槽内且连通下游水域的干跌坎：>-5°C 液态贯通排流体刻；≤-5°C 雕琢竖向冰瀑帘（永不筑土坝）
            if (fallChannel) {
                int upperY = cascadeTop[j][i] != Integer.MIN_VALUE ? cascadeTop[j][i] : nbMaxWithIcefall;
                if (upperY >= from) {
                    double tRiv = com.wegener.climate.MacroClimate.riverTemperatureAtHeight(x, z, upperY + 0.5);
                    if (tRiv <= -5.0) {
                        int topIceY = Math.min(upperY, yMax);
                        sculptSevereIcefallColumn(seed, chunk, x, z, from, topIceY, yMax, false, Integer.MIN_VALUE, bp);
                        if (topIceY > icefallTop[j][i]) {
                            icefallTop[j][i] = topIceY;
                        }
                        if (cascadeTop[j][i] == Integer.MIN_VALUE || topIceY > cascadeTop[j][i]) {
                            cascadeTop[j][i] = topIceY;
                        }
                        if (from < cascadeBot[j][i]) {
                            cascadeBot[j][i] = from;
                        }
                        cascadeMode[j][i] = (byte) 3;
                        if (topIceY + 1 > of[j][i]) {
                            of[j][i] = topIceY + 1;
                        }
                        anyColdCascade = true;
                    } else {
                        if (tRiv < 0.0) {
                            if (cascadeTop[j][i] == Integer.MIN_VALUE || upperY > cascadeTop[j][i]) {
                                cascadeTop[j][i] = upperY;
                            }
                            if (from < cascadeBot[j][i]) {
                                cascadeBot[j][i] = from;
                            }
                            cascadeMode[j][i] = (byte) 2;
                            anyColdCascade = true;
                        }
                        for (int y = from; y <= Math.min(upperY, yMax); y++) {
                            bp.set(x, y, z);
                            var cur = chunk.getBlockState(bp);
                            if (cur.isAir() || cur.is(net.minecraft.world.level.block.Blocks.SNOW)) {
                                var ws = (y == from && y == upperY) ? topCascadeWater : fallingWater;
                                chunk.setBlockState(bp, ws, false);
                            }
                        }
                        for (int[] d : dirs4) {
                            int ni = i + d[0], nj = j + d[1];
                            int wn = wt[nj][ni];
                            if (wn == Integer.MIN_VALUE || wn < from) continue;
                            if (hasTopIce[nj][ni]) continue;
                            bp.set(x + d[0], wn, z + d[1]);
                            var fs = level.getFluidState(bp);
                            if (!fs.isEmpty()) level.scheduleTick(bp.immutable(), fs.getType(), 1);
                        }
                    }
                }
                continue;
            }
            int topFillY = Math.min(need, yMax);
            var fill = net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState();
            int minSearchY = Math.max(minY, from - 4);
            for (int sy = from - 1; sy >= minSearchY; sy--) {
                bp.set(x, sy, z);
                var cand = chunk.getBlockState(bp);
                if (!cand.getFluidState().isEmpty() || cand.isAir()
                        || cand.is(net.minecraft.tags.BlockTags.LEAVES)
                        || cand.is(net.minecraft.world.level.block.Blocks.SNOW)
                        || cand.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                        || cand.is(net.minecraft.world.level.block.Blocks.ICE)
                        || !cand.isCollisionShapeFullBlock(level, bp)) {
                    continue;
                }
                if (cand.getBlock() instanceof net.minecraft.world.level.block.FallingBlock) {
                    if (sy != from - 1 || sy - 1 < minY) continue;
                    bp.set(x, sy - 1, z);
                    var sub = chunk.getBlockState(bp);
                    if (sub.isAir() || !sub.blocksMotion()) continue;
                }
                fill = cand;
                break;
            }
            if (fill.hasProperty(net.minecraft.world.level.block.SnowyDirtBlock.SNOWY)) {
                fill = fill.setValue(net.minecraft.world.level.block.SnowyDirtBlock.SNOWY, false);
            }
            var underFill = fill.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                ? net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState()
                : fill.is(net.minecraft.world.level.block.Blocks.SAND)
                    ? net.minecraft.world.level.block.Blocks.SANDSTONE.defaultBlockState()
                    : fill.is(net.minecraft.world.level.block.Blocks.RED_SAND)
                        ? net.minecraft.world.level.block.Blocks.RED_SANDSTONE.defaultBlockState()
                        : fill.is(net.minecraft.world.level.block.Blocks.GRAVEL)
                            ? net.minecraft.world.level.block.Blocks.COARSE_DIRT.defaultBlockState()
                            : fill;
            boolean placedAny = false;
            for (int y = from; y <= topFillY; y++) {
                bp.set(x, y, z);
                var st = chunk.getBlockState(bp);
                // 不阻挡运动及雪/粉末雪/树叶都换成实体堤岸填料（草、花、雪层不挡水流）
                if (!st.blocksMotion()
                        || st.is(net.minecraft.world.level.block.Blocks.SNOW)
                        || st.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                        || st.is(net.minecraft.tags.BlockTags.LEAVES)) {
                    var place = (y == topFillY) ? fill : underFill;
                    chunk.setBlockState(bp, place, false);
                    placedAny = true;
                }
            }
            if (placedAny) {
                chunk.getOrCreateHeightmapUnprimed(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG)
                    .update(x & 15, topFillY, z & 15, fill);
                chunk.getOrCreateHeightmapUnprimed(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG)
                    .update(x & 15, topFillY, z & 15, fill);
                if (topFillY + 1 > of[j][i]) {
                    of[j][i] = topFillY + 1;
                }
                if (from - 1 >= minY) {
                    bp.set(x, from - 1, z);
                    var belowSt = chunk.getBlockState(bp);
                    if (belowSt.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                            || belowSt.is(net.minecraft.world.level.block.Blocks.PODZOL)
                            || belowSt.is(net.minecraft.world.level.block.Blocks.MYCELIUM)) {
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), false);
                    }
                }
            }
        }
        // ③ 寒冷瀑布雕饰（仅当窗内存在 ≤0°C 跌水时触发，零开销）：
        //    - 严寒（≤-5°C）：冰瀑外挂交错冰柱（2–5 格）与潭缘霜壳裙；
        //    - 轻冻（-5..0°C）：在液态水帘两侧 1–2 格干岸溅水翼雕琢 PACKED_ICE + ICE 垂挂冰柱帘，中央水帘保持敞开流动。
        if (anyColdCascade) {
            sculptColdWaterfallDetails(seed, chunk, x0, z0, R, yMax, minActiveWaterY, wt, of, fallUpperW, cascadeTop, cascadeBot, cascadeMode, bp);
        }
    }

    /** 严寒（tRiv <= -5°C）竖向实心冰瀑帘雕琢：2D 噪声肋条（BLUE_ICE/PACKED_ICE 芯 + ICE 表鞘）+ 潭基霜壳裙。 */
    private static void sculptSevereIcefallColumn(long seed,
                                                  net.minecraft.world.level.chunk.ChunkAccess chunk,
                                                  int x, int z, int yBot, int yTop, int yMax,
                                                  boolean isPlungeCore, int plungeSurfY,
                                                  net.minecraft.core.BlockPos.MutableBlockPos bp) {
        int top = Math.min(yTop, yMax);
        if (top < yBot) return;
        double ribN = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x1CEFA11L, x, z, 6.0, 2, 0.5);
        double fineH = com.wegener.util.GeoMath.hash01(seed ^ 0x1CEFA12L, x, z);
        var blueIce = net.minecraft.world.level.block.Blocks.BLUE_ICE.defaultBlockState();
        var packedIce = net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState();
        var ice = net.minecraft.world.level.block.Blocks.ICE.defaultBlockState();
        var snowBlk = net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState();
        int span = top - yBot;
        int midY = yBot + (span >> 1);
        for (int y = yBot; y <= top; y++) {
            bp.set(x, y, z);
            var cur = chunk.getBlockState(bp);
            if (!cur.isAir()
                    && !cur.is(net.minecraft.world.level.block.Blocks.SNOW)
                    && !cur.is(net.minecraft.world.level.block.Blocks.ICE)
                    && !cur.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)
                    && !cur.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)
                    && !cur.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK)
                    && !(cur.getFluidState().is(net.minecraft.tags.FluidTags.WATER) && !cur.getFluidState().isSource())) {
                continue;
            }
            net.minecraft.world.level.block.state.BlockState st;
            if (y == top) {
                st = ribN < 0.08 ? packedIce : ice;
            } else if (y == yBot && span >= 3 && fineH < 0.22) {
                st = snowBlk;
            } else if (ribN < -0.10 || (y <= midY && ribN < 0.14)) {
                st = blueIce;
            } else if (ribN < 0.36) {
                st = packedIce;
            } else {
                st = ice;
            }
            chunk.setBlockState(bp, st, false);
        }
        if (isPlungeCore && plungeSurfY >= chunk.getMinBuildHeight() + 1) {
            bp.set(x, plungeSurfY, z);
            var curP = chunk.getBlockState(bp);
            if (curP.getFluidState().is(net.minecraft.tags.FluidTags.WATER) || curP.is(net.minecraft.world.level.block.Blocks.ICE)) {
                chunk.setBlockState(bp, fineH < 0.60 ? packedIce : ice, false);
            }
        }
    }

    /** 跨区块确定性垂挂冰柱（PACKED_ICE 根 + ICE 尖，向下 2–5 格），永不接触下方水面以免误触封岸扫描。 */
    private static void sculptOverhangingIcicles(long seed,
                                                 net.minecraft.world.level.chunk.ChunkAccess chunk,
                                                 int x, int z, int lipY, int minSafeY, int yMax,
                                                 int maxLen, boolean sparse,
                                                 net.minecraft.core.BlockPos.MutableBlockPos bp) {
        double n = com.wegener.terrain.Relief.fbmPublic(seed ^ 0x1C1C1E1L, x, z, 5.0, 2, 0.5);
        double h01 = com.wegener.util.GeoMath.hash01(seed ^ 0x1C1C1E2L, x, z);
        if (sparse) {
            if (n < 0.04 || h01 < 0.32) return;
        } else if (n < -0.18 && h01 > 0.38) {
            return;
        }
        int len = 2 + (int) Math.floor(h01 * Math.max(1.0, maxLen - 1.001));
        int startY = Math.min(yMax, lipY - (h01 > 0.75 ? 1 : 0));
        if (startY < minSafeY) return;
        var packedIce = net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState();
        var ice = net.minecraft.world.level.block.Blocks.ICE.defaultBlockState();
        for (int k = 0; k < len; k++) {
            int y = startY - k;
            if (y < minSafeY) break;
            bp.set(x, y, z);
            var cur = chunk.getBlockState(bp);
            if (cur.is(net.minecraft.world.level.block.Blocks.ICE) || cur.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)) {
                continue;
            }
            if (!cur.isAir() && !cur.is(net.minecraft.world.level.block.Blocks.SNOW)) {
                break;
            }
            var st = (k == 0 || (k == 1 && len >= 4 && n > 0.08)) ? packedIce : ice;
            chunk.setBlockState(bp, st, false);
        }
    }

    private static void sculptColdWaterfallDetails(long seed,
                                                   net.minecraft.world.level.chunk.ChunkAccess chunk,
                                                   int x0, int z0, int R, int yMax, int minActiveWaterY,
                                                   int[][] wt, int[][] of, int[][] fallUpperW,
                                                   int[][] cascadeTop, int[][] cascadeBot, byte[][] cascadeMode,
                                                   net.minecraft.core.BlockPos.MutableBlockPos bp) {
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        var packedIce = net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState();
        var snowBlk = net.minecraft.world.level.block.Blocks.SNOW_BLOCK.defaultBlockState();
        for (int lz = 0; lz < 16; lz++) {
            int j = lz + R;
            int z = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int i = lx + R;
                int x = x0 + lx;
                if (cascadeMode[j][i] != 0) continue;

                // 1) 严寒冰瀑（mode == 3）外悬冰柱与潭底霜壳裙
                int sevLipY = Integer.MIN_VALUE;
                int sevLowY = Integer.MAX_VALUE;
                for (int[] d : dirs4) {
                    int ni = i + d[0], nj = j + d[1];
                    if (cascadeMode[nj][ni] == 3 && cascadeTop[nj][ni] != Integer.MIN_VALUE) {
                        int lowNb = cascadeBot[nj][ni] != Integer.MAX_VALUE
                            ? cascadeBot[nj][ni]
                            : (wt[nj][ni] != Integer.MIN_VALUE ? wt[nj][ni] : of[nj][ni]);
                        if (cascadeTop[nj][ni] - lowNb >= 2 && cascadeTop[nj][ni] > sevLipY) {
                            sevLipY = cascadeTop[nj][ni];
                            sevLowY = lowNb;
                        }
                    }
                }
                if (sevLipY != Integer.MIN_VALUE) {
                    int minSafeY = wt[j][i] != Integer.MIN_VALUE
                        ? (wt[j][i] + 2)
                        : Math.max(of[j][i], sevLowY + 1);
                    if (sevLipY >= minSafeY) {
                        sculptOverhangingIcicles(seed, chunk, x, z, sevLipY, minSafeY, yMax, 5, false, bp);
                    }
                    if (wt[j][i] == Integer.MIN_VALUE && of[j][i] - 1 >= minActiveWaterY - 1 && of[j][i] <= sevLipY - 2) {
                        double rimH = com.wegener.util.GeoMath.hash01(seed ^ 0x1CEB45EL, x, z);
                        if (rimH < 0.55) {
                            bp.set(x, of[j][i] - 1, z);
                            var gSt = chunk.getBlockState(bp);
                            if (gSt.blocksMotion() && gSt.getFluidState().isEmpty()
                                    && !gSt.is(net.minecraft.world.level.block.Blocks.BEDROCK)
                                    && !gSt.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)
                                    && !gSt.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)
                                    && !gSt.is(net.minecraft.world.level.block.Blocks.ICE)) {
                                chunk.setBlockState(bp, rimH < 0.25 ? snowBlk : packedIce, false);
                            }
                        }
                    }
                    continue;
                }

                // 2) 轻冻半封冰活瀑布（-5..0°C，mode == 2）侧翼 1–2 格干岸垂挂冰柱帘（中央水帘完全敞开流动）
                if (wt[j][i] != Integer.MIN_VALUE || fallUpperW[j][i] != Integer.MIN_VALUE) continue;
                int bestDist = Integer.MAX_VALUE;
                int mildLipY = Integer.MIN_VALUE;
                int mildLowY = Integer.MAX_VALUE;
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int md = Math.abs(dx) + Math.abs(dz);
                        if (md == 0 || md > 2) continue;
                        int ni = i + dx, nj = j + dz;
                        if (cascadeMode[nj][ni] != 2 || cascadeTop[nj][ni] == Integer.MIN_VALUE) continue;
                        int lowNb = cascadeBot[nj][ni] != Integer.MAX_VALUE
                            ? cascadeBot[nj][ni]
                            : (wt[nj][ni] != Integer.MIN_VALUE ? wt[nj][ni] : of[nj][ni]);
                        if (cascadeTop[nj][ni] - lowNb < 2) continue;
                        if (md < bestDist || (md == bestDist && cascadeTop[nj][ni] > mildLipY)) {
                            bestDist = md;
                            mildLipY = cascadeTop[nj][ni];
                            mildLowY = lowNb;
                        }
                    }
                }
                if (bestDist <= 2 && mildLipY != Integer.MIN_VALUE) {
                    if (com.wegener.hydro.MacroHydro.isRiverWetColumn(x, z)
                            || com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) <= 0.0) {
                        continue;
                    }
                    int from = of[j][i];
                    if (from <= mildLipY + 1) {
                        int minSafeY = Math.max(from, mildLowY + 1);
                        sculptOverhangingIcicles(seed, chunk, x, z, mildLipY, minSafeY, yMax,
                            bestDist == 1 ? 5 : 4, bestDist > 1, bp);
                        if (bestDist == 1 && from - 1 >= mildLowY && from - 1 <= mildLipY) {
                            double rimH = com.wegener.util.GeoMath.hash01(seed ^ 0x1CEF1A4L, x, z);
                            if (rimH < 0.65) {
                                bp.set(x, from - 1, z);
                                var gSt = chunk.getBlockState(bp);
                                if (gSt.blocksMotion() && gSt.getFluidState().isEmpty()
                                        && !gSt.is(net.minecraft.world.level.block.Blocks.BEDROCK)) {
                                    chunk.setBlockState(bp, packedIce, false);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** 沿四邻迭代模拟原版双水源"无限水"逐格抬升（仅在含跌水/陡斜水阶的窗口内运行；跳过海平面与 ≤-5°C 严寒封冻列，保证跨区块对称）。 */
    private static void promoteInfiniteWaterSources(int W, int[][] wtProm, int[][] of, boolean[][] severeFrozen, int minActiveWaterY) {
        for (int pass = 0; pass < W; pass++) {
            boolean changed = false;
            for (int j = 1; j < W - 1; j++) {
                for (int i = 1; i < W - 1; i++) {
                    int cur = wtProm[j][i];
                    if (cur < minActiveWaterY || (severeFrozen != null && severeFrozen[j][i])) continue;
                    int nextH = cur + 1;
                    int sup = 0;
                    if ((severeFrozen == null || !severeFrozen[j][i - 1]) && wtProm[j][i - 1] >= nextH && of[j][i - 1] <= nextH) sup++;
                    if ((severeFrozen == null || !severeFrozen[j][i + 1]) && wtProm[j][i + 1] >= nextH && of[j][i + 1] <= nextH) sup++;
                    if ((severeFrozen == null || !severeFrozen[j - 1][i]) && wtProm[j - 1][i] >= nextH && of[j - 1][i] <= nextH) sup++;
                    if ((severeFrozen == null || !severeFrozen[j + 1][i]) && wtProm[j + 1][i] >= nextH && of[j + 1][i] <= nextH) sup++;
                    if (sup >= 2) {
                        wtProm[j][i] = nextH;
                        changed = true;
                    }
                }
            }
            if (!changed) break;
        }
    }

    /** 基于无限水稳态水面预判跌下水在同高下游水面横向铺开（瀑布 7 格、陆内 1 格阶 5 格、海平面口 2 格）的 +1 有效堤顶需求（仅排除 ≤-5°C 确定性严寒封冻）。 */
    private static int[][] computeEffectiveWater(int W, int[][] wtProm, boolean[][] severeFrozen, boolean hasStep, int minActiveWaterY) {
        int[][] eff = new int[W][W];
        for (int j = 0; j < W; j++) System.arraycopy(wtProm[j], 0, eff[j], 0, W);
        if (!hasStep) return eff;
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int[] splX = new int[W * W * 2], splZ = new int[W * W * 2];
        byte[][] splDist = new byte[W][W];
        byte[][] splCap = new byte[W][W];
        int splHead = 0, splTail = 0;
        for (int j = 1; j < W - 1; j++) {
            for (int i = 1; i < W - 1; i++) {
                int t = wtProm[j][i];
                if (t < minActiveWaterY - 1 || (severeFrozen != null && severeFrozen[j][i])) continue;
                int maxWn = Integer.MIN_VALUE;
                for (int[] d : dirs4) {
                    int ni = i + d[0], nj = j + d[1];
                    if (severeFrozen != null && severeFrozen[nj][ni]) continue;
                    int wn = wtProm[nj][ni];
                    if (wn >= t + 1 && wn >= minActiveWaterY && wn > maxWn) maxWn = wn;
                }
                if (maxWn != Integer.MIN_VALUE) {
                    byte cap = maxWn >= t + 2 ? (byte) 7 : (t == WaterFill.SEA - 1 ? (byte) 2 : (byte) 5);
                    eff[j][i] = t + 1;
                    splDist[j][i] = 1;
                    splCap[j][i] = cap;
                    splX[splTail] = i;
                    splZ[splTail] = j;
                    splTail++;
                }
            }
        }
        while (splHead < splTail) {
            int ci = splX[splHead], cj = splZ[splHead];
            splHead++;
            int step = splDist[cj][ci];
            int cap0 = splCap[cj][ci];
            if (step >= cap0) continue;
            int t0 = wtProm[cj][ci];
            for (int[] d : dirs4) {
                int ni = ci + d[0], nj = cj + d[1];
                if (ni < 0 || ni >= W || nj < 0 || nj >= W || (severeFrozen != null && severeFrozen[nj][ni])) continue;
                if (wtProm[nj][ni] == t0 && (splDist[nj][ni] == 0 || (splCap[nj][ni] < cap0 && step + 1 <= cap0))) {
                    int nextStep = splDist[nj][ni] == 0 ? (step + 1) : Math.min(splDist[nj][ni], step + 1);
                    splDist[nj][ni] = (byte) nextStep;
                    splCap[nj][ni] = (byte) cap0;
                    eff[nj][ni] = t0 + 1;
                    splX[splTail] = ni;
                    splZ[splTail] = nj;
                    splTail++;
                }
            }
        }
        return eff;
    }

    private static boolean isDryFallCandidate(int x, int z) {
        if (isFallLip(x, z)) return true;
        if (com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z) < -1e-6) {
            double bed = com.wegener.erosion.MacroErosion.finalHeight(x, z);
            if (bed > WaterFill.SEA - 1.02 || !com.wegener.hydro.MacroHydro.isOpenOceanAt(x, z)) {
                double sw = com.wegener.erosion.Drainage.surfaceWaterForBed(x, z, bed);
                return Double.isNaN(sw) || (int) Math.ceil(sw) - 1 < (int) Math.ceil(bed);
            }
        }
        return false;
    }

    private static boolean isFallCandCached(byte[][] fallCand, int x0, int z0, int R, int i, int j) {
        byte v = fallCand[j][i];
        if (v == 0) {
            v = isDryFallCandidate(x0 + i - R, z0 + j - R) ? (byte) 2 : (byte) 1;
            fallCand[j][i] = v;
        }
        return v == 2;
    }

    private static boolean hasAnalyticalDownstreamOutlet(int W, int ci, int cj, int x, int z, int cFrom, int compUpperW, int minDrop, int minActiveWaterY) {
        int outX = ci == 1 ? -1 : (ci == W - 2 ? 1 : 0);
        int outZ = cj == 1 ? -1 : (cj == W - 2 ? 1 : 0);
        if (outX == 0 && outZ == 0) return false;
        int perpX = outX == 0 ? 1 : 0;
        int perpZ = outZ == 0 ? 1 : 0;
        final int[] dists = {4, 8, 12, 16, 24};
        final int[] lat = {0, -6, 6};
        for (int ds : dists) {
            for (int lo : lat) {
                int px = x + outX * ds + perpX * lo;
                int pz = z + outZ * ds + perpZ * lo;
                int wl = WaterFill.top(px, pz);
                if (wl != WaterFill.NONE && wl >= minActiveWaterY - 1 && wl <= cFrom && wl <= compUpperW - minDrop) return true;
                double hOut = com.wegener.erosion.MacroErosion.finalHeight(px, pz);
                int baseOut = WaterFill.columnSeaOrInlandTop(px, pz, hOut, WaterFill.SEA);
                if (baseOut != WaterFill.NONE && (baseOut == WaterFill.SEA - 1 || (baseOut <= cFrom && baseOut <= compUpperW - minDrop))) return true;
            }
        }
        return false;
    }

    /** 按连通域泛洪整片瀑布跌槽（不跳过封冰水面，且跨区块桥接已雕琢严寒冰瀑列）：返回连通域上游水位，非跌槽列为 {@code Integer.MIN_VALUE}。 */
    private static int[][] computeFallCols(int x0, int z0, int R, int W, int[][] wt, int[][] wtProm, int[][] of, int[][] icefallTop, int minActiveWaterY) {
        int[][] fallUpperW = new int[W][W];
        for (int[] row : fallUpperW) java.util.Arrays.fill(row, Integer.MIN_VALUE);
        byte[][] fallCand = new byte[W][W];
        boolean[][] visited = null;
        int[] compI = null, compJ = null;
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int j = 1; j <= W - 2; j++) {
            for (int i = 1; i <= W - 2; i++) {
                if (wt[j][i] != Integer.MIN_VALUE || icefallTop[j][i] != Integer.MIN_VALUE) continue;
                if (visited != null && visited[j][i]) continue;
                int from = of[j][i];
                int adjUpper = Integer.MIN_VALUE;
                for (int[] d : dirs4) {
                    int ni = i + d[0], nj = j + d[1];
                    int wn = Math.max(wtProm[nj][ni], icefallTop[nj][ni]);
                    if (wn >= minActiveWaterY && wn >= from && wn > adjUpper) adjUpper = wn;
                }
                if (adjUpper == Integer.MIN_VALUE) continue;
                if (!isFallCandCached(fallCand, x0, z0, R, i, j)) continue;

                if (visited == null) {
                    visited = new boolean[W][W];
                    compI = new int[W * W];
                    compJ = new int[W * W];
                }
                int head = 0, tail = 0;
                int compUpperW = adjUpper;
                visited[j][i] = true;
                compI[tail] = i;
                compJ[tail] = j;
                tail++;

                boolean upperExpanded = true;
                while (upperExpanded) {
                    upperExpanded = false;
                    head = 0;
                    while (head < tail) {
                        int ci = compI[head], cj = compJ[head];
                        head++;
                        int cFrom = of[cj][ci];
                        for (int[] d : dirs4) {
                            int ni = ci + d[0], nj = cj + d[1];
                            if (ni < 1 || ni > W - 2 || nj < 1 || nj > W - 2) continue;
                            if (wt[nj][ni] != Integer.MIN_VALUE || icefallTop[nj][ni] != Integer.MIN_VALUE) {
                                int wn = Math.max(wtProm[nj][ni], icefallTop[nj][ni]);
                                if (wn >= minActiveWaterY && wn >= cFrom && wn > compUpperW) {
                                    compUpperW = wn;
                                    upperExpanded = true;
                                }
                                continue;
                            }
                            if (visited[nj][ni] || of[nj][ni] > compUpperW) continue;
                            if (!isFallCandCached(fallCand, x0, z0, R, ni, nj)) continue;
                            visited[nj][ni] = true;
                            compI[tail] = ni;
                            compJ[tail] = nj;
                            tail++;
                        }
                    }
                }

                boolean hasOutlet = false;
                for (int k = 0; k < tail && !hasOutlet; k++) {
                    int ci = compI[k], cj = compJ[k];
                    int cFrom = of[cj][ci];
                    int minDrop = com.wegener.erosion.Drainage.creekSignedEdgeDistance(x0 + ci - R, z0 + cj - R) < -1e-6 ? 1 : 2;
                    int sr = 10;
                    int jMin = Math.max(0, cj - sr), jMax = Math.min(W - 1, cj + sr);
                    int iMin = Math.max(0, ci - sr), iMax = Math.min(W - 1, ci + sr);
                    for (int jj = jMin; jj <= jMax && !hasOutlet; jj++) {
                        for (int ii = iMin; ii <= iMax; ii++) {
                            int wl = wt[jj][ii];
                            if (wl != Integer.MIN_VALUE && wl >= minActiveWaterY - 1 && wl <= cFrom && wl <= compUpperW - minDrop) {
                                hasOutlet = true;
                                break;
                            }
                        }
                    }
                    if (!hasOutlet && (ci == 1 || ci == W - 2 || cj == 1 || cj == W - 2) && cFrom <= compUpperW - minDrop) {
                        if (hasAnalyticalDownstreamOutlet(W, ci, cj, x0 + ci - R, z0 + cj - R, cFrom, compUpperW, minDrop, minActiveWaterY)) {
                            hasOutlet = true;
                        }
                    }
                }
                if (hasOutlet) {
                    for (int k = 0; k < tail; k++) {
                        fallUpperW[compJ[k]][compI[k]] = compUpperW;
                    }
                }
            }
        }
        return fallUpperW;
    }

    /** 0113/0135 瀑布口判定（与 WaterFill/MacroHydro 最终地面深度守卫同口径，覆盖重叠多河槽；避开海平面以下海底）。 */
    static boolean isFallLip(int x, int z) {
        return com.wegener.hydro.MacroHydro.isFallLipColumn(x, z, com.wegener.erosion.MacroErosion.finalHeight(x, z));
    }

    private static final Object SEED_BIND_LOCK = new Object();
    private static volatile long BOUND_SEED = 0L;
    private static volatile boolean HAS_BOUND = false;

    /** 统一幂等绑定地形、气候、水文、侵蚀与结构规则五个子系统的世界种子（先全量绑定，最后发布完成标志）。 */
    public static void ensureAllBound(long seed) {
        if (HAS_BOUND && BOUND_SEED == seed
                && MacroTerrain.isBoundTo(seed)
                && com.wegener.climate.MacroClimate.isBound()
                && com.wegener.climate.MacroClimate.seed() == seed) {
            return;
        }
        synchronized (SEED_BIND_LOCK) {
            if (HAS_BOUND && BOUND_SEED == seed
                    && MacroTerrain.isBoundTo(seed)
                    && com.wegener.climate.MacroClimate.isBound()
                    && com.wegener.climate.MacroClimate.seed() == seed) {
                return;
            }
            HAS_BOUND = false;
            MacroTerrain.bindSeed(seed);
            com.wegener.climate.MacroClimate.bindSeed(seed);   // W2：气候与地形同种子生命周期
            com.wegener.hydro.MacroHydro.bindSeed(seed);       // W3：水系同生命周期
            com.wegener.erosion.MacroErosion.bindSeed(seed);   // W4：侵蚀缓存失效
            WegenerStructureRules.bindSeed(seed);              // M5：村庄临水吸附与结构规则绑定种子
            BOUND_SEED = seed;
            HAS_BOUND = true;
        }
    }

    /** W1（决策0029 §三）：ChunkMap 在构造时先建 RandomState 再调 createState，先于任何区块生成；
     *  此处绑定宏观地形与气候的世界种子。单主世界假设已登记。 */
    @Override
    public ChunkGeneratorStructureState createState(HolderLookup<StructureSet> structureSetLookup,
                                                    RandomState randomState, long seed) {
        ensureAllBound(seed);
        WegenerClimateSync.setServerActive(true);
        ChunkGeneratorStructureState state = super.createState(structureSetLookup, randomState, seed);
        WegenerStructureRules.registerState(state);
        return state;
    }

    @Override
    public void spawnOriginalMobs(net.minecraft.server.level.WorldGenRegion level) {
        super.spawnOriginalMobs(level);
        if (!com.wegener.WegenerConfig.enableHighAltitudeWaterSpawns()) return;
        long seed = level.getSeed();
        if (!MacroTerrain.isBoundTo(seed)) return;
        var cp = level.getCenter();
        int x0 = cp.getMinBlockX(), z0 = cp.getMinBlockZ();
        double chunkRoll = FloraClusterField.hash01(seed, cp.x, cp.z, 0xF15401L);
        if (chunkRoll >= 0.26) return; // 仅 ~26% 河湖区块触发轻量鱼群/鱿鱼初始种源，补偿 overworld_tall 纵向刷怪稀释且零常驻开销
        var chunk = level.getChunk(cp.x, cp.z);
        int maxBuildY = chunk.getMaxBuildHeight();
        var bp = new net.minecraft.core.BlockPos.MutableBlockPos();

        // 寻找区块内 1 处 >= 2 格水深的非海洋、非盐滩淡水柱作为鱼群/鱿鱼锚点
        int ax = Integer.MIN_VALUE, ay = 0, az = 0, aDepth = 0;
        for (int tries = 0; tries < 8; tries++) {
            int lx = 2 + (int) (12 * FloraClusterField.hash01(seed, cp.x * 16L + tries, cp.z, 0xF15402L));
            int lz = 2 + (int) (12 * FloraClusterField.hash01(seed, cp.x, cp.z * 16L + tries, 0xF15403L));
            int wx = x0 + lx, wz = z0 + lz;
            int y0 = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, lx, lz);
            if (y0 < 54 || y0 + 2 >= maxBuildY) continue;
            if (!chunk.getBlockState(bp.set(wx, y0 + 1, wz)).is(net.minecraft.world.level.block.Blocks.WATER)
                    || !chunk.getBlockState(bp.set(wx, y0 + 2, wz)).is(net.minecraft.world.level.block.Blocks.WATER)) {
                continue;
            }
            if (WegenerAquaticMobEvents.Rules.isMarineWater(wx, y0 + 1, wz)) continue;
            if (com.wegener.erosion.MacroErosion.saltPlayaInfo(wx, wz) != null) continue;
            int d = 2;
            while (d < 8 && y0 + d + 1 < maxBuildY
                    && chunk.getBlockState(bp.set(wx, y0 + d + 1, wz)).is(net.minecraft.world.level.block.Blocks.WATER)) {
                d++;
            }
            ax = wx; ay = y0 + 1; az = wz; aDepth = d;
            break;
        }
        if (ax == Integer.MIN_VALUE) return;

        boolean spawnSquid = (chunkRoll >= 0.19 && aDepth >= 3
            && WegenerAquaticMobEvents.Rules.allowAquatic("squid", ax, ay, az));
        net.minecraft.world.entity.EntityType<? extends net.minecraft.world.entity.Mob> type;
        int count;
        if (spawnSquid) {
            type = net.minecraft.world.entity.EntityType.SQUID;
            count = 1 + (FloraClusterField.hash01(seed, ax, az, 0xF15404L) < 0.45 ? 1 : 0);
        } else {
            String sp = WegenerAquaticMobEvents.Rules.pickFreshwaterSchoolSpecies(
                ax, ay, az, FloraClusterField.hash01(seed, ax, az, 0xF15405L));
            if (sp == null) return;
            type = switch (sp) {
                case "cod" -> net.minecraft.world.entity.EntityType.COD;
                case "tropical_fish" -> net.minecraft.world.entity.EntityType.TROPICAL_FISH;
                default -> net.minecraft.world.entity.EntityType.SALMON;
            };
            count = 2 + (int) (3 * FloraClusterField.hash01(seed, ax, az, 0xF15406L));
        }

        net.minecraft.world.entity.SpawnGroupData groupData = null;
        for (int i = 0; i < count; i++) {
            int ox = i == 0 ? 0 : ((int) Math.round((FloraClusterField.hash01(seed, ax + i, az, 0xF15407L) - 0.5) * 4.0));
            int oz = i == 0 ? 0 : ((int) Math.round((FloraClusterField.hash01(seed, ax, az + i, 0xF15408L) - 0.5) * 4.0));
            int sx = ax + ox, sz = az + oz;
            int sy = Math.min(ay + Math.min(aDepth - 1, 2), maxBuildY - 2);
            bp.set(sx, sy, sz);
            if (!level.ensureCanWrite(bp)) continue;
            if (!level.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.WATER)) continue;
            var mob = type.create(level.getLevel());
            if (mob == null) continue;
            mob.moveTo(sx + 0.5, sy + 0.1, sz + 0.5, (float) (FloraClusterField.hash01(seed, sx, sz, 0xF15409L + i) * 360.0), 0.0f);
            groupData = mob.finalizeSpawn(level, level.getCurrentDifficultyAt(bp),
                net.minecraft.world.entity.MobSpawnType.CHUNK_GENERATION, groupData);
            level.addFreshEntityWithPassengers(mob);
        }
    }

    @Override
    public com.mojang.datafixers.util.Pair<net.minecraft.core.BlockPos, Holder<net.minecraft.world.level.levelgen.structure.Structure>>
    findNearestMapStructure(net.minecraft.server.level.ServerLevel level,
                            net.minecraft.core.HolderSet<net.minecraft.world.level.levelgen.structure.Structure> structure,
                            net.minecraft.core.BlockPos pos, int searchRadius, boolean skipKnownStructures) {
        WegenerStructureRules.enterLocate();
        try {
            return super.findNearestMapStructure(level, structure, pos, searchRadius, skipKnownStructures);
        } finally {
            WegenerStructureRules.exitLocate();
        }
    }
}
