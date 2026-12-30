package com.quietrestart.client;

import com.quietrestart.network.C2SActionPacket;
import com.quietrestart.network.C2SActionPacket.Action;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The QuietRestart screen. The stage shows the vote as a row of ballot slots,
 * one per vote needed, which fill with the faces of the players who voted.
 * Sized to fit 320x240, the smallest GUI area Minecraft scales to.
 */
public class QuietRestartScreen extends Screen {
    private static final int MAX_WIDTH = 340;
    private static final int PAD = 12;
    private static final int STAGE_TOP = 28;
    private static final int STAGE_H = 88;
    private static final int VOTE_Y = STAGE_TOP + STAGE_H + 8;
    private static final int OP_Y = VOTE_Y + 22 + 9;
    private static final int OP_H = 31;
    private static final int SLOT = 16;
    private static final int SLOT_GAP = 3;
    private static final int MAX_LISTED = 12;

    private static final int[] PRESETS = {10, 60, 300, 900};
    private static final long CONFIRM_MS = 4_000L;
    private static final long RESYNC_MS = 10_000L;
    private static final long OPEN_MS = 160L;
    private static final long STAMP_MS = 180L;

    private final long openedAt = System.currentTimeMillis();
    private long lastRequestAt = 0L;
    private S2CStatusPacket status = QuietRestartClient.lastStatus;
    private boolean opLayout;
    private int px, py, panelW, panelH;

    /** The preset waiting for its confirming second click, or -1. */
    private int armed = -1;
    private long armedAt = 0L;

    private FlatButton voteButton;
    private FlatButton cancelButton;
    private FlatButton pauseButton;
    private final List<FlatButton> presetButtons = new ArrayList<>();
    private final Map<UUID, Long> stampedAt = new HashMap<>();
    private final RollingText figureText = new RollingText();
    private final DriftingPixels pixels = new DriftingPixels();
    private Confetti confetti;
    private boolean onlineHovered;
    private Component hoveredName;

    public QuietRestartScreen() {
        super(Component.literal("QuietRestart"));
        if (status != null) status.voterUuids().forEach(id -> stampedAt.put(id, 0L));
    }

    @Override
    protected void init() {
        GuiStyle.ensureLoaded();
        opLayout = status != null && status.isOp();
        panelW = Math.min(MAX_WIDTH, width - 16);
        panelH = OP_Y + (opLayout ? OP_H + 9 : 0) + 22;
        px = (width - panelW) / 2;
        py = Math.max(2, (height - panelH) / 2);

        int left = px + PAD, right = px + panelW - PAD, innerW = right - left;

        // Added first so keyboard focus starts on the main action.
        voteButton = addRenderableWidget(new FlatButton(left, py + VOTE_Y, innerW, 22, "",
                FlatButton.Style.PRIMARY, b -> send(status != null && status.hasVoted() ? Action.WITHDRAW : Action.VOTE, 0)));

        presetButtons.clear();
        cancelButton = null;
        pauseButton = null;
        if (opLayout) {
            int y = py + OP_Y + 13;
            for (int i = 0; i < PRESETS.length; i++) {
                int index = i;
                presetButtons.add(addRenderableWidget(new FlatButton(left + i * 33, y, 30, 18,
                        GuiStyle.duration(PRESETS[i]), FlatButton.Style.PLAIN, b -> pressPreset(index))));
            }
            addRenderableWidget(new FlatButton(right - 78, py + OP_Y - 4, 78, 14, "Settings",
                    FlatButton.Style.PLAIN, b -> minecraft.setScreen(new SettingsScreen(this, true))));
            pauseButton = addRenderableWidget(new FlatButton(right - 78, y, 78, 18, "",
                    FlatButton.Style.PLAIN, b -> send(Action.TOGGLE_VOTING, 0)));
            cancelButton = addRenderableWidget(new FlatButton(right - 78 - 3 - 46, y, 46, 18, "Cancel",
                    FlatButton.Style.PLAIN, b -> send(Action.CANCEL, 0)));
        }

        Theme[] themes = Theme.values();
        int swatchX = right - 14 - 5 - themes.length * 12;
        for (int i = 0; i < themes.length; i++) {
            addRenderableWidget(new ThemeSwatch(swatchX + i * 12, py + 8, 11, themes[i]));
        }
        addRenderableWidget(new SoundToggle(swatchX - 15, py + 8));
        addRenderableWidget(new MusicToggle(swatchX - 30, py + 7));
        ScreenMusic.start();
        addRenderableWidget(new FlatButton(right - 14, py + 7, 14, 14, "Close",
                FlatButton.Style.CLOSE, b -> onClose()));

        refreshButtons();
        if (status == null || lastRequestAt == 0L) requestStatus();
    }

