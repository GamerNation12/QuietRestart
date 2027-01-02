package com.quietrestart;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CEditPacket;
import com.quietrestart.network.S2CReactionsPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AdvancementEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The game's public chat: what was said, its answers and reactions, and the way to the web console and Discord.
 * Only the last messages are kept. The game's own private messages never get here: they aren't a ServerChatEvent.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID)
public final class WebChat {
    public static final String WEB_KEY = "quietrestart.chat.web";
    /**
     * Its arguments are the name, the message, the address of the Discord picture, which may be empty, the message
     * without links to its pictures, and those pictures as written by {@link ChatPicture#write}.
     */
    public static final String DISCORD_KEY = "quietrestart.chat.discord";
    /** A GIF someone picked: the name, its link, the writer's skin, its pictures, and "web" if it came from the web page. */
    public static final String GIF_KEY = "quietrestart.chat.gif";
    static final int MAX_LENGTH = 256; // like the game's own chat
    private static final Gson GSON = new Gson();
    private static final int KEEP = 100;
    private static final int BURST = 4;
    private static final long REFILL_MS = 1500L;

    /**
     * A message. {@code tag} says where it came from if not the game. {@code picture} is only for people from Discord.
     * {@code only} is set for what just one player sees on the page. Written to a file by {@link ChatStore}.
     */
    static final class Line {
        long id;
        UUID player;
        String name, text, tag, picture = "";
        List<ChatPicture> pictures = List.of();
        List<DiscordText.File> files = List.of();
        List<String> mentions = List.of();
        ChatNote.Quote quote;
        /** The message's number on Discord, and its writer's if it came from there. */
        volatile String discord = "";
        String author = "";
        /** When its reactions last changed, in the same numbers as the ids. */
        long changed;
        /** For each emoji, who put it there: their number, and their name. */
        Map<String, Map<String, String>> reactions = new LinkedHashMap<>();
        /** The text isn't what it was at first. */
        boolean edited;
        transient UUID only;
        /** "in" or "out" for a private message. */
        transient String whisper;

        /** A file can be damaged or edited by hand. */
        boolean isWhole() {
            return text != null && picture != null && pictures != null && files != null && mentions != null && discord != null && author != null
                    && reactions != null && reactions.values().stream().allMatch(java.util.Objects::nonNull) && (name != null || player != null)
                    && (quote == null || quote.name() != null && quote.text() != null && quote.player() != null);
        }
    }

    /** Someone who has the page open and is logged in. */
    record Visitor(UUID id, String name, long seen) {}

    private record Answering(long message, long until) {}

    private static final int MAX_EMOJIS = 20, NAMES_SHOWN = 12, QUOTE_LENGTH = 120, SHOWN_ON_JOIN = 15;
    private static final long ANSWER_WITHIN_MS = 10_000L, HERE_MS = 90_000L, HISTORY_MS = 3L * 24 * 3600 * 1000;

    private static final Deque<Line> lines = new ArrayDeque<>(), output = new ArrayDeque<>();
    private static final Map<UUID, Long> busyUntil = new HashMap<>(), busyReacting = new HashMap<>();
    private static final Map<UUID, Answering> answering = new HashMap<>();
    private static final Map<UUID, Visitor> visitors = new HashMap<>();
    /** Deleted messages and when that was, for pages that still show them. */
    private static final Map<Long, Long> gone = new LinkedHashMap<>();
    private static long lastId = 0L;
    /** This mod already handles the message that is being checked. */
    private static boolean ours = false;

    private WebChat() {}

    static boolean isOn() {
        return ConfigEdits.get(QuietRestartConfig.WEB_CHAT);
    }

