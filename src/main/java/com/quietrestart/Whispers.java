package com.quietrestart;

import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Private messages with someone who is only on the web page, or away with a connected Discord account: those get
 * them from the bot. Between two players in the game, the game's own /msg does it. They only go to the two people,
 * and are never saved here or shown in the Discord channel.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID)
public final class Whispers {
    /** Followed by "in" or "out". The arguments are the other person's name, the message and the writer's skin. */
    public static final String KEY = "quietrestart.chat.private.";
    private static final Pattern COMMAND = Pattern.compile("/?(?:minecraft:)?(?:msg|tell|w)\\s+(\\w{1,16})\\s+(\\S.*)");

    private Whispers() {}

    /** Pairs who already know that their messages go to Discord. */
    private static final Set<String> told = new HashSet<>();

    /** Someone who can be reached: in the game, on the page, or with a connected Discord account. */
    private record Person(UUID id, String name) {}

    private static Person find(MinecraftServer server, String name) {
        ServerPlayer player = server.getPlayerList().getPlayerByName(name);
        if (player != null) return new Person(player.getUUID(), player.getGameProfile().getName());
        WebChat.Visitor visitor = WebChat.visitor(name);
        if (visitor != null) return new Person(visitor.id(), visitor.name());
        var link = DiscordBridge.canMessage() ? DiscordLinks.named(name) : null;
        return link == null || link.getValue().quiet() ? null : new Person(link.getKey(), link.getValue().player());
    }

    /** From someone in the game. Anything the game can deliver itself is left to it. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCommand(CommandEvent event) {
        if (!ConfigEdits.chat()) return;
        Matcher m = COMMAND.matcher(event.getParseResults().getReader().getString());
        if (!m.matches() || !(event.getParseResults().getContext().getSource().getEntity() instanceof ServerPlayer from)) return;
        MinecraftServer server = from.getServer();
        if (server.getPlayerList().getPlayerByName(m.group(1)) != null) return;
        Person to = find(server, m.group(1));
        if (to == null || to.id.equals(from.getUUID())) return;
        event.setCanceled(true);
        String text = clean(m.group(2));
        if (text.isEmpty()) return;
        if (WebChat.isTooFast(from.getUUID())) from.sendSystemMessage(RestartMessages.status("Slow down a little."));
        else deliver(server, new Person(from.getUUID(), from.getGameProfile().getName()), to, text, true).thenAccept(problem -> {
            if (problem != null) from.sendSystemMessage(RestartMessages.status(problem));
        });
    }

    /**
     * From the web page. Returns null if this isn't a private message, an empty text when
     * it's on its way, and otherwise what went wrong.
     */
    static String fromWeb(MinecraftServer server, WebLogins.User user, String command) {
        Matcher m = COMMAND.matcher(command);
        if (!m.matches() || !WebChat.isOn()) return null;
        String text = clean(m.group(2));
        if (text.isEmpty()) return "Type a message first.";
        if (text.length() > WebChat.MAX_LENGTH) return "That message is too long.";
        Person to = find(server, m.group(1));
        if (to == null) return m.group(1) + " isn't in the game or on this page right now.";
        if (to.id.equals(user.id())) return "That's you.";
        if (WebChat.isTooFast(user.id())) return "Slow down a little.";
        deliver(server, new Person(user.id(), user.name()), to, text, true).thenAccept(problem -> {
            if (problem != null) WebChat.tell(user.id(), problem);
        });
        return "";
    }

    /** An answer written to the bot. Gives back what went wrong, or null. Server thread only. */
    static CompletableFuture<String> fromDiscord(MinecraftServer server, UUID from, String fromName, UUID to, String typed) {
        String text = Emojis.cut(clean(typed), WebChat.MAX_LENGTH), name = ChatStore.players().get(to);
        ServerPlayer player = server.getPlayerList().getPlayer(to);
        DiscordLinks.Link link = DiscordLinks.all().get(to);
        if (name == null) name = player != null ? player.getGameProfile().getName() : link != null ? link.player() : "That player";
        if (server.getPlayerList().getBans().isBanned(new com.mojang.authlib.GameProfile(from, fromName))) return CompletableFuture.completedFuture("You are banned from the server.");
        if (text.isEmpty()) return CompletableFuture.completedFuture("Only text gets through to Minecraft.");
        if (WebChat.isTooFast(from)) return CompletableFuture.completedFuture("Slow down a little.");
        if (player == null && !WebChat.isVisiting(to) && (link == null || link.quiet())) return CompletableFuture.completedFuture(DiscordText.escape(name) + " isn't in the game right now.");
        return deliver(server, new Person(from, fromName), new Person(to, name), text, false);
    }

    private static String clean(String text) {
        return SharedConstants.filterText(text).replace("\u00a7", "").strip();
    }

    /** Completes on the server thread. */
    private static CompletableFuture<String> deliver(MinecraftServer server, Person from, Person to, String text, boolean echo) {
        if (server.getPlayerList().getPlayer(to.id) != null || WebChat.isVisiting(to.id)) {
            show(server, to.id, from.id, from.id, from.name, "in", text);
            if (echo) show(server, from.id, to.id, from.id, to.name, "out", text);
            return CompletableFuture.completedFuture(null);
        }
        DiscordLinks.Link link = DiscordLinks.all().get(to.id);
        if (link == null) return CompletableFuture.completedFuture(to.name + " just left.");
        return DiscordBridge.whisper(link, from.id, from.name, Emojis.finish(text)).thenApplyAsync(problem -> {
            if (problem != null || !echo) return problem;
            show(server, from.id, to.id, from.id, to.name, "out", text);
            String note = to.name + " isn't here, so they get this on Discord.";
            ServerPlayer player = server.getPlayerList().getPlayer(from.id);
            if (told.add(from.id + " " + to.id)) {
                if (player != null) player.sendSystemMessage(RestartMessages.status(note));
                else WebChat.tell(from.id, note);
            }
            return null;
        }, server);
    }

    private static void show(MinecraftServer server, UUID reader, UUID other, UUID writer, String otherName, String way, String text) {
        ServerPlayer player = server.getPlayerList().getPlayer(reader);
        if (player != null) {
            String skin = WebSkins.urlOf(other);
            player.sendSystemMessage(Component.translatableWithFallback(KEY + way,
                    way.equals("in") ? "%s whispers to you: %s" : "You whisper to %s: %s", otherName, Emojis.show(text), skin == null ? "" : skin));
        }
        WebChat.whisper(reader, other, otherName, way, Emojis.finish(text));
    }
}
