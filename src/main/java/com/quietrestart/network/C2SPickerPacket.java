package com.quietrestart.network;

import com.quietrestart.Picker;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** From the emoji and GIF picker: it opened, an operator saved a KLIPY key, or someone sends a GIF (as JSON). */
public record C2SPickerPacket(Action action, String value) {
    public enum Action { OPEN, KEY, GIF }

    private static final int MAX_LENGTH = 1024;

    public static void encode(C2SPickerPacket p, FriendlyByteBuf buf) {
        buf.writeEnum(p.action);
        buf.writeUtf(p.value, MAX_LENGTH);
    }

    public static C2SPickerPacket decode(FriendlyByteBuf buf) {
        return new C2SPickerPacket(buf.readEnum(Action.class), buf.readUtf(MAX_LENGTH));
    }

    public static void handle(C2SPickerPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> Picker.handle(p, msg));
        ctx.get().setPacketHandled(true);
    }
}
