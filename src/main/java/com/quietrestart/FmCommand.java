package com.quietrestart;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CNowPlayingPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** /fm: shows what a player is listening to, read from their DJ Scratch (Discord bot) profile. */
public final class FmCommand {
    private static final String REPO = "https://github.com/GamerNation12/DJ-Scratch";
    private static final String DISCORD = "https://discord.gg/MT6d7jh3rv";
    private static final long SHARE_COOLDOWN_MS = 15_000L;
    private static final int TOP_COUNT = 5;

    private static final Map<UUID, Long> lastShare = new HashMap<>();

    private FmCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("fm")
                .requires(src -> ConfigEdits.get(QuietRestartConfig.MUSIC))
                .executes(ctx -> withLinked(ctx.getSource(), user -> share(ctx.getSource(), user)))
                .then(Commands.literal("share") // same as plain /fm
                        .executes(ctx -> withLinked(ctx.getSource(), user -> share(ctx.getSource(), user))))
                .then(Commands.literal("top")
                        .executes(ctx -> withLinked(ctx.getSource(), user -> top(ctx.getSource(), user)))
                        .then(Commands.argument("profile", StringArgumentType.word())
                                .executes(ctx -> {
                                    top(ctx.getSource(), StringArgumentType.getString(ctx, "profile"));
                                    return 1;
                                })))
                .then(Commands.literal("login").executes(ctx -> login(ctx.getSource())))
                .then(Commands.literal("logout").executes(ctx -> unlink(ctx.getSource())))
                .then(link("link"))
                .then(link("setuser")) // the old name, kept working
                .then(Commands.literal("unlink").executes(ctx -> unlink(ctx.getSource())))
                .then(Commands.literal("web").executes(ctx -> sendLinks(ctx.getSource())))
                .then(Commands.literal("repo").executes(ctx -> sendLinks(ctx.getSource())))
                .then(Commands.argument("profile", StringArgumentType.word()).executes(ctx -> {
                    show(ctx.getSource(), StringArgumentType.getString(ctx, "profile"));
                    return 1;
                })));
    }

    private static int unlink(CommandSourceStack src) throws CommandSyntaxException {
        UUID id = src.getPlayerOrException().getUUID();
        FmLogins.stop(id);
        reply(src, FmLinks.remove(id) ? "Your DJ Scratch profile is unlinked." : "You have no DJ Scratch profile linked.");
        return 1;
    }

    private static int login(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        UUID id = player.getUUID();
        player.displayClientMessage(Component.literal("Asking DJ Scratch..."), true);
        FmLogins.start(player, linked -> {
            FmLinks.set(id, linked.name(), linked.discordId());
            ServerPlayer now = src.getServer().getPlayerList().getPlayer(id); // a new one after dying
            if (now == null) return;
            CommandSourceStack to = now.createCommandSourceStack();
            to.sendSuccess(() -> linkedTo(linked.name()), false);
            show(to, linked.name());
        }, () -> {
            ServerPlayer now = src.getServer().getPlayerList().getPlayer(id);
            if (now != null) reply(now.createCommandSourceStack(), "That login ran out. Type /fm login for a new link.");
        }).whenCompleteAsync((login, error) -> {
            if (error != null) {
                fail(src, error);
                return;
            }
            src.sendSuccess(() -> LoginCard.of(prefix().append(text("Link your music to Minecraft", ChatFormatting.WHITE)),
                    "Click here to log in", login.url(), "Works once, for " + login.minutes() + " minutes.", null), false);
        }, src.getServer());
        return 1;
    }

    private static Component linkedTo(String name) {
        return prefix().append(text("Linked to ", ChatFormatting.GRAY)).append(text(name, ChatFormatting.WHITE))
                .append(text(". Use /fm to show everyone your song.", ChatFormatting.GRAY));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> link(String literal) {
        return Commands.literal(literal).then(Commands.argument("profile", StringArgumentType.word())
                .executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    ServerPlayer player = src.getPlayerOrException();
                    String user = StringArgumentType.getString(ctx, "profile");
                    // Only save names the bot knows, so typos show up right away.
                    lookup(src, user, profile -> {
                        FmLogins.stop(player.getUUID());
                        FmLinks.set(player.getUUID(), user, profile.discordId());
                        src.sendSuccess(() -> linkedTo(profile.name()), false);
                        display(src, user, profile);
                    });
                    return 1;
                }));
    }

    private static int withLinked(CommandSourceStack src, Consumer<String> action) {
        ServerPlayer player = src.getPlayer();
        FmLinks.Link link = player == null ? null : FmLinks.get(player.getUUID());
        String user = link != null ? link.name() : System.getenv().getOrDefault("LASTFM_USER", "").trim();
        if (user.isEmpty()) {
            src.sendFailure(Component.literal("Link your music first: ")
                    .append(Component.literal("/fm login").withStyle(s -> s
                            .withColor(ChatFormatting.GREEN).withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/fm login"))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to log in"))))));
            return 0;
        }
        action.accept(user);
        return 1;
    }

    /** Fetches off-thread, then runs {@code then} on the server thread. */
    private static void lookup(CommandSourceStack src, String user, Consumer<DjScratchApi.Profile> then) {
        FmLinks.Link link = src.getPlayer() == null ? null : FmLinks.get(src.getPlayer().getUUID());
        boolean own = link != null && link.name().equalsIgnoreCase(user);
        run(src, DjScratchApi.song(user, own ? link.discordId() : ""), profile -> {
            // Links made before 1.4 have no ID yet; remember it so the next /fm is quick.
            if (own && link.discordId().isEmpty() && !profile.discordId().isEmpty()) {
                FmLinks.set(src.getPlayer().getUUID(), link.name(), profile.discordId());
            }
            then.accept(profile);
        });
    }

    private static void run(CommandSourceStack src, CompletableFuture<DjScratchApi.Profile> request,
                            Consumer<DjScratchApi.Profile> then) {
        if (src.getPlayer() != null) {
            src.getPlayer().displayClientMessage(Component.literal("Asking DJ Scratch..."), true);
        }
        request.whenCompleteAsync((profile, error) -> {
            if (error == null) {
                then.accept(profile);
                return;
            }
            fail(src, error);
        }, src.getServer());
    }

    private static void fail(CommandSourceStack src, Throwable error) {
        Throwable cause = error.getCause() == null ? error : error.getCause();
        src.sendFailure(Component.literal(cause instanceof DjScratchApi.ApiException
                ? cause.getMessage() : "Could not look up that profile."));
    }

    private static void show(CommandSourceStack src, String user) {
        lookup(src, user, profile -> display(src, user, profile));
    }

    private static void display(CommandSourceStack src, String user, DjScratchApi.Profile profile) {
        if (profile.latest() == null) {
            reply(src, profile.name() + " has no plays yet.");
            return;
        }
        if (src.getPlayer() != null) {
            ModNetwork.sendNowPlaying(src.getPlayer(), song(profile.name(), user, profile.latest()));
        } else {
            src.sendSuccess(() -> plain(profile.name(), profile.latest()), false);
        }
    }

    private static void share(CommandSourceStack src, String user) {
        ServerPlayer player = src.getPlayer();
        if (player == null) {
            show(src, user); // the server terminal has nobody to share as
            return;
        }
        long now = System.currentTimeMillis();
        long wait = SHARE_COOLDOWN_MS - (now - lastShare.getOrDefault(player.getUUID(), 0L));
        if (wait > 0) {
            src.sendFailure(Component.literal("You can post your song again in " + (wait / 1000 + 1) + "s."));
            return;
        }
        lastShare.put(player.getUUID(), now);
        String name = player.getGameProfile().getName();
        lookup(src, user, profile -> {
            if (profile.latest() == null) {
                reply(src, "You have no plays to share yet.");
                return;
            }
            src.getServer().sendSystemMessage(plain(name, profile.latest()));
            for (ServerPlayer p : src.getServer().getPlayerList().getPlayers()) {
                ModNetwork.sendNowPlaying(p, song(name, user, profile.latest()));
            }
        });
    }

    private static void top(CommandSourceStack src, String user) {
        run(src, DjScratchApi.profile(user), profile -> {
            if (profile.topTracks().isEmpty()) {
                reply(src, profile.name() + " has no top tracks yet.");
                return;
            }
            MutableComponent out = prefix().append(text(profile.name(), ChatFormatting.WHITE))
                    .append(text("'s top tracks", ChatFormatting.GRAY));
            for (int i = 0; i < Math.min(TOP_COUNT, profile.topTracks().size()); i++) {
                DjScratchApi.Ranked t = profile.topTracks().get(i);
                out.append(text("\n " + (i + 1) + ". ", ChatFormatting.DARK_GRAY))
                        .append(text(t.name(), ChatFormatting.WHITE))
                        .append(text(" by " + t.artist(), ChatFormatting.GRAY))
                        .append(text(String.format(" (%,d plays)", t.plays()), ChatFormatting.DARK_GRAY));
            }
            src.sendSuccess(() -> out, false);
        });
    }

    private static S2CNowPlayingPacket song(String who, String user, DjScratchApi.Track t) {
        String profileUrl = DjScratchApi.profileUrl(user);
        String songUrl = t.url().startsWith("https://www.last.fm/") ? t.url() : profileUrl;
        return new S2CNowPlayingPacket(who, t.name(), t.artist(), t.cover(), songUrl, profileUrl, t.live(), ago(t));
    }

    /** Plain version for the server terminal, which can't show the chat message. */
    private static Component plain(String who, DjScratchApi.Track t) {
        return prefix().append(text(who + (t.live() ? " is listening to " : " last played ")
                + t.name() + " by " + t.artist(), ChatFormatting.GRAY));
    }

    private static String ago(DjScratchApi.Track t) {
        return t.live() || t.playedAtSeconds() <= 0 ? ""
                : ago(System.currentTimeMillis() / 1000 - t.playedAtSeconds());
    }

    private static String ago(long seconds) {
        long s = Math.max(0, seconds);
        if (s < 3600) return Math.max(1, s / 60) + "m";
        return s < 86400 ? s / 3600 + "h" : s / 86400 + "d";
    }

    private static int sendLinks(CommandSourceStack src) {
        src.sendSuccess(() -> prefix()
                .append(url("Website", DjScratchApi.SITE)).append(text("  ", ChatFormatting.GRAY))
                .append(url("Discord", DISCORD)).append(text("  ", ChatFormatting.GRAY))
                .append(url("GitHub", REPO)), false);
        return 1;
    }

    static MutableComponent url(String label, String url) {
        return Component.literal(label).withStyle(s -> s.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(url))));
    }

    private static void reply(CommandSourceStack src, String message) {
        src.sendSuccess(() -> prefix().append(text(message, ChatFormatting.GRAY)), false);
    }

    private static MutableComponent text(String s, ChatFormatting color) {
        return Component.literal(s).withStyle(color);
    }

    private static MutableComponent prefix() {
        return text("[", ChatFormatting.DARK_GRAY)
                .append(Component.literal("DJ Scratch").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .append(text("] ", ChatFormatting.DARK_GRAY));
    }
}
