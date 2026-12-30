package com.quietrestart;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

public final class RestartMessages {
    private RestartMessages() {}

    private static MutableComponent prefix() {
        return Component.literal("[").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal("QuietRestart").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY));
    }

    public static Component voteStarted(String playerName, int votes, int needed, int secondsLeft) {
        return prefix()
                .append(Component.literal(playerName).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                .append(Component.literal(" started a restart vote ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("(" + votes + "/" + needed + ")").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" • " + formatDuration(secondsLeft)).withStyle(ChatFormatting.DARK_AQUA));
    }

    public static Component voteCast(String playerName, int votes, int needed, int secondsLeft) {
        return prefix()
                .append(Component.literal(playerName).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                .append(Component.literal(" voted to restart ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("(" + votes + "/" + needed + ")").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" • " + formatDuration(secondsLeft)).withStyle(ChatFormatting.DARK_AQUA));
    }

    public static Component countdownWarning(int secondsLeft, String reason) {
        ChatFormatting tone = secondsLeft <= 10 ? ChatFormatting.RED : ChatFormatting.GOLD;
        return prefix()
                .append(Component.literal("Server restarting in ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(formatDuration(secondsLeft)).withStyle(tone, ChatFormatting.BOLD))
                .append(Component.literal(" — " + reason).withStyle(ChatFormatting.GRAY));
    }

    public static Component voteExpired(int votes) {
        return prefix()
                .append(Component.literal("Restart vote expired with ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(votes + (votes == 1 ? " vote" : " votes")).withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(". No restart scheduled.").withStyle(ChatFormatting.GRAY));
    }

    public static Component status(String text) {
        return prefix().append(Component.literal(text).withStyle(ChatFormatting.GRAY));
    }

    public static Component about() {
        return prefix()
                .append(Component.literal("Version " + Updater.currentVersion() + ", made by ").withStyle(ChatFormatting.GRAY))
                .append(FmCommand.url("GamerNation12", "https://github.com/GamerNation12"))
                .append(Component.literal(". Music by ").withStyle(ChatFormatting.GRAY))
                .append(FmCommand.url("DJ Scratch", DjScratchApi.SITE))
                .append(Component.literal(".").withStyle(ChatFormatting.GRAY));
    }

    public static Component updateReady(String version) {
        return status("Version " + version + " is installed and starts with the next restart.");
    }

    public static Component webLogin(String code, int port, String address) {
        return prefix()
                .append(Component.literal("Your code for the web page is ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(code).withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, code))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to copy")))))
                .append(Component.literal(". ").withStyle(ChatFormatting.GRAY))
                .append(address.isEmpty()
                        ? Component.literal("Open this server's address with :" + port + " in a browser and type it there").withStyle(ChatFormatting.GRAY)
                        : FmCommand.url("Open the page", address + "/#" + code))
                .append(Component.literal(" within " + WebLogins.CODE_MINUTES + " minutes. ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("Don't give it to anyone: it logs them in as you.").withStyle(ChatFormatting.RED));
    }

    public static Component hostDidNotRestart() {
        return status("Your host did not start the server after the last restart, so \"Restart through host\" is off again.");
    }

    public static Component updateRestart(String version) {
        return status("Version " + version + " is downloaded. The server restarts to install it, and your game updates too.");
    }

    public static Component votingToggled(boolean enabled) {
        return prefix().append(Component.literal(enabled
                ? "Restart voting is open again." : "Restart voting is paused.")
                .withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.GOLD));
    }

    public static Component cancelled(String reason) {
        return prefix()
                .append(Component.literal("Restart cancelled: ").withStyle(ChatFormatting.GREEN))
                .append(Component.literal(reason).withStyle(ChatFormatting.GRAY));
    }

    private static String formatDuration(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        int minutes = clamped / 60;
        int seconds = clamped % 60;
        return minutes > 0 ? String.format("%d:%02d", minutes, seconds) : seconds + "s";
    }
}