    private static synchronized Line add(UUID player, String name, String text, String tag, String picture,
                                         List<ChatPicture> pictures, List<DiscordText.File> files, ChatNote.Quote quote) {
        Line l = new Line();
        l.id = nextId();
        l.player = player;
        l.name = name;
        l.text = text;
        l.tag = tag;
        l.picture = picture;
        l.pictures = pictures;
        l.files = files;
        l.quote = quote;
        if (name != null) l.mentions = Mentions.in(text);
        lines.add(l);
        if (lines.size() > KEEP) lines.remove();
        ChatStore.touch();
        return l;
    }

    static synchronized void restore(List<Line> earlier) {
        lines.clear();
        output.clear();
        visitors.clear();
        answering.clear();
        gone.clear();
        lines.addAll(earlier);
        for (Line l : earlier) lastId = Math.max(lastId, Math.max(l.id, l.changed));
    }

    static synchronized List<Line> publicLines() {
        return new ArrayList<>(lines);
    }

    private static synchronized Line find(long id) {
        for (Line l : lines) if (l.id == id && l.name != null) return l;
        return null;
    }

    private static synchronized Line findOnDiscord(String id) {
        if (!id.isEmpty()) for (Line l : lines) if (l.discord.equals(id)) return l;
        return null;
    }

    private static synchronized void addOutput(Line l, UUID player) {
        l.id = nextId();
        l.only = player;
        output.add(l);
        if (output.size() > KEEP) output.remove();
    }

    /** Something only this player sees on the page, like what a command answered. */
    static void tell(UUID player, String text) {
        Line l = new Line();
        l.text = text;
        addOutput(l, player);
    }

    /** One side of a private message, for the page. */
    static void whisper(UUID reader, UUID other, String otherName, String way, String text) {
        Line l = new Line();
        l.player = other;
        l.name = otherName;
        l.text = text;
        l.whisper = way;
        addOutput(l, reader);
    }

    // ---- Who is on the page ----

    static void visited(WebLogins.User user) {
        visitors.put(user.id(), new Visitor(user.id(), user.name(), System.currentTimeMillis()));
    }

    private static boolean isHere(Visitor v) {
        return v != null && isOn() && System.currentTimeMillis() - v.seen < HERE_MS;
    }

    static boolean isVisiting(UUID id) {
        return isHere(visitors.get(id));
    }

    static Visitor visitor(String name) {
        for (Visitor v : visitors.values()) if (v.name.equalsIgnoreCase(name) && isHere(v)) return v;
        return null;
    }

    /** People who are only on the page. */
    static JsonArray visitorsForWeb(MinecraftServer server) {
        JsonArray out = new JsonArray();
        for (Visitor v : visitors.values()) {
            if (!isHere(v) || server.getPlayerList().getPlayer(v.id) != null) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", v.id.toString());
            o.addProperty("name", v.name);
            out.add(o);
        }
        return out;
    }

    /** Based on the clock, so numbers keep rising after a restart and open pages just carry on. */
    private static long nextId() {
        return lastId = Math.max(lastId + 1, System.currentTimeMillis());
    }

    /** What is new or changed after a number, plus this player's own command output. */
    static synchronized JsonArray since(long id, UUID viewer) {
        JsonArray out = new JsonArray();
        List<Line> all = new ArrayList<>();
        if (isOn()) all.addAll(lines);
        for (Line l : output) if (l.only.equals(viewer)) all.add(l);
        all.sort(Comparator.comparingLong(l -> l.id));
        for (Line l : all) {
            if (Math.max(l.id, l.changed) <= id) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", l.id);
            if (l.player != null) o.addProperty("player", l.player.toString());
            if (l.name != null) o.addProperty("name", l.name);
            o.addProperty("text", l.text);
            if (l.tag != null) o.addProperty("tag", l.tag);
            if (!l.picture.isEmpty()) o.addProperty("picture", l.picture);
            if (!l.pictures.isEmpty()) o.add("pictures", GSON.toJsonTree(l.pictures));
            if (!l.files.isEmpty()) o.add("files", GSON.toJsonTree(l.files));
            if (!l.mentions.isEmpty()) o.add("mentions", GSON.toJsonTree(l.mentions));
            if (l.quote != null) o.add("quote", GSON.toJsonTree(l.quote));
            if (l.edited) o.addProperty("edited", true);
            if (l.changed > 0) {
                o.addProperty("changed", l.changed);
                o.add("reactions", GSON.toJsonTree(reactionsFor(l, viewer == null ? "" : viewer.toString())));
            }
            if (l.whisper != null) o.addProperty("whisper", l.whisper);
            else if (l.only != null) o.addProperty("output", true);
            out.add(o);
        }
        if (id > 0) gone.forEach((message, when) -> {
            if (when <= id) return;
            JsonObject o = new JsonObject();
            o.addProperty("id", message);
            o.addProperty("changed", when);
            o.addProperty("gone", true);
            out.add(o);
        });
        return out;
    }

