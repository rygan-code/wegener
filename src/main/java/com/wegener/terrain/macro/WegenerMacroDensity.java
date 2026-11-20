package com.wegener.terrain.macro;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.stream.Stream;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * {@code wegener:macro_height}：final_density 适配器（决策0029 §三）。
 * 密度 = clamp((H(x,z) − y) / SURFACE_TRANSITION, −1, 1)，H 来自 {@link MacroTerrain}。
 */
public final class WegenerMacroDensity implements DensityFunction {

    /** 零字段单位编解码：JSON 只需 {"type":"wegener:macro_height"}。 */
    private static final MapCodec<WegenerMacroDensity> UNIT_CODEC = new MapCodec<>() {
        @Override
        public <T> DataResult<WegenerMacroDensity> decode(DynamicOps<T> ops, MapLike<T> input) {
            return DataResult.success(new WegenerMacroDensity());
        }

        @Override
        public <T> RecordBuilder<T> encode(WegenerMacroDensity input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            return prefix;
        }

        @Override
        public <T> Stream<T> keys(DynamicOps<T> ops) {
            return Stream.empty();
        }
    };

    public static final KeyDispatchDataCodec<WegenerMacroDensity> CODEC = KeyDispatchDataCodec.of(UNIT_CODEC);

    private static final class ColTile {
        long epoch = Long.MIN_VALUE;
        int cx = Integer.MIN_VALUE;
        int cz = Integer.MIN_VALUE;
        final double[] h = new double[256];
        final boolean[] valid = new boolean[256];
    }

    private static final ThreadLocal<ColTile> COL_TILE = ThreadLocal.withInitial(ColTile::new);

    @Override
    public double compute(FunctionContext context) {
        int bx = context.blockX();
        int bz = context.blockZ();
        int cx = bx >> 4;
        int cz = bz >> 4;
        long ep = com.wegener.erosion.MacroErosion.epoch();
        ColTile tile = COL_TILE.get();
        if (tile.epoch != ep || tile.cx != cx || tile.cz != cz) {
            tile.epoch = ep;
            tile.cx = cx;
            tile.cz = cz;
            java.util.Arrays.fill(tile.valid, false);
        }
        int idx = ((bz & 15) << 4) | (bx & 15);
        double h;
        if (tile.valid[idx]) {
            h = tile.h[idx];
        } else {
            h = com.wegener.erosion.MacroErosion.finalHeight(bx, bz);   // 0062：河槽+碎屑坡进入地形
            tile.h[idx] = h;
            tile.valid[idx] = true;
        }
        double d = (h - context.blockY()) / MacroTerrain.SURFACE_TRANSITION;
        return Math.max(-1.0, Math.min(1.0, d));
    }

    @Override
    public void fillArray(double[] array, ContextProvider provider) {
        for (int i = 0; i < array.length; i++) {
            array[i] = compute(provider.forIndex(i));
        }
    }

    @Override
    public DensityFunction mapAll(Visitor visitor) {
        return visitor.apply(this);
    }

    @Override
    public double minValue() {
        return -1.0;
    }

    @Override
    public double maxValue() {
        return 1.0;
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }
}
