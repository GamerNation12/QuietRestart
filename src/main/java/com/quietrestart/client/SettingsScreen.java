package com.quietrestart.client;

import com.quietrestart.QuietRestartConfig;
import com.quietrestart.ServerSetting;
import com.quietrestart.Updater;
import com.quietrestart.network.C2SActionPacket;
import com.quietrestart.network.C2SSettingsPacket;
import com.quietrestart.network.C2SWebTokenPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CSettingsPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * All settings in one place. "My game" holds the update check and this player's own settings. "Server"
 * and "Web" let operators edit the server's config file, where nothing changes until they press Save.
 */
public final class SettingsScreen extends Screen {
    private static final int WIDTH = 250, PAD = 12, TABS = 22, TOP = 48, ROW = 16, CONTROL = 84;
    private static final int GAME_HEIGHT = 158; // without tabs
    private static final int HEIGHT = TOP + ROW * (int) Arrays.stream(ServerSetting.values()).filter(s -> !s.isWeb()).count() + 28;
    private static final int WEB_ROW = 22, FIELD = 124;
    private static final long NO_REPLY_MS = 4_000L;

    private enum Tab { GAME, SERVER, WEB }

    private final Screen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private final Map<ServerSetting, Integer> saved = new EnumMap<>(ServerSetting.class);
    private final Map<ServerSetting, Integer> edited = new EnumMap<>(ServerSetting.class);
    private final List<Runnable> refreshers = new ArrayList<>();
    private FlatButton saveButton; // only on the operator tabs
    private EditBox portBox, tokenBox; // only on the web tab
    private FlatButton removeButton;
    private String portText = "", tokenText = "";
    private boolean removeToken = false;
    private int tokenState = 0;
    private FlatButton updateButton, automaticButton, soundButton, musicButton; // only on the other one
    private Tab tab;
    private boolean hasTabs;
    private boolean checking = false, failed = false;
    private String updateNote = "";
    private int px, py, panelH, gameY;
    private long askedAt = 0L;
    private boolean askedStatus = false;
    private boolean waiting = false, saving = false, denied = false;
    private String note = "";

    public SettingsScreen(Screen parent, boolean serverTab) {
        super(Component.literal("QuietRestart settings"));
        this.parent = parent;
        this.tab = serverTab ? Tab.SERVER : Tab.GAME;
    }

    /** Whether this player may change the server they are on. */
    private static boolean operator() {
        return QuietRestartClient.lastStatus != null && QuietRestartClient.lastStatus.isOp();
    }

    @Override
    protected void init() {
        GuiStyle.ensureLoaded();
        hasTabs = operator();
        if (!hasTabs) tab = Tab.GAME;
        panelH = hasTabs ? HEIGHT : GAME_HEIGHT;
        px = (width - WIDTH) / 2;
        py = Math.max(2, (height - panelH) / 2);
        gameY = py + (hasTabs ? TABS : 0);
        int left = px + PAD, right = px + WIDTH - PAD, half = (right - left - 4) / 2;
        refreshers.clear();
        saveButton = updateButton = automaticButton = soundButton = musicButton = removeButton = null;
        portBox = tokenBox = null;

        if (hasTabs) {
            int third = (right - left - 8) / 3;
            addTab("My game", Tab.GAME, left, third);
            addTab("Server", Tab.SERVER, left + third + 4, third);
            addTab("Web", Tab.WEB, right - third, third);
        }
        if (tab != Tab.GAME) initServer(left, right);
        else initGame(left, right, half);
        addRenderableWidget(new FlatButton(right - 14, py + 9, 14, 14, "Close",
                FlatButton.Style.CLOSE, b -> onClose()));
        refresh();
        if (QuietRestartClient.lastStatus == null && !askedStatus && minecraft.getConnection() != null) {
            askedStatus = true; // it says whether this player is an operator
            ModNetwork.CHANNEL.sendToServer(new C2SActionPacket(C2SActionPacket.Action.REQUEST_STATUS));
        }
    }

    private void addTab(String label, Tab which, int x, int w) {
        addRenderableWidget(new FlatButton(x, py + 28, w, 16, label,
                tab == which ? FlatButton.Style.PRIMARY : FlatButton.Style.PLAIN, b -> {
            if (tab == which) return;
            tab = which;
            rebuildWidgets();
        }));
    }

    private void initServer(int left, int right) {
        if (tab == Tab.WEB) {
            if (hasWeb()) initWeb(right);
        } else {
            int y = py + TOP;
            for (ServerSetting s : ServerSetting.values()) {
                if (s.isWeb()) continue;
                if (saved.containsKey(s)) addControl(s, right - CONTROL, y);
                y += ROW;
            }
        }
        saveButton = addRenderableWidget(new FlatButton(left, py + HEIGHT - 26, right - left, 18, "",
                FlatButton.Style.PRIMARY, b -> save()));
        if (askedAt == 0L) ask(Map.of());
    }

