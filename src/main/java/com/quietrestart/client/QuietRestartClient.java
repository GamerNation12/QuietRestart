package com.quietrestart.client;

import com.quietrestart.QuietRestart;
import com.quietrestart.network.S2CStatusPacket;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class QuietRestartClient {
    public static S2CStatusPacket lastStatus = null;

    private QuietRestartClient() {}

    @SubscribeEvent
    public static void onRegisterGuiOverlays(RegisterGuiOverlaysEvent event) {
        GuiStyle.ensureLoaded();
        event.registerAbove(VanillaGuiOverlay.HOTBAR.id(), "restart_hud", RestartHudOverlay.HUD);
    }

    public static void openScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.setScreen(new QuietRestartScreen());
        }
    }

    public static void applyStatus(S2CStatusPacket status) {
        lastStatus = status;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof QuietRestartScreen screen) {
            screen.onStatusUpdate(status);
        }
    }
}
