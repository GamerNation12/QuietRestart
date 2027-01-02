package com.quietrestart.client;

import com.google.gson.JsonObject;
import com.quietrestart.ChatPicture;
import com.quietrestart.Emojis;
import com.quietrestart.Picker;
import com.quietrestart.QuietRestart;
import com.quietrestart.network.C2SPickerPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CPickerPacket;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Two buttons next to the chat's text box, and the emoji and GIF picker they open. It sits on top of the chat
 * screen, which doesn't know about it: clicks and keys only get there if the picker doesn't want them.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class ChatPicker {
    private static final int W = 214, MAX_H = 200, PAD = 7, CELL = 20, COLUMNS = 10, TITLE = 14, ICON = 14, GAP = 4;
    private static final int TOP = 60, FOOT = 15, EMOJI_FOOT = 24, BUTTONS = 44, MAX_RECENT = 20, MAX_FAVORITES = 100, GOLD = 0xFFFFC83D;
    private static final int ENTER = 257, ENTER_PAD = 335, ESCAPE = 256;
    private static final long SEARCH_AFTER_MS = 450L, NO_REPLY_MS = 6_000L;
    private static final String PORTAL = "https://partner.klipy.com";
    private static final String RECENT = "Recent", OWN = "Discord", FAVORITES = "Favorites";
    private static final int FOLDER_H = 42, STAR = 13;

    /** {@code text} is what goes into the chat. */
    private record Item(String text, String name, List<String> names, String image, String still) {}

    /** A heading or a row of emojis. */
    private record Row(String title, List<Item> items, int y) {}

    private record Tile(ChatPicture gif, int x, int y, int w, int h) {}

    /** The GIF side starts with folders: saved ones, what's popular, and KLIPY's own categories. */
    private enum View { HOME, SAVED, POPULAR, SEARCH }

    /** {@code open} is what a click does. */
    private record Folder(String name, String picture, Runnable open) {}

    private static ChatPicker now = null;
    /** From the server, kept until the player leaves it. */
    private static S2CPickerPacket info = null;

    private final ChatScreen screen;
    private final Font font = Minecraft.getInstance().font;
    private final EditBox search = new EditBox(font, 0, 0, W - 2 * PAD - 2, 14, Component.literal("Search"));
    private final EditBox keyBox = new EditBox(font, 0, 0, W - 2 * PAD - 2, 14, Component.literal("KLIPY key"));
    private final FlatButton emojiButton, gifButton, closeButton, getKey, saveKey;
    private EditBox input;
    private boolean open = false, gifs = false, typing = false;
    private int scroll = 0, px, py, h;
    private long askedAt = 0L;

    private List<Row> rows = List.of();
    private Item hovered = null;
    /** The message that gets the emoji, or 0 when it goes into the text. */
    private long reactTo = 0L;

    private View view = View.HOME;
    private List<Folder> folders = List.of();
    private String title = "";
    private final List<Tile> tiles = new ArrayList<>();
    private final int[] columnEnds = {0, 0};
    private String searched = null, note = "";
    private long searchAt = 0L;
    private int page = 0, request = 0;
    private boolean more = false, loading = false;

    private ChatPicker(ChatScreen screen) {
        this.screen = screen;
        emojiButton = new FlatButton(0, 0, 16, 12, "", FlatButton.Style.PLAIN, b -> toggle(false));
        gifButton = new FlatButton(0, 0, 24, 12, "GIF", FlatButton.Style.PLAIN, b -> toggle(true));
        closeButton = new FlatButton(0, 0, 14, 14, "", FlatButton.Style.CLOSE, b -> close());
        getKey = new FlatButton(0, 0, 90, 16, "Get a free key", FlatButton.Style.PLAIN, b -> ConfirmLinkScreen.confirmLinkNow(PORTAL, screen, true));
        saveKey = new FlatButton(0, 0, 60, 16, "Save", FlatButton.Style.PRIMARY, b -> saveKey());
        search.setBordered(false);
        search.setMaxLength(50);
        search.setResponder(text -> {
            scroll = 0;
            if (gifs) searchAt = Util.getMillis() + (text.isBlank() ? 0L : SEARCH_AFTER_MS);
            else layoutEmojis();
        });
        keyBox.setMaxLength(128);
    }

    static void reset() {
        info = null;
    }

    static void onInfo(S2CPickerPacket packet) {
        info = packet;
        if (now == null || !now.open) return;
        if (now.gifs) now.startGifs();
        else now.layoutEmojis();
        now.focus(now.typing);
    }

    // ---- Opening and closing ----

    private void toggle(boolean wantGifs) {
        if (open && gifs == wantGifs) {
            close();
            return;
        }
        boolean first = !open;
        open = true;
        gifs = wantGifs;
        if (gifs) reactTo = 0L;
        scroll = 0;
        note = "";
        search.setValue("");
        if (first) {
            askedAt = Util.getMillis();
            ModNetwork.CHANNEL.sendToServer(new C2SPickerPacket(C2SPickerPacket.Action.OPEN, ""));
        }
        if (gifs) startGifs();
        else layoutEmojis();
        focus(true);
    }

    /** Opens the emojis to put one on a message. */
    static void chooseFor(long message) {
        if (now == null) return;
        if (now.open) now.close();
        now.toggle(false);
        now.reactTo = message;
        click();
    }

    /** Whether the open picker is here, so nothing below it reacts to the mouse. */
    static boolean covers(double x, double y) {
        return now != null && now.open && Minecraft.getInstance().screen == now.screen && x >= now.px && x < now.px + W && y >= now.py && y < now.py + now.h;
    }

    private void close() {
        open = false;
        reactTo = 0L;
        focus(false);
    }

    private boolean needsKey() {
        return gifs && (info == null || info.key().isEmpty());
    }

    /** Typing goes to the picker's box or to the chat's. */
    private void focus(boolean here) {
        typing = here && open;
        search.setFocused(typing && !needsKey());
        keyBox.setFocused(typing && needsKey());
        input.setCanLoseFocus(true);
        input.setFocused(!typing);
        input.setCanLoseFocus(typing);
    }

    private void place() {
        int right = screen.width - 3, line = screen.height - 14;
        gifButton.setPosition(right - 24, line);
        emojiButton.setPosition(right - 42, line);
        h = Math.min(MAX_H, screen.height - 22);
        px = screen.width - W - 2;
        py = screen.height - 17 - h;
        search.setPosition(px + PAD + 4, py + 25);
        closeButton.setPosition(px + W - 18, py + 4);
        keyBox.setPosition(px + PAD + 1, py + h - 58);
        getKey.setPosition(px + PAD, py + h - 38);
        saveKey.setPosition(px + W - PAD - 60, py + h - 38);
        saveKey.active = !Picker.cleanKey(keyBox.getValue()).isEmpty() && !loading;
    }

    private int top() {
        return py + ((gifs ? view == View.HOME : !search.getValue().isBlank()) ? TOP - 17 : TOP); // no group icons or title
    }

    private int bottom() {
        return py + h - (gifs ? FOOT : EMOJI_FOOT);
    }

    private int maxScroll() {
        int all = gifs && view == View.HOME ? (folders.size() + 1) / 2 * (FOLDER_H + GAP) : gifs ? Math.max(columnEnds[0], columnEnds[1]) : rows.isEmpty() ? 0 : last().y + height(last());
        return Math.max(0, all - (bottom() - top()));
    }

    private Row last() {
        return rows.get(rows.size() - 1);
    }

    // ---- Emojis ----

    private static int height(Row r) {
        return r.items.isEmpty() ? TITLE : CELL;
    }

    private static List<Item> ownEmojis() {
        List<Item> out = new ArrayList<>();
        if (info != null) for (String e : info.emojis()) {
            if (!e.matches("<a?:\\w{2,32}:\\d{15,21}>")) continue;
            String[] parts = e.substring(1, e.length() - 1).split(":");
            String still = "https://cdn.discordapp.com/emojis/" + parts[2] + ".png?size=48", text = ":" + parts[1] + ":";
            out.add(new Item(text, text, List.of(parts[1].toLowerCase(Locale.ROOT)), parts[0].equals("a") ? still.replace(".png", ".gif") : still, still));
        }
        return out;
    }

    private void layoutEmojis() {
        List<Item> own = ownEmojis(), all = new ArrayList<>(own);
        Set<String> taken = new HashSet<>();
        own.forEach(i -> taken.add(i.name));
        List<Row> out = new ArrayList<>();
        String wanted = search.getValue().strip().toLowerCase(Locale.ROOT).replace(' ', '_').replace(":", "");
        List<Row> usual = new ArrayList<>();
        Emojis.groups().forEach((group, choices) -> {
            List<Item> items = new ArrayList<>();
            for (Emojis.Choice c : choices) {
                // The server's own emoji wins if both have the same name.
                String name = c.names().stream().filter(n -> !taken.contains(":" + n + ":")).findFirst().map(n -> ":" + n + ":").orElse(c.text());
                items.add(new Item(name, name, c.names(), ChatImages.EMOJIS + c.file() + ".png", ""));
            }
            all.addAll(items);
            usual.add(new Row(group, items, 0));
        });
        if (!wanted.isEmpty()) {
            List<Item> found = new ArrayList<>();
            for (Item i : all) if (i.names.contains(wanted)) found.add(i);
            for (Item i : all) if (i.names.stream().anyMatch(n -> n.startsWith(wanted)) && !found.contains(i)) found.add(i);
            for (Item i : all) if (i.names.stream().anyMatch(n -> n.indexOf(wanted) > 0) && !found.contains(i)) found.add(i);
            addRows(out, null, found);
        } else {
            List<Item> favorites = new ArrayList<>();
            for (String text : favorites()) all.stream().filter(i -> i.text.equals(text)).findFirst().ifPresent(favorites::add);
            if (!favorites.isEmpty()) addRows(out, FAVORITES, favorites);
            List<Item> recent = new ArrayList<>();
            for (String text : GuiStyle.recentEmojis.split(" ")) all.stream().filter(i -> i.text.equals(text)).findFirst().ifPresent(recent::add);
            if (!recent.isEmpty()) addRows(out, RECENT, recent);
            if (!own.isEmpty()) addRows(out, OWN, own);
            usual.forEach(r -> addRows(out, r.title, r.items));
        }
        rows = out;
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    private static List<String> favorites() {
        List<String> out = new ArrayList<>(Arrays.asList(GuiStyle.favoriteEmojis.split(" ")));
        out.removeIf(String::isEmpty);
        return out;
    }

    private void favorite(Item item) {
        List<String> all = favorites();
        int before = maxScroll();
        if (!all.remove(item.text)) {
            if (all.size() >= MAX_FAVORITES) return;
            all.add(item.text);
        }
        GuiStyle.setFavoriteEmojis(String.join(" ", all));
        click();
        layoutEmojis();
        // Another row of favorites pushes the rest down; keep this emoji under the mouse.
        if (scroll > 0) scroll = Mth.clamp(scroll + maxScroll() - before, 0, maxScroll());
    }

    private static void addRows(List<Row> out, String title, List<Item> items) {
        int y = out.isEmpty() ? 0 : out.get(out.size() - 1).y + height(out.get(out.size() - 1));
        if (title != null) {
            out.add(new Row(title, List.of(), y));
            y += TITLE;
        }
        for (int i = 0; i < items.size(); i += COLUMNS, y += CELL) out.add(new Row(title, items.subList(i, Math.min(items.size(), i + COLUMNS)), y));
    }

    /** The groups' first rows, for the little icons above the list. */
    private List<Row> groups() {
        return rows.stream().filter(r -> r.title != null && r.items.isEmpty()).toList();
    }

    private Item firstOf(Row title) {
        return rows.get(rows.indexOf(title) + 1).items.get(0);
    }

    private void pick(Item item) {
        List<String> recent = new ArrayList<>(Arrays.asList(GuiStyle.recentEmojis.split(" ")));
        recent.removeIf(r -> r.isEmpty() || r.equals(item.text));
        recent.add(0, item.text);
        GuiStyle.setRecentEmojis(String.join(" ", recent.subList(0, Math.min(MAX_RECENT, recent.size()))));
        if (reactTo != 0L) {
            ChatActions.react(reactTo, item.text);
            close();
            return;
        }
        input.insertText(item.text + " ");
        click();
        if (!Screen.hasShiftDown()) close();
    }

    static void click() {
        if (GuiStyle.sounds) Minecraft.getInstance().getSoundManager().play(
                net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1f));
    }

    // ---- GIFs ----

    private void startGifs() {
        if (needsKey()) return;
        home();
        GifSearch.categories(info.key(), found -> {
            List<Folder> all = new ArrayList<>();
            all.add(new Folder("Saved", "", this::openSaved));
            all.add(new Folder("Popular", "", this::openPopular));
            for (GifSearch.Category c : found) all.add(new Folder(c.name(), c.picture(), () -> {
                search.setValue(c.search());
                searchAt = 1L;
            }));
            folders = all;
        });
    }

    private void clearTiles() {
        request++; // whatever is still on its way is for something else
        tiles.clear();
        columnEnds[0] = columnEnds[1] = scroll = page = 0;
        loading = more = false;
        note = "";
    }

    private void home() {
        clearTiles();
        view = View.HOME;
        searched = null;
        searchAt = 0L;
    }

    private void openSaved() {
        clearTiles();
        view = View.SAVED;
        title = "Saved";
        addTiles(SavedGifs.all());
        note = tiles.isEmpty() ? "Click the star on a GIF to save it." : "";
    }

    private void openPopular() {
        view = View.POPULAR;
        title = "Popular";
        load("");
    }

    private void addTiles(List<ChatPicture> gifs) {
        int w = (W - 2 * PAD - GAP - 4) / 2;
        for (ChatPicture gif : gifs) {
            int column = columnEnds[1] < columnEnds[0] ? 1 : 0, tall = Mth.clamp(Math.round(w * gif.height() / (float) gif.width()), 24, 130);
            tiles.add(new Tile(gif, column * (w + GAP), columnEnds[column], w, tall));
            columnEnds[column] += tall + GAP;
        }
    }

    private Folder folderAt(double x, double y) {
        if (view != View.HOME || y < top() || y >= bottom()) return null;
        int w = (W - 2 * PAD - GAP - 4) / 2, column = (int) Math.floor((x - px - PAD) / (w + GAP)), row = (int) Math.floor((y - top() + scroll) / (FOLDER_H + GAP));
        int i = row * 2 + column;
        return column < 0 || column > 1 || i >= folders.size() ? null : folders.get(i);
    }

    private boolean isOnStar(Tile t, double x, double y) {
        int right = px + PAD + t.x + t.w, up = top() + t.y - scroll;
        return x >= right - STAR && y < up + STAR;
    }

    private void saveKey() {
        String key = Picker.cleanKey(keyBox.getValue());
        if (key.isEmpty()) return;
        loading = true;
        note = "Checking the key...";
        int mine = ++request;
        GifSearch.find(key, "", 1, found -> {
            if (mine != request) return;
            loading = false;
            note = found.error() == null ? "" : found.error();
            if (found.error() != null) return;
            keyBox.setValue("");
            ModNetwork.CHANNEL.sendToServer(new C2SPickerPacket(C2SPickerPacket.Action.KEY, key));
        });
    }

    /** An empty search gives what's popular. */
    private void load(String wanted) {
        clearTiles();
        searched = wanted;
        loadMore();
    }

    private void loadMore() {
        loading = true;
        note = "";
        int mine = ++request;
        GifSearch.find(info.key(), searched, page + 1, found -> {
            if (mine != request) return;
            loading = false;
            page++;
            more = found.more();
            note = found.error() != null ? found.error() : tiles.isEmpty() && found.gifs().isEmpty() ? "No GIFs found." : "";
            addTiles(found.gifs());
        });
    }

    private void send(ChatPicture gif) {
        if (ChatDms.active()) {
            ChatDms.send(gif.link());
            click();
            close();
            return;
        }
        JsonObject o = new JsonObject();
        o.addProperty("link", gif.link());
        o.addProperty("show", gif.show());
        o.addProperty("width", gif.width());
        o.addProperty("height", gif.height());
        ChatActions.beforeSending();
        ModNetwork.CHANNEL.sendToServer(new C2SPickerPacket(C2SPickerPacket.Action.GIF, o.toString()));
        click();
        close();
        // Like sending a message, unless something is still being written.
        if (input.getValue().isBlank()) Minecraft.getInstance().setScreen(null);
    }

    private Tile tileAt(double x, double y) {
        if (needsKey() || view == View.HOME || y < top() || y >= bottom()) return null;
        for (Tile t : tiles) {
            int left = px + PAD + t.x, at = top() + t.y - scroll;
            if (x >= left && x < left + t.w && y >= at && y < at + t.h) return t;
        }
        return null;
    }

    private Item itemAt(double x, double y) {
        if (y < top() || y >= bottom()) return null;
        double column = (x - px - PAD) / CELL, at = y - top() + scroll;
        for (Row r : rows) {
            if (at >= r.y && at < r.y + height(r)) return column >= 0 && column < r.items.size() ? r.items.get((int) column) : null;
        }
        return null;
    }

    // ---- Drawing ----

    private void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        place();
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 300f); // above command suggestions
        emojiButton.render(g, mouseX, mouseY, partialTick);
        gifButton.render(g, mouseX, mouseY, partialTick);
        if (!ChatImages.draw(g, ChatImages.EMOJIS + "1f600.png", "", 48, 48, emojiButton.getX() + 4, emojiButton.getY() + 2, 8, 8, 0, 8)) {
            g.drawString(font, ":)", emojiButton.getX() + 5, emojiButton.getY() + 2, GuiStyle.TEXT, false);
        }
        if (open) drawPanel(g, mouseX, mouseY, partialTick);
        g.pose().popPose();
    }

    private void drawPanel(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Theme t = GuiStyle.theme;
        GuiStyle.box(g, px, py, W, h, t.panel, t.panel, t.line);
        int gifX = px + PAD + font.width("Emojis") + 12;
        g.drawString(font, "Emojis", px + PAD, py + 7, gifs ? GuiStyle.SUBTEXT : GuiStyle.TEXT, false);
        if (reactTo == 0L) g.drawString(font, "GIFs", gifX, py + 7, gifs ? GuiStyle.TEXT : GuiStyle.SUBTEXT, false);
        int from = gifs ? gifX : px + PAD;
        g.fill(from, py + 17, from + font.width(gifs ? "GIFs" : "Emojis"), py + 18, t.accent);
        closeButton.render(g, mouseX, mouseY, partialTick);
        hovered = null;
        if (needsKey()) {
            drawSetup(g, mouseX, mouseY, partialTick);
            return;
        }
        GuiStyle.box(g, px + PAD, py + 21, W - 2 * PAD, 15, t.stageTop, t.stageTop, typing ? t.accent : t.line);
        search.render(g, mouseX, mouseY, partialTick);
        if (search.getValue().isEmpty()) g.drawString(font, gifs ? "Search KLIPY" : "Search emojis", px + PAD + 6, py + 25, GuiStyle.DISABLED_TEXT, false);
        g.enableScissor(px + 1, top(), px + W - 1, bottom());
        if (gifs) drawGifs(g, mouseX, mouseY);
        else drawEmojis(g, mouseX, mouseY);
        g.disableScissor();
        if (maxScroll() > 0) {
            int view = bottom() - top(), bar = Math.max(10, view * view / (view + maxScroll())), y = top() + (view - bar) * scroll / maxScroll();
            g.fill(px + W - 4, y, px + W - 2, y + bar, GuiStyle.SUBTEXT);
        }
        if (!gifs) drawGroups(g, mouseX, mouseY);
        else if (view != View.HOME) {
            boolean over = isOnBack(mouseX, mouseY);
            g.drawString(font, "<", px + PAD + 2, py + 43, over ? GuiStyle.theme.accent : GuiStyle.SUBTEXT, false);
            g.drawString(font, GuiStyle.ellipsize(font, title, W - 2 * PAD - 14), px + PAD + 12, py + 43, over ? GuiStyle.theme.accent : GuiStyle.TEXT, false);
        }
        if (!gifs) {
            drawEmojiFoot(g);
            return;
        }
        Tile on = tileAt(mouseX, mouseY);
        String foot = on != null && isOnStar(on, mouseX, mouseY) ? SavedGifs.has(on.gif) ? "Remove from saved" : "Save this GIF" : "Powered by KLIPY";
        g.drawString(font, GuiStyle.ellipsize(font, foot, W - 2 * PAD), px + PAD, bottom() + 4, GuiStyle.SUBTEXT, false);
    }

    /** The emoji under the mouse, larger, with its name. */
    private void drawEmojiFoot(GuiGraphics g) {
        int y = bottom();
        g.fill(px + 1, y, px + W - 1, py + h - 1, GuiStyle.theme.stageTop);
        g.fill(px + 1, y, px + W - 1, y + 1, GuiStyle.theme.line);
        if (hovered == null) {
            g.drawString(font, reactTo != 0L ? "Pick a reaction" : Screen.hasShiftDown() ? "Stays open" : "Hold Shift to pick more", px + PAD, y + 8, GuiStyle.SUBTEXT, false);
            return;
        }
        boolean favorite = favorites().contains(hovered.text);
        emoji(g, hovered, px + PAD, y + 3, 18);
        g.drawString(font, GuiStyle.ellipsize(font, hovered.name, W - 2 * PAD - 40), px + PAD + 24, y + 3, GuiStyle.TEXT, false);
        g.drawString(font, favorite ? "Right-click: not a favorite" : "Right-click: favorite", px + PAD + 24, y + 13, GuiStyle.SUBTEXT, false);
        star(g, px + W - PAD - 11, y + 7, favorite ? GOLD : GuiStyle.DISABLED_TEXT);
    }

    private void drawEmojis(GuiGraphics g, int mouseX, int mouseY) {
        if (rows.isEmpty()) g.drawCenteredString(font, "No emojis found.", px + W / 2, top() + 20, GuiStyle.SUBTEXT);
        hovered = itemAt(mouseX, mouseY);
        for (Row r : rows) {
            int y = top() + r.y - scroll;
            if (y + CELL < top() || y > bottom()) continue;
            if (r.items.isEmpty()) {
                int x = px + PAD;
                if (r.title.equals(FAVORITES)) {
                    star(g, x, y + 2, GOLD);
                    x += 13;
                }
                g.drawString(font, r.title, x, y + 4, GuiStyle.SUBTEXT, false);
                g.fill(x + font.width(r.title) + 5, y + 8, px + W - PAD - 2, y + 9, GuiStyle.theme.line);
            }
            for (int i = 0; i < r.items.size(); i++) {
                Item item = r.items.get(i);
                int x = px + PAD + i * CELL;
                int size = item == hovered ? ICON + 2 : ICON; // it grows a little
                if (item == hovered) rounded(g, x, y, CELL, CELL, GuiStyle.theme.button);
                emoji(g, item, x + (CELL - size) / 2, y + (CELL - size) / 2, size);
            }
        }
    }

    private static void rounded(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x + 2, y, x + w - 2, y + h, color);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, color);
        g.fill(x, y + 2, x + w, y + h - 2, color);
    }

    private void drawGroups(GuiGraphics g, int mouseX, int mouseY) {
        if (!groups().isEmpty()) g.fill(px + 1, py + 57, px + W - 1, py + 58, GuiStyle.theme.line);
        List<Row> groups = groups();
        Row current = null;
        for (Row r : groups) if (r.y <= scroll || current == null) current = r;
        for (int i = 0; i < groups.size(); i++) {
            int x = px + PAD + i * groupWidth(groups.size()), w = groupWidth(groups.size());
            boolean over = groupAt(mouseX, mouseY) == groups.get(i);
            if (over) rounded(g, x, py + 39, w, 16, GuiStyle.theme.button);
            if (groups.get(i).title.equals(FAVORITES)) star(g, x + (w - 9) / 2, py + 43, GOLD);
            else {
                if (!over && groups.get(i) != current) g.setColor(1f, 1f, 1f, 0.55f);
                emoji(g, firstOf(groups.get(i)), x + (w - 11) / 2, py + 41, 11);
                g.setColor(1f, 1f, 1f, 1f);
            }
            if (groups.get(i) == current) g.fill(x + 3, py + 56, x + w - 3, py + 58, GuiStyle.theme.accent);
        }
    }

    private static int groupWidth(int count) {
        return (W - 2 * PAD) / Math.max(7, count);
    }

    private Row groupAt(double x, double y) {
        List<Row> groups = groups();
        int i = (int) Math.floor((x - px - PAD) / groupWidth(groups.size()));
        return !gifs && y >= py + 39 && y < py + 58 && i >= 0 && i < groups.size() ? groups.get(i) : null;
    }

    private static void emoji(GuiGraphics g, Item item, int x, int y, int size) {
        if (!ChatImages.draw(g, item.image, item.still, 48, 48, x, y, size, size, 0, size)) {
            g.fill(x + 1, y + 1, x + size - 1, y + size - 1, GuiStyle.theme.line);
        }
    }

    private void drawGifs(GuiGraphics g, int mouseX, int mouseY) {
        if (searchAt > 0L && Util.getMillis() >= searchAt) {
            searchAt = 0L;
            String wanted = search.getValue().strip();
            if (wanted.isEmpty()) {
                if (view == View.SEARCH) home();
            } else if (view != View.SEARCH || !wanted.equals(searched)) {
                view = View.SEARCH;
                title = wanted;
                load(wanted);
            }
        }
        if (view == View.HOME) {
            drawFolders(g, mouseX, mouseY);
            return;
        }
        if (more && !loading && note.isEmpty() && scroll > maxScroll() - 60) loadMore();
        Tile over = tileAt(mouseX, mouseY);
        for (Tile t : tiles) {
            int x = px + PAD + t.x, y = top() + t.y - scroll;
            if (y + t.h < top() || y > bottom()) continue;
            // A smaller copy than the chat's, so many fit in memory. The part after # is only for telling them apart.
            if (!ChatImages.draw(g, t.gif.show() + "#picker", "", 130, 130, x, y, t.w, t.h, 0, t.h)) g.fill(x, y, x + t.w, y + t.h, GuiStyle.theme.button);
            if (t == over) GuiStyle.frame(g, x, y, t.w, t.h, GuiStyle.theme.accent);
            boolean saved = SavedGifs.has(t.gif);
            if (t != over && !saved) continue;
            g.fill(x + t.w - STAR, y, x + t.w, y + STAR, 0xB0000000);
            star(g, x + t.w - STAR + 2, y + 2, saved ? 0xFFFFC83D : t == over && isOnStar(t, mouseX, mouseY) ? 0xFFFFFFFF : 0xFFB0B0B0);
        }
        String line = !note.isEmpty() ? note : tiles.isEmpty() ? "Loading..." : "";
        if (!line.isEmpty()) g.drawCenteredString(font, line, px + W / 2, top() + (tiles.isEmpty() ? 20 : bottom() - top() - 12), GuiStyle.TEXT);
    }

    private static final String[] STAR_ROWS = {"....X....", "....X....", "...XXX...", "XXXXXXXXX", ".XXXXXXX.", "..XXXXX..", "..XXXXX..", ".XXX.XXX.", ".X.....X."};

    static void star(GuiGraphics g, int x, int y, int color) {
        for (int row = 0; row < STAR_ROWS.length; row++) {
            for (int i = 0; i < 9; i++) if (STAR_ROWS[row].charAt(i) == 'X') g.fill(x + i, y + row, x + i + 1, y + row + 1, color);
        }
    }

    private boolean isOnBack(double x, double y) {
        return gifs && view != View.HOME && y >= py + 39 && y < py + 56 && x >= px + PAD && x < px + W - PAD;
    }

    private void drawFolders(GuiGraphics g, int mouseX, int mouseY) {
        if (folders.isEmpty()) g.drawCenteredString(font, "Loading...", px + W / 2, top() + 20, GuiStyle.TEXT);
        Folder over = folderAt(mouseX, mouseY);
        int w = (W - 2 * PAD - GAP - 4) / 2;
        for (int i = 0; i < folders.size(); i++) {
            Folder f = folders.get(i);
            int x = px + PAD + i % 2 * (w + GAP), y = top() + i / 2 * (FOLDER_H + GAP) - scroll;
            if (y + FOLDER_H < top() || y > bottom()) continue;
            String picture = i == 0 && !SavedGifs.all().isEmpty() ? SavedGifs.all().get(0).show() : f.picture;
            g.fill(x, y, x + w, y + FOLDER_H, GuiStyle.theme.button);
            if (!picture.isEmpty()) {
                ChatImages.cover(g, picture + "#picker", 130, 130, x, y, w, FOLDER_H);
                g.fill(x, y, x + w, y + FOLDER_H, f == over ? 0x60000000 : 0x90000000);
            }
            String name = GuiStyle.ellipsize(font, f.name, w - (i == 0 ? 22 : 8));
            int left = x + (w - font.width(name) - (i == 0 ? 12 : 0)) / 2;
            if (i == 0) star(g, left, y + FOLDER_H / 2 - 5, 0xFFFFC83D);
            g.drawString(font, name, left + (i == 0 ? 12 : 0), y + FOLDER_H / 2 - 4, 0xFFFFFFFF, true);
            if (f == over) GuiStyle.frame(g, x, y, w, FOLDER_H, GuiStyle.theme.accent);
        }
    }

    private void drawSetup(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean late = info == null && Util.getMillis() - askedAt > NO_REPLY_MS, mine = info != null && info.maySet();
        String text = info == null ? late ? "This server needs a newer version of QuietRestart for GIFs." : "Asking the server..."
                : mine ? "GIF search needs a free key from KLIPY. Create one on their page, then paste it here. It works for everyone on this server."
                : "GIF search isn't set up on this server yet. An operator can do that here.";
        int y = py + 28;
        for (var line : font.split(Component.literal(text), W - 2 * PAD)) {
            g.drawString(font, line, px + PAD, y, GuiStyle.TEXT, false);
            y += 11;
        }
        if (!mine) return;
        keyBox.render(g, mouseX, mouseY, partialTick);
        if (keyBox.getValue().isEmpty() && !keyBox.isFocused()) g.drawString(font, "Paste the key", keyBox.getX() + 5, keyBox.getY() + 3, GuiStyle.DISABLED_TEXT, false);
        getKey.render(g, mouseX, mouseY, partialTick);
        saveKey.render(g, mouseX, mouseY, partialTick);
        g.drawString(font, note.isEmpty() ? "Players can see this key." : note, px + PAD, py + h - 14, note.isEmpty() || loading ? GuiStyle.SUBTEXT : GuiStyle.DANGER, false);
    }

    // ---- Mouse and keys ----

    private boolean clicked(double x, double y, int button) {
        if (emojiButton.mouseClicked(x, y, button) || gifButton.mouseClicked(x, y, button)) return true;
        if (!open) return false;
        if (x < px || x >= px + W || y < py || y >= py + h) {
            focus(false);
            return false;
        }
        if (button == 1 && !gifs) {
            Item item = itemAt(x, y);
            if (item != null) favorite(item);
            return true;
        }
        if (button != 0 || closeButton.mouseClicked(x, y, button)) return true;
        focus(true);
        if (y < py + 20) {
            boolean wantGifs = x >= px + PAD + font.width("Emojis") + 6;
            if (wantGifs != gifs && reactTo == 0L) {
                click();
                toggle(wantGifs);
            }
            return true;
        }
        if (needsKey()) {
            if (info == null || !info.maySet() || getKey.mouseClicked(x, y, button) || saveKey.mouseClicked(x, y, button)) return true;
            keyBox.mouseClicked(x, y, button);
            return true;
        }
        if (search.mouseClicked(x, y, button)) return true;
        if (gifs) {
            Folder f = folderAt(x, y);
            Tile t = tileAt(x, y);
            if (isOnBack(x, y)) {
                click();
                search.setValue("");
                home();
            } else if (f != null) {
                click();
                f.open.run();
            } else if (t != null && isOnStar(t, x, y)) {
                click();
                SavedGifs.toggle(t.gif);
            } else if (t != null) send(t.gif);
            return true;
        }
        Row group = groupAt(x, y);
        Item item = itemAt(x, y);
        if (group != null) scroll = Mth.clamp(group.y, 0, maxScroll());
        else if (item != null) pick(item);
        return true;
    }

    private boolean pressed(int key, int scan, int modifiers) {
        if (!open) return false;
        if (key == ESCAPE) {
            close();
            return true;
        }
        if (!typing) return false;
        if (key == ENTER || key == ENTER_PAD) {
            if (needsKey()) {
                if (saveKey.active) saveKey();
            } else if (gifs) searchAt = 1L;
            else if (!search.getValue().isBlank() && !rows.isEmpty()) pick(rows.get(0).items.get(0));
            return true;
        }
        (needsKey() ? keyBox : search).keyPressed(key, scan, modifiers);
        return true;
    }

    @SubscribeEvent
    public static void onInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof ChatScreen chat)) return;
        // Needs the mod on the server, and pictures in the chat.
        if (QuietRestartClient.lastStatus == null || !GuiStyle.showPictures()) {
            now = null;
            return;
        }
        EditBox box = event.getListenersList().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElse(null);
        if (box == null) return;
        if (now == null || now.screen != chat) now = new ChatPicker(chat);
        now.input = box;
        box.setWidth(chat.width - 4 - BUTTONS);
        now.focus(now.typing);
    }

    private static ChatPicker on(ScreenEvent event) {
        return now != null && now.screen == event.getScreen() ? now : null;
    }

    @SubscribeEvent
    public static void onRender(ScreenEvent.Render.Post event) {
        ChatPicker p = on(event);
        if (p != null) p.draw(event.getGuiGraphics(), event.getMouseX(), event.getMouseY(), event.getPartialTick());
    }

    @SubscribeEvent
    public static void onClick(ScreenEvent.MouseButtonPressed.Pre event) {
        ChatPicker p = on(event);
        if (p == null) return;
        if (p.clicked(event.getMouseX(), event.getMouseY(), event.getButton())) event.setCanceled(true);
        else if (event.getButton() == 1 && ChatMedia.save(event.getMouseX(), event.getMouseY())) {
            click();
            if (p.open && p.gifs && p.view == View.SAVED) p.openSaved();
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onScroll(ScreenEvent.MouseScrolled.Pre event) {
        ChatPicker p = on(event);
        if (p == null || !p.open || event.getMouseX() < p.px || event.getMouseY() < p.py || event.getMouseY() >= p.py + p.h) return;
        if (!p.needsKey()) p.scroll = Mth.clamp(p.scroll - (int) Math.round(event.getScrollDelta() * CELL * 1.5), 0, p.maxScroll());
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onKey(ScreenEvent.KeyPressed.Pre event) {
        ChatPicker p = on(event);
        if (p != null && p.pressed(event.getKeyCode(), event.getScanCode(), event.getModifiers())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onType(ScreenEvent.CharacterTyped.Pre event) {
        ChatPicker p = on(event);
        if (p == null || !p.open || !p.typing) return;
        (p.needsKey() ? p.keyBox : p.search).charTyped(event.getCodePoint(), event.getModifiers());
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || now == null) return;
        now.search.tick();
        now.keyBox.tick();
    }
}
