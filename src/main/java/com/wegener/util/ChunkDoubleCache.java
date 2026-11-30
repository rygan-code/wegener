package com.wegener.util;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lock-free 16x16 chunk-tile double cache backed by VarHandle array element accesses.
 * Avoids boxing a double[1] node per column in hot terrain/hydro caches while preserving
 * thread-safe visibility on 64-bit floating-point entries (Double.NaN marks unpopulated slots).
 */
public final class ChunkDoubleCache {
    private static final VarHandle DOUBLE_ARR = MethodHandles.arrayElementVarHandle(double[].class);
    private static final int TILE_SIZE = 256;

    private final ConcurrentHashMap<Long, double[]> tiles = new ConcurrentHashMap<>();
    private final Object clearLock = new Object();
    private final int maxTiles;

    public ChunkDoubleCache(int maxTiles) {
        this.maxTiles = Math.max(64, maxTiles);
    }

    public double get(int bx, int bz) {
        int cx = bx >> 4;
        int cz = bz >> 4;
        double[] tile = tiles.get(HashKeys.of(cx, cz));
        if (tile == null) {
            return Double.NaN;
        }
        int idx = ((bz & 15) << 4) | (bx & 15);
        return (double) DOUBLE_ARR.getAcquire(tile, idx);
    }

    public void put(int bx, int bz, double value) {
        if (Double.isNaN(value)) {
            return;
        }
        int cx = bx >> 4;
        int cz = bz >> 4;
        long tileKey = HashKeys.of(cx, cz);
        double[] tile = tiles.get(tileKey);
        if (tile == null) {
            if (tiles.size() >= maxTiles) {
                synchronized (clearLock) {
                    if (tiles.size() >= maxTiles) {
                        tiles.clear();
                    }
                }
            }
            double[] fresh = new double[TILE_SIZE];
            Arrays.fill(fresh, Double.NaN);
            double[] prev = tiles.putIfAbsent(tileKey, fresh);
            tile = prev != null ? prev : fresh;
        }
        int idx = ((bz & 15) << 4) | (bx & 15);
        DOUBLE_ARR.setRelease(tile, idx, value);
    }

    public int tileCount() {
        return tiles.size();
    }

    public void clear() {
        tiles.clear();
    }
}
