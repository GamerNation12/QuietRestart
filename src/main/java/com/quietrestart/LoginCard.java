package com.quietrestart;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/** The chat message for a login: a title, a big link, and a quiet line below it. */
public final class LoginCard {
    /** The web page login. Its arguments are the code and the port. */
    public static final String WEB_KEY = "quietrestart.login.web";

    private LoginCard() {}

    /** {@code code} adds a way to copy it, for logging in on another device. It may be null. */
    static Component of(Component title, String label, String url, String note, String code) {
        MutableComponent out = Component.empty().append(title)
                .append("\n  ").append(Component.literal("\u25b6 " + label).withStyle(s -> s
                        .withColor(ChatFormatting.GREEN).withBold(true).withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Opens in your browser")
                                .append(Component.literal("\n" + url).withStyle(ChatFormatting.GRAY))))))
                .append(Component.literal("\n  " + note).withStyle(ChatFormatting.GRAY));
        if (code != null) {
            out.append(" ").append(Component.literal("Copy code").withStyle(s -> s
                    .withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, code))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Component.literal(code + "\nFor logging in on your phone")))));
        }
        return out;
    }

    /** With no address set, only the player's own game knows how they reach this server. */
    static Component web(String code, int port, String address) {
        return address.isEmpty()
                ? Component.translatableWithFallback(WEB_KEY, "Your code for the web page is %s. Open this server's address"
                        + " with :%s in a browser and type it there within " + WebLogins.CODE_MINUTES + " minutes.", code, String.valueOf(port))
                : web(code, address);
    }

    public static Component web(String code, String site) {
        return of(RestartMessages.titled("Log in to the web page"), "Click here to log in", site + "/#" + code,
                "Works once, for " + WebLogins.CODE_MINUTES + " minutes. Don't share it.", code);
    }
}
