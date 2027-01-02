package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.quietrestart.network.C2SRoomPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CRoomPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Discord channels that the bot's manager picked for everyone to read and write in, next to the one for the chat.
 * The newest messages are kept in memory only. A player's game asks for them while it shows a channel.
 */
public final class DiscordRooms {
    private static final int KEEP = 50, MAX_QUOTE = 60;
    private static final long SEND_EVERY_MS = 700L, TRY_AGAIN_MS = 30_000L;

    private static final class Room {
        final String id;
        String name = "", server = "", guild = "", note = "", hook = null;
        /** Null until they are asked for. */
        List<S2CRoomPacket.Line> lines = null;
        long askedAt = 0L;
        int version = 0;

        Room(String id) {
            this.id = id;
        }
    }

    private static final Map<String, Room> rooms = new HashMap<>(); // guarded by this class
    /** How someone looks on that Discord server. {@code problem} is why they can't write, or "". */
    private record Who(String name, String head, String problem, long until) {}

    private static final long KNOWN_MS = 5 * 60_000L;
    private static final Map<String, Who> known = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<UUID, Long> sentAt = new HashMap<>(); // server thread only

    private DiscordRooms() {}

    private static boolean isOn() {
        return DiscordBridge.isReady() && ConfigEdits.get(QuietRestartConfig.DISCORD_BOT) && ConfigEdits.get(QuietRestartConfig.DISCORD_CHAT);
    }

    private static synchronized Room room(String id) {
        return DiscordBridge.more().contains(id) ? rooms.computeIfAbsent(id, Room::new) : null;
    }

    /** After a new connection. Version numbers go on, so games notice. */
    static synchronized void forget() {
        for (Room r : rooms.values()) {
            r.lines = null;
            r.askedAt = 0L;
            r.hook = null;
        }
    }

    public static void handle(ServerPlayer player, C2SRoomPacket packet) {
        if (!isOn()) {
            ModNetwork.sendRoom(player, new S2CRoomPacket(List.of(), "", 0, "", List.of(), List.of(), "", false));
            return;
        }
        Room room = room(packet.room());
        String note = room == null ? "" : packet.target() != 0L ? change(player, room, packet.target(), packet.text()) : packet.text().isBlank() ? "" : send(player, room, packet.text());
        List<S2CRoomPacket.Room> list = new ArrayList<>();
        synchronized (DiscordRooms.class) {
            for (String id : DiscordBridge.more()) {
                Room r = room(id);
                if (r == null) continue;
                load(r);
                list.add(new S2CRoomPacket.Room(id, r.name, r.server));
            }
            if (room == null) {
                ModNetwork.sendRoom(player, new S2CRoomPacket(list, "", 0, "", List.of(), List.of(), "", false));
            } else if (!note.isEmpty() || packet.version() != room.version) {
                List<S2CRoomPacket.Line> lines = room.lines == null ? List.of() : List.copyOf(room.lines);
                DiscordLinks.Link link = DiscordLinks.all().get(player.getUUID());
                Who who = link == null ? null : known.get(room.guild + "/" + link.id());
                ModNetwork.sendRoom(player, new S2CRoomPacket(list, room.id, room.version, note.isEmpty() ? room.note : note, lines,
                        lines.stream().map(S2CRoomPacket.Line::id).filter(id -> player.getUUID().equals(ChatStore.writerOf(Long.toUnsignedString(id)))).toList(),
                        link == null ? player.getGameProfile().getName() : who == null ? link.user() : who.name, link != null));
            }
        }
    }

    /** The channel's name and its newest messages, once. */
    private static void load(Room r) {
        if (r.lines != null || System.currentTimeMillis() - r.askedAt < TRY_AGAIN_MS) return;
        r.askedAt = System.currentTimeMillis();
        DiscordBridge.post(() -> {
            HttpResponse<String> about = DiscordBridge.call("GET", "/channels/" + r.id, null, true);
            String name = "", server = "", in = "";
            if (about.statusCode() == 200) {
                JsonObject c = JsonParser.parseString(about.body()).getAsJsonObject();
                name = DiscordText.cut(DiscordText.plain(DiscordBridge.text(c, "name")), 100);
                in = DiscordBridge.text(c, "guild_id");
                HttpResponse<String> guild = DiscordBridge.call("GET", "/guilds/" + in, null, true);
                if (guild.statusCode() == 200) server = DiscordText.cut(DiscordText.plain(DiscordBridge.text(JsonParser.parseString(guild.body()).getAsJsonObject(), "name")), 100);
            }
            HttpResponse<String> res = DiscordBridge.call("GET", "/channels/" + r.id + "/messages?limit=" + KEEP, null, true);
            List<S2CRoomPacket.Line> lines = new ArrayList<>();
            if (res.statusCode() == 200) {
                JsonArray all = JsonParser.parseString(res.body()).getAsJsonArray();
                for (JsonElement e : all) {
                    S2CRoomPacket.Line line = line(e.getAsJsonObject());
                    if (line != null) lines.add(0, line); // Discord starts with the newest
                }
            }
            synchronized (DiscordRooms.class) {
                r.name = name;
                r.server = server;
                r.guild = in;
                r.note = res.statusCode() == 200 ? "" : "The bot can't read this channel any more.";
                r.lines = lines;
                r.version++;
            }
        });
    }

