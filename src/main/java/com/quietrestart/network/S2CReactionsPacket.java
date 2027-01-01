package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/** All reactions on one chat message. */
public record S2CReactionsPacket(long message, List<Reaction> reactions) {
    /**
     * @param mine  whether this player is one of them
     * @param names the first few people
     */
    public record Reaction(String emoji, int count, boolean mine, List<String> names) {}

    public static void encode(S2CReactionsPacket p, FriendlyByteBuf buf) {
        buf.writeLong(p.message);
        buf.writeCollection(p.reactions, (b, r) -> {
            b.writeUtf(r.emoji);
            b.writeVarInt(r.count);
            b.writeBoolean(r.mine);
            b.writeCollection(r.names, FriendlyByteBuf::writeUtf);
        });
    }

    public static S2CReactionsPacket decode(FriendlyByteBuf buf) {
        return new S2CReactionsPacket(buf.readLong(), buf.readList(b ->
                new Reaction(b.readUtf(), b.readVarInt(), b.readBoolean(), b.readList(FriendlyByteBuf::readUtf))));
    }

    public static void handle(S2CReactionsPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> QuietRestartClient.applyReactions(msg)));
        ctx.get().setPacketHandled(true);
    }
}
