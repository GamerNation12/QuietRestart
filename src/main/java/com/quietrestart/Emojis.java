package com.quietrestart;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Emojis in chat. Discord's own way of writing them, {@code <:name:id>} for a server's emojis and the
 * character itself for the usual ones, is also how messages are kept for Discord and the web page.
 */
public final class Emojis {
    /** In the insertion of an emoji's hover text, in front of its key. Players without this version just see ":name:". */
    public static final String MARK = "quietrestart:emoji:";
    private static final int MAX_CODE_POINTS = 12;
    private static final char PICTURE = '\ufe0f'; // asks for the coloured version of a character like a heart
    /** Links and finished emojis come first, so nothing inside them is taken for a name. */
    private static final Pattern PARTS = Pattern.compile("<(a?):(\\w{2,32}):(\\d{15,21})>|https?://\\S+|:([\\w+\\-]{1,64}):");
    private static final Pattern FINISHED = Pattern.compile("<a?:\\w{2,32}:\\d{15,21}>");

    /** The connected Discord server's emojis: name to {@code <:name:id>}. */
    private static volatile Map<String, String> custom = Map.of();

    /** Every usual emoji, from Twemoji, which is what Discord shows. */
    private static final class Table {
        /** Without {@link #PICTURE}, to the picture's file name. */
        static final Map<String, String> FILES = new HashMap<>();
        static final Map<String, String> NAMES = new HashMap<>();
        /** The order of the names in the file; an emoji's best known one comes first. */
        static final Map<String, Integer> ORDER = new HashMap<>();
        /** Characters that are plain text unless {@link #PICTURE} follows. */
        static final Map<String, Boolean> TEXT = new HashMap<>();
        static final Map<Integer, Boolean> STARTS = new HashMap<>();

        static {
            try (var in = new BufferedReader(new InputStreamReader(
                    Emojis.class.getResourceAsStream("/assets/quietrestart/emojis.txt"), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    String[] words = line.split(" ");
                    boolean text = words[0].endsWith("*");
                    String file = text ? words[0].substring(0, words[0].length() - 1) : words[0];
                    StringBuilder s = new StringBuilder();
                    for (String hex : file.split("-")) s.appendCodePoint(Integer.parseInt(hex, 16));
                    String key = s.toString().replace(String.valueOf(PICTURE), "");
                    FILES.put(key, file);
                    STARTS.put(key.codePointAt(0), true);
                    if (text) {
                        TEXT.put(key, true);
                        s.append(PICTURE);
                    }
                    for (int i = 1; i < words.length; i++) {
                        if (NAMES.putIfAbsent(words[i], s.toString()) == null) ORDER.put(words[i], ORDER.size());
                    }
                }
            } catch (Exception e) {
                System.err.println("[QuietRestart] Could not load the emojis: " + e);
            }
        }
    }

    /** An emoji character in a text: where it ends and its picture's file name. */
    public record Found(int end, String file) {}

    private Emojis() {}

    static void setCustom(Map<String, String> emojis) {
        custom = Map.copyOf(emojis);
    }

