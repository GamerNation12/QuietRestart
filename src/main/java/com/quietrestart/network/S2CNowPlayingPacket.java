package com.quietrestart.network;

import com.quietrestart.client.SongChat;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** A song for the client to put in chat. {@code ago} is empty when unknown or live. */
public record S2CNowPlayingPacket(String listener, String track, String artist, String cover,
                                  String songUrl, String profileUrl, boolean live, String ago) {
    private static final int MAX_TEXT = 100;
    private static final int MAX_URL = 600;

    public static void encode(S2CNowPlayingPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(cut(p.listener), MAX_TEXT);
        buf.writeUtf(cut(p.track), MAX_TEXT);
        buf.writeUtf(cut(p.artist), MAX_TEXT);
        buf.writeUtf(url(p.cover), MAX_URL);
        buf.writeUtf(url(p.songUrl), MAX_URL);
        buf.writeUtf(url(p.profileUrl), MAX_URL);
        buf.writeBoolean(p.live);
        buf.writeUtf(cut(p.ago), MAX_TEXT);
    }

    public static S2CNowPlayingPacket decode(FriendlyByteBuf buf) {
        return new S2CNowPlayingPacket(buf.readUtf(MAX_TEXT), buf.readUtf(MAX_TEXT), buf.readUtf(MAX_TEXT),
                buf.readUtf(MAX_URL), buf.readUtf(MAX_URL), buf.readUtf(MAX_URL),
                buf.readBoolean(), buf.readUtf(MAX_TEXT));
    }

    private static String cut(String s) {
        return s.length() <= MAX_TEXT ? s : s.substring(0, MAX_TEXT);
    }

    /** Half an address is useless, so drop one that is too long. */
    private static String url(String s) {
        return s.length() <= MAX_URL ? s : "";
    }

    public static void handle(S2CNowPlayingPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> SongChat.show(msg)));
        ctx.get().setPacketHandled(true);
    }
}
