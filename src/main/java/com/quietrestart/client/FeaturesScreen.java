package com.quietrestart.client;

import com.quietrestart.ServerSetting;
import com.quietrestart.network.C2SSettingsPacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CSettingsPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Which parts of the mod to use: in this player's own game, and for operators on the whole server. */
final class FeaturesScreen extends Screen {
    private static final int WIDTH = 250, PAD = 12, TOP = 58, ROW = 16, SWITCH = 46;

    private enum Mine { NONE, CHAT, DMS }

    private record Feature(String label, String about, Mine mine, ServerSetting server) {}

    private static final List<Feature> ALL = List.of(
            new Feature("Chat features", "Emojis, GIFs, replies, reactions, pings and player heads in the chat.", Mine.CHAT, ServerSetting.CHAT_FEATURES),
            new Feature("Discord DMs", "The DMs tab in the chat, voice channels and the game icon on your Discord profile. Turning it off keeps you logged in.", Mine.DMS, null),
            new Feature("Discord bot", ServerSetting.DISCORD_BOT.description, Mine.NONE, ServerSetting.DISCORD_BOT),
            new Feature("Music", ServerSetting.MUSIC.description, Mine.NONE, ServerSetting.MUSIC),
            new Feature("Web page", ServerSetting.WEB_ENABLED.description, Mine.NONE, ServerSetting.WEB_ENABLED),
            new Feature("Web chat", ServerSetting.WEB_CHAT.description, Mine.NONE, ServerSetting.WEB_CHAT),
            new Feature("Web commands", ServerSetting.WEB_COMMANDS.description, Mine.NONE, ServerSetting.WEB_COMMANDS),
            new Feature("Real skins", "On servers with online-mode=false, players get the skin of the account with their name.", Mine.NONE, ServerSetting.OFFLINE_SKINS));

    private final Screen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private final Map<ServerSetting, Integer> saved = new EnumMap<>(ServerSetting.class), edited = new EnumMap<>(ServerSetting.class);
    private boolean chat, dms, asked = false, saving = false;
    private String note = "";
    private FlatButton save;
    private int px, py, panelH;

    FeaturesScreen(Screen parent) {
        super(Component.literal("Choose features"));
        this.parent = parent;
        GuiStyle.ensureLoaded();
        chat = GuiStyle.chatFeatures;
        dms = GuiStyle.discordDms;
    }

    /** The server's own switches only show to operators, and only the ones it has. */
    private List<Feature> shown() {
        return ALL.stream().filter(f -> f.mine != Mine.NONE || saved.containsKey(f.server)).toList();
    }

    @Override
    protected void init() {
        List<Feature> shown = shown();
        panelH = TOP + shown.size() * ROW + 50;
        px = (width - WIDTH) / 2;
        py = Math.max(0, (height - panelH) / 2);
        int left = px + PAD, right = px + WIDTH - PAD, half = (right - left - 4) / 2, y = py + TOP;
        for (Feature f : shown) {
            if (f.mine != Mine.NONE) addSwitch(mineX(), y, f.mine == Mine.CHAT ? chat : dms, () -> {
                if (f.mine == Mine.CHAT) chat = !chat;
                else dms = !dms;
            });
            if (f.server != null && saved.containsKey(f.server)) {
                addSwitch(right - SWITCH, y, edited.get(f.server) != 0, () -> edited.put(f.server, edited.get(f.server) == 0 ? 1 : 0));
            }
            y += ROW;
        }
        addRenderableWidget(new FlatButton(left, y + 4, half, 18, "Restarts only", FlatButton.Style.PLAIN, b -> all(false)));
        addRenderableWidget(new FlatButton(right - half, y + 4, half, 18, "Everything on", FlatButton.Style.PLAIN, b -> all(true)));
        save = addRenderableWidget(new FlatButton(left, y + 26, right - left, 18, "", FlatButton.Style.PRIMARY, b -> save()));
        addRenderableWidget(new FlatButton(right - 14, py + 9, 14, 14, "Close", FlatButton.Style.CLOSE, b -> onClose()));
        refresh();
        if (!asked && minecraft.getConnection() != null && QuietRestartClient.lastStatus != null && QuietRestartClient.lastStatus.isOp()) {
            asked = true;
            ModNetwork.CHANNEL.sendToServer(new C2SSettingsPacket(Map.of()));
        }
    }

