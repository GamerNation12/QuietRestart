package com.quietrestart.client;

import com.quietrestart.ChatPicture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the picture or GIF that a message links to. Only looks at Discord's own files and the usual GIF sites, so a
 * stranger's link never makes this game open their website.
 */
final class DmPictures {
    static final int MAX_W = 150, MAX_H = 96;
    private static final int WAIT_W = 96, WAIT_H = 54, MAX_PAGE = 600_000;
    private static final Pattern LINK = Pattern.compile("https://[^\\s<>\"]+");
    private static final Pattern GIPHY = Pattern.compile("https://(?:www\\.)?giphy\\.com/gifs/(?:[\\w\\-]*-)?(\\w{6,40})(?:\\?\\S*)?");
    private static final Pattern TENOR = Pattern.compile("https://(?:www\\.)?tenor\\.com/(?:[a-zA-Z\\-]{2,6}/)?view/[\\w\\-%.]+(?:\\?\\S*)?");
    private static final Pattern TENOR_FILE = Pattern.compile("https://media\\d?\\.tenor\\.com/(?:m/)?([\\w\\-]{6,24})AAA[\\w\\-]{2}/");
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

    /** {@code link} is what a click opens. {@code show} is empty while it's being looked up. */
    record Found(String link, String show, String still, int w, int h) {}

    /** Tenor's pages and the GIF on them, or "" if there is none. Only touched by the game's own thread. */
    private static final Map<String, String> pages = new HashMap<>();
    private static final Set<String> looking = new HashSet<>();
    /** Goes up when a page was looked up. */
    static int version = 0;

    private DmPictures() {}

    /** Null if there is nothing to show. */
    static Found of(DiscordDms.Message m) {
        if (m.picture() != null) {
            ChatPicture p = m.picture();
            return ChatImages.failed(p.show(), p.still()) ? null : sized(p.link(), p.show(), p.still(), p.height() / (double) p.width(), p.width());
        }
        Matcher links = LINK.matcher(m.text());
        while (links.find()) {
            String link = links.group(), show = show(link);
            if (show == null || !show.isEmpty() && ChatImages.failed(show, "")) continue;
            Double tall = show.isEmpty() ? null : ChatImages.tall(show);
            return tall == null ? new Found(link, show, "", WAIT_W, WAIT_H) : sized(link, show, "", tall, MAX_W);
        }
        return null;
    }

    private static Found sized(String link, String show, String still, double tall, int most) {
        double w = Math.min(Math.min(MAX_W, Math.max(16, most)), MAX_H / tall);
        return new Found(link, show, still, Math.max(8, (int) Math.round(w)), Math.max(8, (int) Math.round(w * tall)));
    }

    private static String show(String link) {
        Matcher giphy = GIPHY.matcher(link);
        if (giphy.matches()) return "https://media.giphy.com/media/" + giphy.group(1) + "/200w.gif";
        if (TENOR.matcher(link).matches()) {
            String found = pages.get(link);
            if (found != null) return found.isEmpty() ? null : found;
            if (looking.add(link)) look(link);
            return "";
        }
        if (!ChatPicture.isTrusted(link)) return null;
        // The game can't read WebP, but Discord's picture server turns it into PNG.
        if (link.matches("https://(cdn\\.discordapp\\.com|media\\.discordapp\\.net)/attachments/[^?]+\\.webp(\\?.*)?")) {
            return link.replace("https://cdn.discordapp.com/", "https://media.discordapp.net/") + (link.contains("?") ? "&" : "?") + "format=png";
        }
        return link.matches("(?i)[^?]+\\.(gif|png|jpe?g)(\\?.*)?") ? link : null;
    }

    private static void look(String page) {
        CompletableFuture.supplyAsync(() -> {
            try {
                String at = page;
                for (int i = 0; i < 3; i++) {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(at)).timeout(Duration.ofSeconds(10)).header("User-Agent", "Mozilla/5.0 (compatible; QuietRestart)").build();
                    HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
                    try (InputStream in = res.body()) {
                        if (res.statusCode() / 100 == 3) { // old links move, but only within Tenor
                            at = URI.create(at).resolve(res.headers().firstValue("Location").orElse("")).toString();
                            if (!TENOR.matcher(at).matches()) return "";
                            continue;
                        }
                        if (res.statusCode() != 200) return "";
                        Matcher file = TENOR_FILE.matcher(new String(in.readNBytes(MAX_PAGE), StandardCharsets.UTF_8));
                        return file.find() ? "https://media.tenor.com/" + file.group(1) + "AAAAM/gif.gif" : ""; // its small version
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                // It just stays a link.
            }
            return "";
        }, Util.ioPool()).thenAcceptAsync(found -> {
            looking.remove(page);
            pages.put(page, found);
            version++;
        }, Minecraft.getInstance());
    }
}
