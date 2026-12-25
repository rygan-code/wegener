package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;

import static com.wegener.worldgen.CavernFieldPlanner.*;
import static com.wegener.worldgen.CavernFieldPlanner.evaluateChunkActions;
import static com.wegener.worldgen.CavernFieldPlanner.hash01;
import static com.wegener.worldgen.DeepCavernsPlanner.*;

/**
 * 喀斯特地下暗河管道、伏流溶洞大厅、干燥喀斯特溶洞与钟乳/边石坝/天窗规划器，
 * 从 {@link DeepCavernsPlanner} 拆出，与原实现逐字节一致。
 */
final class KarstCavernPlanner {
    private KarstCavernPlanner() {}

    private static final int DRY_KARST_CELL = 320;

    private static final class State {
        final long seed, epoch;
        final java.util.concurrent.ConcurrentHashMap<Long, ResurgenceSpec> resurgences = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Object> resLocks = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, ResurgenceSpec> dryKarstSpecs = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Object> dryKarstLocks = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, ConduitCavernSpec> conduitSpecs = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Long, Object> conduitLocks = new java.util.concurrent.ConcurrentHashMap<>();

        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE;

    private static State stateFor(long seed) {
        long e = com.wegener.util.SeedEpoch.world();
        State s = STATE;
        if (s != null && s.seed == seed && s.epoch == e) return s;
        if (!MacroTerrain.isBoundTo(seed)) return new State(seed, e);
        synchronized (KarstCavernPlanner.class) {
            e = com.wegener.util.SeedEpoch.world();
            s = STATE;
            if (s == null || s.seed != seed || s.epoch != e) {
                s = new State(seed, e);
                STATE = s;
            }
            return s;
        }
    }

    static void clearState() {
        STATE = null;
    }

    private static final class ResurgenceSpec {
        final double hx, hz, ux, uz, nx, nz, phase;
        final int waterY, sideSign;
        final boolean deepConnected;
        final double sMax, sPortal, poolR, hwHall, hallPeakH, galleryRW, galleryArchH;
        final double minX, maxX, minZ, maxZ;
        final int minY, maxY;
        final double[] gx, gy, gz;   // 伴生干燥溶道底面 Y 节点序列（行走空气始于 gy+1）
        ResurgenceSpec(double hx, double hz, double ux, double uz, double nx, double nz, double phase,
                       int waterY, int sideSign, boolean deepConnected, double sMax, double sPortal, double poolR,
                       double hwHall, double hallPeakH, double galleryRW, double galleryArchH,
                       double minX, double maxX, double minZ, double maxZ, int minY, int maxY,
                       double[] gx, double[] gy, double[] gz) {
            this.hx = hx; this.hz = hz; this.ux = ux; this.uz = uz; this.nx = nx; this.nz = nz; this.phase = phase;
            this.waterY = waterY; this.sideSign = sideSign; this.deepConnected = deepConnected; this.sMax = sMax; this.sPortal = sPortal; this.poolR = poolR;
            this.hwHall = hwHall; this.hallPeakH = hallPeakH; this.galleryRW = galleryRW; this.galleryArchH = galleryArchH;
            this.minX = minX; this.maxX = maxX; this.minZ = minZ; this.maxZ = maxZ;
            this.minY = minY; this.maxY = maxY;
            this.gx = gx; this.gy = gy; this.gz = gz;
        }
    }

    /** 检查给定喀斯特溶洞溪源是否成功斜通接入深层 {@code DeepCaverns} 地下暗河干廊（离线门禁与探针用）。 */
    static boolean hasDeepConnectedKarstResurgence(long seed, double hx, double hz,
                                                          double dx0, double dz0, double lv0, int minBuildY) {
        State st = stateFor(seed);
        ResurgenceSpec sp = resurgenceSpec(st, seed, hx, hz, dx0, dz0, lv0, 6.5, minBuildY);
        return sp != null && sp.deepConnected;
    }

