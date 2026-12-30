package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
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
    static final int MAX_LENGTH = 256; // like the game's own chat
    private static final int KEEP = 100;
    private static final int BURST = 4;
    private static final long REFILL_MS = 1500L;

    /** {@code only} is set for command output, which just that player sees. */
    private record Line(long id, UUID player, String name, String text, boolean web, UUID only) {}

    private static final Deque<Line> lines = new ArrayDeque<>(), output = new ArrayDeque<>();
    private static final Map<UUID, Long> busyUntil = new HashMap<>();
    private static long lastId = 0L;
    private static boolean fromWeb = false;

    private WebChat() {}

    static boolean isOn() {
        return ConfigEdits.get(QuietRestartConfig.WEB_CHAT);
    }

    private static synchronized void add(UUID player, String name, String text, boolean web) {
        lines.add(new Line(nextId(), player, name, text, web, null));
        if (lines.size() > KEEP) lines.remove();
    }

    /** Something only this player sees on the page, like what a command answered. */
    static synchronized void tell(UUID player, String text) {
        output.add(new Line(nextId(), null, null, text, false, player));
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
            if (l.web) o.addProperty("web", true);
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
        add(user.id(), user.name(), message.getString(), true);
        // Players' own mod turns this into a line with a head. The skin is for people who aren't in the game.
        String skin = WebSkins.urlOf(user.id());
        server.getPlayerList().broadcastSystemMessage(Component.translatableWithFallback(WEB_KEY, "[Web] <%s> %s",
                user.name(), message, skin == null ? "" : skin), false);
        return null;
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
        add(event.getPlayer().getUUID(), event.getPlayer().getGameProfile().getName(), event.getMessage().getString(), false);
    }

    @SubscribeEvent
    public static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        WebSkins.remember(p.getGameProfile());
        add(p.getUUID(), null, p.getGameProfile().getName() + " joined the game", false);
    }

    @SubscribeEvent
    public static void onLeave(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            add(p.getUUID(), null, p.getGameProfile().getName() + " left the game", false);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && p.level().getGameRules().getBoolean(GameRules.RULE_SHOWDEATHMESSAGES)) {
            add(p.getUUID(), null, p.getCombatTracker().getDeathMessage().getString(), false);
        }
    }

    @SubscribeEvent
    public static void onAdvancement(AdvancementEvent.AdvancementEarnEvent event) {
        var display = event.getAdvancement().getDisplay();
        if (event.getEntity() instanceof ServerPlayer p && display != null && display.shouldAnnounceChat()
                && p.level().getGameRules().getBoolean(GameRules.RULE_ANNOUNCE_ADVANCEMENTS)) {
            add(p.getUUID(), null, p.getGameProfile().getName() + " earned " + display.getTitle().getString(), false);
        }
    }
}
