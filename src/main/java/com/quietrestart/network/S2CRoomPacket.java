package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/**
 * The Discord channels this server shows, and the messages of the one that was asked for.
 *
 * @param mine which messages this player wrote from the game and can change, or null from servers that don't say
 * @param as   the name their messages get on Discord
 * @param linked whether that is their own Discord account
 * @param guilds the Discord servers that belong to this one, or null from servers that don't say
 */
public record S2CRoomPacket(List<Room> rooms, String room, int version, String note, List<Line> lines, List<Long> mine, String as, boolean linked, List<Long> guilds) {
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
        buf.writeCollection(p.mine, FriendlyByteBuf::writeLong); // beta.8 stops reading before this
        buf.writeUtf(p.as);
        buf.writeBoolean(p.linked);
        buf.writeCollection(p.guilds, FriendlyByteBuf::writeLong); // beta.9 stops reading before this
    }

    public static S2CRoomPacket decode(FriendlyByteBuf buf) {
        List<Room> rooms = buf.readList(b -> new Room(b.readUtf(), b.readUtf(), b.readUtf()));
        String room = buf.readUtf();
        int version = buf.readVarInt();
        String note = buf.readUtf();
        List<Line> lines = buf.readList(b -> new Line(b.readLong(), b.readUtf(), b.readUtf(), b.readUtf(), b.readUtf(), b.readUtf(), b.readBoolean()));
        boolean more = buf.isReadable();
        return new S2CRoomPacket(rooms, room, version, note, lines, more ? buf.readList(FriendlyByteBuf::readLong) : null, more ? buf.readUtf() : "", more && buf.readBoolean(),
                buf.isReadable() ? buf.readList(FriendlyByteBuf::readLong) : null);
    }

    public static void handle(S2CRoomPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> QuietRestartClient.applyRoom(msg)));
        ctx.get().setPacketHandled(true);
    }
}
