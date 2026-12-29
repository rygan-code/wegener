package com.wegener.worldgen;

import com.mojang.datafixers.util.Either;
import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.mixin.StructurePiecesBuilderAccessor;
import com.wegener.mixin.StructurePlacementAccessor;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.structures.BuriedTreasureStructure;
import net.minecraft.world.level.levelgen.structure.structures.DesertPyramidStructure;
import net.minecraft.world.level.levelgen.structure.structures.IglooStructure;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.structures.JungleTempleStructure;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftStructure;
import net.minecraft.world.level.levelgen.structure.structures.NetherFossilStructure;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;
import net.minecraft.world.level.levelgen.structure.structures.OceanRuinStructure;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalStructure;
import net.minecraft.world.level.levelgen.structure.structures.ShipwreckStructure;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdStructure;
import net.minecraft.world.level.levelgen.structure.structures.SwampHutStructure;
import net.minecraft.world.level.levelgen.structure.structures.WoodlandMansionStructure;

/**
 * 模块 5：村庄临水强吸附 + 干燥内陆 75% 抑制 + 地表结构合理性与 Jigsaw 外围件剪枝。
 */
public final class WegenerStructureRules {
    private WegenerStructureRules() {}

    public static final int VILLAGE_SPACING = 34;
    public static final int VILLAGE_SEPARATION = 8;
    public static final int VILLAGE_SALT = 10387312;

    private static final int CACHE_MAX = 48_000;
    private static final class Sentinels {
        static final ChunkPos SUPPRESSED = new ChunkPos(Integer.MIN_VALUE, Integer.MIN_VALUE);
    }
    private static final Set<ChunkGeneratorStructureState> WEGENER_STATES =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final ThreadLocal<Integer> LOCATE_DEPTH = ThreadLocal.withInitial(() -> 0);

    private static final class VillageState {
        final long seed;
        final long epoch;
        final ConcurrentHashMap<Long, ChunkPos> cache = new ConcurrentHashMap<>();
        final Object[] regionLocks = new Object[64];
        VillageState(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
            for (int i = 0; i < regionLocks.length; i++) {
                regionLocks[i] = new Object();
            }
        }
    }
    private static volatile VillageState state;

    public static void bindSeed(long seed) {
        state = new VillageState(seed, com.wegener.util.SeedEpoch.world());
    }

    public static void registerState(ChunkGeneratorStructureState structureState) {
        if (structureState != null) {
            WEGENER_STATES.add(structureState);
        }
    }

    public static boolean isWegenerState(ChunkGeneratorStructureState structureState) {
        return structureState != null && WEGENER_STATES.contains(structureState);
    }

    public static void enterLocate() {
        LOCATE_DEPTH.set(LOCATE_DEPTH.get() + 1);
    }

    public static void exitLocate() {
        int d = LOCATE_DEPTH.get();
        if (d <= 1) {
            LOCATE_DEPTH.remove();
        } else {
            LOCATE_DEPTH.set(d - 1);
        }
    }

    public static boolean inLocate() {
        return LOCATE_DEPTH.get() > 0;
    }

    public static boolean isSuppressedVillageSentinel(StructurePlacement placement, ChunkPos pos) {
        if (!(placement instanceof RandomSpreadStructurePlacement rsp)) return false;
        if (rsp.spacing() != VILLAGE_SPACING || rsp.separation() != VILLAGE_SEPARATION) return false;
        if (((StructurePlacementAccessor) placement).wegener$getSalt() != VILLAGE_SALT) return false;
        int validSpan = VILLAGE_SPACING - VILLAGE_SEPARATION;
        return Math.floorMod(pos.x, VILLAGE_SPACING) >= validSpan
            || Math.floorMod(pos.z, VILLAGE_SPACING) >= validSpan;
    }

    public static void onServerStopped() {
        WEGENER_STATES.clear();
        state = null;
        LOCATE_DEPTH.remove();
        com.wegener.util.SeedEpoch.advanceWorld();
    }

