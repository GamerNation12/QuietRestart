package com.quietrestart;

import com.sun.jna.Function;
import com.sun.jna.Native;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;

/**
 * Linux only: once this server has stopped, its process turns into the next server with execv. It
 * keeps the same process ID and console, so a hosting panel never sees it close, and in a container
 * it never ends. Nothing of the old server stays in memory.
 *
 * Create it before the JVM starts to shut down, so everything it needs is loaded by then.
 */
final class InPlaceRestart implements Runnable {
    private static final int F_SETFD = 2;
    private static final int FD_CLOEXEC = 1;

    private final PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true);
    private final String[] command;
    private final Runnable closeLogs;
    private final ProcessBuilder fallback;
    private final Function execv = Function.getFunction("c", "execv", Function.THROW_LAST_ERROR);
    private final Function fcntl = Function.getFunction("c", "fcntl");
    private final Function chdir = Function.getFunction("c", "chdir");
    private final String dir;

    /** Throws a LinkageError where native calls don't work, such as some minimal Linux images. */
    InPlaceRestart(File dir, Runnable closeLogs, ProcessBuilder fallback, String... command) {
        this.dir = dir.getPath();
        this.closeLogs = closeLogs;
        this.fallback = fallback;
        this.command = command;
        fcntl.invokeInt(new Object[]{0, 1, 0}); // F_GETFD, only to find out now if calls work
    }

    static boolean isSupported() {
        return System.getProperty("os.name", "").equalsIgnoreCase("Linux");
    }

    void atExit() {
        Runtime.getRuntime().addShutdownHook(new Thread(this, "QuietRestart in-place restart"));
    }

    @Override
    public void run() {
        try {
            Thread.sleep(3000); // lets this server's own cleanup finish
        } catch (InterruptedException e) {
            return;
        }
        try {
            closeLogs.run();
        } catch (RuntimeException | LinkageError e) {
            out.println("[QuietRestart] Could not close the old log: " + e);
        }
        try {
            // Otherwise the next server would inherit every open file and port of this one.
            String[] open = new File("/proc/self/fd").list();
            if (open != null) {
                for (String fd : open) {
                    int n = Integer.parseInt(fd);
                    if (n > 2) fcntl.invokeInt(new Object[]{n, F_SETFD, FD_CLOEXEC});
                }
            }
            out.println("[QuietRestart] Starting the server again...");
            chdir.invokeInt(new Object[]{dir});
            execv.invokeInt(new Object[]{command[0], command}); // only comes back if it failed
            out.println("[QuietRestart] Could not restart in place (error " + Native.getLastError() + ").");
        } catch (RuntimeException | LinkageError e) {
            out.println("[QuietRestart] Could not restart in place: " + e);
        }
        try {
            fallback.start();
        } catch (IOException e) {
            out.println("[QuietRestart] Could not start the server again: " + e);
        }
    }
}
