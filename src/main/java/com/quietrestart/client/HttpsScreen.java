package com.quietrestart.client;

import com.quietrestart.network.C2SHttpsPacket;
import com.quietrestart.network.C2SHttpsPacket.Action;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CHttpsPacket;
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

import java.text.DateFormat;
import java.util.Date;

/** Turns on https for the web page: a DuckDNS name and its token, and the server does the rest. */
final class HttpsScreen extends Screen {
    private static final int WIDTH = 250, PAD = 12, HEIGHT = 206;
    private static final String DUCKDNS = "https://www.duckdns.org", TERMS = "https://letsencrypt.org/repository/";
    private static final long NO_REPLY_MS = 8_000L, LOOK_AGAIN_MS = 1_500L;

    private final SettingsScreen parent;
    private final DriftingPixels pixels = new DriftingPixels();
    private S2CHttpsPacket now; // null until the server answered
    private EditBox nameBox, tokenBox;
    private FlatButton onButton, offButton;
    private String name = "", token = "", note = "";
    private boolean waiting = false;
    private long askedAt = 0L;
    private int px, py;

    HttpsScreen(SettingsScreen parent) {
        super(Component.literal("Secure web page"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        px = (width - WIDTH) / 2;
        py = Math.max(2, (height - HEIGHT) / 2);
        int left = px + PAD, right = px + WIDTH - PAD, half = (right - left - 4) / 2;
        nameBox = new EditBox(font, left + 1, py + 43, right - left - 72, 16, Component.literal("DuckDNS name"));
        nameBox.setMaxLength(C2SHttpsPacket.MAX_LENGTH);
        nameBox.setValue(name);
        nameBox.setResponder(text -> {
            name = text;
            refresh();
        });
        addRenderableWidget(nameBox);
        tokenBox = new EditBox(font, left + 1, py + 79, right - left - 2, 16, Component.literal("DuckDNS token")) {
            @Override
            public void updateWidgetNarration(NarrationElementOutput out) {
                out.add(NarratedElementType.TITLE, getMessage()); // never reads the token out loud
            }
        };
        tokenBox.setMaxLength(C2SHttpsPacket.MAX_LENGTH);
        tokenBox.setFormatter((text, at) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        tokenBox.setValue(token);
        tokenBox.setResponder(text -> {
            token = text;
            refresh();
        });
        addRenderableWidget(tokenBox);
        addRenderableWidget(new FlatButton(left, py + 102, half, 16, "Open DuckDNS", FlatButton.Style.PLAIN,
                b -> ConfirmLinkScreen.confirmLinkNow(DUCKDNS, this, true)));
        addRenderableWidget(new FlatButton(right - half, py + 102, half, 16, "Let's Encrypt terms", FlatButton.Style.PLAIN,
                b -> ConfirmLinkScreen.confirmLinkNow(TERMS, this, true)));
        onButton = addRenderableWidget(new FlatButton(left, py + 122, right - left, 18, "", FlatButton.Style.PRIMARY, b -> turnOn()));
        offButton = addRenderableWidget(new FlatButton(left, py + HEIGHT - 24, half, 18, "Turn off", FlatButton.Style.PLAIN,
                b -> ask(Action.OFF, "", "")));
        addRenderableWidget(new FlatButton(right - half, py + HEIGHT - 24, half, 18, "Back", FlatButton.Style.PLAIN, b -> onClose()));
        if (now == null && !waiting) ask(Action.SHOW, "", "");
        refresh();
    }

    private boolean working() {
        return now != null && !now.step().isEmpty();
    }

    private void ask(Action action, String name, String token) {
        waiting = true;
        askedAt = Util.getMillis();
        note = "";
        ModNetwork.CHANNEL.sendToServer(new C2SHttpsPacket(action, name, token));
        refresh();
    }

    private void turnOn() {
        if (!onButton.active) return;
        String typed = token.strip();
        tokenBox.setValue(""); // it's only kept on the server
        ask(Action.ON, name.strip(), typed);
    }

    void onAnswer(S2CHttpsPacket packet) {
        boolean done = packet.on() && working() && packet.step().isEmpty();
        boolean first = now == null;
        now = packet;
        waiting = false;
        askedAt = Util.getMillis();
        if (first && name.isEmpty() || done) nameBox.setValue(packet.name());
        parent.setHttps(packet.on());
        refresh();
    }

    private void refresh() {
        boolean free = !waiting && now != null && !working();
        boolean again = now != null && now.on() && token.isBlank() && name.strip().equals(now.name());
        onButton.set(working() ? "Working..." : again ? "It's on" : "Agree and turn on https", FlatButton.Style.PRIMARY,
                free && !again && !name.isBlank() && !token.isBlank());
        offButton.active = free && now.on();
        nameBox.setEditable(!working());
        tokenBox.setEditable(!working());
    }

    @Override
    public void tick() {
        nameBox.tick();
        tokenBox.tick();
        long since = Util.getMillis() - askedAt;
        if (waiting && since > NO_REPLY_MS) {
            waiting = false;
            note = "The server didn't answer. Go back and try again.";
            refresh();
        } else if (!waiting && working() && since > LOOK_AGAIN_MS) {
            waiting = true;
            askedAt = Util.getMillis();
            ModNetwork.CHANNEL.sendToServer(new C2SHttpsPacket(Action.SHOW, "", ""));
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if ((key == 257 || key == 335) && (tokenBox.isFocused() || nameBox.isFocused())) { // enter
            turnOn();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        pixels.draw(g, width, height, 1f);
        Theme t = GuiStyle.theme;
        int left = px + PAD, right = px + WIDTH - PAD;
        GuiStyle.box(g, px, py, WIDTH, HEIGHT, t.panel, t.panel, t.line);
        GuiStyle.header(g, font, left, py + 8);
        g.drawString(font, "Your DuckDNS name", left, py + 31, GuiStyle.TEXT, false);
        g.drawString(font, ".duckdns.org", right - 68, py + 47, GuiStyle.SUBTEXT, false);
        g.drawString(font, "DuckDNS token", left, py + 67, GuiStyle.TEXT, false);
        drawNote(g, left, right);
        super.render(g, mouseX, mouseY, partialTick);
        if (token.isEmpty() && !tokenBox.isFocused()) {
            g.drawString(font, now != null && now.on() ? "Saved. Paste to replace" : "Paste it here", left + 6, py + 83, GuiStyle.DISABLED_TEXT, false);
        }
    }

    private void drawNote(GuiGraphics g, int left, int right) {
        int color = GuiStyle.SUBTEXT;
        String text;
        if (!note.isEmpty() || now != null && !working() && !now.problem().isEmpty()) {
            text = note.isEmpty() ? now.problem() : note;
            color = GuiStyle.DANGER;
        } else if (now == null) text = "Asking the server...";
        else if (working()) text = now.step() + " This can take two minutes.";
        else if (now.on()) {
            text = "Secure until " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(now.until())) + ", and renewed by itself. " + now.address();
            color = GuiStyle.theme.accent;
        } else if (!now.encrypted()) text = "This server is in offline mode, so what you send isn't encrypted. Avoid public Wi-Fi.";
        else text = "Add a name on DuckDNS with your server's IP. Turning this on means you agree to Let's Encrypt's terms.";
        int y = py + 146;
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

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
