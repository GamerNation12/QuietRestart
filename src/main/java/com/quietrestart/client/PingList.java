package com.quietrestart.client;

import com.quietrestart.Mentions;
import com.quietrestart.QuietRestart;
import com.quietrestart.network.C2SPeoplePacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CPeoplePacket;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The people to choose from after typing "@" in the chat, and what happens when someone writes this player's name. */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class PingList {
    private static final int ROW = 12, MAX_ROWS = 7, MIN_W = 110, MAX_W = 220, MINE = 0xFFC83D;
    private static final int ENTER = 257, ENTER_PAD = 335, ESCAPE = 256, TAB = 258, DOWN = 264, UP = 265;
    private static final long ASK_AFTER_MS = 180L;
    /** Names on Discord may have spaces, but after two of them it's just a sentence. */
    private static final Pattern TYPING = Pattern.compile("(?<![\\w@])@([^\\s@][^\\s@]*(?: [^\\s@]*){0,2})?$");

    private record Row(String insert, String name, String detail, String avatar, boolean inGame) {}

    private static EditBox input = null;
    private static ChatScreen screen = null;
    private static List<Row> rows = List.of();
    private static int chosen = 0, x, y, w, start = -1, lastX, lastY;
    /** What the list is for, what was closed with Escape, and what the server answered. */
    private static String query = null, closed = null, asked = null;
    private static long askAt = 0L;
    private static S2CPeoplePacket answer = null;

    private PingList() {}

    static void reset() {
        answer = null;
        query = closed = asked = null;
        rows = List.of();
    }

    static void onPeople(S2CPeoplePacket packet) {
        answer = packet;
        if (query != null) fill();
    }

    /** What is being typed after an "@", or null. */
    private static String typing() {
        if (input == null || !input.isFocused() || ChatDms.active()) return null;
        String before = input.getValue().substring(0, Math.min(input.getCursorPosition(), input.getValue().length()));
        if (before.startsWith("/")) return null; // "@" means something else in commands
        Matcher m = TYPING.matcher(before);
        if (!m.find()) return null;
        start = m.start();
        String q = m.group(1) == null ? "" : m.group(1);
        return q.length() > Mentions.MAX_QUERY ? null : q;
    }

    private static void update() {
        String now = typing();
        if (now == null) {
            query = closed = null;
            rows = List.of();
            return;
        }
        if (!now.equals(query)) {
            query = now;
            chosen = 0;
            askAt = Util.getMillis() + ASK_AFTER_MS;
            fill();
        }
        if (askAt > 0L && Util.getMillis() >= askAt) {
            askAt = 0L;
            if (!query.equals(asked) || answer == null) ModNetwork.CHANNEL.sendToServer(new C2SPeoplePacket(query));
            asked = query;
        }
    }

    private static boolean starts(String name) {
        return name.toLowerCase(Locale.ROOT).startsWith(query.toLowerCase(Locale.ROOT));
    }

    private static void fill() {
        List<Row> out = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) mc.getConnection().getOnlinePlayers().stream().map(p -> p.getProfile().getName()).filter(PingList::starts)
                .filter(n -> !n.equals(mc.getUser().getName())).sorted(String.CASE_INSENSITIVE_ORDER).limit(MAX_ROWS - 3)
                .forEach(n -> out.add(new Row(n, n, "In game", "", true)));
        if (answer != null) for (S2CPeoplePacket.Person p : answer.people()) {
            if (out.size() == MAX_ROWS) break;
            if (!starts(p.name()) && !starts(p.user()) || out.stream().anyMatch(r -> r.insert.equalsIgnoreCase(p.insert()))) continue;
            CoverArt.request(p.avatar());
            out.add(new Row(p.insert(), p.name(), p.user(), p.avatar(), false));
        }
        rows = out;
        chosen = Math.min(chosen, Math.max(0, out.size() - 1));
    }

    private static boolean isOpen() {
        return query != null && !query.equals(closed) && !rows.isEmpty();
    }

    private static void choose(Row r) {
        String all = input.getValue(), name = "@" + r.insert + " ";
        int end = input.getCursorPosition();
        if (all.length() - (end - start) + name.length() > 256) return;
        input.setCursorPosition(end);
        input.setHighlightPos(start);
        input.insertText(name);
        query = null;
        rows = List.of();
    }

    private static void draw(GuiGraphics g, int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        w = MIN_W;
        for (Row r : rows) w = Math.max(w, 30 + font.width(r.name) + font.width(r.detail));
        w = Math.min(MAX_W, w);
        int h = rows.size() * ROW + 4;
        x = Math.max(2, Math.min(screen.width - w - 2, 4 + font.width(input.getValue().substring(0, Math.min(start, input.getValue().length())))));
        y = screen.height - 17 - h;
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 320f);
        GuiStyle.box(g, x, y, w, h, GuiStyle.theme.panel, GuiStyle.theme.panel, GuiStyle.theme.line);
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int top = y + 2 + i * ROW;
            if ((mouseX != lastX || mouseY != lastY) && mouseX >= x && mouseX < x + w && mouseY >= top && mouseY < top + ROW) chosen = i;
        }
        lastX = mouseX; // a mouse that just lies there doesn't get in the way of the arrow keys
        lastY = mouseY;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int top = y + 2 + i * ROW;
            if (i == chosen) g.fill(x + 1, top, x + w - 1, top + ROW, GuiStyle.theme.button);
            face(g, r, x + 5, top + 2);
            String detail = GuiStyle.ellipsize(font, r.detail, w - 30 - Math.min(font.width(r.name), w / 2));
            String name = GuiStyle.ellipsize(font, r.name, w - 30 - font.width(detail));
            g.drawString(font, name, x + 17, top + 2, i == chosen ? GuiStyle.theme.accent : GuiStyle.TEXT, false);
            g.drawString(font, detail, x + w - 5 - font.width(detail), top + 2, GuiStyle.SUBTEXT, false);
        }
        g.pose().popPose();
    }

    private static void face(GuiGraphics g, Row r, int x, int y) {
        if (r.inGame) {
            PlayerInfo info = Minecraft.getInstance().getConnection() == null ? null : Minecraft.getInstance().getConnection().getPlayerInfo(r.name);
            if (info != null) {
                PlayerFaceRenderer.draw(g, info.getSkinLocation(), x, y, 8, true, false);
                return;
            }
        } else {
            ResourceLocation picture = CoverArt.get(r.avatar);
            if (picture != null) {
                g.blit(picture, x, y, 8, 8, 0f, 0f, 1, 1, 1, 1);
                return;
            }
        }
        GuiStyle.initial(g, r.name, x, y, 8);
    }

    // ---- When it's about this player ----

    /** Makes this player's own name stand out in a message, and plays a sound. */
    static void ring() {
        if (GuiStyle.sounds && !quiet) Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BELL.value(), 1.4f));
    }

    /** While earlier messages come in. */
    static boolean quiet = false;

    static Component heard(String sender, Component message) {
        String me = "@" + Minecraft.getInstance().getUser().getName();
        boolean[] any = {false};
        MutableComponent out = Component.empty();
        message.visit((style, text) -> {
            boolean mine = text.equalsIgnoreCase(me) && style.getColor() != null && style.getColor().getValue() == Mentions.COLOR;
            any[0] |= mine;
            out.append(Component.literal(text).withStyle(mine ? style.withColor(TextColor.fromRgb(MINE)).withBold(true) : style));
            return Optional.empty();
        }, Style.EMPTY);
        if (!any[0]) return message;
        if (!Minecraft.getInstance().getUser().getName().equals(sender)) {
            ring();
            quiet = true; // once is enough if it's also an answer
        }
        return out;
    }

    // ---- Events. Before the picker and the game get them. ----

    @SubscribeEvent
    public static void onInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof ChatScreen chat)) return;
        screen = chat;
        input = QuietRestartClient.lastStatus == null || !GuiStyle.chatExtras() ? null
                : event.getListenersList().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElse(null);
        query = closed = null;
        rows = List.of();
    }

    @SubscribeEvent
    public static void onRender(ScreenEvent.Render.Post event) {
        if (event.getScreen() != screen || input == null) return;
        update();
        if (isOpen()) draw(event.getGuiGraphics(), event.getMouseX(), event.getMouseY());
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onClick(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getScreen() != screen || input == null || !isOpen()) return;
        double mx = event.getMouseX(), my = event.getMouseY();
        int row = (int) Math.floor((my - y - 2) / ROW);
        if (mx < x || mx >= x + w || row < 0 || row >= rows.size()) return;
        choose(rows.get(row));
        event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onKey(ScreenEvent.KeyPressed.Pre event) {
        if (event.getScreen() != screen || input == null) return;
        update(); // a fast typist is ahead of the last frame
        if (!isOpen()) return;
        switch (event.getKeyCode()) {
            case UP -> chosen = (chosen + rows.size() - 1) % rows.size();
            case DOWN -> chosen = (chosen + 1) % rows.size();
            case ESCAPE -> closed = query;
            case TAB -> choose(rows.get(chosen));
            case ENTER, ENTER_PAD -> {
                // A lone "@" or a whole name is already what they want to send.
                if (query.isEmpty() || rows.get(chosen).insert.equalsIgnoreCase(query)) return;
                choose(rows.get(chosen));
            }
            default -> {
                return;
            }
        }
        event.setCanceled(true);
    }
}
