package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** A chat message changed. {@code now} is null when it was deleted. */
public record S2CEditPacket(long message, Component now) {
    public static void encode(S2CEditPacket p, FriendlyByteBuf buf) {
        buf.writeLong(p.message);
        buf.writeBoolean(p.now != null);
        if (p.now != null) buf.writeComponent(p.now);
    }

    public static S2CEditPacket decode(FriendlyByteBuf buf) {
        return new S2CEditPacket(buf.readLong(), buf.readBoolean() ? buf.readComponent() : null);
    }

    public static void handle(S2CEditPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> QuietRestartClient.applyEdit(msg)));
        ctx.get().setPacketHandled(true);
    }
}
