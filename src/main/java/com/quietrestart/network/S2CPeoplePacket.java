package com.quietrestart.network;

import com.quietrestart.client.QuietRestartClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/** People on Discord for what was typed after the "@". */
public record S2CPeoplePacket(String query, List<Person> people) {
    /**
     * @param insert what goes into the message
     * @param user   the name nobody else has
     * @param avatar may be empty
     */
    public record Person(String insert, String name, String user, String avatar) {}

    public static void encode(S2CPeoplePacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.query);
        buf.writeCollection(p.people, (b, x) -> {
            b.writeUtf(x.insert);
            b.writeUtf(x.name);
            b.writeUtf(x.user);
            b.writeUtf(x.avatar);
        });
    }

    public static S2CPeoplePacket decode(FriendlyByteBuf buf) {
        return new S2CPeoplePacket(buf.readUtf(), buf.readList(b -> new Person(b.readUtf(), b.readUtf(), b.readUtf(), b.readUtf())));
    }

    public static void handle(S2CPeoplePacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> QuietRestartClient.applyPeople(msg)));
        ctx.get().setPacketHandled(true);
    }
}
