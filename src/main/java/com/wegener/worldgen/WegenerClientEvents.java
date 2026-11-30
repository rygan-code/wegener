package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.WegenerConfig;
import com.wegener.client.GeologyHandbookScreen;
import com.wegener.client.GeologySurveyHud;
import com.wegener.climate.MacroClimate;
import com.wegener.item.GeologyHandbookItem;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** 仅客户端加载的事件与渲染叠加绑定，避免在独立专用服务端触碰客户端类。 */
public final class WegenerClientEvents {
    private WegenerClientEvents() {}

    public static void register(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        GeologyHandbookItem.setClientOpener(GeologyHandbookScreen::open);
        WegenerClimateSync.setClientSurveyHandler(GeologySurveyHud::pushSurvey);
        modEventBus.addListener((RegisterGuiLayersEvent event) ->
            event.registerAboveAll(
                ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "geology_survey_hud"),
                GeologySurveyHud::render
            )
        );
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            WegenerClimateSync.onClientLogout(Minecraft.getInstance().getSingleplayerServer() == null);
            GeologySurveyHud.clear();
        });
        NeoForge.EVENT_BUS.addListener((CustomizeGuiOverlayEvent.DebugText event) -> {
            if (!WegenerConfig.showF3GeologyOverlay() || !WegenerClimateSync.isClientClimateReady()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return;
            double px = mc.player.getX();
            double pz = mc.player.getZ();
            double temp = MacroClimate.temperatureAtHeight(px, pz, mc.player.getY());
            double precip = MacroClimate.precipitation(px, pz);
            double[] tg = MacroTerrain.geology(px, pz);
            String tecKey = switch ((int) Math.round(tg[8])) {
                case 0 -> "wegener.tectonic.collision";
                case 1 -> "wegener.tectonic.subduction";
                case 2 -> "wegener.tectonic.ridge";
                case 3 -> "wegener.tectonic.transform";
                case 4 -> "wegener.tectonic.remnant_orogen";
                case 5 -> "wegener.tectonic.rift";
                case 6 -> "wegener.tectonic.passive_margin";
                case 7 -> "wegener.tectonic.island_arc";
                default -> "wegener.tectonic.intraplate";
            };
            event.getLeft().add(I18n.get(
                "wegener.f3.line",
                String.format(java.util.Locale.ROOT, "%.1f", temp),
                String.format(java.util.Locale.ROOT, "%d", Math.round(precip * 100.0)),
                I18n.get(tecKey)
            ));
        });
        ModList modList = ModList.get();
        boolean externalModNameTooltip = modList.isLoaded("jei")
            || modList.isLoaded("emi")
            || modList.isLoaded("roughlyenoughitems")
            || modList.isLoaded("modnametooltip");
        if (!externalModNameTooltip) {
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (ItemTooltipEvent event) -> {
                ItemStack stack = event.getItemStack();
                if (stack.isEmpty()) return;
                ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
                if (!Wegener.MODID.equals(itemId.getNamespace())) return;
                Component modTag = Component.translatable("tooltip.wegener.mod_tag")
                    .withStyle(ChatFormatting.BLUE, ChatFormatting.ITALIC);
                var lines = event.getToolTip();
                String tagText = modTag.getString();
                if (!lines.isEmpty()) {
                    String last = lines.get(lines.size() - 1).getString();
                    if (last.equalsIgnoreCase(tagText) || last.equalsIgnoreCase("Wegener")) return;
                }
                lines.add(modTag);
            });
        }
    }
}
