package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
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
    private static final String REFRESH = "quietrestart:status";
    private static final int MAX_NAMES = 20;
    private static final double GB = 1024 * 1024 * 1024;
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
                command("vote", "Vote to restart the Minecraft server while you play, or take your vote back", false),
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
        int type = d.get("type").getAsInt(); // 2: a command, 3: a button
        if (type != 2 && type != 3 || !d.has("data")) return;
        boolean again = type == 3;
        if (again && !REFRESH.equals(DiscordBridge.text(d.getAsJsonObject("data"), "custom_id"))) return;
        String path = "/interactions/" + DiscordBridge.text(d, "id") + "/" + DiscordBridge.text(d, "token") + "/callback";
        CompletableFuture.supplyAsync(() -> {
            JsonObject data = answer(mc, guild, d);
            return new Answer(data, data.has("components") ? icon(mc) : null);
        }, mc).thenAcceptAsync(answer -> {
            JsonObject data = answer.data;
            if (answer.icon != null) addIcon(data);
            JsonObject body = new JsonObject();
            body.addProperty("type", again && data.has("components") ? 7 : 4); // 7 changes the message, 4 is a new one
            body.add("data", data);
            try {
                int status = DiscordBridge.answer(path, body, answer.icon);
                if (status == 400 && withoutPage(data)) status = DiscordBridge.answer(path, body, answer.icon);
                if (status >= 300) System.err.println("[QuietRestart] Discord refused an answer to a command: " + status);
            } catch (Exception e) {
                System.err.println("[QuietRestart] Could not answer a Discord command: " + e.getClass().getSimpleName());
            }
        }).exceptionally(e -> {
            System.err.println("[QuietRestart] A Discord command failed: " + e);
            return null;
        });
    }

    private record Answer(JsonObject data, byte[] icon) {}

    private static JsonObject answer(MinecraftServer mc, String guild, JsonObject d) {
        // Anyone can add a public bot to a server of their own, where they may do everything.
        if (guild.isEmpty() || !guild.equals(DiscordBridge.text(d, "guild_id"))) return refuse("This bot belongs to another Discord server.");
        if (!isOn()) return refuse("Commands are turned off on the Minecraft server.");
        JsonObject data = d.getAsJsonObject("data");
        String name = d.get("type").getAsInt() == 3 ? "status" : DiscordBridge.text(data, "name");
        switch (name) {
            case "players":
                return players(mc);
            case "status":
                return status(mc);
            case "vote":
                return vote(mc, d);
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

    private static JsonObject vote(MinecraftServer mc, JsonObject d) {
        var link = DiscordLinks.find(DiscordBridge.text(d.getAsJsonObject("member").getAsJsonObject("user"), "id"));
        if (link == null) return refuse("Connect your account first. Type /qr login in Minecraft, open the link and press Connect Discord.");
        boolean before = RestartManager.hasVoted(link.getKey());
        String problem = RestartManager.voteFromWeb(mc.getPlayerList().getPlayer(link.getKey()));
        if (problem != null) return refuse(problem);
        JsonObject now = JsonParser.parseString(RestartManager.statusJson(mc)).getAsJsonObject();
        String name = DiscordText.escape(link.getValue().player());
        return before ? card(name + " took their vote back.", GOLD) : now.get("restartCountdown").getAsInt() >= 0
                ? card(name + " voted, and that was enough. The server restarts " + in(now.get("restartCountdown").getAsInt()) + ".", GREEN)
                : card(name + " voted to restart: **" + now.get("votes").getAsInt() + "** of " + now.get("requiredVotes").getAsInt() + ".", GREEN);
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

    /** The times count by themselves on Discord, and the button brings the rest up to date. */
    private static JsonObject status(MinecraftServer mc) {
        JsonObject now = JsonParser.parseString(RestartManager.statusJson(mc)).getAsJsonObject();
        int countdown = now.get("restartCountdown").getAsInt(), votes = now.get("votes").getAsInt();
        int online = now.get("onlinePlayers").getAsInt(), max = now.get("maxPlayers").getAsInt();
        float tickMs = mc.getAverageTickTime();
        double speed = Math.min(20, 1000 / Math.max(1, tickMs));
        String reason = DiscordBridge.text(now, "reason"), page = ConfigEdits.get(QuietRestartConfig.WEB_ENABLED) ? WebConsole.address() : "";

        JsonObject embed = new JsonObject();
        embed.addProperty("title", DiscordText.cut(DiscordText.escape(DiscordBridge.text(now, "server")), 250));
        if (!page.isEmpty()) embed.addProperty("url", page);
        embed.addProperty("description", countdown >= 0
                ? "\ud83d\udfe0 **Restarting " + in(countdown) + "**" + (reason.isEmpty() ? "" : "\n" + DiscordText.escape(reason))
                : speed >= 18 ? "\ud83d\udfe2 **Online** and running smoothly"
                : speed >= 12 ? "\ud83d\udfe1 **Online**, but a little slow" : "\ud83d\udd34 **Online**, but very slow");
        embed.addProperty("color", countdown >= 0 || speed < 18 ? speed < 12 && countdown < 0 ? RED : GOLD : GREEN);

        JsonArray fields = new JsonArray();
        fields.add(field("Players", bar(online, max) + "  **" + online + "** of " + max + names(mc.getPlayerList().getPlayers()), false));
        if (votes > 0 && countdown < 0) {
            fields.add(field("Restart vote", bar(votes, now.get("requiredVotes").getAsInt()) + "  **" + votes + "** of "
                    + now.get("requiredVotes").getAsInt() + ", ends " + in(now.get("voteSecondsRemaining").getAsInt()), false));
        }
        fields.add(field("Started", in(-now.get("uptimeSeconds").getAsLong()), true));
        fields.add(field("Speed", String.format(Locale.ROOT, "%.0f of 20 TPS", speed), true));
        Runtime r = Runtime.getRuntime();
        fields.add(field("Memory", String.format(Locale.ROOT, "%.1f of %.1f GB", (r.totalMemory() - r.freeMemory()) / GB, r.maxMemory() / GB), true));
        embed.add("fields", fields);

        JsonObject footer = new JsonObject();
        footer.addProperty("text", "Minecraft " + mc.getServerVersion() + " with " + ModList.get().size() + " mods");
        embed.add("footer", footer);
        embed.addProperty("timestamp", Instant.now().toString());
        JsonArray cards = new JsonArray();
        cards.add(embed);
        JsonObject out = message(cards);

        JsonArray buttons = new JsonArray();
        JsonObject refresh = button("Refresh", 2);
        refresh.addProperty("custom_id", REFRESH);
        buttons.add(refresh);
        if (!page.isEmpty()) {
            JsonObject open = button("Open web page", 5);
            open.addProperty("url", page);
            buttons.add(open);
        }
        JsonObject row = new JsonObject();
        row.addProperty("type", 1);
        row.add("components", buttons);
        JsonArray rows = new JsonArray();
        rows.add(row);
        out.add("components", rows);
        return out;
    }

    /** Discord refuses some addresses, like localhost. The rest of the message is still worth showing. */
    private static boolean withoutPage(JsonObject data) {
        boolean had = data.getAsJsonArray("embeds").get(0).getAsJsonObject().remove("url") != null;
        if (had) data.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("components").remove(1);
        return had;
    }

    /** The server's own icon, or null. */
    private static byte[] icon(MinecraftServer mc) {
        return mc.getStatus() == null ? null : mc.getStatus().favicon().map(ServerStatus.Favicon::iconBytes).orElse(null);
    }

    private static void addIcon(JsonObject data) {
        JsonObject picture = new JsonObject(), file = new JsonObject();
        picture.addProperty("url", "attachment://icon.png");
        data.getAsJsonArray("embeds").get(0).getAsJsonObject().add("thumbnail", picture);
        file.addProperty("id", 0);
        file.addProperty("filename", "icon.png");
        JsonArray files = new JsonArray();
        files.add(file);
        data.add("attachments", files);
    }

    private static JsonObject button(String label, int style) {
        JsonObject o = new JsonObject();
        o.addProperty("type", 2);
        o.addProperty("style", style);
        o.addProperty("label", label);
        return o;
    }

    /** Discord turns this into "in 2 minutes" or "3 hours ago" and keeps it right. */
    private static String in(long seconds) {
        return "<t:" + (System.currentTimeMillis() / 1000 + seconds) + ":R>";
    }

    private static String bar(int part, int of) {
        int full = part <= 0 ? 0 : Math.max(1, Math.min(10, Math.round(part * 10f / Math.max(1, of))));
        return "\u25b0".repeat(full) + "\u25b1".repeat(10 - full);
    }

    private static String names(List<ServerPlayer> online) {
        if (online.isEmpty()) return "";
        StringJoiner out = new StringJoiner(", ", "\n", online.size() > MAX_NAMES ? " and " + (online.size() - MAX_NAMES) + " more" : "");
        for (ServerPlayer p : online.subList(0, Math.min(MAX_NAMES, online.size()))) out.add(DiscordText.escape(p.getGameProfile().getName()));
        return out.toString();
    }

    private static JsonObject field(String name, String value, boolean inline) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("value", value);
        o.addProperty("inline", inline);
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
