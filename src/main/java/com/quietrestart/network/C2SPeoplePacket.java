package com.quietrestart.network;

import com.quietrestart.Mentions;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Someone is typing "@...", and wants to know who on Discord that could be. */
public record C2SPeoplePacket(String query) {
    public static void encode(C2SPeoplePacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.query, Mentions.MAX_QUERY);
    }

    public static C2SPeoplePacket decode(FriendlyByteBuf buf) {
        return new C2SPeoplePacket(buf.readUtf(Mentions.MAX_QUERY));
    }

    public static void handle(C2SPeoplePacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> Mentions.handle(p, msg));
        ctx.get().setPacketHandled(true);
    }
}
