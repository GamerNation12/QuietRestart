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
    private static final int WIDTH = 236, HEIGHT = 128, PAD = 14;
    private static final float SLIDE_MS = 320f;

    private final Screen behind;
    private final DriftingPixels pixels = new DriftingPixels();
    private final String versions = Updater.currentVersion() + "  >  " + Updater.readyVersion();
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
        addRenderableWidget(new FlatButton(left, py + 70, inner, 22, "Restart Minecraft",
                FlatButton.Style.PRIMARY, b -> {
            GuiStyle.setRestartedFor(Updater.readyVersion());
            minecraft.stop();
        }));
        addRenderableWidget(new FlatButton(left, py + 97, required ? inner : half, 18, "What's new",
                FlatButton.Style.PLAIN, b -> Util.getPlatform().openUri(Updater.RELEASE_PAGE)));
        if (required) return;
        addRenderableWidget(new FlatButton(left + inner - half, py + 97, half, 18, failedBefore ? "Continue" : "Back",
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
        GuiStyle.box(g, px, py, WIDTH, HEIGHT, theme.stageTop, theme.panel, theme.accent);
        int left = px + PAD;
        GuiStyle.logo(g, left, py + 13, 32);
        g.drawString(font, failedBefore ? "Update didn't load" : required ? "Update required" : "Update ready", left + 42, py + 15, GuiStyle.TEXT, false);
        g.drawString(font, versions, left + 42, py + 30, theme.accent, false);
        g.drawString(font, failedBefore ? "You restarted, but the old version" : "Minecraft closes. Open it again to", left, py + 49, GuiStyle.SUBTEXT, false);
        g.drawString(font, failedBefore ? "is still running. You can try again." : "play on the new version.", left, py + 59, GuiStyle.SUBTEXT, false);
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
