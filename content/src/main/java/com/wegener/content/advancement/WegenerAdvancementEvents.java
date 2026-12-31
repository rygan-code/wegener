package com.wegener.content.advancement;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.content.WegenerContentMod;
import com.wegener.erosion.MacroErosion;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.FrozenOceanPlanner;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WegenerChunkGenerator;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 魏格纳探索成就低频检查（每 40 tick 对存活非旁观玩家检测板块地貌与特色群系）。
 * 统一经 {@link MacroErosion#detectVisibleLandforms} 与 {@link MacroErosion#detectMacroBackground} 单一事实源判定，
 * 消除成就系统与地质锤/勘探指令之间的峡湾/极峰门槛漂移与重复查询。
 */
public final class WegenerAdvancementEvents {
    private WegenerAdvancementEvents() {}

    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer sp) || sp.isSpectator() || !sp.isAlive()) return;
        if (sp.tickCount % 40 != 0) return;

        ServerLevel sl = sp.serverLevel();
        if (!(sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return;

        long seed = sl.getSeed();
        WegenerChunkGenerator.ensureAllBound(seed);

        WegenerTrigger trig = WegenerContentMod.GEOLOGY_EVENT_TRIGGER.get();
        trig.trigger(sp, "enter_wegener");

        double x = sp.getX();
        double y = sp.getY();
        double z = sp.getZ();
        int ix = (int) Math.floor(x);
        int iy = (int) Math.floor(y);
        int iz = (int) Math.floor(z);

        double hFinal = MacroErosion.finalHeight(x, z);
        double[] tg = MacroTerrain.geology(x, z);
        double[] g = Geology.at(x, z);
        ClimateZone zone = MacroClimate.classify(x, z, hFinal);

        boolean triggeredActiveVolcano = false;
        List<String> visibleLandforms = MacroErosion.detectVisibleLandforms(ix, iy, iz, hFinal, tg, g, zone);
        for (String lf : visibleLandforms) {
            switch (lf) {
                case "ultra_peak" -> {
                    if (y >= 400.0) trig.trigger(sp, "ultra_peak");
                }
                case "active_volcano_core" -> {
                    trig.trigger(sp, "active_volcano");
                    triggeredActiveVolcano = true;
                }
                case "extinct_volcano" -> trig.trigger(sp, "extinct_volcano");
                case "volcanic_island" -> trig.trigger(sp, "volcanic_island");
                case "caldera" -> trig.trigger(sp, "geothermal_caldera");
                case "salt_playa" -> trig.trigger(sp, "salt_playa");
                case "karst_tarn" -> trig.trigger(sp, "karst_tarn");
                case "coral_atoll" -> trig.trigger(sp, "coral_atoll");
                case "blue_hole" -> trig.trigger(sp, "blue_hole");
                case "glacial_cirque" -> trig.trigger(sp, "glacial_cirque");
                case "glacial_piedmont" -> trig.trigger(sp, "glacial_piedmont");
                case "piedmont_spring" -> trig.trigger(sp, "piedmont_spring");
                case "great_marsh" -> trig.trigger(sp, "great_marsh");
                case "fjord" -> trig.trigger(sp, "fjord_wall");
                case "hydrothermal_ridge" -> {
                    if (y < 42.0) trig.trigger(sp, "hydrothermal_ridge");
                }
                default -> {}
            }
        }
        if (!triggeredActiveVolcano && VolcanicLavaFlows.isEruptingVolcanoCore(seed, x, z)) {
            trig.trigger(sp, "active_volcano");
        }
        List<String> macroBg = MacroErosion.detectMacroBackground(tg);
        if (!macroBg.isEmpty()) {
            // 统一挂载宏观构造背景探针（LIP/洋台/增生楔/弧后盆地等），后续新增宏观构造探索成就可在此直接映射
            for (String bg : macroBg) {
                switch (bg) {
                    default -> {}
                }
            }
        }
        if (y >= 45.0 && y <= 96.0
                && FrozenOceanPlanner.sampleColumnIceForLod(seed, ix, iz, (int) Math.ceil(hFinal) - 1) != null) {
            trig.trigger(sp, "polar_sea_ice");
        }

        switch (zone) {
            case REDWOOD_FOREST -> trig.trigger(sp, "redwood_canopy");
            case TEMPERATE_STEPPE -> trig.trigger(sp, "temperate_steppe");
            case KELP_FOREST_OCEAN -> trig.trigger(sp, "kelp_forest_ocean");
            case ABYSSAL_TRENCH_OCEAN -> {
                if (y < -20.0) trig.trigger(sp, "abyssal_trench");
            }
            case GREAT_MARSH -> trig.trigger(sp, "great_marsh");
            case BOREAL_BOG -> trig.trigger(sp, "boreal_bog");
            case FOREST_TUNDRA -> trig.trigger(sp, "forest_tundra");
            case TUNDRA -> trig.trigger(sp, "tundra");
            case PERIGLACIAL_BARRENS -> trig.trigger(sp, "periglacial_barrens");
            default -> {}
        }

        sl.getBiome(sp.blockPosition()).unwrapKey().ifPresent(biomeKey -> {
            ResourceLocation biomeId = biomeKey.location();
            if ("wegener".equals(biomeId.getNamespace())) {
                trig.trigger(sp, "biome_" + biomeId.getPath());
            }
        });
    }
}
