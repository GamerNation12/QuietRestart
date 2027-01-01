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
    /** Not a setting: a port the web console could not use, so the old one was kept. */
    public static final String BAD_PORT = "WEB_BAD_PORT";
    /** 1 when the web page has a certificate, 0 when not. Servers before 1.5.21 leave it out. */
    public static final String HTTPS = "HTTPS";

    /** Not a setting: how far the Discord bot is, one of the DISCORD_ numbers. Only for whoever manages it. */
    public static final String DISCORD = "DISCORD_STATE";
    public static final int DISCORD_NO_TOKEN = 0, DISCORD_PROBLEM = 1, DISCORD_NO_CHANNEL = 2, DISCORD_LINKED = 3;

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
