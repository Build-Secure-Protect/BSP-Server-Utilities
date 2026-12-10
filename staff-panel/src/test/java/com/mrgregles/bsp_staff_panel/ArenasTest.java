package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.act.Actions;
import com.mrgregles.bsp_staff_panel.arenas.ArenaDesk;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.feed.Feed;
import com.mrgregles.bsp_staff_panel.store.Account;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The ARENAS tab's desk (SU-190; D895, D901, D902, D905, D907): the board for every rank, with who is in each arena read
 * once a minute and shared; an arena whole and its live part, one look shared by everyone watching; the live feed's lines
 * in plain words, newest first, the last 500, only what the game servers signed; START, STOP, CRASHED and the sign-ups for
 * Admins and Owners on a server whose versions carry the controls, each a line for the panel's log. The made-up game
 * servers are {@link DemoArenas}, as {@code --demo} answers.
 */
class ArenasTest {
    static final byte[] KEY = new byte[32];
    static final String OW = "minecraft:overworld";

    /** A desk over a feed with the demo's five servers, the actions answered by the demo's arenas. */
    private static final class Rig {
        final Feed feed = new Feed(System::currentTimeMillis);
        final List<JsonObject> sent = new CopyOnWriteArrayList<>();
        final Actions actions;
        final ArenaDesk desk;

        Rig() {
            Actions[] a = new Actions[1];
            a[0] = new Actions(KEY, (uid, at, kind, payload) -> {
                JsonObject act = JsonParser.parseString(new String(Base64.getUrlDecoder().decode(payload.substring(0, payload.indexOf('.'))), StandardCharsets.UTF_8)).getAsJsonObject();
                sent.add(act);
                JsonObject rg = DemoArenas.answer(act.get("action").getAsString(), act, act.get("server").getAsString());
                JsonObject ans = new JsonObject();
                ans.addProperty("id", uid);
                ans.add("ok", rg.get("ok"));
                ans.add("message", rg.get("message"));
                if (!rg.get("data").isJsonNull()) {
                    ans.add("data", rg.get("data"));
                }
                new Thread(() -> a[0].acceptMessage(Actions.line("x", at, "answer", Signed.seal(KEY, ans.toString())))).start();
            }, System::currentTimeMillis, 3);
            actions = a[0];
            desk = new ArenaDesk(feed, () -> actions, System::currentTimeMillis, null);
            snapshots();
        }

        void snapshots() {
            long now = System.currentTimeMillis();
            String[][] servers = {{"Stormfall", "Pixl"}, {"Frostwarf", "Kestrel_88"}, {"Moongrove", "Vexa"}, {"Boulderbrook", "TallyHo"}, {"BSP-Spawn", "RuneSmith"}, {"Sanctuary"}};
            for (String[] s : servers) {
                JsonObject o = new JsonObject();
                o.addProperty("v", 1);
                o.addProperty("server", s[0]);
                o.addProperty("at", now);
                o.addProperty("answers", true);
                JsonArray ps = new JsonArray();
                for (int i = 1; i < s.length; i++) {
                    JsonObject p = new JsonObject();
                    p.addProperty("id", UUID.nameUUIDFromBytes(s[i].getBytes()).toString());
                    p.addProperty("name", s[i]);
                    ps.add(p);
                }
                o.add("players", ps);
                DemoArenas.snapshot(s[0], o, now); // nothing for Sanctuary: it has no arenas
                feed.accept(s[0], now, o.toString());
            }
        }

        long count(String action) {
            return sent.stream().filter(s -> s.get("action").getAsString().equals(action)).count();
        }
    }

    private static Account account(Rank rank) {
        Account a = new Account();
        a.email = rank.name().toLowerCase() + "@test";
        a.mcName = "Staff_" + rank.name();
        a.rank = rank;
        return a;
    }

    private static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static JsonObject server(JsonObject board, String name) {
        for (JsonElement e : board.getAsJsonArray("servers")) {
            if (e.getAsJsonObject().get("server").getAsString().equals(name)) {
                return e.getAsJsonObject();
            }
        }
        return null;
    }