    private static S2CRoomPacket.Line line(JsonObject d) {
        if (!d.has("author") || !d.get("author").isJsonObject()) return null;
        String id = DiscordBridge.text(d, "id");
        DiscordText.Message m = id.matches("\\d{5,20}") ? DiscordText.toGame(d, false) : null;
        if (m == null) return null;
        String text = m.text();
        if (m.answers() != null) {
            text = "> " + m.answers().name() + ": " + Emojis.cut(m.answers().text().replaceAll("\\s+", " "), MAX_QUOTE) + "\n" + text;
        }
        return new S2CRoomPacket.Line(Long.parseUnsignedLong(id), m.name(), m.avatar(), text, ChatPicture.write(m.pictures()),
                m.files().isEmpty() ? "" : m.files().get(0).label(), d.has("webhook_id"));
    }

    /** A new or changed message from Discord. What players write comes back this way too. */
    static void add(JsonObject d) {
        Room r = room(DiscordBridge.text(d, "channel_id"));
        if (r == null) return;
        S2CRoomPacket.Line line = line(d);
        if (line == null) return;
        synchronized (DiscordRooms.class) {
            if (r.lines == null) return;
            int at = -1;
            for (int i = 0; i < r.lines.size(); i++) if (r.lines.get(i).id() == line.id()) at = i;
            if (at >= 0) r.lines.set(at, line);
            else if (!r.lines.isEmpty() && Long.compareUnsigned(line.id(), r.lines.get(0).id()) < 0) return; // older than what's kept
            else r.lines.add(line);
            if (r.lines.size() > KEEP) r.lines.remove(0);
            r.version++;
        }
    }

    static void remove(String channel, String id) {
        Room r = room(channel);
        if (r == null || !id.matches("\\d{5,20}")) return;
        synchronized (DiscordRooms.class) {
            if (r.lines != null && r.lines.removeIf(l -> l.id() == Long.parseUnsignedLong(id))) r.version++;
        }
    }

    private static boolean isTooFast(ServerPlayer player) {
        long now = System.currentTimeMillis();
        if (now - sentAt.getOrDefault(player.getUUID(), 0L) < SEND_EVERY_MS) return true;
        sentAt.put(player.getUUID(), now);
        return false;
    }

    /** Players who connected their Discord account write with its name and picture. Others use the ones from the game. */
    private static Who whoIs(Room r, UUID player, String name, DiscordLinks.Link link) throws Exception {
        if (link == null) return new Who(name, DiscordBridge.headOf(player, name), "", 0L);
        String key = r.guild + "/" + link.id();
        Who before = known.get(key);
        if (before != null && before.until > System.currentTimeMillis()) return before;
        JsonObject member = new JsonObject(), user = null;
        HttpResponse<String> res = DiscordBridge.call("GET", "/guilds/" + r.guild + "/members/" + link.id(), null, true);
        if (res.statusCode() == 200) {
            member = JsonParser.parseString(res.body()).getAsJsonObject();
            user = member.getAsJsonObject("user");
        } else if (res.statusCode() == 404) { // not on that server
            res = DiscordBridge.call("GET", "/users/" + link.id(), null, true);
            if (res.statusCode() == 200) user = JsonParser.parseString(res.body()).getAsJsonObject();
        }
        String shown = user == null ? link.user() : DiscordText.nameOf(member, user), head = user == null ? "" : DiscordText.avatarOf(user), own = DiscordBridge.text(member, "avatar");
        if (own.matches("\\w+")) head = "https://cdn.discordapp.com/guilds/" + r.guild + "/users/" + link.id() + "/avatars/" + own + ".png?size=64";
        if (head.isEmpty()) head = "https://cdn.discordapp.com/embed/avatars/" + (Long.parseUnsignedLong(link.id()) >>> 22) % 6 + ".png";
        String until = DiscordBridge.text(member, "communication_disabled_until"), problem = "";
        try {
            if (!until.isEmpty() && java.time.OffsetDateTime.parse(until).toInstant().isAfter(java.time.Instant.now())) problem = shown + " is timed out on " + r.server + ".";
        } catch (java.time.DateTimeException e) {
            // not a date
        }
        Who who = new Who(shown, head, problem, System.currentTimeMillis() + (user == null ? 10_000L : KNOWN_MS));
        if (known.size() > 500) known.clear();
        known.put(key, who);
        return who;
    }

