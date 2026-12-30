package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;

import static com.wegener.terrain.GeologyGrid64.FaultKernel;
import static com.wegener.terrain.GeologyGrid64.GEO;
import static com.wegener.terrain.GeologyGrid64.GEO17_TABLE_PRE_W;
import static com.wegener.terrain.GeologyGrid64.IDX_ARID;
import static com.wegener.terrain.GeologyGrid64.IDX_BOUNDARY_DIST;
import static com.wegener.terrain.GeologyGrid64.IDX_BR;
import static com.wegener.terrain.GeologyGrid64.IDX_CARBONATE;
import static com.wegener.terrain.GeologyGrid64.IDX_CRAT;
import static com.wegener.terrain.GeologyGrid64.IDX_CRUST;
import static com.wegener.terrain.GeologyGrid64.IDX_DENUD_FLAGS;
import static com.wegener.terrain.GeologyGrid64.IDX_H_NODE;
import static com.wegener.terrain.GeologyGrid64.IDX_K;
import static com.wegener.terrain.GeologyGrid64.IDX_MTN;
import static com.wegener.terrain.GeologyGrid64.IDX_PRECIP;
import static com.wegener.terrain.GeologyGrid64.IDX_RIFT;
import static com.wegener.terrain.GeologyGrid64.IDX_SED;
import static com.wegener.terrain.GeologyGrid64.IDX_TABLE_PRE_W;
import static com.wegener.terrain.GeologyGrid64.IDX_TEMP;
import static com.wegener.terrain.GeologyGrid64.IDX_VOLC;
import static com.wegener.terrain.GeologyGrid64.KarstFrame;
import static com.wegener.terrain.GeologyGrid64.Memo;
import static com.wegener.terrain.GeologyGrid64.RawGeo;
import static com.wegener.terrain.GeologyGrid64.State;
import static com.wegener.terrain.GeologyGrid64.bilerpNode;
import static com.wegener.terrain.GeologyGrid64.cellRawPreFlags;
import static com.wegener.terrain.GeologyGrid64.fbm;
import static com.wegener.terrain.GeologyGrid64.geo;
import static com.wegener.terrain.GeologyGrid64.geoAt;
import static com.wegener.terrain.GeologyGrid64.geoCrustAndK;
import static com.wegener.terrain.GeologyGrid64.geoInto;
import static com.wegener.terrain.GeologyGrid64.hash;
import static com.wegener.terrain.GeologyGrid64.maxKFromRawGeo;
import static com.wegener.terrain.GeologyGrid64.maxTempUpperBound;
import static com.wegener.terrain.GeologyGrid64.memo;
import static com.wegener.terrain.GeologyGrid64.perlin;
import static com.wegener.terrain.GeologyGrid64.rawGeoAt;
import static com.wegener.terrain.GeologyGrid64.rawGeoNode;
import static com.wegener.terrain.GeologyGrid64.sstep;
import static com.wegener.terrain.GeologyGrid64.state;
import static com.wegener.terrain.GeologyGrid64.u01;

/**
 * 构造陡坎（正断层崖 / 克拉通陡崖 / 被动陆缘大断崖）、板块应力共轭节理喀斯特（内陆与海岸沉溺喀斯特）、
 * 帽岩完整度与桌山/方山崖壁掩膜协作者（从 {@link Relief} 拆出，与原实现逐位一致）。
 */
final class TectonicScarpsAndKarst {
    private TectonicScarpsAndKarst() {}

    // 阶段 1 喀斯特微地貌常量（峰林/溶蚀洼地游戏尺度代理，③）
    static final double KARST_CARB_LO = 0.25, KARST_CARB_HI = 0.58, KARST_P_LO = 0.34, KARST_P_HI = 0.62;
    static final double KARST_T_LO = 6.0, KARST_T_HI = 16.0, KARST_H_LO = 74.0, KARST_H_HI = 92.0;
    static final double KARST_MTN_LO = 35.0, KARST_MTN_HI = 95.0, KARST_FLOOR_MIN = 66.0;
    static final double KARST_PATCH_WL = 720, KARST_TOWER_WL = 92, KARST_TOWER_H = 32.0;
    static final double KARST_DOLINE_WL = 84, KARST_DOLINE_D = 15.0;
    private static final double KARST_FRAME_CELL = 512.0;

    static final double FAULT_H = 24, FAULT_WARP1_AMP = 160, FAULT_WARP1_WL = 420, FAULT_WARP2_AMP = 45, FAULT_WARP2_WL = 95;
    static final double FAULT_WL1 = 760, FAULT_W2_AMP = 0.14, FAULT_WL2 = 140, FAULT_W3_AMP = 0.05, FAULT_WL3 = 52;
    static final double FAULT_GABOR_CELL = 480.0, FAULT_GABOR_R = 590.0;

    static final double ESC_WARP_AMP = 130, ESC_WARP_WL = 480;
    static final double ESC_W1_AMP = 0.15, ESC_W1_WL = 1200, ESC_W2_AMP = 0.08, ESC_W2_WL = 150, ESC_W3_AMP = 0.025, ESC_W3_WL = 35;
    static final double ESC_REL_LO = 12, ESC_REL_HI = 25;
    static final double ESC_H = 34, ESC_GRAD = 0.0008;

    static final double GE_H = 52, GE_C = 0.655, GE_GRAD = 0.0005;
    static final double GE_HINT_LO = 20, GE_HINT_HI = 40;
    static final double GE_RETREAT = 320, GE_RETREAT_OFFSET = 10;
    static final double GE_W1_AMP = 0.040, GE_W1_WL = 600, GE_W2_AMP = 0.015, GE_W2_WL = 150, GE_W3_AMP = 0.008, GE_W3_WL = 50;

    // ===== 喀斯特共轭节理与帽岩完整度 =====

    /** 阶段 1 喀斯特基础权重：温暖湿润的碳酸盐台地/低山（排除高造山带）；单级最小融合。 */
    static double karstBaseWeight(double[] g, double h1) {
        if (h1 <= 62.0 || g[IDX_CARBONATE] <= KARST_CARB_LO || g[IDX_PRECIP] <= KARST_P_LO
                || g[IDX_TEMP] <= KARST_T_LO || g[IDX_MTN] >= KARST_MTN_HI) return 0.0;
        return Math.min(
            Math.min(sstep(KARST_CARB_LO, KARST_CARB_HI, g[IDX_CARBONATE]), sstep(KARST_P_LO, KARST_P_HI, g[IDX_PRECIP])),
            Math.min(sstep(KARST_T_LO, KARST_T_HI, g[IDX_TEMP]), 1.0 - sstep(KARST_MTN_LO, KARST_MTN_HI, g[IDX_MTN])));
    }

    private static KarstFrame karstFrame(State st, Memo m, long s, int ix, int iz) {
        if (m.kfSeed != s) {
            java.util.Arrays.fill(m.kfOk, false);
            m.kfSeed = s;
        }
        long key = HashKeys.of(ix, iz);
        int slot = (ix * 31 + iz) & 63;
        if (m.kfOk[slot] && m.kfk[slot] == key) return m.kfV[slot];
        KarstFrame kf = st.karstFrames.getByKey(key);
        if (kf == null || kf.seed != s) {
            double ox = ix * KARST_FRAME_CELL, oz = iz * KARST_FRAME_CELL;
            double gx = MacroTerrain.plateBoundaryDist(ox + 192.0, oz) - MacroTerrain.plateBoundaryDist(ox - 192.0, oz);
            double gz = MacroTerrain.plateBoundaryDist(ox, oz + 192.0) - MacroTerrain.plateBoundaryDist(ox, oz - 192.0);
            double ang = Math.hypot(gx, gz) > 8.0
                ? Math.atan2(gz, gx)
                : Math.PI * 2.0 * u01(hash(s ^ 0xCA470L, ix, iz));
            ang += (u01(hash(s ^ 0xCA471L, ix, iz)) - 0.5) * 0.24;
            double n1x = Math.cos(ang), n1z = Math.sin(ang);
            if (n1x < 0.0 || (n1x == 0.0 && n1z < 0.0)) { n1x = -n1x; n1z = -n1z; }
            double conjOff = (Math.PI / 3.0) + (u01(hash(s ^ 0xCA472L, ix, iz)) - 0.5) * 0.20;
            double ang2 = Math.atan2(n1z, n1x) + conjOff;
            double n2x = Math.cos(ang2), n2z = Math.sin(ang2);
            double ph1x = 19.3 * u01(hash(s ^ 0xCA473L, ix, iz));
            double ph1z = 19.3 * u01(hash(s ^ 0xCA474L, ix, iz));
            double ph2x = 19.3 * u01(hash(s ^ 0xCA475L, ix, iz));
            double ph2z = 19.3 * u01(hash(s ^ 0xCA476L, ix, iz));
            kf = new KarstFrame(s, ox, oz, n1x, n1z, n2x, n2z, ph1x, ph1z, ph2x, ph2z);
            if (st.karstFrames.getByKey(key) == null) {
                KarstFrame canonical = st.karstFrames.putIfAbsentAndGetByKey(key, kf);
                if (canonical != null && canonical.seed == s) kf = canonical;
                else st.karstFrames.putByKey(key, kf);
            } else {
                st.karstFrames.putByKey(key, kf);
            }
        }
        m.kfk[slot] = key;
        m.kfV[slot] = kf;
        m.kfOk[slot] = true;
        return kf;
    }

