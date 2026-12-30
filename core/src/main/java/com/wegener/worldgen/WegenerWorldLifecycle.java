package com.wegener.worldgen;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.BiomeMicroLandforms;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;

/**
 * 魏格纳世界生命周期缓存统一清理入口（零 Minecraft/NeoForge 类依赖，供停服、远端登出与离线单测同源调用）：
 * 彻底消除 {@link com.wegener.Wegener} 停服清理与 {@link WegenerClimateState#onClientLogout} 远端断线清理之间的漂移与缓存泄漏。
 */
public final class WegenerWorldLifecycle {
    private WegenerWorldLifecycle() {}

    private static volatile Runnable runtimeCacheHook;

    /** 由模组主入口在加载时注册需要访问 Minecraft 类的缓存清理回调（如结构规则、特征过滤缓存）。 */
    public static void setRuntimeCacheHook(Runnable hook) {
        runtimeCacheHook = hook;
    }

    /** 统一清空全部 15+ 子系统缓存（含运行时 MC 钩子与全部纯 Java 地形/气候/水文/侵蚀/洞穴/海岸/海冰/熔岩/群系定位缓存）。 */
    public static void clearAllCaches() {
        Runnable hook = runtimeCacheHook;
        if (hook != null) {
            hook.run();
        }
        clearPureCaches();
    }

    /** 仅清空全部纯 Java 子系统缓存（离线单测及无 MC 类路径环境可直接调用）。 */
    public static void clearPureCaches() {
        ChunkAnalyticsCache.clearState();
        WegenerBiomeLocator.clearState();
        DeepCavernsPlanner.clearState();
        CoastalCarverPlanner.clearState();
        FrozenOceanPlanner.clearState();
        BlueIcePlanner.clearState();
        BiomeMicroLandforms.clearState();
        VolcanicLavaFlows.clearState();
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        Relief.clearState();
        Geology.clearState();
        Geothermal.clearState();
        MacroTerrain.clearState();
    }
}
