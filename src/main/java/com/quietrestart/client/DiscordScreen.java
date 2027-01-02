package com.quietrestart.client;

import com.quietrestart.network.C2SDiscordPacket;
import com.quietrestart.network.C2SDiscordPacket.Action;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CDiscordPacket;
import com.quietrestart.network.S2CSettingsPacket;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.List;

/** Connects the server's Discord bot: paste its token, then click the channel. */
final class DiscordScreen extends Screen {
    private static final int WIDTH = 250, PAD = 12, HEIGHT = 230, ROW = 14, LIST = 112, NOTE = 48;
    private static final String PORTAL = "https://discord.com/developers/applications";
    private static final long NO_REPLY_MS = 25_000L, LOOK_AGAIN_MS = 5_000L;

    private final SettingsScreen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private S2CDiscordPacket now; // null until the server answered
    private EditBox tokenBox;
    private FlatButton saveButton, addButton, refreshButton, offButton;
    private String token = "", note = "";
    private Action waitingFor;
    private long askedAt = 0L;
    private int px, py, scroll = 0;

    DiscordScreen(SettingsScreen parent) {
        super(Component.literal("Discord bot"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        px = (width - WIDTH) / 2;
        py = Math.max(2, (height - HEIGHT) / 2);
        int left = px + PAD, right = px + WIDTH - PAD, half = (right - left - 4) / 2;
        tokenBox = new EditBox(font, left + 1, py + 43, right - left - 60, 16, Component.literal("Bot token")) {
            @Override
            public void updateWidgetNarration(NarrationElementOutput out) {
                out.add(NarratedElementType.TITLE, getMessage()); // never reads the token out loud
            }
        };
        tokenBox.setMaxLength(C2SDiscordPacket.MAX_LENGTH);
        tokenBox.setFormatter((text, at) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        tokenBox.setValue(token);
        tokenBox.setResponder(text -> {
            token = text;
            refresh();
        });
        addRenderableWidget(tokenBox);
        saveButton = addRenderableWidget(new FlatButton(right - 54, py + 42, 54, 18, "Save", FlatButton.Style.PRIMARY, b -> saveToken()));
        addRenderableWidget(new FlatButton(left, py + 66, half, 16, "Open bot page", FlatButton.Style.PLAIN,
                b -> ConfirmLinkScreen.confirmLinkNow(PORTAL, this, true)));
        addButton = addRenderableWidget(new FlatButton(right - half, py + 66, half, 16, "Invite the bot", FlatButton.Style.PLAIN,
                b -> ConfirmLinkScreen.confirmLinkNow(now.inviteUrl(), this, true)));
        refreshButton = addRenderableWidget(new FlatButton(right - 54, py + 92, 54, 16, "Refresh", FlatButton.Style.PLAIN,
                b -> ask(Action.SHOW, "")));
        offButton = addRenderableWidget(new FlatButton(left, py + HEIGHT - 24, half, 18, "Disconnect", FlatButton.Style.PLAIN,
                b -> ask(Action.OFF, "")));
        addRenderableWidget(new FlatButton(right - half, py + HEIGHT - 24, half, 18, "Back", FlatButton.Style.PLAIN, b -> onClose()));
        if (now == null && waitingFor == null) ask(Action.SHOW, "");
        refresh();
    }

    private void ask(Action action, String value) {
        waitingFor = action;
        askedAt = Util.getMillis();
        note = "";
        ModNetwork.CHANNEL.sendToServer(new C2SDiscordPacket(action, value));
        refresh();
    }

    private void saveToken() {
        if (token.isBlank() || waitingFor != null) return;
        String typed = token.strip();
        tokenBox.setValue(""); // it's only kept on the server
        ask(Action.TOKEN, typed);
    }

    void onAnswer(S2CDiscordPacket packet) {
        now = packet;
        note = packet.note();
        waitingFor = null;
        askedAt = Util.getMillis();
        scroll = Mth.clamp(scroll, 0, maxScroll());
        parent.setDiscord(packet.state());
        refresh();
    }

    private void refresh() {
        boolean free = waitingFor == null;
        saveButton.active = free && !token.isBlank();
        addButton.active = now != null && now.inviteUrl().startsWith("https://discord.com/");
        refreshButton.active = free;
        offButton.active = free && now != null && !now.channel().isEmpty();
    }

    @Override
    public void tick() {
        tokenBox.tick();
        long since = Util.getMillis() - askedAt;
        if (waitingFor != null && since > NO_REPLY_MS) {
            waitingFor = null;
            note = "The server didn't answer. Press Refresh.";
            refresh();
        } else if (waitingFor == null && since > LOOK_AGAIN_MS && now != null && now.channels().isEmpty()
                && !now.botName().isEmpty() && note.isEmpty()) {
            ask(Action.SHOW, ""); // the bot may just have been added
        }
    }

    // ---- The channel list ----

    private int listTop() {
        return py + LIST;
    }

    private int listBottom() {
        return py + HEIGHT - NOTE;
    }

    private int maxScroll() {
        return now == null ? 0 : Math.max(0, now.channels().size() * ROW - (listBottom() - listTop() - 2));
    }

    private S2CDiscordPacket.Channel channelAt(double mouseX, double mouseY) {
        if (now == null || mouseX < px + PAD || mouseX >= px + WIDTH - PAD
                || mouseY < listTop() + 1 || mouseY >= listBottom() - 1) return null;
        int row = (int) (mouseY - listTop() - 1 + scroll) / ROW;
        return row < now.channels().size() ? now.channels().get(row) : null;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        S2CDiscordPacket.Channel c = button == 0 && waitingFor == null ? channelAt(mouseX, mouseY) : null;
        if (c == null) return super.mouseClicked(mouseX, mouseY, button);
        if (onMore(c, mouseX)) {
            ask(Action.MORE, c.id());
            return true;
        }
        if (!c.id().equals(now.channel())) ask(Action.CHANNEL, c.id());
        return true;
    }

    /** Only channels on the same Discord server as the chat can be on the Servers page. */
    private boolean canTick(S2CDiscordPacket.Channel c) {
        if (now.more() == null || c.id().equals(now.channel())) return false;
        return now.more().contains(c.id()) || now.channels().stream().filter(o -> o.id().equals(now.channel())).allMatch(o -> o.server().equals(c.server()));
    }

    /** The little box at the end of a row, for the Servers page. */
    private boolean onMore(S2CDiscordPacket.Channel c, double mouseX) {
        return c != null && canTick(c) && mouseX >= px + WIDTH - PAD - 19;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        scroll = Mth.clamp(scroll - (int) Math.round(delta * ROW), 0, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if ((key == 257 || key == 335) && tokenBox.isFocused()) { // enter
            saveToken();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    // ---- Drawing ----

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        pixels.draw(g, width, height, 1f);
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + WIDTH - PAD;
        GuiStyle.box(g, px, py, WIDTH, HEIGHT, t.panel, t.panel, t.line);
        GuiStyle.header(g, font, left, py + 8);
        boolean online = now != null && !now.botName().isEmpty();
        g.drawString(font, "Bot token", left, py + 31, GuiStyle.TEXT, false);
        String bot = online ? GuiStyle.ellipsize(font, now.botName() + " is online", 150) : "";
        g.drawString(font, bot, right - font.width(bot), py + 31, t.accent, false);
        g.drawString(font, "Channel", left, py + 96, GuiStyle.TEXT, false);

        GuiStyle.box(g, left, listTop(), right - left, listBottom() - listTop(), t.stageTop, t.stageTop, t.line);
        if (now == null || now.channels().isEmpty()) {
            String line = waitingFor != null && now == null ? "Asking the server..." : online ? "Invite the bot to your server first."
                    : "Save the token to see your channels.";
            g.drawCenteredString(font, line, px + WIDTH / 2, (listTop() + listBottom()) / 2 - 4, GuiStyle.SUBTEXT);
        } else {
            drawChannels(g, left, right, mouseX, mouseY);
        }
        drawNote(g, left, right);
        super.render(g, mouseX, mouseY, partialTick);
        if (token.isEmpty() && !tokenBox.isFocused()) {
            boolean saved = now != null && now.state() != S2CSettingsPacket.DISCORD_NO_TOKEN;
            g.drawString(font, saved ? "Saved. Paste to replace" : "Paste it here", left + 6, py + 47, GuiStyle.DISABLED_TEXT, false);
        }
    }

    private void drawChannels(GuiGraphics g, int left, int right, int mouseX, int mouseY) {
        Theme t = GuiStyle.theme;
        List<S2CDiscordPacket.Channel> channels = now.channels();
        S2CDiscordPacket.Channel hovered = channelAt(mouseX, mouseY);
        g.enableScissor(left + 1, listTop() + 1, right - 1, listBottom() - 1);
        for (int i = 0; i < channels.size(); i++) {
            S2CDiscordPacket.Channel c = channels.get(i);
            int y = listTop() + 1 + i * ROW - scroll;
            if (y > listBottom() || y + ROW < listTop()) continue;
            boolean chosen = c.id().equals(now.channel());
            if (chosen) g.fill(left + 1, y, right - 1, y + ROW, t.accent);
            else if (c == hovered) g.fill(left + 1, y, right - 1, y + ROW, t.button);
            String server = GuiStyle.ellipsize(font, c.server(), 80);
            if (canTick(c)) {
                boolean on = now.more().contains(c.id());
                GuiStyle.box(g, right - 16, y + 2, 10, 10, on ? t.accent : t.panel, on ? t.accent : t.panel, c == hovered && onMore(c, mouseX) ? t.accent : t.line);
                if (on) g.drawCenteredString(font, "+", right - 11, y + 3, t.onAccent);
            }
            int serverX = right - (now.more() == null ? 8 : 21) - font.width(server);
            g.drawString(font, server, serverX, y + 3, chosen ? t.onAccent : GuiStyle.SUBTEXT, false);
            g.drawString(font, GuiStyle.ellipsize(font, "#" + c.name(), serverX - left - 12), left + 6, y + 3,
                    chosen ? t.onAccent : GuiStyle.TEXT, false);
        }
        g.disableScissor();
        if (onMore(hovered, mouseX)) g.renderTooltip(font, font.split(Component.literal(now.more().contains(hovered.id()) ? "Take it off the Servers page"
                : "Add it to the Servers page of the DMs tab. Everyone on this Minecraft server can then read it and write in it."), 180), mouseX, mouseY);
        if (maxScroll() > 0) {
            int view = listBottom() - listTop() - 2, bar = Math.max(8, view * view / (channels.size() * ROW));
            int y = listTop() + 1 + (view - bar) * scroll / maxScroll();
            g.fill(right - 3, y, right - 1, y + bar, GuiStyle.SUBTEXT);
        }
    }

    private void drawNote(GuiGraphics g, int left, int right) {
        int color = GuiStyle.SUBTEXT;
        String text;
        if (waitingFor == Action.TOKEN) text = "Checking the token with Discord...";
        else if (waitingFor == Action.CHANNEL) text = "Connecting the channel...";
        else if (waitingFor == Action.MORE) text = "Checking the channel...";
        else if (!note.isEmpty()) {
            text = note;
            color = GuiStyle.DANGER;
        } else if (now == null) text = "";
        else if (now.state() == S2CSettingsPacket.DISCORD_LINKED) {
            text = now.more() == null ? "The chat is connected." : "Connected. Tick others for the Servers page.";
            color = GuiStyle.theme.accent;
        } else if (now.state() == S2CSettingsPacket.DISCORD_NO_CHANNEL) text = "Click the channel for the game's chat.";
        else if (!now.encrypted()) text = "This server is in offline mode, so what you send isn't encrypted. Avoid public Wi-Fi.";
        else text = "On the bot page, turn on Message Content Intent and copy the token.";
        int y = py + HEIGHT - NOTE + 3;
        for (var line : font.split(Component.literal(text), right - left)) {
            if (y > py + HEIGHT - 34) break;
            g.drawString(font, line, left, y, color, false);
            y += 10;
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