    private static JsonObject arena(JsonObject server, String id) {
        for (JsonElement e : server.getAsJsonArray("list")) {
            if (e.getAsJsonObject().get("id").getAsString().equals(id)) {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError(id);
    }

    private static String uid(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes()).toString();
    }

    @Test
    void every_rank_reads_the_board_with_who_is_in_each_arena() {
        Rig r = new Rig();
        JsonObject board = r.desk.board(account(Rank.MODERATOR));
        assertTrue(board.get("ok").getAsBoolean(), "a Moderator reads the board (D895)");
        assertEquals("Europe/London", board.get("zone").getAsString(), "the network's arena time zone, from the arenas read (D909)");
        assertEquals(5, board.getAsJsonArray("servers").size(), "every server that reads its arenas; Sanctuary has none");
        JsonObject storm = server(board, "Stormfall");
        assertNotNull(storm);
        assertTrue(storm.get("ctl").getAsBoolean() && storm.get("api").getAsInt() == 13 && storm.get("rkV").getAsInt() == 2, "a server whose versions carry the controls");
        JsonObject col = arena(storm, "colosseum");
        assertEquals("pvp", col.get("mode").getAsString());
        assertTrue(col.has("secondsLeft") && col.has("fighters") && col.has("nextStart") && !col.has("battle"), "each arena in a few numbers, as its snapshot has them (D901)");
        JsonObject next = storm.getAsJsonArray("next").get(0).getAsJsonObject();
        assertEquals("ash_pit", next.get("arenaId").getAsString(), "its starts of the next 24 hours");
        assertTrue(next.get("startMillis").getAsLong() > System.currentTimeMillis());
        assertTrue(storm.getAsJsonObject("people").has(OW + "|colosseum") && storm.getAsJsonObject("people").has(OW + "|ash_pit"), "who is in each arena, by its world and id");
        JsonObject info = storm.getAsJsonObject("info").getAsJsonObject(OW + "|ash_pit");
        assertEquals("network", info.get("reach").getAsString(), "what an upcoming event's card says of its arena (R1)");
        assertEquals(3, info.getAsJsonArray("warnings").size());
        assertTrue(info.get("atStart").getAsBoolean() && info.get("minPlayers").getAsInt() == 2 && info.get("seconds").getAsInt() > 0);
        JsonObject spawn = server(board, "BSP-Spawn");
        assertFalse(spawn.get("ctl").getAsBoolean(), "a server on older versions is read only (D905)");
        assertEquals(12, spawn.get("api").getAsInt());
        assertEquals(1, r.count("arenas_list") / 5, "each server's arenas read once");
        long before = r.sent.size();
        assertTrue(r.desk.board(account(Rank.ADMIN)).get("ok").getAsBoolean());
        assertEquals(before, r.sent.size(), "kept a minute and shared: a second look asks no game server");
        r.desk.forget("Stormfall");
        r.desk.board(account(Rank.OWNER));
        assertEquals(before + 1, r.sent.size(), "an arena changed there: that server alone is read again");
        assertEquals("Stormfall", r.sent.get(r.sent.size() - 1).get("server").getAsString());
    }

    @Test
    void a_running_raid_shows_its_raiders_and_a_starting_one_who_signed_up() {
        Rig r = new Rig();
        JsonObject frost = server(r.desk.board(account(Rank.MODERATOR)), "Frostwarf");
        JsonArray quarry = frost.getAsJsonObject("people").getAsJsonArray("bsp:mining|frozen_quarry");
        assertEquals(9, quarry.size(), "the raid's raiders");
        assertEquals("Kestrel_88", quarry.get(0).getAsJsonArray().get(0).getAsString());
        assertEquals("out", quarry.get(0).getAsJsonArray().get(1).getAsString(), "each with how they stand");
        assertEquals(0, frost.getAsJsonObject("people").getAsJsonArray(OW + "|glacier_vault").size(), "a quiet arena has nobody in it");
    }

    @Test
    void an_arena_is_read_whole_and_its_live_part_is_shared() {
        Rig r = new Rig();
        Account mod = account(Rank.MODERATOR);
        JsonObject a = r.desk.arena(mod, "stormfall", OW, "colosseum");
        assertTrue(a.get("ok").getAsBoolean(), "a Moderator reads an arena whole, the server named in any case: " + a);
        assertEquals("Stormfall", a.get("server").getAsString());
        assertTrue(a.get("ctl").getAsBoolean());
        assertEquals("Colosseum", a.getAsJsonObject("arena").get("name").getAsString());
        assertTrue(a.getAsJsonObject("arena").has("battle") && a.getAsJsonObject("arena").has("schedule"), "by Region Guard's own names");
        JsonObject one = r.desk.live(mod, "Stormfall", OW, "colosseum"), two = r.desk.live(account(Rank.ADMIN), "Stormfall", OW, "colosseum");
        assertTrue(one.get("ok").getAsBoolean() && two.get("ok").getAsBoolean() && one.has("live") && one.has("version") && one.has("regrowing") && one.has("points"));
        assertEquals(1, r.count("arena_live"), "one look serves everyone watching for a second and a half (D901)");
        assertEquals(one.get("readAt").getAsLong(), two.get("readAt").getAsLong());
        assertFalse(r.desk.arena(mod, "Stormfall", OW, "No Such!").get("ok").getAsBoolean(), "an id that is not one is never sent");
        assertFalse(r.desk.live(mod, "Stormfall", "nowhere", "colosseum").get("ok").getAsBoolean());
        assertEquals(1, r.count("arena_get"));
        JsonObject gone = r.desk.arena(mod, "Stormfall", OW, "old_pit");
        assertFalse(gone.get("ok").getAsBoolean());
        assertTrue(gone.get("message").getAsString().contains("There is no arena old_pit"), "the game server's own words for an arena that is gone");
        JsonObject off = r.desk.arena(mod, "Sanctuary", OW, "colosseum");
        assertTrue(off.get("message").getAsString().startsWith("Sanctuary is not sending to the panel now, or its Region Guard does not answer for arenas"), "a server that does not read arenas");
    }

    private static String event(String server, String uid, String rest) {
        return "x\n0\n" + server + "\narena\n{\"v\":1,\"uid\":\"" + uid + "\",\"at\":" + System.currentTimeMillis() + ",\"server\":\"" + server + "\"," + rest + "}";
    }

    private static final String COL = "\"type\":\"arena\",\"dim\":\"" + OW + "\",\"arena\":\"colosseum\",\"arenaName\":\"Colosseum\",\"raid\":false,";
    private static final String QUARRY = "\"type\":\"arena\",\"dim\":\"bsp:mining\",\"arena\":\"frozen_quarry\",\"arenaName\":\"Frozen Quarry\",\"raid\":true,";

    @Test
    void the_feed_says_each_event_in_plain_words_newest_first() {
        Rig r = new Rig();
        List<JsonObject> heard = new ArrayList<>();
        r.desk.onEvent(heard::add);
        String[][] events = {
                {COL + "\"event\":\"started\",\"seconds\":300,\"fighters\":[\"a\",\"b\",\"c\"]", "st", "Battle started: 3 fighters, 5:00"},
                {QUARRY + "\"event\":\"started\",\"seconds\":900,\"fighters\":[\"a\"]", "st", "Raid started: 1 raider, 15:00"},
                {COL + "\"event\":\"death\",\"playerName\":\"Mossy_Fen\",\"killerName\":\"BrickLayerTom\"", "de", "Mossy_Fen was killed by BrickLayerTom"},
                {QUARRY + "\"event\":\"death\",\"playerName\":\"Pebble_Jo\",\"killerName\":\"\"", "de", "Pebble_Jo died"},
                {QUARRY + "\"event\":\"signup\",\"playerName\":\"Juniper_K\",\"change\":\"SIGNED_UP\",\"signedUp\":5", "su", "Juniper_K signed up (5 now)"},
                {QUARRY + "\"event\":\"signup\",\"playerName\":\"Kip\",\"change\":\"LEFT_SERVER\",\"signedUp\":4", "su", "Kip left the server: off the sign-up (4 now)"},
                {QUARRY + "\"event\":\"extracted\",\"playerName\":\"Kestrel_88\",\"stacks\":9,\"used\":9,\"slots\":27,\"point\":2", "ex", "Kestrel_88 extracted 9 stacks at point 2 (9 of 27)"},
                {QUARRY + "\"event\":\"exit\",\"playerName\":\"RuneSmith\",\"how\":\"DOOR\",\"kept\":6,\"lost\":0", "ex", "RuneSmith left by a secret door: kept 6, lost 0"},
                {QUARRY + "\"event\":\"exit\",\"playerName\":\"Old_Gus\",\"how\":\"MISSING\",\"kept\":0,\"lost\":11", "de", "Old_Gus went missing: kept 0, lost 11"},
                {COL + "\"event\":\"announced\",\"stage\":\"10\",\"reach\":\"network\",\"text\":\"Colosseum starts in 10 minutes\"", "an", "“Colosseum starts in 10 minutes” to the network"},
                {COL + "\"event\":\"ended\",\"reason\":\"TIMER\",\"places\":[\"Kestrel_88\",\"Ivy_Rook\",\"Pebble_Jo\",\"Fourth\"]", "en", "Ended by the timer: 1st Kestrel_88 · 2nd Ivy_Rook · 3rd Pebble_Jo"},
                {COL + "\"event\":\"ended\",\"reason\":\"STOPPED\",\"places\":[]", "en", "Stopped by staff"},
                {"\"type\":\"raidkit\",\"event\":\"bought\",\"playerName\":\"Newbie_Sam\",\"part\":\"KIT\",\"id\":\"scout\",\"name\":\"Scout kit\",\"staff\":false,\"by\":\"\"", "ki", "Newbie_Sam bought the raid kit Scout kit"},
                {"\"type\":\"raidkit\",\"event\":\"cancelled\",\"playerName\":\"Kip\",\"part\":\"PACK\",\"id\":\"deep\",\"name\":\"Deep pack\",\"staff\":true,\"by\":\"Ana_Mod (panel)\"", "ki", "Ana_Mod (panel) cancelled Kip's pack Deep pack"},
                {"\"type\":\"raidkit\",\"event\":\"list\",\"part\":\"KIT\",\"id\":\"scout\",\"name\":\"Scout kit\",\"change\":\"DELETED\",\"by\":\"Ana_Mod\"", "ki", "Ana_Mod deleted the raid kit Scout kit"},
                {"\"type\":\"raidkit\",\"event\":\"settings\",\"by\":\"Ana_Mod\"", "ki", "Ana_Mod changed the raid base slots"}};
        for (int i = 0; i < events.length; i++) {
            assertTrue(r.desk.acceptMessage(event(i % 2 == 0 ? "Stormfall" : "Frostwarf", "u" + i, events[i][0])), "taken: " + events[i][2]);
        }
        JsonArray lines = r.desk.feedLines("", "", "").getAsJsonArray("lines");
        assertEquals(events.length, lines.size(), "every event is a line (D902)");
        assertEquals(events.length, heard.size(), "and each goes to the open pages");
        for (int i = 0; i < events.length; i++) {
            JsonObject l = lines.get(events.length - 1 - i).getAsJsonObject(); // newest first
            assertEquals(events[i][2], l.get("text").getAsString());
            assertEquals(events[i][1], l.get("kind").getAsString(), events[i][2]);
        }
        JsonObject first = lines.get(events.length - 1).getAsJsonObject();
        assertEquals("Colosseum", first.get("arenaName").getAsString());
        assertEquals("Stormfall", first.get("server").getAsString());
        assertFalse(lines.get(0).getAsJsonObject().has("arena"), "a raid kit line belongs to no arena");

        assertTrue(r.desk.acceptMessage(event("Stormfall", "u0", COL + "\"event\":\"death\",\"playerName\":\"Twice\",\"killerName\":\"\"")), "the same event again is dropped");
        assertEquals(events.length, r.desk.feedLines("", "", "").getAsJsonArray("lines").size());
        assertTrue(r.desk.acceptMessage(event("Stormfall", "odd", COL + "\"event\":\"fireworks\"")), "an event with no words is dropped");
        assertEquals(events.length, r.desk.feedLines("", "", "").getAsJsonArray("lines").size());
        assertFalse(r.desk.acceptMessage("x\n0\nStormfall\nsnapshot\n{}"), "another kind of message is not the arenas'");
        assertEquals(3, r.desk.feedLines("stormfall", OW, "colosseum").getAsJsonArray("lines").size(), "one arena's own lines on its own server, for its page (the test sends every other event as Frostwarf's)");

        assertTrue(r.desk.acceptMessage(event("Stormfall", "n1", COL + "\"event\":\"death\",\"playerName\":\"Ev\\u0007il\\u202E§c" + "x".repeat(80) + "\",\"killerName\":\"\"")));
        String text = r.desk.feedLines("", "", "").getAsJsonArray("lines").get(0).getAsJsonObject().get("text").getAsString();
        assertTrue(text.length() <= 32 + " died".length() && !text.contains("\u0007") && !text.contains("‮") && !text.contains("§"), "a name is cleaned and cut: " + text);

        for (int i = 0; i < ArenaDesk.KEPT + 20; i++) {
            r.desk.acceptMessage(event("Stormfall", "many" + i, COL + "\"event\":\"death\",\"playerName\":\"P" + i + "\",\"killerName\":\"\""));
        }
        lines = r.desk.feedLines("", "", "").getAsJsonArray("lines");
        assertEquals(ArenaDesk.KEPT, lines.size(), "the last 500 are kept");
        assertEquals("P" + (ArenaDesk.KEPT + 19) + " died", lines.get(0).getAsJsonObject().get("text").getAsString());
    }

    @Test
    void only_events_the_game_servers_signed_are_taken() {
        Feed feed = new Feed(System::currentTimeMillis, KEY);
        ArenaDesk desk = new ArenaDesk(feed, () -> null, System::currentTimeMillis, KEY);
        String plain = "{\"v\":1,\"uid\":\"s1\",\"at\":" + System.currentTimeMillis() + ",\"server\":\"Stormfall\"," + COL + "\"event\":\"death\",\"playerName\":\"Kip\",\"killerName\":\"\"}";
        assertTrue(desk.acceptMessage("x\n0\nStormfall\narena\n" + plain), "an arena message, but not signed");
        assertEquals(0, desk.feedLines("", "", "").getAsJsonArray("lines").size(), "an unsigned event is dropped");
        assertTrue(desk.acceptMessage("x\n0\nStormfall\narena\n" + Signed.seal(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32}, plain)));
        assertEquals(0, desk.feedLines("", "", "").getAsJsonArray("lines").size(), "nor one signed with another key");
        assertTrue(desk.acceptMessage("x\n0\nFrostwarf\narena\n" + Signed.seal(KEY, plain)));
        assertEquals(0, desk.feedLines("", "", "").getAsJsonArray("lines").size(), "nor one carried under another server's name");
        String old = plain.replace("\"uid\":\"s1\"", "\"uid\":\"s2\"").replaceFirst("\"at\":\\d+", "\"at\":" + (System.currentTimeMillis() - 10 * 60_000L));
        assertTrue(desk.acceptMessage("x\n0\nStormfall\narena\n" + Signed.seal(KEY, old)));
        assertEquals(0, desk.feedLines("", "", "").getAsJsonArray("lines").size(), "nor an old one sent again");
        assertTrue(desk.acceptMessage("x\n0\nStormfall\narena\n" + Signed.seal(KEY, plain)));
        assertEquals(1, desk.feedLines("", "", "").getAsJsonArray("lines").size(), "the signed one is taken");
    }