    /** The emoji that starts at this place, or null. */
    public static Found at(String s, int from) {
        if (!Table.STARTS.containsKey(s.codePointAt(from))) return null;
        StringBuilder key = new StringBuilder();
        Found found = null;
        int i = from;
        for (int n = 0; n < MAX_CODE_POINTS && i < s.length(); n++) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c != PICTURE) key.appendCodePoint(c);
            String file = Table.FILES.get(key.toString());
            if (file == null) continue;
            boolean asked = c == PICTURE || i < s.length() && s.charAt(i) == PICTURE;
            if (!asked && Table.TEXT.containsKey(key.toString())) continue;
            if (c != PICTURE && asked) i++;
            found = new Found(i, file);
        }
        return found;
    }

    /** The connected Discord server's own, sorted by name. */
    static List<String> customList() {
        return new java.util.TreeMap<>(custom).values().stream().toList();
    }

    /** One for the picker: its picture's file, the character, and its names. The first name always means this one. */
    public record Choice(String file, String text, List<String> names) {}

    /** What the picker offers, in the order people know from phones. Skin tones are left out. */
    public static Map<String, List<Choice>> groups() {
        return Groups.ALL;
    }

    private static final class Groups {
        static final Map<String, List<Choice>> ALL = new LinkedHashMap<>();

        static {
            Map<String, List<String>> names = new HashMap<>();
            Table.NAMES.forEach((name, text) -> names.computeIfAbsent(text, t -> new ArrayList<>()).add(name));
            try (var in = new BufferedReader(new InputStreamReader(
                    Emojis.class.getResourceAsStream("/assets/quietrestart/emoji-groups.txt"), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    String[] words = line.split(" ");
                    List<Choice> all = new ArrayList<>();
                    for (int i = 1; i < words.length; i++) {
                        StringBuilder s = new StringBuilder();
                        for (String hex : words[i].split("-")) s.appendCodePoint(Integer.parseInt(hex, 16));
                        if (Table.TEXT.containsKey(s.toString().replace(String.valueOf(PICTURE), "")) && s.indexOf(String.valueOf(PICTURE)) < 0) s.append(PICTURE);
                        List<String> own = names.get(s.toString());
                        if (own == null) continue;
                        own.sort(java.util.Comparator.comparingInt((String n) -> Table.ORDER.get(n)));
                        all.add(new Choice(words[i], s.toString(), List.copyOf(own)));
                    }
                    ALL.put(words[0], List.copyOf(all));
                }
            } catch (Exception e) {
                System.err.println("[QuietRestart] Could not load the emoji groups: " + e);
            }
        }
    }

    /** The emoji with this name, or null. */
    private static String named(String name) {
        String own = custom.get(name);
        return own != null ? own : Table.NAMES.get(name.toLowerCase(Locale.ROOT));
    }

    /** Turns ":name:" into the emoji. */
    public static String finish(String text) {
        Matcher m = PARTS.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String emoji = m.group(4) == null ? null : named(m.group(4));
            m.appendReplacement(out, Matcher.quoteReplacement(emoji == null ? m.group() : emoji));
        }
        return m.appendTail(out).toString();
    }

    /** For the game's chat: links can be clicked, mentions stand out, and emojis say which picture they are. */
    static MutableComponent show(String text) {
        MutableComponent out = Component.empty();
        Matcher m = PARTS.matcher(text);
        int done = 0;
        while (m.find()) {
            String name, key;
            if (m.group(3) != null) {
                name = m.group(2);
                key = (m.group(1).isEmpty() ? "still:" : "moving:") + m.group(3);
            } else {
                String emoji = m.group(4) == null ? null : named(m.group(4));
                if (emoji == null) continue;
                name = m.group(4);
                Matcher own = PARTS.matcher(emoji);
                if (own.matches() && own.group(3) != null) key = (own.group(1).isEmpty() ? "still:" : "moving:") + own.group(3);
                else {
                    Found found = at(emoji, 0);
                    if (found == null) continue;
                    key = "usual:" + found.file();
                }
            }
            if (m.start() > done) out.append(Mentions.show(text.substring(done, m.start())));
            out.append(Component.literal(":" + name + ":").withStyle(Style.EMPTY.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    Component.literal(":" + name + ":").withStyle(s -> s.withInsertion(MARK + key))))));
            done = m.end();
        }
        if (done < text.length()) out.append(Mentions.show(text.substring(done)));
        return out;
    }

    /** The one emoji this text is, always written the same way. Null if it's anything else, or an emoji of a server the bot isn't in. */
    static String only(String text) {
        if (FINISHED.matcher(text).matches()) return custom.containsValue(text) ? text : null;
        return usual(text);
    }

    /** An emoji character, always written the same way, or null. */
    static String usual(String text) {
        Found f = text.isEmpty() ? null : at(text, 0);
        if (f == null || f.end() != text.length()) return null;
        StringBuilder s = new StringBuilder();
        for (String hex : f.file().split("-")) s.appendCodePoint(Integer.parseInt(hex, 16));
        if (Table.TEXT.containsKey(s.toString().replace(String.valueOf(PICTURE), "")) && s.indexOf(String.valueOf(PICTURE)) < 0) s.append(PICTURE);
        return s.toString();
    }

    /** For places that can only show letters: emojis become ":name:". */
    public static String asNames(String text) {
        StringBuilder out = new StringBuilder();
        text = text.replaceAll("<a?(:\\w{2,32}:)\\d{15,21}>", "$1");
        for (int i = 0; i < text.length(); ) {
            Found f = at(text, i);
            if (f == null) {
                out.appendCodePoint(text.codePointAt(i));
                i += Character.charCount(text.codePointAt(i));
                continue;
            }
            String name = Names.ALL.get(f.file());
            out.append(name == null ? "" : ":" + name + ":");
            i = f.end();
        }
        return out.toString();
    }

    private static final class Names {
        static final Map<String, String> ALL = new HashMap<>();

        static {
            groups().values().forEach(l -> l.forEach(c -> ALL.put(c.file(), c.names().get(0))));
        }
    }

    /** Whether {@link #show} would find an emoji. */
    static boolean hasNamed(String text) {
        Matcher m = PARTS.matcher(text);
        while (m.find()) if (m.group(3) != null || m.group(4) != null && named(m.group(4)) != null) return true;
        return false;
    }

    /** Shortens a message. An emoji counts as one letter and is never cut in half. */
    static String cut(String text, int max) {
        Matcher m = FINISHED.matcher(text);
        boolean more = m.find();
        int at = 0, before = 0;
        for (int n = 0; at < text.length(); n++) {
            if (n == max) return text.substring(0, before) + "\u2026";
            before = at;
            if (more && m.start() == at) {
                at = m.end();
                more = m.find();
            } else at += Character.charCount(text.codePointAt(at));
        }
        return text;
    }

    /** Changes everything but the finished emojis and links. */
    static String outside(String text, java.util.function.UnaryOperator<String> change) {
        Matcher m = PARTS.matcher(text);
        StringBuilder out = new StringBuilder();
        int done = 0;
        while (m.find()) {
            if (m.group(3) == null) continue;
            out.append(change.apply(text.substring(done, m.start()))).append(m.group());
            done = m.end();
        }
        return out.append(change.apply(text.substring(done))).toString();
    }
}
