package com.wegener.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;

/**
 * W0 香草底盘：完整继承 {@link NoiseBasedChunkGenerator}，不覆盖任何生成行为；
 * 仅有自有 Codec，使世界以 {@code wegener:wegener_noise} 身份保存与加载。
 * 后续里程碑在此类上逐层替换（决策0027）。
 */
public final class WegenerChunkGenerator extends NoiseBasedChunkGenerator {

    public static final MapCodec<WegenerChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
        instance -> instance.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(g -> g.biomeSource),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(g -> g.settings)
        ).apply(instance, instance.stable(WegenerChunkGenerator::new))
    );

    private final Holder<NoiseGeneratorSettings> settings;

    public WegenerChunkGenerator(BiomeSource biomeSource, Holder<NoiseGeneratorSettings> settings) {
        super(biomeSource, settings);
        this.settings = settings;
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    public Holder<NoiseGeneratorSettings> settings() {
        return this.settings;
    }

    /** 0061：河湖灌水后处理——地形（含河槽）灌注后，把 ≥ 海平面的河/湖水面填为水。 */
    @Override
    public void buildSurface(net.minecraft.server.level.WorldGenRegion level,
                             net.minecraft.world.level.StructureManager structureManager,
                             net.minecraft.world.level.levelgen.RandomState randomState,
                             net.minecraft.world.level.chunk.ChunkAccess chunk) {
        super.buildSurface(level, structureManager, randomState, chunk);
        var pos = chunk.getPos();
        net.minecraft.core.BlockPos.MutableBlockPos bp = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = pos.getMinBlockX() + lx, z = pos.getMinBlockZ() + lz;
                double wl = com.wegener.hydro.MacroHydro.waterLevel(x + 0.5, z + 0.5);
                // 0066：有限性守卫——水位为 NaN/±∞（互递归闩哨兵）时一律不灌水，
                // 否则 (int)floor(∞)=MAX_VALUE 会从世界顶往下灌成水柱。
                if (!Double.isFinite(wl) || wl < 63.0) continue;   // <海平面 由底盘海填充
                int top = (int) Math.floor(wl);
                for (int y = Math.min(top, level.getMaxBuildHeight() - 2); y >= level.getMinBuildHeight(); y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir()) chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), false);
                    else break;   // 遇实体（河床/岸）停止
                }
            }
        }
    }

    /** W1（决策0029 §三）：ChunkMap 在构造时先建 RandomState 再调 createState，先于任何区块生成；
     *  此处绑定宏观地形与气候的世界种子。单主世界假设已登记。 */
    @Override
    public ChunkGeneratorStructureState createState(HolderLookup<StructureSet> structureSetLookup,
                                                    RandomState randomState, long seed) {
        MacroTerrain.bindSeed(seed);
        com.wegener.climate.MacroClimate.bindSeed(seed);   // W2：气候与地形同种子生命周期
        com.wegener.hydro.MacroHydro.bindSeed(seed);       // W3：水系同生命周期
        com.wegener.erosion.MacroErosion.bindSeed(seed);   // W4：侵蚀缓存失效
        return super.createState(structureSetLookup, randomState, seed);
    }
}
