package com.quietrestart;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Keeps server panels such as MCSS working through a restart. A panel only watches the process it
 * started, so that process stays open after its own server has stopped, runs the next server as a
 * child and passes the console through. Later restarts reuse it, so there is never more than one.
 *
 * Most of this runs while the JVM shuts down, so it sticks to plain Java and avoids lambdas.
 */
final class ConsoleRelay {
    /** Set on servers that run inside another one's relay. */
    static final String CHILD_FLAG = "quietrestart.child";
    private static final int MAX_FAILED_STARTS = 12;

    private static final PrintStream OUT = new PrintStream(new FileOutputStream(FileDescriptor.out), true);
    private static final Object LOCK = new Object();
    private static boolean installed = false;
    private static boolean relaying = false;
    private static boolean stopAsked = false;
    private static OutputStream child = null;
    private static final StringBuilder typed = new StringBuilder();

    private ConsoleRelay() {}

    static boolean isInstalled() {
        return installed;
    }

    static boolean isChild() {
        return Boolean.getBoolean(CHILD_FLAG);
    }

    /** Call before the server opens its console. {@code onPanelGone} runs if a child loses its relay. */
    static void install(Runnable onPanelGone) {
        InputStream real = System.in;
        Feed feed = new Feed();
        System.setIn(feed);
        Thread t = new Thread(new Pump(real, feed, onPanelGone), "QuietRestart console");
        t.setDaemon(true);
        t.start();
        installed = true;
    }

    /** From the moment this process exits, it runs the next servers instead. */
    static void takeOverAtExit(ProcessBuilder next, Path again, Runnable closeLogs) {
        next.redirectInput(ProcessBuilder.Redirect.PIPE)
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT);
        synchronized (LOCK) {
            relaying = true;
        }
        Runnable freeMemory;
        try {
            freeMemory = new MemoryTrim();
        } catch (LinkageError e) {
            freeMemory = System::gc; // no JNA here
        }
        Runtime.getRuntime().addShutdownHook(new Thread(new Runner(next, again, closeLogs, freeMemory), "QuietRestart relay"));
    }

    private record Pump(InputStream real, Feed feed, Runnable onPanelGone) implements Runnable {
        @Override
        public void run() {
            byte[] buffer = new byte[4096];
            try {
                int n;
                while ((n = real.read(buffer)) >= 0) {
                    byte[] data = new byte[n];
                    System.arraycopy(buffer, 0, data, 0, n);
                    pass(data);
                }
            } catch (IOException e) {
                // same as the end of the input
            }
            feed.data.add(new byte[0]);
            if (isChild()) onPanelGone.run();
        }

        private void pass(byte[] data) {
            synchronized (LOCK) {
                if (!relaying) {
                    feed.data.add(data);
                } else if (child != null) {
                    try {
                        child.write(data);
                        child.flush();
                    } catch (IOException e) {
                        // that server has just closed
                    }
                } else {
                    // Between two servers, nobody else is there to hear "stop".
                    typed.append(new String(data, StandardCharsets.UTF_8));
                    int end;
                    while ((end = typed.indexOf("\n")) >= 0) {
                        String line = typed.substring(0, end).strip();
                        typed.delete(0, end + 1);
                        if (line.equalsIgnoreCase("stop") || line.equalsIgnoreCase("/stop")) stopAsked = true;
                    }
                }
            }
        }
    }

    private record Runner(ProcessBuilder next, Path again, Runnable closeLogs, Runnable freeMemory) implements Runnable {
        @Override
        public void run() {
            int failed = 0;
            try {
                Thread.sleep(3000); // lets this server's own cleanup finish
                try {
                    closeLogs.run(); // the next server wants latest.log for itself
                } catch (RuntimeException | LinkageError e) {
                    OUT.println("[QuietRestart] Could not close the old log: " + e);
                }
                while (failed < MAX_FAILED_STARTS) {
                    Process p;
                    synchronized (LOCK) {
                        if (stopAsked) return;
                        Files.deleteIfExists(again);
                        OUT.println("[QuietRestart] Starting the server again...");
                        p = next.start();
                        child = p.getOutputStream();
                    }
                    freeMemory.run();
                    int exit = p.waitFor();
                    synchronized (LOCK) {
                        child = null;
                    }
                    if (Files.deleteIfExists(again)) {
                        failed = 0;
                        Thread.sleep(1000);
                    } else if (exit == 0) {
                        return;
                    } else {
                        failed++;
                        OUT.println("[QuietRestart] The server closed with an error (" + exit + "). Trying again...");
                        Thread.sleep(5000);
                    }
                }
                OUT.println("[QuietRestart] The server keeps failing to start, so it stays off.");
            } catch (IOException | InterruptedException e) {
                OUT.println("[QuietRestart] Could not start the server again: " + e);
            }
        }
    }

    /** What the server in this process reads as its console. */
    private static final class Feed extends InputStream {
        final LinkedBlockingQueue<byte[]> data = new LinkedBlockingQueue<>();
        private byte[] current = new byte[0];
        private int at = 0;
        private boolean ended = false;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public synchronized int read(byte[] to, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (at == current.length) {
                if (ended) return -1;
                try {
                    current = data.take();
                } catch (InterruptedException e) {
                    throw new java.io.InterruptedIOException();
                }
                at = 0;
                if (current.length == 0) {
                    ended = true;
                    return -1;
                }
            }
            int n = Math.min(len, current.length - at);
            System.arraycopy(current, at, to, off, n);
            at += n;
            return n;
        }

        @Override
        public synchronized int available() {
            return current.length - at;
        }
    }
}
