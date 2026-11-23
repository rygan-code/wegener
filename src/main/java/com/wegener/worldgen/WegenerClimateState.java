package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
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
            MacroClimate.clearState();
            MacroTerrain.clearState();
        }
    }

    public static boolean isWegenerClimateActiveForBiomeQuery(boolean isClientDist, boolean isRenderThread) {
        if (!MacroClimate.isBound()) return false;
        if (isClientDist && syncedByClientPacket && isRenderThread) {
            return clientWegenerActive;
        }
        return serverWegenerActive || clientWegenerActive;
    }
}
