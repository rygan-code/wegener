package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.CompletableFuture;
import static com.wegener.hydro.MacroHydro.*;

/**
 * River/wash piece geometry, 7x7 window & 16x16 chunk piece AABB culling, channel lookup,
 * mouths, waterfalls, river islands, tributary confluences, and river topology audits.
 */
final class ChannelNetwork {
    private ChannelNetwork() {}

    /** 16×16 区块级河段 AABB 空间剔除缓存（保持原始 WIN_OFFSETS 顺序以确保平局位精确一致）。 */
    static Piece[] chunkPieces(State st, HydroState.CMemo m, int chunkX, int chunkZ) {
        long ck = HashKeys.of(chunkX, chunkZ);
        int slot = (chunkX * 31 + chunkZ) & 15;
        Piece[] cached = m.cpV[slot];
        if (cached != null && m.cpK[slot] == ck) return cached;
        Piece[] win = window(st, chunkX >> 5, chunkZ >> 5);
        Piece[] res;
        if (win.length == 0) {
            res = NO_PIECES;
        } else {
            double x0 = chunkX * 16.0, x1 = x0 + 16.0;
            double z0 = chunkZ * 16.0, z1 = z0 + 16.0;
            int cnt = 0;
            for (Piece pc : win) {
                double ox = Math.max(0.0, Math.max(pc.ownerMinX - x1, x0 - pc.ownerMaxX));
                double oz = Math.max(0.0, Math.max(pc.ownerMinZ - z1, z0 - pc.ownerMaxZ));
                if (Math.max(ox, oz) >= 1520.0) continue;
                double ubx = Math.max(0.0, Math.max(pc.bMinX - x1, x0 - pc.bMaxX));
                double ubz = Math.max(0.0, Math.max(pc.bMinZ - z1, z0 - pc.bMaxZ));
                double maxD0 = 1.000001 * pc.vMaxBound;
                if (ubx * ubx + ubz * ubz >= maxD0 * maxD0) continue;
                cnt++;
            }
            if (cnt == 0) {
                res = NO_PIECES;
            } else if (cnt == win.length) {
                res = win;
            } else {
                res = new Piece[cnt];
                int j = 0;
                for (Piece pc : win) {
                    double ox = Math.max(0.0, Math.max(pc.ownerMinX - x1, x0 - pc.ownerMaxX));
                    double oz = Math.max(0.0, Math.max(pc.ownerMinZ - z1, z0 - pc.ownerMaxZ));
                    if (Math.max(ox, oz) >= 1520.0) continue;
                    double ubx = Math.max(0.0, Math.max(pc.bMinX - x1, x0 - pc.bMaxX));
                    double ubz = Math.max(0.0, Math.max(pc.bMinZ - z1, z0 - pc.bMaxZ));
                    double maxD0 = 1.000001 * pc.vMaxBound;
                    if (ubx * ubx + ubz * ubz >= maxD0 * maxD0) continue;
                    res[j++] = pc;
                }
            }
        }
        m.cpK[slot] = ck;
        m.cpV[slot] = res;
        return res;
    }

    /** 本列河槽：遍历本格+8 邻格河段取最近（含蜿蜒侧摆）。0065 列缓存（0.25 格量化）。 */
    static Channel channelAt(double x, double z) {
        return channelAt(HydroState.state(), x, z, Double.NaN);
    }

    static Channel channelAt(State st, double x, double z) {
        return channelAt(st, x, z, Double.NaN);
    }

    static Channel channelAt(State st, double x, double z, double h1pre) {
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        HydroState.CMemo m = HydroState.cmemo(st);
        int slot = HydroState.slot128(qx, qz);
        Object mc = m.chV[slot];
        if (mc != null && m.chQx[slot] == qx && m.chQz[slot] == qz) return mc instanceof Channel cc ? cc : null;
        if (MacroHydro.pieceSink == null) {
            Piece[] cp = chunkPieces(st, m, (int) (qx >> 6), (int) (qz >> 6));
            if (cp.length == 0) {
                m.chQx[slot] = qx; m.chQz[slot] = qz; m.chV[slot] = HydroState.NULL_MARK;
                return null;
            }
            long k = HashKeys.of(qx, qz);
            Object cached = st.getChcol(k);
            if (cached == null) {
                double sx = qx * 0.25, sz = qz * 0.25;
                Channel r = channelAtUncachedWithWarp(st, sx, sz, sx, sz, cp, (sx == x && sz == z) ? h1pre : Double.NaN);
                cached = r != null ? r : HydroState.NULL_MARK;
                st.putChcol(k, cached);
            }
            m.chQx[slot] = qx; m.chQz[slot] = qz; m.chV[slot] = cached;
            return cached instanceof Channel cc ? cc : null;
        }
        long k = HashKeys.of(qx, qz);
        Object cached = st.getChcol(k);
        if (cached == null) {
            double sx = qx * 0.25, sz = qz * 0.25;
            Channel r = channelAtUncached(st, sx, sz, (sx == x && sz == z) ? h1pre : Double.NaN);
            cached = r != null ? r : HydroState.NULL_MARK;
            st.putChcol(k, cached);
        }
        m.chQx[slot] = qx; m.chQz[slot] = qz; m.chV[slot] = cached;
        return cached instanceof Channel cc ? cc : null;
    }

    static Channel channelAtUncached(double x, double z) {
        return channelAtUncached(HydroState.state(), x, z, Double.NaN);
    }

    static Channel channelAtUncached(double x, double z, double h1pre) {
        return channelAtUncached(HydroState.state(), x, z, h1pre);
    }

    /** @param h1pre 本列原地形的预填值（NaN = 惰性求细地形，-∞ = 粗查询用平滑面）。 */
    static Channel channelAtUncached(State st, double x, double z, double h1pre) {
        Piece[] win = window(st, HydroState.cellX(x), HydroState.cellZ(z));
        return channelAtUncachedWithWarp(st, x, z, x, z, win, h1pre);
    }

    static Channel channelAtUncachedWithWarp(State st, double x, double z, double wx, double wz, Piece[] win, double h1pre) {
        Channel best = null;
        HydroState.CMemo m = HydroState.cmemo(st);
        double[] bz = m.bzOut;
        double[] h1q = m.h1Box;
        h1q[0] = h1pre;
        boolean coarse = h1pre == Double.NEGATIVE_INFINITY;
        for (Piece pc : win) best = consider(st, best, wx, wz, x, z, pc, bz, h1q, coarse);
        if (best == null || best.norm > 1) return null;
        for (Channel o = best; o != null; o = o.second) if (o.second != null && o.second.norm > 1) o.second = null;
        return best;
    }

    static final class RiverIsland {
        final double tCenter, halfT, wIslMax, alphaScour, scourMax, yOff, crestMax;
        RiverIsland(double tCenter, double halfT, double wIslMax, double alphaScour,
                    double scourMax, double yOff, double crestMax) {
            this.tCenter = tCenter;
            this.halfT = halfT;
            this.wIslMax = wIslMax;
            this.alphaScour = alphaScour;
            this.scourMax = scourMax;
            this.yOff = yOff;
            this.crestMax = crestMax;
        }
        double envAt(double t) {
            double us = (t - tCenter) / halfT;
            if (us <= -1.0 || us >= 1.0) return 0.0;
            double q = 1.0 - us * us;
            return Math.min(1.0, q * q * (1.0 - 0.15 * us));
        }
        double scourAt(double t) {
            double e = envAt(t);
            return e > 0.0 ? alphaScour * wIslMax * e : 0.0;
        }
    }

    /** 世界坐标直通（3B-3 已退役 390m 全局 warp，保留签名兼容测试探针）。 */
    static double[] unwarp(State st, double wx, double wz) {
        return new double[]{wx, wz};
    }

    /**
     * 0080u 粗格 (cx,cz) 的入海口：{真实 x, z, 流向 dx, dz, 流量}；不是入海格或河道没穿过海岸线 → null。
     */
    public static double[] mouthAt(int cx, int cz) {
        State st = HydroState.state();
        long k = HydroState.key(cx, cz);
        double[] v = st.mouths.get(k);
        if (v == null) {
            v = NO_MOUTH;
            // 内陆格（3×3 粗格都高出海平面 20 以上）不会有入海点，免建窗口（W5 冷启动）
            boolean near = false;
            for (int dz = -1; dz <= 1 && !near; dz++) for (int dx = -1; dx <= 1; dx++) if (InlandBasins.height(st, cx + dx, cz + dz) < SEA + 20) { near = true; break; }
            HCell c = near ? HydroSolver.cell(st, cx, cz) : null;
            if (c != null && c.river && !c.wash) {
                for (Piece pc : cellPieces(st, cx, cz)) {
                    if (pc.c != c || pc.mouth == null || (pc.taper != 0 && pc.taper != 3)) continue;   // 含独立入海口 taper=3
                    double qMouth = Math.max(0.0, c.q);
                    double endX = pc.mouth[0], endZ = pc.mouth[1], endTx = pc.mouth[2], endTz = pc.mouth[3];
                    double endHw = Discharge.halfWidth(qMouth);
                    if (pc.pl != null && pc.pl.xs.length >= 2) {
                        int nPl = pc.pl.xs.length;
                        double[] rEnd = unwarp(st, pc.pl.xs[nPl - 1], pc.pl.zs[nPl - 1]);
                        double[] rPrev = unwarp(st, pc.pl.xs[nPl - 2], pc.pl.zs[nPl - 2]);
                        endX = rEnd[0];
                        endZ = rEnd[1];
                        double tdx = rEnd[0] - rPrev[0], tdz = rEnd[1] - rPrev[1];
                        double tl = HydroState.hypotFast(tdx, tdz);
                        if (tl > 1e-6) {
                            endTx = tdx / tl;
                            endTz = tdz / tl;
                        }
                        double qEnd = Math.max(0.0, MeanderEngine.qAt(1.0, pc.q0, pc.q1, pc.q2, pc.jn));
                        double fwEnd = pc.mouthFlareAt(1.0);
                        double lvEnd = Double.isFinite(pc.l2) ? pc.l2 : SEA;
                        double[] wd = new double[3];
                        evalPieceHydraulics(pc, 1.0, qEnd, 0.0, lvEnd, 1.0 - pc.pl.lw2, 0.0, 0.0, fwEnd, 0.0, true, wd);
                        endHw = Math.max(1.5, wd[0] + (pc.island != null ? pc.island.scourAt(1.0) : 0.0));
                    }
                    v = new double[]{pc.mouth[0], pc.mouth[1], pc.mouth[2], pc.mouth[3], qMouth, HydroSolver.cellSedFlux(cx, cz),
                        endX, endZ, endTx, endTz, endHw};
                    break;
                }
            }
            if (st.mouths.size() > CACHE_MAX) st.mouths.clear();
            st.mouths.put(k, v);
        }
        return v == NO_MOUTH ? null : v;
    }

    /** 入湖口几何：{mouthX, mouthZ, dirX, dirZ, q, sedFlux, lakeLevel}，非入湖河段返回 null。 */
    public static double[] lakeMouthAt(int cx, int cz) {
        State st = HydroState.state();
        long k = HydroState.key(cx, cz);
        double[] v = st.lakeMouths.get(k);
        if (v == null) {
            v = NO_MOUTH;
            if (MacroLakes.wetBoxesAt(st, cx, cz).length > 0 || InlandBasins.hasEnclosedBasinNear(st, cx, cz)) {
                HCell c = HydroSolver.cell(st, cx, cz);
                if (c != null && c.river && !c.wash && !c.lake && !c.dryLake && c.q > 0.0) {
                    for (Piece pc : cellPieces(st, cx, cz)) {
                        if (pc.c != c || pc.wash || pc.offshore || c.dir < 0 || pc.pl == null
                                || (pc.taper != 0 && pc.taper != 3)) continue;
                        int nx = pc.outCx, nz = pc.outCz;
                        if (nx == Integer.MIN_VALUE || nz == Integer.MIN_VALUE) continue;
                        Object targetLk = MacroLakes.resolveTargetWetLake(st, nx, nz);
                        double lakeLv = targetLk != null ? MacroLakes.targetLakeLevel(targetLk) : Double.NaN;
                        if (!Double.isFinite(lakeLv)) continue;
                        double tCross = -1.0;
                        // 统一锚点：优先直接复用 Piece 构造期基于 16m FineLakeBasin 精准湿湖岸求得的 lakeEntryT，彻底消除与粗扫双锚点脱节
                        if (pc.lakeEntryT < 0.999) {
                            tCross = Math.max(0.02, Math.min(0.96, pc.lakeEntryT));
                        } else {
                            double[] w0 = MeanderEngine.polyAt(pc.pl, 0.0), r0 = unwarp(st, w0[0], w0[1]);
                            double h0 = HydroState.preHydroHeight(r0[0], r0[1]);
                            if (h0 <= lakeLv) {
                                tCross = 0.15;
                            } else {
                                double prevT = 0.0, hPrev = h0;
                                for (int s = 1; s <= 8; s++) {
                                    double curT = s / 8.0;
                                    double[] wCur = MeanderEngine.polyAt(pc.pl, curT), rCur = unwarp(st, wCur[0], wCur[1]);
                                    double hCur = HydroState.preHydroHeight(rCur[0], rCur[1]);
                                    if (hCur <= lakeLv) {
                                        double lo = prevT, hi = curT;
                                        for (int b = 0; b < 8; b++) {
                                            double mid = 0.5 * (lo + hi);
                                            double[] wm = MeanderEngine.polyAt(pc.pl, mid), rm = unwarp(st, wm[0], wm[1]);
                                            if (HydroState.preHydroHeight(rm[0], rm[1]) > lakeLv) lo = mid; else hi = mid;
                                        }
                                        tCross = 0.5 * (lo + hi);
                                        break;
                                    }
                                    prevT = curT;
                                    hPrev = hCur;
                                }
                                if (tCross < 0.0 && hPrev <= lakeLv + 3.5) tCross = 0.90;
                            }
                        }
                        if (tCross < 0.0) continue;
                        double[] wc = MeanderEngine.polyAt(pc.pl, tCross), rc = unwarp(st, wc[0], wc[1]);
                        double tA = Math.max(0.0, tCross - 0.03), tB = Math.min(1.0, tCross + 0.03);
                        double[] wa = MeanderEngine.polyAt(pc.pl, tA), ra = unwarp(st, wa[0], wa[1]);
                        double[] wb = MeanderEngine.polyAt(pc.pl, tB), rb = unwarp(st, wb[0], wb[1]);
                        double dx = rb[0] - ra[0], dz = rb[1] - ra[1];
                        double len = HydroState.hypotFast(dx, dz);
                        if (len < 1e-4) {
                            dx = nx - cx; dz = nz - cz;
                            len = Math.max(1e-6, HydroState.hypotFast(dx, dz));
                        }
                        double dux = dx / len, duz = dz / len;
                        // 实测离岸 48m 与 88m 处湖盆真实水深（避开近岸浅坡，用于无量纲可容空间比 Λ = h_lake / D_river 驱动深/浅湖端元分化）
                        double d1 = Math.max(0.5, lakeLv - HydroState.preHydroHeight(rc[0] + 48.0 * dux, rc[1] + 48.0 * duz));
                        double d2 = Math.max(0.5, lakeLv - HydroState.preHydroHeight(rc[0] + 88.0 * dux, rc[1] + 88.0 * duz));
                        double lakeDepth = 0.40 * d1 + 0.60 * d2;
                        double[] hydEntry = new double[4];
                        double qEntry = Math.max(0.0, MeanderEngine.qAt(tCross, pc.q0, pc.q1, pc.q2, pc.jn));
                        double reliefEntry = 1.0 - ((1.0 - tCross) * (1.0 - tCross) * pc.pl.lw0
                            + 2.0 * tCross * (1.0 - tCross) * pc.pl.lw1 + tCross * tCross * pc.pl.lw2);
                        evalPieceHydraulics(pc, tCross, qEntry, 0.0, lakeLv, reliefEntry, 0.0, 0.0, pc.mouthFlareAt(tCross), 0.0, true, hydEntry);
                        double hwEntry = Math.max(3.0, hydEntry[0]);
                        v = new double[]{rc[0], rc[1], dux, duz, Math.max(0.0, c.q), HydroSolver.cellSedFlux(cx, cz), lakeLv, lakeDepth, hwEntry};
                        break;
                    }
                }
            }
            if (st.lakeMouths.size() > CACHE_MAX) st.lakeMouths.clear();
            double[] prev = st.lakeMouths.putIfAbsent(k, v);
            if (prev != null) v = prev;
        }
        return v == NO_MOUTH ? null : v;
    }

    /** 基于 Relief.geology 的无环基岩抗蚀硬度 ∈ [0, 1]（绝不回调 Geology.at 以防与 majorBaseLevel 成环）。 */
    static double rockHardnessAt(double x, double z) {
        double[] rg = com.wegener.terrain.Relief.geology(x, z);
        return Math.max(0.0, Math.min(1.0, (1.0 - rg[13]) * 0.72 + rg[12] * 0.18 + rg[15] * 0.15));
    }

    /** 跨粗格 C⁰ 连续平滑冲积纵坡（剥离集中瀑布落差 fallDrop ≥ 8.5 格，防止瀑布上下游 500 格错掐窄）。 */
    static double cellAlluvialSlope(State st, int cx, int cz) {
        HCell c = HydroSolver.cell(st, cx, cz);
        if (!c.river && !c.wash) return Discharge.S_REF;
        if (c.dir < 0 || c.dir > 7) return Discharge.S_MIN;
        int nx = cx + NEIGHBORS[c.dir][0], nz = cz + NEIGHBORS[c.dir][1];
        double lvC = (c.river && !c.wash) ? HydroSolver.cellLevelPass2(st, cx, cz)
            : (Double.isFinite(c.level) ? c.level : InlandBasins.height(st, cx, cz));
        HCell dn = HydroSolver.cell(st, nx, nz);
        double lvDn = dn.lake ? dn.level : (dn.dir == -1
            ? (Double.isFinite(dn.level) ? dn.level : SEA)
            : ((dn.river && !dn.wash) ? HydroSolver.cellLevelPass2(st, nx, nz)
                : (Double.isFinite(dn.level) ? dn.level : InlandBasins.height(st, nx, nz))));
        double dh = Math.max(0.0, lvC - lvDn);
        double wfFrac = 0.75 * HydroState.sstep01((dh - 8.5) / 4.5);
        double dist = (c.dir & 1) == 1 ? CELL * 1.41421356237 : (double) CELL;
        return (dh * (1.0 - wfFrac)) / dist;
    }

    static void evalVegWetFromPT(double p, double t, double lv, double lw, double[] out2) {
        out2[0] = HydroState.sstep01((p - 0.14) / 0.34) * HydroState.sstep01((t + 4.0) / 10.0);
        double hRef = Double.isFinite(lv) ? lv : SEA;
        out2[1] = HydroState.sstep01((p - 0.38) / 0.32) * lw * HydroState.sstep01((t + 1.0) / 8.0) * (1.0 - HydroState.sstep01((hRef - SEA - 18.0) / 24.0));
    }

    /** 河源端向后距罚权重：普通河源柔顺收尖、喀斯特/冰川河源中度护头、非河源/喀斯特复出维持常规截断。 */
    static double headBackFactor(Piece pc) {
        if (!pc.isHead || pc.karstResurg) return 0.85;
        if (pc.headTaperWidth) return 0.25;
        return pc.karstHead ? 0.45 : 0.40;
    }

    /** 河源端半圆帽前向裕量：保护普通/冰川/喀斯特源头湿水面不被 backPlane 切平导致坡积与起伏侵入。 */
    static double headTipPad(Piece pc, double dRaw) {
        if (!pc.isHead || pc.karstResurg) return 0.0;
        double tipScale = pc.headTaperWidth ? 0.85 : (pc.karstHead ? 0.55 : (pc.glacialPortal ? 0.50 : 0.85));
        double hwHeadTip = Math.max(Discharge.HW0, Discharge.halfWidth(pc.q0) * tipScale);
        double maxPad = pc.headTaperWidth ? 4.5 : (pc.karstHead ? 3.0 : 3.5);
        return Math.min(maxPad, 0.85 * hwHeadTip) * (1.0 - HydroState.sstep01(Math.max(0.0, dRaw - hwHeadTip) / 6.0));
    }

    /** 唯一共享的完整 Manning 明渠连续性求值器：{halfWidth, thalwegDepth, meanDepth}。 */
    static void evalPieceHydraulics(Piece pc, double t, double q, double fj, double lv, double relief,
                                            double fallSteep, double locFallSlope, double fw, double poolWid,
                                            boolean applyHeadTaper, double[] outWD) {
        double a0 = (1.0 - t) * (1.0 - t), a1 = 2.0 * t * (1.0 - t), a2 = t * t;
        double s = Math.max(0.0, a0 * pc.s0 + a1 * pc.s1 + a2 * pc.s2);
        if (pc.fallDrop > 0.0 && locFallSlope > 0.0) {
            double lipU = (t - pc.fallT) / Math.max(0.015, pc.fallHw);
            if (Math.abs(lipU) < 1.0) {
                double lipBell = 1.0 - lipU * lipU;
                s += 0.35 * locFallSlope * lipBell * lipBell;
            }
        }
        double rh = a0 * pc.rh0 + a1 * pc.rh1 + a2 * pc.rh2;
        double sf = a0 * pc.sf0 + a1 * pc.sf1 + a2 * pc.sf2;
        double veg = a0 * pc.veg0 + a1 * pc.veg1 + a2 * pc.veg2;
        double wet = a0 * pc.wet0 + a1 * pc.wet1 + a2 * pc.wet2;
        double n = Discharge.bedRoughness(s, rh, wet, q);
        double rW = Discharge.aspectRatioRW(rh, sf, veg);
        Discharge.manningWidthAndMeanDepth(q, s, n, rW, outWD);
        double wAlluv = outWD[0];
        double dMean = outWD[1];
        if (fj > 1e-4) {
            double fjC = Math.min(1.0, fj);
            wAlluv += (Discharge.halfWidth(q) - wAlluv) * fjC;
            dMean += (Discharge.baseMeanDepth(q) - dMean) * fjC;
        }
        double wsSup = 26.0 * HydroState.sstep01((sf - 10.0) / 70.0);
        double hLvl = Double.isFinite(lv) ? lv : SEA;
        double brEnv = (1.0 - HydroState.sstep01(fj / 0.08)) * HydroState.sstep01((wsSup - 6.0) / 14.0)
            * (1.0 - HydroState.sstep01((relief - 0.75) / 0.10)) * HydroState.sstep01((wAlluv - 5.5) / 2.5)
            * HydroState.sstep01((hLvl - SEA - 8.0) / 8.0) * (1.0 - fallSteep) * (1.0 - HydroState.sstep01((s - 0.012) / 0.018));
        double wBraid = wAlluv * (1.0 + 0.22 * brEnv);
        double headScale = 1.0;
        if (applyHeadTaper && pc.isHead && !pc.karstResurg) {
            if (pc.headTaperWidth) {
                headScale = 0.85 + 0.15 * HydroState.sstep01(t / 0.16);
                if (t < 0.14) {
                    dMean *= 0.92 + 0.08 * HydroState.sstep01(t / 0.14);
                }
            } else {
                double arcLen = (pc.pl != null && pc.pl.arcLen > 1.0) ? pc.pl.arcLen : 260.0;
                double flareDist = pc.karstHead ? 28.0 : 38.0;
                double dtFlare = Math.min(pc.karstHead ? 0.24 : 0.30, flareDist / arcLen);
                double uFlare = HydroState.sstep01(t / Math.max(1e-4, dtFlare));
                double minScale = pc.karstHead ? 0.55 : (pc.glacialPortal ? 0.50 : 0.85);
                headScale = minScale + (1.0 - minScale) * uFlare;
                if (t < dtFlare && minScale < 0.999) {
                    double minDepth = pc.karstHead ? 0.88 : 0.85;
                    dMean *= minDepth + (1.0 - minDepth) * uFlare;
                }
            }
        }
        outWD[0] = Math.max(Discharge.HW0, wBraid * fw * headScale) + poolWid;
        outWD[1] = Discharge.thalwegDepth(dMean);
        outWD[2] = dMean;
    }

    /** 沿折线参数 t 的 3 点平滑有符号曲率（零分配，保证 rLoc 与河心洲曲率判别 C0/C1 连续）。 */
    static double polySmoothKapAt(Poly pl, double t) {
        if (pl == null || pl.kap == null || pl.kap.length == 0) return 0.0;
        int last = pl.kap.length - 1;
        if (last == 0) return pl.kap[0];
        double f = Math.max(0.0, Math.min(last, t * last));
        int i = Math.min(last - 1, (int) f);
        double u = f - i;
        double k0 = 0.25 * pl.kap[Math.max(0, i - 1)] + 0.50 * pl.kap[i] + 0.25 * pl.kap[Math.min(last, i + 1)];
        double k1 = 0.25 * pl.kap[i] + 0.50 * pl.kap[i + 1] + 0.25 * pl.kap[Math.min(last, i + 2)];
        return k0 + (k1 - k0) * u;
    }

    /** 顶点切向线性插值有符号横向坐标（在共享折线顶点 (k-1,1)/(k,0) 严格逐位一致，根除河心洲顶点折痕）。 */
    static double smoothSignedSide(Poly pl, int bi, double bu, double wx, double wz, double cpx, double cpz) {
        double[] xs = pl.xs, zs = pl.zs;
        int last = xs.length - 1;
        if (last < 1) return 0.0;
        int i0 = Math.max(0, Math.min(last - 1, bi));
        int i1 = i0 + 1;
        double tx0 = xs[Math.min(last, i0 + 1)] - xs[Math.max(0, i0 - 1)];
        double tz0 = zs[Math.min(last, i0 + 1)] - zs[Math.max(0, i0 - 1)];
        double l0 = HydroState.hypotFast(tx0, tz0);
        if (l0 > 1e-9) { tx0 /= l0; tz0 /= l0; } else { tx0 = 1.0; tz0 = 0.0; }
        double tx1 = xs[Math.min(last, i1 + 1)] - xs[Math.max(0, i1 - 1)];
        double tz1 = zs[Math.min(last, i1 + 1)] - zs[Math.max(0, i1 - 1)];
        double l1 = HydroState.hypotFast(tx1, tz1);
        if (l1 > 1e-9) { tx1 /= l1; tz1 /= l1; } else { tx1 = tx0; tz1 = tz0; }
        double tx = tx0 + (tx1 - tx0) * bu;
        double tz = tz0 + (tz1 - tz0) * bu;
        double tl = HydroState.hypotFast(tx, tz);
        if (tl <= 1e-9) return 0.0;
        return (tx * (wz - cpz) - tz * (wx - cpx)) / tl;
    }

    /**
     * 0.8.1 第一性原理局部宽深比调制（弯道深潭–过渡浅滩 + 岩性束放 + 守恒双岸微非对称）：
     * 严格保持 Manning 明渠输水能力 W · D̄^(5/3) 守恒（rSec ∈ [0.84, 1.22]，wL+wR = 2·wSec），
     * 并在段端 t=0,1 平滑归 1 保证 512m 跨格 C0/C1 连续性。out4 = {wMod, depthMod, dMeanMod, wSec}。
     */
    static void evalReachModulation(State st, Piece pc, double t, double wBase, double dMeanBase,
                                            double fj, double fallSteep, double rhLoc, double signedY, double[] out4) {
        double endW = HydroState.sstep01(t / 0.14) * (1.0 - HydroState.sstep01((t - 0.86) / 0.14));
        double modGate = endW * (1.0 - Math.min(1.0, fj)) * (1.0 - Math.min(1.0, fallSteep));
        if (modGate <= 1e-4 || pc.wash || pc.pl == null || pc.pl.xs.length < 2) {
            out4[0] = wBase;
            out4[1] = Discharge.thalwegDepth(dMeanBase);
            out4[2] = dMeanBase;
            out4[3] = wBase;
            return;
        }
        int last = pc.pl.xs.length - 1;
        double f = Math.max(0.0, Math.min(last, t * last));
        int idx = Math.min(last - 1, (int) f);
        double uf = f - idx;
        double ptX = pc.pl.xs[idx] + (pc.pl.xs[idx + 1] - pc.pl.xs[idx]) * uf;
        double ptZ = pc.pl.zs[idx] + (pc.pl.zs[idx + 1] - pc.pl.zs[idx]) * uf;

        double kapAbs = Math.abs(polySmoothKapAt(pc.pl, t));
        double kw = kapAbs * wBase;
        double curvTerm = 0.13 * (1.0 - 2.0 * HydroState.sstep01((kw - 0.03) / 0.25));

        double nLon = HydroState.valueNoise(st.seed ^ 0x1D77L, ptX, ptZ, 76.0);
        double hardGate = -0.12 * HydroState.sstep01((rhLoc - 0.45) / 0.40);
        double softCove = 0.11 * (1.0 - HydroState.sstep01((rhLoc - 0.15) / 0.35)) * (0.5 + 0.5 * nLon);
        double rawSec = 1.0 + (curvTerm + hardGate + softCove + 0.05 * nLon) * modGate;
        double rSec = Math.max(0.84, Math.min(1.22, rawSec));

        double islDamp = pc.island != null ? (1.0 - pc.island.envAt(t)) : 1.0;
        double asymAmp = 0.04 * modGate * islDamp * HydroState.sstep01((wBase - 2.3) / 1.5);
        if (wBase >= 2.2) {
            double rMinNav = 2.2 / Math.max(1e-6, wBase * (1.0 - asymAmp));
            if (rSec < rMinNav) rSec = rMinNav;
        } else {
            if (rSec < 1.0) rSec = 1.0;
        }
        double wSec = wBase * rSec;
        double dMeanMod = dMeanBase * Math.pow(rSec, -0.6);
        double rBank = 1.0;
        if (asymAmp > 1e-4) {
            double nAsym = HydroState.valueNoise(st.seed ^ 0xA51BL, ptX, ptZ, 52.0);
            double sSign = Math.tanh(signedY / Math.max(2.0, 0.35 * wSec));
            rBank = 1.0 + asymAmp * nAsym * sSign;
        }
        out4[0] = Math.max(Discharge.HW0, wSec * rBank);
        out4[1] = Discharge.thalwegDepth(dMeanMod);
        out4[2] = dMeanMod;
        out4[3] = wSec;
    }

    /** 0.8.1 低地宽缓大河植被河心洲判定（Parker 宽深比洲汊分裂 + 低切应力植被稳定判据 + Manning 1.08× 外岸冲刷扩容）。 */
    static RiverIsland computeRiverIsland(State st, Piece pc, double tMid, double pMid, double wMaxCore, double tm) {
        if (pc.wash || pc.offshore || pc.losingEnd || pc.taper != 0 || pc.est != 0.0
                || !Double.isNaN(tm) || pc.deltaBranched || pc.karstResurg || pc.dnKarst
                || pc.fallDrop > 0.0 || pc.segSlope >= 0.007
                || Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)
                || Math.min(pc.l0, Math.min(pc.l1, pc.l2)) <= SEA + 1.5
                || tMid < 4.0 || pMid < 0.25
                || wMaxCore < 11.5 || pc.pl == null || pc.pl.arcLen < 120.0) {
            return null;
        }
        double pChance = 0.48 + 0.24 * HydroState.sstep01((wMaxCore - 13.0) / 10.0);
        if (HydroState.hash01(st.seed ^ 0x151A2DL, pc.ownerCx, pc.ownerCz) > pChance) return null;

