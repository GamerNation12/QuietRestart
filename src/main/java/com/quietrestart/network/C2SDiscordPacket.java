package com.quietrestart.network;

import com.quietrestart.DiscordSetup;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** One step on the Discord bot's page. The value is the bot's token or a channel's id. */
public record C2SDiscordPacket(Action action, String value) {
    public enum Action { SHOW, TOKEN, CHANNEL, OFF, MORE }

    public static final int MAX_LENGTH = 128;

    public static void encode(C2SDiscordPacket p, FriendlyByteBuf buf) {
        buf.writeEnum(p.action);
        buf.writeUtf(p.value, MAX_LENGTH);
    }

    public static C2SDiscordPacket decode(FriendlyByteBuf buf) {
        return new C2SDiscordPacket(buf.readEnum(Action.class), buf.readUtf(MAX_LENGTH));
    }

    public static void handle(C2SDiscordPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> DiscordSetup.handle(p, msg));
        ctx.get().setPacketHandled(true);
    }

    /** Never the token, wherever this might get printed. */
    @Override
    public String toString() {
        return "C2SDiscordPacket[" + action + "]";
    }
}
