package com.wegener.advancement;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.FrozenOceanPlanner;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerWorldGen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 魏格纳探索成就低频检查（每 40 tick 对存活非旁观玩家检测板块地貌与特色群系）。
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

        WegenerTrigger trig = WegenerWorldGen.GEOLOGY_EVENT_TRIGGER.get();
        trig.trigger(sp, "enter_wegener");

        double x = sp.getX();
        double y = sp.getY();
        double z = sp.getZ();

        if (y >= 400.0 && MacroErosion.finalHeight(x, z) >= 390.0) {
            trig.trigger(sp, "ultra_peak");
        }
        if (VolcanicLavaFlows.isEruptingVolcanoCore(seed, x, z) || MacroTerrain.inActiveVolcanoCore(x, z)) {
            trig.trigger(sp, "active_volcano");
        }
        if (MacroTerrain.calderaAt(x, z) != null) {
            trig.trigger(sp, "geothermal_caldera");
        }
        if (MacroErosion.saltPlayaInfo(x, z) != null) {
            trig.trigger(sp, "salt_playa");
        }
        if (MacroErosion.hasKarstTarnWithin(x, z, 28.0)) {
            trig.trigger(sp, "karst_tarn");
        }
        if (MacroErosion.coralAtollInfo(x, z) != null) {
            trig.trigger(sp, "coral_atoll");
        }
        if (MacroErosion.blueHoleInfo(x, z) != null) {
            trig.trigger(sp, "blue_hole");
        }
        if (MacroErosion.glacialCirqueInfo(x, z) != null) {
            trig.trigger(sp, "glacial_cirque");
        }
        if (MacroErosion.glacialPiedmontInfo(x, z) != null) {
            trig.trigger(sp, "glacial_piedmont");
        }
        if (MacroErosion.piedmontSpringInfo(x, z) != null) {
            trig.trigger(sp, "piedmont_spring");
        }
        if (MacroErosion.greatMarshInfo(x, z) != null) {
            trig.trigger(sp, "great_marsh");
        }
        if (MacroHydro.fjordWeight(x, z) >= 0.45) {
            trig.trigger(sp, "fjord_wall");
        }

        double[] tg = MacroTerrain.geology(x, z);
        if (y < 42.0 && (int) Math.round(tg[8]) == 2 && tg[7] <= 180.0 && MacroErosion.finalHeight(x, z) < 38.0) {
            trig.trigger(sp, "hydrothermal_ridge");
        }
        if (y >= 45.0 && y <= 96.0
                && FrozenOceanPlanner.sampleColumnIceForLod(
                    seed, (int) Math.floor(x), (int) Math.floor(z),
                    (int) Math.ceil(MacroErosion.finalHeight(x, z)) - 1) != null) {
            trig.trigger(sp, "polar_sea_ice");
        }

        ClimateZone zone = MacroClimate.classify(x, z);
        switch (zone) {
            case REDWOOD_FOREST -> trig.trigger(sp, "redwood_canopy");
            case TEMPERATE_STEPPE -> trig.trigger(sp, "temperate_steppe");
            case KELP_FOREST_OCEAN -> trig.trigger(sp, "kelp_forest_ocean");
            case ABYSSAL_TRENCH_OCEAN -> {
                if (y < -20.0) trig.trigger(sp, "abyssal_trench");
            }
            case GREAT_MARSH -> trig.trigger(sp, "great_marsh");
            case BOREAL_BOG -> trig.trigger(sp, "boreal_bog");
            case EXTINCT_VOLCANO -> trig.trigger(sp, "extinct_volcano");
            case VOLCANIC_ISLAND -> trig.trigger(sp, "volcanic_island");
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
