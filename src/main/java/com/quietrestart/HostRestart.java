package com.quietrestart;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Optional on Linux: closes the server for good and leaves starting it to the host, the way a panel
 * brings back a crashed server. Unlike {@link InPlaceRestart} this resets the uptime a panel shows.
 *
 * Nothing in here can bring the server back when the host doesn't. If it was off for a while, someone
 * had to start it by hand, so the option turns itself off again.
 */
final class HostRestart {
    private static final long HOST_GAVE_UP_MS = 90_000L;
    /** Pterodactyl leaves a server off when it goes down twice within 60 seconds. */
    private static final long MIN_RUNNING_MS = 75_000L;

    private static boolean turnedOff = false;

    private HostRestart() {}

    static boolean isAvailable() {
        return FMLEnvironment.dist.isDedicatedServer() && InPlaceRestart.isSupported();
    }

    /** True once this turned the option off because the host did not start the server. */
    static boolean wasTurnedOff() {
        return turnedOff;
    }

    /** Call right before stopping the server. False when it has to be restarted some other way. */
    static boolean start(MinecraftServer server) {
        if (!isAvailable() || !ConfigEdits.get(QuietRestartConfig.HOST_RESTART)) return false;
        if (ManagementFactory.getRuntimeMXBean().getUptime() < MIN_RUNNING_MS) return false;
        try {
            Files.writeString(record(), Long.toString(System.currentTimeMillis()));
        } catch (IOException e) {
            return false; // without it nobody would notice a host that doesn't restart
        }
        ServerRelaunch.closeForHost(server.getRunningThread());
        return true;
    }

    static void onServerStarted() {
        if (!isAvailable() || !Files.exists(record())) return;
        try {
            long closedAt = Long.parseLong(Files.readString(record()).strip());
            Files.delete(record());
            if (ManagementFactory.getRuntimeMXBean().getStartTime() - closedAt < HOST_GAVE_UP_MS) return;
        } catch (IOException | NumberFormatException e) {
            return;
        }
        ConfigEdits.set(QuietRestartConfig.HOST_RESTART, false);
        QuietRestartConfig.SPEC.save();
        turnedOff = true;
        System.out.println("[QuietRestart] The host did not start the server after the last restart, "
                + "so \"" + ServerSetting.HOST_RESTART.label + "\" is off again.");
    }

    private static Path record() {
        return FMLPaths.CONFIGDIR.get().resolve("quietrestart-host-restart.txt");
    }
}
