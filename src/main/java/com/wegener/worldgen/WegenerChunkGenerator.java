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

    /**
     * 0080t 去掉原版峡谷雕刻（canyon carver）：用户"地形生成中有很多的裂谷……可以考虑把他从地表的生成中删除"。
     * 原版峡谷 50–70 格长、二三十格深，在魏格纳的宽缓河谷/平原上切出与水系无关的直沟；洞穴保留。
     * 原版主世界群系的雕刻器顺序为 洞穴、额外洞穴、峡谷——峡谷在最后，去掉不改变前两者的随机种子。按群系缓存。
     */
    @Override
    public net.minecraft.world.level.biome.BiomeGenerationSettings getBiomeGenerationSettings(
            Holder<net.minecraft.world.level.biome.Biome> biome) {
        return NO_CANYON.computeIfAbsent(biome, b -> {
            var base = super.getBiomeGenerationSettings(b);
            java.util.Map<net.minecraft.world.level.levelgen.GenerationStep.Carving,
                net.minecraft.core.HolderSet<net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver<?>>> carvers = new java.util.HashMap<>();
            for (var step : net.minecraft.world.level.levelgen.GenerationStep.Carving.values()) {
                java.util.List<Holder<net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver<?>>> keep = new java.util.ArrayList<>();
                for (var h : base.getCarvers(step)) {
                    if (!(h.value().worldCarver() instanceof net.minecraft.world.level.levelgen.carver.CanyonWorldCarver)) keep.add(h);
                }
                carvers.put(step, net.minecraft.core.HolderSet.direct(keep));
            }
            return new net.minecraft.world.level.biome.BiomeGenerationSettings(carvers, base.features());
        });
    }

    private final java.util.concurrent.ConcurrentHashMap<Holder<net.minecraft.world.level.biome.Biome>,
        net.minecraft.world.level.biome.BiomeGenerationSettings> NO_CANYON = new java.util.concurrent.ConcurrentHashMap<>();

    /** 0081a 地表护层厚度：地表（含海底）往下这么多格内不许雕刻。 */
    static final int CARVE_SHIELD = 10;

    /**
     * 0081a 洞穴不开到地表：雕刻前给本区块的雕刻掩码挂一层"地表护层"（每列实心顶往下 CARVE_SHIELD 格）——
     * 原版雕刻器遇到掩码已标记的格子直接跳过，洞穴只留在地下。用户"地表会生成一些 minecraft 的洞或者峡谷，可以不让它们生成在地表吗"：
     * 峡谷已在 0080t 去掉，剩下的是原版洞穴（cave / cave_extra_underground）的粗隧道从地表切开，看起来像小峡谷。
     * 掩码判定只取坐标低 4 位（CarvingMask.getIndex 同），按区块内局部坐标查表。
     */
    @Override
    public void applyCarvers(net.minecraft.server.level.WorldGenRegion level, long seed, RandomState random,
                             net.minecraft.world.level.biome.BiomeManager biomeManager,
                             net.minecraft.world.level.StructureManager structureManager,
                             net.minecraft.world.level.chunk.ChunkAccess chunk,
                             net.minecraft.world.level.levelgen.GenerationStep.Carving step) {
        if (chunk instanceof net.minecraft.world.level.chunk.ProtoChunk proto) {
            int[] floor = new int[256];
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    floor[lz << 4 | lx] = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, lx, lz) - CARVE_SHIELD;
                }
            }
            proto.getOrCreateCarvingMask(step).setAdditionalMask((x, y, z) -> y >= floor[(z & 15) << 4 | (x & 15)]);
        }
        super.applyCarvers(level, seed, random, biomeManager, structureManager, chunk, step);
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
        dryBeds(chunk, x0, z0, bp);
        hotSprings(chunk, x0, z0, bp);
        travertine(chunk, x0, z0, bp);   // 0098
        braidBars(chunk, x0, z0, bp);    // 0105
        int yMax = level.getMaxBuildHeight() - 2, yMin = level.getMinBuildHeight();
        // 0080h：本区块水顶一次算完再灌（水文粗格状态有记忆，先后调用可差 1 格）；
        // 防悬空水的垫岸挪到装饰阶段按四邻区块的真实方块做，见 raiseBanks
        final int M = 0, W = 16;
        int[][] top = new int[W][W];
        boolean[][] lava = new boolean[W][W];
        boolean any = false;
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            top[j][i] = WaterFill.top(x0 + i - M, z0 + j - M);
            if (top[j][i] == WaterFill.NONE) {   // 0082 活火山火山口岩浆湖
                int lt = WaterFill.lavaTop(x0 + i - M, z0 + j - M);
                if (lt != WaterFill.NONE) { top[j][i] = lt; lava[j][i] = true; }
            }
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
                    if (st.isAir()) chunk.setBlockState(bp, (lava[lz + M][lx + M] ? net.minecraft.world.level.block.Blocks.LAVA
                        : net.minecraft.world.level.block.Blocks.WATER).defaultBlockState(), false);
                    else {
                        // 0084 河湖床：地表规则在灌水之前铺（床当时是干的 → 草方块），水底留着草。按列哈希换成沙砾/沙/黏土
                        //（用户"河流两岸都有一个凹陷"——实为浅河谷泛滥平原，但水底草方块让河看着像草地凹下去一块）
                        if (y < t && !lava[lz + M][lx + M] && (st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                                || st.is(net.minecraft.world.level.block.Blocks.PODZOL) || st.is(net.minecraft.world.level.block.Blocks.MYCELIUM)
                                || st.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK))) {
                            long hsh = (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
                            int k = (int) ((hsh >>> 33) % 10);
                            chunk.setBlockState(bp, (k < 5 ? net.minecraft.world.level.block.Blocks.GRAVEL
                                : k < 8 ? net.minecraft.world.level.block.Blocks.SAND : net.minecraft.world.level.block.Blocks.CLAY).defaultBlockState(), false);
                        }
                        break;   // 遇实体（河床/岸）停止
                    }
                }
            }
        }
    }

    /**
     * 0088 干谷河床（季节性干河道 / wadi）：干旱区（降水 &lt;~0.24）的谷底与干河床铺砂砾/沙。用户"空有河谷没有填水是对的吗"——
     * 干旱区山谷本就多是干谷，但谷底与坡上一样长草，看着像漏了水的河；真实干河道谷底是洪水带下来的砾石与沙。
     * 谷底 = 四个方向任一条轴上比两侧 10 格都低 ≥2.5 格（含山体侵蚀沟谷），或主河网干河床（wash）槽内。在地物之前，谷底不再长草。
     */
    /** 0105 辫状河砾石滩：河槽内（距中线 ≤ 半宽）却没灌水的列 = 露出水面的沙洲（MacroHydro.braid），顶面土/草/沙换砾石；0108 弯道内侧滩坡（点坝）换沙。 */
    private static void braidBars(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                  net.minecraft.core.BlockPos.MutableBlockPos bp) {
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                double[] pr = com.wegener.hydro.MacroHydro.channelProfile(x, z);
                if (pr == null || pr[4] > 0.5) continue;
                // 0108 点坝：弯道内侧（浅滩度 &gt;0.5）水边外的滩坡（岸 + 滩宽，同 MacroHydro.carveRiver）、地面不高出水面 2 格 → 沙
                boolean bar = pr[0] <= pr[1];
                boolean pointBar = !bar && pr.length > 5 && pr[5] > 0.5
                    && pr[0] <= pr[1] + 1.0 * (1 + 3 * pr[5]) + (4 + 0.6 * pr[1]) * pr[5];
                if (!bar && !pointBar) continue;
                if (WaterFill.top(x, z) != WaterFill.NONE) continue;
                double h0 = com.wegener.erosion.MacroErosion.finalHeight(x, z);
                if (pointBar && h0 > pr[2] + 2) continue;
                var barBlock = (pointBar ? net.minecraft.world.level.block.Blocks.SAND : net.minecraft.world.level.block.Blocks.GRAVEL).defaultBlockState();
                for (int y = (int) Math.ceil(h0) + 3, yEnd = (int) Math.floor(h0) - 3; y >= yEnd; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (st.isAir() || st.is(net.minecraft.world.level.block.Blocks.SNOW)) continue;   // 薄雪留着
                    if (st.canBeReplaced() && st.getFluidState().isEmpty()) {   // 草、花：清掉
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        continue;
                    }
                    if (st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || st.is(net.minecraft.world.level.block.Blocks.DIRT)
                        || st.is(net.minecraft.world.level.block.Blocks.SAND) || st.is(net.minecraft.world.level.block.Blocks.COARSE_DIRT)
                        || st.is(net.minecraft.world.level.block.Blocks.PODZOL) || st.is(net.minecraft.world.level.block.Blocks.MUD)) {
                        chunk.setBlockState(bp, barBlock, false);
                    }
                    break;
                }
            }
        }
    }

    private static void dryBeds(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                net.minecraft.core.BlockPos.MutableBlockPos bp) {
        double p00 = com.wegener.climate.MacroClimate.precipitation(x0, z0), p10 = com.wegener.climate.MacroClimate.precipitation(x0 + 16, z0);
        double p01 = com.wegener.climate.MacroClimate.precipitation(x0, z0 + 16), p11 = com.wegener.climate.MacroClimate.precipitation(x0 + 16, z0 + 16);
        if (Math.min(Math.min(p00, p10), Math.min(p01, p11)) >= 0.28) return;
        final int[][] AX = {{10, 0}, {0, 10}, {7, 7}, {7, -7}};
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                long hsh = (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
                double u = lx / 16.0, v = lz / 16.0;
                double pp = (p00 * (1 - u) + p10 * u) * (1 - v) + (p01 * (1 - u) + p11 * u) * v;
                if (pp >= 0.22 + 0.04 * (((hsh >>> 40) & 0xFF) / 255.0)) continue;
                if (WaterFill.top(x, z) != WaterFill.NONE) continue;
                double h0 = com.wegener.erosion.MacroErosion.finalHeight(x, z);
                if (h0 < 64) continue;
                boolean bed = false;
                double[] pr = com.wegener.hydro.MacroHydro.channelProfile(x, z);
                if (pr != null && pr[4] > 0.5 && pr[0] <= pr[1] + 1) bed = true;
                for (int k = 0; k < 4 && !bed; k++) {
                    double ha = com.wegener.erosion.MacroErosion.finalHeight(x + AX[k][0], z + AX[k][1]);
                    double hb = com.wegener.erosion.MacroErosion.finalHeight(x - AX[k][0], z - AX[k][1]);
                    if (Math.min(ha, hb) - h0 >= 2.5) bed = true;
                }
                if (!bed) continue;
                // 自地形面上方往下扫到首个非空气方块（不依赖 WG 高度图——首版用 OCEAN_FLOOR_WG，实测干谷窗一格都没换）
                var st = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
                for (int y = (int) Math.ceil(h0) + 4, yEnd = (int) Math.floor(h0) - 4; y >= yEnd; y--) {
                    bp.set(x, y, z);
                    st = chunk.getBlockState(bp);
                    if (!st.isAir()) break;
                }
                boolean soil = st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || st.is(net.minecraft.world.level.block.Blocks.DIRT)
                    || st.is(net.minecraft.world.level.block.Blocks.COARSE_DIRT) || st.is(net.minecraft.world.level.block.Blocks.PODZOL);
                boolean sand = st.is(net.minecraft.world.level.block.Blocks.SAND) || st.is(net.minecraft.world.level.block.Blocks.RED_SAND);
                if (!soil && !sand) continue;
                int k = (int) ((hsh >>> 33) % 10);
                var nb = sand ? (k < 6 ? net.minecraft.world.level.block.Blocks.GRAVEL : st.getBlock())
                              : (k < 6 ? net.minecraft.world.level.block.Blocks.GRAVEL : net.minecraft.world.level.block.Blocks.SAND);
                chunk.setBlockState(bp, nb.defaultBlockState(), false);
            }
        }
    }

    static final int HS_G = 14;   // 0090 热泉撒点网格（格）

    /**
     * 0098 热水（热泉池、钙华阶地池）：含水的光源方块（光照 0，不发光）。原版只冻结"液体方块"形式的水（Biome.shouldFreeze 判 LiquidBlock）——
     * 热泉区多在高海拔寒冷处，生成时的地表冻结与游戏里下雪都会把池子冻成冰（实测阶地池大片成冰）；含水方块的水外观相同、永不结冰。
     */
    static net.minecraft.world.level.block.state.BlockState hotWater() {
        return net.minecraft.world.level.block.Blocks.LIGHT.defaultBlockState()
            .setValue(net.minecraft.world.level.block.LightBlock.LEVEL, 0)
            .setValue(net.minecraft.world.level.block.LightBlock.WATERLOGGED, true);
    }

    /** 0090 平滑值噪声 0..1（格点哈希 + smoothstep 双线性）——热泉盆地 / 酸性区划分用。 */
    static double vnoise(long seed, double x, double z, double wl) {
        double fx = x / wl, fz = z / wl;
        long i = (long) Math.floor(fx), j = (long) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        tx = tx * tx * (3 - 2 * tx); tz = tz * tz * (3 - 2 * tz);
        double a = h01(seed, i, j), b = h01(seed, i + 1, j), c = h01(seed, i, j + 1), d = h01(seed, i + 1, j + 1);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    static double sstep01(double t) { t = Math.max(0, Math.min(1, t)); return t * t * (3 - 2 * t); }

    static double h01(long seed, long i, long j) {
        long h = seed + i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
        return ((h >>> 11) & 0xFFFFF) / (double) 0x100000;
    }

    /** 0090 热泉候选（只按格点哈希 + 破火山口位置 + 成簇概率）：{x, z, r, 泥泉, -, 硅华裙宽, 优先哈希}；无 null。 */
    static double[] springRaw(long seed, int gi, int gj) {
        long h = (seed ^ 0x40750F1L) + gi * 0x9E3779B97F4A7C15L + gj * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
        double u1 = ((h >>> 11) & 0xFFFF) / 65536.0, u2 = ((h >>> 27) & 0xFFFF) / 65536.0, u3 = ((h >>> 43) & 0xFFFF) / 65536.0;
        double sx = Math.floor((gi + 0.2 + 0.6 * u1) * HS_G), sz = Math.floor((gj + 0.2 + 0.6 * u2) * HS_G);
        double[] ca = com.wegener.terrain.macro.MacroTerrain.calderaAt(sx, sz);
        if (ca == null) return null;
        // 成簇：λ180 噪声划出"间歇泉盆地"（黄石上/中/下间歇泉盆地、诺里斯）——盆地里密、盆地外几乎没有；破火山口外的高原只零星
        double basin = sstep01((vnoise(seed ^ 0xB451L, sx, sz, 140) - 0.70) / 0.12);   // 0090b 只取噪声最高 ~15%（盆地只占破火山口小部分）
        // 0110 按破火山口类型：火山口湖型无（被湖淹）、草原穹隆型稀少、中央锥型少量
        int ctype = (int) ca[5];
        double tf = ctype == 0 ? 1.0 : ctype == 1 ? 0.0 : ctype == 2 ? 0.12 : 0.3;
        double prob = tf * (ca[1] < 0.95 ? 1.0 : ca[0] < 0.85 ? 0.35 : 0) * (0.01 + 0.80 * basin);
        if (u3 >= prob) return null;
        double ur = (h & 0x7FF) / 2048.0;
        double r = 1.0 + 4.5 * ur * ur;                                   // 偏态：大多小泉，少数大池（大棱镜泉型）
        boolean mud = vnoise(seed ^ 0xAC1DL, sx, sz, 120) > 0.62;         // 酸性区（泥泉成片）
        // 0098 间歇泉：盆地里的小泉（非泥泉）约四成——硅华锥 + 喷口方块（会周期性喷发）
        boolean geyser = ctype == 0 && !mud && r < 2.2 && basin > 0.4 && ((h >>> 52) & 0xFF) < 102;   // 0110 只黄石型
        if (geyser) r = 1.8;   // 锥半径
        return new double[] {sx, sz, r, mud ? 1 : 0, 0, 2 + 4 * basin, (h >>> 3) & 0xFFFFF, geyser ? 1 : 0};
    }

    /**
     * 0090 黄石型破火山口热泉区：铺地表后在破火山口内（及高原上零星）撒热泉池与泥泉。热泉池：水面与池区最低地面齐平（四周不低于水面，不外溢），
     * 中心水深 2、池底方解石、中心岩浆块（冒泡）；外圈黄陶土（嗜热菌席）→ 橙陶土 → 方解石/白陶土（硅华裙边）。泥泉：泥块 + 棕陶土 + 夯实泥。
     * 只放在平坦处（周围高差 ≤2），避开河湖。站点按全局网格哈希，跨区块一致。
     */
    private static void hotSprings(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                   net.minecraft.core.BlockPos.MutableBlockPos bp) {
        if (com.wegener.terrain.macro.MacroTerrain.calderaAt(x0 + 8, z0 + 8) == null
            && com.wegener.terrain.macro.MacroTerrain.calderaAt(x0 - 12, z0 - 12) == null
            && com.wegener.terrain.macro.MacroTerrain.calderaAt(x0 + 28, z0 + 28) == null
            && com.wegener.terrain.macro.MacroTerrain.calderaAt(x0 - 12, z0 + 28) == null
            && com.wegener.terrain.macro.MacroTerrain.calderaAt(x0 + 28, z0 - 12) == null) return;
        long seed = com.wegener.climate.MacroClimate.seed();
        java.util.List<double[]> sites = new java.util.ArrayList<>();   // {x, z, r, 水面 y, 泥泉 0/1, 硅华裙宽}
        for (int gj = Math.floorDiv(z0 - 14, HS_G); gj <= Math.floorDiv(z0 + 30, HS_G); gj++) {
            for (int gi = Math.floorDiv(x0 - 14, HS_G); gi <= Math.floorDiv(x0 + 30, HS_G); gi++) {
                double[] c = springRaw(seed, gi, gj);
                if (c == null) continue;
                // 相邻格有更大的候选泉与之重叠 → 舍弃（各池水面按自己的池区定，重叠会两水面相接而漫流）；只用候选自身，跨区块一致
                boolean drop = false;
                for (int dj = -1; dj <= 1 && !drop; dj++) {
                    for (int di = -1; di <= 1 && !drop; di++) {
                        if (di == 0 && dj == 0) continue;
                        double[] o = springRaw(seed, gi + di, gj + dj);
                        if (o == null) continue;
                        if ((o[2] > c[2] || (o[2] == c[2] && o[6] > c[6])) && Math.hypot(o[0] - c[0], o[1] - c[1]) < c[2] + o[2] + 2) drop = true;
                    }
                }
                if (drop) continue;
                double sx = c[0], sz = c[1], r = c[2];
                if (WaterFill.top((int) sx, (int) sz) != WaterFill.NONE) continue;
                if (com.wegener.hydro.MacroHydro.channelProfile(sx, sz) != null) continue;
                int lv = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                int R = (int) Math.ceil(r + 2);
                for (int dz = -R; dz <= R; dz++) {
                    for (int dx = -R; dx <= R; dx++) {
                        double d = Math.hypot(dx, dz);
                        if (d > r + 2) continue;
                        int top = (int) Math.ceil(com.wegener.erosion.MacroErosion.finalHeight(sx + dx, sz + dz)) - 1;
                        if (d <= r + 1.5) lv = Math.min(lv, top);
                        hi = Math.max(hi, top);
                    }
                }
                if (hi - lv > 2 || lv < 64) continue;   // 只放在平坦处
                sites.add(new double[] {sx, sz, r, lv, c[3], c[5], c[7]});
            }
        }
        if (sites.isEmpty()) return;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                double[] best = null;
                double bd = Double.MAX_VALUE;
                for (double[] st : sites) {
                    double d = Math.hypot(x - st[0], z - st[1]);
                    if (d <= st[2] + 2 + st[5] && d - st[2] < bd) { bd = d - st[2]; best = st; }
                }
                if (best == null) continue;
                double d = Math.hypot(x - best[0], z - best[1]), r = best[2];
                int L = (int) best[3];
                boolean mud = best[4] > 0.5;
                double h0 = com.wegener.erosion.MacroErosion.finalHeight(x, z);
                int top = Integer.MIN_VALUE;
                net.minecraft.world.level.block.state.BlockState stTop = null;
                for (int y = (int) Math.ceil(h0) + 4, yEnd = (int) Math.floor(h0) - 4; y >= yEnd; y--) {
                    bp.set(x, y, z);
                    var st = chunk.getBlockState(bp);
                    if (!st.isAir()) { top = y; stTop = st; break; }
                }
                if (top == Integer.MIN_VALUE || !stTop.getFluidState().isEmpty()) continue;
                long hh = (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
                if (best[6] > 0.5 && d <= r) {
                    // 0098 间歇泉（只用原版方块，不喷发）：方解石硅华锥，锥顶 1 格水口——灵魂沙上的上升气泡柱持续翻滚冒泡（气泡柱不是液体方块，不结冰）。
                    // 以泉口中心列地面 B 为基准（各列地面可差 1–2 格）：中心 B+1 灵魂沙、B+2 气泡柱；四邻（d = 1）实心到 B+2 围住水口；外圈实心到 B+1
                    int B = (int) Math.ceil(com.wegener.erosion.MacroErosion.finalHeight(best[0], best[1])) - 1;
                    int capY = d < 0.71 ? B : d < 1.2 ? B + 2 : B + 1;
                    for (int y = top + 1; y <= capY; y++) {
                        bp.set(x, y, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.CALCITE.defaultBlockState(), false);
                    }
                    if (d < 0.71) {
                        bp.set(x, B + 1, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.SOUL_SAND.defaultBlockState(), false);
                        bp.set(x, B + 2, z);
                        chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BubbleColumnBlock.DRAG_DOWN, false), false);
                        for (int y = B + 3; y <= B + 6; y++) {
                            bp.set(x, y, z);
                            chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                        }
                    }
                    continue;
                }
                if (d <= r) {
                    int depth = mud ? 1 : (d < 0.5 * r ? 2 : 1);
                    for (int y = top; y > L; y--) { bp.set(x, y, z); chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false); }
                    for (int y = L; y > L - depth; y--) {
                        bp.set(x, y, z);
                        chunk.setBlockState(bp, mud ? net.minecraft.world.level.block.Blocks.MUD.defaultBlockState() : hotWater(), false);
                    }
                    bp.set(x, L - depth, z);
                    chunk.setBlockState(bp, (mud ? net.minecraft.world.level.block.Blocks.MUD
                        : d < 1.0 ? net.minecraft.world.level.block.Blocks.MAGMA_BLOCK : net.minecraft.world.level.block.Blocks.CALCITE).defaultBlockState(), false);
                } else {
                    double e = d - r;
                    var nb = e <= 1 ? (mud ? net.minecraft.world.level.block.Blocks.BROWN_TERRACOTTA : net.minecraft.world.level.block.Blocks.YELLOW_TERRACOTTA)
                        : e <= 2 ? (mud ? net.minecraft.world.level.block.Blocks.PACKED_MUD : net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA)
                        : (((hh >>> 33) % 10) < 10 - 6 * (e - 2) / best[5] ? (mud ? net.minecraft.world.level.block.Blocks.COARSE_DIRT
                            : ((hh >>> 40) & 1) == 0 ? net.minecraft.world.level.block.Blocks.CALCITE : net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA) : null);
                    if (nb == null) continue;
                    bp.set(x, top, z);
                    chunk.setBlockState(bp, nb.defaultBlockState(), false);
                }
            }
        }
    }

    /**
     * 0098 钙华阶地（猛犸温泉型）：破火山口外坡（re ~1.15–1.9）上 λ160 噪声最高 ~12% 的片区，缓—中坡（每格 0.12–0.8 格）；片区边界加噪声抖动。
     * 台阶层 L = 顶面层号 top = ceil(最终面) − 1 按 TR_STEP 格取整（全局纯函数，跨区块一致）：4 邻有更低层者 → 池缘（顶面方解石，在 L），
     * 否则 → 池（L 处换水、池底方解石）；高出 L 的那一格削掉。池四邻都不低于池面（同层是池/池缘，高层在 L 处实心），不外溢；
     * 更高的池不会挨着更低的列（那样它自己就是池缘）。台阶 1 格时池与池缘一两列就交替一次（细条纹）→ 2 格：坡度 0.3 时每级池宽 ~6 格、前缘 2 格高的钙华坎。
     */
    static final int TR_STEP = 2;

    private static int trLevel(double h) {
        return Math.floorDiv((int) Math.ceil(h) - 1, TR_STEP) * TR_STEP;
    }

    private static void travertine(net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0,
                                   net.minecraft.core.BlockPos.MutableBlockPos bp) {
        double[] cc = com.wegener.terrain.macro.MacroTerrain.calderaAt(x0 + 8, z0 + 8);
        if (cc == null || cc[1] < 1.0 || cc[1] > 2.05 || cc[5] != 0) return;   // 0110 钙华阶地只在黄石型
        long seed = com.wegener.climate.MacroClimate.seed();
        if (vnoise(seed ^ 0x7EA7L, x0 + 8, z0 + 8, 160) < 0.66) return;   // 片区外（留 ~半个波长余量）
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                double zone = vnoise(seed ^ 0x7EA7L, x, z, 160) + 0.06 * (vnoise(seed ^ 0x7EA8L, x, z, 22) - 0.5);
                if (zone < 0.78) continue;
                double[] ca = com.wegener.terrain.macro.MacroTerrain.calderaAt(x, z);
                double reLo = 1.15 + 0.16 * (vnoise(seed ^ 0x7EA9L, x, z, 45) - 0.5);
                if (ca == null || ca[1] < reLo || ca[1] > 1.9) continue;
                if (WaterFill.top(x, z) != WaterFill.NONE || com.wegener.hydro.MacroHydro.channelProfile(x, z) != null) continue;
                double h = com.wegener.erosion.MacroErosion.finalHeight(x, z);
                double hx = com.wegener.erosion.MacroErosion.finalHeight(x + 1, z), hxm = com.wegener.erosion.MacroErosion.finalHeight(x - 1, z);
                double hz = com.wegener.erosion.MacroErosion.finalHeight(x, z + 1), hzm = com.wegener.erosion.MacroErosion.finalHeight(x, z - 1);
                double g = Math.max(Math.abs(hx - hxm), Math.abs(hz - hzm)) * 0.5;
                if (g < 0.12 || g > 0.8) continue;
                int t = (int) Math.ceil(h) - 1, L = trLevel(h);
                boolean rim = trLevel(hx) < L || trLevel(hxm) < L || trLevel(hz) < L || trLevel(hzm) < L;
                bp.set(x, t, z);
                var cur = chunk.getBlockState(bp);
                if (cur.isAir() || !cur.getFluidState().isEmpty()) continue;   // 顶面不在预期处（被别的后处理改过）→ 不动
                bp.set(x, t + 1, z);
                if (!chunk.getBlockState(bp).isAir() && !chunk.getBlockState(bp).canBeReplaced()) continue;
                for (int y = t + 1; y > L; y--) {   // 削到台阶面（含顶上的草/花）
                    bp.set(x, y, z);
                    chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), false);
                }
                long hh = (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL) ^ seed;
                bp.set(x, L, z);
                if (rim) {
                    chunk.setBlockState(bp, (((hh >>> 41) & 7) < 2 ? net.minecraft.world.level.block.Blocks.WHITE_TERRACOTTA
                        : net.minecraft.world.level.block.Blocks.CALCITE).defaultBlockState(), false);
                    bp.set(x, L - 1, z);
                    chunk.setBlockState(bp, net.minecraft.world.level.block.Blocks.CALCITE.defaultBlockState(), false);
                } else {
                    chunk.setBlockState(bp, hotWater(), false);
                    bp.set(x, L - 1, z);
                    chunk.setBlockState(bp, (((hh >>> 37) & 7) < 1 ? net.minecraft.world.level.block.Blocks.ORANGE_TERRACOTTA
                        : net.minecraft.world.level.block.Blocks.CALCITE).defaultBlockState(), false);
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
        // 0080t：窗口外扩 R=8 格（原 1 格）——落差处高处的水流下后在下游溪面上铺开（原版流体最远 7 格），要按它预判垫岸
        final int R = 8, W = 16 + 2 * R;
        int yMax = level.getMaxBuildHeight() - 2;
        net.minecraft.core.BlockPos.MutableBlockPos bp = new net.minecraft.core.BlockPos.MutableBlockPos();
        int[][] wt = new int[W][W];   // 真实水面（最高含水方块的 y），无水 MIN
        int[][] of = new int[W][W];   // 实心顶之上第一格
        boolean any = false;
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            int x = x0 + i - R, z = z0 + j - R;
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
        // 0080t 预判跌水铺开：水列 7 格内有高它一格以上的水 → 高处的水跌下后在本列水面上铺一层（原版流动水），有效水面 +1。
        // 去掉跌水坎后（见 ②）实测：上游水越过落差在下游溪面上铺开、从两侧漫到与水面同高的岸上（小溪窗悬空水 0 → 19）
        int[][] eff = new int[W][W];
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            int t = wt[j][i];
            eff[j][i] = t;
            // 海平面高度（62）的水列也要算：入海前最后一段溪水在 y62，上游 y63 的水跌下来照样漫岸（小溪窗实测 6 列）
            if (t == Integer.MIN_VALUE || t < WaterFill.SEA - 1) continue;
            if (i < 1 || j < 1 || i >= W - 1 || j >= W - 1) continue;
            search:
            for (int dj = -7; dj <= 7; dj++) {
                int jj = j + dj;
                if (jj < 0 || jj >= W) continue;
                for (int di = -7; di <= 7; di++) {
                    int ii = i + di;
                    if (ii < 0 || ii >= W) continue;
                    if (wt[jj][ii] > t && wt[jj][ii] >= WaterFill.SEA) { eff[j][i] = t + 1; break search; }
                }
            }
        }
        // ① 托底：本区块水列里，水面以下被洞穴掏空的空气用河床材料填实（否则河水悬空、向洞里漏）
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int t = wt[lz + R][lx + R];
            if (t == Integer.MIN_VALUE || t < WaterFill.SEA) continue;
            int x = x0 + lx, z = z0 + lz;
            net.minecraft.world.level.block.state.BlockState bed = null;
            for (int y = of[lz + R][lx + R] - 1; y >= of[lz + R][lx + R] - 2 && bed == null; y--) {
                bp.set(x, y, z);
                var b = chunk.getBlockState(bp);
                if (!b.isAir() && b.getFluidState().isEmpty()) bed = b;
            }
            if (bed == null) bed = net.minecraft.world.level.block.Blocks.GRAVEL.defaultBlockState();
            boolean waterAbove = false;
            for (int y = t; y >= of[lz + R][lx + R]; y--) {
                bp.set(x, y, z);
                var b = chunk.getBlockState(bp);
                if (!b.getFluidState().isEmpty()) { waterAbove = true; continue; }
                if (waterAbove && b.isAir()) chunk.setBlockState(bp, bed, false);
            }
        }
        // ② 跌水坎 + 垫岸
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int i = lx + R, j = lz + R;
            int need = Math.max(Math.max(eff[j][i - 1], eff[j][i + 1]), Math.max(eff[j - 1][i], eff[j + 1][i]));
            if (need < WaterFill.SEA) continue;   // 四邻没有海平面以上的水（海水 ≤62 不溢上陆地）
            int x = x0 + lx, z = z0 + lz;
            int t = wt[j][i];
            // 0080t：本列有水就不动——原"水面低于四邻 → 填到四邻水面"会把河道每一级落差处整列填成土/草（跌水坎），
            // 用户"河流在落差的时候没有相连，而是错误地变成了其他方块"。水接水的落差留给原版流体，高处的水自然流下成跌水；只给干列垫岸
            if (t != Integer.MIN_VALUE) continue;
            int from = of[j][i];                                 // 河床/地面之上第一格
            if (t == Integer.MIN_VALUE && need < from) continue;  // 无水且地面已够高
            // 0113 瀑布口：本列在某河的河槽里、却被更低的河谷刻穿（床面低于本河河床 3 格以上，MacroHydro.waterLevel 在此不灌水）→ 不垫，
            // 上游的水从谷缘倾泻而下（原版流体）。用户"现在应该要允许瀑布"——0112 起这里留一段干河床，像河中途断了
            if (isFallLip(x, z)) {
                // 生成时放下的水是静止的（setBlockState 不排流体刻；原版只在邻格变化时才流）——不排刻的话水停在崖口成一面水墙（实测 2 窗悬空 2/6 列）。
                // 给四邻里高于本列地面的水排一个流体刻（同原版泉眼地物），区块转正后水自谷缘倾泻而下
                for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int wn = wt[j + d[1]][i + d[0]];
                    if (wn == Integer.MIN_VALUE || wn < from) continue;
                    bp.set(x + d[0], wn, z + d[1]);
                    var fs = level.getFluidState(bp);
                    if (!fs.isEmpty()) level.scheduleTick(bp.immutable(), fs.getType(), 1);
                }
                continue;
            }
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

    /** 0113 瀑布口判定（与 MacroHydro.waterLevel 的"被刻穿"条件同口径）。 */
    static boolean isFallLip(int x, int z) {
        double[] pr = com.wegener.hydro.MacroHydro.channelProfile(x, z);
        if (pr == null || pr[4] > 0.5 || pr[0] > Math.max(1.0, pr[1])) return false;
        return pr[2] - com.wegener.hydro.MacroHydro.finalHeight(x, z) > pr[3] + 3;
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
