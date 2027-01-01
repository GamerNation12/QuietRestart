package com.quietrestart.client;

import com.quietrestart.QuietRestart;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

/** The active theme plus the few drawing helpers the screen and HUD share. */
final class GuiStyle {
    static final int TEXT = 0xFFF4F6F8;
    static final int SUBTEXT = 0xFFA6AFBB;
    static final int DISABLED_TEXT = 0xFF7D848E;
    static final int DANGER = 0xFFFF7A7A;
    static final int DANGER_FILL = 0xFF4A1B20;
    static final int DANGER_LINE = 0xFF8A353C;

    private static final ResourceLocation LOGO =
            ResourceLocation.fromNamespaceAndPath(QuietRestart.MOD_ID, "textures/gui/logo.png");
    private static final int LOGO_SIZE = 64;

    static Theme theme = Theme.SPOTIFY;
    static boolean sounds = true;
    static boolean music = true;
    private static boolean chatHeads = true;
    /** Pictures, GIFs and emojis in the chat. */
    private static boolean pictures = true;
    /** What this player wants in their own game. */
    static boolean chatFeatures = true, discordDms = true;
    /** The bar at the top and the large last seconds. */
    static boolean bar = true;
    /** The last version this player restarted for. */
    static String restartedFor = "";
    /** What the emoji picker shows first, with spaces between. */
    static String recentEmojis = "";
    static String favoriteEmojis = "";
    /** The Discord app that DMs and the profile go through. Its number isn't secret. */
    static String discordApp = "";
    static boolean gameIcon = true;
    private static boolean loaded = false;

    private GuiStyle() {}

