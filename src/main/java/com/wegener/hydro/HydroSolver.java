package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import static com.wegener.hydro.MacroHydro.*;

/**
 * 512m D8 flow routing, tile Priority-Flood, Fu-Budyko runoff & cell climate, sediment/ice flux,
 * river/wash cell solving, mouth suppression, and channel floor breaching.
 */
final class HydroSolver {
    private HydroSolver() {}

    static final double[][] NO_WASHES = new double[0][];

    /** 缓存 3×3 512m 邻域内全部渗失河/干旱干河床格（无则 NO_WASHES），供 PiedmontSprings 极速预筛。 */
    public static double[][] aridWashCellsNear3x3(int cx0, int cz0) {
        State st = HydroState.state();
        long k = HydroState.key(cx0, cz0);
        double[][] cached = st.aridWash3x3.get(k);
        if (cached != null) return cached;
        java.util.ArrayList<double[]> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ax = cx0 + dx, az = cz0 + dz;
                double axp = HydroState.cellCenter(ax), azp = HydroState.cellCenter(az);
                if (RiverCarver.isSeaOrLakeCell(axp, azp) || InlandBasins.height(st, ax, az) < SEA + 2.0) continue;
                HCell c = cell(st, ax, az);
                if (c == null) continue;
                boolean hit = c.wash && c.q > 0.0;
                if (!hit && c.river && !c.wash && c.dir >= 0 && c.dir <= 7) {
                    HCell dn = cell(st, ax + NEIGHBORS[c.dir][0], az + NEIGHBORS[c.dir][1]);
                    hit = dn != null && dn.wash;
                }
                if (!hit) continue;
                double vx = (c.dir >= 0 && c.dir <= 7) ? NEIGHBORS[c.dir][0] : 1.0;
                double vz = (c.dir >= 0 && c.dir <= 7) ? NEIGHBORS[c.dir][1] : 0.0;
                double vl = Math.max(1e-6, HydroState.hypotFast(vx, vz));
                if (list == null) list = new java.util.ArrayList<>(4);
                list.add(new double[]{axp, azp, vx / vl, vz / vl, Math.max(0.5, c.q)});
            }
        }
        double[][] res = list == null ? NO_WASHES : list.toArray(NO_WASHES);
        if (st.aridWash3x3.size() > CACHE_MAX) st.aridWash3x3.clear();
        double[][] prev = st.aridWash3x3.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    /** 0.5.0 山前干旱渗失河/干河床探针：检查周边 3×3 粗格是否存在渗失段或干旱干河床，返回 {cxp, czp, dirX, dirZ, q} 或 null。 */
    public static double[] nearestAridWashCell(double x, double z) {
        double[][] washes = aridWashCellsNear3x3(HydroState.cellX(x), HydroState.cellZ(z));
        if (washes.length == 0) return null;
        double bestD2 = Double.POSITIVE_INFINITY;
        double[] best = null;
        for (double[] w : washes) {
            double ddx = w[0] - x, ddz = w[1] - z;
            double d2 = ddx * ddx + ddz * ddz;
            if (d2 < bestD2) {
                bestD2 = d2;
                best = w;
            }
        }
        return best;
    }

    static HydroState.TileState ensureTile(State st, int tx, int tz) {
        long tk = com.wegener.util.HashKeys.of(tx, tz);
        HydroState.TileState ts = st.tiles;
        if (ts.tiles.containsKey(tk)) return ts;
        return computeTile(st, tx, tz);
    }

    /**
     * 若粗格 (cx, cz) 是独立河流源头（常流河且无上游河道/湖泊溢流），返回 {hx, hz, nAngs, ang0, ang1, ang2, level}；
     * 否则返回 null。供小溪层沿其上游 D8 入流方向生成 2–3 条汇源支流，避免大河凭空出现。
     */
    public static double[] headwaterInCell(int cx, int cz) {
        State st = HydroState.state();
        long ck = HydroState.key(cx, cz);
        double[] cached = st.headwaters.get(ck);
        if (cached != null) return cached == ChannelNetwork.NO_HEADWATER ? null : cached;
        HCell c = cell(st, cx, cz);
        double[] res = ChannelNetwork.NO_HEADWATER;
        if (c.river && !c.wash && c.dir >= 0 && c.dir <= 7
                && !ChannelNetwork.isSubmergedForeignHead(st, cx, cz)
                && MacroLakes.findSpillingLakeNeighbor(st, cx, cz) < 0) {
            int mask = ChannelNetwork.d8InMask(st, cx, cz);
            boolean hasUpRiver = false;
            int cnt = 0;
            double[] candAng = new double[8];
            double[] candQ = new double[8];
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                HCell up = cell(st, ux, uz);
                if (up.river && !up.wash && up.dir == u) {
                    if (ChannelNetwork.isSubmergedForeignHead(st, ux, uz)) continue;
                    hasUpRiver = true;
                    break;
                }
                if ((up.karst || (up.wash && !up.river)) && up.dir == u) {
                    hasUpRiver = true;
                    break;
                }
                candAng[cnt] = Math.atan2(-NEIGHBORS[u][1], -NEIGHBORS[u][0]);
                candQ[cnt] = flow(st, ux, uz);
                cnt++;
            }
            if (!hasUpRiver) {
                for (int i = 0; i < cnt; i++) {
                    for (int j = i + 1; j < cnt; j++) {
                        if (candQ[j] > candQ[i]) {
                            double tq = candQ[i]; candQ[i] = candQ[j]; candQ[j] = tq;
                            double ta = candAng[i]; candAng[i] = candAng[j]; candAng[j] = ta;
                        }
                    }
                }
                double dnAng = Math.atan2(NEIGHBORS[c.dir][1], NEIGHBORS[c.dir][0]);
                double upBase = dnAng + Math.PI;
                int target = (cnt >= 2 || InlandBasins.height(st, cx, cz) >= 110.0) ? 3 : 2;
                double[] angs = new double[3];
                double[] branchW = new double[3];
                int nOut = 0;
                double realQSum = 0.0;
                int realQCnt = 0;
                for (int i = 0; i < cnt && nOut < target; i++) {
                    boolean sepOk = true;
                    for (int k = 0; k < nOut; k++) {
                        double diff = Math.abs(Math.atan2(Math.sin(candAng[i] - angs[k]), Math.cos(candAng[i] - angs[k])));
                        if (diff < 0.45) { sepOk = false; break; }
                    }
                    if (sepOk) {
                        double wq = Math.max(0.15, candQ[i]);
                        angs[nOut] = candAng[i];
                        branchW[nOut] = wq;
                        realQSum += wq;
                        realQCnt++;
                        nOut++;
                    }
                }
                double fbWeight = realQCnt > 0 ? 0.35 * (realQSum / realQCnt) : Math.max(0.25, c.q / Math.max(1, target));
                double[] fallbacks = {upBase, upBase + 0.65, upBase - 0.65, upBase + 1.15, upBase - 1.15};
                for (double fa : fallbacks) {
                    if (nOut >= target) break;
                    boolean sepOk = true;
                    for (int k = 0; k < nOut; k++) {
                        double diff = Math.abs(Math.atan2(Math.sin(fa - angs[k]), Math.cos(fa - angs[k])));
                        if (diff < 0.45) { sepOk = false; break; }
                    }
                    if (sepOk) {
                        angs[nOut] = fa;
                        branchW[nOut] = fbWeight;
                        nOut++;
                    }
                }
                double[] rw = null;
                double qHead = Math.max(0.0, c.q);
                boolean skipHeadFeeders = false;
                Piece[] pcs = ChannelNetwork.cellPieces(st, cx, cz);
                for (Piece pc : pcs) {
                    if (pc.isHead && !pc.wash && pc.pl != null && pc.pl.xs.length >= 2) {
                        if (pc.karstHead || pc.karstResurg || pc.glacialPortal) {
                            skipHeadFeeders = true;
                            break;
                        }
                        rw = ChannelNetwork.unwarp(st, pc.pl.xs[0], pc.pl.zs[0]);
                        double[] rw1 = ChannelNetwork.unwarp(st, pc.pl.xs[1], pc.pl.zs[1]);
                        double ddx = rw1[0] - rw[0], ddz = rw1[1] - rw[1];
                        if (ddx * ddx + ddz * ddz > 1e-6) {
                            dnAng = Math.atan2(ddz, ddx);
                        }
                        if (pc.q0 > 0.0) qHead = pc.q0;
                        break;
                    }
                }
                if (!skipHeadFeeders && rw != null) {
                    double wTot = 0.0;
                    for (int k = 0; k < nOut; k++) wTot += branchW[k];
                    double[] qShares = new double[3];
                    if (wTot > 1e-9 && qHead > 0.0) {
                        for (int k = 0; k < nOut; k++) qShares[k] = qHead * (branchW[k] / wTot);
                    }
                    double lvHead = cellLevelPass2(st, cx, cz);
                    res = new double[]{rw[0], rw[1], nOut, angs[0], angs[1], angs[2], Double.isFinite(lvHead) ? lvHead : c.level, dnAng, qHead, qShares[0], qShares[1], qShares[2]};
                }
            }
        }
        if (st.headwaters.size() > CACHE_MAX) st.headwaters.clear();
        double[] prev = st.headwaters.putIfAbsent(ck, res);
        double[] out = prev != null ? prev : res;
        return out == ChannelNetwork.NO_HEADWATER ? null : out;
    }

    static HCell cell(int cx, int cz) {
        return cell(HydroState.state(), cx, cz);
    }

    static HCell cell(State st, int cx, int cz) {
        HydroState.CMemo m = HydroState.cmemo(st);
        long kk = HashKeys.of(cx, cz);
        int slot = (cx * 31 + cz) & 511;
        HCell hit = m.v[slot];
        if (hit != null && m.k[slot] == kk) return hit;
        HCell c = cellSlow(st, cx, cz);
        m.k[slot] = kk;
        m.v[slot] = c;
        return c;
    }

    static HCell cellSlow(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        HCell c = st.cells.get(k);
        if (c != null) return c;
        // 0066：CELLS/Q 是**有记忆的状态**（solvePit 会逐出重淹、改写湖岸受水格），中途整表清空会让
        // 同一列因“探索距离/缓存压力”算出不同水位与流量——P6 直接破。故不再自动清表，只随种子切换失效。
        // 量级：300k 格 ≈ 512×512×300k ≈ 280 km 见方的探索面，实际存档远达不到；纯函数表各自有上限。
        int[] l1 = HydroState.HYDRO_L1_DEPTH.get();
        if (l1[0] > 0) return solve(st, cx, cz);
        CompletableFuture<HCell> existing = st.cellInFlight.get(k);
        if (existing != null) return existing.join();
        CompletableFuture<HCell> mine = new CompletableFuture<>();
        existing = st.cellInFlight.putIfAbsent(k, mine);
        if (existing != null) return existing.join();
        l1[0]++;
        try {
            c = st.cells.get(k);
            if (c == null) c = solve(st, cx, cz);
            mine.complete(c);
            return c;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            l1[0]--;
            st.cellInFlight.remove(k, mine);
        }
    }

    static HCell solve(State st, int cx, int cz) {
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA) {
            InlandBasins.InlandBasinState ibs = InlandBasins.inlandBasinState(st, cx, cz);
            double seaAnchor = ibs.kind() != INLAND_NONE ? ibs.eqLevel() : SEA;
            return store(st, new HCell(-1, 0, seaAnchor, false, false, false), cx, cz);
        }
        // 0069 B′：**湖的存在性是纯地形函数**——填充面 fillLevel > 自身高度即湖格。
        // 不再靠"谁先泛洪到"（那会让同一格在两种生成顺序下被河链或湖泛洪认领）。
        double fill = fillLevel(st, cx, cz);
        if (MacroLakes.isLakeCell(st, cx, cz, h, fill)) {
            HydroState.BasinBalance eb = MacroLakes.lakeBasinBalance(st, cx, cz, fill);
            return store(st, new HCell(-2, 0, eb.dry() ? fill : eb.eqLevel(), false, true, eb.dry()), cx, cz);
        }
        int dir = d8(st, cx, cz, h);
        if (dir < 0) return store(st, new HCell(-2, 0, h, false, true, true), cx, cz);   // 兜底（理论到不了）
        // 0069：**链式求解**——沿 D8 收集整条未解链，走到锚点（已解格/海/湖），再从最下游倒推逐格定水位。
        // 链上每格只用**它的直接下游** → 结果只由地形决定，与查询顺序无关。
        var chain = new java.util.ArrayList<long[]>();   // {x, z, dir, qBits}
        int x = cx, z = cz;
        double anchor;
        int guard = 0;
        double[] qrOut = new double[1];
        while (true) {
            HCell s = st.cells.get(HydroState.key(x, z));
            if (s != null) {
                if (chain.isEmpty()) return s;
                anchor = downLevelOf(s);
                break;
            }
            double hh = InlandBasins.height(st, x, z);
            if (hh < SEA) {
                InlandBasins.InlandBasinState ibs = InlandBasins.inlandBasinState(st, x, z);
                double seaAnchor = ibs.kind() != INLAND_NONE ? ibs.eqLevel() : SEA;
                if (chain.isEmpty()) return store(st, new HCell(-1, 0, seaAnchor, false, false, false), x, z);
                anchor = seaAnchor;
                break;
            }
            double fl = fillLevel(st, x, z);
            if (MacroLakes.isLakeCell(st, x, z, hh, fl)) {   // 下游是湖（纯函数判定，不依赖是否已入库）
                HydroState.BasinBalance eb = MacroLakes.lakeBasinBalance(st, x, z, fl);
                double lv = eb.dry() ? fl : eb.eqLevel();
                HCell lc = store(st, new HCell(-2, 0, lv, false, true, eb.dry()), x, z);
                if (chain.isEmpty()) return lc;
                anchor = lv;
                break;
            }
            int dd = d8(st, x, z, hh);
            if (dd < 0) {
                if (chain.isEmpty()) return store(st, new HCell(-2, 0, hh, false, true, true), x, z);
                anchor = hh;
                break;
            }
            // 0132 非河格水位恒 NaN（不用 downLevel），当场入库并切断下游河链——不再为边坡非河小格追到海口解整条干流
            HCell nr = solveNonRiverOrNull(st, x, z, dd, hh, qrOut);
            if (nr != null) {
                if (chain.isEmpty()) return nr;
                anchor = Double.NaN;
                break;
            }
            chain.add(new long[]{x, z, dd, Double.doubleToRawLongBits(qrOut[0])});
            x += NEIGHBORS[dd][0];
            z += NEIGHBORS[dd][1];
            if (++guard > CHAIN_MAX) { anchor = SEA; break; }   // 防环/极平地形兜底
        }
        HCell root = null;
        for (int i = chain.size() - 1; i >= 0; i--) {
            long[] e = chain.get(i);
            HCell solved = solveRiver(st, (int) e[0], (int) e[1], (int) e[2], Double.longBitsToDouble(e[3]), anchor);
            if (i == 0) root = solved;
            anchor = downLevelOf(solved);
        }
        return root;
    }

    /** 0080i 路由面：填充面 + 泛洪序 ε（priority-flood+ε，Barnes 2014）。非洼地格 = 粗格高；洼内格的 ε 随"到溢流口的步数"递增，
     *  所以在路由面上最陡下降总能走出洼地。 */
    static double route(State st, int cx, int cz) {
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA || drainsRaw(st, cx, cz)) return h;   // 海格与自由排水格不入 TileState 表，防长距探索无界泄漏
        HydroState.TileState ts = ensureTile(st, Math.floorDiv(cx, TILE), Math.floorDiv(cz, TILE));
        Double r = ts.route.get(HydroState.key(cx, cz));
        return r == null ? h : r;
    }

    static double fillLevel(State st, int cx, int cz) {
        double h0 = InlandBasins.height(st, cx, cz);
        if (h0 < SEA) return SEA;
        if (drainsRaw(st, cx, cz)) return h0;
        long k0 = HydroState.key(cx, cz);
        HydroState.TileState ts = st.tiles;
        Double v = ts.fill.get(k0);
        if (v != null) return v;
        ts = ensureTile(st, Math.floorDiv(cx, TILE), Math.floorDiv(cz, TILE));
        Double f = ts.fill.get(k0);
        return f == null ? h0 : f;
    }

    /** 原始 D8 最陡下降链能否严格下降到海（纯地形函数；整条链同一结论，一并登记）。 */
    static boolean drainsRaw(State st, int cx, int cz) {
        Boolean b = st.fast.get(HydroState.key(cx, cz));
        if (b != null) return b;
        if (InlandBasins.height(st, cx, cz) < SEA) return true;
        var path = new java.util.ArrayList<Long>();
        int x = cx, z = cz;
        boolean ok = false;
        for (int s = 0; s < CHAIN_MAX; s++) {
            double hh = InlandBasins.height(st, x, z);
            if (hh < SEA) { ok = true; break; }
            Boolean known = st.fast.get(HydroState.key(x, z));
            if (known != null) { ok = known; break; }
            path.add(HydroState.key(x, z));
            int d = d8Raw(st, x, z, hh);
            if (d < 0) break;   // 进坑
            x += NEIGHBORS[d][0];
            z += NEIGHBORS[d][1];
        }
        if (st.fast.size() > CACHE_MAX) st.fast.clear();
        for (long k : path) st.fast.putIfAbsent(k, ok);
        return ok;
    }

    static final class TileFloodResult {
        final boolean truncated;
        final long[] keys;
        final double[] fills;
        final double[] routes;
        final boolean[] isBasin;
        final double[] basinDepth;
        final int[] basinSize;
        final long[] basinLow;
        TileFloodResult(boolean truncated, boolean capture) {
            this.truncated = truncated;
            if (capture) {
                int len = TILE * TILE;
                this.keys = new long[len];
                this.fills = new double[len];
                this.routes = new double[len];
                this.isBasin = new boolean[len];
                this.basinDepth = new double[len];
                this.basinSize = new int[len];
                this.basinLow = new long[len];
            } else {
                this.keys = null;
                this.fills = null;
                this.routes = null;
                this.isBasin = null;
                this.basinDepth = null;
                this.basinSize = null;
                this.basinLow = null;
            }
        }
    }

    /** 0069 A：区块求解——**截断检测 + 加倍重算 + 仅终稿提交**。
     *  泛洪后若发现"水下格碰到最外圈"，说明有湖盆被区域边界截断（真实溢流鞍点在外面），
     *  结果不可信 → halo 加倍重算，直到盆完整落在内部（或到上限 128 兜底），仅将最终结果原子提交全局表。 */
    static HydroState.TileState computeTile(State st, int tx, int tz) {
        long tk = HashKeys.of(tx, tz);
        HydroState.TileState cur0 = st.tiles;
        if (cur0.tiles.containsKey(tk)) return cur0;
        CompletableFuture<HydroState.TileState> existing = st.tileInFlight.get(tk);
        if (existing != null) return existing.join();
        CompletableFuture<HydroState.TileState> mine = new CompletableFuture<>();
        existing = st.tileInFlight.putIfAbsent(tk, mine);
        if (existing != null) return existing.join();
        try {
            HydroState.TileState cur1 = st.tiles;
            if (cur1.tiles.containsKey(tk)) {
                mine.complete(cur1);
                return cur1;
            }
            int halo = HALO;
            TileFloodResult res;
            while (true) {
                res = floodTile(st, tx, tz, halo);
                if (!res.truncated || halo >= HALO_MAX) break;
                halo *= 2;
            }
            HydroState.TileState committed;
            synchronized (st.tileCommitLock) {
                HydroState.TileState cur = st.tiles;
                if (cur.tiles.containsKey(tk)) {
                    committed = cur;
                } else {
                    boolean replace = cur.tiles.size() > 3_000;
                    HydroState.TileState ts = replace ? new HydroState.TileState() : cur;
                    for (int i = 0; i < res.keys.length; i++) {
                        if (res.isBasin[i]) {
                            ts.basinInfo.put(res.keys[i], new HydroState.BasinInfo(res.basinDepth[i], res.basinSize[i], res.basinLow[i]));
                        }
                    }
                    for (int i = 0; i < res.keys.length; i++) {
                        ts.route.put(res.keys[i], res.routes[i]);
                    }
                    for (int i = 0; i < res.keys.length; i++) {
                        ts.fill.put(res.keys[i], res.fills[i]);
                    }
                    ts.tiles.put(tk, 1.0);
                    if (replace) st.tiles = ts;
                    committed = ts;
                }
            }
            mine.complete(committed);
            return committed;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            st.tileInFlight.remove(tk, mine);
        }
    }

    /** 按给定 halo 在局部变量中泛洪本区块（不写全局表）；truncated=true 表示有水下格碰到外圈。 */
    static TileFloodResult floodTile(State st, int tx, int tz, int halo) {
        int x0 = tx * TILE - halo, x1 = (tx + 1) * TILE + halo;
        int z0 = tz * TILE - halo, z1 = (tz + 1) * TILE + halo;
        int w = x1 - x0, gh = z1 - z0, n = w * gh;
        double[] hGrid = new double[n];
        double[] fill = new double[n];
        double[] rte = new double[n];
        boolean[] fromEdge = new boolean[n];
        boolean[] done = new boolean[n];
        int[] hIdx = new int[n];
        double[] hVal = new double[n];
        int hSz = 0;
        for (int z = z0; z < z1; z++) {
            int row = (z - z0) * w;
            boolean zEdge = z == z0 || z == z1 - 1;
            for (int x = x0; x < x1; x++) {
                int idx = row + (x - x0);
                double h = InlandBasins.height(st, x, z);
                hGrid[idx] = h;
                if (!(zEdge || x == x0 || x == x1 - 1) && h >= SEA) continue;
                done[idx] = true;
                fill[idx] = h;
                rte[idx] = h;
                int p = hSz++;
                while (p > 0) {
                    int par = (p - 1) >>> 1;
                    if (hVal[par] <= h) break;
                    hIdx[p] = hIdx[par];
                    hVal[p] = hVal[par];
                    p = par;
                }
                hIdx[p] = idx;
                hVal[p] = h;
                if (h >= SEA) fromEdge[idx] = true;
            }
        }
        while (hSz > 0) {
            int idx = hIdx[0];
            double rv = hVal[0];
            int last = --hSz;
            if (last > 0) {
                int kIdx = hIdx[last];
                double kVal = hVal[last];
                int p = 0, half = last >>> 1;
                while (p < half) {
                    int ch = (p << 1) + 1;
                    if (ch + 1 < last && hVal[ch + 1] < hVal[ch]) ch++;
                    if (kVal <= hVal[ch]) break;
                    hIdx[p] = hIdx[ch];
                    hVal[p] = hVal[ch];
                    p = ch;
                }
                hIdx[p] = kIdx;
                hVal[p] = kVal;
            }
            int x = x0 + idx % w, z = z0 + idx / w;
            double lv = fill[idx];
            boolean fe = fromEdge[idx];
            for (int d = 0; d < 8; d++) {
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                if (nx < x0 || nx >= x1 || nz < z0 || nz >= z1) continue;
                int nidx = (nz - z0) * w + (nx - x0);
                if (done[nidx]) continue;
                done[nidx] = true;
                double nh = hGrid[nidx];
                double nl = Math.max(lv, nh);
                double nr = nh > rv ? nh : rv + ROUTE_EPS;
                fill[nidx] = nl;
                rte[nidx] = nr;
                if (fe) fromEdge[nidx] = true;
                int p = hSz++;
                while (p > 0) {
                    int par = (p - 1) >>> 1;
                    if (hVal[par] <= nr) break;
                    hIdx[p] = hIdx[par];
                    hVal[p] = hVal[par];
                    p = par;
                }
                hIdx[p] = nidx;
                hVal[p] = nr;
            }
        }
        boolean truncated = false;
        for (int z = tz * TILE; z < (tz + 1) * TILE && !truncated; z++) {
            int row = (z - z0) * w;
            for (int x = tx * TILE; x < (tx + 1) * TILE; x++) {
                int idx = row + (x - x0);
                if (fill[idx] > hGrid[idx] + 1e-9 && fromEdge[idx]) {
                    truncated = true;
                    break;
                }
            }
        }
        if (truncated && halo < HALO_MAX) return new TileFloodResult(true, false);

        TileFloodResult res = new TileFloodResult(truncated, true);
        int tx0 = tx * TILE, tz0 = tz * TILE;
        for (int z = tz0; z < tz0 + TILE; z++) {
            int row = (z - z0) * w;
            int tRow = (z - tz0) * TILE;
            for (int x = tx0; x < tx0 + TILE; x++) {
                int idx = row + (x - x0);
                int ti = tRow + (x - tx0);
                res.keys[ti] = HydroState.key(x, z);
                res.fills[ti] = fill[idx];
                res.routes[ti] = rte[idx];
            }
        }
        boolean[] seenB = new boolean[n];
        int[] que = new int[n], comp = new int[n];
        for (int z = tz0; z < tz0 + TILE; z++) {
            int row = (z - z0) * w;
            for (int x = tx0; x < tx0 + TILE; x++) {
                int idx0 = row + (x - x0);
                double f0 = fill[idx0];
                if (seenB[idx0] || f0 <= hGrid[idx0] + 1e-9) continue;
                int qh = 0, qt = 0, cs = 0;
                que[qt++] = idx0;
                seenB[idx0] = true;
                double maxD = 0;
                long lowKey = HydroState.rawKey(x, z);
                while (qh < qt) {
                    int cidx = que[qh++];
                    comp[cs++] = cidx;
                    int ex = x0 + cidx % w, ez = z0 + cidx / w;
                    double dd = fill[cidx] - hGrid[cidx];
                    long rk = HydroState.rawKey(ex, ez);
                    if (dd > maxD + 1e-12 || (Math.abs(dd - maxD) <= 1e-12 && rk < lowKey)) lowKey = rk;
                    maxD = Math.max(maxD, dd);
                    for (int d = 0; d < 8; d++) {
                        int nx = ex + NEIGHBORS[d][0], nz = ez + NEIGHBORS[d][1];
                        if (nx < x0 || nx >= x1 || nz < z0 || nz >= z1) continue;
                        int nidx = (nz - z0) * w + (nx - x0);
                        if (seenB[nidx] || fill[nidx] <= hGrid[nidx] + 1e-9 || Math.abs(fill[nidx] - f0) > 1e-9) continue;
                        seenB[nidx] = true;
                        que[qt++] = nidx;
                    }
                }
                for (int ci = 0; ci < cs; ci++) {
                    int cidx = comp[ci];
                    int ex = x0 + cidx % w, ez = z0 + cidx / w;
                    if (ex >= tx0 && ex < tx0 + TILE && ez >= tz0 && ez < tz0 + TILE) {
                        int ti = (ez - tz0) * TILE + (ex - tx0);
                        res.isBasin[ti] = true;
                        res.basinDepth[ti] = maxD;
                        res.basinSize[ti] = cs;
                        res.basinLow[ti] = lowKey;
                    }
                }
            }
        }
        return res;
    }

    /** 沿程非线性失水（P3/D6）：以物理 Fu–Budyko 干燥度 Φ = PET/P（UNEP 半干旱/干旱/极端干旱分级）与开阔水面净蒸发亏缺 max(0, PAN_EVAP_K·PET − P) 驱动渗漏与蒸发，兼顾岩性渗透率与喀斯特渗失。 */
    static double cellChannelLoss(State st, int cx, int cz, double qIn, double pClim, double pMm, double petMm, double temp, boolean hasOpenWater) {
        if (qIn <= 1e-9) return 0.0;
        double phi = petMm / Math.max(15.0, pMm);
        double defW = HydroState.sstep01((phi - 1.10) / 1.90);
        double aridW = Math.max(HydroState.sstep01((0.28 - pClim) / 0.22), 0.72 * defW);
        if (defW <= 1e-4 && aridW <= 1e-4 && pClim >= 0.35) return 0.0;
        double eNetQ = Math.max(0.0, MacroClimate.PAN_EVAP_K * petMm - pMm) / MacroClimate.HYDRO_MM_UNIT;
        double perm = 0.5;
        double karstLeak = 0.0;
        if (qIn > 0.25) {
            double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
            double[] tg = MacroTerrain.geology(ccx, ccz);
            double[] gq = com.wegener.terrain.Geology.fromGeology(tg, pClim, temp);
            double gCarb = gq[com.wegener.terrain.Geology.CARBONATE];
            perm = Math.max(0.0, Math.min(1.0,
                0.45 * gq[com.wegener.terrain.Geology.SOFT] + 0.35 * tg[2]
                + 0.45 * gCarb + 0.15 * (1.0 - gq[com.wegener.terrain.Geology.BASEMENT])));
            karstLeak = 0.015 * Math.max(0.0, gCarb) * (1.0 - HydroState.sstep01((pClim - 0.25) / 0.30));
        }
        double hyperArid = Math.max(HydroState.sstep01((0.14 - pClim) / 0.10), HydroState.sstep01((phi - 8.0) / 12.0));
        double unfrozenW = HydroState.sstep01((temp - 4.0) / 6.0);
        double warmW = HydroState.sstep01((temp - 10.0) / 10.0);
        double hotDesertW = HydroState.sstep01((temp - 15.0) / 4.0);
        double openWater = hasOpenWater ? 1.0 : HydroState.sstep01((qIn - 2.8) / 3.2);
        // 物理蒸发/渗漏有效湿周按水文基准标定尺度 (1.2 + 2.95·q^0.48) 计算，与方块视觉河宽展宽解耦以守恒宏观流域水量平衡
        double wetPerim = 2.0 * planformHalfWidth(qIn);
        double seep = qIn * (0.036 * defW * (0.35 + 0.65 * perm) + karstLeak)
                    + 0.13 * hyperArid * unfrozenW * (perm * perm) * openWater * wetPerim;
        double evap = eNetQ * (0.024 * defW * (0.45 + 0.55 * warmW) + 0.072 * hyperArid * hotDesertW) * openWater * wetPerim;
        return Math.min(qIn, seep + evap);
    }

    /** 宏观水文路由与平面曲折骨架参考半宽（与河槽断面视觉展宽解耦，确保全图河网中心线与水平衡不漂移）。 */
    static double planformHalfWidth(double q) {
        return 1.2 + 2.95 * Math.pow(Math.max(0.0, q), Discharge.HWE);
    }

    static double riverNeed(int cx, int cz, double pClim, double phi, double tCell) {
        if (pClim >= 0.30 || phi <= 1.25) return STREAM_Q;
        double aridLin = Math.max(0.0, 0.30 - pClim) / 0.30;
        double aridDef = Math.pow(aridLin, 1.35);
        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
        double latDeg = MacroClimate.geoLatitudeDeg(ccz);
        double rawH = MacroTerrain.heightMacro(ccx, ccz);
        double highlandW = HydroState.sstep01((rawH - 125.0) / 30.0);
        if (highlandW <= 0.0 && pClim < 0.13) {
            return STREAM_Q + ARID_RIVER_EXTRA * aridDef;
        }
        double coldLowEvap = (highlandW > 0.0 && pClim > 0.11)
            ? 0.94 * highlandW * (1.0 - HydroState.sstep01((tCell - 4.0) / 6.0)) * HydroState.sstep01((pClim - 0.11) / 0.07)
            : 0.0;
        double coolSteppe = 0.0;
        double coldZone = Math.max(highlandW, HydroState.sstep01((latDeg - 28.0) / 6.0));
        if (pClim >= 0.13 && pClim < 0.30 && coldZone > 0.0) {
            double coolW = 1.0 - HydroState.sstep01((tCell - 12.0) / 5.5);
            double pGate = HydroState.sstep01((pClim - 0.13) / 0.05);
            coolSteppe = 0.62 * coldZone * coolW * pGate;
        }
        double evapKeep = 1.0 - Math.max(coldLowEvap, coolSteppe);
        return STREAM_Q + ARID_RIVER_EXTRA * evapKeep * aridDef;
    }

    /**
     * 局地流域平均单格径流倍率（温带湿润基准 2.2 处为 1.0）：
     * 采用河口与直接入流格的算术均值（消除单格极端迎风峰对多支流汇聚流域的过压），
     * 并严格保证 1/2/3 格浅短桩（≤2 支流）在任意超湿雨带下 qEff &lt; 15.9 &lt; SHORT_STUB_Q，
     * 同时 ≥4 格三支流汇聚入海口自然达到 qEff ≥ MULTI_BRANCH_MOUTH_Q。
     */
    static double mouthRunoffScale(State st, int mx, int mz) {
        double sumLoc = (cellClimate(st, mx, mz)[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
        int cnt = 1;
        int mask = ChannelNetwork.d8InMask(st, mx, mz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = mx - NEIGHBORS[u][0], uz = mz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, mx, mz)) continue;
            sumLoc += (cellClimate(st, ux, uz)[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
            cnt++;
        }
        double meanLoc = sumLoc / cnt;
        return Math.max(1.0, (meanLoc + 3.1) / 5.3);
    }

    /** 沿岸河口邻域竞争（仅针对 Q < COMPETE_MOUTH_MAX_Q 且流向开阔外海的独立小河口；按 (mx, mz) 缓存且仅查 flow/d8/height/seaEnclosed）。 */
    static boolean isSuppressedMinorMouth(State st, int mx, int mz, double qMouth) {
        if (qMouth / mouthRunoffScale(st, mx, mz) >= COMPETE_MOUTH_MAX_Q) return false;
        long k = HydroState.key(mx, mz);
        Boolean cached = st.minorMouth.get(k);
        if (cached != null) return cached;
        boolean res = computeSuppressedMinorMouth(st, mx, mz, qMouth);
        if (st.minorMouth.size() > CACHE_MAX) st.minorMouth.clear();
        Boolean prev = st.minorMouth.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    static double mouthPriority(State st, int cx, int cz, double q) {
        return q * (0.94 + 0.12 * HydroState.hash01(st.seed ^ 0x4D0C7L, cx, cz));
    }

    static boolean mouthBeats(State st, int ax, int az, double qa, int bx, int bz, double qb) {
        double pa = mouthPriority(st, ax, az, qa);
        double pb = mouthPriority(st, bx, bz, qb);
        if (Math.abs(pa - pb) > 1e-12) return pa > pb;
        return ax != bx ? ax > bx : az > bz;
    }

    static boolean isSuppressPeakOrVolcano(double ccx, double ccz, double h) {
        return MacroTerrain.heightMacro(ccx, ccz) > h + MTN_SUPPRESS
            || MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78);
    }

    static boolean passesBasicCoastalMouthGate(State st, int mx, int mz, double qMouth) {
        double[] mqs = flowPair(st, mx, mz);
        if (mqs.length > 2 && mqs[2] < 0.5) return false;
        double mh = InlandBasins.height(st, mx, mz);
        double ccx = HydroState.cellCenter(mx), ccz = HydroState.cellCenter(mz);
        if (MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78)) {
            return false;
        }
        double qEff = qMouth / mouthRunoffScale(st, mx, mz);
        boolean steepHighland = mh >= STEEP_HIGHLAND_MOUTH_H;
        boolean steepMountainStream = (steepHighland && qMouth >= 6.0
            && maxUpstreamRiverDepth(st, mx, mz, 1) >= 1) || mh >= 265.0;
        if (steepMountainStream || isConvergingMultiBranchMouth(st, mx, mz, qMouth)) return true;
        if (qEff < SHORT_STUB_Q && maxUpstreamRiverDepth(st, mx, mz, 2) < 2) return false;
        if (qEff < SHORT_COAST_Q && maxUpstreamRiverDepth(st, mx, mz, 3) < 3) return false;
        return true;
    }

    static boolean computeSuppressedMinorMouth(State st, int mx, int mz, double qMouth) {
        int mDir = d8(st, mx, mz, InlandBasins.height(st, mx, mz));
        if (mDir < 0 || mDir > 7) return false;
        int mnX = mx + NEIGHBORS[mDir][0], mnZ = mz + NEIGHBORS[mDir][1];
        if (InlandBasins.isRawAtLeastSea(st, mnX, mnZ) || InlandBasins.isRawEnclosed(st, mnX, mnZ)) return false;

        int land3x3 = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (InlandBasins.height(st, mx + dx, mz + dz) >= SEA) land3x3++;
            }
        }
        boolean smallIsland = land3x3 <= 5;
        for (int oz = -2; oz <= 2; oz++) {
            for (int ox = -2; ox <= 2; ox++) {
                if (ox == 0 && oz == 0) continue;
                if (ox * ox + oz * oz > 5) continue; // 欧氏距 ≤ √5 ≈ 2.24 粗格 (~1.15 km 格心间距)
                int cx = mx + ox, cz = mz + oz;
                double ch = InlandBasins.height(st, cx, cz);
                if (ch < SEA) continue;
                int cDir = d8(st, cx, cz, ch);
                if (cDir < 0 || cDir > 7) continue;
                int cnx = cx + NEIGHBORS[cDir][0], cnz = cz + NEIGHBORS[cDir][1];
                if (InlandBasins.isRawAtLeastSea(st, cnx, cnz) || InlandBasins.isRawEnclosed(st, cnx, cnz)) continue;
                double qOther = flow(st, cx, cz);
                double qOtherEff = qOther / mouthRunoffScale(st, cx, cz);
                double needOther = smallIsland ? 4.2 : SHORT_COAST_Q;
                if (qOtherEff < needOther) continue;
                if (!passesBasicCoastalMouthGate(st, cx, cz, qOther)) continue;
                if (!mouthBeats(st, cx, cz, qOther, mx, mz, qMouth)) continue;
                // 仅当真正胜出的邻河口自身确实存活时才抑制本格（最大独立集，杜绝死邻格多米诺级联清河）
                boolean otherCompetes = ch < STEEP_HIGHLAND_MOUTH_H
                    || (ch < 265.0 && qOtherEff < SHORT_STUB_Q && maxUpstreamRiverDepth(st, cx, cz, 2) < 2);
                if (qOtherEff < COMPETE_MOUTH_MAX_Q && otherCompetes) {
                    double pOther = runoffP(st, cx, cz);
                    int limOther = (qOtherEff < 15.0 && pOther < 0.55) ? 4 : 3;
                    if (maxUpstreamRiverDepth(st, cx, cz, limOther) < limOther
                            && isSuppressedMinorMouth(st, cx, cz, qOther)) {
                        continue;
                    }
                }
                return true;
            }
        }
        return false;
    }

    /** 0132 先判是否成河：若不成河（干床 / 喀斯特地下伏流 / 非河），水位不依赖下游，直接入库并返回（切断向下游追链）；若成河返回 null 并写出流量到 qrOut[0]。 */
    static HCell solveNonRiverOrNull(State st, int cx, int cz, int dir, double h, double[] qrOut) {
        double[] fqs = flowPair(st, cx, cz);
        double q = fqs[0];
        double qFlash = fqs.length > 4 ? fqs[4] : 0.0;
        double qWash = Math.max(q, qFlash);
        boolean perennial = fqs.length > 2 && fqs[2] > 0.5;
        boolean karstSub = fqs.length > 3 && fqs[3] > 0.5;
        if (karstSub) {
            return store(st, new HCell(dir, q, Double.NaN, false, false, false, false, false, true), cx, cz);
        }
        MarshCell mcTerm = KarstAndMarshHost.marshCellAt(st, cx, cz);
        if (mcTerm != null && mcTerm.mode() == MARSH_TERMINAL) {
            return store(st, new HCell(dir, 0.0, Double.NaN, false, false, false, isOutletNeighbor(st, cx, cz), false), cx, cz);
        }
        double[] cc = cellClimate(st, cx, cz);
        double pClim = cc[0];
        double phi = cc[4] / Math.max(15.0, cc[3]);
        boolean aridWashZone = pClim < WASH_ARID || phi >= 1.55;
        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
        double rawH = MacroTerrain.heightMacro(ccx, ccz);
        boolean activeVolcCone = MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78);
        boolean ridgePeak = rawH > h + MTN_SUPPRESS;
        boolean peak = ridgePeak || activeVolcCone;
        boolean river = perennial;
        boolean suppressedShortStub = false;
        if (river && (q < COMPETE_MOUTH_MAX_Q || (q / mouthRunoffScale(st, cx, cz)) < COMPETE_MOUTH_MAX_Q || maxUpstreamRiverDepth(st, cx, cz, 2) < 2)) {
            int x = cx, z = cz, d = dir;
            int entryX = cx, entryZ = cz;
            for (int steps = 0; steps < 5 && d >= 0 && d <= 7; steps++) {
                int nx = x + NEIGHBORS[d][0], nz = z + NEIGHBORS[d][1];
                double nh = InlandBasins.height(st, nx, nz);
                if (nh < SEA) {
                    double qMouth = (steps == 0) ? q : flow(st, x, z);
                    double mScale = mouthRunoffScale(st, x, z);
                    double qEffMouth = qMouth / mScale;
                    boolean openOceanMouth = !InlandBasins.isRawAtLeastSea(st, nx, nz) && !InlandBasins.isRawEnclosed(st, nx, nz);
                    double mouthH = (x == cx && z == cz) ? h : InlandBasins.height(st, x, z);
                    boolean steepHighlandMouth = mouthH >= STEEP_HIGHLAND_MOUTH_H;
                    boolean steepMountainStream = (steepHighlandMouth && qMouth >= 6.0
                        && maxUpstreamRiverDepth(st, x, z, 1) >= 1) || mouthH >= 265.0;
                    if (!steepMountainStream && !isConvergingMultiBranchMouth(st, x, z, qMouth)) {
                        if (qEffMouth < SHORT_STUB_Q && maxUpstreamRiverDepth(st, x, z, 2) < 2) {
                            river = false;
                            suppressedShortStub = true;
                        } else if (qEffMouth < SHORT_COAST_Q && maxUpstreamRiverDepth(st, x, z, 3) < 3) {
                            river = false;
                            suppressedShortStub = true;
                        }
                    }
                    boolean canCompeteMouth = !steepHighlandMouth
                        || (mouthH < 265.0 && qEffMouth < SHORT_STUB_Q && maxUpstreamRiverDepth(st, x, z, 2) < 2);
                    if (river && canCompeteMouth && openOceanMouth && qEffMouth < COMPETE_MOUTH_MAX_Q
                            && isSuppressedMinorMouth(st, x, z, qMouth)) {
                        double pMouth = (x == cx && z == cz) ? cc[1] : runoffP(st, x, z);
                        int lim = (qEffMouth < 15.0 && pMouth < 0.55) ? 4 : 3;
                        if (maxUpstreamRiverDepth(st, x, z, lim) < lim) {
                            river = false;
                            suppressedShortStub = true;
                        }
                    }
                    // 抑制入海口粗格 (x, z) 内直接交汇的近岸非主干短支（仅 1..2 粗格且流量 < MOUTH_TRIB_MIN_Q），保持单一干流入海
                    if (river && !steepMountainStream && (steps == 1 || steps == 2)
                            && (q / mouthRunoffScale(st, cx, cz)) < MOUTH_TRIB_MIN_Q
                            && isSecondaryShortMouthTributary(st, entryX, entryZ, x, z)) {
                        river = false;
                        suppressedShortStub = true;
                    }
                    break;
                }
                if (!drainsRaw(st, nx, nz) && MacroLakes.isLakeCell(st, nx, nz, nh, fillLevel(st, nx, nz))) break;   // 入湖
                MarshCell mcDn = KarstAndMarshHost.marshCellAt(nx, nz);
                if (mcDn != null && mcDn.mode() == MARSH_TERMINAL && maxUpstreamRiverDepth(st, cx, cz, 2) >= 2) {
                    break;   // 真正流入终端大泽盆地的外源长河不被误判为近海短桩
                }
                double[] nqs = flowPair(st, nx, nz);
                if ((nqs.length > 3 && nqs[3] > 0.5)
                        || ((nqs.length <= 2 || nqs[2] <= 0.5) && maxUpstreamRiverDepth(st, cx, cz, 2) >= 2)) {
                    break;   // 已潜入喀斯特暗河，或外源长河（上游 ≥2 格）在内陆耗干入干河床，不再穿透干床误按近海短桩截杀
                }
                if (steps == 1) { entryX = x; entryZ = z; }
                else if (steps >= 2) { entryX = Integer.MIN_VALUE; entryZ = Integer.MIN_VALUE; }
                x = nx; z = nz;
                d = d8(st, x, z, nh);
            }
        }
        // 0064 / Wave 3B 干河床：霍顿超渗暴雨洪峰 qWash >= WASH_Q（或外源常流失水退化）在干旱格刻床不注常流水
        boolean wash = !river && !peak && dir >= 0 && qWash >= WASH_Q && aridWashZone;
        if (suppressedShortStub && !river && !wash && !peak && dir >= 0 && qWash >= WASH_Q && hasWashInflow(st, cx, cz)) {
            wash = true;
        }
        if (!suppressedShortStub && !river && !wash && dir >= 0 && dir <= 7 && hasRiverInflow(st, cx, cz)) {
            if (activeVolcCone || aridWashZone || qWash >= WASH_Q) {
                wash = true;
            }
        }
        if (river) {
            qrOut[0] = q;
            return null;
        }
        return store(st, new HCell(dir, wash ? qWash : q, Double.NaN, false, false, false, isOutletNeighbor(st, cx, cz), wash), cx, cz);
    }

    /** 0069：河格求解（下游水位已知）——复用已算好的 q 计算河道水位与 outlet 标并入库。 */
    static HCell solveRiver(State st, int cx, int cz, int dir, double q, double downLevel) {
        double h = InlandBasins.height(st, cx, cz);
        boolean hasDown = Double.isFinite(downLevel);
        double downCap = hasDown ? downLevel : h;   // 0066：互递归闩的 +∞ 不并入
        double baseFloor = hasDown ? Math.min(SEA, downLevel) : SEA;
        double level = Math.min(h, downCap + MAX_DROP);
        // 0063f / 阶段3B 岩性耦合下切：软岩沉积比硬结晶基底更易深切（√Q 比例）
        double rockH = ChannelNetwork.rockHardnessAt(HydroState.cellCenter(cx), HydroState.cellCenter(cz));
        double incision = INCISE_PER_Q * (1.22 - 0.52 * rockH) * Math.sqrt(Math.max(0, q));
        level = Math.max(baseFloor, level - incision);
        // 0080k / Wave 4E (Branch 9) 河岸：水位 ≤ 本格河道沿线（大河含两侧断面）细地形最低处 − 岸高
        level = Math.min(level, channelFloor(st, cx, cz, dir, q) - bankHeight(cx, cz, q));
        // Wave 4D 排干/穿流洼地出口几何自洽下切（先成峡谷）：若上游存在物理判干/非湖洼地且其底床低于本格，
        // 出口鞍部必须切穿至洼底以下直至接入下游低地，从数学上根绝“逻辑已排干、河面却悬空在盆底上方数十格并整段干涸”
        double breachCap = breachedUpstreamFloor(st, cx, cz, h, dir, q);
        if (breachCap < level) {
            level = breachCap;
        }
        level = Math.max(baseFloor, level);
        // 0063g 汇口顶托：水位不得低于受水水面（→ 沿程单调不升）
        if (hasDown) level = Math.max(level, downLevel);
        return store(st, new HCell(dir, q, level, true, false, false, isOutletNeighbor(st, cx, cz), false), cx, cz);
    }

    /**
     * 排干/穿流非湖洼地的上游最低底床传递（严格基于无环 D8 + 纯地形/湖泊缓存，100% P6 序无关、P8 记忆化 O(1)）：
     * 仅当上游存在真实闭洼格（{@code !drainsRaw && uFill > uh + 1.0}）且非湖格/非湖溢出口时，
     * 向下游鞍部与出口坡传递其洼底河床高程 {@code uh - bankHeight}，一旦下游本格自然底床 {@code localFloor <= res} 即归还 {@code +∞} 终止传递。
     */
    static double breachedUpstreamFloor(State st, int cx, int cz, double h, int dir, double q) {
        long k = HydroState.key(cx, cz);
        Double cached = st.breachedFloor.get(k);
        if (cached != null) return cached;
        java.util.HashSet<Long> active = HydroState.ACTIVE_BREACH.get();
        if (!active.add(k)) return Double.POSITIVE_INFINITY;
        try {
            double localFloor = Math.max(SEA, h - bankHeight(cx, cz, q));
            double res = Double.POSITIVE_INFINITY;
            int mask = ChannelNetwork.d8InMask(st, cx, cz);
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                if (!flowsInto(st, ux, uz, cx, cz)) continue;
                double uq = flow(st, ux, uz);
                if (uq < SUSTAIN_Q * 0.8) continue;
                double uh = InlandBasins.height(st, ux, uz);
                if (uh < SEA) continue;
                boolean uFast = drainsRaw(st, ux, uz);
                double uFill = uFast ? uh : fillLevel(st, ux, uz);
                if (!uFast && uFill > uh + 1e-9 && MacroLakes.isLakeCell(st, ux, uz, uh, uFill)) {
                    // Wave 4E: 外流湖下切溢流口后，出口河道与下游鞍部水位不得高于湖面 eqLevel（根绝出湖河爬坡）
                    if (MacroLakes.isExorheicWetLakeCell(st, ux, uz)) {
                        double uLakeLv = MacroLakes.lakeLevelOf(st, ux, uz);
                        if (Double.isFinite(uLakeLv)) {
                            double uCap = Math.max(SEA, uLakeLv - 0.15);
                            if (uCap < res) res = uCap;
                        }
                    }
                    continue;
                }
                boolean uDepression = !uFast && uFill >= uh + LAKE_MIN_DEPTH;
                // Wave 4E (Branch 4): 活跃封闭内流湖盆干露坡面已改道入湖，严禁再穿破封闭盆壁
                if (uDepression && isEndoBasinSlopeCell(st, ux, uz)) continue;
                if (uDepression && !isOutletNeighbor(st, ux, uz)) {
                    double fineCenter = HydroState.preHydroHeight(HydroState.cellCenter(ux), HydroState.cellCenter(uz));
                    double uFloor = Math.max(SEA, Math.min(uh, fineCenter) - 0.25);
                    if (uFloor < res) res = uFloor;
                }
                double uProp = breachedUpstreamFloor(st, ux, uz, uh, u, uq);
                if (Double.isFinite(uProp)) {
                    double stepped = Math.max(SEA, uProp - 0.35);
                    if (stepped < res) res = stepped;
                }
            }
            double out;
            if (!Double.isFinite(res)) {
                out = Double.POSITIVE_INFINITY;
            } else {
                double stopFloor = (dir >= 0 && dir <= 7)
                    ? Math.max(localFloor, channelFloor(st, cx, cz, dir, q) - bankHeight(cx, cz, q))
                    : localFloor;
                out = (res < stopFloor) ? res : Double.POSITIVE_INFINITY;
            }
            if (st.breachedFloor.size() > CACHE_MAX) st.breachedFloor.clear();
            st.breachedFloor.putIfAbsent(k, out);
            return out;
        } finally {
            active.remove(k);
        }
    }

    static boolean isOutletNeighbor(State st, int cx, int cz) {
        return MacroLakes.findSpillingLakeNeighbor(st, cx, cz) >= 0;
    }

    /** 岸高（水面低于沿线细地形最低处）：平原保留 0.80 基础浅嵌、山区最高 1.0 倍。 */
    static double bankHeight(int cx, int cz, double q) {
        double relief = 0.80 + 0.20 * (1.0 - MeanderEngine.lowland(HydroState.cellCenter(cx), HydroState.cellCenter(cz)));
        return (BANK0 + BANK_Q * Math.sqrt(Math.max(0, q))) * relief;
    }

    /**
     * 0080k：本格格心附近河道沿线（格心 → 下游段中点、格心 → 各入流段中点方向各走 FLOOR_REACH；扭曲空间里的直线段，
     * 反解到真实坐标）细地形的最低处。
     * 河段几何是这几个点之间的二次贝塞尔（控制点 = 格心），直线段足够近似。入流只取流量够成溪的邻格。
     */
    static double channelFloor(State st, int cx, int cz, int dir) {
        return channelFloor(st, cx, cz, dir, 0.0);
    }

    static double channelFloor(State st, int cx, int cz, int dir, double q) {
        double ccX = HydroState.cellCenter(cx), ccZ = HydroState.cellCenter(cz);
        double latW = q >= 12.0 ? Math.min(24.0, 0.72 * planformHalfWidth(q)) : 0.0;
        double m = floorAlong(st, ccX, ccZ, 0.5 * (ccX + HydroState.cellCenter(cx + NEIGHBORS[dir][0])), 0.5 * (ccZ + HydroState.cellCenter(cz + NEIGHBORS[dir][1])), latW);
        int mask = ChannelNetwork.d8InMask(st, cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz) || flow(st, ux, uz) < STREAM_Q * 0.8) continue;
            m = Math.min(m, segFloor(st, ux, uz, u));   // 上游格心 → 本格心整条连线：其间的洼由本格（下游）切穿
        }
        return m;
    }

    /**
     * 0080k：格 (cx,cz) 心 → 下游格心整条连线上细地形的最低处（按格缓存）。
     * 格水位只定在格心，段中点原取两格水位平均——两格心之间的洼看不见，下游格心若在小梁上，"不低于下游"会把上游水位托起来，
     * 悬在洼上（逐列封顶又把它压成贴地，随地形爬升 → 顺流水面上升）。用它约束两处：下游格的水位、段中点的水位。
     */
    static double[] segFloorPair(State st, int cx, int cz, int dir) {
        long k = HydroState.key(cx, cz) * 31 + dir;
        Double vf = st.segf.get(k);
        Double vm = st.segmf.get(k);
        if (vf != null && vm != null) return new double[]{vf, vm};
        double[] pair = floorAlongFullAndMid(st, HydroState.cellCenter(cx), HydroState.cellCenter(cz),
                                             HydroState.cellCenter(cx + NEIGHBORS[dir][0]), HydroState.cellCenter(cz + NEIGHBORS[dir][1]));
        if (st.segf.size() > CACHE_MAX || st.segmf.size() > CACHE_MAX) {
            st.segf.clear();
            st.segmf.clear();
        }
        st.segf.put(k, pair[0]);
        st.segmf.put(k, pair[1]);
        return pair;
    }

    static double segFloor(State st, int cx, int cz, int dir) {
        Double v = st.segf.get(HydroState.key(cx, cz) * 31 + dir);
        return v != null ? v : segFloorPair(st, cx, cz, dir)[0];
    }

    static double segMidFloor(State st, int cx, int cz, int dir) {
        Double v = st.segmf.get(HydroState.key(cx, cz) * 31 + dir);
        return v != null ? v : segFloorPair(st, cx, cz, dir)[1];
    }

    /** 段中点（上游格 u → 下游格）水位：两格水位平均，且不高于沿线最低处 − 岸高；仅近海低缓落差段平滑放宽至前半段最低处，既防近海浅湾过早压死至 63，又不抬升陡崖/峡湾出口诱发悬垂跌水。 */
    static double midLevel(State st, double lvUp, double lvDown, int ux, int uz, int u, double qMid) {
        double avg = 0.5 * (lvUp + lvDown);
        if (Double.isNaN(avg) || u < 0 || u > 7) return avg;
        double floorMin = Math.min(SEA, lvDown);
        double segMin = segFloor(st, ux, uz, u);
        if (lvDown <= SEA + 4.0 && lvUp > lvDown + 4.0) {
            double lowW = 1.0 - HydroState.sstep01(((lvUp - lvDown) - 28.0) / 16.0);
            if (lowW > 0.0) {
                double midF = segMidFloor(st, ux, uz, u);
                if (midF > segMin) {
                    segMin = segMin + (midF - segMin) * lowW;
                }
            }
        }
        return Math.max(lvDown, Math.min(avg, Math.max(floorMin, segMin - bankHeight(ux, uz, qMid))));
    }

    static double[] floorAlongFullAndMid(State st, double ax, double az, double bx, double bz) {
        double dxAB = bx - ax, dzAB = bz - az;
        double lenAB = HydroState.hypotFast(dxAB, dzAB);
        double nnx = lenAB > 1e-6 ? -dzAB / lenAB : 0.0;
        double nnz = lenAB > 1e-6 ? dxAB / lenAB : 1.0;
        double mFull = Double.MAX_VALUE;
        double mMid = Double.MAX_VALUE;
        for (int k = 0; k <= SEG_SAMPLES; k++) {
            double t = (double) k / SEG_SAMPLES;
            double px = ax + dxAB * t, pz = az + dzAB * t;
            double hLoc = HydroState.preHydroHeight(px, pz);
            // Wave 4E (Branch 9): 仅在两侧地势显著低于中线（>4.5 格真陡坎/大崖肩）时压低水位，不因正常谷坡/峡湾岸坡额外埋深河道
            if (k > 0 && k < SEG_SAMPLES && (k & 1) == 0) {
                double hSide = Math.min(
                    HydroState.preHydroHeight(px + 24.0 * nnx, pz + 24.0 * nnz),
                    HydroState.preHydroHeight(px - 24.0 * nnx, pz - 24.0 * nnz));
                hLoc = Math.min(hLoc, hSide + 4.5);
            }
            if (hLoc < mFull) mFull = hLoc;
            if (k <= 7 && hLoc < mMid) mMid = hLoc;
        }
        return new double[]{mFull, mMid};
    }

    static double floorAlong(State st, double ax, double az, double bx, double bz, double latW) {
        double dxAB = bx - ax, dzAB = bz - az;
        double lenAB = HydroState.hypotFast(dxAB, dzAB);
        double nnx = lenAB > 1e-6 ? -dzAB / lenAB : 0.0;
        double nnz = lenAB > 1e-6 ? dxAB / lenAB : 1.0;
        double m = Double.MAX_VALUE;
        for (int k = 0; k <= FLOOR_SAMPLES; k++) {
            double t = FLOOR_REACH * k / FLOOR_SAMPLES;
            double px = ax + dxAB * t, pz = az + dzAB * t;
            double hLoc = HydroState.preHydroHeight(px, pz);
            if (latW >= 7.0 && (k & 1) == 0) {
                double hSide = Math.min(
                    HydroState.preHydroHeight(px + latW * nnx, pz + latW * nnz),
                    HydroState.preHydroHeight(px - latW * nnx, pz - latW * nnz));
                hLoc = Math.min(hLoc, hSide + 4.5);
            }
            if (hLoc < m) m = hLoc;
        }
        return m;
    }

                                                 // 取整段最低（陡坡上即下游端）会把格心压到地面下几十格（试过：>30 格深切 0.9→1.8%）

    /** 0080m：有没有"按统一单遍滞后准则已成常流"的上游河/湖溢流/喀斯特暗河流入本格（P6 序无关）。 */
    static boolean hasRiverInflow(State st, int cx, int cz) {
        int mask = ChannelNetwork.d8InMask(st, cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz)) continue;
            double[] uqs = flowPair(st, ux, uz);
            if (uqs.length > 2 && uqs[2] > 0.5) return true;
        }
        return false;
    }

    /** 上游是否有未受山峰抑制且满足干河床门槛的干旱来流格汇入本格（与求解顺序无关）。 */
    static boolean hasWashInflow(State st, int cx, int cz) {
        int mask = ChannelNetwork.d8InMask(st, cx, cz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz) || MacroLakes.isExorheicWetLakeCell(st, ux, uz)) continue;
            double[] ucc = cellClimate(st, ux, uz);
            if (!(ucc[0] < WASH_ARID || (ucc[4] / Math.max(15.0, ucc[3])) >= 1.55)) continue;
            double[] uqs = flowPair(st, ux, uz);
            double quWash = Math.max(uqs[0], uqs.length > 4 ? uqs[4] : 0.0);
            if (quWash < WASH_Q) continue;
            if (!isSuppressPeakOrVolcano(HydroState.cellCenter(ux), HydroState.cellCenter(uz), InlandBasins.height(st, ux, uz))) return true;
        }
        return false;
    }

    /** 汇聚 >=3 条常流河/干河床支流（含 >=1 条常流支流）且 Q >= MULTI_BRANCH_MOUTH_Q 的大流域入海口免按短桩误杀。 */
    static boolean isConvergingMultiBranchMouth(State st, int mx, int mz, double qMouth) {
        if ((qMouth / mouthRunoffScale(st, mx, mz)) < MULTI_BRANCH_MOUTH_Q) return false;
        int rivBranches = 0;
        int washBranches = 0;
        int mask = ChannelNetwork.d8InMask(st, mx, mz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = mx - NEIGHBORS[u][0], uz = mz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, mx, mz)) continue;
            double[] uqs = flowPair(st, ux, uz);
            double qu = uqs[0];
            double quWash = Math.max(qu, uqs.length > 4 ? uqs[4] : 0.0);
            double[] ucc = cellClimate(st, ux, uz);
            if (uqs.length > 2 && uqs[2] > 0.5 && !isSecondaryShortMouthTributary(st, ux, uz, mx, mz)) {
                rivBranches++;
            } else if (((uqs.length > 6 && uqs[6] >= 0.35)
                        || qu >= riverNeed(ux, uz, ucc[0], ucc[4] / Math.max(15.0, ucc[3]), ucc[2]))
                    && !MacroTerrain.hasActiveVolcanoConeWithinQ(HydroState.cellCenter(ux), HydroState.cellCenter(uz), 0.78)) {
                washBranches++;
            } else if (!isSuppressPeakOrVolcano(HydroState.cellCenter(ux), HydroState.cellCenter(uz), InlandBasins.height(st, ux, uz))
                    && (ucc[0] < WASH_ARID || (ucc[4] / Math.max(15.0, ucc[3])) >= 1.55)
                    && quWash >= WASH_Q) {
                washBranches++;
            }
        }
        return rivBranches >= 1 && (rivBranches + washBranches) >= 3;
    }

    /** 判别直接汇入海口格 (mx, mz) 的入口支流 (entryX, entryZ) 是否为非主干近岸短支（仅 1..2 粗格且 Q < MOUTH_TRIB_MIN_Q）。 */
    static boolean isSecondaryShortMouthTributary(State st, int entryX, int entryZ, int mx, int mz) {
        if (entryX == Integer.MIN_VALUE || entryZ == Integer.MIN_VALUE) return false;
        double qEntry = flow(st, entryX, entryZ);
        if ((qEntry / mouthRunoffScale(st, entryX, entryZ)) >= MOUTH_TRIB_MIN_Q || MacroLakes.isExorheicWetLakeCell(st, entryX, entryZ)) return false;
        // 若该支流上游≥2格（或自身某上游格本身有入流），整体非短支，不抑制（同时杜绝悬空河头）
        if (maxUpstreamRiverDepth(st, entryX, entryZ, 2) >= 2) return false;
        int entryMask = ChannelNetwork.d8InMask(st, entryX, entryZ);
        for (int u = 0; u < 8; u++) {
            if ((entryMask & (1 << u)) == 0) continue;
            int ux = entryX - NEIGHBORS[u][0], uz = entryZ - NEIGHBORS[u][1];
            if (flowsInto(st, ux, uz, entryX, entryZ) && hasRiverInflow(st, ux, uz)) return false;
        }
        int bestX = Integer.MIN_VALUE, bestZ = Integer.MIN_VALUE;
        int bestDep = -1;
        double bestQ = -1.0, bestHash = -1.0;
        int mask = ChannelNetwork.d8InMask(st, mx, mz);
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = mx - NEIGHBORS[u][0], uz = mz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, mx, mz)) continue;
            double[] uqs = flowPair(st, ux, uz);
            double qu = uqs[0];
            boolean canRiv = MacroLakes.isExorheicWetLakeCell(st, ux, uz)
                || (uqs.length > 2 && uqs[2] > 0.5)
                || hasRiverInflow(st, ux, uz);
            if (!canRiv) continue;
            int du = maxUpstreamRiverDepth(st, ux, uz, 1);
            double hu = HydroState.hash01(st.seed ^ 0x51A3L, ux, uz);
            if (du > bestDep
                    || (du == bestDep && (qu > bestQ + 1e-9 || (Math.abs(qu - bestQ) <= 1e-9 && hu > bestHash)))) {
                bestDep = du;
                bestQ = qu;
                bestHash = hu;
                bestX = ux;
                bestZ = uz;
            }
        }
        return bestX != Integer.MIN_VALUE && !(bestX == entryX && bestZ == entryZ);
    }

    /** 有界深度（无环）统计汇入 (cx, cz) 的最长可成河上游链深度 [0..maxDepth]；若直接承接外流湿湖溢流则返回 maxDepth。 */
    static int maxUpstreamRiverDepth(State st, int cx, int cz, int maxDepth) {
        if (maxDepth <= 0) return 0;
        int mask = ChannelNetwork.d8InMask(st, cx, cz);
        int best = 0;
        for (int u = 0; u < 8; u++) {
            if ((mask & (1 << u)) == 0) continue;
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            if (!flowsInto(st, ux, uz, cx, cz)) continue;
            if (MacroLakes.isExorheicWetLakeCell(st, ux, uz) && flow(st, ux, uz) >= SUSTAIN_Q) return maxDepth;
            double[] uqs = flowPair(st, ux, uz);
            if (uqs.length <= 2 || uqs[2] <= 0.5) continue;
            int d = maxDepth <= 1 ? 1 : 1 + maxUpstreamRiverDepth(st, ux, uz, maxDepth - 1);
            if (d > best) {
                best = d;
                if (best >= maxDepth) return best;
            }
        }
        return best;
    }

    /** 0069：一格作为"下游"时贡献的水位（湖=湖面，海/内陆盆=anchor，其余=自身水位）。 */
    static double downLevelOf(HCell c) {
        return c.level;
    }

    /**
     * 0.9.1 单向确定性 Pass 2 粗格水位重锚（严格只读冻结的 Pass 1 邻域深谷 + 沿无环 D8 单调递推，100% P6 序无关）：
     * 解决山区河源/山脊河因 Pass 1 仅见原始微地形、落入更低大河谷坡内部而被高抬成“孤峰/悬壁”的结构性病灶；
     * 严禁改写 Pass 1 {@code HCell.level}，且只向下重锚至 {@code [downL2, L1]}，绝不削弱中游干流自身瀑布。
     */
    static double cellLevelPass2(State st, int cx, int cz) {
        HCell c = cell(st, cx, cz);
        if (!c.river || c.wash || !Double.isFinite(c.level)) return c.level;
        long k = HydroState.key(cx, cz);
        Double cached = st.levelPass2.get(k);
        if (cached != null) return cached;
        java.util.HashSet<Long> active = HydroState.ACTIVE_PASS2.get();
        if (!active.add(k)) return c.level;
        try {
            double l1 = c.level;
            int dnx = Integer.MIN_VALUE, dnz = Integer.MIN_VALUE;
            if (c.dir >= 0 && c.dir <= 7) {
                dnx = cx + NEIGHBORS[c.dir][0];
                dnz = cz + NEIGHBORS[c.dir][1];
            }
            double[] pSnap = ChannelNetwork.snappedCenter(st, cx, cz);
            double px = pSnap[0], pz = pSnap[1];
            double bH = bankHeight(cx, cz, c.q);
            double target = l1;
            double hSnap = HydroState.preHydroHeight(px, pz);
            if (hSnap - bH < target) {
                target = hSnap - bH;
            }
            if (l1 > SEA + 15.0 || InlandBasins.hasEnclosedBasinNear(st, cx, cz)) {
                int headState = -1; // -1=未求, 0=非源头, 1=源头（懒求值避免无邻谷低河时触发 d8InMask 与上游 cell）
                int dn2x = Integer.MIN_VALUE, dn2z = Integer.MIN_VALUE;
                boolean dn2Init = false;
                for (int oz = -1; oz <= 1; oz++) {
                    for (int ox = -1; ox <= 1; ox++) {
                        if (ox == 0 && oz == 0) continue;
                        int nx = cx + ox, nz = cz + oz;
                        boolean isDn1 = (nx == dnx && nz == dnz);
                        // 仅检查 4 正交邻格（距 512m）及对角直连下游 (dnx,dnz)：非直连对角格距 724m，其朝向本格的半边已由共享正交邻格覆盖
                        if (ox != 0 && oz != 0 && !isDn1) continue;
                        double hNb = InlandBasins.height(st, nx, nz);
                        if (hNb < SEA) continue;
                        boolean isDn2 = false;
                        if (!isDn1 && dnx != Integer.MIN_VALUE) {
                            if (!dn2Init) {
                                dn2Init = true;
                                HCell dn = cell(st, dnx, dnz);
                                if (dn.river && !dn.wash && Double.isFinite(dn.level) && dn.dir >= 0 && dn.dir <= 7) {
                                    dn2x = dnx + NEIGHBORS[dn.dir][0];
                                    dn2z = dnz + NEIGHBORS[dn.dir][1];
                                }
                            }
                            isDn2 = (nx == dn2x && nz == dn2z);
                        }
                        if (isDn1 || isDn2) {
                            if (headState < 0) {
                                boolean hc = true;
                                int inMask = ChannelNetwork.d8InMask(st, cx, cz);
                                for (int u = 0; u < 8; u++) {
                                    if ((inMask & (1 << u)) == 0) continue;
                                    int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                                    HCell up = cell(st, ux, uz);
                                    if (up.lake) {
                                        if (!up.dryLake && MacroLakes.isExorheicWetLakeCell(st, ux, uz) && flow(st, ux, uz) >= SUSTAIN_Q) {
                                            hc = false;
                                            break;
                                        }
                                    } else if (((up.river && !up.wash) || up.karst) && up.dir == u) {
                                        hc = false;
                                        break;
                                    }
                                }
                                headState = hc ? 1 : 0;
                            }
                            if (headState == 0) continue;
                        }
                        HCell nb = st.cells.get(HydroState.key(nx, nz));
                        if (nb == null) {
                            if (!drainsRaw(st, nx, nz) && MacroLakes.isLakeCell(st, nx, nz, hNb, fillLevel(st, nx, nz))) {
                                continue;
                            }
                            int nd = d8(st, nx, nz, hNb);
                            if (nd < 0) continue;
                            if (nx + NEIGHBORS[nd][0] == cx && nz + NEIGHBORS[nd][1] == cz) continue;
                            double[] nqs = flowPair(st, nx, nz);
                            if (nqs.length <= 2 || nqs[2] <= 0.5) continue;
                            nb = cell(st, nx, nz);
                        }
                        if (!nb.river || nb.wash || !Double.isFinite(nb.level)) continue;
                        if (nb.level >= l1 - 15.0) continue;
                        if (nb.dir >= 0 && nb.dir <= 7 && nx + NEIGHBORS[nb.dir][0] == cx && nz + NEIGHBORS[nb.dir][1] == cz) {
                            continue;
                        }
                        double wNb = Discharge.halfWidth(nb.q);
                        double fpEdge = 1.15 * wNb + 4.0 + FP_W * 1.15 * wNb;
                        double hMaxUse = Math.min(l1 - 2.0, target + bH);
                        if (hMaxUse <= nb.level + 1.5) continue;
                        double dNeed = fpEdge + (hMaxUse - (nb.level + 1.5)) / (V_SLOPE + 0.06);
                        double nbCx = HydroState.cellCenter(nx), nbCz = HydroState.cellCenter(nz);
                        // 精确几何剪枝：snappedCenter 偏置 ≤200m、半边 ≤256√2m，故邻格任一河段点距 (nbCx,nbCz) ≤562.1m
                        if (HydroState.hypotFast(px - nbCx, pz - nbCz) - 562.2 >= dNeed) continue;
                        double[] nbS = ChannelNetwork.snappedCenter(st, nx, nz);
                        double vx = nbS[0] - px, vz = nbS[1] - pz;
                        double dNb0 = HydroState.hypotFast(vx, vz);
                        double dNb = dNb0;
                        if (nb.dir >= 0 && nb.dir <= 7) {
                            int nOutX = nx + NEIGHBORS[nb.dir][0], nOutZ = nz + NEIGHBORS[nb.dir][1];
                            double m0x = 0.5 * (nbS[0] + HydroState.cellCenter(nOutX));
                            double m0z = 0.5 * (nbS[1] + HydroState.cellCenter(nOutZ));
                            double lim = Math.min(dNb, dNeed);
                            if (vx * (m0x - nbS[0]) + vz * (m0z - nbS[1]) < 100.001 * dNb0
                                    && MeanderEngine.distPointToSeg(px, pz, nbS[0], nbS[1], m0x, m0z) - 100.001 < lim) {
                                double[] nOutS = ChannelNetwork.snappedCenter(st, nOutX, nOutZ);
                                double mx = 0.5 * (nbS[0] + nOutS[0]), mz = 0.5 * (nbS[1] + nOutS[1]);
                                dNb = Math.min(dNb, MeanderEngine.distPointToSeg(px, pz, nbS[0], nbS[1], mx, mz));
                            }
                        }
                        double limIn = Math.min(dNb, dNeed);
                        int candInMask = 0;
                        for (int u = 0; u < 8; u++) {
                            int ux = nx - NEIGHBORS[u][0], uz = nz - NEIGHBORS[u][1];
                            if (ux == cx && uz == cz) continue;
                            double m0x = 0.5 * (nbS[0] + HydroState.cellCenter(ux));
                            double m0z = 0.5 * (nbS[1] + HydroState.cellCenter(uz));
                            if (vx * (m0x - nbS[0]) + vz * (m0z - nbS[1]) < 100.001 * dNb0
                                    && MeanderEngine.distPointToSeg(px, pz, nbS[0], nbS[1], m0x, m0z) - 100.001 < limIn) {
                                candInMask |= (1 << u);
                            }
                        }
                        if (candInMask != 0) {
                            int nbInMask = ChannelNetwork.d8InMask(st, nx, nz) & candInMask;
                            for (int u = 0; u < 8; u++) {
                                if ((nbInMask & (1 << u)) == 0) continue;
                                int ux = nx - NEIGHBORS[u][0], uz = nz - NEIGHBORS[u][1];
                                double m0x = 0.5 * (nbS[0] + HydroState.cellCenter(ux));
                                double m0z = 0.5 * (nbS[1] + HydroState.cellCenter(uz));
                                if (MeanderEngine.distPointToSeg(px, pz, nbS[0], nbS[1], m0x, m0z) - 100.001 >= Math.min(dNb, dNeed)) {
                                    continue;
                                }
                                HCell uCell = cell(st, ux, uz);
                                if (!uCell.river || uCell.wash || uCell.dir != u) continue;
                                double[] uS = ChannelNetwork.snappedCenter(st, ux, uz);
                                double mx = 0.5 * (nbS[0] + uS[0]), mz = 0.5 * (nbS[1] + uS[1]);
                                dNb = Math.min(dNb, MeanderEngine.distPointToSeg(px, pz, mx, mz, nbS[0], nbS[1]));
                            }
                        }
                        double hValNb = nb.level + 1.5 + Math.max(0.0, dNb - fpEdge) * (V_SLOPE + 0.06);
                        if (hValNb < l1 - 2.0) {
                            double nbCap = hValNb - bH;
                            if (nbCap < target) target = nbCap;
                        }
                    }
                }
            }
            double l2;
            if (target >= l1 - 1e-9) {
                // target >= l1 时由 Pass 1 单调性（downL2 <= dn.level <= l1）恒有 l2 == l1，无需递归整条下游河链
                l2 = l1;
            } else {
                double downL2 = Double.NaN;
                if (dnx != Integer.MIN_VALUE) {
                    HCell dn = cell(st, dnx, dnz);
                    if (dn.river && !dn.wash && Double.isFinite(dn.level)) {
                        downL2 = cellLevelPass2(st, dnx, dnz);
                    } else if (dn.lake) {
                        double ll = dn.dryLake ? fillLevel(st, dnx, dnz) : MacroLakes.lakeLevelOf(st, dnx, dnz);
                        downL2 = Double.isFinite(ll) ? ll : dn.level;
                    } else if (Double.isFinite(dn.level)) {
                        downL2 = dn.level;
                    }
                }
                double baseFloor = Double.isFinite(downL2) ? Math.min(SEA, downL2) : SEA;
                l2 = Math.max(baseFloor, target);
                if (Double.isFinite(downL2)) l2 = Math.max(l2, downL2);
                l2 = Math.min(l1, l2);
            }
            if (st.levelPass2.size() > CACHE_MAX) st.levelPass2.clear();
            Double prev = st.levelPass2.putIfAbsent(k, l2);
            return prev != null ? prev : l2;
        } finally {
            active.remove(k);
        }
    }

    /** 纯地形 Barnes D8 路由（不依赖湖泊水平衡，供 resolveFineLakeBasin 统计外源入流，零循环依赖）。 */
    static int d8Topo(State st, int cx, int cz, double h) {
        long k = HydroState.key(cx, cz);
        Integer cached = st.d8Topo.get(k);
        if (cached != null) return cached;
        int d = d8Uncached(st, cx, cz);
        if (st.d8Topo.size() > CACHE_MAX) st.d8Topo.clear();
        st.d8Topo.put(k, d);
        return d;
    }

    /** 判别 (cx, cz) 是否为活跃封闭内流湖盆内的干露坡面格（已改道顺坡入湖）。 */
    static boolean isEndoBasinSlopeCell(State st, int cx, int cz) {
        Integer ov = st.endoSlopeDir.get(HydroState.key(cx, cz));
        if (ov != null) return ov >= 0;
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA || drainsRaw(st, cx, cz)) return false;
        double fl = fillLevel(st, cx, cz);
        if (fl <= h + 1e-9 || !MacroLakes.isCandidateLakeCell(st, cx, cz, h, fl)) return false;
        MacroLakes.resolveFineLakeBasin(st, cx, cz, h, fl);
        ov = st.endoSlopeDir.get(HydroState.key(cx, cz));
        return ov != null && ov >= 0;
    }

    /**
     * D8 主选（Wave 3B-3 + Wave 4E Branch 4：活跃封闭内流湖盆内干露坡面自动顺坡汇入现存湿湖、封闭湿湖作终端汇 -1，严格无环）。
     */
    static int d8(State st, int cx, int cz, double h) {
        long k = HydroState.key(cx, cz);
        Integer cached = st.d8.get(k);
        if (cached != null) return cached;
        int d = d8Topo(st, cx, cz, h);
        boolean canCache = true;
        if (h >= SEA && !drainsRaw(st, cx, cz)) {
            double fl = fillLevel(st, cx, cz);
            if (fl > h + 1e-9 && MacroLakes.isCandidateLakeCell(st, cx, cz, h, fl)) {
                Integer ov = st.endoSlopeDir.get(k);
                if (ov == null) {
                    MacroLakes.resolveFineLakeBasin(st, cx, cz, h, fl);
                    ov = st.endoSlopeDir.get(k);
                }
                if (ov == null) {
                    canCache = false;
                } else if (ov >= -1) {
                    d = ov;
                }
            }
        }
        if (canCache) {
            if (st.d8.size() > CACHE_MAX) st.d8.clear();
            st.d8.put(k, d);
        }
        return d;
    }

    static boolean isQuadLower(double ra, double tba, double rb, double tbb) {
        return ra < rb - 1e-12 || (Math.abs(ra - rb) <= 1e-12 && tba > tbb);
    }

    static int d8Uncached(State st, int cx, int cz) {
        double r0 = route(st, cx, cz);
        boolean selfFast = drainsRaw(st, cx, cz);
        double[] drop = new double[8];
        double[] rq = new double[8];
        double[] tbN = new double[8];
        double[] nhArr = new double[8];
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double nh = InlandBasins.height(st, nx, nz);
            nhArr[d] = nh;
            tbN[d] = tieBreak(st, nx, nz);
            if (nh >= r0) { drop[d] = -1; rq[d] = nh; continue; }
            double rn;
            if (drainsRaw(st, nx, nz)) rn = nh;
            else if (selfFast) { drop[d] = -1; rq[d] = Double.NaN; continue; }
            else rn = route(st, nx, nz);
            rq[d] = nh < SEA ? nh : rn;
            if (r0 >= SEA && nh < SEA) {
                rn = Math.max(SEA - 0.5, rn);
            }
            drop[d] = (r0 - rn) / (d % 2 == 0 ? 1 : Math.sqrt(2));
        }
        for (int d = 1; d < 8; d += 2) {
            if (drop[d] <= 1e-12) continue;
            int c1 = (d - 1) & 7, c2 = (d + 1) & 7;
            if (Double.isNaN(rq[c1])) {
                int cx1 = cx + NEIGHBORS[c1][0], cz1 = cz + NEIGHBORS[c1][1];
                rq[c1] = nhArr[c1] < SEA ? nhArr[c1] : (nhArr[c1] > rq[d] + 1e-12 ? nhArr[c1] : route(st, cx1, cz1));
            }
            if (Double.isNaN(rq[c2])) {
                int cx2 = cx + NEIGHBORS[c2][0], cz2 = cz + NEIGHBORS[c2][1];
                rq[c2] = nhArr[c2] < SEA ? nhArr[c2] : (nhArr[c2] > rq[d] + 1e-12 ? nhArr[c2] : route(st, cx2, cz2));
            }
            if (isQuadLower(rq[c1], tbN[c1], rq[d], tbN[d])
                    || isQuadLower(rq[c2], tbN[c2], rq[d], tbN[d])) {
                drop[d] = -1;
            }
        }
        int dir = -1;
        double best = 1e-12, tbA = 0.0;
        for (int d = 0; d < 8; d++) {
            if (drop[d] <= 1e-12) continue;
            if (drop[d] > best + 1e-12 || (Math.abs(drop[d] - best) <= 1e-12 && tbN[d] > tbA)) {
                best = drop[d];
                dir = d;
                tbA = tbN[d];
            }
        }
        return dir;
    }

    /** 原始高程上的 D8（填充面快路径用：严格下降到海 ⇔ 不在洼地里）。 */
    static int d8Raw(State st, int cx, int cz, double h) {
        int dir = -1;
        double best = 1e-9;
        double tbA = 0;
        for (int d = 0; d < 8; d++) {
            int nx = cx + NEIGHBORS[d][0], nz = cz + NEIGHBORS[d][1];
            double drop = (h - InlandBasins.height(st, nx, nz)) / (d % 2 == 0 ? 1 : Math.sqrt(2));
            if (drop > best) { best = drop; dir = d; tbA = tieBreak(st, nx, nz); }
            else if (dir >= 0 && drop > 0 && Math.abs(drop - best) < 1e-9) {
                double tb = tieBreak(st, nx, nz);
                if (tb > tbA) { dir = d; best = drop; tbA = tb; }
            }
        }
        return dir;
    }

    static double tieBreak(State st, int x, int z) {
        return HydroState.hash01(st.seed ^ 0x61EL, x, z);
    }

    /** 阶段 3B 粗格全流域上游累积产沙通量（纯地形+气候+流域地形梯度，在 flow() 单遍 DFS 同步算出）。 */
    public static double cellSedFlux(int cx, int cz) {
        return flowPair(HydroState.state(), cx, cz)[1];
    }

    /** Wave 3B 粗格 512m 全局守恒 LGM 冰通量（供 MountainFastScape 承接边界外流冰川与峡湾大冰流）。 */
    public static double cellIceFlux(int cx, int cz) {
        State st = HydroState.state();
        if (InlandBasins.height(st, cx, cz) < SEA) return 0.0;
        double[] fqs = flowPair(st, cx, cz);
        return fqs.length > 5 ? fqs[5] : 0.0;
    }

    /** 河源格承接上游纯地形 D8 峰脊/冰盖格的更新世 LGM 冰通量（防止凸峰或现代冰盖阻断明流河源后截断下游峡湾 U 谷冰流继承）。 */
    static double maxUpstreamIceFlux(State st, int cx, int cz) {
        double maxIce = 0.0;
        for (int d = 0; d < 8; d++) {
            int ux = cx + NEIGHBORS[d][0], uz = cz + NEIGHBORS[d][1];
            if (!flowsInto(st, ux, uz, cx, cz)) continue;
            double[] uqs = flowPair(st, ux, uz);
            if (uqs.length > 5 && uqs[5] > maxIce) {
                maxIce = uqs[5];
            }
        }
        return maxIce;
    }

    /** 任意世界坐标的双线性连续 512m 守恒冰通量插值。 */
    public static double iceFluxAt(double x, double z) {
        State st = HydroState.state();
        double u = (x - CELL * 0.5) / CELL;
        double v = (z - CELL * 0.5) / CELL;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double tx = u - i, tz = v - j;
        double q00 = InlandBasins.height(st, i, j) >= SEA ? flowPair(st, i, j)[5] : 0.0;
        if (tx == 0.0 && tz == 0.0) {
            return Math.max(0.0, q00);
        }
        if (tz == 0.0) {
            double q10 = InlandBasins.height(st, i + 1, j) >= SEA ? flowPair(st, i + 1, j)[5] : 0.0;
            return Math.max(0.0, q00 + (q10 - q00) * tx);
        }
        if (tx == 0.0) {
            double q01 = InlandBasins.height(st, i, j + 1) >= SEA ? flowPair(st, i, j + 1)[5] : 0.0;
            return Math.max(0.0, q00 + (q01 - q00) * tz);
        }
        double q10 = InlandBasins.height(st, i + 1, j) >= SEA ? flowPair(st, i + 1, j)[5] : 0.0;
        double q01 = InlandBasins.height(st, i, j + 1) >= SEA ? flowPair(st, i, j + 1)[5] : 0.0;
        double q11 = InlandBasins.height(st, i + 1, j + 1) >= SEA ? flowPair(st, i + 1, j + 1)[5] : 0.0;
        double a = q00 + (q10 - q00) * tx;
        double b = q01 + (q11 - q01) * tx;
        return Math.max(0.0, a + (b - a) * tz);
    }

    static double cellSedProduction(State st, int x, int z, double h, double pRaw) {
        int d = d8(st, x, z, h);
        double hn = (d >= 0 && d <= 7) ? InlandBasins.height(st, x + NEIGHBORS[d][0], z + NEIGHBORS[d][1]) : SEA;
        double stepDist = (d >= 0 && (d & 1) == 1) ? 1.41421356237 : 1.0;
        double dh = Math.max(0.0, h - hn) / stepDist;
        double upW = HydroState.sstep01((h - 68.0) / 85.0);
        double slpW = Math.min(2.5, dh / 14.0);
        double runW = 0.25 + 0.75 * Math.min(1.5, pRaw * 1.6);
        double alpW = 1.0 + 0.45 * HydroState.sstep01((h - 140.0) / 70.0);
        return AREA_UNIT * (0.12 + 0.88 * upW) * (0.25 + slpW) * runW * alpW;
    }

    static double cellSedKeep(State st, int x, int z, double h) {
        int d = d8(st, x, z, h);
        double hn = (d >= 0 && d <= 7) ? InlandBasins.height(st, x + NEIGHBORS[d][0], z + NEIGHBORS[d][1]) : SEA;
        double stepDist = (d >= 0 && (d & 1) == 1) ? 1.41421356237 : 1.0;
        double dh = Math.max(0.0, h - hn) / stepDist;
        return 0.84 + 0.12 * HydroState.sstep01(dh / 4.0);
    }

    /** 流量与产沙/洪峰/冰通量（记忆化单遍迭代 DFS）：{Q, sedFlux, perennial(1/0), karstLen, qFlash, qIce}。
     *  外流与内流湿湖统一走单遍水平衡（扣减湖面净蒸发增量，净溢出沿路由面 {@code d8} 下传；泥沙沉降滞留 80%）。 */
    static double flow(State st, int cx, int cz) {
        return flowPair(st, cx, cz)[0];
    }

    static double[] flowPair(State st, int cx, int cz) {
        long root = HydroState.key(cx, cz);
        double[] cached = st.qSed.get(root);
        if (cached != null) return cached;
        Deque<long[]> stack = new ArrayDeque<>();
        Map<Long, Boolean> onStack = new HashMap<>();
        Map<Long, double[]> localQS = new HashMap<>();
        stack.push(new long[]{cx, cz, 0, 0});
        while (!stack.isEmpty()) {
            long[] e = stack.pop();
            int x = (int) e[0], z = (int) e[1];
            long k = HydroState.key(x, z);
            if (e[2] == 1) {   // 合并：单遍同步累积水量、上游产沙、霍顿超渗洪峰、LGM 冰通量及现代 ELA 冰川液/固相变守恒通量
                double[] cc = cellClimate(st, x, z);
                double pClim = cc[0], rNorm = cc[1], tCell = cc[2], pMm = cc[3], petMm = cc[4], amp = cc[5], runoffMm = cc[6];
                double qLocalRaw = (runoffMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
                double modBalMm = MacroClimate.glacierMassBalanceMm(tCell, amp, pMm, pMm);
                double qAccIce = modBalMm > 0.0
                    ? Math.min(qLocalRaw, (modBalMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT)
                    : 0.0;
                // 仅当净积累 >= 200 mm/yr 且至少一半本地产流锁为永久固相冰且无上游液态来水时，地表才被现代冰川实体封盖
                boolean localGlacierCap = modBalMm >= 200.0 && qLocalRaw > 1e-6 && qAccIce >= 0.50 * qLocalRaw;
                double qLocalLiq = Math.max(0.0, qLocalRaw - qAccIce);
                double qIn = qLocalLiq;
                double h = InlandBasins.height(st, x, z);
                int dSelf = d8(st, x, z, h);
                double dnStepDist = (dSelf >= 0 && (dSelf & 1) == 1) ? 1.41421356237 : 1.0;
                double hDn = (dSelf >= 0 && dSelf <= 7) ? InlandBasins.height(st, x + NEIGHBORS[dSelf][0], z + NEIGHBORS[dSelf][1]) : SEA;
                double dhDown = (dSelf >= 0 && dSelf <= 7) ? Math.max(0.0, h - hDn) / dnStepDist : 0.0;
                double phi = petMm / Math.max(15.0, pMm);
                double tSum = tCell + amp;
                double fBare = HydroState.sstep01((phi - 1.1) / 1.4);
                double fConv = HydroState.sstep01((tSum - 2.0) / 10.0) * HydroState.sstep01((pMm - 4.0) / 22.0);
                double fSlope = 0.25 + 0.75 * HydroState.sstep01(dhDown / 6.0);
                double qFlashIn = 0.52 * fBare * fConv * fSlope * Math.pow(pMm / (pMm + 180.0), 0.45) * AREA_UNIT;
                double qIceIn = 0.0;
                double qIceModIn = 0.0;
                double sed = cellSedProduction(st, x, z, h, rNorm);
                double sedKeep = cellSedKeep(st, x, z, h);
                int inMask = (int) e[3];
                boolean missing = false;
                boolean hasUpPerennial = false;
                int perennialInCount = 0;
                int singleUpX = 0, singleUpZ = 0;
                int maxUpKarstLen = 0;
                for (int d = 0; d < 8; d++) {
                    if ((inMask & (1 << d)) == 0) continue;
                    int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                    long uk = HydroState.key(ux, uz);
                    double[] uqs = localQS.get(uk);
                    if (uqs == null) {
                        uqs = st.qSed.get(uk);
                        if (uqs != null) localQS.put(uk, uqs);
                    }
                    if (uqs == null) {
                        if (onStack.containsKey(uk)) {
                            continue;
                        }
                        if (!missing) {
                            stack.push(e);
                            missing = true;
                        }
                        stack.push(new long[]{ux, uz, 0, 0});
                    } else if (!missing) {
                        double uq = uqs[0];
                        qIn += uq;
                        sed += uqs[1] * sedKeep;
                        if (uqs.length > 4) qFlashIn += uqs[4];
                        if (uqs.length > 5) qIceIn += uqs[5];
                        if (uqs.length > 6) qIceModIn += uqs[6];
                        if (uqs.length > 2 && uqs[2] > 0.5) {
                            hasUpPerennial = true;
                            perennialInCount++;
                            singleUpX = ux;
                            singleUpZ = uz;
                        }
                        if (uqs.length > 3 && uqs[3] > maxUpKarstLen) {
                            maxUpKarstLen = (int) Math.round(uqs[3]);
                        }
                    }
                }
                if (missing) continue;
                // 现代冰川 ELA 液/固相变守恒：积累区(bal>0)锁入固态冰川 qIceModOut；消融带(bal<=0)按消融潜能融回液态水 qIn
                double glacierMeltQ = 0.0;
                double qIceModOut;
                if (modBalMm > 0.0) {
                    qIceModOut = qIceModIn + qAccIce;
                } else if (qIceModIn > 0.0) {
                    double meltCapQ = Math.max(0.0, (-modBalMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT);
                    glacierMeltQ = Math.min(qIceModIn, meltCapQ);
                    qIceModOut = qIceModIn - glacierMeltQ;
                    qIn += glacierMeltQ;
                } else {
                    qIceModOut = 0.0;
                }
                boolean glacierBuried = localGlacierCap && qIn <= qLocalLiq + 1e-6;
                boolean isKarst = false;
                if (hasUpPerennial && perennialInCount == 1 && maxUpKarstLen < KARST_MAX_CELLS
                        && qIn >= KARST_CONDUIT_MIN_Q && qIn <= KARST_CONDUIT_MAX_Q
                        && pClim >= KARST_MIN_PRECIP && tCell >= KARST_MIN_TEMP
                        && KarstAndMarshHost.qualifiesKarstConduitCell(st, x, z, h, qIn, singleUpX, singleUpZ, maxUpKarstLen)) {
                    isKarst = true;
                }
                double ccx = HydroState.cellCenter(x), ccz = HydroState.cellCenter(z);
                double qIce = (qIceIn <= 0.0 && tCell > 12.0)
                    ? 0.0
                    : Math.max(0.0, qIceIn + (MacroClimate.lgmGlacierMassBalance(ccx, ccz, h) / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT);
                double[] pair;
                if (isKarst) {
                    double q = qIn * 0.98;
                    sed *= 0.35;
                    pair = new double[]{q, sed, 1.0, maxUpKarstLen + 1.0, 0.0, qIce, qIceModOut, glacierMeltQ};
                } else {
                    double loss = cellChannelLoss(st, x, z, qIn, pClim, pMm, petMm, tCell, hasUpPerennial || qIn >= 2.8);
                    // Wave 4E (Branch 10 护栏): 收缩内流湖暴露盐滩坡面上的常流入湖主河减弱蒸渗耗损，杜绝河道在盐滩上断头未入湖
                    if (hasUpPerennial && qIn >= SUSTAIN_Q && isEndoBasinSlopeCell(st, x, z)) {
                        loss *= 0.25;
                    }
                    double q = Math.max(0.0, qIn - loss);
                    if (KarstAndMarshHost.isMarshNmsPeak(st, x, z)) {
                        // 大泽自身水均衡已核算全格开阔水面蒸散 eMarsh，直接以入格来水 qIn 核算避免与河槽蒸渗双重扣减
                        MarshCell mc = KarstAndMarshHost.settleMarshWaterBalance(st, x, z, qIn, pClim, pMm, petMm, tCell, hasUpPerennial);
                        st.marshCells.put(k, mc);
                        if (mc != KarstAndMarshHost.NO_MARSH_CELL) {
                            q = mc.qOut();
                            sed *= (1.0 - 0.68 * mc.areaFrac());
                        }
                    }
                    if (q <= 1e-6) sed = 0.0;
                    boolean activeVolc = MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.78);
                    boolean ridgePeak = MacroTerrain.heightMacro(ccx, ccz) > h + MTN_SUPPRESS;
                    // 第一性陆上地形凸度律（Montgomery-Dietrich）+ 现代冰川封盖门控：
                    // 仅强辐射发散内陆凸峰（inMask == 0 && hDn >= SEA，且周围以陆地为主 landNb >= 5 且陆上邻域均降 >= 26 格，不含海面落差）与实体冰川积累区（glacierBuried）不直接起干流大河，
                    // 平缓低地、海岸岬角陡岸、缓坡山地鞍部与宽平高原保留 512m 亚格汇流起河能力
                    boolean perennial = false;
                    if (!activeVolc) {
                        if (hasUpPerennial && q >= SUSTAIN_Q) {
                            perennial = true;
                        } else if (!ridgePeak && !glacierBuried && q >= riverNeed(x, z, pClim, phi, tCell)) {
                            boolean divergentSummit = false;
                            if (inMask == 0 && dSelf >= 0 && dSelf <= 7 && hDn >= SEA) {
                                double sumNbLand = 0.0;
                                int landNb = 0;
                                for (int d = 0; d < 8; d++) {
                                    double nh = InlandBasins.height(st, x + NEIGHBORS[d][0], z + NEIGHBORS[d][1]);
                                    if (nh >= SEA) {
                                        sumNbLand += nh;
                                        landNb++;
                                    }
                                }
                                divergentSummit = landNb >= 5 && (h - sumNbLand / landNb) >= 26.0;
                            }
                            perennial = !divergentSummit;
                        }
                    }
                    double flatW = 1.0 - HydroState.sstep01(dhDown / 4.5);
                    double qFlash = Math.max(0.0, qFlashIn * (0.90 - 0.38 * flatW) - 0.35 * flatW * (1.0 - fSlope * 0.5));
                    if (!perennial && hasUpPerennial) qFlash = Math.max(qFlash, q);
                    pair = new double[]{q, sed, perennial ? 1.0 : 0.0, 0.0, qFlash, qIce, qIceModOut, glacierMeltQ};
                }
                localQS.put(k, pair);
                st.qSed.put(k, pair);
                onStack.remove(k);
                continue;
            }
            if (onStack.containsKey(k) || localQS.containsKey(k)) continue;
            double[] cachedNode = st.qSed.get(k);
            if (cachedNode != null) {
                localQS.put(k, cachedNode);
                continue;
            }
            double hx = InlandBasins.height(st, x, z);
            if (hx >= SEA && !drainsRaw(st, x, z)) {
                double fl = fillLevel(st, x, z);
                if (MacroLakes.isLakeCell(st, x, z, hx, fl)) {
                    HydroState.BasinBalance eb = MacroLakes.lakeBasinBalance(st, x, z, fl);
                    boolean isSpill = !eb.dry() && eb.qOut() > 0.0 && HydroState.rawKey(x, z) == eb.spillKey();
                    double[] pair = isSpill
                        ? new double[]{eb.qOut(), eb.sedOut(), eb.qOut() >= SUSTAIN_Q ? 1.0 : 0.0, 0.0, 0.0, eb.qIceOut(), 0.0, 0.0}
                        : new double[]{0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0};
                    localQS.put(k, pair);
                    st.qSed.put(k, pair);
                    continue;
                }
            }
            onStack.put(k, Boolean.TRUE);
            int inMask = 0;
            for (int d = 0; d < 8; d++) {
                int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                if (!flowsInto(st, ux, uz, x, z)) continue;
                inMask |= 1 << d;
            }
            stack.push(new long[]{x, z, 1, inMask});
            for (int d = 0; d < 8; d++) {
                if ((inMask & (1 << d)) == 0) continue;
                int ux = x + NEIGHBORS[d][0], uz = z + NEIGHBORS[d][1];
                long uk = HydroState.key(ux, uz);
                if (localQS.containsKey(uk) || onStack.containsKey(uk)) continue;
                double[] ukQS = st.qSed.get(uk);
                if (ukQS != null) {
                    localQS.put(uk, ukQS);
                } else {
                    stack.push(new long[]{ux, uz, 0, 0});
                }
            }
        }
        if (st.qSed.size() > CACHE_MAX) {
            st.qSed.clear();
            st.marshCells.clear();
        }
        double[] rootQS = localQS.get(root);
        if (rootQS != null) return rootQS;
        double[] qs = st.qSed.get(root);
        if (qs != null) return qs;
        double[] cc0 = cellClimate(st, cx, cz);
        return new double[]{(cc0[6] / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0};
    }

    /** (ux,uz) 是否经 D8 流向 (x,z)（其自身流量未解时才展开——已解格由合并阶段吸收）。 */
    static boolean upstreamOf(State st, int ux, int uz, int x, int z) {
        if (st.qSed.containsKey(HydroState.key(ux, uz))) return false;
        return flowsInto(st, ux, uz, x, z);
    }

    /** (ux,uz) 的流向指向 (x,z)？（100% 纯地形 route DAG，绝不反读流量或水位平衡，严格无环）。 */
    static boolean flowsIntoTopo(State st, int ux, int uz, int x, int z) {
        double h = InlandBasins.height(st, ux, uz);
        if (h < SEA) return false;
        Integer cachedD = st.d8Topo.get(HydroState.key(ux, uz));
        int d;
        if (cachedD != null) {
            d = cachedD;
        } else {
            if (drainsRaw(st, ux, uz) && h <= InlandBasins.height(st, x, z)) return false;
            d = d8Topo(st, ux, uz, h);
        }
        return d >= 0 && ux + NEIGHBORS[d][0] == x && uz + NEIGHBORS[d][1] == z;
    }

    static boolean flowsInto(State st, int ux, int uz, int x, int z) {
        double h = InlandBasins.height(st, ux, uz);
        if (h < SEA) return false;
        Integer cachedD = st.d8.get(HydroState.key(ux, uz));
        int d;
        if (cachedD != null) {
            d = cachedD;
        } else {
            if (drainsRaw(st, ux, uz) && h <= InlandBasins.height(st, x, z)) return false;
            d = d8(st, ux, uz, h);
        }
        return d >= 0 && ux + NEIGHBORS[d][0] == x && uz + NEIGHBORS[d][1] == z;
    }

    static double median5(double a, double b, double c, double d, double e) {
        if (a > b) { double t = a; a = b; b = t; }
        if (c > d) { double t = c; c = d; d = t; }
        if (a > c) { double t = a; a = c; c = t; t = b; b = d; d = t; }
        a = e;
        if (a > b) { double t = a; a = b; b = t; }
        if (a > c) { double t = a; a = c; c = t; t = b; b = d; d = t; }
        return b < c ? b : c;
    }

    /** 统一 512m 气候与物理 Fu–Budyko 水量平衡缓存：{pClim, rNorm, tCell, pMm, petMm, amp, runoffMm}。 */
    static double[] cellClimate(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        double[] cached = st.cellp.get(k);
        if (cached != null) return cached;
        double cxX = HydroState.cellCenter(cx), cxZ = HydroState.cellCenter(cz);
        double hRaw = MacroTerrain.height(cxX, cxZ);
        double[] wb = HydroState.cmemo(st).wbOut;
        MacroClimate.waterBalanceMmInto(cxX, cxZ, hRaw, wb);
        double pClim = MacroClimate.precipitation(cxX, cxZ);
        double rNorm = Math.max(0.0, Math.min(1.0, wb[2] / MacroClimate.HYDRO_MM_UNIT));
        double[] res = new double[]{pClim, rNorm, wb[3], wb[0], wb[1], wb[4], wb[2]};
        if (st.cellp.size() > CACHE_MAX) st.cellp.clear();
        double[] prev = st.cellp.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    static double precip(State st, int cx, int cz) {
        return cellClimate(st, cx, cz)[0];
    }

    static double cellTemp(State st, int cx, int cz) {
        return cellClimate(st, cx, cz)[2];
    }

    /** 供小溪/干沟按粗格复用已缓存的物理 Fu–Budyko 归一径流（R_mm / HYDRO_MM_UNIT ∈ [0, 1]，用于撒点密度）。 */
    public static double cellRunoffP(int cx, int cz) {
        return runoffP(HydroState.state(), cx, cz);
    }

    /** 供小溪物理流量计算用的无截断 Fu–Budyko 径流比（R_mm / HYDRO_MM_UNIT，保留热带雨林 ~3.0 至旱地 ~0.10 的真实分化）。 */
    public static double cellRunoffRaw(int cx, int cz) {
        return cellClimate(HydroState.state(), cx, cz)[6] / MacroClimate.HYDRO_MM_UNIT;
    }

    /** 供小溪按粗格复用已缓存的气候降水（不含山地产流）。 */
    public static double cellClimP(int cx, int cz) {
        return precip(HydroState.state(), cx, cz);
    }

    static double runoffP(State st, int cx, int cz) {
        return cellClimate(st, cx, cz)[1];
    }

    /** 兼容签名：Wave 3B 起退役融雪外加水量叠加（高山仅因低温低 PET 自然提高 Fu–Budyko 产流比），固定返回 0。 */
    public static double mountainRunoff(double x, double z) {
        return 0.0;
    }

    static HCell store(State st, HCell c, int cx, int cz) {
        if (st.cells.size() > CACHE_MAX) st.cells.clear();
        st.cells.putIfAbsent(HydroState.key(cx, cz), c);
        return c;
    }

}
