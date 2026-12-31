package com.wegener.content;

import com.wegener.Wegener;
import com.wegener.content.client.GeologyHandbookScreen;
import com.wegener.content.client.GeologySurveyHud;
import com.wegener.content.item.GeologyHandbookItem;
import com.wegener.worldgen.WegenerClimateSync;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** 仅客户端加载的内容包界面绑定（地质手册屏幕、地质锤勘探卡片 HUD 与物品模组角标）。 */
public final class WegenerContentClientEvents {
    private WegenerContentClientEvents() {}

    public static void register(IEventBus modEventBus) {
        GeologyHandbookItem.setClientOpener(GeologyHandbookScreen::open);
        WegenerClimateSync.setClientSurveyHandler(GeologySurveyHud::pushSurvey);

        modEventBus.addListener((RegisterGuiLayersEvent event) ->
            event.registerAboveAll(
                ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "geology_survey_hud"),
                GeologySurveyHud::render
            )
        );

        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) ->
            GeologySurveyHud.clear()
        );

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