    /**
     * 调整村庄区域候选区块：被抑制区域返回 {@code null}，供 {@code isPlacementChunk} 直接判定 {@code false}。
     */
    public static ChunkPos adjustVillageChunkOrNull(long seed, int rx, int rz, ChunkPos vanillaPos) {
        long epoch = com.wegener.util.SeedEpoch.world();
        VillageState st = state;
        if (st == null || st.seed != seed || st.epoch != epoch) {
            synchronized (WegenerStructureRules.class) {
                st = state;
                epoch = com.wegener.util.SeedEpoch.world();
                if (st == null || st.seed != seed || st.epoch != epoch) {
                    st = new VillageState(seed, epoch);
                    state = st;
                }
            }
        }
        ConcurrentHashMap<Long, ChunkPos> cacheMap = st.cache;
        long key = HashKeys.of(rx, rz);
        ChunkPos cached = cacheMap.get(key);
        if (cached != null) return cached == Sentinels.SUPPRESSED ? null : cached;

        ChunkPos res;
        synchronized (st.regionLocks[(rx * 31 + rz) & 63]) {
            cached = cacheMap.get(key);
            if (cached != null) return cached == Sentinels.SUPPRESSED ? null : cached;

            int minCx = Math.max(rx * VILLAGE_SPACING, vanillaPos.x - 16);
            int maxCx = Math.min(rx * VILLAGE_SPACING + (VILLAGE_SPACING - VILLAGE_SEPARATION - 1), vanillaPos.x + 16);
            int minCz = Math.max(rz * VILLAGE_SPACING, vanillaPos.z - 16);
            int maxCz = Math.min(rz * VILLAGE_SPACING + (VILLAGE_SPACING - VILLAGE_SEPARATION - 1), vanillaPos.z + 16);

            ChunkPos best = null;
            double bestScore = Double.POSITIVE_INFINITY;

            if (isValidWatersideVillageChunk(vanillaPos.x, vanillaPos.z)) {
                best = vanillaPos;
                bestScore = 0.0;
            } else {
                for (int cz = minCz; cz <= maxCz; cz += 2) {
                    for (int cx = minCx; cx <= maxCx; cx += 2) {
                        if (cx == vanillaPos.x && cz == vanillaPos.z) continue;
                        int wx = (cx << 4) + 8;
                        int wz = (cz << 4) + 8;
                        if (!isValidWatersideVillageChunk(cx, cz)) continue;
                        double h = MacroErosion.finalHeight(wx, wz);
                        double distSq = (double) (cx - vanillaPos.x) * (cx - vanillaPos.x)
                                      + (double) (cz - vanillaPos.z) * (cz - vanillaPos.z);
                        double score = distSq + 0.08 * Math.max(0.0, h - 95.0);
                        if (score < bestScore) {
                            bestScore = score;
                            best = new ChunkPos(cx, cz);
                        }
                    }
                }
            }

            if (best == null) {
                int wx0 = (vanillaPos.x << 4) + 8;
                int wz0 = (vanillaPos.z << 4) + 8;
                double p0 = MacroClimate.precipitation(wx0, wz0);
                double t0 = MacroClimate.temperature(wx0, wz0);
                double mh0 = MacroTerrain.height(wx0, wz0);
                boolean humidPlain = false;
                if (p0 >= 0.32 && t0 >= 1.0 && mh0 >= 48.0 && mh0 <= 330.0
                        && !MacroTerrain.activeVolcanoWithin(wx0, wz0, 400.0)
                        && !MacroHydro.isRiverWetColumn(wx0, wz0)) {
                    double h0 = MacroErosion.finalHeight(wx0, wz0);
                    humidPlain = h0 >= 64.0 && h0 <= 210.0
                        && isVillageBiome(MacroClimate.classify(wx0, wz0, h0))
                        && isFlatDryNeighborhood(wx0, wz0, h0);
                }
                if (!humidPlain) {
                    best = Sentinels.SUPPRESSED;
                } else {
                    double keepProb = 0.62 + 0.15 * Geology.at(wx0, wz0)[Geology.SED];
                    best = suppHash01(seed, rx, rz) < keepProb ? vanillaPos : Sentinels.SUPPRESSED;
                }
            }

            if (cacheMap.size() > CACHE_MAX) cacheMap.clear();
            ChunkPos prev = cacheMap.putIfAbsent(key, best);
            res = prev != null ? prev : best;
        }
        return res == Sentinels.SUPPRESSED ? null : res;
    }

    /**
     * 调整村庄区域候选区块（{@code /locate} 使用，抑制区返回区外哨兵并由 {@code ChunkGeneratorMixin} 零负载跳过）。
     */
    public static ChunkPos adjustVillageChunk(long seed, int rx, int rz, ChunkPos vanillaPos) {
        ChunkPos adj = adjustVillageChunkOrNull(seed, rx, rz, vanillaPos);
        return adj != null ? adj : new ChunkPos(rx * VILLAGE_SPACING - 1, rz * VILLAGE_SPACING - 1);
    }

