package com.quietrestart.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.quietrestart.ChatPicture;
import com.quietrestart.QuietRestart;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.w3c.dom.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import java.awt.AlphaComposite;
import java.awt.Color;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Downloads and keeps the emojis, pictures and GIFs in the chat. A GIF becomes one texture with all its frames side by side. */
final class ChatImages {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_BYTES = 10 * 1024 * 1024, MAX_SOURCE = 16_000_000; // pixels of one frame
    private static final int MAX_FRAMES = 80, MAX_FRAME_PIXELS = 3_000_000; // of all the frames that are kept
    private static final long MAX_WORK = 600_000_000L; // pixels to go through in a GIF before the rest is left out
    private static final long MAX_KEPT = 25_000_000L; // pixels on the graphics card, about 100 MB
    private static final int ATTEMPTS = 2;
    /** Emojis come from here if they aren't a Discord server's own. Only ever asked for by this game, not by a server. */
    static final String EMOJIS = "https://cdn.jsdelivr.net/gh/jdecked/twemoji@15.1.0/assets/72x72/";
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build(); // redirects stay off: they could lead anywhere

    /** {@code ends}: when each frame is over, counted from the start. */
    private record Frames(NativeImage sheet, int columns, int rows, int[] ends) {}

    private record Image(ResourceLocation id, int columns, int rows, int[] ends, long pixels, double tall) {}

    /** Least recently shown first. Only touched by the game's own thread, like the sets below. */
    private static final Map<String, Image> IMAGES = new LinkedHashMap<>(16, 0.75f, true);
    private static final Set<String> LOADING = new HashSet<>(), FAILED = new HashSet<>();
    /** How tall each picture is for its width, also after it was let go. */
    private static final Map<String, Double> TALL = new java.util.HashMap<>();
    /** Goes up when a picture arrives or turns out not to work. */
    static int version = 0;
    private static long kept = 0;
    private static int nextId = 0, session = 0;

    private ChatImages() {}

    /** Paints rows {@code from} to {@code to} of a picture that is w by h. False while it isn't there. */
    static boolean draw(GuiGraphics g, String url, String still, int maxW, int maxH, int x, int y, int w, int h, int from, int to) {
        Image image = IMAGES.get(url);
        if (image == null) {
            if (!FAILED.contains(url)) {
                if (LOADING.add(url)) load(url, maxW, maxH, 1, session);
                return false;
            }
            return !still.isEmpty() && draw(g, still, "", maxW, maxH, x, y, w, h, from, to);
        }
        int frame = 0;
        if (image.ends.length > 1) {
            long now = Util.getMillis() % image.ends[image.ends.length - 1];
            while (image.ends[frame] <= now) frame++;
        }
        g.blit(image.id, x, y, w, to - from, frame % image.columns * w, frame / image.columns * h + from, w, to - from, image.columns * w, image.rows * h);
        return true;
    }

    /** Fills a box without squeezing the picture: what doesn't fit is cut off at the top and bottom. */
    static void cover(GuiGraphics g, String url, int maxW, int maxH, int x, int y, int w, int h) {
        Image image = IMAGES.get(url);
        int tall = image == null ? h : Math.max(h, (int) Math.round(w * image.tall)), from = (tall - h) / 2;
        draw(g, url, "", maxW, maxH, x, y, w, tall, from, from + h);
    }

    /** Null until it was there once. */
    static Double tall(String url) {
        return TALL.get(url);
    }

    static boolean failed(String url, String still) {
        return FAILED.contains(url) && (still.isEmpty() || FAILED.contains(still));
    }

    static void clear() {
        session++;
        IMAGES.values().forEach(i -> Minecraft.getInstance().getTextureManager().release(i.id));
        IMAGES.clear();
        LOADING.clear();
        FAILED.clear();
        kept = 0;
    }

