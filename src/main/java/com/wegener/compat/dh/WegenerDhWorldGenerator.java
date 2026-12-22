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
import com.wegener.block.WegenerBlocks;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.CoastalDynamics;
import com.wegener.erosion.MacroErosion;
import com.wegener.erosion.OceanLandforms;
import com.wegener.erosion.PiedmontSprings;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.BlueIcePlanner;
import com.wegener.worldgen.FrozenOceanPlanner;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WaterFill;
import com.wegener.worldgen.WegenerBiomeSource;
import com.wegener.worldgen.WegenerChunkGenerator;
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

        double[][] fhGrid = new double[width + 2][width + 2];
        int[][] solidGrid = new int[width + 2][width + 2];
        for (int rz = -1; rz <= width; rz++) {
            if (closed) return false;
            int wz = minBlockZ + rz * step + halfStep;
            for (int rx = -1; rx <= width; rx++) {
                int wx = minBlockX + rx * step + halfStep;
                double fh = coarseLod ? MacroErosion.coarseLodHeight(wx, wz) : MacroErosion.finalHeight(wx, wz);
                fhGrid[rz + 1][rx + 1] = fh;
                solidGrid[rz + 1][rx + 1] = Math.max(minY, Math.min(maxY - 2, (int) Math.ceil(fh) - 1));
            }
        }

        double tileMidX = minBlockX + (width * step) * 0.5;
        double tileMidZ = minBlockZ + (width * step) * 0.5;
        double tileHalfDiag = (width * step) * 0.72;
        boolean tileHasVolcano = false;
        boolean tileHasActiveVolcano = false;
        for (double[] vo : MacroTerrain.volcanoCandidates(tileMidX, tileMidZ)) {
            double dist = Math.hypot(tileMidX - vo[0], tileMidZ - vo[1]);
            if (dist <= 1.35 * vo[2] + tileHalfDiag) {
                tileHasVolcano = true;
                if (vo[4] <= 0.5 && vo[7] != 2) tileHasActiveVolcano = true;
            }
        }
        // 大尺度 LOD（跨逾千格 tileMid 超出 1000 格候选单元）兜底保守放开
        if (width * step > 512) {
            tileHasVolcano = true;
            tileHasActiveVolcano = true;
        }

        BlockState airSt = Blocks.AIR.defaultBlockState();
        BlockState waterSt = Blocks.WATER.defaultBlockState();
        BlockState lavaSt = Blocks.LAVA.defaultBlockState();
        BlockState stoneSt = Blocks.STONE.defaultBlockState();
        BlockState iceCapSt = Blocks.ICE.defaultBlockState();
        List<DhApiTerrainDataPoint> pts = new ArrayList<>(8);

        for (int rz = 0; rz < width; rz++) {
            if (closed) return false;
            int wz = minBlockZ + rz * step + halfStep;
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
                double ridgeLod = fh - 0.25 * (hL + hR + hU + hD);
                int xmS = solidGrid[gzIdx][gxIdx - 1];
                int xpS = solidGrid[gzIdx][gxIdx + 1];
                int zmS = solidGrid[gzIdx - 1][gxIdx];
                int zpS = solidGrid[gzIdx + 1][gxIdx];
                int minNbSolid = Math.min(Math.min(xmS, xpS), Math.min(zmS, zpS));
                int exposedDrop = Math.max(0, solidTop - minNbSolid);

                ClimateZone zone = coarseLod ? MacroClimate.classifyCoarse(wx, wz, fh) : MacroClimate.classify(wx, wz, fh);
                Holder<Biome> biomeHolder = biomeSource != null ? biomeSource.holderForZone(zone)
                    : serverLevel.getUncachedNoiseBiome(wx >> 2, solidTop >> 2, wz >> 2);
                IDhApiBiomeWrapper bWrap = biomeWrap(biomeHolder);

                int wTop = coarseLod
                    ? WaterFill.topCoarseForBed(wx, wz, fh, tileHasVolcano)
                    : WaterFill.topForBed(wx, wz, fh, tileHasVolcano);
                boolean isLavaFluid = false;
                if (tileHasVolcano && wTop == WaterFill.NONE) {
                    int lt = coarseLod
                        ? WaterFill.lavaTopCoarseForBed(wx, wz, fh)
                        : WaterFill.lavaTopForBed(wx, wz, fh);
                    if (lt != WaterFill.NONE) {
                        wTop = lt;
                        isLavaFluid = true;
                    }
                }
                int baseWaterTop = (wTop == WaterFill.NONE && solidTop < 62)
                    ? WaterFill.columnSeaOrInlandTop(wx, wz, fh, 63)
                    : WaterFill.NONE;
                boolean isSea = (baseWaterTop == 62 && !MacroHydro.inlandSea(wx, wz));
                int fluidTop = wTop != WaterFill.NONE
                    ? Math.min(maxY - 2, wTop)
                    : (baseWaterTop != WaterFill.NONE ? Math.min(maxY - 2, baseWaterTop) : Integer.MIN_VALUE);

                int[] iceCol = null;
                if (isSea && fluidTop == 62) {
                    iceCol = FrozenOceanPlanner.sampleColumnIceLayersForLod(seed, wx, wz, solidTop);
                }

                // 活火山坡面向外流出的熔岩通道与冷却玄武岩堤
                double[] lavaFlow = (tileHasActiveVolcano && fluidTop == Integer.MIN_VALUE && solidTop >= 65)
                    ? VolcanicLavaFlows.sample(seed, wx, wz) : null;

                // 北方酸沼密集水潭在远景的浅水马赛克体现（大泽湿地已改由真实 GreatMarshes 浅湖与分汊水道统一灌水）
                if (zone == ClimateZone.BOREAL_BOG && fluidTop == Integer.MIN_VALUE
                        && solidTop >= 63 && solidTop <= 103 && slope < 0.25) {
                    double bogN = Relief.fbmPublic(seed ^ 0xB06D4L, wx, wz, 18.0, 2, 0.5);
                    if (bogN > 0.36) {
                        fluidTop = solidTop;
                        solidTop = Math.max(minY, solidTop - 1);
                    }
                }

                boolean wantDryPlaya = fluidTop == Integer.MIN_VALUE && (solidTop >= 64 || solidTop < 62);
                boolean wantWetBrine = fluidTop > solidTop && !isLavaFluid && !isSea && solidTop >= 62
                    && MacroClimate.precipitation(wx, wz) < 0.24;
                double[] playa = (wantDryPlaya || wantWetBrine)
                    ? MacroErosion.saltPlayaInfoForBed(wx, wz, fh, coarseLod) : null;

                BlockState[] sideRockOut = new BlockState[1];
                int[] topThickOut = {1};
                BlockState topBlock = pickSurfaceBlock(
                    zone, wx, wz, solidTop, slope, ridgeLod, exposedDrop, step,
                    fluidTop != Integer.MIN_VALUE, lavaFlow, playa, sideRockOut, topThickOut);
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
                    int[] can = pickCanopy(zone, wx, wz, solidTop);
                    if (can != null) {
                        canopyTop = Math.min(maxY - 1, solidTop + can[0]);
                        leafSt = leafState(can[1]);
                    }
                }

                pts.clear();
                int[] curTop = {maxY};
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
                        boolean freezeSurface = !isLavaFluid && !isSea
                            && zone != ClimateZone.GEOTHERMAL_CALDERA
                            && (playa == null || playa[1] <= 0.5)
                            && MacroClimate.temperatureAtHeight(wx, wz, fluidTop) < (fluidTop >= 63 ? -1.5 : -4.0);
                        if (freezeSurface) {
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

    private static double sstep01(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    private BlockState pickCliffRockBlock(int x, int y, int z, boolean highDark, boolean coreRock) {
        double[] g = Geology.at(x, z);
        if (g[Geology.VOLC] >= 0.35) {
            if (highDark) {
                double m = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xA19B2L, x + 0.2 * y, z - 0.2 * y, 42.0, 2, 0.5);
                return (m < 0.35 ? Blocks.BLACKSTONE : (m < 0.78 ? Blocks.BASALT : Blocks.TUFF)).defaultBlockState();
            }
            return Blocks.BASALT.defaultBlockState();
        }
        if (g[Geology.CARBONATE] >= 0.35) {
            int layer = Geology.strataBand(x, z, y);
            return (layer == 0 ? Blocks.CALCITE
                : (layer == 1 ? Blocks.ANDESITE
                    : (layer == 2 ? Blocks.DIORITE : Blocks.STONE))).defaultBlockState();
        }
        if (g[Geology.SED] >= 0.45 && g[Geology.FOLDBELT] < 0.30 && g[Geology.SUTURE] < 0.30) {
            int sBand = Geology.strataBand(x, z, y);
            boolean aridSed = g[Geology.ARID] >= 0.55;
            return (sBand == 0 ? (aridSed ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE)
                : sBand == 2 ? Blocks.TUFF : Blocks.STONE).defaultBlockState();
        }
        return WegenerChunkGenerator.basementRockState(
            WaterFill.basementCliffRockId(seed, x, y, z, false, coreRock));
    }

    private BlockState pickSurfaceBlock(ClimateZone zone, int x, int z, int y0, double slope,
                                        double ridgeLod, int exposedDrop, int step,
                                        boolean underFluid, double[] lavaFlow, double[] playa,
                                        BlockState[] sideRockOut, int[] topThickOut) {
        if (lavaFlow != null) {
            int kind = (int) lavaFlow[0];
            if (kind == VolcanicLavaFlows.KIND_GLOW_CRUST) return Blocks.MAGMA_BLOCK.defaultBlockState();
            if (kind == VolcanicLavaFlows.KIND_BASALT_LEVEE) return Blocks.BASALT.defaultBlockState();
        }
        if (underFluid) {
            if (y0 < 62) {
                double[] bh = MacroErosion.blueHoleInfo(x, z);
                if (bh != null) {
                    int bz = (int) bh[0];
                    if (bz == 1) return Blocks.MUD.defaultBlockState();
                    if (bz == 2) return Blocks.CALCITE.defaultBlockState();
                    return Blocks.SAND.defaultBlockState();
                }
                double[] gi = MacroErosion.guyotInfo(x, z);
                if (gi != null) {
                    return ((int) gi[0] == 1 ? Blocks.CALCITE : Blocks.BASALT).defaultBlockState();
                }
                double[] cs = MacroErosion.coldSeepInfo(x, z);
                if (cs != null) {
                    int cz = (int) cs[0];
                    if (cz == 1) return Blocks.BLACK_CONCRETE.defaultBlockState();
                    if (cz == 2) return Blocks.CALCITE.defaultBlockState();
                    return Blocks.TUFF.defaultBlockState();
                }
                if (y0 >= 57 && CoastalDynamics.lagoonWeightCoarse(x, z) > 0.30) {
                    double ln = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x1A605L, x, z, 18.0, 2, 0.5);
                    return (ln < 0.58 ? Blocks.MUD : Blocks.CLAY).defaultBlockState();
                }
                if (y0 >= 44 && CoastalDynamics.sedimentPlumeWeight(x, z) > 0.40) {
                    double pn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x9103EL, x, z, 20.0, 2, 0.5);
                    return (pn < 0.62 ? Blocks.MUD : Blocks.CLAY).defaultBlockState();
                }
            }
            double bn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xBED1L, x, z, 20.0, 2, 0.5);
            if (zone == ClimateZone.HYDROTHERMAL_RIDGE_OCEAN) {
                return (bn < 0.36 ? Blocks.BASALT : (bn < 0.72 ? Blocks.TUFF : Blocks.DEEPSLATE)).defaultBlockState();
            }
            if (zone == ClimateZone.ABYSSAL_TRENCH_OCEAN) {
                return (bn < 0.55 ? Blocks.DEEPSLATE : (bn < 0.80 ? Blocks.MUD : Blocks.CLAY)).defaultBlockState();
            }
            if (zone == ClimateZone.KELP_FOREST_OCEAN) {
                if (OceanLandforms.isKelpReefPatch(seed, x, z)) {
                    return (bn < 0.45 ? Blocks.MOSSY_COBBLESTONE : Blocks.ANDESITE).defaultBlockState();
                }
                return (bn < 0.42 ? Blocks.GRAVEL : (bn < 0.78 ? Blocks.SAND : Blocks.ANDESITE)).defaultBlockState();
            }
            return (bn < 0.44 ? Blocks.SAND : (bn < 0.86 ? Blocks.GRAVEL : Blocks.CLAY)).defaultBlockState();
        }
        if (zone == ClimateZone.ACTIVE_VOLCANO) {
            double rn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xA0C1L, x, z, 18.0, 2, 0.5);
            return (rn > 0.72 ? Blocks.MAGMA_BLOCK : (rn > 0.32 ? Blocks.BASALT : Blocks.BLACKSTONE)).defaultBlockState();
        }
        if (zone == ClimateZone.EXTINCT_VOLCANO) {
            double vn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xE17C1L, x, z, 20.0, 2, 0.5);
            if (slope >= 0.72) {
                BlockState rock = (vn > 0.58 ? Blocks.TUFF : Blocks.ANDESITE).defaultBlockState();
                sideRockOut[0] = rock;
                topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                return rock;
            }
            double tempLoc = MacroClimate.temperatureAtHeight(x, z, y0);
            if (MacroClimate.isAboveSnowLine(x, z, y0)) {
                return Blocks.SNOW_BLOCK.defaultBlockState();
            }
            return (vn > 0.72 ? Blocks.PODZOL : (vn < 0.22 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK)).defaultBlockState();
        }
        if (zone == ClimateZone.VOLCANIC_ISLAND) {
            double vn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xA151L, x, z, 18.0, 2, 0.5);
            if (y0 <= 66) {
                return (vn >= 0.5 ? Blocks.BASALT : Blocks.GRAVEL).defaultBlockState();
            }
            if (slope >= 0.72) {
                BlockState rock = (vn > 0.52 ? Blocks.BASALT : Blocks.ANDESITE).defaultBlockState();
                sideRockOut[0] = rock;
                topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                return rock;
            }
            return (vn > 0.68 ? Blocks.MOSS_BLOCK : (vn < 0.20 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK)).defaultBlockState();
        }
        if (zone == ClimateZone.GEOTHERMAL_CALDERA) {
            if (slope >= 0.65) {
                int band = Geology.strataBand(x, z, y0);
                BlockState rock = (band == 0 ? Blocks.ORANGE_TERRACOTTA
                    : band == 1 ? Blocks.YELLOW_TERRACOTTA
                    : band == 2 ? Blocks.TERRACOTTA
                    : Blocks.CALCITE).defaultBlockState();
                sideRockOut[0] = rock;
                topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                return rock;
            }
            double[] ca = MacroTerrain.calderaAt(x, z);
            double[] tOut = new double[12];
            if (com.wegener.terrain.Geothermal.evalTerraceColumn(seed, x, z, ca, tOut)) {
                return tOut[2] > 0.5
                    ? Blocks.CALCITE.defaultBlockState()
                    : (tOut[0] >= 1.0 ? Blocks.LIGHT_GRAY_TERRACOTTA : Blocks.TUFF).defaultBlockState();
            }
            double gn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x6E07L, x, z, 24.0, 2, 0.5);
            return (gn < 0.24 ? Blocks.CALCITE : (gn < 0.58 ? Blocks.PODZOL : Blocks.GRASS_BLOCK)).defaultBlockState();
        }
        double[] riftTrOut = new double[12];
        if (!underFluid && com.wegener.terrain.Geothermal.evalTerraceColumn(seed, x, z, null, riftTrOut)) {
            return Blocks.CALCITE.defaultBlockState();
        }
        double[] lctx = MacroHydro.lakeShoreContext(x, z, y0 + 0.5);
        if (!underFluid && lctx != null && lctx[3] > 0.5
                && y0 >= lctx[0] && y0 <= Math.min(lctx[1], lctx[0] + 9.5)) {
            double above = y0 - lctx[0];
            double ring = (above % 2.8) / 2.8 + 0.16 * Relief.fbmPublic(seed ^ 0x5A17E0L, x, z, 14.0, 2, 0.5);
            return (ring < 0.30 ? Blocks.CALCITE
                : ring < 0.58 ? Blocks.WHITE_TERRACOTTA
                : ring < 0.80 ? Blocks.SAND
                : Blocks.PACKED_MUD).defaultBlockState();
        }
        double[] ldi = MacroErosion.lacustrineDeltaInfo(x, z);
        if (!underFluid && ldi != null && ldi[0] < 1.05
                && y0 >= (int) Math.floor(ldi[1]) - 1 && y0 <= (int) Math.ceil(ldi[1]) + 2) {
            return (ldi[3] < 0.45 ? Blocks.SAND : Blocks.MUD).defaultBlockState();
        }
        double[] pi = MacroErosion.glacialPiedmontInfo(x, z);
        if (!underFluid && pi != null && pi[1] > 0.28) {
            double tn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x91ED1L, x, z, 16.0, 2, 0.5);
            return (tn < 0.34 ? Blocks.GRAVEL
                : tn < 0.68 ? Blocks.ANDESITE
                : Blocks.TUFF).defaultBlockState();
        }
        double[] psi = MacroErosion.piedmontSpringInfo(x, z);
        if (!underFluid && psi != null && psi[3] > 0.20) {
            double sn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x594E51L, x, z, 12.0, 2, 0.5);
            if ((int) psi[0] == PiedmontSprings.KIND_FAN_TOE) {
                return (sn < 0.68 ? Blocks.GRASS_BLOCK : Blocks.MOSS_BLOCK).defaultBlockState();
            }
            return (sn < 0.45 ? Blocks.CALCITE : Blocks.MOSS_BLOCK).defaultBlockState();
        }
        if (y0 >= 64 || y0 < 62) {
            if (playa != null && playa[0] > 0.35) {
                return (playa[2] < 0.72 ? Blocks.CALCITE : Blocks.WHITE_TERRACOTTA).defaultBlockState();
            }
            double[] ti = Relief.tablelandInfo(x, z);
            if (ti != null && ti[0] > 0.15) {
                double td = ti[1], thw = ti[2], tarid = ti[3], ttemp = ti[5], tprecip = ti[6];
                boolean aridMesa = tarid >= 0.52;
                boolean tepui = !aridMesa && ttemp >= 16.0 && tprecip >= 0.52;
                if (td >= -thw - 1.5 && td <= 2.5) {
                    int band = Geology.strataBand(x, z, y0);
                    double hard = Geology.strataHardness(x, z, y0);
                    BlockState rock;
                    if (aridMesa) {
                        rock = (switch (band) {
                            case 0 -> Blocks.SMOOTH_SANDSTONE;
                            case 1 -> Blocks.SANDSTONE;
                            case 3 -> hard > 0.72 ? Blocks.SMOOTH_RED_SANDSTONE : Blocks.ORANGE_TERRACOTTA;
                            default -> hard < 0.22 ? Blocks.BROWN_TERRACOTTA : Blocks.TERRACOTTA;
                        }).defaultBlockState();
                    } else if (tepui) {
                        rock = (band == 0 ? Blocks.SMOOTH_SANDSTONE
                            : (band == 1 || band == 3) ? Blocks.SANDSTONE
                            : Blocks.STONE).defaultBlockState();
                    } else {
                        rock = (band == 0 ? Blocks.CALCITE
                            : band == 3 ? Blocks.ANDESITE
                            : band == 2 ? Blocks.TUFF
                            : Blocks.STONE).defaultBlockState();
                    }
                    sideRockOut[0] = rock;
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                    return rock;
                }
                if (td > 2.5) {
                    double rh = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCA90C1L, x, z, 20.0, 2, 0.5);
                    if (exposedDrop >= 2) {
                        int drape = Math.max(1, Math.min(exposedDrop, Math.max(3, step)));
                        topThickOut[0] = drape;
                        sideRockOut[0] = (aridMesa ? Blocks.TERRACOTTA : (tepui ? Blocks.SANDSTONE : Blocks.CALCITE)).defaultBlockState();
                    }
                    if (aridMesa) {
                        return (rh < 0.32 ? Blocks.SMOOTH_SANDSTONE
                            : rh < 0.62 ? Blocks.SANDSTONE
                            : rh < 0.86 ? Blocks.TERRACOTTA
                            : Blocks.RED_SAND).defaultBlockState();
                    }
                    if (tepui) {
                        return (rh < 0.30 ? Blocks.SMOOTH_SANDSTONE
                            : rh < 0.54 ? Blocks.SANDSTONE
                            : rh < 0.86 ? Blocks.MOSS_BLOCK
                            : Blocks.PODZOL).defaultBlockState();
                    }
                    if (td < 7.0) {
                        return (rh < 0.50 ? Blocks.STONE : (rh < 0.80 ? Blocks.CALCITE : Blocks.GRAVEL)).defaultBlockState();
                    }
                    return (rh < 0.58 ? Blocks.GRASS_BLOCK : Blocks.MOSS_BLOCK).defaultBlockState();
                }
            }
            boolean isTundra = zone == ClimateZone.TUNDRA
                || zone == ClimateZone.FOREST_TUNDRA
                || zone == ClimateZone.PERIGLACIAL_BARRENS;
            boolean treelessSnowZone = zone == ClimateZone.SNOWY_SLOPES
                || zone == ClimateZone.JAGGED_PEAKS
                || zone == ClimateZone.FROZEN_PEAKS
                || zone == ClimateZone.STONY_PEAKS
                || zone == ClimateZone.SNOWY_PLAINS
                || zone == ClimateZone.ICE_SPIKES
                || zone == ClimateZone.SNOWY_BEACH;
            double pLoc = MacroClimate.precipitation(x, z);
            double tempLoc = MacroClimate.temperatureAtHeight(x, z, y0);
            double ridgeNorm = ridgeLod / Math.max(1.0, step * 0.5);

            // 高山冰川与冰斗（冰碛石 / 冰斗干冰舌 / 槽谷冰川冰面）
            if (y0 >= 148 && tempLoc <= -3.5 && !MacroTerrain.inActiveVolcanoCore(x, z, 32.0)) {
                double[] ci = MacroErosion.glacialCirqueInfo(x, z);
                if (ci != null && ci[1] > 0.25) {
                    double tMor = 0.5 + 0.34 * Relief.fbmPublic(seed ^ 0x61A31L, x, z, 20.0, 2, 0.5);
                    return (tMor < 0.30 ? Blocks.STONE : tMor < 0.60 ? Blocks.ANDESITE : tMor < 0.82 ? Blocks.TUFF : Blocks.GRAVEL).defaultBlockState();
                }
                boolean inCirqueGlacier = ci != null && ci[0] < 0.90 && ci[1] <= 0.25 && slope < 1.15;
                boolean inValleyGlacier = ci == null && tempLoc < -4.0 && pLoc >= 0.23 && slope < 0.90
                    && ridgeNorm < 0.05 && com.wegener.erosion.MountainFastScape.macroIceFluxAt(x, z) >= 16.0;
                if (inCirqueGlacier || inValleyGlacier) {
                    double firn = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x61A36L, x, z, 26.0, 2, 0.5);
                    if (inCirqueGlacier && ci[0] < 0.58 && firn < 0.36) return Blocks.BLUE_ICE.defaultBlockState();
                    if (firn < 0.62) return Blocks.PACKED_ICE.defaultBlockState();
                    return Blocks.SNOW_BLOCK.defaultBlockState();
                }
            }

            boolean coldSnowCover = !isTundra
                && (WaterFill.isColdSlopeSnowBiome(zone) || y0 >= 145)
                && MacroClimate.isAboveSnowLine(x, z, y0)
                && tempLoc <= (y0 >= 145 ? -3.5 : -5.0);

            if (coldSnowCover) {
                double effSlope = slope <= 0.95 ? 0.76 * slope : 0.722 + 0.30 * (slope - 0.95);
                double ridgeTerm = ridgeNorm >= 0.0
                    ? Math.min(1.15, ridgeNorm / 1.4)
                    : Math.max(-1.60, ridgeNorm / 0.85);
                double altW = -0.10 * (1.0 - sstep01((y0 - 145.0) / 55.0))
                    + 0.22 * sstep01((y0 - 220.0) / 65.0);
                double structN = 0.28 * Relief.fbmPublic(
                    seed ^ 0xA19F1L, x + 0.30 * y0, z - 0.30 * y0, 56.0, 2, 0.5);
                double score = effSlope + 0.55 * ridgeTerm + altW + structN;
                boolean highDark = y0 >= 245 || score >= 1.15;

                if (score >= 0.98 || slope >= 2.25) {
                    BlockState rock = pickCliffRockBlock(x, y0, z, highDark, true);
                    sideRockOut[0] = rock;
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                    return rock;
                }
                if (score >= 0.76 || zone == ClimateZone.JAGGED_PEAKS) {
                    int drape = Math.max(1, Math.min(exposedDrop, Math.max(1, step)));
                    int rockY = Math.max(63, y0 - drape);
                    sideRockOut[0] = pickCliffRockBlock(x, rockY, z, highDark, false);
                    topThickOut[0] = drape;
                    if (!treelessSnowZone && slope < 0.72) {
                        return Blocks.GRASS_BLOCK.defaultBlockState();
                    }
                    return Blocks.SNOW_BLOCK.defaultBlockState();
                }
                if (!treelessSnowZone && slope < 0.72) {
                    if (exposedDrop >= 2) {
                        int drape = Math.max(1, Math.min(exposedDrop, Math.max(4, step * 2)));
                        int rockY = Math.max(63, y0 - drape);
                        sideRockOut[0] = pickCliffRockBlock(x, rockY, z, highDark, false);
                        topThickOut[0] = 1;
                    }
                    return Blocks.GRASS_BLOCK.defaultBlockState();
                }
                int drape = exposedDrop >= 2
                    ? Math.max(1, Math.min(exposedDrop, Math.max(4, step * 2)))
                    : 1;
                if (exposedDrop >= drape) {
                    int rockY = Math.max(63, y0 - drape);
                    sideRockOut[0] = pickCliffRockBlock(x, rockY, z, highDark, false);
                }
                topThickOut[0] = drape;
                return Blocks.SNOW_BLOCK.defaultBlockState();
            }

            if (slope >= 0.72 || zone == ClimateZone.STONY_SHORE || zone == ClimateZone.STONY_PEAKS
                    || zone == ClimateZone.JAGGED_PEAKS) {
                BlockState rock = pickCliffRockBlock(x, y0, z, y0 >= 245, slope >= 1.35);
                sideRockOut[0] = rock;
                topThickOut[0] = Math.max(1, Math.min(exposedDrop + 1, 24));
                return rock;
            }
            if (!isTundra && MacroClimate.isAboveSnowLine(x, z, y0)) {
                if (exposedDrop >= 2) {
                    topThickOut[0] = Math.max(1, Math.min(exposedDrop, Math.max(3, step)));
                    if (exposedDrop >= topThickOut[0]) {
                        sideRockOut[0] = pickCliffRockBlock(x, y0 < 62 ? (y0 - topThickOut[0]) : Math.max(63, y0 - topThickOut[0]), z, y0 >= 245, false);
                    }
                }
                return Blocks.SNOW_BLOCK.defaultBlockState();
            }
            if (zone == ClimateZone.DESERT && (y0 > 65 || y0 < 62)) {
                double erg = Relief.aridErgFactor(x, z);
                if (erg >= 0.0 && erg <= 0.45 && Relief.badlands(x, z) <= 0.35) {
                    double coastFade = y0 < 62 ? 1.0 : sstep01((y0 - 65.5) / 5.5);
                    double hamW = sstep01((0.45 - erg) / 0.14);
                    double drift = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A1L, x * 0.68, z * 1.12, 56.0, 2, 0.5);
                    double cover = hamW * coastFade * (0.35 + 0.95 * drift);
                    if (cover >= 0.38) {
                        double matN = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A2L, x * 0.78, z * 1.05, 26.0, 2, 0.5);
                        double detail = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x4A3A3L, x, z, 9.0, 2, 0.5);
                        double v = Math.max(0.0, Math.min(1.0, 0.68 * matN + 0.32 * detail))
                            * (0.28 + 0.72 * sstep01((cover - 0.38) / 0.32));
                        return (v < 0.24 ? Blocks.SMOOTH_SANDSTONE
                            : v < 0.46 ? Blocks.SANDSTONE
                            : v < 0.63 ? Blocks.LIGHT_GRAY_TERRACOTTA
                            : v < 0.95 ? Blocks.PACKED_MUD
                            : (y0 >= 82 && erg <= 0.32 ? Blocks.GRAVEL : Blocks.PACKED_MUD)).defaultBlockState();
                    }
                }
                return Blocks.SAND.defaultBlockState();
            }
        }
        return switch (zone) {
            case DESERT -> Blocks.SAND.defaultBlockState();
            case BEACH -> WegenerChunkGenerator.coastalSedimentBlock(
                seed, x, y0, z, Geology.at(x, z), MacroClimate.temperatureAtHeight(x, z, y0), false, false,
                CoastalDynamics.volcanoLeeSpitWeight(x, z) > 0.22);
            case SNOWY_BEACH, SNOWY_PLAINS, SNOWY_TAIGA, SNOWY_SLOPES, FROZEN_PEAKS, ICE_SPIKES -> Blocks.SNOW_BLOCK.defaultBlockState();
            case BADLANDS, WOODED_BADLANDS, ERODED_BADLANDS -> Blocks.TERRACOTTA.defaultBlockState();
            case PERIGLACIAL_BARRENS, WINDSWEPT_GRAVELLY_HILLS -> Blocks.GRAVEL.defaultBlockState();
            case MUSHROOM_FIELDS -> Blocks.MYCELIUM.defaultBlockState();
            case REDWOOD_FOREST -> Blocks.PODZOL.defaultBlockState();
            case MANGROVE_SWAMP -> Blocks.MUD.defaultBlockState();
            case BOREAL_BOG -> {
                double n = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xB06501L, x, z, 15.0, 2, 0.5);
                yield n < 0.30 ? WegenerBlocks.PEAT_BLOCK.get().defaultBlockState()
                    : (n < 0.56 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.PODZOL.defaultBlockState());
            }
            case GREAT_MARSH -> {
                double[] gm = MacroErosion.greatMarshInfo(x, z);
                if (gm != null && (gm[2] <= 2.5 || gm[1] > 0.0)) {
                    yield Blocks.MUD.defaultBlockState();
                }
                yield Blocks.GRASS_BLOCK.defaultBlockState();
            }
            default -> Blocks.GRASS_BLOCK.defaultBlockState();
        };
    }

    private static boolean canSupportCanopy(BlockState st, ClimateZone zone) {
        if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.PODZOL) || st.is(Blocks.DIRT)
                || st.is(Blocks.COARSE_DIRT) || st.is(Blocks.MOSS_BLOCK) || st.is(Blocks.MUD)
                || st.is(WegenerBlocks.PEAT_BLOCK.get())) {
            return true;
        }
        if (st.is(Blocks.TERRACOTTA) && zone == ClimateZone.WOODED_BADLANDS) {
            return true;
        }
        return st.is(Blocks.SNOW_BLOCK) && (zone == ClimateZone.SNOWY_TAIGA
            || zone == ClimateZone.GROVE
            || zone == ClimateZone.EXTINCT_VOLCANO
            || zone == ClimateZone.GEOTHERMAL_CALDERA);
    }

    private int[] pickCanopy(ClimateZone zone, int x, int z, int y0) {
        double p;
        int minH, spanH, leafKind;
        switch (zone) {
            case JUNGLE -> { p = 0.68; minH = 5; spanH = 8; leafKind = 3; }
            case BAMBOO_JUNGLE, SPARSE_JUNGLE -> { p = 0.34; minH = 4; spanH = 5; leafKind = 3; }
            case DARK_FOREST -> { p = 0.66; minH = 4; spanH = 4; leafKind = 4; }
            case REDWOOD_FOREST -> { p = 0.58; minH = 7; spanH = 12; leafKind = 1; }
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
            case EXTINCT_VOLCANO -> { p = 0.24; minH = 4; spanH = 4; leafKind = 1; }
            case GEOTHERMAL_CALDERA -> { p = 0.30; minH = 4; spanH = 5; leafKind = 1; }
            default -> { return null; }
        }
        double cl = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xCA409L, x, z, 24.0, 2, 0.5);
        long h = (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL) ^ seed;
        double r = ((h >>> 11) & 0xFFFFL) / 65536.0;
        if (r >= p * (0.45 + 0.85 * cl)) return null;
        int ch = minH + (int) Math.floor(((h >>> 27) & 0xFFL) / 256.0 * spanH);
        return new int[]{ch, leafKind};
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
}
