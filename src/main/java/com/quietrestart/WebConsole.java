package com.quietrestart;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Tiny built-in web console (JDK HttpServer, no dependencies).
 * Serves a live status page at http://localhost:&lt;port&gt;/ and JSON at
 * /api/status. Port: -Dquietrestart.webPort or QUIETRESTART_WEB_PORT (default 8080).
 * Cancel/Force require the QUIETRESTART_ADMIN_TOKEN env var as X-Admin-Token.
 * Runs on dedicated servers by default; on integrated servers add -Dquietrestart.web=true.
 */
public final class WebConsole {
    private static HttpServer server;
    private static MinecraftServer mcServer;
    private static ExecutorService executor;

    private WebConsole() {}

    public static synchronized void start(MinecraftServer server) {
        if (server == null || WebConsole.server != null) return;
        if (!server.isDedicatedServer() && !Boolean.getBoolean("quietrestart.web")) return;

        int port = port();
        try {
            HttpServer http = HttpServer.create(new InetSocketAddress(port), 0);
            http.createContext("/", WebConsole::handleRoot);
            http.createContext("/api/status", WebConsole::handleStatus);
            http.createContext("/api/vote", ex -> handleAction(ex, false, () -> {
                String error = RestartManager.castWebVote(mcServer);
                return error == null ? "{\"ok\":true}" : "{\"error\":\"" + error + "\"}";
            }));
            http.createContext("/api/cancel", ex -> handleAction(ex, true, () -> {
                RestartManager.cancelRestart(mcServer, "Cancelled from web console");
                return "{\"ok\":true}";
            }));
            http.createContext("/api/force", ex -> {
                int seconds = secondsParam(ex, 10);
                handleAction(ex, true, () -> {
                    RestartManager.scheduleRestart(mcServer, seconds, "Scheduled from web console");
                    return "{\"ok\":true}";
                });
            });
            executor = Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "quietrestart-web");
                t.setDaemon(true);
                return t;
            });
            http.setExecutor(executor);
            http.start();
            WebConsole.server = http;
            mcServer = server;
            System.out.println("[QuietRestart] Web console listening on http://localhost:" + port + "/");
        } catch (IOException e) {
            System.err.println("[QuietRestart] Web console failed to start on port " + port + ": " + e.getMessage());
        }
    }

    public static synchronized void stop() {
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

    private static int port() {
        String prop = System.getProperty("quietrestart.webPort");
        if (prop == null || prop.isBlank()) prop = System.getenv("QUIETRESTART_WEB_PORT");
        try {
            int p = Integer.parseInt(prop == null ? "8080" : prop.trim());
            return (p >= 1 && p <= 65535) ? p : 8080;
        } catch (NumberFormatException e) {
            return 8080;
        }
    }

    private static void handleRoot(HttpExchange ex) throws IOException {
        if (!"/".equals(ex.getRequestURI().getPath())) {
            send(ex, 404, "text/plain; charset=utf-8", "Not found");
            return;
        }
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            send(ex, 405, "text/plain; charset=utf-8", "Method not allowed");
            return;
        }
        send(ex, 200, "text/html; charset=utf-8", loadPage());
    }

    private static void handleStatus(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            send(ex, 405, "application/json", "{\"error\":\"method\"}");
            return;
        }
        String json = runOnServer(() -> RestartManager.statusJson(mcServer));
        send(ex, 200, "application/json", json == null ? "{}" : json);
    }

    private static void handleAction(HttpExchange ex, boolean adminOnly, Supplier<String> action) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            send(ex, 405, "application/json", "{\"error\":\"method\"}");
            return;
        }
        if (adminOnly && !checkAdmin(ex)) {
            send(ex, 403, "application/json",
                    "{\"error\":\"That needs the admin token set in QUIETRESTART_ADMIN_TOKEN on the server.\"}");
            return;
        }
        ex.getRequestBody().readAllBytes();
        String result = runOnServer(action);
        if (result == null) {
            send(ex, 503, "application/json", "{\"error\":\"The server did not respond in time.\"}");
            return;
        }
        send(ex, result.startsWith("{\"error\"") ? 409 : 200, "application/json", result);
    }

    /** Reads ?seconds=N, clamped to the same limits as the /qr schedule command. */
    private static int secondsParam(HttpExchange ex, int fallback) {
        String query = ex.getRequestURI().getQuery();
        if (query == null || !query.startsWith("seconds=")) return fallback;
        try {
            int seconds = Integer.parseInt(query.substring("seconds=".length()));
            return Math.max(RestartManager.MIN_SCHEDULE_SECONDS,
                    Math.min(RestartManager.MAX_SCHEDULE_SECONDS, seconds));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean checkAdmin(HttpExchange ex) {
        String expected = System.getenv("QUIETRESTART_ADMIN_TOKEN");
        if (expected == null || expected.isBlank()) return false;
        String given = ex.getRequestHeaders().getFirst("X-Admin-Token");
        return expected.equals(given);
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

    private static void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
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
