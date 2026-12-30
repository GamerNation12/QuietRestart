package com.quietrestart.client;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs as its own small program: waits for the game to exit, then runs the launcher's command.
 * It is started by the previous version of the mod, so its name and arguments must stay the same.
 */
public final class RelaunchHelper {
    private RelaunchHelper() {}

    public static void main(String[] args) throws Exception {
        var game = ProcessHandle.of(Long.parseLong(args[0]));
        if (game.isPresent()) game.get().onExit().get(60, TimeUnit.SECONDS);
        Thread.sleep(2_000); // the launcher needs a moment to notice
        List<String> command = Arrays.asList(args).subList(1, args.length);
        new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }
}
