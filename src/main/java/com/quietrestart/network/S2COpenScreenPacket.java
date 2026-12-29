package com.quietrestart.network;
import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

public class S2COpenScreenPacket {
    public static void encode(S2COpenScreenPacket msg, FriendlyByteBuf buf) {}
    public static S2COpenScreenPacket decode(FriendlyByteBuf buf) { return new S2COpenScreenPacket(); }
    public static void handle(S2COpenScreenPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> QuietRestartClient::openScreen));
        ctx.get().setPacketHandled(true);
    }
}