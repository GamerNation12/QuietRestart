package com.quietrestart.client;

import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.quietrestart.ChatNote;
import com.quietrestart.ChatPicture;
import com.quietrestart.LoginCard;
import com.quietrestart.QuietRestart;
import com.quietrestart.WebChat;
import com.quietrestart.Whispers;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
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
    private static final int NAME_COLOR = 0x8C9EFF, BLURPLE = 0xFF5865F2;
    /** The spaces under the Discord badge. */
    private static final TextColor BADGE = TextColor.fromRgb(0xFE01FB);
    private static final int BADGE_WIDTH = 13, WHISPER = 0xE5A3FF;
    private static final String[] LOGO = {".XX...XX.", "XXXXXXXXX", "XX.XXX.XX", "XX.XXX.XX", "XXXXXXXXX", ".XX...XX."};

    private static final Map<String, ResourceLocation> skins = new HashMap<>();
    private static final Map<String, String> pictures = new HashMap<>();

    private ChatHeads() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMessage(ClientChatReceivedEvent event) {
        if (event instanceof ClientChatReceivedEvent.System system && system.isOverlay()) return;
        ChatNote note = ChatNote.find(event.getMessage());
        Component before = event.getMessage();
        PingList.quiet = note != null && note.old();
        show(event);
        finish(event, before, note);
        PingList.quiet = false;
    }

    /** A message that changed, made ready again without ringing. */
    static Component again(Component message) {
        ClientChatReceivedEvent event = new ClientChatReceivedEvent.System(null, message, false);
        boolean before = PingList.quiet;
        PingList.quiet = true;
        show(event);
        finish(event, message, ChatNote.find(message));
        PingList.quiet = before;
        return event.getMessage();
    }

    private static void finish(ClientChatReceivedEvent event, Component before, ChatNote note) {
        if (note != null) {
            Object[] args = before.getContents() instanceof TranslatableContents t ? t.getArgs() : new Object[0];
            String name = args.length > 1 ? text(args[0]) : "", said = args.length > 1 ? text(args[1]) : before.getString();
            if (note.quote() != null && !PingList.quiet && ChatActions.isMe(note.quote().player()) && !ChatActions.isMe(name)) PingList.ring();
            Component body = event.getMessage();
            if (note.old()) body = body.copy().withStyle(s -> s.getColor() == null ? s.withColor(ChatFormatting.GRAY) : s);
            event.setMessage(ChatActions.wrap(note, name.isEmpty() ? "this" : name, said, body));
        }
    }

    private static void show(ClientChatReceivedEvent event) {
        Component message = event.getMessage();
        TranslatableContents known = message.getContents() instanceof TranslatableContents t ? t : null;
        String key = known == null ? "" : known.getKey();
        Object[] args = known == null ? new Object[0] : known.getArgs();

        if (key.equals(WebChat.WEB_KEY) && args.length >= 2) {
            String name = text(args[0]);
            if (args.length > 2) useSkin(name, text(args[2]));
            event.setMessage(line(name, answerTo(name, name, -1), args[1], "web", List.of()));
            return;
        }
        if (key.startsWith(Whispers.KEY) && args.length >= 2) {
            boolean in = key.endsWith("in");
            String other = text(args[0]), shown = in ? other : "You";
            if (args.length > 2) useSkin(other, text(args[2]));
            if (in) PingList.ring();
            event.setMessage(line(other, answerTo(other, in ? shown + " whispers to you" : "You whisper to " + other, WHISPER), args[1], null, List.of()));
            return;
        }
        if (key.equals(WebChat.GIF_KEY) && args.length >= 5) {
            String name = text(args[0]), from = text(args[4]);
            useSkin(name, text(args[2]));
            List<ChatPicture> gif = GuiStyle.showPictures() ? ChatMedia.read(text(args[3])) : List.of();
            event.setMessage(line(name, answerTo(name, name, -1), gif.isEmpty() ? args[1] : Component.empty(), from.isEmpty() ? null : from, gif));
            return;
        }
        if (key.equals(WebChat.DISCORD_KEY) && args.length >= 2) {
            String name = text(args[0]), player = args.length > 6 ? text(args[5]) : "";
            if (!player.isEmpty()) { // they connected their account
                useSkin(player, text(args[6]));
                event.setMessage(line(player, answerTo(player, player, -1), GuiStyle.showPictures() ? args[3] : args[1], DISCORD,
                        GuiStyle.showPictures() ? ChatMedia.read(text(args[4])) : List.of()));
                return;
            }
            if (pictures.size() >= MAX_SKINS) pictures.clear();
            pictures.put(DISCORD + name, args.length > 2 ? text(args[2]) : "");
            if (GuiStyle.showHeads()) CoverArt.request(pictures.get(DISCORD + name));
            event.setMessage(line(DISCORD + name, Component.literal(name).withStyle(s -> s.withColor(NAME_COLOR)),
                    GuiStyle.showPictures() && args.length > 4 ? args[3] : args[1], DISCORD, GuiStyle.showPictures() && args.length > 4 ? ChatMedia.read(text(args[4])) : List.of()));
            return;
        }
        if (key.equals(LoginCard.WEB_KEY) && args.length == 2) {
            event.setMessage(LoginCard.web(text(args[0]), "http://" + serverHost() + ":" + text(args[1])));
            return;
        }
        if (!GuiStyle.showHeads()) {
            message = PingList.heard(args.length > 0 ? text(args[0]) : "", message);
            if (key.startsWith("chat.type.") || !(event instanceof ClientChatReceivedEvent.System)) event.setMessage(ChatMedia.withEmojis(message));
            return;
        }
        // System messages come with an empty sender.
        PlayerInfo sender = event instanceof ClientChatReceivedEvent.System || event.getSender() == null || Minecraft.getInstance().getConnection() == null ? null
                : Minecraft.getInstance().getConnection().getPlayerInfo(event.getSender());
        if (key.equals("chat.type.text") && args.length == 2) {
            String name = sender != null ? sender.getProfile().getName() : text(args[0]);
            Component shown = args[0] instanceof Component c ? c : Component.literal(name);
            if (sender != null || isOnline(name)) event.setMessage(line(name, shown, args[1], null, List.of()));
        } else if (sender != null) {
            event.setMessage(withHead(sender.getProfile().getName(), ChatMedia.withEmojis(PingList.heard(sender.getProfile().getName(), message))));
        } else if (args.length > 0 && isAbout(key, text(args[0]))) {
            event.setMessage(withHead(text(args[0]), message));
        } else {
            headInside(event, message);
        }
    }

    /** A name that starts a private message when it's clicked, like the game's own names do. */
    private static Component answerTo(String name, String shown, int color) {
        return Component.literal(shown).withStyle(s -> (color < 0 ? s : s.withColor(color).withItalic(true))
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/msg " + name + " "))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to whisper to " + name))));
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

    private static Component line(String name, Component shown, Object what, String tag, List<ChatPicture> pictures) {
        Component said = ChatMedia.withEmojis(PingList.heard(name, what instanceof Component c ? c : Component.literal(String.valueOf(what))));
        int accent = GuiStyle.theme.accent & 0xFFFFFF;
        MutableComponent out = Component.empty();
        if (GuiStyle.showHeads()) out.append(mark(name));
        // Team colours stay as they are.
        out.append(shown.copy().withStyle(s -> s.getColor() == null ? s.withColor(accent) : s));
        if (DISCORD.equals(tag)) {
            out.append(" ").append(Component.literal("    ").withStyle(Style.EMPTY.withColor(BADGE).withHoverEvent(
                    new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Sent from Discord")))));
            out.append(Component.literal("\u00bb ").withStyle(ChatFormatting.DARK_GRAY)).append(said);
            ChatMedia.addRoom(out, pictures);
            return out;
        }
        if (tag != null) out.append(Component.literal(" " + tag).withStyle(ChatFormatting.DARK_GRAY));
        out.append(Component.literal(" \u00bb ").withStyle(ChatFormatting.DARK_GRAY));
        out.append(said);
        ChatMedia.addRoom(out, pictures);
        return out;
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
        ChatMedia.reset();
        ChatActions.reset();
        PingList.reset();
    }

    /** Discord's face on a small rounded tile. */
    private static void drawBadge(GuiGraphics g, int x, int y) {
        g.fill(x + 1, y, x + BADGE_WIDTH - 1, y + 9, BLURPLE);
        g.fill(x, y + 1, x + 1, y + 8, BLURPLE);
        g.fill(x + BADGE_WIDTH - 1, y + 1, x + BADGE_WIDTH, y + 8, BLURPLE);
        for (int row = 0; row < LOGO.length; row++) {
            for (int from = LOGO[row].indexOf('X'); from >= 0; ) {
                int to = LOGO[row].indexOf('.', from);
                if (to < 0) to = LOGO[row].length();
                g.fill(x + 2 + from, y + 2 + row, x + 2 + to, y + 3 + row, 0xFFFFFFFF);
                from = LOGO[row].indexOf('X', to);
            }
        }
    }

    /** Paints the head, the badge, the emojis and the pictures of a chat line, if it has them. */
    static void draw(GuiGraphics g, GuiMessage.Line line, int textY, int y, int lineH) {
        Font font = Minecraft.getInstance().font;
        float[] x = {0f};
        String[] name = {null};
        float[] at = {0f, -1f}; // the head, the badge
        String[] last = {null}; // the picture part before this space
        line.content().accept((index, style, codePoint) -> {
            if (codePoint == ' ' && MARK.equals(style.getColor()) && style.getInsertion() != null) {
                if (name[0] == null) at[0] = x[0];
                name[0] = style.getInsertion();
            } else if (codePoint == ' ' && BADGE.equals(style.getColor()) && at[1] < 0f) {
                at[1] = x[0];
            } else if (ChatMedia.isEmoji(style, codePoint)) {
                ChatMedia.drawEmoji(g, style, Math.round(x[0]), textY);
            } else if (codePoint == ' ') {
                String key = ChatMedia.pictureKey(style), part = key == null ? ChatActions.key(style) : null;
                if (key != null && !key.equals(last[0])) ChatMedia.drawPicture(g, key, Math.round(x[0]), y, lineH);
                if (part != null && !part.equals(last[0])) ChatActions.drawPart(g, part, Math.round(x[0]), textY, y, lineH);
                if (key == null) key = part;
                last[0] = key;
            }
            x[0] += font.getSplitter().stringWidth(FormattedCharSequence.codepoint(codePoint, style));
            return true;
        });
        if (at[1] >= 0f) drawBadge(g, Math.round(at[1]), textY - 1);
        if (name[0] == null) return;
        int left = Math.round(at[0]);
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