    @Override
    public void tick() {
        long now = System.currentTimeMillis();
        long wait = status == null ? 2_000L : RESYNC_MS;
        if (now - Math.max(lastRequestAt, QuietRestartClient.lastStatusAt) >= wait) requestStatus();
        if (armed >= 0 && now - armedAt > CONFIRM_MS) armed = -1;
        refreshButtons();
    }

    public void onStatusUpdate(S2CStatusPacket packet) {
        long now = System.currentTimeMillis();
        boolean votePassed = status != null && !countingDown() && packet.restartCountdown() >= 0
                && packet.votes() >= packet.requiredVotes();
        if (votePassed) confetti = new Confetti();
        status = packet;
        stampedAt.keySet().retainAll(packet.voterUuids());
        packet.voterUuids().forEach(id -> stampedAt.putIfAbsent(id, now));
        if (packet.isOp() != opLayout) {
            rebuildWidgets();
        } else {
            refreshButtons();
        }
    }

    private boolean countingDown() {
        return status != null && status.restartCountdown() >= 0;
    }

    private void refreshButtons() {
        if (voteButton == null) return;
        if (status == null) {
            voteButton.set("Waiting for the server", FlatButton.Style.PRIMARY, false);
        } else if (countingDown()) {
            voteButton.set("Restart already scheduled", FlatButton.Style.PRIMARY, false);
            armed = -1;
        } else if (!status.enabled()) {
            voteButton.set("Voting is paused", FlatButton.Style.PRIMARY, false);
        } else if (status.hasVoted()) {
            voteButton.set("Withdraw my vote", FlatButton.Style.PLAIN, true);
        } else {
            voteButton.set("Vote to restart", FlatButton.Style.PRIMARY, true);
        }
        if (!opLayout || status == null) return;
        for (int i = 0; i < presetButtons.size(); i++) {
            presetButtons.get(i).set(GuiStyle.duration(PRESETS[i]),
                    armed == i ? FlatButton.Style.DANGER : FlatButton.Style.PLAIN, !countingDown());
        }
        cancelButton.active = countingDown() || status.voteSecondsRemaining() > 0;
        pauseButton.set(status.enabled() ? "Pause voting" : "Resume voting", FlatButton.Style.PLAIN, true);
    }

    private void pressPreset(int index) {
        long now = System.currentTimeMillis();
        if (armed == index && now - armedAt <= CONFIRM_MS) {
            armed = -1;
            send(Action.SCHEDULE, PRESETS[index]);
        } else {
            armed = index;
            armedAt = now;
        }
        refreshButtons();
    }

    private void requestStatus() {
        lastRequestAt = System.currentTimeMillis();
        send(Action.REQUEST_STATUS, 0);
    }

    private void send(Action action, int value) {
        if (minecraft == null || minecraft.getConnection() == null) return;
        ModNetwork.CHANNEL.sendToServer(new C2SActionPacket(action, value));
    }

