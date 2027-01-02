package com.quietrestart;

import net.minecraftforge.common.ForgeConfigSpec;

import java.util.List;

/** Server-side rules, stored in config/quietrestart-common.toml. */
public final class QuietRestartConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue CHAT_FEATURES;
    public static final ForgeConfigSpec.BooleanValue MUSIC;
    public static final ForgeConfigSpec.BooleanValue DISCORD_BOT;
    public static final ForgeConfigSpec.IntValue VOTE_PERCENT;
    public static final ForgeConfigSpec.IntValue VOTE_WINDOW_SECONDS;
    public static final ForgeConfigSpec.IntValue VOTE_COUNTDOWN_SECONDS;
    public static final ForgeConfigSpec.BooleanValue EMPTY_RESTART;
    public static final ForgeConfigSpec.IntValue EMPTY_LIMIT_SECONDS;
    public static final ForgeConfigSpec.BooleanValue EMPTY_NEEDS_VISIT;
    public static final ForgeConfigSpec.BooleanValue AUTO_UPDATE;
    public static final ForgeConfigSpec.BooleanValue UPDATE_RESTART;
    public static final ForgeConfigSpec.BooleanValue BETA_UPDATES;
    public static final ForgeConfigSpec.BooleanValue OFFLINE_SKINS;
    public static final ForgeConfigSpec.BooleanValue HOST_RESTART;
    public static final ForgeConfigSpec.BooleanValue WEB_ENABLED;
    public static final ForgeConfigSpec.IntValue WEB_PORT;
    public static final ForgeConfigSpec.BooleanValue WEB_CHAT;
    public static final ForgeConfigSpec.BooleanValue WEB_COMMANDS;
    public static final ForgeConfigSpec.ConfigValue<String> WEB_ADDRESS;
    public static final ForgeConfigSpec.BooleanValue CHAT_HISTORY;
    public static final ForgeConfigSpec.BooleanValue DISCORD_CHAT;
    public static final ForgeConfigSpec.BooleanValue DISCORD_IN_GAME;
    public static final ForgeConfigSpec.BooleanValue DISCORD_PINGS;
    public static final ForgeConfigSpec.BooleanValue DISCORD_EVENTS;
    public static final ForgeConfigSpec.BooleanValue DISCORD_STATUS;
    public static final ForgeConfigSpec.BooleanValue DISCORD_COMMANDS;

    public static final ForgeConfigSpec.ConfigValue<String> KLIPY_KEY;

    /** Everything operators can change while the server runs. */
    static final List<ForgeConfigSpec.ConfigValue<?>> ALL;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.push("features");
        CHAT_FEATURES = b.comment("The chat features in the game: emojis, GIFs, replies, reactions, pings and earlier messages.")
                .define("chat", true);
        MUSIC = b.comment("The /fm command, which shows what players listen to.")
                .define("music", true);
        DISCORD_BOT = b.comment("Connect the Discord bot, if it is set up.")
                .define("discordBot", true);
        b.pop();
        b.push("voting");
        VOTE_PERCENT = b.comment("Percentage of online players that must vote for a restart.")
                .defineInRange("requiredPercent", 60, 1, 100);
        VOTE_WINDOW_SECONDS = b.comment("How long a vote stays open.")
                .defineInRange("windowSeconds", 60, 10, 3600);
        VOTE_COUNTDOWN_SECONDS = b.comment("Countdown length once a vote passes.")
                .defineInRange("countdownSeconds", 30, 5, 3600);
        b.pop();
        b.push("emptyServer");
        EMPTY_RESTART = b.comment("Restart the server after it has been empty for a while.")
                .define("enabled", true);
        EMPTY_LIMIT_SECONDS = b.comment("How long the server must be empty first.")
                .defineInRange("afterSeconds", 300, 30, 86400);
        EMPTY_NEEDS_VISIT = b.comment(
                        "Only restart when empty if someone has joined since the last start.",
                        "Turning this off makes an unused server restart over and over.")
                .define("onlyAfterPlayersJoined", true);
        b.pop();
        b.push("updates");
        AUTO_UPDATE = b.comment("Download new versions from GitHub. They start with the next restart.")
                .define("automatic", true);
        UPDATE_RESTART = b.comment("Restart the server by itself once a new version is downloaded, after warning everyone.")
                .define("restartServer", true);
        BETA_UPDATES = b.comment("The update channel: true also gets test versions, false only finished ones.")
                .define("beta", false);
        b.pop();
        b.push("offlineMode");
        OFFLINE_SKINS = b.comment("With online-mode=false, show each player the skin of the Minecraft account with their name.")
                .define("realSkins", true);
        b.pop();
        b.push("chat");
        CHAT_HISTORY = b.comment("Show players the last messages when they join.")
                .define("showEarlierMessages", true);
        b.pop();
        b.push("hosting");
        HOST_RESTART = b.comment(
                        "Linux only. Close the server completely and let the host start it again, which resets the uptime in its panel.",
                        "The host must restart crashed servers by itself, or the server stays off.")
                .define("restartThroughHost", false);
        b.pop();
        b.push("webConsole");
        WEB_ENABLED = b.comment("Run the web console, a page with the restart status and chat. Dedicated servers only.")
                .define("enabled", true);
        WEB_PORT = b.comment(
                        "The port of the web console.",
                        "0 uses the QUIETRESTART_WEB_PORT environment variable, or 8080 without one.")
                .defineInRange("port", 0, 0, 65535);
        WEB_CHAT = b.comment("Show the game's public chat to everyone who opens the web console. Writing there needs a login with /qr login.")
                .define("chat", true);
        WEB_COMMANDS = b.comment("Let logged-in players run commands on the web console, with the permissions they have in the game.")
                .define("commands", true);
        WEB_ADDRESS = b.comment("Where players open the web console, like https://mc.example.com. Set it with /qr address. Empty when not set.")
                .define("address", "");
        b.pop();
        b.comment("What the Discord bot passes on. Connect it with /qr discord.").push("discord");
        DISCORD_CHAT = b.comment("Post the game's public chat in the connected channel.")
                .define("postChat", true);
        DISCORD_IN_GAME = b.comment("Show the connected channel's messages in the game.")
                .define("showInGame", true);
        DISCORD_PINGS = b.comment("Let players ping people on Discord by writing @name. Never everyone, and never a role.")
                .define("pings", true);
        DISCORD_EVENTS = b.comment("Post when players join, leave, die and earn advancements.")
                .define("postPlayerEvents", true);
        DISCORD_STATUS = b.comment("Post restart votes, restarts, and when the server goes online or offline.")
                .define("postServerStatus", true);
        DISCORD_COMMANDS = b.comment("Give the bot commands: /players, /status, /stats and more for everyone,",
                        "/restart, /cancel and /announce for people who may manage the Discord server.")
                .define("commands", true);
        b.pop();
        b.push("gifs");
        KLIPY_KEY = b.comment("Your key from https://partner.klipy.com for the GIF picker. Players' games and browsers use it to search,",
                        "so they can see it. An operator can also paste it in the picker. Empty turns GIF search off.")
                .define("klipyKey", "");
        b.pop();
        SPEC = b.build();
        ALL = List.of(CHAT_FEATURES, MUSIC, DISCORD_BOT, VOTE_PERCENT, VOTE_WINDOW_SECONDS, VOTE_COUNTDOWN_SECONDS, EMPTY_RESTART, EMPTY_LIMIT_SECONDS,
                EMPTY_NEEDS_VISIT, AUTO_UPDATE, UPDATE_RESTART, BETA_UPDATES, OFFLINE_SKINS, CHAT_HISTORY, HOST_RESTART, WEB_ENABLED, WEB_PORT, WEB_CHAT, WEB_COMMANDS, WEB_ADDRESS,
                DISCORD_CHAT, DISCORD_IN_GAME, DISCORD_PINGS, DISCORD_EVENTS, DISCORD_STATUS, DISCORD_COMMANDS, KLIPY_KEY);
    }

    private QuietRestartConfig() {}
}
