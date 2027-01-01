package com.quietrestart;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerNegotiationEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * With online-mode off, Mojang never tells the server which skin a player has. This looks it up by
 * name while they log in and adds it to their profile, which the game then sends to everyone.
 */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID)
public final class OfflineSkins {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TEXTURES = "textures";
    private static final long KEEP_MS = TimeUnit.MINUTES.toMillis(30);
    private static final int MAX_KEPT = 500;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private record Skin(Optional<Property> textures, long at) {}

    private static final Map<String, Skin> SKINS = new ConcurrentHashMap<>();

    private OfflineSkins() {}

    /** Login waits for the lookup, but never for more than a few seconds. */
    @SubscribeEvent
    public static void onLogin(PlayerNegotiationEvent event) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        GameProfile profile = event.getProfile();
        if (server == null || server.usesAuthentication() || !ConfigEdits.get(QuietRestartConfig.OFFLINE_SKINS)
                || profile == null || profile.getName() == null || !profile.getName().matches("\\w{1,16}")) return;
        String key = key(profile);
        Skin known = SKINS.get(key);
        if (known != null && System.currentTimeMillis() - known.at < KEEP_MS) return;

        event.enqueueWork(lookUp(profile.getName()).orTimeout(5, TimeUnit.SECONDS).handle((found, error) -> {
            if (error != null) {
                LOGGER.warn("[QuietRestart] Could not get the skin of {}: {}", profile.getName(), error.toString());
            } else {
                if (SKINS.size() >= MAX_KEPT) SKINS.clear();
                SKINS.put(key, new Skin(found, System.currentTimeMillis()));
            }
            return (Void) null;
        }));
    }

    /** Fires while the player is being created, before anyone is told about them. */
    @SubscribeEvent
    public static void onLoad(PlayerEvent.LoadFromFile event) {
        Player player = event.getEntity();
        MinecraftServer server = player.getServer();
        if (server == null || server.usesAuthentication() || !ConfigEdits.get(QuietRestartConfig.OFFLINE_SKINS)) return;
        GameProfile profile = player.getGameProfile();
        Skin skin = SKINS.get(key(profile));
        if (skin == null || skin.textures.isEmpty() || profile.getProperties().containsKey(TEXTURES)) return;
        profile.getProperties().put(TEXTURES, skin.textures.get());
    }

    private static String key(GameProfile profile) {
        return profile.getName().toLowerCase(Locale.ROOT);
    }

    private static CompletableFuture<Optional<Property>> lookUp(String name) {
        return get("https://api.mojang.com/users/profiles/minecraft/" + name).thenCompose(account -> {
            if (account.isEmpty()) return CompletableFuture.completedFuture(Optional.empty());
            // Clients only accept textures that carry Mojang's signature.
            return get("https://sessionserver.mojang.com/session/minecraft/profile/"
                    + account.get().get("id").getAsString() + "?unsigned=false").thenApply(OfflineSkins::textures);
        });
    }

    private static Optional<Property> textures(Optional<JsonObject> profile) {
        if (profile.isEmpty()) return Optional.empty();
        for (JsonElement e : profile.get().getAsJsonArray("properties")) {
            JsonObject p = e.getAsJsonObject();
            if (TEXTURES.equals(p.get("name").getAsString()) && p.has("signature")) {
                return Optional.of(new Property(TEXTURES, p.get("value").getAsString(), p.get("signature").getAsString()));
            }
        }
        return Optional.empty();
    }

    /** Empty when there is no such account. */
    private static CompletableFuture<Optional<JsonObject>> get(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4))
                .header("User-Agent", "QuietRestart").build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            if (res.statusCode() == 404 || res.statusCode() == 204) return Optional.empty();
            if (res.statusCode() != 200) throw new IllegalStateException("Mojang answered " + res.statusCode());
            return Optional.of(JsonParser.parseString(res.body()).getAsJsonObject());
        });
    }
}
