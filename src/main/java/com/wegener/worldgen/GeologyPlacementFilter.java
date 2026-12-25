package com.wegener.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.util.GeoMath;
import com.wegener.util.SeedEpoch;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;

/**
 * 地质岩省三维成矿与热液放置过滤器（{@code wegener:geology_filter}）：
 * 按三维坐标联合 {@link Geology#provinceScore3D} 判定构造矿省潜力、沉积地层带及埋深约束是否达到 {@code min_score}。
 *
 * <p>基于 16×16 区块严格落入单个 64×64 双线性地质格网的精确性质，在线程局部区块缓存中以 4 角零分配
 * {@link Geology#atInto} / {@link Relief#geologyInto} 预计算 16-bit 矿省存在位掩码与严格上界（零假阴性、零假阳性，
 * 且不改变任何 {@link RandomSource} 消费序列），并在冲积谷/扇区块按需缓存砂金物源上界与列地表高程。</p>
 */
public final class GeologyPlacementFilter extends PlacementFilter {

    public static final MapCodec<GeologyPlacementFilter> CODEC = RecordCodecBuilder.mapCodec(inst -> inst.group(
        Codec.STRING.fieldOf("province").forGetter(GeologyPlacementFilter::province),
        Codec.DOUBLE.fieldOf("min_score").forGetter(GeologyPlacementFilter::minScore),
        Codec.INT.optionalFieldOf("strata_band", -1).forGetter(GeologyPlacementFilter::strataBand),
        Codec.INT.optionalFieldOf("min_depth", -1).forGetter(GeologyPlacementFilter::minDepth),
        Codec.INT.optionalFieldOf("max_depth", -1).forGetter(GeologyPlacementFilter::maxDepth)
    ).apply(inst, GeologyPlacementFilter::new));

    public static final PlacementModifierType<GeologyPlacementFilter> TYPE = () -> CODEC;

    private static final int ID_VOLCANIC = 0;
    private static final int ID_SEDIMENTARY = 1;
    private static final int ID_PEAT_SHALLOW = 2;
    private static final int ID_CRATON = 3;
    private static final int ID_KIMBERLITE = 4;
    private static final int ID_COLLISION_SUTURE = 5;
    private static final int ID_OROGENIC_COPPER = 6;
    private static final int ID_CARBONATE = 7;
    private static final int ID_CARBONATE_CONTACT = 8;
    private static final int ID_RIDGE_VMS = 9;
    private static final int ID_HYDROTHERMAL_ACTIVE = 10;
    private static final int ID_HYDROTHERMAL_DEEP = 11;
    private static final int ID_CONTINENTAL_BG = 12;
    private static final int ID_PLACER_GOLD = 13;
    private static final int PROVINCE_COUNT = 14;

    private final String province;
    private final int provinceId;
    private final double minScore;
    private final int strataBand;
    private final int minDepth;
    private final int maxDepth;

    public GeologyPlacementFilter(String province, double minScore) {
        this(province, minScore, -1, -1, -1);
    }

    public GeologyPlacementFilter(String province, double minScore, int strataBand, int minDepth, int maxDepth) {
        this.province = province;
        this.provinceId = FastEvaluator.resolveProvinceId(province);
        this.minScore = minScore;
        this.strataBand = strataBand;
        this.minDepth = minDepth;
        this.maxDepth = maxDepth;
    }

    public String province() {
        return province;
    }

    public double minScore() {
        return minScore;
    }

    public int strataBand() {
        return strataBand;
    }

    public int minDepth() {
        return minDepth;
    }

    public int maxDepth() {
        return maxDepth;
    }

    /**
     * 纯 Java 区块级 16-bit 矿省存在预检与砂金物源上界缓存器（零 Minecraft 静态初始化依赖，离线单测可直接调用）。
     */
    public static final class FastEvaluator {
        private FastEvaluator() {}

