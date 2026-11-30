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
            double tLoc = MacroClimate.temperatureAtHeight(x, z, y);
            return switch (species) {
                case "cod" -> marine && tSea >= -2.5 && tSea <= 19.0;
                case "squid" -> marine && tSea >= -3.5;
                case "tropical_fish", "pufferfish" -> marine && tSea >= 17.5;
                case "dolphin" -> marine && tSea >= 0.5;
                case "salmon" -> marine
                    ? (tSea >= -2.5 && tSea <= 15.5)
                    : (tLoc >= -4.5 && tLoc <= 16.5 && MacroErosion.saltPlayaInfo(x, z) == null);
                default -> true;
            };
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

        if (type != EntityType.SALMON || !WegenerConfig.enableHighAltitudeWaterSpawns() || y <= sl.getSeaLevel()) {
            return;
        }
        if (!levelAcc.getBlockState(pos).is(Blocks.WATER)
                || !levelAcc.getFluidState(pos).is(FluidTags.WATER)
                || !levelAcc.getFluidState(pos.below()).is(FluidTags.WATER)) {
            return;
        }
        boolean hasThreeDeepColumn = levelAcc.getFluidState(pos.above()).is(FluidTags.WATER)
            || levelAcc.getFluidState(pos.below(2)).is(FluidTags.WATER);
        if (!hasThreeDeepColumn) return;

        event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.SUCCEED);
    }
}
