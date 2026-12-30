package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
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
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The game's public chat for the web console, both ways. Only the last messages are kept, in memory.
 * Private messages never get here: the game doesn't send them through ServerChatEvent.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID)
public final class WebChat {
    static final int MAX_LENGTH = 256; // like the game's own chat
    private static final int KEEP = 100;
    private static final int BURST = 4;
    private static final long REFILL_MS = 1500L;

    private record Line(long id, UUID player, String name, String text, boolean web) {}

    private static final Deque<Line> lines = new ArrayDeque<>();
    private static final Map<UUID, Long> busyUntil = new HashMap<>();
    private static long lastId = 0L;
    private static boolean fromWeb = false;

    private WebChat() {}

    static boolean isOn() {
        return ConfigEdits.get(QuietRestartConfig.WEB_CHAT);
    }

    private static synchronized void add(UUID player, String name, String text, boolean web) {
        // Based on the clock, so numbers keep rising after a restart and open pages just carry on.
        lastId = Math.max(lastId + 1, System.currentTimeMillis());
        lines.add(new Line(lastId, player, name, text, web));
        if (lines.size() > KEEP) lines.remove();
    }

    static synchronized JsonArray since(long id) {
        JsonArray out = new JsonArray();
        for (Line l : lines) {
            if (l.id <= id) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", l.id);
            if (l.player != null) o.addProperty("player", l.player.toString());
            if (l.name != null) o.addProperty("name", l.name);
            o.addProperty("text", l.text);
            if (l.web) o.addProperty("web", true);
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
        long now = System.currentTimeMillis(), busy = Math.max(now, busyUntil.getOrDefault(user.id(), 0L));
        if (busy - now > REFILL_MS * (BURST - 1)) return "Slow down a little.";
        busyUntil.values().removeIf(t -> t < now);
        busyUntil.put(user.id(), busy + REFILL_MS);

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
        server.getPlayerList().broadcastSystemMessage(Component.literal("[Web] ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal("<" + user.name() + "> ").withStyle(ChatFormatting.WHITE))
                .append(Component.empty().withStyle(ChatFormatting.WHITE).append(message)), false);
        return null;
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
