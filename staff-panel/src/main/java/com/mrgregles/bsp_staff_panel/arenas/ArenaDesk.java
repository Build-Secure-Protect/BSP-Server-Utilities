package com.mrgregles.bsp_staff_panel.arenas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.act.Actions;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.feed.Feed;
import com.mrgregles.bsp_staff_panel.store.Account;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The ARENAS tab (SU-190; D895 to D919, mock-up set BQ R1, R2, R7, R8), through the game servers' arena actions answered
 * by BSP Region Guard's arenas (the mod's side is SU-186 to SU-189, {@code docs/API.md} "Arenas").
 * <ul>
 * <li><b>The board</b> ({@link #board}): every server's arenas in a few numbers and its starts of the next 24 hours come
 * with each server's snapshot (the live page has them every 5 seconds, D901); the board adds who is in each arena (for
 * the heads on a running card), from each server's {@code arenas_list}, kept {@link #FRESH_MS} and read again when that
 * server's {@code arenasAt} moves or an event from it arrives.</li>
 * <li><b>An arena's page</b>: {@link #arena} reads the arena whole; {@link #live} its live part, which an open page asks
 * for every 2 seconds (D901), one ask shared by everyone looking for {@link #LIVE_MS}.</li>
 * <li><b>The live feed</b> (D902): arena events and raid kit purchases, cancels and changes arrive signed on the web
 * channel as kind {@code arena}; each becomes a line in plain words, the newest {@link #KEPT} are kept in memory (gone on
 * a restart), and every open page hears each one.</li>
 * <li><b>START, STOP, CRASHED, SIGN UP and CANCEL</b> for Admins and Owners (D895, D907), checked here before anything is
 * signed, on a server whose versions carry the controls (D905); each is a line in the panel's log.</li>
 * </ul>
 */
public final class ArenaDesk {
    public static final long FRESH_MS = 60_000L, LIVE_MS = 1_500L, RETRY_MS = 20_000L, MAX_AGE_MS = 120_000L;
    public static final int KEPT = 500, MAX_SECONDS = 86_400;
    public static final String ADMINS = "Starting, stopping and changing arenas is for Admins and Owners.";
    public static final String OLD = "%s needs Region Guard 0.11.0 and BSP-Core 1.31.0 for this: its arenas are read only.";
    static final String NOT_SENDING = "%s is not sending to the panel now, or its Region Guard does not answer for arenas.";
    static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    static final Pattern DIM = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");
    static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    static final Pattern PLAYER = Pattern.compile("[A-Za-z0-9_.*]{1,17}");
    /** The events that change who is in an arena: that server's arenas are read again for the board's heads. */
    private static final Set<String> MOVES = Set.of("started", "ended", "death", "signup", "exit", "extracted");

    private record Read(long at, JsonObject data) {
    }

    private final Feed feed;
    private final Supplier<Actions> actions;
    private final LongSupplier clock;
    private final byte[] key;
    private final Map<String, Read> lists = new ConcurrentHashMap<>(), failed = new ConcurrentHashMap<>(), lives = new ConcurrentHashMap<>();
    private final Map<String, Long> gens = new ConcurrentHashMap<>(), changedAt = new ConcurrentHashMap<>();
    private final ArrayDeque<JsonObject> lines = new ArrayDeque<>();
    private final Set<String> seen = java.util.Collections.newSetFromMap(new java.util.LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > 4 * KEPT;
        }
    });
    private final List<Consumer<JsonObject>> listeners = new CopyOnWriteArrayList<>();

    /** {@code key}: the action key the game servers sign their events with; null in the demo and tests (taken unsigned). */
    public ArenaDesk(Feed feed, Supplier<Actions> actions, LongSupplier clock, byte[] key) {
        this.feed = feed;
        this.actions = actions;
        this.clock = clock;
        this.key = key == null ? null : key.clone();
        feed.onChange(this::heard);
    }

    /** Each new feed line goes to every open page. */
    public void onEvent(Consumer<JsonObject> l) {
        listeners.add(l);
    }

    private void heard() {
        for (String s : feed.liveWithArenas()) {
            long at = feed.arenasAt(s);
            Long was = at < 0 ? null : changedAt.put(s, at);
            if (was != null && was != at) {
                forget(s); // an arena changed there (in game or here): the next read is fresh
            }
        }
    }

    /** That server's arenas are read again at the next look. */
    public void forget(String server) {
        gens.merge(server, 1L, Long::sum);
        lists.computeIfPresent(server, (k, r) -> new Read(0, r.data));
        lives.keySet().removeIf(k -> k.startsWith(server + "|"));
    }

    // ------------------------------------------------------------------ the board (R1, R7)

    /**
     * The board: {@code now}, {@code zone} (the network's arena time zone, D909) and {@code servers}: each live server that
     * reads its arenas, with {@code ctl} (its versions carry the controls, D905), {@code api}, {@code rkV}, {@code heardAt},
     * {@code list} (each arena in a few numbers, as its snapshot has them), {@code next} (its starts of the next 24 hours),
     * {@code people} (by arena key {@code dim|id}: the names and states of who is in it, for the heads), {@code info} (by the same key:
     * what an upcoming event's card says of its arena) and {@code error}
     * when its arenas could not be read. Every rank (D895).
     */
    public JsonObject board(Account me) {
        long now = clock.getAsLong();
        heard();
        List<String> able = feed.liveWithArenas();
        List<String> stale = able.stream().filter(s -> !fresh(s, now) && !failedLately(s, now)).toList();
        Actions act = actions.get();
        if (!stale.isEmpty() && act != null) {
            Map<String, Long> began = new java.util.HashMap<>();
            stale.forEach(s -> began.put(s, gens.getOrDefault(s, 0L)));
            act.readAll(stale, me.mcName, me.rank.name(), action("arenas_list")).forEach((s, a) -> keep(s, a, now, began.get(s)));
        }
        String zone = "";
        JsonArray servers = new JsonArray();
        for (String s : able) {
            JsonObject sum = feed.arenas(s);
            if (sum == null) {
                continue;
            }
            JsonObject o = sum.deepCopy();
            o.addProperty("server", s);
            Read r = lists.get(s), f = failed.get(s);
            if (f != null && now - f.at < RETRY_MS && (r == null || r.at < f.at)) {
                o.addProperty("error", f.data.get("message").getAsString());
            }
            JsonObject people = new JsonObject(), info = new JsonObject();
            if (r != null) {
                if (zone.isEmpty()) {
                    zone = str(r.data, "zone");
                }
                for (JsonElement e : arr(r.data, "arenas")) {
                    if (e.isJsonObject()) {
                        JsonObject a = e.getAsJsonObject();
                        people.add(str(a, "dimension") + "|" + str(a, "id"), people(a));
                        info.add(str(a, "dimension") + "|" + str(a, "id"), info(a));
                    }
                }
            }
            o.add("people", people);
            o.add("info", info);
            servers.add(o);
        }
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("now", now);
        out.addProperty("zone", zone);
        out.add("servers", servers);
        return out;
    }

    /** Who is in an arena, from the arena whole: {@code [name, state]} pairs, at most 64; fighters, else raiders, else who signed up. */
    static JsonArray people(JsonObject arena) {
        JsonArray out = new JsonArray();
        JsonObject live = arena.has("live") && arena.get("live").isJsonObject() ? arena.getAsJsonObject("live") : new JsonObject();
        boolean raid = "extraction".equals(str(arena, "mode"));
        String list = raid ? (arr(live, "raiders").iterator().hasNext() ? "raiders" : "signedUp") : "fighters";
        for (JsonElement e : arr(live, list)) {
            if (out.size() >= 64 || !e.isJsonObject()) {
                continue;
            }
            JsonArray one = new JsonArray();
            one.add(clean(str(e.getAsJsonObject(), "name"), 32));
            one.add(list.equals("signedUp") ? "signed" : clean(str(e.getAsJsonObject(), raid ? "how" : "state"), 16));
            out.add(one);
        }
        return out;
    }

    /** What an upcoming event's card says of its arena (R1): its {@code seconds}, and from its schedule {@code reach}, {@code warnings}, {@code atStart}, {@code minPlayers}. */
    static JsonObject info(JsonObject arena) {
        JsonObject out = new JsonObject();
        JsonObject battle = arena.has("battle") && arena.get("battle").isJsonObject() ? arena.getAsJsonObject("battle") : new JsonObject();
        JsonObject sc = arena.has("schedule") && arena.get("schedule").isJsonObject() ? arena.getAsJsonObject("schedule") : new JsonObject();
        out.addProperty("seconds", num(battle, "seconds"));
        String reach = str(sc, "reach");
        out.addProperty("reach", Set.of("off", "server", "network").contains(reach) ? reach : "off");
        JsonArray warnings = new JsonArray();
        for (JsonElement w : arr(sc, "warnings")) {
            if (warnings.size() < 8 && whole(w) > 0 && whole(w) <= 1440) {
                warnings.add(whole(w));
            }
        }
        out.add("warnings", warnings);
        out.addProperty("atStart", bool(sc, "atStart"));
        out.addProperty("minPlayers", num(sc, "minPlayers"));
        return out;
    }

    private boolean fresh(String server, long now) {
        Read r = lists.get(server);
        return r != null && now - r.at < FRESH_MS;
    }

    private boolean failedLately(String server, long now) {
        Read f = failed.get(server);
        return f != null && now - f.at < RETRY_MS;
    }

    private void keep(String server, Actions.Answer a, long now, Long began) {
        if (a.ok() && a.data() != null && a.data().isJsonObject()) {
            failed.remove(server);
            if (began == null || gens.getOrDefault(server, 0L).equals(began)) { // not if a change was made meanwhile
                lists.put(server, new Read(now, a.data().getAsJsonObject().deepCopy()));
            }
        } else if (!a.ok()) {
            JsonObject why = new JsonObject();
            why.addProperty("message", a.message());
            failed.put(server, new Read(now, why));
        }
    }

    // ------------------------------------------------------------------ an arena's page (R2, R8)

    /** A live server that reads its arenas, by the name the feed knows it by; null when there is none. */
    private String liveName(String server) {
        if (server == null) {
            return null;
        }
        for (String s : feed.liveWithArenas()) {
            if (s.equalsIgnoreCase(server)) {
                return s;
            }
        }
        return null;
    }

    /**
     * One arena whole, asked fresh: {@code server}, {@code ctl}, {@code arena} (Region Guard's {@code ArenaInfo} by its own
     * names), {@code profiles} and {@code lootTiers} of that server when its list has been read, and {@code now}.
     */
    public JsonObject arena(Account me, String server, String dim, String id) {
        String to = liveName(server);
        if (to == null) {
            return refused(NOT_SENDING.formatted(safe(server)));
        }
        if (!valid(dim, id)) {
            return refused("That is not an arena.");
        }
        Actions act = actions.get();
        if (act == null) {
            return refused(NOT_SENDING.formatted(to));
        }
        JsonObject f = action("arena_get");
        f.addProperty("dim", dim);
        f.addProperty("arena", id);
        Actions.Answer a = act.read(to, me.mcName, me.rank.name(), f);
        if (!a.ok() || a.data() == null || !a.data().isJsonObject()) {
            return refused(a.ok() ? "That server's answer could not be read." : a.message());
        }
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("server", to);
        out.addProperty("now", clock.getAsLong());
        JsonObject sum = feed.arenas(to);
        out.addProperty("ctl", sum != null && bool(sum, "ctl"));
        out.add("arena", a.data());
        Read r = lists.get(to);
        if (r != null) {
            out.add("profiles", r.data.has("profiles") ? r.data.get("profiles") : new JsonArray());
            out.add("lootTiers", r.data.has("lootTiers") ? r.data.get("lootTiers") : new JsonArray());
            if (!str(r.data, "zone").isEmpty()) {
                out.addProperty("zone", str(r.data, "zone"));
            }
        }
        return out;
    }

    /**
     * An arena's live part (D901): {@code version}, {@code live}, {@code regrowing}, {@code points}, {@code nextStart}, as
     * the game server's {@code arena_live} gives them, and {@code now}. One answer serves everyone looking for
     * {@link #LIVE_MS}; a server that did not answer is not asked again for {@link #RETRY_MS}.
     */
    public JsonObject live(Account me, String server, String dim, String id) {
        String to = liveName(server);
        if (to == null) {
            return refused(NOT_SENDING.formatted(safe(server)));
        }
        if (!valid(dim, id)) {
            return refused("That is not an arena.");
        }
        long now = clock.getAsLong();
        String k = to + "|" + dim + "|" + id;
        Read r = lives.get(k);
        if (r == null || now - r.at >= LIVE_MS) {
            Read f = failed.get("live|" + k);
            if (f != null && now - f.at < RETRY_MS) {
                return refused(f.data.get("message").getAsString());
            }
            Actions act = actions.get();
            if (act == null) {
                return refused(NOT_SENDING.formatted(to));
            }
            JsonObject q = action("arena_live");
            q.addProperty("dim", dim);
            q.addProperty("arena", id);
            Actions.Answer a = act.poll(to, me.mcName, me.rank.name(), q);
            if (!a.ok() || a.data() == null || !a.data().isJsonObject()) {
                failed.entrySet().removeIf(e -> now - e.getValue().at > RETRY_MS); // never one entry for every id ever asked (audit)
                if (!a.message().startsWith("That is ") && !a.message().startsWith("The panel is waiting") && !a.message().contains("cannot answer the panel")) { // the panel's own limits are not that server failing (audit)
                    JsonObject why = new JsonObject();
                    why.addProperty("message", a.ok() ? "That server's answer could not be read." : a.message());
                    failed.put("live|" + k, new Read(now, why));
                }
                return refused(a.ok() ? "That server's answer could not be read." : a.message());
            }
            failed.remove("live|" + k);
            r = new Read(now, a.data().getAsJsonObject());
            lives.put(k, r);
            lives.values().removeIf(x -> now - x.at > 60_000L);
        }
        JsonObject out = r.data.deepCopy();
        out.addProperty("ok", true);
        out.addProperty("now", now);
        out.addProperty("readAt", r.at);
        return out;
    }

    // ------------------------------------------------------------------ the live feed (D902)

    /** The newest {@link #KEPT} lines, newest first, optionally one arena's ({@code server}, {@code dim}, {@code id} all given). */
    public JsonObject feedLines(String server, String dim, String id) {
        JsonArray out = new JsonArray();
        boolean one = server != null && !server.isEmpty() && dim != null && !dim.isEmpty() && id != null && !id.isEmpty();
        synchronized (lines) {
            for (JsonObject l : lines) {
                if (!one || (str(l, "server").equalsIgnoreCase(server) && str(l, "dim").equals(dim) && str(l, "arena").equals(id))) {
                    out.add(l);
                }
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("now", clock.getAsLong());
        o.addProperty("kept", KEPT);
        o.add("lines", out);
        return o;
    }

    /** A message from the web channel; true when it was an arena or raid kit event (taken or dropped). */
    public boolean acceptMessage(String message) {
        String[] parts = message.split("\n", 5);
        if (parts.length < 5 || !parts[3].equals("arena")) {
            return false;
        }
        String json = key == null ? parts[4] : Signed.open(key, parts[4]);
        JsonObject o;
        try {
            JsonElement e = json == null ? null : JsonParser.parseString(json);
            o = e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (RuntimeException bad) {
            o = null;
        }
        if (o == null) {
            return true; // not signed with this panel's key, or not JSON: dropped
        }
        long now = clock.getAsLong(), at = num(o, "at");
        String type = str(o, "type"), uid = str(o, "uid"), server = str(o, "server");
        if ((!type.equals("arena") && !type.equals("raidkit")) || num(o, "v") != 1 || uid.isEmpty() || uid.length() > 64 || server.isEmpty()
                || !server.equalsIgnoreCase(parts[2]) && key != null || (key != null && Math.abs(now - at) > MAX_AGE_MS)) {
            return true; // another kind, another server's name on it, or an old one sent again
        }
        JsonObject line = line(o, type, now);
        if (line == null) {
            return true; // an event this panel has no words for
        }
        synchronized (lines) {
            if (!seen.add(uid)) {
                return true;
            }
            lines.addFirst(line);
            while (lines.size() > KEPT) {
                lines.removeLast();
            }
        }
        if (type.equals("arena") && MOVES.contains(str(o, "event"))) {
            String s = liveName(server);
            if (s != null) {
                forget(s); // the board's heads and counts, read again
            }
        }
        for (Consumer<JsonObject> l : listeners) {
            try {
                l.accept(line);
            } catch (RuntimeException e) {
                System.err.println("[panel] an arena feed line did not reach the pages: " + e);
            }
        }
        return true;
    }

    /**
     * One event as a feed line: {@code uid}, {@code at} (when the panel heard it), {@code server}, {@code kind} ({@code st},
     * {@code en}, {@code de}, {@code su}, {@code ex}, {@code an}, {@code ki}), {@code text} (in plain words), and for an
     * arena's {@code dim}, {@code arena}, {@code arenaName}, {@code raid}. Null for an event with no words.
     */
    static JsonObject line(JsonObject o, String type, long now) {
        String event = str(o, "event"), kind, text;
        String who = clean(str(o, "playerName"), 32);
        if (type.equals("raidkit")) {
            kind = "ki";
            String name = clean(str(o, "name"), 32), by = clean(str(o, "by"), 40), part = str(o, "part").equals("PACK") ? "pack" : "raid kit";
            switch (event) {
                case "bought" -> text = bool(o, "staff") ? by + " gave " + who + " the " + part + " " + name : who + " bought the " + part + " " + name;
                case "cancelled" -> text = bool(o, "staff") ? by + " cancelled " + who + "'s " + part + " " + name : who + " cancelled the " + part + " " + name;
                case "list" -> text = (by.isEmpty() ? "Someone" : by) + " " + switch (str(o, "change")) {
                    case "CREATED" -> "made";
                    case "DELETED" -> "deleted";
                    default -> "changed";
                } + " the " + part + " " + (name.isEmpty() ? clean(str(o, "id"), 32) : name);
                case "settings" -> text = (by.isEmpty() ? "Someone" : by) + " changed the raid base slots";
                default -> {
                    return null;
                }
            }
        } else {
            boolean raid = bool(o, "raid");
            switch (event) {
                case "started" -> {
                    kind = "st";
                    int n = arr(o, "fighters").size();
                    text = (raid ? "Raid started: " + n + (n == 1 ? " raider" : " raiders") : "Battle started: " + n + (n == 1 ? " fighter" : " fighters")) + ", " + mmss(num(o, "seconds"));
                }
                case "ended" -> {
                    kind = "en";
                    String why = switch (str(o, "reason")) {
                        case "TIMER" -> "Ended by the timer";
                        case "LAST_STANDING" -> "Ended: one left standing";
                        case "NOBODY_LEFT" -> "Ended: nobody left";
                        case "STOPPED" -> "Stopped by staff";
                        case "SERVER_STOP" -> "Ended: the server stopped";
                        case "ARENA_GONE" -> "Ended: the arena was removed";
                        default -> "Ended";
                    };
                    List<String> places = new ArrayList<>();
                    String[] nth = {"1st ", "2nd ", "3rd "};
                    for (JsonElement p : arr(o, "places")) {
                        if (places.size() < 3 && p.isJsonPrimitive()) {
                            places.add(nth[places.size()] + clean(p.getAsString(), 32));
                        }
                    }
                    text = why + (places.isEmpty() ? "" : ": " + String.join(" · ", places));
                }
                case "death" -> {
                    kind = "de";
                    String killer = clean(str(o, "killerName"), 32);
                    text = killer.isEmpty() ? who + " died" : who + " was killed by " + killer;
                }
                case "signup" -> {
                    kind = "su";
                    long n = num(o, "signedUp");
                    text = who + switch (str(o, "change")) {
                        case "SIGNED_UP" -> " signed up";
                        case "LEFT_SERVER" -> " left the server: off the sign-up";
                        default -> " cancelled their sign-up";
                    } + " (" + n + " now)";
                }
                case "extracted" -> {
                    kind = "ex";
                    long st = num(o, "stacks");
                    text = who + " extracted " + st + (st == 1 ? " stack" : " stacks") + " at point " + num(o, "point") + " (" + num(o, "used") + " of " + num(o, "slots") + ")";
                }
                case "exit" -> {
                    String how = str(o, "how");
                    kind = how.equals("DIED") || how.equals("MISSING") ? "de" : "ex";
                    text = who + switch (how) {
                        case "GATEWAY" -> " left by a gateway";
                        case "DOOR" -> " left by a secret door";
                        case "DIED" -> " died in the raid";
                        case "MISSING" -> " went missing";
                        case "CRASHED" -> " was marked as crashed";
                        default -> " was brought out when the raid was stopped";
                    } + ": kept " + num(o, "kept") + ", lost " + num(o, "lost");
                }
                case "announced" -> {
                    kind = "an";
                    String reach = str(o, "reach");
                    text = "“" + clean(str(o, "text"), 160) + "” to " + (reach.equals("network") ? "the network" : reach.equals("server") ? "the server" : "nobody (announcements off)");
                }
                default -> {
                    return null;
                }
            }
        }
        JsonObject l = new JsonObject();
        l.addProperty("uid", str(o, "uid"));
        l.addProperty("at", now);
        l.addProperty("server", clean(str(o, "server"), 64));
        l.addProperty("kind", kind);
        l.addProperty("text", text);
        if (type.equals("arena")) {
            l.addProperty("dim", clean(str(o, "dim"), 200));
            l.addProperty("arena", clean(str(o, "arena"), 32));
            l.addProperty("arenaName", clean(str(o, "arenaName"), 48));
            l.addProperty("raid", bool(o, "raid"));
        }
        return l;
    }

    // ------------------------------------------------------------------ START, STOP, CRASHED, sign-ups (D895, D907)

    /** What every control checks first: the rank, the names, and a live server whose versions carry the controls. */
    private JsonObject cannot(Account me, String to, String server, String dim, String id, boolean needArena) {
        if (!me.rank.atLeast(Rank.ADMIN)) {
            return refused(ADMINS);
        }
        if (!DIM.matcher(dim).matches() || (needArena || !id.isEmpty()) && !ID.matcher(id).matches()) {
            return refused("That is not an arena.");
        }
        if (to == null) {
            return refused(NOT_SENDING.formatted(safe(server)));
        }
        JsonObject sum = feed.arenas(to);
        if (sum == null || !bool(sum, "ctl")) {
            return refused(OLD.formatted(to)); // D905
        }
        return null;
    }

    /** START ({@code server}, {@code dim}, {@code id}, optionally {@code seconds}): one press (D911). */
    public JsonObject start(Account me, JsonObject b) {
        String server = str(b, "server"), dim = str(b, "dim"), id = str(b, "id"), to = liveName(server);
        String tried = "tried to start arena " + (ID.matcher(id).matches() ? id : "?") + " on " + safe(server);
        JsonObject no = cannot(me, to, server, dim, id, true);
        long seconds = b.has("seconds") && !b.get("seconds").isJsonNull() ? whole(b.get("seconds")) : 0;
        if (no == null && b.has("seconds") && !b.get("seconds").isJsonNull() && (seconds < 1 || seconds > MAX_SECONDS)) {
            no = refused("A time from 1 second to 24 hours, please.");
        }
        if (no != null) {
            return logged(no, tried);
        }
        JsonObject f = action("arena_start");
        f.addProperty("dim", dim);
        f.addProperty("arena", id);
        if (seconds > 0) {
            f.addProperty("seconds", seconds);
        }
        return logged(send(me, to, f), "started arena " + id + " on " + to + " (" + dim + ")" + (seconds > 0 ? " for " + seconds + " s" : ""));
    }

    /** STOP ({@code server}, {@code dim}, {@code id}): the page asks twice (D911). */
    public JsonObject stop(Account me, JsonObject b) {
        String server = str(b, "server"), dim = str(b, "dim"), id = str(b, "id"), to = liveName(server);
        JsonObject no = cannot(me, to, server, dim, id, true);
        if (no != null) {
            return logged(no, "tried to stop arena " + (ID.matcher(id).matches() ? id : "?") + " on " + safe(server));
        }
        JsonObject f = action("arena_stop");
        f.addProperty("dim", dim);
        f.addProperty("arena", id);
        return logged(send(me, to, f), "stopped arena " + id + " on " + to + " (" + dim + ")");
    }

    /** CRASHED ({@code server}, {@code dim}, {@code player}, a name; optionally {@code id}). */
    public JsonObject crashed(Account me, JsonObject b) {
        String server = str(b, "server"), dim = str(b, "dim"), id = str(b, "id"), player = str(b, "player"), to = liveName(server);
        String tried = "tried to mark " + (PLAYER.matcher(player).matches() ? player : "?") + " as crashed on " + safe(server);
        JsonObject no = cannot(me, to, server, dim, id, false);
        if (no == null && !PLAYER.matcher(player).matches()) {
            no = refused("That is not a player's name.");
        }
        if (no != null) {
            return logged(no, tried);
        }
        JsonObject f = action("arena_crashed");
        f.addProperty("dim", dim);
        f.addProperty("player", player);
        if (!id.isEmpty()) {
            f.addProperty("arena", id);
        }
        return logged(send(me, to, f), "marked " + player + " as crashed on " + to);
    }

    /**
     * SIGN UP ({@code up} true) or CANCEL ({@code server}, {@code dim}, {@code id}, {@code player}, a UUID; {@code name}
     * for the log). A sign-up is offered for players online on that server only (D907): checked here, and by Region Guard.
     */
    public JsonObject signUp(Account me, JsonObject b, boolean up) {
        String server = str(b, "server"), dim = str(b, "dim"), id = str(b, "id"), player = str(b, "player"), to = liveName(server);
        String name = PLAYER.matcher(str(b, "name")).matches() ? str(b, "name") : "a player";
        String tried = "tried to " + (up ? "sign " + name + " up for" : "take " + name + " off the sign-up of") + " arena " + (ID.matcher(id).matches() ? id : "?") + " on " + safe(server);
        JsonObject no = cannot(me, to, server, dim, id, true);
        if (no == null && !UUID.matcher(player).matches()) {
            no = refused("That is not a player.");
        }
        if (no == null && up) {
            JsonObject p = feed.player(player);
            if (p == null || !str(p, "server").equalsIgnoreCase(to)) {
                no = refused(name + " is not on " + to + " now: a player is signed up on the arena's own server.");
            }
        }
        if (no != null) {
            return logged(no, tried);
        }
        JsonObject f = action(up ? "arena_signup" : "arena_signup_cancel");
        f.addProperty("dim", dim);
        f.addProperty("arena", id);
        f.addProperty("player", player);
        return logged(send(me, to, f), (up ? "signed " + name + " up for arena " : "took " + name + " off the sign-up of arena ") + id + " on " + to);
    }

    // ------------------------------------------------------------------ the settings pages (SU-191; D899, D904, D906, D911)

    public static final int MAX_CHANGES = 200, MAX_TEXT = 200;
    /** The kinds of change {@code arena_set} takes (the mod's docs/API.md), SCHEDULE's among them. */
    static final Set<String> WHATS = Set.of("mode", "pvp", "shape", "height", "exit", "combat_log", "login_time", "podium", "announce", "sky", "camera_add", "camera_delete",
            "camera_rename", "tier_add", "tier_set", "tier_delete", "profile_use", "profiles_random", "reroll", "pin_add", "pin_edit", "guards", "raid", "point_add", "point_move",
            "point_place", "point_delete", "time_add", "time_edit", "time_delete", "warnings", "reach", "min_players");
    private static final Map<String, String> WORDS = Map.ofEntries(Map.entry("mode", "the mode"), Map.entry("pvp", "PvP between battles"), Map.entry("shape", "the shape"),
            Map.entry("height", "the height"), Map.entry("exit", "the exit spot"), Map.entry("combat_log", "combat log"), Map.entry("login_time", "the login time"),
            Map.entry("podium", "a podium spot"), Map.entry("announce", "the winners' line"), Map.entry("sky", "the sky timer"), Map.entry("camera_add", "a camera added"),
            Map.entry("camera_delete", "a camera deleted"), Map.entry("camera_rename", "a camera renamed"), Map.entry("tier_add", "an insurance tier added"),
            Map.entry("tier_set", "an insurance tier"), Map.entry("tier_delete", "an insurance tier deleted"), Map.entry("profile_use", "a terrain profile ticked"),
            Map.entry("profiles_random", "how profiles are picked"), Map.entry("reroll", "a new seed"), Map.entry("pin_add", "a pin added"), Map.entry("pin_edit", "a pin"),
            Map.entry("guards", "a pin's guards"), Map.entry("raid", "a raid setting"), Map.entry("point_add", "a raid point added"), Map.entry("point_move", "a raid point moved"),
            Map.entry("point_place", "a door's place"), Map.entry("point_delete", "a raid point deleted"), Map.entry("time_add", "a start time added"),
            Map.entry("time_edit", "a start time"), Map.entry("time_delete", "a start time deleted"), Map.entry("warnings", "the warnings"), Map.entry("reach", "who is told"),
            Map.entry("min_players", "the fewest players"));

    /** One change as it may be sent: text cleaned and cut, numbers finite, nothing nested deeper than a spot or a short list; null when it is not one. */
    static JsonObject cleanChange(JsonElement e) {
        if (e == null || !e.isJsonObject() || !WHATS.contains(str(e.getAsJsonObject(), "what")) || e.getAsJsonObject().size() > 8) {
            return null;
        }
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonElement> f : e.getAsJsonObject().entrySet()) {
            String k = f.getKey();
            JsonElement v = f.getValue();
            if (!k.matches("[A-Za-z]{1,16}")) {
                return null;
            }
            if (v.isJsonNull()) {
                if (!k.equals("spot")) {
                    return null;
                }
                out.add(k, v);
            } else if (v.isJsonPrimitive()) {
                if (v.getAsJsonPrimitive().isString()) {
                    out.addProperty(k, clean(v.getAsString(), MAX_TEXT));
                } else if (v.getAsJsonPrimitive().isNumber()) {
                    double d = v.getAsDouble();
                    if (!Double.isFinite(d) || d != Math.rint(d) || Math.abs(d) > 30_000_000) { // whole and in a world's range: a spot has its own numbers (audit)
                        return null;
                    }
                    out.add(k, v);
                } else {
                    out.add(k, v);
                }
            } else if (k.equals("spot") && v.isJsonObject()) {
                JsonObject sp = new JsonObject();
                for (String n : List.of("x", "y", "z", "yaw", "pitch")) {
                    JsonElement c = v.getAsJsonObject().get(n);
                    if (c == null && (n.equals("yaw") || n.equals("pitch"))) {
                        continue;
                    }
                    if (c == null || !c.isJsonPrimitive() || !c.getAsJsonPrimitive().isNumber() || !Double.isFinite(c.getAsDouble()) || Math.abs(c.getAsDouble()) > 30_000_000) {
                        return null;
                    }
                    sp.add(n, c);
                }
                out.add(k, sp);
            } else if ((k.equals("days") || k.equals("minutes")) && v.isJsonArray() && v.getAsJsonArray().size() <= 8) {
                JsonArray list = new JsonArray();
                for (JsonElement c : v.getAsJsonArray()) {
                    if (!c.isJsonPrimitive() || c.getAsString().length() > 8) {
                        return null;
                    }
                    list.add(c);
                }
                out.add(k, list);
            } else {
                return null;
            }
        }
        return out;
    }

    /**
     * A save of an arena's settings ({@code server}, {@code dim}, {@code id}, {@code version}, {@code changes}): the game
     * server makes them in order and stops at the first refusal; the answer says what was and was not saved and carries
     * the arena as it is now ({@code now}), with {@code stale} when it was changed in game since the page read it.
     */
    public JsonObject set(Account me, JsonObject b) {
        String server = str(b, "server"), dim = str(b, "dim"), id = str(b, "id"), to = liveName(server);
        String tried = "tried to change arena " + (ID.matcher(id).matches() ? id : "?") + " on " + safe(server);
        JsonObject no = cannot(me, to, server, dim, id, true);
        JsonArray changes = arr(b, "changes"), cleaned = new JsonArray();
        List<String> what = new ArrayList<>();
        if (no == null && (changes.isEmpty() || whole(b.get("version")) < 0)) {
            no = refused(changes.isEmpty() ? "Nothing has changed." : "Read the arena again first.");
        }
        if (no == null && changes.size() > MAX_CHANGES) {
            no = refused("At most " + MAX_CHANGES + " changes go in one save.");
        }
        if (no == null) {
            for (JsonElement e : changes) {
                JsonObject c = cleanChange(e);
                if (c == null) {
                    no = refused("Not a change the panel understands.");
                    break;
                }
                cleaned.add(c);
                String w = WORDS.get(str(c, "what"));
                if (!what.contains(w)) {
                    what.add(w);
                }
            }
        }
        if (no != null) {
            return logged(no, tried);
        }
        JsonObject f = action("arena_set");
        f.addProperty("dim", dim);
        f.addProperty("arena", id);
        f.addProperty("version", whole(b.get("version")));
        f.add("changes", cleaned);
        return logged(send(me, to, f, Actions.LONG_WAIT_SECONDS), "changed arena " + id + " on " + to + " (" + dim + "): " + (what.size() <= 8 ? String.join(", ", what)
                : String.join(", ", what.subList(0, 8)) + " and " + (what.size() - 8) + " more"));
    }

    /** REGENERATE ({@code server}, {@code dim}, {@code id}, optionally {@code profile}): the page asks twice (D911). */
    public JsonObject regrow(Account me, JsonObject b) {
        String server = str(b, "server"), dim = str(b, "dim"), id = str(b, "id"), profile = str(b, "profile"), to = liveName(server);
        JsonObject no = cannot(me, to, server, dim, id, true);
        if (no == null && !profile.isEmpty() && !ID.matcher(profile).matches()) {
            no = refused("That is not a terrain profile.");
        }
        if (no != null) {
            return logged(no, "tried to regenerate arena " + (ID.matcher(id).matches() ? id : "?") + " on " + safe(server));
        }
        JsonObject f = action("arena_regrow");
        f.addProperty("dim", dim);
        f.addProperty("arena", id);
        if (!profile.isEmpty()) {
            f.addProperty("profile", profile);
        }
        return logged(send(me, to, f, Actions.LONG_WAIT_SECONDS), "regenerated arena " + id + " on " + to + (profile.isEmpty() ? "" : " from profile " + profile));
    }

    /** + ARENA ({@code server}, {@code dim}, {@code id} of a region, {@code version}): the region becomes an arena (D906). */
    public JsonObject make(Account me, JsonObject b) {
        String server = str(b, "server"), dim = str(b, "dim"), id = str(b, "id"), to = liveName(server);
        JsonObject no = cannot(me, to, server, dim, id, true);
        if (no == null && whole(b.get("version")) < 0) {
            no = refused("Read the regions again first.");
        }
        if (no != null) {
            return logged(no, "tried to make region " + (ID.matcher(id).matches() ? id : "?") + " on " + safe(server) + " an arena");
        }
        JsonObject f = action("arena_make");
        f.addProperty("dim", dim);
        f.addProperty("region", id);
        f.addProperty("version", whole(b.get("version")));
        return logged(send(me, to, f, Actions.LONG_WAIT_SECONDS), "made region " + id + " on " + to + " (" + dim + ") an arena");
    }

    /** What a pin can grow in that world and the guards it can have (the planner's pickers), kept five minutes; every rank. */
    public JsonObject choices(Account me, String server, String dim) {
        String to = liveName(server);
        if (to == null || dim == null || !DIM.matcher(dim).matches()) {
            return refused(to == null ? NOT_SENDING.formatted(safe(server)) : "That is not a world.");
        }
        long now = clock.getAsLong();
        Read r = choicesKept.get("choices|" + to + "|" + dim);
        if (r == null || now - r.at > 300_000L) {
            Actions act = actions.get();
            if (act == null) {
                return refused(NOT_SENDING.formatted(to));
            }
            JsonObject f = action("arena_choices");
            f.addProperty("dim", dim);
            Actions.Answer a = act.read(to, me.mcName, me.rank.name(), f);
            if (!a.ok() || a.data() == null || !a.data().isJsonObject()) {
                return refused(a.ok() ? "That server's answer could not be read." : a.message());
            }
            r = new Read(now, a.data().getAsJsonObject());
            choicesKept.put("choices|" + to + "|" + dim, r);
        }
        JsonObject out = r.data.deepCopy();
        out.addProperty("ok", true);
        return out;
    }

    private volatile Read upcomingKept;

    /**
     * The network's arena events of the next 7 days (SU-192, D910), earliest first, as one live server with the controls
     * knows them (its own and what the others last told it), kept a minute: {@code upcoming} (each {@code server},
     * {@code dimension}, {@code arenaId}, {@code arenaName}, {@code mode}, {@code startMillis}), {@code from} (which
     * server answered) and {@code zone}. Every rank.
     */
    public JsonObject upcoming(Account me, boolean refresh) {
        long now = clock.getAsLong();
        Read r = upcomingKept;
        if (refresh || r == null || now - r.at > FRESH_MS) {
            String to = feed.liveWithArenas().stream().filter(s -> { JsonObject sum = feed.arenas(s); return sum != null && bool(sum, "ctl"); }).findFirst().orElse(null);
            Actions act = actions.get();
            if (to == null || act == null) {
                return refused("No game server with Region Guard 0.11.0 and BSP-Core 1.31.0 is sending to the panel right now.");
            }
            Actions.Answer a = act.read(to, me.mcName, me.rank.name(), action("arenas_upcoming"));
            if (!a.ok() || a.data() == null || !a.data().isJsonObject()) {
                return refused(a.ok() ? "That server's answer could not be read." : a.message());
            }
            JsonArray list = new JsonArray();
            for (JsonElement e : arr(a.data().getAsJsonObject(), "upcoming")) {
                if (list.size() >= 2000 || !e.isJsonObject() || whole(e.getAsJsonObject().get("startMillis")) <= 0) {
                    continue;
                }
                JsonObject u = e.getAsJsonObject(), c = new JsonObject();
                for (String k : List.of("server", "dimension", "arenaId", "arenaName", "mode")) {
                    c.addProperty(k, clean(str(u, k), 200));
                }
                c.addProperty("startMillis", whole(u.get("startMillis")));
                list.add(c);
            }
            JsonObject data = new JsonObject();
            data.add("upcoming", list);
            data.addProperty("from", to);
            r = new Read(now, data);
            upcomingKept = r;
        }
        JsonObject out = r.data.deepCopy();
        out.addProperty("ok", true);
        out.addProperty("now", now);
        Read any = lists.values().stream().filter(x -> !str(x.data, "zone").isEmpty()).findFirst().orElse(null);
        out.addProperty("zone", any == null ? "" : str(any.data, "zone"));
        return out;
    }

    private final Map<String, Read> choicesKept = new ConcurrentHashMap<>();
    static final Set<String> PROFILE_OPS = Set.of("create", "copy", "delete", "set", "structures"), TIER_EDITS = Set.of("name", "chest", "add", "remove", "scale");

    /**
     * A terrain profile ({@code op} and its fields) or, with {@code tier}, a loot tier ({@code edit}, {@code value}) of one
     * server (D904): they belong to that server, so no version; the answer carries its {@code profiles} and {@code lootTiers}.
     */
    public JsonObject shared(Account me, JsonObject b) {
        String server = str(b, "server"), to = liveName(server), tier = str(b, "tier"), op = str(b, "op");
        boolean isTier = !tier.isEmpty();
        String tried = "tried to change " + (isTier ? "a loot tier" : "a terrain profile") + " on " + safe(server);
        JsonObject no = cannot(me, to, server, "minecraft:overworld", "", false);
        if (no == null && (isTier ? !ID.matcher(tier).matches() || !TIER_EDITS.contains(str(b, "edit")) : !PROFILE_OPS.contains(op))) {
            no = refused("Not a change the panel understands.");
        }
        if (no != null) {
            return logged(no, tried);
        }
        JsonObject f = action(isTier ? "arena_loot_tier" : "arena_profile");
        if (isTier) {
            f.addProperty("tier", tier);
            f.addProperty("edit", str(b, "edit"));
            f.addProperty("value", clean(str(b, "value"), MAX_TEXT));
        } else {
            f.addProperty("op", op);
            for (String k : List.of("from", "profile")) {
                if (b.has(k) && !str(b, k).matches("[A-Za-z0-9_ .-]{1,48}")) {
                    return logged(refused("That is not a terrain profile."), tried);
                }
            }
            for (String k : List.of("name", "from", "profile", "setting", "edit", "value")) {
                if (b.has(k)) {
                    f.addProperty(k, clean(str(b, k), MAX_TEXT));
                }
            }
            if (b.has("index") && whole(b.get("index")) >= 0) {
                f.addProperty("index", whole(b.get("index")));
            }
        }
        String named = isTier ? "loot tier " + tier : "terrain profile " + clean(op.equals("create") ? str(b, "name") : op.equals("copy") ? str(b, "from") : str(b, "profile"), 40);
        return logged(send(me, to, f, Actions.LONG_WAIT_SECONDS), (op.equals("create") ? "made " : op.equals("copy") ? "copied " : op.equals("delete") ? "deleted " : "changed ") + named + " on " + to);
    }

    private JsonObject send(Account me, String server, JsonObject f) {
        return send(me, server, f, Actions.WAIT_SECONDS);
    }

    private JsonObject send(Account me, String server, JsonObject f, int wait) {
        Actions act = actions.get();
        if (act == null) {
            return refused(NOT_SENDING.formatted(server));
        }
        Actions.Answer ans = act.ask(server, me.mcName, me.rank.name(), f, wait);
        forget(server);
        upcomingKept = null; // a start time may have changed
        JsonObject out = new JsonObject();
        if (ans.data() != null && ans.data().isJsonObject()) {
            ans.data().getAsJsonObject().entrySet().forEach(e -> out.add(e.getKey(), e.getValue()));
        }
        out.addProperty("ok", ans.ok());
        out.addProperty("message", ans.message());
        out.addProperty("server", server);
        return out;
    }

    // ------------------------------------------------------------------ small things

    private static boolean valid(String dim, String id) {
        return dim != null && id != null && DIM.matcher(dim).matches() && ID.matcher(id).matches();
    }

    private static JsonObject action(String name) {
        JsonObject f = new JsonObject();
        f.addProperty("action", name);
        return f;
    }

    private static JsonObject logged(JsonObject out, String line) {
        out.addProperty("panelLog", line);
        return out;
    }

    static JsonObject refused(String why) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("message", why);
        return o;
    }

    /** A name from the request as it may go into a message and the panel's log: plain, short, else "that server". */
    static String safe(String s) {
        return s != null && s.matches("[A-Za-z0-9 _.:-]{1,64}") ? s : "that server";
    }

    /** Text from a game server as a page may show it: no control or format characters, at most {@code max}. */
    static String clean(String s, int max) {
        String c = s == null ? "" : s.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}§]", " ").strip();
        return c.length() > max ? c.substring(0, max) : c;
    }

    static String mmss(long seconds) {
        long s = Math.max(0, seconds);
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }

    private static long whole(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            return Long.MIN_VALUE;
        }
        double v = e.getAsDouble();
        return v == Math.rint(v) && Math.abs(v) < 9.0e15 ? (long) v : Long.MIN_VALUE;
    }

    private static long num(JsonObject o, String k) {
        long v = whole(o.get(k));
        return v == Long.MIN_VALUE ? 0 : v;
    }

    private static boolean bool(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsJsonPrimitive().isBoolean() && o.get(k).getAsBoolean();
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static JsonArray arr(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonArray() ? o.getAsJsonArray(k) : new JsonArray();
    }

    /** The newest line's time, for tests. */
    long newestAt() {
        synchronized (lines) {
            return lines.isEmpty() ? 0 : lines.peekFirst().get("at").getAsLong();
        }
    }
}
