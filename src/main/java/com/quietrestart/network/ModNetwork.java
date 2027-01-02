package com.quietrestart.network;

import com.quietrestart.QuietRestart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class ModNetwork {
    public static final String PROTOCOL = "7";
    private static int packetId = 0;

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(QuietRestart.MOD_ID, "main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals
    );

    private ModNetwork() {}

    private static int nextId() {
        return packetId++;
    }

    public static void register() {
        CHANNEL.messageBuilder(S2CStatusPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CStatusPacket::encode)
                .decoder(S2CStatusPacket::decode)
                .consumerMainThread(S2CStatusPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2COpenScreenPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2COpenScreenPacket::encode)
                .decoder(S2COpenScreenPacket::decode)
                .consumerMainThread(S2COpenScreenPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SActionPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SActionPacket::encode)
                .decoder(C2SActionPacket::decode)
                .consumerMainThread(C2SActionPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CNowPlayingPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CNowPlayingPacket::encode)
                .decoder(S2CNowPlayingPacket::decode)
                .consumerMainThread(S2CNowPlayingPacket::handle)
                .add();

        // New packets go last: other versions with the same protocol know the ones above by number.
        CHANNEL.messageBuilder(C2SSettingsPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SSettingsPacket::encode)
                .decoder(C2SSettingsPacket::decode)
                .consumerMainThread(C2SSettingsPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CSettingsPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CSettingsPacket::encode)
                .decoder(S2CSettingsPacket::decode)
                .consumerMainThread(S2CSettingsPacket::handle)
                .add();

        nextId(); // was the web token of 1.5.11 to 1.5.13, which may still arrive from those versions

        CHANNEL.messageBuilder(C2SDiscordPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SDiscordPacket::encode)
                .decoder(C2SDiscordPacket::decode)
                .consumerMainThread(C2SDiscordPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CDiscordPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CDiscordPacket::encode)
                .decoder(S2CDiscordPacket::decode)
                .consumerMainThread(S2CDiscordPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SPickerPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SPickerPacket::encode)
                .decoder(C2SPickerPacket::decode)
                .consumerMainThread(C2SPickerPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CPickerPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CPickerPacket::encode)
                .decoder(S2CPickerPacket::decode)
                .consumerMainThread(S2CPickerPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SHttpsPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SHttpsPacket::encode)
                .decoder(C2SHttpsPacket::decode)
                .consumerMainThread(C2SHttpsPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CHttpsPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CHttpsPacket::encode)
                .decoder(S2CHttpsPacket::decode)
                .consumerMainThread(S2CHttpsPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SPeoplePacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SPeoplePacket::encode)
                .decoder(C2SPeoplePacket::decode)
                .consumerMainThread(C2SPeoplePacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CPeoplePacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CPeoplePacket::encode)
                .decoder(S2CPeoplePacket::decode)
                .consumerMainThread(S2CPeoplePacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SChatActionPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SChatActionPacket::encode)
                .decoder(C2SChatActionPacket::decode)
                .consumerMainThread(C2SChatActionPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CReactionsPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CReactionsPacket::encode)
                .decoder(S2CReactionsPacket::decode)
                .consumerMainThread(S2CReactionsPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SRoomPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SRoomPacket::encode)
                .decoder(C2SRoomPacket::decode)
                .consumerMainThread(C2SRoomPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CRoomPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRoomPacket::encode)
                .decoder(S2CRoomPacket::decode)
                .consumerMainThread(S2CRoomPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SEditPacket.class, nextId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SEditPacket::encode)
                .decoder(C2SEditPacket::decode)
                .consumerMainThread(C2SEditPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CEditPacket.class, nextId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CEditPacket::encode)
                .decoder(S2CEditPacket::decode)
                .consumerMainThread(S2CEditPacket::handle)
                .add();
    }

    public static void sendNowPlaying(ServerPlayer player, S2CNowPlayingPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendSettings(ServerPlayer player, S2CSettingsPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendDiscord(ServerPlayer player, S2CDiscordPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendPicker(ServerPlayer player, S2CPickerPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendPeople(ServerPlayer player, S2CPeoplePacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendReactions(ServerPlayer player, S2CReactionsPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendEdit(ServerPlayer player, S2CEditPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendRoom(ServerPlayer player, S2CRoomPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendHttps(ServerPlayer player, S2CHttpsPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendToAll(S2CStatusPacket packet) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), packet);
    }

    public static void sendToPlayer(ServerPlayer player, S2CStatusPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendOpenScreenToPlayer(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new S2COpenScreenPacket());
    }
}