    /** 校验结构锚点与 Jigsaw 外围件；非地表结构原样放行（海底/活火山矿井与非寒带冰屋额外过滤）。 */
    public static Optional<Structure.GenerationStub> filterAndPrune(Structure structure,
                                                                    Structure.GenerationContext context,
                                                                    Structure.GenerationStub stub) {
        BlockPos pos = stub.position();
        int sx = pos.getX();
        int sz = pos.getZ();
        ResourceLocation key = context.registryAccess().registryOrThrow(Registries.STRUCTURE).getKey(structure);
        String id = key != null ? key.toString() : "";

        if ("minecraft:trail_ruins".equals(id)) {
            double hTrail = MacroErosion.finalHeight(sx, sz);
            if (SiteRules.isSubmergedWater(sx, sz, hTrail)
                    || !Double.isNaN(Drainage.surfaceWaterForBed(sx, sz, hTrail))
                    || MacroHydro.isRiverWetColumn(sx, sz)
                    || MacroTerrain.activeVolcanoWithin(sx, sz, 220.0)
                    || MacroTerrain.inActiveVolcanoCore(sx, sz, 36.0)
                    || MacroTerrain.inActiveCalderaMagma(sx, sz)) {
                return Optional.empty();
            }
            boolean favored = MacroHydro.riverEdgeDistance(sx, sz) <= 96.0
                    || Drainage.creekEdgeDistance(sx, sz) <= 64.0
                    || MacroErosion.alluvialFanInfo(sx, sz) != null
                    || MacroErosion.deltaU(sx, sz) <= 1.25;
            if (!favored && suppHash01(context.seed() ^ 0x72A11L, sx >> 4, sz >> 4) >= 0.35) {
                return Optional.empty();
            }
            return Optional.of(stub);
        }
        if (structure instanceof MineshaftStructure) {
            if (!SiteRules.allowMineshaft(context.seed(), sx, sz)) {
                return Optional.empty();
            }
            return Optional.of(stub);
        }
        if (structure instanceof StrongholdStructure
                || "minecraft:ancient_city".equals(id)
                || "minecraft:trial_chambers".equals(id)
                || structure.step() == GenerationStep.Decoration.UNDERGROUND_STRUCTURES) {
            if ((structure instanceof StrongholdStructure || "minecraft:trial_chambers".equals(id))
                    && MacroErosion.finalHeight(sx, sz) < 16.0) {
                return Optional.empty();
            }
            if (MacroTerrain.inActiveVolcanoCore(sx, sz, 36.0)
                    || MacroTerrain.inActiveCalderaMagma(sx, sz)) {
                return Optional.empty();
            }
            if ("minecraft:trial_chambers".equals(id)
                    && DeepCavernsPlanner.isKarstUndergroundRiverNear(context.seed(), sx, sz, 20.0)) {
                return Optional.empty();
            }
            return Optional.of(stub);
        }
        if (structure instanceof ShipwreckStructure || structure instanceof OceanRuinStructure) {
            if (MacroErosion.finalHeight(sx, sz) < 16.0
                    || MacroTerrain.inActiveVolcanoCore(sx, sz, 48.0)) {
                return Optional.empty();
            }
            return Optional.of(stub);
        }
        if (structure instanceof OceanMonumentStructure) {
            double[] tg = MacroTerrain.geology(sx, sz);
            if (MacroErosion.finalHeight(sx, sz) < -44.5
                    || MacroClimate.classify(sx, sz) == ClimateZone.ABYSSAL_TRENCH_OCEAN
                    || MacroTerrain.inActiveVolcanoCore(sx, sz, 64.0)
                    || ((int) Math.round(tg[8]) == 2 && tg[7] < 220.0)) {
                return Optional.empty();
            }
            return Optional.of(stub);
        }
        if (structure instanceof RuinedPortalStructure) {
            double hSurfP = MacroErosion.finalHeight(sx, sz);
            if (hSurfP < 42.0
                    || MacroTerrain.inActiveVolcanoCore(sx, sz, 28.0)
                    || MacroTerrain.inActiveCalderaMagma(sx, sz)) {
                return Optional.empty();
            }
            boolean tectonicHot = Geology.provinceScore("hydrothermal_deep", sx, sz) >= 0.20
                || Geology.provinceScore("collision_suture", sx, sz) >= 0.25
                || Geology.at(sx, sz)[Geology.U] >= 26.0;
            if (!tectonicHot && suppHash01(MacroClimate.seed(), sx >> 4, sz >> 4) >= 0.15) {
                return Optional.empty();
            }
            return Optional.of(stub);
        }
        if (structure instanceof IglooStructure && MacroClimate.temperature(sx, sz) > -3.5) {
            return Optional.empty();
        }
        if (!isSurfaceOnlyStructure(structure, stub)) {
            return Optional.of(stub);
        }
        double hSurf = MacroErosion.finalHeight(sx, sz);

        if (!(structure instanceof SwampHutStructure)) {
            if (SiteRules.isSubmergedWater(sx, sz, hSurf) || !Double.isNaN(Drainage.surfaceWaterForBed(sx, sz, hSurf))
                    || MacroHydro.isRiverWetColumn(sx, sz)) {
                return Optional.empty();
            }
        }
        if (MacroTerrain.activeVolcanoWithin(sx, sz, 220.0)) {
            return Optional.empty();
        }
        if (localHeightSpan(sx, sz, 8) > 9.0) {
            return Optional.empty();
        }

        if ("minecraft:pillager_outpost".equals(id)) {
            if (!isOutpostSiteClearOfWaterAndCliffs(sx, sz)) {
                return Optional.empty();
            }
            boolean favored = hSurf >= 78.0 || localHeightSpan(sx, sz, 24) >= 5.0;
            if (!favored && suppHash01(context.seed() ^ 0x0079057L, sx >> 4, sz >> 4) >= 0.35) {
                return Optional.empty();
            }
        }
        if (structure instanceof WoodlandMansionStructure) {
            return validateFullFootprint(stub, 10.0);
        }
        if (structure instanceof DesertPyramidStructure || structure instanceof JungleTempleStructure) {
            return validateFullFootprint(stub, 8.0);
        }
        if (structure instanceof JigsawStructure && pos.getY() >= 58) {
            return pruneJigsawPieces(stub, hSurf, id);
        }
        return Optional.of(stub);
    }

