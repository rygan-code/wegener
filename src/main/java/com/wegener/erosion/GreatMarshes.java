package com.wegener.erosion;

import com.wegener.hydro.Discharge;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.SeedEpoch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 0.5.0 地形真实淹没型大泽湿地（固定 73×73 局地窗口 + 确定性 Barnes Priority-Flood 圈闭求解）：
 * <ul>
 *   <li>由 {@link MacroHydro#marshCellAt} 经 5×5 NMS 锚定并与单遍 Budyko 水量平衡耦合；</li>
 *   <li>在固定 {@code 512×512} 格网（{@code 73×73}，步长 14 格）采样含真实沙丘/缓丘与构造/A3 的基础地形，
 *       叠加域扭曲宽底泛滥平原浅沉降并按原地形高程保留窄缘浅滩、稀疏小洲、外缘微隆与近河天然堤，再做 O(N log N) 确定性 Priority-Flood；</li>
 *   <li>保留开阔明水圈闭主泽（横跨宽度 ≥3 倍河宽）与短曲港汊，杜绝窄长贴河水塘与无湖干沟大泽。</li>
 * </ul>
 */
public final class GreatMarshes {
    private GreatMarshes() {}

    static final int GRID = 512;
    private static final int GN = 73;
    private static final int GNN = GN * GN;
    private static final double STEP = 14.0;
    private static final double HALF_SPAN = 504.0;
    private static final double APRON_W = 24.0;
    private static final double MAX_SEARCH_PAD = 680.0;
    private static final double SPILL_MARGIN = 0.55;
    private static final double SEA = 63.0;
    private static final int CACHE_MAX = 16_384;
    private static final Object NO_BASIN = new Object();

    private static final int[] NB8_DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] NB8_DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final double[] NB8_DIST = {14.0, 14.0, 14.0, 14.0, 19.79898987322333, 19.79898987322333, 19.79898987322333, 19.79898987322333};

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, Object> basins = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static final AtomicLong EPOCH = new AtomicLong(1L);
    private static volatile State STATE = new State(0L, EPOCH.get());
    private static final ThreadLocal<double[]> SAMPLE_OUT = ThreadLocal.withInitial(() -> new double[8]);
    private static final class LastHit {
        long epoch = -1L;
        Basin basin;
        boolean unique = false;
        int missGx0 = 1, missGx1 = -1, missGz0 = 1, missGz1 = -1;
    }
    private static final ThreadLocal<LastHit> LAST_HIT = ThreadLocal.withInitial(LastHit::new);

    static void bindSeed(long seed) {
        SeedEpoch.erosion();
        STATE = new State(seed, EPOCH.incrementAndGet());
    }

    static void clearState() {
        SeedEpoch.erosion();
        STATE = new State(0L, EPOCH.incrementAndGet());
    }

    private static final class ChannelArc {
        final double[] xs, zs, lvs, hws, depths;
        final double minX, maxX, minZ, maxZ;

        ChannelArc(double[] xs, double[] zs, double[] lvs, double[] hws, double[] depths) {
            this.xs = xs;
            this.zs = zs;
            this.lvs = lvs;
            this.hws = hws;
            this.depths = depths;
            double x0 = Double.POSITIVE_INFINITY, x1 = Double.NEGATIVE_INFINITY;
            double z0 = Double.POSITIVE_INFINITY, z1 = Double.NEGATIVE_INFINITY;
            double maxHW = 0.0;
            for (int i = 0; i < xs.length; i++) {
                if (xs[i] < x0) x0 = xs[i];
                if (xs[i] > x1) x1 = xs[i];
                if (zs[i] < z0) z0 = zs[i];
                if (zs[i] > z1) z1 = zs[i];
                if (hws[i] > maxHW) maxHW = hws[i];
            }
            double pad = maxHW + APRON_W + 6.0;
            this.minX = x0 - pad;
            this.maxX = x1 + pad;
            this.minZ = z0 - pad;
            this.maxZ = z1 + pad;
        }
    }

    private static final class Basin {
        final int mode;
        final boolean straddle;
        final double originX, originZ, gridMaxX, gridMaxZ;
        final double floodCx, floodCz, halfSpanX, halfSpanZ;
        final double effectiveWL, qIn, qOut, eMarsh, areaFrac;
        final double wetArea, meanCrossW, angleScore;
        final float[] sag, allowDomain, distToWet, hDep;
        final ChannelArc[] channels;
        final double minX, maxX, minZ, maxZ;

        Basin(int mode, boolean straddle, double originX, double originZ,
              double floodCx, double floodCz, double halfSpanX, double halfSpanZ,
              double effectiveWL, double qIn, double qOut, double eMarsh, double areaFrac,
              double wetArea, double meanCrossW, double angleScore,
              float[] sag, float[] allowDomain, float[] distToWet, float[] hDep,
              ChannelArc[] channels) {
            this.mode = mode;
            this.straddle = straddle;
            this.originX = originX;
            this.originZ = originZ;
            this.gridMaxX = sag != null ? originX + (GN - 1) * STEP : originX - 1.0;
            this.gridMaxZ = sag != null ? originZ + (GN - 1) * STEP : originZ - 1.0;
            this.floodCx = floodCx;
            this.floodCz = floodCz;
            this.halfSpanX = halfSpanX;
            this.halfSpanZ = halfSpanZ;
            this.effectiveWL = effectiveWL;
            this.qIn = qIn;
            this.qOut = qOut;
            this.eMarsh = eMarsh;
            this.areaFrac = areaFrac;
            this.wetArea = wetArea;
            this.meanCrossW = meanCrossW;
            this.angleScore = angleScore;
            this.sag = sag;
            this.allowDomain = allowDomain;
            this.distToWet = distToWet;
            this.hDep = hDep;
            this.channels = channels;

            double x0 = sag != null ? this.originX - 8.0 : Double.POSITIVE_INFINITY;
            double x1 = sag != null ? this.gridMaxX + 8.0 : Double.NEGATIVE_INFINITY;
            double z0 = sag != null ? this.originZ - 8.0 : Double.POSITIVE_INFINITY;
            double z1 = sag != null ? this.gridMaxZ + 8.0 : Double.NEGATIVE_INFINITY;
            for (ChannelArc ch : channels) {
                if (ch.minX < x0) x0 = ch.minX;
                if (ch.maxX > x1) x1 = ch.maxX;
                if (ch.minZ < z0) z0 = ch.minZ;
                if (ch.maxZ > z1) z1 = ch.maxZ;
            }
            if (!Double.isFinite(x0)) {
                x0 = floodCx - halfSpanX;
                x1 = floodCx + halfSpanX;
                z0 = floodCz - halfSpanZ;
                z1 = floodCz + halfSpanZ;
            }
            this.minX = x0;
            this.maxX = x1;
            this.minZ = z0;
            this.maxZ = z1;
        }
    }

    /** 按地形凹陷与导流渠道平滑下挖大泽湿床，并在河畔低坡建缓堤、外缘微弱凹口保持最低防漏余量。 */
    static double carve(double x, double z, double h) {
        if (h < SEA - 6.0 || h > 118.0) return h;
        Basin b = at(x, z);
        if (b == null) return h;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        double sagVal = smp[0];
        double domVal = smp[1];
        double distGrid = smp[2];
        double dChan = smp[3];
        double chanBed = smp[4];
        double chanLv = smp[5];
        if (Math.abs(sagVal) <= 1e-6 && domVal <= 1e-6 && dChan > APRON_W) return h;

        double riverEdge = MacroHydro.riverEdgeDistance(x, z);
        double hostBedFade = sstep(-1.5, 4.5, riverEdge);
        double bedFade = b.straddle ? 1.0 : hostBedFade;
        double riverWL = MacroHydro.waterLevelForBed(x, z, h);

        double riverFade = sstep(0.0, 3.0, riverEdge);
        double out = h;
        if (sagVal > 1e-5) {
            double dipped = out - sagVal * bedFade;
            double bedFloor = Math.max(SEA - 3.2, b.effectiveWL - 4.6);
            if (dipped < bedFloor && out > bedFloor) dipped = bedFloor;
            out = Math.min(out, dipped);
        } else if (sagVal < -1e-5 && riverFade > 1e-4) {
            double chanClear = sstep(0.0, 2.5, dChan);
            double lifted = Math.min(b.effectiveWL + 1.45, out - sagVal * bedFade * chanClear * riverFade);
            if (lifted > out) out = lifted;
        }
        if (b.straddle && distGrid < -6.0 && domVal > 0.5
                && (Double.isNaN(riverWL) || Math.abs(riverWL - b.effectiveWL) <= 1.2)) {
            double siltW = sstep(-6.0, -78.0, distGrid) * sstep(0.5, 0.95, domVal);
            double thalwegHint = riverEdge < 0.0 ? 0.65 * sstep(0.0, -6.0, riverEdge) : 0.0;
            double siltTarget = Math.max(SEA - 3.5, b.effectiveWL - 3.2) - thalwegHint;
            if (out < siltTarget) {
                out = out + (siltTarget - out) * siltW;
            }
        }
        if (dChan < 0.0 && Double.isFinite(chanBed) && chanBed < out) {
            if (Double.isFinite(riverWL) && Math.abs(chanLv - riverWL) > 1.2) {
                out = Math.min(out, out + (chanBed - out) * hostBedFade);
            } else {
                out = chanBed;
            }
        } else if (dChan >= 0.0 && dChan <= 20.0 && Double.isFinite(chanLv)) {
            double cutBank = (containFloor(chanLv) + 0.15) + dChan * 0.40;
            if (cutBank < out) {
                double wCut = (1.0 - sstep(12.0, 20.0, dChan)) * hostBedFade;
                out = out + (cutBank - out) * wCut;
            }
        }
        double dryHydroW = sstep(0.5, 4.5, riverEdge) * MacroHydro.lakeProtectFade(x, z, out, 2.5);
        if (dryHydroW > 1e-4) {
            if (dChan >= 0.0 && dChan <= APRON_W && Double.isFinite(chanLv)) {
                double wGrid = domVal <= 0.05 ? 1.0 : sstep(1.0, 4.5, distGrid);
                if (chanLv > b.effectiveWL + 0.05) {
                    double lakeWaterCeil = Math.ceil(b.effectiveWL) - 1.0;
                    double wElev = domVal <= 0.05 ? 1.0 : sstep(lakeWaterCeil - 1.2, lakeWaterCeil + 0.1, out);
                    if (wElev > wGrid) wGrid = wElev;
                }
                if (wGrid > 1e-4) {
                    double refRimLv = (domVal > 0.04) ? Math.max(chanLv, b.effectiveWL) : chanLv;
                    double minContain = containFloor(refRimLv);
                    double rimTarget = minContain + 0.25 * (1.0 - sstep01(dChan / APRON_W));
                    if (out < rimTarget && out >= SEA - 8.0) {
                        double wRim = (1.0 - sstep(2.0, APRON_W, dChan)) * wGrid * dryHydroW;
                        out = Math.max(out, out + (rimTarget - out) * wRim);
                    }
                }
            }
            if (distGrid > 0.0 && distGrid < 22.0 && dChan >= 0.0) {
                double minContain = containFloor(b.effectiveWL);
                if (out < minContain && out >= SEA - 8.0) {
                    double wOuter = sstep(0.0, 4.0, distGrid) * (1.0 - sstep(6.0, 22.0, distGrid))
                        * sstep(0.0, 2.5, dChan) * dryHydroW;
                    if (wOuter > 1e-4) {
                        out = Math.max(out, out + (minContain - out) * wOuter);
                    }
                }
            }
        }
        return out;
    }

    /** 大泽水面：处于真地形泛洪允许域或分汊水道内且真实最终地面低于水面 → 返回水位，否则 NaN。 */
    static double water(double x, double z, double finalBed) {
        if (finalBed > 118.0) return Double.NaN;
        Basin b = at(x, z);
        if (b == null) return Double.NaN;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        double domVal = smp[1];
        double distGrid = smp[2];
        double dChan = smp[3];
        double chanLv = smp[5];

        double wl = Double.NaN;
        if (dChan < 0.0 && (domVal <= 0.05 || dChan <= distGrid)) {
            if (domVal > 0.05 || chanLv - finalBed <= 5.0) {
                wl = chanLv;
            }
        } else if (domVal > 0.05 && distGrid <= 4.0) {
            wl = b.effectiveWL;
        }
        if (Double.isNaN(wl) || finalBed >= wl - 1e-6) return Double.NaN;
        return wl;
    }

    /** 预判是否位于大泽湿区核心（供 Ponds/Creeks/Oxbows 接入与避让；不含旱岛）。 */
    static double rawWaterLevel(double x, double z) {
        if (MacroTerrain.height(x, z) > 150.0) return Double.NaN;
        Basin b = at(x, z);
        if (b == null) return Double.NaN;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        if (smp[3] <= 1.5 && Double.isFinite(smp[5])) return smp[5];
        if (smp[2] <= 2.0) return b.effectiveWL;
        return Double.NaN;
    }

    /**
     * 起伏层大泽掩膜：保留湖周及洲岛正向沙丘/微丘起伏（让岸线与岛屿真随地形凹凸），
     * 仅渐隐分汊窄槽内起伏并约束外圈微凹防负起伏砸穿外溢。
     */
    static double applyReliefMask(double x, double z, double h, double r) {
        if (r == 0.0) return 0.0;
        if (h > 118.0) return r;
        Basin b = at(x, z);
        if (b == null) return r;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        double domVal = smp[1];
        double distGrid = smp[2];
        double dChan = smp[3];

        if (dChan <= 12.0) {
            r *= sstep(2.0, 12.0, dChan);
        }
        if (r > 0.0) {
            double posSpan = Math.max(24.0, Math.min(48.0, r * 4.5));
            r *= sstep(0.0, posSpan, distGrid);
        } else if (r < 0.0) {
            double riverEdge = MacroHydro.riverEdgeDistance(x, z);
            double dryHydroW = sstep(0.5, 4.5, riverEdge) * MacroHydro.lakeProtectFade(x, z, h, 2.5);
            if (dChan >= 2.0 && dChan <= APRON_W && Double.isFinite(smp[5])
                    && dryHydroW > 1e-4 && h >= SEA - 8.0) {
                double wGrid = domVal <= 0.05 ? 1.0 : sstep(1.0, 4.5, distGrid);
                if (smp[5] > b.effectiveWL + 0.05) {
                    double lakeWaterCeil = Math.ceil(b.effectiveWL) - 1.0;
                    double wElev = domVal <= 0.05 ? 1.0 : sstep(lakeWaterCeil - 1.2, lakeWaterCeil + 0.1, h);
                    if (wElev > wGrid) wGrid = wElev;
                }
                if (wGrid > 1e-4) {
                    double refRimLv = (domVal > 0.04) ? Math.max(smp[5], b.effectiveWL) : smp[5];
                    double minContain = containFloor(refRimLv);
                    double lim = Math.min(0.0, minContain - h);
                    if (r < lim) {
                        double w = (1.0 - sstep(10.0, APRON_W, dChan)) * wGrid * dryHydroW;
                        r = r + (lim - r) * w;
                    }
                }
            }
            if (distGrid < 8.0) {
                double floorMin = Math.max(SEA - 3.2, b.effectiveWL - 5.0);
                double lim = Math.min(0.0, floorMin - h);
                if (r < lim) {
                    double wFloor = 1.0 - sstep(0.0, 8.0, distGrid);
                    r = r + (lim - r) * wFloor;
                }
            }
            if (distGrid > 0.0 && distGrid < 22.0 && dChan >= 0.0
                    && dryHydroW > 1e-4 && h >= SEA - 8.0) {
                double minContain = containFloor(b.effectiveWL);
                double lim = Math.min(0.0, minContain - h);
                if (r < lim) {
                    double w = sstep(0.0, 4.0, distGrid) * (1.0 - sstep(6.0, 22.0, distGrid))
                        * sstep(0.0, 2.5, dChan) * dryHydroW;
                    if (w > 1e-4) {
                        r = r + (lim - r) * w;
                    }
                }
            }
        }
        return r;
    }

    /** 保护大泽湿地湿核心免受强构造断裂及陆内浅凹强抬破坏（水内 0，离湿边 2–18 格渐回 1）。 */
    static double reliefFade(double x, double z) {
        if (MacroTerrain.height(x, z) > 150.0) return 1.0;
        Basin b = at(x, z);
        if (b == null) return 1.0;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        double cf = smp[3] <= 12.0 ? sstep(2.0, 12.0, smp[3]) : 1.0;
        double gf = sstep(2.0, 18.0, smp[2]);
        return Math.min(cf, gf);
    }

    /**
     * 公开透传大泽地貌信息：{wetlandWeight, waterDepth, distToWaterEdge, mode, marshWL}；不在大泽范围返回 null。
     * {@code wetlandWeight} 按相对水位高差 {@code hDep - effectiveWL} 与域扭曲岸距联合计算，实现毛细润湿边缘而不画圆环。
     */
    public static double[] infoAt(double x, double z) {
        if (MacroTerrain.height(x, z) > 150.0) return null;
        Basin b = at(x, z);
        if (b == null) return null;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        double distGrid = smp[2];
        double dChan = smp[3];
        double chanLv = smp[5];
        double hDepGrid = smp[6];
        if (distGrid > 36.0 && dChan > 8.0) return null;

        long s = STATE.seed;
        double wetLake = 0.0;
        if (distGrid <= 0.0) {
            wetLake = 1.0;
        } else if (distGrid <= 36.0 && b.sag != null) {
            double dWarpLake = distGrid + 6.5 * Relief.fbmPublic(s ^ 0x6A31L, x, z, 28.0, 2, 0.5);
            double latLake = 1.0 - sstep(0.0, 32.0, dWarpLake);
            double aboveW = Math.max(0.0, hDepGrid - b.effectiveWL);
            double aboveAdj = aboveW + 0.45 * Relief.fbmPublic(s ^ 0x6A32L, x, z, 22.0, 2, 0.5);
            double capLake = 1.0 - sstep(0.55, 2.8, aboveAdj);
            wetLake = latLake * capLake;
            if (distGrid <= 2.2) {
                wetLake = Math.max(wetLake, 1.0 - sstep(0.0, 2.2, distGrid));
            }
        }

        double wetChan = 0.0;
        if (dChan <= 0.0) {
            wetChan = 1.0;
        } else if (dChan <= 7.0 && Double.isFinite(chanLv)) {
            double aboveChan = Math.max(0.0, MacroHydro.finalHeight(x, z) - chanLv);
            double aboveChanAdj = aboveChan + 0.45 * Relief.fbmPublic(s ^ 0x6A32L, x, z, 22.0, 2, 0.5);
            double capChan = 1.0 - sstep(0.5, 2.2, aboveChanAdj);
            wetChan = (1.0 - sstep(0.0, 7.0, dChan)) * capChan;
            if (dChan <= 1.5) {
                wetChan = Math.max(wetChan, 1.0 - sstep(0.0, 1.5, dChan));
            }
        }

        double wetW = Math.max(wetLake, wetChan);
        double dWater = Math.min(distGrid, dChan);
        boolean useChan = dChan < distGrid && Double.isFinite(chanLv);
        double refWL = useChan ? chanLv : b.effectiveWL;
        double depth = (dWater <= 0.0)
            ? ((useChan && Double.isFinite(smp[4])) ? Math.max(0.25, refWL - smp[4]) : Math.max(0.15, refWL - hDepGrid))
            : 0.0;
        if (wetW <= 1e-4 && distGrid > 2.2 && dChan > 1.5) return null;
        return new double[] {wetW, depth, dWater, b.mode, refWL, b.straddle ? 1.0 : 0.0};
    }

    /** 粗格大泽汇总元数据 {floodCx, floodCz, halfSpanX, halfSpanZ, effectiveWL, mode, qIn, qOut, eMarsh, areaFrac}。 */
    public static double[] cellSummary(int cx, int cz) {
        State st = STATE;
        Basin b = getBasin(st, cx, cz);
        if (b == null) return null;
        return new double[] {
            b.floodCx, b.floodCz, b.halfSpanX, b.halfSpanZ,
            b.effectiveWL, b.mode, b.qIn, b.qOut, b.eMarsh, b.areaFrac
        };
    }

    private static Basin at(double x, double z) {
        State st = STATE;
        LastHit lh = LAST_HIT.get();
        int gx0 = Math.floorDiv((int) Math.floor(x - MAX_SEARCH_PAD), GRID);
        int gx1 = Math.floorDiv((int) Math.floor(x + MAX_SEARCH_PAD), GRID);
        int gz0 = Math.floorDiv((int) Math.floor(z - MAX_SEARCH_PAD), GRID);
        int gz1 = Math.floorDiv((int) Math.floor(z + MAX_SEARCH_PAD), GRID);
        if (lh.epoch != st.epoch) {
            lh.basin = null;
            lh.unique = false;
            lh.missGx0 = 1;
            lh.missGx1 = -1;
            lh.missGz0 = 1;
            lh.missGz1 = -1;
            lh.epoch = st.epoch;
        } else {
            Basin lb = lh.basin;
            if (lb != null && lh.unique && x >= lb.minX && x <= lb.maxX && z >= lb.minZ && z <= lb.maxZ) {
                return lb;
            }
            if (gx0 >= lh.missGx0 && gx1 <= lh.missGx1 && gz0 >= lh.missGz0 && gz1 <= lh.missGz1) {
                return null;
            }
        }
        boolean anyBasinInCells = false;
        Basin hit = null;
        int aabbHits = 0;
        double bestMetric = Double.POSITIVE_INFINITY;
        double[] smp = SAMPLE_OUT.get();
        for (int cz = gz0; cz <= gz1; cz++) {
            for (int cx = gx0; cx <= gx1; cx++) {
                Basin b = getBasin(st, cx, cz);
                if (b == null) continue;
                anyBasinInCells = true;
                if (x >= b.minX && x <= b.maxX && z >= b.minZ && z <= b.maxZ) {
                    aabbHits++;
                    if (aabbHits == 1) {
                        hit = b;
                    } else {
                        if (aabbHits == 2) {
                            sampleBasin(hit, x, z, smp);
                            bestMetric = Math.min(smp[2], smp[3]);
                        }
                        sampleBasin(b, x, z, smp);
                        double m = Math.min(smp[2], smp[3]);
                        if (m < bestMetric - 1e-6 || (Math.abs(m - bestMetric) <= 1e-6
                                && (b.floodCx < hit.floodCx || (b.floodCx == hit.floodCx && b.floodCz < hit.floodCz)))) {
                            bestMetric = m;
                            hit = b;
                        }
                    }
                }
            }
        }
        if (hit != null) {
            lh.basin = hit;
            lh.unique = (aabbHits == 1);
            return hit;
        }
        if (!anyBasinInCells) {
            lh.missGx0 = gx0;
            lh.missGx1 = gx1;
            lh.missGz0 = gz0;
            lh.missGz1 = gz1;
        }
        return null;
    }

    private static Basin getBasin(State st, int cx, int cz) {
        long key = HashKeys.of(cx, cz);
        Object cached = st.basins.get(key);
        if (cached != null) return cached == NO_BASIN ? null : (Basin) cached;
        MacroHydro.MarshCell mc = MacroHydro.marshCellAt(cx, cz);
        Basin built = mc != null ? buildBasin(st, cx, cz, mc) : null;
        Object val = built != null ? built : NO_BASIN;
        if (st.basins.size() > CACHE_MAX) st.basins.clear();
        Object prev = st.basins.putIfAbsent(key, val);
        Object chosen = prev != null ? prev : val;
        return chosen == NO_BASIN ? null : (Basin) chosen;
    }

    private static Basin buildBasin(State st, int cx, int cz, MacroHydro.MarshCell mc) {
        MacroHydro.MarshHostInfo host = MacroHydro.marshHostInfo(cx, cz);
        if (host == null) return null;
        double ccX = cx * (double) GRID + 256.0;
        double ccZ = cz * (double) GRID + 256.0;
        double areaFrac = mc.areaFrac();
        boolean terminal = mc.mode() == MacroHydro.MARSH_TERMINAL;
        double[] spX = host.spineX();
        double[] spZ = host.spineZ();
        double[] spLv = host.spineLv();
        double[] spHW = host.spineHW();

        double axisX, axisZ;
        Basin best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        if (!terminal && spX != null && spX.length >= 13) {
            int iA = 2, iB = spX.length - 3;
            double dx = spX[iB] - spX[iA], dz = spZ[iB] - spZ[iA];
            double dl = Math.hypot(dx, dz);
            if (dl <= 1e-6) { axisX = mc.flowDx(); axisZ = mc.flowDz(); }
            else { axisX = dx / dl; axisZ = dz / dl; }

            int mid = spX.length / 2;
            double rivW = 2.0 * spHW[mid];
            double baseX = spX[mid], baseZ = spZ[mid];
            double[] sides = {1.0, -1.0};

            boolean canStraddle = (host.inLevel() - host.outLevel()) <= 0.60;
            if (canStraddle) {
                double[][] straddleCands = {
                    {0.0, 0.0},
                    {sides[0], 55.0},
                    {sides[1], 55.0}
                };
                for (double[] sc : straddleCands) {
                    double nX = -sc[0] * axisZ, nZ = sc[0] * axisX;
                    double gx = baseX + nX * sc[1];
                    double gz = baseZ + nZ * sc[1];
                    double dxC = gx - ccX, dzC = gz - ccZ;
                    double dC = Math.hypot(dxC, dzC);
                    if (dC > 220.0) {
                        gx = ccX + dxC * (220.0 / dC);
                        gz = ccZ + dzC * (220.0 / dC);
                    }
                    Basin built = tryBuildAt(st, cx, cz, mc, host, false, true, axisX, axisZ, gx, gz, rivW);
                    if (built == null) continue;
                    double score = built.meanCrossW * Math.sqrt(Math.max(1.0, built.wetArea)) * built.angleScore;
                    if (score > bestScore) {
                        bestScore = score;
                        best = built;
                    }
                }
            }

            if (best == null) {
                double[] latOffsets = {
                    Math.max(270.0, spHW[mid] + 245.0) + 65.0 * areaFrac,
                    Math.max(345.0, spHW[mid] + 315.0) + 85.0 * areaFrac
                };
                for (double side : sides) {
                    double nX = -side * axisZ, nZ = side * axisX;
                    for (double off : latOffsets) {
                        double gx = baseX + nX * off;
                        double gz = baseZ + nZ * off;
                        double dxC = gx - ccX, dzC = gz - ccZ;
                        double dC = Math.hypot(dxC, dzC);
                        if (dC > 320.0) {
                            gx = ccX + dxC * (320.0 / dC);
                            gz = ccZ + dzC * (320.0 / dC);
                        }
                        Basin built = tryBuildAt(st, cx, cz, mc, host, false, false, axisX, axisZ, gx, gz, rivW);
                        if (built == null) continue;
                        double score = built.meanCrossW * Math.sqrt(Math.max(1.0, built.wetArea)) * built.angleScore;
                        if (score > bestScore) {
                            bestScore = score;
                            best = built;
                        }
                    }
                }
            }
        } else {
            MacroHydro.TermInflow[] termIns = host.termInflows();
            axisX = host.termInTx();
            axisZ = host.termInTz();
            double dl = Math.hypot(axisX, axisZ);
            if (dl <= 1e-6) { axisX = mc.flowDx(); axisZ = mc.flowDz(); }
            else { axisX /= dl; axisZ /= dl; }
            double rivW = 2.0 * host.termInHW();
            double minInLv = host.termInLv();
            if (termIns != null && termIns.length > 0) {
                for (MacroHydro.TermInflow inf : termIns) {
                    if (inf.lv() < minInLv) minInLv = inf.lv();
                }
            }
            boolean termEngulf = (minInLv - host.marshWL()) <= 0.60;
            double fwd = termEngulf ? (110.0 + 45.0 * areaFrac) : (210.0 + 50.0 * areaFrac);
            double baseX = host.termInX() + axisX * fwd;
            double baseZ = host.termInZ() + axisZ * fwd;
            double[] shifts = {0.0, -60.0, 60.0, -110.0, 110.0};
            List<double[]> cands = new ArrayList<>(10);
            for (double sh : shifts) {
                cands.add(new double[]{baseX - axisZ * sh, baseZ + axisX * sh});
            }
            if (termIns != null && termIns.length >= 2) {
                double sumX = 0.0, sumZ = 0.0;
                for (MacroHydro.TermInflow inf : termIns) {
                    sumX += inf.x();
                    sumZ += inf.z();
                }
                double inCenX = sumX / termIns.length;
                double inCenZ = sumZ / termIns.length;
                double midX = 0.5 * (inCenX + ccX);
                double midZ = 0.5 * (inCenZ + ccZ);
                cands.add(new double[]{inCenX, inCenZ});
                cands.add(new double[]{midX, midZ});
                cands.add(new double[]{ccX, ccZ});
                cands.add(new double[]{midX - axisZ * 70.0, midZ + axisX * 70.0});
                cands.add(new double[]{midX + axisZ * 70.0, midZ - axisX * 70.0});
            }
            for (double[] cand : cands) {
                double gx = cand[0], gz = cand[1];
                double dxC = gx - ccX, dzC = gz - ccZ;
                double dC = Math.hypot(dxC, dzC);
                if (dC > 220.0) {
                    gx = ccX + dxC * (220.0 / dC);
                    gz = ccZ + dzC * (220.0 / dC);
                }
                Basin built = tryBuildAt(st, cx, cz, mc, host, true, false, axisX, axisZ, gx, gz, rivW);
                if (built == null) continue;
                double score = built.meanCrossW * Math.sqrt(Math.max(1.0, built.wetArea)) * built.angleScore;
                if (score > bestScore) {
                    bestScore = score;
                    best = built;
                }
            }
        }
        return best;
    }

    private static Basin tryBuildAt(State st, int cx, int cz, MacroHydro.MarshCell mc, MacroHydro.MarshHostInfo host,
                                    boolean terminal, boolean straddle, double axisX, double axisZ, double candCx, double candCz, double rivW) {
        double originX = Math.floor((candCx - HALF_SPAN) / STEP) * STEP;
        double originZ = Math.floor((candCz - HALF_SPAN) / STEP) * STEP;
        double centerGx = originX + HALF_SPAN;
        double centerGz = originZ + HALF_SPAN;

        // Fast 5-point core precheck before evaluating the 73x73 grid
        double[][] probePts = {
            {centerGx, centerGz}, {centerGx - 84.0, centerGz}, {centerGx + 84.0, centerGz},
            {centerGx, centerGz - 84.0}, {centerGx, centerGz + 84.0}
        };
        int seaCnt = 0;
        double hSum = 0.0;
        for (double[] pp : probePts) {
            double ph = MacroHydro.finalHeight(pp[0], pp[1]);
            if (ph < SEA - 0.5 && MacroHydro.nearestRiverEdgeWithin(pp[0], pp[1], 24.0, true) > 6.0) seaCnt++;
            hSum += ph;
        }
        if (seaCnt >= 4 || (hSum / probePts.length) > host.marshWL() + 14.0) return null;

        double[] spX = host.spineX();
        double[] spZ = host.spineZ();
        double[] spLv = host.spineLv();
        double[] spHW = host.spineHW();

        double[] h0 = new double[GNN];
        double[] hMacroArr = new double[GNN];
        double[] rEdge = new double[GNN];
        double[] forbFloor = new double[GNN];
        double[] nearRivWL = new double[GNN];
        Arrays.fill(nearRivWL, Double.NaN);
        boolean[] onRiver = new boolean[GNN];
        boolean[] onHostRiver = new boolean[GNN];
        boolean[] foreignRiver = new boolean[GNN];
        boolean anyForeign = false;
        boolean[] forbidden = new boolean[GNN];
        MacroHydro.TermInflow[] termIns = terminal ? host.termInflows() : null;
        double minInLv = host.termInLv();
        double minNearRivWL = terminal ? MacroHydro.nearestWetRiverLevel(host.termInX(), host.termInZ(), 8.0) : Double.NaN;
        if (termIns != null && termIns.length > 0) {
            for (MacroHydro.TermInflow inf : termIns) {
                if (inf.lv() < minInLv) minInLv = inf.lv();
                double nwl = MacroHydro.nearestWetRiverLevel(inf.x(), inf.z(), 8.0);
                if (Double.isFinite(nwl) && (!Double.isFinite(minNearRivWL) || nwl < minNearRivWL)) {
                    minNearRivWL = nwl;
                }
            }
        }
        boolean termEngulf = terminal && (minInLv - host.marshWL()) <= 0.60;
        boolean engulf = straddle || termEngulf;
        boolean lateralThru = !terminal && !straddle;

        double[] coreBuf = new double[GNN];
        int coreCnt = 0;

        for (int j = 0; j < GN; j++) {
            double wz = originZ + j * STEP;
            for (int i = 0; i < GN; i++) {
                int idx = j * GN + i;
                double wx = originX + i * STEP;
                double hm = MacroHydro.finalHeight(wx, wz);
                hMacroArr[idx] = hm;
                h0[idx] = MacroErosion.preTalusForMarsh(wx, wz, hm);

                double re = MacroHydro.nearestRiverEdgeWithin(wx, wz, 140.0, true);
                rEdge[idx] = re;
                if (!terminal) {
                    boolean onHost = (spX != null && spX.length >= 2)
                        && minEdgeDistToSpine(wx, wz, spX, spZ, spHW) <= 14.0;
                    onHostRiver[idx] = onHost;
                    if (!straddle) {
                        boolean isForeign = (re <= 6.0) && !onHost;
                        foreignRiver[idx] = isForeign;
                        if (isForeign) anyForeign = true;
                    }
                }

                double lkWL = MacroHydro.lakeWaterLevel(wx, wz);
                double dryLk = MacroHydro.nearDryLakeLevel(wx, wz);
                boolean forb = (hm < SEA - 0.5 && re > 6.0)
                    || Double.isFinite(lkWL)
                    || Double.isFinite(dryLk)
                    || MacroTerrain.inActiveVolcanoCore(wx, wz, 48.0)
                    || MacroTerrain.calderaAt(wx, wz) != null;
                forbidden[idx] = forb;
                if (forb) {
                    if (hm < SEA - 0.5) forbFloor[idx] = hm;
                    else if (Double.isFinite(lkWL)) forbFloor[idx] = Math.min(hm, lkWL);
                    else forbFloor[idx] = h0[idx];
                }
                double nwl = (re <= 2.5) ? MacroHydro.nearestWetRiverLevel(wx, wz, 2.5) : Double.NaN;
                nearRivWL[idx] = nwl;
                boolean isRiv = Double.isFinite(nwl);
                onRiver[idx] = isRiv;

                if (!forb && !isRiv && Math.hypot(wx - centerGx, wz - centerGz) <= 210.0) {
                    coreBuf[coreCnt++] = h0[idx];
                }
            }
        }
        if (coreCnt < 16) return null;
        Arrays.sort(coreBuf, 0, coreCnt);
        double hRef = coreBuf[(int) Math.floor(0.35 * (coreCnt - 1))];
        if (hRef > host.marshWL() + 11.5) return null;

        if (straddle) {
            double wlLo = Math.max(SEA - 0.5, host.outLevel() - 1.5);
            double wlHi = host.inLevel() + 2.5;
            if (expandHostRiverAndMarkForeign(rEdge, nearRivWL, onHostRiver, foreignRiver, true, wlLo, wlHi)) {
                anyForeign = true;
            }
        } else if (terminal) {
            for (int j = 0; j < GN; j++) {
                double wz = originZ + j * STEP;
                for (int i = 0; i < GN; i++) {
                    int idx = j * GN + i;
                    if (rEdge[idx] > 8.0) continue;
                    double wx = originX + i * STEP;
                    boolean seed = false;
                    if (termIns != null && termIns.length > 0) {
                        for (MacroHydro.TermInflow inf : termIns) {
                            if (Math.hypot(wx - inf.x(), wz - inf.z()) <= Math.max(24.0, inf.hw() + 20.0)
                                    || isNearTermInflowRay(wx, wz, inf.x(), inf.z(), inf.tx(), inf.tz(), inf.hw())) {
                                seed = true;
                                break;
                            }
                        }
                    } else {
                        seed = Math.hypot(wx - host.termInX(), wz - host.termInZ()) <= Math.max(24.0, host.termInHW() + 20.0)
                            || isNearTermInflowRay(wx, wz, host.termInX(), host.termInZ(),
                                host.termInTx(), host.termInTz(), host.termInHW());
                    }
                    if (seed) {
                        onHostRiver[idx] = true;
                    }
                }
            }
            if (expandHostRiverAndMarkForeign(rEdge, nearRivWL, onHostRiver, foreignRiver, false, 0.0, 0.0)) {
                anyForeign = true;
            }
        }

        double[] forbDist = computeForbiddenDistance(forbidden);
        double[] foreignDist;
        if (anyForeign) {
            foreignDist = computeForbiddenDistance(foreignRiver);
        } else {
            foreignDist = new double[GNN];
            Arrays.fill(foreignDist, 1e6);
        }
        double[] env = new double[GNN];
        double[] boxFadeArr = new double[GNN];
        double[] rawTex = new double[GNN];
        double[] shoalMask = new double[GNN];
        double[] isletMask = new double[GNN];
        double[] rimBand = new double[GNN];
        double[] forbNear = new double[GNN];
        double[] rWarpedArr = new double[GNN];
        Arrays.fill(rWarpedArr, 99.0);
        double halfLen = terminal ? (230.0 + 70.0 * mc.areaFrac()) : (285.0 + 75.0 * mc.areaFrac());
        double halfWid = terminal ? (200.0 + 70.0 * mc.areaFrac()) : ((straddle ? 255.0 : 235.0) + 85.0 * mc.areaFrac());
        double openLake = terminal ? 0.15 : sstep(14.0, 36.0, mc.qIn());
        double shelfEndLo = 0.45 - 0.15 * openLake;
        double shelfEndHi = 0.72 - 0.26 * openLake;
        double shoalGain = 0.78 - 0.33 * openLake;
        double isletLo = 0.44 + 0.20 * openLake;
        double isletHi = 0.68 + 0.16 * openLake;
        long s = st.seed;

        for (int j = 0; j < GN; j++) {
            double wz = originZ + j * STEP;
            for (int i = 0; i < GN; i++) {
                int idx = j * GN + i;
                double wx = originX + i * STEP;
                double rCenter = Math.hypot(wx - centerGx, wz - centerGz);
                double boxFade = 1.0 - sstep(462.0, 494.0, rCenter);
                boxFadeArr[idx] = boxFade;
                if (boxFade <= 1e-4) {
                    env[idx] = 0.0;
                    continue;
                }
                forbNear[idx] = forbidden[idx] ? 0.0 : sstep(4.0, 16.0, forbDist[idx]);
                if (forbNear[idx] <= 1e-4) {
                    env[idx] = 0.0;
                    continue;
                }

                double qx = wx + 56.0 * Relief.fbmPublic(s ^ 0x6A11L, wx, wz, 175.0, 2, 0.5)
                    + 18.0 * Relief.fbmPublic(s ^ 0x6A13L, wx, wz, 72.0, 2, 0.5);
                double qz = wz + 56.0 * Relief.fbmPublic(s ^ 0x6A12L, wx, wz, 175.0, 2, 0.5)
                    + 18.0 * Relief.fbmPublic(s ^ 0x6A14L, wx, wz, 72.0, 2, 0.5);
                double dx = qx - centerGx, dz = qz - centerGz;
                double uA = (dx * axisX + dz * axisZ) / halfLen;
                double uC = (-dx * axisZ + dz * axisX) / halfWid;
                double shapeN = Relief.fbmPublic(s ^ 0x6A17L, qx, qz, 132.0, 2, 0.5);
                double rWarped = Math.hypot(uA, uC) * (0.88 + 0.34 * shapeN);
                double rBox = Math.max(0.0, (rCenter - 275.0) / 145.0);
                double rForb = Math.max(0.0, (148.0 - forbDist[idx]) / 104.0);
                double rForeign = Math.max(0.0, (96.0 - foreignDist[idx]) / 68.0);
                double rEff = Math.max(rWarped, Math.max(rBox, Math.max(rForb, rForeign)));
                rWarpedArr[idx] = rEff;

                double wBlob = sstep01((0.92 - rEff) / 0.48);
                double wHill = 1.0 - sstep(host.marshWL() + 6.5, host.marshWL() + 14.0, hMacroArr[idx]);
                double wRiv = engulf ? 1.0 : (lateralThru ? sstep(78.0, 136.0, rEdge[idx]) : sstep(2.0, 14.0, rEdge[idx]));
                double rimRiv = engulf ? sstep(0.0, 2.5, rEdge[idx]) : (lateralThru ? sstep(4.0, 18.0, rEdge[idx]) : wRiv);
                double ridgeKeep = 1.0 - 0.50 * sstep(hRef + 2.5, hRef + 8.5, h0[idx]);
                double foreignKeep = sstep(14.0, 38.0, foreignDist[idx]);
                env[idx] = wBlob * boxFade * forbNear[idx] * wHill * wRiv * ridgeKeep * foreignKeep;

                double sloughN = Relief.fbmPublic(s ^ 0x6A15L, qx, qz, 92.0, 2, 0.5);
                double braid = 0.55 - Math.abs(Relief.fbmPublic(s ^ 0x6A16L, qx, qz, 118.0, 2, 0.5));
                rawTex[idx] = 1.30 * sloughN + 1.10 * braid;

                rimBand[idx] = sstep(0.86, 0.95, rEff) * (1.0 - sstep(1.22, 1.38, rEff))
                    * boxFade * forbNear[idx] * rimRiv * foreignKeep;

                double chanOpen = engulf ? sstep(4.0, 18.0, rEdge[idx]) : wRiv;
                double barN = 0.5 + 0.5 * Relief.fbmPublic(s ^ 0x6A21L, qx, qz, 84.0, 2, 0.5);
                double shelfEnv = sstep(0.06, 0.22, wBlob) * (1.0 - sstep(shelfEndLo, shelfEndHi, wBlob));
                double isletN = Relief.fbmPublic(s ^ 0x6A22L, qx, qz, 68.0, 2, 0.5);
                double sMask = shoalGain * Math.max(shelfEnv * sstep(0.40, 0.75, barN),
                    sstep(0.36, 0.70, isletN) * shelfEnv);
                shoalMask[idx] = sMask * boxFade * forbNear[idx] * chanOpen * foreignKeep;
                isletMask[idx] = sstep(isletLo, isletHi, isletN) * sstep(0.20, 0.46, rEff)
                    * sstep(0.22, 0.52, wBlob) * boxFade * forbNear[idx] * chanOpen * foreignKeep;
            }
        }

        boolean[] riverDrain = new boolean[GNN];
        boolean[] riverPortal = new boolean[GNN];

        double[] sag = new double[GNN];
        double[] hDep = new double[GNN];
        double[] spill = new double[GNN];
        boolean[] floodMask = new boolean[GNN];

        double effectiveWL;
        double minWL;
        if (straddle) {
            double[] spX0 = host.spineX();
            double[] spZ0 = host.spineZ();
            double midRivWL = (spX0 != null && spX0.length >= 13)
                ? MacroHydro.nearestWetRiverLevel(spX0[spX0.length / 2], spZ0[spZ0.length / 2], 8.0)
                : Double.NaN;
            double nomWL = Math.min(host.inLevel(), host.outLevel() + 0.05);
            effectiveWL = Math.max(SEA + 0.55, Double.isFinite(midRivWL) ? Math.min(nomWL, midRivWL) : nomWL);
            minWL = effectiveWL;
        } else if (termEngulf) {
            double wlCap = Double.isFinite(minNearRivWL) ? Math.min(minInLv, minNearRivWL) : minInLv;
            effectiveWL = Math.max(SEA + 0.55, Math.min(host.marshWL(), wlCap));
            minWL = Math.max(SEA + 0.55, Math.min(effectiveWL, Math.max(effectiveWL - 0.45, wlCap - 0.80)));
        } else if (terminal) {
            double wlCap = Double.isFinite(minNearRivWL) ? Math.min(minInLv, minNearRivWL) : minInLv;
            effectiveWL = Math.max(SEA + 0.55, Math.min(host.marshWL(), wlCap - 0.10));
            minWL = Math.max(SEA + 0.55, Math.min(effectiveWL, effectiveWL - 1.45));
        } else {
            effectiveWL = host.marshWL();
            minWL = Math.max(SEA + 0.55, Math.min(host.marshWL(), host.outLevel() + 0.05));
        }

        double[] boosts = {0.0, 1.8, 3.6, 5.4};
        int minTargetAcc = terminal
            ? Math.max(85, (int) Math.round(75 + 140 * mc.areaFrac() + 1.2 * rivW))
            : Math.max(150, (int) Math.round(130 + 170 * mc.areaFrac() + 1.4 * rivW));
        int minAcc = terminal ? 45 : 80;
        int chosenCount = 0;

        for (double boost : boosts) {
            buildDepSurface(h0, hMacroArr, rEdge, env, boxFadeArr, rawTex, shoalMask, isletMask, rimBand, forbidden, foreignDist, engulf, lateralThru, effectiveWL, hRef, mc.areaFrac(), boost, sag, hDep);
            classifyRiverBlocks(onRiver, onHostRiver, nearRivWL, rWarpedArr, engulf, effectiveWL, riverDrain, riverPortal);
            runPriorityFlood(hDep, h0, forbFloor, forbidden, riverDrain, riverPortal, effectiveWL, spill);

            int cnt = countEnclosed(hDep, spill, forbidden, riverDrain, riverPortal, effectiveWL);
            double builtWL = effectiveWL;
            if (cnt < minTargetAcc && minWL < effectiveWL - 0.05) {
                double tryWL = Math.max(minWL, effectiveWL - 0.75);
                buildDepSurface(h0, hMacroArr, rEdge, env, boxFadeArr, rawTex, shoalMask, isletMask, rimBand, forbidden, foreignDist, engulf, lateralThru, tryWL, hRef, mc.areaFrac(), boost, sag, hDep);
                classifyRiverBlocks(onRiver, onHostRiver, nearRivWL, rWarpedArr, engulf, tryWL, riverDrain, riverPortal);
                runPriorityFlood(hDep, h0, forbFloor, forbidden, riverDrain, riverPortal, tryWL, spill);
                builtWL = tryWL;
                int cntLow = countEnclosed(hDep, spill, forbidden, riverDrain, riverPortal, tryWL);
                if (cntLow > cnt) {
                    effectiveWL = tryWL;
                    cnt = cntLow;
                }
                if (cnt < minTargetAcc && minWL < effectiveWL - 0.05) {
                    buildDepSurface(h0, hMacroArr, rEdge, env, boxFadeArr, rawTex, shoalMask, isletMask, rimBand, forbidden, foreignDist, engulf, lateralThru, minWL, hRef, mc.areaFrac(), boost, sag, hDep);
                    classifyRiverBlocks(onRiver, onHostRiver, nearRivWL, rWarpedArr, engulf, minWL, riverDrain, riverPortal);
                    runPriorityFlood(hDep, h0, forbFloor, forbidden, riverDrain, riverPortal, minWL, spill);
                    builtWL = minWL;
                    int cntMin = countEnclosed(hDep, spill, forbidden, riverDrain, riverPortal, minWL);
                    if (cntMin > cnt) {
                        effectiveWL = minWL;
                        cnt = cntMin;
                    }
                }
                if (Math.abs(builtWL - effectiveWL) > 1e-6) {
                    buildDepSurface(h0, hMacroArr, rEdge, env, boxFadeArr, rawTex, shoalMask, isletMask, rimBand, forbidden, foreignDist, engulf, lateralThru, effectiveWL, hRef, mc.areaFrac(), boost, sag, hDep);
                    classifyRiverBlocks(onRiver, onHostRiver, nearRivWL, rWarpedArr, engulf, effectiveWL, riverDrain, riverPortal);
                    runPriorityFlood(hDep, h0, forbFloor, forbidden, riverDrain, riverPortal, effectiveWL, spill);
                }
            }
            if (cnt >= minTargetAcc) {
                chosenCount = cnt;
                break;
            }
            if (boost == boosts[boosts.length - 1]) {
                chosenCount = cnt;
            }
        }
        if (chosenCount < minAcc) return null;

        for (int idx = 0; idx < GNN; idx++) {
            floodMask[idx] = !forbidden[idx] && !riverDrain[idx] && !riverPortal[idx]
                && hDep[idx] < effectiveWL - 0.05
                && spill[idx] >= effectiveWL + SPILL_MARGIN;
        }

        int[] compId = new int[GNN];
        Arrays.fill(compId, -1);
        int[] compSize = new int[512];
        double[] compBestDist2 = new double[512];
        int numComp = 0;
        int[] queue = new int[GNN];

        for (int idx = 0; idx < GNN; idx++) {
            if (!floodMask[idx] || compId[idx] >= 0) continue;
            if (numComp >= 512) break;
            int qHead = 0, qTail = 0;
            queue[qTail++] = idx;
            compId[idx] = numComp;
            int sz = 0;
            double bestD2 = Double.POSITIVE_INFINITY;
            while (qHead < qTail) {
                int u = queue[qHead++];
                sz++;
                int ui = u % GN, uj = u / GN;
                double wx = originX + ui * STEP, wz = originZ + uj * STEP;
                double d2 = (wx - centerGx) * (wx - centerGx) + (wz - centerGz) * (wz - centerGz);
                if (d2 < bestD2) bestD2 = d2;
                for (int k = 0; k < 8; k++) {
                    int vi = ui + NB8_DX[k], vj = uj + NB8_DZ[k];
                    if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                    int v = vj * GN + vi;
                    if (floodMask[v] && compId[v] < 0) {
                        compId[v] = numComp;
                        queue[qTail++] = v;
                    }
                }
            }
            compSize[numComp] = sz;
            compBestDist2[numComp] = bestD2;
            numComp++;
        }
        if (numComp == 0) return null;

        int primaryComp = -1;
        double primaryScore = Double.NEGATIVE_INFINITY;
        for (int c = 0; c < numComp; c++) {
            if (compSize[c] < 6) continue;
            double sc = compSize[c] - 0.002 * compBestDist2[c];
            if (sc > primaryScore) {
                primaryScore = sc;
                primaryComp = c;
            }
        }
        if (primaryComp < 0) return null;

        boolean[] accepted = new boolean[GNN];
        double[] distToPrimary = new double[GNN];
        for (int idx = 0; idx < GNN; idx++) {
            if (compId[idx] == primaryComp) {
                accepted[idx] = true;
                distToPrimary[idx] = 0.0;
            } else {
                distToPrimary[idx] = 1e9;
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int j = 0; j < GN; j++) {
                for (int i = 0; i < GN; i++) {
                    int u = j * GN + i;
                    if (distToPrimary[u] == 0.0) continue;
                    double best = distToPrimary[u];
                    for (int k = 0; k < 8; k++) {
                        int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                        if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                        double nd = distToPrimary[vj * GN + vi] + NB8_DIST[k];
                        if (nd < best) best = nd;
                    }
                    distToPrimary[u] = best;
                }
            }
            for (int j = GN - 1; j >= 0; j--) {
                for (int i = GN - 1; i >= 0; i--) {
                    int u = j * GN + i;
                    if (distToPrimary[u] == 0.0) continue;
                    double best = distToPrimary[u];
                    for (int k = 0; k < 8; k++) {
                        int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                        if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                        double nd = distToPrimary[vj * GN + vi] + NB8_DIST[k];
                        if (nd < best) best = nd;
                    }
                    distToPrimary[u] = best;
                }
            }
        }

        List<ChannelArc> chanList = new ArrayList<>(6);
        int satKept = 0;
        for (int c = 0; c < numComp && satKept < 2; c++) {
            if (c == primaryComp || compSize[c] < 5) continue;
            int satNode = -1;
            double minD = Double.POSITIVE_INFINITY;
            for (int idx = 0; idx < GNN; idx++) {
                if (compId[idx] == c && distToPrimary[idx] < minD) {
                    minD = distToPrimary[idx];
                    satNode = idx;
                }
            }
            if (satNode >= 0 && minD <= 112.0) {
                ChannelArc satChan = buildSaddleChannel(st.seed, satNode, primaryComp, compId, hDep,
                    forbidden, onRiver, originX, originZ, effectiveWL, 5.5 + 2.2 * mc.areaFrac(), 1.9);
                if (satChan != null && validChannelArc(satChan, 6.5, null, null, null, chanList, false, false)) {
                    chanList.add(satChan);
                    for (int idx = 0; idx < GNN; idx++) {
                        if (compId[idx] == c) accepted[idx] = true;
                    }
                    satKept++;
                }
            }
        }

        // Cross-river width quality gate: reject narrow parallel strips
        final int nBins = 45;
        final double binShift = nBins * 0.5;
        double[] binMinV = new double[nBins];
        double[] binMaxV = new double[nBins];
        int[] binCnt = new int[nBins];
        Arrays.fill(binMinV, Double.POSITIVE_INFINITY);
        Arrays.fill(binMaxV, Double.NEGATIVE_INFINITY);
        for (int idx = 0; idx < GNN; idx++) {
            if (!accepted[idx]) continue;
            double wx = originX + (idx % GN) * STEP;
            double wz = originZ + (idx / GN) * STEP;
            double dx = wx - centerGx, dz = wz - centerGz;
            double u = dx * axisX + dz * axisZ;
            double v = -dx * axisZ + dz * axisX;
            int b = Math.max(0, Math.min(nBins - 1, (int) Math.floor(u / 28.0 + binShift)));
            if (v < binMinV[b]) binMinV[b] = v;
            if (v > binMaxV[b]) binMaxV[b] = v;
            binCnt[b]++;
        }
        double sumW2 = 0.0, sumWAll = 0.0, maxCrossW = 0.0;
        int nB2 = 0, nBAll = 0;
        for (int b = 0; b < nBins; b++) {
            if (binCnt[b] <= 0) continue;
            double sw = (binMaxV[b] - binMinV[b]) + STEP;
            if (sw > maxCrossW) maxCrossW = sw;
            sumWAll += sw;
            nBAll++;
            if (binCnt[b] >= 2) {
                sumW2 += sw;
                nB2++;
            }
        }
        double meanCrossW = nB2 > 0 ? (sumW2 / nB2) : (nBAll > 0 ? (sumWAll / nBAll) : 0.0);
        if (terminal) {
            if (meanCrossW < Math.max(72.0, rivW * 3.0) || maxCrossW < Math.max(105.0, rivW * 4.0)) {
                return null;
            }
        } else {
            if (meanCrossW < Math.max(95.0, rivW * 3.0) || maxCrossW < Math.max(135.0, rivW * 3.8)) {
                return null;
            }
        }

        // Chamfer distance from accepted wet boundary (sub-grid contour offset)
        double[] distToWet = computeContourSignedDistance(accepted, hDep, effectiveWL);

        // Trim unused sag outside accepted flooded zone (keep natural riverbank levee intact along marsh shore)
        for (int idx = 0; idx < GNN; idx++) {
            if (!accepted[idx]) {
                if (sag[idx] > 0.0) {
                    sag[idx] *= 1.0 - sstep(2.0, 14.0, distToWet[idx]);
                } else if (sag[idx] < 0.0) {
                    sag[idx] *= 1.0 - sstep(24.0, 64.0, distToWet[idx]);
                }
                hDep[idx] = h0[idx] - sag[idx];
            }
        }
        double[] sagSm = sag.clone();
        for (int j = 0; j < GN; j++) {
            for (int i = 0; i < GN; i++) {
                int idx = j * GN + i;
                if (accepted[idx] || forbidden[idx]) continue;
                double sum = 0.0;
                int cnt = 0;
                for (int k = 0; k < 8; k++) {
                    int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                    if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                    int nb = vj * GN + vi;
                    if (forbidden[nb]) continue;
                    sum += sag[nb];
                    cnt++;
                }
                if (cnt > 0) {
                    double blended = 0.50 * sag[idx] + 0.50 * (sum / cnt);
                    if (h0[idx] - sag[idx] >= effectiveWL - 0.05 && blended > 0.0
                            && h0[idx] - blended < effectiveWL + 0.05) {
                        blended = Math.max(0.0, h0[idx] - (effectiveWL + 0.05));
                    }
                    sagSm[idx] = blended;
                }
            }
        }
        for (int idx = 0; idx < GNN; idx++) {
            if (!accepted[idx] && !forbidden[idx]) {
                sag[idx] = sagSm[idx];
                hDep[idx] = h0[idx] - sag[idx];
            }
        }

        // Build meandering river-to-marsh inlet & outlet channels with acute downstream angles (or validate straddling river engulfment)
        double angleScore = 1.0;
        if (straddle) {
            int rivInAcc = 0;
            for (int idx = 0; idx < GNN; idx++) {
                if (accepted[idx] && foreignRiver[idx]) return null;
                if (accepted[idx] && onRiver[idx] && onHostRiver[idx]) rivInAcc++;
            }
            if (rivInAcc < 4 || spX == null || spX.length < 13) return null;
            double dInBest = Double.POSITIVE_INFINITY;
            for (int k = 2; k <= 4; k++) {
                int hit = nearestAccepted(accepted, originX, originZ, spX[k], spZ[k]);
                if (hit >= 0) {
                    double d = Math.hypot(originX + (hit % GN) * STEP - spX[k], originZ + (hit / GN) * STEP - spZ[k]);
                    if (d < dInBest) dInBest = d;
                }
            }
            double dOutBest = Double.POSITIVE_INFINITY;
            for (int k = 8; k <= 10; k++) {
                int hit = nearestAccepted(accepted, originX, originZ, spX[k], spZ[k]);
                if (hit >= 0) {
                    double d = Math.hypot(originX + (hit % GN) * STEP - spX[k], originZ + (hit / GN) * STEP - spZ[k]);
                    if (d < dOutBest) dOutBest = d;
                }
            }
            if (dInBest > 95.0 || dOutBest > 95.0) return null;
        } else if (!terminal && spX != null && spX.length >= 13) {
            int inMaxK = Math.min(5, spX.length - 4);
            List<double[]> inCands = new ArrayList<>(5);
            for (int k = 1; k <= inMaxK; k++) {
                double rtx = spX[k + 1] - spX[k - 1], rtz = spZ[k + 1] - spZ[k - 1];
                double rtl = Math.hypot(rtx, rtz);
                double utx = rtl > 1e-6 ? rtx / rtl : axisX;
                double utz = rtl > 1e-6 ? rtz / rtl : axisZ;
                double[] pk = pickAcuteAnchorForK(accepted, originX, originZ, spX[k], spZ[k], utx, utz, true, 0.50, 420.0, -1);
                if (pk != null) {
                    inCands.add(new double[] {k, pk[0], pk[1], pk[2], pk[3], utx, utz});
                }
            }
            if (inCands.isEmpty()) return null;
            inCands.sort((a, b) -> Double.compare(a[4], b[4]));

            int bestInK = -1, deepIn1 = -1;
            double cosIn = 0.0, cosOut = 0.0;
            ChannelArc in1Built = null;
            ChannelArc out1Built = null;
            double outMult = (mc.mode() == MacroHydro.MARSH_THROUGHPUT) ? 0.74 : 0.48;
            int outMaxK = Math.min(11, spX.length - 2);
            int baseChanSize = chanList.size();
            for (double[] cand : inCands) {
                int k = (int) cand[0];
                int hitIn1 = (int) cand[1];
                double utx = cand[5], utz = cand[6];
                int deep = deepenIntoAccepted(accepted, distToWet, hitIn1);
                double hwIn1 = Math.max(4.5, Math.min(10.5, spHW[k] * 0.56));
                ChannelArc in1 = buildRiverToMarshChannelToNode(st.seed, spX[k], spZ[k], utx, utz,
                    spLv[k], effectiveWL, hwIn1, true, originX, originZ, deep);
                boolean okIn1 = validChannelArc(in1, 6.5, spX, spZ, spHW, chanList, true, false);
                if (!okIn1) {
                    double lxIn1 = originX + (deep % GN) * STEP, lzIn1 = originZ + (deep / GN) * STEP;
                    in1 = buildTerrainFollowingChannel(originX, originZ, h0, forbidden, onRiver, foreignRiver, deep,
                        spX[k], spZ[k], lxIn1, lzIn1, utx, utz, true, true,
                        spLv[k], effectiveWL, hwIn1, hwIn1 * 1.25, 2.2, 7.5, chanList);
                    okIn1 = validChannelArc(in1, 7.5, spX, spZ, spHW, chanList, true, false);
                }
                if (!okIn1) continue;

                chanList.add(in1);
                int outMinK = Math.max(6, k + 2);
                List<double[]> outCands = new ArrayList<>(6);
                for (int ok = outMinK; ok <= outMaxK; ok++) {
                    double rtx = spX[ok + 1] - spX[ok - 1], rtz = spZ[ok + 1] - spZ[ok - 1];
                    double rtl = Math.hypot(rtx, rtz);
                    double outUtx = rtl > 1e-6 ? rtx / rtl : axisX;
                    double outUtz = rtl > 1e-6 ? rtz / rtl : axisZ;
                    double[] pk = pickAcuteAnchorForK(accepted, originX, originZ, spX[ok], spZ[ok], outUtx, outUtz, false, 0.50, 420.0, deep);
                    if (pk != null) {
                        outCands.add(new double[] {ok, pk[0], pk[1], pk[2], pk[3], outUtx, outUtz});
                    }
                }
                outCands.sort((a, b) -> Double.compare(a[4], b[4]));

                ChannelArc outCandBuilt = null;
                double candCosOut = 0.0;
                for (double[] oc : outCands) {
                    int ok = (int) oc[0];
                    int hitOut1 = (int) oc[1];
                    double outUtx = oc[5], outUtz = oc[6];
                    int deepOut1 = deepenIntoAccepted(accepted, distToWet, hitOut1);
                    double hwOut1 = Math.max(5.5, Math.min(13.5, spHW[ok] * outMult));
                    ChannelArc out1 = buildRiverToMarshChannelToNode(st.seed, spX[ok], spZ[ok], outUtx, outUtz,
                        effectiveWL, spLv[ok], hwOut1, false, originX, originZ, deepOut1);
                    boolean okOut1 = validChannelArc(out1, 6.5, spX, spZ, spHW, chanList, false, true);
                    if (!okOut1) {
                        double lxOut1 = originX + (deepOut1 % GN) * STEP, lzOut1 = originZ + (deepOut1 / GN) * STEP;
                        out1 = buildTerrainFollowingChannel(originX, originZ, h0, forbidden, onRiver, foreignRiver, deepOut1,
                            spX[ok], spZ[ok], lxOut1, lzOut1, outUtx, outUtz, true, false,
                            effectiveWL, spLv[ok], hwOut1 * 1.15, hwOut1, 2.4, 7.5, chanList);
                        okOut1 = validChannelArc(out1, 7.5, spX, spZ, spHW, chanList, false, true);
                    }
                    if (okOut1) {
                        candCosOut = oc[3];
                        outCandBuilt = out1;
                        break;
                    }
                }
                if (outCandBuilt == null) {
                    while (chanList.size() > baseChanSize) {
                        chanList.remove(chanList.size() - 1);
                    }
                    continue;
                }

                bestInK = k;
                deepIn1 = deep;
                cosIn = cand[3];
                in1Built = in1;
                cosOut = candCosOut;
                out1Built = outCandBuilt;
                chanList.add(out1Built);
                break;
            }
            if (in1Built == null || out1Built == null) return null;

            if (mc.qIn() >= 22.0) {
                List<double[]> in2Cands = new ArrayList<>(4);
                for (int k = 1; k <= inMaxK; k++) {
                    if (Math.hypot(spX[k] - spX[bestInK], spZ[k] - spZ[bestInK]) < 45.0) continue;
                    double rtx = spX[k + 1] - spX[k - 1], rtz = spZ[k + 1] - spZ[k - 1];
                    double rtl = Math.hypot(rtx, rtz);
                    double utx = rtl > 1e-6 ? rtx / rtl : axisX;
                    double utz = rtl > 1e-6 ? rtz / rtl : axisZ;
                    double[] pk = pickAcuteAnchorForK(accepted, originX, originZ, spX[k], spZ[k], utx, utz, true, 0.50, 340.0, deepIn1);
                    if (pk != null) {
                        in2Cands.add(new double[] {k, pk[0], pk[1], pk[2], pk[3], utx, utz});
                    }
                }
                in2Cands.sort((a, b) -> Double.compare(a[4], b[4]));
                for (double[] cand : in2Cands) {
                    int k = (int) cand[0];
                    int hitIn2 = (int) cand[1];
                    double utx = cand[5], utz = cand[6];
                    int deepIn2 = deepenIntoAccepted(accepted, distToWet, hitIn2);
                    if (Math.hypot((deepIn2 % GN - deepIn1 % GN) * STEP, (deepIn2 / GN - deepIn1 / GN) * STEP) < 55.0) continue;
                    double hwIn2 = Math.max(3.6, Math.min(8.5, spHW[k] * 0.44));
                    ChannelArc in2 = buildRiverToMarshChannelToNode(st.seed, spX[k], spZ[k], utx, utz,
                        spLv[k], effectiveWL, hwIn2, true, originX, originZ, deepIn2);
                    boolean okIn2 = validChannelArc(in2, 6.5, spX, spZ, spHW, chanList, true, false);
                    if (!okIn2) {
                        double lxIn2 = originX + (deepIn2 % GN) * STEP, lzIn2 = originZ + (deepIn2 / GN) * STEP;
                        in2 = buildTerrainFollowingChannel(originX, originZ, h0, forbidden, onRiver, foreignRiver, deepIn2,
                            spX[k], spZ[k], lxIn2, lzIn2, utx, utz, true, true,
                            spLv[k], effectiveWL, hwIn2, hwIn2 * 1.25, 2.2, 7.5, chanList);
                        okIn2 = validChannelArc(in2, 7.5, spX, spZ, spHW, chanList, true, false);
                    }
                    if (okIn2) {
                        chanList.add(in2);
                        break;
                    }
                }
            }
            angleScore = 0.55 + 0.45 * Math.min(cosIn, cosOut);
        } else {
            MacroHydro.TermInflow[] ins = (termIns != null && termIns.length > 0)
                ? termIns
                : new MacroHydro.TermInflow[]{new MacroHydro.TermInflow(
                    host.termInX(), host.termInZ(), host.termInTx(), host.termInTz(),
                    host.termInHW(), host.termInLv(), mc.qIn())};
            for (int k = 0; k < ins.length; k++) {
                MacroHydro.TermInflow inf = ins[k];
                double tl = Math.hypot(inf.tx(), inf.tz());
                double utx, utz;
                if (tl > 1e-6) {
                    utx = inf.tx() / tl;
                    utz = inf.tz() / tl;
                } else {
                    double dcx = centerGx - inf.x(), dcz = centerGz - inf.z();
                    double dcl = Math.hypot(dcx, dcz);
                    utx = dcl > 1e-6 ? dcx / dcl : axisX;
                    utz = dcl > 1e-6 ? dcz / dcl : axisZ;
                }
                double maxDist = (k == 0) ? 260.0 : 340.0;
                int nearIdx = nearestAccepted(accepted, originX, originZ, inf.x(), inf.z());
                double dNear = nearIdx >= 0
                    ? Math.hypot(originX + (nearIdx % GN) * STEP - inf.x(), originZ + (nearIdx / GN) * STEP - inf.z())
                    : Double.POSITIVE_INFINITY;
                if (termEngulf && dNear <= 20.0) continue;

                double[] pk = pickAcuteAnchorForK(accepted, originX, originZ, inf.x(), inf.z(), utx, utz, true, 0.35, maxDist, -1);
                if (pk == null) return null;
                int entryIdx = (int) pk[0];
                double cosTerm = pk[2];

                int deepEntry = deepenIntoAccepted(accepted, distToWet, entryIdx);
                double lx = originX + (deepEntry % GN) * STEP;
                double lz = originZ + (deepEntry / GN) * STEP;
                double distIn = Math.hypot(lx - inf.x(), lz - inf.z());
                if (distIn <= 4.0) continue;

                double s1 = Math.min(48.0, 0.38 * distIn);
                double p1x = inf.x() + utx * s1, p1z = inf.z() + utz * s1;
                double p2x = lx - 0.30 * (lx - inf.x()), p2z = lz - 0.30 * (lz - inf.z());
                double hm0 = MacroHydro.finalHeight(inf.x(), inf.z());
                double hPre0 = MacroErosion.preTalusForMarsh(inf.x(), inf.z(), hm0);
                double directLv = MacroHydro.waterLevelForBed(inf.x(), inf.z(), hPre0);
                double lvStart;
                if (Double.isFinite(directLv)) {
                    lvStart = Math.max(effectiveWL, Math.min(inf.lv(), directLv));
                } else {
                    double nearLv = MacroHydro.nearestWetRiverLevel(inf.x(), inf.z(), 8.0);
                    double rawLv = Double.isFinite(nearLv) ? Math.min(inf.lv(), nearLv) : inf.lv();
                    lvStart = Math.max(effectiveWL, Math.min(rawLv, hPre0 - 0.45));
                }
                double hwStart = Math.max(3.5, Math.min(16.0, inf.hw()));
                double hwEnd = Math.max(hwStart * 1.35, 11.0);
                double dep = Math.max(2.2, 2.0 + 1.5 * mc.areaFrac());
                double maxCut = (k == 0) ? 6.5 : 10.5;
                long chanSeed = st.seed ^ ((long) (k + 1) * 0x9E3779B97F4A7C15L);
                ChannelArc tIn = buildArcCubic(chanSeed, inf.x(), inf.z(), p1x, p1z, p2x, p2z, lx, lz,
                    lvStart, effectiveWL, hwStart, hwEnd, dep, dep);
                fitDescendingInflowLevels(tIn, lvStart, effectiveWL);
                if (!validChannelArc(tIn, maxCut, null, null, null, chanList, true, false)) {
                    tIn = buildTerrainFollowingChannel(originX, originZ, h0, forbidden, onRiver, foreignRiver, deepEntry,
                        inf.x(), inf.z(), lx, lz, utx, utz, false, true,
                        lvStart, effectiveWL, hwStart, hwEnd, dep, maxCut, chanList);
                    fitDescendingInflowLevels(tIn, lvStart, effectiveWL);
                    if (!validChannelArc(tIn, maxCut, null, null, null, chanList, true, false)) return null;
                }
                chanList.add(tIn);
                angleScore = Math.min(angleScore, 0.55 + 0.45 * Math.max(0.35, cosTerm));
            }
        }
        gradeChannelsToBasinShore(chanList, distToWet, originX, originZ, effectiveWL);

        // allowDomain: 1.0 across flooded body & adjacent rising shoreline (<=8m), fading 1->0 over 8..20m
        float[] sagF = new float[GNN];
        float[] domF = new float[GNN];
        float[] distF = new float[GNN];
        float[] hDepF = new float[GNN];

        double sumX = 0.0, sumZ = 0.0;
        double minWx = Double.POSITIVE_INFINITY, maxWx = Double.NEGATIVE_INFINITY;
        double minWz = Double.POSITIVE_INFINITY, maxWz = Double.NEGATIVE_INFINITY;
        int accCnt = 0;
        for (int j = 0; j < GN; j++) {
            double wz = originZ + j * STEP;
            for (int i = 0; i < GN; i++) {
                int idx = j * GN + i;
                double wx = originX + i * STEP;
                sagF[idx] = (float) sag[idx];
                hDepF[idx] = (float) hDep[idx];
                distF[idx] = (float) distToWet[idx];

                double dW = distToWet[idx];
                double dom;
                if (accepted[idx]) {
                    dom = 1.0;
                    sumX += wx;
                    sumZ += wz;
                    accCnt++;
                    if (wx < minWx) minWx = wx;
                    if (wx > maxWx) maxWx = wx;
                    if (wz < minWz) minWz = wz;
                    if (wz > maxWz) maxWz = wz;
                } else if (!forbidden[idx] && !riverDrain[idx] && !riverPortal[idx] && dW <= 24.0
                        && hDep[idx] >= effectiveWL - 0.05
                        && spill[idx] >= effectiveWL + SPILL_MARGIN) {
                    boolean safeRim = true;
                    for (int k = 0; k < 8; k++) {
                        int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                        if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) {
                            safeRim = false;
                            break;
                        }
                        int nb = vj * GN + vi;
                        if (forbidden[nb] || riverDrain[nb] || riverPortal[nb]
                                || spill[nb] < effectiveWL + SPILL_MARGIN
                                || (!accepted[nb] && hDep[nb] < effectiveWL - 0.05)) {
                            safeRim = false;
                            break;
                        }
                    }
                    dom = safeRim ? (1.0 - sstep(10.0, 24.0, dW)) : 0.0;
                } else {
                    dom = 0.0;
                }
                domF[idx] = (float) dom;
            }
        }
        if (accCnt < minAcc) return null;

        double wetArea = accCnt * STEP * STEP;
        double floodCx = sumX / accCnt;
        double floodCz = sumZ / accCnt;
        double halfX = Math.max(28.0, 0.5 * (maxWx - minWx) + 14.0);
        double halfZ = Math.max(28.0, 0.5 * (maxWz - minWz) + 14.0);

        return new Basin(
            mc.mode(), engulf, originX, originZ, floodCx, floodCz, halfX, halfZ,
            effectiveWL, mc.qIn(), mc.qOut(), mc.eMarsh(), mc.areaFrac(),
            wetArea, meanCrossW, angleScore,
            sagF, domF, distF, hDepF, chanList.toArray(new ChannelArc[0])
        );
    }

    private static double[] computeForbiddenDistance(boolean[] forbidden) {
        double[] d = new double[GNN];
        for (int idx = 0; idx < GNN; idx++) {
            d[idx] = forbidden[idx] ? 0.0 : 1e6;
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int j = 0; j < GN; j++) {
                for (int i = 0; i < GN; i++) {
                    int u = j * GN + i;
                    if (d[u] == 0.0) continue;
                    double best = d[u];
                    for (int k = 0; k < 8; k++) {
                        int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                        if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                        double nd = d[vj * GN + vi] + NB8_DIST[k];
                        if (nd < best) best = nd;
                    }
                    d[u] = best;
                }
            }
            for (int j = GN - 1; j >= 0; j--) {
                for (int i = GN - 1; i >= 0; i--) {
                    int u = j * GN + i;
                    if (d[u] == 0.0) continue;
                    double best = d[u];
                    for (int k = 0; k < 8; k++) {
                        int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                        if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                        double nd = d[vj * GN + vi] + NB8_DIST[k];
                        if (nd < best) best = nd;
                    }
                    d[u] = best;
                }
            }
        }
        return d;
    }

    /** Expands seeded host-river pixels across the 73x73 grid via 8-connected BFS and marks remaining river pixels as foreign. */
    private static boolean expandHostRiverAndMarkForeign(double[] rEdge, double[] nearRivWL,
                                                         boolean[] onHostRiver, boolean[] foreignRiver,
                                                         boolean checkWL, double wlLo, double wlHi) {
        int[] hostQ = new int[GNN];
        int hqHead = 0, hqTail = 0;
        for (int idx = 0; idx < GNN; idx++) {
            if (onHostRiver[idx]) hostQ[hqTail++] = idx;
        }
        while (hqHead < hqTail) {
            int u = hostQ[hqHead++];
            int ui = u % GN, uj = u / GN;
            for (int k = 0; k < 8; k++) {
                int vi = ui + NB8_DX[k], vj = uj + NB8_DZ[k];
                if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                int v = vj * GN + vi;
                if (!onHostRiver[v] && rEdge[v] <= 7.5) {
                    if (checkWL) {
                        double nwl = nearRivWL[v];
                        if (Double.isFinite(nwl) && (nwl < wlLo || nwl > wlHi)) continue;
                    }
                    onHostRiver[v] = true;
                    hostQ[hqTail++] = v;
                }
            }
        }
        boolean anyForeign = false;
        for (int idx = 0; idx < GNN; idx++) {
            boolean isForeign = (rEdge[idx] <= 6.0) && !onHostRiver[idx];
            foreignRiver[idx] = isForeign;
            if (isForeign) anyForeign = true;
        }
        return anyForeign;
    }

    private static void classifyRiverBlocks(boolean[] onRiver, boolean[] onHostRiver, double[] nearRivWL, double[] rEffArr,
                                            boolean engulf, double wl,
                                            boolean[] riverDrainOut, boolean[] riverPortalOut) {
        for (int idx = 0; idx < GNN; idx++) {
            if (!onRiver[idx]) {
                riverDrainOut[idx] = false;
                riverPortalOut[idx] = false;
            } else if (engulf && onHostRiver[idx]) {
                boolean inPortal = rEffArr[idx] >= 0.88;
                double lo = inPortal ? Math.max(SEA + 0.15, wl - 0.85) : Math.max(SEA + 0.25, wl - 0.35);
                double hi = inPortal ? (wl + 1.65) : (wl + 1.05);
                if (nearRivWL[idx] >= lo && nearRivWL[idx] <= hi) {
                    riverDrainOut[idx] = false;
                    riverPortalOut[idx] = inPortal;
                } else {
                    riverDrainOut[idx] = true;
                    riverPortalOut[idx] = false;
                }
            } else {
                riverDrainOut[idx] = true;
                riverPortalOut[idx] = false;
            }
        }
    }

    private static void buildDepSurface(double[] h0, double[] hMacro, double[] rEdge, double[] env, double[] boxFade,
                                        double[] rawTex, double[] shoalMask, double[] isletMask, double[] rimBand,
                                        boolean[] forbidden, double[] foreignDist,
                                        boolean engulf, boolean lateralThru, double wl, double hRef, double areaFrac, double extraBoost,
                                        double[] sagOut, double[] hDepOut) {
        double baseSag = Math.max(2.8, Math.min(7.8, (hRef - wl) + 2.8 + 1.6 * areaFrac)) + extraBoost;
        double bedMin = Math.max(SEA - 3.2, wl - 4.4);
        double wTop = Math.ceil(wl) - 1.0;
        double shoalFloor = Math.min(wTop - 0.18, Math.max(wTop - 0.55, wl - 1.05));
        for (int idx = 0; idx < GNN; idx++) {
            if (forbidden[idx]) {
                sagOut[idx] = 0.0;
                hDepOut[idx] = h0[idx];
                continue;
            }
            double e = env[idx];
            double sag = 0.0;
            if (e > 1e-5) {
                double raw = e * Math.max(0.0, baseSag + rawTex[idx]);
                double maxAllowed = Math.max(0.0, h0[idx] - bedMin);
                sag = Math.min(raw, maxAllowed);
            }
            double target = h0[idx] - sag;
            double sm = shoalMask[idx];
            if (sm > 1e-4 && target < shoalFloor && h0[idx] > shoalFloor) {
                target = target + (shoalFloor - target) * (0.88 * sm);
            }
            double im = isletMask[idx];
            if (im > 1e-4 && h0[idx] > wTop + 0.25) {
                double isletTop = Math.min(h0[idx], wTop + 0.45 + 0.75 * im);
                if (isletTop > target) {
                    target = target + (isletTop - target) * im;
                }
            }
            double rb = rimBand[idx];
            if (rb > 1e-4 && hMacro[idx] >= SEA - 0.45 && h0[idx] >= wl - 2.6) {
                double rimTarget = wl + 1.05 + 0.25 * (0.5 + 0.5 * rawTex[idx]);
                if (target < rimTarget) {
                    target = target + (rimTarget - target) * rb;
                }
            }
            // Natural floodplain riverbank terrace/levee for non-engulfing basins (wide terrace for lateral throughput marshes, skipped when engulfing or near foreign rivers)
            double foreignClear = sstep(12.0, 32.0, foreignDist[idx]);
            if (lateralThru && rEdge[idx] >= 2.0 && rEdge[idx] <= 104.0 && foreignClear > 1e-4) {
                double sillTarget = wl + 1.25;
                if (target < sillTarget && hMacro[idx] >= wl - 3.5) {
                    double wSill = sstep(2.0, 12.0, rEdge[idx]) * (1.0 - sstep(76.0, 104.0, rEdge[idx])) * foreignClear;
                    target = target + (sillTarget - target) * wSill;
                }
            } else if (!engulf && !lateralThru && rEdge[idx] >= 2.0 && rEdge[idx] <= 34.0 && foreignClear > 1e-4) {
                double sillTarget = wl + 1.25;
                if (target < sillTarget && hMacro[idx] >= wl - 3.5) {
                    double wSill = sstep(2.0, 6.0, rEdge[idx]) * (1.0 - sstep(26.0, 34.0, rEdge[idx])) * foreignClear;
                    target = target + (sillTarget - target) * wSill;
                }
            }
            sagOut[idx] = h0[idx] - target;
            hDepOut[idx] = target;
        }
    }

    /** Barnes Priority-Flood on fixed 73x73 array using primitive binary min-heap (deterministic tie-break on idx). */
    private static void runPriorityFlood(double[] hDep, double[] h0, double[] forbFloor,
                                         boolean[] forbidden, boolean[] riverDrain, boolean[] riverPortal,
                                         double wl, double[] spillOut) {
        Arrays.fill(spillOut, Double.POSITIVE_INFINITY);
        boolean[] closed = new boolean[GNN];
        double[] heapV = new double[GNN * 2];
        int[] heapI = new int[GNN * 2];
        int[] heapLen = {0};

        for (int j = 0; j < GN; j++) {
            for (int i = 0; i < GN; i++) {
                int idx = j * GN + i;
                boolean border = (i == 0 || i == GN - 1 || j == 0 || j == GN - 1);
                if (forbidden[idx]) {
                    double v = forbFloor[idx];
                    spillOut[idx] = v;
                    closed[idx] = true;
                    heapPush(heapV, heapI, heapLen, v, idx);
                } else if (riverPortal[idx]) {
                    spillOut[idx] = wl + SPILL_MARGIN + 0.5;
                    closed[idx] = true;
                } else if (riverDrain[idx] || border) {
                    double v = border ? Math.max(h0[idx], hDep[idx]) : Math.min(hDep[idx], wl - 0.1);
                    spillOut[idx] = v;
                    closed[idx] = true;
                    heapPush(heapV, heapI, heapLen, v, idx);
                }
            }
        }

        while (heapLen[0] > 0) {
            int topIdx = heapI[0];
            double topSpill = heapV[0];
            heapPop(heapV, heapI, heapLen);
            int ui = topIdx % GN, uj = topIdx / GN;
            for (int k = 0; k < 8; k++) {
                int vi = ui + NB8_DX[k], vj = uj + NB8_DZ[k];
                if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                int v = vj * GN + vi;
                if (closed[v]) continue;
                double cand = Math.max(topSpill, hDep[v]);
                spillOut[v] = cand;
                closed[v] = true;
                heapPush(heapV, heapI, heapLen, cand, v);
            }
        }
    }

    private static int countEnclosed(double[] hDep, double[] spill, boolean[] forbidden,
                                     boolean[] riverDrain, boolean[] riverPortal, double wl) {
        int c = 0;
        for (int idx = 0; idx < GNN; idx++) {
            if (!forbidden[idx] && !riverDrain[idx] && !riverPortal[idx]
                    && hDep[idx] < wl - 0.05
                    && spill[idx] >= wl + SPILL_MARGIN) {
                c++;
            }
        }
        return c;
    }

    private static void heapPush(double[] hv, int[] hi, int[] len, double v, int idx) {
        int k = len[0]++;
        while (k > 0) {
            int p = (k - 1) >>> 1;
            if (hv[p] < v || (hv[p] == v && hi[p] < idx)) break;
            hv[k] = hv[p];
            hi[k] = hi[p];
            k = p;
        }
        hv[k] = v;
        hi[k] = idx;
    }

    private static void heapPop(double[] hv, int[] hi, int[] len) {
        int n = --len[0];
        if (n <= 0) return;
        double lv = hv[n];
        int li = hi[n];
        int k = 0, half = n >>> 1;
        while (k < half) {
            int c = (k << 1) + 1;
            int r = c + 1;
            if (r < n && (hv[r] < hv[c] || (hv[r] == hv[c] && hi[r] < hi[c]))) c = r;
            if (lv < hv[c] || (lv == hv[c] && li < hi[c])) break;
            hv[k] = hv[c];
            hi[k] = hi[c];
            k = c;
        }
        hv[k] = lv;
        hi[k] = li;
    }

    private static ChannelArc buildSaddleChannel(long seed, int satStart, int primaryComp, int[] compId,
                                                 double[] hDep, boolean[] forbidden, boolean[] onRiver,
                                                 double originX, double originZ,
                                                 double effectiveWL, double hw, double depth) {
        double[] cost = new double[GNN];
        int[] parent = new int[GNN];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        Arrays.fill(parent, -1);
        double[] heapV = new double[GNN * 4];
        int[] heapI = new int[GNN * 4];
        int[] heapLen = {0};

        cost[satStart] = 0.0;
        heapPush(heapV, heapI, heapLen, 0.0, satStart);
        int goal = -1;

        while (heapLen[0] > 0) {
            int u = heapI[0];
            double cu = heapV[0];
            heapPop(heapV, heapI, heapLen);
            if (cu > cost[u] + 1e-9) continue;
            if (compId[u] == primaryComp) {
                goal = u;
                break;
            }
            int ui = u % GN, uj = u / GN;
            for (int k = 0; k < 8; k++) {
                int vi = ui + NB8_DX[k], vj = uj + NB8_DZ[k];
                if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                int v = vj * GN + vi;
                if (forbidden[v] || onRiver[v]) continue;
                double excess = Math.max(0.0, hDep[v] - effectiveWL);
                if (excess > 6.5) continue;
                double vx = originX + vi * STEP, vz = originZ + vj * STEP;
                double tex = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0x6A43L, vx, vz, 56.0, 2, 0.5);
                double stepCost = NB8_DIST[k] * (1.0 + 3.0 * excess + 0.45 * tex);
                double nc = cu + stepCost;
                if (nc < cost[v]) {
                    cost[v] = nc;
                    parent[v] = u;
                    if (heapLen[0] < heapV.length) {
                        heapPush(heapV, heapI, heapLen, nc, v);
                    }
                }
            }
        }
        if (goal < 0) return null;

        List<Integer> nodes = new ArrayList<>();
        for (int cur = goal; cur >= 0; cur = parent[cur]) {
            nodes.add(cur);
            if (cur == satStart) break;
        }
        int n = nodes.size();
        if (n < 2) return null;
        double[] xs = new double[n], zs = new double[n];
        for (int k = 0; k < n; k++) {
            int idx = nodes.get(n - 1 - k);
            xs[k] = originX + (idx % GN) * STEP;
            zs[k] = originZ + (idx / GN) * STEP;
        }
        // Two passes of endpoint-preserving Chaikin smoothing so saddle channels curve smoothly rather than zig-zagging on 8m grid
        for (int pass = 0; pass < 2 && xs.length >= 3; pass++) {
            int m = (xs.length - 1) * 2;
            double[] nxs = new double[m], nzs = new double[m];
            nxs[0] = xs[0];
            nzs[0] = zs[0];
            int p = 1;
            for (int i = 0; i < xs.length - 1; i++) {
                if (i > 0) {
                    nxs[p] = 0.75 * xs[i] + 0.25 * xs[i + 1];
                    nzs[p] = 0.75 * zs[i] + 0.25 * zs[i + 1];
                    p++;
                }
                if (i + 1 < xs.length - 1) {
                    nxs[p] = 0.25 * xs[i] + 0.75 * xs[i + 1];
                    nzs[p] = 0.25 * zs[i] + 0.75 * zs[i + 1];
                    p++;
                }
            }
            nxs[m - 1] = xs[xs.length - 1];
            nzs[m - 1] = zs[zs.length - 1];
            xs = nxs;
            zs = nzs;
        }
        int fn = xs.length;
        double[] lvs = new double[fn], hws = new double[fn], deps = new double[fn];
        double dxC = xs[fn - 1] - xs[0], dzC = zs[fn - 1] - zs[0];
        double dC = Math.hypot(dxC, dzC);
        double nx = dC > 1e-6 ? -dzC / dC : 0.0;
        double nz = dC > 1e-6 ? dxC / dC : 0.0;
        for (int k = 0; k < fn; k++) {
            double t = k / (double) (fn - 1);
            double sinEnv = Math.sin(Math.PI * t);
            double lat = Math.min(8.5, 0.14 * dC) * sinEnv * Relief.fbmPublic(seed ^ 0x6A44L, xs[k], zs[k], 44.0, 2, 0.5);
            xs[k] += nx * lat;
            zs[k] += nz * lat;
            lvs[k] = effectiveWL;
            hws[k] = hw * (0.85 + 0.35 * sinEnv * Relief.fbmPublic(seed ^ 0x6A45L, xs[k], zs[k], 40.0, 2, 0.5));
            deps[k] = depth;
        }
        return new ChannelArc(xs, zs, lvs, hws, deps);
    }

    private static double[] computeContourSignedDistance(boolean[] accepted, double[] hDep, double wl) {
        double[] dOut = new double[GNN];
        double[] dIn = new double[GNN];
        Arrays.fill(dOut, 1e6);
        Arrays.fill(dIn, 1e6);

        for (int j = 0; j < GN; j++) {
            for (int i = 0; i < GN; i++) {
                int u = j * GN + i;
                for (int k = 0; k < 8; k++) {
                    int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                    if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                    int v = vj * GN + vi;
                    if (accepted[u] && !accepted[v]) {
                        double denom = hDep[v] - hDep[u];
                        double f = denom > 1e-4 ? Math.max(0.05, Math.min(0.95, (wl - hDep[u]) / denom)) : 0.5;
                        dIn[u] = Math.min(dIn[u], f * NB8_DIST[k]);
                        dOut[v] = Math.min(dOut[v], (1.0 - f) * NB8_DIST[k]);
                    }
                }
            }
        }
        // Two-pass 2D chamfer sweep forward + backward
        for (int pass = 0; pass < 2; pass++) {
            for (int j = 0; j < GN; j++) {
                for (int i = 0; i < GN; i++) {
                    int u = j * GN + i;
                    for (int k = 0; k < 8; k++) {
                        int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                        if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                        int v = vj * GN + vi;
                        if (!accepted[u] && !accepted[v]) dOut[u] = Math.min(dOut[u], dOut[v] + NB8_DIST[k]);
                        if (accepted[u] && accepted[v]) dIn[u] = Math.min(dIn[u], dIn[v] + NB8_DIST[k]);
                    }
                }
            }
            for (int j = GN - 1; j >= 0; j--) {
                for (int i = GN - 1; i >= 0; i--) {
                    int u = j * GN + i;
                    for (int k = 0; k < 8; k++) {
                        int vi = i + NB8_DX[k], vj = j + NB8_DZ[k];
                        if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                        int v = vj * GN + vi;
                        if (!accepted[u] && !accepted[v]) dOut[u] = Math.min(dOut[u], dOut[v] + NB8_DIST[k]);
                        if (accepted[u] && accepted[v]) dIn[u] = Math.min(dIn[u], dIn[v] + NB8_DIST[k]);
                    }
                }
            }
        }
        double[] signed = new double[GNN];
        for (int idx = 0; idx < GNN; idx++) {
            signed[idx] = accepted[idx] ? -Math.min(180.0, dIn[idx]) : Math.min(180.0, dOut[idx]);
        }
        return signed;
    }

    private static int nearestAccepted(boolean[] accepted, double originX, double originZ, double tx, double tz) {
        int best = -1;
        double bestD2 = Double.POSITIVE_INFINITY;
        for (int idx = 0; idx < GNN; idx++) {
            if (!accepted[idx]) continue;
            double wx = originX + (idx % GN) * STEP;
            double wz = originZ + (idx / GN) * STEP;
            double d2 = (wx - tx) * (wx - tx) + (wz - tz) * (wz - tz);
            if (d2 < bestD2) {
                bestD2 = d2;
                best = idx;
            }
        }
        return best;
    }

    private static int deepenIntoAccepted(boolean[] accepted, double[] distToWet, int hitIdx) {
        if (hitIdx < 0) return hitIdx;
        int ui = hitIdx % GN, uj = hitIdx / GN;
        int best = hitIdx;
        double bestDist = distToWet[hitIdx];
        for (int dj = -2; dj <= 2; dj++) {
            int vj = uj + dj;
            if (vj < 0 || vj >= GN) continue;
            for (int di = -2; di <= 2; di++) {
                if (di * di + dj * dj > 5) continue;
                int vi = ui + di;
                if (vi < 0 || vi >= GN) continue;
                int v = vj * GN + vi;
                if (accepted[v] && distToWet[v] < bestDist) {
                    bestDist = distToWet[v];
                    best = v;
                }
            }
        }
        return best;
    }

    private static boolean isNearTermInflowRay(double wx, double wz, double ix, double iz,
                                               double rtx, double rtz, double hw) {
        double tl = Math.hypot(rtx, rtz);
        if (tl <= 1e-6) {
            return Math.hypot(wx - ix, wz - iz) <= hw + 14.0;
        }
        double utx = rtx / tl, utz = rtz / tl;
        double dx = wx - ix, dz = wz - iz;
        double proj = dx * utx + dz * utz;
        if (proj < -140.0 || proj > 24.0) return false;
        double perp = Math.abs((-utz) * dx + utx * dz);
        return perp <= hw + 14.0;
    }

    private static double minEdgeDistToSpine(double wx, double wz, double[] spX, double[] spZ, double[] spHW) {
        if (spX == null || spZ == null || spX.length < 2) return Double.POSITIVE_INFINITY;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i + 1 < spX.length; i++) {
            double ax = spX[i], az = spZ[i];
            double vx = spX[i + 1] - ax, vz = spZ[i + 1] - az;
            double l2 = vx * vx + vz * vz;
            double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((wx - ax) * vx + (wz - az) * vz) / l2)) : 0.0;
            double px = ax + vx * t, pz = az + vz * t;
            double d = Math.hypot(wx - px, wz - pz);
            double hw = (spHW != null && i + 1 < spHW.length)
                ? (spHW[i] + (spHW[i + 1] - spHW[i]) * t)
                : 0.0;
            double ed = d - hw;
            if (ed < best) best = ed;
        }
        return best;
    }

    private static double[] pickAcuteAnchorForK(boolean[] accepted, double originX, double originZ,
                                                double rx, double rz, double utx, double utz,
                                                boolean isInlet, double minCos, double maxDist, int excludeNode) {
        int bestNode = -1;
        double bestDist = 0.0, bestCos = 0.0;
        double bestScore = Double.POSITIVE_INFINITY;
        double exX = 0.0, exZ = 0.0;
        if (excludeNode >= 0) {
            exX = originX + (excludeNode % GN) * STEP;
            exZ = originZ + (excludeNode / GN) * STEP;
        }
        for (int idx = 0; idx < GNN; idx++) {
            if (!accepted[idx]) continue;
            double wx = originX + (idx % GN) * STEP;
            double wz = originZ + (idx / GN) * STEP;
            if (excludeNode >= 0 && Math.hypot(wx - exX, wz - exZ) < 55.0) continue;
            double dx = wx - rx, dz = wz - rz;
            double dist = Math.hypot(dx, dz);
            if (dist <= 4.0 || dist > maxDist) continue;
            double cos = isInlet
                ? (dx * utx + dz * utz) / dist
                : ((-dx) * utx + (-dz) * utz) / dist;
            if (cos < minCos) continue;
            double score = dist / (0.35 + 0.65 * cos);
            if (score < bestScore) {
                bestScore = score;
                bestNode = idx;
                bestDist = dist;
                bestCos = cos;
            }
        }
        return bestNode >= 0 ? new double[] {bestNode, bestDist, bestCos, bestScore} : null;
    }

    private static double segmentsMinDist2(double ax, double az, double bx, double bz,
                                           double cx, double cz, double dx, double dz) {
        double d2 = Math.min(
            Math.min(pointSegDist2(ax, az, cx, cz, dx, dz), pointSegDist2(bx, bz, cx, cz, dx, dz)),
            Math.min(pointSegDist2(cx, cz, ax, az, bx, bz), pointSegDist2(dx, dz, ax, az, bx, bz))
        );
        if (d2 <= 1e-12) return 0.0;
        double abx = bx - ax, abz = bz - az;
        double cdx = dx - cx, cdz = dz - cz;
        double o1 = abx * (cz - az) - abz * (cx - ax);
        double o2 = abx * (dz - az) - abz * (dx - ax);
        double o3 = cdx * (az - cz) - cdz * (ax - cx);
        double o4 = cdx * (bz - cz) - cdz * (bx - cx);
        if (((o1 > 0.0 && o2 < 0.0) || (o1 < 0.0 && o2 > 0.0))
                && ((o3 > 0.0 && o4 < 0.0) || (o3 < 0.0 && o4 > 0.0))) {
            return 0.0;
        }
        return d2;
    }

    private static double pointSegDist2(double px, double pz, double ax, double az, double bx, double bz) {
        double vx = bx - ax, vz = bz - az;
        double l2 = vx * vx + vz * vz;
        double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((px - ax) * vx + (pz - az) * vz) / l2)) : 0.0;
        double dx = px - (ax + vx * t), dz = pz - (az + vz * t);
        return dx * dx + dz * dz;
    }

    private static ChannelArc buildRiverToMarshChannelToNode(long seed, double rx, double rz, double rTx, double rTz,
                                                           double lvStart, double lvEnd, double hw, boolean isInlet,
                                                           double originX, double originZ, int hitIdx) {
        double lx = originX + (hitIdx % GN) * STEP;
        double lz = originZ + (hitIdx / GN) * STEP;
        double dxC = lx - rx, dzC = lz - rz;
        double dist = Math.hypot(dxC, dzC);
        double tl = Math.hypot(rTx, rTz);
        double utx = tl > 1e-6 ? rTx / tl : dxC / dist;
        double utz = tl > 1e-6 ? rTz / tl : dzC / dist;
        double side = ((-utz) * dxC + utx * dzC) >= 0.0 ? 1.0 : -1.0;
        double latX = -side * utz, latZ = side * utx;
        final double cos24 = 0.9135454576426009;
        final double sin24 = 0.4067366430758002;
        if (isInlet) {
            double depX = cos24 * utx + sin24 * latX;
            double depZ = cos24 * utz + sin24 * latZ;
            double s1 = Math.min(48.0, 0.34 * dist);
            double p1x = rx + s1 * depX, p1z = rz + s1 * depZ;
            double p2x = lx - 0.30 * dxC, p2z = lz - 0.30 * dzC;
            return buildArcCubic(seed, rx, rz, p1x, p1z, p2x, p2z, lx, lz, lvStart, lvEnd, hw, hw * 1.25, 2.2, 2.2);
        } else {
            double appX = cos24 * utx - sin24 * latX;
            double appZ = cos24 * utz - sin24 * latZ;
            double s2 = Math.min(48.0, 0.34 * dist);
            double p1x = lx + 0.30 * (rx - lx), p1z = lz + 0.30 * (rz - lz);
            double p2x = rx - s2 * appX, p2z = rz - s2 * appZ;
            return buildArcCubic(seed, lx, lz, p1x, p1z, p2x, p2z, rx, rz, lvStart, lvEnd, hw * 1.15, hw, 2.4, 2.4);
        }
    }

    private static boolean validChannelArc(ChannelArc arc, double maxCutHill,
                                           double[] spX, double[] spZ, double[] spHW,
                                           List<ChannelArc> existingChans,
                                           boolean riverAtStart, boolean riverAtEnd) {
        if (arc == null || arc.xs.length < 2) return false;
        double[] cumS = new double[arc.xs.length];
        for (int i = 1; i < arc.xs.length; i++) {
            cumS[i] = cumS[i - 1] + Math.hypot(arc.xs[i] - arc.xs[i - 1], arc.zs[i] - arc.zs[i - 1]);
        }
        double totalLen = cumS[arc.xs.length - 1];
        double rEndX = riverAtStart ? arc.xs[0] : arc.xs[arc.xs.length - 1];
        double rEndZ = riverAtStart ? arc.zs[0] : arc.zs[arc.zs.length - 1];
        for (int i = 0; i < arc.xs.length; i++) {
            for (int sub = 0; sub < 2; sub++) {
                if (sub == 1 && i + 1 >= arc.xs.length) break;
                double px = sub == 0 ? arc.xs[i] : 0.5 * (arc.xs[i] + arc.xs[i + 1]);
                double pz = sub == 0 ? arc.zs[i] : 0.5 * (arc.zs[i] + arc.zs[i + 1]);
                double lv = sub == 0 ? arc.lvs[i] : 0.5 * (arc.lvs[i] + arc.lvs[i + 1]);
                double sStart = sub == 0 ? cumS[i] : 0.5 * (cumS[i] + cumS[i + 1]);
                double sEnd = totalLen - sStart;
                double dRiverEnd = Math.min(riverAtStart ? sStart : 1e9, riverAtEnd ? sEnd : 1e9);

                double hm = MacroHydro.finalHeight(px, pz);
                double hPre = MacroErosion.preTalusForMarsh(px, pz, hm);
                if (hPre > lv + maxCutHill) return false;
                if (MacroTerrain.inActiveVolcanoCore(px, pz, 48.0)
                        || MacroTerrain.calderaAt(px, pz) != null
                        || Double.isFinite(MacroHydro.lakeWaterLevel(px, pz))
                        || Double.isFinite(MacroHydro.nearDryLakeLevel(px, pz))) {
                    return false;
                }
                double re = MacroHydro.nearestRiverEdgeWithin(px, pz, 24.0, true);
                if (hm < SEA - 0.5 && re > 6.0) return false;

                boolean inHostMouth = false;
                if (riverAtStart || riverAtEnd) {
                    if (spX != null) {
                        double hostEd = minEdgeDistToSpine(px, pz, spX, spZ, spHW);
                        if (dRiverEnd <= 28.0) {
                            if (re <= 4.0 && hostEd > 14.0) return false;
                            inHostMouth = true;
                        } else if (Math.hypot(px - rEndX, pz - rEndZ) <= 90.0 && hostEd <= 8.0) {
                            if (re <= 4.0 && hostEd > 14.0) return false;
                            inHostMouth = true;
                        }
                    } else if (dRiverEnd <= 32.0) {
                        inHostMouth = true;
                    }
                }
                if (!inHostMouth) {
                    double rLim = (!riverAtStart && !riverAtEnd) ? 6.0 : 4.0;
                    if (re <= rLim || hPre < lv - 4.5) return false;
                }
            }
        }
        if (existingChans != null && !existingChans.isEmpty()) {
            for (ChannelArc other : existingChans) {
                for (int i = 0; i + 1 < arc.xs.length; i++) {
                    double ax = arc.xs[i], az = arc.zs[i], bx = arc.xs[i + 1], bz = arc.zs[i + 1];
                    for (int j = 0; j + 1 < other.xs.length; j++) {
                        if (segmentsMinDist2(ax, az, bx, bz, other.xs[j], other.zs[j], other.xs[j + 1], other.zs[j + 1]) < 100.0) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static ChannelArc buildTerrainFollowingChannel(double originX, double originZ, double[] h0, boolean[] forbidden,
                                                           boolean[] onRiver, boolean[] foreignRiver,
                                                           int goalIdx, double rx, double rz, double lx, double lz,
                                                           double rTx, double rTz, boolean deflect24, boolean isInlet,
                                                           double lvStart, double lvEnd, double hwStart, double hwEnd,
                                                           double depth, double maxCutHill, List<ChannelArc> existingChans) {
        double dxGoal = lx - rx, dzGoal = lz - rz;
        double dGoal = Math.hypot(dxGoal, dzGoal);
        if (dGoal <= 1e-6) return null;
        double tl = Math.hypot(rTx, rTz);
        double utx = tl > 1e-6 ? rTx / tl : dxGoal / dGoal;
        double utz = tl > 1e-6 ? rTz / tl : dzGoal / dGoal;
        double dirX, dirZ;
        if (deflect24) {
            double side = ((-utz) * dxGoal + utx * dzGoal) >= 0.0 ? 1.0 : -1.0;
            double latX = -side * utz, latZ = side * utx;
            final double cos24 = 0.9135454576426009;
            final double sin24 = 0.4067366430758002;
            if (isInlet) {
                dirX = cos24 * utx + sin24 * latX;
                dirZ = cos24 * utz + sin24 * latZ;
            } else {
                double appX = cos24 * utx - sin24 * latX;
                double appZ = cos24 * utz - sin24 * latZ;
                dirX = -appX;
                dirZ = -appZ;
            }
        } else {
            dirX = utx;
            dirZ = utz;
        }
        double stubLen = Math.min(22.0, 0.45 * dGoal);
        double stubX = rx + stubLen * dirX;
        double stubZ = rz + stubLen * dirZ;
        int si = Math.min(GN - 1, Math.max(0, (int) Math.round((stubX - originX) / STEP)));
        int sj = Math.min(GN - 1, Math.max(0, (int) Math.round((stubZ - originZ) / STEP)));
        int startIdx = sj * GN + si;

        double[] cost = new double[GNN];
        int[] parent = new int[GNN];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        Arrays.fill(parent, -1);
        double[] heapV = new double[GNN * 4];
        int[] heapI = new int[GNN * 4];
        int[] heapLen = {0};

        cost[startIdx] = 0.0;
        heapPush(heapV, heapI, heapLen, 0.0, startIdx);
        boolean found = false;
        boolean hasExisting = existingChans != null && !existingChans.isEmpty();

        while (heapLen[0] > 0) {
            int u = heapI[0];
            double cu = heapV[0];
            heapPop(heapV, heapI, heapLen);
            if (cu > cost[u] + 1e-9) continue;
            if (u == goalIdx) {
                found = true;
                break;
            }
            int ui = u % GN, uj = u / GN;
            for (int k = 0; k < 8; k++) {
                int vi = ui + NB8_DX[k], vj = uj + NB8_DZ[k];
                if (vi < 0 || vi >= GN || vj < 0 || vj >= GN) continue;
                int v = vj * GN + vi;
                if ((forbidden[v] || foreignRiver[v] || onRiver[v]) && v != startIdx && v != goalIdx) continue;
                double vx = originX + vi * STEP, vz = originZ + vj * STEP;
                double chanPen = 0.0;
                if (hasExisting && v != goalIdx) {
                    double minD2 = Double.POSITIVE_INFINITY;
                    for (ChannelArc other : existingChans) {
                        for (int j = 0; j + 1 < other.xs.length; j++) {
                            double d2 = pointSegDist2(vx, vz, other.xs[j], other.zs[j], other.xs[j + 1], other.zs[j + 1]);
                            if (d2 < minD2) minD2 = d2;
                        }
                    }
                    if (minD2 < 225.0) continue;
                    if (minD2 < 324.0) chanPen = 80.0 * (1.0 - Math.sqrt(minD2) / 18.0);
                }
                double lvLo = Math.min(lvStart, lvEnd);
                double lvHi = Math.max(lvStart, lvEnd);
                double excessStart = Math.max(0.0, h0[v] - lvHi);
                if (v != goalIdx && excessStart > maxCutHill + 4.0) continue;
                double excessEnd = Math.max(0.0, h0[v] - lvLo);
                double belowBed = h0[v] < lvLo - 4.5 ? 25.0 : 0.0;
                double stepCost = NB8_DIST[k] * (1.0 + 3.5 * excessStart + 0.6 * excessEnd + belowBed) + chanPen;
                double nc = cu + stepCost;
                if (nc < cost[v]) {
                    cost[v] = nc;
                    parent[v] = u;
                    if (heapLen[0] < heapV.length) {
                        heapPush(heapV, heapI, heapLen, nc, v);
                    }
                }
            }
        }
        if (!found) return null;

        List<Integer> nodes = new ArrayList<>();
        for (int cur = goalIdx; cur >= 0; cur = parent[cur]) {
            nodes.add(cur);
            if (cur == startIdx) break;
        }
        int pathN = nodes.size();
        double[] pxs, pzs;
        if (pathN < 2) {
            pxs = new double[]{rx, stubX, lx};
            pzs = new double[]{rz, stubZ, lz};
        } else {
            int rawN = pathN + 1;
            pxs = new double[rawN];
            pzs = new double[rawN];
            pxs[0] = rx;
            pzs[0] = rz;
            for (int k = 0; k < pathN; k++) {
                int idx = nodes.get(pathN - 1 - k);
                pxs[k + 1] = originX + (idx % GN) * STEP;
                pzs[k + 1] = originZ + (idx / GN) * STEP;
            }
            pxs[1] = stubX;
            pzs[1] = stubZ;
            pxs[rawN - 1] = lx;
            pzs[rawN - 1] = lz;
            if (rawN >= 3) {
                int m = (rawN - 1) * 2;
                double[] nxs = new double[m], nzs = new double[m];
                nxs[0] = pxs[0];
                nzs[0] = pzs[0];
                int p = 1;
                for (int i = 0; i < rawN - 1; i++) {
                    if (i > 0) {
                        nxs[p] = 0.75 * pxs[i] + 0.25 * pxs[i + 1];
                        nzs[p] = 0.75 * pzs[i] + 0.25 * pzs[i + 1];
                        p++;
                    }
                    if (i + 1 < rawN - 1) {
                        nxs[p] = 0.25 * pxs[i] + 0.75 * pxs[i + 1];
                        nzs[p] = 0.25 * pzs[i] + 0.75 * pzs[i + 1];
                        p++;
                    }
                }
                nxs[m - 1] = lx;
                nzs[m - 1] = lz;
                pxs = nxs;
                pzs = nzs;
            }
        }

        double[] cumS = new double[pxs.length];
        for (int i = 1; i < pxs.length; i++) {
            cumS[i] = cumS[i - 1] + Math.hypot(pxs[i] - pxs[i - 1], pzs[i] - pzs[i - 1]);
        }
        double totalLen = cumS[pxs.length - 1];
        if (totalLen <= 1e-6) return null;

        int n = Math.max(8, Math.min(28, (int) Math.ceil(totalLen / 12.0) + 1));
        double[] xs = new double[n], zs = new double[n], lvs = new double[n], hws = new double[n], deps = new double[n];
        int seg = 0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1);
            double targetS = t * totalLen;
            while (seg + 1 < cumS.length - 1 && cumS[seg + 1] < targetS) seg++;
            double segLen = cumS[seg + 1] - cumS[seg];
            double u = segLen > 1e-9 ? Math.max(0.0, Math.min(1.0, (targetS - cumS[seg]) / segLen)) : 0.0;
            xs[i] = pxs[seg] + (pxs[seg + 1] - pxs[seg]) * u;
            zs[i] = pzs[seg] + (pzs[seg + 1] - pzs[seg]) * u;
            lvs[i] = lvStart + (lvEnd - lvStart) * sstep01(t);
            double wVar = 0.88 + 0.24 * Math.sin(Math.PI * t);
            hws[i] = (hwStart + (hwEnd - hwStart) * t) * wVar;
            deps[i] = depth;
        }
        xs[0] = rx;
        zs[0] = rz;
        xs[n - 1] = lx;
        zs[n - 1] = lz;
        if (!isInlet) {
            for (int a = 0, b = n - 1; a < b; a++, b--) {
                double tx = xs[a], tz = zs[a];
                xs[a] = xs[b];
                zs[a] = zs[b];
                xs[b] = tx;
                zs[b] = tz;
            }
        }
        return new ChannelArc(xs, zs, lvs, hws, deps);
    }

    private static ChannelArc buildArcCubic(long seed, double x0, double z0, double x1, double z1,
                                            double x2, double z2, double x3, double z3,
                                            double lv0, double lv1, double hw0, double hw1, double depth0, double depth1) {
        double dxC = x3 - x0, dzC = z3 - z0;
        double dC = Math.hypot(dxC, dzC);
        int n = Math.max(16, Math.min(32, (int) Math.ceil(dC / 10.0) + 1));
        double[] xs = new double[n], zs = new double[n], lvs = new double[n], hws = new double[n], deps = new double[n];
        double nx = dC > 1e-6 ? -dzC / dC : 0.0;
        double nz = dC > 1e-6 ? dxC / dC : 0.0;
        double amp = Math.min(20.0, 0.14 * dC);
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1), omt = 1.0 - t;
            double b0 = omt * omt * omt;
            double b1 = 3.0 * omt * omt * t;
            double b2 = 3.0 * omt * t * t;
            double b3 = t * t * t;
            double xRaw = b0 * x0 + b1 * x1 + b2 * x2 + b3 * x3;
            double zRaw = b0 * z0 + b1 * z1 + b2 * z2 + b3 * z3;
            double sinEnv = Math.sin(Math.PI * t);
            double env = sinEnv * sinEnv;
            double lat = amp * env * Relief.fbmPublic(seed ^ 0x6A41L, xRaw, zRaw, 68.0, 2, 0.5);
            xs[i] = xRaw + nx * lat;
            zs[i] = zRaw + nz * lat;
            double stepT = sstep01(t);
            lvs[i] = lv0 + (lv1 - lv0) * stepT;
            double wVar = 0.85 + 0.30 * sinEnv * Relief.fbmPublic(seed ^ 0x6A42L, xRaw, zRaw, 48.0, 2, 0.5);
            hws[i] = (hw0 + (hw1 - hw0) * t) * wVar;
            deps[i] = depth0 + (depth1 - depth0) * t;
        }
        return new ChannelArc(xs, zs, lvs, hws, deps);
    }

    private static void sampleBasin(Basin b, double x, double z, double[] out) {
        double sagVal = 0.0;
        double domVal = 0.0;
        double distGrid = 180.0;
        double hDepGrid = b.effectiveWL + 6.0;

        if (b.sag != null && x >= b.originX && x <= b.gridMaxX && z >= b.originZ && z <= b.gridMaxZ) {
            double gx = (x - b.originX) / STEP;
            double gz = (z - b.originZ) / STEP;
            int ix = Math.min(GN - 2, Math.max(0, (int) Math.floor(gx)));
            int iz = Math.min(GN - 2, Math.max(0, (int) Math.floor(gz)));
            double fx = gx - ix, fz = gz - iz;
            int i00 = iz * GN + ix, i10 = i00 + 1, i01 = i00 + GN, i11 = i01 + 1;
            double w00 = (1.0 - fx) * (1.0 - fz);
            double w10 = fx * (1.0 - fz);
            double w01 = (1.0 - fx) * fz;
            double w11 = fx * fz;

            sagVal = w00 * b.sag[i00] + w10 * b.sag[i10] + w01 * b.sag[i01] + w11 * b.sag[i11];
            domVal = w00 * b.allowDomain[i00] + w10 * b.allowDomain[i10] + w01 * b.allowDomain[i01] + w11 * b.allowDomain[i11];
            distGrid = w00 * b.distToWet[i00] + w10 * b.distToWet[i10] + w01 * b.distToWet[i01] + w11 * b.distToWet[i11];
            hDepGrid = w00 * b.hDep[i00] + w10 * b.hDep[i10] + w01 * b.hDep[i01] + w11 * b.hDep[i11];
        }

        double bestDChan = Double.POSITIVE_INFINITY;
        double bestChanBed = Double.NaN;
        double bestChanLv = Double.NaN;
        for (ChannelArc arc : b.channels) {
            if (x < arc.minX || x > arc.maxX || z < arc.minZ || z > arc.maxZ) continue;
            double bestD2 = Double.POSITIVE_INFINITY;
            double lv = b.effectiveWL, hw = 5.0, dep = 2.0;
            for (int i = 0; i + 1 < arc.xs.length; i++) {
                double ax = arc.xs[i], az = arc.zs[i];
                double vx = arc.xs[i + 1] - ax, vz = arc.zs[i + 1] - az;
                double l2 = vx * vx + vz * vz;
                double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((x - ax) * vx + (z - az) * vz) / l2)) : 0.0;
                double px = ax + vx * t, pz = az + vz * t;
                double d2 = (x - px) * (x - px) + (z - pz) * (z - pz);
                if (d2 < bestD2) {
                    bestD2 = d2;
                    lv = arc.lvs[i] + (arc.lvs[i + 1] - arc.lvs[i]) * t;
                    hw = arc.hws[i] + (arc.hws[i + 1] - arc.hws[i]) * t;
                    dep = arc.depths[i] + (arc.depths[i + 1] - arc.depths[i]) * t;
                }
            }
            double dc = Math.sqrt(bestD2) - hw;
            if (dc < bestDChan) {
                bestDChan = dc;
                bestChanLv = lv;
                if (dc < 0.0) {
                    double u = Math.min(1.0, Math.sqrt(bestD2) / Math.max(0.5, hw));
                    bestChanBed = lv - Math.max(1.05, dep * (1.0 - Math.pow(u, 1.8)));
                } else {
                    bestChanBed = lv + 0.35;
                }
            }
        }

        out[0] = sagVal;
        out[1] = domVal;
        out[2] = distGrid;
        out[3] = bestDChan;
        out[4] = bestChanBed;
        out[5] = bestChanLv;
        out[6] = hDepGrid;
    }

    private static double sampleGridBilinear(double[] grid, double originX, double originZ, double wx, double wz) {
        double maxX = originX + (GN - 1) * STEP, maxZ = originZ + (GN - 1) * STEP;
        if (wx < originX || wx > maxX || wz < originZ || wz > maxZ) return 180.0;
        double gx = (wx - originX) / STEP, gz = (wz - originZ) / STEP;
        int ix = Math.min(GN - 2, Math.max(0, (int) Math.floor(gx)));
        int iz = Math.min(GN - 2, Math.max(0, (int) Math.floor(gz)));
        double fx = gx - ix, fz = gz - iz;
        int i00 = iz * GN + ix;
        return (1.0 - fx) * (1.0 - fz) * grid[i00]
             + fx * (1.0 - fz) * grid[i00 + 1]
             + (1.0 - fx) * fz * grid[i00 + GN]
             + fx * fz * grid[i00 + GN + 1];
    }

    private static void fitDescendingInflowLevels(ChannelArc arc, double lvStart, double effectiveWL) {
        if (arc == null || arc.xs.length < 2 || lvStart <= effectiveWL + 0.5) return;
        int n = arc.xs.length;
        double[] cumS = new double[n];
        for (int i = 1; i < n; i++) {
            cumS[i] = cumS[i - 1] + Math.hypot(arc.xs[i] - arc.xs[i - 1], arc.zs[i] - arc.zs[i - 1]);
        }
        double totalLen = cumS[n - 1];
        if (totalLen <= 1e-6) return;
        arc.lvs[0] = lvStart;
        arc.lvs[n - 1] = effectiveWL;
        for (int i = 1; i <= n - 2; i++) {
            double hm = MacroHydro.finalHeight(arc.xs[i], arc.zs[i]);
            double hPre = MacroErosion.preTalusForMarsh(arc.xs[i], arc.zs[i], hm);
            double lvLin = lvStart + (effectiveWL - lvStart) * (cumS[i] / totalLen);
            double lvTarget = Math.max(effectiveWL, Math.min(lvLin, hPre - 0.45));
            double segLen = Math.max(1e-6, cumS[i] - cumS[i - 1]);
            arc.lvs[i] = Math.min(arc.lvs[i - 1],
                Math.max(effectiveWL, Math.max(arc.lvs[i - 1] - 0.65 * segLen, lvTarget)));
        }
        for (int i = n - 2; i >= 1; i--) {
            double segLen = Math.max(1e-6, cumS[i + 1] - cumS[i]);
            arc.lvs[i] = Math.max(arc.lvs[i + 1],
                Math.min(arc.lvs[i], arc.lvs[i + 1] + 0.65 * segLen));
        }
    }

    /** 将入泽/出泽分汊水道水面沿真实湿地岸线边界平齐至 effectiveWL，杜绝泽内悬空水位跃迁与侧漏。 */
    private static void gradeChannelsToBasinShore(List<ChannelArc> chanList, double[] distToWet,
                                                  double originX, double originZ, double effectiveWL) {
        for (ChannelArc arc : chanList) {
            int n = arc.xs.length;
            if (n < 2) continue;
            double[] cumS = new double[n];
            double[] dWet = new double[n];
            for (int i = 0; i < n; i++) {
                if (i > 0) cumS[i] = cumS[i - 1] + Math.hypot(arc.xs[i] - arc.xs[i - 1], arc.zs[i] - arc.zs[i - 1]);
                dWet[i] = sampleGridBilinear(distToWet, originX, originZ, arc.xs[i], arc.zs[i]);
            }
            double lv0 = arc.lvs[0], lv1 = arc.lvs[n - 1];
            if (lv0 > effectiveWL + 0.05 && Math.abs(lv1 - effectiveWL) <= 0.05) {
                int iShore = n - 1;
                for (int i = 0; i < n; i++) {
                    if (dWet[i] <= Math.max(6.0, arc.hws[i] + 4.5)) { iShore = i; break; }
                }
                if (iShore < n - 1) {
                    if (iShore == 0) {
                        arc.lvs[0] = dWet[0] > 4.5 ? Math.min(lv0, effectiveWL + 1.5) : effectiveWL;
                        for (int i = 1; i < n; i++) arc.lvs[i] = effectiveWL;
                    } else {
                        double sShore = Math.max(1e-6, cumS[iShore]);
                        arc.lvs[0] = lv0;
                        for (int i = 1; i < iShore; i++) {
                            double sstepLv = lv0 + (effectiveWL - lv0) * sstep01(cumS[i] / sShore);
                            arc.lvs[i] = Math.min(arc.lvs[i], sstepLv);
                        }
                        for (int i = iShore; i < n; i++) arc.lvs[i] = effectiveWL;
                        for (int i = 1; i < iShore; i++) {
                            double segLen = Math.max(1e-6, cumS[i] - cumS[i - 1]);
                            arc.lvs[i] = Math.min(arc.lvs[i - 1],
                                Math.max(effectiveWL, Math.max(arc.lvs[i - 1] - 0.65 * segLen, arc.lvs[i])));
                        }
                        for (int i = iShore - 1; i >= 1; i--) {
                            double segLen = Math.max(1e-6, cumS[i + 1] - cumS[i]);
                            arc.lvs[i] = Math.max(arc.lvs[i + 1],
                                Math.min(arc.lvs[i], arc.lvs[i + 1] + 0.65 * segLen));
                        }
                    }
                }
            } else if (Math.abs(lv0 - effectiveWL) <= 0.05 && lv1 < effectiveWL - 0.05) {
                int iShore = 0;
                for (int i = n - 1; i >= 0; i--) {
                    if (dWet[i] <= Math.max(6.0, arc.hws[i] + 4.5)) { iShore = i; break; }
                }
                if (iShore > 0) {
                    if (iShore >= n - 1) {
                        for (int i = 0; i < n - 1; i++) arc.lvs[i] = effectiveWL;
                        arc.lvs[n - 1] = dWet[n - 1] > 4.5 ? Math.max(lv1, effectiveWL - 1.5) : effectiveWL;
                    } else {
                        for (int i = 0; i <= iShore; i++) arc.lvs[i] = effectiveWL;
                        double sSpan = Math.max(1e-6, cumS[n - 1] - cumS[iShore]);
                        for (int i = iShore + 1; i < n; i++) {
                            arc.lvs[i] = effectiveWL + (lv1 - effectiveWL) * sstep01((cumS[i] - cumS[iShore]) / sSpan);
                        }
                    }
                }
            }
        }
    }

    private static double containFloor(double wl) {
        return Math.max(wl + 0.45, Math.ceil(wl) - 0.55);
    }

    private static double sstep(double a, double b, double x) {
        return sstep01((x - a) / (b - a));
    }

    private static double sstep01(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }
}
