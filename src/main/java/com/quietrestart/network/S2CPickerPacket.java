package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/**
 * What the emoji and GIF picker needs from the server.
 *
 * @param key    the server's KLIPY key, or an empty text. KLIPY wants every game to search by itself, so they all need it.
 * @param maySet whether this player may save a key
 * @param emojis the Discord server's own, as {@code <:name:id>}
 */
public record S2CPickerPacket(String key, boolean maySet, List<String> emojis) {
    public static void encode(S2CPickerPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.key);
        buf.writeBoolean(p.maySet);
        buf.writeCollection(p.emojis, FriendlyByteBuf::writeUtf);
    }

    public static S2CPickerPacket decode(FriendlyByteBuf buf) {
        return new S2CPickerPacket(buf.readUtf(), buf.readBoolean(), buf.readList(FriendlyByteBuf::readUtf));
    }

    public static void handle(S2CPickerPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> QuietRestartClient.applyPicker(msg)));
        ctx.get().setPacketHandled(true);
    }
}
