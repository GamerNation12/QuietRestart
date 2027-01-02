package com.quietrestart.client;

import com.quietrestart.Updater;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What changed in every version, newest first: a coloured label per section and a card per change.
 * The mod carries its own changelog, and an update that is waiting to load comes with its notes.
 */
final class NotesScreen extends Screen {
    private static final int MAX_WIDTH = 300, PAD = 12, TOP = 56, BOTTOM = 36, LINE = 11;
    private static final int CARD_PAD = 7, GAP = 4, BAR = 6;
    private static final int IMPROVED = 0xFF6CB6FF, FIXED = 0xFFFFB454;
    private static final float ENTER_MS = 260f;
    private static final Pattern MARKUP = Pattern.compile("\\*\\*(.+?)\\*\\*|`(.+?)`|\\[(.+?)]\\(.+?\\)");
    private static final Pattern TITLED = Pattern.compile("^\\*\\*(.+?):?\\*\\*:?\\s*(.*)$");

    private static final int VERSION = 0; // no colour

    /** One change, or without text of its own a section label, or a version's name when it has no colour. */
    private record Block(String label, List<FormattedCharSequence> title, List<FormattedCharSequence> body,
                         int color, int y, int height) {}

    private final Screen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private final List<Block> blocks = new ArrayList<>();
    private final long openedAt = Util.getMillis();
    private int px, py, panelW, panelH, viewH, contentH;
    private double scroll = 0, target = 0;
    private long lastFrameAt = openedAt;

