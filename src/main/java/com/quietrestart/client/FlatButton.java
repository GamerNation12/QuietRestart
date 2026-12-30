package com.quietrestart.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Flat, theme-coloured button. */
class FlatButton extends Button {
    enum Style { PRIMARY, PLAIN, DANGER, CLOSE }

    private static final float HOVER_MS = 140f;
    private static final long SHINE_EVERY_MS = 4_500L;
    private static final long SHINE_MS = 700L;

    private Style style;
    private float glow = 0f;
    private long lastFrameAt = 0L;

    FlatButton(int x, int y, int w, int h, String label, Style style, OnPress onPress) {
        super(x, y, w, h, Component.literal(label), onPress, DEFAULT_NARRATION);
        this.style = style;
    }

    void set(String label, Style style, boolean active) {
        if (!getMessage().getString().equals(label)) setMessage(Component.literal(label));
        this.style = style;
        this.active = active;
    }

    @Override
    public void playDownSound(net.minecraft.client.sounds.SoundManager manager) {
        if (GuiStyle.sounds) super.playDownSound(manager);
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Theme t = GuiStyle.theme;
        boolean lit = active && isHoveredOrFocused();
        int x = getX(), y = getY();
        long now = System.currentTimeMillis();
        float step = Math.min(50L, now - lastFrameAt) / HOVER_MS;
        lastFrameAt = now;
        glow = GuiStyle.clamp(glow + (lit ? step : -step));

        if (style == Style.CLOSE) {
            int color = lit ? GuiStyle.TEXT : GuiStyle.SUBTEXT;
            if (lit) GuiStyle.box(g, x, y, width, height, t.button, t.button, t.line);
            int left = x + (width - 7) / 2, top = y + (height - 7) / 2;
            for (int i = 0; i < 7; i++) {
                g.fill(left + i, top + i, left + i + 1, top + i + 1, color);
                g.fill(left + 6 - i, top + i, left + 7 - i, top + i + 1, color);
            }
            return;
        }

        int fill, line, text;
        if (!active) {
            fill = t.panel;
            line = t.line;
            text = GuiStyle.DISABLED_TEXT;
        } else if (style == Style.PRIMARY) {
            fill = GuiStyle.mix(t.accent, GuiStyle.TEXT, 0.18f * glow);
            line = GuiStyle.mix(t.accent, GuiStyle.TEXT, glow);
            text = t.onAccent;
        } else if (style == Style.DANGER) {
            fill = GuiStyle.DANGER_FILL;
            line = GuiStyle.mix(GuiStyle.DANGER_LINE, GuiStyle.DANGER, glow);
            text = GuiStyle.TEXT;
        } else {
            fill = GuiStyle.mix(t.button, t.accent, 0.14f * glow);
            line = GuiStyle.mix(t.line, t.accent, glow);
            text = GuiStyle.TEXT;
        }
        GuiStyle.box(g, x, y, width, height, fill, fill, line);
        if (active && style == Style.PRIMARY) shine(g, x, y, now % SHINE_EVERY_MS);
        var font = Minecraft.getInstance().font;
        String label = GuiStyle.ellipsize(font, getMessage().getString(), width - 6);
        g.drawString(font, label, x + (width - font.width(label) + 1) / 2, y + (height - 7) / 2, text, false);
    }

    /** A slanted band of light that crosses the main button every few seconds. */
    private void shine(GuiGraphics g, int x, int y, long time) {
        if (time > SHINE_MS) return;
        int band = 14;
        int head = Math.round((width + height + band) * (time / (float) SHINE_MS));
        for (int row = 1; row < height - 1; row++) {
            int from = Math.max(1, head - band - row / 2), to = Math.min(width - 1, head - row / 2);
            if (to > from) g.fill(x + from, y + row, x + to, y + row + 1, 0x40FFFFFF);
        }
    }
}