    @Override
    public void removed() {
        ScreenMusic.fadeOut();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (QuietRestartClient.OPEN_KEY.matches(keyCode, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        float open = GuiStyle.clamp((System.currentTimeMillis() - openedAt) / (float) OPEN_MS);
        float rest = (1f - open) * (1f - open);
        g.fill(0, 0, width, height, Math.round(0xA0 * (1f - rest)) << 24);

        pixels.draw(g, width, height, 1f - rest);

        hoveredName = null;
        onlineHovered = false;
        g.pose().pushPose();
        g.pose().translate(0f, rest * 10f, 0f);
        drawPanel(g, mouseX, mouseY);
        super.render(g, mouseX, mouseY, partialTick);
        g.pose().popPose();
        if (confetti != null) {
            confetti.draw(g, px + panelW / 2, py + STAGE_TOP + STAGE_H - 20);
            if (confetti.finished()) confetti = null;
        }
        if (hoveredName != null) g.renderTooltip(font, hoveredName, mouseX, mouseY);
        if (onlineHovered) g.renderComponentTooltip(font, onlineList(), mouseX, mouseY);
    }

    private List<Component> onlineList() {
        List<String> names = status.onlineNames();
        List<Component> out = new ArrayList<>();
        for (String name : names.subList(0, Math.min(MAX_LISTED, names.size()))) out.add(Component.literal(name));
        if (names.size() > MAX_LISTED) out.add(Component.literal("and " + (names.size() - MAX_LISTED) + " more"));
        return out;
    }

    private void drawPanel(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + panelW - PAD;
        GuiStyle.box(g, px, py, panelW, panelH, t.panel, t.panel, t.line);
        GuiStyle.logo(g, left, py + 6, 16);
        g.drawString(font, "QuietRestart", left + 22, py + 11, GuiStyle.TEXT, false);
        g.drawString(font, "by GamerNation12", left + 27 + font.width("QuietRestart"), py + 11,
                GuiStyle.SUBTEXT, false);

        drawStage(g, left, py + STAGE_TOP, right - left, mouseX, mouseY);
        if (opLayout) drawOperatorLabel(g, left, py + OP_Y);
        drawFooter(g, left, right, py + panelH - 15, mouseX, mouseY);
    }

    private void drawStage(GuiGraphics g, int x, int y, int w, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        boolean counting = countingDown();
        boolean voting = status != null && !counting && status.voteSecondsRemaining() > 0;
        boolean urgent = counting && status.restartCountdown() <= 10;
        GuiStyle.box(g, x, y, w, STAGE_H, t.stageTop, t.stageBottom, urgent ? GuiStyle.mix(GuiStyle.DANGER_LINE, GuiStyle.DANGER,
                0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 160.0)) : t.line);

        int tx = x + 11;
        int textW = w - 22;
        int rowY = y + 58;
        if (status == null) {
            headline(g, "Connecting...", "Asking the server for its status.", tx, y, textW);
            return;
        }
        int needed = status.requiredVotes();
        if (counting) {
            figure(g, GuiStyle.clock(status.restartCountdown()), "until restart", status.reason(),
                    urgent ? GuiStyle.DANGER : t.accent, tx, y, textW);
            if (status.voterUuids().isEmpty()) {
                g.drawString(font, GuiStyle.ellipsize(font, "Finish up and get somewhere safe.", textW),
                        tx, rowY + 4, GuiStyle.SUBTEXT, false);
            } else {
                drawSlots(g, status.voterUuids().size(), tx, rowY, textW, mouseX, mouseY);
            }
        } else if (!status.enabled()) {
            headline(g, "Voting paused", "An operator has to resume it before anyone can vote.", tx, y, textW);
        } else if (voting) {
            figure(g, status.votes() + "/" + needed, "votes to restart",
                    GuiStyle.duration(status.voteSecondsRemaining()) + " left to vote", t.accent, tx, y, textW);
            drawSlots(g, needed, tx, rowY, textW, mouseX, mouseY);
        } else {
            int online = status.onlinePlayers();
            headline(g, "No vote running", needed <= 1 ? "Your vote alone is enough to restart."
                    : needed + " of " + online + " players need to vote for a restart.", tx, y, textW);
            drawSlots(g, needed, tx, rowY, textW, mouseX, mouseY);
        }

        if (counting || voting) {
            int remaining = counting ? status.restartCountdown() : status.voteSecondsRemaining();
            float smooth = remaining - GuiStyle.clamp((System.currentTimeMillis() - QuietRestartClient.lastStatusAt) / 1000f);
            float ratio = GuiStyle.clamp(smooth / Math.max(1, status.phaseTotalSeconds()));
            g.fill(x + 1, y + STAGE_H - 4, x + w - 1, y + STAGE_H - 1, t.button);
            g.fill(x + 1, y + STAGE_H - 4, x + 1 + Math.round((w - 2) * ratio), y + STAGE_H - 1,
                    urgent ? GuiStyle.DANGER : t.accent);
        }
    }

    /** Words-only state: a double-size line with an explanation under it. */
    private void headline(GuiGraphics g, String title, String detail, int x, int y, int w) {
        GuiStyle.scaledText(g, font, title, x, y + 13, 2, GuiStyle.TEXT);
        g.drawString(font, GuiStyle.ellipsize(font, detail, w), x, y + 37, GuiStyle.SUBTEXT, false);
    }

    /** Number-led state: a triple-size figure with two lines beside it. */
    private void figure(GuiGraphics g, String number, String title, String detail, int color, int x, int y, int w) {
        figureText.draw(g, font, number, x, y + 18, 3, color);
        int tx = x + font.width(number) * 3 + 8;
        int avail = x + w - tx;
        g.drawString(font, GuiStyle.ellipsize(font, title, avail), tx, y + 19, GuiStyle.TEXT, false);
        g.drawString(font, GuiStyle.ellipsize(font, detail, avail), tx, y + 31, GuiStyle.SUBTEXT, false);
    }

    /** One slot per vote; filled ones show the voter's face and name. */
    private void drawSlots(GuiGraphics g, int count, int x, int y, int w, int mouseX, int mouseY) {
        List<UUID> voters = status.voterUuids();
        int end = x + w, shown = 0;
        long now = System.currentTimeMillis();
        for (; shown < count; shown++) {
            boolean voted = shown < voters.size();
            String name = voted ? status.voterNames().get(shown) : "";
            int width = SLOT + (voted ? 4 + font.width(name) + 6 : 0) + SLOT_GAP;
            int room = shown == count - 1 ? 0 : 22; // for "+12"
            if (x + width - SLOT_GAP > end - room) break;
            GuiStyle.box(g, x, y, SLOT, SLOT, GuiStyle.theme.panel, GuiStyle.theme.panel, GuiStyle.theme.line);
            if (voted) {
                UUID id = voters.get(shown);
                float in = GuiStyle.clamp((now - stampedAt.getOrDefault(id, 0L)) / (float) STAMP_MS);
                float scale = 1.6f - 0.6f * in; // drops onto the slot like a stamp
                g.pose().pushPose();
                g.pose().translate(x + SLOT / 2f, y + SLOT / 2f, 0f);
                g.pose().scale(scale, scale, 1f);
                GuiStyle.head(g, id, name, -SLOT / 2, -SLOT / 2, SLOT);
                g.pose().popPose();
                g.drawString(font, name, x + SLOT + 4, y + 4, GuiStyle.TEXT, false);
            }
            x += width;
        }
        if (shown < count) {
            g.drawString(font, "+" + (count - shown), x + 1, y + 5, GuiStyle.SUBTEXT, false);
            List<String> names = status.voterNames();
            if (shown < names.size() && mouseX >= x && mouseX < x + 20 && mouseY >= y && mouseY < y + SLOT) {
                hoveredName = Component.literal(String.join(", ", names.subList(shown, names.size())));
            }
        }
    }

    private void drawOperatorLabel(GuiGraphics g, int x, int y) {
        if (armed >= 0) {
            g.drawString(font, "Click " + GuiStyle.duration(PRESETS[armed]) + " again to confirm.",
                    x, y, GuiStyle.DANGER, false);
        } else {
            g.drawString(font, "Restart in", x, y, GuiStyle.SUBTEXT, false);
        }
    }

    private void drawFooter(GuiGraphics g, int left, int right, int y, int mouseX, int mouseY) {
        g.fill(left, y - 8, right, y - 7, GuiStyle.theme.line);
        if (status == null) return;
        long up = status.uptimeSeconds() + (System.currentTimeMillis() - QuietRestartClient.lastStatusAt) / 1000L;
        String facts = "Up " + (up < 60 ? up + "s" : GuiStyle.duration(up - up % 60))
                + "   " + status.onlinePlayers() + " online";
        g.drawString(font, facts, left, y, GuiStyle.SUBTEXT, false);
        int onlineX = left + font.width(facts) - font.width(status.onlinePlayers() + " online");
        onlineHovered = !status.onlineNames().isEmpty() && mouseX >= onlineX && mouseX < left + font.width(facts)
                && mouseY >= y - 2 && mouseY < y + 10;
        String empty = status.emptyLimitSeconds() > 0
                ? "Restarts after " + GuiStyle.duration(status.emptyLimitSeconds()) + " empty" : "";
        int w = font.width(empty);
        if (w <= right - left - font.width(facts) - 10) {
            g.drawString(font, empty, right - w, y, GuiStyle.SUBTEXT, false);
        }
    }
}
