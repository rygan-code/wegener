package com.wegener.worldgen;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * 纯 Java 群系查询缓存与定向快速定位器（零 {@code net.minecraft}/{@code com.mojang} 类依赖，
 * 供 {@link WegenerBiomeSource} 与离线测试/探针共同复用同一执行路径）。
 */
public final class WegenerBiomeLocator {
    private WegenerBiomeLocator() {}

    public record ColumnBiomes(ClimateZone surface, byte caveKind, int caveMaxQ, int deepMaxQ) {}

    /** 定位命中的轻量纯坐标结果（{@code caveKind}: 0=地表群系, 1=繁茂洞穴, 2=溶洞, 3=深暗之域）。 */
    public record Hit(int x, int y, int z, ClimateZone surfaceZone, int caveKind) {}

    /** 洞穴层匹配回调：给定列洞穴元数据与垂向范围，返回 {@code {caveKind(1/2/3), matchY}}，不命中返回 {@code null}。 */
    @FunctionalInterface
    public interface CaveMatcher {
        int[] match(ColumnBiomes col, int oy, int minYBlock, int maxYBlock);
    }

    // 0065 列记忆（+ 地下洞穴深度分层）：每线程 64×64 quart（256×256 格）无锁直接映射缓存；
    // 消除多线程（Worker-Main / DH / DH Turbo）下全局 ConcurrentHashMap 装箱、锁竞争与超限全清风暴。
    private static final int COL_CACHE_DIM = 64;
    private static final int COL_CACHE_MASK = COL_CACHE_DIM - 1;
    private static final int COL_CACHE_SIZE = COL_CACHE_DIM * COL_CACHE_DIM;

    private static final class ThreadColCache {
        long climateEpoch = Long.MIN_VALUE;
        long clearGen = Long.MIN_VALUE;
        final long[] keys = new long[COL_CACHE_SIZE];
        final ColumnBiomes[] vals = new ColumnBiomes[COL_CACHE_SIZE];
    }

    private static final AtomicLong CLEAR_GEN = new AtomicLong(1L);
    private static final ThreadLocal<ThreadColCache> COL_CACHE = ThreadLocal.withInitial(ThreadColCache::new);

    public static void clearState() {
        CLEAR_GEN.incrementAndGet();
    }

    public static ColumnBiomes columnAt(int qx, int qz) {
        long ep = MacroClimate.epoch();
        long gen = CLEAR_GEN.get();
        ThreadColCache cache = COL_CACHE.get();
        if (cache.climateEpoch != ep || cache.clearGen != gen) {
            java.util.Arrays.fill(cache.vals, null);
            cache.climateEpoch = ep;
            cache.clearGen = gen;
        }
        int slot = (qx & COL_CACHE_MASK) | ((qz & COL_CACHE_MASK) << 6);
        long k = com.wegener.util.HashKeys.of(qx, qz);
        ColumnBiomes col = cache.vals[slot];
        if (col != null && cache.keys[slot] == k) {
            return col;
        }
        double wx = qx * 4.0, wz = qz * 4.0;
        Object[] spec = MacroClimate.columnSpec(wx, wz);
        ClimateZone zone = (ClimateZone) spec[0];
        int[] cs = (int[]) spec[1];
        col = new ColumnBiomes(zone, (byte) cs[0], cs[1], cs[2]);
        cache.keys[slot] = k;
        cache.vals[slot] = col;
        return col;
    }

    /** 离线单测/探针直连表面群系定位入口（与游戏内 {@code /locate biome} 走完全相同的核心搜索路径）。 */
    public static int[] findClosestSurfaceZone(int ox, int oz, int effRadius, EnumSet<ClimateZone> targetZones) {
        if (targetZones == null || targetZones.isEmpty()) return null;
        boolean allOcean = true, allLand = true, allVolcano = true;
        for (ClimateZone z : targetZones) {
            boolean isOcean = isOceanZone(z);
            if (!isOcean) allOcean = false;
            if (isOcean || z == ClimateZone.RIVER || z == ClimateZone.FROZEN_RIVER) allLand = false;
            if (!isVolcanoZone(z)) allVolcano = false;
        }
        Hit hit = search(ox, 80, oz, effRadius, 32, true, null, -64, 511,
            targetZones, targetZones::contains, null,
            true, false, false, false, false,
            allOcean, allLand, allVolcano, false);
        return hit == null ? null : new int[]{hit.x(), hit.y(), hit.z()};
    }

    public static boolean isOceanZone(ClimateZone z) {
        return ClimateZone.isOcean(z);
    }

    static boolean isShoreZone(ClimateZone z) {
        return z == ClimateZone.BEACH || z == ClimateZone.SNOWY_BEACH || z == ClimateZone.STONY_SHORE;
    }

    static boolean isBadlandsZone(ClimateZone z) {
        return z == ClimateZone.BADLANDS || z == ClimateZone.WOODED_BADLANDS || z == ClimateZone.ERODED_BADLANDS;
    }

    static boolean isHydroWaterZone(ClimateZone z) {
        return z == ClimateZone.RIVER || z == ClimateZone.FROZEN_RIVER
            || z == ClimateZone.SWAMP || z == ClimateZone.MANGROVE_SWAMP || z == ClimateZone.GREAT_MARSH;
    }

    static boolean isVolcanoZone(ClimateZone z) {
        return z == ClimateZone.ACTIVE_VOLCANO || z == ClimateZone.EXTINCT_VOLCANO
            || z == ClimateZone.GEOTHERMAL_CALDERA || z == ClimateZone.VOLCANIC_ISLAND;
    }

    static boolean isNarrowPatchLandZone(ClimateZone z) {
        return switch (z) {
            case SUNFLOWER_PLAINS, FLOWER_FOREST, CHERRY_GROVE, OLD_GROWTH_BIRCH_FOREST,
                 ICE_SPIKES, BAMBOO_JUNGLE, DARK_FOREST, MEADOW, GROVE -> true;
            default -> false;
        };
    }

    private record MacroBounds(double minT, double maxT, double minH, double maxH,
                               double minP, double maxP, double minV, double maxV) {}

    private record SearchSpec(
        EnumSet<ClimateZone> targetZones,
        Predicate<ClimateZone> surfaceMatcher,
        CaveMatcher caveMatcher,
        boolean hasSurface,
        boolean hasCave,
        boolean hasLush,
        boolean hasDrip,
        boolean hasDeep
    ) {}

    private static final class BestHit {
        double distSq = Double.POSITIVE_INFINITY;
        Hit hit;

        void update(double dSq, Hit candidate) {
            if (candidate != null && dSq < this.distSq) {
                this.distSq = dSq;
                this.hit = candidate;
            }
        }
    }