    /** Says something in the game's chat. Returns what went wrong, or null. Server thread only. */
    static String say(MinecraftServer server, WebLogins.User user, String typed, long answers) {
        if (!isOn()) return "Chat is turned off on this page.";
        String text = SharedConstants.filterText(typed).replace("\u00a7", "").strip();
        if (text.isEmpty()) return "Type a message first.";
        if (text.length() > MAX_LENGTH) return "That message is too long.";
        if (isTooFast(user.id())) return "Slow down a little.";

        Component message = Emojis.show(text);
        String plain = message.getString();
        if (user.inGame() != null) {
            message = check(user.inGame(), text, message);
            if (message == null) return "The server blocked that message.";
        }
        String full = Emojis.finish(message.getString().equals(plain) ? text : message.getString());
        send(server, add(user.id(), user.name(), full, "web", "", List.of(), List.of(), quoteOf(find(answers))), message, true);
        return null;
    }

    /** Shows a new message to everyone. {@code message} is how it looks in the game if that's more than its text. */
    private static void send(MinecraftServer server, Line l, Component message, boolean toDiscord) {
        server.getPlayerList().broadcastSystemMessage(inGame(l, message, false), false);
        sent(server, l, toDiscord);
    }

    private static void sent(MinecraftServer server, Line l, boolean toDiscord) {
        if (toDiscord) DiscordBridge.chat(l, l.quote == null ? null : find(l.quote.id()));
        // Whoever it's for hears about it when they come back.
        ChatStore.players().forEach((id, name) -> {
            boolean theirs = l.mentions.stream().anyMatch(at -> at.equalsIgnoreCase("@" + name)) || l.quote != null && l.quote.player().equalsIgnoreCase(name);
            if (theirs && !id.equals(l.player) && server.getPlayerList().getPlayer(id) == null && !isHere(visitors.get(id))) ChatStore.missed(id, l);
        });
    }

    private static ChatNote noteOf(Line l, boolean old) {
        return new ChatNote(l.id, old, l.quote, isOwn(l, l.player) ? l.player.toString() : null, !l.pictures.isEmpty());
    }

    /** What someone wrote on Discord can only be changed there. */
    private static boolean isOwn(Line l, UUID player) {
        return l.player != null && l.player.equals(player) && !"discord".equals(l.tag);
    }

