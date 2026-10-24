package com.wegener.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import java.util.EnumMap;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.Registries;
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
            RegistryCodecs.homogeneousList(Registries.BIOME).fieldOf("biomes").forGetter(s -> s.biomes)
        ).apply(instance, instance.stable(WegenerBiomeSource::new))
    );

    private final HolderSet<Biome> biomes;
    private final Map<ClimateZone, Holder<Biome>> byZone = new EnumMap<>(ClimateZone.class);
    private final Holder<Biome> fallback;

    public WegenerBiomeSource(HolderSet<Biome> biomes) {
        this.biomes = biomes;
        for (Holder<Biome> holder : biomes) {
            holder.unwrapKey().ifPresent(key -> {
                for (ClimateZone zone : ClimateZone.values()) {
                    if (key.location().toString().equals(zone.biomeKey) && !byZone.containsKey(zone)) {
                        byZone.put(zone, holder);
                    }
                }
            });
        }
        this.fallback = byZone.getOrDefault(ClimateZone.PLAINS, biomes.iterator().next());
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        // quart 坐标 → 世界格；气候按地表算（列内统一，与 W1 地形同源；sampler 不参与——我们不用香草气候）
        ClimateZone zone = MacroClimate.classify(x * 4.0, z * 4.0);
        return byZone.getOrDefault(zone, fallback);
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return biomes.stream();
    }
}
