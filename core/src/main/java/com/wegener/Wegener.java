package com.wegener;

import com.mojang.logging.LogUtils;
import com.wegener.debug.WegenerMapCommand;
import com.wegener.season.WegenerSeasonAttachments;
import com.wegener.season.WegenerSeasonChunkSync;
import com.wegener.season.WegenerSeasonCropEvents;
import com.wegener.season.WegenerSeasonManager;
import com.wegener.worldgen.WegenerClientEvents;
import com.wegener.worldgen.WegenerClimateSync;
import com.wegener.worldgen.WegenerFeatureFilters;
import com.wegener.worldgen.WegenerOreCompatLoader;
import com.wegener.worldgen.WegenerStructureRules;
import com.wegener.worldgen.WegenerTreeEvents;
import com.wegener.worldgen.WegenerWorldGen;
import com.wegener.worldgen.WegenerWorldLifecycle;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

/**
 * 魏格纳（Wegener）核心世界生成引擎入口（原版客户端友好：零自定义方块/物品/创造栏/进度触发器注册）。
 *
 * <p>现直接覆写原版默认主世界预设 {@code minecraft:normal} 为魏格纳生成器 {@code wegener:wegener_noise}
 * （同时保留 {@code wegener:wegener} 预设 ID 以兼容存量服务端配置）；地形链
 * （板块 → 地壳 → 宏观地形 → 边界地貌 → 水系 → 侵蚀 → 落块）按 ROADMAP W1–W5 全链接入。
 * 自定义方块、地质锤、地质手册 UI 与探索进度由独立扩展包 {@code wegener_content} 通过
 * {@link com.wegener.api.WegenerContentBridge} 挂载。</p>
 */
@Mod(Wegener.MODID)
public final class Wegener {

    public static final String MODID = "wegener";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Wegener(IEventBus modEventBus, ModContainer modContainer) {
        WegenerConfig.Specs.register(modContainer);
        modEventBus.addListener(WegenerClimateSync::onRegisterPayloads);
        WegenerWorldGen.CHUNK_GENERATORS.register(modEventBus);
        WegenerWorldGen.DENSITY_FUNCTION_TYPES.register(modEventBus);
        WegenerWorldGen.BIOME_SOURCES.register(modEventBus);
        WegenerWorldGen.PLACEMENT_MODIFIER_TYPES.register(modEventBus);
        WegenerWorldGen.FEATURES.register(modEventBus);
        WegenerSeasonAttachments.ATTACHMENT_TYPES.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(WegenerMapCommand::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.AddReloadListenerEvent event) ->
            event.addListener(new WegenerOreCompatLoader()));
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerSpawn::onCreateSpawn);   // 0080t 出生点落在魏格纳陆地上
        NeoForge.EVENT_BUS.addListener(WegenerClimateSync::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(WegenerClimateSync::onPlayerChangedDimension);
        NeoForge.EVENT_BUS.addListener(WegenerClimateSync::onPlayerRespawn);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonManager::onLevelTickPost);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonChunkSync::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonChunkSync::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST, WegenerSeasonCropEvents::onBonemealMark);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonCropEvents::onCropGrowPre);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGH, WegenerSeasonCropEvents::onSaplingGrow);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonCropEvents::onEntityPlacePlant);
        NeoForge.EVENT_BUS.addListener(WegenerTreeEvents::onBlockGrowFeature);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerBonemealEvents::onBonemeal);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerVolcanoMobEvents::onSpawnPlacementCheck);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerVolcanoMobEvents::onPositionCheck);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerAquaticMobEvents::onSpawnPlacementCheck);
        if (net.neoforged.fml.ModList.get().isLoaded("distanthorizons")) {
            com.wegener.compat.dh.WegenerDhCompat.register();
        }
        if (FMLEnvironment.dist == Dist.CLIENT) {
            WegenerClientEvents.register(modEventBus, modContainer);
        }
        WegenerWorldLifecycle.setRuntimeCacheHook(() -> {
            WegenerSeasonManager.clearRuntimeState();
            WegenerSeasonChunkSync.clearQueue();
            WegenerSeasonCropEvents.clearRuntimeState();
            WegenerStructureRules.onServerStopped();
            WegenerFeatureFilters.clearCache();
            WegenerOreCompatLoader.clearResolvedCache();
            com.wegener.worldgen.WegenerBiomeSource.clearState();
            com.wegener.worldgen.WegenerBiomeLandforms.clearState();
        });
        NeoForge.EVENT_BUS.addListener((ServerAboutToStartEvent event) ->
            WegenerClimateSync.setLocalServerRunning(true)
        );
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            try {
                WegenerClimateSync.setServerActive(false);
                WegenerWorldLifecycle.clearAllCaches();
            } finally {
                WegenerClimateSync.setLocalServerRunning(false);
            }
        });
        LOGGER.info("Wegener (魏格纳) entry loaded — W0-W5 chain (macro terrain → climate → hydro → erosion).");
    }
}
