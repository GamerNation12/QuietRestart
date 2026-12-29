package com.quietrestart.client;

import net.minecraft.client.gui.GuiGraphics;

import java.util.Random;

/** A single burst of square confetti, played when a vote passes. */
final class Confetti {
    private static final int COUNT = 90;
    private static final float LIFE_SECONDS = 2.2f;
    private static final float GRAVITY = 190f;

    private final long bornAt = System.currentTimeMillis();
    private final float[] vx = new float[COUNT], vy = new float[COUNT], life = new float[COUNT];
    private final int[] size = new int[COUNT], color = new int[COUNT];

    Confetti() {
        Random r = new Random();
        Theme[] themes = Theme.values();
        for (int i = 0; i < COUNT; i++) {
            vx[i] = (r.nextFloat() - 0.5f) * 330f;
            vy[i] = -70f - r.nextFloat() * 150f;
            life[i] = LIFE_SECONDS * (0.6f + 0.4f * r.nextFloat());
            size[i] = 2 + r.nextInt(3);
            color[i] = i % 3 == 0 ? GuiStyle.theme.accent : themes[r.nextInt(themes.length)].accent;
        }
    }

    boolean finished() {
        return System.currentTimeMillis() - bornAt > LIFE_SECONDS * 1000f;
    }

    void draw(GuiGraphics g, int originX, int originY) {
        float t = (System.currentTimeMillis() - bornAt) / 1000f;
        for (int i = 0; i < COUNT; i++) {
            float left = 1f - t / life[i];
            if (left <= 0f) continue;
            int x = originX + Math.round(vx[i] * t);
            int y = originY + Math.round(vy[i] * t + 0.5f * GRAVITY * t * t);
            // Turning over: the height narrows and widens as it falls.
            int h = Math.max(1, Math.round(size[i] * Math.abs((float) Math.cos(t * 9f + i))));
            int alpha = Math.round(255 * Math.min(1f, left * 3f));
            g.fill(x, y, x + size[i], y + h, alpha << 24 | color[i] & 0xFFFFFF);
        }
    }
}
