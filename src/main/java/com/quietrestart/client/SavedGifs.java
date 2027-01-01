package com.quietrestart.client;

import com.google.gson.Gson;
import com.quietrestart.ChatPicture;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** The GIFs this player saved in the picker, newest first. They stay on this computer and work on every server. */
final class SavedGifs {
    private static final int MAX = 200;
    private static final Gson GSON = new Gson();
    private static List<ChatPicture> all = null;

    private SavedGifs() {}

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-gifs.json");
    }

    static List<ChatPicture> all() {
        if (all != null) return all;
        all = new ArrayList<>();
        try {
            if (Files.exists(file())) {
                ChatPicture[] read = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8), ChatPicture[].class);
                if (read != null) for (ChatPicture p : read) {
                    if (p != null && p.link() != null && p.show() != null && ChatPicture.isLastingGif(p.link(), p.show())
                            && p.width() > 0 && p.height() > 0 && all.size() < MAX) all.add(p);
                }
            }
        } catch (Exception e) {
            System.err.println("[QuietRestart] Could not read the saved GIFs: " + e);
        }
        return all;
    }

    static boolean has(ChatPicture gif) {
        return all().stream().anyMatch(p -> p.link().equals(gif.link()));
    }

    /** Saves it, or takes it out again. */
    static void toggle(ChatPicture gif) {
        if (!all().removeIf(p -> p.link().equals(gif.link()))) {
            all.add(0, new ChatPicture(gif.link(), gif.show(), "", gif.width(), gif.height()));
            if (all.size() > MAX) all.remove(MAX);
        }
        try {
            // Never leaves half a file behind.
            Path next = file().resolveSibling("quietrestart-gifs.json.tmp");
            Files.writeString(next, GSON.toJson(all), StandardCharsets.UTF_8);
            Files.move(next, file(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            System.err.println("[QuietRestart] Could not save the GIFs: " + e);
        }
    }
}
