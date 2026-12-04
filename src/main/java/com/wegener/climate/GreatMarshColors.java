package com.wegener.climate;

/**
 * 大泽湿地（{@code wegener:great_marsh}）随气候与局部微地形生境连续渐变的动态草色。
 *
 * <p>设计边界：
 * <ul>
 *   <li>数据域 {@code great_marsh.json} 写入哨兵色 {@link #GREAT_MARSH_GRASS_SENTINEL}（{@code 0x77AB56}），
 *       非 Wegener 世界或气候未绑定时原样退回该中性泽绿；</li>
 *   <li>气候已绑定时按连续年均温 {@code T} 与降水 {@code P} 平滑过渡三类大泽生境主色：
 *       温凉沼泽冷青绿（{@code 0x649E5A}）、温润江汉/洞庭亮翠绿（{@code 0x75B450}）、
 *       暖干内流绿洲/奥卡万戈金橄榄绿（{@code 0x92AE48}）；</li>
 *   <li>叠加 36–96 格尺度的连续平滑生境微起伏（绝不使用逐格噪声），避免整片湿地色块板结。</li>
 * </ul>
 */
public final class GreatMarshColors {
    /** {@code great_marsh.json} 中的 {@code grass_color} 哨兵值（7842646 = {@code 0x77AB56}）。 */
    public static final int GREAT_MARSH_GRASS_SENTINEL = 0x77AB56;

    private static final int COOL_MARSH_RGB = 0x649E5A;
    private static final int HUMID_MARSH_RGB = 0x75B450;
    private static final int ARID_OASIS_RGB = 0x92AE48;
    private static final int DEEP_SEDGE_RGB = 0x5D9452;
    private static final int SUNLIT_REED_RGB = 0x8CB052;

    private static final ThreadLocal<double[]> TL_TP = ThreadLocal.withInitial(() -> new double[2]);

    private GreatMarshColors() {}

    public static boolean isGreatMarshGrassSentinel(int rgb) {
        return (rgb & 0x00FFFFFF) == GREAT_MARSH_GRASS_SENTINEL;
    }

    public static int mixGreatMarshGrass(int base, double x, double z) {
        if (!MacroClimate.isBound()) {
            return base & 0x00FFFFFF;
        }
        double[] tp = TL_TP.get();
        MacroClimate.tempAndPrecip(x, z, 64.0, tp);
        double t = tp[0];
        double p = tp[1];

        double warmFrac = smoothstep(9.0, 23.0, t);
        int humidBase = lerpRgb(COOL_MARSH_RGB, HUMID_MARSH_RGB, warmFrac);

        double warmArid = smoothstep(17.5, 26.0, t) * (1.0 - smoothstep(0.28, 0.56, p));
        int regional = lerpRgb(humidBase, ARID_OASIS_RGB, warmArid);

        long seed = MacroClimate.seed();
        double macroPatch = 0.65 * valueNoise(seed ^ 0x64EA7C0L, x, z, 96.0)
                + 0.35 * valueNoise(seed ^ 0x64EA7C1L, x, z, 36.0);
        if (macroPatch >= 0.0) {
            return lerpRgb(regional, SUNLIT_REED_RGB, Math.min(0.22, macroPatch * 0.22));
        }
        return lerpRgb(regional, DEEP_SEDGE_RGB, Math.min(0.20, -macroPatch * 0.20));
    }

    private static double smoothstep(double edge0, double edge1, double x) {
        double t = (x - edge0) / (edge1 - edge0);
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    private static int lerpRgb(int a, int b, double t) {
        double k = Math.max(0.0, Math.min(1.0, t));
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) Math.round(ar + (br - ar) * k);
        int g = (int) Math.round(ag + (bg - ag) * k);
        int bl = (int) Math.round(ab + (bb - ab) * k);
        return (r << 16) | (g << 8) | bl;
    }

    private static double valueNoise(long seed, double x, double z, double scale) {
        double u = x / scale;
        double v = z / scale;
        int x0 = (int) Math.floor(u);
        int z0 = (int) Math.floor(v);
        double fx = u - x0;
        double fz = v - z0;
        double sx = fx * fx * (3.0 - 2.0 * fx);
        double sz = fz * fz * (3.0 - 2.0 * fz);
        double n00 = hashSigned(seed, x0, z0);
        double n10 = hashSigned(seed, x0 + 1, z0);
        double n01 = hashSigned(seed, x0, z0 + 1);
        double n11 = hashSigned(seed, x0 + 1, z0 + 1);
        double nx0 = n00 + (n10 - n00) * sx;
        double nx1 = n01 + (n11 - n01) * sx;
        return nx0 + (nx1 - nx0) * sz;
    }

    private static double hashSigned(long seed, int ix, int iz) {
        long h = seed ^ (ix * 0x9E3779B97F4A7C15L) ^ (iz * 0xBF58476D1CE4E5B9L);
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        return ((h >>> 40) / (double) (1L << 24)) * 2.0 - 1.0;
    }
}
