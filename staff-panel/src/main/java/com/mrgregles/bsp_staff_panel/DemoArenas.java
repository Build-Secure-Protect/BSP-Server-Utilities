package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Made-up arenas for {@code --demo} (SU-190): what each demo server's snapshot says of its arenas, and its answers to the
 * arena reads and to START, STOP, CRASHED and the sign-ups, shaped as BSP-Server Utilities sends them (its
 * {@code docs/API.md}, "Arenas") from Region Guard's {@code ArenaInfo}. A PvP battle and a raid run, a raid is about to
 * start, one arena regrows, the rest are quiet; BSP-Spawn stands for a server on older versions (read only, D905). A line
 * for the live feed is made up every few seconds.
 */
final class DemoArenas {
    private static final String OW = "minecraft:overworld", ZONE = "Europe/London";
    private static final long T0 = System.currentTimeMillis();

    private static final class A {
        final String server, dim, id, name, shape;
        boolean raid;
        JsonObject base; // the settings as the panel's changes left them (SU-191)
        final int[] box;
        final int radius;
        final List<String[]> people = new ArrayList<>(); // name, state
        final List<String> signed = new ArrayList<>();
        long runUntil, startAt, regrowFrom, changedAt = T0;
        int length = 300, version = 40, min = 2;
        long[] nextIn = {};
        boolean old;

        A(String server, String dim, String id, String name, boolean raid, String shape, int radius, int... box) {
            this.server = server;
            this.dim = dim;
            this.id = id;
            this.name = name;
            this.raid = raid;
            this.shape = shape;
            this.radius = radius;
            this.box = box;
        }
    }

    private static final List<A> ALL = new ArrayList<>();

    static {
        long m = 60_000L;
        A colosseum = new A("Stormfall", OW, "colosseum", "Colosseum", false, "circle", 42, 1650, 40, 120, 1734, 140, 204); // as DemoRegions has it
        colosseum.runUntil = T0 + 192_000L;
        for (String n : new String[]{"Kestrel_88", "BrickLayerTom", "Ivy_Rook", "RuneSmith", "Juniper_K", "Newbie_Sam", "Tilly_W", "Ash_Fox", "Kip"}) {
            colosseum.people.add(new String[]{n, "in"});
        }
        colosseum.people.add(new String[]{"Mossy_Fen", "died"});
        colosseum.people.add(new String[]{"Pebble_Jo", "died"});
        colosseum.people.add(new String[]{"Old_Gus", "out"});
        colosseum.nextIn = new long[]{};
        A ashPit = new A("Stormfall", OW, "ash_pit", "Ash Pit", false, "hexagon", 60, 1300, 50, 320, 1419, 110, 423);
        ashPit.nextIn = new long[]{48 * m, 108 * m};
        A quarry = new A("Frostwarf", "bsp:mining", "frozen_quarry", "Frozen Quarry", true, "hexagon", 96, -96, 20, -96, 95, 120, 95);
        quarry.runUntil = T0 + 700_000L;
        quarry.length = 900;
        quarry.min = 4;
        quarry.nextIn = new long[]{33 * m, 78 * m, 300 * m};
        for (String[] p : new String[][]{{"Kestrel_88", "out"}, {"RuneSmith", "out"}, {"Ivy_Rook", "in"}, {"BrickLayerTom", "in"}, {"Pebble_Jo", "died"}, {"Juniper_K", "in"},
                {"Mossy_Fen", "away"}, {"Old_Gus", "missing"}, {"Newbie_Sam", "in"}}) {
            quarry.people.add(p);
        }
        A vault = new A("Frostwarf", OW, "glacier_vault", "Glacier Vault", true, "box", 0, -2400, 30, 800, -2281, 110, 919);
        vault.regrowFrom = T0 - 64_000L; // 1% a second
        vault.min = 3;
        vault.nextIn = new long[]{78 * m};
        A ruins = new A("Moongrove", "twilightforest:twilight_forest", "twilight_ruins", "Twilight Ruins", true, "circle", 70, 300, 20, -1400, 439, 100, -1261);
        ruins.startAt = T0 + 25_000L;
        ruins.length = 600;
        ruins.min = 4;
        ruins.signed.addAll(List.of("Juniper_K", "Tilly_W", "Ash_Fox", "Kip", "Pebble_Jo"));
        A saltmarsh = new A("Boulderbrook", OW, "saltmarsh", "Saltmarsh", true, "box", 0, -700, 50, 3000, -581, 110, 3119);
        saltmarsh.nextIn = new long[]{26 * 60 * m};
        A duel = new A("BSP-Spawn", OW, "duel_ring", "Duel Ring", false, "circle", 16, -330, 60, 200, -298, 90, 232);
        duel.old = true;
        ALL.addAll(List.of(colosseum, ashPit, quarry, vault, ruins, saltmarsh, duel));
    }