    /** 共享 2×2 板块应力共轭节理双线性采样核（供喀斯特节理溶蚀与帽岩完整度共用，逐位一致）。 */
    private static void sampleConjugateJointsInto(State st, Memo m, long s, double wx, double wz,
                                                  long salt1, long salt2,
                                                  double u1Scale, double v1Scale, double u2Scale, double v2Scale,
                                                  double amp, double[] out2) {
        double fx = wx / KARST_FRAME_CELL, fz = wz / KARST_FRAME_CELL;
        int ix0 = (int) Math.floor(fx), iz0 = (int) Math.floor(fz);
        double ux = sstep(0.0, 1.0, fx - ix0), uz = sstep(0.0, 1.0, fz - iz0);
        double w00 = (1.0 - ux) * (1.0 - uz), w10 = ux * (1.0 - uz);
        double w01 = (1.0 - ux) * uz, w11 = ux * uz;
        double invNorm = 1.0 / Math.sqrt(w00 * w00 + w10 * w10 + w01 * w01 + w11 * w11);

        double p1 = 0.0, p2 = 0.0;
        for (int cj = 0; cj <= 1; cj++) {
            for (int ci = 0; ci <= 1; ci++) {
                double w = (cj == 0 ? (ci == 0 ? w00 : w10) : (ci == 0 ? w01 : w11));
                if (w <= 1e-9) continue;
                KarstFrame kf = karstFrame(st, m, s, ix0 + ci, iz0 + cj);
                double dx = wx - kf.ox, dz = wz - kf.oz;
                double u1 = dx * kf.n1x + dz * kf.n1z;
                double v1 = -dx * kf.n1z + dz * kf.n1x;
                double u2 = dx * kf.n2x + dz * kf.n2z;
                double v2 = -dx * kf.n2z + dz * kf.n2x;
                p1 += w * perlin(m, s ^ salt1, u1 / u1Scale + kf.ph1x, v1 / v1Scale + kf.ph1z);
                p2 += w * perlin(m, s ^ salt2, u2 / u2Scale + kf.ph2x, v2 / v2Scale + kf.ph2z);
            }
        }
        p1 *= amp * invNorm;
        p2 *= amp * invNorm;
        out2[0] = Math.sqrt(p1 * p1 + 0.0036) - 0.06;
        out2[1] = Math.sqrt(p2 * p2 + 0.0036) - 0.06;
    }

    /**
     * 第一性原理板块应力共轭节理溶蚀网络：
     * 向 {@code out3} 写入 {@code {d1(距主节理距离), d2(距共轭节理距离), solBias(区域灰岩纯度/溶蚀偏置)}}。
     */
    private static void karstConjugateFracturesInto(long s, double x, double z, double[] out3) {
        State st = state();
        Memo m = memo(st);
        double wx = x + 24.0 * fbm(s ^ 0xCA453L, x, z, 190.0, 2, 0.5)
                      + 8.0 * fbm(s ^ 0xCA455L, x, z, 68.0, 2, 0.5);
        double wz = z + 24.0 * fbm(s ^ 0xCA454L, x, z, 190.0, 2, 0.5)
                      + 8.0 * fbm(s ^ 0xCA456L, x, z, 68.0, 2, 0.5);
        sampleConjugateJointsInto(st, m, s, wx, wz, 0xCA481L, 0xCA482L,
            86.0, 225.0, 92.0, 240.0, 2.60, out3);
        out3[2] = fbm(s ^ 0xCA461L, wx, wz, 220.0, 2, 0.5);
    }

    /** 第一性原理统一帽岩完整度场 ∈ [0, 1]。 */
    static double caprockIntegrity(long seed, double x, double z, double volc) {
        State st = state();
        Memo m = memo(st);
        double wx = x + 15.0 * perlin(m, seed ^ 0xCA9F11L, x / 165.0, z / 165.0)
                      + 4.5 * perlin(m, seed ^ 0xCA9F12L, x / 54.0, z / 54.0);
        double wz = z + 15.0 * perlin(m, seed ^ 0xCA9F13L, x / 165.0, z / 165.0)
                      + 4.5 * perlin(m, seed ^ 0xCA9F14L, x / 54.0, z / 54.0);
        double[] d12 = m.st2;
        sampleConjugateJointsInto(st, m, seed, wx, wz, 0xCA9F81L, 0xCA9F82L,
            74.0, 195.0, 84.0, 215.0, 2.65, d12);
        double d1 = d12[0], d2 = d12[1];
        double dJoint = Math.max(0.0, 0.5 * (d1 + d2 - Math.sqrt((d1 - d2) * (d1 - d2) + 0.0064)));
        double blockVar = perlin(m, seed ^ 0xCA9F15L, wx / 260.0, wz / 260.0);
        double jointIntact = sstep(0.05, 0.42, dJoint + 0.08 * blockVar);
        double basaltBoost = volc > 0.10 ? (0.30 * sstep(0.10, 0.50, volc) * sstep(0.03, 0.20, dJoint)) : 0.0;
        double v = jointIntact * (1.0 - 0.14 * sstep(0.25, -0.35, blockVar)) + basaltBoost;
        return v <= 0.0 ? 0.0 : (v >= 1.0 ? 1.0 : v);
    }

    /** 化学溶蚀成熟度 M ∈ [0, 1]。 */
    private static double karstMaturity(long s, double x, double z, double[] g, double h1, double baseFloor, double coastW) {
        double carbW = sstep(KARST_CARB_LO, KARST_CARB_HI, g[IDX_CARBONATE]);
        double acidFlux = sstep(KARST_P_LO, 0.72, g[IDX_PRECIP]) * sstep(KARST_T_LO, 21.0, g[IDX_TEMP]);
        double head = Math.max(0.0, h1 - baseFloor);
        double headReady = sstep(2.0, 14.0, head);
        double baseProx = 0.34 + 0.66 * Math.max(coastW, 1.0 - sstep(84.0, 118.0, h1));
        double ageStage = 0.25 + 0.75 * sstep(-0.55, 0.55, fbm(s ^ 0xCA450L, x, z, KARST_PATCH_WL, 2, 0.5));
        double m = carbW * (0.24 + 0.76 * acidFlux) * headReady * baseProx * ageStage * 1.42;
        return m <= 0.0 ? 0.0 : (m >= 1.0 ? 1.0 : m);
    }

    /** 喀斯特三阶段连续溶蚀残峰保留率 ∈ [0, 1]。 */
    private static double karstKeepFrac(double d1, double d2, double solBias, double m) {
        if (m <= 1e-4) return 1.0;
        double dBlock = Math.max(0.0, 0.5 * (d1 + d2 - Math.sqrt((d1 - d2) * (d1 - d2) + 0.0064)));
        double dInter = Math.hypot(d1, d2);
        double poljeShift = sstep(0.45, 0.92, m) * (-0.16 * solBias);
        double floorCut = 0.02 + 0.34 * m + poljeShift;
        double rimWidth = 0.22 + 0.16 * (1.0 - 0.40 * m);
        double blockRaw = sstep(floorCut, floorCut + rimWidth, dBlock);
        double saddleBoost = sstep(0.20, 0.52, m) * (1.0 - sstep(0.62, 0.92, m))
            * 0.32 * sstep(0.20, 0.55, Math.max(d1, d2));
        double towerShape = blockRaw > 0.0 ? blockRaw * Math.pow(blockRaw, 0.28) : 0.0;
        double peakVar = 1.0 - sstep(0.45, 0.90, m) * 0.22 * sstep(0.50, -0.50, solBias);
        double corridorKeep = Math.min(1.0, Math.max(towerShape * peakVar, saddleBoost));
        double corridorDepthFrac = sstep(0.02, 0.78, m);
        double keepAfterCorridor = 1.0 - corridorDepthFrac * (1.0 - corridorKeep);
        double dolineRadius = 0.24 + 0.20 * sstep(0.15, 0.60, m);
        double dolineCut = sstep(dolineRadius, 0.02, dInter);
        double dolineAmp = (0.36 + 0.30 * sstep(0.10, 0.55, m)) * (1.0 - 0.65 * sstep(0.65, 0.95, m));
        double keep = keepAfterCorridor * (1.0 - dolineAmp * dolineCut * sstep(0.02, 0.22, m));
        return keep < 0.0 ? 0.0 : (keep > 1.0 ? 1.0 : keep);
    }