    NotesScreen(Screen parent) {
        super(Component.literal("What's new in QuietRestart"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelW = Math.min(MAX_WIDTH, width - 16);
        readNotes(panelW - PAD * 2 - BAR);
        panelH = Math.min(height - 16, TOP + contentH + BOTTOM);
        viewH = panelH - TOP - BOTTOM;
        px = (width - panelW) / 2;
        py = (height - panelH) / 2;
        scroll = target = Mth.clamp(target, 0, maxScroll());
        addRenderableWidget(new FlatButton(px + PAD, py + panelH - 28, panelW - PAD * 2, 18, "Back",
                FlatButton.Style.PLAIN, b -> onClose()));
    }

    private void readNotes(int cardWidth) {
        blocks.clear();
        contentH = 0;
        int color = GuiStyle.theme.accent, wrap = cardWidth - CARD_PAD * 2 - 2;
        boolean intro = true;
        for (String raw : allNotes().split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty()) continue;
            if (line.startsWith("## ")) {
                intro = false;
                if (!blocks.isEmpty()) contentH += 12;
                color = GuiStyle.theme.accent;
                add(new Block(line.substring(3).strip(), List.of(), List.of(), VERSION, contentH, 11));
                continue;
            }
            if (intro) continue; // the file's own title
            if (line.startsWith("#")) {
                // The game's font has no colour emoji.
                String label = line.replaceAll("[^\\p{L}\\p{N}\\p{Punct} ]", "").replaceFirst("^#+", "").strip();
                color = colorOf(label);
                if (!blocks.isEmpty() && blocks.get(blocks.size() - 1).label == null) contentH += 5;
                add(new Block(label, List.of(), List.of(), color, contentH, 13));
                continue;
            }
            if (line.startsWith("- ") || line.startsWith("* ")) line = line.substring(2).strip();
            Matcher titled = TITLED.matcher(line);
            boolean hasTitle = titled.matches();
            String text = hasTitle ? titled.group(2) : line;
            if (hasTitle && !text.isEmpty()) text = text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
            List<FormattedCharSequence> title = hasTitle ? font.split(styled(titled.group(1)), wrap) : List.of();
            List<FormattedCharSequence> body = text.isEmpty() ? List.of() : font.split(styled(text), wrap);
            int gap = title.isEmpty() || body.isEmpty() ? 0 : 2;
            add(new Block(null, title, body, color, contentH,
                    CARD_PAD * 2 - 3 + (title.size() + body.size()) * LINE + gap));
        }
        if (blocks.isEmpty()) {
            add(new Block(null, List.of(), font.split(Component.literal("There are no notes for this version."), wrap),
                    GuiStyle.theme.line, 0, CARD_PAD * 2 - 3 + LINE));
        }
        contentH -= GAP;
    }

    /** Notes for the version that is waiting, then everything up to the one that is running. */
    private static String allNotes() {
        String notes = "";
        try (InputStream in = NotesScreen.class.getResourceAsStream("/assets/quietrestart/CHANGELOG.md")) {
            if (in != null) notes = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // The page then says there are no notes.
        }
        String ready = Updater.readyVersion();
        if (ready == null) return notes;
        // A release ends with install steps, which are only useful on GitHub.
        return "## " + ready + "\n" + Updater.releaseNotes().split("(?m)^---")[0] + "\n" + notes;
    }

    private void add(Block block) {
        blocks.add(block);
        contentH += block.height + GAP;
    }

    private static int colorOf(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        return l.contains("fix") ? FIXED : l.contains("improve") ? IMPROVED : GuiStyle.theme.accent;
    }

    private static Component styled(String text) {
        Style bright = Style.EMPTY.withColor(GuiStyle.TEXT & 0xFFFFFF);
        Style code = Style.EMPTY.withColor(GuiStyle.theme.accent & 0xFFFFFF);
        MutableComponent out = Component.empty();
        Matcher m = MARKUP.matcher(text);
        int at = 0;
        while (m.find()) {
            out.append(text.substring(at, m.start()));
            if (m.group(1) != null) out.append(Component.literal(m.group(1).replace("`", "")).withStyle(bright));
            else out.append(Component.literal(m.group(2) != null ? m.group(2) : m.group(3)).withStyle(code));
            at = m.end();
        }
        return out.append(text.substring(at));
    }

    private int maxScroll() {
        return Math.max(0, contentH - viewH);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        target = Mth.clamp(target - delta * LINE * 3, 0, maxScroll());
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
        long now = Util.getMillis();
        scroll += (target - scroll) * (1 - Math.exp(-(now - lastFrameAt) / 60.0));
        if (Math.abs(target - scroll) < 0.5) scroll = target;
        lastFrameAt = now;

        renderBackground(g);
        pixels.draw(g, width, height, 1f);
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + panelW - PAD, top = py + TOP, bottom = top + viewH;
        GuiStyle.box(g, px, py, panelW, panelH, t.stageTop, t.panel, t.line);
        GuiStyle.header(g, font, left, py + 8);
        GuiStyle.scaledText(g, font, "What's new", left, py + 31, 2, GuiStyle.TEXT);
        String version = Updater.readyVersion() != null ? Updater.readyVersion() : Updater.currentVersion();
        int badge = font.width(version) + 10;
        GuiStyle.box(g, right - badge, py + 32, badge, 14, t.accent, t.accent, t.accent);
        g.drawString(font, version, right - badge + 5, py + 35, t.onAccent, false);

        g.enableScissor(left, top, right, bottom);
        for (int i = 0; i < blocks.size(); i++) {
            Block b = blocks.get(i);
            float in = Mth.clamp((now - openedAt - Math.min(i, 12) * 45f) / ENTER_MS, 0f, 1f);
            if (in <= 0f) break; // the ones below come later still
            int slide = Math.round((1f - in) * (1f - in) * 26f);
            int y = top + b.y - (int) Math.round(scroll) + slide;
            if (y < bottom && y + b.height > top) drawBlock(g, b, left, right - BAR, y);
        }
        g.disableScissor();

        if (maxScroll() > 0) {
            // Text fades out at an edge that has more behind it.
            int clear = t.panel & 0xFFFFFF;
            if (scroll > 1) g.fillGradient(left, top, right - BAR, top + 10, t.panel, clear);
            if (scroll < maxScroll() - 1) g.fillGradient(left, bottom - 14, right - BAR, bottom, clear, t.panel);
            int bar = Math.max(12, viewH * viewH / contentH);
            int y = top + (int) ((viewH - bar) * scroll / maxScroll());
            g.fill(right - 2, top, right, bottom, t.line);
            g.fill(right - 2, y, right, y + bar, t.accent);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawBlock(GuiGraphics g, Block b, int left, int right, int y) {
        Theme t = GuiStyle.theme;
        if (b.label != null && b.color == VERSION) {
            g.drawString(font, "Version " + b.label, left, y + 1, GuiStyle.TEXT, false);
            String state = b.label.equals(Updater.readyVersion()) ? "Ready to install"
                    : b.label.equals(Updater.currentVersion()) ? "You have this one"
                    : Updater.currentVersion().startsWith(b.label + "-") ? "You have a test version" : "";
            g.drawString(font, state, right - font.width(state), y + 1, t.accent, false);
            return;
        }
        if (b.label != null) {
            int w = font.width(b.label) + 10;
            GuiStyle.box(g, left, y, w, 13, b.color, b.color, b.color);
            g.drawString(font, b.label, left + 5, y + 3, 0xFF101114, false);
            g.fill(left + w + 5, y + 6, right, y + 7, t.line);
            return;
        }
        int fill = GuiStyle.mix(t.panel, t.button, 0.6f);
        GuiStyle.box(g, left, y, right - left, b.height, fill, fill, t.line);
        g.fill(left, y + 1, left + 2, y + b.height - 1, b.color);
        int x = left + CARD_PAD + 2, line = y + CARD_PAD - 1;
        for (var part : b.title) {
            g.drawString(font, part, x, line, GuiStyle.TEXT, false);
            line += LINE;
        }
        if (!b.title.isEmpty()) line += 2;
        for (var part : b.body) {
            g.drawString(font, part, x, line, b.title.isEmpty() ? GuiStyle.TEXT : GuiStyle.SUBTEXT, false);
            line += LINE;
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
