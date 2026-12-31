package com.wegener.content.item;

import java.util.List;
import java.util.Map;

/**
 * 《魏格纳地质手册》纯 Java 元数据（页数、纹理路径、版面列宽与目录章节索引），
 * 无客户端 UI 类依赖，供客户端图鉴界面与离线单测共同校验。
 */
public final class GeologyHandbookMeta {

    public static final int PAGE_COUNT = 32;
    public static final int SPREAD_COUNT = PAGE_COUNT / 2;
    /** 封面跨页索引（位于双页摊开 0..SPREAD_COUNT-1 之前的合上皮质精装封面）。 */
    public static final int COVER_SPREAD = -1;

    /** 双页皮质羊皮纸图鉴主纹理图集（512x256）。 */
    public static final String BOOK_ATLAS_PATH = "textures/gui/handbook/book_spread.png";
    /** 合上皮质精装封面纹理图集（256x256，含精装封面、黄铜搭扣与回封面图标）。 */
    public static final String BOOK_COVER_PATH = "textures/gui/handbook/book_cover.png";

    /** 单页正文栏有效像素宽度与底注栏像素宽度（对应双页 368x218 摊开画布）。 */
    public static final int PAGE_TEXT_WIDTH_PX = 144;
    public static final int PAGE_NOTE_WIDTH_PX = 136;

    /** 有专属交互图解的特殊页码（P.25 地质锤 3x3 合成图解；P.29 泥炭池图解 + 7 样本文物槽）。 */
    public static final int HAMMER_RECIPE_PAGE = 25;
    public static final int PEAT_SPECIMEN_PAGE = 29;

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

    /** 7 枚右侧丝带章节书签定义（互斥覆盖全部 16 个双页跨页 0..15）。 */
    public record ChapterTab(int index, String key, int spreadStart, int spreadEnd) {}

    public static final List<ChapterTab> CHAPTER_TABS = List.of(
        new ChapterTab(0, "book.wegener.handbook.tab.cover",     0,  0),
        new ChapterTab(1, "book.wegener.handbook.tab.tectonics", 1,  2),
        new ChapterTab(2, "book.wegener.handbook.tab.seas",      3,  5),
        new ChapterTab(3, "book.wegener.handbook.tab.warm",      6,  7),
        new ChapterTab(4, "book.wegener.handbook.tab.cold",      8, 11),
        new ChapterTab(5, "book.wegener.handbook.tab.ores",     12, 13),
        new ChapterTab(6, "book.wegener.handbook.tab.survival", 14, 15)
    );

    /** 首页右页交互式视觉目录 11 条快捷跳转项。 */
    public record TocEntry(String key, int targetPage) {
        public int targetSpread() {
            return (targetPage - 1) / 2;
        }
    }

    public static final List<TocEntry> TOC_ENTRIES = List.of(
        new TocEntry("book.wegener.handbook.toc.tectonics", 3),
        new TocEntry("book.wegener.handbook.toc.oceans",    7),
        new TocEntry("book.wegener.handbook.toc.volcanoes", 10),
        new TocEntry("book.wegener.handbook.toc.tropics",   12),
        new TocEntry("book.wegener.handbook.toc.wetlands",  15),
        new TocEntry("book.wegener.handbook.toc.forests",   17),
        new TocEntry("book.wegener.handbook.toc.tundra",    19),
        new TocEntry("book.wegener.handbook.toc.peaks",     21),
        new TocEntry("book.wegener.handbook.toc.rocks",     24),
        new TocEntry("book.wegener.handbook.toc.ores",      25),
        new TocEntry("book.wegener.handbook.toc.survival",  29)
    );

    private GeologyHandbookMeta() {}

    public static boolean hasIllustration(int page) {
        return ILLUSTRATION_PATHS.containsKey(page);
    }

    public static String illustrationPath(int page) {
        return ILLUSTRATION_PATHS.get(page);
    }

    public static boolean hasEditorialNote(int page) {
        return page >= 3 && page <= PAGE_COUNT && page != PEAT_SPECIMEN_PAGE;
    }

    /** 各页面正文区（不含首行标题）在 {@link #PAGE_TEXT_WIDTH_PX} 宽度下允许的最大换行数，确保零遮挡。 */
    public static int maxBodyLinesForPage(int page) {
        if (page == 1) return 5;
        if (page == 2) return 12;
        if (page == HAMMER_RECIPE_PAGE || page == PEAT_SPECIMEN_PAGE) return 6;
        if (hasIllustration(page)) return 7;
        return 11;
    }

    public static int tabIndexForSpread(int spread) {
        for (ChapterTab tab : CHAPTER_TABS) {
            if (spread >= tab.spreadStart() && spread <= tab.spreadEnd()) {
                return tab.index();
            }
        }
        return 0;
    }
}
