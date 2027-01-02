package com.quietrestart;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CSettingsPacket;
import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class RestartManager {
    public static final int MIN_SCHEDULE_SECONDS = 5;
    public static final int MAX_SCHEDULE_SECONDS = 3600;
    private static final int MAX_REASON = 100; // the status packet holds at most 128
    private static final long REVOTE_COOLDOWN_MS = 10_000L;
    private static final int SYNC_HEARTBEAT_SECONDS = 15;
    private static final int UPDATE_COUNTDOWN_SECONDS = 60;
    private static final int UPDATE_COUNTDOWN_EMPTY_SECONDS = 10;
    /** Players' games look for this at the start of the reason and then fetch the update too. */
    public static final String UPDATE_REASON = "Updating QuietRestart to ";

    private static boolean enabled = true;
    private static long startTimeMs = System.currentTimeMillis();
    private static int tickCounter = 0;
    private static int secondsSinceSync = 0;
    private static boolean dirty = false;

    // Insertion-ordered uuid -> name, so clients can list exactly who voted.
    private static final Map<UUID, String> voters = new LinkedHashMap<>();
    private static int voteSecondsRemaining = 0;
    private static int restartCountdown = -1;
    private static int emptySeconds = 0;
    // Full length of the running vote window or countdown, so clients can draw a true progress bar.
    private static int phaseTotalSeconds = 0;
    private static boolean emptyCountdown = false;
    private static boolean visitedSinceStart = false;
    private static final Map<UUID, Long> withdrawnAtMs = new HashMap<>();

    /** The server list text to put back, or null while it is showing. Never written to disk. */
    private static String normalMotd = null;
    private static String updateTried = "";

    private static UUID lastVoterUuid = null;
    private static String lastVoterName = "";
    private static String reason = "Scheduled Restart";

    private RestartManager() {}

    public static void resetForServerStart() {
        startTimeMs = System.currentTimeMillis();
        tickCounter = 0;
        secondsSinceSync = 0;
        dirty = false;
        enabled = true;
        clearVoteState();
        withdrawnAtMs.clear();
        visitedSinceStart = false;
        normalMotd = null;
        emptySeconds = 0;
        reason = "Scheduled Restart";
    }

    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(restartCommand("quietrestart"));
        dispatcher.register(restartCommand("qr"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> restartCommand(String name) {
        return Commands.literal(name)
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    sendStatusTo(player);
                    ModNetwork.sendOpenScreenToPlayer(player);
                    return 1;
                })
                .then(Commands.literal("vote").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    castVote(player);
                    return 1;
                }))
                .then(Commands.literal("withdraw").executes(ctx -> {
                    withdrawVote(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("pause")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            setVotingEnabled(ctx.getSource().getServer(), false);
                            return 1;
                        }))
                .then(Commands.literal("resume")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            setVotingEnabled(ctx.getSource().getServer(), true);
                            return 1;
                        }))
                .then(Commands.literal("cancel")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            cancelRestart(ctx.getSource().getServer(), "Cancelled by operator");
                            return 1;
                        }))
                .then(Commands.literal("schedule")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(MIN_SCHEDULE_SECONDS, MAX_SCHEDULE_SECONDS))
                                .executes(ctx -> {
                                    int sec = IntegerArgumentType.getInteger(ctx, "seconds");
                                    scheduleRestart(ctx.getSource().getServer(), sec, "Operator scheduled");
                                    return 1;
                                })
                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            scheduleRestart(ctx.getSource().getServer(),
                                                    IntegerArgumentType.getInteger(ctx, "seconds"),
                                                    StringArgumentType.getString(ctx, "reason"));
                                            return 1;
                                        }))))
                .then(Commands.literal("status").executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> RestartMessages.status(describe(ctx.getSource().getServer())), false);
                    return 1;
                }))
                .then(Commands.literal("update")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            checkForUpdate(ctx.getSource());
                            return 1;
                        }))
                .then(Commands.literal("players")
                        .requires(src -> src.getEntity() instanceof ServerPlayer p && MonthlyPlayers.maySee(src.getServer(), p.getGameProfile().getName(), src.hasPermission(2)))
                        .executes(ctx -> {
                            int count = MonthlyPlayers.count(ctx.getSource().getServer());
                            ctx.getSource().sendSuccess(() -> RestartMessages.status(count + (count == 1 ? " player" : " different players") + " joined in the last 30 days."), false);
                            return count;
                        }))
                .then(Commands.literal("login").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    player.sendSystemMessage(WebConsole.isRunning()
                            ? LoginCard.web(WebLogins.newCode(player), WebConsole.port(), WebConsole.address())
                            : RestartMessages.status("The web page is turned off on this server."));
                    return 1;
                }))
                .then(Commands.literal("address")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            String now = WebConsole.address();
                            ctx.getSource().sendSuccess(() -> RestartMessages.status(now.isEmpty()
                                    ? "The web page has no address yet. Set one with /qr address <address>."
                                    : "The web page's address is " + now + ". Type /qr address none to remove it."), false);
                            return 1;
                        })
                        .then(Commands.argument("address", StringArgumentType.greedyString()).executes(ctx -> {
                            String typed = StringArgumentType.getString(ctx, "address");
                            String address = WebConsole.cleanAddress(typed.equals("none") ? "" : typed);
                            if (address == null) {
                                ctx.getSource().sendFailure(Component.literal("Type it like mc.example.com or http://1.2.3.4:8080"));
                                return 0;
                            }
                            ConfigEdits.set(QuietRestartConfig.WEB_ADDRESS, address);
                            QuietRestartConfig.SPEC.save();
                            ctx.getSource().sendSuccess(() -> RestartMessages.status(address.isEmpty()
                                    ? "The web page's address is removed." : "The web page's address is now " + address), true);
                            return 1;
                        })))
                .then(DiscordCommand.create())
                .then(Commands.literal("logout").executes(ctx -> {
                    int count = WebLogins.logOutEverywhere(ctx.getSource().getPlayerOrException().getUUID());
                    ctx.getSource().sendSuccess(() -> RestartMessages.status(count == 0
                            ? "You weren't logged in to the web page." : "You are logged out of the web page everywhere."), false);
                    return 1;
                }))
                .then(Commands.literal("about").executes(ctx -> {
                    ctx.getSource().sendSuccess(RestartMessages::about, false);
                    return 1;
                }));
    }

    private static void checkForUpdate(CommandSourceStack src) {
        src.sendSuccess(() -> RestartMessages.status("Checking GitHub..."), false);
        Updater.check().thenAcceptAsync(r -> {
            switch (r.outcome()) {
                case INSTALLED -> src.sendSuccess(() -> RestartMessages.updateReady(r.version()), true);
                case UP_TO_DATE -> src.sendSuccess(() -> RestartMessages.status(
                        Updater.upToDate() + " This is " + r.version() + ", on the " + (Updater.isBeta() ? "Beta" : "Stable") + " channel."), false);
                case FAILED -> src.sendFailure(Component.literal("Could not update: " + r.detail()));
            }
        }, src.getServer());
    }

    /** One line for /qr status, which also works from the server terminal. */
    private static String describe(MinecraftServer server) {
        if (restartCountdown >= 0) return "Restarting in " + restartCountdown + "s: " + reason;
        if (!enabled) return "Voting is paused.";
        int needed = requiredVotesFor(server.getPlayerCount());
        if (voteSecondsRemaining > 0) {
            return voters.size() + " of " + needed + " votes, " + voteSecondsRemaining + "s left.";
        }
        return "No vote running. A restart needs " + needed + (needed == 1 ? " vote." : " votes.");
    }

    public static void sendStatusTo(ServerPlayer player) {
        syncPlayer(player);
    }

    public static void castVote(ServerPlayer player) {
        if (player != null) {
            castVote(player.getServer(), player);
        }
    }

    public static void cancelRestart(ServerPlayer player) {
        if (player == null) return;
        if (!player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("Only operators can cancel a restart.")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        cancelRestart(player.getServer(), "Cancelled by " + player.getGameProfile().getName());
    }

    public static void scheduleRestart(ServerPlayer player, int seconds) {
        if (player == null || player.getServer() == null) return;
        if (!player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("Only operators can schedule a restart.")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        int clamped = Math.max(MIN_SCHEDULE_SECONDS, Math.min(MAX_SCHEDULE_SECONDS, seconds));
        scheduleRestart(player.getServer(), clamped, "Scheduled by " + player.getGameProfile().getName());
    }

    public static void toggleVoting(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        if (!player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("Only operators can pause voting.")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        setVotingEnabled(player.getServer(), !enabled);
    }

    /** Changes the server's config for an operator, then sends back what is in it now. */
    public static void changeSettings(ServerPlayer player, Map<String, Integer> changes) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null) return;
        if (!player.hasPermissions(2)) {
            ModNetwork.sendSettings(player, new S2CSettingsPacket(false, Map.of()));
            return;
        }
        int badPort = applySettings(server, player.createCommandSourceStack(), changes);
        Map<String, Integer> now = ServerSetting.all(WebConsole.available(server), DiscordCommand.mayManage(player));
        if (DiscordCommand.mayManage(player)) now.put(S2CSettingsPacket.DISCORD, DiscordBridge.state());
        if (WebConsole.available(server)) now.put(S2CSettingsPacket.HTTPS, WebCertificate.name().isEmpty() ? 0 : 1);
        if (badPort != 0) now.put(S2CSettingsPacket.BAD_PORT, badPort);
        ModNetwork.sendSettings(player, new S2CSettingsPacket(true, now));
    }

    /** Returns a port the web console could not use, or 0. The source is who changed them, for the log. */
    static int applySettings(MinecraftServer server, CommandSourceStack source, Map<String, Integer> changes) {
        boolean web = WebConsole.available(server);
        boolean oldEnabled = ConfigEdits.get(QuietRestartConfig.WEB_ENABLED);
        int oldPort = ConfigEdits.get(QuietRestartConfig.WEB_PORT), badPort = 0;
        Map<ServerSetting, Integer> changed = ServerSetting.apply(changes, web,
                source.getEntity() instanceof ServerPlayer p && DiscordCommand.mayManage(p));
        if (changed.containsKey(ServerSetting.MUSIC)) { // /fm comes or goes
            server.getPlayerList().getPlayers().forEach(p -> server.getCommands().sendCommands(p));
        }
        if (changed.containsKey(ServerSetting.DISCORD_BOT)) DiscordBridge.turned(server);
        if (changed.containsKey(ServerSetting.DISCORD_COMMANDS)) DiscordBridge.syncCommands();
        changed.keySet().removeIf(ServerSetting::isDiscord); // saved, but not the other operators' business
        if (changed.keySet().stream().anyMatch(ServerSetting::isWeb) && !WebConsole.refresh(server)) {
            badPort = WebConsole.port();
            ConfigEdits.set(QuietRestartConfig.WEB_ENABLED, oldEnabled);
            ConfigEdits.set(QuietRestartConfig.WEB_PORT, oldPort);
            QuietRestartConfig.SPEC.save();
            changed.keySet().removeIf(ServerSetting::isWeb);
        }
        if (!changed.isEmpty()) {
            String list = changed.entrySet().stream()
                    .map(e -> e.getKey().label + ": " + e.getKey().format(e.getValue()))
                    .collect(java.util.stream.Collectors.joining(", "));
            // Like a command, this also reaches the other operators and the console.
            source.sendSuccess(() -> Component.literal("[QuietRestart] Settings changed. " + list), true);
            if (restartCountdown < 0 && hasPlayerVote()
                    && voters.size() >= requiredVotesFor(server.getPlayerCount())) {
                startVoteCountdown(server); // fewer votes are needed now
            }
            markDirtyAndSync(server);
        }
        return badPort;
    }

    /** Pausing also stops empty-server restarts and drops any vote in progress. Lasts until the next start. */
    public static void setVotingEnabled(MinecraftServer server, boolean value) {
        if (server == null || enabled == value) return;
        enabled = value;
        if (!value && restartCountdown < 0) clearVoteState();
        server.getPlayerList().broadcastSystemMessage(RestartMessages.votingToggled(value), false);
        markDirtyAndSync(server);
    }

    public static void withdrawVote(ServerPlayer player) {
        if (player == null || player.getServer() == null || restartCountdown >= 0) return;
        if (!voters.containsKey(player.getUUID())) return;
        withdrawnAtMs.put(player.getUUID(), System.currentTimeMillis());
        removeVote(player.getUUID());
        markDirtyAndSync(player.getServer());
    }

    /** Drops one vote. A vote with no in-game voters left is over. */
    private static void removeVote(UUID uuid) {
        voters.remove(uuid);
        lastVoterUuid = null;
        lastVoterName = "";
        for (Map.Entry<UUID, String> e : voters.entrySet()) {
            lastVoterUuid = e.getKey();
            lastVoterName = e.getValue();
        }
        if (restartCountdown < 0 && !hasPlayerVote()) clearVoteState();
    }

    /** Whether there is a restart or a vote to cancel. */
    static boolean isBusy() {
        return restartCountdown >= 0 || hasPlayerVote();
    }

    private static boolean hasPlayerVote() {
        return !voters.isEmpty();
    }

    public static int requiredVotesFor(int onlinePlayers) {
        return Math.max(1, (int) Math.ceil(Math.max(1, onlinePlayers)
                * QuietRestartConfig.VOTE_PERCENT.get() / 100.0));
    }

    public static void castVote(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return;
        castVoteInternal(server, player.getUUID(), player.getGameProfile().getName(), player);
    }

    /** A vote from the web console counts like one in the game. Returns what went wrong, or null. */
    static boolean hasVoted(UUID player) {
        return voters.containsKey(player);
    }

    static String voteFromWeb(ServerPlayer player) {
        if (player == null) return "Join the game to vote.";
        if (!enabled) return "Voting is paused.";
        if (restartCountdown >= 0) return "A restart is already scheduled.";
        if (voters.containsKey(player.getUUID())) {
            withdrawVote(player);
            return null;
        }
        castVote(player);
        return voters.containsKey(player.getUUID()) || restartCountdown >= 0 ? null : "Wait a few seconds before voting again.";
    }

    private static void castVoteInternal(MinecraftServer server, UUID uuid, String name, ServerPlayer feedback) {
        if (server == null || uuid == null) return;
        if (!enabled) {
            if (feedback != null) {
                feedback.sendSystemMessage(Component.literal("Voting is paused by an operator.")
                        .withStyle(ChatFormatting.GOLD));
            }
            return;
        }
        if (restartCountdown >= 0) {
            if (feedback != null) {
                feedback.sendSystemMessage(Component.literal("A restart is already scheduled.")
                        .withStyle(ChatFormatting.GOLD));
            }
            return;
        }
        if (voters.containsKey(uuid)) {
            if (feedback != null) {
                feedback.sendSystemMessage(Component.literal("You have already voted.")
                        .withStyle(ChatFormatting.GRAY));
            }
            return;
        }

        // Withdrawing and re-voting announces in chat each time, so slow it down.
        Long withdrawn = withdrawnAtMs.get(uuid);
        if (withdrawn != null && System.currentTimeMillis() - withdrawn < REVOTE_COOLDOWN_MS) {
            if (feedback != null) {
                feedback.sendSystemMessage(Component.literal("Wait a few seconds before voting again.")
                        .withStyle(ChatFormatting.GRAY));
            }
            return;
        }

        int requiredVotes = requiredVotesFor(server.getPlayerCount());
        boolean firstVote = voters.isEmpty();
        voters.put(uuid, name);
        lastVoterUuid = uuid;
        lastVoterName = name;
        reason = "Player vote";
        if (voteSecondsRemaining <= 0) {
            voteSecondsRemaining = QuietRestartConfig.VOTE_WINDOW_SECONDS.get();
            phaseTotalSeconds = voteSecondsRemaining;
        }

        int currentVotes = voters.size();
        server.getPlayerList().broadcastSystemMessage(
                firstVote
                        ? RestartMessages.voteStarted(lastVoterName, currentVotes, requiredVotes, voteSecondsRemaining)
                        : RestartMessages.voteCast(lastVoterName, currentVotes, requiredVotes, voteSecondsRemaining),
                false);
        if (firstVote) DiscordBridge.notice(lastVoterName + " started a vote to restart the server");

        if (currentVotes >= requiredVotes) {
            startVoteCountdown(server);
        } else {
            markDirtyAndSync(server);
        }
    }

    private static void startVoteCountdown(MinecraftServer server) {
        scheduleRestart(server, QuietRestartConfig.VOTE_COUNTDOWN_SECONDS.get(), "Vote passed");
    }

    public static void scheduleRestart(MinecraftServer server, int seconds, String restartReason) {
        if (server == null) return;
        restartCountdown = Math.max(1, seconds);
        phaseTotalSeconds = restartCountdown;
        emptyCountdown = false;
        reason = (restartReason == null || restartReason.isBlank()) ? "Scheduled Restart" : restartReason.strip();
        if (reason.length() > MAX_REASON) reason = reason.substring(0, MAX_REASON);
        server.getPlayerList().broadcastSystemMessage(
                RestartMessages.countdownWarning(restartCountdown, reason), false);
        DiscordBridge.notice("Restarting in " + RestartMessages.formatDuration(restartCountdown) + ": " + reason);
        updateMotd(server);
        markDirtyAndSync(server);
    }

    public static void cancelRestart(MinecraftServer server, String cancelReason) {
        if (server == null) return;
        clearVoteState();
        emptySeconds = 0;
        reason = (cancelReason == null || cancelReason.isBlank()) ? "Cancelled" : cancelReason;
        server.getPlayerList().broadcastSystemMessage(RestartMessages.cancelled(reason), false);
        DiscordBridge.notice("The restart is off: " + reason);
        updateMotd(server);
        markDirtyAndSync(server);
    }

    static String usualMotd(MinecraftServer server) {
        String motd = normalMotd != null ? normalMotd : server == null ? null : server.getMotd();
        return motd == null ? "" : motd;
    }

    /** Shows the countdown in the multiplayer server list, above the first line of the usual text. */
    private static void updateMotd(MinecraftServer server) {
        if (restartCountdown < 0) {
            if (normalMotd == null) return;
            server.setMotd(normalMotd);
            normalMotd = null;
        } else {
            if (normalMotd == null) normalMotd = server.getMotd() == null ? "" : server.getMotd();
            String when = restartCountdown == 0 ? "now"
                    : restartCountdown < 60 ? "in " + restartCountdown + "s"
                    : String.format(java.util.Locale.ROOT, "in %d:%02d", restartCountdown / 60, restartCountdown % 60);
            server.setMotd("\u00a7c\u00a7lRestarting " + when + "\u00a7r\n" + normalMotd.split("\n", 2)[0]);
        }
        server.invalidateStatus(); // otherwise the list lags by up to five seconds
    }

    public static void onPlayerLogout(MinecraftServer server, UUID uuid) {
        if (server == null || uuid == null) return;
        withdrawnAtMs.remove(uuid);
        if (voters.containsKey(uuid)) {
            removeVote(uuid);
            dirty = true; // synced on the next tick, once the player list is up to date
        }
    }

    public static void tick(MinecraftServer server) {
        if (server == null) return;
        if (++tickCounter < 20) return;
        tickCounter = 0;

        int online = server.getPlayerCount();
        if (online == 0) {
            emptySeconds++;
            if (enabled && restartCountdown < 0 && voteSecondsRemaining <= 0
                    && QuietRestartConfig.EMPTY_RESTART.get()
                    && (visitedSinceStart || !QuietRestartConfig.EMPTY_NEEDS_VISIT.get())
                    && emptySeconds >= QuietRestartConfig.EMPTY_LIMIT_SECONDS.get()) {
                scheduleRestart(server, QuietRestartConfig.VOTE_COUNTDOWN_SECONDS.get(), "Server empty");
                emptyCountdown = true;
            }
        } else {
            visitedSinceStart = true;
            emptySeconds = 0;
            if (emptyCountdown) {
                cancelRestart(server, "Someone joined");
            }
        }

        if (restartCountdown < 0) restartForUpdate(server);

        boolean active = restartCountdown >= 0 || voteSecondsRemaining > 0;
        if (restartCountdown >= 0) {
            restartCountdown = Math.max(0, restartCountdown - 1);
            updateMotd(server);
            if (restartCountdown == 0) {
                restartServer(server);
                return;
            }
            if (restartCountdown == 300 || restartCountdown == 60 || restartCountdown == 30
                    || restartCountdown == 10 || restartCountdown <= 3) {
                server.getPlayerList().broadcastSystemMessage(
                        RestartMessages.countdownWarning(restartCountdown, reason), false);
            }
        } else if (voteSecondsRemaining > 0) {
            voteSecondsRemaining--;
            if (voters.size() >= requiredVotesFor(online)) {
                // Someone who hadn't voted left, which lowered the bar.
                startVoteCountdown(server);
            } else if (voteSecondsRemaining == 0) {
                int expiredVotes = voters.size();
                clearVoteState();
                server.getPlayerList().broadcastSystemMessage(
                        RestartMessages.voteExpired(expiredVotes), false);
                markDirtyAndSync(server);
                return;
            }
        }

        // Only push status when something changed, while a vote/countdown is
        // running (clients animate from it), or on a slow heartbeat. This
        // replaces the old unconditional broadcast to every player each second.
        secondsSinceSync++;
        if (dirty || active) {
            syncAll(server);
            dirty = false;
            secondsSinceSync = 0;
        } else if (online > 0 && secondsSinceSync >= SYNC_HEARTBEAT_SECONDS) {
            syncAll(server);
            secondsSinceSync = 0;
        }
    }

    /** Once per version, so an update that doesn't load can't restart the server over and over. */
    private static void restartForUpdate(MinecraftServer server) {
        String version = Updater.readyVersion();
        if (version == null || !server.isDedicatedServer() || !relaunchAllowed()
                || !QuietRestartConfig.UPDATE_RESTART.get() || version.equals(updateTried)) return;
        updateTried = version;
        try {
            java.nio.file.Path record = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get()
                    .resolve("quietrestart-last-update.txt");
            if (java.nio.file.Files.exists(record)
                    && version.equals(java.nio.file.Files.readString(record).strip())) return;
            java.nio.file.Files.writeString(record, version);
        } catch (java.io.IOException e) {
            return; // without the record it could loop, so leave it for the next normal restart
        }
        server.getPlayerList().broadcastSystemMessage(RestartMessages.updateRestart(version), false);
        scheduleRestart(server, server.getPlayerCount() == 0 ? UPDATE_COUNTDOWN_EMPTY_SECONDS
                : UPDATE_COUNTDOWN_SECONDS, UPDATE_REASON + version);
    }

    private static boolean relaunchAllowed() {
        return !"false".equalsIgnoreCase(System.getProperty("quietrestart.autoRestart", "true"));
    }

    /**
     * Actually brings the server back up: spawns a fresh copy of this very
     * command line (it waits a few seconds so the port is free), then stops
     * this process. Falls back to a plain halt if relaunching isn't possible.
     * Disable with -Dquietrestart.autoRestart=false. Dedicated servers only.
     */
    private static void restartServer(MinecraftServer server) {
        if (relaunchAllowed() && server.isDedicatedServer()) {
            try {
                if (!HostRestart.start(server)) ServerRelaunch.start(net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get(), server.getRunningThread(),
                        org.apache.logging.log4j.LogManager::shutdown);
                for (ServerPlayer p : new ArrayList<>(server.getPlayerList().getPlayers())) {
                    p.connection.disconnect(Component.literal(
                            "The server is restarting. Try joining again in about a minute."));
                }
                DiscordBridge.restarting();
                System.out.println("[QuietRestart] The server is closing and starts again by itself.");
            } catch (Exception e) {
                if (reason.startsWith(UPDATE_REASON)) { // nobody asked for this one, so stay up
                    System.err.println("[QuietRestart] Could not restart for the update: " + e);
                    cancelRestart(server, "The update starts with the next restart");
                    return;
                }
                System.err.println("[QuietRestart] Auto-restart relaunch failed (" + e + "); stopping instead.");
            }
        }
        server.halt(false);
    }

    private static void clearVoteState() {
        voters.clear();
        lastVoterUuid = null;
        lastVoterName = "";
        voteSecondsRemaining = 0;
        phaseTotalSeconds = 0;
        emptyCountdown = false;
        restartCountdown = -1;
    }

    private static void markDirtyAndSync(MinecraftServer server) {
        dirty = true;
        syncAll(server);
        dirty = false;
        secondsSinceSync = 0;
    }

    public static void syncPlayer(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        ModNetwork.sendToPlayer(player, buildPacket(player.getServer(), player));
    }

    public static void syncAll(MinecraftServer server) {
        if (server == null || server.getPlayerCount() == 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ModNetwork.sendToPlayer(player, buildPacket(server, player));
        }
    }

    /** 0 means empty-server restarts are off. */
    private static int emptyLimitSeconds() {
        return QuietRestartConfig.EMPTY_RESTART.get() ? QuietRestartConfig.EMPTY_LIMIT_SECONDS.get() : 0;
    }

    private static S2CStatusPacket buildPacket(MinecraftServer server, ServerPlayer player) {
        long uptime = Math.max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L);
        int online = server.getPlayerCount();
        java.util.List<java.util.UUID> onlineUuids = new ArrayList<>(online);
        java.util.List<String> onlineNames = new ArrayList<>(online);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            onlineUuids.add(p.getUUID());
            onlineNames.add(p.getGameProfile().getName());
        }
        return new S2CStatusPacket(
                enabled,
                uptime,
                online,
                voters.size(),
                requiredVotesFor(online),
                voters.containsKey(player.getUUID()),
                restartCountdown,
                restartCountdown >= 0 ? 0 : voteSecondsRemaining,
                emptySeconds,
                emptyLimitSeconds(),
                restartCountdown >= 0 || voteSecondsRemaining > 0
                        ? phaseTotalSeconds : QuietRestartConfig.VOTE_WINDOW_SECONDS.get(),
                player.hasPermissions(2),
                lastVoterUuid != null,
                lastVoterUuid,
                lastVoterName,
                reason,
                new ArrayList<>(voters.keySet()),
                new ArrayList<>(voters.values()),
                onlineUuids,
                onlineNames,
                !ConfigEdits.chat()
        );
    }

    /** JSON snapshot for the web console. Call on the server thread. */
    /** The color of the bot's dot on Discord, and what it says next to it. */
    static String[] forBot(MinecraftServer server) {
        if (restartCountdown >= 0) {
            int minutes = (restartCountdown + 59) / 60;
            return new String[]{"dnd", restartCountdown < 60 ? "\ud83d\udd04 Restarting any moment now" : "\ud83d\udd04 Restarting in " + (minutes == 1 ? "1 minute" : minutes < 90 ? minutes + " minutes" : Math.round(minutes / 60f) + " hours")};
        }
        java.util.List<ServerPlayer> online = server.getPlayerList().getPlayers();
        if (!voters.isEmpty()) return new String[]{"online", "\ud83d\uddf3\ufe0f Restart vote: " + voters.size() + " of " + requiredVotesFor(online.size())};
        if (online.isEmpty()) return new String[]{"idle", "\ud83d\udca4 Nobody is playing right now"};
        String first = online.get(0).getGameProfile().getName();
        return new String[]{"online", "\u26cf\ufe0f " + (online.size() == 1 ? first + " is playing" : online.size() == 2 ? first + " and " + online.get(1).getGameProfile().getName() + " are playing"
                : online.size() + " of " + server.getMaxPlayers() + " players online")};
    }

    public static String statusJson(MinecraftServer server) {
        long uptime = Math.max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L);
        int online = server == null ? 0 : server.getPlayerCount();
        StringBuilder sb = new StringBuilder(384);
        sb.append('{');
        sb.append("\"enabled\":").append(enabled);
        sb.append(",\"server\":").append(jsonString(WebConsole.serverName(server)));
        sb.append(",\"maxPlayers\":").append(server == null ? 0 : server.getMaxPlayers());
        sb.append(",\"uptimeSeconds\":").append(uptime);
        sb.append(",\"onlinePlayers\":").append(online);
        sb.append(",\"votes\":").append(voters.size());
        sb.append(",\"requiredVotes\":").append(requiredVotesFor(online));
        sb.append(",\"restartCountdown\":").append(restartCountdown);
        sb.append(",\"voteSecondsRemaining\":").append(restartCountdown >= 0 ? 0 : voteSecondsRemaining);
        sb.append(",\"emptySeconds\":").append(emptySeconds);
        sb.append(",\"emptyLimitSeconds\":").append(emptyLimitSeconds());
        sb.append(",\"phaseTotalSeconds\":").append(phaseTotalSeconds);
        sb.append(",\"lastVoterName\":").append(jsonString(lastVoterName));
        sb.append(",\"reason\":").append(jsonString(reason));
        sb.append(",\"voters\":[");
        boolean first = true;
        for (String name : voters.values()) {
            if (!first) sb.append(',');
            sb.append(jsonString(name));
            first = false;
        }
        sb.append("],\"online\":[");
        if (server != null) {
            boolean firstOnline = true;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!firstOnline) sb.append(',');
                sb.append(jsonString(p.getGameProfile().getName()));
                firstOnline = false;
            }
        }
        sb.append(']');
        // The names above again, with what the page needs to show their heads.
        appendPlayers(sb, "voterHeads", voters);
        Map<UUID, String> players = new LinkedHashMap<>();
        if (server != null) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) players.put(p.getUUID(), p.getGameProfile().getName());
        }
        appendPlayers(sb, "players", players);
        return sb.append('}').toString();
    }

    private static void appendPlayers(StringBuilder sb, String key, Map<UUID, String> players) {
        sb.append(",\"").append(key).append("\":[");
        String comma = "";
        for (Map.Entry<UUID, String> p : players.entrySet()) {
            sb.append(comma).append("{\"id\":\"").append(p.getKey()).append("\",\"name\":").append(jsonString(p.getValue())).append('}');
            comma = ",";
        }
        sb.append(']');
    }

    private static String jsonString(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
