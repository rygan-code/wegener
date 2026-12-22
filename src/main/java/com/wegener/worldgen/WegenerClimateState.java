package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;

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
            FrozenOceanPlanner.clearState();
            BlueIcePlanner.clearState();
            MacroErosion.clearState();
            MacroHydro.clearState();
            MacroClimate.clearState();
            Relief.clearState();
            Geology.clearState();
            Geothermal.clearState();
            MacroTerrain.clearState();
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
