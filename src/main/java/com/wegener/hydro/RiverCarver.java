package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.ElevationCap;
import com.wegener.util.HashKeys;
import static com.wegener.hydro.MacroHydro.*;

/**
 * Column elevation carving (finalHeight, finalHeightProbe), river/fjord/braid/canyon profiles,
 * water levels, delta branching, enclosed trench probes, and channelGeom/channelGeomInto queries.
 */
final class RiverCarver {
    private RiverCarver() {}

    // ===== 公开查询 =====

    /** 最终地形高程（密度函数/灌水用）：height₁ 与河谷剖面/湖床的最小值。 */
    public static double finalHeight(double x, double z) {
        return finalHeight(HydroState.state(), x, z);
    }

    static double finalHeight(State st, double x, double z) {
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        HydroState.CMemo m = HydroState.cmemo(st);
        int slot = HydroState.slot128(qx, qz);
        if (m.fhOk[slot] && m.fhQx[slot] == qx && m.fhQz[slot] == qz) return m.fhV[slot];
        long lbx = qx >> 2, lbz = qz >> 2;
        double r;
        if ((qx & 3L) == 0L && (qz & 3L) == 0L && lbx == (int) lbx && lbz == (int) lbz) {
            int bx = (int) lbx, bz = (int) lbz;
            double cached = st.hcolsInt.get(bx, bz);
            if (!Double.isNaN(cached)) {
                r = cached;
            } else {
                r = finalHeightUncached(st, bx, bz);
                st.hcolsInt.put(bx, bz, r);
            }
        } else {
            long k = com.wegener.util.HashKeys.of(qx, qz);   // 0065 0.25 格网统一取样列缓存
            double[] cached = st.hcolsFrac.get(k);
            if (cached != null) {
                r = cached[0];
            } else {
                r = finalHeightUncached(st, qx * 0.25, qz * 0.25);
                if (st.hcolsFrac.size() > HydroState.HCOL_FRAC_CACHE_MAX) st.hcolsFrac.clear();
                st.hcolsFrac.put(k, new double[]{r});
            }
        }
        m.fhQx[slot] = qx; m.fhQz[slot] = qz; m.fhV[slot] = r; m.fhOk[slot] = true;
        return r;
    }

    /** 只读高程探针：命中已缓存列时直接返回，未命中时不向 ChunkDoubleCache / hcolsFrac 写入（防离散探针分配 2KB 块缓存）。 */
    public static double finalHeightProbe(double x, double z) {
        State st = HydroState.state();
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        HydroState.CMemo m = HydroState.cmemo(st);
        int slot = HydroState.slot128(qx, qz);
        if (m.fhOk[slot] && m.fhQx[slot] == qx && m.fhQz[slot] == qz) return m.fhV[slot];
        long lbx = qx >> 2, lbz = qz >> 2;
        double r;
        if ((qx & 3L) == 0L && (qz & 3L) == 0L && lbx == (int) lbx && lbz == (int) lbz) {
            int bx = (int) lbx, bz = (int) lbz;
            double cached = st.hcolsInt.getIfPresent(bx, bz);
            r = !Double.isNaN(cached) ? cached : finalHeightUncached(st, bx, bz);
        } else {
            long k = HashKeys.of(qx, qz);
            double[] cached = st.hcolsFrac.get(k);
            r = cached != null ? cached[0] : finalHeightUncached(st, qx * 0.25, qz * 0.25);
        }
        m.fhQx[slot] = qx; m.fhQz[slot] = qz; m.fhV[slot] = r; m.fhOk[slot] = true;
        return r;
    }

    static double finalHeightUncached(double x, double z) {
        return finalHeightUncached(HydroState.state(), x, z);
    }

    static double finalHeightUncached(State st, double x, double z) {
        double h1 = HydroState.preHydroHeight(x, z);
        Channel ch = ChannelNetwork.channelAt(st, x, z, h1);
        double h;
        double[] cq = HydroState.CARVE_Q.get();   // 0105 刻槽列坐标（Channel 对象跨列共用，不能存坐标）
        cq[0] = x; cq[1] = z;
        if (ch == null) {
            h = h1;
        } else if (ch.second == null) {
            h = carve(st, ch, h1);
        } else {
            int m = 0;
            for (Channel c = ch; c != null; c = c.second) m++;
            Channel[] cs = new Channel[m];
            double[] hc = new double[m];
            m = 0;
            for (Channel c = ch; c != null; c = c.second) {
                cs[m] = c;
                hc[m] = carve(st, c, h1);
                m++;
            }
            h = Double.POSITIVE_INFINITY;
            for (int j = 0; j < m; j++) {
                Channel o = cs[j];
                double ho0 = hc[j];
                double ho = ho0;
                double ow = Math.max(1.0, o.width);
                boolean oDry = o.wash || effWetWidth(o) <= 0.0;
                for (int i = 0; i < m; i++) {
                    if (i == j) continue;
                    Channel hi = cs[i];
                    if (hi.wash || effWetWidth(hi) <= 0.0) continue;
                    double hHi = hc[i];
                    double drop = hi.level - o.level;
                    double steepHi = HydroState.sstep01((hi.segSlope - 0.06) / 0.24);
                    double effDrop = Math.max(drop, (hHi - ho0) * o.behindWeight * steepHi);
                    if (oDry) {
                        effDrop = Math.max(effDrop, (hi.level + 0.35) - ho0);
                    }
                    boolean slackRimLift = hHi > h1 && (oDry || ho0 >= h1 - 3.0);
                    double effDropUse = slackRimLift ? Math.max(effDrop, hHi - ho0) : effDrop;
                    if (slackRimLift && ho0 < hHi && (oDry || o.dist > ow)) {
                        double hiWEmb = Math.max(Math.max(1.0, hi.width), hi.slackMaxW);
                        double carveYield = oDry ? 1.0 : (1.0 - HydroState.sstep01((h1 - ho0 - 0.5) / 2.5));
                        double embKeep = hi.endFade * carveYield;
                        if (!oDry) {
                            double outSlopeW = HydroState.sstep01((hi.dist - hiWEmb - 4.5) / 6.0);
                            double oFadeSpan = 4.0 + (Math.max(4.0, Math.min(24.0, (hHi - ho0) * 2.5)) - 4.0) * outSlopeW;
                            embKeep *= HydroState.sstep01((o.dist - ow) / oFadeSpan);
                        }
                        double embLift = hHi - h1;
                        double fillSpan = 0.5 + 3.0 * HydroState.sstep01((hi.dist - hiWEmb - 4.5) / 10.0);
                        double embTarget = (ho0 < h1)
                            ? (ho0 + (h1 - ho0) * HydroState.rampC1(embLift / fillSpan) + embLift)
                            : hHi;
                        double embCand = ho0 + (embTarget - ho0) * embKeep;
                        if (embCand > ho) ho = embCand;
                    }
                    if (ho0 < hHi && (oDry || o.dist > ow) && effDropUse > 0.10) {
                        double hiW = Math.max(Math.max(1.0, hi.width), hi.slackMaxW);
                        double bankRef = Math.min(hHi, hi.level + 0.65 + 0.80 * hi.slopeInc + 1.85 * steepHi);
                        // Wave 4E (Branch 3) + Wave 4F (Branch 2): 背山侧 farCliffW 保留悬谷山崖，
                        // 临谷侧消除水边凸唇并由基岩分水岭连续斜坡 spurW 取代 3.5 格薄水渠墙（全部以平滑 C1 门控，杜绝硬阈值跳崖）
                        double farCliffW = 0.0;
                        double sepVal = 0.0;
                        if (!oDry && drop > 1.5 && o.dist > ow + 0.5) {
                            double hiRx = (hi.smX != 0.0 || hi.smZ != 0.0) ? hi.smX : hi.cpx;
                            double hiRz = (hi.smX != 0.0 || hi.smZ != 0.0) ? hi.smZ : hi.cpz;
                            double oRx = (o.smX != 0.0 || o.smZ != 0.0) ? o.smX : o.cpx;
                            double oRz = (o.smX != 0.0 || o.smZ != 0.0) ? o.smZ : o.cpz;
                            double ohx = hiRx - oRx, ohz = hiRz - oRz;
                            double sep = HydroState.hypotFast(ohx, ohz);
                            sepVal = sep;
                            double inciseFarGate = HydroState.sstep01((h1 - hi.level - 1.0) / 3.5);
                            if (inciseFarGate > 1e-4 && drop > 2.0 && o.dist > ow + 1.0 && sep > hiW + ow) {
                                double sFar = ((x - hiRx) * ohx + (z - hiRz) * ohz) / sep;
                                double sideW = HydroState.sstep01((sFar + 0.5 * hiW) / Math.max(4.0, hiW));
                                double noTrenchW = HydroState.sstep01((sep + hi.valleyW - o.valleyW + 12.0) / 24.0);
                                double dropGate = HydroState.sstep01((drop - 2.0) / 4.0);
                                double oClear = HydroState.sstep01((o.dist - ow - 1.0) / 5.0);
                                farCliffW = inciseFarGate * sideW * noTrenchW * dropGate * oClear;
                            }
                        }
                        double refBase = bankRef + (hHi - bankRef) * (1.0 - HydroState.sstep01((hi.dist - hiW) / 6.0));
                        // Wave 4F (Branch 2): 临谷悬空水缘去凸唇（贴齐水位 hi.level + 0.55，河槽内 hHi <= lv 自动不受影响；对下游起点后方倒灌段 o.behindWeight 退让以护住瀑布嵌崖山壁）
                        if (!oDry && drop > 1.5 && o.dist > ow + 1.0 && farCliffW < 0.999) {
                            double hangW = (1.0 - farCliffW) * (1.0 - o.behindWeight) * HydroState.sstep01((drop - 1.5) / 3.5)
                                * HydroState.sstep01((Math.max(0.0, hHi - ho0) - 2.5) / 4.0);
                            double flatRef = Math.min(hHi, hi.level + 0.55);
                            if (flatRef < refBase) {
                                refBase = refBase + (flatRef - refBase) * hangW;
                            }
                        }
                        double behindHoldW = o.behindWeight * HydroState.sstep01((o.dist - ow - 4.0) / 12.0);
                        double ref = refBase + (hHi - refBase) * Math.max(farCliffW, behindHoldW);
                        if (ref > ho0) {
                            double hDiff = ref - ho0;
                            double release = 1.0 - HydroState.rampC1((hDiff - 1.5) / 9.5);
                            double bpRel = o.behindWeight * HydroState.rampC1((o.dist - ow - 1.0) / 8.0)
                                * (1.0 - HydroState.sstep01((hDiff - 75.0) / 55.0));
                            double slackRimHold = slackRimLift
                                ? (1.0 - HydroState.sstep01((h1 - ho0) / 0.5))
                                : 0.0;
                            // 河槽内湿床护肩（hi.dist <= hiW + 1.5，随高差自适配展宽以守住坡度上限）+ 深切基岩分水岭山嘴连续斜坡
                            double availGap = sepVal > hiW + ow + 1.0 ? Math.max(4.0, sepVal - hiW - ow - 2.0) : 16.0;
                            double bedSpan = Math.max(3.5, Math.min(availGap, 3.5 + 0.45 * Math.max(0.0, hDiff - 4.0)));
                            double bedHold = (!oDry && o.dist > ow)
                                ? (1.0 - HydroState.sstep01((hi.dist - hiW - 1.5) / bedSpan))
                                : 0.0;
                            double spurW = 0.0;
                            double inciseGate = HydroState.sstep01((h1 - hi.level - 0.5) / 2.5);
                            if (!oDry && drop > 2.0 && o.dist > ow + 0.5 && inciseGate > 1e-4 && sepVal > hiW + ow + 1.0) {
                                double targetSpan = Math.max(8.0, Math.min(48.0, hDiff / 0.90));
                                double spurSpan = Math.max(4.0, Math.min(availGap, targetSpan));
                                double oClearSpur = HydroState.sstep01((o.dist - ow - 0.5) / Math.max(3.0, Math.min(14.0, 0.40 * availGap)));
                                spurW = inciseGate * HydroState.sstep01((drop - 2.0) / 3.0)
                                    * (1.0 - HydroState.rampC1((hi.dist - hiW - 1.0) / spurSpan)) * oClearSpur;
                            }
                            double wEff = Math.max(Math.max(Math.max(Math.max(release + (1.0 - release) * bpRel, slackRimHold), bedHold), spurW), farCliffW);
                            if (wEff > 1e-4) {
                                double rampNorm = Math.min(24.0, Math.max(8.0, 4.0 + effDropUse * 1.8));
                                double rampBp = Math.min(180.0, Math.max(8.0, 4.0 + Math.max(effDropUse, hDiff) * 1.65));
                                double ramp = rampNorm + (rampBp - rampNorm) * HydroState.sstep01(bpRel / 0.05);
                                double hiRemain = Math.max(0.0, hi.valleyW * (1.0 - hi.norm));
                                double normFade = HydroState.rampC1(hiRemain / Math.max(12.0, hDiff * wEff * 1.65));
                                double lateralW = Math.max(Math.max(1.0 - HydroState.rampC1((hi.dist - hiW - 2.0) / ramp), spurW), farCliffW);
                                double wKeep = hi.endFade * HydroState.sstep01((effDropUse - 0.10) / 0.30)
                                    * lateralW * normFade * wEff;
                                if (!oDry) {
                                    double oSpan = 2.0 + 2.0 * HydroState.sstep01((hi.dist - hiW - 1.5) / 3.0);
                                    wKeep *= HydroState.sstep01((o.dist - ow) / oSpan);
                                }
                                double cand = ho0 + hDiff * wKeep;
                                if (cand > ho) ho = cand;
                            }
                        }
                    }
                }
                if (ho < h) h = ho;
            }
        }
        // 统一湖域场（MacroLakes + InlandBasins 高溢流湖）：先以连续 Lipschitz 分水岭护顶约束低河谷侧削，再刻湖床收口
        int lcx = HydroState.cellX(x), lcz = HydroState.cellZ(z);
        MacroLakes.WetLake[] lakeBoxes = MacroLakes.wetBoxesAt(st, lcx, lcz);
        InlandBasins.InlandBasinState[] inlandLakes = InlandBasins.wetInlandBasinsNear(st, lcx, lcz);
        if (lakeBoxes.length > 0 || inlandLakes.length > 0) {
            if (ch != null && h < h1) {
                h = MacroLakes.protectLakeDivideFromLowRiver(st, x, z, h1, h, ch, lakeBoxes, inlandLakes);
            }
            if (lakeBoxes.length > 0) {
                h = MacroLakes.applyShoreBed(x, z, h, ch);
            }
        }
        return h;
    }

    static final double[] TRENCH_PROBE_OFFS = {14.0, 26.0, 38.0, 52.0, 66.0, 82.0, 98.0, 116.0};

    static final double TRENCH_MAX_EXTRA = 122.0;

    static double probeOneSideWall(double cx, double cz, double nx, double nz, double ww, double thr, double extraStep) {
        double dPrev = ww;
        double hPrev = HydroState.preHydroHeight(cx + nx * dPrev, cz + nz * dPrev);
        if (hPrev >= thr) return dPrev;
        for (int k = 0; k < TRENCH_PROBE_OFFS.length; k++) {
            double d = ww + TRENCH_PROBE_OFFS[k];
            double h = HydroState.preHydroHeight(cx + nx * d, cz + nz * d);
            if (h >= thr) {
                double frac = Math.max(0.0, Math.min(1.0, (thr - hPrev) / Math.max(1e-6, h - hPrev)));
                return dPrev + (d - dPrev) * frac;
            }
            dPrev = d;
            hPrev = h;
        }
        if (extraStep > TRENCH_PROBE_OFFS[TRENCH_PROBE_OFFS.length - 1]) {
            double d = ww + extraStep;
            double h = HydroState.preHydroHeight(cx + nx * d, cz + nz * d);
            if (h >= thr) {
                double frac = Math.max(0.0, Math.min(1.0, (thr - hPrev) / Math.max(1e-6, h - hPrev)));
                return dPrev + (d - dPrev) * frac;
            }
        }
        return -1.0;
    }

    static final int TRENCH_BFS_R = 14;

    static final double TRENCH_BFS_STEP = 8.0;

    static final int[] BFS_DX = {1, -1, 0, 0, 1, 1, -1, -1};

    static final int[] BFS_DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    /**
     * Wave 5: 侧向 2D 360° 8 连通 BFS 封闭断层深槽判定（先走快速 1D 法向预筛，再在 ±112 格、步长 8 格网格上验证无 360° 鞍部/半地堑泄漏）。
     * 仅在所有低洼格（preHydroHeight < surf + 0.5 且 distToPiece > ww + 1.5）被天然山壁与本河主槽完全围闭时返回该侧外扩半宽，否则 0。
     */
    static double enclosedTrenchSideExtra2D(Poly pl, double cpx, double cpz, double nx, double nz, double ww, double surf) {
        double thr = surf + 0.5;
        double w1d = probeOneSideWall(cpx, cpz, nx, nz, ww, thr, 0.0);
        if (w1d <= ww + 1e-6) return 0.0;

        final int R = TRENCH_BFS_R;
        final int W = 2 * R + 1;
        final double STEP = TRENCH_BFS_STEP;
        double sx = cpx + nx * (ww + 4.0);
        double sz = cpz + nz * (ww + 4.0);
        int si = R + (int) Math.round((sx - cpx) / STEP);
        int sj = R + (int) Math.round((sz - cpz) / STEP);
        if (si <= 0 || si >= W - 1 || sj <= 0 || sj >= W - 1) return 0.0;
        double baseX = sx - (si - R) * STEP;
        double baseZ = sz - (sj - R) * STEP;

        double[] tmp = new double[2];
        MeanderEngine.closestOnPoly(pl, sx, sz, tmp);
        double dStart = Math.sqrt(tmp[0]);
        double chanWall = ww + 1.5;
        double maxDistLim = ww + 108.0;
        if (dStart <= chanWall || dStart > maxDistLim) return 0.0;
        double hStart = HydroState.preHydroHeight(sx, sz);
        if (hStart >= thr) return 0.0;

        int nCells = W * W;
        boolean[] vis = new boolean[nCells];
        int[] queue = new int[nCells];
        double[] qD = new double[nCells];
        double[] qH = new double[nCells];
        int qHead = 0, qTail = 0;
        int startIdx = sj * W + si;
        vis[startIdx] = true;
        queue[qTail] = startIdx;
        qD[qTail] = dStart;
        qH[qTail] = hStart;
        qTail++;

        double maxReach = Math.max(dStart, w1d);
        boolean checkMid = ww <= 5.0;

        while (qHead < qTail) {
            int cur = queue[qHead];
            double dCur = qD[qHead];
            double hCur = qH[qHead];
            qHead++;
            int ci = cur % W;
            int cj = cur / W;
            double gx = baseX + (ci - R) * STEP;
            double gz = baseZ + (cj - R) * STEP;
            if (dCur > maxReach) maxReach = dCur;

            for (int dir = 0; dir < 8; dir++) {
                int ni = ci + BFS_DX[dir];
                int nj = cj + BFS_DZ[dir];
                if (ni < 0 || ni >= W || nj < 0 || nj >= W) return 0.0;
                int nIdx = nj * W + ni;
                if (vis[nIdx]) continue;
                double ngx = baseX + (ni - R) * STEP;
                double ngz = baseZ + (nj - R) * STEP;
                if (checkMid && dCur < ww + 14.0) {
                    MeanderEngine.closestOnPoly(pl, 0.5 * (gx + ngx), 0.5 * (gz + ngz), tmp);
                    if (Math.sqrt(tmp[0]) <= chanWall) continue;
                }
                MeanderEngine.closestOnPoly(pl, ngx, ngz, tmp);
                double dNb = Math.sqrt(tmp[0]);
                if (dNb <= chanWall) {
                    vis[nIdx] = true;
                    continue;
                }
                double hNb = HydroState.preHydroHeight(ngx, ngz);
                if (hNb >= thr) {
                    vis[nIdx] = true;
                    if (dNb > dCur) {
                        double frac = Math.max(0.0, Math.min(1.0, (thr - hCur) / Math.max(1e-6, hNb - hCur)));
                        double dCross = dCur + (dNb - dCur) * frac;
                        if (dCross > maxReach) maxReach = dCross;
                    }
                    continue;
                }
                if (ni == 0 || ni == W - 1 || nj == 0 || nj == W - 1 || dNb > maxDistLim) {
                    return 0.0;
                }
                vis[nIdx] = true;
                queue[qTail] = nIdx;
                qD[qTail] = dNb;
                qH[qTail] = hNb;
                qTail++;
            }
        }
        return Math.min(TRENCH_MAX_EXTRA, Math.max(0.0, maxReach + 6.0 - ww));
    }

    /** 单条河段刻出的谷面：河槽（抛物线）/ 泛滥平原（平）/ 谷壁；谷外 = 原地形。 */
    static double carve(State st, Channel ch, double h1) {
        double f = ch.endFade;
        double carveFloor = WET_SEA;
        if (Double.isFinite(ch.level)) carveFloor = Math.min(carveFloor, ch.level);
        if (Double.isFinite(ch.vlevel)) carveFloor = Math.min(carveFloor, ch.vlevel);
        double seaSubFade = h1 < carveFloor ? HydroState.sstep01((h1 - (carveFloor - 3.0)) / 3.0) : 1.0;
        double[] cq = HydroState.CARVE_Q.get();
        double coneW = MacroTerrain.youngVolcanoMask(cq[0], cq[1]);
        if (coneW > 0.0) {
            double lvBase = Double.isFinite(ch.level) ? ch.level : SEA;
            double cutD = Math.max(0.0, h1 - lvBase);
            double effCut = Math.min(cutD, 90.0);
            double rampStart = Math.max(1.0, ch.width) + 10.0 + 0.25 * effCut;
            double rampSpan = Math.max(48.0, 1.35 * effCut);
            double outW = HydroState.sstep01((ch.dist - rampStart) / rampSpan);
            f *= (1.0 - coneW * outW);
        }
        double out = h1;
        if (f > 0) {
            double hIn = carveInner(st, ch, h1);
            if (ch.backRise > 0.0 && hIn < h1) {
                double lvRef = Double.isNaN(ch.vlevel) ? ch.level : Math.min(ch.level, ch.vlevel);
                double ww = Math.max(1.0, ch.width);
                double uClose = 1.0 - HydroState.sstep01((ch.dist - ww - 24.0) / Math.max(48.0, 2.0 * ww));
                double uBed = Math.min(1.0, ch.dist / ww);
                double bedFactor = 1.0 - uBed * uBed;
                double hBackFar = lvRef - ch.depth - 2.0 + ch.backRise;
                double hBackNear = lvRef - ch.depth * bedFactor * bedFactor + ch.backRise;
                double hBack = hBackFar + (hBackNear - hBackFar) * uClose;
                double k = Math.min(12.0, ch.backRise);
                double tSm = k > 1e-9 ? Math.max(0.0, k - Math.abs(hIn - hBack)) / k : 0.0;
                hIn = Math.min(h1, Math.max(hIn, hBack) + tSm * tSm * k * 0.25);
            }
            // 对下切段保持原 3 格海床退场；对抬升段按高度自展退场带宽，禁止 62→59 硬截断把护堤劈成 14 格水下直崖
            double fUse = f;
            if (h1 < carveFloor) {
                if (hIn > h1) {
                    double liftSpan = Math.max(4.0, 0.85 * (hIn - h1));
                    fUse *= HydroState.sstep01((h1 - (carveFloor - liftSpan)) / liftSpan);
                } else {
                    fUse *= seaSubFade;
                }
            }
            out = fUse >= 1.0 ? hIn : h1 + (hIn - h1) * fUse;
        }
        return out;
    }

