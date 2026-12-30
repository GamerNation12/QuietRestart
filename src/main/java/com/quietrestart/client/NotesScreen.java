package com.quietrestart.client;

import com.quietrestart.Updater;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The new version's release notes, in the style of the settings page. */
final class NotesScreen extends Screen {
    private static final int WIDTH = 250, PAD = 12, TOP = 48, LINE = 11;
    private static final Pattern MARKUP = Pattern.compile("\\*\\*(.+?)\\*\\*|`(.+?)`|\\[(.+?)]\\(.+?\\)");

    private record Row(FormattedCharSequence text, int indent, int color) {}

    private final Screen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private final List<Row> rows = new ArrayList<>();
    private int px, py, panelH, viewH;
    private double scroll = 0;

    NotesScreen(Screen parent) {
        super(Component.literal("What's new in QuietRestart"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        readNotes(WIDTH - PAD * 2 - 6);
        panelH = Math.min(height - 16, TOP + rows.size() * LINE + 36);
        viewH = panelH - TOP - 36;
        px = (width - WIDTH) / 2;
        py = (height - panelH) / 2;
        scroll = Mth.clamp(scroll, 0, maxScroll());
        addRenderableWidget(new FlatButton(px + PAD, py + panelH - 28, WIDTH - PAD * 2, 18, "Back",
                FlatButton.Style.PLAIN, b -> onClose()));
    }

    private void readNotes(int wrap) {
        rows.clear();
        for (String raw : Updater.releaseNotes().split("\\R")) {
            String line = raw.strip();
            if (line.startsWith("---")) break; // install steps, only useful on GitHub
            if (line.isEmpty()) continue;
            if (line.startsWith("#")) {
                // The game's font has no colour emoji.
                String title = line.replaceAll("[^\\p{L}\\p{N}\\p{Punct} ]", "").replaceFirst("^#+", "").strip();
                if (!rows.isEmpty()) rows.add(new Row(FormattedCharSequence.EMPTY, 0, 0));
                rows.add(new Row(Component.literal(title).getVisualOrderText(), 0, GuiStyle.theme.accent));
                continue;
            }
            boolean bullet = line.startsWith("- ") || line.startsWith("* ");
            int indent = bullet ? 8 : 0;
            boolean first = true;
            for (var part : font.split(styled(bullet ? line.substring(2) : line), wrap - indent)) {
                if (bullet && first) {
                    rows.add(new Row(FormattedCharSequence.composite(
                            Component.literal("- ").getVisualOrderText(), part), indent - font.width("- "), GuiStyle.TEXT));
                } else {
                    rows.add(new Row(part, indent, GuiStyle.TEXT));
                }
                first = false;
            }
        }
        if (rows.isEmpty()) {
            rows.add(new Row(Component.literal("There are no notes for this version.").getVisualOrderText(),
                    0, GuiStyle.SUBTEXT));
        }
    }

    private static Component styled(String text) {
        MutableComponent out = Component.empty();
        Matcher m = MARKUP.matcher(text);
        int at = 0;
        while (m.find()) {
            out.append(text.substring(at, m.start()));
            if (m.group(1) != null) out.append(Component.literal(m.group(1).replace("`", "")).withStyle(ChatFormatting.BOLD));
            else out.append(m.group(2) != null ? m.group(2) : m.group(3));
            at = m.end();
        }
        return out.append(text.substring(at));
    }

    private int maxScroll() {
        return Math.max(0, rows.size() * LINE - viewH);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        scroll = Mth.clamp(scroll - delta * LINE * 2, 0, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == 264 || key == 265) { // down, up
            return mouseScrolled(0, 0, key == 265 ? 1 : -1);
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        pixels.draw(g, width, height, 1f);
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + WIDTH - PAD, top = py + TOP;
        GuiStyle.box(g, px, py, WIDTH, panelH, t.panel, t.panel, t.line);
        GuiStyle.header(g, font, left, py + 8);
        g.drawString(font, "What's new in " + Updater.readyVersion(), left, py + 32, GuiStyle.TEXT, false);

        g.enableScissor(left, top, right, top + viewH);
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int y = top + i * LINE - (int) scroll;
            if (y > top - LINE && y < top + viewH) g.drawString(font, row.text, left + row.indent, y, row.color, false);
        }
        g.disableScissor();
        if (maxScroll() > 0) {
            int bar = Math.max(12, viewH * viewH / (rows.size() * LINE));
            int y = top + (int) ((viewH - bar) * scroll / maxScroll());
            g.fill(right - 2, top, right, top + viewH, t.line);
            g.fill(right - 2, y, right, y + bar, t.accent);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
