package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The web console (JDK HttpServer, no dependencies): a page with the restart status and the chat.
 * Players who logged in with a code from the game ({@link WebLogins}) can also write, vote and, as
 * operators, restart. Everything it says about a player is checked again for every request.
 *
 * The port comes from the config. Until it is set there, -Dquietrestart.webPort or
 * QUIETRESTART_WEB_PORT count (default 8080).
 * Runs on dedicated servers by default; on integrated servers add -Dquietrestart.web=true.
 */
public final class WebConsole {
    private static HttpServer server;
    private static volatile HttpsFront front; // only with a certificate, and then the one on the port
    private static MinecraftServer mcServer;
    private static ExecutorService executor;

    private WebConsole() {}

    /** Whether this kind of server has a web console at all. */
    static boolean available(MinecraftServer server) {
        return server != null && (server.isDedicatedServer() || Boolean.getBoolean("quietrestart.web"));
    }

    /**
     * Starts, moves or stops the console to match the config. Returns false when the port can't be used.
     * A console that is already running then stays as it was.
     */
    public static synchronized boolean refresh(MinecraftServer server) {
        if (!available(server)) return true;
        if (!ConfigEdits.get(QuietRestartConfig.WEB_ENABLED)) {
            if (WebConsole.server != null) System.out.println("[QuietRestart] Web console turned off");
            stop();
            return true;
        }
        int port = port();
        String secure = WebCertificate.name();
        boolean samePort = WebConsole.server != null && port == (front == null ? WebConsole.server.getAddress().getPort() : front.port());
        if (samePort && secure.equals(front == null ? "" : front.name())) return true;
        if (samePort) stop(); // the port has to be free first
        HttpServer http = null;
        HttpsFront gate = null;
        try {
            http = HttpServer.create(secure.isEmpty() ? new InetSocketAddress(port)
                    : new InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
            if (!secure.isEmpty()) gate = new HttpsFront(port, http.getAddress().getPort(), secure, WebCertificate::context);
        } catch (IOException e) {
            if (http != null) http.stop(0);
            System.err.println("[QuietRestart] Web console can't use port " + port + ": " + e.getMessage());
            return false;
        }
        stop();
        http.createContext("/", WebConsole::handleRoot);
        http.createContext("/logo.png", WebConsole::handleLogo);
        http.createContext("/sw.js", WebConsole::handleWorker);
        http.createContext("/api/settings", WebConsole::handleSettings);
        http.createContext("/skin", WebConsole::handleSkin);
        http.createContext("/api/status", WebConsole::handleStatus);
        http.createContext("/api/chat", WebConsole::handleChat);
        http.createContext("/api/login", WebConsole::handleLogin);
        http.createContext("/api/login/discord", WebConsole::handleDiscordLogin);
        http.createContext("/api/logout", ex -> {
            if (!isOwnPost(ex)) return;
            WebLogins.logOut(key(ex));
            setKey(ex, "", 0);
            send(ex, 200, JSON, OK);
        });
        http.createContext("/api/discord", WebConsole::handleDiscord);
        http.createContext("/api/say", ex -> {
            if (isOwnPost(ex)) act(ex, false, (user, text) -> text.stripLeading().startsWith("/")
                    ? WebCommands.run(mcServer, user, text) : WebChat.say(mcServer, user, text, target(ex)));
        });
        http.createContext("/api/gif", ex -> {
            if (isOwnPost(ex)) act(ex, false, (user, text) -> WebChat.gif(mcServer, user.id(), user.name(), user.inGame(), true, text, target(ex)));
        });
        http.createContext("/api/react", ex -> {
            if (isOwnPost(ex)) act(ex, false, (user, text) -> !WebChat.isOn() ? "Chat is turned off on this page."
                    : WebChat.react(mcServer, user.id(), user.name(), target(ex), text));
        });
        http.createContext("/api/edit", ex -> {
            if (isOwnPost(ex)) act(ex, false, (user, text) -> !WebChat.isOn() ? "Chat is turned off on this page."
                    : WebChat.edit(mcServer, user.id(), user.inGame(), target(ex), text));
        });
        http.createContext("/api/delete", ex -> {
            if (isOwnPost(ex)) act(ex, false, (user, text) -> !WebChat.isOn() ? "Chat is turned off on this page."
                    : WebChat.delete(mcServer, user.id(), target(ex)));
        });
        http.createContext("/api/rooms", WebConsole::handleRooms);
        http.createContext("/emojis.json", WebConsole::handleEmojis);
        http.createContext("/api/picker", WebConsole::handlePicker);
        http.createContext("/api/people", WebConsole::handlePeople);
        http.createContext("/api/vote", ex -> {
            if (isOwnPost(ex)) act(ex, false, (user, text) -> RestartManager.voteFromWeb(user.inGame()));
        });
        http.createContext("/api/cancel", ex -> {
            if (isOwnPost(ex)) act(ex, true, (user, text) -> {
                RestartManager.cancelRestart(mcServer, "Cancelled by " + user.name());
                return null;
            });
        });
        http.createContext("/api/force", ex -> {
            if (isOwnPost(ex)) act(ex, true, (user, text) -> {
                if (!text.matches("\\d{1,6}")) return "That is not a number of seconds.";
                RestartManager.scheduleRestart(mcServer, Math.max(RestartManager.MIN_SCHEDULE_SECONDS,
                        Math.min(RestartManager.MAX_SCHEDULE_SECONDS, Integer.parseInt(text))), "Scheduled by " + user.name());
                return null;
            });
        });
        executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "quietrestart-web");
            t.setDaemon(true);
            return t;
        });
        http.setExecutor(executor);
        mcServer = server;
        http.start();
        WebConsole.server = http;
        front = gate;
        System.out.println("[QuietRestart] Web console listening on " + (gate == null ? "http://localhost:" : "https://" + secure + ":") + port + "/");
        return true;
    }

    public static synchronized void stop() {
        if (front != null) {
            front.stop();
            front = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        mcServer = null;
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    /** Where players open the page, without a slash at the end. Empty when an operator hasn't set it. */
    static String address() {
        String set = cleanAddress(ConfigEdits.get(QuietRestartConfig.WEB_ADDRESS));
        return set == null ? "" : set;
    }

    /** Null when it isn't a web address. Without http or https it gets http, like in a browser. */
    static String cleanAddress(String typed) {
        String s = typed.strip().replaceFirst("/+$", "");
        if (!s.isEmpty() && !s.matches("(?i)https?://.*")) s = "http://" + s;
        return s.isEmpty() || s.matches("(?i)https?://[a-z0-9.\\-]{1,253}(:\\d{1,5})?") ? s : null;
    }

    static synchronized boolean isRunning() {
        return server != null;
    }

    /** The port from the config, or else from outside it as before 1.5.11. */
    static int port() {
        int set = ConfigEdits.get(QuietRestartConfig.WEB_PORT);
        if (set > 0) return set;
        String prop = System.getProperty("quietrestart.webPort");
        if (prop == null || prop.isBlank()) prop = System.getenv("QUIETRESTART_WEB_PORT");
        try {
            int p = Integer.parseInt(prop == null ? "8080" : prop.trim());
            return (p >= 1 && p <= 65535) ? p : 8080;
        } catch (NumberFormatException e) {
            return 8080;
        }
    }

    private static final String JSON = "application/json", OK = "{\"ok\":true}", COOKIE = "quietrestart";
    private static final int MAX_BODY = 4096;

    private static void handleRoot(HttpExchange ex) throws IOException {
        if (!"/".equals(ex.getRequestURI().getPath())) {
            send(ex, 404, "text/plain; charset=utf-8", "Not found");
            return;
        }
        if (!isGet(ex)) return;
        byte[] random = new byte[18];
        new java.security.SecureRandom().nextBytes(random);
        String nonce = java.util.Base64.getEncoder().encodeToString(random);
        ex.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; img-src 'self' " + ChatPicture.SOURCES + "; connect-src 'self' https://api.klipy.com; worker-src 'self'; "
                + "script-src 'nonce-" + nonce + "'; style-src 'nonce-" + nonce + "'; base-uri 'none'; "
                + "form-action 'none'; frame-ancestors 'none'");
        ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        send(ex, 200, "text/html; charset=utf-8", loadPage().replace("{{nonce}}", nonce).replace("{{version}}", Updater.currentVersion()).replace("{{preview}}", preview(ex)));
    }

    /** What Discord and others show when someone posts the link. */
    private static String preview(HttpExchange ex) {
        String found = runOnServer(() -> {
            int online = mcServer.getPlayerCount();
            return serverName(mcServer) + "\n" + (online == 0 ? "Nobody" : Integer.toString(online))
                    + (online == 1 ? " player" : online == 0 ? "" : " players") + " online of " + mcServer.getMaxPlayers()
                    + ". " + (WebChat.isOn() ? "Chat with the server, vote" : "Vote") + " for a restart and see when the next one is.";
        });
        String[] text = (found == null ? "Minecraft server\nSee when the next restart is." : found).split("\n", 2);
        StringBuilder out = new StringBuilder();
        tag(out, "og:type", "website");
        tag(out, "og:site_name", "QuietRestart");
        tag(out, "og:title", text[0]);
        tag(out, "og:description", text[1]);
        String site = address().isEmpty() ? siteOf(ex) : address();
        if (!site.isEmpty()) {
            tag(out, "og:url", site + "/");
            tag(out, "og:image", site + "/logo.png");
            tag(out, "og:image:alt", "QuietRestart logo");
        }
        return out.toString();
    }

    /** The address this browser uses, or an empty text. */
    private static String siteOf(HttpExchange ex) {
        String host = ex.getRequestHeaders().getFirst("Host");
        return host != null && host.matches("[A-Za-z0-9.\\-]{1,253}(:\\d{1,5})?") // anyone can send anything here
                ? (isHttps(ex) ? "https://" : "http://") + host : "";
    }

    /** Connects the player's own Discord account with what Discord gave their browser, or disconnects it if that's empty. */
    private static void handleDiscord(HttpExchange ex) throws IOException {
        if (!isOwnPost(ex)) return;
        if (!WebLogins.mayTry(visitor(ex).getHostAddress())) {
            sendError(ex, 429, "Too many tries. Wait a minute.");
            return;
        }
        String login = body(ex).strip(), key = key(ex);
        WebLogins.User[] found = {null};
        if (runOnServer(() -> {
            found[0] = WebLogins.user(mcServer, key);
            return "";
        }) == null) {
            sendError(ex, 503, "The server did not respond in time.");
            return;
        }
        WebLogins.User user = found[0];
        if (user == null) {
            sendError(ex, 403, "Log in first.");
            return;
        }
        String error = null;
        if (login.isEmpty()) DiscordLinks.disconnect(user.id());
        else error = DiscordBridge.connectAccount(user.id(), user.name(), login);
        if (error != null) sendError(ex, 403, error);
        else send(ex, 200, JSON, OK);
    }

    /** The first line of the text in the multiplayer list, without its colours. */
    static String serverName(MinecraftServer server) {
        String motd = RestartManager.usualMotd(server).replaceAll("\u00a7.", "").split("\n", 2)[0].strip();
        return motd.isEmpty() ? "Minecraft server" : motd;
    }

    private static void tag(StringBuilder out, String name, String value) {
        out.append("<meta property=\"").append(name).append("\" content=\"")
                .append(value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")).append("\">\n");
    }

    /** Keeps a copy of the page in the browser, so it opens while the server is off. Browsers only allow this on https. */
    private static void handleWorker(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        try (InputStream in = WebConsole.class.getResourceAsStream("/web-worker.js")) {
            if (in == null) throw new IOException("web-worker.js is missing from the jar");
            send(ex, 200, "text/javascript; charset=utf-8", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /** GET lists the settings, POST changes the ones in a {"NAME": number} object. Operators only. */
    private static void handleSettings(HttpExchange ex) throws IOException {
        if ("GET".equals(ex.getRequestMethod())) {
            String key = key(ex);
            String json = runOnServer(() -> {
                WebLogins.User user = WebLogins.user(mcServer, key);
                return user == null || !user.operator() ? "" : ServerSetting.forWeb().toString();
            });
            if (json == null) sendError(ex, 503, "The server did not respond in time.");
            else if (json.isEmpty()) sendError(ex, 403, "Only operators can do that.");
            else send(ex, 200, JSON, json);
            return;
        }
        if (!isOwnPost(ex)) return;
        act(ex, true, (user, text) -> {
            Map<String, Integer> changes = new HashMap<>();
            try {
                JsonParser.parseString(text).getAsJsonObject().entrySet()
                        .forEach(e -> changes.put(e.getKey(), e.getValue().getAsInt()));
            } catch (RuntimeException e) {
                return "Those settings could not be read.";
            }
            for (ServerSetting s : ServerSetting.values()) if (!s.onPage()) changes.remove(s.name());
            RestartManager.applySettings(mcServer, WebCommands.quietSource(mcServer, user), changes);
            return null;
        });
    }

    /** The usual emojis by group, each as its character and names. */
    private static void handleEmojis(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        JsonObject out = new JsonObject();
        Emojis.groups().forEach((name, all) -> {
            JsonArray group = new JsonArray();
            for (Emojis.Choice c : all) group.add(c.text() + " " + String.join(" ", c.names()));
            out.add(name, group);
        });
        send(ex, 200, JSON, "public, max-age=3600", out.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The GIF key and the Discord server's emojis, for players who are logged in. */
    private static void handlePicker(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        String key = key(ex);
        String json = runOnServer(() -> WebLogins.user(mcServer, key) == null ? "" : Picker.forWeb());
        if (json == null) sendError(ex, 503, "The server did not respond in time.");
        else if (json.isEmpty()) sendError(ex, 403, "Log in first.");
        else send(ex, 200, JSON, json);
    }

    /** Who could be meant by "@...". The names of people on Discord are only for players. */
    private static void handlePeople(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        String key = key(ex), query = ex.getRequestURI().getQuery();
        String typed = query != null && query.startsWith("q=") ? query.substring(2) : "";
        java.util.List<com.quietrestart.network.S2CPeoplePacket.Person> away = new java.util.ArrayList<>();
        String user = runOnServer(() -> {
            if (WebLogins.user(mcServer, key) == null) return "";
            away.addAll(Mentions.awayFor(typed));
            return "yes";
        });
        if (user == null) sendError(ex, 503, "The server did not respond in time.");
        else if (user.isEmpty()) sendError(ex, 403, "Log in first.");
        else send(ex, 200, JSON, Mentions.forWeb(typed, away));
    }

    private static void handleLogo(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        try (InputStream in = WebConsole.class.getResourceAsStream("/assets/quietrestart/logo.png")) {
            if (in == null) throw new IOException("logo.png is missing from the jar");
            sendImage(ex, in.readAllBytes());
        }
    }

    private static void handleSkin(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        byte[] image = null;
        try {
            image = WebSkins.image(java.util.UUID.fromString(ex.getRequestURI().getPath().replaceFirst("^/skin/", "")));
        } catch (IllegalArgumentException e) {
            // not a player
        }
        if (image == null) send(ex, 404, "text/plain; charset=utf-8", "No skin");
        else sendImage(ex, image);
    }

    private static void handleStatus(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        String json = runOnServer(() -> RestartManager.statusJson(mcServer));
        send(ex, 200, JSON, json == null ? "{}" : json);
    }

    /** Who this browser is logged in as, and the chat after message ?after=N. */
    private static void handleChat(HttpExchange ex) throws IOException {
        if (!isGet(ex)) return;
        String query = ex.getRequestURI().getQuery(), key = key(ex);
        String site = siteOf(ex);
        long after = query != null && query.matches("after=\\d{1,18}") ? Long.parseLong(query.substring(6)) : 0L;
        String json = runOnServer(() -> {
            WebLogins.User user = WebLogins.user(mcServer, key);
            JsonObject out = new JsonObject();
            out.addProperty("chat", WebChat.isOn());
            out.addProperty("commands", WebCommands.isOn());
            out.add("messages", WebChat.since(after, user == null ? null : user.id()));
            if (user == null) {
                String app = DiscordBridge.loginApp(site + "/");
                if (app != null) out.addProperty("discordLogin", app);
                return out.toString();
            }
            WebChat.visited(user);
            out.add("visitors", WebChat.visitorsForWeb(mcServer));
            JsonObject me = new JsonObject();
            me.addProperty("id", user.id().toString());
            me.addProperty("name", user.name());
            me.addProperty("operator", user.operator());
            if (MonthlyPlayers.maySee(mcServer, user.name(), user.operator())) me.addProperty("monthly", MonthlyPlayers.count(mcServer));
            me.addProperty("inGame", user.inGame() != null);
            if (DiscordRooms.onWeb()) me.addProperty("rooms", true);
            JsonObject discord = DiscordBridge.accountFor(user.id(), site + "/", DiscordCommand.mayManage(user.name(), user.operator()));
            if (discord != null) me.add("discord", discord);
            out.add("me", me);
            return out.toString();
        });
        if (json == null) sendError(ex, 503, "The server did not respond in time.");
        else send(ex, 200, JSON, json);
    }

    private static final java.util.regex.Pattern ROOM = java.util.regex.Pattern.compile("room=(\\d{5,19})(?:&(?:message=(\\d{5,19})|version=(-?\\d{1,9})))?");

    /** Discord channels: reads with GET; POST writes, or changes a message. */
    private static void handleRooms(HttpExchange ex) throws IOException {
        String query = ex.getRequestURI().getQuery();
        java.util.regex.Matcher m = ROOM.matcher(query == null ? "" : query);
        boolean found = m.matches();
        if ("POST".equals(ex.getRequestMethod())) {
            if (!isOwnPost(ex)) return;
            if (!found) sendError(ex, 400, "That channel doesn't exist.");
            else act(ex, false, (user, text) -> DiscordRooms.fromWeb(mcServer, user, m.group(1), m.group(2) == null ? "" : m.group(2), text));
            return;
        }
        if (!isGet(ex)) return;
        String key = key(ex), json = runOnServer(() -> DiscordRooms.forWeb(WebLogins.user(mcServer, key), found ? m.group(1) : "",
                found && m.group(3) != null ? Integer.parseInt(m.group(3)) : -1));
        if (json == null) sendError(ex, 503, "The server did not respond in time.");
        else send(ex, 200, JSON, json);
    }

    private static void handleLogin(HttpExchange ex) throws IOException {
        if (!isOwnPost(ex)) return;
        if (!WebLogins.mayTry(visitor(ex).getHostAddress())) {
            sendError(ex, 429, "Too many tries. Wait a minute.");
            return;
        }
        String key = WebLogins.logIn(body(ex));
        if (key == null) {
            sendError(ex, 403, "That code is wrong or too old. Type /qr login in the game for a new one.");
            return;
        }
        setKey(ex, key, 30 * 24 * 3600);
        send(ex, 200, JSON, OK);
    }

    /** For players who connected their Discord account before. */
    private static void handleDiscordLogin(HttpExchange ex) throws IOException {
        if (!isOwnPost(ex)) return;
        if (!WebLogins.mayTry(visitor(ex).getHostAddress())) {
            sendError(ex, 429, "Too many tries. Wait a minute.");
            return;
        }
        DiscordBridge.Account account = DiscordBridge.whoIs(body(ex).strip());
        var link = account.problem() != null ? null : DiscordLinks.find(account.id());
        if (link == null) {
            sendError(ex, 403, account.problem() != null ? account.problem()
                    : "This Discord account isn't connected to a player yet. Log in with /qr login once, then press Connect Discord.");
            return;
        }
        setKey(ex, WebLogins.logIn(link.getKey(), link.getValue().player()), 30 * 24 * 3600);
        send(ex, 200, JSON, OK);
    }

    private interface Action {
        /** Returns what went wrong, or null. */
        String run(WebLogins.User user, String body);
    }

    /** The message that a request is about, or 0. */
    private static long target(HttpExchange ex) {
        String query = ex.getRequestURI().getQuery();
        return query != null && query.matches("to=\\d{1,18}") ? Long.parseLong(query.substring(3)) : 0L;
    }

    private static void act(HttpExchange ex, boolean operatorsOnly, Action action) throws IOException {
        String body = body(ex), key = key(ex);
        String result = runOnServer(() -> {
            WebLogins.User user = WebLogins.user(mcServer, key);
            if (user == null) return "Log in first.";
            if (operatorsOnly && !user.operator()) return "Only operators can do that.";
            String error = action.run(user, body);
            return error == null ? "" : error;
        });
        if (result == null) sendError(ex, 503, "The server did not respond in time.");
        else if (!result.isEmpty()) sendError(ex, 403, result);
        else send(ex, 200, JSON, OK);
    }

    private static boolean isGet(HttpExchange ex) throws IOException {
        if ("GET".equals(ex.getRequestMethod())) return true;
        if ("HEAD".equals(ex.getRequestMethod())) ex.sendResponseHeaders(200, -1);
        else sendError(ex, 405, "Method not allowed.");
        ex.close();
        return false;
    }

    /** Other websites can't add this header, so they can't act for someone who is logged in here. */
    private static boolean isOwnPost(HttpExchange ex) throws IOException {
        if ("POST".equals(ex.getRequestMethod()) && ex.getRequestHeaders().containsKey("X-QuietRestart")) return true;
        sendError(ex, 405, "Method not allowed.");
        return false;
    }

    private static String body(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readNBytes(MAX_BODY), StandardCharsets.UTF_8);
    }

    private static java.net.InetAddress visitor(HttpExchange ex) {
        HttpsFront gate = front;
        java.net.InetAddress real = gate == null ? null : gate.visitor(ex.getRemoteAddress().getPort());
        return real == null ? ex.getRemoteAddress().getAddress() : real;
    }

    /** With a certificate of its own, or behind a proxy that adds one. */
    private static boolean isHttps(HttpExchange ex) {
        return front != null || "https".equalsIgnoreCase(ex.getRequestHeaders().getFirst("X-Forwarded-Proto"));
    }

    private static String key(HttpExchange ex) {
        for (String header : ex.getRequestHeaders().getOrDefault("Cookie", java.util.List.of())) {
            for (String cookie : header.split(";")) {
                String c = cookie.strip();
                if (c.startsWith(COOKIE + "=")) return c.substring(COOKIE.length() + 1);
            }
        }
        return null;
    }

    private static void setKey(HttpExchange ex, String key, int seconds) {
        ex.getResponseHeaders().add("Set-Cookie", COOKIE + "=" + key + "; Path=/; Max-Age=" + seconds
                + "; HttpOnly; SameSite=Strict" + (isHttps(ex) ? "; Secure" : ""));
    }

    /** Runs work on the server thread and waits (briefly) for the result. */
    private static String runOnServer(Supplier<String> work) {
        MinecraftServer s = mcServer;
        if (s == null) return null;
        CompletableFuture<String> future = new CompletableFuture<>();
        s.execute(() -> {
            try {
                future.complete(work.get());
            } catch (Exception e) {
                future.completeExceptionally(e);
            }
        });
        try {
            return future.get(3, TimeUnit.SECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    private static void sendError(HttpExchange ex, int status, String message) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("error", message);
        send(ex, status, JSON, o.toString());
    }

    private static void sendImage(HttpExchange ex, byte[] png) throws IOException {
        send(ex, 200, "image/png", "public, max-age=3600", png);
    }

    private static void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        send(ex, status, contentType, "no-store", body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, String cache, byte[] bytes) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", cache);
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** The page lives in src/main/resources/web-console.html. */
    private static String loadPage() throws IOException {
        try (InputStream in = WebConsole.class.getResourceAsStream("/web-console.html")) {
            if (in == null) throw new IOException("web-console.html is missing from the jar");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
