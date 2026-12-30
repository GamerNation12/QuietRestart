package com.quietrestart.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.quietrestart.QuietRestart;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import org.slf4j.Logger;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Downloads and keeps the covers shown in /fm chat messages, and Discord profile pictures. */
final class CoverArt {
    private static final int SIZE = 128;
    private static final int MAX_TEXTURES = 100;
    private static final int MAX_ATTEMPTS = 4;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PIXELS = 4_000_000;
    /** The address comes from the server, so only ever contact known music image hosts. */
    private static final Set<String> HOSTS = Set.of(
            "lastfm-img.freetls.fastly.net", "lastfm.freetls.fastly.net", "lastfm-img2.akamaized.net",
            "cdn-images.dzcdn.net", "e-cdns-images.dzcdn.net", "i.scdn.co",
            "cdn.discordapp.com"); // profile pictures of people writing from Discord
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4)).build(); // redirects stay off: they could leave HOSTS

    /** Cover address -> texture, least recently used first. Client thread only. */
    private static final Map<String, ResourceLocation> TEXTURES = new LinkedHashMap<>(16, 0.75f, true);
    private static final Set<String> LOADING = new HashSet<>();
    private static int nextId = 0;

    private static final Logger LOGGER = LogUtils.getLogger();

    private CoverArt() {}

    static boolean allowed(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && HOSTS.contains(uri.getHost());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Call on the client thread. */
    static void request(String url) {
        if (TEXTURES.containsKey(url) || !allowed(url) || !LOADING.add(url)) return;
        load(url, 1);
    }

    private static void load(String url, int attempt) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4))
                .header("User-Agent", "QuietRestart").build();
        CompletableFuture.supplyAsync(() -> download(req), Util.ioPool()).thenAcceptAsync(image -> {
            if (image == null && attempt < MAX_ATTEMPTS) {
                // The first connection of a session sometimes stalls; the next one is quick.
                CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS, Minecraft.getInstance())
                        .execute(() -> load(url, attempt + 1));
                return;
            }
            LOADING.remove(url);
            if (image == null) return;
            DynamicTexture texture = new DynamicTexture(image);
            texture.setFilter(true, false); // smooth when shrunk to a few chat lines
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(QuietRestart.MOD_ID, "fm_cover/" + nextId++);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            TEXTURES.put(url, id);
            if (TEXTURES.size() > MAX_TEXTURES) {
                Iterator<ResourceLocation> oldest = TEXTURES.values().iterator();
                Minecraft.getInstance().getTextureManager().release(oldest.next());
                oldest.remove();
            }
        }, Minecraft.getInstance());
    }

    /** The texture for {@code url}, or null until it has arrived. */
    static ResourceLocation get(String url) {
        return TEXTURES.get(url);
    }

    static void clear() {
        TEXTURES.values().forEach(Minecraft.getInstance().getTextureManager()::release);
        TEXTURES.clear();
    }

    private static NativeImage download(HttpRequest req) {
        try {
            HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream in = res.body()) {
                bytes = in.readNBytes(MAX_BYTES + 1);
            }
            if (res.statusCode() != 200 || bytes.length > MAX_BYTES) return null;
            return toTexture(bytes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            LOGGER.debug("Cover download failed: {}", e.toString());
            return null; // the message shows a plain tile instead
        }
    }

    private static NativeImage toTexture(byte[] bytes) throws Exception {
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(stream);
                // Check the size before decoding, so a tiny file can't unpack into a huge image.
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) return null;
                BufferedImage scaled = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = scaled.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(reader.read(0), 0, 0, SIZE, SIZE, null);
                g.dispose();
                NativeImage out = new NativeImage(SIZE, SIZE, false);
                for (int y = 0; y < SIZE; y++) {
                    for (int x = 0; x < SIZE; x++) {
                        int rgb = scaled.getRGB(x, y);
                        // NativeImage stores ABGR.
                        out.setPixelRGBA(x, y, 0xFF000000 | (rgb & 0xFF) << 16 | rgb & 0xFF00 | rgb >> 16 & 0xFF);
                    }
                }
                return out;
            } finally {
                reader.dispose();
            }
        }
    }
}
