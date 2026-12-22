package com.wegener;

import com.mojang.logging.LogUtils;
import com.wegener.block.WegenerBlocks;
import com.wegener.debug.WegenerMapCommand;
import com.wegener.worldgen.WegenerClientEvents;
import com.wegener.worldgen.WegenerClimateSync;
import com.wegener.worldgen.WegenerStructureRules;
import com.wegener.worldgen.WegenerTreeEvents;
import com.wegener.worldgen.WegenerWorldGen;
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
 * 魏格纳（Wegener）模组入口。
 *
 * <p>现直接覆写原版默认主世界预设 {@code minecraft:normal} 为魏格纳生成器 {@code wegener:wegener_noise}
 * （同时保留 {@code wegener:wegener} 预设 ID 以兼容存量服务端配置）；地形链
 * （板块 → 地壳 → 宏观地形 → 边界地貌 → 水系 → 侵蚀 → 落块）按 ROADMAP W1–W5 全链接入。</p>
 */
@Mod(Wegener.MODID)
public final class Wegener {

    public static final String MODID = "wegener";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Wegener(IEventBus modEventBus, ModContainer modContainer) {
        WegenerConfig.Specs.register(modContainer);
        WegenerBlocks.BLOCKS.register(modEventBus);
        WegenerBlocks.ITEMS.register(modEventBus);
        WegenerBlocks.CREATIVE_MODE_TABS.register(modEventBus);
        modEventBus.addListener(WegenerBlocks::onBuildCreativeTab);
        modEventBus.addListener(WegenerClimateSync::onRegisterPayloads);
        WegenerWorldGen.CHUNK_GENERATORS.register(modEventBus);
        WegenerWorldGen.DENSITY_FUNCTION_TYPES.register(modEventBus);
        WegenerWorldGen.BIOME_SOURCES.register(modEventBus);
        WegenerWorldGen.PLACEMENT_MODIFIER_TYPES.register(modEventBus);
        WegenerWorldGen.FEATURES.register(modEventBus);
        WegenerWorldGen.TRIGGER_TYPES.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(WegenerMapCommand::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerSpawn::onCreateSpawn);   // 0080t 出生点落在魏格纳陆地上
        NeoForge.EVENT_BUS.addListener(WegenerClimateSync::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(WegenerClimateSync::onPlayerChangedDimension);
        NeoForge.EVENT_BUS.addListener(WegenerClimateSync::onPlayerRespawn);
        NeoForge.EVENT_BUS.addListener(WegenerTreeEvents::onBlockGrowFeature);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerBonemealEvents::onBonemeal);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerVolcanoMobEvents::onSpawnPlacementCheck);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerVolcanoMobEvents::onPositionCheck);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerAquaticMobEvents::onSpawnPlacementCheck);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerPeatEvents::onLevelTick);
        NeoForge.EVENT_BUS.addListener(com.wegener.advancement.WegenerAdvancementEvents::onPlayerTick);
        if (net.neoforged.fml.ModList.get().isLoaded("distanthorizons")) {
            com.wegener.compat.dh.WegenerDhCompat.register();
        }
        if (FMLEnvironment.dist == Dist.CLIENT) {
            WegenerClientEvents.register(modEventBus, modContainer);
        }
        NeoForge.EVENT_BUS.addListener((ServerAboutToStartEvent event) ->
            WegenerClimateSync.setLocalServerRunning(true)
        );
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            try {
                WegenerClimateSync.setServerActive(false);
                WegenerStructureRules.onServerStopped();
                com.wegener.worldgen.WegenerFeatureFilters.clearCache();
                com.wegener.worldgen.WegenerBiomeSource.clearState();
                com.wegener.worldgen.DeepCavernsPlanner.clearState();
                com.wegener.worldgen.CoastalCarverPlanner.clearState();
                com.wegener.worldgen.FrozenOceanPlanner.clearState();
                com.wegener.worldgen.BlueIcePlanner.clearState();
                com.wegener.worldgen.WegenerBiomeLandforms.clearState();
                com.wegener.worldgen.VolcanicLavaFlows.clearState();
                com.wegener.erosion.MacroErosion.clearState();
                com.wegener.hydro.MacroHydro.clearState();
                com.wegener.climate.MacroClimate.clearState();
                com.wegener.terrain.Relief.clearState();
                com.wegener.terrain.Geology.clearState();
                com.wegener.terrain.Geothermal.clearState();
                com.wegener.terrain.macro.MacroTerrain.clearState();
            } finally {
                WegenerClimateSync.setLocalServerRunning(false);
            }
        });
        LOGGER.info("Wegener (魏格纳) entry loaded — W0-W5 chain (macro terrain → climate → hydro → erosion).");
    }
}
