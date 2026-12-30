package com.quietrestart;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Skins for the heads on the web console. They pass through this server, so visitors' browsers never
 * contact anyone else, and only players this server has seen can be asked for.
 */
final class WebSkins {
    private static final int MAX_KEPT = 300, MAX_BYTES = 100_000;
    private static final byte[] NONE = new byte[0];
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    private static final Map<UUID, String> urls = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> images = new ConcurrentHashMap<>();

    private WebSkins() {}

    static void remember(GameProfile profile) {
        for (Property p : profile.getProperties().get("textures")) {
            try {
                String json = new String(Base64.getDecoder().decode(p.getValue()), StandardCharsets.UTF_8);
                remember(profile.getId(), JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("textures")
                        .getAsJsonObject("SKIN").get("url").getAsString());
            } catch (RuntimeException e) {
                // No skin of their own: the page shows their initial.
            }
        }
    }

    static void remember(UUID id, String url) {
        if (url == null || !url.matches("https?://textures\\.minecraft\\.net/texture/[0-9a-f]{1,80}")) return;
        if (urls.size() >= MAX_KEPT) urls.clear();
        urls.put(id, url.replaceFirst("^http:", "https:"));
    }

    static String urlOf(UUID id) {
        return urls.get(id);
    }

    /** The skin as a PNG, or null. Waits for Mojang the first time. */
    static byte[] image(UUID id) {
        String url = urls.get(id);
        if (url == null) return null;
        if (images.size() >= MAX_KEPT) images.clear();
        byte[] image = images.computeIfAbsent(url, WebSkins::download);
        return image == null || image.length == 0 ? null : image;
    }

    private static byte[] download(String url) {
        try {
            HttpResponse<byte[]> res = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "QuietRestart").build(), HttpResponse.BodyHandlers.ofByteArray());
            byte[] b = res.body();
            boolean png = b.length > 8 && b.length <= MAX_BYTES && b[0] == (byte) 0x89 && b[1] == 'P' && b[2] == 'N';
            return res.statusCode() == 200 && png ? b : NONE;
        } catch (java.io.IOException e) {
            return null; // not remembered, so the next request tries again
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