    /** 统一湿湖禁堤门控 ∈ [0, 1]：进入任意湿湖（MacroLakes 或 InlandBasins 高溢流/海下湖）严格为 0，岸外 C1 平滑恢复（无 16m wetS 阶跃）。 */
    private static double embankLakeFade(State st, double x, double z, double embLv) {
        double[] lkInfo = HydroState.cmemo(st).lkInfoOut;
        if (!MacroLakes.nearestWetLakeAt(st, x, z, 28.0, lkInfo)) return 1.0;
        double dLk = lkInfo[0], lkLv = lkInfo[1], wetS = lkInfo[2];
        if (dLk <= 0.5 || wetS >= 0.50) return 0.0;
        double distFade = HydroState.sstep01((dLk - 2.0) / 18.0);
        double sFade = 1.0 - HydroState.sstep01((wetS - 0.02) / 0.38);
        double lvFade = HydroState.sstep01((embLv - lkLv - 0.5) / 1.5);
        return distFade * sFade * lvFade;
    }

    static double carveInner(State st, Channel ch, double h1) {
        double fj = ch.fj;
        if (fj <= 0) return carveRiver(st, ch, h1, valleyHalfWidthRiver(ch, h1));
        if (fj >= 1) {
            double vf = valleyHalfWidthFjord(ch, h1);
            return ch.vdist >= vf && ch.dist >= vf ? h1 : carveFjord(st, ch, h1, vf);
        }
        double vw = valleyHalfWidth(ch, h1);
        double hf = ch.vdist >= vw && ch.dist >= vw ? h1 : carveFjord(st, ch, h1, vw);
        double hr = carveRiver(st, ch, h1, vw);
        return hr + (hf - hr) * fj;
    }

    /** C1 平滑斜坡倒角：dOut<=0 为 0 且导数为 0，dOut>=a 导数严格为 1（无过冲）。 */
    static double slopeFilletC1(double dOut, double a) {
        if (dOut <= 0.0) return 0.0;
        return dOut < a ? (0.5 * dOut * dOut / a) : (dOut - 0.5 * a);
    }

    /** C1 单调抬升饱和函数：L<=14 恒等，L>14 双曲平滑渐近至 18，导数严格 ∈ (0, 1]（绝不放大山坡梯度）。 */
    static double satEmbankLift(double lift) {
        if (lift <= 0.0) return 0.0;
        final double l0 = 14.0, rSat = 4.0;
        if (lift <= l0) return lift;
        double ex = lift - l0;
        return l0 + rSat * ex / (rSat + ex);
    }

    /** C1 二次平滑最大值：|a-b|>=k 时精确等于 max(a,b)，导数严格 ∈ [0, 1] 且和为 1。 */
    static double softMaxC1(double a, double b, double k) {
        if (k <= 1e-9) return Math.max(a, b);
        double h = Math.max(0.0, k - Math.abs(a - b)) / k;
        return Math.max(a, b) + 0.25 * k * h * h;
    }

    /** C1 平滑非负减法：drop<=0 返回 lift；drop>=lift+1 精确归零，导数 ∂/∂lift∈[0,1]、∂/∂drop∈[-1,0]。 */
    static double softSubC1(double lift, double drop) {
        if (drop <= 0.0) return lift;
        if (lift <= 0.0) return 0.0;
        double k = Math.min(1.0, drop);
        return softMaxC1(0.0, lift - drop, k);
    }

    /** C1 单调坡度 V 型河岸抬升曲线：d=0 处坡度 s0，d=6 处平滑升至 s1，全段导数严格 ∈ [s0, s1] 无过冲。 */
    static double bankVRise(double d, double s0, double s1) {
        if (d <= 0.0) return 0.0;
        return d <= 6.0 ? d * (s0 + (s1 - s0) * (d / 12.0)) : 3.0 * (s0 + s1) + (d - 6.0) * s1;
    }

