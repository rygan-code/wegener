package com.wegener.worldgen;

import com.wegener.WegenerConfig;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;

/**
 * 魏格纳水生生物温盐分区及极地/高山苔原北极熊隔离过滤：
 * <ul>
 *   <li>严格区分海洋/河口微咸水（{@link Rules#isMarineWater}）与内陆淡水/内流咸湖，阻断咸水鳕鱼与鱿鱼在高原淡水河湖刷新；</li>
 *   <li>按海水与河流水温分级过滤鲑鱼、鳕鱼、热带鱼、河豚、海豚与鱿鱼，并在温凉高海拔深水河湖放行鲑鱼；</li>
 *   <li>按等效纬度与海平面基准温隔离极地苔原与中低纬高山苔原，禁止热带/温带高山刷出北极熊。</li>
 * </ul>
 */
public final class WegenerAquaticMobEvents {
    private WegenerAquaticMobEvents() {}

    /** 纯 Java 水生温盐与北极熊生境判定（零 {@code net.minecraft.*} 依赖，供运行期与离线单测共用）。 */
    public static final class Rules {
        private Rules() {}

        public static boolean isMarineWater(int x, int y, int z) {
            return y <= WaterFill.SEA - 1
                && !MacroHydro.inlandSea(x, z)
                && (MacroTerrain.height(x, z) < 63.0 || MacroErosion.deltaU(x, z) <= 1.0);
        }

        public static boolean allowPolarBear(int x, int y, int z) {
            return MacroClimate.isPolarTundra(x, z, y);
        }

        public static boolean allowTropicalFishSpecialBiome(boolean allowsAnyHeightTag, boolean isMangroveSwamp,
                                                            int x, int z) {
            return allowsAnyHeightTag || (isMangroveSwamp && MacroClimate.temperatureAtHeight(x, z, 63.0) >= 17.5);
        }

        public static boolean allowAquatic(String species, int x, int y, int z) {
            boolean marine = isMarineWater(x, y, z);
            double tSea = MacroClimate.temperatureAtHeight(x, z, 63.0);
            if (marine) {
                return switch (species) {
                    case "cod" -> tSea >= -2.5 && tSea <= 19.0;
                    case "squid" -> tSea >= -3.5;
                    case "tropical_fish", "pufferfish" -> tSea >= 17.5;
                    case "dolphin" -> tSea >= 0.5;
                    case "salmon" -> tSea >= -2.5 && tSea <= 15.5;
                    default -> true;
                };
            }
            // 内陆淡水河湖与大泽（Wave 4H 选项 B — 原版 MC 体验）：干盐滩卤水池一律无鱼；海豚与河豚严格海洋专属；
            // 淡水按水温分区刷鲑鱼/鳕鱼/热带鱼，并在非严寒宽深河湖重新放行鱿鱼。
            if (MacroErosion.saltPlayaInfo(x, z) != null) return false;
            double tLoc = MacroClimate.localTemperature(x, z, y);
            return switch (species) {
                case "salmon" -> tLoc >= -4.5 && tLoc <= 18.0;
                case "cod" -> tLoc >= 12.0 && tLoc <= 25.0;
                case "tropical_fish" -> tLoc >= 20.0;
                case "squid" -> tLoc >= -3.5;
                case "dolphin", "pufferfish" -> false;
                default -> true;
            };
        }

        /** 根据淡水河湖局地水温选择区块初始鱼群物种编码（无适温或干盐滩返回 null）。 */
        public static String pickFreshwaterSchoolSpecies(int x, int y, int z, double roll) {
            if (isMarineWater(x, y, z) || MacroErosion.saltPlayaInfo(x, z) != null) return null;
            double tLoc = MacroClimate.localTemperature(x, z, y);
            if (tLoc < -4.5) return null;
            if (tLoc >= 20.0) {
                return (tLoc <= 25.0 && roll < 0.35) ? "cod" : "tropical_fish";
            }
            if (tLoc >= 12.0) {
                return (tLoc <= 18.0 && roll < 0.50) ? "salmon" : "cod";
            }
            return "salmon";
        }
    }

    public static void onSpawnPlacementCheck(MobSpawnEvent.SpawnPlacementCheck event) {
        MobSpawnType spawnType = event.getSpawnType();
        if (spawnType != MobSpawnType.NATURAL && spawnType != MobSpawnType.CHUNK_GENERATION) return;

        ServerLevelAccessor levelAcc = event.getLevel();
        ServerLevel sl = levelAcc.getLevel();
        if (!(sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return;
        if (!MacroTerrain.isBoundTo(sl.getSeed())) return;

        EntityType<?> type = event.getEntityType();
        BlockPos pos = event.getPos();
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();

        if (type == EntityType.POLAR_BEAR) {
            if (!Rules.allowPolarBear(x, y, z)) {
                event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
            }
            return;
        }

        String species;
        if (type == EntityType.COD) species = "cod";
        else if (type == EntityType.SQUID) species = "squid";
        else if (type == EntityType.TROPICAL_FISH) {
            var biome = levelAcc.getBiome(pos);
            if (Rules.allowTropicalFishSpecialBiome(
                    biome.is(BiomeTags.ALLOWS_TROPICAL_FISH_SPAWNS_AT_ANY_HEIGHT),
                    biome.is(Biomes.MANGROVE_SWAMP), x, z)) {
                return;
            }
            species = "tropical_fish";
        }
        else if (type == EntityType.PUFFERFISH) species = "pufferfish";
        else if (type == EntityType.DOLPHIN) species = "dolphin";
        else if (type == EntityType.SALMON) species = "salmon";
        else return;

        if (!Rules.allowAquatic(species, x, y, z)) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
            return;
        }

        // 高海拔河湖（y > seaLevel）：放行所有已通过温盐校验的淡水鱼类与鱿鱼，要求 >= 2 格水深即可生成
        boolean isFreshAllowed = (type == EntityType.SALMON || type == EntityType.COD
            || type == EntityType.TROPICAL_FISH || type == EntityType.SQUID);
        if (!isFreshAllowed || !WegenerConfig.enableHighAltitudeWaterSpawns() || y <= sl.getSeaLevel()) {
            return;
        }
        if (!levelAcc.getBlockState(pos).is(Blocks.WATER)
                || !levelAcc.getFluidState(pos).is(FluidTags.WATER)) {
            return;
        }
        boolean hasTwoDeepColumn = levelAcc.getFluidState(pos.below()).is(FluidTags.WATER)
            || levelAcc.getFluidState(pos.above()).is(FluidTags.WATER);
        if (!hasTwoDeepColumn) return;

        event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.SUCCEED);
    }
}