    /** The message as the game gets it. Players' own mod turns these into a line with a head and pictures. */
    private static Component inGame(Line l, Component message, boolean old) {
        ChatNote note = noteOf(l, old);
        if (message == null) message = Emojis.show(l.text);
        if (l.edited) message = Component.empty().append(message).append(Component.literal(" (edited)").withStyle(ChatFormatting.DARK_GRAY));
        String url = l.player == null ? null : WebSkins.urlOf(l.player), skin = url == null ? "" : url; // for people who aren't in the game
        if ("discord".equals(l.tag)) {
            MutableComponent all = message.copy();
            for (DiscordText.File f : l.files) link(all, f.label(), f.url());
            Component withoutPictures = all.copy();
            for (ChatPicture p : l.pictures) link(all, "picture", p.link());
            return Component.translatableWithFallback(DISCORD_KEY, "[Discord] <%s> %s", l.name, ChatNote.attach(all, note), l.picture,
                    ChatNote.attach(withoutPictures, note), ChatPicture.write(l.pictures), l.player == null ? "" : l.name, skin);
        }
        if (l.pictures.isEmpty() && "web".equals(l.tag)) {
            return Component.translatableWithFallback(WEB_KEY, "[Web] <%s> %s", l.name, ChatNote.attach(message, note), skin);
        }
        if (!l.pictures.isEmpty()) message = ForgeHooks.newChatWithLinks(l.pictures.get(0).link());
        return Component.translatableWithFallback(GIF_KEY, "<%s> %s", l.name, ChatNote.attach(message, note), skin,
                l.pictures.isEmpty() ? "" : ChatPicture.write(l.pictures), l.tag == null ? "" : l.tag);
    }

    /** Lets other mods mute or filter it, like a message typed in the game. Null if one blocked it. */
    private static Component check(ServerPlayer player, String text, Component message) {
        ours = true;
        try {
            return ForgeHooks.onServerChatSubmittedEvent(player, text, message);
        } finally {
            ours = false;
        }
    }

    /** Sends a GIF from the picker. Returns what went wrong, or null. Server thread only. */
    static String gif(MinecraftServer server, UUID id, String name, ServerPlayer inGame, boolean web, String json, long answers) {
        if (web && !isOn()) return "Chat is turned off on this page.";
        if (!web && !ConfigEdits.chat()) return "The chat features are turned off on this server.";
        ChatPicture gif = Picker.read(json);
        if (gif == null) return "That GIF can't be sent.";
        if (isTooFast(id)) return "Slow down a little.";
        Component link = ForgeHooks.newChatWithLinks(gif.link());
        if (inGame != null && check(inGame, gif.link(), link) == null) return "The server blocked that message.";
        Line to = web ? find(answers) : takeAnswering(id);
        send(server, add(id, name, "", web ? "web" : null, "", List.of(gif), List.of(), quoteOf(to)), null, true);
        return null;
    }

    /** Shows a message from the connected Discord channel in the game and on the web page. Server thread only. */
    static void fromDiscord(MinecraftServer server, DiscordText.Message m) {
        if (!ConfigEdits.get(QuietRestartConfig.DISCORD_IN_GAME)) return;
        ChatNote.Quote quote = null;
        if (m.answers() != null) {
            quote = quoteOf(findOnDiscord(m.answers().id()));
            if (quote == null) {
                String player = DiscordLinks.playerOf(m.answers().author());
                quote = new ChatNote.Quote(0L, m.answers().name(), Emojis.cut(m.answers().text(), QUOTE_LENGTH), player == null ? "" : player);
            }
        }
        var link = DiscordLinks.find(m.author()); // they show as their player
        Line l = add(link == null ? null : link.getKey(), link == null ? m.name() : link.getValue().player(), m.text(), "discord", m.avatar(), m.pictures(), m.files(), quote);
        l.discord = m.id();
        l.author = m.author();
        send(server, l, null, false);
    }

    // ---- Answers ----

    private static ChatNote.Quote quoteOf(Line l) {
        if (l == null) return null;
        String text = !l.text.isEmpty() ? Emojis.cut(l.text, QUOTE_LENGTH) : !l.pictures.isEmpty() ? l.pictures.get(0).link().contains("gif") ? "GIF" : "Picture" : "File";
        String player = l.player != null ? l.name : l.author.isEmpty() ? null : DiscordLinks.playerOf(l.author);
        return new ChatNote.Quote(l.id, l.name, text, player == null ? "" : player);
    }

    /** What this player's next message answers. The game sends it right before that message. */
    private static Line takeAnswering(UUID player) {
        Answering a = answering.remove(player);
        return a == null || a.until < System.currentTimeMillis() ? null : find(a.message);
    }

