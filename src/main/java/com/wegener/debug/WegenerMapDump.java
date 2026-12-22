package com.wegener.debug;

import com.mojang.logging.LogUtils;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * W0+ 调试工具：用本项目自己的生成管线采样，导出
 * ① 生物群系分布图 ② 海拔等高线图（标注水体）③ 水文图（河道/湖=灌水同源查询）④ 板块图（键色+边界类型）。
 *
 * <p>采样来源：底盘 {@link NoiseBasedChunkGenerator#getBaseHeight}（OCEAN_FLOOR_WG，
 * 即水下也取真地形）与 {@code BiomeSource#getNoiseBiome}；W1+ 替换层后本工具
 * 自动反映新行为（对生成器的假设以 instanceof 显式失败，不补造，P5）。
 * 0063g：③④ 视图——MacroHydro.waterLevel 即 buildSurface 灌水判定本身（河道/湖岸
 * 连续真形）；MacroTerrain.plateKey/plateKind 即板块镶嵌探针（边界=相邻键变化处，
 * 颜色=边界动力学类型）。</p>
 */
public final class WegenerMapDump {

    static final int MAX_SAMPLES = 4_000_000;
    private static final Path OUT_DIR = Path.of("wegener-maps");

    private WegenerMapDump() {}

    static String outputDirName() {
        return OUT_DIR.toAbsolutePath().toString();
    }

    public static int dump(ServerLevel level, int radius, int step, int interval, int centerX, int centerZ)
            throws IOException {
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        if (!(generator instanceof com.wegener.worldgen.WegenerChunkGenerator noiseGenerator)) {
            throw new IllegalStateException("W0 地图导出只支持 WegenerChunkGenerator 底盘，当前: " + generator.getClass());
        }

        int size = 2 * radius / step + 1;
        if ((long) size * size > MAX_SAMPLES) {
            throw new IllegalArgumentException("采样数 " + (long) size * size + " 超上限 " + MAX_SAMPLES + "，请增大 step 或减小 radius");
        }

        long seed = level.getSeed();
        com.wegener.worldgen.WegenerChunkGenerator.ensureAllBound(seed);
        long dumpEpoch = com.wegener.util.SeedEpoch.world();
        NoiseGeneratorSettings settings = noiseGenerator.generatorSettings().value();
        int seaLevel = settings.seaLevel();
        RandomState randomState = RandomState.create(
            settings, level.registryAccess().lookupOrThrow(Registries.NOISE), seed);

        int minYQuart = level.getMinBuildHeight() >> 2;
        int maxYQuart = (level.getMaxBuildHeight() - 1) >> 2;

        int[][] heights = new int[size][size];
        Holder<Biome>[][] biomes = new Holder[size][size];
        int[][] colors = new int[size][size];
        long[][] plateKeys = new long[size][size];
        int[][] plateKinds = new int[size][size];
        int progressStep = Math.max(1, size / 10);
        for (int j = 0; j < size; j++) {
            if (!level.getServer().isRunning() || com.wegener.util.SeedEpoch.world() != dumpEpoch) {
                LogUtils.getLogger().info("[Wegener] 检测到停服或世界/种子切换，中止地图导出");
                return 0;
            }
            if (j % progressStep == 0) {
                LogUtils.getLogger().info("[Wegener] 地图采样进度：行 {}/{} ({}%)", j, size, j * 100 / size);
            }
            int gz = centerZ - radius + j * step;
            for (int i = 0; i < size; i++) {
                int gx = centerX - radius + i * step;
                int h = noiseGenerator.getBaseHeight(gx, gz, Heightmap.Types.OCEAN_FLOOR_WG, level, randomState);
                heights[j][i] = h;
                int quartY = Math.max(minYQuart, Math.min(maxYQuart, h >> 2));
                Holder<Biome> holder = generator.getBiomeSource().getNoiseBiome(gx >> 2, quartY, gz >> 2, randomState.sampler());
                biomes[j][i] = holder;
                colors[j][i] = biomeColor(holder, gx, gz);
                // 0063g：板块视图采样（与生成管线同源探针）
                plateKeys[j][i] = com.wegener.terrain.macro.MacroTerrain.plateKey(gx, gz);
                plateKinds[j][i] = com.wegener.terrain.macro.MacroTerrain.plateKind(gx, gz);
            }
        }

        int minHStep = Math.max(4, (int) Math.ceil((2.0 * radius) / (Math.sqrt(MAX_SAMPLES) - 1.0)));
        int hStep = Math.max(minHStep, step / 2);
        BufferedImage hydroImg = renderHydroPass(level, dumpEpoch, radius, centerX, centerZ, hStep, seaLevel);
        if (hydroImg == null || !level.getServer().isRunning() || com.wegener.util.SeedEpoch.world() != dumpEpoch) {
            LogUtils.getLogger().info("[Wegener] 检测到停服或世界/种子切换，中止地图导出");
            return 0;
        }

        Files.createDirectories(OUT_DIR);
        String tag = "s" + seed + "-r" + radius + "-st" + step + "-i" + interval + "-c" + centerX + "_" + centerZ;
        writePng(OUT_DIR.resolve("biome-" + tag + ".png"), renderBiomes(colors));
        writePng(OUT_DIR.resolve("height-" + tag + ".png"), renderHeights(heights, seaLevel, interval));
        writePng(OUT_DIR.resolve("plates-" + tag + ".png"), renderPlates(plateKeys, plateKinds));
        // 0063h：水文视图独立通道，加密采样（主 step 16 曾漏采宽 7-10 的窄河——河道蓝仅 0.15% 集中于两条大河）
        writePng(OUT_DIR.resolve("hydro-" + tag + ".png"), hydroImg);   // 0063i：8→4——溪流宽 ~3.7 需 step≤4 采样
        writeLegend(OUT_DIR.resolve("legend-biome-" + tag + ".txt"), biomes, level);

        int samples = size * size;
        LogUtils.getLogger().info("[Wegener] 地图导出完成：{}x{} 采样（step={}），输出目录 {}，seaLevel={}",
            size, size, step, OUT_DIR.toAbsolutePath(), seaLevel);
        return samples;
    }

    private static BufferedImage renderBiomes(int[][] colors) {
        int size = colors.length;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                img.setRGB(i, j, colors[j][i]);
            }
        }
        return img;
    }

    /**
     * 官方配色：陆地用游戏草方块染色路径 {@link Biome#getGrassColor(double, double)}
     * （含恶地等固定覆盖色、沼泽/黑森林的位置噪声 modifier；气候 colormap 用自带官方副本，见 WegenerColormaps）；
     * 水体用官方 {@link Biome#getWaterColor()}，海洋按 {@link Biome#getBaseTemperature()}
     * 冷暖偏移（冰洋偏冰白）、deep 变体压暗。
     */
    private static int biomeColor(Holder<Biome> holder, int x, int z) {
        String path = holder.unwrapKey().map(k -> k.location().getPath()).orElse("unknown");
        Biome biome = holder.value();
        if (path.endsWith("ocean")) {
            int water = biome.getWaterColor();
            float temp = biome.getBaseTemperature();
            // 冷水（冰洋系）向冰白偏移，暖水保持官方水色；deep 变体压暗 15%
            float cold = Math.min(1.0f, Math.max(0.0f, (0.5f - temp) * 2.0f));
            int r = (water >> 16) & 0xFF, g = (water >> 8) & 0xFF, b = water & 0xFF;
            int tintedR = (int) (r + (215 - r) * cold * 0.55f);
            int tintedG = (int) (g + (235 - g) * cold * 0.55f);
            int tintedB = (int) (b + (245 - b) * cold * 0.55f);
            float dark = path.startsWith("deep") ? 0.85f : 1.0f;
            return rgb((int) (tintedR * dark), (int) (tintedG * dark), (int) (tintedB * dark));
        }
        if (path.contains("river")) {
            return lighten(biome.getWaterColor(), 0.12f);
        }
        if (path.contains("beach") || path.contains("shore")) {
            return rgb(222, 208, 160); // 沙色（草色在滩涂上不可读）
        }
        // 镜像 Biome#getGrassColor，但 colormap 用自带副本（服务器端 GrassColor 未初始化，恒黑）
        var effects = biome.getSpecialEffects();
        var climate = biome.getModifiedClimateSettings();
        double temperature = net.minecraft.util.Mth.clamp(climate.temperature(), 0.0F, 1.0F);
        double downfall = net.minecraft.util.Mth.clamp(climate.downfall(), 0.0F, 1.0F);
        int base = effects.getGrassColorOverride().orElseGet(() -> WegenerColormaps.grass(temperature, downfall));
        if (com.wegener.climate.TundraColors.isTundraGrassSentinel(base)) {
            return com.wegener.climate.TundraColors.mixTundraGrass(base, x, z);
        }
        if (com.wegener.climate.GreatMarshColors.isGreatMarshGrassSentinel(base)) {
            return com.wegener.climate.GreatMarshColors.mixGreatMarshGrass(base, x, z);
        }
        return effects.getGrassColorModifier().modifyColor(x, z, base);
    }

    private static BufferedImage renderHeights(int[][] heights, int seaLevel, int interval) {
        int size = heights.length;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                int h = heights[j][i];
                int rgb = h < seaLevel ? waterColor(seaLevel - h) : landColor(h - seaLevel);

                int right = heights[j][Math.min(i + 1, size - 1)];
                int down = heights[Math.min(j + 1, size - 1)][i];
                boolean seaCross = (h < seaLevel) != (right < seaLevel) || (h < seaLevel) != (down < seaLevel);
                boolean contour = crossesInterval(h, right, interval) || crossesInterval(h, down, interval);

                if (seaCross) {
                    rgb = rgb(10, 30, 70); // 岸线（水体边界）加粗深色
                } else if (contour) {
                    rgb = darken(rgb, 0.55f);
                }
                img.setRGB(i, j, rgb);
            }
        }
        return img;
    }

    private static boolean crossesInterval(int a, int b, int interval) {
        return Math.floorDiv(a, interval) != Math.floorDiv(b, interval);
    }

    /**
     * 0063g/h 水文图（独立加密通道）：底=浅化的海/陆；深蓝=常流河道（waterLevel 即
     * buildSurface 灌水判定，含蜿蜒）；冰蓝=冻河段（T&lt;0）；湖蓝=湖；淡蓝底=河格网络范围
     * （512 水网格粒度）。0063h：step8 独立采样——主 step16 对宽 7-10 的窄河漏采。
     */
    private static BufferedImage renderHydroPass(ServerLevel level, long dumpEpoch, int radius, int centerX, int centerZ, int hStep, int seaLevel)
            throws IOException {
        int size = 2 * radius / hStep + 1;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        int progressStep = Math.max(1, size / 10);
        for (int j = 0; j < size; j++) {
            if (!level.getServer().isRunning() || com.wegener.util.SeedEpoch.world() != dumpEpoch) {
                return null;
            }
            if (j % progressStep == 0) {
                LogUtils.getLogger().info("[Wegener] 水文通道进度：行 {}/{} ({}%)", j, size, j * 100 / size);
            }
            int gz = centerZ - radius + j * hStep;
            for (int i = 0; i < size; i++) {
                int gx = centerX - radius + i * hStep;
                double h1 = com.wegener.erosion.MacroErosion.finalHeight(gx, gz);
                double wetSea = seaLevel - 1.0;
                int rgb = h1 <= wetSea
                    ? lighten(waterColor((int) (seaLevel - h1)), 0.55f)
                    : rgb(216, 213, 197);
                double[] ci = com.wegener.hydro.MacroHydro.cellInfo(gx, gz);
                boolean lakeCell = ci[4] > 0.5, riverCell = ci[3] > 0.5;
                if (riverCell && !lakeCell) {
                    rgb = blend(rgb, rgb(120, 170, 230), 0.45f);   // 河格网络淡底
                }
                int lavaTop = com.wegener.worldgen.WaterFill.lavaTop(gx, gz);
                if (lavaTop != com.wegener.worldgen.WaterFill.NONE) {
                    rgb = rgb(235, 90, 20);                    // 火山口岩浆湖
                } else {
                    double wl = com.wegener.hydro.MacroHydro.waterLevel(gx, gz);
                    if (!Double.isNaN(wl)) {
                        // 0063l：湖色=湖面连通分量水（含亚格岸带延伸），河道水才走河/冻河色
                        double lwl = com.wegener.hydro.MacroHydro.lakeWaterLevel(gx, gz);
                        if (lakeCell || (!Double.isNaN(lwl)
                                && Math.abs(wl - com.wegener.util.ElevationCap.softTopCap(lwl)) < 1e-4)) {
                            rgb = rgb(45, 135, 190);                   // 湖（含穿流湖出流格）
                        } else if (com.wegener.climate.MacroClimate.temperature(gx, gz) < 0) {
                            rgb = rgb(150, 202, 228);                  // 冻河
                        } else {
                            rgb = rgb(20, 70, 200);                    // 常流河
                        }
                    } else if (h1 > wetSea) {
                        int wTop = com.wegener.worldgen.WaterFill.top(gx, gz);
                        if (wTop != com.wegener.worldgen.WaterFill.NONE) {
                            rgb = com.wegener.climate.MacroClimate.temperature(gx, gz) < 0
                                ? rgb(150, 202, 228)               // 冰面水体（冻溪/小湖/破火山口冰湖）
                                : rgb(45, 135, 190);               // 小溪/小湖/牛轭湖/溶潭/火山口水湖
                        }
                    }
                }
                img.setRGB(i, j, rgb);
            }
        }
        return img;
    }

    /** 0063g 板块图：板块键着色马赛克；边界像素按边界动力学**全类型**着色
     *  （碰撞红/俯冲橙/洋脊青/走滑紫/残余海褐/裂谷黄/被动灰/岛弧绿）。
     *  修正：kind 4–7 曾被 default 一律画成被动灰，板块图因此低估裂谷/岛弧/残余海。 */
    private static BufferedImage renderPlates(long[][] plateKeys, int[][] plateKinds) {
        int size = plateKeys.length;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                long k = plateKeys[j][i];
                int c = rgb((int) ((k >>> 40) & 0xFF), (int) ((k >>> 24) & 0xFF), (int) ((k >>> 8) & 0xFF));
                boolean edge = (i + 1 < size && plateKeys[j][i + 1] != k) || (j + 1 < size && plateKeys[j + 1][i] != k);
                if (edge) {
                    c = switch (plateKinds[j][i]) {
                        case 0 -> rgb(200, 30, 30);    // 陆陆碰撞（缝合带）
                        case 1 -> rgb(240, 140, 30);   // 俯冲（海沟-弧）
                        case 2 -> rgb(30, 190, 200);   // 洋中脊
                        case 3 -> rgb(170, 60, 200);   // 走滑
                        case 4 -> rgb(150, 100, 60);   // 残余海
                        case 5 -> rgb(250, 210, 50);   // 裂谷
                        case 6, -1 -> rgb(120, 120, 120); // 被动陆缘（plateKind 对 passive 直接返回 -1）
                        case 7 -> rgb(90, 220, 140);   // 洋内岛弧
                        default -> rgb(120, 120, 120);
                    };
                }
                img.setRGB(i, j, c);
            }
        }
        return img;
    }

    private static int blend(int c0, int c1, float t) {
        return lerp(c0, c1, t);
    }

    private static int waterColor(int depth) {
        float t = Math.min(1.0f, depth / 130.0f); // 扩深：海沟(-50..-90)与洋盆(-42)可区分
        return rgb((int) (110 - 90 * t), (int) (170 - 130 * t), (int) (215 - 125 * t));
    }

    private static int landColor(int above) {
        if (above <= 40) { // 平原：绿
            float t = above / 40.0f;
            return lerp(rgb(110, 170, 80), rgb(150, 165, 95), t);
        }
        if (above <= 120) { // 丘陵→山地：绿棕
            float t = (above - 40) / 80.0f;
            return lerp(rgb(150, 165, 95), rgb(140, 110, 80), t);
        }
        float t = Math.min(1.0f, (above - 120) / 180.0f); // 高山：棕→雪
        return lerp(rgb(140, 110, 80), rgb(240, 240, 240), t);
    }

    private static void writeLegend(Path path, Holder<Biome>[][] biomes, ServerLevel level) throws IOException {
        Map<String, Integer> counts = new HashMap<>();
        for (Holder<Biome>[] row : biomes) {
            for (Holder<Biome> holder : row) {
                String name = holder.unwrapKey().map(ResourceKey::location).map(Object::toString).orElse("unknown");
                counts.merge(name, 1, Integer::sum);
            }
        }
        Map<String, Integer> repColor = new HashMap<>();
        for (Holder<Biome>[] row : biomes) {
            for (Holder<Biome> holder : row) {
                String name = holder.unwrapKey().map(ResourceKey::location).map(Object::toString).orElse("unknown");
                repColor.putIfAbsent(name, biomeColor(holder, 0, 0));
            }
        }
        List<String> lines = new ArrayList<>();
        lines.add("# 生物群系图例（出现次数降序；色=官方草色/水色采样）");
        counts.entrySet().stream()
            .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(e -> -e.getValue()))
            .forEach(e -> lines.add(String.format(java.util.Locale.ROOT, "%6d  #%06X  %s", e.getValue(), repColor.get(e.getKey()) & 0xFFFFFF, e.getKey())));
        Files.write(path, lines, StandardCharsets.UTF_8);
    }

    private static void writePng(Path path, BufferedImage img) throws IOException {
        if (!ImageIO.write(img, "png", path.toFile())) {
            throw new IOException("No PNG ImageWriter available for " + path);
        }
    }

    private static int rgb(int r, int g, int b) {
        return (r << 16) | (g << 8) | b;
    }

    private static int lerp(int c0, int c1, float t) {
        int r = (int) (((c0 >> 16) & 0xFF) + ((((c1 >> 16) & 0xFF) - ((c0 >> 16) & 0xFF)) * t));
        int g = (int) (((c0 >> 8) & 0xFF) + ((((c1 >> 8) & 0xFF) - ((c0 >> 8) & 0xFF)) * t));
        int b = (int) ((c0 & 0xFF) + (((c1 & 0xFF) - (c0 & 0xFF)) * t));
        return rgb(r, g, b);
    }

    private static int lighten(int c, float f) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return rgb((int) (r + (255 - r) * f), (int) (g + (255 - g) * f), (int) (b + (255 - b) * f));
    }

    private static int darken(int c, float f) {
        return rgb((int) (((c >> 16) & 0xFF) * f), (int) (((c >> 8) & 0xFF) * f), (int) ((c & 0xFF) * f));
    }



}
