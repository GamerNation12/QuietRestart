package com.quietrestart;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Which Discord account belongs to which player. Players connect theirs on the web page, where Discord itself says who they are. */
final class DiscordLinks {
    /** {@code player} is the name in the game, {@code id} and {@code user} are from Discord. */
    record Link(String player, String id, String user) {}

    private static final String INVITED = "quietrestartDiscordInvites";
    private static final int MAX_INVITES = 3, INVITE_AFTER_SECONDS = 6;

    private static Map<UUID, Link> all = null;

    private DiscordLinks() {}

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-discord-players.json");
    }

    static synchronized Map<UUID, Link> all() {
        if (all != null) return all;
        all = new ConcurrentHashMap<>();
        if (!Files.exists(file())) return all;
        try {
            Map<UUID, Link> read = new Gson().fromJson(Files.readString(file()), new TypeToken<Map<UUID, Link>>() {}.getType());
            if (read != null) read.forEach((uuid, l) -> {
                if (uuid != null && l != null && l.player != null && l.user != null && l.id != null && l.id.matches("\\d{5,21}")) all.put(uuid, l);
            });
        } catch (IOException | RuntimeException e) {
            System.err.println("[QuietRestart] Could not read the connected Discord accounts: " + e);
        }
        return all;
    }

    /** The player with this Discord account, or null. */
    static String playerOf(String id) {
        for (Link l : all().values()) if (l.id.equals(id)) return l.player;
        return null;
    }

    /** One account each: connecting it to another player takes it away from the first. */
    static synchronized void connect(UUID player, Link link) {
        all().values().removeIf(l -> l.id.equals(link.id));
        all().put(player, link);
        save();
    }

    static synchronized boolean disconnect(UUID player) {
        if (all().remove(player) == null) return false;
        save();
        return true;
    }

    /** Players can change their name. */
    static synchronized void joined(UUID player, String name) {
        Link l = all().get(player);
        if (l == null || l.player.equals(name)) return;
        all().put(player, new Link(name, l.id, l.user));
        save();
    }

    /** Tells a player who just joined that they can connect, a few times at most. Waits until the other messages are through. */
    static void invite(ServerPlayer joined) {
        MinecraftServer server = joined.getServer();
        UUID id = joined.getUUID();
        CompletableFuture.delayedExecutor(INVITE_AFTER_SECONDS, TimeUnit.SECONDS).execute(() -> server.execute(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || all().containsKey(id) || !DiscordBridge.canConnect()) return;
            CompoundTag data = player.getPersistentData(), kept = data.getCompound(Player.PERSISTED_NBT_TAG); // survives dying
            int before = kept.getInt(INVITED);
            if (before >= MAX_INVITES) return;
            kept.putInt(INVITED, before + 1);
            data.put(Player.PERSISTED_NBT_TAG, kept);
            player.sendSystemMessage(Component.empty().append(RestartMessages.titled("Connect your Discord account"))
                    .append(Component.literal("\n  Hear it in the game when someone pings you on Discord.").withStyle(ChatFormatting.GRAY))
                    .append("\n  ").append(Component.literal("\u25b6 Click here to start").withStyle(s -> s
                            .withColor(ChatFormatting.GREEN).withBold(true).withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/qr login"))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    Component.literal("Gives you a link to the web page.\nPress Connect Discord there."))))));
        }));
    }

    private static void save() {
        try {
            Path next = file().resolveSibling("quietrestart-discord-players.json.tmp");
            Files.writeString(next, new Gson().toJson(all), StandardCharsets.UTF_8);
            Files.move(next, file(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("[QuietRestart] Could not save the connected Discord accounts: " + e);
        }
    }
}