    public static void handle(ServerPlayer player, com.quietrestart.network.C2SChatActionPacket packet) {
        if (!ConfigEdits.chat()) return;
        switch (packet.action()) {
            case REPLY -> answering.put(player.getUUID(), new Answering(packet.message(), System.currentTimeMillis() + ANSWER_WITHIN_MS));
            case REACT -> {
                String error = react(player.getServer(), player.getUUID(), player.getGameProfile().getName(), packet.message(), packet.emoji());
                if (error != null) player.sendSystemMessage(RestartMessages.status(error));
            }
        }
    }

    // ---- Changing and deleting ----

    public static void handle(ServerPlayer player, com.quietrestart.network.C2SEditPacket packet) {
        if (!ConfigEdits.chat()) return;
        String error = packet.text().isBlank() ? delete(player.getServer(), player.getUUID(), packet.message())
                : edit(player.getServer(), player.getUUID(), player, packet.message(), packet.text());
        if (error != null) player.sendSystemMessage(RestartMessages.status(error));
    }

    /** Returns what went wrong, or null. Server thread only. */
    static String edit(MinecraftServer server, UUID player, ServerPlayer inGame, long message, String typed) {
        Line l = find(message);
        if (l == null) return "That message is too old to change.";
        if (!isOwn(l, player)) return "You can only change your own messages.";
        if (!l.pictures.isEmpty()) return "A GIF can only be deleted.";
        String text = SharedConstants.filterText(typed).replace("\u00a7", "").strip();
        if (text.isEmpty()) return "Type a message first.";
        if (text.length() > MAX_LENGTH) return "That message is too long.";
        if (isTooFast(player)) return "Slow down a little.";
        Component shown = Emojis.show(text);
        String plain = shown.getString();
        if (inGame != null) {
            shown = check(inGame, text, shown);
            if (shown == null) return "The server blocked that message.";
        }
        String full = Emojis.finish(shown.getString().equals(plain) ? text : shown.getString());
        if (full.equals(l.text)) return null;
        change(server, l, full);
        System.out.println("[QuietRestart] <" + l.name + "> changed a message to: " + full);
        DiscordBridge.edit(l, l.quote == null ? null : find(l.quote.id()));
        return null;
    }

    static String delete(MinecraftServer server, UUID player, long message) {
        Line l = find(message);
        if (l == null) return "That message is too old to delete.";
        if (!isOwn(l, player)) return "You can only delete your own messages.";
        remove(server, l);
        System.out.println("[QuietRestart] <" + l.name + "> deleted a message");
        DiscordBridge.delete(l);
        return null;
    }

    private static void change(MinecraftServer server, Line l, String text) {
        synchronized (WebChat.class) {
            l.text = text;
            l.edited = true;
            l.mentions = Mentions.in(text);
            l.changed = nextId();
        }
        ChatStore.changed(l);
        S2CEditPacket packet = new S2CEditPacket(l.id, inGame(l, null, false));
        for (ServerPlayer p : server.getPlayerList().getPlayers()) ModNetwork.sendEdit(p, packet);
    }

