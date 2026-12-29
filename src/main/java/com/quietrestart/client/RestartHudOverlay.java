package com.quietrestart.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class RestartHudOverlay {
    private static boolean active = false;
    private static int secondsRemaining = 0;
    private static int totalDuration = 60;
    private static int votes = 0;
    private static int votesRequired = 1;
    private static UUID lastVoterUuid = null;
    private static String lastVoterName = "";
    private static String reason = "Scheduled Restart";
    private static List<UUID> voterUuids = new ArrayList<>();
    private static List<String> voterNames = new ArrayList<>();

    private static boolean countingDown = false;

    private static float slideProgress = 0f;
    private static float displayedRatio = 0f;
    private static long lastVoterShownAtMs = 0L;
    private static int lastVoteCountSeen = -1;

    private RestartHudOverlay() {}

    public static final IGuiOverlay HUD = (gui, guiGraphics, partialTick, width, height) -> {
        float target = shouldShow() ? 1f : 0f;
        float lerpFactor = Math.min(1f, 0.16f * Math.max(0.5f, partialTick));
        slideProgress = Mth.lerp(lerpFactor, slideProgress, target);
        if (slideProgress <= 0.01f) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        int panelW = 300;
        int panelH = 74;
        int x = (width - panelW) / 2;
        int hiddenY = -panelH - 10;
        int shownY = 10;
        int y = Math.round(Mth.lerp(GuiStyle.easeOutBack(slideProgress), hiddenY, shownY));

        boolean urgent = countingDown && secondsRemaining > 0 && secondsRemaining <= 10;

        // Frosted-toast styling from the Spicetify extensions: dark translucent
        // fill, 2px soft white border, large radius, soft shadow. The border
        // gently pulses while the restart is imminent.
        int bgColor = GuiStyle.blendOver(urgent ? 0xEB2A0E11 : GuiStyle.HUD_BG, 0x0C0D10);
        int borderColor;
        if (urgent) {
            float pulse = 0.5f + 0.5f * Mth.sin(mc.level != null
                    ? (mc.level.getGameTime() + partialTick) * 0.45f : 0f);
            borderColor = GuiStyle.withAlpha(GuiStyle.RED, Math.round(110 + 90 * pulse));
        } else {
            borderColor = 0x33FFFFFF;
        }
        int radius = GuiStyle.theme == Theme.OLED ? 0 : 16;
        GuiStyle.roundedRect(guiGraphics, x, y + 3, panelW, panelH, radius, 0x80000000);
        GuiStyle.roundedBox(guiGraphics, x, y, panelW, panelH, radius, bgColor, borderColor, 2);

        float ratio = countingDown
                ? (totalDuration > 0 ? Mth.clamp(secondsRemaining / (float) totalDuration, 0f, 1f) : 0f)
                : Mth.clamp(votes / (float) Math.max(1, votesRequired), 0f, 1f);
        displayedRatio += (ratio - displayedRatio) * 0.18f;
        if (Math.abs(ratio - displayedRatio) < 0.002f) displayedRatio = ratio;

        int headSize = 38;
        int headX = x + 10;
        int headY = y + 12;
        drawVoterHead(guiGraphics, mc, lastVoterUuid, headX, headY, headSize);

        String title = countingDown
                ? (urgent ? "RESTARTING SOON" : "SERVER RESTART")
                : "RESTART VOTE";
        String timerText = formatTime(secondsRemaining);
        int titleColor = urgent ? GuiStyle.RED : (countingDown ? GuiStyle.TEXT : GuiStyle.GREEN);
        int textX = headX + headSize + 10;
        guiGraphics.drawString(mc.font, title, textX, y + 12, titleColor, false);

        int timerWidth = mc.font.width(timerText);
        guiGraphics.drawString(mc.font, timerText, x + panelW - timerWidth - 10, y + 12, GuiStyle.TEXT, false);

        // Name the big head: who voted most recently, right beside it.
        String subText = !lastVoterName.isBlank()
                ? lastVoterName + " voted  •  " + votes + "/" + votesRequired + " votes"
                : reason + "  •  " + votes + "/" + votesRequired + " votes";
        int subAvail = Math.max(0, x + panelW - 10 - textX);
        String subShown = mc.font.plainSubstrByWidth(subText, Math.max(0, subAvail - mc.font.width("..")));
        if (subShown.length() < subText.length() && mc.font.width(subShown + "..") <= subAvail) {
            subShown += "..";
        }
        guiGraphics.drawString(mc.font, subShown, textX, y + 25, GuiStyle.SUBTEXT, false);

        drawVoterRow(guiGraphics, mc, textX, y + 40, x + panelW - 10);

        // Pill bar: during a vote it shows vote progress; during the
        // countdown it drains with the remaining time.
        GuiStyle.progressBar(guiGraphics, x + 10, y + panelH - 9, panelW - 20, 5, displayedRatio,
                urgent ? GuiStyle.RED : GuiStyle.GREEN);
    };

    /** Mini-heads of everyone who voted, followed by their names. */
    private static void drawVoterRow(GuiGraphics g, Minecraft mc, int x, int y, int rightEdge) {
        if (voterUuids.isEmpty()) {
            g.drawString(mc.font, "No votes yet", x, y + 4, GuiStyle.FAINT, false);
            return;
        }
        int size = 16;
        int step = size + 2;
        int maxHeads = Math.min(voterUuids.size(), 8);
        for (int i = 0; i < maxHeads; i++) {
            drawVoterHead(g, mc, voterUuids.get(i), x + i * step, y, size);
        }
        int namesX = x + maxHeads * step + 5;
        String names = String.join(", ", voterNames);
        int avail = Math.max(0, rightEdge - namesX);
        String shown = mc.font.plainSubstrByWidth(names, Math.max(0, avail - mc.font.width("..")));
        if (shown.length() < names.length() && mc.font.width(shown + "..") <= avail) {
            shown += "..";
        }
        g.drawString(mc.font, shown, namesX, y + 4, GuiStyle.SUBTEXT, false);
    }

    private static void drawVoterHead(GuiGraphics g, Minecraft mc, UUID uuid, int x, int y, int size) {
        ResourceLocation skin = ResourceLocation.fromNamespaceAndPath("minecraft", "textures/entity/steve.png");
        if (uuid != null && mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(uuid);
            if (info != null && info.getSkinLocation() != null) {
                skin = info.getSkinLocation();
            }
        }
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        PlayerFaceRenderer.draw(g, skin, x, y, size, true, false);
        if (size >= 24) {
            g.renderOutline(x - 1, y - 1, size + 2, size + 2, 0x33FFFFFF);
        }
    }

    public static void applySync(
            boolean isActive,
            boolean isCountingDown,
            int seconds,
            int currentVotes,
            int requiredVotes,
            UUID voterUuid,
            String voterName,
            String restartReason,
            List<UUID> voterUuidList,
            List<String> voterNameList
    ) {
        // Anchor the bar to the duration seen when this phase began (a vote
        // starting, or a countdown being scheduled) instead of only growing.
        if (!active && isActive || isCountingDown != countingDown) {
            totalDuration = Math.max(seconds, 1);
            lastVoteCountSeen = -1;
        } else if (seconds > totalDuration) {
            totalDuration = Math.max(seconds, 1);
        }

        active = isActive;
        countingDown = isCountingDown;
        secondsRemaining = Math.max(0, seconds);
        votes = Math.max(0, currentVotes);
        votesRequired = Math.max(1, requiredVotes);

        if (voterUuid != null) {
            boolean voterChanged = !voterUuid.equals(lastVoterUuid);
            boolean voteIncreased = votes != lastVoteCountSeen;
            if (voterChanged || voteIncreased) {
                lastVoterShownAtMs = System.currentTimeMillis();
            }
            lastVoterUuid = voterUuid;
            lastVoterName = voterName == null ? "" : voterName;
            lastVoteCountSeen = votes;
        }

        if (restartReason != null && !restartReason.isBlank()) {
            reason = restartReason;
        }

        voterUuids = voterUuidList == null ? new ArrayList<>() : new ArrayList<>(voterUuidList);
        voterNames = voterNameList == null ? new ArrayList<>() : new ArrayList<>(voterNameList);
    }

    private static boolean shouldShow() {
        return active;
    }

    private static float easeOutCubic(float t) {
        float inv = 1f - t;
        return 1f - inv * inv * inv;
    }

    private static String formatTime(int totalSeconds) {
        int m = totalSeconds / 60;
        int s = totalSeconds % 60;
        return m > 0 ? String.format("%d:%02d", m, s) : s + "s";
    }
}