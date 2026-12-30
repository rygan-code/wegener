package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.IntMinHeap;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import static com.wegener.hydro.MacroHydro.*;

/**
 * Fine 64m/16m Priority-Flood lakes, Bouchet-Morton water balance, wet/dry lake boxes,
 * lake protection/microclimate queries, and merged continuous LakeShore shore-descent field.
 */
final class MacroLakes {
    private MacroLakes() {}

    private static final int[][] CARDINAL4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    static final class FineLakeBasin {
        final long anchorKey;
        final int fx0, fz0, w, gh, minGridIdx;
        final double worldMinX, worldMinZ, worldMaxX, worldMaxZ;
        final double lSill, eqLevel, hMin;
        final boolean dry, drained;
        final double qOut, sedOut, qIceOut;
        final long spillKey;
        final int genesis;
        final double maxDepth, shoreK, paleoFill;
        final double playaEqLevel, playaCrustLevel;
        final byte[] wetMask;
        private volatile boolean fine16Built;
        private int sx16, sz16, w16, h16;
        private byte[] wetMask16;
        private short[] distOut16;
        private volatile short[] distOut64;
        private double world16MinX, world16MinZ, world16MaxX, world16MaxZ;
        final long[] coveredCoarseKeys;
        final float[] hGrid;
        final double spillWetX, spillWetZ, sillOutX, sillOutZ;

        FineLakeBasin(long anchorKey, int fx0, int fz0, int w, int gh, int minGridIdx,
                      double lSill, double eqLevel, double hMin, boolean dry, boolean drained,
                      double qOut, double sedOut, double qIceOut, long spillKey, int genesis,
                      double maxDepth, double shoreK, double paleoFill,
                      byte[] wetMask, long[] coveredCoarseKeys,
                      float[] hGrid, double spillWetX, double spillWetZ, double sillOutX, double sillOutZ,
                      double playaEqLevel, double playaCrustLevel) {
            this.anchorKey = anchorKey;
            this.fx0 = fx0; this.fz0 = fz0; this.w = w; this.gh = gh;
            this.minGridIdx = minGridIdx;
            this.worldMinX = fx0 * 64.0;
            this.worldMinZ = fz0 * 64.0;
            this.worldMaxX = (fx0 + w) * 64.0;
            this.worldMaxZ = (fz0 + gh) * 64.0;
            this.lSill = lSill;
            this.eqLevel = eqLevel;
            this.hMin = hMin;
            this.dry = dry;
            this.drained = drained;
            this.qOut = qOut;
            this.sedOut = sedOut;
            this.qIceOut = qIceOut;
            this.spillKey = spillKey;
            this.genesis = genesis;
            this.maxDepth = maxDepth;
            this.shoreK = shoreK;
            this.paleoFill = paleoFill;
            this.playaEqLevel = playaEqLevel;
            this.playaCrustLevel = playaCrustLevel;
            this.wetMask = wetMask;
            this.fine16Built = drained || dry || wetMask == null || w < 2 || gh < 2;
            this.coveredCoarseKeys = coveredCoarseKeys;
            this.hGrid = hGrid;
            this.spillWetX = spillWetX;
            this.spillWetZ = spillWetZ;
            this.sillOutX = sillOutX;
            this.sillOutZ = sillOutZ;
        }

        private void ensureFine16() {
            if (fine16Built) return;
            synchronized (this) {
                if (fine16Built) return;
                Fine16MaskBuilt built = buildLazyWetMask16(fx0, fz0, w, gh, wetMask, minGridIdx, hGrid, eqLevel, coveredCoarseKeys);
                if (built != null) {
                    this.sx16 = built.sx16;
                    this.sz16 = built.sz16;
                    this.w16 = built.w16;
                    this.h16 = built.h16;
                    this.world16MinX = built.sx16 * 16.0;
                    this.world16MinZ = built.sz16 * 16.0;
                    this.world16MaxX = (built.sx16 + built.w16) * 16.0;
                    this.world16MaxZ = (built.sz16 + built.h16) * 16.0;
                    this.wetMask16 = built.wetMask16;
                    this.distOut16 = built.distOut16;
                }
                this.fine16Built = true;
            }
        }

        boolean hasFine16() {
            if (!fine16Built) ensureFine16();
            return wetMask16 != null && w16 >= 2 && h16 >= 2;
        }

        boolean coversCoarse(int cx, int cz) {
            if (drained || coveredCoarseKeys == null || coveredCoarseKeys.length == 0) return false;
            long rk = HydroState.rawKey(cx, cz);
            for (long ck : coveredCoarseKeys) {
                if (ck == rk) return true;
            }
            return false;
        }

        double sampleHGrid(double rx, double rz) {
            if (hGrid == null || w <= 0 || gh <= 0) return HydroState.preHydroHeight(rx, rz);
            int ci = Math.max(0, Math.min(w - 1, (int) Math.floor(rx / 64.0) - fx0));
            int cj = Math.max(0, Math.min(gh - 1, (int) Math.floor(rz / 64.0) - fz0));
            return hGrid[cj * w + ci];
        }

        private double gridX(int idx) { return (fx0 + (idx % w)) * 64.0 + 32.0; }
        private double gridZ(int idx) { return (fz0 + (idx / w)) * 64.0 + 32.0; }

        private int gridIdxClamped(double rx, double rz) {
            int ci = Math.max(0, Math.min(w - 1, (int) Math.floor(rx / 64.0) - fx0));
            int cj = Math.max(0, Math.min(gh - 1, (int) Math.floor(rz / 64.0) - fz0));
            return cj * w + ci;
        }

        private boolean isWetDeep(int idx) {
            return wetMask != null && wetMask[idx] != 0 && hGrid[idx] < eqLevel - 0.5;
        }

        private int[] traceMinimaxPathIndices(int startIdx, int targetIdx, boolean toWet) {
            int n = w * gh;
            double[] bestCrest = new double[n];
            java.util.Arrays.fill(bestCrest, Double.POSITIVE_INFINITY);
            int[] bestDist = new int[n];
            java.util.Arrays.fill(bestDist, Integer.MAX_VALUE);
            int[] parent = new int[n];
            java.util.Arrays.fill(parent, -1);
            boolean[] closed = new boolean[n];

            int[] heapIdx = new int[n];
            int hSz = 0;
            bestCrest[startIdx] = hGrid[startIdx];
            bestDist[startIdx] = 0;
            heapIdx[hSz++] = startIdx;

            int goal = -1;
            int fallbackWet = -1;
            while (hSz > 0) {
                int cur = heapIdx[0];
                int last = --hSz;
                if (last > 0) {
                    int k = heapIdx[last];
                    int p = 0, half = last >>> 1;
                    while (p < half) {
                        int ch = (p << 1) + 1;
                        if (ch + 1 < last && lessHeap(heapIdx[ch + 1], heapIdx[ch], bestCrest, bestDist)) ch++;
                        if (!lessHeap(heapIdx[ch], k, bestCrest, bestDist)) break;
                        heapIdx[p] = heapIdx[ch];
                        p = ch;
                    }
                    heapIdx[p] = k;
                }
                if (closed[cur]) continue;
                closed[cur] = true;

                if (toWet) {
                    if (isWetDeep(cur)) { goal = cur; break; }
                    if (fallbackWet < 0 && wetMask[cur] != 0) fallbackWet = cur;
                } else if (cur == targetIdx) {
                    goal = cur;
                    break;
                }

                int ci = cur % w, cj = cur / w;
                double cc = bestCrest[cur];
                int nd = bestDist[cur] + 1;
                for (int d = 0; d < 8; d++) {
                    int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                    int nidx = nj * w + ni;
                    if (closed[nidx]) continue;
                    double nc = Math.max(cc, (double) hGrid[nidx]);
                    if (nc < bestCrest[nidx] - 1e-4
                            || (Math.abs(nc - bestCrest[nidx]) <= 1e-4 && nd < bestDist[nidx])) {
                        bestCrest[nidx] = nc;
                        bestDist[nidx] = nd;
                        parent[nidx] = cur;
                        int p = hSz++;
                        if (hSz > heapIdx.length) {
                            heapIdx = java.util.Arrays.copyOf(heapIdx, heapIdx.length * 2);
                        }
                        while (p > 0) {
                            int par = (p - 1) >>> 1;
                            if (!lessHeap(nidx, heapIdx[par], bestCrest, bestDist)) break;
                            heapIdx[p] = heapIdx[par];
                            p = par;
                        }
                        heapIdx[p] = nidx;
                    }
                }
            }
            if (goal < 0) goal = fallbackWet;
            if (goal < 0) return null;

            int count = 0;
            for (int cur = goal; cur >= 0; cur = parent[cur]) {
                count++;
                if (cur == startIdx) break;
            }
            int[] rev = new int[count];
            int k = count - 1;
            for (int cur = goal; cur >= 0 && k >= 0; cur = parent[cur]) {
                rev[k--] = cur;
                if (cur == startIdx) break;
            }
            return rev;
        }

        private static boolean lessHeap(int a, int b, double[] crest, int[] dist) {
            if (Math.abs(crest[a] - crest[b]) > 1e-4) return crest[a] < crest[b];
            if (dist[a] != dist[b]) return dist[a] < dist[b];
            return a < b;
        }

        double[][] tracePathToWet64(double startRealX, double startRealZ) {
            if (drained || dry || wetMask == null || hGrid == null || w < 2 || gh < 2) return null;
            int n = w * gh;
            int startIdx = gridIdxClamped(startRealX, startRealZ);

            // Phase A: greedy steepest descent (-grad h) on 64m terrain
            int[] pathIdx = new int[40];
            int len = 0;
            boolean[] vis = new boolean[n];
            int cur = startIdx;
            pathIdx[len++] = cur;
            vis[cur] = true;
            for (int step = 0; step < 24; step++) {
                if (isWetDeep(cur)) break;
                int ci = cur % w, cj = cur / w;
                float ch = hGrid[cur];
                int bestN = -1;
                double bestSlope = 0.0;
                for (int d = 0; d < 8; d++) {
                    int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                    int nidx = nj * w + ni;
                    if (vis[nidx]) continue;
                    double drop = ch - hGrid[nidx];
                    if (drop <= 1e-5) continue;
                    double slp = drop / ((d & 1) == 1 ? 1.41421356237 : 1.0);
                    if (bestN < 0 || slp > bestSlope + 1e-9) {
                        bestSlope = slp;
                        bestN = nidx;
                    }
                }
                if (bestN < 0) break;
                cur = bestN;
                pathIdx[len++] = cur;
                vis[cur] = true;
            }

            if (!isWetDeep(pathIdx[len - 1])) {
                // Phase B: bounded minimax-crest path on 64m terrain to wet lake cell
                int[] minPath = traceMinimaxPathIndices(startIdx, -1, true);
                if (minPath == null || minPath.length == 0) return null;
                int copyLen = Math.min(36, minPath.length);
                pathIdx = new int[copyLen + 2];
                System.arraycopy(minPath, 0, pathIdx, 0, copyLen);
                len = copyLen;
            }

            // One strictly deeper step inside wetMask so river enters s~1.0 lake interior cleanly
            int endIdx = pathIdx[len - 1];
            int eci = endIdx % w, ecj = endIdx / w;
            int deeperIdx = -1;
            float bestEndH = hGrid[endIdx];
            for (int d = 0; d < 8; d++) {
                int ni = eci + NEIGHBORS[d][0], nj = ecj + NEIGHBORS[d][1];
                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                int nidx = nj * w + ni;
                if (wetMask[nidx] != 0 && hGrid[nidx] < bestEndH - 1e-4) {
                    boolean dup = false;
                    for (int k = 0; k < len; k++) { if (pathIdx[k] == nidx) { dup = true; break; } }
                    if (!dup) {
                        bestEndH = hGrid[nidx];
                        deeperIdx = nidx;
                    }
                }
            }
            if (deeperIdx >= 0 && len < pathIdx.length) {
                pathIdx[len++] = deeperIdx;
            }

            java.util.ArrayList<double[]> pts = new java.util.ArrayList<>(len + 1);
            double fx = gridX(pathIdx[0]), fz = gridZ(pathIdx[0]);
            if (HydroState.hypotFast(startRealX - fx, startRealZ - fz) > 16.0) {
                pts.add(new double[]{startRealX, startRealZ});
            }
            for (int i = 0; i < len; i++) {
                pts.add(new double[]{gridX(pathIdx[i]), gridZ(pathIdx[i])});
            }
            return pts.size() >= 2 ? pts.toArray(new double[0][]) : null;
        }

        double[][] traceOutletPath64(double dstRealX, double dstRealZ) {
            if (drained || dry || wetMask == null || hGrid == null || w < 2 || gh < 2) return null;
            if (Double.isFinite(spillWetX) && HydroState.hypotFast(spillWetX - dstRealX, spillWetZ - dstRealZ) <= 960.0) {
                int sillIdx = Double.isFinite(sillOutX)
                    ? gridIdxClamped(sillOutX, sillOutZ)
                    : gridIdxClamped(spillWetX, spillWetZ);
                int dstIdx = gridIdxClamped(dstRealX, dstRealZ);
                int[] dnIdx = (sillIdx == dstIdx)
                    ? new int[]{sillIdx}
                    : traceMinimaxPathIndices(sillIdx, dstIdx, false);
                if (dnIdx != null && dnIdx.length > 0) {
                    java.util.ArrayList<double[]> pts = new java.util.ArrayList<>(dnIdx.length + 3);
                    pts.add(new double[]{spillWetX, spillWetZ});
                    for (int idx : dnIdx) {
                        double px = gridX(idx), pz = gridZ(idx);
                        double[] last = pts.get(pts.size() - 1);
                        if (HydroState.hypotFast(px - last[0], pz - last[1]) > 16.0) {
                            pts.add(new double[]{px, pz});
                        }
                    }
                    double[] last = pts.get(pts.size() - 1);
                    if (HydroState.hypotFast(dstRealX - last[0], dstRealZ - last[1]) > 16.0) {
                        pts.add(new double[]{dstRealX, dstRealZ});
                    } else if (pts.size() >= 2) {
                        pts.set(pts.size() - 1, new double[]{dstRealX, dstRealZ});
                    }
                    if (pts.size() >= 2) return pts.toArray(new double[0][]);
                }
            }
            double[][] rev = tracePathToWet64(dstRealX, dstRealZ);
            if (rev == null || rev.length < 2) return null;
            for (int i = 0, j = rev.length - 1; i < j; i++, j--) {
                double[] tmp = rev[i];
                rev[i] = rev[j];
                rev[j] = tmp;
            }
            return rev;
        }

        double sampleWetS(double x, double z) {
            if (drained || dry) return 0.0;
            if (x < worldMinX - 144.0 || x > worldMaxX + 144.0 || z < worldMinZ - 144.0 || z > worldMaxZ + 144.0) {
                return 0.0;
            }
            if (!fine16Built) ensureFine16();
            byte[] wm16 = this.wetMask16;
            if (wm16 != null && w16 >= 2 && h16 >= 2) {
                if (x < world16MinX - 16.0 || x > world16MaxX + 16.0 || z < world16MinZ - 16.0 || z > world16MaxZ + 16.0) {
                    return 0.0;
                }
                double gx = (x - 8.0) / 16.0 - sx16;
                double gz = (z - 8.0) / 16.0 - sz16;
                int ix = (int) Math.floor(gx);
                int iz = (int) Math.floor(gz);
                if (ix < 0 || ix >= w16 - 1 || iz < 0 || iz >= h16 - 1) return 0.0;
                double tx = gx - ix, tz = gz - iz;
                int idx = iz * w16 + ix;
                double m00 = wm16[idx] != 0 ? 1.0 : 0.0;
                double m10 = wm16[idx + 1] != 0 ? 1.0 : 0.0;
                double m01 = wm16[idx + w16] != 0 ? 1.0 : 0.0;
                double m11 = wm16[idx + w16 + 1] != 0 ? 1.0 : 0.0;
                if (m00 + m10 + m01 + m11 <= 0.0) return 0.0;
                return ((m00 + (m10 - m00) * tx) * (1.0 - tz))
                     + ((m01 + (m11 - m01) * tx) * tz);
            }
            if (wetMask == null || w < 2 || gh < 2) return 0.0;
            if (x < worldMinX - 64.0 || x > worldMaxX + 64.0 || z < worldMinZ - 64.0 || z > worldMaxZ + 64.0) {
                return 0.0;
            }
            double gx = (x - 32.0) / 64.0 - fx0;
            double gz = (z - 32.0) / 64.0 - fz0;
            int ix = (int) Math.floor(gx);
            int iz = (int) Math.floor(gz);
            if (ix < 0 || ix >= w - 1 || iz < 0 || iz >= gh - 1) return 0.0;
            double tx = gx - ix, tz = gz - iz;
            int idx = iz * w + ix;
            double m00 = wetMask[idx] != 0 ? 1.0 : 0.0;
            double m10 = wetMask[idx + 1] != 0 ? 1.0 : 0.0;
            double m01 = wetMask[idx + w] != 0 ? 1.0 : 0.0;
            double m11 = wetMask[idx + w + 1] != 0 ? 1.0 : 0.0;
            if (m00 + m10 + m01 + m11 <= 0.0) return 0.0;
            return ((m00 + (m10 - m00) * tx) * (1.0 - tz))
                 + ((m01 + (m11 - m01) * tx) * tz);
        }

        private short[] ensureDistOut64() {
            short[] d = this.distOut64;
            if (d != null) return d;
            synchronized (this) {
                d = this.distOut64;
                if (d != null) return d;
                d = buildChamferDistOut(wetMask, w, gh, 256, 362);
                this.distOut64 = d;
                return d;
            }
        }

        /** 到 16m（或 64m 回退）湿湖格中心的连续外延欧氏近似距离（格；湿格内部为 0，格界外按真实欧氏距离平滑递增）。 */
        double sampleWetDist(double x, double z) {
            if (drained || dry) return Double.POSITIVE_INFINITY;
            if (x < worldMinX - 240.0 || x > worldMaxX + 240.0 || z < worldMinZ - 240.0 || z > worldMaxZ + 240.0) {
                return Double.POSITIVE_INFINITY;
            }
            if (!fine16Built) ensureFine16();
            short[] d16 = this.distOut16;
            if (d16 != null && w16 >= 2 && h16 >= 2) {
                if (x < world16MinX - 144.0 || x > world16MaxX + 144.0 || z < world16MinZ - 144.0 || z > world16MaxZ + 144.0) {
                    return Double.POSITIVE_INFINITY;
                }
                double gx = (x - 8.0) / 16.0 - sx16;
                double gz = (z - 8.0) / 16.0 - sz16;
                double cx = gx < 0.0 ? 0.0 : (gx > w16 - 1.0 ? w16 - 1.0 : gx);
                double cz = gz < 0.0 ? 0.0 : (gz > h16 - 1.0 ? h16 - 1.0 : gz);
                double outD = (gx == cx && gz == cz) ? 0.0 : HydroState.hypotFast((gx - cx) * 16.0, (gz - cz) * 16.0);
                if (outD >= 144.0) return Double.POSITIVE_INFINITY;
                int ix = Math.min(w16 - 2, (int) Math.floor(cx));
                int iz = Math.min(h16 - 2, (int) Math.floor(cz));
                double tx = cx - ix, tz = cz - iz;
                int idx = iz * w16 + ix;
                double d00 = d16[idx], d10 = d16[idx + 1];
                double d01 = d16[idx + w16], d11 = d16[idx + w16 + 1];
                double dIn = 0.25 * (((d00 + (d10 - d00) * tx) * (1.0 - tz))
                                   + ((d01 + (d11 - d01) * tx) * tz));
                return dIn + outD;
            }
            if (wetMask == null || w < 2 || gh < 2) return Double.POSITIVE_INFINITY;
            short[] d64 = ensureDistOut64();
            double gx = (x - 32.0) / 64.0 - fx0;
            double gz = (z - 32.0) / 64.0 - fz0;
            double cx = gx < 0.0 ? 0.0 : (gx > w - 1.0 ? w - 1.0 : gx);
            double cz = gz < 0.0 ? 0.0 : (gz > gh - 1.0 ? gh - 1.0 : gz);
            double outD = (gx == cx && gz == cz) ? 0.0 : HydroState.hypotFast((gx - cx) * 64.0, (gz - cz) * 64.0);
            if (outD >= 192.0) return Double.POSITIVE_INFINITY;
            int ix = Math.min(w - 2, (int) Math.floor(cx));
            int iz = Math.min(gh - 2, (int) Math.floor(cz));
            double tx = cx - ix, tz = cz - iz;
            int idx = iz * w + ix;
            double d00 = d64[idx], d10 = d64[idx + 1];
            double d01 = d64[idx + w], d11 = d64[idx + w + 1];
            double dIn = 0.25 * (((d00 + (d10 - d00) * tx) * (1.0 - tz))
                               + ((d01 + (d11 - d01) * tx) * tz));
            return dIn + outD;
        }

        HydroState.BasinBalance toBalance() {
            return new HydroState.BasinBalance(eqLevel, lSill, dry, qOut, sedOut, spillKey, genesis, maxDepth, shoreK, qIceOut);
        }
    }