    /**
     * 计算单区块的喀斯特深层贯通伏流溶洞与伴生干燥溶道体素计划（与常规 {@link #evaluateChunkActions} 分离，
     * 不破坏浅表干洞屏蔽不变量）：含覆岩自适应大型涌水大厅、钟乳石柱、干燥踏步台与宽大斜降干溶道。
     */
    static ChunkPlan evaluateKarstResurgences(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        // 伏流源头可在区块外 ≤180 格（CARBONATE≥0.28），须覆盖 R=56/112/168 三环全向保守采样，防止碳酸盐边界跨块漏封壳渗漏
        double cxMid = x0 + 8.0, czMid = z0 + 8.0;
        boolean hasCarbNear = Geology.at(cxMid, czMid)[Geology.CARBONATE] >= 0.08;
        if (!hasCarbNear) {
            final double[] RADII = {56.0, 112.0, 168.0};
            outerCarb:
            for (double rRing : RADII) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        if (Geology.at(cxMid + dx * rRing, czMid + dz * rRing)[Geology.CARBONATE] >= 0.08) {
                            hasCarbNear = true;
                            break outerCarb;
                        }
                    }
                }
            }
        }
        if (!hasCarbNear) return null;

        java.util.List<double[]> creekHeads = Drainage.karstHeadwatersNear(x0, z0, x0 + 15, z0 + 15, 180.0);
        java.util.List<double[]> riverHeads = MacroHydro.karstRiverHeadwatersNear(x0, z0, x0 + 15, z0 + 15, 180.0);
        if (creekHeads.isEmpty() && riverHeads.isEmpty()) return null;
        java.util.List<double[]> heads;
        if (riverHeads.isEmpty()) {
            heads = creekHeads;
        } else if (creekHeads.isEmpty()) {
            heads = riverHeads;
        } else {
            heads = new java.util.ArrayList<>(creekHeads.size() + riverHeads.size());
            heads.addAll(creekHeads);
            for (double[] rh : riverHeads) {
                boolean dup = false;
                for (double[] ch : creekHeads) {
                    if ((int) Math.round(ch[5]) == Drainage.HEAD_KARST_CAVE
                        && Math.hypot(rh[0] - ch[0], rh[1] - ch[1]) < 12.0) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) heads.add(rh);
            }
        }

        State st = stateFor(seed);
        java.util.List<ResurgenceSpec> active = null;
        java.util.List<Double> activePoolR = null;
        int planMinY = Integer.MAX_VALUE, planMaxY = Integer.MIN_VALUE;
        for (double[] hw : heads) {
            if ((int) Math.round(hw[5]) != Drainage.HEAD_KARST_CAVE) continue;
            double pR = Math.max(3.5, hw[6]);
            ResurgenceSpec sp = resurgenceSpec(st, seed, hw[0], hw[1], hw[2], hw[3], hw[4], pR, minBuildY);
            if (sp == null) continue;
            if (x0 + 15 < sp.minX || x0 > sp.maxX || z0 + 15 < sp.minZ || z0 > sp.maxZ) continue;
            if (active == null) {
                active = new java.util.ArrayList<>(2);
                activePoolR = new java.util.ArrayList<>(2);
            }
            active.add(sp);
            activePoolR.add(pR);
            if (sp.minY < planMinY) planMinY = sp.minY;
            if (sp.maxY > planMaxY) planMaxY = sp.maxY;
        }
        if (active == null) return null;

        int hardMin = Math.max(minBuildY + 4, planMinY);
        int hardMax = Math.min(MAX_CAVE_Y, planMaxY);
        if (hardMax <= hardMin) return null;
        ChunkPlan plan = new ChunkPlan(x0, z0, hardMin, hardMax);

        for (int i = 0; i < active.size(); i++) {
            stampResurgenceSpec(plan, active.get(i), surfFloor, activePoolR.get(i), hardMin, hardMax);
        }
        return plan;
    }

    private record HallSpec(
        double sCenter, double halfLen, double hallHw, double hallPeakH,
        double islandS, double islandLat, double islandR,
        int sideSign, boolean hasRimstone, int rimBaseY, double breakdownVol
    ) {}

    private record SkylightSpec(
        double x, double z, double sCenter, double radius, int waterY, long skySeed,
        double topFunnelR, double talusR, double talusH
    ) {}

    private record ConduitCavernSpec(
        HallSpec[] halls, SkylightSpec[] skylights, ResurgenceSpec[] branches,
        double minX, double maxX, double minZ, double maxZ, int minY, int maxY
    ) {}

    private static final ConduitCavernSpec NO_CONDUIT_CAVERN = new ConduitCavernSpec(
        new HallSpec[0], new SkylightSpec[0], new ResurgenceSpec[0], 1, -1, 1, -1, 0, -1);

    private static ConduitCavernSpec conduitSpec(State st, long seed, MacroHydro.KarstConduit kc, int minBuildY) {
        long rk = kc.id();
        ConduitCavernSpec cached = st.conduitSpecs.get(rk);
        if (cached != null) return cached == NO_CONDUIT_CAVERN ? null : cached;
        Object lock = st.conduitLocks.computeIfAbsent(rk, __ -> new Object());
        synchronized (lock) {
            cached = st.conduitSpecs.get(rk);
            if (cached != null) {
                st.conduitLocks.remove(rk, lock);
                return cached == NO_CONDUIT_CAVERN ? null : cached;
            }
            ConduitCavernSpec sp = buildConduitCavernSpec(st, seed, kc, minBuildY);
            if (st.conduitSpecs.size() > 4096) st.conduitSpecs.clear();
            ConduitCavernSpec prev = st.conduitSpecs.putIfAbsent(rk, sp != null ? sp : NO_CONDUIT_CAVERN);
            ConduitCavernSpec out = prev != null ? prev : sp;
            st.conduitLocks.remove(rk, lock);
            return out == NO_CONDUIT_CAVERN ? null : out;
        }
    }

    /** 只读查询暗河首个天然崩塌天窗信息 {@code {x, z, radius, sCenter}}，无则 {@code null}。 */
    static double[] conduitSkylightInfo(long seed, MacroHydro.KarstConduit kc) {
        if (kc == null) return null;
        ConduitCavernSpec sp = conduitSpec(stateFor(seed), seed, kc, -64);
        if (sp == null || sp.skylights.length == 0) return null;
        SkylightSpec sk = sp.skylights[0];
        return new double[]{sk.x, sk.z, sk.radius, sk.sCenter};
    }

    /** 只读查询暗河全部力学天窗信息 {@code {{x, z, radius, sCenter, topFunnelR}...}}。 */
    static double[][] conduitSkylightsInfo(long seed, MacroHydro.KarstConduit kc) {
        if (kc == null) return new double[0][];
        ConduitCavernSpec sp = conduitSpec(stateFor(seed), seed, kc, -64);
        if (sp == null || sp.skylights.length == 0) return new double[0][];
        double[][] out = new double[sp.skylights.length][5];
        for (int i = 0; i < sp.skylights.length; i++) {
            SkylightSpec sk = sp.skylights[i];
            out[i] = new double[]{sk.x, sk.z, sk.radius, sk.sCenter, sk.topFunnelR};
        }
        return out;
    }

    /** 只读查询暗河溶洞统计 {@code {halls, branches, skylightCount, rimstoneHalls}}，供离线探针与渲染器校验。 */
    static int[] conduitCavernStats(long seed, MacroHydro.KarstConduit kc) {
        if (kc == null) return new int[4];
        ConduitCavernSpec sp = conduitSpec(stateFor(seed), seed, kc, -64);
        if (sp == null) return new int[4];
        int rim = 0;
        for (HallSpec h : sp.halls) {
            if (h.hasRimstone) rim++;
        }
        return new int[]{sp.halls.length, sp.branches.length, sp.skylights.length, rim};
    }

    private static double[] conduitPointAtS(double[] xs, double[] zs, double[] wYs, double[] arc, double s) {
        int n = xs.length;
        double totalLen = arc[n - 1];
        if (s <= 0.0) {
            double dx = xs[1] - xs[0], dz = zs[1] - zs[0], dl = Math.max(1e-6, Math.hypot(dx, dz));
            return new double[]{xs[0], zs[0], wYs[0], dx / dl, dz / dl};
        }
        if (s >= totalLen) {
            double dx = xs[n - 1] - xs[n - 2], dz = zs[n - 1] - zs[n - 2], dl = Math.max(1e-6, Math.hypot(dx, dz));
            return new double[]{xs[n - 1], zs[n - 1], wYs[n - 1], dx / dl, dz / dl};
        }
        for (int i = 0; i < n - 1; i++) {
            if (s <= arc[i + 1] + 1e-6) {
                double segLen = Math.max(1e-6, arc[i + 1] - arc[i]);
                double u = Math.max(0.0, Math.min(1.0, (s - arc[i]) / segLen));
                double dx = xs[i + 1] - xs[i], dz = zs[i + 1] - zs[i];
                return new double[]{
                    xs[i] + u * dx,
                    zs[i] + u * dz,
                    wYs[i] + u * (wYs[i + 1] - wYs[i]),
                    dx / segLen,
                    dz / segLen
                };
            }
        }
        return new double[]{xs[n - 1], zs[n - 1], wYs[n - 1], 1.0, 0.0};
    }

    private static ConduitCavernSpec buildConduitCavernSpec(State st, long seed, MacroHydro.KarstConduit kc, int minBuildY) {
        double[] xs = kc.xs(), zs = kc.zs(), wYs = kc.waterYs();
        int nPts = xs.length;
        if (nPts < 2) return null;
        double[] arc = new double[nPts];
        for (int i = 1; i < nPts; i++) {
            arc[i] = arc[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        double totalLen = arc[nPts - 1];
        if (totalLen < 4.0) return null;

        int hardMinY = Math.max(MIN_Y, minBuildY + 4);
        double minX = kc.minX(), maxX = kc.maxX(), minZ = kc.minZ(), maxZ = kc.maxZ();
        int minY = kc.minY(), maxY = kc.maxY();

        // 1) 第一性条件涌现溶蚀穹顶大厅：真实 3D 洞腔/裂隙交汇（混合溶蚀）× 水力坡降突变与褶皱构造弱带（0..5 座，不保底）
        java.util.List<HallSpec> halls = new java.util.ArrayList<>(5);
        java.util.List<double[]> hallPts = new java.util.ArrayList<>(5); // {px, pz, wY, tectWeak, hallDriver}
        for (double sProbe = 65.0; sProbe <= totalLen - 65.0; sProbe += 18.0) {
            double[] pt = conduitPointAtS(xs, zs, wYs, arc, sProbe);
            double px = pt[0], pz = pt[1], wY = pt[2], tx = pt[3], tz = pt[4];
            double nx = -tz, nz = tx;
            double surfC = MacroErosion.finalHeight(px, pz);
            double ov = surfC - wY;
            if (ov < 11.0) continue;

            double[] g = Geology.at(px, pz);
            double[] rg = Relief.geology(px, pz);
            double carb = g[Geology.CARBONATE];
            if (carb < 0.36) continue;

            double ovMinSide = Math.min(
                MacroErosion.finalHeight(px + 16.0 * nx, pz + 16.0 * nz) - wY,
                MacroErosion.finalHeight(px - 16.0 * nx, pz - 16.0 * nz) - wY);
            if (ovMinSide < 8.5) continue;

            double[] caveF = evalRealCaveField(seed, px, wY, pz, g, rg, surfC, hardMinY);
            double cheeseEx = caveF[0], kRivProx = caveF[1], fissProx = caveF[2], openHits = caveF[3], tectWeak = caveF[4];
            double mixingDrive = Math.max(sstep(0.0, 0.22, cheeseEx),
                Math.max(kRivProx, Math.max(fissProx, sstep(1.0, 4.0, openHits))));

            double[] ptPrev = conduitPointAtS(xs, zs, wYs, arc, Math.max(0.0, sProbe - 36.0));
            double[] ptNext = conduitPointAtS(xs, zs, wYs, arc, Math.min(totalLen, sProbe + 36.0));
            double sUp = (ptPrev[2] - wY) / Math.max(1.0, sProbe - Math.max(0.0, sProbe - 36.0));
            double sDn = (wY - ptNext[2]) / Math.max(1.0, Math.min(totalLen, sProbe + 36.0) - sProbe);
            double gradBreak = sstep(0.025, 0.11, sUp - sDn);
            double dotTan = Math.max(-1.0, Math.min(1.0, ptPrev[3] * ptNext[3] + ptPrev[4] * ptNext[4]));
            double bendBoost = 0.45 * (1.0 - dotTan);
            double hydTectDrive = Math.max(gradBreak, bendBoost) * sstep(0.25, 0.68, tectWeak);

            double hallDriver = sstep(0.36, 0.68, carb) * Math.max(mixingDrive, hydTectDrive);
            if (hallDriver < 0.34) continue;

            double ovFactor = sstep(12.0, 34.0, ov);
            double hallHw = Math.min(18.0, Math.max(kc.halfWidth() * 1.55,
                kc.halfWidth() * (1.65 + 0.85 * Math.max(ovFactor, hallDriver))));
            double hallHalfLen = 20.0 + 20.0 * Math.max(ovFactor, 0.7 * hallDriver);
            double hallPeakH = Math.min(
                Math.min(24.0, Math.max(10.5, 11.0 + 13.0 * ovFactor * (0.65 + 0.35 * hallDriver))),
                Math.max(9.5, ovMinSide - 4.5));

            boolean mergePrev = false;
            if (!halls.isEmpty()) {
                HallSpec prevH = halls.get(halls.size() - 1);
                if (sProbe - prevH.sCenter < Math.max(55.0, prevH.halfLen + hallHalfLen * 0.65)) {
                    if (hallDriver <= hallPts.get(hallPts.size() - 1)[4]) continue;
                    mergePrev = true;
                }
            }
            if (!mergePrev && halls.size() >= 5) continue;

            int hSideSign = (Math.abs(Math.round(sProbe)) & 1) == 0 ? kc.sideSign() : -kc.sideSign();
            double breakdownVol = Math.max(0.0, hallPeakH - 12.5) * hallHw;
            double islandR = 0.0, islandS = sProbe, islandLat = 0.0;
            if (hallPeakH >= 13.5 && hallHw >= 8.5) {
                islandR = Math.min(4.8, Math.max(2.4, 0.24 * Math.sqrt(breakdownVol)));
                islandLat = -hSideSign * (0.20 * hallHw);
            }
            double maxHallWY = wY;
            for (double sCheck : new double[]{Math.max(0.0, sProbe - 0.58 * hallHalfLen), Math.min(totalLen, sProbe + 0.58 * hallHalfLen)}) {
                double[] ptCheck = conduitPointAtS(xs, zs, wYs, arc, sCheck);
                if (ptCheck[2] > maxHallWY) maxHallWY = ptCheck[2];
            }
            int rimBaseY = (int) Math.ceil(maxHallWY) + 1;
            boolean hasRimstone = rg[5] >= 4.0 && rg[6] >= 0.32 && carb >= 0.42 && hallHw >= 6.5 && ov >= 14.0 && ovMinSide >= 12.0;
            HallSpec hs = new HallSpec(sProbe, hallHalfLen, hallHw, hallPeakH, islandS, islandLat, islandR, hSideSign, hasRimstone, rimBaseY, breakdownVol);
            double[] hp = new double[]{px, pz, wY, tectWeak, hallDriver};
            if (mergePrev) {
                halls.set(halls.size() - 1, hs);
                hallPts.set(hallPts.size() - 1, hp);
            } else {
                halls.add(hs);
                hallPts.add(hp);
            }
        }
        for (int hi = 0; hi < halls.size(); hi++) {
            HallSpec hs = halls.get(hi);
            double[] hp = hallPts.get(hi);
            double hPad = hs.hallHw + 10.0;
            minX = Math.min(minX, hp[0] - hPad - hs.halfLen);
            maxX = Math.max(maxX, hp[0] + hPad + hs.halfLen);
            minZ = Math.min(minZ, hp[1] - hPad - hs.halfLen);
            maxZ = Math.max(maxZ, hp[1] + hPad + hs.halfLen);
            maxY = Math.max(maxY, (int) Math.ceil(hp[2] + hs.hallPeakH + 6.0));
        }

        // 2) 双源岩石力学天窗（0..N 座，绝不保底：Source A 宽大厅/裂隙 Voussoir 拱跨厚比失稳；Source B 穿行既有地表溶斗）
        java.util.List<SkylightSpec> skyList = new java.util.ArrayList<>(3);
        // Source A：沿暗河及已形成溶蚀厅堂检验跨厚比失稳（W / tRoof >= critRatio 且 tRoof <= 7.0 且 effHw >= 5.5）
        for (double sProbe = 75.0; sProbe <= totalLen - 75.0 && skyList.size() < 3; sProbe += 20.0) {
            double[] pt = conduitPointAtS(xs, zs, wYs, arc, sProbe);
            double px = pt[0], pz = pt[1], wY = pt[2];
            double surfH = MacroErosion.finalHeight(px, pz);
            double ov = surfH - wY;
            if (ov < 6.5 || ov > 28.0) continue;

            double effHw = kc.halfWidth();
            double baseVaultH = 8.0;
            double maxHallW = 0.0;
            for (HallSpec h : halls) {
                double dS = Math.abs(sProbe - h.sCenter);
                if (dS < h.halfLen) {
                    double wt = sstep(h.halfLen, 0.22 * h.halfLen, dS);
                    effHw = Math.max(effHw, kc.halfWidth() + (h.hallHw - kc.halfWidth()) * wt);
                    baseVaultH = Math.max(baseVaultH, 8.0 + (h.hallPeakH - 8.0) * wt);
                    if (wt > maxHallW) maxHallW = wt;
                }
            }
            if (effHw < 5.5) continue;

            double[] g = Geology.at(px, pz);
            double[] rg = Relief.geology(px, pz);
            double[] caveF = evalRealCaveField(seed, px, wY, pz, g, rg, surfH, hardMinY);
            double fissProx = caveF[2], openHits = caveF[3], tectWeak = caveF[4];
            if (fissProx < 0.35 && openHits < 2.0 && maxHallW <= 0.5) continue;

            double W = 2.0 * effHw;
            double tRoof = surfH - (wY + baseVaultH);
            double critRatio = Math.max(1.10, 1.35 - 0.25 * tectWeak);
            if (tRoof <= 0.5 || tRoof > 7.0 || (W / Math.max(1.5, tRoof)) < critRatio) continue;

            boolean spaced = true;
            for (SkylightSpec ex : skyList) {
                if (Math.hypot(px - ex.x, pz - ex.z) < 90.0) { spaced = false; break; }
            }
            if (!spaced) continue;

            boolean safeSurface = !WaterFill.isSubmergedColumn((int) Math.floor(px), (int) Math.floor(pz), surfH)
                && WaterFill.lavaTopForBed((int) Math.floor(px), (int) Math.floor(pz), surfH) == WaterFill.NONE
                && Double.isNaN(MacroHydro.waterLevel(px, pz))
                && Double.isNaN(MacroHydro.lakeWaterLevel(px, pz));
            double sMin = surfH, sMax = surfH;
            for (double rr = 12.0; rr <= 24.0 && safeSurface; rr += 12.0) {
                for (int d = 0; d < 8 && safeSurface; d++) {
                    double ang = 2.0 * Math.PI * d / 8.0;
                    double qx = px + rr * Math.cos(ang), qz = pz + rr * Math.sin(ang);
                    double qh = MacroErosion.finalHeight(qx, qz);
                    if (qh < wY + 5.5) { safeSurface = false; break; }
                    if (qh < sMin) sMin = qh;
                    if (qh > sMax) sMax = qh;
                    int ixQ = (int) Math.floor(qx), izQ = (int) Math.floor(qz);
                    if (WaterFill.isSubmergedColumn(ixQ, izQ, qh)
                            || WaterFill.lavaTopForBed(ixQ, izQ, qh) != WaterFill.NONE
                            || !Double.isNaN(MacroHydro.waterLevel(qx, qz))
                            || !Double.isNaN(MacroHydro.lakeWaterLevel(qx, qz))) {
                        safeSurface = false;
                    }
                }
            }
            if (!safeSurface || (sMax - sMin) / 48.0 > 0.38) continue;

            double skyR = Math.min(effHw * 0.62, Math.max(3.0, 0.40 * W - 0.26 * tRoof));
            double topFunnelR = skyR + Math.min(3.5, 0.38 * tRoof + 1.2);
            double talusR = Math.min(effHw * 0.72, skyR * 1.15);
            double talusH = Math.min(Math.max(2.0, 0.48 * tRoof), Math.max(2.0, ov * 0.35));
            long skySeed = seed ^ ((long) Math.round(px) * 0x9E3779B97F4A7C15L) ^ ((long) Math.round(pz) * 0xC2B2AE3D27D4EB4FL);
            skyList.add(new SkylightSpec(px, pz, sProbe, skyR, (int) Math.ceil(wY) - 1, skySeed, topFunnelR, talusR, talusH));
        }

        // Source B：暗河穿行世界既有喀斯特溶斗（findKarstSinkholeInCell）下方时自然崩通成天窗
        int skGx0 = Math.floorDiv((int) Math.floor(kc.minX()) - 32, 224);
        int skGx1 = Math.floorDiv((int) Math.ceil(kc.maxX()) + 32, 224);
        int skGz0 = Math.floorDiv((int) Math.floor(kc.minZ()) - 32, 224);
        int skGz1 = Math.floorDiv((int) Math.ceil(kc.maxZ()) + 32, 224);
        for (int gzS = skGz0; gzS <= skGz1 && skyList.size() < 4; gzS++) {
            for (int gxS = skGx0; gxS <= skGx1 && skyList.size() < 4; gxS++) {
                double[] sh = findKarstSinkholeInCell(seed, gxS, gzS);
                if (sh == null) continue;
                double sx = sh[0], sz = sh[1], sr = sh[2];
                boolean spaced = true;
                for (SkylightSpec ex : skyList) {
                    if (Math.hypot(sx - ex.x, sz - ex.z) < 90.0) { spaced = false; break; }
                }
                if (!spaced) continue;
                double bestD = Double.POSITIVE_INFINITY, bestS = -1.0, bestWY = 64.0;
                for (int i = 0; i < nPts - 1; i++) {
                    double dxS = xs[i + 1] - xs[i], dzS = zs[i + 1] - zs[i];
                    double l2 = dxS * dxS + dzS * dzS;
                    double u = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((sx - xs[i]) * dxS + (sz - zs[i]) * dzS) / l2)) : 0.0;
                    double sAt = arc[i] + u * Math.sqrt(l2);
                    if (sAt < 75.0 || sAt > totalLen - 75.0) continue;
                    double d = Math.hypot(sx - (xs[i] + u * dxS), sz - (zs[i] + u * dzS));
                    if (d < bestD) {
                        bestD = d;
                        bestS = sAt;
                        bestWY = wYs[i] + u * (wYs[i + 1] - wYs[i]);
                    }
                }
                if (bestS < 0.0) continue;
                double effHw = kc.halfWidth();
                for (HallSpec h : halls) {
                    double dS = Math.abs(bestS - h.sCenter);
                    if (dS < h.halfLen) effHw = Math.max(effHw, kc.halfWidth() + (h.hallHw - kc.halfWidth()) * sstep(h.halfLen, 0.22 * h.halfLen, dS));
                }
                double surfH = MacroErosion.finalHeight(sx, sz);
                int ixS = (int) Math.floor(sx), izS = (int) Math.floor(sz);
                boolean safeB = bestD <= effHw + sr
                    && surfH >= bestWY + 5.5
                    && !WaterFill.isSubmergedColumn(ixS, izS, surfH)
                    && WaterFill.lavaTopForBed(ixS, izS, surfH) == WaterFill.NONE
                    && Double.isNaN(MacroHydro.waterLevel(sx, sz))
                    && Double.isNaN(MacroHydro.lakeWaterLevel(sx, sz));
                for (int d = 0; d < 8 && safeB; d++) {
                    double ang = 2.0 * Math.PI * d / 8.0;
                    double qx = sx + 12.0 * Math.cos(ang), qz = sz + 12.0 * Math.sin(ang);
                    double qh = MacroErosion.finalHeight(qx, qz);
                    int ixQ = (int) Math.floor(qx), izQ = (int) Math.floor(qz);
                    if (qh < bestWY + 5.5
                            || WaterFill.isSubmergedColumn(ixQ, izQ, qh)
                            || WaterFill.lavaTopForBed(ixQ, izQ, qh) != WaterFill.NONE
                            || !Double.isNaN(MacroHydro.waterLevel(qx, qz))
                            || !Double.isNaN(MacroHydro.lakeWaterLevel(qx, qz))) {
                        safeB = false;
                    }
                }
                if (safeB && surfH - bestWY >= 6.5) {
                    double topFunnelR = sr + 2.2;
                    double talusR = Math.min(effHw * 0.72, sr * 1.1);
                    double talusH = Math.min(4.5, Math.max(2.0, 0.35 * (surfH - bestWY)));
                    long skySeed = seed ^ ((long) Math.round(sx) * 0x51A4B1L) ^ ((long) Math.round(sz) * 0x51A4C3L);
                    skyList.add(new SkylightSpec(sx, sz, bestS, sr, (int) Math.ceil(bestWY) - 1, skySeed, topFunnelR, talusR, talusH));
                }
            }
        }
        for (SkylightSpec sk : skyList) {
            double sPad = sk.topFunnelR + 6.0;
            minX = Math.min(minX, sk.x - sPad);
            maxX = Math.max(maxX, sk.x + sPad);
            minZ = Math.min(minZ, sk.z - sPad);
            maxZ = Math.max(maxZ, sk.z + sPad);
            maxY = Math.max(maxY, (int) Math.ceil(MacroErosion.finalHeight(sk.x, sk.z)) + 4);
        }

        // 3) 全线双侧主动联通邻近真实 DeepCaverns 深洞/同层及上位干溶洞（绝不生成死胡同假盲洞）
        java.util.List<ResurgenceSpec> branches = new java.util.ArrayList<>(8);
        double[] vorRes = new double[4];
        double lastLeftS = -100.0, lastRightS = -100.0;
        for (double sProbe = 65.0; sProbe <= totalLen - 65.0 && branches.size() < 8; sProbe += 55.0) {
            double[] pt = conduitPointAtS(xs, zs, wYs, arc, sProbe);
            double px = pt[0], pz = pt[1], wY = pt[2], tx = pt[3], tz = pt[4];
            double surfC = MacroErosion.finalHeight(px, pz);
            double ov = surfC - wY;
            if (ov < 14.0) continue;

            double localHw = kc.halfWidth();
            for (HallSpec h : halls) {
                double dS = Math.abs(sProbe - h.sCenter);
                if (dS < h.halfLen) {
                    localHw = Math.max(localHw, kc.halfWidth() + (h.hallHw - kc.halfWidth()) * sstep(h.halfLen, 0.22 * h.halfLen, dS));
                }
            }
            int waterY = (int) Math.ceil(wY) - 1;
            int gy0 = waterY + 2;

            for (int side : new int[]{1, -1}) {
                if (branches.size() >= 8) break;
                if (side > 0 ? (sProbe - lastRightS < 60.0) : (sProbe - lastLeftS < 60.0)) continue;
                double outUx = side * (-tz), outUz = side * tx;
                double perpX = -outUz, perpZ = outUx;
                double hx = px + (localHw + 1.5) * outUx;
                double hz = pz + (localHw + 1.5) * outUz;
                double gx0 = hx + 2.0 * outUx;
                double gz0 = hz + 2.0 * outUz;

                double[] branchTarget = null;
                double baseAng = Math.atan2(outUz, outUx);
                for (double dAng : new double[]{0.0, 0.45, -0.45}) {
                    if (branchTarget != null) break;
                    double rxDir = Math.cos(baseAng + dAng), rzDir = Math.sin(baseAng + dAng);
                    for (double rRay = 20.0; rRay <= 88.0; rRay += 16.0) {
                        double sx = gx0 + rRay * rxDir, sz = gz0 + rRay * rzDir;
                        double[] cand = validateKarstTarget(st, seed, sx, sz, hardMinY, gy0, vorRes);
                        if (cand != null && Math.hypot(sx - px, sz - pz) >= localHw + 16.0) {
                            branchTarget = new double[]{sx, cand[0], sz};
                            break;
                        }
                    }
                }
                if (branchTarget == null) {
                    branchTarget = findConduitCaveTarget(seed, hx, hz, outUx, outUz, perpX, perpZ, side,
                        localHw + 6.0, Math.max(6.0, localHw), gx0, gz0, gy0, hardMinY, minBuildY);
                }
                if (branchTarget == null) continue;

                double galleryRW = 3.6 + 0.8 * sstep(14.0, 32.0, ov);
                double galleryArchH = 6.0 + 3.0 * sstep(14.0, 32.0, ov);
                double[][] nodes = buildConduitBranchNodes(gx0, gy0, gz0, branchTarget[0], branchTarget[1], branchTarget[2],
                    side, perpX, perpZ, galleryArchH, hardMinY);
                double[] pxs = nodes[0], pys = nodes[1], pzs = nodes[2];

                double gPad = galleryRW + 5.0;
                int bMinY = gy0 - 3, bMaxY = gy0 + (int) Math.ceil(galleryArchH) + 4;
                double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
                double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
                for (int k = 0; k < pxs.length; k++) {
                    bMinX = Math.min(bMinX, pxs[k] - gPad); bMaxX = Math.max(bMaxX, pxs[k] + gPad);
                    bMinZ = Math.min(bMinZ, pzs[k] - gPad); bMaxZ = Math.max(bMaxZ, pzs[k] + gPad);
                    bMinY = Math.min(bMinY, (int) Math.floor(pys[k]) - 3);
                    bMaxY = Math.max(bMaxY, (int) Math.ceil(pys[k]) + (int) Math.ceil(galleryArchH) + 4);
                }
                minX = Math.min(minX, bMinX); maxX = Math.max(maxX, bMaxX);
                minZ = Math.min(minZ, bMinZ); maxZ = Math.max(maxZ, bMaxZ);
                minY = Math.min(minY, bMinY); maxY = Math.max(maxY, bMaxY);
                branches.add(new ResurgenceSpec(hx, hz, outUx, outUz, perpX, perpZ, kc.phase(), waterY, side,
                    true, localHw, localHw * 0.5, kc.halfWidth(), localHw, Math.max(10.0, galleryArchH + 2.0),
                    galleryRW, galleryArchH,
                    bMinX, bMaxX, bMinZ, bMaxZ, Math.max(hardMinY, bMinY), Math.min(MAX_CAVE_Y, bMaxY),
                    pxs, pys, pzs));
                if (side > 0) lastRightS = sProbe;
                else lastLeftS = sProbe;
            }
        }

        return new ConduitCavernSpec(
            halls.toArray(new HallSpec[0]),
            skyList.toArray(new SkylightSpec[0]),
            branches.toArray(new ResurgenceSpec[0]),
            minX, maxX, minZ, maxZ, minY, maxY
        );
    }

    /** 0.6.0 C-Fusion 端到端贯通喀斯特地下暗河：落水洞 + 灰岩暗河溶蚀大厅/边石池/沙漏柱/天窗/支洞连通 + 大泉洞口。 */
    static ChunkPlan evaluateKarstConduits(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        return evaluateKarstConduits(seed, x0, z0, surfFloor, minBuildY,
            MacroHydro.karstConduitsNear(x0 - 140, z0 - 140, x0 + 155, z0 + 155));
    }

    /** 复用调用方已查询的邻域喀斯特暗河列表（消除区块雕刻期重复 {@code karstConduitsNear} 扫描）。 */
    static ChunkPlan evaluateKarstConduits(long seed, int x0, int z0, int[] surfFloor, int minBuildY,
                                                  java.util.List<MacroHydro.KarstConduit> conduits) {
        if (conduits == null || conduits.isEmpty()) return null;

        int maxSurf = Integer.MIN_VALUE;
        for (int sf : surfFloor) {
            if (sf > maxSurf) maxSurf = sf;
        }
        State st = stateFor(seed);
        java.util.List<ConduitCavernSpec> specs = new java.util.ArrayList<>(conduits.size());
        int hardMin = Integer.MAX_VALUE;
        int hardMax = Integer.MIN_VALUE;
        for (MacroHydro.KarstConduit kc : conduits) {
            ConduitCavernSpec sp = conduitSpec(st, seed, kc, minBuildY);
            double bx0 = sp != null ? sp.minX : kc.minX();
            double bx1 = sp != null ? sp.maxX : kc.maxX();
            double bz0 = sp != null ? sp.minZ : kc.minZ();
            double bz1 = sp != null ? sp.maxZ : kc.maxZ();
            specs.add(sp);
            if (x0 + 15 < bx0 || x0 > bx1 || z0 + 15 < bz0 || z0 > bz1) continue;
            hardMin = Math.min(hardMin, sp != null ? sp.minY : kc.minY());
            hardMax = Math.max(hardMax, sp != null ? sp.maxY : kc.maxY());
        }
        if (hardMin == Integer.MAX_VALUE) return null;
        hardMin = Math.max(minBuildY + 8, hardMin);
        hardMax = Math.min(MAX_CAVE_Y, Math.max(hardMax + 8, maxSurf));
        if (hardMax <= hardMin + 2) return null;

        ChunkPlan plan = new ChunkPlan(x0, z0, hardMin, hardMax);
        for (int ci = 0; ci < conduits.size(); ci++) {
            MacroHydro.KarstConduit kc = conduits.get(ci);
            ConduitCavernSpec sp = specs.get(ci);
            double bx0 = sp != null ? sp.minX : kc.minX();
            double bx1 = sp != null ? sp.maxX : kc.maxX();
            double bz0 = sp != null ? sp.minZ : kc.minZ();
            double bz1 = sp != null ? sp.maxZ : kc.maxZ();
            if (x0 + 15 < bx0 || x0 > bx1 || z0 + 15 < bz0 || z0 > bz1) continue;
            stampKarstConduit(plan, seed, kc, sp, surfFloor, hardMin, hardMax);
        }
        return plan;
    }

    private static void stampConduitAction(ChunkPlan plan, int idx, byte act) {
        byte cur = plan.actions[idx];
        if ((act == ACT_KARST_SEAL || act == ACT_KARST_WALL)
                && (cur == ACT_WATER || cur == ACT_AIR || cur == ACT_KARST_RIMSTONE || cur == ACT_KARST_SHOAL || cur == ACT_KARST_MOSS_FLOOR)) {
            return;
        }
        plan.actions[idx] = act;
    }

    private static void stampKarstConduit(ChunkPlan plan, long seed, MacroHydro.KarstConduit kc, ConduitCavernSpec spec,
                                          int[] surfFloor, int hardMin, int hardMax) {
        double[] xs = kc.xs(), zs = kc.zs(), wYs = kc.waterYs();
        int nPts = xs.length;
        if (nPts < 2) return;
        double[] arc = new double[nPts];
        for (int i = 1; i < nPts; i++) {
            arc[i] = arc[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        double totalLen = arc[nPts - 1];
        if (totalLen < 4.0) return;

        int x0 = plan.x0, z0 = plan.z0;
        double baseHw = kc.halfWidth();
        double pRivHw = kc.ponorRivHw() > 0.5 ? kc.ponorRivHw() : com.wegener.hydro.Discharge.halfWidth(kc.q());
        double rRivHw = kc.resurgRivHw() > 0.5 ? kc.resurgRivHw() : com.wegener.hydro.Discharge.halfWidth(kc.q());
        double hallMaxHw = baseHw;
        if (spec != null) {
            for (HallSpec h : spec.halls) {
                if (h.hallHw > hallMaxHw) hallMaxHw = h.hallHw;
            }
        }
        double maxCheckHw = Math.max(hallMaxHw, Math.max(pRivHw, rRivHw)) + 14.0;
        double maxCheckHwSq = maxCheckHw * maxCheckHw;
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        SkylightSpec[] skies = spec != null ? spec.skylights : null;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseOff = colIdx * plan.ySpan;

                double bestDistSq = Double.POSITIVE_INFINITY;
                int bestSeg = 0;
                double bestU = 0.0, bestRawU = 0.0;
                double bestPx = xs[0], bestPz = zs[0];
                double bestSegDx = 1.0, bestSegDz = 0.0;

                for (int i = 0; i < nPts - 1; i++) {
                    double ax = xs[i], az = zs[i];
                    double dx = xs[i + 1] - ax, dz = zs[i + 1] - az;
                    double segSq = dx * dx + dz * dz;
                    double rawU = segSq > 1e-9 ? ((wx - ax) * dx + (wz - az) * dz) / segSq : 0.0;
                    double u = Math.max(0.0, Math.min(1.0, rawU));
                    double px = ax + u * dx, pz = az + u * dz;
                    double distSq = (wx - px) * (wx - px) + (wz - pz) * (wz - pz);
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        bestSeg = i;
                        bestU = u;
                        bestRawU = rawU;
                        bestPx = px;
                        bestPz = pz;
                        bestSegDx = dx;
                        bestSegDz = dz;
                    }
                }

                boolean inSkyArea = false;
                SkylightSpec activeSky = null;
                double skyDist = Double.POSITIVE_INFINITY, skyBaseRimR = 0.0, skyTopRimR = 0.0, skyTalusEffR = 0.0;
                if (skies != null && skies.length > 0) {
                    for (SkylightSpec sk : skies) {
                        double sd = Math.hypot(wx - sk.x, wz - sk.z);
                        if (sd > sk.topFunnelR * 1.2 + 3.0) continue;
                        double ang = Math.atan2(wz - sk.z, wx - sk.x);
                        double wob = 0.85 + 0.30 * (0.5 + 0.5 * grad2(sk.skySeed, Math.cos(ang) * 2.2, Math.sin(ang) * 2.2));
                        double topR = sk.topFunnelR * wob;
                        if (sd <= topR + 2.5 && sd < skyDist) {
                            skyDist = sd;
                            skyBaseRimR = sk.radius * wob;
                            skyTopRimR = topR;
                            skyTalusEffR = sk.talusR * wob;
                            activeSky = sk;
                            inSkyArea = true;
                        }
                    }
                }

                boolean lockedCol = false;
                int conduitWaterY = Integer.MIN_VALUE;

                if (bestDistSq <= maxCheckHwSq || inSkyArea) {
                    double segLen = Math.hypot(bestSegDx, bestSegDz);
                    double tx = segLen > 1e-6 ? bestSegDx / segLen : 1.0;
                    double tz = segLen > 1e-6 ? bestSegDz / segLen : 0.0;

                    double endPast = 0.0;
                    if (bestSeg == 0 && bestRawU < 0.0) {
                        endPast = -((wx - xs[0]) * tx + (wz - zs[0]) * tz);
                    } else if (bestSeg == nPts - 2 && bestRawU > 1.0) {
                        endPast = (wx - xs[nPts - 1]) * tx + (wz - zs[nPts - 1]) * tz;
                    }

                    double bestArc = arc[bestSeg] + bestU * segLen;
                    double bestWaterY = wYs[bestSeg] + bestU * (wYs[bestSeg + 1] - wYs[bestSeg]);
                    boolean nearPonor = bestArc <= 0.5 * totalLen;
                    double endArc = nearPonor ? bestArc : (totalLen - bestArc);
                    double endRivHw = nearPonor ? pRivHw : rRivHw;

                    if (endPast <= endRivHw + 1.5 || inSkyArea) {
                        double lat = -tz * (wx - bestPx) + tx * (wz - bestPz);
                        double endPin = Math.min(1.0, endArc / 16.0);
                        double latWob = lat - 1.3 * endPin * Math.sin(bestArc * 0.045 + kc.phase());
                        double dLat = endPast > 0.0 ? Math.hypot(endPast, latWob) : Math.abs(latWob);

                        double wTrans = sstep(0.0, 32.0, endArc);
                        double tunnelWob = 1.0 + 0.14 * sstep(16.0, 40.0, endArc) * Math.sin(bestArc * 0.032 + kc.phase() * 1.3);
                        double hw = endRivHw + (baseHw * tunnelWob - endRivHw) * wTrans;
                        hw = Math.max(2.8, Math.min(12.0, hw));

                        double hallW = 0.0;
                        double hallArchLift = 0.0;
                        HallSpec activeHall = null;
                        if (spec != null && spec.halls.length > 0 && endPast <= 0.0) {
                            for (HallSpec h : spec.halls) {
                                double hsD = Math.abs(bestArc - h.sCenter);
                                if (hsD < h.halfLen) {
                                    double wt = sstep(h.halfLen, 0.22 * h.halfLen, hsD);
                                    double targetHw = hw + (h.hallHw - hw) * wt;
                                    if (targetHw > hw) hw = targetHw;
                                    if (wt > hallW) {
                                        hallW = wt;
                                        activeHall = h;
                                    }
                                    hallArchLift = Math.max(hallArchLift, (h.hallPeakH - 9.0) * wt);
                                }
                            }
                        }

                        boolean nearRimstoneBay = activeHall != null && activeHall.hasRimstone && hallW > 0.35;
                        double casingLat = hw + (nearRimstoneBay ? 8.8 : 4.2);

                        if (dLat <= casingLat || inSkyArea) {
                            int waterY = (int) Math.ceil(bestWaterY) - 1;
                            conduitWaterY = waterY;
                            if (plan.karstWaterY[colIdx] == Integer.MIN_VALUE || waterY > plan.karstWaterY[colIdx]) {
                                plan.karstWaterY[colIdx] = waterY;
                            }

                            double interiorT = sstep(2.0, 18.0, endArc);
                            int poolFloor = waterY - 2 - (int) Math.round(3.0 * interiorT);
                            double roofCover = sstep(6.0, 26.0, endArc);
                            int reqRoof = (int) Math.round(4.0 * roofCover);
                            double archPeakOffset = 6.5 + 3.5 * (1.0 - 0.35 * sstep(16.0, 48.0, endArc))
                                + 2.5 * (1.0 - roofCover) + Math.max(0.0, hallArchLift);
                            double latFrac = hw > 0.1 ? Math.min(1.0, dLat / hw) : 1.0;
                            int vaultTop = waterY + 1 + (int) Math.round(archPeakOffset * (1.0 - latFrac * latFrac));
                            boolean openPortal = endPast > 0.0 || roofCover <= 1e-4
                                || (endArc < 26.0 && (sTop - vaultTop) < reqRoof);
                            if (!openPortal && hallW > 0.15) {
                                double warpBed = Relief.bedWarpAt(wx, wz);
                                int bedOff = (int) Math.round(0.35 * warpBed);
                                int strataStep = Math.floorDiv(vaultTop - bedOff, 3) * 3 + bedOff;
                                double corbelW = hallW * (1.0 - sstep(0.15, 0.90, latFrac));
                                vaultTop = Math.max(waterY + 2, (int) Math.round(vaultTop + (strataStep - vaultTop) * 0.65 * corbelW));
                            }
                            boolean inSkyShaft = !openPortal && activeSky != null && skyDist <= skyBaseRimR;
                            int roofFloorY = (openPortal || inSkyShaft) ? Math.min(hardMax, sTop) : Math.min(hardMax, sTop - reqRoof);
                            double signedSide = latWob * kc.sideSign();

                            boolean inWater = dLat <= hw;
                            double towWidth = (3.0 + 1.5 * hallW) * sstep(12.0, 28.0, endArc);
                            boolean inTowpath = !inWater && !openPortal && towWidth > 0.35
                                && signedSide > hw && dLat <= hw + towWidth && roofFloorY >= waterY + 3;

                            // 凸岸砂砾浅滩判别（依据局部切向拐弯方向确定内岸，绝不阻断外侧主槽）
                            int sP = Math.max(0, bestSeg - 4), sN = Math.min(nPts - 1, bestSeg + 4);
                            double dxP = xs[Math.min(nPts - 1, sP + 2)] - xs[sP], dzP = zs[Math.min(nPts - 1, sP + 2)] - zs[sP];
                            double dxN = xs[sN] - xs[Math.max(0, sN - 2)], dzN = zs[sN] - zs[Math.max(0, sN - 2)];
                            double crossBend = (dxP * dzN - dzP * dxN) / Math.max(1e-6, Math.hypot(dxP, dzP) * Math.hypot(dxN, dzN));
                            boolean inPointBarShoal = !openPortal && inWater && Math.abs(crossBend) > 0.16
                                && (crossBend > 0.0 ? latWob : -latWob) > 0.56 * hw;

                            // 大厅河心崩积岛
                            boolean inIsland = false;
                            int islandTopY = waterY;
                            if (activeHall != null && activeHall.islandR > 0.5 && inWater && !openPortal) {
                                double dIsl = Math.hypot(bestArc - activeHall.islandS, lat - activeHall.islandLat);
                                if (dIsl <= activeHall.islandR) {
                                    inIsland = true;
                                    islandTopY = Math.min(roofFloorY - 2, waterY + 1 + (int) Math.round(2.0 * (1.0 - dIsl / activeHall.islandR)));
                                }
                            }

                            // 写实野洞沙漏石柱（穿流与边柱）
                            boolean isHourglassCol = false;
                            double colGrid = 0.0;
                            if (!openPortal && !inSkyShaft && sTop >= waterY + 10 && roofFloorY >= waterY + 7 && endArc >= 45.0) {
                                boolean pillarZone = (signedSide < 0.0 && dLat >= 0.70 * hw && dLat <= 0.94 * hw)
                                    || (hallW > 0.45 && !inIsland && dLat >= 0.35 * hw && dLat <= 0.88 * hw);
                                if (pillarZone) {
                                    colGrid = grad2(kc.id() ^ seed ^ 0xC010L, wx / 10.5, wz / 10.5);
                                    isHourglassCol = colGrid > (hallW > 0.45 ? 0.54 : 0.60);
                                }
                            }

                            if (inSkyShaft) {
                                // 跨厚比失稳/溶斗塌陷天窗竖井 + 体积守恒块石苔藓崩积锥
                                int capBot = Math.max(hardMin, poolFloor - 2);
                                int floorY = waterY;
                                if (skyDist <= skyTalusEffR) {
                                    double coneT = Math.max(0.0, 1.0 - skyDist / Math.max(1.0, skyTalusEffR));
                                    floorY = Math.min(sTop - 2, waterY + 1 + (int) Math.round(activeSky.talusH * coneT * coneT));
                                    for (int y = capBot; y <= Math.min(hardMax, floorY - 1); y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_SHOAL);
                                    }
                                    if (floorY >= hardMin && floorY <= hardMax) {
                                        stampConduitAction(plan, baseOff + (floorY - hardMin), ACT_KARST_MOSS_FLOOR);
                                    }
                                } else if (dLat <= hw) {
                                    for (int y = capBot; y <= Math.min(hardMax, poolFloor); y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_SEAL);
                                    }
                                    for (int y = Math.max(hardMin, poolFloor + 1); y <= Math.min(hardMax, waterY); y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_WATER);
                                    }
                                    floorY = waterY;
                                } else {
                                    for (int y = capBot; y <= Math.min(hardMax, waterY + 1); y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_SEAL);
                                    }
                                    floorY = waterY + 1;
                                }
                                int airEnd = Math.min(hardMax, sTop + 1);
                                for (int y = Math.max(hardMin, floorY + 1); y <= airEnd; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_AIR);
                                }
                                lockedCol = true;
                            } else if (inWater && (endPast <= 0.0 || endPast <= endRivHw + 1.5)) {
                                int capY = openPortal ? Math.min(hardMax, sTop) : roofFloorY;
                                int sealBot = Math.max(hardMin, poolFloor - 2);
                                int sealTop = Math.min(hardMax, Math.min(sTop - 1, poolFloor));
                                for (int y = sealBot; y <= sealTop; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_SEAL);
                                }

                                int archTop = openPortal ? capY : Math.min(capY, vaultTop);
                                if (!openPortal && signedSide > 0.0 && capY >= waterY + 2) {
                                    archTop = Math.max(archTop, Math.min(capY, waterY + 2));
                                }

                                if (inIsland) {
                                    for (int y = Math.max(hardMin, poolFloor + 1); y <= Math.min(capY, islandTopY); y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), (endArc <= 38.0 && y == islandTopY) ? ACT_KARST_MOSS_FLOOR : ACT_KARST_SHOAL);
                                    }
                                    for (int y = Math.max(hardMin, islandTopY + 1); y <= archTop; y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_AIR);
                                    }
                                    if (!openPortal) {
                                        int wallTop = Math.min(hardMax, Math.min(sTop - 1, archTop + 2));
                                        for (int y = Math.max(hardMin, archTop + 1); y <= wallTop; y++) {
                                            stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_WALL);
                                        }
                                    }
                                } else {
                                    int wTop = Math.min(hardMax, waterY);
                                    if (openPortal || sTop < waterY + 7) {
                                        for (int[] d : dirs4) {
                                            int nwx = wx + d[0], nwz = wz + d[1];
                                            int nWt = WaterFill.top(nwx, nwz);
                                            if (nWt < waterY) {
                                                double nFh = MacroErosion.finalHeight(nwx, nwz);
                                                int drySafeCap = (int) Math.ceil(nFh) - 1;
                                                if (nWt != WaterFill.NONE && drySafeCap < nWt) drySafeCap = nWt;
                                                if (drySafeCap < wTop) wTop = drySafeCap;
                                            }
                                        }
                                    }
                                    int bedTop = poolFloor;
                                    if (inPointBarShoal) {
                                        int shoalPeak = waterY - 1 + (dLat >= 0.78 * hw ? 1 : 0);
                                        bedTop = Math.min(wTop, Math.max(poolFloor, shoalPeak));
                                        for (int y = Math.max(hardMin, poolFloor + 1); y <= bedTop; y++) {
                                            stampConduitAction(plan, baseOff + (y - hardMin), (endArc <= 36.0 && y == bedTop) ? ACT_KARST_MOSS_FLOOR : ACT_KARST_SHOAL);
                                        }
                                    }
                                    int wMaxY = Math.min(hardMax, Math.min(capY, waterY));
                                    for (int y = Math.max(hardMin, bedTop + 1); y <= wMaxY; y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), (y <= wTop) ? ACT_WATER : ACT_KARST_SEAL);
                                    }

                                    // 上方洞腔（沙漏石柱腰部收细 + 顶部方解石石幔垂帘 + 水平层理边墙凹槽）
                                    double midColY = 0.5 * (wMaxY + 1 + archTop);
                                    double halfSpanCol = Math.max(2.0, 0.5 * (archTop - wMaxY));
                                    int drapeDrop = 0;
                                    if (!openPortal && !isHourglassCol && archTop >= waterY + 8 && dLat >= 0.55 * hw) {
                                        double drapeN = Math.sin(bestArc * 1.35 + grad2(kc.id() ^ seed ^ 0xD2A9L, wx / 14.0, wz / 14.0) * 4.2);
                                        if (drapeN > 0.62) {
                                            drapeDrop = Math.min(archTop - (waterY + 4), 2 + (int) Math.round(2.5 * (drapeN - 0.62) / 0.38));
                                        }
                                    }
                                    int airCeil = archTop - drapeDrop;
                                    for (int y = Math.max(hardMin, wMaxY + 1); y <= archTop; y++) {
                                        boolean solidCol = false;
                                        if (isHourglassCol) {
                                            double yNorm = Math.min(1.0, Math.abs(y - midColY) / halfSpanCol);
                                            double pinchThr = (hallW > 0.45 ? 0.54 : 0.60) + 0.08 * (1.0 - yNorm * yNorm);
                                            if (colGrid > pinchThr) solidCol = true;
                                        }
                                        if (solidCol || y > airCeil) {
                                            stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_WALL);
                                        } else {
                                            stampConduitAction(plan, baseOff + (y - hardMin), ACT_AIR);
                                        }
                                    }
                                    if (!openPortal) {
                                        int wallTop = Math.min(hardMax, Math.min(sTop - 1, archTop + 2));
                                        for (int y = Math.max(hardMin, archTop + 1); y <= wallTop; y++) {
                                            stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_WALL);
                                        }
                                    }
                                }
                                lockedCol = true;
                            } else if (inTowpath && endPast <= 0.0) {
                                int shelfFloor = waterY + 1;
                                int shelfAirTop = Math.min(roofFloorY, shelfFloor + 4 + (int) Math.round(3.0 * hallW));
                                int sealBot = Math.max(hardMin, poolFloor - 2);
                                int sealTop = Math.min(hardMax, Math.min(sTop - 1, shelfFloor));
                                for (int y = sealBot; y <= sealTop; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_SEAL);
                                }
                                if (endArc <= 36.0 && shelfFloor >= hardMin && shelfFloor <= hardMax) {
                                    stampConduitAction(plan, baseOff + (shelfFloor - hardMin), ACT_KARST_MOSS_FLOOR);
                                }
                                for (int y = Math.max(hardMin, shelfFloor + 1); y <= shelfAirTop; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_AIR);
                                }
                                int wallTop = Math.min(hardMax, Math.min(sTop - 1, shelfAirTop + 2));
                                for (int y = Math.max(hardMin, shelfAirTop + 1); y <= wallTop; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_WALL);
                                }
                                lockedCol = true;
                            } else if (nearRimstoneBay && signedSide < -hw && dLat >= hw && dLat <= hw + 6.8
                                    && Math.abs(bestArc - activeHall.sCenter) <= 0.62 * activeHall.halfLen) {
                                // 大厅对岸温暖高台钙华边石池：基准水面上封于 ACT_KARST_SEAL 防水壳内
                                double tDist = dLat - hw;
                                int baseY = activeHall.rimBaseY;
                                boolean edgeCap = Math.abs(bestArc - activeHall.sCenter) > 0.56 * activeHall.halfLen - 1.5 || roofFloorY < baseY + 4;
                                boolean pool1 = !edgeCap && tDist >= 1.3 && tDist <= 2.8;
                                boolean pool2 = !edgeCap && tDist >= 4.1 && tDist <= 5.5;
                                int stepY = tDist < 2.85 ? baseY : (baseY + 1);
                                int airTop = Math.min(roofFloorY, stepY + 4);
                                for (int y = Math.max(hardMin, poolFloor - 2); y <= Math.min(hardMax, Math.min(sTop - 1, stepY - 1)); y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_SEAL);
                                }
                                if (stepY >= hardMin && stepY <= hardMax && stepY <= sTop - 1) {
                                    stampConduitAction(plan, baseOff + (stepY - hardMin), (pool1 || pool2) ? ACT_WATER : ACT_KARST_RIMSTONE);
                                }
                                for (int y = Math.max(hardMin, stepY + 1); y <= airTop; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_AIR);
                                }
                                int wallTop = Math.min(hardMax, Math.min(sTop - 1, Math.max(stepY, airTop) + 2));
                                for (int y = Math.max(hardMin, airTop + 1); y <= wallTop; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_WALL);
                                }
                                lockedCol = true;
                            } else if (endPast <= 1.0) {
                                // 水线水平层理侧蚀凹槽（水边 y=waterY+1..2 微内凹）与外侧灰岩防漏保护壳
                                int sealBot = Math.max(hardMin, poolFloor - 2);
                                int sealMaxY = openPortal ? Math.min(sTop, waterY) : Math.min(sTop - 1, waterY);
                                int sealTop = Math.min(hardMax, sealMaxY);
                                for (int y = sealBot; y <= sealTop; y++) {
                                    stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_SEAL);
                                }
                                boolean waterNotch = !openPortal && sTop >= waterY + 6 && dLat <= hw + 1.4 && roofFloorY >= waterY + 2;
                                if (waterNotch) {
                                    int nTop = Math.min(roofFloorY, waterY + 2);
                                    for (int y = Math.max(hardMin, waterY + 1); y <= nTop; y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_AIR);
                                    }
                                }
                                if (!openPortal) {
                                    int wallLo = waterNotch ? Math.min(hardMax, waterY + 3) : (sealTop + 1);
                                    int wallTop = Math.min(hardMax, Math.min(sTop - 1, waterY + (int) Math.round(archPeakOffset) + 2));
                                    for (int y = Math.max(hardMin, wallLo); y <= wallTop; y++) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_WALL);
                                    }
                                } else if (endArc <= 36.0 && dLat <= hw + 2.5) {
                                    int mossY = Math.min(sTop, waterY + 1);
                                    if (mossY >= hardMin && mossY <= hardMax) {
                                        stampConduitAction(plan, baseOff + (mossY - hardMin), ACT_KARST_MOSS_FLOOR);
                                    }
                                }
                                lockedCol = dLat <= hw + 1.5;
                            }
                            if (!openPortal && !inSkyShaft && activeSky != null && skyDist <= skyTopRimR + 2.2) {
                                int fLo = Math.max(hardMin, Math.max(waterY + 2, sTop - 5));
                                int fHi = Math.min(hardMax, sTop + 1);
                                for (int y = fLo; y <= fHi; y++) {
                                    double fFlare = sstep(Math.max(waterY + 3, sTop - 5), (double) sTop, (double) y);
                                    double rY = skyBaseRimR + (skyTopRimR - skyBaseRimR) * fFlare;
                                    if (skyDist <= rY) {
                                        plan.actions[baseOff + (y - hardMin)] = ACT_AIR;
                                    } else if (y <= sTop - 1 && plan.actions[baseOff + (y - hardMin)] != ACT_AIR) {
                                        stampConduitAction(plan, baseOff + (y - hardMin), ACT_KARST_WALL);
                                    }
                                }
                            }
                        }
                    }
                }

                // 叠加侧向古潜流干支洞 & 深洞联通走廊（河道核心以 lockCol 护住水位+1 水密岩坎）
                if (spec != null && spec.branches.length > 0) {
                    for (ResurgenceSpec br : spec.branches) {
                        if (wx < br.minX || wx > br.maxX || wz < br.minZ || wz > br.maxZ) continue;
                        int lockY = conduitWaterY != Integer.MIN_VALUE ? conduitWaterY : br.waterY;
                        stampGalleryCurve(plan, br, colIdx, sTop, wx, wz, hardMin, hardMax,
                            lockedCol, lockY - 12, lockY + 1, 0.02, 0.92);
                    }
                }
            }
        }
    }

    /**
     * 快速只读探测坐标 {@code (x, y, z)} 是否位于或紧邻干燥喀斯特山坡溶洞或喀斯特涌泉溶洞（纯 Java 线程安全，供地貌探测统一复用）。
     *
     * <p>非碳酸盐列凭 {@code CARBONATE < 0.25} 常数级快退；命中返回 {@code "karst_dry_cave"} 或 {@code "karst_resurgence"}，否则 {@code ""}。</p>
     */
    static String detectKarstCaveLandform(long seed, int x, int y, int z) {
        double carb = Geology.at(x, z)[Geology.CARBONATE];
        State st = stateFor(seed);
        if (carb >= 0.15) {
            if (findDryKarstCaveNear(seed, x - 36, z - 36, x + 36, z + 36, -64) != null) {
                return "karst_dry_cave";
            }
            if (hasKarstResurgenceNear(st, seed, x, y, z, 36.0, false)) {
                return "karst_resurgence";
            }
        }

        int surfY = (int) Math.floor(MacroErosion.finalHeight(x, z));
        if (y < surfY - 3) {
            if (isInsideDryKarstCave(st, seed, x, y, z)) {
                return "karst_dry_cave";
            }
            if (hasKarstResurgenceNear(st, seed, x, y, z, 176.0, true)) {
                return "karst_resurgence";
            }
        }
        return "";
    }

    private static boolean isInsideDryKarstCave(State st, long seed, int x, int y, int z) {
        int gx0 = Math.floorDiv(x - 176, DRY_KARST_CELL);
        int gx1 = Math.floorDiv(x + 176, DRY_KARST_CELL);
        int gz0 = Math.floorDiv(z - 176, DRY_KARST_CELL);
        int gz1 = Math.floorDiv(z + 176, DRY_KARST_CELL);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                ResurgenceSpec sp = dryKarstSpec(st, seed, gx, gz, -64);
                if (sp != null && isInsideResurgenceSpec(sp, x, y, z)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasKarstResurgenceNear(State st, long seed, int x, int y, int z,
                                                  double radius, boolean checkInterior) {
        double queryMargin = radius + 4.0;
        java.util.List<double[]> creekHeads = Drainage.karstHeadwatersNear(x, z, x, z, queryMargin);
        if (matchesKarstResurgenceHead(st, seed, creekHeads, x, y, z, radius, checkInterior)) {
            return true;
        }
        java.util.List<double[]> riverHeads = MacroHydro.karstRiverHeadwatersNear(x, z, x, z, queryMargin);
        return matchesKarstResurgenceHead(st, seed, riverHeads, x, y, z, radius, checkInterior);
    }

    private static boolean matchesKarstResurgenceHead(State st, long seed, java.util.List<double[]> heads,
                                                      int x, int y, int z, double radius, boolean checkInterior) {
        if (heads == null || heads.isEmpty()) return false;
        double r2 = radius * radius;
        for (double[] hw : heads) {
            if ((int) Math.round(hw[5]) != Drainage.HEAD_KARST_CAVE) continue;
            double dx = x - hw[0], dz = z - hw[1];
            double d2 = dx * dx + dz * dz;
            if (d2 > r2) continue;
            double pR = Math.max(3.5, hw[6]);
            ResurgenceSpec sp = resurgenceSpec(st, seed, hw[0], hw[1], hw[2], hw[3], hw[4], pR, -64);
            if (sp == null) continue;
            if (!checkInterior || d2 <= 36.0 * 36.0 || isInsideResurgenceSpec(sp, x, y, z)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInsideResurgenceSpec(ResurgenceSpec sp, int x, int y, int z) {
        if (x < sp.minX || x > sp.maxX || z < sp.minZ || z > sp.maxZ
                || y < sp.minY - 2 || y > sp.maxY + 2) {
            return false;
        }
        double dxH = x - sp.hx, dzH = z - sp.hz;
        double s = dxH * sp.ux + dzH * sp.uz;
        double lat = dxH * sp.nx + dzH * sp.nz;
        double dLat = Math.abs(lat - 1.4 * Math.sin(s * 0.20 + sp.phase));
        if (s >= -6.0 && s <= sp.sMax + 6.0 && dLat <= sp.hwHall + 5.0
                && y >= sp.waterY - 8 && y <= sp.waterY + (int) Math.ceil(sp.hallPeakH) + 5) {
            return true;
        }
        if (sp.gx != null && sp.gx.length >= 2) {
            double maxR2 = (sp.galleryRW + 4.0) * (sp.galleryRW + 4.0);
            int mPts = sp.gx.length - 1;
            for (int k = 0; k < mPts; k++) {
                double ax = sp.gx[k], az = sp.gz[k];
                double ex = sp.gx[k + 1] - ax, ez = sp.gz[k + 1] - az;
                double l2 = ex * ex + ez * ez;
                double t = l2 <= 1e-9 ? 0.0 : Math.max(0.0, Math.min(1.0, ((x - ax) * ex + (z - az) * ez) / l2));
                double px = ax + ex * t - x, pz = az + ez * t - z;
                if (px * px + pz * pz <= maxR2) {
                    double fy = sp.gy[k] + (sp.gy[k + 1] - sp.gy[k]) * t;
                    if (y >= fy - 3.0 && y <= fy + sp.galleryArchH + 4.0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 查询范围内首个直通深层洞系的干燥喀斯特山坡大洞坐标 {@code {hx, entryY, hz, tx, tyFloor, tz}}，无则返回 null。 */
    static double[] findDryKarstCaveNear(long seed, int minX, int minZ, int maxX, int maxZ, int minBuildY) {
        State st = stateFor(seed);
        int gx0 = Math.floorDiv(minX, DRY_KARST_CELL);
        int gx1 = Math.floorDiv(maxX, DRY_KARST_CELL);
        int gz0 = Math.floorDiv(minZ, DRY_KARST_CELL);
        int gz1 = Math.floorDiv(maxZ, DRY_KARST_CELL);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                ResurgenceSpec sp = dryKarstSpec(st, seed, gx, gz, minBuildY);
                if (sp == null) continue;
                if (sp.hx >= minX && sp.hx <= maxX && sp.hz >= minZ && sp.hz <= maxZ && sp.gx != null && sp.gx.length > 0) {
                    int last = sp.gx.length - 1;
                    return new double[]{sp.hx, sp.waterY, sp.hz, sp.gx[last], sp.gy[last], sp.gz[last]};
                }
            }
        }
        return null;
    }

    /**
     * 计算单区块的干燥喀斯特石灰岩山坡大型洞口（无地表水流）与直通深层洞系的斜降钟乳洞廊体素计划。
     */
    static ChunkPlan evaluateDryKarstCaves(long seed, int x0, int z0, int[] surfFloor, int minBuildY) {
        State st = stateFor(seed);
        int gx0 = Math.floorDiv(x0 - 176, DRY_KARST_CELL);
        int gx1 = Math.floorDiv(x0 + 191, DRY_KARST_CELL);
        int gz0 = Math.floorDiv(z0 - 176, DRY_KARST_CELL);
        int gz1 = Math.floorDiv(z0 + 191, DRY_KARST_CELL);
        java.util.List<ResurgenceSpec> active = null;
        int planMinY = Integer.MAX_VALUE, planMaxY = Integer.MIN_VALUE;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                ResurgenceSpec sp = dryKarstSpec(st, seed, gx, gz, minBuildY);
                if (sp == null) continue;
                if (x0 + 15 < sp.minX || x0 > sp.maxX || z0 + 15 < sp.minZ || z0 > sp.maxZ) continue;
                if (active == null) active = new java.util.ArrayList<>(2);
                active.add(sp);
                if (sp.minY < planMinY) planMinY = sp.minY;
                if (sp.maxY > planMaxY) planMaxY = sp.maxY;
            }
        }
        if (active == null) return null;

        int hardMin = Math.max(minBuildY + 4, planMinY);
        int hardMax = Math.min(MAX_CAVE_Y, planMaxY);
        if (hardMax <= hardMin) return null;
        ChunkPlan plan = new ChunkPlan(x0, z0, hardMin, hardMax);
        for (ResurgenceSpec sp : active) {
            stampDryKarstSpec(plan, sp, surfFloor, hardMin, hardMax);
        }
        return plan;
    }

    private static ResurgenceSpec dryKarstSpec(State st, long seed, int gx, int gz, int minBuildY) {
        long rk = com.wegener.util.HashKeys.of(gx, gz);
        ResurgenceSpec cached = st.dryKarstSpecs.get(rk);
        if (cached != null) return cached == NO_RESURGENCE ? null : cached;

        Object lock = st.dryKarstLocks.computeIfAbsent(rk, __ -> new Object());
        synchronized (lock) {
            cached = st.dryKarstSpecs.get(rk);
            if (cached != null) {
                st.dryKarstLocks.remove(rk, lock);
                return cached == NO_RESURGENCE ? null : cached;
            }
            ResurgenceSpec sp = buildDryKarstSpec(seed, gx, gz, minBuildY);
            if (st.dryKarstSpecs.size() > 4096) st.dryKarstSpecs.clear();
            ResurgenceSpec prev = st.dryKarstSpecs.putIfAbsent(rk, sp != null ? sp : NO_RESURGENCE);
            ResurgenceSpec out = prev != null ? prev : sp;
            st.dryKarstLocks.remove(rk, lock);
            return out == NO_RESURGENCE ? null : out;
        }
    }

    private static ResurgenceSpec buildDryKarstSpec(long seed, int gx, int gz, int minBuildY) {
        if (hash01(seed, gx, 0, gz, 0xD47C1) >= 0.45) return null;
        int hardMinY = Math.max(MIN_Y, minBuildY + 4);

        int targetSearches = 0;
        for (int attempt = 0; attempt < 2; attempt++) {
            double hx = (gx + 0.14 + 0.72 * hash01(seed, gx, attempt * 2 + 1, gz, 0xD47C2)) * DRY_KARST_CELL;
            double hz = (gz + 0.14 + 0.72 * hash01(seed, gx, attempt * 2 + 2, gz, 0xD47C3)) * DRY_KARST_CELL;

            double[] g = Geology.at(hx, hz);
            double[] rg = Relief.geology(hx, hz);
            if (g[Geology.CARBONATE] < 0.35 || g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) continue;
            if (MacroTerrain.inActiveVolcanoCore(hx, hz, 32.0)) continue;

            double surfH = MacroErosion.finalHeight(hx, hz);
            if (surfH < 74.0 || surfH > 175.0) continue;

            double dxH = MacroErosion.finalHeight(hx + 10.0, hz) - MacroErosion.finalHeight(hx - 10.0, hz);
            double dzH = MacroErosion.finalHeight(hx, hz + 10.0) - MacroErosion.finalHeight(hx, hz - 10.0);
            double gl = Math.hypot(dxH, dzH);
            if (gl < 2.0) continue;
            double ux = dxH / gl, uz = dzH / gl;
            double nx = -uz, nz = ux;

            int ixH = (int) Math.floor(hx), izH = (int) Math.floor(hz);
            if (WaterFill.top(ixH, izH) != WaterFill.NONE || WaterFill.lavaTop(ixH, izH) != WaterFill.NONE) continue;
            if (!Double.isNaN(MacroHydro.waterLevel(hx, hz))
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(hx, hz))
                    || !Double.isNaN(MacroHydro.nearDryLakeLevel(hx, hz))) {
                continue;
            }
            if (MacroHydro.riverEdgeDistance(hx, hz) <= 26.0 || Drainage.creekSignedEdgeDistance(hx, hz) < 20.0) continue;
            if (MacroErosion.saltPlayaInfo(hx, hz) != null || MacroErosion.glacialCirqueInfo(hx, hz) != null) continue;
            if (WaterFill.top((int) Math.floor(hx - 6.0 * ux), (int) Math.floor(hz - 6.0 * uz)) != WaterFill.NONE) continue;
            if (MacroErosion.finalHeight(hx - 6.0 * ux, hz - 6.0 * uz) < 65.0) continue;
            if (MacroErosion.finalHeight(hx + 24.0 * ux, hz + 24.0 * uz) < surfH + 6.0) continue;

            int entryY = (int) Math.floor(surfH) - 1;
            if (entryY <= hardMinY + 14 || entryY >= MAX_CAVE_Y - 24) continue;

            double sPortal = 12.0;
            for (int spProbe = 4; spProbe <= 28; spProbe += 2) {
                if (MacroErosion.finalHeight(hx + spProbe * ux, hz + spProbe * uz) >= entryY + 8.0) {
                    sPortal = spProbe;
                    break;
                }
            }
            int sStart = (int) Math.ceil(sPortal) + 8;
            int sEnd = (int) Math.ceil(sPortal) + 44;
            double sMax = sPortal + 20.0, ovSum = 0.0;
            int ovCnt = 0;
            for (int sProbe = sStart; sProbe <= sEnd; sProbe += 4) {
                double ov = MacroErosion.finalHeight(hx + sProbe * ux, hz + sProbe * uz) - entryY;
                if (sProbe >= sStart + 8 && ov < 9.5) break;
                sMax = sProbe;
                if (ov > 0.0) { ovSum += ov; ovCnt++; }
            }
            sMax = Math.max(sPortal + 20.0, Math.min(sPortal + 44.0, sMax));
            double ovAvg = ovCnt > 0 ? ovSum / ovCnt : 12.0;
            double ovFactor = sstep(10.0, 32.0, ovAvg);
            double hwHall = 6.5 + 2.5 * ovFactor;
            double hallPeakH = 10.0 + 5.0 * ovFactor;
            double galleryRW = 4.2 + 1.2 * ovFactor;
            double galleryArchH = 7.0 + 3.0 * ovFactor;

            double phase = 6.283185307179586 * hash01(seed, ixH, entryY, izH, 0xD47C4);
            int sideSign = hash01(seed, ixH, entryY, izH, 0xD47C5) < 0.5 ? 1 : -1;
            double sEntry = Math.min(sPortal + 18.0, sPortal + 0.55 * (sMax - sPortal));
            double wobEntry = 1.4 * Math.sin(sEntry * 0.20 + phase);
            double latEntry = wobEntry + sideSign * (hwHall * 0.65 + 2.0);
            double gx0 = hx + sEntry * ux + latEntry * nx;
            double gz0 = hz + sEntry * uz + latEntry * nz;
            int gy0 = entryY - (int) Math.round(1.5 * sstep(sPortal, sMax, sEntry));

            targetSearches++;
            double[] genTarget = findGeneralCaveTarget(seed, hx, hz, ux, uz, nx, nz, sideSign, sMax, hwHall, gx0, gz0, gy0, hardMinY, minBuildY);
            if (genTarget == null) break;

            double tx = genTarget[0], tyFloor = genTarget[1], tz = genTarget[2];
            double[][] nodes = buildDescendingGalleryNodes(gx0, gy0, gz0, tx, tyFloor, tz, sideSign, nx, nz, galleryArchH, hardMinY);
            double[] pxs = nodes[0], pys = nodes[1], pzs = nodes[2];

            double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
            double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
            double[] cS = {-6.0, sMax + 5.0};
            double[] cL = {-(hwHall + 5.0), hwHall + 5.0};
            for (double cs : cS) {
                for (double cl : cL) {
                    double cx = hx + cs * ux + cl * nx, cz = hz + cs * uz + cl * nz;
                    bMinX = Math.min(bMinX, cx); bMaxX = Math.max(bMaxX, cx);
                    bMinZ = Math.min(bMinZ, cz); bMaxZ = Math.max(bMaxZ, cz);
                }
            }
            int bMinY = entryY - 6, bMaxY = entryY + (int) Math.ceil(hallPeakH) + 5;
            double hwPortalEst = Math.min(5.2, Math.max(3.6, hwHall * 0.62));
            for (double cs = -4.0; cs <= sPortal; cs += 2.0) {
                double wobG = 1.4 * Math.sin(cs * 0.20 + phase);
                for (double cl = -hwPortalEst; cl <= hwPortalEst; cl += 2.0) {
                    double gxG = hx + cs * ux + (wobG + cl) * nx;
                    double gzG = hz + cs * uz + (wobG + cl) * nz;
                    bMaxY = Math.max(bMaxY, (int) Math.ceil(MacroErosion.finalHeight(gxG, gzG)) + 2);
                }
            }
            double gPad = galleryRW + 4.5;
            for (int k = 0; k < pxs.length; k++) {
                bMinX = Math.min(bMinX, pxs[k] - gPad);
                bMaxX = Math.max(bMaxX, pxs[k] + gPad);
                bMinZ = Math.min(bMinZ, pzs[k] - gPad);
                bMaxZ = Math.max(bMaxZ, pzs[k] + gPad);
                bMinY = Math.min(bMinY, (int) Math.floor(pys[k]) - 3);
                bMaxY = Math.max(bMaxY, (int) Math.ceil(pys[k]) + (int) Math.ceil(galleryArchH) + 4);
            }
            return new ResurgenceSpec(hx, hz, ux, uz, nx, nz, phase, entryY, sideSign,
                true, sMax, sPortal, 4.8, hwHall, hallPeakH, galleryRW, galleryArchH,
                bMinX, bMaxX, bMinZ, bMaxZ, Math.max(hardMinY, bMinY), Math.min(MAX_CAVE_Y, bMaxY),
                pxs, pys, pzs);
        }
        return null;
    }

    private static ResurgenceSpec resurgenceSpec(State st, long seed, double hx, double hz,
                                                 double dx0, double dz0, double lv0, double poolR, int minBuildY) {
        long qx = (long) Math.round(hx * 4.0), qz = (long) Math.round(hz * 4.0);
        long rk = com.wegener.util.HashKeys.of(qx, qz);
        ResurgenceSpec cached = st.resurgences.get(rk);
        if (cached != null) return cached == NO_RESURGENCE ? null : cached;

        Object lock = st.resLocks.computeIfAbsent(rk, __ -> new Object());
        synchronized (lock) {
            cached = st.resurgences.get(rk);
            if (cached != null) {
                st.resLocks.remove(rk, lock);
                return cached == NO_RESURGENCE ? null : cached;
            }
            ResurgenceSpec sp = buildResurgenceSpec(st, seed, hx, hz, dx0, dz0, lv0, poolR, minBuildY);
            if (st.resurgences.size() > 4096) st.resurgences.clear();
            ResurgenceSpec prev = st.resurgences.putIfAbsent(rk, sp != null ? sp : NO_RESURGENCE);
            ResurgenceSpec out = prev != null ? prev : sp;
            st.resLocks.remove(rk, lock);
            return out == NO_RESURGENCE ? null : out;
        }
    }

    private static final ResurgenceSpec NO_RESURGENCE = new ResurgenceSpec(
        0, 0, 0, 0, 0, 0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null, null);

    private static ResurgenceSpec buildResurgenceSpec(State st, long seed, double hx, double hz,
                                                      double dx0, double dz0, double lv0, double poolR, int minBuildY) {

        double ux = -dx0, uz = -dz0;
        double ul = Math.hypot(ux, uz);
        if (ul < 1e-9) { ux = 1.0; uz = 0.0; }
        else { ux /= ul; uz /= ul; }
        double nx = -uz, nz = ux;
        int waterY = (int) Math.ceil(lv0) - 1;
        int hardMinY = Math.max(MIN_Y, minBuildY + 4);
        if (waterY <= hardMinY + 6 || waterY >= MAX_CAVE_Y - 24) return null;

        int ixH = (int) Math.floor(hx), izH = (int) Math.floor(hz);
        double phase = 6.283185307179586 * hash01(seed, ixH, waterY, izH, 0x4A257);
        int sideSign = hash01(seed, ixH, waterY, izH, 0x4A258) < 0.5 ? 1 : -1;

        // 沿入山轴向定位真实入岩洞门点 sPortal（地表高度 >= waterY + 7.5），再向山内探测主伏流大厅进深 (sPortal + 20..60 格)
        double sPortal = 14.0;
        for (int spProbe = 4; spProbe <= 32; spProbe += 2) {
            double px = hx + spProbe * ux, pz = hz + spProbe * uz;
            if (MacroErosion.finalHeight(px, pz) >= waterY + 7.5) {
                sPortal = spProbe;
                break;
            }
        }
        int sStart = (int) Math.ceil(sPortal) + 10;
        int sEnd = (int) Math.ceil(sPortal) + 60;
        double sMax = sPortal + 20.0, ovSum = 0.0;
        int ovCnt = 0;
        for (int sProbe = sStart; sProbe <= sEnd; sProbe += 4) {
            double px = hx + sProbe * ux, pz = hz + sProbe * uz;
            double ov = MacroErosion.finalHeight(px, pz) - waterY;
            if (sProbe >= sStart + 12 && ov < 9.5) break;
            sMax = sProbe;
            if (ov > 0.0) { ovSum += ov; ovCnt++; }
        }
        sMax = Math.max(sPortal + 20.0, Math.min(sPortal + 60.0, sMax));
        double ovAvg = ovCnt > 0 ? ovSum / ovCnt : 12.0;
        double ovFactor = sstep(10.0, 34.0, ovAvg);
        double hwHall = 7.0 + 4.0 * ovFactor;
        double hallPeakH = 11.0 + 8.0 * ovFactor;
        double galleryRW = 4.2 + 1.4 * ovFactor;
        double galleryArchH = 7.0 + 4.0 * ovFactor;

        // 入口旁通溶道起端落在大厅侧岸干燥抬高阶地上
        double sEntry = Math.min(sPortal + 18.0, sPortal + 0.42 * (sMax - sPortal));
        double wobEntry = 1.4 * Math.sin(sEntry * 0.20 + phase);
        double latEntry = wobEntry + sideSign * (hwHall * 0.72 + 2.5);
        double gx0 = hx + sEntry * ux + latEntry * nx;
        double gz0 = hz + sEntry * uz + latEntry * nz;
        double gy0 = waterY + 1;

        // 沿 karstRiverNoise 零值梯度追踪 3 条方向射线寻找最近有效 DeepCaverns 暗河干廊（避开分区隔水墙与熔岩热区）
        double[][] rayStarts = {
            {hx + (sMax + 10.0) * ux, hz + (sMax + 10.0) * uz},
            {hx + (sEntry + 14.0) * ux + 40.0 * sideSign * nx, hz + (sEntry + 14.0) * uz + 40.0 * sideSign * nz},
            {hx + (sMax + 16.0) * ux + 32.0 * sideSign * nx, hz + (sMax + 16.0) * uz + 32.0 * sideSign * nz}
        };
        double bestDist2 = Double.MAX_VALUE;
        double tx = 0.0, tz = 0.0, tyFloor = gy0;
        boolean deepConnected = false;
        double[] vorRes = new double[4];

        for (double[] rs : rayStarts) {
            double sx = rs[0], sz = rs[1];
            for (int step = 0; step < 28; step++) {
                double f0 = karstRiverNoise(seed, sx, sz);
                double gFx = (karstRiverNoise(seed, sx + 2.0, sz) - karstRiverNoise(seed, sx - 2.0, sz)) / 4.0;
                double gFz = (karstRiverNoise(seed, sx, sz + 2.0) - karstRiverNoise(seed, sx, sz - 2.0)) / 4.0;
                double gl = Math.hypot(gFx, gFz);
                if (gl > 1e-5) {
                    double dEst = Math.abs(f0) / Math.max(0.0045, gl);
                    if (dEst <= 13.5) {
                        // 选在靠洞口一侧、距暗河中心线 ~7.4 格的干燥拱顶岸阶上（WATER HW=6.0, ARCH HW=10.0）
                        double invL = 1.0 / gl;
                        double nFx = gFx * invL, nFz = gFz * invL;
                        double cx0 = sx - (f0 / Math.max(0.0045, gl)) * nFx;
                        double cz0 = sz - (f0 / Math.max(0.0045, gl)) * nFz;
                        double sgnBank = ((gx0 - cx0) * nFx + (gz0 - cz0) * nFz) >= 0.0 ? 1.0 : -1.0;
                        double candX = cx0 + sgnBank * 7.4 * nFx;
                        double candZ = cz0 + sgnBank * 7.4 * nFz;
                        double distH = Math.hypot(candX - hx, candZ - hz);
                        double sC = (candX - hx) * ux + (candZ - hz) * uz;
                        double dLatC = Math.abs((candX - hx) * nx + (candZ - hz) * nz);
                        if (distH >= Math.max(46.0, sMax + 8.0) && distH <= 135.0
                                && (sC > sMax + 5.0 || dLatC > hwHall + 7.5)) {
                            double[] candRes = validateKarstTarget(st, seed, candX, candZ, hardMinY, (int) gy0, vorRes);
                            if (candRes != null) {
                                double dd2 = (candX - gx0) * (candX - gx0) + (candZ - gz0) * (candZ - gz0);
                                if (dd2 < bestDist2) {
                                    bestDist2 = dd2;
                                    tx = candX;
                                    tz = candZ;
                                    tyFloor = candRes[0];
                                    deepConnected = true;
                                }
                            }
                        }
                    }
                    double sgn = f0 >= 0.0 ? -1.0 : 1.0;
                    double ddx = sgn * gFx / gl;
                    double ddz = sgn * gFz / gl;
                    if (step < 4) {
                        ddx = 0.75 * ddx + 0.25 * ux;
                        ddz = 0.75 * ddz + 0.25 * uz;
                        double dl = Math.hypot(ddx, ddz);
                        if (dl > 1e-6) { ddx /= dl; ddz /= dl; }
                    }
                    sx += ddx * 3.8;
                    sz += ddz * 3.8;
                } else {
                    sx += ux * 3.8;
                    sz += uz * 3.8;
                }
            }
        }

        if (!deepConnected) {
            double[] genTarget = findGeneralCaveTarget(seed, hx, hz, ux, uz, nx, nz, sideSign, sMax, hwHall, gx0, gz0, (int) gy0, hardMinY, minBuildY);
            if (genTarget != null) {
                tx = genTarget[0];
                tyFloor = genTarget[1];
                tz = genTarget[2];
                deepConnected = true;
            }
        }

        double[] pxs, pys, pzs;
        if (deepConnected) {
            double[][] nodes = buildDescendingGalleryNodes(gx0, gy0, gz0, tx, tyFloor, tz, sideSign, nx, nz, galleryArchH, hardMinY);
            pxs = nodes[0];
            pys = nodes[1];
            pzs = nodes[2];
        } else {
            // 未命中深层暗河时延伸贴近潜水位之上的平缓/微升干溶道，防止无物理根据地下潜入潜水面下形成盲管
            int M = 16;
            pxs = new double[M + 1];
            pys = new double[M + 1];
            pzs = new double[M + 1];
            double gLen = 22.0 + 10.0 * ovFactor;
            double baseFloorY = Math.max((double) (waterY + 1), gy0);
            for (int k = 0; k <= M; k++) {
                double u = (double) k / M;
                double sG = sEntry + gLen * u;
                double latG = wobEntry + sideSign * ((hwHall * 0.72 + 2.5) + 4.0 * Math.sin(Math.PI * u));
                pxs[k] = hx + sG * ux + latG * nx;
                pzs[k] = hz + sG * uz + latG * nz;
                double fY = baseFloorY + 2.0 * u * ovFactor;
                double surfCap = MacroErosion.finalHeight(pxs[k], pzs[k]) - galleryArchH - 5.0;
                if (fY > surfCap) fY = surfCap;
                double minFloor = surfCap >= waterY + 1 ? Math.max(hardMinY + 2, waterY + 1) : hardMinY + 2;
                pys[k] = Math.max(minFloor, fY);
            }
        }

        double bMinX = Double.POSITIVE_INFINITY, bMaxX = Double.NEGATIVE_INFINITY;
        double bMinZ = Double.POSITIVE_INFINITY, bMaxZ = Double.NEGATIVE_INFINITY;
        double[] cS = {-4.0, sMax + 6.0};
        double[] cL = {-(hwHall + 8.0), hwHall + 8.0};
        for (double cs : cS) {
            for (double cl : cL) {
                double cx = hx + cs * ux + cl * nx, cz = hz + cs * uz + cl * nz;
                bMinX = Math.min(bMinX, cx); bMaxX = Math.max(bMaxX, cx);
                bMinZ = Math.min(bMinZ, cz); bMaxZ = Math.max(bMaxZ, cz);
            }
        }
        int bMinY = waterY - 12, bMaxY = waterY + (int) Math.ceil(hallPeakH) + 5;
        double hwPortalEst = Math.min(5.8, Math.max(3.6, poolR * 0.76));
        for (double cs = -2.0; cs <= sPortal; cs += 2.0) {
            double wobG = 1.4 * Math.sin(cs * 0.20 + phase);
            for (double cl = -hwPortalEst; cl <= hwPortalEst; cl += 2.0) {
                double gxG = hx + cs * ux + (wobG + cl) * nx;
                double gzG = hz + cs * uz + (wobG + cl) * nz;
                bMaxY = Math.max(bMaxY, (int) Math.ceil(MacroErosion.finalHeight(gxG, gzG)) + 2);
            }
        }
        double gPad = galleryRW + 4.5;
        for (int k = 0; k < pxs.length; k++) {
            bMinX = Math.min(bMinX, pxs[k] - gPad);
            bMaxX = Math.max(bMaxX, pxs[k] + gPad);
            bMinZ = Math.min(bMinZ, pzs[k] - gPad);
            bMaxZ = Math.max(bMaxZ, pzs[k] + gPad);
            bMinY = Math.min(bMinY, (int) Math.floor(pys[k]) - 3);
            bMaxY = Math.max(bMaxY, (int) Math.ceil(pys[k]) + (int) Math.ceil(galleryArchH) + 4);
        }

        return new ResurgenceSpec(hx, hz, ux, uz, nx, nz, phase, waterY, sideSign,
            deepConnected, sMax, sPortal, poolR, hwHall, hallPeakH, galleryRW, galleryArchH,
            bMinX, bMaxX, bMinZ, bMaxZ, Math.max(hardMinY, bMinY), Math.min(MAX_CAVE_Y, bMaxY),
            pxs, pys, pzs);
    }

    private static double[] validateKarstTarget(State st, long seed, double wx, double wz,
                                                int hardMinY, int gy0, double[] vorRes) {
        if (MacroTerrain.inActiveVolcanoCore(wx, wz)) return null;
        double[] g = Geology.at(wx, wz);
        double[] rg = Relief.geology(wx, wz);
        if (g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) return null;
        double surfH = MacroErosion.finalHeight(wx, wz);
        double precip = MacroClimate.precipitation(wx, wz);
        double kHydro = sstep(0.28, 0.44, g[Geology.CARBONATE]) * sstep(0.28, 0.42, precip) * sstep(72.0, 78.0, surfH);
        if (kHydro < 0.35) return null;

        double f0 = karstRiverNoise(seed, wx, wz);
        double gx = (karstRiverNoise(seed, wx + 2.0, wz) - karstRiverNoise(seed, wx - 2.0, wz)) / 4.0;
        double gz = (karstRiverNoise(seed, wx, wz + 2.0) - karstRiverNoise(seed, wx, wz - 2.0)) / 4.0;
        double kRivDist = sstep(-0.08, 0.22, grad2(seed ^ 0x41F4L, wx / 260.0, wz / 260.0) + 0.16);
        double dRiv = Math.abs(f0) / Math.max(0.0045, Math.hypot(gx, gz)) + (1.0 - kRivDist) * 40.0;
        if (dRiv > 8.8) return null;

        int ix0 = ((int) Math.floor(wx)) & ~15, iz0 = ((int) Math.floor(wz)) & ~15;
        double[][] kVor = collectKarstVoronoi(seed, ix0, iz0);
        evalKarstVoronoi(kVor, wx, wz, vorRes);
        int kWaterY = (int) Math.round(vorRes[0]);
        boolean atSeam = vorRes[3] > 0.5;
        if (atSeam || kWaterY < hardMinY + 14) return null;

        double minS = surfH;
        minS = Math.min(minS, MacroErosion.finalHeight(wx + 4.0, wz));
        minS = Math.min(minS, MacroErosion.finalHeight(wx - 4.0, wz));
        minS = Math.min(minS, MacroErosion.finalHeight(wx, wz + 4.0));
        minS = Math.min(minS, MacroErosion.finalHeight(wx, wz - 4.0));
        if (minS < kWaterY + 20.0 || surfH - SURFACE_SHIELD < kWaterY + 10.0) return null;
        if (gy0 - kWaterY < 8) return null;
        return new double[]{kWaterY, dRiv};
    }

    private static double[][] buildDescendingGalleryNodes(double gx0, double gy0, double gz0,
                                                          double tx, double tyFloor, double tz,
                                                          int sideSign, double nx, double nz,
                                                          double galleryArchH, int hardMinY) {
        int M = 56;
        double[] pxs = new double[M + 1];
        double[] pys = new double[M + 1];
        double[] pzs = new double[M + 1];
        double dxT = tx - gx0, dzT = tz - gz0;
        double dXZ = Math.hypot(dxT, dzT);
        double dY = gy0 - tyFloor;
        double loopR = Math.min(20.0, Math.max(7.0, (dY * 1.55 - dXZ) * 0.65));
        double phi0 = Math.atan2(sideSign * nz, sideSign * nx);
        double[] arc = new double[M + 1];
        for (int k = 0; k <= M; k++) {
            double u = (double) k / M;
            double env = Math.sin(Math.PI * u);
            env = env * env;
            double theta = phi0 + (u - 0.5) * (Math.PI * 0.70) * sideSign;
            double rx = gx0 + dxT * u + env * loopR * Math.cos(theta);
            double rz = gz0 + dzT * u + env * loopR * Math.sin(theta);
            pxs[k] = rx;
            pzs[k] = rz;
            if (k > 0) arc[k] = arc[k - 1] + Math.hypot(pxs[k] - pxs[k - 1], pzs[k] - pzs[k - 1]);
        }
        double totA = Math.max(1.0, arc[M]);
        for (int k = 0; k <= M; k++) {
            double aFrac = arc[k] / totA;
            double fY = gy0 + (tyFloor - gy0) * aFrac;
            double surfCap = MacroErosion.finalHeight(pxs[k], pzs[k]) - galleryArchH - 5.0;
            if (k >= 2 && k <= M - 4 && fY > surfCap) {
                double capW = sstep(1.5, 8.0, k);
                double capped = Math.max(tyFloor, surfCap);
                fY = fY - (fY - capped) * capW;
            }
            pys[k] = Math.max(hardMinY + 2, fY);
        }
        return new double[][]{pxs, pys, pzs};
    }

    /**
     * 当 3 条喀斯特暗河搜索射线均未命中暗河走廊（或为干燥喀斯特洞口）时，沿进深方向扇形扫描周围山体下的
     * 常规 {@code DeepCaverns} 干洞（cheese/spaghetti/noodle），先用 3D 连续噪声验证净空再做小样本区块确认。
     */
    private static double[] findGeneralCaveTarget(long seed, double hx, double hz, double ux, double uz,
                                                  double nx, double nz, int sideSign, double sMax, double hwHall,
                                                  double gx0, double gz0, int gy0, int hardMinY, int minBuildY) {
        double baseAng = Math.atan2(uz, ux);
        double[] angOffsets = {
            0.35 * sideSign, 0.0, 0.75 * sideSign, -0.35 * sideSign,
            1.15 * sideSign, -0.75 * sideSign, 1.50 * sideSign, -1.15 * sideSign
        };
        double minPortalClearDist = Math.max(46.0, sMax + 8.0);
        long checkedChunks = 0L;
        java.util.HashSet<Long> seenChunks = new java.util.HashSet<>(8);

        for (double r = 48.0; r <= 108.0; r += 20.0) {
            for (double dAng : angOffsets) {
                double ang = baseAng + dAng;
                double cx = gx0 + r * Math.cos(ang);
                double cz = gz0 + r * Math.sin(ang);
                double distH = Math.hypot(cx - hx, cz - hz);
                if (distH < minPortalClearDist || distH > 132.0) continue;
                double sPt = (cx - hx) * ux + (cz - hz) * uz;
                double dLatPt = Math.abs((cx - hx) * nx + (cz - hz) * nz);
                if (sPt <= sMax + 5.0 && dLatPt <= hwHall + 7.5) continue;
                if (MacroTerrain.inActiveVolcanoCore(cx, cz, 24.0)) continue;

                double[] g = Geology.at(cx, cz);
                double[] rg = Relief.geology(cx, cz);
                if (g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) continue;

                double surfH = MacroErosion.finalHeight(cx, cz);
                if (surfH < 72.0) continue;
                int wx = (int) Math.floor(cx);
                int wz = (int) Math.floor(cz);
                if (WaterFill.top(wx, wz) != WaterFill.NONE || WaterFill.lavaTop(wx, wz) != WaterFill.NONE) continue;
                if (!Double.isNaN(MacroHydro.waterLevel(cx, cz)) || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) continue;

                double carb = sstep(0.28, 0.60, g[Geology.CARBONATE]);
                double sed = sstep(0.20, 0.65, g[Geology.SED]);
                double basement = sstep(0.35, 0.78, g[Geology.BASEMENT]);
                double uplift = sstep(42.0, 95.0, g[Geology.U]);
                double tect = Math.max(uplift, Math.max(sstep(1.4, 5.0, rg[7]), sstep(0.22, 0.58, g[Geology.SUTURE])));
                double deep = MacroClimate.caveSpecForHeight(cx, cz, surfH)[2] >= -1 ? 1.0 : 0.0;
                double caveMask = sstep(55.0, 66.0, surfH);
                double carbThr = 0.66 - 0.01 * carb;
                double sedThr = 0.64 - 0.05 * sed;
                double shieldCalm = basement * (1.0 - Math.max(carb, tect));
                double lithScale = 1.0 - 0.68 * shieldCalm;
                double spagLimit = caveMask * 0.0102 * (1.0 + 0.14 * carb) * lithScale;
                double noodLimit = caveMask * 0.0046 * (1.0 + 0.10 * carb) * lithScale;

                int yHi = Math.min(gy0 - 10, (int) Math.floor(surfH) - SURFACE_SHIELD - 8);
                int yLo = Math.max(hardMinY + 12, gy0 - 54);
                boolean noiseHit = false;
                for (int y = yHi; y >= yLo; y -= 5) {
                    if (isOpenCaveNoise(seed, cx, y, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)
                            && isOpenCaveNoise(seed, cx, y + 2, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)
                            && isOpenCaveNoise(seed, cx, y + 4, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) {
                        int horiz = 0;
                        if (isOpenCaveNoise(seed, cx + 2.0, y + 2, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx - 2.0, y + 2, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx, y + 2, cz + 2.0, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx, y + 2, cz - 2.0, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (horiz >= 2) {
                            noiseHit = true;
                            break;
                        }
                    }
                }
                if (!noiseHit) continue;

                int x0c = Math.floorDiv(wx, 16) << 4;
                int z0c = Math.floorDiv(wz, 16) << 4;
                long cKey = com.wegener.util.HashKeys.of(x0c >> 4, z0c >> 4);
                if (!seenChunks.add(cKey)) continue;
                if (++checkedChunks > 1L) return null;

                double[][] chGrid = new double[5][5];
                for (int gz = 0; gz < 5; gz++) {
                    for (int gx = 0; gx < 5; gx++) {
                        chGrid[gx][gz] = MacroErosion.finalHeight(x0c + (gx << 2), z0c + (gz << 2));
                    }
                }
                int[] sf = new int[256];
                for (int clz = 0; clz < 16; clz++) {
                    int gz = clz >> 2;
                    double fz = (clz & 3) * 0.25;
                    for (int clx = 0; clx < 16; clx++) {
                        int gx = clx >> 2;
                        double fx = (clx & 3) * 0.25;
                        sf[(clz << 4) | clx] = (int) Math.floor(bilerp(chGrid, gx, gz, fx, fz));
                    }
                }
                ChunkPlan plan = evaluateChunkActions(seed, x0c, z0c, sf, minBuildY);
                if (plan == null) continue;

                double bestScore = Double.POSITIVE_INFINITY;
                double[] best = null;
                for (int clz = 2; clz <= 13; clz++) {
                    int cwz = z0c + clz;
                    for (int clx = 2; clx <= 13; clx++) {
                        int cwx = x0c + clx;
                        double dCandH = Math.hypot(cwx - hx, cwz - hz);
                        if (dCandH < minPortalClearDist || dCandH > 132.0) continue;
                        double sC = (cwx - hx) * ux + (cwz - hz) * uz;
                        double dLatC = Math.abs((cwx - hx) * nx + (cwz - hz) * nz);
                        if (sC <= sMax + 5.0 && dLatC <= hwHall + 7.5) continue;
                        double dXZ = Math.hypot(cwx - gx0, cwz - gz0);
                        int scanTop = Math.min(plan.maxY - 4, gy0 - 10);
                        int scanBot = Math.max(plan.minY + 4, gy0 - 54);
                        for (int y = scanTop; y >= scanBot; y--) {
                            if (plan.actionAt(clx, y, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 2, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 3, clz) != ACT_AIR) {
                                continue;
                            }
                            if (plan.actionAt(clx - 1, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx + 1, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz - 1) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz + 1) != ACT_AIR) {
                                continue;
                            }
                            int airCount = 0;
                            boolean nearFluidOrSeal = false;
                            for (int dy = -2; dy <= 3 && !nearFluidOrSeal; dy++) {
                                for (int dzN = -2; dzN <= 2 && !nearFluidOrSeal; dzN++) {
                                    for (int dxN = -2; dxN <= 2; dxN++) {
                                        byte a = plan.actionAt(clx + dxN, y + dy, clz + dzN);
                                        if (a == ACT_WATER || a == ACT_LAVA || a == ACT_SEAL || a == ACT_KARST_SEAL) {
                                            nearFluidOrSeal = true;
                                            break;
                                        }
                                        if (dy >= 0 && a == ACT_AIR) airCount++;
                                    }
                                }
                            }
                            if (nearFluidOrSeal || airCount < 18) continue;
                            int dY = gy0 - (y - 1);
                            if (dY < 9 || dXZ < dY * 0.85) continue;
                            double score = dXZ + 1.5 * Math.abs(dY - 22.0);
                            if (score < bestScore) {
                                bestScore = score;
                                best = new double[]{cwx + 0.5, (double) (y - 1), cwz + 0.5};
                            }
                        }
                    }
                }
                if (best != null) return best;
            }
        }
        return null;
    }

    /** 暗河双侧真实洞系连通搜索（不设假盲洞）：检视最多 6 个候选区块，同时搜寻深层下位与同层/上位干燥溶洞（y ∈ [gy0-52 .. gy0+22]）。 */
    private static double[] findConduitCaveTarget(long seed, double hx, double hz, double ux, double uz,
                                                  double nx, double nz, int sideSign, double sMax, double hwHall,
                                                  double gx0, double gz0, int gy0, int hardMinY, int minBuildY) {
        double baseAng = Math.atan2(uz, ux);
        double[] angOffsets = {0.0, 0.42 * sideSign, -0.42 * sideSign, 0.85 * sideSign, -0.85 * sideSign};
        double minPortalClearDist = Math.max(18.0, sMax);
        long checkedChunks = 0L;
        java.util.HashSet<Long> seenChunks = new java.util.HashSet<>(8);

        for (double r = 24.0; r <= 96.0; r += 18.0) {
            for (double dAng : angOffsets) {
                double ang = baseAng + dAng;
                double cx = gx0 + r * Math.cos(ang);
                double cz = gz0 + r * Math.sin(ang);
                double distH = Math.hypot(cx - hx, cz - hz);
                if (distH < minPortalClearDist || distH > 116.0) continue;
                if (MacroTerrain.inActiveVolcanoCore(cx, cz, 24.0)) continue;

                double[] g = Geology.at(cx, cz);
                double[] rg = Relief.geology(cx, cz);
                if (g[Geology.VOLC] >= 0.25 || rg[7] >= 2.0 || rg[8] < 0.62) continue;

                double surfH = MacroErosion.finalHeight(cx, cz);
                if (surfH < 72.0) continue;
                int wx = (int) Math.floor(cx);
                int wz = (int) Math.floor(cz);
                if (WaterFill.top(wx, wz) != WaterFill.NONE || WaterFill.lavaTop(wx, wz) != WaterFill.NONE) continue;
                if (!Double.isNaN(MacroHydro.waterLevel(cx, cz)) || !Double.isNaN(MacroHydro.lakeWaterLevel(cx, cz))) continue;

                double carb = sstep(0.28, 0.60, g[Geology.CARBONATE]);
                double sed = sstep(0.20, 0.65, g[Geology.SED]);
                double basement = sstep(0.35, 0.78, g[Geology.BASEMENT]);
                double uplift = sstep(42.0, 95.0, g[Geology.U]);
                double tect = Math.max(uplift, Math.max(sstep(1.4, 5.0, rg[7]), sstep(0.22, 0.58, g[Geology.SUTURE])));
                double deep = MacroClimate.caveSpecForHeight(cx, cz, surfH)[2] >= -1 ? 1.0 : 0.0;
                double caveMask = sstep(55.0, 66.0, surfH);
                double carbThr = 0.66 - 0.01 * carb;
                double sedThr = 0.64 - 0.05 * sed;
                double shieldCalm = basement * (1.0 - Math.max(carb, tect));
                double lithScale = 1.0 - 0.68 * shieldCalm;
                double spagLimit = caveMask * 0.0102 * (1.0 + 0.14 * carb) * lithScale;
                double noodLimit = caveMask * 0.0046 * (1.0 + 0.10 * carb) * lithScale;

                int yHi = Math.min(gy0 + 22, (int) Math.floor(surfH) - SURFACE_SHIELD - 5);
                int yLo = Math.max(hardMinY + 10, gy0 - 52);
                boolean noiseHit = false;
                for (int y = yHi; y >= yLo; y -= 4) {
                    if (isOpenCaveNoise(seed, cx, y, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)
                            && isOpenCaveNoise(seed, cx, y + 2, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) {
                        int horiz = 0;
                        if (isOpenCaveNoise(seed, cx + 2.0, y + 1, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx - 2.0, y + 1, cz, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx, y + 1, cz + 2.0, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (isOpenCaveNoise(seed, cx, y + 1, cz - 2.0, hardMinY, carb, sed, deep, caveMask, carbThr, sedThr, spagLimit, noodLimit)) horiz++;
                        if (horiz >= 2) {
                            noiseHit = true;
                            break;
                        }
                    }
                }
                if (!noiseHit) continue;

                int x0c = Math.floorDiv(wx, 16) << 4;
                int z0c = Math.floorDiv(wz, 16) << 4;
                long cKey = com.wegener.util.HashKeys.of(x0c >> 4, z0c >> 4);
                if (!seenChunks.add(cKey)) continue;
                if (++checkedChunks > 6L) return null;

                double[][] chGrid = new double[5][5];
                for (int gz = 0; gz < 5; gz++) {
                    for (int gx = 0; gx < 5; gx++) {
                        chGrid[gx][gz] = MacroErosion.finalHeight(x0c + (gx << 2), z0c + (gz << 2));
                    }
                }
                int[] sf = new int[256];
                for (int clz = 0; clz < 16; clz++) {
                    int gz = clz >> 2;
                    double fz = (clz & 3) * 0.25;
                    for (int clx = 0; clx < 16; clx++) {
                        int gx = clx >> 2;
                        double fx = (clx & 3) * 0.25;
                        sf[(clz << 4) | clx] = (int) Math.floor(bilerp(chGrid, gx, gz, fx, fz));
                    }
                }
                ChunkPlan plan = evaluateChunkActions(seed, x0c, z0c, sf, minBuildY);
                if (plan == null) continue;

                double bestScore = Double.POSITIVE_INFINITY;
                double[] best = null;
                for (int clz = 2; clz <= 13; clz++) {
                    int cwz = z0c + clz;
                    for (int clx = 2; clx <= 13; clx++) {
                        int cwx = x0c + clx;
                        double dCandH = Math.hypot(cwx - hx, cwz - hz);
                        if (dCandH < minPortalClearDist || dCandH > 116.0) continue;
                        double dXZ = Math.hypot(cwx - gx0, cwz - gz0);
                        int scanTop = Math.min(plan.maxY - 4, Math.min(sf[(clz << 4) | clx] - SURFACE_SHIELD - 5, gy0 + 22));
                        int scanBot = Math.max(plan.minY + 4, gy0 - 52);
                        for (int y = scanTop; y >= scanBot; y--) {
                            if (plan.actionAt(clx, y, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 2, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 3, clz) != ACT_AIR) {
                                continue;
                            }
                            if (plan.actionAt(clx - 1, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx + 1, y + 1, clz) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz - 1) != ACT_AIR
                                    || plan.actionAt(clx, y + 1, clz + 1) != ACT_AIR) {
                                continue;
                            }
                            int airCount = 0;
                            boolean nearFluidOrSeal = false;
                            for (int dy = -2; dy <= 3 && !nearFluidOrSeal; dy++) {
                                for (int dzN = -2; dzN <= 2 && !nearFluidOrSeal; dzN++) {
                                    for (int dxN = -2; dxN <= 2; dxN++) {
                                        byte a = plan.actionAt(clx + dxN, y + dy, clz + dzN);
                                        if (a == ACT_WATER || a == ACT_LAVA || a == ACT_SEAL || a == ACT_KARST_SEAL) {
                                            nearFluidOrSeal = true;
                                            break;
                                        }
                                        if (dy >= 0 && a == ACT_AIR) airCount++;
                                    }
                                }
                            }
                            if (nearFluidOrSeal || airCount < 18) continue;
                            int absDY = Math.abs(gy0 - (y - 1));
                            if (dXZ < absDY * 0.85) continue;
                            double score = dXZ + 0.8 * absDY;
                            if (score < bestScore) {
                                bestScore = score;
                                best = new double[]{cwx + 0.5, (double) (y - 1), cwz + 0.5};
                            }
                        }
                    }
                }
                if (best != null) return best;
            }
        }
        return null;
    }

    private static double[][] buildConduitBranchNodes(double gx0, double gy0, double gz0,
                                                      double tx, double tyFloor, double tz,
                                                      int sideSign, double nx, double nz,
                                                      double galleryArchH, int hardMinY) {
        int M = 40;
        double[] pxs = new double[M + 1];
        double[] pys = new double[M + 1];
        double[] pzs = new double[M + 1];
        double dxT = tx - gx0, dzT = tz - gz0;
        double dXZ = Math.hypot(dxT, dzT);
        double dY = Math.abs(gy0 - tyFloor);
        double loopR = Math.min(14.0, Math.max(3.5, Math.min(0.25 * dXZ, dY * 0.5)));
        double phi0 = Math.atan2(nz, nx);
        double[] arc = new double[M + 1];
        for (int k = 0; k <= M; k++) {
            double u = (double) k / M;
            double env = Math.sin(Math.PI * u);
            env = env * env;
            double theta = phi0 + (u - 0.5) * (Math.PI * 0.55) * sideSign;
            pxs[k] = gx0 + dxT * u + env * loopR * Math.cos(theta);
            pzs[k] = gz0 + dzT * u + env * loopR * Math.sin(theta);
            if (k > 0) arc[k] = arc[k - 1] + Math.hypot(pxs[k] - pxs[k - 1], pzs[k] - pzs[k - 1]);
        }
        double totA = Math.max(1.0, arc[M]);
        for (int k = 0; k <= M; k++) {
            double aFrac = arc[k] / totA;
            double fY = gy0 + (tyFloor - gy0) * aFrac;
            double surfCap = MacroErosion.finalHeight(pxs[k], pzs[k]) - galleryArchH - 5.0;
            if (k < 3) {
                fY = Math.max(fY, gy0);
            } else if (fY > surfCap) {
                fY = surfCap;
            }
            pys[k] = Math.max(hardMinY + 2, fY);
        }
        return new double[][]{pxs, pys, pzs};
    }

    private static void stampResurgenceSpec(ChunkPlan plan, ResurgenceSpec sp, int[] surfFloor, double poolR, int hardMin, int hardMax) {
        stampKarstHallAndGallery(plan, sp, surfFloor, true, poolR, hardMin, hardMax);
    }

    private static void stampDryKarstSpec(ChunkPlan plan, ResurgenceSpec sp, int[] surfFloor, int hardMin, int hardMax) {
        stampKarstHallAndGallery(plan, sp, surfFloor, false, 0.0, hardMin, hardMax);
    }

    /** 统一有水涌泉大厅与干燥山坡喀斯特前厅/石封护壳/钟乳连柱及伴生斜降溶道雕刻（100% 逐位一致）。 */
    private static void stampKarstHallAndGallery(ChunkPlan plan, ResurgenceSpec sp, int[] surfFloor,
                                                 boolean wet, double poolR, int hardMin, int hardMax) {
        int x0 = plan.x0, z0 = plan.z0;
        double sMax = sp.sMax;
        int baseY = sp.waterY;
        long colSeed = com.wegener.util.HashKeys.of((int) Math.round(sp.hx), (int) Math.round(sp.hz)) ^ baseY;
        double sPortal = sp.sPortal;
        double hwPortal = wet
            ? Math.min(5.8, Math.max(3.6, poolR * 0.76))
            : Math.min(5.2, Math.max(3.6, sp.hwHall * 0.62));
        double sTaper0 = Math.max(sPortal + 8.0, sMax - 8.0);
        double sEntry = Math.min(sPortal + 18.0, sPortal + 0.42 * (sMax - sPortal));
        double nearSMin = wet ? -3.0 : -5.0;
        double nearLatPad = wet ? 6.5 : 5.0;
        double widenLen = wet ? 16.0 : 14.0;
        double casingPad = wet ? 3.5 : 3.0;
        long pillarSalt = wet ? 0xC010L : 0xD4710L;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int colIdx = (lz << 4) | lx;
                int sTop = surfFloor[colIdx];
                int baseOff = colIdx * plan.ySpan;

                double dxH = wx - sp.hx, dzH = wz - sp.hz;
                double s = dxH * sp.ux + dzH * sp.uz;
                double latRaw = dxH * sp.nx + dzH * sp.nz;
                double sLat = latRaw - 1.4 * Math.sin(s * 0.20 + sp.phase);
                double dLat = Math.abs(sLat);
                boolean nearPortal = s >= nearSMin && s <= sMax + 4.0 && dLat <= sp.hwHall + nearLatPad;

                boolean lockedMask = false;
                int floorLockY = baseY;
                if (nearPortal) {
                    double hw = s < sPortal
                        ? hwPortal
                        : s <= sTaper0
                            ? hwPortal + (sp.hwHall - hwPortal) * sstep(sPortal, Math.min(sPortal + widenLen, sTaper0), s)
                            : s <= sMax
                                ? sp.hwHall * Math.sqrt(Math.max(0.0, 1.0 - Math.pow((s - sTaper0) / Math.max(4.0, sMax - sTaper0), 2.0)))
                                : 0.0;
                    if (wet && s < 3.0) hw = Math.min(hw, Math.max(3.8, poolR));

                    boolean inHall = s <= sMax && dLat <= hw;
                    int floorY = wet
                        ? baseY - 3 - (int) Math.round(4.0 * sstep(2.0, sPortal + 10.0, s))
                        : baseY - (int) Math.round(1.5 * sstep(sPortal, sMax, Math.max(sPortal, s)));
                    floorLockY = wet ? baseY : floorY;
                    int archPeak = wet
                        ? baseY + 6 + (int) Math.round((sp.hallPeakH - 6.0) * sstep(sPortal, sPortal + 12.0, s) * (1.0 - sstep(sMax - 9.0, sMax, s)))
                        : floorY + 7 + (int) Math.round((sp.hallPeakH - 7.0) * sstep(sPortal - 2.0, sPortal + 10.0, s) * (1.0 - sstep(sMax - 8.0, sMax, s)));
                    double casingLat = s > sTaper0 ? sp.hwHall + casingPad : hw + casingPad;
                    int sealBot = Math.max(hardMin, floorY - 2);

                    if (inHall) {
                        double latFrac = hw > 0.1 ? Math.min(1.0, dLat / hw) : 1.0;
                        if (wet) {
                            boolean openMouth = s < sPortal || (s <= sEntry + 5.5 && sTop < baseY + 5);
                            int ceilCap = openMouth
                                ? Math.min(hardMax, sTop)
                                : Math.min(hardMax, Math.min(sTop - 3, Math.max(baseY + 3, s < sPortal + 3.0 ? (sTop - 3) : (sTop - 4))));
                            int archTop = openMouth
                                ? Math.min(hardMax, sTop)
                                : Math.min(ceilCap, baseY + 1 + (int) Math.round((archPeak - (baseY + 1)) * (1.0 - latFrac * latFrac)));
                            if (s >= sPortal && s <= Math.min(sMax - 4.0, sEntry + 5.0) && sLat * sp.sideSign > 0.0) {
                                archTop = Math.max(archTop, Math.min(ceilCap, baseY + 2));
                            }
                            for (int y = sealBot; y <= Math.min(sTop - 1, floorY); y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                            }
                            boolean isPillar = s >= sPortal + 10.0 && s <= sMax - 10.0 && dLat >= 0.48 * hw && dLat <= 0.86 * hw
                                && grad2(colSeed ^ pillarSalt, wx / 10.5, wz / 10.5) > 0.56;
                            if (isPillar && sTop >= baseY + 7) {
                                stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, floorY + 1),
                                    Math.min(hardMax, Math.min(sTop - 1, archTop + 1)), ACT_KARST_WALL);
                            } else {
                                if (s >= 0.0) {
                                    int wTop = Math.min(hardMax, baseY);
                                    if (s < sPortal + 5.0 || sTop < baseY + 7) {
                                        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                                        for (int[] d : dirs4) {
                                            int nwx = wx + d[0], nwz = wz + d[1];
                                            int nWt = WaterFill.top(nwx, nwz);
                                            if (nWt < baseY) {
                                                double nFh = MacroErosion.finalHeight(nwx, nwz);
                                                int drySafeCap = (int) Math.ceil(nFh) - 1;
                                                if (nWt != WaterFill.NONE && drySafeCap < nWt) drySafeCap = nWt;
                                                if (drySafeCap < wTop) wTop = drySafeCap;
                                            }
                                        }
                                    }
                                    int wMaxY = Math.min(hardMax, Math.min(sTop, baseY));
                                    for (int y = Math.max(hardMin, floorY + 1); y <= wMaxY; y++) {
                                        plan.actions[baseOff + (y - hardMin)] = (y <= wTop) ? ACT_WATER : ACT_KARST_SEAL;
                                    }
                                }
                                stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, baseY + 1), archTop, ACT_AIR);
                                if (s >= sPortal) {
                                    stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, archTop + 1),
                                        Math.min(hardMax, Math.min(sTop - 1, archTop + 2)), ACT_KARST_WALL);
                                }
                            }
                            lockedMask = true;
                        } else {
                            int archTop = s < sPortal
                                ? Math.min(hardMax, sTop)
                                : Math.min(hardMax, Math.min(sTop - 4, floorY + 1 + (int) Math.round((archPeak - (floorY + 1)) * (1.0 - latFrac * latFrac))));
                            if (s < sPortal) {
                                if (WaterFill.top(wx, wz) == WaterFill.NONE
                                        && Double.isNaN(MacroHydro.waterLevel(wx, wz))
                                        && Double.isNaN(MacroHydro.lakeWaterLevel(wx, wz))) {
                                    for (int y = sealBot; y <= Math.min(sTop, floorY); y++) {
                                        plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                                    }
                                    stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, floorY + 1), archTop, ACT_AIR);
                                    lockedMask = true;
                                }
                            } else if (archTop > floorY + 1) {
                                for (int y = sealBot; y <= Math.min(sTop - 1, floorY); y++) {
                                    plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                                }
                                boolean isPillar = s >= sPortal + 9.0 && s <= sMax - 7.0 && dLat >= 0.48 * hw && dLat <= 0.85 * hw
                                    && grad2(colSeed ^ pillarSalt, wx / 10.5, wz / 10.5) > 0.56;
                                if (isPillar && sTop >= floorY + 6) {
                                    stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, floorY + 1),
                                        Math.min(hardMax, Math.min(sTop - 1, archTop + 1)), ACT_KARST_WALL);
                                } else {
                                    stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, floorY + 1), archTop, ACT_AIR);
                                    stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, archTop + 1),
                                        Math.min(hardMax, Math.min(sTop - 1, archTop + 2)), ACT_KARST_WALL);
                                }
                                lockedMask = true;
                            }
                        }
                    } else if (wet) {
                        double signedSide = sLat * sp.sideSign;
                        double stepMid = sPortal + 0.65 * (sEntry - sPortal);
                        boolean inStepOut = s >= sPortal && s < stepMid && signedSide > hw && signedSide <= hw + 3.6;
                        boolean inStepUp = s >= stepMid && s <= Math.min(sMax - 4.0, sEntry + 5.0)
                            && signedSide > hw && signedSide <= hw + 4.8;
                        if (inStepOut || inStepUp) {
                            boolean openMouth = s < sPortal || (s <= sEntry + 5.5 && sTop < baseY + 5);
                            int ceilCap = openMouth
                                ? Math.min(hardMax, sTop)
                                : Math.min(hardMax, Math.min(sTop - 3, Math.max(baseY + 3, s < sPortal + 3.0 ? (sTop - 3) : (sTop - 4))));
                            int shelfFloor = (inStepUp && ceilCap >= baseY + 3) ? (baseY + 1) : baseY;
                            int shelfAirTop = Math.min(ceilCap, shelfFloor + 5);
                            for (int y = sealBot; y <= Math.min(sTop - 1, shelfFloor); y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                            }
                            stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, shelfFloor + 1), shelfAirTop, ACT_AIR);
                            if (s >= sPortal) {
                                stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, shelfAirTop + 1),
                                    Math.min(hardMax, Math.min(sTop - 1, shelfAirTop + 2)), ACT_KARST_WALL);
                            }
                            lockedMask = (dLat <= hw + 1.4);
                        } else if (s >= -1.0 && s <= sMax + 4.0 && dLat <= casingLat) {
                            int sealTop = Math.min(hardMax, Math.min(sTop, baseY));
                            for (int y = sealBot; y <= sealTop; y++) {
                                plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                            }
                            if (s >= sPortal) {
                                int wallTop = Math.min(hardMax, Math.min(sTop - 1, archPeak + 2));
                                stampCarveRange(plan, baseOff, hardMin, Math.max(hardMin, sealTop + 1), wallTop, ACT_KARST_WALL);
                            }
                            lockedMask = (dLat <= (s > sTaper0 ? sp.hwHall : hw) + 1.4);
                        }
                    } else if (s >= sPortal && s <= sMax + 4.0 && dLat <= casingLat) {
                        int wallTop = Math.min(hardMax, Math.min(sTop - 1, archPeak + 2));
                        for (int y = sealBot; y <= Math.min(floorY, wallTop); y++) {
                            plan.actions[baseOff + (y - hardMin)] = ACT_KARST_SEAL;
                        }
                        stampCarveRange(plan, baseOff, hardMin, Math.max(sealBot, floorY + 1), wallTop, ACT_KARST_WALL);
                    }
                }

                // 2) 斜降伴生干燥大溶道
                stampGalleryCurve(plan, sp, colIdx, sTop, wx, wz, hardMin, hardMax,
                    lockedMask, floorLockY - (wet ? 10 : 4), floorLockY, wet ? 0.04 : 0.08, wet ? 0.92 : 0.90);
            }
        }
    }

    private static void stampGalleryCurve(ChunkPlan plan, ResurgenceSpec sp, int colIdx, int sTop, int wx, int wz,
                                          int hardMin, int hardMax, boolean lockMask, int lockLoY, int lockHiY,
                                          double topOpenU, double endOpenU) {
        double[] gx = sp.gx, gy = sp.gy, gz = sp.gz;
        int mPts = gx.length - 1;
        int baseOff = colIdx * plan.ySpan;
        double rW = sp.galleryRW;
        double maxR2 = (rW + 2.2) * (rW + 2.2);

        final int MAX_TURNS = 4;
        double[] cD2 = new double[MAX_TURNS];
        double[] cFY = new double[MAX_TURNS];
        double[] cU = new double[MAX_TURNS];
        int turnCnt = 0;

        for (int k = 0; k < mPts; k++) {
            double ax = gx[k], az = gz[k], ex = gx[k + 1] - ax, ez = gz[k + 1] - az;
            double l2 = ex * ex + ez * ez;
            double t = l2 <= 1e-9 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) / l2));
            double px = ax + ex * t - wx, pz = az + ez * t - wz;
            double d2 = px * px + pz * pz;
            if (d2 > maxR2) continue;
            double fy = gy[k] + (gy[k + 1] - gy[k]) * t;
            double u = (k + t) / mPts;
            int match = -1;
            for (int ti = 0; ti < turnCnt; ti++) {
                if (Math.abs(cFY[ti] - fy) < 7.0) {
                    match = ti;
                    break;
                }
            }
            if (match >= 0) {
                if (d2 < cD2[match]) {
                    cD2[match] = d2;
                    cFY[match] = fy;
                    cU[match] = u;
                }
            } else if (turnCnt < MAX_TURNS) {
                cD2[turnCnt] = d2;
                cFY[turnCnt] = fy;
                cU[turnCnt] = u;
                turnCnt++;
            } else {
                int worst = 0;
                for (int ti = 1; ti < MAX_TURNS; ti++) {
                    if (cD2[ti] > cD2[worst]) worst = ti;
                }
                if (d2 < cD2[worst]) {
                    cD2[worst] = d2;
                    cFY[worst] = fy;
                    cU[worst] = u;
                }
            }
        }
        if (turnCnt == 0) return;

        int floorMin = Math.min((int) Math.round(gy[0]), (int) Math.round(gy[mPts]));
        int[] tWallBot = new int[turnCnt];
        int[] tWallTop = new int[turnCnt];
        int[] tFloorTop = new int[turnCnt];
        int[] tArchAirTop = new int[turnCnt];
        double[] tDXZ = new double[turnCnt];
        boolean[] tOpen = new boolean[turnCnt];

        for (int ti = 0; ti < turnCnt; ti++) {
            double dXZ = Math.sqrt(cD2[ti]);
            double bestFY = cFY[ti];
            double bestU = cU[ti];
            int fY = (int) Math.round(bestFY);
            int floorTop = sp.deepConnected
                ? Math.max(hardMin + 1, Math.max(floorMin, fY))
                : Math.max(hardMin + 1, fY);
            if (bestU < 0.18 && sTop <= floorTop + 5 && floorTop > floorMin + 1) {
                floorTop = Math.max(hardMin + 1, Math.max(floorMin, sTop - 5));
            }
            boolean openSky = bestU < 0.18 && sTop <= lockHiY + 4 && sTop > lockHiY + 1;
            int surfCap = openSky ? sTop : (bestU < 0.18 ? (sTop - 3) : (sTop - 4));
            double latRatio = Math.min(1.0, dXZ / rW);
            int archAirTop = openSky
                ? Math.min(hardMax, sTop)
                : Math.min(hardMax, Math.min(surfCap,
                    floorTop + 1 + (int) Math.round(sp.galleryArchH * Math.sqrt(Math.max(0.0, 1.0 - latRatio * latRatio)))));
            tDXZ[ti] = dXZ;
            tFloorTop[ti] = floorTop;
            tArchAirTop[ti] = archAirTop;
            tWallBot[ti] = Math.max(hardMin, floorTop - 1);
            tWallTop[ti] = Math.min(hardMax, Math.min(sTop - 1, archAirTop + 2));
            tOpen[ti] = openSky || (bestU > endOpenU && sp.deepConnected) || (bestU < topOpenU);
        }

        for (int ti = 0; ti < turnCnt; ti++) {
            int wallBot = tWallBot[ti], wallTop = tWallTop[ti], floorTop = tFloorTop[ti];
            double dXZ = tDXZ[ti];
            boolean open = tOpen[ti];
            for (int y = wallBot; y <= wallTop; y++) {
                int off = baseOff + (y - hardMin);
                byte curAct = plan.actions[off];
                if (curAct != ACT_KEEP) continue;
                if (lockMask && y >= lockLoY && y <= lockHiY) continue;
                if (!open) {
                    plan.actions[off] = (y <= floorTop) ? ACT_KARST_SEAL : ACT_KARST_WALL;
                } else if (dXZ >= rW && y <= floorTop + 1) {
                    plan.actions[off] = ACT_KARST_SEAL;
                }
            }
        }

        for (int ti = 0; ti < turnCnt; ti++) {
            double dXZ = tDXZ[ti];
            if (dXZ >= rW) continue;
            int floorTop = tFloorTop[ti], archAirTop = tArchAirTop[ti];
            int airLo = Math.max(hardMin, floorTop + 1);
            int airHi = Math.min(hardMax, archAirTop);
            for (int y = airLo; y <= airHi; y++) {
                int off = baseOff + (y - hardMin);
                byte curAct = plan.actions[off];
                if (curAct == ACT_WATER || curAct == ACT_KARST_SEAL) continue;
                if (lockMask && y >= lockLoY && y <= lockHiY) continue;
                plan.actions[off] = ACT_AIR;
            }
        }
    }

    /** 跨叠加溶洞/暗河雕刻空腔或石壁时，统一保留先写水体与隔水石封包壳（避免后写 Spec 击穿前序暗河潭封层）。 */
    private static void stampCarveRange(ChunkPlan plan, int baseOff, int hardMin, int yLo, int yHi, byte action) {
        for (int y = yLo; y <= yHi; y++) {
            int off = baseOff + (y - hardMin);
            byte curAct = plan.actions[off];
            if (curAct == ACT_WATER || curAct == ACT_KARST_SEAL) continue;
            plan.actions[off] = action;
        }
    }
}