    private static void load(String url, int maxW, int maxH, int attempt, int from) {
        if (!url.startsWith(EMOJIS) && !ChatPicture.isTrusted(url)) {
            LOADING.remove(url);
            FAILED.add(url);
            return;
        }
        CompletableFuture.supplyAsync(() -> download(url, maxW, maxH), Util.ioPool()).thenAcceptAsync(frames -> {
            if (from != session) { // left the server meanwhile
                if (frames != null) frames.sheet.close();
                return;
            }
            if (frames == null && attempt < ATTEMPTS) {
                CompletableFuture.delayedExecutor(700, TimeUnit.MILLISECONDS, Minecraft.getInstance())
                        .execute(() -> {
                            if (from == session) load(url, maxW, maxH, attempt + 1, from);
                        });
                return;
            }
            LOADING.remove(url);
            version++;
            if (frames == null) {
                FAILED.add(url);
                return;
            }
            DynamicTexture texture = new DynamicTexture(frames.sheet);
            texture.setFilter(true, false);
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(QuietRestart.MOD_ID, "chat/" + nextId++);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            long pixels = (long) frames.sheet.getWidth() * frames.sheet.getHeight();
            IMAGES.put(url, new Image(id, frames.columns, frames.rows, frames.ends, pixels,
                    (double) frames.sheet.getHeight() / frames.rows * frames.columns / frames.sheet.getWidth()));
            TALL.put(url, IMAGES.get(url).tall);
            kept += pixels;
            var oldest = IMAGES.values().iterator();
            while (kept > MAX_KEPT && IMAGES.size() > 1) { // it's downloaded again if someone scrolls back to it
                Image gone = oldest.next();
                oldest.remove();
                kept -= gone.pixels;
                Minecraft.getInstance().getTextureManager().release(gone.id);
            }
        }, Minecraft.getInstance());
    }

