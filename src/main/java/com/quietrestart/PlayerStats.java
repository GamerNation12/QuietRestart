package com.quietrestart;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** What Minecraft already counts for every player, also for those who aren't online. Server thread only. */
final class PlayerStats {
    enum Kind {
        PLAY_TIME("Play time", "play_time"), DEATHS("Deaths", "deaths"), MOBS("Monsters and animals killed", "mob_kills"),
        PLAYERS("Players killed", "player_kills"), WALKED("Distance walked", "walk_one_cm"), JUMPS("Jumps", "jump");

        final String title, key;

        Kind(String title, String key) {
            this.title = title;
            this.key = "minecraft:" + key;
        }

        String show(long n) {
            if (this == PLAY_TIME) return n / 72000 > 0 ? n / 72000 + "h " + n / 1200 % 60 + "m" : n / 1200 + "m";
            if (this == WALKED) return n >= 100_000 ? String.format(Locale.ROOT, "%,.1f km", n / 100_000.0) : n / 100 + " m";
            return String.format(Locale.ROOT, "%,d", n);
        }
    }

    record Stats(Map<Kind, Long> counts) {
        long get(Kind k) {
            return counts.getOrDefault(k, 0L);
        }
    }

    private record Read(long changed, Stats stats) {}

    private static final int PLACES = 10;
    private static final Map<UUID, Read> read = new HashMap<>();

    private PlayerStats() {}

    /** Null if this player never played here. */
    static Stats of(MinecraftServer server, UUID id) {
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != null) {
            Map<Kind, Long> now = new EnumMap<>(Kind.class);
            for (Kind k : Kind.values()) {
                now.put(k, (long) p.getStats().getValue(net.minecraft.stats.Stats.CUSTOM.get(
                        net.minecraft.core.registries.BuiltInRegistries.CUSTOM_STAT.get(new net.minecraft.resources.ResourceLocation(k.key)))));
            }
            return new Stats(now);
        }
        Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(id + ".json");
        try {
            if (!Files.isRegularFile(file)) return null;
            long changed = Files.getLastModifiedTime(file).toMillis();
            Read before = read.get(id);
            if (before != null && before.changed == changed) return before.stats;
            Map<Kind, Long> counts = new EnumMap<>(Kind.class);
            JsonObject all = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonObject("stats");
            JsonObject custom = all == null ? null : all.getAsJsonObject("minecraft:custom");
            if (custom != null) for (Kind k : Kind.values()) if (custom.has(k.key)) counts.put(k, custom.get(k.key).getAsLong());
            Stats stats = new Stats(counts);
            read.put(id, new Read(changed, stats));
            return stats;
        } catch (Exception e) {
            return null; // half written, or not ours to understand
        }
    }

    static List<Map.Entry<String, Long>> top(MinecraftServer server, Kind kind) {
        List<Map.Entry<String, Long>> out = new ArrayList<>();
        for (Map.Entry<UUID, String> e : ChatStore.players().entrySet()) {
            Stats s = of(server, e.getKey());
            if (s != null && s.get(kind) > 0) out.add(Map.entry(e.getValue(), s.get(kind)));
        }
        out.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()));
        return out.subList(0, Math.min(PLACES, out.size()));
    }
}
