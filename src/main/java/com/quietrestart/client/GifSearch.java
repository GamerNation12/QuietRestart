package com.quietrestart.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.quietrestart.ChatPicture;
import net.minecraft.client.Minecraft;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Asks KLIPY for GIFs. Their rules want the search to come from the player's own game, in their order, with their links. */
final class GifSearch {
    private static final String API = System.getProperty("quietrestart.klipyApi", "https://api.klipy.com");
    private static final int PER_PAGE = 24, KEEP = 40;
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    /** {@code error} is null if it worked. */
    record Page(List<ChatPicture> gifs, boolean more, String error) {
        static Page failed(String error) {
            return new Page(List.of(), false, error);
        }
    }

    /** One of KLIPY's groups: its name, what to search for, and a GIF that shows what's in it. */
    record Category(String name, String search, String picture) {}

    private static List<Category> categories = null;
    private static String categoriesKey = "";

    /** A free key only allows 100 searches an hour. Only touched by the game's own thread. */
    private static final Map<String, Page> KNOWN = new LinkedHashMap<>(16, 0.75f, true);

    private GifSearch() {}

    /** An empty search gives what's popular now. Answers on the game's own thread. */
    static void find(String key, String search, int page, Consumer<Page> answer) {
        String path = "/api/v1/" + key + "/gifs/" + (search.isEmpty() ? "trending?" : "search?q=" + URLEncoder.encode(search, StandardCharsets.UTF_8) + "&")
                + "page=" + page + "&per_page=" + PER_PAGE + "&format_filter=gif&content_filter=high";
        Page known = KNOWN.get(path);
        if (known != null) {
            answer.accept(known);
            return;
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(10)).header("User-Agent", "QuietRestart").build();
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(GifSearch::read)
                .exceptionally(e -> Page.failed("Could not reach KLIPY.")).thenAcceptAsync(found -> {
                    if (found.error == null) {
                        KNOWN.put(path, found);
                        if (KNOWN.size() > KEEP) KNOWN.remove(KNOWN.keySet().iterator().next());
                    }
                    answer.accept(found);
                }, Minecraft.getInstance());
    }

    /** Asked once per session. An empty list if that didn't work; searching still does. */
    static void categories(String key, Consumer<List<Category>> answer) {
        if (categories != null && categoriesKey.equals(key)) {
            answer.accept(categories);
            return;
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(API + "/api/v1/" + key + "/gifs/categories")).timeout(Duration.ofSeconds(10)).header("User-Agent", "QuietRestart").build();
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(GifSearch::readCategories)
                .exceptionally(e -> List.of()).thenAcceptAsync(found -> {
                    if (!found.isEmpty()) {
                        categories = found;
                        categoriesKey = key;
                    }
                    answer.accept(found);
                }, Minecraft.getInstance());
    }

    private static List<Category> readCategories(HttpResponse<String> res) {
        List<Category> out = new ArrayList<>();
        if (res.statusCode() != 200) return out;
        for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("data").getAsJsonArray("categories")) {
            JsonObject o = e.getAsJsonObject();
            String name = o.get("category").getAsString(), picture = o.has("preview_url") && o.get("preview_url").isJsonPrimitive() ? o.get("preview_url").getAsString() : "";
            String search = o.has("query") && o.get("query").isJsonPrimitive() ? o.get("query").getAsString() : name;
            if (!name.isBlank() && !search.isBlank()) out.add(new Category(name, search, ChatPicture.isTrusted(picture) ? picture : ""));
        }
        return out;
    }

    private static Page read(HttpResponse<String> res) {
        if (res.statusCode() == 429) return Page.failed("Too many searches. Try again later.");
        if (res.statusCode() == 404 || res.statusCode() == 401 || res.statusCode() == 403) return Page.failed("KLIPY doesn't accept this key.");
        if (res.statusCode() != 200) return Page.failed("KLIPY has a problem right now.");
        JsonObject data = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("data");
        List<ChatPicture> gifs = new ArrayList<>();
        for (JsonElement e : data.getAsJsonArray("data")) {
            try {
                JsonObject file = e.getAsJsonObject().getAsJsonObject("file");
                JsonObject large = gif(file, "md", "hd"), small = gif(file, "sm", "md");
                gifs.add(new ChatPicture(large.get("url").getAsString(), small.get("url").getAsString(), "",
                        large.get("width").getAsInt(), large.get("height").getAsInt()));
            } catch (RuntimeException notAGif) {
                // skipped
            }
        }
        return new Page(gifs, data.has("has_next") && data.get("has_next").getAsBoolean(), null);
    }

    private static JsonObject gif(JsonObject file, String size, String or) {
        return file.getAsJsonObject(file.has(size) ? size : or).getAsJsonObject("gif");
    }
}
