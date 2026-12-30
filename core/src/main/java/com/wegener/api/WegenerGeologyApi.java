package com.wegener.api;

import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.season.WegenerSeasonState;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.SurveyTextFormatter;
import java.util.List;

/**
 * 魏格纳（Wegener）公开只读地质与气候查询 API（零 {@code net.minecraft.*} 依赖，线程安全，O(1) 确定性）。
 *
 * <p>供第三方模组开发者、脚本桥接（如 KubeJS / CraftTweaker）与自定义世界生成特征安全查询当前魏格纳世界的
 * 14 类三维成矿省评分、岩石省、板块构造带、地表高程及 24 节气实时温湿，无需依赖内部包实现。</p>
 */
public final class WegenerGeologyApi {
    private WegenerGeologyApi() {}

    /** 全部 14 个标准地质成矿省 ID（与 {@code wegener:geology_filter} 及 {@link WegenerOreCompatApi} 完全一致）。 */
    public static final List<String> ALL_PROVINCES = List.of(
        "volcanic",
        "sedimentary",
        "peat_shallow",
        "craton",
        "kimberlite",
        "collision_suture",
        "orogenic_copper",
        "carbonate",
        "carbonate_contact",
        "ridge_vms",
        "hydrothermal_active",
        "hydrothermal_deep",
        "continental_bg",
        "placer_gold"
    );

    /** 当前是否已有绑定到某一种子的魏格纳世界生成上下文。 */
    public static boolean isWorldBound() {
        return MacroClimate.isBound();
    }

    /** 校验给定字符串是否为合法的魏格纳成矿省 ID。 */
    public static boolean isValidProvince(String provinceId) {
        return provinceId != null && ALL_PROVINCES.contains(provinceId);
    }

    /** 返回 (x, z) 在指定地质成矿省的二维潜力评分 ∈ [0, 1]；未绑定世界或未知 ID 返回 0.0。 */
    public static double provinceScore(String provinceId, double x, double z) {
        if (!MacroClimate.isBound() || provinceId == null) return 0.0;
        return Geology.provinceScore(provinceId, x, z);
    }

    /** 返回三维坐标 (x, y, z) 在指定地质成矿省的潜力评分 ∈ [0, 1]（含岩筒锥度、地层垂向分带与埋深效应）。 */
    public static double provinceScore3D(String provinceId, double x, int y, double z) {
        return provinceScore3D(provinceId, x, y, z, -1, -1, -1);
    }

    /** 返回含可选沉积层位带 {@code strataBand} 与埋深区间 {@code [minDepth, maxDepth]} 约束的三维矿省评分 ∈ [0, 1]。 */
    public static double provinceScore3D(String provinceId, double x, int y, double z,
                                         int strataBand, int minDepth, int maxDepth) {
        if (!MacroClimate.isBound() || provinceId == null) return 0.0;
        return Geology.provinceScore3D(provinceId, x, y, z, strataBand, minDepth, maxDepth);
    }

    /** 返回 (x, y, z) 处主导地质成矿省编码（如 {@code "kimberlite"}、{@code "volcanic"}、{@code "sedimentary"}）。 */
    public static String dominantProvince(int x, int y, int z) {
        if (!MacroClimate.isBound()) return "background";
        return MacroErosion.geologySurvey(x, y, z).oreProvinceCode();
    }

    /** 返回 (x, z) 处主导岩石省编码（{@code basement} / {@code sedimentary} / {@code carbonate} / {@code foldbelt} / {@code volcanic} / {@code suture}）。 */
    public static String dominantRockProvince(double x, double z) {
        if (!MacroClimate.isBound()) return "basement";
        double[] g = Geology.at(x, z);
        String[] codes = {"basement", "sedimentary", "carbonate", "foldbelt", "volcanic", "suture"};
        int best = 0;
        for (int i = 1; i < 6; i++) {
            if (g[i] > g[best]) best = i;
        }
        return codes[best];
    }

    /** 返回 (x, z) 处板块构造边界编码（如 {@code "collision"}、{@code "subduction"}、{@code "ridge"}、{@code "intraplate"}）。 */
    public static String tectonicZoneCode(double x, double z) {
        if (!MacroClimate.isBound()) return "intraplate";
        double[] tg = MacroTerrain.geology(x, z);
        return SurveyTextFormatter.tectonicCode(tg[8]);
    }

    /** 返回 (x, z) 处终蚀地形表面高程（格）。 */
    public static double surfaceHeight(double x, double z) {
        if (!MacroClimate.isBound()) return 63.0;
        return MacroErosion.finalHeight(x, z);
    }

    /**
     * 查询 (x, y, z) 处静态局地年均微气候（零副作用）：
     * 返回长度 5 数组 {@code {tMeanLocal(°C), pLocal(0..1), ampLocal(°C), pSumMm, pWinMm}}。
     */
    public static double[] localClimate(double x, double z, double y) {
        double[] out = new double[5];
        if (MacroClimate.isBound()) {
            MacroClimate.localClimateAt(x, z, y, out);
        }
        return out;
    }

    /** 当前服务端是否启用了魏格纳内置 24 节气四季系统。 */
    public static boolean isSeasonsActive() {
        return WegenerSeasonState.isServerActive();
    }

    /**
     * 查询 (x, y, z) 处当前实时节气瞬时气候（若四季未开启则返回年均气候）：
     * 返回长度 6 数组 {@code {tInstant(°C), pInstantNorm(0..1), pInstantMm, tMeanLocal(°C), ampLocal(°C), hemBlend(-1..+1)}}。
     */
    public static double[] instantSeasonClimate(double x, double z, double y) {
        double[] out = new double[6];
        if (!MacroClimate.isBound()) return out;
        if (WegenerSeasonState.isServerActive()) {
            MacroClimate.instantClimateAt(x, z, y, WegenerSeasonState.serverNorthYearFrac(), out);
        } else {
            double[] lc = new double[5];
            MacroClimate.localClimateAt(x, z, y, lc);
            out[0] = lc[0];
            out[1] = lc[1];
            out[2] = 0.5 * (lc[3] + lc[4]);
            out[3] = lc[0];
            out[4] = lc[2];
            out[5] = MacroClimate.hemisphereBlend(z);
        }
        return out;
    }
}