    @Test
    void only_admins_start_and_stop_and_an_older_server_is_read_only() {
        Rig r = new Rig();
        JsonObject ash = obj("{\"server\":\"Stormfall\",\"dim\":\"" + OW + "\",\"id\":\"ash_pit\"}");
        JsonObject no = r.desk.start(account(Rank.MODERATOR), ash);
        assertFalse(no.get("ok").getAsBoolean());
        assertEquals(ArenaDesk.ADMINS, no.get("message").getAsString(), "a Moderator starts nothing (D895)");
        assertEquals("tried to start arena ash_pit on Stormfall", no.get("panelLog").getAsString(), "and the try is a line for the panel's log");
        assertFalse(r.desk.stop(account(Rank.MODERATOR), ash).get("ok").getAsBoolean());
        assertEquals(0, r.sent.size(), "nothing is signed for a Moderator");

        JsonObject bad = ash.deepCopy();
        bad.addProperty("seconds", 0);
        assertEquals("A time from 1 second to 24 hours, please.", r.desk.start(account(Rank.ADMIN), bad).get("message").getAsString());
        bad.addProperty("seconds", 1.5);
        assertFalse(r.desk.start(account(Rank.ADMIN), bad).get("ok").getAsBoolean(), "a whole number of seconds");
        bad = ash.deepCopy();
        bad.addProperty("id", "Ash Pit");
        assertEquals("That is not an arena.", r.desk.start(account(Rank.ADMIN), bad).get("message").getAsString());
        assertEquals(0, r.sent.size(), "nothing that is not an arena and a time is sent");

        JsonObject timed = ash.deepCopy();
        timed.addProperty("seconds", 120);
        JsonObject yes = r.desk.start(account(Rank.ADMIN), timed);
        assertTrue(yes.get("ok").getAsBoolean(), "an Admin starts a battle: " + yes);
        assertEquals("started arena ash_pit on Stormfall (" + OW + ") for 120 s", yes.get("panelLog").getAsString());
        assertTrue(yes.has("live") && yes.getAsJsonObject("live").getAsJsonObject("live").get("running").getAsBoolean(), "the answer carries the arena's live part");
        JsonObject sent = r.sent.get(r.sent.size() - 1);
        assertEquals("arena_start", sent.get("action").getAsString());
        assertEquals("ash_pit", sent.get("arena").getAsString(), "the arena is named by arena: id is the action's own");
        assertEquals(120, sent.get("seconds").getAsInt());
        assertEquals("ADMIN", sent.get("rank").getAsString());
        JsonObject again = r.desk.start(account(Rank.OWNER), ash);
        assertFalse(again.get("ok").getAsBoolean());
        assertTrue(again.get("message").getAsString().contains("already running"), "Region Guard's own refusal is the answer");
        JsonObject stop = r.desk.stop(account(Rank.OWNER), ash);
        assertTrue(stop.get("ok").getAsBoolean(), "an Owner stops it: " + stop);
        assertEquals("stopped arena ash_pit on Stormfall (" + OW + ")", stop.get("panelLog").getAsString());
        assertFalse(r.sent.get(r.sent.size() - 1).has("seconds"));

        long before = r.sent.size();
        JsonObject old = r.desk.start(account(Rank.OWNER), obj("{\"server\":\"BSP-Spawn\",\"dim\":\"" + OW + "\",\"id\":\"duel_ring\"}"));
        assertEquals("BSP-Spawn needs Region Guard 0.11.0 and BSP-Core 1.31.0 for this: its arenas are read only.", old.get("message").getAsString(), "a server on older versions (D905)");
        JsonObject off = r.desk.stop(account(Rank.OWNER), obj("{\"server\":\"Sanctuary\",\"dim\":\"" + OW + "\",\"id\":\"old_pit\"}"));
        assertTrue(off.get("message").getAsString().startsWith("Sanctuary is not sending"));
        assertEquals(before, r.sent.size(), "neither is sent");
    }

