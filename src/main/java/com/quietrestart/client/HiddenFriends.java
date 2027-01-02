package com.quietrestart.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/** Friends the player doesn't want to see in the DMs tab. Only kept on this PC; Discord and the friends don't know. */
final class HiddenFriends {
    private static Set<Long> all = null;

    private HiddenFriends() {}

    private static Path file() {
        return DiscordDms.folder().resolve("hidden.txt");
    }

    private static Set<Long> all() {
        if (all != null) return all;
        all = new LinkedHashSet<>();
        try {
            if (Files.exists(file())) for (String line : Files.readAllLines(file())) if (line.matches("\\d{1,19}")) all.add(Long.parseLong(line));
        } catch (IOException e) {
            System.err.println("[QuietRestart] Could not read the hidden friends: " + e.getClass().getSimpleName());
        }
        return all;
    }

    static boolean has(long id) {
        return all().contains(id);
    }

    static void set(Collection<Long> people, boolean hidden) {
        if (hidden) all().addAll(people);
        else all().removeAll(people);
        try {
            Files.createDirectories(file().getParent());
            Files.write(file(), all().stream().map(String::valueOf).toList());
        } catch (IOException e) {
            System.err.println("[QuietRestart] Could not save the hidden friends: " + e.getClass().getSimpleName());
        }
    }
}
