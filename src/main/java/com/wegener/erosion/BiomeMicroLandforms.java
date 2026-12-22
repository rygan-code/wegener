package com.wegener.erosion;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.SeedEpoch;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WaterFill;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 纯 Java 离线可测的微地貌站点解析器（零 {@code net.minecraft.*} 依赖）：
 * 统一承载花岗岩岛山（{@code kopje}）、热带喀斯特天然井（{@code cenote}）、
 * 第四纪冰蚀壶穴湖（{@code kettle_lake}）、羊背石（{@code roche_moutonnee}）与北方酸沼浅水池站点缓存，
 * 供 {@code WegenerBiomeLandforms} 方块雕刻与 {@link MacroErosion} 统一地貌探测引擎共享，保证零重复与位一致。
 */
public final class BiomeMicroLandforms {

    public static final double KOPJE_CELL = 96.0;
    public static final double CENOTE_CELL = 112.0;
    public static final double KETTLE_CELL = 80.0;
    public static final double ROCHE_CELL = 88.0;
    public static final double BOG_POOL_CELL = 24.0;
    private static final int SITE_CACHE_MAX = 32_768;
    private static final Site NO_SITE = new Site(0, 0, 0, 0, 1, 0, 64, -1, 64);

    @FunctionalInterface
    public interface SiteFactory {
        Site create(double cx, double cz, double rng);
    }

    public static final class Site {
        public final double cx, cz, r, height, aspect, angle;
        public final int baseY, waterY, bedY;
        public Site(double cx, double cz, double r, double height, double aspect,
                    double angle, int baseY, int waterY, int bedY) {
            this.cx = cx; this.cz = cz; this.r = r; this.height = height;
            this.aspect = aspect; this.angle = angle;
            this.baseY = baseY; this.waterY = waterY; this.bedY = bedY;
        }
        public double cx() { return cx; }
        public double cz() { return cz; }
        public double r() { return r; }
        public double height() { return height; }
        public double aspect() { return aspect; }
        public double angle() { return angle; }
        public int baseY() { return baseY; }
        public int waterY() { return waterY; }
        public int bedY() { return bedY; }
    }

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, Site> sites = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE;

    private BiomeMicroLandforms() {}

    private static State stateFor(long seed) {
        long e = SeedEpoch.world();
        State s = STATE;
        if (s != null && s.seed == seed && s.epoch == e) return s;
        if (!MacroTerrain.isBoundTo(seed)) return new State(seed, e);
        synchronized (BiomeMicroLandforms.class) {
            e = SeedEpoch.world();
            s = STATE;
            if (s == null || s.seed != seed || s.epoch != e) {
                s = new State(seed, e);
                STATE = s;
            }
            return s;
        }
    }

    public static void clearState() {
        STATE = null;
    }

