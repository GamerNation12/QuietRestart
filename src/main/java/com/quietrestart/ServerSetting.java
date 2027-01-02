package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.quietrestart.ServerSetting.Kind.*;

/** The server's rules that operators can change in the game. Switches travel as 0 and 1. */
public enum ServerSetting {
    CHAT_FEATURES(QuietRestartConfig.CHAT_FEATURES, SWITCH, "Chat features",
            "Emojis, GIFs, replies, reactions, pings, player heads and earlier messages, for everyone in the game."),
    MUSIC(QuietRestartConfig.MUSIC, SWITCH, "Music",
            "The /fm command, which shows what players listen to."),
    DISCORD_BOT(QuietRestartConfig.DISCORD_BOT, SWITCH, "Discord bot",
            "Connects your bot to your Discord server. Turning it off keeps its setup."),
    VOTE_PERCENT(QuietRestartConfig.VOTE_PERCENT, PERCENT, "Votes needed",
            "Share of online players that must vote for a restart.",
            1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100),
    VOTE_WINDOW(QuietRestartConfig.VOTE_WINDOW_SECONDS, TIME, "Time to vote",
            "How long a vote stays open.",
            10, 15, 30, 45, 60, 90, 120, 180, 300, 600, 900, 1800, 3600),
    COUNTDOWN(QuietRestartConfig.VOTE_COUNTDOWN_SECONDS, TIME, "Countdown",
            "Warning time after a vote passes or the server has been empty.",
            5, 10, 15, 30, 45, 60, 90, 120, 300, 600, 900, 1800, 3600),
    EMPTY_RESTART(QuietRestartConfig.EMPTY_RESTART, SWITCH, "Restart when empty",
            "Restart after nobody has been online for a while."),
    EMPTY_AFTER(QuietRestartConfig.EMPTY_LIMIT_SECONDS, TIME, "Empty for",
            "How long the server must be empty first.",
            30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 14400, 21600, 43200, 86400),
    EMPTY_NEEDS_VISIT(QuietRestartConfig.EMPTY_NEEDS_VISIT, SWITCH, "Only after someone joined",
            "If off, an unused server restarts over and over."),
    AUTO_UPDATE(QuietRestartConfig.AUTO_UPDATE, SWITCH, "Download updates",
            "Get new QuietRestart versions from GitHub."),
    UPDATE_RESTART(QuietRestartConfig.UPDATE_RESTART, SWITCH, "Restart to update",
            "Warn everyone and restart once an update has downloaded."),
    UPDATE_CHANNEL(QuietRestartConfig.BETA_UPDATES, SWITCH, "Update channel",
            "Beta also gets test versions, which can have bugs. After changing it, type /qr update. Going back to Stable keeps the version you have until a newer stable one is out.", 0, 1),
    OFFLINE_SKINS(QuietRestartConfig.OFFLINE_SKINS, SWITCH, "Real skins",
            "Only matters when online-mode is false in server.properties."),
    CHAT_HISTORY(QuietRestartConfig.CHAT_HISTORY, SWITCH, "Earlier messages",
            "Players see the last chat messages when they join."),
    HOST_RESTART(QuietRestartConfig.HOST_RESTART, SWITCH, "Restart through host",
            "Closes the server fully so your host starts it again. Resets the uptime in its panel. Only works if the host restarts crashed servers."),
    WEB_ENABLED(QuietRestartConfig.WEB_ENABLED, SWITCH, "Web console",
            "A page with the server's restart status and chat, for any browser."),
    WEB_CHAT(QuietRestartConfig.WEB_CHAT, SWITCH, "Web chat",
            "Everyone who opens the page can read the game's chat. Players who logged in with /qr login can write there."),
    WEB_COMMANDS(QuietRestartConfig.WEB_COMMANDS, SWITCH, "Web commands",
            "Players who logged in on the page can run commands there, with the permissions they have in the game."),
    WEB_PORT(QuietRestartConfig.WEB_PORT, PORT, "Port",
            "1 to 65535. On a host, only ports that its panel lists for your server can be opened."),
    DISCORD_CHAT(QuietRestartConfig.DISCORD_CHAT, SWITCH, "Game chat on Discord",
            "Posts what players write, with their name and head."),
    DISCORD_IN_GAME(QuietRestartConfig.DISCORD_IN_GAME, SWITCH, "Discord in the game",
            "Everyone in the game sees what people write in the channel."),
    DISCORD_PINGS(QuietRestartConfig.DISCORD_PINGS, SWITCH, "Pings",
            "Players can ping people on Discord by writing @name. Nobody can ping everyone or a role."),
    DISCORD_EVENTS(QuietRestartConfig.DISCORD_EVENTS, SWITCH, "Joins and deaths",
            "Posts when players join, leave, die and earn advancements."),
    DISCORD_STATUS(QuietRestartConfig.DISCORD_STATUS, SWITCH, "Server status",
            "Posts restart votes, restarts, and when the server goes online or offline."),
    DISCORD_COMMANDS(QuietRestartConfig.DISCORD_COMMANDS, SWITCH, "Bot commands",
            "/status, /stats and more for everyone. /restart, /cancel and /announce for people who can manage your Discord server.");