    @Test
    void sign_ups_are_for_players_on_the_arenas_own_server_and_crashed_names_a_player() {
        Rig r = new Rig();
        Account admin = account(Rank.ADMIN);
        JsonObject salt = obj("{\"server\":\"Boulderbrook\",\"dim\":\"" + OW + "\",\"id\":\"saltmarsh\",\"player\":\"" + uid("TallyHo") + "\",\"name\":\"TallyHo\"}");
        assertEquals(ArenaDesk.ADMINS, r.desk.signUp(account(Rank.MODERATOR), salt, true).get("message").getAsString());
        JsonObject pixl = salt.deepCopy();
        pixl.addProperty("player", uid("Pixl"));
        pixl.addProperty("name", "Pixl");
        JsonObject away = r.desk.signUp(admin, pixl, true);
        assertEquals("Pixl is not on Boulderbrook now: a player is signed up on the arena's own server.", away.get("message").getAsString(), "a player on another server (D907)");
        JsonObject who = salt.deepCopy();
        who.addProperty("player", "TallyHo");
        assertEquals("That is not a player.", r.desk.signUp(admin, who, true).get("message").getAsString(), "a player is named by id");
        assertEquals(0, r.sent.size());

        JsonObject up = r.desk.signUp(admin, salt, true);
        assertTrue(up.get("ok").getAsBoolean(), "a player on the arena's server is signed up: " + up);
        assertEquals("signed TallyHo up for arena saltmarsh on Boulderbrook", up.get("panelLog").getAsString());
        assertEquals("arena_signup", r.sent.get(r.sent.size() - 1).get("action").getAsString());
        assertEquals(uid("TallyHo"), r.sent.get(r.sent.size() - 1).get("player").getAsString());
        assertEquals(1, up.getAsJsonObject("live").getAsJsonObject("live").getAsJsonArray("signedUp").size());
        JsonObject down = r.desk.signUp(admin, salt, false);
        assertTrue(down.get("ok").getAsBoolean(), "and taken off again: " + down);
        assertEquals("took TallyHo off the sign-up of arena saltmarsh on Boulderbrook", down.get("panelLog").getAsString());
        assertEquals("arena_signup_cancel", r.sent.get(r.sent.size() - 1).get("action").getAsString());

        JsonObject crash = obj("{\"server\":\"Frostwarf\",\"dim\":\"bsp:mining\",\"id\":\"frozen_quarry\",\"player\":\"Mossy_Fen\"}");
        assertEquals(ArenaDesk.ADMINS, r.desk.crashed(account(Rank.MODERATOR), crash).get("message").getAsString());
        JsonObject noName = crash.deepCopy();
        noName.addProperty("player", "not a name!");
        assertEquals("That is not a player's name.", r.desk.crashed(admin, noName).get("message").getAsString());
        JsonObject done = r.desk.crashed(admin, crash);
        assertTrue(done.get("ok").getAsBoolean(), "CRASHED for a raider who logged out: " + done);
        assertEquals("marked Mossy_Fen as crashed on Frostwarf", done.get("panelLog").getAsString());
        assertEquals("Mossy_Fen", r.sent.get(r.sent.size() - 1).get("player").getAsString());
    }

