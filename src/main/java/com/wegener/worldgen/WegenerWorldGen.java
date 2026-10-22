package com.wegener.worldgen;

import com.mojang.serialization.MapCodec;
import com.wegener.Wegener;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 世界生成注册入口（W0：仅底盘生成器）。 */
public final class WegenerWorldGen {

    public static final DeferredRegister<MapCodec<? extends ChunkGenerator>> CHUNK_GENERATORS =
        DeferredRegister.create(Registries.CHUNK_GENERATOR, Wegener.MODID);

    public static final Supplier<MapCodec<WegenerChunkGenerator>> WEGENER_NOISE =
        CHUNK_GENERATORS.register("wegener_noise", () -> WegenerChunkGenerator.CODEC);

    private WegenerWorldGen() {}
}
