package com.quietrestart;

import com.google.gson.Gson;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What the public chat keeps through a restart, in a file next to the world: the last messages, who has played
 * here, and pings for players who weren't there. Private messages are never written down. Server thread only.
 */
final class ChatStore {
    private static final Gson GSON = new Gson();
    private static final int SAVE_EVERY_TICKS = 1200, MAX_PLAYERS = 1000, MAX_MISSED = 20, MAX_WRITTEN = 500;
    static final long KEEP_MS = 7L * 24 * 3600 * 1000;

    /** The file. */
    private static final class Saved {
        List<WebChat.Line> lines = new ArrayList<>();
        /** The last one to join comes last. */
        Map<UUID, String> players = new LinkedHashMap<>();
        Map<UUID, List<WebChat.Line>> missed = new HashMap<>();
        /** Who wrote which message in the other Discord channels. */
        Map<String, UUID> written = new LinkedHashMap<>();
    }

    private static Saved saved = new Saved();
    private static Path file = null;
    private static boolean changed = false;
    private static int ticks = 0;
    private static final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task, "QuietRestart chat file");
        t.setDaemon(true);
        return t;
    });

    private ChatStore() {}

    static void start(MinecraftServer server) {
        file = server.getWorldPath(LevelResource.ROOT).resolve("quietrestart-chat.json");
        saved = new Saved();
        changed = false;
        try {
            Saved read = Files.exists(file) ? GSON.fromJson(Files.readString(file), Saved.class) : null;
            if (read != null) {
                if (read.players != null) read.players.forEach((id, name) -> {
                    if (id != null && name != null) saved.players.put(id, name);
                });
                if (read.lines != null) saved.lines.addAll(usable(read.lines));
                if (read.written != null) read.written.forEach((id, player) -> {
                    if (id != null && player != null) saved.written.put(id, player);
                });
                if (read.missed != null) read.missed.forEach((id, list) -> {
                    if (id != null && list != null) saved.missed.put(id, usable(list));
                });
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[QuietRestart] Could not read the earlier chat: " + e.getClass().getSimpleName());
        }
        WebChat.restore(saved.lines);
    }

    private static List<WebChat.Line> usable(List<WebChat.Line> lines) {
        long oldest = System.currentTimeMillis() - KEEP_MS;
        List<WebChat.Line> out = new ArrayList<>();
        for (WebChat.Line l : lines) if (l != null && l.id > oldest && l.isWhole()) out.add(l);
        return out;
    }

    static void touch() {
        changed = true;
    }

    static void tick() {
        if (++ticks % SAVE_EVERY_TICKS == 0) save();
    }

    static void stop() {
        save();
        try { // the server is about to end, so wait for it
            writer.submit(() -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    private static void save() {
        if (!changed || file == null) return;
        changed = false;
        saved.lines = WebChat.publicLines();
        String json = GSON.toJson(saved);
        Path to = file;
        writer.execute(() -> {
            try {
                Path next = to.resolveSibling(to.getFileName() + ".tmp");
                Files.writeString(next, json);
                Files.move(next, to, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                System.err.println("[QuietRestart] Could not save the chat: " + e.getClass().getSimpleName());
            }
        });
    }

    // ---- Players ----

    static void joined(UUID id, String name) {
        saved.players.values().removeIf(name::equalsIgnoreCase); // someone took over an old name
        saved.players.remove(id);
        saved.players.put(id, name);
        if (saved.players.size() > MAX_PLAYERS) saved.players.remove(saved.players.keySet().iterator().next());
        touch();
    }

    /** Everyone who has played here. */
    static Map<UUID, String> players() {
        return saved.players;
    }

    // ---- Pings for players who aren't there ----

    static void missed(UUID player, WebChat.Line line) {
        List<WebChat.Line> list = saved.missed.computeIfAbsent(player, p -> new ArrayList<>());
        list.add(line);
        if (list.size() > MAX_MISSED) list.remove(0);
        touch();
    }

    /** Deleted everywhere. */
    static void forget(long line) {
        saved.missed.values().forEach(list -> list.removeIf(l -> l.id == line));
        touch();
    }

    /** After a restart these are copies of the messages in the chat. */
    static void changed(WebChat.Line now) {
        saved.missed.values().forEach(list -> list.replaceAll(l -> l.id == now.id ? now : l));
        touch();
    }

    static void wrote(String message, UUID player) {
        saved.written.put(message, player);
        if (saved.written.size() > MAX_WRITTEN) saved.written.remove(saved.written.keySet().iterator().next());
        touch();
    }

    static UUID writerOf(String message) {
        return saved.written.get(message);
    }

    static List<WebChat.Line> takeMissed(UUID player) {
        List<WebChat.Line> list = saved.missed.remove(player);
        if (list == null) return List.of();
        touch();
        return list;
    }
}