    @Test
    void the_live_page_carries_each_servers_arenas_and_only_what_the_panel_knows() {
        Feed feed = new Feed(System::currentTimeMillis);
        long now = System.currentTimeMillis();
        JsonObject o = obj("{\"v\":1,\"server\":\"Stormfall\",\"at\":" + now + ",\"answers\":true,\"players\":[],\"arenas\":true,\"arenasCtl\":true,\"arenasApi\":13,\"rkV\":2,\"arenasAt\":77,\"rkAt\":88}");
        JsonArray list = new JsonArray();
        for (int i = 0; i < 70; i++) {
            list.add(obj("{\"id\":\"a" + i + "\",\"name\":\"Arena\\u0007 " + i + "\",\"dimension\":\"" + OW + "\",\"mode\":\"pvp\",\"shape\":\"box\",\"version\":3,\"running\":true,\"secondsLeft\":12,"
                    + "\"secret\":\"not for the page\",\"fighters\":\"many\"}"));
        }
        list.add(new com.google.gson.JsonPrimitive("not an arena"));
        o.add("arenaList", list);
        o.add("arenasNext", JsonParser.parseString("[{\"dimension\":\"" + OW + "\",\"arenaId\":\"a1\",\"arenaName\":\"Arena 1\",\"mode\":\"battle\",\"startMillis\":" + (now + 60_000L) + ",\"extra\":1},7]"));
        assertTrue(feed.accept("Stormfall", now, o.toString()));
        assertEquals(List.of("Stormfall"), feed.liveWithArenas());
        assertEquals(77, feed.arenasAt("Stormfall"));
        assertEquals(88, feed.rkAt("Stormfall"));
        JsonObject a = feed.arenas("Stormfall");
        assertEquals(64, a.getAsJsonArray("list").size(), "at most 64 arenas");
        JsonObject first = a.getAsJsonArray("list").get(0).getAsJsonObject();
        assertEquals("Arena  0", first.get("name").getAsString(), "text cleaned");
        assertFalse(first.has("secret"), "only the fields the panel knows");
        assertEquals(-1, first.get("fighters").getAsLong(), "a number that is not one reads as none");
        assertTrue(first.get("running").getAsBoolean() && first.get("secondsLeft").getAsInt() == 12);
        assertEquals(1, a.getAsJsonArray("next").size());
        assertFalse(a.getAsJsonArray("next").get(0).getAsJsonObject().has("extra"));
        JsonObject s = feed.json().getAsJsonArray("servers").get(0).getAsJsonObject();
        assertTrue(s.has("arenas") && s.getAsJsonObject("arenas").get("ctl").getAsBoolean() && s.getAsJsonObject("arenas").get("at").getAsLong() == 77, "each live tick carries them (D901)");
        assertEquals(88, s.get("rkAt").getAsLong());
        assertNull(feed.arenas("Frostwarf"), "a server not sending has none");
    }

