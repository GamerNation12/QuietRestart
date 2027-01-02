package com.quietrestart.client;

import com.quietrestart.Emojis;
import com.quietrestart.QuietRestart;
import com.quietrestart.client.DiscordDms.Message;
import com.quietrestart.client.DiscordDms.Person;
import com.quietrestart.client.DiscordDms.State;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientChatEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * The "DMs" tab of the chat. While it is open, nothing that is typed can reach the server: Enter is taken before
 * the game sees it, and a message that gets past that is stopped and sent as a DM.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class ChatDms {
    private static final int TAB_H = 13, MAX_W = 420, MAX_H = 260, PEOPLE = 138, ROW = 22, TOOLS = 36, HEAD = 22, FOOT = 24, LINE = 10, FACE = 18, INDENT = 24, BUTTON = 13, QUOTE = 80, BAR = 22, EXTRA = 14, CALL = 42, DAY = 14;
    private static final int GREEN = 0xFF23A55A, RED = 0xFFDA373C, WHITE = 0xFFFFFFFF;
    /** For people without a picture, so they are easy to tell apart. */
    private static final int[] COLORS = {0xFF5865F2, 0xFF3BA55C, 0xFFEB459E, 0xFFE67E22, 0xFF1ABC9C, 0xFF9B59B6, 0xFFED4245};
    private static final String[] PHONE = {".XX.....", "XXX.....", "XX......", "XX......", ".XX..XX.", "..XXXXXX", "...XXXX."};
    private static final int ENTER = 257, ENTER_PAD = 335, ESCAPE = 256, LEFT = 0;
    private static final long SERVER = 0L, TOGETHER_MS = 300_000L;
    private static final String PORTAL = "https://discord.com/developers/applications";

    /**
     * Discord's file has no answers for DMs, so they are messages that start with a quote. Here they look like the real
     * thing, and on Discord like a quoted message. It has no reactions either, so those open Discord itself.
     */
    private record Parsed(String quote, String body) {}

    /** A message with all its lines. {@code first} says whether the picture and name are above it. */
    private record Block(Message message, Parsed parsed, boolean first, String time, String quote, List<FormattedCharSequence> text, DmPictures.Found picture, int height, String day) {}

    private static ChatScreen screen = null;
    private static EditBox input = null;
    private static boolean open = false;
    /** Set right before the chat opens from a message, so it starts on that person. */
    private static boolean startHere = false;
    private static long chosen = 0L;
    private static int peopleScroll = 0, scroll = 0;
    /** What is on screen glides after the real values. */
    private static float peopleAt = 0f, scrollAt = 0f, tabAt = 0f, markAt = -1f, openAt = 0f;
    private static long lastFrame = 0L;
    private static List<Block> blocks = List.of();
    private static String blocksFor = "";
    private static Message answering = null, deleting = null, editing = null;
    /** What was being written when the editing began. */
    private static String before = "";
    /** Where the tabs' highlight is, and how far they have moved out of the way. */
    private static float tabsAt = 0f, awayAt = 0f;
    /** The message under the mouse, and where its buttons are. */
    private static Block hovered = null;
    private static int buttonsX, buttonsY;
    /** The search box, and whether typing goes there. */
    private static EditBox find = null;
    private static boolean finding = false, onlineOnly = false, voice = false, rooms = false, hiddenOnes = false;
    /** Where the picture and the note of the message under the mouse are: x, y, width, height. */
    private static int[] pictureAt = null, extraAt = null;
    /** What was being written to each person, and to the server. */
    private static final Map<Long, String> drafts = new HashMap<>();

    private static final FlatButton main = new FlatButton(0, 0, 130, 18, "", FlatButton.Style.PRIMARY, b -> mainButton());
    private static final FlatButton second = new FlatButton(0, 0, 130, 16, "", FlatButton.Style.PLAIN, b -> secondButton());

    private ChatDms() {}

    /** Whether the chat is on the DMs tab. */
    static boolean active() {
        return open && screen != null && Minecraft.getInstance().screen == screen;
    }

    private static Person person() {
        return DiscordDms.sorted.stream().filter(p -> p.id == chosen).findFirst().orElse(null);
    }

    /** Who or where the next message goes. */
    private static Person target() {
        return rooms ? ServerRooms.room() : person();
    }

    /** The Servers page needs no Discord login. */
    private static boolean ready() {
        return rooms || DiscordDms.state == State.CONNECTED;
    }

    // ---- Where things are ----

    private static Font font() {
        return Minecraft.getInstance().font;
    }

    /** The game lists its suggestions where the tabs are. */
    private static boolean typingCommand() {
        return !open && input.getValue().startsWith("/");
    }

    private static int tabY() {
        return screen.height - 29;
    }

    private static String dmsLabel() {
        int n = DiscordDms.unread();
        return n == 0 ? "DMs" : "DMs " + Math.min(99, n);
    }

    private static int serverW() {
        return font().width("Server") + 10;
    }

    /** Where the tabs end; what you're replying to goes after them. */
    static int tabsRight() {
        return 2 + serverW() + 1 + font().width(dmsLabel()) + 10 + 2;
    }

    private static int w() {
        return Math.min(MAX_W, screen.width - 4);
    }

    private static int h() {
        return Math.min(MAX_H, tabY() - 4);
    }

    private static int top() {
        return tabY() - 1 - h();
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static boolean onPanel(double mx, double my) {
        return active() && inside(mx, my, 2, top(), w(), h());
    }

    // ---- Switching ----

    private static long draftKey() {
        if (!open) return SERVER;
        long id = rooms ? ServerRooms.chosen : chosen;
        return id == 0L ? rooms ? -2L : -1L : id;
    }

    /** What is half written stays where it was being written. */
    private static void go(boolean dms, long id) {
        stopEditing();
        ChatActions.stopEditing();
        drafts.put(draftKey(), input.getValue());
        open = dms;
        chosen = id;
        scroll = 0;
        scrollAt = 0f;
        answering = deleting = null;
        input.setValue(drafts.getOrDefault(draftKey(), ""));
        if (open) DiscordDms.look();
        seen();
        DiscordDms.showing(open);
    }

    private static void seen() {
        Person p = active() && !voice && !rooms ? person() : null;
        if (p == null) return;
        p.unread = 0;
        DiscordDms.history(p);
    }

    /** From a message in the chat. */
    private static final String OPEN = "/qr dms ";

    /** The game sends a clicked command to the server, which doesn't know this one. */
    private static boolean opens(double mouseX, double mouseY) {
        var style = Minecraft.getInstance().gui.getChat().getClickedComponentStyleAt(mouseX, mouseY);
        ClickEvent click = style == null ? null : style.getClickEvent();
        if (click == null || click.getAction() != ClickEvent.Action.RUN_COMMAND || !click.getValue().matches(OPEN + "\\d{1,19}")) return false;
        if (GuiStyle.discordDms) openWith(Long.parseUnsignedLong(click.getValue().substring(OPEN.length())));
        else Minecraft.getInstance().setScreen(new FeaturesScreen(null));
        return true;
    }

    static void openWith(long id) {
        startHere = true;
        chosen = id;
        Minecraft.getInstance().setScreen(new ChatScreen(""));
    }

    // ---- Coming in and going out ----

    static void onMessage(Person p, Message m) {
        if (HiddenFriends.has(p.id) || active() && !voice && !rooms && chosen == p.id) return;
        p.unread++;
        Minecraft mc = Minecraft.getInstance();
        if (GuiStyle.sounds) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.3f));
        if (mc.level == null || active()) return;
        Component hint = Component.literal("A Discord DM. Only you can see it.\nClick to answer");
        Component line = Component.literal("DM ").withStyle(s -> s.withColor(0x8C96FF).withBold(true))
                .append(Component.literal(p.name).withStyle(s -> s.withColor(ChatFormatting.WHITE).withBold(false)))
                .append(Component.literal(" \u00bb " + Emojis.asNames(said(m)).replace('\n', ' ')).withStyle(s -> s.withColor(0xC9CDD6).withBold(false)))
                .withStyle(s -> s.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hint))
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, OPEN + p.id)));
        quietly(line);
    }

    /** Someone calls. */
    static void onCall(Person p) {
        if (Minecraft.getInstance().level == null || active()) return;
        quietly(Component.literal("Call ").withStyle(s -> s.withColor(0x57F287).withBold(true))
                .append(Component.literal(p.name + " is calling you on Discord. Click to answer").withStyle(s -> s.withColor(ChatFormatting.WHITE).withBold(false)))
                .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, OPEN + p.id))));
    }

    private static void quietly(Component line) {
        Minecraft mc = Minecraft.getInstance();
        // The game writes new chat lines to its log, and logs get shared. So the words only come in afterwards.
        Component first = Component.literal("A Discord DM arrived");
        mc.gui.getChat().addMessage(first);
        ChatPainter.replace(old -> old == first ? line : old);
    }

    static void onFailed(Person p, String text, String why) {
        DiscordDms.problem = "Not sent: " + why;
        int quoteEnd = text.startsWith("> ") ? text.indexOf('\n') : -1;
        if (quoteEnd > 0) {
            String quote = text.substring(2, quoteEnd);
            text = text.substring(quoteEnd + 1);
            if (active() && !rooms && chosen == p.id && input.getValue().isEmpty()) {
                for (Message m : p.messages) if (quoteOf(m).equals(quote)) answering = m;
            }
        }
        if (active() && !rooms && chosen == p.id && input.getValue().isEmpty()) input.setValue(text);
        else drafts.putIfAbsent(p.id, text);
    }

    // ---- Changing a message ----

    private enum Act { REPLY, REACT, EDIT, DELETE }

    private static List<Act> acts(Message m) {
        if (rooms) return !m.mine() || !ServerRooms.canEdit ? List.of() : m.picture() == null ? List.of(Act.EDIT, Act.DELETE) : List.of(Act.DELETE);
        return m.mine() ? List.of(Act.values()) : List.of(Act.REPLY, Act.REACT);
    }

    private static void edit(Message m) {
        String text = parse(m).body;
        if (text.contains("\n")) { // the text box has one line, and the others would be lost
            String why = "Messages with more than one line can only be changed in Discord.";
            if (rooms) ServerRooms.problem = why;
            else DiscordDms.problem = why;
            return;
        }
        if (editing == null) before = input.getValue();
        answering = null;
        editing = m;
        input.setMaxLength(rooms ? 1000 : 1900);
        input.setValue(ChatActions.editable(text));
    }

    /** Back to what was being written. */
    private static void stopEditing() {
        if (editing == null) return;
        editing = null;
        input.setMaxLength(256);
        input.setValue(before);
    }

    private static void sendEdit(String text) {
        Message m = editing;
        Person p = target();
        stopEditing();
        if (p == null || text.isEmpty() || p.messages.stream().noneMatch(now -> now.id() == m.id())) return;
        String full = Emojis.finish(text), old = m.text();
        if (full.equals(parse(m).body)) return;
        if (rooms) ServerRooms.change(m, full);
        else DiscordDms.edit(p, m, (parse(m).quote.isEmpty() ? "" : old.substring(0, old.indexOf('\n') + 1)) + full);
    }

    /** A GIF from the picker, or what was typed. */
    static void send(String text) {
        text = text.strip();
        stopEditing(); // a GIF was picked instead
        Person p = person();
        if (text.isEmpty()) return;
        if (rooms) {
            if (ServerRooms.room() == null) return;
            ServerRooms.send(Emojis.finish(text));
            scroll = 0;
            input.setValue("");
            return;
        }
        if (DiscordDms.state == State.LOGGED_OUT && DiscordDms.app().isEmpty()) {
            if (text.matches("\\d{15,20}")) {
                GuiStyle.setDiscordApp(text);
                DiscordDms.problem = "";
                input.setValue("");
            } else DiscordDms.problem = "That isn't an Application ID. It's a long number.";
            return;
        }
        if (DiscordDms.state != State.CONNECTED || voice) return;
        if (p == null) DiscordDms.problem = "Click someone on the left first.";
        else {
            DiscordDms.send(p, (answering == null ? "" : "> " + quoteOf(answering) + "\n") + Emojis.finish(text));
            answering = null;
            scroll = 0;
            input.setValue("");
        }
    }

    // ---- Before someone is logged in ----

    private static void mainButton() {
        switch (DiscordDms.state) {
            case NO_FILE -> {
                try {
                    Files.createDirectories(DiscordDms.folder());
                    Util.getPlatform().openFile(DiscordDms.folder().toFile());
                } catch (IOException e) {
                    DiscordDms.problem = "That folder couldn't be made.";
                }
            }
            case LOGGED_OUT -> {
                if (DiscordDms.app().isEmpty()) Util.getPlatform().openUri(PORTAL);
                else DiscordDms.logIn(Long.parseUnsignedLong(DiscordDms.app()));
            }
            case LOGGING_IN -> DiscordDms.logOut();
            case CONNECTED -> {}
        }
    }

    private static void secondButton() {
        if (DiscordDms.state == State.NO_FILE) DiscordDms.look();
        else {
            DiscordLogin.forget();
            GuiStyle.setDiscordApp("");
        }
    }

    private static void drawSetup(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean noApp = DiscordDms.app().isEmpty();
        String title, text, button, other = "";
        switch (DiscordDms.state) {
            case NO_FILE -> {
                title = DiscordDms.isSupported() ? "One file is missing" : "Your Discord DMs, in Minecraft";
                text = !DiscordDms.isSupported() ? "Discord's part of this only runs on Windows for now." : "Put " + DiscordSdk.FILE + " in this folder, then look again. It's Discord's own file for DMs in games.";
                button = "Open the folder";
                other = "Look again";
            }
            case LOGGING_IN -> {
                title = DiscordDms.resuming ? "Logging you in..." : "Waiting for Discord";
                text = DiscordDms.resuming ? "With your login from last time." : "Allow it in Discord or in your browser, then come back here.";
                button = "Cancel";
            }
            default -> {
                title = noApp ? "Which Discord app?" : "Your Discord DMs, in Minecraft";
                text = noApp ? "Paste your Application ID in the chat box below and press Enter. It's on your app's General Information page."
                        : "Messages come from your own account. The server can't see them, and you stay logged in until you press Log out.";
                button = noApp ? "Open Discord's page" : "Log in with Discord";
                other = noApp || !DiscordDms.APP.isEmpty() ? "" : "Use another app";
            }
        }
        int mid = 2 + w() / 2, y = top() + Math.max(48, h() / 2 - 50);
        GuiStyle.logo(g, mid - 10, y - 26, 20);
        g.drawCenteredString(font(), title, mid, y, GuiStyle.TEXT);
        y += 15;
        for (FormattedCharSequence line : font().split(Component.literal(text), w() - 40)) {
            g.drawString(font(), line, mid - font().width(line) / 2, y, GuiStyle.SUBTEXT, false);
            y += LINE;
        }
        for (FormattedCharSequence line : font().split(Component.literal(DiscordDms.problem), w() - 40)) {
            g.drawString(font(), line, mid - font().width(line) / 2, y + 3, GuiStyle.DANGER, false);
            y += LINE;
        }
        main.set(button, DiscordDms.state == State.LOGGING_IN ? FlatButton.Style.PLAIN : FlatButton.Style.PRIMARY, true);
        main.setPosition(mid - 65, y + 9);
        main.render(g, mouseX, mouseY, partialTick);
        second.visible = !other.isEmpty();
        second.set(other, FlatButton.Style.PLAIN, true);
        second.setPosition(mid - 65, y + 31);
        second.render(g, mouseX, mouseY, partialTick);
    }

    // ---- Drawing ----

    private static int side() {
        return GuiStyle.mix(GuiStyle.theme.panel, 0xFF000000, 0.35f);
    }

    private static int chat() {
        return GuiStyle.mix(GuiStyle.theme.panel, GuiStyle.theme.button, 0.25f);
    }

    private static float glide(float now, float to, float seconds) {
        float next = now + (to - now) * (1f - (float) Math.exp(-seconds * 16f));
        return Math.abs(to - next) < 0.4f / 16f ? to : next;
    }

    /** One switch for both, which slides off the screen while a command is being typed. */
    private static void drawTabs(GuiGraphics g, int mouseX, int mouseY, float seconds) {
        awayAt = glide(awayAt, typingCommand() ? 1f : 0f, seconds);
        tabsAt = glide(tabsAt, open ? 1f : 0f, seconds);
        if (awayAt > 0.98f) return;
        Theme t = GuiStyle.theme;
        int serverW = serverW(), dmsW = font().width(dmsLabel()) + 10, y = tabY(), dmsX = 3 + serverW, unread = DiscordDms.unread();
        g.pose().pushPose();
        g.pose().translate(-awayAt * (tabsRight() + 4), 0f, 0f);
        Round.box(g, 2, y, serverW + dmsW + 1, TAB_H, 5, t.panel, t.line);
        boolean onServer = inside(mouseX, mouseY, 2, y, serverW, TAB_H), onDms = inside(mouseX, mouseY, dmsX, y, dmsW, TAB_H);
        if (open ? onServer : onDms) Round.fill(g, open ? 3 : dmsX, y + 1, (open ? serverW : dmsW) - 1, TAB_H - 2, 4, t.button);
        Round.fill(g, Math.round(Mth.lerp(tabsAt, 3, dmsX)), y + 1, Math.round(Mth.lerp(tabsAt, serverW - 1, dmsW - 1)), TAB_H - 2, 4, t.accent);
        g.drawString(font(), "Server", 7, y + 3, tabsAt < 0.5f ? t.onAccent : GuiStyle.SUBTEXT, false);
        g.drawString(font(), "DMs", dmsX + 5, y + 3, tabsAt >= 0.5f ? t.onAccent : GuiStyle.SUBTEXT, false);
        if (unread > 0) {
            String n = Integer.toString(Math.min(99, unread));
            int x = dmsX + 5 + font().width("DMs ");
            Round.fill(g, x - 2, y + 2, font().width(n) + 3, TAB_H - 4, 3, RED);
            g.drawString(font(), n, x, y + 3, WHITE, false);
        }
        g.pose().popPose();
    }

    private static void scrollBar(GuiGraphics g, int x, int y, int room, int total, float from) {
        if (total <= room) return;
        int h = Math.max(12, room * room / total), at = Math.round((room - h) * Mth.clamp(from / (total - room), 0f, 1f));
        Round.fill(g, x, y + at, 2, h, 1, GuiStyle.mix(chat(), WHITE, 0.25f));
    }

    private static void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 285f);
        long now = Util.getMillis();
        float seconds = Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        drawTabs(g, mouseX, mouseY, seconds);
        openAt = open ? glide(openAt, 1f, seconds) : 0f;
        if (open) {
            ServerRooms.prepare();
            DiscordVoice.prepare();
            Theme t = GuiStyle.theme;
            peopleAt = glide(peopleAt, peopleScroll, seconds);
            scrollAt = glide(scrollAt, scroll, seconds);
            tabAt = glide(tabAt, page(), seconds);
            g.pose().pushPose();
            g.pose().translate(0f, (1f - openAt) * 10f, 0f);
            Round.box(g, 2, top(), w(), h(), 5, ready() ? side() : t.panel, t.line);
            if (ready()) {
                Round.fill(g, 3 + PEOPLE, top() + 1, w() - PEOPLE - 2, h() - 2, 4, chat());
                g.fill(3 + PEOPLE, top() + 1, 8 + PEOPLE, top() + h() - 1, chat()); // straight where the list ends
                hovered = null;
                if (voice) drawVoice(g, mouseX, mouseY);
                else {
                    if (rooms) drawRooms(g, mouseX, mouseY);
                    else drawPeople(g, mouseX, mouseY);
                    drawMessages(g, mouseX, mouseY);
                }
                if (DiscordDms.state == State.CONNECTED) drawFoot(g, mouseX, mouseY);
            } else drawSetup(g, mouseX, mouseY, partialTick);
            drawTools(g, mouseX, mouseY, partialTick);
            g.pose().popPose();
            if (answering != null || editing != null) drawAnswering(g, mouseX, mouseY);
            if (input.getValue().isEmpty()) g.drawString(font(), hint(), 9, screen.height - 12, GuiStyle.DISABLED_TEXT, false);
        }
        g.pose().popPose();
    }

    private static String hint() {
        Person p = person(), room = ServerRooms.room();
        if (rooms) return room == null ? "" : "Message " + room.name + " in " + room.game;
        if (DiscordDms.state == State.LOGGED_OUT && DiscordDms.app().isEmpty()) return "Application ID";
        return DiscordDms.state != State.CONNECTED || voice ? "" : p == null ? "Choose someone first" : "Message " + p.name + " on Discord";
    }

    private static int listTop() {
        return top() + 1 + (voice || rooms ? TOOLS / 2 : TOOLS);
    }

    private static int peopleRoom() {
        return top() + h() - FOOT - 1 - listTop();
    }

    /** Everyone who fits the search and the filter. */
    private static List<Person> shown() {
        String text = find == null ? "" : find.getValue().strip().toLowerCase(Locale.ROOT);
        return DiscordDms.sorted.stream().filter(p -> HiddenFriends.has(p.id) == hiddenOnes && (!onlineOnly || p.isOnline()) && p.name.toLowerCase(Locale.ROOT).contains(text)).toList();
    }

    private static int statusColor(Person p) {
        return switch (p.status) {
            case DiscordDms.ONLINE -> 0xFF23A55A;
            case DiscordDms.IDLE -> 0xFFF0B232;
            case DiscordDms.BUSY -> 0xFFF23F43;
            case DiscordDms.STREAMING -> 0xFF593695;
            default -> 0xFF80848E;
        };
    }

    private static String statusText(Person p) {
        if (p.isOnline() && !p.game.isEmpty()) return "Playing " + p.game;
        return switch (p.status) {
            case DiscordDms.ONLINE -> "Online";
            case DiscordDms.IDLE -> "Idle";
            case DiscordDms.BUSY -> "Do not disturb";
            case DiscordDms.STREAMING -> "Streaming";
            default -> "Offline";
        };
    }

    private static void dot(GuiGraphics g, int x, int y, int color, int around) {
        Round.fill(g, x - 1, y - 1, 7, 7, 4, around);
        Round.fill(g, x, y, 5, 5, 3, color);
    }

    private static void button(GuiGraphics g, int x, int y, int w, int h, String label, int color, int text) {
        Round.fill(g, x, y, w, h, 4, color);
        g.drawString(font(), label, x + (w - font().width(label)) / 2, y + (h - 7) / 2, text, false);
    }

    private static void small(GuiGraphics g, String text, int x, int y, int room, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(0.75f, 0.75f, 1f);
        g.drawString(font(), GuiStyle.ellipsize(font(), text, (int) (room / 0.75f)), 0, 0, color, false);
        g.pose().popPose();
    }

    private static int page() {
        return voice ? 1 : rooms ? 2 : 0;
    }

    private static void switchTo(int page) {
        stopEditing();
        drafts.put(draftKey(), input.getValue()); // so half a DM never ends up in a channel
        voice = page == 1;
        rooms = page == 2;
        peopleScroll = scroll = 0;
        peopleAt = scrollAt = 0f;
        markAt = -1f;
        finding = hiddenOnes = false;
        answering = deleting = null;
        input.setValue(drafts.getOrDefault(draftKey(), ""));
    }

    private static final String[] PAGES = {"Friends", "Voice", "Servers"};

    /** Where a page's tab starts. They share the width by how long their names are. */
    private static int tabX(int page) {
        int x = 6, spare = PEOPLE - 6;
        for (String s : PAGES) spare -= font().width(s);
        if (page >= PAGES.length) return PEOPLE;
        for (int i = 0; i < page; i++) x += font().width(PAGES[i]) + spare / PAGES.length;
        return x;
    }

    /** The pages, the search and the filter. */
    private static void drawTools(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Theme t = GuiStyle.theme;
        int y = top() + 4;
        Round.fill(g, 6, y, PEOPLE - 6, 13, 4, ready() ? GuiStyle.mix(side(), t.button, 0.45f) : t.button);
        int from = Math.min(1, (int) tabAt);
        float part = tabAt - from;
        int markX = Math.round(Mth.lerp(part, tabX(from), tabX(from + 1))), markEnd = Math.round(Mth.lerp(part, tabX(from + 1), tabX(from + 2)));
        Round.fill(g, markX, y, markEnd - markX, 13, 4, t.accent);
        for (int i = 0; i < 3; i++) {
            int x = tabX(i), each = tabX(i + 1) - x;
            boolean lit = inside(mouseX, mouseY, x, y, each, 13);
            String label = PAGES[i];
            g.drawString(font(), label, x + (each - font().width(label)) / 2, y + 3, page() == i ? t.onAccent : lit ? GuiStyle.TEXT : GuiStyle.SUBTEXT, false);
        }
        if (voice || rooms || DiscordDms.state != State.CONNECTED) return;
        y = top() + 20;
        long online = online();
        int onlineW = onlineWidth(online), findW = PEOPLE - onlineW - 9, field = GuiStyle.mix(side(), t.button, 0.45f);
        Round.box(g, 6, y, findW, 14, 4, field, finding ? t.accent : field);
        find.setX(11);
        find.setY(y + 3);
        find.setWidth(findW - 9);
        find.setFocused(finding);
        find.render(g, mouseX, mouseY, partialTick);
        if (!finding && find.getValue().isEmpty()) g.drawString(font(), "Search", 11, y + 3, GuiStyle.DISABLED_TEXT, false);
        int x = PEOPLE - onlineW;
        boolean lit = inside(mouseX, mouseY, x, y, onlineW, 14);
        int back = onlineOnly ? GuiStyle.mix(side(), GREEN, 0.35f) : lit ? t.button : field;
        Round.fill(g, x, y, onlineW, 14, 4, back);
        dot(g, x + 4, y + 5, GREEN, back);
        g.drawString(font(), Long.toString(online), x + 12, y + 3, GuiStyle.TEXT, false);
        if (lit) g.renderTooltip(font(), Component.literal(onlineOnly ? "Show everyone" : "Only show who's online"), mouseX, mouseY);
    }

    private static long online() {
        return DiscordDms.sorted.stream().filter(p -> p.isOnline() && HiddenFriends.has(p.id) == hiddenOnes).count();
    }

    private static int onlineWidth(long online) {
        return 16 + font().width(Long.toString(online));
    }

    private static boolean clickedTools(double mx, double my) {
        int y = top() + 1;
        finding = false;
        if (mx >= 2 + PEOPLE) return false;
        if (my < y + TOOLS / 2) {
            int to = mx < tabX(1) ? 0 : mx < tabX(2) ? 1 : 2;
            if (to != page()) switchTo(to);
        } else if (!voice && !rooms && DiscordDms.state == State.CONNECTED && my < y + TOOLS - 1) {
            int onlineW = onlineWidth(online());
            if (mx >= PEOPLE - onlineW) {
                onlineOnly = !onlineOnly;
                peopleScroll = 0;
            } else {
                finding = true;
                return true;
            }
        } else return false;
        ChatPicker.click();
        return true;
    }

    /** The player's own Discord account. */
    private static void drawFoot(GuiGraphics g, int mouseX, int mouseY) {
        int y = top() + h() - FOOT, back = GuiStyle.mix(side(), GuiStyle.theme.button, 0.45f), outX = PEOPLE - 36;
        Round.fill(g, 5, y, PEOPLE - 5, FOOT - 3, 4, back);
        String name = DiscordDms.self.name.isEmpty() ? "You" : Emojis.asNames(DiscordDms.self.name);
        avatar(g, DiscordDms.self, 8, y + 3, 15, back);
        g.drawString(font(), GuiStyle.ellipsize(font(), name, outX - 30), 27, y + 3, GuiStyle.TEXT, false);
        boolean onIcon = onIcon(mouseX, mouseY), onOut = onLogOut(mouseX, mouseY);
        small(g, "Game icon " + (GuiStyle.gameIcon ? "on" : "off"), 27, y + 13, outX - 28, onIcon ? GuiStyle.TEXT : GuiStyle.gameIcon ? GREEN : GuiStyle.SUBTEXT);
        Round.fill(g, outX, y + 4, 33, 13, 4, onOut ? RED : GuiStyle.theme.button);
        small(g, "Log out", outX + 3, y + 8, 33, onOut ? WHITE : GuiStyle.SUBTEXT);
        if (onIcon) g.renderTooltip(font(), Component.literal("Show that you're playing on your Discord profile"), mouseX, mouseY);
    }

    private static boolean onIcon(double mx, double my) {
        return inside(mx, my, 5, top() + h() - FOOT, PEOPLE - 42, FOOT - 3);
    }

    private static boolean onLogOut(double mx, double my) {
        return inside(mx, my, PEOPLE - 36, top() + h() - FOOT + 4, 33, 13);
    }

    private static boolean clickedFoot(double mx, double my) {
        if (onLogOut(mx, my)) DiscordDms.logOut();
        else if (onIcon(mx, my)) {
            GuiStyle.setGameIcon(!GuiStyle.gameIcon);
            DiscordProfile.refresh();
        } else return false;
        ChatPicker.click();
        return true;
    }

    // ---- Voice ----

    private static int channelHeight(DiscordVoice.Channel c) {
        return 18 + (c.people.isEmpty() ? 0 : 9);
    }

    private static void drawVoice(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        DiscordVoice.show();
        int y0 = listTop(), room = peopleRoom();
        peopleScroll = Mth.clamp(peopleScroll, 0, Math.max(0, DiscordVoice.servers.size() * 15 - room));
        g.enableScissor(3, y0, 2 + PEOPLE, y0 + room);
        for (int i = 0; i < DiscordVoice.servers.size(); i++) {
            DiscordVoice.Server server = DiscordVoice.servers.get(i);
            int y = y0 + i * 15 - Math.round(peopleAt);
            boolean on = server == DiscordVoice.chosen, lit = inside(mouseX, mouseY, 3, y, PEOPLE - 1, 15) && mouseY >= y0 && mouseY < y0 + room;
            if (on || lit) Round.fill(g, 5, y, PEOPLE - 6, 14, 4, on ? t.button : GuiStyle.mix(side(), t.button, 0.5f));
            drawName(g, server.name, 10, y + 3, PEOPLE - 18, on ? GuiStyle.TEXT : GuiStyle.SUBTEXT);
        }
        g.disableScissor();

        int x = 2 + PEOPLE + 7, right = 2 + w() - 6, end = top() + h() - 3;
        String title = DiscordVoice.in != 0L ? "In " + DiscordVoice.inName : DiscordVoice.chosen == null ? "Voice channels" : DiscordVoice.chosen.name;
        boolean heard = DiscordVoice.in != 0L && !DiscordVoice.muteState().isEmpty();
        drawName(g, title, x, top() + (heard ? 4 : 8), right - x - 50, DiscordVoice.in != 0L ? 0xFF23A55A : GuiStyle.TEXT);
        if (heard) small(g, DiscordVoice.muteState(), x, top() + 14, right - x - 50, 0xFFF0B232);
        if (DiscordVoice.in != 0L) {
            boolean lit = inside(mouseX, mouseY, right - 40, top() + 4, 40, 14);
            button(g, right - 40, top() + 4, 40, 14, "Leave", lit ? GuiStyle.mix(RED, WHITE, 0.15f) : RED, WHITE);
        }
        g.fill(3 + PEOPLE, top() + HEAD - 1, 1 + w(), top() + HEAD, GuiStyle.mix(chat(), 0xFF000000, 0.4f));
        String problem = !DiscordVoice.problem.isEmpty() || DiscordVoice.chosen == null ? DiscordVoice.problem : DiscordVoice.chosen.problem;
        if (!problem.isEmpty()) {
            List<FormattedCharSequence> why = font().split(Component.literal(problem), right - x);
            end -= why.size() * LINE + 2;
            for (int i = 0; i < why.size(); i++) g.drawString(font(), why.get(i), x, end + 2 + i * LINE, GuiStyle.DANGER, false);
        } else if (DiscordVoice.channels().isEmpty()) g.drawCenteredString(font(), DiscordVoice.note(), (x + right) / 2, top() + h() / 2 - 4, GuiStyle.SUBTEXT);
        drawCall(g, mouseX, mouseY);
        int first = top() + HEAD + 2 + bar();
        scroll = Mth.clamp(scroll, 0, Math.max(0, DiscordVoice.channels().stream().mapToInt(ChatDms::channelHeight).sum() - (end - first)));
        g.enableScissor(3 + PEOPLE, first, 1 + w(), end);
        int y = first - Math.round(scrollAt);
        for (DiscordVoice.Channel c : DiscordVoice.channels()) {
            boolean here = c.id == DiscordVoice.in, lit = mouseY >= first && mouseY < end && inside(mouseX, mouseY, right - 32, y + 2, 32, 13);
            drawName(g, c.name, x, y + 5, right - x - 40, here ? 0xFF23A55A : GuiStyle.TEXT);
            if (!here) {
                button(g, right - 32, y + 2, 32, 13, "Join", lit ? GREEN : t.button, lit ? WHITE : GuiStyle.TEXT);
            }
            if (!c.people.isEmpty()) small(g, Emojis.asNames(String.join(", ", c.people)), x + 4, y + 16, right - x - 8, GuiStyle.SUBTEXT);
            y += channelHeight(c);
        }
        g.disableScissor();
    }

    private static void clickedVoice(double mx, double my) {
        int y0 = listTop(), right = 2 + w() - 6, first = top() + HEAD + 2 + bar();
        if (mx < 2 + PEOPLE) {
            int i = (int) ((my - y0 + peopleAt) / 15);
            if (my < y0 || my >= y0 + peopleRoom() || i >= DiscordVoice.servers.size()) return;
            scroll = 0;
            DiscordVoice.choose(DiscordVoice.servers.get(i));
            ChatPicker.click();
            return;
        }
        if (DiscordVoice.in != 0L && inside(mx, my, right - 40, top() + 4, 40, 14)) {
            DiscordVoice.leave();
            ChatPicker.click();
            return;
        }
        int y = first - Math.round(scrollAt);
        for (DiscordVoice.Channel c : DiscordVoice.channels()) {
            if (my >= first && c.id != DiscordVoice.in && inside(mx, my, right - 32, y + 2, 32, 13)) {
                DiscordVoice.join(c);
                ChatPicker.click();
                return;
            }
            y += channelHeight(c);
        }
    }

    private static void avatar(GuiGraphics g, Person p, int x, int y, int size, int behind) {
        avatar(g, p.avatar, p.name, x, y, size, behind);
    }

    /** A round picture, or a colored circle with the first letter. */
    private static void avatar(GuiGraphics g, String url, String name, int x, int y, int size, int behind) {
        CoverArt.request(url);
        var picture = url.isEmpty() ? null : CoverArt.get(url);
        if (picture != null) {
            g.blit(picture, x, y, size, size, 0f, 0f, size, size, size, size);
            Round.corners(g, x, y, size, size, size, behind);
            return;
        }
        Round.fill(g, x, y, size, size, size, COLORS[Math.floorMod(name.hashCode(), COLORS.length)]);
        String letter = name.isEmpty() ? "?" : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
        g.drawString(font(), letter, x + (size - font().width(letter) + 1) / 2, y + (size - 7) / 2, WHITE, false);
    }

    private static void drawPeople(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        int y0 = listTop(), room = peopleRoom() - EXTRA;
        List<Person> list = shown();
        Person over = null;
        peopleScroll = Mth.clamp(peopleScroll, 0, Math.max(0, list.size() * ROW - room));
        int from = Math.round(peopleAt);
        g.enableScissor(3, y0, 2 + PEOPLE, y0 + room);
        drawMark(g, list.stream().map(p -> p.id).toList().indexOf(chosen), y0 - from);
        for (int i = Math.max(0, from / ROW); i < list.size() && i * ROW - from < room; i++) {
            Person p = list.get(i);
            int y = y0 + i * ROW - from;
            boolean on = p.id == chosen, lit = inside(mouseX, mouseY, 3, y, PEOPLE - 1, ROW) && mouseY >= y0 && mouseY < y0 + room;
            int back = on ? t.button : lit ? GuiStyle.mix(side(), t.button, 0.5f) : side(), badge = 0;
            if (lit && !on) Round.fill(g, 5, y, PEOPLE - 6, ROW - 1, 4, back);
            avatar(g, p, 9, y + 2, 17, back);
            dot(g, 21, y + 14, statusColor(p), back);
            if (p.unread > 0 && !lit) {
                String n = Integer.toString(Math.min(99, p.unread));
                badge = Math.max(11, font().width(n) + 6);
                Round.fill(g, PEOPLE - 4 - badge, y + 5, badge, 11, 6, RED);
                g.drawString(font(), n, PEOPLE - 4 - badge + (badge - font().width(n) + 1) / 2, y + 7, WHITE, false);
            }
            int width = PEOPLE - 38 - (lit ? 12 : badge);
            g.drawString(font(), GuiStyle.ellipsize(font(), Emojis.asNames(p.name), width), 31, y + 3,
                    on || lit || p.unread > 0 ? GuiStyle.TEXT : p.isOnline() ? GuiStyle.SUBTEXT : GuiStyle.DISABLED_TEXT, false);
            small(g, statusText(p), 31, y + 13, width, p.isOnline() && !p.game.isEmpty() ? GREEN : GuiStyle.DISABLED_TEXT);
            if (lit) {
                boolean onIt = mouseX >= PEOPLE - 14;
                if (onIt) Round.fill(g, PEOPLE - 14, y + 5, 11, 11, 4, hiddenOnes ? GREEN : RED);
                g.drawString(font(), hiddenOnes ? "+" : "x", PEOPLE - 11, y + 6, onIt ? WHITE : GuiStyle.SUBTEXT, false);
                if (onIt) over = p;
            }
        }
        g.disableScissor();
        scrollBar(g, PEOPLE, y0, room, list.size() * ROW, peopleAt);
        int foot = y0 + room, hidden = (int) DiscordDms.sorted.stream().filter(p -> HiddenFriends.has(p.id)).count();
        boolean onLeft = inside(mouseX, mouseY, 3, foot, PEOPLE / 2, EXTRA), onRight = inside(mouseX, mouseY, 3 + PEOPLE / 2, foot, PEOPLE / 2 - 1, EXTRA);
        String right = hiddenOnes ? "Show all" : "Hide all";
        small(g, hiddenOnes ? "< Back" : "Hidden: " + hidden, 9, foot + 5, PEOPLE / 2, onLeft ? t.accent : GuiStyle.SUBTEXT);
        small(g, right, PEOPLE - 3 - Math.round(font().width(right) * 0.75f), foot + 5, PEOPLE / 2, onRight ? t.accent : GuiStyle.SUBTEXT);
        if (over != null) g.renderTooltip(font(), Component.literal(hiddenOnes ? "Show " + over.name + " again" : "Hide " + over.name + " here. They won't know"), mouseX, mouseY);
        else if (onRight && !hiddenOnes) g.renderTooltip(font(), Component.literal("Then open Hidden and bring back who you want"), mouseX, mouseY);
        if (list.isEmpty()) g.drawString(font(), DiscordDms.sorted.isEmpty() ? "No friends yet" : hiddenOnes ? "Nobody is hidden" : "Nobody found", 10, y0 + 5, GuiStyle.SUBTEXT, false);
    }

    /** Behind the chosen row. It slides there from the one before. */
    private static void drawMark(GuiGraphics g, int index, int y) {
        if (index < 0) {
            markAt = -1f;
            return;
        }
        markAt = markAt < 0f ? index : glide(markAt, index, 0.016f);
        g.pose().pushPose();
        g.pose().translate(0f, markAt * ROW, 0f);
        Round.fill(g, 5, y, PEOPLE - 6, ROW - 1, 4, GuiStyle.theme.button);
        Round.fill(g, 3, y + 5, 2, ROW - 11, 1, GuiStyle.theme.accent);
        g.pose().popPose();
    }

    private static void drawRooms(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        ServerRooms.show();
        int y0 = listTop(), room = peopleRoom();
        peopleScroll = Mth.clamp(peopleScroll, 0, Math.max(0, ServerRooms.all.size() * ROW - room));
        int from = Math.round(peopleAt);
        g.enableScissor(3, y0, 2 + PEOPLE, y0 + room);
        drawMark(g, ServerRooms.all.stream().map(p -> p.id).toList().indexOf(ServerRooms.chosen), y0 - from);
        for (int i = 0; i < ServerRooms.all.size(); i++) {
            Person p = ServerRooms.all.get(i);
            int y = y0 + i * ROW - from;
            boolean on = p.id == ServerRooms.chosen, lit = inside(mouseX, mouseY, 3, y, PEOPLE - 1, ROW) && mouseY >= y0 && mouseY < y0 + room;
            if (lit && !on) Round.fill(g, 5, y, PEOPLE - 6, ROW - 1, 4, GuiStyle.mix(side(), t.button, 0.5f));
            drawName(g, p.name, 11, y + 3, PEOPLE - 18, on || lit ? GuiStyle.TEXT : GuiStyle.SUBTEXT);
            small(g, Emojis.asNames(p.game), 11, y + 13, PEOPLE - 18, GuiStyle.DISABLED_TEXT);
        }
        g.disableScissor();
    }

    // ---- Calls ----

    private static int bar() {
        return DiscordCall.busy() || DiscordCall.caller != null ? BAR : 0;
    }

    /** The running call, or someone who is calling. */
    private static void drawCall(GuiGraphics g, int mouseX, int mouseY) {
        if (bar() == 0) return;
        boolean ringing = DiscordCall.caller != null;
        Person who = ringing ? DiscordCall.caller : DiscordCall.with;
        int x = 6 + PEOPLE, y = top() + HEAD + 2, back = GuiStyle.mix(chat(), GREEN, 0.3f);
        int[] at = callButtons();
        Round.fill(g, x, y, w() - PEOPLE - 8, BAR - 3, 5, back);
        if (ringing || DiscordCall.state != DiscordCall.State.TALKING) { // a ring that grows, like a ringing phone
            float pulse = (Util.getMillis() % 1200L) / 1200f;
            int grow = Math.round(pulse * 3f);
            Round.fill(g, x + 4 - grow, y + 2 - grow, 15 + 2 * grow, 15 + 2 * grow, 12, GuiStyle.mix(GREEN, back, pulse));
        }
        avatar(g, who, x + 4, y + 2, 15, back);
        g.drawString(font(), GuiStyle.ellipsize(font(), Emojis.asNames(DiscordCall.label()), at[0] - x - 30), x + 25, y + 6, GuiStyle.TEXT, false);
        boolean onFirst = inside(mouseX, mouseY, at[0], y + 3, at[1], 13), onLast = inside(mouseX, mouseY, at[2], y + 3, at[3], 13);
        int first = ringing ? GREEN : DiscordCall.muted ? 0xFFF0B232 : GuiStyle.theme.button;
        button(g, at[0], y + 3, at[1], 13, firstLabel(), onFirst ? GuiStyle.mix(first, WHITE, 0.15f) : first, WHITE);
        if (!ringing) {
            int deaf = DiscordCall.deafened ? 0xFFF0B232 : GuiStyle.theme.button;
            button(g, at[4], y + 3, at[5], 13, deafLabel(), inside(mouseX, mouseY, at[4], y + 3, at[5], 13) ? GuiStyle.mix(deaf, WHITE, 0.15f) : deaf, WHITE);
        }
        button(g, at[2], y + 3, at[3], 13, lastLabel(), onLast ? GuiStyle.mix(RED, WHITE, 0.15f) : RED, WHITE);
    }

    private static String firstLabel() {
        return DiscordCall.caller != null ? "Answer" : DiscordCall.muted ? "Unmute" : "Mute";
    }

    private static String deafLabel() {
        return DiscordCall.deafened ? "Undeafen" : "Deafen";
    }

    private static String lastLabel() {
        return DiscordCall.caller != null ? "Decline" : "Hang up";
    }

    /** Where the buttons are, x and width of each: the first, the last, and Deafen between them, which a ringing call doesn't have. */
    private static int[] callButtons() {
        int first = font().width(firstLabel()) + 12, last = font().width(lastLabel()) + 12, lastX = w() - 6 - last;
        int deaf = DiscordCall.caller != null ? -4 : font().width(deafLabel()) + 12, deafX = lastX - 4 - deaf;
        return new int[]{deafX - 4 - first, first, lastX, last, deafX, deaf};
    }

    private static boolean clickedCall(double mx, double my) {
        int y = top() + HEAD;
        if (bar() == 0 || !inside(mx, my, 3 + PEOPLE, y, w() - 2 - PEOPLE, BAR)) return false;
        boolean ringing = DiscordCall.caller != null;
        int[] at = callButtons();
        if (inside(mx, my, at[2], y, at[3], BAR)) {
            if (ringing) DiscordCall.decline();
            else DiscordCall.end("");
        } else if (!ringing && inside(mx, my, at[4], y, at[5], BAR)) {
            DiscordCall.deafen();
        } else if (inside(mx, my, at[0], y, at[1], BAR)) {
            if (ringing) DiscordCall.answer();
            else DiscordCall.mute();
        } else return true;
        ChatPicker.click();
        return true;
    }

    private static boolean onCallButton(double mx, double my) {
        return !rooms && !DiscordCall.busy() && inside(mx, my, w() - 4 - CALL, top() + 4, CALL, 14);
    }

    /** What to call a message on one line, also if it's only a picture. */
    private static String said(Message m) {
        String body = parse(m).body;
        return body.isEmpty() ? m.extra().isEmpty() ? "Picture" : m.extra() : body;
    }

    private static Parsed parse(Message m) {
        String text = m.text(), quote = "";
        int end = text.indexOf('\n');
        if (text.startsWith("> ") && end > 0) {
            quote = text.substring(2, end).strip();
            text = text.substring(end + 1).strip();
        }
        return new Parsed(quote, text);
    }

    /** The start of a message, on one line. */
    private static String quoteOf(Message m) {
        String s = said(m).replaceAll("\\s+", " ").strip();
        return s.length() <= QUOTE ? s : s.substring(0, s.offsetByCodePoints(0, Math.min(QUOTE - 3, s.codePointCount(0, s.length())))).strip() + "...";
    }

    private static List<Block> blocks(Person p, int width) {
        String key = p.id + " " + width + " " + DiscordDms.version + " " + DmPictures.version + " " + ChatImages.version + " " + GuiStyle.picturesWanted();
        if (key.equals(blocksFor)) return blocks;
        SimpleDateFormat time = new SimpleDateFormat("h:mm a", Locale.ENGLISH), day = new SimpleDateFormat("EEEE, MMMM d", Locale.ENGLISH), date = new SimpleDateFormat("yyyyMMdd");
        String today = date.format(new Date()), yesterday = date.format(new Date(System.currentTimeMillis() - 86_400_000L)), lastDay = "";
        List<Message> shown = new ArrayList<>();
        Map<String, Message> quotable = new HashMap<>();
        Map<Long, Message> answers = new HashMap<>();
        for (Message m : p.messages) {
            Parsed parsed = parse(m);
            Message about = parsed.quote.isEmpty() ? null : quotable.get(parsed.quote);
            if (about != null) answers.put(m.id(), about);
            shown.add(m);
            quotable.put(quoteOf(m), m);
        }
        List<Block> out = new ArrayList<>();
        Message before = null;
        for (Message m : shown) {
            Parsed parsed = parse(m);
            Date at = new Date(m.at());
            String on = date.format(at), newDay = on.equals(lastDay) ? "" : on.equals(today) ? "Today" : on.equals(yesterday) ? "Yesterday" : day.format(at);
            lastDay = on;
            boolean first = before == null || !newDay.isEmpty() || before.mine() != m.mine() || !before.name().equals(m.name()) || m.at() - before.at() > TOGETHER_MS || !parsed.quote.isEmpty();
            Message about = answers.get(m.id());
            DmPictures.Found picture = GuiStyle.picturesWanted() ? DmPictures.of(m) : null;
            if (picture != null) parsed = new Parsed(parsed.quote, parsed.body.replace(picture.link(), "").strip()); // the picture is the link
            List<FormattedCharSequence> text = parsed.body.isEmpty() ? List.of() : font().split(ChatMedia.withEmojis(Component.literal(GuiStyle.picturesWanted() ? parsed.body : Emojis.asNames(parsed.body))), width - INDENT);
            int height = text.size() * LINE + (first ? 18 : 0) + (newDay.isEmpty() ? 0 : DAY) + (parsed.quote.isEmpty() ? 0 : LINE)
                    + (picture == null ? 0 : picture.h() + 4) + (m.extra().isEmpty() ? 0 : EXTRA);
            out.add(new Block(m, parsed, first, time.format(at),
                    parsed.quote.isEmpty() ? "" : (about == null ? "" : about.name() + ": ") + parsed.quote, text, picture, height, newDay));
            before = m;
        }
        blocksFor = key;
        return blocks = out;
    }

    /** A name from Discord exactly as it's written there, emojis included. */
    private static void drawName(GuiGraphics g, String name, int x, int y, int room, int color) {
        Component all = GuiStyle.picturesWanted() ? ChatMedia.withEmojis(Component.literal(name)) : Component.literal(Emojis.asNames(name));
        net.minecraft.network.chat.FormattedText fits = all;
        if (font().width(all) > room) fits = net.minecraft.network.chat.FormattedText.composite(font().substrByWidth(all, Math.max(0, room - font().width("..."))), Component.literal("..."));
        drawText(g, net.minecraft.locale.Language.getInstance().getVisualOrder(fits), x, y, color);
    }

    private static void drawText(GuiGraphics g, FormattedCharSequence line, int x, int y, int color) {
        g.drawString(font(), line, x, y, color, false);
        float[] at = {x};
        line.accept((i, style, codePoint) -> {
            if (ChatMedia.isEmoji(style, codePoint)) ChatMedia.drawEmoji(g, style, Math.round(at[0]), y);
            at[0] += font().getSplitter().stringWidth(FormattedCharSequence.codepoint(codePoint, style));
            return true;
        });
    }

    private static void drawBlock(GuiGraphics g, Block b, Person p, int x, int y) {
        Theme t = GuiStyle.theme;
        int left = x + INDENT, back = b == hovered ? GuiStyle.mix(chat(), WHITE, 0.05f) : chat();
        if (!b.day.isEmpty()) {
            int end = w() - 4, textW = Math.round(font().width(b.day) * 0.75f), from = (x + end - textW) / 2, line = GuiStyle.mix(chat(), WHITE, 0.12f);
            g.fill(x, y + 7, from - 5, y + 8, line);
            g.fill(from + textW + 5, y + 7, end, y + 8, line);
            small(g, b.day, from, y + 5, end - x, GuiStyle.DISABLED_TEXT);
            y += DAY;
        }
        if (b.first) y += 6;
        if (!b.quote.isEmpty()) {
            g.fill(x + 6, y + 3, x + 7, y + LINE, GuiStyle.DISABLED_TEXT);
            g.fill(x + 6, y + 3, left - 2, y + 4, GuiStyle.DISABLED_TEXT);
            g.pose().pushPose();
            g.pose().translate(left, y + 1, 0f);
            g.pose().scale(0.75f, 0.75f, 1f);
            g.drawString(font(), GuiStyle.ellipsize(font(), Emojis.asNames(b.quote), (int) ((w() - PEOPLE - INDENT - 16) / 0.75f)), 0, 0, GuiStyle.SUBTEXT, false);
            g.pose().popPose();
            y += LINE;
        }
        if (b.first) {
            if (rooms) avatar(g, b.message.avatar(), b.message.name(), x, y, FACE, back);
            else avatar(g, b.message.mine() ? DiscordDms.self : p, x, y, FACE, back);
            String name = Emojis.asNames(b.message.name());
            g.drawString(font(), name, left, y, b.message.mine() ? t.accent : 0xFF8C96FF, false);
            small(g, b.time, left + font().width(name) + 5, y + 2, 60, GuiStyle.DISABLED_TEXT);
            y += 12;
        }
        for (FormattedCharSequence line : b.text) {
            drawText(g, line, left, y, GuiStyle.TEXT);
            y += LINE;
        }
        if (b.picture != null) {
            DmPictures.Found f = b.picture;
            if (f.show().isEmpty() || !ChatImages.draw(g, f.show(), f.still(), DmPictures.MAX_W * 3, DmPictures.MAX_H * 3, left, y + 1, f.w(), f.h(), 0, f.h())) {
                float wait = 0.3f + 0.25f * (float) Math.sin(Util.getMillis() / 250.0);
                g.fill(left, y + 1, left + f.w(), y + 1 + f.h(), GuiStyle.mix(t.button, WHITE, wait * 0.25f)); // breathes until it's there
            }
            Round.corners(g, left, y + 1, f.w(), f.h(), 4, back);
            if (b == hovered) pictureAt = new int[]{left, y + 1, f.w(), f.h()};
            y += f.h() + 4;
        }
        if (!b.message.extra().isEmpty()) {
            String what = b.message.extra() + (rooms ? "" : " - click to see it");
            int w = font().width(what) + 8;
            Round.fill(g, left, y, w, 12, 4, t.button);
            g.drawString(font(), what, left + 4, y + 2, GuiStyle.SUBTEXT, false);
            if (b == hovered) extraAt = new int[]{left, y, w, 12};
        }
    }

    /** Calls {@code each} for everything in view, with the top of it. */
    private static void place(List<Block> all, int y0, int end, BiConsumer<Block, Integer> each) {
        int total = all.stream().mapToInt(Block::height).sum(), y = end - total + Math.round(scrollAt);
        for (Block b : all) {
            if (y + b.height > y0 && y < end) each.accept(b, y);
            y += b.height;
        }
    }

    private static void drawMessages(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        int x = 2 + PEOPLE + 8, right = 2 + w() - 6, y0 = top() + HEAD + 1 + bar(), bottom = top() + h() - 5;
        Person p = target();
        String problem = rooms ? ServerRooms.problem : DiscordDms.problem;
        hovered = null;
        pictureAt = extraAt = null;
        drawCall(g, mouseX, mouseY);
        if (!problem.isEmpty()) {
            List<FormattedCharSequence> why = font().split(Component.literal(problem), right - x);
            bottom -= why.size() * LINE + 2;
            for (int i = 0; i < why.size(); i++) g.drawString(font(), why.get(i), x, bottom + 2 + i * LINE, GuiStyle.DANGER, false);
        }
        if (p == null) {
            GuiStyle.logo(g, (x + right) / 2 - 10, top() + h() / 2 - 34, 20);
            List<FormattedCharSequence> lines = font().split(Component.literal(rooms ? ServerRooms.note() : "Click someone to chat"), right - x - 10);
            for (int i = 0; i < lines.size(); i++) g.drawString(font(), lines.get(i), (x + right - font().width(lines.get(i))) / 2, top() + h() / 2 - lines.size() * LINE / 2 + i * LINE, GuiStyle.SUBTEXT, false);
            return;
        }
        String name = GuiStyle.ellipsize(font(), Emojis.asNames(p.name), right - x - CALL - 30);
        boolean onCall = onCallButton(mouseX, mouseY);
        if (rooms) {
            drawName(g, p.name, x, top() + 4, right - x - 8, GuiStyle.TEXT);
            String who = ServerRooms.as.isEmpty() ? "" : ServerRooms.linked ? " - you write as " + Emojis.asNames(ServerRooms.as) : " - type /qr login to write with your Discord name and picture";
            small(g, Emojis.asNames(p.game) + who, x, top() + 14, right - x, GuiStyle.SUBTEXT);
        } else {
            avatar(g, p, x, top() + 3, 16, chat());
            dot(g, x + 11, top() + 14, statusColor(p), chat());
            g.drawString(font(), name, x + 22, top() + 4, GuiStyle.TEXT, false);
            small(g, statusText(p), x + 22, top() + 14, right - x - CALL - 30, p.isOnline() && !p.game.isEmpty() ? GREEN : GuiStyle.SUBTEXT);
            if (!DiscordCall.busy()) {
                int from = w() - 4 - CALL;
                Round.fill(g, from, top() + 4, CALL, 14, 4, onCall ? GuiStyle.mix(GREEN, WHITE, 0.15f) : GREEN);
                ChatActions.pixels(g, PHONE, from + 6, top() + 7, WHITE);
                g.drawString(font(), "Call", from + 18, top() + 7, WHITE, false);
            }
        }
        g.fill(3 + PEOPLE, top() + HEAD - 1, 1 + w(), top() + HEAD, GuiStyle.mix(chat(), 0xFF000000, 0.4f));
        int end = bottom;
        List<Block> all = blocks(p, right - x);
        scroll = Mth.clamp(scroll, 0, Math.max(0, all.stream().mapToInt(Block::height).sum() - (end - y0)));
        if (all.isEmpty()) {
            String note = p.note.isEmpty() ? "Loading..." : p.note;
            List<FormattedCharSequence> split = font().split(Component.literal(note), right - x);
            int mid = (x + right) / 2, y = top() + h() / 2;
            if (!rooms) avatar(g, p, mid - 14, y - 36, 28, chat());
            for (int i = 0; i < split.size(); i++) g.drawString(font(), split.get(i), mid - font().width(split.get(i)) / 2, y + i * LINE, GuiStyle.SUBTEXT, false);
            return;
        }
        boolean free = !ChatPicker.covers(mouseX, mouseY) && mouseX > 2 + PEOPLE && mouseX < 1 + w() && mouseY >= y0 && mouseY < end;
        g.enableScissor(3 + PEOPLE, y0, 1 + w(), end);
        place(all, y0, end, (b, y) -> {
            int from = y + (b.day.isEmpty() ? 0 : DAY);
            if (free && mouseY >= from && mouseY < y + b.height) {
                hovered = b;
                buttonsX = right + 3 - BUTTON * acts(b.message).size();
                buttonsY = Mth.clamp(from, y0, end - BUTTON);
                Round.fill(g, 5 + PEOPLE, from + (b.first ? 3 : 0), w() - PEOPLE - 7, y + b.height - from - (b.first ? 2 : -1), 4, GuiStyle.mix(chat(), WHITE, 0.05f));
            }
            drawBlock(g, b, p, x, y);
        });
        g.disableScissor();
        int total = all.stream().mapToInt(Block::height).sum();
        scrollBar(g, w() - 2, y0 + 1, end - y0 - 1, total, total - (end - y0) - scrollAt);
        if (hovered == null || hovered.message != deleting) deleting = null;
        if (hovered != null && !acts(hovered.message).isEmpty()) drawButtons(g, mouseX, mouseY);
        if (onCall) g.renderTooltip(font(), font().split(Component.literal("Talk with your microphone. They also need QuietRestart, and to be logged in to its DMs tab"), 170), mouseX, mouseY);
    }

    private static final String SURE = ChatActions.SURE;

    private static void drawButtons(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        List<Act> acts = acts(hovered.message);
        int n = acts.size(), on = inside(mouseX, mouseY, buttonsX, buttonsY, n * BUTTON, BUTTON) ? (mouseX - buttonsX) / BUTTON : -1;
        Round.box(g, buttonsX, buttonsY, n * BUTTON, BUTTON, 4, side(), t.line);
        if (on >= 0) Round.fill(g, buttonsX + on * BUTTON + 1, buttonsY + 1, BUTTON - 2, BUTTON - 2, 3, t.button);
        for (int i = 0; i < n; i++) {
            int x = buttonsX + i * BUTTON + 2, color = i != on ? GuiStyle.TEXT : acts.get(i) == Act.DELETE ? GuiStyle.DANGER : t.accent;
            switch (acts.get(i)) {
                case REPLY -> ChatActions.arrow(g, x, buttonsY + 3, color);
                case REACT -> ChatActions.face(g, x, buttonsY + 2, color);
                case EDIT -> ChatActions.pixels(g, ChatActions.PEN, x, buttonsY + 2, color);
                case DELETE -> ChatActions.pixels(g, ChatActions.BIN, x, buttonsY + 2, color);
            }
        }
        if (deleting != null) {
            int w = font().width(SURE) + 10, x = buttonsX + n * BUTTON - w;
            Round.fill(g, x, buttonsY, w, BUTTON, 4, RED);
            g.drawString(font(), SURE, x + 5, buttonsY + 3, 0xFFFFFFFF, false);
        } else if (on >= 0) g.renderTooltip(font(), Component.literal(switch (acts.get(on)) {
            case REPLY -> "Reply";
            case REACT -> "React (opens it in Discord)";
            case EDIT -> "Edit";
            case DELETE -> rooms ? "Delete for everyone" : "Delete for both of you";
        }), mouseX, mouseY);
    }

    private static void drawAnswering(GuiGraphics g, int mouseX, int mouseY) {
        int left = tabsRight(), right = 2 + w();
        Round.box(g, left, tabY(), right - left, TAB_H, 4, GuiStyle.theme.panel, GuiStyle.theme.line);
        g.fill(left, tabY(), left + 2, tabY() + TAB_H, GuiStyle.theme.accent);
        String who = editing != null ? "Editing: " : "Replying to " + Emojis.asNames(answering.name()) + ": ";
        g.drawString(font(), GuiStyle.ellipsize(font(), who + Emojis.asNames(quoteOf(editing != null ? editing : answering)), right - left - 24), left + 6, tabY() + 3, GuiStyle.SUBTEXT, false);
        g.drawString(font(), "x", right - 10, tabY() + 2, inside(mouseX, mouseY, right - 15, tabY(), 15, TAB_H) ? GuiStyle.DANGER : GuiStyle.TEXT, false);
    }

    private static boolean clickedMessages(double mx, double my, int button) {
        Block b = hovered;
        Person p = target();
        if (button == LEFT && p != null && onCallButton(mx, my)) {
            DiscordCall.start(p);
            ChatPicker.click();
            return true;
        }
        if (b == null || p == null) return false;
        List<Act> acts = acts(b.message);
        boolean onButtons = inside(mx, my, buttonsX, buttonsY, BUTTON * acts.size(), BUTTON);
        if (button == LEFT && !onButtons && pictureAt != null && inside(mx, my, pictureAt[0], pictureAt[1], pictureAt[2], pictureAt[3])) {
            Util.getPlatform().openUri(b.picture.link()); // only ever Discord's files and the usual GIF sites
            return true;
        }
        if (button == LEFT && !rooms && !onButtons && extraAt != null && inside(mx, my, extraAt[0], extraAt[1], extraAt[2], extraAt[3])) {
            DiscordDms.openInDiscord(b.message);
            ChatPicker.click();
            return true;
        }
        if (button == LEFT && deleting == b.message && inside(mx, my, buttonsX + BUTTON * acts.size() - font().width(SURE) - 10, buttonsY, font().width(SURE) + 10, BUTTON)) {
            if (rooms) ServerRooms.change(b.message, "");
            else DiscordDms.delete(p, b.message);
            if (editing != null && editing.id() == b.message.id()) stopEditing();
            deleting = null;
            ChatPicker.click();
            return true;
        }
        if (button == LEFT && onButtons) {
            ChatPicker.click();
            switch (acts.get((int) ((mx - buttonsX) / BUTTON))) {
                case REPLY -> answer(b.message);
                case REACT -> DiscordDms.openInDiscord(b.message);
                case EDIT -> edit(b.message);
                case DELETE -> deleting = b.message;
            }
            return true;
        }
        deleting = null;
        if (button == 1 && !rooms) answer(b.message);
        return true;
    }

    private static void answer(Message m) {
        stopEditing();
        answering = m;
    }

    // ---- With the chat open ----

    private static boolean clicked(double mx, double my, int button) {
        if (typingCommand()) return false;
        int dmsX = 3 + serverW();
        if (button == LEFT && inside(mx, my, 2, tabY(), serverW(), TAB_H)) {
            if (open) go(false, chosen);
            ChatPicker.click();
            return true;
        }
        if (button == LEFT && inside(mx, my, dmsX, tabY(), font().width(dmsLabel()) + 10, TAB_H)) {
            if (!open) go(true, chosen);
            ChatPicker.click();
            return true;
        }
        if (open && (answering != null || editing != null) && button == LEFT && inside(mx, my, 2 + w() - 15, tabY(), 15, TAB_H)) {
            answering = null;
            stopEditing();
            ChatPicker.click();
            return true;
        }
        if (!onPanel(mx, my)) return false;
        if (!ready()) {
            if (button == LEFT && clickedTools(mx, my)) return true;
            if (!main.mouseClicked(mx, my, button)) second.mouseClicked(mx, my, button);
            return true;
        }
        finding = false;
        if (DiscordDms.state == State.CONNECTED && button == LEFT && clickedFoot(mx, my)) return true;
        if (button == LEFT && clickedTools(mx, my)) return true;
        if (button == LEFT && clickedCall(mx, my)) return true;
        if (voice) {
            if (button == LEFT) clickedVoice(mx, my);
            return true;
        }
        if (mx >= 2 + PEOPLE) {
            clickedMessages(mx, my, button);
            return true;
        }
        List<Person> list = rooms ? ServerRooms.all : shown();
        int y0 = listTop(), i = (int) ((my - y0 + peopleAt) / ROW), room = peopleRoom() - (rooms ? 0 : EXTRA);
        if (button != LEFT || my < y0) return true;
        if (!rooms && my >= y0 + room && my < y0 + room + EXTRA) {
            if (mx >= 3 + PEOPLE / 2) HiddenFriends.set(DiscordDms.sorted.stream().map(p -> p.id).toList(), !hiddenOnes);
            else hiddenOnes = !hiddenOnes;
            if (mx >= 3 + PEOPLE / 2) hiddenOnes = !hiddenOnes; // to pick who comes back, or to see everyone again
            peopleScroll = 0;
            ChatPicker.click();
        } else if (my < y0 + room && i < list.size()) {
            Person p = list.get(i);
            if (rooms) {
                stopEditing();
                drafts.put(draftKey(), input.getValue());
                ServerRooms.choose(p);
                input.setValue(drafts.getOrDefault(draftKey(), ""));
                scroll = 0;
                scrollAt = 0f;
            } else if (mx >= PEOPLE - 14) {
                HiddenFriends.set(List.of(p.id), !hiddenOnes);
                if (p.id == chosen && !hiddenOnes) go(true, 0L);
            } else {
                DiscordDms.problem = "";
                go(true, p.id);
            }
            ChatPicker.click();
        }
        return true;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof ChatScreen chat)) return;
        if (!GuiStyle.discordDms) {
            startHere = false;
            return;
        }
        EditBox box = event.getListenersList().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElse(null);
        if (box == null) return;
        boolean opened = screen != chat;
        if (opened) {
            editing = null;
            tabsAt = startHere ? 1f : 0f;
            awayAt = box.getValue().startsWith("/") ? 1f : 0f;
        } else if (editing != null) box.setMaxLength(1900);
        screen = chat;
        input = box;
        if (find == null) {
            find = new EditBox(font(), 0, 0, 60, 9, Component.literal("Search"));
            find.setBordered(false);
            find.setMaxLength(40);
            find.setResponder(text -> peopleScroll = 0);
        }
        if (!opened) return; // only the window's size changed
        drafts.remove(SERVER);
        open = startHere; // otherwise always the server, so a message never goes to the wrong place
        finding = false;
        find.setValue("");
        if (startHere) voice = rooms = hiddenOnes = false;
        startHere = false;
        if (open) {
            DiscordDms.look();
            box.setValue(drafts.getOrDefault(draftKey(), ""));
            DiscordDms.showing(true);
        }
    }

    /** What lies under the panel doesn't react to the mouse. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderBelow(ScreenEvent.Render.Pre event) {
        if (event.getScreen() == screen) noCommands(); // pasted ones
        if (event.getScreen() != screen || !onPanel(event.getMouseX(), event.getMouseY())) return;
        event.setCanceled(true);
        screen.render(event.getGuiGraphics(), -1000, -1000, event.getPartialTick());
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onRender(ScreenEvent.Render.Post event) {
        if (event.getScreen() != screen) return;
        seen();
        draw(event.getGuiGraphics(), event.getMouseX(), event.getMouseY(), event.getPartialTick());
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onClick(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getScreen() != screen || ChatPicker.covers(event.getMouseX(), event.getMouseY())) return;
        if (clicked(event.getMouseX(), event.getMouseY(), event.getButton())
                || !active() && event.getButton() == 0 && opens(event.getMouseX(), event.getMouseY())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onScroll(ScreenEvent.MouseScrolled.Pre event) {
        if (event.getScreen() != screen || ChatPicker.covers(event.getMouseX(), event.getMouseY()) || !onPanel(event.getMouseX(), event.getMouseY())) return;
        int by = (int) Math.round(event.getScrollDelta() * LINE * 3);
        if (event.getMouseX() < 2 + PEOPLE) peopleScroll -= by;
        else scroll += by;
        event.setCanceled(true);
    }

    /** After the picker, which has its own Enter. */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onKey(ScreenEvent.KeyPressed.Pre event) {
        if (active() && finding) {
            event.setCanceled(true);
            List<Person> list = shown();
            if (event.getKeyCode() == ESCAPE) {
                finding = false;
                find.setValue("");
            } else if (event.getKeyCode() == ENTER || event.getKeyCode() == ENTER_PAD) {
                finding = false;
                if (!list.isEmpty()) go(true, list.get(0).id);
            } else find.keyPressed(event.getKeyCode(), event.getScanCode(), event.getModifiers());
            return;
        }
        if (active() && event.getKeyCode() == ESCAPE && (answering != null || editing != null)) {
            answering = null;
            stopEditing();
            event.setCanceled(true);
            return;
        }
        if (!active() || event.getKeyCode() != ENTER && event.getKeyCode() != ENTER_PAD) return;
        event.setCanceled(true);
        if (editing != null) sendEdit(input.getValue().strip());
        else send(input.getValue());
    }

    /** Messages here never start with a slash, so the game has no commands to suggest. */
    private static void noCommands() {
        if (!active() || input == null || !input.getValue().startsWith("/")) return;
        int at = input.getCursorPosition(), before = input.getValue().length();
        input.setValue(input.getValue().replaceFirst("^/+\\s*", ""));
        input.moveCursorTo(Math.max(0, at - before + input.getValue().length()));
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onType(ScreenEvent.CharacterTyped.Pre event) {
        if (!active()) return;
        if (!finding) {
            if (event.getCodePoint() == '/' && input != null && Math.min(input.getCursorPosition(), input.getValue().length() - input.getHighlighted().length()) == 0) event.setCanceled(true);
            return;
        }
        find.charTyped(event.getCodePoint(), event.getModifiers());
        event.setCanceled(true);
    }

    /** In case another mod sends the message itself. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onSend(ClientChatEvent event) {
        if (!active()) return;
        event.setCanceled(true);
        if (editing != null) sendEdit(event.getMessage().strip());
        else send(event.getMessage());
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END && Minecraft.getInstance().level == null) ServerRooms.reset();
        if (event.phase != TickEvent.Phase.END || screen == null || Minecraft.getInstance().screen == screen) return;
        stopEditing();
        if (open) {
            drafts.put(draftKey(), input.getValue());
            DiscordDms.showing(false);
        }
        open = false;
        answering = deleting = null;
        hovered = null;
        screen = null;
        input = null;
    }
}
