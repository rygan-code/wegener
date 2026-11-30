package com.wegener.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wegener.terrain.Geology;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;

/**
 * 地质岩省三维成矿与热液放置过滤器（{@code wegener:geology_filter}）：
 * 按三维坐标联合 {@link Geology#provinceScore3D} 判定构造矿省潜力、沉积地层带及埋深约束是否达到 {@code min_score}。
 */
public final class GeologyPlacementFilter extends PlacementFilter {

    public static final MapCodec<GeologyPlacementFilter> CODEC = RecordCodecBuilder.mapCodec(inst -> inst.group(
        Codec.STRING.fieldOf("province").forGetter(GeologyPlacementFilter::province),
        Codec.DOUBLE.fieldOf("min_score").forGetter(GeologyPlacementFilter::minScore),
        Codec.INT.optionalFieldOf("strata_band", -1).forGetter(GeologyPlacementFilter::strataBand),
        Codec.INT.optionalFieldOf("min_depth", -1).forGetter(GeologyPlacementFilter::minDepth),
        Codec.INT.optionalFieldOf("max_depth", -1).forGetter(GeologyPlacementFilter::maxDepth)
    ).apply(inst, GeologyPlacementFilter::new));

    public static final PlacementModifierType<GeologyPlacementFilter> TYPE = () -> CODEC;

    private final String province;
    private final double minScore;
    private final int strataBand;
    private final int minDepth;
    private final int maxDepth;

    public GeologyPlacementFilter(String province, double minScore) {
        this(province, minScore, -1, -1, -1);
    }

    public GeologyPlacementFilter(String province, double minScore, int strataBand, int minDepth, int maxDepth) {
        this.province = province;
        this.minScore = minScore;
        this.strataBand = strataBand;
        this.minDepth = minDepth;
        this.maxDepth = maxDepth;
    }

    public String province() {
        return province;
    }

    public double minScore() {
        return minScore;
    }

    public int strataBand() {
        return strataBand;
    }

    public int minDepth() {
        return minDepth;
    }

    public int maxDepth() {
        return maxDepth;
    }

    @Override
    protected boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos pos) {
        if (!(context.generator() instanceof WegenerChunkGenerator)) {
            return false;
        }
        return Geology.provinceScore3D(province, pos.getX(), pos.getY(), pos.getZ(), strataBand, minDepth, maxDepth) >= minScore;
    }

    /** 计算指定世界坐标 (x, z) 在 {@code province} 成矿地质省的二维潜力评分（与 /wegener info 共用）。 */
    public static double score(String province, double x, double z) {
        return Geology.provinceScore(province, x, z);
    }

    /** 计算指定世界三维坐标 (x, y, z) 在 {@code province} 成矿地质省的三维潜力评分。 */
    public static double score3D(String province, double x, int y, double z) {
        return Geology.provinceScore3D(province, x, y, z);
    }

    @Override
    public PlacementModifierType<?> type() {
        return TYPE;
    }
}
