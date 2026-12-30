package com.wegener.util;

/**
 * 坐标缓存键（0080f）。
 *
 * <p>原写法 {@code ((long) z << 32) ^ (x & 0xFFFFFFFFL)} 作为 long 是唯一的，但 {@code Long.hashCode}
 * 把它折回 {@code z ^ x}：所有 {@code x ^ z} 相同的坐标（每条反对角线、以及大量网格点）落进同一个桶，
 * {@code ConcurrentHashMap} 退化成红黑树查找（W5 冷区块剖析里 TreeNode.findTreeNode 约占 10%）。
 * 这里在打包后再过一遍 splitmix64 末段——它是 long 上的双射，所以键仍唯一、缓存命中语义与结果逐位不变，
 * 只是桶分布变均匀。</p>
 */
public final class HashKeys {
    private HashKeys() {}

    /** 打包 (x, z) 并混合（双射）。 */
    public static long of(long x, long z) {
        return mix((z << 32) ^ (x & 0xFFFFFFFFL));
    }

    /** splitmix64 末段（双射）。 */
    public static long mix(long k) {
        k = (k ^ (k >>> 30)) * 0xBF58476D1CE4E5B9L;
        k = (k ^ (k >>> 27)) * 0x94D049BB133111EBL;
        return k ^ (k >>> 31);
    }
}
