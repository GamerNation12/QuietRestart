package com.quietrestart;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Takes the web page's port once it has a certificate. Encrypted visits go on to the page's own server, which
 * then only listens on this machine. Old http:// links use the same port, and are sent to the https:// address.
 */
final class HttpsFront {
    private static final int MAX_OPEN = 256, MAX_PER_VISITOR = 64, MAX_HEAD = 8192;
    private static final int HELLO_MS = 10_000, IDLE_MS = 60_000;

    private final ServerSocket socket;
    private final int inside;
    private final String name;
    private final Supplier<SSLContext> context;
    private final ExecutorService threads = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "quietrestart-https");
        t.setDaemon(true);
        return t;
    });
    private final Map<Socket, InetAddress> open = new ConcurrentHashMap<>();
    /** Who is behind a connection to the page's own server, by that connection's port. */
    private final Map<Integer, InetAddress> visitors = new ConcurrentHashMap<>();
    private final Map<InetAddress, AtomicInteger> counts = new ConcurrentHashMap<>();

    HttpsFront(int port, int inside, String name, Supplier<SSLContext> context) throws IOException {
        this.socket = new ServerSocket();
        try {
            socket.bind(new InetSocketAddress(port));
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        this.inside = inside;
        this.name = name;
        this.context = context;
        threads.execute(this::accept);
    }

    int port() {
        return socket.getLocalPort();
    }

    String name() {
        return name;
    }

    /** Null for anything that didn't come through here. */
    InetAddress visitor(int insidePort) {
        return visitors.get(insidePort);
    }

    void stop() {
        close(socket);
        open.keySet().forEach(HttpsFront::close);
        threads.shutdownNow();
    }

    private void accept() {
        while (!socket.isClosed()) {
            Socket s;
            try {
                s = socket.accept();
            } catch (IOException e) {
                if (socket.isClosed()) return;
                try {
                    Thread.sleep(100); // out of files, perhaps
                } catch (InterruptedException stopped) {
                    return;
                }
                continue;
            }
            InetAddress from = s.getInetAddress();
            int now = counts.computeIfAbsent(from, k -> new AtomicInteger()).incrementAndGet();
            if (open.size() >= MAX_OPEN || now > MAX_PER_VISITOR) {
                left(from);
                close(s);
                continue;
            }
            open.put(s, from);
            try {
                threads.execute(() -> {
                    try {
                        serve(s, from);
                    } catch (IOException | RuntimeException e) {
                        // they left, or it wasn't a browser
                    } finally {
                        close(s);
                        open.remove(s);
                        left(from);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                close(s); // just stopped
            }
        }
    }

    private void left(InetAddress from) {
        counts.computeIfPresent(from, (k, n) -> n.decrementAndGet() <= 0 ? null : n);
    }

    private void serve(Socket s, InetAddress from) throws IOException {
        s.setSoTimeout(HELLO_MS);
        s.setTcpNoDelay(true);
        int first = s.getInputStream().read();
        if (first < 0) return;
        if (first != 0x16) { // what every TLS connection starts with
            redirect(s, first);
            return;
        }
        SSLSocket tls = (SSLSocket) context.get().getSocketFactory()
                .createSocket(s, new ByteArrayInputStream(new byte[]{(byte) first}), true);
        tls.setUseClientMode(false);
        tls.startHandshake();
        s.setSoTimeout(IDLE_MS);
        try (tls; Socket page = new Socket()) {
            page.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            int key = page.getLocalPort();
            visitors.put(key, from);
            try {
                page.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), inside), 5000);
                page.setTcpNoDelay(true);
                threads.execute(() -> {
                    try {
                        page.getInputStream().transferTo(tls.getOutputStream());
                    } catch (IOException e) {
                        // closed below
                    } finally {
                        close(tls);
                    }
                });
                tls.getInputStream().transferTo(page.getOutputStream());
            } finally {
                visitors.remove(key, from);
            }
        }
    }

    private void redirect(Socket s, int first) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        head.write(first);
        InputStream in = s.getInputStream();
        long end = System.nanoTime() + HELLO_MS * 1_000_000L;
        for (int b, last = 0; head.size() < MAX_HEAD && System.nanoTime() < end && (b = in.read()) >= 0; ) {
            head.write(b);
            if (b == '\n') {
                if (last == '\n') break;
                last = '\n';
            } else if (b != '\r') last = b;
        }
        String[] lines = head.toString(StandardCharsets.ISO_8859_1).split("\r?\n");
        if (!lines[0].matches("[A-Z]{3,10} /\\S* HTTP/1\\.[01]")) return;
        String path = lines[0].split(" ")[1];
        String port = ":" + port(); // the host may give it another number outside
        for (String line : lines) {
            if (line.matches("(?i)host:\\s*[A-Za-z0-9.\\-]+(:\\d{1,5})?\\s*")) {
                port = line.strip().replaceFirst("(?i)^host:\\s*[^:]+", "");
            }
        }
        if (!path.matches("/[A-Za-z0-9/._~?=&%\\-]*")) path = "/";
        OutputStream out = s.getOutputStream();
        out.write(("HTTP/1.1 307 Temporary Redirect\r\nLocation: https://" + name + port + path
                + "\r\nContent-Length: 0\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
        s.shutdownOutput();
    }

    private static void close(java.io.Closeable c) {
        try {
            c.close();
        } catch (IOException e) {
            // it's gone either way
        }
    }
}
