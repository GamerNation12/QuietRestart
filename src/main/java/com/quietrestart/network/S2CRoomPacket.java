package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/** The Discord channels this server shows, and the messages of the one that was asked for. */
public record S2CRoomPacket(List<Room> rooms, String room, int version, String note, List<Line> lines) {
    public record Room(String id, String name, String server) {}

    /** {@code pictures} is written by ChatPicture, and {@code file} says what else is attached. */
    public record Line(long id, String name, String avatar, String text, String pictures, String file, boolean fromGame) {}

    public static void encode(S2CRoomPacket p, FriendlyByteBuf buf) {
        buf.writeCollection(p.rooms, (b, r) -> {
            b.writeUtf(r.id);
            b.writeUtf(r.name);
            b.writeUtf(r.server);
        });
        buf.writeUtf(p.room);
        buf.writeVarInt(p.version);
        buf.writeUtf(p.note);
        buf.writeCollection(p.lines, (b, l) -> {
            b.writeLong(l.id);
            b.writeUtf(l.name);
            b.writeUtf(l.avatar);
            b.writeUtf(l.text);
            b.writeUtf(l.pictures);
            b.writeUtf(l.file);
            b.writeBoolean(l.fromGame);
        });
    }

    public static S2CRoomPacket decode(FriendlyByteBuf buf) {
        return new S2CRoomPacket(buf.readList(b -> new Room(b.readUtf(), b.readUtf(), b.readUtf())), buf.readUtf(), buf.readVarInt(), buf.readUtf(),
                buf.readList(b -> new Line(b.readLong(), b.readUtf(), b.readUtf(), b.readUtf(), b.readUtf(), b.readUtf(), b.readBoolean())));
    }

    public static void handle(S2CRoomPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> QuietRestartClient.applyRoom(msg)));
        ctx.get().setPacketHandled(true);
    }
}
