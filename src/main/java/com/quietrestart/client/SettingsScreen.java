package com.quietrestart.client;

import com.quietrestart.QuietRestartConfig;
import com.quietrestart.ServerSetting;
import com.quietrestart.Updater;
import com.quietrestart.network.C2SActionPacket;
import com.quietrestart.network.C2SSettingsPacket;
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
 * All settings in one place. "My game" holds the update check and this player's own settings. "Server",
 * "Web" and "Discord" let operators edit the server's config file, where nothing changes until they press Save.
 */
public final class SettingsScreen extends Screen {
    private static final int WIDTH = 250, PAD = 12, TABS = 22, TOP = 47, ROW = 14, CONTROL = 84;
    private static final int GAME_HEIGHT = 202; // without tabs
    private static final int HEIGHT = TOP + ROW * (int) Arrays.stream(ServerSetting.values()).filter(SettingsScreen::onServerTab).count() + 24;
    private static final int WEB_ROW = 22, DISCORD_ROW = 16;
    private static final long NO_REPLY_MS = 4_000L;

    private enum Tab { GAME, SERVER, WEB, DISCORD }

    private final Screen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private final Map<ServerSetting, Integer> saved = new EnumMap<>(ServerSetting.class);
    private final Map<ServerSetting, Integer> edited = new EnumMap<>(ServerSetting.class);
    private final List<Runnable> refreshers = new ArrayList<>();
    private FlatButton saveButton; // only on the operator tabs
    private EditBox portBox; // only on the web tab
    private String portText = "";
    private FlatButton updateButton, automaticButton, channelButton, soundButton, musicButton, headsButton, picturesButton, barButton; // only on the other one
    private Tab tab;
    private boolean hasTabs;
    private boolean checking = false, failed = false;
    private String updateNote = "";
    private int px, py, panelH, gameY;
    private long askedAt = 0L;
    private boolean askedStatus = false;
    private boolean waiting = false, saving = false, denied = false;
    private String note = "";
    private int discord = S2CSettingsPacket.DISCORD_NO_TOKEN;
    private Integer https; // null when the server is too old for it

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
        py = Math.max(0, (height - panelH) / 2);
        gameY = py + (hasTabs ? TABS : 0);
        int left = px + PAD, right = px + WIDTH - PAD, half = (right - left - 4) / 2;
        refreshers.clear();
        saveButton = updateButton = automaticButton = channelButton = soundButton = musicButton = headsButton = picturesButton = barButton = null;
        portBox = null;

