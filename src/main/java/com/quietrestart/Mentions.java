package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.quietrestart.network.C2SPeoplePacket;
import com.quietrestart.network.ModNetwork;
import com.quietrestart.network.S2CPeoplePacket;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.ForgeHooks;

import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "@name" in chat. It pings that person on Discord, and stands out for a player in the game. Only people of the
 * connected Discord server can be pinged, one by one: never everyone, and never a role.
 */
public final class Mentions {
    /** What a mention looks like in the game. The player it's for sees it in another colour. */
    public static final int COLOR = 0x8C9EFF;
    public static final int MAX_QUERY = 32;
    private static final int MAX_KNOWN = 3000, MAX_SEARCHES = 300, OFFERED = 8, MAX_PINGS = 5, MAX_LOOKUPS = 2;
    private static final long SEARCH_AGAIN_MS = 300_000L, BETWEEN_MS = 250L;
    /** Links come first, so nothing inside them is taken for a mention. */
    private static final Pattern STARTS = Pattern.compile("https?://\\S+|<a?:\\w{2,32}:\\d{15,21}>|(?<![\\w@])@(?=[^\\s@])");

    /** {@code name} is what others see there, and {@code user} the name nobody else has. */
    private record Person(String id, String name, String user, String avatar) {
        boolean is(String s) {
            return name.equalsIgnoreCase(s) || user.equalsIgnoreCase(s);
        }

        boolean startsWith(String s) {
            return starts(name, s) || starts(user, s);
        }
    }

    /** A mention in a text. {@code id} is empty for someone who is only in the game. */
    private record Span(int from, int to, String id) {}

