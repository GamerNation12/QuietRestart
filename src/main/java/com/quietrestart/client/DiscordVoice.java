package com.quietrestart.client;

import com.sun.jna.Pointer;
import net.minecraft.Util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Voice channels of the Discord server that belongs to this Minecraft server. The player's own Discord app joins them, so its microphone and
 * mute buttons are the ones that count. It only ever joins when the player clicks Join.
 */
final class DiscordVoice {
    static final class Server {
        final long id;
        final String name;
        List<Channel> channels = List.of();
        String note = "Loading...", problem = "";
        private boolean loading = false;
        private long tryAgain = 0L;

        Server(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    static final class Channel {
        final long id;
        final String name;
        final int position;
        final long category;
        List<String> people = List.of();

        Channel(long id, String name, int position, long category) {
            this.category = category;
            this.id = id;
            this.name = name;
            this.position = position;
        }
    }

    private static final int VOICE = 2, CATEGORY = 4, STAGE = 13, LOOK_AT = 12;
    private static final long AGAIN_MS = 10_000L;

    /** Every Discord server the player is on, or null before they are loaded. */
    static List<Server> known = null;
    /** The ones to show. */
    static List<Server> servers = List.of();
    static Server chosen = null;
    static String problem = "";
    /** The channel the player is in, or 0. */
    static long in = 0L;
    static String inName = "";
    /** In the player's Discord app. Its buttons can only be pressed there. */
    private static boolean muted = false, deafened = false;
    private static boolean asked = false;
    private static long nextLook = 0L, nextAsk = 0L;

    private DiscordVoice() {}

    static void reset() {
        known = null;
        servers = List.of();
        chosen = null;
        problem = inName = "";
        muted = deafened = false;
        in = 0L;
        asked = false;
    }

    static void listen(DiscordSdk sdk) {
        sdk.call("Client_SetDiscordClientVoiceChannelSelectedCallback", sdk.client, sdk.always((DiscordSdk.Created) (id, user) -> moved(id)), null, null);
        sdk.call("Client_SetVoiceSettingsUpdatedCallback", sdk.client, sdk.always((DiscordSdk.Done) (settings, user) -> heard(sdk, settings)), null, null);
    }

    private static void heard(DiscordSdk sdk, Pointer settings) {
        if (settings == null) return;
        muted = sdk.test("VoiceSettings_SelfMute", settings);
        deafened = sdk.test("VoiceSettings_SelfDeaf", settings);
        sdk.call("VoiceSettings_Drop", settings);
    }

    static String muteState() {
        return deafened ? "Deafened in Discord" : muted ? "Muted in Discord" : "";
    }

    private static void moved(long id) {
        in = id;
        inName = servers.stream().flatMap(s -> s.channels.stream()).filter(c -> c.id == id).map(c -> c.name).findFirst().orElse("a voice channel");
        nextLook = 0L;
    }

    private static DiscordSdk ready() {
        return DiscordDms.state == DiscordDms.State.CONNECTED ? DiscordDms.sdk() : null;
    }

    /** What to say instead of channels, or "". */
    static String note() {
        if (chosen != null) return chosen.note;
        if (ServerRooms.hasAnswered() && ServerRooms.guilds == null || ServerRooms.gaveUp()) return "This server needs a newer QuietRestart.";
        if (ServerRooms.guilds != null && ServerRooms.guilds.isEmpty()) return "This server has no Discord bot.";
        return known == null || ServerRooms.guilds == null ? "Loading..." : "You aren't on this server's Discord.";
    }

    static List<Channel> channels() {
        return chosen == null ? List.of() : chosen.channels;
    }

    /** While any page of the DMs is open, so the channels are there before the click. */
    static void prepare() {
        DiscordSdk sdk = ready();
        if (sdk != null && !asked && Util.getMillis() > nextAsk) askServers(sdk);
        List<Long> ids = ServerRooms.guilds == null ? List.of() : ServerRooms.guilds;
        servers = known == null ? List.of() : ids.stream().flatMap(id -> known.stream().filter(s -> s.id == id)).toList();
        if (chosen == null || !servers.contains(chosen)) chosen = servers.isEmpty() ? null : servers.get(0);
        if (sdk != null) for (Server s : servers) if (s.channels.isEmpty() && !s.loading && Util.getMillis() > s.tryAgain) load(sdk, s);
    }

    /** While the page is on screen. */
    static void show() {
        DiscordSdk sdk = ready();
        if (sdk != null && !channels().isEmpty() && Util.getMillis() > nextLook) lookInside(sdk);
    }

    private static void askServers(DiscordSdk sdk) {
        asked = true;
        sdk.call("Client_GetUserGuilds", sdk.client, sdk.once((DiscordSdk.Many) (r, items, u) -> {
            List<Server> all = new ArrayList<>();
            for (int i = 0; i < items.size; i++) {
                all.add(new Server(sdk.id("GuildMinimal_Id", items.at(i)), sdk.read("GuildMinimal_Name", items.at(i))));
                sdk.call("GuildMinimal_Drop", items.at(i));
            }
            sdk.free(items);
            problem = sdk.worked(r) ? "" : "Your servers didn't load: " + sdk.problem(r);
            if (sdk.worked(r)) known = all;
            else {
                asked = false;
                nextAsk = Util.getMillis() + AGAIN_MS;
            }
        }), null, null);
    }

    static void choose(Server server) {
        chosen = server;
        problem = "";
        nextLook = 0L;
        server.tryAgain = 0L;
    }

    private static void load(DiscordSdk sdk, Server server) {
        server.loading = true;
        sdk.call("Client_GetDiscordClientGuildVoiceChannels", sdk.client, server.id, sdk.once((DiscordSdk.Many) (r, items, u) -> {
            List<Channel> all = new ArrayList<>();
            java.util.Map<Long, Integer> categories = new java.util.HashMap<>();
            Pointer parent = sdk.handle();
            for (int i = 0; i < items.size; i++) {
                Pointer c = items.at(i);
                int type = sdk.number("GuildChannel_Type", c);
                if (type == VOICE || type == STAGE) all.add(new Channel(sdk.id("GuildChannel_Id", c), sdk.read("GuildChannel_Name", c), sdk.number("GuildChannel_Position", c),
                        sdk.test("GuildChannel_ParentId", c, parent) ? parent.getLong(0) : 0L));
                else if (type == CATEGORY) categories.put(sdk.id("GuildChannel_Id", c), sdk.number("GuildChannel_Position", c));
                sdk.call("GuildChannel_Drop", c);
            }
            sdk.free(items);
            all.sort(Comparator.<Channel>comparingInt(c -> categories.getOrDefault(c.category, -1)).thenComparingInt(c -> c.position)); // as in Discord
            server.loading = false;
            server.tryAgain = Util.getMillis() + AGAIN_MS;
            server.channels = all;
            server.note = sdk.worked(r) && all.isEmpty() ? "No voice channels here." : "";
            server.problem = sdk.worked(r) ? "" : "Voice channels didn't load. Is your Discord app open on this PC? Discord said: " + sdk.problem(r);
            nextLook = 0L;
        }), null, null);
    }

    /** Who is in each channel. */
    private static void lookInside(DiscordSdk sdk) {
        nextLook = Util.getMillis() + AGAIN_MS;
        List<Channel> channels = channels();
        for (Channel c : channels.subList(0, Math.min(LOOK_AT, channels.size()))) {
            sdk.call("Client_GetDiscordClientGuildVoiceChannel", sdk.client, c.id, sdk.once((DiscordSdk.Snapshot) (r, snapshot, u) -> {
                if (snapshot == null) return;
                if (sdk.worked(r)) {
                    DiscordSdk.Span members = new DiscordSdk.Span();
                    sdk.call("DiscordClientGuildVoiceSnapshot_Members", snapshot, members);
                    members.read();
                    List<String> names = new ArrayList<>();
                    for (int i = 0; i < members.size; i++) {
                        boolean off = sdk.test("DiscordClientGuildVoiceMember_SelfMute", members.at(i)), deaf = sdk.test("DiscordClientGuildVoiceMember_SelfDeaf", members.at(i));
                        names.add(sdk.read("DiscordClientGuildVoiceMember_DisplayName", members.at(i)) + (deaf ? " (deafened)" : off ? " (muted)" : ""));
                        if (sdk.id("DiscordClientGuildVoiceMember_UserId", members.at(i)) == DiscordDms.self.id) {
                            muted = off;
                            deafened = deaf;
                        }
                        sdk.call("DiscordClientGuildVoiceMember_Drop", members.at(i));
                    }
                    sdk.free(members);
                    c.people = names;
                    if (sdk.test("DiscordClientGuildVoiceSnapshot_Selected", snapshot)) {
                        in = c.id;
                        inName = c.name;
                    } else if (in == c.id) in = 0L;
                }
                sdk.call("DiscordClientGuildVoiceSnapshot_Drop", snapshot);
            }), null, null);
        }
    }

    static void join(Channel c) {
        DiscordSdk sdk = ready();
        if (sdk == null) return;
        problem = "";
        // Only leaves another channel for this one because the player asked for it.
        sdk.call("Client_JoinDiscordClientGuildVoiceChannel", sdk.client, c.id, in != 0L ? 1 : 0, sdk.once((DiscordSdk.Done) (r, u) -> {
            if (sdk.worked(r)) moved(c.id);
            else problem = "Couldn't join: " + sdk.problem(r);
        }), null, null);
    }

    static void leave() {
        DiscordSdk sdk = ready();
        if (sdk == null || in == 0L) return;
        problem = "";
        sdk.call("Client_LeaveDiscordClientGuildVoiceChannel", sdk.client, in, sdk.once((DiscordSdk.Done) (r, u) -> {
            if (sdk.worked(r)) moved(0L);
            else problem = "Couldn't leave: " + sdk.problem(r);
        }), null, null);
    }
}
