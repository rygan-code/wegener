package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;

import static com.wegener.terrain.GeologyGrid64.GEO;
import static com.wegener.terrain.GeologyGrid64.GEO17_TABLE_PRE_W;
import static com.wegener.terrain.GeologyGrid64.IDX_ARID;
import static com.wegener.terrain.GeologyGrid64.IDX_BR;
import static com.wegener.terrain.GeologyGrid64.IDX_CRAT;
import static com.wegener.terrain.GeologyGrid64.IDX_HILL;
import static com.wegener.terrain.GeologyGrid64.IDX_H_NODE;
import static com.wegener.terrain.GeologyGrid64.IDX_K;
import static com.wegener.terrain.GeologyGrid64.IDX_MTN;
import static com.wegener.terrain.GeologyGrid64.IDX_PRECIP;
import static com.wegener.terrain.GeologyGrid64.IDX_SED;
import static com.wegener.terrain.GeologyGrid64.IDX_SOFT;
import static com.wegener.terrain.GeologyGrid64.IDX_TABLE_PRE_W;
import static com.wegener.terrain.GeologyGrid64.IDX_TEMP;
import static com.wegener.terrain.GeologyGrid64.IDX_U;
import static com.wegener.terrain.GeologyGrid64.Memo;
import static com.wegener.terrain.GeologyGrid64.State;
import static com.wegener.terrain.GeologyGrid64.fbm;
import static com.wegener.terrain.GeologyGrid64.geo;
import static com.wegener.terrain.GeologyGrid64.geoAt;
import static com.wegener.terrain.GeologyGrid64.geoInto;
import static com.wegener.terrain.GeologyGrid64.hash;
import static com.wegener.terrain.GeologyGrid64.memo;
import static com.wegener.terrain.GeologyGrid64.node;
import static com.wegener.terrain.GeologyGrid64.oceanGeoInto;
import static com.wegener.terrain.GeologyGrid64.rawMemo;
import static com.wegener.terrain.GeologyGrid64.ridged;
import static com.wegener.terrain.GeologyGrid64.softRidged;
import static com.wegener.terrain.GeologyGrid64.sstep;
import static com.wegener.terrain.GeologyGrid64.state;
import static com.wegener.terrain.GeologyGrid64.u01;
import static com.wegener.terrain.GeologyGrid64.waterProbe;

/**
 * 中小尺度基岩起伏、风成沙海与沙丘、静水冻胀丘、恶地峡谷省权重、海底起伏与流域剖析指标协作者
 * （从 {@link Relief} 拆出，与原实现逐位一致）。
 */
final class MicroReliefAndDunes {
    private MicroReliefAndDunes() {}

    // P-1 亚格起伏常量（各省份幅度、波长与平缓系数）
    static final double BASE_AMP = 2.5, BASE_SED_DAMP = 0.5, KNOB_AMP = 3.5, KNOB_WL = 135;
    static final double HILL_PROV_AMP = 7.0, BR_RELIEF_AMP = 3.5, MTN_CRAG_SHARE = 0.033, MTN_CRAG_WL = 175, ARID_RELIEF_DAMP = 0.25;
    static final double MESO_WL = 150, MESO_HILL_WL = 160, MESO_PERSIST = 0.5;
    static final int MESO_OCT = 3;
    static final double MICRO_SHARE = 0.3, MICRO_GLAC_AMP = 2.5, MICRO_WL = 35, MICRO_PERSIST = 0.5;
    static final int MICRO_OCT = 2;
    // P-2 低地缓丘常量
    static final double UNDUL_L_AMP = 1.8, UNDUL_L_WL = 64, UNDUL_S_AMP = 0.8, UNDUL_S_WL = 28, UNDUL_PERSIST = 0.5;
    static final int UNDUL_OCT = 2;
    static final double DRAIN_UK = 0.12, DRAIN_U0 = 22, DRAIN_KB = 0.5;
    static final double BAD_INC_LO = 14.5, BAD_INC_HI = 25.0;
    static final double PINGO_CELL = 160.0;

    static double brWeight(double br) {
        return Math.min(1.0, Math.max(0.0, br / 65.0));
    }

