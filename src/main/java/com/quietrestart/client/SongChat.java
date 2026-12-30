package com.quietrestart.client;

import com.quietrestart.network.S2CNowPlayingPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.GuiMessageTag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * The /fm chat message. Chat can only hold text, so the message leaves room on
 * its left and the cover is painted there, one slice per chat line. That way it
 * scrolls, clips and fades exactly like the text beside it. {@link ChatPainter} finds the lines.
 */
public final class SongChat {
    private static final int LINES = 4;
    private static final int SPACE = 4; // width of " " in the default font
    private static final int MIN_TEXT = 90;
    private static final int MAX_MESSAGES = 100; // vanilla keeps this many too
    private static final int BARS = 4;

    /** Matched to chat lines by the identity of {@code tag}. */
    private record Song(GuiMessageTag tag, String cover, boolean live, int barsX) {}

    private static final Deque<Song> SONGS = new ArrayDeque<>();

    private SongChat() {}

    public static void show(S2CNowPlayingPacket p) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        ChatComponent chat = mc.gui.getChat();
        int width = (int) Math.floor(chat.getWidth() / chat.getScale());
        int indentSpaces = (LINES * ChatPainter.lineHeight(mc) + 4 + SPACE - 1) / SPACE;
        boolean room = width - indentSpaces * SPACE >= MIN_TEXT;
        String indent = room ? " ".repeat(indentSpaces) : "";
        int avail = Math.max(20, width - indent.length() * SPACE - 4);

        String tail = p.live() ? " is listening to" : " last played" + (p.ago().isEmpty() ? "" : ", " + p.ago() + " ago");
        String who = GuiStyle.ellipsize(font, p.listener(), Math.max(20, avail - font.width(tail) - 24));

        MutableComponent song = Component.literal(GuiStyle.ellipsize(font, p.track(), avail))
                .withStyle(s -> s.withColor(ChatFormatting.WHITE).withBold(false));
        link(song, p.songUrl(), p.track() + "\nby " + p.artist());
        MutableComponent message = Component.literal(indent)
                .append(Component.literal(who).withStyle(ChatFormatting.GREEN))
                .append(Component.literal(tail).withStyle(ChatFormatting.GRAY))
                .append("\n" + indent).append(song)
                .append("\n" + indent).append(Component.literal(GuiStyle.ellipsize(font, "by " + p.artist(), avail))
                        .withStyle(ChatFormatting.GRAY))
                .append("\n" + indent)
                .append(link(button("Open song"), p.songUrl(), "Open this song in your browser"))
                .append("  ")
                .append(link(button("Profile"), p.profileUrl(), "Open their DJ Scratch profile"));

        // A new tag per message: its identity is how the renderer finds these lines again.
        GuiMessageTag tag = new GuiMessageTag(GuiStyle.theme.accent & 0xFFFFFF, null, null, "DJ Scratch");
        if (room) {
            SONGS.addLast(new Song(tag, p.cover(), p.live(), indent.length() * SPACE + font.width(who + tail) + 6));
            if (SONGS.size() > MAX_MESSAGES) SONGS.removeFirst();
            CoverArt.request(p.cover());
        }
        chat.addMessage(message, null, tag);
    }

    static void reset() {
        SONGS.clear();
        CoverArt.clear();
    }

    private static MutableComponent button(String label) {
        return Component.literal(label).withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE);
    }

    private static MutableComponent link(MutableComponent text, String url, String hover) {
        return text.withStyle(s -> s
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    /** Paints one chat line's part of a cover, if it has one. */
    static void draw(GuiGraphics g, List<GuiMessage.Line> lines, int index, int y, int lineH, float alpha) {
        Song song = SONGS.isEmpty() ? null : find(lines.get(index).tag());
        if (song == null) return;
        // The newest line comes first, so rows count up towards the message's first line.
        int row = 0;
        while (index + row + 1 < lines.size() && lines.get(index + row + 1).tag() == song.tag) row++;
        if (row < LINES) drawSlice(g, song, row, y, lineH, alpha);
    }

    private static Song find(GuiMessageTag tag) {
        if (tag == null) return null;
        for (Song s : SONGS) {
            if (s.tag == tag) return s;
        }
        return null;
    }

    private static void drawSlice(GuiGraphics g, Song song, int row, int y, int lineH, float alpha) {
        int size = LINES * lineH - 2;
        int from = Math.max(0, row * lineH - 1), to = Math.min(size, (row + 1) * lineH - 1);
        int top = row == 0 ? y + 1 : y;
        g.setColor(1f, 1f, 1f, alpha);
        ResourceLocation cover = CoverArt.get(song.cover);
        if (cover != null) {
            g.blit(cover, 1, top, size, to - from, 0f, from, size, to - from, size, size);
        } else {
            g.fill(1, top, 1 + size, top + to - from, GuiStyle.theme.button);
            if (row == LINES / 2 - 1) { // rows paint bottom to top, so this one lands over the row below
                g.drawString(Minecraft.getInstance().font, "\u266a", 1 + size / 2 - 3, y + lineH - 4, GuiStyle.theme.accent, false);
            }
        }
        if (row == 0 && song.live) {
            long now = System.currentTimeMillis();
            for (int i = 0; i < BARS; i++) {
                double wave = Math.abs(Math.sin(now / (170.0 + i * 37) + i * 1.7));
                int h = 1 + (int) Math.round(wave * 6);
                int x = song.barsX + i * 3;
                g.fill(x, y + 8 - h, x + 2, y + 8, GuiStyle.theme.accent);
            }
        }
        g.setColor(1f, 1f, 1f, 1f);
    }
}
