package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.WegenerConfig;
import com.wegener.client.WegenerOverworldEffects;
import com.wegener.client.WegenerSeasonClient;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.season.WegenerSeasonState;
import com.wegener.terrain.GeologyGrid64;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;
import net.neoforged.neoforge.client.event.RegisterDimensionSpecialEffectsEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** 仅客户端加载的事件与渲染叠加绑定，避免在独立专用服务端触碰客户端类。 */
public final class WegenerClientEvents {
    private static int geothermalSteamTick = 0;
    private static final BlockPos.MutableBlockPos STEAM_POS = new BlockPos.MutableBlockPos();
    private static final double[] STEAM_RG_SCRATCH = new double[GeologyGrid64.GEO17_LEN];

    private WegenerClientEvents() {}

    public static void register(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        modEventBus.addListener((RegisterDimensionSpecialEffectsEvent event) ->
            event.register(
                ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "overworld_tall"),
                new WegenerOverworldEffects()
            )
        );
        WegenerSeasonClient.register(modEventBus);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            WegenerSeasonClient.resetClientVisuals();
            WegenerClimateSync.onClientLogout(Minecraft.getInstance().getSingleplayerServer() == null);
        });
        NeoForge.EVENT_BUS.addListener(WegenerClientEvents::onClientTickPost);
        NeoForge.EVENT_BUS.addListener((CustomizeGuiOverlayEvent.DebugText event) -> {
            if (!WegenerConfig.showF3GeologyOverlay() || !WegenerClimateSync.isClientClimateReady()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return;
            double px = mc.player.getX();
            double py = mc.player.getY();
            double pz = mc.player.getZ();
            double[] tg = MacroTerrain.geology(px, pz);
            String tecKey = SurveyTextFormatter.tectonicLangKey((int) Math.round(tg[8]));
            if (WegenerSeasonState.isClientActive()) {
                double northFrac = WegenerSeasonState.clientNorthYearFrac();
                int dpy = WegenerSeasonState.clientDaysPerYear();
                double[] inst = new double[6];
                MacroClimate.instantClimateAt(px, pz, py, northFrac, inst);
                boolean north = MacroClimate.isNorthernHemisphere(pz);
                double localFrac = WegenerSeasonMath.localYearFrac(northFrac, north);
                int termIdx = WegenerSeasonMath.solarTermIndex(localFrac);
                int localDay = (int) Math.floor(localFrac * dpy) + 1;
                String hemKey = Math.abs(inst[5]) < 0.25 ? "wegener.hemisphere.equator"
                    : (north ? "wegener.hemisphere.north" : "wegener.hemisphere.south");
                event.getLeft().add(I18n.get(
                    "wegener.f3.line.seasonal",
                    I18n.get(hemKey),
                    I18n.get("wegener.term." + WegenerSeasonMath.TERM_IDS[termIdx]),
                    String.valueOf(localDay),
                    String.valueOf(dpy),
                    SurveyTextFormatter.formatTempC(inst[0]),
                    String.valueOf(SurveyTextFormatter.formatPrecipPercent(inst[1])),
                    I18n.get(tecKey)
                ));
            } else {
                double temp = MacroClimate.localTemperature(px, pz, py);
                double precip = MacroClimate.localPrecipitation(px, pz, py);
                event.getLeft().add(I18n.get(
                    "wegener.f3.line",
                    SurveyTextFormatter.formatTempC(temp),
                    String.valueOf(SurveyTextFormatter.formatPrecipPercent(precip)),
                    I18n.get(tecKey)
                ));
            }
        });
    }

    private static void onClientTickPost(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused() || mc.level == null || mc.player == null || !WegenerClimateSync.isClientClimateReady()) return;
        if (!Level.OVERWORLD.equals(mc.level.dimension())) return;
        if ((++geothermalSteamTick & 3) != 0) return;

        double px = mc.player.getX();
        double pz = mc.player.getZ();
        BlockPos playerPos = mc.player.blockPosition();
        boolean inGeothermal = mc.level.getBiome(playerPos).is(WegenerBiomes.GEOTHERMAL_CALDERA)
            || hasClientGeothermalPotential(px, pz);
        if (!inGeothermal) return;

        int baseX = playerPos.getX();
        int baseY = playerPos.getY();
        int baseZ = playerPos.getZ();
        RandomSource rng = mc.level.random;
        for (int i = 0; i < 6; i++) {
            int sx = baseX + rng.nextInt(29) - 14;
            int sz = baseZ + rng.nextInt(29) - 14;
            STEAM_POS.set(sx, baseY, sz);
            if (!mc.level.isLoaded(STEAM_POS)) continue;
            int sy = mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, sx, sz) - 1;
            if (Math.abs(sy - baseY) > 10 || sy <= mc.level.getMinBuildHeight() + 4) continue;
            BlockState surfSt = mc.level.getBlockState(STEAM_POS.set(sx, sy, sz));
            if (!surfSt.is(Blocks.WATER)) continue;
            if (!mc.level.getBlockState(STEAM_POS.set(sx, sy + 1, sz)).isAir()) continue;
            BlockState bedSt = null;
            for (int d = 1; d <= 4; d++) {
                BlockState below = mc.level.getBlockState(STEAM_POS.set(sx, sy - d, sz));
                if (!below.is(Blocks.WATER)) {
                    bedSt = below;
                    break;
                }
            }
            if (bedSt == null || !isGeothermalPoolBed(bedSt)) continue;
            if (rng.nextFloat() >= 0.45F) continue;
            double x = sx + 0.15 + rng.nextDouble() * 0.70;
            double z = sz + 0.15 + rng.nextDouble() * 0.70;
            float bubbleChance = bedSt.is(Blocks.MAGMA_BLOCK) ? 0.35F : 0.18F;
            if (rng.nextFloat() < bubbleChance) {
                mc.level.addParticle(ParticleTypes.BUBBLE_POP, x, sy + 0.98, z, 0.0, 0.035, 0.0);
            } else {
                double vx = (rng.nextDouble() - 0.5) * 0.008;
                double vz = (rng.nextDouble() - 0.5) * 0.008;
                mc.level.addParticle(
                    ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    x, sy + 1.05, z,
                    vx, 0.025 + rng.nextDouble() * 0.010, vz
                );
            }
        }
    }

    /** 纯客户端安全地热潜势判定（仅依赖已同步的 MacroTerrain + MacroClimate/GeologyGrid64，零 MacroHydro 调用，专服联机安全）。 */
    private static boolean hasClientGeothermalPotential(double x, double z) {
        if (MacroTerrain.calderaAt(x, z) != null) return true;
        double[] rg = Relief.geologyInto(x, z, STEAM_RG_SCRATCH);
        if (rg[GeologyGrid64.IDX_CRUST] >= 0.50
                && (rg[GeologyGrid64.IDX_RIFT] >= 6.0
                    || (rg[GeologyGrid64.IDX_RIFT] >= 2.0 && rg[GeologyGrid64.IDX_CARBONATE] >= 0.22))) {
            return true;
        }
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo.length > 7 && (vo[7] == 0 || vo[7] == 1 || vo[7] == 3) && vo[5] < 0.5 && vo[4] <= 1.0) {
                double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
                if (q >= 0.30 && q <= 1.30) return true;
            }
        }
        return false;
    }

    private static boolean isGeothermalPoolBed(BlockState st) {
        return st.is(Blocks.CALCITE)
            || st.is(Blocks.TUFF)
            || st.is(Blocks.MAGMA_BLOCK)
            || st.is(Blocks.LIGHT_GRAY_TERRACOTTA);
    }
}