    private static Optional<Structure.GenerationStub> validateFullFootprint(Structure.GenerationStub stub, double maxSpan) {
        StructurePiecesBuilder builder = stub.getPiecesBuilder();
        if (builder.isEmpty()) return Optional.empty();
        BoundingBox bb = builder.getBoundingBox();
        int minX = bb.minX(), maxX = bb.maxX(), minZ = bb.minZ(), maxZ = bb.maxZ();
        if (minX <= maxX && minZ <= maxZ) {
            int midX = (minX + maxX) >> 1;
            int midZ = (minZ + maxZ) >> 1;
            int[][] pts = {
                {minX, minZ}, {maxX, minZ}, {minX, maxZ}, {maxX, maxZ},
                {midX, minZ}, {midX, maxZ}, {minX, midZ}, {maxX, midZ}, {midX, midZ}
            };
            double minH = Double.MAX_VALUE, maxH = -Double.MAX_VALUE;
            for (int[] p : pts) {
                double h = MacroErosion.finalHeight(p[0], p[1]);
                if (SiteRules.isSubmergedWater(p[0], p[1], h)
                        || !Double.isNaN(Drainage.surfaceWaterForBed(p[0], p[1], h))
                        || MacroHydro.isRiverWetColumn(p[0], p[1])
                        || MacroTerrain.inActiveVolcanoCore(p[0], p[1], 36.0)
                        || MacroTerrain.inActiveCalderaMagma(p[0], p[1])) {
                    return Optional.empty();
                }
                if (h < minH) minH = h;
                if (h > maxH) maxH = h;
            }
            if (maxH - minH > maxSpan) {
                return Optional.empty();
            }
        }
        return Optional.of(new Structure.GenerationStub(stub.position(), Either.right(builder)));
    }

    public static boolean isSurfaceOnlyStructure(Structure structure, Structure.GenerationStub stub) {
        if (structure.step() == GenerationStep.Decoration.UNDERGROUND_STRUCTURES
                || structure.step() == GenerationStep.Decoration.STRONGHOLDS) {
            return false;
        }
        if (structure instanceof MineshaftStructure
                || structure instanceof StrongholdStructure
                || structure instanceof BuriedTreasureStructure
                || structure instanceof NetherFossilStructure
                || structure instanceof OceanMonumentStructure
                || structure instanceof OceanRuinStructure
                || structure instanceof ShipwreckStructure
                || structure instanceof RuinedPortalStructure) {
            return false;
        }
        if (structure instanceof JigsawStructure) {
            BlockPos pos = stub.position();
            if (pos.getY() < 58 && MacroErosion.finalHeight(pos.getX(), pos.getZ()) > pos.getY() + 12.0) {
                return false;
            }
        }
        return true;
    }

    private static String pieceElementTag(StructurePiece piece) {
        if (piece instanceof PoolElementStructurePiece pe) {
            return pe.getElement().toString().toLowerCase(java.util.Locale.ROOT);
        }
        return "";
    }

    /** 纯 Java 结构选址与水体净空判定（无 Minecraft 类依赖，供离线单测与运行期规则共用）。 */
    public static final class SiteRules {
        private SiteRules() {}

        private static final ThreadLocal<double[]> LK_SCRATCH = ThreadLocal.withInitial(() -> new double[3]);

        public static boolean isSubmergedWater(int px, int pz, double h) {
            return h < 62.05 && WaterFill.columnSeaOrInlandTop(px, pz, h, 63) != WaterFill.NONE;
        }

