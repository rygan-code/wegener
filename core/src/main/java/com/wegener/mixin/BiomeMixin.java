package com.wegener.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wegener.WegenerConfig;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.GreatMarshColors;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.TundraColors;
import com.wegener.climate.WegenerSeasonColors;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.erosion.Drainage;
import com.wegener.hydro.MacroHydro;
import com.wegener.season.WegenerSeasonState;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.ChunkAnalyticsCache;
import com.wegener.worldgen.SurfaceBlockPredicates;
import com.wegener.worldgen.SurfaceMaterialResolver;
import com.wegener.worldgen.WaterFill;
import com.wegener.worldgen.WegenerBiomeSource;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateState;
import com.wegener.worldgen.WegenerClimateSync;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 双端气候降水—地面降雪统一及冻原动态三色草色呈色：
 * <ul>
 *   <li>通过 {@code warmEnoughToRain} 统一接管单人与专服的天空雨/雪判定、降雪与结冰门槛，直读 {@link MacroClimate#temperatureAtHeight} 与 {@link ClimateZone#snowLineTemp}，彻底淘汰群系强换补丁；</li>
 *   <li>冻原/冰缘寒漠三群系保持全高度 {@code shouldSnow}/{@code shouldFreeze} 解耦（防裸露冻原全白覆盖），同时天空雨雪跟随局地气温（{@code t <= 0.5 °C} 飘雪）；</li>
 *   <li>活火山地热核心（{@link MacroTerrain#inActiveVolcanoCore}）强制保持无雪液态降水，高山陡岩按 {@link WaterFill#alpineRockSnowPolicy} 分异留岩；</li>
 *   <li>用 {@link TundraColors#mixTundraGrass} 对冻原群系草方块执行空间三色混合。</li>
 * </ul>
 */
@Mixin(Biome.class)
public abstract class BiomeMixin {

    @Shadow
    @Final
    private BiomeSpecialEffects specialEffects;

    @Unique
    private static final ThreadLocal<double[]> WEGENER_LC = ThreadLocal.withInitial(() -> new double[5]);
    @Unique
    private static final ThreadLocal<double[]> WEGENER_INST6 = ThreadLocal.withInitial(() -> new double[6]);

    @Unique
    private static double wegener$snowEdgeOffset(int px, int pz) {
        return 0.45 * Relief.fbmPublic(MacroClimate.seed() ^ 0x5A0E7L, px, pz, 14.0, 2, 0.5);
    }

    @Unique
    private static boolean wegener$isWaterfallChute(int px, int py, int pz) {
        if (!MacroHydro.isBound()) {
            return false;
        }
        if (MacroHydro.isWaterfallChuteColumn(px, pz)) {
            return true;
        }
        double hBed = ChunkAnalyticsCache.fhAt(px, pz);
        if (MacroHydro.isFallLipColumn(px, pz, hBed) || MacroHydro.isFallLipColumn(px, pz, py)) {
            return true;
        }
        if (Drainage.creekSignedEdgeDistance(px, pz) <= 1.5) {
            int w0 = ChunkAnalyticsCache.waterTopAt(px, pz);
            int refY = w0 != WaterFill.NONE ? w0 : py;
            final int[] dxs = {1, -1, 0, 0};
            final int[] dzs = {0, 0, 1, -1};
            for (int k = 0; k < 4; k++) {
                int nx = px + dxs[k], nz = pz + dzs[k];
                int wn = ChunkAnalyticsCache.waterTopAt(nx, nz);
                if (wn != WaterFill.NONE && Math.abs(wn - refY) >= 2) {
                    return true;
                }
                if (wn == WaterFill.NONE && Drainage.creekSignedEdgeDistance(nx, nz) < -1e-6) {
                    int nbBed = (int) Math.ceil(ChunkAnalyticsCache.fhAt(nx, nz)) - 1;
                    if (refY - nbBed >= 2) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Unique
    private static boolean wegener$isInlandSurfaceWater(int px, int py, int pz) {
        if (!MacroHydro.isBound()) {
            return false;
        }
        int wt = ChunkAnalyticsCache.waterTopAt(px, pz);
        if (wt != WaterFill.NONE && Math.abs(py - wt) <= 2) {
            return true;
        }
        if (MacroHydro.isRiverWetColumn(px, pz)) {
            double wl = MacroHydro.waterLevel(px, pz);
            if (!Double.isNaN(wl) && Math.abs(py - ((int) Math.ceil(wl) - 1)) <= 4) {
                return true;
            }
            if (MacroHydro.isWaterfallChuteColumn(px, pz)) {
                return true;
            }
        }
        if (py <= 62 && MacroHydro.inlandSea(px, pz)) {
            int baseW = WaterFill.columnSeaOrInlandTop(px, pz, ChunkAnalyticsCache.fhAt(px, pz), 63);
            if (baseW != WaterFill.NONE && Math.abs(py - baseW) <= 2) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWegenerOverworld(LevelReader level) {
        if (level instanceof ServerLevel sl) {
            return sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator;
        }
        if (level instanceof WorldGenRegion wgr) {
            return wgr.getLevel().getChunkSource().getGenerator() instanceof WegenerChunkGenerator;
        }
        return false;
    }

    private static boolean isNonWegenerServerLevel(LevelReader level) {
        return (level instanceof ServerLevel || level instanceof WorldGenRegion) && !isWegenerOverworld(level);
    }

    @Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
    private void wegener$seasonalPrecipitationAt(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
        if (!WegenerClimateSync.isWegenerClimateActiveForBiomeQuery()
                || !WegenerClimateSync.isSeasonsActiveForBiomeQuery()) {
            return;
        }
        Biome self = (Biome) (Object) this;
        try {
            int px = pos.getX(), py = pos.getY(), pz = pos.getZ();
            double[] lc = WEGENER_LC.get();
            MacroClimate.localClimateAt(px, pz, py + 0.5, lc);
            double northFrac = WegenerClimateSync.northYearFracForBiomeQuery();
            double hem = MacroClimate.hemisphereBlend(pz);
            double pInstMm = WegenerSeasonMath.instantPrecipMm(lc[3], lc[4], northFrac, hem);
            if (!self.hasPrecipitation()) {
                // 热带稀树草原等具真实雨季的半干旱群系在雨季恢复阵雨，沙漠与干旱恶地仍保持无雨
                if (lc[0] >= 14.0 && Math.max(lc[3], lc[4]) >= 480.0
                        && pInstMm >= WegenerSeasonMath.SAVANNA_WET_RAIN_MM) {
                    cir.setReturnValue(Biome.Precipitation.RAIN);
                }
                return;
            }
            if (WegenerSeasonMath.isDrySeason(pInstMm, lc[3], lc[4])) {
                cir.setReturnValue(Biome.Precipitation.NONE);
            }
        } catch (IllegalStateException ignored) {
            // 回退原版
        }
    }

    @Inject(method = "warmEnoughToRain", at = @At("HEAD"), cancellable = true)
    private void wegener$warmEnoughToRain(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        Biome self = (Biome) (Object) this;
        if (!self.hasPrecipitation() || !WegenerClimateSync.isWegenerClimateActiveForBiomeQuery()) {
            return;
        }
        try {
            int px = pos.getX(), py = pos.getY(), pz = pos.getZ();
            if (MacroTerrain.isBoundTo(MacroClimate.seed()) && MacroTerrain.inActiveVolcanoCore(px, pz)) {
                cir.setReturnValue(true);
                return;
            }
            boolean seasonal = WegenerClimateSync.isSeasonsActiveForBiomeQuery();
            double northFrac = seasonal ? WegenerClimateSync.northYearFracForBiomeQuery() : 0.0;
            double tLoc;
            double pLoc;
            if (seasonal) {
                double[] inst = WEGENER_INST6.get();
                MacroClimate.instantClimateAt(px, pz, py + 0.5, northFrac, inst);
                tLoc = inst[0];
                pLoc = inst[1];
            } else {
                double[] lc = WEGENER_LC.get();
                MacroClimate.localClimateAt(px, pz, py + 0.5, lc);
                tLoc = lc[0];
                pLoc = lc[1];
            }
            var opt = specialEffects.getGrassColorOverride();
            if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
                cir.setReturnValue(tLoc > 0.5);
                return;
            }
            if (MacroHydro.isBound() && wegener$isInlandSurfaceWater(px, py, pz)) {
                double tr = seasonal
                    ? MacroClimate.instantRiverTemperatureAtHeight(px, pz, py + 0.5, northFrac)
                    : MacroClimate.riverTemperatureAtHeight(px, pz, py + 0.5);
                if (tr > 0.0 || (tr > -5.0 && wegener$isWaterfallChute(px, py, pz))) {
                    cir.setReturnValue(true);
                    return;
                }
                cir.setReturnValue(false);
                return;
            }
            if (!MacroHydro.isBound() && self.getBaseTemperature() <= 0.0F
                    && WegenerBiomeSource.isFrozenRiverBiome(self)) {
                double tr = seasonal
                    ? MacroClimate.instantRiverTemperatureAtHeight(px, pz, py + 0.5, northFrac)
                    : MacroClimate.riverTemperatureAtHeight(px, pz, py + 0.5);
                cir.setReturnValue(tr > 0.0);
                return;
            }
            double thresh = ClimateZone.snowfallTemp(pLoc) + wegener$snowEdgeOffset(px, pz);
            cir.setReturnValue(tLoc > thresh);
        } catch (IllegalStateException ignored) {
            return;
        }
    }

    @WrapMethod(method = "shouldSnow")
    private boolean wegener$tundraShouldSnow(LevelReader level, BlockPos pos, Operation<Boolean> original) {
        if (isNonWegenerServerLevel(level)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                return original.call(level, pos);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
        }
        // 世界生成（WorldGenRegion）严守 P6 静态永雪基线，绝不引入季节相位
        if (level instanceof WorldGenRegion) {
            WegenerClimateState.enterStaticWorldGenSeasonGuard();
            try {
                return wegener$staticShouldSnow(level, pos, original);
            } finally {
                WegenerClimateState.exitStaticWorldGenSeasonGuard();
            }
        }
        if (level instanceof ServerLevel && MacroClimate.isBound() && isWegenerOverworld(level)
                && WegenerSeasonState.isServerActive()) {
            try {
                int px = pos.getX(), py = pos.getY(), pz = pos.getZ();
                if (MacroTerrain.isBoundTo(MacroClimate.seed()) && MacroTerrain.inActiveVolcanoCore(px, pz)) {
                    return false;
                }
                boolean aboveSnow = MacroClimate.isAboveSnowLine(px, pz, py);
                if (!aboveSnow) {
                    double northFrac = WegenerSeasonState.serverNorthYearFrac();
                    double[] lc = WEGENER_LC.get();
                    MacroClimate.localClimateAt(px, pz, py + 0.5, lc);
                    double[] inst = WEGENER_INST6.get();
                    MacroClimate.instantClimateAt(px, pz, py + 0.5, northFrac, inst);
                    double tInst = inst[0];
                    double pInstNorm = inst[1];
                    double pInstMm = inst[2];
                    if (WegenerSeasonMath.isDrySeason(pInstMm, lc[3], lc[4])) {
                        return false;
                    }
                    double thresh = ClimateZone.snowfallTemp(pInstNorm) + wegener$snowEdgeOffset(px, pz);
                    if (tInst > thresh) {
                        return false;
                    }
                }
                if (wegener$isBlockedByAlpineRock(level, pos)) {
                    return false;
                }
                return original.call(level, pos);
            } catch (IllegalStateException ignored) {
                return original.call(level, pos);
            }
        }
        return wegener$staticShouldSnow(level, pos, original);
    }

    @Unique
    private boolean wegener$staticShouldSnow(LevelReader level, BlockPos pos, Operation<Boolean> original) {
        try {
            if (MacroClimate.isBound() && isWegenerOverworld(level)) {
                int px = pos.getX(), py = pos.getY(), pz = pos.getZ();
                boolean aboveSnow = MacroClimate.isAboveSnowLine(px, pz, py);
                double localT = 0.0;
                double localP = 0.0;
                double localAmp = 0.0;
                if (!aboveSnow) {
                    double[] lc = WEGENER_LC.get();
                    MacroClimate.localClimateAt(px, pz, py + 0.5, lc);
                    localT = lc[0];
                    localP = lc[1];
                    localAmp = lc[2];
                    if ((localT - localAmp) > -4.0 || localP < 0.14) {
                        return false;
                    }
                }
                double hSurf = ChunkAnalyticsCache.fhAt(px, pz);
                ClimateZone colZone = MacroClimate.classify(px, pz, hSurf);
                if (colZone.isTundra()) {
                    return false;
                }
                if (!aboveSnow && !MacroClimate.hasFeatheredSeasonalGroundSnow(px, pz, colZone, localT, localP, localAmp)) {
                    return false;
                }
            } else {
                var opt = specialEffects.getGrassColorOverride();
                if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
                    return false;
                }
            }
            if (wegener$isBlockedByAlpineRock(level, pos)) {
                return false;
            }
        } catch (IllegalStateException ignored) {
            return original.call(level, pos);
        }
        return original.call(level, pos);
    }

    @Unique
    private static boolean wegener$isBlockedByAlpineRock(LevelReader level, BlockPos pos) {
        if (pos.getY() >= 64 && MacroClimate.isBound() && isWegenerOverworld(level)) {
            Block below = level.getBlockState(pos.below()).getBlock();
            if (SurfaceBlockPredicates.isAlpineExposedRock(below)) {
                int policy = SurfaceMaterialResolver.alpineRockSnowPolicy(pos.getX(), pos.getZ(), pos.getY() - 1);
                if (policy == 0) {
                    return true;
                }
                if (policy == 1) {
                    double n = Relief.fbmPublic(
                        MacroClimate.seed() ^ 0xA1951L, pos.getX(), pos.getZ(), 14.0, 2, 0.5);
                    if (n < 0.28) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @WrapMethod(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z")
    private boolean wegener$tundraShouldFreeze(LevelReader level, BlockPos pos, boolean mustBeAtEdge, Operation<Boolean> original) {
        if (isNonWegenerServerLevel(level)) {
            WegenerClimateState.enterNonWegenerBiomeCall();
            try {
                return original.call(level, pos, mustBeAtEdge);
            } finally {
                WegenerClimateState.exitNonWegenerBiomeCall();
            }
        }
        if (level instanceof WorldGenRegion) {
            WegenerClimateState.enterStaticWorldGenSeasonGuard();
            try {
                return wegener$staticShouldFreeze(level, pos, mustBeAtEdge, original);
            } finally {
                WegenerClimateState.exitStaticWorldGenSeasonGuard();
            }
        }
        if (level instanceof ServerLevel && MacroClimate.isBound() && isWegenerOverworld(level)
                && WegenerSeasonState.isServerActive()) {
            try {
                int px = pos.getX(), py = pos.getY(), pz = pos.getZ();
                if (py == 62 && com.wegener.worldgen.FrozenOceanPlanner.isOpenLeadWater(px, pz)) {
                    return false;
                }
                if (MacroTerrain.isBoundTo(MacroClimate.seed()) && MacroTerrain.inActiveVolcanoCore(px, pz)) {
                    return false;
                }
                double northFrac = WegenerSeasonState.serverNorthYearFrac();
                double tRiv = MacroClimate.instantRiverTemperatureAtHeight(px, pz, py + 0.5, northFrac);
                boolean isWaterFluid = level.getFluidState(pos).is(FluidTags.WATER);
                if (isWaterFluid && tRiv > -5.0 && wegener$isWaterfallChute(px, py, pz)) {
                    return false;
                }
                if (tRiv > 0.0) {
                    return false;
                }
                return original.call(level, pos, mustBeAtEdge);
            } catch (IllegalStateException ignored) {
                return original.call(level, pos, mustBeAtEdge);
            }
        }
        return wegener$staticShouldFreeze(level, pos, mustBeAtEdge, original);
    }

    @Unique
    private boolean wegener$staticShouldFreeze(LevelReader level, BlockPos pos, boolean mustBeAtEdge, Operation<Boolean> original) {
        try {
            if (MacroClimate.isBound() && isWegenerOverworld(level)) {
                int px = pos.getX(), py = pos.getY(), pz = pos.getZ();
                if (py == 62 && com.wegener.worldgen.FrozenOceanPlanner.isOpenLeadWater(px, pz)) {
                    return false;
                }
                double[] lc = WEGENER_LC.get();
                MacroClimate.localClimateAt(px, pz, py + 0.5, lc);
                double tLoc = lc[0];
                double tWinLoc = lc[0] - lc[2];
                double tRiv = MacroClimate.riverTemperatureAtHeight(px, pz, py + 0.5);
                boolean isWaterFluid = level.getFluidState(pos).is(FluidTags.WATER);
                if (isWaterFluid && tRiv > -5.0 && wegener$isWaterfallChute(px, py, pz)) {
                    return false;
                }
                if (tLoc > 0.5 && tRiv > 0.5) {
                    return false;
                }
                if (isWaterFluid && wegener$isInlandSurfaceWater(px, py, pz) && tRiv >= 0.0) {
                    return false;
                }
                double hSurf = ChunkAnalyticsCache.fhAt(px, pz);
                ClimateZone colZone = MacroClimate.classify(px, pz, hSurf);
                if (colZone.isTundra()) {
                    if (tLoc >= -4.5) {
                        return false;
                    }
                } else if (!colZone.isColdSnowZone()
                        && colZone != ClimateZone.FROZEN_RIVER
                        && colZone != ClimateZone.FROZEN_OCEAN
                        && colZone != ClimateZone.DEEP_FROZEN_OCEAN) {
                    if (tRiv > -2.0 || (tWinLoc > -4.0 && tRiv > -3.5)) {
                        return false;
                    }
                }
            } else {
                var opt = specialEffects.getGrassColorOverride();
                if (opt.isPresent() && TundraColors.isTundraGrassSentinel(opt.get())) {
                    return false;
                }
            }
        } catch (IllegalStateException ignored) {
            return original.call(level, pos, mustBeAtEdge);
        }
        return original.call(level, pos, mustBeAtEdge);
    }

    @WrapMethod(method = "getGrassColor")
    private int wegener$tundraAndSeasonalGrassColor(double x, double z, Operation<Integer> original) {
        var opt = specialEffects.getGrassColorOverride();
        boolean isTundra = false;
        int base;
        if (opt.isPresent()) {
            int raw = opt.get();
            if (TundraColors.isTundraGrassSentinel(raw)) {
                isTundra = true;
                base = TundraColors.mixTundraGrass(raw, x, z);
            } else if (WegenerClimateSync.isWegenerClimateActiveForBiomeQuery()
                    && GreatMarshColors.isGreatMarshGrassSentinel(raw)) {
                base = GreatMarshColors.mixGreatMarshGrass(raw, x, z);
            } else {
                base = original.call(x, z);
            }
        } else {
            base = original.call(x, z);
        }
        if (WegenerConfig.seasonalFoliageTint()
                && WegenerSeasonState.isClientActive()
                && WegenerClimateSync.isClientClimateReady()
                && WegenerClimateSync.isWegenerClimateActiveForBiomeQuery()
                && WegenerClimateSync.isSeasonsActiveForBiomeQuery()) {
            try {
                double hSurf = MacroTerrain.isBoundTo(MacroClimate.seed())
                    ? Math.max(63.0, MacroTerrain.height(x, z))
                    : 72.0;
                return WegenerSeasonColors.tintGrass(
                    base, x, hSurf, z, WegenerSeasonState.clientNorthYearFrac(), isTundra);
            } catch (IllegalStateException ignored) {
                return base;
            }
        }
        return base;
    }
}
