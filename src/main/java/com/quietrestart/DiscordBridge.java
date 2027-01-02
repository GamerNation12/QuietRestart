package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.quietrestart.network.S2CDiscordPacket;
import com.quietrestart.network.S2CSettingsPacket;
import net.minecraft.server.MinecraftServer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Connects the game's chat to one Discord channel through the server owner's own bot. Messages from
 * the game are posted with the player's name and head, and the channel's messages show in the game.
 */
final class DiscordBridge {
    /** Another address is only for testing. The bot's token is sent there. */
    private static final String API = System.getProperty("quietrestart.discordApi", "https://discord.com/api/v10");
    private static final String AGENT = "DiscordBot (https://github.com/GamerNation12/QuietRestart, " + Updater.currentVersion() + ")";
    private static final int INTENTS = 1 | 1 << 3 | 1 << 9 | 1 << 10 | 1 << 12 | 1 << 15; // servers, their emojis, messages and reactions, private messages, and what messages say
    /** See the channel, write, embed, and manage webhooks (for the players' names and heads). */
    private static final long PERMISSIONS = 1L << 6 | 1L << 10 | 1L << 11 | 1L << 14 | 1L << 16 | 1L << 29;
    private static final long PICTURE_WAIT_MS = 3500L;
    /** Messages that are just a link, until Discord has its picture. Only used on the link thread. */
    private static final Map<String, JsonObject> expecting = new HashMap<>();
    private static final String WEBHOOK_NAME = "QuietRestart";
    private static final String CODE_LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final String NO_WEBHOOKS = "Heads need Manage Webhooks. Press Invite the bot, allow it, then Refresh.";
    private static final String NO_REACTIONS = "The bot may not add reactions. Press Invite the bot, allow it, then Refresh.";
    /** The bot tried to react for a player and wasn't allowed. */
    private static volatile boolean reactionsRefused = false;
    private static volatile String botUser = "";
    private static final String NO_COMMANDS = "The bot may not add its commands. Press Invite the bot again, then Refresh.";
    static final int CODE_MINUTES = 10;
    private static final int MAX_WAITING = 200, MAX_RETRY_SECONDS = 300, MAX_SERVERS = 20, MAX_CHANNELS = 200;
    private static final int GREEN = 0x57F287, GRAY = 0x80848E, RED = 0xED4245, GOLD = 0xF0B232;

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(8)).build();
    private static final SecureRandom RANDOM = new SecureRandom();
    /** The connection lives on one thread, and posting on another, so a slow post never delays a heartbeat. */
    private static final ScheduledExecutorService link = thread("QuietRestart Discord");
    private static final ScheduledExecutorService sender = thread("QuietRestart Discord sender");
    private static final AtomicInteger waiting = new AtomicInteger();

    private static volatile MinecraftServer server;
    private static volatile DiscordSettings settings = DiscordSettings.NONE;
    private static volatile Socket socket;
    private static volatile String botId = "", botName = "", channelName = "", problem = "", guild = "";
    private static volatile String webhook; // null: not looked up yet, "": the bot isn't allowed to use one
    private static volatile long webhookAgainAt = 0L;
    private static volatile boolean commandsRefused = false;
    private static volatile boolean saidOnline = false, restarting = false;
    private static volatile CompletableFuture<Void> settled = CompletableFuture.completedFuture(null);
    /** Of every server the bot is in: the server's id to its emojis. */
    private static final Map<String, Map<String, String>> emojis = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String code = "";
    private static volatile long codeUntil = 0L;
    private static int retrySeconds = 5;
    private static ScheduledFuture<?> retry;

    private DiscordBridge() {}

    private static ScheduledExecutorService thread(String name) {
        return Executors.newSingleThreadScheduledExecutor(task -> {
            Thread t = new Thread(task, name);
            t.setDaemon(true);
            return t;
        });
    }

    // ---- Starting and stopping ----

    static void start(MinecraftServer mc) {
        if (!WebConsole.available(mc)) return;
        if (!ConfigEdits.get(QuietRestartConfig.DISCORD_BOT)) {
            settings = DiscordSettings.load(); // still says who manages the bot
            return;
        }
        server = mc;
        saidOnline = restarting = false;
        refresh();
    }

    /** Reads the file again and connects if needed. Done once it's clear whether that works. */
    static CompletableFuture<Void> refresh() {
        DiscordSettings now = DiscordSettings.load();
        Socket s = socket;
        if (now.token().equals(settings.token()) && s != null && s.ready && problem.isEmpty()) {
            if (!now.equals(settings)) use(now); // changed by hand
            return CompletableFuture.completedFuture(null);
        }
        settings = now;
        CompletableFuture<Void> done = new CompletableFuture<>();
        settled = done;
        link.execute(() -> {
            disconnect();
            problem = "";
            retrySeconds = 5;
            if (now.token().isEmpty() || server == null) done.complete(null);
            else connect();
        });
        return done.completeOnTimeout(null, 15, TimeUnit.SECONDS);
    }

    static void restarting() {
        restarting = true;
    }

    /** Waits a moment, so the last message still gets out before the server is gone. */
    /** After the bot was turned on or off in the settings. */
    static void turned(MinecraftServer mc) {
        if (ConfigEdits.get(QuietRestartConfig.DISCORD_BOT)) start(mc);
        else {
            saidOnline = false; // the server isn't going anywhere
            stop();
        }
    }

    static void stop() {
        if (server == null) return;
        boolean told = isLinked() && saidOnline;
        MinecraftServer old = server;
        server = null; // everyone leaving now isn't news
        if (told) {
            event(null, null, restarting ? "The server is restarting" : "The server is offline", restarting ? GOLD : RED);
            try {
                sender.submit(() -> {}).get(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                System.err.println("[QuietRestart] Discord did not take the last message in time.");
            }
        }
        link.execute(() -> {
            if (server == null || server == old) disconnect();
        });
    }

    private static void disconnect() {
        if (retry != null) retry.cancel(false);
        Socket s = socket;
        socket = null;
        if (s != null) s.close();
    }

    // ---- What the command shows ----

    static String manager() {
        return settings.manager();
    }

    static void setManager(String name) {
        settings = new DiscordSettings(settings.token(), settings.channel(), name, settings.more());
        settings.save();
    }

    /** For the settings screen. */
    static int state() {
        return !hasToken() ? S2CSettingsPacket.DISCORD_NO_TOKEN : !problem.isEmpty() || !isReady() ? S2CSettingsPacket.DISCORD_PROBLEM
                : isLinked() ? S2CSettingsPacket.DISCORD_LINKED : S2CSettingsPacket.DISCORD_NO_CHANNEL;
    }

    static boolean hasToken() {
        return !settings.token().isEmpty();
    }

    static boolean isReady() {
        Socket s = socket;
        return s != null && s.ready;
    }

    static boolean isLinked() {
        return hasToken() && !settings.channel().isEmpty();
    }

    static String botName() {
        return botName;
    }

    static String channelName() {
        return channelName.isEmpty() ? "your channel" : "#" + channelName;
    }

    /** What is wrong and how to fix it, or an empty text. */
    static String problem() {
        return server == null && hasToken() ? "The bot is turned off. Turn it on in /qr settings > Features." : problem;
    }

    static String inviteUrl() {
        return "https://discord.com/oauth2/authorize?client_id=" + botId + "&scope=bot+applications.commands&permissions=" + PERMISSIONS;
    }

    /** Typing this in a channel connects it. It proves that an operator of this server wants that. */
    static String newCode() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 8; i++) out.append(i == 4 ? "-" : "").append(CODE_LETTERS.charAt(RANDOM.nextInt(CODE_LETTERS.length())));
        codeUntil = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(CODE_MINUTES);
        return code = out.toString();
    }

    // ---- Setting it up from the game ----

    static String channel() {
        return settings.channel();
    }

    private interface Question<T> {
        T ask() throws Exception;
    }

    private static <T> CompletableFuture<T> ask(Question<T> question) {
        CompletableFuture<T> answer = new CompletableFuture<>();
        sender.execute(() -> {
            try {
                answer.complete(question.ask());
            } catch (Exception e) {
                answer.completeExceptionally(e);
            }
        });
        return answer;
    }

    /** Asks Discord before anything is saved, so a typo never replaces a token that works. */
    static CompletableFuture<String> checkToken(String token) {
        return ask(() -> {
            int status = call("GET", "/users/@me", null, token).statusCode();
            if (status == 401) return "Discord doesn't accept this token. Copy a new one from the bot's Bot page.";
            return status == 200 ? "" : "Discord could not check the token. Try again in a moment.";
        });
    }

    static void saveToken(String token) {
        // Not used until refresh() reads it.
        new DiscordSettings(token, settings.channel(), settings.manager(), settings.more()).save();
    }

    /** Every text channel of the servers the bot is in, in Discord's order. */
    static CompletableFuture<List<S2CDiscordPacket.Channel>> channels() {
        if (!isReady()) return CompletableFuture.completedFuture(List.of());
        return ask(() -> {
            List<S2CDiscordPacket.Channel> out = new ArrayList<>();
            HttpResponse<String> guilds = call("GET", "/users/@me/guilds?limit=" + MAX_SERVERS, null, true);
            if (guilds.statusCode() != 200) return out;
            for (JsonElement g : JsonParser.parseString(guilds.body()).getAsJsonArray()) {
                HttpResponse<String> res = call("GET", "/guilds/" + text(g.getAsJsonObject(), "id") + "/channels", null, true);
                if (res.statusCode() != 200) continue;
                List<JsonObject> all = new ArrayList<>();
                Map<String, Integer> categories = new HashMap<>();
                for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonArray()) {
                    JsonObject c = e.getAsJsonObject();
                    int type = c.get("type").getAsInt();
                    if (type == 4) categories.put(text(c, "id"), c.get("position").getAsInt());
                    else if (type == 0 || type == 5) all.add(c); // text and announcements
                }
                all.sort(Comparator.<JsonObject>comparingInt(c -> categories.getOrDefault(text(c, "parent_id"), -1))
                        .thenComparingInt(c -> c.get("position").getAsInt()));
                for (JsonObject c : all) {
                    if (out.size() == MAX_CHANNELS) return out;
                    out.add(new S2CDiscordPacket.Channel(text(c, "id"), DiscordText.cut(text(c, "name"), 100),
                            DiscordText.cut(text(g.getAsJsonObject(), "name"), 100)));
                }
            }
            return out;
        });
    }

    /** Connects a channel if the bot can write there. Gives what's wrong, or an empty text. */
    static CompletableFuture<String> choose(String channel) {
        return ask(() -> {
            if (!channel.matches("\\d{5,25}")) return "That channel doesn't exist.";
            HttpResponse<String> res = call("GET", "/channels/" + channel, null, true);
            if (res.statusCode() == 403 || res.statusCode() == 404) {
                return "The bot can't see that channel. Allow View Channel for it there.";
            }
            if (res.statusCode() != 200) return "Discord could not open that channel. Try again in a moment.";
            JsonObject found = JsonParser.parseString(res.body()).getAsJsonObject();
            String name = text(found, "name");
            JsonObject hello = embed("Connected to Minecraft. Everything you write here shows in the game.", null, GREEN);
            if (call("POST", "/channels/" + channel + "/messages", hello, true).statusCode() >= 300) {
                return "The bot can't write in #" + name + ". Allow Send Messages and Embed Links for it there.";
            }
            use(settings.withChannel(channel));
            channelName = name;
            moveTo(text(found, "guild_id"));
            saidOnline = true;
            if (isReady()) problem = "";
            return webhook().isEmpty() ? NO_WEBHOOKS : "";
        });
    }

    /** The Discord server of the chat's channel, or "". */
    static String guild() {
        return guild;
    }

    static List<String> more() {
        return settings.more();
    }

    /** Adds or takes away a channel for the Servers page. Gives what's wrong, or an empty text. */
    static CompletableFuture<String> toggleMore(String channel) {
        return ask(() -> {
            List<String> now = new ArrayList<>(settings.more());
            if (!now.remove(channel)) {
                if (!channel.matches("\\d{5,25}") || channel.equals(settings.channel())) return "That's already the chat's channel.";
                if (!settings.channel().isEmpty()) {
                    HttpResponse<String> res = call("GET", "/channels/" + channel, null, true);
                    if (res.statusCode() == 200 && !text(JsonParser.parseString(res.body()).getAsJsonObject(), "guild_id").equals(guild)) {
                        return "That channel is on another Discord server than the chat.";
                    }
                    now.removeIf(id -> DiscordRooms.isElsewhere(id, guild)); // from before, and they don't show any more
                }
                if (now.size() >= DiscordSettings.MAX_MORE) return "That's the most channels there can be.";
                if (call("GET", "/channels/" + channel + "/messages?limit=1", null, true).statusCode() != 200) {
                    return "The bot can't read that channel. Allow View Channel and Read Message History for it there.";
                }
                now.add(channel);
            }
            settings = settings.withMore(now);
            settings.save();
            DiscordRooms.loadAll();
            return "";
        });
    }

    /** The commands follow the channel to another Discord server. */
    private static void moveTo(String next) {
        String old = guild;
        guild = next;
        Mentions.setGuild(next);
        if (!old.isEmpty() && !old.equals(next)) post(() -> DiscordBotCommands.sync(botId, old, false));
        syncCommands();
        loadEmojis();
    }

    /** So players can write the Discord server's emojis as ":name:". Those of the bot's other servers come by themselves. */
    private static void loadEmojis() {
        String where = guild;
        mixEmojis();
        if (where.isEmpty()) return;
        post(() -> {
            HttpResponse<String> res = call("GET", "/guilds/" + where + "/emojis", null, true);
            if (res.statusCode() == 200) useEmojis(where, JsonParser.parseString(res.body()).getAsJsonArray());
        });
    }

    private static void useEmojis(String from, JsonArray list) {
        Map<String, String> found = new HashMap<>();
        for (JsonElement e : list) {
            JsonObject o = e.getAsJsonObject();
            String name = text(o, "name"), id = text(o, "id");
            if (!name.matches("\\w{2,32}") || !id.matches("\\d{15,21}") || "false".equals(text(o, "available"))) continue;
            found.put(name, ("true".equals(text(o, "animated")) ? "<a:" : "<:") + name + ":" + id + ">");
        }
        emojis.put(from, found);
        mixEmojis();
    }

    /** Those of the connected server win if another one uses the same name. */
    private static void mixEmojis() {
        Map<String, String> all = new HashMap<>();
        if (!guild.isEmpty()) {
            all.putAll(emojis.getOrDefault(guild, Map.of()));
            new java.util.TreeMap<>(emojis).values().forEach(more -> more.forEach(all::putIfAbsent));
        }
        Emojis.setCustom(all);
    }

    static void syncCommands() {
        String where = guild;
        if (where.isEmpty() || !isReady()) return;
        post(() -> {
            boolean refused = !DiscordBotCommands.sync(botId, where, DiscordBotCommands.isOn());
            if (refused && !commandsRefused) System.out.println("[QuietRestart] Discord: " + NO_COMMANDS);
            commandsRefused = refused;
        });
    }

    /** Whether the bot has what it needs, asked again because someone may just have allowed it. */
    static CompletableFuture<String> checkAllowed() {
        if (!isLinked() || !isReady() || !problem.isEmpty()) return CompletableFuture.completedFuture("");
        return ask(() -> {
            webhookAgainAt = 0L;
            if (webhook().isEmpty()) return NO_WEBHOOKS;
            if (commandsRefused) commandsRefused = !DiscordBotCommands.sync(botId, guild, DiscordBotCommands.isOn());
            if (commandsRefused) return NO_COMMANDS;
            boolean refused = reactionsRefused;
            reactionsRefused = false; // the next one tells
            return refused ? NO_REACTIONS : "";
        });
    }

    static boolean unlink() {
        if (settings.channel().isEmpty()) return false;
        moveTo("");
        use(settings.withChannel(""));
        return true;
    }

    private static void use(DiscordSettings now) {
        settings = now;
        webhook = null;
        channelName = "";
        now.save();
    }

    // ---- From the game to Discord ----

    /** A chat message, with the player's name and head on it. */
    static void chat(WebChat.Line line, WebChat.Line answers) {
        if (server == null || !isLinked() || !ConfigEdits.get(QuietRestartConfig.DISCORD_CHAT)) return;
        UUID player = line.player;
        String name = line.name, text = line.text.isEmpty() && !line.pictures.isEmpty() ? line.pictures.get(0).link() : line.text;
        boolean pings = ConfigEdits.get(QuietRestartConfig.DISCORD_PINGS);
        post(() -> {
            String hook = webhook();
            Mentions.Ready ready = withQuote(Mentions.toDiscord(text), line.quote, answers, pings);
            JsonObject body = message(ready.text());
            allow(body, ready);
            if (!hook.isEmpty()) {
                body.addProperty("username", name);
                body.addProperty("avatar_url", headOf(player, name));
                HttpResponse<String> res = call("POST", "/webhooks/" + hook + "?wait=true", body, false); // it answers with the message's number
                int status = res.statusCode();
                if (status < 300) {
                    line.discord = idOf(res.body());
                    return;
                }
                if (status == 404) webhook = null; // someone deleted it
            }
            // Discord refuses a few names, and some bots may not use webhooks.
            JsonObject card = embed(name, headOf(player, name), GREEN);
            card.getAsJsonArray("embeds").get(0).getAsJsonObject().addProperty("description", ready.text());
            if (!ready.ids().isEmpty()) card.addProperty("content", ready.tags());
            allow(card, ready);
            line.discord = idOf(toChannel(card));
        });
    }

    /** Changes a message that came from the game. Runs after the one that sent it. */
    static void edit(WebChat.Line line, WebChat.Line answers) {
        if (server == null || !isLinked()) return;
        UUID player = line.player;
        String name = line.name, text = line.text;
        boolean pings = ConfigEdits.get(QuietRestartConfig.DISCORD_PINGS);
        post(() -> {
            if (line.discord.isEmpty()) return;
            Mentions.Ready ready = withQuote(Mentions.toDiscord(text), line.quote, answers, pings);
            change(settings.channel(), webhook(), line.discord, ready, pings, name, headOf(player, name));
        });
    }

    /** Messages went out through the webhook, or as the bot's own card where that didn't work. */
    static int change(String channel, String hook, String message, Mentions.Ready ready, boolean pings, String name, String head) throws Exception {
        if (hook != null && !hook.isEmpty()) {
            JsonObject body = message(ready.text());
            if (pings) allow(body, ready);
            int status = call("PATCH", "/webhooks/" + hook + "/messages/" + message, body, false).statusCode();
            if (status != 404) return status;
        }
        JsonObject card = embed(name, head, GREEN);
        card.getAsJsonArray("embeds").get(0).getAsJsonObject().addProperty("description", ready.text());
        return call("PATCH", "/channels/" + channel + "/messages/" + message, card, true).statusCode();
    }

    static void delete(WebChat.Line line) {
        if (server == null || !isLinked()) return;
        post(() -> {
            if (!line.discord.isEmpty()) erase(settings.channel(), webhook(), line.discord);
        });
    }

    static int erase(String channel, String hook, String message) throws Exception {
        if (hook != null && !hook.isEmpty()) {
            int status = call("DELETE", "/webhooks/" + hook + "/messages/" + message, null, false).statusCode();
            if (status != 404) return status;
        }
        return call("DELETE", "/channels/" + channel + "/messages/" + message, null, true).statusCode();
    }

    static String idOf(String message) {
        try {
            return text(JsonParser.parseString(message).getAsJsonObject(), "id");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** Webhooks can't reply, so what a message answers goes above it in small letters, with a link. */
    private static Mentions.Ready withQuote(Mentions.Ready ready, ChatNote.Quote quote, WebChat.Line answers, boolean pings) {
        if (quote == null) return ready;
        java.util.Set<String> ids = new java.util.LinkedHashSet<>(ready.ids());
        String who = DiscordText.escape(quote.name()), to = answers == null ? "" : answers.discord;
        if (answers != null && answers.author.matches("\\d{5,21}") && pings) {
            who = "<@" + answers.author + ">";
            ids.add(answers.author);
        }
        String said = DiscordText.toDiscord(Emojis.cut(quote.text().replaceAll("https?://\\S+", "link"), 80));
        String arrow = to.isEmpty() || guild.isEmpty() ? "\u21a9" : "[\u21a9 Reply to](https://discord.com/channels/" + guild + "/" + settings.channel() + "/" + to + ")";
        return new Mentions.Ready("-# " + arrow + " " + who + ": " + said + "\n" + ready.text(), ids);
    }

    /** The bot's own reaction stands for all players who used this emoji. */
    static void react(WebChat.Line line, String emoji, boolean on) {
        if (server == null || !isLinked() || !ConfigEdits.get(QuietRestartConfig.DISCORD_CHAT)) return;
        post(() -> {
            if (line.discord.isEmpty()) return;
            String name = java.net.URLEncoder.encode(emoji.replaceAll("^<a?:|>$", ""), StandardCharsets.UTF_8);
            int status = call(on ? "PUT" : "DELETE", "/channels/" + settings.channel() + "/messages/" + line.discord + "/reactions/" + name + "/@me", null, true).statusCode();
            if (on && status == 403 && !reactionsRefused) System.out.println("[QuietRestart] Discord: " + NO_REACTIONS);
            if (on) reactionsRefused = status == 403;
        });
    }

    /** Only the people whose names were written get a ping. */
    static void allow(JsonObject body, Mentions.Ready ready) {
        JsonArray users = new JsonArray();
        ready.ids().forEach(users::add);
        if (!users.isEmpty()) body.getAsJsonObject("allowed_mentions").add("users", users);
    }

    static void joined(UUID player, String name, String text) {
        event(player, name, text, GREEN);
    }

    static void left(UUID player, String name, String text) {
        event(player, name, text, GRAY);
    }

    static void died(UUID player, String name, String text) {
        event(player, name, text, RED);
    }

    static void earned(UUID player, String name, String text) {
        event(player, name, text, GOLD);
    }

    static void notice(String text) {
        event(null, null, text, GOLD);
    }

    private static void event(UUID player, String name, String text, int color) {
        if (!isLinked() || server == null && player != null || !ConfigEdits.get(QuietRestartConfig.DISCORD_BOT)) return;
        if (!ConfigEdits.get(player != null ? QuietRestartConfig.DISCORD_EVENTS : QuietRestartConfig.DISCORD_STATUS)) return;
        String icon = player == null ? null : headOf(player, name);
        post(() -> {
            toChannel(embed(text, icon, color));
        });
    }

    static JsonObject embed(String text, String icon, int color) {
        JsonObject author = new JsonObject(), embed = new JsonObject(), body = message("");
        author.addProperty("name", DiscordText.cut(text, 250));
        if (icon != null) author.addProperty("icon_url", icon);
        embed.add("author", author);
        embed.addProperty("color", color);
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        body.add("embeds", embeds);
        return body;
    }

    /** Discord downloads this picture itself, so it has to be on a public address. */
    static String headOf(UUID player, String name) {
        String skin = player == null ? null : WebSkins.urlOf(player);
        return "https://mc-heads.net/avatar/" + (skin == null ? name : skin.substring(skin.lastIndexOf('/') + 1)) + "/128.png";
    }

    static JsonObject message(String content) {
        JsonObject mentions = new JsonObject(), body = new JsonObject();
        mentions.add("parse", new JsonArray()); // nobody can ping @everyone from the game
        body.add("allowed_mentions", mentions);
        if (!content.isEmpty()) body.addProperty("content", content);
        return body;
    }

    /** Returns Discord's answer. */
    private static String toChannel(JsonObject body) throws Exception {
        HttpResponse<String> res = call("POST", "/channels/" + settings.channel() + "/messages", body, true);
        int status = res.statusCode();
        if (status == 403 || status == 404) {
            fail("The bot can't write in " + channelName() + ". Allow Send Messages for it there.");
        } else if (status < 300 && isReady()) {
            problem = "";
        }
        return res.body();
    }

    interface Task {
        void run() throws Exception;
    }

    static void post(Task task) {
        if (waiting.incrementAndGet() > MAX_WAITING) { // Discord is down: old chat is worth nothing later
            waiting.decrementAndGet();
            return;
        }
        sender.execute(() -> {
            try {
                task.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                System.err.println("[QuietRestart] Could not post to Discord: " + e.getClass().getSimpleName());
            } finally {
                waiting.decrementAndGet();
            }
        });
    }

    /** "id/token" of this bot's webhook in the channel, made the first time. */
    private static String webhook() throws Exception {
        String known = webhook;
        if (known != null && (!known.isEmpty() || System.currentTimeMillis() < webhookAgainAt)) return known;
        String made = makeHook(settings.channel());
        if (made == null) {
            if (known == null) System.out.println("[QuietRestart] Discord: " + NO_WEBHOOKS);
            webhookAgainAt = System.currentTimeMillis() + 60_000L; // someone may allow it later
            return webhook = "";
        }
        if (!made.isEmpty()) webhook = made;
        return made;
    }

    /** Finds or makes it. Null if the bot isn't allowed to, and "" if Discord didn't answer. */
    static String makeHook(String channel) throws Exception {
        String path = "/channels/" + channel + "/webhooks";
        HttpResponse<String> res = call("GET", path, null, true);
        if (res.statusCode() == 200) {
            for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                if (WEBHOOK_NAME.equals(text(o, "name")) && !text(o, "token").isEmpty()) return text(o, "id") + "/" + text(o, "token");
            }
            JsonObject body = new JsonObject();
            body.addProperty("name", WEBHOOK_NAME);
            res = call("POST", path, body, true);
            if (res.statusCode() < 300) {
                JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
                return text(o, "id") + "/" + text(o, "token");
            }
        }
        return res.statusCode() == 403 ? null : "";
    }

    /** Answers a command. {@code icon} may be null; the message shows it as attachment://icon.png. */
    static int answer(String path, JsonObject body, byte[] icon) throws Exception {
        if (icon == null) return call("POST", path, body, false).statusCode();
        String line = "quietrestart" + Long.toHexString(new SecureRandom().nextLong());
        byte[] start = ("--" + line + "\r\nContent-Disposition: form-data; name=\"payload_json\"\r\nContent-Type: application/json\r\n\r\n" + body
                + "\r\n--" + line + "\r\nContent-Disposition: form-data; name=\"files[0]\"; filename=\"icon.png\"\r\nContent-Type: image/png\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] end = ("\r\n--" + line + "--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(10)).header("User-Agent", AGENT)
                .header("Content-Type", "multipart/form-data; boundary=" + line)
                .POST(HttpRequest.BodyPublishers.ofByteArrays(List.of(start, icon, end))).build();
        return HTTP.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Waits when Discord asks to slow down. Never call this on the server thread. */
    static HttpResponse<String> call(String method, String path, JsonObject body, boolean asBot) throws Exception {
        return call(method, path, body, asBot ? settings.token() : null);
    }

    private static HttpResponse<String> call(String method, String path, JsonObject body, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(10))
                .header("User-Agent", AGENT)
                .header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bot " + token);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString()));
        for (int tries = 1; ; tries++) {
            HttpResponse<String> res = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 429 || tries == 4) return res;
            double seconds = 1;
            try {
                seconds = JsonParser.parseString(res.body()).getAsJsonObject().get("retry_after").getAsDouble();
            } catch (RuntimeException e) {
                // not from Discord itself; a second is a fair guess
            }
            Thread.sleep((long) (Math.min(30, Math.max(0.1, seconds)) * 1000));
        }
    }

    /** A question that isn't worth waiting for when Discord is busy. */
    static HttpResponse<String> once(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(5)).header("User-Agent", AGENT)
                .header("Authorization", "Bot " + settings.token()).build(), HttpResponse.BodyHandlers.ofString());
    }

    // ---- Connecting players' own accounts ----

    /** Addresses this bot may send people back to after they log in with Discord. Null while unknown. */
    private static volatile List<String> redirects = null;
    private static volatile long redirectsAgainAt = 0L;

    private static void loadRedirects() {
        post(() -> {
            HttpResponse<String> res = call("GET", "/applications/@me", null, true);
            if (res.statusCode() != 200) return;
            List<String> found = new java.util.ArrayList<>();
            JsonObject app = JsonParser.parseString(res.body()).getAsJsonObject();
            if (app.has("redirect_uris") && app.get("redirect_uris").isJsonArray()) app.getAsJsonArray("redirect_uris").forEach(e -> found.add(e.getAsString()));
            redirects = found;
        });
    }

    /** Whether players can connect their accounts on the web page right now. */
    static boolean canConnect() {
        List<String> ready = redirects;
        String site = WebConsole.address();
        return socket != null && isLinked() && WebConsole.isRunning() && ready != null && (site.isEmpty() ? !ready.isEmpty() : ready.contains(site + "/"));
    }

    /** Null when no bot is running. Looks again now and then while {@code manager} is setting it up. */
    static JsonObject accountFor(UUID player, String site, boolean manager) {
        Socket s = socket;
        if (s == null || !s.ready || !isLinked() || botId.isEmpty()) return null;
        boolean ready = redirects != null && redirects.contains(site);
        long now = System.currentTimeMillis();
        if (!ready && now > redirectsAgainAt && (manager || redirects == null)) {
            redirectsAgainAt = now + 10_000L;
            loadRedirects();
        }
        DiscordLinks.Link link = DiscordLinks.all().get(player);
        JsonObject out = new JsonObject();
        out.addProperty("app", botId);
        out.addProperty("ready", ready);
        if (link != null) out.addProperty("user", link.user());
        if (manager && !ready && redirects != null) out.addProperty("setUp", true);
        return out;
    }

    /** Asks Discord whose login this is. Returns what went wrong, or null. The login is used once and not kept. */
    static String connectAccount(UUID player, String name, String login) {
        Account a = whoIs(login);
        if (a.problem == null) DiscordLinks.connect(player, new DiscordLinks.Link(name, a.id, a.name, false));
        return a.problem;
    }

    /** The bot's number if people can log in to the page at this address with Discord, or null. */
    static String loginApp(String site) {
        Socket s = socket;
        List<String> ready = redirects;
        return s != null && s.ready && isLinked() && ready != null && ready.contains(site) && !DiscordLinks.all().isEmpty() ? botId : null;
    }

    /** Someone on Discord, or what went wrong. */
    record Account(String id, String name, String problem) {
        private static Account failed(String problem) {
            return new Account("", "", problem);
        }
    }

    /** Asks Discord whose login this is. */
    static Account whoIs(String login) {
        if (!login.matches("[\\w.\\-]{10,400}") || botId.isEmpty()) return Account.failed("Discord's answer could not be read. Try again.");
        try {
            HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(URI.create(API + "/oauth2/@me")).timeout(Duration.ofSeconds(8))
                    .header("User-Agent", AGENT).header("Authorization", "Bearer " + login).build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) return Account.failed("Discord didn't accept that login. Try again.");
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject(), user = o.getAsJsonObject("user");
            // A login made for another app could have been taken from someone there.
            if (!botId.equals(text(o.getAsJsonObject("application"), "id")) || user == null) return Account.failed("That login is for another app.");
            String id = text(user, "id");
            if (!id.matches("\\d{5,21}")) return Account.failed("Discord didn't say who you are. Try again.");
            return new Account(id, DiscordText.nameOf(new JsonObject(), user), null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Account.failed("The server is stopping.");
        } catch (Exception e) {
            return Account.failed("Could not reach Discord. Try again in a moment.");
        }
    }

    // ---- Private messages with players who connected their account ----

    /** Who wrote the private message with this number, and who wrote last to each account. Only used on the sender thread. */
    private static final Map<String, UUID> writers = new java.util.LinkedHashMap<>();
    private static final Map<String, UUID> lastWriter = new HashMap<>();
    private static final Map<String, String> privateChannels = new HashMap<>();

    static boolean canMessage() {
        Socket s = socket;
        return server != null && s != null && s.ready && isLinked();
    }

    /** Sends it from the bot, with the writer's name and head. Gives back what went wrong, or null. */
    static CompletableFuture<String> whisper(DiscordLinks.Link to, UUID from, String fromName, String text) {
        CompletableFuture<String> done = new CompletableFuture<>();
        String head = headOf(from, fromName);
        post(() -> {
            try {
                String channel = privateChannel(to.id());
                if (channel.isEmpty()) {
                    done.complete(to.player() + " can't get messages on Discord right now.");
                    return;
                }
                JsonObject body = embed(fromName, head, 0xE5A3FF), card = body.getAsJsonArray("embeds").get(0).getAsJsonObject(), foot = new JsonObject();
                card.addProperty("description", DiscordText.toDiscord(text));
                foot.addProperty("text", "From Minecraft. Write back here to answer, or write stop to get no more of these.");
                card.add("footer", foot);
                HttpResponse<String> res = call("POST", "/channels/" + channel + "/messages", body, true);
                if (res.statusCode() >= 300) {
                    done.complete(res.statusCode() == 403 ? to.player() + " doesn't take messages from the bot on Discord." : "Discord didn't take that message. Try again.");
                    return;
                }
                writers.put(idOf(res.body()), from);
                if (writers.size() > 500) writers.remove(writers.keySet().iterator().next());
                lastWriter.put(to.id(), from);
                done.complete(null);
            } finally {
                done.complete("Could not reach Discord. Try again in a moment.");
            }
        });
        return done.completeOnTimeout("Discord is too slow right now. Try again later.", 25, TimeUnit.SECONDS);
    }

    private static String privateChannel(String person) throws Exception {
        String known = privateChannels.get(person);
        if (known != null) return known;
        JsonObject body = new JsonObject();
        body.addProperty("recipient_id", person);
        HttpResponse<String> res = call("POST", "/users/@me/channels", body, true);
        String id = res.statusCode() < 300 ? idOf(res.body()) : "";
        if (!id.isEmpty()) privateChannels.put(person, id);
        return id;
    }

    /** Something a person wrote to the bot itself. */
    private static void answered(JsonObject d) {
        String person = text(d.getAsJsonObject("author"), "id"), channel = text(d, "channel_id"), id = text(d, "id");
        Map.Entry<UUID, DiscordLinks.Link> link = DiscordLinks.find(person);
        MinecraftServer mc = server;
        if (link == null || mc == null) return; // strangers get no answer
        String word = text(d, "content").strip().toLowerCase(java.util.Locale.ROOT);
        if (word.equals("stop") || word.equals("start")) {
            DiscordLinks.setQuiet(link.getKey(), word.equals("stop"));
            privately(channel, word.equals("stop") ? "You won't get private messages from Minecraft here any more. Write **start** to turn them on again."
                    : "Private messages from Minecraft are on again.");
            return;
        }
        DiscordText.Message m = DiscordText.toGame(d);
        String said = m == null ? "" : m.text();
        JsonObject reference = d.has("message_reference") && d.get("message_reference").isJsonObject() ? d.getAsJsonObject("message_reference") : new JsonObject();
        post(() -> {
            UUID to = writers.getOrDefault(text(reference, "message_id"), lastWriter.get(person));
            if (to == null) privately(channel, "Nobody has written to you since the server started, so there is nobody to answer.");
            else if (said.isBlank()) privately(channel, "Only text gets through to Minecraft.");
            else mc.execute(() -> Whispers.fromDiscord(mc, link.getKey(), link.getValue().player(), to, said).thenAccept(problem -> {
                if (problem != null) privately(channel, problem);
                else post(() -> call("PUT", "/channels/" + channel + "/messages/" + id + "/reactions/%E2%9C%85/@me", null, true));
            }));
        });
    }

    private static void privately(String channel, String text) {
        post(() -> call("POST", "/channels/" + channel + "/messages", message(text), true));
    }

    // ---- From Discord to the game ----

    private static void connect() {
        String token = settings.token();
        if (server == null || token.isEmpty()) return;
        try {
            HttpResponse<String> res = call("GET", "/gateway/bot", null, true);
            if (res.statusCode() == 401) {
                fail("Discord doesn't accept the bot's token. Copy a new one from its Bot page.");
                return;
            }
            if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode());
            String url = text(JsonParser.parseString(res.body()).getAsJsonObject(), "url");
            Socket s = new Socket();
            socket = s;
            s.ws = HTTP.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                    .buildAsync(URI.create(url + "/?v=10&encoding=json"), s).get(12, TimeUnit.SECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            socket = null;
            tryAgain("Could not reach Discord. Trying again by itself.");
        }
    }

    private static void tryAgain(String why) {
        problem = why;
        settled.complete(null);
        if (server == null) return;
        retry = link.schedule(DiscordBridge::connect, retrySeconds, TimeUnit.SECONDS);
        retrySeconds = Math.min(MAX_RETRY_SECONDS, retrySeconds * 2);
    }

    private static void fail(String why) {
        if (!why.equals(problem)) System.err.println("[QuietRestart] Discord: " + why);
        problem = why;
        settled.complete(null);
    }

    /** One connection to Discord. Everything but receiving happens on the link thread. */
    private static final class Socket implements WebSocket.Listener {
        private final StringBuilder part = new StringBuilder();
        private volatile WebSocket ws;
        private volatile boolean ready = false;
        private ScheduledFuture<?> beat;
        private boolean answered = true;
        private JsonElement sequence = JsonNull.INSTANCE;
        private String shownStatus = "";
        private ScheduledFuture<?> face = null;

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            part.append(data);
            if (last) {
                String whole = part.toString();
                part.setLength(0);
                link.execute(() -> {
                    if (socket != this) return;
                    try {
                        receive(JsonParser.parseString(whole).getAsJsonObject());
                    } catch (Exception e) {
                        System.err.println("[QuietRestart] Skipped something from Discord: " + e.getClass().getSimpleName());
                    }
                });
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            link.execute(() -> lost(code));
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            link.execute(() -> lost(0));
        }

        private void lost(int code) {
            if (socket != this) return;
            disconnect();
            switch (code) {
                case 4004 -> fail("Discord doesn't accept the bot's token. Copy a new one from its Bot page.");
                case 4013, 4014 -> fail("Turn on Message Content Intent on the bot page, save, then try again.");
                default -> tryAgain("Lost the connection to Discord. Trying again by itself.");
            }
        }

        private void close() {
            if (beat != null) beat.cancel(false);
            if (ws != null) ws.abort();
        }

        private void send(int op, JsonElement data) throws Exception {
            JsonObject o = new JsonObject();
            o.addProperty("op", op);
            o.add("d", data);
            ws.sendText(o.toString(), true).get(10, TimeUnit.SECONDS);
        }

        private void receive(JsonObject o) throws Exception {
            if (o.has("s") && !o.get("s").isJsonNull()) sequence = o.get("s");
            switch (o.get("op").getAsInt()) {
                case 10 -> hello(o.getAsJsonObject("d").get("heartbeat_interval").getAsLong());
                case 11 -> answered = true;
                case 1 -> send(1, sequence);
                case 7, 9 -> lost(0);
                case 0 -> {
                    JsonObject d = o.getAsJsonObject("d");
                    if (text(o, "t").equals("READY")) ready(d);
                    else if (text(o, "t").equals("MESSAGE_CREATE")) message(d);
                    else if (text(o, "t").equals("MESSAGE_UPDATE")) updated(d);
                    else if (text(o, "t").equals("MESSAGE_DELETE")) deleted(text(d, "channel_id"), text(d, "id"));
                    else if (text(o, "t").equals("MESSAGE_DELETE_BULK") && d.has("ids"))
                        for (JsonElement id : d.getAsJsonArray("ids")) deleted(text(d, "channel_id"), id.getAsString());
                    else if (text(o, "t").startsWith("MESSAGE_REACTION_")) reacted(text(o, "t").substring(17), d);
                    else if (text(o, "t").equals("GUILD_EMOJIS_UPDATE")) useEmojis(text(d, "guild_id"), d.getAsJsonArray("emojis"));
                    else if (text(o, "t").equals("CHANNEL_UPDATE")) DiscordRooms.changed(d);
                    else if (text(o, "t").equals("GUILD_CREATE")) {
                        DiscordRooms.learn(d);
                        if (d.has("emojis")) useEmojis(text(d, "id"), d.getAsJsonArray("emojis"));
                    }
                    else if (text(o, "t").equals("GUILD_DELETE") && !"true".equals(text(d, "unavailable"))) { // the bot was removed
                        emojis.remove(text(d, "id"));
                        mixEmojis();
                    }
                    else if (text(o, "t").equals("INTERACTION_CREATE") && server != null) DiscordBotCommands.handle(server, guild, d);
                }
                default -> {}
            }
        }

        private void hello(long everyMs) throws Exception {
            beat = link.scheduleAtFixedRate(this::beat, (long) (everyMs * Math.random()), everyMs, TimeUnit.MILLISECONDS);
            JsonObject d = new JsonObject(), properties = new JsonObject();
            properties.addProperty("os", "java");
            properties.addProperty("browser", "QuietRestart");
            properties.addProperty("device", "QuietRestart");
            d.addProperty("token", settings.token());
            d.addProperty("intents", INTENTS);
            d.add("properties", properties);
            send(2, d);
        }

        private void beat() {
            if (socket != this) return;
            if (!answered) { // the line is dead, even if it doesn't look like it
                lost(0);
                return;
            }
            try {
                answered = false;
                send(1, sequence);
            } catch (Exception e) {
                lost(0);
            }
        }

        /** What's going on, below the bot's name. Only sent when it changes. */
        private void showStatus() {
            MinecraftServer mc = server;
            if (socket != this) {
                if (face != null) face.cancel(false);
                return;
            }
            if (!ready || mc == null) return;
            mc.execute(() -> {
                String[] now = RestartManager.forBot(mc);
                link.execute(() -> {
                    String all = String.join(" ", now);
                    if (socket != this || all.equals(shownStatus)) return;
                    shownStatus = all;
                    JsonObject activity = new JsonObject(), d = new JsonObject();
                    activity.addProperty("name", "Custom Status");
                    activity.addProperty("type", 4);
                    activity.addProperty("state", now[1]);
                    JsonArray activities = new JsonArray();
                    activities.add(activity);
                    d.add("since", JsonNull.INSTANCE);
                    d.add("activities", activities);
                    d.addProperty("status", now[0]);
                    d.addProperty("afk", false);
                    try {
                        send(3, d);
                    } catch (Exception e) {
                        shownStatus = ""; // the next try is in a moment
                    }
                });
            });
        }

        private void ready(JsonObject d) throws Exception {
            botName = text(d.getAsJsonObject("user"), "username");
            botId = text(d.getAsJsonObject("application"), "id");
            botUser = text(d.getAsJsonObject("user"), "id");
            ready = true;
            retrySeconds = 5;
            problem = "";
            if (isLinked()) {
                readChannelName();
                if (!saidOnline) {
                    saidOnline = true;
                    event(null, null, "The server is online", GREEN);
                }
            }
            System.out.println("[QuietRestart] Discord bot " + botName + " is connected"
                    + (isLinked() ? " to " + channelName() : ". Type /qr discord to choose a channel") + ".");
            shownStatus = "";
            showStatus();
            if (face == null) face = link.scheduleAtFixedRate(this::showStatus, 10, 10, TimeUnit.SECONDS);
            redirects = null;
            redirectsAgainAt = 0L;
            loadRedirects();
            DiscordRooms.forget(); // messages may have been missed
            DiscordRooms.loadAll();
            settled.complete(null);
        }

        private void message(JsonObject d) throws Exception {
            DiscordRooms.add(d);
            JsonObject author = d.getAsJsonObject("author");
            if (author == null || d.has("webhook_id") || author.has("bot") && author.get("bot").getAsBoolean()) return;
            if (text(d, "guild_id").isEmpty()) {
                answered(d);
                return;
            }
            String content = text(d, "content").strip(), channel = text(d, "channel_id");
            if (content.toUpperCase(java.util.Locale.ROOT).matches("LINK\\s+[A-Z0-9]{4}-?[A-Z0-9]{4}")) {
                String typed = content.substring(4).strip().toUpperCase(java.util.Locale.ROOT).replace("-", "");
                if (typed.equals(code.replace("-", "")) && System.currentTimeMillis() < codeUntil) {
                    code = "";
                    linkTo(channel);
                    return;
                }
            }
            if (!channel.equals(settings.channel())) return;
            boolean hasPicture = d.has("embeds") && !d.getAsJsonArray("embeds").isEmpty();
            String id = text(d, "id");
            if (hasPicture || id.isEmpty() || !ChatPicture.isLink(content)) {
                show(d);
                return;
            }
            expecting.put(id, d);
            link.schedule(() -> {
                JsonObject waited = expecting.remove(id);
                if (waited != null) show(waited); // as a link
            }, PICTURE_WAIT_MS, TimeUnit.MILLISECONDS);
        }

        /** Discord adds the picture of a link a moment after the message. */
        private void deleted(String channel, String id) {
            DiscordRooms.remove(channel, id);
            expecting.remove(id);
            MinecraftServer mc = server;
            if (mc != null && channel.equals(settings.channel())) mc.execute(() -> WebChat.deletedOnDiscord(mc, id));
        }

        private void updated(JsonObject d) {
            DiscordRooms.add(d);
            MinecraftServer mc = server;
            if (mc != null && text(d, "channel_id").equals(settings.channel()) && !text(d, "edited_timestamp").isEmpty() && d.has("author") && !d.has("webhook_id")) {
                DiscordText.Message m = DiscordText.toGame(d);
                if (m != null) mc.execute(() -> WebChat.editedOnDiscord(mc, m));
            }
            if (!d.has("embeds") || !d.get("embeds").isJsonArray() || d.getAsJsonArray("embeds").isEmpty()) return;
            JsonObject waited = expecting.remove(text(d, "id"));
            if (waited == null) return;
            waited.add("embeds", d.get("embeds"));
            show(waited);
        }

        private void reacted(String how, JsonObject d) {
            MinecraftServer mc = server;
            String person = text(d, "user_id"), message = text(d, "message_id"), emoji = null;
            if (mc == null || !text(d, "channel_id").equals(settings.channel()) || person.equals(botUser) && !person.isEmpty()) return;
            if (!how.equals("REMOVE_ALL")) {
                JsonObject e = d.getAsJsonObject("emoji");
                String id = text(e, "id"), name = text(e, "name");
                emoji = id.isEmpty() ? Emojis.usual(name) : id.matches("\\d{15,21}") && name.matches("\\w{2,32}") ? "<" + ("true".equals(text(e, "animated")) ? "a" : "") + ":" + name + ":" + id + ">" : null;
                if (emoji == null) return;
            }
            JsonObject member = d.has("member") && d.get("member").isJsonObject() ? d.getAsJsonObject("member") : null;
            String shown = !how.equals("ADD") ? null : member == null || !member.has("user") ? "Someone" : DiscordText.nameOf(member), used = emoji;
            boolean all = how.startsWith("REMOVE_");
            mc.execute(() -> WebChat.reactedOnDiscord(mc, message, used, all ? null : person, shown));
        }

        private void show(JsonObject d) {
            MinecraftServer mc = server;
            DiscordText.Message m = mc == null ? null : DiscordText.toGame(d);
            if (m != null) mc.execute(() -> WebChat.fromDiscord(mc, m));
        }

        private void linkTo(String channel) throws Exception {
            use(settings.withChannel(channel));
            saidOnline = true;
            readChannelName();
            event(null, null, "Connected to Minecraft. Everything you write here shows in the game.", GREEN);
            MinecraftServer mc = server;
            if (mc != null) mc.execute(() -> DiscordCommand.tellManager(mc));
        }

        private void readChannelName() throws Exception {
            HttpResponse<String> res = call("GET", "/channels/" + settings.channel(), null, true);
            if (res.statusCode() == 200) {
                JsonObject found = JsonParser.parseString(res.body()).getAsJsonObject();
                channelName = text(found, "name");
                moveTo(text(found, "guild_id"));
            } else {
                fail("The bot can't see its channel any more. Choose another one.");
            }
        }
    }

    static String text(JsonObject o, String key) {
        return o != null && o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }
}
