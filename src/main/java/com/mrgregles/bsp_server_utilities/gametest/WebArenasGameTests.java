package com.mrgregles.bsp_server_utilities.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import com.mrgregles.bsp_server_utilities.compat.RegionGuard;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.web.WebActions;
import com.mrgregles.bsp_server_utilities.web.WebAgent;
import com.mrgregles.bsp_server_utilities.web.WebArenas;
import com.mrgregles.bsp_server_utilities.web.WebSnapshot;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * The staff web panel's ARENAS tab, the game server's part (SU-186; owner decisions D895 to D919), against the real BSP
 * Region Guard 0.11.0 (api 13) and BSP-Core 1.31.0 ({@code BspRaidKits} VERSION 2) loaded in the test server: every
 * rank reads the arenas whole, one arena, its live part, the planner's choices and the upcoming events; the snapshot
 * carries each arena in a few numbers and this server's next starts, and a change moves {@code arenasAt} with a snapshot
 * sent at once; arena and raid kit events reach the live feed signed (a raid kit change heard from another server only
 * moves {@code rkAt}); a server on older versions reads its arenas without controls, and one without Region Guard says
 * so for every arena action. The controls (SU-187; D895, D903, D905 to D907): Admins and Owners change an arena's
 * settings in order with the version the page read, a stale or refused change stops the save and says what was saved,
 * the answer carries the arena as it is now, + ARENA makes a region an arena, START, STOP, REGENERATE, CRASHED and the
 * sign-ups answer with Region Guard's own sentence, and every change is one Action Log entry by "&lt;name&gt; (panel)".
 * SU-188 (D896, D898, D904, D908, D912): a schedule's start times, warnings, reach and minimum are changes of the same
 * save; terrain profiles and loot tiers are the server's, changed without a version; a player's raid stash is read by
 * every rank and given back to, removed from (only the stack the page showed) and cleared by Admins and Owners.
 * Every arena, profile and stash made is removed again (the test world persists).
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class WebArenasGameTests {
    /** Region Guard's arena api 13 is here to test against; otherwise these pass at once (the absent case is the last test). */
    private static boolean here(GameTestHelper h) {
        if (RegionGuard.arenasReady()) {
            return true;
        }
        BSPServerUtilities.LOGGER.info("Arena test passed without running: no BSP Region Guard api 13 here");
        h.succeed();
        return false;
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-1")
    public void every_rank_reads_the_arenas_whole_and_one_arena_live(GameTestHelper h) {
        if (here(h)) {
            Live.every_rank_reads_the_arenas_whole_and_one_arena_live(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-2")
    public void the_snapshot_summarises_arenas_and_a_change_is_sent_at_once(GameTestHelper h) {
        if (here(h)) {
            Live.the_snapshot_summarises_arenas_and_a_change_is_sent_at_once(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-3")
    public void arena_events_reach_the_feed_signed(GameTestHelper h) {
        if (here(h)) {
            Live.arena_events_reach_the_feed_signed(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-4")
    public void raid_kit_events_reach_the_feed_and_heard_changes_only_move_rkAt(GameTestHelper h) {
        if (here(h) && BspCore.raidKitsVersion() >= 2) {
            Live.raid_kit_events_reach_the_feed_and_heard_changes_only_move_rkAt(h);
        } else if (RegionGuard.arenasReady()) {
            h.succeed(); // no BSP-Core 1.31.0 here
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-5")
    public void older_versions_read_without_controls_and_none_says_so(GameTestHelper h) {
        Live.older_versions_read_without_controls_and_none_says_so(h);
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-6")
    public void an_arena_region_lists_its_shape_and_battle_and_keeps_its_kind(GameTestHelper h) {
        if (here(h)) {
            Live.an_arena_region_lists_its_shape_and_battle_and_keeps_its_kind(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-7")
    public void an_admin_saves_an_arenas_settings_in_order_logged_once(GameTestHelper h) {
        if (ctl(h)) {
            Live.an_admin_saves_an_arenas_settings_in_order_logged_once(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-8")
    public void a_stale_or_refused_change_stops_the_save_and_shows_the_arena_as_it_is(GameTestHelper h) {
        if (ctl(h)) {
            Live.a_stale_or_refused_change_stops_the_save_and_shows_the_arena_as_it_is(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-9")
    public void only_admins_on_new_enough_servers_control_arenas(GameTestHelper h) {
        if (ctl(h)) {
            Live.only_admins_on_new_enough_servers_control_arenas(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-10")
    public void a_region_is_made_an_arena_started_stopped_and_regenerated(GameTestHelper h) {
        if (ctl(h)) {
            Live.a_region_is_made_an_arena_started_stopped_and_regenerated(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-11")
    public void an_extraction_arenas_raid_settings_points_pins_and_sign_ups(GameTestHelper h) {
        if (ctl(h)) {
            Live.an_extraction_arenas_raid_settings_points_pins_and_sign_ups(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-12")
    public void an_arenas_schedule_is_changed_in_a_save(GameTestHelper h) {
        if (ctl(h)) {
            Live.an_arenas_schedule_is_changed_in_a_save(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-13")
    public void terrain_profiles_and_loot_tiers_belong_to_the_server(GameTestHelper h) {
        if (ctl(h)) {
            Live.terrain_profiles_and_loot_tiers_belong_to_the_server(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-arenas-14")
    public void a_raid_stash_is_read_given_back_removed_and_cleared(GameTestHelper h) {
        if (ctl(h)) {
            Live.a_raid_stash_is_read_given_back_removed_and_cleared(h);
        }
    }

    /** Both mods are new enough here for the controls (D905); otherwise these pass at once. */
    private static boolean ctl(GameTestHelper h) {
        if (!here(h)) {
            return false;
        }
        if (BspCore.raidKitsVersion() >= 2) {
            return true;
        }
        BSPServerUtilities.LOGGER.info("Arena control test passed without running: no BSP-Core 1.31.0 here");
        h.succeed();
        return false;
    }

    /** Region Guard's and BSP-Core's types, loaded only when the tests run. */
    private static final class Live {
        private static final byte[] KEY = new byte[32];
        private static int seq;

        static {
            for (int i = 0; i < 32; i++) {
                KEY[i] = (byte) (i * 5 + 3);
            }
        }

        private static String tag() {
            return Integer.toHexString(new java.util.Random().nextInt(0x1000000));
        }

        private static WebActions.Answer act(MinecraftServer server, String rank, String action, JsonObject fields) {
            JsonObject o = fields.deepCopy();
            o.addProperty("v", 1);
            o.addProperty("id", "ar-" + tag() + "-" + (++seq));
            o.addProperty("at", System.currentTimeMillis());
            o.addProperty("by", "Ana_Mod");
            o.addProperty("rank", rank);
            o.addProperty("server", Storage.currentServerId());
            o.addProperty("action", action);
            return WebActions.handle(server, WebActions.sign(KEY, o.toString()));
        }

        private static JsonObject at(net.minecraft.server.level.ServerLevel level, String arena) {
            JsonObject f = new JsonObject();
            f.addProperty("dim", level.dimension().location().toString());
            f.addProperty("arena", arena);
            return f;
        }

        private static com.mrgregles.bsp_region_guard.api.ArenaService arenas() {
            return com.mrgregles.bsp_region_guard.api.RegionGuardApi.get().arenas();
        }

        private static com.mrgregles.bsp_region_guard.api.RegionAdmin admin() {
            return com.mrgregles.bsp_region_guard.api.RegionGuardApi.get().admin();
        }

        private static int version(net.minecraft.server.level.ServerLevel level, String id) {
            com.mrgregles.bsp_region_guard.api.RegionView r = com.mrgregles.bsp_region_guard.api.RegionGuardApi.get().regions().view(level, id);
            return r == null ? -1 : r.version();
        }

        /** A box region inside the test's structure, made an arena. */
        private static void arena(GameTestHelper h, String id, String name) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            net.minecraft.core.BlockPos a = h.absolutePos(new net.minecraft.core.BlockPos(1, 1, 1)), b = h.absolutePos(new net.minecraft.core.BlockPos(20, 8, 20));
            com.mrgregles.bsp_region_guard.api.Cuboid box = new com.mrgregles.bsp_region_guard.api.Cuboid(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()),
                    Math.min(a.getZ(), b.getZ()), Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
            com.mrgregles.bsp_region_guard.api.RegionAdmin.Result r = admin().create(level,
                    new com.mrgregles.bsp_region_guard.api.RegionAdmin.NewRegion(id, box, "protected", 5, null, name, 0, 0, 0, 0, List.of(), 0), "test");
            h.assertTrue(r.ok(), "a region to make an arena of: " + r.message());
            r = arenas().make(level, id, version(level, id), "test");
            h.assertTrue(r.ok(), "made an arena: " + r.message());
        }

        private static void clean(net.minecraft.server.level.ServerLevel level, String... ids) {
            for (String id : ids) {
                for (int tries = 0; tries < 3 && version(level, id) >= 0; tries++) {
                    admin().remove(level, id, version(level, id), "test");
                }
            }
        }

        private static void setUp() {
            WebActions.useForTests(KEY, null, null);
            WebAgent.useForTests(true, null, null);
            RegionGuard.apiForTests(null);
            BspCore.raidKitsVersionForTests(null);
        }

        private static void tearDown() {
            WebActions.useReal();
            WebAgent.useReal();
            WebArenas.useReal();
            RegionGuard.apiForTests(null);
            BspCore.raidKitsVersionForTests(null);
        }

        @org.jetbrains.annotations.Nullable
        private static JsonObject find(JsonObject data, String key, String id) {
            for (JsonElement e : data.getAsJsonArray(key)) {
                if (e.getAsJsonObject().get("id").getAsString().equals(id)) {
                    return e.getAsJsonObject();
                }
            }
            return null;
        }

        /** The text of a signed feed line, after checking the signature (null when it does not hold). */
        @org.jetbrains.annotations.Nullable
        private static JsonObject open(String signed) {
            int dot = signed.indexOf('.');
            String text = dot < 0 ? "" : signed.substring(dot + 1);
            return dot > 0 && WebActions.signText(KEY, text).equals(signed) ? JsonParser.parseString(text).getAsJsonObject() : null;
        }

        // ------------------------------------------------------------------ the tests

        static void every_rank_reads_the_arenas_whole_and_one_arena_live(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_ar_" + tag();
            setUp();
            try {
                arena(h, id, "Test Ring");
                for (String rank : List.of("MODERATOR", "ADMIN", "OWNER")) {
                    WebActions.Answer a = act(server, rank, "arenas_list", new JsonObject());
                    h.assertTrue(a != null && a.ok() && a.data() != null, rank + " reads the arenas (D895): " + (a == null ? null : a.message()));
                }
                JsonObject d = act(server, "MODERATOR", "arenas_list", new JsonObject()).data().getAsJsonObject();
                h.assertTrue(d.get("v").getAsInt() == 1 && d.get("api").getAsInt() >= RegionGuard.ARENAS_API && !d.get("rg").getAsString().isEmpty()
                        && d.get("controls").getAsBoolean() == (BspCore.raidKitsVersion() >= 2), "the answer's head: v, api, Region Guard's version, controls: " + d.get("api"));
                h.assertTrue(d.getAsJsonArray("lootTiers").size() == 5 && d.has("profiles") && !d.get("zone").getAsString().isEmpty(),
                        "the five loot tiers, the profiles and the network's time zone: " + d.get("zone"));
                JsonObject a = find(d, "arenas", id);
                h.assertTrue(a != null && a.get("name").getAsString().equals("Test Ring") && a.get("mode").getAsString().equals("pvp")
                        && a.get("dimension").getAsString().equals(level.dimension().location().toString()), "the arena whole, by Region Guard's own names: " + a);
                for (String part : List.of("battle", "podium", "sky", "cameras", "insurance", "terrain", "pins", "live", "schedule")) {
                    h.assertTrue(a.has(part), "with its " + part);
                }
                h.assertTrue(a.get("raid").isJsonNull() && a.getAsJsonObject("battle").get("exit").isJsonNull(), "a PvP arena has no raid; no exit set is null, not missing");

                WebActions.Answer one = act(server, "MODERATOR", "arena_get", at(level, id));
                h.assertTrue(one.ok() && one.data().getAsJsonObject().get("version").getAsInt() == a.get("version").getAsInt(), "arena_get: the same arena, the same version");
                WebActions.Answer live = act(server, "MODERATOR", "arena_live", at(level, id));
                JsonObject l = live.data().getAsJsonObject();
                h.assertTrue(live.ok() && l.getAsJsonObject("live").get("running").getAsBoolean() == false && l.has("regrowing") && l.getAsJsonArray("points").size() == 0
                        && l.get("nextStart").getAsLong() == -1, "arena_live: its live part, not running, no raid points, no start set: " + l);
                WebActions.Answer choices = act(server, "MODERATOR", "arena_choices", at(level, id));
                h.assertTrue(choices.ok() && choices.data().getAsJsonObject().getAsJsonArray("structures").size() > 0
                        && choices.data().getAsJsonObject().has("bosses") && choices.data().getAsJsonObject().getAsJsonArray("mobs").size() > 0,
                        "arena_choices: structures, bosses and mobs for the planner");
                WebActions.Answer up = act(server, "MODERATOR", "arenas_upcoming", new JsonObject());
                h.assertTrue(up.ok() && up.data().getAsJsonObject().has("upcoming"), "arenas_upcoming: " + up.message());

                h.assertTrue(!act(server, "ADMIN", "arena_get", at(level, "su_ar_none")).message().isEmpty()
                        && act(server, "ADMIN", "arena_get", at(level, "su_ar_none")).message().contains("There is no arena su_ar_none"), "an arena that is gone says so");
                JsonObject bad = at(level, id);
                bad.addProperty("dim", "minecraft:nowhere");
                h.assertTrue(!act(server, "ADMIN", "arena_live", bad).ok() && act(server, "ADMIN", "arena_live", bad).message().contains("no world minecraft:nowhere"), "a world not loaded says so");
                h.succeed();
            } finally {
                clean(level, id);
                tearDown();
            }
        }

        static void the_snapshot_summarises_arenas_and_a_change_is_sent_at_once(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_as_" + tag();
            setUp();
            boolean later = false;
            try {
                arena(h, id, "Snap Ring");
                JsonObject snap = WebSnapshot.build(server, "alpha", List.of(), System.currentTimeMillis());
                h.assertTrue(snap.get("arenas").getAsBoolean() && snap.get("arenasApi").getAsInt() >= RegionGuard.ARENAS_API && snap.has("arenasAt")
                        && snap.get("arenasCtl").getAsBoolean() == (BspCore.raidKitsVersion() >= 2) && snap.get("rkV").getAsInt() == BspCore.raidKitsVersion(),
                        "the snapshot says this server reads its arenas, which apis, controls: " + snap.get("arenasCtl"));
                JsonObject s = find(snap, "arenaList", id);
                h.assertTrue(s != null && s.get("name").getAsString().equals("Snap Ring") && s.get("mode").getAsString().equals("pvp") && !s.get("running").getAsBoolean()
                        && s.get("fighters").getAsInt() == 0 && s.get("signedUp").getAsInt() == 0 && s.get("nextStart").getAsLong() == -1 && s.has("regrowing") && s.has("version"),
                        "the arena in a few numbers (D901): " + s);
                h.assertTrue(!s.has("battle") && !s.has("pins"), "only the summary, not the arena whole");

                // a start time 90 minutes from now in the network's zone, every day: this server's next starts carry it
                com.mrgregles.bsp_region_guard.api.ArenaInfo info = arenas().get(level, id);
                java.time.ZoneId zone = java.time.ZoneId.of(info.schedule().zone());
                java.time.ZonedDateTime when = java.time.ZonedDateTime.now(zone).plusMinutes(90).withSecond(0).withNano(0);
                String hhmm = String.format("%02d:%02d", when.getHour(), when.getMinute());
                com.mrgregles.bsp_region_guard.api.RegionAdmin.Result r = arenas().addScheduleTime(level, id, version(level, id), "test", hhmm, List.of(), 0);
                h.assertTrue(r.ok(), "a start time: " + r.message());
                snap = WebSnapshot.build(server, "alpha", List.of(), System.currentTimeMillis());
                s = find(snap, "arenaList", id);
                long start = when.toInstant().toEpochMilli();
                h.assertTrue(s.get("nextStart").getAsLong() == start, "the summary's next start: " + s.get("nextStart") + " for " + start);
                boolean listed = false;
                for (JsonElement e : snap.getAsJsonArray("arenasNext")) {
                    JsonObject u = e.getAsJsonObject();
                    if (u.get("arenaId").getAsString().equals(id) && u.get("startMillis").getAsLong() == start
                            && u.get("dimension").getAsString().equals(level.dimension().location().toString())) {
                        listed = true;
                    }
                }
                h.assertTrue(listed, "arenasNext: this server's own starts in the next 24 hours: " + snap.get("arenasNext"));
                h.assertTrue(snap.getAsJsonArray("arenasNext").size() <= RegionGuard.NEXT_MAX, "at most " + RegionGuard.NEXT_MAX);

                // a setting changed in game: Region Guard posts its RegionChangedEvent at the end of the tick
                WebArenas.watch(); // the first look only remembers
                long was = RegionGuard.arenasAt();
                r = arenas().setPvp(level, id, version(level, id), "test", true);
                h.assertTrue(r.ok(), "a change in game: " + r.message());
                later = true;
                h.runAfterDelay(3, () -> {
                    try {
                        h.assertTrue(RegionGuard.arenasAt() > was, "an arena change moves arenasAt");
                        h.assertTrue(WebArenas.watch(), "and the watch sends a snapshot at once");
                        h.assertTrue(!WebArenas.watch(), "once");
                        h.succeed();
                    } finally {
                        clean(level, id);
                        tearDown();
                    }
                });
            } finally {
                if (!later) {
                    clean(level, id);
                    tearDown();
                }
            }
        }

        static void arena_events_reach_the_feed_signed(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            List<String> lines = new ArrayList<>();
            setUp();
            WebArenas.useForTests(() -> 1_700_000_000_000L, lines::add);
            try {
                java.util.UUID kip = java.util.UUID.randomUUID(), ana = java.util.UUID.randomUUID();
                long was = RegionGuard.arenasAt();
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_region_guard.api.event.ArenaEvent.SignUp(level, "frozen_quarry", "Frozen Quarry",
                        kip, "Kip", com.mrgregles.bsp_region_guard.api.event.ArenaEvent.SignUp.Change.SIGNED_UP, 3));
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Death(level, "colosseum", "Colosseum", false, kip, "Kip", null));
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Announced(level, "colosseum", "Colosseum", false,
                        "10", 1_700_000_600_000L, "network", "Colosseum starts in 10 minutes"));
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Ended(level, "colosseum", "Colosseum", false,
                        com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Ended.Reason.TIMER, List.of(ana, kip)));
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Exit(level, "frozen_quarry", "Frozen Quarry",
                        kip, "Kip", com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Exit.How.DOOR, 6, 1));
                h.assertTrue(lines.size() == 5, "every arena event goes to the feed (D902): " + lines.size());
                List<JsonObject> o = new ArrayList<>();
                for (String l : lines) {
                    JsonObject j = open(l);
                    h.assertTrue(j != null, "signed with the action key: " + l);
                    o.add(j);
                }
                JsonObject su = o.get(0);
                h.assertTrue(su.get("type").getAsString().equals("arena") && su.get("v").getAsInt() == 1 && su.get("event").getAsString().equals("signup")
                        && su.get("at").getAsLong() == 1_700_000_000_000L && su.get("server").getAsString().equals(Storage.currentServerId())
                        && su.get("arena").getAsString().equals("frozen_quarry") && su.get("arenaName").getAsString().equals("Frozen Quarry") && su.get("raid").getAsBoolean()
                        && su.get("playerName").getAsString().equals("Kip") && su.get("change").getAsString().equals("SIGNED_UP") && su.get("signedUp").getAsInt() == 3
                        && su.get("dim").getAsString().equals(level.dimension().location().toString()) && !su.get("uid").getAsString().isEmpty(), "a sign-up: " + su);
                h.assertTrue(o.get(1).get("event").getAsString().equals("death") && o.get(1).get("killer").getAsString().isEmpty() && o.get(1).get("killerName").getAsString().isEmpty(),
                        "a death with no killer: " + o.get(1));
                h.assertTrue(o.get(2).get("event").getAsString().equals("announced") && o.get(2).get("stage").getAsString().equals("10") && o.get(2).get("reach").getAsString().equals("network")
                        && o.get(2).get("text").getAsString().contains("10 minutes"), "an announcement: " + o.get(2));
                h.assertTrue(o.get(3).get("event").getAsString().equals("ended") && o.get(3).get("reason").getAsString().equals("TIMER") && o.get(3).getAsJsonArray("places").size() == 2
                        && o.get(3).getAsJsonArray("places").get(0).getAsString().equals(ana.toString()), "an end with its places (an unknown player by id): " + o.get(3));
                h.assertTrue(o.get(4).get("event").getAsString().equals("exit") && o.get(4).get("how").getAsString().equals("DOOR") && o.get(4).get("kept").getAsInt() == 6
                        && o.get(4).get("lost").getAsInt() == 1, "a raider's exit: " + o.get(4));
                h.assertTrue(RegionGuard.arenasAt() > was, "a sign-up and an end move arenasAt");

                lines.clear();
                WebAgent.useForTests(false, null, null);
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Death(level, "colosseum", "Colosseum", false, kip, "Kip", ana));
                h.assertTrue(lines.isEmpty(), "nothing goes while the panel is off here");
                h.succeed();
            } finally {
                tearDown();
            }
        }

        static void raid_kit_events_reach_the_feed_and_heard_changes_only_move_rkAt(GameTestHelper h) {
            MinecraftServer server = h.getLevel().getServer();
            List<String> lines = new ArrayList<>();
            setUp();
            WebArenas.useForTests(null, lines::add);
            try {
                java.util.UUID kip = java.util.UUID.randomUUID();
                long was = WebArenas.rkAt();
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_core.api.event.RaidKitEvent.Bought(server, kip,
                        com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.KIT, "scout", "Scout kit"));
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_core.api.event.RaidKitEvent.Cancelled(server, kip,
                        com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.PACK, "deep", "Deep pack", "Ana_Mod"));
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_core.api.event.RaidKitEvent.ListChanged(server,
                        com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.KIT, "scout", "Scout kit", com.mrgregles.bsp_core.api.event.RaidKitEvent.ListChanged.Change.EDITED, "Ana_Mod", false));
                h.assertTrue(lines.size() == 3, "a purchase, a cancel and a change made here go to the feed: " + lines.size());
                JsonObject b = open(lines.get(0)), c = open(lines.get(1)), l = open(lines.get(2));
                h.assertTrue(b != null && b.get("type").getAsString().equals("raidkit") && b.get("event").getAsString().equals("bought") && b.get("part").getAsString().equals("KIT")
                        && b.get("id").getAsString().equals("scout") && !b.get("staff").getAsBoolean() && b.get("player").getAsString().equals(kip.toString()), "a purchase: " + b);
                h.assertTrue(c != null && c.get("event").getAsString().equals("cancelled") && c.get("staff").getAsBoolean() && c.get("by").getAsString().equals("Ana_Mod"), "a staff cancel: " + c);
                h.assertTrue(l != null && l.get("event").getAsString().equals("list") && l.get("change").getAsString().equals("EDITED") && !l.has("heard"), "a change: " + l);
                long after = WebArenas.rkAt();
                h.assertTrue(after > was, "a change moves rkAt");

                lines.clear();
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_core.api.event.RaidKitEvent.ListChanged(server,
                        com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.PACK, "deep", "Deep pack", com.mrgregles.bsp_core.api.event.RaidKitEvent.ListChanged.Change.DELETED, "Ana_Mod", true));
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_core.api.event.RaidKitEvent.SettingsChanged(server, "Ana_Mod", true));
                h.assertTrue(lines.isEmpty() && WebArenas.rkAt() > after, "a change heard from another server moves rkAt but is not sent again (that server sent it)");
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new com.mrgregles.bsp_core.api.event.RaidKitEvent.SettingsChanged(server, "Ana_Mod", false));
                h.assertTrue(lines.size() == 1 && open(lines.get(0)).get("event").getAsString().equals("settings"), "the base slots changed here: sent");
                JsonObject snap = WebSnapshot.build(server, "alpha", List.of(), System.currentTimeMillis());
                h.assertTrue(snap.get("rkAt").getAsLong() == WebArenas.rkAt(), "the snapshot's rkAt");
                h.succeed();
            } finally {
                tearDown();
            }
        }

        // ------------------------------------------------------------------ the controls (SU-187)

        @org.jetbrains.annotations.Nullable
        private static LogEntry newest(MinecraftServer server, String kind) {
            List<LogEntry> one = com.mrgregles.bsp_server_utilities.log.ActionLog.recent(server, 1, false, List.of(kind));
            return one.isEmpty() ? null : one.get(0);
        }

        private static String newestUid(MinecraftServer server, String kind) {
            LogEntry e = newest(server, kind);
            return e == null ? "" : e.uid();
        }

        private static long logged(MinecraftServer server, String kind, String text) {
            return com.mrgregles.bsp_server_utilities.log.ActionLog.recent(server, 200, false, List.of(kind)).stream()
                    .filter(e -> e.text().contains(text) && e.actor().contains("Ana_Mod (panel)")).count();
        }

        private static JsonObject change(String what) {
            JsonObject c = new JsonObject();
            c.addProperty("what", what);
            return c;
        }

        private static JsonObject change(String what, String k, Object v) {
            JsonObject c = change(what);
            put(c, k, v);
            return c;
        }

        private static JsonObject put(JsonObject c, String k, Object v) {
            if (v instanceof Boolean b) {
                c.addProperty(k, b);
            } else if (v instanceof Number n) {
                c.addProperty(k, n);
            } else if (v instanceof JsonElement e) {
                c.add(k, e);
            } else {
                c.addProperty(k, String.valueOf(v));
            }
            return c;
        }

        private static JsonObject spot(net.minecraft.core.BlockPos p, Float yaw, Float pitch) {
            JsonObject o = new JsonObject();
            o.addProperty("x", p.getX() + 0.5);
            o.addProperty("y", p.getY());
            o.addProperty("z", p.getZ() + 0.5);
            if (yaw != null) {
                o.addProperty("yaw", yaw);
            }
            if (pitch != null) {
                o.addProperty("pitch", pitch);
            }
            return o;
        }

        /** {@code arena_set}'s fields: the arena, the version read, and the changes in order. */
        private static JsonObject set(net.minecraft.server.level.ServerLevel level, String arena, int version, JsonObject... changes) {
            JsonObject f = at(level, arena);
            f.addProperty("version", version);
            com.google.gson.JsonArray a = new com.google.gson.JsonArray();
            for (JsonObject c : changes) {
                a.add(c);
            }
            f.add("changes", a);
            return f;
        }

        private static List<String> texts(JsonObject data, String key) {
            List<String> out = new ArrayList<>();
            data.getAsJsonArray(key).forEach(e -> out.add(e.getAsString()));
            return out;
        }

        static void an_admin_saves_an_arenas_settings_in_order_logged_once(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_ac_" + tag(), dim = level.dimension().location().toString();
            setUp();
            try {
                arena(h, id, "Control Ring");
                net.minecraft.core.BlockPos mid = h.absolutePos(new net.minecraft.core.BlockPos(10, 2, 10)), side = h.absolutePos(new net.minecraft.core.BlockPos(4, 3, 4));
                int v0 = version(level, id);
                JsonObject exit = change("exit", "spot", spot(mid, null, null));
                JsonObject podium = put(change("podium", "place", 1), "spot", spot(side, 90f, 0f));
                JsonObject camera = put(change("camera_add", "spot", spot(side, 45f, 30f)), "name", "North stand");
                WebActions.Answer a = act(server, "ADMIN", "arena_set", set(level, id, v0, change("pvp", "on", true), change("shape", "shape", "circle"),
                        change("login_time", "seconds", 120), change("combat_log", "on", false), change("announce", "announce", "network"),
                        change("sky", "setting", "style neon"), exit, podium, camera, change("tier_add")));
                h.assertTrue(a != null && a.ok(), "an Admin saves ten settings in one save (D895): " + (a == null ? null : a.message()));
                JsonObject d = a.data().getAsJsonObject();
                List<String> saved = texts(d, "saved");
                h.assertTrue(saved.size() == 10 && d.getAsJsonArray("notSaved").size() == 0 && saved.get(0).equals("PvP between battles on") && saved.get(1).equals("shape circle")
                        && saved.get(2).equals("login time 120 s") && saved.get(9).equals("an insurance tier"), "what was saved, in the order sent: " + saved);
                h.assertTrue(a.message().startsWith("Saved " + id + ": PvP between battles on, shape circle"), "said so: " + a.message());
                com.mrgregles.bsp_region_guard.api.ArenaInfo info = arenas().get(level, id);
                h.assertTrue(info.battle().pvp() && info.shape().equals("circle") && info.battle().loginSeconds() == 120 && !info.battle().combatLog()
                        && info.podium().announce().equals("network") && info.sky().style().equals("neon"), "Region Guard has them: " + info.battle() + " " + info.sky());
                h.assertTrue(info.battle().exit() != null && info.battle().exit().x() == mid.getX() + 0.5 && info.battle().exit().y() == mid.getY()
                        && info.battle().exit().dimension().equals(dim) && info.battle().exit().yaw() == 180f, "the exit spot as sent, in the arena's world, facing north when none was sent (D899): " + info.battle().exit());
                h.assertTrue(info.podium().first() != null && info.podium().first().yaw() == 90f && info.podium().second() == null, "podium spot 1 with its facing: " + info.podium());
                h.assertTrue(info.cameras().size() == 1 && info.cameras().get(0).name().equals("North stand") && info.cameras().get(0).spot().pitch() == 30f, "a camera where it was put, looking as sent: " + info.cameras());
                h.assertTrue(info.insurance().size() >= 1, "an insurance tier: " + info.insurance());
                h.assertTrue(d.get("arena").getAsString().equals(id) && d.get("version").getAsInt() == info.version() && info.version() > v0 && !d.has("stale"),
                        "the answer's version is the arena's now: " + d.get("version") + " for " + info.version());
                JsonObject now = d.getAsJsonObject("now");
                h.assertTrue(now.get("shape").getAsString().equals("circle") && now.get("version").getAsInt() == info.version() && now.getAsJsonArray("cameras").size() == 1,
                        "and it carries the arena as it is now");
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "changed arena " + id + " (Control Ring) in " + dim + ": PvP between battles on, shape circle") == 1,
                        "one Action Log entry by \"Ana_Mod (panel)\" for the save (D903)");

                // numbers are as they are after the changes before them: the camera renamed, then deleted; the tier set, then deleted
                int tiers = info.insurance().size();
                JsonObject rename = put(change("camera_rename", "number", 1), "name", "South stand");
                JsonObject tier = put(put(change("tier_set", "number", tiers), "field", "percent"), "value", 40);
                a = act(server, "OWNER", "arena_set", set(level, id, info.version(), rename, tier, change("reroll")));
                info = arenas().get(level, id);
                h.assertTrue(a.ok() && info.cameras().get(0).name().equals("South stand") && info.insurance().get(tiers - 1).percent() == 40, "an Owner renames a camera and sets a tier's chance: " + a.message());
                h.assertTrue(texts(a.data().getAsJsonObject(), "saved").equals(List.of("camera 1 named South stand", "insurance tier " + tiers + " percent 40", "a new seed")), "named plainly: " + a.message());
                // the exit kept its facing when only the place moved; then cleared with null
                JsonObject turn = change("exit", "spot", spot(mid, 90f, null)), move = change("exit", "spot", spot(side, null, null));
                a = act(server, "ADMIN", "arena_set", set(level, id, info.version(), turn, move));
                info = arenas().get(level, id);
                h.assertTrue(a.ok() && info.battle().exit().yaw() == 90f && info.battle().exit().x() == side.getX() + 0.5, "a spot moved without a facing keeps the one it had (D786): " + info.battle().exit());
                a = act(server, "ADMIN", "arena_set", set(level, id, info.version(), change("exit", "spot", com.google.gson.JsonNull.INSTANCE), put(change("podium", "place", 1), "spot", com.google.gson.JsonNull.INSTANCE),
                        change("camera_delete", "number", 1), change("tier_delete", "number", tiers), change("pvp", "on", false)));
                info = arenas().get(level, id);
                h.assertTrue(a.ok() && info.battle().exit() == null && info.podium().first() == null && info.cameras().isEmpty() && info.insurance().size() == tiers - 1 && !info.battle().pvp(),
                        "spots cleared with null, the camera and the tier deleted: " + a.message());
                h.assertTrue(texts(a.data().getAsJsonObject(), "saved").subList(0, 2).equals(List.of("no exit spot", "no podium spot 1")), "named: " + a.message());
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "changed arena " + id) == 4, "each save one entry");
                h.succeed();
            } finally {
                clean(level, id);
                tearDown();
            }
        }

        static void a_stale_or_refused_change_stops_the_save_and_shows_the_arena_as_it_is(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_at_" + tag();
            setUp();
            try {
                arena(h, id, "Stale Ring");
                int read = version(level, id);
                com.mrgregles.bsp_region_guard.api.RegionAdmin.Result r = arenas().setLoginTime(level, id, read, "test", 90); // changed in game after the page read it
                h.assertTrue(r.ok(), "a change in game: " + r.message());
                WebActions.Answer a = act(server, "ADMIN", "arena_set", set(level, id, read, change("pvp", "on", true), change("shape", "shape", "circle")));
                JsonObject d = a.data().getAsJsonObject();
                h.assertTrue(!a.ok() && d.get("stale").getAsBoolean() && a.message().equals(id + " was changed in game since this page read it. Nothing was saved: the page shows it as it is now."),
                        "a page out of date saves nothing and says so: " + a.message());
                h.assertTrue(d.get("version").getAsInt() == version(level, id) && d.getAsJsonObject("now").getAsJsonObject("battle").get("loginSeconds").getAsInt() == 90
                        && !arenas().get(level, id).battle().pvp() && texts(d, "notSaved").size() == 2, "with the arena as it is now, and its version: " + d.get("version"));
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "changed arena " + id) == 0, "nothing saved, nothing logged");

                // a refusal in the middle: what was saved before stays, the rest is not tried (D783's way)
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("pvp", "on", true), change("shape", "shape", "blob"), change("combat_log", "on", false),
                        change("login_time", "seconds", 30)));
                d = a.data().getAsJsonObject();
                com.mrgregles.bsp_region_guard.api.ArenaInfo info = arenas().get(level, id);
                h.assertTrue(!a.ok() && !d.has("stale") && texts(d, "saved").equals(List.of("PvP between battles on")) && texts(d, "notSaved").equals(List.of("shape blob", "combat log off", "login time 30 s")),
                        "it stops at the first refusal: " + a.message());
                h.assertTrue(info.battle().pvp() && info.shape().equals("box") && info.battle().loginSeconds() == 90, "Region Guard has only what was saved");
                h.assertTrue(a.message().contains(" Saved before that: PvP between battles on.") && a.message().contains(" Not saved: shape blob, combat log off, login time 30 s."),
                        "Region Guard's sentence, then what was and was not saved: " + a.message());
                h.assertTrue(d.get("version").getAsInt() == info.version() && d.getAsJsonObject("now").getAsJsonObject("battle").get("pvp").getAsBoolean(), "the arena as it is now");
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "changed arena " + id + " (Stale Ring) in " + level.dimension().location() + ": PvP between battles on (stopped: ") == 1,
                        "logged with what stopped it");

                // a change that cannot be read, and one this server does not know, stop it the same way
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("height", "bottom", 60), change("pvp", "on", false)));
                h.assertTrue(!a.ok() && a.message().contains("The panel's height could not be read (no top).") && a.message().contains("Nothing was saved") && arenas().get(level, id).battle().pvp(),
                        "a height without its top: " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("exit")));
                h.assertTrue(!a.ok() && a.message().contains("could not be read (no spot)"), "an exit without a spot is not a cleared exit: " + a.message());
                JsonObject far = new JsonObject();
                far.addProperty("x", 1);
                far.addProperty("y", 1);
                far.addProperty("z", 1);
                far.addProperty("pitch", 120);
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), put(change("camera_add", "name", "Up"), "spot", far)));
                h.assertTrue(!a.ok() && a.message().contains("could not be read (not a spot)") && arenas().get(level, id).cameras().isEmpty(), "a camera looking past straight up: " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("fly", "on", true)));
                h.assertTrue(!a.ok() && a.message().contains("This server does not know the change \"fly\""), "a change from a newer panel: " + a.message());

                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id)));
                h.assertTrue(!a.ok() && a.message().equals("Nothing has changed."), "no changes: " + a.message());
                JsonObject[] many = new JsonObject[201];
                java.util.Arrays.fill(many, change("pvp", "on", false));
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), many));
                h.assertTrue(!a.ok() && a.message().contains("at most 200 changes") && arenas().get(level, id).battle().pvp(), "more than a save carries: " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, "su_at_none", 1, change("pvp", "on", true)));
                h.assertTrue(!a.ok() && a.message().equals("There is no arena su_at_none in " + level.dimension().location() + " any more.") && a.data().getAsJsonObject().get("now").isJsonNull(),
                        "an arena that is gone: " + a.message());
                h.succeed();
            } finally {
                clean(level, id);
                tearDown();
            }
        }

        static void only_admins_on_new_enough_servers_control_arenas(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_aw_" + tag();
            List<String> controls = List.of("arena_set", "arena_make", "arena_start", "arena_stop", "arena_regrow", "arena_crashed", "arena_signup", "arena_signup_cancel");
            setUp();
            try {
                arena(h, id, "Rank Ring");
                int v = version(level, id);
                JsonObject f = set(level, id, v, change("pvp", "on", true));
                f.addProperty("region", id);
                f.addProperty("player", java.util.UUID.randomUUID().toString());
                for (String action : controls) {
                    WebActions.Answer a = act(server, "MODERATOR", action, f);
                    h.assertTrue(a != null && !a.ok() && a.message().equals("Refused: only Admins and Owners may do that."), "a Moderator's " + action + " is refused (D895): " + (a == null ? null : a.message()));
                }
                h.assertTrue(version(level, id) == v && !arenas().get(level, id).battle().pvp() && !arenas().get(level, id).live().running(), "and nothing changed");

                RegionGuard.apiForTests(12); // Region Guard 0.10.0
                for (String action : controls) {
                    WebActions.Answer a = act(server, "OWNER", action, f);
                    h.assertTrue(!a.ok() && a.message().equals("This needs BSP Region Guard 0.11.0 and BSP-Core 1.31.0 on this server."), "api 12: no " + action + " (D905): " + a.message());
                }
                RegionGuard.apiForTests(null);
                BspCore.raidKitsVersionForTests(1); // BSP-Core 1.30.0
                h.assertTrue(act(server, "OWNER", "arena_set", f).message().contains("Region Guard 0.11.0 and BSP-Core 1.31.0"), "BSP-Core 1.30.0: no controls either");
                BspCore.raidKitsVersionForTests(null);
                RegionGuard.apiForTests(0); // no Region Guard
                for (String action : controls) {
                    h.assertTrue(act(server, "OWNER", action, f).message().contains("Region Guard 0.10.0 or newer is not on this server"), action + " says Region Guard is missing");
                }
                RegionGuard.apiForTests(null);
                h.assertTrue(version(level, id) == v, "still nothing changed");

                f.addProperty("dim", "minecraft:nowhere");
                h.assertTrue(act(server, "ADMIN", "arena_stop", f).message().contains("no world minecraft:nowhere"), "a world not loaded says so");
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, id) == 0 && logged(server, LogEntry.ARENA_RUN, id) == 0 && logged(server, LogEntry.ARENA_CREATE, id) == 0, "nothing refused is logged");
                h.succeed();
            } finally {
                RegionGuard.apiForTests(null);
                BspCore.raidKitsVersionForTests(null);
                clean(level, id);
                tearDown();
            }
        }

        static void a_region_is_made_an_arena_started_stopped_and_regenerated(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_am_" + tag(), dim = level.dimension().location().toString();
            setUp();
            try {
                net.minecraft.core.BlockPos a0 = h.absolutePos(new net.minecraft.core.BlockPos(1, 1, 1)), b0 = h.absolutePos(new net.minecraft.core.BlockPos(20, 8, 20));
                com.mrgregles.bsp_region_guard.api.Cuboid box = new com.mrgregles.bsp_region_guard.api.Cuboid(Math.min(a0.getX(), b0.getX()), Math.min(a0.getY(), b0.getY()),
                        Math.min(a0.getZ(), b0.getZ()), Math.max(a0.getX(), b0.getX()), Math.max(a0.getY(), b0.getY()), Math.max(a0.getZ(), b0.getZ()));
                h.assertTrue(admin().create(level, new com.mrgregles.bsp_region_guard.api.RegionAdmin.NewRegion(id, box, "protected", 5, null, "Made Ring", 0, 0, 0, 0, List.of(), 0), "test").ok(), "a region");
                JsonObject f = new JsonObject();
                f.addProperty("dim", dim);
                f.addProperty("region", id);
                f.addProperty("version", version(level, id) + 7);
                WebActions.Answer a = act(server, "ADMIN", "arena_make", f);
                h.assertTrue(!a.ok() && a.data().getAsJsonObject().get("stale").getAsBoolean() && a.message().contains("was changed in game since this page read it. Nothing was made")
                        && arenas().get(level, id) == null, "+ ARENA on a region read before it changed makes nothing (D906): " + a.message());
                f.addProperty("version", version(level, id));
                a = act(server, "ADMIN", "arena_make", f);
                JsonObject d = a.data().getAsJsonObject();
                h.assertTrue(a.ok() && arenas().get(level, id) != null && d.get("arena").getAsString().equals(id) && d.get("version").getAsInt() == version(level, id)
                        && d.getAsJsonObject("now").get("mode").getAsString().equals("pvp"), "+ ARENA makes the region an arena and answers with it: " + a.message());
                h.assertTrue(logged(server, LogEntry.ARENA_CREATE, "made region " + id + " (Made Ring) an arena in " + dim) == 1, "logged once as arena_create (D903)");
                f.addProperty("version", version(level, id));
                a = act(server, "ADMIN", "arena_make", f);
                h.assertTrue(!a.ok() && a.message().contains("is an arena already") && logged(server, LogEntry.ARENA_CREATE, "made region " + id) == 1, "an arena is not made twice: " + a.message());
                f.addProperty("region", "su_am_none");
                a = act(server, "ADMIN", "arena_make", f);
                h.assertTrue(!a.ok() && a.message().equals("There is no region su_am_none in " + dim + " to make an arena of."), "a region that is not there: " + a.message());

                // START with a time, a time that is not one, STOP, and Region Guard's own refusals as the answer
                JsonObject at = at(level, id);
                at.addProperty("seconds", 0);
                a = act(server, "ADMIN", "arena_start", at);
                h.assertTrue(!a.ok() && a.message().equals("A battle's time is a whole number of seconds, from 1 to 86400.") && !arenas().get(level, id).live().running(), "START for no time: " + a.message());
                at.addProperty("seconds", 90);
                int before = version(level, id);
                a = act(server, "ADMIN", "arena_start", at);
                h.assertTrue(a.ok() && !a.message().isEmpty() && a.data().getAsJsonObject().has("live"), "START for 90 seconds, with no version (D911: one press): " + a.message());
                h.assertTrue(logged(server, LogEntry.ARENA_RUN, "started arena " + id + " (Made Ring) in " + dim + " for 90 s") == 1, "logged once as arena_run");
                boolean running = arenas().get(level, id).live().running();
                if (running) {
                    h.assertTrue(a.data().getAsJsonObject().getAsJsonObject("live").getAsJsonObject("live").get("running").getAsBoolean(), "the answer's live part says it runs");
                    WebActions.Answer again = act(server, "ADMIN", "arena_start", at(level, id));
                    h.assertTrue(!again.ok() && again.message().contains("already running") && logged(server, LogEntry.ARENA_RUN, "started arena " + id) == 1, "Region Guard's refusal is the answer, not logged: " + again.message());
                }
                a = act(server, "ADMIN", "arena_stop", at(level, id));
                h.assertTrue(a.ok() == running && !arenas().get(level, id).live().running() && logged(server, LogEntry.ARENA_RUN, "stopped arena " + id + " (Made Ring) in " + dim) == (running ? 1 : 0),
                        "STOP ends it, logged: " + a.message() + " (version " + before + " to " + version(level, id) + ")");
                a = act(server, "ADMIN", "arena_stop", at(level, id));
                h.assertTrue(!a.ok() && a.message().contains("No battle is running") && logged(server, LogEntry.ARENA_RUN, "stopped arena " + id) == (running ? 1 : 0), "STOP with nothing running: " + a.message());

                // REGENERATE: Region Guard's answer whichever it is (an arena with no terrain profile grows nothing)
                JsonObject re = at(level, id);
                re.addProperty("profile", "su_no_such_profile");
                a = act(server, "ADMIN", "arena_regrow", re);
                com.mrgregles.bsp_region_guard.api.RegionAdmin.Result direct = arenas().regrow(level, id, "test", "su_no_such_profile");
                h.assertTrue(!a.ok() && a.message().equals(direct.message()) && logged(server, LogEntry.ARENA_RUN, "regenerated arena " + id) == 0, "REGENERATE from a profile that is not there: " + a.message());
                a = act(server, "ADMIN", "arena_stop", at(level, "su_am_none"));
                h.assertTrue(!a.ok() && a.message().contains("No arena named 'su_am_none'") && a.data().getAsJsonObject().get("live").isJsonNull(), "an arena that is gone: " + a.message());
                h.succeed();
            } finally {
                if (arenas().get(level, id) != null) {
                    arenas().stop(level, id, "test");
                }
                clean(level, id);
                tearDown();
            }
        }

        static void an_extraction_arenas_raid_settings_points_pins_and_sign_ups(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_ax_" + tag(), dim = level.dimension().location().toString();
            setUp();
            try {
                arena(h, id, "Raid Ring");
                net.minecraft.core.BlockPos p1 = h.absolutePos(new net.minecraft.core.BlockPos(6, 2, 6)), p2 = h.absolutePos(new net.minecraft.core.BlockPos(14, 2, 12));
                WebActions.Answer a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("mode", "extraction", true), put(change("raid", "setting", "min"), "value", 3),
                        put(change("raid", "setting", "auto"), "value", false), put(put(put(change("point_add", "kind", "chest"), "x", p1.getX()), "z", p1.getZ()), "place", ""),
                        put(put(put(change("point_add", "kind", "door"), "x", p2.getX()), "z", p2.getZ()), "place", "cave")));
                com.mrgregles.bsp_region_guard.api.ArenaInfo info = arenas().get(level, id);
                h.assertTrue(a.ok() && info.mode().equals("extraction") && info.raid() != null && info.raid().min() == 3 && !info.raid().autoStart() && info.raid().points().size() == 2
                        && info.raid().points().get(0).kind().equals("chest") && info.raid().points().get(0).x() == p1.getX() && info.raid().points().get(1).place().equals("cave"),
                        "MODE to extraction, the raid minimum, auto start off (false as \"off\"), an Extraction Chest and a secret door: " + a.message());
                h.assertTrue(texts(a.data().getAsJsonObject(), "saved").subList(0, 3).equals(List.of("mode extraction", "raid min 3", "raid auto off")), "named: " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, id, info.version(), put(put(change("point_move", "number", 1), "x", p2.getX()), "z", p1.getZ()),
                        put(change("point_place", "number", 2), "place", "hill"), change("point_delete", "number", 1)));
                info = arenas().get(level, id);
                h.assertTrue(a.ok() && info.raid().points().size() == 1 && info.raid().points().get(0).kind().equals("door") && info.raid().points().get(0).place().equals("hill"),
                        "a point moved, a door's place changed, a point deleted: " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, id, info.version(), put(put(change("point_add", "kind", "chest"), "x", p1.getX() + 5000), "z", p1.getZ())));
                h.assertTrue(!a.ok() && a.message().contains("outside") && a.message().contains("Nothing was saved"), "a point outside the arena is Region Guard's refusal: " + a.message());

                // the planner: a pin of a structure this world can grow, turned, guarded, deleted
                String structure = act(server, "ADMIN", "arena_choices", at(level, id)).data().getAsJsonObject().getAsJsonArray("structures").get(0).getAsString();
                String mob = act(server, "ADMIN", "arena_choices", at(level, id)).data().getAsJsonObject().getAsJsonArray("mobs").get(0).getAsString();
                a = act(server, "ADMIN", "arena_set", set(level, id, info.version(), put(put(change("pin_add", "structure", structure), "x", p1.getX()), "z", p1.getZ()),
                        put(put(change("pin_edit", "index", 0), "edit", "turn"), "value", 2), put(put(change("guards", "pin", 0), "edit", "add"), "value", "mob " + mob)));
                info = arenas().get(level, id);
                h.assertTrue(a.ok() && info.pins().size() == 1 && info.pins().get(0).structure().equals(structure) && info.pins().get(0).turn() == 2 && info.pins().get(0).guards().size() == 1
                        && info.pins().get(0).guards().get(0).id().equals(mob), "a pin, turned twice, with a guard: " + a.message() + " " + info.pins());
                a = act(server, "ADMIN", "arena_set", set(level, id, info.version(), put(change("pin_edit", "index", 0), "edit", "only")));
                h.assertTrue(!a.ok() && a.message().contains("could not be read (no value)") && arenas().get(level, id).pins().get(0).turn() == 2, "a pin's edit without its value changes nothing (audit): " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, id, info.version(), put(put(change("pin_edit", "index", 0), "edit", "del"), "value", "")));
                h.assertTrue(a.ok() && arenas().get(level, id).pins().isEmpty(), "the pin deleted: " + a.message());
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "changed arena " + id + " (Raid Ring) in " + dim) == 4, "each save one entry, a refused one none");

                // sign-ups (D907) and CRASHED: Region Guard's own sentence is the answer; only what happened is logged
                JsonObject su = at(level, id);
                java.util.UUID nobody = java.util.UUID.randomUUID();
                su.addProperty("player", nobody.toString());
                a = act(server, "ADMIN", "arena_signup", su);
                h.assertTrue(!a.ok() && a.message().equals("That player isn't on this server.") && a.data().getAsJsonObject().has("live"), "SIGN UP needs the player online on this server: " + a.message());
                a = act(server, "ADMIN", "arena_signup_cancel", su);
                com.mrgregles.bsp_region_guard.api.RegionAdmin.Result direct = arenas().cancelSignUp(level, "test", nobody);
                h.assertTrue(!a.ok() && a.message().equals(direct.message()), "CANCEL for someone not signed up: " + a.message());
                su.addProperty("player", "Kip");
                h.assertTrue(act(server, "ADMIN", "arena_signup", su).message().equals("That is not a player.") && act(server, "ADMIN", "arena_signup_cancel", su).message().equals("That is not a player."),
                        "a player is named by id");
                JsonObject cr = at(level, id);
                a = act(server, "ADMIN", "arena_crashed", cr);
                h.assertTrue(!a.ok() && a.message().equals("Name the player who crashed."), "CRASHED without a name: " + a.message());
                cr.addProperty("player", "su_nobody_" + tag());
                a = act(server, "ADMIN", "arena_crashed", cr);
                direct = arenas().markCrashed(level, "test", cr.get("player").getAsString());
                h.assertTrue(!a.ok() && a.message().equals(direct.message()), "CRASHED for someone who did not log out of a battle: " + a.message());
                h.assertTrue(logged(server, LogEntry.ARENA_RUN, id) == 0 && logged(server, LogEntry.ARENA_RUN, "crashed") == 0, "nothing refused is logged");
                h.succeed();
            } finally {
                clean(level, id);
                tearDown();
            }
        }

        // ------------------------------------------------------------------ schedules, profiles, loot tiers, stashes (SU-188)

        private static com.google.gson.JsonArray list(Object... values) {
            com.google.gson.JsonArray a = new com.google.gson.JsonArray();
            for (Object v : values) {
                if (v instanceof Number n) {
                    a.add(n);
                } else {
                    a.add(String.valueOf(v));
                }
            }
            return a;
        }

        static void an_arenas_schedule_is_changed_in_a_save(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_ah_" + tag(), dim = level.dimension().location().toString();
            setUp();
            try {
                arena(h, id, "Clock Ring");
                WebActions.Answer a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id),
                        put(put(change("time_add", "time", "18:30"), "days", list("mon", "wed")), "length", 600), change("time_add", "time", "09:00"),
                        put(change("warnings", "minutes", list(10, 1)), "atStart", true), change("reach", "reach", "network"), change("min_players", "players", 4)));
                com.mrgregles.bsp_region_guard.api.ArenaInfo.Schedule sc = arenas().get(level, id).schedule();
                h.assertTrue(a.ok() && sc.times().size() == 2, "two start times, the warnings, the reach and the minimum in one save (D908): " + a.message());
                com.mrgregles.bsp_region_guard.api.ArenaInfo.Time evening = sc.times().stream().filter(t -> t.time().equals("18:30")).findFirst().orElse(null);
                com.mrgregles.bsp_region_guard.api.ArenaInfo.Time morning = sc.times().stream().filter(t -> t.time().equals("09:00")).findFirst().orElse(null);
                h.assertTrue(evening != null && evening.days().equals(List.of("mon", "wed")) && evening.lengthSeconds() == 600 && morning != null && morning.lengthSeconds() == 0,
                        "18:30 on Monday and Wednesday for ten minutes; 09:00 with no days and no length is every day at the arena's own: " + sc.times());
                h.assertTrue(sc.warnings().containsAll(List.of(10, 1)) && sc.warnings().size() == 2 && sc.atStart() && sc.reach().equals("network") && sc.minPlayers() == 4,
                        "the warnings, the reach and the minimum: " + sc);
                h.assertTrue(texts(a.data().getAsJsonObject(), "saved").equals(List.of("start time 18:30 on mon, wed", "start time 09:00 every day", "warnings 10 min, 1 min, at the start",
                        "announcements network", "at least 4 players")), "named plainly: " + a.message());
                h.assertTrue(a.data().getAsJsonObject().getAsJsonObject("now").getAsJsonObject("schedule").getAsJsonArray("times").size() == 2, "the answer's arena has its schedule");
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "changed arena " + id + " (Clock Ring) in " + dim + ": start time 18:30 on mon, wed") == 1, "logged once");

                int number = sc.times().indexOf(morning) + 1;
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), put(put(put(change("time_edit", "number", number), "time", "09:15"), "days", list("sat")), "length", 300),
                        put(change("warnings", "minutes", list()), "atStart", false)));
                sc = arenas().get(level, id).schedule();
                h.assertTrue(a.ok() && sc.times().stream().anyMatch(t -> t.time().equals("09:15") && t.days().equals(List.of("sat")) && t.lengthSeconds() == 300)
                        && sc.times().stream().noneMatch(t -> t.time().equals("09:00")) && sc.warnings().isEmpty() && !sc.atStart(), "a start time changed, every warning off: " + a.message() + " " + sc);
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("time_delete", "number", 1), change("time_add", "time", "25:99"), change("time_delete", "number", 1)));
                sc = arenas().get(level, id).schedule();
                h.assertTrue(!a.ok() && sc.times().size() == 1 && a.message().contains("Saved before that: start time 1 deleted.") && texts(a.data().getAsJsonObject(), "notSaved").size() == 2,
                        "a time that is not one is Region Guard's refusal and stops the save: " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), put(change("warnings", "minutes", list(30, 10, 5, 1, 1)), "atStart", true)));
                h.assertTrue(!a.ok() && a.message().contains("could not be read (at most four warnings)"), "more warnings than there are (audit): " + a.message());
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("x".repeat(5000), "on", true)));
                h.assertTrue(!a.ok() && a.message().length() < 400, "a panel's long text never comes back whole, nor reaches the log (audit): " + a.message().length());
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("warnings", "atStart", true)));
                h.assertTrue(!a.ok() && a.message().contains("could not be read (no minutes)"), "warnings without their minutes: " + a.message());

                // REPEAT (D908): a start every 15 minutes through a day is 96 changes in one save
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), change("time_delete", "number", 1)));
                JsonObject[] day = new JsonObject[96];
                for (int i = 0; i < 96; i++) {
                    day[i] = put(change("time_add", "time", String.format("%02d:%02d", i / 4, i % 4 * 15)), "days", list("sun"));
                }
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), day));
                h.assertTrue(a.ok() && arenas().get(level, id).schedule().times().size() == 96 && texts(a.data().getAsJsonObject(), "saved").size() == 96, "96 start times in one save: " + a.message().length());
                JsonObject[] many = new JsonObject[201];
                java.util.Arrays.fill(many, change("time_delete", "number", 1));
                a = act(server, "ADMIN", "arena_set", set(level, id, version(level, id), many));
                h.assertTrue(!a.ok() && a.message().contains("at most 200 changes") && arenas().get(level, id).schedule().times().size() == 96, "more than a schedule holds: " + a.message());
                h.succeed();
            } finally {
                clean(level, id);
                tearDown();
            }
        }

        static void terrain_profiles_and_loot_tiers_belong_to_the_server(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String name = "su_tp_" + tag(), copy = name + "_b";
            setUp();
            com.mrgregles.bsp_region_guard.api.ArenaInfo.LootTier tier = arenas().lootTiers().get(0);
            try {
                JsonObject f = new JsonObject(); // no dim: these belong to the server (D904)
                f.addProperty("op", "create");
                f.addProperty("name", name);
                WebActions.Answer a = act(server, "MODERATOR", "arena_profile", f);
                h.assertTrue(!a.ok() && a.message().equals("Refused: only Admins and Owners may do that.") && arenas().profiles().stream().noneMatch(p -> p.name().equals(name)), "a Moderator makes no profile (D895)");
                a = act(server, "ADMIN", "arena_profile", f);
                JsonObject d = a.data().getAsJsonObject();
                h.assertTrue(a.ok() && arenas().profiles().stream().anyMatch(p -> p.name().equals(name)) && d.get("server").getAsString().equals(Storage.currentServerId())
                        && d.getAsJsonArray("profiles").size() == arenas().profiles().size() && d.getAsJsonArray("lootTiers").size() == 5,
                        "an Admin makes a terrain profile; the answer carries this server's profiles and loot tiers as they are now: " + a.message());
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "made terrain profile " + name + ": ") == 1, "logged once (D903)");
                a = act(server, "ADMIN", "arena_profile", f);
                h.assertTrue(!a.ok() && a.message().contains("already exists") && logged(server, LogEntry.ARENA_EDIT, "made terrain profile " + name) == 1, "Region Guard's refusal is the answer, not logged: " + a.message());

                String pid = arenas().profiles().stream().filter(p -> p.name().equals(name)).findFirst().get().id();
                JsonObject set = new JsonObject();
                set.addProperty("op", "set");
                set.addProperty("profile", pid);
                set.addProperty("setting", "biome add minecraft:savanna");
                a = act(server, "ADMIN", "arena_profile", set);
                h.assertTrue(a.ok() && arenas().profiles().stream().filter(p -> p.id().equals(pid)).findFirst().get().json().contains("minecraft:savanna"), "a profile's setting, as /rg arena profile set takes it: " + a.message());
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "changed terrain profile " + pid + ": ") == 1, "logged");
                set.addProperty("setting", "biome add not_a_biome");
                a = act(server, "ADMIN", "arena_profile", set);
                h.assertTrue(!a.ok() && !a.message().isEmpty() && logged(server, LogEntry.ARENA_EDIT, "changed terrain profile " + pid) == 1, "a setting Region Guard refuses: " + a.message());

                JsonObject cp = new JsonObject();
                cp.addProperty("op", "copy");
                cp.addProperty("from", pid);
                cp.addProperty("name", copy);
                cp.addProperty("dim", level.dimension().location().toString());
                a = act(server, "OWNER", "arena_profile", cp);
                h.assertTrue(a.ok() && arenas().profiles().stream().anyMatch(p -> p.name().equals(copy) && p.json().contains("minecraft:savanna")), "a copy with the same settings: " + a.message());
                JsonObject bad = new JsonObject();
                bad.addProperty("op", "rename");
                bad.addProperty("profile", pid);
                a = act(server, "ADMIN", "arena_profile", bad);
                h.assertTrue(!a.ok() && a.message().contains("does not know the profile change \"rename\""), "a change from a newer panel: " + a.message());
                bad.addProperty("op", "delete");
                bad.addProperty("profile", "");
                h.assertTrue(act(server, "ADMIN", "arena_profile", bad).message().equals("No terrain profile was named."), "no profile named");
                for (String n : List.of(name, copy)) {
                    String one = arenas().profiles().stream().filter(p -> p.name().equals(n)).findFirst().get().id();
                    JsonObject del = new JsonObject();
                    del.addProperty("op", "delete");
                    del.addProperty("profile", one);
                    a = act(server, "ADMIN", "arena_profile", del);
                    h.assertTrue(a.ok() && arenas().profiles().stream().noneMatch(p -> p.id().equals(one)), "deleted: " + a.message());
                }
                h.assertTrue(logged(server, LogEntry.ARENA_EDIT, "deleted terrain profile ") >= 2, "each deletion logged");

                // a loot tier's name, changed and put back
                // the log outlives a test run and the tier's key is always the same, so the newest line is compared, not a count
                // (a count within the newest 200 stops rising once the world's log holds 200 such lines)
                String before = newestUid(server, LogEntry.ARENA_EDIT);
                JsonObject lt = new JsonObject();
                lt.addProperty("tier", tier.key());
                lt.addProperty("edit", "name");
                lt.addProperty("value", "Trial Tier");
                a = act(server, "MODERATOR", "arena_loot_tier", lt);
                h.assertTrue(!a.ok() && a.message().contains("only Admins and Owners"), "a Moderator changes no loot tier");
                a = act(server, "ADMIN", "arena_loot_tier", lt);
                h.assertTrue(a.ok() && arenas().lootTiers().get(0).name().equals("Trial Tier") && a.data().getAsJsonObject().getAsJsonArray("lootTiers").get(0).getAsJsonObject().get("name").getAsString().equals("Trial Tier"),
                        "a loot tier renamed, the answer carrying the tiers: " + a.message());
                LogEntry renamed = newest(server, LogEntry.ARENA_EDIT);
                h.assertTrue(renamed != null && !renamed.uid().equals(before) && renamed.text().contains("changed loot tier " + tier.key() + ": ") && renamed.actor().contains("Ana_Mod (panel)"),
                        "logged: " + renamed);
                lt.addProperty("edit", "name");
                lt.addProperty("value", "Not_a_name!");
                a = act(server, "ADMIN", "arena_loot_tier", lt);
                h.assertTrue(!a.ok() && a.message().contains("A tier's name has") && arenas().lootTiers().get(0).name().equals("Trial Tier") && renamed.uid().equals(newestUid(server, LogEntry.ARENA_EDIT)),
                        "a name Region Guard refuses, not logged: " + a.message());
                JsonObject nv = new JsonObject();
                nv.addProperty("tier", tier.key());
                nv.addProperty("edit", "chest");
                a = act(server, "ADMIN", "arena_loot_tier", nv);
                h.assertTrue(!a.ok() && a.message().equals("No value was given.") && arenas().lootTiers().get(0).lootr() == tier.lootr(), "a loot tier's edit without its value changes nothing (audit): " + a.message());
                JsonObject st = new JsonObject();
                st.addProperty("op", "structures");
                st.addProperty("profile", "su_no_profile");
                st.addProperty("edit", "del");
                a = act(server, "ADMIN", "arena_profile", st);
                h.assertTrue(!a.ok() && a.message().equals("Which of the profile's structures was not said."), "a structure deleted without saying which is never the first one (audit): " + a.message());
                lt.addProperty("tier", "");
                h.assertTrue(act(server, "ADMIN", "arena_loot_tier", lt).message().equals("No loot tier was named."), "no tier named");
                h.succeed();
            } finally {
                arenas().editLootTier(level, "test", tier.key(), "name", tier.name());
                for (com.mrgregles.bsp_region_guard.api.ArenaInfo.Profile p : arenas().profiles()) {
                    if (p.name().startsWith(name)) {
                        arenas().deleteProfile(level, "test", p.id());
                    }
                }
                tearDown();
            }
        }

        static void a_raid_stash_is_read_given_back_removed_and_cleared(GameTestHelper h) {
            MinecraftServer server = h.getLevel().getServer();
            java.util.UUID kip = java.util.UUID.randomUUID();
            String kipName = "Kip_" + tag(); // the Action Log outlives a test run: a name of this run's own
            setUp();
            try {
                JsonObject f = new JsonObject();
                f.addProperty("player", kip.toString());
                f.addProperty("name", kipName);
                for (String rank : List.of("MODERATOR", "ADMIN", "OWNER")) {
                    WebActions.Answer r = act(server, rank, "arena_stash", f);
                    h.assertTrue(r.ok() && r.data().getAsJsonObject().getAsJsonArray("stacks").size() == 0 && r.data().getAsJsonObject().getAsJsonObject("record").get("raids").getAsLong() == 0
                            && r.data().getAsJsonObject().get("server").getAsString().equals(Storage.currentServerId()), rank + " reads a player's stash and raid record on this server (D898)");
                }
                JsonObject add = f.deepCopy();
                add.addProperty("item", "minecraft:diamond");
                add.addProperty("count", 100);
                for (String action : List.of("arena_stash_add", "arena_stash_remove", "arena_stash_clear")) {
                    WebActions.Answer no = act(server, "MODERATOR", action, add);
                    h.assertTrue(!no.ok() && no.message().equals("Refused: only Admins and Owners may do that."), "a Moderator's " + action + " is refused (D896)");
                }
                WebActions.Answer a = act(server, "ADMIN", "arena_stash_add", add);
                List<net.minecraft.world.item.ItemStack> now = arenas().stash(server, kip);
                h.assertTrue(a.ok() && now.size() == 2 && now.get(0).getCount() == 64 && now.get(1).getCount() == 36 && now.get(0).is(net.minecraft.world.item.Items.DIAMOND),
                        "GIVE BACK 100 diamonds: two stacks, to a player who is not online (D912): " + a.message());
                com.google.gson.JsonArray stacks = a.data().getAsJsonObject().getAsJsonArray("stacks");
                h.assertTrue(stacks.size() == 2 && stacks.get(0).getAsJsonObject().get("id").getAsString().equals("minecraft:diamond") && stacks.get(1).getAsJsonObject().get("n").getAsInt() == 36
                        && !stacks.get(0).getAsJsonObject().get("h").getAsString().isEmpty(), "the answer carries the stash as it is now, each stack with its hash: " + stacks);
                h.assertTrue(logged(server, LogEntry.CMD, "raid stash add " + kipName + " 100 minecraft:diamond") == 1, "logged once");
                JsonObject sword = f.deepCopy();
                sword.addProperty("item", "minecraft:iron_sword");
                sword.addProperty("count", 1);
                sword.addProperty("snbt", "{Damage:7,display:{Name:'{\"text\":\"Lost Blade\"}'}}");
                a = act(server, "ADMIN", "arena_stash_add", sword);
                now = arenas().stash(server, kip);
                h.assertTrue(a.ok() && now.size() == 3 && now.get(2).getDamageValue() == 7 && now.get(2).getHoverName().getString().equals("Lost Blade"), "an item with its tags: " + a.message());

                // REMOVE: only the stack the page showed
                JsonObject rm = f.deepCopy();
                rm.addProperty("index", 2);
                rm.addProperty("hash", stacks.get(0).getAsJsonObject().get("h").getAsString()); // the diamonds' hash: not what is at 2
                rm.addProperty("count", 1);
                a = act(server, "ADMIN", "arena_stash_remove", rm);
                h.assertTrue(!a.ok() && a.data().getAsJsonObject().get("stale").getAsBoolean() && arenas().stash(server, kip).size() == 3 && a.data().getAsJsonObject().getAsJsonArray("stacks").size() == 3
                        && a.message().startsWith("The stash changed since this page read it. Nothing was removed"), "a stack that is not the one the page showed stays: " + a.message());
                rm.addProperty("index", 1);
                rm.addProperty("count", 64); // the right item, the wrong count
                h.assertTrue(!act(server, "ADMIN", "arena_stash_remove", rm).ok() && arenas().stash(server, kip).size() == 3, "nor one whose count changed");
                rm.addProperty("index", 2);
                rm.addProperty("hash", com.mrgregles.bsp_server_utilities.web.WebItems.hash(now.get(2)));
                rm.addProperty("count", 1);
                a = act(server, "ADMIN", "arena_stash_remove", rm);
                JsonObject d = a.data().getAsJsonObject();
                h.assertTrue(a.ok() && arenas().stash(server, kip).size() == 2 && d.getAsJsonArray("stacks").size() == 2, "the sword removed: " + a.message());
                h.assertTrue(logged(server, LogEntry.CMD, "raid stash remove " + kipName + " 1 minecraft:iron_sword") == 1, "logged");
                JsonObject undo = d.getAsJsonObject("undo");
                h.assertTrue(undo != null && undo.get("action").getAsString().equals("arena_stash_add") && undo.get("item").getAsString().equals("minecraft:iron_sword")
                        && undo.get("count").getAsInt() == 1 && undo.get("undo").getAsBoolean() && undo.get("snbt").getAsString().contains("Lost Blade"), "with what UNDO sends back (D912): " + undo);
                a = act(server, "ADMIN", "arena_stash_add", undo);
                now = arenas().stash(server, kip);
                h.assertTrue(a.ok() && now.size() == 3 && now.get(2).getDamageValue() == 7 && now.get(2).getHoverName().getString().equals("Lost Blade"), "UNDO puts the same stack back: " + a.message());
                h.assertTrue(logged(server, LogEntry.CMD, "raid stash undo: add " + kipName + " 1 minecraft:iron_sword") == 1, "logged as an undo");

                JsonObject bad = add.deepCopy();
                bad.addProperty("item", "minecraft:not_an_item");
                h.assertTrue(act(server, "ADMIN", "arena_stash_add", bad).message().equals("No item called minecraft:not_an_item on this server."), "an item this server does not have");
                bad.addProperty("item", "minecraft:diamond");
                bad.addProperty("count", 0);
                h.assertTrue(act(server, "ADMIN", "arena_stash_add", bad).message().startsWith("Between 1 and "), "a count of none");
                bad.addProperty("count", 1);
                bad.addProperty("snbt", "{broken");
                h.assertTrue(act(server, "ADMIN", "arena_stash_add", bad).message().equals("The item's data could not be read."), "tags that cannot be read");
                bad.addProperty("player", "Kip");
                h.assertTrue(act(server, "ADMIN", "arena_stash_add", bad).message().equals("That is not a player.") && act(server, "MODERATOR", "arena_stash", bad).message().equals("That is not a player."),
                        "a player is named by id");
                JsonObject big = add.deepCopy();
                big.addProperty("item", "minecraft:iron_sword");
                big.addProperty("count", 101);
                h.assertTrue(act(server, "ADMIN", "arena_stash_add", big).message().startsWith("At most 100 stacks at once"), "never thousands of stacks from one press (audit)");
                big.addProperty("count", 2);
                big.addProperty("undo", true);
                h.assertTrue(act(server, "ADMIN", "arena_stash_add", big).message().equals("An undo puts back one stack."), "an undo is one stack (audit)");
                h.assertTrue(arenas().stash(server, kip).size() == 3, "nothing refused changed the stash");

                a = act(server, "OWNER", "arena_stash_clear", f);
                h.assertTrue(a.ok() && arenas().stash(server, kip).isEmpty() && a.data().getAsJsonObject().getAsJsonArray("stacks").size() == 0, "CLEAR empties it: " + a.message());
                h.assertTrue(logged(server, LogEntry.CMD, "raid stash clear " + kipName + " (3 stacks)") == 1, "logged with how much went");

                RegionGuard.apiForTests(12); // Region Guard 0.10.0: the stash is read, not changed (D905)
                h.assertTrue(act(server, "MODERATOR", "arena_stash", f).ok() && act(server, "OWNER", "arena_stash_add", add).message().contains("Region Guard 0.11.0 and BSP-Core 1.31.0"),
                        "an older server reads a stash and changes none");
                h.succeed();
            } finally {
                RegionGuard.apiForTests(null);
                arenas().clearStash(server, "test", kip);
                tearDown();
            }
        }

        /** The REGIONS tab on api 12 (SU-195, D922 to D926): a region's shape, an arena's battle summary, its kind kept. */
        static void an_arena_region_lists_its_shape_and_battle_and_keeps_its_kind(GameTestHelper h) {
            net.minecraft.server.level.ServerLevel level = h.getLevel();
            MinecraftServer server = level.getServer();
            String id = "su_ra_" + tag();
            setUp();
            try {
                arena(h, id, "Round Ring");
                com.mrgregles.bsp_region_guard.api.RegionAdmin.Result r = arenas().setShape(level, id, version(level, id), "test", "circle");
                h.assertTrue(r.ok(), "made a circle: " + r.message());
                JsonObject d = act(server, "MODERATOR", "regions_list", new JsonObject()).data().getAsJsonObject();
                JsonObject a = null, spawnLike = null;
                for (JsonElement e : d.getAsJsonArray("regions")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.get("id").getAsString().equals(id)) {
                        a = o;
                    } else if (spawnLike == null && o.get("type").getAsString().equals("protected")) {
                        spawnLike = o;
                    }
                }
                h.assertTrue(a != null && a.get("type").getAsString().equals("arena") && a.get("shape").getAsString().equals("circle"), "the arena with its shape: " + a);
                JsonObject s = a.getAsJsonObject("arena");
                h.assertTrue(s != null && s.get("radius").getAsInt() > 0 && s.has("battleSeconds") && s.get("secondsLeft").getAsInt() == 0 && s.has("fighters")
                        && s.has("fightersLeft") && s.has("pvp") && s.has("lastProfile") && s.get("regrowing").getAsInt() == -1, "its battle summary (D923): " + s);
                h.assertTrue(spawnLike == null || (spawnLike.get("shape").getAsString().equals("box") && !spawnLike.has("arena")), "any other region: a box, no summary");
                h.assertTrue(d.has("noTotem") && d.get("noTotem").getAsBoolean() == com.mrgregles.bsp_core.api.BspZones.isNoTotemServer(),
                        "BSP-Core's no-totem rule for this server (SU-196, D925): " + d.get("noTotem"));

                JsonObject f = new JsonObject();
                f.addProperty("dim", level.dimension().location().toString());
                f.addProperty("region", id);
                f.addProperty("version", version(level, id));
                JsonObject set = new JsonObject();
                set.addProperty("type", "protected");
                set.addProperty("name", "Renamed Ring");
                f.add("set", set);
                WebActions.Answer no = act(server, "ADMIN", "region_save", f);
                h.assertTrue(!no.ok() && no.message().contains("An arena is made, and its kind changed, on the ARENAS tab.") && no.message().contains("Nothing was saved"),
                        "an arena's kind is not changed from the regions editor (D922): " + no.message());
                set.remove("type");
                WebActions.Answer yes = act(server, "ADMIN", "region_save", f);
                h.assertTrue(yes.ok() && arenas().get(level, id).name().equals("Renamed Ring"), "its name saves as any region's: " + yes.message());

                RegionGuard.apiForTests(11); // Region Guard 0.9.0: no shapes or arenas
                d = act(server, "MODERATOR", "regions_list", new JsonObject()).data().getAsJsonObject();
                for (JsonElement e : d.getAsJsonArray("regions")) {
                    h.assertTrue(!e.getAsJsonObject().has("shape") && !e.getAsJsonObject().has("arena"), "api 11: no shape or summary sent");
                }
                h.succeed();
            } finally {
                RegionGuard.apiForTests(null);
                clean(level, id);
                tearDown();
            }
        }

        static void older_versions_read_without_controls_and_none_says_so(GameTestHelper h) {
            MinecraftServer server = h.getLevel().getServer();
            setUp();
            try {
                boolean real = RegionGuard.arenasReady();
                if (real) {
                    RegionGuard.apiForTests(12); // Region Guard 0.10.0: arenas read, no schedules, no controls (D905)
                    JsonObject snap = WebSnapshot.build(server, "alpha", List.of(), System.currentTimeMillis());
                    h.assertTrue(snap.get("arenas").getAsBoolean() && !snap.get("arenasCtl").getAsBoolean() && snap.getAsJsonArray("arenasNext").size() == 0,
                            "api 12: read only, no next starts: " + snap.get("arenasCtl"));
                    WebActions.Answer list = act(server, "OWNER", "arenas_list", new JsonObject());
                    h.assertTrue(list.ok() && !list.data().getAsJsonObject().get("controls").getAsBoolean(), "api 12: the list, without controls");
                    WebActions.Answer up = act(server, "OWNER", "arenas_upcoming", new JsonObject());
                    h.assertTrue(!up.ok() && up.message().contains("Region Guard 0.11.0 and BSP-Core 1.31.0"), "api 12: no upcoming events: " + up.message());

                    RegionGuard.apiForTests(null);
                    BspCore.raidKitsVersionForTests(1); // BSP-Core 1.30.0: raid kits without the staff tools
                    snap = WebSnapshot.build(server, "alpha", List.of(), System.currentTimeMillis());
                    h.assertTrue(snap.get("arenas").getAsBoolean() && !snap.get("arenasCtl").getAsBoolean() && !snap.has("rkAt"), "BSP-Core 1.30.0: read only too (D905)");
                    BspCore.raidKitsVersionForTests(null);
                }
                RegionGuard.apiForTests(0); // no Region Guard
                JsonObject snap = WebSnapshot.build(server, "alpha", List.of(), System.currentTimeMillis());
                h.assertTrue(!snap.get("arenas").getAsBoolean() && !snap.get("arenasCtl").getAsBoolean() && !snap.has("arenaList") && !snap.has("arenasAt")
                        && snap.get("arenasApi").getAsInt() == 0, "without Region Guard the snapshot says so: " + snap.get("arenas"));
                for (String action : List.of("arenas_list", "arena_get", "arena_live", "arena_choices", "arenas_upcoming")) {
                    JsonObject f = new JsonObject();
                    f.addProperty("dim", "minecraft:overworld");
                    f.addProperty("arena", "none");
                    WebActions.Answer a = act(server, "OWNER", action, f);
                    h.assertTrue(a != null && !a.ok() && a.message().contains("Region Guard 0.10.0 or newer is not on this server"), action + " says Region Guard is missing: " + (a == null ? null : a.message()));
                }
                h.succeed();
            } finally {
                tearDown();
            }
        }
    }
}
