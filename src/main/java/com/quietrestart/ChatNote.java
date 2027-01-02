package com.quietrestart;

import com.google.gson.Gson;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * Travels inside a chat message without being seen, so players' own mod knows which message it is and what it
 * answers. Games with an older version of this mod just show the text.
 *
 * @param old   sent before this player joined
 * @param quote what it answers, or null
 * @param by    the number of the player who can change it, or null
 * @param gif   it can only be deleted
 */
public record ChatNote(long id, boolean old, Quote quote, String by, boolean gif) {
    /**
     * @param id     0 when the server doesn't have that message any more
     * @param player the player who wrote it or who owns that Discord account, or empty. They hear about the answer.
     */
    public record Quote(long id, String name, String text, String player) {}

    private static final String MARK = "quietrestart:message:";
    private static final Gson GSON = new Gson();

    static Component attach(Component message, ChatNote note) {
        return Component.empty().append(message).append(Component.literal("")
                .withStyle(Style.EMPTY.withInsertion(MARK + GSON.toJson(note))));
    }

    /** The note somewhere inside this message, or null. */
    public static ChatNote find(Component message) {
        String s = message.getStyle().getInsertion();
        if (s != null && s.startsWith(MARK)) {
            try {
                ChatNote note = GSON.fromJson(s.substring(MARK.length()), ChatNote.class);
                if (note == null || note.id <= 0) return null;
                Quote q = note.quote;
                return q == null || q.name != null && q.text != null && q.player != null ? note : new ChatNote(note.id, note.old, null, note.by, note.gif);
            } catch (RuntimeException e) {
                return null;
            }
        }
        if (message.getContents() instanceof TranslatableContents t) {
            for (Object arg : t.getArgs()) {
                ChatNote found = arg instanceof Component c ? find(c) : null;
                if (found != null) return found;
            }
        }
        for (Component c : message.getSiblings()) {
            ChatNote found = find(c);
            if (found != null) return found;
        }
        return null;
    }

    /** Puts the same note on another message, so it can be found again. */
    public MutableComponent mark() {
        return Component.literal("").withStyle(Style.EMPTY.withInsertion(MARK + GSON.toJson(this)));
    }
}
