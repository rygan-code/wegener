package com.wegener.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * 地质勘探文本与构造带编码统一格式化工具（单一事实源，供 {@code GeologySurveyHud}、
 * {@link com.wegener.debug.WegenerMapCommand} 与 {@link WegenerClientEvents} F3 叠加层共用，仅依赖通用 MC Component）。
 *
 * <p>使用 {@link Component#translatableWithFallback} 并以类路径 {@code assets/wegener/lang/en_us.json} 作为服务端英文回退，
 * 保障安装模组的客户端按所选语言本地化显示，同时原版无模组客户端执行 {@code /wegener info} / {@code /wegener locate}
 * 时亦显示可读文本而非裸翻译键。</p>
 */
public final class SurveyTextFormatter {
    private static volatile Map<String, String> fallbackLang;

    private SurveyTextFormatter() {}

    private static Map<String, String> fallbackTable() {
        Map<String, String> table = fallbackLang;
        if (table != null) return table;
        Map<String, String> loaded = new HashMap<>();
        try (InputStream in = SurveyTextFormatter.class.getResourceAsStream("/assets/wegener/lang/en_us.json")) {
            if (in != null) {
                JsonElement root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                if (root.isJsonObject()) {
                    JsonObject obj = root.getAsJsonObject();
                    for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                        if (e.getValue().isJsonPrimitive()) {
                            loaded.put(e.getKey(), e.getValue().getAsString());
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // 降级为键名本身
        }
        table = Collections.unmodifiableMap(loaded);
        fallbackLang = table;
        return table;
    }

    /** 构造带英文回退的可翻译文本组件，兼顾模组客户端本地化与原版客户端可读性。 */
    public static MutableComponent tr(String key, Object... args) {
        String fb = fallbackTable().get(key);
        if (fb != null) {
            return Component.translatableWithFallback(key, fb, args);
        }
        return Component.translatable(key, args);
    }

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
        return tr(tectonicLangKey(tectonicCode));
    }

    public static String formatTempC(double tempC) {
        return String.format(Locale.ROOT, "%.1f", tempC);
    }

    public static long formatPrecipPercent(double precip) {
        return Math.round(precip * 100.0);
    }

    public static Component formatRock(String primaryRockCode, String secondaryRockCode, String depthRockCode) {
        MutableComponent comp = tr("wegener.rock." + primaryRockCode);
        if (secondaryRockCode != null && !secondaryRockCode.isEmpty()) {
            comp = comp.append(" / ").append(tr("wegener.rock." + secondaryRockCode));
        }
        if (depthRockCode != null && !depthRockCode.isEmpty()) {
            comp = comp.append(" (").append(tr("wegener.subrock." + depthRockCode)).append(")");
        }
        return comp;
    }

    public static Component formatOre(String oreProvinceCode, String extraOreCodes) {
        MutableComponent comp = tr("wegener.ore." + oreProvinceCode);
        if (extraOreCodes != null && !extraOreCodes.isEmpty()) {
            for (String extra : extraOreCodes.split(",")) {
                if (!extra.isEmpty()) {
                    comp = comp.append(" + ").append(tr("wegener.ore." + extra));
                }
            }
        }
        return comp;
    }

    public static Component formatOreDepth(String oreProvinceCode) {
        return tr("wegener.ore_depth." + oreProvinceCode);
    }

    public static Component formatLandform(String landformCode, String secondaryLandformCode) {
        MutableComponent comp = tr("wegener.landform." + landformCode);
        if (secondaryLandformCode != null && !secondaryLandformCode.isEmpty()) {
            comp = comp.append(" + ").append(tr("wegener.landform." + secondaryLandformCode));
        }
        return comp;
    }

    public static Component formatMacroBackground(String macroContextCodes) {
        if (macroContextCodes == null || macroContextCodes.isEmpty()) {
            return tr("wegener.none");
        }
        String[] bgs = macroContextCodes.split(",");
        MutableComponent comp = null;
        for (String bg : bgs) {
            if (!bg.isEmpty()) {
                if (comp == null) comp = tr("wegener.macro_bg." + bg);
                else comp = comp.append(" / ").append(tr("wegener.macro_bg." + bg));
            }
        }
        return comp != null ? comp : tr("wegener.none");
    }

    public static Component formatCave(String caveCode) {
        return (caveCode == null || caveCode.isEmpty())
            ? tr("wegener.none")
            : tr("wegener.cave." + caveCode);
    }

    public static Component formatSeason(int seasonIdx) {
        int s = Math.max(0, Math.min(3, seasonIdx));
        return tr("wegener.season." + com.wegener.climate.WegenerSeasonMath.SEASON_IDS[s]);
    }

    public static Component formatSolarTerm(int termIdx) {
        int t = Math.floorMod(termIdx, com.wegener.climate.WegenerSeasonMath.SOLAR_TERMS);
        return tr("wegener.term." + com.wegener.climate.WegenerSeasonMath.TERM_IDS[t]);
    }

    public static Component formatHemisphere(double hemBlend, boolean north) {
        if (Math.abs(hemBlend) < 0.25) return tr("wegener.hemisphere.equator");
        return tr(north ? "wegener.hemisphere.north" : "wegener.hemisphere.south");
    }

    public static Component formatMoisturePhase(String phaseId) {
        return tr("wegener.moisture." + phaseId);
    }

    public static Component formatCropBand(String bandId) {
        return tr("wegener.crops." + bandId);
    }

    /** 格式化当前矿省命中的第三方模组伴生矿物编码串（{@code "key:<langKey>|LiteralName"}）。 */
    public static Component formatCompatOres(String rawCompatOres) {
        if (rawCompatOres == null || rawCompatOres.isEmpty()) {
            return tr("wegener.none");
        }
        MutableComponent comp = null;
        for (String token : rawCompatOres.split("\\|")) {
            if (token.isEmpty()) continue;
            Component part = token.startsWith("key:")
                ? tr(token.substring(4))
                : Component.literal(token);
            if (comp == null) comp = part.copy();
            else comp = comp.append(" / ").append(part);
        }
        return comp != null ? comp : tr("wegener.none");
    }
}
