package com.wegener.worldgen;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

/**
 * W2 气候群系源（决策0055）：{@code getNoiseBiome} = MacroClimate 分类（纬度温度+迎风/背风降水）
 * → ClimateZone → 预设 JSON 声明的香草群系集。种子生命周期与 MacroTerrain 同（createState 绑定，单主世界假设）。
 * 查询为每 quart 一次：气候按 256 格粗格缓存（MacroClimate），命中路径 = 哈希查找 + 枚举映射。
 */
public final class WegenerBiomeSource extends BiomeSource {

    public static final MapCodec<WegenerBiomeSource> CODEC = RecordCodecBuilder.mapCodec(
        instance -> instance.group(
            RegistryCodecs.homogeneousList(Registries.BIOME).fieldOf("biomes").forGetter(s -> s.biomes),
            RegistryOps.retrieveGetter(Registries.BIOME)
        ).apply(instance, instance.stable(WegenerBiomeSource::fromCodec))
    );

    private final HolderSet<Biome> biomes;
    private final Map<ClimateZone, Holder<Biome>> byZone = new EnumMap<>(ClimateZone.class);
    private final Map<ClimateZone, Holder<Biome>> resolvedByZone = new EnumMap<>(ClimateZone.class);
    private final Holder<Biome> lushCaves;
    private final Holder<Biome> dripstoneCaves;
    private final Holder<Biome> deepDark;
    private final Holder<Biome> fallback;

    private static WegenerBiomeSource fromCodec(HolderSet<Biome> biomes, HolderGetter<Biome> biomeGetter) {
        Map<ResourceLocation, Holder<Biome>> byId = new LinkedHashMap<>();
        for (Holder<Biome> holder : biomes) {
            holder.unwrapKey().ifPresent(k -> byId.putIfAbsent(k.location(), holder));
        }
        int initialCount = byId.size();
        for (ClimateZone zone : ClimateZone.values()) {
            addIfMissing(byId, biomeGetter, zone.biomeKey);
        }
        addIfMissing(byId, biomeGetter, "minecraft:lush_caves");
        addIfMissing(byId, biomeGetter, "minecraft:dripstone_caves");
        addIfMissing(byId, biomeGetter, "minecraft:deep_dark");
        HolderSet<Biome> effective = byId.size() == initialCount
            ? biomes
            : HolderSet.direct(List.copyOf(byId.values()));
        return new WegenerBiomeSource(effective);
    }

    private static void addIfMissing(Map<ResourceLocation, Holder<Biome>> byId,
                                     HolderGetter<Biome> biomeGetter, String id) {
        ResourceLocation rl = ResourceLocation.parse(id);
        if (byId.containsKey(rl)) return;
        biomeGetter.get(ResourceKey.create(Registries.BIOME, rl)).ifPresent(ref -> byId.put(rl, ref));
    }

    public WegenerBiomeSource(HolderSet<Biome> biomes) {
        this.biomes = biomes;
        Holder<Biome> lush = null, drip = null, deep = null;
        for (Holder<Biome> holder : biomes) {
            var opt = holder.unwrapKey();
            if (opt.isEmpty()) continue;
            String id = opt.get().location().toString();
            if ("minecraft:lush_caves".equals(id)) lush = holder;
            else if ("minecraft:dripstone_caves".equals(id)) drip = holder;
            else if ("minecraft:deep_dark".equals(id)) deep = holder;
            for (ClimateZone zone : ClimateZone.values()) {
                if (id.equals(zone.biomeKey) && !byZone.containsKey(zone)) {
                    byZone.put(zone, holder);
                }
            }
        }
        this.lushCaves = lush;
        this.dripstoneCaves = drip;
        this.deepDark = deep;
        this.fallback = byZone.getOrDefault(ClimateZone.PLAINS, biomes.iterator().next());
        for (ClimateZone zone : ClimateZone.values()) {
            resolvedByZone.put(zone, resolveHolder(zone));
        }
    }

