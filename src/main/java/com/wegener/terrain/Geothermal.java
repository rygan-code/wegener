package com.wegener.terrain;

import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.WaterFill;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0124/0.6.0 破火山口、活动火山山麓与大陆裂谷地热系统（热泉/间歇泉/大棱镜池/泥泉、双化学钙华与硅华阶地）：
 * 由构造断裂、下伏碳酸盐/硅质基盘与地下水排泄低处第一性推导。
 */
public final class Geothermal {
    private Geothermal() {}

    public static final int HS_G = 14;   // 热泉撒点网格（格）
    static final double OUT_RE = 1.15;   // 破火山口外环断裂出流带
    static final int OUT_N = 48;
    static final int RIFT_TR_CELL = 512;
    private static final double RIFT_PROB = 0.22;
    private static final double CARB_SUBSTRATE_MIN = 0.32;

    public record TerracePath(
        double ventX, double ventZ, double ventH,
        double[] xs, double[] zs, double[] hs, double[] widths, double[] cumS,
        double totalLen, double maxChemLen, boolean isCarbonate, boolean isRift, long siteSeed,
        double minX, double maxX, double minZ, double maxZ
    ) {}

    private static final TerracePath NO_TERRACE_PATH = new TerracePath(
        0, 0, 0, new double[0], new double[0], new double[0], new double[0], new double[0],
        0, 0, false, false, 0L, 1, -1, 1, -1);

    private static final ThreadLocal<double[]> SCOUR_EQ_SCRATCH = ThreadLocal.withInitial(() -> new double[1]);

    /** 谷地度：周围 d 格 4 点平均地面 − 本点地面（格，&gt;0 本点在低处）。 */
    public static double valley(double x, double z, double d) {
        double h0 = MacroErosion.finalHeight(x, z);
        double m = 0.25 * (MacroErosion.finalHeight(x + d, z) + MacroErosion.finalHeight(x - d, z)
            + MacroErosion.finalHeight(x, z + d) + MacroErosion.finalHeight(x, z - d));
        return m - h0;
    }

    /** 热液强度 0..1（只按破火山口几何：断裂带）；re = 破火山口归一距离（calderaAt[1]）。 */
    public static double upflow(double re) {
        double ring = Math.exp(-sq((re - 0.80) / 0.08));          // 环形断裂（口沿陡壁脚下）
        double dome = 0.8 * Math.exp(-sq((re - 0.42) / 0.07));    // 复活穹隆边缘断层
        double outer = 0.6 * Math.exp(-sq((re - 1.15) / 0.09));   // 口外环断裂
        return Math.max(ring, Math.max(dome, outer));
    }

