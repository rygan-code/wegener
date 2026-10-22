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
 * ① 生物群系分布图 ② 海拔等高线图（标注水体）。
 *
 * <p>采样来源：底盘 {@link NoiseBasedChunkGenerator#getBaseHeight}（OCEAN_FLOOR_WG，
 * 即水下也取真地形）与 {@code BiomeSource#getNoiseBiome}；W1+ 替换层后本工具
 * 自动反映新行为（对生成器的假设以 instanceof 显式失败，不补造，P5）。</p>
 */
public final class WegenerMapDump {

    private static final int MAX_SAMPLES = 4_000_000;
    private static final Path OUT_DIR = Path.of("wegener-maps");

    private WegenerMapDump() {}

    static String outputDirName() {
        return OUT_DIR.toAbsolutePath().toString();
    }

    public static int dump(ServerLevel level, int radius, int step, int interval, int centerX, int centerZ)
            throws IOException {
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        if (!(generator instanceof NoiseBasedChunkGenerator noiseGenerator)) {
            throw new IllegalStateException("W0 地图导出只支持 NoiseBasedChunkGenerator 底盘，当前: " + generator.getClass());
        }

        int size = 2 * radius / step + 1;
        if ((long) size * size > MAX_SAMPLES) {
            throw new IllegalArgumentException("采样数 " + (long) size * size + " 超上限 " + MAX_SAMPLES + "，请增大 step 或减小 radius");
        }

        long seed = level.getSeed();
        NoiseGeneratorSettings settings = noiseGenerator.generatorSettings().value();
        int seaLevel = settings.seaLevel();
        RandomState randomState = RandomState.create(
            settings, level.registryAccess().lookupOrThrow(Registries.NOISE), seed);

        int minYQuart = level.getMinBuildHeight() >> 2;
        int maxYQuart = (level.getMaxBuildHeight() - 1) >> 2;

        int[][] heights = new int[size][size];
        Holder<Biome>[][] biomes = new Holder[size][size];
        int progressStep = Math.max(1, size / 10);
        for (int j = 0; j < size; j++) {
            if (j % progressStep == 0) {
                LogUtils.getLogger().info("[Wegener] 地图采样进度：行 {}/{} ({}%)", j, size, j * 100 / size);
            }
            int gz = centerZ - radius + j * step;
            for (int i = 0; i < size; i++) {
                int gx = centerX - radius + i * step;
                int h = noiseGenerator.getBaseHeight(gx, gz, Heightmap.Types.OCEAN_FLOOR_WG, level, randomState);
                heights[j][i] = h;
                int quartY = Math.max(minYQuart, Math.min(maxYQuart, h >> 2));
                biomes[j][i] = generator.getBiomeSource().getNoiseBiome(gx >> 2, quartY, gz >> 2, randomState.sampler());
            }
        }

        Files.createDirectories(OUT_DIR);
        String tag = "s" + seed + "-r" + radius + "-st" + step + "-i" + interval + "-c" + centerX + "_" + centerZ;
        writePng(OUT_DIR.resolve("biome-" + tag + ".png"), renderBiomes(biomes));
        writePng(OUT_DIR.resolve("height-" + tag + ".png"), renderHeights(heights, seaLevel, interval));
        writeLegend(OUT_DIR.resolve("legend-biome-" + tag + ".txt"), biomes, level);

        int samples = size * size;
        LogUtils.getLogger().info("[Wegener] 地图导出完成：{}x{} 采样（step={}），输出目录 {}，seaLevel={}",
            size, size, step, OUT_DIR.toAbsolutePath(), seaLevel);
        return samples;
    }

    private static BufferedImage renderBiomes(Holder<Biome>[][] biomes) {
        int size = biomes.length;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                img.setRGB(i, j, biomeColor(biomes[j][i]));
            }
        }
        return img;
    }

    private static int biomeColor(Holder<Biome> holder) {
        String name = holder.unwrapKey().map(k -> k.location().getPath()).orElse("unknown");
        if (name.endsWith("ocean") || name.equals("deep_frozen_ocean")) {
            int depth = name.startsWith("deep") ? 40 : 90;
            return rgb(30 + depth / 3, 80 + depth / 2, 140 + depth);
        }
        if (name.contains("river")) {
            return rgb(70, 130, 200);
        }
        if (name.contains("beach") || name.contains("shore")) {
            return rgb(222, 205, 150);
        }
        // 稳定哈希配色：同名生物群系永远同色
        float hue = (float) ((Math.abs(name.hashCode() * 2654435761L) % 360) / 360.0);
        return hsv(hue, 0.45f, 0.78f);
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

    private static int waterColor(int depth) {
        float t = Math.min(1.0f, depth / 48.0f);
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
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (Holder<Biome>[] row : biomes) {
            for (Holder<Biome> holder : row) {
                String name = holder.unwrapKey().map(ResourceKey::location).map(Object::toString).orElse("unknown");
                counts.merge(name, 1, Integer::sum);
            }
        }
        List<String> lines = new ArrayList<>();
        lines.add("# 生物群系图例（出现次数降序）");
        counts.entrySet().stream()
            .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(e -> -e.getValue()))
            .forEach(e -> lines.add(String.format("%6d  %s", e.getValue(), e.getKey())));
        Files.write(path, lines, StandardCharsets.UTF_8);
    }

    private static void writePng(Path path, BufferedImage img) throws IOException {
        ImageIO.write(img, "png", path.toFile());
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

    private static int darken(int c, float f) {
        return rgb((int) (((c >> 16) & 0xFF) * f), (int) (((c >> 8) & 0xFF) * f), (int) ((c & 0xFF) * f));
    }

    private static int hsv(float h, float s, float v) {
        int hi = (int) (h * 6.0f);
        float f = h * 6.0f - hi;
        float p = v * (1 - s);
        float q = v * (1 - f * s);
        float t = v * (1 - (1 - f) * s);
        return switch (hi % 6) {
            case 0 -> rgb(f2i(v), f2i(t), f2i(p));
            case 1 -> rgb(f2i(q), f2i(v), f2i(p));
            case 2 -> rgb(f2i(p), f2i(v), f2i(t));
            case 3 -> rgb(f2i(p), f2i(q), f2i(v));
            case 4 -> rgb(f2i(t), f2i(p), f2i(v));
            default -> rgb(f2i(v), f2i(p), f2i(q));
        };
    }

    private static int f2i(float f) {
        return Math.max(0, Math.min(255, (int) (f * 255.0f)));
    }

}
