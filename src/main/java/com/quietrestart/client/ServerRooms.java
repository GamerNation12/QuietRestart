package com.quietrestart.client;

import com.quietrestart.ChatPicture;
import com.quietrestart.client.DiscordDms.Message;
import com.quietrestart.client.DiscordDms.Person;
import com.quietrestart.network.C2SRoomPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CRoomPacket;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/** Discord channels that this Minecraft server's own bot shares. Each one is kept like a person in the DMs. */
final class ServerRooms {
    private static final String NAMELESS = "#...";
    private static final long EVERY_MS = 1500L, PATIENCE_MS = 6000L, DISCORD_EPOCH = 1420070400000L;

    /** {@code game} is the name of its Discord server here. */
    static List<Person> all = List.of();
    static long chosen = 0L;
    static String problem = "";
    /** The name messages get on Discord, and whether that is the player's own account there. */
    static String as = "";
    static boolean linked = false, canEdit = false;
    /** The Discord servers of this Minecraft server, or null while that isn't known. */
    static List<Long> guilds = null;
    private static int version = -1;
    private static long nextAsk = 0L, firstAsk = 0L;
    private static boolean answered = false;

    private ServerRooms() {}

    static void reset() {
        all = List.of();
        chosen = 0L;
        problem = as = "";
        linked = canEdit = false;
        guilds = null;
        version = -1;
        nextAsk = firstAsk = 0L;
        answered = false;
    }

    static Person room() {
        return all.stream().filter(p -> p.id == chosen).findFirst().orElse(null);
    }

    static void choose(Person room) {
        chosen = room.id;
        problem = "";
        version = -1;
        nextAsk = 0L;
    }

    /** What to say instead of a channel's messages, or "". */
    static String note() {
        if (all.isEmpty() && Minecraft.getInstance().hasSingleplayerServer()) return "This works on servers with a Discord bot.";
        if (!answered) return Util.getMillis() - firstAsk > PATIENCE_MS ? "This server has no Discord channels to show. It may need a newer QuietRestart." : "Loading...";
        return all.isEmpty() ? "No channels yet. Whoever manages this server's Discord bot picks them on the bot's page in /qr settings." : "Click a channel on the left";
    }

    private static void ask(String text, long target) {
        if (Minecraft.getInstance().getConnection() == null) return;
        Person room = room();
        ModNetwork.CHANNEL.sendToServer(new C2SRoomPacket(room == null ? "" : Long.toUnsignedString(room.id), Math.max(0, version), text, target));
    }

    static boolean hasAnswered() {
        return answered;
    }

    static boolean gaveUp() {
        return !answered && firstAsk != 0L && Util.getMillis() - firstAsk > PATIENCE_MS;
    }

    /** While any page of the DMs is open, so the names are there before the click. */
    static void prepare() {
        if (!answered || all.stream().anyMatch(p -> p.name.equals(NAMELESS))) show();
    }

    /** While the page is on screen. */
    static void show() {
        long now = Util.getMillis();
        if (firstAsk == 0L) firstAsk = now;
        if (now < nextAsk || !answered && now - firstAsk > PATIENCE_MS) return;
        nextAsk = now + (all.stream().anyMatch(p -> p.name.equals(NAMELESS)) ? 500L : answered && room() != null ? EVERY_MS : 3000L);
        ask("", 0L);
    }

    static void send(String text) {
        problem = "";
        ask(text.length() > C2SRoomPacket.MAX_LENGTH ? text.substring(0, C2SRoomPacket.MAX_LENGTH) : text, 0L);
        nextAsk = Util.getMillis() + 400L;
    }

    /** Changes one of the player's messages, or deletes it without a text. */
    static void change(Message m, String text) {
        problem = "";
        ask(text.length() > C2SRoomPacket.MAX_LENGTH ? text.substring(0, C2SRoomPacket.MAX_LENGTH) : text, m.id());
        nextAsk = Util.getMillis() + 400L;
    }

    static void onAnswer(S2CRoomPacket packet) {
        answered = true;
        guilds = packet.guilds();
        List<Person> now = new ArrayList<>();
        for (S2CRoomPacket.Room r : packet.rooms()) {
            long id = Long.parseUnsignedLong(r.id());
            Person p = all.stream().filter(old -> old.id == id).findFirst().orElseGet(() -> new Person(id));
            p.name = r.name().isEmpty() ? NAMELESS : "#" + r.name();
            p.game = r.server();
            now.add(p);
        }
        all = now;
        Person room = room();
        if (room == null || !packet.room().equals(Long.toUnsignedString(room.id))) return;
        version = packet.version();
        problem = packet.note();
        canEdit = packet.mine() != null;
        as = packet.as();
        linked = packet.linked();
        String me = Minecraft.getInstance().getUser().getName();
        room.messages.clear();
        for (S2CRoomPacket.Line l : packet.lines()) {
            List<ChatPicture> pictures = l.pictures().isEmpty() ? List.of() : ChatMedia.read(l.pictures());
            room.messages.add(new Message(l.id(), canEdit ? packet.mine().contains(l.id()) : l.fromGame() && l.name().equals(me), l.name(), l.text(), (l.id() >>> 22) + DISCORD_EPOCH,
                    l.file().isEmpty() ? pictures.size() > 1 ? "and " + (pictures.size() - 1) + " more" : "" : "A " + l.file() + " on Discord", l.avatar(), pictures.isEmpty() ? null : pictures.get(0)));
        }
        room.note = room.messages.isEmpty() ? version == 0 ? "Loading..." : "No messages yet." : "";
        DiscordDms.version++;
    }
}
