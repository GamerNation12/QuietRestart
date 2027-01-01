package com.quietrestart;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.UUID;

/**
 * How many different players joined in the last 30 days, for this mod's author. It only counts on servers where
 * the author is an operator, and the numbers stay in a file there.
 */
final class MonthlyPlayers {
    private static final String AUTHOR = "GamerNation12";
    private static final int DAYS = 30;
    private static final long DAY_MS = 86_400_000L;
    /** Each player's id and the day they were last here. Null until it's needed. Server thread only. */
    private static Properties seen = null;

    private MonthlyPlayers() {}

    static boolean maySee(MinecraftServer server, String name, boolean operator) {
        return operator && AUTHOR.equals(name) && counts(server);
    }

    private static boolean counts(MinecraftServer server) {
        return server != null && server.isDedicatedServer() && Arrays.asList(server.getPlayerList().getOps().getUserList()).contains(AUTHOR);
    }

    static void reset() {
        seen = null;
    }

    static void saw(ServerPlayer player) {
        if (!counts(player.server)) return;
        load(player.server);
        String today = Long.toString(today());
        if (!today.equals(seen.setProperty(player.getUUID().toString(), today))) save();
    }

    static int count(MinecraftServer server) {
        load(server);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) saw(p); // some stay for days
        return (int) seen.values().stream().filter(day -> isRecent(day.toString())).count();
    }

    private static long today() {
        return System.currentTimeMillis() / DAY_MS;
    }

    private static boolean isRecent(String day) {
        return day.matches("\\d{1,9}") && today() - Long.parseLong(day) < DAYS;
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-players.properties");
    }

    private static void load(MinecraftServer server) {
        if (seen != null) return;
        seen = new Properties();
        try {
            if (Files.exists(file())) {
                try (var in = Files.newInputStream(file())) {
                    seen.load(in);
                }
                return;
            }
            // The first time: the world knows when it last saved each player.
            try (var saves = Files.newDirectoryStream(server.getWorldPath(LevelResource.PLAYER_DATA_DIR), "*.dat")) {
                for (Path p : saves) {
                    try {
                        UUID id = UUID.fromString(p.getFileName().toString().replace(".dat", ""));
                        seen.setProperty(id.toString(), Long.toString(Files.getLastModifiedTime(p).toMillis() / DAY_MS));
                    } catch (IllegalArgumentException e) {
                        // not a player's file
                    }
                }
            }
            save();
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[QuietRestart] Could not read the monthly players: " + e.getClass().getSimpleName());
        }
    }

    private static void save() {
        seen.values().removeIf(day -> !isRecent(day.toString()));
        try (var out = Files.newOutputStream(file())) {
            seen.store(out, "The day each player was last here, for the last " + DAYS + " days");
        } catch (IOException e) {
            System.err.println("[QuietRestart] Could not save the monthly players: " + e.getClass().getSimpleName());
        }
    }
}
