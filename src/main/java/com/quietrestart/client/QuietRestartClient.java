package com.quietrestart.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.quietrestart.QuietRestart;
import com.quietrestart.QuietRestartConfig;
import com.quietrestart.RestartManager;
import com.quietrestart.Updater;
import com.quietrestart.network.S2CDiscordPacket;
import com.quietrestart.network.S2CPickerPacket;
import com.quietrestart.network.S2CSettingsPacket;
import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.client.KeyMapping;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.LongArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class QuietRestartClient {
    static final KeyMapping OPEN_KEY = new KeyMapping("key.quietrestart.open",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.quietrestart");

    static S2CStatusPacket lastStatus = null;
    static long lastStatusAt = 0L;

    private QuietRestartClient() {}

    @SubscribeEvent
    public static void onRegisterGuiOverlays(RegisterGuiOverlaysEvent event) {
        GuiStyle.ensureLoaded();
        event.registerAbove(VanillaGuiOverlay.BOSS_EVENT_PROGRESS.id(), "restart_hud", RestartHudOverlay.HUD);
    }

    /** Turns on the Config button for this mod in Forge's mod list. */
    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((mc, parent) -> new SettingsScreen(parent, false)));
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(OPEN_KEY);
    }

    public static void openScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.setScreen(new QuietRestartScreen());
        }
    }

    private static String updateAskedFor = "";

    /** The server is about to restart for an update, so get it now instead of at the next regular check. */
    private static void updateAlongside(S2CStatusPacket status) {
        String reason = status.reason();
        if (status.restartCountdown() < 0 || reason == null || !reason.startsWith(RestartManager.UPDATE_REASON)
                || reason.equals(updateAskedFor) || Updater.readyVersion() != null
                || !QuietRestartConfig.AUTO_UPDATE.get()) return;
        updateAskedFor = reason;
        Updater.check();
    }

    public static void applySettings(S2CSettingsPacket packet) {
        if (Minecraft.getInstance().screen instanceof SettingsScreen screen) screen.onSettings(packet);
        if (Minecraft.getInstance().screen instanceof FeaturesScreen screen) screen.onSettings(packet);
    }

    public static void applyDiscord(S2CDiscordPacket packet) {
        if (Minecraft.getInstance().screen instanceof DiscordScreen screen) screen.onAnswer(packet);
    }

    public static void applyHttps(com.quietrestart.network.S2CHttpsPacket packet) {
        if (Minecraft.getInstance().screen instanceof HttpsScreen screen) screen.onAnswer(packet);
    }

    public static void applyPeople(com.quietrestart.network.S2CPeoplePacket packet) {
        PingList.onPeople(packet);
    }

    public static void applyReactions(com.quietrestart.network.S2CReactionsPacket packet) {
        ChatActions.onReactions(packet);
    }

    public static void applyEdit(com.quietrestart.network.S2CEditPacket packet) {
        ChatActions.onEdit(packet);
    }

    public static void applyRoom(com.quietrestart.network.S2CRoomPacket packet) {
        ServerRooms.onAnswer(packet);
    }

    public static void applyPicker(S2CPickerPacket packet) {
        ChatPicker.onInfo(packet);
    }

    public static void applyStatus(S2CStatusPacket status) {
        updateAlongside(status);
        playSounds(lastStatus, status);
        lastStatus = status;
        lastStatusAt = System.currentTimeMillis();
        if (Minecraft.getInstance().screen instanceof QuietRestartScreen screen) {
            screen.onStatusUpdate(status);
        }
    }

    /** A chime when a vote opens, a rising note when a restart is set, and ticks for the last 5 seconds. */
    private static void playSounds(S2CStatusPacket before, S2CStatusPacket now) {
        if (before == null || !GuiStyle.sounds) return;
        int cd = now.restartCountdown();
        if (cd >= 0 && before.restartCountdown() < 0) {
            play(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.4f);
        } else if (cd > 0 && cd <= 5 && cd != before.restartCountdown()) {
            play(SoundEvents.NOTE_BLOCK_HAT.value(), 1f);
        } else if (cd < 0 && now.voteSecondsRemaining() > 0 && before.voteSecondsRemaining() == 0) {
            play(SoundEvents.NOTE_BLOCK_CHIME.value(), 1f);
        }
    }

    private static void play(SoundEvent sound, float pitch) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, 0.4f));
    }

    @Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
    static final class GameEvents {
        private static boolean updateShown = false;
        private static boolean popupShown = false;
        private static FlatButton updateButton = null;

        private GameEvents() {}

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            if (updateButton != null) updateButton.visible = Updater.readyVersion() != null;
            // Never over a game in progress: there, a toast says it and the pop-up waits until they leave.
            if (Updater.readyVersion() != null && mc.getOverlay() == null
                    && (mc.screen instanceof TitleScreen || mc.screen instanceof JoinMultiplayerScreen
                    || mc.screen instanceof DisconnectedScreen)) {
                boolean required = UpdatePopup.isRequired();
                if (required || !popupShown) {
                    popupShown = true;
                    mc.setScreen(new UpdatePopup(mc.screen, required));
                }
            }
            if (!updateShown && Updater.readyVersion() != null && mc.level != null) {
                updateShown = true;
                SystemToast.add(mc.getToasts(), SystemToast.SystemToastIds.PERIODIC_NOTIFICATION,
                        Component.literal("QuietRestart " + Updater.readyVersion()),
                        Component.literal("Restart Minecraft to update"));
            }
            while (OPEN_KEY.consumeClick()) {
                if (Minecraft.getInstance().screen == null) openScreen();
            }
        }

        /**
         * A client command, so it opens on every server. Forge sends the rest of /qr to the server.
         */
        @SubscribeEvent
        public static void onRegisterCommands(RegisterClientCommandsEvent event) {
            for (String name : new String[]{"qr", "quietrestart"}) {
                event.getDispatcher().register(Commands.literal(name)
                        .then(Commands.literal("settings").executes(ctx -> open(
                                () -> new SettingsScreen(null, lastStatus != null && lastStatus.isOp()))))
                        .then(Commands.literal("features").executes(ctx -> open(() -> new FeaturesScreen(null))))
                        .then(Commands.literal("dms").executes(ctx -> dms(0L))
                                .then(Commands.argument("person", LongArgumentType.longArg(0L)).executes(ctx -> dms(LongArgumentType.getLong(ctx, "person")))))
                        .then(Commands.literal("changelog").executes(ctx -> open(() -> new NotesScreen(null)))));
            }
        }

        private static int dms(long person) {
            if (!GuiStyle.discordDms) return open(() -> new FeaturesScreen(null));
            Minecraft.getInstance().tell(() -> ChatDms.openWith(person));
            return 1;
        }

        private static int open(java.util.function.Supplier<net.minecraft.client.gui.screens.Screen> screen) {
            Minecraft mc = Minecraft.getInstance();
            mc.tell(() -> mc.setScreen(screen.get())); // the chat screen closes right after the command
            return 1;
        }

        /** Hidden until an update is waiting, which is often a moment after the screen opens. */
        @SubscribeEvent
        public static void onScreenInit(ScreenEvent.Init.Post event) {
            updateButton = null;
            if (!(event.getScreen() instanceof TitleScreen)) return;
            updateButton = new FlatButton(4, 4, 84, 20, "Update ready",
                    FlatButton.Style.PRIMARY, b -> Minecraft.getInstance().setScreen(new UpdatePopup(event.getScreen(), false)));
            updateButton.visible = Updater.readyVersion() != null;
            event.addListener(updateButton);
        }

        @SubscribeEvent
        public static void onBossBar(CustomizeGuiOverlayEvent.BossEventProgress event) {
            RestartHudOverlay.onBossBar(event.getY(), event.getIncrement());
        }

        /** Keeps the game's own music from starting over the screen's. */
        @SubscribeEvent
        public static void onPlaySound(PlaySoundEvent event) {
            if (event.getSound() != null && event.getSound().getSource() == SoundSource.MUSIC
                    && !(event.getSound() instanceof ScreenMusic) && ScreenMusic.isPlaying()) {
                event.setSound(null);
            }
        }

        /** Nothing from the old server may linger on the next one. */
        @SubscribeEvent
        public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
            lastStatus = null;
            RestartHudOverlay.reset();
            SongChat.reset();
            ChatHeads.reset();
            ChatPicker.reset();
            ChatPainter.reset();
        }
    }
}
