package com.quietrestart.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.quietrestart.QuietRestart;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.GuiMessageTag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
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
import java.util.List;
import java.util.function.UnaryOperator;

/** Paints covers and heads over the chat's own lines, takes the grey bars off them, and slides new ones in. */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class ChatPainter {
    private static final Field ALL_MESSAGES =
            ObfuscationReflectionHelper.findField(ChatComponent.class, "f_93760_");
    private static final Field TRIMMED_MESSAGES =
            ObfuscationReflectionHelper.findField(ChatComponent.class, "f_93761_");
    private static final Field SCROLL =
            ObfuscationReflectionHelper.findField(ChatComponent.class, "f_93763_");
    private static final long SLIDE_MS = 180L;
    private static final int MAX_SLIDE_LINES = 4;

    private static int offsetX = 0, offsetY = 0;
    private static GuiMessage.Line newest = null;
    private static long slideFrom = 0L;
    private static int slideLines = 0;

    private ChatPainter() {}

    static int lineHeight(Minecraft mc) {
        return (int) (9.0 * (mc.options.chatLineSpacing().get() + 1.0));
    }

    static void reset() {
        newest = null;
        slideLines = 0;
    }

    /** Removes the bars that say "Server message" or "Unsigned message". Warnings about changed messages stay. */
    @SuppressWarnings("unchecked")
    private static void removeBars(ChatComponent chat, List<GuiMessage.Line> lines) {
        lines.replaceAll(l -> isPlainBar(l.tag())
                ? new GuiMessage.Line(l.addedTime(), l.content(), null, l.endOfEntry()) : l);
        try {
            ((List<GuiMessage>) ALL_MESSAGES.get(chat)).replaceAll(m -> isPlainBar(m.tag())
                    ? new GuiMessage(m.addedTime(), m.content(), m.signature(), null) : m);
        } catch (IllegalAccessException ignored) {
            // The bars only come back when the chat is resized.
        }
    }

    private static boolean isPlainBar(GuiMessageTag tag) {
        return tag != null && (tag == GuiMessageTag.system() || tag == GuiMessageTag.systemSinglePlayer()
                || tag == GuiMessageTag.chatNotSecure());
    }

    @SuppressWarnings("unchecked")
    private static List<GuiMessage.Line> lines(ChatComponent chat) {
        try {
            return (List<GuiMessage.Line>) TRIMMED_MESSAGES.get(chat);
        } catch (IllegalAccessException e) {
            return List.of();
        }
    }

    /** Changes messages that are already in the chat, or takes them out where {@code change} gives null. */
    @SuppressWarnings("unchecked")
    static void replace(UnaryOperator<Component> change) {
        ChatComponent chat = Minecraft.getInstance().gui.getChat();
        try {
            boolean[] any = {false};
            List<GuiMessage> all = (List<GuiMessage>) ALL_MESSAGES.get(chat);
            any[0] = all.removeIf(m -> change.apply(m.content()) == null);
            all.replaceAll(m -> {
                Component now = change.apply(m.content());
                if (now == m.content()) return m;
                any[0] = true;
                return new GuiMessage(m.addedTime(), now, m.signature(), isPlainBar(m.tag()) ? null : m.tag());
            });
            if (!any[0]) return;
            int scroll = scroll(chat);
            chat.rescaleChat(); // breaks all messages into lines again
            SCROLL.setInt(chat, Math.min(scroll, Math.max(0, lines(chat).size() - chat.getLinesPerPage())));
            newest = lines(chat).isEmpty() ? null : lines(chat).get(0);
        } catch (IllegalAccessException ignored) {
            // The message stays as it was.
        }
    }

    /** A message in the open chat, in the screen's own pixels. */
    record Hit(Component message, int left, int top, int right, int bottom) {}

    @SuppressWarnings("unchecked")
    static Hit at(double mouseX, double mouseY) {
        Minecraft mc = Minecraft.getInstance();
        ChatComponent chat = mc.gui.getChat();
        List<GuiMessage.Line> lines = lines(chat);
        double scale = chat.getScale();
        int lineH = lineHeight(mc), bottom = (int) Math.floor((mc.getWindow().getGuiScaledHeight() - 40) / scale), scroll = scroll(chat);
        int width = (int) Math.ceil(chat.getWidth() / scale) + 8;
        double x = (mouseX - offsetX) / scale, up = bottom - (mouseY - offsetY) / scale;
        int row = (int) Math.floor(up / lineH), visible = Math.min(chat.getLinesPerPage(), lines.size() - scroll);
        if (x < 0 || x >= width || row < 0 || row >= visible) return null;
        int number = -1, first = 0;
        for (int i = 0; i <= row + scroll; i++) {
            if (!lines.get(i).endOfEntry()) continue;
            number++;
            first = i;
        }
        int last = row + scroll;
        while (last + 1 < scroll + visible && !lines.get(last + 1).endOfEntry()) last++;
        try {
            List<GuiMessage> all = (List<GuiMessage>) ALL_MESSAGES.get(chat);
            if (number < 0 || number >= all.size()) return null;
            return new Hit(all.get(number).content(), offsetX, (int) Math.round((bottom - (last - scroll + 1) * lineH) * scale) + offsetY,
                    (int) Math.round(width * scale) + offsetX, (int) Math.round((bottom - Math.max(0, first - scroll) * lineH) * scale) + offsetY);
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    private static int scroll(ChatComponent chat) {
        try {
            return SCROLL.getInt(chat);
        } catch (IllegalAccessException e) {
            return 0;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void slide(CustomizeGuiOverlayEvent.Chat event) {
        Minecraft mc = Minecraft.getInstance();
        ChatComponent chat = mc.gui.getChat();
        List<GuiMessage.Line> lines = lines(chat);
        GuiMessage.Line first = lines.isEmpty() ? null : lines.get(0);
        if (first != newest) {
            removeBars(chat, lines);
            first = lines.isEmpty() ? null : lines.get(0);
            int added = 0;
            while (added < lines.size() && added < MAX_SLIDE_LINES && lines.get(added) != newest) added++;
            // Resizing makes every line new. Those are old messages, so nothing slides.
            boolean fresh = first != null && mc.gui.getGuiTicks() - first.addedTime() <= 2;
            slideLines = fresh && GuiStyle.showHeads() && scroll(chat) == 0 ? added : 0;
            slideFrom = System.currentTimeMillis();
            newest = first;
        }
        float left = 1f - (System.currentTimeMillis() - slideFrom) / (float) SLIDE_MS;
        if (slideLines == 0 || left <= 0f) return;
        event.setPosY(event.getPosY() + Math.round(left * left * slideLines * lineHeight(mc) * (float) chat.getScale()));
    }

    /** Other mods may move the chat; follow it. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onChatPosition(CustomizeGuiOverlayEvent.Chat event) {
        offsetX = event.getPosX();
        offsetY = event.getPosY() - (event.getWindow().getGuiScaledHeight() - 40);
    }

    /** Mirrors the layout in ChatComponent.render. */
    @SubscribeEvent
    public static void afterChat(RenderGuiOverlayEvent.Post event) {
        if (!event.getOverlay().id().equals(VanillaGuiOverlay.CHAT_PANEL.id())) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.chatVisibility().get() == ChatVisiblity.HIDDEN) return;
        ChatComponent chat = mc.gui.getChat();
        List<GuiMessage.Line> lines = lines(chat);
        int scroll = scroll(chat);

        GuiGraphics g = event.getGuiGraphics();
        boolean open = mc.screen instanceof ChatScreen;
        float scale = (float) chat.getScale();
        int lineH = lineHeight(mc);
        int bottom = (int) Math.floor((g.guiHeight() - 40) / scale);
        double opacity = mc.options.chatOpacity().get() * 0.9 + 0.1, spacing = mc.options.chatLineSpacing().get();
        int textUp = (int) Math.round(8.0 * (spacing + 1.0) - 4.0 * spacing);

        g.pose().pushPose();
        g.pose().translate(offsetX, offsetY, 0f);
        g.pose().scale(scale, scale, 1f);
        g.pose().translate(4f, 0f, 50f);
        RenderSystem.enableBlend();
        int visible = Math.min(chat.getLinesPerPage(), lines.size() - scroll);
        for (int i = 0; i < visible; i++) {
            GuiMessage.Line line = lines.get(i + scroll);
            float alpha = (float) (opacity * (open ? 1.0 : fade(mc.gui.getGuiTicks() - line.addedTime())));
            if (alpha <= 0.02f) continue;
            g.setColor(1f, 1f, 1f, alpha);
            ChatHeads.draw(g, line, bottom - i * lineH - textUp, bottom - (i + 1) * lineH, lineH);
            SongChat.draw(g, lines, i + scroll, bottom - (i + 1) * lineH, lineH, alpha);
        }
        g.setColor(1f, 1f, 1f, 1f);
        g.pose().popPose();
    }

    private static double fade(int age) {
        double d = Math.max(0.0, Math.min(1.0, (1.0 - age / 200.0) * 10.0));
        return d * d;
    }
}
