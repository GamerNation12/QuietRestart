package com.quietrestart;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Minecraft player -> DJ Scratch profile, kept in config/quietrestart-fm-links.json. Server thread only. */
final class FmLinks {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** {@code discordId} may be empty; it only makes lookups faster. */
    record Link(String name, String discordId) {}

    private static Map<UUID, Link> links = new HashMap<>();

    private FmLinks() {}

    static void load() {
        links = new HashMap<>();
        Path file = file();
        if (!Files.exists(file)) return;
        try {
            for (Map.Entry<String, JsonElement> e : JsonParser.parseString(Files.readString(file))
                    .getAsJsonObject().entrySet()) {
                // Version 1.3 stored just the name.
                Link link = e.getValue().isJsonPrimitive() ? new Link(e.getValue().getAsString(), "")
                        : new Link(e.getValue().getAsJsonObject().get("name").getAsString(),
                                e.getValue().getAsJsonObject().get("discordId").getAsString());
                links.put(UUID.fromString(e.getKey()), link);
            }
        } catch (Exception e) {
            System.err.println("[QuietRestart] Could not read " + file + ": " + e.getMessage());
        }
    }

    static Link get(UUID player) {
        return links.get(player);
    }

    static void set(UUID player, String name, String discordId) {
        links.put(player, new Link(name, discordId));
        save();
    }

    static boolean remove(UUID player) {
        boolean had = links.remove(player) != null;
        if (had) save();
        return had;
    }

    private static void save() {
        Path file = file();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            JsonObject root = new JsonObject();
            links.forEach((id, link) -> {
                JsonObject o = new JsonObject();
                o.addProperty("name", link.name());
                o.addProperty("discordId", link.discordId());
                root.add(id.toString(), o);
            });
            Files.writeString(tmp, GSON.toJson(root));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            System.err.println("[QuietRestart] Could not save " + file + ": " + e.getMessage());
        }
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-fm-links.json");
    }
}