        public static boolean isPointClearOfWater(int px, int pz, double h, double waterClearance) {
            if (isSubmergedWater(px, pz, h)) return false;
            if (!Double.isNaN(Drainage.surfaceWaterForBed(px, pz, h))) return false;
            if (MacroHydro.isRiverWetColumn(px, pz)) return false;
            if (Drainage.creekSignedEdgeDistance(px, pz) <= waterClearance) return false;
            if (MacroHydro.riverEdgeDistance(px, pz) <= waterClearance) return false;
            if (waterClearance > 0.0 && MacroHydro.nearestWetLakeInfo(px, pz, waterClearance, LK_SCRATCH.get())) {
                return false;
            }
            double[] lctx = MacroHydro.lakeShoreContext(px, pz, h);
            if (lctx != null && lctx.length >= 5 && lctx[4] < waterClearance && h <= lctx[0] + 1.5) {
                return false;
            }
            double pondMaxRho = 1.0 + Math.max(0.0, waterClearance) / 24.0;
            if (MacroErosion.pondRhoWithin(px, pz, pondMaxRho) < pondMaxRho) {
                return false;
            }
            double[] sp = MacroErosion.saltPlayaInfoForBed(px, pz, h, false);
            if (sp != null && sp[0] > 0.20) {
                return false;
            }
            return !(MacroClimate.isBound() && VolcanicLavaFlows.sample(MacroClimate.seed(), px, pz) != null);
        }

        public static double localHeightSpan(int x, int z, int r) {
            double h0 = MacroErosion.finalHeight(x, z);
            double h1 = MacroErosion.finalHeight(x + r, z);
            double h2 = MacroErosion.finalHeight(x - r, z);
            double h3 = MacroErosion.finalHeight(x, z + r);
            double h4 = MacroErosion.finalHeight(x, z - r);
            double min = Math.min(h0, Math.min(Math.min(h1, h2), Math.min(h3, h4)));
            double max = Math.max(h0, Math.max(Math.max(h1, h2), Math.max(h3, h4)));
            return max - min;
        }

        /** 计算指定点在废弃矿井关联成矿省（造山铜/缝合带/深部热液/碳酸盐接触带/克拉通/金伯利岩/沉积层）的最高矿藏潜能评分。 */
        public static double mineshaftProvinceScore(int sx, int sz) {
            double ore = Math.max(
                Math.max(Geology.provinceScore("orogenic_copper", sx, sz),
                         Geology.provinceScore("collision_suture", sx, sz)),
                Math.max(Geology.provinceScore("hydrothermal_deep", sx, sz),
                         Math.max(Geology.provinceScore("carbonate_contact", sx, sz),
                                  Math.max(Geology.provinceScore("craton", sx, sz),
                                           Geology.provinceScore("kimberlite", sx, sz)))));
            double sed = 0.65 * Geology.provinceScore("sedimentary", sx, sz);
            return Math.max(ore, sed);
        }

        /** 废弃矿井选址规则：排除洋壳深谷与活跃火山心部，并耦合地质成矿省潜力。 */
        public static boolean allowMineshaft(long seed, int sx, int sz) {
            if (MacroErosion.finalHeight(sx, sz) < 58.0
                    || MacroTerrain.inActiveVolcanoCore(sx, sz, 36.0)
                    || MacroTerrain.inActiveCalderaMagma(sx, sz)) {
                return false;
            }
            double score = mineshaftProvinceScore(sx, sz);
            if (score < 0.20) return false;
            if (score >= 0.55) return true;
            double t = (score - 0.20) / 0.35;
            double keepProb = 0.22 + 0.78 * (t * t * (3.0 - 2.0 * t));
            return hash01(seed ^ 0x4D1E5AL, sx >> 4, sz >> 4) < keepProb;
        }

        private static double hash01(long seed, int rx, int rz) {
            long h = seed * 0x9E3779B97F4A7C15L ^ (rx * 0xBF58476D1CE4E5B9L) ^ (rz * 0x94D049BB133111EBL) ^ 0xA11A9E5L;
            h ^= h >>> 30;
            h *= 0xBF58476D1CE4E5B9L;
            h ^= h >>> 27;
            h *= 0x94D049BB133111EBL;
            h ^= h >>> 31;
            return (h >>> 11) * (1.0 / (1L << 53));
        }

        /** 掠夺者前哨站选址净空判定：避开陡崖峭壁与穿行河溪（含外围 20–24 格环带）。 */
        public static boolean isOutpostSiteClearOfWaterAndCliffs(int sx, int sz) {
            double h0 = MacroErosion.finalHeight(sx, sz);
            if (isSubmergedWater(sx, sz, h0) || !isPointClearOfWater(sx, sz, h0, 18.0)) return false;
            if (localHeightSpan(sx, sz, 12) > 11.0 || localHeightSpan(sx, sz, 24) > 16.0) return false;
            int[][] rings = {
                {14, 0}, {-14, 0}, {0, 14}, {0, -14}, {10, 10}, {10, -10}, {-10, 10}, {-10, -10},
                {24, 0}, {-24, 0}, {0, 24}, {0, -24}, {17, 17}, {17, -17}, {-17, 17}, {-17, -17}
            };
            for (int[] off : rings) {
                int px = sx + off[0], pz = sz + off[1];
                double ph = MacroErosion.finalHeight(px, pz);
                if (!isPointClearOfWater(px, pz, ph, 4.0) || Math.abs(ph - h0) > 9.5) {
                    return false;
                }
            }
            return true;
        }
    }

