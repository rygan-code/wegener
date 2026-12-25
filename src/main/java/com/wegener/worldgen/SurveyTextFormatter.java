package com.wegener.worldgen;

import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * 地质勘探文本与构造带编码统一格式化工具（单一事实源，供 {@link com.wegener.client.GeologySurveyHud}、
 * {@link com.wegener.debug.WegenerMapCommand} 与 {@link WegenerClientEvents} F3 叠加层共用，仅依赖通用 MC Component）。
 */
public final class SurveyTextFormatter {
    private SurveyTextFormatter() {}

    /** 构造边界整数编号 → 统一编码（0..7 及板内默认）。 */
    public static String tectonicCode(int boundaryKind) {
        return switch (boundaryKind) {
            case 0 -> "collision";
            case 1 -> "subduction";
            case 2 -> "ridge";
            case 3 -> "transform";
            case 4 -> "remnant_orogen";
            case 5 -> "rift";
            case 6 -> "passive_margin";
            case 7 -> "island_arc";
            default -> "intraplate";
        };
    }

    /** 构造边界浮点编号（如 {@code tg[8]}）→ 统一编码。 */
    public static String tectonicCode(double rawBoundaryKind) {
        return tectonicCode((int) Math.round(rawBoundaryKind));
    }

    /** 构造边界编号 → 本地化键（如 {@code "wegener.tectonic.collision"}）。 */
    public static String tectonicLangKey(int boundaryKind) {
        return "wegener.tectonic." + tectonicCode(boundaryKind);
    }

    /** 构造边界编码 → 本地化键。 */
    public static String tectonicLangKey(String tectonicCode) {
        return "wegener.tectonic." + tectonicCode;
    }

    public static Component formatTectonic(String tectonicCode) {
        return Component.translatable(tectonicLangKey(tectonicCode));
    }

    public static String formatTempC(double tempC) {
        return String.format(Locale.ROOT, "%.1f", tempC);
    }

    public static long formatPrecipPercent(double precip) {
        return Math.round(precip * 100.0);
    }

    public static Component formatRock(String primaryRockCode, String secondaryRockCode, String depthRockCode) {
        MutableComponent comp = Component.translatable("wegener.rock." + primaryRockCode);
        if (secondaryRockCode != null && !secondaryRockCode.isEmpty()) {
            comp = comp.append(" / ").append(Component.translatable("wegener.rock." + secondaryRockCode));
        }
        if (depthRockCode != null && !depthRockCode.isEmpty()) {
            comp = comp.append(" (").append(Component.translatable("wegener.subrock." + depthRockCode)).append(")");
        }
        return comp;
    }

    public static Component formatOre(String oreProvinceCode, String extraOreCodes) {
        MutableComponent comp = Component.translatable("wegener.ore." + oreProvinceCode);
        if (extraOreCodes != null && !extraOreCodes.isEmpty()) {
            for (String extra : extraOreCodes.split(",")) {
                if (!extra.isEmpty()) {
                    comp = comp.append(" + ").append(Component.translatable("wegener.ore." + extra));
                }
            }
        }
        return comp;
    }

    public static Component formatOreDepth(String oreProvinceCode) {
        return Component.translatable("wegener.ore_depth." + oreProvinceCode);
    }

    public static Component formatLandform(String landformCode, String secondaryLandformCode) {
        MutableComponent comp = Component.translatable("wegener.landform." + landformCode);
        if (secondaryLandformCode != null && !secondaryLandformCode.isEmpty()) {
            comp = comp.append(" + ").append(Component.translatable("wegener.landform." + secondaryLandformCode));
        }
        return comp;
    }

    public static Component formatMacroBackground(String macroContextCodes) {
        if (macroContextCodes == null || macroContextCodes.isEmpty()) {
            return Component.translatable("wegener.none");
        }
        String[] bgs = macroContextCodes.split(",");
        MutableComponent comp = null;
        for (String bg : bgs) {
            if (!bg.isEmpty()) {
                if (comp == null) comp = Component.translatable("wegener.macro_bg." + bg);
                else comp = comp.append(" / ").append(Component.translatable("wegener.macro_bg." + bg));
            }
        }
        return comp != null ? comp : Component.translatable("wegener.none");
    }

    public static Component formatCave(String caveCode) {
        return (caveCode == null || caveCode.isEmpty())
            ? Component.translatable("wegener.none")
            : Component.translatable("wegener.cave." + caveCode);
    }
}