    private boolean hasWeb() {
        return saved.containsKey(ServerSetting.WEB_ENABLED) && saved.containsKey(ServerSetting.WEB_PORT);
    }

    private void initWeb(int right) {
        int y = py + TOP;
        addControl(ServerSetting.WEB_ENABLED, right - CONTROL, y);
        portBox = addField(right - CONTROL, y + WEB_ROW, CONTROL, 5, "Port", portText);
        portBox.setFilter(text -> text.chars().allMatch(c -> c >= '0' && c <= '9'));
        portBox.setResponder(text -> {
            portText = text;
            edit(ServerSetting.WEB_PORT, portValid() ? Integer.parseInt(text) : saved.get(ServerSetting.WEB_PORT));
        });
        tokenBox = addField(right - FIELD, y + WEB_ROW * 2, FIELD, C2SWebTokenPacket.MAX, "Admin token", tokenText);
        tokenBox.setResponder(text -> {
            tokenText = text;
            if (!text.isEmpty()) removeToken = false;
            note = "";
            refresh();
        });
        if (tokenState == 1) {
            removeButton = addRenderableWidget(new FlatButton(right - FIELD, y + WEB_ROW * 3, FIELD, 15, "",
                    FlatButton.Style.PLAIN, b -> {
                removeToken = !removeToken;
                if (removeToken) tokenBox.setValue("");
                note = "";
                refresh();
            }));
        }
    }

    private EditBox addField(int x, int y, int w, int max, String name, String value) {
        EditBox box = new EditBox(font, x + 1, y, w - 2, 15, Component.literal(name));
        box.setMaxLength(max);
        box.setValue(value);
        return addRenderableWidget(box);
    }

    private boolean portValid() {
        if (portText.isEmpty()) return false;
        int port = Integer.parseInt(portText);
        return port >= 1 && port <= 65535;
    }

    /** What stops the web settings from being saved, or null. */
    private String webProblem() {
        if (!hasWeb()) return null;
        if (!portValid()) return "Port must be 1 to 65535";
        if (tokenText.isEmpty() || C2SWebTokenPacket.isValid(tokenText)) return null;
        return tokenText.length() < C2SWebTokenPacket.MIN ? "Token needs " + C2SWebTokenPacket.MIN + " characters or more"
                : "Token can't have spaces or accents";
    }

