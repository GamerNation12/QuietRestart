package com.quietrestart.network;

import com.quietrestart.DiscordRooms;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Asks for a Discord channel's messages unless {@code version} is still the newest, and may send one.
 * With a {@code target} it changes that message instead, or deletes it if there is no text. */
public record C2SRoomPacket(String room, int version, String text, long target) {
    public static final int MAX_LENGTH = 1000;

    public C2SRoomPacket(String room, int version, String text) {
        this(room, version, text, 0L);
    }

    public static void encode(C2SRoomPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.room, 25);
        buf.writeVarInt(p.version);
        buf.writeUtf(p.text, MAX_LENGTH);
        buf.writeLong(p.target); // beta.8 stops reading before this
    }

    public static C2SRoomPacket decode(FriendlyByteBuf buf) {
        return new C2SRoomPacket(buf.readUtf(25), buf.readVarInt(), buf.readUtf(MAX_LENGTH), buf.isReadable(8) ? buf.readLong() : 0L);
    }

    public static void handle(C2SRoomPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> DiscordRooms.handle(p, msg));
        ctx.get().setPacketHandled(true);
    }
}