    static final FineLakeBasin NO_FINE_BASIN = new FineLakeBasin(
        Long.MIN_VALUE, 0, 0, 0, 0, -1, SEA, SEA, SEA, true, true, 0.0, 0.0, 0.0,
        Long.MIN_VALUE, LAKE_GENESIS_STANDARD, 0.0, 3.0, SEA, null, new long[0],
        null, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN
    );

    static final class WetLake {
        final int cx, cz, genesis;
        final double level, maxDepth, shoreK, paleoFill, x0, z0, x1, z1;
        final FineLakeBasin basin;
        WetLake(int cx, int cz, double level) {
            this(cx, cz, level, LAKE_GENESIS_STANDARD, LAKE_DEPTH, LAKE_SHORE_K, level, null);
        }
        WetLake(int cx, int cz, double level, int genesis, double maxDepth, double shoreK, double paleoFill) {
            this(cx, cz, level, genesis, maxDepth, shoreK, paleoFill, null);
        }
        WetLake(int cx, int cz, double level, int genesis, double maxDepth, double shoreK, double paleoFill, FineLakeBasin basin) {
            this.cx = cx; this.cz = cz; this.level = level;
            this.genesis = genesis; this.maxDepth = maxDepth; this.shoreK = shoreK; this.paleoFill = paleoFill;
            this.basin = basin;
            this.x0 = cx * (double) CELL; this.z0 = cz * (double) CELL;
            this.x1 = x0 + CELL; this.z1 = z0 + CELL;
        }
        double distToBox(double x, double z) {
            double dx = Math.max(0, Math.max(x0 - x, x - x1));
            double dz = Math.max(0, Math.max(z0 - z, z - z1));
            return Math.sqrt(dx * dx + dz * dz);
        }
    }

    static final WetLake[] NO_WET_LAKES = new WetLake[0];

    static WetLake[] wetBoxesAt(int cx, int cz) {
        return wetBoxesAt(HydroState.state(), cx, cz);
    }

