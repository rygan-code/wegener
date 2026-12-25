package com.wegener.worldgen;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wegener.climate.ClimateZone;
import java.lang.ref.WeakReference;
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
 * → ClimateZone → 预设 JSON 声明的香草群系集。具体定位与缓存内核委托给纯 Java {@link WegenerBiomeLocator}。
 */
public final class WegenerBiomeSource extends BiomeSource {

    public static final MapCodec<WegenerBiomeSource> CODEC = RecordCodecBuilder.mapCodec(
        instance -> instance.group(
            RegistryCodecs.homogeneousList(Registries.BIOME).fieldOf("biomes").forGetter(s -> s.biomes),
            RegistryOps.retrieveGetter(Registries.BIOME)
        ).apply(instance, instance.stable(WegenerBiomeSource::fromCodec))
    );

    private static volatile WeakReference<Biome> FROZEN_RIVER_REF;

    private final HolderSet<Biome> biomes;
    private final Map<ClimateZone, Holder<Biome>> byZone = new EnumMap<>(ClimateZone.class);
    private final Holder<Biome>[] resolvedByOrdinal;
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
        ClimateZone[] zones = ClimateZone.values();
        @SuppressWarnings("unchecked")
        Holder<Biome>[] byOrd = (Holder<Biome>[]) new Holder[zones.length];
        for (ClimateZone zone : zones) {
            byOrd[zone.ordinal()] = resolveHolder(zone);
        }
        this.resolvedByOrdinal = byOrd;
        Holder<Biome> fr = byZone.get(ClimateZone.FROZEN_RIVER);
        if (fr != null && fr.isBound()) {
            FROZEN_RIVER_REF = new WeakReference<>(fr.value());
        }
    }

    /** 以对象引用标识判定是否为 {@code minecraft:frozen_river}（免依赖硬编码水色魔数，抗数据包修改水色）。 */
    public static boolean isFrozenRiverBiome(Biome biome) {
        WeakReference<Biome> ref = FROZEN_RIVER_REF;
        return ref != null && ref.get() == biome;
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
            default -> zone.isOcean() ? new ClimateZone[]{ClimateZone.OCEAN} : new ClimateZone[0];
        };
        for (ClimateZone alt : alts) {
            Holder<Biome> h = byZone.get(alt);
            if (h != null) return h;
        }
        return fallback;
    }

    public Holder<Biome> holderForZone(ClimateZone zone) {
        if (zone == null) return fallback;
        Holder<Biome> h = resolvedByOrdinal[zone.ordinal()];
        return h != null ? h : fallback;
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    public static void clearState() {
        FROZEN_RIVER_REF = null;
        WegenerBiomeLocator.clearState();
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        WegenerBiomeLocator.ColumnBiomes col = WegenerBiomeLocator.columnAt(x, z);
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
            boolean isOcean = tz != null ? tz.isOcean() : id.contains("ocean");
            if (!isOcean) allOcean = false;
            if (isOcean || tz == ClimateZone.RIVER || tz == ClimateZone.FROZEN_RIVER || (tz == null && id.contains("river"))) allLand = false;
            boolean isVolc = tz != null && tz.isVolcano();
            if (!isVolc) allVolcano = false;
        }

        WegenerBiomeLocator.CaveMatcher caveMatcher = hasCave ? (col, cy, minY, maxY) -> {
            if (hasDeep && col.deepMaxQ() != Integer.MIN_VALUE && deepDark != null && targets.contains(deepDark)) {
                int hi = Math.min(maxY, col.deepMaxQ() * 4);
                if (minY <= hi) {
                    return new int[]{3, Math.max(minY, Math.min(hi, cy))};
                }
            }
            int deepExclLo = (deepDark != null && col.deepMaxQ() != Integer.MIN_VALUE)
                ? (col.deepMaxQ() + 1) * 4
                : minY;
            if (hasLush && col.caveKind() == 1 && col.caveMaxQ() >= -4 && lushCaves != null && targets.contains(lushCaves)) {
                int lo = Math.max(Math.max(minY, -16), deepExclLo), hi = Math.min(maxY, col.caveMaxQ() * 4);
                if (lo <= hi) {
                    return new int[]{1, Math.max(lo, Math.min(hi, cy))};
                }
            }
            if (hasDrip && col.caveKind() == 2 && col.caveMaxQ() != Integer.MIN_VALUE
                    && dripstoneCaves != null && targets.contains(dripstoneCaves)) {
                int lo = Math.max(minY, deepExclLo), hi = Math.min(maxY, col.caveMaxQ() * 4);
                if (lo <= hi) {
                    return new int[]{2, Math.max(lo, Math.min(hi, cy))};
                }
            }
            return null;
        } : null;

        WegenerBiomeLocator.Hit hit = WegenerBiomeLocator.search(
            ox, oy, oz, effRadius, nearStep, findClosest,
            random == null ? null : random::nextBoolean, minYBlock, maxYBlock,
            targetZones, z -> targets.contains(holderForZone(z)), caveMatcher,
            hasSurface, hasCave, hasLush, hasDrip, hasDeep,
            allOcean, allLand, allVolcano, hasUnknownSurface);
        if (hit == null) return null;

        Holder<Biome> resolvedHolder = switch (hit.caveKind()) {
            case 1 -> lushCaves;
            case 2 -> dripstoneCaves;
            case 3 -> deepDark;
            default -> holderForZone(hit.surfaceZone());
        };
        return resolvedHolder == null ? null : Pair.of(new BlockPos(hit.x(), hit.y(), hit.z()), resolvedHolder);
    }

    private ClimateZone zoneForHolder(Holder<Biome> holder) {
        String id = holder.unwrapKey().map(k -> k.location().toString()).orElse("");
        ClimateZone direct = ClimateZone.byBiomeKey(id);
        if (direct != null) return direct;
        for (var e : byZone.entrySet()) {
            if (e.getValue().equals(holder)) return e.getKey();
        }
        return null;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return biomes.stream();
    }
}
