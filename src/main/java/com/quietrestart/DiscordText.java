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
    record Message(String id, String author, String name, String text, String avatar, List<ChatPicture> pictures, List<File> files, Answered answers) {}

    /** The message that someone replied to. {@code author} is their number on Discord. */
    record Answered(String id, String author, String name, String text) {}

    record File(String label, String url) {}

    private DiscordText() {}

    static String cut(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max - 1)) + "\u2026";
    }

    /** What players type shows as they typed it, instead of turning bold or into a hidden link. */
    static String escape(String s) {
        return s.replaceAll("([\\\\*_~`|>\\[\\]()#])", "\\\\$1");
    }

    /** Links and emojis stay whole, or they wouldn't work. */
    static String toDiscord(String s) {
        return Emojis.outside(s, DiscordText::escapeWords);
    }

    private static String escapeWords(String s) {
        Matcher m = WORDS.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String word = m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(word.matches("https?://[^\\s<>\\[\\]()]+") ? word : escape(word)));
        }
        return m.appendTail(out).toString();
    }

    /** Null when there is nothing the game could show. */
    static Message toGame(JsonObject d) {
        return toGame(d, true);
    }

    /** {@code known}: whether players can ping these people in the chat. */
    static Message toGame(JsonObject d, boolean known) {
        JsonObject author = d.getAsJsonObject("author");
        JsonObject member = d.has("member") && d.get("member").isJsonObject() ? d.getAsJsonObject("member") : null;
        String name = nameOf(member, author);
        if (known) Mentions.remember(member, author);

        String text = DiscordBridge.text(d, "content");
        for (JsonElement e : array(d, "mentions")) {
            JsonObject u = e.getAsJsonObject();
            JsonObject there = u.has("member") && u.get("member").isJsonObject() ? u.getAsJsonObject("member") : null;
            if (known) Mentions.remember(there, u);
            String player = DiscordLinks.playerOf(DiscordBridge.text(u, "id")), called = player == null ? nameOf(there, u) : player; // rings in their game
            text = text.replaceAll("<@!?" + Pattern.quote(DiscordBridge.text(u, "id")) + ">", Matcher.quoteReplacement("@" + called));
        }
        text = text.replaceAll("<#\\d+>", "#channel").replaceAll("<@&\\d+>", "@role");

        List<ChatPicture> pictures = new ArrayList<>();
        List<File> files = new ArrayList<>();
        for (JsonElement e : array(d, "attachments")) {
            JsonObject a = e.getAsJsonObject();
            String url = DiscordBridge.text(a, "url"), type = DiscordBridge.text(a, "content_type");
            boolean hidden = DiscordBridge.text(a, "filename").startsWith("SPOILER_");
            ChatPicture picture = hidden ? null : ChatPicture.ofFile(a);
            if (picture != null) {
                if (pictures.size() < ChatPicture.MAX) pictures.add(picture);
            } else if (files.size() < 4 && url.matches("https://(cdn\\.discordapp\\.com|media\\.discordapp\\.net)/\\S+")) {
                files.add(new File(hidden ? "spoiler" : type.startsWith("image/") ? "picture" : type.startsWith("video/") ? "video" : "file", url));
            }
        }
        for (JsonElement e : array(d, "sticker_items")) {
            JsonObject s = e.getAsJsonObject();
            String id = DiscordBridge.text(s, "id"), format = DiscordBridge.text(s, "format_type");
            if (!id.matches("\\d+") || !format.matches("[124]")) continue; // the others are drawings only Discord can play
            String url = format.equals("4") ? "https://media.discordapp.net/stickers/" + id + ".gif" : "https://cdn.discordapp.com/stickers/" + id + ".png";
            if (pictures.size() < ChatPicture.MAX) pictures.add(new ChatPicture(url, url, "", 160, 160));
        }
        for (JsonElement e : array(d, "embeds")) {
            ChatPicture picture = text.contains("||") ? null : ChatPicture.ofEmbed(e.getAsJsonObject());
            if (picture == null || pictures.size() >= ChatPicture.MAX) continue;
            pictures.add(picture);
            if (text.strip().equals(picture.link())) text = ""; // the picture is the link
        }
        text = Emojis.cut(plain(text), MAX_LENGTH);
        if (text.isEmpty() && files.isEmpty() && pictures.isEmpty()) return null;

        return new Message(DiscordBridge.text(d, "id"), DiscordBridge.text(author, "id"), name, text, avatarOf(author), pictures, files, answered(d));
    }

    private static Answered answered(JsonObject d) {
        if (!d.has("referenced_message") || !d.get("referenced_message").isJsonObject()) return null;
        JsonObject m = d.getAsJsonObject("referenced_message");
        if (!m.has("author") || !m.get("author").isJsonObject()) return null;
        String text = plain(DiscordBridge.text(m, "content").replaceAll("(?m)^-# .*\\R?", "").replaceAll("<@[!&]?\\d+>", "@someone").replaceAll("<#\\d+>", "#channel"));
        return new Answered(DiscordBridge.text(m, "id"), DiscordBridge.text(m.getAsJsonObject("author"), "id"), nameOf(null, m.getAsJsonObject("author")),
                text.isEmpty() ? "Picture or file" : text);
    }

    static String avatarOf(JsonObject user) {
        String id = DiscordBridge.text(user, "id"), hash = DiscordBridge.text(user, "avatar");
        return id.matches("\\d+") && hash.matches("\\w+")
                ? "https://cdn.discordapp.com/avatars/" + id + "/" + hash + ".png?size=64" : "";
    }

    /** The name others see on that Discord server. */
    static String nameOf(JsonObject member) {
        return nameOf(member, member.getAsJsonObject("user"));
    }

    static String nameOf(JsonObject member, JsonObject user) {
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
