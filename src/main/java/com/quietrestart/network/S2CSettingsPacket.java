package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.Map;
import java.util.function.Supplier;

/** The server's settings. Only sent to a player who asked, so older clients never get it. */
public record S2CSettingsPacket(boolean allowed, Map<String, Integer> values) {
    /** Extra values that aren't settings: 0 for no admin token, 1 for one in the config, 2 for one set elsewhere. */
    public static final String TOKEN_STATE = "WEB_TOKEN_STATE";
    /** A port the web console could not use, so the old one was kept. */
    public static final String BAD_PORT = "WEB_BAD_PORT";

    public static void encode(S2CSettingsPacket p, FriendlyByteBuf buf) {
        buf.writeBoolean(p.allowed);
        SettingsData.write(buf, p.values);
    }

    public static S2CSettingsPacket decode(FriendlyByteBuf buf) {
        return new S2CSettingsPacket(buf.readBoolean(), SettingsData.read(buf));
    }

    public static void handle(S2CSettingsPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> QuietRestartClient.applySettings(msg)));
        ctx.get().setPacketHandled(true);
    }
}
