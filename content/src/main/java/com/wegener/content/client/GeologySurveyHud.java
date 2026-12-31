package com.wegener.content.client;

import com.wegener.WegenerConfig;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.season.WegenerSeasonState;
import com.wegener.worldgen.SurveyTextFormatter;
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
        boolean hasCompatOres = p.compatOres() != null && !p.compatOres().isEmpty();
        boolean hasSeason = WegenerSeasonState.isClientActive() && MacroClimate.isBound();
        Component title = Component.translatable("wegener.hud.title", p.x(), p.z(), p.sampleY());
        Component tecClimate;
        Component seasonLine = null;
        if (hasSeason) {
            double northFrac = WegenerSeasonState.clientNorthYearFrac();
            int dpy = WegenerSeasonState.clientDaysPerYear();
            double[] inst = new double[6];
            double[] lc = new double[5];
            MacroClimate.localClimateAt(p.x(), p.z(), p.sampleY() + 0.5, lc);
            MacroClimate.instantClimateAt(p.x(), p.z(), p.sampleY() + 0.5, northFrac, inst);
            boolean north = MacroClimate.isNorthernHemisphere(p.z());
            double localFrac = WegenerSeasonMath.localYearFrac(northFrac, north);
            int termIdx = WegenerSeasonMath.solarTermIndex(localFrac);
            int localDay = (int) Math.floor(localFrac * dpy) + 1;
            String moistId = WegenerSeasonMath.moisturePhaseId(inst[2], lc[3], lc[4]);
            String cropId = WegenerSeasonMath.suitableCropBandId(inst[0]);
            tecClimate = Component.translatable(
                "wegener.hud.climate",
                SurveyTextFormatter.formatTectonic(p.tectonicCode()),
                SurveyTextFormatter.formatTempC(inst[0]),
                String.valueOf(SurveyTextFormatter.formatPrecipPercent(inst[1]))
            );
            seasonLine = Component.translatable(
                "wegener.hud.season",
                SurveyTextFormatter.formatSolarTerm(termIdx),
                localDay, dpy,
                SurveyTextFormatter.formatMoisturePhase(moistId),
                SurveyTextFormatter.formatCropBand(cropId)
            );
        } else {
            tecClimate = Component.translatable(
                "wegener.hud.climate",
                SurveyTextFormatter.formatTectonic(p.tectonicCode()),
                SurveyTextFormatter.formatTempC(p.temperatureC()),
                String.valueOf(SurveyTextFormatter.formatPrecipPercent(p.precipitation()))
            );
        }
        Component rockLine = Component.translatable(
            "wegener.hud.rock",
            SurveyTextFormatter.formatRock(p.primaryRockCode(), p.secondaryRockCode(), p.depthRockCode())
        );
        Component oreLine = Component.translatable(
            "wegener.hud.ore",
            SurveyTextFormatter.formatOre(p.oreProvinceCode(), p.extraOreCodes())
        );
        Component oreDepthLine = Component.translatable(
            "wegener.hud.ore_depth",
            SurveyTextFormatter.formatOreDepth(p.oreProvinceCode())
        );
        Component compatOreLine = hasCompatOres
            ? Component.translatable(
                "wegener.hud.compat_ores",
                SurveyTextFormatter.formatCompatOres(p.compatOres())
            )
            : null;
        Component lfLine = hasLandform
            ? Component.translatable(
                "wegener.hud.landform",
                SurveyTextFormatter.formatLandform(p.landformCode(), p.secondaryLandformCode())
            )
            : null;
        Component caveLine = hasCave
            ? Component.translatable("wegener.hud.cave", SurveyTextFormatter.formatCave(p.caveCode()))
            : null;

        Font font = mc.font;
        int maxW = Math.max(font.width(title), Math.max(font.width(tecClimate),
            Math.max(font.width(rockLine), Math.max(font.width(oreLine), font.width(oreDepthLine)))));
        if (seasonLine != null) maxW = Math.max(maxW, font.width(seasonLine));
        if (compatOreLine != null) maxW = Math.max(maxW, font.width(compatOreLine));
        if (lfLine != null) maxW = Math.max(maxW, font.width(lfLine));
        if (caveLine != null) maxW = Math.max(maxW, font.width(caveLine));
        int cardW = Math.max(196, Math.min(340, maxW + 18));
        int extraLines = (seasonLine != null ? 1 : 0) + (compatOreLine != null ? 1 : 0)
            + (lfLine != null ? 1 : 0) + (caveLine != null ? 1 : 0);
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
            int curY = ty + 26;
            if (seasonLine != null) {
                drawClippedLine(gg, font, seasonLine, tx, curY, maxTextW, (alphaByte << 24) | 0xA7F3D0);
                curY += 13;
            }
            drawClippedLine(gg, font, rockLine, tx, curY, maxTextW, textMuted);
            drawClippedLine(gg, font, oreLine, tx, curY + 13, maxTextW, oreColor);
            drawClippedLine(gg, font, oreDepthLine, tx, curY + 26, maxTextW, depthColor);
            int nextY = curY + 39;
            if (compatOreLine != null) {
                drawClippedLine(gg, font, compatOreLine, tx, nextY, maxTextW, (alphaByte << 24) | 0xFCD34D);
                nextY += 13;
            }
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
