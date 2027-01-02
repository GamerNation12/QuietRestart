package com.quietrestart.client;

import com.sun.jna.platform.win32.Crypt32Util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Keeps the Discord login between games. Windows encrypts it, so it's useless on another PC or Windows account.
 * It starts with the number of the Discord app it belongs to, because another app can't use it. */
final class DiscordLogin {
    private static final String SPLIT = "\n";

    private DiscordLogin() {}

    private static Path file() {
        return DiscordDms.folder().resolve("login.dat");
    }

    static boolean exists() {
        return Files.isRegularFile(file());
    }

    static void save(String token) {
        token = DiscordDms.app() + SPLIT + token;
        try {
            Files.write(file(), Crypt32Util.cryptProtectData(token.getBytes(StandardCharsets.UTF_8)));
        } catch (IOException | RuntimeException | LinkageError e) {
            forget(); // never half a login: the player logs in again next time
        }
    }

    /** The saved login, or "". */
    static String read() {
        try {
            if (!exists()) return "";
            String all = new String(Crypt32Util.cryptUnprotectData(Files.readAllBytes(file())), StandardCharsets.UTF_8), start = DiscordDms.app() + SPLIT;
            if (all.startsWith(start)) return all.substring(start.length());
            forget(); // from before the mod changed its app
            return "";
        } catch (IOException | RuntimeException | LinkageError e) {
            return "";
        }
    }

    static void forget() {
        try {
            Files.deleteIfExists(file());
        } catch (IOException ignored) {
            // Logging out also ends the login on Discord's side.
        }
    }
}
