package com.quietrestart.client;

import com.google.gson.Gson;
import com.quietrestart.ChatPicture;
import com.quietrestart.Emojis;
import com.quietrestart.QuietRestart;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Makes room in chat messages for emojis and pictures, and paints them there. An emoji is one empty character
 * from this mod's own font, so lines break around it like around a letter. A picture gets empty lines below the text.
 */
final class ChatMedia {
    private static final ResourceLocation FONT = ResourceLocation.fromNamespaceAndPath(QuietRestart.MOD_ID, "emoji");
    private static final String ROOM = "\ue000"; // 10 wide, see font/emoji.json
    private static final String PICTURE = "quietrestart:picture:";
    private static final int EMOJI = 9, EMOJI_PIXELS = 48, SPACE = 4;
    private static final int ROWS = 7, MAX_WIDTH = 150, MAX_MESSAGES = 200;

    private record Shown(ChatPicture picture, int width, int height) {}

    private static final Map<Integer, Shown> pictures = new LinkedHashMap<>();
    private static int nextPicture = 0;

    private ChatMedia() {}

    static void reset() {
        pictures.clear();
        ChatImages.clear();
    }

    /** The same message with room for its emojis. */
    static Component withEmojis(Component message) {
        if (!GuiStyle.pictures) return message;
        MutableComponent out = Component.empty();
        boolean[] any = {false};
        message.visit((style, text) -> {
            String key = key(style, Emojis.MARK);
            if (key != null) {
                out.append(Component.literal(ROOM).withStyle(Style.EMPTY.withFont(FONT).withInsertion(text).withHoverEvent(style.getHoverEvent())));
                any[0] = true;
                return Optional.empty();
            }
            int done = 0;
            for (int i = 0; i < text.length(); ) {
                Emojis.Found found = Emojis.at(text, i);
                if (found == null) {
                    i += Character.charCount(text.codePointAt(i));
                    continue;
                }
                if (i > done) out.append(Component.literal(text.substring(done, i)).withStyle(style));
                String emoji = text.substring(i, found.end());
                out.append(Component.literal(ROOM).withStyle(style.withFont(FONT).withUnderlined(false).withStrikethrough(false).withInsertion(emoji)));
                any[0] = true;
                done = i = found.end();
            }
            if (done < text.length()) out.append(Component.literal(text.substring(done)).withStyle(style));
            return Optional.empty();
        }, Style.EMPTY);
        return any[0] ? out : message;
    }

    static List<ChatPicture> read(String json) {
        List<ChatPicture> out = new ArrayList<>();
        try {
            ChatPicture[] sent = new Gson().fromJson(json, ChatPicture[].class);
            if (sent == null) return out;
            for (ChatPicture p : sent) {
                if (p == null || p.link() == null || p.show() == null || p.still() == null || p.width() < 1 || p.height() < 1) continue;
                if (out.size() < ChatPicture.MAX && ChatPicture.isTrusted(p.show()) && p.link().matches("https?://\\S+")) out.add(p);
            }
        } catch (RuntimeException e) {
            // Something else uses this message; it just shows without pictures.
        }
        return out;
    }