    public static Hit search(int ox, int oy, int oz, int effRadius, int nearStep, boolean findClosest,
                             BooleanSupplier randomBool, int minYBlock, int maxYBlock,
                             EnumSet<ClimateZone> targetZones, Predicate<ClimateZone> surfaceMatcher,
                             CaveMatcher caveMatcher, boolean hasSurface, boolean hasCave,
                             boolean hasLush, boolean hasDrip, boolean hasDeep,
                             boolean allOcean, boolean allLand, boolean allVolcano, boolean hasUnknownSurface) {
        boolean oceanOnly = !hasCave && hasSurface && allOcean;
        boolean landOnly = (hasSurface && allLand) || (!hasSurface && hasCave);
        boolean volcanoOnly = !hasCave && hasSurface && allVolcano;

        boolean hasHydroWater = false, hasShore = false, hasBadlands = false, hasMushroom = false, hasOcean = false, hasStandardLand = false;
        boolean hasNarrowPatchLand = false;
        for (ClimateZone z : targetZones) {
            if (isHydroWaterZone(z)) hasHydroWater = true;
            else if (isShoreZone(z)) hasShore = true;
            else if (isBadlandsZone(z)) hasBadlands = true;
            else if (z == ClimateZone.MUSHROOM_FIELDS) hasMushroom = true;
            else if (isOceanZone(z)) hasOcean = true;
            else if (!isVolcanoZone(z)) hasStandardLand = true;
            if (isNarrowPatchLandZone(z)) hasNarrowPatchLand = true;
        }

        double reqMinT = Double.POSITIVE_INFINITY;
        double reqMaxT = Double.NEGATIVE_INFINITY;
        double reqMinH = Double.POSITIVE_INFINITY;
        double reqMaxH = Double.NEGATIVE_INFINITY;
        double reqMinP = Double.POSITIVE_INFINITY;
        double reqMaxP = Double.NEGATIVE_INFINITY;
        double reqMinV = Double.POSITIVE_INFINITY;
        double reqMaxV = Double.NEGATIVE_INFINITY;
        if (!hasCave && !hasUnknownSurface && hasSurface) {
            for (ClimateZone z : targetZones) {
                reqMinT = Math.min(reqMinT, zoneMinTempBound(z));
                reqMaxT = Math.max(reqMaxT, zoneMaxTempBound(z));
                reqMinH = Math.min(reqMinH, zoneMinHeightBound(z));
                reqMaxH = Math.max(reqMaxH, zoneMaxHeightBound(z));
                reqMinP = Math.min(reqMinP, zoneMinPrecipBound(z));
                reqMaxP = Math.max(reqMaxP, zoneMaxPrecipBound(z));
                reqMinV = Math.min(reqMinV, zoneMinVBound(z));
                reqMaxV = Math.max(reqMaxV, zoneMaxVBound(z));
            }
        } else {
            reqMinT = Double.NEGATIVE_INFINITY;
            reqMaxT = Double.POSITIVE_INFINITY;
            reqMinH = Double.NEGATIVE_INFINITY;
            reqMaxH = Double.POSITIVE_INFINITY;
            reqMinP = Double.NEGATIVE_INFINITY;
            reqMaxP = Double.POSITIVE_INFINITY;
            reqMinV = Double.NEGATIVE_INFINITY;
            reqMaxV = Double.POSITIVE_INFINITY;
        }
        MacroBounds bounds = new MacroBounds(reqMinT, reqMaxT, reqMinH, reqMaxH, reqMinP, reqMaxP, reqMinV, reqMaxV);
        SearchSpec spec = new SearchSpec(targetZones, surfaceMatcher, caveMatcher, hasSurface, hasCave, hasLush, hasDrip, hasDeep);

        BestHit best = new BestHit();
        long deadlineNs = findClosest ? (System.nanoTime() + 12_000_000_000L) : Long.MAX_VALUE;

        if (findClosest && hasSurface && !hasUnknownSurface) {
            int[] startBudget = {1};
            Hit originHit = probeColumnDirect(ox, oy, oz, spec, minYBlock, maxYBlock, deadlineNs, startBudget);
            if (originHit != null) {
                return originHit;
            }

            boolean wantGreatMarsh = targetZones.contains(ClimateZone.GREAT_MARSH);
            boolean wantRiver = targetZones.contains(ClimateZone.RIVER);
            boolean wantFrozenRiver = targetZones.contains(ClimateZone.FROZEN_RIVER);
            boolean wantSwamp = targetZones.contains(ClimateZone.SWAMP);
            boolean wantMangrove = targetZones.contains(ClimateZone.MANGROVE_SWAMP);
            boolean wantBeach = targetZones.contains(ClimateZone.BEACH);
            boolean wantSnowyBeach = targetZones.contains(ClimateZone.SNOWY_BEACH);
            boolean wantStonyShore = targetZones.contains(ClimateZone.STONY_SHORE);
            boolean wantCaldera = targetZones.contains(ClimateZone.GEOTHERMAL_CALDERA);
            boolean wantNonCalderaVolc = targetZones.contains(ClimateZone.ACTIVE_VOLCANO)
                || targetZones.contains(ClimateZone.EXTINCT_VOLCANO)
                || targetZones.contains(ClimateZone.VOLCANIC_ISLAND);

            int[] probeBudget = {2400};
            if (wantGreatMarsh) {
                locateGreatMarsh(ox, oy, oz, effRadius, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            if (wantRiver || wantFrozenRiver) {
                locateRiver(ox, oy, oz, effRadius, wantRiver, wantFrozenRiver, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            if (wantSwamp || wantMangrove) {
                locateSwampOrMangrove(ox, oy, oz, effRadius, wantSwamp, wantMangrove, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            if (hasShore) {
                locateShore(ox, oy, oz, effRadius, wantBeach, wantSnowyBeach, wantStonyShore, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            if (hasMushroom) {
                locateMushroomFields(ox, oy, oz, effRadius, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            if (wantNonCalderaVolc) {
                locateVolcano(ox, oy, oz, effRadius, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            if (wantCaldera) {
                locateCaldera(ox, oy, oz, effRadius, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            if (hasBadlands) {
                locateBadlands(ox, oy, oz, effRadius, spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }
            boolean wantAlpine = false;
            boolean onlyAlpine = !targetZones.isEmpty();
            for (ClimateZone z : targetZones) {
                if (isAlpineZone(z)) {
                    wantAlpine = true;
                } else {
                    onlyAlpine = false;
                }
            }
            if (wantAlpine && System.nanoTime() <= deadlineNs && probeBudget[0] > 0) {
                locateAlpine(ox, oy, oz, effRadius, spec, bounds, minYBlock, maxYBlock, deadlineNs, probeBudget, best);
            }

            boolean allCoveredByLocators = !hasCave && !hasStandardLand && !hasOcean;
            if (allCoveredByLocators) {
                if ((wantRiver || wantFrozenRiver || wantSwamp) && best.distSq > 192.0 * 192.0
                        && System.nanoTime() <= deadlineNs) {
                    int nearCap = Math.min(effRadius, 192);
                    int[] localBudget = {320};
                    for (int d = 16; d <= nearCap && d * (double) d < best.distSq; d += 16) {
                        scanRingStep(d, 16, ox, oy, oz, spec, hasUnknownSurface, hasHydroWater, hasShore, hasBadlands,
                            hasMushroom, hasOcean, hasStandardLand, true, volcanoOnly, landOnly, oceanOnly,
                            bounds, deadlineNs, minYBlock, maxYBlock, null, localBudget, new int[]{4000}, best, true, 1);
                    }
                }
                return best.hit;
            }
            if (onlyAlpine && findClosest && best.hit != null && !hasCave && !hasUnknownSurface && !hasOcean) {
                return best.hit;
            }
        }

        boolean alpineBandOnly = !targetZones.isEmpty();
        for (ClimateZone z : targetZones) {
            if (!isAlpineZone(z)) {
                alpineBandOnly = false;
                break;
            }
        }
        boolean twoTierLandScan = findClosest && !hasUnknownSurface && (hasStandardLand || hasOcean) && !alpineBandOnly;
        long tier2DeadlineNs = twoTierLandScan ? Math.min(deadlineNs, System.nanoTime() + 3_500_000_000L) : deadlineNs;
        int[] evalBudget = {findClosest ? 1200 : 25_000};
        int[] scanRemaining = {250_000};
        Hit firstPass = runRingScan(ox, oy, oz, effRadius, nearStep, spec, hasUnknownSurface, hasHydroWater, hasShore,
            hasBadlands, hasMushroom, hasOcean, hasStandardLand, findClosest, volcanoOnly, landOnly, oceanOnly,
            bounds, tier2DeadlineNs, minYBlock, maxYBlock, randomBool, evalBudget, scanRemaining, best,
            twoTierLandScan ? 2 : 1, hasNarrowPatchLand);
        if (!findClosest) return firstPass;
        if (twoTierLandScan && best.hit == null && System.nanoTime() <= deadlineNs) {
            int[] fallbackEvalBudget = {Math.max(evalBudget[0], 400)};
            int[] fallbackScanRemaining = {250_000};
            runRingScan(ox, oy, oz, effRadius, nearStep, spec, hasUnknownSurface, hasHydroWater, hasShore,
                hasBadlands, hasMushroom, hasOcean, hasStandardLand, true, volcanoOnly, landOnly, oceanOnly,
                bounds, deadlineNs, minYBlock, maxYBlock, randomBool, fallbackEvalBudget, fallbackScanRemaining, best,
                1, hasNarrowPatchLand);
        }
        return best.hit;
    }

    private static Hit runRingScan(int ox, int oy, int oz, int effRadius, int nearStep, SearchSpec spec,
                                   boolean hasUnknownSurface, boolean hasHydroWater, boolean hasShore,
                                   boolean hasBadlands, boolean hasMushroom, boolean hasOcean,
                                   boolean hasStandardLand, boolean findClosest, boolean volcanoOnly,
                                   boolean landOnly, boolean oceanOnly, MacroBounds bounds, long deadlineNs,
                                   int minYBlock, int maxYBlock, BooleanSupplier randomBool,
                                   int[] evalBudget, int[] scanRemaining, BestHit best,
                                   int minLandTier, boolean hasNarrowPatchLand) {
        int nearMax = Math.min(effRadius, 768);
        int farStart = ((nearMax / 128) + 1) * 128;

        for (int pass = 0; pass < 2; pass++) {
            int dStart = pass == 0 ? 0 : farStart;
            int dEnd = pass == 0 ? nearMax : effRadius;
            int step = pass == 0 ? nearStep : 128;
            boolean denseNarrow = pass == 1 && hasNarrowPatchLand;
            for (int d = dStart; d <= dEnd; ) {
                int curStep = (pass == 1 && d >= 6400 && !denseNarrow) ? 256 : step;
                if (best.hit != null && d > Math.ceil(Math.sqrt(best.distSq))) break;
                if (d == 0) {
                    if (evalBudget[0] <= 0 || scanRemaining[0]-- <= 0 || (findClosest && System.nanoTime() > deadlineNs)) {
                        return best.hit;
                    }
                    Hit h = checkColumn(ox, oy, oz, spec, hasUnknownSurface, hasHydroWater, hasShore, hasBadlands,
                        hasMushroom, hasOcean, hasStandardLand, findClosest, volcanoOnly, landOnly, oceanOnly,
                        bounds, deadlineNs, minYBlock, maxYBlock, evalBudget, minLandTier);
                    if (h != null) {
                        if (!findClosest) return h;
                        best.update(0.0, h);
                        break;
                    }
                    d += curStep;
                    continue;
                }
                Hit early = scanRingStep(d, curStep, ox, oy, oz, spec, hasUnknownSurface, hasHydroWater, hasShore,
                    hasBadlands, hasMushroom, hasOcean, hasStandardLand, findClosest, volcanoOnly, landOnly, oceanOnly,
                    bounds, deadlineNs, minYBlock, maxYBlock, randomBool, evalBudget, scanRemaining, best, false, minLandTier);
                if (early != null && !findClosest) return early;
                if (evalBudget[0] <= 0 || scanRemaining[0]-- <= 0 || (findClosest && System.nanoTime() > deadlineNs)) {
                    return best.hit;
                }
                d += curStep;
            }
            if (best.hit != null && pass == 0 && Math.ceil(Math.sqrt(best.distSq)) < farStart) break;
        }
        return best.hit;
    }

    private static Hit scanRingStep(int d, int curStep, int ox, int oy, int oz, SearchSpec spec,
                                    boolean hasUnknownSurface, boolean hasHydroWater, boolean hasShore,
                                    boolean hasBadlands, boolean hasMushroom, boolean hasOcean,
                                    boolean hasStandardLand, boolean findClosest, boolean volcanoOnly,
                                    boolean landOnly, boolean oceanOnly, MacroBounds bounds, long deadlineNs,
                                    int minYBlock, int maxYBlock, BooleanSupplier randomBool,
                                    int[] evalBudget, int[] scanRemaining, BestHit best, boolean directOnly,
                                    int minLandTier) {
        int sx = !findClosest && randomBool != null && randomBool.getAsBoolean() ? -1 : 1;
        int sz = !findClosest && randomBool != null && randomBool.getAsBoolean() ? -1 : 1;
        boolean swapAxes = !findClosest && randomBool != null && randomBool.getAsBoolean();
        for (int axisPass = 0; axisPass < 2; axisPass++) {
            boolean horizEdge = swapAxes ? (axisPass == 1) : (axisPass == 0);
            int sStart = horizEdge ? -d : -d + curStep;
            int sEnd = horizEdge ? d : d - curStep;
            int dir = horizEdge ? sx : sz;
            for (int sOff = sStart; sOff <= sEnd; sOff += curStep) {
                int sSigned = sOff * dir;
                for (int e = 0; e < 2; e++) {
                    int dSigned = (e == 0 ? -d : d) * (horizEdge ? sz : sx);
                    int dx = horizEdge ? sSigned : dSigned;
                    int dz = horizEdge ? dSigned : sSigned;
                    double dSq = (double) dx * dx + (double) dz * dz;
                    if (dSq >= best.distSq) continue;
                    if (evalBudget[0] <= 0 || scanRemaining[0]-- <= 0
                            || (findClosest && (scanRemaining[0] & 63) == 0 && System.nanoTime() > deadlineNs)) {
                        return null;
                    }
                    Hit hit = directOnly
                        ? probeColumnDirect(ox + dx, oy, oz + dz, spec, minYBlock, maxYBlock, deadlineNs, evalBudget)
                        : checkColumn(ox + dx, oy, oz + dz, spec, hasUnknownSurface, hasHydroWater, hasShore,
                            hasBadlands, hasMushroom, hasOcean, hasStandardLand, findClosest,
                            volcanoOnly, landOnly, oceanOnly, bounds, deadlineNs, minYBlock, maxYBlock, evalBudget,
                            minLandTier);
                    if (hit != null) {
                        if (!findClosest) return hit;
                        best.update(dSq, hit);
                    } else if (findClosest && !directOnly && curStep >= 128 && bounds.minH() >= 120.0
                            && spec.targetZones().contains(ClimateZone.GROVE)) {
                        double hMParent = MacroTerrain.heightMacro(ox + dx, oz + dz);
                        if (hMParent >= 88.0
                                && (MacroClimate.temperatureAtHeight(ox + dx, oz + dz, 63.0)
                                    - 0.143 * Math.max(0.0, hMParent + 140.0 - 63.0) - 4.0 <= bounds.maxT()
                                    || hasNearbyVolcano(ox + dx, oz + dz))) {
                            int sx64 = dx >= 0 ? -64 : 64;
                            int sz64 = dz >= 0 ? -64 : 64;
                            int[][] subPts = {
                                {dx + sx64, dz},
                                {dx, dz + sz64},
                                {dx + sx64, dz + sz64}
                            };
                            for (int[] sp : subPts) {
                                if (evalBudget[0] <= 0) break;
                                double subDSq = (double) sp[0] * sp[0] + (double) sp[1] * sp[1];
                                if (subDSq >= best.distSq) continue;
                                Hit subHit = checkColumn(ox + sp[0], oy, oz + sp[1], spec, hasUnknownSurface,
                                    hasHydroWater, hasShore, hasBadlands, hasMushroom, hasOcean, hasStandardLand,
                                    findClosest, volcanoOnly, landOnly, oceanOnly, bounds, deadlineNs,
                                    minYBlock, maxYBlock, evalBudget, minLandTier);
                                if (subHit != null) {
                                    best.update(subDSq, subHit);
                                }
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private static double zoneMinTempBound(ClimateZone z) {
        return switch (z) {
            case WARM_OCEAN, MANGROVE_SWAMP -> 18.0;
            case GREAT_MARSH -> 2.0;
            case RIVER -> -1.5;
            case SWAMP -> 0.0;
            case BEACH -> -3.0;
            case BOREAL_BOG -> -4.0;
            case OLD_GROWTH_BIRCH_FOREST -> -1.0;
            case DARK_FOREST -> 6.5;
            case CHERRY_GROVE -> 3.5;
            case BAMBOO_JUNGLE, JUNGLE, SPARSE_JUNGLE -> 15.5;
            case DESERT -> 14.5;
            case TEMPERATE_STEPPE -> 1.5;
            case SUNFLOWER_PLAINS -> 12.5;
            case SAVANNA, SAVANNA_PLATEAU, WINDSWEPT_SAVANNA, LUKEWARM_OCEAN, DEEP_LUKEWARM_OCEAN -> 11.5;
            case KELP_FOREST_OCEAN -> 0.5;
            case HYDROTHERMAL_RIDGE_OCEAN -> -3.5;
            case REDWOOD_FOREST -> 6.5;
            case FLOWER_FOREST -> 9.5;
            case WINDSWEPT_GRAVELLY_HILLS -> 1.5;
            case GROVE -> -16.0;
            default -> Double.NEGATIVE_INFINITY;
        };
    }

    private static double zoneMaxTempBound(ClimateZone z) {
        return switch (z) {
            case ICE_SPIKES -> -15.0;
            case SNOWY_PLAINS -> -4.0;
            case FROZEN_PEAKS -> -11.0;
            case JAGGED_PEAKS -> -6.0;
            case SNOWY_SLOPES -> -1.5;
            case GROVE -> -2.0;
            case SNOWY_TAIGA -> -1.5;
            case FROZEN_OCEAN, DEEP_FROZEN_OCEAN -> -1.5;
            case SNOWY_BEACH -> -1.0;
            case BOREAL_BOG -> 9.0;
            case GREAT_MARSH -> 33.5;
            case FROZEN_RIVER -> 0.8;
            case PERIGLACIAL_BARRENS -> 0.5;
            case SWAMP -> 25.5;
            case OLD_GROWTH_BIRCH_FOREST -> 18.5;
            case DARK_FOREST -> 22.0;
            case CHERRY_GROVE -> 16.5;
            case FLOWER_FOREST -> 21.5;
            case SUNFLOWER_PLAINS -> 18.0;
            case TUNDRA, FOREST_TUNDRA -> 4.0;
            case COLD_OCEAN, DEEP_COLD_OCEAN -> 4.5;
            case KELP_FOREST_OCEAN -> 14.5;
            case WINDSWEPT_HILLS, WINDSWEPT_GRAVELLY_HILLS, WINDSWEPT_FOREST -> 8.5;
            case REDWOOD_FOREST -> 15.5;
            case TEMPERATE_STEPPE -> 16.0;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    private static double zoneMinHeightBound(ClimateZone z) {
        return switch (z) {
            case FROZEN_PEAKS, JAGGED_PEAKS, GROVE, STONY_PEAKS -> 120.0;
            case CHERRY_GROVE -> 95.0;
            case WINDSWEPT_GRAVELLY_HILLS -> 85.0;
            case KELP_FOREST_OCEAN -> 10.0;
            default -> Double.NEGATIVE_INFINITY;
        };
    }

    private static double zoneMaxHeightBound(ClimateZone z) {
        return switch (z) {
            case KELP_FOREST_OCEAN -> 72.0;
            case HYDROTHERMAL_RIDGE_OCEAN -> 60.0;
            case ABYSSAL_TRENCH_OCEAN -> -15.0;
            case BEACH, SNOWY_BEACH -> 74.0;
            case STONY_SHORE -> 215.0;
            case SWAMP, MANGROVE_SWAMP -> 155.0;
            case BOREAL_BOG -> 120.0;
            case GREAT_MARSH -> 125.0;
            case REDWOOD_FOREST -> 185.0;
            case SUNFLOWER_PLAINS, OLD_GROWTH_BIRCH_FOREST, FLOWER_FOREST -> 145.0;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    private static double zoneMinPrecipBound(ClimateZone z) {
        return switch (z) {
            case BOREAL_BOG -> 0.42;
            case DARK_FOREST, FLOWER_FOREST -> 0.38;
            case CHERRY_GROVE -> 0.36;
            case GROVE -> 0.34;
            case OLD_GROWTH_BIRCH_FOREST, WINDSWEPT_GRAVELLY_HILLS -> 0.22;
            default -> Double.NEGATIVE_INFINITY;
        };
    }

    private static double zoneMaxPrecipBound(ClimateZone z) {
        return switch (z) {
            case DESERT -> 0.28;
            case ICE_SPIKES -> 0.42;
            case SUNFLOWER_PLAINS -> 0.46;
            case OLD_GROWTH_BIRCH_FOREST -> 0.55;
            case FLOWER_FOREST -> 0.78;
            case CHERRY_GROVE -> 0.82;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    private static double zoneMinVBound(ClimateZone z) {
        return switch (z) {
            case SUNFLOWER_PLAINS, CHERRY_GROVE -> 0.76;
            case MEADOW -> 0.56;
            case REDWOOD_FOREST -> 0.42;
            case FLOWER_FOREST -> 0.26;
            default -> Double.NEGATIVE_INFINITY;
        };
    }

    private static double zoneMaxVBound(ClimateZone z) {
        return switch (z) {
            case OLD_GROWTH_BIRCH_FOREST -> 0.16;
            case FLOWER_FOREST -> 0.42;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    private static Hit probeColumnDirect(int wx, int oy, int wz, SearchSpec spec,
                                         int minYBlock, int maxYBlock, long deadlineNs, int[] evalBudget) {
        if (System.nanoTime() > deadlineNs) {
            evalBudget[0] = 0;
            return null;
        }
        evalBudget[0]--;
        ColumnBiomes col = columnAt(wx >> 2, wz >> 2);
        if (spec.hasSurface() && spec.surfaceMatcher().test(col.surface())) {
            int rawSurfY = Math.max(64, (int) Math.ceil(MacroErosion.finalHeight(wx, wz)) + 1);
            int ySurf = Math.max(minYBlock, Math.min(maxYBlock, rawSurfY));
            return new Hit(wx, ySurf, wz, col.surface(), 0);
        }
        if (spec.hasCave() && spec.caveMatcher() != null) {
            int[] matchedCave = spec.caveMatcher().match(col, oy, minYBlock, maxYBlock);
            if (matchedCave != null) {
                return new Hit(wx, matchedCave[1], wz, col.surface(), matchedCave[0]);
            }
        }
        return null;
    }

    private static boolean tryProbePoint(double px, double pz, int ox, int oy, int oz, double effRadiusSq,
                                         SearchSpec spec, int minYBlock, int maxYBlock,
                                         long deadlineNs, int[] probeBudget, BestHit best) {
        if (probeBudget[0] <= 0) return false;
        int wx = (int) Math.floor(px);
        int wz = (int) Math.floor(pz);
        double dSq = (double) (wx - ox) * (wx - ox) + (double) (wz - oz) * (wz - oz);
        if (dSq > effRadiusSq || dSq >= best.distSq) return false;
        Hit hit = probeColumnDirect(wx, oy, wz, spec, minYBlock, maxYBlock, deadlineNs, probeBudget);
        if (hit != null) {
            best.update(dSq, hit);
            return true;
        }
        return false;
    }

    private static double cellMinDistSq(int ox, int oz, int cellX, int cellZ, int cellSize) {
        double minX = cellX * (double) cellSize;
        double minZ = cellZ * (double) cellSize;
        double dx = ox < minX ? (minX - ox) : (ox > minX + cellSize ? (ox - (minX + cellSize)) : 0.0);
        double dz = oz < minZ ? (minZ - oz) : (oz > minZ + cellSize ? (oz - (minZ + cellSize)) : 0.0);
        return dx * dx + dz * dz;
    }

    @FunctionalInterface
    private interface CellVisitor {
        void visit(int cx, int cz);
    }

    private static void visitCellsExpanding(int ox, int oz, int effRadius, int cellSize, long deadlineNs,
                                            int[] probeBudget, BestHit best, CellVisitor visitor) {
        int c0x = Math.floorDiv(ox, cellSize);
        int c0z = Math.floorDiv(oz, cellSize);
        int maxRing = Math.floorDiv(effRadius, cellSize) + 1;
        double effRadiusSq = (double) effRadius * effRadius;
        for (int r = 0; r <= maxRing; r++) {
            double ringMinDist = Math.max(0.0, (r - 1.0) * cellSize);
            double ringMinSq = ringMinDist * ringMinDist;
            if (ringMinSq >= best.distSq || ringMinSq > effRadiusSq) break;
            if (probeBudget[0] <= 0 || System.nanoTime() > deadlineNs) break;
            if (r == 0) {
                if (cellMinDistSq(ox, oz, c0x, c0z, cellSize) < Math.min(best.distSq, effRadiusSq)) {
                    visitor.visit(c0x, c0z);
                }
                continue;
            }
            for (int off = 0; off <= r; off++) {
                int maxSign = (off == 0) ? 1 : 2;
                for (int os = 0; os < maxSign; os++) {
                    int v = (os == 0) ? off : -off;
                    for (int s = 0; s < 2; s++) {
                        int cx = c0x + v, cz = c0z + ((s == 0) ? -r : r);
                        if (probeBudget[0] <= 0 || System.nanoTime() > deadlineNs) return;
                        if (cellMinDistSq(ox, oz, cx, cz, cellSize) < Math.min(best.distSq, effRadiusSq)) {
                            visitor.visit(cx, cz);
                        }
                    }
                    if (off < r) {
                        for (int s = 0; s < 2; s++) {
                            int cx = c0x + ((s == 0) ? -r : r), cz = c0z + v;
                            if (probeBudget[0] <= 0 || System.nanoTime() > deadlineNs) return;
                            if (cellMinDistSq(ox, oz, cx, cz, cellSize) < Math.min(best.distSq, effRadiusSq)) {
                                visitor.visit(cx, cz);
                            }
                        }
                    }
                }
            }
        }
    }

    /** 定位器 A：大泽湿地（水文大泽盆地 + 湖口三角洲）。 */
    private static void locateGreatMarsh(int ox, int oy, int oz, int effRadius, SearchSpec spec,
                                         int minYBlock, int maxYBlock, long deadlineNs, int[] probeBudget, BestHit best) {
        double effRadiusSq = (double) effRadius * effRadius;
        double[][] marshOffsets = {
            {0.0, 0.0}, {24.0, 0.0}, {-24.0, 0.0}, {0.0, 24.0}, {0.0, -24.0},
            {48.0, 0.0}, {-48.0, 0.0}, {0.0, 48.0}, {0.0, -48.0}, {32.0, 32.0}, {-32.0, -32.0}
        };
        double[][] deltaOffsets = {
            {0.0, 0.0},
            {16.0, 0.0}, {-16.0, 0.0}, {0.0, 16.0}, {0.0, -16.0},
            {16.0, 16.0}, {-16.0, 16.0}, {16.0, -16.0}, {-16.0, -16.0},
            {24.0, 0.0}, {-24.0, 0.0}, {0.0, 24.0}, {0.0, -24.0},
            {24.0, 16.0}, {-24.0, 16.0}, {24.0, -16.0}, {-24.0, -16.0},
            {16.0, 24.0}, {-16.0, 24.0}, {16.0, -24.0}, {-16.0, -24.0},
            {32.0, 0.0}, {-32.0, 0.0}, {0.0, 32.0}, {0.0, -32.0}
        };
        // Pass 1: prioritize fast marshCellAt basins so slow lakeMouthAt scans never starve nearby Great Marshes
        visitCellsExpanding(ox, oz, effRadius, 512, deadlineNs, probeBudget, best, (cx, cz) -> {
            double ccx = cx * 512.0 + 256.0;
            double ccz = cz * 512.0 + 256.0;
            double hM = MacroTerrain.heightMacro(ccx, ccz);
            if (hM < 25.0 || hM > 155.0) return;
            double tSea = MacroClimate.temperatureAtHeight(ccx, ccz, 63.0);
            if (tSea < -1.0 || tSea > 36.5) return;

            if (MacroHydro.marshCellAt(cx, cz) != null) {
                double[] sum = MacroErosion.greatMarshCellSummary(cx, cz);
                if (sum != null) {
                    for (double[] off : marshOffsets) {
                        double px = sum[0] + off[0];
                        double pz = sum[1] + off[1];
                        int wx = (int) Math.floor(px);
                        int wz = (int) Math.floor(pz);
                        double dSq = (double) (wx - ox) * (wx - ox) + (double) (wz - oz) * (wz - oz);
                        if (dSq > effRadiusSq || dSq >= best.distSq) continue;
                        if (!spec.hasCave() && spec.hasSurface() && spec.surfaceMatcher().test(ClimateZone.GREAT_MARSH)) {
                            double qwx = (wx >> 2) * 4.0;
                            double qwz = (wz >> 2) * 4.0;
                            boolean landOrInland = MacroTerrain.height(qwx, qwz) >= 63.0 || MacroHydro.inlandSea(qwx, qwz);
                            if (landOrInland) {
                                double[] gm = MacroErosion.greatMarshInfo(qwx, qwz);
                                if (gm != null && gm[0] >= 0.25) {
                                    double hBase = MacroErosion.softTopCap(MacroErosion.baseFinalHeight(qwx, qwz));
                                    double qwl = MacroHydro.waterLevel(qwx, qwz);
                                    double qwlBed = MacroHydro.waterLevelForBed(qwx, qwz, hBase);
                                    boolean fastOk = false;
                                    double yRef = hBase;
                                    if (Double.isNaN(qwl) && Double.isNaN(qwlBed)
                                            && MacroHydro.riverEdgeDistance(qwx, qwz) > 4.0
                                            && Double.isNaN(MacroHydro.lakeWaterLevel(qwx, qwz))) {
                                        double gmT = MacroClimate.temperatureAtHeight(qwx, qwz, hBase);
                                        fastOk = gmT >= 3.5 && gmT <= 32.0;
                                    } else if (!Double.isNaN(qwlBed) && hBase < qwlBed - 0.35
                                            && gm.length >= 6 && gm[5] > 0.5 && gm[0] >= 0.85 && gm[2] <= 0.0) {
                                        double tWl = MacroClimate.temperatureAtHeight(qwx, qwz, qwlBed);
                                        fastOk = tWl >= 3.5 && tWl <= 32.0;
                                        yRef = Math.max(hBase, qwlBed);
                                    }
                                    if (fastOk) {
                                        int rawSurfY = Math.max(64, (int) Math.ceil(yRef) + 1);
                                        int ySurf = Math.max(minYBlock, Math.min(maxYBlock, rawSurfY));
                                        best.update(dSq, new Hit(wx, ySurf, wz, ClimateZone.GREAT_MARSH, 0));
                                        return;
                                    }
                                }
                            }
                        }
                        if (tryProbePoint(px, pz, ox, oy, oz, effRadiusSq,
                                spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                            return;
                        }
                    }
                }
            }
        });
        // Pass 2: check lake-mouth lacustrine deltas only within remaining search radius and humid bands
        if (probeBudget[0] > 0 && System.nanoTime() <= deadlineNs) {
            int deltaRad = Double.isFinite(best.distSq)
                ? Math.min(effRadius, (int) Math.ceil(Math.sqrt(best.distSq)))
                : effRadius;
            visitCellsExpanding(ox, oz, deltaRad, 512, deadlineNs, probeBudget, best, (cx, cz) -> {
                double ccx = cx * 512.0 + 256.0;
                double ccz = cz * 512.0 + 256.0;
                double hM = MacroTerrain.heightMacro(ccx, ccz);
                if (hM < 25.0 || hM > 155.0) return;
                double tSea = MacroClimate.temperatureAtHeight(ccx, ccz, 63.0);
                if (tSea < -1.0 || tSea > 33.0) return;
                if (MacroClimate.precipitation(ccx, ccz) < 0.16) return;
                double[] lm = MacroHydro.lakeMouthAt(cx, cz);
                if (lm != null && MacroClimate.precipitation(lm[0], lm[1]) >= 0.32) {
                    double lmH = MacroTerrain.height(lm[0], lm[1]);
                    if (lmH >= 60.0 && lmH <= 104.0) {
                        double lmT = MacroClimate.temperatureAtHeight(lm[0], lm[1], Math.max(63.0, lmH));
                        if (lmT >= 3.0 && lmT <= 29.0) {
                            for (double[] off : deltaOffsets) {
                                double px = lm[0] + off[0], pz = lm[1] + off[1];
                                double[] ldi = MacroErosion.lacustrineDeltaInfo(px, pz);
                                if (ldi == null || ldi[0] >= 1.15) continue;
                                if (tryProbePoint(px, pz, ox, oy, oz, effRadiusSq,
                                        spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                                    return;
                                }
                            }
                        }
                    }
                }
            });
        }
    }

    /** 定位器 B：河流与冻河（直取 512 格单元常流河道中心点）。 */
    private static void locateRiver(int ox, int oy, int oz, int effRadius, boolean wantRiver, boolean wantFrozenRiver,
                                    SearchSpec spec, int minYBlock, int maxYBlock, long deadlineNs,
                                    int[] probeBudget, BestHit best) {
        double effRadiusSq = (double) effRadius * effRadius;
        double[][] smallOffsets = {{0.0, 0.0}, {4.0, 0.0}, {-4.0, 0.0}, {0.0, 4.0}, {0.0, -4.0}, {8.0, 8.0}, {-8.0, -8.0}};
        visitCellsExpanding(ox, oz, effRadius, 512, deadlineNs, probeBudget, best, (cx, cz) -> {
            double ccx = cx * 512.0 + 256.0;
            double ccz = cz * 512.0 + 256.0;
            double hM = MacroTerrain.heightMacro(ccx, ccz);
            double maxCorner = hM;
            if (hM < 30.0 || (wantFrozenRiver && !wantRiver)) {
                maxCorner = Math.max(maxCorner, MacroTerrain.heightMacro(ccx - 220.0, ccz - 220.0));
                maxCorner = Math.max(maxCorner, MacroTerrain.heightMacro(ccx + 220.0, ccz - 220.0));
                maxCorner = Math.max(maxCorner, MacroTerrain.heightMacro(ccx - 220.0, ccz + 220.0));
                maxCorner = Math.max(maxCorner, MacroTerrain.heightMacro(ccx + 220.0, ccz + 220.0));
                if (hM < 30.0 && maxCorner < 50.0) return;
            }
            double tSea = MacroClimate.temperatureAtHeight(ccx, ccz, 63.0);
            if (wantRiver && !wantFrozenRiver && tSea + 9.0 < -1.5) return;
            if (wantFrozenRiver && !wantRiver) {
                double hCeil = Math.max(63.0, maxCorner + 40.0);
                if (tSea - 0.143 * (hCeil - 63.0) - 4.0 > 0.5) return;
            }
            double[] rs = MacroHydro.riverSampleInCell(cx, cz);
            if (rs == null) return;
            double tWater = MacroClimate.riverTemperatureAtHeight(rs[0], rs[1], rs[2]);
            if (wantFrozenRiver && !wantRiver && tWater > 2.6) return;
            if (wantRiver && !wantFrozenRiver && tWater < -2.8) return;
            for (double[] off : smallOffsets) {
                double px = rs[0] + off[0];
                double pz = rs[1] + off[1];
                int wx = (int) Math.floor(px);
                int wz = (int) Math.floor(pz);
                double dSq = (double) (wx - ox) * (wx - ox) + (double) (wz - oz) * (wz - oz);
                if (dSq > effRadiusSq || dSq >= best.distSq) continue;
                double qwx = (wx >> 2) * 4.0;
                double qwz = (wz >> 2) * 4.0;
                double qwl = MacroHydro.waterLevel(qwx, qwz);
                if (Double.isNaN(qwl)) continue;
                if (MacroTerrain.height(qwx, qwz) < 63.0 && !MacroHydro.inlandSea(qwx, qwz)) continue;
                double qt = MacroClimate.riverTemperatureAtHeight(qwx, qwz, MacroClimate.voxelWaterCenterY(qwl));
                if (wantFrozenRiver && !wantRiver && qt >= 0.0) continue;
                if (wantRiver && !wantFrozenRiver && qt < 0.0) continue;
                if (!spec.hasCave() && spec.hasSurface()
                        && !MacroTerrain.inActiveVolcanoCore(qwx, qwz, 128.0)
                        && MacroTerrain.calderaAt(qwx, qwz) == null) {
                    double hBase = MacroErosion.softTopCap(MacroErosion.baseFinalHeight(qwx, qwz));
                    double qwlBed = MacroHydro.waterLevelForBed(qwx, qwz, hBase);
                    if (!Double.isNaN(qwlBed) && hBase < qwlBed - 0.35
                            && MacroClimate.isVoxelSubmerged(hBase, qwlBed)
                            && MacroHydro.riverEdgeDistance(qwx, qwz) <= 0.0) {
                        double qtBed = MacroClimate.riverTemperatureAtHeight(qwx, qwz, MacroClimate.voxelWaterCenterY(qwlBed));
                        ClimateZone zFast = qtBed < 0.0 ? ClimateZone.FROZEN_RIVER : ClimateZone.RIVER;
                        if (zFast == ClimateZone.RIVER && qtBed >= 3.5 && qtBed <= 32.5) {
                            double[] gm = MacroErosion.greatMarshInfo(qwx, qwz);
                            if (gm != null && gm.length >= 6 && gm[5] > 0.5 && gm[0] >= 0.85 && gm[2] <= 0.0) {
                                zFast = ClimateZone.GREAT_MARSH;
                            }
                        }
                        if (spec.surfaceMatcher().test(zFast)) {
                            int rawSurfY = Math.max(64, (int) Math.ceil(Math.max(hBase, qwlBed)) + 1);
                            int ySurf = Math.max(minYBlock, Math.min(maxYBlock, rawSurfY));
                            best.update(dSq, new Hit(wx, ySurf, wz, zFast, 0));
                            return;
                        }
                        continue;
                    }
                }
                if (tryProbePoint(px, pz, ox, oy, oz, effRadiusSq,
                        spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                    return;
                }
            }
        });
    }

    /** 定位器 C：沼泽与红树林沼泽（河口三角洲、河漫滩、平缓湿润海岸、高湿低地）。 */
    private static void locateSwampOrMangrove(int ox, int oy, int oz, int effRadius, boolean wantSwamp, boolean wantMangrove,
                                              SearchSpec spec, int minYBlock, int maxYBlock, long deadlineNs,
                                              int[] probeBudget, BestHit best) {
        double effRadiusSq = (double) effRadius * effRadius;
        double[][] deltaOffsets = {
            {0.0, 0.0}, {24.0, 0.0}, {-24.0, 0.0}, {0.0, 24.0}, {0.0, -24.0},
            {48.0, 0.0}, {-48.0, 0.0}, {0.0, 48.0}, {0.0, -48.0}, {24.0, 24.0}, {-24.0, -24.0}
        };
        visitCellsExpanding(ox, oz, effRadius, 512, deadlineNs, probeBudget, best, (cx, cz) -> {
            double ccx = cx * 512.0 + 256.0;
            double ccz = cz * 512.0 + 256.0;
            double hM = MacroTerrain.heightMacro(ccx, ccz);
            if (hM < 10.0 || hM > 190.0) return;

            double tSea = MacroClimate.temperatureAtHeight(ccx, ccz, 63.0);
            if (!wantSwamp && wantMangrove && tSea < 15.0) return;
            if (wantSwamp && !wantMangrove && tSea > 29.0) return;

            double hC = MacroTerrain.height(ccx, ccz);
            double x0 = cx * 512.0 + 32.0, z0 = cz * 512.0 + 32.0;
            double x1 = cx * 512.0 + 480.0, z1 = cz * 512.0 + 480.0;
            double h00 = MacroTerrain.height(x0, z0), h10 = MacroTerrain.height(x1, z0);
            double h01 = MacroTerrain.height(x0, z1), h11 = MacroTerrain.height(x1, z1);
            double minH = Math.min(hC, Math.min(Math.min(h00, h10), Math.min(h01, h11)));
            double maxH = Math.max(hC, Math.max(Math.max(h00, h10), Math.max(h01, h11)));
            if (maxH < 61.5 || minH > 145.0) return;

            double[] mo = MacroHydro.mouthAt(cx, cz);
            if (mo != null) {
                for (double[] off : deltaOffsets) {
                    if (tryProbePoint(mo[0] + off[0], mo[1] + off[1], ox, oy, oz, effRadiusSq,
                            spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                        return;
                    }
                }
            }
            double pClim = MacroClimate.precipitation(ccx, ccz);
            if (wantSwamp && minH <= 88.0 && pClim >= 0.36 && tSea >= 2.0 && tSea <= 26.5) {
                double[] rs = MacroHydro.riverSampleInCell(cx, cz);
                if (rs != null) {
                    for (double rad : new double[]{18.0, 34.0}) {
                        for (int k = 0; k < 8; k++) {
                            double a = k * (Math.PI * 0.25);
                            double px = rs[0] + rad * Math.cos(a);
                            double pz = rs[1] + rad * Math.sin(a);
                            if (MacroClimate.floodplainSwampNoise(px, pz) > 0.0
                                    && tryProbePoint(px, pz, ox, oy, oz, effRadiusSq, spec,
                                        minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                                return;
                            }
                        }
                    }
                }
            }
            if (minH < 63.0 && maxH >= 63.0 && pClim >= 0.16) {
                double[][] verts = {{ccx, ccz, hC}, {x0, z0, h00}, {x1, z0, h10}, {x0, z1, h01}, {x1, z1, h11}};
                for (int i = 1; i < verts.length; i++) {
                    if ((verts[0][2] < 63.0) == (verts[i][2] < 63.0)) continue;
                    double[] seaPt = verts[0][2] < 63.0 ? verts[0] : verts[i];
                    double[] landPt = verts[0][2] < 63.0 ? verts[i] : verts[0];
                    double ax = seaPt[0], az = seaPt[1], bx = landPt[0], bz = landPt[1];
                    for (int it = 0; it < 6; it++) {
                        double mx = 0.5 * (ax + bx), mz = 0.5 * (az + bz);
                        if (MacroTerrain.height(mx, mz) < 63.0) { ax = mx; az = mz; }
                        else { bx = mx; bz = mz; }
                    }
                    double vx = bx - seaPt[0], vz = bz - seaPt[1];
                    double len = Math.hypot(vx, vz);
                    double ux = len > 1e-6 ? vx / len : 1.0, uz = len > 1e-6 ? vz / len : 0.0;
                    for (double dIn : new double[]{4.0, 12.0, -6.0, 20.0}) {
                        if (tryProbePoint(bx + dIn * ux, bz + dIn * uz, ox, oy, oz, effRadiusSq,
                                spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                            return;
                        }
                    }
                    break;
                }
            }
            if (minH <= 84.0 && pClim >= 0.68) {
                for (double[] pt : new double[][]{{ccx, ccz}, {ccx - 96, ccz}, {ccx + 96, ccz}, {ccx, ccz - 96}, {ccx, ccz + 96}}) {
                    if (tryProbePoint(pt[0], pt[1], ox, oy, oz, effRadiusSq, spec,
                            minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                        return;
                    }
                }
            }
        });
    }

    /** 定位器 D：沙滩、积雪沙滩与石岸（256 格跨海平面边二分精确定位）。 */
    private static void locateShore(int ox, int oy, int oz, int effRadius, boolean wantBeach, boolean wantSnowyBeach,
                                    boolean wantStonyShore, SearchSpec spec, int minYBlock, int maxYBlock,
                                    long deadlineNs, int[] probeBudget, BestHit best) {
        double effRadiusSq = (double) effRadius * effRadius;
        visitCellsExpanding(ox, oz, effRadius, 256, deadlineNs, probeBudget, best, (gx, gz) -> {
            double x0 = gx * 256.0, z0 = gz * 256.0;
            double hM = MacroTerrain.heightMacro(x0 + 128.0, z0 + 128.0);
            if (hM < 10.0 || hM > 190.0) return;

            double tSea = MacroClimate.temperatureAtHeight(x0 + 128.0, z0 + 128.0, 63.0);
            if (wantSnowyBeach && !wantBeach && !wantStonyShore && tSea > 2.5) return;
            if (wantBeach && !wantSnowyBeach && !wantStonyShore && tSea < -6.5) return;

            double x1 = x0 + 256.0, z1 = z0 + 256.0;
            double h00 = MacroTerrain.height(x0, z0), h10 = MacroTerrain.height(x1, z0);
            double h01 = MacroTerrain.height(x0, z1), h11 = MacroTerrain.height(x1, z1);
            boolean anySea = h00 < 63.0 || h10 < 63.0 || h01 < 63.0 || h11 < 63.0;
            boolean anyLand = h00 >= 63.0 || h10 >= 63.0 || h01 >= 63.0 || h11 >= 63.0;
            if (!anySea || !anyLand) return;

            double[][] edges = {
                {x0, z0, h00, x1, z0, h10},
                {x1, z0, h10, x1, z1, h11},
                {x0, z1, h01, x1, z1, h11},
                {x0, z0, h00, x0, z1, h01}
            };
            double[] pushes = wantStonyShore ? new double[]{4.0, 12.0, 22.0, 36.0, -4.0} : new double[]{4.0, 12.0, 20.0, -4.0};
            for (double[] ed : edges) {
                if ((ed[2] < 63.0) == (ed[5] < 63.0)) continue;
                boolean aSea = ed[2] < 63.0;
                double ax = aSea ? ed[0] : ed[3], az = aSea ? ed[1] : ed[4];
                double bx = aSea ? ed[3] : ed[0], bz = aSea ? ed[4] : ed[1];
                double rx = bx - ax, rz = bz - az;
                double len = Math.hypot(rx, rz);
                double ux = len > 1e-6 ? rx / len : 1.0, uz = len > 1e-6 ? rz / len : 0.0;
                double tx = -uz, tz = ux;
                for (int it = 0; it < 6; it++) {
                    double mx = 0.5 * (ax + bx), mz = 0.5 * (az + bz);
                    if (MacroTerrain.height(mx, mz) < 63.0) { ax = mx; az = mz; }
                    else { bx = mx; bz = mz; }
                }
                for (double shift : new double[]{0.0, -24.0, 24.0}) {
                    for (double dIn : pushes) {
                        double px = bx + dIn * ux + shift * tx;
                        double pz = bz + dIn * uz + shift * tz;
                        if (tryProbePoint(px, pz, ox, oy, oz, effRadiusSq, spec,
                                minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                            return;
                        }
                    }
                }
            }
        });
    }

    /** 定位器 E：蘑菇岛（毫秒级直筛 256 格孤立远洋微岛核心格；大范围定位自动放宽半径）。 */
    private static void locateMushroomFields(int ox, int oy, int oz, int effRadius, SearchSpec spec,
                                             int minYBlock, int maxYBlock, long deadlineNs, int[] probeBudget, BestHit best) {
        int mushRadius = effRadius >= 20000 ? Math.max(effRadius, 64000) : effRadius;
        double mushRadiusSq = (double) mushRadius * mushRadius;
        visitCellsExpanding(ox, oz, mushRadius, 256, deadlineNs, probeBudget, best, (mcx, mcz) -> {
            if (!MacroClimate.isMushroomIslandCenterCell(mcx, mcz)) return;
            double xBase = mcx * 256.0;
            double zBase = mcz * 256.0;
            for (int lz = 16; lz < 256; lz += 32) {
                for (int lx = 16; lx < 256; lx += 32) {
                    double px = xBase + lx, pz = zBase + lz;
                    if (MacroTerrain.height(px, pz) >= 64.0
                            && tryProbePoint(px, pz, ox, oy, oz, mushRadiusSq, spec,
                                minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                        return;
                    }
                }
            }
        });
    }

    /** 定位器 F：活/休眠火山与火山海岛（按 1000 格登记窗直接索引；以单座火山坐标去重避免同链共享键互相遮蔽）。 */
    private static void locateVolcano(int ox, int oy, int oz, int effRadius, SearchSpec spec,
                                      int minYBlock, int maxYBlock, long deadlineNs,
                                      int[] probeBudget, BestHit best) {
        EnumSet<ClimateZone> targetZones = spec.targetZones();
        boolean wantActive = targetZones.contains(ClimateZone.ACTIVE_VOLCANO);
        boolean wantExtinct = targetZones.contains(ClimateZone.EXTINCT_VOLCANO);
        boolean wantIsland = targetZones.contains(ClimateZone.VOLCANIC_ISLAND);
        double effRadiusSq = (double) effRadius * effRadius;
        Set<Long> seen = new HashSet<>();

        visitCellsExpanding(ox, oz, effRadius + 800, 1000, deadlineNs, probeBudget, best, (ax, az) -> {
            double cx = (ax + 0.5) * 1000.0;
            double cz = (az + 0.5) * 1000.0;
            for (double[] vo : MacroTerrain.volcanoCandidates(cx, cz)) {
                long siteKey = com.wegener.util.HashKeys.of((int) Math.floor(vo[0]), (int) Math.floor(vo[1]));
                if (!seen.add(siteKey)) continue;
                boolean isCaldera = vo.length > 7 && vo[7] == 2;
                if (isCaldera) continue;
                int kind = MacroTerrain.volcanoKind((int) vo[4]);
                if (kind == MacroTerrain.VOLC_OLD) continue;
                boolean active = kind == MacroTerrain.VOLC_ACTIVE;
                boolean island = vo[5] > 0.5;
                if (active && !(wantActive || (island && wantIsland))) continue;
                if (!active && !wantExtinct) continue;
                double r = vo[2];
                double[] fracs = (island && wantIsland && !wantActive)
                    ? new double[]{0.28, 0.34, 0.40, 0.20}
                    : (active ? new double[]{0.0, 0.08, 0.20, 0.34} : new double[]{0.0, 0.08, 0.16, 0.24});
                for (double frac : fracs) {
                    if (frac == 0.0) {
                        if (tryProbePoint(vo[0], vo[1], ox, oy, oz, effRadiusSq, spec,
                                minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                            break;
                        }
                        continue;
                    }
                    boolean hitOne = false;
                    for (int k = 0; k < 8; k++) {
                        double a = k * (Math.PI * 0.25);
                        if (tryProbePoint(vo[0] + frac * r * Math.cos(a), vo[1] + frac * r * Math.sin(a), ox, oy, oz, effRadiusSq,
                                spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                            hitOne = true;
                        }
                    }
                    if (hitOne) break;
                }
            }
        });
    }

    /** 定位器 F2：黄石型地热破火山口（按 11000 格热点网格直查内盆热泉区）。 */
    private static void locateCaldera(int ox, int oy, int oz, int effRadius, SearchSpec spec,
                                      int minYBlock, int maxYBlock, long deadlineNs,
                                      int[] probeBudget, BestHit best) {
        int calderaRadius = effRadius >= 20000 ? Math.max(effRadius, 120000) : effRadius;
        double calderaRadiusSq = (double) calderaRadius * calderaRadius;
        visitCellsExpanding(ox, oz, calderaRadius + 1500, (int) MacroTerrain.HS_GRID, deadlineNs, probeBudget, best, (gx, gz) -> {
            double[][] chain = MacroTerrain.volcanoChain(gx, gz);
            if (chain.length == 0) return;
            double[] vo = chain[0];
            if (vo.length <= 7 || vo[7] != 2 || MacroTerrain.calderaType(vo) != MacroTerrain.CAL_YELLOWSTONE) return;
            double r = vo[2];
            if (tryProbePoint(vo[0], vo[1], ox, oy, oz, calderaRadiusSq, spec,
                    minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                return;
            }
            for (double frac : new double[]{0.15, 0.35}) {
                boolean hitOne = false;
                for (int k = 0; k < 8; k++) {
                    double a = k * (Math.PI * 0.25);
                    if (tryProbePoint(vo[0] + frac * r * Math.cos(a), vo[1] + frac * r * Math.sin(a), ox, oy, oz, calderaRadiusSq,
                            spec, minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                        hitOne = true;
                    }
                }
                if (hitOne) return;
            }
        });
    }

    /** 定位器 G：恶地三群系（256 格单元内先做 5 点无水文门控，再按 quart 对齐子网格直筛）。 */
    private static void locateBadlands(int ox, int oy, int oz, int effRadius, SearchSpec spec,
                                       int minYBlock, int maxYBlock, long deadlineNs,
                                       int[] probeBudget, BestHit best) {
        EnumSet<ClimateZone> targetZones = spec.targetZones();
        boolean wantBase = targetZones.contains(ClimateZone.BADLANDS);
        boolean wantWooded = targetZones.contains(ClimateZone.WOODED_BADLANDS);
        boolean wantEroded = targetZones.contains(ClimateZone.ERODED_BADLANDS);
        double effRadiusSq = (double) effRadius * effRadius;
        int[] subOffsets = {32, 96, 160, 224};
        double[][] probeCheckPts = {
            {128.0, 128.0}, {64.0, 64.0}, {192.0, 64.0}, {64.0, 192.0}, {192.0, 192.0}
        };
        visitCellsExpanding(ox, oz, effRadius, 256, deadlineNs, probeBudget, best, (cx, cz) -> {
            double x0 = cx * 256.0, z0 = cz * 256.0;
            boolean anyPre = false;
            for (double[] pt : probeCheckPts) {
                double px = x0 + pt[0], pz = z0 + pt[1];
                if (Relief.badlandsPreGate(px, pz, MacroTerrain.height(px, pz))) {
                    anyPre = true;
                    break;
                }
            }
            if (!anyPre) return;
            for (int lz : subOffsets) {
                for (int lx : subOffsets) {
                    if (probeBudget[0] <= 0 || System.nanoTime() > deadlineNs) return;
                    double px = x0 + lx, pz = z0 + lz;
                    double dSq = (px - ox) * (px - ox) + (pz - oz) * (pz - oz);
                    if (dSq > effRadiusSq || dSq >= best.distSq) continue;
                    double hP = MacroTerrain.height(px, pz);
                    if (!Relief.badlandsPreGate(px, pz, hP)) continue;
                    if (!wantBase && wantWooded && !wantEroded
                            && (MacroClimate.woodedBadlandsNoise(px, pz) <= 0.45
                                || MacroClimate.precipitation(px, pz) < 0.14)) {
                        continue;
                    }
                    if (Relief.badlands(px, pz) <= 0.5) continue;
                    if (tryProbePoint(px, pz, ox, oy, oz, effRadiusSq, spec,
                            minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                        return;
                    }
                }
            }
        });
    }

    private static boolean isAlpineZone(ClimateZone z) {
        return switch (z) {
            case GROVE, FROZEN_PEAKS, JAGGED_PEAKS, STONY_PEAKS, SNOWY_SLOPES -> true;
            default -> false;
        };
    }

    /**
     * 定位器 H：高山森林与山地冰雪峰带（512 格高程/温度/降水包围预筛 + 64 格无水文候选点直探），
     * 避免远距稀疏高山（如 GROVE）退化为全环 128 格逐列暴力扫描。
     */
    private static void locateAlpine(int ox, int oy, int oz, int effRadius, SearchSpec spec,
                                     MacroBounds bounds, int minYBlock, int maxYBlock,
                                     long deadlineNs, int[] probeBudget, BestHit best) {
        int searchRadius = Math.max(effRadius, (int) Math.ceil(effRadius * 1.42));
        double probeMaxDSq = (double) searchRadius * searchRadius;
        double minSubH = bounds.minH() >= 120.0 ? 95.0 : 70.0;
        int[] subOffsets = {0, 64, 128, 192, 256, 320, 384, 448};
        double[][] localOffsets = {
            {16.0, 0.0}, {-16.0, 0.0}, {0.0, 16.0}, {0.0, -16.0},
            {16.0, 16.0}, {-16.0, 16.0}, {16.0, -16.0}, {-16.0, -16.0},
            {32.0, 0.0}, {-32.0, 0.0}, {0.0, 32.0}, {0.0, -32.0}
        };
        visitCellsExpanding(ox, oz, searchRadius, 512, deadlineNs, probeBudget, best, (cx, cz) -> {
            double baseX = cx * 512.0;
            double baseZ = cz * 512.0;
            if (baseX + 512.0 < ox - effRadius || baseX > ox + effRadius
                    || baseZ + 512.0 < oz - effRadius || baseZ > oz + effRadius) {
                return;
            }
            double ccx = baseX + 256.0;
            double ccz = baseZ + 256.0;

            double hC = MacroTerrain.heightMacro(ccx, ccz);
            if (hC < 32.0) return;

            double x0 = baseX + 32.0, z0 = baseZ + 32.0;
            double x1 = baseX + 480.0, z1 = baseZ + 480.0;
            double h00 = MacroTerrain.heightMacro(x0, z0);
            double h10 = MacroTerrain.heightMacro(x1, z0);
            double h01 = MacroTerrain.heightMacro(x0, z1);
            double h11 = MacroTerrain.heightMacro(x1, z1);
            double hMax = Math.max(hC, Math.max(Math.max(h00, h10), Math.max(h01, h11)));
            if (hMax < 80.0) return;

            double tSea = MacroClimate.temperatureAtHeight(ccx, ccz, 63.0);
            if (tSea + 9.0 < bounds.minT()) return;
            double lapseCell = tSea >= 14.0 ? 0.120 : 0.143;
            if (bounds.maxT() < 1e9
                    && tSea - lapseCell * Math.max(0.0, hMax + 65.0 - 63.0) - 9.0 > bounds.maxT()) {
                return;
            }

            for (int sx : subOffsets) {
                double px = baseX + sx;
                if (Math.abs(px - ox) > effRadius) continue;
                for (int sz : subOffsets) {
                    double pz = baseZ + sz;
                    if (Math.abs(pz - oz) > effRadius) continue;
                    double dx = px - ox, dz = pz - oz;
                    double dSq = dx * dx + dz * dz;
                    if (dSq >= best.distSq) continue;
                    double hSub = MacroTerrain.heightMacro(px, pz);
                    if (hSub < minSubH) continue;
                    if (bounds.maxT() < 1e9
                            && tSea - lapseCell * Math.max(0.0, hSub + 55.0 - 63.0) - 7.5 > bounds.maxT()) {
                        continue;
                    }
                    if (MacroClimate.landCandidateTierNoHydro(px, pz, spec.targetZones()) > 0) {
                        if (tryProbePoint(px, pz, ox, oy, oz, probeMaxDSq, spec,
                                minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                            return;
                        }
                        for (double[] off : localOffsets) {
                            double qx = px + off[0], qz = pz + off[1];
                            if (Math.abs(qx - ox) > effRadius || Math.abs(qz - oz) > effRadius) continue;
                            if (tryProbePoint(qx, qz, ox, oy, oz, probeMaxDSq, spec,
                                    minYBlock, maxYBlock, deadlineNs, probeBudget, best)) {
                                return;
                            }
                        }
                    }
                }
            }
        });
    }

    private static Hit checkColumn(int wx, int oy, int wz, SearchSpec spec,
                                   boolean hasUnknownSurface, boolean hasHydroWater,
                                   boolean hasShore, boolean hasBadlands, boolean hasMushroom,
                                   boolean hasOcean, boolean hasStandardLand, boolean findClosest,
                                   boolean volcanoOnly, boolean landOnly, boolean oceanOnly,
                                   MacroBounds bounds, long deadlineNs, int minYBlock, int maxYBlock,
                                   int[] evalBudget, int minLandTier) {
        if (volcanoOnly && !hasNearbyVolcano(wx, wz)) return null;
        if (landOnly && MacroTerrain.heightMacro(wx, wz) < 34.0 && !hasNearbyVolcano(wx, wz)) return null;
        if (oceanOnly && MacroTerrain.heightMacro(wx, wz) > 105.0) return null;
        if (!spec.hasSurface() && spec.hasCave() && MacroTerrain.heightMacro(wx, wz) < 28.0 && !hasNearbyVolcano(wx, wz)) return null;

        EnumSet<ClimateZone> targetZones = spec.targetZones();
        if (!findClosest && spec.hasSurface()) {
            evalBudget[0]--;
            ClimateZone fastZone = MacroClimate.classifyMacroFast(wx, wz);
            if (spec.surfaceMatcher().test(fastZone)) {
                int rawSurfY = Math.max(64, (int) Math.ceil(MacroTerrain.height(wx, wz)) + 1);
                int ySurf = Math.max(minYBlock, Math.min(maxYBlock, rawSurfY));
                return new Hit(wx, ySurf, wz, fastZone, 0);
            }
            if (!hasHydroWater && !hasShore && !hasBadlands && !hasMushroom && !hasUnknownSurface && !spec.hasCave()) {
                return null;
            }
        }

        if (!spec.hasCave() && !hasUnknownSurface && spec.hasSurface()) {
            if (bounds.minV() > -1e9 && MacroClimate.regionVariant(wx, wz) + 0.36 < bounds.minV()) {
                return null;
            }
            if (bounds.maxV() < 1e9 && MacroClimate.regionVariant(wx, wz) - 0.23 > bounds.maxV()) {
                return null;
            }
            double hM = Double.NaN;
            if (bounds.minH() > -1e9) {
                hM = MacroTerrain.heightMacro(wx, wz);
                double hMargin = bounds.minH() >= 120.0 ? 50.0 : 85.0;
                if (hM < bounds.minH() - hMargin && !hasNearbyVolcano(wx, wz)) {
                    return null;
                }
            }
            if (bounds.maxH() < 1e9) {
                if (Double.isNaN(hM)) hM = MacroTerrain.heightMacro(wx, wz);
                if (hM > bounds.maxH() + 45.0) {
                    return null;
                }
            }
            double tSea = Double.NaN;
            if (bounds.minT() > -1e9) {
                tSea = MacroClimate.temperatureAtHeight(wx, wz, 63.0);
                if (tSea + 6.5 < bounds.minT()) {
                    return null;
                }
            }
            if (bounds.maxT() < 1e9) {
                if (Double.isNaN(tSea)) tSea = MacroClimate.temperatureAtHeight(wx, wz, 63.0);
                if (Double.isNaN(hM)) hM = MacroTerrain.heightMacro(wx, wz);
                double hCeil = hM + 105.0;
                if (tSea - 0.143 * Math.max(0.0, hCeil - 63.0) - 3.5 > bounds.maxT() && !hasNearbyVolcano(wx, wz)) {
                    return null;
                }
            }
            if (bounds.minP() > 0.34 && MacroClimate.precipitation(wx, wz) + 0.34 < bounds.minP()) {
                return null;
            }
            if (bounds.maxP() < 0.75 && MacroClimate.precipitation(wx, wz) - 0.25 > bounds.maxP()) {
                return null;
            }
        }

        if (findClosest && !hasUnknownSurface) {
            boolean candidate = false;
            if (spec.hasCave() && MacroClimate.caveCandidateNoHydro(wx, wz, spec.hasLush(), spec.hasDrip(), spec.hasDeep())) {
                candidate = true;
            }
            if (!candidate && hasShore) {
                double shoreMaxH = targetZones.contains(ClimateZone.STONY_SHORE) ? 215.0 : 82.0;
                if (MacroTerrain.height(wx, wz) < shoreMaxH && MacroClimate.isNearCoastFast(wx, wz)) {
                    candidate = true;
                }
            }
            if (!candidate && hasBadlands) {
                double hM = MacroTerrain.height(wx, wz);
                if (Relief.badlandsPreGate(wx, wz, hM)) {
                    boolean wantBase = targetZones.contains(ClimateZone.BADLANDS);
                    boolean wantWooded = targetZones.contains(ClimateZone.WOODED_BADLANDS);
                    boolean wantEroded = targetZones.contains(ClimateZone.ERODED_BADLANDS);
                    if (wantBase) {
                        candidate = true;
                    } else if (wantWooded && MacroClimate.precipitation(wx, wz) >= 0.14
                            && MacroClimate.woodedBadlandsNoise(wx, wz) > 0.45) {
                        candidate = true;
                    } else if (wantEroded) {
                        double nh = Relief.noHydroAt(wx, wz, hM);
                        double dh = Math.max(
                            Math.abs(Relief.noHydroAt(wx + 8.0, wz, hM) - Relief.noHydroAt(wx - 8.0, wz, hM)),
                            Math.abs(Relief.noHydroAt(wx, wz + 8.0, hM) - Relief.noHydroAt(wx, wz - 8.0, hM)));
                        if (nh < -0.5 || dh >= 4.0) {
                            candidate = true;
                        }
                    }
                }
            }
            if (!candidate && hasMushroom && MacroClimate.isIsolatedOceanIslandNoHydro(wx, wz)) {
                candidate = true;
            }
            if (!candidate && (hasStandardLand || hasOcean)
                    && MacroClimate.landCandidateTierNoHydro(wx, wz, targetZones) >= minLandTier) {
                candidate = true;
            }
            if (!candidate) {
                return null;
            }
        }

        return probeColumnDirect(wx, oy, wz, spec, minYBlock, maxYBlock, deadlineNs, evalBudget);
    }

    private static boolean hasNearbyVolcano(double wx, double wz) {
        for (double[] vo : MacroTerrain.volcanoCandidates(wx, wz)) {
            if (Math.hypot(wx - vo[0], wz - vo[1]) < 1.35 * vo[2]) return true;
        }
        return false;
    }
}
