package com.wegener.util;

/**
 * Shared deterministic 2D Perlin, fBm, ridged, and smooth value noise primitives with a
 * lightweight thread-local gradient cache (zero heap allocation on hot paths).
 */
public final class NoiseMath {
    private NoiseMath() {}

    private static final class GradCache {
        static final int MASK = 1023;
        final long[] gh = new long[1024];
        final double[] gc = new double[1024];
        final double[] gs = new double[1024];
        final boolean[] gv = new boolean[1024];
    }

    private static final ThreadLocal<GradCache> GRAD = ThreadLocal.withInitial(GradCache::new);

    /** 2D gradient Perlin noise (quintic fade). */
    public static double perlin(long seed, double x, double z) {
        return perlin(GRAD.get(), seed, x, z);
    }

    /** Fractal Brownian motion gradient noise normalized to roughly {@code [-1, 1]}. */
    public static double fbm(long seed, double x, double z, double wl, int oct, double persist) {
        GradCache m = GRAD.get();
        double sum = 0.0, amp = 1.0, norm = 0.0;
        for (int o = 0; o < oct; o++) {
            sum += amp * perlin(m, seed + o * 0x9E37L, x / wl, z / wl);
            norm += amp;
            amp *= persist;
            wl *= 0.5;
        }
        return sum / norm * 3.5;
    }

    /** Two-octave sharp ridged noise in {@code [0, 1]}. */
    public static double ridged(long seed, double x, double z, double wl) {
        GradCache m = GRAD.get();
        double a = 1.0 - Math.abs(perlin(m, seed, x / wl, z / wl) * 1.6);
        double b = 1.0 - Math.abs(perlin(m, seed + 0x51L, x / (wl * 0.5), z / (wl * 0.5)) * 1.6);
        if (a < 0.0) a = 0.0;
        if (b < 0.0) b = 0.0;
        return a * a * 0.7 + b * b * 0.3;
    }

    /** C2 soft-crest ridged noise in {@code [0, 1]} avoiding single-block ridge creases. */
    public static double softRidged(long seed, double x, double z, double wl, double eps) {
        GradCache m = GRAD.get();
        double v1 = perlin(m, seed, x / wl, z / wl) * 1.55;
        double a = GeoMath.clamp01(1.0 - Math.sqrt(v1 * v1 + eps * eps) + eps);
        double v2 = perlin(m, seed + 0x51L, x / (wl * 0.5), z / (wl * 0.5)) * 1.55;
        double b = GeoMath.clamp01(1.0 - Math.sqrt(v2 * v2 + eps * eps) + eps);
        return a * a * 0.90 + b * b * 0.10;
    }

    /** Smooth 2D value noise in {@code [0, 1)}. */
    public static double vnoise(long seed, double x, double z, double wl) {
        double fx = x / wl, fz = z / wl;
        long i = (long) Math.floor(fx), j = (long) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        tx = tx * tx * (3.0 - 2.0 * tx);
        tz = tz * tz * (3.0 - 2.0 * tz);
        double a = vhash01(seed, i, j), b = vhash01(seed, i + 1, j);
        double c = vhash01(seed, i, j + 1), d = vhash01(seed, i + 1, j + 1);
        return (a + (b - a) * tx) * (1.0 - tz) + (c + (d - c) * tx) * tz;
    }

    /** Multi-octave smooth value noise in {@code [0, 1)}. */
    public static double fbmValue(long seed, double x, double z, double wl, int oct, double persist) {
        double sum = 0.0, amp = 1.0, norm = 0.0;
        for (int o = 0; o < oct; o++) {
            sum += amp * vnoise(seed + o * 0x9E3779B97F4A7C15L, x, z, wl);
            norm += amp;
            amp *= persist;
            wl *= 0.5;
        }
        return sum / norm;
    }

    private static double vhash01(long seed, long i, long j) {
        long h = seed + i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return ((h >>> 11) & 0xFFFFFL) / (double) 0x100000L;
    }

    private static double perlin(GradCache m, long seed, double x, double z) {
        long ix = (long) Math.floor(x), iz = (long) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double u = fx * fx * fx * (fx * (fx * 6.0 - 15.0) + 10.0);
        double v = fz * fz * fz * (fz * (fz * 6.0 - 15.0) + 10.0);
        double n00 = grad(m, seed, ix, iz, fx, fz);
        double n10 = grad(m, seed, ix + 1, iz, fx - 1.0, fz);
        double n01 = grad(m, seed, ix, iz + 1, fx, fz - 1.0);
        double n11 = grad(m, seed, ix + 1, iz + 1, fx - 1.0, fz - 1.0);
        double a = n00 + (n10 - n00) * u;
        double b = n01 + (n11 - n01) * u;
        return a + (b - a) * v;
    }

    private static double grad(GradCache m, long seed, long ix, long iz, double dx, double dz) {
        long h = seed * 0x9E3779B97F4A7C15L + ix * 0xBF58476D1CE4E5B9L + iz * 0x94D049BB133111EBL;
        h ^= h >>> 31;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        int slot = (int) h & GradCache.MASK;
        if (m.gv[slot] && m.gh[slot] == h) {
            return m.gc[slot] * dx + m.gs[slot] * dz;
        }
        double ang = (h >>> 11) * (1.0 / (1L << 53)) * (Math.PI * 2.0);
        double c = Math.cos(ang), s = Math.sin(ang);
        m.gh[slot] = h;
        m.gc[slot] = c;
        m.gs[slot] = s;
        m.gv[slot] = true;
        return c * dx + s * dz;
    }
}