    private static boolean isPointClearOfWater(int px, int pz, double h, double waterClearance) {
        return SiteRules.isPointClearOfWater(px, pz, h, waterClearance);
    }

    /** 掠夺者前哨站选址净空判定：避开陡崖峭壁与穿行河溪（含外围 20–24 格环带）。 */
    public static boolean isOutpostSiteClearOfWaterAndCliffs(int sx, int sz) {
        return SiteRules.isOutpostSiteClearOfWaterAndCliffs(sx, sz);
    }

    private static boolean isPieceDryAndLevel(BoundingBox bb, double anchorH, double maxCornerSpan, double waterClearance) {
        BlockPos c = bb.getCenter();
        int cx = c.getX(), cz = c.getZ();
        double ch = MacroErosion.finalHeight(cx, cz);
        if (Math.abs(ch - anchorH) > 7.0) return false;
        int[][] pts = {
            {cx, cz},
            {bb.minX(), bb.minZ()}, {bb.maxX(), bb.minZ()}, {bb.minX(), bb.maxZ()}, {bb.maxX(), bb.maxZ()},
            {cx, bb.minZ()}, {cx, bb.maxZ()}, {bb.minX(), cz}, {bb.maxX(), cz}
        };
        double minH = Double.POSITIVE_INFINITY, maxH = Double.NEGATIVE_INFINITY;
        for (int[] pt : pts) {
            double h = MacroErosion.finalHeight(pt[0], pt[1]);
            if (!isPointClearOfWater(pt[0], pt[1], h, waterClearance)) return false;
            if (h < minH) minH = h;
            if (h > maxH) maxH = h;
        }
        return maxH - minH <= maxCornerSpan;
    }

    /** 纯 Java Jigsaw 组件存活与孤立节点清理逻辑（无 Minecraft 类依赖，供离线单测与运行期规则共用）。 */
    public static final class JigsawPruning {
        private JigsawPruning() {}

        public static boolean evaluateOutpostViability(List<String> pieceTags, List<Boolean> valid) {
            if (pieceTags.isEmpty() || valid.size() != pieceTags.size() || !Boolean.TRUE.equals(valid.get(0))) {
                return false;
            }
            boolean hasTower = false;
            for (int i = 0; i < pieceTags.size(); i++) {
                String tag = pieceTags.get(i);
                if (tag != null && tag.contains("watchtower")) {
                    hasTower = true;
                    if (!Boolean.TRUE.equals(valid.get(i))) {
                        return false;
                    }
                }
            }
            return hasTower;
        }

        public static boolean isJunctionLinked(List<int[]> keptXZBoxes, int selfIdx, int jx, int jz) {
            for (int k = 0; k < keptXZBoxes.size(); k++) {
                if (k == selfIdx) continue;
                int[] b = keptXZBoxes.get(k);
                if (jx >= b[0] && jx <= b[2] && jz >= b[1] && jz <= b[3]) {
                    return true;
                }
            }
            return false;
        }

        public static List<int[]> filterLinkedJunctionCoords(List<int[]> keptXZBoxes, int selfIdx, List<int[]> junctionXZs) {
            List<int[]> out = new ArrayList<>(junctionXZs.size());
            for (int[] j : junctionXZs) {
                if (isJunctionLinked(keptXZBoxes, selfIdx, j[0], j[1])) {
                    out.add(j);
                }
            }
            return out;
        }
    }

    private static Optional<Structure.GenerationStub> pruneJigsawPieces(Structure.GenerationStub stub,
                                                                        double anchorH,
                                                                        String structureId) {
        StructurePiecesBuilder builder = stub.getPiecesBuilder();
        List<StructurePiece> pieces = ((StructurePiecesBuilderAccessor) builder).wegener$getPieces();
        int n = pieces.size();
        if (n == 0) {
            return Optional.empty();
        }
        boolean isOutpost = "minecraft:pillager_outpost".equals(structureId);
        double rootMaxSpan = isOutpost ? 10.0 : 11.0;
        double rootClearance = isOutpost ? 10.0 : 4.0;
        if (n == 1) {
            if (isOutpost || !isPieceDryAndLevel(pieces.get(0).getBoundingBox(), anchorH, rootMaxSpan, rootClearance)) {
                return Optional.empty();
            }
            return Optional.of(new Structure.GenerationStub(stub.position(), Either.right(builder)));
        }
        List<String> tags = new ArrayList<>(n);
        List<Boolean> validList = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            tags.add(pieceElementTag(pieces.get(i)));
            validList.add(Boolean.FALSE);
        }

