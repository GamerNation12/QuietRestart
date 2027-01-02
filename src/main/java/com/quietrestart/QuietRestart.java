package com.quietrestart;

import com.quietrestart.network.ModNetwork;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.server.ServerLifecycleHooks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(QuietRestart.MOD_ID)
public final class QuietRestart {
    public static final String MOD_ID = "quietrestart";

    public QuietRestart() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, QuietRestartConfig.SPEC);
        ModNetwork.register();
        // Different versions can play together as long as they speak the same network format.
        ModLoadingContext.get().registerExtensionPoint(IExtensionPoint.DisplayTest.class,
                () -> new IExtensionPoint.DisplayTest(() -> ModNetwork.PROTOCOL,
                        (remote, isServer) -> ModNetwork.PROTOCOL.equals(remote)));
        FMLJavaModLoadingContext.get().getModEventBus().addListener((FMLLoadCompleteEvent e) -> Updater.start());
        MinecraftForge.EVENT_BUS.register(this);
        if (FMLEnvironment.dist.isDedicatedServer() && ServerRelaunch.wantsRelay()) {
            ConsoleRelay.install(() -> {
                MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
                if (server != null) server.halt(false); // the panel was closed, so don't linger unseen
            });
        }
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        RestartManager.registerCommands(event.getDispatcher());
        FmCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        RestartManager.resetForServerStart();
        HostRestart.onServerStarted();
        MonthlyPlayers.reset();
        FmLinks.load();
        ChatStore.start(event.getServer());
        WebCertificate.start(event.getServer());
        WebConsole.refresh(event.getServer());
        DiscordBridge.start(event.getServer());
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        WebConsole.stop();
        WebCertificate.stop();
        DiscordBridge.stop();
        ChatStore.stop();
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RestartManager.sendStatusTo(player);
            MonthlyPlayers.saw(player);
            if (HostRestart.wasTurnedOff() && player.hasPermissions(2)) {
                player.sendSystemMessage(RestartMessages.hostDidNotRestart());
            }
            if (Updater.readyVersion() != null && player.server.isDedicatedServer() && player.hasPermissions(2)) {
                player.sendSystemMessage(RestartMessages.updateReady(Updater.readyVersion()));
            }
        }
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null) {
            RestartManager.onPlayerLogout(player.getServer(), player.getUUID());
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ConfigEdits.tick();
            ChatStore.tick();
            RestartManager.tick(event.getServer());
        }
    }
}
