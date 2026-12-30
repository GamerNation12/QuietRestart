package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AdvancementEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The game's public chat for the web console, both ways. Only the last messages are kept, in memory.
 * Private messages never get here: the game doesn't send them through ServerChatEvent.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID)
public final class WebChat {
    public static final String WEB_KEY = "quietrestart.chat.web";
    /** Its arguments are the name, the message, and the address of the Discord picture, which may be empty. */
    public static final String DISCORD_KEY = "quietrestart.chat.discord";
    static final int MAX_LENGTH = 256; // like the game's own chat
    private static final int KEEP = 100;
    private static final int BURST = 4;
    private static final long REFILL_MS = 1500L;

    /** {@code tag} says where a message came from if not the game. {@code picture} is only for people from Discord. {@code only} is set for command output, which just that player sees. */
    private record Line(long id, UUID player, String name, String text, String tag, String picture, UUID only) {}

    private static final Deque<Line> lines = new ArrayDeque<>(), output = new ArrayDeque<>();
    private static final Map<UUID, Long> busyUntil = new HashMap<>();
    private static long lastId = 0L;
    private static boolean fromWeb = false;

    private WebChat() {}

    static boolean isOn() {
        return ConfigEdits.get(QuietRestartConfig.WEB_CHAT);
    }

    private static void add(UUID player, String name, String text, String tag) {
        add(player, name, text, tag, "");
    }

    private static synchronized void add(UUID player, String name, String text, String tag, String picture) {
        lines.add(new Line(nextId(), player, name, text, tag, picture, null));
        if (lines.size() > KEEP) lines.remove();
    }

    /** Something only this player sees on the page, like what a command answered. */
    static synchronized void tell(UUID player, String text) {
        output.add(new Line(nextId(), null, null, text, null, "", player));
        if (output.size() > KEEP) output.remove();
    }

    /** Based on the clock, so numbers keep rising after a restart and open pages just carry on. */
    private static long nextId() {
        return lastId = Math.max(lastId + 1, System.currentTimeMillis());
    }

    /** The chat after a message, plus this player's own command output. */
    static synchronized JsonArray since(long id, UUID viewer) {
        JsonArray out = new JsonArray();
        List<Line> all = new ArrayList<>();
        if (isOn()) all.addAll(lines);
        for (Line l : output) if (l.only.equals(viewer)) all.add(l);
        all.sort(Comparator.comparingLong(Line::id));
        for (Line l : all) {
            if (l.id <= id) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", l.id);
            if (l.player != null) o.addProperty("player", l.player.toString());
            if (l.name != null) o.addProperty("name", l.name);
            o.addProperty("text", l.text);
            if (l.tag != null) o.addProperty("tag", l.tag);
            if (!l.picture.isEmpty()) o.addProperty("picture", l.picture);
            if (l.only != null) o.addProperty("output", true);
            out.add(o);
        }
        return out;
    }

    /** Says something in the game's chat. Returns what went wrong, or null. Server thread only. */
    static String say(MinecraftServer server, WebLogins.User user, String typed) {
        if (!isOn()) return "Chat is turned off on this page.";
        String text = SharedConstants.filterText(typed).replace("\u00a7", "").strip();
        if (text.isEmpty()) return "Type a message first.";
        if (text.length() > MAX_LENGTH) return "That message is too long.";
        if (isTooFast(user)) return "Slow down a little.";

        Component message = ForgeHooks.newChatWithLinks(text);
        if (user.inGame() != null) {
            fromWeb = true;
            try { // lets other mods mute or filter it, like a message typed in the game
                message = ForgeHooks.onServerChatSubmittedEvent(user.inGame(), text, message);
            } finally {
                fromWeb = false;
            }
            if (message == null) return "The server blocked that message.";
        }
        add(user.id(), user.name(), message.getString(), "web");
        DiscordBridge.chat(user.id(), user.name(), message.getString());
        // Players' own mod turns this into a line with a head. The skin is for people who aren't in the game.
        String skin = WebSkins.urlOf(user.id());
        server.getPlayerList().broadcastSystemMessage(Component.translatableWithFallback(WEB_KEY, "[Web] <%s> %s",
                user.name(), message, skin == null ? "" : skin), false);
        return null;
    }

    /** Shows a message from the connected Discord channel in the game and on the web page. Server thread only. */
    static void fromDiscord(MinecraftServer server, DiscordText.Message m) {
        if (!ConfigEdits.get(QuietRestartConfig.DISCORD_IN_GAME)) return;
        MutableComponent message = Component.empty().append(ForgeHooks.newChatWithLinks(m.text()));
        for (DiscordText.File f : m.files()) {
            if (!message.getString().isEmpty()) message.append(" ");
            message.append(Component.literal("[" + f.label() + "]").withStyle(s -> s.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, f.url()))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Opens in your browser")))));
        }
        add(null, m.name(), message.getString(), "discord", m.avatar());
        server.getPlayerList().broadcastSystemMessage(Component.translatableWithFallback(DISCORD_KEY, "[Discord] <%s> %s",
                m.name(), message, m.avatar()), false);
    }

    static boolean isTooFast(WebLogins.User user) {
        long now = System.currentTimeMillis(), busy = Math.max(now, busyUntil.getOrDefault(user.id(), 0L));
        if (busy - now > REFILL_MS * (BURST - 1)) return true;
        busyUntil.values().removeIf(t -> t < now);
        busyUntil.put(user.id(), busy + REFILL_MS);
        return false;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onChat(ServerChatEvent event) {
        if (fromWeb) return;
        UUID id = event.getPlayer().getUUID();
        String name = event.getPlayer().getGameProfile().getName(), text = event.getMessage().getString();
        add(id, name, text, null);
        DiscordBridge.chat(id, name, text);
    }

    private static String happened(ServerPlayer p, String text) {
        add(p.getUUID(), null, text, null);
        return text;
    }

    @SubscribeEvent
    public static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        WebSkins.remember(p.getGameProfile());
        DiscordBridge.joined(p.getUUID(), p.getGameProfile().getName(), happened(p, p.getGameProfile().getName() + " joined the game"));
    }

    @SubscribeEvent
    public static void onLeave(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            DiscordBridge.left(p.getUUID(), p.getGameProfile().getName(), happened(p, p.getGameProfile().getName() + " left the game"));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && p.level().getGameRules().getBoolean(GameRules.RULE_SHOWDEATHMESSAGES)) {
            DiscordBridge.died(p.getUUID(), p.getGameProfile().getName(), happened(p, p.getCombatTracker().getDeathMessage().getString()));
        }
    }

    @SubscribeEvent
    public static void onAdvancement(AdvancementEvent.AdvancementEarnEvent event) {
        var display = event.getAdvancement().getDisplay();
        if (event.getEntity() instanceof ServerPlayer p && display != null && display.shouldAnnounceChat()
                && p.level().getGameRules().getBoolean(GameRules.RULE_ANNOUNCE_ADVANCEMENTS)) {
            DiscordBridge.earned(p.getUUID(), p.getGameProfile().getName(),
                    happened(p, p.getGameProfile().getName() + " earned " + display.getTitle().getString()));
        }
    }
}