    static WetLake[] wetBoxesAt(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        WetLake[] cached = st.wetBoxes.get(k);
        if (cached != null) return cached;
        java.util.List<WetLake> found = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int bx = cx + dx, bz = cz + dz;
                double nb = lakeLevelOf(st, bx, bz);
                if (!Double.isNaN(nb)) {
                    if (found == null) found = new java.util.ArrayList<>(4);
                    FineLakeBasin fb = fineBasinCachedOrResolve(st, bx, bz);
                    HydroState.BasinBalance eb = fb != NO_FINE_BASIN ? fb.toBalance() : lakeBasinBalance(st, bx, bz, HydroSolver.fillLevel(st, bx, bz));
                    found.add(new WetLake(bx, bz, nb, eb.genesis(), eb.maxDepth(), eb.shoreK(), eb.fillLevel(), fb == NO_FINE_BASIN ? null : fb));
                }
            }
        }
        WetLake[] res = found == null ? NO_WET_LAKES : found.toArray(NO_WET_LAKES);
        if (st.wetBoxes.size() > CACHE_MAX) st.wetBoxes.clear();
        st.wetBoxes.put(k, res);
        return res;
    }

    /** 仅查高位湿湖（WetLake 盒）的 3×3 邻域最高水位（供水体层 MacroLakes.shoreLevel 快路径使用），无则返回 NaN。 */
    static double nearMacroWetLakeLevel(State st, double x, double z) {
        WetLake[] boxes = wetBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double lv = Double.NaN;
        for (WetLake b : boxes) {
            boolean inReach = b.basin != null ? b.basin.sampleWetS(x, z) > 0.0 : b.distToBox(x, z) < LAKE_SHORE_RANGE;
            if (inReach && (Double.isNaN(lv) || b.level > lv)) lv = b.level;
        }
        return lv;
    }

    /** 统一湿湖近邻最高水位（覆盖高位 MacroLakes 湿湖 + InlandBasins 高溢流/海下湖），无湖返回 NaN。 */
    public static double nearWetLakeLevel(double x, double z) {
        return nearWetLakeLevel(HydroState.state(), x, z);
    }

    static double nearWetLakeLevel(State st, double x, double z) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        double lv = nearMacroWetLakeLevel(st, x, z);
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        for (InlandBasins.InlandBasinState ibs : inls) {
            if (ibs.sampleWetS(st, x, z) > 0.0) {
                double eq = ibs.eqLevel();
                if (Double.isNaN(lv) || eq > lv) lv = eq;
            }
        }
        return lv;
    }

    /**
     * 统一湿湖岸距查询（MacroLakes 16m/64m + InlandBasins 32m）：
     * 若存在距 (x, z) 小于 {@code maxDist} 的湿湖，写入 {@code out3 = {minDist, lakeLevel, wetS}} 并返回 true。
     */
    static boolean nearestWetLakeAt(State st, double x, double z, double maxDist, double[] out3) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        if (boxes.length == 0 && inls.length == 0) return false;
        double bestD = maxDist;
        double bestL = Double.NaN;
        double bestS = 0.0;
        long s0 = 0L, s1 = 0L, s2 = 0L, s3 = 0L;
        int seenCnt = 0;
        for (WetLake b : boxes) {
            FineLakeBasin bas = b.basin;
            double d, s;
            if (bas != null && !bas.dry && !bas.drained) {
                long ak = bas.anchorKey;
                if ((seenCnt > 0 && s0 == ak) || (seenCnt > 1 && s1 == ak)
                        || (seenCnt > 2 && s2 == ak) || (seenCnt > 3 && s3 == ak)) {
                    continue;
                }
                if (seenCnt == 0) s0 = ak;
                else if (seenCnt == 1) s1 = ak;
                else if (seenCnt == 2) s2 = ak;
                else if (seenCnt == 3) s3 = ak;
                seenCnt++;
                d = bas.sampleWetDist(x, z);
                if (d >= bestD) continue;
                s = bas.sampleWetS(x, z);
            } else {
                d = b.distToBox(x, z);
                if (d >= bestD) continue;
                s = d <= 0.0 ? 1.0 : 0.0;
            }
            if (d < bestD - 1e-6 || (Math.abs(d - bestD) <= 1e-6 && (Double.isNaN(bestL) || b.level > bestL))) {
                bestD = d;
                bestL = b.level;
                bestS = s;
            }
        }
        for (InlandBasins.InlandBasinState ibs : inls) {
            double d = ibs.sampleWetDist(st, x, z);
            if (d >= bestD) continue;
            double s = ibs.sampleWetS(st, x, z);
            double eq = ibs.eqLevel();
            if (d < bestD - 1e-6 || (Math.abs(d - bestD) <= 1e-6 && (Double.isNaN(bestL) || eq > bestL))) {
                bestD = d;
                bestL = eq;
                bestS = s;
            }
        }
        if (Double.isNaN(bestL)) return false;
        out3[0] = bestD;
        out3[1] = bestL;
        out3[2] = bestS;
        return true;
    }

    /** 公开统一湿湖岸距探针（供 Creeks 等跨包调用）：写入 {minDist, lakeLevel, wetS}，超出 maxDist 返回 false。 */
    public static boolean nearestWetLakeInfo(double x, double z, double maxDist, double[] out3) {
        return nearestWetLakeAt(HydroState.state(), x, z, maxDist, out3);
    }

    /** 判别 (cx, cz) 是否属于指定高位湿湖或其一步下游直连（用于排除河段自身连通的入/出湖）。 */
    private static boolean isConnectedMacroLake(State st, FineLakeBasin bas, int inCx, int inCz, int outCx, int outCz) {
        if (inCx != Integer.MIN_VALUE && bas.coversCoarse(inCx, inCz)) return true;
        if (outCx != Integer.MIN_VALUE && bas.coversCoarse(outCx, outCz)) return true;
        if (outCx != Integer.MIN_VALUE) {
            HCell oc = st.cells.get(HydroState.key(outCx, outCz));
            if (oc == null) oc = HydroSolver.cell(st, outCx, outCz);
            if (oc != null && oc.dir >= 0 && oc.dir <= 7
                    && bas.coversCoarse(outCx + NEIGHBORS[oc.dir][0], outCz + NEIGHBORS[oc.dir][1])) {
                return true;
            }
        }
        return false;
    }

    /** 判别 (cx, cz) 是否属于指定内陆湿湖或其一步下游直连（覆盖 63..eqLevel 外环入湖格）。 */
    private static boolean isConnectedInlandLake(State st, InlandBasins.InlandBasinState ibs,
                                                 int inCx, int inCz, int outCx, int outCz) {
        if (inCx != Integer.MIN_VALUE && ibs.coversCell(inCx, inCz)) return true;
        if (outCx != Integer.MIN_VALUE && ibs.coversCell(outCx, outCz)) return true;
        if (outCx != Integer.MIN_VALUE) {
            HCell oc = st.cells.get(HydroState.key(outCx, outCz));
            if (oc == null) oc = HydroSolver.cell(st, outCx, outCz);
            if (oc != null && oc.dir >= 0 && oc.dir <= 7
                    && ibs.coversCell(outCx + NEIGHBORS[oc.dir][0], outCz + NEIGHBORS[oc.dir][1])) {
                return true;
            }
        }
        return false;
    }

    /** 到最近“非本河连通”湿湖（含 MacroLakes 与 InlandBasins）的真实岸线距离（格），用于河道走廊与曲流避湖。 */
    static double foreignWetLakeDist(State st, double x, double z, int inCx, int inCz, int outCx, int outCz) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        if (boxes.length == 0 && inls.length == 0) return Double.POSITIVE_INFINITY;
        double best = Double.POSITIVE_INFINITY;
        long s0 = 0L, s1 = 0L, s2 = 0L, s3 = 0L;
        int seenCnt = 0;
        for (WetLake b : boxes) {
            FineLakeBasin bas = b.basin;
            if (bas == null || bas.dry || bas.drained) continue;
            long ak = bas.anchorKey;
            if ((seenCnt > 0 && s0 == ak) || (seenCnt > 1 && s1 == ak)
                    || (seenCnt > 2 && s2 == ak) || (seenCnt > 3 && s3 == ak)) {
                continue;
            }
            if (seenCnt == 0) s0 = ak;
            else if (seenCnt == 1) s1 = ak;
            else if (seenCnt == 2) s2 = ak;
            else if (seenCnt == 3) s3 = ak;
            seenCnt++;
            if (isConnectedMacroLake(st, bas, inCx, inCz, outCx, outCz)) continue;
            double d = bas.sampleWetDist(x, z);
            if (d < best) best = d;
        }
        for (InlandBasins.InlandBasinState ibs : inls) {
            if (isConnectedInlandLake(st, ibs, inCx, inCz, outCx, outCz)) continue;
            double d = ibs.sampleWetDist(st, x, z);
            if (d < best) best = d;
        }
        return best;
    }

    /** 判别 (x, z) 是否被非本河连通的邻近湿湖物理淹没（用于根绝湿湖水下幽灵源头河与过境穿湖）。 */
    static boolean isSubmergedInForeignWetLake(State st, double x, double z, double preH,
                                               int inCx, int inCz, int outCx, int outCz) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        for (WetLake b : boxes) {
            FineLakeBasin bas = b.basin;
            if (bas == null || bas.dry || bas.drained) continue;
            if (isConnectedMacroLake(st, bas, inCx, inCz, outCx, outCz)) continue;
            if (preH < b.level && bas.sampleWetS(x, z) >= FINE16_LEVEL_MIN) return true;
        }
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        for (InlandBasins.InlandBasinState ibs : inls) {
            if (isConnectedInlandLake(st, ibs, inCx, inCz, outCx, outCz)) continue;
            if (preH < ibs.eqLevel() && ibs.contains(st, x, z)) return true;
        }
        return false;
    }

    /**
     * 检索某河段目标入湖的湿湖实体（支持 MacroLakes 湿湖与 InlandBasins 高溢流/海下湖，含外环 1 步直连格），
     * 返回 {@code FineLakeBasin} 或 {@code InlandBasins.InlandBasinState}，非入湖段返回 null。
     */
    static Object resolveTargetWetLake(State st, int outCx, int outCz) {
        return resolveTargetWetLake(st, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
    }

    /**
     * 检索某河段目标入湖的湿湖实体（兼容 taper==5 汇流支流及干河床：当 out 未显式设置时，先检查 owner 格自身，
     * 再沿 owner.dir 追随下游目标格及其 1 步外环直连湿湖）。
     */
    static Object resolveTargetWetLake(State st, int ownerCx, int ownerCz, int outCx, int outCz) {
        int tCx = outCx, tCz = outCz;
        if ((tCx == Integer.MIN_VALUE || tCz == Integer.MIN_VALUE)
                && ownerCx != Integer.MIN_VALUE && ownerCz != Integer.MIN_VALUE) {
            Object selfLk = directWetLakeAtCell(st, ownerCx, ownerCz);
            if (selfLk != null) return selfLk;
            HCell oc = st.cells.get(HydroState.key(ownerCx, ownerCz));
            if (oc == null) oc = HydroSolver.cell(st, ownerCx, ownerCz);
            if (oc != null && oc.dir >= 0 && oc.dir <= 7) {
                tCx = ownerCx + NEIGHBORS[oc.dir][0];
                tCz = ownerCz + NEIGHBORS[oc.dir][1];
            }
        }
        if (tCx == Integer.MIN_VALUE || tCz == Integer.MIN_VALUE) return null;
        Object direct = directWetLakeAtCell(st, tCx, tCz);
        if (direct != null) return direct;
        // 外环半淹格：目标格本身是 63..eqLevel 过渡河/干沟格，其一步下游直入 INLAND_HIGH_OVERFLOW / SUB_SEA 湿湖
        HCell dn = st.cells.get(HydroState.key(tCx, tCz));
        if (dn == null) dn = HydroSolver.cell(st, tCx, tCz);
        if (dn != null && (dn.river || dn.wash) && dn.dir >= 0 && dn.dir <= 7) {
            int nnx = tCx + NEIGHBORS[dn.dir][0], nnz = tCz + NEIGHBORS[dn.dir][1];
            Object nextLk = directWetLakeAtCell(st, nnx, nnz);
            if (nextLk instanceof InlandBasins.InlandBasinState) {
                return nextLk;
            }
        }
        return null;
    }

    private static Object directWetLakeAtCell(State st, int cx, int cz) {
        HCell c = st.cells.get(HydroState.key(cx, cz));
        if (c == null) c = HydroSolver.cell(st, cx, cz);
        if (c == null) return null;
        if (c.lake && !c.dryLake) {
            FineLakeBasin fb = fineBasinCachedOrResolve(st, cx, cz);
            return (fb != null && fb != NO_FINE_BASIN && !fb.dry && !fb.drained) ? fb : null;
        }
        if (c.dir < 0 && !c.lake && !InlandBasins.isRawAtLeastSea(st, cx, cz)
                && InlandBasins.isRawEnclosed(st, cx, cz)) {
            InlandBasins.InlandBasinState ibs = InlandBasins.inlandBasinState(st, cx, cz);
            if ((ibs.kind() == INLAND_HIGH_OVERFLOW || ibs.kind() == INLAND_SUB_SEA_LAKE)
                    && Double.isFinite(ibs.eqLevel())) {
                return ibs;
            }
        }
        return null;
    }

    /** 查询 (x, z) 是否落入指定目标湿湖（MacroLakes 或 InlandBasins）的真实湿域内。 */
    static boolean isPointInTargetLake(State st, Object targetLake, double x, double z, double preH) {
        if (targetLake instanceof FineLakeBasin fb) {
            return preH < fb.eqLevel && fb.sampleWetS(x, z) >= FINE16_LEVEL_MIN;
        }
        if (targetLake instanceof InlandBasins.InlandBasinState ibs) {
            return preH < ibs.eqLevel() && ibs.contains(st, x, z);
        }
        return false;
    }

    static double targetLakeLevel(Object targetLake) {
        if (targetLake instanceof FineLakeBasin fb) return fb.eqLevel;
        if (targetLake instanceof InlandBasins.InlandBasinState ibs) return ibs.eqLevel();
        return Double.NaN;
    }

    /**
     * 为 MountainFastScape 负向下切提供按湖面侵蚀基准面感知的严格连续（C⁰ 逐湖取最大）湖岸护底抬升：
     * 使用真实 16m/32m 湖岸距离（而非 512m 粗格包围盒）以防外圈湖床被蚀穿，并在基准面 floor=min(preBaseH, level+0.8)
     * 之上施加双曲饱和约束。
     */
    public static double lakeBankFloorLift(double x, double z, double preBaseH, double out0) {
        if (out0 >= preBaseH) return 0.0;
        State st = HydroState.state();
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        if (boxes.length == 0 && inls.length == 0) return 0.0;

        double drop = preBaseH - out0;
        double bestLift = 0.0;
        for (WetLake b : boxes) {
            double d = b.basin != null ? Math.min(b.distToBox(x, z), b.basin.sampleWetDist(x, z)) : b.distToBox(x, z);
            double lift = lakeFloorLiftForLevel(preBaseH, out0, drop, d, b.level);
            if (lift > bestLift) bestLift = lift;
        }
        for (InlandBasins.InlandBasinState s : inls) {
            double d = s.sampleWetDist(st, x, z);
            double lift = lakeFloorLiftForLevel(preBaseH, out0, drop, d, s.eqLevel());
            if (lift > bestLift) bestLift = lift;
        }
        return bestLift;
    }

    static double lakeFloorLiftForLevel(double preBaseH, double out0, double drop, double d, double level) {
        final double innerDist = 320.0;
        final double fadeSpan = 184.0;
        final double maxDist = innerDist + fadeSpan;
        if (d >= maxDist) return 0.0;
        double wDist = d <= innerDist ? 1.0 : (1.0 - HydroState.sstep01((d - innerDist) / fadeSpan));
        double floor = Math.min(preBaseH, level + 0.8);
        double avail = Math.max(0.0, preBaseH - floor);
        double target = avail > 0.0 ? (floor + (avail * avail) / (drop + avail)) : preBaseH;
        return Math.max(0.0, (target - out0) * wDist);
    }

    static WetLake[] dryBoxesAt(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        WetLake[] cached = st.dryBoxes.get(k);
        if (cached != null) return cached;
        java.util.List<WetLake> found = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int bx = cx + dx, bz = cz + dz;
                double nb = dryLakeLevelOf(st, bx, bz);
                if (!Double.isNaN(nb)) {
                    if (found == null) found = new java.util.ArrayList<>(2);
                    FineLakeBasin fb = fineBasinCachedOrResolve(st, bx, bz);
                    found.add(new WetLake(bx, bz, nb, LAKE_GENESIS_SALINE_SHRINKING, LAKE_DEPTH, LAKE_SHORE_K, nb, fb == NO_FINE_BASIN ? null : fb));
                }
            }
        }
        WetLake[] res = found == null ? NO_WET_LAKES : found.toArray(NO_WET_LAKES);
        if (st.dryBoxes.size() > CACHE_MAX) st.dryBoxes.clear();
        st.dryBoxes.put(k, res);
        return res;
    }

    /**
     * 宏观干盐滩面积-高程质量守恒信息：{weight(0..1), saltCrustLevel, brineEqLevel(或 NaN), hMin, lSill}；
     * 仅基于同一套 FineLakeBasin 面积曲线导出，确保盐壳紧凑缩居盆底且残余卤水始终 ≤ 平衡等高线。
     */
    public static double[] dryLakePlayaInfo(double x, double z) {
        State st = HydroState.state();
        WetLake[] boxes = dryBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return null;
        double maxW = 0.0;
        WetLake dom = null;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - HydroState.sstep01(d / LAKE_SHORE_RANGE);
            if (w > maxW) {
                maxW = w;
                dom = b;
            }
        }
        if (maxW <= 0.0 || dom == null) return null;
        FineLakeBasin fb = dom.basin;
        if (fb != null && Double.isFinite(fb.playaCrustLevel)) {
            return new double[] {maxW, fb.playaCrustLevel, fb.playaEqLevel, fb.hMin, fb.lSill};
        }
        double fallbackCrust = Math.max(SEA + 2.0, dom.level - 2.6);
        return new double[] {maxW, fallbackCrust, Double.NaN, Math.max(SEA + 1.0, fallbackCrust - 2.0), dom.level};
    }

    /** 宏观干盐滩主盆质量守恒水面域：{crustLevel, brineEqLevel(或 NaN), hMin, lSill}，边缘权重 &lt; 0.72 返回 null。 */
    public static double[] dryLakePrimaryPlaya(double x, double z) {
        State st = HydroState.state();
        WetLake[] boxes = dryBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return null;
        double bestW = 0.0;
        WetLake dom = null;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - HydroState.sstep01(d / LAKE_SHORE_RANGE);
            if (w > bestW) {
                bestW = w;
                dom = b;
            }
        }
        if (bestW < 0.72 || dom == null) return null;
        FineLakeBasin fb = dom.basin;
        if (fb != null && Double.isFinite(fb.playaCrustLevel)) {
            return new double[] {fb.playaCrustLevel, fb.playaEqLevel, fb.hMin, fb.lSill};
        }
        double fallbackCrust = Math.max(SEA + 2.0, dom.level - 2.6);
        return new double[] {fallbackCrust, Double.NaN, Math.max(SEA + 1.0, fallbackCrust - 2.0), dom.level};
    }

    /** 3×3 邻域内干盐湖最大几何填充高程（仅在距干盐湖格 &lt; LAKE_SHORE_RANGE 内生效），无则返回 NaN。 */
    public static double nearDryLakeLevel(double x, double z) {
        State st = HydroState.state();
        WetLake[] boxes = dryBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double lv = Double.NaN;
        for (WetLake b : boxes) {
            if (b.distToBox(x, z) < LAKE_SHORE_RANGE && (Double.isNaN(lv) || b.level > lv)) lv = b.level;
        }
        return lv;
    }

    /** 3×3 邻域内干盐湖主格的恒定几何填充高程（无主导盆地或边缘权重 < 0.72 返回 NaN，保证卤水面严格水平）。 */
    public static double dryLakePrimaryLevel(double x, double z) {
        State st = HydroState.state();
        WetLake[] boxes = dryBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double bestW = 0.0, bestLv = Double.NaN;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - HydroState.sstep01(d / LAKE_SHORE_RANGE);
            if (w > bestW) {
                bestW = w;
                bestLv = b.level;
            }
        }
        return bestW >= 0.72 ? bestLv : Double.NaN;
    }

    /** 3×3 邻域内干盐湖平滑权重与几何填充高程 {weight(0..1), level}（在退窗前平滑归零），无则返回 null。 */
    public static double[] nearDryLakeInfo(double x, double z) {
        State st = HydroState.state();
        WetLake[] boxes = dryBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return null;
        double maxW = 0.0, wSum = 0.0, lvSum = 0.0;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double w = 1.0 - HydroState.sstep01(d / LAKE_SHORE_RANGE);
            if (w > 0.0) {
                if (w > maxW) maxW = w;
                wSum += w;
                lvSum += w * b.level;
            }
        }
        return wSum > 0.0 ? new double[] {maxW, lvSum / wSum} : null;
    }

    /** 0.5.0 查询湖岸/退缩古湖环带上下文 {waterLv, paleoHigh, genesis, shrinkingW, shoreDistProxy}，远湖返回 null。 */
    public static double[] lakeShoreContext(double x, double z, double hBed) {
        State st = HydroState.state();
        WetLake[] boxes = wetBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        WetLake best = null;
        double bestD = LAKE_SHORE_RANGE;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d < bestD && Math.abs(hBed - b.level) <= 12.0) {
                bestD = d;
                best = b;
            }
        }
        if (best != null) {
            double shrinkingW = (best.genesis == LAKE_GENESIS_SALINE_SHRINKING && best.paleoFill > best.level + 1.2) ? 1.0 : 0.0;
            return new double[] {best.level, best.paleoFill, best.genesis, shrinkingW, bestD};
        }
        if (hBed < SEA + 2.0 && InlandBasins.hasEnclosedBasinNear(st, HydroState.cellX(x), HydroState.cellZ(z))) {
            InlandBasins.InlandBasinState ibs = InlandBasins.resolveInlandBasinForBed(st, x, z, hBed);
            if (ibs.kind() == INLAND_SUB_SEA_LAKE && Double.isFinite(ibs.eqLevel())
                    && Math.abs(hBed - ibs.eqLevel()) <= 12.0) {
                double eq = ibs.eqLevel();
                double paleoHigh = Math.min(SEA, eq + 10.0);
                double shrinkingW = paleoHigh > eq + 1.2 ? 1.0 : 0.0;
                return new double[] {eq, paleoHigh, shrinkingW > 0.5 ? LAKE_GENESIS_SALINE_SHRINKING : LAKE_GENESIS_STANDARD, shrinkingW, 0.0};
            }
        }
        return null;
    }

    /** Wave 4F (Branch 6): 判定 (x, z) 是否位于低海拔浅平冲积湖（湖泊型大泽）湖域或紧邻浅岸带，返回湖面水位，否则 NaN。 */
    public static double alluvialMarshLakeLevel(double x, double z, double hBed) {
        State st = HydroState.state();
        WetLake[] boxes = wetBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return Double.NaN;
        double bestL = Double.NaN;
        for (WetLake b : boxes) {
            if (b.genesis != LAKE_GENESIS_ALLUVIAL || b.maxDepth > 4.5 || b.level >= 96.0) continue;
            if (b.basin != null) {
                double s = b.basin.sampleWetS(x, z);
                if (s >= 0.12 && hBed >= b.level - 5.0 && hBed <= b.level + 2.2) {
                    if (Double.isNaN(bestL) || b.level > bestL) bestL = b.level;
                }
            } else if (b.distToBox(x, z) < 160.0 && hBed >= b.level - 5.0 && hBed <= b.level + 2.2) {
                if (Double.isNaN(bestL) || b.level > bestL) bestL = b.level;
            }
        }
        return bestL;
    }

    /** 基于连续湖岸权重 {@code s} 的平滑保护渐隐 ∈ [0, 1]（在 {@code s→0} 处平缓退场，消除 {@code s=0.25} 岸线跳变）。 */
    public static double lakeShoreFade(double x, double z, double h, double span) {
        return MacroLakes.shoreFade(x, z, h, span);
    }

    /** 基于连续湖岸场的不规则岸线微扰包络 ∈ [0, 1]（供 {@code MacroErosion.shorelineIrregularity} 平滑退场）。 */
    public static double lakeShoreIrregMask(double x, double z, double h) {
        return MacroLakes.shoreIrregEnvelope(x, z, h);
    }

    /** 仅针对高位湿湖（WetLake 盒）的连续距离衰减保护系数 ∈ [0,1]（不含内陆闭合洼地，供 liftShallowInlandSag 与 inlandBasinProtectFade 解耦）。 */
    public static double wetBoxLakeProtectFade(double x, double z, double h, double fadeHead) {
        State st = HydroState.state();
        WetLake[] boxes = wetBoxesAt(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (boxes.length == 0) return 1.0;
        double span = Math.max(0.5, fadeHead - 0.5);
        double minFade = 1.0;
        for (WetLake b : boxes) {
            double d = b.distToBox(x, z);
            if (d >= LAKE_SHORE_RANGE) continue;
            double wd = 1.0 - HydroState.sstep01(d / LAKE_SHORE_RANGE);
            double hf = HydroState.sstep01((h - (b.level + 0.5)) / span);
            minFade = Math.min(minFade, 1.0 - wd * (1.0 - hf));
        }
        return minFade;
    }

    /** 连续距离衰减的湖域侵蚀/起伏保护系数 ∈ [0,1]（覆盖 MacroLakes + InlandBasins 真实岸距，d=0 全保护，d≥448 平滑恢复至 1.0）。 */
    public static double lakeProtectFade(double x, double z, double h, double fadeHead) {
        State st = HydroState.state();
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        double minFade = wetBoxLakeProtectFade(x, z, h, fadeHead);
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        if (inls.length > 0) {
            double span = Math.max(0.5, fadeHead - 0.5);
            for (InlandBasins.InlandBasinState s : inls) {
                double d = s.sampleWetDist(st, x, z);
                if (d >= LAKE_SHORE_RANGE) continue;
                double wd = 1.0 - HydroState.sstep01(d / LAKE_SHORE_RANGE);
                double hf = HydroState.sstep01((h - (s.eqLevel() + 0.5)) / span);
                minFade = Math.min(minFade, 1.0 - wd * (1.0 - hf));
            }
        }
        return minFade;
    }

    /** 统一湖面水位（覆盖高位 MacroLakes 湿湖 + InlandBasins 高溢流/海下湖，不含河道水），非湖 NaN。 */
    public static double lakeWaterLevel(double x, double z) {
        State st = HydroState.state();
        double nw = nearMacroWetLakeLevel(st, x, z);
        double bed = Double.NaN;
        if (!Double.isNaN(nw)) {
            bed = RiverCarver.finalHeight(st, x, z);
            if (bed < nw) {
                double ll = lakeLevelAt(x, z, bed);
                if (!Double.isNaN(ll)) return ll;
            }
        }
        if (InlandBasins.hasEnclosedBasinNear(st, HydroState.cellX(x), HydroState.cellZ(z))) {
            if (Double.isNaN(bed)) bed = RiverCarver.finalHeight(st, x, z);
            if (bed < SEA + 15.0) {
                InlandBasins.InlandBasinState ibs = InlandBasins.resolveInlandBasinForBed(st, x, z, bed);
                if ((ibs.kind() == INLAND_HIGH_OVERFLOW || ibs.kind() == INLAND_SUB_SEA_LAKE)
                        && Double.isFinite(ibs.eqLevel()) && bed < ibs.eqLevel()) {
                    return ibs.eqLevel();
                }
            }
        }
        return Double.NaN;
    }

    /** 连续湖域水位判定（64 角点双线性 + 距湿湖平滑包络），非湖 NaN。h=床高。 */
    static double lakeLevelAt(double x, double z, double h1) {
        return MacroLakes.shoreLevel(x, z, h1);
    }

    /**
     * Wave 4E (Branch 6): O(1) 湖泊/河道结冰物理上下文查询（统一覆盖 MacroLakes 与 InlandBasins 湿湖）。
     * out4 = {waterLevel, bedHeight, isSalineShrinking(0/1), isMacroLake(0/1)}；若不在宏观湖域内返回 false。
     */
    public static boolean lakeFreezeInfo(double x, double z, double[] out4) {
        State st = MacroHydro.STATE;
        if (st == null) return false;
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        if (boxes.length == 0 && inls.length == 0) return false;
        double bed = RiverCarver.finalHeight(st, x, z);
        double bestLv = Double.NaN;
        boolean bestSaline = false;
        for (WetLake b : boxes) {
            if (b.basin != null) {
                double s = b.basin.sampleWetS(x, z);
                if (s >= MacroLakes.RIM_PEAK && bed < b.level && (Double.isNaN(bestLv) || b.level > bestLv)) {
                    bestLv = b.level;
                    bestSaline = (b.genesis == LAKE_GENESIS_SALINE_SHRINKING);
                }
            } else if (b.distToBox(x, z) < LAKE_SHORE_RANGE && bed < b.level) {
                double ll = lakeLevelAt(x, z, bed);
                if (!Double.isNaN(ll) && (Double.isNaN(bestLv) || ll > bestLv)) {
                    bestLv = ll;
                    bestSaline = (b.genesis == LAKE_GENESIS_SALINE_SHRINKING);
                }
            }
        }
        if (Double.isNaN(bestLv) && inls.length > 0 && bed < SEA + 15.0) {
            for (InlandBasins.InlandBasinState ibs : inls) {
                double eq = ibs.eqLevel();
                if (bed < eq && ibs.contains(st, x, z) && (Double.isNaN(bestLv) || eq > bestLv)) {
                    bestLv = eq;
                    bestSaline = (ibs.kind() == INLAND_SUB_SEA_LAKE && eq < SEA - 0.5);
                }
            }
        }
        if (Double.isNaN(bestLv)) return false;
        out4[0] = bestLv;
        out4[1] = bed;
        out4[2] = bestSaline ? 1.0 : 0.0;
        out4[3] = 1.0;
        return true;
    }

    /** 辅助：查询任意世界坐标处大型湿湖（>= 2 粗格，覆盖 MacroLakes + InlandBasins）的平滑湖域权重 ∈ [0, 1]，同时写回湖面高程。 */
    static double largeWetLakeSAt(State st, double x, double z, double[] lvOut) {
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        if (boxes.length == 0 && inls.length == 0) return 0.0;
        double bestS = 0.0;
        for (WetLake b : boxes) {
            if (b.basin == null || b.basin.dry || b.basin.drained || b.basin.coveredCoarseKeys.length < 2) continue;
            double s = b.basin.sampleWetS(x, z);
            if (s > bestS) {
                bestS = s;
                if (lvOut != null) lvOut[0] = b.level;
            }
        }
        for (InlandBasins.InlandBasinState ibs : inls) {
            if (ibs.compCells == null || ibs.compCells.length < 2) continue;
            double s = ibs.sampleWetS(st, x, z);
            if (s > bestS) {
                bestS = s;
                if (lvOut != null) lvOut[0] = ibs.eqLevel();
            }
        }
        return bestS;
    }

    static boolean hasLargeWetLakeNear(State st, int cx, int cz) {
        WetLake[] boxes = wetBoxesAt(st, cx, cz);
        for (WetLake b : boxes) {
            if (b.basin != null && !b.basin.dry && !b.basin.drained && b.basin.coveredCoarseKeys.length >= 2) return true;
        }
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(st, cx, cz);
        for (InlandBasins.InlandBasinState ibs : inls) {
            if (ibs.compCells != null && ibs.compCells.length >= 2) return true;
        }
        return false;
    }

    /**
     * Wave 4E (Branch 8): 单向前向大型湿湖微气候查询（零循环依赖、无大湖处 O(1) 早退）：
     * out4 = {shoreThermalW (0..1), sumDownwindPlume (0..1), winDownwindPlume (0..1), lakeRefLevel}。
     * 下风向羽流内建离岸 ~100 格凝结滞后，严格保护紧岸卤水盐滩不被洗掉。
     */
    public static boolean lakeMicroclimateAt(double x, double z, double sumUx, double sumUz,
                                             double winUx, double winUz, double[] out4) {
        State st = MacroHydro.STATE;
        if (st == null) return false;
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        double sumSpd = HydroState.hypotFast(sumUx, sumUz);
        double winSpd = HydroState.hypotFast(winUx, winUz);
        double sux = sumSpd > 0.04 ? sumUx / sumSpd : 0.0, suz = sumSpd > 0.04 ? sumUz / sumSpd : 0.0;
        double wux = winSpd > 0.04 ? winUx / winSpd : 0.0, wuz = winSpd > 0.04 ? winUz / winSpd : 0.0;
        boolean nearHere = hasLargeWetLakeNear(st, cx, cz);
        boolean nearSum = sumSpd > 0.04 && (nearHere || hasLargeWetLakeNear(st, HydroState.cellX(x + 480.0 * sux), HydroState.cellZ(z + 480.0 * suz)));
        boolean nearWin = winSpd > 0.04 && (nearHere || hasLargeWetLakeNear(st, HydroState.cellX(x + 480.0 * wux), HydroState.cellZ(z + 480.0 * wuz)));
        if (!nearHere && !nearSum && !nearWin) return false;

        double[] lvRef = {Double.NaN};
        double sSelf = nearHere ? largeWetLakeSAt(st, x, z, lvRef) : 0.0;

        // 1) 近岸热容调温权重（0..400 格内按周围开阔大湖占比连续衰减，缩小年较差）
        double shoreW = 0.0;
        if (nearHere) {
            double ringSum = sSelf * 2.0;
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                double ca = Math.cos(a), sa = Math.sin(a);
                ringSum += 1.0 * largeWetLakeSAt(st, x + 140.0 * ca, z + 140.0 * sa, lvRef);
                ringSum += 0.55 * largeWetLakeSAt(st, x + 280.0 * ca, z + 280.0 * sa, lvRef);
            }
            shoreW = Math.min(1.0, ringSum / 7.5);
        }

        // 2) 双季下风向水汽羽流（归一化风向 + 风速门控，带离岸 ~100 格凝结滞后，峰值在 180..720 格下风向）
        double sumPlume = 0.0;
        if (nearSum) {
            double sNearS = largeWetLakeSAt(st, x + 75.0 * sux, z + 75.0 * suz, lvRef);
            double lagS = 1.0 - HydroState.sstep01((Math.max(sSelf, sNearS) - 0.15) / 0.45);
            if (lagS > 1e-3) {
                double fetch = 0.24 * largeWetLakeSAt(st, x + 180.0 * sux, z + 180.0 * suz, lvRef)
                    + 0.26 * largeWetLakeSAt(st, x + 320.0 * sux, z + 320.0 * suz, lvRef)
                    + 0.24 * largeWetLakeSAt(st, x + 480.0 * sux, z + 480.0 * suz, lvRef)
                    + 0.16 * largeWetLakeSAt(st, x + 660.0 * sux, z + 660.0 * suz, lvRef)
                    + 0.10 * largeWetLakeSAt(st, x + 840.0 * sux, z + 840.0 * suz, lvRef);
                double windW = 0.35 + 0.65 * HydroState.sstep01((sumSpd - 0.06) / 0.34);
                sumPlume = lagS * HydroState.sstep01(fetch / 0.52) * windW;
            }
        }
        double winPlume = 0.0;
        if (nearWin) {
            double sNearW = largeWetLakeSAt(st, x + 75.0 * wux, z + 75.0 * wuz, lvRef);
            double lagW = 1.0 - HydroState.sstep01((Math.max(sSelf, sNearW) - 0.15) / 0.45);
            if (lagW > 1e-3) {
                double fetch = 0.24 * largeWetLakeSAt(st, x + 180.0 * wux, z + 180.0 * wuz, lvRef)
                    + 0.26 * largeWetLakeSAt(st, x + 320.0 * wux, z + 320.0 * wuz, lvRef)
                    + 0.24 * largeWetLakeSAt(st, x + 480.0 * wux, z + 480.0 * wuz, lvRef)
                    + 0.16 * largeWetLakeSAt(st, x + 660.0 * wux, z + 660.0 * wuz, lvRef)
                    + 0.10 * largeWetLakeSAt(st, x + 840.0 * wux, z + 840.0 * wuz, lvRef);
                double windW = 0.35 + 0.65 * HydroState.sstep01((winSpd - 0.06) / 0.34);
                winPlume = lagW * HydroState.sstep01(fetch / 0.52) * windW;
            }
        }
        if (shoreW <= 1e-4 && sumPlume <= 1e-4 && winPlume <= 1e-4) return false;
        out4[0] = shoreW;
        out4[1] = sumPlume;
        out4[2] = winPlume;
        out4[3] = lvRef[0];
        return true;
    }

    /** 探针（0063l D5 证据）：等高线连通域 [SHORE 缓存条数, 下降链执行次数]。 */
    public static double[] shoreInfo() {
        return MacroLakes.shoreInfoInternal();
    }

    /** 0080s 粗格若为湿湖则其湖面，否则 NaN——与 solve() 的湖判定同式（纯地形函数，无 CELLS 依赖）。 */
    static double lakeLevelOf(int cx, int cz) {
        return lakeLevelOf(HydroState.state(), cx, cz);
    }

    static double lakeLevelOf(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Double cached = st.lakeLv.get(k);
        if (cached != null) return cached;
        double h = InlandBasins.height(st, cx, cz);
        double res;
        if (h < SEA) {
            res = Double.NaN;
        } else {
            double fill = HydroSolver.fillLevel(st, cx, cz);
            if (!isLakeCell(st, cx, cz, h, fill)) {
                res = Double.NaN;
            } else {
                HydroState.BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
                res = eb.dry() ? Double.NaN : eb.eqLevel();
            }
        }
        if (st.lakeLv.size() > CACHE_MAX) st.lakeLv.clear();
        st.lakeLv.put(k, res);
        return res;
    }

    static double dryLakeLevelOf(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Double cached = st.dryLakeLv.get(k);
        if (cached != null) return cached;
        double h = InlandBasins.height(st, cx, cz);
        double res;
        if (h < SEA) {
            res = Double.NaN;
        } else {
            double fill = HydroSolver.fillLevel(st, cx, cz);
            if (!isLakeCell(st, cx, cz, h, fill)) {
                res = Double.NaN;
            } else {
                HydroState.BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
                res = eb.dry() ? fill : Double.NaN;
            }
        }
        if (st.dryLakeLv.size() > CACHE_MAX) st.dryLakeLv.clear();
        st.dryLakeLv.put(k, res);
        return res;
    }

    /** 统一单遍水量收支裁定的溢出湿湖溢流口判定：非干盐湖、Q_out > 0 且本粗格即为规范溢出格。 */
    static boolean isExorheicWetLakeCell(State st, int cx, int cz) {
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA || HydroSolver.drainsRaw(st, cx, cz)) return false;
        double fill = HydroSolver.fillLevel(st, cx, cz);
        if (!isLakeCell(st, cx, cz, h, fill)) return false;
        HydroState.BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
        return !eb.dry() && eb.qOut() > 0.0 && HydroState.rawKey(cx, cz) == eb.spillKey();
    }

    /** 找出经 D8 溢出至 (cx,cz) 的最大流量湿湖溢流邻格在 d8InMask 中的方向下标，无则 -1。 */
    static int findSpillingLakeNeighbor(State st, int cx, int cz) {
        int bestU = -1;
        double bestQ = -Double.MAX_VALUE;
        for (int u = 0; u < 8; u++) {
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            Integer cd = st.d8.get(HydroState.key(ux, uz));
            if (cd != null && cd != u) continue;
            double uh = InlandBasins.height(st, ux, uz);
            if (uh < SEA || HydroSolver.drainsRaw(st, ux, uz)) continue;
            if (!isExorheicWetLakeCell(st, ux, uz)) continue;
            if (cd == null && HydroSolver.d8(st, ux, uz, uh) != u) continue;
            double uq = HydroSolver.flow(st, ux, uz);
            if (uq < SUSTAIN_Q) continue;
            if (uq > bestQ) {
                bestQ = uq;
                bestU = u;
            }
        }
        return bestU;
    }

    static double cellRiftStrength(int cx, int cz) {
        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
        double[] tg = MacroTerrain.geology(ccx, ccz);
        double riftN = Math.min(1.0, Math.max(0.0, tg[14] / 38.0));
        double brN = Math.min(1.0, Math.max(0.0, tg[5] / 65.0));
        return Math.max(riftN,
            Math.max(Math.round(tg[8]) == 5 ? 0.85 : 0.0,
                     Math.max(0.8 * brN, 0.85 * tg[18])));
    }

    /**
     * 纯地形候选湖格判据（Wave 4D / 分支 4 A1，P8 无环：绝不触发 flowPair 或 64m 细泛洪）：
     * 废除旧 LAKE_EXO_MAX=2 / LAKE_ENDO_MAX=4 / LAKE_AREA_K 网格数人为封杀，全部满足最小深度的闭合洼地
     * 统一交由 {@link #resolveFineLakeBasin} 的水量守恒（Q_in vs E_open）与出口水力下切（I vs ΔH）物理裁决；
     * 仅保留 {@link #LAKE_P8_SAFETY_CAP}（48 粗格）作为底层 P8 内存/BFS 防爆熔断上限（SPEC 第 3 类有界妥协）。
     */
    static boolean isCandidateLakeCell(State st, int cx, int cz, double h, double fill) {
        if (h < SEA || fill <= h + 1e-9) return false;
        long k = HydroState.key(cx, cz);
        HydroState.TileState ts = st.tiles;
        HydroState.BasinInfo info = ts.basinInfo.get(k);
        if (info == null) {
            int tx = Math.floorDiv(cx, TILE), tz = Math.floorDiv(cz, TILE);
            long tk = com.wegener.util.HashKeys.of(tx, tz);
            if (!ts.tiles.containsKey(tk)) {
                ts = HydroSolver.computeTile(st, tx, tz);
            }
            info = ts.basinInfo.get(k);
            if (info == null) return false;
        }
        if (info.depth() < LAKE_MIN_DEPTH) return false;
        return info.size() <= LAKE_P8_SAFETY_CAP;
    }

    static long[] collectCandidateBasinCells(State st, int cx, int cz, double fill) {
        final int scanCap = LAKE_P8_SAFETY_CAP;
        long[] buf = new long[scanCap];
        double[] fills = new double[scanCap];
        int head = 0, tail = 0;
        buf[tail] = HydroState.rawKey(cx, cz);
        fills[tail] = fill;
        tail++;
        while (head < tail) {
            long rk = buf[head];
            double fB = fills[head];
            head++;
            int bx = (int) rk, bz = (int) (rk >> 32);
            boolean bRift = cellRiftStrength(bx, bz) >= 0.35;
            for (int d = 0; d < 8; d++) {
                int nx = bx + NEIGHBORS[d][0], nz = bz + NEIGHBORS[d][1];
                long nrk = HydroState.rawKey(nx, nz);
                boolean seen = false;
                for (int i = 0; i < tail; i++) {
                    if (buf[i] == nrk) { seen = true; break; }
                }
                if (!seen) {
                    double nh = InlandBasins.height(st, nx, nz);
                    if (nh >= SEA && !HydroSolver.drainsRaw(st, nx, nz)) {
                        double nfill = HydroSolver.fillLevel(st, nx, nz);
                        if (Math.abs(nfill - fB) <= 1.5 && isCandidateLakeCell(st, nx, nz, nh, nfill)) {
                            if (tail < scanCap) {
                                buf[tail] = nrk;
                                fills[tail] = nfill;
                                tail++;
                            }
                        }
                    }
                }
                if (bRift) {
                    double mh = InlandBasins.height(st, nx, nz);
                    if (mh >= SEA && mh <= fB + 3.5) {
                        for (int d2 = 0; d2 < 8; d2++) {
                            int nnx = nx + NEIGHBORS[d2][0], nnz = nz + NEIGHBORS[d2][1];
                            long nnrk = HydroState.rawKey(nnx, nnz);
                            boolean seen2 = false;
                            for (int i = 0; i < tail; i++) {
                                if (buf[i] == nnrk) { seen2 = true; break; }
                            }
                            if (seen2) continue;
                            double nnh = InlandBasins.height(st, nnx, nnz);
                            if (nnh < SEA || HydroSolver.drainsRaw(st, nnx, nnz)) continue;
                            double nnfill = HydroSolver.fillLevel(st, nnx, nnz);
                            if (Math.abs(nnfill - fB) <= 2.5
                                    && mh <= Math.max(fB, nnfill) + 1.0
                                    && isCandidateLakeCell(st, nnx, nnz, nnh, nnfill)
                                    && cellRiftStrength(nnx, nnz) >= 0.35) {
                                if (tail < scanCap) {
                                    buf[tail] = nnrk;
                                    fills[tail] = nnfill;
                                    tail++;
                                }
                            }
                        }
                    }
                }
            }
        }
        java.util.Arrays.sort(buf, 0, tail);
        return java.util.Arrays.copyOf(buf, tail);
    }

    static FineLakeBasin fineBasinCachedOrResolve(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        FineLakeBasin cached = st.fineBasins.get(k);
        if (cached != null) return cached;
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA || HydroSolver.drainsRaw(st, cx, cz)) return NO_FINE_BASIN;
        double fill = HydroSolver.fillLevel(st, cx, cz);
        return resolveFineLakeBasin(st, cx, cz, h, fill);
    }

    static FineLakeBasin resolveFineLakeBasin(State st, int cx, int cz, double h, double fill) {
        long k = HydroState.key(cx, cz);
        FineLakeBasin cached = st.fineBasins.get(k);
        if (cached != null) return cached;
        if (!isCandidateLakeCell(st, cx, cz, h, fill)) return NO_FINE_BASIN;

        long[] sKeys = collectCandidateBasinCells(st, cx, cz, fill);
        long anchorCluster = sKeys[0];
        int[] l05 = HydroState.HYDRO_L05_DEPTH.get();
        if (l05[0] > 0) {
            return resolveFineLakeBasinBody(st, k, sKeys, anchorCluster);
        }
        long fk = HashKeys.mix(anchorCluster);
        CompletableFuture<Void> existing = st.fineBasinInFlight.get(fk);
        if (existing != null) {
            existing.join();
            FineLakeBasin afterJoin = st.fineBasins.get(k);
            if (afterJoin != null) return afterJoin;
        }
        CompletableFuture<Void> mine = new CompletableFuture<>();
        existing = st.fineBasinInFlight.putIfAbsent(fk, mine);
        if (existing != null) {
            existing.join();
            FineLakeBasin afterJoin = st.fineBasins.get(k);
            if (afterJoin != null) return afterJoin;
            return resolveFineLakeBasinBody(st, k, sKeys, anchorCluster);
        }
        l05[0]++;
        try {
            FineLakeBasin res = resolveFineLakeBasinBody(st, k, sKeys, anchorCluster);
            mine.complete(null);
            return res;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            l05[0]--;
            st.fineBasinInFlight.remove(fk, mine);
        }
    }

    static FineLakeBasin resolveFineLakeBasinBody(State st, long k, long[] sKeys, long anchorCluster) {
        java.util.HashSet<Long> active = HydroState.ACTIVE_FINE_CLUSTERS.get();
        if (!active.add(anchorCluster)) return NO_FINE_BASIN;
        try {
            FineLakeBasin after = st.fineBasins.get(k);
            if (after != null) return after;

            int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE;
            int minCz = Integer.MAX_VALUE, maxCz = Integer.MIN_VALUE;
            java.util.HashSet<Long> sKeySet = new java.util.HashSet<>(sKeys.length * 2);
            for (long rk : sKeys) {
                sKeySet.add(rk);
                int bx = (int) rk, bz = (int) (rk >> 32);
                if (bx < minCx) minCx = bx;
                if (bx > maxCx) maxCx = bx;
                if (bz < minCz) minCz = bz;
                if (bz > maxCz) maxCz = bz;
            }
            int fx0 = (minCx - 1) * 8, fx1 = (maxCx + 2) * 8;
            int fz0 = (minCz - 1) * 8, fz1 = (maxCz + 2) * 8;
            int w = fx1 - fx0, gh = fz1 - fz0;
            if ((long) w * gh > 32_768L) {
                for (long rk : sKeys) {
                    long ck = HydroState.key((int) rk, (int) (rk >> 32));
                    st.fineBasins.putIfAbsent(ck, NO_FINE_BASIN);
                    st.endoSlopeDir.putIfAbsent(ck, -10);
                }
                return NO_FINE_BASIN;
            }
            int n = w * gh;

            double[] hGrid = new double[n];
            double[] fFill = new double[n];
            boolean[] openSea = new boolean[n];
            boolean[] done = new boolean[n];
            IntMinHeap heap = new IntMinHeap(Math.min(n, 1024));

            for (int j = 0; j < gh; j++) {
                double wz = (fz0 + j) * 64.0 + 32.0;
                boolean zEdge = j == 0 || j == gh - 1;
                int row = j * w;
                for (int i = 0; i < w; i++) {
                    double wx = (fx0 + i) * 64.0 + 32.0;
                    int idx = row + i;
                    double fh = HydroState.preHydroHeight(wx, wz);
                    hGrid[idx] = fh;
                    boolean edge = zEdge || i == 0 || i == w - 1;
                    boolean seaPt = fh <= WET_SEA && InlandBasins.isOpenOceanAt(wx, wz);
                    if (!edge && !seaPt) continue;
                    if (seaPt) openSea[idx] = true;
                    done[idx] = true;
                    fFill[idx] = fh;
                    heap.push(idx, fh);
                }
            }

            while (!heap.isEmpty()) {
                int idx = heap.popIndex();
                int ci = idx % w, cj = idx / w;
                double lv = fFill[idx];
                for (int[] d : CARDINAL4) {
                    int ni = ci + d[0], nj = cj + d[1];
                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                    int nidx = nj * w + ni;
                    if (done[nidx]) continue;
                    done[nidx] = true;
                    double nh = hGrid[nidx];
                    double nl = Math.max(lv, nh);
                    fFill[nidx] = nl;
                    heap.push(nidx, nl);
                }
            }

            boolean[] seen = new boolean[n];
            int[] que = new int[n];
            java.util.Map<Long, FineLakeBasin> bestPerCell = new java.util.HashMap<>();
            java.util.List<int[]> compIdxList = new java.util.ArrayList<>();
            java.util.List<Double> compLSill = new java.util.ArrayList<>();

            for (int j = 0; j < gh; j++) {
                for (int i = 0; i < w; i++) {
                    int idx0 = j * w + i;
                    double f0 = fFill[idx0];
                    if (seen[idx0] || f0 <= hGrid[idx0] + 1e-4 || f0 <= SEA + 0.5 || openSea[idx0]) continue;
                    int qh = 0, qt = 0, inTargetCount = 0;
                    boolean hasOpenSea = false;
                    que[qt++] = idx0;
                    seen[idx0] = true;
                    while (qh < qt) {
                        int cidx = que[qh++];
                        if (openSea[cidx]) hasOpenSea = true;
                        int ci = cidx % w, cj = cidx / w;
                        int bx = Math.floorDiv(fx0 + ci, 8), bz = Math.floorDiv(fz0 + cj, 8);
                        if (sKeySet.contains(HydroState.rawKey(bx, bz))) inTargetCount++;
                        for (int[] d : CARDINAL4) {
                            int ni = ci + d[0], nj = cj + d[1];
                            if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                            int nidx = nj * w + ni;
                            if (seen[nidx] || fFill[nidx] <= hGrid[nidx] + 1e-4 || Math.abs(fFill[nidx] - f0) > 1e-4) continue;
                            seen[nidx] = true;
                            que[qt++] = nidx;
                        }
                    }
                    if (!hasOpenSea && inTargetCount >= 4 && qt >= 16) {
                        compIdxList.add(java.util.Arrays.copyOf(que, qt));
                        compLSill.add(f0);
                    }
                }
            }

            for (int cIdx = 0; cIdx < compIdxList.size(); cIdx++) {
                int[] compCells = compIdxList.get(cIdx);
                double lSill = compLSill.get(cIdx);
                int qt = compCells.length;
                double[] sortedH = new double[qt];
                double hMin = Double.POSITIVE_INFINITY;
                int minGridIdx = compCells[0];
                double pSum = 0.0, tSum = 0.0, pMmSum = 0.0, petMmSum = 0.0, rMmSum = 0.0, bLgmSum = 0.0;
                double maxRift = 0.0, sedSum = 0.0, mtnSum = 0.0, latSum = 0.0, baseSum = 0.0;
                int stride = Math.max(1, qt / 256);
                int gSamples = 0;
                int warmIceSamples = 0;
                double fineArea = AREA_UNIT / 64.0;
                double[] wb = HydroState.cmemo(st).wbOut;
                java.util.HashSet<Long> compCoarseSet = new java.util.HashSet<>();
                java.util.HashSet<Long> compSKeys = new java.util.HashSet<>();

                for (int i = 0; i < qt; i++) {
                    int idx = compCells[i];
                    double fh = hGrid[idx];
                    sortedH[i] = fh;
                    if (fh < hMin) {
                        hMin = fh;
                        minGridIdx = idx;
                    }
                    int ci = idx % w, cj = idx / w;
                    int fx = fx0 + ci, fz = fz0 + cj;
                    long ck = HydroState.rawKey(Math.floorDiv(fx, 8), Math.floorDiv(fz, 8));
                    compCoarseSet.add(ck);
                    if (sKeySet.contains(ck)) compSKeys.add(ck);
                    if (i % stride == 0) {
                        double wx = fx * 64.0 + 32.0, wz = fz * 64.0 + 32.0;
                        double pB = MacroClimate.precipitation(wx, wz);
                        MacroClimate.waterBalanceMmInto(wx, wz, lSill, wb);
                        double tB = wb[3];
                        pMmSum += wb[0];
                        petMmSum += wb[1];
                        rMmSum += wb[2];
                        pSum += pB;
                        tSum += tB;
                        if (tB <= 12.0) {
                            bLgmSum += MacroClimate.lgmGlacierMassBalance(wx, wz, lSill);
                        } else {
                            warmIceSamples++;
                        }
                        double[] tg = MacroTerrain.geology(wx, wz);
                        double riftN = Math.min(1.0, Math.max(0.0, tg[14] / 38.0));
                        double brN = Math.min(1.0, Math.max(0.0, tg[5] / 65.0));
                        double mtnN = Math.min(1.0, Math.max(0.0, tg[0] / 100.0));
                        double cr = Math.max(riftN,
                            Math.max(Math.round(tg[8]) == 5 ? 0.85 : 0.0,
                                     Math.max(0.8 * brN, 0.85 * tg[18])));
                        if (cr > maxRift) maxRift = cr;
                        double[] gq = com.wegener.terrain.Geology.fromGeology(tg, pB, tB);
                        baseSum += gq[com.wegener.terrain.Geology.BASEMENT];
                        sedSum += tg[2];
                        mtnSum += mtnN;
                        latSum += MacroClimate.geoLatitudeDeg(wz);
                        gSamples++;
                    }
                }
                java.util.Arrays.sort(sortedH);
                double invGs = 1.0 / Math.max(1, gSamples);
                double pMean = pSum * invGs, avgTemp = tSum * invGs;
                double avgSed = sedSum * invGs, avgMtn = mtnSum * invGs, avgLat = latSum * invGs, avgBase = baseSum * invGs;
                boolean glacial = avgTemp < 3.5 && (avgLat >= 46.0 || avgMtn >= 0.35 || lSill >= 115.0);

                java.util.List<Long> extList = new java.util.ArrayList<>();
                java.util.HashSet<Long> extSeen = new java.util.HashSet<>();
                for (long ck : compSKeys) {
                    int bx = (int) ck, bz = (int) (ck >> 32);
                    for (int d = 0; d < 8; d++) {
                        int ux = bx + NEIGHBORS[d][0], uz = bz + NEIGHBORS[d][1];
                        long urk = HydroState.rawKey(ux, uz);
                        if (sKeySet.contains(urk) || !extSeen.add(urk)) continue;
                        if (HydroSolver.flowsIntoTopo(st, ux, uz, bx, bz)) extList.add(urk);
                    }
                }
                extList.sort(Long::compare);
                double basinArid = HydroState.sstep01((ENDORHEIC_P - pMean) / 0.06);
                double qExo = 0.0, sedExo = 0.0, qIceExo = 0.0;
                for (long urk : extList) {
                    double[] uqs = HydroSolver.flowPair(st, (int) urk, (int) (urk >> 32));
                    double qCell = uqs[0] + (uqs.length > 6 ? uqs[6] : 0.0);
                    double chTrans = qCell > WASH_Q ? HydroState.sstep01((qCell - WASH_Q) / (RIVER_Q - WASH_Q)) : 0.0;
                    double deliver = 1.0 - basinArid * (1.0 - chTrans);
                    qExo += qCell * deliver;
                    sedExo += uqs[1] * deliver;
                    if (uqs.length > 5) qIceExo += uqs[5];
                }

                double qLandMean = (rMmSum * invGs) / MacroClimate.HYDRO_MM_UNIT;
                double pMeanMm = pMmSum * invGs;
                double petMeanMm = petMmSum * invGs;
                double eLandMean = Math.max(0.0, (pMeanMm - rMmSum * invGs) / MacroClimate.HYDRO_MM_UNIT);
                // Wave 4E (Branch 10): Bouchet-Morton 干热平流绿洲蒸发效应——湿润区维持 PAN_EVAP_K=1.10，干旱盆地平滑增至 1.55
                double aiBasin = pMeanMm / Math.max(15.0, petMeanMm);
                double panKEff = MacroClimate.PAN_EVAP_K + LAKE_ARID_EVAP_BONUS * HydroState.sstep01((0.65 - aiBasin) / 0.50);
                double eOpenMean = (panKEff * petMeanMm) / MacroClimate.HYDRO_MM_UNIT;
                double dEvapMean = Math.max(1e-6, eOpenMean - eLandMean);
                double qDirect = qLandMean * qt * fineArea;
                double qTotLand = qDirect + qExo;
                double dECell = dEvapMean * fineArea;
                double dEFull = Math.max(1e-6, qt * dECell);
                double qNetFull = qTotLand - dEFull;
                boolean exo = qNetFull > 0.0;

                double eqLevel;
                boolean dry = false;
                boolean drained = false;
                double paleoFill = lSill;
                double playaEqLevel = Double.NaN;
                double playaCrustLevel = Double.NaN;
                if (!exo) {
                    double fEq = qTotLand / Math.max(1e-6, dECell);
                    int kLo = Math.max(0, Math.min(qt - 1, (int) Math.floor(fEq)));
                    int kHi = Math.min(qt - 1, kLo + 1);
                    double frac = Math.max(0.0, Math.min(1.0, fEq - kLo));
                    double hEqInterp = sortedH[kLo] + (sortedH[kHi] - sortedH[kLo]) * frac;
                    eqLevel = Math.max(SEA + 0.5, Math.min(lSill, hEqInterp));
                    double depthEq = eqLevel - hMin;
                    if (depthEq < 2.5 || qTotLand < 0.35) {
                        dry = true;
                        eqLevel = lSill;
                        int mFx = fx0 + minGridIdx % w, mFz = fz0 + minGridIdx / w;
                        double minWx = mFx * 64.0 + 32.0, minWz = mFz * 64.0 + 32.0;
                        double amp = MacroClimate.seasonalAmplitude(minWx, minWz);
                        double kSeason = 2.2 + 2.4 * HydroState.sstep01((amp - 4.0) / 14.0);
                        double fCrust = Math.min(0.42 * qt, Math.max(fEq * kSeason, Math.min(0.16 * qt, 1.5 + 0.08 * Math.sqrt(qt))));
                        int cLo = Math.max(0, Math.min(qt - 1, (int) Math.floor(fCrust)));
                        int cHi = Math.min(qt - 1, cLo + 1);
                        double cFrac = Math.max(0.0, Math.min(1.0, fCrust - cLo));
                        double hCrustInterp = sortedH[cLo] + (sortedH[cHi] - sortedH[cLo]) * cFrac;
                        playaCrustLevel = Math.max(hMin + 0.85, Math.min(Math.min(lSill - 0.85, hMin + 4.8), hCrustInterp));
                        if (qTotLand >= 0.05 && depthEq >= 0.45 && lSill - hMin >= 2.2) {
                            double fBrineCap = Math.max(1.0, 0.22 * fCrust);
                            int bLo = Math.max(0, Math.min(qt - 1, (int) Math.floor(fBrineCap)));
                            int bHi = Math.min(qt - 1, bLo + 1);
                            double hBrineCap = sortedH[bLo] + (sortedH[bHi] - sortedH[bLo]) * Math.max(0.0, Math.min(1.0, fBrineCap - bLo));
                            double candEq = Math.min(hEqInterp, Math.min(playaCrustLevel - 0.90, hBrineCap));
                            int kCrustInit = Math.max(65, (int) Math.floor(playaCrustLevel));
                            int kBrineMin = Math.max(65, (int) Math.ceil(hMin + 0.05));
                            int kBrine = Math.min(kCrustInit - 1, Math.max(kBrineMin, (int) Math.floor(candEq)));
                            while (kBrine >= kBrineMin) {
                                int nB = 0, nC1 = 0;
                                double cTop = kBrine + 1.35;
                                for (int si = 0; si < qt; si++) {
                                    if (sortedH[si] <= kBrine + 0.05) nB++;
                                    if (sortedH[si] <= cTop) nC1++;
                                    else break;
                                }
                                if (nB >= 1 && nC1 >= 4 && nB <= Math.max(2, (int) Math.ceil(0.35 * nC1))
                                        && kBrine + 1.35 <= lSill - 0.85) {
                                    playaEqLevel = kBrine + 0.20;
                                    playaCrustLevel = kBrine + 1.35;
                                    break;
                                }
                                kBrine--;
                            }
                        }
                    }
                } else {
                    double qOut0 = qNetFull;
                    double baseInc = LAKE_INCISE_K * Math.pow(Math.max(0.5, qOut0), 0.45);
                    double protect = Math.max(0.15, (1.0 - LAKE_RIFT_PROTECT * maxRift) * (1.0 - 0.35 * avgBase) * (glacial ? 0.58 : 1.0));
                    double incise = baseInc * protect;
                    eqLevel = Math.max(SEA + 0.5, Math.min(lSill, lSill - incise));
                    if (eqLevel - hMin < 3.0) {
                        drained = true;
                    }
                }
                if (drained) continue;

                // Wave 4F (Branch 3): 严格热力学+水文地球化学门控——仅暖干强蒸发显著退缩内流湖归为咸水退缩湖，
                // 极地冻湖、冷高原微咸湖（青海湖型）与湿润大湖还原其真实冰川/裂谷/冲积/标准成因
                boolean shrinkingEndo = !dry && !exo && (lSill - eqLevel) >= 2.0
                    && aiBasin < 0.32 && avgTemp >= 2.0 && petMeanMm >= 600.0;
                int minFx = fx0 + minGridIdx % w, minFz = fz0 + minGridIdx / w;
                long compAnchor = HydroState.rawKey(Math.floorDiv(minFx, 8), Math.floorDiv(minFz, 8));
                double jDepth = HydroState.hash01(st.seed ^ 0x1A4EDEL, (int) compAnchor, (int) (compAnchor >> 32));
                int genesis;
                double genDepth;
                double shoreK;
                if (shrinkingEndo) {
                    genesis = LAKE_GENESIS_SALINE_SHRINKING;
                    genDepth = maxRift >= 0.35 ? (9.0 + 5.0 * jDepth) : (3.5 + 3.0 * jDepth);
                    shoreK = maxRift >= 0.35 ? 2.8 : 1.8;
                } else if (maxRift >= 0.32) {
                    genesis = LAKE_GENESIS_TECTONIC_RIFT;
                    genDepth = 16.0 + 12.0 * Math.min(1.0, (maxRift - 0.32) / 0.45 * 0.65 + 0.35 * jDepth);
                    shoreK = 3.2;
                } else if (glacial) {
                    genesis = LAKE_GENESIS_GLACIAL;
                    genDepth = 10.0 + 7.0 * jDepth;
                    shoreK = 2.6;
                } else if (avgSed >= 0.32 && avgMtn < 0.30 && eqLevel < 96.0) {
                    genesis = LAKE_GENESIS_ALLUVIAL;
                    genDepth = 2.4 + 1.8 * jDepth;
                    shoreK = 1.4;
                } else {
                    genesis = LAKE_GENESIS_STANDARD;
                    genDepth = 5.5 + 3.5 * jDepth;
                    shoreK = 2.4;
                }

                byte[] wetMask = null;
                boolean[] inComp = null;
                int kWet = 0;
                java.util.HashMap<Long, Integer> wetCountByCoarse = new java.util.HashMap<>();
                if (dry) {
                    for (int idx : compCells) {
                        int ci = idx % w, cj = idx / w;
                        long ck = HydroState.rawKey(Math.floorDiv(fx0 + ci, 8), Math.floorDiv(fz0 + cj, 8));
                        wetCountByCoarse.merge(ck, 1, Integer::sum);
                    }
                    kWet = qt;
                } else {
                    inComp = new boolean[n];
                    for (int idx : compCells) inComp[idx] = true;
                    wetMask = new byte[n];
                    int[] bfsQ = new int[qt];
                    double minDepthReq = exo ? 3.0 : 2.5;
                    boolean drained16 = false;
                    for (int pass16 = 0; pass16 < 2; pass16++) {
                        java.util.Arrays.fill(wetMask, (byte) 0);
                        wetCountByCoarse.clear();
                        kWet = 0;
                        int bfsH = 0, bfsT = 0;
                        if (hGrid[minGridIdx] < eqLevel - 1e-4) {
                            wetMask[minGridIdx] = 1;
                            bfsQ[bfsT++] = minGridIdx;
                        }
                        while (bfsH < bfsT) {
                            int idx = bfsQ[bfsH++];
                            kWet++;
                            int ci = idx % w, cj = idx / w;
                            long ck = HydroState.rawKey(Math.floorDiv(fx0 + ci, 8), Math.floorDiv(fz0 + cj, 8));
                            wetCountByCoarse.merge(ck, 1, Integer::sum);
                            for (int[] d : CARDINAL4) {
                                int ni = ci + d[0], nj = cj + d[1];
                                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                int nidx = nj * w + ni;
                                if (wetMask[nidx] != 0 || !inComp[nidx] || hGrid[nidx] >= eqLevel - 1e-4) continue;
                                wetMask[nidx] = 1;
                                bfsQ[bfsT++] = nidx;
                            }
                        }
                        if (kWet < 16) {
                            drained16 = true;
                            break;
                        }
                        // Wave 4G: 16m 岸带惰性单遍 Priority-Flood 校验真外泄隘口（仅按需采外缘低地，河流/三角洲读取 eqLevel 前完成）
                        double lSill16 = findFine16EscapeSill(fx0, fz0, w, gh, wetMask, minGridIdx, eqLevel);
                        if (lSill16 >= eqLevel - 1e-4) {
                            break;
                        }
                        if (lSill16 <= SEA + 0.5 || lSill16 - hMin < minDepthReq) {
                            drained16 = true;
                            break;
                        }
                        eqLevel = lSill16;
                    }
                    if (drained16 || kWet < 16) continue;
                    // 若 16m 下调了水位，同步检查干缩判据（保持热力学口径一致）
                    if (shrinkingEndo && (lSill - eqLevel) < 2.0) {
                        shrinkingEndo = false;
                    }
                }

                // 仅在 sKeySet 内选取最终粗湖格，确保 isLakeCell 与请求顺序完全无关 (P6)
                java.util.List<Long> coveredList = new java.util.ArrayList<>();
                long bestFallbackCk = Long.MIN_VALUE;
                int bestFallbackCnt = -1;
                for (long ck : sKeys) {
                    int cnt = wetCountByCoarse.getOrDefault(ck, 0);
                    if (cnt >= 8 || (ck == compAnchor && cnt > 0)) {
                        coveredList.add(ck);
                    }
                    if (cnt > bestFallbackCnt) {
                        bestFallbackCnt = cnt;
                        bestFallbackCk = ck;
                    }
                }
                if (coveredList.isEmpty() && bestFallbackCk != Long.MIN_VALUE && bestFallbackCnt >= 4) {
                    coveredList.add(bestFallbackCk);
                }
                if (coveredList.isEmpty()) continue;
                coveredList.sort(Long::compare);
                long[] coveredArr = new long[coveredList.size()];
                java.util.HashSet<Long> coveredSet = new java.util.HashSet<>(coveredList.size() * 2);
                for (int i = 0; i < coveredList.size(); i++) {
                    coveredArr[i] = coveredList.get(i);
                    coveredSet.add(coveredArr[i]);
                }

                double qOut = (dry || !exo) ? 0.0 : Math.max(0.0, qTotLand - kWet * dECell);
                double sedOut = (dry || qOut <= 0.0) ? 0.0 : sedExo * 0.20;
                double qIceBasin = (qIceExo <= 0.0 && warmIceSamples == gSamples)
                    ? 0.0
                    : Math.max(0.0, qIceExo + (((bLgmSum - warmIceSamples * 4000.0) * invGs) / MacroClimate.HYDRO_MM_UNIT) * qt * fineArea);
                double qIceOut = (dry || qOut <= 0.0) ? 0.0 : qIceBasin;
                long spillKey = Long.MIN_VALUE;
                if (qOut > 0.0) {
                    double bestDnH = Double.MAX_VALUE;
                    for (long rk : coveredArr) {
                        int bx = (int) rk, bz = (int) (rk >> 32);
                        double bh = InlandBasins.height(st, bx, bz);
                        int bd = HydroSolver.d8(st, bx, bz, bh);
                        if (bd >= 0 && bd <= 7) {
                            int enx = bx + NEIGHBORS[bd][0], enz = bz + NEIGHBORS[bd][1];
                            if (!coveredSet.contains(HydroState.rawKey(enx, enz))) {
                                double dnH = InlandBasins.height(st, enx, enz);
                                if (dnH < bestDnH - 1e-9 || (Math.abs(dnH - bestDnH) <= 1e-9 && (spillKey == Long.MIN_VALUE || rk < spillKey))) {
                                    bestDnH = dnH;
                                    spillKey = rk;
                                }
                            }
                        }
                    }
                    if (spillKey == Long.MIN_VALUE) {
                        // 沿 d8 从 coveredArr 首格走出，定位必然落出的边界溢流格
                        int wx = (int) coveredArr[0], wz = (int) (coveredArr[0] >> 32);
                        for (int step = 0; step < coveredArr.length + 2; step++) {
                            int bd = HydroSolver.d8(st, wx, wz, InlandBasins.height(st, wx, wz));
                            if (bd < 0 || bd > 7) break;
                            int enx = wx + NEIGHBORS[bd][0], enz = wz + NEIGHBORS[bd][1];
                            if (!coveredSet.contains(HydroState.rawKey(enx, enz))) {
                                spillKey = HydroState.rawKey(wx, wz);
                                break;
                            }
                            wx = enx;
                            wz = enz;
                        }
                    }
                    if (spillKey == Long.MIN_VALUE) qOut = 0.0;
                }

                float[] hFloat = null;
                double spillWetX = Double.NaN, spillWetZ = Double.NaN;
                double sillOutX = Double.NaN, sillOutZ = Double.NaN;
                if (!dry && wetMask != null && inComp != null) {
                    hFloat = new float[n];
                    for (int i = 0; i < n; i++) hFloat[i] = (float) hGrid[i];
                    if (qOut > 0.0 && spillKey != Long.MIN_VALUE) {
                        int sCx = (int) spillKey, sCz = (int) (spillKey >> 32);
                        int sd = HydroSolver.d8(st, sCx, sCz, InlandBasins.height(st, sCx, sCz));
                        double exitX = (sd >= 0 && sd <= 7) ? HydroState.cellCenter(sCx + NEIGHBORS[sd][0]) : HydroState.cellCenter(sCx);
                        double exitZ = (sd >= 0 && sd <= 7) ? HydroState.cellCenter(sCz + NEIGHBORS[sd][1]) : HydroState.cellCenter(sCz);

                        int bestInIdx = -1, bestOutIdx = -1;
                        long bestBucket = Long.MAX_VALUE;
                        double bestDist2 = Double.POSITIVE_INFINITY;
                        for (int idx : compCells) {
                            int ci = idx % w, cj = idx / w;
                            for (int[] d : CARDINAL4) {
                                int ni = ci + d[0], nj = cj + d[1];
                                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                int nidx = nj * w + ni;
                                if (inComp[nidx] || fFill[nidx] > lSill + 1e-4) continue;
                                long bucket = Math.round(Math.abs(hGrid[nidx] - lSill) / 0.5);
                                double nx = (fx0 + ni) * 64.0 + 32.0, nz = (fz0 + nj) * 64.0 + 32.0;
                                double dist2 = (nx - exitX) * (nx - exitX) + (nz - exitZ) * (nz - exitZ);
                                if (bucket < bestBucket
                                        || (bucket == bestBucket && (dist2 < bestDist2 - 1e-6
                                            || (Math.abs(dist2 - bestDist2) <= 1e-6 && nidx < bestOutIdx)))) {
                                    bestBucket = bucket;
                                    bestDist2 = dist2;
                                    bestInIdx = idx;
                                    bestOutIdx = nidx;
                                }
                            }
                        }
                        if (bestOutIdx >= 0 && bestInIdx >= 0) {
                            sillOutX = (fx0 + (bestOutIdx % w)) * 64.0 + 32.0;
                            sillOutZ = (fz0 + (bestOutIdx / w)) * 64.0 + 32.0;
                            int cur = bestInIdx;
                            for (int step = 0; step < 24; step++) {
                                if (wetMask[cur] != 0 && hGrid[cur] < eqLevel - 0.5) break;
                                int ci = cur % w, cj = cur / w;
                                int nextIdx = -1;
                                double bestSlp = 0.0;
                                for (int d = 0; d < 8; d++) {
                                    int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                    int nidx = nj * w + ni;
                                    if (!inComp[nidx]) continue;
                                    double drop = hGrid[cur] - hGrid[nidx];
                                    if (drop <= 1e-5) continue;
                                    double slp = drop / ((d & 1) == 1 ? 1.41421356237 : 1.0);
                                    if (nextIdx < 0 || slp > bestSlp + 1e-9) {
                                        bestSlp = slp;
                                        nextIdx = nidx;
                                    }
                                }
                                if (nextIdx < 0) break;
                                cur = nextIdx;
                            }
                            if (!(wetMask[cur] != 0 && hGrid[cur] < eqLevel - 0.5)) {
                                // BFS inside inComp to nearest submerged wetMask cell
                                boolean[] bVis = new boolean[n];
                                int[] bQue = new int[qt];
                                int bH = 0, bT = 0;
                                bQue[bT++] = bestInIdx;
                                bVis[bestInIdx] = true;
                                int deepHit = -1, anyHit = wetMask[cur] != 0 ? cur : -1;
                                while (bH < bT) {
                                    int qIdx = bQue[bH++];
                                    if (wetMask[qIdx] != 0) {
                                        if (hGrid[qIdx] < eqLevel - 0.5) { deepHit = qIdx; break; }
                                        if (anyHit < 0) anyHit = qIdx;
                                    }
                                    int ci = qIdx % w, cj = qIdx / w;
                                    for (int[] d : CARDINAL4) {
                                        int ni = ci + d[0], nj = cj + d[1];
                                        if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                        int nidx = nj * w + ni;
                                        if (!inComp[nidx] || bVis[nidx]) continue;
                                        bVis[nidx] = true;
                                        bQue[bT++] = nidx;
                                    }
                                }
                                if (deepHit >= 0) cur = deepHit;
                                else if (anyHit >= 0) cur = anyHit;
                            }
                            if (wetMask[cur] != 0) {
                                int eci = cur % w, ecj = cur / w;
                                int deeperIdx = -1;
                                double bestWetH = hGrid[cur];
                                for (int d = 0; d < 8; d++) {
                                    int ni = eci + NEIGHBORS[d][0], nj = ecj + NEIGHBORS[d][1];
                                    if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                                    int nidx = nj * w + ni;
                                    if (wetMask[nidx] != 0 && hGrid[nidx] < bestWetH - 1e-4) {
                                        bestWetH = hGrid[nidx];
                                        deeperIdx = nidx;
                                    }
                                }
                                if (deeperIdx >= 0) cur = deeperIdx;
                                spillWetX = (fx0 + (cur % w)) * 64.0 + 32.0;
                                spillWetZ = (fz0 + (cur / w)) * 64.0 + 32.0;
                            }
                        }
                    }
                }

                FineLakeBasin fb = new FineLakeBasin(
                    compAnchor, fx0, fz0, w, gh, minGridIdx,
                    lSill, eqLevel, hMin, dry, false,
                    qOut, sedOut, qIceOut, spillKey, genesis,
                    genDepth, shoreK, paleoFill, wetMask, coveredArr,
                    hFloat, spillWetX, spillWetZ, sillOutX, sillOutZ,
                    playaEqLevel, playaCrustLevel);
                for (long rk : coveredArr) {
                    FineLakeBasin cur = bestPerCell.get(rk);
                    if (cur == null || fb.wetMask != null && (cur.wetMask == null || fb.coveredCoarseKeys.length > cur.coveredCoarseKeys.length)) {
                        bestPerCell.put(rk, fb);
                    }
                }
            }

            if (st.fineBasins.size() > CACHE_MAX) {
                st.fineBasins.clear();
                st.fineClusterDone.clear();
                st.endoSlopeDir.clear();
            }
            // Wave 4E (Branch 4): 活跃封闭内流湖盆（qOut == 0）干露坡面盆内下坡路由（以现存湿湖为汇的局部优先泛洪，严格无环、P6 序无关）
            java.util.HashSet<Long> endoWetSet = new java.util.HashSet<>();
            for (long rk : sKeys) {
                FineLakeBasin win = bestPerCell.get(rk);
                if (win != null && !win.drained && !win.dry && win.qOut <= 0.0) {
                    endoWetSet.add(rk);
                }
            }
            java.util.HashMap<Long, Integer> slopeDirs = null;
            if (!endoWetSet.isEmpty() && endoWetSet.size() < sKeys.length) {
                int mSz = sKeys.length;
                double[] cellH = new double[mSz];
                double[] inR = new double[mSz];
                boolean[] settled = new boolean[mSz];
                java.util.HashMap<Long, Integer> idxOf = new java.util.HashMap<>(mSz * 2);
                for (int i = 0; i < mSz; i++) {
                    long rk = sKeys[i];
                    idxOf.put(rk, i);
                    int bx = (int) rk, bz = (int) (rk >> 32);
                    cellH[i] = InlandBasins.height(st, bx, bz);
                    if (endoWetSet.contains(rk)) {
                        inR[i] = bestPerCell.get(rk).eqLevel;
                    } else {
                        inR[i] = Double.POSITIVE_INFINITY;
                    }
                }
                int stepCnt = 0;
                for (int iter = 0; iter < mSz; iter++) {
                    int bestI = -1;
                    double bestV = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < mSz; i++) {
                        if (settled[i]) continue;
                        if (inR[i] < bestV - 1e-12 || (Math.abs(inR[i] - bestV) <= 1e-12 && bestI >= 0 && sKeys[i] < sKeys[bestI])) {
                            bestV = inR[i];
                            bestI = i;
                        }
                    }
                    if (bestI < 0 || !Double.isFinite(bestV)) break;
                    settled[bestI] = true;
                    stepCnt++;
                    long rk = sKeys[bestI];
                    int bx = (int) rk, bz = (int) (rk >> 32);
                    for (int d = 0; d < 8; d++) {
                        Integer ni = idxOf.get(HydroState.rawKey(bx + NEIGHBORS[d][0], bz + NEIGHBORS[d][1]));
                        if (ni == null || settled[ni]) continue;
                        double cand = Math.max(bestV, cellH[ni]) + ROUTE_EPS * (stepCnt + 1);
                        if (cand < inR[ni]) inR[ni] = cand;
                    }
                }
                slopeDirs = new java.util.HashMap<>(mSz * 2);
                for (int i = 0; i < mSz; i++) {
                    long rk = sKeys[i];
                    if (endoWetSet.contains(rk)) continue;
                    int bx = (int) rk, bz = (int) (rk >> 32);
                    double r0 = inR[i];
                    double[] drop = new double[8];
                    double[] rq = new double[8];
                    double[] tbN = new double[8];
                    for (int d = 0; d < 8; d++) {
                        int nx = bx + NEIGHBORS[d][0], nz = bz + NEIGHBORS[d][1];
                        tbN[d] = HydroSolver.tieBreak(st, nx, nz);
                        Integer ni = idxOf.get(HydroState.rawKey(nx, nz));
                        if (ni == null || !Double.isFinite(inR[ni]) || inR[ni] >= r0 - 1e-12) {
                            drop[d] = -1.0;
                            rq[d] = Double.POSITIVE_INFINITY;
                            continue;
                        }
                        rq[d] = inR[ni];
                        drop[d] = (r0 - inR[ni]) / (d % 2 == 0 ? 1.0 : Math.sqrt(2.0));
                    }
                    for (int d = 1; d < 8; d += 2) {
                        if (drop[d] <= 1e-12) continue;
                        int c1 = (d - 1) & 7, c2 = (d + 1) & 7;
                        if (HydroSolver.isQuadLower(rq[c1], tbN[c1], rq[d], tbN[d])
                                || HydroSolver.isQuadLower(rq[c2], tbN[c2], rq[d], tbN[d])) {
                            drop[d] = -1.0;
                        }
                    }
                    int bestD = -1;
                    double bestDrop = 1e-12, bestTb = 0.0;
                    for (int d = 0; d < 8; d++) {
                        if (drop[d] <= 1e-12) continue;
                        if (drop[d] > bestDrop + 1e-12 || (Math.abs(drop[d] - bestDrop) <= 1e-12 && tbN[d] > bestTb)) {
                            bestDrop = drop[d];
                            bestD = d;
                            bestTb = tbN[d];
                        }
                    }
                    if (bestD >= 0) slopeDirs.put(rk, bestD);
                }
            }
            for (long rk : sKeys) {
                int bx = (int) rk, bz = (int) (rk >> 32);
                long ck = HydroState.key(bx, bz);
                FineLakeBasin win = bestPerCell.getOrDefault(rk, NO_FINE_BASIN);
                st.fineBasins.putIfAbsent(ck, win);
                int ovDir = endoWetSet.contains(rk) ? -1
                    : ((slopeDirs != null && slopeDirs.containsKey(rk)) ? slopeDirs.get(rk) : -10);
                st.endoSlopeDir.putIfAbsent(ck, ovDir);
            }
            st.fineClusterDone.putIfAbsent(HashKeys.mix(anchorCluster), Boolean.TRUE);
            FineLakeBasin finalRes = st.fineBasins.get(k);
            return finalRes != null ? finalRes : NO_FINE_BASIN;
        } finally {
            active.remove(anchorCluster);
        }
    }

    /** Wave 4G: 16m 连通湿掩膜与外延距离场惰性构建结果（仅在区块实际访问该湖岸带时按需构建并缓存）。 */
    static final class Fine16MaskBuilt {
        final int sx16, sz16, w16, h16;
        final byte[] wetMask16;
        final short[] distOut16;

        Fine16MaskBuilt(int sx16, int sz16, int w16, int h16, byte[] wetMask16, short[] distOut16) {
            this.sx16 = sx16; this.sz16 = sz16; this.w16 = w16; this.h16 = h16;
            this.wetMask16 = wetMask16;
            this.distOut16 = distOut16;
        }
    }

    private static final short DIST_OUT_CAP = 1024; // 0.25 格单位，对应 256 格封顶

    /** 两遍 8 邻域 Chamfer 外延距离变换（0.25 格整数单位，单湖一次性构建，零每列搜索开销）。 */
    static short[] buildChamferDistOut(byte[] mask, int w, int h, int orthoStep, int diagStep) {
        int n = w * h;
        short[] dist = new short[n];
        for (int i = 0; i < n; i++) {
            dist[i] = mask[i] != 0 ? (short) 0 : DIST_OUT_CAP;
        }
        for (int z = 0; z < h; z++) {
            int row = z * w;
            int prevRow = row - w;
            for (int x = 0; x < w; x++) {
                int idx = row + x;
                int d = dist[idx];
                if (d == 0) continue;
                if (x > 0) {
                    int c = dist[idx - 1] + orthoStep;
                    if (c < d) d = c;
                }
                if (z > 0) {
                    int c = dist[prevRow + x] + orthoStep;
                    if (c < d) d = c;
                    if (x > 0) {
                        int cd = dist[prevRow + x - 1] + diagStep;
                        if (cd < d) d = cd;
                    }
                    if (x + 1 < w) {
                        int cd = dist[prevRow + x + 1] + diagStep;
                        if (cd < d) d = cd;
                    }
                }
                dist[idx] = (short) d;
            }
        }
        for (int z = h - 1; z >= 0; z--) {
            int row = z * w;
            int nextRow = row + w;
            for (int x = w - 1; x >= 0; x--) {
                int idx = row + x;
                int d = dist[idx];
                if (d == 0) continue;
                if (x + 1 < w) {
                    int c = dist[idx + 1] + orthoStep;
                    if (c < d) d = c;
                }
                if (z + 1 < h) {
                    int c = dist[nextRow + x] + orthoStep;
                    if (c < d) d = c;
                    if (x + 1 < w) {
                        int cd = dist[nextRow + x + 1] + diagStep;
                        if (cd < d) d = cd;
                    }
                    if (x > 0) {
                        int cd = dist[nextRow + x - 1] + diagStep;
                        if (cd < d) d = cd;
                    }
                }
                dist[idx] = (short) d;
            }
        }
        return dist;
    }

    /** 构建 64m 湿湖的 ±2 格（128m）岸带拓扑：{dist64, kind16, minBx, minBz, sx16, sz16, w16, h16}。 */
    static final class Fine16Topo {
        final int minBx, minBz, sx16, sz16, w16, h16, band16Cnt;
        final int[] dist64;
        final byte[] kind16; // 0=outside, 1=band64, 2=interior wet64

        Fine16Topo(int minBx, int minBz, int sx16, int sz16, int w16, int h16, int band16Cnt,
                   int[] dist64, byte[] kind16) {
            this.minBx = minBx; this.minBz = minBz;
            this.sx16 = sx16; this.sz16 = sz16; this.w16 = w16; this.h16 = h16;
            this.band16Cnt = band16Cnt; this.dist64 = dist64; this.kind16 = kind16;
        }
    }

    static Fine16Topo buildFine16Topo(int fx0, int fz0, int w, int gh, byte[] wetMask) {
        int n64 = w * gh;
        int[] dist64 = new int[n64];
        java.util.Arrays.fill(dist64, 99);
        int[] q64 = new int[n64];
        int qh = 0, qt = 0;
        for (int i = 0; i < n64; i++) {
            if (wetMask[i] != 0) {
                dist64[i] = 0;
                q64[qt++] = i;
            }
        }
        if (qt == 0) return null;
        while (qh < qt) {
            int idx = q64[qh++];
            int nd = dist64[idx] + 1;
            if (nd > 2) continue;
            int ci = idx % w, cj = idx / w;
            for (int d = 0; d < 8; d++) {
                int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                if (ni < 0 || ni >= w || nj < 0 || nj >= gh) continue;
                int nidx = nj * w + ni;
                if (dist64[nidx] > nd) {
                    dist64[nidx] = nd;
                    q64[qt++] = nidx;
                }
            }
        }
        boolean[] band64 = new boolean[n64];
        int minBx = w, maxBx = -1, minBz = gh, maxBz = -1;
        int bandCells64 = 0;
        for (int cj = 0; cj < gh; cj++) {
            for (int ci = 0; ci < w; ci++) {
                int idx = cj * w + ci;
                int d0 = dist64[idx];
                if (d0 > 2) continue;
                if (ci < minBx) minBx = ci;
                if (ci > maxBx) maxBx = ci;
                if (cj < minBz) minBz = cj;
                if (cj > maxBz) maxBz = cj;
                if (d0 == 1 || d0 == 2) {
                    band64[idx] = true;
                    bandCells64++;
                } else {
                    for (int d = 0; d < 8; d++) {
                        int ni = ci + NEIGHBORS[d][0], nj = cj + NEIGHBORS[d][1];
                        if (ni < 0 || ni >= w || nj < 0 || nj >= gh || dist64[nj * w + ni] > 0) {
                            band64[idx] = true;
                            bandCells64++;
                            break;
                        }
                    }
                }
            }
        }
        if (maxBx < minBx || bandCells64 == 0) return null;
        int w16 = (maxBx - minBx + 1) * 4 + 2;
        int h16 = (maxBz - minBz + 1) * 4 + 2;
        int n16 = w16 * h16;
        if (n16 > 262_144) return null;
        int sx16 = (fx0 + minBx) * 4 - 1;
        int sz16 = (fz0 + minBz) * 4 - 1;
        byte[] kind16 = new byte[n16];
        int band16Cnt = 0;
        for (int cj = minBz; cj <= maxBz; cj++) {
            for (int ci = minBx; ci <= maxBx; ci++) {
                int idx64 = cj * w + ci;
                if (dist64[idx64] > 2) continue;
                byte kd = band64[idx64] ? (byte) 1 : (byte) 2;
                int bx16 = (ci - minBx) * 4 + 1;
                int bz16 = (cj - minBz) * 4 + 1;
                for (int sz = 0; sz < 4; sz++) {
                    int rowOff = (bz16 + sz) * w16 + bx16;
                    for (int sx = 0; sx < 4; sx++) {
                        kind16[rowOff + sx] = kd;
                        if (kd == 1) band16Cnt++;
                    }
                }
            }
        }
        return new Fine16Topo(minBx, minBz, sx16, sz16, w16, h16, band16Cnt, dist64, kind16);
    }

    /** 定位最深 64m 湖核 {@code minGridIdx} 内真正低于水面的 16m 核心子格（优先 4 个中心子格，避免跨脊外缘子格误触发）。 */
    private static int findCore16Idx(Fine16Topo tp, int w, int minGridIdx, double eqLevel,
                                     java.util.HashSet<Long> haloCoarse) {
        if (minGridIdx < 0) return -1;
        int mci = minGridIdx % w, mcj = minGridIdx / w;
        int bx16 = (mci - tp.minBx) * 4 + 1;
        int bz16 = (mcj - tp.minBz) * 4 + 1;
        int bestIdx = -1;
        double bestH = Double.POSITIVE_INFINITY;
        for (int pass = 0; pass < 2 && bestIdx < 0; pass++) {
            int lo = pass == 0 ? 1 : 0;
            int hi = pass == 0 ? 2 : 3;
            for (int sz = lo; sz <= hi; sz++) {
                int lz = bz16 + sz;
                if (lz <= 0 || lz >= tp.h16 - 1) continue;
                int cCz = Math.floorDiv(tp.sz16 + lz, 32);
                double wz = (tp.sz16 + lz) * 16.0 + 8.0;
                int rowOff = lz * tp.w16;
                for (int sx = lo; sx <= hi; sx++) {
                    if (pass == 1 && sx >= 1 && sx <= 2 && sz >= 1 && sz <= 2) continue;
                    int lx = bx16 + sx;
                    if (lx <= 0 || lx >= tp.w16 - 1) continue;
                    int i16 = rowOff + lx;
                    if (tp.kind16[i16] == 0) continue;
                    if (haloCoarse != null) {
                        int cCx = Math.floorDiv(tp.sx16 + lx, 32);
                        if (!haloCoarse.contains(HydroState.rawKey(cCx, cCz))) continue;
                    }
                    double hv = HydroState.preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, wz);
                    if (hv < eqLevel - 1e-4 && hv < bestH) {
                        bestH = hv;
                        bestIdx = i16;
                    }
                }
            }
        }
        return bestIdx;
    }

    /**
     * Wave 4G: 惰性 16m 岸带单遍 Barnes Priority-Flood：仅在触达外边界低地（h16 < eqLevel）时才向内按需采样
     * {@code preHydroHeight}，一旦堆顶 >= eqLevel 立即早停（91% 封闭湖仅采外圈 ~150 格，耗时 ~1.5 ms）。
     */
    static double findFine16EscapeSill(int fx0, int fz0, int w, int gh, byte[] wetMask, int minGridIdx, double eqLevel) {
        Fine16Topo tp = buildFine16Topo(fx0, fz0, w, gh, wetMask);
        if (tp == null) return Double.POSITIVE_INFINITY;
        int w16 = tp.w16, h16 = tp.h16, n16 = w16 * h16;
        byte[] kind16 = tp.kind16;
        int[] dist64 = tp.dist64;
        int coreIdx16 = findCore16Idx(tp, w, minGridIdx, eqLevel, null);
        int[] heapIdx = new int[Math.max(64, Math.min(n16, tp.band16Cnt))];
        double[] heapVal = new double[heapIdx.length];
        int heapSz = 0;
        boolean[] pfVis = new boolean[n16];
        for (int lz = 1; lz < h16 - 1; lz++) {
            int cj = tp.minBz + ((lz - 1) >> 2);
            double wz = (tp.sz16 + lz) * 16.0 + 8.0;
            int rowOff = lz * w16;
            for (int lx = 1; lx < w16 - 1; lx++) {
                int i16 = rowOff + lx;
                if (kind16[i16] != 1) continue;
                int ci = tp.minBx + ((lx - 1) >> 2);
                if (dist64[cj * w + ci] == 0) continue;
                if (kind16[i16 - 1] == 0 || kind16[i16 + 1] == 0
                        || kind16[i16 - w16] == 0 || kind16[i16 + w16] == 0) {
                    pfVis[i16] = true;
                    double hv = HydroState.preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, wz);
                    if (hv >= eqLevel - 1e-4) continue; // 剪枝：外缘高地无法经 < eqLevel 路径泄水
                    if (heapSz == heapIdx.length) {
                        int newCap = Math.min(n16, heapIdx.length * 2);
                        heapIdx = java.util.Arrays.copyOf(heapIdx, newCap);
                        heapVal = java.util.Arrays.copyOf(heapVal, newCap);
                    }
                    int p = heapSz++;
                    while (p > 0) {
                        int par = (p - 1) >>> 1;
                        if (heapVal[par] <= hv) break;
                        heapIdx[p] = heapIdx[par];
                        heapVal[p] = heapVal[par];
                        p = par;
                    }
                    heapIdx[p] = i16;
                    heapVal[p] = hv;
                }
            }
        }
        while (heapSz > 0) {
            int u = heapIdx[0];
            double sp = heapVal[0];
            heapSz--;
            if (heapSz > 0) {
                int lastIdx = heapIdx[heapSz];
                double lastVal = heapVal[heapSz];
                int p = 0;
                while (true) {
                    int l = (p << 1) + 1;
                    if (l >= heapSz) break;
                    int r = l + 1;
                    int sm = (r < heapSz && heapVal[r] < heapVal[l]) ? r : l;
                    if (lastVal <= heapVal[sm]) break;
                    heapIdx[p] = heapIdx[sm];
                    heapVal[p] = heapVal[sm];
                    p = sm;
                }
                heapIdx[p] = lastIdx;
                heapVal[p] = lastVal;
            }
            if (sp >= eqLevel - 1e-4) break;
            if (u == coreIdx16 || kind16[u] == 2) {
                return sp; // 真正穿透 16m 岸带抵达深湿核（kind16==2 或最深核子格）的精确最小 16m 外泄隘口高程
            }
            int[] nbs = {u - 1, u + 1, u - w16, u + w16};
            for (int v : nbs) {
                if (kind16[v] == 0 || pfVis[v]) continue;
                pfVis[v] = true;
                int vlx = v % w16, vlz = v / w16;
                double hv = HydroState.preHydroHeight((tp.sx16 + vlx) * 16.0 + 8.0, (tp.sz16 + vlz) * 16.0 + 8.0);
                double nsp = Math.max(sp, hv);
                if (nsp >= eqLevel - 1e-4) continue;
                if (heapSz == heapIdx.length) {
                    int newCap = Math.min(n16, heapIdx.length * 2);
                    heapIdx = java.util.Arrays.copyOf(heapIdx, newCap);
                    heapVal = java.util.Arrays.copyOf(heapVal, newCap);
                }
                int p = heapSz++;
                while (p > 0) {
                    int par = (p - 1) >>> 1;
                    if (heapVal[par] <= nsp) break;
                    heapIdx[p] = heapIdx[par];
                    heapVal[p] = heapVal[par];
                    p = par;
                }
                heapIdx[p] = v;
                heapVal[p] = nsp;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Wave 4G: 惰性 16m 单连通湿掩膜 BFS（仅当区块触达该湖时构建一次，P6 完全序无关，只保留含最深核的唯一 4 连通水体）。 */
    static Fine16MaskBuilt buildLazyWetMask16(int fx0, int fz0, int w, int gh,
                                              byte[] wetMask, int minGridIdx, float[] hGrid,
                                              double eqLevel, long[] coveredCoarseKeys) {
        Fine16Topo tp = buildFine16Topo(fx0, fz0, w, gh, wetMask);
        if (tp == null) return null;
        int w16 = tp.w16, h16 = tp.h16, n16 = w16 * h16;
        byte[] kind16 = tp.kind16;
        java.util.HashSet<Long> haloCoarse = new java.util.HashSet<>(coveredCoarseKeys.length * 12);
        for (long rk : coveredCoarseKeys) {
            int cx = (int) rk, cz = (int) (rk >> 32);
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    haloCoarse.add(HydroState.rawKey(cx + dx, cz + dz));
                }
            }
        }
        boolean[] deepInterior64 = null;
        if (hGrid != null) {
            deepInterior64 = new boolean[w * gh];
            double deepThresh = eqLevel - 6.0;
            for (int cj = Math.max(1, tp.minBz); cj < Math.min(gh - 1, tp.minBz + ((h16 - 2) >> 2)); cj++) {
                for (int ci = Math.max(1, tp.minBx); ci < Math.min(w - 1, tp.minBx + ((w16 - 2) >> 2)); ci++) {
                    int idx64 = cj * w + ci;
                    if (tp.dist64[idx64] != 0) continue;
                    boolean allDeep = true;
                    for (int dz = -1; dz <= 1 && allDeep; dz++) {
                        int rOff = (cj + dz) * w;
                        for (int dx = -1; dx <= 1; dx++) {
                            int nIdx = rOff + (ci + dx);
                            if (wetMask[nIdx] == 0 || hGrid[nIdx] >= deepThresh) {
                                allDeep = false;
                                break;
                            }
                        }
                    }
                    if (allDeep) deepInterior64[idx64] = true;
                }
            }
        }
        byte[] state16 = new byte[n16]; // 0=unvisited, 1=wet, 2=dry
        int[] q = new int[n16];
        int coreIdx16 = findCore16Idx(tp, w, minGridIdx, eqLevel, haloCoarse);
        int qt = 0;
        if (coreIdx16 >= 0) {
            int qh = 0;
            state16[coreIdx16] = 1;
            q[qt++] = coreIdx16;
            while (qh < qt) {
                int u = q[qh++];
                int[] nbs = {u - 1, u + 1, u - w16, u + w16};
                for (int v : nbs) {
                    if (state16[v] != 0) continue;
                    byte kv = kind16[v];
                    if (kv == 0) continue;
                    int lx = v % w16, lz = v / w16;
                    if (lx <= 0 || lx >= w16 - 1 || lz <= 0 || lz >= h16 - 1) continue;
                    int cCx = Math.floorDiv(tp.sx16 + lx, 32);
                    int cCz = Math.floorDiv(tp.sz16 + lz, 32);
                    if (!haloCoarse.contains(HydroState.rawKey(cCx, cCz))) continue;
                    boolean wet;
                    if (kv == 2 && deepInterior64 != null) {
                        int ci = tp.minBx + ((lx - 1) >> 2);
                        int cj = tp.minBz + ((lz - 1) >> 2);
                        wet = deepInterior64[cj * w + ci]
                            || HydroState.preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, (tp.sz16 + lz) * 16.0 + 8.0) < eqLevel - 1e-4;
                    } else {
                        wet = HydroState.preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, (tp.sz16 + lz) * 16.0 + 8.0) < eqLevel - 1e-4;
                    }
                    if (wet) {
                        state16[v] = 1;
                        q[qt++] = v;
                    } else {
                        state16[v] = 2;
                    }
                }
            }
        }
        if (coreIdx16 < 0 || qt < 16) {
            java.util.Arrays.fill(state16, (byte) 0);
            qt = 0;
            int bestStart = 0, bestLen = 0;
            for (int lz = 1; lz < h16 - 1; lz++) {
                int cj = tp.minBz + ((lz - 1) >> 2);
                int cCz = Math.floorDiv(tp.sz16 + lz, 32);
                double wz = (tp.sz16 + lz) * 16.0 + 8.0;
                int rowOff = lz * w16;
                for (int lx = 1; lx < w16 - 1; lx++) {
                    int i16 = rowOff + lx;
                    if (state16[i16] != 0) continue;
                    byte kd = kind16[i16];
                    if (kd == 0) continue;
                    int ci = tp.minBx + ((lx - 1) >> 2);
                    if (wetMask[cj * w + ci] == 0) continue;
                    int cCx = Math.floorDiv(tp.sx16 + lx, 32);
                    if (!haloCoarse.contains(HydroState.rawKey(cCx, cCz))) continue;
                    boolean seedWet = (kd == 2 && deepInterior64 != null && deepInterior64[cj * w + ci])
                        || HydroState.preHydroHeight((tp.sx16 + lx) * 16.0 + 8.0, wz) < eqLevel - 1e-4;
                    if (!seedWet) {
                        state16[i16] = 2;
                        continue;
                    }
                    int compStart = qt;
                    int qh = qt;
                    state16[i16] = 1;
                    q[qt++] = i16;
                    while (qh < qt) {
                        int u = q[qh++];
                        int[] nbs = {u - 1, u + 1, u - w16, u + w16};
                        for (int v : nbs) {
                            if (state16[v] != 0) continue;
                            byte kv = kind16[v];
                            if (kv == 0) continue;
                            int vlx = v % w16, vlz = v / w16;
                            if (vlx <= 0 || vlx >= w16 - 1 || vlz <= 0 || vlz >= h16 - 1) continue;
                            int vCx = Math.floorDiv(tp.sx16 + vlx, 32);
                            int vCz = Math.floorDiv(tp.sz16 + vlz, 32);
                            if (!haloCoarse.contains(HydroState.rawKey(vCx, vCz))) continue;
                            boolean wet;
                            if (kv == 2 && deepInterior64 != null) {
                                int vci = tp.minBx + ((vlx - 1) >> 2);
                                int vcj = tp.minBz + ((vlz - 1) >> 2);
                                wet = deepInterior64[vcj * w + vci]
                                    || HydroState.preHydroHeight((tp.sx16 + vlx) * 16.0 + 8.0, (tp.sz16 + vlz) * 16.0 + 8.0) < eqLevel - 1e-4;
                            } else {
                                wet = HydroState.preHydroHeight((tp.sx16 + vlx) * 16.0 + 8.0, (tp.sz16 + vlz) * 16.0 + 8.0) < eqLevel - 1e-4;
                            }
                            if (wet) {
                                state16[v] = 1;
                                q[qt++] = v;
                            } else {
                                state16[v] = 2;
                            }
                        }
                    }
                    int compLen = qt - compStart;
                    if (compLen > bestLen) {
                        bestLen = compLen;
                        bestStart = compStart;
                    }
                }
            }
            if (bestLen == 0) return null;
            java.util.Arrays.fill(state16, (byte) 0);
            for (int i = bestStart; i < bestStart + bestLen; i++) {
                state16[q[i]] = 1;
            }
        } else {
            for (int i = 0; i < n16; i++) {
                if (state16[i] != 1) state16[i] = 0;
            }
        }
        short[] distOut16 = buildChamferDistOut(state16, w16, h16, 64, 91);
        return new Fine16MaskBuilt(tp.sx16, tp.sz16, w16, h16, state16, distOut16);
    }

    /**
     * 0.6.0 L1 + B1 湖泊判据：512 粗格纯地形初筛候选盆地 + 64m 真实地形局部细泛洪与等高线面积-蒸发/下切平衡裁定，
     * 彻底消除 512m 直角人造堤坝与非物理拆盆/巨湖。
     */
    static boolean isLakeCell(State st, int cx, int cz, double h, double fill) {
        if (h < SEA || fill <= h + 1e-9) return false;
        FineLakeBasin fb = resolveFineLakeBasin(st, cx, cz, h, fill);
        return !fb.drained && fb.coversCoarse(cx, cz);
    }

    /** 统一单遍湖泊水平衡（外流与内流共用唯一水文内核 P3/D6）：基于 64m 面积曲线精确区分干盐湖 / 收缩封闭湖 / 满溢下切外流湖。 */
    static boolean isDryLake(State st, int cx, int cz) {
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA) return false;
        double fill = HydroSolver.fillLevel(st, cx, cz);
        if (!isLakeCell(st, cx, cz, h, fill)) return false;
        return lakeBasinBalance(st, cx, cz, fill).dry();
    }

    static HydroState.BasinBalance lakeBasinBalance(State st, int cx, int cz, double fill) {
        FineLakeBasin fb = resolveFineLakeBasin(st, cx, cz, InlandBasins.height(st, cx, cz), fill);
        return fb.toBalance();
    }


    // ===== Merged LakeShore (continuous 64m shore-descent field & 16m rim blending) =====


    static final int FINE = 64;
    static final int STEP = 64;
    static final int MAX_STEPS = 24;
    static final double ENV_FULL = 320.0;
    static final double RIM_END = 0.60;
    static final double RIM_PEAK = 0.25;
    static final double RIM_MARGIN = 0.8;
    static final int SHORE_CACHE_MAX = 48_000;

    private static final class ShoreState {
        final long gen;
        final ConcurrentHashMap<Long, double[]> shore = new ConcurrentHashMap<>();
        final AtomicLong walks = new AtomicLong();
        ShoreState(long gen) { this.gen = gen; }
    }
    private static final AtomicLong SHORE_GEN = new AtomicLong(1L);
    private static volatile ShoreState SHORE_STATE = new ShoreState(SHORE_GEN.get());

    private static final class QuadMemo {
        long gen = -1;
        int vx = Integer.MIN_VALUE, vz = Integer.MIN_VALUE;
        double l00, l10, l01, l11;
        final long[] path = new long[MAX_STEPS];
        final long[] seenAnchors = new long[4];
        final double[] outS = new double[4];
        final double[] outL = new double[4];
        final double[] outDepth = new double[4];
        final double[] outK = new double[4];
        final boolean[] outFine16 = new boolean[4];
    }

    private static final double FINE16_LEVEL_MIN = 0.04;

    private static final ThreadLocal<QuadMemo> QM = ThreadLocal.withInitial(QuadMemo::new);

    
    static void clearShore() {
        SHORE_STATE = new ShoreState(SHORE_GEN.incrementAndGet());
    }

    /**
     * 高位湖泊（MacroLakes + InlandBasins 高溢流湖）—邻近低河谷基岩分水岭连续保护：
     * <ul>
     *   <li>彻底移除基于硬最近点 (c.cpx, c.cpz) 的 Voronoi 中轴跳变，改用 C∞ 平滑参考点 (c.smX, c.smZ) 与 Lipschitz 有界过渡带宽；</li>
     *   <li>背湖衰减仅在远离湖岸（dLake &gt; shoulder 且 dLakeRiv &gt; 4）时生效，永不误关湖岸自身护顶；</li>
     *   <li>叠加 1-Lipschitz 河道休止角包络上限（s_wall = 0.85），从数学上根绝近河垂直假崖。</li>
     * </ul>
     */
    static double protectLakeDivideFromLowRiver(State st, double x, double z, double h1, double h,
                                                Channel ch, WetLake[] boxes,
                                                InlandBasins.InlandBasinState[] inls) {
        if (h >= h1 || ch == null) return h;
        boolean hasBoxes = boxes != null && boxes.length > 0;
        boolean hasInls = inls != null && inls.length > 0;
        if (!hasBoxes && !hasInls) return h;
        double minLowLevel = Double.POSITIVE_INFINITY;
        double minWetEdgeClear = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.level < minLowLevel) minLowLevel = c.level;
            if (!c.wash) {
                double ec = c.dist - Math.max(1.0, c.width);
                if (ec < minWetEdgeClear) minWetEdgeClear = ec;
            }
        }
        if (minWetEdgeClear <= 1.0 || !Double.isFinite(minLowLevel)) return h;

        double hOut = h;
        if (hasBoxes) {
            long s0 = 0L, s1 = 0L, s2 = 0L, s3 = 0L;
            int seenCnt = 0;
            for (WetLake b : boxes) {
                FineLakeBasin bas = b.basin;
                if (bas == null || bas.dry || bas.drained) continue;
                long ak = bas.anchorKey;
                if ((seenCnt > 0 && s0 == ak) || (seenCnt > 1 && s1 == ak)
                        || (seenCnt > 2 && s2 == ak) || (seenCnt > 3 && s3 == ak)) {
                    continue;
                }
                if (seenCnt == 0) s0 = ak;
                else if (seenCnt == 1) s1 = ak;
                else if (seenCnt == 2) s2 = ak;
                else if (seenCnt == 3) s3 = ak;
                else break;
                seenCnt++;
                // 排除本湖自身溢流出湖河（ownOutflowLakeAnchor == ak）：严禁把湖泊自己的出流河误当成邻近敌对低河反向筑堤掐紧出湖漏斗
                double basMinLow = Double.POSITIVE_INFINITY;
                double basMinClear = Double.POSITIVE_INFINITY;
                boolean anyForeign = false;
                for (Channel c = ch; c != null; c = c.second) {
                    if (c.ownOutflowLakeAnchor == ak) continue;
                    anyForeign = true;
                    if (c.level < basMinLow) basMinLow = c.level;
                    if (!c.wash) {
                        double ec = c.dist - Math.max(1.0, c.width);
                        if (ec < basMinClear) basMinClear = ec;
                    }
                }
                if (!anyForeign || basMinClear <= 1.0 || !Double.isFinite(basMinLow)) continue;
                double dLake = bas.sampleWetDist(x, z);
                double shoulder = bas.hasFine16() ? 16.0 : 32.0;
                double cand = evalLakeDivideProtect(st, h1, h, ch, b.level, dLake, shoulder,
                    basMinLow, basMinClear, bas, null);
                if (cand > hOut) hOut = cand;
            }
        }
        if (hasInls) {
            for (InlandBasins.InlandBasinState ibs : inls) {
                if (ibs.kind() != INLAND_HIGH_OVERFLOW) continue;
                double dLake = ibs.sampleWetDist(st, x, z);
                double cand = evalLakeDivideProtect(st, h1, h, ch, ibs.eqLevel(), dLake, 32.0,
                    minLowLevel, minWetEdgeClear, null, ibs);
                if (cand > hOut) hOut = cand;
            }
        }
        return hOut;
    }

    private static double evalLakeDivideProtect(State st, double h1, double h, Channel ch,
                                                double L, double dLake, double shoulder,
                                                double minLowLevel, double minWetEdgeClear,
                                                FineLakeBasin bas, InlandBasins.InlandBasinState ibs) {
        double drop = L - minLowLevel;
        if (drop <= 0.8 || dLake >= 96.0) return h;
        double ref = (h1 <= L + 1.5)
            ? h1
            : (L + 1.5 + 2.5 * Math.tanh((h1 - (L + 1.5)) / 2.5));
        if (h >= ref) return h;

        double hDiff = ref - h;
        double span = Math.max(18.0, Math.min(72.0, hDiff / 0.65));
        double wDist = (dLake <= shoulder)
            ? 1.0
            : (1.0 - HydroState.sstep01((dLake - shoulder) / span));
        if (wDist <= 1e-4) return h;

        // 退让带宽随 hDiff 自适应展宽（斜率 ≤ 0.85），杜绝紧岸陡崖
        double chanClear = 1.0;
        if (Double.isFinite(minWetEdgeClear)) {
            double clearSpan = Math.max(6.0, Math.min(32.0, hDiff / 0.85))
                + 0.45 * Math.min(36.0, Math.max(0.0, dLake - shoulder));
            chanClear = HydroState.sstep01((minWetEdgeClear - 1.0) / clearSpan);
            if (chanClear <= 1e-4) return h;
        }

        // C∞ 平滑单侧分水岭门控：仅在远离湖岸（dLake > shoulder）且低河远离湖面（dLakeRiv > 4）时衰减背湖对岸，
        // 带宽 >= max(14, hDiff / 0.70) 保证最大坡度 <= 0.70，零 Voronoi 中轴断崖
        double sideW = 1.0;
        double outShoreGate = dLake > shoulder ? HydroState.sstep01((dLake - shoulder) / 10.0) : 0.0;
        double reposeCap = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            if (bas != null && c.ownOutflowLakeAnchor == bas.anchorKey) continue;
            if (L - c.level <= 0.8) continue;
            double ww = Math.max(1.0, c.width);
            if (!c.wash) {
                double dEdge = Math.max(0.0, c.dist - ww - 1.0);
                double rc = c.level + 0.85 * dEdge;
                if (rc < reposeCap) reposeCap = rc;
            }
            if (outShoreGate > 1e-4) {
                double rx = (c.smX != 0.0 || c.smZ != 0.0) ? c.smX : c.cpx;
                double rz = (c.smX != 0.0 || c.smZ != 0.0) ? c.smZ : c.cpz;
                double[] ru = ChannelNetwork.unwarp(st, rx, rz);
                double dLakeRiv = bas != null ? bas.sampleWetDist(ru[0], ru[1]) : ibs.sampleWetDist(st, ru[0], ru[1]);
                if (dLakeRiv > 4.0) {
                    double farExcess = dLake - (dLakeRiv + Math.max(4.0, 0.5 * ww));
                    if (farExcess > 0.0) {
                        double sideSpan = Math.max(14.0, hDiff / 0.70);
                        double rivSepGate = HydroState.sstep01((dLakeRiv - 4.0) / 8.0);
                        double cSide = 1.0 - outShoreGate * rivSepGate * HydroState.sstep01(farExcess / sideSpan);
                        if (cSide < sideW) sideW = cSide;
                    }
                }
            }
        }
        if (sideW <= 1e-4) return h;
        double dropGate = HydroState.sstep01((drop - 0.8) / 2.2);
        double wKeep = dropGate * wDist * chanClear * sideW;
        double cand = h + hDiff * wKeep;
        if (Double.isFinite(reposeCap)) {
            double capLim = Math.max(h, reposeCap);
            if (cand > capLim) cand = capLim;
        }
        return cand;
    }

    /** 连续湖床雕刻与低鞍部闭合（供 finalHeightUncached 使用；按湖成因平滑分档刻深，多湖交汇平滑融合，消除单胜者截断）。 */
    static double applyShoreBed(double x, double z, double h, Channel ch) {
        ShoreState st = SHORE_STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        if (cnt == 0) return h;
        double hCarved = h;
        for (int i = 0; i < cnt; i++) {
            double L = m.outL[i];
            if (h < L) {
                double maxD = m.outDepth[i];
                // 抑制陡岸近岸斜率放大：∂h_bed/∂h = kEff，仅压低超额斜率并保留深湖底 maxD 完整深度
                double kEff = 1.0 + 0.42 * Math.max(0.0, m.outK[i] - 1.0);
                double cut = maxD * Math.tanh((kEff * (L - h)) / Math.max(1.0, maxD));
                double cand = Math.min(h, Math.max(-48.0, L - m.outS[i] * cut));
                if (cand < hCarved) hCarved = cand;
            }
        }
        double hOut = hCarved;
        double clear = Double.NaN;
        for (int i = 0; i < cnt; i++) {
            double s = m.outS[i], L = m.outL[i];
            if (m.outFine16[i]) {
                // Wave 4G: 16m 岸带已将全部封闭湖湾按真实等高线漫满，彻底废除高大坝垫岸；
                // 仅在 16m 岸环最外边界 s ∈ (0.005, 0.10) 保留 <= 1.0 格微幅防裂隙兜底（并让行河口）
                if (s > 0.005 && s < 0.10 && hCarved >= L - 1.0 && hCarved < L + 0.30) {
                    double lowFade = HydroState.sstep01((hCarved - (L - 1.0)) / 0.35);
                    double rimT = HydroState.sstep01((s - 0.005) / 0.035)
                                * (1.0 - HydroState.sstep01((s - 0.04) / 0.06)) * lowFade;
                    if (rimT > 0.0) {
                        if (Double.isNaN(clear)) clear = channelRimClear(ch);
                        double cand = hCarved + (L + 0.28 - hCarved) * rimT * clear;
                        if (cand > hOut) hOut = cand;
                    }
                }
            } else if (s > 0.05 && s < 0.50 && hCarved >= L - 1.8 && hCarved < L + 0.5) {
                double rimT = HydroState.sstep01((s - 0.05) / 0.15)
                            * (1.0 - HydroState.sstep01((s - 0.25) / 0.25));
                if (rimT > 0.0) {
                    if (Double.isNaN(clear)) clear = channelRimClear(ch);
                    double cand = hCarved + (L + 0.4 - hCarved) * rimT * clear;
                    if (cand > hOut) hOut = cand;
                }
            }
        }
        return hOut;
    }

    /** 连续湖面水位判定（非湖返回 NaN），与 applyBed 共用完全相同的多湖 (s, L) 场；16m 双线性外晕禁越原始干分水岭（preH >= L）。 */
    static double shoreLevel(double x, double z, double bed) {
        ShoreState st = SHORE_STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        double bestL = Double.NaN;
        double preH = Double.NaN;
        for (int i = 0; i < cnt; i++) {
            double L = m.outL[i];
            boolean fine16 = m.outFine16[i];
            double s = m.outS[i];
            double sMin = fine16 ? FINE16_LEVEL_MIN : RIM_PEAK;
            if (s >= sMin && bed < L && (Double.isNaN(bestL) || L > bestL)) {
                if (fine16 && s < 0.999) {
                    if (Double.isNaN(preH)) preH = HydroState.preHydroHeight(x, z);
                    if (preH >= L) continue;
                }
                bestL = L;
            }
        }
        return bestL;
    }

    /** 基于连续湖岸权重 s 的平滑保护衰减 ∈ [0, 1]（统一覆盖 MacroLakes + InlandBasins，在 s→0 处平稳回到 1）。 */
    static double shoreFade(double x, double z, double h, double span) {
        ShoreState st = SHORE_STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        double sp = Math.max(0.5, span);
        double fade = 1.0;
        for (int i = 0; i < cnt; i++) {
            double sRef = m.outFine16[i] ? 0.16 : RIM_PEAK;
            double wLake = HydroState.sstep01(m.outS[i] / sRef);
            double hf = HydroState.sstep01((h - (m.outL[i] + 0.5)) / sp);
            double f = 1.0 - wLake * (1.0 - hf);
            if (f < fade) fade = f;
        }
        State hst = HydroState.state();
        InlandBasins.InlandBasinState[] inls = InlandBasins.wetInlandBasinsNear(hst, HydroState.cellX(x), HydroState.cellZ(z));
        for (InlandBasins.InlandBasinState ibs : inls) {
            double s = ibs.sampleWetS(hst, x, z);
            if (s <= 0.0) continue;
            double wLake = HydroState.sstep01(s / RIM_PEAK);
            double hf = HydroState.sstep01((h - (ibs.eqLevel() + 0.5)) / sp);
            double f = 1.0 - wLake * (1.0 - hf);
            if (f < fade) fade = f;
        }
        return fade;
    }

    /** 连续湖岸平面不规则扰动包络 ∈ [0, 1]（在 s→0 及湖面上下端平稳归零，消灭 bed=L 岸线跳变）。 */
    static double shoreIrregEnvelope(double x, double z, double h) {
        ShoreState st = SHORE_STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        if (cnt == 0) return 0.0;
        double env = 0.0;
        for (int i = 0; i < cnt; i++) {
            double L = m.outL[i];
            double sRef = m.outFine16[i] ? 0.16 : RIM_PEAK;
            double sW = HydroState.sstep01(m.outS[i] / sRef);
            double hW = HydroState.sstep01((h - (L - 8.5)) / 7.5) * (1.0 - HydroState.sstep01((h - (L + 0.8)) / 3.6));
            double cand = sW * hW;
            if (cand > env) env = cand;
        }
        return env;
    }

    private static double channelRimClear(Channel ch) {
        double clear = 1.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (!c.wash) {
                double ww = Math.max(1.0, c.width);
                clear = Math.min(clear, HydroState.sstep01((c.dist - (ww + 2.0)) / 6.0));
            }
        }
        return clear;
    }

    private static int sampleAllLakes(ShoreState st, double x, double z, QuadMemo m) {
        WetLake[] wl = wetBoxesAt(HydroState.cellX(x), HydroState.cellZ(z));
        if (wl.length == 0) return 0;

        int cnt = 0;
        long[] seenAnchors = m.seenAnchors;
        boolean hasLegacy = false;
        for (WetLake b : wl) {
            if (b.basin == null) {
                hasLegacy = true;
                continue;
            }
            long ak = b.basin.anchorKey;
            boolean dup = false;
            for (int j = 0; j < cnt; j++) {
                if (seenAnchors[j] == ak) { dup = true; break; }
            }
            if (dup) continue;
            double s = b.basin.sampleWetS(x, z);
            if (s > 0.0) {
                seenAnchors[cnt] = ak;
                m.outS[cnt] = s;
                m.outL[cnt] = b.level;
                m.outDepth[cnt] = b.maxDepth;
                m.outK[cnt] = b.shoreK;
                m.outFine16[cnt] = b.basin.hasFine16();
                cnt++;
                if (cnt >= 4) break;
            }
        }
        if (!hasLegacy || cnt >= 4) return cnt;

        boolean inRange = false;
        for (WetLake b : wl) {
            if (b.basin == null && b.distToBox(x, z) < LAKE_SHORE_RANGE) {
                inRange = true;
                break;
            }
        }
        if (!inRange) return cnt;

        double fx = x / FINE, fz = z / FINE;
        int vx = (int) Math.floor(fx), vz = (int) Math.floor(fz);
        double tx = fx - vx, tz = fz - vz;

        if (m.gen != st.gen || m.vx != vx || m.vz != vz) {
            m.l00 = cornerLakeLevel(st, vx, vz);
            m.l10 = cornerLakeLevel(st, vx + 1, vz);
            m.l01 = cornerLakeLevel(st, vx, vz + 1);
            m.l11 = cornerLakeLevel(st, vx + 1, vz + 1);
            m.vx = vx; m.vz = vz; m.gen = st.gen;
        }
        double l00 = m.l00, l10 = m.l10, l01 = m.l01, l11 = m.l11;
        if (Double.isNaN(l00) && Double.isNaN(l10) && Double.isNaN(l01) && Double.isNaN(l11)) return cnt;

        for (int i = 0; i < 4 && cnt < 4; i++) {
            double L = i == 0 ? l00 : i == 1 ? l10 : i == 2 ? l01 : l11;
            if (Double.isNaN(L)) continue;
            boolean dup = false;
            for (int j = 0; j < cnt; j++) {
                if (Math.abs(m.outL[j] - L) < 0.01) { dup = true; break; }
            }
            if (dup) continue;
            double m00 = sameLevel(l00, L) ? 1.0 : 0.0;
            double m10 = sameLevel(l10, L) ? 1.0 : 0.0;
            double m01 = sameLevel(l01, L) ? 1.0 : 0.0;
            double m11 = sameLevel(l11, L) ? 1.0 : 0.0;
            double wQuad = ((m00 + (m10 - m00) * tx) * (1.0 - tz))
                         + ((m01 + (m11 - m01) * tx) * tz);
            if (wQuad <= 0.0) continue;
            double dMin = Double.MAX_VALUE;
            double genDepth = LAKE_DEPTH, genK = LAKE_SHORE_K;
            for (WetLake b : wl) {
                if (b.basin == null && sameLevel(b.level, L)) {
                    double bd = b.distToBox(x, z);
                    if (bd < dMin) {
                        dMin = bd;
                        genDepth = b.maxDepth;
                        genK = b.shoreK;
                    }
                }
            }
            if (dMin >= LAKE_SHORE_RANGE) continue;
            double wEnv = 1.0 - HydroState.sstep01((dMin - ENV_FULL) / (LAKE_SHORE_RANGE - ENV_FULL));
            double s = wQuad * wEnv;
            if (s > 0.0) {
                seenAnchors[cnt] = Long.MIN_VALUE;
                m.outS[cnt] = s;
                m.outL[cnt] = L;
                m.outDepth[cnt] = genDepth;
                m.outK[cnt] = genK;
                m.outFine16[cnt] = false;
                cnt++;
            }
        }
        return cnt;
    }

    private static boolean sameLevel(double a, double b) {
        return !Double.isNaN(a) && Math.abs(a - b) < 0.01;
    }

    /** 64 格角点最陡下降链（沿途所有非截断整数角点连同剩余步数一并记忆化；步数耗尽截断只记起点）。 */
    static double cornerLakeLevel(int vx, int vz) {
        return cornerLakeLevel(SHORE_STATE, vx, vz);
    }

    private static double cornerLakeLevel(ShoreState st, int vx, int vz) {
        long startKey = com.wegener.util.HashKeys.of(vx, vz);
        double[] cached = st.shore.get(startKey);
        if (cached != null) return cached[0];

        st.walks.incrementAndGet();
        long[] path = QM.get().path;
        int pLen = 0;
        int cvx = vx, cvz = vz;
        double h = MacroClimate.smoothedHeight(cvx * (double) FINE, cvz * (double) FINE);
        double result = Double.NaN;
        int tailRem = -1;
        boolean hitCache = false;
        boolean truncated = true;

        for (int s = 0; s < MAX_STEPS; s++) {
            long ck = com.wegener.util.HashKeys.of(cvx, cvz);
            double[] hit = s > 0 ? st.shore.get(ck) : null;
            if (hit != null) {
                if (s + (int) hit[1] < MAX_STEPS) {
                    result = hit[0];
                    tailRem = (int) hit[1];
                    hitCache = true;
                    truncated = false;
                } else {
                    result = Double.NaN;
                    truncated = true;
                }
                break;
            }
            path[pLen++] = ck;

            double px = cvx * (double) FINE, pz = cvz * (double) FINE;
            double ll = lakeLevelOf(HydroState.cellX(px), HydroState.cellZ(pz));
            if (!Double.isNaN(ll)) { result = ll; tailRem = 0; truncated = false; break; }
            if (h < SEA) { result = Double.NaN; tailRem = 0; truncated = false; break; }

            int best = -1;
            double bestDrop = 1e-9, tbA = 0.0, nhBest = h;
            for (int d = 0; d < 8; d++) {
                double nx = (cvx + NEIGHBORS[d][0]) * (double) STEP;
                double nz = (cvz + NEIGHBORS[d][1]) * (double) STEP;
                double nh = MacroClimate.smoothedHeight(nx, nz);
                double drop = (h - nh) / (d % 2 == 0 ? 1.0 : Math.sqrt(2.0));
                if (drop > bestDrop) {
                    bestDrop = drop; best = d; tbA = shoreTieBreak(nx, nz); nhBest = nh;
                } else if (best >= 0 && drop > 0.0 && Math.abs(drop - bestDrop) < 1e-9) {
                    double tb = shoreTieBreak(nx, nz);
                    if (tb > tbA) { best = d; bestDrop = drop; tbA = tb; nhBest = nh; }
                }
            }
            if (best < 0) { result = Double.NaN; tailRem = 0; truncated = false; break; }
            cvx += NEIGHBORS[best][0];
            cvz += NEIGHBORS[best][1];
            h = nhBest;
        }

        if (st.shore.size() > SHORE_CACHE_MAX) st.shore.clear();
        if (truncated) {
            st.shore.putIfAbsent(startKey, new double[]{Double.NaN, MAX_STEPS});
        } else {
            int baseDist = hitCache ? pLen : pLen - 1;
            for (int i = 0; i < pLen; i++) {
                int rem = (baseDist - i) + tailRem;
                st.shore.putIfAbsent(path[i], new double[]{result, rem});
            }
        }
        return result;
    }

    static double shoreTieBreak(double x, double z) {
        return HydroState.hash01(HydroState.seed() ^ 0x5EEDL, (long) x, (long) z);
    }

    /** 探针（D5 证据）：[SHORE 缓存条数, 下降链执行次数]。 */
    static double[] shoreInfoInternal() {
        ShoreState st = SHORE_STATE;
        return new double[] {st.shore.size(), st.walks.get()};
    }

    /**
     * 供 Distant Horizons 超远地平线 LOD（{@code detail >= 7}）使用的轻量 512m 粗格大湖查询：
     * <ul>
     *   <li>返回有限值：内陆湿湖水面高程（含高海拔湖与海平面下内陆咸/淡水湖）；</li>
     *   <li>返回 {@link Double#NEGATIVE_INFINITY}：海平面以下干涸内流洼地（禁止以海水回灌）；</li>
     *   <li>返回 {@link Double#NaN}：普通陆地或开阔海洋。</li>
     * </ul>
     * {@code computeIfMissing = false}（{@code detail >= 8}）为纯只读缓存窥视（零求解开销）；
     * {@code computeIfMissing = true}（{@code detail == 7}）仅在缺失时执行 512m 粗格地形洼地判定，
     * 不追 D8 河链、不跑 64m/16m 细湖泛洪、不写任何实区块缓存。
     */
    static double coarseLakeLevelForUltraFar(int cx, int cz, boolean computeIfMissing) {
        State st = MacroHydro.STATE;
        if (st == null) return Double.NaN;
        long k = HydroState.key(cx, cz);
        HCell c = st.cells.get(k);
        if (c != null) {
            if (c.lake) {
                return (!c.dryLake && Double.isFinite(c.level))
                    ? com.wegener.util.ElevationCap.softTopCap(c.level) : Double.NaN;
            }
            if (c.dir == -1) {
                InlandBasins.InlandBasinState ibs = st.inlandBasins.get(k);
                if (ibs != null) {
                    if (ibs.kind() == INLAND_SUB_SEA_LAKE && Double.isFinite(ibs.eqLevel())) {
                        return ibs.eqLevel();
                    }
                    if (ibs.kind() == INLAND_DRY_DEPRESSION) {
                        return Double.NEGATIVE_INFINITY;
                    }
                }
            }
            return Double.NaN;
        }
        if (!computeIfMissing) {
            InlandBasins.InlandBasinState ibs = st.inlandBasins.get(k);
            if (ibs != null) {
                if (ibs.kind() == INLAND_SUB_SEA_LAKE && Double.isFinite(ibs.eqLevel())) {
                    return ibs.eqLevel();
                }
                if (ibs.kind() == INLAND_DRY_DEPRESSION) {
                    return Double.NEGATIVE_INFINITY;
                }
            }
            return Double.NaN;
        }
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA) {
            InlandBasins.InlandBasinState ibs = InlandBasins.inlandBasinState(st, cx, cz);
            if (ibs.kind() == INLAND_SUB_SEA_LAKE && Double.isFinite(ibs.eqLevel())) {
                return ibs.eqLevel();
            }
            if (ibs.kind() == INLAND_DRY_DEPRESSION) {
                return Double.NEGATIVE_INFINITY;
            }
            return Double.NaN;
        }
        double fill = HydroSolver.fillLevel(st, cx, cz);
        if (!isLakeCell(st, cx, cz, h, fill)) {
            return Double.NaN;
        }
        HydroState.BasinBalance eb = lakeBasinBalance(st, cx, cz, fill);
        HydroSolver.store(st, new HCell(-2, 0, eb.dry() ? fill : eb.eqLevel(), false, true, eb.dry()), cx, cz);
        return (!eb.dry() && Double.isFinite(eb.eqLevel()))
            ? com.wegener.util.ElevationCap.softTopCap(eb.eqLevel()) : Double.NaN;
    }

}