    private Holder<Biome> resolveHolder(ClimateZone zone) {
        Holder<Biome> direct = byZone.get(zone);
        if (direct != null) return direct;
        ClimateZone[] alts = switch (zone) {
            case KELP_FOREST_OCEAN -> new ClimateZone[]{ClimateZone.COLD_OCEAN, ClimateZone.OCEAN};
            case HYDROTHERMAL_RIDGE_OCEAN -> new ClimateZone[]{ClimateZone.DEEP_OCEAN, ClimateZone.OCEAN};
            case ABYSSAL_TRENCH_OCEAN -> new ClimateZone[]{ClimateZone.DEEP_COLD_OCEAN, ClimateZone.DEEP_OCEAN, ClimateZone.OCEAN};
            case FROZEN_RIVER -> new ClimateZone[]{ClimateZone.RIVER};
            case FOREST_TUNDRA, TUNDRA, PERIGLACIAL_BARRENS -> new ClimateZone[]{ClimateZone.SNOWY_PLAINS, ClimateZone.SNOWY_TAIGA};
            case BOREAL_BOG -> new ClimateZone[]{ClimateZone.TAIGA, ClimateZone.SWAMP};
            case GREAT_MARSH -> new ClimateZone[]{ClimateZone.SWAMP, ClimateZone.PLAINS};
            case REDWOOD_FOREST -> new ClimateZone[]{ClimateZone.OLD_GROWTH_SPRUCE_TAIGA, ClimateZone.TAIGA};
            case ACTIVE_VOLCANO, EXTINCT_VOLCANO, GEOTHERMAL_CALDERA, VOLCANIC_ISLAND -> new ClimateZone[]{ClimateZone.STONY_PEAKS};
            default -> isOceanZone(zone) ? new ClimateZone[]{ClimateZone.OCEAN} : new ClimateZone[0];
        };
        for (ClimateZone alt : alts) {
            Holder<Biome> h = byZone.get(alt);
            if (h != null) return h;
        }
        return fallback;
    }