        private static final double[] PLACER_DX = new double[16];
        private static final double[] PLACER_DZ = new double[16];
        static {
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25);
                double ca = Math.cos(a), sa = Math.sin(a);
                PLACER_DX[k * 2] = 384.0 * ca;
                PLACER_DZ[k * 2] = 384.0 * sa;
                PLACER_DX[k * 2 + 1] = 640.0 * ca;
                PLACER_DZ[k * 2 + 1] = 640.0 * sa;
            }
        }

        private static final class ChunkCache {
            long worldEpoch = Long.MIN_VALUE;
            long climateEpoch = Long.MIN_VALUE;
            long erosionEpoch = Long.MIN_VALUE;
            int cx = Integer.MIN_VALUE;
            int cz = Integer.MIN_VALUE;
            int presentMask;
            boolean contBgAllTrue;
            final double[] ub = new double[PROVINCE_COUNT];
            final double[] g12 = new double[12];
            final double[] rg17 = new double[17];
            final double[] colSurfY = new double[256];
            final double[] colPlacerDepW = new double[256];
            boolean placerSrcReady;
            double placerSrcUb;

            ChunkCache() {
                Arrays.fill(colSurfY, Double.NaN);
                Arrays.fill(colPlacerDepW, Double.NaN);
            }
        }

        private static final ThreadLocal<ChunkCache> CHUNK_CACHE = ThreadLocal.withInitial(ChunkCache::new);

        public static int resolveProvinceId(String p) {
            if (p == null) return -1;
            return switch (p) {
                case "volcanic" -> ID_VOLCANIC;
                case "sedimentary" -> ID_SEDIMENTARY;
                case "peat_shallow" -> ID_PEAT_SHALLOW;
                case "craton" -> ID_CRATON;
                case "kimberlite" -> ID_KIMBERLITE;
                case "collision_suture" -> ID_COLLISION_SUTURE;
                case "orogenic_copper" -> ID_OROGENIC_COPPER;
                case "carbonate" -> ID_CARBONATE;
                case "carbonate_contact" -> ID_CARBONATE_CONTACT;
                case "ridge_vms" -> ID_RIDGE_VMS;
                case "hydrothermal_active" -> ID_HYDROTHERMAL_ACTIVE;
                case "hydrothermal_deep" -> ID_HYDROTHERMAL_DEEP;
                case "continental_bg" -> ID_CONTINENTAL_BG;
                case "placer_gold" -> ID_PLACER_GOLD;
                default -> -1;
            };
        }

        private static ChunkCache chunkCacheFor(int cx, int cz) {
            long wEp = SeedEpoch.world();
            long cEp = MacroClimate.epoch();
            long eEp = MacroErosion.epoch();
            ChunkCache cc = CHUNK_CACHE.get();
            if (cc.cx == cx && cc.cz == cz && cc.worldEpoch == wEp && cc.climateEpoch == cEp && cc.erosionEpoch == eEp) {
                return cc;
            }
            cc.worldEpoch = wEp;
            cc.climateEpoch = cEp;
            cc.erosionEpoch = eEp;
            cc.cx = cx;
            cc.cz = cz;
            cc.placerSrcReady = false;
            cc.placerSrcUb = 1.0;
            Arrays.fill(cc.colSurfY, Double.NaN);
            Arrays.fill(cc.colPlacerDepW, Double.NaN);

            int x0 = cx << 4, z0 = cz << 4;
            double maxSed = 0.0, maxFold = 0.0, maxVolc = 0.0, minVolc = 1.0;
            double maxBase = 0.0, minBase = 1.0, maxCarb = 0.0, maxSut = 0.0;
            double maxRg0 = Double.NEGATIVE_INFINITY, minRg0 = Double.POSITIVE_INFINITY;
            double maxRg1 = 0.0, maxRg6 = 0.0, maxRg7 = 0.0;
            double maxRg8 = Double.NEGATIVE_INFINITY, minRg8 = Double.POSITIVE_INFINITY;
            double maxMacroH = Double.NEGATIVE_INFINITY;
            double[] g = cc.g12;
            double[] rg = cc.rg17;

            for (int ci = 0; ci < 4; ci++) {
                double px = x0 + ((ci & 1) != 0 ? 15.0 : 0.0);
                double pz = z0 + ((ci & 2) != 0 ? 15.0 : 0.0);
                Geology.atInto(px, pz, g);
                Relief.geologyInto(px, pz, rg);
                double mh = Relief.macroHeightApprox(px, pz);

                if (g[Geology.SED] > maxSed) maxSed = g[Geology.SED];
                if (g[Geology.FOLDBELT] > maxFold) maxFold = g[Geology.FOLDBELT];
                if (g[Geology.VOLC] > maxVolc) maxVolc = g[Geology.VOLC];
                if (g[Geology.VOLC] < minVolc) minVolc = g[Geology.VOLC];
                if (g[Geology.BASEMENT] > maxBase) maxBase = g[Geology.BASEMENT];
                if (g[Geology.BASEMENT] < minBase) minBase = g[Geology.BASEMENT];
                if (g[Geology.CARBONATE] > maxCarb) maxCarb = g[Geology.CARBONATE];
                if (g[Geology.SUTURE] > maxSut) maxSut = g[Geology.SUTURE];

                if (rg[0] > maxRg0) maxRg0 = rg[0];
                if (rg[0] < minRg0) minRg0 = rg[0];
                if (rg[1] > maxRg1) maxRg1 = rg[1];
                if (rg[6] > maxRg6) maxRg6 = rg[6];
                if (rg[7] > maxRg7) maxRg7 = rg[7];
                if (rg[8] > maxRg8) maxRg8 = rg[8];
                if (rg[8] < minRg8) minRg8 = rg[8];
                if (mh > maxMacroH) maxMacroH = mh;
            }

            double maxVms = minRg8 < 0.62 ? (1.0 - GeoMath.sstep(0.48, 0.62, minRg8)) : 0.0;
            double maxActiveMagma = Math.max(Math.max(maxVolc, GeoMath.sstep(2.0, 12.0, maxRg7)), maxVms);

            double[] ub = cc.ub;
            ub[ID_VOLCANIC] = Math.max(
                Math.max(maxActiveMagma, Math.max(maxVolc, GeoMath.sstep(3.0, 14.0, maxRg7) * 0.65)),
                0.28 * maxVolc);
            ub[ID_SEDIMENTARY] = maxSed;
            if (maxMacroH < 63.0 - 1e-9) {
                ub[ID_PEAT_SHALLOW] = 0.0;
            } else {
                double maxHostOk = (1.0 - GeoMath.sstep(0.42, 0.78, minBase)) * (1.0 - GeoMath.sstep(0.32, 0.68, minVolc));
                double maxWetFlat = GeoMath.sstep(0.38, 0.68, maxRg6) * (1.0 - GeoMath.sstep(18.0, 55.0, minRg0));
                ub[ID_PEAT_SHALLOW] = maxHostOk * Math.max(maxSed * 0.85, maxWetFlat * 0.85);
            }
            ub[ID_CRATON] = GeoMath.sstep(0.56, 0.72, maxRg8)
                * Math.max(maxRg1, 0.72 * maxBase * GeoMath.sstep(0.20, 0.60, maxRg1));
            ub[ID_KIMBERLITE] = (maxRg1 <= 0.35 || maxRg8 <= 0.66 || maxBase <= 0.25 || minVolc >= 0.35) ? 0.0 : 1.0;
            ub[ID_COLLISION_SUTURE] = Math.max(maxSut, maxFold * GeoMath.sstep(35.0, 95.0, maxRg0));
            ub[ID_OROGENIC_COPPER] = GeoMath.sstep(0.56, 0.72, maxRg8)
                * Math.max(maxFold, Math.max(maxSut * 0.90, maxVolc * 0.50));
            ub[ID_CARBONATE] = maxCarb;
            double maxHeat = Math.max(maxActiveMagma, Math.max(0.85 * maxVolc, Math.max(0.75 * maxSut, 0.55 * maxFold)));
            ub[ID_CARBONATE_CONTACT] = maxCarb * GeoMath.sstep(0.10, 0.44, maxHeat);
            ub[ID_RIDGE_VMS] = maxVms;

            double ubHydAct = 1.0;
            double ubHydDeep = 1.0;
            if (minRg8 >= 0.62 && maxFold * GeoMath.sstep(40.0, 105.0, maxRg0) == 0.0 && maxActiveMagma == 0.0) {
                boolean anyAct = false;
                boolean anyDeep = false;
                for (int ci = 0; ci < 4; ci++) {
                    double px = x0 + ((ci & 1) != 0 ? 15.0 : 0.0);
                    double pz = z0 + ((ci & 2) != 0 ? 15.0 : 0.0);
                    if (!anyAct && Geology.provinceScore("hydrothermal_active", px, pz) > 0.0) anyAct = true;
                    if (!anyDeep && Geology.provinceScore("hydrothermal_deep", px, pz) > 0.0) anyDeep = true;
                    if (anyAct && anyDeep) break;
                }
                if (!anyDeep) ubHydDeep = 0.0;
                if (!anyAct && (maxRg0 <= 18.0 || minRg0 > 18.0)) ubHydAct = 0.0;
            }
            ub[ID_HYDROTHERMAL_ACTIVE] = ubHydAct;
            ub[ID_HYDROTHERMAL_DEEP] = ubHydDeep;
            ub[ID_CONTINENTAL_BG] = maxRg8 >= 0.56 - 1e-12 ? 1.0 : 0.0;
            cc.contBgAllTrue = minRg8 >= 0.56 + 1e-12;
            ub[ID_PLACER_GOLD] = maxMacroH < 40.0 ? 0.0 : 1.0;

            int mask = 0;
            for (int i = 0; i < PROVINCE_COUNT; i++) {
                if (ub[i] > 0.0) mask |= (1 << i);
            }
            cc.presentMask = mask;
            return cc;
        }

        private static double placerSourceBoxUpperBound(ChunkCache cc, double bx0, double bz0) {
            int gx0 = (int) Math.floor(bx0 / 64.0);
            int gx1 = (int) Math.floor((bx0 + 15.0) / 64.0) + 1;
            int gz0 = (int) Math.floor(bz0 / 64.0);
            int gz1 = (int) Math.floor((bz0 + 15.0) / 64.0) + 1;
            double maxVolc = 0.0, maxRg7 = 0.0, minRg8 = 1.0;
            double maxRg1 = 0.0, maxBase = 0.0, maxSut = 0.0, maxFold = 0.0;
            double[] g = cc.g12;
            double[] rg = cc.rg17;
            for (int gz = gz0; gz <= gz1; gz++) {
                double pz = gz * 64.0;
                for (int gx = gx0; gx <= gx1; gx++) {
                    double px = gx * 64.0;
                    Geology.atInto(px, pz, g);
                    Relief.geologyInto(px, pz, rg);
                    if (g[Geology.VOLC] > maxVolc) maxVolc = g[Geology.VOLC];
                    if (g[Geology.BASEMENT] > maxBase) maxBase = g[Geology.BASEMENT];
                    if (g[Geology.SUTURE] > maxSut) maxSut = g[Geology.SUTURE];
                    if (g[Geology.FOLDBELT] > maxFold) maxFold = g[Geology.FOLDBELT];
                    if (rg[1] > maxRg1) maxRg1 = rg[1];
                    if (rg[7] > maxRg7) maxRg7 = rg[7];
                    if (rg[8] < minRg8) minRg8 = rg[8];
                }
            }
            double maxVms = minRg8 < 0.62 ? (1.0 - GeoMath.sstep(0.48, 0.62, minRg8)) : 0.0;
            double maxActiveMagma = Math.max(Math.max(maxVolc, GeoMath.sstep(2.0, 12.0, maxRg7)), maxVms);
            double volcGoldUb = Math.max(
                Math.max(maxActiveMagma, Math.max(maxVolc, GeoMath.sstep(3.0, 14.0, maxRg7) * 0.65)),
                0.28 * maxVolc);
            return Math.max(volcGoldUb, Math.max(0.85 * maxRg1 * maxBase, Math.max(maxSut, 0.75 * maxFold)));
        }

        private static ChunkCache chunkCacheForAnalyticsPlacer(int cx, int cz, ChunkAnalyticsCache.ChunkAnalytics ca) {
            ChunkCache cc = CHUNK_CACHE.get();
            if (cc.cx != cx || cc.cz != cz
                    || cc.worldEpoch != ca.worldEpoch || cc.climateEpoch != ca.climateEpoch || cc.erosionEpoch != ca.erosionEpoch) {
                cc.worldEpoch = ca.worldEpoch;
                cc.climateEpoch = ca.climateEpoch;
                cc.erosionEpoch = ca.erosionEpoch;
                cc.cx = cx;
                cc.cz = cz;
                cc.placerSrcReady = false;
                cc.placerSrcUb = 1.0;
                Arrays.fill(cc.colSurfY, Double.NaN);
                Arrays.fill(cc.colPlacerDepW, Double.NaN);
            }
            return cc;
        }

        private static double computePlacerSourceUpperBound(ChunkCache cc, int cx, int cz) {
            double x0 = cx << 4, z0 = cz << 4;
            double ub = placerSourceBoxUpperBound(cc, x0, z0);
            if (ub < 0.55) {
                for (int i = 0; i < 16; i++) {
                    double cand = placerSourceBoxUpperBound(cc, x0 + PLACER_DX[i], z0 + PLACER_DZ[i]);
                    if (cand > ub) {
                        ub = cand;
                        if (ub >= 0.55) break;
                    }
                }
            }
            return ub;
        }

        private static double getPlacerSourceUpperBound(ChunkCache cc) {
            if (cc.placerSrcReady) return cc.placerSrcUb;
            double ub = computePlacerSourceUpperBound(cc, cc.cx, cc.cz);
            cc.placerSrcUb = ub;
            cc.placerSrcReady = true;
            return ub;
        }

        private static double colSurfY(ChunkCache cc, int x, int z) {
            int idx = ((z & 15) << 4) | (x & 15);
            double h = cc.colSurfY[idx];
            if (Double.isNaN(h)) {
                h = MacroErosion.finalHeight(x, z);
                cc.colSurfY[idx] = h;
            }
            return h;
        }

        /** 纯 Java 核心矿省过滤判定（与 {@link Geology#provinceScore3D} 100% 等价）。 */
        public static boolean evaluatePlacement(String province, int provinceId, double minScore,
                                                int strataBand, int minDepth, int maxDepth,
                                                int x, int y, int z) {
            if (provinceId >= 0) {
                int cx = x >> 4, cz = z >> 4;
                ChunkAnalyticsCache.ChunkAnalytics ca = ChunkAnalyticsCache.getIfPresent(cx, cz);
                if (ca != null) {
                    ChunkAnalyticsCache.ProvinceTier pt = ca.provinceTier();
                    if (minScore > 0.0) {
                        if ((pt.presentMask & (1 << provinceId)) == 0 || pt.ub[provinceId] + 1e-12 < minScore) {
                            return false;
                        }
                    }
                    if (provinceId == ID_KIMBERLITE) {
                        if (y > 24) return false;
                    } else if (provinceId == ID_PLACER_GOLD) {
                        double surfY = ca.fhAt(x & 15, z & 15);
                        if (surfY < 63.0) return false;
                        int effMin = minDepth >= 0 ? minDepth : 1;
                        int effMax = maxDepth >= 0 ? maxDepth : 14;
                        double depth = surfY - y;
                        if (depth < effMin || depth > effMax) return false;
                        ChunkCache cc = chunkCacheForAnalyticsPlacer(cx, cz, ca);
                        int idx = ((z & 15) << 4) | (x & 15);
                        double depW = cc.colPlacerDepW[idx];
                        if (Double.isNaN(depW)) {
                            double vNorm = MacroHydro.valleyNorm(x, z);
                            double[] fan = MacroErosion.alluvialFanInfo(x, z);
                            depW = Math.max(
                                1.0 - GeoMath.sstep(0.65, 1.30, vNorm),
                                fan != null ? (1.0 - GeoMath.sstep(0.30, 1.15, fan[0])) : 0.0);
                            cc.colPlacerDepW[idx] = depW;
                        }
                        if (depW <= 0.01) return false;
                        double depthFactor = GeoMath.sstep(0.0, 1.5, depth) * (1.0 - GeoMath.sstep(10.0, 15.0, depth));
                        double maxPossible = depW * depthFactor;
                        if (maxPossible < minScore) return false;
                        double srcUb = ca.cachedPlacerSrcUb();
                        if (Double.isNaN(srcUb)) {
                            srcUb = computePlacerSourceUpperBound(cc, cx, cz);
                            ca.publishPlacerSrcUb(srcUb);
                        }
                        if (maxPossible * GeoMath.sstep(0.18, 0.55, srcUb) < minScore) return false;
                    } else {
                        if (minDepth >= 0 || maxDepth >= 0) {
                            double depth = ca.fhAt(x & 15, z & 15) - y;
                            if (minDepth >= 0 && depth < minDepth) return false;
                            if (maxDepth >= 0 && depth > maxDepth) return false;
                        }
                        if (provinceId == ID_CONTINENTAL_BG && pt.contBgAllTrue && strataBand < 0 && minScore <= 1.0) {
                            return true;
                        }
                    }
                    return Geology.provinceScore3D(province, x, y, z, strataBand, minDepth, maxDepth) >= minScore;
                }

                ChunkCache cc = chunkCacheFor(cx, cz);
                if (minScore > 0.0) {
                    if ((cc.presentMask & (1 << provinceId)) == 0 || cc.ub[provinceId] + 1e-12 < minScore) {
                        return false;
                    }
                }
                if (provinceId == ID_KIMBERLITE) {
                    if (y > 24) return false;
                } else if (provinceId == ID_PLACER_GOLD) {
                    double surfY = colSurfY(cc, x, z);
                    if (surfY < 63.0) return false;
                    int effMin = minDepth >= 0 ? minDepth : 1;
                    int effMax = maxDepth >= 0 ? maxDepth : 14;
                    double depth = surfY - y;
                    if (depth < effMin || depth > effMax) return false;
                    int idx = ((z & 15) << 4) | (x & 15);
                    double depW = cc.colPlacerDepW[idx];
                    if (Double.isNaN(depW)) {
                        double vNorm = MacroHydro.valleyNorm(x, z);
                        double[] fan = MacroErosion.alluvialFanInfo(x, z);
                        depW = Math.max(
                            1.0 - GeoMath.sstep(0.65, 1.30, vNorm),
                            fan != null ? (1.0 - GeoMath.sstep(0.30, 1.15, fan[0])) : 0.0);
                        cc.colPlacerDepW[idx] = depW;
                    }
                    if (depW <= 0.01) return false;
                    double depthFactor = GeoMath.sstep(0.0, 1.5, depth) * (1.0 - GeoMath.sstep(10.0, 15.0, depth));
                    double maxPossible = depW * depthFactor;
                    if (maxPossible < minScore) return false;
                    double srcUb = getPlacerSourceUpperBound(cc);
                    if (maxPossible * GeoMath.sstep(0.18, 0.55, srcUb) < minScore) return false;
                } else {
                    if (minDepth >= 0 || maxDepth >= 0) {
                        double depth = colSurfY(cc, x, z) - y;
                        if (minDepth >= 0 && depth < minDepth) return false;
                        if (maxDepth >= 0 && depth > maxDepth) return false;
                    }
                    if (provinceId == ID_CONTINENTAL_BG && cc.contBgAllTrue && strataBand < 0 && minScore <= 1.0) {
                        return true;
                    }
                }
            }
            return Geology.provinceScore3D(province, x, y, z, strataBand, minDepth, maxDepth) >= minScore;
        }

        public static boolean evaluatePlacement(String province, double minScore,
                                                int strataBand, int minDepth, int maxDepth,
                                                int x, int y, int z) {
            return evaluatePlacement(province, resolveProvinceId(province), minScore, strataBand, minDepth, maxDepth, x, y, z);
        }
    }

    @Override
    protected boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos pos) {
        if (!(context.generator() instanceof WegenerChunkGenerator)) {
            return false;
        }
        return FastEvaluator.evaluatePlacement(province, provinceId, minScore, strataBand, minDepth, maxDepth,
            pos.getX(), pos.getY(), pos.getZ());
    }

    /** 计算指定世界坐标 (x, z) 在 {@code province} 成矿地质省的二维潜力评分（与 /wegener info 共用）。 */
    public static double score(String province, double x, double z) {
        return Geology.provinceScore(province, x, z);
    }

    /** 计算指定世界三维坐标 (x, y, z) 在 {@code province} 成矿地质省的三维潜力评分。 */
    public static double score3D(String province, double x, int y, double z) {
        return Geology.provinceScore3D(province, x, y, z);
    }

    @Override
    public PlacementModifierType<?> type() {
        return TYPE;
    }
}
