package com.quietrestart;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** /qr discord: always shows the next step for connecting the bot. */
final class DiscordCommand {
    private static final String PORTAL = "https://discord.com/developers/applications";

    private DiscordCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> create() {
        return Commands.literal("discord")
                .requires(DiscordCommand::mayManage)
                .executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    if (!WebConsole.available(src.getServer())) {
                        src.sendFailure(Component.literal("Discord only works on a server."));
                        return 0;
                    }
                    DiscordBridge.refresh().thenRunAsync(() -> show(src), src.getServer());
                    return 1;
                })
                .then(Commands.literal("off").executes(ctx -> {
                    boolean had = DiscordBridge.unlink();
                    ctx.getSource().sendSuccess(() -> RestartMessages.status(had
                            ? "The chat is no longer connected to Discord." : "No Discord channel is connected."), false);
                    return 1;
                }));
    }

    /** The operator who connected the bot, or any operator until someone has. */
    static boolean mayManage(ServerPlayer player) {
        return WebConsole.available(player.getServer()) && mayManage(player.getGameProfile().getName(), player.hasPermissions(2));
    }

    static boolean mayManage(String name, boolean operator) {
        String manager = DiscordBridge.manager();
        return operator && (manager.isEmpty() || manager.equalsIgnoreCase(name));
    }

    /** Also the server's own console, but not command blocks. */
    private static boolean mayManage(CommandSourceStack src) {
        if (src.getEntity() instanceof ServerPlayer player) return mayManage(player);
        return src.getEntity() == null && src.hasPermission(4) && (src.getTextName().equals("Server") || src.getTextName().equals("Rcon"));
    }

    /** From here on only this player sees anything about Discord. */
    static void claim(ServerPlayer player) {
        if (!DiscordBridge.manager().isEmpty()) return;
        DiscordBridge.setManager(player.getGameProfile().getName());
        MinecraftServer server = player.getServer();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) server.getCommands().sendCommands(p);
        player.sendSystemMessage(RestartMessages.status("Only you can see and change the Discord settings now."));
    }

    private static void show(CommandSourceStack src) {
        if (!mayManage(src)) return; // someone else was faster
        if (DiscordBridge.hasToken() && DiscordBridge.isReady() && src.getEntity() instanceof ServerPlayer p) claim(p);
        if (!DiscordBridge.hasToken()) {
            src.sendSuccess(() -> card("Connect the chat to Discord")
                    .append("\n  1. ").append(link("Open your bot on Discord", PORTAL))
                    .append(gray(" and go to Bot. Turn on Message Content Intent, save, and copy the token."))
                    .append(gray("\n  2. Type /qr settings, open Discord > Bot and channel, and paste it there. Don't type it in chat."))
                    .append(gray("\n  3. Click your channel in the list.")), false);
        } else if (!DiscordBridge.problem().isEmpty()) {
            src.sendFailure(Component.literal(DiscordBridge.problem()));
        } else if (!DiscordBridge.isReady()) {
            src.sendFailure(Component.literal("Discord hasn't answered yet. Type /qr discord again in a moment."));
        } else if (DiscordBridge.isLinked()) {
            src.sendSuccess(() -> RestartMessages.status("The chat is connected to " + DiscordBridge.channelName()
                    + " through " + DiscordBridge.botName() + ". Type /qr discord off to stop."), false);
        } else {
            String typed = "link " + DiscordBridge.newCode();
            src.sendSuccess(() -> card(DiscordBridge.botName() + " is ready. Choose its channel")
                    .append("\n  1. ").append(link("Add the bot to your Discord server", DiscordBridge.inviteUrl()))
                    .append(gray(" if it isn't there yet."))
                    .append(gray("\n  2. Choose the channel in /qr settings, or write ")).append(Component.literal(typed).withStyle(s -> s
                            .withColor(ChatFormatting.AQUA).withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, typed))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to copy")))))
                    .append(gray(" in it within " + DiscordBridge.CODE_MINUTES + " minutes.")), false);
        }
    }

    static void tellManager(MinecraftServer server) {
        Component done = RestartMessages.status("The chat is now connected to " + DiscordBridge.channelName() + " on Discord.");
        server.sendSystemMessage(done);
        server.getPlayerList().getPlayers().stream().filter(DiscordCommand::mayManage).forEach(p -> p.sendSystemMessage(done));
    }

    private static MutableComponent card(String title) {
        return Component.empty().append(RestartMessages.titled(title));
    }

    private static Component gray(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    private static Component link(String label, String url) {
        return Component.literal(label).withStyle(s -> s.withColor(ChatFormatting.GREEN).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Opens in your browser"))));
    }
}
