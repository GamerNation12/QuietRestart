package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.quietrestart.network.C2SPickerPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CPickerPacket;
import net.minecraft.server.level.ServerPlayer;

/** The server's side of the emoji and GIF picker, in the game and on the web page. */
public final class Picker {
    private static final int MAX_SIDE = 4096;

    private Picker() {}

    /** KLIPY's keys are made to be used in apps and web pages, so players get to see this one. */
    public static String cleanKey(String typed) {
        String key = typed.strip();
        return key.matches("[\\w\\-]{8,128}") ? key : "";
    }

    private static String key() {
        return cleanKey(ConfigEdits.get(QuietRestartConfig.KLIPY_KEY));
    }

    public static void handle(ServerPlayer player, C2SPickerPacket packet) {
        switch (packet.action()) {
            case OPEN -> answer(player);
            case KEY -> {
                String key = cleanKey(packet.value());
                if (!player.hasPermissions(2) || key.isEmpty()) return;
                ConfigEdits.set(QuietRestartConfig.KLIPY_KEY, key);
                QuietRestartConfig.SPEC.save();
                System.out.println("[QuietRestart] " + player.getGameProfile().getName() + " turned on GIF search");
                answer(player);
            }
            case GIF -> {
                String error = WebChat.gif(player.getServer(), player.getUUID(), player.getGameProfile().getName(), player, false, packet.value(), 0L);
                if (error != null) player.sendSystemMessage(RestartMessages.status(error));
            }
        }
    }

    private static void answer(ServerPlayer player) {
        ModNetwork.sendPicker(player, new S2CPickerPacket(key(), player.hasPermissions(2), Emojis.customList()));
    }

    static String forWeb() {
        JsonObject out = new JsonObject();
        out.addProperty("key", key());
        JsonArray emojis = new JsonArray();
        Emojis.customList().forEach(emojis::add);
        out.add("emojis", emojis);
        return out.toString();
    }

    /** The GIF someone picked, or null if it isn't from a site for GIFs. */
    static ChatPicture read(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            String link = o.get("link").getAsString(), show = o.get("show").getAsString();
            int w = o.get("width").getAsInt(), h = o.get("height").getAsInt();
            if (!ChatPicture.isLastingGif(link, show) || w < 1 || h < 1 || w > MAX_SIDE || h > MAX_SIDE) return null;
            return new ChatPicture(link, show, link.contains(".gif") ? link : "", w, h);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
