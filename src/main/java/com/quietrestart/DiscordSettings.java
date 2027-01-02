package com.quietrestart;

import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * The Discord bot's token and channel. They have a file of their own, because the token is as good as a
 * password: the player who manages the bot can send a new one, but it
 * is never sent back to anyone, and is only ever written in this file.
 */
record DiscordSettings(String token, String channel, String manager, List<String> more) {
    static final DiscordSettings NONE = new DiscordSettings("", "", "", List.of());
    /** So many other channels can show in the game. */
    static final int MAX_MORE = 10;
    static final String FILE = "quietrestart-discord.properties";

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE);
    }

    /** Makes an empty file the first time, so there is something to fill in. */
    static DiscordSettings load() {
        if (!Files.exists(path())) {
            NONE.save();
            return NONE;
        }
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(path())) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[QuietRestart] Could not read " + FILE + ": " + e.getClass().getSimpleName());
            return NONE;
        }
        String token = p.getProperty("token", "");
        String channel = p.getProperty("channel", "").strip();
        String manager = p.getProperty("manager", "").strip();
        // Anything else can't be sent as a header or an address.
        return new DiscordSettings(cleanToken(token), channel.matches("\\d{5,25}") ? channel : "",
                manager.matches("\\w{1,16}") ? manager : "",
                Arrays.stream(p.getProperty("more", "").split(",")).map(String::strip).filter(id -> id.matches("\\d{5,25}") && !id.equals(channel)).distinct().limit(MAX_MORE).toList());
    }

    /** An empty text if this can't be a token. */
    static String cleanToken(String typed) {
        String token = typed.strip().replaceFirst("(?i)^bot ", "");
        return token.matches("[\\w.-]+") ? token : "";
    }

    DiscordSettings withChannel(String next) {
        return new DiscordSettings(token, next, manager, more.stream().filter(id -> !id.equals(next)).toList());
    }

    DiscordSettings withMore(List<String> next) {
        return new DiscordSettings(token, channel, manager, List.copyOf(next));
    }

    void save() {
        try {
            Files.writeString(path(), "# Connects the chat to Discord. Set it up in the game with /qr settings, on the Discord tab.\n"
                    + "# The token is like a password. Don't share this file.\n"
                    + "token=" + token + "\n"
                    + "# Filled in by itself when you connect a channel.\n"
                    + "channel=" + channel + "\n"
                    + "# The only player who can see and change the Discord settings in the game. The first operator to connect the bot, if empty.\n"
                    + "manager=" + manager + "\n"
                    + "# Other channels that everyone in the game can read and write in, on the Servers page of the DMs tab.\n"
                    + "more=" + String.join(",", more) + "\n");
        } catch (IOException e) {
            System.err.println("[QuietRestart] Could not save " + FILE + ": " + e.getClass().getSimpleName());
        }
    }
}