    /** 共享基岩中/微尺度起伏核心（meso + knob + crag，按需加 micro + undul），四路复用逐位一致。 */
    private static double evalBaseRelief(long s, double x, double z, double[] g, double flat, boolean withMicroUndul) {
        double mtn = g[IDX_MTN], crat = g[IDX_CRAT], sed = g[IDX_SED], hill = g[IDX_HILL], br = g[IDX_BR];
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[IDX_ARID];
        double f150 = fbm(s ^ 0x5E11L, x, z, MESO_WL, MESO_OCT, MESO_PERSIST);
        double mh = Math.min(1, hill);
        double mesoN = mh > 0 ? f150 + (fbm(s ^ 0x5E19L, x, z, MESO_HILL_WL, MESO_OCT, MESO_PERSIST) - f150) * mh : f150;
        double meso = flat * (aBase + aHill) * (1 - ARID_RELIEF_DAMP * arid) * mesoN;
        double knob = aKnob > 0 ? aKnob * (ridged(s ^ 0x5E12L, x, z, KNOB_WL) - 0.555) * 2.5 : 0;
        double crag = aMtn > 0 ? aMtn * (ridged(s ^ 0x5E13L, x, z, MTN_CRAG_WL) - 0.555) * 2.5 : 0;
        if (!withMicroUndul) {
            return meso + knob + crag;
        }
        double glac = sstep(-2, -9, g[IDX_TEMP]) * sstep(0.12, 0.30, g[IDX_PRECIP]);
        double micro = flat * (MICRO_SHARE * (aBase + aHill + aKnob) + MICRO_GLAC_AMP * glac)
            * fbm(s ^ 0x5E14L, x, z, MICRO_WL, MICRO_OCT, MICRO_PERSIST);
        double lowland = (1 - mh) * (1 - sstep(20, 60, mtn)) * flat;
        double undul = lowland > 0 ? lowland * (1 - 0.4 * sed) * (1 - ARID_RELIEF_DAMP * arid)
            * (UNDUL_L_AMP * fbm(s ^ 0x5E21L, x, z, UNDUL_L_WL, UNDUL_OCT, UNDUL_PERSIST)
             + UNDUL_S_AMP * fbm(s ^ 0x5E22L, x, z, UNDUL_S_WL, UNDUL_OCT, UNDUL_PERSIST)) : 0;
        return meso + knob + crag + micro + undul;
    }