    // ------------------------------------------------------------------ the settings pages (SU-191)

    private static JsonObject vault(Rig r) {
        return r.desk.arena(account(Rank.ADMIN), "Frostwarf", OW, "glacier_vault").getAsJsonObject("arena");
    }

    private static JsonObject save(int version, String changes) {
        return obj("{\"server\":\"Frostwarf\",\"dim\":\"" + OW + "\",\"id\":\"glacier_vault\",\"version\":" + version + ",\"changes\":" + changes + "}");
    }

    @Test
    void a_save_goes_whole_with_its_version_and_answers_with_the_arena_as_it_is() {
        Rig r = new Rig();
        Account admin = account(Rank.ADMIN);
        int v = vault(r).get("version").getAsInt();
        JsonObject no = r.desk.set(account(Rank.MODERATOR), save(v, "[{\"what\":\"pvp\",\"on\":true}]"));
        assertEquals(ArenaDesk.ADMINS, no.get("message").getAsString(), "a Moderator saves nothing (D895)");
        assertEquals("tried to change arena glacier_vault on Frostwarf", no.get("panelLog").getAsString());
        assertEquals("Nothing has changed.", r.desk.set(admin, save(v, "[]")).get("message").getAsString());
        for (String bad : List.of("[{\"what\":\"fly\",\"on\":true}]", "[{\"what\":\"pvp\",\"on\":{\"deep\":1}}]", "[{\"what\":\"exit\",\"spot\":{\"x\":1,\"y\":\"up\",\"z\":2}}]", "[7]",
                "[{\"what\":\"pvp\",\"on\":true,\"bad key!\":1}]", "[{\"what\":\"warnings\",\"minutes\":[1,2,3,4,5,6,7,8,9],\"atStart\":true}]")) {
            assertEquals("Not a change the panel understands.", r.desk.set(admin, save(v, bad)).get("message").getAsString(), bad);
        }
        long sets = r.count("arena_set");
        assertEquals(0, sets, "none of those is sent");

        JsonObject ok = r.desk.set(admin, save(v, "[{\"what\":\"pvp\",\"on\":true},{\"what\":\"login_time\",\"seconds\":90},"
                + "{\"what\":\"exit\",\"spot\":{\"x\":-2340.5,\"y\":64,\"z\":860.5,\"yaw\":90,\"extra\":\"dropped\"}},{\"what\":\"camera_add\",\"spot\":{\"x\":-2350.5,\"y\":80,\"z\":850.5,\"yaw\":0,\"pitch\":45},\"name\":\"East\\u0007 tower\"}]"));
        assertTrue(ok.get("ok").getAsBoolean(), "an Admin saves four changes: " + ok.get("message"));
        assertEquals(4, ok.getAsJsonArray("saved").size());
        JsonObject now = ok.getAsJsonObject("now");
        assertTrue(now.getAsJsonObject("battle").get("pvp").getAsBoolean() && now.getAsJsonObject("battle").get("loginSeconds").getAsInt() == 90, "the answer carries the arena as it is now");
        assertEquals(-2340.5, now.getAsJsonObject("battle").getAsJsonObject("exit").get("x").getAsDouble(), "a spot as sent (D899)");
        assertEquals(3, now.getAsJsonArray("cameras").size());
        assertEquals("changed arena glacier_vault on Frostwarf (" + OW + "): PvP between battles, the login time, the exit spot, a camera added", ok.get("panelLog").getAsString());
        JsonObject sent = r.sent.get(r.sent.size() - 1);
        assertEquals("arena_set", sent.get("action").getAsString());
        assertEquals(v, sent.get("version").getAsInt(), "with the version the page read");
        assertEquals("glacier_vault", sent.get("arena").getAsString());
        JsonObject spot = sent.getAsJsonArray("changes").get(2).getAsJsonObject().getAsJsonObject("spot");
        assertFalse(spot.has("extra"), "only a spot's own numbers go");
        assertEquals("East  tower", sent.getAsJsonArray("changes").get(3).getAsJsonObject().get("name").getAsString(), "text cleaned");

        JsonObject stale = r.desk.set(admin, save(v, "[{\"what\":\"pvp\",\"on\":false}]")); // the version from before that save
        assertFalse(stale.get("ok").getAsBoolean());
        assertTrue(stale.get("stale").getAsBoolean() && stale.getAsJsonObject("now").getAsJsonObject("battle").get("pvp").getAsBoolean(), "an old version saves nothing, and the arena comes back as it is");
        assertTrue(stale.get("message").getAsString().contains("was changed in game since this page read it"));

        int v2 = vault(r).get("version").getAsInt();
        JsonObject part = r.desk.set(admin, save(v2, "[{\"what\":\"combat_log\",\"on\":false},{\"what\":\"shape\",\"shape\":\"blob\"},{\"what\":\"pvp\",\"on\":false}]"));
        assertFalse(part.get("ok").getAsBoolean());
        assertEquals(1, part.getAsJsonArray("saved").size(), "it stops at the first refusal");
        assertEquals(2, part.getAsJsonArray("notSaved").size());
        assertTrue(part.get("message").getAsString().contains("Saved before that: combat_log") && part.getAsJsonObject("now").getAsJsonObject("battle").get("pvp").getAsBoolean(), "what was saved before stays; the rest is not tried");
    }

