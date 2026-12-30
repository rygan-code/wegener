package com.wegener.climate;

/**
 * 冻原与冰缘寒漠群系的草色哨兵识别及空间三色混合呈色（丹红褐草丘 × 琥珀赭黄莎草带 × 冷灰橄榄阴湿洼地）。
 * 纯坐标确定性混合，客户端与服务端 {@code WegenerMapDump} 共用同一呈色逻辑。
 */
public final class TundraColors {

    public static final int FOREST_TUNDRA_HEX = 0x8C7A47;
    public static final int TUNDRA_HEX = 0x86563A;
    public static final int PERIGLACIAL_HEX = 0x787362;

    private static final int RUSSET = 0x86563A;
    private static final int AMBER = 0x8F7A48;
    private static final int OLIVE = 0x66744E;
    private static final int GOLD_HEATH = 0x8C7A47;
    private static final int BARREN_STONE = 0x787362;
    private static final int BARREN_OLIVE = 0x697156;
    private static final int BARREN_OCHRE = 0x877A5C;

    private TundraColors() {}

    public static boolean isTundraGrassSentinel(int rgb) {
        int masked = rgb & 0xFFFFFF;
        return masked == FOREST_TUNDRA_HEX || masked == TUNDRA_HEX || masked == PERIGLACIAL_HEX;
    }

    public static int mixTundraGrass(int baseHex, double x, double z) {
        int masked = baseHex & 0xFFFFFF;
        double nCoarse = fbm(x, z, 112.0, 0x70A1L);
        double nFine = fbm(x, z, 34.0, 0x70B2L);
        double u = Math.max(0.0, Math.min(1.0, 0.5 + 0.42 * nCoarse + 0.24 * nFine));
        double w = Math.max(0.0, Math.min(1.0, 0.5 + 0.48 * fbm(x + 317.0, z - 193.0, 76.0, 0x70C3L)));
        if (masked == FOREST_TUNDRA_HEX) {
            int warm = lerpRgb(GOLD_HEATH, RUSSET, Math.max(0.0, (u - 0.35) / 0.65) * 0.72);
            return lerpRgb(warm, OLIVE, w * 0.42);
        }
        if (masked == PERIGLACIAL_HEX) {
            int cool = lerpRgb(BARREN_STONE, BARREN_OLIVE, u * 0.85);
            return lerpRgb(cool, BARREN_OCHRE, w * 0.50);
        }
        // TUNDRA_HEX：主湿苔原三色织锦（丹红越橘丘 × 赭黄莎草 × 冷橄榄湿洼）
        int a = lerpRgb(OLIVE, AMBER, Math.min(1.0, u * 1.45));
        return lerpRgb(a, RUSSET, Math.max(0.0, (w - 0.32) / 0.68));
    }

    private static double fbm(double x, double z, double wl, long salt) {
        return 0.68 * valueNoise(x / wl, z / wl, salt)
             + 0.32 * valueNoise(x / (wl * 0.48), z / (wl * 0.48), salt ^ 0x9E37L);
    }

    private static double valueNoise(double x, double z, long salt) {
        int ix = (int) Math.floor(x);
        int iz = (int) Math.floor(z);
        double fx = x - ix;
        double fz = z - iz;
        double ux = fx * fx * (3.0 - 2.0 * fx);
        double uz = fz * fz * (3.0 - 2.0 * fz);
        double v00 = hash01(ix, iz, salt);
        double v10 = hash01(ix + 1, iz, salt);
        double v01 = hash01(ix, iz + 1, salt);
        double v11 = hash01(ix + 1, iz + 1, salt);
        double a = v00 + (v10 - v00) * ux;
        double b = v01 + (v11 - v01) * ux;
        return (a + (b - a) * uz) * 2.0 - 1.0;
    }

    private static double hash01(int ix, int iz, long salt) {
        long h = salt * 0x9E3779B97F4A7C15L ^ (ix * 0xBF58476D1CE4E5B9L) ^ (iz * 0x94D049BB133111EBL);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static int lerpRgb(int c0, int c1, double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        int r0 = (c0 >>> 16) & 0xFF, g0 = (c0 >>> 8) & 0xFF, b0 = c0 & 0xFF;
        int r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int r = (int) Math.round(r0 + (r1 - r0) * t);
        int g = (int) Math.round(g0 + (g1 - g0) * t);
        int b = (int) Math.round(b0 + (b1 - b0) * t);
        return (r << 16) | (g << 8) | b;
    }
}
