package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads public profiles from the DJ Scratch Discord bot's website.
 * Songs come from /api/activity/stats, which is quick and live; names are looked up through
 * /api/u/{name}. (/api/now-playing only reports finished plays.)
 */
final class DjScratchApi {
    static final String SITE = trimTrailingSlash(
            System.getenv().getOrDefault("DJSCRATCH_SITE_URL", "https://dj-scratch.is-a-fullstack.dev"));
    private static final String LASTFM_API_KEY = System.getenv().getOrDefault("LASTFM_API_KEY", "").trim();
    private static final long CACHE_MS = 10_000L;
    private static final long REFRESH_WAIT_MS = 1_800L;

    record Track(String name, String artist, String url, String cover, boolean live, long playedAtSeconds) {}

    record Ranked(String name, String artist, int plays) {}

    record Profile(String name, String discordId, int plays, Track latest, List<Ranked> topTracks) {}

    /** A /fm login. The code is in the link; the secret stays on this server. */
    record Login(String code, String secret, int minutes) {
        String url() {
            return SITE + "/link/minecraft?code=" + code;
        }
    }

    record Linked(String name, String discordId) {}

    record LoginState(Linked linked, boolean expired) {}

    /** A failure whose message is written for the player. */
    static final class ApiException extends RuntimeException {
        ApiException(String message) {
            super(message);
        }
    }

    private record Cached(long at, Profile profile) {}

