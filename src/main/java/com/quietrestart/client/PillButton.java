package com.quietrestart.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Custom chamfered button (the console's signature shape): gradient primary
 * with a leading icon, shine sweep and press feedback; ghost secondaries with
 * hover glow; a dedicated close style whose drawn × turns red on hover.
 */
public class PillButton extends Button {

    public enum Style { PRIMARY, GHOST, DANGER_GHOST, CLOSE }

    private final Style style;
    private ResourceLocation icon;
    private boolean checkWhenDisabled;

    public PillButton(int x, int y, int w, int h, Component message, OnPress onPress, Style style) {
        super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
        this.style = style;
    }

    public PillButton setIcon(ResourceLocation icon) {
        this.icon = icon;
        return this;
    }

    public PillButton setCheckWhenDisabled(boolean check) {
        this.checkWhenDisabled = check;
        return this;
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean hovered = isHoveredOrFocused();
        boolean pressed = active && hovered && Minecraft.getInstance().mouseHandler.isLeftPressed();
        // Grow slightly on hover (repo buttons use transform: scale(1.04)); shrink when pressed.
        int grow = (active && hovered) ? 1 : 0;
        int x = getX() - grow, y = getY() - grow, w = width + 2 * grow, h = height + 2 * grow;
        if (pressed) {
            x++; y++; w -= 2; h -= 2;
        }
        int radius = GuiStyle.theme == Theme.OLED ? 0 : h / 2;

        if (style == Style.CLOSE) {
            drawClose(graphics, x, y, w, h, radius, hovered && active);
            return;
        }

        if (!active) {
            GuiStyle.roundedRect(graphics, x, y, w, h, radius, 0xFF232428);
            drawLabel(graphics, x, y, w, h, 0xFF7A7A7A);
            return;
        }

        switch (style) {
            case PRIMARY -> {
                int bg = hovered ? GuiStyle.GREEN_HOVER : GuiStyle.GREEN;
                GuiStyle.roundedRect(graphics, x, y, w, h, radius, bg);
                // Vertical light-to-dark wash for a machined, filled feel.
                int lighter = GuiStyle.lerpRgb(bg & 0xFFFFFF, 0xFFFFFF, 0.20f);
                int darker = GuiStyle.lerpRgb(bg & 0xFFFFFF, 0x000000, 0.14f);
                GuiStyle.verticalGradient(graphics, x + 1, y + 1, w - 2, h - 2,
                        Math.max(0, radius - 1), new int[]{lighter, darker}, 255);
                drawShine(graphics, x, y, w, h, radius);
                drawLabel(graphics, x, y, w, h, GuiStyle.ACCENT_TEXT);
            }
            case GHOST -> {
                int bg = hovered ? GuiStyle.GHOST_HOVER_BG : GuiStyle.GHOST_BG;
                int border = GuiStyle.blendOver(
                        hovered ? GuiStyle.withAlpha(GuiStyle.GREEN, 140) : GuiStyle.GHOST_BORDER, bg & 0xFFFFFF);
                GuiStyle.roundedBox(graphics, x, y, w, h, radius, bg, border, 1);
                if (hovered) {
                    int tickY = y + h / 2 - 4;
                    graphics.fill(x + 6, tickY, x + 8, tickY + 8, GuiStyle.GREEN);
                }
                drawLabel(graphics, x, y, w, h, hovered ? GuiStyle.TEXT : 0xFFB3B3B3);
            }
            case DANGER_GHOST -> {
                int bg = hovered ? 0xFF4A1D20 : GuiStyle.RED_DARK;
                GuiStyle.roundedBox(graphics, x, y, w, h, radius, bg, GuiStyle.RED_BORDER, 1);
                drawLabel(graphics, x, y, w, h, GuiStyle.RED);
            }
            case CLOSE -> { /* handled above */ }
        }
    }

    /** Frosted circular close button with a dotted × that turns red on hover. */
    private void drawClose(GuiGraphics g, int x, int y, int w, int h, int radius, boolean hovered) {
        int bg = hovered ? GuiStyle.RED_DARK : GuiStyle.GHOST_BG;
        int border = hovered ? GuiStyle.RED_BORDER : GuiStyle.GHOST_BORDER;
        GuiStyle.roundedBox(g, x, y, w, h, radius, bg, border, 1);
        int color = hovered ? GuiStyle.RED : GuiStyle.SUBTEXT;
        int cx = x + w / 2, cy = y + h / 2;
        int r = Math.max(2, Math.min(w, h) / 4);
        for (int t = -r; t <= r; t++) {
            g.fill(cx + t - 1, cy + t, cx + t + 1, cy + t + 2, color);
            g.fill(cx + t - 1, cy - t, cx + t + 1, cy - t + 2, color);
        }
    }

    /**
     * Centred label, optionally grouped with a leading icon (primary) or a
     * check mark (disabled state that means "done").
     */
    private void drawLabel(GuiGraphics graphics, int x, int y, int w, int h, int color) {
        var font = Minecraft.getInstance().font;
        String s = getMessage().getString();
        int textW = font.width(s);
        int iconSpace = (icon != null && active) ? 18 : 0;
        int checkSpace = (!active && checkWhenDisabled) ? 12 : 0;
        int totalW = textW + iconSpace + checkSpace;
        int tx = x + w / 2 - totalW / 2;
        int ty = y + (h - 8) / 2;

        if (icon != null && active) {
            int is = 13;
            graphics.blit(icon, tx, y + (h - is) / 2, is, is, 0f, 0f, 32, 32, 32, 32);
            tx += iconSpace;
        }
        if (!active && checkWhenDisabled) {
            drawCheck(graphics, tx + 2, y + h / 2 - 1, color);
            tx += checkSpace;
        }
        graphics.drawString(font, s, tx, ty, color, false);
    }

    /** Small check mark built from dotted diagonal strokes. */
    private void drawCheck(GuiGraphics g, int x, int y, int color) {
        // short stroke down-right, then long stroke up-right
        for (int i = 0; i < 3; i++) {
            g.fill(x + i * 2, y + i, x + i * 2 + 2, y + i + 2, color);
        }
        for (int i = 0; i < 6; i++) {
            g.fill(x + 4 + i * 2, y + 2 - i, x + 4 + i * 2 + 2, y + 3 - i, color);
        }
    }

    /** Slow light sweep across the primary button, repeating every few seconds. */
    private void drawShine(GuiGraphics graphics, int x, int y, int w, int h, int radius) {
        if (w < 40 || h < 12) return;
        long cycleMs = System.currentTimeMillis() % 4200L;
        float sweep = cycleMs / 4200f;
        if (sweep > 0.3f) return; // shine passes during the first 30% of the cycle
        float band = sweep / 0.3f; // 0..1 across the button
        int bandX = x - 24 + (int) (band * (w + 48));
        for (int row = 2; row < h - 2; row += 2) {
            int inset = 0;
            if (radius > 0) {
                int edge = Math.min(row, h - 1 - row);
                if (edge < radius) {
                    inset = radius - (int) Math.sqrt((double) radius * radius
                            - (double) (radius - edge) * (radius - edge));
                }
            }
            int from = Math.max(x + inset, bandX);
            int to = Math.min(x + w - inset, bandX + 16);
            if (to > from) {
                graphics.fill(from, y + row, to, y + row + 2, 0x24FFFFFF);
            }
        }
    }
}
