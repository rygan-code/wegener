package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;

/**
 * 0123 水系统一入口（合并第 1 步）：河流（粗格 D8 河网）与小溪（低级支流）对外只经这里查询——灌水、群系、近水判断不再分别调两套。
 * 宽深定律见 {@link com.wegener.hydro.Discharge}（两者共用）。第 2 步把小溪并入河网拓扑、第 3 步统一刻槽阶段后，内部实现合一，接口不变。
 */
public final class Drainage {
    private Drainage() {}

    public static final int HEAD_RILL = 0;
    public static final int HEAD_LAKE = 1;
    public static final int HEAD_KARST_CAVE = 2;
    public static final int HEAD_GLACIAL = 3;
    public static final int HEAD_SPRING = 4;
    public static final int HEAD_MARSH = 5;

    /** 查询与 [minX..maxX, minZ..maxZ] 外扩 margin 格窗口重叠的小溪源头元数据 {hx, hz, dx0, dz0, lv0, kind, poolR}。 */
    public static java.util.List<double[]> headwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        return Creeks.headwatersNear(minX, minZ, maxX, maxZ, margin, Creeks.HEAD_FILTER_ALL);
    }

    /** 仅查询非湖泊发源且可能具地表湿地/岩溶/冰川/泉眼样式的溪源（跳过湖泊出口与普通支流细流）。 */
    public static java.util.List<double[]> styledHeadwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        return Creeks.headwatersNear(minX, minZ, maxX, maxZ, margin, Creeks.HEAD_FILTER_STYLED);
    }

    /** 仅查询碳酸盐喀斯特伏流溶洞溪源（预筛地质岩性，与全量扫描严格等价）。 */
    public static java.util.List<double[]> karstHeadwatersNear(double minX, double minZ, double maxX, double maxZ, double margin) {
        return Creeks.headwatersNear(minX, minZ, maxX, maxZ, margin, Creeks.HEAD_FILTER_KARST);
    }

    /** 水道（河或溪）水面；不在水道里 → NaN。河优先（溪汇入河的那段由河的水面覆盖）。 */
    public static double channelWater(double x, double z) {
        double wl = MacroHydro.waterLevel(x, z);
        return Double.isNaN(wl) ? Creeks.water(x, z) : wl;
    }

    /** 仅当列落在宽常流溪流槽（水力半宽 ≥ {@code minHalfWidth}）内时返回水面，否则 NaN。 */
    public static double wideCreekWater(double x, double z, double minHalfWidth) {
        return Creeks.waterIfWide(x, z, minHalfWidth);
    }

    /** 地表水面：水道 → 小湖（湖内小溪并入湖面）→ 牛轭湖；河/大湖优先。灌水用。 */
    public static double surfaceWater(double x, double z) {
        double wl = MacroHydro.waterLevel(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.pondWater(x, z);
        if (Double.isNaN(wl)) wl = Creeks.water(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.oxbowWater(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.karstTarnWater(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.saltPlayaWater(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.glacialTarnWater(x, z);
        return wl;
    }

    /** 按已知最终地面 {@code finalBed} 求地表水面（灌水热路径使用，保证河/溪水体与最终地形一致）。 */
    public static double surfaceWaterForBed(double x, double z, double finalBed) {
        double wl = MacroHydro.waterLevelForBed(x, z, finalBed);
        if (Double.isNaN(wl)) wl = MacroErosion.pondWater(x, z, finalBed);
        if (Double.isNaN(wl)) wl = Creeks.waterForBed(x, z, finalBed);
        if (Double.isNaN(wl)) wl = MacroErosion.oxbowWater(x, z, finalBed);
        if (Double.isNaN(wl)) wl = MacroErosion.karstTarnWater(x, z, finalBed);
        if (Double.isNaN(wl)) wl = MacroErosion.saltPlayaWater(x, z, finalBed);
        if (Double.isNaN(wl)) wl = MacroErosion.glacialTarnWater(x, z, finalBed);
        return wl;
    }

    /** 到最近小溪水缘的距离（格；无 → +∞）。河的距离由 MacroHydro.riverEdgeDistance（谷内有效）给。 */
    public static double creekEdgeDistance(double x, double z) {
        return MacroErosion.creekDistance(x, z);
    }

    /** 到最近小溪水缘的有符号距离（格；负 = 溪槽内，+∞ = 无溪）。 */
    public static double creekSignedEdgeDistance(double x, double z) {
        return Creeks.signedEdgeDistance(x, z);
    }

    /** 0130 水道宽底 U 槽高度：深水河溪采用 1−u³（确保槽内宽幅维持 ≥2–3 格深以支持鱿鱼刷怪与 5×5×2 垂钓），极浅干床维持柔和抛物线。 */
    public static double carveBed(double dist, double halfWidth, double level, double depth) {
        double u = Math.min(1.0, Math.abs(dist / Math.max(1e-6, halfWidth)));
        double td = sstep01((depth - 1.5) / 1.0);
        double u2 = u * u;
        double profile = 1.0 - u2 * (1.0 + td * (u - 1.0));
        double minD = 1.0 + 0.18 * (1.0 - sstep01((level - 63.0) / 1.0));
        return level - Math.max(minD, depth * profile);
    }

    private static double sstep01(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    /** 0130 统一刻槽入口：先叠河流刻槽透传（见 MacroHydro.carveChannel），再刻小溪槽与天然堤。 */
    public static double carve(double x, double z, double h) {
        return Creeks.carve(x, z, MacroHydro.carveChannel(x, z, h));
    }
}
