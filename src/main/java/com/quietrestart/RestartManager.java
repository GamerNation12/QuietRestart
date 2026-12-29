package com.quietrestart;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class RestartManager {
    private static final int VOTE_WINDOW_SECONDS = 60;
    private static final int VOTE_COUNTDOWN_SECONDS = 30;
    private static final int EMPTY_LIMIT_SECONDS = 300;
    private static final int SYNC_HEARTBEAT_SECONDS = 15;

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

    private static UUID lastVoterUuid = null;
    private static String lastVoterName = "";
    private static String reason = "Scheduled Restart";

    private RestartManager() {}

    public static void resetForServerStart() {
        startTimeMs = System.currentTimeMillis();
        tickCounter = 0;
        secondsSinceSync = 0;
        dirty = false;
        voters.clear();
        voteSecondsRemaining = 0;
        restartCountdown = -1;
        emptySeconds = 0;
        lastVoterUuid = null;
        lastVoterName = "";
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
                .then(Commands.literal("cancel")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            cancelRestart(ctx.getSource().getServer(), "Cancelled by operator");
                            return 1;
                        }))
                .then(Commands.literal("schedule")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 3600))
                                .executes(ctx -> {
                                    int sec = IntegerArgumentType.getInteger(ctx, "seconds");
                                    scheduleRestart(ctx.getSource().getServer(), sec, "Operator scheduled");
                                    return 1;
                                })));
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

    public static void forceRestart(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        if (!player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("Only operators can force a restart.")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        scheduleRestart(player.getServer(), 10, "Forced by " + player.getGameProfile().getName());
    }

    public static int requiredVotesFor(int onlinePlayers) {
        return Math.max(1, (int) Math.ceil(Math.max(1, onlinePlayers) * 0.6));
    }

    private static final UUID WEB_VOTER_UUID =
            UUID.nameUUIDFromBytes("quietrestart-web-console".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    public static void castVote(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return;
        castVoteInternal(server, player.getUUID(), player.getGameProfile().getName(), player);
    }

    /** Vote cast from the web console (no in-game player attached). */
    public static void castWebVote(MinecraftServer server) {
        if (server == null) return;
        castVoteInternal(server, WEB_VOTER_UUID, "Web Console", null);
    }

    private static void castVoteInternal(MinecraftServer server, UUID uuid, String name, ServerPlayer feedback) {
        if (!enabled || server == null || uuid == null) return;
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

        int requiredVotes = requiredVotesFor(server.getPlayerCount());
        boolean firstVote = voters.isEmpty();
        voters.put(uuid, name);
        lastVoterUuid = uuid;
        lastVoterName = name;
        reason = "Player vote";
        if (voteSecondsRemaining <= 0) {
            voteSecondsRemaining = VOTE_WINDOW_SECONDS;
        }

        int currentVotes = voters.size();
        server.getPlayerList().broadcastSystemMessage(
                firstVote
                        ? RestartMessages.voteStarted(lastVoterName, currentVotes, requiredVotes, voteSecondsRemaining)
                        : RestartMessages.voteCast(lastVoterName, currentVotes, requiredVotes, voteSecondsRemaining),
                false);

        if (currentVotes >= requiredVotes) {
            restartCountdown = VOTE_COUNTDOWN_SECONDS;
            reason = "Vote threshold reached";
            server.getPlayerList().broadcastSystemMessage(
                    RestartMessages.countdownWarning(restartCountdown, reason), false);
        }

        markDirtyAndSync(server);
    }

    public static void scheduleRestart(MinecraftServer server, int seconds, String restartReason) {
        if (server == null) return;
        restartCountdown = Math.max(1, seconds);
        reason = (restartReason == null || restartReason.isBlank()) ? "Scheduled Restart" : restartReason;
        server.getPlayerList().broadcastSystemMessage(
                RestartMessages.countdownWarning(restartCountdown, reason), false);
        markDirtyAndSync(server);
    }

    public static void cancelRestart(MinecraftServer server, String cancelReason) {
        if (server == null) return;
        clearVoteState();
        emptySeconds = 0;
        reason = (cancelReason == null || cancelReason.isBlank()) ? "Cancelled" : cancelReason;
        server.getPlayerList().broadcastSystemMessage(RestartMessages.cancelled(reason), false);
        markDirtyAndSync(server);
    }

    public static void onPlayerLogout(MinecraftServer server, UUID uuid) {
        if (server == null || uuid == null) return;
        if (uuid.equals(lastVoterUuid)) {
            lastVoterUuid = null;
            lastVoterName = "";
        }
        if (voters.remove(uuid) != null) {
            markDirtyAndSync(server);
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
                    && emptySeconds >= EMPTY_LIMIT_SECONDS) {
                scheduleRestart(server, VOTE_COUNTDOWN_SECONDS, "Server empty");
            }
        } else {
            emptySeconds = 0;
        }

        boolean active = restartCountdown >= 0 || voteSecondsRemaining > 0;
        if (restartCountdown >= 0) {
            if (restartCountdown == 60 || restartCountdown == 30 || restartCountdown == 15
                    || restartCountdown <= 10) {
                server.getPlayerList().broadcastSystemMessage(
                        RestartMessages.countdownWarning(restartCountdown, reason), false);
            }
            if (restartCountdown == 0) {
                restartServer(server);
                return;
            }
            restartCountdown--;
        } else if (voteSecondsRemaining > 0) {
            voteSecondsRemaining--;
            if (voteSecondsRemaining == 0) {
                int expiredVotes = voters.size();
                clearVoteState();
                reason = "Player vote";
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

    /**
     * Actually brings the server back up: spawns a fresh copy of this very
     * command line (it waits a few seconds so the port is free), then stops
     * this process. Falls back to a plain halt if relaunching isn't possible.
     * Disable with -Dquietrestart.autoRestart=false. Dedicated servers only.
     */
    private static void restartServer(MinecraftServer server) {
        boolean auto = !"false".equalsIgnoreCase(System.getProperty("quietrestart.autoRestart", "true"));
        if (auto && server.isDedicatedServer()) {
            try {
                boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
                String cmdLine = ownCommandLine(windows);
                if (cmdLine != null) {
                    java.nio.file.Path gameDir = net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get();
                    java.nio.file.Path scriptPath = gameDir.resolve(windows
                            ? "quietrestart-relaunch.bat" : "quietrestart-relaunch.sh");
                    String script = relaunchScript(cmdLine, gameDir.toString(), windows);
                    java.nio.file.Files.writeString(scriptPath, script);
                    ProcessBuilder pb = windows
                            ? new ProcessBuilder("cmd.exe", "/c", scriptPath.toString())
                            : new ProcessBuilder("/bin/sh", scriptPath.toString());
                    pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                    pb.redirectError(ProcessBuilder.Redirect.DISCARD);
                    pb.start();
                    System.out.println("[QuietRestart] Restarting server via relaunch script: " + scriptPath);
                    server.halt(false);
                    return;
                }
                System.err.println("[QuietRestart] Could not read own command line; stopping instead of restarting.");
            } catch (Exception e) {
                System.err.println("[QuietRestart] Auto-restart relaunch failed (" + e + "); stopping instead.");
            }
        }
        server.halt(false);
    }

    /**
     * This process's own command line, quoted for a shell. Prefers
     * ProcessHandle (structured args); falls back to sun.java.command.
     */
    private static String ownCommandLine(boolean windows) {
        ProcessHandle.Info info = ProcessHandle.current().info();
        String exe = info.command().orElse(null);
        String[] args = info.arguments().orElse(null);
        if ((args == null || args.length == 0)) {
            String sun = System.getProperty("sun.java.command", "");
            java.util.List<String> tokens = tokenizeCommand(sun);
            if (!tokens.isEmpty()) {
                if (exe == null) exe = tokens.remove(0);
                args = tokens.toArray(new String[0]);
            }
        }
        if (exe == null) {
            String javaHome = System.getProperty("java.home", "");
            exe = javaHome + java.io.File.separator + "bin" + java.io.File.separator + (windows ? "java.exe" : "java");
        }
        if (args == null) return null;
        StringBuilder cmd = new StringBuilder(quoteArg(exe, windows));
        for (String a : args) {
            cmd.append(' ').append(quoteArg(a, windows));
        }
        return cmd.toString();
    }

    /** Split a command string on spaces, respecting double quotes. */
    private static java.util.List<String> tokenizeCommand(String s) {
        java.util.List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        boolean has = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                has = true;
            } else if (!inQuotes && Character.isWhitespace(c)) {
                if (has) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    has = false;
                }
            } else {
                cur.append(c);
                has = true;
            }
        }
        if (has) out.add(cur.toString());
        return out;
    }

    /**
     * Waits for this process to release the port/world lock, then runs the
     * server command, retrying a few times if it dies immediately (e.g. port
     * still bound). A graceful stop (exit 0) ends the loop without relaunching.
     * Windows note: `timeout` fails without a console, so `ping` is the wait.
     */
    private static String relaunchScript(String cmdLine, String gameDir, boolean windows) {
        if (windows) {
            return "@echo off\r\n"
                    + "cd /d \"" + gameDir + "\"\r\n"
                    + "ping -n 13 127.0.0.1 >nul\r\n"
                    + "set tries=0\r\n"
                    + ":run\r\n"
                    + cmdLine + "\r\n"
                    + "if %ERRORLEVEL%==0 exit /b 0\r\n"
                    + "set /a tries+=1\r\n"
                    + "if %tries% GEQ 12 exit /b 1\r\n"
                    + "ping -n 6 127.0.0.1 >nul\r\n"
                    + "goto run\r\n";
        }
        return "#!/bin/sh\n"
                + "cd '" + gameDir.replace("'", "'\\''") + "'\n"
                + "sleep 12\n"
                + "tries=0\n"
                + "while [ $tries -lt 12 ]; do\n"
                + "  " + cmdLine + "\n"
                + "  rc=$?\n"
                + "  [ $rc -eq 0 ] && exit 0\n"
                + "  tries=$((tries+1))\n"
                + "  sleep 5\n"
                + "done\n"
                + "exit 1\n";
    }

    private static String quoteArg(String arg, boolean windows) {
        if (arg.isEmpty()) return windows ? "\"\"" : "''";
        if (windows) {
            boolean needs = arg.chars().anyMatch(c -> c == ' ' || c == '\t' || c == '"' || c == '&'
                    || c == '|' || c == '<' || c == '>' || c == '^' || c == '%');
            return needs ? "\"" + arg.replace("\"", "\\\"") + "\"" : arg;
        }
        boolean needs = arg.chars().anyMatch(c -> !(Character.isLetterOrDigit(c) || "_@%+=:,./-".indexOf(c) >= 0));
        return needs ? "'" + arg.replace("'", "'\\''") + "'" : arg;
    }

    private static void clearVoteState() {
        voters.clear();
        voteSecondsRemaining = 0;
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
                EMPTY_LIMIT_SECONDS,
                player.hasPermissions(2),
                lastVoterUuid != null,
                lastVoterUuid,
                lastVoterName,
                reason,
                new ArrayList<>(voters.keySet()),
                new ArrayList<>(voters.values()),
                onlineUuids,
                onlineNames
        );
    }

    /** JSON snapshot for the web console. Call on the server thread. */
    public static String statusJson(MinecraftServer server) {
        long uptime = Math.max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L);
        int online = server == null ? 0 : server.getPlayerCount();
        StringBuilder sb = new StringBuilder(384);
        sb.append('{');
        sb.append("\"enabled\":").append(enabled);
        sb.append(",\"uptimeSeconds\":").append(uptime);
        sb.append(",\"onlinePlayers\":").append(online);
        sb.append(",\"votes\":").append(voters.size());
        sb.append(",\"requiredVotes\":").append(requiredVotesFor(online));
        sb.append(",\"restartCountdown\":").append(restartCountdown);
        sb.append(",\"voteSecondsRemaining\":").append(restartCountdown >= 0 ? 0 : voteSecondsRemaining);
        sb.append(",\"emptySeconds\":").append(emptySeconds);
        sb.append(",\"emptyLimitSeconds\":").append(EMPTY_LIMIT_SECONDS);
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
        sb.append("]}");
        return sb.toString();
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
