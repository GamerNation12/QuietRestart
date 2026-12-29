package com.quietrestart.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.quietrestart.QuietRestart;
import com.quietrestart.network.S2CNowPlayingPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.GuiMessageTag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * The /fm chat message. Chat can only hold text, so the message leaves room on
 * its left and the cover is painted there, one slice per chat line. That way it
 * scrolls, clips and fades exactly like the text beside it.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
public final class SongChat {
    private static final int LINES = 4;
    private static final int SPACE = 4; // width of " " in the default font
    private static final int MIN_TEXT = 90;
    private static final int MAX_MESSAGES = 100; // vanilla keeps this many too
    private static final int BARS = 4;

    private static final Field TRIMMED_MESSAGES =
            ObfuscationReflectionHelper.findField(ChatComponent.class, "f_93761_");
    private static final Field SCROLL =
            ObfuscationReflectionHelper.findField(ChatComponent.class, "f_93763_");

    /** Matched to chat lines by the identity of {@code tag}. */
    private record Song(GuiMessageTag tag, String cover, boolean live, int barsX) {}

    private static final Deque<Song> SONGS = new ArrayDeque<>();
    private static int chatOffsetX = 0;
    private static int chatOffsetY = 0;

    private SongChat() {}

    public static void show(S2CNowPlayingPacket p) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        ChatComponent chat = mc.gui.getChat();
        int width = (int) Math.floor(chat.getWidth() / chat.getScale());
        int indentSpaces = (LINES * lineHeight(mc) + 4 + SPACE - 1) / SPACE;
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

    private static int lineHeight(Minecraft mc) {
        return (int) (9.0 * (mc.options.chatLineSpacing().get() + 1.0));
    }

    /** Other mods may move the chat; follow it. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onChatPosition(CustomizeGuiOverlayEvent.Chat event) {
        chatOffsetX = event.getPosX();
        chatOffsetY = event.getPosY() - (event.getWindow().getGuiScaledHeight() - 40);
    }

    /** Mirrors the layout in ChatComponent.render. */
    @SubscribeEvent
    public static void afterChat(RenderGuiOverlayEvent.Post event) {
        if (SONGS.isEmpty() || !event.getOverlay().id().equals(VanillaGuiOverlay.CHAT_PANEL.id())) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.chatVisibility().get() == ChatVisiblity.HIDDEN) return;

        ChatComponent chat = mc.gui.getChat();
        List<GuiMessage.Line> lines;
        int scroll;
        try {
            @SuppressWarnings("unchecked")
            List<GuiMessage.Line> all = (List<GuiMessage.Line>) TRIMMED_MESSAGES.get(chat);
            lines = all;
            scroll = SCROLL.getInt(chat);
        } catch (IllegalAccessException e) {
            return;
        }

        GuiGraphics g = event.getGuiGraphics();
        boolean open = mc.screen instanceof ChatScreen;
        float scale = (float) chat.getScale();
        int lineH = lineHeight(mc);
        int bottom = (int) Math.floor((g.guiHeight() - 40) / scale);
        double opacity = mc.options.chatOpacity().get() * 0.9 + 0.1;

        g.pose().pushPose();
        g.pose().translate(chatOffsetX, chatOffsetY, 0f);
        g.pose().scale(scale, scale, 1f);
        g.pose().translate(4f, 0f, 50f);
        RenderSystem.enableBlend();
        int visible = Math.min(chat.getLinesPerPage(), lines.size() - scroll);
        for (int i = 0; i < visible; i++) {
            GuiMessage.Line line = lines.get(i + scroll);
            Song song = find(line.tag());
            if (song == null) continue;
            float alpha = (float) (opacity * (open ? 1.0 : fade(mc.gui.getGuiTicks() - line.addedTime())));
            if (alpha <= 0.02f) continue;
            // Newest line is index 0, so rows count up towards the message's first line.
            int row = 0;
            while (i + scroll + row + 1 < lines.size() && lines.get(i + scroll + row + 1).tag() == song.tag) row++;
            if (row >= LINES) continue;
            drawSlice(g, song, row, bottom - (i + 1) * lineH, lineH, alpha);
        }
        g.setColor(1f, 1f, 1f, 1f);
        g.pose().popPose();
    }

    private static Song find(GuiMessageTag tag) {
        if (tag == null) return null;
        for (Song s : SONGS) {
            if (s.tag == tag) return s;
        }
        return null;
    }

    private static double fade(int age) {
        double d = Math.max(0.0, Math.min(1.0, (1.0 - age / 200.0) * 10.0));
        return d * d;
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