    /** 海岸带碳酸盐陆块对开阔海洋的临海权重 ∈ [0, 1]。 */
    private static double coastalKarstSeaProx(double x, double z) {
        double nearHits = 0.0, farHits = 0.0;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25), ca = Math.cos(a), sa = Math.sin(a);
            nearHits += sstep(64.5, 58.0, MacroTerrain.heightMacro(x + 64.0 * ca, z + 64.0 * sa));
            farHits += sstep(64.5, 58.0, MacroTerrain.heightMacro(x + 144.0 * ca, z + 144.0 * sa));
        }
        double wNear = sstep(0.5, 2.8, nearHits);
        double wFar = 0.65 * sstep(1.0, 3.8, farHits);
        return Math.max(wNear, wFar);
    }

    private static boolean coarseSeaNearCached(Memo rm, double x, double z) {
        int cx = (int) Math.floor(x / 512.0), cz = (int) Math.floor(z / 512.0);
        long key = HashKeys.of(cx, cz);
        int slot = (cx * 31 + cz) & 63;
        byte v = rm.cSea512V[slot];
        if (v != 0 && rm.cSea512K[slot] == key) {
            return v == 2;
        }
        boolean near = com.wegener.hydro.MacroHydro.hasCoarseSeaNear(x, z);
        rm.cSea512K[slot] = key;
        rm.cSea512V[slot] = (byte) (near ? 2 : 1);
        return near;
    }

    /** 严格内陆海岸沉溺喀斯特早退（零 16 点 {@link MacroTerrain#heightMacro} 探测）。 */
    private static boolean isInlandNoCoastalKarst(Memo rm, double x, double z) {
        if (com.wegener.hydro.MacroHydro.isBound() && !coarseSeaNearCached(rm, x, z)) {
            return true;
        }
        int ni = (int) Math.floor(x / GEO), nj = (int) Math.floor(z / GEO);
        long key = HashKeys.of(ni, nj);
        int slot = (ni * 31 + nj) & 63;
        byte v = rm.cSea64V[slot];
        if (v != 0 && rm.cSea64K[slot] == key) {
            return v == 1;
        }
        boolean allHigh = rawGeoNode(ni, nj).hNode >= 72.0
            && rawGeoNode(ni + 1, nj).hNode >= 72.0
            && rawGeoNode(ni, nj + 1).hNode >= 72.0
            && rawGeoNode(ni + 1, nj + 1).hNode >= 72.0;
        if (allHigh) {
            outer:
            for (int dj = -2; dj <= 3; dj++) {
                for (int di = -2; di <= 3; di++) {
                    if ((di == 0 || di == 1) && (dj == 0 || dj == 1)) continue;
                    if (rawGeoNode(ni + di, nj + dj).hNode < 72.0) {
                        allHigh = false;
                        break outer;
                    }
                }
            }
        }
        rm.cSea64K[slot] = key;
        rm.cSea64V[slot] = (byte) (allHigh ? 1 : 2);
        return allHigh;
    }

    /** 海岸沉溺喀斯特纯负向溶蚀增量（<= 0，桂林/下龙湾/甲米型）。 */
    static double coastalDrownedKarstDelta(double x, double z, double h1) {
        if (h1 <= 62.0 || h1 >= 98.0) return 0.0;
        Memo rm = memo(state());
        double[] g = rm.gKarst;
        geoInto(x, z, g);
        double w = karstBaseWeight(g, h1);
        if (w <= 1e-4) return 0.0;
        if (isInlandNoCoastalKarst(rm, x, z)) return 0.0;
        double coastW = coastalKarstSeaProx(x, z) * (1.0 - sstep(84.0, 98.0, h1));
        if (coastW <= 1e-4) return 0.0;
        // 仅在紧邻开阔海岸带（coastW > 0.58）允许下溶至海面以下形成下龙湾海湾，内陆灰岩岭后保持底板 > 63 杜绝孤立封闭海洋岩坑
        double subSeaProx = sstep(0.58, 0.88, coastW);
        double targetFloor = 69.5 - 5.8 * coastW - 7.4 * subSeaProx;
        double maxDissolve = Math.max(0.0, h1 - targetFloor);
        if (maxDissolve <= 1e-4) return 0.0;
        long s = MacroClimate.seed();
        double maturity = karstMaturity(s, x, z, g, h1, targetFloor, coastW);
        if (maturity <= 0.12) return 0.0;
        double[] frac = rm.kf3;
        karstConjugateFracturesInto(s, x, z, frac);
        double towerFrac = karstKeepFrac(frac[0], frac[1], frac[2], Math.min(1.0, maturity + 0.25 * coastW));
        double valleyMask = 1.0 - towerFrac;
        if (valleyMask <= 1e-4) return 0.0;
        double effW = Math.min(w, sstep(0.12, 0.58, maturity)) * coastW;
        double dissolve = effW * Math.min(maxDissolve, (KARST_TOWER_H + 8.0) * valleyMask);
        return -Math.min(maxDissolve, dissolve);
    }

    /** 只读喀斯特地貌探针 {inlandKarstW, coastalDrownedW, towerFrac}。 */
    static double[] karstLandformInfo(double x, double z, double h1) {
        if (h1 <= 54.0 || h1 >= 150.0) return new double[]{0.0, 0.0, 0.0};
        Memo rm = memo(state());
        double[] g = rm.gKarst;
        geoInto(x, z, g);
        if (g[IDX_CARBONATE] <= KARST_CARB_LO || g[IDX_PRECIP] <= KARST_P_LO
                || g[IDX_TEMP] <= KARST_T_LO || g[IDX_MTN] >= KARST_MTN_HI) {
            return new double[]{0.0, 0.0, 0.0};
        }
        double hRef = Math.max(h1, 65.0);
        double w = karstBaseWeight(g, hRef);
        if (w <= 1e-4) return new double[]{0.0, 0.0, 0.0};
        boolean wasEmergent = h1 > 62.0 || MacroTerrain.heightMacro(x, z) > 62.0;
        double coastW = (wasEmergent && h1 < 96.0 && (!com.wegener.hydro.MacroHydro.isBound() || !com.wegener.hydro.MacroHydro.inlandSea(x, z)))
            ? coastalKarstSeaProx(x, z) * (1.0 - sstep(84.0, 96.0, h1)) : 0.0;
        double baseFloor = coastW > 1e-4 ? (69.5 - 13.0 * coastW) : (69.5 + 0.15 * Math.max(0.0, hRef - 74.0));
        long s = MacroClimate.seed();
        double maturity = karstMaturity(s, x, z, g, hRef, baseFloor, coastW);
        double strength = Math.min(w, sstep(0.06, 0.42, maturity));
        if (strength <= 0.05) return new double[]{0.0, 0.0, 0.0};
        double[] frac = rm.kf3;
        karstConjugateFracturesInto(s, x, z, frac);
        double towerFrac = karstKeepFrac(frac[0], frac[1], frac[2], Math.min(1.0, maturity + 0.25 * coastW));
        double coastalDrownedW = strength * coastW;
        double inlandKarstW = strength * (1.0 - coastW) * sstep(KARST_FLOOR_MIN, KARST_H_LO + 4.0, h1);
        return new double[]{inlandKarstW, coastalDrownedW, towerFrac};
    }

    /** 净负向喀斯特差异溶蚀（<= 0）。 */
    static double karstRelief(long s, double x, double z, double[] g, double h1) {
        double inlandFloor = 69.5 + 0.15 * Math.max(0.0, h1 - 74.0);
        if (h1 <= inlandFloor) return 0.0;
        double w = karstBaseWeight(g, h1);
        if (w <= 1e-4) return 0.0;
        double maturity = karstMaturity(s, x, z, g, h1, inlandFloor, 0.0);
        if (maturity <= 0.02) return 0.0;
        double elevFade = sstep(KARST_FLOOR_MIN, KARST_H_LO + 8.0, h1);
        double[] frac = memo(state()).kf3;
        karstConjugateFracturesInto(s, x, z, frac);
        double keepFrac = karstKeepFrac(frac[0], frac[1], frac[2], maturity);
        double dissolveFrac = 1.0 - keepFrac;
        if (dissolveFrac <= 1e-5) return 0.0;
        double effW = Math.min(w, sstep(0.02, 0.30, maturity));
        double drop = effW * KARST_TOWER_H * elevFade * dissolveFrac;
        return -Math.min(Math.max(0.0, h1 - inlandFloor), drop);
    }

    // ===== 前水文构造剥蚀与陡坎汇总 =====

    /** 0131 活/年轻火山锥避让系数。 */
    static double youngVolcanoFade(double x, double z) {
        return MacroTerrain.youngVolcanoFade(x, z, 0.65, 1.15, true);
    }

    private static double applyVolcanoFadeClamp(double x, double z, double raw, double hAvail) {
        if (raw >= -1e-6) return 0.0;
        double vf = youngVolcanoFade(x, z);
        return vf <= 0.0 ? 0.0 : Math.max(-hAvail, raw * vf);
    }

    private static double evalTectonicScarps(long s, double x, double z, double[] g, double h0,
                                             double fc, double fcE, boolean doFault, boolean doEsc, boolean doGe) {
        double tecDelta = 0.0;
        if (fc > 0.0) {
            if (doFault && (g[IDX_BR] > 1.95 || g[IDX_RIFT] > 2.0)) {
                tecDelta += faultScarps(s, x, z, g[IDX_BR], g[IDX_RIFT], h0);
            }
            if (doEsc && g[IDX_CRAT] > 0.02 && g[IDX_CRAT] < 0.98 && g[IDX_CRUST] > 0.75
                    && g[IDX_MTN] < 24.0 && g[IDX_BOUNDARY_DIST] > 480.0) {
                tecDelta += escarpment(s, x, z, g[IDX_CRAT], g[IDX_ARID], g[IDX_CRUST], h0);
            }
            tecDelta *= fc;
        }
        if (doGe && g[IDX_CRUST] >= GE_C - 0.22 && g[IDX_CRUST] <= GE_C + 0.28
                && g[IDX_BOUNDARY_DIST] > 800.0 && g[IDX_MTN] < 80.0 && g[IDX_SED] < 0.9) {
            tecDelta += fcE * greatEscarpment(s, x, z, g, h0);
        }
        return tecDelta;
    }

    private static double preHydroFaultOnly(long s, double x, double z, double h0, double hAvail, double fc) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double br, rift;
        if (tx == 0.0 && tz == 0.0) {
            double[] g0 = rawGeoNode(i, j).g;
            br = g0[5]; rift = g0[14];
        } else if (tx == 0.0) {
            double[] ga = rawGeoNode(i, j).g, gc = rawGeoNode(i, j + 1).g;
            br = ga[5] + (gc[5] - ga[5]) * tz;
            rift = ga[14] + (gc[14] - ga[14]) * tz;
        } else if (tz == 0.0) {
            double[] ga = rawGeoNode(i, j).g, gb = rawGeoNode(i + 1, j).g;
            br = ga[5] + (gb[5] - ga[5]) * tx;
            rift = ga[14] + (gb[14] - ga[14]) * tx;
        } else {
            double[] ga = rawGeoNode(i, j).g, gb = rawGeoNode(i + 1, j).g;
            double[] gc = rawGeoNode(i, j + 1).g, gd = rawGeoNode(i + 1, j + 1).g;
            br = bilerpNode(ga[5], gb[5], gc[5], gd[5], tx, tz);
            rift = bilerpNode(ga[14], gb[14], gc[14], gd[14], tx, tz);
        }
        if (br <= 1.95 && rift <= 2.0) return 0.0;
        return applyVolcanoFadeClamp(x, z, fc * faultScarps(s, x, z, br, rift, h0), hAvail);
    }

    /** 前置于 MacroHydro 之前的严格净负向（<= 0）构造断崖、喀斯特溶蚀与克拉通剥蚀面联合高度偏移。 */
    static double preHydroDenudation(double x, double z, double h0) {
        if (h0 <= 63.5) return 0.0;
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h0);
        if (fcE <= 0.0) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        Memo m = memo(state());
        int mask = cellRawPreFlags(x, z, m);
        if (mask == 0) return 0.0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h0);
        long s = MacroClimate.seed();
        if (mask == 1) {
            return fc <= 0.0 ? 0.0 : preHydroFaultOnly(s, x, z, h0, hAvail, fc);
        }
        boolean mayEsc = (mask & 2) != 0 && fc > 0.0;
        if (mayEsc) {
            double cratRaw = rawGeoAt(x, z, 1);
            if (cratRaw <= 0.02 || cratRaw >= 0.98 || cratContrastAt(x, z) <= ESC_REL_LO) mayEsc = false;
        }
        boolean mayGe = (mask & 4) != 0;
        if (mayGe) {
            double crustRaw = rawGeoAt(x, z, 6);
            if (crustRaw < GE_C - 0.22 || crustRaw > GE_C + 0.255) {
                mayGe = false;
            } else {
                double cn = crustRaw + GE_W1_AMP * fbm(s ^ 0x6E5DL, x, z, GE_W1_WL, 2, 0.5)
                                     + GE_W2_AMP * fbm(s ^ 0x6E5FL, x, z, GE_W2_WL, 2, 0.5)
                                     + GE_W3_AMP * fbm(s ^ 0x6E5EL, x, z, GE_W3_WL, 2, 0.5);
                if (cn - GE_C - (GE_RETREAT + GE_RETREAT_OFFSET) * GE_GRAD >= 0.065
                        || (cn - GE_C - GE_RETREAT_OFFSET * GE_GRAD) / GE_GRAD <= -445.0
                        || hinterlandAt(x, z) <= GE_HINT_LO) {
                    mayGe = false;
                }
            }
        }
        double tempHi = ((mask & 8) != 0 && fc > 0.0)
            ? maxTempUpperBound(z, Math.max(63.0, m.preMinHNode), m.preMaxHNode, 0.008)
            : 0.0;
        boolean mayKarst = (mask & 8) != 0 && fc > 0.0 && h0 > KARST_FLOOR_MIN
            && tempHi > KARST_T_LO;
        if (!mayEsc && !mayGe && !mayKarst) {
            return ((mask & 1) != 0 && fc > 0.0) ? preHydroFaultOnly(s, x, z, h0, hAvail, fc) : 0.0;
        }
        if (MacroClimate.isBound() && !mayEsc && !mayGe && mayKarst) {
            double hProbe = Math.max(63.0, m.preMinHNode);
            double platMargin = (m.preMaxHNode > 100.0 && hProbe < 140.0) ? 3.6
                : (m.preMaxHNode > 100.0 ? 1.5 : 0.0);
            double tSingleHi = MacroClimate.temperatureAtHeight(x, z, hProbe) + platMargin + 3.0;
            if (tSingleHi <= KARST_T_LO) {
                return ((mask & 1) != 0 && fc > 0.0) ? preHydroFaultOnly(s, x, z, h0, hAvail, fc) : 0.0;
            }
        }
        double[] g = m.gTec;
        geoInto(x, z, g);
        double tecDelta = evalTectonicScarps(s, x, z, g, h0, fc, fcE, (mask & 1) != 0, mayEsc, mayGe);
        double karstDelta = 0.0;
        if (mayKarst && g[IDX_CARBONATE] > KARST_CARB_LO && g[IDX_PRECIP] > KARST_P_LO
                && g[IDX_TEMP] > KARST_T_LO && g[IDX_MTN] < KARST_MTN_HI) {
            karstDelta = fc * karstRelief(s, x, z, g, h0);
        }
        return applyVolcanoFadeClamp(x, z, tecDelta + karstDelta, hAvail);
    }

    /** 供 MacroHydro 512m 粗格路由使用的前水文超奈奎斯特尺度净负向剥蚀偏移。 */
    static double preHydroMacroCellDenudation(double x, double z, double h0) {
        if (h0 <= 63.5) return 0.0;
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h0);
        if (fcE <= 0.0) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h0);
        double[] tg = null;
        double fx = x / GEO, fz = z / GEO;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        if (fx == ix && fz == iz) {
            RawGeo rg = state().rawGeo.getIfPresent(ix, iz);
            if (rg != null) tg = rg.g;
        }
        if (tg == null) tg = MacroTerrain.geologyMacro(x, z);
        long s = MacroClimate.seed();

        boolean needEsc = false;
        if (fc > 0.0 && tg[1] > 0.02 && tg[1] < 0.98 && tg[6] > 0.75 && tg[0] < 24.0 && tg[7] > 480.0
                && cratContrastAt(x, z) > ESC_REL_LO) {
            final double eps = 3.0;
            double ef = escField(s, x, z, tg[1]);
            double egx = (escField(s, x + eps, z, rawGeoAt(x + eps, z, 1)) - escField(s, x - eps, z, rawGeoAt(x - eps, z, 1))) / (2.0 * eps);
            double egz = (escField(s, x, z + eps, rawGeoAt(x, z + eps, 1)) - escField(s, x, z - eps, rawGeoAt(x, z - eps, 1))) / (2.0 * eps);
            double eu = ef / Math.max(0.45 * ESC_GRAD, Math.sqrt(egx * egx + egz * egz));
            double euBack = ef / ESC_GRAD;
            if (!((eu >= 30.0 && euBack >= 30.0) || (eu <= -440.0 && euBack <= -440.0))) {
                needEsc = true;
            }
        }
        boolean needGe = false;
        double hintVal = 0.0;
        if (tg[6] >= GE_C - 0.22 && tg[7] > 800.0 && tg[0] < 80.0 && tg[2] < 0.9) {
            double kMax = maxKFromRawGeo(tg);
            if (tg[6] - GE_C - (GE_RETREAT * kMax + GE_RETREAT_OFFSET) * GE_GRAD <= 0.09) {
                double cn = tg[6] + GE_W1_AMP * fbm(s ^ 0x6E5DL, x, z, GE_W1_WL, 2, 0.5)
                                  + GE_W2_AMP * fbm(s ^ 0x6E5FL, x, z, GE_W2_WL, 2, 0.5)
                                  + GE_W3_AMP * fbm(s ^ 0x6E5EL, x, z, GE_W3_WL, 2, 0.5);
                double fMin = cn - GE_C - (GE_RETREAT * kMax + GE_RETREAT_OFFSET) * GE_GRAD;
                if (fMin < 0.045 && (cn - GE_C - GE_RETREAT_OFFSET * GE_GRAD) / GE_GRAD > -445.0) {
                    hintVal = hinterlandMacro(x, z, tg[6], tg[7], tg[0]);
                    if (hintVal > GE_HINT_LO) {
                        needGe = true;
                    }
                }
            }
        }
        if (!needEsc && !needGe) return 0.0;

        double lat01 = MacroClimate.isBound() ? MacroClimate.latitude01(z) : MacroClimate.latitude01(s, z);
        double gLat = MacroClimate.geoLat01(lat01);
        double tSea = MacroClimate.ebmZonalTemp(gLat);
        double lapse = 0.143 * (0.86 + 0.22 * sstep(18.0, -8.0, tSea));
        double tZonal = tSea - lapse * Math.max(0.0, h0 - 63.0);
        double pZonal = MacroClimate.latitudePrecip(lat01);
        double[] q = Geology.fromGeology(tg, pZonal, tZonal);
        double tecDelta = 0.0;
        if (needEsc && tg[1] > 0.02 && tg[1] < 0.98 && tg[6] > 0.75 && tg[0] < 24.0 && tg[7] > 480.0) {
            tecDelta += fc * escarpment(s, x, z, tg[1], q[Geology.ARID], tg[6], h0);
        }
        if (needGe && tg[6] >= GE_C - 0.22 && tg[6] <= GE_C + 0.28 && tg[7] > 800.0 && tg[0] < 80.0 && tg[2] < 0.9) {
            tecDelta += fcE * greatEscarpmentMacro(s, x, z, tg, q[Geology.K], hintVal, h0);
        }
        return applyVolcanoFadeClamp(x, z, tecDelta, hAvail);
    }

    /** 供 MountainFastScape 64m 节点对齐的前水文平滑基准高度。 */
    static double preHydroFastScapeHeight(double x, double z, double[] v) {
        double h0 = v[IDX_H_NODE];
        if (h0 <= 63.5) return h0;
        int flags = (int) v[IDX_DENUD_FLAGS];
        if ((flags & 15) == 0) return h0;
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h0);
        if (fcE <= 0.0) return h0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return h0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h0);
        long s = MacroClimate.seed();
        double tecDelta = evalTectonicScarps(s, x, z, v, h0, fc, fcE, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0);
        double karstDelta = 0.0;
        if ((flags & 8) != 0 && fc > 0.0 && h0 > KARST_FLOOR_MIN
                && v[IDX_CARBONATE] > KARST_CARB_LO && v[IDX_PRECIP] > KARST_P_LO
                && v[IDX_TEMP] > KARST_T_LO && v[IDX_MTN] < KARST_MTN_HI) {
            double kw = karstBaseWeight(v, h0);
            if (kw > 1e-4) {
                double inlandFloor = 69.5 + 0.15 * Math.max(0.0, h0 - 74.0);
                double maturity = karstMaturity(s, x, z, v, h0, inlandFloor, 0.0);
                if (maturity > 0.02) {
                    double elevFade = sstep(KARST_FLOOR_MIN, KARST_H_LO + 8.0, h0);
                    double effW = Math.min(kw, sstep(0.02, 0.30, maturity));
                    double avgDissolveFrac = 0.14 * maturity + 0.44 * maturity * maturity;
                    double drop = effW * avgDissolveFrac * KARST_TOWER_H * elevFade;
                    karstDelta = -fc * Math.min(Math.max(0.0, h0 - inlandFloor), drop);
                }
            }
        }
        double delta = applyVolcanoFadeClamp(x, z, tecDelta + karstDelta, hAvail);
        return delta == 0.0 ? h0 : Math.max(64.2, h0 + delta);
    }

    /** 构造陡坎层（断层崖、克拉通陡崖、大断崖）净负向偏移。 */
    static double tectonic(double x, double z, double h1) {
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h1);
        if (fcE <= 0.0) return 0.0;
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        double[] g = memo(state()).gTec;
        geoInto(x, z, g);
        double raw = evalTectonicScarps(MacroClimate.seed(), x, z, g, h1, fc, fcE, true, true, true);
        return applyVolcanoFadeClamp(x, z, raw, Math.max(0.0, h1 - 64.2));
    }

    /** 构造陡坎层崖面崖壁豁免权重 ∈ [0, 1]。 */
    static double tectonicCliffMask(double x, double z, double h1) {
        double h0 = MacroTerrain.height(x, z);
        if (com.wegener.erosion.WaterMask.coastFadeEscarp(Math.max(h1, h0)) <= 0.0) return 0.0;
        double hXm = MacroTerrain.height(x - 4.0, z), hXp = MacroTerrain.height(x + 4.0, z);
        double hZm = MacroTerrain.height(x, z - 4.0), hZp = MacroTerrain.height(x, z + 4.0);
        double gx = (tectonic(x + 4.0, z, hXp) - tectonic(x - 4.0, z, hXm)) * 0.125;
        double gz = (tectonic(x, z + 4.0, hZp) - tectonic(x, z - 4.0, hZm)) * 0.125;
        return sstep(0.28, 0.78, Math.sqrt(gx * gx + gz * gz));
    }

    // ===== 桌山 / 方山与陡壁豁免 =====

    private static double tablelandDissection(double x, double z) {
        double a3 = MicroReliefAndDunes.dissectionIndex(x, z);
        double hNode = geoAt(x, z, IDX_H_NODE);
        double b = Geology.at(x, z)[Geology.B];
        double dA = sstep(0.30, 1.35, Math.max(a3, 1.35 * sstep(84.0, 110.0, hNode)));
        double dB = sstep(0.0050, 0.0155, b);
        return Math.min(dA, dB);
    }

    /** 桌山/方山台地门控。 */
    static double tablelandGate(double x, double z) {
        double preW = geoAt(x, z, IDX_TABLE_PRE_W);
        if (preW <= 1e-4) return 0.0;
        double[] fs4 = memo(state()).fs4;
        if (com.wegener.erosion.MountainFastScape.sampleMacroDissectionInto(x, z, fs4)) {
            double localReliefC = fs4[3];
            double trueInc = Math.min(Math.max(0.0, -fs4[0]), 1.35 * localReliefC);
            double cutSignal = Math.max(localReliefC, Math.max(trueInc, 48.0 * fs4[1] * sstep(0.04, 0.16, fs4[1])));
            double disW = sstep(3.0, 10.5, Math.max(cutSignal, 1.25 * MicroReliefAndDunes.dissectionIndex(x, z)));
            return preW * disW;
        }
        return preW * tablelandDissection(x, z);
    }

    /** 区块地表涂装查询：{w, d, hw, arid, crat, temp, precip}，不在桌山崖麓范围返回 {@code null}。 */
    static double[] tablelandInfo(double x, double z) {
        double preW = geoAt(x, z, IDX_TABLE_PRE_W);
        if (preW <= 0.04) return null;
        double[] fs7 = memo(state()).fs7;
        if (!com.wegener.erosion.MountainFastScape.sampleDissectionInto(x, z, fs7)) return null;
        double incHere = Math.max(0.0, -fs7[0]);
        double sl16 = fs7[1];
        double zEv = fs7[2];
        double localCut = fs7[6];
        double cutSignal = Math.max(incHere, Math.max(localCut, 32.0 * sl16));
        double w = preW * sstep(2.5, 9.5, Math.max(cutSignal, 1.35 * MicroReliefAndDunes.dissectionIndex(x, z)));
        if (w <= 0.08) return null;

        final double hw = 9.0;
        double denom = Math.max(8.0, localCut);
        double relDrop = incHere / denom;
        double volc = geoAt(x, z, IDX_VOLC);
        double ci = caprockIntegrity(MacroClimate.seed(), x, z, volc);
        boolean butteRim = localCut >= 8.0 && relDrop < 0.62 && ci >= 0.34 && ci <= 0.62;
        boolean butteTop = localCut >= 8.0 && relDrop < 0.60 && ci > 0.62;
        double d;
        if (sl16 >= 0.22 || butteRim) {
            double rimFrac = butteRim ? sstep(0.62, 0.34, ci) : sstep(0.10, 0.85, relDrop);
            d = 2.0 - (hw + 3.0) * rimFrac;
        } else {
            double hardY = Geology.strataHardness(x, z, zEv);
            if (butteTop || relDrop < 0.48 || (hardY >= 0.55 && relDrop < 0.72 && sl16 < 0.22)) {
                double topScore = Math.max(butteTop ? 0.85 : 0.0,
                    Math.max(1.0 - relDrop / 0.60, sstep(0.55, 0.82, hardY) * (1.0 - sl16 / 0.24)));
                d = 3.2 + 20.0 * Math.max(0.0, Math.min(1.0, topScore));
            } else if (relDrop < 0.92 && (sl16 >= 0.07 || localCut >= 10.0)) {
                d = -hw - 2.0 - 20.0 * sstep(0.45, 0.92, relDrop);
            } else {
                return null;
            }
        }
        double[] g = geo(x, z);
        return new double[] {w, d, hw, g[IDX_ARID], g[IDX_CRAT], g[IDX_TEMP], g[IDX_PRECIP]};
    }

    /** 起伏地貌陡壁豁免权重 ∈ [0, 1]，供 {@code SlopeLimiter} 保留陡壁质感。 */
    static double landformCliffMask(double x, double z, double h1) {
        double hRef = Math.max(h1, MacroTerrain.height(x, z));
        if (com.wegener.erosion.WaterMask.coastFade(hRef) <= 0.0) return 0.0;
        Memo rm = memo(state());
        double[] g = rm.gCliff;
        geoInto(x, z, g);
        long s = MacroClimate.seed();
        double wTb = 0.0;
        double wIns = 0.0;
        if (com.wegener.erosion.MountainFastScape.sampleDissectionInto(x, z, rm.fs7)) {
            double sl16 = rm.fs7[1];
            double strataW = rm.fs7[3];
            double etchW = rm.fs7[4];
            double inselCore = rm.fs7[5];
            double localCut = rm.fs7[6];
            double stratEff = Math.max(strataW, g[GEO17_TABLE_PRE_W]);
            if (stratEff > 0.05) {
                double wWall = sstep(0.05, 0.22, stratEff) * sstep(0.08, 0.28, sl16);
                double wHoodoo = wWall >= 0.99 ? wWall : sstep(0.05, 0.22, strataW) * sstep(8.0, 16.0, localCut) * sstep(0.08, 0.24, sl16);
                wTb = Math.max(wWall, wHoodoo);
                if (wTb < 0.99 && localCut > 5.5) {
                    double ci = caprockIntegrity(s, x, z, geoAt(x, z, IDX_VOLC));
                    double rimBand = sstep(0.18, 0.34, ci) * (1.0 - sstep(0.60, 0.80, ci));
                    double wButte = sstep(0.05, 0.22, stratEff) * sstep(5.5, 13.0, localCut) * rimBand;
                    if (wButte > wTb) wTb = wButte;
                }
            }
            if (wTb < 0.99 && etchW > 0.05) {
                double iEff = inselCore >= 0.28 ? inselCore : Math.max(inselCore, com.wegener.erosion.MountainFastScape.inselbergCoreField(s, x, z));
                wIns = sstep(0.05, 0.22, etchW) * sstep(0.07, 0.28, iEff)
                    * Math.max(sstep(0.07, 0.26, sl16), sstep(3.5, 10.0, localCut));
            }
        }
        double best = Math.max(wTb, wIns);
        if (best >= 0.99) return best;
        double wBad = sstep(0.08, 0.28, MicroReliefAndDunes.badlandsW(s, x, z, g));
        if (wBad > best) best = wBad;
        if (best >= 0.99) return best;
        double wKarst = sstep(0.08, 0.28, karstBaseWeight(g, hRef));
        return Math.max(best, wKarst);
    }

    // ===== 正断层崖 / 克拉通陡崖 / 被动陆缘大断崖 =====

    private static double evalScarpProfile(long s, double x, double z, double hAvail, double weight, double scarpH,
                                           double u, double uBack,
                                           long strikeSalt, double strikeWl, double strikeMul, double strikeBase, double strikeSpan,
                                           long widthSalt, double widthWl, double widthMul, double widthBase, double widthSpan,
                                           double footExtra, double decayFloor, double decaySpan, double decayLen,
                                           double fadeLo, double fadeHi,
                                           long ledgeSalt, double ledgeWl, double ledgeAmp) {
        double st = 0.5 + strikeMul * perlin(s ^ strikeSalt, x / strikeWl, z / strikeWl);
        double strike = strikeBase + strikeSpan * (st < 0 ? 0 : st > 1 ? 1 : st);
        double wf = 0.5 + widthMul * perlin(s ^ widthSalt, x / widthWl, z / widthWl);
        double hw = widthBase + widthSpan * (wf < 0 ? 0 : wf > 1 ? 1 : wf);
        double face = sstep(-hw, hw, u);
        double dropFrac = 0.85 * (1.0 - face) + 0.15 * (1.0 - sstep(-hw - footExtra, hw, u));
        double decay = (decayFloor + decaySpan * Math.exp(-Math.max(0.0, -uBack) / decayLen))
                     * (1.0 - sstep(fadeLo, fadeHi, -uBack));
        double ledge = face > 0.0 && face < 1.0
            ? 4.0 * face * (1.0 - face) * ledgeAmp * (0.5 + 0.5 * perlin(s ^ ledgeSalt, x / ledgeWl, z / ledgeWl))
            : 0.0;
        double rawDrop = weight * Math.max(0.0, scarpH * strike * dropFrac * decay + ledge);
        return -Math.min(hAvail, rawDrop);
    }

    static double faultScarps(long s, double x, double z, double br, double rift, double h0) {
        double w = Math.max(sstep(0.03, 0.15, MicroReliefAndDunes.brWeight(br)), sstep(2, 15, rift));
        if (w <= 1e-4) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double n = faultNoise(s, x, z);
        final double fGrad = 1.0 / FAULT_WL1;
        double dBack = n / fGrad;
        double gx = (faultNoise(s, x + 2, z) - n) * 0.5;
        double gz = (faultNoise(s, x, z + 2) - n) * 0.5;
        double d = n / Math.max(0.45 * fGrad, Math.sqrt(gx * gx + gz * gz));
        if ((d >= 40.0 && dBack >= 40.0) || (d <= -360.0 && dBack <= -360.0)) return 0.0;
        return evalScarpProfile(s, x, z, hAvail, w, FAULT_H, d, dBack,
            0xFA31L, 220, 1.5, 0.35, 0.90,
            0xFA32L, 90, 1.6, 4.5, 6.5,
            20.0, 0.35, 0.65, 140.0, 200.0, 340.0,
            0xFA33L, 26, 1.6);
    }

    static double faultNoise(long s, double x, double z) {
        double wx = x + FAULT_WARP1_AMP * perlin(s ^ 0xFA21L, x / FAULT_WARP1_WL, z / FAULT_WARP1_WL)
                      + FAULT_WARP2_AMP * perlin(s ^ 0xFA23L, x / FAULT_WARP2_WL, z / FAULT_WARP2_WL);
        double wz = z + FAULT_WARP1_AMP * perlin(s ^ 0xFA22L, x / FAULT_WARP1_WL, z / FAULT_WARP1_WL)
                      + FAULT_WARP2_AMP * perlin(s ^ 0xFA24L, x / FAULT_WARP2_WL, z / FAULT_WARP2_WL);
        return gaborFaultPrimary(s, wx, wz)
             + FAULT_W2_AMP * perlin(s ^ 0xFA18L, wx / FAULT_WL2, wz / FAULT_WL2)
             + FAULT_W3_AMP * perlin(s ^ 0xFA19L, x / FAULT_WL3, z / FAULT_WL3);
    }

    private static double gaborFaultPrimary(long s, double wx, double wz) {
        State st = state();
        Memo m = memo(st);
        if (m.fgSeed != s) {
            java.util.Arrays.fill(m.fgOk, false);
            m.fgSeed = s;
        }
        long ix0 = (long) Math.floor(wx / FAULT_GABOR_CELL), iz0 = (long) Math.floor(wz / FAULT_GABOR_CELL);
        double r2Max = FAULT_GABOR_R * FAULT_GABOR_R;
        double sum = 0.0;
        for (long dzC = -1; dzC <= 1; dzC++) {
            for (long dxC = -1; dxC <= 1; dxC++) {
                long ix = ix0 + dxC, iz = iz0 + dzC;
                long key = HashKeys.of(ix, iz);
                int slot = (((int) ix) * 31 + (int) iz) & 255;
                double cx, cz, nx, nz, phi;
                if (m.fgOk[slot] && m.fgk[slot] == key) {
                    cx = m.fgCx[slot]; cz = m.fgCz[slot];
                    nx = m.fgNx[slot]; nz = m.fgNz[slot];
                    phi = m.fgPhi[slot];
                } else {
                    FaultKernel fk = st.faultKernels.getByKey(key);
                    if (fk == null || fk.seed != s) {
                        long h = hash(s ^ 0xFA17L, ix, iz);
                        double fcx = (ix + 0.25 + 0.50 * u01(hash(h, 1, 0))) * FAULT_GABOR_CELL;
                        double fcz = (iz + 0.25 + 0.50 * u01(hash(h, 2, 0))) * FAULT_GABOR_CELL;
                        double gx = MacroTerrain.plateBoundaryDist(fcx + 128.0, fcz) - MacroTerrain.plateBoundaryDist(fcx - 128.0, fcz);
                        double gz = MacroTerrain.plateBoundaryDist(fcx, fcz + 128.0) - MacroTerrain.plateBoundaryDist(fcx, fcz - 128.0);
                        double ang = Math.sqrt(gx * gx + gz * gz) > 8.0
                            ? Math.atan2(gz, gx)
                            : Math.PI * 2.0 * u01(hash(h, 3, 0));
                        ang += (u01(hash(h, 4, 0)) - 0.5) * 0.52;
                        double fnx = Math.cos(ang), fnz = Math.sin(ang);
                        double fphi = Math.PI * 2.0 * u01(hash(h, 5, 0));
                        fk = new FaultKernel(s, fcx, fcz, fnx, fnz, fphi);
                        if (st.faultKernels.getByKey(key) == null) {
                            FaultKernel canonical = st.faultKernels.putIfAbsentAndGetByKey(key, fk);
                            if (canonical != null && canonical.seed == s) fk = canonical;
                            else st.faultKernels.putByKey(key, fk);
                        } else {
                            st.faultKernels.putByKey(key, fk);
                        }
                    }
                    cx = fk.cx; cz = fk.cz; nx = fk.nx; nz = fk.nz; phi = fk.phi;
                    m.fgk[slot] = key; m.fgCx[slot] = cx; m.fgCz[slot] = cz;
                    m.fgNx[slot] = nx; m.fgNz[slot] = nz; m.fgPhi[slot] = phi;
                    m.fgOk[slot] = true;
                }
                double dx = wx - cx, dz = wz - cz;
                double r2 = dx * dx + dz * dz;
                if (r2 >= r2Max) continue;
                double w = 1.0 - r2 / r2Max;
                double env = w * w * w;
                sum += env * Math.sin(2.0 * Math.PI * (dx * nx + dz * nz) / FAULT_WL1 + phi);
            }
        }
        return 0.42 * sum;
    }

    static double escarpment(long s, double x, double z, double crat, double arid, double h0) {
        return escarpment(s, x, z, crat, arid, geoAt(x, z, IDX_CRUST), h0);
    }

    static double escarpment(long s, double x, double z, double crat, double arid, double crust, double h0) {
        double cratEdge = sstep(0.02, 0.08, crat) * (1.0 - sstep(0.92, 0.98, crat)) * sstep(0.75, 0.82, crust);
        if (cratEdge <= 0.0) return 0.0;
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double rel = cratContrastAt(x, z);
        double gate = cratEdge * (0.65 + 0.35 * arid) * sstep(ESC_REL_LO, ESC_REL_HI, rel);
        if (gate <= 1e-4) return 0.0;
        final double eps = 3.0;
        double f = escField(s, x, z, crat);
        double gx = (escField(s, x + eps, z, rawGeoAt(x + eps, z, 1)) - escField(s, x - eps, z, rawGeoAt(x - eps, z, 1))) / (2.0 * eps);
        double gz = (escField(s, x, z + eps, rawGeoAt(x, z + eps, 1)) - escField(s, x, z - eps, rawGeoAt(x, z - eps, 1))) / (2.0 * eps);
        double u = f / Math.max(0.45 * ESC_GRAD, Math.sqrt(gx * gx + gz * gz));
        double uBack = f / ESC_GRAD;
        if ((u >= 30.0 && uBack >= 30.0) || (u <= -440.0 && uBack <= -440.0)) return 0.0;
        double effEscH = Math.min(ESC_H, rel * 1.15);
        return evalScarpProfile(s, x, z, hAvail, gate, effEscH, u, uBack,
            0xE5D1L, 240, 1.4, 0.62, 0.58,
            0xE5D2L, 100, 1.5, 7.0, 8.0,
            20.0, 0.35, 0.65, 220.0, 260.0, 420.0,
            0xE5D3L, 28, 2.0);
    }

    private static double escField(long s, double x, double z, double crat) {
        double wx = x + ESC_WARP_AMP * perlin(s ^ 0xE5CCL, x / ESC_WARP_WL, z / ESC_WARP_WL);
        double wz = z + ESC_WARP_AMP * perlin(s ^ 0xE5CDL, x / ESC_WARP_WL, z / ESC_WARP_WL);
        double c = crat + ESC_W1_AMP * perlin(s ^ 0xE5C9L, wx / ESC_W1_WL, wz / ESC_W1_WL)
                        + ESC_W2_AMP * perlin(s ^ 0xE5CAL, wx / ESC_W2_WL, wz / ESC_W2_WL)
                        + ESC_W3_AMP * perlin(s ^ 0xE5CBL, x / ESC_W3_WL, z / ESC_W3_WL);
        return c - 0.5;
    }

    static double cratContrastAt(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return cratContrast(i, j);
        if (tx == 0.0) {
            double a = cratContrast(i, j), c = cratContrast(i, j + 1);
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = cratContrast(i, j), b = cratContrast(i + 1, j);
            return a + (b - a) * tx;
        }
        double a = cratContrast(i, j), b = cratContrast(i + 1, j), c = cratContrast(i, j + 1), d = cratContrast(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    static double cratContrast(int i, int j) {
        State st = state();
        long key = HashKeys.of(i, j);
        Double v = st.contr.getByKey(key);
        if (v != null) return v;
        double[] g0 = rawGeoNode(i, j).g;
        double r = 0;
        double gate = sstep(0.01, 0.05, g0[1]) * (1.0 - sstep(0.95, 0.99, g0[1]))
                    * sstep(0.82, 0.90, g0[6]) * (1.0 - sstep(12.0, 22.0, g0[0])) * sstep(500.0, 750.0, Math.min(1e5, g0[7]));
        if (gate > 0.0) {
            double gx = rawGeoNode(i + 1, j).g[1] - rawGeoNode(i - 1, j).g[1];
            double gz = rawGeoNode(i, j + 1).g[1] - rawGeoNode(i, j - 1).g[1];
            double gl = Math.sqrt(gx * gx + gz * gz);
            if (gl > 1e-6) {
                double x = (double) i * GEO, z = (double) j * GEO;
                r = gate * (MacroTerrain.height(x + gx / gl * 400, z + gz / gl * 400) - MacroTerrain.height(x - gx / gl * 400, z - gz / gl * 400));
            }
        }
        return st.contr.putIfAbsentAndGetByKey(key, r);
    }

    static double greatEscarpment(long s, double x, double z, double[] g, double h0) {
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double[] wu = greatEscarpmentLine(s, x, z, g);
        if (wu == null) return 0.0;
        double w = wu[0], u = wu[1], uBack = wu.length > 2 ? wu[2] : u;
        return greatEscarpmentProfile(s, x, z, hAvail, w, u, uBack);
    }

    private static double greatEscarpmentMacro(long s, double x, double z, double[] tg, double k, double hintVal, double h0) {
        double hAvail = Math.max(0.0, h0 - 64.2);
        if (hAvail <= 1e-4) return 0.0;
        double c = tg[6], e1 = Math.min(1e5, tg[7]);
        if (c < GE_C - 0.22) return 0.0;
        if (c - GE_C - (GE_RETREAT * k + GE_RETREAT_OFFSET) * GE_GRAD > 0.09) return 0.0;
        double mGe = Math.min(sstep(GE_C - 0.22, GE_C - 0.10, c),
            Math.min(Math.min(sstep(800, 1800, e1), 1.0 - sstep(30, 80, tg[0])),
                     Math.min(1.0 - sstep(0.5, 0.9, tg[2]), sstep(GE_HINT_LO, GE_HINT_HI, hintVal))));
        double w = sstep(0.0, 0.50, mGe);
        if (w <= 1e-4) return 0.0;
        final double eps = 3.0;
        double f = geField(s, x, z, c, k);
        double uBack = f / GE_GRAD;
        double cpx = MacroTerrain.crustValue(x + eps, z), cmx = MacroTerrain.crustValue(x - eps, z);
        double cpz = MacroTerrain.crustValue(x, z + eps), cmz = MacroTerrain.crustValue(x, z - eps);
        double gcx = (cpx - cmx) / (2.0 * eps);
        double gcz = (cpz - cmz) / (2.0 * eps);
        double maxGrad = Math.sqrt(gcx * gcx + gcz * gcz) + 0.008;
        if ((uBack >= 30.0 && f >= 25.0 * maxGrad) || (uBack <= -445.0 && f <= -440.0 * Math.max(0.45 * GE_GRAD, maxGrad))) {
            return 0.0;
        }
        double fpx = geField(s, x + eps, z, cpx, k);
        double fmx = geField(s, x - eps, z, cmx, k);
        double fpz = geField(s, x, z + eps, cpz, k);
        double fmz = geField(s, x, z - eps, cmz, k);
        double gx = (fpx - fmx) / (2.0 * eps);
        double gz = (fpz - fmz) / (2.0 * eps);
        double u = f / Math.max(0.45 * GE_GRAD, Math.sqrt(gx * gx + gz * gz));
        if ((u >= 25.0 && uBack >= 25.0) || (u <= -440.0 && uBack <= -440.0)) return 0.0;
        return greatEscarpmentProfile(s, x, z, hAvail, w, u, uBack);
    }

    private static double greatEscarpmentProfile(long s, double x, double z, double hAvail, double w, double u, double uBack) {
        return evalScarpProfile(s, x, z, hAvail, w, GE_H, u, uBack,
            0x6E61L, 280, 1.4, 0.55, 0.65,
            0x6E62L, 110, 1.5, 8.0, 10.0,
            22.0, 0.40, 0.60, 280.0, 260.0, 420.0,
            0x6E63L, 32, 2.0);
    }

    private static double hinterlandMacro(double x, double z, double c, double e1, double mtn) {
        double gate = sstep(GE_C - 0.25, GE_C - 0.16, c) * sstep(500.0, 750.0, Math.min(1e5, e1)) * (1.0 - sstep(80.0, 105.0, mtn));
        if (gate <= 0.0) return 0.0;
        double gx = MacroTerrain.crustValue(x + GEO, z) - MacroTerrain.crustValue(x - GEO, z);
        double gz = MacroTerrain.crustValue(x, z + GEO) - MacroTerrain.crustValue(x, z - GEO);
        double gl = Math.sqrt(gx * gx + gz * gz);
        if (gl <= 1e-6) return 0.0;
        double m = -1e9;
        for (double d : new double[] {300, 600, 900}) {
            m = Math.max(m, MacroTerrain.heightMacro(x + gx / gl * d, z + gz / gl * d));
        }
        return gate * Math.max(0.0, m - 63.0);
    }

    static double[] greatEscarpmentLine(long s, double x, double z, double[] g) {
        double c = g[IDX_CRUST], e1 = g[IDX_BOUNDARY_DIST];
        if (c < GE_C - 0.22) return null;
        if (c - GE_C - (GE_RETREAT * g[IDX_K] + GE_RETREAT_OFFSET) * GE_GRAD > 0.09) return null;
        double mGe = Math.min(sstep(GE_C - 0.22, GE_C - 0.10, c),
            Math.min(Math.min(sstep(800, 1800, e1), 1.0 - sstep(30, 80, g[IDX_MTN])),
                     Math.min(1.0 - sstep(0.5, 0.9, g[IDX_SED]), sstep(GE_HINT_LO, GE_HINT_HI, hinterlandAt(x, z)))));
        double w = sstep(0.0, 0.50, mGe);
        if (w <= 1e-4) return null;
        final double eps = 3.0;
        double f = geField(s, x, z, g[IDX_CRUST], g[IDX_K]);
        double uBack = f / GE_GRAD;
        Memo m = memo(state());
        double[] ckpx = m.geCkpx, ckmx = m.geCkmx, ckpz = m.geCkpz, ckmz = m.geCkmz;
        geoCrustAndK(x + eps, z, ckpx);
        geoCrustAndK(x - eps, z, ckmx);
        geoCrustAndK(x, z + eps, ckpz);
        geoCrustAndK(x, z - eps, ckmz);
        final double kScale = GE_RETREAT * GE_GRAD;
        double gcx = ((ckpx[0] - kScale * ckpx[1]) - (ckmx[0] - kScale * ckmx[1])) / (2.0 * eps);
        double gcz = ((ckpz[0] - kScale * ckpz[1]) - (ckmz[0] - kScale * ckmz[1])) / (2.0 * eps);
        double maxGrad = Math.sqrt(gcx * gcx + gcz * gcz) + 0.008;
        if ((uBack >= 30.0 && f >= 25.0 * maxGrad) || (uBack <= -445.0 && f <= -440.0 * Math.max(0.45 * GE_GRAD, maxGrad))) {
            return null;
        }
        double fpx = geField(s, x + eps, z, ckpx[0], ckpx[1]);
        double fmx = geField(s, x - eps, z, ckmx[0], ckmx[1]);
        double fpz = geField(s, x, z + eps, ckpz[0], ckpz[1]);
        double fmz = geField(s, x, z - eps, ckmz[0], ckmz[1]);
        double gx = (fpx - fmx) / (2.0 * eps);
        double gz = (fpz - fmz) / (2.0 * eps);
        double u = f / Math.max(0.45 * GE_GRAD, Math.sqrt(gx * gx + gz * gz));
        if ((u >= 25.0 && uBack >= 25.0) || (u <= -440.0 && uBack <= -440.0)) return null;
        return new double[] {w, u, uBack};
    }

    private static double geField(long s, double x, double z, double c, double k) {
        double cn = c + GE_W1_AMP * fbm(s ^ 0x6E5DL, x, z, GE_W1_WL, 2, 0.5)
                      + GE_W2_AMP * fbm(s ^ 0x6E5FL, x, z, GE_W2_WL, 2, 0.5)
                      + GE_W3_AMP * fbm(s ^ 0x6E5EL, x, z, GE_W3_WL, 2, 0.5);
        double retreat = GE_RETREAT * k + GE_RETREAT_OFFSET;
        return cn - GE_C - retreat * GE_GRAD;
    }

    static double hinterlandAt(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return hinterland(i, j);
        if (tx == 0.0) {
            double a = hinterland(i, j), c = hinterland(i, j + 1);
            return a + (c - a) * tz;
        }
        if (tz == 0.0) {
            double a = hinterland(i, j), b = hinterland(i + 1, j);
            return a + (b - a) * tx;
        }
        double a = hinterland(i, j), b = hinterland(i + 1, j), c = hinterland(i, j + 1), d = hinterland(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static double rawCrustAtNode(State st, int i, int j) {
        RawGeo rg = st.rawGeo.getIfPresent(i, j);
        if (rg != null) return rg.g[6];
        return MacroTerrain.crustValue((double) i * GEO, (double) j * GEO);
    }

    static double hinterland(int i, int j) {
        State st = state();
        long key = HashKeys.of(i, j);
        Double v = st.hint.getByKey(key);
        if (v != null) return v;
        double[] g0 = rawGeoNode(i, j).g;
        double r = 0;
        double gate = sstep(GE_C - 0.25, GE_C - 0.16, g0[6]) * sstep(500.0, 750.0, Math.min(1e5, g0[7])) * (1.0 - sstep(80.0, 105.0, g0[0]));
        if (gate > 0.0) {
            double gx = rawCrustAtNode(st, i + 1, j) - rawCrustAtNode(st, i - 1, j);
            double gz = rawCrustAtNode(st, i, j + 1) - rawCrustAtNode(st, i, j - 1);
            double gl = Math.sqrt(gx * gx + gz * gz);
            if (gl > 1e-6) {
                double x = (double) i * GEO, z = (double) j * GEO, m = -1e9;
                for (double d : new double[] {300, 600, 900}) m = Math.max(m, MacroTerrain.height(x + gx / gl * d, z + gz / gl * d));
                r = gate * Math.max(0, m - 63);
            }
        }
        return st.hint.putIfAbsentAndGetByKey(key, r);
    }
}