        if (hasTabs) {
            Tab[] tabs = hasDiscord() ? Tab.values() : new Tab[]{Tab.GAME, Tab.SERVER, Tab.WEB};
            int w = (right - left - 4 * (tabs.length - 1)) / tabs.length;
            for (Tab t : tabs) {
                addTab(switch (t) {
                    case GAME -> "My game";
                    case SERVER -> "Server";
                    case WEB -> "Web";
                    case DISCORD -> "Discord";
                }, t, t == tabs[tabs.length - 1] ? right - w : left + t.ordinal() * (w + 4), w);
            }
            if (askedAt == 0L) ask(Map.of()); // the answer also decides which tabs there are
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
            if (hasWeb()) initWeb(left, right);
        } else if (tab == Tab.DISCORD) {
            int y = py + TOP;
            for (ServerSetting s : ServerSetting.values()) {
                if (!s.isDiscord() || s.isFeature()) continue;
                addControl(s, right - CONTROL, y);
                y += DISCORD_ROW;
            }
            addRenderableWidget(new FlatButton(left, y + 34, right - left, 18,
                    "Bot and channel", FlatButton.Style.PLAIN,
                    b -> minecraft.setScreen(new DiscordScreen(this))));
        } else {
            int y = py + TOP;
            for (ServerSetting s : ServerSetting.values()) {
                if (!onServerTab(s)) continue;
                if (saved.containsKey(s)) addControl(s, right - CONTROL, y);
                y += ROW;
            }
        }
        saveButton = addRenderableWidget(new FlatButton(left, py + HEIGHT - 22, right - left, 18, "",
                FlatButton.Style.PRIMARY, b -> save()));
    }

    void setHttps(boolean on) {
        https = on ? 1 : 0;
    }

    void setDiscord(int state) {
        discord = state;
    }

    private static boolean onServerTab(ServerSetting s) {
        return !s.isWeb() && !s.isDiscord() && !s.isFeature();
    }

    /** The server only sends these to the player who manages the bot. */
    private boolean hasDiscord() {
        return saved.containsKey(ServerSetting.DISCORD_CHAT);
    }

    private boolean hasWeb() {
        return saved.containsKey(ServerSetting.WEB_ENABLED) && saved.containsKey(ServerSetting.WEB_PORT);
    }

    /** Servers before 1.5.14 have no web chat. */
    private boolean hasChat() {
        return saved.containsKey(ServerSetting.WEB_CHAT);
    }

    /** Or 1.5.15 no web commands. */
    private boolean hasCommands() {
        return saved.containsKey(ServerSetting.WEB_COMMANDS);
    }

    private int portY() {
        return py + TOP + WEB_ROW * (1 + (hasChat() ? 1 : 0) + (hasCommands() ? 1 : 0));
    }

    private void initWeb(int left, int right) {
        addControl(ServerSetting.WEB_ENABLED, right - CONTROL, py + TOP);
        if (hasChat()) addControl(ServerSetting.WEB_CHAT, right - CONTROL, py + TOP + WEB_ROW);
        if (hasCommands()) addControl(ServerSetting.WEB_COMMANDS, right - CONTROL, py + TOP + WEB_ROW * 2);
        portBox = new EditBox(font, right - CONTROL + 1, portY(), CONTROL - 2, 15, Component.literal("Port"));
        portBox.setMaxLength(5);
        portBox.setValue(portText);
        addRenderableWidget(portBox);
        portBox.setFilter(text -> text.chars().allMatch(c -> c >= '0' && c <= '9'));
        portBox.setResponder(text -> {
            portText = text;
            edit(ServerSetting.WEB_PORT, portValid() ? Integer.parseInt(text) : saved.get(ServerSetting.WEB_PORT));
        });
        if (https != null) addRenderableWidget(new FlatButton(left, py + HEIGHT - 48, right - left, 18,
                https == 1 ? "Secure with https: On" : "Secure with https: Off", FlatButton.Style.PLAIN, b -> minecraft.setScreen(new HttpsScreen(this))));
    }

    private boolean portValid() {
        if (portText.isEmpty()) return false;
        int port = Integer.parseInt(portText);
        return port >= 1 && port <= 65535;
    }

    /** What stops the web settings from being saved, or null. */
    private String webProblem() {
        return hasWeb() && !portValid() ? "Port must be 1 to 65535" : null;
    }

    private void initGame(int left, int right, int half) {
        int inner = right - left;
        addRenderableWidget(new FlatButton(right - 72, gameY + 28, 72, 16, "What's new",
                FlatButton.Style.PLAIN, b -> minecraft.setScreen(new NotesScreen(this))));
        updateButton = addRenderableWidget(new FlatButton(left, gameY + 60, inner, 22, "",
                FlatButton.Style.PRIMARY, b -> pressUpdate()));
        automaticButton = addRenderableWidget(new FlatButton(left, gameY + 88, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            QuietRestartConfig.AUTO_UPDATE.set(!QuietRestartConfig.AUTO_UPDATE.get());
            QuietRestartConfig.AUTO_UPDATE.save();
            refresh();
        }));
        channelButton = addRenderableWidget(new FlatButton(right - half, gameY + 88, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            QuietRestartConfig.BETA_UPDATES.set(!QuietRestartConfig.BETA_UPDATES.get());
            QuietRestartConfig.BETA_UPDATES.save();
            failed = false;
            updateNote = QuietRestartConfig.BETA_UPDATES.get() ? "Test versions can have bugs." : "Only finished versions.";
            refresh();
        }));
        soundButton = addRenderableWidget(new FlatButton(left, gameY + 110, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setSounds(!GuiStyle.sounds);
            refresh();
        }));
        musicButton = addRenderableWidget(new FlatButton(right - half, gameY + 110, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.toggleMusic();
            refresh();
        }));
        headsButton = addRenderableWidget(new FlatButton(left, gameY + 132, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setChatHeads(!GuiStyle.headsWanted());
            refresh();
        }));
        picturesButton = addRenderableWidget(new FlatButton(right - half, gameY + 132, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setPictures(!GuiStyle.picturesWanted());
            refresh();
        }));
        barButton = addRenderableWidget(new FlatButton(left, gameY + 154, half, 18, "",
                FlatButton.Style.PLAIN, b -> {
            GuiStyle.setBar(!GuiStyle.bar);
            refresh();
        }));
        addRenderableWidget(new FlatButton(left, gameY + 176, inner, 18, "Choose features",
                FlatButton.Style.PLAIN, b -> minecraft.setScreen(new FeaturesScreen(this))));
        Theme[] themes = Theme.values();
        for (int i = 0; i < themes.length; i++) {
            addRenderableWidget(new ThemeSwatch(right - (themes.length - i) * 15 + 2, gameY + 156, 13, themes[i]));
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
                    : result.outcome() == Updater.Outcome.UP_TO_DATE ? Updater.upToDate() : "";
            refresh();
            if (Updater.readyVersion() != null && minecraft.screen == this) minecraft.setScreen(new UpdatePopup(this, false));
        }, minecraft);
    }

    private void addControl(ServerSetting s, int x, int y) {
        if (s.kind == ServerSetting.Kind.SWITCH) {
            FlatButton b = addRenderableWidget(new FlatButton(x, y, CONTROL, controlHeight(), "", FlatButton.Style.PLAIN,
                    button -> edit(s, edited.get(s) == 0 ? 1 : 0)));
            refreshers.add(() -> b.set(s.format(edited.get(s)), FlatButton.Style.PLAIN, usable(s)));
            return;
        }
        FlatButton less = addRenderableWidget(new FlatButton(x, y, 16, controlHeight(), "-", FlatButton.Style.PLAIN,
                b -> edit(s, s.step(edited.get(s), false))));
        FlatButton more = addRenderableWidget(new FlatButton(x + CONTROL - 16, y, 16, controlHeight(), "+", FlatButton.Style.PLAIN,
                b -> edit(s, s.step(edited.get(s), true))));
        refreshers.add(() -> {
            int v = edited.get(s);
            less.active = usable(s) && s.step(v, false) != v;
            more.active = usable(s) && s.step(v, true) != v;
        });
    }

    /** The server's own tab has the most rows. */
    private int controlHeight() {
        return tab == Tab.SERVER ? ROW - 1 : 15;
    }

    /** The details of empty-server restarts do nothing while those are off. */
    private boolean usable(ServerSetting s) {
        boolean detail = s == ServerSetting.EMPTY_AFTER || s == ServerSetting.EMPTY_NEEDS_VISIT;
        boolean off = s == ServerSetting.CHAT_HISTORY && saved.getOrDefault(ServerSetting.CHAT_FEATURES, 1) == 0
                || s.isDiscord() && saved.getOrDefault(ServerSetting.DISCORD_BOT, 1) == 0;
        return !saving && !off && !(detail && edited.getOrDefault(ServerSetting.EMPTY_RESTART, 1) == 0);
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
        Integer badPort = packet.values().get(S2CSettingsPacket.BAD_PORT);
        if (badPort != null) note = "Port " + badPort + " is not available";
        https = packet.values().get(S2CSettingsPacket.HTTPS);
        discord = packet.values().getOrDefault(S2CSettingsPacket.DISCORD, S2CSettingsPacket.DISCORD_NO_TOKEN);
        if (tab == Tab.DISCORD && !hasDiscord()) tab = Tab.SERVER;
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
        if (operator() != hasTabs) rebuildWidgets();
        else refresh(); // the background update check can finish while this is open
    }

    private void refresh() {
        if (saveButton != null) {
            refreshers.forEach(Runnable::run);
            boolean dirty = !changes().isEmpty();
            String problem = webProblem();
            saveButton.set(saving ? "Saving..." : problem != null ? problem
                            : saved.isEmpty() || note.isEmpty() ? "Save changes" : note,
                    FlatButton.Style.PRIMARY, dirty && !saving && problem == null);
        }
        if (portBox != null) portBox.setEditable(!saving);
        if (updateButton == null) return;
        boolean ready = Updater.readyVersion() != null;
        if (checking) {
            updateButton.set("Checking GitHub...", FlatButton.Style.PRIMARY, false);
        } else {
            updateButton.set(ready ? "Restart to update" : "Check for updates", FlatButton.Style.PRIMARY, true);
        }
        automaticButton.set("Auto-update: " + onOff(QuietRestartConfig.AUTO_UPDATE.get()),
                FlatButton.Style.PLAIN, true);
        channelButton.set("Channel: " + (QuietRestartConfig.BETA_UPDATES.get() ? "Beta" : "Stable"), FlatButton.Style.PLAIN, !checking);
        soundButton.set("Sounds: " + onOff(GuiStyle.sounds), FlatButton.Style.PLAIN, true);
        headsButton.set("Chat heads: " + onOff(GuiStyle.headsWanted()), FlatButton.Style.PLAIN, GuiStyle.chatFeatures);
        picturesButton.set("Chat pictures: " + onOff(GuiStyle.picturesWanted()), FlatButton.Style.PLAIN, GuiStyle.chatFeatures);
        barButton.set("Restart bar: " + onOff(GuiStyle.bar), FlatButton.Style.PLAIN, true);
        musicButton.set("Music: " + onOff(GuiStyle.musicOn()), FlatButton.Style.PLAIN, true);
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
        else if (tab == Tab.DISCORD) hovered = drawDiscord(g, left, right, mouseX, mouseY);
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
        g.drawString(font, "Theme", right - (right - left - 4) / 2 + 4, gameY + 159, GuiStyle.SUBTEXT, false);
    }

    private ServerSetting drawWeb(GuiGraphics g, int left, int right, int mouseX, int mouseY) {
        if (saved.isEmpty()) return drawServer(g, left, right, mouseX, mouseY); // says why
        if (!hasWeb()) {
            drawLines(g, minecraft.hasSingleplayerServer() ? "The web console only runs on dedicated servers."
                    : "This server needs QuietRestart 1.5.11 or newer to change its web console here.", left, right, py + HEIGHT / 2 - 16);
            return null;
        }
        int y = py + TOP;
        drawWebLabel(g, ServerSetting.WEB_ENABLED, left, y, false);
        if (hasChat()) drawWebLabel(g, ServerSetting.WEB_CHAT, left, y + WEB_ROW, false);
        if (hasCommands()) drawWebLabel(g, ServerSetting.WEB_COMMANDS, left, y + WEB_ROW * 2, false);
        drawWebLabel(g, ServerSetting.WEB_PORT, left, portY(), !portValid());
        drawLines(g, "Open " + (https != null && https == 1 ? "https://your-name" : "http://your-server") + ":" + saved.get(ServerSetting.WEB_PORT)
                + " in a browser" + (hasChat() ? ", then type /qr login here." : ".") + " If it doesn't open, add the port in your host's panel.",
                left, right, portY() + WEB_ROW + 6);
        if (mouseX < left || mouseX >= right - CONTROL) return null;
        if (mouseY >= y && mouseY < y + WEB_ROW) return ServerSetting.WEB_ENABLED;
        if (hasCommands() && mouseY >= y + WEB_ROW * 2 && mouseY < y + WEB_ROW * 3) return ServerSetting.WEB_COMMANDS;
        if (mouseY >= portY() && mouseY < portY() + WEB_ROW) return ServerSetting.WEB_PORT;
        return hasChat() && mouseY >= y + WEB_ROW && mouseY < y + WEB_ROW * 2 ? ServerSetting.WEB_CHAT : null;
    }

    private ServerSetting drawDiscord(GuiGraphics g, int left, int right, int mouseX, int mouseY) {
        ServerSetting hovered = null;
        int y = py + TOP;
        for (ServerSetting s : ServerSetting.values()) {
            if (!s.isDiscord() || s.isFeature()) continue;
            drawWebLabel(g, s, left, y, false);
            if (mouseX >= left && mouseX < right - CONTROL && mouseY >= y && mouseY < y + DISCORD_ROW) hovered = s;
            y += DISCORD_ROW;
        }
        if (saved.getOrDefault(ServerSetting.DISCORD_BOT, 1) == 0) {
            drawLines(g, "The bot is turned off. Turn it on in My game > Choose features.", left, right, y + 6);
            return hovered;
        }
        drawLines(g, switch (discord) {
            case S2CSettingsPacket.DISCORD_LINKED -> "Your bot is connected to a channel. Only you can see this tab.";
            case S2CSettingsPacket.DISCORD_NO_CHANNEL -> "Your bot is online, but it has no channel yet. Press the button to choose one.";
            case S2CSettingsPacket.DISCORD_PROBLEM -> "Your bot can't connect right now. Press the button to see why.";
            default -> "No bot is connected yet. Press the button to add its token.";
        }, left, right, y + 6);
        return hovered;
    }

    private void drawWebLabel(GuiGraphics g, ServerSetting s, int left, int y, boolean wrong) {
        boolean changed = !edited.get(s).equals(saved.get(s));
        g.drawString(font, s.label, left, y + 4,
                wrong ? GuiStyle.DANGER : !usable(s) ? GuiStyle.DISABLED_TEXT : changed ? GuiStyle.theme.accent : GuiStyle.TEXT, false);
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
                if (!onServerTab(s)) continue;
                if (saved.containsKey(s)) {
                    boolean changed = !edited.get(s).equals(saved.get(s));
                    int color = !usable(s) ? GuiStyle.DISABLED_TEXT : changed ? t.accent : GuiStyle.TEXT;
                    g.drawString(font, s.label, left, y + 3, color, false);
                    if (s.kind != ServerSetting.Kind.SWITCH) {
                        String value = s.format(edited.get(s));
                        g.drawString(font, value, right - (CONTROL + font.width(value)) / 2, y + 3, color, false);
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
