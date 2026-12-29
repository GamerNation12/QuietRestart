package com.quietrestart.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.quietrestart.QuietRestart;
import com.quietrestart.network.C2SActionPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Fully custom-drawn QuietRestart screen (Spicetify-inspired, web-style):
 * gradient glass panel with accent glow, hero vote card with an animated
 * progress ring, glass stat cards with hover lift, staggered fade/slide
 * entrances, animated counters and shine-sweep pill buttons, theme selector.
 */
public class QuietRestartScreen extends Screen {
    private static final int PANEL_W = 332;
    private static final int PANEL_H = 362;
    private static final int PAD = 16;
    private static final int ICON_SRC = 32;

    private static final ResourceLocation ICON_CLOCK = icon("clock.png");
    private static final ResourceLocation ICON_PLAYERS = icon("players.png");
    private static final ResourceLocation ICON_VOTE = icon("vote.png");
    private static final ResourceLocation ICON_SERVER = icon("server.png");
    private static final ResourceLocation ICON_LOGO = icon("logo.png");
    private static final ResourceLocation ICON_VOTE_BLACK = icon("vote_black.png");

    private static final long FALLBACK_SYNC_MS = 10_000L;

    // Stagger delays (ms) for entrance animations.
    private static final long D_HEADER = 0, D_HERO = 70, D_STATS = 150, D_EMPTY = 220,
            D_VOTE = 280, D_OP = 340, D_THEME = 400;

    private final long openedAt = System.currentTimeMillis();
    private long lastRequestAt = 0L;
    private long statusReceivedAt = 0L;
    private long lastFrameMs = System.currentTimeMillis();
    private S2CStatusPacket status;
    private int px, py, panelW, panelH;

    // Animated values (smoothed toward their targets each frame).
    private float displayedProgress = 0f;
    private int lastCountdownShown = Integer.MIN_VALUE;
    private long countdownPopAt = 0L;

    private PillButton closeButton;
    private PillButton voteButton;
    private PillButton cancelButton;
    private PillButton forceButton;
    private PillButton themeButton;
    private int closeBaseY, voteBaseY, opBaseY, themeBaseY;

    public QuietRestartScreen() {
        super(Component.literal("QuietRestart"));
        status = QuietRestartClient.lastStatus;
        if (status != null) {
            statusReceivedAt = System.currentTimeMillis();
        }
    }

    private static ResourceLocation icon(String name) {
        return ResourceLocation.fromNamespaceAndPath(QuietRestart.MOD_ID, "textures/gui/icons/" + name);
    }

    /** Entrance progress for an element, with its stagger delay. */
    private float animIn(long delayMs, long now) {
        return GuiStyle.easeOutCubic((now - openedAt - delayMs) / 320f);
    }

    /**
     * Entrance fade is intentionally a no-op for paint colours: every fill
     * and text colour is fully opaque (translucent whites blew out into
     * grey slabs on some clients). Sections still slide in via offsets.
     */
    private static int fade(int color, float a) {
        return color;
    }

