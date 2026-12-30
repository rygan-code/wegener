package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.GeoMath;
import com.wegener.util.SeedEpoch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * 跨阶段不可变纯函数区块分析缓存（零 Minecraft/NeoForge 依赖，贯穿 {@code NOISE -> SURFACE -> CARVERS -> FEATURES}）：
 * <ul>
 *   <li>严格只缓存 {@code (seed, x, z)} 的纯数学确定性函数（{@code fh}、边环高程、{@code baseWaterTop}、{@code waterTop}、
 *       {@code lava}、{@code Geology.at}/{@code Relief.geology} 展平数组及 16-bit 矿省存在位掩码），严禁存入可变 {@code floorH} 或方块状态；</li>
 *   <li>无锁 2-路组相联有界并发表（512 槽 = 256 组 × 2 路，零 {@code Long} 装箱，零 {@code synchronized clear()}）+ 1 槽 {@code ThreadLocal} 快速句柄；</li>
 *   <li>按 {@link SeedEpoch#world()}、{@link MacroClimate#epoch()}、{@link MacroErosion#epoch()} 与 {@code CLEAR_GEN} 四重纪元隔离，
 *       并接入 {@link WegenerWorldLifecycle#clearPureCaches()}；</li>
 *   <li>提供零写入只读探查 {@link #getIfPresent(int, int)}，确保 Distant Horizons 等远景线程绝不污染/驱逐真区块缓存。</li>
 * </ul>
 */
public final class ChunkAnalyticsCache {
    private ChunkAnalyticsCache() {}

    /** 256 组 × 2 路 = 512 槽无锁并发缓存。 */
    private static final int SET_COUNT = 256;
    private static final int SET_MASK = SET_COUNT - 1;
    private static final int TABLE_SIZE = SET_COUNT * 2;

    private static final AtomicReferenceArray<ChunkAnalytics> TABLE = new AtomicReferenceArray<>(TABLE_SIZE);
    private static final AtomicLong CLEAR_GEN = new AtomicLong(1L);
    private static final ThreadLocal<ChunkAnalytics> TL_LAST = new ThreadLocal<>();

    /** 14 类成矿省 ID（与 {@link GeologyPlacementFilter.FastEvaluator} 对齐）。 */
    public static final int PROV_VOLCANIC = 0;
    public static final int PROV_SEDIMENTARY = 1;
    public static final int PROV_PEAT_SHALLOW = 2;
    public static final int PROV_CRATON = 3;
    public static final int PROV_KIMBERLITE = 4;
    public static final int PROV_COLLISION_SUTURE = 5;
    public static final int PROV_OROGENIC_COPPER = 6;
    public static final int PROV_CARBONATE = 7;
    public static final int PROV_CARBONATE_CONTACT = 8;
    public static final int PROV_RIDGE_VMS = 9;
    public static final int PROV_HYDROTHERMAL_ACTIVE = 10;
    public static final int PROV_HYDROTHERMAL_DEEP = 11;
    public static final int PROV_CONTINENTAL_BG = 12;
    public static final int PROV_PLACER_GOLD = 13;
    public static final int PROVINCE_COUNT = 14;

    private static int setIndex(int cx, int cz) {
        long h = (cx * 0x9E3779B97F4A7C15L) ^ (cz * 0xBF58476D1CE4E5B9L);
        h ^= h >>> 33;
        return ((int) h) & SET_MASK;
    }

    /** 释放全局缓存并递增清理代次（无锁，由 {@link WegenerWorldLifecycle#clearPureCaches()} 调用）。 */
    public static void clearState() {
        CLEAR_GEN.incrementAndGet();
        TL_LAST.remove();
        for (int i = 0; i < TABLE_SIZE; i++) {
            TABLE.lazySet(i, null);
        }
    }

    /** 只读无副作用探查缓存中是否已存在指定区块的当期分析对象；未命中或气候尚未绑定返回 {@code null}，绝不触发计算或驱逐。 */
    public static ChunkAnalytics getIfPresent(int cx, int cz) {
        if (!MacroClimate.isBound()) {
            return null;
        }
        long wEp = SeedEpoch.world();
        long cEp = MacroClimate.epoch();
        long eEp = MacroErosion.epoch();
        long cGen = CLEAR_GEN.get();
        ChunkAnalytics last = TL_LAST.get();
        if (last != null && last.matches(cx, cz, wEp, cEp, eEp, cGen)) {
            return last;
        }
        int base = setIndex(cx, cz) << 1;
        ChunkAnalytics a0 = TABLE.get(base);
        if (a0 != null && a0.matches(cx, cz, wEp, cEp, eEp, cGen)) {
            return a0;
        }
        ChunkAnalytics a1 = TABLE.get(base | 1);
        if (a1 != null && a1.matches(cx, cz, wEp, cEp, eEp, cGen)) {
            return a1;
        }
        return null;
    }

    /** 获取或无锁构建指定区块 {@code (cx, cz)} 的不可变纯函数分析对象（同时更新线程局部快路径句柄）。 */
    public static ChunkAnalytics get(int cx, int cz) {
        long wEp = SeedEpoch.world();
        long cEp = MacroClimate.epoch();
        long eEp = MacroErosion.epoch();
        long cGen = CLEAR_GEN.get();
        ChunkAnalytics last = TL_LAST.get();
        if (last != null && last.matches(cx, cz, wEp, cEp, eEp, cGen)) {
            return last;
        }
        int base = setIndex(cx, cz) << 1;
        ChunkAnalytics a0 = TABLE.get(base);
        if (a0 != null && a0.matches(cx, cz, wEp, cEp, eEp, cGen)) {
            TL_LAST.set(a0);
            return a0;
        }
        ChunkAnalytics a1 = TABLE.get(base | 1);
        if (a1 != null && a1.matches(cx, cz, wEp, cEp, eEp, cGen)) {
            TL_LAST.set(a1);
            return a1;
        }
        ChunkAnalytics built = new ChunkAnalytics(cx, cz, wEp, cEp, eEp, cGen);
        if (a0 == null || !a0.matchesEpoch(wEp, cEp, eEp, cGen)) {
            TABLE.set(base, built);
        } else if (a1 == null || !a1.matchesEpoch(wEp, cEp, eEp, cGen)) {
            TABLE.set(base | 1, built);
        } else {
            TABLE.set(base | 1, a0);
            TABLE.set(base, built);
        }
        TL_LAST.set(built);
        return built;
    }

    /** 按世界方块坐标 {@code (wx, wz)} 获取或构建所在区块的分析对象。 */
    public static ChunkAnalytics getForBlock(int wx, int wz) {
        return get(wx >> 4, wz >> 4);
    }

    /** 只读探查单列最终高度：若所在区块在缓存内直接读取，否则退回 {@link MacroErosion#finalHeight(double, double)}（绝不驱逐缓存）。 */
    public static double fhAt(int wx, int wz) {
        ChunkAnalytics ca = getIfPresent(wx >> 4, wz >> 4);
        if (ca != null) {
            return ca.fh[((wz & 15) << 4) | (wx & 15)];
        }
        return MacroErosion.finalHeight(wx, wz);
    }

    /** 只读探查单列河湖水顶：若所在区块及水层已缓存直接读取，否则按已缓存高程或完整路径求值。 */
    public static int waterTopAt(int wx, int wz) {
        ChunkAnalytics ca = getIfPresent(wx >> 4, wz >> 4);
        if (ca != null) {
            WaterTier wt = ca.waterTier;
            if (wt != null) {
                int idx = ((wz & 15) << 4) | (wx & 15);
                return wt.lava[idx] ? WaterFill.NONE : wt.waterTop[idx];
            }
            double h = ca.fh[((wz & 15) << 4) | (wx & 15)];
            return WaterFill.topForBed(wx, wz, h, ca.hasVolcano);
        }
        return WaterFill.top(wx, wz);
    }

    /** 只读探查单列活火山口岩浆顶判定：若水层已缓存直接读取，否则退回 {@link WaterFill#lavaTop(int, int)}。 */
    public static boolean isLavaAt(int wx, int wz) {
        ChunkAnalytics ca = getIfPresent(wx >> 4, wz >> 4);
        if (ca != null) {
            if (!ca.hasVolcano) return false;
            WaterTier wt = ca.waterTier;
            if (wt != null) {
                return wt.lava[((wz & 15) << 4) | (wx & 15)];
            }
            double h = ca.fh[((wz & 15) << 4) | (wx & 15)];
            return WaterFill.lavaTopForBed(wx, wz, h) != WaterFill.NONE;
        }
        return WaterFill.lavaTop(wx, wz) != WaterFill.NONE;
    }

    /** Tier 1A：按需惰性发布的不可变河湖水顶与火山口岩浆标志层。 */
    public static final class WaterTier {
        public final int[] waterTop;
        public final boolean[] lava;
        public final boolean anyFluid;

        WaterTier(int[] waterTop, boolean[] lava, boolean anyFluid) {
            this.waterTop = waterTop;
            this.lava = lava;
            this.anyFluid = anyFluid;
        }
    }

    /** Tier 1B：按需惰性发布的不可变展平地质属性层（256×12 地质省 + 256×17 地貌地质向量，零每列数组分配）。 */
    public static final class GeoTier {
        public final double[] geology;
        public final double[] reliefGeo;

        GeoTier(double[] geology, double[] reliefGeo) {
            this.geology = geology;
            this.reliefGeo = reliefGeo;
        }
    }

    /** Tier 1C：按需惰性发布的 4 角 16-bit 成矿省存在位掩码与严格上界（供 {@link GeologyPlacementFilter} O(1) 裁剪）。 */
    public static final class ProvinceTier {
        public final int presentMask;
        public final boolean contBgAllTrue;
        public final double[] ub;

        ProvinceTier(int presentMask, boolean contBgAllTrue, double[] ub) {
            this.presentMask = presentMask;
            this.contBgAllTrue = contBgAllTrue;
            this.ub = ub;
        }
    }

    /** 单个 16×16 区块的不可变纯函数分析快照（所有惰性层均通过单次 volatile 引用发布，JMM 线程安全）。 */
    public static final class ChunkAnalytics {
        public final int cx;
        public final int cz;
        public final int x0;
        public final int z0;
        public final long worldEpoch;
        public final long climateEpoch;
        public final long erosionEpoch;
        final long clearGen;

        // Tier 0（创建即就绪）
        public final boolean hasSubSeaBasin;
        public final boolean hasVolcano;
        public final boolean hasActiveVolcano;
        public final double[] fh;
        public final int[] baseWaterTop;
        public final double minFh;
        public final double maxFh;
        public final int minSolidTop;
        public final int maxSolidTop;

        // 惰性不可变层（volatile 安全发布）
        private volatile double[] fhHalo2;
        private volatile double[] fhHalo4;
        volatile WaterTier waterTier;
        private volatile GeoTier geoTier;
        private volatile ProvinceTier provinceTier;
        volatile WegenerChunkGenerator.SurfaceZoneMap surfaceZoneMap;
        private volatile double placerSrcUb = Double.NaN;

        ChunkAnalytics(int cx, int cz, long worldEpoch, long climateEpoch, long erosionEpoch, long clearGen) {
            this.cx = cx;
            this.cz = cz;
            int bx0 = cx << 4;
            int bz0 = cz << 4;
            this.x0 = bx0;
            this.z0 = bz0;
            this.worldEpoch = worldEpoch;
            this.climateEpoch = climateEpoch;
            this.erosionEpoch = erosionEpoch;
            this.clearGen = clearGen;

            this.hasSubSeaBasin = MacroHydro.chunkMayHaveSubSeaBasin(bx0, bz0);

            boolean volc = MacroTerrain.volcanoCandidates(bx0, bz0).length > 0
                || MacroTerrain.volcanoCandidates(bx0 + 15, bz0).length > 0
                || MacroTerrain.volcanoCandidates(bx0, bz0 + 15).length > 0
                || MacroTerrain.volcanoCandidates(bx0 + 15, bz0 + 15).length > 0;
            this.hasVolcano = volc;

            boolean activeVolc = false;
            if (volc) {
                double mx = bx0 + 8.0, mz = bz0 + 8.0;
                for (double[] vo : MacroTerrain.volcanoCandidates(mx, mz)) {
                    if (vo[4] <= 0.5 && vo[7] != 2 && Math.hypot(mx - vo[0], mz - vo[1]) <= 0.85 * vo[2] + 16.0) {
                        activeVolc = true;
                        break;
                    }
                }
            }
            this.hasActiveVolcano = activeVolc;

            double[] hArr = new double[256];
            int[] bwArr = new int[256];
            double minH = Double.POSITIVE_INFINITY;
            double maxH = Double.NEGATIVE_INFINITY;
            int minS = Integer.MAX_VALUE;
            int maxS = Integer.MIN_VALUE;

            for (int lz = 0; lz < 16; lz++) {
                int wz = bz0 + lz;
                int row = lz << 4;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = bx0 + lx;
                    int idx = row | lx;
                    double h = MacroErosion.finalHeight(wx, wz);
                    hArr[idx] = h;
                    if (h < minH) minH = h;
                    if (h > maxH) maxH = h;
                    int stY = (int) Math.ceil(h) - 1;
                    if (stY < minS) minS = stY;
                    if (stY > maxS) maxS = stY;
                    bwArr[idx] = stY < WaterFill.SEA - 1
                        ? WaterFill.columnSeaOrInlandTop(wx, wz, h, WaterFill.SEA)
                        : WaterFill.NONE;
                }
            }
            this.fh = hArr;
            this.baseWaterTop = bwArr;
            this.minFh = minH;
            this.maxFh = maxH;
            this.minSolidTop = minS;
            this.maxSolidTop = maxS;
        }

        boolean matches(int cx, int cz, long wEp, long cEp, long eEp, long cGen) {
            return this.cx == cx && this.cz == cz
                && this.worldEpoch == wEp && this.climateEpoch == cEp
                && this.erosionEpoch == eEp && this.clearGen == cGen;
        }

        boolean matchesEpoch(long wEp, long cEp, long eEp, long cGen) {
            return this.worldEpoch == wEp && this.climateEpoch == cEp
                && this.erosionEpoch == eEp && this.clearGen == cGen;
        }

        /** 区块内列 {@code (lx, lz) ∈ [0..15]²} 的最终高度。 */
        public double fhAt(int lx, int lz) {
            return fh[(lz << 4) | lx];
        }

        /** 区块内列 {@code (lx, lz) ∈ [0..15]²} 的理论实心顶 {@code ⌈fh⌉ - 1}。 */
        public int solidTopAt(int lx, int lz) {
            return (int) Math.ceil(fh[(lz << 4) | lx]) - 1;
        }

        /** 区块内列 {@code (lx, lz) ∈ [0..15]²} 的海面/内陆海下盆地基础水顶，无水返回 {@link WaterFill#NONE}。 */
        public int baseWaterTopAt(int lx, int lz) {
            return baseWaterTop[(lz << 4) | lx];
        }

        /** 惰性获取 20×20（{@code [-2..17]²}）边环最终高度数组，下标 {@code (lz + 2) * 20 + (lx + 2)}。 */
        public double[] fhHalo2() {
            double[] h2 = this.fhHalo2;
            if (h2 != null) return h2;
            double[] h4 = this.fhHalo4;
            h2 = new double[400];
            if (h4 != null) {
                for (int j = 0; j < 20; j++) {
                    System.arraycopy(h4, (j + 2) * 24 + 2, h2, j * 20, 20);
                }
            } else {
                for (int lz = 0; lz < 16; lz++) {
                    System.arraycopy(fh, lz << 4, h2, (lz + 2) * 20 + 2, 16);
                }
                for (int lz = -2; lz <= 17; lz++) {
                    int row = (lz + 2) * 20;
                    int wz = z0 + lz;
                    boolean inZ = lz >= 0 && lz < 16;
                    for (int lx = -2; lx <= 17; lx++) {
                        if (inZ && lx >= 0 && lx < 16) continue;
                        h2[row + (lx + 2)] = ChunkAnalyticsCache.fhAt(x0 + lx, wz);
                    }
                }
            }
            this.fhHalo2 = h2;
            return h2;
        }

        /** 惰性获取 24×24（{@code [-4..19]²}）边环最终高度数组，下标 {@code (lz + 4) * 24 + (lx + 4)}。 */
        public double[] fhHalo4() {
            double[] h4 = this.fhHalo4;
            if (h4 != null) return h4;
            h4 = new double[576];
            double[] h2 = this.fhHalo2;
            if (h2 != null) {
                for (int j = 0; j < 20; j++) {
                    System.arraycopy(h2, j * 20, h4, (j + 2) * 24 + 2, 20);
                }
                for (int lz = -4; lz <= 19; lz++) {
                    int row = (lz + 4) * 24;
                    int wz = z0 + lz;
                    boolean inZ2 = lz >= -2 && lz <= 17;
                    for (int lx = -4; lx <= 19; lx++) {
                        if (inZ2 && lx >= -2 && lx <= 17) continue;
                        h4[row + (lx + 4)] = ChunkAnalyticsCache.fhAt(x0 + lx, wz);
                    }
                }
            } else {
                for (int lz = 0; lz < 16; lz++) {
                    System.arraycopy(fh, lz << 4, h4, (lz + 4) * 24 + 4, 16);
                }
                for (int lz = -4; lz <= 19; lz++) {
                    int row = (lz + 4) * 24;
                    int wz = z0 + lz;
                    boolean inZ = lz >= 0 && lz < 16;
                    for (int lx = -4; lx <= 19; lx++) {
                        if (inZ && lx >= 0 && lx < 16) continue;
                        h4[row + (lx + 4)] = ChunkAnalyticsCache.fhAt(x0 + lx, wz);
                    }
                }
            }
            this.fhHalo4 = h4;
            return h4;
        }

        /** 支持负偏移/越界邻列的统一最终高度查询（区块内直读 {@code fh}，±2/±4 环复用边环缓存，超环走只读探查）。 */
        public double fhWithHalo(int lx, int lz) {
            if ((lx | lz) >= 0 && lx < 16 && lz < 16) {
                return fh[(lz << 4) | lx];
            }
            double[] h4 = this.fhHalo4;
            if (h4 != null && lx >= -4 && lx <= 19 && lz >= -4 && lz <= 19) {
                return h4[(lz + 4) * 24 + (lx + 4)];
            }
            if (lx >= -2 && lx <= 17 && lz >= -2 && lz <= 17) {
                return fhHalo2()[(lz + 2) * 20 + (lx + 2)];
            }
            if (lx >= -4 && lx <= 19 && lz >= -4 && lz <= 19) {
                return fhHalo4()[(lz + 4) * 24 + (lx + 4)];
            }
            return ChunkAnalyticsCache.fhAt(x0 + lx, z0 + lz);
        }

        /** 支持负偏移/越界邻列的理论实心顶 {@code ⌈fh⌉ - 1}。 */
        public int solidTopWithHalo(int lx, int lz) {
            return (int) Math.ceil(fhWithHalo(lx, lz)) - 1;
        }

        /** 惰性获取 Tier 1A（河湖水顶 + 活火山口岩浆标志），复用 Tier 0 已算好的 {@code fh}。 */
        public WaterTier waterTier() {
            WaterTier wt = this.waterTier;
            if (wt != null) return wt;
            int[] wTop = new int[256];
            boolean[] isLava = new boolean[256];
            boolean any = false;
            boolean checkCrater = this.hasVolcano;
            for (int lz = 0; lz < 16; lz++) {
                int wz = z0 + lz;
                int row = lz << 4;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = x0 + lx;
                    int idx = row | lx;
                    double h = fh[idx];
                    int t = WaterFill.topForBed(wx, wz, h, checkCrater);
                    if (checkCrater && t == WaterFill.NONE) {
                        int lt = WaterFill.lavaTopForBed(wx, wz, h);
                        if (lt != WaterFill.NONE) {
                            t = lt;
                            isLava[idx] = true;
                        }
                    }
                    wTop[idx] = t;
                    if (t != WaterFill.NONE) any = true;
                }
            }
            wt = new WaterTier(wTop, isLava, any);
            this.waterTier = wt;
            return wt;
        }

        /** 区块内列河湖水顶或火山口岩浆顶 y（含），无则 {@link WaterFill#NONE}（与原 {@code buildSurface} 口径一致）。 */
        public int waterTopAt(int lx, int lz) {
            return waterTier().waterTop[(lz << 4) | lx];
        }

        /** 区块内列是否处于活火山口岩浆湖列。 */
        public boolean isLavaAt(int lx, int lz) {
            return waterTier().lava[(lz << 4) | lx];
        }

        /** 本区块是否存在任意河湖水体或火山口岩浆湖列。 */
        public boolean hasAnyFluid() {
            return waterTier().anyFluid;
        }

        /** 返回不可变 Tier 1A 扁平水顶数组（长度 256，切勿原地修改）。 */
        public int[] waterTopArray() {
            return waterTier().waterTop;
        }

        /** 返回不可变 Tier 1A 扁平岩浆标志数组（长度 256，切勿原地修改）。 */
        public boolean[] lavaArray() {
            return waterTier().lava;
        }

        /** 惰性获取 Tier 1B（256×12 地质向量与 256×17 地貌地质向量，全程零单列数组堆分配）。 */
        public GeoTier geoTier() {
            GeoTier gt = this.geoTier;
            if (gt != null) return gt;
            double[] geo = new double[256 * 12];
            double[] rGeo = new double[256 * 17];
            double[] gTmp = new double[12];
            double[] rgTmp = new double[17];
            for (int lz = 0; lz < 16; lz++) {
                int wz = z0 + lz;
                int row = lz << 4;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = x0 + lx;
                    int idx = row | lx;
                    Geology.atInto(wx, wz, gTmp);
                    Relief.geologyInto(wx, wz, rgTmp);
                    System.arraycopy(gTmp, 0, geo, idx * 12, 12);
                    System.arraycopy(rgTmp, 0, rGeo, idx * 17, 17);
                }
            }
            gt = new GeoTier(geo, rGeo);
            this.geoTier = gt;
            return gt;
        }

        /** 是否已构建完整 256 列地质层（供只读路径决定直接拷贝或按需单点求值）。 */
        public boolean hasGeoTier() {
            return this.geoTier != null;
        }

        /** 将区块内列 {@code (lx, lz)} 的 12 维地质向量零分配拷贝至 {@code out12}。 */
        public void copyGeologyAt(int lx, int lz, double[] out12) {
            GeoTier gt = geoTier();
            System.arraycopy(gt.geology, (((lz << 4) | lx) * 12), out12, 0, 12);
        }

        /** 将区块内列 {@code (lx, lz)} 的 17 维地貌地质向量零分配拷贝至 {@code out17}。 */
        public void copyReliefGeoAt(int lx, int lz, double[] out17) {
            GeoTier gt = geoTier();
            System.arraycopy(gt.reliefGeo, (((lz << 4) | lx) * 17), out17, 0, 17);
        }

        /** 读取区块内列 {@code (lx, lz)} 的单个地质省分量（例如 {@link Geology#VOLC}）。 */
        public double geologyAt(int lx, int lz, int field) {
            return geoTier().geology[(((lz << 4) | lx) * 12) + field];
        }

        /** 读取区块内列 {@code (lx, lz)} 的单个地貌地质分量。 */
        public double reliefGeoAt(int lx, int lz, int field) {
            return geoTier().reliefGeo[(((lz << 4) | lx) * 17) + field];
        }

        /** 惰性获取 Tier 1C（16-bit 矿省位掩码与严格保守上界，4 角计算，零假阴性）。 */
        public ProvinceTier provinceTier() {
            ProvinceTier pt = this.provinceTier;
            if (pt != null) return pt;
            double[] g = new double[12];
            double[] rg = new double[17];
            GeoTier gt = this.geoTier;

            double maxSed = 0.0, maxFold = 0.0, maxVolc = 0.0, minVolc = 1.0;
            double maxBase = 0.0, minBase = 1.0, maxCarb = 0.0, maxSut = 0.0;
            double maxRg0 = Double.NEGATIVE_INFINITY, minRg0 = Double.POSITIVE_INFINITY;
            double maxRg1 = 0.0, maxRg6 = 0.0, maxRg7 = 0.0;
            double maxRg8 = Double.NEGATIVE_INFINITY, minRg8 = Double.POSITIVE_INFINITY;
            double maxMacroH = Double.NEGATIVE_INFINITY;

            for (int ci = 0; ci < 4; ci++) {
                int lx = (ci & 1) != 0 ? 15 : 0;
                int lz = (ci & 2) != 0 ? 15 : 0;
                double px = x0 + lx;
                double pz = z0 + lz;
                if (gt != null) {
                    int idx = (lz << 4) | lx;
                    System.arraycopy(gt.geology, idx * 12, g, 0, 12);
                    System.arraycopy(gt.reliefGeo, idx * 17, rg, 0, 17);
                } else {
                    Geology.atInto(px, pz, g);
                    Relief.geologyInto(px, pz, rg);
                }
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

            double[] ub = new double[PROVINCE_COUNT];
            ub[PROV_VOLCANIC] = Math.max(
                Math.max(maxActiveMagma, Math.max(maxVolc, GeoMath.sstep(3.0, 14.0, maxRg7) * 0.65)),
                0.28 * maxVolc);
            ub[PROV_SEDIMENTARY] = maxSed;
            if (maxMacroH < 63.0 - 1e-9) {
                ub[PROV_PEAT_SHALLOW] = 0.0;
            } else {
                double maxHostOk = (1.0 - GeoMath.sstep(0.42, 0.78, minBase)) * (1.0 - GeoMath.sstep(0.32, 0.68, minVolc));
                double maxWetFlat = GeoMath.sstep(0.38, 0.68, maxRg6) * (1.0 - GeoMath.sstep(18.0, 55.0, minRg0));
                ub[PROV_PEAT_SHALLOW] = maxHostOk * Math.max(maxSed * 0.85, maxWetFlat * 0.85);
            }
            ub[PROV_CRATON] = GeoMath.sstep(0.56, 0.72, maxRg8)
                * Math.max(maxRg1, 0.72 * maxBase * GeoMath.sstep(0.20, 0.60, maxRg1));
            ub[PROV_KIMBERLITE] = (maxRg1 <= 0.35 || maxRg8 <= 0.66 || maxBase <= 0.25 || minVolc >= 0.35) ? 0.0 : 1.0;
            ub[PROV_COLLISION_SUTURE] = Math.max(maxSut, maxFold * GeoMath.sstep(35.0, 95.0, maxRg0));
            ub[PROV_OROGENIC_COPPER] = GeoMath.sstep(0.56, 0.72, maxRg8)
                * Math.max(maxFold, Math.max(maxSut * 0.90, maxVolc * 0.50));
            ub[PROV_CARBONATE] = maxCarb;
            double maxHeat = Math.max(maxActiveMagma, Math.max(0.85 * maxVolc, Math.max(0.75 * maxSut, 0.55 * maxFold)));
            ub[PROV_CARBONATE_CONTACT] = maxCarb * GeoMath.sstep(0.10, 0.44, maxHeat);
            ub[PROV_RIDGE_VMS] = maxVms;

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
            ub[PROV_HYDROTHERMAL_ACTIVE] = ubHydAct;
            ub[PROV_HYDROTHERMAL_DEEP] = ubHydDeep;
            ub[PROV_CONTINENTAL_BG] = maxRg8 >= 0.56 - 1e-12 ? 1.0 : 0.0;
            boolean contAllTrue = minRg8 >= 0.56 + 1e-12;
            ub[PROV_PLACER_GOLD] = maxMacroH < 40.0 ? 0.0 : 1.0;

            int mask = 0;
            for (int i = 0; i < PROVINCE_COUNT; i++) {
                if (ub[i] > 0.0) mask |= (1 << i);
            }
            pt = new ProvinceTier(mask, contAllTrue, ub);
            this.provinceTier = pt;
            return pt;
        }

        public int provinceMask() {
            return provinceTier().presentMask;
        }

        public double provinceUpperBound(int provinceId) {
            return provinceTier().ub[provinceId];
        }

        public boolean isContinentalBgAllTrue() {
            return provinceTier().contBgAllTrue;
        }

        double cachedPlacerSrcUb() {
            return placerSrcUb;
        }

        void publishPlacerSrcUb(double val) {
            this.placerSrcUb = val;
        }
    }
}