    @Test
    void regenerate_make_the_planners_choices_and_a_servers_profiles() {
        Rig r = new Rig();
        Account admin = account(Rank.ADMIN), mod = account(Rank.MODERATOR);
        JsonObject vault = obj("{\"server\":\"Frostwarf\",\"dim\":\"" + OW + "\",\"id\":\"glacier_vault\"}");
        assertEquals(ArenaDesk.ADMINS, r.desk.regrow(mod, vault).get("message").getAsString());
        JsonObject bad = vault.deepCopy();
        bad.addProperty("profile", "Not A Profile!");
        assertEquals("That is not a terrain profile.", r.desk.regrow(admin, bad).get("message").getAsString());
        assertEquals(0, r.sent.size());
        JsonObject grown = vault.deepCopy();
        grown.addProperty("profile", "rolling_tundra");
        JsonObject g = r.desk.regrow(admin, grown);
        assertTrue(g.get("ok").getAsBoolean(), "REGENERATE: " + g.get("message"));
        assertEquals("regenerated arena glacier_vault on Frostwarf from profile rolling_tundra", g.get("panelLog").getAsString());
        assertEquals("rolling_tundra", r.sent.get(r.sent.size() - 1).get("profile").getAsString());

        JsonObject c = r.desk.choices(mod, "Frostwarf", OW), again = r.desk.choices(admin, "frostwarf", OW);
        assertTrue(c.get("ok").getAsBoolean() && c.getAsJsonArray("structures").size() > 0 && c.has("bosses") && c.has("mobs") && again.get("ok").getAsBoolean(), "every rank reads what a pin can grow");
        assertEquals(1, r.count("arena_choices"), "kept five minutes");
        assertFalse(r.desk.choices(mod, "Frostwarf", "nowhere").get("ok").getAsBoolean());

        JsonObject make = obj("{\"server\":\"Moongrove\",\"dim\":\"" + OW + "\",\"id\":\"su_test_field\",\"version\":3}");
        assertEquals(ArenaDesk.ADMINS, r.desk.make(mod, make).get("message").getAsString());
        JsonObject noVersion = make.deepCopy();
        noVersion.remove("version");
        assertEquals("Read the regions again first.", r.desk.make(admin, noVersion).get("message").getAsString());
        JsonObject made = r.desk.make(admin, make);
        assertTrue(made.get("ok").getAsBoolean(), "+ ARENA (D906): " + made.get("message"));
        assertEquals("made region su_test_field on Moongrove (" + OW + ") an arena", made.get("panelLog").getAsString());
        JsonObject sent = r.sent.get(r.sent.size() - 1);
        assertEquals("su_test_field", sent.get("region").getAsString(), "the region is named by region: id is the action's own");
        assertEquals(3, sent.get("version").getAsInt());
        assertTrue(r.desk.make(admin, obj("{\"server\":\"BSP-Spawn\",\"dim\":\"" + OW + "\",\"id\":\"spawn_ring\",\"version\":1}")).get("message").getAsString().startsWith("BSP-Spawn needs Region Guard 0.11.0"),
                "not on a server with older versions (D905)");

        String name = "Test dunes " + Long.toHexString(System.nanoTime());
        assertEquals(ArenaDesk.ADMINS, r.desk.shared(mod, obj("{\"server\":\"Frostwarf\",\"op\":\"create\",\"name\":\"" + name + "\"}")).get("message").getAsString());
        assertEquals("Not a change the panel understands.", r.desk.shared(admin, obj("{\"server\":\"Frostwarf\",\"op\":\"rename\",\"profile\":\"x\"}")).get("message").getAsString());
        JsonObject p = r.desk.shared(admin, obj("{\"server\":\"Frostwarf\",\"op\":\"create\",\"name\":\"" + name + "\"}"));
        assertTrue(p.get("ok").getAsBoolean() && p.getAsJsonArray("profiles").size() >= 3 && p.has("lootTiers"), "a terrain profile made on one server; the answer carries that server's lists (D904): " + p.get("message"));
        assertEquals("made terrain profile " + name + " on Frostwarf", p.get("panelLog").getAsString());
        assertFalse(r.sent.get(r.sent.size() - 1).has("dim"), "a profile belongs to the server, not to a world");
        JsonObject t = r.desk.shared(admin, obj("{\"server\":\"Frostwarf\",\"tier\":\"rare\",\"edit\":\"scale\",\"value\":\"1.5\"}"));
        assertTrue(t.get("ok").getAsBoolean(), "a loot tier's guard scale: " + t.get("message"));
        assertEquals("changed loot tier rare on Frostwarf", t.get("panelLog").getAsString());
        assertEquals("arena_loot_tier", r.sent.get(r.sent.size() - 1).get("action").getAsString());
        assertEquals("Not a change the panel understands.", r.desk.shared(admin, obj("{\"server\":\"Frostwarf\",\"tier\":\"rare\",\"edit\":\"colour\",\"value\":\"red\"}")).get("message").getAsString());
    }

