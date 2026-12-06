package com.wegener.util;

/**
 * 0087 全局高程软上限 {@code TOP_SOFT = 398} → {@code TOP_MAX = 446} 的纯数学 C² 收尖变换。
 *
 * <p>集中置于 {@code util} 包，供 {@link com.wegener.erosion.MacroErosion} 最终地形与
 * {@link com.wegener.hydro.MacroHydro} / 各水体层的水面输出共用同一单调压缩基准：
 * {@code h <= 398} 严格恒等（零开销、零位差），{@code h > 398} 时保证水面与地形同步收敛至 446 以下，
 * 杜绝高海拔湖泊/溪流在水面未随地形压缩时悬空或触发反复垫岸。</p>
 */
public final class ElevationCap {
    private ElevationCap() {}

    public static final double TOP_SOFT = 398.0;
    public static final double TOP_MAX = 446.0;

    /** 对预收尖高度或预收尖水位施加全局 C² 代数收尖（{@code h <= 398} 时严格返回原值）。 */
    public static double softTopCap(double h) {
        if (h <= TOP_SOFT) return h;
        double d = h - TOP_SOFT;
        double span = TOP_MAX - TOP_SOFT;
        return TOP_SOFT + span * d / Math.sqrt(span * span + d * d);
    }
}
