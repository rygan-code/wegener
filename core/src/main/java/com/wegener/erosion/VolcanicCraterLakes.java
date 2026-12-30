package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 火山口湖与黄石型破火山口湖（Caldera Lake）口沿封闭约束与液面计算协作者（从 {@link MacroErosion} 拆出，逐位一致）。
 */
final class VolcanicCraterLakes {
    private VolcanicCraterLakes() {}

    private static final class CraterState {
        final long climateEpoch, erosionEpoch;
        final ConcurrentHashMap<Long, Double> map = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> coarseMap = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Double> stage1Map = new ConcurrentHashMap<>();

        CraterState(long climateEpoch, long erosionEpoch) {
            this.climateEpoch = climateEpoch;
            this.erosionEpoch = erosionEpoch;
        }
    }

    private static volatile CraterState STATE;

    static void clearState() {
        STATE = null;
    }

    private static CraterState craterStateObj() {
        long ce = MacroClimate.epoch();
        long ee = MacroErosion.epoch();
        CraterState s = STATE;
        if (s == null || s.climateEpoch != ce || s.erosionEpoch != ee) {
            synchronized (VolcanicCraterLakes.class) {
                ce = MacroClimate.epoch();
                ee = MacroErosion.epoch();
                s = STATE;
                if (s == null || s.climateEpoch != ce || s.erosionEpoch != ee) {
                    s = new CraterState(ce, ee);
                    STATE = s;
                }
            }
        }
        return s;
    }

    private static ConcurrentHashMap<Long, Double> craterCacheForMode(int mode) {
        CraterState cs = craterStateObj();
        return mode == 0 ? cs.map : (mode == 2 ? cs.stage1Map : cs.coarseMap);
    }

    /** 火山口信息 {液面, 岩浆(1)/水(0), 到中心距离 / 火山口半径}；不在 1.35 倍半径内返回 {@code null}。 */
    static double[] crater(double x, double z) {
        return craterInternal(x, z, 0);
    }

