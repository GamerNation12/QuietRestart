package com.quietrestart.client;

/** Colour sets for the screen and HUD. Every colour is opaque RGB. */
public enum Theme {
    SPOTIFY("Spotify", 0x121316, 0x1C1E22, 0x1C1E22, 0x34373E, 0x2A2D33, 0x1ED760, 0x07130B),
    FLUENT("Fluent", 0x1F2226, 0x2A2E34, 0x2A2E34, 0x444A53, 0x383D45, 0x60CDFF, 0x04151E),
    AURORA("Aurora", 0x170C2B, 0x3A1145, 0x231038, 0x553066, 0x38204F, 0xFF7FA8, 0x26040F),
    OLED("OLED", 0x000000, 0x000000, 0x000000, 0x4A4A4A, 0x1E1E1E, 0xFFFFFF, 0x000000);

    final String displayName;
    final int panel;
    final int stageTop;
    final int stageBottom;
    final int line;
    final int button;
    final int accent;
    /** Text drawn on top of {@link #accent}. */
    final int onAccent;

    Theme(String displayName, int panel, int stageTop, int stageBottom, int line, int button,
          int accent, int onAccent) {
        this.displayName = displayName;
        this.panel = 0xFF000000 | panel;
        this.stageTop = 0xFF000000 | stageTop;
        this.stageBottom = 0xFF000000 | stageBottom;
        this.line = 0xFF000000 | line;
        this.button = 0xFF000000 | button;
        this.accent = 0xFF000000 | accent;
        this.onAccent = 0xFF000000 | onAccent;
    }
}
