package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;

/**
 * 0123 水系统一入口（合并第 1 步）：河流（粗格 D8 河网）与小溪（低级支流）对外只经这里查询——灌水、群系、近水判断不再分别调两套。
 * 宽深定律见 {@link com.wegener.hydro.Discharge}（两者共用）。第 2 步把小溪并入河网拓扑、第 3 步统一刻槽阶段后，内部实现合一，接口不变。
 */
public final class Drainage {
    private Drainage() {}

    /** 水道（河或溪）水面；不在水道里 → NaN。河优先（溪汇入河的那段由河的水面覆盖）。 */
    public static double channelWater(double x, double z) {
        double wl = MacroHydro.waterLevel(x, z);
        return Double.isNaN(wl) ? Creeks.water(x, z) : wl;
    }

    /** 地表水面：水道 → 小湖（湖内小溪并入湖面）→ 牛轭湖；河/大湖优先。灌水用。 */
    public static double surfaceWater(double x, double z) {
        double wl = MacroHydro.waterLevel(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.pondWater(x, z);
        if (Double.isNaN(wl)) wl = Creeks.water(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.oxbowWater(x, z);
        return wl;
    }

    /** 到最近小溪水缘的距离（格；无 → +∞）。河的距离由 MacroHydro.riverEdgeDistance（谷内有效）给。 */
    public static double creekEdgeDistance(double x, double z) {
        return MacroErosion.creekDistance(x, z);
    }

    /** 0130 水道抛物线槽底高度：河（含峡湾）与小溪共用同一套槽型公式，槽内水位下至少 1 格。 */
    public static double carveBed(double dist, double halfWidth, double level, double depth) {
        double t = dist / halfWidth;
        return level - Math.max(1.0, depth * (1 - t * t));
    }

    /** 0130 统一刻槽入口：先叠河流刻槽透传（见 MacroHydro.carveChannel），再刻小溪槽与天然堤。 */
    public static double carve(double x, double z, double h) {
        return Creeks.carve(x, z, MacroHydro.carveChannel(x, z, h));
    }
}