    private static final Map<String, Cached> CACHE = new ConcurrentHashMap<>();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1) // a site without https can choke on the offer to use HTTP/2
            .connectTimeout(Duration.ofSeconds(5)).build();
    // Blocking lookups must not borrow the common pool or the server thread.
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "quietrestart-fm");
        t.setDaemon(true);
        return t;
    });

    private static final Pattern AVATAR_ID = Pattern.compile("/avatars/(\\d{5,25})/");

    private DjScratchApi() {}

    static String profileUrl(String user) {
        return SITE + "/" + encode(user);
    }

    /**
     * The song a profile is playing. With a Discord ID this is one quick request to a route that is
     * always live. Without one, the full profile is read first to learn the ID.
     */
    static CompletableFuture<Profile> song(String user, String discordId) {
        String key = user.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        CACHE.values().removeIf(c -> now - c.at > CACHE_MS);
        Cached hit = CACHE.get(key);
        if (hit != null) return CompletableFuture.completedFuture(hit.profile);
        return CompletableFuture.supplyAsync(() -> {
            Profile p = discordId.isEmpty() ? null : live(user, discordId);
            if (p == null) p = viaProfile(user);
            CACHE.put(key, new Cached(System.currentTimeMillis(), p));
            return p;
        }, POOL);
    }

    static void later(long seconds, Runnable task) {
        CompletableFuture.delayedExecutor(seconds, TimeUnit.SECONDS, POOL).execute(task);
    }

    static CompletableFuture<Login> startLogin(String player) {
        return CompletableFuture.supplyAsync(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("player", player);
            try {
                HttpResponse<String> res = post("/api/minecraft/link", body);
                if (res.statusCode() == 429) {
                    throw new ApiException("Too many people are logging in right now. Try again in a few minutes.");
                }
                if (res.statusCode() == 200) {
                    JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
                    return new Login(o.get("code").getAsString(), o.get("secret").getAsString(), o.get("minutes").getAsInt());
                }
            } catch (ApiException e) {
                throw e;
            } catch (Exception e) {
                // same message as any other answer that makes no sense
            }
            throw new ApiException("DJ Scratch's login isn't answering right now. Try again later, or use /fm link <name>.");
        }, POOL);
    }

    /** Waits for the answer, so not for the server thread. */
    static LoginState checkLogin(Login login) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("secret", login.secret());
        HttpResponse<String> res = post("/api/minecraft/link/check", body);
        if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode());
        JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
        String status = text(o, "status");
        return new LoginState(status.equals("linked") ? new Linked(text(o, "name"), text(o, "discordId")) : null,
                status.equals("expired"));
    }

    /** The full profile, for all-time top tracks. */
    static CompletableFuture<Profile> profile(String user) {
        return CompletableFuture.supplyAsync(() -> fetch(user), POOL);
    }

    private static Profile viaProfile(String user) {
        Profile p = fetch(user);
        if (!p.discordId().isEmpty()) {
            Profile fresh = live(p.name(), p.discordId());
            if (fresh != null) return fresh;
        }
        // The profile route answers the first request after a quiet spell with whatever it cached
        // last, possibly a much older song, and refreshes behind it. Ask again for the real answer.
        try {
            Thread.sleep(REFRESH_WAIT_MS);
            return fetch(user);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return p;
        } catch (ApiException e) {
            return p;
        }
    }

    /** Null when this route can't answer, so the caller can use the slower one. */
    private static Profile live(String name, String discordId) {
        try {
            HttpResponse<String> res = get(SITE + "/api/activity/stats?userId=" + encode(discordId));
            if (res.statusCode() == 403) throw new ApiException("That DJ Scratch profile is private.");
            if (res.statusCode() != 200) return null;
            Profile p = parseProfile(name, JsonParser.parseString(res.body()).getAsJsonObject());
            return p.latest() == null ? null : new Profile(name, discordId, p.plays(), p.latest(), p.topTracks());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    private static Profile fetch(String user) {
        HttpResponse<String> res;
        try {
            res = get(SITE + "/api/u/" + encode(user));
        } catch (Exception e) {
            return fallback(user);
        }
        if (res.statusCode() == 404) {
            throw new ApiException("DJ Scratch has no profile called \"" + user
                    + "\". Run /login with the bot on Discord first.");
        }
        if (res.statusCode() == 403) {
            throw new ApiException("That DJ Scratch profile is private.");
        }
        if (res.statusCode() != 200) return fallback(user);
        try {
            return parseProfile(user, JsonParser.parseString(res.body()).getAsJsonObject());
        } catch (RuntimeException e) {
            return fallback(user);
        }
    }

    static Profile parseProfile(String user, JsonObject root) {
        JsonObject stats = root.getAsJsonObject("stats");
        JsonArray users = array(root, "users");
        String name = users.isEmpty() ? "" : text(users.get(0).getAsJsonObject(), "name");
        Track latest = null;
        JsonArray recent = array(stats, "recentTracks");
        if (!recent.isEmpty()) {
            JsonObject t = recent.get(0).getAsJsonObject();
            latest = new Track(text(t, "name"), text(t, "artist"), text(t, "url"), text(t, "image"),
                    has(t, "nowPlaying") && t.get("nowPlaying").getAsBoolean(), seconds(text(t, "date")));
        }
        List<Ranked> top = new ArrayList<>();
        for (JsonElement e : array(stats, "topTracks")) {
            JsonObject t = e.getAsJsonObject();
            top.add(new Ranked(text(t, "name"), text(t, "artist"), has(t, "playcount") ? t.get("playcount").getAsInt() : 0));
        }
        int plays = has(stats, "playcount") ? stats.get("playcount").getAsInt() : 0;
        // The ID isn't its own field, but every custom avatar address contains it.
        Matcher id = AVATAR_ID.matcher(users.isEmpty() ? "" : text(users.get(0).getAsJsonObject(), "avatar"));
        return new Profile(name.isEmpty() || name.equals("Unknown User") ? user : name,
                id.find() ? id.group(1) : "", plays, latest, top);
    }

    /** Asks Last.fm directly when the bot's site is down and the server owner set LASTFM_API_KEY. */
    private static Profile fallback(String user) {
        ApiException down = new ApiException("DJ Scratch isn't answering right now. Try again in a minute.");
        if (LASTFM_API_KEY.isEmpty()) throw down;
        try {
            HttpResponse<String> res = get("https://ws.audioscrobbler.com/2.0/?method=user.getrecenttracks&limit=1"
                    + "&format=json&user=" + encode(user) + "&api_key=" + encode(LASTFM_API_KEY));
            if (res.statusCode() != 200) throw down;
            JsonElement tracks = JsonParser.parseString(res.body()).getAsJsonObject()
                    .getAsJsonObject("recenttracks").get("track");
            if (tracks.isJsonArray() && tracks.getAsJsonArray().isEmpty()) {
                return new Profile(user, "", 0, null, List.of());
            }
            JsonObject t = tracks.isJsonArray()
                    ? tracks.getAsJsonArray().get(0).getAsJsonObject() : tracks.getAsJsonObject();
            boolean live = has(t, "@attr") && "true".equals(text(t.getAsJsonObject("@attr"), "nowplaying"));
            long at = has(t, "date") ? seconds(text(t.getAsJsonObject("date"), "uts")) : 0L;
            return new Profile(user, "", 0, new Track(text(t, "name"), text(t.getAsJsonObject("artist"), "#text"),
                    text(t, "url"), "", live, at), List.of());
        } catch (Exception e) {
            throw down;
        }
    }

    private static HttpResponse<String> get(String url) throws Exception {
        return send(request(url).GET());
    }

    private static HttpResponse<String> post(String path, JsonObject body) throws Exception {
        return send(request(SITE + path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())));
    }

    private static HttpRequest.Builder request(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json")
                .header("User-Agent", "QuietRestart");
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static boolean has(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull();
    }

    private static JsonArray array(JsonObject o, String key) {
        return has(o, key) ? o.getAsJsonArray(key) : new JsonArray();
    }

    /** Song titles come from outside, so drop Minecraft's formatting character. */
    private static String text(JsonObject o, String key) {
        return has(o, key) ? o.get(key).getAsString().replace("\u00a7", "").trim() : "";
    }

    private static long seconds(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String trimTrailingSlash(String url) {
        return url.trim().replaceAll("/+$", "");
    }
}