    @Override
    protected void init() {
        GuiStyle.ensureLoaded();
        panelW = Math.min(PANEL_W, Math.max(220, width - 8));
        panelH = Math.min(PANEL_H, Math.max(200, height - 8));
        px = (width - panelW) / 2;
        py = (height - panelH) / 2;

        int innerW = panelW - 2 * PAD;
        int right = px + PAD + innerW;

        closeBaseY = py + 13;
        closeButton = addRenderableWidget(new PillButton(right - 20, closeBaseY, 20, 20,
                Component.literal("Close"), b -> onClose(), PillButton.Style.CLOSE));

        voteBaseY = py + 262;
        voteButton = addRenderableWidget(new PillButton(px + PAD, voteBaseY, innerW, 26,
                Component.literal("VOTE TO RESTART"), b -> sendAction(C2SActionPacket.Action.VOTE),
                PillButton.Style.PRIMARY).setIcon(ICON_VOTE_BLACK).setCheckWhenDisabled(true));

        opBaseY = py + 294;
        int opW = (innerW - 8) / 2;
        cancelButton = addRenderableWidget(new PillButton(px + PAD, opBaseY, opW, 22,
                Component.literal("CANCEL"), b -> sendAction(C2SActionPacket.Action.CANCEL),
                PillButton.Style.GHOST));
        forceButton = addRenderableWidget(new PillButton(px + PAD + opW + 8, opBaseY, opW, 22,
                Component.literal("FORCE RESTART"), b -> sendAction(C2SActionPacket.Action.FORCE),
                PillButton.Style.DANGER_GHOST));

        themeBaseY = py + 330;
        themeButton = addRenderableWidget(new PillButton(right - 118, themeBaseY, 118, 20,
                Component.literal(GuiStyle.theme.displayName.toUpperCase()),
                b -> GuiStyle.cycleTheme(), PillButton.Style.GHOST));

        refreshButtons();
        requestStatus();
    }

    @Override
    public void tick() {
        long now = System.currentTimeMillis();
        if (status == null) {
            if (now - lastRequestAt >= 2_000L) requestStatus();
        } else if (now - statusReceivedAt >= FALLBACK_SYNC_MS) {
            requestStatus();
        }
        refreshButtons();
    }

    private void refreshButtons() {
        if (voteButton == null) return;
        boolean connected = status != null;
        boolean countingDown = connected && status.restartCountdown() >= 0;
        boolean voted = connected && status.hasVoted();

        voteButton.active = connected && !countingDown && !voted;
        voteButton.setMessage(Component.literal(
                !connected ? "CONNECTING..."
                        : countingDown ? "RESTART SCHEDULED"
                        : voted ? "VOTE CAST"
                        : "VOTE TO RESTART"));

        boolean isOp = connected && status.isOp();
        boolean hasSomethingToCancel = connected
                && (countingDown || status.voteSecondsRemaining() > 0 || status.votes() > 0);
        cancelButton.visible = isOp;
        forceButton.visible = isOp;
        cancelButton.active = hasSomethingToCancel;
        forceButton.active = connected && !countingDown;

        themeButton.setMessage(Component.literal(GuiStyle.theme.displayName.toUpperCase()));
    }

    private void requestStatus() {
        lastRequestAt = System.currentTimeMillis();
        if (Minecraft.getInstance().player != null && Minecraft.getInstance().level != null) {
            ModNetwork.CHANNEL.sendToServer(new C2SActionPacket(C2SActionPacket.Action.REQUEST_STATUS));
        }
    }

