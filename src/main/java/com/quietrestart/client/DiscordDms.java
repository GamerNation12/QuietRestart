package com.quietrestart.client;

import com.mojang.logging.LogUtils;
import com.quietrestart.ChatPicture;
import com.quietrestart.QuietRestart;
import com.sun.jna.Pointer;
import net.minecraft.Util;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The player's own Discord DMs, straight between this game and Discord: the Minecraft server never sees them.
 * Messages are never written to a file or the log. The login is kept encrypted, see {@link DiscordLogin}.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class DiscordDms {
    /** The number of the mod's own Discord app, which isn't a secret. Empty: players enter one themselves. */
    static final String APP = "1587947401153478760";

    enum State { NO_FILE, LOGGED_OUT, LOGGING_IN, CONNECTED }

    /** {@code extra} says what else is in it that only Discord can show. The last two are only used for channels. */
    record Message(long id, boolean mine, String name, String text, long at, String extra, String avatar, ChatPicture picture) {
        Message(long id, boolean mine, String name, String text, long at) {
            this(id, mine, name, text, at, "", "", null);
        }
    }

    static final class Person {
        final long id;
        String name, avatar = "";
        /** The newest message, which also says how recent it is. */
        long last = 0L;
        int unread = 0;
        /** Discord's number for online, idle and so on. */
        int status = OFFLINE;
        /** What they're playing, or "". */
        String game = "";
        boolean asked = false;
        /** Why there are no older messages, or "". */
        String note = "";
        final List<Message> messages = new ArrayList<>();

        boolean isOnline() {
            return status == ONLINE || status == IDLE || status == BUSY || status == STREAMING;
        }

        Person(long id) {
            this.id = id;
            name = "Discord user " + Long.toUnsignedString(id).replaceFirst("^.*(?=.{4}$)", "");
        }
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    static final int ONLINE = 0, OFFLINE = 1, IDLE = 3, BUSY = 4, STREAMING = 6;
    private static final int FRIEND = 1, BEARER = 1, READY = 3, DISCONNECTED = 0, PNG = 2, HISTORY = 100, KEEP = 200;

    private static DiscordSdk sdk = null;
    static State state = State.NO_FILE;
    /** What went wrong, in words for the player. */
    static String problem = "";
    private static long me = 0L;
    /** The player, for their picture. */
    static Person self = new Person(0L);
    /** Goes up with every change to a message. */
    static int version = 0;
    private static long app = 0L;
    private static String refreshToken = "";
    /** Whether the saved login is being used, which needs nothing from the player. */
    static boolean resuming = false;
    private static boolean started = false;
    private static long nextLook = 0L;
    private static final Map<Long, Person> people = new HashMap<>();
    /** Newest conversation first, then friends by name. */
    static List<Person> sorted = List.of();

    private DiscordDms() {}

    static DiscordSdk sdk() {
        return sdk;
    }

    static Path folder() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-dms");
    }

    static String app() {
        return APP.isEmpty() ? GuiStyle.discordApp : APP;
    }

    static boolean isSupported() {
        return Util.getPlatform() == Util.OS.WINDOWS && System.getProperty("os.arch", "").equals("amd64");
    }

    /** Windows can only load a file from disk, so the one inside the mod gets copied out. */
    private static void unpack(Path file) throws IOException {
        if (Files.isRegularFile(file) && DiscordSdk.isGenuine(file)) return;
        try (InputStream in = DiscordDms.class.getResourceAsStream("/discord/" + DiscordSdk.FILE)) {
            if (in == null) return; // built from the public source, which doesn't have it
            Files.createDirectories(file.getParent());
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Gets Discord's file ready. */
    static void look() {
        if (sdk != null) return;
        problem = "";
        if (!isSupported()) return;
        Path file = folder().resolve(DiscordSdk.FILE);
        try {
            unpack(file);
            if (!Files.isRegularFile(file)) return;
            sdk = new DiscordSdk(file);
            sdk.call("Client_SetStatusChangedCallback", sdk.client, sdk.always((DiscordSdk.Status) DiscordDms::onStatus), null, null);
            sdk.call("Client_SetMessageDeletedCallback", sdk.client, sdk.always((DiscordSdk.Deleted) (id, channel, user) -> remove(id)), null, null);
            sdk.call("Client_SetMessageUpdatedCallback", sdk.client, sdk.always((DiscordSdk.Created) (id, user) -> onEdit(id)), null, null);
            sdk.call("Client_SetTokenExpirationCallback", sdk.client, sdk.always((DiscordSdk.Plain) user -> renew()), null, null);
            sdk.call("Client_SetMessageCreatedCallback", sdk.client, sdk.always((DiscordSdk.Created) (id, user) -> onMessage(id)), null, null);
            sdk.call("Client_SetUserUpdatedCallback", sdk.client, sdk.always((DiscordSdk.Created) (id, user) -> {
                if (people.containsKey(id)) about(person(id));
            }), null, null);
            DiscordVoice.listen(sdk);
            DiscordCall.listen(sdk);
            state = State.LOGGED_OUT;
        } catch (IOException | LinkageError e) {
            LOGGER.warn("[QuietRestart] Could not load {}: {}", DiscordSdk.FILE, e.toString());
            problem = "That file didn't load: " + e.getMessage();
        }
    }

    // ---- Logging in ----

    /** When the game starts, with the login from last time. */
    private static void start() {
        GuiStyle.ensureLoaded();
        if (app().isEmpty() || !DiscordLogin.exists()) return;
        look();
        if (state == State.LOGGED_OUT) resume(Long.parseUnsignedLong(app()));
    }

    private static boolean resume(long id) {
        refreshToken = DiscordLogin.read();
        if (refreshToken.isEmpty()) return false;
        app = id;
        state = State.LOGGING_IN;
        resuming = true;
        problem = "";
        sdk.call("Client_SetApplicationId", sdk.client, app);
        renew();
        return true;
    }

    /** A login lasts a week, and this makes it last longer. */
    private static void renew() {
        if (refreshToken.isEmpty()) return;
        sdk.call("Client_RefreshToken", sdk.client, app, sdk.text(refreshToken), sdk.once((DiscordSdk.Token) DiscordDms::onToken), null, null);
    }

    private static void onToken(Pointer r, DiscordSdk.Span.ByValue access, DiscordSdk.Span.ByValue refresh, int type, int seconds,
                                DiscordSdk.Span.ByValue scopes, Pointer user) {
        if (state == State.LOGGED_OUT) return;
        if (state == State.CONNECTED ? !sdk.worked(r) : failed(r)) return;
        refreshToken = refresh.text();
        DiscordLogin.save(refreshToken);
        sdk.call("Client_UpdateToken", sdk.client, BEARER, sdk.text(access.text()), sdk.once((DiscordSdk.Done) (r2, u2) -> {
            if (state == State.LOGGING_IN && !failed(r2)) sdk.call("Client_Connect", sdk.client);
        }), null, null);
    }

    static void logIn(long id) {
        if (state != State.LOGGED_OUT) return;
        if (!resuming && DiscordLogin.exists() && resume(id)) return; // after losing the connection
        resuming = false;
        app = id;
        state = State.LOGGING_IN;
        problem = "";
        sdk.call("Client_SetApplicationId", sdk.client, app);
        Pointer verifier = sdk.handle(), challenge = sdk.handle(), args = sdk.handle();
        sdk.call("Client_CreateAuthorizationCodeVerifier", sdk.client, verifier);
        sdk.call("AuthorizationCodeVerifier_Challenge", verifier, challenge);
        String secret = sdk.read("AuthorizationCodeVerifier_Verifier", verifier);
        sdk.call("AuthorizationArgs_Init", args);
        sdk.call("AuthorizationArgs_SetClientId", args, app);
        sdk.call("AuthorizationArgs_SetScopes", args, sdk.text(sdk.read("Client_GetDefaultCommunicationScopes")));
        sdk.call("AuthorizationArgs_SetCodeChallenge", args, challenge);
        sdk.call("Client_Authorize", sdk.client, args, sdk.once((DiscordSdk.Authorized) (r, code, redirect, u) -> {
            if (state != State.LOGGING_IN || failed(r)) return;
            sdk.call("Client_GetToken", sdk.client, app, sdk.text(code.text()), sdk.text(secret), sdk.text(redirect.text()),
                    sdk.once((DiscordSdk.Token) DiscordDms::onToken), null, null);
        }), null, null);
    }

    private static boolean failed(Pointer result) {
        if (sdk.worked(result)) return false;
        state = State.LOGGED_OUT;
        problem = resuming ? "Your saved login didn't work, so log in again. Discord said: " + sdk.problem(result) : "Discord said: " + sdk.problem(result);
        return true;
    }

    /** Also gives up on a login that was never finished in the browser. */
    static void logOut() {
        if (sdk == null) return;
        DiscordCall.end("");
        if (state == State.LOGGING_IN) sdk.call("Client_AbortAuthorize", sdk.client);
        if (!refreshToken.isEmpty()) sdk.call("Client_RevokeToken", sdk.client, app, sdk.text(refreshToken), sdk.once((DiscordSdk.Done) (r, u) -> {}), null, null);
        refreshToken = "";
        DiscordLogin.forget();
        sdk.call("Client_Disconnect", sdk.client);
        state = State.LOGGED_OUT;
        resuming = false;
        problem = "";
        people.clear();
        DiscordVoice.reset();
        sorted = List.of();
    }

    /** Goes offline but keeps the login, for when the player wants their DMs back. */
    private static void pause() {
        started = false;
        if (sdk == null || state == State.NO_FILE) return;
        DiscordCall.end("");
        if (state == State.LOGGING_IN) sdk.call("Client_AbortAuthorize", sdk.client);
        if (state == State.CONNECTED) sdk.call("Client_ClearRichPresence", sdk.client);
        state = State.LOGGED_OUT;
        sdk.call("Client_Disconnect", sdk.client);
        resuming = false;
        problem = "";
        people.clear();
        DiscordVoice.reset();
        sorted = List.of();
    }

    private static void onStatus(int status, int error, int detail, Pointer user) {
        if (status == READY && state != State.LOGGED_OUT) {
            state = State.CONNECTED;
            problem = "";
            resuming = false;
            DiscordProfile.refresh();
            load();
        } else if (status == DISCONNECTED && state != State.LOGGED_OUT) {
            DiscordCall.end("");
            state = State.LOGGED_OUT;
            problem = error == 0 ? "" : "Discord closed the connection (error " + error + ", " + detail + ").";
        }
    }

    // ---- People and messages ----

    private static void load() {
        Pointer user = sdk.handle();
        if (sdk.test("Client_GetCurrentUserV2", sdk.client, user)) {
            self = new Person(me = sdk.id("UserHandle_Id", user));
            self.name = sdk.read("UserHandle_DisplayName", user);
            self.avatar = sdk.read("UserHandle_AvatarUrl", user, PNG, PNG);
            sdk.call("UserHandle_Drop", user);
        }
        DiscordSdk.Span all = new DiscordSdk.Span();
        sdk.call("Client_GetRelationships", sdk.client, all);
        all.read();
        for (int i = 0; i < all.size; i++) {
            Pointer one = all.at(i);
            if (sdk.number("RelationshipHandle_DiscordRelationshipType", one) == FRIEND) about(person(sdk.id("RelationshipHandle_Id", one)));
            sdk.call("RelationshipHandle_Drop", one);
        }
        sdk.free(all);
        sort();
        sdk.call("Client_GetUserMessageSummaries", sdk.client, sdk.once((DiscordSdk.Many) (r, items, u) -> {
            if (!sdk.worked(r)) problem = "Your conversations didn't load: " + sdk.problem(r);
            for (int i = 0; i < items.size; i++) {
                Person p = person(sdk.id("UserMessageSummary_UserId", items.at(i)));
                p.last = Math.max(p.last, sdk.id("UserMessageSummary_LastMessageId", items.at(i)));
                about(p);
                sdk.call("UserMessageSummary_Drop", items.at(i));
            }
            sdk.free(items);
            sort();
        }), null, null);
    }

    static Person person(long id) {
        return people.computeIfAbsent(id, Person::new);
    }

    private static void about(Person p) {
        Pointer user = sdk.handle();
        if (!sdk.test("Client_GetUser", sdk.client, p.id, user)) return;
        p.name = sdk.read("UserHandle_DisplayName", user);
        p.avatar = sdk.read("UserHandle_AvatarUrl", user, PNG, PNG);
        p.status = sdk.number("UserHandle_Status", user);
        Pointer activity = sdk.handle();
        p.game = "";
        if (sdk.test("UserHandle_GameActivity", user, activity)) {
            p.game = sdk.read("Activity_Name", activity);
            sdk.call("Activity_Drop", activity);
        }
        sdk.call("UserHandle_Drop", user);
    }

    /** In case Discord didn't say that someone came online. */
    private static void lookAround() {
        if (state != State.CONNECTED || !ChatDms.active() || Util.getMillis() < nextLook) return;
        nextLook = Util.getMillis() + 10_000L;
        people.values().forEach(DiscordDms::about);
    }

    static void sort() {
        List<Person> all = new ArrayList<>(people.values());
        all.removeIf(p -> p.id == me);
        all.sort(Comparator.<Person>comparingLong(p -> -p.last).thenComparing(p -> p.name, String.CASE_INSENSITIVE_ORDER));
        sorted = all;
    }

    static int unread() {
        return sorted.stream().filter(p -> !HiddenFriends.has(p.id)).mapToInt(p -> p.unread).sum();
    }

    private static Message message(Pointer m) {
        long from = sdk.id("MessageHandle_AuthorId", m);
        String text = sdk.read("MessageHandle_Content", m).strip(), extra = extra(m, text);
        return new Message(sdk.id("MessageHandle_Id", m), from == me, from == me ? self.name : person(from).name,
                text, sdk.id("MessageHandle_SentTimestamp", m), text.isEmpty() && extra.isEmpty() ? "Something to see on Discord" : extra, "", null);
    }

    /** Discord only says that there is a photo, and never gives it to a game. */
    private static String extra(Pointer m, String text) {
        Pointer more = sdk.handle();
        if (!sdk.test("MessageHandle_AdditionalContent", m, more)) return "";
        int count = sdk.number("AdditionalContent_Count", more) & 0xFF;
        String what = switch (sdk.number("AdditionalContent_Type", more)) {
            case 1 -> count > 1 ? count + " photos or files" : "Photo or file";
            case 2 -> "Poll";
            case 3 -> "Voice message";
            case 4 -> "Thread";
            case 5 -> text.contains("http") ? "" : "Preview"; // the link is right there
            case 6 -> "Sticker";
            default -> "Something to see on Discord";
        };
        sdk.call("AdditionalContent_Drop", more);
        return what;
    }

    /** Discord only gives the last three days. */
    static void history(Person p) {
        if (p.asked || state != State.CONNECTED || sdk == null) return;
        p.asked = true;
        sdk.call("Client_GetUserMessagesWithLimit", sdk.client, p.id, HISTORY, sdk.once((DiscordSdk.Many) (r, items, u) -> {
            if (sdk.worked(r)) {
                for (int i = 0; i < items.size; i++) {
                    add(p, message(items.at(i)));
                    sdk.call("MessageHandle_Drop", items.at(i));
                }
                p.note = p.messages.isEmpty() ? "No messages in the last 3 days." : "";
            } else if (p.messages.isEmpty()) p.note = "Discord has no earlier messages for this app.";
            sdk.free(items);
        }), null, null);
    }

    private static void add(Person p, Message m) {
        if (p.messages.stream().anyMatch(o -> o.id == m.id)) return;
        version++;
        p.messages.add(m);
        p.messages.sort(Comparator.comparingLong(Message::id));
        if (p.messages.size() > KEEP) p.messages.remove(0);
    }

    private static void onMessage(long id) {
        Pointer m = sdk.handle();
        if (!sdk.test("Client_GetMessageHandle", sdk.client, id, m)) return;
        long from = sdk.id("MessageHandle_AuthorId", m), to = sdk.id("MessageHandle_RecipientId", m), other = from == me ? to : from;
        if (other != 0L && !sdk.test("MessageHandle_Lobby", m, sdk.handle())) {
            Person p = person(other);
            about(p);
            receive(p, message(m));
        }
        sdk.call("MessageHandle_Drop", m);
    }

    private static void onEdit(long id) {
        Pointer m = sdk.handle();
        if (!sdk.test("Client_GetMessageHandle", sdk.client, id, m)) return;
        Message now = message(m);
        sdk.call("MessageHandle_Drop", m);
        people.values().forEach(p -> p.messages.replaceAll(old -> old.id == id ? now : old));
        version++;
    }

    static void remove(long id) {
        people.values().forEach(p -> p.messages.removeIf(m -> m.id == id));
        version++;
    }

    /** Takes one of the player's own messages away for both people. */
    static void delete(Person p, Message m) {
        if (state != State.CONNECTED || sdk == null || !m.mine) return;
        problem = "";
        sdk.call("Client_DeleteUserMessage", sdk.client, p.id, m.id, sdk.once((DiscordSdk.Done) (r, u) -> {
            if (sdk.worked(r)) remove(m.id);
            else problem = "Not deleted: " + sdk.problem(r);
        }), null, null);
    }

    static void edit(Person p, Message m, String text) {
        if (state != State.CONNECTED || sdk == null || !m.mine) return;
        problem = "";
        sdk.call("Client_EditUserMessage", sdk.client, p.id, m.id, sdk.text(text), sdk.once((DiscordSdk.Done) (r, u) -> {
            if (!sdk.worked(r)) {
                problem = "Not changed: " + sdk.problem(r);
                return;
            }
            p.messages.replaceAll(old -> old.id == m.id ? new Message(m.id, true, m.name, text, m.at, m.extra, m.avatar, m.picture) : old);
            version++;
        }), null, null);
    }

    /** Shows a message in the Discord app, which is the only place that can react to it. */
    static void openInDiscord(Message m) {
        if (state != State.CONNECTED || sdk == null) return;
        problem = "";
        if (!sdk.test("Client_CanOpenMessageInDiscord", sdk.client, m.id)) {
            problem = "Discord can't open that message.";
            return;
        }
        sdk.call("Client_OpenMessageInDiscord", sdk.client, m.id, sdk.once((DiscordSdk.Plain) u -> {}), null, null, sdk.once((DiscordSdk.Done) (r, u) -> {
            if (!sdk.worked(r)) problem = "Discord didn't open it: " + sdk.problem(r);
        }), null, null);
    }

    static void receive(Person p, Message m) {
        add(p, m);
        p.last = Math.max(p.last, m.id);
        p.note = "";
        sort();
        if (!m.mine) ChatDms.onMessage(p, m);
    }

    /** Always because the player pressed Enter, never by itself. */
    static void send(Person p, String text) {
        if (state != State.CONNECTED || sdk == null) return;
        problem = "";
        sdk.call("Client_SendUserMessage", sdk.client, p.id, sdk.text(text), sdk.once((DiscordSdk.Sent) (r, id, u) -> {
            if (!sdk.worked(r)) ChatDms.onFailed(p, text, sdk.problem(r));
        }), null, null);
    }

    /** Discord stays quiet about messages that are on screen here. */
    static void showing(boolean shown) {
        if (sdk != null && state == State.CONNECTED) sdk.call("Client_SetShowingChat", sdk.client, shown ? 1 : 0);
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        GuiStyle.ensureLoaded();
        if (!GuiStyle.discordDms) {
            if (started) pause();
            if (sdk != null) sdk.call("RunCallbacks");
            return;
        }
        if (!started) {
            started = true;
            start();
        }
        if (sdk == null) return;
        sdk.call("RunCallbacks");
        lookAround();
        DiscordCall.tick();
    }
}
