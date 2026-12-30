package com.quietrestart.client;

import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.quietrestart.LoginCard;
import com.quietrestart.QuietRestart;
import com.quietrestart.WebChat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Player heads in the chat. A message gets a few spaces in a colour nobody uses, and the head is painted
 * over them, so it wraps, scrolls and fades with the text. The spaces also carry the player's name.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class ChatHeads {
    private static final TextColor MARK = TextColor.fromRgb(0xFE01FC);
    private static final int SIZE = 8, MAX_SKINS = 300;
    private static final String NAME = "\\w{1,16}";

    /** Marks people from Discord, so nobody there can wear a player's head by taking their name. */
    private static final String DISCORD = "@";
    private static final int BLURPLE = 0x8C9EFF;

    private static final Map<String, ResourceLocation> skins = new HashMap<>();
    private static final Map<String, String> pictures = new HashMap<>();

    private ChatHeads() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMessage(ClientChatReceivedEvent event) {
        if (event instanceof ClientChatReceivedEvent.System system && system.isOverlay()) return;
        Component message = event.getMessage();
        TranslatableContents known = message.getContents() instanceof TranslatableContents t ? t : null;
        String key = known == null ? "" : known.getKey();
        Object[] args = known == null ? new Object[0] : known.getArgs();

        if (key.equals(WebChat.WEB_KEY) && args.length >= 2) {
            String name = text(args[0]);
            if (args.length > 2) useSkin(name, text(args[2]));
            event.setMessage(line(name, Component.literal(name), args[1], "web"));
            return;
        }
        if (key.equals(WebChat.DISCORD_KEY) && args.length >= 2) {
            String name = text(args[0]);
            if (pictures.size() >= MAX_SKINS) pictures.clear();
            pictures.put(DISCORD + name, args.length > 2 ? text(args[2]) : "");
            if (GuiStyle.chatHeads) CoverArt.request(pictures.get(DISCORD + name));
            event.setMessage(line(DISCORD + name, Component.literal(name).withStyle(s -> s.withColor(BLURPLE)), args[1], "discord"));
            return;
        }
        if (key.equals(LoginCard.WEB_KEY) && args.length == 2) {
            event.setMessage(LoginCard.web(text(args[0]), "http://" + serverHost() + ":" + text(args[1])));
            return;
        }
        if (!GuiStyle.chatHeads) return;
        // System messages come with an empty sender.
        PlayerInfo sender = event instanceof ClientChatReceivedEvent.System || event.getSender() == null || Minecraft.getInstance().getConnection() == null ? null
                : Minecraft.getInstance().getConnection().getPlayerInfo(event.getSender());
        if (key.equals("chat.type.text") && args.length == 2) {
            String name = sender != null ? sender.getProfile().getName() : text(args[0]);
            Component shown = args[0] instanceof Component c ? c : Component.literal(name);
            if (sender != null || isOnline(name)) event.setMessage(line(name, shown, args[1], null));
        } else if (sender != null) {
            event.setMessage(withHead(sender.getProfile().getName(), message));
        } else if (args.length > 0 && isAbout(key, text(args[0]))) {
            event.setMessage(withHead(text(args[0]), message));
        } else {
            headInside(event, message);
        }
    }

    /** Where this game connected to. The web page runs on the same machine. */
    private static String serverHost() {
        ServerData server = Minecraft.getInstance().getCurrentServer();
        String host = server == null ? "localhost" : ServerAddress.parseString(server.ip).getHost();
        return host.contains(":") ? "[" + host + "]" : host; // IPv6
    }

    /** Joining players aren't in the list yet when their message arrives. */
    private static boolean isAbout(String key, String name) {
        return isOnline(name) || key.startsWith("multiplayer.player.") && name.matches(NAME);
    }

    /** Messages made of parts, like this mod's own: the head goes in front of the part that is a player's name. */
    private static void headInside(ClientChatReceivedEvent event, Component message) {
        List<Component> parts = message.getSiblings();
        for (int i = 0; i < parts.size(); i++) {
            String name = parts.get(i).getString();
            if (!isOnline(name)) continue;
            MutableComponent out = message.plainCopy().withStyle(message.getStyle());
            for (int k = 0; k < parts.size(); k++) {
                if (k == i) out.append(mark(name));
                out.append(parts.get(k));
            }
            event.setMessage(out);
            return;
        }
    }

    private static MutableComponent line(String name, Component shown, Object said, String tag) {
        int accent = GuiStyle.theme.accent & 0xFFFFFF;
        MutableComponent out = Component.empty();
        if (GuiStyle.chatHeads) out.append(mark(name));
        // Team colours stay as they are.
        out.append(shown.copy().withStyle(s -> s.getColor() == null ? s.withColor(accent) : s));
        if (tag != null) out.append(Component.literal(" " + tag).withStyle(ChatFormatting.DARK_GRAY));
        out.append(Component.literal(" \u00bb ").withStyle(ChatFormatting.DARK_GRAY));
        return out.append(said instanceof Component c ? c : Component.literal(String.valueOf(said)));
    }

    private static Component withHead(String name, Component message) {
        return Component.empty().append(mark(name)).append(message);
    }

    private static Component mark(String name) {
        remember(name);
        // Shift-clicking the head types the name, like shift-clicking a name does.
        return Component.literal("   ").withStyle(Style.EMPTY.withColor(MARK).withBold(false).withUnderlined(false)
                .withStrikethrough(false).withInsertion(name));
    }

    private static String text(Object arg) {
        return arg instanceof Component c ? c.getString() : String.valueOf(arg);
    }

    private static boolean isOnline(String name) {
        return name.matches(NAME) && info(name) != null;
    }

    private static PlayerInfo info(String name) {
        var connection = Minecraft.getInstance().getConnection();
        return connection == null ? null : connection.getPlayerInfo(name);
    }

    /** Kept, so the head stays after the player leaves. */
    private static ResourceLocation remember(String name) {
        PlayerInfo info = info(name);
        if (info == null) return skins.get(name);
        if (skins.size() >= MAX_SKINS) skins.clear();
        ResourceLocation skin = info.getSkinLocation();
        skins.put(name, skin);
        return skin;
    }

    /** For someone writing from the web who isn't in the game. Only ever downloads from Mojang. */
    private static void useSkin(String name, String url) {
        if (info(name) != null || !url.matches("https://textures\\.minecraft\\.net/texture/[0-9a-f]{1,80}")) return;
        skins.put(name, Minecraft.getInstance().getSkinManager().registerTexture(
                new MinecraftProfileTexture(url, Map.of()), MinecraftProfileTexture.Type.SKIN));
    }

    static void reset() {
        skins.clear();
        pictures.clear();
    }

    /** Paints the head of a chat line, if it has one. */
    static void draw(GuiGraphics g, GuiMessage.Line line, int textY) {
        Font font = Minecraft.getInstance().font;
        float[] x = {0f};
        String[] name = {null};
        line.content().accept((index, style, codePoint) -> {
            if (codePoint == ' ' && MARK.equals(style.getColor()) && style.getInsertion() != null) {
                name[0] = style.getInsertion();
                return false;
            }
            x[0] += font.getSplitter().stringWidth(FormattedCharSequence.codepoint(codePoint, style));
            return true;
        });
        if (name[0] == null) return;
        int left = Math.round(x[0]);
        if (name[0].startsWith(DISCORD)) {
            ResourceLocation picture = CoverArt.get(pictures.getOrDefault(name[0], ""));
            if (picture != null) g.blit(picture, left, textY, SIZE, SIZE, 0f, 0f, 1, 1, 1, 1);
            else GuiStyle.initial(g, name[0].substring(DISCORD.length()), left, textY, SIZE);
            return;
        }
        ResourceLocation skin = remember(name[0]);
        if (skin != null) PlayerFaceRenderer.draw(g, skin, left, textY, SIZE, true, false);
        else GuiStyle.initial(g, name[0], left, textY, SIZE);
    }
}
