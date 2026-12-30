package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.SharedConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns messages into what the other side can show. */
final class DiscordText {
    private static final int MAX_LENGTH = 256, MAX_NAME = 32;
    private static final Pattern WORDS = Pattern.compile("\\S+");

    /** {@code avatar} is empty for someone without a picture. */
    record Message(String name, String text, String avatar, List<File> files) {}

    record File(String label, String url) {}

    private DiscordText() {}

    static String cut(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max - 1)) + "\u2026";
    }

    /** What players type shows as they typed it, instead of turning bold or into a hidden link. */
    static String escape(String s) {
        return s.replaceAll("([\\\\*_~`|>\\[\\]()#])", "\\\\$1");
    }

    /** Links stay whole, or they wouldn't open. */
    static String toDiscord(String s) {
        Matcher m = WORDS.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String word = m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(word.matches("https?://[^\\s<>\\[\\]()]+") ? word : escape(word)));
        }
        return m.appendTail(out).toString();
    }

    /** Null when there is nothing the game could show, like a sticker. */
    static Message toGame(JsonObject d) {
        JsonObject author = d.getAsJsonObject("author");
        JsonObject member = d.has("member") && d.get("member").isJsonObject() ? d.getAsJsonObject("member") : null;
        String name = nameOf(member, author);

        String text = DiscordBridge.text(d, "content");
        for (JsonElement e : array(d, "mentions")) {
            JsonObject u = e.getAsJsonObject();
            String called = first(DiscordBridge.text(u, "global_name"), DiscordBridge.text(u, "username"), "someone");
            text = text.replaceAll("<@!?" + Pattern.quote(DiscordBridge.text(u, "id")) + ">", Matcher.quoteReplacement("@" + called));
        }
        text = text.replaceAll("<a?(:\\w+:)\\d+>", "$1").replaceAll("<#\\d+>", "#channel").replaceAll("<@&\\d+>", "@role");

        List<File> files = new ArrayList<>();
        for (JsonElement e : array(d, "attachments")) {
            JsonObject a = e.getAsJsonObject();
            String url = DiscordBridge.text(a, "url"), type = DiscordBridge.text(a, "content_type");
            if (files.size() < 4 && url.matches("https://(cdn\\.discordapp\\.com|media\\.discordapp\\.net)/\\S+")) {
                files.add(new File(type.startsWith("image/") ? "picture" : type.startsWith("video/") ? "video" : "file", url));
            }
        }
        text = cut(plain(text), MAX_LENGTH);
        if (text.isEmpty() && files.isEmpty()) return null;

        String id = DiscordBridge.text(author, "id"), hash = DiscordBridge.text(author, "avatar");
        String avatar = id.matches("\\d+") && hash.matches("\\w+")
                ? "https://cdn.discordapp.com/avatars/" + id + "/" + hash + ".png?size=64" : "";
        return new Message(name, text, avatar, files);
    }

    /** The name others see on that Discord server. */
    static String nameOf(JsonObject member) {
        return nameOf(member, member.getAsJsonObject("user"));
    }

    private static String nameOf(JsonObject member, JsonObject user) {
        return cut(first(plain(DiscordBridge.text(member, "nick")), plain(DiscordBridge.text(user, "global_name")),
                plain(DiscordBridge.text(user, "username")), "Someone"), MAX_NAME);
    }

    /** One line, without the game's colour codes. */
    static String plain(String s) {
        return SharedConstants.filterText(s.replaceAll("\\s+", " ")).replace("\u00a7", "").strip();
    }

    private static String first(String... options) {
        for (String s : options) if (!s.isEmpty()) return s;
        return "";
    }

    private static JsonArray array(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
    }
}