    public void onStatusUpdate(S2CStatusPacket packet) {
        status = packet;
        statusReceivedAt = System.currentTimeMillis();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void sendAction(C2SActionPacket.Action action) {
        if (Minecraft.getInstance().player == null) return;
        ModNetwork.CHANNEL.sendToServer(new C2SActionPacket(action));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && (mouseX < px || mouseX > px + panelW || mouseY < py || mouseY > py + panelH)) {
            onClose();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        long now = System.currentTimeMillis();
        float dt = Math.max(1f, now - lastFrameMs);
        lastFrameMs = now;
        // Smooth animated counters toward their targets.
        float target = targetProgress();
        float blend = 1f - (float) Math.exp(-dt / 140f);
        displayedProgress += (target - displayedProgress) * blend;
        if (Math.abs(target - displayedProgress) < 0.001f) displayedProgress = target;

        float panelT = GuiStyle.easeOutBack((now - openedAt) / 380f);
        int slide = Math.round((1f - GuiStyle.clamp(panelT)) * 14f);
        graphics.fill(0, 0, width, height,
                Math.round(0x80 * GuiStyle.clamp(panelT)) << 24); // rgba(0,0,0,0.5) backdrop

        if (closeButton != null) {
            closeButton.setPosition(closeButton.getX(), closeBaseY + slide);
            voteButton.setPosition(voteButton.getX(), voteBaseY + staggerOffset(D_VOTE, now));
            cancelButton.setPosition(cancelButton.getX(), opBaseY + staggerOffset(D_OP, now));
            forceButton.setPosition(forceButton.getX(), opBaseY + staggerOffset(D_OP, now));
            themeButton.setPosition(themeButton.getX(), themeBaseY + staggerOffset(D_THEME, now));
        }

        drawPanel(graphics, py + slide, now, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private int staggerOffset(long delayMs, long now) {
        float t = animIn(delayMs, now);
        return Math.round((1f - t) * 12f);
    }

    private float targetProgress() {
        if (status == null) return 0f;
        if (status.restartCountdown() >= 0) {
            return GuiStyle.clamp(1f - status.restartCountdown() / 60f);
        }
        if (status.voteSecondsRemaining() > 0) {
            return GuiStyle.clamp(status.votes() / (float) Math.max(1, status.requiredVotes()));
        }
        return 0f;
    }

    private void drawPanel(GuiGraphics g, int y, long now, int mouseX, int mouseY) {
        int x = px;
        int radius = GuiStyle.PANEL_RADIUS;
        float panelA = animIn(D_HEADER, now);

        // Frosted glass: large radius, hairline white border, gentle gradient
        // wash, single soft shadow (stacked halo layers banded into outlines).
        int frostRadius = GuiStyle.theme == Theme.OLED ? 0 : 20;
        GuiStyle.roundedRect(g, x, y + 8, panelW, panelH, frostRadius, GuiStyle.SHADOW);
        int panelBorderSolid = GuiStyle.blendOver(0x37FFFFFF, GuiStyle.PANEL_BG_SOLID & 0xFFFFFF);
        GuiStyle.roundedBox(g, x, y, panelW, panelH, frostRadius, GuiStyle.PANEL_BG_SOLID, panelBorderSolid, 1);
        if (GuiStyle.theme == Theme.AURORA) {
            GuiStyle.verticalGradient(g, x + 1, y + 1, panelW - 2, panelH - 2, Math.max(0, frostRadius - 1),
                    GuiStyle.PANEL_GRADIENT, 0xB3);
        }

        int innerX = x + PAD;
        int innerW = panelW - 2 * PAD;
        int right = innerX + innerW;

        drawHeader(g, innerX, y, right, now, panelA);
        drawHero(g, innerX, y + 52, innerW, now, mouseX, mouseY);
        drawStats(g, innerX, y + 164, innerW, now, mouseX, mouseY);
        drawEmptyRow(g, innerX, y + 224, innerW, now);
        drawThemeRow(g, innerX, y + 330, innerW, now);
    }

    private void drawHeader(GuiGraphics g, int innerX, int y, int right, long now, float a) {
        int off = Math.round((1f - a) * 10f);
        int yy = y + off;
        // Brand mark: the mod logo (its own rounded tile on transparency).
        RenderSystem.setShaderColor(1f, 1f, 1f, a);
        g.blit(ICON_LOGO, innerX, yy + 10, 26, 26, 0f, 0f, 512, 512, 512, 512);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

        g.drawString(font, "QuietRestart", innerX + 36, yy + 12, fade(GuiStyle.TEXT, a), false);
        g.drawString(font, "Server control", innerX + 36, yy + 24, fade(GuiStyle.SUBTEXT, a), false);
        drawBadge(g, right - 26, yy + 15, now, a); // centred on the close button (y+23)
    }

    /** Green-tint badge pill in the header. rightX is its right edge. */
    private void drawBadge(GuiGraphics g, int rightX, int y, long now, float a) {
        String label = status == null ? "CONNECTING" : status.enabled() ? "ACTIVE" : "PAUSED";
        int fill, border, textColor;
        if (status != null && status.enabled()) {
            fill = GuiStyle.GREEN_BADGE_BG;
            border = GuiStyle.GREEN_BADGE_BORDER;
            textColor = GuiStyle.GREEN;
        } else if (status != null) {
            fill = GuiStyle.RED_DARK;
            border = GuiStyle.RED_BORDER;
            textColor = GuiStyle.RED;
        } else {
            fill = GuiStyle.GHOST_BG;
            border = GuiStyle.GHOST_BORDER;
            textColor = GuiStyle.SUBTEXT;
        }
        int w = font.width(label) + 18;
        GuiStyle.roundedBox(g, rightX - w, y, w, 16, GuiStyle.theme == Theme.OLED ? 0 : 8,
                fade(fill, a), fade(border, a), 1);
        float pulse = status == null ? 0.5f : 0.78f + 0.22f * (float) Math.sin(now / 310.0);
        int dot = GuiStyle.withAlpha(textColor, Math.round(210 * pulse * a));
        g.fill(rightX - w + 6, y + 6, rightX - w + 10, y + 10, dot);
        g.drawString(font, label, rightX - w + 13, y + 4, fade(textColor, a), false);
    }

    private void drawHero(GuiGraphics g, int x, int y, int w, long now, int mouseX, int mouseY) {
        float a = animIn(D_HERO, now);
        int off = Math.round((1f - a) * 12f);
        int yy = y + off;
        int h = 104;
        boolean countingDown = status != null && status.restartCountdown() >= 0;
        boolean urgent = countingDown && status.restartCountdown() <= 10;
        int accent = urgent ? GuiStyle.RED : GuiStyle.GREEN;

        // Frosted glass hero card: opaque theme-blended fill (translucent
        // white blew out to grey slabs), hairline border (red when imminent).
        int panelRgb = GuiStyle.PANEL_BG & 0xFFFFFF;
        int heroFill = GuiStyle.blendOver(0x10FFFFFF, panelRgb);
        int heroBorder = GuiStyle.blendOver(urgent ? GuiStyle.withAlpha(GuiStyle.RED, 140) : 0x22FFFFFF, panelRgb);
        GuiStyle.roundedBox(g, x, yy, w, h, GuiStyle.theme == Theme.OLED ? 0 : 16,
                fade(heroFill, a), fade(heroBorder, a), 1);

        // Frosted progress ring around the vote icon.
        int cx = x + 56, cy = yy + 52;
        drawRing(g, cx, cy, displayedProgress, accent, a);
        int iconSize = 18;
        g.blit(ICON_VOTE, cx - iconSize / 2, cy - iconSize / 2 - 2, iconSize, iconSize,
                0f, 0f, ICON_SRC, ICON_SRC, ICON_SRC, ICON_SRC);
        String pct = Math.round(displayedProgress * 100f) + "%";
        g.drawString(font, pct, cx - font.width(pct) / 2, cy + 20, fade(GuiStyle.SUBTEXT, a), false);

        // Texts.
        int tx = x + 104;
        g.drawString(font, countingDown ? "SCHEDULED RESTART" : "RESTART VOTE",
                tx, yy + 13, fade(accent, a), false);

        String headline;
        String detail;
        if (status == null) {
            headline = "Waiting for server…";
            detail = "Checking server status";
        } else if (countingDown) {
            int cd = Math.max(0, status.restartCountdown());
            if (cd != lastCountdownShown) {
                lastCountdownShown = cd;
                countdownPopAt = now;
            }
            headline = "Restarting in " + formatDuration(cd);
            detail = status.reason();
        } else if (status.voteSecondsRemaining() > 0) {
            headline = status.votes() + " / " + status.requiredVotes() + " votes";
            detail = status.reason() + " · " + formatDuration(status.voteSecondsRemaining()) + " left";
        } else {
            headline = "No active vote";
            detail = status.reason();
        }

        int textAvail = Math.max(0, x + w - 12 - tx);
        String headlineShown = truncate(headline, textAvail);

        // Pop ghost when the countdown value ticks.
        float popT = (now - countdownPopAt) / 350f;
        if (countingDown && popT < 1f) {
            int ghostA = Math.round((1f - popT) * 140 * a);
            int go = Math.round((1f - popT) * 2f);
            g.drawString(font, headlineShown, tx + go, yy + 26 - go,
                    GuiStyle.withAlpha(GuiStyle.RED, ghostA), false);
        }
        if (urgent) {
            g.drawString(font, headlineShown, tx, yy + 26, fade(GuiStyle.RED, a), false);
        } else {
            gradientText(g, headlineShown, tx, yy + 26, a, now);
        }
        g.drawString(font, truncate(detail, textAvail), tx, yy + 39, fade(GuiStyle.SUBTEXT, a), false);

        // Countdown / window chip.
        String chipText;
        int chipFill, chipTextColor, chipBorder;
        if (status != null && status.voteSecondsRemaining() > 0 && !countingDown) {
            chipText = formatDuration(status.voteSecondsRemaining()) + " VOTE WINDOW OPEN";
            chipFill = GuiStyle.GREEN_BADGE_BG;
            chipBorder = GuiStyle.GREEN_BADGE_BORDER;
            chipTextColor = GuiStyle.GREEN;
        } else if (countingDown) {
            chipText = formatDuration(Math.max(0, status.restartCountdown())) + " UNTIL RESTART";
            chipFill = GuiStyle.RED_DARK;
            chipBorder = GuiStyle.RED_BORDER;
            chipTextColor = GuiStyle.RED;
        } else {
            chipText = "60s VOTE WINDOW";
            chipFill = GuiStyle.GHOST_BG;
            chipBorder = GuiStyle.GHOST_BORDER;
            chipTextColor = GuiStyle.SUBTEXT;
        }
        int cw = font.width(chipText) + 16;
        GuiStyle.roundedBox(g, tx, yy + 54, cw, 16, GuiStyle.theme == Theme.OLED ? 0 : 8,
                fade(chipFill, a), fade(chipBorder, a), 1);
        g.drawString(font, chipText, tx + 8, yy + 58, fade(chipTextColor, a), false);

        // Voters once a vote starts; otherwise everyone online (idle state).
        if (status != null && (!status.voterUuids().isEmpty() || !status.onlineUuids().isEmpty())) {
            boolean showVoters = !status.voterUuids().isEmpty();
            drawVoterHeads(g, tx, yy + 76, x + w - 10, a,
                    showVoters ? status.voterUuids() : status.onlineUuids(),
                    showVoters ? status.voterNames() : status.onlineNames());
        }
    }

    /** Soft dotted progress ring around the vote icon, with a glowing leading dot. */
    private void drawRing(GuiGraphics g, int cx, int cy, float progress, int accent, float a) {
        int segments = 44;
        int radius = 30;
        float filled = GuiStyle.clamp(progress) * segments;
        for (int i = 0; i < segments; i++) {
            double ang = Math.toRadians(-90 + i * (360.0 / segments));
            int px = cx + (int) Math.round(Math.cos(ang) * radius);
            int py = cy + (int) Math.round(Math.sin(ang) * radius);
            if (i < filled) {
                float frac = i + 1 <= filled ? 1f : filled - i;
                g.fill(px - 1, py - 1, px + 2, py + 2,
                        GuiStyle.withAlpha(accent, Math.round(255 * frac * a)));
                if (i == (int) Math.floor(filled) && filled > 0 && filled < segments) {
                    g.fill(px - 3, py - 3, px + 4, py + 4, GuiStyle.withAlpha(accent, Math.round(50 * a)));
                    g.fill(px - 1, py - 1, px + 2, py + 2, GuiStyle.withAlpha(accent, Math.round(255 * a)));
                }
            } else {
                g.fill(px - 1, py - 1, px + 2, py + 2, fade(0xFF3A3E47, a));
            }
        }
    }

    /** Mini-heads (voters, or everyone online when idle) followed by their names. */
    private void drawVoterHeads(GuiGraphics g, int x, int y, int rightEdge, float a,
                                java.util.List<java.util.UUID> uuids, java.util.List<String> namesList) {
        int size = 18;
        int step = size + 2;
        int maxHeads = Math.min(uuids.size(), 5);
        for (int i = 0; i < maxHeads; i++) {
            drawHead(g, uuids.get(i), x + i * step, y, size, a);
        }
        int namesX = x + maxHeads * step + 6;
        String names = String.join(", ", namesList);
        int avail = Math.max(0, rightEdge - namesX);
        String shown = font.plainSubstrByWidth(names, Math.max(0, avail - font.width("..")));
        if (shown.length() < names.length() && font.width(shown + "..") <= avail) {
            shown += "..";
        }
        g.drawString(font, shown, namesX, y + 4, fade(GuiStyle.SUBTEXT, a), false);
    }

    private void drawHead(GuiGraphics g, java.util.UUID uuid, int x, int y, int size, float a) {
        Minecraft mc = Minecraft.getInstance();
        ResourceLocation skin = ResourceLocation.fromNamespaceAndPath("minecraft", "textures/entity/steve.png");
        if (uuid != null && mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(uuid);
            if (info != null && info.getSkinLocation() != null) {
                skin = info.getSkinLocation();
            }
        }
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1f, 1f, 1f, a);
        PlayerFaceRenderer.draw(g, skin, x, y, size, true, false);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    /** Headline with a slowly travelling white-to-accent gradient, per character. */
    private void gradientText(GuiGraphics g, String text, int x, int y, float a, long now) {
        float phase = (now % 4000L) / 4000f;
        int cx = x;
        for (int i = 0; i < text.length(); i++) {
            String ch = text.substring(i, i + 1);
            float t = (i * 0.12f + phase) % 1f;
            float tri = 1f - Math.abs(2f * t - 1f); // triangle wave 0..1..0
            int color = GuiStyle.lerpRgb(0xF8FAFC, GuiStyle.GREEN & 0xFFFFFF, tri * 0.55f);
            g.drawString(font, ch, cx, y, GuiStyle.withAlpha(color, Math.round(255 * a)), false);
            cx += font.width(ch);
        }
    }

    private void drawStats(GuiGraphics g, int x, int y, int w, long now, int mouseX, int mouseY) {
        float a = animIn(D_STATS, now);
        int off = Math.round((1f - a) * 12f);
        int cardW = (w - 8) / 2;
        long uptime = status == null ? 0
                : status.uptimeSeconds() + Math.max(0, (now - statusReceivedAt) / 1000L);

        drawStatCard(g, x, y + off, cardW, 52, ICON_CLOCK, "UPTIME",
                status == null ? "—" : formatTime(uptime), "", mouseX, mouseY, a);
        drawStatCard(g, x + cardW + 8, y + off, cardW, 52, ICON_PLAYERS, "PLAYERS",
                status == null ? "—" : Integer.toString(status.onlinePlayers()),
                status == null ? "" : "need " + status.requiredVotes(), mouseX, mouseY, a);
    }

    private void drawStatCard(GuiGraphics g, int x, int y, int w, int h, ResourceLocation icon,
                              String label, String value, String detail,
                              int mouseX, int mouseY, float a) {
        boolean hovered = mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + h;
        int lift = hovered ? -2 : 0;
        int yy = y + lift;
        int panelRgb = GuiStyle.PANEL_BG & 0xFFFFFF;
        int fillSolid = GuiStyle.blendOver(0x0CFFFFFF, panelRgb);
        int borderSolid = GuiStyle.blendOver(
                hovered ? GuiStyle.withAlpha(GuiStyle.GREEN, 120) : GuiStyle.DIVIDER, panelRgb);
        GuiStyle.roundedBox(g, x, yy, w, h, GuiStyle.theme == Theme.OLED ? 0 : 14,
                fade(fillSolid, a), fade(borderSolid, a), 1);
        drawIconChip(g, icon, x + 10, yy + 10, a);
        int labelX = x + 40;
        g.drawString(font, label, labelX, yy + 12, fade(GuiStyle.SUBTEXT, a), false);
        if (!detail.isEmpty()) {
            g.drawString(font, detail, x + w - 10 - font.width(detail), yy + 12,
                    fade(GuiStyle.GREEN, a), false);
        }
        g.drawString(font, value, x + 40, yy + 32, fade(GuiStyle.TEXT, a), false);
    }

    private void drawEmptyRow(GuiGraphics g, int x, int y, int w, long now) {
        float a = animIn(D_EMPTY, now);
        int off = Math.round((1f - a) * 12f);
        int yy = y + off;
        int h = 30;
        int panelRgb = GuiStyle.PANEL_BG & 0xFFFFFF;
        GuiStyle.roundedBox(g, x, yy, w, h, GuiStyle.theme == Theme.OLED ? 0 : 12,
                fade(GuiStyle.blendOver(0x0CFFFFFF, panelRgb), a),
                fade(GuiStyle.blendOver(GuiStyle.DIVIDER, panelRgb), a), 1);
        drawIconChip(g, ICON_SERVER, x + 8, yy + 4, a);
        g.drawString(font, "Empty server", x + 38, yy + 10, fade(GuiStyle.SUBTEXT, a), false);

        String text;
        float progress = 0f;
        if (status == null) {
            text = "—";
        } else if (status.emptySeconds() > 0 && status.emptyLimitSeconds() > 0) {
            int remaining = Math.max(0, status.emptyLimitSeconds() - status.emptySeconds());
            text = remaining > 0 ? formatTime(remaining) + " left" : "Restarting…";
            progress = GuiStyle.clamp(status.emptySeconds() / (float) status.emptyLimitSeconds());
        } else {
            text = "Timer idle";
        }
        g.drawString(font, text, x + w - 10 - font.width(text), yy + 10, fade(GuiStyle.TEXT, a), false);
        if (progress > 0f) {
            int barY = yy + h - 5;
            GuiStyle.progressBar(g, x + 10, barY, w - 20, 3, progress, GuiStyle.GREEN);
        }
    }

    private void drawThemeRow(GuiGraphics g, int x, int y, int w, long now) {
        float a = animIn(D_THEME, now);
        int off = Math.round((1f - a) * 12f);
        g.fill(x, y - 8 + off, x + w, y - 7 + off, fade(GuiStyle.DIVIDER, a));
        g.drawString(font, "Theme", x, y + 6 + off, fade(GuiStyle.SUBTEXT, a), false);
    }

    private void drawIconChip(GuiGraphics g, ResourceLocation icon, int x, int y, float a) {
        int s = 22;
        int r = GuiStyle.theme == Theme.OLED ? 0 : s / 2;
        int chipBg = GuiStyle.blendOver(GuiStyle.GREEN_TINT, GuiStyle.PANEL_BG_SOLID & 0xFFFFFF);
        GuiStyle.roundedRect(g, x, y, s, s, r, chipBg);
        int iconSize = 12;
        g.blit(icon, x + (s - iconSize) / 2, y + (s - iconSize) / 2,
                iconSize, iconSize, 0f, 0f, ICON_SRC, ICON_SRC, ICON_SRC, ICON_SRC);
    }

    /** Truncate text to fit {@code avail} px, with a ".." suffix when cut. */
    private String truncate(String s, int avail) {
        if (font.width(s) <= avail) return s;
        String cut = font.plainSubstrByWidth(s, Math.max(0, avail - font.width("..")));
        return font.width(cut + "..") <= avail ? cut + ".." : cut;
    }

    private static String formatDuration(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        int minutes = clamped / 60;
        int seconds = clamped % 60;
        return minutes > 0 ? String.format("%d:%02d", minutes, seconds) : seconds + "s";
    }

    private static String formatTime(long seconds) {
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long remainder = seconds % 60;
        return hours > 0 ? String.format("%d:%02d:%02d", hours, minutes, remainder)
                : String.format("%02d:%02d", minutes, remainder);
    }
}
