package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record S2CStatusPacket(
        boolean enabled,
        long uptimeSeconds,
        int onlinePlayers,
        int votes,
        int requiredVotes,
        boolean hasVoted,
        int restartCountdown,
        int voteSecondsRemaining,
        int emptySeconds,
        int emptyLimitSeconds,
        int phaseTotalSeconds,
        boolean isOp,
        boolean hasLastVoter,
        UUID lastVoterUuid,
        String lastVoterName,
        String reason,
        java.util.List<UUID> voterUuids,
        java.util.List<String> voterNames,
        java.util.List<UUID> onlineUuids,
        java.util.List<String> onlineNames,
        boolean plainChat
) {
    // Encode and decode must agree on these, or the rest of the packet is misread.
    private static final int MAX_VOTERS = 128;
    private static final int MAX_ONLINE = 256;

    public static void encode(S2CStatusPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.enabled);
        buf.writeVarLong(msg.uptimeSeconds);
        buf.writeVarInt(msg.onlinePlayers);
        buf.writeVarInt(msg.votes);
        buf.writeVarInt(msg.requiredVotes);
        buf.writeBoolean(msg.hasVoted);
        buf.writeVarInt(msg.restartCountdown);
        buf.writeVarInt(msg.voteSecondsRemaining);
        buf.writeVarInt(msg.emptySeconds);
        buf.writeVarInt(msg.emptyLimitSeconds);
        buf.writeVarInt(msg.phaseTotalSeconds);
        buf.writeBoolean(msg.isOp);

        boolean hasVoter = msg.hasLastVoter && msg.lastVoterUuid != null;
        buf.writeBoolean(hasVoter);
        if (hasVoter) {
            buf.writeUUID(msg.lastVoterUuid);
            buf.writeUtf(msg.lastVoterName == null ? "" : msg.lastVoterName, 32);
        }
        buf.writeUtf(msg.reason == null ? "" : msg.reason, 128);

        java.util.List<UUID> uuids = msg.voterUuids == null ? java.util.List.of() : msg.voterUuids;
        java.util.List<String> names = msg.voterNames == null ? java.util.List.of() : msg.voterNames;
        int n = Math.min(MAX_VOTERS, Math.min(uuids.size(), names.size()));
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            buf.writeUUID(uuids.get(i));
            buf.writeUtf(names.get(i) == null ? "" : names.get(i), 32);
        }

        java.util.List<UUID> ouuids = msg.onlineUuids == null ? java.util.List.of() : msg.onlineUuids;
        java.util.List<String> onames = msg.onlineNames == null ? java.util.List.of() : msg.onlineNames;
        int on = Math.min(MAX_ONLINE, Math.min(ouuids.size(), onames.size()));
        buf.writeVarInt(on);
        for (int i = 0; i < on; i++) {
            buf.writeUUID(ouuids.get(i));
            buf.writeUtf(onames.get(i) == null ? "" : onames.get(i), 32);
        }
        buf.writeBoolean(msg.plainChat); // at the end, where older versions don't look
    }

    public static S2CStatusPacket decode(FriendlyByteBuf buf) {
        boolean enabled = buf.readBoolean();
        long uptimeSeconds = buf.readVarLong();
        int onlinePlayers = buf.readVarInt();
        int votes = buf.readVarInt();
        int requiredVotes = buf.readVarInt();
        boolean hasVoted = buf.readBoolean();
        int restartCountdown = buf.readVarInt();
        int voteSecondsRemaining = buf.readVarInt();
        int emptySeconds = buf.readVarInt();
        int emptyLimitSeconds = buf.readVarInt();
        int phaseTotalSeconds = buf.readVarInt();
        boolean isOp = buf.readBoolean();

        boolean hasLastVoter = buf.readBoolean();
        UUID lastVoterUuid = hasLastVoter ? buf.readUUID() : null;
        String lastVoterName = hasLastVoter ? buf.readUtf(32) : "";
        String reason = buf.readUtf(128);

        int voterCount = Math.max(0, Math.min(buf.readVarInt(), MAX_VOTERS));
        java.util.List<UUID> voterUuids = new java.util.ArrayList<>(voterCount);
        java.util.List<String> voterNames = new java.util.ArrayList<>(voterCount);
        for (int i = 0; i < voterCount; i++) {
            voterUuids.add(buf.readUUID());
            voterNames.add(buf.readUtf(32));
        }

        int onlineCount = Math.max(0, Math.min(buf.readVarInt(), MAX_ONLINE));
        java.util.List<UUID> onlineUuids = new java.util.ArrayList<>(onlineCount);
        java.util.List<String> onlineNames = new java.util.ArrayList<>(onlineCount);
        for (int i = 0; i < onlineCount; i++) {
            onlineUuids.add(buf.readUUID());
            onlineNames.add(buf.readUtf(32));
        }

        return new S2CStatusPacket(
                enabled,
                uptimeSeconds,
                onlinePlayers,
                votes,
                requiredVotes,
                hasVoted,
                restartCountdown,
                voteSecondsRemaining,
                emptySeconds,
                emptyLimitSeconds,
                phaseTotalSeconds,
                isOp,
                hasLastVoter,
                lastVoterUuid,
                lastVoterName,
                reason,
                voterUuids,
                voterNames,
                onlineUuids,
                onlineNames,
                buf.isReadable() && buf.readBoolean() // older servers don't send it
        );
    }

    public static void handle(S2CStatusPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    QuietRestartClient.applyStatus(msg);
                })
        );
        ctx.setPacketHandled(true);
    }
}
