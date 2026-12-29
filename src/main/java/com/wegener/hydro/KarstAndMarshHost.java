package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.ElevationCap;
import static com.wegener.hydro.MacroHydro.*;

/**
 * Karst subterranean conduits & headwaters, marsh cell water balance & host geometry,
 * and FastScape tile hydro / macro sink snapshots.
 */
final class KarstAndMarshHost {
    private KarstAndMarshHost() {}

    static final MarshCell NO_MARSH_CELL =
        new MarshCell(0, 0, MARSH_NONE, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0);

    static final KarstConduit NO_KARST_CONDUIT = new KarstConduit(
        Long.MIN_VALUE, 0, 0, 0, 0, new double[0], new double[0], new double[0],
        0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0.0, 0.0
    );

    /** 构造瓦片 (tx, tz) 覆盖 [tx*512-128 .. (tx+1)*512+128] 所需的 3×3 河段与湿湖查询器。 */
    public static FastScapeTileHydro fastScapeTileHydro(int tx, int tz) {
        State st = HydroState.state();
        double tMinX = tx * (double) CELL - 508.0;
        double tMaxX = (tx + 1) * (double) CELL + 508.0;
        double tMinZ = tz * (double) CELL - 508.0;
        double tMaxZ = (tz + 1) * (double) CELL + 508.0;
        java.util.ArrayList<Piece> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ccx = tx + dx, ccz = tz + dz;
                HCell c = HydroSolver.cell(st, ccx, ccz);
                if (!c.river && !c.wash) continue;
                for (Piece pc : ChannelNetwork.cellPieces(st, ccx, ccz)) {
                    if (pc.offshore || pc.wash || pc.pl == null || pc.pl.xs.length < 2) continue;
                    Poly pl = pc.pl;
                    if (pl.maxX < tMinX - pc.wMax || pl.minX > tMaxX + pc.wMax
                            || pl.maxZ < tMinZ - pc.wMax || pl.minZ > tMaxZ + pc.wMax) continue;
                    if (list == null) list = new java.util.ArrayList<>(16);
                    list.add(pc);
                }
            }
        }
        Piece[] pieceArr = (list == null || list.isEmpty()) ? ChannelNetwork.NO_PIECES : list.toArray(ChannelNetwork.NO_PIECES);
        MacroLakes.WetLake[] wb = MacroLakes.wetBoxesAt(st, tx, tz);
        return new FastScapeTileHydro(st, pieceArr, wb);
    }

    /**
     * 0.6.0 给 MountainFastScape Stage-1 宏瓦片使用的轻量格级河/湖汇点（仅查 512m HCell，
     * 绝不触发 window()/cellPieces()/Poly 构建）：命中常流主河格心（≤165m）或湿湖格返回对齐水面，否则 NaN。
     */
    public static double fastScapeMacroSink(double x, double z, double hm) {
        State st = HydroState.state();
        int cx = HydroState.cellX(x), cz = HydroState.cellZ(z);
        HCell c = HydroSolver.cell(st, cx, cz);
        if (c.lake && !c.dryLake && Double.isFinite(c.level)) {
            double lv = ElevationCap.softTopCap(c.level);
            return hm <= lv + 2.5 ? lv : Double.NaN;
        }
        if (c.river && !c.wash && Double.isFinite(c.level)) {
            double dx = x - HydroState.cellCenter(cx), dz = z - HydroState.cellCenter(cz);
            if (dx * dx + dz * dz <= 165.0 * 165.0) {
                double lv2 = HydroSolver.cellLevelPass2(st, cx, cz);
                return Math.max(SEA + 0.5, ElevationCap.softTopCap(Double.isFinite(lv2) ? lv2 : c.level));
            }
        }
        return Double.NaN;
    }

    /** 格级 FastScape Stage-1 河/湖汇点查询（返回 0=无, 1=湿湖, 2=常流主河；水位写入 outLv[0]）。 */
    public static int fastScapeMacroCellSink(int cx, int cz, double[] outLv) {
        State st = HydroState.state();
        HCell c = HydroSolver.cell(st, cx, cz);
        if (c.lake && !c.dryLake && Double.isFinite(c.level)) {
            outLv[0] = ElevationCap.softTopCap(c.level);
            return 1;
        }
        if (c.river && !c.wash && Double.isFinite(c.level)) {
            double cLv2 = HydroSolver.cellLevelPass2(st, cx, cz);
            double lv0 = Math.max(SEA + 0.5, ElevationCap.softTopCap(Double.isFinite(cLv2) ? cLv2 : c.level));
            outLv[0] = lv0;
            if (outLv.length >= 4) {
                if (c.dir >= 0 && c.dir < 8) {
                    int nx = cx + NEIGHBORS[c.dir][0], nz = cz + NEIGHBORS[c.dir][1];
                    HCell dn = HydroSolver.cell(st, nx, nz);
                    double dnRaw = (dn.river && !dn.wash) ? HydroSolver.cellLevelPass2(st, nx, nz) : dn.level;
                    double dnLv = Double.isFinite(dnRaw) ? Math.max(SEA + 0.5, ElevationCap.softTopCap(dnRaw)) : lv0;
                    outLv[1] = NEIGHBORS[c.dir][0] * 256.0;
                    outLv[2] = NEIGHBORS[c.dir][1] * 256.0;
                    outLv[3] = Math.min(lv0, 0.5 * (lv0 + dnLv));
                } else {
                    outLv[1] = 0.0; outLv[2] = 0.0; outLv[3] = lv0;
                }
            }
            return 2;
        }
        return 0;
    }

    /**
     * 0.6.0 给 MountainFastScape 提供的 3A 河道汇入端元信息（零新水文求解器，直接读主河网）：
     * out4 = {riverDist(签名到水缘距离; 槽内<=0, 无河9999), riverBedH(水面对齐标高; 无河NaN),
     *         riverHalfWidth(湿槽半宽), fpFade(0谷底泛滥带 -> 1谷坡外)}。
     */
    public static void fastScapeSinkInfo(double x, double z, double[] out4) {
        State st = HydroState.state();
        Piece[] win = ChannelNetwork.window(st, HydroState.cellX(x), HydroState.cellZ(z));
        if (win.length == 0) {
            out4[0] = 9999.0; out4[1] = Double.NaN; out4[2] = 0.0; out4[3] = 1.0;
            return;
        }
        evalFastScapePieces(st, win, x, z, x, z, Double.NaN, out4, new double[2], new double[3]);
    }

    static void evalFastScapePieces(State st, Piece[] win, double x, double z, double wx, double wz,
                                            double hmOrNaN, double[] out4, double[] out, double[] hyd) {
        final double maxDist = 140.0;
        double bestDistEdge = 9999.0;
        double bestWL = Double.NaN;
        double bestHW = 0.0;
        // 流域侵蚀基准面控制：以水平主河水位 wlPiece 为基准，用 C1 平滑权重 wP = 1-sstep(65,140,distEdge) 的
        // Boltzmann 软最小融合多条相邻河段（既杜绝 dist=140 处硬切换断崖，又绝不抬高远岸喀斯特/山谷）
        double baseRef = Double.POSITIVE_INFINITY;
        double baseSumW = 0.0;
        double baseSumWL = 0.0;
        double maxBaseW = 0.0;
        boolean found = false;
        for (Piece pc : win) {
            if (pc.offshore || pc.wash || pc.pl == null || pc.pl.xs.length < 2) continue;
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
                        double bd = ((pc.isHead && pc.headTaperWidth) ? 0.25 : 0.85) * backD;
                        d = Math.sqrt(d * d + bd * bd);
                    }
                }
            }
            if (d > pc.wMax + maxDist) continue;
            double t = pl.ts[bi] + (pl.ts[bi + 1] - pl.ts[bi]) * bu;
            double fw = pc.mouthFlareAt(t);
            if (!Double.isNaN(pc.tMouth)) {
                double fanLen = pc.seaCliffW >= 0.35
                    ? 24.0 + 18.0 * (1.0 - pc.seaCliffW)
                    : 1.65 * (30.0 + 14.0 * Math.sqrt(Math.max(0.0, pc.c.q))) + pl.amax + 36.0;
                double proj = (wx - pc.wMouthX) * pc.wMouthDx + (wz - pc.wMouthZ) * pc.wMouthDz;
                if (proj > fanLen) {
                    double gSea = HydroState.sstep01((t - (pc.tMouth - 0.22)) / 0.14);
                    double fadeSpan = pc.seaCliffW >= 0.35 ? 32.0 : 96.0;
                    if (1.0 - gSea * HydroState.sstep01((proj - fanLen) / fadeSpan) <= 0.05) continue;
                }
            }
            double q = Math.max(0.0, MeanderEngine.qAt(t, pc.q0, pc.q1, pc.q2, pc.jn));
            double lvPre;
            if (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) {
                lvPre = !Double.isNaN(pc.l1) ? pc.l1 : InlandBasins.height(st, HydroState.cellX(pc.p1x), HydroState.cellZ(pc.p1z));
            } else if (pc.fallDrop > 0) {
                double uFall = (t - (pc.fallT - pc.fallHw)) / (2.0 * pc.fallHw);
                double tw = 0.25 * t + 0.75 * HydroState.sstep01(uFall);
                double a0w = (1.0 - tw) * (1.0 - tw), a1w = 2.0 * tw * (1.0 - tw), a2w = tw * tw;
                lvPre = a0w * pc.l0 + a1w * pc.l1 + a2w * pc.l2;
            } else {
                lvPre = pc.nonFallLevelAt(t);
            }
            double relief = 1.0 - ((1.0 - t) * (1.0 - t) * pl.lw0 + 2.0 * t * (1.0 - t) * pl.lw1 + t * t * pl.lw2);
            ChannelNetwork.evalPieceHydraulics(pc, t, q, 0.0, lvPre, relief, 0.0, 0.0, fw, 0.0, true, hyd);
            double halfW = hyd[0] + (pc.island != null ? pc.island.scourAt(t) : 0.0);
            if (pc.losingEnd && t > 0.55) {
                double uDry = HydroState.sstep01((t - 0.55) / 0.30);
                if (uDry >= 0.98) continue;
                double loseT = HydroState.sstep01((t - 0.55) / 0.37);
                double wWash = WASH_W0 + WASH_WQ * Math.sqrt(q);
                halfW = (halfW + (wWash - halfW) * loseT) * (1.0 - uDry);
            }
            halfW = Math.max(1.0, halfW);
            double distEdge = d - halfW;
            if (distEdge <= maxDist) {
                double wlPiece = ElevationCap.softTopCap(RiverCarver.seaSnapFor(lvPre, pc.seaSnapFloor));
                double wP = 1.0 - HydroState.sstep01((Math.max(0.0, distEdge) - 65.0) / 75.0);
                if (wP > 1e-6) {
                    if (wP > maxBaseW) maxBaseW = wP;
                    if (!Double.isFinite(baseRef)) {
                        baseRef = wlPiece;
                        baseSumW = wP;
                        baseSumWL = wP * wlPiece;
                    } else if (wlPiece < baseRef) {
                        double scale = Math.exp((wlPiece - baseRef) / 14.0);
                        baseSumW = baseSumW * scale + wP;
                        baseSumWL = baseSumWL * scale + wP * wlPiece;
                        baseRef = wlPiece;
                    } else {
                        double bw = wP * Math.exp((baseRef - wlPiece) / 14.0);
                        baseSumW += bw;
                        baseSumWL += bw * wlPiece;
                    }
                }
                if (!found || distEdge < bestDistEdge) {
                    found = true;
                    bestDistEdge = distEdge;
                    bestHW = halfW;
                    bestWL = wlPiece;
                }
            }
        }
        double softBaseLevel = baseSumW > 1e-9 ? (baseSumWL / baseSumW) : Double.NaN;
        if (!found) {
            out4[0] = 9999.0; out4[1] = Double.NaN; out4[2] = 0.0; out4[3] = 1.0;
            if (out4.length >= 6) {
                out4[4] = softBaseLevel;
                out4[5] = maxBaseW;
            }
            return;
        }
        double hm = Double.isNaN(hmOrNaN) ? MacroTerrain.heightMacro(x, z) : hmOrNaN;
        double cut = Math.max(0.0, hm - bestWL);
        double gorgeTight = HydroState.sstep01((cut - 10.0) / 22.0);
        double fpInner = 16.0 - 11.5 * gorgeTight;
        double fpOuter = 82.0 - 58.0 * gorgeTight;
        double fpFade = HydroState.sstep01((Math.max(0.0, bestDistEdge) - fpInner) / Math.max(1.0, fpOuter - fpInner));
        out4[0] = bestDistEdge;
        out4[1] = bestWL;
        out4[2] = bestHW;
        out4[3] = fpFade;
        if (out4.length >= 6) {
            out4[4] = softBaseLevel;
            out4[5] = maxBaseW;
        }
    }

    static boolean isKarstStaticCandidate(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Boolean cached = st.karstStatic.get(k);
        if (cached != null) return cached;
        boolean ok = false;
        double h = InlandBasins.height(st, cx, cz);
        if (h >= SEA + 3.0) {
            double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
            double[] uw = ChannelNetwork.unwarp(st, ccx, ccz);
            if (!MacroTerrain.hasActiveVolcanoConeWithinQ(uw[0], uw[1], 0.78)) {
                double pClim = HydroSolver.precip(st, cx, cz);
                double tCell = HydroSolver.cellTemp(st, cx, cz);
                if (pClim >= KARST_MIN_PRECIP && tCell >= KARST_MIN_TEMP) {
                    double[] tg = MacroTerrain.geology(ccx, ccz);
                    double[] g = com.wegener.terrain.Geology.fromGeology(tg, pClim, tCell);
                    if (g[com.wegener.terrain.Geology.CARBONATE] >= KARST_MIN_CARB
                            && g[com.wegener.terrain.Geology.VOLC] < 0.25
                            && HydroState.preHydroHeight(uw[0], uw[1]) >= SEA + 12.0) {
                        ok = true;
                    }
                }
            }
        }
        if (st.karstStatic.size() > CACHE_MAX) st.karstStatic.clear();
        Boolean prev = st.karstStatic.putIfAbsent(k, ok);
        return prev != null ? prev : ok;
    }

    /** 纯 O(1) 无递归地形坡脚搜索：沿喀斯特格轴线 (up->dn) 在 f∈[0.50, 0.86] 定位岩溶陡崖/山梁进入下游河谷的真实坡脚点。 */
    static double[] karstResurgenceFoot(State st, double upX, double upZ, double dnX, double dnZ, double targetBankH) {
        double bestX = upX + 0.50 * (dnX - upX), bestZ = upZ + 0.50 * (dnZ - upZ);
        double bestH = Double.POSITIVE_INFINITY, bestF = 0.50;
        for (int i = 0; i < 16; i++) {
            double f = 0.50 + 0.36 * i / 15.0;
            double wx = upX + f * (dnX - upX), wz = upZ + f * (dnZ - upZ);
            double[] rw = ChannelNetwork.unwarp(st, wx, wz);
            double hf = HydroState.preHydroHeight(rw[0], rw[1]);
            if (hf < bestH) {
                bestH = hf;
                bestX = wx;
                bestZ = wz;
                bestF = f;
            }
            if (hf <= targetBankH + 2.0) {
                bestH = hf;
                bestX = wx;
                bestZ = wz;
                bestF = f;
                break;
            }
        }
        return new double[]{bestX, bestZ, bestH, bestF};
    }

    static boolean qualifiesKarstConduitCell(State st, int cx, int cz, double h, double qIn,
                                                     int ux, int uz, int prevKarstLen) {
        if (!isKarstStaticCandidate(st, cx, cz)) return false;
        if (MacroLakes.isCandidateLakeCell(st, cx, cz, h, HydroSolver.fillLevel(st, cx, cz))) return false;
        if (prevKarstLen == 0) {
            double uh = InlandBasins.height(st, ux, uz);
            if (!HydroSolver.drainsRaw(st, ux, uz) && MacroLakes.isCandidateLakeCell(st, ux, uz, uh, HydroSolver.fillLevel(st, ux, uz))) return false;
        }
        int dir = HydroSolver.d8(st, cx, cz, h);
        if (dir < 0 || dir > 7) return false;
        int dnx = cx + NEIGHBORS[dir][0], dnz = cz + NEIGHBORS[dir][1];
        double dnH = InlandBasins.height(st, dnx, dnz);
        if (dnH < SEA + 2.0) return false;
        if (!HydroSolver.drainsRaw(st, dnx, dnz) && MacroLakes.isCandidateLakeCell(st, dnx, dnz, dnH, HydroSolver.fillLevel(st, dnx, dnz))) return false;
        double dnCcx = HydroState.cellCenter(dnx), dnCcz = HydroState.cellCenter(dnz);
        double[] dnUw = ChannelNetwork.unwarp(st, dnCcx, dnCcz);
        if (MacroTerrain.hasActiveVolcanoConeWithinQ(dnUw[0], dnUw[1], 0.78)) return false;
        if (isMarshNmsPeak(st, cx, cz) || isMarshNmsPeak(st, dnx, dnz)) return false;

        // 避开距海 ≤2 格近岸短桩区间（确保大泉涌出口距海 ≥3 粗格，纯地形 O(1) 无环检查）
        int tx = dnx, tz = dnz, td = HydroSolver.d8(st, tx, tz, dnH);
        for (int step = 0; step < 2; step++) {
            if (td < 0 || td > 7) return false;
            tx += NEIGHBORS[td][0];
            tz += NEIGHBORS[td][1];
            double th = InlandBasins.height(st, tx, tz);
            if (th < SEA) return false;
            td = HydroSolver.d8(st, tx, tz, th);
        }

        int uDir = -1;
        for (int k = 0; k < 8; k++) {
            if (ux + NEIGHBORS[k][0] == cx && uz + NEIGHBORS[k][1] == cz) { uDir = k; break; }
        }
        double upCcx = HydroState.cellCenter(ux), upCcz = HydroState.cellCenter(uz);
        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);

        double dnFloor = Math.min(dnH, Math.min(HydroState.preHydroHeight(dnUw[0], dnUw[1]), HydroSolver.segFloor(st, cx, cz, dir)));
        double dnBase = Math.max(SEA + 0.8, dnFloor - HydroSolver.bankHeight(dnx, dnz, qIn) - 1.5);
        double dnBankTarget = Math.max(SEA + 2.3, dnFloor);
        double[] resFoot = karstResurgenceFoot(st, ccx, ccz, dnCcx, dnCcz, dnBankTarget);
        if (resFoot[2] - dnBankTarget > KARST_MAX_RESURG_CUT) return false;

        double sx = 0.5 * (upCcx + ccx), sz = 0.5 * (upCcz + ccz);
        double[] ponorRw = ChannelNetwork.unwarp(st, sx, sz);
        double hPonor = HydroState.preHydroHeight(ponorRw[0], ponorRw[1]);
        double upFloor = uDir >= 0
            ? Math.min(InlandBasins.height(st, ux, uz), Math.min(HydroSolver.segMidFloor(st, ux, uz, uDir), hPonor))
            : Math.min(InlandBasins.height(st, ux, uz), hPonor);
        if (upFloor < dnBase + 2.0) return false;
        double ponorEst = Math.max(dnBase + 1.5, upFloor - HydroSolver.bankHeight(ux, uz, qIn));
        double phreatic = Math.min(4.0, 0.25 * (ponorEst - dnBase));

        double ex = resFoot[0], ez = resFoot[1], hRes = resFoot[2];
        double minIntOv = Double.POSITIVE_INFINITY;
        double maxMidOv = Double.NEGATIVE_INFINITY;
        double maxConvex = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 9; i++) {
            double u = 0.15 + 0.70 * i / 8.0;
            double px, pz;
            if (u <= 0.5) {
                double s = u * 2.0;
                px = sx + (ccx - sx) * s;
                pz = sz + (ccz - sz) * s;
            } else {
                double s = (u - 0.5) * 2.0;
                px = ccx + (ex - ccx) * s;
                pz = ccz + (ez - ccz) * s;
            }
            double[] rw = ChannelNetwork.unwarp(st, px, pz);
            double hSurf = HydroState.preHydroHeight(rw[0], rw[1]);
            double gradeY = dnBase + phreatic * (1.0 - u);
            double ov = hSurf - gradeY;
            if (ov < KARST_MIN_OV) return false;
            if (ov < minIntOv) minIntOv = ov;
            if (u >= 0.30 && u <= 0.70 && ov > maxMidOv) maxMidOv = ov;
            if (u >= 0.20 && u <= 0.80) {
                double hChord = hPonor + (hRes - hPonor) * u;
                double conv = hSurf - hChord;
                if (conv > maxConvex) maxConvex = conv;
            }
        }
        if (maxMidOv < KARST_MID_OV) return false;
        if (prevKarstLen == 0) {
            boolean ridgeBar = maxConvex >= KARST_MIN_CONVEX;
            boolean scarpBar = maxMidOv >= KARST_SCARP_MID_OV && minIntOv >= KARST_SCARP_MIN_OV && maxConvex >= -2.0;
            if (!ridgeBar && !scarpBar) return false;
        }
        return true;
    }

    /** 0.6.0 C-Fusion 查询指定世界坐标包围盒（含洞门与封水壳缓冲）附近活跃的端到端喀斯特暗河走廊（非碳酸盐区块 O(1) 早退）。 */
    public static java.util.List<KarstConduit> karstConduitsNear(int minX, int minZ, int maxX, int maxZ) {
        State st = HydroState.state();
        int c0x = HydroState.cellX(minX) - 1, c1x = HydroState.cellX(maxX) + 1;
        int c0z = HydroState.cellZ(minZ) - 1, c1z = HydroState.cellZ(maxZ) + 1;
        java.util.List<KarstConduit> out = null;
        java.util.HashSet<Long> seenIds = null;
        for (int cz = c0z; cz <= c1z; cz++) {
            for (int cx = c0x; cx <= c1x; cx++) {
                if (!isKarstStaticCandidate(st, cx, cz)) continue;
                HCell c = HydroSolver.cell(st, cx, cz);
                if (!c.karst) continue;
                KarstConduit kc = karstConduitForCell(st, cx, cz);
                if (kc == NO_KARST_CONDUIT) continue;
                if (maxX < kc.minX() || minX > kc.maxX() || maxZ < kc.minZ() || minZ > kc.maxZ()) continue;
                if (seenIds == null) {
                    seenIds = new java.util.HashSet<>(4);
                    out = new java.util.ArrayList<>(2);
                }
                if (seenIds.add(kc.id())) out.add(kc);
            }
        }
        return out == null ? java.util.Collections.emptyList() : out;
    }

    /**
     * 查询与 [minX..maxX, minZ..maxZ] 外扩 margin 格窗口重叠的真实岩壁喀斯特干流源头：
     * 返回 {hx, hz, dx0, dz0, lv0, Drainage.HEAD_KARST_CAVE, poolR}，供深层溶洞系统配对刻蚀伏流大泉洞口。
     */
    public static java.util.List<double[]> karstRiverHeadwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        State st = HydroState.state();
        int cx0 = Math.floorDiv((int) Math.floor(minX - margin - 128.0), CELL);
        int cx1 = Math.floorDiv((int) Math.floor(maxX + margin + 128.0), CELL);
        int cz0 = Math.floorDiv((int) Math.floor(minZ - margin - 128.0), CELL);
        int cz1 = Math.floorDiv((int) Math.floor(maxZ + margin + 128.0), CELL);
        java.util.List<double[]> out = new java.util.ArrayList<>();
        for (int cz = cz0; cz <= cz1; cz++) {
            for (int cx = cx0; cx <= cx1; cx++) {
                HCell hc = HydroSolver.cell(st, cx, cz);
                if (hc == null || !hc.river || hc.wash || !Double.isFinite(hc.level) || hc.level < SEA + 4.0) continue;
                for (Piece pc : ChannelNetwork.cellPieces(st, cx, cz)) {
                    if (!pc.isHead || !pc.karstHead || pc.ownerCx != cx || pc.ownerCz != cz) continue;
                    double[] hw = pc.headWorld(st);
                    if (hw[0] < minX - margin || hw[0] > maxX + margin
                        || hw[1] < minZ - margin || hw[1] > maxZ + margin) continue;
                    double poolR = Math.max(3.5, Math.min(8.0, com.wegener.hydro.Discharge.halfWidth(pc.q0) * 1.15));
                    out.add(new double[]{hw[0], hw[1], hw[2], hw[3], pc.l0, 2.0, poolR});
                }
            }
        }
        return out;
    }

    /** 现代冰川消融带实景冰舌/冰拱门河源查询：{hx, hz, dnUx, dnUz, lv, portalHalfW, meltQ}。 */
    public static java.util.List<double[]> glacialPortalHeadwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        State st = HydroState.state();
        int cx0 = Math.floorDiv((int) Math.floor(minX - margin - 128.0), CELL);
        int cx1 = Math.floorDiv((int) Math.floor(maxX + margin + 128.0), CELL);
        int cz0 = Math.floorDiv((int) Math.floor(minZ - margin - 128.0), CELL);
        int cz1 = Math.floorDiv((int) Math.floor(maxZ + margin + 128.0), CELL);
        java.util.List<double[]> out = new java.util.ArrayList<>();
        for (int cz = cz0; cz <= cz1; cz++) {
            for (int cx = cx0; cx <= cx1; cx++) {
                HCell hc = HydroSolver.cell(st, cx, cz);
                if (hc == null || !hc.river || hc.wash || !Double.isFinite(hc.level) || hc.level < SEA + 12.0) continue;
                for (Piece pc : ChannelNetwork.cellPieces(st, cx, cz)) {
                    if (!pc.isHead || !pc.glacialPortal || pc.ownerCx != cx || pc.ownerCz != cz) continue;
                    double[] hw = pc.headWorld(st);
                    if (hw[0] < minX - margin || hw[0] > maxX + margin
                        || hw[1] < minZ - margin || hw[1] > maxZ + margin) continue;
                    double portalW = Math.max(3.2, Math.min(7.5, com.wegener.hydro.Discharge.halfWidth(pc.q0) * 0.58));
                    out.add(new double[]{hw[0], hw[1], hw[2], hw[3], pc.l0, portalW, pc.glacialMeltQ});
                }
            }
        }
        return out;
    }

    static KarstConduit karstConduitForCell(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        KarstConduit cached = st.karstConduits.get(k);
        if (cached != null) return cached;

        // 回溯整条连续喀斯特格链的起点 (startCx, startCz)
        int curX = cx, curZ = cz;
        int guard = 0;
        while (guard++ <= KARST_MAX_CELLS + 1) {
            int mask = ChannelNetwork.d8InMask(st, curX, curZ);
            int upKarstX = Integer.MIN_VALUE, upKarstZ = 0;
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = curX - NEIGHBORS[u][0], uz = curZ - NEIGHBORS[u][1];
                if (!HydroSolver.flowsInto(st, ux, uz, curX, curZ)) continue;
                HCell up = HydroSolver.cell(st, ux, uz);
                if (up.karst && up.dir == u) {
                    upKarstX = ux;
                    upKarstZ = uz;
                    break;
                }
            }
            if (upKarstX == Integer.MIN_VALUE) break;
            curX = upKarstX;
            curZ = upKarstZ;
        }
        int startCx = curX, startCz = curZ;
        long startKey = HydroState.key(startCx, startCz);
        KarstConduit rootCached = st.karstConduits.get(startKey);
        if (rootCached != null) {
            st.karstConduits.putIfAbsent(k, rootCached);
            return rootCached;
        }

        // 查找入口地表湿河 (preCx, preCz)
        int preCx = Integer.MIN_VALUE, preCz = 0;
        double bestPreQ = -1.0;
        int preMask = ChannelNetwork.d8InMask(st, startCx, startCz);
        for (int u = 0; u < 8; u++) {
            if ((preMask & (1 << u)) == 0) continue;
            int ux = startCx - NEIGHBORS[u][0], uz = startCz - NEIGHBORS[u][1];
            if (!HydroSolver.flowsInto(st, ux, uz, startCx, startCz)) continue;
            HCell up = HydroSolver.cell(st, ux, uz);
            if (up.river && !up.wash && up.dir == u && up.q > bestPreQ) {
                bestPreQ = up.q;
                preCx = ux;
                preCz = uz;
            }
        }
        if (preCx == Integer.MIN_VALUE) {
            st.karstConduits.putIfAbsent(k, NO_KARST_CONDUIT);
            return NO_KARST_CONDUIT;
        }

        // 沿下游追踪全链路 [start -> ... -> end] 与出口地表湿河 (postCx, postCz)
        java.util.List<int[]> chainCells = new java.util.ArrayList<>(KARST_MAX_CELLS);
        int wx = startCx, wz = startCz;
        int endCx = startCx, endCz = startCz;
        int postCx = Integer.MIN_VALUE, postCz = 0;
        double qChain = 0.0;
        for (int step = 0; step <= KARST_MAX_CELLS; step++) {
            HCell hc = HydroSolver.cell(st, wx, wz);
            if (!hc.karst) {
                if (hc.river) {
                    postCx = wx;
                    postCz = wz;
                }
                break;
            }
            chainCells.add(new int[]{wx, wz});
            endCx = wx;
            endCz = wz;
            qChain = Math.max(qChain, hc.q);
            if (hc.dir < 0 || hc.dir > 7) break;
            wx += NEIGHBORS[hc.dir][0];
            wz += NEIGHBORS[hc.dir][1];
        }
        if (chainCells.isEmpty() || postCx == Integer.MIN_VALUE) {
            st.karstConduits.putIfAbsent(k, NO_KARST_CONDUIT);
            return NO_KARST_CONDUIT;
        }

        // 读取上游落水洞口与下游大泉洞口的真实反扭曲河道端坐标、水位、Manning 半宽与世界空间切向
        HCell preCell = HydroSolver.cell(st, preCx, preCz);
        HCell postCell = HydroSolver.cell(st, postCx, postCz);
        double[] ponorW = ChannelNetwork.unwarp(st, 0.5 * (HydroState.cellCenter(preCx) + HydroState.cellCenter(startCx)),
                                     0.5 * (HydroState.cellCenter(preCz) + HydroState.cellCenter(startCz)));
        double ponorLv = Double.isFinite(preCell.level) ? preCell.level - 0.5 : InlandBasins.height(st, preCx, preCz) - 1.5;
        double ponorTx = Double.NaN, ponorTz = Double.NaN;
        double ponorRivHw = Double.NaN;
        for (Piece pc : ChannelNetwork.cellPieces(st, preCx, preCz)) {
            if (!pc.wash && pc.outCx == startCx && pc.outCz == startCz && pc.pl != null && pc.pl.xs.length >= 2) {
                int np = pc.pl.xs.length;
                ponorW = ChannelNetwork.unwarp(st, pc.pl.xs[np - 1], pc.pl.zs[np - 1]);
                double mLv = pc.monoLevelAt(st, 1.0);
                if (!Double.isFinite(mLv)) mLv = pc.l2;
                if (Double.isFinite(mLv)) ponorLv = RiverCarver.seaSnapFor(mLv, pc.seaSnapFloor);
                for (int pi = np - 2; pi >= 0; pi--) {
                    double[] rPrev = ChannelNetwork.unwarp(st, pc.pl.xs[pi], pc.pl.zs[pi]);
                    double tdx = ponorW[0] - rPrev[0], tdz = ponorW[1] - rPrev[1];
                    double tLen = HydroState.hypotFast(tdx, tdz);
                    if (tLen >= 16.0 || pi == 0) {
                        if (tLen > 1e-6) {
                            ponorTx = tdx / tLen;
                            ponorTz = tdz / tLen;
                        }
                        break;
                    }
                }
                double[] hyd = new double[3];
                double qEnd = Math.max(0.0, MeanderEngine.qAt(1.0, pc.q0, pc.q1, pc.q2, pc.jn));
                ChannelNetwork.evalPieceHydraulics(pc, 1.0, qEnd, 0.0, ponorLv, 1.0 - pc.pl.lw2, 0.0, 0.0, 1.0, 0.0, false, hyd);
                ponorRivHw = Math.max(2.5, Math.min(10.0, hyd[0]));
                break;
            }
        }
        double[] resurgW = ChannelNetwork.unwarp(st, 0.5 * (HydroState.cellCenter(endCx) + HydroState.cellCenter(postCx)),
                                      0.5 * (HydroState.cellCenter(endCz) + HydroState.cellCenter(postCz)));
        double resurgLv = Double.isFinite(postCell.level) ? postCell.level + 0.5 : InlandBasins.height(st, postCx, postCz) - 1.5;
        double resurgTx = Double.NaN, resurgTz = Double.NaN;
        double resurgRivHw = Double.NaN;
        for (Piece pc : ChannelNetwork.cellPieces(st, postCx, postCz)) {
            if (!pc.wash && pc.inCx == endCx && pc.inCz == endCz && pc.pl != null && pc.pl.xs.length >= 2) {
                int np = pc.pl.xs.length;
                resurgW = ChannelNetwork.unwarp(st, pc.pl.xs[0], pc.pl.zs[0]);
                double mLv = pc.monoLevelAt(st, 0.0);
                if (!Double.isFinite(mLv)) mLv = pc.l0;
                if (Double.isFinite(mLv)) resurgLv = RiverCarver.seaSnapFor(mLv, pc.seaSnapFloor);
                for (int pi = 1; pi < np; pi++) {
                    double[] rNext = ChannelNetwork.unwarp(st, pc.pl.xs[pi], pc.pl.zs[pi]);
                    double tdx = rNext[0] - resurgW[0], tdz = rNext[1] - resurgW[1];
                    double tLen = HydroState.hypotFast(tdx, tdz);
                    if (tLen >= 16.0 || pi == np - 1) {
                        if (tLen > 1e-6) {
                            resurgTx = tdx / tLen;
                            resurgTz = tdz / tLen;
                        }
                        break;
                    }
                }
                double[] hyd = new double[3];
                double qStart = Math.max(0.0, MeanderEngine.qAt(0.0, pc.q0, pc.q1, pc.q2, pc.jn));
                ChannelNetwork.evalPieceHydraulics(pc, 0.0, qStart, 0.0, resurgLv, 1.0 - pc.pl.lw0, 0.0, 0.0, 1.0, 0.0, false, hyd);
                resurgRivHw = Math.max(2.5, Math.min(10.0, hyd[0]));
                break;
            }
        }
        ponorLv = Math.max(SEA + 2.0, ponorLv);
        resurgLv = Math.max(SEA + 1.0, Math.min(ponorLv - 0.5, resurgLv));
        if (!Double.isFinite(ponorRivHw)) ponorRivHw = Discharge.halfWidth(qChain);
        if (!Double.isFinite(resurgRivHw)) resurgRivHw = Discharge.halfWidth(qChain);

        int nCtrl = 2 + chainCells.size();
        double[] ctrlX = new double[nCtrl];
        double[] ctrlZ = new double[nCtrl];
        ctrlX[0] = ponorW[0]; ctrlZ[0] = ponorW[1];
        for (int i = 0; i < chainCells.size(); i++) {
            double[] cw = ChannelNetwork.unwarp(st, HydroState.cellCenter(chainCells.get(i)[0]), HydroState.cellCenter(chainCells.get(i)[1]));
            ctrlX[i + 1] = cw[0];
            ctrlZ[i + 1] = cw[1];
        }
        ctrlX[nCtrl - 1] = resurgW[0]; ctrlZ[nCtrl - 1] = resurgW[1];
        if (!Double.isFinite(ponorTx)) {
            double dx0 = ctrlX[1] - ctrlX[0], dz0 = ctrlZ[1] - ctrlZ[0];
            double dl0 = Math.max(1e-6, HydroState.hypotFast(dx0, dz0));
            ponorTx = dx0 / dl0; ponorTz = dz0 / dl0;
        }
        if (!Double.isFinite(resurgTx)) {
            double dx1 = ctrlX[nCtrl - 1] - ctrlX[nCtrl - 2], dz1 = ctrlZ[nCtrl - 1] - ctrlZ[nCtrl - 2];
            double dl1 = Math.max(1e-6, HydroState.hypotFast(dx1, dz1));
            resurgTx = dx1 / dl1; resurgTz = dz1 / dl1;
        }

        double qMidX, qMidZ, tMidDx, tMidDz;
        if (nCtrl == 3) {
            qMidX = 0.25 * ctrlX[0] + 0.50 * ctrlX[1] + 0.25 * ctrlX[2];
            qMidZ = 0.25 * ctrlZ[0] + 0.50 * ctrlZ[1] + 0.25 * ctrlZ[2];
            tMidDx = ctrlX[2] - ctrlX[0];
            tMidDz = ctrlZ[2] - ctrlZ[0];
        } else {
            qMidX = 0.5 * (ctrlX[1] + ctrlX[2]);
            qMidZ = 0.5 * (ctrlZ[1] + ctrlZ[2]);
            tMidDx = ctrlX[2] - ctrlX[1];
            tMidDz = ctrlZ[2] - ctrlZ[1];
        }
        double tMidLen = Math.max(1e-6, HydroState.hypotFast(tMidDx, tMidDz));
        double tMidX = tMidDx / tMidLen, tMidZ = tMidDz / tMidLen;

        double seg1Len = HydroState.hypotFast(qMidX - ctrlX[0], qMidZ - ctrlZ[0]);
        double dot0 = ((qMidX - ctrlX[0]) * ponorTx + (qMidZ - ctrlZ[0]) * ponorTz) / Math.max(1e-6, seg1Len);
        double h0 = Math.max(18.0, Math.min(48.0, (0.24 + 0.10 * Math.max(0.0, dot0)) * seg1Len));
        double h1 = 0.36 * seg1Len;
        double c10x = ctrlX[0] + h0 * ponorTx, c10z = ctrlZ[0] + h0 * ponorTz;
        double c11x = qMidX - h1 * tMidX, c11z = qMidZ - h1 * tMidZ;

        double pEndX = ctrlX[nCtrl - 1], pEndZ = ctrlZ[nCtrl - 1];
        double seg2Len = HydroState.hypotFast(pEndX - qMidX, pEndZ - qMidZ);
        double dot2 = ((pEndX - qMidX) * resurgTx + (pEndZ - qMidZ) * resurgTz) / Math.max(1e-6, seg2Len);
        double h2 = 0.36 * seg2Len;
        double h3 = Math.max(18.0, Math.min(48.0, (0.24 + 0.10 * Math.max(0.0, dot2)) * seg2Len));
        double c20x = qMidX + h2 * tMidX, c20z = qMidZ + h2 * tMidZ;
        double c21x = pEndX - h3 * resurgTx, c21z = pEndZ - h3 * resurgTz;

        int nPts = 64 * chainCells.size() + 1;
        double[] xs = new double[nPts];
        double[] zs = new double[nPts];
        double[] wYs = new double[nPts];
        double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
        double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;

        for (int i = 0; i < nPts; i++) {
            double uGlobal = (double) i / (nPts - 1);
            double px, pz;
            if (uGlobal <= 0.5) {
                double s = uGlobal * 2.0, om = 1.0 - s;
                double om2 = om * om, s2 = s * s;
                px = om2 * om * ctrlX[0] + 3.0 * om2 * s * c10x + 3.0 * om * s2 * c11x + s2 * s * qMidX;
                pz = om2 * om * ctrlZ[0] + 3.0 * om2 * s * c10z + 3.0 * om * s2 * c11z + s2 * s * qMidZ;
            } else {
                double s = (uGlobal - 0.5) * 2.0, om = 1.0 - s;
                double om2 = om * om, s2 = s * s;
                px = om2 * om * qMidX + 3.0 * om2 * s * c20x + 3.0 * om * s2 * c21x + s2 * s * pEndX;
                pz = om2 * om * qMidZ + 3.0 * om2 * s * c20z + 3.0 * om * s2 * c21z + s2 * s * pEndZ;
            }
            xs[i] = px;
            zs[i] = pz;
            double drop = Math.max(0.5, ponorLv - resurgLv);
            double phreatic = Math.min(4.0, 0.25 * drop);
            double wY;
            if (uGlobal < 0.18) {
                double f = uGlobal / 0.18;
                wY = ponorLv - (drop - phreatic) * HydroState.sstep01(f) - phreatic * 0.15 * f;
            } else {
                double f = (uGlobal - 0.18) / 0.82;
                wY = resurgLv + phreatic * 0.85 * (1.0 - f);
            }
            if (uGlobal >= 0.08 && uGlobal <= 0.92) {
                double roofY = HydroState.preHydroHeight(px, pz);
                wY = Math.max(resurgLv, Math.min(wY, roofY - 7.0));
            }
            if (i > 0 && wY > wYs[i - 1]) wY = wYs[i - 1];
            wYs[i] = wY;

            bMinX = Math.min(bMinX, px); bMaxX = Math.max(bMaxX, px);
            bMinZ = Math.min(bMinZ, pz); bMaxZ = Math.max(bMaxZ, pz);
            minY = Math.min(minY, (int) Math.floor(wY) - 8);
            maxY = Math.max(maxY, (int) Math.ceil(wY) + 18);
        }

        double minSurfHw = Math.min(ponorRivHw, resurgRivHw);
        double hw = Math.max(3.0, Math.min(minSurfHw * 0.92, Math.min(7.5, Discharge.halfWidth(qChain) * 0.72)));
        double pad = Math.max(hw, Math.max(ponorRivHw, resurgRivHw)) + 20.0;
        double phase = 6.283185307179586 * HydroState.hash01(st.seed ^ 0xCA4571L, startCx, startCz);
        int sideSign = HydroState.hash01(st.seed ^ 0xCA4572L, startCx, startCz) < 0.5 ? 1 : -1;
        long id = HydroState.rawKey(startCx, startCz);
        KarstConduit res = new KarstConduit(
            id, startCx, startCz, endCx, endCz, xs, zs, wYs,
            bMinX - pad, bMaxX + pad, bMinZ - pad, bMaxZ + pad,
            minY, maxY, qChain, hw, phase, sideSign, ponorRivHw, resurgRivHw
        );

        for (int[] ch : chainCells) {
            KarstConduit prev = st.karstConduits.putIfAbsent(HydroState.key(ch[0], ch[1]), res);
            if (prev != null) res = prev;
        }
        return res;
    }

    /**
     * 纯静态地形/地质/气候大泽适宜度评分（绝不读取 flow/flowPair/水域状态，严格保持 P8 无环性与 P6 顺序无关性）。
     * 仅在低平沉积盆地且处于温带–亚热带湿润带或暖旱强蒸散过渡带的非极峰非湖常规排水河格返回正分。
     */
    static double marshStaticScore(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        Double cached = st.marshScore.get(k);
        if (cached != null) return cached;
        double score = computeMarshStaticScore(st, cx, cz);
        if (st.marshScore.size() > CACHE_MAX) st.marshScore.clear();
        Double prev = st.marshScore.putIfAbsent(k, score);
        return prev != null ? prev : score;
    }

    static int staticUpstreamCount(State st, int cx, int cz, int maxCount) {
        int count = 0;
        int[] qx = new int[maxCount + 8];
        int[] qz = new int[maxCount + 8];
        int head = 0, tail = 0;
        qx[tail] = cx; qz[tail] = cz; tail++;
        while (head < tail && count < maxCount) {
            int x = qx[head], z = qz[head];
            head++;
            int mask = ChannelNetwork.d8InMask(st, x, z);
            for (int u = 0; u < 8; u++) {
                if ((mask & (1 << u)) == 0) continue;
                int ux = x - NEIGHBORS[u][0], uz = z - NEIGHBORS[u][1];
                count++;
                if (count >= maxCount) return maxCount;
                if (tail < qx.length) {
                    qx[tail] = ux; qz[tail] = uz; tail++;
                }
            }
        }
        return count;
    }

    static double computeMarshStaticScore(State st, int cx, int cz) {
        double h = InlandBasins.height(st, cx, cz);
        if (h < SEA + 1.0 || h > 102.0) return 0.0;
        if (!HydroSolver.drainsRaw(st, cx, cz) && MacroLakes.isCandidateLakeCell(st, cx, cz, h, HydroSolver.fillLevel(st, cx, cz))) return 0.0;
        int d = HydroSolver.d8(st, cx, cz, h);
        if (d < 0 || d > 7) return 0.0;
        int dnx = cx + NEIGHBORS[d][0], dnz = cz + NEIGHBORS[d][1];
        double hn = InlandBasins.height(st, dnx, dnz);
        if (hn < SEA - 1.0) return 0.0;
        double stepDist = (d & 1) == 1 ? 1.41421356237 : 1.0;
        double dh = Math.max(0.0, h - hn) / stepDist;
        if (dh > 4.6) return 0.0;

        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
        double rawH = com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz);
        if (rawH > h + MTN_SUPPRESS || com.wegener.terrain.macro.MacroTerrain.hasActiveVolcanoConeWithinQ(ccx, ccz, 0.80)) {
            return 0.0;
        }
        double[] tg = com.wegener.terrain.macro.MacroTerrain.geology(ccx, ccz);
        boolean flatLowland = dh <= 2.2 && h <= 92.0 && tg[3] < 0.42;
        if (tg[0] >= 24.0 || tg[3] >= 0.52 || tg[4] >= 24.0 || tg[14] >= 12.0) return 0.0;
        if (tg[2] < 0.14 && !flatLowland) return 0.0;

        double tCell = HydroSolver.cellTemp(st, cx, cz);
        double pClim = HydroSolver.precip(st, cx, cz);
        boolean humidBelt = (tCell >= 4.0 && tCell <= 26.0 && pClim >= 0.34);
        boolean evapBelt = (tCell >= 14.0 && tCell <= 32.0 && pClim >= 0.12 && pClim < 0.34);
        if (!humidBelt && !evapBelt) return 0.0;

        int upCount = staticUpstreamCount(st, cx, cz, 24);
        if (upCount < 5) return 0.0;

        double flatW = HydroState.sstep01((4.6 - dh) / 4.0);
        double sedW = HydroState.sstep01((Math.max(tg[2], flatLowland ? 0.24 : 0.0) - 0.12) / 0.58);
        double lowW = 1.0 - HydroState.sstep01((h - 72.0) / 30.0);
        double upW = 0.55 + 0.45 * (Math.log1p(upCount) / Math.log1p(24.0));
        int inDeg = Integer.bitCount(ChannelNetwork.d8InMask(st, cx, cz));
        double degFactor = humidBelt
            ? (1.0 - 0.08 * Math.min(3, Math.max(0, inDeg - 1)))
            : (1.0 + 0.30 * Math.max(0, inDeg - 1));
        double score = (0.15 + 0.85 * flatW * (0.40 + 0.60 * sedW) * (0.45 + 0.55 * lowW))
            * upW * degFactor;
        return score + 1e-6 * HydroSolver.tieBreak(st, cx, cz);
    }

    static boolean isMarshNmsPeak(State st, int cx, int cz) {
        double s = marshStaticScore(st, cx, cz);
        if (s <= 0.28) return false;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = cx + dx, nz = cz + dz;
                double sn = marshStaticScore(st, nx, nz);
                if (sn > s + 1e-12) return false;
                if (Math.abs(sn - s) <= 1e-12 && HydroState.rawKey(nx, nz) < HydroState.rawKey(cx, cz)) return false;
            }
        }
        return true;
    }

    static MarshCell settleMarshWaterBalance(State st, int cx, int cz, double qAvail,
                                                     double pClim, double pMm, double petMm, double tCell,
                                                     boolean hasUpPerennial) {
        double qMin = pClim >= 0.34 ? 7.5 : 5.5;
        if (qAvail < qMin) return NO_MARSH_CELL;
        double ccx = HydroState.cellCenter(cx), ccz = HydroState.cellCenter(cz);
        double h = InlandBasins.height(st, cx, cz);
        if (com.wegener.terrain.macro.MacroTerrain.heightMacro(ccx, ccz) > h + MTN_SUPPRESS) {
            return NO_MARSH_CELL;
        }
        int dir = HydroSolver.d8(st, cx, cz, h);
        if (dir < 0 || dir > 7) return NO_MARSH_CELL;
        double fdx = NEIGHBORS[dir][0], fdz = NEIGHBORS[dir][1];
        double fLen = HydroState.hypotFast(fdx, fdz);
        if (fLen > 1e-6) { fdx /= fLen; fdz /= fLen; }
        double score = marshStaticScore(st, cx, cz);
        double normScore = Math.min(1.0, score / 1.4);
        double eUnit = (MacroClimate.PAN_EVAP_K * petMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
        double pDirect = (pMm / MacroClimate.HYDRO_MM_UNIT) * AREA_UNIT;
        double eNetUnit = Math.max(0.0, eUnit - pDirect);
        double phi = petMm / Math.max(15.0, pMm);
        double qScale = HydroState.sstep01((qAvail - 6.0) / 48.0);
        double potFrac = Math.min(0.88, (0.28 + 0.56 * qScale) * (0.55 + 0.45 * normScore));

        int mode;
        double areaFrac;
        double eMarsh;
        double qOut;
        if (pClim >= 0.34) {
            mode = MARSH_THROUGHPUT;
            areaFrac = potFrac;
            double maxLoss = Math.min(qAvail * 0.22, potFrac * Math.max(0.08, eNetUnit) * 0.45 + 0.03 * qAvail);
            double minKeep = Math.max(HydroSolver.riverNeed(cx, cz, pClim, phi, tCell), qAvail * 0.76);
            eMarsh = Math.max(0.0, Math.min(maxLoss, qAvail - minKeep));
            qOut = Math.max(0.0, qAvail - eMarsh);
        } else {
            double need = HydroSolver.riverNeed(cx, cz, pClim, phi, tCell);
            double minRiverOut = Math.max(need, 3.0);
            double aridBoost = 1.0 + 1.8 * HydroState.sstep01((0.34 - pClim) / 0.20);
            double evapCap = Math.max(0.85, eNetUnit) * 1.35 * aridBoost;
            double rawEvap = potFrac * evapCap;
            double stepDistDown = (dir & 1) == 1 ? 1.41421356237 : 1.0;
            double hDown = Math.max(SEA - 0.5, InlandBasins.height(st, cx + NEIGHBORS[dir][0], cz + NEIGHBORS[dir][1]));
            double dhDown = Math.max(0.0, h - hDown) / stepDistDown;
            boolean canHoldTerminal = hasUpPerennial && h >= SEA + 1.0 && h <= 88.0 && dhDown <= 4.0;
            if (canHoldTerminal && (qAvail - rawEvap < minRiverOut || (rawEvap >= qAvail * 0.78 && qAvail <= 30.0))) {
                mode = MARSH_TERMINAL;
                eMarsh = qAvail;
                qOut = 0.0;
                areaFrac = Math.max(0.30, Math.min(0.88, qAvail / Math.max(2.0, evapCap)));
            } else {
                if (pClim < 0.24 || qAvail <= minRiverOut + 0.05) {
                    return NO_MARSH_CELL;
                }
                mode = MARSH_EVAP_ATTEN;
                areaFrac = potFrac;
                eMarsh = Math.max(0.0, Math.min(qAvail - minRiverOut, Math.min(qAvail * 0.62, rawEvap)));
                qOut = Math.max(0.0, qAvail - eMarsh);
            }
        }
        return new MarshCell(cx, cz, mode, areaFrac, qAvail, qOut, eMarsh, tCell, pClim, score, fdx, fdz);
    }

    /** 查询 {@code (cx, cz)} 经 {@code flowPair} 与 5×5 NMS 确立的大泽核心水文格（非大泽格 O(1) 返回 {@code null}）。 */
    public static MarshCell marshCellAt(int cx, int cz) {
        return marshCellAt(HydroState.state(), cx, cz);
    }

    static MarshCell marshCellAt(State st, int cx, int cz) {
        long k = HydroState.key(cx, cz);
        MarshCell mc = st.marshCells.get(k);
        if (mc != null) {
            return mc == NO_MARSH_CELL ? null : mc;
        }
        if (!isMarshNmsPeak(st, cx, cz)) {
            if (st.marshCells.size() > CACHE_MAX) st.marshCells.clear();
            st.marshCells.putIfAbsent(k, NO_MARSH_CELL);
            return null;
        }
        HydroSolver.flowPair(st, cx, cz);
        mc = st.marshCells.get(k);
        if (mc == null && st.qSed.containsKey(k)) {
            st.qSed.remove(k);
            HydroSolver.flowPair(st, cx, cz);
            mc = st.marshCells.get(k);
        }
        return (mc == null || mc == NO_MARSH_CELL) ? null : mc;
    }

    /** 供 {@code GreatMarshes} 获取宿主河道世界坐标折线、单调水位及终端入流端元数据（非大泽格返回 {@code null}）。 */
    public static MarshHostInfo marshHostInfo(int cx, int cz) {
        State st = HydroState.state();
        MarshCell mc = marshCellAt(st, cx, cz);
        if (mc == null) return null;
        HCell c = HydroSolver.cell(st, cx, cz);
        if (mc.mode() == MARSH_TERMINAL) {
            int dMask = ChannelNetwork.d8InMask(st, cx, cz);
            java.util.List<TermInflow> collected = new java.util.ArrayList<>(4);
            java.util.List<Long> keys = new java.util.ArrayList<>(4);
            double defaultLv = InlandBasins.height(st, cx, cz);
            for (int u = 0; u < 8; u++) {
                if ((dMask & (1 << u)) == 0) continue;
                int ux = cx - NEIGHBORS[u][0], uz = cz - NEIGHBORS[u][1];
                HCell up = HydroSolver.cell(st, ux, uz);
                if (up.river && !up.wash && up.dir == u && up.q > 0.0) {
                    for (Piece upPc : ChannelNetwork.cellPieces(st, ux, uz)) {
                        if (!upPc.wash && upPc.outCx == cx && upPc.outCz == cz && upPc.pl != null && upPc.pl.xs.length >= 2) {
                            int n = upPc.pl.xs.length;
                            double[] wEnd = ChannelNetwork.unwarp(st, upPc.pl.xs[n - 1], upPc.pl.zs[n - 1]);
                            double[] wPrev = ChannelNetwork.unwarp(st, upPc.pl.xs[Math.max(0, n - 2)], upPc.pl.zs[Math.max(0, n - 2)]);
                            double tdx = wEnd[0] - wPrev[0], tdz = wEnd[1] - wPrev[1];
                            double tlen = HydroState.hypotFast(tdx, tdz);
                            double tx = tlen > 1e-6 ? tdx / tlen : mc.flowDx();
                            double tz = tlen > 1e-6 ? tdz / tlen : mc.flowDz();
                            double qEnd = MeanderEngine.qAt(1.0, upPc.q0, upPc.q1, upPc.q2, upPc.jn);
                            double hw = Discharge.halfWidth(Math.max(1.0, qEnd));
                            double lv = upPc.monoLevelAt(st, 1.0);
                            if (!Double.isFinite(lv)) lv = Double.isFinite(up.level) ? up.level : defaultLv;
                            lv = RiverCarver.seaSnapFor(lv, upPc.seaSnapFloor);
                            collected.add(new TermInflow(wEnd[0], wEnd[1], tx, tz, hw, lv, up.q));
                            keys.add(HydroState.rawKey(ux, uz));
                            break;
                        }
                    }
                } else if (up.lake && !up.dryLake && MacroLakes.isExorheicWetLakeCell(st, ux, uz)) {
                    double qLk = HydroSolver.flow(st, ux, uz);
                    if (qLk > 0.0) {
                        double inX = 0.5 * (HydroState.cellCenter(cx) + HydroState.cellCenter(ux));
                        double inZ = 0.5 * (HydroState.cellCenter(cz) + HydroState.cellCenter(uz));
                        double dx = HydroState.cellCenter(cx) - HydroState.cellCenter(ux), dz = HydroState.cellCenter(cz) - HydroState.cellCenter(uz);
                        double dl = Math.max(1e-6, HydroState.hypotFast(dx, dz));
                        double hw = Discharge.halfWidth(Math.max(1.0, qLk));
                        double lkLv = MacroLakes.lakeLevelOf(st, ux, uz);
                        double lv = Double.isFinite(lkLv) ? lkLv : defaultLv;
                        collected.add(new TermInflow(inX, inZ, dx / dl, dz / dl, hw, lv, qLk));
                        keys.add(HydroState.rawKey(ux, uz));
                    }
                }
            }
            if (collected.isEmpty()) return null;
            int nIn = collected.size();
            Integer[] order = new Integer[nIn];
            for (int i = 0; i < nIn; i++) order[i] = i;
            java.util.Arrays.sort(order, (a, b) -> {
                int cmp = Double.compare(collected.get(b).q(), collected.get(a).q());
                return cmp != 0 ? cmp : Long.compare(keys.get(a), keys.get(b));
            });
            TermInflow[] sorted = new TermInflow[nIn];
            double minInLv = Double.POSITIVE_INFINITY;
            for (int i = 0; i < nIn; i++) {
                sorted[i] = collected.get(order[i]);
                if (sorted[i].lv() < minInLv) minInLv = sorted[i].lv();
            }
            TermInflow primary = sorted[0];
            double flatFloor = InlandBasins.height(st, cx, cz);
            double marshWL = Math.max(SEA + 0.55, Math.min(minInLv - 0.15, flatFloor - 0.85));
            marshWL = Math.min(marshWL, minInLv >= SEA + 0.65 ? minInLv - 0.10 : minInLv);
            return new MarshHostInfo(mc, marshWL, null, null, null, null,
                minInLv, marshWL,
                primary.x(), primary.z(), primary.tx(), primary.tz(), primary.hw(), primary.lv(),
                sorted);
        }
        if (!c.river) return null;
        Piece[] pcs = ChannelNetwork.cellPieces(st, cx, cz);
        Piece mainPc = null;
        double bestQ = -1.0;
        for (Piece pc : pcs) {
            if (pc.wash || pc.offshore || pc.pl == null || pc.pl.xs.length < 2) continue;
            if (pc.taper == 0 || pc.taper == 3 || (pc.isHead && pc.taper == 1)) {
                double pq = Math.max(pc.q0, pc.q2);
                if (pq > bestQ) { bestQ = pq; mainPc = pc; }
            }
        }
        if (mainPc == null) {
            for (Piece pc : pcs) {
                if (!pc.wash && !pc.offshore && pc.pl != null && pc.pl.xs.length >= 2) {
                    double pq = Math.max(pc.q0, pc.q2);
                    if (pq > bestQ) { bestQ = pq; mainPc = pc; }
                }
            }
        }
        if (mainPc == null) return null;
        final int NS = 13;
        double[] spX = new double[NS], spZ = new double[NS], spLv = new double[NS], spHW = new double[NS];
        for (int i = 0; i < NS; i++) {
            double t = i / (double) (NS - 1);
            double[] mp = MeanderEngine.polyAt(mainPc.pl, t);
            double[] wp = ChannelNetwork.unwarp(st, mp[0], mp[1]);
            spX[i] = wp[0];
            spZ[i] = wp[1];
            double lvT = mainPc.monoLevelAt(st, t);
            if (!Double.isFinite(lvT)) {
                lvT = (1.0 - t) * (1.0 - t) * mainPc.l0 + 2.0 * t * (1.0 - t) * mainPc.l1 + t * t * mainPc.l2;
            }
            spLv[i] = RiverCarver.seaSnapFor(lvT, mainPc.seaSnapFloor);
            double qt = MeanderEngine.qAt(t, mainPc.q0, mainPc.q1, mainPc.q2, mainPc.jn);
            spHW[i] = Discharge.halfWidth(Math.max(1.0, qt));
        }
        double inLv = spLv[2];
        double outLv = spLv[NS - 3];
        if (!Double.isFinite(inLv) || !Double.isFinite(outLv) || inLv < SEA + 0.65) return null;
        double marshWL = Math.max(SEA + 0.55, 0.5 * (inLv + outLv));
        marshWL = Math.min(inLv, Math.max(outLv, marshWL));
        return new MarshHostInfo(mc, marshWL, spX, spZ, spLv, spHW,
            inLv, outLv, spX[0], spZ[0], mc.flowDx(), mc.flowDz(), spHW[0], spLv[0], null);
    }

}
