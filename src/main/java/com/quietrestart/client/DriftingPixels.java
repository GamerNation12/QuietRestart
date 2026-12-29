package com.quietrestart.client;

import net.minecraft.client.gui.GuiGraphics;

import java.util.Random;

/** Slow accent-coloured pixels rising behind the panel. */
final class DriftingPixels {
    private static final int COUNT = 46;

    private final float[] x = new float[COUNT], start = new float[COUNT], speed = new float[COUNT];
    private final long bornAt = System.currentTimeMillis();

    DriftingPixels() {
        Random r = new Random();
        for (int i = 0; i < COUNT; i++) {
            x[i] = r.nextFloat();
            start[i] = r.nextFloat();
            speed[i] = 0.03f + r.nextFloat() * 0.05f; // screens per second
        }
    }

    void draw(GuiGraphics g, int width, int height, float strength) {
        float t = (System.currentTimeMillis() - bornAt) / 1000f;
        for (int i = 0; i < COUNT; i++) {
            float rise = (start[i] + t * speed[i]) % 1f;
            float glow = (float) Math.sin(rise * Math.PI); // fades in at the bottom, out at the top
            int size = 1 + i % 3;
            int px = Math.round(x[i] * width + (float) Math.sin(t * 0.6f + i) * 6f);
            int py = Math.round((1f - rise) * height);
            int alpha = Math.round((60 + i % 3 * 35) * glow * strength);
            if (alpha > 3) g.fill(px, py, px + size, py + size, alpha << 24 | GuiStyle.theme.accent & 0xFFFFFF);
        }
    }
}
