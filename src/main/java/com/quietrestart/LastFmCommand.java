package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerPlayer;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class LastFmCommand {
    private static final String DJSCRATCH_SITE = trimTrailingSlash(
            System.getenv().getOrDefault("DJSCRATCH_SITE_URL", "https://dj-scratch.is-a-fullstack.dev")
    );
    private static final String DJSCRATCH_REPO = "https://github.com/GamerNation12/DJ-Scratch";
    private static final String API_KEY = System.getenv().getOrDefault("LASTFM_API_KEY", "").trim();
    private static final long CACHE_MS = 10_000L;

    private static final List<String> CANDIDATE_PATHS = List.of(
            "/api/now-playing?user=%s",
            "/api/lastfm?user=%s",
            "/api/fm?user=%s"
    );

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    // Dedicated pool: blocking HTTP lookups must not borrow the common pool.
    private static final ExecutorService LOOKUP_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "quietrestart-lastfm");
        t.setDaemon(true);
        return t;
    });

    private static final Map<UUID, String> playerUsernames = new ConcurrentHashMap<>();
    private static final Map<String, CachedTrack> cache = new ConcurrentHashMap<>();

    private record CachedTrack(long fetchedAtMs, String summary) {}

    private LastFmCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("fm")
                .executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    String user = resolveUsername(src);
                    if (user.isBlank()) {
                        src.sendFailure(Component.literal("Set your username first: /fm setuser <username> (or /fm <username>)"));
                        return 0;
                    }
                    lookupAndReply(src, user);
                    return 1;
                })
                .then(Commands.literal("web").executes(ctx -> sendLink(ctx.getSource(), "DJ-Scratch Web", DJSCRATCH_SITE)))
                .then(Commands.literal("repo").executes(ctx -> sendLink(ctx.getSource(), "DJ-Scratch GitHub", DJSCRATCH_REPO)))
                .then(Commands.literal("setuser")
                        .then(Commands.argument("username", StringArgumentType.word())
                                .executes(ctx -> {
                                    CommandSourceStack src = ctx.getSource();
                                    String user = StringArgumentType.getString(ctx, "username");
                                    if (src.getEntity() instanceof ServerPlayer player) {
                                        playerUsernames.put(player.getUUID(), user);
                                    }
                                    src.sendSuccess(() -> Component.literal("Last.fm username set to ")
                                            .withStyle(ChatFormatting.GRAY)
                                            .append(Component.literal(user).withStyle(ChatFormatting.RED, ChatFormatting.BOLD)), false);
                                    return 1;
                                })))
                .then(Commands.argument("username", StringArgumentType.word())
                        .executes(ctx -> {
                            String user = StringArgumentType.getString(ctx, "username");
                            lookupAndReply(ctx.getSource(), user);
                            return 1;
                        }))
        );
    }

    private static int sendLink(CommandSourceStack src, String label, String url) {
        Component link = Component.literal(label)
                .withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(url))));
        src.sendSuccess(() -> Component.literal("Linked bot: ").append(link), false);
        return 1;
    }

    private static String resolveUsername(CommandSourceStack src) {
        if (src.getEntity() instanceof ServerPlayer player) {
            String saved = playerUsernames.get(player.getUUID());
            if (saved != null && !saved.isBlank()) return saved;
        }
        return System.getenv().getOrDefault("LASTFM_USER", "");
    }

    private static void lookupAndReply(CommandSourceStack src, String username) {
        String cacheKey = username.toLowerCase();
        CachedTrack cached = cache.get(cacheKey);
        if (cached != null && (System.currentTimeMillis() - cached.fetchedAtMs) < CACHE_MS) {
            src.sendSuccess(() -> Component.literal(cached.summary), false);
            return;
        }

        src.sendSuccess(() -> Component.literal("Checking DJ-Scratch for " + username + "...")
                .withStyle(ChatFormatting.GRAY), false);

        CompletableFuture.supplyAsync(() -> {
            String fromSite = querySite(username);
            if (fromSite != null) {
                cache.put(cacheKey, new CachedTrack(System.currentTimeMillis(), fromSite));
                return fromSite;
            }
            if (!API_KEY.isBlank()) {
                String fromLastFm = queryLastFm(username);
                cache.put(cacheKey, new CachedTrack(System.currentTimeMillis(), fromLastFm));
                return fromLastFm;
            }
            return "Couldn't read a now-playing JSON route from " + DJSCRATCH_SITE
                    + " (and LASTFM_API_KEY isn't set). Use /fm web to open the site.";
        }, LOOKUP_POOL).thenAccept(msg -> {
            if (src.getServer() != null) {
                src.getServer().execute(() -> src.sendSuccess(() -> Component.literal(msg), false));
            }
        });
    }

    private static String querySite(String username) {
        String encodedUser = URLEncoder.encode(username, StandardCharsets.UTF_8);
        for (String template : CANDIDATE_PATHS) {
            try {
                URI uri = URI.create(DJSCRATCH_SITE + String.format(template, encodedUser));
                HttpRequest req = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(6))
                        .header("Accept", "application/json")
                        .header("User-Agent", "QuietRestart/1.0")
                        .GET()
                        .build();

                HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() != 200) continue;

                JsonElement rootEl = JsonParser.parseString(res.body());
                if (!rootEl.isJsonObject()) continue;
                JsonObject obj = rootEl.getAsJsonObject();
                if (obj.has("data") && obj.get("data").isJsonObject()) {
                    obj = obj.getAsJsonObject("data");
                }

                String track = firstString(obj, "track", "title", "name", "song");
                String artist = firstString(obj, "artist", "artistName", "author");
                if (track == null || artist == null) continue;

                boolean nowPlaying = boolOrFalse(obj, "nowPlaying")
                        || boolOrFalse(obj, "playing")
                        || boolOrFalse(obj, "isPlaying");
                String prefix = nowPlaying ? "[DJ-Scratch Now Playing] " : "[DJ-Scratch Last Played] ";
                return prefix + artist + " — " + track + " (" + username + ")";
            } catch (Exception ignored) {
                // Try the next candidate path.
            }
        }
        return null;
    }

    private static String queryLastFm(String username) {
        try {
            String encodedUser = URLEncoder.encode(username, StandardCharsets.UTF_8);
            String encodedKey = URLEncoder.encode(API_KEY, StandardCharsets.UTF_8);
            String url = "https://ws.audioscrobbler.com/2.0/?method=user.getrecenttracks&user="
                    + encodedUser + "&api_key=" + encodedKey + "&limit=1&format=json";

            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "QuietRestart/1.0")
                    .GET()
                    .build();

            HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return "Last.fm HTTP " + res.statusCode();
            }
            JsonObject root = JsonParser.parseString(res.body()).getAsJsonObject();
            if (root.has("error")) {
                return "Last.fm error: " + root.get("message").getAsString();
            }
            JsonObject recent = root.getAsJsonObject("recenttracks");
            JsonElement tracksEl = recent.get("track");
            if (tracksEl == null || tracksEl.isJsonNull()) {
                return "No recent tracks for " + username;
            }
            JsonObject track = tracksEl.isJsonArray()
                    ? firstArrayObject(tracksEl.getAsJsonArray())
                    : tracksEl.getAsJsonObject();
            if (track == null) return "No recent tracks for " + username;

            boolean nowPlaying = false;
            if (track.has("@attr") && track.get("@attr").isJsonObject()) {
                JsonObject attr = track.getAsJsonObject("@attr");
                nowPlaying = attr.has("nowplaying") && "true".equalsIgnoreCase(attr.get("nowplaying").getAsString());
            }

            String title = track.has("name") ? track.get("name").getAsString() : "Unknown";
            String artist = track.has("artist") && track.get("artist").isJsonObject()
                    ? track.getAsJsonObject("artist").get("#text").getAsString()
                    : "Unknown";

            String prefix = nowPlaying ? "[Now Playing] " : "[Last Played] ";
            return prefix + artist + " — " + title + " (" + username + ")";
        } catch (Exception e) {
            return "Last.fm lookup failed: " + e.getMessage();
        }
    }

    private static JsonObject firstArrayObject(JsonArray arr) {
        return arr.isEmpty() ? null : arr.get(0).getAsJsonObject();
    }

    private static String firstString(JsonObject obj, String... keys) {
        for (String key : keys) {
            if (obj.has(key) && obj.get(key).isJsonPrimitive()) {
                String val = obj.get(key).getAsString().trim();
                if (!val.isEmpty()) return val;
            }
        }
        return null;
    }

    private static boolean boolOrFalse(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsBoolean();
    }

    private static String trimTrailingSlash(String url) {
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}