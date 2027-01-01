package com.quietrestart;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Who is logged in to the web console. A player gets a one-time code in the game and types it on the
 * page, so there are no passwords, and only someone who can join as that player can log in as them.
 *
 * Browsers get a random key. Only its hash is kept, so the file can't be used to log in.
 */
final class WebLogins {
    static final int CODE_MINUTES = 3;
    private static final long CODE_MS = TimeUnit.MINUTES.toMillis(CODE_MINUTES);
    private static final long LOGIN_MS = TimeUnit.DAYS.toMillis(30);
    private static final int MAX_PER_PLAYER = 5;
    private static final int TRIES_PER_MINUTE = 10;
    private static final String LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"; // none that look alike
    private static final SecureRandom RANDOM = new SecureRandom();

    private record Code(UUID id, String name, long until) {}

    /** Public fields for Gson. */
    static final class Login {
        UUID id;
        String name;
        String skin;
        long until;
    }

    /** What someone may do right now. */
    record User(UUID id, String name, int level, ServerPlayer inGame) {
        boolean operator() {
            return level >= 2;
        }
    }

    private static final Map<String, Code> codes = new HashMap<>();
    private static final Map<String, Integer> tries = new HashMap<>();
    private static long triesSince = 0L;
    private static Map<String, Login> logins = null; // by the hash of the browser's key

    private WebLogins() {}

    /** A new code for this player. Any earlier one stops working. */
    static synchronized String newCode(ServerPlayer player) {
        long now = System.currentTimeMillis();
        codes.values().removeIf(c -> c.until < now || c.id.equals(player.getUUID()));
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 8; i++) code.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
        codes.put(code.toString(), new Code(player.getUUID(), player.getGameProfile().getName(), now + CODE_MS));
        return code.insert(4, '-').toString();
    }

    /** False when this address guessed too often in the last minute. */
    static synchronized boolean mayTry(String address) {
        long now = System.currentTimeMillis();
        if (now - triesSince > 60_000L) {
            tries.clear();
            triesSince = now;
        }
        return tries.merge(address, 1, Integer::sum) <= TRIES_PER_MINUTE;
    }

    /** Trades a code for a browser key, or returns null. Each code works once. */
    static synchronized String logIn(String typed) {
        String wanted = typed.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        Code code = codes.remove(wanted);
        long now = System.currentTimeMillis();
        return code == null || code.until < now ? null : logIn(code.id, code.name);
    }

    /** A browser key for a player who proved who they are. */
    static synchronized String logIn(UUID id, String name) {
        long now = System.currentTimeMillis();
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        Login login = new Login();
        login.id = id;
        login.name = name;
        login.skin = WebSkins.urlOf(id);
        login.until = now + LOGIN_MS;
        Map<String, Login> all = all();
        all.values().removeIf(l -> l.until < now);
        long mine = all.values().stream().filter(l -> l.id.equals(id)).count();
        for (Iterator<Login> it = all.values().iterator(); mine >= MAX_PER_PLAYER && it.hasNext(); ) {
            if (it.next().id.equals(id)) { // the oldest comes first
                it.remove();
                mine--;
            }
        }
        all.put(hash(key), login);
        save();
        return key;
    }

    static synchronized void logOut(String key) {
        if (key != null && all().remove(hash(key)) != null) save();
    }

    /** Logs a player out of every browser. */
    static synchronized int logOutEverywhere(UUID id) {
        int before = all().size();
        all().values().removeIf(l -> l.id.equals(id));
        codes.values().removeIf(c -> c.id.equals(id));
        if (all().size() != before) save();
        return before - all().size();
    }

    private static synchronized Login find(String key) {
        Login login = key == null ? null : all().get(hash(key));
        return login == null || login.until < System.currentTimeMillis() ? null : login;
    }

    /**
     * The player behind a browser key, or null. Asked again for every request, so being banned or
     * losing operator counts at once. Server thread only.
     */
    static User user(MinecraftServer server, String key) {
        Login login = find(key);
        if (login == null) return null;
        GameProfile profile = new GameProfile(login.id, login.name);
        PlayerList players = server.getPlayerList();
        if (players.getBans().isBanned(profile)) return null;
        if (players.isUsingWhitelist() && !players.isWhiteListed(profile)) return null;
        ServerPlayer inGame = players.getPlayer(login.id);
        if (inGame == null) WebSkins.remember(login.id, login.skin);
        return new User(login.id, login.name, server.getProfilePermissions(profile), inGame);
    }

    private static String hash(String key) {
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sum);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has it
        }
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-web-logins.json");
    }

    private static Map<String, Login> all() {
        if (logins != null) return logins;
        logins = new LinkedHashMap<>();
        if (!Files.exists(file())) return logins;
        try {
            Map<String, Login> read = new Gson().fromJson(Files.readString(file()),
                    new TypeToken<LinkedHashMap<String, Login>>() {}.getType());
            if (read != null) logins.putAll(read);
            logins.values().removeIf(l -> l == null || l.id == null || l.name == null);
        } catch (IOException | RuntimeException e) {
            System.err.println("[QuietRestart] Could not read the web logins, so everyone has to log in again: " + e);
        }
        return logins;
    }

    private static void save() {
        try {
            Files.writeString(file(), new Gson().toJson(logins));
        } catch (IOException e) {
            System.err.println("[QuietRestart] Could not save the web logins: " + e);
        }
    }
}
