package com.quietrestart.network;

import com.quietrestart.WebChat;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** The player's next message answers this one, or they put an emoji on it or take it off. */
public record C2SChatActionPacket(Action action, long message, String emoji) {
    public enum Action { REPLY, REACT }

    private static final int MAX_LENGTH = 100;

    public static void encode(C2SChatActionPacket p, FriendlyByteBuf buf) {
        buf.writeEnum(p.action);
        buf.writeLong(p.message);
        buf.writeUtf(p.emoji, MAX_LENGTH);
    }

    public static C2SChatActionPacket decode(FriendlyByteBuf buf) {
        return new C2SChatActionPacket(buf.readEnum(Action.class), buf.readLong(), buf.readUtf(MAX_LENGTH));
    }

    public static void handle(C2SChatActionPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> WebChat.handle(p, msg));
        ctx.get().setPacketHandled(true);
    }
}
