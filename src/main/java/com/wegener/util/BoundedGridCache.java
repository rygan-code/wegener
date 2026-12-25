package com.wegener.util;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Thread-safe bounded 2D grid cache backed by {@link HashKeys#of(long, long)},
 * 2-generation ring eviction ({@code hot} / {@code prev}), and explicit {@code null}
 * sentinel caching.
 *
 * <p>When {@code hot} reaches half of {@code maxEntries}, {@code hot} becomes {@code prev}
 * and only the older {@code prev} generation is dropped, preserving active working-set
 * entries across eviction boundaries without global cache storms.</p>
 */
public final class BoundedGridCache<V> {
    public static final Object NULL_SENTINEL = new Object();

    private static final class Pair {
        final ConcurrentHashMap<Long, Object> hot;
        final ConcurrentHashMap<Long, Object> prev;

        Pair(ConcurrentHashMap<Long, Object> hot, ConcurrentHashMap<Long, Object> prev) {
            this.hot = hot;
            this.prev = prev;
        }
    }

    private final Object rotateLock = new Object();
    private final int genMax;
    private volatile Pair state;

    public BoundedGridCache(int maxEntries) {
        int clamped = Math.max(128, maxEntries);
        this.genMax = Math.max(64, clamped >>> 1);
        this.state = new Pair(new ConcurrentHashMap<>(), null);
    }

    public static boolean isNullSentinel(Object raw) {
        return raw == NULL_SENTINEL;
    }

    /** Lookup by grid coordinates {@code (gx, gz)} (promotes hits from {@code prev} into {@code hot}). */
    public V get(int gx, int gz) {
        return getByKey(HashKeys.of(gx, gz));
    }

    /** Lookup by grid coordinates {@code (gx, gz)} (promotes hits from {@code prev} into {@code hot}). */
    public V get(long gx, long gz) {
        return getByKey(HashKeys.of(gx, gz));
    }

    /** Lookup by pre-mixed {@code long} key (promotes hits from {@code prev} into {@code hot}). */
    @SuppressWarnings("unchecked")
    public V getByKey(long key) {
        Object raw = getRawByKey(key, true);
        return (raw == null || raw == NULL_SENTINEL) ? null : (V) raw;
    }

    /** Read-only lookup by grid coordinates without promoting or rotating generations. */
    public V getIfPresent(int gx, int gz) {
        return getIfPresentByKey(HashKeys.of(gx, gz));
    }

    /** Read-only lookup by grid coordinates without promoting or rotating generations. */
    public V getIfPresent(long gx, long gz) {
        return getIfPresentByKey(HashKeys.of(gx, gz));
    }

    /** Read-only lookup by pre-mixed {@code long} key without promoting or rotating generations. */
    @SuppressWarnings("unchecked")
    public V getIfPresentByKey(long key) {
        Object raw = getRawByKey(key, false);
        return (raw == null || raw == NULL_SENTINEL) ? null : (V) raw;
    }

    /**
     * Raw lookup returning {@code null} on cache miss, {@link #NULL_SENTINEL} on a cached
     * {@code null}, or the cached {@code V} instance on hit.
     */
    public Object getRaw(long gx, long gz) {
        return getRawByKey(HashKeys.of(gx, gz), true);
    }

    /**
     * Raw lookup by pre-mixed key returning {@code null} on cache miss, {@link #NULL_SENTINEL}
     * on a cached {@code null}, or the cached {@code V} instance on hit.
     */
    public Object getRawByKey(long key, boolean promote) {
        Pair p = this.state;
        Object v = p.hot.get(key);
        if (v != null) {
            return v;
        }
        ConcurrentHashMap<Long, Object> prev = p.prev;
        if (prev == null) {
            return null;
        }
        v = prev.get(key);
        if (v != null && promote && p.hot.size() < genMax) {
            p.hot.putIfAbsent(key, v);
        }
        return v;
    }

    /**
     * Lock-free check-compute-insert with explicit {@code null} caching.
     * {@code loader} is always executed outside any internal cache lock.
     */
    public V getOrCompute(long gx, long gz, Supplier<V> loader) {
        return getOrComputeByKey(HashKeys.of(gx, gz), loader);
    }

    /**
     * Lock-free check-compute-insert by pre-mixed key with explicit {@code null} caching.
     * {@code loader} is always executed outside any internal cache lock.
     */
    @SuppressWarnings("unchecked")
    public V getOrComputeByKey(long key, Supplier<V> loader) {
        Object raw = getRawByKey(key, true);
        if (raw != null) {
            return raw == NULL_SENTINEL ? null : (V) raw;
        }
        V computed = loader.get();
        Object encoded = computed != null ? computed : NULL_SENTINEL;
        Object canonical = putIfAbsentRawByKey(key, encoded);
        return canonical == NULL_SENTINEL ? null : (V) canonical;
    }

    /** Store value (or {@code null} via sentinel) at grid coordinates {@code (gx, gz)}. */
    public void put(long gx, long gz, V value) {
        putByKey(HashKeys.of(gx, gz), value);
    }

    /** Store value (or {@code null} via sentinel) under pre-mixed key {@code key}. */
    public void putByKey(long key, V value) {
        Pair p = ensureHotCapacity();
        p.hot.put(key, value != null ? value : NULL_SENTINEL);
    }

    /**
     * Atomically inserts {@code value} if absent in {@code hot}, returning the canonical
     * value in {@code hot} ({@code prev != null ? prev : value}).
     */
    public V putIfAbsentAndGet(long gx, long gz, V value) {
        return putIfAbsentAndGetByKey(HashKeys.of(gx, gz), value);
    }

    /**
     * Atomically inserts {@code value} if absent in {@code hot} under pre-mixed {@code key},
     * returning the canonical value ({@code null} if sentinel).
     */
    @SuppressWarnings("unchecked")
    public V putIfAbsentAndGetByKey(long key, V value) {
        Object encoded = value != null ? value : NULL_SENTINEL;
        Object canonical = putIfAbsentRawByKey(key, encoded);
        return canonical == NULL_SENTINEL ? null : (V) canonical;
    }

    private Object putIfAbsentRawByKey(long key, Object encoded) {
        Pair p = ensureHotCapacity();
        Object prev = p.hot.putIfAbsent(key, encoded);
        return prev != null ? prev : encoded;
    }

    private Pair ensureHotCapacity() {
        Pair p = this.state;
        if (p.hot.size() >= genMax) {
            synchronized (rotateLock) {
                Pair cur = this.state;
                if (cur == p && cur.hot.size() >= genMax) {
                    cur = new Pair(new ConcurrentHashMap<>(), cur.hot);
                    this.state = cur;
                }
                p = cur;
            }
        }
        return p;
    }

    public int size() {
        Pair p = this.state;
        return p.hot.size() + (p.prev != null ? p.prev.size() : 0);
    }

    public void clear() {
        synchronized (rotateLock) {
            Pair old = this.state;
            this.state = new Pair(new ConcurrentHashMap<>(), null);
            old.hot.clear();
            if (old.prev != null) {
                old.prev.clear();
            }
        }
    }
}