    public static List<Site> findEligibleSites(long seed, double cellSize, long salt, int x0, int z0,
                                               double searchPad, double maxRng, boolean strictLess,
                                               SiteFactory factory) {
        State st = stateFor(seed);
        int padInt = (int) Math.ceil(searchPad);
        int gx0 = Math.floorDiv(x0 - padInt, (int) cellSize);
        int gx1 = Math.floorDiv(x0 + 15 + padInt, (int) cellSize);
        int gz0 = Math.floorDiv(z0 - padInt, (int) cellSize);
        int gz1 = Math.floorDiv(z0 + 15 + padInt, (int) cellSize);
        double midX = x0 + 8.0, midZ = z0 + 8.0;
        double maxR2 = (searchPad + 16.0) * (searchPad + 16.0);
        List<Site> list = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                double rng = hash01(seed, gx, gz, salt);
                if (strictLess ? rng >= maxRng : rng > maxRng) continue;
                double jx = 0.22 + 0.56 * hash01(seed, gx, gz, salt + 1);
                double jz = 0.22 + 0.56 * hash01(seed, gx, gz, salt + 2);
                double cx = (gx + jx) * cellSize;
                double cz = (gz + jz) * cellSize;
                double d2 = (cx - midX) * (cx - midX) + (cz - midZ) * (cz - midZ);
                if (d2 > maxR2) continue;
                long cacheKey = HashKeys.of(gx, gz) ^ (salt * 0x9E3779B97F4A7C15L);
                Site candidate = st.sites.get(cacheKey);
                if (candidate == null) {
                    Site computed = factory.create(cx, cz, rng);
                    candidate = computed != null ? computed : NO_SITE;
                    if (st.sites.size() > SITE_CACHE_MAX) st.sites.clear();
                    Site prev = st.sites.putIfAbsent(cacheKey, candidate);
                    if (prev != null) candidate = prev;
                }
                if (candidate != NO_SITE) {
                    if (list == null) list = new java.util.ArrayList<>(4);
                    list.add(candidate);
                }
            }
        }
        return list;
    }

    public static List<Site> findBogPoolsForChunk(long seed, int x0, int z0) {
        return findEligibleSites(seed, BOG_POOL_CELL, 0xB06900L, x0, z0, 16.0, 0.72, true, (cx, cz, rng) -> {
            if (rng >= 0.72) return null;
            if (MacroClimate.classify(cx, cz) != ClimateZone.BOREAL_BOG) return null;
            long ix = (long) Math.floor(cx), iz = (long) Math.floor(cz);
            double r = 4.2 + 5.6 * hash01(seed, ix, iz, 0xB06901L);
            if (!isDryLandClear(cx, cz, r * 1.22 + 4.0)) return null;
            int[] rim = sampleRimElevation(cx, cz, r + 1.5);
            if (rim[0] < 62 || rim[1] > 103 || (rim[1] - rim[0]) > 2) return null;
            if (rim[0] < 64 && MacroHydro.openSeaFade(cx, cz) >= 0.05) return null;
            int waterY = rim[0] - 1;
            int depth = (r >= 6.8 && hash01(seed, ix, iz, 0xB06902L) < 0.60) ? 2 : 1;
            int bedY = waterY - depth;
            double aspect = 0.65 + 0.35 * hash01(seed, ix, iz, 0xB06903L);
            double angle = hash01(seed, ix, iz, 0xB06904L) * Math.PI;
            return new Site(cx, cz, r, depth, aspect, angle, rim[0], waterY, bedY);
        });
    }

    public static List<Site> findKopjesForChunk(long seed, int x0, int z0) {
        return findEligibleSites(seed, KOPJE_CELL, 0x4097E1L, x0, z0, 24.0, 0.24, false, kopjeSiteFactory(seed));
    }

    public static List<Site> findCenotesForChunk(long seed, int x0, int z0) {
        return findEligibleSites(seed, CENOTE_CELL, 0xCE907EL, x0, z0, 24.0, 0.30, false, cenoteSiteFactory(seed));
    }

    public static List<Site> findKettlesForChunk(long seed, int x0, int z0) {
        return findEligibleSites(seed, KETTLE_CELL, 0x9E771EL, x0, z0, 24.0, 0.24, false, kettleSiteFactory(seed));
    }

    public static List<Site> findRochesForChunk(long seed, int x0, int z0) {
        return findEligibleSites(seed, ROCHE_CELL, 0x40C4E1L, x0, z0, 24.0, 0.22, false, rocheSiteFactory(seed));
    }

    public static SiteFactory kopjeSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.24) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.BASEMENT] < 0.45 || g[Geology.VOLC] >= 0.30) return null;
            double p = MacroClimate.precipitation(cx, cz);
            double t = MacroClimate.temperature(cx, cz);
            if (p > 0.56 || t < 4.0) return null;
            if (!isDryLandClear(cx, cz, 24.0)) return null;
            double rad = 5.2 + 2.4 * hash01(seed, (int) cx, (int) cz, 0x4097E2L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 66 || rim[0] > 148 || rim[1] - rim[0] > 4) return null;
            double h = 3.5 + 3.2 * hash01(seed, (int) cx, (int) cz, 0x4097E3L);
            double angle = hash01(seed, (int) cx, (int) cz, 0x4097E4L) * Math.PI * 2.0;
            return new Site(cx, cz, rad, h, 1.35, angle, rim[0], -1, rim[0]);
        };
    }

    public static SiteFactory cenoteSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.30) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.CARBONATE] < 0.40 || g[Geology.VOLC] >= 0.25) return null;
            double t = MacroClimate.temperature(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            if (t < 18.0 || p < 0.50) return null;
            if (!isDryLandClear(cx, cz, 28.0)) return null;
            double rad = 6.2 + 2.8 * hash01(seed, (int) cx, (int) cz, 0xCE9071L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 72 || rim[0] > 140 || rim[1] - rim[0] > 4) return null;
            int waterY = rim[0] - 3;
            int depth = 10 + (int) (4 * hash01(seed, (int) cx, (int) cz, 0xCE9072L));
            int bedY = Math.max(58, rim[0] - depth);
            if (waterY <= bedY + 2) return null;
            double angle = hash01(seed, (int) cx, (int) cz, 0xCE9073L) * Math.PI * 2.0;
            return new Site(cx, cz, rad, depth, 1.0, angle, rim[0], waterY, bedY);
        };
    }

    public static SiteFactory kettleSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.24) return null;
            double t = MacroClimate.temperature(cx, cz);
            double p = MacroClimate.precipitation(cx, cz);
            if (t < -4.0 || t > 8.0 || p < 0.25) return null;
            if (!isDryLandClear(cx, cz, 22.0)) return null;
            double rad = 3.8 + 2.2 * hash01(seed, (int) cx, (int) cz, 0x9E7711L);
            int[] rim = sampleRimElevation(cx, cz, 1.22 * rad + 2.0);
            if (rim[0] < 64 || rim[0] > 128 || rim[1] - rim[0] > 2) return null;
            int waterY = rim[0] - 1;
            int bedY = Math.max(59, waterY - 3);
            return new Site(cx, cz, rad, 3.0, 1.0, 0.0, rim[0], waterY, bedY);
        };
    }

    public static SiteFactory rocheSiteFactory(long seed) {
        return (cx, cz, rng) -> {
            if (rng > 0.22) return null;
            double[] g = Geology.at(cx, cz);
            if (g[Geology.BASEMENT] < 0.35 || g[Geology.VOLC] >= 0.30) return null;
            double t = MacroClimate.temperature(cx, cz);
            if (t < -4.0 || t > 8.0) return null;
            if (!isDryLandClear(cx, cz, 22.0)) return null;
            int[] rim = sampleRimElevation(cx, cz, 7.0);
            if (rim[0] < 62 || rim[0] > 128 || rim[1] - rim[0] > 3) return null;
            if (rim[0] < 64 && MacroHydro.openSeaFade(cx, cz) >= 0.05) return null;
            double len = 6.5 + 2.5 * hash01(seed, (int) cx, (int) cz, 0x40C4E2L);
            double h = 2.6 + 1.4 * hash01(seed, (int) cx, (int) cz, 0x40C4E3L);
            double angle = hash01(seed, (int) cx, (int) cz, 0x40C4E4L) * Math.PI * 2.0;
            return new Site(cx, cz, len, h, 0.55, angle, rim[0], -1, rim[0]);
        };
    }

    /** 只读查询坐标 (x, z) 命中的 4 类微地貌编码（{@code cenote / kettle_lake / roche_moutonnee / kopje}，未命中返回空串）。 */
    public static String detectMicroLandform(long seed, int x, int z) {
        int x0 = x & ~15, z0 = z & ~15;
        double tSea = MacroClimate.temperatureAtHeight(x, z, 63.0);
        double p = MacroClimate.precipitation(x, z);
        if (tSea >= 17.5 && p >= 0.42) {
            List<Site> cenotes = findCenotesForChunk(seed, x0, z0);
            if (cenotes != null) {
                for (Site cand : cenotes) {
                    if (warpedDist(seed ^ 0xCE9080L, x - cand.cx(), z - cand.cz(), 0.20) <= cand.r() + 3.0) {
                        return "cenote";
                    }
                }
            }
        }
        if (tSea >= -5.0 && tSea <= 19.0) {
            List<Site> kettles = findKettlesForChunk(seed, x0, z0);
            if (kettles != null) {
                for (Site cand : kettles) {
                    if (warpedDist(seed ^ 0x9E7722L, x - cand.cx(), z - cand.cz(), 0.16) <= cand.r() + 1.8) {
                        return "kettle_lake";
                    }
                }
            }
            List<Site> roches = findRochesForChunk(seed, x0, z0);
            if (roches != null) {
                for (Site cand : roches) {
                    double dx = x - cand.cx(), dz = z - cand.cz();
                    double cosA = Math.cos(cand.angle()), sinA = Math.sin(cand.angle());
                    double u = (dx * cosA + dz * sinA) / cand.r();
                    double v = (-dx * sinA + dz * cosA) / (cand.r() * cand.aspect());
                    if (Math.abs(u) <= 1.0 && Math.abs(v) <= 1.0 && u * u + v * v <= 1.15) {
                        return "roche_moutonnee";
                    }
                }
            }
        }
        if (p <= 0.64 && tSea >= 3.5) {
            List<Site> kopjes = findKopjesForChunk(seed, x0, z0);
            if (kopjes != null) {
                for (Site cand : kopjes) {
                    double dx = x - cand.cx(), dz = z - cand.cz();
                    double cosA = Math.cos(cand.angle()), sinA = Math.sin(cand.angle());
                    double u = (dx * cosA + dz * sinA) / (cand.r() * 1.15);
                    double v = (-dx * sinA + dz * cosA) / (cand.r() * 0.88);
                    if (Math.hypot(u, v) <= 1.32) {
                        return "kopje";
                    }
                }
            }
        }
        return "";
    }

    public static double bogPoolDist(long seed, Site pool, int x, int z) {
        double dx = x - pool.cx(), dz = z - pool.cz();
        double cos = Math.cos(pool.angle()), sin = Math.sin(pool.angle());
        double rx = (dx * cos + dz * sin) / pool.aspect();
        double rz = -dx * sin + dz * cos;
        long salt = seed ^ Double.doubleToLongBits(pool.cx()) ^ (Double.doubleToLongBits(pool.cz()) * 31L);
        return warpedDist(salt, rx, rz, 0.24);
    }

    public static boolean isDryLandClear(double x, double z, double hydroMargin) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        if (WaterFill.top(ix, iz) != WaterFill.NONE || WaterFill.lavaTop(ix, iz) != WaterFill.NONE) return false;
        if (!Double.isNaN(MacroHydro.waterLevel(x, z)) || !Double.isNaN(MacroHydro.lakeWaterLevel(x, z))
                || !Double.isNaN(MacroHydro.nearDryLakeLevel(x, z))) {
            return false;
        }
        if (MacroHydro.nearestRiverEdgeWithin(x, z, hydroMargin + 2.0, true) <= hydroMargin) return false;
        if (Drainage.creekSignedEdgeDistance(x, z) < hydroMargin - 6.0) return false;
        if (MacroErosion.hasPondWithin(x, z, Math.max(18.0, hydroMargin))) return false;
        if (MacroErosion.oxbowBiomeHint(x, z) != 0) return false;
        if (MacroTerrain.inActiveVolcanoCore(x, z, 28.0) || MacroTerrain.calderaAt(x, z) != null) return false;
        if (VolcanicLavaFlows.sample(MacroClimate.seed(), ix, iz) != null) return false;
        return MacroErosion.saltPlayaInfo(x, z) == null
            && MacroErosion.glacialCirqueInfo(x, z) == null
            && MacroErosion.glacialPiedmontInfo(x, z) == null
            && MacroErosion.piedmontSpringInfo(x, z) == null
            && !MacroErosion.hasKarstTarnWithin(x, z, Math.max(16.0, hydroMargin))
            && MacroErosion.karstSinkholeInfo(x, z) == null
            && MacroErosion.greatMarshInfo(x, z) == null;
    }

    public static int[] sampleRimElevation(double cx, double cz, double r) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int i = 0; i < 16; i++) {
            double ang = i * (Math.PI * 0.125);
            double rx = cx + r * Math.cos(ang), rz = cz + r * Math.sin(ang);
            double fh = MacroErosion.finalHeight(rx, rz);
            if (WaterFill.isSubmergedColumn((int) Math.floor(rx), (int) Math.floor(rz), fh)) {
                return new int[]{-9999, 9999};
            }
            int y = (int) Math.ceil(fh) - 1;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }
        return new int[]{minY, maxY};
    }

    public static double warpedDist(long saltSeed, double dx, double dz, double warpAmp) {
        double d = Math.hypot(dx, dz);
        if (d < 1e-6) return 0.0;
        double theta = Math.atan2(dz, dx);
        double phi = (saltSeed & 0xFF) * 0.024;
        double warp = 1.0 + warpAmp * Math.cos(2.0 * theta + phi) + (warpAmp * 0.55) * Math.sin(3.0 * theta - phi * 1.3);
        warp = Math.min(1.18, Math.max(0.75, warp));
        return d / warp;
    }

    public static double hash01(long seed, long x, long z, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L + x * 0xBF58476D1CE4E5B9L + z * 0x94D049BB133111EBL;
        h ^= h >>> 30;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 27;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