    private static double[] craterInternal(double x, double z, int mode) {
        double[] best = null;
        double bestQ = Double.MAX_VALUE;
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo.length > 7 && vo[7] == 2) {
                if (vo[4] > 0.5) continue;
                long vk = MacroTerrain.volcanoKey(vo);
                double re = MacroTerrain.calderaRe(vo[0], vo[1], vo[2], vk, x, z);
                if (re >= 1.35 || re >= bestQ) continue;
                double[] cal = calderaLakeInternal(vo, re, mode);
                if (cal != null) {
                    best = cal;
                    bestQ = re;
                }
                continue;
            }
            int j = (int) vo[4];
            long vk = MacroTerrain.volcanoKey(vo);
            double rc0 = MacroTerrain.craterRadius(vk, j) * vo[2];
            if (rc0 <= 0) continue;
            double d = Math.sqrt((x - vo[0]) * (x - vo[0]) + (z - vo[1]) * (z - vo[1]));
            if (d >= 1.85 * rc0) continue;
            double rc = rc0 * MacroTerrain.craterShape(vk, j, Math.atan2(z - vo[1], x - vo[0]));
            double q = d / rc;
            if (q >= 1.35 || q >= bestQ) continue;
            var cache = craterCacheForMode(mode);
            long key = HashKeys.mix((vk * 31L + j + (long) vo[7] * 7L) << 1);
            Double lv = cache.get(key);
            if (lv == null) {
                lv = Double.NaN;
                if (j == 0 || MacroTerrain.volcanoShare(vo) >= 0.45) {
                    boolean breached = j >= 1 && MacroHydro.isRiverWetColumn(vo[0], vo[1]);
                    double mn = Double.MAX_VALUE;
                    double maxRimDrop = 0.0;
                    if (!breached) {
                        for (int k = 0; k < 36; k++) {
                            double a = k * Math.PI / 18, rr = 1.15 * rc0 * MacroTerrain.craterShape(vk, j, a);
                            double rx = vo[0] + rr * Math.cos(a), rz = vo[1] + rr * Math.sin(a);
                            double fhR = mode != 0
                                ? CoastalDynamics.applyCoarse(rx, rz, MacroErosion.coarsePreCrater(rx, rz, mode == 2))
                                : CoastalDynamics.apply(rx, rz, MacroErosion.finalNoCrater(rx, rz));
                            mn = Math.min(mn, fhR);
                            if (j >= 1) {
                                if (MacroHydro.isRiverWetColumn(rx, rz)) {
                                    breached = true;
                                    break;
                                }
                                double drop = MacroTerrain.height(rx, rz) - fhR;
                                if (drop > maxRimDrop) maxRimDrop = drop;
                            }
                        }
                    }
                    if (!breached && j >= 1) {
                        double fhC = mode != 0
                            ? CoastalDynamics.applyCoarse(vo[0], vo[1], MacroErosion.coarsePreCrater(vo[0], vo[1], mode == 2))
                            : CoastalDynamics.apply(vo[0], vo[1], MacroErosion.finalNoCrater(vo[0], vo[1]));
                        double centerDrop = MacroTerrain.height(vo[0], vo[1]) - fhC;
                        if (maxRimDrop > 18.0 || centerDrop > 18.0) breached = true;
                    }
                    if (!breached) {
                        double l = Math.floor(mn - 2) + 0.5;
                        if (l >= 66) lv = l;
                    }
                }
                if (cache.size() > 48_000) cache.clear();
                cache.put(key, lv);
            }
            if (!lv.isNaN()) {
                best = new double[] {lv, j == 0 ? 1 : 0, q};
                bestQ = q;
            }
        }
        return best;
    }

    /** 0090 黄石型破火山口湖：{液面, 0（水）, 归一距离 re, 2（破火山口）}。 */
    static double[] calderaLake(double[] vo, double re) {
        return calderaLakeInternal(vo, re, 0);
    }

    private static double[] calderaLakeInternal(double[] vo, double re, int mode) {
        if (re >= 1.35) return null;
        var cache = craterCacheForMode(mode);
        long vk = MacroTerrain.volcanoKey(vo);
        long key = HashKeys.mix(((vk * 31L + 15L) << 1) | 1L);
        Double lv = cache.get(key);
        if (lv == null) {
            double rc = MacroTerrain.CAL_RC * vo[2];
            double[] hs = new double[48 * 8 + 1];
            int n = 0;
            hs[n++] = mode != 0 ? MacroErosion.coarsePreCrater(vo[0], vo[1], mode == 2) : MacroErosion.finalNoCrater(vo[0], vo[1]);
            double rim = Double.MAX_VALUE;
            for (int k = 0; k < 48; k++) {
                double a = k * Math.PI / 24;
                double shp = 1 + 0.6 * (MacroTerrain.craterShape(vk, 0, a) - 1);
                for (int f = 1; f <= 8; f++) {
                    double r = 0.1 * f * rc * shp;
                    double px = vo[0] + r * Math.cos(a), pz = vo[1] + r * Math.sin(a);
                    hs[n++] = mode != 0 ? MacroErosion.coarsePreCrater(px, pz, mode == 2) : MacroErosion.finalNoCrater(px, pz);
                }
                double crest = -Double.MAX_VALUE;
                for (double f = 0.9; f <= 1.251; f += 0.05) {
                    double rx = vo[0] + f * rc * shp * Math.cos(a), rz = vo[1] + f * rc * shp * Math.sin(a);
                    double rv = mode != 0 ? MacroErosion.coarsePreCrater(rx, rz, mode == 2) : MacroErosion.finalNoCrater(rx, rz);
                    crest = Math.max(crest, rv);
                }
                rim = Math.min(rim, crest);
            }
            Arrays.sort(hs, 0, n);
            int type = MacroTerrain.calderaType(vo);
            double l = type == MacroTerrain.CAL_CRATER_LAKE ? Math.floor(rim - 3) + 0.5
                : type == MacroTerrain.CAL_MEADOW ? Double.NaN
                : Math.floor(Math.min(hs[(int) ((type == MacroTerrain.CAL_CONES ? 0.10 : 0.18) * n)] + 1, rim - 2)) + 0.5;
            lv = !Double.isNaN(l) && l >= 66 ? l : Double.NaN;
            if (cache.size() > 48_000) cache.clear();
            cache.put(key, lv);
        }
        if (lv.isNaN()) return null;
        return new double[] {lv, 0, re, 2};
    }

    /** 火山口口沿约束（标准精尺度）。 */
    static double withCrater(double x, double z, double h) {
        return withCraterInternal(x, z, h, 0);
    }

    /** 火山口口沿约束（粗尺度 / Stage-1 LOD）。 */
    static double withCraterCoarse(double x, double z, double h, boolean stage1) {
        return withCraterInternal(x, z, h, stage1 ? 2 : 1);
    }

    private static double withCraterInternal(double x, double z, double h, int mode) {
        double[] c = craterInternal(x, z, mode);
        if (c == null) return h;
        double lv = c[0], q = c[2];
        if (c.length > 3) return h;
        if (q < 0.8) return Math.min(h, (lv - 2) + (h - (lv - 2)) * MacroErosion.sstep(0.4, 0.8, q));
        if (q < 0.92) return h;
        double collarW = MacroErosion.sstep(0.92, 1.00, q) * (1.0 - MacroErosion.sstep(1.12, 1.35, q));
        return h + Math.max(0.0, (lv + 1.5) - h) * collarW;
    }

    /** 火山口液体顶 y（含）与类型：{顶, 岩浆(1)/水(0)}；不在口内或地面不低于液面 → null。 */
    static int[] craterFluid(double x, double z) {
        return craterFluidForBed(x, z, Double.NaN);
    }

    /** 以已知最终地面 {@code finalBed} 判定火山口液体顶。 */
    static int[] craterFluidForBed(double x, double z, double finalBed) {
        return craterFluidForBedInternal(x, z, finalBed, 0);
    }

    /** 粗尺度 LOD 专用火山口液体顶判定。 */
    static int[] craterFluidForBedCoarse(double x, double z, double finalBed) {
        int mode = MacroErosion.isStage1LodMode() ? 2 : 1;
        return craterFluidForBedInternal(x, z, finalBed, mode);
    }

    private static int[] craterFluidForBedInternal(double x, double z, double finalBed, int mode) {
        double[] c = craterInternal(x, z, mode);
        if (c == null || c[2] >= 1) return null;
        if (c[0] < 66) return null;
        double lv = MacroErosion.softTopCap(c[0]);
        int t = (int) Math.ceil(lv) - 1;
        double hBed = Double.isNaN(finalBed)
            ? (mode != 0 ? MacroErosion.coarseLodHeightForStage(x, z, mode == 2) : MacroErosion.finalHeight(x, z))
            : finalBed;
        if (t < (int) Math.ceil(hBed)) return null;
        return new int[] {t, (int) c[1]};
    }
}
