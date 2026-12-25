package com.wegener.util;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lock-free 16x16 chunk-tile double cache backed by VarHandle array accesses and
 * 2-generation ring eviction ({@code hot} / {@code prev}).
 *
 * <p>Eliminates {@code Long} boxing on hot lookups/writes via primitive open-addressing
 * tables and avoids full-cache eviction storms by rotating {@code hot -> prev} and
 * dropping only {@code prev}. {@link #getIfPresent(int, int)} performs a strictly
 * read-only lookup without promoting, inserting, or rotating.</p>
 */
public final class ChunkDoubleCache {
    private static final VarHandle DOUBLE_ARR = MethodHandles.arrayElementVarHandle(double[].class);
    private static final VarHandle LONG_ARR = MethodHandles.arrayElementVarHandle(long[].class);
    private static final VarHandle TILE_ARR = MethodHandles.arrayElementVarHandle(double[][].class);
    private static final int TILE_SIZE = 256;

    private static final class GenTable {
        final long[] keys;
        final double[][] vals;
        final int mask;
        final AtomicInteger count = new AtomicInteger();

        GenTable(int capacity) {
            this.keys = new long[capacity];
            this.vals = new double[capacity][];
            this.mask = capacity - 1;
        }

        double[] find(long packed, int hash) {
            long[] ks = this.keys;
            double[][] vs = this.vals;
            int m = this.mask;
            int idx = hash & m;
            for (int step = 0; step <= m; step++) {
                long k = (long) LONG_ARR.getAcquire(ks, idx);
                if (k == packed) {
                    double[] tile = (double[]) TILE_ARR.getAcquire(vs, idx);
                    while (tile == null) {
                        Thread.onSpinWait();
                        tile = (double[]) TILE_ARR.getAcquire(vs, idx);
                    }
                    return tile;
                }
                if (k == 0L) {
                    return null;
                }
                idx = (idx + 1) & m;
            }
            return null;
        }

        double[] getOrInsert(long packed, int hash, double[] candidate) {
            long[] ks = this.keys;
            double[][] vs = this.vals;
            int m = this.mask;
            int idx = hash & m;
            for (int step = 0; step <= m; step++) {
                long k = (long) LONG_ARR.getAcquire(ks, idx);
                if (k == packed) {
                    double[] tile = (double[]) TILE_ARR.getAcquire(vs, idx);
                    while (tile == null) {
                        Thread.onSpinWait();
                        tile = (double[]) TILE_ARR.getAcquire(vs, idx);
                    }
                    return tile;
                }
                if (k == 0L) {
                    if (LONG_ARR.compareAndSet(ks, idx, 0L, packed)) {
                        TILE_ARR.setRelease(vs, idx, candidate);
                        count.incrementAndGet();
                        return candidate;
                    }
                    k = (long) LONG_ARR.getAcquire(ks, idx);
                    if (k == packed) {
                        double[] tile = (double[]) TILE_ARR.getAcquire(vs, idx);
                        while (tile == null) {
                            Thread.onSpinWait();
                            tile = (double[]) TILE_ARR.getAcquire(vs, idx);
                        }
                        return tile;
                    }
                }
                idx = (idx + 1) & m;
            }
            return null;
        }
    }

    private static final class Pair {
        final GenTable hot;
        final GenTable prev;

        Pair(GenTable hot, GenTable prev) {
            this.hot = hot;
            this.prev = prev;
        }
    }

    private final Object rotateLock = new Object();
    private final int genMax;
    private final int tableCap;
    private volatile Pair state;

    public ChunkDoubleCache(int maxTiles) {
        int clamped = Math.max(64, maxTiles);
        this.genMax = Math.max(32, clamped >>> 1);
        this.tableCap = tableCapacityFor(this.genMax);
        this.state = new Pair(new GenTable(this.tableCap), null);
    }

    private static int tableCapacityFor(int genMax) {
        long target = Math.max(128L, (long) genMax * 3L);
        if (target >= (1L << 24)) {
            return 1 << 24;
        }
        return Integer.highestOneBit((int) target - 1) << 1;
    }

    /**
     * Bijective non-zero packed key for 28-bit chunk coordinates {@code (bx >> 4, bz >> 4)}.
     * Bit 63 is always 1 so {@code 0L} remains strictly reserved for empty slots.
     */
    private static long packKey(int cx, int cz) {
        return (1L << 63) | (((long) (cx & 0x0FFFFFFF)) << 28) | ((long) (cz & 0x0FFFFFFF));
    }

    private static int mixSlot(int cx, int cz) {
        long h = HashKeys.of(cx, cz);
        return (int) (h ^ (h >>> 32));
    }

    /**
     * Read-only lookup: returns cached value or {@code Double.NaN} if absent.
     * Never allocates, promotes, inserts, or rotates generations.
     */
    public double getIfPresent(int bx, int bz) {
        int cx = bx >> 4;
        int cz = bz >> 4;
        long packed = packKey(cx, cz);
        int hash = mixSlot(cx, cz);
        Pair p = this.state;
        double[] tile = p.hot.find(packed, hash);
        if (tile == null && p.prev != null) {
            tile = p.prev.find(packed, hash);
        }
        if (tile == null) {
            return Double.NaN;
        }
        int idx = ((bz & 15) << 4) | (bx & 15);
        return (double) DOUBLE_ARR.getAcquire(tile, idx);
    }

    public double get(int bx, int bz) {
        int cx = bx >> 4;
        int cz = bz >> 4;
        long packed = packKey(cx, cz);
        int hash = mixSlot(cx, cz);
        Pair p = this.state;
        double[] tile = p.hot.find(packed, hash);
        boolean fromPrev = false;
        if (tile == null && p.prev != null) {
            tile = p.prev.find(packed, hash);
            fromPrev = (tile != null);
        }
        if (tile == null) {
            return Double.NaN;
        }
        int idx = ((bz & 15) << 4) | (bx & 15);
        double val = (double) DOUBLE_ARR.getAcquire(tile, idx);
        if (fromPrev && !Double.isNaN(val) && p.hot.count.get() < genMax) {
            p.hot.getOrInsert(packed, hash, tile);
        }
        return val;
    }

    public void put(int bx, int bz, double value) {
        if (Double.isNaN(value)) {
            return;
        }
        int cx = bx >> 4;
        int cz = bz >> 4;
        long packed = packKey(cx, cz);
        int hash = mixSlot(cx, cz);
        int idx = ((bz & 15) << 4) | (bx & 15);
        Pair p = this.state;
        double[] tile = p.hot.find(packed, hash);
        if (tile != null) {
            DOUBLE_ARR.setRelease(tile, idx, value);
            return;
        }
        double[] rescued = p.prev != null ? p.prev.find(packed, hash) : null;
        while (true) {
            if (p.hot.count.get() >= genMax) {
                p = rotateIfNeeded(p);
                tile = p.hot.find(packed, hash);
                if (tile != null) {
                    DOUBLE_ARR.setRelease(tile, idx, value);
                    return;
                }
                if (rescued == null && p.prev != null) {
                    rescued = p.prev.find(packed, hash);
                }
            }
            double[] candidate = rescued;
            if (candidate == null) {
                candidate = new double[TILE_SIZE];
                Arrays.fill(candidate, Double.NaN);
            }
            tile = p.hot.getOrInsert(packed, hash, candidate);
            if (tile != null) {
                DOUBLE_ARR.setRelease(tile, idx, value);
                return;
            }
            p = forceRotate(p);
        }
    }

    private Pair rotateIfNeeded(Pair observed) {
        synchronized (rotateLock) {
            Pair cur = this.state;
            if (cur == observed && cur.hot.count.get() >= genMax) {
                cur = new Pair(new GenTable(this.tableCap), cur.hot);
                this.state = cur;
            }
            return cur;
        }
    }

    private Pair forceRotate(Pair observed) {
        synchronized (rotateLock) {
            Pair cur = this.state;
            if (cur == observed) {
                cur = new Pair(new GenTable(this.tableCap), cur.hot);
                this.state = cur;
            }
            return cur;
        }
    }

    public int tileCount() {
        Pair p = this.state;
        return p.hot.count.get() + (p.prev != null ? p.prev.count.get() : 0);
    }

    public void clear() {
        synchronized (rotateLock) {
            this.state = new Pair(new GenTable(this.tableCap), null);
        }
    }
}
