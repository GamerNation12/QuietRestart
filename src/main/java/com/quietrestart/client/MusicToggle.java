package com.quietrestart.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Four bars that dance while the background music is on. */
class MusicToggle extends Button {
    MusicToggle(int x, int y) {
        super(x, y, 14, 12, Component.empty(), b -> {
            GuiStyle.setMusic(!GuiStyle.music);
            if (GuiStyle.music) ScreenMusic.start(); else ScreenMusic.fadeOut();
            ((MusicToggle) b).describe();
        }, DEFAULT_NARRATION);
        describe();
    }

    private void describe() {
        Component label = Component.literal(GuiStyle.music ? "Music on" : "Music off");
        setMessage(label);
        setTooltip(Tooltip.create(label));
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int color = isHoveredOrFocused() ? GuiStyle.TEXT : GuiStyle.music ? GuiStyle.theme.accent : GuiStyle.SUBTEXT;
        long now = System.currentTimeMillis();
        for (int i = 0; i < 4; i++) {
            int h = GuiStyle.music
                    ? 2 + (int) Math.round(Math.abs(Math.sin(now / (260.0 + i * 55) + i * 1.7)) * 7) : 2;
            int x = getX() + 1 + i * 3;
            g.fill(x, getY() + 11 - h, x + 2, getY() + 11, color);
        }
    }
}
