package com.quietrestart.client;

/**
 * UI themes, mirroring the theme set in the Spicetify extensions
 * (Spotify / Fluent / Aurora / OLED).
 */
public enum Theme {
    SPOTIFY("Spotify",
            0xE6121212, 0x1FFFFFFF, 12,
            0xFF1ED760, 0xFF1FDF64, 0xFF000000,
            0xFF12271A, 0xFF2F6B45,
            0xFF1C1D20, 0xFF2A2C30, 0x2EFFFFFF,
            0xEB14161A, false),
    FLUENT("Fluent",
            0xE61E1E1E, 0x33FFFFFF, 8,
            0xFF60CDFF, 0xFF7AD6FF, 0xFF000000,
            0xFF122A38, 0xFF2C5A75,
            0xFF242628, 0xFF323537, 0x2EFFFFFF,
            0xEB1E1E1E, false),
    AURORA("Aurora",
            0xF2140A2E, 0x4DFF7A9E, 14,
            0xFFFF6B9D, 0xFFFF8AB5, 0xFF000000,
            0xFF3A1430, 0xFF7A2C56,
            0xFF241040, 0xFF341A54, 0x40FFFFFF,
            0xEB1E0B38, true),
    OLED("OLED",
            0xFF000000, 0xFF555555, 0,
            0xFFFFFFFF, 0xFFCCCCCC, 0xFF000000,
            0xFF1A1A1A, 0xFF555555,
            0xFF000000, 0xFF1A1A1A, 0xFF555555,
            0xEB000000, false);

    public final String displayName;
    public final int panelBg;
    public final int panelBorder;
    public final int panelRadius;
    public final int accent;
    public final int accentHover;
    public final int accentText;
    public final int badgeBg;
    public final int badgeBorder;
    public final int ghostBg;
    public final int ghostHoverBg;
    public final int ghostBorder;
    public final int hudBg;
    public final boolean auroraGradient;

    Theme(String displayName, int panelBg, int panelBorder, int panelRadius,
          int accent, int accentHover, int accentText,
          int badgeBg, int badgeBorder,
          int ghostBg, int ghostHoverBg, int ghostBorder,
          int hudBg, boolean auroraGradient) {
        this.displayName = displayName;
        this.panelBg = panelBg;
        this.panelBorder = panelBorder;
        this.panelRadius = panelRadius;
        this.accent = accent;
        this.accentHover = accentHover;
        this.accentText = accentText;
        this.badgeBg = badgeBg;
        this.badgeBorder = badgeBorder;
        this.ghostBg = ghostBg;
        this.ghostHoverBg = ghostHoverBg;
        this.ghostBorder = ghostBorder;
        this.hudBg = hudBg;
        this.auroraGradient = auroraGradient;
    }
}
