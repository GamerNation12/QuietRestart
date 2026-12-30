package com.quietrestart.network;

import com.quietrestart.RestartManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** A new admin token for the web console, or an empty one to remove it. Only for servers since 1.5.11. */
public record C2SWebTokenPacket(String token) {
    public static final int MIN = 8, MAX = 64;

    /** Browsers can only send plain characters in a header. */
    public static boolean isValid(String token) {
        return token.length() >= MIN && token.length() <= MAX && token.chars().allMatch(c -> c > ' ' && c < 127);
    }

    @Override
    public String toString() {
        return "C2SWebTokenPacket"; // keeps the token out of logs
    }

    public static void encode(C2SWebTokenPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.token, MAX);
    }

    public static C2SWebTokenPacket decode(FriendlyByteBuf buf) {
        return new C2SWebTokenPacket(buf.readUtf(MAX));
    }

    public static void handle(C2SWebTokenPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> RestartManager.changeWebToken(p, msg.token));
        ctx.get().setPacketHandled(true);
    }
}
