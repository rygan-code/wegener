package com.wegener.compat.dh;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiLevelType;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelLoadEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.wegener.Wegener;
import com.wegener.worldgen.WegenerChunkGenerator;
import net.minecraft.server.level.ServerLevel;

/**
 * 魏格纳原生 Distant Horizons 兼容入口（仅在检测到 {@code distanthorizons} 模组加载时初始化）：
 * 向 DH 注册魏格纳专属 {@link WegenerDhWorldGenerator}（优先级 100，高于 DH Turbo 默认 10），
 * 直接输出含真实水位、极地海冰、熔岩外流、岩性表层与无假结构的 LOD 数据源。
 */
public final class WegenerDhCompat {
    private WegenerDhCompat() {}

    private static volatile boolean registered = false;

    public static void register() {
        if (registered) return;
        registered = true;
        try {
            DhApi.events.bind(DhApiLevelLoadEvent.class, new DhApiLevelLoadEvent() {
                @Override
                public void onLevelLoad(DhApiEventParam<EventParam> event) {
                    IDhApiLevelWrapper wrapper = event.value.levelWrapper;
                    if (wrapper == null || wrapper.getLevelType() != EDhApiLevelType.SERVER_LEVEL) return;
                    Object mcObj = wrapper.getWrappedMcObject();
                    if (!(mcObj instanceof ServerLevel serverLevel)) return;
                    if (!(serverLevel.getChunkSource().getGenerator() instanceof WegenerChunkGenerator wg)) return;

                    long seed = serverLevel.getSeed();
                    WegenerChunkGenerator.ensureAllBound(seed);
                    DhTurboBridge.onWegenerDimensionLoaded(wrapper, serverLevel);
                    var gen = new WegenerDhWorldGenerator(wrapper, serverLevel, wg);
                    var res = DhApi.worldGenOverrides.registerWorldGeneratorOverride(wrapper, gen);
                    if (res.success) {
                        Wegener.LOGGER.info("Registered Wegener native Distant Horizons LOD generator for {} (priority 100).",
                            wrapper.getDimensionName());
                    } else {
                        Wegener.LOGGER.warn("Failed to register Wegener DH LOD generator for {}: {}",
                            wrapper.getDimensionName(), res.message);
                    }
                }
            });
            Wegener.LOGGER.info("Wegener Distant Horizons compatibility hook bound.");
        } catch (Throwable t) {
            Wegener.LOGGER.warn("Failed to bind Distant Horizons compatibility hook: {}", t.toString());
        }
    }
}
