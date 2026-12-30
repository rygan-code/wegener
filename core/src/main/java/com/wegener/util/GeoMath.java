package com.wegener.util;

/**
 * Shared deterministic math and hashing primitives for Wegener terrain, climate, hydrology,
 * and erosion subsystems (zero allocation, bit-exact IEEE-754 operations).
 */
public final class GeoMath {
    private GeoMath() {}

    /** Cubic Hermite smoothstep mapping {@code v} from {@code [a, b]} to {@code [0, 1]}. */
    public static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    /** Cubic Hermite smoothstep on {@code t} clamped to {@code [0, 1]}. */
    public static double sstep01(double t) {
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    /** Clamp {@code v} into {@code [lo, hi]}. */
    public static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** Clamp integer {@code v} into {@code [lo, hi]}. */
    public static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** Clamp {@code v} into {@code [0, 1]}. */
    public static double clamp01(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }

    /** Linear interpolation {@code a + (b - a) * t}. */
    public static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** Bilinear interpolation across four grid corners {@code (a, b, c, d)}. */
    public static double bilerp(double a, double b, double c, double d, double tx, double tz) {
        double h0 = a + (b - a) * tx;
        double h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    /** Square {@code v * v}. */
    public static double sq(double v) {
        return v * v;
    }

    /** Fast bounded 2D Euclidean distance {@code sqrt(dx*dx + dz*dz)} (no overflow-guard overhead). */
    public static double dist2D(double dx, double dz) {
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** SplitMix64 bijective 64-bit finalizer. */
    public static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Deterministic 2D coordinate hash with SplitMix64 avalanche. */
    public static long hash2D(long seed, long x, long z) {
        return mix64(seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xBF58476D1CE4E5B9L));
    }

    /** Uniform double in {@code [0, 1)} derived from the top 53 bits of a mixed 64-bit hash. */
    public static double hash01(long h) {
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /** Uniform deterministic double in {@code [0, 1)} for {@code (seed, x, z)}. */
    public static double hash01(long seed, long x, long z) {
        return hash01(hash2D(seed, x, z));
    }
}
