package com.quietrestart;

import com.quietrestart.network.C2SDiscordPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CDiscordPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** The server's side of the bot's page in the settings: takes the token, lists the channels, connects one. */
public final class DiscordSetup {
    private static boolean busy = false; // server thread only

    private DiscordSetup() {}

    public static void handle(ServerPlayer player, C2SDiscordPacket packet) {
        MinecraftServer mc = player.getServer();
        if (mc == null || !DiscordCommand.mayManage(player)) return;
        if (busy) {
            answer(player, "Still working on the last step. Try again in a moment.", List.of());
            return;
        }
        busy = true;
        step(mc, player, packet)
                .exceptionally(e -> "Could not reach Discord. Try again in a moment.")
                .thenCompose(note -> DiscordBridge.channels().exceptionally(e -> List.of())
                        .thenAcceptAsync(channels -> answer(player, note, channels), mc))
                .whenCompleteAsync((done, error) -> busy = false, mc);
    }

    /** Gives what went wrong, or an empty text. */
    private static CompletableFuture<String> step(MinecraftServer mc, ServerPlayer player, C2SDiscordPacket packet) {
        String value = packet.value().strip();
        return switch (packet.action()) {
            case SHOW -> DiscordBridge.refresh().thenCompose(done -> DiscordBridge.checkAllowed());
            case TOKEN -> {
                String token = DiscordSettings.cleanToken(value);
                if (token.isEmpty()) yield CompletableFuture.completedFuture("That isn't a bot token. Copy it from your bot's Bot page.");
                yield DiscordBridge.checkToken(token).thenComposeAsync(wrong -> {
                    if (!wrong.isEmpty() || !DiscordCommand.mayManage(player)) return CompletableFuture.completedFuture(wrong);
                    DiscordCommand.claim(player); // first, because it saves the file as it is
                    DiscordBridge.saveToken(token);
                    return DiscordBridge.refresh().thenCompose(done -> DiscordBridge.checkAllowed());
                }, mc);
            }
            case CHANNEL -> {
                DiscordCommand.claim(player);
                yield DiscordBridge.choose(value);
            }
            case MORE -> {
                DiscordCommand.claim(player);
                yield DiscordBridge.toggleMore(value);
            }
            case OFF -> {
                DiscordBridge.unlink();
                yield CompletableFuture.completedFuture("");
            }
        };
    }

    private static void answer(ServerPlayer player, String note, List<S2CDiscordPacket.Channel> channels) {
        if (player.hasDisconnected() || !DiscordCommand.mayManage(player)) return;
        boolean ready = DiscordBridge.isReady();
        ModNetwork.sendDiscord(player, new S2CDiscordPacket(DiscordBridge.state(), player.getServer().usesAuthentication(),
                ready ? DiscordBridge.botName() : "", ready ? DiscordBridge.inviteUrl() : "",
                note.isEmpty() ? DiscordBridge.problem() : note, DiscordBridge.channel(), channels, DiscordBridge.more()));
    }
}
