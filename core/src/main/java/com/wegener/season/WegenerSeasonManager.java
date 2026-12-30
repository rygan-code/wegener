package com.wegener.season;

import com.wegener.Wegener;
import com.wegener.WegenerConfig;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateSync;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * 魏格纳四季系统运行期总控（纯服务端驱动 + 可选通道客户端同步 + 第三方季节模组自动让行）。
 */
public final class WegenerSeasonManager {
    private WegenerSeasonManager() {}

    private static volatile boolean thirdPartySeasonModLogged = false;
    private static int syncTickCounter = 0;
    private static int lastBroadcastHalfTerm = -1;
    private static int lastChunkSyncTerm = -1;

    /** 检测是否安装冲突的第三方季节模组（如 Serene Seasons / Fabric Seasons）。 */
    public static boolean hasThirdPartySeasonMod() {
        ModList ml = ModList.get();
        return ml.isLoaded("sereneseasons") || ml.isLoaded("eclipticseasons") || ml.isLoaded("seasons");
    }

    /** 判定当前服务端是否应启用魏格纳内置四季系统。 */
    public static boolean shouldSeasonsBeEnabled() {
        if (!WegenerConfig.enableSeasons()) return false;
        if (WegenerConfig.autoYieldToSeasonMods() && hasThirdPartySeasonMod()) {
            if (!thirdPartySeasonModLogged) {
                thirdPartySeasonModLogged = true;
                Wegener.LOGGER.info("[Wegener] Detected third-party season mod; auto-yielding built-in seasons (override via autoYieldToSeasonMods=false).");
            }
            return false;
        }
        return true;
    }