    private static final Map<String, Person> known = new ConcurrentHashMap<>();
    private static final Map<String, Long> searched = new LinkedHashMap<>();
    private static final Map<UUID, Long> lastAsked = new ConcurrentHashMap<>();
    private static volatile String guild = "";
    private static long nextSearchAt = 0L;
    /** Apart from posting, so looking someone up never delays the chat. */
    private static final ExecutorService finder = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task, "QuietRestart Discord people");
        t.setDaemon(true);
        return t;
    });

    private Mentions() {}

    private static boolean starts(String s, String with) {
        return s.regionMatches(true, 0, with, 0, with.length());
    }

    private static boolean isOn() {
        return !guild.isEmpty() && ConfigEdits.get(QuietRestartConfig.DISCORD_PINGS) && ConfigEdits.get(QuietRestartConfig.DISCORD_CHAT);
    }

    static void setGuild(String id) {
        if (id.equals(guild)) return;
        guild = id;
        known.clear();
        synchronized (searched) {
            searched.clear();
        }
    }

    // ---- Who is on Discord ----

    /** Everyone who writes or is mentioned there. {@code member} may be null. */
    static void remember(JsonObject member, JsonObject user) {
        String id = DiscordBridge.text(user, "id"), name = DiscordText.nameOf(member, user), login = DiscordBridge.text(user, "username");
        if (!id.matches("\\d{5,21}") || "true".equals(DiscordBridge.text(user, "bot"))) return;
        if (known.size() >= MAX_KNOWN) known.clear();
        known.put(id, new Person(id, name, login.isEmpty() ? name : login, DiscordText.avatarOf(user)));
    }

    /** Asks Discord who starts like this, unless it was asked lately. Takes a moment. */
    private static void search(String query) {
        String where = guild, key = query.toLowerCase(Locale.ROOT);
        synchronized (searched) {
            long now = System.currentTimeMillis();
            Long before = searched.get(key);
            if (where.isEmpty() || before != null && now - before < SEARCH_AGAIN_MS || now < nextSearchAt && nextSearchAt - now > 2 * BETWEEN_MS) return;
            try {
                if (now < nextSearchAt) Thread.sleep(nextSearchAt - now);
                nextSearchAt = System.currentTimeMillis() + BETWEEN_MS;
                HttpResponse<String> res = DiscordBridge.once("/guilds/" + where + "/members/search?limit=25&query="
                        + URLEncoder.encode(query, StandardCharsets.UTF_8));
                if (res.statusCode() != 200) { // asked to slow down, or not allowed
                    nextSearchAt = System.currentTimeMillis() + (res.statusCode() == 429 ? 10_000L : 60_000L);
                    return;
                }
                if (!where.equals(guild)) return;
                JsonArray found = JsonParser.parseString(res.body()).getAsJsonArray();
                for (JsonElement e : found) remember(e.getAsJsonObject(), e.getAsJsonObject().getAsJsonObject("user"));
                if (searched.size() >= MAX_SEARCHES) searched.remove(searched.keySet().iterator().next());
                searched.put(key, now);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                nextSearchAt = System.currentTimeMillis() + 10_000L;
            }
        }
    }

    // ---- Suggestions while someone types ----

    /** Players who aren't in the game now. They see it when they come back. */
    private static List<S2CPeoplePacket.Person> away(String query) {
        List<String> here = online();
        return ChatStore.players().values().stream().filter(n -> starts(n, query) && !here.contains(n)).sorted(String.CASE_INSENSITIVE_ORDER).limit(4)
                .map(n -> new S2CPeoplePacket.Person(n, n, "Not in the game", "")).toList();
    }

    private static List<S2CPeoplePacket.Person> together(List<S2CPeoplePacket.Person> away, List<S2CPeoplePacket.Person> discord) {
        List<S2CPeoplePacket.Person> out = new ArrayList<>(away);
        for (S2CPeoplePacket.Person p : discord) if (away.stream().noneMatch(a -> a.insert().equalsIgnoreCase(p.insert()))) out.add(p);
        return out;
    }

    /** People on Discord who match what's typed after the "@". */
    private static CompletableFuture<List<S2CPeoplePacket.Person>> offer(String query) {
        String q = query.strip();
        if (!isOn() || q.length() > MAX_QUERY) return CompletableFuture.completedFuture(List.of());
        return CompletableFuture.supplyAsync(() -> {
            if (!q.isEmpty()) search(q);
            List<S2CPeoplePacket.Person> out = new ArrayList<>();
            known.values().stream().filter(p -> p.startsWith(q)).sorted(Comparator.comparing(p -> p.name.toLowerCase(Locale.ROOT))).limit(OFFERED)
                    .forEach(p -> out.add(new S2CPeoplePacket.Person(isOnly(p) ? p.name : p.user, p.name, p.user, p.avatar)));
            return out;
        }, finder);
    }

    /** Whether the name alone says who is meant. */
    private static boolean isOnly(Person p) {
        return !p.name.contains("@") && known.values().stream().noneMatch(o -> o != p && o.is(p.name));
    }

    public static void handle(ServerPlayer player, C2SPeoplePacket packet) {
        long now = System.currentTimeMillis();
        Long before = lastAsked.put(player.getUUID(), now);
        if (before != null && now - before < 100L) return;
        MinecraftServer server = player.getServer();
        List<S2CPeoplePacket.Person> away = away(packet.query());
        offer(packet.query()).thenAcceptAsync(people -> {
            if (!player.hasDisconnected()) ModNetwork.sendPeople(player, new S2CPeoplePacket(packet.query(), together(away, people)));
        }, server);
    }

    /** Server thread only. */
    static List<S2CPeoplePacket.Person> awayFor(String query) {
        return away(query);
    }

    static String forWeb(String query, List<S2CPeoplePacket.Person> away) {
        JsonArray out = new JsonArray();
        for (S2CPeoplePacket.Person p : together(away, offer(query).completeOnTimeout(List.of(), 4, java.util.concurrent.TimeUnit.SECONDS).join())) {
            JsonObject o = new JsonObject();
            o.addProperty("insert", p.insert());
            o.addProperty("name", p.name());
            o.addProperty("user", p.user());
            o.addProperty("picture", p.avatar());
            out.add(o);
        }
        return out.toString();
    }

    // ---- Finding them in a message ----

    /** The longest name that fits after each "@", as names on Discord may have spaces. */
    private static List<Span> find(String text, List<String> players, boolean lookUp) {
        List<Span> out = new ArrayList<>();
        if (text.indexOf('@') < 0) return out;
        Matcher m = STARTS.matcher(text);
        int lookups = 0;
        for (int at = 0; m.find(at); ) {
            at = m.end();
            if (!m.group().equals("@")) continue;
            Span found = nameAt(text, m.start(), players);
            if (found == null && lookUp && lookups < MAX_LOOKUPS) {
                String word = text.substring(m.end()).split("\\s", 2)[0].replaceAll("[^\\w.]+$|[.,!?]+$", "");
                if (!word.isEmpty() && word.length() <= MAX_QUERY && !word.matches("(?i)everyone|here")) {
                    lookups++;
                    search(word);
                    found = nameAt(text, m.start(), players);
                }
            }
            if (found == null) continue;
            out.add(found);
            at = found.to;
        }
        return out;
    }

    private static Span nameAt(String text, int from, List<String> players) {
        String rest = text.substring(from + 1);
        int longest = 0;
        Set<String> ids = new LinkedHashSet<>(), exact = new LinkedHashSet<>();
        for (Person p : known.values()) {
            for (String name : List.of(p.name, p.user)) {
                if (name.length() < longest || !isAtStart(rest, name)) continue;
                if (name.length() > longest) {
                    longest = name.length();
                    ids.clear();
                    exact.clear();
                }
                ids.add(p.id);
                if (name.equals(p.user)) exact.add(p.id);
            }
        }
        if (exact.size() == 1) ids = exact;
        // Two people with this name: pinging the wrong one would be worse than nobody.
        String id = ids.size() == 1 ? ids.iterator().next() : "";
        for (DiscordLinks.Link l : DiscordLinks.all().values()) { // a player's own account beats someone with the same name
            if (l.player().length() < longest || !isAtStart(rest, l.player())) continue;
            longest = l.player().length();
            id = l.id();
        }
        for (String name : players) {
            if (name.length() <= longest || !isAtStart(rest, name)) continue;
            longest = name.length();
            id = "";
        }
        return longest == 0 ? null : new Span(from, from + 1 + longest, id);
    }

    private static boolean isAtStart(String s, String name) {
        if (name.isEmpty() || !starts(s, name)) return false;
        if (s.length() == name.length()) return true;
        int next = s.codePointAt(name.length());
        return !Character.isLetterOrDigit(next) && next != '_';
    }

    private static List<String> online() {
        MinecraftServer server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        return server == null ? List.of() : List.of(server.getPlayerNames());
    }

    /** Everyone who has played here, as players who are away see their pings later. */
    private static List<String> everyone() {
        List<String> out = new ArrayList<>(online());
        out.addAll(ChatStore.players().values());
        return out;
    }

    static boolean isIn(String text) {
        return !find(text, everyone(), false).isEmpty();
    }

    /** The mentions as they were written, for the web page. Server thread only, like the two around it. */
    static List<String> in(String text) {
        return find(text, everyone(), false).stream().map(s -> text.substring(s.from, s.to)).distinct().toList();
    }

    /** Text with its links and mentions, for the game's chat. */
    static MutableComponent show(String text) {
        List<Span> all = find(text, everyone(), false);
        if (all.isEmpty()) return Component.empty().append(ForgeHooks.newChatWithLinks(text));
        MutableComponent out = Component.empty();
        int done = 0;
        for (Span s : all) {
            if (s.from > done) out.append(ForgeHooks.newChatWithLinks(text.substring(done, s.from)));
            out.append(Component.literal(text.substring(s.from, s.to)).withStyle(Style.EMPTY.withColor(COLOR)));
            done = s.to;
        }
        if (done < text.length()) out.append(ForgeHooks.newChatWithLinks(text.substring(done)));
        return out;
    }

    /** A message ready for Discord, and who it may ping. */
    record Ready(String text, Set<String> ids) {
        /** Discord pings nobody for an embed, so these go above it. */
        String tags() {
            StringBuilder out = new StringBuilder();
            for (String id : ids) out.append(out.isEmpty() ? "" : " ").append("<@").append(id).append('>');
            return out.toString();
        }
    }

    /** May ask Discord who someone is, so never call this on the server thread. */
    static Ready toDiscord(String text) {
        Set<String> ids = new LinkedHashSet<>();
        StringBuilder out = new StringBuilder();
        int done = 0;
        if (isOn()) for (Span s : find(text, List.of(), true)) {
            if (s.id.isEmpty() || ids.size() == MAX_PINGS && !ids.contains(s.id)) continue;
            ids.add(s.id);
            out.append(DiscordText.toDiscord(text.substring(done, s.from))).append("<@").append(s.id).append('>');
            done = s.to;
        }
        return new Ready(out.append(DiscordText.toDiscord(text.substring(done))).toString(), ids);
    }
}
