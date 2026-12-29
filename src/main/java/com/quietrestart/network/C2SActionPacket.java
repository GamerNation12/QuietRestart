package com.quietrestart.network;

import com.quietrestart.RestartManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** A button press on the client. {@code value} is only used by SCHEDULE (seconds). */
public record C2SActionPacket(Action action, int value) {
    public enum Action { REQUEST_STATUS, VOTE, WITHDRAW, CANCEL, SCHEDULE, TOGGLE_VOTING }

    public C2SActionPacket(Action action) {
        this(action, 0);
    }

    public static void encode(C2SActionPacket p, FriendlyByteBuf buf) {
        buf.writeEnum(p.action);
        buf.writeVarInt(p.value);
    }

    public static C2SActionPacket decode(FriendlyByteBuf buf) {
        return new C2SActionPacket(buf.readEnum(Action.class), buf.readVarInt());
    }

    public static void handle(C2SActionPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> {
            // Operator actions check permissions inside RestartManager.
            switch (msg.action) {
                case REQUEST_STATUS -> RestartManager.sendStatusTo(p);
                case VOTE -> RestartManager.castVote(p);
                case WITHDRAW -> RestartManager.withdrawVote(p);
                case CANCEL -> RestartManager.cancelRestart(p);
                case SCHEDULE -> RestartManager.scheduleRestart(p, msg.value);
                case TOGGLE_VOTING -> RestartManager.toggleVoting(p);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