    private static void note(Room r, String note) {
        synchronized (DiscordRooms.class) {
            if (!r.note.equals(note)) r.version++;
            r.note = note;
        }
    }

    private static String change(ServerPlayer player, Room r, long message, String typed) {
        String id = Long.toUnsignedString(message), name = player.getGameProfile().getName(), text = DiscordText.plain(typed);
        if (!player.getUUID().equals(ChatStore.writerOf(id))) return "You can only change what you wrote here from the game.";
        if (isTooFast(player)) return "That was too fast. Try again.";
        UUID uuid = player.getUUID();
        DiscordLinks.Link link = DiscordLinks.all().get(uuid);
        System.out.println("[QuietRestart] #" + r.name + " on Discord <" + name + "> " + (text.isEmpty() ? "deleted a message" : "changed a message to: " + text));
        boolean pings = ConfigEdits.get(QuietRestartConfig.DISCORD_PINGS);
        DiscordBridge.post(() -> {
            if (r.hook == null) r.hook = DiscordBridge.makeHook(r.id);
            int status;
            if (text.isEmpty()) {
                status = DiscordBridge.erase(r.id, r.hook, id);
                if (status < 300 || status == 404) remove(r.id, id);
            } else {
                Who who = whoIs(r, uuid, name, link);
                if (!who.problem.isEmpty()) {
                    note(r, who.problem);
                    return;
                }
                status = DiscordBridge.change(r.id, r.hook, id, Mentions.toDiscord(text), pings, who.name, who.head);
            }
            note(r, status < 300 || status == 404 && text.isEmpty() ? "" : "Discord didn't change that message.");
        });
        return "";
    }

    private static String send(ServerPlayer player, Room r, String typed) {
        if (isTooFast(player)) return "That was too fast. Try again.";
        String text = DiscordText.plain(typed), name = player.getGameProfile().getName();
        if (text.isEmpty()) return "";
        UUID id = player.getUUID();
        DiscordLinks.Link link = DiscordLinks.all().get(id);
        MinecraftServer server = player.getServer();
        System.out.println("[QuietRestart] #" + r.name + " on Discord <" + name + "> " + text);
        boolean pings = ConfigEdits.get(QuietRestartConfig.DISCORD_PINGS);
        DiscordBridge.post(() -> {
            String hook = r.hook == null ? DiscordBridge.makeHook(r.id) : r.hook;
            Who who = whoIs(r, id, name, link);
            if (!who.problem.isEmpty()) {
                note(r, who.problem);
                return;
            }
            Mentions.Ready ready = Mentions.toDiscord(text);
            int status = 0;
            String sent = "";
            if (hook != null && !hook.isEmpty()) {
                JsonObject body = DiscordBridge.message(ready.text());
                if (pings) DiscordBridge.allow(body, ready);
                body.addProperty("username", who.name);
                body.addProperty("avatar_url", who.head);
                HttpResponse<String> res = DiscordBridge.call("POST", "/webhooks/" + hook + "?wait=true", body, false);
                status = res.statusCode();
                sent = res.body();
                r.hook = status == 404 ? null : hook;
            }
            if (status == 0 || status >= 300) {
                JsonObject card = DiscordBridge.embed(who.name, who.head, 0x57F287);
                card.getAsJsonArray("embeds").get(0).getAsJsonObject().addProperty("description", ready.text());
                HttpResponse<String> res = DiscordBridge.call("POST", "/channels/" + r.id + "/messages", card, true);
                status = res.statusCode();
                sent = res.body();
            }
            note(r, status < 300 ? "" : "The bot can't write in #" + r.name + ".");
            String message = status < 300 ? DiscordBridge.idOf(sent) : "";
            if (!message.isEmpty()) server.execute(() -> {
                ChatStore.wrote(message, id);
                synchronized (DiscordRooms.class) {
                    r.version++; // it may be on screen already, without its buttons
                }
            });
        });
        return "";
    }
}
