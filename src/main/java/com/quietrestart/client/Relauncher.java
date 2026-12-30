package com.quietrestart.client;

import com.mojang.logging.LogUtils;
import com.quietrestart.Updater;
import cpw.mods.modlauncher.ArgumentHandler;
import cpw.mods.modlauncher.Launcher;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import sun.misc.Unsafe;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Opens Minecraft again after it closes, whichever launcher started it.
 *
 * Prism and MultiMC are asked to launch the instance. Otherwise the game is started with the Java,
 * flags and arguments it is running with now. Those include the player's login token, so the
 * command must never be logged or written to disk.
 *
 * Modrinth's sandbox can't be reopened from inside: it signs in through a service that ends with the
 * game, and it keeps mods from starting other programs. There the player has to press Play.
 */
final class Relauncher {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String FORGE_MAIN = "cpw.mods.bootstraplauncher.BootstrapLauncher";

    private static ProcessBuilder command;
    private static boolean prepared = false;

    private Relauncher() {}

    static boolean isModrinth() {
        return "theseus".equals(System.getProperty("minecraft.launcher.brand"));
    }

    /** Whether the player is signed in through something on this PC that only serves this one game. */
    private static boolean signInEndsWithGame() {
        if (System.getProperty("modrinth.sandboxagent.port") != null) return true;
        for (String service : new String[]{"auth", "account", "session", "services"}) {
            String host = System.getProperty("minecraft.api." + service + ".host", "");
            if (host.matches("https?://(127\\.|localhost|\\[::1]).*")) return true;
        }
        return false;
    }

    /** False when this launcher's way of starting the game isn't known. Then it can only be closed. */
    static boolean canReopen() {
        if (!prepared) {
            prepared = true;
            try {
                command = prepare();
            } catch (Throwable t) {
                LOGGER.warn("QuietRestart can't reopen Minecraft here: {}", t.getClass().getSimpleName());
            }
        }
        return command != null;
    }

    /** Closes the game, removes the old jar and, where possible, opens the game again. */
    static void restart() {
        if (canReopen()) {
            Updater.afterCleanup(() -> {
                try {
                    command.start();
                } catch (Exception e) {
                    LOGGER.warn("QuietRestart could not reopen Minecraft: {}", e.getClass().getSimpleName());
                }
            });
        }
        Minecraft.getInstance().stop();
    }

    private static ProcessBuilder prepare() throws Exception {
        if (signInEndsWithGame()) return null;
        String java = ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());

        String instance = System.getenv("INST_ID");
        String launcher = ProcessHandle.current().parent().flatMap(p -> p.info().command()).orElse("");
        String launcherName = Path.of(launcher).getFileName() == null ? ""
                : Path.of(launcher).getFileName().toString().toLowerCase(Locale.ROOT);
        if (instance != null && (launcherName.contains("prism") || launcherName.contains("multimc"))) {
            // They refuse while the instance still runs, so a helper from the new jar waits for that.
            Path jar = FMLPaths.MODSDIR.get().toAbsolutePath()
                    .resolve("quietrestart-" + Updater.readyVersion() + ".jar");
            return quiet(new ProcessBuilder(java, "-cp", jar.toString(), RelaunchHelper.class.getName(),
                    Long.toString(ProcessHandle.current().pid()), launcher, "--launch", instance));
        }

        List<String> flags = ManagementFactory.getRuntimeMXBean().getInputArguments();
        // Launchers that wrap Forge set this up in code instead, which can't be repeated from here.
        if (flags.stream().noneMatch(f -> f.startsWith("--module-path"))) return null;

        List<String> line = new ArrayList<>();
        line.add(java);
        if (Util.getPlatform() == Util.OS.OSX) line.add("-XstartOnFirstThread");
        for (String flag : flags) {
            if (!flag.startsWith("-Djava.class.path=") && !flag.startsWith("-agentlib:jdwp")) line.add(flag);
        }
        line.add(FORGE_MAIN);
        line.addAll(List.of(gameArguments()));

        ProcessBuilder builder = new ProcessBuilder(line).directory(new File("").getAbsoluteFile());
        builder.environment().put("CLASSPATH", System.getProperty("java.class.path")); // keeps the command short
        return quiet(builder);
    }

    /** The launcher's console is gone by then, and a full pipe would freeze the new game. */
    private static ProcessBuilder quiet(ProcessBuilder builder) {
        return builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
    }

    /** ModLauncher keeps the exact arguments but has no getter, and its module isn't open to mods. */
    private static String[] gameArguments() throws ReflectiveOperationException {
        Field access = Unsafe.class.getDeclaredField("theUnsafe");
        access.setAccessible(true);
        Unsafe unsafe = (Unsafe) access.get(null);
        Object handler = unsafe.getObject(Launcher.INSTANCE,
                unsafe.objectFieldOffset(Launcher.class.getDeclaredField("argumentHandler")));
        return (String[]) unsafe.getObject(handler,
                unsafe.objectFieldOffset(ArgumentHandler.class.getDeclaredField("args")));
    }
}
