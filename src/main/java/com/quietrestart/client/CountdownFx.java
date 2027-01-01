package com.quietrestart.client;

import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** How a running countdown or vote looks: its colour, its number and its bar. Shared by the screen and the bar at the top. */
final class CountdownFx {
    static final int LAST = 10; // seconds that each get their own piece of the bar
    private static final int BIG_FROM = 5;
    private static final int AMBER = 0xFFF2B33D;
    private static final float WARN_AT = 30f;
    private static final int SPARKS = 7;

    private CountdownFx() {}

    /** Seconds left, counting smoothly between the server's messages. */
    static float left(S2CStatusPacket s) {
        int seconds = s.restartCountdown() >= 0 ? s.restartCountdown() : s.voteSecondsRemaining();
        return Math.max(0f, seconds - GuiStyle.clamp((System.currentTimeMillis() - QuietRestartClient.lastStatusAt) / 1000f));
    }

    /** From the theme's colour to amber to red as a restart gets closer. */
    static int color(S2CStatusPacket s) {
        int accent = GuiStyle.theme.accent;
        if (s.restartCountdown() < 0) return accent;
        float left = left(s);
        if (left <= LAST) return GuiStyle.mix(AMBER, GuiStyle.DANGER, GuiStyle.clamp(LAST - left));
        return GuiStyle.mix(accent, AMBER, GuiStyle.clamp((WARN_AT - left) / 5f));
    }

    static boolean urgent(S2CStatusPacket s) {
        return s.restartCountdown() >= 0 && s.restartCountdown() <= LAST;
    }

    /** 1 right when a second starts, fading to 0. */
    private static float beat() {
        float since = GuiStyle.clamp((System.currentTimeMillis() - QuietRestartClient.lastStatusAt) / 450f);
        return (1f - since) * (1f - since);
    }

    /** A frame colour that flashes with every one of the last seconds. */
    static int frame(S2CStatusPacket s) {
        return urgent(s) ? GuiStyle.mix(GuiStyle.DANGER_LINE, GuiStyle.DANGER, beat()) : GuiStyle.theme.line;
    }

    /** Digits roll over; in the last seconds the whole number beats instead. */
    static void number(GuiGraphics g, Font font, RollingText rolling, S2CStatusPacket s, String text, int x, int y, int scale, int color) {
        if (!urgent(s)) {
            rolling.draw(g, font, text, x, y, scale, color);
            return;
        }
        float size = scale * (1f + 0.22f * beat());
        centered(g, font, text, x + font.width(text) * scale / 2f, y + 4f * scale, size, GuiStyle.mix(color, GuiStyle.TEXT, beat() * 0.7f));
    }

    private static void centered(GuiGraphics g, Font font, String text, float x, float y, float size, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(size, size, 1f);
        g.pose().translate(-(font.width(text) - 1) / 2f, -3.5f, 0f);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    static void bar(GuiGraphics g, S2CStatusPacket s, int x, int y, int w, int h) {
        float left = left(s);
        int color = color(s);
        if (s.restartCountdown() >= 0 && left <= LAST) {
            pieces(g, left, color, x, y, w, h);
            return;
        }
        g.fill(x, y, x + w, y + h, GuiStyle.theme.button);
        float tip = w * GuiStyle.clamp(left / Math.max(1, s.phaseTotalSeconds()));
        int full = (int) tip, end = x + full;
        g.fill(x, y, end, y + h, color);
        // The last pixel fades out instead of jumping.
        if (full < w) g.fill(end, y, end + 1, y + h, Math.round(255 * (tip - full)) << 24 | color & 0xFFFFFF);

        long now = System.currentTimeMillis();
        int shine = x + Math.round((now % 2600L) / 2600f * (w + 60)) - 30;
        for (int i = 0; i < 24; i++) {
            int px = shine + i;
            if (px < x || px >= end) continue;
            g.fill(px, y, px + 1, y + h, Math.round(110 * (1f - Math.abs(i - 12) / 12f)) << 24 | 0xFFFFFF);
        }
        if (full < 2) return;
        g.fill(end - 2, y, end, y + h, GuiStyle.mix(color, GuiStyle.TEXT, 0.65f));
        for (int i = 0; i < SPARKS; i++) {
            float age = (now / 900f + i / (float) SPARKS) % 1f;
            int sx = end - 1 + Math.round((i * 37 % 11 - 3) * age), sy = y - 1 - Math.round((4 + i * 13 % 7) * age);
            int alpha = Math.round(200 * (1f - age));
            if (alpha > 8 && sx < x + w) g.fill(sx, sy, sx + 1, sy + 1, alpha << 24 | color & 0xFFFFFF);
        }
    }

    /** One piece per second. They fill up first, then go out one by one. */
    private static void pieces(GuiGraphics g, float left, int color, int x, int y, int w, int h) {
        float gone = LAST - left;
        for (int i = 0; i < LAST; i++) {
            int from = x + i * (w + 2) / LAST, to = x + (i + 1) * (w + 2) / LAST - 2;
            g.fill(from, y, to, y + h, GuiStyle.theme.button);
            if (gone < 0.3f && i >= gone / 0.3f * LAST) continue;
            float lit = GuiStyle.clamp(left - i);
            if (lit <= 0f) continue;
            if (lit < 1f) { // this second
                int glow = GuiStyle.mix(color, GuiStyle.TEXT, 0.5f * lit);
                g.fill(from, y, from + Math.round((to - from) * lit), y + h, glow);
            } else g.fill(from, y, to, y + h, color);
        }
    }

    /** The last seconds, large enough to notice while playing. */
    static void big(GuiGraphics g, Font font, S2CStatusPacket s, int screenW, int screenH) {
        int seconds = s.restartCountdown();
        if (seconds < 1 || seconds > BIG_FROM) return;
        float since = GuiStyle.clamp((System.currentTimeMillis() - QuietRestartClient.lastStatusAt) / 1000f);
        float in = GuiStyle.clamp(since / 0.18f), ease = 1f - (1f - in) * (1f - in);
        int alpha = Math.round(230 * ease * GuiStyle.clamp((1f - since) / 0.35f));
        if (alpha < 8) return; // the game draws nearly invisible text as solid
        float size = 11f - 4f * ease, x = screenW / 2f, y = screenH * 0.32f;
        String text = String.valueOf(seconds);
        centered(g, font, text, x + 2f, y + 2f, size, alpha / 2 << 24);
        centered(g, font, text, x, y, size, alpha << 24 | GuiStyle.DANGER & 0xFFFFFF);
    }
}
