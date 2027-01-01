package com.quietrestart.network;

import com.quietrestart.WebCertificate;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** One step on the web page's https screen. The name and the DuckDNS token only count when turning it on. */
public record C2SHttpsPacket(Action action, String name, String token) {
    public enum Action { SHOW, ON, OFF }

    public static final int MAX_LENGTH = 100;

    public static void encode(C2SHttpsPacket p, FriendlyByteBuf buf) {
        buf.writeEnum(p.action);
        buf.writeUtf(p.name, MAX_LENGTH);
        buf.writeUtf(p.token, MAX_LENGTH);
    }

    public static C2SHttpsPacket decode(FriendlyByteBuf buf) {
        return new C2SHttpsPacket(buf.readEnum(Action.class), buf.readUtf(MAX_LENGTH), buf.readUtf(MAX_LENGTH));
    }

    public static void handle(C2SHttpsPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> WebCertificate.handle(p, msg));
        ctx.get().setPacketHandled(true);
    }

    /** Never the token, wherever this might get printed. */
    @Override
    public String toString() {
        return "C2SHttpsPacket[" + action + "]";
    }
}
