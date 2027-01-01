package com.quietrestart.client;

import com.quietrestart.QuietRestart;
import com.quietrestart.client.DiscordDms.Person;
import com.sun.jna.Pointer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.UUID;

/**
 * Voice calls between two friends who both use this mod. Discord has no calls in DMs for games, so this makes a private
 * room with a secret name, and a game invite takes that name to the friend. The microphone only turns on after
 * the player clicked Call or Answer, and while it's on, a sign stays on the screen.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class DiscordCall {
    private static final String PREFIX = "quietrestart-call-";
    private static final int JOIN = 1, DISCONNECTED = 0;
    private static final long RING_MS = 45_000L, SETUP_MS = 20_000L, CHIME_MS = 2_000L;

    enum State { NONE, STARTING, RINGING, TALKING }

    static State state = State.NONE;
    static Person with = null;
    static boolean muted = false;
    /** Someone who is calling right now. */
    static Person caller = null;
    private static Pointer invite = null, call = null;
    private static String secret = "";
    private static boolean mine = false, invited = false, wasConnected = false;
    private static long lobby = 0L, since = 0L, ringUntil = 0L, nextLook = 0L, nextChime = 0L;
    /** Goes up with every call, so a late answer about an old one is ignored. */
    private static int number = 0;

    private DiscordCall() {}

    static void listen(DiscordSdk sdk) {
        sdk.call("Client_SetActivityInviteCreatedCallback", sdk.client, sdk.always((DiscordSdk.Done) (i, u) -> onInvite(sdk, i)), null, null);
        // After pressing Join on the invite in Discord itself.
        sdk.call("Client_SetActivityJoinCallback", sdk.client, sdk.always((DiscordSdk.Text) (text, u) -> {
            String name = text.text();
            if (state == State.NONE && name.startsWith(PREFIX)) join(caller == null ? new Person(0L) : caller, name, false);
        }), null, null);
    }

    static boolean busy() {
        return state != State.NONE;
    }

    /** The room's name for the profile, which is where Discord takes an invite from. "" without a call. */
    static String party() {
        return busy() && mine && lobby != 0L ? secret : "";
    }

    static String label() {
        if (caller != null) return caller.name + " is calling";
        if (state == State.STARTING) return "Connecting...";
        if (state == State.RINGING) return "Calling " + with.name + "...";
        long s = (Util.getMillis() - since) / 1000L;
        return with.name + "  " + s / 60 + ":" + String.format("%02d", s % 60);
    }

    // ---- Calling and answering ----

    static void start(Person p) {
        if (busy() || DiscordDms.state != DiscordDms.State.CONNECTED) return;
        if (caller == p) answer();
        else join(p, PREFIX + UUID.randomUUID(), true);
    }

    private static void join(Person p, String name, boolean calling) {
        DiscordSdk sdk = DiscordDms.sdk();
        forgetCaller();
        DiscordDms.problem = "";
        state = State.STARTING;
        with = p;
        secret = name;
        mine = calling;
        muted = invited = wasConnected = false;
        since = Util.getMillis();
        int n = ++number;
        sdk.call("Client_CreateOrJoinLobby", sdk.client, sdk.text(name), sdk.once((DiscordSdk.Sent) (r, id, u) -> {
            if (!sdk.worked(r)) {
                if (n == number) end("The call didn't start: " + sdk.problem(r));
                return;
            }
            if (n != number || state != State.STARTING) { // hung up meanwhile
                leave(sdk, id);
                return;
            }
            lobby = id;
            Pointer made = sdk.handle();
            if (!sdk.test("Client_StartCall", sdk.client, id, made)) {
                end("The call didn't start.");
                return;
            }
            call = made;
            if (mine) DiscordProfile.refresh(); // and then onProfile
        }), null, null);
    }

    /** The profile now has the room's name, so the invite can go out. */
    static void onProfile(boolean worked, String why) {
        if (!busy() || !mine || invited || lobby == 0L) return;
        if (!worked) {
            end("The call didn't start: " + why);
            return;
        }
        invited = true;
        DiscordSdk sdk = DiscordDms.sdk();
        int n = number;
        sdk.call("Client_SendActivityInvite", sdk.client, with.id, sdk.text("I'm calling you from Minecraft! Answer in the DMs tab of QuietRestart."),
                sdk.once((DiscordSdk.Done) (r, u) -> {
                    if (n != number) return;
                    if (sdk.worked(r)) {
                        if (state == State.STARTING) state = State.RINGING;
                        since = state == State.RINGING ? Util.getMillis() : since;
                    } else end("Couldn't call " + with.name + ": " + sdk.problem(r));
                }), null, null);
    }

    private static void onInvite(DiscordSdk sdk, Pointer given) {
        Pointer own = sdk.keepForLong(given.getLong(0));
        long from = sdk.id("ActivityInvite_SenderId", own);
        boolean ours = sdk.number("ActivityInvite_Type", own) == JOIN && Long.toUnsignedString(sdk.id("ActivityInvite_ApplicationId", own)).equals(DiscordDms.app());
        if (!ours || !sdk.test("ActivityInvite_IsValid", own) || busy() || caller != null || from == DiscordDms.self.id || HiddenFriends.has(from)) {
            sdk.call("ActivityInvite_Drop", own);
            return;
        }
        invite = own;
        caller = DiscordDms.person(from);
        ringUntil = Util.getMillis() + RING_MS;
        nextChime = 0L;
        ChatDms.onCall(caller);
    }

    static void answer() {
        if (caller == null || busy()) return;
        DiscordSdk sdk = DiscordDms.sdk();
        Person from = caller;
        int n = ++number;
        sdk.call("Client_AcceptActivityInvite", sdk.client, invite, sdk.once((DiscordSdk.Accepted) (r, text, u) -> {
            if (n != number || busy()) return;
            String name = text.text();
            if (sdk.worked(r) && name.startsWith(PREFIX)) join(from, name, false);
            else DiscordDms.problem = "Couldn't answer: " + (sdk.worked(r) ? "that wasn't a call." : sdk.problem(r));
        }), null, null);
        forgetCaller();
    }

    static void decline() {
        forgetCaller();
    }

    private static void forgetCaller() {
        if (invite != null && DiscordDms.sdk() != null) DiscordDms.sdk().call("ActivityInvite_Drop", invite);
        invite = null;
        caller = null;
    }

    // ---- During a call ----

    static void mute() {
        if (call == null) return;
        muted = !muted;
        DiscordDms.sdk().call("Call_SetSelfMute", call, muted ? 1 : 0);
    }

    /** {@code why} is empty when the player did it. */
    static void end(String why) {
        forgetCaller();
        if (!busy()) return;
        DiscordSdk sdk = DiscordDms.sdk();
        boolean shown = mine;
        number++;
        state = State.NONE;
        if (!why.isEmpty()) DiscordDms.problem = why;
        if (call != null) sdk.call("Call_Drop", call);
        call = null;
        if (lobby != 0L) {
            long id = lobby;
            sdk.call("Client_EndCall", sdk.client, id, sdk.once((DiscordSdk.Plain) u -> leave(sdk, id)), null, null);
        }
        lobby = 0L;
        secret = "";
        if (shown) DiscordProfile.refresh();
    }

    private static void leave(DiscordSdk sdk, long id) {
        sdk.call("Client_LeaveLobby", sdk.client, id, sdk.once((DiscordSdk.Done) (r, u) -> {}), null, null);
    }

    static void tick() {
        long now = Util.getMillis();
        Minecraft mc = Minecraft.getInstance();
        if (caller != null) {
            if (now > ringUntil) forgetCaller();
            else if (now > nextChime) {
                nextChime = now + CHIME_MS;
                if (GuiStyle.sounds) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BELL.value(), 1.2f));
            }
        }
        if (!busy() || now < nextLook) return;
        nextLook = now + 500L;
        if (call != null) {
            DiscordSdk sdk = DiscordDms.sdk();
            boolean gone = sdk.number("Call_GetStatus", call) == DISCONNECTED;
            if (!gone) wasConnected = true;
            else if (wasConnected) {
                end("The call was cut off.");
                return;
            }
            DiscordSdk.Span people = new DiscordSdk.Span();
            sdk.call("Call_GetParticipants", call, people);
            people.read();
            int others = 0;
            for (int i = 0; i < people.size; i++) {
                long id = people.ptr.getLong(8L * i);
                if (id == DiscordDms.self.id) continue;
                others++;
                if (with.id == 0L) with = DiscordDms.person(id);
            }
            sdk.free(people);
            if (others > 0 && state != State.TALKING) {
                state = State.TALKING;
                since = now;
            } else if (others == 0 && state == State.TALKING) {
                end(with.name + " left the call.");
                return;
            }
        }
        if (state == State.STARTING && now - since > SETUP_MS) end("The call didn't connect.");
        else if (state == State.RINGING && now - since > RING_MS) end(with.name + " didn't answer.");
    }

    /** So nobody forgets that the microphone is on. */
    @SubscribeEvent
    public static void onHud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!busy() && caller == null || mc.options.renderDebug || ChatDms.active()) return;
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        String text = label() + (muted ? "  muted" : "");
        int w = font.width(text) + 20;
        Round.box(g, 4, 4, w, 15, 5, GuiStyle.theme.panel, GuiStyle.theme.line);
        Round.fill(g, 9, 9, 5, 5, 3, caller != null ? 0xFFF0B232 : muted ? GuiStyle.DANGER : 0xFF23A55A);
        g.drawString(font, text, 18, 8, GuiStyle.TEXT, false);
    }
}
