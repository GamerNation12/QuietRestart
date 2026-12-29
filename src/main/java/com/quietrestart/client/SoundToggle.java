package com.quietrestart.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Speaker icon that mutes QuietRestart's own sounds. */
class SoundToggle extends Button {
    SoundToggle(int x, int y) {
        super(x, y, 14, 12, Component.empty(), b -> {
            GuiStyle.setSounds(!GuiStyle.sounds);
            ((SoundToggle) b).describe();
        }, DEFAULT_NARRATION);
        describe();
    }

    private void describe() {
        Component label = Component.literal(GuiStyle.sounds ? "Sounds on" : "Sounds off");
        setMessage(label);
        setTooltip(Tooltip.create(label));
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int c = isHoveredOrFocused() ? GuiStyle.TEXT : GuiStyle.SUBTEXT;
        int x = getX() + 1, y = getY() + 2;
        g.fill(x, y + 3, x + 2, y + 6, c);
        g.fill(x + 2, y + 2, x + 3, y + 7, c);
        g.fill(x + 3, y + 1, x + 4, y + 8, c);
        g.fill(x + 4, y, x + 5, y + 9, c);
        if (GuiStyle.sounds) {
            g.fill(x + 7, y + 3, x + 8, y + 6, c);
            g.fill(x + 9, y + 1, x + 10, y + 8, c);
        } else {
            for (int i = 0; i < 5; i++) {
                g.fill(x + 7 + i, y + 2 + i, x + 8 + i, y + 3 + i, GuiStyle.DANGER);
                g.fill(x + 11 - i, y + 2 + i, x + 12 - i, y + 3 + i, GuiStyle.DANGER);
            }
        }
    }
}