    private DemoArenas() {
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes());
    }

    private static JsonObject obj(Object... kv) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            String k = (String) kv[i];
            if (v == null) {
                o.add(k, JsonNull.INSTANCE);
            } else if (v instanceof Boolean b) {
                o.addProperty(k, b);
            } else if (v instanceof Number n) {
                o.addProperty(k, n);
            } else if (v instanceof JsonElement e) {
                o.add(k, e);
            } else {
                o.addProperty(k, String.valueOf(v));
            }
        }
        return o;
    }

    private static JsonArray list(Object... values) {
        JsonArray a = new JsonArray();
        for (Object v : values) {
            if (v instanceof JsonElement e) {
                a.add(e);
            } else if (v instanceof Number n) {
                a.add(n);
            } else {
                a.add(String.valueOf(v));
            }
        }
        return a;
    }

    private static JsonObject spot(A a, double x, double y, double z, float yaw) {
        return obj("dimension", a.dim, "x", x, "y", y, "z", z, "yaw", yaw, "pitch", 0f);
    }

    /** A raid about to start begins when its time comes; one that ran out ends. */
    private static synchronized void tick(A a, long now) {
        if (a.startAt > 0 && now >= a.startAt) {
            a.runUntil = a.startAt + a.length * 1000L;
            a.startAt = 0;
            a.people.clear();
            a.signed.forEach(n -> a.people.add(new String[]{n, "in"}));
            a.signed.clear();
            a.version++;
            a.changedAt = now;
        }
        if (a.runUntil > 0 && now >= a.runUntil) {
            a.runUntil = 0;
            a.people.clear();
            a.version++;
            a.changedAt = now;
        }
    }

    private static int regrowing(A a, long now) {
        long p = a.regrowFrom == 0 ? -1 : (now - a.regrowFrom) / 1000L;
        return p < 0 || p >= 100 ? -1 : (int) p;
    }

    private static long nextStart(A a, long now) {
        for (long in : a.nextIn) {
            if (T0 + in > now) {
                return T0 + in;
            }
        }
        return a.id.equals("colosseum") ? T0 + 2 * 86_400_000L : -1;
    }

    private static JsonObject live(A a, long now) {
        boolean running = a.runUntil > now;
        JsonArray fighters = new JsonArray(), raiders = new JsonArray(), signed = new JsonArray(), extracting = new JsonArray();
        if (running) {
            int i = 0;
            for (String[] p : a.people) {
                fighters.add(obj("id", id(p[0]), "name", p[0], "state", a.raid ? (p[1].equals("in") ? "in" : "out") : p[1]));
                if (a.raid) {
                    raiders.add(obj("id", id(p[0]), "name", p[0], "how", p[1], "used", p[1].equals("out") ? 6 + 3 * i : 0, "slots", i % 2 == 0 ? 27 : 14));
                }
                i++;
            }
            if (a.raid && a.id.equals("frozen_quarry")) {
                extracting.add(obj("name", "Ivy_Rook", "kind", "chest", "number", 1));
            }
        }
        a.signed.forEach(n -> signed.add(obj("id", id(n), "name", n)));
        return obj("running", running, "secondsLeft", running ? (int) ((a.runUntil - now) / 1000L) : 0, "startsIn", a.startAt > now ? (int) ((a.startAt - now) / 1000L) : -1,
                "autoStartIn", a.id.equals("frozen_quarry") && !running ? 2700 : -1, "fighters", fighters, "signedUp", signed, "raiders", raiders, "extracting", extracting);
    }

    /** The arena whole, as Region Guard's {@code ArenaInfo} reads through Gson: its settings as they were made up or changed since, and how it stands now. */
    private static synchronized JsonObject whole(A a, long now) {
        tick(a, now);
        if (a.base == null) {
            a.base = made(a, now);
        }
        JsonObject w = a.base.deepCopy();
        w.addProperty("version", a.version);
        w.addProperty("mode", a.raid ? "extraction" : "pvp");
        w.getAsJsonObject("terrain").addProperty("regrowing", regrowing(a, now));
        w.getAsJsonObject("schedule").addProperty("nextStart", nextStart(a, now));
        w.add("live", live(a, now));
        if (a.raid && w.get("raid").isJsonNull()) {
            w.add("raid", obj("min", a.min, "max", 12, "autoStart", false, "everySeconds", 2700, "regrow", true, "spread", 24, "openAfter", 120, "openAtRandom", true, "points", list()));
        } else if (!a.raid) {
            w.add("raid", JsonNull.INSTANCE);
        }
        return w;
    }

    private static JsonObject made(A a, long now) {
        double cx = (a.box[0] + a.box[3] + 1) / 2.0, cz = (a.box[2] + a.box[5] + 1) / 2.0;
        int y = a.box[1] + 24;
        JsonArray cameras = new JsonArray(), pins = new JsonArray(), points = new JsonArray(), times = new JsonArray();
        cameras.add(obj("name", "North stand", "spot", spot(a, cx - 18, y + 12, cz - 30, 0f), "facing", "south"));
        cameras.add(obj("name", "South gate", "spot", spot(a, cx + 26, y + 10, cz + 28, 180f), "facing", "north"));
        JsonObject raid = null;
        if (a.raid) {
            pins.add(obj("structure", "minecraft:igloo", "x", (int) cx - 30, "z", (int) cz - 36, "turn", 1, "tier", "rare", "profiles", list(), "guards", list(obj("kind", "mob", "id", "minecraft:stray", "count", 4))));
            pins.add(obj("structure", "minecraft:ruined_portal", "x", (int) cx + 28, "z", (int) cz + 20, "turn", -1, "tier", "epic", "profiles", list(), "guards", list()));
            String state = a.runUntil > now ? "open" : "closed";
            points.add(obj("kind", "chest", "x", (int) cx - 10, "z", (int) cz + 30, "place", "", "grown", true, "fits", true, "why", "", "at", spot(a, cx - 10, y, cz + 30, 0f), "state", a.runUntil > now ? "busy" : "closed"));
            points.add(obj("kind", "gateway", "x", (int) cx + 24, "z", (int) cz - 18, "place", "", "grown", true, "fits", true, "why", "", "at", spot(a, cx + 24, y, cz - 18, 0f), "state", state));
            points.add(obj("kind", "door", "x", (int) cx + 40, "z", (int) cz + 10, "place", "cave", "grown", true, "fits", true, "why", "", "at", spot(a, cx + 40, y - 8, cz + 10, 0f), "state", state));
            points.add(obj("kind", "door", "x", (int) cx - 44, "z", (int) cz + 36, "place", "hill", "grown", true, "fits", false, "why", "No hill within 24 blocks of that column.", "at", null, "state", "closed"));
            raid = obj("min", a.min, "max", 12, "autoStart", a.id.equals("frozen_quarry"), "everySeconds", 2700, "regrow", true, "spread", 24, "openAfter", 120, "openAtRandom", true, "points", points);
        }
        for (long in : a.nextIn) {
            java.time.ZonedDateTime t = java.time.Instant.ofEpochMilli(T0 + in).atZone(java.time.ZoneId.of(ZONE));
            times.add(obj("time", String.format("%02d:%02d", t.getHour(), t.getMinute()), "days", list(), "lengthSeconds", 0));
        }
        return obj("id", a.id, "name", a.name, "version", a.version, "dimension", a.dim, "shape", a.shape, "radius", a.radius,
                "box", obj("minX", a.box[0], "minY", a.box[1], "minZ", a.box[2], "maxX", a.box[3], "maxY", a.box[4], "maxZ", a.box[5]), "mode", a.raid ? "extraction" : "pvp",
                "battle", obj("seconds", a.length, "pvp", false, "exit", a.id.equals("ash_pit") ? null : spot(a, cx - 4, y, cz - 3, 180f), "combatLog", true, "loginSeconds", 60),
                "podium", a.raid ? obj("first", null, "second", null, "third", null, "announce", "off")
                        : obj("first", spot(a, cx + 9, y + 2, cz + 6, 180f), "second", spot(a, cx + 2, y + 1, cz + 11, 180f), "third", spot(a, cx + 16, y + 1, cz + 11, 180f), "announce", "network"),
                "sky", obj("on", !a.raid, "style", "neon", "height", 40, "east", 0, "south", 0, "size", 1.0), "cameras", cameras, "viewers", 2, "signs", 3,
                "insurance", a.raid ? list() : list(obj("name", "Bronze", "percent", 25, "price", 200, "coins", false), obj("name", "Gold", "percent", 75, "price", 900, "coins", false)),
                "stands", a.raid ? 0 : 1, "covered", list(),
                "terrain", obj("profiles", list("frozen_wastes", "rolling_tundra"), "random", false, "next", "rolling_tundra", "last", "frozen_wastes", "lastGrownAt", T0 - 3_600_000L, "regrowing", regrowing(a, now)),
                "pins", pins, "raid", raid, "live", live(a, now),
                "schedule", obj("times", times, "warnings", list(10, 5, 1), "atStart", true, "reach", a.id.equals("frozen_quarry") ? "server" : "network", "minPlayers", a.min,
                        "nextStart", nextStart(a, now), "zone", ZONE));
    }

    /** The arena in a few numbers, as the mod's snapshot makes them from the arena whole. */
    private static JsonObject summary(A a, long now) {
        JsonObject w = whole(a, now), live = w.getAsJsonObject("live");
        int fighting = 0, out = 0;
        for (JsonElement e : live.getAsJsonArray("fighters")) {
            fighting += e.getAsJsonObject().get("state").getAsString().equals("in") ? 1 : 0;
        }
        for (JsonElement e : live.getAsJsonArray("raiders")) {
            out += e.getAsJsonObject().get("how").getAsString().equals("out") ? 1 : 0;
        }
        JsonObject s = obj("id", a.id, "name", a.name, "dimension", a.dim, "mode", a.raid ? "extraction" : "pvp", "shape", w.get("shape"), "version", a.version,
                "running", live.get("running"), "secondsLeft", live.get("secondsLeft"), "startsIn", live.get("startsIn"), "autoStartIn", live.get("autoStartIn"),
                "fighters", live.getAsJsonArray("fighters").size(), "fighting", fighting, "raiders", live.getAsJsonArray("raiders").size(), "raidersOut", out,
                "signedUp", live.getAsJsonArray("signedUp").size(), "extracting", live.getAsJsonArray("extracting").size(), "regrowing", regrowing(a, now),
                "nextStart", nextStart(a, now), "minPlayers", a.min);
        if (a.raid) {
            s.addProperty("raidMin", a.min);
        }
        return s;
    }

    /** A demo server's snapshot fields for its arenas. */
    static void snapshot(String server, JsonObject o, long now) {
        List<A> mine = ALL.stream().filter(a -> a.server.equals(server)).toList();
        if (mine.isEmpty()) {
            return;
        }
        boolean old = mine.get(0).old;
        o.addProperty("arenas", true);
        o.addProperty("arenasApi", old ? 12 : 13);
        o.addProperty("rkV", old ? 1 : 2);
        o.addProperty("arenasCtl", !old);
        JsonArray list = new JsonArray(), next = new JsonArray();
        long at = T0;
        for (A a : mine) {
            list.add(summary(a, now));
            at = Math.max(at, a.changedAt);
            for (long in : a.nextIn) {
                if (!old && T0 + in > now - 60_000L && T0 + in < now + 86_400_000L) {
                    next.add(obj("server", server, "dimension", a.dim, "arenaId", a.id, "arenaName", a.name, "mode", a.raid ? "raid" : "battle", "startMillis", T0 + in));
                }
            }
        }
        o.add("arenaList", list);
        o.add("arenasNext", next);
        o.addProperty("arenasAt", at);
        if (!old) {
            o.addProperty("rkAt", T0);
        }
    }

    private static JsonObject answer(boolean ok, String message, JsonElement data) {
        return obj("ok", ok, "message", message, "data", data == null ? JsonNull.INSTANCE : data);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    /** A demo server's answer to an arena action, or null when {@code what} is not one. */
    static JsonObject answer(String what, JsonObject act, String server) {
        if (!what.startsWith("arena") || what.startsWith("arena_stash")) {
            return null; // a stash is DemoRaidKits'
        }
        long now = System.currentTimeMillis();
        List<A> mine = ALL.stream().filter(a -> a.server.equals(server)).toList();
        boolean old = !mine.isEmpty() && mine.get(0).old;
        if (what.equals("arenas_list")) {
            JsonArray all = new JsonArray();
            mine.forEach(a -> all.add(whole(a, now)));
            return answer(true, all.size() + " arenas", obj("v", 1, "api", old ? 12 : 13, "rg", old ? "0.10.0" : "0.11.1", "zone", ZONE, "controls", !old, "arenas", all,
                    "profiles", copy(PROFILES), "lootTiers", copy(TIERS)));
        }
        A a = mine.stream().filter(x -> x.id.equals(str(act, "arena")) && x.dim.equals(str(act, "dim"))).findFirst().orElse(null);
        if (what.equals("arenas_upcoming")) { // the network's 7 days as any server knows them: every arena's starts, and each day's after
            if (old) {
                return answer(false, "This needs BSP Region Guard 0.11.0 and BSP-Core 1.31.0 on this server.", null);
            }
            List<JsonObject> ups = new ArrayList<>();
            for (A x : ALL) {
                for (long in : x.nextIn) {
                    for (int day = 0; day < 7 && !x.old; day++) {
                        long at = T0 + in + day * 86_400_000L;
                        if (at > now && at < now + 7 * 86_400_000L && (day == 0 || in < 86_400_000L)) {
                            ups.add(obj("server", x.server, "dimension", x.dim, "arenaId", x.id, "arenaName", x.name, "mode", x.raid ? "raid" : "battle", "startMillis", at));
                        }
                    }
                }
            }
            ups.sort(java.util.Comparator.comparingLong(u -> u.get("startMillis").getAsLong()));
            JsonArray list = new JsonArray();
            ups.forEach(list::add);
            return answer(true, list.size() + " events", obj("upcoming", list));
        }
        if (what.equals("arena_choices")) {
            return answer(true, "", obj("structures", list("minecraft:igloo", "minecraft:ruined_portal", "minecraft:desert_pyramid", "minecraft:swamp_hut", "terralith:fortified_ruins"),
                    "bosses", list("random", "apotheosis:frost_revenant", "apotheosis:ember_tyrant"), "mobs", list("minecraft:stray", "minecraft:skeleton", "minecraft:zombie", "minecraft:husk")));
        }
        if (what.equals("arena_profile") || what.equals("arena_loot_tier") || what.equals("arena_make")) {
            return sharedAnswer(what, act, server, old);
        }
        boolean read = what.equals("arena_get") || what.equals("arena_live");
        if (!read) {
            String rank = str(act, "rank");
            if (!rank.equals("ADMIN") && !rank.equals("OWNER")) {
                return answer(false, "Refused: only Admins and Owners may do that.", null);
            }
            if (old) {
                return answer(false, "This needs BSP Region Guard 0.11.0 and BSP-Core 1.31.0 on this server.", null);
            }
        }
        if (a == null && !what.equals("arena_crashed")) {
            return answer(false, read ? "There is no arena " + str(act, "arena") + " in " + str(act, "dim") + " any more." : "No arena named '" + str(act, "arena") + "' in " + str(act, "dim") + ".", null);
        }
        switch (what) {
            case "arena_get" -> {
                return answer(true, "", whole(a, now));
            }
            case "arena_live" -> {
                return answer(true, "", liveData(a, now));
            }
            case "arena_set" -> {
                return set(a, act, now);
            }
            case "arena_regrow" -> {
                tick(a, now);
                if (a.runUntil > now) {
                    return answer(false, "Not while a battle or raid is on in " + a.name + ".", obj("arena", a.id, "live", liveData(a, now)));
                }
                synchronized (DemoArenas.class) {
                    a.regrowFrom = now;
                    a.changedAt = now;
                }
                return answer(true, a.name + " is regrowing its terrain" + (str(act, "profile").isEmpty() ? "." : " from " + str(act, "profile") + "."), obj("arena", a.id, "live", liveData(a, now)));
            }
            case "arena_start" -> {
                tick(a, now);
                if (a.runUntil > now) {
                    return answer(false, "A battle is already running in " + a.id + ": " + mmss((a.runUntil - now) / 1000) + " left.", obj("arena", a.id, "live", liveData(a, now)));
                }
                if (regrowing(a, now) >= 0) {
                    return answer(false, a.id + " is regrowing its terrain: " + regrowing(a, now) + "%. Start the battle when it's done.", obj("arena", a.id, "live", liveData(a, now)));
                }
                int seconds = act.has("seconds") ? act.get("seconds").getAsInt() : a.length;
                synchronized (DemoArenas.class) {
                    a.length = seconds;
                    a.version++;
                    a.changedAt = now;
                    if (a.raid) {
                        a.startAt = now + 10_000L;
                        if (a.signed.isEmpty()) {
                            a.signed.addAll(List.of("Vexa", "ObsidianOtter", "TallyHo", "Juniper_K"));
                        }
                    } else {
                        a.runUntil = now + seconds * 1000L;
                        a.people.clear();
                        for (String n : new String[]{"Pixl", "Kestrel_88", "Ivy_Rook", "RuneSmith"}) {
                            a.people.add(new String[]{n, "in"});
                        }
                    }
                }
                event(a, "started", obj("seconds", seconds, "fighters", list("Pixl", "Kestrel_88", "Ivy_Rook", "RuneSmith")));
                return answer(true, a.raid ? "The raid in " + a.name + " starts in 10 seconds." : "Battle in " + a.id + " started: " + mmss(seconds) + ", 4 fighters.", obj("arena", a.id, "live", liveData(a, now)));
            }
            case "arena_stop" -> {
                tick(a, now);
                if (a.runUntil <= now && a.startAt <= now) {
                    return answer(false, "No battle is running in " + a.id + ".", obj("arena", a.id, "live", liveData(a, now)));
                }
                boolean starting = a.startAt > now;
                synchronized (DemoArenas.class) {
                    a.runUntil = 0;
                    a.startAt = 0;
                    a.people.clear();
                    a.version++;
                    a.changedAt = now;
                }
                if (!starting) {
                    event(a, "ended", obj("reason", "STOPPED", "places", list()));
                }
                return answer(true, starting ? "The raid start in " + a.name + " was cancelled. The sign-ups stay." : "Battle in " + a.id + " stopped. PvP is off.", obj("arena", a.id, "live", liveData(a, now)));
            }
            case "arena_crashed" -> {
                String who = str(act, "player");
                for (A x : mine) {
                    for (String[] p : x.people) {
                        if (p[0].equalsIgnoreCase(who) && (p[1].equals("missing") || p[1].equals("away") || p[1].equals("out") && !x.raid)) {
                            synchronized (DemoArenas.class) {
                                p[1] = "crashed";
                                x.changedAt = now;
                            }
                            return answer(true, p[0] + " is marked as crashed: they are not penalised.", obj("arena", x.id, "live", liveData(x, now)));
                        }
                    }
                }
                return answer(false, who + " did not log out of a battle or raid.", obj("arena", str(act, "arena")));
            }
            case "arena_signup", "arena_signup_cancel" -> {
                boolean up = what.equals("arena_signup");
                String name = Demo.nameOf(str(act, "player"));
                if (!a.raid) {
                    return answer(false, a.name + " isn't an extraction arena.", obj("arena", a.id, "live", liveData(a, now)));
                }
                synchronized (DemoArenas.class) {
                    if (up && name == null) {
                        return answer(false, "That player isn't on this server.", obj("arena", a.id, "live", liveData(a, now)));
                    }
                    String n = name == null ? a.signed.stream().filter(s -> id(s).toString().equals(str(act, "player"))).findFirst().orElse(null) : name;
                    if (up ? a.signed.contains(n) : n == null || !a.signed.remove(n)) {
                        return answer(false, up ? n + " is signed up already." : "They aren't signed up for a raid.", obj("arena", a.id, "live", liveData(a, now)));
                    }
                    if (up) {
                        a.signed.add(n);
                    }
                    a.changedAt = now;
                    event(a, "signup", obj("player", id(n), "playerName", n, "change", up ? "SIGNED_UP" : "CANCELLED", "signedUp", a.signed.size()));
                    return answer(true, up ? n + " is signed up for the next raid in " + a.name + "." : n + " is off the sign-up.", obj("arena", a.id, "live", liveData(a, now)));
                }
            }
            default -> {
                return answer(false, "This server does not know that action; is it on the same version as the panel?", null);
            }
        }
    }


    // ------------------------------------------------------------------ the settings pages (SU-191)

    private static final List<JsonObject> PROFILES = new ArrayList<>(List.of(obj("id", "frozen_wastes", "name", "Frozen wastes", "json", "{\"hills\":\"jagged\",\"biomes\":[\"minecraft:snowy_plains\"]}"),
            obj("id", "rolling_tundra", "name", "Rolling tundra", "json", "{\"hills\":\"rolling\",\"biomes\":[\"minecraft:snowy_taiga\"]}")));
    private static final List<JsonObject> TIERS = new ArrayList<>(List.of(obj("key", "common", "name", "Common", "colour", 0x9AA3B5, "lootr", true, "tables", list("minecraft:chests/simple_dungeon"), "guardScale", 1.0),
            obj("key", "rare", "name", "Rare", "colour", 0x19D3B0, "lootr", true, "tables", list("minecraft:chests/stronghold_corridor"), "guardScale", 1.25),
            obj("key", "epic", "name", "Epic", "colour", 0xB58CFF, "lootr", false, "tables", list("minecraft:chests/end_city_treasure"), "guardScale", 1.5)));

    private static JsonArray copy(List<JsonObject> l) {
        JsonArray a = new JsonArray();
        l.forEach(o -> a.add(o.deepCopy()));
        return a;
    }

    private static synchronized JsonObject sharedAnswer(String what, JsonObject act, String server, boolean old) {
        String rank = str(act, "rank");
        if (!rank.equals("ADMIN") && !rank.equals("OWNER")) {
            return answer(false, "Refused: only Admins and Owners may do that.", null);
        }
        if (old) {
            return answer(false, "This needs BSP Region Guard 0.11.0 and BSP-Core 1.31.0 on this server.", null);
        }
        if (what.equals("arena_make")) {
            String region = str(act, "region");
            if (ALL.stream().anyMatch(x -> x.server.equals(server) && x.id.equals(region))) {
                return answer(false, region + " is an arena already.", obj("arena", region, "version", 1, "now", JsonNull.INSTANCE));
            }
            A made = new A(server, str(act, "dim"), region, region.substring(0, 1).toUpperCase() + region.substring(1).replace('_', ' '), false, "box", 0, 100, 60, 100, 163, 100, 163);
            ALL.add(made);
            return answer(true, "Region " + region + " is now a arena region.", obj("arena", region, "version", made.version, "now", whole(made, System.currentTimeMillis())));
        }
        boolean ok = true;
        String said;
        if (what.equals("arena_loot_tier")) {
            JsonObject t = TIERS.stream().filter(x -> str(x, "key").equals(str(act, "tier"))).findFirst().orElse(null);
            String v = str(act, "value");
            if (t == null) {
                ok = false;
                said = "No loot tier " + str(act, "tier") + ".";
            } else {
                switch (str(act, "edit")) {
                    case "name" -> t.addProperty("name", v);
                    case "chest" -> t.addProperty("lootr", v.equals("lootr"));
                    case "scale" -> t.addProperty("guardScale", Double.parseDouble(v));
                    case "add" -> t.getAsJsonArray("tables").add(v);
                    default -> {
                        JsonArray keep = new JsonArray();
                        t.getAsJsonArray("tables").forEach(x -> {
                            if (!x.getAsString().equals(v)) {
                                keep.add(x);
                            }
                        });
                        t.add("tables", keep);
                    }
                }
                said = str(t, "name") + ": saved.";
            }
        } else {
            String op = str(act, "op"), name = str(act, "name"), pid = name.toLowerCase().replaceAll("[^a-z0-9]+", "_");
            JsonObject p = PROFILES.stream().filter(x -> str(x, "id").equals(str(act, op.equals("copy") ? "from" : "profile"))).findFirst().orElse(null);
            switch (op) {
                case "create", "copy" -> {
                    if (pid.isEmpty() || PROFILES.stream().anyMatch(x -> str(x, "id").equals(pid))) {
                        ok = false;
                        said = pid.isEmpty() ? "A profile needs a name." : "A profile called " + name + " already exists.";
                    } else if (op.equals("copy") && p == null) {
                        ok = false;
                        said = "No profile called " + str(act, "from") + ".";
                    } else {
                        PROFILES.add(obj("id", pid, "name", name, "json", op.equals("copy") ? str(p, "json") : "{\"hills\":\"rolling\",\"biomes\":[\"minecraft:plains\"]}"));
                        said = "Profile " + name + " made.";
                    }
                }
                case "delete" -> {
                    ok = p != null && PROFILES.remove(p);
                    said = ok ? "Profile " + str(p, "name") + " deleted." : "No profile called " + str(act, "profile") + ".";
                }
                default -> {
                    ok = p != null && str(act, "setting").contains(" ");
                    if (ok) {
                        JsonObject j = com.google.gson.JsonParser.parseString(str(p, "json")).getAsJsonObject();
                        String[] kv = str(act, "setting").split(" ", 2);
                        j.addProperty(kv[0], kv[1]);
                        p.addProperty("json", j.toString());
                    }
                    said = ok ? str(p, "name") + ": " + str(act, "setting") + "." : p == null ? "No profile called " + str(act, "profile") + "." : "A setting is a name and its value, as hills rolling.";
                }
            }
        }
        return answer(ok, said, obj("server", server, "profiles", copy(PROFILES), "lootTiers", copy(TIERS)));
    }

    private static JsonObject at(A a, JsonObject c) {
        if (!c.has("spot") || c.get("spot").isJsonNull()) {
            return null;
        }
        JsonObject sp = c.getAsJsonObject("spot");
        return obj("dimension", a.dim, "x", sp.get("x"), "y", sp.get("y"), "z", sp.get("z"), "yaw", sp.has("yaw") ? sp.get("yaw") : 180f, "pitch", sp.has("pitch") ? sp.get("pitch") : 0f);
    }

    private static void drop(JsonArray list, int index) {
        if (index < 0 || index >= list.size()) {
            throw new IllegalArgumentException("There is no number " + (index + 1) + ".");
        }
        list.remove(index);
    }

    /** {@code arena_set}: the changes in order on the made-up arena, stopping at the first one refused, as the game server does. */
    private static synchronized JsonObject set(A a, JsonObject act, long now) {
        whole(a, now);
        List<String> saved = new ArrayList<>(), not = new ArrayList<>();
        String stopped = null;
        boolean stale = act.get("version").getAsInt() != a.version;
        JsonArray changes = act.getAsJsonArray("changes");
        if (stale) {
            changes.forEach(c -> not.add(str(c.getAsJsonObject(), "what")));
        }
        for (int i = 0; !stale && i < changes.size(); i++) {
            JsonObject c = changes.get(i).getAsJsonObject(), b = a.base;
            String what = str(c, "what");
            if (stopped != null) {
                not.add(what);
                continue;
            }
            try {
                boolean running = a.runUntil > now;
                JsonObject battle = b.getAsJsonObject("battle"), box = b.getAsJsonObject("box"), sky = b.getAsJsonObject("sky"), terrain = b.getAsJsonObject("terrain");
                JsonObject raid = b.get("raid").isJsonObject() ? b.getAsJsonObject("raid") : null;
                switch (what) {
                    case "mode" -> {
                        if (running) {
                            throw new IllegalArgumentException("Not while a battle or raid is on in " + a.name + ".");
                        }
                        a.raid = c.get("extraction").getAsBoolean();
                        if (a.raid && raid == null) {
                            b.add("raid", obj("min", 2, "max", 12, "autoStart", false, "everySeconds", 2700, "regrow", true, "spread", 24, "openAfter", 120, "openAtRandom", true, "points", list()));
                        }
                    }
                    case "pvp" -> battle.add("pvp", c.get("on"));
                    case "combat_log" -> battle.add("combatLog", c.get("on"));
                    case "login_time" -> {
                        if (c.get("seconds").getAsInt() < 0 || c.get("seconds").getAsInt() > 86_400) {
                            throw new IllegalArgumentException("A login time is from 0 seconds to 24 hours.");
                        }
                        battle.add("loginSeconds", c.get("seconds"));
                    }
                    case "shape" -> {
                        if (!List.of("box", "circle", "hexagon").contains(str(c, "shape")) || running) {
                            throw new IllegalArgumentException(running ? "Not while a battle runs in " + a.name + "." : "A shape is box, circle or hexagon.");
                        }
                        b.add("shape", c.get("shape"));
                        b.addProperty("radius", str(c, "shape").equals("box") ? 0 : (box.get("maxX").getAsInt() - box.get("minX").getAsInt() + 1) / 2);
                    }
                    case "height" -> {
                        if (c.get("bottom").getAsInt() >= c.get("top").getAsInt() || running) {
                            throw new IllegalArgumentException(running ? "Not while a battle runs in " + a.name + "." : "The top must be above the bottom.");
                        }
                        box.add("minY", c.get("bottom"));
                        box.add("maxY", c.get("top"));
                    }
                    case "exit" -> battle.add("exit", at(a, c));
                    case "podium" -> b.getAsJsonObject("podium").add(List.of("first", "second", "third").get(c.get("place").getAsInt() - 1), at(a, c));
                    case "announce" -> b.getAsJsonObject("podium").add("announce", c.get("announce"));
                    case "sky" -> {
                        String[] w = str(c, "setting").split(" ");
                        switch (w[0]) {
                            case "on", "off" -> sky.addProperty("on", w[0].equals("on"));
                            case "style" -> sky.addProperty("style", w[1]);
                            case "height" -> sky.addProperty("height", Integer.parseInt(w[1]));
                            case "offset" -> {
                                sky.addProperty("east", Integer.parseInt(w[1]));
                                sky.addProperty("south", Integer.parseInt(w[2]));
                            }
                            case "size" -> sky.addProperty("size", Double.parseDouble(w[1]));
                            default -> throw new IllegalArgumentException("Sky: on, off, style, height, offset or size.");
                        }
                    }
                    case "camera_add" -> {
                        JsonArray cams = b.getAsJsonArray("cameras");
                        if (cams.size() >= 8) {
                            throw new IllegalArgumentException(a.name + " has 8 cameras already.");
                        }
                        cams.add(obj("name", str(c, "name").isEmpty() ? "Camera " + (cams.size() + 1) : str(c, "name"), "spot", at(a, c), "facing", "north"));
                    }
                    case "camera_delete" -> drop(b.getAsJsonArray("cameras"), c.get("number").getAsInt() - 1);
                    case "camera_rename" -> b.getAsJsonArray("cameras").get(c.get("number").getAsInt() - 1).getAsJsonObject().add("name", c.get("name"));
                    case "tier_add" -> b.getAsJsonArray("insurance").add(obj("name", "Tier " + (b.getAsJsonArray("insurance").size() + 1), "percent", 50, "price", 500, "coins", false));
                    case "tier_delete" -> drop(b.getAsJsonArray("insurance"), c.get("number").getAsInt() - 1);
                    case "tier_set" -> {
                        JsonObject t = b.getAsJsonArray("insurance").get(c.get("number").getAsInt() - 1).getAsJsonObject();
                        String v = c.get("value").getAsString();
                        switch (str(c, "field")) {
                            case "name" -> t.addProperty("name", v);
                            case "percent" -> {
                                if (Integer.parseInt(v) < 1 || Integer.parseInt(v) > 100) {
                                    throw new IllegalArgumentException("A chance is 1 to 100 percent.");
                                }
                                t.addProperty("percent", Integer.parseInt(v));
                            }
                            case "price" -> t.addProperty("price", Long.parseLong(v));
                            default -> t.addProperty("coins", v.equals("coins"));
                        }
                    }
                    case "profile_use" -> {
                        JsonArray keep = new JsonArray();
                        terrain.getAsJsonArray("profiles").forEach(x -> {
                            if (!x.getAsString().equals(str(c, "profile"))) {
                                keep.add(x);
                            }
                        });
                        if (c.get("on").getAsBoolean()) {
                            keep.add(str(c, "profile"));
                        }
                        terrain.add("profiles", keep);
                    }
                    case "profiles_random" -> terrain.add("random", c.get("random"));
                    case "reroll" -> terrain.addProperty("next", terrain.get("next").getAsString());
                    case "pin_add" -> b.getAsJsonArray("pins").add(obj("structure", c.get("structure"), "x", c.get("x"), "z", c.get("z"), "turn", -1, "tier", "common", "profiles", list(), "guards", list()));
                    case "pin_edit" -> {
                        JsonArray pins = b.getAsJsonArray("pins");
                        int idx = c.get("index").getAsInt();
                        String v = c.has("value") ? c.get("value").getAsString() : "";
                        if (str(c, "edit").equals("del")) {
                            drop(pins, idx);
                        } else {
                            JsonObject p = pins.get(idx).getAsJsonObject();
                            switch (str(c, "edit")) {
                                case "move" -> {
                                    p.addProperty("x", Integer.parseInt(v.split(" ")[0]));
                                    p.addProperty("z", Integer.parseInt(v.split(" ")[1]));
                                }
                                case "turn" -> p.addProperty("turn", Integer.parseInt(v));
                                case "tier" -> p.addProperty("tier", v);
                                default -> p.add("profiles", v.isEmpty() ? list() : list(v));
                            }
                        }
                    }
                    case "guards" -> {
                        JsonArray g = b.getAsJsonArray("pins").get(c.get("pin").getAsInt()).getAsJsonObject().getAsJsonArray("guards");
                        String[] v = (c.has("value") ? c.get("value").getAsString() : "").split(" ");
                        switch (str(c, "edit")) {
                            case "add" -> g.add(obj("kind", v[0], "id", v[1], "count", 1));
                            case "count" -> g.get(Integer.parseInt(v[0])).getAsJsonObject().addProperty("count", Integer.parseInt(v[1]));
                            default -> drop(g, Integer.parseInt(v[0]));
                        }
                    }
                    case "raid" -> {
                        if (raid == null) {
                            throw new IllegalArgumentException(a.name + " isn't an extraction arena. Switch it first: /rg arena mode " + a.id + " extraction.");
                        }
                        String v = c.get("value").getAsString();
                        switch (str(c, "setting")) {
                            case "min", "max" -> {
                                raid.addProperty(str(c, "setting"), Integer.parseInt(v));
                                a.min = raid.get("min").getAsInt();
                            }
                            case "auto" -> raid.addProperty("autoStart", v.equals("on") || v.equals("true"));
                            case "regrow" -> raid.addProperty("regrow", v.equals("on") || v.equals("true"));
                            case "spread" -> raid.addProperty("spread", Integer.parseInt(v));
                            case "every", "open-after" -> {
                                String[] t = v.split(":");
                                raid.addProperty(str(c, "setting").equals("every") ? "everySeconds" : "openAfter", t.length == 2 ? Integer.parseInt(t[0]) * 60 + Integer.parseInt(t[1]) : Integer.parseInt(v));
                            }
                            default -> raid.addProperty("openAtRandom", v.equals("random"));
                        }
                    }
                    case "point_add" -> {
                        if (raid == null) {
                            throw new IllegalArgumentException(a.name + " isn't an extraction arena with corners.");
                        }
                        int x = c.get("x").getAsInt(), z = c.get("z").getAsInt();
                        if (x < box.get("minX").getAsInt() || x > box.get("maxX").getAsInt() || z < box.get("minZ").getAsInt() || z > box.get("maxZ").getAsInt()) {
                            throw new IllegalArgumentException("That spot is outside " + a.name + ".");
                        }
                        raid.getAsJsonArray("points").add(obj("kind", c.get("kind"), "x", x, "z", z, "place", str(c, "kind").equals("door") ? (str(c, "place").isEmpty() ? "any" : str(c, "place")) : "",
                                "grown", false, "fits", true, "why", "", "at", null, "state", "closed"));
                    }
                    case "point_move" -> {
                        JsonObject p = raid.getAsJsonArray("points").get(c.get("number").getAsInt() - 1).getAsJsonObject();
                        p.add("x", c.get("x"));
                        p.add("z", c.get("z"));
                        p.add("at", JsonNull.INSTANCE);
                        p.addProperty("fits", true);
                        p.addProperty("why", "");
                    }
                    case "point_place" -> raid.getAsJsonArray("points").get(c.get("number").getAsInt() - 1).getAsJsonObject().add("place", c.get("place"));
                    case "point_delete" -> drop(raid.getAsJsonArray("points"), c.get("number").getAsInt() - 1);
                    case "time_add", "time_edit" -> {
                        JsonArray times = b.getAsJsonObject("schedule").getAsJsonArray("times");
                        String time = str(c, "time");
                        if (!time.matches("([01]\\d|2[0-3]):[0-5]\\d")) {
                            throw new IllegalArgumentException("A start time is HH:MM, as 18:30.");
                        }
                        JsonObject t = obj("time", time, "days", c.has("days") ? c.get("days") : list(), "lengthSeconds", c.has("length") ? c.get("length").getAsInt() : 0);
                        if (what.equals("time_add")) {
                            if (times.size() >= 200) {
                                throw new IllegalArgumentException(a.name + " has 200 start times already.");
                            }
                            times.add(t);
                        } else {
                            times.set(c.get("number").getAsInt() - 1, t);
                        }
                    }
                    case "time_delete" -> drop(b.getAsJsonObject("schedule").getAsJsonArray("times"), c.get("number").getAsInt() - 1);
                    case "warnings" -> {
                        b.getAsJsonObject("schedule").add("warnings", c.get("minutes"));
                        b.getAsJsonObject("schedule").add("atStart", c.get("atStart"));
                    }
                    case "reach" -> {
                        if (!List.of("off", "server", "network").contains(str(c, "reach"))) {
                            throw new IllegalArgumentException("Announcements go to: off, server or network.");
                        }
                        b.getAsJsonObject("schedule").add("reach", c.get("reach"));
                    }
                    case "min_players" -> {
                        b.getAsJsonObject("schedule").add("minPlayers", c.get("players"));
                        a.min = c.get("players").getAsInt();
                    }
                    default -> throw new IllegalArgumentException("This server does not know the change \"" + what + "\"; is it on the same version as the panel?");
                }
                saved.add(what);
                a.version++;
                a.changedAt = now;
            } catch (RuntimeException e) {
                stopped = e instanceof IllegalArgumentException && e.getMessage() != null && !(e instanceof NumberFormatException) ? e.getMessage() : "The panel's " + what + " could not be read.";
                not.add(what);
            }
        }
        boolean ok = !stale && stopped == null;
        String message = ok ? "Saved " + a.id + ": " + String.join(", ", saved) + "."
                : stale ? a.id + " was changed in game since this page read it. Nothing was saved: the page shows it as it is now."
                : stopped + (saved.isEmpty() ? " Nothing was saved." : " Saved before that: " + String.join(", ", saved) + ".") + (not.size() > 1 ? " Not saved: " + String.join(", ", not) + "." : "");
        JsonObject data = obj("arena", a.id, "version", a.version, "saved", list(saved.toArray()), "notSaved", list(not.toArray()), "now", whole(a, now));
        if (stale) {
            data.addProperty("stale", true);
        }
        return answer(ok, message, data);
    }

    /** As if someone changed the arena in game: its version moves (the demo's and the tests' stale save). */
    static synchronized void touch(String server, String id) {
        ALL.stream().filter(x -> x.server.equals(server) && x.id.equals(id)).forEach(x -> {
            x.version++;
            x.changedAt = System.currentTimeMillis();
        });
    }

    private static JsonObject liveData(A a, long now) {
        JsonObject w = whole(a, now);
        JsonArray points = new JsonArray();
        if (w.get("raid").isJsonObject()) {
            for (JsonElement p : w.getAsJsonObject("raid").getAsJsonArray("points")) {
                points.add(obj("kind", p.getAsJsonObject().get("kind"), "state", p.getAsJsonObject().get("state")));
            }
        }
        return obj("version", a.version, "live", w.get("live"), "regrowing", regrowing(a, now), "points", points, "nextStart", nextStart(a, now));
    }

    private static String mmss(long s) {
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }

    // ------------------------------------------------------------------ the live feed

    private static volatile com.mrgregles.bsp_staff_panel.arenas.ArenaDesk desk;
    private static int n;

    private static void event(A a, String event, JsonObject fields) {
        com.mrgregles.bsp_staff_panel.arenas.ArenaDesk d = desk;
        if (d == null) {
            return;
        }
        long at = System.currentTimeMillis();
        JsonObject o = obj("type", "arena", "v", 1, "uid", "demo-" + at + "-" + (++n), "at", at, "server", a.server, "event", event, "dim", a.dim, "arena", a.id, "arenaName", a.name, "raid", a.raid);
        fields.entrySet().forEach(e -> o.add(e.getKey(), e.getValue()));
        d.acceptMessage("x\n" + at + "\n" + a.server + "\narena\n" + o);
    }

    /** Made-up lines for the live feed: a few at once, then one every eight seconds. Returns how to stop them. */
    static Runnable feed(com.mrgregles.bsp_staff_panel.arenas.ArenaDesk to) {
        desk = to;
        A colosseum = ALL.get(0), ashPit = ALL.get(1), quarry = ALL.get(2), ruins = ALL.get(4);
        List<Runnable> made = List.of(
                () -> event(quarry, "started", obj("seconds", 900, "fighters", list("a", "b", "c", "d", "e", "f", "g", "h", "i"))),
                () -> event(ashPit, "ended", obj("reason", "TIMER", "places", list("Kestrel_88", "Ivy_Rook", "Pebble_Jo"))),
                () -> event(colosseum, "started", obj("seconds", 300, "fighters", list("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l"))),
                () -> event(quarry, "death", obj("player", id("Pebble_Jo"), "playerName", "Pebble_Jo", "killer", "", "killerName", "")),
                () -> event(quarry, "exit", obj("player", id("RuneSmith"), "playerName", "RuneSmith", "how", "DOOR", "kept", 6, "lost", 0)),
                () -> event(ruins, "announced", obj("stage", "1", "startMillis", T0 + 25_000L, "reach", "network", "text", "Twilight Ruins starts in 1 minute")),
                () -> event(ruins, "signup", obj("player", id("Juniper_K"), "playerName", "Juniper_K", "change", "SIGNED_UP", "signedUp", 5)),
                () -> event(colosseum, "death", obj("player", id("Mossy_Fen"), "playerName", "Mossy_Fen", "killer", id("BrickLayerTom"), "killerName", "BrickLayerTom")),
                () -> event(quarry, "extracted", obj("player", id("Kestrel_88"), "playerName", "Kestrel_88", "stacks", 9, "used", 9, "slots", 27, "point", 2)));
        made.forEach(Runnable::run);
        com.mrgregles.bsp_staff_panel.arenas.ArenaDesk d = to;
        d.acceptMessage("x\n0\nFrostwarf\narena\n" + obj("type", "raidkit", "v", 1, "uid", "demo-kit-1", "at", System.currentTimeMillis(), "server", "Frostwarf", "event", "bought",
                "player", id("Newbie_Sam"), "playerName", "Newbie_Sam", "part", "KIT", "id", "scout", "name", "Scout kit", "staff", false, "by", ""));
        java.util.concurrent.ScheduledExecutorService ex = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "demo-arenas");
            t.setDaemon(true);
            return t;
        });
        String[] names = {"Ivy_Rook", "BrickLayerTom", "Juniper_K", "Newbie_Sam", "Kestrel_88"};
        ex.scheduleAtFixedRate(() -> {
            try {
                long now = System.currentTimeMillis();
                int k = (int) (now / 8000 % 5);
                A where = quarry.runUntil > now ? quarry : colosseum.runUntil > now ? colosseum : null;
                if (where == null) {
                    return;
                }
                String who = names[k];
                if (where.raid) {
                    event(where, k % 2 == 0 ? "extracted" : "exit", k % 2 == 0 ? obj("player", id(who), "playerName", who, "stacks", 2 + k, "used", 4 + k, "slots", 27, "point", 1 + k % 3)
                            : obj("player", id(who), "playerName", who, "how", "GATEWAY", "kept", 5 + k, "lost", 0));
                } else {
                    event(where, "death", obj("player", id(who), "playerName", who, "killer", id("Kip"), "killerName", "Kip"));
                }
            } catch (RuntimeException e) {
                System.err.println("[demo] arena feed: " + e);
            }
        }, 8, 8, java.util.concurrent.TimeUnit.SECONDS);
        return ex::shutdownNow;
    }
}
