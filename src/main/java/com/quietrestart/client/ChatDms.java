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
    private static final int TAB_H = 13, MAX_W = 420, MAX_H = 230, PEOPLE = 118, ROW = 20, TOOLS = 32, HEAD = 16, FOOT = 17, LINE = 10, FACE = 14, INDENT = 19, BUTTON = 13, QUOTE = 80;
    private static final int ENTER = 257, ENTER_PAD = 335, ESCAPE = 256, LEFT = 0;
    private static final long SERVER = 0L, TOGETHER_MS = 300_000L;
    private static final String PORTAL = "https://discord.com/developers/applications";

    /**
     * Discord's file has no answers for DMs, so they are messages that start with a quote. Here they look like the real
     * thing, and on Discord like a quoted message. It has no reactions either, so those open Discord itself.
     */
    private record Parsed(String quote, String body) {}

    /** A message with all its lines. {@code first} says whether the picture and name are above it. */
    private record Block(Message message, Parsed parsed, boolean first, String time, String quote, List<FormattedCharSequence> text, int height) {}

    private static ChatScreen screen = null;
    private static EditBox input = null;
    private static boolean open = false;
    /** Set right before the chat opens from a message, so it starts on that person. */
    private static boolean startHere = false;
    private static long chosen = 0L;
    private static int peopleScroll = 0, scroll = 0;
    private static List<Block> blocks = List.of();
    private static String blocksFor = "";
    private static Message answering = null, deleting = null;
    /** The message under the mouse, and where its buttons are. */
    private static Block hovered = null;
    private static int buttonsX, buttonsY;
    /** The search box, and whether typing goes there. */
    private static EditBox find = null;
    private static boolean finding = false, onlineOnly = false, voice = false;
    /** What was being written to each person, and to the server. */
    private static final Map<Long, String> drafts = new HashMap<>();

    private static final FlatButton main = new FlatButton(0, 0, 130, 18, "", FlatButton.Style.PRIMARY, b -> mainButton());
    private static final FlatButton second = new FlatButton(0, 0, 130, 16, "", FlatButton.Style.PLAIN, b -> secondButton());
    private static final FlatButton profile = new FlatButton(0, 0, 0, 13, "", FlatButton.Style.PLAIN, b -> {
        GuiStyle.setGameIcon(!GuiStyle.gameIcon);
        DiscordProfile.refresh();
    });
    private static final FlatButton leave = new FlatButton(0, 0, 0, 13, "Log out", FlatButton.Style.PLAIN, b -> DiscordDms.logOut());

    private ChatDms() {}

    /** Whether the chat is on the DMs tab. */
    static boolean active() {
        return open && screen != null && Minecraft.getInstance().screen == screen;
    }

    private static Person person() {
        return DiscordDms.sorted.stream().filter(p -> p.id == chosen).findFirst().orElse(null);
    }

    // ---- Where things are ----

    private static Font font() {
        return Minecraft.getInstance().font;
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
        return open ? chosen == 0L ? -1L : chosen : SERVER;
    }

    /** What is half written stays where it was being written. */
    private static void go(boolean dms, long id) {
        drafts.put(draftKey(), input.getValue());
        open = dms;
        chosen = id;
        scroll = 0;
        answering = deleting = null;
        input.setValue(drafts.getOrDefault(draftKey(), ""));
        if (open) DiscordDms.look();
        seen();
        DiscordDms.showing(open);
    }

    private static void seen() {
        Person p = active() && !voice ? person() : null;
        if (p == null) return;
        p.unread = 0;
        DiscordDms.history(p);
    }

    /** From a message in the chat. */
    static void openWith(long id) {
        startHere = true;
        chosen = id;
        Minecraft.getInstance().setScreen(new ChatScreen(""));
    }

    // ---- Coming in and going out ----

    static void onMessage(Person p, Message m) {
        if (active() && !voice && chosen == p.id) return;
        p.unread++;
        Minecraft mc = Minecraft.getInstance();
        if (GuiStyle.sounds) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.3f));
        if (mc.level == null || active()) return;
        Component hint = Component.literal("A Discord DM. Only you can see it.\nClick to answer");
        Component line = Component.literal("DM ").withStyle(s -> s.withColor(0x8C96FF).withBold(true))
                .append(Component.literal(p.name).withStyle(s -> s.withColor(ChatFormatting.WHITE).withBold(false)))
                .append(Component.literal(" \u00bb " + Emojis.asNames(parse(m).body).replace('\n', ' ')).withStyle(s -> s.withColor(0xC9CDD6).withBold(false)))
                .withStyle(s -> s.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hint))
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/qr dms " + p.id)));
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
            if (active() && chosen == p.id && input.getValue().isEmpty()) {
                for (Message m : p.messages) if (quoteOf(m).equals(quote)) answering = m;
            }
        }
        if (active() && chosen == p.id && input.getValue().isEmpty()) input.setValue(text);
        else drafts.putIfAbsent(p.id, text);
    }

    /** A GIF from the picker, or what was typed. */
    static void send(String text) {
        text = text.strip();
        Person p = person();
        if (text.isEmpty()) return;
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
        else if (text.startsWith("/")) DiscordDms.problem = "Commands only work in the Server tab.";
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
        int mid = 2 + w() / 2, y = top() + Math.max(8, h() / 2 - 62);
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

    private static void drawTab(GuiGraphics g, String label, int x, int w, boolean on, boolean lit, boolean news) {
        Theme t = GuiStyle.theme;
        GuiStyle.box(g, x, tabY(), w, TAB_H, on ? t.accent : t.panel, on ? t.accent : t.panel, on ? t.accent : news ? GuiStyle.DANGER : t.line);
        g.drawString(font(), label, x + 5, tabY() + 3, on ? t.onAccent : lit ? t.accent : GuiStyle.TEXT, false);
    }

    private static void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 285f);
        int dmsX = 3 + serverW(), dmsW = font().width(dmsLabel()) + 10;
        drawTab(g, "Server", 2, serverW(), !open, inside(mouseX, mouseY, 2, tabY(), serverW(), TAB_H), false);
        drawTab(g, dmsLabel(), dmsX, dmsW, open, inside(mouseX, mouseY, dmsX, tabY(), dmsW, TAB_H), DiscordDms.unread() > 0);
        if (open) {
            Theme t = GuiStyle.theme;
            GuiStyle.box(g, 2, top(), w(), h(), t.panel, t.panel, t.line);
            if (DiscordDms.state == State.CONNECTED) {
                g.fill(2 + PEOPLE, top() + 1, 3 + PEOPLE, top() + h() - 1, t.line);
                hovered = null;
                if (voice) drawVoice(g, mouseX, mouseY);
                else {
                    drawPeople(g, mouseX, mouseY);
                    drawMessages(g, mouseX, mouseY);
                }
                drawTools(g, mouseX, mouseY, partialTick);
                drawFoot(g, mouseX, mouseY, partialTick);
            } else drawSetup(g, mouseX, mouseY, partialTick);
            if (answering != null) drawAnswering(g, mouseX, mouseY);
            if (input.getValue().isEmpty()) g.drawString(font(), hint(), 9, screen.height - 12, GuiStyle.DISABLED_TEXT, false);
        }
        g.pose().popPose();
    }

    private static String hint() {
        Person p = person();
        if (DiscordDms.state == State.LOGGED_OUT && DiscordDms.app().isEmpty()) return "Application ID";
        return DiscordDms.state != State.CONNECTED || voice ? "" : p == null ? "Choose someone first" : "Message " + p.name + " on Discord";
    }

    private static int listTop() {
        return top() + 1 + (voice ? TOOLS / 2 : TOOLS);
    }

    private static int peopleRoom() {
        return top() + h() - FOOT - 1 - listTop();
    }

    /** Everyone who fits the search and the filter. */
    private static List<Person> shown() {
        String text = find == null ? "" : find.getValue().strip().toLowerCase(Locale.ROOT);
        return DiscordDms.sorted.stream().filter(p -> (!onlineOnly || p.isOnline()) && p.name.toLowerCase(Locale.ROOT).contains(text)).toList();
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
        g.fill(x - 1, y, x + 6, y + 5, around);
        g.fill(x, y - 1, x + 5, y + 6, around);
        g.fill(x, y + 1, x + 5, y + 4, color);
        g.fill(x + 1, y, x + 4, y + 5, color);
    }

    private static void small(GuiGraphics g, String text, int x, int y, int room, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(0.75f, 0.75f, 1f);
        g.drawString(font(), GuiStyle.ellipsize(font(), text, (int) (room / 0.75f)), 0, 0, color, false);
        g.pose().popPose();
    }

    private static void switchTo(boolean toVoice) {
        voice = toVoice;
        peopleScroll = scroll = 0;
        finding = false;
        answering = deleting = null;
    }

    /** Friends or voice, the search and the filter. */
    private static void drawTools(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Theme t = GuiStyle.theme;
        int y = top() + 1, half = PEOPLE / 2;
        for (int i = 0; i < 2; i++) {
            boolean on = voice == (i == 1), lit = inside(mouseX, mouseY, 3 + i * half, y, half - 1, 15);
            String label = i == 0 ? "Friends" : "Voice";
            g.drawString(font(), label, 3 + i * half + (half - font().width(label)) / 2, y + 4, on ? t.accent : lit ? GuiStyle.TEXT : GuiStyle.SUBTEXT, false);
            if (on) g.fill(5 + i * half, y + 14, 1 + (i + 1) * half, y + 15, t.accent);
        }
        if (voice) return;
        y += 17;
        long online = DiscordDms.sorted.stream().filter(Person::isOnline).count();
        int onlineW = onlineWidth(online), findW = PEOPLE - onlineW - 7;
        GuiStyle.box(g, 5, y, findW, 13, t.button, t.button, finding ? t.accent : t.line);
        find.setX(8);
        find.setY(y + 3);
        find.setWidth(findW - 6);
        find.setFocused(finding);
        find.render(g, mouseX, mouseY, partialTick);
        if (!finding && find.getValue().isEmpty()) g.drawString(font(), "Search", 8, y + 3, GuiStyle.DISABLED_TEXT, false);
        int x = 1 + PEOPLE - onlineW;
        boolean lit = inside(mouseX, mouseY, x, y, onlineW, 13);
        GuiStyle.box(g, x, y, onlineW, 13, onlineOnly ? GuiStyle.mix(t.panel, t.accent, 0.25f) : t.button, onlineOnly ? GuiStyle.mix(t.panel, t.accent, 0.25f) : t.button, onlineOnly || lit ? t.accent : t.line);
        dot(g, x + 4, y + 4, 0xFF23A55A, onlineOnly ? GuiStyle.mix(t.panel, t.accent, 0.25f) : t.button);
        g.drawString(font(), Long.toString(online), x + 12, y + 3, GuiStyle.TEXT, false);
        if (lit) g.renderTooltip(font(), Component.literal(onlineOnly ? "Show everyone" : "Only show who's online"), mouseX, mouseY);
    }

    private static int onlineWidth(long online) {
        return 16 + font().width(Long.toString(online));
    }

    private static boolean clickedTools(double mx, double my) {
        int y = top() + 1;
        finding = false;
        if (mx >= 2 + PEOPLE) return false;
        if (my < y + 15) {
            boolean toVoice = mx >= 3 + PEOPLE / 2;
            if (toVoice != voice) switchTo(toVoice);
        } else if (!voice && my < y + TOOLS - 1) {
            int onlineW = onlineWidth(DiscordDms.sorted.stream().filter(Person::isOnline).count());
            if (mx >= 1 + PEOPLE - onlineW) {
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

    private static void drawFoot(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int foot = top() + h() - 15;
        profile.setPosition(4, foot);
        profile.setWidth(54);
        profile.set("Icon: " + (GuiStyle.gameIcon ? "On" : "Off"), FlatButton.Style.PLAIN, true);
        leave.setPosition(59, foot);
        leave.setWidth(PEOPLE - 59);
        profile.render(g, mouseX, mouseY, partialTick);
        leave.render(g, mouseX, mouseY, partialTick);
        if (profile.isMouseOver(mouseX, mouseY)) g.renderTooltip(font(), Component.literal("Show that you're playing on your Discord profile"), mouseX, mouseY);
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
            int y = y0 + i * 15 - peopleScroll;
            boolean on = server == DiscordVoice.chosen, lit = inside(mouseX, mouseY, 3, y, PEOPLE - 1, 15) && mouseY >= y0 && mouseY < y0 + room;
            if (on || lit) g.fill(3, y, 2 + PEOPLE, y + 15, on ? t.button : GuiStyle.mix(t.panel, t.button, 0.5f));
            g.drawString(font(), GuiStyle.ellipsize(font(), Emojis.asNames(server.name()), PEOPLE - 12), 8, y + 4, on ? GuiStyle.TEXT : GuiStyle.SUBTEXT, false);
        }
        g.disableScissor();

        int x = 2 + PEOPLE + 7, right = 2 + w() - 6, end = top() + h() - 3;
        String title = DiscordVoice.in != 0L ? "In " + Emojis.asNames(DiscordVoice.inName) : DiscordVoice.chosen == null ? "Voice channels" : Emojis.asNames(DiscordVoice.chosen.name());
        g.drawString(font(), GuiStyle.ellipsize(font(), title, right - x - 50), x, top() + 5, DiscordVoice.in != 0L ? 0xFF23A55A : GuiStyle.TEXT, false);
        if (DiscordVoice.in != 0L) {
            boolean lit = inside(mouseX, mouseY, right - 40, top() + 2, 40, 12);
            g.drawString(font(), "Leave", right - font().width("Leave"), top() + 5, lit ? GuiStyle.TEXT : GuiStyle.DANGER, false);
        }
        g.fill(3 + PEOPLE, top() + HEAD - 1, 1 + w(), top() + HEAD, t.line);
        if (!DiscordVoice.problem.isEmpty()) {
            List<FormattedCharSequence> why = font().split(Component.literal(DiscordVoice.problem), right - x);
            end -= why.size() * LINE + 2;
            for (int i = 0; i < why.size(); i++) g.drawString(font(), why.get(i), x, end + 2 + i * LINE, GuiStyle.DANGER, false);
        } else if (DiscordVoice.channels.isEmpty()) g.drawCenteredString(font(), DiscordVoice.note, (x + right) / 2, top() + h() / 2 - 4, GuiStyle.SUBTEXT);
        int first = top() + HEAD + 2;
        scroll = Mth.clamp(scroll, 0, Math.max(0, DiscordVoice.channels.stream().mapToInt(ChatDms::channelHeight).sum() - (end - first)));
        g.enableScissor(3 + PEOPLE, first, 1 + w(), end);
        int y = first - scroll;
        for (DiscordVoice.Channel c : DiscordVoice.channels) {
            boolean here = c.id == DiscordVoice.in, lit = mouseY >= first && mouseY < end && inside(mouseX, mouseY, right - 32, y + 2, 32, 13);
            g.drawString(font(), GuiStyle.ellipsize(font(), Emojis.asNames(c.name), right - x - 40), x, y + 5, here ? 0xFF23A55A : GuiStyle.TEXT, false);
            if (!here) {
                GuiStyle.box(g, right - 32, y + 2, 32, 13, lit ? t.accent : t.button, lit ? t.accent : t.button, t.line);
                g.drawCenteredString(font(), "Join", right - 16, y + 5, GuiStyle.TEXT);
            }
            if (!c.people.isEmpty()) small(g, Emojis.asNames(String.join(", ", c.people)), x + 4, y + 16, right - x - 8, GuiStyle.SUBTEXT);
            y += channelHeight(c);
        }
        g.disableScissor();
    }

    private static void clickedVoice(double mx, double my) {
        int y0 = listTop(), right = 2 + w() - 6, first = top() + HEAD + 2;
        if (mx < 2 + PEOPLE) {
            int i = (int) ((my - y0 + peopleScroll) / 15);
            if (my < y0 || my >= y0 + peopleRoom() || i >= DiscordVoice.servers.size()) return;
            scroll = 0;
            DiscordVoice.choose(DiscordVoice.servers.get(i));
            ChatPicker.click();
            return;
        }
        if (DiscordVoice.in != 0L && inside(mx, my, right - 40, top() + 2, 40, 12)) {
            DiscordVoice.leave();
            ChatPicker.click();
            return;
        }
        int y = first - scroll;
        for (DiscordVoice.Channel c : DiscordVoice.channels) {
            if (my >= first && c.id != DiscordVoice.in && inside(mx, my, right - 32, y + 2, 32, 13)) {
                DiscordVoice.join(c);
                ChatPicker.click();
                return;
            }
            y += channelHeight(c);
        }
    }

    private static void avatar(GuiGraphics g, Person p, int x, int y, int size) {
        CoverArt.request(p.avatar);
        var picture = p.avatar.isEmpty() ? null : CoverArt.get(p.avatar);
        if (picture != null) g.blit(picture, x, y, size, size, 0f, 0f, size, size, size, size);
        else GuiStyle.initial(g, p.name, x, y, size);
    }

    private static void drawPeople(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        int y0 = listTop(), room = peopleRoom();
        List<Person> list = shown();
        peopleScroll = Mth.clamp(peopleScroll, 0, Math.max(0, list.size() * ROW - room));
        g.enableScissor(3, y0, 2 + PEOPLE, y0 + room);
        for (int i = peopleScroll / ROW; i < list.size() && i * ROW - peopleScroll < room; i++) {
            Person p = list.get(i);
            int y = y0 + i * ROW - peopleScroll;
            boolean on = p.id == chosen, lit = inside(mouseX, mouseY, 3, y, PEOPLE - 1, ROW) && mouseY >= y0 && mouseY < y0 + room;
            if (on || lit) g.fill(3, y, 2 + PEOPLE, y + ROW, on ? t.button : GuiStyle.mix(t.panel, t.button, 0.5f));
            if (on) g.fill(3, y, 4, y + ROW, t.accent);
            int back = on ? t.button : lit ? GuiStyle.mix(t.panel, t.button, 0.5f) : t.panel;
            avatar(g, p, 7, y + 2, 16);
            dot(g, 19, y + 14, statusColor(p), back);
            g.drawString(font(), GuiStyle.ellipsize(font(), Emojis.asNames(p.name), PEOPLE - 32 - (p.unread > 0 ? 8 : 0)), 29, y + 3,
                    on || p.unread > 0 ? GuiStyle.TEXT : GuiStyle.SUBTEXT, false);
            small(g, statusText(p), 29, y + 12, PEOPLE - 32, p.isOnline() && !p.game.isEmpty() ? 0xFF23A55A : GuiStyle.DISABLED_TEXT);
            if (p.unread > 0) g.fill(PEOPLE - 6, y + 8, PEOPLE - 2, y + 12, GuiStyle.DANGER);
        }
        g.disableScissor();
        if (list.isEmpty()) g.drawString(font(), DiscordDms.sorted.isEmpty() ? "No friends yet" : "Nobody found", 8, y0 + 5, GuiStyle.SUBTEXT, false);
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
        String s = parse(m).body.replaceAll("\\s+", " ").strip();
        return s.length() <= QUOTE ? s : s.substring(0, s.offsetByCodePoints(0, Math.min(QUOTE - 3, s.codePointCount(0, s.length())))).strip() + "...";
    }

    private static List<Block> blocks(Person p, int width) {
        String key = p.id + " " + width + " " + DiscordDms.version + " " + GuiStyle.picturesWanted();
        if (key.equals(blocksFor)) return blocks;
        SimpleDateFormat time = new SimpleDateFormat("h:mm a", Locale.ENGLISH), day = new SimpleDateFormat("EEE h:mm a", Locale.ENGLISH), date = new SimpleDateFormat("yyyyMMdd");
        String today = date.format(new Date());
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
            boolean first = before == null || before.mine() != m.mine() || m.at() - before.at() > TOGETHER_MS || !parsed.quote.isEmpty();
            Date at = new Date(m.at());
            Message about = answers.get(m.id());
            List<FormattedCharSequence> text = font().split(ChatMedia.withEmojis(Component.literal(GuiStyle.picturesWanted() ? parsed.body : Emojis.asNames(parsed.body))), width - INDENT);
            int height = text.size() * LINE + (first ? 16 : 0) + (parsed.quote.isEmpty() ? 0 : LINE);
            out.add(new Block(m, parsed, first, (date.format(at).equals(today) ? time : day).format(at),
                    parsed.quote.isEmpty() ? "" : (about == null ? "" : about.name() + ": ") + parsed.quote, text, height));
            before = m;
        }
        blocksFor = key;
        return blocks = out;
    }

    private static void drawText(GuiGraphics g, FormattedCharSequence line, int x, int y) {
        g.drawString(font(), line, x, y, GuiStyle.TEXT, false);
        float[] at = {x};
        line.accept((i, style, codePoint) -> {
            if (ChatMedia.isEmoji(style, codePoint)) ChatMedia.drawEmoji(g, style, Math.round(at[0]), y);
            at[0] += font().getSplitter().stringWidth(FormattedCharSequence.codepoint(codePoint, style));
            return true;
        });
    }

    private static void drawBlock(GuiGraphics g, Block b, Person p, int x, int y) {
        Theme t = GuiStyle.theme;
        int left = x + INDENT;
        if (b.first) y += 4;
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
            avatar(g, b.message.mine() ? DiscordDms.self : p, x, y, FACE);
            String name = Emojis.asNames(b.message.name());
            g.drawString(font(), name, left, y, b.message.mine() ? t.accent : 0xFF8C96FF, false);
            g.drawString(font(), b.time, left + font().width(name) + 5, y, GuiStyle.DISABLED_TEXT, false);
            y += 12;
        }
        for (FormattedCharSequence line : b.text) {
            drawText(g, line, left, y);
            y += LINE;
        }
    }

    /** Calls {@code each} for everything in view, with the top of it. */
    private static void place(List<Block> all, int y0, int end, BiConsumer<Block, Integer> each) {
        int total = all.stream().mapToInt(Block::height).sum(), y = total < end - y0 ? y0 : end - total + scroll;
        for (Block b : all) {
            if (y + b.height > y0 && y < end) each.accept(b, y);
            y += b.height;
        }
    }

    private static void drawMessages(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        int x = 2 + PEOPLE + 7, right = 2 + w() - 6, y0 = top() + HEAD + 1, bottom = top() + h() - 3;
        Person p = person();
        hovered = null;
        if (!DiscordDms.problem.isEmpty()) {
            List<FormattedCharSequence> why = font().split(Component.literal(DiscordDms.problem), right - x);
            bottom -= why.size() * LINE + 2;
            for (int i = 0; i < why.size(); i++) g.drawString(font(), why.get(i), x, bottom + 2 + i * LINE, GuiStyle.DANGER, false);
        }
        if (p == null) {
            g.drawCenteredString(font(), "Click someone to chat", (x + right) / 2, top() + h() / 2 - 4, GuiStyle.SUBTEXT);
            return;
        }
        String name = GuiStyle.ellipsize(font(), Emojis.asNames(p.name), (right - x) * 2 / 3);
        g.drawString(font(), name, x, top() + 5, GuiStyle.TEXT, false);
        int after = x + font().width(name) + 7;
        dot(g, after, top() + 6, statusColor(p), t.panel);
        small(g, statusText(p), after + 9, top() + 6, right - after - 9, GuiStyle.SUBTEXT);
        g.fill(3 + PEOPLE, top() + HEAD - 1, 1 + w(), top() + HEAD, t.line);
        int end = bottom;
        List<Block> all = blocks(p, right - x);
        scroll = Mth.clamp(scroll, 0, Math.max(0, all.stream().mapToInt(Block::height).sum() - (end - y0)));
        if (all.isEmpty()) {
            String note = p.note.isEmpty() ? "Loading..." : p.note;
            List<FormattedCharSequence> split = font().split(Component.literal(note), right - x);
            for (int i = 0; i < split.size(); i++) g.drawString(font(), split.get(i), x, y0 + 4 + i * LINE, GuiStyle.SUBTEXT, false);
            return;
        }
        boolean free = !ChatPicker.covers(mouseX, mouseY) && mouseX > 2 + PEOPLE && mouseX < 1 + w() && mouseY >= y0 && mouseY < end;
        g.enableScissor(3 + PEOPLE, y0, 1 + w(), end);
        place(all, y0, end, (b, y) -> {
            if (free && mouseY >= y && mouseY < y + b.height) {
                hovered = b;
                buttonsX = right + 3 - BUTTON * (b.message.mine() ? 3 : 2);
                buttonsY = Mth.clamp(y, y0, end - BUTTON);
                g.fill(3 + PEOPLE, y + (b.first ? 2 : 0), 1 + w(), y + b.height, 0x12FFFFFF);
            }
            drawBlock(g, b, p, x, y);
        });
        g.disableScissor();
        if (hovered == null || hovered.message != deleting) deleting = null;
        if (hovered != null) drawButtons(g, mouseX, mouseY);
    }

    private static final String SURE = "Click to delete";
    private static final String[] BIN = {"...XXX...", "XXXXXXXXX", ".........", ".XXXXXXX.", ".X.X.X.X.", ".X.X.X.X.", ".X.X.X.X.", ".X.X.X.X.", ".XXXXXXX."};

    private static void drawButtons(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        int n = hovered.message.mine() ? 3 : 2, on = inside(mouseX, mouseY, buttonsX, buttonsY, n * BUTTON, BUTTON) ? (mouseX - buttonsX) / BUTTON : -1;
        GuiStyle.box(g, buttonsX, buttonsY, n * BUTTON, BUTTON, t.panel, t.panel, t.line);
        if (on >= 0) g.fill(buttonsX + on * BUTTON + 1, buttonsY + 1, buttonsX + (on + 1) * BUTTON - 1, buttonsY + BUTTON - 1, t.button);
        ChatActions.arrow(g, buttonsX + 2, buttonsY + 3, on == 0 ? t.accent : GuiStyle.TEXT);
        ChatActions.face(g, buttonsX + BUTTON + 2, buttonsY + 2, on == 1 ? t.accent : GuiStyle.TEXT);
        if (n == 3) ChatActions.pixels(g, BIN, buttonsX + 2 * BUTTON + 2, buttonsY + 2, on == 2 ? GuiStyle.DANGER : GuiStyle.TEXT);
        if (deleting != null) {
            int w = font().width(SURE) + 10, x = buttonsX + n * BUTTON - w;
            GuiStyle.box(g, x, buttonsY, w, BUTTON, GuiStyle.DANGER, GuiStyle.DANGER, GuiStyle.DANGER);
            g.drawString(font(), SURE, x + 5, buttonsY + 3, 0xFFFFFFFF, false);
        } else if (on >= 0) g.renderTooltip(font(), Component.literal(on == 0 ? "Reply" : on == 1 ? "React (opens it in Discord)" : "Delete for both of you"), mouseX, mouseY);
    }

    private static void drawAnswering(GuiGraphics g, int mouseX, int mouseY) {
        int left = tabsRight(), right = 2 + w();
        GuiStyle.box(g, left, tabY(), right - left, TAB_H, GuiStyle.theme.panel, GuiStyle.theme.panel, GuiStyle.theme.line);
        g.fill(left, tabY(), left + 2, tabY() + TAB_H, GuiStyle.theme.accent);
        String who = "Replying to " + Emojis.asNames(answering.name()) + ": ";
        g.drawString(font(), GuiStyle.ellipsize(font(), who + Emojis.asNames(quoteOf(answering)), right - left - 24), left + 6, tabY() + 3, GuiStyle.SUBTEXT, false);
        g.drawString(font(), "x", right - 10, tabY() + 2, inside(mouseX, mouseY, right - 15, tabY(), 15, TAB_H) ? GuiStyle.DANGER : GuiStyle.TEXT, false);
    }

    private static boolean clickedMessages(double mx, double my, int button) {
        Block b = hovered;
        Person p = person();
        if (b == null || p == null) return false;
        if (button == LEFT && deleting == b.message && inside(mx, my, buttonsX + BUTTON * 3 - font().width(SURE) - 10, buttonsY, font().width(SURE) + 10, BUTTON)) {
            DiscordDms.delete(p, b.message);
            deleting = null;
            ChatPicker.click();
            return true;
        }
        if (button == LEFT && inside(mx, my, buttonsX, buttonsY, BUTTON * (b.message.mine() ? 3 : 2), BUTTON)) {
            ChatPicker.click();
            int which = (int) ((mx - buttonsX) / BUTTON);
            if (which == 0) answering = b.message;
            else if (which == 1) DiscordDms.openInDiscord(b.message);
            else deleting = b.message;
            return true;
        }
        deleting = null;
        if (button == 1) answering = b.message;
        return true;
    }

    // ---- With the chat open ----

    private static boolean clicked(double mx, double my, int button) {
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
        if (open && answering != null && button == LEFT && inside(mx, my, 2 + w() - 15, tabY(), 15, TAB_H)) {
            answering = null;
            ChatPicker.click();
            return true;
        }
        if (!onPanel(mx, my)) return false;
        if (DiscordDms.state != State.CONNECTED) {
            if (!main.mouseClicked(mx, my, button)) second.mouseClicked(mx, my, button);
            return true;
        }
        finding = false;
        if (profile.mouseClicked(mx, my, button) || leave.mouseClicked(mx, my, button)) return true;
        if (button == LEFT && clickedTools(mx, my)) return true;
        if (voice) {
            if (button == LEFT) clickedVoice(mx, my);
            return true;
        }
        if (mx >= 2 + PEOPLE) {
            clickedMessages(mx, my, button);
            return true;
        }
        List<Person> list = shown();
        int y0 = listTop(), i = (int) ((my - y0 + peopleScroll) / ROW);
        if (button == LEFT && mx < 2 + PEOPLE && my >= y0 && my < y0 + peopleRoom() && i < list.size()) {
            DiscordDms.problem = "";
            go(true, list.get(i).id);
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
        if (startHere) voice = false;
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
        if (clicked(event.getMouseX(), event.getMouseY(), event.getButton())) event.setCanceled(true);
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
        if (active() && event.getKeyCode() == ESCAPE && answering != null) {
            answering = null;
            event.setCanceled(true);
            return;
        }
        if (!active() || event.getKeyCode() != ENTER && event.getKeyCode() != ENTER_PAD) return;
        event.setCanceled(true);
        send(input.getValue());
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onType(ScreenEvent.CharacterTyped.Pre event) {
        if (!active() || !finding) return;
        find.charTyped(event.getCodePoint(), event.getModifiers());
        event.setCanceled(true);
    }

    /** In case another mod sends the message itself. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onSend(ClientChatEvent event) {
        if (!active()) return;
        event.setCanceled(true);
        send(event.getMessage());
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || screen == null || Minecraft.getInstance().screen == screen) return;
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
