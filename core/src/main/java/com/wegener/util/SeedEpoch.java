package com.wegener.util;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 全局多种子/多生命周期单调纪元计数器（取代 {@code Long.MIN_VALUE} 未绑定哨兵，防止并发跨种子写回污染）。
 * 每次 {@code bindSeed} 或关服均单调递增，从 {@code 1L} 开始，零号 {@code 0L} 仅代表未初始化槽位。
 */
public final class SeedEpoch {

    private static final AtomicLong WORLD = new AtomicLong(1L);
    private static final AtomicLong TERRAIN = new AtomicLong(1L);
    private static final AtomicLong CLIMATE = new AtomicLong(1L);
    private static final AtomicLong HYDRO = new AtomicLong(1L);
    private static final AtomicLong EROSION = new AtomicLong(1L);

    private SeedEpoch() {}

    public static long world() {
        return WORLD.get();
    }

    public static void advanceWorld() {
        WORLD.incrementAndGet();
    }

    public static long terrain() {
        return TERRAIN.get();
    }

    public static long nextTerrain() {
        WORLD.incrementAndGet();
        return TERRAIN.incrementAndGet();
    }

    public static long climate() {
        return CLIMATE.get();
    }

    public static long nextClimate() {
        WORLD.incrementAndGet();
        return CLIMATE.incrementAndGet();
    }

    public static long hydro() {
        return HYDRO.get();
    }

    public static long nextHydro() {
        WORLD.incrementAndGet();
        return HYDRO.incrementAndGet();
    }

    public static long erosion() {
        return EROSION.get();
    }

    public static long nextErosion() {
        WORLD.incrementAndGet();
        return EROSION.incrementAndGet();
    }
}
