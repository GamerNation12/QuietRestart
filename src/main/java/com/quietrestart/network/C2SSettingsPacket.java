package com.quietrestart.network;

import com.quietrestart.RestartManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.Map;
import java.util.function.Supplier;

/** Asks for the server's settings, after changing the ones listed. Servers before 1.5.9 ignore it. */
public record C2SSettingsPacket(Map<String, Integer> changes) {
    public static void encode(C2SSettingsPacket p, FriendlyByteBuf buf) {
        SettingsData.write(buf, p.changes);
    }

    public static C2SSettingsPacket decode(FriendlyByteBuf buf) {
        return new C2SSettingsPacket(SettingsData.read(buf));
    }

    public static void handle(C2SSettingsPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> RestartManager.changeSettings(p, msg.changes));
        ctx.get().setPacketHandled(true);
    }
}
