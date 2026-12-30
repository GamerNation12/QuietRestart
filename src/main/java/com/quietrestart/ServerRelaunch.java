package com.quietrestart;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Writes and starts a script that runs this server again once this process has gone. */
final class ServerRelaunch {
    private static final String NAME = "quietrestart-relaunch";

    private ServerRelaunch() {}

    static Path start(Path gameDir) throws IOException {
        Path dir = gameDir.toAbsolutePath().normalize();
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        // Java reads its arguments from a file: Forge's are too long for a line in a batch file.
        Files.writeString(dir.resolve(NAME + ".args"), argumentFile(ownArguments()), nativeCharset());

        String java = ProcessHandle.current().info().command().orElse(
                Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString());
        Path script = dir.resolve(NAME + (windows ? ".bat" : ".sh"));
        Files.writeString(script, windows ? batch(java) : shell(java), nativeCharset());

        ProcessBuilder builder = windows ? new ProcessBuilder("cmd.exe", "/c", ".\\" + script.getFileName())
                : new ProcessBuilder("/bin/sh", script.getFileName().toString());
        builder.directory(dir.toFile()) // the scripts never need to spell out the folder
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        return script;
    }

    /**
     * Everything after "java" on this process's command line. ProcessHandle has no arguments on
     * Windows and sun.java.command leaves out the JVM flags, so it is put together from its parts.
     */
    static List<String> ownArguments() {
        List<String> out = new ArrayList<>();
        for (String flag : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (!flag.startsWith("-Djava.class.path=") && !flag.startsWith("-agentlib:jdwp")) out.add(flag);
        }
        String main = System.getProperty("sun.java.command", "").strip();
        if (main.isEmpty()) throw new IllegalStateException("this Java doesn't say how it was started");
        String classPath = System.getProperty("java.class.path", "");
        if (!classPath.isEmpty() && (main.equals(classPath) || main.startsWith(classPath + " "))) {
            out.add("-jar");
            out.add(classPath); // may contain spaces
            main = main.substring(classPath.length()).strip();
        } else if (!classPath.isEmpty()) {
            out.add("-cp");
            out.add(classPath);
        }
        if (!main.isEmpty()) out.addAll(List.of(main.split("\\s+")));
        return out;
    }

    private static String argumentFile(List<String> arguments) {
        StringBuilder file = new StringBuilder();
        for (String a : arguments) {
            file.append('"').append(a.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"\n");
        }
        return file.toString();
    }

    /** The java command and cmd.exe read files in the system's own encoding, not UTF-8. */
    private static java.nio.charset.Charset nativeCharset() {
        try {
            return java.nio.charset.Charset.forName(System.getProperty("sun.jnu.encoding", "UTF-8"));
        } catch (IllegalArgumentException e) {
            return StandardCharsets.UTF_8;
        }
    }

    /**
     * Waits for this process to release the port and world, then runs the server, retrying a few
     * times if it dies straight away. A normal stop (exit 0) ends the loop.
     * `timeout` fails without a console, so `ping` is the wait.
     */
    private static String batch(String java) {
        return String.join("\r\n", "@echo off",
                "ping -n 13 127.0.0.1 >nul",
                "set tries=0",
                ":run",
                "\"" + java.replace("%", "%%") + "\" @" + NAME + ".args",
                "if %ERRORLEVEL%==0 exit /b 0",
                "set /a tries+=1",
                "if %tries% GEQ 12 exit /b 1",
                "ping -n 6 127.0.0.1 >nul",
                "goto run", "");
    }

    private static String shell(String java) {
        return String.join("\n", "#!/bin/sh",
                "sleep 12",
                "tries=0",
                "while [ $tries -lt 12 ]; do",
                "  '" + java.replace("'", "'\\''") + "' @" + NAME + ".args && exit 0",
                "  tries=$((tries+1))",
                "  sleep 5",
                "done",
                "exit 1", "");
    }
}