    // ------------------------------------------------------------------ SCHEDULE (SU-192)

    @Test
    void the_networks_seven_days_are_read_from_one_server_and_a_schedule_is_saved() {
        Rig r = new Rig();
        r.desk.board(account(Rank.MODERATOR)); // the zone comes with the arenas read
        long before = r.count("arenas_upcoming");
        JsonObject up = r.desk.upcoming(account(Rank.MODERATOR), false);
        assertTrue(up.get("ok").getAsBoolean(), "every rank reads the next 7 days (D910): " + up);
        assertEquals("Europe/London", up.get("zone").getAsString());
        assertFalse(up.get("from").getAsString().equals("BSP-Spawn"), "asked of a server whose versions have schedules");
        JsonArray list = up.getAsJsonArray("upcoming");
        assertTrue(list.size() > 7, "each arena's starts, day after day: " + list.size());
        long last = 0;
        for (JsonElement e : list) {
            JsonObject u = e.getAsJsonObject();
            assertTrue(u.get("startMillis").getAsLong() >= last && u.get("startMillis").getAsLong() < System.currentTimeMillis() + 7 * 86_400_000L + 1000, "earliest first, within 7 days");
            last = u.get("startMillis").getAsLong();
            assertTrue(u.has("server") && u.has("arenaId") && u.has("arenaName") && u.has("mode") && u.has("dimension"));
        }
        r.desk.upcoming(account(Rank.ADMIN), false);
        assertEquals(before + 1, r.count("arenas_upcoming"), "kept a minute and shared");
        r.desk.upcoming(account(Rank.ADMIN), true);
        assertEquals(before + 2, r.count("arenas_upcoming"), "read again when asked");

        JsonObject salt = r.desk.arena(account(Rank.ADMIN), "Boulderbrook", OW, "saltmarsh").getAsJsonObject("arena");
        int had = salt.getAsJsonObject("schedule").getAsJsonArray("times").size();
        String head = "{\"server\":\"Boulderbrook\",\"dim\":\"" + OW + "\",\"id\":\"saltmarsh\",\"version\":";
        JsonObject ok = r.desk.set(account(Rank.ADMIN), obj(head + salt.get("version").getAsInt() + ",\"changes\":["
                + "{\"what\":\"time_add\",\"time\":\"18:00\",\"days\":[\"fri\",\"sat\"],\"length\":0},{\"what\":\"time_add\",\"time\":\"18:30\",\"days\":[\"fri\",\"sat\"],\"length\":600},"
                + "{\"what\":\"warnings\",\"minutes\":[10,1],\"atStart\":false},{\"what\":\"reach\",\"reach\":\"server\"},{\"what\":\"min_players\",\"players\":5}]}"));
        assertTrue(ok.get("ok").getAsBoolean(), "REPEAT's times, the warnings, who is told and the fewest players in one save (D908): " + ok.get("message"));
        JsonObject sc = ok.getAsJsonObject("now").getAsJsonObject("schedule");
        assertEquals(had + 2, sc.getAsJsonArray("times").size());
        assertEquals("server", sc.get("reach").getAsString());
        assertEquals(5, sc.get("minPlayers").getAsInt());
        assertFalse(sc.get("atStart").getAsBoolean());
        assertEquals("changed arena saltmarsh on Boulderbrook (" + OW + "): a start time added, the warnings, who is told, the fewest players", ok.get("panelLog").getAsString(),
                "the log names each kind of change once");
        r.desk.upcoming(account(Rank.ADMIN), false);
        assertEquals(before + 3, r.count("arenas_upcoming"), "a save drops the week kept: the next look reads it again");
        JsonObject bad = r.desk.set(account(Rank.ADMIN), obj(head + ok.get("version").getAsInt() + ",\"changes\":[{\"what\":\"time_add\",\"time\":\"25:99\",\"days\":[],\"length\":0}]}"));
        assertFalse(bad.get("ok").getAsBoolean());
        assertTrue(bad.get("message").getAsString().contains("A start time is HH:MM"), "the game server's refusal of a time that is not one: " + bad.get("message"));
        JsonObject del = r.desk.set(account(Rank.ADMIN), obj(head + bad.get("version").getAsInt() + ",\"changes\":[{\"what\":\"time_delete\",\"number\":" + (had + 2) + "},{\"what\":\"time_delete\",\"number\":" + (had + 1) + "}]}"));
        assertTrue(del.get("ok").getAsBoolean() && del.getAsJsonObject("now").getAsJsonObject("schedule").getAsJsonArray("times").size() == had, "and deleted again: " + del.get("message"));
    }
}
