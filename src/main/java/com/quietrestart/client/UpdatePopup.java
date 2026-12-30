package com.quietrestart.client;

import com.quietrestart.Updater;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Slides in once a new version has been downloaded. On the way into the game it has to be accepted,
 * unless this player already restarted for that version and it still didn't load: then something else
 * is wrong, and they must be able to get past it.
 */
public final class UpdatePopup extends Screen {
    private static final int WIDTH = 250, HEIGHT = 128, PAD = 12; // width and rows match SettingsScreen
    private static final float SLIDE_MS = 320f;

    private final Screen behind;
    private final DriftingPixels pixels = new DriftingPixels();
    private final String versions = "Version " + Updater.currentVersion() + "  >  " + Updater.readyVersion();
    private final boolean required;
    private final boolean failedBefore = !isRequired();
    private final long openedAt = Util.getMillis();
    private int px, py;

    static boolean isRequired() {
        GuiStyle.ensureLoaded();
        return !GuiStyle.restartedFor.equals(Updater.readyVersion());
    }

    public UpdatePopup(Screen behind, boolean required) {
        super(Component.literal("QuietRestart update ready"));
        this.behind = behind;
        this.required = required;
    }

    @Override
    protected void init() {
        GuiStyle.ensureLoaded();
        if (behind != null) behind.resize(minecraft, width, height);
        px = (width - WIDTH) / 2;
        py = (height - HEIGHT) / 2;
        int left = px + PAD, inner = WIDTH - PAD * 2, half = (inner - 4) / 2;
        addRenderableWidget(new FlatButton(left, py + 60, inner, 22, Relauncher.canReopen() ? "Restart Minecraft" : "Close Minecraft",
                FlatButton.Style.PRIMARY, b -> {
            GuiStyle.setRestartedFor(Updater.readyVersion());
            Relauncher.restart();
        }));
        addRenderableWidget(new FlatButton(left, py + 88, required ? inner : half, 18, "What's new",
                FlatButton.Style.PLAIN, b -> minecraft.setScreen(new NotesScreen(this))));
        if (required) return;
        addRenderableWidget(new FlatButton(left + inner - half, py + 88, half, 18, failedBefore ? "Continue" : "Back",
                FlatButton.Style.PLAIN, b -> onClose()));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        float t = Math.min(1f, (Util.getMillis() - openedAt) / SLIDE_MS);
        float ease = 1f - (1f - t) * (1f - t) * (1f - t);
        if (behind != null) {
            behind.render(g, -1, -1, partialTick);
        } else {
            renderBackground(g);
        }
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 400f); // above everything the screen behind drew
        g.fill(0, 0, width, height, Math.round(0xB0 * ease) << 24);
        pixels.draw(g, width, height, ease);
        g.pose().translate(0f, (1f - ease) * (height - py), 0f);

        Theme theme = GuiStyle.theme;
        int left = px + PAD;
        GuiStyle.box(g, px, py, WIDTH, HEIGHT, theme.panel, theme.panel, theme.line);
        GuiStyle.header(g, font, left, py + 8);
        g.drawString(font, versions, left, py + 32, GuiStyle.TEXT, false);
        g.drawString(font, failedBefore ? "The update didn't load last time."
                : required ? "Update required" : "Update ready", left, py + 45,
                failedBefore ? GuiStyle.DANGER : theme.accent, false);
        g.drawString(font, Relauncher.canReopen()
                ? "Minecraft closes and opens again." : Relauncher.isModrinth() ? "Then press Play in Modrinth."
                : "Then open it again from your launcher.", left, py + 112, GuiStyle.SUBTEXT, false);
        super.render(g, mouseX, mouseY, partialTick);
        g.pose().popPose();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return !required;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(behind);
    }
}