    /** Empty lines for the pictures, next to each other. Clicking there opens them. */
    static void addRoom(MutableComponent message, List<ChatPicture> list) {
        if (list.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        ChatComponent chat = mc.gui.getChat();
        int lineH = ChatPainter.lineHeight(mc), chatW = (int) Math.floor(chat.getWidth() / chat.getScale()) - SPACE;
        int maxW = Math.max(16, Math.min(MAX_WIDTH, (chatW - SPACE * (list.size() - 1)) / list.size() - SPACE));
        int maxH = Math.min(ROWS, Math.max(2, chat.getLinesPerPage() - 1)) * lineH - 2, tallest = 0, first = nextPicture;
        for (ChatPicture p : list) {
            double by = Math.min(1, Math.min(maxW / (double) p.width(), maxH / (double) p.height()));
            Shown s = new Shown(p, Math.max(8, (int) Math.round(p.width() * by)), Math.max(8, (int) Math.round(p.height() * by)));
            tallest = Math.max(tallest, s.height);
            pictures.put(nextPicture++, s);
        }
        while (pictures.size() > MAX_MESSAGES) pictures.remove(pictures.keySet().iterator().next());
        int rows = (tallest + 2 + lineH - 1) / lineH;
        for (int row = 0; row < rows; row++) {
            message.append("\n");
            for (int i = 0; i < list.size(); i++) {
                int n = first + i, r = row;
                String link = list.get(i).link();
                message.append(Component.literal(" ".repeat((pictures.get(n).width + SPACE + SPACE - 1) / SPACE)).withStyle(Style.EMPTY
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, link))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(canSave(list.get(i)) ? "Opens in your browser\nRight-click to save or remove it" : "Opens in your browser")
                                .withStyle(s -> s.withInsertion(PICTURE + n + ":" + r))))));
            }
        }
    }

    /** What this mod wrote into a hover text, or null. */
    private static String key(Style style, String mark) {
        HoverEvent hover = style.getHoverEvent();
        Component text = hover == null ? null : hover.getValue(HoverEvent.Action.SHOW_TEXT);
        String s = text == null ? null : text.getStyle().getInsertion();
        return s != null && s.startsWith(mark) ? s.substring(mark.length()) : null;
    }

    static boolean isEmoji(Style style, int codePoint) {
        return codePoint == ROOM.charAt(0) && FONT.equals(style.getFont());
    }

    static void drawEmoji(GuiGraphics g, Style style, int x, int textY) {
        String key = key(style, Emojis.MARK), typed = style.getInsertion(), url = null, still = "";
        if (key == null) {
            Emojis.Found found = typed == null || typed.isEmpty() ? null : Emojis.at(typed, 0);
            if (found != null) url = ChatImages.EMOJIS + found.file() + ".png";
        } else if (key.matches("usual:[0-9a-f\\-]{1,80}")) {
            url = ChatImages.EMOJIS + key.substring(key.indexOf(':') + 1) + ".png";
        } else if (key.matches("(still|moving):\\d{15,21}")) {
            still = "https://cdn.discordapp.com/emojis/" + key.substring(key.indexOf(':') + 1) + ".png?size=" + EMOJI_PIXELS;
            url = key.startsWith("moving") ? still.replace(".png", ".gif") : still;
        }
        if (url != null) ChatImages.draw(g, url, still, EMOJI_PIXELS, EMOJI_PIXELS, x, textY - 1, EMOJI, EMOJI, 0, EMOJI);
    }

    /** The picture part that starts at this space, or null. */
    static String pictureKey(Style style) {
        return key(style, PICTURE);
    }

    private static boolean canSave(ChatPicture p) {
        return ChatPicture.isLastingGif(p.link(), p.show());
    }

    /** Saves the GIF under the mouse for the picker, or takes it out again. False if there is none. */
    static boolean save(double mouseX, double mouseY) {
        Style style = Minecraft.getInstance().gui.getChat().getClickedComponentStyleAt(mouseX, mouseY);
        String key = style == null ? null : pictureKey(style);
        if (key == null || !key.matches("\\d{1,9}:\\d+")) return false;
        Shown s = pictures.get(Integer.parseInt(key.substring(0, key.indexOf(':'))));
        if (s == null || !canSave(s.picture)) return false;
        SavedGifs.toggle(s.picture);
        return true;
    }

    static void drawPicture(GuiGraphics g, String key, int x, int y, int lineH) {
        String[] parts = key.split(":");
        Shown s;
        int row;
        try {
            s = pictures.get(Integer.parseInt(parts[0]));
            row = Integer.parseInt(parts[1]);
        } catch (RuntimeException e) {
            return;
        }
        if (s == null) return;
        int from = Math.max(0, row * lineH - 1), to = Math.min(s.height, (row + 1) * lineH - 1), top = row == 0 ? y + 1 : y;
        if (from >= to) return;
        ChatPicture p = s.picture;
        // Sharp on big screens, where one chat pixel is up to three real ones.
        if (ChatImages.draw(g, p.show(), p.still(), s.width * 3, s.height * 3, x, top, s.width, s.height, from, to)) {
            if (row == 0 && s.width > 24 && canSave(p) && SavedGifs.has(p)) {
                g.fill(x + s.width - 13, top, x + s.width, top + 13, 0xB0000000);
                ChatPicker.star(g, x + s.width - 11, top + 2, 0xFFFFC83D);
            }
            return;
        }
        g.fill(x, top, x + s.width, top + to - from, GuiStyle.theme.button);
        Font font = Minecraft.getInstance().font;
        String note = ChatImages.failed(p.show(), p.still()) ? "Click to open" : "Loading...";
        if (row == (s.height / lineH) / 2 && font.width(note) < s.width) {
            g.drawString(font, note, x + (s.width - font.width(note)) / 2, y + lineH - 9, GuiStyle.SUBTEXT, false);
        }
    }
}