    static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            Path p = configPath();
            if (!Files.exists(p)) return;
            Properties props = new Properties();
            try (var in = Files.newInputStream(p)) {
                props.load(in);
            }
            restartedFor = props.getProperty("restartedFor", "");
            recentEmojis = props.getProperty("recentEmojis", "");
            favoriteEmojis = props.getProperty("favoriteEmojis", "");
            discordApp = props.getProperty("discordApp", "").replaceAll("\\D", "");
            gameIcon = !"false".equals(props.getProperty("gameIcon"));
            music = !"false".equals(props.getProperty("music"));
            chatHeads = !"false".equals(props.getProperty("chatHeads"));
            pictures = !"false".equals(props.getProperty("pictures"));
            bar = !"false".equals(props.getProperty("restartBar"));
            chatFeatures = !"false".equals(props.getProperty("chatFeatures"));
            discordDms = !"false".equals(props.getProperty("discordDms"));
            sounds = !"false".equals(props.getProperty("sounds"));
            theme = Theme.valueOf(props.getProperty("theme", "SPOTIFY").trim().toUpperCase(Locale.ROOT));
        } catch (Exception ignored) {
            theme = Theme.SPOTIFY;
        }
    }

    static void setTheme(Theme chosen) {
        theme = chosen;
        save();
    }

    static void setRestartedFor(String version) {
        restartedFor = version;
        save();
    }

    static void setRecentEmojis(String list) {
        recentEmojis = list;
        save();
    }

    static void setFavoriteEmojis(String list) {
        favoriteEmojis = list;
        save();
    }

    static void setDiscordApp(String id) {
        discordApp = id;
        save();
    }

    static void setGameIcon(boolean on) {
        gameIcon = on;
        save();
    }

    static void setMusic(boolean on) {
        music = on;
        save();
    }

    /** Muting the sounds mutes the music too. */
    static boolean musicOn() {
        return sounds && music;
    }

    static void toggleMusic() {
        boolean on = !musicOn();
        if (on) sounds = true;
        setMusic(on);
    }

    /** Whether the chat gets its extras here. The server can turn them off for everyone. */
    static boolean chatExtras() {
        return chatFeatures && (QuietRestartClient.lastStatus == null || !QuietRestartClient.lastStatus.plainChat());
    }

    static boolean showHeads() {
        return chatHeads && chatExtras();
    }

    static boolean showPictures() {
        return pictures && chatExtras();
    }

    static void setFeatures(boolean chat, boolean dms) {
        chatFeatures = chat;
        discordDms = dms;
        save();
    }

    static void setChatHeads(boolean on) {
        chatHeads = on;
        save();
    }

    static boolean headsWanted() {
        return chatHeads;
    }

    static boolean picturesWanted() {
        return pictures;
    }

    static void setPictures(boolean on) {
        pictures = on;
        save();
    }

    static void setBar(boolean on) {
        bar = on;
        save();
    }

    static void setSounds(boolean on) {
        sounds = on;
        save();
    }

    private static void save() {
        try {
            Path p = configPath();
            Files.createDirectories(p.getParent());
            Properties props = new Properties();
            props.setProperty("theme", theme.name());
            props.setProperty("restartedFor", restartedFor);
            props.setProperty("recentEmojis", recentEmojis);
            props.setProperty("favoriteEmojis", favoriteEmojis);
            props.setProperty("discordApp", discordApp);
            props.setProperty("gameIcon", Boolean.toString(gameIcon));
            props.setProperty("music", Boolean.toString(music));
            props.setProperty("chatHeads", Boolean.toString(chatHeads));
            props.setProperty("pictures", Boolean.toString(pictures));
            props.setProperty("restartBar", Boolean.toString(bar));
            props.setProperty("chatFeatures", Boolean.toString(chatFeatures));
            props.setProperty("discordDms", Boolean.toString(discordDms));
            props.setProperty("sounds", Boolean.toString(sounds));
            try (var out = Files.newOutputStream(p)) {
                props.store(out, "QuietRestart client settings");
            }
        } catch (Exception ignored) {
            // Non-fatal: the settings just won't persist.
        }
    }

    private static Path configPath() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-client.properties");
    }

    /** The one box shape used everywhere: 1px frame with its corner pixels left out. */
    static void box(GuiGraphics g, int x, int y, int w, int h, int top, int bottom, int line) {
        if (w < 3 || h < 3) return;
        g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1, top, bottom);
        frame(g, x, y, w, h, line);
    }

    static void frame(GuiGraphics g, int x, int y, int w, int h, int line) {
        g.fill(x + 1, y, x + w - 1, y + 1, line);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, line);
        g.fill(x, y + 1, x + 1, y + h - 1, line);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, line);
    }

    static void logo(GuiGraphics g, int x, int y, int size) {
        g.blit(LOGO, x, y, size, size, 0f, 0f, LOGO_SIZE, LOGO_SIZE, LOGO_SIZE, LOGO_SIZE);
    }

    /** Logo, mod name and author, as shown at the top of the settings page and the update pop-up. */
    static void header(GuiGraphics g, Font font, int x, int y) {
        logo(g, x, y, 16);
        g.drawString(font, "QuietRestart", x + 22, y + 4, TEXT, false);
        g.drawString(font, "by GamerNation12", x + 26 + font.width("QuietRestart"), y + 4, SUBTEXT, false);
    }

    /** A player's face, or a tile with their initial when the client has no skin for them. */
    static void head(GuiGraphics g, UUID uuid, String name, int x, int y, int size) {
        Minecraft mc = Minecraft.getInstance();
        PlayerInfo info = uuid == null || mc.getConnection() == null
                ? null : mc.getConnection().getPlayerInfo(uuid);
        if (info != null) {
            PlayerFaceRenderer.draw(g, info.getSkinLocation(), x, y, size, true, false);
            return;
        }
        initial(g, name, x, y, size);
    }

    static void initial(GuiGraphics g, String name, int x, int y, int size) {
        Minecraft mc = Minecraft.getInstance();
        g.fill(x, y, x + size, y + size, theme.accent);
        String initial = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        g.drawString(mc.font, initial, x + (size - mc.font.width(initial) + 1) / 2, y + (size - 7) / 2,
                theme.onAccent, false);
    }

    static void scaledText(GuiGraphics g, Font font, String text, int x, int y, int scale, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1f);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    static String ellipsize(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        return font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width("..."))).stripTrailing() + "...";
    }

    /** 0:42 */
    static String clock(int totalSeconds) {
        int s = Math.max(0, totalSeconds);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** 45s, 5m, 2h 10m, 3d 4h */
    static String duration(long totalSeconds) {
        long s = Math.max(0, totalSeconds);
        if (s < 60) return s + "s";
        if (s < 3600) return s / 60 + "m" + (s % 60 == 0 ? "" : " " + s % 60 + "s");
        if (s < 86400) return s / 3600 + "h" + (s % 3600 / 60 == 0 ? "" : " " + s % 3600 / 60 + "m");
        return s / 86400 + "d" + (s % 86400 / 3600 == 0 ? "" : " " + s % 86400 / 3600 + "h");
    }

    /** Blends two opaque colours. */
    static int mix(int from, int to, float t) {
        int r = Math.round((from >> 16 & 255) + ((to >> 16 & 255) - (from >> 16 & 255)) * t);
        int g = Math.round((from >> 8 & 255) + ((to >> 8 & 255) - (from >> 8 & 255)) * t);
        int b = Math.round((from & 255) + ((to & 255) - (from & 255)) * t);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
