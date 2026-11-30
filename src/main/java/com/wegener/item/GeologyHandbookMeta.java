package com.wegener.item;

import java.util.Map;

/**
 * 《魏格纳地质手册》纯 Java 元数据（页数与章节配图资源路径），无客户端 UI 类依赖，供离线单测直接校验。
 */
public final class GeologyHandbookMeta {

    public static final int PAGE_COUNT = 32;

    public static final Map<Integer, String> ILLUSTRATION_PATHS = Map.ofEntries(
        Map.entry(3, "textures/gui/handbook/p03_plates.png"),
        Map.entry(4, "textures/gui/handbook/p04_currents.png"),
        Map.entry(5, "textures/gui/handbook/p05_watershed.png"),
        Map.entry(8, "textures/gui/handbook/p08_marine.png"),
        Map.entry(10, "textures/gui/handbook/p10_volcano.png"),
        Map.entry(14, "textures/gui/handbook/p14_badlands.png"),
        Map.entry(19, "textures/gui/handbook/p19_tundra.png"),
        Map.entry(22, "textures/gui/handbook/p22_alpine.png"),
        Map.entry(23, "textures/gui/handbook/p23_caves.png"),
        Map.entry(26, "textures/gui/handbook/p26_ores.png"),
        Map.entry(29, "textures/gui/handbook/p29_peat_farm.png")
    );

    private GeologyHandbookMeta() {}

    public static boolean hasIllustration(int page) {
        return ILLUSTRATION_PATHS.containsKey(page);
    }

    public static String illustrationPath(int page) {
        return ILLUSTRATION_PATHS.get(page);
    }
}
