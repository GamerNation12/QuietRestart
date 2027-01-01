package com.quietrestart;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A picture or GIF in a message. {@code link} opens when it's clicked, {@code show} is the version to
 * show, and {@code still} is used if that one doesn't load; it may be empty.
 */
public record ChatPicture(String link, String show, String still, int width, int height) {
    public static final int MAX = 4; // in one message
    private static final int PREVIEW_WIDTH = 480, PREVIEW_HEIGHT = 360, ANIMATED = 1 << 5;
    private static final Gson GSON = new Gson();

    /** Players' games and browsers only ever download from these. */
    private static final Pattern TRUSTED = Pattern.compile("https://(cdn\\.discordapp\\.com|media\\.discordapp\\.net|images-ext-[12]\\.discordapp\\.net"
            + "|media\\d?\\.tenor\\.com|static\\d?\\.klipy\\.com|(media\\d?|i)\\.giphy\\.com)/[^\\s\"'\\\\<>]+");
    /** The same places for the web page's Content-Security-Policy. */
    static final String SOURCES = "https://cdn.discordapp.com https://media.discordapp.net https://images-ext-1.discordapp.net "
            + "https://images-ext-2.discordapp.net https://*.tenor.com https://*.klipy.com https://*.giphy.com";

    /** What Discord's GIF button sends: a link to a page that has the GIF. */
    private static final Pattern GIF_PAGE = Pattern.compile("https://((www\\.)?tenor\\.com/view|(www\\.)?giphy\\.com/gifs|(www\\.)?klipy\\.com/gifs)/[\\w\\-%.]+(\\?\\S*)?");
    private static final Pattern TENOR = Pattern.compile("^https://media\\d?\\.tenor\\.com/(?:m/)?([\\w\\-]{6,24})AAA[\\w\\-]{2}/");
    private static final Pattern GIPHY = Pattern.compile("^https://(?:media\\d?|i)\\.giphy\\.com/media/(?:v1\\.[\\w\\-=.]+/)?(\\w{6,40})/");

    public static boolean isTrusted(String url) {
        return TRUSTED.matcher(url).matches();
    }

    public static boolean isKlipyGif(String url) {
        return url.length() <= 400 && url.matches("https://static\\d?\\.klipy\\.com/[\\w\\-./%]+\\.gif(\\?[\\w\\-.=&%]*)?");
    }

    /** GIFs the usual sites keep, straight from them or through Discord. Files sent on Discord aren't among them: their links run out. */
    private static final Pattern LASTING = Pattern.compile("https://(images-ext-[12]\\.discordapp\\.net/external/[\\w\\-]+/(%3F[\\w\\-.%]*/)?https/)?"
            + "(static\\d?\\.klipy\\.com|media\\d?\\.tenor\\.com|(media\\d?|i)\\.giphy\\.com)/[\\w\\-./%=]+(\\?[\\w\\-.=&%]*)?");

    /** Whether it can be saved and sent again: {@code show} moves, and {@code link} is that GIF or its page. */
    public static boolean isLastingGif(String link, String show) {
        return link.length() <= 400 && show.length() <= 400 && LASTING.matcher(show).matches() && show.matches(".*(\\.gif(\\?.*)?|[?&]format=gif(&.*)?)")
                && (GIF_PAGE.matcher(link).matches() || LASTING.matcher(link).matches() && link.matches("[^?]*\\.gif(\\?.*)?"));
    }

    public static String write(List<ChatPicture> pictures) {
        return pictures.isEmpty() ? "" : GSON.toJson(pictures.toArray());
    }

    /** Null for a file that isn't a picture. */
    static ChatPicture ofFile(JsonObject a) {
        String url = DiscordBridge.text(a, "url"), proxy = DiscordBridge.text(a, "proxy_url"), type = DiscordBridge.text(a, "content_type");
        if (!type.startsWith("image/") || !isTrusted(url)) return null;
        int w = number(a, "width"), h = number(a, "height");
        if (w < 1 || h < 1) return null;
        boolean moving = type.equals("image/gif") || (number(a, "flags") & ANIMATED) != 0;
        String small = isTrusted(proxy) ? smaller(proxy, w, h, type.equals("image/jpeg") ? "jpeg" : "png") : "";
        if (moving && !small.isEmpty()) return new ChatPicture(url, smaller(proxy, w, h, "gif"), url, w, h);
        return small.isEmpty() ? new ChatPicture(url, url, "", w, h) : new ChatPicture(url, small, url, w, h);
    }

    /** Discord's preview of a link to a picture, or null. */
    static ChatPicture ofEmbed(JsonObject e) {
        if (!DiscordBridge.text(e, "type").matches("image|gifv") || !e.has("thumbnail")) return null;
        JsonObject t = e.getAsJsonObject("thumbnail");
        String link = DiscordBridge.text(e, "url"), proxy = DiscordBridge.text(t, "proxy_url");
        int w = number(t, "width"), h = number(t, "height");
        if (!link.matches("https?://\\S+") || !isTrusted(proxy) || w < 1 || h < 1) return null;
        String still = smaller(proxy, w, h, "png"), from = DiscordBridge.text(t, "url");
        Matcher tenor = TENOR.matcher(from), giphy = GIPHY.matcher(from);
        // For these two, Discord only links a still picture or a video. They keep a small GIF next to it.
        String show = tenor.find() ? "https://media.tenor.com/" + tenor.group(1) + "AAAAM/gif.gif"
                : giphy.find() ? "https://media.giphy.com/media/" + giphy.group(1) + "/200w.gif"
                : DiscordBridge.text(e, "type").equals("gifv") || from.matches("[^?]*\\.gif(\\?.*)?") ? smaller(proxy, w, h, "gif") : still;
        return new ChatPicture(link, show, show.equals(still) ? "" : still, w, h);
    }

    /** Discord's picture server makes it smaller, and turns formats the game can't read into ones it can. */
    private static String smaller(String url, int w, int h, String format) {
        double by = Math.min(1, Math.min(PREVIEW_WIDTH / (double) w, PREVIEW_HEIGHT / (double) h));
        return url + (url.contains("?") ? "&" : "?") + "format=" + format + "&width=" + Math.max(1, Math.round(w * by)) + "&height=" + Math.max(1, Math.round(h * by));
    }

    /** Whether Discord is likely to add a picture to this message in a moment: it's just a link to a GIF or a picture. */
    static boolean isLink(String text) {
        return GIF_PAGE.matcher(text).matches() || text.matches("(?i)https://[^\\s?]+\\.(gif|png|jpe?g|webp)(\\?\\S*)?");
    }

    private static int number(JsonObject o, String key) {
        try {
            return o.get(key).getAsInt();
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
