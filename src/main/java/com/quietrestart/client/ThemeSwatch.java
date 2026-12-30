package com.quietrestart.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** One square per theme, so picking a theme is a single click. */
class ThemeSwatch extends Button {
    private final Theme swatch;

    ThemeSwatch(int x, int y, int size, Theme swatch) {
        super(x, y, size, size, Component.literal(swatch.displayName + " theme"),
                b -> GuiStyle.setTheme(swatch), DEFAULT_NARRATION);
        this.swatch = swatch;
        setTooltip(Tooltip.create(Component.literal(swatch.displayName)));
    }

    @Override
    public void playDownSound(net.minecraft.client.sounds.SoundManager manager) {
        if (GuiStyle.sounds) super.playDownSound(manager);
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean selected = GuiStyle.theme == swatch;
        int line = selected ? GuiStyle.TEXT : isHoveredOrFocused() ? GuiStyle.SUBTEXT : GuiStyle.theme.line;
        GuiStyle.box(g, getX(), getY(), width, height, swatch.panel, swatch.panel, line);
        g.fill(getX() + 3, getY() + 3, getX() + width - 3, getY() + height - 3, swatch.accent);
    }
}
