package com.quietrestart.client;

import com.sun.jna.Callback;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;

/** Calls into Discord's own Social SDK file. Use it on the client thread only. */
final class DiscordSdk {
    static final String FILE = "discord_partner_sdk.dll";
    /** Version 1.11.25943. Nothing else gets loaded, as the file can do anything the game can. */
    private static final String SHA256 = "96844824070e933c4c5da5a61eda2c9e647877a2ef6eea95f2acac06236730f2";
    private static final int KEEP = 400;

    /** Text, or a list of handles: where it starts and how long it is. */
    @Structure.FieldOrder({"ptr", "size"})
    public static class Span extends Structure {
        public Pointer ptr;
        public long size;

        public static class ByValue extends Span implements Structure.ByValue {}

        String text() {
            return ptr == null || size <= 0 ? "" : new String(ptr.getByteArray(0, (int) size), StandardCharsets.UTF_8);
        }

        Pointer at(int i) {
            return ptr.share(8L * i);
        }
    }

    public interface Authorized extends Callback { void call(Pointer result, Span.ByValue code, Span.ByValue redirect, Pointer user); }
    public interface Token extends Callback { void call(Pointer result, Span.ByValue access, Span.ByValue refresh, int type, int seconds, Span.ByValue scopes, Pointer user); }
    public interface Done extends Callback { void call(Pointer result, Pointer user); }
    public interface Status extends Callback { void call(int status, int error, int detail, Pointer user); }
    public interface Sent extends Callback { void call(Pointer result, long id, Pointer user); }
    public interface Created extends Callback { void call(long id, Pointer user); }
    public interface Deleted extends Callback { void call(long id, long channel, Pointer user); }
    public interface Plain extends Callback { void call(Pointer user); }
    public interface Snapshot extends Callback { void call(Pointer result, Pointer snapshot, Pointer user); }
    public interface Text extends Callback { void call(Span.ByValue text, Pointer user); }
    public interface Accepted extends Callback { void call(Pointer result, Span.ByValue text, Pointer user); }
    public interface Many extends Callback { void call(Pointer result, Span.ByValue items, Pointer user); }

    /** What Discord's side may still use, so it isn't cleaned up under it. */
    private final Deque<Object> recent = new ArrayDeque<>();
    private final List<Object> always = new ArrayList<>();
    private final NativeLibrary lib;
    final Pointer client;

    DiscordSdk(Path file) throws IOException {
        if (!isGenuine(file)) throw new IOException("not the file from Discord's SDK 1.11.25943");
        lib = NativeLibrary.getInstance(file.toAbsolutePath().toString());
        client = new Memory(8);
        client.setLong(0, 0L);
        call("Client_Init", client);
    }

    static boolean isGenuine(Path file) throws IOException {
        try {
            return SHA256.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    void call(String function, Object... args) {
        lib.getFunction("Discord_" + function).invokeVoid(args);
    }

    boolean test(String function, Object... args) {
        return (lib.getFunction("Discord_" + function).invokeInt(args) & 0xFF) != 0;
    }

    int number(String function, Object... args) {
        return lib.getFunction("Discord_" + function).invokeInt(args);
    }

    long id(String function, Object... args) {
        return lib.getFunction("Discord_" + function).invokeLong(args);
    }

    private <T> T keep(T used) {
        recent.add(used);
        if (recent.size() > KEEP) recent.remove();
        return used;
    }

    /** For an answer that comes once. */
    <T extends Callback> T once(T callback) {
        return keep(callback);
    }

    <T extends Callback> T always(T callback) {
        always.add(callback);
        return callback;
    }

    /** Room for one of Discord's objects. */
    Pointer handle() {
        return room(1);
    }

    /** A call is the only one that is three pointers big. With less room, Discord writes over someone else's memory. */
    Pointer callHandle() {
        return room(3);
    }

    private Pointer room(int pointers) {
        Memory m = new Memory(8L * pointers);
        m.clear();
        return keep(m);
    }

    /** One of Discord's objects that a callback handed over. */
    Pointer keepForLong(long object) {
        Memory m = new Memory(8);
        m.setLong(0, object);
        return m; // whoever asked holds on to it
    }

    Span.ByValue text(String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        Memory m = keep(new Memory(bytes.length + 1L));
        m.write(0, bytes, 0, bytes.length);
        m.setByte(bytes.length, (byte) 0);
        Span.ByValue out = new Span.ByValue();
        out.ptr = m;
        out.size = bytes.length;
        return out;
    }

    /** For the functions that take the text's address. */
    Span pointerTo(String s) {
        Span.ByValue value = text(s);
        Span out = keep(new Span());
        out.ptr = value.ptr;
        out.size = value.size;
        return out;
    }

    /** The text that a function writes to its last argument. */
    String read(String function, Object... args) {
        Span s = new Span();
        Object[] all = java.util.Arrays.copyOf(args, args.length + 1);
        all[args.length] = s;
        call(function, all);
        s.read();
        String text = s.text();
        free(s);
        return text;
    }

    void free(Span s) {
        if (s.ptr != null) call("Free", s.ptr);
    }

    boolean worked(Pointer result) {
        return test("ClientResult_Successful", result);
    }

    String problem(Pointer result) {
        String error = read("ClientResult_Error", result).strip();
        if (error.contains("not READY")) return "Discord isn't connected right now.";
        if (!error.isEmpty()) return error;
        int code = number("ClientResult_ErrorCode", result);
        return code == 0 ? "no reason given." : "error " + code;
    }
}
