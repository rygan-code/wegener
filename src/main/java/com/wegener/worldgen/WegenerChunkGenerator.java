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
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        int yMax = level.getMaxBuildHeight() - 2, yMin = level.getMinBuildHeight();
        // 0080h：本区块水顶一次算完再灌（水文粗格状态有记忆，先后调用可差 1 格）；
        // 防悬空水的垫岸挪到装饰阶段按四邻区块的真实方块做，见 raiseBanks
        final int M = 0, W = 16;
        int[][] top = new int[W][W];
        boolean any = false;
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            top[j][i] = WaterFill.top(x0 + i - M, z0 + j - M);
            if (top[j][i] != WaterFill.NONE) any = true;
        }
        if (!any) return;   // 本区块无河湖水
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                int t = top[lz + M][lx + M];
                if (t == WaterFill.NONE) continue;
                for (int y = Math.min(t, yMax); y >= yMin; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir()) chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), false);
                    else break;   // 遇实体（河床/岸）停止
                }
            }
        }
    }

    /** 0080h：装饰（FEATURES）阶段先垫岸再放原版地物。此时四邻区块已到 CARVERS（灌水在 SURFACE 已完成），
     *  可以读它们<b>真实</b>放下的水，不再依赖水文函数（粗格状态有记忆、不同区块不同时刻算同一列可差 1–2 格，
     *  按预测垫岸会垫低 → 溢流）。 */
    @Override
    public void applyBiomeDecoration(net.minecraft.world.level.WorldGenLevel level,
                                     net.minecraft.world.level.chunk.ChunkAccess chunk,
                                     net.minecraft.world.level.StructureManager structureManager) {
        raiseBanks(level, chunk);   // 跌水坎 + 垫岸
        super.applyBiomeDecoration(level, chunk, structureManager);
    }

    /**
     * 不许悬空水。三条规则，都只看四邻的<b>真实</b>方块：
     * <ol>
     * <li><b>托底</b>：本区块水列里，水面以下被原版洞穴雕刻掏空的空气用河床材料填实（雕刻在灌水之后，否则河水悬在洞顶上漏下去）。</li>
     * <li><b>跌水坎</b>：本区块的水列若低于某个四邻水列的水面（河面逐级下降的台阶、湖泊出口、入海河口），把本列从河床填实到
     *     邻列水面高度。否则高处的水越过台阶流上低处水面，流动水同时挨两格水源时按"无限水"规则就地生成新水源，
     *     整片相连的低水面会被一路抬到高水位、再漫上按低水位垫的岸（实测）。填成坎后高低两水面不接触，没有流动。</li>
     * <li><b>垫岸</b>：本区块的无水列若低于某个四邻水列的水面，用本列表层方块垫到该水面（天然堤）。
     *     垫高范围内不阻挡运动的方块（邻区块先装饰时种下的草、花）一并换掉——实测一朵虞美人就让水漫了过去。</li>
     * </ol>
     * 规则只改本区块、只读四邻真实方块（装饰阶段四邻已灌完水）→ 不依赖水文函数（其粗格状态有记忆、不同区块不同时刻算同一列可差 1–2 格）。
     */
    private static final int SCAN = 64;   // 找悬空河水的向上搜索范围

    private static void raiseBanks(net.minecraft.world.level.WorldGenLevel level, net.minecraft.world.level.chunk.ChunkAccess chunk) {
        var pos = chunk.getPos();
        int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
        final int W = 18;
        int yMax = level.getMaxBuildHeight() - 2;
        net.minecraft.core.BlockPos.MutableBlockPos bp = new net.minecraft.core.BlockPos.MutableBlockPos();
        int[][] wt = new int[W][W];   // 真实水面（最高含水方块的 y），无水 MIN
        int[][] of = new int[W][W];   // 实心顶之上第一格
        boolean any = false;
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            int x = x0 + i - 1, z = z0 + j - 1;
            // 水面 = 实心顶之上 SCAN 格内最高的含水方块（WORLD_SURFACE_WG 高度图不随灌水 setBlockState(...,false) 更新，不能用；
            // 也不能只数"实心顶上连续的水"——原版洞穴雕刻在灌水之后，会把河床掏空，河水悬在洞顶上方）
            int f = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, x, z);
            int t = Integer.MIN_VALUE;
            for (int y = Math.min(yMax, f + SCAN); y >= f; y--) {
                bp.set(x, y, z);
                if (level.getFluidState(bp).is(net.minecraft.tags.FluidTags.WATER)) { t = y; break; }
            }
            wt[j][i] = t;
            of[j][i] = f;
            if (t != Integer.MIN_VALUE && t >= WaterFill.SEA) any = true;
        }
        if (!any) return;   // 四邻范围内没有海平面以上的水 → 不可能有台阶或溢流
        // ① 托底：本区块水列里，水面以下被洞穴掏空的空气用河床材料填实（否则河水悬空、向洞里漏）
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int t = wt[lz + 1][lx + 1];
            if (t == Integer.MIN_VALUE || t < WaterFill.SEA) continue;
            int x = x0 + lx, z = z0 + lz;
            net.minecraft.world.level.block.state.BlockState bed = null;
            for (int y = of[lz + 1][lx + 1] - 1; y >= of[lz + 1][lx + 1] - 2 && bed == null; y--) {
                bp.set(x, y, z);
                var b = chunk.getBlockState(bp);
                if (!b.isAir() && b.getFluidState().isEmpty()) bed = b;
            }
            if (bed == null) bed = net.minecraft.world.level.block.Blocks.GRAVEL.defaultBlockState();
            boolean waterAbove = false;
            for (int y = t; y >= of[lz + 1][lx + 1]; y--) {
                bp.set(x, y, z);
                var b = chunk.getBlockState(bp);
                if (!b.getFluidState().isEmpty()) { waterAbove = true; continue; }
                if (waterAbove && b.isAir()) chunk.setBlockState(bp, bed, false);
            }
        }
        // ② 跌水坎 + 垫岸
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int i = lx + 1, j = lz + 1;
            int need = Math.max(Math.max(wt[j][i - 1], wt[j][i + 1]), Math.max(wt[j - 1][i], wt[j + 1][i]));
            if (need < WaterFill.SEA) continue;   // 四邻没有海平面以上的水（海水 ≤62 不溢上陆地）
            int x = x0 + lx, z = z0 + lz;
            int t = wt[j][i];
            if (t != Integer.MIN_VALUE && t >= need) continue;   // 本列水面不低于四邻
            int from = of[j][i];                                 // 河床/地面之上第一格
            if (t == Integer.MIN_VALUE && need < from) continue;  // 无水且地面已够高
            bp.set(x, from - 1, z);
            var fill = chunk.getBlockState(bp);
            if (fill.isAir() || !fill.getFluidState().isEmpty()) fill = net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState();
            for (int y = from; y <= Math.min(need, yMax); y++) {
                bp.set(x, y, z);
                var st = chunk.getBlockState(bp);
                // 不阻挡运动的都换成填料：空气、流体、邻区块先装饰时种下的草/花（实测：岸上一朵虞美人让水漫了过去）
                if (!st.blocksMotion()) chunk.setBlockState(bp, fill, false);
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
