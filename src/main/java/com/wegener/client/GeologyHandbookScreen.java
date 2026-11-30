package com.wegener.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wegener.item.GeologyHandbookMeta;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;

/**
 * 《魏格纳地质手册》客户端原生书页界面封装，按当前语言动态读取 32 页本土化图文章节，
 * 支持目录点击跳转与章节页底部地质示意图渲染。
 */
public final class GeologyHandbookScreen {

    public static final int PAGE_COUNT = GeologyHandbookMeta.PAGE_COUNT;
    private static final Pattern TOC_PAGE_PATTERN = Pattern.compile("(?:第|P\\.)(\\d+)(?:页)?");
    private static final int ILLUST_W = 112;
    private static final int ILLUST_H = 32;
    private static final int ILLUST_TEX_W = 224;
    private static final int ILLUST_TEX_H = 64;
    private static final int ILLUST_Y = 124;

    private static final Map<Integer, ResourceLocation> PAGE_ILLUSTRATIONS = GeologyHandbookMeta.ILLUSTRATION_PATHS.entrySet().stream()
        .collect(java.util.stream.Collectors.toUnmodifiableMap(
            Map.Entry::getKey,
            e -> ResourceLocation.fromNamespaceAndPath("wegener", e.getValue())));

    private GeologyHandbookScreen() {}

    public static boolean hasIllustration(int page) {
        return GeologyHandbookMeta.hasIllustration(page);
    }

    public static String illustrationPath(int page) {
        return GeologyHandbookMeta.illustrationPath(page);
    }

    public static void open() {
        List<Component> pages = new ArrayList<>(PAGE_COUNT);
        for (int i = 1; i <= PAGE_COUNT; i++) {
            pages.add(buildPage(i));
        }
        Minecraft.getInstance().setScreen(new IllustratedBookScreen(new BookViewScreen.BookAccess(pages)));
    }

    private static final class IllustratedBookScreen extends BookViewScreen {
        private int activePage = 0;

        private IllustratedBookScreen(BookAccess access) {
            super(access);
        }

        @Override
        public boolean setPage(int page) {
            boolean ok = super.setPage(page);
            if (ok) {
                this.activePage = page;
            }
            return ok;
        }

        @Override
        protected boolean forcePage(int page) {
            boolean ok = super.forcePage(page);
            if (ok) {
                this.activePage = page;
            }
            return ok;
        }

        @Override
        protected void pageBack() {
            super.pageBack();
            if (this.activePage > 0) {
                this.activePage--;
            }
        }

        @Override
        protected void pageForward() {
            super.pageForward();
            if (this.activePage + 1 < PAGE_COUNT) {
                this.activePage++;
            }
        }

        @Override
        public void renderBackground(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
            super.renderBackground(gg, mouseX, mouseY, partialTick);
            ResourceLocation tex = PAGE_ILLUSTRATIONS.get(this.activePage + 1);
            if (tex != null) {
                int x = (this.width - IMAGE_WIDTH) / 2 + 37;
                RenderSystem.enableBlend();
                gg.blit(tex, x, ILLUST_Y, ILLUST_W, ILLUST_H, 0.0f, 0.0f, ILLUST_TEX_W, ILLUST_TEX_H, ILLUST_TEX_W, ILLUST_TEX_H);
            }
        }
    }

    private static Component buildPage(int page) {
        String key = "book.wegener.handbook.page." + page;
        if (page > 2) {
            return Component.translatable(key);
        }
        String raw = Language.getInstance().getOrDefault(key);
        String[] lines = raw.split("\n", -1);
        MutableComponent out = Component.empty();
        for (int idx = 0; idx < lines.length; idx++) {
            if (idx > 0) {
                out.append(Component.literal("\n"));
            }
            String line = lines[idx];
            Matcher m = TOC_PAGE_PATTERN.matcher(line);
            List<int[]> matches = new ArrayList<>();
            while (m.find()) {
                int targetPage = Integer.parseInt(m.group(1));
                if (targetPage >= 1 && targetPage <= PAGE_COUNT) {
                    matches.add(new int[]{m.start(), targetPage});
                }
            }
            if (matches.isEmpty()) {
                out.append(Component.literal(line));
                continue;
            }
            // 一行含多个“P.XX 条目”时，按各自起始位置分段赋予对应跳转页码（回溯到前缀颜色码 §x）
            int[] segStarts = new int[matches.size()];
            for (int mi = 0; mi < matches.size(); mi++) {
                int s = matches.get(mi)[0];
                if (s >= 2 && line.charAt(s - 2) == '§') {
                    s -= 2;
                }
                segStarts[mi] = s;
            }
            if (segStarts[0] > 0) {
                out.append(Component.literal(line.substring(0, segStarts[0])));
            }
            for (int mi = 0; mi < matches.size(); mi++) {
                int segEnd = (mi + 1 < matches.size()) ? segStarts[mi + 1] : line.length();
                String segText = line.substring(segStarts[mi], segEnd);
                String targetStr = Integer.toString(matches.get(mi)[1]);
                Style linkStyle = Style.EMPTY
                    .withClickEvent(new ClickEvent(ClickEvent.Action.CHANGE_PAGE, targetStr))
                    .withHoverEvent(new HoverEvent(
                        HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("book.wegener.handbook.jump_hint", targetStr)));
                out.append(Component.literal(segText).setStyle(linkStyle));
            }
        }
        return out;
    }
}