        if (!isPieceDryAndLevel(pieces.get(0).getBoundingBox(), anchorH, rootMaxSpan, rootClearance)) {
            return Optional.empty();
        }
        validList.set(0, Boolean.TRUE);

        for (int i = 1; i < n; i++) {
            String tag = tags.get(i);
            boolean isTower = isOutpost && tag.contains("watchtower");
            double spanLim = isTower ? 10.0 : 8.0;
            double waterClearance = isOutpost ? 10.0 : (tag.contains("street") ? 1.5 : 4.0);
            validList.set(i, isPieceDryAndLevel(pieces.get(i).getBoundingBox(), anchorH, spanLim, waterClearance));
        }

        if (isOutpost) {
            if (!JigsawPruning.evaluateOutpostViability(tags, validList)) {
                return Optional.empty();
            }
            for (int i = 1; i < n; i++) {
                if (!Boolean.TRUE.equals(validList.get(i)) || !tags.get(i).contains("feature_plate")) continue;
                BoundingBox bbP = pieces.get(i).getBoundingBox();
                boolean hadChild = false;
                boolean keptChild = false;
                for (int c = 1; c < n; c++) {
                    if (c == i) continue;
                    String tc = tags.get(c);
                    if (tc.contains("base_plate") || tc.contains("watchtower") || tc.contains("feature_plate")) continue;
                    BoundingBox bbC = pieces.get(c).getBoundingBox();
                    boolean xzOverlap = bbP.minX() <= bbC.maxX() && bbP.maxX() >= bbC.minX()
                        && bbP.minZ() <= bbC.maxZ() && bbP.maxZ() >= bbC.minZ();
                    if (xzOverlap) {
                        hadChild = true;
                        if (Boolean.TRUE.equals(validList.get(c))) {
                            keptChild = true;
                        }
                    }
                }
                if (hadChild && !keptChild) {
                    validList.set(i, Boolean.FALSE);
                }
            }
        }

        boolean[] visited = new boolean[n];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        visited[0] = true;
        q.add(0);
        while (!q.isEmpty()) {
            int cur = q.poll();
            BoundingBox bbCur = pieces.get(cur).getBoundingBox();
            for (int j = 1; j < n; j++) {
                if (visited[j] || !Boolean.TRUE.equals(validList.get(j))) continue;
                BoundingBox bbNext = pieces.get(j).getBoundingBox();
                boolean xzTouch = bbCur.minX() - 1 <= bbNext.maxX() && bbCur.maxX() + 1 >= bbNext.minX()
                    && bbCur.minZ() - 1 <= bbNext.maxZ() && bbCur.maxZ() + 1 >= bbNext.minZ();
                int yGap = Math.max(bbCur.minY(), bbNext.minY()) - Math.min(bbCur.maxY(), bbNext.maxY());
                if (xzTouch && yGap <= 16) {
                    visited[j] = true;
                    q.add(j);
                }
            }
        }

        List<StructurePiece> kept = new ArrayList<>(n);
        boolean keptHasTower = false;
        for (int i = 0; i < n; i++) {
            if (visited[i]) {
                kept.add(pieces.get(i));
                if (isOutpost && tags.get(i).contains("watchtower")) {
                    keptHasTower = true;
                }
            }
        }
        if (isOutpost && !keptHasTower) {
            return Optional.empty();
        }
        if (kept.size() < 2) {
            return Optional.empty();
        }

        List<int[]> keptXZBoxes = new ArrayList<>(kept.size());
        for (StructurePiece kp : kept) {
            BoundingBox bbK = kp.getBoundingBox();
            keptXZBoxes.add(new int[]{bbK.minX(), bbK.minZ(), bbK.maxX(), bbK.maxZ()});
        }
        for (int i = 0; i < kept.size(); i++) {
            if (kept.get(i) instanceof PoolElementStructurePiece pe) {
                List<JigsawJunction> jjList = pe.getJunctions();
                for (int idx = jjList.size() - 1; idx >= 0; idx--) {
                    JigsawJunction jj = jjList.get(idx);
                    if (!JigsawPruning.isJunctionLinked(keptXZBoxes, i, jj.getSourceX(), jj.getSourceZ())) {
                        jjList.remove(idx);
                    }
                }
            }
        }

