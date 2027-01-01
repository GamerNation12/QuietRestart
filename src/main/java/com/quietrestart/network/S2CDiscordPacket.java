package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/**
 * How far the Discord bot is, for the player who manages it. Only sent as an answer, and never has the token.
 *
 * @param state   one of the DISCORD_ numbers in {@link S2CSettingsPacket}
 * @param encrypted whether what this player sends is encrypted
 * @param note    what went wrong, or an empty text
 * @param channel the id of the connected channel, or an empty text
 * @param more    the ids for the Servers page, or null from a server that is too old for it
 */
public record S2CDiscordPacket(int state, boolean encrypted, String botName, String inviteUrl, String note, String channel,
                               List<Channel> channels, List<String> more) {
    public record Channel(String id, String name, String server) {}

    public static void encode(S2CDiscordPacket p, FriendlyByteBuf buf) {
        buf.writeVarInt(p.state);
        buf.writeBoolean(p.encrypted);
        buf.writeUtf(p.botName);
        buf.writeUtf(p.inviteUrl);
        buf.writeUtf(p.note);
        buf.writeUtf(p.channel);
        buf.writeCollection(p.channels, (b, c) -> {
            b.writeUtf(c.id);
            b.writeUtf(c.name);
            b.writeUtf(c.server);
        });
        buf.writeCollection(p.more, FriendlyByteBuf::writeUtf);
    }

    public static S2CDiscordPacket decode(FriendlyByteBuf buf) {
        return new S2CDiscordPacket(buf.readVarInt(), buf.readBoolean(), buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readUtf(),
                buf.readList(b -> new Channel(b.readUtf(), b.readUtf(), b.readUtf())),
                buf.isReadable() ? buf.readList(FriendlyByteBuf::readUtf) : null);
    }

    public static void handle(S2CDiscordPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> QuietRestartClient.applyDiscord(msg)));
        ctx.get().setPacketHandled(true);
    }
}
