package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.erosion.MacroErosion;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.MagmaCube;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;

/**
 * 活火山群系生态刷怪控制（仅作用于 {@link WegenerChunkGenerator} 维度的自然与区块刷新）：
 * <ul>
 *   <li><b>岩浆怪</b>：仅在 {@code wegener:active_volcano} 地表及火山口周边限流生成，不灌满深地下洞穴；</li>
 *   <li><b>烈焰人</b>：仅在约 18% 的喷发熔岩河活火山核心/熔岩河岸晴朗无雨时稀有生成，旁路熔岩强光拒刷，保留原版烈焰棒掉落；</li>
 *   <li>完全不影响下界、刷怪笼、刷怪蛋与命令生成。</li>
 * </ul>
 */
public final class WegenerVolcanoMobEvents {
    private WegenerVolcanoMobEvents() {}

    public static final ResourceKey<Biome> K_ACTIVE_VOLCANO = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "active_volcano"));

    private static final int BLAZE_LOCAL_CAP = 3;
    private static final int MAGMA_LOCAL_CAP = 6;
    private static final double LOCAL_CAP_DIAMETER = 96.0;
    private static final double LOCAL_CAP_HEIGHT = 64.0;

    public static void onSpawnPlacementCheck(MobSpawnEvent.SpawnPlacementCheck event) {
        EntityType<?> type = event.getEntityType();
        if (type != EntityType.BLAZE && type != EntityType.MAGMA_CUBE) return;

        ServerLevelAccessor levelAcc = event.getLevel();
        ServerLevel sl = wegenerNaturalLevel(levelAcc, event.getSpawnType());
        if (sl == null) return;

        BlockPos pos = event.getPos();
        if (type == EntityType.BLAZE) {
            if (!com.wegener.WegenerConfig.enableVolcanoBlazeSpawns()
                    || !event.getDefaultResult()
                    || !isValidVolcanoBlazeSpot(sl, levelAcc, pos)
                    || event.getRandom().nextFloat() >= 0.25f
                    || exceedsLocalCap(levelAcc, pos, Blaze.class, BLAZE_LOCAL_CAP)) {
                event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
            }
            return;
        }

        if (!event.getDefaultResult()
                || !isValidVolcanoSurface(sl, levelAcc, pos, 64, 10)
                || event.getRandom().nextFloat() >= 0.35f
                || exceedsLocalCap(levelAcc, pos, MagmaCube.class, MAGMA_LOCAL_CAP)) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
        }
    }

    public static void onPositionCheck(MobSpawnEvent.PositionCheck event) {
        if (!(event.getEntity() instanceof Blaze blaze)) return;
        ServerLevelAccessor levelAcc = event.getLevel();
        ServerLevel sl = wegenerNaturalLevel(levelAcc, event.getSpawnType());
        if (sl == null) return;

        BlockPos pos = blaze.blockPosition();
        if (!com.wegener.WegenerConfig.enableVolcanoBlazeSpawns() || !isValidVolcanoBlazeSpot(sl, levelAcc, pos)) {
            event.setResult(MobSpawnEvent.PositionCheck.Result.FAIL);
            return;
        }
        event.setResult(blaze.checkSpawnObstruction(levelAcc)
            ? MobSpawnEvent.PositionCheck.Result.SUCCEED
            : MobSpawnEvent.PositionCheck.Result.FAIL);
    }

    private static ServerLevel wegenerNaturalLevel(ServerLevelAccessor levelAcc, MobSpawnType spawnType) {
        if (spawnType != MobSpawnType.NATURAL && spawnType != MobSpawnType.CHUNK_GENERATION) return null;
        ServerLevel sl = levelAcc.getLevel();
        return sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator ? sl : null;
    }

    private static boolean isValidVolcanoSurface(ServerLevel sl, ServerLevelAccessor levelAcc, BlockPos pos,
                                                 int minY, int maxDepthBelowSurface) {
        if (sl.getDifficulty() == Difficulty.PEACEFUL || pos.getY() < minY) return false;
        if (!levelAcc.getBiome(pos).is(K_ACTIVE_VOLCANO)) return false;
        long seed = sl.getSeed();
        if (MacroTerrain.isBoundTo(seed)) {
            int surfY = (int) Math.floor(MacroErosion.finalHeight(pos.getX() + 0.5, pos.getZ() + 0.5));
            if (pos.getY() < surfY - maxDepthBelowSurface) return false;
        }
        return true;
    }

    private static boolean isValidVolcanoBlazeSpot(ServerLevel sl, ServerLevelAccessor levelAcc, BlockPos pos) {
        if (!isValidVolcanoSurface(sl, levelAcc, pos, 66, 6)) return false;
        long seed = sl.getSeed();
        if (!MacroTerrain.isBoundTo(seed)) return false;
        if (!VolcanicLavaFlows.isEruptingVolcanoCore(seed, pos.getX() + 0.5, pos.getZ() + 0.5)) return false;
        if (sl.isRaining()) {
            if (levelAcc instanceof ServerLevel liveLevel) {
                if (liveLevel.isRainingAt(pos) || liveLevel.isRainingAt(pos.above())) return false;
            } else {
                Holder<Biome> biome = levelAcc.getBiome(pos);
                if (biome.value().getPrecipitationAt(pos) == Biome.Precipitation.RAIN
                        && levelAcc.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) <= pos.getY() + 1) {
                    return false;
                }
            }
        }
        return true;
    }

    private static <T extends net.minecraft.world.entity.Mob> boolean exceedsLocalCap(
            ServerLevelAccessor levelAcc, BlockPos pos, Class<T> mobClass, int cap) {
        // 仅在实况 ServerLevel 统计周围实体，避免在 WorldGenRegion 区块生成期触发死锁
        if (!(levelAcc instanceof ServerLevel liveLevel)) return false;
        AABB box = AABB.ofSize(Vec3.atCenterOf(pos), LOCAL_CAP_DIAMETER, LOCAL_CAP_HEIGHT, LOCAL_CAP_DIAMETER);
        return liveLevel.getEntitiesOfClass(mobClass, box).size() >= cap;
    }
}
