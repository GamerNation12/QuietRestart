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
