package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.quietrestart.network.C2SRoomPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CRoomPacket;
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
        String name = "", server = "", note = "", hook = null;
        /** Null until they are asked for. */
        List<S2CRoomPacket.Line> lines = null;
        long askedAt = 0L;
        int version = 0;

        Room(String id) {
            this.id = id;
        }
    }

    private static final Map<String, Room> rooms = new HashMap<>(); // guarded by this class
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
            ModNetwork.sendRoom(player, new S2CRoomPacket(List.of(), "", 0, "", List.of()));
            return;
        }
        Room room = room(packet.room());
        String note = room == null || packet.text().isBlank() ? "" : send(player, room, packet.text());
        List<S2CRoomPacket.Room> list = new ArrayList<>();
        synchronized (DiscordRooms.class) {
            for (String id : DiscordBridge.more()) {
                Room r = room(id);
                if (r == null) continue;
                load(r);
                list.add(new S2CRoomPacket.Room(id, r.name, r.server));
            }
            if (room == null) {
                ModNetwork.sendRoom(player, new S2CRoomPacket(list, "", 0, "", List.of()));
            } else if (!note.isEmpty() || packet.version() != room.version) {
                ModNetwork.sendRoom(player, new S2CRoomPacket(list, room.id, room.version, note.isEmpty() ? room.note : note,
                        room.lines == null ? List.of() : List.copyOf(room.lines)));
            }
        }
    }

    /** The channel's name and its newest messages, once. */
    private static void load(Room r) {
        if (r.lines != null || System.currentTimeMillis() - r.askedAt < TRY_AGAIN_MS) return;
        r.askedAt = System.currentTimeMillis();
        DiscordBridge.post(() -> {
            HttpResponse<String> about = DiscordBridge.call("GET", "/channels/" + r.id, null, true);
            String name = "", server = "";
            if (about.statusCode() == 200) {
                JsonObject c = JsonParser.parseString(about.body()).getAsJsonObject();
                name = DiscordText.cut(DiscordText.plain(DiscordBridge.text(c, "name")), 100);
                HttpResponse<String> guild = DiscordBridge.call("GET", "/guilds/" + DiscordBridge.text(c, "guild_id"), null, true);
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

    private static String send(ServerPlayer player, Room r, String typed) {
        long now = System.currentTimeMillis();
        if (now - sentAt.getOrDefault(player.getUUID(), 0L) < SEND_EVERY_MS) return "That was too fast. Try again.";
        sentAt.put(player.getUUID(), now);
        String text = DiscordText.plain(typed), name = player.getGameProfile().getName();
        if (text.isEmpty()) return "";
        UUID id = player.getUUID();
        System.out.println("[QuietRestart] #" + r.name + " on Discord <" + name + "> " + text);
        boolean pings = ConfigEdits.get(QuietRestartConfig.DISCORD_PINGS);
        DiscordBridge.post(() -> {
            String hook = r.hook == null ? DiscordBridge.makeHook(r.id) : r.hook, head = DiscordBridge.headOf(id, name);
            Mentions.Ready ready = Mentions.toDiscord(text);
            int status = 0;
            if (hook != null && !hook.isEmpty()) {
                JsonObject body = DiscordBridge.message(ready.text());
                if (pings) DiscordBridge.allow(body, ready);
                body.addProperty("username", name);
                body.addProperty("avatar_url", head);
                status = DiscordBridge.call("POST", "/webhooks/" + hook + "?wait=true", body, false).statusCode();
                r.hook = status == 404 ? null : hook;
            }
            if (status == 0 || status >= 300) {
                JsonObject card = DiscordBridge.embed(name, head, 0x57F287);
                card.getAsJsonArray("embeds").get(0).getAsJsonObject().addProperty("description", ready.text());
                status = DiscordBridge.call("POST", "/channels/" + r.id + "/messages", card, true).statusCode();
            }
            synchronized (DiscordRooms.class) {
                String before = r.note;
                r.note = status < 300 ? "" : "The bot can't write in #" + r.name + ".";
                if (!r.note.equals(before)) r.version++;
            }
        });
        return "";
    }
}
