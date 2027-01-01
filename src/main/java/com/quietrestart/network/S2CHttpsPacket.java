package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * How far https for the web page is. Only sent to operators as an answer, and never has the token.
 *
 * @param name      the DuckDNS name without its ending, or an empty text
 * @param encrypted whether what this player sends is encrypted
 * @param step      what it is doing right now, or an empty text
 * @param problem   what went wrong, or an empty text
 * @param address   where the page opens, or an empty text
 * @param until     when the certificate ends, in milliseconds, or 0
 */
public record S2CHttpsPacket(String name, boolean on, boolean encrypted, String step, String problem, String address, long until) {
    public static void encode(S2CHttpsPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.name);
        buf.writeBoolean(p.on);
        buf.writeBoolean(p.encrypted);
        buf.writeUtf(p.step);
        buf.writeUtf(p.problem);
        buf.writeUtf(p.address);
        buf.writeLong(p.until);
    }

    public static S2CHttpsPacket decode(FriendlyByteBuf buf) {
        return new S2CHttpsPacket(buf.readUtf(), buf.readBoolean(), buf.readBoolean(), buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readLong());
    }

    public static void handle(S2CHttpsPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> QuietRestartClient.applyHttps(msg)));
        ctx.get().setPacketHandled(true);
    }
}
