package com.quietrestart.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** Large text whose changed characters roll upwards, like a flip counter. */
final class RollingText {
    private static final float ROLL_MS = 260f;

    private String current = "";
    private String previous = "";
    private long changedAt = 0L;

    void draw(GuiGraphics g, Font font, String text, int x, int y, int scale, int color) {
        long now = System.currentTimeMillis();
        if (!text.equals(current)) {
            previous = current;
            current = text;
            changedAt = now;
        }
        float t = GuiStyle.clamp((now - changedAt) / ROLL_MS);
        if (t >= 1f || previous.length() != current.length()) {
            GuiStyle.scaledText(g, font, text, x, y, scale, color);
            return;
        }
        float ease = 1f - (1f - t) * (1f - t) * (1f - t);
        int travel = 9 * scale;
        g.enableScissor(x, y - 1, x + font.width(text) * scale, y + 8 * scale);
        int cx = x;
        for (int i = 0; i < text.length(); i++) {
            String now1 = text.substring(i, i + 1), old = previous.substring(i, i + 1);
            if (now1.equals(old)) {
                GuiStyle.scaledText(g, font, now1, cx, y, scale, color);
            } else {
                int up = Math.round(travel * ease);
                GuiStyle.scaledText(g, font, old, cx, y - up, scale, color);
                GuiStyle.scaledText(g, font, now1, cx, y + travel - up, scale, color);
            }
            cx += font.width(now1) * scale;
        }
        g.disableScissor();
    }
}
