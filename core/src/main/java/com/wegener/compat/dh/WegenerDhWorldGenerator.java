package com.wegener.compat.dh;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGeneratorReturnType;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.interfaces.override.worldGenerator.IDhApiWorldGenerator;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import com.wegener.Wegener;
import com.wegener.api.WegenerContentBridge;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.BiomeMicroLandforms;
import com.wegener.erosion.BiomeMicroLandforms.Site;
import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.erosion.MountainFastScape;
import com.wegener.erosion.PiedmontSprings;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;
import com.wegener.worldgen.BlueIcePlanner;
import com.wegener.worldgen.FrozenOceanPlanner;
import com.wegener.worldgen.SurfaceMaterialResolver;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WaterFill;
import com.wegener.worldgen.WegenerBiomeSource;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerTreeEcology;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 魏格纳原生 Distant Horizons LOD 世界生成器：
 * <p>直接采样 {@link MacroErosion#finalHeight}、{@link WaterFill#top}、{@link FrozenOceanPlanner}、
 * {@link VolcanicLavaFlows} 与 {@link MacroClimate#classify} 生成无缝 LOD 数据源；
 * 不调用原版随机结构或湖泊填充，从而彻底消除远景中的假村庄、未剔除废墟、地表假岩浆湖与干涸河谷。</p>
 */
final class WegenerDhWorldGenerator implements IDhApiWorldGenerator {

    private static final int OVERRIDE_PRIORITY = 100;

    private final IDhApiLevelWrapper levelWrapper;
    private final ServerLevel serverLevel;
    private final WegenerBiomeSource biomeSource;
    private final long seed;
    private final boolean dedicatedServer;

    private final ConcurrentHashMap<BlockState, IDhApiBlockStateWrapper> blockWrappers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Holder<Biome>, IDhApiBiomeWrapper> biomeWrappers = new ConcurrentHashMap<>();
    private final AtomicInteger activeWorkers = new AtomicInteger(0);
    private volatile IDhApiBlockStateWrapper airWrapper;
    private volatile boolean closed = false;

    WegenerDhWorldGenerator(IDhApiLevelWrapper levelWrapper, ServerLevel serverLevel, WegenerChunkGenerator generator) {
        this.levelWrapper = levelWrapper;
        this.serverLevel = serverLevel;
        this.seed = serverLevel.getSeed();
        this.dedicatedServer = serverLevel.getServer() != null && serverLevel.getServer().isDedicatedServer();
        this.biomeSource = generator.getBiomeSource() instanceof WegenerBiomeSource wbs ? wbs : null;
    }

    @Override
    public int getPriority() {
        return OVERRIDE_PRIORITY;
    }

    @Override
    public byte getSmallestDataDetailLevel() {
        return 0;
    }

    @Override
    public byte getLargestDataDetailLevel() {
        return 12;
    }

    @Override
    public boolean runApiValidation() {
        return false;
    }

    @Override
    public EDhApiWorldGeneratorReturnType getReturnType() {
        return EDhApiWorldGeneratorReturnType.API_DATA_SOURCES;
    }

    @Override
    public void preGeneratorTaskStart() {
    }

    private void clearCaches() {
        blockWrappers.clear();
        biomeWrappers.clear();
        airWrapper = null;
    }

    @Override
    public void close() {
        this.closed = true;
        if (activeWorkers.get() == 0) {
            clearCaches();
        }
    }

    @Override
    public CompletableFuture<Void> generateLod(
            int chunkPosMinX, int chunkPosMinZ,
            int posX, int posZ,
            byte detailLevel,
            IDhApiFullDataSource pooledFullDataSource,
            EDhApiDistantGeneratorMode generatorMode,
            ExecutorService worldGeneratorThreadPool,
            Consumer<IDhApiFullDataSource> resultConsumer) {
        if (closed) return CompletableFuture.completedFuture(null);
        boolean preview = DhTurboBridge.takePreview(detailLevel, posX, posZ);
        Executor exec = DhTurboBridge.executor(worldGeneratorThreadPool);
        return CompletableFuture.runAsync(() -> {
            activeWorkers.incrementAndGet();
            try {
                if (closed) return;
                boolean trackActivity = DhTurboBridge.isActive();
                long startNanos = trackActivity ? DhTurboBridge.activityStarted() : 0L;
                boolean filled;
                try {
                    filled = fillLodTile(chunkPosMinX, chunkPosMinZ, detailLevel, preview, pooledFullDataSource);
                } catch (Throwable t) {
                    if (trackActivity) DhTurboBridge.activityFailed();
                    Wegener.LOGGER.error("Wegener DH LOD generation error at chunk({}, {}) detail={}: {}",
                        chunkPosMinX, chunkPosMinZ, detailLevel, t.toString(), t);
                    return;
                }
                if (trackActivity) DhTurboBridge.activityFinished(startNanos);
                if (!filled || closed) return;
                try {
                    DhTurboBridge.markKeepToItself(pooledFullDataSource, dedicatedServer);
                    resultConsumer.accept(pooledFullDataSource);
                } catch (Throwable t) {
                    Wegener.LOGGER.error("Wegener DH LOD result delivery error at chunk({}, {}) detail={}: {}",
                        chunkPosMinX, chunkPosMinZ, detailLevel, t.toString(), t);
                }
            } finally {
                if (activeWorkers.decrementAndGet() == 0 && closed) {
                    clearCaches();
                }
            }
        }, exec);
    }

    private boolean ensureBound() {
        if (closed) return false;
        var server = serverLevel.getServer();
        if (server == null || !server.isRunning()) return false;
        WegenerChunkGenerator.ensureAllBound(this.seed);
        return !closed && server.isRunning();
    }

    private IDhApiBlockStateWrapper airWrap() {
        IDhApiBlockStateWrapper w = this.airWrapper;
        if (w == null) {
            w = DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
            this.airWrapper = w;
        }
        return w;
    }

    private IDhApiBlockStateWrapper blockWrap(BlockState state) {
        if (state.isAir()) return airWrap();
        return blockWrappers.computeIfAbsent(state,
            st -> DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[]{st}, levelWrapper));
    }

    private IDhApiBiomeWrapper biomeWrap(Holder<Biome> biomeHolder) {
        return biomeWrappers.computeIfAbsent(biomeHolder,
            bh -> DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[]{bh}, levelWrapper));
    }

    private boolean fillLodTile(int chunkPosMinX, int chunkPosMinZ, byte detailLevel, boolean preview, IDhApiFullDataSource dataSource) {
        if (!ensureBound()) return false;
        int width = dataSource.getWidthInDataColumns();
        int step = 1 << detailLevel;
        int minBlockX = chunkPosMinX * 16;
        int minBlockZ = chunkPosMinZ * 16;
        int halfStep = step >> 1;
        boolean coarseLod = preview || detailLevel >= com.wegener.WegenerConfig.dhCoarseLodDetailLevel();
        EDhApiWorldGenerationStep genStep = preview ? EDhApiWorldGenerationStep.NOISE : EDhApiWorldGenerationStep.LIGHT;

        int minY = Math.max(levelWrapper.getMinHeight(), serverLevel.getMinBuildHeight());
        int maxY = Math.min(levelWrapper.getMaxHeight(), serverLevel.getMaxBuildHeight());
        if (maxY <= minY + 4) return false;

        int effDetail = preview ? Math.max(2, (int) detailLevel) : detailLevel;
        boolean stage1Lod = coarseLod && effDetail >= 2;
        boolean ultraFarLod = stage1Lod && effDetail >= 7;
        boolean prevStage1 = stage1Lod && MacroErosion.setStage1LodMode(true);
        try {
            return fillLodTileBody(width, step, halfStep, minBlockX, minBlockZ, minY, maxY,
                effDetail, coarseLod, stage1Lod, ultraFarLod, genStep, dataSource);
        } finally {
            if (stage1Lod) {
                MacroErosion.setStage1LodMode(prevStage1);
            }
        }
    }

    /** 超远地平线 LOD（步长 >= 128m）纯 O(1) 群系分类：免触发跨数十千米 32km 水文求解风暴。 */
    private static ClimateZone classifyUltraFar(int wx, int wz, double fh, double slope) {
        if (fh <= 62.0) {
            double t = MacroClimate.temperatureAtHeight(wx, wz, 63.0);
            return ClimateZone.classify(t, 0.5, fh, 0.0, 0.5);
        }
        if (MacroTerrain.inActiveVolcanoCore(wx, wz)) return ClimateZone.ACTIVE_VOLCANO;
        if (MacroTerrain.calderaAt(wx, wz) != null) return ClimateZone.GEOTHERMAL_CALDERA;
        double t = MacroClimate.temperatureAtHeight(wx, wz, fh);
        double p = MacroClimate.precipitation(wx, wz);
        double steep = Math.min(1.0, slope * 1.4);
        return ClimateZone.classify(t, p, fh, steep, 0.5, 0.0, fh, slope);
    }

    private boolean fillLodTileBody(int width, int step, int halfStep, int minBlockX, int minBlockZ,
                                    int minY, int maxY, int effDetail, boolean coarseLod, boolean stage1Lod,
                                    boolean ultraFarLod, EDhApiWorldGenerationStep genStep, IDhApiFullDataSource dataSource) {
        double[][] fhGrid = new double[width + 2][width + 2];
        int[][] solidGrid = new int[width + 2][width + 2];
        int tileMinSolid = Integer.MAX_VALUE;
        int tileMaxSolid = Integer.MIN_VALUE;
        for (int rz = -1; rz <= width; rz++) {
            if (closed) return false;
            int wz = minBlockZ + rz * step + halfStep;
            boolean inZ = rz >= 0 && rz < width;
            for (int rx = -1; rx <= width; rx++) {
                int wx = minBlockX + rx * step + halfStep;
                double fh = coarseLod
                    ? MacroErosion.coarseLodHeight(wx, wz, effDetail)
                    : MacroErosion.finalHeightNoCacheWrite(wx, wz);
                int sTop = Math.max(minY, Math.min(maxY - 2, (int) Math.ceil(fh) - 1));
                fhGrid[rz + 1][rx + 1] = fh;
                solidGrid[rz + 1][rx + 1] = sTop;
                if (inZ && rx >= 0 && rx < width) {
                    if (sTop < tileMinSolid) tileMinSolid = sTop;
                    if (sTop > tileMaxSolid) tileMaxSolid = sTop;
                }
            }
        }

        int tileSpan = width * step;
        double maxBlockX = minBlockX + (width - 1) * (double) step + halfStep;
        double maxBlockZ = minBlockZ + (width - 1) * (double) step + halfStep;
        boolean tileHasVolcano = false;
        boolean tileHasActiveVolcano = false;
        boolean perColVolcanoCheck = false;
        if (tileMaxSolid >= 65) {
            if (tileSpan <= 8192) {
                int ax0 = (int) Math.floor(minBlockX / 1000.0);
                int ax1 = (int) Math.floor(maxBlockX / 1000.0);
                int az0 = (int) Math.floor(minBlockZ / 1000.0);
                int az1 = (int) Math.floor(maxBlockZ / 1000.0);
                for (int az = az0; az <= az1 && !(tileHasVolcano && tileHasActiveVolcano); az++) {
                    double cz = (az + 0.5) * 1000.0;
                    for (int ax = ax0; ax <= ax1 && !(tileHasVolcano && tileHasActiveVolcano); ax++) {
                        double cx = (ax + 0.5) * 1000.0;
                        for (double[] vo : MacroTerrain.volcanoCandidates(cx, cz)) {
                            double reach = 1.45 * vo[2] + 64.0;
                            double dxB = Math.max(0.0, Math.max(minBlockX - vo[0], vo[0] - maxBlockX));
                            double dzB = Math.max(0.0, Math.max(minBlockZ - vo[1], vo[1] - maxBlockZ));
                            if (dxB * dxB + dzB * dzB <= reach * reach) {
                                tileHasVolcano = true;
                                if (vo[4] <= 0.5 && vo[7] != 2) tileHasActiveVolcano = true;
                                if (tileHasVolcano && tileHasActiveVolcano) break;
                            }
                        }
                    }
                }
            } else {
                // 超大步长远景瓦片（>8km）：禁止强制全列置 true，按高程 >= 65 列复用 1000m 缓存按需判定
                perColVolcanoCheck = true;
            }
        }

        boolean tileHasLand = tileMaxSolid >= 62;
        boolean tileHasHighland = tileMaxSolid >= 70;
        boolean tileHasGlacierElev = tileMaxSolid >= 148;
        boolean tileHasSubmerged = tileMinSolid < 62;
        boolean tileHasDeepOcean = tileMinSolid <= -10;
        boolean tileHasCoastBand = false;
        boolean tileHasAtoll = false;
        if (!ultraFarLod && step <= 16 && tileMinSolid <= 78 && tileMaxSolid >= 55) {
            double midX = 0.5 * (minBlockX + maxBlockX);
            double midZ = 0.5 * (minBlockZ + maxBlockZ);
            tileHasCoastBand = tileMinSolid < 63
                || MacroClimate.isNearCoastFast(midX, midZ)
                || MacroClimate.isNearCoastFast(minBlockX, minBlockZ)
                || MacroClimate.isNearCoastFast(maxBlockX, minBlockZ)
                || MacroClimate.isNearCoastFast(minBlockX, maxBlockZ)
                || MacroClimate.isNearCoastFast(maxBlockX, maxBlockZ);
            if (tileHasSubmerged) {
                double maxSeaT = Math.max(MacroClimate.temperatureAtHeight(midX, midZ, 63.0),
                    Math.max(Math.max(MacroClimate.temperatureAtHeight(minBlockX, minBlockZ, 63.0),
                                      MacroClimate.temperatureAtHeight(maxBlockX, minBlockZ, 63.0)),
                             Math.max(MacroClimate.temperatureAtHeight(minBlockX, maxBlockZ, 63.0),
                                      MacroClimate.temperatureAtHeight(maxBlockX, maxBlockZ, 63.0))));
                tileHasAtoll = maxSeaT >= 17.5;
            }
        }
        // 裂谷钙华阶地仅在精细 LOD 渲染且先按瓦片 AABB 预剔除（远景跳过 Stage-2 阶地查询）
        boolean tileHasRiftTerrace = !coarseLod && tileHasLand
            && !Geothermal.riftTerracesNear(seed, minBlockX - 4.0, minBlockZ - 4.0, maxBlockX + 4.0, maxBlockZ + 4.0).isEmpty();
        List<double[]> tileGlacialPortals = (!coarseLod && tileHasLand && tileMaxSolid >= 70)
            ? MacroHydro.glacialPortalHeadwatersNear(minBlockX, minBlockZ, maxBlockX, maxBlockZ, 42.0)
            : null;
        boolean hasTileGlacialPortals = tileGlacialPortals != null && !tileGlacialPortals.isEmpty();
        boolean tileCanHaveLavaFlow = !perColVolcanoCheck && tileHasActiveVolcano && step < 16;

        // 精细近景 LOD（!coarseLod, d0-d1, step <= 2）：预查瓦片重叠的纯 Java 微地貌站点（零 ChunkAnalyticsCache / colsInt 写入）
        List<Site> tileBogPools = null;
        List<Site> tileKopjes = null;
        List<Site> tileKettles = null;
        List<Site> tileRoches = null;
        List<Site> tileCenotes = null;
        if (!coarseLod && step <= 2 && tileHasLand) {
            double midX = 0.5 * (minBlockX + maxBlockX);
            double midZ = 0.5 * (minBlockZ + maxBlockZ);
            double t0 = MacroClimate.temperatureAtHeight(midX, midZ, 63.0);
            double t1 = MacroClimate.temperatureAtHeight(minBlockX, minBlockZ, 63.0);
            double t2 = MacroClimate.temperatureAtHeight(maxBlockX, minBlockZ, 63.0);
            double t3 = MacroClimate.temperatureAtHeight(minBlockX, maxBlockZ, 63.0);
            double t4 = MacroClimate.temperatureAtHeight(maxBlockX, maxBlockZ, 63.0);
            double minSeaT = Math.min(t0, Math.min(Math.min(t1, t2), Math.min(t3, t4)));
            double maxSeaT = Math.max(t0, Math.max(Math.max(t1, t2), Math.max(t3, t4)));
            double p0 = MacroClimate.precipitation(midX, midZ);
            double p1 = MacroClimate.precipitation(minBlockX, minBlockZ);
            double p2 = MacroClimate.precipitation(maxBlockX, minBlockZ);
            double p3 = MacroClimate.precipitation(minBlockX, maxBlockZ);
            double p4 = MacroClimate.precipitation(maxBlockX, maxBlockZ);
            double minP = Math.min(p0, Math.min(Math.min(p1, p2), Math.min(p3, p4)));
            double maxP = Math.max(p0, Math.max(Math.max(p1, p2), Math.max(p3, p4)));

            int chX0 = Math.floorDiv(minBlockX, 16);
            int chX1 = Math.floorDiv((int) Math.floor(maxBlockX), 16);
            int chZ0 = Math.floorDiv(minBlockZ, 16);
            int chZ1 = Math.floorDiv((int) Math.floor(maxBlockZ), 16);

            if (tileMinSolid <= 104 && tileMaxSolid >= 61 && minSeaT <= 19.0 && maxP >= 0.25) {
                tileBogPools = collectTileMicroSites(
                    seed, BiomeMicroLandforms.BOG_POOL_CELL, 0xB06900L, 16.0, 0.72, true,
                    bogPoolFactoryNoCacheWrite(seed),
                    chX0, chX1, chZ0, chZ1, minBlockX, minBlockZ, maxBlockX, maxBlockZ, 1.25, 3.5);
            }
            if (tileMaxSolid >= 64 && tileMinSolid <= 156 && maxSeaT >= 0.5 && minP <= 0.78) {
                tileKopjes = collectTileMicroSites(
                    seed, BiomeMicroLandforms.KOPJE_CELL, 0x4097E1L, 24.0, 0.24, false,
                    kopjeFactoryNoCacheWrite(seed),
                    chX0, chX1, chZ0, chZ1, minBlockX, minBlockZ, maxBlockX, maxBlockZ, 1.75, 1.0);
            }
            if (tileMaxSolid >= 62 && tileMinSolid <= 136 && maxSeaT >= -8.0 && minSeaT <= 22.0) {
                tileKettles = collectTileMicroSites(
                    seed, BiomeMicroLandforms.KETTLE_CELL, 0x9E771EL, 24.0, 0.24, false,
                    kettleFactoryNoCacheWrite(seed),
                    chX0, chX1, chZ0, chZ1, minBlockX, minBlockZ, maxBlockX, maxBlockZ, 1.25, 2.5);
                tileRoches = collectTileMicroSites(
                    seed, BiomeMicroLandforms.ROCHE_CELL, 0x40C4E1L, 24.0, 0.22, false,
                    rocheFactoryNoCacheWrite(seed),
                    chX0, chX1, chZ0, chZ1, minBlockX, minBlockZ, maxBlockX, maxBlockZ, 1.15, 1.0);
            }
            if (tileMaxSolid >= 68 && tileMinSolid <= 148 && maxSeaT >= 14.5 && maxP >= 0.30) {
                tileCenotes = collectTileMicroSites(
                    seed, BiomeMicroLandforms.CENOTE_CELL, 0xCE907EL, 24.0, 0.30, false,
                    cenoteFactoryNoCacheWrite(seed),
                    chX0, chX1, chZ0, chZ1, minBlockX, minBlockZ, maxBlockX, maxBlockZ, 1.25, 4.0);
            }
        }
        boolean hasTileMicroSites = tileBogPools != null || tileKopjes != null
            || tileKettles != null || tileRoches != null || tileCenotes != null;

        // 超远地平线 d=7（步长 128m，8.2km 瓦片）：按 512m 粗格预采 16×16 轻量大湖水位表，避免 d6<->d7 接缝大湖消失；
        // d>=8（>=16.4km）改用零开销只读缓存窥视，兼顾已探索大湖显示与 d10 百倍速度。
        int ufCx0 = 0, ufCz0 = 0, ufNx = 0;
        double[] ufLakeGrid = null;
        if (ultraFarLod && effDetail == 7) {
            ufCx0 = Math.floorDiv(minBlockX + halfStep, 512);
            ufCz0 = Math.floorDiv(minBlockZ + halfStep, 512);
            int ufCx1 = Math.floorDiv(minBlockX + (width - 1) * step + halfStep, 512);
            int ufCz1 = Math.floorDiv(minBlockZ + (width - 1) * step + halfStep, 512);
            ufNx = ufCx1 - ufCx0 + 1;
            int ufNz = ufCz1 - ufCz0 + 1;
            ufLakeGrid = new double[ufNx * ufNz];
            for (int cz = ufCz0; cz <= ufCz1; cz++) {
                if (closed) return false;
                int rowOff = (cz - ufCz0) * ufNx;
                for (int cx = ufCx0; cx <= ufCx1; cx++) {
                    ufLakeGrid[rowOff + (cx - ufCx0)] = MacroHydro.coarseLakeLevelForUltraFar(cx, cz, true);
                }
            }
        }

        BlockState airSt = Blocks.AIR.defaultBlockState();
        BlockState waterSt = Blocks.WATER.defaultBlockState();
        BlockState lavaSt = Blocks.LAVA.defaultBlockState();
        BlockState stoneSt = Blocks.STONE.defaultBlockState();
        BlockState iceCapSt = Blocks.ICE.defaultBlockState();
        BlockState packedIceSt = Blocks.PACKED_ICE.defaultBlockState();
        BlockState blueIceSt = Blocks.BLUE_ICE.defaultBlockState();
        List<DhApiTerrainDataPoint> pts = new ArrayList<>(8);

        // 循环外提升全部列级复用缓冲区，消除 4096 列堆分配
        BlockState[] sideRockOut = new BlockState[1];
        int[] topThickOut = new int[1];
        int[] curTop = new int[1];
        int[] microStateOut = new int[2];
        int[] canopyScratch = new int[2];
        int[] detScratch = new int[3];
        double[] gScratch = new double[12];
        double[] rgScratch = new double[17];
        double[] terraceScratch = new double[12];
        double[] wbScratch = new double[6];
        double[] fs4Scratch = new double[4];
        double[] cdScratch = new double[15];
        double[] lk3Scratch = new double[3];
        double[] rwBioScratch = new double[2];

        for (int rz = 0; rz < width; rz++) {
            if (closed) return false;
            int wz = minBlockZ + rz * step + halfStep;
            double[] rowWind = MacroClimate.windUpwindPublic(wz);
            double rowPole = MacroClimate.poleSignZ(wz);
            for (int rx = 0; rx < width; rx++) {
                int wx = minBlockX + rx * step + halfStep;
                int gxIdx = rx + 1, gzIdx = rz + 1;
                double fh = fhGrid[gzIdx][gxIdx];
                int solidTop = solidGrid[gzIdx][gxIdx];

                double hL = fhGrid[gzIdx][gxIdx - 1];
                double hR = fhGrid[gzIdx][gxIdx + 1];
                double hU = fhGrid[gzIdx - 1][gxIdx];
                double hD = fhGrid[gzIdx + 1][gxIdx];
                double inv2Step = 0.5 / step;
                double gx = (hR - hL) * inv2Step;
                double gz = (hD - hU) * inv2Step;
                double slope = Math.hypot(gx, gz);
                double ridge4;
                if (step == 1) {
                    int x4m = Math.max(0, gxIdx - 4), x4p = Math.min(width + 1, gxIdx + 4);
                    int z4m = Math.max(0, gzIdx - 4), z4p = Math.min(width + 1, gzIdx + 4);
                    ridge4 = fh - 0.25 * (fhGrid[gzIdx][x4m] + fhGrid[gzIdx][x4p] + fhGrid[z4m][gxIdx] + fhGrid[z4p][gxIdx]);
                } else if (step == 2) {
                    int x2m = Math.max(0, gxIdx - 2), x2p = Math.min(width + 1, gxIdx + 2);
                    int z2m = Math.max(0, gzIdx - 2), z2p = Math.min(width + 1, gzIdx + 2);
                    ridge4 = fh - 0.25 * (fhGrid[gzIdx][x2m] + fhGrid[gzIdx][x2p] + fhGrid[z2m][gxIdx] + fhGrid[z2p][gxIdx]);
                } else {
                    double ridgeLod = fh - 0.25 * (hL + hR + hU + hD);
                    ridge4 = step == 4 ? ridgeLod : ridgeLod / (step * 0.25);
                }
                int xmS = solidGrid[gzIdx][gxIdx - 1];
                int xpS = solidGrid[gzIdx][gxIdx + 1];
                int zmS = solidGrid[gzIdx - 1][gxIdx];
                int zpS = solidGrid[gzIdx + 1][gxIdx];
                int minNbSolid = Math.min(Math.min(xmS, xpS), Math.min(zmS, zpS));
                int exposedDrop = Math.max(0, solidTop - minNbSolid);
                double concaveCol = 0.25 * (xmS + xpS + zmS + zpS) - solidTop;

                ClimateZone zone = ultraFarLod
                    ? classifyUltraFar(wx, wz, fh, slope)
                    : (coarseLod ? MacroClimate.classifyCoarse(wx, wz, fh) : MacroClimate.classify(wx, wz, fh));

                boolean isLavaFluid = false;
                boolean isSea;
                int fluidTop;
                int[] iceCol = null;
                boolean colHasVolcano = tileHasVolcano;
                if (ultraFarLod) {
                    int hCx = Math.floorDiv(wx, 512);
                    int hCz = Math.floorDiv(wz, 512);
                    double ufLk = ufLakeGrid != null
                        ? ufLakeGrid[(hCz - ufCz0) * ufNx + (hCx - ufCx0)]
                        : MacroHydro.coarseLakeLevelForUltraFar(hCx, hCz, false);
                    if (ufLk == Double.NEGATIVE_INFINITY) {
                        isSea = false;
                        fluidTop = Integer.MIN_VALUE;
                    } else if (Double.isFinite(ufLk)) {
                        int lkTop = Math.min(maxY - 2, (int) Math.ceil(ufLk) - 1);
                        isSea = false;
                        if (lkTop > solidTop) {
                            fluidTop = lkTop;
                            if (zone != ClimateZone.GEOTHERMAL_CALDERA && zone != ClimateZone.ACTIVE_VOLCANO) {
                                zone = MacroClimate.temperatureAtHeight(wx, wz, lkTop + 0.5) <= 0.0
                                    ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                            }
                        } else {
                            fluidTop = Integer.MIN_VALUE;
                        }
                    } else {
                        isSea = solidTop < 62;
                        fluidTop = isSea ? 62 : Integer.MIN_VALUE;
                    }
                } else {
                    if (perColVolcanoCheck && solidTop >= 65) {
                        colHasVolcano = MacroTerrain.volcanoCandidates(wx, wz).length > 0;
                    }

                    int wTop = coarseLod
                        ? WaterFill.topCoarseForBed(wx, wz, fh, colHasVolcano, effDetail)
                        : WaterFill.topForBed(wx, wz, fh, colHasVolcano);
                    if (colHasVolcano && wTop == WaterFill.NONE) {
                        int lt = coarseLod
                            ? WaterFill.lavaTopCoarseForBed(wx, wz, fh)
                            : WaterFill.lavaTopForBed(wx, wz, fh);
                        if (lt != WaterFill.NONE) {
                            wTop = lt;
                            isLavaFluid = true;
                        }
                    }
                    if (coarseLod && effDetail <= 2 && wTop != WaterFill.NONE && !isLavaFluid
                            && !zone.isOcean() && !zone.isVolcano()
                            && zone != ClimateZone.GREAT_MARSH
                            && zone != ClimateZone.RIVER && zone != ClimateZone.FROZEN_RIVER
                            && !Double.isNaN(MacroErosion.wideCreekWaterCoarseForBed(wx, wz, 3.0, fh))) {
                        zone = MacroClimate.riverTemperatureAtHeight(wx, wz, wTop + 0.5) <= 0.0
                            ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                    }
                    int baseWaterTop = (wTop == WaterFill.NONE && solidTop < 62)
                        ? WaterFill.columnSeaOrInlandTop(wx, wz, fh, 63)
                        : WaterFill.NONE;
                    isSea = (baseWaterTop == 62 && !MacroHydro.inlandSea(wx, wz));
                    fluidTop = wTop != WaterFill.NONE
                        ? Math.min(maxY - 2, wTop)
                        : (baseWaterTop != WaterFill.NONE ? Math.min(maxY - 2, baseWaterTop) : Integer.MIN_VALUE);

                    if (isSea && fluidTop == 62) {
                        iceCol = FrozenOceanPlanner.sampleColumnIceLayersForLod(seed, wx, wz, solidTop);
                    }
                }

                Holder<Biome> biomeHolder = biomeSource != null ? biomeSource.holderForZone(zone)
                    : serverLevel.getUncachedNoiseBiome(wx >> 2, solidTop >> 2, wz >> 2);
                IDhApiBiomeWrapper bWrap = biomeWrap(biomeHolder);

                // 活火山坡面向外流出的熔岩通道与冷却玄武岩堤（大步长子像素远景跳过）
                double[] lavaFlow = (!ultraFarLod && tileCanHaveLavaFlow && fluidTop == Integer.MIN_VALUE && solidTop >= 65)
                    ? VolcanicLavaFlows.sample(seed, wx, wz) : null;

                // 北方酸沼密集水潭噪声近似仅保留给粗尺度中远景 LOD（coarseLod && !ultraFarLod）；d0-d1 精细 LOD 直接绘制真实 bog_pool 站点
                if (coarseLod && !ultraFarLod && zone == ClimateZone.BOREAL_BOG && fluidTop == Integer.MIN_VALUE
                        && solidTop >= 63 && solidTop <= 103 && slope < 0.25) {
                    double bogN = Relief.fbmPublic(seed ^ 0xB06D4L, wx, wz, 18.0, 2, 0.5);
                    if (bogN > 0.36) {
                        fluidTop = solidTop;
                        solidTop = Math.max(minY, solidTop - 1);
                    }
                }

                sideRockOut[0] = null;
                topThickOut[0] = 1;
                BlockState topBlock = null;
                if (hasTileMicroSites && fluidTop == Integer.MIN_VALUE && !isLavaFluid && lavaFlow == null) {
                    microStateOut[0] = solidTop;
                    microStateOut[1] = fluidTop;
                    topBlock = applyNearMicroLandforms(
                        zone, wx, wz, minY, maxY,
                        tileBogPools, tileKopjes, tileKettles, tileRoches, tileCenotes,
                        microStateOut, sideRockOut, topThickOut);
                    solidTop = microStateOut[0];
                    fluidTop = microStateOut[1];
                }

                double pLoc = Double.NaN;
                double[] playa = null;
                if (topBlock == null) {
                    if (!ultraFarLod && tileHasLand && !isLavaFluid && !isSea) {
                        boolean wantDryPlaya = fluidTop == Integer.MIN_VALUE && (solidTop >= 64 || solidTop < 62);
                        boolean wantWetBrine = fluidTop > solidTop && solidTop >= 62;
                        if (wantDryPlaya || wantWetBrine) {
                            pLoc = MacroClimate.precipitation(wx, wz);
                            if ((wantDryPlaya && pLoc < 0.38) || (wantWetBrine && pLoc < 0.24)) {
                                playa = MacroErosion.saltPlayaInfoForBed(wx, wz, fh, coarseLod);
                            }
                        }
                    }

                    topBlock = pickSurfaceBlock(
                        zone, wx, wz, fh, solidTop, gx, gz, slope, ridge4, concaveCol, minNbSolid, exposedDrop, step, effDetail,
                        fluidTop != Integer.MIN_VALUE, coarseLod, stage1Lod, ultraFarLod, colHasVolcano,
                        tileHasHighland, tileHasGlacierElev, tileHasSubmerged, tileHasDeepOcean, tileHasCoastBand, tileHasAtoll, tileHasRiftTerrace,
                        rowWind[0], rowWind[1], rowPole,
                        pLoc, lavaFlow, playa, sideRockOut, topThickOut, detScratch,
                        gScratch, rgScratch, terraceScratch, wbScratch, fs4Scratch, cdScratch, lk3Scratch);
                }
                BlockState sideRockBlock = sideRockOut[0];
                int topThickness = topThickOut[0];
                // Wave 4F (Branch 4): 蓝冰风蚀原与冰川剪切冰塔林远景 LOD 同源采样
                if (zone == ClimateZone.ICE_SPIKES && fluidTop == Integer.MIN_VALUE && lavaFlow == null) {
                    int[] bi = BlueIcePlanner.sampleColumnForLod(seed, wx, wz, solidTop, slope);
                    if (bi != null) {
                        int newTop = Math.min(maxY - 2, bi[0]);
                        if (newTop > solidTop) {
                            topThickness = Math.min(20, newTop - solidTop + 2);
                            solidTop = newTop;
                        }
                        topBlock = switch ((byte) bi[1]) {
                            case BlueIcePlanner.ACT_BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
                            case BlueIcePlanner.ACT_PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
                            case BlueIcePlanner.ACT_ICE -> Blocks.ICE.defaultBlockState();
                            default -> Blocks.SNOW_BLOCK.defaultBlockState();
                        };
                        sideRockBlock = null;
                    }
                }
                // 0.10.0 冰川消融带冰舌拱门近景 LOD 同源采样（与 WegenerSurfaceFeatures.glacialPortalSurface 共享几何与冰/终碛材质）
                if (hasTileGlacialPortals && !isLavaFluid && lavaFlow == null && solidTop >= 70) {
                    double[] bestGp = null;
                    double bestGpD2 = 42.0 * 42.0;
                    for (int gpi = 0; gpi < tileGlacialPortals.size(); gpi++) {
                        double[] gp = tileGlacialPortals.get(gpi);
                        double gdx = wx - gp[0], gdz = wz - gp[1];
                        double gd2 = gdx * gdx + gdz * gdz;
                        if (gd2 < bestGpD2) {
                            bestGpD2 = gd2;
                            bestGp = gp;
                        }
                    }
                    if (bestGp != null) {
                        double ux = -bestGp[2], uz = -bestGp[3];
                        double sx = -bestGp[3], sz = bestGp[2];
                        double rxGp = wx - bestGp[0], rzGp = wz - bestGp[1];
                        double uBack = rxGp * ux + rzGp * uz;
                        double vSide = Math.abs(rxGp * sx + rzGp * sz);
                        double pw = bestGp[5];
                        double snoutLen = Math.min(34.0, 20.0 + pw * 2.0);
                        if (uBack >= -11.0 && uBack <= snoutLen + 4.0) {
                            double nEdge = Relief.fbmPublic(seed ^ 0x61AC01L, wx, wz, 14.0, 2, 0.5);
                            double nDetail = Relief.fbmPublic(seed ^ 0x61AC02L, wx, wz, 6.0, 2, 0.5);
                            double uEff = uBack + 1.8 * nEdge;
                            double tongueW = pw * (1.45 + 0.55 * GeoMath.sstep01(Math.max(0.0, uBack) / snoutLen)) + 2.2 * nEdge;
                            double lvGp = bestGp[4];
                            int yWaterCeilGp = (int) Math.ceil(lvGp);
                            if (uEff >= -0.5 && uEff <= snoutLen && vSide <= tongueW) {
                                double uFront = GeoMath.sstep01((uEff + 0.5) / 5.0);
                                double uBackFade = 1.0 - GeoMath.sstep01((uEff - snoutLen * 0.55) / (snoutLen * 0.45));
                                double vRatio = vSide / Math.max(2.5, tongueW);
                                double vFade = 1.0 - GeoMath.sstep01((vRatio - 0.55) / 0.45);
                                if (uFront * uBackFade * vFade > 0.02) {
                                    double crownH = 4.5 + Math.min(3.5, pw * 0.45);
                                    double slopeRise = 0.28 * Math.max(0.0, uEff) * uBackFade;
                                    double iceDatumTop = lvGp + (crownH + 3.2 + slopeRise + 1.1 * nEdge + 0.65 * nDetail) * uFront * uBackFade * vFade;
                                    double mantleThick = (3.5 + 2.5 * GeoMath.sstep01(uEff / 10.0) + 0.8 * nDetail) * uFront * uBackFade * vFade;
                                    int newTop = Math.min(maxY - 2, (int) Math.round(Math.max(iceDatumTop, solidTop + mantleThick)));
                                    if (newTop > solidTop) {
                                        topThickness = Math.min(24, newTop - solidTop + 2);
                                        solidTop = newTop;
                                        fluidTop = Integer.MIN_VALUE;
                                        boolean bareIceTop = uEff < 4.2 || nDetail > 0.22 || (vRatio > 0.82 && nEdge > 0.0);
                                        topBlock = bareIceTop ? (nDetail > 0.26 || uEff < 2.2 ? blueIceSt : packedIceSt) : Blocks.SNOW_BLOCK.defaultBlockState();
                                        sideRockBlock = packedIceSt;
                                    }
                                }
                            } else if (fluidTop == Integer.MIN_VALUE && uBack <= snoutLen * 0.88 && vSide <= tongueW + 5.5
                                    && solidTop <= yWaterCeilGp + 12) {
                                double morW = 1.0 - GeoMath.sstep01((vSide - tongueW) / 5.5);
                                if (0.5 + 0.5 * nDetail < 0.35 + 0.55 * morW) {
                                    topBlock = nEdge > 0.26 ? Blocks.ANDESITE.defaultBlockState()
                                        : (nDetail > 0.12 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.GRAVEL.defaultBlockState());
                                    sideRockBlock = null;
                                }
                            }
                        }
                    }
                }
                int topBlockLight = topBlock.is(Blocks.LAVA) ? 15 : (topBlock.is(Blocks.MAGMA_BLOCK) ? 8 : 0);

                // 若该列处于活火山熔岩流芯内，按步长自适应崖差判别玄武岩热壳或凹嵌熔岩流
                if (lavaFlow != null && (int) lavaFlow[0] == VolcanicLavaFlows.KIND_LAVA) {
                    if (solidTop - minNbSolid >= Math.max(2, (int) Math.ceil(1.6 * step))) {
                        topBlock = Blocks.MAGMA_BLOCK.defaultBlockState();
                        topBlockLight = 8;
                        sideRockBlock = null;
                        topThickness = 1;
                    } else if (solidTop > minY + 2) {
                        isLavaFluid = true;
                        fluidTop = solidTop - 1;
                        solidTop = solidTop - 2;
                        topBlock = Blocks.BASALT.defaultBlockState();
                        topBlockLight = 0;
                        sideRockBlock = null;
                        topThickness = 1;
                    }
                }

                int canopyTop = -1;
                BlockState leafSt = null;
                if (fluidTop == Integer.MIN_VALUE && lavaFlow == null
                        && (solidTop >= 64 || solidTop < 62) && solidTop < maxY - 12 && slope < 0.65
                        && canSupportCanopy(topBlock, zone)) {
                    if (pickCanopyInto(zone, wx, wz, solidTop, coarseLod, rwBioScratch, canopyScratch)) {
                        canopyTop = Math.min(maxY - 1, solidTop + canopyScratch[0]);
                        leafSt = leafState(canopyScratch[1]);
                    }
                }

                pts.clear();
                curTop[0] = maxY;
                int topSkyLight;

                if (iceCol != null) {
                    int iceBot = Math.max(solidTop + 1, iceCol[0]);
                    int iceTop = Math.min(maxY - 1, iceCol[1]);
                    BlockState topIceSt = iceState((byte) iceCol[2]);
                    BlockState waistIceSt = iceState((byte) iceCol[3]);
                    int capBot = Math.max(iceBot, Math.min(iceTop + 1, iceCol[4]));
                    if (iceTop + 1 < curTop[0]) push(pts, curTop, minY, iceTop + 1, 0, 15, airSt, bWrap);
                    if (iceCol[2] != iceCol[3] && capBot > iceBot) {
                        if (iceTop >= capBot) push(pts, curTop, minY, capBot, 0, 15, topIceSt, bWrap);
                        push(pts, curTop, minY, iceBot, 0, 15, waistIceSt, bWrap);
                    } else if (iceTop >= iceBot) {
                        push(pts, curTop, minY, iceBot, 0, 15, topIceSt, bWrap);
                    }
                    if (curTop[0] > 63) {
                        push(pts, curTop, minY, 63, 0, 12, airSt, bWrap);
                    }
                    if (curTop[0] > solidTop + 1) {
                        push(pts, curTop, minY, solidTop + 1, 0, 0, waterSt, bWrap);
                    }
                    topSkyLight = 0;
                } else {
                    int highestSolidOrFluid = Math.max(solidTop, fluidTop);
                    boolean hasCanopy = canopyTop > highestSolidOrFluid;
                    if (hasCanopy) {
                        if (canopyTop + 1 < curTop[0]) push(pts, curTop, minY, canopyTop + 1, 0, 15, airSt, bWrap);
                        int canBot = Math.max(highestSolidOrFluid + 1, canopyTop - 2);
                        push(pts, curTop, minY, canBot, 0, 15, leafSt, bWrap);
                        if (canBot > highestSolidOrFluid + 1) {
                            push(pts, curTop, minY, highestSolidOrFluid + 1, 0, 12, airSt, bWrap);
                        }
                    } else if (highestSolidOrFluid + 1 < curTop[0]) {
                        push(pts, curTop, minY, highestSolidOrFluid + 1, 0, 15, airSt, bWrap);
                    }

                    if (fluidTop > solidTop) {
                        // 与 BiomeMixin 逐群系结冰逻辑同源：河湖复用 riverTemperatureAtHeight（含大湖热惯性/咸水冰点下降/碎冰缘）
                        double tRiv = Double.NaN;
                        boolean freezeSurface = false;
                        if (!isLavaFluid && zone != ClimateZone.GEOTHERMAL_CALDERA
                                && (playa == null || playa[1] <= 0.5)) {
                            if (ultraFarLod) {
                                freezeSurface = isSea
                                    ? MacroClimate.temperatureAtHeight(wx, wz, 63.0) < -3.0
                                    : MacroClimate.temperatureAtHeight(wx, wz, fluidTop + 0.5) <= 0.0;
                            } else if (!isSea) {
                                if (zone.isTundra()) {
                                    freezeSurface = MacroClimate.temperatureAtHeight(wx, wz, fluidTop) < -4.5;
                                } else {
                                    tRiv = MacroClimate.riverTemperatureAtHeight(wx, wz, fluidTop + 0.5);
                                    freezeSurface = (zone == ClimateZone.FROZEN_RIVER || zone.isColdSnowZone())
                                        ? (tRiv <= 0.0)
                                        : (tRiv <= -2.0);
                                }
                            }
                        }
                        // 近景 LOD（!coarseLod）严寒（<=-5°C）竖向肋条冰瀑帘 & -5..0°C 瀑布急流保液态（与真区块 sculptSevereIcefallColumn / BiomeMixin 同源）
                        boolean severeIcefall = false;
                        if (!coarseLod && !isLavaFluid && !isSea && freezeSurface) {
                            boolean isWaterfallDrop = exposedDrop >= 2
                                || MacroHydro.isWaterfallChuteColumn(wx, wz)
                                || MacroHydro.isFallLipColumn(wx, wz, fh);
                            if (isWaterfallDrop) {
                                double tr = Double.isNaN(tRiv)
                                    ? MacroClimate.riverTemperatureAtHeight(wx, wz, fluidTop + 0.5)
                                    : tRiv;
                                if (tr <= -5.0) {
                                    severeIcefall = true;
                                } else {
                                    freezeSurface = false;
                                }
                            }
                        }
                        if (severeIcefall) {
                            double ribN = Relief.fbmPublic(seed ^ 0x1CEFA11L, wx, wz, 6.0, 2, 0.5);
                            int yBot = solidTop + 1;
                            int span = fluidTop - yBot;
                            int midY = yBot + (span >> 1);
                            BlockState capSt = ribN < 0.08 ? packedIceSt : iceCapSt;
                            push(pts, curTop, minY, fluidTop, 0, 15, capSt, bWrap);
                            if (fluidTop - 1 >= yBot) {
                                BlockState upperSt = ribN < -0.10 ? blueIceSt : (ribN < 0.36 ? packedIceSt : iceCapSt);
                                BlockState lowerSt = ribN < 0.14 ? blueIceSt : (ribN < 0.36 ? packedIceSt : iceCapSt);
                                if (upperSt == lowerSt || midY >= fluidTop - 1) {
                                    push(pts, curTop, minY, yBot, 0, 15, lowerSt, bWrap);
                                } else {
                                    push(pts, curTop, minY, midY + 1, 0, 15, upperSt, bWrap);
                                    push(pts, curTop, minY, yBot, 0, 15, lowerSt, bWrap);
                                }
                            }
                        } else if (freezeSurface) {
                            push(pts, curTop, minY, fluidTop, 0, 15, iceCapSt, bWrap);
                            if (fluidTop - 1 > solidTop) {
                                push(pts, curTop, minY, solidTop + 1, 0, 0, waterSt, bWrap);
                            }
                        } else {
                            BlockState flSt = isLavaFluid ? lavaSt : waterSt;
                            int flLight = isLavaFluid ? 15 : 0;
                            push(pts, curTop, minY, solidTop + 1, flLight, 15, flSt, bWrap);
                        }
                        topSkyLight = 0;
                    } else {
                        topSkyLight = hasCanopy ? 12 : 15;
                    }
                }

                if (solidTop >= minY) {
                    int topBot = Math.max(minY, solidTop - topThickness + 1);
                    if (fluidTop == Integer.MIN_VALUE && solidTop >= 64 && topBlock.is(Blocks.SNOW_BLOCK)) {
                        topBot = Math.max(64, topBot);
                    }
                    push(pts, curTop, minY, topBot, topBlockLight, topSkyLight, topBlock, bWrap);
                }
                if (sideRockBlock != null && curTop[0] > minY) {
                    int rockBot = Math.max(minY, solidTop < 62 ? minNbSolid : Math.max(62, minNbSolid));
                    if (rockBot < curTop[0]) {
                        push(pts, curTop, minY, rockBot, 0, topSkyLight, sideRockBlock, bWrap);
                    }
                }
                if (curTop[0] > minY) {
                    push(pts, curTop, minY, minY, 0, 0, stoneSt, bWrap);
                }

                dataSource.setApiDataPointColumn(rx, rz, genStep, pts);
            }
        }
        return !closed;
    }

    private void push(List<DhApiTerrainDataPoint> out, int[] curTop, int minY, int botY,
                      int blockLight, int skyLight, BlockState st, IDhApiBiomeWrapper bio) {
        int clampedBot = Math.max(minY, botY);
        if (clampedBot >= curTop[0]) return;
        int relBot = clampedBot - minY;
        int relTop = curTop[0] - minY;
        out.add(DhApiTerrainDataPoint.create((byte) 0, blockLight, skyLight, relBot, relTop, blockWrap(st), bio));
        curTop[0] = clampedBot;
    }

    private BlockState pickCliffRockBlock(int x, int y, int z, boolean coreRock, boolean alpineMode,
                                          double scoreOrPatch, boolean colHasVolcano,
                                          double[] gScratch, double[] rgScratch) {
        return pickCliffRockBlock(x, y, z, true, coreRock, alpineMode, scoreOrPatch, colHasVolcano, gScratch, rgScratch);
    }

    private BlockState pickCliffRockBlock(int x, int y, int z, boolean steepRock, boolean coreRock, boolean alpineMode,
                                          double scoreOrPatch, boolean colHasVolcano,
                                          double[] gScratch, double[] rgScratch) {
        double[] g = Geology.atInto(x, z, gScratch);
        int vStage = (colHasVolcano && g[Geology.VOLC] >= 0.35) ? SurfaceMaterialResolver.volcanoLithologyStage(x, z) : 0;
        boolean needRg = steepRock && g[Geology.VOLC] < 0.35 && g[Geology.CARBONATE] < 0.35
            && !(g[Geology.SED] >= 0.45 && (!alpineMode || (g[Geology.FOLDBELT] < 0.30 && g[Geology.SUTURE] < 0.30)));
        double[] rg = needRg ? Relief.geologyInto(x, z, rgScratch) : rgScratch;
        return SurfaceMaterialResolver.resolveCliffRock(
            seed, x, y, z, g, rg, steepRock, coreRock, alpineMode, scoreOrPatch, vStage);
    }

    private BlockState pickTablelandBlock(int x, int y0, int z, double td, double thw,
                                          double tarid, double ttemp, double tprecip,
                                          int exposedDrop, int step,
                                          BlockState[] sideRockOut, int[] topThickOut) {
        boolean aridMesa = tarid >= 0.52;
        boolean tepui = !aridMesa && ttemp >= 16.0 && tprecip >= 0.52;
        if (td >= -thw - 1.5 && td <= 2.5) {
            BlockState rock = SurfaceMaterialResolver.resolveTablelandCliffBlock(seed, x, y0, z, aridMesa, tepui);
            sideRockOut[0] = rock;
            topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
            return rock;
        }
        if (td > 2.5) {
            if (exposedDrop >= 2) {
                int drape = Math.max(1, Math.min(exposedDrop, Math.max(3, step)));
                topThickOut[0] = drape;
                sideRockOut[0] = (aridMesa ? Blocks.TERRACOTTA : (tepui ? Blocks.SANDSTONE : Blocks.CALCITE)).defaultBlockState();
            }
            return SurfaceMaterialResolver.resolveTablelandSummitBlock(seed, x, z, td, aridMesa, tepui);
        }
        return null;
    }

    private BlockState pickSurfaceBlock(ClimateZone zone, int x, int z, double fh, int y0,
                                        double gx, double gz, double slope, double ridge4, double concaveCol,
                                        int minNbSolid, int exposedDrop, int step, int effDetail,
                                        boolean underFluid, boolean coarseLod, boolean stage1Lod, boolean ultraFarLod,
                                        boolean colHasVolcano,
                                        boolean tileHasHighland, boolean tileHasGlacierElev,
                                        boolean tileHasSubmerged, boolean tileHasDeepOcean,
                                        boolean tileHasCoastBand, boolean tileHasAtoll, boolean tileHasRiftTerrace,
                                        double windUx, double windUz, double poleSignZ,
                                        double cachedPrecip, double[] lavaFlow, double[] playa,
                                        BlockState[] sideRockOut, int[] topThickOut, int[] detScratch,
                                        double[] gScratch, double[] rgScratch, double[] terraceScratch,
                                        double[] wbScratch, double[] fs4Scratch, double[] cdScratch,
                                        double[] lk3Scratch) {
        if (lavaFlow != null) {
            int kind = (int) lavaFlow[0];
            if (kind == VolcanicLavaFlows.KIND_GLOW_CRUST) return Blocks.MAGMA_BLOCK.defaultBlockState();
            if (kind == VolcanicLavaFlows.KIND_BASALT_LEVEE) return Blocks.BASALT.defaultBlockState();
        }
        if (underFluid) {
            if (!ultraFarLod && tileHasSubmerged && y0 < 62) {
                if (tileHasAtoll && y0 >= 55) {
                    double[] ci = MacroErosion.coralAtollInfo(x, z);
                    if (ci != null) {
                        boolean turbid = CoastalDynamics.sedimentPlumeWeight(x, z) >= 0.25;
                        BlockState atollSt = SurfaceMaterialResolver.resolveCoralAtollSurfaceBlock(
                            seed, x, y0, z, (int) ci[0], turbid);
                        if (atollSt != null) return atollSt;
                    }
                }
                if (!coarseLod || (step <= 8 && y0 >= 20)) {
                    double[] bh = MacroErosion.blueHoleInfo(x, z);
                    if (bh != null) {
                        int bz = (int) bh[0];
                        if (bz == 1) return Blocks.MUD.defaultBlockState();
                        if (bz == 2) return Blocks.CALCITE.defaultBlockState();
                        return Blocks.SAND.defaultBlockState();
                    }
                }
                if (y0 >= -24 && step <= 32) {
                    double[] gi = MacroErosion.guyotInfo(x, z);
                    if (gi != null) {
                        return ((int) gi[0] == 1 ? Blocks.CALCITE : Blocks.BASALT).defaultBlockState();
                    }
                }
                if (tileHasDeepOcean && y0 <= -10 && step <= 16) {
                    double[] cs = MacroErosion.coldSeepInfo(x, z);
                    if (cs != null) {
                        int cz = (int) cs[0];
                        if (cz == 1) return Blocks.BLACK_CONCRETE.defaultBlockState();
                        if (cz == 2) return Blocks.CALCITE.defaultBlockState();
                        return Blocks.TUFF.defaultBlockState();
                    }
                }
                if (y0 >= 57 && CoastalDynamics.lagoonWeightCoarse(x, z) > 0.25) {
                    double ln = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A605L, x, z, 18.0, 2, 0.5);
                    return (ln < 0.44 ? Blocks.MUD : (ln < 0.74 ? Blocks.CLAY : Blocks.SAND)).defaultBlockState();
                }
                if (y0 >= 44 && CoastalDynamics.sedimentPlumeWeight(x, z) > 0.35) {
                    double pn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x9103EL, x, z, 20.0, 2, 0.5);
                    return (pn < 0.62 ? Blocks.MUD : Blocks.CLAY).defaultBlockState();
                }
            }
            return SurfaceMaterialResolver.resolveSubmergedBedBlock(seed, zone, x, z);
        }
        if (zone == ClimateZone.ACTIVE_VOLCANO) {
            double rn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xA0C1L, x, z, 18.0, 2, 0.5);
            return (rn > 0.72 ? Blocks.MAGMA_BLOCK : (rn > 0.32 ? Blocks.BASALT : Blocks.BLACKSTONE)).defaultBlockState();
        }
        if (zone == ClimateZone.GEOTHERMAL_CALDERA) {
            if (slope >= 0.65) {
                BlockState rock = SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, y0, z);
                sideRockOut[0] = rock;
                topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                return rock;
            }
            if (!coarseLod) {
                double[] ca = MacroTerrain.calderaAt(x, z);
                if (Geothermal.evalTerraceColumn(seed, x, z, ca, terraceScratch)) {
                    return terraceScratch[2] > 0.5
                        ? Blocks.CALCITE.defaultBlockState()
                        : (terraceScratch[0] >= 1.0 ? Blocks.LIGHT_GRAY_TERRACOTTA : Blocks.TUFF).defaultBlockState();
                }
            }
            double gn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x6E07L, x, z, 24.0, 2, 0.5);
            return (gn < 0.24 ? Blocks.CALCITE : (gn < 0.58 ? Blocks.PODZOL : Blocks.GRASS_BLOCK)).defaultBlockState();
        }
        if (tileHasRiftTerrace && Geothermal.evalTerraceColumn(seed, x, z, null, terraceScratch)) {
            return Blocks.CALCITE.defaultBlockState();
        }

        double pLoc = Double.isNaN(cachedPrecip) ? MacroClimate.precipitation(x, z) : cachedPrecip;
        double tempLoc = MacroClimate.temperatureAtHeight(x, z, y0);

        // 出水珊瑚环礁白沙/绿洲礁岛（Motu）
        if (tileHasAtoll && y0 >= 63 && y0 <= 70 && tempLoc >= 18.0) {
            double[] ci = MacroErosion.coralAtollInfo(x, z);
            if (ci != null) {
                BlockState atollSt = SurfaceMaterialResolver.resolveCoralAtollSurfaceBlock(
                    seed, x, y0, z, (int) ci[0], false);
                if (atollSt != null) return atollSt;
            }
        }

        // 海岸动力学表层（海蚀崖、低波能潮坪泥滩、障壁岛/沙嘴/前沙丘），零 Stage-2 调用、零列分配
        if (tileHasCoastBand && y0 >= 61 && y0 <= 180) {
            double[] cd = coarseLod ? CoastalDynamics.infoCoarseInto(x, z, cdScratch) : CoastalDynamics.infoInto(x, z, cdScratch);
            double er = cd[0], bar = cd[1], spt = cd[2], bdn = cd[3], tfl = cd[4], dCoast = cd[5];
            if (er > 0.35 || bar > 0.28 || spt > 0.28 || bdn > 0.28 || tfl > 0.35) {
                double dEff = dCoast - cd[10];
                double cliffReach = Math.min(54.0, 14.0 + 0.42 * Math.max(0.0, y0 - 63.0));
                if (er > 0.35 && dCoast >= -28.0 && dEff <= cliffReach + 2.5
                        && (y0 <= 72 || slope >= 0.72 || exposedDrop >= 2 || dEff <= 8.0 + 0.26 * (y0 - 63.0))) {
                    BlockState cliff = pickCliffRockBlock(x, y0, z, true, false, 0.0, colHasVolcano, gScratch, rgScratch);
                    sideRockOut[0] = cliff;
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                    return cliff;
                }
                if (tfl > 0.35 && y0 <= 65 && dCoast >= -28.0 && dCoast <= 32.0) {
                    double mN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x71D43L, x, z, 16.0, 2, 0.5);
                    return (mN < 0.56 ? Blocks.MUD : mN < 0.84 ? Blocks.CLAY : Blocks.COARSE_DIRT).defaultBlockState();
                }
                if (y0 <= 73) {
                    double volcSpitW = colHasVolcano ? CoastalDynamics.volcanoLeeSpitWeight(x, z) : 0.0;
                    if (volcSpitW > 0.22 || bar > 0.28 || spt > 0.28 || (bdn > 0.28 && dCoast >= 6.0 && dCoast <= 36.0)) {
                        boolean foredune = !(volcSpitW > 0.22 || bar > 0.28 || spt > 0.28) && dCoast > 12.0;
                        return SurfaceMaterialResolver.resolveCoastalSediment(
                            seed, x, y0, z, Geology.atInto(x, z, gScratch), tempLoc, false, foredune, volcSpitW > 0.22);
                    }
                }
            } else if (colHasVolcano && y0 <= 73 && CoastalDynamics.volcanoLeeSpitWeight(x, z) > 0.22) {
                return SurfaceMaterialResolver.resolveCoastalSediment(
                    seed, x, y0, z, Geology.atInto(x, z, gScratch), tempLoc, false, false, true);
            }
        }

        // 退缩咸水湖蒸发岩盐滩（共享 SurfaceMaterialResolver 暖干热力学门控，杜绝极地/草原假白盐环）
        double[] lctxCached = null;
        boolean lctxChecked = false;
        if (!ultraFarLod && y0 >= 63 && slope <= 2.0 && tempLoc >= 2.0 && pLoc < 0.45) {
            lctxCached = MacroHydro.lakeShoreContext(x, z, y0 + 0.5);
            lctxChecked = true;
            if (lctxCached != null && lctxCached[3] > 0.5) {
                double above = y0 - lctxCached[0];
                if (above >= -0.5 && above <= Math.min(6.5, Math.max(4.5, lctxCached[1] - lctxCached[0]))) {
                    BlockState evap = SurfaceMaterialResolver.resolveLakeShoreEvaporite(
                        seed, x, y0, z, lctxCached[0], lctxCached[1], slope, tempLoc, wbScratch);
                    if (evap != null) return evap;
                }
            }
        }
        if (!ultraFarLod && y0 >= 62) {
            double[] ldi = MacroErosion.lacustrineDeltaInfo(x, z);
            if (ldi != null && ldi[0] < 1.05
                    && y0 >= (int) Math.floor(ldi[1]) - 1 && y0 <= (int) Math.ceil(ldi[1]) + 2) {
                return (ldi[3] < 0.45 ? Blocks.SAND : Blocks.MUD).defaultBlockState();
            }
        }
        // 中近景 LOD（effDetail <= 4）淡水湖岸表层分异（与真区块 lakeShoreSurface 同源，跳过三角洲/盐盘/河道/大泽/泥炭沼/冰雪峰）
        if (!ultraFarLod && effDetail <= 4 && y0 >= 62 && slope <= 3.0
                && (playa == null || playa[0] <= 0.35)
                && zone != ClimateZone.GREAT_MARSH && zone != ClimateZone.BOREAL_BOG
                && zone != ClimateZone.MANGROVE_SWAMP
                && zone != ClimateZone.RIVER && zone != ClimateZone.FROZEN_RIVER
                && zone != ClimateZone.ICE_SPIKES && zone != ClimateZone.FROZEN_PEAKS
                && zone != ClimateZone.SNOWY_SLOPES && zone != ClimateZone.GROVE
                && !(zone.isColdSnowZone() && tempLoc <= -5.5 && MacroClimate.isAboveSnowLine(x, z, y0))
                && MacroHydro.nearestWetLakeInfo(x, z, 28.0, lk3Scratch)
                && y0 >= lk3Scratch[1] - 1.2 && y0 <= lk3Scratch[1] + 3.0
                && MacroHydro.riverEdgeDistance(x, z) > 4.0) {
            double[] lctxFresh = lctxChecked ? lctxCached : MacroHydro.lakeShoreContext(x, z, y0 + 0.5);
            int lakeGen = lctxFresh != null ? (int) Math.round(lctxFresh[2]) : MacroHydro.LAKE_GENESIS_STANDARD;
            BlockState lakeShore = SurfaceMaterialResolver.resolveDhFreshwaterLakeShore(
                seed, x, y0, z, lk3Scratch[1], lakeGen, slope, tempLoc, pLoc);
            if (lakeShore != null) {
                if (slope >= 3.0 || (lakeGen == MacroHydro.LAKE_GENESIS_TECTONIC_RIFT && slope >= 2.0)) {
                    sideRockOut[0] = lakeShore;
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                }
                return lakeShore;
            }
        }
        // 精细近景 LOD 辫状河心滩、河心洲与月牙点坝（与真区块 braidBars 同源）
        if (!coarseLod && y0 >= 62 && MacroHydro.valleyNorm(x, z) < 1.85) {
            double[] rmc = MacroHydro.riverMicroContext(x, z);
            boolean oxMarsh = rmc == null && MacroErosion.oxbowBiomeHint(x, z) == 2;
            if (rmc != null || oxMarsh) {
                BlockState barSt = SurfaceMaterialResolver.resolveBraidBarBlock(
                    seed, x, z, rmc, fh, tempLoc, pLoc, Relief.badlands(x, z) > 0.35, oxMarsh);
                if (barSt != null) return barSt;
            }
        }
        // 冰川山麓湖终碛在 d0..d4 同步涂装（d2..d4 已缓存湖位且走无写入查询），山前小泉仅近景 !coarseLod 渲染
        if (!ultraFarLod && effDetail <= 4 && y0 >= 64 && y0 <= 165) {
            double[] pi = coarseLod
                ? MacroErosion.glacialPiedmontInfoCoarse(x, z)
                : MacroErosion.glacialPiedmontInfo(x, z);
            if (pi != null && pi[1] > 0.25) {
                return SurfaceMaterialResolver.resolvePiedmontMoraineBlock(seed, x, z);
            }
        }
        if (!coarseLod) {
            double[] psi = MacroErosion.piedmontSpringInfo(x, z);
            if (psi != null && psi[3] > 0.15) {
                BlockState spSt = SurfaceMaterialResolver.resolvePiedmontSpringBlock(
                    seed, x, z, (int) psi[0] == PiedmontSprings.KIND_FAN_TOE, false, psi[3]);
                if (spSt != null) return spSt;
            }
        }
        if (y0 >= 64 || y0 < 62) {
            if (playa != null && playa[0] > 0.35) {
                return (playa[2] < 0.72 ? Blocks.CALCITE : Blocks.WHITE_TERRACOTTA).defaultBlockState();
            }
            if (!ultraFarLod && tileHasHighland && y0 >= 70) {
                if (stage1Lod) {
                    double tbW = Relief.tablelandGate(x, z);
                    if (tbW > 0.15 && MountainFastScape.sampleMacroDissectionInto(x, z, fs4Scratch)) {
                        double incHere = Math.max(0.0, -fs4Scratch[0]);
                        double sl128 = fs4Scratch[1];
                        double localCut = fs4Scratch[3];
                        double relDrop = incHere / Math.max(8.0, localCut);
                        double td;
                        if (slope >= 0.30 || sl128 >= 0.22) {
                            td = 2.0 - 12.0 * Math.min(1.0, relDrop);
                        } else if (relDrop < 0.55) {
                            td = 3.2 + 20.0 * Math.max(0.0, Math.min(1.0, 1.0 - relDrop / 0.55));
                        } else {
                            td = -20.0;
                        }
                        if (td >= -10.5) {
                            double[] rg = Relief.geologyInto(x, z, rgScratch);
                            BlockState tb = pickTablelandBlock(x, y0, z, td, 9.0, rg[14], rg[5], rg[6],
                                exposedDrop, step, sideRockOut, topThickOut);
                            if (tb != null) return tb;
                        }
                    }
                } else {
                    double[] ti = Relief.tablelandInfo(x, z);
                    if (ti != null && ti[0] > 0.15) {
                        BlockState tb = pickTablelandBlock(x, y0, z, ti[1], ti[2], ti[3], ti[5], ti[6],
                            exposedDrop, step, sideRockOut, topThickOut);
                        if (tb != null) return tb;
                    }
                }
            }

            // 恶地三群系（先于普通陡岩分支，还原彩色陶瓦条带、红砂岩硬帽与红沙低谷）
            if (zone.isBadlands()) {
                BlockState badTop = SurfaceMaterialResolver.resolveBadlandsSurface(seed, zone, x, y0, z, slope, 3);
                if (exposedDrop >= 2) {
                    sideRockOut[0] = SurfaceMaterialResolver.resolveBadlandsTerracottaBand(x, Math.max(63, y0 - 1), z);
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop, 4));
                }
                return badTop;
            }

            boolean isTundra = zone.isTundra();

            // 高山冰川与冰斗（远景跳过 Stage-2 冰斗，保留 Stage-1 槽谷冰川冰面）
            if (!ultraFarLod && tileHasGlacierElev && y0 >= 148 && tempLoc <= -3.5 && !MacroTerrain.inActiveVolcanoCore(x, z, 32.0)) {
                double[] ci = stage1Lod ? null : MacroErosion.glacialCirqueInfo(x, z);
                if (ci != null && ci[1] > 0.25) {
                    return SurfaceMaterialResolver.resolveAlpineMoraineTillBlock(seed, x, z);
                }
                if (ci != null && ci[0] >= 0.88 && ci[0] <= 1.05 && slope > 1.15) {
                    BlockState cw = SurfaceMaterialResolver.resolveAlpineCirqueWallBlock(
                        seed, x, y0, z, Geology.atInto(x, z, gScratch), Relief.geologyInto(x, z, rgScratch));
                    sideRockOut[0] = cw;
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                    return cw;
                }
                boolean inCirqueGlacier = ci != null && ci[0] < 0.90 && ci[1] <= 0.25 && slope < 1.15;
                double qIce = stage1Lod ? MountainFastScape.macroIceFluxAt(x, z) : MountainFastScape.glacialIceFluxAt(x, z);
                boolean inValleyGlacier = ci == null && tempLoc < -4.0 && pLoc >= 0.23 && slope < 0.90
                    && ridge4 < 0.05 && qIce >= (stage1Lod ? 16.0 : 2.5);
                if (inCirqueGlacier || inValleyGlacier) {
                    double edgeN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A3AL, x, z, 22.0, 2, 0.5);
                    return SurfaceMaterialResolver.resolveAlpineGlacierBlock(
                        seed, x, y0, z, tempLoc, slope, concaveCol, ci, qIce, 0.85, inCirqueGlacier, edgeN, null);
                }
            }

            boolean coldSnowCover = !isTundra
                && (SurfaceMaterialResolver.isColdSlopeSnowBiome(zone) || y0 >= 145)
                && MacroClimate.isAboveSnowLine(x, z, y0)
                && tempLoc <= (y0 >= 145 ? -3.5 : -5.5);

            if (coldSnowCover) {
                boolean allowLowPolar = y0 < 145;
                boolean hasRock = SurfaceMaterialResolver.evalColdSlopeSnowRockFromGrad(
                    x, z, y0, gx, gz, ridge4, minNbSolid,
                    windUx, windUz, poleSignZ, tempLoc, allowLowPolar, detScratch);
                if (hasRock) {
                    boolean coreRock = detScratch[0] >= 2;
                    double score = detScratch[2] * 0.001;
                    if (coreRock) {
                        BlockState rock = pickCliffRockBlock(x, y0, z, true, true, score, colHasVolcano, gScratch, rgScratch);
                        sideRockOut[0] = rock;
                        topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                        return rock;
                    }
                    int drape = Math.max(1, Math.min(exposedDrop, Math.max(1, step)));
                    int rockY = Math.max(63, y0 - drape);
                    sideRockOut[0] = pickCliffRockBlock(x, rockY, z, false, true, score, colHasVolcano, gScratch, rgScratch);
                    topThickOut[0] = drape;
                    return Blocks.SNOW_BLOCK.defaultBlockState();
                }
                int drape = exposedDrop >= 2
                    ? Math.max(1, Math.min(exposedDrop, Math.max(4, step * 2)))
                    : 1;
                if (exposedDrop >= drape) {
                    int rockY = Math.max(63, y0 - drape);
                    sideRockOut[0] = pickCliffRockBlock(x, rockY, z, false, true, 0.72, colHasVolcano, gScratch, rgScratch);
                }
                topThickOut[0] = drape;
                return Blocks.SNOW_BLOCK.defaultBlockState();
            }

            // 陡坡露岩与真区块 SurfaceMaterialResolver.evalSteepExposureDetail 对齐（严禁剥离 0.72..1.15 常规缓坡与湿河/溪岸）
            if (zone == ClimateZone.STONY_SHORE || zone == ClimateZone.STONY_PEAKS || zone == ClimateZone.JAGGED_PEAKS) {
                BlockState rock = pickCliffRockBlock(
                    x, y0, z, true, slope >= 1.35, y0 >= 145, slope, colHasVolcano, gScratch, rgScratch);
                sideRockOut[0] = rock;
                topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                return rock;
            }
            if (slope >= 0.68) {
                boolean nearWaterBank = false;
                if (!ultraFarLod && slope < 1.85) {
                    if (MacroHydro.riverEdgeDistance(x, z) <= 4.0) {
                        nearWaterBank = true;
                    } else if ((!coarseLod || effDetail <= 2) && Drainage.creekSignedEdgeDistance(x, z) <= 4.0) {
                        nearWaterBank = true;
                    }
                }
                if (!nearWaterBank) {
                    double[] g = Geology.atInto(x, z, gScratch);
                    boolean warmHumidCarb = g[Geology.VOLC] < 0.35
                        && g[Geology.CARBONATE] >= 0.35
                        && slope < 2.2
                        && tempLoc >= 6.0
                        && pLoc >= 0.34;
                    boolean allowExpose = warmHumidCarb || slope >= 1.15;
                    if (allowExpose && !warmHumidCarb && slope < 2.2
                            && zone == ClimateZone.DESERT && Relief.aridErgFactor(x, z) > 0.42) {
                        allowExpose = false;
                    }
                    if (allowExpose) {
                        double patch = 0.5 + 0.32 * Relief.fbmPublic(seed ^ 0x510EL, x, z, 28.0, 2, 0.5);
                        if (warmHumidCarb || slope >= 2.2 || slope + 0.65 * patch >= 1.55) {
                            boolean steepRock = warmHumidCarb
                                ? (slope >= 1.25 || (slope + 0.55 * patch >= 1.42))
                                : (slope >= 1.85 || (slope + 0.55 * patch >= 2.05));
                            BlockState rock = pickCliffRockBlock(
                                x, y0, z, steepRock, slope >= 1.35, y0 >= 145, slope, colHasVolcano, gScratch, rgScratch);
                            sideRockOut[0] = rock;
                            topThickOut[0] = steepRock
                                ? Math.max(1, Math.min(exposedDrop + 1, 24))
                                : Math.max(1, Math.min(exposedDrop + 1, 4));
                            return rock;
                        }
                    }
                }
            }
            if (isTundra && !ultraFarLod) {
                return SurfaceMaterialResolver.resolveTundraSurfaceAccent(
                    seed, zone, x, y0, z, gx, gz, slope, concaveCol, tempLoc, pLoc, windUx, windUz);
            }
            if (!isTundra && MacroClimate.isAboveSnowLine(x, z, y0)) {
                if (exposedDrop >= 2) {
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop, Math.max(3, step)));
                    if (exposedDrop >= topThickOut[0]) {
                        int rockY = y0 < 62 ? (y0 - topThickOut[0]) : Math.max(63, y0 - topThickOut[0]);
                        sideRockOut[0] = pickCliffRockBlock(x, rockY, z, false, y0 >= 145, 0.72, colHasVolcano, gScratch, rgScratch);
                    }
                }
                return Blocks.SNOW_BLOCK.defaultBlockState();
            }
            // 干旱戈壁砾漠/岩漠扩展至温带草原/稀树草原/平原暖干区（与真区块 aridHamadaSurface 同源，修复 TEMPERATE_STEPPE 远景显绿）
            if ((y0 > 65 || y0 < 62)
                    && (zone == ClimateZone.DESERT || zone == ClimateZone.TEMPERATE_STEPPE
                        || zone == ClimateZone.SAVANNA || zone == ClimateZone.SAVANNA_PLATEAU
                        || zone == ClimateZone.PLAINS)) {
                if (pLoc < 0.24 && tempLoc >= 8.0) {
                    double erg = Relief.aridErgFactor(x, z);
                    if (erg >= 0.0 && erg <= 0.45
                            && (ultraFarLod || (MacroHydro.valleyNorm(x, z) >= 1.25 && Relief.badlands(x, z) <= 0.35))) {
                        double[] g = Geology.atInto(x, z, gScratch);
                        BlockState ham = SurfaceMaterialResolver.resolveHamadaBlock(
                            seed, x, y0, z, erg, g[Geology.BASEMENT], false);
                        if (ham != null) return ham;
                    }
                }
                if (zone == ClimateZone.DESERT) {
                    return Blocks.SAND.defaultBlockState();
                }
            }
        }
        // 雪线以下持久地表积雪 1×1 羽化（与 MacroClimate.hasFeatheredSeasonalGroundSnow / BiomeMixin 逐位同源）
        if (!zone.isTundra() && y0 >= 62) {
            boolean isSnowyBorderZone = zone == ClimateZone.SNOWY_TAIGA
                || zone == ClimateZone.SNOWY_PLAINS
                || zone == ClimateZone.SNOWY_BEACH;
            if (isSnowyBorderZone) {
                if (MacroClimate.hasFeatheredSeasonalGroundSnow(
                        x, z, zone, tempLoc, pLoc, MacroClimate.seasonalAmplitude(x, z))) {
                    return Blocks.SNOW_BLOCK.defaultBlockState();
                }
                if (zone == ClimateZone.SNOWY_BEACH) {
                    return SurfaceMaterialResolver.resolveCoastalSediment(
                        seed, x, y0, z, Geology.atInto(x, z, gScratch), tempLoc, false, false, false);
                }
                return Blocks.GRASS_BLOCK.defaultBlockState();
            }
            if (tempLoc <= 2.5 && pLoc >= 0.14
                    && (zone == ClimateZone.BEACH || MacroClimate.isBorealSnowDriftCompatible(zone))) {
                if (MacroClimate.hasFeatheredSeasonalGroundSnow(
                        x, z, zone, tempLoc, pLoc, MacroClimate.seasonalAmplitude(x, z))) {
                    return Blocks.SNOW_BLOCK.defaultBlockState();
                }
            }
        }
        double[] gFallback = zone == ClimateZone.BEACH ? Geology.atInto(x, z, gScratch) : gScratch;
        boolean volcSpitFallback = zone == ClimateZone.BEACH && colHasVolcano && CoastalDynamics.volcanoLeeSpitWeight(x, z) > 0.22;
        return SurfaceMaterialResolver.resolveDhFallbackBiomeSurface(
            seed, zone, x, y0, z, slope, gFallback, tempLoc, volcSpitFallback);
    }

    private static boolean canSupportCanopy(BlockState st, ClimateZone zone) {
        if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.PODZOL) || st.is(Blocks.DIRT)
                || st.is(Blocks.COARSE_DIRT) || st.is(Blocks.MOSS_BLOCK) || st.is(Blocks.MUD)
                || st.is(Blocks.ROOTED_DIRT) || st.is(Blocks.MUDDY_MANGROVE_ROOTS)
                || WegenerContentBridge.isPeatBlock(st)) {
            return true;
        }
        if (st.is(Blocks.TERRACOTTA) && zone == ClimateZone.WOODED_BADLANDS) {
            return true;
        }
        return st.is(Blocks.SNOW_BLOCK) && (zone == ClimateZone.SNOWY_TAIGA
            || zone == ClimateZone.GROVE
            || zone == ClimateZone.GEOTHERMAL_CALDERA
            || MacroClimate.isBorealSnowDriftCompatible(zone));
    }

    private boolean pickCanopyInto(ClimateZone zone, int x, int z, int solidTop, boolean coarseLod,
                                   double[] rwBioScratch, int[] out2) {
        double p;
        int minH, spanH, leafKind;
        switch (zone) {
            case JUNGLE -> { p = 0.68; minH = 5; spanH = 8; leafKind = 3; }
            case BAMBOO_JUNGLE, SPARSE_JUNGLE -> { p = 0.34; minH = 4; spanH = 5; leafKind = 3; }
            case DARK_FOREST -> { p = 0.66; minH = 4; spanH = 4; leafKind = 4; }
            case REDWOOD_FOREST -> {
                WegenerTreeEcology.redwoodBioclimaticInto(x, solidTop, z, coarseLod, rwBioScratch);
                double suit = rwBioScratch[0];
                double tEff = rwBioScratch[1];
                p = 0.38 + 0.20 * suit;
                minH = (int) Math.round(4.0 + 3.0 * suit);
                spanH = (int) Math.round(4.0 + 8.0 * suit);
                long mixHash = (x * 0x517CC1B727220A95L) ^ (z * 0x9E3779B97F4A7C15L) ^ seed;
                leafKind = (suit < 0.35 && tEff > 11.5 && (((mixHash >>> 16) & 3L) == 0L)) ? 0 : 1;
            }
            case FOREST, FLOWER_FOREST -> { p = 0.44; minH = 3; spanH = 4; leafKind = 0; }
            case BIRCH_FOREST, OLD_GROWTH_BIRCH_FOREST -> { p = 0.42; minH = 4; spanH = 4; leafKind = 2; }
            case TAIGA, OLD_GROWTH_PINE_TAIGA, OLD_GROWTH_SPRUCE_TAIGA, GROVE -> { p = 0.44; minH = 4; spanH = 6; leafKind = 1; }
            case SNOWY_TAIGA -> { p = 0.36; minH = 4; spanH = 5; leafKind = 1; }
            case SWAMP -> { p = 0.24; minH = 3; spanH = 3; leafKind = 0; }
            case MANGROVE_SWAMP -> { p = 0.42; minH = 4; spanH = 4; leafKind = 5; }
            case CHERRY_GROVE -> { p = 0.36; minH = 4; spanH = 4; leafKind = 6; }
            case GREAT_MARSH -> { p = 0.006; minH = 3; spanH = 3; leafKind = 0; }
            case BOREAL_BOG -> { p = 0.14; minH = 3; spanH = 3; leafKind = 1; }
            case SAVANNA, SAVANNA_PLATEAU, WINDSWEPT_SAVANNA -> { p = 0.10; minH = 4; spanH = 3; leafKind = 7; }
            case WOODED_BADLANDS, WINDSWEPT_FOREST, FOREST_TUNDRA -> { p = 0.18; minH = 3; spanH = 3; leafKind = zone == ClimateZone.FOREST_TUNDRA ? 1 : 0; }
            case GEOTHERMAL_CALDERA -> { p = 0.30; minH = 4; spanH = 5; leafKind = 1; }
            default -> { return false; }
        }
        double cl = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCA409L, x, z, 24.0, 2, 0.5);
        long h = (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL) ^ seed;
        double r = ((h >>> 11) & 0xFFFFL) / 65536.0;
        if (r >= p * (0.45 + 0.85 * cl)) return false;
        out2[0] = minH + (int) Math.floor(((h >>> 27) & 0xFFL) / 256.0 * spanH);
        out2[1] = leafKind;
        return true;
    }

    private static BlockState leafState(int kind) {
        return switch (kind) {
            case 1 -> Blocks.SPRUCE_LEAVES.defaultBlockState();
            case 2 -> Blocks.BIRCH_LEAVES.defaultBlockState();
            case 3 -> Blocks.JUNGLE_LEAVES.defaultBlockState();
            case 4 -> Blocks.DARK_OAK_LEAVES.defaultBlockState();
            case 5 -> Blocks.MANGROVE_LEAVES.defaultBlockState();
            case 6 -> Blocks.CHERRY_LEAVES.defaultBlockState();
            case 7 -> Blocks.ACACIA_LEAVES.defaultBlockState();
            default -> Blocks.OAK_LEAVES.defaultBlockState();
        };
    }

    private static BlockState iceState(byte act) {
        return switch (act) {
            case FrozenOceanPlanner.ACT_SNOW_BLOCK, FrozenOceanPlanner.ACT_SNOW_LAYER -> Blocks.SNOW_BLOCK.defaultBlockState();
            case FrozenOceanPlanner.ACT_BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
            case FrozenOceanPlanner.ACT_PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
            default -> Blocks.ICE.defaultBlockState();
        };
    }

    // ---------- !coarseLod (d0-d1) 纯 Java 微地貌同源预查与列渲染（零 ChunkAnalyticsCache / colsInt 写入） ----------

    private static List<Site> collectTileMicroSites(
            long seed, double cellSize, long salt, double searchPad, double maxRng, boolean strictLess,
            BiomeMicroLandforms.SiteFactory factory,
            int chX0, int chX1, int chZ0, int chZ1,
            double minBlockX, double minBlockZ, double maxBlockX, double maxBlockZ,
            double radiusScale, double radiusPad) {
        List<Site> out = null;
        for (int cz = chZ0; cz <= chZ1; cz++) {
            int z0 = cz * 16;
            for (int cx = chX0; cx <= chX1; cx++) {
                List<Site> found = BiomeMicroLandforms.findEligibleSites(
                    seed, cellSize, salt, cx * 16, z0, searchPad, maxRng, strictLess, factory);
                if (found == null) continue;
                for (int i = 0; i < found.size(); i++) {
                    Site s = found.get(i);
                    double reach = s.r * radiusScale + radiusPad;
                    if (s.cx + reach < minBlockX || s.cx - reach > maxBlockX
                            || s.cz + reach < minBlockZ || s.cz - reach > maxBlockZ) {
                        continue;
                    }
                    if (out == null) {
                        out = new ArrayList<>(4);
                        out.add(s);
                    } else if (!containsSite(out, s)) {
                        out.add(s);
                    }
                }
            }
        }
        return out;
    }

    private static boolean containsSite(List<Site> list, Site candidate) {
        for (int i = 0; i < list.size(); i++) {
            Site existing = list.get(i);
            if (existing == candidate || (existing.cx == candidate.cx && existing.cz == candidate.cz)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDryLandClearNoCacheWrite(long seed, double x, double z, double hydroMargin, double fhAtPos) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fhInt = MacroErosion.finalHeightNoCacheWrite(ix, iz);
        if (WaterFill.topForBed(ix, iz, fhInt, true) != WaterFill.NONE
                || WaterFill.lavaTopForBed(ix, iz, fhInt) != WaterFill.NONE) {
            return false;
        }
        if (!Double.isNaN(MacroHydro.waterLevel(x, z)) || !Double.isNaN(MacroHydro.lakeWaterLevel(x, z))
                || !Double.isNaN(MacroHydro.nearDryLakeLevel(x, z))) {
            return false;
        }
        if (MacroHydro.nearestRiverEdgeWithin(x, z, hydroMargin + 2.0, true) <= hydroMargin) return false;
        if (Drainage.creekSignedEdgeDistance(x, z) < hydroMargin - 6.0) return false;
        if (MacroErosion.hasPondWithin(x, z, Math.max(18.0, hydroMargin))) return false;
        double fhC = Double.isNaN(fhAtPos) ? MacroErosion.finalHeightNoCacheWrite(x, z) : fhAtPos;
        if (MacroErosion.oxbowBiomeHint(x, z) != 0) return false;
        if (MacroTerrain.inActiveVolcanoCore(x, z, 28.0) || MacroTerrain.calderaAt(x, z) != null) return false;
        if (MacroTerrain.volcanoCandidates(x, z).length > 0 && VolcanicLavaFlows.sample(seed, ix, iz) != null) {
            return false;
        }
        return MacroErosion.saltPlayaInfoForBed(x, z, fhC, false) == null
            && MacroErosion.glacialCirqueInfo(x, z) == null
            && MacroErosion.glacialPiedmontInfo(x, z) == null
            && MacroErosion.piedmontSpringInfo(x, z) == null
            && !MacroErosion.hasKarstTarnWithin(x, z, Math.max(16.0, hydroMargin))
            && MacroErosion.karstSinkholeInfo(x, z) == null
            && MacroErosion.greatMarshInfo(x, z) == null;
    }

    private static int[] sampleRimElevationNoCacheWrite(double cx, double cz, double r) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int i = 0; i < 16; i++) {
            double ang = i * (Math.PI * 0.125);
            double rx = cx + r * Math.cos(ang), rz = cz + r * Math.sin(ang);
            double fh = MacroErosion.finalHeightNoCacheWrite(rx, rz);
            if (WaterFill.isSubmergedColumn((int) Math.floor(rx), (int) Math.floor(rz), fh)) {
                return new int[]{-9999, 9999};
            }
            int y = (int) Math.ceil(fh) - 1;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }
        return new int[]{minY, maxY};
    }

    private static BiomeMicroLandforms.SiteFactory bogPoolFactoryNoCacheWrite(long seed) {
        return (cx, cz, rng) -> {
            if (rng >= 0.72) return null;
            double tSea = MacroClimate.temperatureAtHeight(cx, cz, 63.0);
            double pC = MacroClimate.precipitation(cx, cz);
            if (tSea > 16.0 || tSea < -6.0 || pC < 0.35) return null;
            double fhC = MacroErosion.finalHeightNoCacheWrite(cx, cz);
            if (fhC < 61.0 || fhC > 106.0) return null;
            if (MacroClimate.isNearCoastFast(cx, cz)) {
                MacroErosion.finalHeightNoCacheWrite((int) Math.floor(cx), (int) Math.floor(cz));
                MacroErosion.finalHeightNoCacheWrite(cx + 2.0, cz);
                MacroErosion.finalHeightNoCacheWrite(cx - 2.0, cz);
                MacroErosion.finalHeightNoCacheWrite(cx, cz + 2.0);
                MacroErosion.finalHeightNoCacheWrite(cx, cz - 2.0);
                MacroErosion.finalHeightNoCacheWrite(cx + 3.0, cz);
                MacroErosion.finalHeightNoCacheWrite(cx - 3.0, cz);
                MacroErosion.finalHeightNoCacheWrite(cx, cz + 3.0);
                MacroErosion.finalHeightNoCacheWrite(cx, cz - 3.0);
            }
            if (MacroClimate.classify(cx, cz, fhC) != ClimateZone.BOREAL_BOG) return null;
            long ix = (long) Math.floor(cx), iz = (long) Math.floor(cz);
            double r = 4.2 + 5.6 * BiomeMicroLandforms.hash01(seed, ix, iz, 0xB06901L);
            if (!isDryLandClearNoCacheWrite(seed, cx, cz, r * 1.22 + 4.0, fhC)) return null;
            int[] rim = sampleRimElevationNoCacheWrite(cx, cz, r + 1.5);
            if (rim[0] < 62 || rim[1] > 103 || (rim[1] - rim[0]) > 2) return null;
            if (rim[0] < 64 && MacroHydro.openSeaFade(cx, cz) >= 0.05) return null;
            int waterY = rim[0] - 1;
            int depth = (r >= 6.8 && BiomeMicroLandforms.hash01(seed, ix, iz, 0xB06902L) < 0.60) ? 2 : 1;
            int bedY = waterY - depth;
            double aspect = 0.65 + 0.35 * BiomeMicroLandforms.hash01(seed, ix, iz, 0xB06903L);
            double angle = BiomeMicroLandforms.hash01(seed, ix, iz, 0xB06904L) * Math.PI;
            return new Site(cx, cz, r, depth, aspect, angle, rim[0], waterY, bedY);
        };
    }

    private static BiomeMicroLandforms.SiteFactory kopjeFactoryNoCacheWrite(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.24) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.BASEMENT] < 0.45 || g[Geology.VOLC] >= 0.30) return null;
            double p = MacroClimate.precipitation(cx, cz);
            double t = MacroClimate.temperature(cx, cz);
            if (p > 0.56 || t < 4.0) return null;
            if (!isDryLandClearNoCacheWrite(seed, cx, cz, 24.0, Double.NaN)) return null;
            double rad = 5.2 + 2.4 * BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0x4097E2L);
            int[] rim = sampleRimElevationNoCacheWrite(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 66 || rim[0] > 148 || rim[1] - rim[0] > 4) return null;
            double h = 3.5 + 3.2 * BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0x4097E3L);
            double angle = BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0x4097E4L) * Math.PI * 2.0;
            return new Site(cx, cz, rad, h, 1.35, angle, rim[0], -1, rim[0]);
        };
    }

    private static BiomeMicroLandforms.SiteFactory kettleFactoryNoCacheWrite(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.24) return null;
            double t = MacroClimate.temperature(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            if (t < -4.0 || t > 8.0 || p < 0.25) return null;
            if (!isDryLandClearNoCacheWrite(seed, cx, cz, 22.0, Double.NaN)) return null;
            double rad = 3.8 + 2.2 * BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0x9E7711L);
            int[] rim = sampleRimElevationNoCacheWrite(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 64 || rim[0] > 128 || rim[1] - rim[0] > 2) return null;
            int waterY = rim[0] - 1;
            int bedY = Math.max(59, waterY - 3);
            return new Site(cx, cz, rad, 3.0, 1.0, 0.0, rim[0], waterY, bedY);
        };
    }

    private static BiomeMicroLandforms.SiteFactory rocheFactoryNoCacheWrite(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.22) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.BASEMENT] < 0.35 || g[Geology.VOLC] >= 0.30) return null;
            double t = MacroClimate.temperature(cx, cz);
            if (t < -4.0 || t > 8.0) return null;
            if (!isDryLandClearNoCacheWrite(seed, cx, cz, 22.0, Double.NaN)) return null;
            int[] rim = sampleRimElevationNoCacheWrite(cx, cz, 7.0);
            if (rim[0] < 62 || rim[0] > 128 || rim[1] - rim[0] > 3) return null;
            if (rim[0] < 64 && MacroHydro.openSeaFade(cx, cz) >= 0.05) return null;
            double len = 6.5 + 2.5 * BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0x40C4E2L);
            double h = 2.6 + 1.4 * BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0x40C4E3L);
            double angle = BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0x40C4E4L) * Math.PI * 2.0;
            return new Site(cx, cz, len, h, 0.55, angle, rim[0], -1, rim[0]);
        };
    }

    private static BiomeMicroLandforms.SiteFactory cenoteFactoryNoCacheWrite(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.30) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.CARBONATE] < 0.40 || g[Geology.VOLC] >= 0.25) return null;
            double t = MacroClimate.temperature(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            if (t < 18.0 || p < 0.50) return null;
            if (!isDryLandClearNoCacheWrite(seed, cx, cz, 28.0, Double.NaN)) return null;
            double rad = 6.2 + 2.8 * BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0xCE9071L);
            int[] rim = sampleRimElevationNoCacheWrite(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 72 || rim[0] > 140 || rim[1] - rim[0] > 4) return null;
            int waterY = rim[0] - 3;
            int depth = 10 + (int) (4 * BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0xCE9072L));
            int bedY = Math.max(58, rim[0] - depth);
            if (waterY <= bedY + 2) return null;
            double angle = BiomeMicroLandforms.hash01(seed, (int) cx, (int) cz, 0xCE9073L) * Math.PI * 2.0;
            return new Site(cx, cz, rad, depth, 1.0, angle, rim[0], waterY, bedY);
        };
    }

    private BlockState applyNearMicroLandforms(
            ClimateZone zone, int wx, int wz, int minY, int maxY,
            List<Site> bogPools, List<Site> kopjes, List<Site> kettles, List<Site> roches, List<Site> cenotes,
            int[] stateOut, BlockState[] sideRockOut, int[] topThickOut) {
        int solidTop = stateOut[0];
        BlockState overrideBlock = null;

        // 1) 北方酸沼真实浅水潭与包封泥炭护堤
        if (bogPools != null && solidTop >= 61) {
            Site insidePool = null;
            double insideRawD = 0.0;
            boolean nearRim = false;
            int rimWaterMax = Integer.MIN_VALUE;
            for (int i = 0; i < bogPools.size(); i++) {
                Site pool = bogPools.get(i);
                double pad = pool.r * 1.25 + 3.5;
                if (Math.abs(wx - pool.cx) > pad || Math.abs(wz - pool.cz) > pad) continue;
                double d = BiomeMicroLandforms.bogPoolDist(seed, pool, wx, wz);
                if (d <= pool.r) {
                    if (insidePool == null || d < insideRawD) {
                        insideRawD = d;
                        insidePool = pool;
                    }
                } else if (d <= pool.r + 2.6) {
                    nearRim = true;
                    if (pool.waterY > rimWaterMax) rimWaterMax = pool.waterY;
                }
            }
            if (insidePool != null || nearRim) {
                boolean allowCarve = zone == ClimateZone.BOREAL_BOG && solidTop >= 62 && solidTop <= 104
                    && Drainage.creekSignedEdgeDistance(wx, wz) > 2.5
                    && MacroHydro.riverEdgeDistance(wx, wz) > 4.0;
                if (insidePool != null) {
                    boolean crossConflict = false;
                    int maxConflictWaterY = insidePool.waterY;
                    for (int i = 0; i < bogPools.size(); i++) {
                        Site other = bogPools.get(i);
                        if (other != insidePool && other.waterY != insidePool.waterY) {
                            double opad = other.r * 1.25 + 3.5;
                            if (Math.abs(wx - other.cx) <= opad && Math.abs(wz - other.cz) <= opad
                                    && BiomeMicroLandforms.bogPoolDist(seed, other, wx, wz) <= other.r + 2.8) {
                                crossConflict = true;
                                if (other.waterY > maxConflictWaterY) maxConflictWaterY = other.waterY;
                            }
                        }
                    }
                    boolean tussock = insidePool.r >= 6.0 && insideRawD < insidePool.r - 1.5
                        && Relief.fbmPublic(seed ^ 0xB06955L, wx, wz, 7.5, 2, 0.5) > 0.56;
                    if (allowCarve && !crossConflict && !tussock) {
                        stateOut[0] = Math.max(minY, insidePool.bedY);
                        stateOut[1] = Math.min(maxY - 2, insidePool.waterY);
                        double bedN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06F10L, wx, wz, 12.0, 2, 0.5);
                        return (bedN < 0.58 ? Blocks.MUD : WegenerContentBridge.peatBlock()).defaultBlockState();
                    }
                    int sealTop = Math.min(maxY - 2, Math.max(solidTop, maxConflictWaterY + 1));
                    solidTop = sealTop;
                    stateOut[0] = solidTop;
                    double bN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06924L, wx, wz, 11.0, 2, 0.5);
                    overrideBlock = (allowCarve && tussock)
                        ? (bN < 0.55 ? Blocks.MOSS_BLOCK : (bN < 0.85 ? WegenerContentBridge.peatBlock() : Blocks.GRASS_BLOCK)).defaultBlockState()
                        : (bN < 0.55 ? WegenerContentBridge.peatBlock() : Blocks.MUD).defaultBlockState();
                } else {
                    int sealTop = Math.min(maxY - 2, Math.max(solidTop, rimWaterMax + 1));
                    solidTop = sealTop;
                    stateOut[0] = solidTop;
                    double rN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06923L, wx, wz, 13.0, 2, 0.5);
                    overrideBlock = (rN < 0.52 ? WegenerContentBridge.peatBlock() : (rN < 0.80 ? Blocks.MOSS_BLOCK : Blocks.MUD)).defaultBlockState();
                }
            }
        }

        // 2) 花岗岩岛山 / 风化岩突（kopje）
        if (kopjes != null && solidTop >= 64) {
            Site site = null;
            double dNorm = Double.MAX_VALUE;
            double noisePerturb = Double.NaN;
            for (int i = 0; i < kopjes.size(); i++) {
                Site cand = kopjes.get(i);
                double pad = cand.r * 1.75 + 1.0;
                if (Math.abs(wx - cand.cx) > pad || Math.abs(wz - cand.cz) > pad) continue;
                if (Double.isNaN(noisePerturb)) {
                    noisePerturb = 0.14 * Relief.fbmPublic(seed ^ 0x4097F1L, wx, wz, 8.0, 2, 0.5);
                }
                double cosA = Math.cos(cand.angle), sinA = Math.sin(cand.angle);
                double dx = wx - cand.cx, dz = wz - cand.cz;
                double u = (dx * cosA + dz * sinA) / (cand.r * 1.15);
                double v = (-dx * sinA + dz * cosA) / (cand.r * 0.88);
                double dn = Math.hypot(u, v) + noisePerturb;
                if (dn <= 1.32 && dn < dNorm) {
                    dNorm = dn;
                    site = cand;
                }
            }
            if (site != null) {
                if (dNorm <= 1.0) {
                    double profile = Math.pow(Math.max(0.0, 1.0 - dNorm * dNorm), 0.72);
                    int targetY = Math.min(maxY - 2, Math.min(site.baseY + (int) Math.round(site.height * profile), solidTop + 8));
                    if (targetY > solidTop) {
                        int lift = targetY - solidTop;
                        solidTop = targetY;
                        stateOut[0] = solidTop;
                        double jn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4097F2L, wx + targetY * 0.25, wz - targetY * 0.25, 11.0, 2, 0.5);
                        BlockState rock = (jn < 0.45 ? Blocks.GRANITE : (jn < 0.78 ? Blocks.STONE : Blocks.ANDESITE)).defaultBlockState();
                        BlockState topSt = (dNorm > 0.78 && Relief.fbmPublic(seed ^ 0x4097F3L, wx, wz, 8.5, 2, 0.5) > 0.15)
                            ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                            : rock;
                        sideRockOut[0] = rock;
                        topThickOut[0] = Math.max(1, lift + 1);
                        overrideBlock = topSt;
                    }
                } else {
                    double roll = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4097F4L, wx, wz, 9.5, 2, 0.5);
                    overrideBlock = (roll < 0.48 ? Blocks.COARSE_DIRT : Blocks.MOSSY_COBBLESTONE).defaultBlockState();
                }
            }
        }

        // 3) 第四纪冰蚀壶穴湖（kettle_lake）与羊背石（roche_moutonnee）
        boolean hitKettle = false;
        if (kettles != null) {
            Site kettle = null;
            double d = 0.0, bestKNorm = Double.MAX_VALUE;
            for (int i = 0; i < kettles.size(); i++) {
                Site cand = kettles.get(i);
                double pad = cand.r * 1.25 + 2.5;
                if (Math.abs(wx - cand.cx) > pad || Math.abs(wz - cand.cz) > pad) continue;
                double dc = BiomeMicroLandforms.warpedDist(seed ^ 0x9E7722L, wx - cand.cx, wz - cand.cz, 0.16);
                if (dc <= cand.r + 1.6) {
                    double q = dc / cand.r;
                    if (q < bestKNorm) { bestKNorm = q; d = dc; kettle = cand; }
                }
            }
            if (kettle != null) {
                if (d <= kettle.r) {
                    if (solidTop >= 63) {
                        int bY = (int) Math.round(kettle.bedY + 1.6 * (d / kettle.r) * (d / kettle.r));
                        bY = Math.min(bY, kettle.waterY - 1);
                        stateOut[0] = Math.max(minY, bY);
                        stateOut[1] = Math.min(maxY - 2, kettle.waterY);
                        sideRockOut[0] = null;
                        topThickOut[0] = 1;
                        double bedN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06F10L, wx, wz, 12.0, 2, 0.5);
                        return (bedN < 0.58 ? Blocks.MUD : Blocks.CLAY).defaultBlockState();
                    }
                } else if (solidTop >= kettle.bedY - 2) {
                    hitKettle = true;
                    solidTop = Math.min(maxY - 2, Math.max(solidTop, kettle.waterY + 1));
                    stateOut[0] = solidTop;
                    double kRim = Relief.fbmPublic(seed ^ 0x9E7731L, wx, wz, 9.0, 2, 0.5);
                    sideRockOut[0] = Blocks.CLAY.defaultBlockState();
                    topThickOut[0] = 1;
                    overrideBlock = (kRim < 0.0 ? Blocks.GRAVEL : Blocks.MUD).defaultBlockState();
                }
            }
        }
        if (!hitKettle && roches != null && solidTop >= 62) {
            Site roche = null;
            double bestLatEnv = 0.0, bestLongEnv = 0.0;
            double bestQ2 = Double.MAX_VALUE;
            for (int i = 0; i < roches.size(); i++) {
                Site cand = roches.get(i);
                double pad = cand.r * 1.15 + 1.0;
                if (Math.abs(wx - cand.cx) > pad || Math.abs(wz - cand.cz) > pad) continue;
                double cosA = Math.cos(cand.angle), sinA = Math.sin(cand.angle);
                double dx = wx - cand.cx, dz = wz - cand.cz;
                double u = (dx * cosA + dz * sinA) / cand.r;
                double v = (-dx * sinA + dz * cosA) / (cand.r * cand.aspect);
                if (Math.abs(u) <= 1.0 && Math.abs(v) <= 1.0) {
                    double q2 = u * u + v * v;
                    if (q2 < bestQ2) {
                        bestQ2 = q2;
                        roche = cand;
                        bestLatEnv = Math.max(0.0, 1.0 - v * v);
                        bestLongEnv = u < 0.25
                            ? Math.max(0.0, Math.cos(((u - 0.25) / 1.25) * (Math.PI * 0.5)))
                            : Math.max(0.0, 1.0 - Math.pow((u - 0.25) / 0.75, 1.6));
                    }
                }
            }
            if (roche != null) {
                int lift = (int) Math.round(roche.height * bestLatEnv * bestLongEnv);
                int targetY = Math.min(maxY - 2, Math.min(roche.baseY + lift, solidTop + 5));
                if (targetY > solidTop) {
                    int rise = targetY - solidTop;
                    solidTop = targetY;
                    stateOut[0] = solidTop;
                    double rn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x40C4F1L, wx + targetY * 0.35, wz - targetY * 0.35, 9.5, 2, 0.5);
                    BlockState rock = (rn < 0.48 ? Blocks.STONE : (rn < 0.80 ? Blocks.ANDESITE : Blocks.DIORITE)).defaultBlockState();
                    sideRockOut[0] = rock;
                    topThickOut[0] = Math.max(1, rise + 1);
                    overrideBlock = rock;
                } else if (bestLatEnv * bestLongEnv > 0.05 && Relief.fbmPublic(seed ^ 0x40C4F2L, wx, wz, 10.0, 2, 0.5) > 0.08) {
                    overrideBlock = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                }
            }
        }

        // 4) 热带喀斯特天然井 / 天坑（cenote）
        if (cenotes != null) {
            Site site = null;
            double d = 0.0, bestNorm = Double.MAX_VALUE;
            for (int i = 0; i < cenotes.size(); i++) {
                Site cand = cenotes.get(i);
                double pad = cand.r * 1.25 + 4.0;
                if (Math.abs(wx - cand.cx) > pad || Math.abs(wz - cand.cz) > pad) continue;
                double dc = BiomeMicroLandforms.warpedDist(seed ^ 0xCE9080L, wx - cand.cx, wz - cand.cz, 0.20);
                if (dc <= cand.r + 3.0) {
                    double q = dc / cand.r;
                    if (q < bestNorm) { bestNorm = q; d = dc; site = cand; }
                }
            }
            if (site != null) {
                if (d <= site.r) {
                    if (solidTop >= site.bedY) {
                        int localBed = (int) Math.round(site.bedY + 2.0 * (d / site.r) * (d / site.r));
                        localBed = Math.min(localBed, site.waterY - 2);
                        stateOut[0] = Math.max(minY, localBed);
                        stateOut[1] = Math.min(maxY - 2, site.waterY);
                        sideRockOut[0] = null;
                        topThickOut[0] = 1;
                        double ln = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCE9081L, wx + localBed * 0.3, wz - localBed * 0.3, 9.0, 2, 0.5);
                        return (ln < 0.55 ? Blocks.CALCITE : (ln < 0.85 ? Blocks.STONE : Blocks.DRIPSTONE_BLOCK)).defaultBlockState();
                    }
                } else {
                    int sealTop = Math.min(maxY - 2, Math.max(solidTop, site.waterY + 1));
                    int wallRise = sealTop - solidTop;
                    solidTop = sealTop;
                    stateOut[0] = solidTop;
                    if (d <= site.r + 1.8 || wallRise > 0) {
                        double rRoll = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCE9082L, wx, wz, 9.0, 2, 0.5);
                        sideRockOut[0] = Blocks.CALCITE.defaultBlockState();
                        topThickOut[0] = Math.max(1, wallRise + 1);
                        overrideBlock = (rRoll < 0.48 ? Blocks.CALCITE : (rRoll < 0.78 ? Blocks.MOSSY_COBBLESTONE : Blocks.MOSS_BLOCK)).defaultBlockState();
                    }
                }
            }
        }

        return overrideBlock;
    }
}
