package com.quietrestart;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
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
                RestartManager.castWebVote(mcServer);
                return "{\"ok\":true}";
            }));
            http.createContext("/api/cancel", ex -> handleAction(ex, true, () -> {
                RestartManager.cancelRestart(mcServer, "Cancelled from web console");
                return "{\"ok\":true}";
            }));
            http.createContext("/api/force", ex -> handleAction(ex, true, () -> {
                RestartManager.scheduleRestart(mcServer, 10, "Forced from web console");
                return "{\"ok\":true}";
            }));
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
        send(ex, 200, "text/html; charset=utf-8", PAGE);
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
                    "{\"error\":\"admin token required (set QUIETRESTART_ADMIN_TOKEN and send X-Admin-Token)\"}");
            return;
        }
        ex.getRequestBody().readAllBytes();
        String result = runOnServer(action);
        send(ex, 200, "application/json", result == null ? "{\"ok\":true}" : result);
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

    private static final String PAGE = """
<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>QuietRestart — Web Console</title>
<style>
  :root{--text:#f8fafc;--sub:#94a3b8;--faint:#5e6b7a;--accent:#1ed760;--accent2:#1fdf64;--red:#f87171;--border:#ffffff14}
  *{box-sizing:border-box}
  body{margin:0;font-family:system-ui,-apple-system,'Segoe UI',sans-serif;color:var(--text);min-height:100vh;display:flex;justify-content:center;padding:40px 16px;
    background:radial-gradient(640px 420px at 82% -6%,#1ed76033,transparent 62%),radial-gradient(560px 420px at 8% 108%,#00bcd422,transparent 60%),linear-gradient(#23252c,#0f1013)}
  .wrap{width:min(660px,100%)}
  .panel{position:relative;border-radius:20px;padding:20px 18px 16px;border:1px solid #ffffff24;
    background:linear-gradient(180deg,#191b21e6,#101114e0);box-shadow:0 8px 32px #000000a6,0 0 0 1px #00000040,0 0 42px #1ed76014}
  .head{display:flex;align-items:center;gap:12px}
  .logo{width:40px;height:40px;border-radius:11px;background:linear-gradient(180deg,var(--accent2),var(--accent));display:grid;place-items:center;flex:none}
  h1{margin:0;font-size:17px;font-weight:700;letter-spacing:-.01em}
  .sub{color:var(--sub);font-size:13px;margin-top:1px}
  .badge{margin-left:auto;display:flex;align-items:center;gap:7px;background:#12271a;border:1px solid #2f6b45;color:var(--accent);padding:5px 12px;border-radius:999px;font-size:11px;font-weight:800;letter-spacing:.06em}
  .dot{width:7px;height:7px;border-radius:50%;background:var(--accent);animation:pulse 1.6s infinite}
  @keyframes pulse{0%,100%{opacity:1}50%{opacity:.35}}
  .card{background:#ffffff0d;border:1px solid var(--border);border-radius:16px;padding:16px;margin-top:14px}
  .hero{display:flex;gap:18px;align-items:center}
  .ring{width:104px;height:104px;border-radius:50%;display:grid;place-items:center;flex:none;background:conic-gradient(var(--accent) 0deg,#26282e 0deg)}
  .ringin{width:78px;height:78px;border-radius:50%;background:#14161a;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:1px}
  .pct{font-size:13px;font-weight:700;color:var(--sub)}
  .k{font-size:11px;letter-spacing:.14em;color:var(--accent);font-weight:800}
  .votes{font-size:21px;font-weight:800;margin-top:4px}
  .reason{color:var(--sub);font-size:13px;margin-top:2px}
  .count{font-size:24px;font-weight:900;margin-top:4px;display:none}
  .count.urgent{color:var(--red)}
  .chip{display:inline-flex;margin-top:10px;background:#12271a;border:1px solid #2f6b45;color:var(--accent);border-radius:999px;padding:4px 12px;font-size:11px;font-weight:800;letter-spacing:.05em}
  .chip.urgent{background:#3a1518;border-color:#6e2b30;color:var(--red)}
  .chips{display:flex;flex-wrap:wrap;gap:7px;margin-top:12px}
  .vchip{background:#ffffff12;border:1px solid var(--border);border-radius:999px;padding:5px 12px;font-size:13px}
  .stats{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-top:12px}
  .stat .row{display:flex;align-items:center;gap:9px}
  .ic{width:26px;height:26px;border-radius:50%;background:#1ed76026;display:grid;place-items:center;flex:none}
  .lab{font-size:11px;letter-spacing:.1em;color:var(--sub);font-weight:700}
  .det{margin-left:auto;color:var(--accent);font-size:11px;font-weight:700}
  .val{font-size:21px;font-weight:800;margin-top:9px;padding-left:2px}
  .empty{display:flex;align-items:center;gap:10px;border-radius:12px}
  .empty .val{margin:0 0 0 auto;font-size:15px;padding:0}
  .btns{display:flex;flex-direction:column;gap:10px;margin-top:14px}
  .row2{display:flex;gap:10px}
  button{border:0;cursor:pointer;font-weight:800;font-size:14px;font-family:inherit;border-radius:999px;padding:13px 22px;display:inline-flex;align-items:center;justify-content:center;gap:9px;transition:transform .12s}
  button:hover{transform:scale(1.03)} button:active{transform:scale(.97)}
  .primary{width:100%;background:linear-gradient(180deg,var(--accent2),var(--accent));color:#000}
  .ghost{flex:1;background:#1c1d20;color:#b3b3b3;border:1px solid #ffffff2e}
  .ghost:hover{color:var(--text)}
  .danger{flex:1;background:#3a1518;color:var(--red);border:1px solid #6e2b30}
  input{width:100%;background:#00000066;border:1px solid var(--border);color:var(--text);border-radius:999px;padding:12px 18px;font-size:14px;font-family:inherit}
  input:focus{outline:2px solid var(--accent);outline-offset:1px}
  .err{color:var(--red);font-size:13px;margin-top:10px;min-height:18px}
  .note{color:var(--faint);font-size:12px;margin-top:6px;text-align:center}
</style></head><body><div class="wrap"><div class="panel">
  <div class="head">
    <div class="logo" style="background:none"><img src="data:image/png;base64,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" width="40" height="40" alt="QuietRestart logo" style="display:block;border-radius:11px"></div>
    <div><h1>QuietRestart</h1><div class="sub">Server control</div></div>
    <div class="badge"><span class="dot"></span>LIVE</div>
  </div>

  <div class="card hero">
    <div class="ring" id="ring"><div class="ringin">
      <img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAADAUlEQVR4nNWXP2gUQRTGf7u5xISLBBRiCh0EC7OlRQgYiI1CBDvBQlRWsJYg6UTEwkZBsLESXIxYCJZiuNgoaJPCcg0SCItFvEJItDhy/+Qlb869zd3tXs5gfDDM7uy8733vvZl5s/CPxelmsgl9md+XMq0aeUGd/0WcrJ6LVyb0DXBDo5DUFa+rwNPICyKrk4adSzHsAq7OKwEXgDspmGvAE+CACf0KUIu8oNY1AbPtgShKEyDUw4q2pK4dkzlEXlBKYNUzEzB/Qn4CuAyMAHeBckynla6MlU3o54F7wDrwMvKClXYknOTA6PMZd3BibOsR+AxsvWh/DniWEoHrwKKmAu1PAcXS0hrFawtN6XCTBAYnxmzo59RoPTY3r0YGtY83O5aP4dYVY04wBbtjBMz2orNKy8AwsALcj7wgMKF/FDijc1rtAhl7H3nBNxP6PnAbkDT+Ak5qNKyDLSPgaJ5m1bgsqCJQMKEvALn6ZrWgIS4k2qJ+y+ncgupWFWtWsZuIO3HvhZkqf2FvZDzygmVrSwbiC8nmekP3e1UJtgp3VrG6dT28NhK2aBCIbZEh4GsPRjuRGUrYokFgdH6mr3h1QbyeB06zN/IJmIrZorEIB8YPW4/f7JHxBnbMFo0IuMP9VTmtyqvrD/qPj0iIppVgr6kQLFlwH8qr6w+1pG95vy+k3UE0BTxS5v3AwV1EQnB+av0Q3FvAx+RBlEsS0rNAis9EbPydAnUjQvxs7H1EC5ybpRxXYufA68gLLrELMaH/Crio0bAlnSwEnNjdr2JCX57fCqamZUcRU7HfIuC8GrVzna5vRLG0yA7xAClGWSSvOqnrxs0A5pjQt1cykU73PPutpDp/hUAl8gIJ5aReUo5o36rZb5Oq0zLvWddATZ+nTejf1Jre9nKZdMyE/rAeZrXdrIFNjY70x4DHGQ23wxrQfidTmkXOAGG6BISq2KsMKNaSYjdF0elwI5Z8XgEO9Xgf+AG8iLzge9afFbJsn26lHaaTopD2I5pV9u8P628p3ypSSEfXdwAAAABJRU5ErkJggg==" width="24" height="24" alt="" style="display:block">
      <div class="pct" id="pct">0%</div>
    </div></div>
    <div style="flex:1;min-width:0">
      <div class="k" id="votek">RESTART VOTE</div>
      <div class="votes" id="votes">—</div>
      <div class="reason" id="reason">Waiting for server…</div>
      <div class="count" id="count"></div>
      <span class="chip" id="windowChip">60s VOTE WINDOW</span>
      <div class="chips" id="voters"></div>
    </div>
  </div>

  <div class="stats">
    <div class="card stat" style="margin-top:0"><div class="row"><span class="ic"><img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAAD8UlEQVR4nM1XT2wUVRz+3uwsNFpCEURK3BEukOkJo/UoSgxpUQETSAgEd24eSfSCJ6MXSUyM3PA2LdGYNNFDAyVKiF5djZx2AkFqpoY2ASLNFtO47Y75lu814+ssdKGKL5nMm/fe7/t+7/3+vQEeczPdCgRJRBmvQDYD0ErDmO/Vb0ESlYIk8lawzuPaVTuBDe+/5K17ewBpGLdE0A/geQA7ADytZTcBXAXwSxrG01aRxmgdf3z8Y+uhFQiSqJSG8aL6QwDeAbCbenUQuQPgBwCfp2E84WJ0pUAgwUq9ut0YcxrAm+iujWdZdmJqYGTyfkqY+5EHSbQHwFe5o4aO+lsAPwNoHzcAmuUFAHtlGuRMcyQN40udlDDuwNZLh0s39oxx568aY3iMa7RuEsAHAMbSMJ4vUrxSr/YYYw4B+AjAdkXGXwCG0jD+3mJ3VCC45+UUqtChAPQp5M5lWVadGhi5rXV+GsYL/RNv+fyeHv5mwY5JkY3GmBjAGwxN+QYdd4qc1qHZloWV4vgMgKc0f74xWt9PcpJISZrnufK29TU+7GuMIehzbWO0foCywiDWmaIc4Tl2bwVJ9BqAYWlOjY/eOVVr8fi0Q09AtPcuPXs1xrkFrqUMZYXB/jCxxVFapsDC9F3bPSEzcO5kGsazlXrVd21nM5+ef+xMPkSTzBJDWJmw81zwbHqlUJBEzwB4Rb7xKx1u8+hQ+8jtKQGgGWh7L/cUtUXJjgmLmLvJIa62/3nOSbwIoFf982kYN3sGt9gjp38sMgJkikYH4iVfkmxTvsC2ThxLnL4TDTtzGLU8oJzvoHICFXhZx0rZwgLUmmsWYZHjnOX0HZlNuf6M3iURvgvgE2c988FaAOUiBbzecuZguRxwFei29eh9Te+uS7HvfN/K9bfobb3/UwDXAWwUkY2UyTSML9Kp3FTbmmsaB8vlgO9ofiU3NwjgrP1Q9vq6004Kk0xvOY8FhyPLK2BT408A5hQJ+4Ikem++NtMOGRIoDJfdhIqKDGXmazNMOtRin4Yb4shz3mvMXnwHSTQeJBEFSXjU5n502awMMYRFzPE8F9tSEvH7n7Td09olNTxVuXy8b2pgpJ1eV0rOtZShLDGEZYSd58KSAqr/TBwXAUxormLWlr7sOznoKXv5m88OdbzEcI5ruJYylFVlbRc1OauXN5lZaTkGUE3DuF2On60d8xdv/YnytvVtR2r+NmtKm57A74Nf5MvxCIDXH1SOTdHxabesCRe6uZAEScS8cBjAhw91IeniSvadvPmGxrau2pWsw6X0MwD78V9dSlfhWs7bz4VHupY/4Mdkl6raI/+Y/P9/zbCc4PH8nP5b7W9GVxaI24UBZQAAAABJRU5ErkJggg==" width="14" height="14" alt="" style="display:block"></span><span class="lab">UPTIME</span></div><div class="val" id="uptime">—</div></div>
    <div class="card stat" style="margin-top:0"><div class="row"><span class="ic"><img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAAEcElEQVR4nM2XXYhVVRTHf/fMDCU1jYUNqbXTzOAMJQVFENgHhcw8GPYgoeB0XgyUeij7IILAHtIKJqhI6Ok4A0H4kL7oKBZZGilCEcMcGCunY6bE2GR+5Djee2Nd/3vcc+fOV1m2Yd+zz95r/dfa6+usC1d4FKbL4LLEeKIavGWglMepPS//cFlS57IkmgJdZLSXzQLu4o0LeZyW9D4PuB9YCNwgst+AQ8D+PE77vSJmlcksUphEeF0ep0WtlwGrgCbgR80Bkd4IzAduA04CXXmcbq3GmJYCs3c8UX+s7ZMLLksM+H1gGNh07uDx3b+u6q4J2NzVWnf1vTc9BqwBGoBn8jg97LGmrICT1i5LlgDvAm/kcdoZugS4G3hdLK8B34Ymd1nSDrwKPJvH6a7xLFGoITwyf7sssZt8ACzL47TXB9apzt5yY3vLVcB3wO1i+x5YdKqzd6ixvaWCqQu0AOaKtXmc7vbYobyoWrjdQoG2CVhqwm/paW+Q9qXBDQcMYCZwM1DUtPVMnVkqFsXTCzxuWMIsT5hJzV2tlVu6LOl2WbLC1nO/fLKh2j16bnVZUtYcCbiQ1pTQ/gqXJTtCGTX9zsXnUpcl27Wur6KpvLssedFlyaDLkqKmrV+YhGe7YVcrGvnFhWNn/PJpoEPBNpLDCiLLigeBt+QGP2z9tsuSxaIJb1kWVoewQ1lUAsYILHpdljjAov3RsKz62ADuUVDNEa+/QEnnv1jQAt9UFS9P+ynQnsdp7mVGVZZ4AOhTwI3ylZR5x1wrgcazTjPSnp111Kh+PgUPScaIzCi0BHCHiMYMWeGMBBm9AW7TLGrPzs5OEOl9kjEiM6oiuD4or+EtfP7uE4/NI8AJzSPB/j6jLQ78OSoO9ByQjEvATDIsihVYLwPrdVsDtLzeA3yhdVln64326OKPh6szotaIqt4HgVm2KJ0eLqhymXAruxsVF37aWATcpXV4ttF4xBsZlmhmScYYBcqBj+wzS3Rtg6+KdwI75d+Kj4E/ZE6/d0J7Z4O9neItCwv5vy+UGenF1+evjMjyeLj/pE/DtVbAgCHRbwYWSCnv927tbdb7kHjWGIZhqTYslIwRmZH9GNGcz5ZbquT2vQEebpjXZBXOTPe1fFsnpu7S6fN225WBJVdqr1s0deLZbxiGBTxi2KoBJmuUBaiffY1ffmi5bQQimhGA2jf9up/v++g80BMo0KO9JtF4ZWcEOOuEPf7nuLmrtc6aDZclu4D31HKlakY8rUX2S7pRm/bsQ/M58KYU8D62j9FTCjzrC5Z4GTUVcJdK7q0CnQs0Mv7wQBM1oebSo1L2p7BEj3KBDTs4d/B4pMZytczfr2pnwbMX+D1gCVMSne0V7TbxGsZqwxR2aTot2UOq/xvyON2is+eB5YGvvSXMNVvyOO0QndG8AjyXx+meKbdkNZRYEDaleZxWGovxhsuStqqm9IeJOuPC32jL7dt/WH3gQFDhrD+cLzf887b8v/pj8v//a8ZYAVfmz+m/Nf4ClMFX8HXzt6AAAAAASUVORK5CYII=" width="14" height="14" alt="" style="display:block"></span><span class="lab">PLAYERS</span><span class="det" id="need"></span></div><div class="val" id="players">—</div></div>
  </div>

  <div class="card empty" style="margin-top:12px">
    <span class="ic"><img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAADp0lEQVR4nO2XXYhVVRTHf/veq0MoRlhJ6Bw0ijjVQxJoSBjo0AdCEkQPic2p6FOICKIyKBJ0MPBBQ5CJ6OSLmljRS4FBEUFgKVPUnCAK2dAHRVTqkOnce2LN/Lfuud17u7cZ8cUFh73Z++z18V/rv/Y5cEHOs7huXkqKzP228ZP/bWT+lps5+fnP/LL+/bLnw0mRVZghcc5xyXPLKj0jEFBgeuJ8mjf+tUiHyO1AUmRPAw8ABl+1C0ONSG+peVgbAx7xaX446K+10xJ5+xiwhJmTu4DDgKWi0U1+TyiCcY3tnrrGARl4HXhY528Cjmr/ZKy81oUDtchIJwlw3w1cBlwHzFHa7tXcdMyKD1W6KLpTcmK2xnbPLI2P2nFgGXAPcBHwhJyy/WPdIuBEwYeAOxVdRVAHPrcqynGtl1HhhjUz/preMz2tZZKr02Vdd+KaFwI9NF8N3AFcCfyl4nrHp/n3SZE9A9yqIqtFqNSj1DaaEDgObPRpftRS7NO8nJKCRZ+tmzDePzq4xDn3KmAOxGLF9GJSZC8BO4G1wKoeg/4G2BQcq8SRj731rY0LnXMfyXhd3ofnNDAX2GaF5dN8hbUMrZ/SOxuAUeBdYLOaz/3AD9qfgnolTMZ/GnO/Dx0yyF5RFf8tL0OVV1Xp4czmpMiuN0ibUtCTVEL0P67aX0+K7BrBao70RUpDK7UI1gGfau8FYL/2+uSIpeZaMed58d+a0sJWjtYmtJ84PdEWgRUR1ca1H4qqrnx/B2yV0ZVCZjtwddSw2hWh0XB3TMPaBAxzzzSnBRF3bwFuE8SmYKCsl95V3VfGVL1/MXCpT/Mne4XeGHDGgUj+jOYP+jQfTIpsOfCyRe6qbkTGAzrW148lRWbdrz9CoFMjGvZp/kczDRsaD0W5vi8pssKn+UBSZFepB8wXdOGK/UJ9YEdzj+8gdbHoLA395L1v8yMqsJpoNZQU2RDwMXC5DlejutiqVNXEGnN8l6hpwbypBmY18qv257W9jPxkXh7Xodni97PAFTqMRtvb59P8PUUTCs+eAzL2NfCBnN2rflCJ9Ex1wAsFn+YjZVmu0f0dwxp6gY1vWFdMimwYuKGpRxwEblTzGVbjMlQXa9/oOkUpLZz4sH9k/VLXVx0EbleBWcF9CezxaX4wKbKnxJLRJj3/9Un2dvQeLa+8+EJqs28Rz/Fpbgxw5+qj1AnahpAJ3wOGVPu7vIOYjuO7R0PL7+zATP6sTOvH5IJwjuUfp7Vl61zT3cQAAAAASUVORK5CYII=" width="14" height="14" alt="" style="display:block"></span>
    <span style="color:var(--sub);font-size:14px">Empty server</span>
    <span class="val" id="empty">—</span>
  </div>

  <div class="btns">
    <button class="primary" onclick="act('/api/vote')"><img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAAC1klEQVR4nNWXPWgVQRDHf3eJxsxbCViohdpYqKWFCgZio4VgJ1qIhYK1hUQsRMTCQgTBxkpQUCwUS7HQRkELU1hqkDTBQi0E47pE8z5kcDZuLvdy9/IIxoFj39vbmfnPzM7HwT+mrJfD4kTPD1QcawUfOvwvlNW1XK0SJ9uAM+aFIq9a3QJuBx+mI0+V7MEKxTmQ27lZ4AhwqULmJ+AWMCROmkA7+NDuGYD8sUAZ9VFBmIVNe4q8cU/PEHyYLcjq1AYgf12+HTgBjACXgbmEp4xX9+bESQO4AnwDHgQfprqByEqUq8uVNgJvgc32X9dDwJ0KD5wGnlkosHU38MU8syAceYkV0fXjprSTnG2YknW2pk/cayRyOyZj3GQuMjgrsT4yTQIOmAKuBh/uipMtwAE7U5YFuvci+PBRnJwCLgIaRg/sMG9EA0sBDAQfWuLkGnDeLtQb4BiwHvgJ/GBpUg8MAd+BR8BeS9vrwYcLUcciAOIkV2TiRJG+Z2VoZ/BhMurSjfQixVjPWL63DGCZu+tS5O2YF2YKupgHkKTIMPChD6VLgRku6GIeQBKbe8B+VoZeA6PpPciTl9HiJyukPJWdlV3CzH4OWAaMGcB+Q6Hu1gv3UjMhKdWro2VnXQrRKHDDkK+xGtCrJzpWC7R/qNxzwKtiIRosArJaoM1nT7L/3AT1Qgr8YPJ/xBpcXqcdN5M68Dj4cJxlkDh5CBw1b8SWTh0AWTL7NTVtgKeATkTtLk2M5N00cNiUxrNZzxNREhbtD7sAbUZ1qGE8lfcmryEsEydxJFNaKn3iu1njqQQwWANAM/igYdhXYyRPR3PlaS4XQGbxVBoTJ2etp3cdLguUixNnxay9nDvwy8Kj61bgZk3F3WSttXUxUhaS1gBFOgG8M8Z+aa3JmjDZ7aqhNLOCsQk4CWzocx74CtwPPnyu+7FCnfTplbrJzCoY6t76Klq9H6y/AQV5E5SdyzcGAAAAAElFTkSuQmCC" width="16" height="16" alt="" style="display:block">Vote to restart</button>
    <div class="row2">
      <button class="ghost" onclick="act('/api/cancel',true)">Cancel</button>
      <button class="danger" onclick="act('/api/force',true)">Force restart</button>
    </div>
    <input id="token" type="password" placeholder="Admin token (for Cancel / Force)">
  </div>
  <div class="err" id="err"></div>
  <div class="note">Cancel/Force need the server token (QUIETRESTART_ADMIN_TOKEN). Refreshes every second.</div>
</div></div>
<script>
  const $=id=>document.getElementById(id);
  function fmt(s){s=Math.max(0,s|0);const h=(s/3600)|0,m=((s%3600)/60)|0,x=s%60;const p=n=>String(n).padStart(2,'0');return h?p(h)+':'+p(m)+':'+p(x):p(m)+':'+p(x);}
  function fmtD(s){s=Math.max(0,s|0);const m=(s/60)|0,x=s%60;return m?m+':'+String(x).padStart(2,'0'):x+'s';}
  async function refresh(){
    try{
      const r=await fetch('/api/status',{cache:'no-store'}); if(!r.ok) throw 0;
      const s=await r.json();
      $('uptime').textContent=fmt(s.uptimeSeconds);
      $('players').textContent=s.onlinePlayers;
      $('need').textContent='need '+s.requiredVotes;
      const cd=s.restartCountdown>=0;
      const urgent=cd&&s.restartCountdown<=10;
      $('empty').textContent=s.emptySeconds>0?fmt(Math.max(0,s.emptyLimitSeconds-s.emptySeconds))+' left':'Timer idle';
      const prog=cd?Math.max(0,Math.min(1,1-s.restartCountdown/60)):(s.requiredVotes?Math.min(1,s.votes/s.requiredVotes):0);
      const pct=Math.round(prog*100);
      $('pct').textContent=pct+'%';
      $('ring').style.background='conic-gradient('+(urgent?'#f87171':'#1ed760')+' '+(prog*360)+'deg,#26282e 0deg)';
      $('votek').textContent=cd?'SCHEDULED RESTART':'RESTART VOTE';
      $('votes').textContent=s.votes+' / '+s.requiredVotes+' votes';
      $('reason').textContent=s.reason||'';
      const c=$('count');
      if(cd){c.style.display='block';c.textContent=fmtD(s.restartCountdown);c.className='count'+(urgent?' urgent':'');}
      else c.style.display='none';
      const w=$('windowChip');
      if(cd){w.textContent=fmtD(s.restartCountdown)+' UNTIL RESTART';w.className='chip urgent';}
      else if(s.voteSecondsRemaining>0){w.textContent=fmtD(s.voteSecondsRemaining)+' VOTE WINDOW OPEN';w.className='chip';}
      else{w.textContent='60s VOTE WINDOW';w.className='chip';}
      const who=(s.voters&&s.voters.length)?s.voters:(s.online||[]);
      $('voters').innerHTML=who.map(n=>'<span class="vchip">'+n.replace(/[<>&]/g,'')+'</span>').join('');
    }catch(e){ $('err').textContent='Cannot reach the server — is it running?'; }
  }
  async function act(path,admin){
    $('err').textContent='';
    const opts={method:'POST',headers:{}};
    if(admin) opts.headers['X-Admin-Token']=$('token').value;
    try{
      const r=await fetch(path,opts); const j=await r.json().catch(()=>({}));
      if(!r.ok) $('err').textContent=j.error||('HTTP '+r.status);
      refresh();
    }catch(e){ $('err').textContent='Request failed'; }
  }
  refresh(); setInterval(refresh,1000);
</script></body></html>
            """;
}