    private void initGame(int left, int right, int half) {
        int inner = right - left;
        addRenderableWidget(new FlatButton(right - 72, gameY + 28, 72, 16, "What's new",
                FlatButton.Style.PLAIN, b -> minecraft.setScreen(new NotesScreen(this))));
        updateButton = addRenderableWidget(new FlatButton(left, gameY + 60, inner, 22, "",
                FlatButton.Style.PRIMARY, b -> pressUpdate()));
        automaticButton = addRenderableWidget(new FlatButton(left, gameY + 88, inner, 18, "",
                FlatButton.Style.PLAIN, b -> {
            QuietRestartConfig.AUTO_UPDATE.set(!QuietRestartConfig.AUTO_UPDATE.get());
            QuietRestartConfig.AUTO_UPDATE.save();
            refresh();
        }));
        soundButton = addRenderableWidget(new FlatButton(left, gameY + 110, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setSounds(!GuiStyle.sounds);
            refresh();
        }));
        musicButton = addRenderableWidget(new FlatButton(right - half, gameY + 110, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setMusic(!GuiStyle.music);
            refresh();
        }));
        Theme[] themes = Theme.values();
        for (int i = 0; i < themes.length; i++) {
            addRenderableWidget(new ThemeSwatch(right - (themes.length - i) * 15 + 2, gameY + 135, 13, themes[i]));
        }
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
            updateNote = failed ? "Could not check: " + (error != null ? "unexpected error" : result.detail())
                    : result.outcome() == Updater.Outcome.UP_TO_DATE ? "You have the newest version." : "";
            refresh();
            if (Updater.readyVersion() != null && minecraft.screen == this) minecraft.setScreen(new UpdatePopup(this, false));
        }, minecraft);
    }

    private void addControl(ServerSetting s, int x, int y) {
        if (s.kind == ServerSetting.Kind.SWITCH) {
            FlatButton b = addRenderableWidget(new FlatButton(x, y, CONTROL, 15, "", FlatButton.Style.PLAIN,
                    button -> edit(s, edited.get(s) == 0 ? 1 : 0)));
            refreshers.add(() -> b.set(s.format(edited.get(s)), FlatButton.Style.PLAIN, usable(s)));
            return;
        }
        FlatButton less = addRenderableWidget(new FlatButton(x, y, 16, 15, "-", FlatButton.Style.PLAIN,
                b -> edit(s, s.step(edited.get(s), false))));
        FlatButton more = addRenderableWidget(new FlatButton(x + CONTROL - 16, y, 16, 15, "+", FlatButton.Style.PLAIN,
                b -> edit(s, s.step(edited.get(s), true))));
        refreshers.add(() -> {
            int v = edited.get(s);
            less.active = usable(s) && s.step(v, false) != v;
            more.active = usable(s) && s.step(v, true) != v;
        });
    }

    /** The details of empty-server restarts do nothing while those are off. */
    private boolean usable(ServerSetting s) {
        boolean detail = s == ServerSetting.EMPTY_AFTER || s == ServerSetting.EMPTY_NEEDS_VISIT;
        return !saving && !(detail && edited.getOrDefault(ServerSetting.EMPTY_RESTART, 1) == 0);
    }

    private void edit(ServerSetting s, int value) {
        edited.put(s, value);
        note = "";
        refresh();
    }

    private Map<String, Integer> changes() {
        Map<String, Integer> out = new HashMap<>();
        edited.forEach((s, v) -> {
            if (!v.equals(saved.get(s))) out.put(s.name(), v);
        });
        return out;
    }

    private void save() {
        saving = true;
        if (removeToken || !tokenText.isEmpty()) {
            ModNetwork.CHANNEL.sendToServer(new C2SWebTokenPacket(removeToken ? "" : tokenText));
        }
        ask(changes());
        refresh();
    }

    private void ask(Map<String, Integer> changes) {
        if (minecraft == null || minecraft.getConnection() == null) return;
        askedAt = System.currentTimeMillis();
        waiting = true;
        ModNetwork.CHANNEL.sendToServer(new C2SSettingsPacket(changes));
    }

    void onSettings(S2CSettingsPacket packet) {
        note = saving && packet.allowed() ? "Saved" : "";
        waiting = false;
        saving = false;
        denied = !packet.allowed();
        saved.clear();
        for (ServerSetting s : ServerSetting.values()) {
            Integer value = packet.values().get(s.name());
            if (value != null) saved.put(s, value);
        }
        edited.clear();
        edited.putAll(saved);
        portText = hasWeb() ? saved.get(ServerSetting.WEB_PORT).toString() : "";
        tokenText = "";
        removeToken = false;
        tokenState = packet.values().getOrDefault(S2CSettingsPacket.TOKEN_STATE, 0);
        Integer badPort = packet.values().get(S2CSettingsPacket.BAD_PORT);
        if (badPort != null) note = "Port " + badPort + " is not available";
        rebuildWidgets();
    }

    @Override
    public void tick() {
        if (waiting && System.currentTimeMillis() - askedAt > NO_REPLY_MS) {
            waiting = false;
            note = saving ? "No answer. Try again" : "This server needs QuietRestart 1.5.9 or newer.";
            saving = false;
        }
        if (portBox != null) portBox.tick(); // blinks the cursor
        if (tokenBox != null) tokenBox.tick();
        if (operator() != hasTabs) rebuildWidgets();
        else refresh(); // the background update check can finish while this is open
    }

    private void refresh() {
        if (saveButton != null) {
            refreshers.forEach(Runnable::run);
            boolean dirty = !changes().isEmpty() || removeToken || !tokenText.isEmpty();
            String problem = webProblem();
            saveButton.set(saving ? "Saving..." : problem != null ? problem
                            : saved.isEmpty() || note.isEmpty() ? "Save changes" : note,
                    FlatButton.Style.PRIMARY, dirty && !saving && problem == null);
        }
        if (tokenBox != null) {
            portBox.setEditable(!saving);
            tokenBox.setEditable(!saving);
            tokenBox.setHint(Component.literal(removeToken ? "Will be removed" : tokenState == 1 ? "Set. Type a new one"
                    : tokenState == 2 ? "Set by the host" : "Not set"));
        }
        if (removeButton != null) {
            removeButton.set(removeToken ? "Keep token" : "Remove token", FlatButton.Style.PLAIN, !saving);
        }
        if (updateButton == null) return;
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
    public boolean isPauseScreen() {
        return false; // a paused single-player world would never answer
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        pixels.draw(g, width, height, 1f);
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + WIDTH - PAD;
        GuiStyle.box(g, px, py, WIDTH, panelH, t.panel, t.panel, t.line);
        GuiStyle.header(g, font, left, py + 8);
        ServerSetting hovered = null;
        if (tab == Tab.WEB) hovered = drawWeb(g, left, right, mouseX, mouseY);
        else if (tab == Tab.SERVER) hovered = drawServer(g, left, right, mouseX, mouseY);
        else drawGame(g, left, right);
        super.render(g, mouseX, mouseY, partialTick);
        if (hovered != null) {
            g.renderTooltip(font, font.split(Component.literal(hovered.description), 190), mouseX, mouseY);
        }
    }

    private void drawGame(GuiGraphics g, int left, int right) {
        Theme t = GuiStyle.theme;
        g.drawString(font, "Version " + Updater.currentVersion(), left, gameY + 32, GuiStyle.TEXT, false);
        String ready = Updater.readyVersion();
        String line = checking ? "" : ready != null ? "Version " + ready + " is downloaded." : updateNote;
        int color = ready != null ? t.accent : failed ? GuiStyle.DANGER : GuiStyle.SUBTEXT;
        g.drawString(font, GuiStyle.ellipsize(font, line, right - left), left, gameY + 45, color, false);
        g.drawString(font, "Theme", left, gameY + 138, GuiStyle.SUBTEXT, false);
    }

    private ServerSetting drawWeb(GuiGraphics g, int left, int right, int mouseX, int mouseY) {
        if (saved.isEmpty()) return drawServer(g, left, right, mouseX, mouseY); // says why
        if (!hasWeb()) {
            drawLines(g, minecraft.hasSingleplayerServer() ? "The web console only runs on dedicated servers."
                    : "This server needs QuietRestart 1.5.11 or newer to change its web console here.", left, right, py + HEIGHT / 2 - 16);
            return null;
        }
        Theme t = GuiStyle.theme;
        int y = py + TOP;
        boolean port = !edited.get(ServerSetting.WEB_PORT).equals(saved.get(ServerSetting.WEB_PORT));
        boolean on = !edited.get(ServerSetting.WEB_ENABLED).equals(saved.get(ServerSetting.WEB_ENABLED));
        g.drawString(font, ServerSetting.WEB_ENABLED.label, left, y + 4, on ? t.accent : GuiStyle.TEXT, false);
        g.drawString(font, ServerSetting.WEB_PORT.label, left, y + WEB_ROW + 4,
                !portValid() ? GuiStyle.DANGER : port ? t.accent : GuiStyle.TEXT, false);
        g.drawString(font, "Admin token", left, y + WEB_ROW * 2 + 4,
                removeToken || !tokenText.isEmpty() ? t.accent : GuiStyle.TEXT, false);
        drawLines(g, "Open http://your-server:" + saved.get(ServerSetting.WEB_PORT)
                + " in a browser. The admin token lets that page schedule and cancel restarts."
                + "\n\nIf it doesn't open, add the port in your host's panel and restart from there.", left, right, y + WEB_ROW * 4 + 6);
        if (mouseX < left || mouseX >= right - FIELD) return null;
        if (mouseY >= y && mouseY < y + WEB_ROW) return ServerSetting.WEB_ENABLED;
        return mouseY >= y + WEB_ROW && mouseY < y + WEB_ROW * 2 ? ServerSetting.WEB_PORT : null;
    }

    private void drawLines(GuiGraphics g, String text, int left, int right, int y) {
        for (var line : font.split(Component.literal(text), right - left)) {
            g.drawString(font, line, left, y, GuiStyle.SUBTEXT, false);
            y += 11;
        }
    }

    /** Returns the setting whose name the mouse is on, or null. */
    private ServerSetting drawServer(GuiGraphics g, int left, int right, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        ServerSetting hovered = null;
        if (saved.isEmpty()) {
            String line = waiting ? "Asking the server..." : denied ? "Only operators can change these." : note;
            g.drawString(font, line, px + (WIDTH - font.width(line)) / 2, py + HEIGHT / 2 - 12, GuiStyle.SUBTEXT, false);
        } else {
            int y = py + TOP;
            for (ServerSetting s : ServerSetting.values()) {
                if (s.isWeb()) continue;
                if (saved.containsKey(s)) {
                    boolean changed = !edited.get(s).equals(saved.get(s));
                    int color = !usable(s) ? GuiStyle.DISABLED_TEXT : changed ? t.accent : GuiStyle.TEXT;
                    g.drawString(font, s.label, left, y + 4, color, false);
                    if (s.kind != ServerSetting.Kind.SWITCH) {
                        String value = s.format(edited.get(s));
                        g.drawString(font, value, right - (CONTROL + font.width(value)) / 2, y + 4, color, false);
                    }
                    if (mouseX >= left && mouseX < right - CONTROL && mouseY >= y && mouseY < y + ROW) hovered = s;
                }
                y += ROW;
            }
        }
        return hovered;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
