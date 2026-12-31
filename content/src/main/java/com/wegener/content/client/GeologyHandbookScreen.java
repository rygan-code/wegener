package com.wegener.content.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wegener.content.block.WegenerBlocks;
import com.wegener.content.item.GeologyHandbookMeta;
import com.wegener.content.item.GeologyHandbookMeta.ChapterTab;
import com.wegener.content.item.GeologyHandbookMeta.TocEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import org.lwjgl.glfw.GLFW;

/**
 * 《魏格纳地质手册》双页皮质羊皮纸野外博物图鉴界面（仿经典自然志双开本风格，融入《银河系漫游指南》彩蛋）：
 * <ul>
 *   <li>368x218 双页摊开皮质精装书卷，带黄铜包角、脊缝装订线与 7 枚可点击丝带章节书签；</li>
 *   <li>扉页「不要恐慌 / DON'T PANIC」烫金铭牌 + 实体道具展示台 + 11 项图标交互式目录；</li>
 *   <li>全部 11 幅 224x64 地质剖面图装框陈列，附带图注与编委会冷幽默页脚批注；</li>
 *   <li>P.25 地质锤实时 3x3 合成配方图解，P.29 泥炭培育池 + 7 项魏格纳植物/泥炭标本槽，其余各页配精选悬浮标本；</li>
 *   <li>支持鼠标滚轮、方向键、书签、目录跳转，并记忆上次翻阅跨页。</li>
 * </ul>
 */
public final class GeologyHandbookScreen {

    public static final int PAGE_COUNT = GeologyHandbookMeta.PAGE_COUNT;

    private static final ResourceLocation ATLAS =
        ResourceLocation.fromNamespaceAndPath("wegener", GeologyHandbookMeta.BOOK_ATLAS_PATH);
    private static final ResourceLocation COVER_ATLAS =
        ResourceLocation.fromNamespaceAndPath("wegener", GeologyHandbookMeta.BOOK_COVER_PATH);

