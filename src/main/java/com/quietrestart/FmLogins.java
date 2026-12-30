package com.quietrestart;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * /fm login: DJ Scratch gives a link for the player to open, and this asks every few seconds whether
 * they approved it there. The player never types a name, and only their own account can be linked.
 */
final class FmLogins {
    private static final long ASK_EVERY_SECONDS = 3L;
    private static final int MAX_FAILURES = 5;

    /** The login each player is busy with. A newer one replaces it. */
    private static final Map<UUID, DjScratchApi.Login> waiting = new ConcurrentHashMap<>();

    private FmLogins() {}

    /** {@code linked} runs on the server thread once the player is done on the website. */
    static CompletableFuture<DjScratchApi.Login> start(ServerPlayer player, Consumer<DjScratchApi.Linked> linked,
                                                       Runnable expired) {
        UUID id = player.getUUID();
        MinecraftServer server = player.getServer();
        return DjScratchApi.startLogin(player.getGameProfile().getName()).thenApply(login -> {
            waiting.put(id, login);
            long until = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(login.minutes());
            askLater(server, id, login, until, 0, linked, expired);
            return login;
        });
    }

    static void stop(UUID player) {
        waiting.remove(player);
    }

    private static void askLater(MinecraftServer server, UUID id, DjScratchApi.Login login, long until, int failures,
                                 Consumer<DjScratchApi.Linked> linked, Runnable expired) {
        DjScratchApi.later(ASK_EVERY_SECONDS, () -> {
            if (waiting.get(id) != login) return;
            if (!server.isRunning() || server.getPlayerList().getPlayer(id) == null) {
                waiting.remove(id, login);
                return;
            }
            DjScratchApi.LoginState state;
            int failed = failures;
            try {
                state = DjScratchApi.checkLogin(login);
                failed = 0;
            } catch (Exception e) { // the site may be back the next time
                state = new DjScratchApi.LoginState(null, ++failed > MAX_FAILURES);
            }
            DjScratchApi.Linked profile = state.linked();
            if (profile == null && !state.expired() && System.currentTimeMillis() < until) {
                askLater(server, id, login, until, failed, linked, expired);
            } else if (waiting.remove(id, login)) {
                server.execute(profile == null ? expired : () -> linked.accept(profile));
            }
        });
    }
}