    /** 共享地质省份崎岖度指标核心（供 {@link #pondMountainDrainOrReject} 与 {@link #staticDrain} 复用）。 */
    private static double computeDrain(double[] g, double fc) {
        double mtn = g[IDX_MTN], crat = g[IDX_CRAT], sed = g[IDX_SED], hill = g[IDX_HILL], br = g[IDX_BR];
        double aBase = BASE_AMP * (1 - BASE_SED_DAMP * sed);
        double aKnob = KNOB_AMP * crat;
        double aHill = HILL_PROV_AMP * hill + BR_RELIEF_AMP * brWeight(br);
        double aMtn = MTN_CRAG_SHARE * Math.max(0, mtn);
        double arid = g[IDX_ARID];
        double inc = DRAIN_UK * Math.max(0, g[IDX_U] - DRAIN_U0) * (DRAIN_KB + g[IDX_K]);
        return fc * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - ARID_RELIEF_DAMP * arid) + inc);
    }

    static double climateMesoAt(double x, double z, double h1, boolean noHydro) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        Memo rm = memo(state());
        double[] g = noHydro ? rm.gStaticParts : rm.gParts;
        geoInto(x, z, g);
        return fc * evalBaseRelief(MacroClimate.seed(), x, z, g, 1.0, false);
    }

    static double evalNoHydro(double x, double z, double h1, boolean withDrain, double[] out3) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        double inlandW = (fc >= 1.0 || h1 <= 64.5) ? 0.0
            : sstep(0.28, 0.55, MacroClimate.continentality(x, z));
        double undulEnv = Math.max(fc, inlandW * sstep(64.5, 68.0, h1));
        if (undulEnv <= 0) {
            if (out3 != null) { out3[0] = 0.0; out3[1] = 0.0; out3[2] = 0.0; }
            return 0.0;
        }
        double[] g = memo(state()).gStaticParts;
        geoInto(x, z, g);
        double p0 = undulEnv * evalBaseRelief(MacroClimate.seed(), x, z, g, 1.0, true);
        if (out3 != null) {
            out3[0] = p0;
            out3[1] = 0.0;
            out3[2] = 0.0;
        }
        return p0;
    }

    static double pondMountainDrainOrReject(double x, double z, double h1, double drainMax, double liftMax) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        double[] g = memo(state()).gPond;
        geoInto(x, z, g);
        double fcDrain = computeDrain(g, fc);
        if (fcDrain > drainMax) return -1.0;
        double p0 = fc * evalBaseRelief(MacroClimate.seed(), x, z, g, 1.0, true);
        return Math.max(0.0, 0.6 * p0) + fcDrain > liftMax ? -1.0 : fcDrain;
    }

    static double staticDrain(double x, double z, double h1) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        if (fc <= 0.0) return 0.0;
        double[] g = memo(state()).gPond;
        geoInto(x, z, g);
        return computeDrain(g, fc);
    }

    static void partsInto(double x, double z, double h1, boolean probeInselbergs, double[] out) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);
        double inlandW = (fc >= 1.0 || h1 <= 62.90) ? 0.0 : com.wegener.erosion.WaterMask.inlandLowlandFade(x, z, h1);
        double undulEnv = Math.max(fc, inlandW * sstep(64.5, 68.0, h1));
        if (undulEnv <= 0 && inlandW <= 0) {
            out[0] = 0; out[1] = 0; out[2] = 0;
            if (out.length >= 4) out[3] = 0;
            return;
        }
        Memo rm = memo(state());
        double[] g = probeInselbergs ? rm.gParts : rm.gStaticParts;
        geoInto(x, z, g);
        long s = MacroClimate.seed();
        double flat = 1.0 - 0.70 * sstep(0.12, 0.55, g[GEO17_TABLE_PRE_W]);
        double baseRel = evalBaseRelief(s, x, z, g, flat, true);
        double t = g[IDX_TEMP], p = g[IDX_PRECIP], mtn = g[IDX_MTN];
        double dunes = (t >= 8.0 && p < 0.24 && mtn < 32.0) ? duneReliefLazy(s, x, z, g, h1, fc, inlandW) : 0.0;
        double pingos = (probeInselbergs && t < 1.0) ? pingoRelief(s, x, z, h1, fc, inlandW) : 0.0;
        out[0] = undulEnv * baseRel;
        out[2] = 0.0;
        double nonCliff = dunes + pingos;
        if (out.length >= 4) {
            out[1] = 0.0;
            out[3] = nonCliff;
        } else {
            out[1] = nonCliff;
        }
    }

    // ===== 流域剖析指标 =====

    private static double q512Bilinear(Memo m, double x, double z) {
        if (!com.wegener.hydro.MacroHydro.isBound()) return 0.0;
        double u = (x - 256.0) / 512.0, v = (z - 256.0) / 512.0;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double tx = u - i, tz = v - j;
        double q00 = q512Cached(m, i, j), q10 = q512Cached(m, i + 1, j);
        double q01 = q512Cached(m, i, j + 1), q11 = q512Cached(m, i + 1, j + 1);
        double a = q00 + (q10 - q00) * tx;
        double b = q01 + (q11 - q01) * tx;
        return a + (b - a) * tz;
    }

    private static double q512Cached(Memo m, int ci, int cj) {
        long kk = HashKeys.of(ci, cj);
        int slot = (ci * 31 + cj) & 63;
        if (m.qOk[slot] && m.qk[slot] == kk) return m.qv[slot];
        double q = com.wegener.hydro.MacroHydro.cellQ(ci, cj);
        m.qk[slot] = kk;
        m.qv[slot] = q;
        m.qOk[slot] = true;
        return q;
    }

    /** 64 格节点缓存的流域剖析指标（融合水系流功率代理与 FastScape Stage-1 负向下切深度，>= 0）。 */
    static double dissectionIndex(double x, double z) {
        State st = state();
        Memo m = memo(st);
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        if (tx == 0.0 && tz == 0.0) return dissectNode(st, m, i, j);
        if (tx == 0.0) {
            double a = dissectNode(st, m, i, j);
            return a + (dissectNode(st, m, i, j + 1) - a) * tz;
        }
        if (tz == 0.0) {
            double a = dissectNode(st, m, i, j);
            return a + (dissectNode(st, m, i + 1, j) - a) * tx;
        }
        double a = dissectNode(st, m, i, j), b = dissectNode(st, m, i + 1, j);
        double c = dissectNode(st, m, i, j + 1), d = dissectNode(st, m, i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static double dissectNode(State st, Memo m, int i, int j) {
        long key = HashKeys.of(i, j);
        int slot = (i * 31 + j) & 4095;
        if (m.dOk[slot] && m.dk[slot] == key) return m.dv[slot];
        Double cached = st.dissectNodes.getByKey(key);
        double v;
        if (cached != null) {
            v = cached;
        } else {
            double[] n0 = node(i, j);
            double hc = n0[IDX_H_NODE];
            if (hc <= 63.0) {
                v = 0.0;
            } else {
                double gx = (node(i + 1, j)[IDX_H_NODE] - node(i - 1, j)[IDX_H_NODE]) / 128.0;
                double gz = (node(i, j + 1)[IDX_H_NODE] - node(i, j - 1)[IDX_H_NODE]) / 128.0;
                double s = Math.hypot(gx, gz);
                double x = (double) i * GEO, z = (double) j * GEO;
                double vf = TectonicScarpsAndKarst.youngVolcanoFade(x, z);
                double sp = 0.0;
                if (s > 0.0 && vf > 0.0) {
                    Geology.atKB(x, z, m.kb);
                    double geoMod = (0.58 + 0.85 * m.kb[0]) * (0.72 + 1.6 * Math.min(0.45, m.kb[1]));
                    double a = Math.max(1.0, q512Bilinear(m, x, z) * 16.0);
                    double alpAtten = 1.0 - 0.40 * sstep(145.0, 250.0, hc);
                    sp = Math.min(48.0, 17.55 * geoMod * alpAtten * vf * Math.sqrt(a / 64.0) * Math.min(2.0, s / 0.19));
                }
                double fsCut = (hc > 75.0 && (n0[IDX_MTN] > 4.0 || n0[IDX_HILL] > 0.05 || n0[IDX_BR] > 2.0
                    || n0[IDX_CRAT] > 0.25 || (n0[IDX_SED] > 0.18 && n0[IDX_ARID] > 0.42) || n0[IDX_TABLE_PRE_W] > 0.04))
                    ? com.wegener.erosion.MountainFastScape.macroIncisionDepth(x, z)
                    : 0.0;
                v = Math.min(48.0, Math.max(sp, fsCut));
            }
            v = st.dissectNodes.putIfAbsentAndGetByKey(key, v);
        }
        m.dk[slot] = key;
        m.dv[slot] = v;
        m.dOk[slot] = true;
        return v;
    }

    // ===== 恶地省权重 =====

    static boolean badlandsPreGate(double x, double z, double h1) {
        if (h1 <= 72.0 || h1 >= 265.0) return false;
        double[] g = rawMemo().gStaticParts;
        geoInto(x, z, g);
        double sub = Math.max(g[IDX_SED], 0.8 * g[IDX_CRAT]);
        if (sub <= 0.15 || g[IDX_ARID] <= 0.56 || g[IDX_PRECIP] >= 0.27 || g[IDX_TEMP] <= 4.0 || g[IDX_MTN] >= 80.0) return false;
        double m = Math.min(sstep(0.15, 0.55, sub),
            Math.min(Math.min(sstep(0.56, 0.84, g[IDX_ARID]) * (1.0 - sstep(0.20, 0.27, g[IDX_PRECIP])), sstep(4.0, 10.0, g[IDX_TEMP])),
                     Math.min(1.0 - sstep(35.0, 80.0, g[IDX_MTN]), sstep(72.0, 92.0, h1))));
        return m > 0.50;
    }

    static double badlands(double x, double z) {
        return badlandsW(MacroClimate.seed(), x, z, geo(x, z));
    }

    static double badlandsW(long s, double x, double z, double[] g) {
        double sub = Math.max(g[IDX_SED], 0.8 * g[IDX_CRAT]);
        if (sub <= 0.15 || g[IDX_ARID] <= 0.56 || g[IDX_PRECIP] >= 0.27 || g[IDX_TEMP] <= 4.0 || g[IDX_MTN] >= 80.0) return 0.0;
        double h0 = MacroTerrain.height(x, z);
        if (h0 <= 72.0) return 0.0;
        double aridDryW = sstep(0.56, 0.84, g[IDX_ARID]) * (1.0 - sstep(0.20, 0.27, g[IDX_PRECIP]));
        double provW = Math.min(sstep(0.15, 0.55, sub),
            Math.min(Math.min(aridDryW, sstep(4.0, 10.0, g[IDX_TEMP])),
                     Math.min(1.0 - sstep(35.0, 80.0, g[IDX_MTN]), sstep(72.0, 92.0, h0))));
        if (provW <= 0.0) return 0.0;
        double fsReg = com.wegener.erosion.MountainFastScape.macroBadlandsRegimeAt(x, z);
        boolean hasFsReg = !Double.isNaN(fsReg);
        if (hasFsReg) {
            double regGate = sstep(0.20, 0.48, fsReg);
            if (regGate <= 0.0) return 0.0;
            provW *= regGate;
        }
        double ergKeep = 1.0;
        if (g[IDX_TEMP] > 8.0 && g[IDX_PRECIP] < 0.24 && g[IDX_MTN] < 32.0) {
            double ergMask = sstep(8.0, 12.0, g[IDX_TEMP])
                * sstep(0.24, 0.18, g[IDX_PRECIP])
                * (1.0 - sstep(24.0, 32.0, g[IDX_MTN]))
                * sstep(0.46, 0.62, aridErgFactorWithGeo(s, x, z, g));
            if (ergMask >= 1.0) return 0.0;
            ergKeep = 1.0 - ergMask;
        }
        double fsSignal = 0.0;
        double sl128 = 0.0;
        double[] fs4 = memo(state()).fs4;
        boolean hasFs = com.wegener.erosion.MountainFastScape.sampleMacroDissectionInto(x, z, fs4);
        if (hasFs) {
            double incHere = Math.max(0.0, -fs4[0]);
            sl128 = fs4[1];
            double localReliefC = fs4[3];
            double slopeGate = 0.42 + 0.58 * sstep(0.050, 0.115, sl128);
            double trueInc = Math.min(incHere, 1.25 * localReliefC);
            fsSignal = Math.max(Math.max(trueInc, 0.90 * localReliefC) * slopeGate,
                62.0 * sl128 * sstep(0.055, 0.175, sl128));
        }
        double dissectDrive = hasFs ? fsSignal : dissectionIndex(x, z);
        double incW = sstep(BAD_INC_LO, BAD_INC_HI, dissectDrive);
        if (incW <= 0.0) return 0.0;
        double tableYield = 1.0 - 0.68 * sstep(0.30, 0.65, g[GEO17_TABLE_PRE_W]) * (1.0 - sstep(0.14, 0.28, sl128));
        return provW * incW * ergKeep * tableYield;
    }

    // ===== 静水冻胀丘（Pingo）=====

    private static boolean dryPingoFootprint(long gx, long gz, double cx, double cz, double r) {
        State st = state();
        long k = HashKeys.of(gx, gz);
        Boolean v = st.pingoDry.getByKey(k);
        if (v == null) {
            v = st.pingoDry.putIfAbsentAndGetByKey(k, !waterProbe().wet(cx, cz, r * 1.35 + 6.0));
        }
        return v;
    }

    private static double[] pingoSiteAt(long s, double x, double z, boolean checkWater) {
        long gx0 = (long) Math.floor(x / PINGO_CELL), gz0 = (long) Math.floor(z / PINGO_CELL);
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                long h = hash(s ^ 0x91A60L, gx, gz);
                double cx = (gx + 0.20 + 0.60 * u01(hash(h, 1, 0))) * PINGO_CELL;
                double cz = (gz + 0.20 + 0.60 * u01(hash(h, 2, 0))) * PINGO_CELL;
                double r = 14.0 + 10.0 * u01(hash(h, 3, 0));
                double dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz > 2.2 * r * r) continue;
                double[] g = geo(cx, cz);
                double hc = geoAt(cx, cz, IDX_H_NODE);
                if (hc < 63.9 || hc > 122.0 || g[IDX_TEMP] >= -3.5 || g[IDX_MTN] >= 22.0 || g[IDX_HILL] >= 0.42) continue;
                double env = sstep(-3.5, -7.5, g[IDX_TEMP])
                           * (0.25 + 0.75 * Math.max(g[IDX_SED], sstep(0.25, 0.55, g[IDX_SOFT])))
                           * (1.0 - sstep(10.0, 22.0, g[IDX_MTN]))
                           * (1.0 - sstep(0.18, 0.42, g[IDX_HILL]))
                           * Math.max(sstep(64.5, 68.0, hc), com.wegener.erosion.WaterMask.inlandLowlandFade(cx, cz, hc))
                           * (1.0 - sstep(105.0, 122.0, hc));
                if (u01(hash(h, 4, 0)) >= 0.14 * env) continue;
                if (checkWater && !dryPingoFootprint(gx, gz, cx, cz, r)) continue;
                double ex = 0.82 + 0.36 * u01(hash(h, 6, 0));
                double ang = Math.PI * u01(hash(h, 7, 0));
                double p1 = 6.283 * u01(hash(h, 9, 0));
                double ca = Math.cos(ang), sa = Math.sin(ang);
                double u = (dx * ca + dz * sa) / (r * ex), v = (-dx * sa + dz * ca) * ex / r;
                double th = Math.atan2(v, u);
                double shape = 1.0 + 0.08 * Math.cos(2.0 * th + p1);
                double q = Math.sqrt(u * u + v * v) / shape;
                if (q >= 1.0) continue;
                double hp = (4.5 + 5.0 * u01(hash(h, 5, 0))) * Math.min(1.0, 0.55 + 0.55 * env);
                double dome = (1.0 - q * q) * (1.0 - q * q);
                boolean collapsed = hp >= 8.5 && u01(hash(h, 8, 0)) < 0.30;
                double collapse = collapsed ? 0.38 * hp * Math.exp(-(q * q) / 0.09) : 0.0;
                double delta = Math.max(0.0, hp * dome - collapse);
                return new double[]{q, delta, collapsed ? 1.0 : 0.0, r};
            }
        }
        return null;
    }

    static double pingoRelief(long s, double x, double z, double h1, double fc, double inlandW) {
        if (h1 <= 63.8 || h1 >= 125.0) return 0.0;
        double fade = Math.max(fc * sstep(64.2, 66.5, h1), inlandW * sstep(63.8, 64.8, h1));
        if (fade <= 0.0) return 0.0;
        double[] info = pingoSiteAt(s, x, z, true);
        if (info == null) return 0.0;
        return info[1] * fade * (1.0 - sstep(110.0, 125.0, h1));
    }

    static double[] pingoCoreInfo(double x, double z) {
        return pingoSiteAt(MacroClimate.seed(), x, z, true);
    }

    // ===== 风成沙海与沙丘 =====

    static double aridErgMaskAt(double x, double z, double[] v) {
        if (v[IDX_TEMP] <= 8.0 || v[IDX_PRECIP] >= 0.24 || v[IDX_MTN] >= 32.0) return 0.0;
        double erg = aridErgFactorWithGeo(MacroClimate.seed(), x, z, v);
        return sstep(8.0, 12.0, v[IDX_TEMP])
            * sstep(0.24, 0.18, v[IDX_PRECIP])
            * (1.0 - sstep(24.0, 32.0, v[IDX_MTN]))
            * sstep(0.46, 0.62, erg);
    }

    static double aridErgFactor(double x, double z) {
        double[] g = geo(x, z);
        double t = g[IDX_TEMP], p = g[IDX_PRECIP], mtn = g[IDX_MTN];
        if (t < 6.5 || p >= 0.26 || mtn >= 34.0) return -1.0;
        double climW = sstep(6.5, 9.5, t)
            * sstep(0.26, 0.21, p)
            * (1.0 - sstep(26.0, 34.0, mtn));
        if (climW <= 0.0) return -1.0;
        double v = Math.max(0.0, Math.min(1.0, aridErgFactorWithGeo(MacroClimate.seed(), x, z, g)));
        return v * climW;
    }

    private static double aridErgFactorWithGeo(long s, double x, double z, double[] g) {
        double h0 = geoAt(x, z, IDX_H_NODE);
        double hAvg = 0.25 * (geoAt(x + 384.0, z, IDX_H_NODE) + geoAt(x - 384.0, z, IDX_H_NODE)
            + geoAt(x, z + 384.0, IDX_H_NODE) + geoAt(x, z - 384.0, IDX_H_NODE));
        double basinW = sstep(-12.0, 12.0, hAvg - h0);
        double[] wind = MacroClimate.windUpwindPublic(z);
        double hUp = geoAt(x + 384.0 * wind[0], z + 384.0 * wind[1], IDX_H_NODE);
        double leeW = sstep(-10.0, 12.0, hUp - h0);
        double sed = Math.max(0.0, Math.min(1.0, g[IDX_SED]));
        double crat = Math.max(0.0, Math.min(1.0, g[IDX_CRAT]));
        double lowU = 1.0 - sstep(10.0, 36.0, g[IDX_U]);
        double lithW = 0.50 * sed + 0.30 * (1.0 - crat) + 0.20 * lowU;
        double patch = 0.5 + 0.5 * fbm(s ^ 0xD04E0L, x, z, 640.0, 2, 0.5);
        return 0.78 * (0.44 * lithW + 0.32 * basinW + 0.24 * leeW) + 0.22 * patch;
    }

    private static double aridSample(double px, double pz) {
        double tS = geoAt(px, pz, IDX_TEMP);
        if (tS < 8.0) return 0.0;
        double pS = geoAt(px, pz, IDX_PRECIP);
        if (pS >= 0.24) return 0.0;
        double mS = geoAt(px, pz, IDX_MTN);
        if (mS >= 42.0) return 0.0;
        return sstep(0.24, 0.12, pS) * sstep(8.0, 14.0, tS) * (1.0 - sstep(22.0, 42.0, mS));
    }

    private static double desertFetchFactor(double x, double z, double ux, double uz) {
        double near4 = 0.25 * (aridSample(x + 384.0, z) + aridSample(x - 384.0, z)
                             + aridSample(x, z + 384.0) + aridSample(x, z - 384.0));
        double far4 = 0.25 * (aridSample(x + 896.0, z) + aridSample(x - 896.0, z)
                            + aridSample(x, z + 896.0) + aridSample(x, z - 896.0));
        double up2 = 0.5 * (aridSample(x + 512.0 * ux, z + 512.0 * uz)
                          + aridSample(x + 1024.0 * ux, z + 1024.0 * uz));
        return Math.max(0.0, Math.min(1.0, 0.35 * near4 + 0.35 * far4 + 0.30 * up2));
    }

    private static double orientedDuneWave(long s, double x, double z, double ux, double uz, double posMode, double fetch) {
        double along = x * ux + z * uz;
        double cross = -x * uz + z * ux;
        // 沙丘脊线弯曲以垂直风向（cross）横向蜿蜒为主，顺风向仅留极长尺度缓变，杜绝顺风向波距挤压击穿干沙 32°–34° 安息角；
        // 主波长 160 格匹配 15–20 格巨型沙丘真实长高比（λ/H ≈ 8–10），在保留沙丘高度的同时令理论滑落面坡度全局有界。
        double aWarp = along + 26.0 * fbm(s ^ 0xD04E1L, along * 0.18, cross, 220.0, 2, 0.5)
                             + 6.0 * fbm(s ^ 0xD04E3L, along * 0.18, cross, 96.0, 2, 0.5);
        double phase = (aWarp / 160.0) * (2.0 * Math.PI);
        double wave = Math.sin(phase) + 0.28 * Math.sin(2.0 * phase) + 0.04 * Math.sin(3.0 * phase);
        double trainEnv = 0.45 + 0.55 * sstep(-0.55, 0.65, fbm(s ^ 0xD04E2L, along * 0.65, cross * 1.15, 220.0, 2, 0.5));
        double symAmp = 4.4 + 3.6 * fetch;
        double sym = symAmp * trainEnv * wave;
        if (posMode <= 0.0) return sym;
        double posWave = Math.max(0.0, 0.50 * (wave + 1.15));
        double posAmp = 6.5 + 11.5 * fetch;
        double megaSwell = 2.8 * fetch * (0.5 + 0.5 * fbm(s ^ 0xD04E4L, along * 0.5, cross * 0.85, 280.0, 2, 0.5));
        double pos = posAmp * trainEnv * posWave + megaSwell * trainEnv;
        return sym + (pos - sym) * posMode;
    }

    private static double duneReliefLazy(long s, double x, double z, double[] g, double h1, double fc, double inlandW) {
        double duneFade = Math.max(fc * sstep(65.5, 68.5, h1), inlandW * sstep(63.4, 64.5, h1));
        if (duneFade <= 0.0) return 0.0;
        double erg = aridErgFactorWithGeo(s, x, z, g);
        double ergW = sstep(0.42, 0.62, erg);
        if (ergW <= 0.0) return 0.0;
        double dryW = sstep(0.24, 0.10, g[IDX_PRECIP]) * sstep(8.0, 14.0, g[IDX_TEMP]) * (1.0 - sstep(18.0, 32.0, g[IDX_MTN]));
        if (dryW <= 0.0) return 0.0;
        double badW = (h1 > 72.0 && g[IDX_ARID] > 0.50) ? badlandsW(s, x, z, g) : 0.0;
        if (badW >= 0.25) return 0.0;
        double tableW = (h1 > 72.0 && g[GEO17_TABLE_PRE_W] > 0.04) ? sstep(0.04, 0.25, TectonicScarpsAndKarst.tablelandGate(x, z)) : 0.0;
        if (tableW >= 1.0) return 0.0;
        double maskFade = (1.0 - sstep(0.0, 0.25, badW)) * (1.0 - tableW);
        double posMode = 1.0 - sstep(68.0, 75.0, h1);
        final double DUNE_BAND = 512.0;
        double bz = z / DUNE_BAND - 0.5;
        int k0 = (int) Math.floor(bz);
        double tz = sstep(0.0, 1.0, bz - k0);
        double[] w0 = MacroClimate.windUpwindPublic((k0 + 0.5) * DUNE_BAND);
        double[] w1 = MacroClimate.windUpwindPublic((k0 + 1.5) * DUNE_BAND);
        double fetch0 = desertFetchFactor(x, z, w0[0], w0[1]);
        double val;
        if (Math.abs(w0[0] - w1[0]) < 1e-6 && Math.abs(w0[1] - w1[1]) < 1e-6) {
            val = orientedDuneWave(s, x, z, w0[0], w0[1], posMode, fetch0);
        } else {
            double v0 = orientedDuneWave(s, x, z, w0[0], w0[1], posMode, fetch0);
            double fetch1 = desertFetchFactor(x, z, w1[0], w1[1]);
            double v1 = orientedDuneWave(s, x, z, w1[0], w1[1], posMode, fetch1);
            val = v0 + (v1 - v0) * tz;
        }
        return duneFade * ergW * dryW * maskFade * val;
    }

    // ===== 海底中小尺度起伏层 =====

    static double seafloorRelief(double x, double z, double h) {
        if (h >= 60.5) return 0.0;
        double depthFade = sstep(60.5, 52.0, h);
        double floorFade = sstep(-55.0, -45.0, h);
        if (depthFade <= 1e-4 || floorFade <= 1e-4) return 0.0;
        double[] og = rawMemo().gOcean;
        oceanGeoInto(x, z, og);
        double crust = og[0], ridgeW = og[1], trenchW = og[2];
        double marineMask = 1.0 - sstep(0.56, 0.72, crust);
        if (marineMask <= 1e-4) return 0.0;

        long s = MacroClimate.seed();
        double abyssW = (1.0 - sstep(0.18, 0.42, crust)) * (1.0 - 0.55 * ridgeW);
        double abyss = abyssW > 0.01
            ? abyssW * (3.6 * fbm(s ^ 0x5EA11L, x, z, 112.0, 2, 0.5)
                + 2.4 * (softRidged(s ^ 0x5EA12L, x, z, 54.0, 0.28) - 0.56) * 2.2
                + 1.1 * fbm(s ^ 0x5EA13L, x, z, 28.0, 2, 0.5))
            : 0.0;
        double ridge = ridgeW > 0.01
            ? ridgeW * (6.2 * (softRidged(s ^ 0x5EA21L, x, z, 74.0, 0.25) - 0.54) * 2.0
                + 2.2 * fbm(s ^ 0x5EA22L, x, z, 34.0, 2, 0.5))
            : 0.0;
        double shelfW = sstep(0.22, 0.48, crust) * sstep(16.0, 34.0, h);
        double shelf = shelfW > 0.01
            ? shelfW * (2.8 * fbm(s ^ 0x5EA31L, x, z, 94.0, 2, 0.5)
                + 1.5 * fbm(s ^ 0x5EA32L, x, z, 38.0, 2, 0.5))
            : 0.0;
        double slopeW = sstep(0.12, 0.34, crust) * (1.0 - sstep(0.50, 0.68, crust))
            * sstep(-32.0, -14.0, h) * (1.0 - sstep(28.0, 44.0, h));
        double slopeCanyon = slopeW > 0.01
            ? slopeW * (4.6 * (softRidged(s ^ 0x5EA33L, x, z, 82.0, 0.28) - 0.56) * 2.0)
            : 0.0;
        double trench = trenchW > 0.01
            ? trenchW * (4.4 * (softRidged(s ^ 0x5EA41L, x, z, 68.0, 0.28) - 0.56) * 2.0
                + 1.4 * fbm(s ^ 0x5EA42L, x, z, 32.0, 2, 0.5))
            : 0.0;

        double delta = (abyss + ridge + shelf + slopeCanyon + trench) * marineMask * depthFade * floorFade;
        if (delta > 0.0) {
            double cap = Math.max(0.0, 60.2 - h);
            delta = cap > 0.0 ? cap * delta / Math.sqrt(cap * cap + delta * delta) : 0.0;
        } else if (delta < 0.0) {
            double room = Math.max(0.0, h - (-55.2));
            delta = room > 0.0 ? -room * (-delta) / Math.sqrt(room * room + delta * delta) : 0.0;
        }
        return delta;
    }
}