    private static final double[] NONE = new double[0];

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, double[]> springs = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[][]> outflow = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, TerracePath[]> calderaTerraces = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, TerracePath> riftTerraces = new ConcurrentHashMap<>();
        State(long seed, long epoch) { this.seed = seed; this.epoch = epoch; }
    }
    private static volatile State STATE;

    /** 释放静态地热弹簧与钙华/硅华阶地缓存，供关服或测试切换调用。 */
    public static void clearState() {
        State old = STATE;
        STATE = null;
        if (old != null) {
            old.springs.clear();
            old.outflow.clear();
            old.calderaTerraces.clear();
            old.riftTerraces.clear();
        }
    }

    private static State stateFor(long seed) {
        long e = com.wegener.util.SeedEpoch.world();
        State s = STATE;
        if (s != null && s.seed == seed && s.epoch == e) {
            return s;
        }
        if (!com.wegener.climate.MacroClimate.isBound() || seed != com.wegener.climate.MacroClimate.seed()) {
            return new State(seed, e);
        }
        synchronized (Geothermal.class) {
            e = com.wegener.util.SeedEpoch.world();
            s = STATE;
            if (s == null || s.seed != seed || s.epoch != e) {
                s = new State(seed, e);
                STATE = s;
            }
            return s;
        }
    }

    /** 快速判定 (x, z) 附近是否具备地热活动潜势（破火山口 / 裂谷断裂与灰岩热泉 / 活动岛弧·裂谷·热点火山山麓）。 */
    public static boolean hasGeothermalPotential(double x, double z) {
        if (MacroTerrain.calderaAt(x, z) != null) return true;
        double[] rg = Relief.geology(x, z);
        if (rg[8] >= 0.50 && (rg[7] >= 6.0 || (rg[7] >= 2.0 && Geology.at(x, z)[Geology.CARBONATE] >= 0.22))) {
            return true;
        }
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo.length > 7 && (vo[7] == 0 || vo[7] == 1 || vo[7] == 3) && vo[5] < 0.5 && vo[4] <= 1.0) {
                double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
                if (q >= 0.30 && q <= 1.30) return true;
            }
        }
        return false;
    }

    /** 热泉候选（全局格点，跨区块一致）：{x, z, r, 泥泉, -, 硅华裙宽, 优先哈希, 间歇泉}；无 null。 */
    public static double[] spring(long seed, int gi, int gj) {
        State st = stateFor(seed);
        long key = ((long) gi << 32) ^ (gj & 0xFFFFFFFFL);
        double[] v = st.springs.get(key);
        if (v == null) {
            v = springRaw(seed, gi, gj);
            if (v == null) v = NONE;
            if (st.springs.size() > 48_000) st.springs.clear();
            st.springs.put(key, v);
        }
        return v.length == 0 ? null : v;
    }

    static double[] springRaw(long seed, int gi, int gj) {
        long h = (seed ^ 0x40750F1L) + gi * 0x9E3779B97F4A7C15L + gj * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
        double u1 = ((h >>> 11) & 0xFFFF) / 65536.0, u2 = ((h >>> 27) & 0xFFFF) / 65536.0, u3 = ((h >>> 43) & 0xFFFF) / 65536.0;
        double sx = Math.floor((gi + 0.2 + 0.6 * u1) * HS_G), sz = Math.floor((gj + 0.2 + 0.6 * u2) * HS_G);
        double[] ca = MacroTerrain.calderaAt(sx, sz);
        if (ca == null) {
            if (u3 >= 0.34) return null;
            double[] rg = Relief.geology(sx, sz);
            double riftG = (rg[8] >= 0.50 && rg[7] >= 6.0) ? sstep01((rg[7] - 6.0) / 14.0) : 0.0;
            double volcG = 0.0;
            for (double[] vo : MacroTerrain.volcanoCandidates(sx, sz)) {
                if (vo.length > 7 && (vo[7] == 0 || vo[7] == 1 || vo[7] == 3) && vo[5] < 0.5 && vo[4] <= 1.0) {
                    double q = Math.hypot(sx - vo[0], sz - vo[1]) / vo[2];
                    if (q >= 0.35 && q <= 1.25) {
                        volcG = Math.max(volcG, Math.exp(-sq((q - 0.72) / 0.28)));
                    }
                }
            }
            double nonCalG = Math.max(0.82 * riftG, 0.92 * volcG);
            if (nonCalG <= 0.25) return null;
            double val = valley(sx, sz, 40);
            double hydro = sstep01((val + 0.5) / 4.5);
            double wetB = (val > 0.25) ? sstep01((nonCalG * hydro - 0.26) / 0.34) : 0.0;
            double dryB = sstep01((nonCalG * (1.0 - hydro) - 0.42) / 0.35);
            double basin = Math.max(wetB, 0.55 * dryB);
            if (u3 >= 0.32 * basin) return null;
            boolean mud = dryB > wetB;
            double ur = (h & 0x7FF) / 2048.0;
            double r;
            double skirt;
            if (!mud && riftG >= 0.55 && val >= 2.0 && ((h >>> 48) & 0xFF) < 28) {
                r = 3.8 + 4.2 * ur * ur;
                skirt = 2.5 + 3.0 * basin;
            } else {
                r = Math.min(mud ? 2.6 : 4.2, 1.8 + 2.4 * ur * ur);
                skirt = 1.5 + 2.5 * basin;
            }
            return new double[] {sx, sz, r, mud ? 1 : 0, 0, skirt, (h >>> 3) & 0xFFFFF, 0};
        }
        int ctype = (int) ca[5];
        double tf = ctype == 0 ? 1.0 : ctype == 1 ? 0.0 : ctype == 2 ? 0.12 : 0.3;
        double zf = tf * (ca[1] < 0.95 ? 1.0 : ca[1] <= 1.28 && ca[0] < 0.92 ? 0.65 : 0);
        if (u3 >= zf * 0.84) return null;
        double g = upflow(ca[1]);
        double wetB = 0, dryB = 0;
        if (g > 0.25) {
            double hydro = sstep01((valley(sx, sz, 40) + 1) / 5);
            wetB = sstep01((g * hydro - 0.30) / 0.35);
            dryB = sstep01((g * (1 - hydro) - 0.40) / 0.35);
        }
        double basin = Math.max(wetB, 0.6 * dryB);
        if (u3 >= zf * (0.01 + 0.80 * basin)) return null;
        boolean mud = dryB > wetB;
        double ur = (h & 0x7FF) / 2048.0;
        boolean prismatic = ctype == 0 && !mud && wetB > 0.55 && ca[1] < 0.95 && ((h >>> 48) & 0xFF) < 32;
        double r = prismatic ? (4.5 + 4.8 * ur) : (1.2 + 4.6 * ur * ur);
        if (mud) r = Math.min(r, 3.0);
        boolean geyser = !prismatic && ctype == 0 && !mud && r < 2.2 && wetB > 0.4 && ((h >>> 52) & 0xFF) < 102;
        if (geyser) r = 1.8;
        double skirt = prismatic ? (4.0 + 2.5 * basin) : (2.0 + 4.0 * basin);
        return new double[] {sx, sz, r, mud ? 1 : 0, 0, skirt, (h >>> 3) & 0xFFFFF, geyser ? 1 : 0};
    }

    // ===== 物理钙华/硅华阶地路径引擎 =====

    /**
     * 局部水文冲刷与浪蚀基准高程 z_scour(x, z)：低于此高程处受洪水剪切/河水稀释或湖海拍岸浪蚀，
     * 不支持脆弱多孔钙华/硅华梯田的陆上沉积与留存（O(1) 复用 MacroHydro/Drainage/WaterFill 缓存）。
     */
    public static double hydroScourStage(double x, double z, double hBed) {
        double[] eq = SCOUR_EQ_SCRATCH.get();
        int bKind = MacroHydro.inlandBasinInfoForBed(x, z, hBed, eq);
        double zScour;
        if (bKind == MacroHydro.INLAND_DRY_DEPRESSION) {
            zScour = Double.NEGATIVE_INFINITY;
        } else if (bKind == MacroHydro.INLAND_SUB_SEA_LAKE && Double.isFinite(eq[0])) {
            zScour = eq[0] + 1.5;
        } else {
            zScour = 63.0 + 2.2;
        }

        double lakeWL = MacroHydro.nearWetLakeLevel(x, z);
        if (Double.isFinite(lakeWL)) {
            zScour = Math.max(zScour, lakeWL + 1.8);
        }
        double marshWL = MacroErosion.greatMarshWater(x, z, hBed);
        if (Double.isFinite(marshWL)) {
            zScour = Math.max(zScour, marshWL + 1.2);
        }

        double[] cg = MacroHydro.channelGeom(x, z);
        if (cg != null && cg[4] < 0.5 && Double.isFinite(cg[2])) {
            double edgeD = Math.max(0.0, cg[0] - Math.max(1.0, cg[1]));
            double dFlow = Math.max(1.0, Math.min(8.0, cg[3]));
            double floodRise = 1.4 + 0.75 * dFlow;
            double floodReach = Math.max(14.0, 2.2 * Math.max(1.0, cg[1]) + 10.0);
            double wFp = 1.0 - sstep01((edgeD - 0.65 * floodReach) / (0.80 * floodReach));
            if (wFp > 1e-4) {
                zScour = Math.max(zScour, cg[2] + floodRise * wFp + (edgeD < 2.0 ? 1.5 : 0.0));
            }
        } else {
            double nearR = MacroHydro.nearestRiverEdgeWithin(x, z, 28.0, true);
            if (nearR < 6.0) {
                zScour = Math.max(zScour, hBed + 1.0);
            }
        }

        double cEdge = com.wegener.erosion.Drainage.creekSignedEdgeDistance(x, z);
        if (cEdge < 14.0) {
            double cWL = com.wegener.erosion.Drainage.creekReferenceLevel(x, z);
            if (Double.isFinite(cWL)) {
                double wC = 1.0 - sstep01((cEdge - 4.0) / 10.0);
                if (wC > 1e-4) {
                    zScour = Math.max(zScour, cWL + 1.6 * wC + (cEdge < 1.5 ? 1.5 : 0.0));
                }
            }
        }

        // 局部静水湖塘/喀斯特溶潭/牛轭湖/火山口湖/海岸拍岸浪蚀基准（覆盖所有 Drainage/WaterFill 实测淹没水体）
        int ix0 = (int) Math.floor(x), iz0 = (int) Math.floor(z);
        final int[] swashRadii = {1, 3, 5};
        for (int r : swashRadii) {
            double wShore = 1.0 - sstep01((r - 1.5) / 5.5);
            if (wShore <= 1e-4) continue;
            for (int d = 0; d < 4; d++) {
                int qx = ix0 + (d == 0 ? r : d == 1 ? -r : 0);
                int qz = iz0 + (d == 2 ? r : d == 3 ? -r : 0);
                double qh = MacroErosion.finalHeight(qx, qz);
                int wt = WaterFill.topForBed(qx, qz, qh, true);
                int ws = WaterFill.columnSeaOrInlandTop(qx, qz, qh, 63);
                int wMax = wt != WaterFill.NONE ? Math.max(wt, ws) : ws;
                if (wMax != WaterFill.NONE) {
                    zScour = Math.max(zScour, (wMax + 1.0) + 2.4 * wShore);
                }
            }
        }
        return zScour;
    }

    private static TerracePath buildTerracePath(long seed, double ventX, double ventZ, double initDx, double initDz,
                                                double cx, double cz, double plateauR,
                                                boolean isCarb, boolean isRift, double carbScore, long siteSeed) {
        double ds = 10.0;
        double uLen = h01(siteSeed ^ 0x51A7E1L, (long) Math.round(ventX), (long) Math.round(ventZ));
        double maxLen = isCarb
            ? (78.0 + 72.0 * sstep01((carbScore - CARB_SUBSTRATE_MIN) / 0.50))
            : (42.0 + 34.0 * uLen);
        int maxSteps = 16;

        double[] tX = new double[maxSteps + 1];
        double[] tZ = new double[maxSteps + 1];
        double[] tH = new double[maxSteps + 1];
        double[] tS = new double[maxSteps + 1];

        double px = ventX, pz = ventZ;
        double curH = MacroErosion.finalHeight(px, pz);
        double scour0 = hydroScourStage(px, pz, curH);
        double minHead = isCarb ? 7.5 : 4.5;
        if (curH < scour0 + minHead) return null;
        int iVx = (int) Math.floor(px), iVz = (int) Math.floor(pz);
        if (WaterFill.isSubmergedColumn(iVx, iVz, curH)
                || WaterFill.lavaTopForBed(iVx, iVz, curH) != WaterFill.NONE
                || !Double.isNaN(MacroHydro.waterLevel(px, pz))
                || !Double.isNaN(MacroHydro.lakeWaterLevel(px, pz))) {
            return null;
        }

        double dLen0 = Math.max(1e-6, Math.hypot(initDx, initDz));
        double prevDx = initDx / dLen0, prevDz = initDz / dLen0;
        tX[0] = px; tZ[0] = pz; tH[0] = curH; tS[0] = 0.0;
        int pts = 1;
        int flatRun = 0;

        for (int step = 0; step < maxSteps; step++) {
            if (tS[pts - 1] >= maxLen) break;
            double bestH = curH, bestUx = 0.0, bestUz = 0.0;
            boolean foundDown = false;
            for (int d = 0; d < 8; d++) {
                double da = 2.0 * Math.PI * d / 8.0;
                double ux = Math.cos(da), uz = Math.sin(da);
                double nh = MacroErosion.finalHeight(px + ds * ux, pz + ds * uz);
                if (nh < bestH) {
                    bestH = nh;
                    bestUx = ux;
                    bestUz = uz;
                    foundDown = true;
                }
            }
            if (!foundDown) break;
            double mx = 0.68 * bestUx + 0.32 * prevDx;
            double mz = 0.68 * bestUz + 0.32 * prevDz;
            if (!isRift) {
                double rxOut = px - cx, rzOut = pz - cz;
                double rl = Math.hypot(rxOut, rzOut);
                if (rl > 1e-6) {
                    mx += 0.12 * (rxOut / rl);
                    mz += 0.12 * (rzOut / rl);
                }
            }
            double ml = Math.hypot(mx, mz);
            if (ml < 1e-6) break;
            mx /= ml; mz /= ml;

            double nx = px + ds * mx, nz = pz + ds * mz;
            double nhActual = MacroErosion.finalHeight(nx, nz);
            double scourN = hydroScourStage(nx, nz, nhActual);
            if (nhActual <= scourN + 1.0 || nhActual > curH + 0.4 || (curH - nhActual) > 0.72 * ds) break;
            if ((curH - nhActual) < 0.03 * ds) {
                if (++flatRun >= 2) break;
            } else {
                flatRun = 0;
            }
            int ix = (int) Math.floor(nx), iz = (int) Math.floor(nz);
            if (WaterFill.isSubmergedColumn(ix, iz, nhActual)
                    || WaterFill.lavaTopForBed(ix, iz, nhActual) != WaterFill.NONE
                    || !Double.isNaN(MacroHydro.waterLevel(nx, nz))
                    || !Double.isNaN(MacroHydro.lakeWaterLevel(nx, nz))) {
                break;
            }
            if (!isRift) {
                double[] cNext = MacroTerrain.calderaAt(nx, nz);
                double nRe = cNext != null ? cNext[1] : (Math.hypot(nx - cx, nz - cz) / (MacroTerrain.CAL_RC * plateauR));
                if (nRe > 1.92) break;
            }
            tX[pts] = nx; tZ[pts] = nz; tH[pts] = nhActual; tS[pts] = tS[pts - 1] + ds;
            pts++;
            px = nx; pz = nz; curH = nhActual; prevDx = mx; prevDz = mz;
        }

        if (pts < 3) return null;
        double totalLen = tS[pts - 1];
        double minReqLen = isRift ? 26.0 : (isCarb ? 36.0 : 24.0);
        if (totalLen < minReqLen) return null;
        double avgSlope = (tH[0] - tH[pts - 1]) / totalLen;
        if (isRift) {
            if (avgSlope < 0.055 || avgSlope > 0.58) return null;
        } else if (isCarb) {
            if (avgSlope < 0.06 || avgSlope > 0.58) return null;
        } else {
            if (avgSlope < 0.04 || avgSlope > 0.42) return null;
        }

        double[] xs = Arrays.copyOf(tX, pts);
        double[] zs = Arrays.copyOf(tZ, pts);
        double[] hs = Arrays.copyOf(tH, pts);
        double[] cumS = Arrays.copyOf(tS, pts);
        double[] widths = new double[pts];
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;

        for (int k = 0; k < pts; k++) {
            double dxT = (k == pts - 1) ? (xs[k] - xs[k - 1]) : (k == 0 ? xs[1] - xs[0] : xs[k + 1] - xs[k - 1]);
            double dzT = (k == pts - 1) ? (zs[k] - zs[k - 1]) : (k == 0 ? zs[1] - zs[0] : zs[k + 1] - zs[k - 1]);
            double tl = Math.max(1e-6, Math.hypot(dxT, dzT));
            double pnx = -dzT / tl, pnz = dxT / tl;
            double hL24 = MacroErosion.finalHeight(xs[k] + 24.0 * pnx, zs[k] + 24.0 * pnz);
            double hR24 = MacroErosion.finalHeight(xs[k] - 24.0 * pnx, zs[k] - 24.0 * pnz);
            double hSideRise = 0.5 * (Math.max(0.0, hL24 - hs[k]) + Math.max(0.0, hR24 - hs[k]));
            double valleyConf = sstep01(1.0 - (hSideRise - 1.5) / 8.5);
            double sFrac = cumS[k] / totalLen;
            double baseHw = isCarb
                ? (9.5 + (5.5 + 15.0 * valleyConf) * Math.pow(sFrac, 0.70))
                : (7.5 + (3.5 + 7.5 * valleyConf) * Math.pow(sFrac, 0.70));
            double fbK = hs[k] - hydroScourStage(xs[k], zs[k], hs[k]);
            double wFb = sstep01((fbK - 0.5) / 5.0);
            double chemFracK = cumS[k] / Math.max(1.0, maxLen);
            double distTaper = 1.0 - 0.45 * sstep01((chemFracK - 0.55) / 0.45);
            double endTaper = 1.0 - 0.35 * sstep01((sFrac - 0.72) / 0.28);
            double hw = baseHw * distTaper * endTaper * (0.35 + 0.65 * wFb);
            widths[k] = hw;
            double pad = hw * 1.35 + 18.0;
            minX = Math.min(minX, xs[k] - pad);
            maxX = Math.max(maxX, xs[k] + pad);
            minZ = Math.min(minZ, zs[k] - pad);
            maxZ = Math.max(maxZ, zs[k] + pad);
        }
        return new TerracePath(xs[0], zs[0], hs[0], xs, zs, hs, widths, cumS, totalLen, maxLen,
            isCarb, isRift, siteSeed, minX, maxX, minZ, maxZ);
    }

    /** 破火山口外环断裂阶地（灰岩基盘出真钙华，纯硅质火山出低缓硅华台地）。 */
    public static TerracePath[] calderaTerraces(long seed, double cx, double cz, double plateauR) {
        State st = stateFor(seed);
        long key = Double.doubleToLongBits(cx) * 31L + Double.doubleToLongBits(cz);
        TerracePath[] cached = st.calderaTerraces.get(key);
        if (cached != null) return cached;

        double[] hs = new double[OUT_N];
        double[] ventX = new double[OUT_N], ventZ = new double[OUT_N];
        for (int k = 0; k < OUT_N; k++) {
            double a = 2.0 * Math.PI * k / OUT_N, ca = Math.cos(a), sa = Math.sin(a);
            double r = OUT_RE * MacroTerrain.CAL_RC * plateauR;
            double[] c0 = MacroTerrain.calderaAt(cx + r * ca, cz + r * sa);
            if (c0 != null && c0[1] > 0) r *= OUT_RE / c0[1];
            double px = cx + r * ca, pz = cz + r * sa;
            ventX[k] = px; ventZ[k] = pz;
            hs[k] = MacroErosion.finalHeight(px, pz);
        }
        List<int[]> mins = new ArrayList<>();
        for (int k = 0; k < OUT_N; k++) {
            boolean low = true;
            for (int d = 1; d <= 3 && low; d++) {
                low = hs[k] < hs[(k + d) % OUT_N] && hs[k] < hs[(k - d + OUT_N) % OUT_N];
            }
            if (low) mins.add(new int[]{k});
        }
        mins.sort((p, q) -> Double.compare(hs[p[0]], hs[q[0]]));

        List<TerracePath> list = new ArrayList<>(3);
        for (int m = 0; m < mins.size() && list.size() < 3; m++) {
            int k0 = mins.get(m)[0];
            double a0 = 2.0 * Math.PI * k0 / OUT_N;
            double vx = ventX[k0], vz = ventZ[k0];
            double ca0 = Math.cos(a0), sa0 = Math.sin(a0);
            double buriedCarb = 0.5 * (Relief.buriedCarbonateSubstrateAt(vx, vz)
                + Relief.buriedCarbonateSubstrateAt(vx + 32.0 * ca0, vz + 32.0 * sa0));
            boolean isCarb = buriedCarb >= CARB_SUBSTRATE_MIN;
            long siteSeed = seed ^ ((long) Math.round(vx) * 0x9E3779B97F4A7C15L) ^ ((long) Math.round(vz) * 0xC2B2AE3D27D4EB4FL);
            TerracePath tp = buildTerracePath(seed, vx, vz, ca0, sa0, cx, cz, plateauR, isCarb, false, buriedCarb, siteSeed);
            if (tp != null) list.add(tp);
        }
        TerracePath[] res = list.toArray(new TerracePath[0]);
        if (st.calderaTerraces.size() > 8_192) st.calderaTerraces.clear();
        TerracePath[] prev = st.calderaTerraces.putIfAbsent(key, res);
        return prev != null ? prev : res;
    }

    private static TerracePath riftTerraceCell(State st, long seed, int gx, int gz) {
        long key = ((long) gx << 32) ^ (gz & 0xFFFFFFFFL);
        TerracePath cached = st.riftTerraces.get(key);
        if (cached != null) return cached == NO_TERRACE_PATH ? null : cached;

        TerracePath built = NO_TERRACE_PATH;
        if (h01(seed ^ 0x9A30CC1L, gx, gz) < 0.55) {
            for (int attempt = 0; attempt < 8 && built == NO_TERRACE_PATH; attempt++) {
                int qx = attempt & 3, qz = attempt >> 2;
                double uX = h01(seed ^ (0x9A30CC2L + attempt * 0x101L), gx, gz);
                double uZ = h01(seed ^ (0x9A30CC3L + attempt * 0x101L), gx, gz);
                double vx = (gx + 0.25 * qx + 0.05 + 0.15 * uX) * RIFT_TR_CELL;
                double vz = (gz + 0.5 * qz + 0.10 + 0.30 * uZ) * RIFT_TR_CELL;
                if (MacroTerrain.calderaAt(vx, vz) == null && !MacroTerrain.inActiveVolcanoCore(vx, vz, 48.0)) {
                    double[] rg = Relief.geology(vx, vz);
                    if (rg[7] >= 2.5 && rg[8] >= 0.52) {
                        double carb = Geology.at(vx, vz)[Geology.CARBONATE];
                        if (carb >= 0.28) {
                            double h0 = MacroErosion.finalHeight(vx, vz);
                            if (h0 >= 70.0) {
                                double bestH = h0, bestUx = 1.0, bestUz = 0.0;
                                for (int d = 0; d < 8; d++) {
                                    double da = 2.0 * Math.PI * d / 8.0;
                                    double ux = Math.cos(da), uz = Math.sin(da);
                                    double nh = MacroErosion.finalHeight(vx + 10.0 * ux, vz + 10.0 * uz);
                                    if (nh < bestH) { bestH = nh; bestUx = ux; bestUz = uz; }
                                }
                                double slope0 = (h0 - bestH) / 10.0;
                                if (slope0 >= 0.07 && slope0 <= 0.55) {
                                    long siteSeed = seed ^ ((long) gx * 0x9E3779B97F4A7C15L) ^ ((long) gz * 0xC2B2AE3D27D4EB4FL) ^ (attempt * 0x517CC1B727220A95L);
                                    TerracePath tp = buildTerracePath(seed, vx, vz, bestUx, bestUz, 0, 0, 1,
                                        true, true, carb, siteSeed);
                                    if (tp != null) built = tp;
                                }
                            }
                        }
                    }
                }
            }
        }
        if (st.riftTerraces.size() > 16_384) st.riftTerraces.clear();
        TerracePath prev = st.riftTerraces.putIfAbsent(key, built);
        TerracePath out = prev != null ? prev : built;
        return out == NO_TERRACE_PATH ? null : out;
    }

    /** 查询包围盒内的大陆裂谷碳酸盐钙华梯田路径。 */
    public static List<TerracePath> riftTerracesNear(long seed, double minX, double minZ, double maxX, double maxZ) {
        State st = stateFor(seed);
        int gx0 = Math.floorDiv((int) Math.floor(minX - 180.0), RIFT_TR_CELL);
        int gx1 = Math.floorDiv((int) Math.ceil(maxX + 180.0), RIFT_TR_CELL);
        int gz0 = Math.floorDiv((int) Math.floor(minZ - 180.0), RIFT_TR_CELL);
        int gz1 = Math.floorDiv((int) Math.ceil(maxZ + 180.0), RIFT_TR_CELL);
        List<TerracePath> out = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                TerracePath tp = riftTerraceCell(st, seed, gx, gz);
                if (tp == null) continue;
                if (maxX < tp.minX() || minX > tp.maxX() || maxZ < tp.minZ() || minZ > tp.maxZ()) continue;
                if (out == null) out = new ArrayList<>(2);
                out.add(tp);
            }
        }
        return out == null ? List.of() : out;
    }

    private static double[] pathPointAtS(TerracePath p, double s) {
        int n = p.xs().length;
        if (s <= 0.0) {
            double dx = p.xs()[1] - p.xs()[0], dz = p.zs()[1] - p.zs()[0];
            double dl = Math.max(1e-6, Math.hypot(dx, dz));
            return new double[]{p.xs()[0], p.zs()[0], p.widths()[0], dx / dl, dz / dl};
        }
        if (s >= p.totalLen()) {
            double dx = p.xs()[n - 1] - p.xs()[n - 2], dz = p.zs()[n - 1] - p.zs()[n - 2];
            double dl = Math.max(1e-6, Math.hypot(dx, dz));
            return new double[]{p.xs()[n - 1], p.zs()[n - 1], p.widths()[n - 1], dx / dl, dz / dl};
        }
        for (int k = 0; k < n - 1; k++) {
            if (s <= p.cumS()[k + 1] + 1e-6) {
                double segLen = Math.max(1e-6, p.cumS()[k + 1] - p.cumS()[k]);
                double u = Math.max(0.0, Math.min(1.0, (s - p.cumS()[k]) / segLen));
                double dx = p.xs()[k + 1] - p.xs()[k], dz = p.zs()[k + 1] - p.zs()[k];
                return new double[]{
                    p.xs()[k] + u * dx,
                    p.zs()[k] + u * dz,
                    p.widths()[k] + u * (p.widths()[k + 1] - p.widths()[k]),
                    dx / segLen,
                    dz / segLen
                };
            }
        }
        return new double[]{p.xs()[n - 1], p.zs()[n - 1], p.widths()[n - 1], 1.0, 0.0};
    }

    /** 评估列 (x, z) 落入哪条地热阶地路径并计算叠瓦新月池瓣全局标高。out12 = {zoneKind, L, isCarb, sFrac, dLobe, distVent, fanR, isRift, ventH, normLat, flowAxisW, 0}。 */
    public static boolean evalTerraceColumn(long seed, int x, int z, double[] ca, double[] out12) {
        TerracePath[] candidates = null;
        List<TerracePath> riftList = null;
        if (ca != null && (int) ca[5] == MacroTerrain.CAL_YELLOWSTONE) {
            if (ca[1] < 1.04 || ca[1] > 2.05) return false;
            candidates = calderaTerraces(seed, ca[2], ca[3], ca[4]);
        } else if (ca == null) {
            double[] rg = Relief.geology(x, z);
            if (rg[7] < 1.0 || rg[8] < 0.45) return false;
            riftList = riftTerracesNear(seed, x - 4.0, z - 4.0, x + 4.0, z + 4.0);
        } else {
            return false;
        }

        TerracePath bestPath = null;
        double bestFanR = Double.POSITIVE_INFINITY;
        double bestS = 0.0, bestLat = 0.0, bestHw = 10.0, bestTx = 1.0, bestTz = 0.0, bestPathH = 64.0;

        int nCand = candidates != null ? candidates.length : riftList.size();
        for (int ci = 0; ci < nCand; ci++) {
            TerracePath tp = candidates != null ? candidates[ci] : riftList.get(ci);
            if (x < tp.minX() || x > tp.maxX() || z < tp.minZ() || z > tp.maxZ()) continue;
            double[] xs = tp.xs(), zs = tp.zs(), hs = tp.hs(), widths = tp.widths(), cumS = tp.cumS();
            int n = xs.length;
            double minD2 = Double.POSITIVE_INFINITY, pS = 0.0, pLat = 0.0, pHw = widths[0], pTx = 1.0, pTz = 0.0, pH = hs[0];
            for (int k = 0; k < n - 1; k++) {
                double ax = xs[k], az = zs[k], dx = xs[k + 1] - ax, dz = zs[k + 1] - az;
                double sLen = Math.hypot(dx, dz);
                double l2 = sLen * sLen;
                double rawU = l2 > 1e-9 ? ((x - ax) * dx + (z - az) * dz) / l2 : 0.0;
                double u = Math.max(0.0, Math.min(1.0, rawU));
                double px = ax + u * dx, pz = az + u * dz;
                double d2 = (x - px) * (x - px) + (z - pz) * (z - pz);
                if (d2 < minD2) {
                    minD2 = d2;
                    pS = cumS[k] + u * sLen;
                    pTx = dx / sLen;
                    pTz = dz / sLen;
                    double pNx = -pTz, pNz = pTx;
                    pLat = (x - px) * pNx + (z - pz) * pNz;
                    pHw = widths[k] + u * (widths[k + 1] - widths[k]);
                    pH = hs[k] + u * (hs[k + 1] - hs[k]);
                }
            }
            double dHead = Math.hypot(x - tp.ventX(), z - tp.ventZ());
            double hwEff = pS <= 1e-3 ? tp.widths()[0] : pHw;
            double latNorm = Math.sqrt(minD2) / Math.max(4.0, hwEff);
            double tailOvershoot = Math.max(0.0, pS - tp.totalLen());
            double baseR = (pS <= 1e-3 && dHead < Math.sqrt(minD2))
                ? (dHead / Math.max(4.0, tp.widths()[0]))
                : Math.hypot(latNorm, tailOvershoot / Math.max(6.0, 0.55 * hwEff));
            double headUpslope = ((x - tp.ventX()) * pTx + (z - tp.ventZ()) * pTz);
            if (headUpslope < -4.0) baseR = Math.max(baseR, (-headUpslope) / 6.0);
            if (baseR < bestFanR) {
                bestFanR = baseR;
                bestPath = tp;
                bestS = pS;
                bestLat = pLat;
                bestHw = hwEff;
                bestTx = pTx;
                bestTz = pTz;
                bestPathH = pH;
            }
        }
        if (bestPath == null) return false;

        double hHere = MacroErosion.finalHeight(x, z);
        double zScour = hydroScourStage(x, z, hHere);
        if (hHere <= zScour || WaterFill.isSubmergedColumn(x, z, hHere)) return false;

        double dhRel = hHere - bestPathH;
        if (dhRel > 2.2) return false;
        double freeboard = hHere - zScour;
        double edgeWob = 0.14 * (vnoise(seed ^ 0x7EA8L, x, z, 26.0) - 0.5);
        double dropPush = dhRel < -2.8 ? 0.42 * sstep01((-2.8 - dhRel) / 2.4) : 0.0;
        double climbPush = dhRel > 0.8 ? 0.35 * sstep01((dhRel - 0.8) / 1.4) : 0.0;
        double fbPush = freeboard < 4.5 ? 0.38 * sstep01((4.5 - freeboard) / 4.5) : 0.0;
        double fanR = bestFanR + edgeWob + dropPush + climbPush + fbPush;
        if (fanR > 1.15) return false;

        boolean isCarb = bestPath.isCarbonate();
        double distVent = Math.hypot(x - bestPath.ventX(), z - bestPath.ventZ());
        double ventR = isCarb ? 4.5 : 3.5;
        double sFrac = Math.max(0.0, Math.min(1.0, bestS / Math.max(1.0, bestPath.totalLen())));
        double normLat = Math.abs(bestLat) / Math.max(4.0, bestHw);
        double flowAxisW = Math.exp(-sq(normLat / 0.42)) * (0.55 + 0.45 * vnoise(bestPath.siteSeed() ^ 0x410BL, x, z, 12.0));

        int ventCapY = Math.min(446, (int) Math.ceil(bestPath.ventH()) + 2);
        if (distVent <= ventR && freeboard >= 4.0) {
            out12[0] = 2.0;
            out12[1] = ventCapY;
            out12[2] = isCarb ? 1.0 : 0.0;
            out12[3] = sFrac;
            out12[4] = distVent / ventR;
            out12[5] = distVent;
            out12[6] = fanR;
            out12[7] = bestPath.isRift() ? 1.0 : 0.0;
            out12[8] = bestPath.ventH();
            out12[9] = normLat;
            out12[10] = flowAxisW;
            out12[11] = 0.0;
            return true;
        }

        if (fanR > 0.86 || freeboard < 1.8) {
            if (freeboard <= 0.35 || dhRel > 1.5 || dhRel < -4.2) return false;
            out12[0] = 0.0;
            out12[1] = Math.floor(hHere);
            out12[2] = isCarb ? 1.0 : 0.0;
            out12[3] = sFrac;
            out12[4] = 1.0;
            out12[5] = distVent;
            out12[6] = fanR;
            out12[7] = bestPath.isRift() ? 1.0 : 0.0;
            out12[8] = bestPath.ventH();
            out12[9] = normLat;
            out12[10] = flowAxisW;
            out12[11] = 0.0;
            return true;
        }

        // 活跃阶地：顺坡错落叠瓦新月池瓣
        double du = isCarb ? 7.5 : 9.0;
        double dv = isCarb ? 10.5 : 12.0;
        long sSeed = bestPath.siteSeed();
        int iu0 = (int) Math.floor(bestS / du);
        double bestScore = Double.POSITIVE_INFINITY;
        double winUc = bestS, winVc = bestLat;
        for (int di = -1; di <= 1; di++) {
            int iu = iu0 + di;
            if (iu < 0) continue;
            double rowShift = (iu & 1) * 0.5;
            int iv0 = (int) Math.floor(bestLat / dv - rowShift);
            for (int dj = -1; dj <= 1; dj++) {
                int iv = iv0 + dj;
                double ju = (h01(sSeed ^ 0x10B1L, iu, iv) - 0.5) * 0.44;
                double jv = (h01(sSeed ^ 0x10B2L, iu, iv) - 0.5) * 0.48;
                double uc = (iu + 0.5 + ju) * du;
                double vc = (iv + rowShift + 0.5 + jv) * dv;
                double dsU = bestS - uc;
                double dsV = bestLat - vc;
                double normU = dsU > 0.0 ? dsU / (0.64 * du) : dsU / (0.50 * du);
                double normV = dsV / (0.58 * dv);
                double wobble = 0.14 * (vnoise(sSeed ^ 0x10B3L, x, z, 11.0) - 0.5);
                double score = Math.sqrt(normU * normU + normV * normV) + wobble;
                if (score < bestScore) {
                    bestScore = score;
                    winUc = uc;
                    winVc = vc;
                }
            }
        }

        double clampedUc = Math.max(0.0, Math.min(bestPath.totalLen(), winUc));
        double[] cPt = pathPointAtS(bestPath, clampedUc);
        double cNx = -cPt[4], cNz = cPt[3];
        double clampedVc = Math.max(-0.85 * cPt[2], Math.min(0.85 * cPt[2], winVc));
        double wxC = cPt[0] + clampedVc * cNx;
        double wzC = cPt[1] + clampedVc * cNz;
        double hCenter = MacroErosion.finalHeight(wxC, wzC);
        double hFront = MacroErosion.finalHeight(wxC + 0.55 * du * cPt[3], wzC + 0.55 * du * cPt[4]);

        double chemFracC = Math.max(0.0, Math.min(1.0, clampedUc / Math.max(1.0, bestPath.maxChemLen())));
        double normLatC = Math.abs(winVc) / Math.max(4.0, cPt[2]);
        double fbScale = sstep01((freeboard - 1.5) / 4.0);
        double lLobe;
        if (isCarb) {
            double buildLift = (1.5 + 1.5 * (1.0 - sstep01(chemFracC)) * (1.0 - sstep01((normLatC - 0.45) / 0.45))) * fbScale;
            lLobe = Math.round(Math.max(hCenter + 0.8, hFront + buildLift));
        } else {
            lLobe = Math.round(Math.max(hCenter, hFront + 0.6 * fbScale));
        }
        lLobe = Math.max(Math.ceil(zScour + 1.5), Math.min((double) ventCapY, Math.min(446.0, lLobe)));

        if (hHere > lLobe + 2.2) return false;
        int zoneKind = 1;
        if (lLobe > hHere + 4.5) {
            if (freeboard >= 1.2 && dhRel >= -4.0) {
                zoneKind = 0;
            } else {
                return false;
            }
        }

        out12[0] = zoneKind;
        out12[1] = lLobe;
        out12[2] = isCarb ? 1.0 : 0.0;
        out12[3] = sFrac;
        out12[4] = Math.min(1.0, bestScore / 0.85);
        out12[5] = distVent;
        out12[6] = fanR;
        out12[7] = bestPath.isRift() ? 1.0 : 0.0;
        out12[8] = bestPath.ventH();
        out12[9] = normLat;
        out12[10] = flowAxisW;
        out12[11] = 0.0;
        return true;
    }

    /** 兼容旧签名：0.5..1.0 为活跃阶地，0.20..0.50 为外缘干钙华/硅华裙。 */
    public static double travertineZone(long seed, double x, double z, double[] ca) {
        double[] tmp = new double[12];
        if (!evalTerraceColumn(seed, (int) Math.floor(x), (int) Math.floor(z), ca, tmp)) return 0.0;
        int kind = (int) tmp[0];
        double fanR = tmp[6];
        if (kind >= 1) {
            return Math.min(1.0, 0.52 + 0.48 * Math.max(0.0, 1.0 - fanR / 0.86));
        }
        return Math.max(0.0, 0.48 * (1.0 - Math.max(0.0, (fanR - 0.86) / 0.29)));
    }

    /** 旧签名兼容方法：供外部探针/工具只读查看破火山口外坡折线。 */
    static double[][] outflowPaths(long seed, double cx, double cz, double plateauR) {
        TerracePath[] tps = calderaTerraces(seed, cx, cz, plateauR);
        double[][] out = new double[tps.length][];
        for (int i = 0; i < tps.length; i++) {
            int n = tps[i].xs().length;
            double[] arr = new double[n * 2];
            for (int k = 0; k < n; k++) {
                arr[2 * k] = tps[i].xs()[k];
                arr[2 * k + 1] = tps[i].zs()[k];
            }
            out[i] = arr;
        }
        return out;
    }

    // ===== 工具 =====

    static double sq(double v) { return v * v; }

    static double sstep01(double t) { t = Math.max(0, Math.min(1, t)); return t * t * (3 - 2 * t); }

    /** 平滑值噪声 0..1（同区块生成器 vnoise）。 */
    static double vnoise(long seed, double x, double z, double wl) {
        double fx = x / wl, fz = z / wl;
        long i = (long) Math.floor(fx), j = (long) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        tx = tx * tx * (3 - 2 * tx); tz = tz * tz * (3 - 2 * tz);
        double a = h01(seed, i, j), b = h01(seed, i + 1, j), c = h01(seed, i, j + 1), d = h01(seed, i + 1, j + 1);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    static double h01(long seed, long i, long j) {
        long h = seed + i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
        return ((h >>> 11) & 0xFFFFF) / (double) 0x100000;
    }
}
