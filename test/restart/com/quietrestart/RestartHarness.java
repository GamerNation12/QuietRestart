package com.quietrestart;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Stands in for a server: reads its console and restarts through the mod's own code. See run.sh. */
public final class RestartHarness {
    public static void main(String[] args) throws Exception {
        int run = 1;
        while (Files.exists(Path.of("run" + run))) run++;
        Files.writeString(Path.of("run" + run), "");
        byte[][] world = new byte[250][];
        for (int i = 0; i < world.length; i++) {
            world[i] = new byte[1 << 20];
            Arrays.fill(world[i], (byte) 1);
        }
        ServerSocket port = new ServerSocket(25565); // left open, so the next run needs it released
        Thread leftover = new Thread(() -> {
            try {
                Thread.sleep(Long.MAX_VALUE);
            } catch (InterruptedException e) {
                // done
            }
        });
        leftover.start(); // some mods never end their threads
        System.out.println("Done run" + run + " pid=" + ProcessHandle.current().pid() + " port=" + port.getLocalPort()
                + " args=" + Arrays.toString(args) + " tricky=[" + System.getProperty("tricky") + "] flags="
                + ServerRelaunch.ownArguments(false).size());
        if (args[0].equals("host")) { // started by run.sh with a Docker restart policy
            if (run == 1) {
                ServerRelaunch.closeForHost(Thread.currentThread());
                return;
            }
            Thread.sleep(Long.MAX_VALUE);
        }
        BufferedReader console = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = console.readLine()) != null) {
            System.out.println("run" + run + " got " + line);
            if (line.equals("restart")) {
                ServerRelaunch.start(Path.of("."), Thread.currentThread(), () -> System.out.println("logs closed"));
                return;
            }
            if (line.equals("stop")) System.exit(0);
        }
    }
}
