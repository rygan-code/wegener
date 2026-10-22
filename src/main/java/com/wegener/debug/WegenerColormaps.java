package com.wegener.debug;

import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

/**
 * 官方草地/树叶 colormap 的自加载副本。
 *
 * <p>根因（实测）：{@code GrassColor.pixels} 全零初始化，{@code init()} 仅由客户端
 * 资源重载调用；专用服务器上未初始化，{@code Biome#getGrassColor} 对无覆盖色的
 * 群系返回黑色。本类把原版 colormap PNG 打进模组资源自行加载，采样公式逐行镜像
 * {@code GrassColor#get}，使服务器端导出与客户端呈色一致。</p>
 *
 * <p>资源来源：原版客户端 assets（textures/colormap/grass.png、foliage.png），
 * 经本机 NeoForge client-extra 缓存提取；仅用于本项目调试工具。</p>
 */
public final class WegenerColormaps {

    private static final int[] GRASS = load("/assets/wegener/colormap/grass.png");
    private static final int[] FOLIAGE = load("/assets/wegener/colormap/foliage.png");

    private WegenerColormaps() {}

    public static int grass(double temperature, double downfall) {
        return sample(GRASS, temperature, downfall);
    }

    public static int foliage(double temperature, double downfall) {
        return sample(FOLIAGE, temperature, downfall);
    }

    /** 镜像 GrassColor#get：纵轴湿度需先乘温度，索引 = j<<8|i（行主序 256 宽）。 */
    private static int sample(int[] pixels, double temperature, double humidity) {
        humidity *= temperature;
        int i = (int) ((1.0 - temperature) * 255.0);
        int j = (int) ((1.0 - humidity) * 255.0);
        int k = j << 8 | i;
        return k >= 0 && k < pixels.length ? pixels[k] : 0xFF000000;
    }

    private static int[] load(String resource) {
        try {
            BufferedImage image = ImageIO.read(WegenerColormaps.class.getResource(resource));
            if (image == null || image.getWidth() != 256 || image.getHeight() != 256) {
                throw new IllegalStateException("colormap 资源缺失或尺寸非 256x256: " + resource);
            }
            int[] argb = image.getRGB(0, 0, 256, 256, null, 0, 256);
            int[] rgb = new int[65536];
            for (int i = 0; i < 65536; i++) {
                rgb[i] = 0xFF000000 | (argb[i] & 0xFFFFFF); // 去 alpha 通道差异，统一打包
            }
            return rgb;
        } catch (Exception e) {
            throw new IllegalStateException("加载 colormap 失败: " + resource, e); // P5：显式失败
        }
    }
}