    /** 普通河谷剖面。 */
    static double carveRiver(State st, Channel ch, double h1, double valleyW) {
        if (ch.vdist >= valleyW && ch.dist >= valleyW) return h1;
        double ww = Math.max(1.0, ch.width);
        double baseSea = Math.min(SEA, ch.level);
        double seaRamp = ch.subSeaBasin ? 1.0 : (ch.level < SEA - 0.5 ? 1.0 : HydroState.sstep01((ch.level - SEA - 0.5) / 2.5));
        double seaZero = ch.subSeaBasin ? 0.0 : (Math.abs(ch.level - SEA) <= 1e-4 ? 1.0 : 0.0);
        double steepSea = ch.subSeaBasin ? 1.0 : (ch.level < SEA - 0.5 ? 1.0 : HydroState.sstep01((ch.level - SEA - 1.5) / 6.0));
        double wallRamp = HydroState.sstep01((h1 - baseSea - 1.0) / 3.0);
        double sInc = ch.slopeInc * seaRamp;
        double steepRiv = Math.max(HydroState.sstep01((ch.segSlope - 0.08) / 0.24), ch.fallSteep) * wallRamp * steepSea;
        double fallFaceW = ch.wash ? 0.0 : HydroState.sstep01((ch.fallSteep - 0.30) / 0.30) * HydroState.sstep01((ch.fallSlope - 0.18) / 0.72);
        double fallNearW = fallFaceW * (1.0 - HydroState.sstep01((Math.max(0.0, ch.dist - ww) - 10.0) / 14.0));
        double fallLipExtra = fallNearW * Math.min(1.10, 0.35 * ch.fallSlope);
        double qScale = HydroState.sstep01((ch.depth - 1.8) / 4.0);
        double cutBankRise = (0.58 + 1.32 * qScale) * (0.88 + 0.12 * ch.relief);
        double fpRiseBase = Math.max(0.45 * seaRamp, cutBankRise * (0.45 + 0.55 * seaRamp)) + 0.22 * sInc;
        double fpRise = fpRiseBase + 0.35 * steepRiv;
        double sh = ch.shoal(st) * (1.0 - ch.bedMorph);
        if (!Double.isNaN(ch.vlevel) && ch.vlevel > ch.level + 1.5) {
            sh *= 1.0 - HydroState.sstep01((ch.vlevel - ch.level - 1.5) / 2.5);
        }
        sh *= (1.0 - 0.55 * sInc) * (1.0 - steepRiv);
        double base = ch.vlevel + fpRise;
        // 凸岸点坝侧始终齐平水面 (+0)，凹岸冲刷侧随水深/流量 qScale 平滑抬升；仅在 d=ww 保留 <=0.16*sInc*(1-sh) 防溢余量
        double bankLow = ch.level - 0.55 * seaZero
            + (0.04 + 0.10 * (1.0 - sh) * (0.4 + 0.6 * qScale) + 0.16 * sInc * (1.0 - sh)) * seaRamp
            + 0.18 * steepRiv * (1.0 - sh) + fallLipExtra;
        double edge = Math.max(bankLow, ch.level + fpRise * (1.0 - 0.80 * sh) + fallLipExtra);
        double bankW = (2.8 + 1.0 * qScale + 1.2 * sInc) * (1.0 + 1.8 * sh);
        double embLv = Double.isFinite(ch.embankLevel) ? ch.embankLevel : ch.level;
        double lvFade = HydroState.sstep01((embLv - (SEA + 0.5)) / 0.5);
        double fallFade = 1.0 - HydroState.sstep01((ch.fallSteep - 0.25) / 0.35);
        double backDrop = ch.backDist > 0.0 ? 0.60 * slopeFilletC1(ch.backDist, 4.0) : 0.0;
        if (ch.dist <= ww) {
            double t = ch.dist / ww;
            double bed = com.wegener.erosion.Drainage.carveBed(ch.dist, ww, ch.level, ch.depth, sh);
            if (ch.islEnv > 0.0 && !ch.wash && ch.bedMorph < 0.5) {
                double eIsl = ch.islEnv;
                double wIsl = ch.islHalfW;
                double yc = ch.islOffset;
                double y = Math.max(-ww, Math.min(ww, ch.islSignedY));
                double yR = yc - wIsl;
                double yL = yc + wIsl;
                double wNeg = Math.max(2.0, yR + ww);
                double wPos = Math.max(2.0, ww - yL);
                double cNeg = 0.5 * (-ww + yR);
                double cPos = 0.5 * (yL + ww);
                double wMain = Math.max(wNeg, wPos);
                double wSide = Math.min(wNeg, wPos);
                double gamma2 = 1.0 - 0.25 * eIsl;
                double w0Tot = 2.0 * Math.max(1.0, ch.islWBase);
                double dMean0 = Math.max(0.5, ch.islDMean0);
                double dMainMean = dMean0 * Math.pow(w0Tot / Math.max(1.0, wMain + wSide * Math.pow(gamma2, 5.0 / 3.0)), 0.6);
                double dSideMean = gamma2 * dMainMean;
                double depthMain = Discharge.thalwegDepth(dMainMean);
                double depthSide = Discharge.thalwegDepth(dSideMean);
                double depthNeg = yc >= 0.0 ? depthMain : depthSide;
                double depthPos = yc >= 0.0 ? depthSide : depthMain;
                double bedChute;
                if (y < yR) {
                    bedChute = com.wegener.erosion.Drainage.carveBed(Math.abs(y - cNeg), 0.5 * wNeg, ch.level, depthNeg, y < cNeg ? sh : 0.65);
                } else if (y > yL) {
                    bedChute = com.wegener.erosion.Drainage.carveBed(Math.abs(y - cPos), 0.5 * wPos, ch.level, depthPos, y > cPos ? sh : 0.65);
                } else {
                    bedChute = ch.level - 1.0;
                }
                double subBarW = HydroState.sstep01(eIsl / 0.14);
                double bedWater = bed + (bedChute - bed) * subBarW;
                double yRel = Math.abs(y - yc);
                double emergE = HydroState.sstep01((eIsl - 0.14) / 0.56);
                double crestH = ch.islCrestMax * emergE;
                double skirtW = Math.min(2.8, 0.35 * wSide);
                if (yRel <= wIsl) {
                    double r = yRel / Math.max(0.5, wIsl);
                    double dome = 1.0 - r * r;
                    double micro = 0.0;
                    if (emergE > 1e-4) {
                        double[] cqIsl = HydroState.CARVE_Q.get();
                        double mAmp = Math.min(0.22, 0.35 * crestH);
                        micro = mAmp * com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0x151A0L, cqIsl[0], cqIsl[1], 14.0, 2, 0.5) * dome * emergE;
                    }
                    double hEdge = bed + (ch.level - bed) * subBarW;
                    bed = hEdge + (crestH + micro) * dome;
                } else if (yRel < wIsl + skirtW) {
                    double dShore = yRel - wIsl;
                    double uSk = dShore / Math.max(0.5, skirtW);
                    double hEdge = bed + (ch.level - bed) * subBarW;
                    double drop = Math.max(0.0, hEdge - bedWater);
                    double sStart = 2.0 * crestH / Math.max(1.5, wIsl);
                    double m0 = Math.min(2.5 * drop, sStart * skirtW);
                    double u2 = uSk * uSk, u3 = u2 * uSk;
                    bed = hEdge - drop * (3.0 * u2 - 2.0 * u3) - m0 * (u3 - 2.0 * u2 + uSk);
                } else {
                    bed = bedWater;
                }
            }
            double br = ch.bedMorph < 1.0 ? braid(st, ch, ww) * (1.0 - ch.bedMorph) : 0.0;
            if (br > 0) {
                // Wave 4D：流线型纺锤辫状心滩（L:W ≈ 4:1，沿水流切向 5 点方向平均消除原 16m 各向同性圆包）
                // + 平滩洪水位约束（顶高 <= bankLow，绝不高于两岸）+ 深泓/贴岸双侧平滑入水（C1 根除 d=w 断崖）
                double shallow0 = ch.level - Math.max(0.85, 0.55 * ch.depth * (1.0 - t * t));
                double bankBlend = 1.0 - HydroState.sstep01((t - 0.82) / 0.18);
                double shallow = bed + (shallow0 - bed) * bankBlend;
                double[] cq = HydroState.CARVE_Q.get();
                double btx = ch.tx, btz = ch.tz;
                double n0 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0], cq[1], 16.0, 2, 0.5);
                double nP1 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] + 9.0 * btx, cq[1] + 9.0 * btz, 16.0, 2, 0.5);
                double nM1 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] - 9.0 * btx, cq[1] - 9.0 * btz, 16.0, 2, 0.5);
                double nP2 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] + 18.0 * btx, cq[1] + 18.0 * btz, 16.0, 2, 0.5);
                double nM2 = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xB2A1DL, cq[0] - 18.0 * btx, cq[1] - 18.0 * btz, 16.0, 2, 0.5);
                double n = (0.28 * n0 + 0.24 * (nP1 + nM1) + 0.12 * (nP2 + nM2)) * 1.65;
                double outerTaper = 1.0 - HydroState.sstep01((t - 0.66) / 0.30);
                double bar = HydroState.sstep01((n - 0.08) / 0.34) * outerTaper;
                double barCrest = Math.min(Math.max(ch.level + 0.25, edge - 0.15), ch.level + 0.55);
                bed += (shallow - bed) * br + br * bar * Math.max(0.0, barCrest - shallow);
            }
            double bedCap = (ch.islEnv > 0.0 && bed > ch.level)
                ? Math.max(h1, ch.level + 1.35 * HydroState.sstep01((bed - ch.level) / 0.35))
                : h1;
            double bedOut = Math.min(bedCap, bed);
            if (!ch.wash && ch.bedMorph < 0.5 && lvFade > 1e-4 && fallFade > 1e-4 && !ch.subSeaBasin && bed > bedOut) {
                double[] cqLev = HydroState.CARVE_Q.get();
                double lakeFade = embankLakeFade(st, cqLev[0], cqLev[1], embLv);
                if (lakeFade > 1e-4) {
                    double bedMorphFade = 1.0 - HydroState.sstep01((ch.bedMorph - 0.25) / 0.25);
                    double rw = Math.max(ww, ch.slackMaxW);
                    double wSlack = HydroState.sstep01((Math.max(0.0, rw - ww) - 1.5) / 3.5);
                    double wBed = fallFade * lvFade * lakeFade * bedMorphFade * (1.0 - wSlack);
                    if (wBed > 1e-4) {
                        double bedTarget = com.wegener.erosion.Drainage.carveBed(ch.dist, ww, embLv, ch.depth, sh);
                        double bedLift = softSubC1(satEmbankLift(bedTarget - bedOut), backDrop);
                        if (bedLift > 0.0) {
                            bedOut = bedOut + bedLift * wBed;
                        }
                    }
                }
            }
            return bedOut;
        }
        double normalH;
        if (ch.dist <= ww + bankW) {
            double u = (ch.dist - ww) / bankW;
            double washBank = Math.min(h1, ch.level - 1 + (edge - ch.level + 1) * u);
            if (ch.wash || ch.bedMorph >= 1.0) {
                normalH = washBank;
            } else {
                double rivBank = Math.min(h1, bankLow + (edge - bankLow) * HydroState.sstep01(u));
                normalH = ch.bedMorph > 0.0 ? rivBank + (washBank - rivBank) * ch.bedMorph : rivBank;
            }
        } else {
            // 0080n：谷底 = 整条蜿蜒带 + 河槽/岸/泛滥平原，按到平滑中线的距离量；河在平坦谷底里蜿蜒，谷坡不跟着每个弯走
            //（原先整条谷都按到蜿蜒河道的距离刻，宽谷里距离场处处折角 → 谷壁成放射状细纹）
            double cut = Math.max(0, h1 - base);
            double rawFpW = floorHalfWidth(ch);
            double inciseW = HydroState.sstep01((cut - 2.2) / 7.0) * (1.0 - ch.fj) * wallRamp;
            double deepCutW = HydroState.sstep01((cut - 10.0) / 18.0);
            double beltShrink = 0.55 + 0.30 * deepCutW;
            double tightFpW = Math.min(rawFpW, ch.belt * (1.0 - beltShrink * inciseW) + Math.max(1.0, ww) + bankW + (1.0 - 0.70 * inciseW) * FP_W * (ch.vwidth > 0 ? ch.vwidth : ww));
            double fpW = clampFloorHalfWidth(rawFpW + (tightFpW - rawFpW) * inciseW, valleyW, cut);
            if (ch.headPin < 1.0) {
                double springFpW = Math.max(1.0, ww) + bankW + 4.0;
                if (fpW > springFpW) {
                    fpW = springFpW + (fpW - springFpW) * ch.headPin;
                }
            }
            double fallGorgeW = ch.wash ? 0.0 : HydroState.sstep01((ch.fallSteep - 0.15) / 0.35) * wallRamp * (1.0 - ch.bedMorph);
            if (fallGorgeW > 1e-4) {
                double gorgeFpW = Math.min(fpW, Math.max(1.0, ww) + bankW + 2.5);
                fpW = clampFloorHalfWidth(fpW + (gorgeFpW - fpW) * fallGorgeW, valleyW, cut);
            }
            double bw = (BEACH_W + BEACH_WQ * ww) * sh;
            double dOut = ch.dist - ww - bankW;
            double wideFpW = HydroState.sstep01((fpW - 36.0) / 48.0);
            double shallowCutW = 1.0 - HydroState.sstep01((cut - 4.0) / 8.0);
            double crownFrac = cut > 0.0 ? 0.55 * (1.0 - ch.fj) * wideFpW * shallowCutW : 0.0;
            double fpTop = base + cut * crownFrac;
            double remCut = Math.max(0.0, h1 - fpTop);
            double valH;
            if (cut <= 0.0) {
                valH = base;
            } else if (ch.vdist <= fpW) {
                if (crownFrac <= 1e-5) {
                    valH = base;
                } else {
                    double innerFlat = Math.min(fpW * 0.35, Math.max(ww + bankW + 16.0, 24.0));
                    double uFp = fpW > innerFlat + 1e-4 ? HydroState.sstep01((ch.vdist - innerFlat) / (fpW - innerFlat)) : 0.0;
                    valH = base + (fpTop - base) * uFp;
                }
            } else {
                double vt = Math.min(1, (ch.vdist - fpW) / Math.max(1e-6, valleyW - fpW));
                double k = canyon(ch, cut);
                double smooth = remCut * vt * vt * (3 - 2 * vt);                 // 普通谷坡：S 形（C1 衔接 fpTop）
                double steep = remCut * (0.55 * vt + 0.45 * HydroState.sstep01(vt));        // 深切：下凹麓坡接陡腰与圆滑肩部，杜绝单调匀坡
                // 干旱沉积岩峡谷台阶（科罗拉多/大峡谷型水平岩层）：读取 Geology 共享非等距沉积/碳酸盐地层序列，
                // 仅在未强烈造山褶皱且非火山/严寒区生效，保证与恶地/桌山岩层及崖壁材质同源对齐
                double kt = ch.arid * HydroState.sstep01((cut - 10.0) / 14.0);
                if (kt > 0.0) {
                    double[] cq = HydroState.CARVE_Q.get();
                    double[] gl = com.wegener.terrain.Relief.geology(cq[0], cq[1]);
                    double[] g = com.wegener.terrain.Geology.at(cq[0], cq[1]);
                    double strataW = com.wegener.terrain.Geology.strataWeightFrom(
                        g[com.wegener.terrain.Geology.SED], g[com.wegener.terrain.Geology.CARBONATE],
                        g[com.wegener.terrain.Geology.FOLDBELT], g[com.wegener.terrain.Geology.VOLC], gl[0]);
                    double wTerr = kt * strataW * HydroState.sstep01((gl[5] - 1.0) / 5.0) * 0.85;
                    if (wTerr > 1e-3) {
                        double delta = com.wegener.terrain.Geology.strataBenchDelta(cq[0], cq[1], fpTop + steep);
                        double slopeTaper = HydroState.sstep01(vt / 0.12) * (1.0 - HydroState.sstep01((vt - 0.85) / 0.15));
                        double terr = Math.max(0.0, Math.min(remCut, steep + delta * slopeTaper));
                        steep = steep + (terr - steep) * wTerr;
                    }
                }
                valH = fpTop + smooth + (steep - smooth) * k;
            }
            double diff = Math.abs(valH - edge);
            double rampMul = 1.65 - 0.80 * ch.arid;
            double rampMax = 280.0 - 232.0 * ch.arid;
            double rampNormal = Math.max(bw, Math.max(Math.min(18.0, 12.0 + 0.5 * ww), Math.min(rampMax, diff * rampMul)));
            double outSpan = Math.min(200.0 - 180.0 * ch.arid, Math.max(6.0, diff * (1.55 - 0.90 * ch.arid)));
            double outerV = Math.max(fpW, valleyW - outSpan);
            double uOutLinear = HydroState.rampC1((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV));
            double uOutCurve = HydroState.sstep01((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV));
            double humidW = 0.45 * (1.0 - HydroState.sstep01((ch.arid - 0.15) / 0.35));
            double uOut = uOutLinear + (uOutCurve - uOutLinear) * humidW;
            if (valH < edge) {
                double negW = HydroState.sstep01((edge - valH) / 2.0);
                uOut *= 1.0 - negW * (1.0 - HydroState.sstep01((dOut - 4.0) / 12.0));
            }
            double remV = Math.max(0.0, valleyW - ch.vdist);
            uOut *= HydroState.rampC1(dOut / Math.max(1e-6, Math.min(rampNormal, dOut + remV)));
            double uRampN = HydroState.rampC1(dOut / rampNormal);
            double uCurveN = HydroState.sstep01(dOut / rampNormal);
            double uLat = uRampN + (uCurveN - uRampN) * humidW;
            if (fallNearW > 1e-4 && valH > edge) {
                double rampFall = Math.min(rampNormal, Math.max(12.0, diff * 0.85));
                double uRampF = HydroState.rampC1(dOut / rampFall);
                double uCurveF = HydroState.sstep01(dOut / rampFall);
                double uLatFall = uRampF + (uCurveF - uRampF) * humidW;
                uLat += (uLatFall - uLat) * fallNearW;
            }
            double u = Math.max(uLat, uOut);
            double fpSlow = edge + (valH - edge) * u;
            double fp = fpSlow;
            if (edge <= valH && valH - edge < fpRiseBase + 2.5 && ch.vdist < fpW + Math.max(4.0, fpW * 0.25)) {
                double tDiff = 1.0 - HydroState.sstep01(((valH - edge) - (fpRiseBase + 0.5)) / 2.0);
                double tDist = 1.0 - HydroState.sstep01((ch.vdist - fpW) / Math.max(4.0, fpW * 0.25));
                double tFlat = tDiff * tDist;
                if (tFlat > 0.0) {
                    double effBw = Math.max(bw, 4.0);
                    double fpFast = Math.min(valH, edge + (valH - edge) * HydroState.sstep01(dOut / effBw));
                    fp = fpSlow + (fpFast - fpSlow) * tFlat;
                }
            }
            normalH = Math.min(h1, fp);
        }
        double fallGorgeV = ch.wash ? 0.0 : HydroState.sstep01((ch.fallSteep - 0.15) / 0.35) * wallRamp;
        double vCutSteep = Math.max(sInc * steepSea, Math.max(steepRiv, Math.max(fallNearW, 0.85 * fallGorgeV)));
        double cutLoc = Math.max(0.0, h1 - ch.level);
        double vCutInc = HydroState.sstep01((cutLoc - 2.2) / 16.0) * (1.0 - ch.fj) * wallRamp;
        double vCutW = Math.max(vCutSteep, vCutInc) * (1.0 - ch.bedMorph);
        double out = normalH;
        if (!ch.wash && vCutW > 1e-4) {
            double dFromWater = ch.dist - ww;
            double vDelay = (1.0 - fallNearW) * (0.8 + 1.4 * sh);
            double dWall = fallNearW > 0.99 ? dFromWater : slopeFilletC1(dFromWater - vDelay, 2.0);
            double vWallSlope = 0.48 * sInc + 0.42 * steepRiv;
            double incS0 = (0.22 - 0.10 * sh) * (1.0 - sInc * 0.5);
            double incS1 = (0.36 - 0.12 * sh) * (1.0 - sInc * 0.5);
            double s0 = Math.max(vCutInc > 1e-4 ? incS0 : 0.0, 0.38 * vWallSlope) + 1.15 * fallNearW * Math.min(1.5, 0.40 * ch.fallSlope);
            double s1 = Math.max(vCutInc > 1e-4 ? incS1 : 0.0, 0.76 * vWallSlope) + 1.45 * fallNearW * Math.min(1.8, 0.45 * ch.fallSlope);
            double vMax = 10.0 + 12.0 * fallNearW;
            double vRise = vMax * Math.tanh(bankVRise(dWall, s0, s1) / vMax);
            double vTarget = Math.min(h1, Math.max(normalH, bankLow + vRise));
            out = normalH + (vTarget - normalH) * vCutW;
        }
        // Wave 5 + 0.8.1: 几何有界 1:5 C1 平滑天然河堤，严格以原生环境地形 h1 < rimTarget 的 C1 真洼地权重 depGate 门控
        //（h1 >= rimTarget 的正常河流零抬升，绝不误垫平齐点坝；真洼地 h1 <= embLv - 0.35 保持 100% 封闭且 |∂h/∂h1| <= 0.92 < 1）
        if (!ch.wash && ch.bedMorph < 0.5 && ch.dist > ww && lvFade > 1e-4 && fallFade > 1e-4 && !ch.subSeaBasin) {
            double rimTarget = embLv + 0.55;
            double depGate = HydroState.sstep01((rimTarget - h1) / 0.90);
            if (depGate > 1e-4 && out < rimTarget) {
                double[] cqLev = HydroState.CARVE_Q.get();
                double lakeFade = embankLakeFade(st, cqLev[0], cqLev[1], embLv);
                if (lakeFade > 1e-4) {
                    double bedMorphFade = 1.0 - HydroState.sstep01((ch.bedMorph - 0.25) / 0.25);
                    double wGate = fallFade * lvFade * lakeFade * bedMorphFade * depGate;
                    if (wGate > 1e-4) {
                        double rw = Math.max(ww, ch.slackMaxW);
                        double slackEx = Math.max(0.0, rw - ww);
                        double wSlack = HydroState.sstep01((slackEx - 1.5) / 3.5);
                        double depPos = Math.max(0.0, rimTarget - out);

                        double hStd = out;
                        if (wSlack < 0.9999) {
                            double crestIn = ww + 3.5;
                            double crestOut = ww + 4.5;
                            double maxTailStd = Math.max(1.0, valleyW - crestOut - 0.5);
                            if (ch.dist < crestOut + maxTailStd) {
                                double rawLift;
                                double wVal = 1.0;
                                double micro = 0.0;
                                if (ch.dist <= crestIn) {
                                    double bankFloor = embLv + 0.15;
                                    double target = bankFloor + (rimTarget - bankFloor) * HydroState.sstep01((ch.dist - ww) / 3.5);
                                    rawLift = Math.max(0.0, target - out);
                                } else if (ch.dist <= crestOut) {
                                    rawLift = rimTarget - out;
                                } else {
                                    double dOut = ch.dist - crestOut;
                                    double hRamp = rimTarget - 0.20 * slopeFilletC1(dOut, 4.0);
                                    double kToe = 0.8 * HydroState.sstep01(dOut / 6.0);
                                    double hEnv = softMaxC1(out, hRamp, kToe);
                                    rawLift = Math.max(0.0, hEnv - out);
                                    double fadeSpan = Math.min(maxTailStd, Math.min(72.0, Math.max(12.0, maxTailStd - 16.0)));
                                    double fadeStart = Math.max(0.0, maxTailStd - fadeSpan);
                                    if (dOut > fadeStart) {
                                        wVal = 1.0 - HydroState.rampC1((dOut - fadeStart) / Math.max(1.0, fadeSpan));
                                    }
                                    if (rawLift > 0.0 && wVal > 1e-4) {
                                        double microEnv = HydroState.sstep01(dOut / 6.0) * HydroState.sstep01(rawLift / 1.5) * wVal;
                                        if (microEnv > 1e-4) {
                                            double fbm = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xE3BA1L, cqLev[0], cqLev[1], 18.0, 2, 0.5);
                                            micro = 0.20 * fbm * microEnv * HydroState.sstep01(depPos / 1.0);
                                        }
                                    }
                                }
                                double lift = softSubC1(satEmbankLift(rawLift) * wVal, backDrop) * wGate;
                                if (lift > 0.0) {
                                    hStd = Math.min(rimTarget, Math.max(out, out + lift + micro * HydroState.sstep01(lift / 1.0) * wGate));
                                }
                            }
                        }

                        double hSlk = out;
                        if (wSlack > 1e-4) {
                            double crestOut = rw + 1.0;
                            double maxTailSlk = Math.max(1.0, valleyW - crestOut - 0.5);
                            if (ch.dist < crestOut + maxTailSlk) {
                                double innerW = Math.max(4.5, 0.45 * slackEx);
                                double innerStart = Math.max(ww, rw - innerW);
                                double lift = 0.0;
                                double micro = 0.0;
                                if (ch.dist <= innerStart) {
                                    lift = 0.0;
                                } else if (ch.dist <= rw) {
                                    double shape = HydroState.rampC1((ch.dist - innerStart) / Math.max(1.0, rw - innerStart));
                                    lift = satEmbankLift(rimTarget - out) * shape * wGate;
                                } else if (ch.dist <= crestOut) {
                                    lift = satEmbankLift(rimTarget - out) * wGate;
                                } else {
                                    double dOut = ch.dist - crestOut;
                                    double hRamp = rimTarget - 0.20 * slopeFilletC1(dOut, 4.0);
                                    double kToe = 0.8 * HydroState.sstep01(dOut / 6.0);
                                    double hEnv = softMaxC1(out, hRamp, kToe);
                                    double rawLift = Math.max(0.0, hEnv - out);
                                    double fadeSpan = Math.min(maxTailSlk, Math.min(72.0, Math.max(12.0, maxTailSlk - 16.0)));
                                    double fadeStart = Math.max(0.0, maxTailSlk - fadeSpan);
                                    double wVal = dOut > fadeStart
                                        ? (1.0 - HydroState.rampC1((dOut - fadeStart) / Math.max(1.0, fadeSpan)))
                                        : 1.0;
                                    if (rawLift > 0.0 && wVal > 1e-4) {
                                        double microEnv = HydroState.sstep01(dOut / 6.0) * HydroState.sstep01(rawLift / 1.5) * wVal;
                                        if (microEnv > 1e-4) {
                                            double fbm = com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xE3BA1L, cqLev[0], cqLev[1], 18.0, 2, 0.5);
                                            micro = 0.20 * fbm * microEnv * HydroState.sstep01(depPos / 1.0);
                                        }
                                    }
                                    lift = softSubC1(satEmbankLift(rawLift) * wVal, backDrop) * wGate;
                                }
                                if (ch.dist <= crestOut && lift > 0.0) {
                                    lift = softSubC1(lift / wGate, backDrop) * wGate;
                                }
                                if (lift > 0.0) {
                                    hSlk = Math.min(rimTarget, Math.max(out, out + lift + micro * HydroState.sstep01(lift / 1.0) * wGate));
                                }
                            }
                        }

                        double hEmb = hStd + (hSlk - hStd) * wSlack;
                        if (hEmb > out) out = hEmb;
                    }
                }
            }
        }
        return out;
    }

    static double braid(State st, Channel ch, double ww) {
        if (ch.wash || ch.fj >= 0.08 || ch.fallSteep >= 1.0 || ww <= 5.5 || ch.level <= SEA + 8) return 0;
        double fjFade = 1.0 - HydroState.sstep01(ch.fj / 0.08);
        double slopeFade = 1.0 - HydroState.sstep01((ch.segSlope - 0.012) / 0.018);
        double tilt = Double.isFinite(ch.rawLevel) ? Math.max(0.0, ch.rawLevel - ch.level) : 0.0;
        double tiltFade = 1.0 - HydroState.sstep01((tilt - 0.20) / 0.60);
        if (slopeFade <= 0.0 || tiltFade <= 0.0) return 0;
        double[] cq = HydroState.CARVE_Q.get();
        double[] gl = com.wegener.terrain.Relief.geology(cq[0], cq[1]);
        double sup = Math.max(0, gl[10] - 15) * gl[11];   // 0129 改由地质产沙（抬升 × 可蚀性）驱动
        if (sup < 20) {
            double[] up = ChannelNetwork.unwarp(st, ch.upX, ch.upZ);
            double[] gu = com.wegener.terrain.Relief.geology(up[0], up[1]);
            sup = Math.max(sup, 0.8 * Math.max(0, gu[10] - 15) * gu[11]);
        }
        // 产沙驱动（本地抬升×可蚀性 ∪ 全流域上游累积产沙通量）：仅在非陡峭峡谷段按供沙强度起辫；陡斜段与倾坡段收起砂砾洲防断流
        double wsSup = 26.0 * HydroState.sstep01((ch.sedFlux - 10.0) / 70.0);
        sup = Math.max(sup, wsSup);
        return fjFade * HydroState.sstep01((sup - 6) / 14) * (1 - HydroState.sstep01((ch.relief - 0.75) / 0.1))
             * HydroState.sstep01((ww - 5.5) / 2.5) * HydroState.sstep01((ch.level - SEA - 8) / 8) * (1.0 - ch.fallSteep)
             * slopeFade * tiltFade * (1.0 - HydroState.sstep01((ch.braidSlopeInc - 0.15) / 0.45))
             * (ch.islEnv > 0.0 ? (1.0 - HydroState.sstep01(ch.islEnv / 0.14)) : 1.0);
    }

    /** 只读辫状河强度探针 ∈ [0, 1]（槽内或紧邻河岸有效），供地质锤与 /wegener info 统一探测引擎使用。 */
    public static double braidWeightAt(double x, double z) {
        State st = HydroState.state();
        Channel ch = ChannelNetwork.channelAt(st, x, z);
        if (ch == null) return 0.0;
        double ww = Math.max(1.0, ch.width);
        if (ch.dist > ww + 6.0) return 0.0;
        double[] cq = HydroState.CARVE_Q.get();
        cq[0] = x; cq[1] = z;
        return ch.bedMorph < 1.0 ? braid(st, ch, ww) * (1.0 - ch.bedMorph) : 0.0;
    }

    static double fjordSpurWeight(long seed, double x, double z) {
        double n1 = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xF10AD1L, x, z, 138.0, 2, 0.48);
        double n2 = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xF10AD2L, x, z, 64.0, 1, 0.50);
        return HydroState.sstep01((0.68 * n1 + 0.32 * n2 + 0.12) / 1.04);
    }

    static double fjordAlphaFlat(Channel ch) {
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double elevFlat = 1.0 - HydroState.sstep01((lv - (SEA + 48.0)) / 52.0);
        // 低海拔海岸主峡湾/出口冰川槽具大冰通量与基底滑动，可跨 6°~12° 纵剖面冰阶维持宽平 U 谷底；
        // 高山陡斜冰川支谷（elevFlat→0）仍收缩平底并凸显岩壁与雪槽阶地。
        double slopeStart = 0.028 + 0.082 * elevFlat;
        double slopeSpan = 0.048 + 0.082 * elevFlat;
        return elevFlat * (1.0 - HydroState.sstep01((ch.segSlope - slopeStart) / slopeSpan));
    }

    static double fjordFloorHalfWidth(Channel ch, double h1, double valleyW) {
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double vw = ch.vwidth > 0 ? ch.vwidth : ch.width;
        double alphaFlat = fjordAlphaFlat(ch);
        double floorRatio = 0.10 + (FJORD_FLOOR - 0.10) * alphaFlat;
        double minFloor = 12.0 + (FJORD_MIN_FLOOR - 12.0) * alphaFlat;
        double beltUse = ch.belt * (0.20 + 0.50 * alphaFlat);
        double fpW = vw * (1.2 + 1.0 * alphaFlat);
        double cut = Math.max(0.0, h1 - lv);
        double minWall = cut > 0.0 ? Math.min(valleyW * 0.78, Math.max(PLAIN_RUN * HydroState.sstep01(cut / 1.5), cut / 0.46)) : 14.0;
        return Math.min(Math.max(0.0, valleyW - minWall),
            beltUse + Math.max(fpW + floorRatio * Math.max(0, valleyW - beltUse - fpW), minFloor));
    }

    static double fjordWallParam(long seed, double x, double z, double vdist, double fpW, double valleyW) {
        double wallW = Math.max(1e-6, valleyW - fpW);
        double nEdge = com.wegener.terrain.Relief.fbmPublic(seed ^ 0xF10AD4L, x, z, 190.0, 2, 0.5);
        double effOuter = valleyW - wallW * 0.22 * (0.5 + 0.5 * nEdge);
        double effInner = fpW + wallW * 0.10 * (0.5 - 0.5 * nEdge);
        return Math.max(0.0, Math.min(1.0, (vdist - effInner) / Math.max(1e-6, effOuter - effInner)));
    }

    /** 峡湾（冰川 U 谷）：海平面主峡湾保持宽平底与 U 槽；高山陡斜冰川谷收缩平底、以突岩壁与雪槽阶地破除单一斜坡。 */
    static double carveFjord(State st, Channel ch, double h1, double valleyW) {
        double ww = Math.max(1.0, ch.width);
        if (ch.dist <= ww) {
            return Math.min(h1, com.wegener.erosion.Drainage.carveBed(ch.dist, ww, ch.level, ch.depth));
        }
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double alphaFlat = fjordAlphaFlat(ch);
        double fpW = fjordFloorHalfWidth(ch, h1, valleyW);
        double cut = Math.max(0.0, h1 - lv);
        double[] cq = HydroState.CARVE_Q.get();
        double floorRim = (1.0 - alphaFlat) * Math.min(10.0, cut * 0.14);
        double seaRampFj = HydroState.sstep01((ch.level - SEA - 0.5) / 2.5);
        double steepSeaFj = HydroState.sstep01((ch.level - SEA - 1.5) / 6.0);
        double wallRampFj = HydroState.sstep01((h1 - SEA - 1.0) / 3.0);
        double sIncFj = Math.max(ch.slopeInc, ch.fallSteep) * seaRampFj;
        double steepFj = Math.max(HydroState.sstep01((ch.segSlope - 0.06) / 0.24), ch.fallSteep) * wallRampFj * steepSeaFj;
        double bankLiftFj = (0.45 * ch.relief + 0.45 * sIncFj) * seaRampFj + 0.55 * steepFj;
        double fallFaceW = HydroState.sstep01((ch.fallSteep - 0.30) / 0.30) * HydroState.sstep01((ch.fallSlope - 0.18) / 0.72);
        double fallNearW = fallFaceW * (1.0 - HydroState.sstep01((Math.max(0.0, ch.dist - ww) - 10.0) / 14.0));
        double fallLipExtra = fallNearW * Math.min(1.10, 0.35 * ch.fallSlope);
        double lvFloor = lv + bankLiftFj * (1.0 - alphaFlat);
        double valH;
        if (ch.vdist <= fpW) {
            if (alphaFlat >= 0.99) {
                valH = lv;
            } else {
                double floorT = ch.vdist / Math.max(1.0, fpW);
                double uCup = floorRim * floorT * floorT;
                double moraine = (1.0 - alphaFlat) * Math.min(4.5, cut * 0.06) * HydroState.sstep01((ch.dist - ww - 4.0) / 14.0)
                    * (1.0 - HydroState.sstep01((floorT - 0.65) / 0.35))
                    * (0.5 + 0.5 * com.wegener.terrain.Relief.fbmPublic(st.seed ^ 0xF10AD3L, cq[0], cq[1], 72.0, 2, 0.5));
                valH = Math.min(h1, lvFloor + uCup + moraine);
            }
        } else {
            double vt = fjordWallParam(st.seed, cq[0], cq[1], ch.vdist, fpW, valleyW);
            double sVt = HydroState.sstep01(vt);
            double spur = fjordSpurWeight(st.seed, cq[0], cq[1]);
            double wallBase = Math.min(h1, lvFloor + floorRim);
            double wallCut = Math.max(0.0, h1 - wallBase);
            double deepButtressW = HydroState.sstep01((wallCut - 18.0) / 24.0);
            double uCouloir = sVt * (0.45 + 0.55 * sVt);
            double uButtress = 0.10 * sVt + 0.90 * HydroState.sstep01((vt - 0.14) / 0.56);
            double bench = 0.018 * Math.sin(vt * Math.PI * 3.0)
                * HydroState.sstep01(vt / 0.15) * (1.0 - HydroState.sstep01((vt - 0.85) / 0.15)) * (0.45 + 0.55 * (1.0 - spur)) * deepButtressW;
            double diffScale = wallCut > 1e-6 ? Math.min(1.0, 34.0 / Math.max(34.0, wallCut * 0.38)) : 1.0;
            double u = Math.max(0.0, Math.min(1.0, uCouloir + ((uButtress - uCouloir) * spur * deepButtressW + bench) * diffScale));
            valH = wallBase + wallCut * u;
        }
        double edge = Math.min(h1, ch.level + bankLiftFj + fallLipExtra);
        double baseH;
        if (Math.abs(edge - valH) <= 1e-6) {
            baseH = Math.min(h1, valH);
        } else {
            double dOut = Math.max(0.0, ch.dist - ww);
            double diff = Math.abs(valH - edge);
            double rampNormal = Math.max(12.0 + 0.5 * ww, Math.min(280.0, diff * 1.55));
            double outerV = Math.max(fpW, valleyW - Math.min(220.0, Math.max(6.0, diff * 1.55)));
            double uOut = HydroState.sstep01((ch.vdist - outerV) / Math.max(1.0, valleyW - outerV));
            if (valH < edge) {
                double negW = HydroState.sstep01((edge - valH) / 2.0);
                uOut *= 1.0 - negW * (1.0 - HydroState.sstep01((dOut - 4.0) / 12.0));
            }
            double uLat = HydroState.sstep01(dOut / rampNormal);
            if (fallNearW > 1e-4 && valH > edge) {
                double rampFall = Math.min(rampNormal, Math.max(12.0, diff * 0.85));
                double uLatFall = HydroState.sstep01(dOut / rampFall);
                uLat += (uLatFall - uLat) * fallNearW;
            }
            double blend = Math.max(uLat, uOut);
            baseH = Math.min(h1, edge + (valH - edge) * blend);
        }
        double vCutFj = Math.max((1.0 - alphaFlat) * Math.max(sIncFj * steepSeaFj, steepFj), fallNearW);
        if (vCutFj > 1e-4) {
            double dFromWater = Math.max(0.0, ch.dist - ww);
            double vSlopeFj = 0.45 * sIncFj + 0.45 * steepFj;
            double s0Fj = 0.35 * vSlopeFj + 1.15 * fallNearW * Math.min(1.5, 0.40 * ch.fallSlope);
            double s1Fj = 0.72 * vSlopeFj + 1.45 * fallNearW * Math.min(1.8, 0.45 * ch.fallSlope);
            double vMaxFj = 10.0 + 12.0 * fallNearW;
            double vRiseFj = vMaxFj * Math.tanh(bankVRise(dFromWater, s0Fj, s1Fj) / vMaxFj);
            double vTargetFj = Math.min(h1, Math.max(baseH, edge + vRiseFj));
            return baseH + (vTargetFj - baseH) * vCutFj;
        }
        return baseH;
    }

    /** 0080m / 阶段3B 岩性耦合峡谷度（0 宽缓河谷 … 1 峡谷）：干旱谷受岩性加强 + 温湿硬岩基底亦可切出陡峡。 */
    static double canyon(Channel ch, double cut) {
        double kArid = ch.arid * (0.55 + 0.45 * ch.rockHard) * HydroState.sstep01((cut - 12.0) / 12.0);
        double kHard = HydroState.sstep01((ch.rockHard - 0.56) / 0.28) * 0.72 * HydroState.sstep01((cut - 16.0) / 22.0);
        double kDeep = 0.36 * HydroState.rampC1((cut - 60.0) / 120.0);
        return Math.max(Math.max(kArid, kHard), kDeep);
    }

    /** 原始 pre-cap 水面（供刻槽前置层在同一未收尖高程空间比较），无水返回 NaN。 */
    public static double waterLevelRaw(double x, double z) {
        return waterLevelInternal(x, z, Double.NaN, false);
    }

    /** 水面（河/湖，已对齐全局高程软上限），无水返回 NaN。 */
    public static double waterLevel(double x, double z) {
        return waterLevelInternal(x, z, Double.NaN, true);
    }

    /**
     * 按调用方提供的真实最终地面 {@code finalBed} 判河/湖水面（灌水热路径传入 {@code MacroErosion.finalHeight}，
     * 避免被小溪/牛轭湖/火山口等后刻层掏穿几十格后仍按旧河床高度在半空灌出水柱；{@code NaN} 表示退回本层 {@link #finalHeight}）。
     */
    public static double waterLevelForBed(double x, double z, double finalBed) {
        return waterLevelInternal(x, z, finalBed, true);
    }

    static double waterLevelInternal(double x, double z, double finalBed, boolean applyCap) {
        State st = HydroState.state();
        double nw = MacroLakes.nearMacroWetLakeLevel(st, x, z);
        double bed = Double.NaN;
        if (!Double.isNaN(nw)) {
            bed = finalHeight(st, x, z);
            double nwRef = applyCap ? ElevationCap.softTopCap(nw) : nw;
            if (bed < nw && (Double.isNaN(finalBed) || finalBed < nwRef)) {
                double lake = MacroLakes.lakeLevelAt(x, z, bed);
                if (!Double.isNaN(lake)) {
                    double lakeOut = applyCap ? ElevationCap.softTopCap(lake) : lake;
                    double bedRef = applyCap ? ElevationCap.softTopCap(bed) : bed;
                    // 若后置雕刻把真实地面掏穿到明显低于湖面/MacroHydro 湖底，或冲积/抬升使真实地面高于 lake 水位，则不悬空/不出水上盖
                    if (Double.isNaN(finalBed) ? bed < lake : (finalBed < lakeOut && finalBed >= bedRef - 4.0)) return lakeOut;
                }
            }
        }
        if ((Double.isNaN(finalBed) || finalBed < SEA + 15.0) && InlandBasins.hasEnclosedBasinNear(st, HydroState.cellX(x), HydroState.cellZ(z))) {
            double hCheck = Double.isNaN(finalBed) ? (Double.isNaN(bed) ? (bed = finalHeight(st, x, z)) : bed) : finalBed;
            if (hCheck < SEA + 15.0) {
                double[] eq = HydroState.cmemo(st).basinEqOut;
                int bk = InlandBasins.inlandBasinInfoForBed(x, z, hCheck, eq);
                if (bk == INLAND_HIGH_OVERFLOW && Double.isFinite(eq[0]) && hCheck < eq[0]) return eq[0];
            }
        }
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        HydroState.CMemo m = HydroState.cmemo(st);
        int slot = HydroState.slot128(qx4, qz4);
        Object mc = m.chV[slot];
        Channel ch;
        if (mc != null && m.chQx[slot] == qx4 && m.chQz[slot] == qz4) {
            if (!(mc instanceof Channel cc)) return Double.NaN;
            ch = cc;
        } else {
            if (MacroHydro.pieceSink == null && ChannelNetwork.chunkPieces(st, m, (int) (qx4 >> 6), (int) (qz4 >> 6)).length == 0) {
                m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = HydroState.NULL_MARK;
                return Double.NaN;
            }
            long k = HashKeys.of(qx4, qz4);
            Object cached = st.getChcol(k);
            if (cached != null) {
                m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
                if (!(cached instanceof Channel cc)) return Double.NaN;
                ch = cc;
            } else {
                long ix4 = ((long) Math.floor(x)) * 4L, iz4 = ((long) Math.floor(z)) * 4L;
                if (ix4 != qx4 || iz4 != qz4) {
                    int s0 = HydroState.slot128(ix4, iz4);
                    Object c0 = (m.chV[s0] != null && m.chQx[s0] == ix4 && m.chQz[s0] == iz4)
                        ? m.chV[s0] : st.getChcol(HashKeys.of(ix4, iz4));
                    if (c0 instanceof HydroState.NullMark) return Double.NaN;
                    if (c0 instanceof Channel ch0) {
                        boolean nearWet = false;
                        for (Channel cc = ch0; cc != null; cc = cc.second) {
                            double reach = Math.max(Math.max(1.0, cc.width), cc.slackMaxW);
                            if (!cc.wash && cc.dist <= reach + 8.0) {
                                nearWet = true;
                                break;
                            }
                        }
                        if (!nearWet) return Double.NaN;
                    }
                }
                ch = channelAtIfWetHitOrTrench(st, x, z);
                if (ch == null) return Double.NaN;
            }
        }
        double bestMainSurf = Double.NaN, bestMainKey = Double.POSITIVE_INFINITY;
        double bestSlackSurf = Double.NaN, bestSlackKey = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            double ww = effWetWidth(c);
            boolean inMain = !c.wash && ww > 0.0 && c.dist < ww;
            boolean inSlack = !inMain && !c.wash && ww > 0.0 && c.slackMaxW > ww && c.dist < c.slackMaxW;
            if (!inMain && !inSlack) continue;   // 0080m：湿槽半宽 ≥ 1；0.5.0：缓流谷底低洼静水延展
            double cBed;
            if (!Double.isNaN(finalBed)) {
                cBed = finalBed;
            } else {
                if (Double.isNaN(bed)) bed = finalHeight(st, x, z);
                cBed = applyCap ? ElevationCap.softTopCap(bed) : bed;
            }
            double rawSurf = effWaterSurf(c);
            // 宽干流汇流平滑对齐：小支流进入宽干流（w2 > 1.25*ww）主槽前 20m 内水位顺接干流水面，杜绝压淹干流河心洲与 4 格水面断崖
            if (ch.second != null && c.fallSteep < 0.25) {
                for (Channel c2 = ch; c2 != null; c2 = c2.second) {
                    if (c2 == c || c2.wash) continue;
                    double w2 = effWetWidth(c2);
                    if (w2 > Math.max(18.0, ww * 1.25) && c2.level < rawSurf - 0.25 && c2.dist < w2 + 20.0) {
                        double blend = 1.0 - HydroState.sstep01((c2.dist - (w2 - 2.0)) / 22.0);
                        double targetSurf = rawSurf + (c2.level - rawSurf) * blend;
                        if (targetSurf < rawSurf) rawSurf = targetSurf;
                    }
                }
            }
            double surf = applyCap ? ElevationCap.softTopCap(rawSurf) : rawSurf;
            if (inSlack && cBed >= surf - (c.enclosedTrench ? 0.0 : 0.15)) continue;
            if (inMain && cBed >= surf) continue;
            // Wave 4F/4G: 区分“被更低邻河切穿的悬河 / 敞开大断崖”与“两侧山崖围闭的原生构造断层深槽”
            boolean hasLowerOverlap = false;
            if (ch.second != null) {
                for (Channel c2 = ch; c2 != null; c2 = c2.second) {
                    if (c2 == c || c2.wash) continue;
                    double w2 = effWetWidth(c2);
                    if (w2 > 0.0 && c2.dist < w2 + 2.0 && c2.level < rawSurf - 1.5) {
                        hasLowerOverlap = true;
                        break;
                    }
                }
            }
            boolean enclosedTrench = c.enclosedTrench && !hasLowerOverlap;
            boolean embankedMain = inMain && !hasLowerOverlap && c.bedMorph < 0.5 && c.fallSteep < 0.25
                && rawSurf > SEA + 2.5 && !c.subSeaBasin;
            // 0112 悬河 / 0134 多段重叠：主河被更深河道/溪沟切穿时顺延检查次近湿槽；封闭断层深槽与 1:5 护堤主槽保留完整水面
            double maxDepthTol = enclosedTrench
                ? (c.depth + 13.0)
                : (embankedMain ? Math.max(c.depth + 3.0, 14.5) : (c.depth + 3.0));
            if (surf - cBed > maxDepthTol) continue;
            // Wave 4E (Branch 9) + Wave 4F (Branch 1) + Wave 5: 封闭断层深槽与 1:5 护堤开放凹槽保留完整主槽水面，
            // 仅超限悬崖/瀑布收槽防悬空；湖盆内（rawSurf <= nearWetLakeLevel）属淹没河口而非悬崖，绝不误删深潭水体
            if (inMain && !enclosedTrench && rawSurf > SEA + 2.5 && !c.subSeaBasin && c.dist > 0.30 * ww) {
                double hPre = HydroState.preHydroHeight(x, z);
                double nwAll = MacroLakes.nearWetLakeLevel(st, x, z);
                double baseH = Double.isFinite(nwAll) ? Math.max(hPre, nwAll) : hPre;
                double cliffMargin = embankedMain ? 14.0 : (c.slackMaxW > 0.0 ? 2.6 : 1.8);
                if (baseH < rawSurf - cliffMargin) continue;
            }
            if (inMain) {
                double mKey = c.dist - ww;
                if (Double.isNaN(bestMainSurf) || mKey < bestMainKey - 0.5
                        || (Math.abs(mKey - bestMainKey) <= 0.5 && surf < bestMainSurf)) {
                    bestMainKey = mKey;
                    bestMainSurf = surf;
                }
            } else {
                double sKey = c.dist - c.slackMaxW;
                if (Double.isNaN(bestSlackSurf) || sKey < bestSlackKey - 0.5
                        || (Math.abs(sKey - bestSlackKey) <= 0.5 && surf < bestSlackSurf)) {
                    bestSlackKey = sKey;
                    bestSlackSurf = surf;
                }
            }
        }
        return !Double.isNaN(bestMainSurf) ? bestMainSurf : bestSlackSurf;
    }

    /** 0112 本列河段的峡湾度 0..1（寒带近海 U 谷），无河段 0——起伏层在峡湾谷底整片渐隐用。 */
    public static double fjordness(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        return ch == null ? 0 : ch.fj;
    }

    /** 0081a 河谷归一距离（到本段河谷中线 / 谷半宽；&lt;1 在谷内），无河段 +∞——起伏层谷内渐隐用。 */
    public static double valleyNorm(double x, double z) {
        Channel ch = bestChannelFast(HydroState.state(), x, z, false, false);
        return ch == null ? Double.POSITIVE_INFINITY : ch.norm;
    }

    /** 0086 到河槽边的距离（格；无河段 +∞）——遍历重叠河段取最小槽边距离，防止主干道遮蔽支流导致误垫土坝。 */
    public static double riverEdgeDistance(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null) return Double.POSITIVE_INFINITY;
        double minEd = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            double ed = Math.max(0.0, c.dist - Math.max(1.0, c.width));
            if (ed < minEd) {
                minEd = ed;
                if (minEd <= 0.0) return 0.0;
            }
        }
        return minEd;
    }

    /**
     * 不受河谷半宽 {@code valleyHalfWidth} 截断的精确到河槽边距离查询（若 {@code > maxDist} 则返回 {@code +∞}）：
     * 专供平缓低地窄溪/湖缘/大泽避河使用，避免 {@link #riverEdgeDistance} 在谷外跃变为 {@code +∞}。
     */
    public static double nearestRiverEdgeWithin(double x, double z, double maxDist, boolean wetOnly) {
        State st = HydroState.state();
        double wx = x, wz = z;
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(wx), HydroState.cellZ(wz));
        if (win.length == 0) return Double.POSITIVE_INFINITY;
        double minEd = Double.POSITIVE_INFINITY;
        double[] out = new double[2];
        double[] hyd = new double[3];
        for (Piece pc : win) {
            if (pc.offshore || (wetOnly && pc.wash) || pc.pl == null || pc.pl.xs.length < 2) continue;
            double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
            double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
            if (Math.max(ox, oz) >= 1520.0) continue;
            Poly pl = pc.pl;
            double rBound = pc.wMax + maxDist;
            if (wx < pl.minX - rBound || wx > pl.maxX + rBound || wz < pl.minZ - rBound || wz > pl.maxZ + rBound) continue;
            int bi = MeanderEngine.closestOnPoly(pl, wx, wz, out);
            double d = Math.sqrt(out[0]), bu = out[1];
            double[] xs = pl.xs, zs = pl.zs;
            int n = xs.length;
            if (bi == 0 && bu <= 1e-6 && n >= 2) {
                double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
                double pl0 = Math.sqrt(px0 * px0 + pz0 * pz0);
                if (pl0 > 1e-6) {
                    double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                    if (backD > 0.0) {
                        double bd = ChannelNetwork.headBackFactor(pc) * backD;
                        d = Math.sqrt(d * d + bd * bd);
                    }
                }
            }
            if (d > pc.wMax + maxDist) continue;
            double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
            double q = Math.max(0.0, MeanderEngine.qAt(t, pc.q0, pc.q1, pc.q2, pc.jn));
            double halfW;
            if (pc.wash) {
                double wf = 1.0;
                if (pc.washHeadStart) {
                    wf *= (0.20 + 0.80 * HydroState.sstep01((t - 0.04) / 0.34));
                }
                if (pc.washTermEnd) {
                    double termFade = 1.0 - HydroState.sstep01((t - 0.45) / 0.51);
                    wf *= (0.25 + 0.75 * termFade);
                }
                halfW = (WASH_W0 + WASH_WQ * Math.sqrt(q)) * wf;
            } else {
                double fw = pc.mouthFlareAt(t);
                double lvPre = (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2))
                    ? (!Double.isNaN(pc.l1) ? pc.l1 : InlandBasins.height(st, HydroState.cellX(pc.p1x), HydroState.cellZ(pc.p1z)))
                    : pc.nonFallLevelAt(t);
                double relief = 1.0 - ((1.0 - t) * (1.0 - t) * pl.lw0 + 2.0 * t * (1.0 - t) * pl.lw1 + t * t * pl.lw2);
                ChannelNetwork.evalPieceHydraulics(pc, t, q, 0.0, lvPre, relief, 0.0, 0.0, fw, 0.0, true, hyd);
                halfW = hyd[0] + (pc.island != null ? pc.island.scourAt(t) : 0.0);
                if (pc.losingEnd && t > 0.55) {
                    double uDry = HydroState.sstep01((t - 0.55) / 0.30);
                    if (uDry >= 0.98) continue;
                    double loseT = HydroState.sstep01((t - 0.55) / 0.37);
                    double wWash = WASH_W0 + WASH_WQ * Math.sqrt(q);
                    halfW = (halfW + (wWash - halfW) * loseT) * (1.0 - uDry);
                }
            }
            double ed = Math.max(0.0, d - Math.max(1.0, halfW));
            if (ed < minEd) {
                minEd = ed;
                if (minEd <= 0.0) return 0.0;
            }
        }
        return minEd <= maxDist ? minEd : Double.POSITIVE_INFINITY;
    }

    /**
     * 为 MountainFastScape 负向流域解剖提供按河道水位感知的严格连续（C⁰ 逐段取最大）河岸护底抬升：
     * 仅当 {@code out0} 逼近湿河水面（{@code out0 < min(preBaseH, rwl + 2.5) + 6.0}）且距河槽边 {@code < 184} 格时，
     * 沿 {@code [24, 184]} 平滑抬升至不高于 {@code preBaseH} 且保护河岸/湿地不低于 {@code rwl + 2.5}；
     * 逐折线段评估并取 pointwise max 彻底消除弯道中轴线 {@code t} 跳变，失流河末端按 {@code 1 - uDry} 连续淡出。
     */
    public static double riverBankFloorLift(double x, double z, double preBaseH, double out0) {
        if (out0 >= preBaseH) return 0.0;
        State st = HydroState.state();
        double wx = x, wz = z;
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(wx), HydroState.cellZ(wz));
        if (win.length == 0) return 0.0;
        double bestLift = 0.0;
        double[] hyd = null;
        final double innerDist = 24.0;
        final double fadeSpan = 160.0;
        final double maxDist = innerDist + fadeSpan; // 184.0 (matches buildWindow pad)
        final double delta = 6.0;
        for (Piece pc : win) {
            if (pc.offshore || pc.wash || pc.pl == null || pc.pl.xs.length < 2) continue;
            boolean hasL = !Double.isNaN(pc.l0) && !Double.isNaN(pc.l1) && !Double.isNaN(pc.l2);
            if (hasL) {
                double maxLv = ElevationCap.softTopCap(Math.max(pc.l0, Math.max(pc.l1, pc.l2)));
                double maxFloor = Math.min(preBaseH, maxLv + 2.5);
                if (out0 >= maxFloor + delta) continue;
                double maxTarget;
                if (out0 <= maxFloor - delta) {
                    maxTarget = maxFloor;
                } else {
                    double u = out0 - (maxFloor - delta);
                    maxTarget = maxFloor + (u * u) / (4.0 * delta);
                }
                if (maxTarget > preBaseH) maxTarget = preBaseH;
                if (maxTarget - out0 <= bestLift) continue;
            }
            double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
            double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
            if (Math.max(ox, oz) >= 1520.0) continue;
            Poly pl = pc.pl;
            double rBound = pc.wMax + maxDist;
            if (wx < pl.minX - rBound || wx > pl.maxX + rBound || wz < pl.minZ - rBound || wz > pl.maxZ + rBound) continue;
            double wUb = Math.max(1.0, Math.max(pc.wMax, pc.vwMax) * 1.35);
            double rBound2 = rBound * rBound;
            double[] xs = pl.xs, zs = pl.zs, ts = pl.ts;
            int nSeg = xs.length - 1;
            int chunks = pl.chunks;
            double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
            double fallbackL = hasL ? 0.0 : (!Double.isNaN(pc.l1) ? pc.l1 : InlandBasins.height(st, HydroState.cellX(pc.p1x), HydroState.cellZ(pc.p1z)));
            for (int g = 0; g < chunks; g++) {
                double gx = wx < cMinX[g] ? cMinX[g] - wx : (wx > cMaxX[g] ? wx - cMaxX[g] : 0.0);
                double gz = wz < cMinZ[g] ? cMinZ[g] - wz : (wz > cMaxZ[g] ? wz - cMaxZ[g] : 0.0);
                if (gx * gx + gz * gz >= rBound2) continue;
                int i0 = g * POLY_CHUNK, i1 = Math.min(nSeg, i0 + POLY_CHUNK);
                for (int i = i0; i < i1; i++) {
                    double ax = xs[i], az = zs[i];
                    double ex = xs[i + 1] - ax, ez = zs[i + 1] - az;
                    double l2 = ex * ex + ez * ez;
                    double uRaw = l2 > 1e-12 ? ((wx - ax) * ex + (wz - az) * ez) / l2 : 0.0;
                    double bu = Math.max(0.0, Math.min(1.0, uRaw));
                    double dx = wx - (ax + bu * ex), dz = wz - (az + bu * ez);
                    double d2 = dx * dx + dz * dz;
                    if (d2 >= rBound2) continue;
                    double d = Math.sqrt(d2);
                    if (i == 0 && bu <= 1e-6 && l2 > 1e-12) {
                        double backD = ((ax - wx) * ex + (az - wz) * ez) / Math.sqrt(l2);
                        if (backD > 0.0) {
                            double bd = ChannelNetwork.headBackFactor(pc) * backD;
                            d = Math.sqrt(d2 + bd * bd);
                            if (d >= rBound) continue;
                        }
                    }
                    double t = ts[i] + (ts[i + 1] - ts[i]) * bu;
                    double lvNonFall = hasL ? pc.nonFallLevelAt(t) : fallbackL;
                    double lvFall = (hasL && pc.fallDrop > 0.0) ? Math.max(pc.levelAt(t), pc.valleyLevelAt(t)) : lvNonFall;
                    double lvPre = Math.max(lvNonFall, lvFall);
                    double rwl = ElevationCap.softTopCap(lvPre);
                    double floor = Math.min(preBaseH, rwl + 2.5);
                    if (out0 >= floor + delta) continue;
                    double loseFade = 1.0;
                    if (pc.losingEnd && t > 0.55) {
                        double uDry = HydroState.sstep01((t - 0.55) / 0.30);
                        loseFade = 1.0 - uDry;
                        if (loseFade <= 1e-6) continue;
                    }
                    double target;
                    if (out0 <= floor - delta) {
                        target = floor;
                    } else {
                        double u = out0 - (floor - delta);
                        target = floor + (u * u) / (4.0 * delta);
                    }
                    if (target > preBaseH) target = preBaseH;
                    double edLb = Math.max(0.0, d - wUb);
                    if (edLb >= maxDist) continue;
                    double wHMax = (1.0 - HydroState.sstep01((edLb - innerDist) / fadeSpan)) * loseFade;
                    if (wHMax <= 1e-6 || (target - out0) * wHMax <= bestLift) continue;
                    double q = Math.max(0.0, MeanderEngine.qAt(t, pc.q0, pc.q1, pc.q2, pc.jn));
                    double fw = pc.mouthFlareAt(t);
                    double relief = 1.0 - ((1.0 - t) * (1.0 - t) * pl.lw0 + 2.0 * t * (1.0 - t) * pl.lw1 + t * t * pl.lw2);
                    if (hyd == null) hyd = new double[3];
                    ChannelNetwork.evalPieceHydraulics(pc, t, q, 0.0, lvPre, relief, 0.0, 0.0, fw, 0.0, true, hyd);
                    double halfW = hyd[0] + (pc.island != null ? pc.island.scourAt(t) : 0.0);
                    if (pc.losingEnd && t > 0.55) {
                        double loseT = HydroState.sstep01((t - 0.55) / 0.37);
                        double wWash = WASH_W0 + WASH_WQ * Math.sqrt(q);
                        halfW = (halfW + (wWash - halfW) * loseT) * loseFade;
                    }
                    double ed = Math.max(0.0, d - Math.max(1.0, halfW));
                    if (ed >= maxDist) continue;
                    double wH = (1.0 - HydroState.sstep01((ed - innerDist) / fadeSpan)) * loseFade;
                    if (wH <= 1e-6) continue;
                    double targetEff = target;
                    if (lvFall > lvNonFall + 1e-4) {
                        // 瀑布上游阶梯水面与溯源退缩峡谷壁托底：侧向紧岸 ed ∈ [0, 22] 完整保岸，[22, 56] C¹ 渐出；
                        // 若采样点位于段末下游前方（uRaw > 1），按前方投影距 fwd 加速衰减，杜绝上游台地向下游山坡投射
                        double fwd = (uRaw > 1.0 && l2 > 1e-12) ? (uRaw - 1.0) * Math.sqrt(l2) : 0.0;
                        double edWf = Math.hypot(ed, 1.5 * fwd);
                        double wfBankW = 1.0 - HydroState.sstep01((edWf - 22.0) / 34.0);
                        double lvEff = lvNonFall + (lvFall - lvNonFall) * wfBankW;
                        double rwlEff = ElevationCap.softTopCap(lvEff);
                        double floorEff = Math.min(preBaseH, rwlEff + 2.5);
                        if (out0 >= floorEff + delta) continue;
                        if (out0 <= floorEff - delta) {
                            targetEff = floorEff;
                        } else {
                            double uEff = out0 - (floorEff - delta);
                            targetEff = floorEff + (uEff * uEff) / (4.0 * delta);
                        }
                        if (targetEff > preBaseH) targetEff = preBaseH;
                    }
                    double lift = (targetEff - out0) * wH;
                    if (lift > bestLift) bestLift = lift;
                }
            }
        }
        return bestLift;
    }

    /** 返回 (x, z) 处距离 ≤ maxEdgeDist 的常流湿河道最低水面高程（忽略干河沟 wash；无湿河返回 NaN）。 */
    public static double nearestWetRiverLevel(double x, double z, double maxEdgeDist) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null) return Double.NaN;
        double minLv = Double.POSITIVE_INFINITY;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash) continue;
            double ww = effWetWidth(c);
            if (ww <= 0.0) continue;
            double ed = Math.max(0.0, c.dist - ww);
            if (ed <= maxEdgeDist) {
                double surf = ElevationCap.softTopCap(effWaterSurf(c));
                if (surf < minLv) minLv = surf;
            }
        }
        return Double.isFinite(minLv) ? minLv : Double.NaN;
    }

    /** 0083 到河谷边缘的距离（格；谷内 0，无河段 +∞）——起伏层"谷—岭"用。norm = min(dist, vdist)/谷半宽。 */
    public static double valleyEdgeDistance(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null) return Double.POSITIVE_INFINITY;
        if (ch.norm <= 1) return 0;
        double m = Math.min(ch.dist, ch.vdist);
        return m - m / ch.norm;
    }

    /** 河廊归一距离（绿洲带用；2=远离河）。 */
    public static double riverProximity(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        return ch == null ? 2 : Math.min(2, ch.dist / ch.width);
    }

    /** 常流河廊归一距离（干河床与无河段返回 +∞，避免干河床触发常流绿洲及无河区产生常量湿润偏置）。 */
    public static double perennialRiverProximity(double x, double z) {
        Channel ch = effectiveChannel(ChannelNetwork.channelAt(HydroState.state(), x, z));
        if (ch == null || ch.wash) return Double.POSITIVE_INFINITY;
        double ww = effWetWidth(ch);
        if (ww <= 0.0) return Double.POSITIVE_INFINITY;
        double base = ch.dist / Math.max(1.0, ch.width);
        if (ch.wetWidth >= 0.0) {
            double wRef = Math.max(1.0, ch.width);
            double dryFrac = Math.max(0.0, Math.min(1.0, 1.0 - ww / wRef));
            base += 2.5 * dryFrac;
        }
        return base;
    }

    /** Wave 4E (Branch 8): 常流大河规模尺度 ∈ [0, 1]（0=小溪/干床，1=宽 20+ 半宽超级大河，供冲积廊道地下水增湿缩放）。 */
    public static double perennialRiverScale(double x, double z) {
        Channel ch = effectiveChannel(ChannelNetwork.channelAt(HydroState.state(), x, z));
        if (ch == null || ch.wash) return 0.0;
        double ww = effWetWidth(ch);
        if (ww <= 0.0) return 0.0;
        return HydroState.sstep01((ww - 4.5) / 14.5);
    }

    /**
     * Wave 4H: 单向前向常流河冲积廊道微气候几何查询（无常流河或距水缘 >= 98 格 O(1) 早退，零堆分配）：
     * out4 = {edgeDist(格), wetWidth(格), riverScale(0..1), riverLevel(格)}。
     */
    public static boolean riverMicroclimateAt(double x, double z, double hSurf, double[] out4) {
        State st = MacroHydro.STATE;
        if (st == null) return false;
        Channel ch = ChannelNetwork.channelAt(st, x, z);
        if (ch == null) return false;
        double bestScore = -1.0;
        double bestEdge = Double.POSITIVE_INFINITY, bestWw = 0.0, bestScale = 0.0, bestLv = Double.NaN;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash) continue;
            double ww = effWetWidth(c);
            if (ww <= 0.0) continue;
            double scale = HydroState.sstep01((ww - 4.5) / 14.5);
            double maxReach = 18.0 + 78.0 * scale;
            double waterHalfW = Math.max(ww, c.slackMaxW);
            double edgeDist = Math.max(0.0, c.dist - waterHalfW);
            if (edgeDist >= maxReach) continue;
            double lv = effWaterSurf(c);
            double score = (1.0 - edgeDist / maxReach) * (0.45 + 0.55 * scale);
            if (score > bestScore) {
                bestScore = score;
                bestEdge = edgeDist;
                bestWw = ww;
                bestScale = scale;
                bestLv = lv;
            }
        }
        if (bestScore <= 0.0 || !Double.isFinite(bestLv)) return false;
        out4[0] = bestEdge;
        out4[1] = bestWw;
        out4[2] = bestScale;
        out4[3] = bestLv;
        return true;
    }

    static double h1(double[] box, double x, double z) {
        if (box[0] == Double.NEGATIVE_INFINITY) box[0] = MacroClimate.smoothedHeight(x, z);
        else if (Double.isNaN(box[0])) box[0] = HydroState.preHydroHeight(x, z);
        return box[0];
    }

    /** 0080n 近海河面压向海平面（连续映射：(63,64] → 63，(64,65] → 63..65）。方块世界里水位 63.0x 的河面要占满 y63 一格，
     *  比海面（y62）高一格——河口处这一格河水挨着海，装饰阶段给海列加盖、水漫过盖子 → 悬空水（0080n 实测 9 列，蜿蜒河道过海岸线
     *  的位置与水位沿程插值到 63 的位置不再重合）。压平后最后一段与海齐平，一格落差挪到上游成普通跌水坎。 */
    public static double seaSnap(double l) {
        return l > SEA && l < SEA + 2 ? SEA + 2 * Math.max(0, l - SEA - 1) : l;
    }

    static double seaSnapFor(double l, double seaFloor) {
        return seaFloor < SEA - 0.5 ? l : seaSnap(l);
    }

    /**
     * 0080m 三角洲汊道：大河（q ≥ DELTA_Q）入海段在段中点分出左右两条汊道，各偏 DELTA_ANG 弧度、同样向海展宽、水位落到海平面。
     * 用户"河流的入海口应该变宽，而且可能形成三角洲"。三角洲平原由 W4 沉积层堆出（略高于海面），
     * 这里只在大河建设型平缓河口（q >= 28，无悬崖/低波浪溺谷/非峡湾）派生 1–2 条主分流弯曲汊道（taper 6），
     * 巨型大河（q >= 65）在较长主汊上再分出 1–2 条次级子汊。每条汊道须严格通过无悬崖、入开阔海、无回爬及零交叉校验。
     */
    record DeltaCand(double sx, double sz, double mx, double mz, double ex, double ez,
                             int outCx, int outCz, double ls, Poly poly, double seaLen, double cosTheta) {}

    /**
     * 0080m / 沿程流量守恒版 三角洲分汊：收紧为高产沙巨河（qMouth >= DELTA_Q=40、sedFlux >= 20、低波浪/弱潮汐河口）才分汊，
     * 绝大多数河流保持干净单口入海；分汊按入海比降与顺直度 w_i ∝ L_i^(-1/2)·max(0.35, cosθ_i) 物理分水（严格 ΣQ_i = Q_分汊），
     * 主干在 tApex、主汊在 tSub 均以对称平滑负台阶扣除实发子汊流量并压低主干喇叭口。
     */
    static void addCurvedDeltaBranches(State st, java.util.List<Piece> list, int mIdx,
                                               double p0x, double p0z, double p1x, double p1z, double p2x, double p2z,
                                               double l0, double l1, double l2, double q0, double q1, double qOut,
                                               double est, boolean wash, HCell c, double[] jn) {
        Piece mainPc = (mIdx >= 0 && mIdx < list.size()) ? list.get(mIdx) : null;
        if (DELTA_BRANCHES_OFF || wash || est != EST_SEA || mainPc == null || mainPc.offshore) return;
        if (Double.isNaN(mainPc.tMouth) || mainPc.mouth == null) return;
        double qMouth = Math.max(0.0, MeanderEngine.qAt(mainPc.tMouth, q0, q1, qOut, jn));
        if (qMouth < DELTA_Q || mainPc.sedFlux < 18.0) return;

        double[] mo = mainPc.mouth;
        double waveE = com.wegener.erosion.CoastalDynamics.mouthWaveEnergy(mo[0], mo[1], mo[2], mo[3]);
        if (waveE >= 0.62) return;
        double sedNorm = HydroState.sstep01((mainPc.sedFlux - 12.0) / 83.0);
        double estuaryW = HydroState.sstep01((waveE - 0.32) / 0.40) * (1.0 - 0.65 * sedNorm);
        if (estuaryW >= 0.42) return;

        double hMo = HydroState.preHydroHeight(mo[0], mo[1]);
        if (hMo > WET_SEA) return;
        double fj = ChannelNetwork.computeFjord(mainPc, mo[0], mo[1], SEA, hMo, false);
        if (fj >= 0.25) return;
        if (mainPc.seaCliffW >= 0.20) return;

        Poly parentPl = mainPc.pl;
        double[] apexCands = {
            Math.max(0.06, mainPc.tMouth - 0.24),
            Math.max(0.06, mainPc.tMouth - 0.16),
            Math.max(0.06, mainPc.tMouth - 0.10),
            Math.max(0.06, mainPc.tMouth - 0.30)
        };
        double tApex = Double.NaN;
        double[] sp = null;
        double qFork = 0.0;
        double ls = SEA + 0.5;
        double ux = 0.0, uz = 0.0;
        java.util.List<DeltaCand> candPrims = null;
        java.util.List<Poly> extraBlocked = null;
        for (double tc : apexCands) {
            double[] candSp = MeanderEngine.polyAt(parentPl, tc);
            double[] rCand = ChannelNetwork.unwarp(st, candSp[0], candSp[1]);
            double hCand = HydroState.preHydroHeight(rCand[0], rCand[1]);
            if (hCand < SEA - 0.5 || hCand >= SEA + 8.5) continue;
            double qF = Math.max(0.0, MeanderEngine.qAt(tc, q0, q1, qOut, jn));
            if (qF < 20.0) continue;
            double lsCand = ChannelNetwork.quadLevel(l0, l1, l2, tc);
            if (Double.isNaN(lsCand)) lsCand = SEA + 0.5;
            double[] mp = MeanderEngine.polyAt(parentPl, mainPc.tMouth);
            double vx = mp[0] - candSp[0], vz = mp[1] - candSp[1];
            double vl = HydroState.hypotFast(vx, vz);
            if (vl < 25.0) {
                vx = parentPl.xs[parentPl.xs.length - 1] - candSp[0];
                vz = parentPl.zs[parentPl.zs.length - 1] - candSp[1];
                vl = HydroState.hypotFast(vx, vz);
            }
            if (vl < 1e-6) continue;
            double uxCand = vx / vl, uzCand = vz / vl;
            double baseLen = Math.max(145.0, Math.min(280.0, Math.max(vl * 1.1, HydroState.hypotFast(p2x - candSp[0], p2z - candSp[1]) * 0.95)));
            java.util.List<DeltaCand> tryPrims = new java.util.ArrayList<>(2);
            java.util.List<Poly> tryBlocked = new java.util.ArrayList<>(4);
            double qEstPrim = qF * 0.28;
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                DeltaCand cand = findDeltaBranchCandidate(st, list, tryBlocked, mainPc, parentPl, tc,
                    candSp[0], candSp[1], lsCand, uxCand, uzCand, baseLen, sgn, qEstPrim, c, true);
                if (cand != null) {
                    tryPrims.add(cand);
                    tryBlocked.add(cand.poly());
                }
            }
            if (!tryPrims.isEmpty()) {
                tApex = tc;
                sp = candSp;
                qFork = qF;
                ls = lsCand;
                ux = uxCand;
                uz = uzCand;
                candPrims = tryPrims;
                extraBlocked = tryBlocked;
                break;
            }
        }
        if (sp == null || candPrims == null || candPrims.isEmpty()) return;

        double mainRemLen = Math.max(20.0, parentPl.arcLen * Math.max(0.05, mainPc.tMouth - tApex));
        double wMain = Math.pow(mainRemLen, -0.5);
        double wSum = wMain;
        double[] wP = new double[candPrims.size()];
        for (int i = 0; i < candPrims.size(); i++) {
            DeltaCand cp = candPrims.get(i);
            wP[i] = Math.pow(Math.max(20.0, cp.seaLen()), -0.5) * Math.max(0.35, cp.cosTheta());
            wSum += wP[i];
        }
        double[] qPrim = new double[candPrims.size()];
        double qDeductMain = 0.0;
        for (int i = 0; i < candPrims.size(); i++) {
            qPrim[i] = qFork * (wP[i] / wSum);
            qDeductMain += qPrim[i];
        }

        int subCount = 0;
        for (int pi = 0; pi < candPrims.size(); pi++) {
            DeltaCand cp = candPrims.get(pi);
            double qPi = qPrim[pi];
            double[] primJn = null;
            if (qMouth >= 80.0 && subCount < 2 && cp.poly().arcLen >= 145.0 && qPi >= 14.0) {
                double tSub = 0.42;
                double[] subP = MeanderEngine.polyAt(cp.poly(), tSub);
                double[] rSub = ChannelNetwork.unwarp(st, subP[0], subP[1]);
                double hSub = HydroState.preHydroHeight(rSub[0], rSub[1]);
                if (hSub >= SEA - 0.5 && hSub < SEA + 4.5) {
                    double[] subNext = MeanderEngine.polyAt(cp.poly(), Math.min(1.0, tSub + 0.05));
                    double svx = subNext[0] - subP[0], svz = subNext[1] - subP[1];
                    double svl = HydroState.hypotFast(svx, svz);
                    if (svl >= 1e-6) {
                        double crossSide = ux * svz - uz * svx;
                        int subSgn = crossSide >= 0 ? 1 : -1;
                        double subLs = ChannelNetwork.quadLevel(cp.ls(), 0.5 * (cp.ls() + SEA), SEA, tSub);
                        DeltaCand subCand = findDeltaBranchCandidate(st, list, extraBlocked, mainPc, cp.poly(), tSub,
                            subP[0], subP[1], subLs, svx / svl, svz / svl,
                            Math.max(115.0, cp.poly().arcLen * 0.68), subSgn, qPi * 0.35, c, false);
                        if (subCand != null) {
                            double primRemLen = Math.max(20.0, Math.max(cp.seaLen(), cp.poly().arcLen) * (1.0 - tSub));
                            double wPrimRem = Math.pow(primRemLen, -0.5);
                            double wSub = Math.pow(Math.max(20.0, subCand.seaLen()), -0.5) * Math.max(0.35, subCand.cosTheta());
                            double qSub = qPi * (wSub / (wPrimRem + wSub));
                            primJn = new double[]{tSub, -qSub};
                            extraBlocked.add(subCand.poly());
                            ChannelNetwork.addPiece(st, mainPc.ownerCx, mainPc.ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, subCand.outCx(), subCand.outCz(),
                                list, subCand.sx(), subCand.sz(), subCand.mx(), subCand.mz(), subCand.ex(), subCand.ez(),
                                subCand.ls(), 0.5 * (subCand.ls() + SEA), SEA, qSub, qSub, qSub,
                                false, c, EST_SEA * 0.35, 6, null, false, false, false, false, false, false, true, subCand.poly());
                            subCount++;
                        }
                    }
                }
            }
            ChannelNetwork.addPiece(st, mainPc.ownerCx, mainPc.ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, cp.outCx(), cp.outCz(),
                list, cp.sx(), cp.sz(), cp.mx(), cp.mz(), cp.ex(), cp.ez(),
                cp.ls(), 0.5 * (cp.ls() + SEA), SEA, qPi, qPi, qPi,
                false, c, EST_SEA * 0.35, 6, primJn, false, false, false, false, false, false, true, cp.poly());
        }

        double[] updatedJn;
        if (jn == null || jn.length == 0) {
            updatedJn = new double[]{tApex, -qDeductMain};
        } else {
            updatedJn = new double[jn.length + 2];
            System.arraycopy(jn, 0, updatedJn, 0, jn.length);
            updatedJn[jn.length] = tApex;
            updatedJn[jn.length + 1] = -qDeductMain;
        }
        Piece rebuiltMain = new Piece(st, mainPc.ownerCx, mainPc.ownerCz, mainPc.inCx, mainPc.inCz, mainPc.outCx, mainPc.outCz,
            mainPc.p0x, mainPc.p0z, mainPc.p1x, mainPc.p1z, mainPc.p2x, mainPc.p2z,
            mainPc.l0, mainPc.l1, mainPc.l2, mainPc.q0, mainPc.q1, mainPc.q2,
            mainPc.wash, mainPc.c, mainPc.est, mainPc.taper, updatedJn, false, mainPc.isHead, mainPc.losingEnd, false,
            mainPc.headTaperWidth, mainPc.washTermEnd, true, mainPc.pl);
        list.set(mIdx, rebuiltMain);
    }

    static DeltaCand findDeltaBranchCandidate(State st, java.util.List<Piece> list, java.util.List<Poly> extraBlocked,
                                                      Piece mainPc, Poly forkParentPl, double forkParentT, double sx, double sz, double ls,
                                                      double ux, double uz, double baseLen, int sgn, double qApprox, HCell c, boolean primary) {
        double[] fTan = MeanderEngine.polyTangentAt(forkParentPl, forkParentT);
        double bx = (fTan != null && HydroState.hypotFast(fTan[0], fTan[1]) > 1e-6) ? fTan[0] : ux;
        double bz = (fTan != null && HydroState.hypotFast(fTan[0], fTan[1]) > 1e-6) ? fTan[1] : uz;
        final double[] angs = primary ? new double[]{0.38, 0.52, 0.26, 0.65} : new double[]{0.34, 0.48, 0.24};
        final double[] scales = {1.0, 1.28, 1.60, 1.95};
        final double[] bows = {0.14, 0.08, 0.04};
        for (double ang : angs) {
            double a = sgn * ang;
            double ca = Math.cos(a), sa = Math.sin(a);
            double dx = bx * ca - bz * sa, dz = bx * sa + bz * ca;
            double px = -dz, pz = dx;
            for (double f : scales) {
                double dist = baseLen * f;
                double ex = sx + dx * dist, ez = sz + dz * dist;
                double[] rEndPre = ChannelNetwork.unwarp(st, ex, ez);
                if (MacroTerrain.height(rEndPre[0], rEndPre[1]) >= SEA - 1.5 || !InlandBasins.isOpenOceanAt(rEndPre[0], rEndPre[1])) {
                    continue;
                }
                int outCx = HydroState.cellX(ex), outCz = HydroState.cellZ(ez);
                for (double bow : bows) {
                    double mx = 0.5 * (sx + ex) + px * (sgn * bow * dist);
                    double mz = 0.5 * (sz + ez) + pz * (sgn * bow * dist);
                    Poly cand = MeanderEngine.poly(st, sx, sz, mx, mz, ex, ez, qApprox, qApprox, qApprox, EST_SEA * 0.35, false, c.q, 6, null,
                        mainPc.ownerCx, mainPc.ownerCz, Integer.MIN_VALUE, Integer.MIN_VALUE, outCx, outCz);
                    if (!isValidDeltaPoly(st, cand, list, extraBlocked, mainPc, forkParentPl)) continue;
                    double seaLen = deltaSeaEntryLength(st, cand);
                    double cdx = ex - sx, cdz = ez - sz;
                    double cl = Math.max(1e-6, HydroState.hypotFast(cdx, cdz));
                    double cosTheta = (bx * cdx + bz * cdz) / cl;
                    return new DeltaCand(sx, sz, mx, mz, ex, ez, outCx, outCz, ls, cand, seaLen, cosTheta);
                }
            }
        }
        return null;
    }

    static double deltaSeaEntryLength(State st, Poly cand) {
        double len = 0.0;
        for (int i = 1; i < cand.xs.length; i++) {
            len += HydroState.hypotFast(cand.xs[i] - cand.xs[i - 1], cand.zs[i] - cand.zs[i - 1]);
            double[] r = ChannelNetwork.unwarp(st, cand.xs[i], cand.zs[i]);
            if (MacroTerrain.height(r[0], r[1]) < SEA - 1.5 && InlandBasins.isOpenOceanAt(r[0], r[1])) {
                return Math.max(20.0, len);
            }
        }
        return Math.max(20.0, cand.arcLen);
    }

    static boolean isValidDeltaPoly(State st, Poly cand, java.util.List<Piece> list, java.util.List<Poly> extraBlocked,
                                            Piece mainPc, Poly forkParentPl) {
        int n = cand.xs.length;
        if (n < 4) return false;
        double[] rEnd = ChannelNetwork.unwarp(st, cand.xs[n - 1], cand.zs[n - 1]);
        if (MacroTerrain.height(rEnd[0], rEnd[1]) >= SEA - 1.5 || !InlandBasins.isOpenOceanAt(rEnd[0], rEnd[1])) return false;
        boolean seenSea = false, seenLandAfterSea = false;
        for (int i = 0; i < n; i++) {
            double[] r = ChannelNetwork.unwarp(st, cand.xs[i], cand.zs[i]);
            double h = HydroState.preHydroHeight(r[0], r[1]);
            if (h >= SEA + 5.0) return false;
            boolean seaPt = h < SEA - 1.5 && InlandBasins.isOpenOceanAt(r[0], r[1]);
            if (!seenSea && seaPt) seenSea = true;
            else if (seenSea && !seenLandAfterSea && h >= 64.5) seenLandAfterSea = true;
            else if (seenLandAfterSea && seaPt) return false;
        }
        if (!seenSea) return false;
        double minMouthSep = Double.POSITIVE_INFINITY;
        for (int i = n / 2; i < n; i++) {
            double[] d = MeanderEngine.closestOnPolyVec(mainPc.pl, cand.xs[i], cand.zs[i]);
            if (d[0] < minMouthSep) minMouthSep = d[0];
        }
        if (minMouthSep < 22.0) return false;
        for (Piece other : list) {
            if (deltaCrossesPoly(cand, other.pl, other.pl == forkParentPl)) return false;
        }
        for (Poly ep : extraBlocked) {
            if (deltaCrossesPoly(cand, ep, ep == forkParentPl)) return false;
        }
        if (mainPc.pl != forkParentPl && deltaCrossesPoly(cand, mainPc.pl, false)) return false;
        int ncx0 = HydroState.cellX(cand.minX) - 1, ncx1 = HydroState.cellX(cand.maxX) + 1;
        int ncz0 = HydroState.cellZ(cand.minZ) - 1, ncz1 = HydroState.cellZ(cand.maxZ) + 1;
        for (int ncz = ncz0; ncz <= ncz1; ncz++) {
            for (int ncx = ncx0; ncx <= ncx1; ncx++) {
                if (ncx == mainPc.ownerCx && ncz == mainPc.ownerCz) continue;
                Piece[] nbPcs = st.cellPieces.get(HydroState.key(ncx, ncz));
                if (nbPcs == null) nbPcs = ChannelNetwork.buildCellPieces(st, ncx, ncz, false);
                for (Piece nb : nbPcs) {
                    if (nb.taper == 6 || nb.pl == null) continue;
                    if (cand.maxX < nb.pl.minX || cand.minX > nb.pl.maxX || cand.maxZ < nb.pl.minZ || cand.minZ > nb.pl.maxZ) continue;
                    if (deltaCrossesPoly(cand, nb.pl, false)) return false;
                }
            }
        }
        return true;
    }

    static boolean deltaCrossesPoly(Poly branch, Poly other, boolean sharesForkStart) {
        double[] bx = branch.xs, bz = branch.zs;
        double[] tx = other.xs, tz = other.zs;
        for (int j = 0; j < bx.length - 1; j++) {
            for (int i = 0; i < tx.length - 1; i++) {
                double[] uv = MeanderEngine.segIntersectParam(bx[j], bz[j], bx[j + 1], bz[j + 1], tx[i], tz[i], tx[i + 1], tz[i + 1]);
                if (uv != null) {
                    double hx = bx[j] + (bx[j + 1] - bx[j]) * uv[0];
                    double hz = bz[j] + (bz[j + 1] - bz[j]) * uv[0];
                    if ((j == 0 && HydroState.hypotFast(hx - bx[0], hz - bz[0]) <= 3.0)
                            || (i == 0 && HydroState.hypotFast(hx - tx[0], hz - tz[0]) <= 3.0)) continue;
                    return true;
                }
            }
        }
        return false;
    }

    /** 0080n 谷底半宽（量到平滑中线）：蜿蜒带 + 湿槽 + 岸 + 泛滥平原。 */
    static double floorHalfWidth(Channel ch) {
        double vw = ch.vwidth > 0 ? ch.vwidth : ch.width;
        return ch.belt + Math.max(1.0, vw) + BANK_W * 4 + FP_W * vw;
    }

    static double valleyHalfWidth(Channel ch, double h1) {
        if (ch.fj >= 1) return valleyHalfWidthFjord(ch, h1);
        if (ch.fj <= 0) return valleyHalfWidthRiver(ch, h1);
        double vr = valleyHalfWidthRiver(ch, h1);
        double vf = valleyHalfWidthFjord(ch, h1);
        return vr + (vf - vr) * ch.fj;
    }

    /** 0080g：冰川槽谷宽，平底宽度不随切深变（使用平滑基宽 vw，免受局部瀑布潭脉宽突变影响）。 */
    static double valleyHalfWidthFjord(Channel ch, double h1) {
        double vw = ch.vwidth > 0 ? ch.vwidth : ch.width;
        double lv = Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel;
        double minHalf = FJORD_MIN_HALF + (34.0 - FJORD_MIN_HALF) * HydroState.sstep01((lv - (SEA + 36)) / 20.0);
        return Math.min(VALLEY_MAX, ch.belt + Math.max(vw + vw * 2.2 + Math.max(ch.depth / 0.649, Math.max(0, h1 - lv) / 0.45), minHalf));
    }

    /** 保障河谷平底不超过总谷半宽并恒留最小谷坡宽度，避免贴近 VALLEY_MAX 时跳过斜坡形成竖直断崖。 */
    static double clampFloorHalfWidth(double fpW, double valleyW, double cut) {
        double minSlope = cut > 0 ? Math.min(valleyW * 0.58, Math.max(PLAIN_RUN * HydroState.sstep01(cut / 1.5), cut / 0.62)) : 2.0;
        return Math.min(fpW, Math.max(0.0, valleyW - Math.max(2.0, minSlope)));
    }

    static double valleyHalfWidthRiver(Channel ch, double h1) {
        double rawFpW = floorHalfWidth(ch);
        double cut = Math.max(0, h1 - (Double.isNaN(ch.vlevel) ? ch.level : ch.vlevel) - FP_RISE * ch.relief);
        double k = canyon(ch, cut);
        double slope = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * k;
        double slopeW = Math.max(2, Math.max(cut / slope, PLAIN_RUN * HydroState.sstep01(cut / 1.5)));
        double baseSea = Math.min(SEA, ch.level);
        double wallRamp = HydroState.sstep01((h1 - baseSea - 1.0) / 3.0);
        double deepShrinkW = HydroState.sstep01((cut - 12.0) / 32.0) * (1.0 - ch.fj) * wallRamp;
        double vwUse = ch.vwidth > 0 ? ch.vwidth : Math.max(1.0, ch.width);
        double tightFpW = Math.min(rawFpW, ch.belt * (1.0 - 0.85 * deepShrinkW)
            + Math.max(1.0, ch.width) + BANK_W * 4 + (1.0 - 0.70 * deepShrinkW) * FP_W * vwUse);
        double effFpW = rawFpW + (tightFpW - rawFpW) * deepShrinkW;
        double meanderSafeW = ch.belt + Math.max(1.0, vwUse) + BANK_W * 4 + Math.min(slopeW, PLAIN_RUN);
        double vwMax = ch.wash ? WASH_VALLEY_MAX
            : (ch.valleyMorph > 0.0 ? VALLEY_MAX + (WASH_VALLEY_MAX - VALLEY_MAX) * ch.valleyMorph : VALLEY_MAX);
        double baseVw = Math.min(vwMax, Math.min(rawFpW + slopeW, Math.max(effFpW + slopeW, meanderSafeW)));
        if (!ch.wash) {
            double lv = Double.isFinite(ch.embankLevel) ? ch.embankLevel
                : (Double.isFinite(ch.level) ? ch.level : ch.vlevel);
            if (Double.isFinite(lv) && h1 < lv && lv > SEA + 0.5) {
                double ww = Math.max(1.0, ch.width);
                double depLv = lv - h1;
                double embW = Math.max(ww, ch.slackMaxW) + 8.0 + Math.min(92.0, 5.5 * depLv);
                if (embW > baseVw) {
                    double lvFade = HydroState.sstep01((lv - (SEA + 0.5)) / 0.5);
                    double embGate = lvFade * (ch.slackMaxW > ww ? 1.0 : HydroState.sstep01(depLv / 0.25));
                    baseVw = Math.min(vwMax, baseVw + (embW - baseVw) * embGate);
                }
            }
        }
        return baseVw;
    }

    /** 探针钩子（W3 门禁/渲染）：所在粗格水文 [dir, q, level, river(1/0), lake, dry, outlet]。 */
    public static double[] cellInfo(double x, double z) {
        State st = HydroState.state();
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        HCell c = HydroSolver.cell(st, cx, cz);
        // 0069 B′：湖面一律取**纯函数** fillLevel（存储值只是兜底）——避免"先入库的旧水位"残留
        double lvl = (c.river && !c.wash) ? HydroSolver.cellLevelPass2(st, cx, cz) : c.level;
        if (c.lake) {
            lvl = c.dryLake ? HydroSolver.fillLevel(st, cx, cz) : MacroLakes.lakeLevelOf(st, cx, cz);
        }
        return new double[] {c.dir, c.q, Double.isNaN(lvl) ? Double.NaN : lvl,
            c.river ? 1 : 0, c.lake ? 1 : 0, c.dryLake ? 1 : 0, c.outlet ? 1 : 0};
    }

    /** 0125 供 Geology.baseWindow 查询粗格侵蚀基准面：海格返回 SEA (63.0)，流量 ≥ minQ 的常流河格返回其河道水位，其余返回 NaN（免为非主干河/坡面格追解整条下游河链与反解河床）。 */
    public static double majorBaseLevel(int cx, int cz, double minQ) {
        State st = HydroState.state();
        HCell cached = st.cells.get(HydroState.key(cx, cz));
        if (cached != null) {
            if (cached.dir == -1) return SEA;
            return (cached.river && cached.q >= minQ) ? HydroSolver.cellLevelPass2(st, cx, cz) : Double.NaN;
        }
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA) return SEA;
        if (!HydroSolver.drainsRaw(st, cx, cz) && MacroLakes.isLakeCell(st, cx, cz, h, HydroSolver.fillLevel(st, cx, cz))) return Double.NaN;
        if (HydroSolver.flow(st, cx, cz) < minQ) return Double.NaN;
        HCell c = HydroSolver.cell(st, cx, cz);
        if (c.dir == -1) return SEA;
        return (c.river && c.q >= minQ) ? HydroSolver.cellLevelPass2(st, cx, cz) : Double.NaN;
    }

    /** 0132 是否海格或湖格（不触发下游河链与流量求解；Creeks 建格/干沟预筛用）。 */
    public static boolean isSeaOrLakeCell(double x, double z) {
        State st = HydroState.state();
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        HCell c = st.cells.get(HydroState.key(cx, cz));
        if (c != null) return c.dir == -1 || c.lake;
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA) return true;
        if (HydroSolver.drainsRaw(st, cx, cz)) return false;
        if (MacroLakes.isLakeCell(st, cx, cz, h, HydroSolver.fillLevel(st, cx, cz))) return true;
        return HydroSolver.d8(st, cx, cz, h) < 0;
    }

    /** 0132 粗格 D8 流向（−1 海，−2 湖/无去向，0..7 邻格方向——不触发上游汇水区与下游河链求解）。 */
    public static int cellDir(double x, double z) {
        State st = HydroState.state();
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        HCell c = st.cells.get(HydroState.key(cx, cz));
        if (c != null) return c.dir;
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA) return -1;
        if (!HydroSolver.drainsRaw(st, cx, cz) && MacroLakes.isLakeCell(st, cx, cz, h, HydroSolver.fillLevel(st, cx, cz))) return -2;
        int d = HydroSolver.d8(st, cx, cz, h);
        return d < 0 ? -2 : d;
    }

    /** 探针：本列河槽（null=无）。 */
    public static Object channelAtPublic(double x, double z) {
        return ChannelNetwork.channelAt(HydroState.state(), x, z);
    }

    /** 0080g：河谷权重（1 = 河谷内，0 = 谷外；0.6–1.0 倍谷宽之间平滑过渡）。侵蚀层 talus 用它连续地避开河谷壁，
     *  取代原先"±300 格探到水即整列跳过"的硬开关（相邻列一跳一不跳 → 6–7 格台阶）。谷宽处与"无河槽"连续衔接。 */
    public static double valleyWeight(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null || ch.norm >= 1.0) return 0.0;
        double maxW = 0.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm >= 1.0) continue;
            double vnW = 1.0 - HydroState.rampC1((c.norm - 0.30) / 0.70);
            double wCh = Math.max(1.0, c.width);
            double red = Math.max(0.0, c.dist - wCh);
            double distW = 1.0 - HydroState.rampC1((red - 16.0) / 88.0);
            double wc = Math.min(vnW, distW);
            if (!c.wash && c.dist < wCh + 2.0) {
                double capProt = (1.0 - HydroState.sstep01((c.dist - wCh) / 2.0))
                    * (1.0 - HydroState.sstep01((c.norm - 0.85) / 0.15));
                if (capProt > wc) wc = capProt;
            }
            if (wc > maxW) maxW = wc;
        }
        return maxW;
    }

    /** 0132 有水河槽预筛：先查点是否在最大湿宽 + extraReach 外接框内，再查到折线段的精确距离。 */
    static boolean mayHitWetChannel(State st, double x, double z, double extraReach) {
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(x), HydroState.cellZ(z));
        return mayHitWetChannelInWin(x, z, win, extraReach);
    }

    static boolean piecePolylineWithin(Piece pc, double wx, double wz, double extraReach) {
        if (pc.wash) return false;
        Poly pl = pc.pl;
        double r = Math.max(pc.wMax, pc.wetReach0) + extraReach;
        double bx = Math.max(0.0, Math.max(pl.minX - wx, wx - pl.maxX));
        double bz = Math.max(0.0, Math.max(pl.minZ - wz, wz - pl.maxZ));
        double r2 = r * r;
        if (bx * bx + bz * bz > r2) return false;
        double[] xs = pl.xs, zs = pl.zs, invSl2 = pl.invSl2;
        int nSeg = xs.length - 1;
        double[] cMinX = pl.cMinX, cMaxX = pl.cMaxX, cMinZ = pl.cMinZ, cMaxZ = pl.cMaxZ;
        for (int g = 0, chunks = pl.chunks; g < chunks; g++) {
            if (wx < cMinX[g] - r || wx > cMaxX[g] + r || wz < cMinZ[g] - r || wz > cMaxZ[g] + r) continue;
            int k0 = g * POLY_CHUNK, k1 = Math.min(nSeg, k0 + POLY_CHUNK);
            for (int k = k0; k < k1; k++) {
                double ax = xs[k], az = zs[k], ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
                double isl2 = invSl2[k];
                double t = (isl2 <= 0.0 || isl2 > 1e12) ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * isl2));
                double dx = wx - (ax + t * ex), dz = wz - (az + t * ez);
                if (dx * dx + dz * dz <= r2) return true;
            }
        }
        return false;
    }

    static boolean mayHitWetChannelInWin(double wx, double wz, Piece[] win, double extraReach) {
        for (Piece pc : win) {
            if (piecePolylineWithin(pc, wx, wz, extraReach)) return true;
        }
        return false;
    }

    static boolean mayHitWetChannelOrTrenchInWin(double wx, double wz, Piece[] win) {
        double hPreLazy = Double.NaN;
        for (Piece pc : win) {
            if (piecePolylineWithin(pc, wx, wz, 16.0)) return true;
            if (!pc.wash && !pc.offshore && pc.segSlope < 0.032 && piecePolylineWithin(pc, wx, wz, 124.0) && pc.hasTrenchCandidate()) {
                double lvHi = Double.NaN;
                if (Double.isFinite(pc.l0)) lvHi = pc.l0;
                if (Double.isFinite(pc.l1)) lvHi = Double.isNaN(lvHi) ? pc.l1 : Math.max(lvHi, pc.l1);
                if (Double.isFinite(pc.l2)) lvHi = Double.isNaN(lvHi) ? pc.l2 : Math.max(lvHi, pc.l2);
                if (Double.isFinite(lvHi) && lvHi > SEA + 1.5) {
                    if (Double.isNaN(hPreLazy)) hPreLazy = HydroState.preHydroHeight(wx, wz);
                    if (hPreLazy < lvHi) return true;
                }
            }
        }
        return false;
    }

    static Channel channelAtIfWetHitOrTrench(State st, double x, double z) {
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        double sx = qx4 * 0.25, sz = qz4 * 0.25;
        if (sx == x && sz == z) {
            HydroState.CMemo m = HydroState.cmemo(st);
            Piece[] win = MacroHydro.pieceSink == null ? ChannelNetwork.chunkPieces(st, m, (int) (qx4 >> 6), (int) (qz4 >> 6)) : ChannelNetwork.window(st, HydroState.cellX(sx), HydroState.cellZ(sz));
            if (win.length == 0 || !mayHitWetChannelOrTrenchInWin(sx, sz, win)) return null;
            Channel r = ChannelNetwork.channelAtUncachedWithWarp(st, sx, sz, sx, sz, win, Double.NaN);
            long k = HashKeys.of(qx4, qz4);
            Object cached = r != null ? r : HydroState.NULL_MARK;
            st.putChcol(k, cached);
            int slot = HydroState.slot128(qx4, qz4);
            m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
            return r;
        }
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (!mayHitWetChannelOrTrenchInWin(x, z, win)) return null;
        return ChannelNetwork.channelAt(st, x, z);
    }

    static Channel channelAtIfWetHit(State st, double x, double z, double extraReach) {
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        double sx = qx4 * 0.25, sz = qz4 * 0.25;
        if (sx == x && sz == z) {
            HydroState.CMemo m = HydroState.cmemo(st);
            Piece[] win = MacroHydro.pieceSink == null ? ChannelNetwork.chunkPieces(st, m, (int) (qx4 >> 6), (int) (qz4 >> 6)) : ChannelNetwork.window(st, HydroState.cellX(sx), HydroState.cellZ(sz));
            if (win.length == 0 || !mayHitWetChannelInWin(sx, sz, win, extraReach)) return null;
            Channel r = ChannelNetwork.channelAtUncachedWithWarp(st, sx, sz, sx, sz, win, Double.NaN);
            long k = HashKeys.of(qx4, qz4);
            Object cached = r != null ? r : HydroState.NULL_MARK;
            st.putChcol(k, cached);
            int slot = HydroState.slot128(qx4, qz4);
            m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
            return r;
        }
        if (!mayHitWetChannel(st, x, z, extraReach)) return null;
        return ChannelNetwork.channelAt(st, x, z);
    }

    /** 0132 小溪汇入大河查询（带湿槽包围盒+折线预筛，非河槽附近免走 full channelAt）。 */
    public static double channelJoinLevel(double x, double z, double extraReach) {
        State st = HydroState.state();
        long qx4 = (long) Math.floor(x * 4.0), qz4 = (long) Math.floor(z * 4.0);
        HydroState.CMemo m = HydroState.cmemo(st);
        int slot = HydroState.slot128(qx4, qz4);
        Object mc = m.chV[slot];
        Channel ch;
        if (mc != null && m.chQx[slot] == qx4 && m.chQz[slot] == qz4) {
            if (mc instanceof HydroState.NullMark) return Double.NaN;
            ch = (Channel) mc;
        } else {
            if (MacroHydro.pieceSink == null && ChannelNetwork.chunkPieces(st, m, (int) (qx4 >> 6), (int) (qz4 >> 6)).length == 0) {
                m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = HydroState.NULL_MARK;
                return Double.NaN;
            }
            Object cached = st.getChcol(HashKeys.of(qx4, qz4));
            if (cached != null) {
                m.chQx[slot] = qx4; m.chQz[slot] = qz4; m.chV[slot] = cached;
                if (cached instanceof HydroState.NullMark) return Double.NaN;
                ch = (Channel) cached;
            } else {
                if (extraReach <= 16.0) {
                    ch = channelAtIfWetHitOrTrench(st, x, z);
                } else {
                    ch = channelAtIfWetHit(st, x, z, extraReach);
                    if (ch == null) ch = channelAtIfWetHitOrTrench(st, x, z);
                }
            }
        }
        double bestInW = Double.POSITIVE_INFINITY;
        double bestNear = Double.POSITIVE_INFINITY;
        double bed = Double.NaN;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash || c.endFade <= 0.05) continue;
            double ww = effWetWidth(c);
            if (ww <= 0.0) continue;
            boolean inMain = c.dist < ww;
            boolean inSlack = !inMain && c.slackMaxW > ww && c.dist < c.slackMaxW;
            double reachBase = (c.enclosedTrench && c.slackMaxW > ww) ? c.slackMaxW : ww;
            boolean inNear = !inMain && !inSlack && extraReach > 0.0 && c.dist <= reachBase + extraReach;
            if (!inMain && !inSlack && !inNear) continue;
            double surf = effWaterSurf(c);
            if (!Double.isFinite(surf)) continue;
            if (inMain || inSlack) {
                if (Double.isNaN(bed)) bed = finalHeight(st, x, z);
                if (inMain && c.islandCore > 0.0 && bed >= surf) continue;
                double maxDepthTol = c.enclosedTrench ? (c.depth + 13.0) : Math.max(c.depth + 3.0, 14.5);
                if (surf - bed > maxDepthTol) continue;
                boolean wetHit = inMain ? (bed < surf) : (bed < surf - (c.enclosedTrench ? 0.0 : 0.15));
                if (wetHit) {
                    if (surf < bestInW) bestInW = surf;
                } else if (extraReach > 0.0 && c.dist <= reachBase + extraReach) {
                    if (surf < bestNear) bestNear = surf;
                }
            } else if (surf < bestNear) {
                bestNear = surf;
            }
        }
        if (bestInW < Double.POSITIVE_INFINITY) return bestInW;
        return bestNear < Double.POSITIVE_INFINITY ? bestNear : Double.NaN;
    }

    static double effWetWidth(Channel c) {
        return c.wetWidth >= 0.0 ? c.wetWidth : Math.max(1.0, c.width);
    }

    static double effWaterSurf(Channel c) {
        return Double.isNaN(c.waterSurf) ? c.level : c.waterSurf;
    }

    /** 在可能存在干/湿或干支流重叠河段时，优先返回实际含水且最贴近中心线的主槽；无含水槽再选边线最近者。 */
    static Channel effectiveChannel(Channel ch) {
        if (ch == null) return null;
        Channel bestInWater = null;
        double bestInWaterKey = Double.POSITIVE_INFINITY;
        Channel bestClosest = null;
        double bestClosestKey = Double.POSITIVE_INFINITY;
        boolean bestClosestWet = false;
        for (Channel c = ch; c != null; c = c.second) {
            double ww = (!c.wash && effWetWidth(c) > 0.0) ? effWetWidth(c) : 0.0;
            boolean isWet = ww > 0.0;
            if (isWet && c.dist < ww) {
                double key = c.dist - ww;
                if (key < bestInWaterKey) {
                    bestInWaterKey = key;
                    bestInWater = c;
                }
            }
            double ed = c.dist - (isWet ? ww : Math.max(1.0, c.width));
            if (bestClosest == null || ed < bestClosestKey - 1e-6
                    || (Math.abs(ed - bestClosestKey) <= 1e-6 && isWet && !bestClosestWet)) {
                bestClosestKey = ed;
                bestClosest = c;
                bestClosestWet = isWet;
            }
        }
        return bestInWater != null ? bestInWater : bestClosest;
    }

    /** 0064 公开河槽剖面（MacroErosion 沉积项/探针用）：[dist, width, level, depth, wash(1/0)]，无槽 null。 */
    public static double[] channelProfile(double x, double z) {
        State st = HydroState.state();
        Channel ch = effectiveChannel(ChannelNetwork.channelAt(st, x, z));
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, effWaterSurf(ch), ch.depth, (ch.wash || effWetWidth(ch) <= 0.0) ? 1 : 0, ch.shoal(st)};   // 0108 +浅滩度（点坝）
    }

    /**
     * 0.8.1 只读河流微地貌上下文（供地表涂装、河岸巨石、外弯基岩崖壁与植被河心洲共享）：
     * 不在常流湿河 {@code ww + 14} 格内返回 {@code null}，否则返回
     * {@code {dist, ww, level, shoal, segSlope, rockHard, islandCore}}（{@code ww} 含局部宽深调制与河心洲外岸冲刷展宽）。
     */
    public static double[] riverMicroContext(double x, double z) {
        State st = MacroHydro.STATE;
        if (st == null) return null;
        Channel ch = ChannelNetwork.channelAt(st, x, z);
        if (ch == null) return null;
        Channel best = null;
        double bestWw = 0.0;
        double bestKey = Double.POSITIVE_INFINITY;
        boolean bestInWater = false;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.wash) continue;
            double ww = effWetWidth(c);
            if (ww <= 0.0 || c.dist > ww + 14.0) continue;
            boolean inW = c.dist < ww;
            double key = c.dist - ww;
            if (best == null || (inW && !bestInWater)
                    || (inW == bestInWater && key < bestKey - 1e-6)) {
                best = c;
                bestWw = ww;
                bestKey = key;
                bestInWater = inW;
            }
        }
        if (best == null) return null;
        return new double[]{
            best.dist,
            bestWw,
            ElevationCap.softTopCap(effWaterSurf(best)),
            best.shoal(st),
            best.segSlope,
            best.rockHard,
            best.islandCore
        };
    }

    /** 0132 是否常流河水柱（与 WaterMask.riverWetColumn 同口径，免 double[] 分配与 shoal 计算；干河心洲上返 false）。 */
    public static boolean isRiverWetColumn(double x, double z) {
        State st = HydroState.state();
        for (Channel c = ChannelNetwork.channelAt(st, x, z); c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (c.wash || ww <= 0.0) continue;
            if (c.dist < ww) {
                if (c.islandCore <= 0.0 || finalHeight(st, x, z) < effWaterSurf(c)) return true;
                continue;
            }
            if (c.slackMaxW > ww && c.dist < c.slackMaxW) {
                double b = finalHeight(st, x, z);
                double s = effWaterSurf(c);
                double tol = c.enclosedTrench ? (c.depth + 13.0) : (c.depth + 3.0);
                double margin = c.enclosedTrench ? 0.0 : 0.15;
                if (b < s - margin && s - b <= tol) return true;
            }
        }
        return false;
    }

    /** 0135 瀑布口判定（遍历重叠河段以捕获多河汇流处的次近悬河槽）。 */
    public static boolean isFallLipColumn(double x, double z, double bed) {
        if (bed <= 62.0 && !InlandBasins.inlandSea(x, z)) return false;
        for (Channel c = ChannelNetwork.channelAt(HydroState.state(), x, z); c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (c.wash || ww <= 0.0 || c.dist > ww) continue;
            double surf = ElevationCap.softTopCap(effWaterSurf(c));
            if ((surf > 63.5 || InlandBasins.inlandSea(x, z)) && surf - bed > c.depth + 3.0) return true;
        }
        return false;
    }

    /** 活性常流河瀑布跌水陡槽柱（仅限河槽水缘 +2 格内且局部跌水坡度 >= 1.2，不豁免干岸谷壁）。 */
    public static boolean isWaterfallChuteColumn(double x, double z) {
        for (Channel c = ChannelNetwork.channelAt(HydroState.state(), x, z); c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (!c.wash && ww > 0.0 && c.dist <= ww + 2.0 && c.fallSlope >= 1.2) return true;
        }
        return false;
    }

    /** 0131 河谷/峡湾近水渐隐因子（跨前 TOP_K 相交河段平滑融合，避免主次段切换处单格起伏跃变）。 */
    public static double riverReliefFade(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null || ch.norm >= 1.0) return 1.0;
        double minF = 1.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm >= 1.0) continue;
            double wwBase = Math.max(1.0, c.width);
            double slackPad = c.slackMaxW > wwBase ? 4.0 * HydroState.sstep01((c.slackMaxW - wwBase) / 4.0) : 0.0;
            double rimOuter = Math.max(wwBase, c.slackMaxW + slackPad);
            double fc;
            if (c.wash) {
                double fadeSpan = Math.max(24.0, 5.0 * rimOuter);
                double availSpan = Math.max(0.0, c.valleyW - rimOuter);
                // 跳过 PLAIN_RUN(36m) 浅切 1.5 格阶跃区，避免干河床刚切入山坡 0..1.5 格时 riverReliefFade 骤降劈出假崖
                double suppressW = HydroState.sstep01((availSpan - 28.0) / 64.0);
                double rimNorm = c.valleyW > 1e-6 ? Math.min(0.85, rimOuter / c.valleyW) : 0.25;
                double vnStart = Math.max(rimNorm, 0.25) * (1.0 - c.behindWeight);
                double vn = HydroState.rampC1((c.norm - vnStart) / Math.max(1e-6, 1.0 - vnStart));
                double baseFc = Math.max(vn, HydroState.sstep01((c.dist - rimOuter) / fadeSpan));
                fc = 1.0 - suppressW * (1.0 - baseFc);
            } else {
                double vnStart = (0.25 + 0.22 * c.fj) * (1.0 - c.behindWeight);
                double vn = HydroState.rampC1((c.norm - vnStart) / (1.0 - vnStart));
                double red = Math.max(0.0, c.dist - rimOuter);
                double fjordRelief = c.fj * 0.78 * HydroState.sstep01((c.norm - 0.45) / 0.35) * HydroState.sstep01((red - 14.0) / 32.0);
                double re = Math.max(HydroState.rampC1((red - 12.0) / 96.0) * (1.0 - c.fj), fjordRelief);
                fc = Math.max(vn, re) * HydroState.sstep01((c.dist - rimOuter) / 8.0);
            }
            if (c.slackMaxW > 0.0 && c.dist <= c.slackMaxW + 4.0) {
                double slackFade = HydroState.sstep01((c.dist - c.slackMaxW) / 4.0);
                fc = Math.min(fc, slackFade);
            }
            double edgeStart = c.wash ? 0.60 : (0.82 - 0.22 * HydroState.sstep01((c.dist - rimOuter) / 2.5));
            if (c.norm > edgeStart) {
                double edgeOut = HydroState.sstep01((c.norm - edgeStart) / Math.max(1e-6, 1.0 - edgeStart));
                fc = fc + (1.0 - fc) * edgeOut;
            }
            if (fc < minF) minF = fc;
        }
        return minF;
    }

    /** 仅在狭窄河道水体芯部及 ±6 格岸缘渐隐 [0, 1]，令海蚀崖直立逼近河口瀑布而不切穿崖顶跌水河床。 */
    public static double riverChannelFade(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null || ch.norm >= 1.0) return 1.0;
        double minF = 1.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm >= 1.0) continue;
            double edgeDist = Math.max(0.0, c.dist - Math.max(1.0, c.width));
            double fc = HydroState.sstep01(edgeDist / 6.0);
            if (fc < minF) minF = fc;
        }
        return minF;
    }

    /** 冰川峡湾截断山嘴冰蚀基岩岩壁豁免权重 ∈ [0, 1]（仅豁免突岩壁中腰，雪槽与上肩仍受 SlopeLimiter 约束）。 */
    public static double fjordGlacialWallMask(double x, double z, double h1) {
        State st = HydroState.state();
        Channel ch = ChannelNetwork.channelAt(st, x, z);
        if (ch == null) return 0.0;
        double hMacro = HydroState.preHydroHeight(x, z);
        double best = 0.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.fj <= 0.28 || c.norm >= 1.0) continue;
            double lv = Double.isNaN(c.vlevel) ? c.level : c.vlevel;
            double cut = Math.max(0.0, hMacro - lv);
            if (cut <= 20.0) continue;
            double vw = valleyHalfWidthFjord(c, hMacro);
            double fpW = fjordFloorHalfWidth(c, hMacro, vw);
            if (c.vdist <= fpW || vw <= fpW + 1e-6) continue;
            double vt = fjordWallParam(st.seed, x, z, c.vdist, fpW, vw);
            if (vt < 0.12 || vt > 0.86) continue;
            double spur = fjordSpurWeight(st.seed, x, z);
            double spurMask = HydroState.sstep01((spur - 0.32) / 0.22);
            double deepTroughMask = HydroState.sstep01((cut - 100.0) / 45.0) * HydroState.sstep01((c.fj - 0.55) / 0.25);
            double rockMask = Math.max(spurMask, deepTroughMask);
            if (rockMask <= 1e-4) continue;
            double w = HydroState.sstep01((c.fj - 0.28) / 0.30)
                * HydroState.sstep01((cut - 20.0) / 24.0)
                * rockMask
                * HydroState.sstep01((vt - 0.12) / 0.08)
                * (1.0 - HydroState.sstep01((vt - 0.74) / 0.12));
            if (w > best) best = w;
        }
        return best;
    }

    /** (x, z) 所在河谷的冰川峡湾权重 ∈ [0, 1]（不在河谷内返回 0）。 */
    public static double fjordWeight(double x, double z) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null) return 0.0;
        double best = 0.0;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.norm < 1.0 && c.fj > best) best = c.fj;
        }
        return best;
    }

    /** 干旱深切峡谷壁与瀑布跌水坎崖壁豁免权重 ∈ [0, 1]（供 {@code SlopeLimiter} 保留合法陡壁，排除峡湾与寒冻区干冷斜坡）。 */
    public static double canyonOrWaterfallMask(double x, double z, double h1) {
        Channel ch = ChannelNetwork.channelAt(HydroState.state(), x, z);
        if (ch == null) return 0.0;
        double best = 0.0;
        double warm = Double.NaN;
        for (Channel c = ch; c != null; c = c.second) {
            if (c.fallSteep > 0.05) {
                double vDrop = Math.max(0.0, (Double.isNaN(c.vlevel) ? c.level : c.vlevel) - c.level);
                double rDrop = Double.isFinite(c.rawLevel) ? Math.abs(c.rawLevel - c.level) : 0.0;
                double wDrop = Math.max(vDrop, rDrop);
                double wSpan = Math.min(52.0, 18.0 + 0.95 * wDrop);
                if (c.dist <= c.width + 8.0 + wSpan) {
                    double wf = HydroState.sstep01((c.fallSteep - 0.05) / 0.25)
                        * (1.0 - HydroState.sstep01((c.dist - c.width - 8.0) / wSpan));
                    if (wf > best) best = wf;
                }
            }
            if ((c.arid > 0.15 || c.rockHard > 0.56) && c.fj < 0.35 && c.norm < 1.15) {
                double lv = Double.isNaN(c.vlevel) ? c.level : c.vlevel;
                double cut = Math.max(0.0, h1 - lv - FP_RISE * c.relief);
                double kCan = canyon(c, cut);
                if (kCan > 0.15) {
                    if (Double.isNaN(warm)) {
                        warm = HydroState.sstep01((MacroClimate.temperatureAtHeight(x, z, h1) - 1.0) / 5.0);
                    }
                    double kAridWarm = c.arid * (0.55 + 0.45 * c.rockHard) * warm * HydroState.sstep01((cut - 12.0) / 12.0);
                    double kHardGorge = HydroState.sstep01((c.rockHard - 0.56) / 0.28) * 0.72 * HydroState.sstep01((cut - 16.0) / 22.0) * (0.35 + 0.65 * warm);
                    double kEff = Math.max(kAridWarm, kHardGorge);
                    if (kEff > 0.15) {
                        double can = HydroState.sstep01((kEff - 0.15) / 0.25)
                            * (1.0 - HydroState.sstep01((c.fj - 0.10) / 0.25))
                            * (1.0 - HydroState.sstep01((c.norm - 0.92) / 0.23));
                        if (can > best) best = can;
                    }
                }
            }
        }
        return best;
    }

    /** 0132 与 {@link #channelProfile(double, double)} 前 5 项一致，但不计算 {@code shoal}。 */
    public static double[] channelGeom(double x, double z) {
        Channel ch = effectiveChannel(ChannelNetwork.channelAt(HydroState.state(), x, z));
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, effWaterSurf(ch), ch.depth, (ch.wash || effWetWidth(ch) <= 0.0) ? 1 : 0};
    }

    /** 零分配版 {@link #channelGeom(double, double)}：命中写入 {@code out5 = {dist, width, surf, depth, washFlag}} 并返回 {@code true}。 */
    public static boolean channelGeomInto(double x, double z, double[] out5) {
        Channel ch = effectiveChannel(ChannelNetwork.channelAt(HydroState.state(), x, z));
        if (ch == null) return false;
        out5[0] = ch.dist;
        out5[1] = ch.width;
        out5[2] = effWaterSurf(ch);
        out5[3] = ch.depth;
        out5[4] = (ch.wash || effWetWidth(ch) <= 0.0) ? 1.0 : 0.0;
        return true;
    }

    /** 0132 单段最佳河槽快速查询（免重叠链与非必需护岸计算，不污染 chcols 完整缓存）。 */
    static Channel bestChannelFast(State st, double x, double z, boolean stopOnFirst, boolean needLevel) {
        if (MacroHydro.pieceSink != null) return ChannelNetwork.channelAt(st, x, z);
        long qx = (long) Math.floor(x * 4.0), qz = (long) Math.floor(z * 4.0);
        HydroState.CMemo m = HydroState.cmemo(st);
        int slot = HydroState.slot128(qx, qz);
        Object mc = m.chV[slot];
        if (mc != null && m.chQx[slot] == qx && m.chQz[slot] == qz) return mc instanceof Channel cc ? cc : null;
        Piece[] cp = ChannelNetwork.chunkPieces(st, m, (int) (qx >> 6), (int) (qz >> 6));
        if (cp.length == 0) {
            m.chQx[slot] = qx; m.chQz[slot] = qz; m.chV[slot] = HydroState.NULL_MARK;
            return null;
        }
        long k = HashKeys.of(qx, qz);
        Object cached = st.getChcol(k);
        if (cached != null) {
            m.chQx[slot] = qx; m.chQz[slot] = qz; m.chV[slot] = cached;
            return cached instanceof Channel cc ? cc : null;
        }
        double sx = qx * 0.25, sz = qz * 0.25;
        Channel best = null;
        double[] bz = m.bzOut;
        double[] h1q = m.h1Box;
        h1q[0] = Double.NaN;
        for (Piece pc : cp) {
            double thr = best == null ? 1.000001 : best.norm;
            best = ChannelNetwork.consider(st, best, sx, sz, sx, sz, pc, bz, h1q, false, thr, true, needLevel);
            if (stopOnFirst && best != null && best.norm <= 1.0) return best;
        }
        return (best == null || best.norm > 1.0) ? null : best;
    }

    /** 供群系快速定位器获取 512 格单元内常流河或湿湖采样点 {@code {wx, wz, lv}}（无则 {@code null}）。 */
    public static double[] riverSampleInCell(int cx, int cz) {
        State st = HydroState.state();
        HCell c = HydroSolver.cell(st, cx, cz);
        if (c != null && c.river && !c.wash) {
            Piece bestPc = null;
            double bestQ = -1.0;
            for (Piece pc : ChannelNetwork.cellPieces(st, cx, cz)) {
                if (pc.wash || pc.offshore || pc.pl == null || pc.pl.xs.length < 2) continue;
                double pq = Math.max(pc.q0, pc.q2);
                if (pq > bestQ) {
                    bestQ = pq;
                    bestPc = pc;
                }
            }
            if (bestPc != null) {
                double[] ts = {0.5, 0.25, 0.75};
                double fbX = Double.NaN, fbZ = Double.NaN, fbLv = Double.NaN;
                for (double t : ts) {
                    double[] mp = MeanderEngine.polyAt(bestPc.pl, t);
                    double[] wp = ChannelNetwork.unwarp(st, mp[0], mp[1]);
                    double lv = bestPc.monoLevelAt(st, t);
                    if (!Double.isFinite(lv)) continue;
                    if (Double.isNaN(fbLv)) {
                        fbX = wp[0];
                        fbZ = wp[1];
                        fbLv = ElevationCap.softTopCap(lv);
                    }
                    if (!Double.isNaN(waterLevelInternal(wp[0], wp[1], Double.NaN, false))) {
                        return new double[] {wp[0], wp[1], ElevationCap.softTopCap(lv)};
                    }
                }
                if (Double.isFinite(fbLv)) {
                    return new double[] {fbX, fbZ, fbLv};
                }
            }
        }
        double lakeLv = MacroLakes.lakeLevelOf(st, cx, cz);
        if (!Double.isNaN(lakeLv) && InlandBasins.height(st, cx, cz) < lakeLv) {
            return new double[] {HydroState.cellCenter(cx), HydroState.cellCenter(cz), ElevationCap.softTopCap(lakeLv)};
        }
        return null;
    }

    /** 0132 是否存在河槽（免 double[] 分配与 shoal 计算）。 */
    public static boolean hasChannel(double x, double z) {
        return bestChannelFast(HydroState.state(), x, z, true, false) != null;
    }

    /** 0132 到最近河槽中线距离（无河槽 NaN，免 double[] 分配与 shoal 计算；若命中多河段缓存链则取最小 dist）。 */
    public static double channelDist(double x, double z) {
        Channel ch = bestChannelFast(HydroState.state(), x, z, false, false);
        if (ch == null) return Double.NaN;
        double minDist = ch.dist;
        for (Channel c = ch.second; c != null; c = c.second) {
            if (c.dist < minDist) minDist = c.dist;
        }
        return minDist;
    }

    /** 查询指定位置最近非离岸河道在世界空间的下游单位切向量 {tx, tz}（无河道返回 null）。 */
    public static double[] channelFlowDir(double x, double z) {
        State st = HydroState.state();
        double wx = x, wz = z;
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(wx), HydroState.cellZ(wz));
        if (win.length == 0) return null;
        double[] out = new double[2];
        Poly bestWetPl = null;
        int bestWetBi = -1;
        double bestWetD2 = 256.0 * 256.0;
        Poly bestWashPl = null;
        int bestWashBi = -1;
        double bestWashD2 = 256.0 * 256.0;
        for (Piece pc : win) {
            if (pc.offshore || pc.pl == null || pc.pl.xs.length < 2) continue;
            Poly pl = pc.pl;
            if (wx < pl.minX - 256.0 || wx > pl.maxX + 256.0 || wz < pl.minZ - 256.0 || wz > pl.maxZ + 256.0) continue;
            int bi = MeanderEngine.closestOnPoly(pl, wx, wz, out);
            double d2 = out[0];
            if (!pc.wash) {
                if (d2 < bestWetD2) {
                    bestWetD2 = d2;
                    bestWetPl = pl;
                    bestWetBi = bi;
                }
            } else if (d2 < bestWashD2) {
                bestWashD2 = d2;
                bestWashPl = pl;
                bestWashBi = bi;
            }
        }
        Poly chosenPl = bestWetPl != null ? bestWetPl : bestWashPl;
        int chosenBi = bestWetPl != null ? bestWetBi : bestWashBi;
        if (chosenPl == null) return null;
        int n = chosenPl.xs.length;
        int i0 = Math.max(0, chosenBi - 2);
        int i1 = Math.min(n - 1, chosenBi + 3);
        if (i0 == i1) {
            i0 = Math.max(0, chosenBi - 1);
            i1 = Math.min(n - 1, i0 + 1);
        }
        double tx = chosenPl.xs[i1] - chosenPl.xs[i0], tz = chosenPl.zs[i1] - chosenPl.zs[i0];
        double tl = HydroState.hypotFast(tx, tz);
        if (tl <= 1e-6) return null;
        return new double[]{tx / tl, tz / tl};
    }

    /** 0132 最近河槽水位（无河槽 NaN，免 double[] 分配与 shoal 计算）。 */
    public static double channelLevel(double x, double z) {
        Channel ch = bestChannelFast(HydroState.state(), x, z, false, true);
        return ch == null ? Double.NaN : ch.level;
    }

    /**
     * 0097 A3 湿节点采样专用：只问"离河槽多远、河多宽"（[dist, width, level, depth, wash]），原地形用平滑面代替细地形，
     * 不读写列缓存。细地形只进谷半宽估计（剪枝与谷外判定）与河面封顶，槽边几十格内的距离/河宽与 channelProfile 相同。
     * 原走 channelProfile：每个 64 格节点 25 个采样点各求一次细地形（冷启动细地形求值的近一半，W5 剖析）。
     */
    public static double[] channelProfileCoarse(double x, double z) {
        State st = HydroState.state();
        Channel ch = ChannelNetwork.channelAtUncached(st, x, z, Double.NEGATIVE_INFINITY);
        if (ch == null) return null;
        return new double[] {ch.dist, ch.width, ch.level, ch.depth, ch.wash ? 1 : 0, ch.shoal(st)};
    }

    /** 0132 A3 湿节点粗查询：先过湿槽包围盒预筛，再求 coarse 河槽是否在其湿宽 + pad 内。 */
    public static boolean isChannelWetCoarse(double x, double z, double pad) {
        State st = HydroState.state();
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (win.length == 0 || !mayHitWetChannelInWin(x, z, win, pad)) return false;
        if (MacroHydro.pieceSink == null) {
            double[] bz = new double[2];
            double[] h1q = {Double.NEGATIVE_INFINITY};
            for (Piece pc : win) {
                if (isPieceWetCoarse(st, pc, x, z, x, z, pad, bz, h1q)) return true;
            }
            return false;
        }
        Channel ch = ChannelNetwork.channelAtUncachedWithWarp(st, x, z, x, z, win, Double.NEGATIVE_INFINITY);
        for (Channel c = ch; c != null; c = c.second) {
            double ww = effWetWidth(c);
            if (!c.wash && ww > 0.0 && c.dist <= ww + pad) return true;
        }
        return false;
    }

    static boolean isPieceWetCoarse(State st, Piece pc, double wx, double wz, double x, double z, double pad, double[] out, double[] h1box) {
        if (pc.wash) return false;
        double ox = Math.max(0.0, Math.max(pc.ownerMinX - wx, wx - pc.ownerMaxX));
        double oz = Math.max(0.0, Math.max(pc.ownerMinZ - wz, wz - pc.ownerMaxZ));
        double dOwner = Math.max(ox, oz);
        if (dOwner >= 1520.0) return false;
        double ownerFade = dOwner > 1376.0 ? 1.0 - HydroState.sstep01((dOwner - 1376.0) / 144.0) : 1.0;
        if (ownerFade <= 1e-4) return false;
        Poly pl = pc.pl;
        double r = Math.max(pc.wMax, pc.wetReach0) + pad;
        if (wx < pl.minX - r || wx > pl.maxX + r || wz < pl.minZ - r || wz > pl.maxZ + r) return false;
        double maxD0 = 1.000001 * pc.vMaxBound;
        double ubx = Math.max(0, Math.max(pc.bMinX - wx, wx - pc.bMaxX));
        double ubz = Math.max(0, Math.max(pc.bMinZ - wz, wz - pc.bMaxZ));
        if (ubx * ubx + ubz * ubz >= maxD0 * maxD0) return false;
        int bi = MeanderEngine.closestOnPoly(pl, wx, wz, out);
        double d = Math.sqrt(out[0]), bu = out[1];
        double dRaw = d;
        double[] xs = pl.xs, zs = pl.zs;
        int n = xs.length;
        if (bi == 0 && bu <= 1e-6 && n >= 2) {
            double px0 = xs[1] - xs[0], pz0 = zs[1] - zs[0];
            double pl0 = Math.sqrt(px0 * px0 + pz0 * pz0);
            if (pl0 > 1e-6) {
                double backD = ((xs[0] - wx) * px0 + (zs[0] - wz) * pz0) / pl0;
                if (backD > 0) {
                    double bd = ChannelNetwork.headBackFactor(pc) * backD;
                    d = Math.sqrt(d * d + bd * bd);
                }
            }
        }
        if (d > pc.wMax + pad) return false;
        double p0x = pc.p0x, p0z = pc.p0z, p1x = pc.p1x, p1z = pc.p1z, p2x = pc.p2x, p2z = pc.p2z;
        MeanderEngine.closestOnQuad(wx, wz, pc, out);
        double vd = out[0], tvHard = out[1];
        double vdRaw = vd;
        if (Math.min(d, vd) / pc.vMaxBound >= 1.000001) return false;
        double tv = MeanderEngine.smoothQuadParam(wx, wz, pc, vd, tvHard);
        double[] hwHead = pc.headWorld(st);
        double rawBackPlane = (hwHead[0] - x) * hwHead[2] + (hwHead[1] - z) * hwHead[3];
        rawBackPlane -= ChannelNetwork.headTipPad(pc, dRaw);
        double backPlane = 0.0;
        if (rawBackPlane > 0.0) {
            double hx = pl.xs.length > 0 ? pl.xs[0] : p0x;
            double hz = pl.zs.length > 0 ? pl.zs[0] : p0z;
            double distHead = HydroState.hypotFast(wx - hx, wz - hz);
            double headExcess = Math.max(0.0, distHead - dRaw);
            double fadeW = Math.max(14.0, 2.6 * rawBackPlane);
            backPlane = rawBackPlane * (1.0 - HydroState.sstep01((headExcess - 2.0) / fadeW));
        }
        double[] jn = pc.jn;
        double q0 = pc.q0, q1 = pc.q1, q2 = pc.q2, est = pc.est;
        double qV = MeanderEngine.qAt(tv, q0, q1, q2, jn);
        double fwV = pc.mouthFlareAt(tv);
        double l0 = pc.l0, l1 = pc.l1, l2 = pc.l2;
        double vlvFj = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
            ? (!Double.isNaN(l1) ? l1 : InlandBasins.height(st, HydroState.cellX(p1x), HydroState.cellZ(p1z)))
            : pc.valleyLevelAt(tv);
        double reliefV = 1.0 - ((1.0 - tv) * (1.0 - tv) * pl.lw0 + 2.0 * tv * (1.0 - tv) * pl.lw1 + tv * tv * pl.lw2);
        double[] hydV = new double[3];
        ChannelNetwork.evalPieceHydraulics(pc, tv, qV, 0.0, vlvFj, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
        double wBaseV = hydV[0];
        double tStart = Math.max(10.0, (wBaseV + (pc.island != null ? pc.island.scourMax : 0.0)) * 1.25);
        double tHard = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
        boolean needPoolSmooth = pc.fallDrop > 0.0 && dRaw > wBaseV;
        double tSm = (dRaw > tStart || needPoolSmooth) ? ChannelNetwork.smoothPolyParam(pl, wx, wz, dRaw, tHard) : tHard;
        double wallSmooth = dRaw > tStart ? HydroState.sstep01((dRaw - tStart) / 18.0) : 0.0;
        double t = wallSmooth > 0.0 ? tHard + (tSm - tHard) * wallSmooth : tHard;
        double a0 = (1 - t) * (1 - t), a1 = 2 * t * (1 - t), a2 = t * t;
        double q = MeanderEngine.qAt(t, q0, q1, q2, jn);
        double lv;
        double locFallSlope = 0.0;
        if (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2)) {
            lv = vlvFj;
        } else {
            if (pc.fallDrop > 0) {
                double tf = pc.fallT, hw = pc.fallHw;
                double uFall = (t - (tf - hw)) / (2.0 * hw);
                double tw = 0.25 * t + 0.75 * HydroState.sstep01(uFall);
                double a0w = (1 - tw) * (1 - tw), a1w = 2 * tw * (1 - tw), a2w = tw * tw;
                lv = a0w * l0 + a1w * l1 + a2w * l2;
                double dTwDt = 0.25 + (uFall > 0.0 && uFall < 1.0 ? 0.75 * 6.0 * uFall * (1.0 - uFall) / (2.0 * hw) : 0.0);
                double dLvDtw = 2.0 * (1.0 - tw) * (l1 - l0) + 2.0 * tw * (l2 - l1);
                locFallSlope = Math.abs(dLvDtw) * dTwDt / Math.max(1.0, pl.arcLen);
            } else {
                lv = pc.nonFallLevelAt(t);
            }
        }
        double fw = pc.mouthFlareAt(t), endFade = ownerFade;
        if (!Double.isNaN(pc.tMouth)) {
            double fanLen = pc.seaCliffW >= 0.35
                ? 24.0 + 18.0 * (1.0 - pc.seaCliffW)
                : 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, pc.c.q))) + pl.amax + 36.0;
            double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
            if (proj > fanLen) {
                double gSea = HydroState.sstep01((tv - (pc.tMouth - 0.22)) / 0.14);
                double fadeSpan = pc.seaCliffW >= 0.35 ? 32.0 : Math.max(96.0, Math.max(0.0, h1(h1box, x, z) - SEA) * 1.8);
                endFade *= 1.0 - gSea * HydroState.sstep01((proj - fanLen) / fadeSpan);
                if (endFade <= 1e-4) return false;
            }
        }
        double dpT = 0, longPool = 0, poolWid = 0;
        double chFallSteep = 0.0;
        if (pc.fallDrop > 0) {
            double tfPool = pc.fallPoolT;
            double tPool = dRaw > wBaseV ? tHard + (tSm - tHard) * HydroState.sstep01((dRaw - wBaseV) / 10.0) : tHard;
            dpT = (tPool - tfPool) / 0.045;
            double qPool = dpT > -1.0 && dpT < 1.0 ? 1.0 - dpT * dpT : 0.0;
            longPool = qPool * qPool;
            poolWid = pc.poolWidthMax * longPool;
            chFallSteep = 1.0 - HydroState.sstep01((Math.abs(t - pc.fallT) - Math.max(0.12, pc.fallHw + 0.06)) / 0.08);
        }
        double h1q = h1(h1box, x, z);
        double chFj = pc.canFjord ? ChannelNetwork.computeFjord(pc, x, z, vlvFj, h1q, true) : 0.0;
        double relief = 1 - ((1 - t) * (1 - t) * pl.lw0 + 2 * t * (1 - t) * pl.lw1 + t * t * pl.lw2);
        double[] hyd = HydroState.cmemo(st).hydOut;
        ChannelNetwork.evalPieceHydraulics(pc, t, q, chFj, lv, relief, chFallSteep, locFallSlope, fw, poolWid, true, hyd);
        double sgxC = pl.xs[bi + 1] - pl.xs[bi], sgzC = pl.zs[bi + 1] - pl.zs[bi];
        double sglC = HydroState.hypotFast(sgxC, sgzC);
        double cpxC = pl.xs[bi] + sgxC * bu, cpzC = pl.zs[bi] + sgzC * bu;
        double signedYC = sglC > 1e-6 ? (sgxC * (wz - cpzC) - sgzC * (wx - cpxC)) / sglC : 0.0;
        double rhLocC = a0 * pc.rh0 + a1 * pc.rh1 + a2 * pc.rh2;
        ChannelNetwork.evalReachModulation(st, pc, t, hyd[0], hyd[2], chFj, chFallSteep, rhLocC, signedYC, hyd);
        if (chFj > 1e-4) {
            ChannelNetwork.evalPieceHydraulics(pc, tv, qV, chFj, vlvFj, reliefV, 0.0, 0.0, fwV, 0.0, false, hydV);
        }
        double islScC = (pc.island != null && chFj < 0.05 && chFallSteep < 0.05) ? pc.island.scourAt(t) : 0.0;
        double islScVC = pc.island != null ? pc.island.scourAt(tv) : 0.0;
        double chWidth = hyd[0] + islScC;
        double chVwidth = Math.max(hydV[0] * 1.15 + islScVC, chWidth * 1.05);
        double chDepth = hyd[1];
        double chBedMorph = 0.0;
        double chValleyMorph = 0.0;
        double effWetW = Math.max(1.0, chWidth);
        if (pc.losingEnd && (t > 0.55 || tv > 0.55)) {
            double loseT = HydroState.sstep01((t - 0.55) / 0.37);
            double loseV = HydroState.sstep01((tv - 0.55) / 0.37);
            double qL = Math.max(0.0, q);
            double qLV = Math.max(0.0, MeanderEngine.qAt(tv, q0, q1, q2, jn));
            double wWash = WASH_W0 + WASH_WQ * Math.sqrt(qL);
            double vwWash = WASH_W0 + WASH_WQ * Math.sqrt(qLV);
            double dWash = 0.9 + 0.4 * Math.sqrt(qL);
            chWidth += (wWash - chWidth) * loseT;
            chVwidth += (vwWash - chVwidth) * loseV;
            chDepth += (dWash - chDepth) * loseT;
            chBedMorph = loseT;
            chValleyMorph = loseV;
            double uDry = HydroState.sstep01((t - 0.55) / 0.30);
            if (uDry >= 0.98) return false;
            if (uDry > 0.0) effWetW = chWidth * (1.0 - uDry);
        }
        if (d > effWetW + pad) return false;
        double baseFloor = (Double.isNaN(l0) || Double.isNaN(l1) || Double.isNaN(l2))
            ? (!Double.isNaN(l1) ? Math.min(SEA, l1) : SEA)
            : Math.min(SEA, Math.min(l0, Math.min(l1, l2)));
        double vMax = Math.min(VALLEY_MAX, pc.fpWMax + Math.max(PLAIN_RUN, Math.max(0, h1q - baseFloor) / V_SLOPE));
        if (pc.canFjord) {
            vMax = Math.max(vMax, Math.min(VALLEY_MAX, pl.amax + Math.max(3.2 * pc.wMax + Math.max(pc.dMax / 0.649, Math.max(0, h1q - baseFloor) / 0.45), FJORD_MIN_HALF)));
        }
        if (Math.min(d, vd) / vMax >= 1.000001) return false;
        HydroState.CMemo mCh = HydroState.cmemo(st);
        Channel ch = mCh.scratchCh;
        if (ch != null) {
            mCh.scratchCh = null;
            ch.reset();
        } else {
            ch = new Channel();
        }
        ch.subSeaBasin = pc.seaSnapFloor < SEA - 0.5;
        ch.relief = relief;
        ch.dist = d;
        ch.vdist = vd;
        ch.belt = pl.amax;
        ch.vwidth = chVwidth;
        ch.width = chWidth;
        ch.depth = chDepth;
        ch.bedMorph = chBedMorph;
        ch.valleyMorph = chValleyMorph;
        if (longPool > 0.0) {
            double uTrans = d / Math.max(1.0, chWidth);
            if (uTrans < 1.0) {
                double halfEllip = Math.sqrt(Math.max(0.0, 1.0 - dpT * dpT - uTrans * uTrans));
                ch.depth += pc.poolDepthMax * halfEllip;
            }
        }
        ch.arid = pc.arid;
        ch.rockHard = pc.rockHard;
        ch.sedFlux = pc.sedFlux;
        double sInc0 = HydroState.sstep01((pc.segSlope - 0.035) / 0.075);
        ch.slopeInc = Math.max(sInc0, HydroState.sstep01((locFallSlope - 0.04) / 0.14));
        double seaRamp0 = HydroState.sstep01((h1q - baseFloor - 1.0) / 3.0);
        double cap0 = Math.max(h1q - Math.max(1.45 * seaRamp0, 0.2 + 0.8 * ch.relief), baseFloor);
        double snapFloor = pc.seaSnapFloor;
        double lvSnap0 = seaSnapFor(!Double.isNaN(lv) && lv > cap0 ? cap0 : lv, snapFloor);
        double vlvSnap0 = Double.isNaN(vlvFj) ? lvSnap0 : seaSnapFor(Math.min(vlvFj, cap0), snapFloor);
        double wub = Math.max(chWidth * 1.15 + (pc.island != null ? pc.island.scourMax : 0.0), ch.vwidth);
        double fpWMax = pl.amax + Math.max(1.0, wub) + BANK_W * 4 + FP_W * wub;
        double cut0 = Math.max(0, h1q - vlvSnap0 - FP_RISE * ch.relief);
        double kCan0 = canyon(ch, cut0);
        double slp0 = V_SLOPE + (V_SLOPE_CANYON - V_SLOPE) * kCan0;
        double vBound = Math.min(VALLEY_MAX, fpWMax + Math.max(2, Math.max(cut0 / slp0, PLAIN_RUN * HydroState.sstep01(cut0 / 1.5))));
        if (pc.canFjord) {
            double lvMinBound = Math.max(baseFloor, Math.min(lvSnap0, vlvSnap0) - 24.0);
            vBound = Math.max(vBound, Math.min(VALLEY_MAX, pl.amax + Math.max(wub + wub * 2.2 + Math.max((ch.depth + (!Double.isNaN(pc.tMouth) ? 2.2 : 0.0)) / 0.649, Math.max(0, h1q - lvMinBound) / 0.45), FJORD_MIN_HALF)));
        }
        if (Math.min(d, vd) / vBound >= 1.000001) { mCh.scratchCh = ch; return false; }
        ch.rawLevel = lv;
        ch.level = lvSnap0;
        ch.vlevel = vlvSnap0;
        ch.fj = chFj;
        ch.fjordSill = ChannelNetwork.applyFjordSill(pc, ch, ch.fj, t);
        double backNorm = 0.0;
        if (backPlane > 0.0) {
            double b = Math.min(backPlane, Math.min(d, vdRaw));
            if (b > 0.0) {
                double bRamp = HydroState.sstep01((b - 20.0) / 28.0);
                double steepW = (pc.taper == 1 || pc.taper == 2 || pc.upHasWaterfall) ? 1.0
                    : Math.max(bRamp, Math.max(HydroState.sstep01((pc.fallDrop - 2.0) / 8.0), HydroState.sstep01((pc.segSlope - 0.025) / 0.065)));
                double sBack = pc.karstResurg ? 0.38
                    : ((0.16 + 0.10 * pc.arid) + ((0.92 + 0.43 * pc.arid) - (0.16 + 0.10 * pc.arid)) * steepW);
                double kBack = pc.karstResurg ? 12.0 : (18.0 - 12.0 * steepW);
                double backRise = sBack * (b * b) / (b + kBack);
                double lvRef = Double.isNaN(vlvSnap0) ? lvSnap0 : Math.min(lvSnap0, vlvSnap0);
                double backSpan = Math.max(24.0, h1q - (lvRef - ch.depth - 2.0));
                backNorm = backRise / backSpan;
                if (backNorm >= 1.000001) { mCh.scratchCh = ch; return false; }
            }
        }
        ch.endFade = endFade;
        double rawNorm = Math.max(Math.min(d, vd) / valleyHalfWidth(ch, h1q), backNorm);
        double norm = endFade < 1.0 && rawNorm < 1.0 ? rawNorm + (1.0 - rawNorm) * (1.0 - endFade) : rawNorm;
        mCh.scratchCh = ch;
        return norm <= 1.0;
    }

    /** 0132 A3 湿节点预筛：节点中心 ±reach 内是否存在非干河段折线（跳过远离河道的 25 点采样）。 */
    public static boolean mayHaveChannelWaterNear(double x0, double z0, double reach) {
        State st = HydroState.state();
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(x0), HydroState.cellZ(z0));
        if (win.length == 0) return false;
        for (Piece pc : win) {
            if (piecePolylineWithin(pc, x0, z0, reach)) return true;
        }
        return false;
    }

    /** 0132 A3 湿节点 5x5 网格批量粗查询：共享节点中心 window 与候选筛选，避免 25 次独立查询。 */
    public static boolean isGridWetCoarse(double x0, double z0, int samples, double step, double pad) {
        State st = HydroState.state();
        if (MacroHydro.pieceSink != null) {
            double deltaMaxSink = Math.max(96.0, HydroState.hypotFast(samples * step, samples * step) + 64.0);
            if (!mayHaveChannelWaterNear(x0, z0, pad + deltaMaxSink)) return false;
            if (isChannelWetCoarse(x0, z0, pad)) return true;
            for (int a = -samples; a <= samples; a++) {
                for (int b = -samples; b <= samples; b++) {
                    if (a == 0 && b == 0) continue;
                    if (isChannelWetCoarse(x0 + a * step, z0 + b * step, pad)) return true;
                }
            }
            return false;
        }
        int cx0 = HydroState.cellX(x0), cz0 = HydroState.cellZ(z0);
        Piece[] win0 = ChannelNetwork.window(st, cx0, cz0);
        if (win0.length == 0) return false;
        double deltaMax = Math.max(96.0, HydroState.hypotFast(samples * step, samples * step) + 64.0);
        double reach = pad + deltaMax;
        Piece firstCand = null;
        Piece[] cand = null;
        int nCand = 0;
        for (Piece pc : win0) {
            if (!piecePolylineWithin(pc, x0, z0, reach)) continue;
            if (nCand == 0) {
                firstCand = pc;
                nCand = 1;
            } else {
                if (cand == null) {
                    cand = new Piece[win0.length];
                    cand[0] = firstCand;
                }
                cand[nCand++] = pc;
            }
        }
        if (nCand == 0) return false;
        double[] bz = new double[2];
        double[] h1q = {Double.NEGATIVE_INFINITY};
        if (nCand == 1) {
            if (isPieceWetCoarse(st, firstCand, x0, z0, x0, z0, pad, bz, h1q)) return true;
        } else {
            for (int i = 0; i < nCand; i++) {
                if (isPieceWetCoarse(st, cand[i], x0, z0, x0, z0, pad, bz, h1q)) return true;
            }
        }
        double deltaMax2 = deltaMax * deltaMax;
        for (int a = -samples; a <= samples; a++) {
            double px = x0 + a * step;
            for (int b = -samples; b <= samples; b++) {
                if (a == 0 && b == 0) continue;
                double pz = z0 + b * step;
                int cx = HydroState.cellX(px), cz = HydroState.cellZ(pz);
                h1q[0] = Double.NEGATIVE_INFINITY;
                double dx0 = px - x0, dz0 = pz - z0;
                if (cx == cx0 && cz == cz0 && dx0 * dx0 + dz0 * dz0 <= deltaMax2) {
                    if (nCand == 1) {
                        if (isPieceWetCoarse(st, firstCand, px, pz, px, pz, pad, bz, h1q)) return true;
                    } else {
                        for (int i = 0; i < nCand; i++) {
                            if (isPieceWetCoarse(st, cand[i], px, pz, px, pz, pad, bz, h1q)) return true;
                        }
                    }
                } else {
                    Piece[] win = (cx == cx0 && cz == cz0) ? win0 : ChannelNetwork.window(st, cx, cz);
                    if (win.length == 0 || !mayHitWetChannelInWin(px, pz, win, pad)) continue;
                    for (Piece pc : win) {
                        if (isPieceWetCoarse(st, pc, px, pz, px, pz, pad, bz, h1q)) return true;
                    }
                }
            }
        }
        return false;
    }

    /** 0132 仅返回粗格 (cx, cz) 累积流量 q（复用 cell()/CMEMO 缓存，免 cellInfo 的 double[7] 分配）。 */
    public static double cellQ(int cx, int cz) {
        State st = HydroState.state();
        HCell c = st.cells.get(HydroState.key(cx, cz));
        if (c != null) return c.q;
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA) return 0.0;
        if (!HydroSolver.drainsRaw(st, cx, cz) && MacroLakes.isLakeCell(st, cx, cz, h, HydroSolver.fillLevel(st, cx, cz))) return 0.0;
        if (HydroSolver.d8(st, cx, cz, h) < 0) return 0.0;
        return HydroSolver.flow(st, cx, cz);
    }

    /** 判断 (wx, wz) 周围 radius 格内是否存在干支流汇合点 jn 或除宿主主线外的其他河流支段（供牛轭湖全域避让汇流）。 */
    public static boolean hasRiverConfluenceOrBranchNear(double wx, double wz, double hostX, double hostZ, double radius) {
        State st = HydroState.state();
        double qx = wx, qz = wz;
        double hx = hostX, hz = hostZ;
        int cx = HydroState.cellX(wx), cz = HydroState.cellZ(wz);
        Piece[] win = ChannelNetwork.window(st, cx, cz);
        double r2 = radius * radius;
        double[] tmpOut = new double[2];
        // 找到离宿主点最近的直线主 Piece，用以排除主机自身上下游正常延续，但严查一切支流与 jn 汇流点
        Piece hostPc = null;
        double hostD2 = Double.POSITIVE_INFINITY;
        for (Piece p : win) {
            if (p.offshore || p.pl == null) continue;
            MeanderEngine.closestOnPoly(p.pl, hx, hz, tmpOut);
            if (tmpOut[0] < hostD2) { hostD2 = tmpOut[0]; hostPc = p; }
        }
        for (Piece p : win) {
            if (p.offshore || p.pl == null) continue;
            Poly pl = p.pl;
            if (p.jn != null) {
                for (int j = 0; j < p.jn.length; j += 2) {
                    double jt = p.jn[j];
                    int k = Math.min(pl.xs.length - 1, Math.max(0, (int) Math.round(jt * (pl.xs.length - 1))));
                    double dx = pl.xs[k] - qx, dz = pl.zs[k] - qz;
                    if (dx * dx + dz * dz <= r2) return true;
                }
            }
            if (p == hostPc) continue;
            // 若该段为外部支流（与宿主不首尾相接，或本身为分支段 taper != 0），距离靠近即触发隔离
            boolean isContinuation = hostPc != null && p.taper == 0 && (
                HydroState.hypotFast(p.p2x - hostPc.p0x, p.p2z - hostPc.p0z) < 12.0
                || HydroState.hypotFast(p.p0x - hostPc.p2x, p.p0z - hostPc.p2z) < 12.0);
            if (isContinuation) continue;
            if (qx < pl.minX - radius || qx > pl.maxX + radius || qz < pl.minZ - radius || qz > pl.maxZ + radius) continue;
            MeanderEngine.closestOnPoly(pl, qx, qz, tmpOut);
            if (tmpOut[0] <= r2) return true;
        }
        return false;
    }

}
