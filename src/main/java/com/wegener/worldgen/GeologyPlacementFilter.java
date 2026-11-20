package com.wegener.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;

/**
 * 地质岩省矿脉与深层热液放置过滤器（{@code wegener:geology_filter}）：
 * 按列坐标联合 {@link Geology#at(double, double)} 与 {@link MacroTerrain#geology(double, double)} 计算对应成矿地质潜力是否达到 {@code min_score}。
 */
public final class GeologyPlacementFilter extends PlacementFilter {

    public static final MapCodec<GeologyPlacementFilter> CODEC = RecordCodecBuilder.mapCodec(inst -> inst.group(
        Codec.STRING.fieldOf("province").forGetter(GeologyPlacementFilter::province),
        Codec.DOUBLE.fieldOf("min_score").forGetter(GeologyPlacementFilter::minScore)
    ).apply(inst, GeologyPlacementFilter::new));

    public static final PlacementModifierType<GeologyPlacementFilter> TYPE = () -> CODEC;

    private final String province;
    private final double minScore;

    public GeologyPlacementFilter(String province, double minScore) {
        this.province = province;
        this.minScore = minScore;
    }

    public String province() {
        return province;
    }

    public double minScore() {
        return minScore;
    }

    @Override
    protected boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos pos) {
        if (!(context.generator() instanceof WegenerChunkGenerator)) {
            return false;
        }
        return score(province, pos.getX(), pos.getZ()) >= minScore;
    }

    /** 计算指定世界坐标 (x, z) 在 {@code province} 成矿地质省的潜力评分（与矿石过滤放置器及 /wegener info 共用）。 */
    public static double score(String province, double x, double z) {
        return Geology.provinceScore(province, x, z);
    }

    private static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0.0 ? 0.0 : t > 1.0 ? 1.0 : t;
        return t * t * (3.0 - 2.0 * t);
    }

    @Override
    public PlacementModifierType<?> type() {
        return TYPE;
    }
}
