package com.quietrestart.client;

import com.quietrestart.QuietRestart;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.valueproviders.ConstantFloat;

import java.util.concurrent.CompletableFuture;

/** Plays {@link MusicStream} while the screen is open. Follows the game's Music volume slider. */
final class ScreenMusic extends AbstractTickableSoundInstance {
    private static final ResourceLocation ID =
            ResourceLocation.fromNamespaceAndPath(QuietRestart.MOD_ID, "screen_music");
    private static final float VOLUME = 0.55f;
    private static final float FADE_IN = VOLUME / 30f; // per tick
    private static final float FADE_OUT = VOLUME / 14f;

    private static ScreenMusic current = null;

    private boolean wanted = true;

    private ScreenMusic() {
        super(SoundEvent.createVariableRangeEvent(ID), SoundSource.MUSIC, SoundInstance.createUnseededRandom());
        volume = 0f;
        relative = true;
        attenuation = Attenuation.NONE;
    }

    /** Starts, or resumes one that is still fading out. */
    static void start() {
        if (!GuiStyle.musicOn()) return;
        Minecraft mc = Minecraft.getInstance();
        if (isPlaying()) {
            current.wanted = true;
            return;
        }
        mc.getMusicManager().stopPlaying();
        current = new ScreenMusic();
        mc.getSoundManager().play(current);
    }

    static void fadeOut() {
        if (current != null) current.wanted = false;
    }

    static boolean isPlaying() {
        return current != null && !current.isStopped()
                && Minecraft.getInstance().getSoundManager().isActive(current);
    }

    @Override
    public void tick() {
        volume = wanted ? Math.min(VOLUME, volume + FADE_IN) : Math.max(0f, volume - FADE_OUT);
        if (!wanted && volume <= 0f) stop();
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }

    /** There is no sound file to look up, so describe the stream directly. */
    @Override
    public WeighedSoundEvents resolve(SoundManager manager) {
        sound = new Sound(ID.toString(), ConstantFloat.of(1f), ConstantFloat.of(1f), 1,
                Sound.Type.FILE, true, false, 16);
        return new WeighedSoundEvents(ID, null);
    }

    @Override
    public CompletableFuture<AudioStream> getStream(SoundBufferLibrary buffers, Sound sound, boolean looping) {
        return CompletableFuture.completedFuture(new MusicStream());
    }
}
