package com.quietrestart.client;

import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;

/** Compact bar at the top of the screen while a vote or countdown is running. */
public final class RestartHudOverlay {
    private static final int WIDTH = 240;
    private static final int HEIGHT = 34;
    private static final float SLIDE_MS = 180f;

    private static final RollingText CLOCK = new RollingText();
    private static float slide = 0f;
    private static long lastFrameAt = 0L;
    /** Last status worth drawing, kept so the bar has content while it slides away. */
    private static S2CStatusPacket shown = null;

    private static int bossBarBottom = 0;
    private static long bossBarSeenAt = 0L;

    private RestartHudOverlay() {}

    static void reset() {
        slide = 0f;
        shown = null;
    }

    /** Called for each boss bar drawn, so the HUD can sit below them. */
    static void onBossBar(int y, int increment) {
        long now = System.currentTimeMillis();
        int bottom = y + increment - 9; // the increment includes the next bar's title line
        bossBarBottom = now - bossBarSeenAt > 5 ? bottom : Math.max(bossBarBottom, bottom);
        bossBarSeenAt = now;
    }

    public static final IGuiOverlay HUD = (gui, g, partialTick, screenW, screenH) -> {
        long now = System.currentTimeMillis();
        float step = Math.min(100L, now - lastFrameAt) / SLIDE_MS;
        lastFrameAt = now;

        Minecraft mc = Minecraft.getInstance();
        S2CStatusPacket live = QuietRestartClient.lastStatus;
        boolean active = live != null && (live.restartCountdown() >= 0 || live.voteSecondsRemaining() > 0);
        if (active) shown = live;
        // The full screen already shows all of this.
        boolean visible = active && !(mc.screen instanceof QuietRestartScreen);
        slide = GuiStyle.clamp(slide + (visible ? step : -step));
        if (slide <= 0f || shown == null) return;

        S2CStatusPacket s = shown;
        Font font = mc.font;
        Theme t = GuiStyle.theme;
        boolean counting = s.restartCountdown() >= 0;
        int seconds = counting ? s.restartCountdown() : s.voteSecondsRemaining();
        boolean urgent = counting && seconds <= 10;
        int accent = urgent ? GuiStyle.DANGER : t.accent;

        int x = (screenW - WIDTH) / 2;
        int restY = now - bossBarSeenAt < 200 ? bossBarBottom + 4 : 6;
        float ease = 1f - (1f - slide) * (1f - slide);
        int y = Math.round(-HEIGHT - 2 + (restY + HEIGHT + 2) * ease);

        GuiStyle.box(g, x, y, WIDTH, HEIGHT, t.stageTop, t.stageBottom, urgent ? GuiStyle.DANGER_LINE : t.line);
        if (!counting && s.hasLastVoter()) {
            GuiStyle.head(g, s.lastVoterUuid(), s.lastVoterName(), x + 7, y + 6, 18);
        } else {
            GuiStyle.logo(g, x + 7, y + 6, 18);
        }

        int tx = x + 32;
        String time = GuiStyle.clock(seconds);
        int timeX = x + WIDTH - 8 - font.width(time) * 2;
        CLOCK.draw(g, font, time, timeX, y + 8, 2, urgent ? GuiStyle.DANGER : GuiStyle.TEXT);

        String title, detail;
        if (counting) {
            title = "Server restarting";
            detail = s.reason();
        } else {
            title = s.votes() + " of " + s.requiredVotes() + " votes";
            detail = s.hasVoted() || QuietRestartClient.OPEN_KEY.isUnbound() ? "to restart"
                    : "Press " + QuietRestartClient.OPEN_KEY.getTranslatedKeyMessage().getString() + " to vote";
        }
        int avail = timeX - tx - 6;
        g.drawString(font, GuiStyle.ellipsize(font, title, avail), tx, y + 7, GuiStyle.TEXT, false);
        g.drawString(font, GuiStyle.ellipsize(font, detail, avail), tx, y + 18, GuiStyle.SUBTEXT, false);

        float smooth = seconds - GuiStyle.clamp((now - QuietRestartClient.lastStatusAt) / 1000f);
        float ratio = GuiStyle.clamp(smooth / Math.max(1, s.phaseTotalSeconds()));
        g.fill(x + 1, y + HEIGHT - 3, x + WIDTH - 1, y + HEIGHT - 1, t.button);
        g.fill(x + 1, y + HEIGHT - 3, x + 1 + Math.round((WIDTH - 2) * ratio), y + HEIGHT - 1, accent);
    };
}
