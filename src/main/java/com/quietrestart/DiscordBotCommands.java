package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;

/**
 * The bot's own commands on Discord. They only exist, and only work, in the Discord server of the connected
 * channel. Restarting takes the Manage Server permission there.
 */
final class DiscordBotCommands {
    private static final long ADMINISTRATOR = 1L << 3, MANAGE_SERVER = 1L << 5;
    private static final int STRING = 3, INTEGER = 4;
    private static final int GREEN = 0x57F287, RED = 0xED4245, GOLD = 0xF0B232;
    private static final int MAX_CARDS = 10; // Discord's limit for one message

    private DiscordBotCommands() {}

    static boolean isOn() {
        return ConfigEdits.get(QuietRestartConfig.DISCORD_COMMANDS);
    }

    private static List<JsonObject> all() {
        JsonObject restart = command("restart", "Restart the Minecraft server after a countdown", true);
        JsonObject minutes = option(INTEGER, "minutes", "How long to wait, 1 if left out");
        minutes.addProperty("min_value", 1);
        minutes.addProperty("max_value", RestartManager.MAX_SCHEDULE_SECONDS / 60);
        JsonObject reason = option(STRING, "reason", "Shown to the players");
        reason.addProperty("max_length", 60);
        JsonArray options = new JsonArray();
        options.add(minutes);
        options.add(reason);
        restart.add("options", options);
        return List.of(command("players", "See who is on the Minecraft server", false),
                command("status", "See how the Minecraft server is doing", false),
                restart, command("cancel", "Stop a restart or a vote on the Minecraft server", true));
    }

    private static JsonObject command(String name, String description, boolean managers) {
        JsonObject o = option(1, name, description); // 1: typed with a slash
        if (managers) o.addProperty("default_member_permissions", String.valueOf(MANAGE_SERVER));
        return o;
    }