    private static void remove(MinecraftServer server, Line l) {
        synchronized (WebChat.class) {
            lines.remove(l);
            gone.put(l.id, nextId());
            if (gone.size() > KEEP) gone.remove(gone.keySet().iterator().next());
        }
        ChatStore.forget(l.id);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) ModNetwork.sendEdit(p, new S2CEditPacket(l.id, null));
    }

    /** Someone changed their message on Discord. Pictures stay as they were. */
    static void editedOnDiscord(MinecraftServer server, DiscordText.Message m) {
        Line l = findOnDiscord(m.id());
        if (l != null && "discord".equals(l.tag) && !m.text().isEmpty() && !m.text().equals(l.text)) change(server, l, m.text());
    }

    /** Deleted on Discord, by whoever wrote it or someone who looks after that channel. */
    static void deletedOnDiscord(MinecraftServer server, String id) {
        Line l = findOnDiscord(id);
        if (l != null) remove(server, l);
    }

    // ---- Reactions ----

    /** Puts an emoji on a message, or takes it off again. Returns what went wrong, or null. Server thread only. */
    static String react(MinecraftServer server, UUID player, String name, long message, String typed) {
        Line l = find(message);
        if (l == null) return "That message is too old to react to.";
        String emoji = Emojis.only(Emojis.finish(typed.strip()));
        if (emoji == null) return "That emoji can't be used here.";
        Map<String, String> people = l.reactions.get(emoji);
        if (people == null && l.reactions.size() >= MAX_EMOJIS) return "That message has enough different emojis.";
        if (isTooFast(busyReacting, player, 400L, 10)) return "Slow down a little.";
        boolean on = people == null || !people.containsKey(player.toString()), before = hasPlayers(people);
        change(server, l, emoji, player.toString(), on ? name : null);
        // On Discord the bot reacts for all players together.
        boolean after = hasPlayers(l.reactions.get(emoji));
        if (before != after) DiscordBridge.react(l, emoji, after);
        return null;
    }

    private static boolean hasPlayers(Map<String, String> people) {
        return people != null && people.keySet().stream().anyMatch(k -> k.contains("-"));
    }

    /** {@code emoji} is null when someone cleared them all, and {@code person} when they cleared this one. */
    static void reactedOnDiscord(MinecraftServer server, String message, String emoji, String person, String name) {
        Line l = findOnDiscord(message);
        if (l == null || !ConfigEdits.get(QuietRestartConfig.DISCORD_IN_GAME)) return;
        if (person != null) {
            if (emoji != null && (name == null || l.reactions.containsKey(emoji) || l.reactions.size() < MAX_EMOJIS)) change(server, l, emoji, person, name);
            return;
        }
        if (emoji == null) l.reactions.clear();
        else l.reactions.remove(emoji);
        changed(server, l);
    }

    private static void change(MinecraftServer server, Line l, String emoji, String person, String name) {
        Map<String, String> people = l.reactions.computeIfAbsent(emoji, e -> new LinkedHashMap<>());
        if (name == null) people.remove(person);
        else people.put(person, name);
        if (people.isEmpty()) l.reactions.remove(emoji);
        changed(server, l);
    }

    private static void changed(MinecraftServer server, Line l) {
        synchronized (WebChat.class) {
            l.changed = nextId();
        }
        ChatStore.touch();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) sendReactions(p, l);
    }

    private static void sendReactions(ServerPlayer p, Line l) {
        ModNetwork.sendReactions(p, new S2CReactionsPacket(l.id, reactionsFor(l, p.getUUID().toString())));
    }

    private static List<S2CReactionsPacket.Reaction> reactionsFor(Line l, String viewer) {
        List<S2CReactionsPacket.Reaction> out = new ArrayList<>();
        l.reactions.forEach((emoji, people) -> out.add(new S2CReactionsPacket.Reaction(emoji, people.size(), people.containsKey(viewer),
                people.values().stream().limit(NAMES_SHOWN).toList())));
        return out;
    }

    // ---- For players who just joined ----

    private static void catchUp(ServerPlayer p) {
        long oldest = System.currentTimeMillis() - HISTORY_MS;
        List<Line> all = ChatStore.takeMissed(p.getUUID());
        List<Line> missed = all.subList(Math.max(0, all.size() - 5), all.size());
        Set<Long> below = missed.stream().map(l -> l.id).collect(Collectors.toSet()); // once is enough
        List<Line> said = publicLines().stream().filter(l -> l.name != null && l.id > oldest && !below.contains(l.id)).toList();
        if (ConfigEdits.get(QuietRestartConfig.CHAT_HISTORY) && !said.isEmpty()) {
            heading(p, "Earlier messages");
            said.subList(Math.max(0, said.size() - SHOWN_ON_JOIN), said.size()).forEach(l -> showOld(p, l));
        }
        if (missed.isEmpty()) return;
        heading(p, all.size() == 1 ? "You were pinged while you were away" : "You were pinged " + all.size() + " times while you were away");
        missed.forEach(l -> showOld(p, l));
    }

    private static void heading(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal("\u2500\u2500 ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(text).withStyle(ChatFormatting.GRAY)).append(" \u2500\u2500"));
    }

    private static void showOld(ServerPlayer p, Line l) {
        p.sendSystemMessage(inGame(l, null, true));
        Line now = find(l.id);
        if (now != null && !now.reactions.isEmpty()) sendReactions(p, now);
    }

    private static void link(MutableComponent message, String label, String url) {
        if (!message.getString().isEmpty()) message.append(" ");
        message.append(Component.literal("[" + label + "]").withStyle(s -> s.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Opens in your browser")))));
    }

    static boolean isTooFast(UUID id) {
        return isTooFast(busyUntil, id, REFILL_MS, BURST);
    }

    private static boolean isTooFast(Map<UUID, Long> until, UUID id, long each, int atOnce) {
        long now = System.currentTimeMillis(), busy = Math.max(now, until.getOrDefault(id, 0L));
        if (busy - now > each * (atOnce - 1)) return true;
        until.values().removeIf(t -> t < now);
        until.put(id, busy + each);
        return false;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onChat(ServerChatEvent event) {
        if (ours) return;
        UUID id = event.getPlayer().getUUID();
        String name = event.getPlayer().getGameProfile().getName(), text = event.getMessage().getString(), typed = event.getRawText();
        Component shown = event.getMessage();
        if (text.equals(typed)) { // no other mod changed it
            if (Emojis.hasNamed(typed) || Mentions.isIn(typed)) shown = Emojis.show(typed);
        } else typed = text;
        Line l = add(id, name, Emojis.finish(typed), null, "", List.of(), List.of(), quoteOf(takeAnswering(id)));
        if (ConfigEdits.chat()) event.setMessage(ChatNote.attach(shown, noteOf(l, false)));
        sent(event.getPlayer().getServer(), l, true);
    }

    private static String happened(ServerPlayer p, String text) {
        add(p.getUUID(), null, text, null, "", List.of(), List.of(), null);
        return text;
    }

    @SubscribeEvent
    public static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        WebSkins.remember(p.getGameProfile());
        ChatStore.joined(p.getUUID(), p.getGameProfile().getName());
        if (ConfigEdits.chat()) catchUp(p);
        DiscordLinks.joined(p.getUUID(), p.getGameProfile().getName());
        DiscordLinks.invite(p);
        DiscordBridge.joined(p.getUUID(), p.getGameProfile().getName(), happened(p, p.getGameProfile().getName() + " joined the game"));
    }

    @SubscribeEvent
    public static void onLeave(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            DiscordBridge.left(p.getUUID(), p.getGameProfile().getName(), happened(p, p.getGameProfile().getName() + " left the game"));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && p.level().getGameRules().getBoolean(GameRules.RULE_SHOWDEATHMESSAGES)) {
            DiscordBridge.died(p.getUUID(), p.getGameProfile().getName(), happened(p, p.getCombatTracker().getDeathMessage().getString()));
        }
    }

    @SubscribeEvent
    public static void onAdvancement(AdvancementEvent.AdvancementEarnEvent event) {
        var display = event.getAdvancement().getDisplay();
        if (event.getEntity() instanceof ServerPlayer p && display != null && display.shouldAnnounceChat()
                && p.level().getGameRules().getBoolean(GameRules.RULE_ANNOUNCE_ADVANCEMENTS)) {
            DiscordBridge.earned(p.getUUID(), p.getGameProfile().getName(),
                    happened(p, p.getGameProfile().getName() + " earned " + display.getTitle().getString()));
        }
    }
}