    private static final Map<Integer, ResourceLocation> PAGE_ILLUSTRATIONS =
        GeologyHandbookMeta.ILLUSTRATION_PATHS.entrySet().stream()
            .collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey,
                e -> ResourceLocation.fromNamespaceAndPath("wegener", e.getValue())));

    private static int lastSpread = GeologyHandbookMeta.COVER_SPREAD;

    private GeologyHandbookScreen() {}

    public static boolean hasIllustration(int page) {
        return GeologyHandbookMeta.hasIllustration(page);
    }

    public static String illustrationPath(int page) {
        return GeologyHandbookMeta.illustrationPath(page);
    }

    public static void open() {
        Minecraft.getInstance().setScreen(new FieldGuideScreen(lastSpread));
    }

    private static final class FieldGuideScreen extends Screen {
        // Atlas & geometry constants matching GenBookAtlas (512x256) and GenBookCover (256x256)
        private static final int TEX_W = 512;
        private static final int TEX_H = 256;
        private static final int BOOK_W = 368;
        private static final int BOOK_H = 218;
        private static final int COVER_TEX_W = 256;
        private static final int COVER_TEX_H = 256;
        private static final int COVER_W = 188;
        private static final int COVER_H = 218;
        private static final int COVER_BOARD_CENTER_X = 101;
        private static final int CLASP_X = 166;
        private static final int CLASP_Y = 92;
        private static final int CLASP_W = 28;
        private static final int CLASP_H = 26;
        private static final int COVER_CLOSE_X = 186;

        // Inner page columns (144px text width centered inside 150px parchment frames)
        private static final int LEFT_COL_X = 24;
        private static final int RIGHT_COL_X = 199;
        private static final int COL_W = GeologyHandbookMeta.PAGE_TEXT_WIDTH_PX;
        private static final int NOTE_W = GeologyHandbookMeta.PAGE_NOTE_WIDTH_PX;
        private static final int LINE_H = 9;

        // Vertical anchors relative to bookTop
        private static final int TITLE_Y = 18;
        private static final int RULE_Y = 29;
        private static final int BODY_Y = 33;
        private static final int NOTE_BOX_Y = 159;
        private static final int NOTE_BOX_H = 20;
        private static final int FOOTER_Y = 185;

        // Illustration plate (224x64 -> 140x40 + 2px sepia frame = 144x44)
        private static final int ILLUST_W = 140;
        private static final int ILLUST_H = 40;
        private static final int ILLUST_TEX_W = 224;
        private static final int ILLUST_TEX_H = 64;

        // Right-side silk bookmark ribbon tabs
        private static final int TAB_X = 360;
        private static final int TAB_Y0 = 18;
        private static final int TAB_STEP = 25;
        private static final int TAB_W_NORM = 22;
        private static final int TAB_W_ACT = 26;
        private static final int TAB_H = 21;

        // Bottom page-turn arrows & top corner buttons
        private static final int PREV_X = 23;
        private static final int NEXT_X = 323;
        private static final int ARROW_Y = 183;
        private static final int ARROW_W = 22;
        private static final int ARROW_H = 14;

        private static final int HOME_X = 175;
        private static final int HOME_Y = 182;
        private static final int HOME_W = 18;
        private static final int HOME_H = 16;

        private static final int CLOSE_X = 351;
        private static final int CLOSE_Y = 4;
        private static final int CLOSE_S = 14;

        // TOC interactive rows on Spread 0 right page
        private static final int TOC_Y0 = 33;
        private static final int TOC_ROW_H = 12;

        // Palette (warm parchment ink — dark high-contrast values only)
        private static final int INK_DARK = 0xFF332114;
        private static final int INK_TITLE = 0xFF4D1E13;
        private static final int INK_SEPIA = 0xFF694B30;
        private static final int INK_MUTED = 0xFF7D6244;
        private static final int RULE_COL = 0xFFB8996E;
        private static final int RULE_ACCENT = 0xFF8C5F34;
        private static final int NOTE_BG = 0x66D5BA88;
        private static final int NOTE_BAR = 0xFF9C462A;
        private static final int TOC_HOVER_BG = 0x88DFC58E;
        private static final int TOC_HOVER_BAR = 0xFFB87F24;
        private static final int PLATE_OUTER = 0xFF6B4B2D;
        private static final int PLATE_INNER = 0xFFEAD9B3;
        private static final int GOLD_TEXT = 0xFFFCE6A2;
        private static final int GOLD_SHADOW = 0xFF4A1010;
        private static final int COVER_INK_TITLE = 0xFFFCE8B0;
        private static final int COVER_INK_SUB = 0xFFDDBB7B;
        private static final int COVER_INK_MUTED = 0xFFD4AE68;
        private static final int COVER_INK_HINT = 0xFFCFA55B;
        private static final int COVER_INK_HINT_HI = 0xFFFFF2AD;
        private static final int COVER_INK_SHADOW = 0xFF220E06;

        private int spread;
        private int bookLeft;
        private int bookTop;
        private int coverLeft;

        // Lazily built item stacks (only constructed on client screen open, after registries are bound)
        private List<ItemStack> tabIcons;
        private List<ItemStack> tocIcons;
        private Map<Integer, List<ItemStack>> pageSpecimens;
        private ItemStack handbookStack;
        private ItemStack hammerStack;
        private ItemStack[] hammerRecipeGrid;

        // Hovered tooltip state captured during render pass & flushed on top at the end
        private ItemStack hoveredItem;
        private Component hoveredTooltip;

        private FieldGuideScreen(int initialSpread) {
            super(Component.translatable("item.wegener.geology_handbook"));
            this.spread = Math.max(GeologyHandbookMeta.COVER_SPREAD,
                Math.min(GeologyHandbookMeta.SPREAD_COUNT - 1, initialSpread));
        }

        @Override
        protected void init() {
            super.init();
            this.bookLeft = (this.width - (BOOK_W + 14)) / 2;
            this.bookTop = (this.height - BOOK_H) / 2;
            this.coverLeft = (this.width - (COVER_W + 10)) / 2;
            ensureStacks();
        }

        private void ensureStacks() {
            if (this.handbookStack != null) return;
            this.handbookStack = new ItemStack(WegenerBlocks.GEOLOGY_HANDBOOK.get());
            this.hammerStack = new ItemStack(WegenerBlocks.GEOLOGIST_HAMMER.get());
            this.tabIcons = List.of(
                this.handbookStack,
                new ItemStack(Items.COMPASS),
                new ItemStack(Items.MAGMA_BLOCK),
                new ItemStack(WegenerBlocks.MARSH_REED.get()),
                new ItemStack(Items.BLUE_ICE),
                this.hammerStack,
                new ItemStack(WegenerBlocks.PEAT_BLOCK.get())
            );
            this.tocIcons = List.of(
                new ItemStack(Items.COMPASS),
                new ItemStack(Items.HEART_OF_THE_SEA),
                new ItemStack(Items.MAGMA_BLOCK),
                new ItemStack(Items.TERRACOTTA),
                new ItemStack(WegenerBlocks.MARSH_REED.get()),
                new ItemStack(Items.SPRUCE_SAPLING),
                new ItemStack(Items.BLUE_ICE),
                new ItemStack(Items.POINTED_DRIPSTONE),
                new ItemStack(Items.BASALT),
                this.hammerStack,
                new ItemStack(WegenerBlocks.PEAT_BLOCK.get())
            );
            this.hammerRecipeGrid = new ItemStack[] {
                new ItemStack(Items.IRON_INGOT), new ItemStack(Items.COPPER_INGOT), new ItemStack(Items.IRON_INGOT),
                ItemStack.EMPTY,                 new ItemStack(Items.STICK),        ItemStack.EMPTY,
                ItemStack.EMPTY,                 new ItemStack(Items.STICK),        ItemStack.EMPTY
            };
            this.pageSpecimens = buildSpecimenMap();
        }

        @Override
        public void renderBackground(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
            this.renderTransparentBackground(gg);
        }

        @Override
        public void render(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
            ensureStacks();
            this.hoveredItem = null;
            this.hoveredTooltip = null;

            super.render(gg, mouseX, mouseY, partialTick);

            RenderSystem.enableBlend();
            if (spread == GeologyHandbookMeta.COVER_SPREAD) {
                renderClosedHardcover(gg, mouseX, mouseY);
            } else {
                // 1. Right-side silk bookmark ribbons tucked slightly under the leather cover edge
                renderChapterTabRibbons(gg, mouseX, mouseY);

                // 2. Open chestnut-leather double-page parchment book spread
                gg.blit(ATLAS, bookLeft, bookTop, 0, 0, BOOK_W, BOOK_H, TEX_W, TEX_H);

                // 3. Tab item icons rendered cleanly above ribbons + book edge
                renderChapterTabIcons(gg, mouseX, mouseY);

                // 4. Spine Home/Cover button & Top-right Close button
                renderCornerButtons(gg, mouseX, mouseY);

                // 5. Left & Right page contents
                if (spread == 0) {
                    renderCoverFrontispiece(gg, mouseX, mouseY);
                    renderInteractiveToc(gg, mouseX, mouseY);
                } else {
                    int leftPage = spread * 2 + 1;
                    int rightPage = spread * 2 + 2;
                    renderContentPage(gg, leftPage, bookLeft + LEFT_COL_X, mouseX, mouseY);
                    renderContentPage(gg, rightPage, bookLeft + RIGHT_COL_X, mouseX, mouseY);
                }

                // 6. Bottom page-turn arrows
                renderPageTurnArrows(gg, mouseX, mouseY);
            }

            // Native hover tooltip on top of everything
            if (hoveredItem != null && !hoveredItem.isEmpty()) {
                gg.renderTooltip(this.font, hoveredItem, mouseX, mouseY);
            } else if (hoveredTooltip != null) {
                gg.renderTooltip(this.font, hoveredTooltip, mouseX, mouseY);
            }
        }

        private void renderClosedHardcover(GuiGraphics gg, int mouseX, int mouseY) {
            int cx = coverLeft + COVER_CLOSE_X;
            int cy = bookTop + CLOSE_Y;
            boolean closeHover = inRect(mouseX, mouseY, cx, cy, CLOSE_S, CLOSE_S);

            int claspX = coverLeft + CLASP_X;
            int claspY = bookTop + CLASP_Y;
            boolean hoverCover = !closeHover && (
                inRect(mouseX, mouseY, coverLeft + 4, bookTop + 3, 180, 209)
                || inRect(mouseX, mouseY, claspX, claspY, CLASP_W, CLASP_H)
            );

            // 1. Closed chestnut-leather hardcover book with raised spine cords, brass corners & inlaid crest
            gg.blit(COVER_ATLAS, coverLeft, bookTop, 0, 0, COVER_W, COVER_H, COVER_TEX_W, COVER_TEX_H);

            // 2. Interactive hinged brass clasp overlapping right fore-edge
            gg.blit(COVER_ATLAS, claspX, claspY, 196, hoverCover ? 40 : 8, CLASP_W, CLASP_H, COVER_TEX_W, COVER_TEX_H);

            // 3. Top-right close button clear of all four brass corners
            gg.blit(ATLAS, cx, cy, closeHover ? 486 : 470, 4, CLOSE_S, CLOSE_S, TEX_W, TEX_H);
            if (closeHover) {
                hoveredTooltip = Component.translatable("book.wegener.handbook.close_hint");
            } else if (hoverCover) {
                hoveredTooltip = Component.translatable("book.wegener.handbook.cover.open_tooltip");
            }

            // 4. Gold-stamped edition header above crimson plaque
            int centerX = coverLeft + COVER_BOARD_CENTER_X;
            Component edition = Component.translatable("book.wegener.handbook.cover.edition");
            drawCenteredFitted(gg, edition, centerX, bookTop + 15, 122, COVER_INK_MUTED, COVER_INK_SHADOW);

            // 5. Large friendly golden DON'T PANIC / 不要恐慌 inscribed on embossed crimson-brass plaque (y=26..52)
            Component panicText = Component.translatable("book.wegener.handbook.cover.dont_panic");
            int rawW = Math.max(1, this.font.width(panicText));
            float scale = Math.min(1.55f, 108.0f / rawW);
            float drawW = rawW * scale;
            float drawH = 8.0f * scale;
            float tx = centerX - drawW / 2.0f;
            float ty = bookTop + 26.0f + (27.0f - drawH) / 2.0f + 0.5f;
            gg.pose().pushPose();
            gg.pose().translate(tx, ty, 0.0f);
            gg.pose().scale(scale, scale, 1.0f);
            gg.drawString(this.font, panicText, 1, 1, GOLD_SHADOW, false);
            gg.drawString(this.font, panicText, 0, 0, GOLD_TEXT, false);
            gg.pose().popPose();

            // 6. Lower walnut cartouche: embossed gold-leaf Title, Subtitle & Mostly Harmless rating
            Component title = Component.translatable("book.wegener.handbook.cover.title");
            Component subtitle = Component.translatable("book.wegener.handbook.cover.subtitle");
            Component rating = Component.translatable("book.wegener.handbook.cover.rating");
            drawCenteredFitted(gg, title, centerX, bookTop + 147, 120, COVER_INK_TITLE, COVER_INK_SHADOW);
            drawCenteredFitted(gg, subtitle, centerX, bookTop + 159, 122, COVER_INK_SUB, COVER_INK_SHADOW);
            drawCenteredFitted(gg, rating, centerX, bookTop + 175, 120, COVER_INK_MUTED, COVER_INK_SHADOW);

            // 7. Bottom interactive open prompt (brightens to luminous gold on hover)
            Component openHint = Component.translatable("book.wegener.handbook.cover.open_hint");
            drawCenteredFitted(gg, openHint, centerX, bookTop + 189, 124,
                hoverCover ? COVER_INK_HINT_HI : COVER_INK_HINT, COVER_INK_SHADOW);
        }

        private void renderChapterTabRibbons(GuiGraphics gg, int mouseX, int mouseY) {
            int activeTab = GeologyHandbookMeta.tabIndexForSpread(spread);
            for (ChapterTab tab : GeologyHandbookMeta.CHAPTER_TABS) {
                int i = tab.index();
                int tx = bookLeft + TAB_X;
                int ty = bookTop + TAB_Y0 + i * TAB_STEP;
                boolean extended = (i == activeTab)
                    || inRect(mouseX, mouseY, tx, ty, TAB_W_ACT, TAB_H);
                int u = extended ? 402 : 376;
                int v = 40 + i * 24;
                int w = extended ? TAB_W_ACT : TAB_W_NORM;
                gg.blit(ATLAS, tx, ty, u, v, w, TAB_H, TEX_W, TEX_H);
            }
        }

        private void renderChapterTabIcons(GuiGraphics gg, int mouseX, int mouseY) {
            int activeTab = GeologyHandbookMeta.tabIndexForSpread(spread);
            for (ChapterTab tab : GeologyHandbookMeta.CHAPTER_TABS) {
                int i = tab.index();
                int tx = bookLeft + TAB_X;
                int ty = bookTop + TAB_Y0 + i * TAB_STEP;
                boolean isHover = inRect(mouseX, mouseY, tx, ty, TAB_W_ACT, TAB_H);
                boolean extended = (i == activeTab) || isHover;
                int ix = tx + (extended ? 10 : 7);
                int iy = ty + 4;
                renderScaledItem(gg, tabIcons.get(i), ix, iy, 0.75f);

                if (isHover) {
                    int pStart = tab.spreadStart() * 2 + 1;
                    int pEnd = tab.spreadEnd() * 2 + 2;
                    hoveredTooltip = Component.translatable(
                        "book.wegener.handbook.tab_tooltip",
                        Component.translatable(tab.key()),
                        pStart,
                        pEnd
                    );
                }
            }
        }

        private void renderCornerButtons(GuiGraphics gg, int mouseX, int mouseY) {
            int hx = bookLeft + HOME_X;
            int hy = bookTop + HOME_Y;
            boolean homeHover = inRect(mouseX, mouseY, hx, hy, HOME_W, HOME_H);
            if (spread > 0) {
                gg.blit(ATLAS, hx, hy, homeHover ? 448 : 428, 4, HOME_W, HOME_H, TEX_W, TEX_H);
                if (homeHover) {
                    hoveredTooltip = Component.translatable("book.wegener.handbook.home_hint");
                }
            } else {
                // On Spread 0 (Frontispiece & TOC), spine button flips back to the closed leather cover
                gg.blit(COVER_ATLAS, hx, hy, homeHover ? 216 : 196, 72, HOME_W, HOME_H, COVER_TEX_W, COVER_TEX_H);
                if (homeHover) {
                    hoveredTooltip = Component.translatable("book.wegener.handbook.cover_hint");
                }
            }
            int cx = bookLeft + CLOSE_X;
            int cy = bookTop + CLOSE_Y;
            boolean closeHover = inRect(mouseX, mouseY, cx, cy, CLOSE_S, CLOSE_S);
            gg.blit(ATLAS, cx, cy, closeHover ? 486 : 470, 4, CLOSE_S, CLOSE_S, TEX_W, TEX_H);
            if (closeHover) {
                hoveredTooltip = Component.translatable("book.wegener.handbook.close_hint");
            }
        }

        private void renderPageTurnArrows(GuiGraphics gg, int mouseX, int mouseY) {
            if (spread >= 0) {
                int ax = bookLeft + PREV_X;
                int ay = bookTop + ARROW_Y;
                boolean hover = inRect(mouseX, mouseY, ax, ay, ARROW_W, ARROW_H);
                gg.blit(ATLAS, ax, ay, hover ? 402 : 376, 20, ARROW_W, ARROW_H, TEX_W, TEX_H);
                if (hover && spread == 0) {
                    hoveredTooltip = Component.translatable("book.wegener.handbook.cover_hint");
                }
            }
            if (spread + 1 < GeologyHandbookMeta.SPREAD_COUNT) {
                int ax = bookLeft + NEXT_X;
                int ay = bookTop + ARROW_Y;
                boolean hover = inRect(mouseX, mouseY, ax, ay, ARROW_W, ARROW_H);
                gg.blit(ATLAS, ax, ay, hover ? 402 : 376, 4, ARROW_W, ARROW_H, TEX_W, TEX_H);
            }
        }

        private void renderCoverFrontispiece(GuiGraphics gg, int mouseX, int mouseY) {
            int colX = bookLeft + LEFT_COL_X;
            int centerX = colX + COL_W / 2;

            // 1. Top edition header ("第 42 修订版 · 板块漂移星区")
            Component edition = Component.translatable("book.wegener.handbook.cover.edition");
            drawCenteredNoShadow(gg, edition, centerX, bookTop + 19, INK_MUTED);

            // 2. Embossed red-gold DON'T PANIC / 不要恐慌 plaque (136x28)
            int bannerX = centerX - 68;
            int bannerY = bookTop + 31;
            gg.blit(ATLAS, bannerX, bannerY, 372, 222, 136, 28, TEX_W, TEX_H);

            Component panicText = Component.translatable("book.wegener.handbook.cover.dont_panic");
            int rawW = Math.max(1, this.font.width(panicText));
            float scale = Math.min(1.55f, 118.0f / rawW);
            float drawW = rawW * scale;
            float drawH = 8.0f * scale;
            float tx = centerX - drawW / 2.0f;
            float ty = bannerY + (28.0f - drawH) / 2.0f + 0.5f;
            gg.pose().pushPose();
            gg.pose().translate(tx, ty, 0.0f);
            gg.pose().scale(scale, scale, 1.0f);
            gg.drawString(this.font, panicText, 1, 1, GOLD_SHADOW, false);
            gg.drawString(this.font, panicText, 0, 0, GOLD_TEXT, false);
            gg.pose().popPose();

            // 3. Book title & subtitle
            Component title = Component.translatable("book.wegener.handbook.cover.title");
            Component subtitle = Component.translatable("book.wegener.handbook.cover.subtitle");
            drawCenteredNoShadow(gg, title, centerX, bookTop + 64, INK_TITLE);
            drawCenteredNoShadow(gg, subtitle, centerX, bookTop + 75, INK_SEPIA);

            // Ornamental divider rule
            drawSepiaRule(gg, colX + 8, bookTop + 86, COL_W - 16);

            // 4. Twin brass showcase pedestals: Handbook + Geologist Hammer
            int pedY = bookTop + 91;
            int ped1X = centerX - 32;
            int ped2X = centerX + 8;
            renderPedestalItem(gg, handbookStack, ped1X, pedY, mouseX, mouseY);
            renderPedestalItem(gg, hammerStack, ped2X, pedY, mouseX, mouseY);

            // 5. Playful Hitchhiker's Guide cover preface (page.1)
            String blurb = Language.getInstance().getOrDefault("book.wegener.handbook.page.1");
            List<FormattedCharSequence> lines = this.font.split(Component.literal(blurb), COL_W - 4);
            int ly = bookTop + 120;
            for (int i = 0; i < Math.min(lines.size(), 5); i++) {
                gg.drawString(this.font, lines.get(i), colX + 2, ly + i * LINE_H, INK_DARK, false);
            }

            // 6. Cosmic rating stamp ("词条评级：基本无害")
            int stampY = bookTop + 169;
            gg.fill(colX + 4, stampY, colX + COL_W - 4, stampY + 13, NOTE_BG);
            gg.fill(colX + 4, stampY, colX + 6, stampY + 13, NOTE_BAR);
            gg.fill(colX + COL_W - 6, stampY, colX + COL_W - 4, stampY + 13, NOTE_BAR);
            Component rating = Component.translatable("book.wegener.handbook.cover.rating");
            drawCenteredNoShadow(gg, rating, centerX, stampY + 3, INK_TITLE);

            drawPageNumber(gg, 1, centerX);
        }

        private void renderInteractiveToc(GuiGraphics gg, int mouseX, int mouseY) {
            int colX = bookLeft + RIGHT_COL_X;
            int centerX = colX + COL_W / 2;

            Component header = Component.translatable("book.wegener.handbook.toc.title");
            drawCenteredNoShadow(gg, header, centerX, bookTop + TITLE_Y, INK_TITLE);
            drawSepiaRule(gg, colX, bookTop + RULE_Y, COL_W);

            List<TocEntry> entries = GeologyHandbookMeta.TOC_ENTRIES;
            for (int i = 0; i < entries.size(); i++) {
                TocEntry entry = entries.get(i);
                int ry = bookTop + TOC_Y0 + i * TOC_ROW_H;
                boolean hover = inRect(mouseX, mouseY, colX - 1, ry, COL_W + 2, TOC_ROW_H);
                if (hover) {
                    gg.fill(colX - 1, ry, colX + COL_W + 1, ry + TOC_ROW_H - 1, TOC_HOVER_BG);
                    gg.fill(colX - 1, ry, colX + 1, ry + TOC_ROW_H - 1, TOC_HOVER_BAR);
                    hoveredTooltip = Component.translatable("book.wegener.handbook.jump_hint", entry.targetPage());
                }

                renderScaledItem(gg, tocIcons.get(i), colX + 2, ry, 0.72f);

                Component label = Component.translatable(entry.key());
                String pageTag = "P." + entry.targetPage();
                int pageTagW = this.font.width(pageTag);
                int labelX = colX + 16;
                int maxLabelW = COL_W - 18 - pageTagW - 4;
                String labelStr = label.getString();
                if (this.font.width(labelStr) > maxLabelW) {
                    labelStr = this.font.plainSubstrByWidth(labelStr, Math.max(8, maxLabelW));
                }
                gg.drawString(this.font, labelStr, labelX, ry + 2, hover ? INK_TITLE : INK_DARK, false);

                // Dotted leader between label and page number
                int dotsStart = labelX + this.font.width(labelStr) + 3;
                int dotsEnd = colX + COL_W - pageTagW - 3;
                for (int dx = dotsStart; dx < dotsEnd; dx += 4) {
                    gg.fill(dx, ry + 8, dx + 1, ry + 9, RULE_COL);
                }

                gg.drawString(this.font, pageTag, colX + COL_W - pageTagW - 1, ry + 2,
                    hover ? NOTE_BAR : INK_SEPIA, false);
            }

            // Bottom navigation hint strip
            Component hint = Component.translatable("book.wegener.handbook.toc.hint");
            int hintY = bookTop + 169;
            gg.fill(colX, hintY, colX + COL_W, hintY + 13, NOTE_BG);
            drawCenteredNoShadow(gg, hint, centerX, hintY + 3, INK_SEPIA);

            drawPageNumber(gg, 2, centerX);
        }

        private void renderContentPage(GuiGraphics gg, int page, int colX, int mouseX, int mouseY) {
            int centerX = colX + COL_W / 2;
            String raw = Language.getInstance().getOrDefault("book.wegener.handbook.page." + page);
            int nl = raw.indexOf('\n');
            String titleStr = (nl >= 0) ? raw.substring(0, nl) : raw;
            String bodyStr = (nl >= 0) ? raw.substring(nl + 1) : "";

            // 1. Page title & sepia ornamental divider
            Component titleComp = Component.literal(titleStr);
            if (this.font.width(titleComp) <= COL_W) {
                gg.drawString(this.font, titleComp, colX, bookTop + TITLE_Y, INK_TITLE, false);
            } else {
                String clipped = this.font.plainSubstrByWidth(titleComp.getString(), COL_W);
                gg.drawString(this.font, clipped, colX, bookTop + TITLE_Y, INK_TITLE, false);
            }
            drawSepiaRule(gg, colX, bookTop + RULE_Y, COL_W);

            // 2. Wrapped body text
            List<FormattedCharSequence> bodyLines = this.font.split(Component.literal(bodyStr), COL_W);
            int maxLines = GeologyHandbookMeta.maxBodyLinesForPage(page);
            int drawCount = Math.min(bodyLines.size(), maxLines);
            for (int i = 0; i < drawCount; i++) {
                gg.drawString(this.font, bodyLines.get(i), colX, bookTop + BODY_Y + i * LINE_H, INK_DARK, false);
            }

            // 3. Page-specific visual showcase (3x3 crafting grid, framed specimen plate, or item strip)
            if (page == GeologyHandbookMeta.HAMMER_RECIPE_PAGE) {
                renderHammerCraftingDiagram(gg, colX, bookTop + 94, mouseX, mouseY);
            } else if (page == GeologyHandbookMeta.PEAT_SPECIMEN_PAGE) {
                renderFramedIllustration(gg, page, colX, bookTop + 94);
                renderSpecimenStrip(gg, specimensForPage(page), colX, bookTop + 156, mouseX, mouseY);
            } else if (PAGE_ILLUSTRATIONS.containsKey(page)) {
                renderFramedIllustration(gg, page, colX, bookTop + 102);
            } else {
                List<ItemStack> specs = specimensForPage(page);
                if (!specs.isEmpty()) {
                    renderSpecimenStrip(gg, specs, colX, bookTop + 136, mouseX, mouseY);
                }
            }

            // 4. Playful Hitchhiker's Guide editorial marginalia footer box
            if (GeologyHandbookMeta.hasEditorialNote(page)) {
                renderEditorialNote(gg, page, colX);
            }

            // 5. Page number
            drawPageNumber(gg, page, centerX);
        }

        private void renderFramedIllustration(GuiGraphics gg, int page, int colX, int plateY) {
            ResourceLocation tex = PAGE_ILLUSTRATIONS.get(page);
            if (tex == null) return;
            int fx = colX + (COL_W - (ILLUST_W + 4)) / 2;
            // Warm museum plate double frame
            gg.fill(fx, plateY, fx + ILLUST_W + 4, plateY + ILLUST_H + 4, PLATE_OUTER);
            gg.fill(fx + 1, plateY + 1, fx + ILLUST_W + 3, plateY + ILLUST_H + 3, PLATE_INNER);
            RenderSystem.enableBlend();
            gg.blit(tex, fx + 2, plateY + 2, ILLUST_W, ILLUST_H, 0.0f, 0.0f,
                ILLUST_TEX_W, ILLUST_TEX_H, ILLUST_TEX_W, ILLUST_TEX_H);

            String capKey = "book.wegener.handbook.plate." + page;
            if (Language.getInstance().has(capKey)) {
                Component cap = Component.translatable(capKey);
                drawCenteredNoShadow(gg, cap, colX + COL_W / 2, plateY + ILLUST_H + 6, INK_SEPIA);
            }
        }

        private void renderHammerCraftingDiagram(GuiGraphics gg, int colX, int topY, int mouseX, int mouseY) {
            // Total width: 60 (3x3 grid) + 8 + 20 (arrow) + 8 + 24 (output pedestal) = 120px, centered in 144px
            int startX = colX + (COL_W - 120) / 2;
            gg.blit(ATLAS, startX, topY, 434, 68, 60, 60, TEX_W, TEX_H);

            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) {
                    ItemStack st = hammerRecipeGrid[r * 3 + c];
                    int sx = startX + 3 + c * 19;
                    int sy = topY + 3 + r * 19;
                    if (!st.isEmpty()) {
                        gg.renderItem(st, sx, sy);
                        if (inRect(mouseX, mouseY, sx - 1, sy - 1, 18, 18)) {
                            hoveredItem = st;
                        }
                    }
                }
            }

            // Brass crafting arrow
            gg.blit(ATLAS, startX + 68, topY + 23, 434, 134, 20, 14, TEX_W, TEX_H);

            // Output pedestal + Geologist Hammer
            renderPedestalItem(gg, hammerStack, startX + 96, topY + 18, mouseX, mouseY);
        }

        private void renderSpecimenStrip(GuiGraphics gg, List<ItemStack> items, int colX, int y, int mouseX, int mouseY) {
            int n = items.size();
            if (n == 0) return;
            int slotS = 20;
            int gap = (n >= 7) ? 1 : (n >= 5 ? 6 : 10);
            int totalW = n * slotS + (n - 1) * gap;
            int x0 = colX + (COL_W - totalW) / 2;
            for (int i = 0; i < n; i++) {
                ItemStack st = items.get(i);
                int sx = x0 + i * (slotS + gap);
                boolean hover = inRect(mouseX, mouseY, sx, y, slotS, slotS);
                gg.blit(ATLAS, sx, y, hover ? 456 : 434, 40, slotS, slotS, TEX_W, TEX_H);
                gg.renderItem(st, sx + 2, y + 2);
                if (hover) {
                    hoveredItem = st;
                }
            }
        }

        private void renderPedestalItem(GuiGraphics gg, ItemStack stack, int x, int y, int mouseX, int mouseY) {
            gg.blit(ATLAS, x, y, 480, 40, 24, 24, TEX_W, TEX_H);
            gg.renderItem(stack, x + 4, y + 4);
            if (inRect(mouseX, mouseY, x, y, 24, 24)) {
                hoveredItem = stack;
            }
        }

        private void renderEditorialNote(GuiGraphics gg, int page, int colX) {
            String key = "book.wegener.handbook.note." + page;
            if (!Language.getInstance().has(key)) return;
            String raw = Language.getInstance().getOrDefault(key);
            List<FormattedCharSequence> lines = this.font.split(Component.literal(raw), NOTE_W);
            if (lines.isEmpty()) return;

            int boxY = bookTop + NOTE_BOX_Y;
            gg.fill(colX, boxY, colX + COL_W, boxY + NOTE_BOX_H, NOTE_BG);
            gg.fill(colX, boxY, colX + 2, boxY + NOTE_BOX_H, NOTE_BAR);

            int show = Math.min(lines.size(), 2);
            int textY = (show == 1) ? (boxY + 6) : (boxY + 1);
            for (int i = 0; i < show; i++) {
                gg.drawString(this.font, lines.get(i), colX + 5, textY + i * LINE_H, INK_SEPIA, false);
            }
        }

        private void drawSepiaRule(GuiGraphics gg, int x, int y, int w) {
            gg.fill(x, y, x + w, y + 1, RULE_COL);
            int mid = x + w / 2;
            gg.fill(mid - 3, y, mid + 4, y + 1, RULE_ACCENT);
            gg.fill(mid - 1, y - 1, mid + 2, y + 2, RULE_ACCENT);
        }

        private void drawPageNumber(GuiGraphics gg, int page, int centerX) {
            String num = "— " + page + " —";
            int w = this.font.width(num);
            gg.drawString(this.font, num, centerX - w / 2, bookTop + FOOTER_Y, INK_MUTED, false);
        }

        private void drawCenteredNoShadow(GuiGraphics gg, Component comp, int centerX, int y, int color) {
            int w = this.font.width(comp);
            gg.drawString(this.font, comp, centerX - w / 2, y, color, false);
        }

        private void drawCenteredFitted(GuiGraphics gg, Component comp, int centerX, int y, int maxW,
                                        int color, int shadowColor) {
            int rawW = Math.max(1, this.font.width(comp));
            if (rawW <= maxW) {
                int x = centerX - rawW / 2;
                gg.drawString(this.font, comp, x + 1, y + 1, shadowColor, false);
                gg.drawString(this.font, comp, x, y, color, false);
            } else {
                float s = (float) maxW / rawW;
                float dx = centerX - (rawW * s) / 2.0f;
                float dy = y + (8.0f * (1.0f - s)) / 2.0f;
                gg.pose().pushPose();
                gg.pose().translate(dx, dy, 0.0f);
                gg.pose().scale(s, s, 1.0f);
                gg.drawString(this.font, comp, 1, 1, shadowColor, false);
                gg.drawString(this.font, comp, 0, 0, color, false);
                gg.pose().popPose();
            }
        }

        private void renderScaledItem(GuiGraphics gg, ItemStack stack, int x, int y, float scale) {
            gg.pose().pushPose();
            gg.pose().translate(x, y, 0.0f);
            gg.pose().scale(scale, scale, 1.0f);
            gg.renderItem(stack, 0, 0);
            gg.pose().popPose();
        }

        private List<ItemStack> specimensForPage(int page) {
            return pageSpecimens.getOrDefault(page, List.of());
        }

        private Map<Integer, List<ItemStack>> buildSpecimenMap() {
            return Map.ofEntries(
                Map.entry(6, List.of(
                    new ItemStack(Items.CALCITE),
                    new ItemStack(Items.PACKED_ICE),
                    new ItemStack(Items.POINTED_DRIPSTONE),
                    new ItemStack(Items.WATER_BUCKET)
                )),
                Map.entry(7, List.of(
                    new ItemStack(Items.BRAIN_CORAL),
                    new ItemStack(Items.KELP),
                    new ItemStack(Items.COD),
                    new ItemStack(Items.BLUE_ICE)
                )),
                Map.entry(9, List.of(
                    new ItemStack(Items.SAND),
                    new ItemStack(Items.TURTLE_SCUTE),
                    new ItemStack(Items.OAK_BOAT),
                    new ItemStack(Items.RED_MUSHROOM_BLOCK)
                )),
                Map.entry(11, List.of(
                    new ItemStack(Items.REDSTONE),
                    new ItemStack(Items.AMETHYST_SHARD),
                    new ItemStack(Items.BASALT),
                    new ItemStack(Items.MAGMA_BLOCK)
                )),
                Map.entry(12, List.of(
                    new ItemStack(Items.JUNGLE_LOG),
                    new ItemStack(Items.COCOA_BEANS),
                    new ItemStack(Items.BAMBOO),
                    new ItemStack(Items.MELON_SLICE)
                )),
                Map.entry(13, List.of(
                    new ItemStack(Items.ACACIA_LOG),
                    new ItemStack(Items.SADDLE),
                    new ItemStack(Items.HAY_BLOCK),
                    new ItemStack(Items.TERRACOTTA)
                )),
                Map.entry(15, List.of(
                    new ItemStack(Items.LILY_PAD),
                    new ItemStack(Items.MANGROVE_PROPAGULE),
                    new ItemStack(WegenerBlocks.MARSH_REED.get()),
                    new ItemStack(WegenerBlocks.CATTAIL.get()),
                    new ItemStack(WegenerBlocks.PEAT_BLOCK.get())
                )),
                Map.entry(16, List.of(
                    new ItemStack(Items.WHEAT),
                    new ItemStack(Items.SUNFLOWER),
                    new ItemStack(WegenerBlocks.FEATHER_GRASS.get()),
                    new ItemStack(Items.YELLOW_DYE)
                )),
                Map.entry(17, List.of(
                    new ItemStack(Items.OAK_SAPLING),
                    new ItemStack(Items.BIRCH_SAPLING),
                    new ItemStack(Items.DARK_OAK_SAPLING),
                    new ItemStack(Items.HONEYCOMB)
                )),
                Map.entry(18, List.of(
                    new ItemStack(Items.SPRUCE_LOG),
                    new ItemStack(Items.FERN),
                    new ItemStack(Items.SWEET_BERRIES),
                    new ItemStack(Items.PODZOL)
                )),
                Map.entry(20, List.of(
                    new ItemStack(WegenerBlocks.ARCTIC_LICHEN.get()),
                    new ItemStack(Items.BLUE_ICE),
                    new ItemStack(Items.PACKED_ICE),
                    new ItemStack(Items.SNOWBALL)
                )),
                Map.entry(21, List.of(
                    new ItemStack(Items.CHERRY_SAPLING),
                    new ItemStack(Items.LEATHER_BOOTS),
                    new ItemStack(Items.POWDER_SNOW_BUCKET),
                    new ItemStack(Items.EMERALD_ORE)
                )),
                Map.entry(24, List.of(
                    new ItemStack(Items.GRANITE),
                    new ItemStack(Items.BASALT),
                    new ItemStack(Items.CALCITE),
                    new ItemStack(Items.BLACKSTONE),
                    new ItemStack(Items.STONE_PICKAXE)
                )),
                Map.entry(27, List.of(
                    new ItemStack(Items.RAW_COPPER),
                    new ItemStack(Items.RAW_GOLD),
                    new ItemStack(Items.REDSTONE),
                    new ItemStack(Items.AMETHYST_CLUSTER)
                )),
                Map.entry(28, List.of(
                    new ItemStack(Items.LAPIS_LAZULI),
                    new ItemStack(Items.COAL),
                    new ItemStack(Items.RAW_IRON),
                    new ItemStack(WegenerBlocks.PEAT_BLOCK.get())
                )),
                Map.entry(29, List.of(
                    new ItemStack(WegenerBlocks.ARCTIC_LICHEN.get()),
                    new ItemStack(WegenerBlocks.REINDEER_LICHEN.get()),
                    new ItemStack(WegenerBlocks.FEATHER_GRASS.get()),
                    new ItemStack(WegenerBlocks.COTTONGRASS.get()),
                    new ItemStack(WegenerBlocks.MARSH_REED.get()),
                    new ItemStack(WegenerBlocks.CATTAIL.get()),
                    new ItemStack(WegenerBlocks.PEAT_BLOCK.get())
                )),
                Map.entry(30, List.of(
                    new ItemStack(Items.TROPICAL_FISH),
                    new ItemStack(Items.COD),
                    new ItemStack(Items.SALMON),
                    new ItemStack(Items.FISHING_ROD)
                )),
                Map.entry(31, List.of(
                    new ItemStack(Items.WATER_BUCKET),
                    new ItemStack(Items.LEATHER_BOOTS),
                    new ItemStack(Items.OAK_BOAT),
                    PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE),
                    this.hammerStack
                )),
                Map.entry(32, List.of(
                    this.handbookStack,
                    new ItemStack(Items.COMPASS),
                    new ItemStack(Items.SPYGLASS),
                    new ItemStack(Items.EMERALD)
                )),
                Map.entry(33, List.of(
                    new ItemStack(Items.CLOCK),
                    new ItemStack(Items.SNOWBALL),
                    new ItemStack(Items.ICE),
                    new ItemStack(Items.SUNFLOWER)
                )),
                Map.entry(34, List.of(
                    new ItemStack(Items.GLASS),
                    new ItemStack(Items.LANTERN),
                    new ItemStack(Items.WHEAT),
                    new ItemStack(Items.POTATO),
                    new ItemStack(Items.BONE_MEAL)
                ))
            );
        }

        private void turnToSpread(int target) {
            int clamped = Math.max(GeologyHandbookMeta.COVER_SPREAD,
                Math.min(GeologyHandbookMeta.SPREAD_COUNT - 1, target));
            if (clamped != this.spread) {
                this.spread = clamped;
                lastSpread = clamped;
                Minecraft.getInstance().getSoundManager().play(
                    SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0F));
            }
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return super.mouseClicked(mouseX, mouseY, button);
            }
            int mx = (int) mouseX;
            int my = (int) mouseY;

            // Closed Hardcover Cover interactions
            if (spread == GeologyHandbookMeta.COVER_SPREAD) {
                if (inRect(mx, my, coverLeft + COVER_CLOSE_X, bookTop + CLOSE_Y, CLOSE_S, CLOSE_S)) {
                    this.onClose();
                    return true;
                }
                if (inRect(mx, my, coverLeft + 4, bookTop + 3, 180, 209)
                        || inRect(mx, my, coverLeft + CLASP_X, bookTop + CLASP_Y, CLASP_W, CLASP_H)) {
                    turnToSpread(0);
                    return true;
                }
                return super.mouseClicked(mouseX, mouseY, button);
            }

            // Close button
            if (inRect(mx, my, bookLeft + CLOSE_X, bookTop + CLOSE_Y, CLOSE_S, CLOSE_S)) {
                this.onClose();
                return true;
            }
            // Spine Home/TOC button (on Spread 0, flips back to the closed leather cover)
            if (inRect(mx, my, bookLeft + HOME_X, bookTop + HOME_Y, HOME_W, HOME_H)) {
                turnToSpread(spread > 0 ? 0 : GeologyHandbookMeta.COVER_SPREAD);
                return true;
            }
            // Previous / Next arrows (Previous on Spread 0 closes back to the Front Cover)
            if (inRect(mx, my, bookLeft + PREV_X, bookTop + ARROW_Y, ARROW_W, ARROW_H)) {
                turnToSpread(spread - 1);
                return true;
            }
            if (spread + 1 < GeologyHandbookMeta.SPREAD_COUNT
                    && inRect(mx, my, bookLeft + NEXT_X, bookTop + ARROW_Y, ARROW_W, ARROW_H)) {
                turnToSpread(spread + 1);
                return true;
            }
            // Right-side 7 bookmark ribbon tabs
            for (ChapterTab tab : GeologyHandbookMeta.CHAPTER_TABS) {
                int tx = bookLeft + TAB_X;
                int ty = bookTop + TAB_Y0 + tab.index() * TAB_STEP;
                if (inRect(mx, my, tx, ty, TAB_W_ACT, TAB_H)) {
                    turnToSpread(tab.spreadStart());
                    return true;
                }
            }
            // Interactive TOC rows on Spread 0
            if (spread == 0) {
                int colX = bookLeft + RIGHT_COL_X;
                List<TocEntry> entries = GeologyHandbookMeta.TOC_ENTRIES;
                for (int i = 0; i < entries.size(); i++) {
                    int ry = bookTop + TOC_Y0 + i * TOC_ROW_H;
                    if (inRect(mx, my, colX - 1, ry, COL_W + 2, TOC_ROW_H)) {
                        turnToSpread(entries.get(i).targetSpread());
                        return true;
                    }
                }
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            if (scrollY < 0.0) {
                turnToSpread(spread + 1);
                return true;
            }
            if (scrollY > 0.0) {
                turnToSpread(spread - 1);
                return true;
            }
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_D
                    || keyCode == GLFW.GLFW_KEY_PAGE_DOWN || keyCode == GLFW.GLFW_KEY_SPACE
                    || (spread == GeologyHandbookMeta.COVER_SPREAD
                        && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER))) {
                turnToSpread(spread + 1);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_A
                    || keyCode == GLFW.GLFW_KEY_PAGE_UP) {
                turnToSpread(spread - 1);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_HOME) {
                turnToSpread(spread == 0 ? GeologyHandbookMeta.COVER_SPREAD : 0);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_E) {
                this.onClose();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        private static boolean inRect(int mx, int my, int x, int y, int w, int h) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }
}
