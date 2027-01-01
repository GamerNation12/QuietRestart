package com.quietrestart.client;

import net.minecraft.client.gui.GuiGraphics;

/** Shapes with smooth corners. They are drawn in quarters of a GUI pixel, so they look round at every GUI scale. */
final class Round {
    private static final int FINE = 4;

    private Round() {}

    static void fill(GuiGraphics g, int x, int y, int w, int h, int radius, int color) {
        shape(g, x, y, w, h, radius, color, true);
    }

    /** A filled shape with a thin edge. */
    static void box(GuiGraphics g, int x, int y, int w, int h, int radius, int color, int line) {
        fill(g, x, y, w, h, radius, line);
        g.pose().pushPose();
        g.pose().translate(x + 0.5f, y + 0.5f, 0f);
        g.pose().scale((w - 1f) / w, (h - 1f) / h, 1f);
        fill(g, 0, 0, w, h, radius, color);
        g.pose().popPose();
    }

    /** Covers only the corners, which makes whatever picture is there round. */
    static void corners(GuiGraphics g, int x, int y, int w, int h, int radius, int behind) {
        shape(g, x, y, w, h, radius, behind, false);
    }

    private static void shape(GuiGraphics g, int x, int y, int w, int h, int radius, int color, boolean inside) {
        int fw = w * FINE, fh = h * FINE, r = Math.min(radius * FINE, Math.min(fw, fh) / 2);
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(1f / FINE, 1f / FINE, 1f);
        g.drawManaged(() -> { // all at once, which is much faster
            if (inside) g.fill(0, r, fw, fh - r, color);
            for (int row = 0; row < r; row++) {
                double up = r - row - 0.5;
                int in = (int) Math.round(r - Math.sqrt(r * r - up * up));
                if (inside) {
                    g.fill(in, row, fw - in, row + 1, color);
                    g.fill(in, fh - row - 1, fw - in, fh - row, color);
                } else if (in > 0) {
                    g.fill(0, row, in, row + 1, color);
                    g.fill(fw - in, row, fw, row + 1, color);
                    g.fill(0, fh - row - 1, in, fh - row, color);
                    g.fill(fw - in, fh - row - 1, fw, fh - row, color);
                }
            }
        });
        g.pose().popPose();
    }
}
