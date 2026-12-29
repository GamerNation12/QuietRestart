package com.quietrestart.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Design tokens + primitives, driven by the active {@link Theme}
 * (Spicetify-style: near-black panels, hairline borders, rounded corners,
 * green pill buttons). Colors are mutable fields updated by {@link #applyTheme}.
 */
final class GuiStyle {
    private GuiStyle() {}

    // Surfaces
    static int PANEL_BG;
    static int PANEL_BORDER;
    static int PANEL_RADIUS;
    static final int CARD_BG = 0xFF14161A;
    static final int DIVIDER = 0x14FFFFFF;
    static final int SHADOW = 0xB3000000;

    // Text (fixed across themes)
    static final int TEXT = 0xFFF8FAFC;
    static final int SUBTEXT = 0xFF94A3B8;
    static final int FAINT = 0xFF5E6B7A;

    // Accent (named GREEN* for continuity; follows the active theme)
    static int GREEN;
    static int GREEN_HOVER;
    static int ACCENT_TEXT;
    static int GREEN_TINT;
    static int GREEN_BADGE_BG;
    static int GREEN_BADGE_BORDER;

    // Ghost/pill surfaces
    static int GHOST_BG;
    static int GHOST_HOVER_BG;
    static int GHOST_BORDER;

    // HUD toast background
    static int HUD_BG;

    // Panel gradient stops (top -> bottom), per theme
    static int[] PANEL_GRADIENT;

    /** Opaque version of PANEL_BG composited over near-black (no translucency surprises). */
    static int PANEL_BG_SOLID;

    // Danger (repo error tokens, fixed)
    static final int RED = 0xFFF87171;
    static final int RED_DARK = 0xFF3A1518;
    static final int RED_BORDER = 0xFF6E2B30;

    static Theme theme = Theme.SPOTIFY;
    private static boolean loaded = false;

    static {
        applyTheme(Theme.SPOTIFY); // sane defaults until the saved theme loads
    }

    static void applyTheme(Theme t) {
        theme = t;
        PANEL_BG = t.panelBg;
        PANEL_BORDER = t.panelBorder;
        PANEL_RADIUS = t.panelRadius;
        GREEN = t.accent;
        GREEN_HOVER = t.accentHover;
        ACCENT_TEXT = t.accentText;
        GREEN_TINT = withAlpha(t.accent, 0x26); // rgba(accent, 0.15)
        GREEN_BADGE_BG = t.badgeBg;
        GREEN_BADGE_BORDER = t.badgeBorder;
        GHOST_BG = t.ghostBg;
        GHOST_HOVER_BG = t.ghostHoverBg;
        GHOST_BORDER = t.ghostBorder;
        HUD_BG = t.hudBg;
        PANEL_BG_SOLID = blendOver(t.panelBg, 0x0C0D10);
        PANEL_GRADIENT = switch (t) {
            case SPOTIFY -> new int[]{0x191B21, 0x101114};
            case FLUENT -> new int[]{0x2A2C31, 0x1B1C1F};
            case AURORA -> new int[]{0x1F005C, 0x870160, 0xAC255E, 0xF39060};
            case OLED -> new int[]{0x0A0A0A, 0x000000};
        };
    }

    static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        Theme chosen = Theme.SPOTIFY;
        try {
            Path p = configPath();
            if (Files.exists(p)) {
                Properties props = new Properties();
                try (var in = Files.newInputStream(p)) {
                    props.load(in);
                }
                String name = props.getProperty("theme");
                if (name != null) chosen = Theme.valueOf(name.trim().toUpperCase());
            }
        } catch (Exception ignored) {
            chosen = Theme.SPOTIFY;
        }
        applyTheme(chosen);
    }

    static Theme cycleTheme() {
        ensureLoaded();
        Theme[] values = Theme.values();
        applyTheme(values[(theme.ordinal() + 1) % values.length]);
        save();
        return theme;
    }

    private static void save() {
        try {
            Path p = configPath();
            Files.createDirectories(p.getParent());
            Properties props = new Properties();
            props.setProperty("theme", theme.name());
            try (var out = Files.newOutputStream(p)) {
                props.store(out, "QuietRestart client settings");
            }
        } catch (Exception ignored) {
            // Non-fatal: theme just won't persist.
        }
    }

    private static Path configPath() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-client.properties");
    }

    /** Filled rounded rectangle. Radius is clamped to half the smaller side. */
    static void roundedRect(GuiGraphics g, int x, int y, int w, int h, int r, int color) {
        if (w <= 0 || h <= 0) return;
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        if (r == 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        g.fill(x, y + r, x + w, y + h - r, color);
        g.fill(x + r, y, x + w - r, y + h, color);
        for (int dy = 0; dy < r; dy++) {
            int inset = r - (int) Math.sqrt((double) r * r - (double) (r - dy) * (r - dy));
            g.fill(x + inset, y + dy, x + w - inset, y + dy + 1, color);
            g.fill(x + inset, y + h - 1 - dy, x + w - inset, y + h - dy, color);
        }
    }

    /** Bordered rounded rect: border color shell with the fill inset by {@code border} px. */
    static void roundedBox(GuiGraphics g, int x, int y, int w, int h, int r, int fill, int borderColor, int border) {
        roundedRect(g, x, y, w, h, r, borderColor);
        roundedRect(g, x + border, y + border, w - 2 * border, h - 2 * border, Math.max(0, r - border), fill);
    }

    /**
     * Asymmetric chamfered rectangle (top-right and bottom-left corners cut) —
     * the console's signature shape, deliberately unlike rounded web cards.
     */
    static void chamferRect(GuiGraphics g, int x, int y, int w, int h, int cut, int color) {
        if (w <= 0 || h <= 0) return;
        cut = Math.max(0, Math.min(cut, Math.min(w, h) / 2));
        if (cut == 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        g.fill(x, y + cut, x + w, y + h - cut, color);
        for (int row = 0; row < cut; row++) {
            // top-right chamfer: right edge steps out as we go down
            g.fill(x, y + row, x + w - (cut - row), y + row + 1, color);
            // bottom-left chamfer: left edge steps in as we go up
            g.fill(x + (cut - row), y + h - 1 - row, x + w, y + h - row, color);
        }
    }

    static void chamferBox(GuiGraphics g, int x, int y, int w, int h, int cut, int fill, int borderColor, int border) {
        chamferRect(g, x, y, w, h, cut, borderColor);
        chamferRect(g, x + border, y + border, w - 2 * border, h - 2 * border, Math.max(0, cut - border), fill);
    }

    /** Vertical gradient clipped to the chamfer shape (for the panel wash). */
    static void verticalGradientChamfer(GuiGraphics g, int x, int y, int w, int h, int cut, int[] stopsRgb, int alpha) {
        if (w <= 0 || h <= 0 || stopsRgb.length == 0) return;
        cut = Math.max(0, Math.min(cut, Math.min(w, h) / 2));
        for (int row = 0; row < h; row += 2) {
            int leftInset = 0, rightInset = 0;
            if (row < cut) rightInset = cut - row;
            if (h - 1 - row < cut) leftInset = cut - (h - 1 - row);
            float t = h <= 1 ? 0f : row / (float) (h - 1);
            int seg = Math.min(stopsRgb.length - 2, (int) (t * (stopsRgb.length - 1)));
            float lt = stopsRgb.length == 1 ? 0f : t * (stopsRgb.length - 1) - seg;
            int c = withAlpha(lerpRgb(stopsRgb[seg], stopsRgb[Math.min(stopsRgb.length - 1, seg + 1)], lt), alpha);
            g.fill(x + leftInset, y + row, x + w - rightInset, Math.min(y + h, y + row + 2), c);
        }
    }

    /** Pill progress bar with a lighter top highlight on the fill (subtle fake gradient). */
    static void progressBar(GuiGraphics g, int x, int y, int w, int h, float ratio, int fillColor) {
        roundedRect(g, x, y, w, h, h / 2, 0xFF26282E);
        int fw = Math.max(0, Math.round(w * clamp(ratio)));
        if (fw >= h) {
            roundedRect(g, x, y, fw, h, h / 2, fillColor);
            if (h >= 4) g.fill(x + h / 2, y + 1, x + fw - h / 2, y + 2, withAlpha(fillColor, 110));
        } else if (fw > 0) {
            roundedRect(g, x, y, fw, h, fw / 2, fillColor);
        }
    }

    /** Aurora theme backdrop: the repo's sunset gradient, faded over the panel. */
    static void auroraGradient(GuiGraphics g, int x, int y, int w, int h, int radius) {
        int[][] stops = {{0x1F, 0x00, 0x5C}, {0x87, 0x01, 0x60}, {0xAC, 0x25, 0x5E}, {0xF3, 0x90, 0x60}};
        int inset = Math.max(1, radius);
        for (int row = 0; row < h - 2 * inset; row += 4) {
            float t = row / (float) Math.max(1, h - 2 * inset);
            int seg = Math.min(stops.length - 2, (int) (t * (stops.length - 1)));
            float lt = t * (stops.length - 1) - seg;
            int c = 0;
            for (int ch = 0; ch < 3; ch++) {
                int v = (int) Math.round(stops[seg][ch] * (1 - lt) + stops[seg + 1][ch] * lt);
                c |= v << (16 - 8 * ch);
            }
            g.fill(x + 1, y + inset + row, x + w - 1, Math.min(y + h - inset, y + inset + row + 4),
                    withAlpha(c, 0x59));
        }
    }

    /** Vertical multi-stop gradient clipped to a rounded rect (rows are corner-inset). */
    static void verticalGradient(GuiGraphics g, int x, int y, int w, int h, int radius, int[] stopsRgb, int alpha) {
        if (w <= 0 || h <= 0 || stopsRgb.length == 0) return;
        int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        for (int row = 0; row < h; row += 2) {
            int inset = 0;
            int dyTop = row;
            int dyBot = h - 1 - row;
            int dy = Math.min(dyTop, dyBot);
            if (dy < r) {
                inset = r - (int) Math.sqrt((double) r * r - (double) (r - dy) * (r - dy));
            }
            float t = h <= 1 ? 0f : row / (float) (h - 1);
            int seg = Math.min(stopsRgb.length - 2, (int) (t * (stopsRgb.length - 1)));
            float lt = stopsRgb.length == 1 ? 0f : t * (stopsRgb.length - 1) - seg;
            int c1 = stopsRgb[seg];
            int c2 = stopsRgb[Math.min(stopsRgb.length - 1, seg + 1)];
            int color = withAlpha(lerpRgb(c1, c2, lt), alpha);
            g.fill(x + inset, y + row, x + w - inset, Math.min(y + h, y + row + 2), color);
        }
    }

    static int lerpRgb(int c1, int c2, float t) {
        int r = (int) Math.round(((c1 >> 16) & 255) * (1 - t) + ((c2 >> 16) & 255) * t);
        int gg = (int) Math.round(((c1 >> 8) & 255) * (1 - t) + ((c2 >> 8) & 255) * t);
        int b = (int) Math.round((c1 & 255) * (1 - t) + (c2 & 255) * t);
        return (r << 16) | (gg << 8) | b;
    }

    static float easeOutCubic(float t) {
        float inv = 1f - clamp(t);
        return 1f - inv * inv * inv;
    }

    /** easeOutBack: overshoots past 1 before settling (springy entrances). */
    static float easeOutBack(float t) {
        t = clamp(t);
        float c1 = 1.70158f;
        float c3 = c1 + 1f;
        float inv = 1f - t;
        return 1f + c3 * inv * inv * inv + c1 * inv * inv;
    }

    /** Opaque colour of a translucent foreground composited over a background RGB. */
    static int blendOver(int fgArgb, int bgRgb) {
        float a = (fgArgb >>> 24) / 255f;
        int r = Math.round(((fgArgb >> 16) & 255) * a + ((bgRgb >> 16) & 255) * (1f - a));
        int g = Math.round(((fgArgb >> 8) & 255) * a + ((bgRgb >> 8) & 255) * (1f - a));
        int b = Math.round((fgArgb & 255) * a + (bgRgb & 255) * (1f - a));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }

    static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
