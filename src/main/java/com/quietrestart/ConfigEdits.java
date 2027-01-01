package com.quietrestart;

import net.minecraftforge.common.ForgeConfigSpec;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Changes to the server's config made while it runs.
 *
 * Forge reloads the file from another thread whenever it is written, our own writes included. A reload
 * that started before a change can put the old value back, and the config is empty for an instant
 * during each one. So every value is remembered here until all have stayed in the config for a moment.
 */
final class ConfigEdits {
    private static final int SETTLE_TICKS = 20;

    private static final Map<ForgeConfigSpec.ConfigValue<?>, Object> pending = new ConcurrentHashMap<>();
    private static int ticksLeft = 0;

    private ConfigEdits() {}

    @SuppressWarnings("unchecked")
    static <T> T get(ForgeConfigSpec.ConfigValue<T> config) {
        Object value = pending.get(config);
        return value != null ? (T) value : config.get();
    }

    /** Whether this server wants the chat features in the game. */
    static boolean chat() {
        return get(QuietRestartConfig.CHAT_FEATURES);
    }

    static <T> void set(ForgeConfigSpec.ConfigValue<T> config, T value) {
        if (pending.isEmpty()) QuietRestartConfig.ALL.forEach(c -> pending.put(c, c.get()));
        pending.put(config, value);
        config.set(value);
        ticksLeft = SETTLE_TICKS;
    }

    /** Server thread, every tick. */
    @SuppressWarnings("unchecked")
    static void tick() {
        if (pending.isEmpty() || --ticksLeft > 0) return;
        boolean lost = false;
        for (Map.Entry<ForgeConfigSpec.ConfigValue<?>, Object> e : pending.entrySet()) {
            if (e.getValue().equals(e.getKey().get())) continue;
            ((ForgeConfigSpec.ConfigValue<Object>) e.getKey()).set(e.getValue());
            lost = true;
        }
        if (lost) {
            QuietRestartConfig.SPEC.save();
            ticksLeft = SETTLE_TICKS;
        } else {
            pending.clear();
        }
    }
}
