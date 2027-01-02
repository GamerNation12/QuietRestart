package com.quietrestart.client;

import com.quietrestart.ChatNote;
import com.quietrestart.Emojis;
import com.quietrestart.QuietRestart;
import com.quietrestart.network.C2SChatActionPacket;
import com.quietrestart.network.C2SEditPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CEditPacket;
import com.quietrestart.network.S2CReactionsPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientChatEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Answers and reactions in the chat. What a message answers gets a small line above it, and its reactions a row
 * below. Both are spaces in the text that get painted over, like heads and pictures. Pointing at a message shows
 * two buttons.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class ChatActions {
    private static final String QUOTE = "quietrestart:quote:", REACTION = "quietrestart:reaction:";
    static final List<String> QUICK = List.of("\ud83d\udc4d", "\u2764\ufe0f", "\ud83d\ude02", "\ud83d\ude2e", "\ud83d\ude22", "\ud83c\udf89");
    private static final int SPACE = 4, KEEP = 300, ESCAPE = 256, BUTTON = 13, CELL = 16, GOLD = 0xFFFFC83D;
    private static final float SMALL = 0.75f;

    /** {@code body} is the message without the two extra lines. */
    private record Entry(ChatNote note, String name, String text, Component body) {}

    private static final Map<Long, Entry> entries = new LinkedHashMap<>();
    private static final Map<Long, List<S2CReactionsPacket.Reaction>> reactions = new LinkedHashMap<>();

    /** The buttons on a message, in order. */
    private enum Act {
        REPLY("Reply"), REACT("React"), EDIT("Edit"), DELETE("Delete for everyone");

        final String hint;

        Act(String hint) {
            this.hint = hint;
        }
    }

    static final String SURE = "Click to delete";
    static final String[] BIN = {"...XXX...", "XXXXXXXXX", ".........", ".XXXXXXX.", ".X.X.X.X.", ".X.X.X.X.", ".X.X.X.X.", ".X.X.X.X.", ".XXXXXXX."};
    static final String[] PEN = {"......XX.", ".....XXXX", "....X.XXX", "...X...X.", "..X...X..", ".X...X...", "XX..X....", "XXXX.....", "XXX......"};
    private static final int ENTER = 257, ENTER_PAD = 335, LENGTH = 256;

    private static ChatScreen screen = null;
    private static EditBox input = null;
    private static Entry answering = null, editing = null, deleting = null;
    /** What was being written when the editing began. */
    private static String before = "";
    /** The message whose row of quick emojis is open, and where that row is. */
    private static long choosing = 0L;
    private static int barX, barY;

    private ChatActions() {}

    static void reset() {
        entries.clear();
        reactions.clear();
        answering = editing = deleting = null;
        choosing = 0L;
    }

    private static <V> void trim(Map<Long, V> map) {
        while (map.size() > KEEP) map.remove(map.keySet().iterator().next());
    }

    // ---- Building the message ----

    static Component wrap(ChatNote note, String name, String text, Component body) {
        Entry e = new Entry(note, name, text, body);
        entries.put(note.id(), e);
        trim(entries);
        return build(e);
    }

    private static Component build(Entry e) {
        MutableComponent out = Component.empty().append(e.note.mark());
        ChatNote.Quote q = e.note.quote();
        if (q != null) out.append(room(quoteWidth(q), QUOTE + e.note.id(), Component.literal(q.name() + ": " + Emojis.asNames(q.text())))).append("\n");
        out.append(e.body);
        List<S2CReactionsPacket.Reaction> all = reactions.getOrDefault(e.note.id(), List.of());
        int line = 0, max = chatWidth();
        for (int i = 0; i < all.size(); i++) {
            S2CReactionsPacket.Reaction r = all.get(i);
            int w = spaces(pillWidth(r)) * SPACE;
            if (i == 0 || line + SPACE + w > max) {
                out.append("\n");
                line = 0;
            } else {
                out.append(" ");
                line += SPACE;
            }
            line += w;
            String more = r.count() > r.names().size() ? " and " + (r.count() - r.names().size()) + " more" : "";
            out.append(room(w, REACTION + e.note.id() + ":" + i, Component.literal(String.join(", ", r.names()) + more + "\n")
                    .append(Component.literal(r.mine() ? "Click to take yours off" : "Click to add yours").withStyle(net.minecraft.ChatFormatting.GRAY))));
        }
        return out;
    }

    private static int spaces(int width) {
        return (width + SPACE - 1) / SPACE;
    }

    private static Component room(int width, String key, MutableComponent hover) {
        return Component.literal(" ".repeat(spaces(width))).withStyle(Style.EMPTY.withHoverEvent(
                new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover.withStyle(s -> s.withInsertion(key)))));
    }

    private static int chatWidth() {
        ChatComponent chat = Minecraft.getInstance().gui.getChat();
        return (int) Math.floor(chat.getWidth() / chat.getScale()) - 2 * SPACE;
    }

    private static int quoteWidth(ChatNote.Quote q) {
        Font font = Minecraft.getInstance().font;
        return Math.min(chatWidth(), 14 + (int) Math.ceil(font.width(q.name() + ": " + Emojis.asNames(q.text())) * SMALL));
    }

    private static int pillWidth(S2CReactionsPacket.Reaction r) {
        Font font = Minecraft.getInstance().font;
        return (GuiStyle.showPictures() ? 14 : 6 + font.width(Emojis.asNames(r.emoji()))) + font.width(Integer.toString(r.count())) + 4;
    }

    static void onReactions(S2CReactionsPacket packet) {
        reactions.remove(packet.message());
        if (!packet.reactions().isEmpty()) reactions.put(packet.message(), packet.reactions());
        trim(reactions);
        Entry e = entries.get(packet.message());
        if (e == null) return;
        ChatPainter.replace(old -> {
            ChatNote note = ChatNote.find(old);
            return note != null && note.id() == packet.message() ? build(e) : old;
        });
    }

    static void onEdit(S2CEditPacket packet) {
        long id = packet.message();
        if (packet.now() == null) {
            if (editing != null && editing.note.id() == id) stopEditing();
            if (answering != null && answering.note.id() == id) answering = null;
            entries.remove(id);
            reactions.remove(id);
            ChatPainter.replace(old -> isNote(old, id) ? null : old);
        } else if (entries.containsKey(id)) {
            Component now = ChatHeads.again(packet.now());
            ChatPainter.replace(old -> isNote(old, id) ? now : old);
        }
    }

    private static boolean isNote(Component message, long id) {
        ChatNote note = ChatNote.find(message);
        return note != null && note.id() == id;
    }

    // ---- Changing a message ----

    /** Emojis by name where that turns back into the same thing. */
    static String editable(String text) {
        String names = Emojis.asNames(text);
        return Emojis.finish(names).equals(text) ? names : text;
    }

    private static List<Act> acts(Entry e) {
        Minecraft mc = Minecraft.getInstance();
        boolean mine = e.note.by() != null && mc.player != null && e.note.by().equals(mc.player.getUUID().toString());
        return !mine ? List.of(Act.REPLY, Act.REACT) : e.note.gif() ? List.of(Act.REPLY, Act.REACT, Act.DELETE) : List.of(Act.values());
    }

    private static void edit(Entry e) {
        if (editing == null) before = input.getValue();
        answering = null;
        editing = e;
        input.setValue(editable(e.text.endsWith(" (edited)") ? e.text.substring(0, e.text.length() - 9) : e.text));
    }

    /** Back to what was being written. */
    static void stopEditing() {
        if (editing == null) return;
        editing = null;
        if (input != null) input.setValue(before);
    }

    private static boolean sendEdit() {
        if (editing == null || ChatDms.active()) return false;
        String text = input.getValue().strip();
        if (!text.isEmpty()) ModNetwork.CHANNEL.sendToServer(new C2SEditPacket(editing.note.id(), text.length() > LENGTH ? text.substring(0, LENGTH) : text));
        stopEditing();
        return true;
    }

    /** The game lists its suggestions where these things are. */
    private static boolean typingCommand() {
        return editing == null && input != null && input.getValue().startsWith("/");
    }

    // ---- Painting over the spaces ----

    /** The part of a message that this space starts, or null. */
    static String key(Style style) {
        String id = ChatMedia.key(style, QUOTE);
        if (id != null) return QUOTE + id;
        id = ChatMedia.key(style, REACTION);
        return id == null ? null : REACTION + id;
    }

    static void drawPart(GuiGraphics g, String key, int x, int textY, int y, int lineH) {
        try {
            if (key.startsWith(QUOTE)) {
                Entry e = entries.get(Long.parseLong(key.substring(QUOTE.length())));
                if (e != null) drawQuote(g, e.note.quote(), x, textY, y, lineH);
            } else {
                S2CReactionsPacket.Reaction r = reaction(key);
                if (r != null) drawPill(g, r, x, textY);
            }
        } catch (NumberFormatException ignored) {
            // not from this mod
        }
    }

    private static S2CReactionsPacket.Reaction reaction(String key) {
        String[] parts = key.substring(REACTION.length()).split(":");
        List<S2CReactionsPacket.Reaction> all = reactions.getOrDefault(Long.parseLong(parts[0]), List.of());
        int i = Integer.parseInt(parts[1]);
        return i < all.size() ? all.get(i) : null;
    }

    private static void drawQuote(GuiGraphics g, ChatNote.Quote q, int x, int textY, int y, int lineH) {
        Font font = Minecraft.getInstance().font;
        boolean mine = isMe(q.player());
        g.fill(x + 3, textY + 3, x + 4, y + lineH, GuiStyle.DISABLED_TEXT); // an elbow down to the message
        g.fill(x + 3, textY + 3, x + 10, textY + 4, GuiStyle.DISABLED_TEXT);
        String name = q.name() + ": ", text = GuiStyle.ellipsize(font, Emojis.asNames(q.text()), (int) ((chatWidth() - 14) / SMALL) - font.width(name));
        g.pose().pushPose();
        g.pose().translate(x + 13, textY + 1, 0f);
        g.pose().scale(SMALL, SMALL, 1f);
        g.drawString(font, name, 0, 0, mine ? GOLD : GuiStyle.theme.accent, false);
        g.drawString(font, text, font.width(name), 0, GuiStyle.SUBTEXT, false);
        g.pose().popPose();
    }

    private static void drawPill(GuiGraphics g, S2CReactionsPacket.Reaction r, int x, int textY) {
        Font font = Minecraft.getInstance().font;
        int w = pillWidth(r), top = textY - 1, line = r.mine() ? GuiStyle.theme.accent : 0xFF4A505A;
        g.fill(x + 1, top, x + w - 1, top + 9, line);
        g.fill(x, top + 1, x + w, top + 8, line);
        g.fill(x + 1, top + 1, x + w - 1, top + 8, r.mine() ? GuiStyle.mix(0xFF1A1D22, GuiStyle.theme.accent, 0.25f) : 0xFF2A2E35);
        int after = x + 12;
        if (GuiStyle.showPictures()) emoji(g, r.emoji(), x + 3, top + 1, 7);
        else {
            String name = Emojis.asNames(r.emoji());
            g.drawString(font, name, x + 3, textY, GuiStyle.TEXT, false);
            after = x + 5 + font.width(name);
        }
        g.drawString(font, Integer.toString(r.count()), after, textY, GuiStyle.TEXT, false);
    }

    static void emoji(GuiGraphics g, String emoji, int x, int y, int size) {
        String still = "", url;
        if (emoji.matches("<a?:\\w{2,32}:\\d{15,21}>")) {
            still = "https://cdn.discordapp.com/emojis/" + emoji.substring(emoji.lastIndexOf(':') + 1, emoji.length() - 1) + ".png?size=48";
            url = emoji.startsWith("<a") ? still.replace(".png", ".gif") : still;
        } else {
            Emojis.Found f = emoji.isEmpty() ? null : Emojis.at(emoji, 0);
            if (f == null) return;
            url = ChatImages.EMOJIS + f.file() + ".png";
        }
        ChatImages.draw(g, url, still, 48, 48, x, y, size, size, 0, size);
    }

    static boolean isMe(String player) {
        return !player.isEmpty() && player.equalsIgnoreCase(Minecraft.getInstance().getUser().getName());
    }

    // ---- With the chat open ----

    /** The message under the mouse, if it can be answered. */
    private static Entry entryOf(ChatPainter.Hit hit) {
        ChatNote note = hit == null ? null : ChatNote.find(hit.message());
        return note == null ? null : entries.get(note.id());
    }

    private static int buttonsX(ChatPainter.Hit hit, int count) {
        return hit.right() - count * BUTTON - 1;
    }

    private static int buttonsY(ChatPainter.Hit hit) {
        return Math.max(0, hit.top() - 2);
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static int barWidth() {
        return (QUICK.size() + 1) * CELL + 4;
    }

    private static boolean onBar(double mx, double my) {
        return choosing != 0L && inside(mx, my, barX, barY, barWidth(), CELL + 4);
    }

    private static void draw(GuiGraphics g, int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 280f);
        ChatPainter.Hit hit = typingCommand() || ChatDms.active() || ChatPicker.covers(mouseX, mouseY) || onBar(mouseX, mouseY) ? null : ChatPainter.at(mouseX, mouseY);
        Entry under = entryOf(hit);
        if (under == null || deleting != null && deleting.note.id() != under.note.id()) deleting = null;
        if (under != null) {
            g.fill(hit.left(), hit.top(), hit.right(), hit.bottom(), 0x16FFFFFF);
            List<Act> acts = acts(under);
            int x = buttonsX(hit, acts.size()), y = buttonsY(hit), width = acts.size() * BUTTON;
            int on = inside(mouseX, mouseY, x, y, width, BUTTON) ? (mouseX - x) / BUTTON : -1;
            Round.box(g, x, y, width, BUTTON, 4, GuiStyle.theme.panel, GuiStyle.theme.line);
            if (on >= 0) Round.fill(g, x + on * BUTTON + 1, y + 1, BUTTON - 2, BUTTON - 2, 3, GuiStyle.theme.button);
            for (int i = 0; i < acts.size(); i++) drawAct(g, acts.get(i), x + i * BUTTON, y, i == on);
            if (deleting != null) {
                int w = font.width(SURE) + 10;
                Round.fill(g, x + width - w, y, w, BUTTON, 4, 0xFFDA373C);
                g.drawString(font, SURE, x + width - w + 5, y + 3, 0xFFFFFFFF, false);
            } else if (on >= 0) g.renderTooltip(font, Component.literal(acts.get(on).hint), mouseX, mouseY);
        }
        if (choosing != 0L) {
            GuiStyle.box(g, barX, barY, barWidth(), CELL + 4, GuiStyle.theme.panel, GuiStyle.theme.panel, GuiStyle.theme.accent);
            for (int i = 0; i <= QUICK.size(); i++) {
                int x = barX + 2 + i * CELL, y = barY + 2;
                boolean over = inside(mouseX, mouseY, x, y, CELL, CELL);
                if (over) g.fill(x, y, x + CELL, y + CELL, GuiStyle.theme.button);
                if (i < QUICK.size()) emoji(g, QUICK.get(i), x + (over ? 1 : 2), y + (over ? 1 : 2), over ? 14 : 12);
                else {
                    g.fill(x + 4, y + 7, x + 12, y + 9, over ? GuiStyle.theme.accent : GuiStyle.TEXT);
                    g.fill(x + 7, y + 4, x + 9, y + 12, over ? GuiStyle.theme.accent : GuiStyle.TEXT);
                }
            }
        }
        Entry about = editing != null ? editing : answering;
        if (about != null && !ChatDms.active() && !typingCommand()) {
            int y = bannerY(), left = ChatDms.tabsRight(), right = bannerRight();
            GuiStyle.box(g, left, y, right - left, 13, GuiStyle.theme.panel, GuiStyle.theme.panel, GuiStyle.theme.line);
            g.fill(left, y, left + 2, y + 13, GuiStyle.theme.accent);
            String start = editing != null ? "Editing" : "Replying to ", name = editing != null ? "" : about.name, text = Emojis.asNames(about.text);
            g.drawString(font, start, left + 6, y + 3, GuiStyle.SUBTEXT, false);
            int x = left + 6 + font.width(start);
            g.drawString(font, name, x, y + 3, GuiStyle.theme.accent, false);
            x += font.width(name) + 6;
            g.drawString(font, GuiStyle.ellipsize(font, text, right - 18 - x), x, y + 3, GuiStyle.SUBTEXT, false);
            g.drawString(font, "x", right - 10, y + 2, inside(mouseX, mouseY, right - 15, y, 15, 13) ? GuiStyle.DANGER : GuiStyle.TEXT, false);
        }
        g.pose().popPose();
    }

    private static void drawAct(GuiGraphics g, Act act, int x, int y, boolean on) {
        int color = !on ? GuiStyle.TEXT : act == Act.DELETE ? GuiStyle.DANGER : GuiStyle.theme.accent;
        switch (act) {
            case REPLY -> arrow(g, x + 2, y + 3, color);
            case REACT -> face(g, x + 2, y + 2, color);
            case EDIT -> pixels(g, PEN, x + 2, y + 2, color);
            case DELETE -> pixels(g, BIN, x + 2, y + 2, color);
        }
    }

    private static int bannerY() {
        return screen.height - 29;
    }

    private static int bannerRight() {
        return Math.min(screen.width - 2, 400);
    }

    static void arrow(GuiGraphics g, int x, int y, int color) {
        String[] rows = {"...X.....", "..XX.....", ".XXXXXX..", "..XX...X.", "...X....X", "........X", "........X"};
        pixels(g, rows, x, y, color);
    }

    static void face(GuiGraphics g, int x, int y, int color) {
        String[] rows = {"..XXXXX..", ".X.....X.", "X..X.X..X", "X..X.X..X", "X.......X", "X.X...X.X", "X..XXX..X", ".X.....X.", "..XXXXX.."};
        pixels(g, rows, x, y, color);
    }

    static void pixels(GuiGraphics g, String[] rows, int x, int y, int color) {
        for (int row = 0; row < rows.length; row++) {
            for (int i = 0; i < rows[row].length(); i++) if (rows[row].charAt(i) == 'X') g.fill(x + i, y + row, x + i + 1, y + row + 1, color);
        }
    }

    private static void answer(Entry e) {
        stopEditing();
        answering = e;
        choosing = 0L;
        ChatPicker.click();
    }

    /** {@code emoji} may also be a name like ":tada:". */
    static void react(long message, String emoji) {
        ModNetwork.CHANNEL.sendToServer(new C2SChatActionPacket(C2SChatActionPacket.Action.REACT, message, emoji));
        ChatPicker.click();
    }

    private static boolean clicked(double mx, double my, int button) {
        if (ChatDms.active() || typingCommand()) return false;
        if ((answering != null || editing != null) && button == 0 && inside(mx, my, bannerRight() - 15, bannerY(), 15, 13)) {
            answering = null;
            stopEditing();
            ChatPicker.click();
            return true;
        }
        if (onBar(mx, my)) {
            int i = (int) ((mx - barX - 2) / CELL);
            long message = choosing;
            choosing = 0L;
            if (i >= QUICK.size()) ChatPicker.chooseFor(message);
            else react(message, QUICK.get(Math.max(0, i)));
            return true;
        }
        choosing = 0L;
        ChatPainter.Hit hit = ChatPainter.at(mx, my);
        Entry e = entryOf(hit);
        if (e == null) return false;
        List<Act> acts = acts(e);
        int x = buttonsX(hit, acts.size()), y = buttonsY(hit), width = acts.size() * BUTTON, sure = Minecraft.getInstance().font.width(SURE) + 10;
        if (button == 0 && deleting != null && deleting.note.id() == e.note.id() && inside(mx, my, x + width - sure, y, sure, BUTTON)) {
            ModNetwork.CHANNEL.sendToServer(new C2SEditPacket(e.note.id(), ""));
            deleting = null;
            ChatPicker.click();
            return true;
        }
        deleting = null;
        if (button == 0 && inside(mx, my, x, y, width, BUTTON)) {
            switch (acts.get((int) ((mx - x) / BUTTON))) {
                case REPLY -> answer(e);
                case REACT -> {
                    ChatPicker.click();
                    choosing = e.note.id();
                    barX = Math.max(2, Math.min(screen.width - barWidth() - 2, x + width - barWidth()));
                    barY = Math.max(2, y - CELL - 5);
                }
                case EDIT -> {
                    ChatPicker.click();
                    edit(e);
                }
                case DELETE -> {
                    ChatPicker.click();
                    deleting = e;
                }
            }
            return true;
        }
        Style style = Minecraft.getInstance().gui.getChat().getClickedComponentStyleAt(mx, my);
        if (style == null) return false;
        String key = key(style);
        if (key != null && key.startsWith(REACTION) && button == 0) {
            S2CReactionsPacket.Reaction r = reaction(key);
            if (r != null) react(e.note.id(), r.emoji());
            return true;
        }
        if (button == 1 || button == 0 && style.getClickEvent() == null && !Screen.hasShiftDown()) {
            answer(e);
            return true;
        }
        return false;
    }

    /** Right before something is sent, so the server knows what it answers. */
    static void beforeSending() {
        if (answering == null) return;
        ModNetwork.CHANNEL.sendToServer(new C2SChatActionPacket(C2SChatActionPacket.Action.REPLY, answering.note.id(), ""));
        answering = null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onSend(ClientChatEvent event) {
        beforeSending();
    }

    @SubscribeEvent
    public static void onInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof ChatScreen chat)) return;
        if (!GuiStyle.chatExtras()) {
            screen = null;
            answering = editing = deleting = null;
            choosing = 0L;
            return;
        }
        if (screen != chat) answering = editing = deleting = null; // resizing keeps it
        choosing = 0L;
        screen = chat;
        input = event.getListenersList().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElse(null);
    }

    @SubscribeEvent
    public static void onRender(ScreenEvent.Render.Post event) {
        if (event.getScreen() == screen) draw(event.getGuiGraphics(), event.getMouseX(), event.getMouseY());
    }

    /** After the lists and the picker, which lie on top. */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onClick(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getScreen() == screen && clicked(event.getMouseX(), event.getMouseY(), event.getButton())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onKey(ScreenEvent.KeyPressed.Pre event) {
        if (event.getScreen() != screen || event.isCanceled()) return;
        if (event.getKeyCode() == ENTER || event.getKeyCode() == ENTER_PAD) {
            if (sendEdit()) event.setCanceled(true);
            return;
        }
        if (event.getKeyCode() != ESCAPE || answering == null && editing == null && choosing == 0L) return;
        if (choosing != 0L) choosing = 0L;
        else if (editing != null) stopEditing();
        else answering = null;
        event.setCanceled(true);
    }
}