    public Holder<Biome> holderForZone(ClimateZone zone) {
        return resolvedByZone.getOrDefault(zone, fallback);
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    private record ColumnBiomes(ClimateZone surface, byte caveKind, int caveMaxQ, int deepMaxQ) {}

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

    private static final java.util.concurrent.atomic.AtomicLong CLEAR_GEN = new java.util.concurrent.atomic.AtomicLong(1L);
    private static final ThreadLocal<ThreadColCache> COL_CACHE = ThreadLocal.withInitial(ThreadColCache::new);

    public static void clearState() {
        CLEAR_GEN.incrementAndGet();
    }

    private ColumnBiomes columnAt(int qx, int qz) {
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

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        ColumnBiomes col = columnAt(x, z);
        if (y <= col.deepMaxQ() && deepDark != null) return deepDark;
        if (y <= col.caveMaxQ()) {
            if (col.caveKind() == 1 && y >= -4 && lushCaves != null) return lushCaves;
            if (col.caveKind() == 2 && dripstoneCaves != null) return dripstoneCaves;
        }
        return holderForZone(col.surface());
    }

    @Override
    public Pair<BlockPos, Holder<Biome>> findClosestBiome3d(BlockPos origin, int radius, int horizontalStep, int verticalStep,
                                                            Predicate<Holder<Biome>> predicate, Climate.Sampler sampler,
                                                            LevelReader level) {
        int effRadius = radius >= 3200 ? Math.max(radius, 20000) : radius;
        int nearStep = Math.max(32, Math.min(64, horizontalStep));
        return searchBiomeRing(origin.getX(), origin.getY(), origin.getZ(), effRadius, nearStep, true,
            predicate, null, level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
    }

    @Override
    public Pair<BlockPos, Holder<Biome>> findBiomeHorizontal(int x, int y, int z, int radius, int increment,
                                                             Predicate<Holder<Biome>> predicate, RandomSource random,
                                                             boolean findClosest, Climate.Sampler sampler) {
        int effRadius = radius >= 3200 ? Math.max(radius, 20000) : radius;
        int nearStep = Math.max(16, Math.min(64, increment * 4));
        return searchBiomeRing(x, y, z, effRadius, nearStep, findClosest, predicate, random, -64, 511);
    }

    private Pair<BlockPos, Holder<Biome>> searchBiomeRing(int ox, int oy, int oz, int effRadius, int nearStep,
                                                          boolean findClosest, Predicate<Holder<Biome>> predicate,
                                                          RandomSource random, int minYBlock, int maxYBlock) {
        Set<Holder<Biome>> targets = new HashSet<>();
        for (Holder<Biome> holder : possibleBiomes()) {
            if (predicate.test(holder)) targets.add(holder);
        }
        if (targets.isEmpty()) return null;

        boolean hasLush = lushCaves != null && targets.contains(lushCaves);
        boolean hasDrip = dripstoneCaves != null && targets.contains(dripstoneCaves);
        boolean hasDeep = deepDark != null && targets.contains(deepDark);
        boolean hasCave = hasLush || hasDrip || hasDeep;
        boolean hasSurface = false;
        boolean allOcean = true;
        boolean allLand = true;
        boolean allVolcano = true;
        boolean hasUnknownSurface = false;
        EnumSet<ClimateZone> targetZones = EnumSet.noneOf(ClimateZone.class);

        for (Holder<Biome> h : targets) {
            if ((lushCaves != null && h.equals(lushCaves))
                    || (dripstoneCaves != null && h.equals(dripstoneCaves))
                    || (deepDark != null && h.equals(deepDark))) {
                continue;
            }
            hasSurface = true;
            ClimateZone tz = zoneForHolder(h);
            if (tz != null) targetZones.add(tz);
            else hasUnknownSurface = true;
            String id = h.unwrapKey().map(k -> k.location().toString()).orElse("");
            boolean isOcean = id.contains("ocean");
            if (!isOcean) allOcean = false;
            if (isOcean || id.contains("river")) allLand = false;
            boolean isVolc = "wegener:active_volcano".equals(id)
                || "wegener:extinct_volcano".equals(id)
                || "wegener:geothermal_caldera".equals(id)
                || "wegener:volcanic_island".equals(id);
            if (!isVolc) allVolcano = false;
        }

        boolean oceanOnly = !hasCave && hasSurface && allOcean;
        boolean landOnly = (hasSurface && allLand) || (!hasSurface && hasCave);
        boolean volcanoOnly = !hasCave && hasSurface && allVolcano;

        boolean hasHydroWater = false, hasShore = false, hasBadlands = false, hasMushroom = false, hasOcean = false, hasStandardLand = false;
        for (ClimateZone z : targetZones) {
            if (isHydroWaterZone(z)) hasHydroWater = true;
            else if (isShoreZone(z)) hasShore = true;
            else if (isBadlandsZone(z)) hasBadlands = true;
            else if (z == ClimateZone.MUSHROOM_FIELDS) hasMushroom = true;
            else if (isOceanZone(z)) hasOcean = true;
            else hasStandardLand = true;
        }

        double reqMinT = Double.POSITIVE_INFINITY;
        double reqMaxT = Double.NEGATIVE_INFINITY;
        double reqMinH = Double.POSITIVE_INFINITY;
        double reqMaxH = Double.NEGATIVE_INFINITY;
        double reqMaxP = Double.NEGATIVE_INFINITY;
        if (!hasCave && !hasUnknownSurface && hasSurface) {
            for (ClimateZone z : targetZones) {
                reqMinT = Math.min(reqMinT, zoneMinTempBound(z));
                reqMaxT = Math.max(reqMaxT, zoneMaxTempBound(z));
                reqMinH = Math.min(reqMinH, zoneMinHeightBound(z));
                reqMaxH = Math.max(reqMaxH, zoneMaxHeightBound(z));
                reqMaxP = Math.max(reqMaxP, zoneMaxPrecipBound(z));
            }
        } else {
            reqMinT = Double.NEGATIVE_INFINITY;
            reqMaxT = Double.POSITIVE_INFINITY;
            reqMinH = Double.NEGATIVE_INFINITY;
            reqMaxH = Double.POSITIVE_INFINITY;
            reqMaxP = Double.POSITIVE_INFINITY;
        }
        MacroBounds bounds = new MacroBounds(reqMinT, reqMaxT, reqMinH, reqMaxH, reqMaxP);

        double bestDistSq = Double.POSITIVE_INFINITY;
        BlockPos bestPos = null;
        Holder<Biome> bestHolder = null;

        int nearMax = Math.min(effRadius, 768);
        int farStart = ((nearMax / 128) + 1) * 128;
        int[] evalBudget = {findClosest ? 600 : 25_000};
        int scanRemaining = 250_000;
        long deadlineNs = findClosest ? (System.nanoTime() + 6_000_000_000L) : Long.MAX_VALUE;

        for (int pass = 0; pass < 2; pass++) {
            int dStart = pass == 0 ? 0 : farStart;
            int dEnd = pass == 0 ? nearMax : effRadius;
            int step = pass == 0 ? nearStep : 128;
            for (int d = dStart; d <= dEnd; ) {
                int curStep = (pass == 1 && d >= 6400) ? 256 : step;
                if (bestHolder != null && d > Math.ceil(Math.sqrt(bestDistSq))) break;
                if (d == 0) {
                    if (evalBudget[0] <= 0 || scanRemaining-- <= 0 || (findClosest && System.nanoTime() > deadlineNs)) {
                        return bestHolder == null ? null : Pair.of(bestPos, bestHolder);
                    }
                    var hit = checkColumn(ox, oy, oz, targets, targetZones, hasUnknownSurface, hasHydroWater, hasShore, hasBadlands,
                        hasMushroom, hasOcean, hasStandardLand, findClosest, hasSurface, hasCave, hasLush, hasDrip, hasDeep,
                        volcanoOnly, landOnly, oceanOnly, bounds, deadlineNs, minYBlock, maxYBlock, evalBudget);
                    if (hit != null) {
                        if (!findClosest) return hit;
                        bestDistSq = 0.0;
                        bestPos = hit.getFirst();
                        bestHolder = hit.getSecond();
                        break;
                    }
                    d += curStep;
                    continue;
                }
                int sx = !findClosest && random != null && random.nextBoolean() ? -1 : 1;
                int sz = !findClosest && random != null && random.nextBoolean() ? -1 : 1;
                boolean swapAxes = !findClosest && random != null && random.nextBoolean();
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
                            if (dSq >= bestDistSq) continue;
                            if (evalBudget[0] <= 0 || scanRemaining-- <= 0
                                    || (findClosest && (scanRemaining & 63) == 0 && System.nanoTime() > deadlineNs)) {
                                return bestHolder == null ? null : Pair.of(bestPos, bestHolder);
                            }
                            var hit = checkColumn(ox + dx, oy, oz + dz, targets, targetZones, hasUnknownSurface, hasHydroWater, hasShore, hasBadlands,
                                hasMushroom, hasOcean, hasStandardLand, findClosest, hasSurface, hasCave, hasLush, hasDrip, hasDeep,
                                volcanoOnly, landOnly, oceanOnly, bounds, deadlineNs, minYBlock, maxYBlock, evalBudget);
                            if (hit != null) {
                                if (!findClosest) return hit;
                                bestDistSq = dSq;
                                bestPos = hit.getFirst();
                                bestHolder = hit.getSecond();
                            }
                        }
                    }
                }
                d += curStep;
            }
            if (bestHolder != null && pass == 0 && Math.ceil(Math.sqrt(bestDistSq)) < farStart) break;
        }
        return bestHolder == null ? null : Pair.of(bestPos, bestHolder);
    }

    private record MacroBounds(double minT, double maxT, double minH, double maxH, double maxP) {}

    private static boolean isOceanZone(ClimateZone z) {
        return switch (z) {
            case WARM_OCEAN, LUKEWARM_OCEAN, OCEAN, COLD_OCEAN, FROZEN_OCEAN,
                 DEEP_LUKEWARM_OCEAN, DEEP_OCEAN, DEEP_COLD_OCEAN, DEEP_FROZEN_OCEAN,
                 KELP_FOREST_OCEAN, HYDROTHERMAL_RIDGE_OCEAN, ABYSSAL_TRENCH_OCEAN -> true;
            default -> false;
        };
    }

    private static boolean isShoreZone(ClimateZone z) {
        return z == ClimateZone.BEACH || z == ClimateZone.SNOWY_BEACH || z == ClimateZone.STONY_SHORE;
    }

    private static boolean isBadlandsZone(ClimateZone z) {
        return z == ClimateZone.BADLANDS || z == ClimateZone.WOODED_BADLANDS || z == ClimateZone.ERODED_BADLANDS;
    }

    private static boolean isHydroWaterZone(ClimateZone z) {
        return z == ClimateZone.RIVER || z == ClimateZone.FROZEN_RIVER
            || z == ClimateZone.SWAMP || z == ClimateZone.MANGROVE_SWAMP || z == ClimateZone.GREAT_MARSH;
    }

    private ClimateZone zoneForHolder(Holder<Biome> holder) {
        String id = holder.unwrapKey().map(k -> k.location().toString()).orElse("");
        for (var e : byZone.entrySet()) {
            if (e.getValue().equals(holder)) return e.getKey();
            String zid = e.getKey().biomeKey;
            if (zid.equals(id)) return e.getKey();
        }
        return null;
    }

    private static double zoneMinTempBound(ClimateZone z) {
        return switch (z) {
            case WARM_OCEAN, MANGROVE_SWAMP -> 18.0;
            case GREAT_MARSH -> 3.0;
            case BAMBOO_JUNGLE, JUNGLE, SPARSE_JUNGLE -> 15.5;
            case DESERT -> 14.5;
            case TEMPERATE_STEPPE -> 1.5;
            case SUNFLOWER_PLAINS -> 12.5;
            case SAVANNA, SAVANNA_PLATEAU, WINDSWEPT_SAVANNA, LUKEWARM_OCEAN, DEEP_LUKEWARM_OCEAN -> 11.5;
            case KELP_FOREST_OCEAN -> 0.5;
            case HYDROTHERMAL_RIDGE_OCEAN -> -3.5;
            case REDWOOD_FOREST -> 6.5;
            case FLOWER_FOREST -> 10.0;
            default -> Double.NEGATIVE_INFINITY;
        };
    }

    private static double zoneMaxTempBound(ClimateZone z) {
        return switch (z) {
            case ICE_SPIKES -> -13.5;
            case SNOWY_PLAINS -> -12.0;
            case FROZEN_PEAKS -> -11.0;
            case JAGGED_PEAKS -> -6.0;
            case GROVE, SNOWY_SLOPES -> -5.5;
            case SNOWY_TAIGA -> -2.0;
            case FROZEN_OCEAN, DEEP_FROZEN_OCEAN, SNOWY_BEACH -> -1.5;
            case BOREAL_BOG -> 8.5;
            case GREAT_MARSH -> 26.0;
            case PERIGLACIAL_BARRENS, FROZEN_RIVER -> 0.5;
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
            case CHERRY_GROVE -> 100.0;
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
            case GREAT_MARSH -> 108.0;
            case REDWOOD_FOREST -> 185.0;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    private static double zoneMaxPrecipBound(ClimateZone z) {
        return switch (z) {
            case DESERT -> 0.28;
            case ICE_SPIKES -> 0.42;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    private Pair<BlockPos, Holder<Biome>> checkColumn(int wx, int oy, int wz, Set<Holder<Biome>> targets,
                                                      EnumSet<ClimateZone> targetZones, boolean hasUnknownSurface,
                                                      boolean hasHydroWater, boolean hasShore, boolean hasBadlands,
                                                      boolean hasMushroom, boolean hasOcean, boolean hasStandardLand,
                                                      boolean findClosest, boolean hasSurface, boolean hasCave,
                                                      boolean hasLush, boolean hasDrip, boolean hasDeep,
                                                      boolean volcanoOnly, boolean landOnly, boolean oceanOnly,
                                                      MacroBounds bounds, long deadlineNs, int minYBlock, int maxYBlock, int[] evalBudget) {
        if (volcanoOnly && !hasNearbyVolcano(wx, wz)) return null;
        if (landOnly && MacroTerrain.heightMacro(wx, wz) < 34.0 && !hasNearbyVolcano(wx, wz)) return null;
        if (oceanOnly && MacroTerrain.heightMacro(wx, wz) > 105.0) return null;
        if (!hasSurface && hasCave && MacroTerrain.heightMacro(wx, wz) < 28.0 && !hasNearbyVolcano(wx, wz)) return null;

        if (!findClosest && hasSurface) {
            evalBudget[0]--;
            ClimateZone fastZone = MacroClimate.classifyMacroFast(wx, wz);
            Holder<Biome> sh = holderForZone(fastZone);
            if (targets.contains(sh)) {
                int rawSurfY = Math.max(64, (int) Math.ceil(MacroTerrain.height(wx, wz)) + 1);
                int ySurf = Math.max(minYBlock, Math.min(maxYBlock, rawSurfY));
                return Pair.of(new BlockPos(wx, ySurf, wz), sh);
            }
            if (!hasHydroWater && !hasShore && !hasBadlands && !hasMushroom && !hasUnknownSurface && !hasCave) {
                return null;
            }
        }

        if (!hasCave && !hasUnknownSurface && hasSurface) {
            if (bounds.minH() > -1e9 && !hasNearbyVolcano(wx, wz) && MacroTerrain.heightMacro(wx, wz) < bounds.minH() - 85.0) {
                return null;
            }
            if (bounds.maxH() < 1e9 && MacroTerrain.heightMacro(wx, wz) > bounds.maxH() + 45.0) {
                return null;
            }
            if (bounds.minT() > -1e9 && MacroClimate.temperatureAtHeight(wx, wz, 63.0) + 6.5 < bounds.minT()) {
                return null;
            }
            if (bounds.maxT() < 1e9 && !hasNearbyVolcano(wx, wz)) {
                double tSea = MacroClimate.temperatureAtHeight(wx, wz, 63.0);
                double hCeil = MacroTerrain.heightMacro(wx, wz) + 105.0;
                if (tSea - 0.143 * Math.max(0.0, hCeil - 63.0) - 3.5 > bounds.maxT()) {
                    return null;
                }
            }
            if (bounds.maxP() < 1e9 && MacroClimate.precipitation(wx, wz) - 0.25 > bounds.maxP()) {
                return null;
            }
        }

        if (findClosest && !hasUnknownSurface && !hasHydroWater) {
            boolean candidate = false;
            if (hasCave && MacroClimate.caveCandidateNoHydro(wx, wz, hasLush, hasDrip, hasDeep)) {
                candidate = true;
            }
            if (!candidate && hasShore) {
                double shoreMaxH = targetZones.contains(ClimateZone.STONY_SHORE) ? 215.0 : 82.0;
                if (MacroTerrain.height(wx, wz) < shoreMaxH && MacroClimate.isNearCoastFast(wx, wz)) {
                    candidate = true;
                }
            }
            if (!candidate && hasBadlands && com.wegener.terrain.Relief.badlandsPreGate(wx, wz, MacroTerrain.height(wx, wz))) {
                candidate = true;
            }
            if (!candidate && hasMushroom && MacroClimate.isIsolatedOceanIslandNoHydro(wx, wz)) {
                candidate = true;
            }
            if (!candidate && (hasStandardLand || hasOcean) && MacroClimate.matchesLandCandidateNoHydro(wx, wz, targetZones)) {
                candidate = true;
            }
            if (!candidate) {
                return null;
            }
        }

        if (findClosest && System.nanoTime() > deadlineNs) {
            evalBudget[0] = 0;
            return null;
        }
        evalBudget[0]--;
        ColumnBiomes col = columnAt(QuartPos.fromBlock(wx), QuartPos.fromBlock(wz));
        if (hasSurface) {
            Holder<Biome> sh = holderForZone(col.surface());
            if (targets.contains(sh)) {
                int rawSurfY = Math.max(64, (int) Math.ceil(com.wegener.erosion.MacroErosion.finalHeight(wx, wz)) + 1);
                int ySurf = Math.max(minYBlock, Math.min(maxYBlock, rawSurfY));
                return Pair.of(new BlockPos(wx, ySurf, wz), sh);
            }
        }
        if (hasCave) {
            if (hasDeep && col.deepMaxQ() != Integer.MIN_VALUE && deepDark != null && targets.contains(deepDark)) {
                int hi = Math.min(maxYBlock, col.deepMaxQ() * 4);
                if (minYBlock <= hi) {
                    int y = Math.max(minYBlock, Math.min(hi, oy));
                    return Pair.of(new BlockPos(wx, y, wz), deepDark);
                }
            }
            int deepExclLo = (deepDark != null && col.deepMaxQ() != Integer.MIN_VALUE)
                ? (col.deepMaxQ() + 1) * 4
                : minYBlock;
            if (hasLush && col.caveKind() == 1 && col.caveMaxQ() >= -4 && lushCaves != null && targets.contains(lushCaves)) {
                int lo = Math.max(Math.max(minYBlock, -16), deepExclLo), hi = Math.min(maxYBlock, col.caveMaxQ() * 4);
                if (lo <= hi) {
                    int y = Math.max(lo, Math.min(hi, oy));
                    return Pair.of(new BlockPos(wx, y, wz), lushCaves);
                }
            }
            if (hasDrip && col.caveKind() == 2 && col.caveMaxQ() != Integer.MIN_VALUE
                    && dripstoneCaves != null && targets.contains(dripstoneCaves)) {
                int lo = Math.max(minYBlock, deepExclLo), hi = Math.min(maxYBlock, col.caveMaxQ() * 4);
                if (lo <= hi) {
                    int y = Math.max(lo, Math.min(hi, oy));
                    return Pair.of(new BlockPos(wx, y, wz), dripstoneCaves);
                }
            }
        }
        return null;
    }

    private static boolean hasNearbyVolcano(double wx, double wz) {
        for (double[] vo : MacroTerrain.volcanoCandidates(wx, wz)) {
            if (Math.hypot(wx - vo[0], wz - vo[1]) < 1.35 * vo[2]) return true;
        }
        return false;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return biomes.stream();
    }
}