    private int mineX() {
        return px + WIDTH - PAD - SWITCH - (saved.isEmpty() ? 0 : SWITCH + 4);
    }

    private void addSwitch(int x, int y, boolean on, Runnable flip) {
        FlatButton b = addRenderableWidget(new FlatButton(x, y, SWITCH, ROW - 2, on ? "On" : "Off", on ? FlatButton.Style.PRIMARY : FlatButton.Style.PLAIN, button -> {
            flip.run();
            note = "";
            rebuildWidgets();
        }));
        b.active = !saving;
    }

    /** The web page itself stays as it is, since it shows the restarts too. */
    private void all(boolean on) {
        chat = dms = on;
        for (ServerSetting s : edited.keySet()) if (s != ServerSetting.WEB_ENABLED) edited.put(s, on ? 1 : 0);
        note = "";
        rebuildWidgets();
    }

    private Map<String, Integer> changes() {
        Map<String, Integer> out = new HashMap<>();
        edited.forEach((s, v) -> {
            if (!v.equals(saved.get(s))) out.put(s.name(), v);
        });
        return out;
    }

    private boolean mineChanged() {
        return chat != GuiStyle.chatFeatures || dms != GuiStyle.discordDms;
    }

    private void save() {
        if (mineChanged()) GuiStyle.setFeatures(chat, dms);
        Map<String, Integer> changes = changes();
        note = "Saved";
        if (!changes.isEmpty() && minecraft.getConnection() != null) {
            saving = true;
            ModNetwork.CHANNEL.sendToServer(new C2SSettingsPacket(changes));
        }
        rebuildWidgets();
    }

    void onSettings(S2CSettingsPacket packet) {
        if (saving) note = packet.allowed() ? "Saved" : "Only operators can change the server";
        saving = false;
        saved.clear();
        for (Feature f : ALL) {
            Integer value = f.server == null ? null : packet.values().get(f.server.name());
            if (value != null) saved.put(f.server, value);
        }
        edited.clear();
        edited.putAll(saved);
        Integer badPort = packet.values().get(S2CSettingsPacket.BAD_PORT);
        if (badPort != null) note = "Port " + badPort + " is not available";
        rebuildWidgets();
    }

    private void refresh() {
        boolean dirty = mineChanged() || !changes().isEmpty();
        save.set(saving ? "Saving..." : dirty || note.isEmpty() ? "Save changes" : note, FlatButton.Style.PRIMARY, dirty && !saving);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        pixels.draw(g, width, height, 1f);
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + WIDTH - PAD, y = py + TOP;
        GuiStyle.box(g, px, py, WIDTH, panelH, t.panel, t.panel, t.line);
        GuiStyle.header(g, font, left, py + 8);
        g.drawString(font, "Restarts always work", left, py + 31, GuiStyle.SUBTEXT, false);
        g.drawCenteredString(font, "My game", mineX() + SWITCH / 2, py + 45, GuiStyle.SUBTEXT);
        if (!saved.isEmpty()) g.drawCenteredString(font, "Server", right - SWITCH / 2, py + 45, GuiStyle.SUBTEXT);
        Feature hovered = null;
        for (Feature f : shown()) {
            g.drawString(font, f.label, left, y + 3, GuiStyle.TEXT, false);
            if (mouseX >= left && mouseX < mineX() && mouseY >= y && mouseY < y + ROW) hovered = f;
            y += ROW;
        }
        super.render(g, mouseX, mouseY, partialTick);
        if (hovered != null) g.renderTooltip(font, font.split(Component.literal(hovered.about), 190), mouseX, mouseY);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
