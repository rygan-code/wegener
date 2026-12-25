package com.wegener.util;

import java.util.Arrays;
import java.util.NoSuchElementException;

/**
 * Zero-boxing primitive 4-ary min-heap mapping integer cell indices to {@code double} keys
 * for Priority-Flood depression filling and flow routing.
 *
 * <p>Uses deterministic tie-breaking on {@code index} when two keys are equal so Priority-Flood
 * traversal order is strictly P6 deterministic.</p>
 */
public final class IntMinHeap {
    private int[] indices;
    private double[] keys;
    private int size;
    private double lastPoppedKey = Double.NaN;

    public IntMinHeap() {
        this(256);
    }

    public IntMinHeap(int initialCapacity) {
        int cap = Math.max(16, initialCapacity);
        this.indices = new int[cap];
        this.keys = new double[cap];
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public void clear() {
        size = 0;
        lastPoppedKey = Double.NaN;
    }

    public int peekIndex() {
        if (size == 0) {
            throw new NoSuchElementException("IntMinHeap is empty");
        }
        return indices[0];
    }

    public double peekKey() {
        if (size == 0) {
            throw new NoSuchElementException("IntMinHeap is empty");
        }
        return keys[0];
    }

    /** Returns the key associated with the most recently popped element. */
    public double lastPoppedKey() {
        return lastPoppedKey;
    }

    public void push(int index, double key) {
        int pos = size;
        if (pos == indices.length) {
            grow();
        }
        size = pos + 1;
        int[] idxs = this.indices;
        double[] ks = this.keys;
        while (pos > 0) {
            int parent = (pos - 1) >>> 2;
            double pk = ks[parent];
            int pi = idxs[parent];
            if (pk < key || (pk == key && pi <= index)) {
                break;
            }
            ks[pos] = pk;
            idxs[pos] = pi;
            pos = parent;
        }
        ks[pos] = key;
        idxs[pos] = index;
    }

    public int popIndex() {
        int n = size;
        if (n == 0) {
            throw new NoSuchElementException("IntMinHeap is empty");
        }
        int[] idxs = this.indices;
        double[] ks = this.keys;
        int minIdx = idxs[0];
        lastPoppedKey = ks[0];
        n--;
        size = n;
        if (n > 0) {
            int moveIdx = idxs[n];
            double moveKey = ks[n];
            int pos = 0;
            while (true) {
                int first = (pos << 2) + 1;
                if (first >= n) {
                    break;
                }
                int best = first;
                double bestK = ks[first];
                int bestI = idxs[first];
                int limit = Math.min(n, first + 4);
                for (int c = first + 1; c < limit; c++) {
                    double ck = ks[c];
                    int ci = idxs[c];
                    if (ck < bestK || (ck == bestK && ci < bestI)) {
                        best = c;
                        bestK = ck;
                        bestI = ci;
                    }
                }
                if (moveKey < bestK || (moveKey == bestK && moveIdx <= bestI)) {
                    break;
                }
                ks[pos] = bestK;
                idxs[pos] = bestI;
                pos = best;
            }
            ks[pos] = moveKey;
            idxs[pos] = moveIdx;
        }
        return minIdx;
    }

    private void grow() {
        int newCap = indices.length << 1;
        if (newCap < 0) {
            throw new OutOfMemoryError("IntMinHeap capacity overflow");
        }
        indices = Arrays.copyOf(indices, newCap);
        keys = Arrays.copyOf(keys, newCap);
    }
}
