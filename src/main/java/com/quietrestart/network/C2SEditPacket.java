package com.quietrestart.network;

import com.quietrestart.WebChat;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Changes what the player wrote in the chat, or deletes it if {@code text} is empty. */
public record C2SEditPacket(long message, String text) {
    public static final int MAX_LENGTH = 400;

    public static void encode(C2SEditPacket p, FriendlyByteBuf buf) {
        buf.writeLong(p.message);
        buf.writeUtf(p.text, MAX_LENGTH);
    }

    public static C2SEditPacket decode(FriendlyByteBuf buf) {
        return new C2SEditPacket(buf.readLong(), buf.readUtf(MAX_LENGTH));
    }

    public static void handle(C2SEditPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> WebChat.handle(p, msg));
        ctx.get().setPacketHandled(true);
    }
}
