package com.quietrestart.client;

import com.quietrestart.QuietRestartConfig;
import com.quietrestart.Updater;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Opened by the Config button in Forge's mod list: update check and this player's settings. */
public final class ModMenuScreen extends Screen {
    private static final int WIDTH = 250, HEIGHT = 158, PAD = 12;

    private final Screen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private FlatButton updateButton, automaticButton, soundButton, musicButton;
    private int px, py;
    private boolean checking = false;
    private String note = "";
    private boolean failed = false;

    public ModMenuScreen(Screen parent) {
        super(Component.literal("QuietRestart"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        GuiStyle.ensureLoaded();
        px = (width - WIDTH) / 2;
        py = Math.max(2, (height - HEIGHT) / 2);
        int left = px + PAD, right = px + WIDTH - PAD, inner = right - left, half = (inner - 4) / 2;

        updateButton = addRenderableWidget(new FlatButton(left, py + 60, inner, 22, "",
                FlatButton.Style.PRIMARY, b -> pressUpdate()));
        automaticButton = addRenderableWidget(new FlatButton(left, py + 88, inner, 18, "",
                FlatButton.Style.PLAIN, b -> {
            QuietRestartConfig.AUTO_UPDATE.set(!QuietRestartConfig.AUTO_UPDATE.get());
            QuietRestartConfig.AUTO_UPDATE.save();
            refresh();
        }));
        soundButton = addRenderableWidget(new FlatButton(left, py + 110, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setSounds(!GuiStyle.sounds);
            refresh();
        }));
        musicButton = addRenderableWidget(new FlatButton(right - half, py + 110, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setMusic(!GuiStyle.music);
            refresh();
        }));
        Theme[] themes = Theme.values();
        for (int i = 0; i < themes.length; i++) {
            addRenderableWidget(new ThemeSwatch(right - (themes.length - i) * 15 + 2, py + 135, 13, themes[i]));
        }
        addRenderableWidget(new FlatButton(right - 14, py + 9, 14, 14, "Close",
                FlatButton.Style.CLOSE, b -> onClose()));
        refresh();
    }

    private void pressUpdate() {
        if (Updater.readyVersion() != null) {
            minecraft.setScreen(new UpdatePopup(this, false));
            return;
        }
        checking = true;
        refresh();
        Updater.check().whenCompleteAsync((result, error) -> {
            checking = false;
            failed = error != null || result.outcome() == Updater.Outcome.FAILED;
            note = failed ? "Could not check: " + (error != null ? "unexpected error" : result.detail())
                    : result.outcome() == Updater.Outcome.UP_TO_DATE ? "You have the newest version." : "";
            refresh();
            if (Updater.readyVersion() != null && minecraft.screen == this) minecraft.setScreen(new UpdatePopup(this, false));
        }, minecraft);
    }

    @Override
    public void tick() {
        refresh(); // the background check can finish while this is open
    }

    private void refresh() {
        boolean ready = Updater.readyVersion() != null;
        if (checking) {
            updateButton.set("Checking GitHub...", FlatButton.Style.PRIMARY, false);
        } else {
            updateButton.set(ready ? "Restart to update" : "Check for updates", FlatButton.Style.PRIMARY, true);
        }
        automaticButton.set("Update automatically: " + onOff(QuietRestartConfig.AUTO_UPDATE.get()),
                FlatButton.Style.PLAIN, true);
        soundButton.set("Sounds: " + onOff(GuiStyle.sounds), FlatButton.Style.PLAIN, true);
        musicButton.set("Music: " + onOff(GuiStyle.music), FlatButton.Style.PLAIN, true);
    }

    private static String onOff(boolean on) {
        return on ? "On" : "Off";
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        pixels.draw(g, width, height, 1f);
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + WIDTH - PAD;
        GuiStyle.box(g, px, py, WIDTH, HEIGHT, t.panel, t.panel, t.line);
        GuiStyle.logo(g, left, py + 8, 16);
        g.drawString(font, "QuietRestart", left + 22, py + 12, GuiStyle.TEXT, false);
        g.drawString(font, "by GamerNation12", left + 26 + font.width("QuietRestart"), py + 12, GuiStyle.SUBTEXT, false);

        g.drawString(font, "Version " + Updater.currentVersion(), left, py + 32, GuiStyle.TEXT, false);
        String ready = Updater.readyVersion();
        String line = checking ? "" : ready != null ? "Version " + ready + " is downloaded." : note;
        int color = ready != null ? t.accent : failed ? GuiStyle.DANGER : GuiStyle.SUBTEXT;
        g.drawString(font, GuiStyle.ellipsize(font, line, right - left), left, py + 45, color, false);
        g.drawString(font, "Theme", left, py + 138, GuiStyle.SUBTEXT, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
