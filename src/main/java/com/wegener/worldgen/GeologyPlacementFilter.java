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
        double[] g = Geology.at(pos.getX(), pos.getZ());
        double[] rg = Relief.geology(pos.getX(), pos.getZ());
        // rg[0]=mtn, rg[1]=crat, rg[6]=precip, rg[7]=rift(mt[14]), rg[8]=crust(mt[6])
        double score = switch (province) {
            case "volcanic" -> Math.max(g[Geology.VOLC], sstep(3.0, 14.0, rg[7]) * 0.65);
            case "sedimentary" -> g[Geology.SED];
            case "peat_shallow" -> (Relief.macroHeightApprox(pos.getX(), pos.getZ()) >= 63.0 ? 1.0 : 0.0)
                * Math.max(g[Geology.SED] * 0.85,
                    sstep(0.42, 0.72, rg[6])
                    * (1.0 - sstep(25.0, 70.0, rg[0])));
            case "craton" -> Math.max(g[Geology.BASEMENT] * (0.45 + 0.55 * rg[1]), rg[1]);
            case "kimberlite" -> rg[1] * g[Geology.BASEMENT] * sstep(0.75, 0.92, rg[8]);
            case "collision_suture" -> Math.max(g[Geology.SUTURE], g[Geology.FOLDBELT] * sstep(35.0, 95.0, rg[0]));
            case "carbonate" -> g[Geology.CARBONATE];
            case "carbonate_contact" -> g[Geology.CARBONATE]
                * Math.max(0.28, 0.35 + 0.65 * Math.max(g[Geology.VOLC], Math.max(g[Geology.FOLDBELT], g[Geology.SUTURE])));
            case "hydrothermal_deep" -> Math.max(g[Geology.VOLC],
                Math.max(sstep(2.0, 12.0, rg[7]), Math.max(g[Geology.SUTURE] * 0.8, 1.0 - sstep(0.52, 0.72, rg[8]))));
            case "continental_bg" -> rg[8] >= 0.56 ? 1.0 : 0.0;
            default -> 0.0;
        };
        return score >= minScore;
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