    private static JsonObject option(int type, String name, String description) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        o.addProperty("name", name);
        o.addProperty("description", description);
        return o;
    }

    /** Adds or removes these commands and leaves any others the bot has. False if the bot isn't allowed to. */
    static boolean sync(String app, String guild, boolean wanted) throws Exception {
        String path = "/applications/" + app + "/guilds/" + guild + "/commands";
        var res = DiscordBridge.call("GET", path, null, true);
        if (res.statusCode() == 403) return false;
        if (res.statusCode() != 200) return true; // Discord has a bad moment; the next start tries again
        JsonArray there = JsonParser.parseString(res.body()).getAsJsonArray();
        for (JsonObject ours : all()) {
            JsonObject same = null;
            for (JsonElement e : there) {
                JsonObject o = e.getAsJsonObject();
                if (DiscordBridge.text(o, "name").equals(DiscordBridge.text(ours, "name"))
                        && DiscordBridge.text(o, "description").equals(DiscordBridge.text(ours, "description"))) same = o;
            }
            if (wanted && same == null && DiscordBridge.call("POST", path, ours, true).statusCode() == 403) return false;
            if (!wanted && same != null) DiscordBridge.call("DELETE", path + "/" + DiscordBridge.text(same, "id"), null, true);
        }
        return true;
    }

    /** Discord wants an answer within three seconds, so this doesn't wait behind the chat. */
    static void handle(MinecraftServer mc, String guild, JsonObject d) {
        if (d.get("type").getAsInt() != 2 || !d.has("data")) return;
        String path = "/interactions/" + DiscordBridge.text(d, "id") + "/" + DiscordBridge.text(d, "token") + "/callback";
        CompletableFuture.supplyAsync(() -> answer(mc, guild, d), mc).thenAcceptAsync(data -> {
            JsonObject body = new JsonObject();
            body.addProperty("type", 4);
            body.add("data", data);
            try {
                DiscordBridge.call("POST", path, body, false);
            } catch (Exception e) {
                System.err.println("[QuietRestart] Could not answer a Discord command: " + e.getClass().getSimpleName());
            }
        }).exceptionally(e -> {
            System.err.println("[QuietRestart] A Discord command failed: " + e);
            return null;
        });
    }

    private static JsonObject answer(MinecraftServer mc, String guild, JsonObject d) {
        // Anyone can add a public bot to a server of their own, where they may do everything.
        if (guild.isEmpty() || !guild.equals(DiscordBridge.text(d, "guild_id"))) return refuse("This bot belongs to another Discord server.");
        if (!isOn()) return refuse("Commands are turned off on the Minecraft server.");
        JsonObject data = d.getAsJsonObject("data");
        String name = DiscordBridge.text(data, "name");
        switch (name) {
            case "players":
                return players(mc);
            case "status":
                return status(mc);
            case "restart":
            case "cancel":
                break;
            default:
                return refuse("The Minecraft server doesn't know that command.");
        }
        if (!isManager(d)) return refuse("You need the Manage Server permission for that.");
        String who = DiscordText.nameOf(d.getAsJsonObject("member"));
        if (name.equals("cancel")) {
            if (!RestartManager.isBusy()) return refuse("There is no restart or vote to stop.");
            System.out.println("[QuietRestart] " + who + " cancelled the restart from Discord.");
            RestartManager.cancelRestart(mc, "Cancelled by " + who + " on Discord");
            return card("The restart is off.", GREEN);
        }
        int minutes = 1;
        String reason = "";
        if (data.has("options")) {
            for (JsonElement e : data.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (DiscordBridge.text(o, "name").equals("minutes")) minutes = o.get("value").getAsInt();
                else if (DiscordBridge.text(o, "name").equals("reason")) reason = DiscordText.plain(DiscordBridge.text(o, "value"));
            }
        }
        int seconds = Math.max(1, Math.min(RestartManager.MAX_SCHEDULE_SECONDS / 60, minutes)) * 60;
        System.out.println("[QuietRestart] " + who + " scheduled a restart from Discord.");
        RestartManager.scheduleRestart(mc, seconds, reason.isEmpty() ? "Scheduled by " + who + " on Discord" : reason);
        return card("The server restarts in " + RestartMessages.formatDuration(seconds) + ". Stop it with /cancel.", GOLD);
    }

    /** Checked here too, because a server's owner can give everyone the command. */
    private static boolean isManager(JsonObject d) {
        try {
            return (Long.parseLong(DiscordBridge.text(d.getAsJsonObject("member"), "permissions")) & (ADMINISTRATOR | MANAGE_SERVER)) != 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static JsonObject players(MinecraftServer mc) {
        List<ServerPlayer> online = mc.getPlayerList().getPlayers();
        int shown = online.size() < MAX_CARDS ? online.size() : MAX_CARDS - 1;
        JsonObject first = new JsonObject();
        first.addProperty("title", online.isEmpty() ? "Nobody is online" : online.size() + " of " + mc.getMaxPlayers() + " players online");
        first.addProperty("color", online.isEmpty() ? GOLD : GREEN);
        if (shown < online.size()) {
            StringJoiner rest = new StringJoiner(", ", "Also here: ", "");
            for (ServerPlayer p : online.subList(shown, online.size())) rest.add(DiscordText.escape(p.getGameProfile().getName()));
            first.addProperty("description", DiscordText.cut(rest.toString(), 2000));
        }
        JsonArray cards = new JsonArray();
        cards.add(first);
        for (ServerPlayer p : online.subList(0, shown)) {
            String name = p.getGameProfile().getName();
            cards.add(DiscordBridge.embed(name, DiscordBridge.headOf(p.getUUID(), name), GREEN).getAsJsonArray("embeds").get(0));
        }
        return message(cards);
    }

    private static JsonObject status(MinecraftServer mc) {
        JsonObject now = JsonParser.parseString(RestartManager.statusJson(mc)).getAsJsonObject();
        int countdown = now.get("restartCountdown").getAsInt(), votes = now.get("votes").getAsInt();
        JsonObject embed = new JsonObject();
        embed.addProperty("title", DiscordText.escape(DiscordBridge.text(now, "server")));
        embed.addProperty("description", countdown >= 0 ? "Restarting in " + RestartMessages.formatDuration(countdown) : "Online");
        embed.addProperty("color", countdown >= 0 ? GOLD : GREEN);
        JsonArray fields = new JsonArray();
        fields.add(field("Players", now.get("onlinePlayers").getAsInt() + " of " + now.get("maxPlayers").getAsInt()));
        fields.add(field("Up for", upFor(now.get("uptimeSeconds").getAsLong())));
        if (votes > 0) fields.add(field("Restart votes", votes + " of " + now.get("requiredVotes").getAsInt()));
        embed.add("fields", fields);
        JsonArray cards = new JsonArray();
        cards.add(embed);
        return message(cards);
    }

    private static String upFor(long seconds) {
        long days = seconds / 86_400, hours = seconds / 3_600 % 24, minutes = seconds / 60 % 60;
        return days > 0 ? days + "d " + hours + "h" : hours > 0 ? hours + "h " + minutes + "m" : minutes > 0 ? minutes + "m" : seconds + "s";
    }

    private static JsonObject field(String name, String value) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("value", value);
        o.addProperty("inline", true);
        return o;
    }

    private static JsonObject card(String text, int color) {
        JsonObject embed = new JsonObject();
        embed.addProperty("description", text);
        embed.addProperty("color", color);
        JsonArray cards = new JsonArray();
        cards.add(embed);
        return message(cards);
    }

    /** Only the person who typed the command sees this. */
    private static JsonObject refuse(String why) {
        JsonObject o = card(why, RED);
        o.addProperty("flags", 1 << 6);
        return o;
    }

    private static JsonObject message(JsonArray cards) {
        JsonObject o = DiscordBridge.message("");
        o.add("embeds", cards);
        return o;
    }
}
