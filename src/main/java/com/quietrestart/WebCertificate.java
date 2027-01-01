package com.quietrestart;

import com.quietrestart.network.C2SHttpsPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CHttpsPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.loading.FMLPaths;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * https for the web page, with a free name from DuckDNS and a free certificate from Let's Encrypt, which is
 * renewed by itself. The name is proven with a DNS record, so it works on any port and behind any host.
 *
 * The DuckDNS token and the keys have a file of their own. They are never logged or sent to a player.
 */
public final class WebCertificate {
    private static final String FILE = "quietrestart-https.properties", ENDING = ".duckdns.org";
    private static final String DUCKDNS = System.getProperty("quietrestart.duckdns", "https://www.duckdns.org/update");
    private static final String LOOKUP = System.getProperty("quietrestart.dns", "https://dns.google/resolve");

    private static Properties saved = new Properties();
    private static volatile SSLContext context;
    private static volatile X509Certificate certificate;
    private static volatile String step = "", problem = "";
    private static ScheduledExecutorService worker;
    private static MinecraftServer mc;

    private WebCertificate() {}

    /** Before the web page starts, so it opens with https right away. */
    static synchronized void start(MinecraftServer server) {
        stop();
        if (!WebConsole.available(server)) return;
        mc = server;
        load();
        worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "quietrestart-certificate");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(WebCertificate::renew, 1, 12 * 60, TimeUnit.MINUTES);
    }

    static synchronized void stop() {
        if (worker != null) worker.shutdownNow();
        worker = null;
        mc = null;
        context = null;
        certificate = null;
        saved = new Properties();
        step = problem = "";
    }

    /** The name the page has a certificate for, or an empty text. */
    static synchronized String name() {
        return context == null ? "" : saved.getProperty("name", "");
    }

    static SSLContext context() {
        return context;
    }

    // ---- The setup page ----

    public static void handle(ServerPlayer player, C2SHttpsPacket packet) {
        if (!player.hasPermissions(2) || !WebConsole.available(player.getServer())) return;
        switch (packet.action()) {
            case SHOW -> {}
            case ON -> turnOn(player.getGameProfile().getName(), packet.name(), packet.token());
            case OFF -> {
                if (step.isEmpty() && !name().isEmpty()) {
                    turnOff();
                    System.out.println("[QuietRestart] " + player.getGameProfile().getName() + " turned off https for the web page");
                }
            }
        }
        X509Certificate now = certificate;
        ModNetwork.sendHttps(player, new S2CHttpsPacket(savedName(), !name().isEmpty(), player.getServer().usesAuthentication(), step, problem,
                name().isEmpty() ? "" : WebConsole.address(), now == null ? 0L : now.getNotAfter().getTime()));
    }

    private static synchronized String savedName() {
        return saved.getProperty("name", "").replace(ENDING, "");
    }

    /** "Name", "name.duckdns.org" and "http://name.duckdns.org" are all the same. Empty when it can't be one. */
    static String cleanName(String typed) {
        String name = typed.strip().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("[/:].*$", "");
        if (name.endsWith(ENDING)) name = name.substring(0, name.length() - ENDING.length());
        return name.matches("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?") ? name : "";
    }

    private static synchronized void turnOn(String who, String typedName, String typedToken) {
        if (worker == null || !step.isEmpty()) return;
        String name = cleanName(typedName), token = typedToken.strip();
        if (token.isEmpty() && name.equals(savedName())) token = saved.getProperty("token", "");
        if (name.isEmpty()) {
            problem = "That isn't a DuckDNS name.";
            return;
        }
        if (!token.matches("[A-Za-z0-9-]{8,64}")) {
            problem = "That isn't a DuckDNS token. Copy it from the top of duckdns.org.";
            return;
        }
        String full = name + ENDING, key = token;
        step = "Checking the name with DuckDNS...";
        problem = "";
        worker.execute(() -> {
            if (!get(full, key)) return;
            System.out.println("[QuietRestart] " + who + " turned on https for the web page");
            MinecraftServer server = mc;
            if (server != null) server.execute(() -> {
                useAddress(full);
                WebConsole.refresh(server);
            });
        });
    }

    private static void turnOff() {
        MinecraftServer server;
        synchronized (WebCertificate.class) {
            String host = name();
            if (hostOf(WebConsole.address()).equals(host)) {
                ConfigEdits.set(QuietRestartConfig.WEB_ADDRESS, "");
                QuietRestartConfig.SPEC.save();
            }
            for (String s : new String[]{"name", "token", "key", "chain"}) saved.remove(s);
            save();
            context = null;
            certificate = null;
            problem = "";
            server = mc;
        }
        WebConsole.refresh(server);
    }

    /** For /qr login and link previews. Keeps a port that was set by hand, since a host may give it another number outside. */
    private static void useAddress(String name) {
        String old = WebConsole.address();
        String port = old.matches(".*:\\d+") ? old.substring(old.lastIndexOf(':')) : ":" + WebConsole.port();
        ConfigEdits.set(QuietRestartConfig.WEB_ADDRESS, "https://" + name + (port.equals(":443") ? "" : port));
        QuietRestartConfig.SPEC.save();
    }

    private static String hostOf(String address) {
        return address.replaceFirst("(?i)^https?://", "").replaceFirst(":\\d+$", "");
    }

    // ---- The certificate ----

    private static void renew() {
        X509Certificate now = certificate;
        String name, token;
        synchronized (WebCertificate.class) {
            name = name();
            token = saved.getProperty("token", "");
        }
        if (now == null || name.isEmpty()) return;
        long left = now.getNotAfter().getTime() - System.currentTimeMillis();
        if (left > (now.getNotAfter().getTime() - now.getNotBefore().getTime()) / 3) return;
        step = "Renewing the certificate...";
        if (get(name, token)) System.out.println("[QuietRestart] Renewed the web page's certificate");
    }

    /** On the worker thread. New visits use the new certificate right away. */
    private static boolean get(String name, String token) {
        try {
            duck(name, token, "&txt=quietrestart"); // finds out whether the name and token are right
            KeyPair account = accountKey(), key = newKey();
            step = "Asking Let's Encrypt for a certificate...";
            String chain = new AcmeClient(account).order(name, key, text -> {
                step = "Proving that the name is yours...";
                duck(name, token, "&txt=" + text);
                waitFor(name, text);
            });
            synchronized (WebCertificate.class) {
                if (worker == null) return false; // the server stopped meanwhile
                use(key, chain);
                saved.setProperty("name", name);
                saved.setProperty("token", token);
                saved.setProperty("key", text(key.getPrivate().getEncoded()));
                saved.setProperty("chain", chain);
                save();
            }
            problem = "";
            try {
                duck(name, token, "&txt=&clear=true");
            } catch (IOException e) {
                // an old record does no harm
            }
            return true;
        } catch (AcmeClient.Refused e) {
            problem = e.getMessage();
        } catch (InterruptedException e) {
            return false;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            problem = "Could not reach DuckDNS or Let's Encrypt. Try again in a few minutes."; // the error's own text may have the token
            System.err.println("[QuietRestart] Certificate: " + e.getClass().getSimpleName());
        } finally {
            step = "";
        }
        System.err.println("[QuietRestart] No certificate for the web page: " + problem);
        return false;
    }

    private static void duck(String name, String token, String change) throws IOException, InterruptedException {
        String domain = name.substring(0, name.length() - ENDING.length());
        String answer = fetch(DUCKDNS + "?domains=" + domain + "&token=" + token + change);
        if (answer.startsWith("KO")) throw new AcmeClient.Refused("DuckDNS doesn't accept this name and token together. Check both.");
        if (!answer.startsWith("OK")) throw new IOException("DuckDNS didn't answer as usual");
    }

    /** DuckDNS gives every name under this one the same record, and one nobody asked for before isn't remembered anywhere. */
    private static void waitFor(String name, String text) throws InterruptedException {
        for (int i = 0; i < 20; i++) {
            Thread.sleep(3000);
            try {
                if (fetch(LOOKUP + "?type=TXT&name=q" + UUID.randomUUID().toString().substring(0, 8) + "." + name).contains(text)) break;
            } catch (IOException e) {
                // only a check, so keep waiting
            }
        }
        Thread.sleep(3000);
    }

    private static String fetch(String url) throws IOException, InterruptedException {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private static void use(KeyPair key, String chain) throws GeneralSecurityException, IOException {
        Certificate[] all = CertificateFactory.getInstance("X.509")
                .generateCertificates(new ByteArrayInputStream(chain.getBytes(StandardCharsets.US_ASCII))).toArray(new Certificate[0]);
        if (all.length == 0) throw new GeneralSecurityException("empty certificate");
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry("web", key.getPrivate(), new char[0], all);
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, new char[0]);
        SSLContext made = SSLContext.getInstance("TLS");
        made.init(keys.getKeyManagers(), null, null);
        certificate = (X509Certificate) all[0];
        context = made;
    }

    // ---- The file ----

    private static KeyPair newKey() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    /** Let's Encrypt knows the server by this key. */
    private static synchronized KeyPair accountKey() throws GeneralSecurityException {
        if (saved.containsKey("account") && saved.containsKey("accountPublic")) {
            try {
                KeyFactory f = KeyFactory.getInstance("EC");
                return new KeyPair(f.generatePublic(new X509EncodedKeySpec(bytes("accountPublic"))), f.generatePrivate(new PKCS8EncodedKeySpec(bytes("account"))));
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                // edited by hand, so make another
            }
        }
        KeyPair made = newKey();
        saved.setProperty("account", text(made.getPrivate().getEncoded()));
        saved.setProperty("accountPublic", text(made.getPublic().getEncoded()));
        save();
        return made;
    }

    private static byte[] bytes(String name) {
        return Base64.getDecoder().decode(saved.getProperty(name));
    }

    private static String text(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE);
    }

    private static void load() {
        if (!Files.exists(path())) return;
        try (Reader in = Files.newBufferedReader(path())) {
            saved.load(in);
            if (saved.getProperty("name", "").isEmpty() || !saved.containsKey("key")) return;
            use(new KeyPair(null, KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(bytes("key")))), saved.getProperty("chain", ""));
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            problem = "The saved certificate could not be read. Turn https on again.";
            System.err.println("[QuietRestart] Could not read " + FILE + ": " + e.getClass().getSimpleName());
        }
    }

    private static void save() {
        Path temp = path().resolveSibling(FILE + ".tmp");
        try {
            try (Writer out = Files.newBufferedWriter(temp)) {
                saved.store(out, "https for the web page. Set it up in the game with /qr settings, on the Web tab.\n"
                        + "The token and the keys are like passwords. Don't share this file.");
            }
            Files.move(temp, path(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("[QuietRestart] Could not save " + FILE + ": " + e.getClass().getSimpleName());
        }
    }
}