    public enum Kind { SWITCH, PERCENT, TIME, PORT }

    private final ForgeConfigSpec.ConfigValue<?> config;
    public final Kind kind;
    public final String label;
    public final String description;
    private final int[] steps;

    ServerSetting(ForgeConfigSpec.ConfigValue<?> config, Kind kind, String label, String description, int... steps) {
        this.config = config;
        this.kind = kind;
        this.label = label;
        this.description = description;
        this.steps = steps;
    }

    /** The next larger or smaller offered value, or the same one at the end of the list. */
    public int step(int value, boolean up) {
        if (up) {
            for (int s : steps) if (s > value) return s;
        } else {
            for (int i = steps.length - 1; i >= 0; i--) if (steps[i] < value) return steps[i];
        }
        return value;
    }

    /** What the web page needs to show and edit these. The port and the page's own switch stay in the game,
     * so nobody locks themselves out of the page. */
    static JsonArray forWeb() {
        JsonArray out = new JsonArray();
        for (ServerSetting s : values()) {
            if (!s.offered(true, false) || !s.onPage()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("name", s.name());
            o.addProperty("label", s.label);
            o.addProperty("about", s.description);
            o.addProperty("value", s.current());
            if (s.isWeb()) o.addProperty("web", true);
            if (s.kind != SWITCH || s == UPDATE_CHANNEL) {
                JsonArray choices = new JsonArray();
                java.util.stream.IntStream.concat(java.util.Arrays.stream(s.steps), java.util.stream.IntStream.of(s.current()))
                        .distinct().sorted().forEach(v -> {
                            JsonObject c = new JsonObject();
                            c.addProperty("value", v);
                            c.addProperty("text", s.format(v));
                            choices.add(c);
                        });
                o.add("choices", choices);
            }
            out.add(o);
        }
        return out;
    }

    boolean onPage() {
        return this != WEB_ENABLED && this != WEB_PORT && !isDiscord();
    }

    public String format(int value) {
        return switch (kind) {
            case SWITCH -> this == UPDATE_CHANNEL ? value != 0 ? "Beta" : "Stable" : value != 0 ? "On" : "Off";
            case PERCENT -> value + "%";
            case TIME -> time(value);
            case PORT -> Integer.toString(value);
        };
    }

    private static String time(int s) {
        if (s < 60) return s + "s";
        if (s < 3600) return s / 60 + "m" + (s % 60 == 0 ? "" : " " + s % 60 + "s");
        return s / 3600 + "h" + (s % 3600 / 60 == 0 ? "" : " " + s % 3600 / 60 + "m");
    }

    /** Web console settings have their own page, and only exist where the console can run. */
    public boolean isWeb() {
        return this == WEB_ENABLED || this == WEB_CHAT || this == WEB_COMMANDS || this == WEB_PORT;
    }

    /** Only the player who manages the Discord bot gets to see these. */
    public boolean isDiscord() {
        return this == DISCORD_BOT || this == DISCORD_CHAT || this == DISCORD_IN_GAME || this == DISCORD_PINGS || this == DISCORD_EVENTS || this == DISCORD_STATUS
                || this == DISCORD_COMMANDS;
    }

    /** Whole features, which have a page of their own. */
    public boolean isFeature() {
        return this == CHAT_FEATURES || this == MUSIC || this == DISCORD_BOT;
    }

    private boolean offered(boolean web, boolean discord) {
        if (isDiscord()) return discord;
        return this == HOST_RESTART ? HostRestart.isAvailable() : web || !isWeb();
    }

    private int current() {
        if (this == WEB_PORT) return WebConsole.port(); // may come from outside the config
        Object v = ConfigEdits.get(config);
        return v instanceof Boolean b ? (b ? 1 : 0) : ((Number) v).intValue();
    }

    @SuppressWarnings("unchecked")
    private boolean change(int value) {
        Object v = kind == SWITCH ? (Object) (value != 0) : (Object) value;
        ForgeConfigSpec.ValueSpec spec = QuietRestartConfig.SPEC.getSpec().get(config.getPath());
        if (value == current() || kind == Kind.PORT && value < 1 || !spec.test(v)) return false;
        ConfigEdits.set((ForgeConfigSpec.ConfigValue<Object>) config, v);
        return true;
    }

    /** By name, so versions with different settings still understand each other. */
    static Map<String, Integer> all(boolean web, boolean discord) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (ServerSetting s : values()) if (s.offered(web, discord)) out.put(s.name(), s.current());
        return out;
    }

    /** Applies and saves what is valid. Returns only what really changed. */
    static Map<ServerSetting, Integer> apply(Map<String, Integer> wanted, boolean web, boolean discord) {
        Map<ServerSetting, Integer> changed = new EnumMap<>(ServerSetting.class);
        for (ServerSetting s : values()) {
            Integer value = wanted.get(s.name());
            if (value != null && s.offered(web, discord) && s.change(value)) changed.put(s, value);
        }
        if (!changed.isEmpty()) QuietRestartConfig.SPEC.save();
        return changed;
    }
}