        pieces.clear();
        pieces.addAll(kept);
        return Optional.of(new Structure.GenerationStub(stub.position(), Either.right(builder)));
    }

    /**
     * 严格保守的 O(1) 宏观预筛：仅剔除数学上不可能满足村庄高程 [64, 210]、非活火山、非河道湿列及村庄群系的候选点，
     * 避免在深海/极峰/热雨林区域盲目触发 {@link MacroErosion#finalHeight} 与 24 点探针。
     */
    static boolean passesConservativeVillagePreScreen(int wx, int wz) {
        if (MacroTerrain.activeVolcanoWithin(wx, wz, 400.0)) return false;
        if (MacroHydro.isRiverWetColumn(wx, wz)) return false;
        double mh = MacroTerrain.height(wx, wz);
        if (mh < 48.0 || mh > 330.0) return false;
        double tBase = MacroClimate.temperature(wx, wz);
        double pBase = MacroClimate.precipitation(wx, wz);
        if (tBase > 24.0 && pBase > 0.78 && mh < 110.0 && MacroTerrain.calderaAt(wx, wz) == null) {
            return false;
        }
        return true;
    }

    private static boolean isValidWatersideVillageChunk(int cx, int cz) {
        int wx = (cx << 4) + 8;
        int wz = (cz << 4) + 8;
        if (!passesConservativeVillagePreScreen(wx, wz)) return false;
        double h = MacroErosion.finalHeight(wx, wz);
        if (h < 64.0 || h > 210.0) return false;
        if (!Double.isNaN(Drainage.surfaceWaterForBed(wx, wz, h))) return false;
        if (!isVillageBiome(MacroClimate.classify(wx, wz, h))) return false;
        if (!isFlatDryNeighborhood(wx, wz, h)) return false;
        return isFreshWatersideOrCoast(wx, wz);
    }

    private static boolean isFreshWatersideOrCoast(int wx, int wz) {
        double[] spSelf = MacroErosion.saltPlayaInfo(wx, wz);
        if (spSelf != null && spSelf[0] > 0.20) return false;
        double[] pr = MacroHydro.channelProfile(wx, wz);
        if (pr != null) {
            if (pr[4] < 0.5 && Math.max(0.0, pr[0] - Math.max(1.0, pr[1])) <= 96.0) return true;
            if (pr[4] >= 0.5 && MacroHydro.nearestRiverEdgeWithin(wx, wz, 96.0, true) <= 96.0) return true;
        }
        if (Drainage.creekEdgeDistance(wx, wz) <= 72.0) return true;
        boolean checkCoast = MacroClimate.precipitation(wx, wz) >= 0.30 && MacroClimate.temperature(wx, wz) >= 0.0;
        int[] radii = {28, 56, 88};
        for (int r : radii) {
            for (int k = 0; k < 8; k++) {
                double ang = k * (Math.PI * 0.25);
                double px = wx + r * Math.cos(ang);
                double pz = wz + r * Math.sin(ang);
                double ph = MacroErosion.finalHeight(px, pz);
                if (ph > 62.8 && !Double.isNaN(Drainage.surfaceWaterForBed(px, pz, ph))) {
                    double[] sp = MacroErosion.saltPlayaInfoForBed(px, pz, ph, false);
                    if (sp != null && sp[0] > 0.20) continue;
                    double[] lctx = MacroHydro.lakeShoreContext(px, pz, ph);
                    if (lctx != null && lctx.length >= 4 && lctx[3] > 0.5) continue;
                    return true;
                }
                if (checkCoast && ph <= 62.5 && !MacroHydro.inlandSea(px, pz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isVillageBiome(ClimateZone z) {
        return switch (z) {
            case PLAINS, MEADOW, DESERT, SAVANNA, TAIGA, SNOWY_PLAINS, FOREST_TUNDRA, TEMPERATE_STEPPE -> true;
            default -> false;
        };
    }

    private static boolean isFlatDryNeighborhood(int wx, int wz, double h0) {
        if (MacroHydro.isRiverWetColumn(wx, wz)) return false;
        double hMin = h0, hMax = h0;
        int[][] offs = {{12, 0}, {-12, 0}, {0, 12}, {0, -12}};
        for (int[] o : offs) {
            double hi = MacroErosion.finalHeight(wx + o[0], wz + o[1]);
            if ((hi < 63.0 && (!MacroHydro.inlandSea(wx + o[0], wz + o[1])
                    || WaterFill.columnSeaOrInlandTop(wx + o[0], wz + o[1], hi, 63) != WaterFill.NONE))
                    || !Double.isNaN(Drainage.surfaceWaterForBed(wx + o[0], wz + o[1], hi))) return false;
            if (MacroHydro.isRiverWetColumn(wx + o[0], wz + o[1])) return false;
            if (Math.abs(hi - h0) > 6.5) return false;
            if (hi < hMin) hMin = hi;
            if (hi > hMax) hMax = hi;
        }
        return hMax - hMin <= 9.0;
    }

    private static double localHeightSpan(int x, int z, int r) {
        return SiteRules.localHeightSpan(x, z, r);
    }

    private static double suppHash01(long seed, int rx, int rz) {
        return SiteRules.hash01(seed, rx, rz);
    }
}
