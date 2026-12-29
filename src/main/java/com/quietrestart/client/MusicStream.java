package com.quietrestart.client;

import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/**
 * Composes the screen's background music as it plays: a slow four-chord pad, a
 * soft bass and plucked notes picked at random from each chord, with an echo.
 * Original to this mod, endless, and never quite the same twice.
 */
final class MusicStream implements AudioStream {
    static final int RATE = 32_000;
    private static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 2, true, false);
    private static final double TAU = Math.PI * 2;

    private static final int STEP = RATE * 60 / 74 / 2; // an eighth note at 74 bpm
    private static final int STEPS_PER_CHORD = 16;
    private static final int CHORD = STEP * STEPS_PER_CHORD;
    private static final int CROSSFADE = RATE * 3 / 2;
    /** MIDI notes: Fmaj9, Am7, Dm9, Cmaj7. The first is the bass. */
    private static final int[][] CHORDS = {
            {41, 57, 60, 64, 67}, {45, 55, 60, 64, 67}, {38, 57, 60, 64, 65}, {36, 55, 59, 64, 67}};
    private static final int[] ACCENTS = {80, 25, 45, 25, 65, 25, 50, 35}; // chance in % per eighth note
    private static final int VOICES = 8;
    private static final double[] HERTZ = new double[128];

    static {
        for (int midi = 0; midi < HERTZ.length; midi++) HERTZ[midi] = 440.0 * Math.pow(2, (midi - 69) / 12.0);
    }

    private final Random random = new Random();
    private final double[] freq = new double[VOICES], level = new double[VOICES], pan = new double[VOICES];
    private final int[] age = new int[VOICES];
    private final float[] echoL = new float[STEP * 3], echoR = new float[STEP * 3];
    private long position = 0;
    private int nextVoice = 0;

    @Override
    public AudioFormat getFormat() {
        return FORMAT;
    }

    @Override
    public ByteBuffer read(int size) {
        int frames = Math.max(1, size / 4);
        ByteBuffer out = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < frames; i++) next(out);
        return out.flip();
    }

    @Override
    public void close() {}

    private void next(ByteBuffer out) {
        int inChord = (int) (position % CHORD);
        int chord = (int) (position / CHORD % CHORDS.length);
        if (inChord % STEP == 0) pluck(CHORDS[chord], inChord / STEP);

        double t = position / (double) RATE;
        double fadeIn = Math.min(1.0, inChord / (double) CROSSFADE);
        double l = 0, r = 0;
        double now = Math.sin(fadeIn * Math.PI / 2);
        l += pad(CHORDS[chord], t, 0.0) * now;
        r += pad(CHORDS[chord], t, 0.35) * now;
        if (fadeIn < 1.0 && position >= CHORD) {
            int[] before = CHORDS[(chord + CHORDS.length - 1) % CHORDS.length];
            double old = Math.cos(fadeIn * Math.PI / 2);
            l += pad(before, t, 0.0) * old;
            r += pad(before, t, 0.35) * old;
        }

        double dryL = 0, dryR = 0;
        for (int v = 0; v < VOICES; v++) {
            if (level[v] == 0) continue;
            double s = age[v] / (double) RATE;
            double env = Math.min(1.0, s / 0.006) * Math.exp(-s * 2.6);
            double phase = TAU * freq[v] * s;
            double tone = (Math.sin(phase) + 0.28 * Math.sin(2 * phase) * Math.exp(-s * 5)) * env * level[v];
            dryL += tone * (1 - pan[v]);
            dryR += tone * pan[v];
            if (++age[v] > RATE * 3) level[v] = 0;
        }
        int e = (int) (position % echoL.length);
        double wetL = echoL[e], wetR = echoR[e];
        echoL[e] = (float) (dryL + wetR * 0.42); // swapping sides makes the echo bounce
        echoR[e] = (float) (dryR + wetL * 0.42);

        out.putShort(sample(l + dryL + wetL * 0.4));
        out.putShort(sample(r + dryR + wetR * 0.4));
        position++;
    }

    private void pluck(int[] chord, int step) {
        if (random.nextInt(100) >= ACCENTS[step % ACCENTS.length]) return;
        int v = nextVoice;
        nextVoice = (nextVoice + 1) % VOICES;
        int note = chord[1 + random.nextInt(chord.length - 1)] + (random.nextInt(4) == 0 ? 24 : 12);
        freq[v] = hertz(note);
        level[v] = 0.13 + random.nextDouble() * 0.07;
        pan[v] = 0.25 + random.nextDouble() * 0.5;
        age[v] = 0;
    }

    private static double pad(int[] chord, double t, double shift) {
        double sum = 0.17 * Math.sin(TAU * hertz(chord[0]) * t);
        for (int i = 1; i < chord.length; i++) {
            double f = hertz(chord[i]);
            double swell = 0.75 + 0.25 * Math.sin(t * (0.5 + i * 0.13) + shift * 4);
            // Two slightly detuned sines per note give the pad its slow shimmer.
            sum += 0.032 * swell * (Math.sin(TAU * f * t + shift) + Math.sin(TAU * f * 1.0028 * t));
        }
        return sum;
    }

    private static double hertz(int midi) {
        return HERTZ[midi];
    }

    private static short sample(double v) {
        return (short) Math.round(Math.tanh(v) * 32_000); // tanh rounds off peaks instead of clipping
    }
}
