package com.quietrestart.client;

import com.sun.jna.Pointer;
import net.minecraft.Util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Voice channels of the player's Discord servers. The player's own Discord app joins them, so its microphone and
 * mute buttons are the ones that count. It only ever joins when the player clicks Join.
 */
final class DiscordVoice {
    record Server(long id, String name) {}

    static final class Channel {
        final long id;
        final String name;
        final int position;
        List<String> people = List.of();

        Channel(long id, String name, int position) {
            this.id = id;
            this.name = name;
            this.position = position;
        }
    }

    private static final int VOICE = 2, STAGE = 13, LOOK_AT = 12;
    private static final long AGAIN_MS = 10_000L;

    static List<Server> servers = new ArrayList<>();
    static List<Channel> channels = new ArrayList<>();
    static Server chosen = null;
    static String note = "", problem = "";
    /** The channel the player is in, or 0. */
    static long in = 0L;
    static String inName = "";
    private static boolean asked = false;
    private static long nextLook = 0L;

    private DiscordVoice() {}

    static void reset() {
        servers = new ArrayList<>();
        channels = new ArrayList<>();
        chosen = null;
        note = problem = inName = "";
        in = 0L;
        asked = false;
    }

    static void listen(DiscordSdk sdk) {
        sdk.call("Client_SetDiscordClientVoiceChannelSelectedCallback", sdk.client, sdk.always((DiscordSdk.Created) (id, user) -> moved(id)), null, null);
    }

    private static void moved(long id) {
        in = id;
        inName = channels.stream().filter(c -> c.id == id).map(c -> c.name).findFirst().orElse("a voice channel");
        nextLook = 0L;
    }

    private static DiscordSdk ready() {
        return DiscordDms.state == DiscordDms.State.CONNECTED ? DiscordDms.sdk() : null;
    }

    /** While the page is on screen. */
    static void show() {
        DiscordSdk sdk = ready();
        if (sdk == null) return;
        if (!asked) {
            asked = true;
            note = "Loading your servers...";
            sdk.call("Client_GetUserGuilds", sdk.client, sdk.once((DiscordSdk.Many) (r, items, u) -> {
                List<Server> all = new ArrayList<>();
                for (int i = 0; i < items.size; i++) {
                    all.add(new Server(sdk.id("GuildMinimal_Id", items.at(i)), sdk.read("GuildMinimal_Name", items.at(i))));
                    sdk.call("GuildMinimal_Drop", items.at(i));
                }
                sdk.free(items);
                all.sort(Comparator.comparing(Server::name, String.CASE_INSENSITIVE_ORDER));
                servers = all;
                note = sdk.worked(r) ? all.isEmpty() ? "You aren't on any servers." : "Choose a server on the left" : "";
                if (!sdk.worked(r)) problem = "Your servers didn't load: " + sdk.problem(r);
            }), null, null);
        }
        if (chosen != null && !channels.isEmpty() && Util.getMillis() > nextLook) lookInside(sdk);
    }

    static void choose(Server server) {
        DiscordSdk sdk = ready();
        chosen = server;
        channels = new ArrayList<>();
        problem = "";
        note = "Loading...";
        if (sdk == null) return;
        sdk.call("Client_GetDiscordClientGuildVoiceChannels", sdk.client, server.id, sdk.once((DiscordSdk.Many) (r, items, u) -> {
            List<Channel> all = new ArrayList<>();
            for (int i = 0; i < items.size; i++) {
                Pointer c = items.at(i);
                int type = sdk.number("GuildChannel_Type", c);
                if (type == VOICE || type == STAGE) all.add(new Channel(sdk.id("GuildChannel_Id", c), sdk.read("GuildChannel_Name", c), sdk.number("GuildChannel_Position", c)));
                sdk.call("GuildChannel_Drop", c);
            }
            sdk.free(items);
            if (chosen != server) return;
            all.sort(Comparator.comparingInt(c -> c.position));
            channels = all;
            nextLook = 0L;
            note = sdk.worked(r) && all.isEmpty() ? "No voice channels here." : "";
            if (!sdk.worked(r)) problem = "Voice channels didn't load. Is your Discord app open on this PC? Discord said: " + sdk.problem(r);
        }), null, null);
    }

    /** Who is in each channel. */
    private static void lookInside(DiscordSdk sdk) {
        nextLook = Util.getMillis() + AGAIN_MS;
        for (Channel c : channels.subList(0, Math.min(LOOK_AT, channels.size()))) {
            sdk.call("Client_GetDiscordClientGuildVoiceChannel", sdk.client, c.id, sdk.once((DiscordSdk.Snapshot) (r, snapshot, u) -> {
                if (snapshot == null) return;
                if (sdk.worked(r)) {
                    DiscordSdk.Span members = new DiscordSdk.Span();
                    sdk.call("DiscordClientGuildVoiceSnapshot_Members", snapshot, members);
                    members.read();
                    List<String> names = new ArrayList<>();
                    for (int i = 0; i < members.size; i++) {
                        names.add(sdk.read("DiscordClientGuildVoiceMember_DisplayName", members.at(i)));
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
