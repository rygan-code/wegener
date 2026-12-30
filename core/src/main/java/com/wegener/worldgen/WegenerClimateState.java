package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;

/**
 * 气候/地形同步状态的纯 Java 生命周期容器（零 Minecraft/NeoForge 类依赖，可供离线单测直接验证）。
 */
public final class WegenerClimateState {
    private WegenerClimateState() {}

    private static volatile boolean serverWegenerActive = false;
    private static volatile boolean clientWegenerActive = false;
    private static volatile boolean syncedByClientPacket = false;
    private static volatile boolean localServerRunning = false;
    private static final ThreadLocal<Integer> NON_WEGENER_DEPTH = new ThreadLocal<>();
    private static final ThreadLocal<Integer> WORLDGEN_SEASON_GUARD_DEPTH = new ThreadLocal<>();

    public static void enterStaticWorldGenSeasonGuard() {
        Integer d = WORLDGEN_SEASON_GUARD_DEPTH.get();
        WORLDGEN_SEASON_GUARD_DEPTH.set(d == null ? 1 : d + 1);
    }

    public static void exitStaticWorldGenSeasonGuard() {
        Integer d = WORLDGEN_SEASON_GUARD_DEPTH.get();
        if (d == null || d <= 1) {
            WORLDGEN_SEASON_GUARD_DEPTH.remove();
        } else {
            WORLDGEN_SEASON_GUARD_DEPTH.set(d - 1);
        }
    }

    public static boolean isStaticWorldGenSeasonGuard() {
        Integer d = WORLDGEN_SEASON_GUARD_DEPTH.get();
        return d != null && d > 0;
    }

    public static void enterNonWegenerBiomeCall() {
        Integer d = NON_WEGENER_DEPTH.get();
        NON_WEGENER_DEPTH.set(d == null ? 1 : d + 1);
    }

    public static void exitNonWegenerBiomeCall() {
        Integer d = NON_WEGENER_DEPTH.get();
        if (d == null || d <= 1) {
            NON_WEGENER_DEPTH.remove();
        } else {
            NON_WEGENER_DEPTH.set(d - 1);
        }
    }

    public static boolean isNonWegenerBiomeCall() {
        Integer d = NON_WEGENER_DEPTH.get();
        return d != null && d > 0;
    }

    public static void setLocalServerRunning(boolean running) {
        localServerRunning = running;
    }

    public static void setServerActive(boolean active) {
        serverWegenerActive = active;
        if (!active) {
            clientWegenerActive = false;
            syncedByClientPacket = false;
        }
    }

    public static void setClientSynced(boolean active) {
        syncedByClientPacket = true;
        clientWegenerActive = active;
    }

    public static void onClientLogout(boolean remoteOnly) {
        clientWegenerActive = false;
        syncedByClientPacket = false;
        if (remoteOnly && !localServerRunning) {
            WegenerWorldLifecycle.clearAllCaches();
        }
    }

    public static boolean isClientReady() {
        return syncedByClientPacket && clientWegenerActive && MacroClimate.isBound();
    }

    public static boolean isWegenerClimateActiveForBiomeQuery(boolean isClientDist, boolean isRenderThread) {
        return isWegenerClimateActiveForBiomeQuery(isClientDist, isRenderThread, !isRenderThread);
    }

    public static boolean isWegenerClimateActiveForBiomeQuery(boolean isClientDist, boolean isRenderThread, boolean isServerThread) {
        if (isNonWegenerBiomeCall() || !MacroClimate.isBound()) return false;
        if (isClientDist) {
            if (isRenderThread || !localServerRunning || !isServerThread) {
                return syncedByClientPacket
                    ? clientWegenerActive
                    : (!isRenderThread && localServerRunning && serverWegenerActive);
            }
            return serverWegenerActive;
        }
        return serverWegenerActive;
    }
}