    private static Frames download(String url, int maxW, int maxH) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("User-Agent", "QuietRestart").build();
            HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream in = res.body()) {
                if (res.statusCode() != 200) return null;
                bytes = in.readNBytes(MAX_BYTES + 1);
            }
            return bytes.length > MAX_BYTES ? null : read(bytes, maxW, maxH);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            LOGGER.debug("Chat picture failed: {}", e.toString());
            return null;
        }
    }

    private static Frames read(byte[] bytes, int maxW, int maxH) throws Exception {
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream);
                // Check the size before decoding, so a tiny file can't unpack into a huge image.
                int w = reader.getWidth(0), h = reader.getHeight(0), count = 1;
                boolean gif = reader.getFormatName().equalsIgnoreCase("gif");
                if (gif) {
                    count = reader.getNumImages(true);
                    Node screen = child(root(reader.getStreamMetadata()), "LogicalScreenDescriptor");
                    w = Math.max(w, number(screen, "logicalScreenWidth"));
                    h = Math.max(h, number(screen, "logicalScreenHeight"));
                }
                if ((long) w * h > MAX_SOURCE) return null;
                count = (int) Math.max(1, Math.min(count, MAX_WORK / ((long) w * h)));
                int step = (count + MAX_FRAMES - 1) / MAX_FRAMES, frames = (count + step - 1) / step;
                double by = Math.min(Math.min(1, Math.min(maxW / (double) w, maxH / (double) h)), Math.sqrt(MAX_FRAME_PIXELS / (double) frames / w / h));
                int fw = Math.max(1, (int) Math.round(w * by)), fh = Math.max(1, (int) Math.round(h * by));
                return gif ? readGif(reader, w, h, fw, fh, count, step, frames) : pack(List.of(scale(reader.read(0), fw, fh)), new int[]{1});
            } finally {
                reader.dispose();
            }
        }
    }

    /** Frames only hold what changed, so they are painted over each other like a browser does it. */
    private static Frames readGif(ImageReader reader, int w, int h, int fw, int fh, int count, int step, int frames) throws Exception {
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        List<BufferedImage> out = new ArrayList<>(frames);
        List<Integer> ends = new ArrayList<>(frames);
        int time = 0;
        for (int i = 0; i < count; i++) {
            BufferedImage part;
            int x, y, delay;
            String after;
            try {
                if ((long) reader.getWidth(i) * reader.getHeight(i) > MAX_SOURCE) break;
                part = reader.read(i);
                Node root = root(reader.getImageMetadata(i));
                Node place = child(root, "ImageDescriptor"), control = child(root, "GraphicControlExtension");
                x = number(place, "imageLeftPosition");
                y = number(place, "imageTopPosition");
                delay = number(control, "delayTime") * 10;
                after = text(control, "disposalMethod");
            } catch (RuntimeException | java.io.IOException e) {
                if (out.isEmpty()) throw e;
                break; // a damaged end; what came before is fine
            }
            BufferedImage before = after.equals("restoreToPrevious") ? copy(canvas) : null;
            g.drawImage(part, x, y, null);
            time += delay < 20 ? 100 : delay; // like browsers
            if (i % step == 0) {
                out.add(scale(canvas, fw, fh));
                ends.add(time);
            } else ends.set(ends.size() - 1, time);
            if (after.equals("restoreToBackgroundColor")) {
                g.setComposite(AlphaComposite.Clear);
                g.fillRect(x, y, part.getWidth(), part.getHeight());
                g.setComposite(AlphaComposite.SrcOver);
            } else if (before != null) {
                g.setComposite(AlphaComposite.Src);
                g.drawImage(before, 0, 0, null);
                g.setComposite(AlphaComposite.SrcOver);
            }
        }
        g.dispose();
        return pack(out, ends.stream().mapToInt(Integer::intValue).toArray());
    }

    private static BufferedImage copy(BufferedImage from) {
        BufferedImage out = new BufferedImage(from.getWidth(), from.getHeight(), BufferedImage.TYPE_INT_ARGB);
        from.copyData(out.getRaster());
        return out;
    }

    private static BufferedImage scale(BufferedImage from, int w, int h) {
        BufferedImage now = from;
        // Halving first keeps small versions of big pictures from looking grainy.
        while (now.getWidth() >= w * 2 && now.getHeight() >= h * 2) now = paint(now, now.getWidth() / 2, now.getHeight() / 2);
        return paint(now, w, h);
    }

    private static BufferedImage paint(BufferedImage from, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setBackground(new Color(0, true));
        g.drawImage(from, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static Frames pack(List<BufferedImage> frames, int[] ends) {
        int w = frames.get(0).getWidth(), h = frames.get(0).getHeight();
        int columns = (int) Math.ceil(Math.sqrt(frames.size())), rows = (frames.size() + columns - 1) / columns;
        NativeImage sheet = new NativeImage(columns * w, rows * h, true);
        int[] line = new int[w];
        for (int i = 0; i < frames.size(); i++) {
            for (int y = 0; y < h; y++) {
                frames.get(i).getRGB(0, y, w, 1, line, 0, w);
                for (int x = 0; x < w; x++) {
                    int c = line[x]; // NativeImage stores ABGR
                    sheet.setPixelRGBA(i % columns * w + x, i / columns * h + y, c & 0xFF00FF00 | (c & 0xFF) << 16 | c >> 16 & 0xFF);
                }
            }
        }
        return new Frames(sheet, columns, rows, ends);
    }

    private static Node root(IIOMetadata data) {
        return data == null ? null : data.getAsTree(data.getNativeMetadataFormatName());
    }

    private static Node child(Node parent, String name) {
        for (Node n = parent == null ? null : parent.getFirstChild(); n != null; n = n.getNextSibling()) if (name.equals(n.getNodeName())) return n;
        return null;
    }

    private static String text(Node n, String name) {
        Node a = n == null || n.getAttributes() == null ? null : n.getAttributes().getNamedItem(name);
        return a == null ? "" : a.getNodeValue();
    }

    private static int number(Node n, String name) {
        String s = text(n, name);
        return s.matches("\\d{1,6}") ? Integer.parseInt(s) : 0;
    }
}
