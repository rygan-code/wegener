package com.wegener.client;

import com.wegener.WegenerConfig;
import com.wegener.worldgen.WegenerClimateSync;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffectInstance;

/**
 * 地质锤采样右上角平滑滑入/淡出勘探卡片 HUD。
 */
public final class GeologySurveyHud {
    private GeologySurveyHud() {}

    private static volatile WegenerClimateSync.GeologySurveyPayload active;
    private static volatile long shownAtMs;

    private static final double SLIDE_IN_SEC = 0.25;
    private static final double HOLD_END_SEC = 5.25;
    private static final double TOTAL_SEC = 5.70;

    public static void pushSurvey(WegenerClimateSync.GeologySurveyPayload payload) {
        active = payload;
        shownAtMs = System.currentTimeMillis();
        if (!WegenerConfig.showSurveyHudCard()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.player.displayClientMessage(
                    Component.translatable(
                        "wegener.hud.actionbar",
                        Component.translatable("wegener.subrock." + payload.depthRockCode()),
                        Component.translatable("wegener.ore." + payload.oreProvinceCode()),
                        Component.translatable("wegener.ore_depth." + payload.oreProvinceCode())
                    ),
                    true
                );
            }
        }
    }

    public static void clear() {
        active = null;
    }

    public static void render(GuiGraphics gg, DeltaTracker delta) {
        WegenerClimateSync.GeologySurveyPayload p = active;
        if (p == null || !WegenerConfig.showSurveyHudCard()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.level == null) return;

        double elapsed = (System.currentTimeMillis() - shownAtMs) / 1000.0;
        if (elapsed >= TOTAL_SEC) {
            active = null;
            return;
        }

        double slideT;
        if (elapsed < SLIDE_IN_SEC) {
            double u = Math.max(0.0, Math.min(1.0, elapsed / SLIDE_IN_SEC));
            slideT = 1.0 - Math.pow(1.0 - u, 3.0);
        } else {
            slideT = 1.0;
        }

        double alpha;
        if (elapsed <= HOLD_END_SEC) {
            alpha = Math.min(1.0, elapsed / 0.14);
        } else {
            alpha = Math.max(0.0, 1.0 - (elapsed - HOLD_END_SEC) / (TOTAL_SEC - HOLD_END_SEC));
        }
        int alphaByte = Math.max(4, Math.min(255, (int) Math.round(alpha * 255.0)));
        if (alphaByte <= 8) return;

        boolean hasLandform = !"standard".equals(p.landformCode());
        boolean hasCave = p.caveCode() != null && !p.caveCode().isEmpty();
        Component title = Component.translatable("wegener.hud.title", p.x(), p.z(), p.sampleY());
        Component tecClimate = Component.translatable(
            "wegener.hud.climate",
            Component.translatable("wegener.tectonic." + p.tectonicCode()),
            String.format(java.util.Locale.ROOT, "%.1f", p.temperatureC()),
            String.format(java.util.Locale.ROOT, "%d", Math.round(p.precipitation() * 100.0f))
        );
        Component rockName = p.secondaryRockCode().isEmpty()
            ? Component.translatable("wegener.rock." + p.primaryRockCode())
            : Component.translatable("wegener.rock." + p.primaryRockCode())
                .append(" / ")
                .append(Component.translatable("wegener.rock." + p.secondaryRockCode()));
        if (!p.depthRockCode().isEmpty()) {
            rockName = rockName.copy().append(" (").append(Component.translatable("wegener.subrock." + p.depthRockCode())).append(")");
        }
        Component rockLine = Component.translatable("wegener.hud.rock", rockName);
        Component oreText = Component.translatable("wegener.ore." + p.oreProvinceCode());
        if (!p.extraOreCodes().isEmpty()) {
            for (String extra : p.extraOreCodes().split(",")) {
                if (!extra.isEmpty()) {
                    oreText = oreText.copy().append(" + ").append(Component.translatable("wegener.ore." + extra));
                }
            }
        }
        Component oreLine = Component.translatable("wegener.hud.ore", oreText);
        Component oreDepthLine = Component.translatable("wegener.hud.ore_depth", Component.translatable("wegener.ore_depth." + p.oreProvinceCode()));
        Component lfLine = null;
        if (hasLandform) {
            Component lfText = Component.translatable("wegener.landform." + p.landformCode());
            if (!p.secondaryLandformCode().isEmpty()) {
                lfText = lfText.copy().append(" + ").append(Component.translatable("wegener.landform." + p.secondaryLandformCode()));
            }
            lfLine = Component.translatable("wegener.hud.landform", lfText);
        }
        Component caveLine = hasCave
            ? Component.translatable("wegener.hud.cave", Component.translatable("wegener.cave." + p.caveCode()))
            : null;

        Font font = mc.font;
        int maxW = Math.max(font.width(title), Math.max(font.width(tecClimate),
            Math.max(font.width(rockLine), Math.max(font.width(oreLine), font.width(oreDepthLine)))));
        if (lfLine != null) maxW = Math.max(maxW, font.width(lfLine));
        if (caveLine != null) maxW = Math.max(maxW, font.width(caveLine));
        int cardW = Math.max(196, Math.min(340, maxW + 18));
        int extraLines = (lfLine != null ? 1 : 0) + (caveLine != null ? 1 : 0);
        int cardH = 82 + extraLines * 13;
        int baseX = mc.getWindow().getGuiScaledWidth() - cardW - 10;
        int slideOffset = (int) Math.round((1.0 - slideT) * (cardW + 16));
        int x0 = baseX + slideOffset;
        int y0 = mc.getDebugOverlay().showDebugScreen() ? 110 : 10;
        if (!mc.getDebugOverlay().showDebugScreen() && mc.player != null) {
            boolean hasBeneficial = false, hasHarmful = false;
            for (MobEffectInstance inst : mc.player.getActiveEffects()) {
                if (!inst.showIcon()) continue;
                if (inst.getEffect().value().isBeneficial()) hasBeneficial = true;
                else hasHarmful = true;
            }
            if (hasBeneficial && hasHarmful) y0 = 62;
            else if (hasBeneficial || hasHarmful) y0 = 36;
        }

        int bgAlpha = Math.max(4, (int) Math.round(alpha * 0xD8));
        int bgColor = (bgAlpha << 24) | 0x11161E;
        int borderColor = (alphaByte << 24) | 0x3A4252;
        int accentColor = (alphaByte << 24) | (p.oreAccentRgb() & 0xFFFFFF);

        gg.fill(x0, y0, x0 + cardW, y0 + cardH, bgColor);
        gg.fill(x0, y0, x0 + cardW, y0 + 1, borderColor);
        gg.fill(x0, y0 + cardH - 1, x0 + cardW, y0 + cardH, borderColor);
        gg.fill(x0 + cardW - 1, y0, x0 + cardW, y0 + cardH, borderColor);
        gg.fill(x0, y0, x0 + 3, y0 + cardH, accentColor);

        int tx = x0 + 8;
        int ty = y0 + 6;
        int textWhite = (alphaByte << 24) | 0xF1F5F9;
        int textMuted = (alphaByte << 24) | 0xCBD5E1;
        int oreColor = p.oreTier() >= 1
            ? ((alphaByte << 24) | (p.oreAccentRgb() & 0xFFFFFF))
            : ((alphaByte << 24) | 0x9CA3AF);
        int depthColor = (alphaByte << 24) | (p.oreTier() >= 1 ? 0xBAE6FD : 0x9CA3AF);

        int maxTextW = cardW - 14;
        gg.enableScissor(x0 + 4, y0, x0 + cardW - 4, y0 + cardH);
        try {
            drawClippedLine(gg, font, title, tx, ty, maxTextW, textWhite);
            drawClippedLine(gg, font, tecClimate, tx, ty + 13, maxTextW, textMuted);
            drawClippedLine(gg, font, rockLine, tx, ty + 26, maxTextW, textMuted);
            drawClippedLine(gg, font, oreLine, tx, ty + 39, maxTextW, oreColor);
            drawClippedLine(gg, font, oreDepthLine, tx, ty + 52, maxTextW, depthColor);
            int nextY = ty + 65;
            if (lfLine != null) {
                drawClippedLine(gg, font, lfLine, tx, nextY, maxTextW, (alphaByte << 24) | 0xFDE68A);
                nextY += 13;
            }
            if (caveLine != null) {
                int caveRgb = switch (p.caveCode()) {
                    case "dripstone_caves" -> 0xE2C290;
                    case "lush_caves" -> 0x86EFAC;
                    case "deep_dark" -> 0x67E8F9;
                    default -> 0xCBD5E1;
                };
                drawClippedLine(gg, font, caveLine, tx, nextY, maxTextW, (alphaByte << 24) | caveRgb);
            }
        } finally {
            gg.disableScissor();
        }
    }

    private static void drawClippedLine(GuiGraphics gg, Font font, Component text, int x, int y, int maxWidth, int color) {
        if (font.width(text) <= maxWidth) {
            gg.drawString(font, text, x, y, color, true);
            return;
        }
        int ellW = font.width("...");
        String clipped = font.plainSubstrByWidth(text.getString(), Math.max(8, maxWidth - ellW)) + "...";
        gg.drawString(font, clipped, x, y, color, true);
    }
}
