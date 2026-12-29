package com.quietrestart.network;
import com.quietrestart.RestartManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

public record C2SActionPacket(Action action) {
    public enum Action { REQUEST_STATUS, VOTE, CANCEL, FORCE }
    public static void encode(C2SActionPacket p, FriendlyByteBuf buf) { buf.writeEnum(p.action); }
    public static C2SActionPacket decode(FriendlyByteBuf buf) { return new C2SActionPacket(buf.readEnum(Action.class)); }
    public static void handle(C2SActionPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer p = ctx.get().getSender();
        if (p != null) ctx.get().enqueueWork(() -> {
            switch (msg.action) {
                case REQUEST_STATUS -> RestartManager.sendStatusTo(p);
                case VOTE -> RestartManager.castVote(p);
                case CANCEL -> RestartManager.cancelRestart(p);
                case FORCE -> RestartManager.forceRestart(p);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}