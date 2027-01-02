package com.quietrestart;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.toml.TomlParser;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.VersionRange;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Installs new versions from this mod's GitHub releases.
 *
 * The new jar is placed next to the running one, which is deleted as the game closes. Where that
 * fails, Forge loads the newest version it finds and that version removes the older jars.
 */
public final class Updater {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String REPO = "GamerNation12/QuietRestart";
    private static final String LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String ALL = "https://api.github.com/repos/" + REPO + "/releases?per_page=15";
    private static final String DOWNLOADS = "https://github.com/" + REPO + "/releases/download/";
    private static final int CHECK_EVERY_HOURS = 6;
    private static final long MAX_BYTES = 20_000_000L;

    private static final ScheduledExecutorService THREAD = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "QuietRestart updater");
        t.setDaemon(true);
        return t;
    });
    // Release downloads redirect to GitHub's file host. NORMAL never follows https to http.
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    private static volatile String readyVersion = null;
    private static volatile String releaseNotes = "";
    private static volatile Runnable afterCleanup = null;

    public enum Outcome { UP_TO_DATE, INSTALLED, FAILED }

    public record Result(Outcome outcome, String version, String detail) {}

    private Updater() {}

    /** Call once the game has finished loading. */
    static void start() {
        THREAD.execute(() -> removeOlder(FMLPaths.MODSDIR.get(), currentVersion()));
        THREAD.scheduleWithFixedDelay(() -> {
            if (QuietRestartConfig.AUTO_UPDATE.get() && FMLEnvironment.production) checkNow();
        }, 0, CHECK_EVERY_HOURS, TimeUnit.HOURS);
    }

    /** The version waiting for a restart, or null. */
    public static String readyVersion() {
        return readyVersion;
    }

    /** What the newest release says about itself, as markdown. */
    public static String releaseNotes() {
        return releaseNotes;
    }

    /** Runs as the game closes, once the old jar is gone. Only has an effect when an update is ready. */
    public static void afterCleanup(Runnable task) {
        afterCleanup = task;
    }

    /** Checks right away, even when automatic updates are off. */
    public static CompletableFuture<Result> check() {
        return CompletableFuture.supplyAsync(Updater::checkNow, THREAD);
    }

    public static String currentVersion() {
        return ModList.get().getModContainerById(QuietRestart.MOD_ID)
                .map(c -> c.getModInfo().getVersion().toString()).orElse("0");
    }

    /** The Stable channel never sees releases that are marked as pre-releases on GitHub. */
    public static boolean isBeta() {
        return ConfigEdits.get(QuietRestartConfig.BETA_UPDATES);
    }

    /** For when a check finds nothing. */
    public static String upToDate() {
        return !isBeta() && currentVersion().contains("-") ? "No newer stable version yet." : "You have the newest version.";
    }

    private static Result checkNow() {
        LOGGER.info("[QuietRestart] Checking GitHub for updates (this is version {}, {} channel)", currentVersion(), isBeta() ? "Beta" : "Stable");
        Result r = update(isBeta() ? ALL : LATEST, DOWNLOADS, FMLPaths.MODSDIR.get(), currentVersion());
        switch (r.outcome) {
            case INSTALLED -> {
                if (readyVersion == null) {
                    // The running jar goes as the game closes. If Windows still holds it, the next start does it.
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                        removeOlder(FMLPaths.MODSDIR.get(), readyVersion);
                        if (afterCleanup != null) afterCleanup.run();
                    }, "QuietRestart cleanup"));
                }
                readyVersion = r.version;
                LOGGER.info("[QuietRestart] Version {} is downloaded. It starts with the next restart.", r.version);
            }
            case FAILED -> LOGGER.warn("[QuietRestart] Update check failed: {}", r.detail);
            case UP_TO_DATE -> LOGGER.info("[QuietRestart] This is the newest version.");
        }
        return r;
    }

    /** GitHub sometimes drops a connection without an answer, and is fine a moment later. */
    private static <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> body) throws IOException, InterruptedException {
        for (int tries = 1; ; tries++) {
            try {
                return HTTP.send(request, body);
            } catch (IOException e) {
                if (tries == 3) throw e;
                Thread.sleep(3_000L * tries);
            }
        }
    }

    static Result update(String api, String downloads, Path mods, String current) {
        try {
            HttpResponse<String> res = send(request(api, 15)
                    .header("Accept", "application/vnd.github+json").build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 404) return new Result(Outcome.UP_TO_DATE, current, "nothing released yet");
            if (res.statusCode() != 200) return failed("GitHub answered " + res.statusCode());

            JsonObject release = newest(JsonParser.parseString(res.body()));
            if (release == null) return new Result(Outcome.UP_TO_DATE, current, "nothing released yet");
            String version = versionOf(release);
            if (!version.matches("[0-9A-Za-z.+-]{1,40}")) return failed("odd version name");
            if (!isNewer(version, current)) return new Result(Outcome.UP_TO_DATE, current, "");

            JsonElement body = release.get("body");
            releaseNotes = body == null || body.isJsonNull() ? "" : body.getAsString();

            String fileName = QuietRestart.MOD_ID + "-" + version + ".jar";
            Path target = mods.resolve(fileName);
            if (version.equals(versionOf(target))) return new Result(Outcome.INSTALLED, version, "");

            for (JsonElement e : release.getAsJsonArray("assets")) {
                JsonObject asset = e.getAsJsonObject();
                if (asset.get("name").getAsString().equals(fileName)) {
                    return install(asset, downloads, target, version);
                }
            }
            return failed("release " + version + " has no " + fileName);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed("interrupted");
        } catch (Exception e) {
            return failed(e.toString());
        }
    }

    /** GitHub gives the latest stable release, or a list with the test versions in it. */
    private static JsonObject newest(JsonElement answer) {
        if (answer.isJsonObject()) return answer.getAsJsonObject();
        JsonObject best = null;
        for (JsonElement e : answer.getAsJsonArray()) {
            JsonObject release = e.getAsJsonObject();
            if (release.get("draft").getAsBoolean()) continue;
            if (best == null || isNewer(versionOf(release), versionOf(best))) best = release;
        }
        return best;
    }

    private static String versionOf(JsonObject release) {
        return release.get("tag_name").getAsString().replaceFirst("^v", "");
    }

    private static Result install(JsonObject asset, String downloads, Path target, String version) throws Exception {
        String url = asset.get("browser_download_url").getAsString();
        if (!url.startsWith(downloads)) return failed("unexpected download address");
        if (asset.get("size").getAsLong() > MAX_BYTES) return failed("the file is too large");
        JsonElement digest = asset.get("digest");
        if (digest == null || digest.isJsonNull() || !digest.getAsString().startsWith("sha256:")) {
            return failed("GitHub gave no checksum");
        }

        LOGGER.info("[QuietRestart] Downloading version {}...", version);
        Path part = target.resolveSibling(target.getFileName() + ".part"); // Forge only loads *.jar
        try {
            HttpResponse<InputStream> res = send(request(url, 120).build(), HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream in = res.body()) {
                if (res.statusCode() != 200) return failed("the download answered " + res.statusCode());
                bytes = in.readNBytes((int) MAX_BYTES + 1);
            }
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!digest.getAsString().equalsIgnoreCase("sha256:" + sha)) return failed("the checksum does not match");
            Files.write(part, bytes);
            if (!version.equals(versionOf(part))) return failed("the file is not QuietRestart " + version);
            if (!runsHere(part)) return failed(version + " is for another Minecraft version");
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            return new Result(Outcome.INSTALLED, version, "");
        } finally {
            Files.deleteIfExists(part);
        }
    }

    /** Deletes this mod's older jars. Other mods and newer versions are never touched. */
    static void removeOlder(Path mods, String current) {
        try (DirectoryStream<Path> jars = Files.newDirectoryStream(mods, "*.jar")) {
            for (Path jar : jars) {
                String version = versionOf(jar);
                if (version == null || !isNewer(current, version)) continue;
                try {
                    Files.delete(jar);
                    LOGGER.info("[QuietRestart] Deleted the old {}", jar.getFileName());
                } catch (IOException e) {
                    // Harmless: Forge keeps picking the newest. Windows lets go of it once the game closes.
                    jar.toFile().deleteOnExit();
                    LOGGER.debug("Could not remove {} yet: {}", jar.getFileName(), e.toString());
                }
            }
        } catch (IOException e) {
            LOGGER.debug("Could not look for old versions: {}", e.toString());
        }
    }

    static boolean isNewer(String version, String than) {
        return new DefaultArtifactVersion(version).compareTo(new DefaultArtifactVersion(than)) > 0;
    }

    /** This mod's version in a jar, or null when the jar is something else. */
    private static String versionOf(Path jar) {
        Config toml = modsToml(jar);
        if (toml == null) return null;
        List<Config> mods = toml.get("mods");
        if (mods == null || mods.size() != 1 || !QuietRestart.MOD_ID.equals(mods.get(0).get("modId"))) return null;
        Object version = mods.get(0).get("version");
        return version == null ? null : version.toString();
    }

    private static boolean runsHere(Path jar) throws Exception {
        Config toml = modsToml(jar);
        List<Config> needs = toml == null ? null : toml.get(List.of("dependencies", QuietRestart.MOD_ID));
        if (needs == null) return false;
        for (Config need : needs) {
            String installed = "minecraft".equals(need.get("modId")) ? FMLLoader.versionInfo().mcVersion()
                    : "forge".equals(need.get("modId")) ? FMLLoader.versionInfo().forgeVersion() : null;
            if (installed != null && !VersionRange.createFromVersionSpec(need.get("versionRange"))
                    .containsVersion(new DefaultArtifactVersion(installed))) return false;
        }
        return true;
    }

    private static Config modsToml(Path jar) {
        if (!Files.isRegularFile(jar)) return null;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry("META-INF/mods.toml");
            if (entry == null) return null;
            try (InputStreamReader in = new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)) {
                return new TomlParser().parse(in);
            }
        } catch (Exception e) {
            return null; // unreadable, so not ours to judge
        }
    }

    private static HttpRequest.Builder request(String url, int seconds) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(seconds))
                .header("User-Agent", "QuietRestart");
    }

    private static Result failed(String why) {
        return new Result(Outcome.FAILED, "", why);
    }
}