    /** 主世界每 tick 推进季节历法并按节拍增量同步模组客户端。 */
    public static void onLevelTickPost(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel sl)) return;
        if (sl.dimension() != net.minecraft.world.level.Level.OVERWORLD) return;
        if (!(sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) {
            if (WegenerSeasonState.isServerActive()) {
                WegenerSeasonState.clearServer();
            }
            return;
        }

        boolean enabled = shouldSeasonsBeEnabled();
        int daysPerYear = WegenerConfig.daysPerYear();
        if (!enabled) {
            if (WegenerSeasonState.isServerActive()) {
                WegenerSeasonState.clearServer();
                WegenerClimateSync.broadcastSeasonToAll(sl, false, daysPerYear, 0.0, 0L, true);
            }
            return;
        }

        WegenerChunkGenerator.ensureAllBound(sl.getSeed());
        WegenerSeasonData data = WegenerSeasonData.getOrCreate(sl);
        data.ensureInitialized(sl, daysPerYear);
        data.advanceFromDayTime(sl.getDayTime());

        double northFrac = data.northYearFrac(daysPerYear);
        long absDay = data.absoluteDay();
        boolean justActivated = !WegenerSeasonState.isServerActive();
        WegenerSeasonState.setServerState(true, daysPerYear, northFrac, absDay);

        int halfStep = WegenerSeasonMath.halfSolarTermStep(northFrac);
        int termIdx = WegenerSeasonMath.solarTermIndex(northFrac);
        boolean stepChanged = halfStep != lastBroadcastHalfTerm;
        if (justActivated || termIdx != lastChunkSyncTerm) {
            lastChunkSyncTerm = termIdx;
            WegenerSeasonChunkSync.enqueueLoadedChunksNearPlayers(sl);
        }
        WegenerSeasonChunkSync.tickBudget(sl);
        if (justActivated || stepChanged || (++syncTickCounter >= 200)) {
            syncTickCounter = 0;
            lastBroadcastHalfTerm = halfStep;
            WegenerClimateSync.broadcastSeasonToAll(sl, true, daysPerYear, northFrac, absDay, stepChanged || justActivated);
        }
    }

    /** 玩家登录、切维或重生时同步当前四季状态。 */
    public static void syncPlayer(ServerPlayer sp) {
        ServerLevel sl = sp.serverLevel();
        if (!(sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) {
            WegenerClimateSync.sendSeasonToPlayer(sp, false, WegenerConfig.daysPerYear(), 0.0, 0L, false);
            return;
        }
        boolean enabled = shouldSeasonsBeEnabled();
        int daysPerYear = WegenerConfig.daysPerYear();
        if (!enabled) {
            WegenerClimateSync.sendSeasonToPlayer(sp, false, daysPerYear, 0.0, 0L, false);
            return;
        }
        WegenerChunkGenerator.ensureAllBound(sl.getSeed());
        WegenerSeasonData data = WegenerSeasonData.getOrCreate(sl);
        data.ensureInitialized(sl, daysPerYear);
        double northFrac = data.northYearFrac(daysPerYear);
        long absDay = data.absoluteDay();
        WegenerSeasonState.setServerState(true, daysPerYear, northFrac, absDay);
        WegenerClimateSync.sendSeasonToPlayer(sp, true, daysPerYear, northFrac, absDay, true);
    }

    /** 供 {@code /wegener season set} 按本地半球目标节气立即切换季节并强制刷新客户端色彩。 */
    public static boolean setLocalSolarTerm(ServerLevel overworld, int zPos, int localTermIndex) {
        if (!(overworld.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return false;
        if (!shouldSeasonsBeEnabled()) return false;
        WegenerChunkGenerator.ensureAllBound(overworld.getSeed());
        int daysPerYear = WegenerConfig.daysPerYear();
        WegenerSeasonData data = WegenerSeasonData.getOrCreate(overworld);
        data.ensureInitialized(overworld, daysPerYear);
        boolean north = MacroClimate.isNorthernHemisphere(zPos);
        int northTerm = north ? Math.floorMod(localTermIndex, 24) : Math.floorMod(localTermIndex + 12, 24);
        double targetNorthFrac = (northTerm + 0.1) / 24.0;
        data.setNorthYearFrac(targetNorthFrac, daysPerYear);
        double northFrac = data.northYearFrac(daysPerYear);
        long absDay = data.absoluteDay();
        WegenerSeasonState.setServerState(true, daysPerYear, northFrac, absDay);
        lastBroadcastHalfTerm = WegenerSeasonMath.halfSolarTermStep(northFrac);
        lastChunkSyncTerm = WegenerSeasonMath.solarTermIndex(northFrac);
        WegenerSeasonChunkSync.enqueueLoadedChunksNearPlayers(overworld);
        WegenerClimateSync.broadcastSeasonToAll(overworld, true, daysPerYear, northFrac, absDay, true);
        return true;
    }

    /** 供 {@code /wegener season set <day>} 按当地年内第几天（1..daysPerYear）设置季节。 */
    public static boolean setLocalDayOfYear(ServerLevel overworld, int zPos, int localDayOneBased) {
        if (!(overworld.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return false;
        if (!shouldSeasonsBeEnabled()) return false;
        WegenerChunkGenerator.ensureAllBound(overworld.getSeed());
        int daysPerYear = WegenerConfig.daysPerYear();
        WegenerSeasonData data = WegenerSeasonData.getOrCreate(overworld);
        data.ensureInitialized(overworld, daysPerYear);
        boolean north = MacroClimate.isNorthernHemisphere(zPos);
        int day0 = Math.floorMod(localDayOneBased - 1, daysPerYear);
        double localFrac = (day0 + 0.05) / (double) daysPerYear;
        double targetNorthFrac = north ? localFrac : WegenerSeasonMath.wrap01(localFrac + 0.5);
        data.setNorthYearFrac(targetNorthFrac, daysPerYear);
        double northFrac = data.northYearFrac(daysPerYear);
        long absDay = data.absoluteDay();
        WegenerSeasonState.setServerState(true, daysPerYear, northFrac, absDay);
        lastBroadcastHalfTerm = WegenerSeasonMath.halfSolarTermStep(northFrac);
        lastChunkSyncTerm = WegenerSeasonMath.solarTermIndex(northFrac);
        WegenerSeasonChunkSync.enqueueLoadedChunksNearPlayers(overworld);
        WegenerClimateSync.broadcastSeasonToAll(overworld, true, daysPerYear, northFrac, absDay, true);
        return true;
    }

    public static void clearRuntimeState() {
        WegenerSeasonState.clearServer();
        lastBroadcastHalfTerm = -1;
        lastChunkSyncTerm = -1;
        syncTickCounter = 0;
    }
}