        // 先做零地形查询的廉价水力/曲率预筛，按低曲率评分降序只对最优候选做 preHydroHeight/气候/湖泊校验
        final double[] tCands = {0.26, 0.34, 0.42, 0.50, 0.58, 0.66, 0.74};
        final int nc = tCands.length;
        double[] cScore = new double[nc], cT = new double[nc], cHalfT = new double[nc];
        double[] cW = new double[nc], cWIsl = new double[nc], cKap = new double[nc], cLv = new double[nc];
        int nValid = 0;
        double[] hyd = new double[3];
        final double alphaScour = 1.08;
        for (double tc : tCands) {
            double lvC = pc.nonFallLevelAt(tc);
            if (!Double.isFinite(lvC) || lvC <= SEA + 1.5) continue;
            double qC = Math.max(0.0, MeanderEngine.qAt(tc, pc.q0, pc.q1, pc.q2, pc.jn));
            double relC = 1.0 - ((1.0 - tc) * (1.0 - tc) * pc.pl.lw0 + 2.0 * tc * (1.0 - tc) * pc.pl.lw1 + tc * tc * pc.pl.lw2);
            evalPieceHydraulics(pc, tc, qC, 0.0, lvC, relC, 0.0, 0.0, 1.0, 0.0, false, hyd);
            double wC = hyd[0];
            if (wC < 11.5) continue;
            double wIsl = Math.max(3.6, Math.min(8.5, 0.28 * wC));
            double halfLen = Math.min(0.32 * pc.pl.arcLen, 3.5 * wIsl);
            if (halfLen < 12.0) continue;
            double halfT = halfLen / Math.max(1.0, pc.pl.arcLen);
            if (tc - halfT < 0.12 || tc + halfT > 0.88) continue;
            if (pc.jn != null) {
                boolean jnClash = false;
                for (int k = 0; k + 1 < pc.jn.length; k += 2) {
                    if (Math.abs(tc - pc.jn[k]) < halfT + 0.10) { jnClash = true; break; }
                }
                if (jnClash) continue;
            }
            double kapS = polySmoothKapAt(pc.pl, tc);
            double kw = Math.abs(kapS) * wC;
            if (kw >= 0.35) continue;
            double score = (1.0 / (1.0 + 6.0 * kw)) * (0.85 + 0.15 * HydroState.sstep01((wC - 11.5) / 10.0));
            int pos = nValid++;
            while (pos > 0 && score > cScore[pos - 1]) {
                cScore[pos] = cScore[pos - 1]; cT[pos] = cT[pos - 1]; cHalfT[pos] = cHalfT[pos - 1];
                cW[pos] = cW[pos - 1]; cWIsl[pos] = cWIsl[pos - 1]; cKap[pos] = cKap[pos - 1]; cLv[pos] = cLv[pos - 1];
                pos--;
            }
            cScore[pos] = score; cT[pos] = tc; cHalfT[pos] = halfT;
            cW[pos] = wC; cWIsl[pos] = wIsl; cKap[pos] = kapS; cLv[pos] = lvC;
        }
        int last = pc.pl.xs.length - 1;
        for (int k = 0; k < nValid; k++) {
            double tc = cT[k], halfT = cHalfT[k], wC = cW[k], wIsl = cWIsl[k], lvC = cLv[k];
            double[] pt = MeanderEngine.polyAt(pc.pl, tc);
            double px = pt[0], pz = pt[1];
            if (MacroClimate.temperature(px, pz) < 4.0 || MacroClimate.precipitation(px, pz) < 0.25) continue;
            double lk = MacroLakes.nearWetLakeLevel(st, px, pz);
            if (Double.isFinite(lk) && lk >= lvC - 1.5) continue;
            double hMid = HydroState.preHydroHeight(px, pz);
            if (hMid < lvC + 0.35) continue;
            if (pc.canFjord && computeFjord(pc, px, pz, lvC, hMid, true) >= 0.05) continue;
            double[] pUp = MeanderEngine.polyAt(pc.pl, tc - halfT);
            double[] pDn = MeanderEngine.polyAt(pc.pl, tc + halfT);
            if (HydroState.preHydroHeight(pUp[0], pUp[1]) < lvC + 0.20 || HydroState.preHydroHeight(pDn[0], pDn[1]) < lvC + 0.20) continue;
            int idx = Math.max(1, Math.min(last - 1, (int) Math.round(tc * last)));
            double tx = pc.pl.xs[idx + 1] - pc.pl.xs[idx - 1];
            double tz = pc.pl.zs[idx + 1] - pc.pl.zs[idx - 1];
            double tl = HydroState.hypotFast(tx, tz);
            if (tl > 1e-6) {
                double nx = -tz / tl, nz = tx / tl;
                double bankR = wC + alphaScour * wIsl * 1.08 + 2.5;
                if (HydroState.preHydroHeight(px + nx * bankR, pz + nz * bankR) < lvC + 0.10
                        || HydroState.preHydroHeight(px - nx * bankR, pz - nz * bankR) < lvC + 0.10) {
                    continue;
                }
            }
            double scourMax = alphaScour * wIsl * 1.08;
            double yOffMag = Math.min(0.22 * wC, Math.max(1.2, (wC + 0.08 * wIsl) - 6.5));
            double offSign = Math.abs(cKap[k]) > 1e-4
                ? (cKap[k] > 0.0 ? 1.0 : -1.0)
                : (HydroState.hash01(st.seed ^ 0x151A3L, pc.ownerCx, pc.ownerCz) < 0.5 ? 1.0 : -1.0);
            double crestMax = 1.15 + 1.15 * HydroState.sstep01((wIsl - 3.6) / 4.9);
            return new RiverIsland(tc, halfT, wIsl, alphaScour, scourMax, offSign * yOffMag, crestMax);
        }
        return null;
    }

    /** Savenije 指数河口 / 溺谷喇叭口展宽系数（由波浪–产沙 Galloway 博弈与流量驱动；分汊三角洲同步压低 0.35×）。 */
    static double computeMouthEstScale(double[] mo, double q, double sedFlux, double est, double tm,
                                               boolean wash, double seaCliffW, boolean deltaBranched) {
        if (wash || Double.isNaN(tm) || mo == null) return est;
        double waveE = com.wegener.erosion.CoastalDynamics.mouthWaveEnergy(mo[0], mo[1], mo[2], mo[3]);
        double sedNorm = HydroState.sstep01((sedFlux - 12.0) / 83.0);
        double estuaryF = HydroState.sstep01((waveE - 0.25) / 0.42) * (1.0 - 0.65 * sedNorm);
        double wRef = Discharge.halfWidth(Math.max(0.0, q));
        double estBase = 0.42 + 0.96 / (1.0 + Math.pow(wRef / 16.0, 1.45));
        double rawScale = estBase * (1.0 + 0.42 * estuaryF) * (1.0 - HydroState.sstep01(seaCliffW / 0.40));
        if (deltaBranched) rawScale *= 0.35;
        double wPlainEst = Discharge.manningHalfWidth(Math.max(0.0, q), Discharge.S_MIN, Discharge.N_MIN, 1.15);
        double maxScale = Math.max(0.45, 92.0 / Math.max(1.0, wPlainEst) - 1.0);
        return Math.min(rawScale, maxScale);
    }

    /** 地质/地形耦合瀑布跌水坎判定 {fallDrop, fallT, fallHw, fallHwV, fallPoolT, poolDepthMax, poolWidthMax}。 */
    /**
     * 瀑布跌水冲刷深潭与潭口展宽（第一性原理 Veronese 1937 / Mason–Arumugam 1985 水力射流冲刷标度）：
     * {@code d_scour ∝ q_u^0.54 · H^0.225 · E(rockHard)}，取代旧版 73% 撞顶的固定 {@code min(9.0, 2.2+0.3*drop)}；
     * 经 C∞ 双曲软饱和（10→16 格）连续覆盖硬岩小瀑（~1.8 格）至软岩大瀑布（~12–14 格）。
     */
    private static double[] plungePoolScour(double drop, double qFlow, double rockHard) {
        double qEff = Math.max(1.0, qFlow);
        double wCrest = 1.2 + 2.95 * Math.pow(qEff, Discharge.HWE);
        double qUnit = qEff / Math.max(2.0, 2.0 * wCrest);
        double erod = 1.30 - 0.65 * Math.max(0.0, Math.min(1.0, rockHard));
        double dRaw = 3.2 * Math.pow(qUnit, 0.54) * Math.pow(Math.max(1.0, drop), 0.225) * erod;
        double pDep = dRaw <= 10.0 ? Math.max(1.2, dRaw) : (10.0 + 6.0 * (dRaw - 10.0) / (6.0 + (dRaw - 10.0)));
        double wRaw = 0.65 * pDep * (0.85 + 0.15 * erod);
        double pWid = wRaw <= 7.0 ? Math.max(1.0, wRaw) : (7.0 + 3.5 * (wRaw - 7.0) / (3.5 + (wRaw - 7.0)));
        return new double[]{pDep, pWid};
    }

    static double[] computeWaterfall(State st, Poly pl, double p1x, double p1z, double l0, double l1, double l2,
                                           boolean wash, boolean off, double tm, int taper, boolean isConfluenceTrib,
                                           boolean canFjord, double rockHard, double seaCliffW, double qMouth) {
        if (!wash && !off && !Double.isNaN(tm) && tm > 0.0 && seaCliffW >= 0.35 && qMouth < 45.0
                && Double.isFinite(l0) && l0 >= SEA + 7.5) {
            double drop = l0 - SEA;
            boolean shortMouth = tm < 0.22;
            double endT = shortMouth
                ? Math.max(0.032, Math.min(0.20, tm - 0.005))
                : Math.max(0.18, Math.min(0.95, tm - 0.015));
            double cliffCrestH = Math.max(SEA + 4.5, SEA + 0.35 * drop);
            final int NS = 10;
            double tScanLo = shortMouth ? Math.min(0.02, 0.25 * tm) : 0.10;
            for (int k = 0; k < NS; k++) {
                double tk = tScanLo + (tm - tScanLo) * k / (NS - 1.0);
                double[] p = MeanderEngine.polyAt(pl, tk);
                double[] rr = unwarp(st, p[0], p[1]);
                double hm = MacroTerrain.heightMacro(rr[0], rr[1]);
                if (k >= 1 && hm < cliffCrestH) {
                    endT = shortMouth
                        ? Math.max(0.032, Math.min(endT, tk))
                        : Math.max(0.18, Math.min(tm - 0.015, tk));
                    break;
                }
            }
            int pn2 = pl.xs.length;
            int iLo = Math.min(pn2 - 1, Math.max(0, (int) Math.floor((endT - 0.14) * (pn2 - 1))));
            int iHi = Math.min(pn2 - 1, Math.max(iLo + 1, (int) Math.ceil(endT * (pn2 - 1))));
            double locArc = 0.0;
            for (int k = iLo; k < iHi; k++) {
                double lx = pl.xs[k + 1] - pl.xs[k], lz = pl.zs[k + 1] - pl.zs[k];
                locArc += Math.sqrt(lx * lx + lz * lz);
            }
            double dtLoc = Math.max(1e-3, pl.ts[iHi] - pl.ts[iLo]);
            double dsDt = Math.max(60.0, locArc / dtLoc);
            double lMid = Double.isFinite(l1) ? l1 : 0.5 * (l0 + SEA);
            double lEnd = Double.isFinite(l2) ? l2 : SEA;
            double dlDtw = 2.0 * Math.max(Math.abs(lMid - l0), Math.abs(lEnd - lMid));
            double needHw = 0.5625 * dlDtw / (4.2 * dsDt);
            double maxHw = shortMouth
                ? Math.min(0.18, 0.48 * endT)
                : Math.min(0.18, 0.45 * (endT - 0.05));
            double fHw = shortMouth
                ? Math.max(Math.min(0.015, maxHw), Math.min(maxHw, needHw))
                : Math.max(0.04, Math.min(maxHw, needHw));
            double retreatBlocks = Math.max(12.0, Math.min(42.0,
                12.0 * Math.pow(Math.max(1.0, qMouth) / 10.0, 0.25)
                    * Math.sqrt(Math.max(7.5, drop) / 35.0)
                    * (1.25 - 0.60 * Math.max(0.0, Math.min(1.0, rockHard)))));
            double retreatT = Math.min(shortMouth ? 0.04 : 0.10, retreatBlocks / Math.max(80.0, pl.arcLen));
            double fCliffT = Math.min(0.96, endT);
            double fT = Math.max(shortMouth ? 0.02 : 0.12, endT - fHw - 0.55 * retreatT);
            double fHwV = Math.max(0.07, Math.min(0.24, fHw + 0.03));
            double fPoolT = Math.min(0.97, fT + Math.max(0.05, fHw + 0.02));
            double[] scour = plungePoolScour(drop, qMouth, rockHard);
            return new double[] {drop, fT, fHw, fHwV, fPoolT, scour[0], scour[1], fCliffT};
        }
        if (wash || off || !Double.isNaN(tm) || !Double.isFinite(l0) || !Double.isFinite(l2) || l2 < SEA + 1.5) return null;
        double drop = l0 - l2;
        if (drop < 8.5) return null;
        boolean hangCand = (isConfluenceTrib || taper == 1) && canFjord;
        if (drop < 12.0) {
            boolean faultCand = com.wegener.terrain.Relief.geology(p1x, p1z)[9] < 650.0;
            if (!hangCand && !faultCand && rockHard < 0.42) return null;
        }
        int pn = pl.xs.length;
        final int NS = 9;
        double[] hs = new double[NS], rx = new double[NS], rz = new double[NS], tsS = new double[NS];
        for (int k = 0; k < NS; k++) {
            double tk = 0.15 + 0.70 * k / (NS - 1.0);
            int idx = Math.min(pn - 1, Math.max(0, (int) Math.round(tk * (pn - 1))));
            double[] rr = unwarp(st, pl.xs[idx], pl.zs[idx]);
            rx[k] = rr[0]; rz[k] = rr[1]; tsS[k] = pl.ts[idx];
            hs[k] = MacroTerrain.heightMacro(rr[0], rr[1]);
        }
        double bestSlope = -1.0, bestScore = -1.0, fT = 0.5;
        boolean anyGeoTrig = hangCand;
        for (int k = 1; k < NS - 1; k++) {
            double abx = rx[k + 1] - rx[k - 1], abz = rz[k + 1] - rz[k - 1];
            double lenAB = Math.sqrt(abx * abx + abz * abz);
            if (lenAB < 1.0) continue;
            double slp = (hs[k - 1] - hs[k + 1]) / lenAB;
            boolean capTrig = com.wegener.terrain.Geology.strataHardness(rx[k], rz[k], hs[k - 1])
                            - com.wegener.terrain.Geology.strataHardness(rx[k], rz[k], hs[k + 1]) >= 0.26
                || rockHardnessAt(rx[k - 1], rz[k - 1]) - rockHardnessAt(rx[k + 1], rz[k + 1]) >= 0.14;
            boolean faultTrig = com.wegener.terrain.Relief.geology(rx[k], rz[k])[9] < 480.0;
            boolean geoTrig = hangCand || capTrig || faultTrig;
            if (geoTrig) anyGeoTrig = true;
            double score = slp * (1.0 + (geoTrig ? 0.55 : 0.0));
            if (score > bestScore) {
                bestScore = score;
                bestSlope = slp;
                fT = Math.max(0.25, Math.min(0.75, tsS[k]));
            }
        }
        boolean trigger = (drop >= 12.0 && (bestSlope >= 0.10 || drop >= 18.0))
            || (anyGeoTrig && drop >= 8.5 && bestSlope >= 0.065);
        if (!trigger) return null;
        // 溯源侵蚀跌坎后退：按流量、落差与岩性抗蚀度将跌水唇向崖壁内凹槽推退，外侧崖壁保持在 fCliffT >= fT，形成马蹄形嵌崖瀑布峡谷
        double retreatBlocks = Math.max(22.0, Math.min(78.0,
            18.0 * Math.pow(Math.max(1.0, qMouth) / 10.0, 0.30)
                * Math.sqrt(Math.max(8.5, drop) / 35.0)
                * (1.30 - 0.65 * Math.max(0.0, Math.min(1.0, rockHard)))));
        double retreatT = Math.min(0.16, retreatBlocks / Math.max(80.0, pl.arcLen));
        double fTScarp = fT;
        fT = Math.max(0.20, Math.min(0.75, fTScarp - 0.50 * retreatT));
        double fCliffT = Math.min(0.92, Math.max(fT + 0.03, fT + retreatT));
        int pn2 = pl.xs.length;
        int iLo = Math.min(pn2 - 1, Math.max(0, (int) Math.floor((fT - 0.10) * (pn2 - 1))));
        int iHi = Math.min(pn2 - 1, Math.max(iLo + 1, (int) Math.ceil((fT + 0.10) * (pn2 - 1))));
        double locArc = 0.0;
        for (int k = iLo; k < iHi; k++) {
            double lx = pl.xs[k + 1] - pl.xs[k], lz = pl.zs[k + 1] - pl.zs[k];
            locArc += Math.sqrt(lx * lx + lz * lz);
        }
        double dtLoc = Math.max(1e-3, pl.ts[iHi] - pl.ts[iLo]);
        double dsDt = Math.max(60.0, locArc / dtLoc);
        double lMid = Double.isFinite(l1) ? l1 : 0.5 * (l0 + l2);
        double dlDtw = 2.0 * Math.max(Math.abs(lMid - l0), Math.abs(l2 - lMid));
        double needHw = 0.5625 * dlDtw / (4.2 * dsDt);
        double maxHw = Math.min(0.20, Math.min(fT - 0.05, 0.95 - fT));
        double fHw = Math.max(0.035, Math.min(maxHw, needHw));
        double fHwV = Math.max(0.065, Math.min(0.24, fHw + 0.03));
        double fPoolT = Math.min(0.95, fT + Math.max(0.06, fHw + 0.025));
        double[] scour = plungePoolScour(drop, qMouth, rockHard);
        return new double[] {drop, fT, fHw, fHwV, fPoolT, scour[0], scour[1], fCliffT};
    }

    static double computeFjordSill(Piece pc, double fj, double t) {
        if (fj <= 0.15 || Double.isNaN(pc.tMouth)) return 0.0;
        double tSill = Math.max(0.15, pc.tMouth - 0.04);
        double u = (t - tSill) / 0.12;
        if (Math.abs(u) >= 1.0) return 0.0;
        double bell = 1.0 - u * u;
        return fj * bell * bell;
    }

    static double applyFjordSill(Piece pc, Channel ch, double fj, double t) {
        double sill = computeFjordSill(pc, fj, t);
        if (fj > 0.20 && !Double.isNaN(pc.tMouth) && ch.level <= SEA + 2.0) {
            double coastFjW = HydroState.sstep01((fj - 0.20) / 0.35) * (1.0 - HydroState.sstep01((ch.level - SEA - 0.5) / 1.5));
            double basinExtra = 2.2 * coastFjW * (1.0 - sill);
            double sillShoal = 1.0 - 0.52 * sill;
            ch.depth = Math.max(2.2, (ch.depth + basinExtra) * sillShoal);
        }
        return sill;
    }

    static final double[] NO_MOUTH = new double[0];

    static final double[] NO_HEADWATER = new double[0];

    static final Piece[] NO_PIECES = new Piece[0];

    /** 窗心粗格 (cx,cz) 的 7×7 窗内全部河段（缓存）。 */
    static Piece[] window(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Piece[] w = st.windows.get(k);
        if (w != null) return w;
        w = buildWindow(st, cx, cz);
        if (st.windows.size() > CACHE_MAX) st.windows.clear();
        Piece[] prev = st.windows.putIfAbsent(k, w);
        return prev != null ? prev : w;
    }

    static void addPiece(State st, int ownerCx, int ownerCz, java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn, boolean straitPiece) {
        addPiece(st, ownerCx, ownerCz, list, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, false, false);
    }

    static void addPiece(State st, int ownerCx, int ownerCz, java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd) {
        addPiece(st, ownerCx, ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
            list, p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd);
    }

    static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, false);
    }

    static void addCubicPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                      java.util.List<Piece> list,
                                      double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                      double l0, double l1, double l2, double q0, double q1, double q2,
                                      boolean wash, HCell c, double est, int taper, double[] jn,
                                      boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib) {
        addCubicPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib, false);
    }

    static void addCubicPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                      java.util.List<Piece> list,
                                      double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                      double l0, double l1, double l2, double q0, double q1, double q2,
                                      boolean wash, HCell c, double est, int taper, double[] jn,
                                      boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                      boolean karstResurg) {
        Piece pc = new Piece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, true,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            isHead && !wash && !karstResurg, false, false, null, karstResurg, false, false);
        if (!pc.offshore) list.add(pc);
    }

    static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            isHead && !wash, false, false, null);
    }

    static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                 boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list, p0x, p0z, p1x, p1z, p2x, p2z,
            l0, l1, l2, q0, q1, q2, wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, false, false);
    }

    static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                 boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                 boolean karstResurg, boolean dnKarst) {
        addPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, list,
            p0x, p0z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, false);
    }

    static void addPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz,
                                 java.util.List<Piece> list,
                                 double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                 double l0, double l1, double l2, double q0, double q1, double q2,
                                 boolean wash, HCell c, double est, int taper, double[] jn,
                                 boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                 boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                 boolean karstResurg, boolean dnKarst, boolean karstHead) {
        Piece pc = new Piece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, false,
            p0x, p0z, p1x, p1z, p1x, p1z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, karstHead);
        if (!pc.offshore) list.add(pc);
    }

    static Piece createPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                                     double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                     double l0, double l1, double l2, double q0, double q1, double q2,
                                     boolean wash, HCell c, double est, int taper, double[] jn,
                                     boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                     boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                     boolean karstResurg, boolean dnKarst) {
        return createPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, isCubic,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, false);
    }

    static Piece createPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                                     double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                     double l0, double l1, double l2, double q0, double q1, double q2,
                                     boolean wash, HCell c, double est, int taper, double[] jn,
                                     boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                     boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                     boolean karstResurg, boolean dnKarst, boolean karstHead) {
        return createPiece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, isCubic,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, karstHead, false, 0.0);
    }

    static Piece createPiece(State st, int ownerCx, int ownerCz, int inCx, int inCz, int outCx, int outCz, boolean isCubic,
                                     double p0x, double p0z, double c1x, double c1z, double c2x, double c2z, double p2x, double p2z,
                                     double l0, double l1, double l2, double q0, double q1, double q2,
                                     boolean wash, HCell c, double est, int taper, double[] jn,
                                     boolean straitPiece, boolean isHead, boolean losingEnd, boolean isConfluenceTrib,
                                     boolean headTaperWidth, boolean washTermEnd, boolean deltaBranched, Poly reusePl,
                                     boolean karstResurg, boolean dnKarst, boolean karstHead,
                                     boolean glacialPortal, double glacialMeltQ) {
        return new Piece(st, ownerCx, ownerCz, inCx, inCz, outCx, outCz, isCubic,
            p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z, l0, l1, l2, q0, q1, q2,
            wash, c, est, taper, jn, straitPiece, isHead, losingEnd, isConfluenceTrib,
            headTaperWidth, washTermEnd, deltaBranched, reusePl, karstResurg, dnKarst, karstHead,
            glacialPortal, glacialMeltQ);
    }

    static double[][] warpPathCopy(State st, double[][] realPts) {
        double[][] wPts = new double[realPts.length][2];
        for (int i = 0; i < realPts.length; i++) {
            wPts[i][0] = realPts[i][0];
            wPts[i][1] = realPts[i][1];
        }
        return wPts;
    }

    static double[][] concatLakePolyline(double[][] upPath, double p0x, double p0z,
                                                 double ccX, double ccZ,
                                                 double[][] dnPath, double p2x, double p2z) {
        java.util.ArrayList<double[]> pts = new java.util.ArrayList<>(16);
        if (upPath != null && upPath.length >= 2) {
            for (double[] pt : upPath) pts.add(new double[]{pt[0], pt[1]});
        } else {
            pts.add(new double[]{p0x, p0z});
            if (HydroState.hypotFast(ccX - p0x, ccZ - p0z) > 1.0) pts.add(new double[]{ccX, ccZ});
        }
        if (dnPath != null && dnPath.length >= 2) {
            double[] last = pts.get(pts.size() - 1);
            int startIdx = HydroState.hypotFast(dnPath[0][0] - last[0], dnPath[0][1] - last[1]) <= 1.0 ? 1 : 0;
            for (int i = startIdx; i < dnPath.length; i++) {
                pts.add(new double[]{dnPath[i][0], dnPath[i][1]});
            }
            double[] tail = pts.get(pts.size() - 1);
            if (HydroState.hypotFast(p2x - tail[0], p2z - tail[1]) > 1.0) {
                pts.add(new double[]{p2x, p2z});
            }
        } else {
            double[] tail = pts.get(pts.size() - 1);
            if (HydroState.hypotFast(p2x - tail[0], p2z - tail[1]) > 1.0) {
                pts.add(new double[]{p2x, p2z});
            }
        }
        return pts.toArray(new double[0][]);
    }

    static double[] fitCubicFromWarpedPath(double[][] wPts,
                                                   boolean lockStart, double startRefX, double startRefZ,
                                                   boolean lockEnd, double endRefX, double endRefZ) {
        int m = wPts.length;
        double p0x = wPts[0][0], p0z = wPts[0][1];
        double p2x = wPts[m - 1][0], p2z = wPts[m - 1][1];
        double[] arc = new double[m];
        for (int i = 1; i < m; i++) {
            arc[i] = arc[i - 1] + HydroState.hypotFast(wPts[i][0] - wPts[i - 1][0], wPts[i][1] - wPts[i - 1][1]);
        }
        double total = arc[m - 1];
        if (total < 1e-6) {
            double mx = 0.5 * (p0x + p2x), mz = 0.5 * (p0z + p2z);
            return new double[]{mx, mz, mx, mz, mx, mz};
        }
        double[] q1 = sampleArcPoint(wPts, arc, total / 3.0);
        double[] q2 = sampleArcPoint(wPts, arc, (2.0 * total) / 3.0);
        double[] mid = sampleArcPoint(wPts, arc, 0.5 * total);
        double c1x = (-5.0 * p0x + 18.0 * q1[0] - 9.0 * q2[0] + 2.0 * p2x) / 6.0;
        double c1z = (-5.0 * p0z + 18.0 * q1[1] - 9.0 * q2[1] + 2.0 * p2z) / 6.0;
        double c2x = (2.0 * p0x - 9.0 * q1[0] + 18.0 * q2[0] - 5.0 * p2x) / 6.0;
        double c2z = (2.0 * p0z - 9.0 * q1[1] + 18.0 * q2[1] - 5.0 * p2z) / 6.0;
        double len1 = HydroState.hypotFast(c1x - p0x, c1z - p0z);
        double maxHandle = 0.65 * total;
        if (len1 > maxHandle) {
            double s1 = maxHandle / len1;
            c1x = p0x + (c1x - p0x) * s1;
            c1z = p0z + (c1z - p0z) * s1;
        }
        double len2 = HydroState.hypotFast(c2x - p2x, c2z - p2z);
        if (len2 > maxHandle) {
            double s2 = maxHandle / len2;
            c2x = p2x + (c2x - p2x) * s2;
            c2z = p2z + (c2z - p2z) * s2;
        }
        if (lockStart) {
            double dx = startRefX - p0x, dz = startRefZ - p0z;
            double norm = HydroState.hypotFast(dx, dz);
            if (norm > 1e-6) {
                double t0x = dx / norm, t0z = dz / norm;
                double h0 = Math.max(0.15 * total, Math.min(0.45 * total, (c1x - p0x) * t0x + (c1z - p0z) * t0z));
                c1x = p0x + h0 * t0x;
                c1z = p0z + h0 * t0z;
            }
        }
        if (lockEnd) {
            double dx = p2x - endRefX, dz = p2z - endRefZ;
            double norm = HydroState.hypotFast(dx, dz);
            if (norm > 1e-6) {
                double t2x = dx / norm, t2z = dz / norm;
                double h2 = Math.max(0.15 * total, Math.min(0.45 * total, (p2x - c2x) * t2x + (p2z - c2z) * t2z));
                c2x = p2x - h2 * t2x;
                c2z = p2z - h2 * t2z;
            }
        }
        return new double[]{c1x, c1z, c2x, c2z, mid[0], mid[1]};
    }

    static boolean cubicCrossesNeighborRiver(State st, int ccx, int ccz,
                                                     int inCx, int inCz, int outCx, int outCz,
                                                     double p0x, double p0z,
                                                     double c1x, double c1z,
                                                     double c2x, double c2z,
                                                     double p2x, double p2z) {
        final int N = 20;
        double[] bx = new double[N + 1], bz = new double[N + 1];
        for (int i = 0; i <= N; i++) {
            double t = i / (double) N, omt = 1.0 - t;
            double b0 = omt * omt * omt;
            double b1 = 3.0 * omt * omt * t;
            double b2 = 3.0 * omt * t * t;
            double b3 = t * t * t;
            bx[i] = b0 * p0x + b1 * c1x + b2 * c2x + b3 * p2x;
            bz[i] = b0 * p0z + b1 * c1z + b2 * c2z + b3 * p2z;
        }
        double[][] segs = new double[16][4];
        boolean[] segSharedLakeEnd = new boolean[16];
        boolean outIsLake = outCx != Integer.MIN_VALUE && outCz != Integer.MIN_VALUE
            && HydroSolver.cell(st, outCx, outCz).lake && !HydroSolver.cell(st, outCx, outCz).dryLake;
        double outLakeLv = outIsLake ? MacroLakes.lakeLevelOf(st, outCx, outCz) : Double.NaN;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int kx = ccx + dx, kz = ccz + dz;
                HCell kc = HydroSolver.cell(st, kx, kz);
                if (!kc.river && !kc.wash) continue;
                double[] kS = snappedCenter(st, kx, kz);
                int nSeg = 0;
                if (kc.dir >= 0 && kc.dir <= 7) {
                    int dnx = kx + NEIGHBORS[kc.dir][0], dnz = kz + NEIGHBORS[kc.dir][1];
                    HCell kdn = HydroSolver.cell(st, dnx, dnz);
                    double[] dnS = snappedCenter(st, dnx, dnz);
                    if (kdn.lake && !kdn.dryLake) {
                        boolean sharedLk = (dnx == outCx && dnz == outCz)
                            || (outIsLake && Double.isFinite(outLakeLv)
                                && Math.abs(dnx - outCx) <= 2 && Math.abs(dnz - outCz) <= 2
                                && Math.abs(MacroLakes.lakeLevelOf(st, dnx, dnz) - outLakeLv) < 0.05);
                        MacroLakes.FineLakeBasin kfb = MacroLakes.resolveFineLakeBasin(st, dnx, dnz, InlandBasins.height(st, dnx, dnz), HydroSolver.fillLevel(st, dnx, dnz));
                        boolean pushedPath = false;
                        if (kfb != MacroLakes.NO_FINE_BASIN) {
                            double[] kReal = unwarp(st, kS[0], kS[1]);
                            double[][] kRealPts = kfb.tracePathToWet64(kReal[0], kReal[1]);
                            if (kRealPts != null && kRealPts.length >= 2) {
                                double[][] kPts = warpPathCopy(st, kRealPts);
                                kPts[0][0] = kS[0];
                                kPts[0][1] = kS[1];
                                int km = kPts.length;
                                int[] sampleIdx = {0, km / 4, km / 2, (3 * km) / 4, km - 1};
                                int prev = 0;
                                for (int si = 1; si < sampleIdx.length; si++) {
                                    int cur = sampleIdx[si];
                                    if (cur > prev) {
                                        segs[nSeg][0] = kPts[prev][0];
                                        segs[nSeg][1] = kPts[prev][1];
                                        segs[nSeg][2] = kPts[cur][0];
                                        segs[nSeg][3] = kPts[cur][1];
                                        segSharedLakeEnd[nSeg] = sharedLk;
                                        nSeg++;
                                        prev = cur;
                                    }
                                }
                                pushedPath = prev > 0;
                            }
                        }
                        if (!pushedPath) {
                            segs[nSeg][0] = kS[0];
                            segs[nSeg][1] = kS[1];
                            segs[nSeg][2] = dnS[0];
                            segs[nSeg][3] = dnS[1];
                            segSharedLakeEnd[nSeg] = sharedLk;
                            nSeg++;
                        }
                    } else {
                        segs[nSeg][0] = kS[0];
                        segs[nSeg][1] = kS[1];
                        segs[nSeg][2] = 0.5 * (kS[0] + dnS[0]);
                        segs[nSeg][3] = 0.5 * (kS[1] + dnS[1]);
                        segSharedLakeEnd[nSeg] = false;
                        nSeg++;
                    }
                }
                int mask = d8InMask(st, kx, kz);
                for (int u = 0; u < 8; u++) {
                    if ((mask & (1 << u)) == 0) continue;
                    int ux = kx - NEIGHBORS[u][0], uz = kz - NEIGHBORS[u][1];
                    if (ux == ccx && uz == ccz) continue;
                    HCell uc = HydroSolver.cell(st, ux, uz);
                    if ((uc.river || uc.wash) && uc.dir == u) {
                        double[] uS = snappedCenter(st, ux, uz);
                        segs[nSeg][0] = 0.5 * (kS[0] + uS[0]);
                        segs[nSeg][1] = 0.5 * (kS[1] + uS[1]);
                        segs[nSeg][2] = kS[0];
                        segs[nSeg][3] = kS[1];
                        segSharedLakeEnd[nSeg] = false;
                        nSeg++;
                    }
                }
                for (int s = 0; s < nSeg; s++) {
                    double ax = segs[s][0], az = segs[s][1];
                    double bx2 = segs[s][2], bz2 = segs[s][3];
                    for (int i = 0; i < N; i++) {
                        double[] uv = MeanderEngine.segIntersectParam(bx[i], bz[i], bx[i + 1], bz[i + 1], ax, az, bx2, bz2);
                        boolean hit = false;
                        double hx = 0.0, hz = 0.0;
                        if (uv != null) {
                            hit = true;
                            hx = bx[i] + (bx[i + 1] - bx[i]) * uv[0];
                            hz = bz[i] + (bz[i + 1] - bz[i]) * uv[0];
                        } else if (i >= 1 && i <= N - 2) {
                            double mx = 0.5 * (bx[i] + bx[i + 1]), mz = 0.5 * (bz[i] + bz[i + 1]);
                            if (!(segSharedLakeEnd[s] && HydroState.hypotFast(mx - p2x, mz - p2z) < 96.0)
                                    && MeanderEngine.distPointToSeg(mx, mz, ax, az, bx2, bz2) < 28.0) {
                                hit = true;
                                hx = mx;
                                hz = mz;
                            }
                        }
                        if (!hit) continue;
                        if ((kx == inCx && kz == inCz && HydroState.hypotFast(hx - p0x, hz - p0z) < 12.0)
                                || (((kx == outCx && kz == outCz) || segSharedLakeEnd[s]) && HydroState.hypotFast(hx - p2x, hz - p2z) < 12.0)) {
                            continue;
                        }
                        double[] ru = unwarp(st, hx, hz);
                        double h = HydroState.preHydroHeight(ru[0], ru[1]);
                        if (h <= WET_SEA && InlandBasins.isOpenOceanAt(ru[0], ru[1])) continue;
                        double lkLv = MacroLakes.nearWetLakeLevel(st, ru[0], ru[1]);
                        if (Double.isFinite(lkLv) && h < lkLv) continue;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static double[] stabilizeLakeCubic(State st, int ccx, int ccz,
                                               int inCx, int inCz, int outCx, int outCz,
                                               double p0x, double p0z,
                                               double ccX, double ccZ,
                                               double p2x, double p2z,
                                               double[] cubic) {
        if (cubic == null || !cubicCrossesNeighborRiver(st, ccx, ccz, inCx, inCz, outCx, outCz,
                p0x, p0z, cubic[0], cubic[1], cubic[2], cubic[3], p2x, p2z)) {
            return cubic;
        }
        double q1x = (p0x + 2.0 * ccX) / 3.0, q1z = (p0z + 2.0 * ccZ) / 3.0;
        double q2x = (p2x + 2.0 * ccX) / 3.0, q2z = (p2z + 2.0 * ccZ) / 3.0;
        for (double alpha : new double[]{0.5, 0.25, 0.0}) {
            double c1x = alpha * cubic[0] + (1.0 - alpha) * q1x;
            double c1z = alpha * cubic[1] + (1.0 - alpha) * q1z;
            double c2x = alpha * cubic[2] + (1.0 - alpha) * q2x;
            double c2z = alpha * cubic[3] + (1.0 - alpha) * q2z;
            if (!cubicCrossesNeighborRiver(st, ccx, ccz, inCx, inCz, outCx, outCz,
                    p0x, p0z, c1x, c1z, c2x, c2z, p2x, p2z)) {
                return new double[]{c1x, c1z, c2x, c2z, ccX, ccZ};
            }
        }
        return null;
    }

    /**
     * 当出湖三次样条因邻河相交回退至二次曲线时，将起点锚定在湿湖路径内部或湿岸边缘（绝不跳回湖外格界中点导致 exitT=0 干断层）。
     */
    static double[] fallbackLakeExitAnchor(State st, int ccx, int ccz,
                                           int mInCx, int mInCz, int outCx, int outCz,
                                           double[][] upLakePath, double ccX, double ccZ,
                                           double mp2x, double mp2z) {
        if (upLakePath == null || upLakePath.length == 0) return null;
        MacroLakes.FineLakeBasin srcBas = null;
        if (mInCx != Integer.MIN_VALUE && mInCz != Integer.MIN_VALUE) {
            MacroLakes.FineLakeBasin cand = MacroLakes.fineBasinCachedOrResolve(st, mInCx, mInCz);
            if (cand != null && cand != MacroLakes.NO_FINE_BASIN && !cand.dry && !cand.drained) {
                srcBas = cand;
            }
        }
        int lastWet = 0;
        if (srcBas != null) {
            for (int k = 1; k < upLakePath.length - 1; k++) {
                double[] ru = unwarp(st, upLakePath[k][0], upLakePath[k][1]);
                if (srcBas.sampleWetS(ru[0], ru[1]) >= 0.04 || srcBas.sampleWetDist(ru[0], ru[1]) < 6.0) {
                    lastWet = k;
                } else {
                    break;
                }
            }
        }
        double q2x = (mp2x + 2.0 * ccX) / 3.0, q2z = (mp2z + 2.0 * ccZ) / 3.0;
        for (int k = 1; k <= lastWet; k++) {
            double px = upLakePath[k][0], pz = upLakePath[k][1];
            double q1x = (px + 2.0 * ccX) / 3.0, q1z = (pz + 2.0 * ccZ) / 3.0;
            if (!cubicCrossesNeighborRiver(st, ccx, ccz, mInCx, mInCz, outCx, outCz,
                    px, pz, q1x, q1z, q2x, q2z, mp2x, mp2z)) {
                return new double[]{px, pz};
            }
        }
        return new double[]{upLakePath[0][0], upLakePath[0][1]};
    }

    static double[] sampleArcPoint(double[][] pts, double[] arc, double targetS) {
        int m = pts.length;
        if (targetS <= 0.0) return pts[0];
        if (targetS >= arc[m - 1]) return pts[m - 1];
        int i = 0;
        while (i < m - 2 && arc[i + 1] < targetS) i++;
        double seg = Math.max(1e-9, arc[i + 1] - arc[i]);
        double u = Math.max(0.0, Math.min(1.0, (targetS - arc[i]) / seg));
        return new double[]{
            pts[i][0] + u * (pts[i + 1][0] - pts[i][0]),
            pts[i][1] + u * (pts[i + 1][1] - pts[i][1])
        };
    }

    static final int[][] WIN_OFFSETS = {
        {0, 0},
        {0, -1}, {-1, 0}, {1, 0}, {0, 1},
        {-1, -1}, {1, -1}, {-1, 1}, {1, 1},
        {0, -2}, {-2, 0}, {2, 0}, {0, 2},
        {-1, -2}, {1, -2}, {-2, -1}, {2, -1}, {-2, 1}, {2, 1}, {-1, 2}, {1, 2},
        {-2, -2}, {2, -2}, {-2, 2}, {2, 2},
        {0, -3}, {-3, 0}, {3, 0}, {0, 3},
        {-1, -3}, {1, -3}, {-3, -1}, {3, -1}, {-3, 1}, {3, 1}, {-1, 3}, {1, 3},
        {-2, -3}, {2, -3}, {-3, -2}, {3, -2}, {-3, 2}, {3, 2}, {-2, 3}, {2, 3},
        {-3, -3}, {3, -3}, {-3, 3}, {3, 3}
    };

    static Piece[] buildWindow(State state, int cx, int cz) {
        // Pass 1: 线程错峰并行预热未认领的 cellPieces（跳过已在缓存或正被他线程构建的格，避免 8 线程锁步排队）
        int nOff = WIN_OFFSETS.length;
        int start = (int) ((Thread.currentThread().getId() * 11L) & 0x7FFFFFFFL) % nOff;
        long skipMask = 0L;
        for (int step = 0; step < nOff; step++) {
            int oi = (start + step) % nOff;
            int[] off = WIN_OFFSETS[oi];
            int dx = off[0], dz = off[1];
            int ccx = cx + dx, ccz = cz + dz;
            long ck = HydroState.key(ccx, ccz);
            if (state.cellPieces.get(ck) != null || state.cellPiecesInFlight.containsKey(ck)) continue;
            int ring = Math.max(Math.abs(dx), Math.abs(dz));
            double ch = InlandBasins.height(state, ccx, ccz);
            InlandBasins.StraitCell sc = ch < SEA ? straitAt(state, ccx, ccz, ch) : null;
            if (ch < SEA && sc == null) { skipMask |= (1L << oi); continue; }
            HCell c = state.cells.get(ck);
            if (c == null) {
                if (sc == null) {
                    if (!HydroSolver.drainsRaw(state, ccx, ccz)
                            && MacroLakes.isLakeCell(state, ccx, ccz, ch, HydroSolver.fillLevel(state, ccx, ccz))) {
                        skipMask |= (1L << oi);
                        continue;
                    }
                    if (ring == 3) {
                        double[] fqs = HydroSolver.flowPair(state, ccx, ccz);
                        if (fqs.length <= 2 || fqs[2] <= 0.5) { skipMask |= (1L << oi); continue; }
                    }
                }
                c = HydroSolver.cell(state, ccx, ccz);
            }
            if (!c.river && !c.wash && sc == null) { skipMask |= (1L << oi); continue; }
            if (ring == 3 && c.wash && !c.river && sc == null) { skipMask |= (1L << oi); continue; }
            cellPieces(state, ccx, ccz);
        }
        // Pass 2: 按规范 WIN_OFFSETS 顺序精确组装（保证位精确确定性）
        java.util.List<Piece> list = new java.util.ArrayList<>();
        double cMinX = cx * (double) CELL, cMaxX = (cx + 1) * (double) CELL;
        double cMinZ = cz * (double) CELL, cMaxZ = (cz + 1) * (double) CELL;
        for (int oi = 0; oi < nOff; oi++) {
            if ((skipMask & (1L << oi)) != 0L) continue;
            int[] off = WIN_OFFSETS[oi];
            int dx = off[0], dz = off[1];
            int ccx = cx + dx, ccz = cz + dz;
            int ring = Math.max(Math.abs(dx), Math.abs(dz));
            double ch = InlandBasins.height(state, ccx, ccz);
            InlandBasins.StraitCell sc = ch < SEA ? straitAt(state, ccx, ccz, ch) : null;
            if (ch < SEA && sc == null) continue;
            long ck = HydroState.key(ccx, ccz);
            HCell c = state.cells.get(ck);
            if (c == null) {
                if (sc == null) {
                    if (!HydroSolver.drainsRaw(state, ccx, ccz)
                            && MacroLakes.isLakeCell(state, ccx, ccz, ch, HydroSolver.fillLevel(state, ccx, ccz))) {
                        continue;
                    }
                    if (ring == 3) {
                        double[] fqs = HydroSolver.flowPair(state, ccx, ccz);
                        if (fqs.length <= 2 || fqs[2] <= 0.5) continue;
                    }
                }
                c = HydroSolver.cell(state, ccx, ccz);
            }
            if (!c.river && !c.wash && sc == null) continue;
            // ring=2 全量纳入干河床（消除 512 外圈截断）；ring=3 距本粗格 ≥1024 远超 wash 最大可达半径（≤556 < 1024），安全剪枝保性能
            if (ring == 3 && c.wash && !c.river && sc == null) continue;
            for (Piece pc : cellPieces(state, ccx, ccz)) {
                if (dx != 0 || dz != 0) {
                    double pad = Math.max(1.000001 * pc.vMaxBound, Math.max(pc.wMax, pc.wetReach0) + 184.0);
                    double bx = Math.max(0.0, Math.max(pc.bMinX - cMaxX, cMinX - pc.bMaxX));
                    double bz = Math.max(0.0, Math.max(pc.bMinZ - cMaxZ, cMinZ - pc.bMaxZ));
                    if (bx * bx + bz * bz > pad * pad) continue;
                }
                list.add(pc);
            }
        }
        return list.isEmpty() ? NO_PIECES : list.toArray(NO_PIECES);
    }

    static InlandBasins.StraitCell straitAt(State state, int ccx, int ccz, double ch) {
        long ck = HydroState.key(ccx, ccz);
        InlandBasins.StraitCell sc = state.breach.get(ck);
        if (sc == null && ch < SEA && InlandBasins.rawHeight(state, ccx, ccz) >= SEA) {
            sc = InlandBasins.resolveBreach(state, ccx, ccz);
            if (sc != null) state.breach.put(ck, sc);
        }
        return sc;
    }

    /** 0132 按单格缓存河段（Layer 2 单飞去重，免 8 线程重复构造 Poly/贝塞尔折线与近海反解）。 */
    static Piece[] cellPieces(State state, int ccx, int ccz) {
        long ck = HydroState.key(ccx, ccz);
        Piece[] cached = state.cellPieces.get(ck);
        if (cached != null) return cached;
        int[] l2 = HydroState.HYDRO_L2_DEPTH.get();
        if (l2[0] > 0) {
            Piece[] p = buildCellPieces(state, ccx, ccz, true);
            if (state.cellPieces.size() > CACHE_MAX) state.cellPieces.clear();
            Piece[] prev = state.cellPieces.putIfAbsent(ck, p);
            return prev != null ? prev : p;
        }
        CompletableFuture<Piece[]> existing = state.cellPiecesInFlight.get(ck);
        if (existing != null) return existing.join();
        CompletableFuture<Piece[]> mine = new CompletableFuture<>();
        existing = state.cellPiecesInFlight.putIfAbsent(ck, mine);
        if (existing != null) return existing.join();
        l2[0]++;
        try {
            Piece[] p = state.cellPieces.get(ck);
            if (p == null) {
                p = buildCellPieces(state, ccx, ccz, true);
                if (state.cellPieces.size() > CACHE_MAX) state.cellPieces.clear();
                Piece[] prev = state.cellPieces.putIfAbsent(ck, p);
                if (prev != null) p = prev;
            }
            mine.complete(p);
            return p;
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            l2[0]--;
            state.cellPiecesInFlight.remove(ck, mine);
        }
    }

    /** 0.6.0 门控谷底格心吸附：仅对远离海/湖/大泽/海峡的山地/褶皱/高原/盆岭河道把格心向地形谷底微调并共享缓存。 */
    static double[] snappedCenter(State st, int cx, int cz) {
        long ck = HydroState.key(cx, cz);
        double[] cached = st.snapCenter.get(ck);
        if (cached != null) return cached;
        double bcx = HydroState.cellCenter(cx), bcz = HydroState.cellCenter(cz);
        HCell c = HydroSolver.cell(st, cx, cz);
        if ((!c.river && !c.wash) || c.lake || c.dryLake || c.dir == -1) {
            double[] fixed = new double[] {bcx, bcz};
            if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
            st.snapCenter.putIfAbsent(ck, fixed);
            return fixed;
        }
        boolean washOnly = c.wash && !c.river;
        double hC = InlandBasins.height(st, cx, cz);
        if (hC < SEA + (washOnly ? 4.0 : 14.0)) {
            double[] fixed = new double[] {bcx, bcz};
            if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
            st.snapCenter.putIfAbsent(ck, fixed);
            return fixed;
        }
        // 非湖河格若因粗细高程差落入邻接“非本河连通”湿湖水下，将格心移至湖岸外侧干地，避免过境河直接穿湖
        int outCxS = (c.dir >= 0 && c.dir <= 7) ? cx + NEIGHBORS[c.dir][0] : Integer.MIN_VALUE;
        int outCzS = (c.dir >= 0 && c.dir <= 7) ? cz + NEIGHBORS[c.dir][1] : Integer.MIN_VALUE;
        if (!c.wash && (MacroLakes.wetBoxesAt(st, cx, cz).length > 0 || InlandBasins.hasEnclosedBasinNear(st, cx, cz))
                && MacroLakes.isSubmergedInForeignWetLake(st, bcx, bcz, HydroState.preHydroHeight(bcx, bcz),
                        Integer.MIN_VALUE, Integer.MIN_VALUE, outCxS, outCzS)) {
            double escX = bcx, escZ = bcz, bestEsc = Double.POSITIVE_INFINITY;
            for (int dz = -192; dz <= 192; dz += 32) {
                for (int dx = -192; dx <= 192; dx += 32) {
                    if (dx == 0 && dz == 0) continue;
                    double r2 = dx * (double) dx + dz * (double) dz;
                    if (r2 > 200.0 * 200.0) continue;
                    double px = bcx + dx, pz = bcz + dz;
                    double dFk = MacroLakes.foreignWetLakeDist(st, px, pz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCxS, outCzS);
                    if (dFk < 28.0) continue;
                    double ph = HydroState.preHydroHeight(px, pz);
                    if (ph < SEA + 1.0) continue;
                    double sc = ph + 0.08 * Math.sqrt(r2);
                    if (sc < bestEsc) { bestEsc = sc; escX = px; escZ = pz; }
                }
            }
            double[] esc = new double[]{escX, escZ};
            if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
            st.snapCenter.putIfAbsent(ck, esc);
            return esc;
        }
        double[] rug = new double[4];
        com.wegener.terrain.Relief.ruggednessInto(bcx, bcz, rug);
        double rugW = HydroState.sstep01(Math.max(Math.max((rug[0] - 12.0) / 26.0, (rug[3] - 4.0) / 14.0),
            Math.max((rug[1] - 4.0) / 14.0, (rug[2] - 14.0) / 24.0)));
        if ((!washOnly && rugW <= 1e-4) || InlandBasins.isWetInlandBasinNear(st, cx, cz) || KarstAndMarshHost.marshCellAt(st, cx, cz) != null
                || straitAt(st, cx, cz, hC) != null) {
            double[] fixed = new double[] {bcx, bcz};
            if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
            st.snapCenter.putIfAbsent(ck, fixed);
            return fixed;
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = cx + dx, nz = cz + dz;
                HCell nbCached = st.cells.get(HydroState.key(nx, nz));
                boolean isBound;
                if (nbCached != null) {
                    isBound = nbCached.lake || nbCached.dryLake || nbCached.dir == -1;
                } else {
                    double nh = InlandBasins.height(st, nx, nz);
                    if (nh < SEA) {
                        isBound = true;
                    } else if (!HydroSolver.drainsRaw(st, nx, nz)
                            && MacroLakes.isLakeCell(st, nx, nz, nh, HydroSolver.fillLevel(st, nx, nz))) {
                        isBound = true;
                    } else {
                        isBound = HydroSolver.d8(st, nx, nz, nh) < 0;
                    }
                }
                if (isBound || KarstAndMarshHost.marshCellAt(st, nx, nz) != null) {
                    // 常流河临海/临湖冻结格心以保河口与三角洲几何；干河床无三角洲/河口，仅在邻湖、邻闭盆或邻大泽时冻结，邻海格（h < SEA）仍允许向真实陆上微谷吸附（严守 P6 序无关）
                    if (washOnly && InlandBasins.height(st, nx, nz) < SEA && KarstAndMarshHost.marshCellAt(st, nx, nz) == null) {
                        continue;
                    }
                    double[] fixed = new double[] {bcx, bcz};
                    if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
                    st.snapCenter.putIfAbsent(ck, fixed);
                    return fixed;
                }
            }
        }
        final int maxR = (washOnly || rug[3] > 6.0 || rug[1] > 6.0) ? 144 : 108;
        final double rLim2 = (maxR + 6.0) * (maxR + 6.0);
        double bestPx = bcx, bestPz = bcz;
        double[] hf = new double[2];
        com.wegener.terrain.Relief.heightAndFoldInto(bestPx, bestPz, hf);
        double centerH = hf[0];
        double bestH = hf[0];
        double bestScore = hf[0] + (rug[3] > 6.0 ? 1.50 * hf[1] : 0.0);
        double distPen = washOnly ? 0.004 : 0.010;
        for (int dz = -maxR; dz <= maxR; dz += 36) {
            for (int dx = -maxR; dx <= maxR; dx += 36) {
                double r2 = dx * (double) dx + dz * (double) dz;
                if (r2 > rLim2) continue;
                double px = bcx + dx, pz = bcz + dz;
                com.wegener.terrain.Relief.heightAndFoldInto(px, pz, hf);
                double h = hf[0];
                if (h < SEA + 2.0) continue;
                double foldPen = rug[3] > 6.0 ? 1.50 * hf[1] : 0.0;
                double score = h + foldPen + distPen * (r2 / (double) maxR);
                if (score < bestScore) {
                    bestScore = score;
                    bestH = h;
                    bestPx = px;
                    bestPz = pz;
                }
            }
        }
        // 干河床在缓坡洪积扇/盆地严格按真实微地形浅谷下切深度平滑吸附（纯平地 centerH-bestH <= 0.6 零偏移，杜绝人工随机扰动）
        double snapW = washOnly ? Math.max(rugW, HydroState.sstep01((centerH - bestH - 0.6) / 3.5)) : rugW;
        double qDamp = 1.0 / (1.0 + 0.015 * Math.max(0.0, c.q - 25.0));
        double offX = (bestPx - bcx) * snapW * qDamp, offZ = (bestPz - bcz) * snapW * qDamp;
        double len = HydroState.hypotFast(offX, offZ);
        if (len > 160.0) {
            double sc = 160.0 / len;
            offX *= sc; offZ *= sc;
        }
        double[] res = new double[] {bcx + offX, bcz + offZ};
        if (st.snapCenter.size() > CACHE_MAX) st.snapCenter.clear();
        st.snapCenter.putIfAbsent(ck, res);
        return res;
    }

    /**
     * P6 序无关判定：粗格 (cx, cz) 是否为落入“非本河连通”湿湖水下的幽灵源头河（粗格 heightMacro 偏高但细地形已在邻湖水面之下）。
     * 物理上湿湖水下点隶属湖泊本身，不能作为独立河源反向切穿湖岸分水岭外流。
     */
    static boolean isSubmergedForeignHead(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Boolean cached = st.submergedHead.get(k);
        if (cached != null) return cached;
        HCell c = HydroSolver.cell(st, cx, cz);
        boolean res = false;
        if (c != null && c.river && !c.wash && !c.lake && !c.dryLake && c.dir >= 0 && c.dir <= 7
                && (MacroLakes.wetBoxesAt(st, cx, cz).length > 0 || InlandBasins.hasEnclosedBasinNear(st, cx, cz))) {
            boolean hasValidIn = false;
            int dMask = d8InMask(st, cx, cz);
            for (int u = 0; u < 8; u++) {
                if ((dMask & (1 << u)) == 0) continue;
                int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                HCell up = HydroSolver.cell(st, ux, uz);
                if (up.lake) {
                    if (!up.dryLake && MacroLakes.isExorheicWetLakeCell(st, ux, uz)
                            && HydroSolver.flow(st, ux, uz) >= SUSTAIN_Q) {
                        double uLk = MacroLakes.lakeLevelOf(st, ux, uz);
                        double cLv2 = HydroSolver.cellLevelPass2(st, cx, cz);
                        if (!Double.isFinite(uLk) || !Double.isFinite(cLv2) || uLk >= cLv2 - 0.15) {
                            hasValidIn = true;
                            break;
                        }
                    }
                    continue;
                }
                boolean upKarst = up.karst && !up.river && !up.wash;
                if ((up.river || up.wash || upKarst) && up.dir == u) {
                    hasValidIn = true;
                    break;
                }
            }
            if (!hasValidIn) {
                int outCx = cx + NEIGHBORS[c.dir][0], outCz = cz + NEIGHBORS[c.dir][1];
                double bcx = HydroState.cellCenter(cx), bcz = HydroState.cellCenter(cz);
                double preC = HydroState.preHydroHeight(bcx, bcz);
                res = MacroLakes.isSubmergedInForeignWetLake(st, bcx, bcz, preC, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
            }
        }
        if (st.submergedHead.size() > CACHE_MAX) st.submergedHead.clear();
        Boolean prev = st.submergedHead.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    static Piece[] buildCellPieces(State state, int ccx, int ccz, boolean includeDelta) {
        double hCell = InlandBasins.height(state, ccx, ccz);
        InlandBasins.StraitCell scCell = hCell < SEA ? straitAt(state, ccx, ccz, hCell) : null;
        HCell c = HydroSolver.cell(state, ccx, ccz);
        if (!c.river && !c.wash && scCell == null) {
            return NO_PIECES;
        }
        if (scCell == null && isSubmergedForeignHead(state, ccx, ccz)) {
            return NO_PIECES;
        }
        java.util.List<Piece> list = new java.util.ArrayList<>();
        if (scCell != null && !c.river) {
            double ccX = HydroState.cellCenter(ccx), ccZ = HydroState.cellCenter(ccz);
            double inX = scCell.fromBasin ? HydroState.cellCenter(scCell.px) : 0.5 * (ccX + HydroState.cellCenter(scCell.px));
            double inZ = scCell.fromBasin ? HydroState.cellCenter(scCell.pz) : 0.5 * (ccZ + HydroState.cellCenter(scCell.pz));
            double outX = scCell.toSea ? HydroState.cellCenter(scCell.nx) + 0.5 * (HydroState.cellCenter(scCell.nx) - ccX) : 0.5 * (ccX + HydroState.cellCenter(scCell.nx));
            double outZ = scCell.toSea ? HydroState.cellCenter(scCell.nz) + 0.5 * (HydroState.cellCenter(scCell.nz) - ccZ) : 0.5 * (ccZ + HydroState.cellCenter(scCell.nz));
            HCell sc = new HCell(-1, scCell.q, SEA, true, false, false);
            addPiece(state, ccx, ccz, scCell.px, scCell.pz, scCell.nx, scCell.nz,
                list, inX, inZ, ccX, ccZ, outX, outZ, SEA, SEA, SEA, scCell.q, scCell.q, scCell.q, false, sc, scCell.toSea ? EST_LAKE : 0.0, 0, null, true, false, false);
            return list.toArray(NO_PIECES);
        }
        boolean wash = c.wash && !c.river;
        double[] ccS = snappedCenter(state, ccx, ccz);
        double ccX = ccS[0], ccZ = ccS[1];
        double lvC = wash || Double.isNaN(c.level) ? InlandBasins.height(state, ccx, ccz) : HydroSolver.cellLevelPass2(state, ccx, ccz);
        double qC = Math.max(0, c.q);
        // 下游端（含 river <-> wash 对称衔接水位与失水/变型渐隐标记；入湖则沿 64m 真实地形最陡下降接入湿湖并归零水位）
        double outX = ccX, outZ = ccZ, lvOut = lvC, qOut = qC;
        double est = 0;   // 0080m 河口展宽系数（入海/入湖段：宽 ×(1 + est·t²)）
        boolean dnWash = false, dnRiver = false, dnKarst = false, losingDryBasin = false;
        Poly dnStraitPl = null;
        double[][] dnLakeWarpedPts = null;
        double dnLakeHalfH = Double.NaN;
        if (c.dir >= 0 && c.dir <= 7) {
            int dnx = ccx + NEIGHBORS[c.dir][0], dnz = ccz + NEIGHBORS[c.dir][1];
            double[] dnS = snappedCenter(state, dnx, dnz);
            outX = 0.5 * (ccX + dnS[0]);
            outZ = 0.5 * (ccZ + dnS[1]);
            HCell dn = HydroSolver.cell(state, dnx, dnz);
            dnWash = dn.wash && !dn.river;
            dnRiver = dn.river;
            dnKarst = dn.karst && !dn.river && !dn.wash;
            if (dn.lake && !dn.dryLake) {
                double dnH = InlandBasins.height(state, dnx, dnz);
                MacroLakes.FineLakeBasin fb = MacroLakes.resolveFineLakeBasin(state, dnx, dnz, dnH, HydroSolver.fillLevel(state, dnx, dnz));
                double lakeLv = MacroLakes.lakeLevelOf(state, dnx, dnz);
                double[] ccReal = unwarp(state, ccX, ccZ);
                double[][] realPts = (fb != MacroLakes.NO_FINE_BASIN) ? fb.tracePathToWet64(ccReal[0], ccReal[1]) : null;
                if (realPts != null && realPts.length >= 2) {
                    dnLakeWarpedPts = warpPathCopy(state, realPts);
                    dnLakeWarpedPts[0][0] = ccX;
                    dnLakeWarpedPts[0][1] = ccZ;
                    outX = dnLakeWarpedPts[dnLakeWarpedPts.length - 1][0];
                    outZ = dnLakeWarpedPts[dnLakeWarpedPts.length - 1][1];
                    int midIdx = realPts.length / 2;
                    dnLakeHalfH = fb.sampleHGrid(realPts[midIdx][0], realPts[midIdx][1]);
                }
                if (Double.isFinite(lakeLv)) {
                    lvOut = Math.min(lvC, lakeLv);
                }
                if (!wash) est = EST_LAKE;
            } else if (!wash) {
                if (dn.river) {
                    lvOut = HydroSolver.midLevel(state, lvC, HydroSolver.cellLevelPass2(state, dnx, dnz), ccx, ccz, c.dir, 0.5 * (qC + Math.max(0, dn.q)));
                } else if (dnKarst) {
                    double[] pReal = unwarp(state, outX, outZ);
                    double hPonorMin = HydroState.preHydroHeight(pReal[0], pReal[1]);
                    hPonorMin = Math.min(hPonorMin, HydroState.preHydroHeight(pReal[0] + 10.0, pReal[1]));
                    hPonorMin = Math.min(hPonorMin, HydroState.preHydroHeight(pReal[0] - 10.0, pReal[1]));
                    hPonorMin = Math.min(hPonorMin, HydroState.preHydroHeight(pReal[0], pReal[1] + 10.0));
                    hPonorMin = Math.min(hPonorMin, HydroState.preHydroHeight(pReal[0], pReal[1] - 10.0));
                    double ponorCap = Math.min(HydroSolver.segMidFloor(state, ccx, ccz, c.dir), hPonorMin) - HydroSolver.bankHeight(ccx, ccz, qC);
                    lvOut = Math.min(lvC, Math.max(SEA + 1.5, Math.min(lvC - 0.5, ponorCap)));
                } else if (dnWash) {
                    lvOut = washBoundaryLevel(state, ccx, ccz, lvC, dnx, dnz, dn);
                } else if (!dn.lake && dn.dir >= 0) {
                    MarshCell dnMc = KarstAndMarshHost.marshCellAt(state, dnx, dnz);
                    if (dnMc != null && dnMc.mode() == MARSH_TERMINAL) {
                        double flatFloor = InlandBasins.height(state, dnx, dnz);
                        double targetLv = Math.max(SEA + 0.75, Math.min(lvC, flatFloor - 0.70));
                        double graded = HydroSolver.midLevel(state, lvC, targetLv, ccx, ccz, c.dir, qC);
                        lvOut = Math.max(targetLv, Math.min(lvC, graded));
                    }
                } else if (!dn.lake && dn.dir < 0) {
                    double dnH = InlandBasins.height(state, dnx, dnz);
                    InlandBasins.StraitCell dnStrait = dnH < SEA ? straitAt(state, dnx, dnz, dnH) : null;
                    if (dnStrait != null) {
                        double scX = HydroState.cellCenter(dnx), scZ = HydroState.cellCenter(dnz);
                        double sInX = dnStrait.fromBasin ? HydroState.cellCenter(dnStrait.px) : 0.5 * (scX + HydroState.cellCenter(dnStrait.px));
                        double sInZ = dnStrait.fromBasin ? HydroState.cellCenter(dnStrait.pz) : 0.5 * (scZ + HydroState.cellCenter(dnStrait.pz));
                        double sOutX = dnStrait.toSea ? HydroState.cellCenter(dnStrait.nx) + 0.5 * (HydroState.cellCenter(dnStrait.nx) - scX) : 0.5 * (scX + HydroState.cellCenter(dnStrait.nx));
                        double sOutZ = dnStrait.toSea ? HydroState.cellCenter(dnStrait.nz) + 0.5 * (HydroState.cellCenter(dnStrait.nz) - scZ) : 0.5 * (scZ + HydroState.cellCenter(dnStrait.nz));
                        dnStraitPl = MeanderEngine.poly(state, sInX, sInZ, scX, scZ, sOutX, sOutZ,
                            dnStrait.q, dnStrait.q, dnStrait.q, dnStrait.toSea ? EST_LAKE : 0.0, false, dnStrait.q, 0, null,
                            dnx, dnz, dnStrait.px, dnStrait.pz, dnStrait.nx, dnStrait.nz);
                        double[] cp = MeanderEngine.closestOnPolyVec(dnStraitPl, outX, outZ);
                        double[] jp = MeanderEngine.polyAt(dnStraitPl, cp[1]);
                        outX = jp[0];
                        outZ = jp[1];
                        lvOut = Math.min(lvC, SEA);
                        est = EST_LAKE;
                    } else {
                        int rivInSea = 0;
                        int seaMask = d8InMask(state, dnx, dnz);
                        for (int su = 0; su < 8; su++) {
                            if ((seaMask & (1 << su)) == 0) continue;
                            int rx = dnx - NEIGHBORS[su][0], rz = dnz - NEIGHBORS[su][1];
                            HCell rc = (rx == ccx && rz == ccz) ? c : HydroSolver.cell(state, rx, rz);
                            if (rc.river) rivInSea++;
                        }
                        boolean dnRawOpen = !InlandBasins.isRawAtLeastSea(state, dnx, dnz) && !InlandBasins.isRawEnclosed(state, dnx, dnz);
                        boolean dnDryBasin = !dnRawOpen && InlandBasins.isRawEnclosed(state, dnx, dnz)
                            && InlandBasins.inlandBasinState(state, dnx, dnz).kind() == INLAND_DRY_DEPRESSION;
                        if (dnDryBasin) {
                            outX = 0.5 * (ccX + HydroState.cellCenter(dnx));
                            outZ = 0.5 * (ccZ + HydroState.cellCenter(dnz));
                            lvOut = InlandBasins.height(state, dnx, dnz);
                            est = 0.0;
                            qOut = 0.0;
                            losingDryBasin = true;
                        } else {
                            double seaExt = (!dnRawOpen || (rivInSea >= 2 && dnH >= SEA - 12.0)) ? -0.14 : 0.48;
                            outX = HydroState.cellCenter(dnx) + seaExt * (HydroState.cellCenter(dnx) - ccX);
                            outZ = HydroState.cellCenter(dnz) + seaExt * (HydroState.cellCenter(dnz) - ccZ);
                            if (dnRawOpen) {
                                double[] rOut = unwarp(state, outX, outZ);
                                if (!(MacroTerrain.height(rOut[0], rOut[1]) < SEA - 1.0 && InlandBasins.isOpenOceanAt(rOut[0], rOut[1]))) {
                                    double dxStep = HydroState.cellCenter(dnx) - ccX;
                                    double dzStep = HydroState.cellCenter(dnz) - ccZ;
                                    double[] exts = (rivInSea >= 2 && dnH >= SEA - 12.0)
                                        ? new double[]{0.0, 0.25, 0.48, 0.75, 1.0}
                                        : new double[]{0.0, 0.25, 0.75, 1.0, 1.25};
                                    double[] lats = {0.0, 0.28, -0.28, 0.52, -0.52};
                                    boolean foundSea = false;
                                    seaProbe:
                                    for (double ext : exts) {
                                        for (double lt : lats) {
                                            double cxTry = HydroState.cellCenter(dnx) + ext * dxStep - lt * dzStep;
                                            double czTry = HydroState.cellCenter(dnz) + ext * dzStep + lt * dxStep;
                                            double[] rTry = unwarp(state, cxTry, czTry);
                                            if (MacroTerrain.height(rTry[0], rTry[1]) < SEA - 1.0 && InlandBasins.isOpenOceanAt(rTry[0], rTry[1])) {
                                                outX = cxTry;
                                                outZ = czTry;
                                                foundSea = true;
                                                break seaProbe;
                                            }
                                        }
                                    }
                                    if (!foundSea) {
                                        seaProbe2:
                                        for (double ext : exts) {
                                            for (double lt : lats) {
                                                double cxTry = HydroState.cellCenter(dnx) + ext * dxStep - lt * dzStep;
                                                double czTry = HydroState.cellCenter(dnz) + ext * dzStep + lt * dxStep;
                                                double[] rTry = unwarp(state, cxTry, czTry);
                                                if (MacroTerrain.height(rTry[0], rTry[1]) <= WET_SEA && InlandBasins.isOpenOceanAt(rTry[0], rTry[1])) {
                                                    outX = cxTry;
                                                    outZ = czTry;
                                                    break seaProbe2;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            double dnAnchor = Double.isFinite(dn.level) ? dn.level : SEA;
                            lvOut = Math.min(lvC, dnAnchor);
                            if (!wash) est = dnRawOpen ? EST_SEA : EST_LAKE;
                        }
                    }
                }
            } else if (dnWash || dnRiver) {
                lvOut = washBoundaryLevel(state, ccx, ccz, lvC, dnx, dnz, dn);
            }
        }
        boolean tapEndTransition = (!wash && dnWash) || (wash && dnRiver) || dnStraitPl != null || losingDryBasin;
        boolean losingEnd = !wash && (dnWash || losingDryBasin);
        boolean washTermEnd = wash && c.dir >= 0 && c.dir <= 7 && !dnRiver && !dnWash
            && !HydroSolver.cell(state, ccx + NEIGHBORS[c.dir][0], ccz + NEIGHBORS[c.dir][1]).lake
            && HydroSolver.cell(state, ccx + NEIGHBORS[c.dir][0], ccz + NEIGHBORS[c.dir][1]).dir >= 0;
        if (washTermEnd) qOut = 0.0;
        int outCx = (c.dir >= 0 && c.dir <= 7) ? ccx + NEIGHBORS[c.dir][0] : Integer.MIN_VALUE;
        int outCz = (c.dir >= 0 && c.dir <= 7) ? ccz + NEIGHBORS[c.dir][1] : Integer.MIN_VALUE;
        // 上游端（陆地支流与溢出湿湖统一并入 ins[] 按流量降序分账，杜绝同格重复领用整格 qC）；无上游 → 从格心起
        int nPieces = 0, nIn = 0;
        double[][] ins = new double[8][];   // 0080i：{inX, inZ, lvIn, qIn, 上游格 q, upWashDiff(1/0), ux, uz, isLake(1/0), upWash(1/0), upKarst(1/0), upLakePathIdx}
        double[][][] upLakePaths = new double[8][][];
        int dMask = d8InMask(state, ccx, ccz);
        double[] ccRealForIn = null;
        for (int u = 0; u < 8; u++) {
            if ((dMask & (1 << u)) == 0) continue;
            int ux = ccx - NEIGHBORS[u][0], uz = ccz - NEIGHBORS[u][1];
            HCell up = HydroSolver.cell(state, ux, uz);
            if (up.lake) {
                if (up.dryLake || !MacroLakes.isExorheicWetLakeCell(state, ux, uz)) continue;
                double qLake = HydroSolver.flow(state, ux, uz);
                if (qLake < SUSTAIN_Q) continue;
                double lakeLv = MacroLakes.lakeLevelOf(state, ux, uz);
                if (Double.isNaN(lakeLv)) lakeLv = lvC;
                else if (!wash && Double.isFinite(lvC) && lakeLv < lvC - 0.15) continue;   // 禁止低湖向高水位河/湖倒坡溢流
                double inX = HydroState.cellCenter(ux), inZ = HydroState.cellCenter(uz);
                MacroLakes.FineLakeBasin fbUp = MacroLakes.resolveFineLakeBasin(state, ux, uz, InlandBasins.height(state, ux, uz), HydroSolver.fillLevel(state, ux, uz));
                int pathSlot = -1;
                if (fbUp != MacroLakes.NO_FINE_BASIN) {
                    if (ccRealForIn == null) ccRealForIn = unwarp(state, ccX, ccZ);
                    double[][] outReal = fbUp.traceOutletPath64(ccRealForIn[0], ccRealForIn[1]);
                    if (outReal != null && outReal.length >= 2) {
                        double[][] wOutPath = warpPathCopy(state, outReal);
                        wOutPath[wOutPath.length - 1][0] = ccX;
                        wOutPath[wOutPath.length - 1][1] = ccZ;
                        inX = wOutPath[0][0];
                        inZ = wOutPath[0][1];
                        upLakePaths[nIn] = wOutPath;
                        pathSlot = nIn;
                    }
                }
                ins[nIn++] = new double[]{inX, inZ, lakeLv, qLake, qLake, 0.0, ux, uz, 1.0, 0.0, 0.0, pathSlot};
                continue;
            }
            boolean upKarst = up.karst && !up.river && !up.wash;
            if ((!up.river && !up.wash && !upKarst) || up.dir != u) continue;
            if (up.river && !up.wash && isSubmergedForeignHead(state, ux, uz)) continue;   // 切断被抑制水下幽灵源头的无效接枝
            double[] upS = snappedCenter(state, ux, uz);
            double inX = 0.5 * (ccX + upS[0]);
            double inZ = 0.5 * (ccZ + upS[1]);
            double qIn = Math.max(0.0, up.q);   // 0080o：格边界流量 = 上游格自身流量
            boolean upWash = up.wash && !up.river && !upKarst;
            double lvUp = upWash || Double.isNaN(up.level) ? InlandBasins.height(state, ux, uz)
                : (up.river ? HydroSolver.cellLevelPass2(state, ux, uz) : up.level);
            double lvIn;
            if (upKarst) {
                double targetBankH = Double.isFinite(lvC)
                    ? lvC + HydroSolver.bankHeight(ccx, ccz, Math.max(qC, qIn))
                    : InlandBasins.height(state, ccx, ccz);
                double[] resFoot = KarstAndMarshHost.karstResurgenceFoot(state, upS[0], upS[1], ccX, ccZ, targetBankH);
                inX = resFoot[0];
                inZ = resFoot[1];
                lvIn = !wash
                    ? Math.max(lvC, Math.min(lvC + 0.5, resFoot[2] - HydroSolver.bankHeight(ccx, ccz, qIn)))
                    : InlandBasins.height(state, ux, uz);
            } else {
                lvIn = (!wash && !upWash && up.river)
                    ? HydroSolver.midLevel(state, lvUp, lvC, ux, uz, u, 0.5 * (qC + qIn))
                    : 0.5 * (lvUp + lvC);
            }
            boolean upDiff = !upKarst && (upWash != wash);
            ins[nIn++] = new double[]{inX, inZ, lvIn, qIn, qIn, upDiff ? 1.0 : 0.0, ux, uz, 0.0, upWash ? 1.0 : 0.0, upKarst ? 1.0 : 0.0, -1.0};
        }
        if (nIn > 0) {
            java.util.Arrays.sort(ins, 0, nIn, (p, q) -> Double.compare(q[4], p[4]));
            double[] m = ins[0];
            double qM = m[3];
            int mInCx = (int) m[6], mInCz = (int) m[7];
            int mainUpLakeIdx = m.length > 11 ? (int) Math.round(m[11]) : -1;
            double[][] mainUpLakePath = mainUpLakeIdx >= 0 ? upLakePaths[mainUpLakeIdx] : null;
            int mainTaper = combineTaper(m[5] > 0.5, tapEndTransition);
            double mp0x = m[0], mp0z = m[1], mp1x = ccX, mp1z = ccZ, mp2x = outX, mp2z = outZ;
            double ml0 = m[2], ml1 = lvC, ml2 = lvOut;
            if (dnLakeWarpedPts != null && !wash) {
                double safeMidH = Double.isFinite(dnLakeHalfH) ? dnLakeHalfH - HydroSolver.bankHeight(ccx, ccz, qC) : 0.5 * (lvC + ml2);
                double maxHi = Double.isFinite(ml0) ? Math.min(lvC, ml0) : lvC;
                ml1 = Math.max(ml2, Math.min(maxHi, safeMidH));
            }
            double mq0 = qM, mq2 = qOut, mq1 = 0.5 * (mq0 + mq2);
            double[] mTrim = MeanderEngine.trimDoubleSeaMouth(state, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                ml0, ml1, ml2, mq0, mq1, mq2, est, wash, c, mainTaper,
                ccx, ccz, mInCx, mInCz, outCx, outCz);
            if (mTrim != null) {
                mp1x = mTrim[0]; mp1z = mTrim[1];
                mp2x = mTrim[2]; mp2z = mTrim[3];
                ml1 = mTrim[4]; ml2 = mTrim[5];
                mq1 = mTrim[6]; mq2 = mTrim[7];
            }
            double mainEst = (est == EST_SEA || est == EST_LAKE || mTrim == null) ? est : EST_SEA;
            double[] mStr = MeanderEngine.trimToStrait(state, dnStraitPl, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                mainEst, wash, c, mainTaper, mq0, mq1, mq2, ccx, ccz, mInCx, mInCz, outCx, outCz);
            if (mStr != null) {
                mp1x = mStr[0]; mp1z = mStr[1];
                mp2x = mStr[2]; mp2z = mStr[3];
                mainTaper = (int) mStr[4];
            }
            boolean mainCubicLake = (mainUpLakePath != null || dnLakeWarpedPts != null) && mTrim == null && mStr == null;
            double[] mainCubic = mainCubicLake
                ? stabilizeLakeCubic(state, ccx, ccz, mInCx, mInCz, outCx, outCz,
                    mp0x, mp0z, ccX, ccZ, mp2x, mp2z,
                    fitCubicFromWarpedPath(concatLakePolyline(mainUpLakePath, mp0x, mp0z, ccX, ccZ, dnLakeWarpedPts, mp2x, mp2z),
                        mainUpLakePath == null, ccX, ccZ, dnLakeWarpedPts == null, ccX, ccZ))
                : null;
            if (mainCubic == null && mainUpLakePath != null && mTrim == null && mStr == null) {
                double[] fbAnchor = fallbackLakeExitAnchor(state, ccx, ccz, mInCx, mInCz, outCx, outCz,
                    mainUpLakePath, ccX, ccZ, mp2x, mp2z);
                if (fbAnchor != null) {
                    mp0x = fbAnchor[0];
                    mp0z = fbAnchor[1];
                }
            }
            if (nIn == 1) {
                nPieces++;
                int mIdx = list.size();
                boolean karstResurg = !wash && m.length > 10 && m[10] > 0.5;
                if (mainCubic != null) {
                    Piece mp = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, true,
                        mp0x, mp0z, mainCubic[0], mainCubic[1], mainCubic[2], mainCubic[3], mp2x, mp2z,
                        ml0, ml1, ml2, mq0, mq1, mq2, wash, c, mainEst, mainTaper, null, false, karstResurg, losingEnd, false,
                        false, washTermEnd, false, null, karstResurg, dnKarst);
                    if (!mp.offshore) list.add(mp);
                } else {
                    MeanderEngine.SuperReachSlice superSlice = (!wash && mainEst == 0.0 && mainTaper == 0
                            && !karstResurg && !dnKarst && !losingEnd && !tapEndTransition
                            && mTrim == null && mStr == null && mainUpLakePath == null && dnLakeWarpedPts == null)
                        ? MeanderEngine.resolvePlainSuperSlice(state, ccx, ccz)
                        : null;
                    if (superSlice != null) {
                        addPiece(state, ccx, ccz, superSlice.inCx, superSlice.inCz, superSlice.outCx, superSlice.outCz, list,
                            superSlice.p0x, superSlice.p0z, superSlice.p1x, superSlice.p1z, superSlice.p2x, superSlice.p2z,
                            superSlice.l0, superSlice.l1, superSlice.l2, superSlice.q0, superSlice.q1, superSlice.q2,
                            false, c, 0.0, 0, null, false, false, false, false,
                            false, false, false, superSlice.pl, false, false, false);
                    } else {
                        addPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, list, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                            ml0, ml1, ml2, mq0, mq1, mq2, wash, c, mainEst, mainTaper, null, false, karstResurg, losingEnd, false,
                            false, washTermEnd, false, null, karstResurg, dnKarst);
                    }
                }
                if (includeDelta) {
                    RiverCarver.addCurvedDeltaBranches(state, list, mIdx, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                        ml0, ml1, ml2, mq0, mq1, mq2, mainEst, wash, c, null);
                }
            } else {
                boolean trimmedForSea = mTrim != null;
                boolean karstResurg = !wash && m.length > 10 && m[10] > 0.5;
                for (int trimTry = 0; trimTry < 2; trimTry++) {
                    double loopEst = (est == EST_SEA || est == EST_LAKE || !trimmedForSea) ? est : EST_SEA;
                    MeanderEngine.SuperReachSlice multiSuper = (mainCubic == null && !wash && loopEst == 0.0 && mainTaper == 0
                            && !karstResurg && !dnKarst && !losingEnd && !tapEndTransition && !trimmedForSea
                            && mTrim == null && mStr == null && mainUpLakePath == null && dnLakeWarpedPts == null)
                        ? MeanderEngine.resolvePlainSuperSlice(state, ccx, ccz)
                        : null;
                    Poly superPl = (multiSuper != null && multiSuper.inCx == mInCx && multiSuper.inCz == mInCz
                            && multiSuper.outCx == outCx && multiSuper.outCz == outCz)
                        ? multiSuper.pl : null;
                    Piece mainPre = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, mainCubic != null,
                        mp0x, mp0z,
                        mainCubic != null ? mainCubic[0] : mp1x, mainCubic != null ? mainCubic[1] : mp1z,
                        mainCubic != null ? mainCubic[2] : mp1x, mainCubic != null ? mainCubic[3] : mp1z,
                        mp2x, mp2z, ml0, ml1, ml2, mq0, mq1, mq2, wash, c, loopEst, mainTaper, null,
                        false, karstResurg, losingEnd, false, false, washTermEnd, false, superPl, karstResurg, dnKarst);
                    Poly mainPoly0 = mainPre.pl;
                    double tjMax = !Double.isNaN(mainPre.tMouth) ? Math.max(0.08, Math.min(0.90, mainPre.tMouth - 0.02)) : 0.90;
                    if (loopEst == EST_SEA && !Double.isNaN(mainPre.tCoast)) {
                        double estuaryMarginT = 220.0 / Math.max(1.0, mainPoly0.arcLen);
                        tjMax = Math.max(0.08, Math.min(tjMax, mainPre.tCoast - estuaryMarginT));
                    }
                    double[] joins = new double[nIn];
                    double[][] indepOutlet = new double[nIn][];
                    java.util.List<Double> jnList0 = new java.util.ArrayList<>();
                    double qTrib0 = 0.0, qIndep0 = 0.0;
                    for (int k = 1; k < nIn; k++) {
                        double[] tr = ins[k];
                        int tInCx = (int) tr[6], tInCz = (int) tr[7];
                        boolean tribWash = wash || (tr.length > 9 ? tr[9] > 0.5 : (tr[5] > 0.5));
                        double ux = ccX - tr[0], uz = ccZ - tr[1];
                        double ul = Math.max(1e-6, HydroState.hypotFast(ux, uz));
                        double[] s0 = tribEntryStart(state, tr, ux, uz, ul, tribWash, ccx, ccz, tInCx, tInCz);
                        double[] cp = MeanderEngine.closestOnPolyVec(mainPoly0, s0[0], s0[1]);
                        double dNear = cp[0], tNear = cp[1];
                        double lead = Math.min(210.0, Math.max(52.0, 0.85 * dNear)) / Math.max(1.0, mainPoly0.arcLen);
                        double tj = Math.max(0.08, Math.min(tjMax, tNear + lead));
                        if (dNear < 85.0) {
                            double[] rayHit0 = MeanderEngine.firstRayHitOnPoly(s0[0], s0[1], s0[0] + 0.18 * ux, s0[1] + 0.18 * uz, mainPoly0);
                            if (rayHit0 != null && rayHit0[1] >= 0.05 && rayHit0[1] <= tjMax && rayHit0[1] < tj) {
                                tj = Math.max(0.08, Math.min(tj, rayHit0[1] + 0.04));
                            }
                        }
                        double tMin0 = Math.max(0.08, Math.min(tjMax, tNear));
                        for (double tc = tMin0; tc <= tjMax + 1e-6; tc += 0.02) {
                            double tCand = Math.min(tjMax, tc);
                            double lvCand = mainPre.monoLevelAt(state, tCand);
                            boolean okMono = Double.isNaN(tr[2]) || Double.isNaN(lvCand) || lvCand <= tr[2] + 1e-4;
                            double[] jpCand = MeanderEngine.polyAt(mainPoly0, tCand);
                            double cdx = jpCand[0] - s0[0], cdz = jpCand[1] - s0[1];
                            double clen = HydroState.hypotFast(cdx, cdz);
                            boolean okFwd = true;
                            if (clen > 4.0) {
                                double[] tan = MeanderEngine.polyTangentAt(mainPoly0, tCand);
                                okFwd = (cdx * tan[0] + cdz * tan[1]) / clen >= 0.15;
                            }
                            if (okMono && okFwd) {
                                tMin0 = tCand;
                                break;
                            }
                            tMin0 = tjMax;
                        }
                        tj = Math.max(tMin0, Math.min(tjMax, tj));
                        double maxRidge = 0.0;
                        if (trimmedForSea) {
                            double[] jp0 = MeanderEngine.polyAt(mainPoly0, tj);
                            double lvJ0 = quadLevel(ml0, ml1, ml2, tj);
                            double refWater = Math.max(Double.isNaN(tr[2]) ? SEA : tr[2], Double.isNaN(lvJ0) ? SEA : lvJ0);
                            for (int sIdx = 1; sIdx <= 8; sIdx++) {
                                double sf = sIdx / 9.0;
                                double sx = s0[0] + (jp0[0] - s0[0]) * sf, sz = s0[1] + (jp0[1] - s0[1]) * sf;
                                double[] ru = unwarp(state, sx, sz);
                                double ridge = HydroState.preHydroHeight(ru[0], ru[1]) - refWater;
                                if (ridge > maxRidge) maxRidge = ridge;
                            }
                            double jDx0 = jp0[0] - s0[0], jDz0 = jp0[1] - s0[1];
                            double jDist0 = HydroState.hypotFast(jDx0, jDz0);
                            double jDot0 = jDist0 > 1e-4 ? (jDx0 * ux + jDz0 * uz) / (jDist0 * ul) : 1.0;
                            if (dNear > 260.0 || maxRidge > 10.0 || (jDist0 > 220.0 && jDot0 < 0.25)) {
                                indepOutlet[k] = findIndependentSeaOutlet(state, ccx, ccz, tInCx, tInCz, s0, tr, c, tribWash, mainPoly0);
                            }
                        }
                        if (indepOutlet[k] != null) {
                            joins[k] = Double.NaN;
                            qIndep0 += tr[4];
                            continue;
                        }
                        final double joinSep = 0.06;
                        for (int guard = 0; guard < 12; guard++) {
                            boolean clash = false;
                            for (int j = 1; j < k; j++) {
                                if (!Double.isNaN(joins[j]) && Math.abs(joins[j] - tj) < joinSep) { clash = true; break; }
                            }
                            if (!clash) break;
                            double cand = tj + joinSep;
                            if (cand > tjMax) cand = tMin0 + ((cand - tMin0) % Math.max(0.06, tjMax - tMin0));
                            tj = Math.max(tMin0, Math.min(tjMax, cand));
                        }
                        joins[k] = tj;
                        jnList0.add(tj);
                        jnList0.add(tr[4]);
                        qTrib0 += tr[4];
                    }
                    double[] jn0 = new double[jnList0.size()];
                    for (int i = 0; i < jnList0.size(); i++) jn0[i] = jnList0.get(i);
                    double mq2Net0 = Math.max(0.0, mq2 - qIndep0);
                    double[] bal0 = balanceMainConfluence(mq0, mq2Net0, qTrib0, jn0);
                    double qEnd0 = bal0[0], mq1_0 = bal0[1];
                    // 二阶段汇流：第一遍先在含初版 jn0 的主干试用曲线上求得截短后最终汇流参数，再据实重写 mainPc.jn 与 qEnd
                    Piece mainTrial = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, mainCubic != null,
                        mp0x, mp0z,
                        mainCubic != null ? mainCubic[0] : mp1x, mainCubic != null ? mainCubic[1] : mp1z,
                        mainCubic != null ? mainCubic[2] : mp1x, mainCubic != null ? mainCubic[3] : mp1z,
                        mp2x, mp2z, ml0, ml1, ml2, mq0, mq1_0, qEnd0, wash, c, loopEst, mainTaper, jn0,
                        false, karstResurg, losingEnd, false, false, washTermEnd, false, superPl, karstResurg, dnKarst);
                    double[] finalJnStats = solveTributariesPass(state, ccx, ccz, ccX, ccZ, c, wash,
                        ins, nIn, joins, indepOutlet, tjMax, ml0, ml1, ml2, mainTrial, mainTrial.pl, list, false, 1.0);
                    double qTribFinal = finalJnStats[0];
                    double qIndepFinal = finalJnStats[1];
                    double[] jn = new double[finalJnStats.length - 2];
                    System.arraycopy(finalJnStats, 2, jn, 0, jn.length);
                    double mq2Net = Math.max(0.0, mq2 - qIndepFinal);
                    double[] bal = balanceMainConfluence(mq0, mq2Net, qTribFinal, jn);
                    double qEnd = bal[0], mq1Final = bal[1], tribLossScale = bal[2];
                    Piece mainFinal = createPiece(state, ccx, ccz, mInCx, mInCz, outCx, outCz, mainCubic != null,
                        mp0x, mp0z,
                        mainCubic != null ? mainCubic[0] : mp1x, mainCubic != null ? mainCubic[1] : mp1z,
                        mainCubic != null ? mainCubic[2] : mp1x, mainCubic != null ? mainCubic[3] : mp1z,
                        mp2x, mp2z, ml0, ml1, ml2, mq0, mq1Final, qEnd, wash, c, loopEst, mainTaper, jn,
                        false, karstResurg, losingEnd, false, false, washTermEnd, false, superPl, karstResurg, dnKarst);
                    if (trimTry == 0 && !wash && !Double.isNaN(mainFinal.tMouth)
                            && MeanderEngine.hasDoubleSeaMouth(state, mainFinal.pl)) {
                        double[] postTrim = MeanderEngine.trimDoubleSeaMouth(state, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                            ml0, ml1, ml2, mq0, mq1Final, qEnd, loopEst, wash, c, mainTaper,
                            ccx, ccz, mInCx, mInCz, outCx, outCz, jn);
                        if (postTrim != null) {
                            mp1x = postTrim[0]; mp1z = postTrim[1];
                            mp2x = postTrim[2]; mp2z = postTrim[3];
                            ml1 = postTrim[4]; ml2 = postTrim[5];
                            double tc = postTrim[8], omt = 1.0 - tc;
                            mq2 = omt * omt * mq0 + 2.0 * omt * tc * mq1 + tc * tc * mq2;
                            mq1 = 0.5 * (mq0 + mq2);
                            trimmedForSea = true;
                            double postEst = (est == EST_SEA || est == EST_LAKE) ? est : EST_SEA;
                            double[] postStr = MeanderEngine.trimToStrait(state, dnStraitPl, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                                postEst, wash, c, mainTaper, mq0, mq1, mq2, ccx, ccz, mInCx, mInCz, outCx, outCz);
                            if (postStr != null) {
                                mp1x = postStr[0]; mp1z = postStr[1];
                                mp2x = postStr[2]; mp2z = postStr[3];
                                mainTaper = (int) postStr[4];
                            }
                            mainCubic = mainUpLakePath != null
                                ? stabilizeLakeCubic(state, ccx, ccz, mInCx, mInCz, outCx, outCz,
                                    mp0x, mp0z, ccX, ccZ, mp2x, mp2z,
                                    fitCubicFromWarpedPath(concatLakePolyline(mainUpLakePath, mp0x, mp0z, ccX, ccZ, null, mp2x, mp2z),
                                        false, ccX, ccZ, false, ccX, ccZ))
                                : null;
                            if (mainCubic == null && mainUpLakePath != null) {
                                double[] fbAnchor = fallbackLakeExitAnchor(state, ccx, ccz, mInCx, mInCz, outCx, outCz,
                                    mainUpLakePath, ccX, ccZ, mp2x, mp2z);
                                if (fbAnchor != null) {
                                    mp0x = fbAnchor[0];
                                    mp0z = fbAnchor[1];
                                }
                            }
                            continue;
                        }
                    }
                    nPieces++;
                    int mIdx = list.size();
                    if (!mainFinal.offshore) list.add(mainFinal);
                    Piece mainPc = list.size() > mIdx ? list.get(mIdx) : null;
                    Poly mainPoly = mainFinal.pl;
                    nPieces += (int) solveTributariesPass(state, ccx, ccz, ccX, ccZ, c, wash,
                        ins, nIn, joins, indepOutlet, tjMax, ml0, ml1, ml2, mainPc, mainPoly, list, true, tribLossScale)[0];
                    if (includeDelta) {
                        RiverCarver.addCurvedDeltaBranches(state, list, mIdx, mp0x, mp0z, mp1x, mp1z, mp2x, mp2z,
                            ml0, ml1, ml2, mq0, mq1Final, qEnd, loopEst, wash, c, jn);
                    }
                    break;
                }
            }
        }
        if (nPieces == 0) {   // 源头：从格心到下游中点的匀速线性贝塞尔（区分陆地汇水 vs 冰川/喀斯特涌泉起河，并按含水层基流分额渐进递增至格出口 qOut 守恒）
            double midX = 0.5 * (ccX + outX), midZ = 0.5 * (ccZ + outZ);
            double lvMid = (Double.isNaN(lvC) || Double.isNaN(lvOut)) ? lvC : 0.5 * (lvC + lvOut);
            double[] uhHead = unwarp(state, ccX, ccZ);
            double hMacroHead = MacroTerrain.heightMacro(ccX, ccZ);
            double meltQHead = 0.0;
            if (!wash) {
                double[] fqsHead = HydroSolver.flowPair(state, ccx, ccz);
                meltQHead = fqsHead.length > 7 ? fqsHead[7] : 0.0;
            }
            double hPortalRef = Double.isFinite(lvC) ? Math.max(lvC, hMacroHead) : hMacroHead;
            // 现代 ELA 冰川消融带出水口（上游真实固态冰川融水在此格注入液态干流，配备实景蓝冰舌/冰拱门）
            boolean glacialPortal = !wash && meltQHead >= 0.35
                && Double.isFinite(lvC) && lvC >= SEA + 12.0
                && MacroClimate.temperatureAtHeight(uhHead[0], uhHead[1], hPortalRef) <= 3.5;
            boolean karstHead = false;
            double[] gHead = !wash ? com.wegener.terrain.Geology.at(uhHead[0], uhHead[1]) : null;
            if (!wash && !glacialPortal && Double.isFinite(lvC) && lvC >= SEA + 4.0) {
                double[] uo = unwarp(state, outX, outZ);
                double udx = uhHead[0] - uo[0], udz = uhHead[1] - uo[1];
                double uLen = HydroState.hypotFast(udx, udz);
                if (uLen > 1e-6) {
                    double ux = udx / uLen, uz = udz / uLen;
                    karstHead = gHead[com.wegener.terrain.Geology.CARBONATE] >= 0.35
                        && gHead[com.wegener.terrain.Geology.VOLC] < 0.30
                        && HydroState.preHydroHeight(uhHead[0] + 24.0 * ux, uhHead[1] + 24.0 * uz) >= lvC + 6.5
                        && HydroState.preHydroHeight(uhHead[0] + 48.0 * ux, uhHead[1] + 48.0 * uz) >= lvC + 10.0;
                }
            }
            boolean headTaperWidth = !wash && !glacialPortal && !karstHead;
            // 第一性原理河源起流：普通与非冰洞高山河源统一由宏观地下水基流分额 + 光滑软饱和上限起流；
            // 真冰川消融带出口（glacialPortal）同步施加软上限，杜绝单源头起手 24 格宽突变，格内渐增至出口 qOut == c.q 守恒
            double qHead0 = qC;
            if (!wash && qC > 0.0) {
                if (glacialPortal) {
                    double qGlacBase = qC * 0.36;
                    double qGlacCap = qGlacBase <= 3.2 ? qGlacBase : (3.2 + 2.8 * (qGlacBase - 3.2) / (2.8 + (qGlacBase - 3.2)));
                    qHead0 = Math.min(qC, Math.max(Math.min(qC, 0.55), qGlacCap));
                } else if (karstHead) {
                    qHead0 = Math.min(qC, Math.max(Math.min(qC, 0.45), qC * 0.58));
                } else {
                    double hSurfHead = Double.isFinite(lvC) ? lvC : hMacroHead;
                    double fHead = MacroGroundwater.macroBaseflowFraction(uhHead[0], uhHead[1], hSurfHead);
                    double qBase = qC * fHead;
                    double qCapped = qBase <= 2.8 ? qBase : (2.8 + 3.0 * (qBase - 2.8) / (3.0 + (qBase - 2.8)));
                    qHead0 = Math.min(qC, Math.max(Math.min(qC, 0.45), qCapped));
                }
            }
            double qMid = 0.5 * (qHead0 + qOut);
            int headTaper = combineTaper(!wash, tapEndTransition);
            double[] hTrim = MeanderEngine.trimDoubleSeaMouth(state, ccX, ccZ, midX, midZ, outX, outZ,
                lvC, lvMid, lvOut, qHead0, qMid, qOut, est, wash, c, headTaper,
                ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
            double hp1x = hTrim != null ? hTrim[0] : midX, hp1z = hTrim != null ? hTrim[1] : midZ;
            double hp2x = hTrim != null ? hTrim[2] : outX, hp2z = hTrim != null ? hTrim[3] : outZ;
            double hl1 = hTrim != null ? hTrim[4] : lvMid, hl2 = hTrim != null ? hTrim[5] : lvOut;
            double hq1 = hTrim != null ? hTrim[6] : qMid, hq2 = hTrim != null ? hTrim[7] : qOut;
            double headEst = (est == EST_SEA || est == EST_LAKE || hTrim == null) ? est : EST_SEA;
            double[] hStr = MeanderEngine.trimToStrait(state, dnStraitPl, ccX, ccZ, hp1x, hp1z, hp2x, hp2z,
                headEst, wash, c, headTaper, qHead0, hq1, hq2, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
            if (hStr != null) { hp1x = hStr[0]; hp1z = hStr[1]; hp2x = hStr[2]; hp2z = hStr[3]; headTaper = (int) hStr[4]; }
            double[] hc = (dnLakeWarpedPts != null && hTrim == null && hStr == null)
                ? stabilizeLakeCubic(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz,
                    ccX, ccZ, ccX, ccZ, hp2x, hp2z,
                    fitCubicFromWarpedPath(dnLakeWarpedPts, false, ccX, ccZ, false, ccX, ccZ))
                : null;
            if (hc != null) {
                if (!wash) {
                    double safeMidH = Double.isFinite(dnLakeHalfH) ? dnLakeHalfH - HydroSolver.bankHeight(ccx, ccz, qC) : hl1;
                    hl1 = Math.max(hl2, Math.min(lvC, safeMidH));
                }
                Piece hp = createPiece(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz, true,
                    ccX, ccZ, hc[0], hc[1], hc[2], hc[3], hp2x, hp2z, lvC, hl1, hl2, qHead0, hq1, hq2,
                    wash, c, headEst, headTaper, null, false, !wash, losingEnd, false, headTaperWidth, washTermEnd, false, null, false, dnKarst, karstHead,
                    glacialPortal, meltQHead);
                if (!hp.offshore) list.add(hp);
            } else {
                Piece hp = createPiece(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz, false,
                    ccX, ccZ, hp1x, hp1z, hp1x, hp1z, hp2x, hp2z, lvC, hl1, hl2, qHead0, hq1, hq2,
                    wash, c, headEst, headTaper, null, false, !wash, losingEnd, false, headTaperWidth, washTermEnd, false, null, false, dnKarst, karstHead,
                    glacialPortal, meltQHead);
                if (!hp.offshore && !wash && !Double.isNaN(hp.tMouth) && MeanderEngine.hasDoubleSeaMouth(state, hp.pl)) {
                    double[] postHTrim = MeanderEngine.trimDoubleSeaMouth(state, ccX, ccZ, hp1x, hp1z, hp2x, hp2z,
                        lvC, hl1, hl2, qHead0, hq1, hq2, headEst, wash, c, headTaper,
                        ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
                    if (postHTrim != null) {
                        hp1x = postHTrim[0]; hp1z = postHTrim[1];
                        hp2x = postHTrim[2]; hp2z = postHTrim[3];
                        hl1 = postHTrim[4]; hl2 = postHTrim[5];
                        hq1 = postHTrim[6]; hq2 = postHTrim[7];
                        headEst = (est == EST_SEA || est == EST_LAKE) ? est : EST_SEA;
                        hp = createPiece(state, ccx, ccz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz, false,
                            ccX, ccZ, hp1x, hp1z, hp1x, hp1z, hp2x, hp2z, lvC, hl1, hl2, qHead0, hq1, hq2,
                            wash, c, headEst, headTaper, null, false, !wash, losingEnd, false, headTaperWidth, washTermEnd, false, null, false, dnKarst, karstHead,
                            glacialPortal, meltQHead);
                    }
                }
                if (!hp.offshore) list.add(hp);
            }
            int hIdx = list.size() - 1;
            if (includeDelta && hIdx >= 0) {
                RiverCarver.addCurvedDeltaBranches(state, list, hIdx, ccX, ccZ, hp1x, hp1z, hp2x, hp2z,
                    lvC, hl1, hl2, qHead0, hq1, hq2, headEst, wash, c, null);
            }
        }
        return list.isEmpty() ? NO_PIECES : list.toArray(NO_PIECES);
    }

    static double[] balanceMainConfluence(double qM, double mq2Net, double qTrib, double[] jn) {
        if (mq2Net >= qTrib) {
            double qEnd = mq2Net - qTrib;
            return new double[]{qEnd, 0.5 * (qM + qEnd), 1.0};
        }
        double lossRatio = mq2Net / Math.max(1e-6, qM + qTrib);
        double qEnd = qM * lossRatio;
        if (jn != null) {
            for (int i = 1; i < jn.length; i += 2) jn[i] *= lossRatio;
        }
        return new double[]{qEnd, 0.5 * (qM + qEnd), lossRatio};
    }

    static double washBoundaryLevel(State state, int cx, int cz, double lvC, int ox, int oz, HCell other) {
        double lvOther = (other.wash && !other.river) || Double.isNaN(other.level) ? InlandBasins.height(state, ox, oz)
            : (other.river ? HydroSolver.cellLevelPass2(state, ox, oz) : other.level);
        return 0.5 * (lvC + lvOther);
    }

    static int combineTaper(boolean tapStart, boolean tapEnd) {
        return (tapStart && tapEnd) ? 2 : tapStart ? 3 : tapEnd ? 1 : 0;
    }

    /** 原始 D8 入流掩码（位 u = 邻格 c−NEIGHBORS[u] 在陆上且原始 D8 指入本格）——纯地形函数，按格缓存。 */
    static int d8InMask(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Integer m = st.d8in.get(k);
        if (m != null) return m;
        int mask = 0;
        for (int u = 0; u < 8; u++) {
            int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
            double uh = InlandBasins.height(st, ux, uz);
            if (uh >= SEA && HydroSolver.d8(st, ux, uz, uh) == u) mask |= 1 << u;
        }
        if (HydroState.ACTIVE_FINE_CLUSTERS.get().isEmpty()) {
            if (st.d8in.size() > CACHE_MAX) st.d8in.clear();   // 纯函数缓存，清空只影响性能
            st.d8in.put(k, mask);
        }
        return mask;
    }

    /** 候选河段（二次贝塞尔 P0→控制 P1→P2）：比现有最近者更近则构造 Channel。水位/流量沿段同式二次混合（段端与相邻段一致）。 */
    static Channel consider(State st, Channel best, double wx, double wz, double x, double z, Piece pc, double[] out, double[] h1box, boolean coarse) {
        return consider(st, best, wx, wz, x, z, pc, out, h1box, coarse, kthNorm(best), false, true);
    }

    static Channel consider(State st, Channel best, double wx, double wz, double x, double z, Piece pc, double[] out, double[] h1box, boolean coarse, double thr, boolean singleBest, boolean needSurface) {
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        double l0 = pc.l0, l1 = pc.l1, l2 = pc.l2, q0 = pc.q0, q1 = pc.q1, q2 = pc.q2, est = pc.est;
        boolean wash = pc.wash;
        HCell c = pc.c;
        double[] jn = pc.jn;
        Poly pl = pc.pl;
        if (MacroHydro.pieceSink != null) MacroHydro.pieceSink.accept(new Object[]{pl, wash, new double[]{q0, q1, q2, est}, jn});
        // 包围盒剪枝（折线包围盒已含蜿蜒偏移）。0080g：保留最佳与次佳两段；0080i：按 norm = 距离/谷半宽 排序，阈值是次佳者的 norm
        double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
        double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
        double dOwner = Math.max(ox, oz);
        if (dOwner >= 1520.0) return best;
        double ownerFade = dOwner > 1376.0 ? 1.0 - HydroState.sstep01((dOwner - 1376.0) / 144.0) : 1.0;
        if (ownerFade <= 1e-4) return best;
        double wMax = pc.wMax, dMax = pc.dMax, vMaxBound = pc.vMaxBound;
        double ubx = Math.max(0, Math.max(pc.bMinX - wx, wx - pc.bMaxX));
        double ubz = Math.max(0, Math.max(pc.bMinZ - wz, wz - pc.bMaxZ));
        double ub2 = ubx * ubx + ubz * ubz;
        double maxD0 = thr * vMaxBound;
        if (ub2 >= maxD0 * maxD0) return best;
        boolean hasH1 = !Double.isNaN(h1box[0]);
        double h1q = 0.0, vBound0 = vMaxBound, maxDB0 = maxD0;
        boolean lvNan = Double.isNaN(pc.minEndLv);
        if (hasH1) {
            h1q = RiverCarver.h1(h1box, x, z);
            vBound0 = vBoundFast(st, pc, pl, h1q, lvNan);
            maxDB0 = thr * vBound0;
            if (ub2 >= maxDB0 * maxDB0) return best;
        }
        double qbx0 = Math.max(0, Math.max(pc.qMinX - wx, wx - pc.qMaxX));
        double qbz0 = Math.max(0, Math.max(pc.qMinZ - wz, wz - pc.qMaxZ));
        double qLim0 = maxDB0 + 1e-6;
        boolean quadOut = (qbx0 * qbx0 + qbz0 * qbz0 >= qLim0 * qLim0);
        // 折线上最近点：分块包围盒早筛（若二次骨线包络已在 maxDB0 外，则折线亦必 < maxDB0 才可能命中，位等价早退）
        int bi = quadOut
            ? MeanderEngine.closestOnPolyBounded(pl, wx, wz, maxDB0 * maxDB0, out)
            : MeanderEngine.closestOnPoly(pl, wx, wz, out);
        if (bi < 0) return best;
        double d = Math.sqrt(out[0]), bu = out[1];
        double dRaw = d;
        double[] xs = pl.xs, zs = pl.zs;
        int n = xs.length;
        double kBack = headBackFactor(pc);
        if (bi == 0 && bu <= 1e-6 && n >= 2) {
            double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
            double pl0 = Math.sqrt(px0 * px0 + pz0 * pz0);
            if (pl0 > 1e-6) {
                double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                if (backD > 0) {
                    double bd = kBack * backD;
                    double dPen = Math.sqrt(d * d + bd * bd);
                    double best2 = dPen * dPen;
                    int altBi = bi;
                    double altBu = bu;
                    int nSeg = n - 1;
                    int chunks = pl.chunks;
                    double[] invSl2 = pl.invSl2;
                    for (int g = 0; g < chunks; g++) {
                        double gx = wx < pl.cMinX[g] ? pl.cMinX[g] - wx : (wx > pl.cMaxX[g] ? wx - pl.cMaxX[g] : 0.0);
                        double gz = wz < pl.cMinZ[g] ? pl.cMinZ[g] - wz : (wz > pl.cMaxZ[g] ? wz - pl.cMaxZ[g] : 0.0);
                        if (gx * gx + gz * gz >= best2) continue;
                        int k0 = Math.max(1, g * POLY_CHUNK), k1 = Math.min(nSeg, (g + 1) * POLY_CHUNK);
                        for (int k = k0; k < k1; k++) {
                            double ax = xs[k], az = zs[k];
                            double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                            double isl2 = invSl2[k];
                            double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                            double dxk = ax + ex * u - wx, dzk = az + ez * u - wz, d2 = dxk * dxk + dzk * dzk;
                            if (d2 < best2) { best2 = d2; altBi = k; altBu = u; }
                        }
                    }
                    if (altBi != bi) {
                        bi = altBi;
                        bu = altBu;
                        d = Math.sqrt(best2);
                    } else {
                        d = dPen;
                    }
                }
            }
        }
        if (d >= maxDB0) {
            double qbx = Math.max(0, Math.max(pc.qMinX - wx, wx - pc.qMaxX));
            double qbz = Math.max(0, Math.max(pc.qMinZ - wz, wz - pc.qMaxZ));
            double qLim = maxDB0 + 1e-6;
            if (qbx * qbx + qbz * qbz >= qLim * qLim) return best;
        }
        MeanderEngine.closestOnQuad(wx, wz, pc, out);
        double vd = out[0], tvHard = out[1];
        double vdRaw = vd;
        if (Math.min(d, vd) >= maxDB0) return best;
        if (!hasH1) {
            h1q = RiverCarver.h1(h1box, x, z);
            vBound0 = vBoundFast(st, pc, pl, h1q, lvNan);
            maxDB0 = thr * vBound0;
            if (Math.min(d, vd) >= maxDB0) return best;
        }
        double[] hwHead = pc.headWorld(st);
        double rawBackPlane = (hwHead[0] - x) * hwHead[2] + (hwHead[1] - z) * hwHead[3];
        rawBackPlane -= headTipPad(pc, dRaw);
        double backPlane = 0.0;
        if (rawBackPlane > 0.0) {
            double hx = pl.xs.length > 0 ? pl.xs[0] : p0x;
            double hz = pl.zs.length > 0 ? pl.zs[0] : p0z;
            double distHead = HydroState.hypotFast(wx - hx, wz - hz);
            double headExcess = Math.max(0.0, distHead - dRaw);
            double fadeW = Math.max(14.0, 2.6 * rawBackPlane);
            backPlane = rawBackPlane * (1.0 - HydroState.sstep01((headExcess - 2.0) / fadeW));
        }
        if (!lvNan && backPlane > 0.0) {
            double bPre = Math.min(backPlane, Math.min(dRaw, vdRaw));
            if (bPre > 0.0) {
                double sBackLb = pc.karstResurg ? 0.38 : (0.92 + 0.38 * pc.arid * ((!wash && pc.canFjord) ? 0.0 : 1.0));
                double backFarLb = sBackLb * (bPre * bPre) / (bPre + (pc.karstResurg ? 12.0 : 6.0));
                double minLvLb = Math.min(SEA, pc.minEndLv);
                if (!wash) minLvLb -= 26.0;
                double maxBackFloor = (!wash && h1q < Math.max(l0, Math.max(l1, l2)) + 0.55) ? 56.0 : 24.0;
                double maxBackSpan = Math.max(maxBackFloor, h1q - (minLvLb - (pc.dMax + pc.poolDepthMax) - 2.0));
                if (backFarLb / maxBackSpan >= thr) return best;
            }
        }
        double tv = MeanderEngine.smoothQuadParam(wx, wz, pc, vd, tvHard);
        double behindWeight = backPlane > 0.0 ? HydroState.sstep01(backPlane / 36.0) * (1.0 - HydroState.sstep01(tv / 0.12)) : 0.0;
        double qV = MeanderEngine.qAt(tv, q0, q1, q2, jn);
        double fwV = wash ? 1.0 : pc.mouthFlareAt(tv);
        double vlvPre = lvNan
            ? (!Double.isNaN(l1) ? l1 : InlandBasins.height(st, HydroState.cellX(p1x), HydroState.cellZ(p1z)))
            : (wash ? ((1 - tv) * (1 - tv) * l0 + 2 * tv * (1 - tv) * l1 + tv * tv * l2) : pc.valleyLevelAt(tv));
        double reliefV = 1.0 - ((1.0 - tv) * (1.0 - tv) * pl.lw0 + 2.0 * tv * (1.0 - tv) * pl.lw1 + tv * tv * pl.lw2);
        double[] hydV = wash ? null : HydroState.cmemo(st).hydVOut;
        if (!wash) {
            evalPieceHydraulics(pc, tv, qV, 0.0, vlvPre, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
        }
        double wBaseV = wash ? 10.0 : hydV[0];
        double endFade = ownerFade;
        if (!wash && pc.hasLakeInteriorFade()) {
            double lkFadeV = pc.lakeInteriorFadeAt(tv);
            if (lkFadeV <= 1e-4) return best;
            endFade *= lkFadeV;
        }
        if (!wash && !Double.isNaN(pc.tMouth)) {
            double fanLen = pc.seaCliffW >= 0.35
                ? 24.0 + 18.0 * (1.0 - pc.seaCliffW)
                : 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, c.q))) + pl.amax + 36.0;
            double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
            if (proj > fanLen) {
                double gSea = HydroState.sstep01((tv - (pc.tMouth - 0.22)) / 0.14);
                double fadeSpan = pc.seaCliffW >= 0.35 ? 32.0 : Math.max(96.0, Math.max(0.0, h1q - SEA) * 1.8);
                endFade *= 1.0 - gSea * HydroState.sstep01((proj - fanLen) / fadeSpan);
                if (endFade <= 1e-4) return best;
            }
        }
        if (lvNan && backPlane > 0.0) {
            double bPre = Math.min(backPlane, Math.min(dRaw, vdRaw));
            if (bPre > 0.0) {
                double sBackLb = pc.karstResurg ? 0.38 : (0.92 + 0.38 * pc.arid * ((!wash && pc.canFjord) ? 0.0 : 1.0));
                double backFarLb = sBackLb * (bPre * bPre) / (bPre + (pc.karstResurg ? 12.0 : 6.0));
                double minLvLb = Math.min(SEA, vlvPre);
                if (!wash) minLvLb -= 26.0;
                double maxBackFloor = (!wash && h1q < vlvPre + 0.55) ? 56.0 : 24.0;
                double maxBackSpan = Math.max(maxBackFloor, h1q - (minLvLb - (pc.dMax + pc.poolDepthMax) - 2.0));
                if (backFarLb / maxBackSpan >= thr) return best;
            }
        }
        double baseFloor = lvNan
            ? (!Double.isNaN(l1) ? Math.min(SEA, l1) : SEA)
            : Math.min(SEA, Math.min(l0, Math.min(l1, l2)));
        double snapFloor = pc.seaSnapFloor;
        if (wash) {
            double vlvSnapUb = Double.isNaN(vlvPre) ? snapFloor : RiverCarver.seaSnapFor(Math.min(vlvPre, Math.max(h1q - 1.0, baseFloor)), snapFloor);
            double cutUbW = Math.max(0.0, h1q - vlvSnapUb);
            double wWashUb = Math.max(1.0, WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, Math.max(q0, Math.max(q1, q2)) + MeanderEngine.jnPosSum(jn))));
            double fpWMaxW = pl.amax + wWashUb + 9.0 + FP_W * wWashUb;
            double vBoundW = Math.min(WASH_VALLEY_MAX,
                fpWMaxW + Math.max(2.0, Math.max(cutUbW / V_SLOPE, PLAIN_RUN * HydroState.sstep01(cutUbW / 1.5))));
            if (Math.min(d, vd) / vBoundW >= thr) return best;
        } else {
            double seaRampPre = HydroState.sstep01((h1q - baseFloor - 1.0) / 3.0);
            double cap0Lb = Math.max(h1q - Math.max(0.95 * seaRampPre, 1.0) - 2.1 * seaRampPre, baseFloor);
            double vlvSnapLb = Double.isNaN(vlvPre) ? snapFloor : RiverCarver.seaSnapFor(Math.min(vlvPre, cap0Lb), snapFloor);
            double cutUb = Math.max(0.0, h1q - vlvSnapLb);
            double islScourUb = pc.island != null ? pc.island.scourMax : 0.0;
            double wubUb = Math.max(pc.wMax + pc.poolWidthMax, wBaseV * 1.15 + islScourUb);
            double fpWMaxUb = pl.amax + Math.max(1.0, wubUb) + 9.0 + FP_W * wubUb;
            double vBoundUb = Math.min(VALLEY_MAX,
                fpWMaxUb + Math.max(2.0, Math.max(cutUb / V_SLOPE, PLAIN_RUN * HydroState.sstep01(cutUb / 1.5))));
            if (pc.canFjord) {
                double minLvFj = lvNan ? vlvSnapLb : Math.min(vlvSnapLb, Math.min(l0, Math.min(l1, l2)));
                double lvMinUb = Math.max(baseFloor, minLvFj - 24.0);
                vBoundUb = Math.max(vBoundUb, Math.min(VALLEY_MAX, pl.amax + Math.max(wubUb * 3.2 + Math.max((pc.dMax + pc.poolDepthMax) / 0.649, Math.max(0.0, h1q - lvMinUb) / 0.45), FJORD_MIN_HALF)));
            }
            if (!pc.offshore) {
                double maxEndLv = lvNan ? vlvPre : Math.max(l0, Math.max(l1, l2));
                if (h1q < maxEndLv && maxEndLv > SEA + 0.5) {
                    double extraSlackUb = pc.segSlope < 0.032 ? RiverCarver.TRENCH_MAX_EXTRA : 12.0;
                    double embUb = Math.min(VALLEY_MAX,
                        Math.max(1.0, wubUb) + extraSlackUb + 8.0 + Math.min(92.0, 5.5 * (maxEndLv - h1q)));
                    if (embUb > vBoundUb) vBoundUb = embUb;
                }
            }
            if (Math.min(d, vd) / vBoundUb >= thr) return best;
        }
        double tStart = Math.max(10.0, (wBaseV + (pc.island != null ? pc.island.scourMax : 0.0)) * 1.25);
        double tHard = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
        boolean needPoolSmooth = !wash && pc.fallDrop > 0.0 && dRaw > wBaseV;
        double tSm = (dRaw > tStart || needPoolSmooth) ? smoothPolyParam(pl, wx, wz, dRaw, tHard) : tHard;
        double wallSmooth = dRaw > tStart ? HydroState.sstep01((dRaw - tStart) / 18.0) : 0.0;
        double t = wallSmooth > 0.0 ? tHard + (tSm - tHard) * wallSmooth : tHard;
        if (!wash && pc.hasLakeInteriorFade()) {
            double lkFadeT = pc.lakeInteriorFadeAt(t);
            double lkFadeV = pc.lakeInteriorFadeAt(tv);
            if (lkFadeT < lkFadeV) {
                endFade = (lkFadeV > 1e-6) ? (endFade * (lkFadeT / lkFadeV)) : 0.0;
                if (endFade <= 1e-4) return best;
            }
        }
        double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double sgx = pl.xs[bi + 1] - pl.xs[bi], sgz = pl.zs[bi + 1] - pl.zs[bi];
        double sgl = HydroState.hypotFast(sgx, sgz);
        double cpx = pl.xs[bi] + sgx * bu, cpz = pl.zs[bi] + sgz * bu;
        double smX = cpx, smZ = cpz;
        if (wallSmooth > 1e-4) {
            double[] smPt = MeanderEngine.polyAt(pl, t);
            smX = smPt[0];
            smZ = smPt[1];
        }
        double side = sgx * (wz - cpz) - sgz * (wx - cpx);                  // 左正
        double kap = pl.kap[bi] + (pl.kap[bi + 1] - pl.kap[bi]) * bu;     // 有符号曲率（左弯正）
        HydroState.CMemo mCh = HydroState.cmemo(st);
        Channel ch = mCh.scratchCh;
        if (ch != null) {
            mCh.scratchCh = null;
            ch.reset();
        } else {
            ch = new Channel();
        }
        if (sgl > 1e-6) { ch.tx = sgx / sgl; ch.tz = sgz / sgl; }
        ch.subSeaBasin = snapFloor < SEA - 0.5;
        ch.relief = 1 - ((1 - t) * (1 - t) * pl.lw0 + 2 * t * (1 - t) * pl.lw1 + t * t * pl.lw2);
        ch.dist = d;
        ch.vdist = vd;
        ch.belt = pl.amax;
        ch.upX = p0x;
        ch.upZ = p0z;
        ch.behindWeight = behindWeight;
        if (wash) {
            // 0064 干河床：窄浅刻床无水，沿程连续插值、独立干旱峡谷坡度、起点防后掏、末端流量耗尽平滑收没入沙与出窗平滑零渐隐
            double qW = Math.max(0.0, MeanderEngine.qAt(t, q0, q1, q2, jn));
            double qWV = Math.max(0.0, MeanderEngine.qAt(tv, q0, q1, q2, jn));
            double lvW = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
                ? (!Double.isNaN(l1) ? l1 : InlandBasins.height(st, HydroState.cellX(p1x), HydroState.cellZ(p1z)))
                : a0 * l0 + a1 * l1 + a2 * l2;
            double vlvW = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
                ? lvW
                : (1 - tv) * (1 - tv) * l0 + 2 * tv * (1 - tv) * l1 + tv * tv * l2;
            ch.wash = true;
            ch.bedMorph = 1.0;
            ch.width = WASH_W0 + WASH_WQ * Math.sqrt(qW);
            ch.vwidth = WASH_W0 + WASH_WQ * Math.sqrt(qWV);
            ch.depth = 0.9 + 0.4 * Math.sqrt(qW);
            if (pc.washHeadStart) {
                double headFadeT = HydroState.sstep01((t - 0.04) / 0.34);
                double headFadeV = HydroState.sstep01((tv - 0.02) / 0.30);
                double headFade = headFadeT * headFadeV;
                ch.width *= (0.20 + 0.80 * headFadeT);
                ch.vwidth *= (0.20 + 0.80 * headFadeV);
                ch.depth *= headFade;
                ownerFade *= headFade;
                if (ownerFade <= 1e-4) { mCh.scratchCh = ch; return best; }
            }
            if (pc.washTermEnd) {
                double termFade = 1.0 - HydroState.sstep01((t - 0.45) / 0.51);
                double termFadeV = 1.0 - HydroState.sstep01((tv - 0.45) / 0.51);
                ch.width *= (0.25 + 0.75 * termFade);
                ch.vwidth *= (0.25 + 0.75 * termFadeV);
                ch.depth *= termFade;
                ownerFade *= termFade;
                if (ownerFade <= 1e-4) { mCh.scratchCh = ch; return best; }
            }
            if (pc.hasLakeInteriorFade()) {
                double lkFadeW = pc.lakeInteriorFadeAt(t);
                if (lkFadeW <= 1e-4) { mCh.scratchCh = ch; return best; }
                ownerFade *= lkFadeW;
            }
            ch.arid = pc.arid;
            ch.rockHard = pc.rockHard;
            ch.segSlope = pc.segSlope;
            double seaRampW = HydroState.sstep01((h1q - SEA - 1.0) / 3.0);
            double capW = Math.max(h1q - Math.max(0.95 * seaRampW, 0.2 + 0.8 * ch.relief), SEA);
            ch.rawLevel = lvW;
            double lvSnapW = RiverCarver.seaSnap(!Double.isNaN(lvW) && lvW > capW ? capW : lvW);
            double vlvSnapW = RiverCarver.seaSnap(Math.min(vlvW, capW));
            double backRiseW = 0.0, backNormW = 0.0;
            if (backPlane > 0.0) {
                double b = Math.min(backPlane, vdRaw);
                if (b > 0.0) {
                    double wwW = Math.max(1.0, ch.width);
                    double uClose = 1.0 - HydroState.sstep01((d - wwW - 24.0) / Math.max(48.0, 2.0 * wwW));
                    double uBack = uClose * (1.0 - HydroState.sstep01((b - 24.0) / 48.0));
                    double steepW = (pc.taper == 1 || pc.taper == 2) ? 1.0
                        : Math.max(HydroState.sstep01((pc.fallDrop - 2.0) / 8.0), HydroState.sstep01((pc.segSlope - 0.025) / 0.065));
                    double sBackFar = (0.16 + 0.10 * pc.arid) + ((0.92 + 0.38 * pc.arid) - (0.16 + 0.10 * pc.arid)) * steepW;
                    double kFar = 18.0 - 12.0 * steepW;
                    double backFar = sBackFar * (b * b) / (b + kFar);
                    double sBackNear = (0.22 + 0.10 * pc.arid) + ((1.25 + 0.25 * pc.arid) - (0.22 + 0.10 * pc.arid)) * steepW;
                    double kNear = 12.0 - 9.5 * steepW;
                    double backNear = sBackNear * (b * b) / (b + kNear);
                    backRiseW = backFar + (backNear - backFar) * uBack;
                    double lvRef = Math.min(lvSnapW, vlvSnapW);
                    double backSpan = Math.max(24.0, h1q - (lvRef - ch.depth - 2.0));
                    backNormW = backRiseW / backSpan;
                    if (backNormW >= thr) { mCh.scratchCh = ch; return best; }
                }
            }
            ch.backRise = backRiseW;
            ch.level = lvSnapW;
            ch.vlevel = vlvSnapW;
            ch.valleyW = RiverCarver.valleyHalfWidthRiver(ch, h1q);
            double rawNormW = Math.max(Math.min(ch.dist, ch.vdist) / ch.valleyW, backNormW);
            ch.endFade = ownerFade;
            ch.norm = ownerFade < 1.0 && rawNormW < 1.0 ? rawNormW + (1.0 - rawNormW) * (1.0 - ownerFade) : rawNormW;
            if (ch.norm >= thr) { mCh.scratchCh = ch; return best; }
            ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz; ch.smX = smX; ch.smZ = smZ;
            return singleBest ? ch : insertTopK(best, ch);
        }
        double q = MeanderEngine.qAt(t, q0, q1, q2, jn);
        // 0064 NaN 兜底：任一端水位 NaN 时退到格水位/格高
        double lv, vlvFj;
        double locFallSlope = 0.0;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = !Double.isNaN(l1) ? l1 : InlandBasins.height(st, HydroState.cellX(p1x), HydroState.cellZ(p1z));
            vlvFj = lv;
        } else {
            vlvFj = pc.valleyLevelAt(tv);
            if (pc.fallDrop > 0) {
                if (pc.lakeEntryT < 0.999 && t >= pc.lakeEntryT) {
                    lv = l2;
                    locFallSlope = 0.0;
                } else {
                    double tf = pc.effFallT(), hw = pc.fallHw;
                    double te = pc.outletEffT(t);
                    double dLat = Math.max(0.0, dRaw - (wBaseV + 2.5));
                    double latSpan = dLat > 0.0
                        ? Math.min(0.42 * pl.arcLen, dLat * Math.max(0.95, Math.min(2.4, pc.fallDrop / 24.0)))
                        : 0.0;
                    double maxHwEff = Math.max(hw, 0.5 * Math.max(0.0, 0.96 - (tf - hw)));
                    double hwEff = Math.min(maxHwEff, hw + 0.5 * latSpan / Math.max(40.0, pl.arcLen));
                    double uFall = (t - (tf - hw)) / (2.0 * hwEff);
                    double tw = 0.25 * te + 0.75 * HydroState.sstep01(uFall);
                    double a0w = (1 - tw) * (1 - tw), a1w = 2 * tw * (1 - tw), a2w = tw * tw;
                    lv = a0w * l0 + a1w * l1 + a2w * l2;
                    double endSpan = pc.lakeEntryT < 0.999 ? Math.max(pc.lakeExitT + 0.12, Math.max(0.20, pc.lakeEntryT)) : 1.0;
                    double dTeDt = (t > pc.lakeExitT && t < endSpan) ? (1.0 / Math.max(1e-6, endSpan - pc.lakeExitT)) : 0.0;
                    double dTwDt = 0.25 * dTeDt + (uFall > 0.0 && uFall < 1.0 ? 0.75 * 6.0 * uFall * (1.0 - uFall) / (2.0 * hwEff) : 0.0);
                    double dLvDtw = 2.0 * (1.0 - tw) * (l1 - l0) + 2.0 * tw * (l2 - l1);
                    locFallSlope = Math.abs(dLvDtw) * dTwDt / Math.max(1.0, pl.arcLen);
                }
            } else {
                lv = pc.nonFallLevelAt(t);
            }
        }
        // 统一物理河口/入湖/出湖展宽倍率（Savenije 指数河口 + M1 回水入湖 + 势流出湖漏斗）。
        double fw = pc.mouthFlareAt(t);
        double dpT = 0, longPool = 0, poolWid = 0;
        if (pc.fallDrop > 0) {
            double tfPool = pc.fallPoolT;
            double tPool = dRaw > wBaseV ? tHard + (tSm - tHard) * HydroState.sstep01((dRaw - wBaseV) / 10.0) : tHard;
            dpT = (tPool - tfPool) / 0.045;
            double qPool = dpT > -1.0 && dpT < 1.0 ? 1.0 - dpT * dpT : 0.0;
            longPool = qPool * qPool;
            poolWid = pc.poolWidthMax * longPool;
            ch.fallSteep = 1.0 - HydroState.sstep01((Math.abs(t - pc.fallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
            ch.fallSlope = locFallSlope;
        }
        double[] hyd = HydroState.cmemo(st).hydOut;
        evalPieceHydraulics(pc, t, q, 0.0, lv, ch.relief, ch.fallSteep, locFallSlope, fw, poolWid, true, hyd);
        double islScV = pc.island != null ? pc.island.scourAt(tv) : 0.0;
        ch.vwidth = hydV[0] * 1.15 + islScV;   // 谷底与峡湾宽度按平滑基宽定，不随局部瀑布潭 poolWid 外鼓跳变
        ch.vlevel = vlvFj;
        ch.segSlope = pc.segSlope;
        ch.width = hyd[0];
        ch.depth = hyd[1];
        ch.level = lv;
        ch.arid = pc.arid;
        double rhLoc = a0 * pc.rh0 + a1 * pc.rh1 + a2 * pc.rh2;
        ch.rockHard = rhLoc;
        ch.sedFlux = pc.sedFlux;
        double sIncCap0 = Math.max(ch.fallSteep, HydroState.sstep01((pc.segSlope - 0.012) / 0.036));
        double sInc0 = Math.max(ch.fallSteep, HydroState.sstep01((pc.segSlope - 0.035) / 0.075));
        double nonFallSteep0 = (1.0 - ch.fallSteep) * HydroState.sstep01((pc.segSlope - 0.04) / 0.16);
        double seaRamp0 = HydroState.sstep01((h1q - baseFloor - 1.0) / 3.0);
        double cap0 = Math.max(h1q - Math.max(1.45 * seaRamp0, 0.2 + 0.8 * ch.relief) - (0.95 * sIncCap0 + 1.15 * nonFallSteep0) * seaRamp0, baseFloor);
        double lvPoint0 = RiverCarver.seaSnapFor(!Double.isNaN(lv) && lv > cap0 ? cap0 : lv, snapFloor);
        double vlvSnap0 = Double.isNaN(ch.vlevel) ? lvPoint0 : RiverCarver.seaSnapFor(Math.min(ch.vlevel, cap0), snapFloor);
        double islScMax = pc.island != null ? pc.island.scourMax : 0.0;
        double wub = Math.max(hyd[0] * 1.26 + islScMax, ch.vwidth);
        double fpWMax = pl.amax + Math.max(1.0, wub) + 9.0 + FP_W * wub;
        double cut0 = Math.max(0, h1q - vlvSnap0 - FP_RISE * ch.relief);
        double kCan0 = RiverCarver.canyon(ch, cut0);
        double slp0 = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * kCan0;
        double vBound = Math.min(VALLEY_MAX, fpWMax + Math.max(2, Math.max(cut0 / slp0, PLAIN_RUN * HydroState.sstep01(cut0 / 1.5))));
        if (pc.canFjord) {
            double lvMinBound = Math.max(baseFloor, Math.min(lvPoint0, vlvSnap0) - 24.0);
            vBound = Math.max(vBound, Math.min(VALLEY_MAX, pl.amax + Math.max(wub + wub * 2.2 + Math.max((ch.depth + (longPool > 0.0 ? pc.poolDepthMax : 0.0) + (!Double.isNaN(pc.tMouth) ? 2.2 : 0.0)) / 0.649, Math.max(0, h1q - lvMinBound) / 0.45), FJORD_MIN_HALF)));
        }
        if (!pc.offshore && h1q < lv && lv > SEA + 0.5) {
            double extraSlackUb = pc.segSlope < 0.032 ? RiverCarver.TRENCH_MAX_EXTRA : 12.0;
            double embUb = Math.min(VALLEY_MAX,
                Math.max(1.0, ch.width * 1.26 + islScMax) + extraSlackUb + 8.0 + Math.min(92.0, 5.5 * (lv - h1q)));
            if (embUb > vBound) vBound = embUb;
        }
        if (Math.min(d, vd) / vBound >= thr) { mCh.scratchCh = ch; return best; }
        ch.vlevel = vlvSnap0;
        ch.fj = computeFjord(pc, x, z, vlvFj, h1q, coarse);   // 0062 / 阶段3B：更新世古雪线冷湿峡湾 + 高山冰川 U 谷
        if (ch.fj > 1e-4) {
            evalPieceHydraulics(pc, t, q, ch.fj, lv, ch.relief, ch.fallSteep, locFallSlope, fw, poolWid, true, hyd);
            evalPieceHydraulics(pc, tv, qV, ch.fj, vlvPre, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
            ch.vwidth = hydV[0] * 1.15 + islScV;
        }
        double fastSignedY = sgl > 1e-6 ? side / sgl : 0.0;
        evalReachModulation(st, pc, t, hyd[0], hyd[2], ch.fj, ch.fallSteep, rhLoc, fastSignedY, hyd);
        ch.width = hyd[0];
        ch.depth = hyd[1];
        ch.fjordSill = applyFjordSill(pc, ch, ch.fj, t);
        if (longPool > 0.0) {
            double uTrans = d / Math.max(1.0, ch.width);
            if (uTrans < 1.0) {
                double halfEllip = Math.sqrt(Math.max(0.0, 1.0 - dpT * dpT - uTrans * uTrans));
                ch.depth += pc.poolDepthMax * halfEllip;
            }
        }
        boolean isLosing = pc.losingEnd && (t > 0.55 || tv > 0.55);
        double loseT = 0.0, wWash = 0.0;
        if (isLosing) {
            loseT = HydroState.sstep01((t - 0.55) / 0.37);
            double loseV = HydroState.sstep01((tv - 0.55) / 0.37);
            double qL = Math.max(0.0, q);
            double qLV = Math.max(0.0, MeanderEngine.qAt(tv, q0, q1, q2, jn));
            wWash = WASH_W0 + WASH_WQ * Math.sqrt(qL);
            double vwWash = WASH_W0 + WASH_WQ * Math.sqrt(qLV);
            double dWash = 0.9 + 0.4 * Math.sqrt(qL);
            ch.vwidth += (vwWash - ch.vwidth) * loseV;
            ch.depth += (dWash - ch.depth) * loseT;
            ch.bedMorph = loseT;
            ch.valleyMorph = loseV;
        } else if (pc.island != null && ch.fj < 0.05 && ch.fallSteep < 0.05) {
            double eIsl = pc.island.envAt(t);
            if (eIsl > 0.0) {
                double signedY = smoothSignedSide(pl, bi, bu, wx, wz, cpx, cpz);
                double nSh = HydroState.valueNoise(st.seed ^ 0x151A5L, cpx, cpz, 36.0);
                double wIsl = pc.island.wIslMax * eIsl * (1.0 + 0.07 * nSh * HydroState.sstep01(eIsl / 0.35));
                double wScour = pc.island.alphaScour * wIsl;
                ch.width += wScour;
                if (ch.width * 1.05 > ch.vwidth) ch.vwidth = ch.width * 1.05;
                ch.islEnv = eIsl;
                ch.islHalfW = wIsl;
                ch.islOffset = pc.island.yOff;
                ch.islCrestMax = pc.island.crestMax;
                ch.islDMean0 = hyd[2];
                ch.islWBase = hyd[3];
                ch.islSignedY = signedY;
                double emergE = HydroState.sstep01((eIsl - 0.14) / 0.56);
                double rIsl = Math.abs(signedY - pc.island.yOff) / Math.max(0.5, wIsl);
                ch.islandCore = (emergE > 0.0 && rIsl < 1.0) ? emergE * Math.pow(1.0 - rIsl, 0.75) : 0.0;
            }
        }
        double vw = RiverCarver.valleyHalfWidth(ch, h1q);
        ch.valleyW = vw;
        ch.headPin = pc.karstResurg ? HydroState.sstep01(tv / 0.35) : 1.0;
        double vwPre = vw;
        if (needSurface && !coarse && !wash && !pc.offshore && h1q < lv && lv > SEA + 0.5) {
            double extraSlackPre = pc.hasTrenchCandidate() ? RiverCarver.TRENCH_MAX_EXTRA : 12.0;
            double embPre = Math.min(VALLEY_MAX,
                Math.max(1.0, ch.width) + extraSlackPre + 8.0 + Math.min(92.0, 5.5 * (lv - h1q)));
            if (embPre > vwPre) vwPre = embPre;
        }
        double distNorm0 = Math.min(ch.dist, ch.vdist) / vw;
        double distNorm = endFade < 1.0 && distNorm0 < 1.0 ? distNorm0 + (1.0 - distNorm0) * (1.0 - endFade) : distNorm0;
        double distNormPre0 = Math.min(ch.dist, ch.vdist) / vwPre;
        double distNormPre = endFade < 1.0 && distNormPre0 < 1.0 ? distNormPre0 + (1.0 - distNormPre0) * (1.0 - endFade) : distNormPre0;
        if (distNormPre >= thr) { mCh.scratchCh = ch; return best; }
        if (!needSurface && backPlane <= 0.0) {
            if (distNorm >= thr) { mCh.scratchCh = ch; return best; }
            ch.endFade = endFade;
            ch.norm = distNorm;
            ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz; ch.smX = smX; ch.smZ = smZ;
            return singleBest ? ch : insertTopK(best, ch);
        }
        double capEff = cap0;
        double slopeIncEff = sInc0;
        double braidIncEff = sIncCap0;
        // 统一湿湖岸带侵蚀基准面托底：入/出湖与平齐河道在距真实湖岸 < 28m 内不得由干岸 cap0/capEff 下切至相邻湖水位 L 以下
        double lkCapFloor = Double.NaN, lkCapW = 0.0;
        if (!coarse && !wash && !pc.offshore && Double.isFinite(lv)) {
            double[] lkInfo = mCh.lkInfoOut;
            if (MacroLakes.nearestWetLakeAt(st, x, z, 28.0, lkInfo)) {
                double dLk = lkInfo[0], lkLv = lkInfo[1];
                if (lv >= lkLv - 1.2) {
                    lkCapW = 1.0 - HydroState.sstep01((dLk - 12.0) / 16.0);
                    lkCapFloor = Math.min(lv, lkLv);
                }
            }
        }
        double bankEdge = Math.max(1.0, ch.width) + 1.5;
        double wwBank = Math.max(1.0, ch.width);
        double sLoc = Math.max(0.0, a0 * pc.s0 + a1 * pc.s1 + a2 * pc.s2);
        double slackSlopeFade = (1.0 - ch.fallSteep)
            * (1.0 - HydroState.sstep01((sLoc - 0.012) / 0.020)) * (1.0 - HydroState.sstep01(ch.fj / 0.25));
        if (pc.dnKarst) {
            slackSlopeFade *= 1.0 - HydroState.sstep01((t - 0.40) / 0.35);
        }
        double slackExtraMax = (!coarse && !wash && !isLosing && !pc.offshore && slackSlopeFade > 1e-3)
            ? Math.min(0.5 * wwBank + 4.0, 12.0) * slackSlopeFade : 0.0;
        double slackBound = slackExtraMax > 1e-3 ? wwBank + slackExtraMax : 0.0;
        double lvMono = lv;
        boolean hasMono = false;
        double lvSpan = (Double.isFinite(l0) && Double.isFinite(l2)) ? Math.abs(l0 - l2) : 0.0;
        boolean trenchCand = !coarse && !wash && !pc.offshore && pc.hasTrenchCandidate();
        double monoBaseFloor = trenchCand ? 220.0
            : ((!coarse && !wash && !pc.offshore && h1q < lv) ? 116.0 : 68.0);
        double monoExtra;
        double normalMonoExtra = Math.min(224.0, Math.max(monoBaseFloor, lvSpan * 2.4));
        if (pc.fallDrop > 0.0) {
            // 瀑布侧壁干岸单调水位查询半径随落差自适应展宽（上限 48m 保持自然峡谷尺度），确保 fallDrySpan 不被截断
            double fallBase = Math.max(Math.max(20.0, wwBank + 6.0), Math.min(48.0, pc.fallDrop * 1.10));
            double fallExtra = fallBase;
            if (!coarse && !wash && !pc.offshore && h1q < lv && ch.fallSteep < 0.60) {
                double fEmb = 116.0 * (1.0 - HydroState.sstep01((ch.fallSteep - 0.25) / 0.35));
                fallExtra = Math.max(fallBase, fEmb);
            }
            monoExtra = normalMonoExtra + (fallExtra - normalMonoExtra) * HydroState.sstep01(ch.fallSteep / 0.35);
        } else {
            monoExtra = normalMonoExtra;
        }
        double monoReach = Math.max(bankEdge, slackBound) + monoExtra;
        ch.enclosedTrench = false;
        ch.ownOutflowLakeAnchor = pc.ownOutflowLakeAnchor;
        if (!coarse && !wash && d <= monoReach) {
            double[] co = HydroState.cmemo(st).crossOut;
            if (lvSpan >= 2.0) {
                pc.projectWorldToMono(st, x, z, bi, bu, dRaw, wwBank, co);
            } else {
                pc.crossMinSlopeAndMonoAt(st, bi, bu, co);
            }
            double hCross = co[0];
            double locSlope = Math.max(pc.segSlope, co[1]);
            if (Double.isFinite(co[2])) {
                lvMono = co[2];
                hasMono = true;
            }
            double slackLvFade = HydroState.sstep01((lvMono - (baseFloor + 0.45)) / 0.85);
            double slackDepFade = HydroState.sstep01((lvMono - h1q) / 0.35) * (1.0 - HydroState.rampC1((lvMono - h1q - 1.6) / 2.6));
            double normSlackFade = 1.0 - HydroState.sstep01((distNorm - 0.65) / 0.25);
            double slackExtra = slackExtraMax * slackLvFade * slackDepFade * normSlackFade;
            // Wave 5: 侧向独立 2D 360° 封闭断层深槽查询（左=side>=0，右=side<0；端点轴向 ±halfBand 平滑过渡防端点跃变）
            if (!coarse && !wash && !isLosing && !pc.offshore && slackSlopeFade > 1e-3
                    && lvMono > SEA + 1.5 && lvMono - hCross > 0.25 && lvMono - hCross <= 13.5) {
                double signedSide = sgl > 1e-6 ? side / sgl : 0.0;
                double halfBand = Math.min(1.5, 0.25 * wwBank);
                double cachedTrenchExtra;
                if (signedSide >= halfBand) {
                    cachedTrenchExtra = pc.trenchWallExtraAt(st, bi, bu, true);
                } else if (signedSide <= -halfBand) {
                    cachedTrenchExtra = pc.trenchWallExtraAt(st, bi, bu, false);
                } else {
                    double eL = pc.trenchWallExtraAt(st, bi, bu, true);
                    double eR = pc.trenchWallExtraAt(st, bi, bu, false);
                    double wL = HydroState.sstep01((signedSide + halfBand) / Math.max(1e-6, 2.0 * halfBand));
                    cachedTrenchExtra = eR + (eL - eR) * wL;
                }
                if (cachedTrenchExtra > 0.0) {
                    double depC = lvMono - hCross;
                    double trenchFade = HydroState.sstep01((depC - 0.25) / 0.75) * (1.0 - HydroState.sstep01((depC - 11.5) / 2.0));
                    double trenchElevFade = 1.0 - HydroState.sstep01((h1q - (lvMono + 1.0)) / 8.0);
                    double trenchBackFade = backPlane > 4.0 ? 1.0 - HydroState.sstep01((backPlane - 4.0) / 18.0) : 1.0;
                    double trenchExtra = cachedTrenchExtra * slackSlopeFade * slackLvFade * trenchFade * trenchElevFade * trenchBackFade;
                    if (trenchExtra > slackExtra) {
                        slackExtra = trenchExtra;
                        ch.enclosedTrench = true;
                    }
                }
            }
            double reachFade = 1.0 - HydroState.sstep01((d - (monoReach - 24.0)) / 24.0);
            slackExtra *= reachFade;
            ch.slackMaxW = slackExtra > 1e-3 ? wwBank + slackExtra : 0.0;
            double sIncCap = Math.max(ch.fallSteep, HydroState.sstep01((locSlope - 0.012) / 0.036));
            double segSlopeGate = HydroState.sstep01((pc.segSlope - 0.025) / 0.020);
            double effBankSlope = Math.max(pc.segSlope, co[1] * segSlopeGate);
            double sInc = Math.max(ch.fallSteep, HydroState.sstep01((effBankSlope - 0.035) / 0.075));
            double nonFallSteepC = (1.0 - ch.fallSteep) * HydroState.sstep01((locSlope - 0.04) / 0.16);
            double seaRampC = HydroState.sstep01((hCross - baseFloor - 1.0) / 3.0);
            double capC = Math.max(hCross - Math.max(1.45 * seaRampC, 0.2 + 0.8 * ch.relief) - (0.95 * sIncCap + 1.15 * nonFallSteepC) * seaRampC, baseFloor);
            double capDiff = Math.max(0.0, cap0 - capC);
            double capSpan = Math.max(16.0, capDiff * 2.5);
            double fadeCap = 1.0 - HydroState.rampC1((d - bankEdge) / capSpan);
            if (capC < capEff) {
                capEff = cap0 + (capC - cap0) * fadeCap;
            }
            double fadeSlp = 1.0 - HydroState.sstep01((d - bankEdge) / 16.0);
            slopeIncEff = sInc0 + (sInc - sInc0) * fadeSlp;
            braidIncEff = sIncCap0 + (sIncCap - sIncCap0) * fadeSlp;
        } else {
            ch.slackMaxW = 0.0;
        }
        ch.slopeInc = slopeIncEff;
        ch.braidSlopeInc = braidIncEff;
        if (lkCapW > 1e-4 && Double.isFinite(lkCapFloor) && capEff < lkCapFloor) {
            capEff = capEff + (lkCapFloor - capEff) * lkCapW;
        }
        double wetZone = Math.max(wwBank, ch.slackMaxW) + 2.0;
        double lvSnap0;
        if (!coarse && !wash && hasMono && dRaw <= wetZone) {
            lvSnap0 = RiverCarver.seaSnapFor(lvMono, snapFloor);
        } else {
            double lvUse = lv;
            if (!coarse && !wash && Double.isFinite(l0) && Double.isFinite(l1) && Double.isFinite(l2)
                    && Math.abs(l0 - l2) >= 6.0 && dRaw > wwBank) {
                double[] fo = null;
                if (pc.fallDrop > 0.0) {
                    fo = HydroState.cmemo(st).crossOut;
                    fo[0] = ch.fallSteep;
                    fo[1] = ch.fallSlope;
                }
                lvUse = smoothDryBankLevel(pc, pl, wx, wz, dRaw, wwBank, lv, fo);
                if (fo != null) {
                    ch.fallSteep = fo[0];
                    ch.fallSlope = fo[1];
                }
            }
            double lvDry = !Double.isNaN(lvUse) && lvUse > capEff ? capEff : lvUse;
            double maxDrySpan = Math.max(12.0, monoReach - wetZone - 2.0);
            double normalDrySpan = Math.min(maxDrySpan, Math.max(Math.max(24.0, wwBank), Math.abs(lvDry - lvMono) * 4.0));
            // 瀑布峡谷侧壁过渡宽度按 |lvDry - lvMono| × 1.10（约 42° 峡谷岩壁，上限 48m）自适应展开，
            // 杜绝旧版固定 12m + fallSteep/0.25 骤缩在落差 30–145m 处制造 9–16 格垂直合成崖壁，同时不压平周边喀斯特陡坎
            double fallDrySpan = Math.min(maxDrySpan, Math.max(Math.max(14.0, wwBank), Math.min(48.0, Math.abs(lvDry - lvMono) * 1.10)));
            double fallDryW = pc.fallDrop > 0.0 ? HydroState.sstep01(ch.fallSteep / 0.35) : 0.0;
            double dryBlendSpan = normalDrySpan + (fallDrySpan - normalDrySpan) * fallDryW;
            if (!coarse && !wash && hasMono && dRaw < wetZone + dryBlendSpan) {
                double tDryBlend = (dRaw - wetZone) / dryBlendSpan;
                double uDryBlend = HydroState.rampC1(tDryBlend);
                lvDry = lvMono + (lvDry - lvMono) * uDryBlend;
            }
            lvSnap0 = RiverCarver.seaSnapFor(lvDry, snapFloor);
        }
        double backRise = 0.0;
        double backDist = 0.0;
        double backNorm = 0.0;
        double embLvFinal = (!coarse && !wash && hasMono) ? RiverCarver.seaSnapFor(lvMono, snapFloor) : Double.NaN;
        if (backPlane > 0.0) {
            double b = Math.min(backPlane, Math.min(dRaw, vdRaw));
            if (b > 0.0) {
                backDist = b;
                double uClose = 1.0 - HydroState.sstep01((d - wwBank - 24.0) / Math.max(48.0, 2.0 * wwBank));
                double uBack = uClose * (1.0 - HydroState.sstep01((b - 24.0) / 48.0));
                // Wave 4E (Branch 7): 仅陡瀑布/急滩/源头/喀斯特大泉出口保留全程陡 backRise；平缓等水位接缝在近端 0..20 格采用温和喇叭口渐展，
                // 超过 20..48 格平滑过渡回全谷壁坡度，严格保证在包络盒截断前追平 h1（零边界陡墙）
                double bRamp = HydroState.sstep01((b - 20.0) / 28.0);
                double steepW = (pc.taper == 1 || pc.taper == 2 || pc.upHasWaterfall) ? 1.0
                    : Math.max(bRamp, Math.max(HydroState.sstep01((pc.fallDrop - 2.0) / 8.0), HydroState.sstep01((pc.segSlope - 0.025) / 0.065)));
                double aridF = pc.arid * (1.0 - ch.fj);
                double sBackFar = pc.karstResurg ? 0.38
                    : ((0.16 + 0.10 * aridF) + ((0.92 + 0.38 * aridF) - (0.16 + 0.10 * aridF)) * steepW);
                double kFar = pc.karstResurg ? 12.0 : (18.0 - 12.0 * steepW);
                double backFar = sBackFar * (b * b) / (b + kFar);
                double sBackNear = pc.karstResurg ? 0.55
                    : ((0.22 + 0.10 * aridF) + ((1.25 + 0.25 * aridF) - (0.22 + 0.10 * aridF)) * steepW);
                double kNear = pc.karstResurg ? 6.0 : (12.0 - 9.5 * steepW);
                double backNear = sBackNear * (b * b) / (b + kNear);
                backRise = backFar + (backNear - backFar) * uBack;
                double lvRef = Double.isNaN(vlvSnap0) ? lvSnap0 : Math.min(lvSnap0, vlvSnap0);
                double embLvChk = Double.isFinite(embLvFinal) ? embLvFinal : lvSnap0;
                double backSpanFloor = (!wash && Double.isFinite(embLvChk) && h1q < embLvChk + 0.55 && embLvChk > SEA + 0.5) ? 56.0 : 24.0;
                double backSpan = Math.max(backSpanFloor, h1q - (lvRef - ch.depth - 2.0));
                backNorm = backRise / backSpan;
                if (backNorm >= thr) { mCh.scratchCh = ch; return best; }
            }
        }
        ch.backRise = backRise;
        ch.backDist = backDist;
        ch.rawLevel = lv;
        ch.level = lvSnap0;
        if (Double.isFinite(embLvFinal)) {
            ch.embankLevel = embLvFinal;
        }
        if (isLosing) {
            ch.width += (wWash - ch.width) * loseT;
            double uDry = HydroState.sstep01((t - 0.55) / 0.30);
            if (uDry > 0.0) {
                ch.wetWidth = uDry >= 0.98 ? 0.0 : ch.width * (1.0 - uDry);
                ch.waterSurf = lvSnap0 - uDry * Math.max(0.0, ch.depth - 0.2);
            }
        }
        if (h1q < lv || h1q < lvSnap0 || (Double.isFinite(ch.embankLevel) && h1q < ch.embankLevel) || ch.slackMaxW > 0.0) {
            vw = RiverCarver.valleyHalfWidth(ch, h1q);
            ch.valleyW = vw;
            distNorm0 = Math.min(ch.dist, ch.vdist) / vw;
        }
        double rawNorm = Math.max(distNorm0, backNorm);
        ch.endFade = endFade;
        ch.norm = endFade < 1.0 && rawNorm < 1.0 ? rawNorm + (1.0 - rawNorm) * (1.0 - endFade) : rawNorm;
        if (ch.norm >= thr) { mCh.scratchCh = ch; return best; }
        ch.side = side; ch.kap = kap; ch.cpx = cpx; ch.cpz = cpz; ch.smX = smX; ch.smZ = smZ;
        return singleBest ? ch : insertTopK(best, ch);
    }

    static double vBoundFast(State st, Piece pc, Poly pl, double h1q, boolean lvNan) {
        double minVlv = lvNan ? (!Double.isNaN(pc.l1) ? pc.l1 : InlandBasins.height(st, HydroState.cellX(pc.p1x), HydroState.cellZ(pc.p1z))) : pc.minEndLv;
        double baseFloor = Math.min(SEA, minVlv);
        double vlvFloor = RiverCarver.seaSnapFor(Math.min(minVlv, Math.max(baseFloor, h1q - (pc.wash ? 1.0 : 3.6))), pc.seaSnapFloor);
        double cutFast = Math.max(0.0, h1q - vlvFloor);
        double vBound0 = Math.min(pc.vMaxBound,
            pc.fpWMax + Math.max(2.0, Math.max(cutFast / V_SLOPE, PLAIN_RUN * HydroState.sstep01(cutFast / 1.5))));
        if (pc.canFjord) {
            double vfUb = Math.min(VALLEY_MAX,
                pl.amax + Math.max(3.2 * pc.vwMax + Math.max(pc.dMax / 0.649, cutFast / 0.45), FJORD_MIN_HALF));
            if (vfUb > vBound0) vBound0 = vfUb;
        }
        if (!pc.wash && !pc.offshore) {
            double maxEndLv = lvNan ? minVlv : Math.max(pc.l0, Math.max(pc.l1, pc.l2));
            if (h1q < maxEndLv && maxEndLv > SEA + 0.5) {
                double extraSlackUb = pc.segSlope < 0.032 ? RiverCarver.TRENCH_MAX_EXTRA : 12.0;
                double embUb = Math.min(pc.vMaxBound,
                    Math.max(1.0, pc.wMax) + extraSlackUb + 8.0 + Math.min(92.0, 5.5 * (maxEndLv - h1q)));
                if (embUb > vBound0) vBound0 = embUb;
            }
        }
        return vBound0;
    }

    static double pieceLevelAt(Piece pc, double t) {
        if (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) {
            return !Double.isNaN(pc.l1) ? pc.l1 : pc.l2;
        }
        if (pc.fallDrop > 0) {
            double tf = pc.effFallT();
            double te = pc.outletEffT(t);
            double u = 0.25 * te + 0.75 * HydroState.sstep01((t - (tf - pc.fallHw)) / (2.0 * pc.fallHw));
            double omt = 1.0 - u;
            return omt * omt * pc.l0 + 2.0 * omt * u * pc.l1 + u * u * pc.l2;
        }
        return pc.nonFallLevelAt(t);
    }

    static double pieceFallSteepAt(Piece pc, double t) {
        if (pc.fallDrop <= 0.0) return 0.0;
        return 1.0 - HydroState.sstep01((Math.abs(t - pc.fallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
    }

    static double pieceFallSlopeAt(Piece pc, Poly pl, double t) {
        if (pc.fallDrop <= 0.0 || Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) return 0.0;
        double tf = pc.fallT, hw = pc.fallHw;
        double uFall = (t - (tf - hw)) / (2.0 * hw);
        double tw = 0.25 * t + 0.75 * HydroState.sstep01(uFall);
        double dTwDt = 0.25 + (uFall > 0.0 && uFall < 1.0 ? 0.75 * 6.0 * uFall * (1.0 - uFall) / (2.0 * hw) : 0.0);
        double dLvDtw = 2.0 * (1.0 - tw) * (pc.l1 - pc.l0) + 2.0 * tw * (pc.l2 - pc.l1);
        return Math.abs(dLvDtw) * dTwDt / Math.max(1.0, pl.arcLen);
    }

    static double smoothPolyParam(Poly pl, double wx, double wz, double dRaw, double tHard) {
        double sig = Math.min(44.0, Math.max(12.0, 0.45 * dRaw));
        double twoSig2 = 2.0 * sig * sig;
        double invTwoSig2 = 1.0 / twoSig2;
        double dRaw2 = dRaw * dRaw;
        double lim2 = dRaw2 + 7.5 * twoSig2;
        double[] xs = pl.xs, zs = pl.zs, ts = pl.ts, segLen = pl.segLen, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1;
        int chunks = pl.chunks;
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        double sumW = 0.0, sumT = 0.0;
        for (int g = 0; g < chunks; g++) {
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            if (gx * gx + gz * gz >= lim2) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double dxk = ax + ex * u - wx, dzk = az + ez * u - wz;
                double d2 = dxk * dxk + dzk * dzk;
                if (d2 >= lim2) continue;
                double ex2 = Math.max(0.0, d2 - dRaw2);
                double wt = segLen[k] * Math.exp(-ex2 * invTwoSig2);
                double tk = ts[k] + (ts[k + 1] - ts[k]) * u;
                sumW += wt;
                sumT += wt * tk;
            }
        }
        return sumW > 0.0 ? sumT / sumW : tHard;
    }

    static double smoothDryBankLevel(Piece pc, Poly pl, double wx, double wz,
                                             double dRaw, double ww, double lv0, double[] outFall) {
        double dExcess = Math.max(0.0, dRaw - ww);
        if (dExcess <= 1e-4) return lv0;
        double sMax = Math.min(44.0, 2.0 + 1.8 * dExcess);
        double twoSig2 = 2.0 * sMax * sMax;
        double invTwoSig2 = 1.0 / twoSig2;
        double dRaw2 = dRaw * dRaw;
        double lim2 = dRaw2 + 9.0 * twoSig2;
        double[] xs = pl.xs, zs = pl.zs, ts = pl.ts, segLen = pl.segLen, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1;
        int chunks = pl.chunks;
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        boolean doFall = pc.fallDrop > 0.0 && outFall != null;
        double sumW = 0.0, sumL = 0.0, sumFS = 0.0, sumFSlp = 0.0;
        for (int g = 0; g < chunks; g++) {
            double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
            double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
            if (gx * gx + gz * gz >= lim2) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k];
                double ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double u = isl2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double dxk = ax + ex * u - wx, dzk = az + ez * u - wz;
                double d2 = dxk * dxk + dzk * dzk;
                if (d2 >= lim2) continue;
                double ex2 = Math.max(0.0, d2 - dRaw2);
                double wt = segLen[k] * Math.exp(-ex2 * invTwoSig2);
                double tk = ts[k] + (ts[k + 1] - ts[k]) * u;
                sumW += wt;
                sumL += wt * (pc.fallDrop > 0.0 ? pc.valleyLevelAt(tk) : pieceLevelAt(pc, tk));
                if (doFall) {
                    sumFS += wt * pieceFallSteepAt(pc, tk);
                    sumFSlp += wt * pieceFallSlopeAt(pc, pl, tk);
                }
            }
        }
        double halfGauss = 1.2533141373155001 * sMax;
        double d0x = xs[0] - wx, d0z = zs[0] - wz;
        double v0 = Math.max(0.0, d0x * d0x + d0z * d0z - dRaw2) * invTwoSig2;
        if (v0 < 12.0) {
            double w0 = halfGauss * Math.exp(-v0) / Math.sqrt(1.0 + Math.PI * v0);
            sumW += w0;
            sumL += w0 * pc.l0;
        }
        double d1x = xs[nSeg] - wx, d1z = zs[nSeg] - wz;
        double v1 = Math.max(0.0, d1x * d1x + d1z * d1z - dRaw2) * invTwoSig2;
        if (v1 < 12.0) {
            double w1 = halfGauss * Math.exp(-v1) / Math.sqrt(1.0 + Math.PI * v1);
            sumW += w1;
            sumL += w1 * pc.l2;
        }
        if (sumW <= 0.0) return lv0;
        double smLv = sumL / sumW;
        double b = HydroState.sstep01(dExcess / 3.0);
        if (doFall) {
            outFall[0] = outFall[0] + (sumFS / sumW - outFall[0]) * b;
            outFall[1] = outFall[1] + (sumFSlp / sumW - outFall[1]) * b;
        }
        return lv0 + (smLv - lv0) * b;
    }

    static double computeFjord(Piece pc, double x, double z, double vlvRaw, double h1q, boolean coarse) {
        boolean needCoastal = vlvRaw < SEA + 75.0;
        boolean needAlpine = pc.canFjord && vlvRaw > SEA + 26;
        if (!needCoastal && !needAlpine) return 0.0;
        double smFj;
        double tFj;
        if (coarse) {
            smFj = h1q;
            if (!(smFj > 64.5)) needCoastal = false;
            if (!(smFj > 108.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
            tFj = MacroClimate.temperature(x, z);
            if (!(tFj < 5.5)) needCoastal = false;
            if (!(tFj < 8.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
        } else {
            smFj = MacroClimate.smoothedHeight(x, z);
            if (!(smFj > 64.5)) needCoastal = false;
            if (!(smFj > 108.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
            tFj = MacroClimate.temperatureAtHeight(x, z, smFj);
            if (!(tFj < 5.5)) needCoastal = false;
            if (!(tFj < 8.0)) needAlpine = false;
            if (!needCoastal && !needAlpine) return 0.0;
        }
        double pFj = MacroClimate.precipitation(x, z);
        if (pFj <= 0.14) return 0.0;
        // 更新世入海出口冰川/峡湾冰盖高程反馈（严格对齐 SPEC #7 Ponds +96 格 ≈ 2.11 km 冰盖穹隆反馈，以千米平滑面 smFj 门控，杜绝跨瀑布 vlvRaw 陡变引起 fj 假断层，温带恒为 0）
        double coastalTroughW = 1.0 - HydroState.sstep01((smFj - 102.0) / 14.0);
        double iceDomeH = 96.0 * coastalTroughW * HydroState.sstep01((-tFj - 1.5) / 6.0) * HydroState.sstep01((pFj - 0.14) / 0.16);
        double lgmBal = MacroClimate.lgmGlacierMassBalance(x, z, smFj + iceDomeH);
        double qIceFlow = Math.max(HydroSolver.iceFluxAt(x, z), pc.qIce);
        double coastHGate = HydroState.sstep01((smFj - 66.0) / 14.0);
        double coastalFj = 0.0;
        if (needCoastal && coastHGate > 1e-5) {
            double iceAccumGate = Math.max(HydroState.sstep01(qIceFlow / 3.2), HydroState.sstep01((lgmBal + 120.0) / 480.0));
            if (iceAccumGate > 1e-5) {
                double mtn = MacroTerrain.geology(x, z)[0];
                double mtnGate = HydroState.sstep01((mtn - 20.0) / 24.0);
                double plateauGate = 0.0;
                if (mtnGate < 0.999 && smFj > 82.0) {
                    double gx = MacroClimate.smoothedHeight(x + 256.0, z) - MacroClimate.smoothedHeight(x - 256.0, z);
                    double gz = MacroClimate.smoothedHeight(x, z + 256.0) - MacroClimate.smoothedHeight(x, z - 256.0);
                    double smGrad = HydroState.hypotFast(gx, gz) * (1.0 / 512.0);
                    plateauGate = HydroState.sstep01((smFj - 82.0) / 24.0) * HydroState.sstep01((smGrad - 0.035) / 0.038);
                }
                double reliefGate = Math.max(mtnGate, plateauGate);
                if (reliefGate > 1e-5) {
                    coastalFj = HydroState.sstep01((SEA + 75.0 - vlvRaw) / 33.0) * iceAccumGate
                        * HydroState.sstep01((pFj - 0.14) / 0.10) * coastHGate * reliefGate;
                }
            }
        }
        double alpineGlac = !needAlpine ? 0.0
            : 0.85 * HydroState.sstep01((vlvRaw - (SEA + 26)) / 18) * Math.max(HydroState.sstep01(qIceFlow / 2.2), HydroState.sstep01((lgmBal + 220.0) / 540.0))
              * HydroState.sstep01((pFj - 0.16) / 0.14) * HydroState.sstep01((smFj - 108.0) / 42.0);
        return Math.max(coastalFj, alpineGlac);
    }

    /** 把候选按 norm 升序插入完整重叠加链（不再固定 TOP_K=4 驱逐 norm <= 1 的相交河段，消除多河汇聚处硬裁断）。 */
    static Channel insertTopK(Channel best, Channel cand) {
        if (best == null) return cand;
        if (cand.norm < best.norm) {
            cand.second = best;
            return cand;
        }
        Channel p = best;
        while (p.second != null && p.second.norm <= cand.norm) p = p.second;
        cand.second = p.second;
        p.second = cand;
        return best;
    }

    /** 完整重叠加链剪枝上界恒为 1.000001（所有 norm <= 1 的河谷均完整参与雕刻与护岸）。 */
    static double kthNorm(Channel best) {
        return 1.000001;
    }

    static double[] tribEntryStart(State st, double[] tr, double ux, double uz, double ul, boolean wash,
                                           int selfCx, int selfCz, int inCx, int inCz) {
        if (tr[5] > 0.5 || (tr.length > 8 && tr[8] > 0.5) || (tr.length > 10 && tr[10] > 0.5)) return new double[]{tr[0], tr[1]};
        double w0 = wash ? MeanderEngine.washPlanformWidth(tr[4]) : HydroSolver.planformHalfWidth(Math.max(0.0, tr[4]));
        double nx = -uz / ul, nz = ux / ul;
        double lat0 = MeanderEngine.meanderOffset(st, tr[0], tr[1], w0) * MeanderEngine.planformLatScale(wash) * MeanderEngine.lowland(tr[0], tr[1]);
        if (selfCx != Integer.MIN_VALUE && lat0 != 0.0) {
            double dCor = MeanderEngine.corridorClearance(st, tr[0], tr[1], inCx, inCz, selfCx, selfCz);
            lat0 = MeanderEngine.clampMeanderLat(lat0, dCor);
        } else if (lat0 != 0.0) {
            lat0 = MeanderEngine.clampMeanderLat(lat0, Double.POSITIVE_INFINITY);
        }
        return new double[]{tr[0] + nx * lat0, tr[1] + nz * lat0};
    }

    static double quadLevel(double l0, double l1, double l2, double t) {
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            return !Double.isNaN(l1) ? l1 : l2;
        }
        double omt = 1.0 - t;
        return omt * omt * l0 + 2.0 * omt * t * l1 + t * t * l2;
    }

    static double[] solveTributariesPass(State state, int ccx, int ccz, double ccX, double ccZ, HCell c, boolean wash,
                                                double[][] ins, int nIn, double[] joins, double[][] indepOutlet, double tjMax,
                                                double ml0, double ml1, double ml2, Piece mainPc, Poly mainPoly,
                                                java.util.List<Piece> list, boolean emit, double tribLossScale) {
        Poly[] acceptedTribs = new Poly[nIn];
        double[][] acceptedTribLv = new double[nIn][];
        double[] acceptedTribW = new double[nIn];
        double[] resolvedMainT = new double[nIn];
        java.util.Arrays.fill(resolvedMainT, Double.NaN);
        double wMain = wash ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, c.q))) : Discharge.halfWidth(Math.max(0.0, c.q));
        double[][] s0All = new double[nIn][];
        double[][] stubSegs = new double[nIn][];
        double[] wAll = new double[nIn];
        s0All[0] = new double[]{mainPoly.xs[0], mainPoly.zs[0]};
        wAll[0] = wMain;
        for (int j = 0; j < nIn; j++) {
            double[] trj = ins[j];
            if (j >= 1) {
                if (indepOutlet[j] != null) continue;
                boolean tribWashJ = wash || (trj.length > 9 ? trj[9] > 0.5 : (trj[5] > 0.5));
                double uxj = ccX - trj[0], uzj = ccZ - trj[1];
                double ulj = Math.max(1e-6, HydroState.hypotFast(uxj, uzj));
                s0All[j] = tribEntryStart(state, trj, uxj, uzj, ulj, tribWashJ, ccx, ccz, (int) trj[6], (int) trj[7]);
                wAll[j] = tribWashJ ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, trj[4]))) : Discharge.halfWidth(Math.max(0.0, trj[4]));
            }
            if (s0All[j] == null) continue;
            int inCxJ = (int) trj[6], inCzJ = (int) trj[7];
            double edx = inCxJ != Integer.MIN_VALUE ? trj[0] - HydroState.cellCenter(inCxJ) : (ccX - trj[0]);
            double edz = inCzJ != Integer.MIN_VALUE ? trj[1] - HydroState.cellCenter(inCzJ) : (ccZ - trj[1]);
            double edl = HydroState.hypotFast(edx, edz);
            if (edl <= 1e-6) {
                edx = ccX - trj[0];
                edz = ccZ - trj[1];
                edl = HydroState.hypotFast(edx, edz);
            }
            if (edl > 1e-6) {
                double ex = edx / edl, ez = edz / edl;
                stubSegs[j] = new double[]{
                    s0All[j][0] - 140.0 * ex, s0All[j][1] - 140.0 * ez,
                    s0All[j][0] + 14.0 * ex, s0All[j][1] + 14.0 * ez
                };
            }
        }
        int addedPieces = 0;
        double qIndepOut = 0.0;
        for (int k = 1; k < nIn; k++) {
            double[] tr = ins[k];
            int tInCx = (int) tr[6], tInCz = (int) tr[7];
            boolean tribWash = wash || (tr.length > 9 ? tr[9] > 0.5 : (tr[5] > 0.5));
            boolean tribKarstResurg = !tribWash && tr.length > 10 && tr[10] > 0.5;
            double wTrib = wAll[k] > 0.0 ? wAll[k]
                : (tribWash ? (WASH_W0 + WASH_WQ * Math.sqrt(Math.max(0.0, tr[4]))) : Discharge.halfWidth(Math.max(0.0, tr[4])));
            if (indepOutlet[k] != null) {
                double[] io = indepOutlet[k];
                int ioTaper = 3;
                int ioOutCx = HydroState.cellX(io[4]), ioOutCz = HydroState.cellZ(io[5]);
                Poly ioPoly = MeanderEngine.poly(state, io[0], io[1], io[2], io[3], io[4], io[5],
                    tr[4], tr[4], tr[4], EST_SEA, tribWash, c.q, ioTaper, null, ccx, ccz, tInCx, tInCz, ioOutCx, ioOutCz);
                boolean ok = MeanderEngine.firstPolyCrossing(ioPoly, mainPoly, false, 0.0) == null;
                if (ok) {
                    for (Piece existing : list) {
                        if (existing == mainPc) continue;
                        if (MeanderEngine.firstPolyCrossing(ioPoly, existing.pl, false, 0.0) != null) { ok = false; break; }
                    }
                }
                if (ok && !emit) {
                    for (int j = 1; j < k; j++) {
                        if (acceptedTribs[j] != null && MeanderEngine.firstPolyCrossing(ioPoly, acceptedTribs[j], false, 0.0) != null) {
                            ok = false;
                            break;
                        }
                    }
                }
                if (ok) {
                    double ioMidLv = Double.isNaN(tr[2]) ? SEA : 0.5 * (tr[2] + SEA);
                    if (emit) {
                        addedPieces++;
                        addPiece(state, ccx, ccz, tInCx, tInCz, ioOutCx, ioOutCz, list,
                            io[0], io[1], io[2], io[3], io[4], io[5],
                            tr[2], ioMidLv, SEA, tr[4], tr[4], tr[4], tribWash, c, EST_SEA, ioTaper, null, false, tribKarstResurg, false, false,
                            false, false, false, null, tribKarstResurg, false);
                    }
                    acceptedTribs[k] = ioPoly;
                    acceptedTribLv[k] = new double[]{tr[2], ioMidLv, SEA};
                    acceptedTribW[k] = wTrib;
                    qIndepOut += tr[4];
                    continue;
                }
            }
            double ux = ccX - tr[0], uz = ccZ - tr[1];
            double ul = Math.max(1e-6, HydroState.hypotFast(ux, uz));
            double dirX = ux / ul, dirZ = uz / ul;
            double[] s0 = s0All[k] != null ? s0All[k] : tribEntryStart(state, tr, ux, uz, ul, tribWash, ccx, ccz, tInCx, tInCz);
            double tNear = MeanderEngine.closestOnPolyVec(mainPoly, s0[0], s0[1])[1];
            double tMinMono = 0.08;
            if (Double.isFinite(tr[2])) {
                tMinMono = 0.97;
                for (double tc = 0.08; tc <= 0.97001; tc += 0.02) {
                    double tCand = Math.min(0.97, tc);
                    double mLv = mainPc != null ? mainPc.monoLevelAt(state, tCand) : quadLevel(ml0, ml1, ml2, tCand);
                    if (Double.isNaN(mLv) || mLv <= tr[2] + 1e-4) {
                        tMinMono = tCand;
                        break;
                    }
                }
            }
            double tMinHard = Math.min(0.95, Math.max(tMinMono, 0.08));
            double tMinAllowed = Math.min(0.95, Math.max(tMinHard, Math.min(tjMax, tNear + 0.10)));
            for (double tc = Math.min(0.97, Math.max(tMinHard, tNear)); tc <= 0.97001; tc += 0.02) {
                double tCand = Math.min(0.97, tc);
                double[] jpCand = MeanderEngine.polyAt(mainPoly, tCand);
                boolean hitsOtherStub = false;
                for (int j = 0; j < nIn; j++) {
                    if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                    if (HydroState.hypotFast(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                    double[] sg = stubSegs[j];
                    if (MeanderEngine.segIntersectParam(s0[0], s0[1], jpCand[0], jpCand[1], sg[0], sg[1], sg[2], sg[3]) != null) {
                        hitsOtherStub = true;
                        break;
                    }
                }
                if (hitsOtherStub) {
                    tMinAllowed = Math.max(tMinHard, tCand - 0.02);
                    break;
                }
                double cdx = jpCand[0] - s0[0], cdz = jpCand[1] - s0[1];
                double clen = HydroState.hypotFast(cdx, cdz);
                if (clen <= 4.0) {
                    tMinAllowed = Math.max(tMinHard, tCand);
                    break;
                }
                double[] tan = MeanderEngine.polyTangentAt(mainPoly, tCand);
                if ((cdx * tan[0] + cdz * tan[1]) / clen >= 0.15) {
                    tMinAllowed = Math.max(tMinHard, tCand);
                    break;
                }
            }
            double tMaxAllowed = Math.max(tMinAllowed, Math.min(0.97, Math.max(tjMax, tMinAllowed)));
            double tj = Double.isNaN(joins[k]) ? tMinAllowed : Math.max(tMinAllowed, Math.min(tMaxAllowed, joins[k]));
            double mainJoinT = tj;
            Poly joinTargetPoly = mainPoly;
            double joinTargetT = tj;
            double[] jp = MeanderEngine.polyAt(mainPoly, tj);
            double lvJ = mainPc != null ? mainPc.monoLevelAt(state, tj) : quadLevel(ml0, ml1, ml2, tj);
            double touchClrMain = Math.min(1.15 * (wTrib + wMain), (wTrib + wMain) + 12.0);
            int tribTaper = 5;
            double tqEnd = tr[4] * tribLossScale;
            double tqMid = 0.5 * (tr[4] + tqEnd);
            double armScale = 1.0;
            double[] chd = new double[4];
            for (int iter = 0; iter < 8; iter++) {
                chd = MeanderEngine.computeConfluenceCubicHandles(s0[0], s0[1], dirX, dirZ, jp[0], jp[1],
                    joinTargetPoly, joinTargetT, armScale);
                Poly tribPoly = MeanderEngine.polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                    tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                    ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                double bestHitPos = Double.POSITIVE_INFINITY;
                int hitTarget = -1;
                double hitTargetT = 0.0, hx = 0.0, hz = 0.0;
                double[] crossM = MeanderEngine.firstPolyConflict(tribPoly, mainPoly, touchClrMain);
                if (crossM != null && crossM[0] < bestHitPos) {
                    bestHitPos = crossM[0];
                    hitTarget = 0;
                    hitTargetT = crossM[1];
                    hx = crossM[2]; hz = crossM[3];
                }
                for (int j = 1; j < k; j++) {
                    Poly prev = acceptedTribs[j];
                    if (prev == null) continue;
                    double tClr = Math.min(1.15 * (wTrib + acceptedTribW[j]), (wTrib + acceptedTribW[j]) + 10.0);
                    double[] crossT = MeanderEngine.firstPolyConflict(tribPoly, prev, tClr);
                    if (crossT != null && crossT[0] < bestHitPos) {
                        bestHitPos = crossT[0];
                        hitTarget = j;
                        hitTargetT = crossT[1];
                        hx = crossT[2]; hz = crossT[3];
                    }
                }
                double bestStubPos = Double.POSITIVE_INFINITY;
                int hitStubIdx = -1;
                for (int j = 0; j < nIn; j++) {
                    if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                    if (HydroState.hypotFast(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                    double[] sg = stubSegs[j];
                    double clr = Math.max(18.0, wTrib + wAll[j] + 10.0);
                    double hitPos = MeanderEngine.firstPolySegmentConflict(tribPoly, sg[0], sg[1], sg[2], sg[3], clr);
                    if (hitPos >= 0.0 && hitPos < bestStubPos) {
                        bestStubPos = hitPos;
                        hitStubIdx = j;
                    }
                }
                if (hitStubIdx >= 0 && bestStubPos < bestHitPos) {
                    double[] mt = MeanderEngine.polyTangentAt(mainPoly, mainJoinT);
                    double sideDot = (s0[0] - s0All[hitStubIdx][0]) * mt[0] + (s0[1] - s0All[hitStubIdx][1]) * mt[1];
                    if (sideDot <= 0.0 && mainJoinT > tMinHard + 1e-4) {
                        mainJoinT = mainJoinT > tNear + 0.04
                            ? Math.max(tMinHard, 0.5 * (tNear + mainJoinT))
                            : Math.max(tMinHard, mainJoinT - 0.14);
                        tMinAllowed = Math.min(tMinAllowed, mainJoinT);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = MeanderEngine.polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale *= 0.5;
                    } else if (hitStubIdx >= 1 && acceptedTribs[hitStubIdx] != null && acceptedTribLv[hitStubIdx] != null) {
                        double[] plvS = acceptedTribLv[hitStubIdx];
                        double tJ = 0.92;
                        double lvCand = quadLevel(plvS[0], plvS[1], plvS[2], tJ);
                        for (double tcS = 0.45; tcS <= 0.941; tcS += 0.05) {
                            double lvS = quadLevel(plvS[0], plvS[1], plvS[2], tcS);
                            if (Double.isNaN(tr[2]) || Double.isNaN(lvS) || lvS <= tr[2] + 0.02) {
                                tJ = tcS;
                                lvCand = lvS;
                                break;
                            }
                        }
                        if (!Double.isNaN(resolvedMainT[hitStubIdx])) {
                            mainJoinT = Math.max(tMinHard, resolvedMainT[hitStubIdx]);
                        }
                        joinTargetPoly = acceptedTribs[hitStubIdx];
                        joinTargetT = tJ;
                        jp = MeanderEngine.polyAt(joinTargetPoly, tJ);
                        lvJ = lvCand;
                        armScale = Math.max(armScale, 0.65);
                    } else {
                        mainJoinT = Math.min(tMaxAllowed, mainJoinT + 0.08);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = MeanderEngine.polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale *= 0.5;
                    }
                    continue;
                }
                if (hitTarget < 0) break;
                if (hitTarget == 0) {
                    double targetEndT = Math.max(0.02, Math.min(0.97, hitTargetT));
                    if (targetEndT >= tMinAllowed) {
                        mainJoinT = Math.min(tMaxAllowed, targetEndT);
                        armScale *= 0.5;
                    } else {
                        mainJoinT = Math.max(tMinAllowed, mainJoinT);
                        armScale *= 0.35;
                    }
                    joinTargetPoly = mainPoly;
                    joinTargetT = mainJoinT;
                    jp = MeanderEngine.polyAt(mainPoly, mainJoinT);
                    lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                } else {
                    double[] plv = acceptedTribLv[hitTarget];
                    double lvCand = quadLevel(plv[0], plv[1], plv[2], hitTargetT);
                    boolean okMonoT = Double.isNaN(tr[2]) || Double.isNaN(lvCand) || lvCand <= tr[2] + 0.02;
                    double cdxT = hx - s0[0], cdzT = hz - s0[1], clenT = HydroState.hypotFast(cdxT, cdzT);
                    boolean okFwdT = clenT <= 4.0;
                    if (!okFwdT) {
                        double[] tanT = MeanderEngine.polyTangentAt(acceptedTribs[hitTarget], hitTargetT);
                        okFwdT = (cdxT * tanT[0] + cdzT * tanT[1]) / clenT >= 0.15;
                    }
                    if (okMonoT && okFwdT) {
                        if (!Double.isNaN(resolvedMainT[hitTarget])) {
                            mainJoinT = Math.max(tMinAllowed, resolvedMainT[hitTarget]);
                        }
                        joinTargetPoly = acceptedTribs[hitTarget];
                        joinTargetT = hitTargetT;
                        jp = new double[]{hx, hz};
                        lvJ = lvCand;
                        armScale *= 0.5;
                    } else {
                        mainJoinT = Math.max(tMinAllowed, mainJoinT);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = MeanderEngine.polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale *= 0.35;
                    }
                }
            }
            Poly finalTrib = null;
            for (int fixIter = 0; fixIter < 4; fixIter++) {
                chd = MeanderEngine.computeConfluenceCubicHandles(s0[0], s0[1], dirX, dirZ, jp[0], jp[1],
                    joinTargetPoly, joinTargetT, armScale);
                finalTrib = MeanderEngine.polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                    tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                    ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                double inwardBow = 0.0;
                for (int sTry = 0; sTry < 3; sTry++) {
                    boolean hitsStub = false;
                    for (int j = 0; j < nIn; j++) {
                        if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                        if (HydroState.hypotFast(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                        double[] sg = stubSegs[j];
                        double clrS = Math.max(18.0, wTrib + wAll[j] + 10.0);
                        if (MeanderEngine.firstPolySegmentConflict(finalTrib, sg[0], sg[1], sg[2], sg[3], clrS) >= 0.0) {
                            hitsStub = true;
                            break;
                        }
                    }
                    if (!hitsStub) break;
                    inwardBow += 0.32;
                    double b = Math.min(0.85, inwardBow);
                    chd = new double[]{
                        chd[0] + (ccX - chd[0]) * b,
                        chd[1] + (ccZ - chd[1]) * b,
                        chd[2] + (ccX - chd[2]) * b,
                        chd[3] + (ccZ - chd[3]) * b
                    };
                    finalTrib = MeanderEngine.polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                        tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                        ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                }
                double bestHit = Double.POSITIVE_INFINITY;
                int hitIdx = -1;
                double hitT = 0.0, hx = 0.0, hz = 0.0;
                double[] cm = MeanderEngine.firstPolyCrossing(finalTrib, mainPoly, false, 0.0);
                if (cm != null && cm[0] < bestHit) {
                    bestHit = cm[0]; hitIdx = 0; hitT = cm[1]; hx = cm[2]; hz = cm[3];
                }
                for (int j = 1; j < k; j++) {
                    Poly prev = acceptedTribs[j];
                    if (prev == null) continue;
                    double[] ct = MeanderEngine.firstPolyCrossing(finalTrib, prev, false, 0.0);
                    if (ct != null && ct[0] < bestHit) {
                        bestHit = ct[0]; hitIdx = j; hitT = ct[1]; hx = ct[2]; hz = ct[3];
                    }
                }
                if (hitIdx < 0) break;
                if (hitIdx == 0) {
                    if (hitT < tMinAllowed && fixIter == 0) {
                        mainJoinT = Math.max(tMinAllowed, mainJoinT);
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = MeanderEngine.polyAt(mainPoly, mainJoinT);
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale = 0.0;
                    } else {
                        mainJoinT = Math.max(0.0, Math.min(1.0, hitT));
                        joinTargetPoly = mainPoly;
                        joinTargetT = mainJoinT;
                        jp = new double[]{hx, hz};
                        lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                        armScale = fixIter == 0 ? Math.max(0.18, 0.35 * armScale) : 0.0;
                    }
                } else {
                    if (!Double.isNaN(resolvedMainT[hitIdx])) mainJoinT = resolvedMainT[hitIdx];
                    joinTargetPoly = acceptedTribs[hitIdx];
                    joinTargetT = hitT;
                    jp = new double[]{hx, hz};
                    double[] plv = acceptedTribLv[hitIdx];
                    double rawLvJ = quadLevel(plv[0], plv[1], plv[2], hitT);
                    lvJ = Double.isFinite(tr[2]) ? Math.min(tr[2], rawLvJ) : rawLvJ;
                    armScale = fixIter == 0 ? Math.max(0.18, 0.35 * armScale) : 0.0;
                }
            }
            if (joinTargetPoly == mainPoly && finalTrib != null && MeanderEngine.firstPolyConflict(finalTrib, mainPoly, touchClrMain) != null) {
                double dxJ = jp[0] - s0[0], dzJ = jp[1] - s0[1];
                double distJ = HydroState.hypotFast(dxJ, dzJ);
                if (distJ >= 24.0) {
                    double nx = -dzJ / distJ, nz = dxJ / distJ;
                    double[] pNear = MeanderEngine.polyAt(mainPoly, tNear);
                    double sideDot = (s0[0] - pNear[0]) * nx + (s0[1] - pNear[1]) * nz;
                    if (Math.abs(sideDot) < 4.0) {
                        double[] pMid = MeanderEngine.polyAt(mainPoly, 0.5 * (tNear + mainJoinT));
                        sideDot = -((pMid[0] - s0[0]) * nx + (pMid[1] - s0[1]) * nz);
                    }
                    double prefSign = sideDot >= 0.0 ? 1.0 : -1.0;
                    double[] baseChd = chd.clone();
                    double maxBow = Math.min(160.0, 0.40 * distJ);
                    double[] bowFracs = {0.06, 0.10, 0.16, 0.24, 0.32, 0.40};
                    boolean bowed = false;
                    for (int si = 0; si < 2 && !bowed; si++) {
                        double sign = si == 0 ? prefSign : -prefSign;
                        double ox = nx * sign, oz = nz * sign;
                        for (double frac : bowFracs) {
                            double bow = Math.min(maxBow, Math.max(touchClrMain * 1.5, frac * distJ));
                            double[] candChd = {
                                baseChd[0] + ox * bow, baseChd[1] + oz * bow,
                                baseChd[2] + ox * bow, baseChd[3] + oz * bow
                            };
                            Poly candTrib = MeanderEngine.polyCubic(state, s0[0], s0[1], candChd[0], candChd[1], candChd[2], candChd[3], jp[0], jp[1],
                                tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                                ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                            if (MeanderEngine.firstPolyConflict(candTrib, mainPoly, touchClrMain) != null) continue;
                            boolean ok = true;
                            for (int j = 1; j < k; j++) {
                                if (acceptedTribs[j] != null && MeanderEngine.firstPolyCrossing(candTrib, acceptedTribs[j], false, 0.0) != null) {
                                    ok = false;
                                    break;
                                }
                            }
                            if (!ok) continue;
                            for (int j = 0; j < nIn; j++) {
                                if (j == k || stubSegs[j] == null || s0All[j] == null) continue;
                                if (HydroState.hypotFast(s0[0] - s0All[j][0], s0[1] - s0All[j][1]) < 24.0) continue;
                                double[] sg = stubSegs[j];
                                double clrS = Math.max(18.0, wTrib + wAll[j] + 10.0);
                                if (MeanderEngine.firstPolySegmentConflict(candTrib, sg[0], sg[1], sg[2], sg[3], clrS) >= 0.0) {
                                    ok = false;
                                    break;
                                }
                            }
                            if (ok) {
                                chd = candChd;
                                finalTrib = candTrib;
                                bowed = true;
                                break;
                            }
                        }
                    }
                }
            }
            if (finalTrib != null && MeanderEngine.firstPolyCrossing(finalTrib, mainPoly, false, 0.0) != null) {
                double dxJ2 = jp[0] - s0[0], dzJ2 = jp[1] - s0[1];
                double distJ2 = HydroState.hypotFast(dxJ2, dzJ2);
                boolean bowed2 = false;
                if (distJ2 >= 24.0) {
                    double nx2 = -dzJ2 / distJ2, nz2 = dxJ2 / distJ2;
                    double[] pNear2 = MeanderEngine.polyAt(mainPoly, tNear);
                    double sideDot2 = (s0[0] - pNear2[0]) * nx2 + (s0[1] - pNear2[1]) * nz2;
                    if (Math.abs(sideDot2) < 4.0) {
                        double[] pMid2 = MeanderEngine.polyAt(mainPoly, 0.5 * (tNear + mainJoinT));
                        sideDot2 = -((pMid2[0] - s0[0]) * nx2 + (pMid2[1] - s0[1]) * nz2);
                    }
                    double prefSign2 = sideDot2 >= 0.0 ? 1.0 : -1.0;
                    double[] baseChd2 = {
                        (2.0 * s0[0] + jp[0]) / 3.0, (2.0 * s0[1] + jp[1]) / 3.0,
                        (s0[0] + 2.0 * jp[0]) / 3.0, (s0[1] + 2.0 * jp[1]) / 3.0
                    };
                    double maxBow2 = Math.min(200.0, 0.50 * distJ2);
                    double[] bowFracs2 = {0.08, 0.16, 0.24, 0.34, 0.44, 0.55};
                    for (int si = 0; si < 2 && !bowed2; si++) {
                        double sign = si == 0 ? prefSign2 : -prefSign2;
                        double ox = nx2 * sign, oz = nz2 * sign;
                        for (double frac : bowFracs2) {
                            double bow = Math.min(maxBow2, frac * distJ2);
                            double[] candChd = {
                                baseChd2[0] + ox * bow, baseChd2[1] + oz * bow,
                                baseChd2[2] + ox * bow, baseChd2[3] + oz * bow
                            };
                            Poly candTrib = MeanderEngine.polyCubic(state, s0[0], s0[1], candChd[0], candChd[1], candChd[2], candChd[3], jp[0], jp[1],
                                tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                                ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                            if (MeanderEngine.firstPolyCrossing(candTrib, mainPoly, false, 0.0) != null) continue;
                            boolean ok = true;
                            for (int j = 1; j < k; j++) {
                                if (acceptedTribs[j] != null && MeanderEngine.firstPolyCrossing(candTrib, acceptedTribs[j], false, 0.0) != null) {
                                    ok = false;
                                    break;
                                }
                            }
                            if (ok) {
                                chd = candChd;
                                finalTrib = candTrib;
                                bowed2 = true;
                                break;
                            }
                        }
                    }
                }
                for (int snapIter = 0; snapIter < 3 && finalTrib != null; snapIter++) {
                    double[] cm = MeanderEngine.firstPolyCrossing(finalTrib, mainPoly, false, 0.0);
                    if (cm == null) break;
                    mainJoinT = Math.max(0.0, Math.min(1.0, cm[1]));
                    joinTargetPoly = mainPoly;
                    joinTargetT = mainJoinT;
                    jp = new double[]{cm[2], cm[3]};
                    lvJ = mainPc != null ? mainPc.monoLevelAt(state, mainJoinT) : quadLevel(ml0, ml1, ml2, mainJoinT);
                    chd = new double[]{
                        (2.0 * s0[0] + jp[0]) / 3.0, (2.0 * s0[1] + jp[1]) / 3.0,
                        (s0[0] + 2.0 * jp[0]) / 3.0, (s0[1] + 2.0 * jp[1]) / 3.0
                    };
                    finalTrib = MeanderEngine.polyCubic(state, s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                        tr[4], tqMid, tqEnd, 0, tribWash, c.q, tribTaper, null,
                        ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE);
                }
            }
            double lvEnd = (Double.isNaN(tr[2]) || Double.isNaN(lvJ)) ? lvJ : Math.min(tr[2], lvJ);
            double lvT = (Double.isNaN(tr[2]) || Double.isNaN(lvEnd)) ? lvEnd : 0.5 * (tr[2] + lvEnd);
            if (emit) {
                addedPieces++;
                addCubicPiece(state, ccx, ccz, tInCx, tInCz, Integer.MIN_VALUE, Integer.MIN_VALUE, list,
                    s0[0], s0[1], chd[0], chd[1], chd[2], chd[3], jp[0], jp[1],
                    tr[2], lvT, lvEnd, tr[4], tqMid, tqEnd, tribWash, c, 0, tribTaper, null, false, tribKarstResurg, false, true, tribKarstResurg);
            }
            acceptedTribs[k] = finalTrib;
            acceptedTribLv[k] = new double[]{tr[2], lvT, lvEnd};
            acceptedTribW[k] = wTrib;
            resolvedMainT[k] = mainJoinT;
        }
        if (emit) return new double[]{addedPieces};
        java.util.List<Double> jnOut = new java.util.ArrayList<>();
        double qTrib = 0.0;
        for (int k = 1; k < nIn; k++) {
            if (!Double.isNaN(resolvedMainT[k])) {
                jnOut.add(Math.max(0.05, Math.min(0.95, resolvedMainT[k])));
                jnOut.add(ins[k][4]);
                qTrib += ins[k][4];
            }
        }
        double[] res = new double[2 + jnOut.size()];
        res[0] = qTrib;
        res[1] = qIndepOut;
        for (int i = 0; i < jnOut.size(); i++) res[2 + i] = jnOut.get(i);
        return res;
    }

    static double[] findIndependentSeaOutlet(State st, int ccx, int ccz, int inCx, int inCz,
                                                     double[] s0, double[] tr, HCell c, boolean wash, Poly mainPoly) {
        double ccX = HydroState.cellCenter(ccx), ccZ = HydroState.cellCenter(ccz);
        double ux = ccX - tr[0], uz = ccZ - tr[1];
        double ul = Math.max(1e-6, HydroState.hypotFast(ux, uz));
        double dirX = ux / ul, dirZ = uz / ul;
        double refH = Double.isNaN(tr[2]) ? SEA + 4.0 : tr[2];
        int taper = 3;
        final double[] angs = {0.0, 0.18, -0.18, 0.36, -0.36, 0.54, -0.54, 0.74, -0.74, 0.95, -0.95};
        final double[] lens = {200.0, 280.0, 360.0, 440.0, 520.0};
        for (double len : lens) {
            for (double ang : angs) {
                double ca = Math.cos(ang), sa = Math.sin(ang);
                double vx = dirX * ca - dirZ * sa, vz = dirX * sa + dirZ * ca;
                double ex = s0[0] + vx * len, ez = s0[1] + vz * len;
                double[] rEnd = unwarp(st, ex, ez);
                if (MacroTerrain.height(rEnd[0], rEnd[1]) >= SEA - 1.5 || !InlandBasins.isOpenOceanAt(rEnd[0], rEnd[1])) {
                    continue;
                }
                double mx = s0[0] + dirX * (0.45 * len), mz = s0[1] + dirZ * (0.45 * len);
                int outCx = HydroState.cellX(ex), outCz = HydroState.cellZ(ez);
                Poly cand = MeanderEngine.poly(st, s0[0], s0[1], mx, mz, ex, ez, tr[4], tr[4], tr[4],
                    EST_SEA, wash, c.q, taper, null, ccx, ccz, inCx, inCz, outCx, outCz);
                boolean ok = true;
                boolean seenSea = false, seenLand = false;
                for (int i = 0; i < cand.xs.length; i++) {
                    double[] r = unwarp(st, cand.xs[i], cand.zs[i]);
                    double h = HydroState.preHydroHeight(r[0], r[1]);
                    if (h > Math.max(refH, SEA) + 8.0) { ok = false; break; }
                    boolean isSea = h < 62.5 && InlandBasins.isOpenOceanAt(r[0], r[1]);
                    if (!seenSea && isSea) seenSea = true;
                    else if (seenSea && !seenLand && h >= 64.5) seenLand = true;
                    else if (seenLand && isSea) { ok = false; break; }
                }
                if (!ok || !seenSea) continue;
                if (MeanderEngine.firstPolyCrossing(cand, mainPoly, false, 0.0) != null) continue;
                return new double[]{s0[0], s0[1], mx, mz, ex, ez};
            }
        }
        return null;
    }

    /** 审计指定水文粗格的拓扑与三角洲：{pieceCount, tribCrossMain, tribCrossTrib, doubleSeaMouth, mouthCount, boundaryShift, deltaBranchCount, badDeltaCount}。 */
    public static int[] auditCellRiverTopology(int cx, int cz) {
        State st = HydroState.state();
        Piece[] pcs = cellPieces(st, cx, cz);
        int tribCrossMain = 0, tribCrossTrib = 0, doubleSea = 0, mouthCount = 0;
        int boundaryShift = 0, deltaBranchCount = 0, badDeltaCount = 0;
        int mainIdx = 0;
        double bestMainQ = -1.0;
        for (int pi = 0; pi < pcs.length; pi++) {
            Piece pc = pcs[pi];
            if (pc.taper == 6) deltaBranchCount++;
            if (!pc.wash && pc.taper != 4 && pc.taper != 5 && pc.taper != 6 && pc.q2 > bestMainQ) {
                bestMainQ = pc.q2;
                mainIdx = pi;
            }
            if (!pc.wash && (!Double.isNaN(pc.tMouth) || pc.taper == 6)) {
                if (!Double.isNaN(pc.tMouth)) mouthCount++;
                Poly pl = pc.pl;
                boolean seenSea = false, seenLandAfterSea = false, seenSea2 = false;
                for (int i = 0; i < pl.xs.length; i++) {
                    double[] u = unwarp(st, pl.xs[i], pl.zs[i]);
                    double h1 = HydroState.preHydroHeight(u[0], u[1]);
                    boolean seaPt = h1 < SEA - 1.5 && InlandBasins.isOpenOceanAt(u[0], u[1]);
                    if (!seenSea && seaPt) seenSea = true;
                    else if (seenSea && !seenLandAfterSea && h1 >= 64.5) seenLandAfterSea = true;
                    else if (seenLandAfterSea && seaPt) { seenSea2 = true; break; }
                }
                if (seenSea2) doubleSea++;
            }
            if (pc.taper == 6) {
                boolean bad = false;
                Poly pl = pc.pl;
                double[] rEnd = unwarp(st, pl.xs[pl.xs.length - 1], pl.zs[pl.xs.length - 1]);
                if (HydroState.preHydroHeight(rEnd[0], rEnd[1]) >= SEA - 1.5 || !InlandBasins.isOpenOceanAt(rEnd[0], rEnd[1])) {
                    bad = true;
                }
                boolean dSea = false, dLand = false;
                for (int i = 0; !bad && i < pl.xs.length; i++) {
                    double[] r = unwarp(st, pl.xs[i], pl.zs[i]);
                    double h1 = HydroState.preHydroHeight(r[0], r[1]);
                    if (h1 >= SEA + 5.0) { bad = true; break; }
                    boolean seaPt = h1 < SEA - 1.5 && InlandBasins.isOpenOceanAt(r[0], r[1]);
                    if (!dSea && seaPt) dSea = true;
                    else if (dSea && !dLand && h1 >= 64.5) dLand = true;
                    else if (dLand && seaPt) { bad = true; break; }
                }
                if (!bad) {
                    for (int oi = 0; oi < pcs.length; oi++) {
                        if (oi == pi) continue;
                        if (RiverCarver.deltaCrossesPoly(pl, pcs[oi].pl, false)) { bad = true; break; }
                    }
                }
                if (bad) badDeltaCount++;
            }
        }
        if (pcs.length >= 2) {
            Poly mainPl = pcs[mainIdx].pl;
            for (int b = 0; b < pcs.length; b++) {
                Piece tb = pcs[b];
                if (tb.taper == 4 || (tb.taper == 1 && tb.inCx != Integer.MIN_VALUE)) {
                    double w0 = tb.wash
                        ? MeanderEngine.washPlanformWidth(tb.q0)
                        : HydroSolver.planformHalfWidth(Math.max(0.0, tb.q0));
                    double dx0 = tb.p1x - tb.p0x, dz0 = tb.p1z - tb.p0z;
                    double dl0 = Math.max(1e-6, HydroState.hypotFast(dx0, dz0));
                    double lat0 = MeanderEngine.meanderOffset(st, tb.p0x, tb.p0z, w0) * MeanderEngine.planformLatScale(tb.wash) * MeanderEngine.lowland(tb.p0x, tb.p0z);
                    if (tb.ownerCx != Integer.MIN_VALUE && lat0 != 0.0) {
                        double dCor = MeanderEngine.corridorClearance(st, tb.p0x, tb.p0z, tb.inCx, tb.inCz, tb.ownerCx, tb.ownerCz);
                        lat0 = MeanderEngine.clampMeanderLat(lat0, dCor);
                    } else if (lat0 != 0.0) {
                        lat0 = MeanderEngine.clampMeanderLat(lat0, Double.POSITIVE_INFINITY);
                    }
                    double ex = tb.p0x + (-dz0 / dl0) * lat0;
                    double ez = tb.p0z + (dx0 / dl0) * lat0;
                    if (HydroState.hypotFast(tb.pl.xs[0] - ex, tb.pl.zs[0] - ez) > 1e-3) {
                        boundaryShift++;
                    }
                } else if (tb.taper == 5 && HydroState.hypotFast(tb.pl.xs[0] - tb.p0x, tb.pl.zs[0] - tb.p0z) > 1e-3) {
                    boundaryShift++;
                }
                if (b != mainIdx && tb.taper != 6 && MeanderEngine.firstPolyCrossing(tb.pl, mainPl, false, 0.0) != null) {
                    tribCrossMain++;
                }
            }
            for (int a = 0; a < pcs.length; a++) {
                if (a == mainIdx || pcs[a].taper == 6) continue;
                for (int b = a + 1; b < pcs.length; b++) {
                    if (b == mainIdx || pcs[b].taper == 6) continue;
                    if (MeanderEngine.firstPolyCrossing(pcs[b].pl, pcs[a].pl, false, 0.0) != null) {
                        tribCrossTrib++;
                    }
                }
            }
        }
        return new int[]{pcs.length, tribCrossMain, tribCrossTrib, doubleSea, mouthCount,
            boundaryShift, deltaBranchCount, badDeltaCount};
    }

    /** 审计给定粗格窗口内不同粗格河段在陆面/非开阔海区域是否存在跨格交叉。 */
    public static int auditCrossCellLandCrossings(int cxMin, int cxMax, int czMin, int czMax) {
        State st = HydroState.state();
        int crossings = 0;
        for (int cz = czMin; cz <= czMax; cz++) {
            for (int cx = cxMin; cx <= cxMax; cx++) {
                Piece[] pcsA = cellPieces(st, cx, cz);
                if (pcsA.length == 0) continue;
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int nx = cx + dx, nz = cz + dz;
                        if (nx < cxMin || nx > cxMax || nz < czMin || nz > czMax) continue;
                        if (nx < cx || (nx == cx && nz <= cz)) continue;
                        Piece[] pcsB = cellPieces(st, nx, nz);
                        if (pcsB.length == 0) continue;
                        for (Piece a : pcsA) {
                            if (a.offshore) continue;
                            for (Piece b : pcsB) {
                                if (b.offshore) continue;
                                if (a.bMaxX < b.bMinX || b.bMaxX < a.bMinX || a.bMaxZ < b.bMinZ || b.bMaxZ < a.bMinZ) {
                                    continue;
                                }
                                boolean sharedEnd = HydroState.hypotFast(a.p2x - b.p0x, a.p2z - b.p0z) < 1e-2
                                    || HydroState.hypotFast(b.p2x - a.p0x, b.p2z - a.p0z) < 1e-2
                                    || HydroState.hypotFast(a.p0x - b.p0x, a.p0z - b.p0z) < 1e-2;
                                double[] ax = a.pl.xs, az = a.pl.zs;
                                double[] bx = b.pl.xs, bz = b.pl.zs;
                                hitLoop:
                                for (int i = 0; i < ax.length - 1; i++) {
                                    for (int j = 0; j < bx.length - 1; j++) {
                                        double[] uv = MeanderEngine.segIntersectParam(ax[i], az[i], ax[i + 1], az[i + 1],
                                            bx[j], bz[j], bx[j + 1], bz[j + 1]);
                                        if (uv == null) continue;
                                        double ix = ax[i] + (ax[i + 1] - ax[i]) * uv[0];
                                        double iz = az[i] + (az[i + 1] - az[i]) * uv[0];
                                        if (sharedEnd && (HydroState.hypotFast(ix - a.p2x, iz - a.p2z) < 3.0
                                            || HydroState.hypotFast(ix - b.p2x, iz - b.p2z) < 3.0
                                            || HydroState.hypotFast(ix - a.p0x, iz - a.p0z) < 3.0)) {
                                            continue;
                                        }
                                        if ((i == ax.length - 2 && HydroState.hypotFast(ix - a.p2x, iz - a.p2z) < 1.5 && a.est == EST_LAKE)
                                            || (j == bx.length - 2 && HydroState.hypotFast(ix - b.p2x, iz - b.p2z) < 1.5 && b.est == EST_LAKE)) {
                                            continue;
                                        }
                                        double[] ru = unwarp(st, ix, iz);
                                        double h = HydroState.preHydroHeight(ru[0], ru[1]);
                                        if (h <= WET_SEA && InlandBasins.isOpenOceanAt(ru[0], ru[1])) {
                                            continue;
                                        }
                                        if (a.est == EST_LAKE && b.est == EST_LAKE) {
                                            double lkLv = MacroLakes.nearWetLakeLevel(st, ru[0], ru[1]);
                                            if (Double.isFinite(lkLv) && h < lkLv) {
                                                continue;
                                            }
                                        }
                                        crossings++;
                                        break hitLoop;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return crossings;
    }


    // ===== Piece lazy geometry/profile helpers (delegated from MacroHydro.Piece) =====
    static double[] pieceHeadWorld(Piece pc, State st) {
        double[] hw = pc.headWorld;
        if (hw != null) return hw;
        // 锚定到真实蜿蜒折线起点 pl[0]，避免跨格偏移使 pl[0] 落入未蜿蜒 p0 法平面后方并在河道开端堆出水坝
        double[] u0 = (pc.pl.xs.length > 0) ? unwarp(st, pc.pl.xs[0], pc.pl.zs[0]) : unwarp(st, pc.p0x, pc.p0z);
        double utx = pc.t0x, utz = pc.t0z;
        if (pc.pl.xs.length >= 2) {
            double[] uEnd = unwarp(st, pc.pl.xs[pc.pl.xs.length - 1], pc.pl.zs[pc.pl.xs.length - 1]);
            for (int i = 1; i < pc.pl.xs.length; i++) {
                double[] ui = unwarp(st, pc.pl.xs[i], pc.pl.zs[i]);
                double dx = ui[0] - u0[0], dz = ui[1] - u0[1];
                double len = Math.sqrt(dx * dx + dz * dz);
                if (len >= 16.0 || i == pc.pl.xs.length - 1) {
                    if (len > 1e-6) {
                        utx = dx / len;
                        utz = dz / len;
                        break;
                    }
                }
            }
            if (utx == 0.0 && utz == 0.0) {
                double dx = uEnd[0] - u0[0], dz = uEnd[1] - u0[1];
                double len = Math.sqrt(dx * dx + dz * dz);
                if (len > 1e-6) { utx = dx / len; utz = dz / len; }
            }
        }
        hw = new double[] {u0[0], u0[1], utx, utz};
        pc.headWorld = hw;
        return hw;
    }

    static boolean pieceHasTrenchCandidate(Piece pc) {
        byte f = pc.mayBeTrench;
        if (f != 0) return f == 2;
        boolean yes = false;
        if (!pc.wash && !pc.offshore && pc.segSlope < 0.032
                && Double.isFinite(pc.l0) && Double.isFinite(pc.l1) && Double.isFinite(pc.l2)) {
            double lvHi = Math.max(pc.l0, Math.max(pc.l1, pc.l2));
            if (lvHi > SEA + 1.5) {
                int n = pc.pl.xs.length;
                if (n >= 1) {
                    int[] idxs = {0, n >> 2, n >> 1, (n * 3) >> 2, n - 1};
                    double dT = !Double.isNaN(pc.tMouth) ? Math.min(0.5, 200.0 / Math.max(1.0, pc.pl.arcLen)) : 0.0;
                    double[] hydK = new double[3];
                    for (int idx : idxs) {
                        double tk = pc.pl.ts[idx];
                        double lvAt = pieceLevelAt(pc, tk);
                        if (Double.isFinite(lvAt) && lvAt > SEA + 1.5) {
                            double px = pc.pl.xs[idx], pz = pc.pl.zs[idx];
                            double thr = lvAt - 0.35;
                            if (HydroState.preHydroHeight(px, pz) < thr) {
                                yes = true;
                                break;
                            }
                            int idxLo = Math.max(0, idx - 2);
                            int idxHi = Math.min(n - 1, idx + 2);
                            double tx = pc.pl.xs[idxHi] - pc.pl.xs[idxLo];
                            double tz = pc.pl.zs[idxHi] - pc.pl.zs[idxLo];
                            if (tx * tx + tz * tz < 1e-12) {
                                tx = pc.p2x - pc.p0x;
                                tz = pc.p2z - pc.p0z;
                            }
                            double tLen = HydroState.hypotFast(tx, tz);
                            if (tLen >= 1e-6) {
                                double nx = -tz / tLen, nz = tx / tLen;
                                double qk = Math.max(0.0, MeanderEngine.qAt(tk, pc.q0, pc.q1, pc.q2, pc.jn));
                                double fwk = pc.mouthFlareAt(tk);
                                double relk = 1.0 - ((1.0 - tk) * (1.0 - tk) * pc.pl.lw0 + 2.0 * tk * (1.0 - tk) * pc.pl.lw1 + tk * tk * pc.pl.lw2);
                                evalPieceHydraulics(pc, tk, qk, 0.0, lvAt, relk, 0.0, 0.0, fwk, 0.0, false, hydK);
                                double edgeOff = Math.max(1.0, hydK[0]) + 6.0;
                                if (HydroState.preHydroHeight(px + nx * edgeOff, pz + nz * edgeOff) < thr
                                        || HydroState.preHydroHeight(px - nx * edgeOff, pz - nz * edgeOff) < thr) {
                                    yes = true;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
        pc.mayBeTrench = (byte) (yes ? 2 : 1);
        return yes;
    }

    static void pieceProjectWorldToMono(Piece pc, State st, double x, double z, int bi, double bu, double dRaw, double wwBank, double[] out3) {
        double[] rxs = pc.worldX;
        double[] rzs = pc.worldZ;
        int n = pc.pl.xs.length;
        if (rxs == null && n >= 2) {
            double[] tx = new double[n];
            double[] tz = new double[n];
            for (int k = 0; k < n; k++) {
                double[] rw = unwarp(st, pc.pl.xs[k], pc.pl.zs[k]);
                tx[k] = rw[0];
                tz[k] = rw[1];
            }
            pc.worldZ = tz;
            pc.worldX = tx;
            rxs = tx;
            rzs = tz;
        }
        int biUse = bi;
        double buUse = bu;
        if (rxs != null && rzs != null && n >= 2) {
            int k0 = Math.max(0, bi - 3);
            int k1 = Math.min(n - 2, bi + 3);
            int bestK = Math.max(0, Math.min(n - 2, bi));
            double bestU = bu;
            double bestD2 = Double.POSITIVE_INFINITY;
            double px0 = x, pz0 = z;
            for (int k = k0; k <= k1; k++) {
                double ax = rxs[k], az = rzs[k];
                double rx = rxs[k + 1] - ax, rz = rzs[k + 1] - az;
                double r2 = rx * rx + rz * rz;
                double u = r2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((x - ax) * rx + (z - az) * rz) / r2)) : 0.0;
                double px = ax + u * rx, pz = az + u * rz;
                double dx = x - px, dz = z - pz;
                double d2 = dx * dx + dz * dz;
                if (d2 < bestD2) {
                    bestD2 = d2;
                    bestK = k;
                    bestU = u;
                    px0 = px;
                    pz0 = pz;
                }
            }
            int jA0 = Math.max(0, bestK - 1), jA1 = Math.min(n - 1, bestK + 1);
            double spanA = Math.max(1, jA1 - jA0);
            double vxA = (rxs[jA1] - rxs[jA0]) / spanA, vzA = (rzs[jA1] - rzs[jA0]) / spanA;
            int jB = Math.min(n - 1, bestK + 1);
            int jB0 = Math.max(0, jB - 1), jB1 = Math.min(n - 1, jB + 1);
            double spanB = Math.max(1, jB1 - jB0);
            double vxB = (rxs[jB1] - rxs[jB0]) / spanB, vzB = (rzs[jB1] - rzs[jB0]) / spanB;
            double tx = vxA + (vxB - vxA) * bestU, tz = vzA + (vzB - vzA) * bestU;
            double t2 = tx * tx + tz * tz;
            double dv = t2 > 1e-9 ? Math.max(-1.0, Math.min(1.0, ((x - px0) * tx + (z - pz0) * tz) / t2)) : 0.0;
            double vpos = Math.max(0.0, Math.min(n - 1.0 - 1e-9, (bestK + bestU) + dv));
            if (dRaw > wwBank && Double.isFinite(bestD2)) {
                double dW = Math.sqrt(bestD2);
                double sig = Math.min(24.0, Math.max(4.0, 0.85 * dW));
                double twoSig2 = 2.0 * sig * sig;
                double inv2s2 = 1.0 / twoSig2;
                double cutoff2 = 12.0 * twoSig2;
                double stepEst = pc.pl.arcLen / Math.max(1.0, n - 1.0);
                int pad = Math.max(4, (int) Math.ceil(3.5 * sig / Math.max(2.0, stepEst)));
                int sk0 = Math.max(0, bestK - pad);
                int sk1 = Math.min(n - 2, bestK + pad);
                double sumW = 0.0, sumV = 0.0;
                for (int k = sk0; k <= sk1; k++) {
                    double ax = rxs[k], az = rzs[k];
                    double rx = rxs[k + 1] - ax, rz = rzs[k + 1] - az;
                    double sl = Math.sqrt(rx * rx + rz * rz);
                    if (sl <= 1e-6) continue;
                    for (int m = 0; m < 4; m++) {
                        double u = (m + 0.5) * 0.25;
                        double sx = ax + u * rx, sz = az + u * rz;
                        double ex2 = Math.max(0.0, (x - sx) * (x - sx) + (z - sz) * (z - sz) - bestD2);
                        if (ex2 < cutoff2) {
                            double wt = sl * Math.exp(-ex2 * inv2s2);
                            sumW += wt;
                            sumV += wt * (k + u);
                        }
                    }
                }
                if (sk0 == 0) {
                    double rx = rxs[1] - rxs[0], rz = rzs[1] - rzs[0];
                    double sl = Math.sqrt(rx * rx + rz * rz);
                    if (sl > 1e-6) {
                        for (int e = 1; e <= 3; e++) {
                            double ax = rxs[0] - e * rx, az = rzs[0] - e * rz;
                            for (int m = 0; m < 4; m++) {
                                double u = (m + 0.5) * 0.25;
                                double sx = ax + u * rx, sz = az + u * rz;
                                double ex2 = Math.max(0.0, (x - sx) * (x - sx) + (z - sz) * (z - sz) - bestD2);
                                if (ex2 < cutoff2) {
                                    double wt = sl * Math.exp(-ex2 * inv2s2);
                                    sumW += wt;
                                    sumV += wt * (-e + u);
                                }
                            }
                        }
                    }
                }
                if (sk1 == n - 2) {
                    double rx = rxs[n - 1] - rxs[n - 2], rz = rzs[n - 1] - rzs[n - 2];
                    double sl = Math.sqrt(rx * rx + rz * rz);
                    if (sl > 1e-6) {
                        for (int e = 0; e < 3; e++) {
                            double ax = rxs[n - 1] + e * rx, az = rzs[n - 1] + e * rz;
                            for (int m = 0; m < 4; m++) {
                                double u = (m + 0.5) * 0.25;
                                double sx = ax + u * rx, sz = az + u * rz;
                                double ex2 = Math.max(0.0, (x - sx) * (x - sx) + (z - sz) * (z - sz) - bestD2);
                                if (ex2 < cutoff2) {
                                    double wt = sl * Math.exp(-ex2 * inv2s2);
                                    sumW += wt;
                                    sumV += wt * ((n - 1) + e + u);
                                }
                            }
                        }
                    }
                }
                if (sumW > 0.0) {
                    double vposSoft = Math.max(0.0, Math.min(n - 1.0 - 1e-9, sumV / sumW));
                    double uSoft = HydroState.sstep01((dRaw - wwBank) / 2.0);
                    vpos = vpos + (vposSoft - vpos) * uSoft;
                }
            }
            biUse = (int) vpos;
            buUse = vpos - biUse;
        }
        pieceCrossMinSlopeAndMonoAt(pc, st, biUse, buUse, out3);
    }

    static double pieceCrossMinAt(Piece pc, State st, int bi, double bu) {
        double[] tmp = new double[3];
        pieceCrossMinSlopeAndMonoAt(pc, st, bi, bu, tmp);
        return tmp[0];
    }

    static void pieceCrossMinAndSlopeAt(Piece pc, State st, int bi, double bu, double[] out2) {
        double[] tmp = new double[3];
        pieceCrossMinSlopeAndMonoAt(pc, st, bi, bu, tmp);
        out2[0] = tmp[0];
        out2[1] = tmp[1];
    }

    static double pieceMonoLevelAt(Piece pc, State st, double t) {
        if (pc.wash || Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) {
            return pieceLevelAt(pc, t);
        }
        int nSeg = Math.max(1, pc.pl.xs.length - 1);
        double clamped = Math.max(0.0, Math.min(1.0, t));
        double f = Math.min(nSeg - 1e-9, clamped * nSeg);
        int bi = Math.max(0, Math.min(nSeg - 1, (int) f));
        double bu = Math.max(0.0, Math.min(1.0, f - bi));
        double[] out3 = new double[3];
        pieceCrossMinSlopeAndMonoAt(pc, st, bi, bu, out3);
        return Double.isFinite(out3[2]) ? out3[2] : pieceLevelAt(pc, clamped);
    }

    private static double outletCrossProbeH(MacroLakes.FineLakeBasin srcLake, double lakeLevel, double rx, double rz) {
        double h = HydroState.preHydroHeight(rx, rz);
        if (srcLake != null && h < lakeLevel && srcLake.sampleWetS(rx, rz) > 0.0) {
            return lakeLevel;
        }
        return h;
    }

    static void pieceCrossMinSlopeAndMonoAt(Piece pc, State st, int bi, double bu, double[] out3) {
        double[] arr = pc.crossMinH;
        double[] slp;
        double[] mlv;
        int stride;
        int n = pc.pl.xs.length;
        if (arr == null) {
            int stStep = pc.fallDrop > 0.0 ? 1 : Piece.CROSS_STRIDE;
            int m = n <= 1 ? 1 : ((n - 1) + stStep - 1) / stStep + 1;
            arr = new double[m];
            slp = new double[m];
            mlv = new double[m];
            double[] wwArr = new double[m];
            MacroLakes.FineLakeBasin srcLake = null;
            if (!pc.wash && pc.inIsSpillLake && Double.isFinite(pc.l0)
                    && pc.inCx != Integer.MIN_VALUE && pc.inCz != Integer.MIN_VALUE) {
                MacroLakes.FineLakeBasin candBas = MacroLakes.fineBasinCachedOrResolve(st, pc.inCx, pc.inCz);
                if (candBas != null && candBas != MacroLakes.NO_FINE_BASIN && !candBas.dry && !candBas.drained) {
                    srcLake = candBas;
                }
            }
            double[] lakeDistArr = srcLake != null ? new double[m] : null;
            double dT = !Double.isNaN(pc.tMouth) ? Math.min(0.5, 200.0 / Math.max(1.0, pc.pl.arcLen)) : 0.0;
            double tfPool = pc.fallDrop > 0.0 ? pc.fallPoolT : 0.0;
            for (int s = 0; s < m; s++) {
                int idx = Math.min(n - 1, s * stStep);
                double[] r = unwarp(st, pc.pl.xs[idx], pc.pl.zs[idx]);
                double rx = r[0], rz = r[1];
                double tx, tz;
                if (idx == 0) {
                    tx = (pc.isCubic ? pc.c1x : pc.p1x) - pc.p0x;
                    tz = (pc.isCubic ? pc.c1z : pc.p1z) - pc.p0z;
                    if (tx * tx + tz * tz < 1e-12) {
                        tx = pc.p2x - pc.p0x;
                        tz = pc.p2z - pc.p0z;
                    }
                } else if (idx == n - 1) {
                    tx = pc.p2x - (pc.isCubic ? pc.c2x : pc.p1x);
                    tz = pc.p2z - (pc.isCubic ? pc.c2z : pc.p1z);
                    if (tx * tx + tz * tz < 1e-12) {
                        tx = pc.p2x - pc.p0x;
                        tz = pc.p2z - pc.p0z;
                    }
                } else {
                    tx = pc.pl.xs[idx + 1] - pc.pl.xs[idx - 1];
                    tz = pc.pl.zs[idx + 1] - pc.pl.zs[idx - 1];
                }
                double tl = Math.sqrt(tx * tx + tz * tz);
                double nx = tl > 1e-9 ? -tz / tl : 0.0;
                double nz = tl > 1e-9 ? tx / tl : 1.0;
                double tk = pc.pl.ts[idx];
                double qk = Math.max(0.0, MeanderEngine.qAt(tk, pc.q0, pc.q1, pc.q2, pc.jn));
                double fwk = pc.mouthFlareAt(tk);
                double poolWk = 0.0;
                if (pc.fallDrop > 0.0) {
                    double dp = (tk - tfPool) / 0.045;
                    if (dp > -1.0 && dp < 1.0) {
                        double qPool = 1.0 - dp * dp;
                        poolWk = pc.poolWidthMax * qPool * qPool;
                    }
                }
                double[] hydK = new double[3];
                evalPieceHydraulics(pc, tk, qk, 0.0, Double.isFinite(pc.l1) ? pc.l1 : SEA,
                    1.0 - ((1.0 - tk) * (1.0 - tk) * pc.pl.lw0 + 2.0 * tk * (1.0 - tk) * pc.pl.lw1 + tk * tk * pc.pl.lw2),
                    0.0, 0.0, fwk, poolWk, false, hydK);
                double islSc = pc.island != null ? pc.island.scourAt(tk) : 0.0;
                double wk = hydK[0] + islSc + 2.0;
                wwArr[s] = Math.max(1.0, hydK[0] + islSc);
                double minH = outletCrossProbeH(srcLake, pc.l0, rx, rz);
                minH = Math.min(minH, outletCrossProbeH(srcLake, pc.l0, rx + 0.5 * wk * nx, rz + 0.5 * wk * nz));
                minH = Math.min(minH, outletCrossProbeH(srcLake, pc.l0, rx - 0.5 * wk * nx, rz - 0.5 * wk * nz));
                minH = Math.min(minH, outletCrossProbeH(srcLake, pc.l0, rx + wk * nx, rz + wk * nz));
                minH = Math.min(minH, outletCrossProbeH(srcLake, pc.l0, rx - wk * nx, rz - wk * nz));
                arr[s] = minH;
                if (lakeDistArr != null) {
                    lakeDistArr[s] = srcLake.sampleWetDist(rx, rz);
                }
            }
            double stepVert = pc.pl.arcLen / Math.max(1.0, n - 1.0);
            for (int s = 0; s < m; s++) {
                int sLo = Math.max(0, s - 1), sHi = Math.min(m - 1, s + 1);
                int idxLo = Math.min(n - 1, sLo * stStep);
                int idxHi = Math.min(n - 1, sHi * stStep);
                double span = Math.max(1.0, (idxHi - idxLo) * stepVert);
                slp[s] = Math.abs(arr[sHi] - arr[sLo]) / span;
            }
            if (!pc.wash && Double.isFinite(pc.l0) && Double.isFinite(pc.l1) && Double.isFinite(pc.l2)) {
                double baseEnd = Math.min(pc.l0, Math.min(pc.l1, pc.l2));
                double seaFloor = Math.min(SEA, baseEnd);
                double effFallT = pc.fallDrop > 0.0 ? pc.effFallT() : 0.5;
                double[] lkTmp = new double[3];
                for (int s = 0; s < m; s++) {
                    int idx = Math.min(n - 1, s * stStep);
                    double tk = pc.pl.ts[idx];
                    double rawLv;
                    double fallSteepS = 0.0;
                    if (pc.fallDrop > 0.0) {
                        if (pc.lakeEntryT < 0.999 && tk >= pc.lakeEntryT) {
                            rawLv = pc.l2;
                        } else {
                            double te = pc.outletEffT(tk);
                            double uFall = (tk - (effFallT - pc.fallHw)) / (2.0 * pc.fallHw);
                            double tw = 0.25 * te + 0.75 * HydroState.sstep01(uFall);
                            double a0w = (1.0 - tw) * (1.0 - tw), a1w = 2.0 * tw * (1.0 - tw), a2w = tw * tw;
                            rawLv = a0w * pc.l0 + a1w * pc.l1 + a2w * pc.l2;
                            fallSteepS = 1.0 - HydroState.sstep01((Math.abs(tk - effFallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
                        }
                    } else {
                        rawLv = pc.nonFallLevelAt(tk);
                    }
                    double reliefS = 1.0 - ((1.0 - tk) * (1.0 - tk) * pc.pl.lw0 + 2.0 * tk * (1.0 - tk) * pc.pl.lw1 + tk * tk * pc.pl.lw2);
                    double locSlope = Math.max(pc.segSlope, slp[s]);
                    double sIncS = Math.max(fallSteepS, HydroState.sstep01((locSlope - 0.012) / 0.036));
                    double nonFallSteepS = (1.0 - fallSteepS) * HydroState.sstep01((locSlope - 0.04) / 0.16);
                    double seaRampS = HydroState.sstep01((arr[s] - seaFloor - 1.0) / 3.0);
                    double lipIncFade = lakeDistArr != null ? HydroState.sstep01(lakeDistArr[s] / 24.0) : 1.0;
                    double nearLkFloor = Double.NaN, nearLkW = 0.0;
                    double[] rS = unwarp(st, pc.pl.xs[idx], pc.pl.zs[idx]);
                    if (MacroLakes.nearestWetLakeAt(st, rS[0], rS[1], 28.0, lkTmp)) {
                        double dLk = lkTmp[0], lkLv = lkTmp[1];
                        if (rawLv >= lkLv - 1.2) {
                            lipIncFade = Math.min(lipIncFade, HydroState.sstep01(dLk / 24.0));
                            nearLkW = 1.0 - HydroState.sstep01((dLk - 12.0) / 16.0);
                            nearLkFloor = Math.min(rawLv, lkLv);
                        }
                    }
                    double incMargin = (Math.max(1.45 * seaRampS, 0.2 + 0.8 * reliefS)
                        + (0.95 * sIncS + 1.15 * nonFallSteepS) * seaRampS) * lipIncFade;
                    double capS = Math.max(arr[s] - incMargin, seaFloor);
                    if (nearLkW > 1e-4 && Double.isFinite(nearLkFloor) && capS < nearLkFloor) {
                        capS = capS + (nearLkFloor - capS) * nearLkW;
                    }
                    double targetS = Math.max(baseEnd, Math.min(rawLv, capS));
                    mlv[s] = (s == 0) ? Math.min(pc.l0, targetS) : Math.min(mlv[s - 1], targetS);
                }
                mlv[m - 1] = Math.min(mlv[m - 1], baseEnd);
            } else {
                java.util.Arrays.fill(mlv, Double.NaN);
            }
            pc.crossStride = stStep;
            pc.crossMinSlp = slp;
            pc.crossWetW = wwArr;
            pc.monoLv = mlv;
            pc.crossMinH = arr;
            stride = stStep;
        } else {
            slp = pc.crossMinSlp;
            mlv = pc.monoLv;
            stride = pc.crossStride;
        }
        int m = arr.length;
        if (m <= 1) {
            out3[0] = arr[0];
            out3[1] = slp != null ? slp[0] : 0.0;
            out3[2] = mlv != null ? mlv[0] : Double.NaN;
            return;
        }
        double vpos = bi + bu;
        int lastBase = (m - 2) * stride;
        if (vpos >= lastBase) {
            double denom = Math.max(1.0, (n - 1) - lastBase);
            double u = Math.max(0.0, Math.min(1.0, (vpos - lastBase) / denom));
            out3[0] = arr[m - 2] + (arr[m - 1] - arr[m - 2]) * u;
            out3[1] = slp[m - 2] + (slp[m - 1] - slp[m - 2]) * u;
            out3[2] = mlv != null ? mlv[m - 2] + (mlv[m - 1] - mlv[m - 2]) * u : Double.NaN;
            return;
        }
        int s = Math.max(0, (int) (vpos / stride));
        double u = Math.max(0.0, Math.min(1.0, (vpos - s * stride) / stride));
        out3[0] = arr[s] + (arr[s + 1] - arr[s]) * u;
        out3[1] = slp[s] + (slp[s + 1] - slp[s]) * u;
        out3[2] = mlv != null ? mlv[s] + (mlv[s + 1] - mlv[s]) * u : Double.NaN;
    }

    private static double pieceEvalSideTrenchNode(Piece pc, int s, boolean left, double[] arr, double[] mlv, double[] wwArr, double[] sideArr, int n, int stride) {
        double v = sideArr[s];
        if (!Double.isNaN(v)) return v;
        double res = 0.0;
        double surf = mlv[s];
        if (Double.isFinite(surf) && surf > SEA + 1.5 && surf - arr[s] > -0.5 && surf - arr[s] <= 14.0) {
            int idx = Math.min(n - 1, s * stride);
            int idxLo = Math.max(0, idx - 2);
            int idxHi = Math.min(n - 1, idx + 2);
            double tx = pc.pl.xs[idxHi] - pc.pl.xs[idxLo];
            double tz = pc.pl.zs[idxHi] - pc.pl.zs[idxLo];
            if (tx * tx + tz * tz < 1e-12) {
                tx = pc.p2x - pc.p0x;
                tz = pc.p2z - pc.p0z;
            }
            double tLen = HydroState.hypotFast(tx, tz);
            if (tLen >= 1e-6) {
                double nx = left ? (-tz / tLen) : (tz / tLen);
                double nz = left ? (tx / tLen) : (-tx / tLen);
                res = RiverCarver.enclosedTrenchSideExtra2D(pc.pl, pc.pl.xs[idx], pc.pl.zs[idx], nx, nz, wwArr[s], surf);
            }
        }
        sideArr[s] = res;
        return res;
    }

    /** Wave 5: 沿河段按 CROSS_STRIDE 逐槽懒缓存左右独立 2D 360° 封闭断层深槽外扩半宽（left=true 对应 side>=0，left=false 对应 side<0）。 */
    static double pieceTrenchWallExtraAt(Piece pc, State st, int bi, double bu, boolean left) {
        double[] arr = pc.crossMinH;
        double[] mlv = pc.monoLv;
        double[] wwArr = pc.crossWetW;
        if (arr == null || mlv == null || wwArr == null) return 0.0;
        int n = pc.pl.xs.length;
        int stride = pc.crossStride;
        int m = arr.length;
        double[] sideArr = left ? pc.trenchExtraL : pc.trenchExtraR;
        if (sideArr == null) {
            synchronized (pc) {
                sideArr = left ? pc.trenchExtraL : pc.trenchExtraR;
                if (sideArr == null) {
                    sideArr = new double[m];
                    java.util.Arrays.fill(sideArr, Double.NaN);
                    if (left) pc.trenchExtraL = sideArr;
                    else pc.trenchExtraR = sideArr;
                }
            }
        }
        if (m <= 1) return pieceEvalSideTrenchNode(pc, 0, left, arr, mlv, wwArr, sideArr, n, stride);
        double vpos = bi + bu;
        int lastBase = (m - 2) * stride;
        if (vpos >= lastBase) {
            double denom = Math.max(1.0, (n - 1) - lastBase);
            double u = Math.max(0.0, Math.min(1.0, (vpos - lastBase) / denom));
            double e0 = pieceEvalSideTrenchNode(pc, m - 2, left, arr, mlv, wwArr, sideArr, n, stride);
            double e1 = pieceEvalSideTrenchNode(pc, m - 1, left, arr, mlv, wwArr, sideArr, n, stride);
            return e0 + (e1 - e0) * u;
        }
        int s = Math.max(0, (int) (vpos / stride));
        double u = Math.max(0.0, Math.min(1.0, (vpos - s * stride) / stride));
        double e0 = pieceEvalSideTrenchNode(pc, s, left, arr, mlv, wwArr, sideArr, n, stride);
        double e1 = pieceEvalSideTrenchNode(pc, s + 1, left, arr, mlv, wwArr, sideArr, n, stride);
        return e0 + (e1 - e0) * u;
    }

}
