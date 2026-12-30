package com.quietrestart.network;

import net.minecraft.network.FriendlyByteBuf;

import java.util.LinkedHashMap;
import java.util.Map;

/** Setting names and values, as both settings packets carry them. */
final class SettingsData {
    private static final int MAX = 64;

    private SettingsData() {}

    static void write(FriendlyByteBuf buf, Map<String, Integer> values) {
        buf.writeVarInt(values.size());
        values.forEach((name, value) -> {
            buf.writeUtf(name, 64);
            buf.writeVarInt(value);
        });
    }

    static Map<String, Integer> read(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX) throw new IllegalArgumentException("Too many settings: " + count);
        Map<String, Integer> values = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) values.put(buf.readUtf(64), buf.readVarInt());
        return values;
    }
}
