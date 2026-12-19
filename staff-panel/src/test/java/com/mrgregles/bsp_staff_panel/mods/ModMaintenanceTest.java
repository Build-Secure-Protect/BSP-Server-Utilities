package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.store.PanelStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Maintenance mode (SU-250b; D1048, D1049, D1057 to D1063): alerts paused for the batch's servers only; one countdown by
 * the servers' own titles or by console; Pterodactyl's stop, the files once all have stopped, then start (never restart);
 * live again when the snapshot is heard, or alerts back on after 15 minutes; a server already off changed and kept off;
 * a server that does not stop waits for KILL (two presses) or WAIT 5 MORE while the others go on; CANCEL during the
 * countdown; MAINTENANCE on its own held until END; a file failure puts back, skips the rest's files and still starts all.
 */
class ModMaintenanceTest {
    static final byte[] KEY = ModsCheckTest.KEY;
    static final String SPAWN = "aaaa0001", MOON = "cccc0003";
    static final String OLD_JAR = ModApplyTest.OLD_JAR, NEW_JAR = ModApplyTest.NEW_JAR;
    @TempDir
    Path tmp;

    private record Net(FakePtero ptero, MemoryStore store, ModStage stage, ModPlanner planner, ModApply apply, ModMaintenance m, AtomicLong clock,
                       List<String> asked, Map<String, String> refuse, List<String> paused, List<String> resumed) {
    }

    private Net network(boolean moonRunning) throws Exception {
        AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 17, 14, 32, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli());
        FakePtero p = new FakePtero(clock::get);
        p.add(ModPlannerTest.SPAWN.uuid(), "BSP-Spawn", "Node .26");
        p.add(ModPlannerTest.MOON, "BSP-Moongrove", "Node .28");
        p.add(ModPlannerTest.FROST, "BSP-Frostwarf", "Node .27");
        p.put(SPAWN, "/mods/" + OLD_JAR, ModApplyTest.OLD);
        p.put(MOON, "/mods/" + OLD_JAR, ModApplyTest.OLD);
        if (!moonRunning) {
            p.server(MOON).state = Ptero.State.OFFLINE;
        }
        MemoryStore store = new MemoryStore();
        for (String[] s : new String[][]{{"Spawn", ModPlannerTest.SPAWN.uuid(), "1"}, {"Moongrove", ModPlannerTest.MOON, "1"}, {"Frostwarf", ModPlannerTest.FROST, ""}}) {
            String json = s[2].isEmpty() ? ModsCheckTest.list(s[0], 1L, s[1]) : ModsCheckTest.list(s[0], 1L, s[1], OLD_JAR + "|create|0.5.1.f");
            store.putWebMods(new PanelStore.WebModsRow(s[0], 1L, Signed.seal(KEY, json.replace("\"size\":100", "\"size\":" + ModApplyTest.OLD.length))));
        }
        ModStage stage = new ModStage(tmp.resolve("staging"), clock::get);
        byte[] c = ModsJarTest.jar(ModsJarTest.toml("create"), "0.5.1.j");
        stage.upload("Mrgregles", NEW_JAR, c.length, new ByteArrayInputStream(c));
        ModPlanner planner = new ModPlanner(p, store, KEY, stage, clock::get, ZoneOffset.UTC, tmp.resolve("reads"));
        ModApply apply = new ModApply(planner, p, stage, store, new ModsLog(store, () -> null, clock::get), clock::get, Runnable::run);
        apply.pauseWith(ms -> { });
        List<String> asked = new CopyOnWriteArrayList<>(), paused = new CopyOnWriteArrayList<>(), resumed = new CopyOnWriteArrayList<>();
        Map<String, String> refuse = new LinkedHashMap<>();
        ModMaintenance m = new ModMaintenance(apply, (servers, by, action) -> {
            Map<String, String> out = new LinkedHashMap<>();
            for (String s : servers) {
                asked.add(action + " " + s);
                out.put(s, refuse.get(s));
            }
            return out;
        }, new ModMaintenance.Alerts() {
            @Override
            public void pause(String server) {
                paused.add(server);
            }

            @Override
            public void resume(String server) {
                resumed.add(server);
            }
        }).withKey(KEY).stateCache(0); // the state cache's own test sets it back
        apply.withMaintenance(m);
        return new Net(p, store, stage, planner, apply, m, clock, asked, refuse, paused, resumed);
    }

    private static boolean ok(JsonObject o) {
        return o.get("ok").getAsBoolean();
    }

    private void applyNow(Net n) throws Exception {
        String id = n.planner().plan(Set.of()).id();
        ModApply.CodeCheck codes = ModApplyTest.codes();
        assertTrue(ok(n.apply().apply(ModApplyTest.owner(), id, Set.of(), "now", false, "", codes)));
        n.clock().addAndGet(1_000);
        JsonObject started = n.apply().apply(ModApplyTest.owner(), id, Set.of(), "now", true, "123456", codes);
        assertTrue(ok(started), started.toString());
    }

    private void after(Net n, long ms) {
        n.clock().addAndGet(ms);
        n.m().tick();
    }

    private List<String> log(Net n, String server) {
        return n.store().actionLog().stream().filter(r -> r[2].equals(server)).map(r -> r[4]).toList();
    }

    private List<String> power(Net n, String sid) {
        return n.ptero().calls().stream().filter(c -> c.startsWith("power " + sid)).map(c -> c.substring(c.lastIndexOf(' ') + 1)).toList();
    }

    private String phase(Net n, String bsp) {
        for (var e : n.m().json().getAsJsonArray("servers")) {
            if (e.getAsJsonObject().get("bsp").getAsString().equals(bsp)) {
                return e.getAsJsonObject().get("phase").getAsString();
            }
        }
        return "(none)";
    }

    @Test
    void maintenance_now_warns_stops_changes_starts_and_waits_for_the_snapshot() throws Exception {
        Net n = network(false);
        applyNow(n);
        assertEquals(List.of("Moongrove", "Spawn"), n.paused(), "only the batch's servers (D1057)");
        assertEquals(List.of("maintenance_warning Spawn"), n.asked(), "Moongrove is off: no warning (D1061)");
        assertTrue(n.m().json().get("canCancel").getAsBoolean());
        after(n, 59_000);
        assertEquals(List.of(), power(n, SPAWN), "nothing stops before the countdown ends");
        after(n, 1_000);
        assertEquals(List.of("stop", "start"), power(n, SPAWN), "stop, the files, then start: never restart (D1049)");
        assertEquals(List.of(), power(n, MOON), "a server already off is not started (D1061)");
        assertTrue(n.ptero().server(SPAWN).files.containsKey("/mods/" + NEW_JAR) && n.ptero().server(MOON).files.containsKey("/mods/" + NEW_JAR));
        List<String> calls = n.ptero().calls().stream().filter(c -> c.startsWith("power " + SPAWN) || c.startsWith("rename " + SPAWN)).toList();
        assertTrue(calls.get(0).endsWith("stop") && calls.get(calls.size() - 1).endsWith("start"), "files between stop and start: " + calls);
        assertEquals("starting", phase(n, "Spawn"));
        assertEquals(List.of("Moongrove"), n.resumed(), "Moongrove's alerts back on; Spawn's wait for it to be heard");

        n.m().heard("Spawn", n.clock().get() - 5_000, new JsonObject()); // heard before its start: not live
        after(n, 1_000);
        assertEquals("starting", phase(n, "Spawn"));
        n.m().heard("Spawn", n.clock().get() + 10, new JsonObject());
        after(n, 30_000);
        assertEquals(List.of("Moongrove", "Spawn"), n.resumed());
        assertFalse(n.m().json().get("running").getAsBoolean());
        PanelStore.ModsBatchRow row = n.store().modsBatches(1).get(0);
        assertEquals("done", row.state());
        assertTrue(n.stage().list().isEmpty());
        assertEquals(List.of(
                "maintenance: alerts paused; players warned by the server's titles: it stops in 60 s",
                "maintenance: stop sent (Pterodactyl's stop)",
                "maintenance: stopped",
                "uploaded " + NEW_JAR + " to " + n.store().modsBatches(1).get(0).journal().replaceAll(".*\"newDir\":\"([^\"]+)\".*", "$1") + "/",
                "moved " + OLD_JAR + " out of /mods to /mods-old/2026-12-17/",
                "moved " + NEW_JAR + " into /mods",
                "mods updated: " + OLD_JAR + " → " + NEW_JAR + "; the server starts with them",
                "maintenance: start sent (Pterodactyl's start)",
                "maintenance: live again: its snapshot is heard; alerts back on"), log(n, "Spawn"), "every step in the Action Log");
        assertTrue(log(n, "Moongrove").get(log(n, "Moongrove").size() - 1).equals("maintenance: it stays off, as it was before; alerts back on"));
    }

    @Test
    void a_server_whose_own_warning_fails_is_warned_by_console_at_every_mark() throws Exception {
        Net n = network(false);
        n.refuse().put("Spawn", "no answer");
        applyNow(n);
        n.m().tick();
        after(n, 30_000); // 30 s left
        after(n, 24_000); // 6 s left: nothing new
        after(n, 1_000); // 5 s
        after(n, 3_000); // 2 s: only the newest of 4, 3, 2
        after(n, 1_000); // 1 s
        List<String> subs = n.ptero().calls().stream().filter(c -> c.startsWith("command " + SPAWN + " title @a subtitle")).map(c -> c.replaceAll(".*Maintenance in (\\d+) s.*", "$1")).toList();
        assertEquals(List.of("60", "30", "5", "2", "1"), subs);
        assertEquals(4, ModMaintenance.consoleWarning(60).size());
        assertEquals("title @a title {\"text\":\"Server going down\",\"color\":\"gold\"}", ModMaintenance.consoleWarning(5).get(2));
        assertTrue(log(n, "Spawn").get(0).startsWith("maintenance: alerts paused; the warning goes by console"), log(n, "Spawn").get(0));
    }

    @Test
    void a_server_that_does_not_stop_waits_for_kill_while_the_others_go_on() throws Exception {
        Net n = network(true);
        n.ptero().server(SPAWN).stuck = true;
        applyNow(n);
        after(n, 60_000);
        assertEquals("stopping", phase(n, "Spawn"));
        assertTrue(n.ptero().server(MOON).files.containsKey("/mods/" + NEW_JAR) == false, "files wait until every server has stopped or is stuck (D1049)");
        after(n, ModMaintenance.STOP_WAIT_MS);
        assertEquals("stuck", phase(n, "Spawn"));
        assertEquals(List.of("stop", "start"), power(n, MOON), "Moongrove goes on");
        assertTrue(n.ptero().server(MOON).files.containsKey("/mods/" + NEW_JAR));
        assertFalse(n.resumed().contains("Spawn"), "the stuck server's alerts stay paused");
        assertTrue(log(n, "Spawn").contains("maintenance: not stopped within 5 minutes: waiting for KILL or WAIT 5 MORE on the MODS tab; its alerts stay paused"));
        assertEquals(List.of("stop"), power(n, SPAWN), "the panel never kills on its own");

        assertFalse(ok(n.m().kill(ModApplyTest.owner(), "Spawn", true)), "KILL needs its first press");
        assertFalse(ok(n.m().kill(ModApplyTest.owner(), "Moongrove", false)), "only a stuck server");
        assertTrue(n.m().kill(ModApplyTest.owner(), "Spawn", false).get("sure").getAsBoolean());
        n.clock().addAndGet(1_000);
        assertTrue(ok(n.m().kill(ModApplyTest.owner(), "Spawn", true)));
        after(n, 3_000);
        assertEquals(List.of("stop", "kill", "start"), power(n, SPAWN), "after KILL: its files, then start");
        assertTrue(n.ptero().server(SPAWN).files.containsKey("/mods/" + NEW_JAR));
        assertTrue(log(n, "Spawn").contains("maintenance: KILL sent by Mrgregles"));
    }

    @Test
    void wait_5_more_gives_the_stop_more_time() throws Exception {
        Net n = network(false);
        n.ptero().server(SPAWN).stuck = true;
        applyNow(n);
        after(n, 60_000);
        after(n, ModMaintenance.STOP_WAIT_MS);
        assertEquals("stuck", phase(n, "Spawn"));
        assertTrue(ok(n.m().waitMore(ModApplyTest.owner(), "Spawn")));
        assertEquals("stopping", phase(n, "Spawn"));
        n.ptero().server(SPAWN).state = Ptero.State.OFFLINE; // it stops on its own
        after(n, 3_000);
        assertEquals("starting", phase(n, "Spawn"));
    }

    @Test
    void not_heard_within_15_minutes_its_alerts_come_back_on_anyway() throws Exception {
        Net n = network(false);
        applyNow(n);
        after(n, 60_000);
        after(n, ModMaintenance.LIVE_WAIT_MS - 1_000);
        assertEquals("starting", phase(n, "Spawn"));
        after(n, 1_000);
        assertTrue(n.resumed().contains("Spawn"));
        assertTrue(log(n, "Spawn").get(log(n, "Spawn").size() - 1).startsWith("maintenance: not heard within 15 minutes of its start: alerts back on"));
        assertEquals("done", n.store().modsBatches(1).get(0).state());
    }

    @Test
    void cancel_during_the_countdown_stops_nothing_and_turns_alerts_back_on() throws Exception {
        Net n = network(true);
        n.refuse().put("Moongrove", "no answer");
        applyNow(n);
        after(n, 20_000);
        JsonObject c = n.m().cancel(ModApplyTest.owner());
        assertTrue(ok(c), c.toString());
        assertTrue(n.asked().contains("maintenance_cancel Spawn"), "the server's own countdown is cancelled");
        assertTrue(n.ptero().calls().contains("command " + MOON + " " + ModMaintenance.CONSOLE_CANCEL), "the console's players told too");
        assertEquals(Set.of("Spawn", "Moongrove"), Set.copyOf(n.resumed()));
        after(n, 60_000);
        assertTrue(power(n, SPAWN).isEmpty() && power(n, MOON).isEmpty(), "nothing shut down");
        assertTrue(n.ptero().calls().stream().noneMatch(x -> x.startsWith("rename") || x.startsWith("upload")), "no files changed");
        assertEquals("cancelled", n.store().modsBatches(1).get(0).state());
        assertEquals(1, n.stage().list().size(), "the batch stays staged");
        assertEquals(0, n.apply().running());
        assertFalse(ok(n.m().cancel(ModApplyTest.owner())), "nothing to cancel now");

        applyNow(n);
        after(n, 60_000);
        assertEquals("Too late to cancel: the stop has been sent.", n.m().cancel(ModApplyTest.owner()).get("message").getAsString());
    }

    @Test
    void a_file_failure_puts_back_skips_the_rest_and_still_starts_every_server() throws Exception {
        Net n = network(true);
        n.ptero().failAfter("rename", MOON, 1, 403, "Wings is restarting"); // a 403: not a passing error, so no second try
        applyNow(n);
        after(n, 60_000);
        assertEquals(List.of(OLD_JAR), n.ptero().list(MOON, "/mods").stream().map(Ptero.Entry::name).toList(), "Moongrove put back");
        assertTrue(n.ptero().server(SPAWN).files.containsKey("/mods/" + OLD_JAR), "Spawn's files not changed after the failure");
        assertEquals(List.of("stop", "start"), power(n, MOON));
        assertEquals(List.of("stop", "start"), power(n, SPAWN), "every server is started again");
        n.m().heard("Spawn", n.clock().get() + 1, new JsonObject());
        n.m().heard("Moongrove", n.clock().get() + 1, new JsonObject());
        after(n, 1_000);
        PanelStore.ModsBatchRow row = n.store().modsBatches(1).get(0);
        assertEquals("failed", row.state());
        var servers = JsonParser.parseString(row.journal()).getAsJsonObject().getAsJsonArray("servers");
        assertEquals("put_back", servers.get(0).getAsJsonObject().get("status").getAsString());
        assertEquals("not_started", servers.get(1).getAsJsonObject().get("status").getAsString());
        assertEquals(1, n.stage().list().size());
    }

    @Test
    void the_mode_is_part_of_what_the_first_press_approved() throws Exception {
        Net n = network(true);
        String id = n.planner().plan(Set.of()).id();
        ModApply.CodeCheck codes = ModApplyTest.codes();
        assertTrue(ok(n.apply().apply(ModApplyTest.owner(), id, Set.of(), "next", false, "", codes)));
        JsonObject second = n.apply().apply(ModApplyTest.owner(), id, Set.of(), "now", true, "123456", codes);
        assertEquals("Press APPLY first, then SURE? APPLY.", second.get("message").getAsString(), "NEXT RESTART approved, MAINTENANCE NOW sent: refused");
        assertEquals(0, n.apply().running());
        assertTrue(power(n, SPAWN).isEmpty());
    }

    @Test
    void a_server_whose_put_back_failed_is_left_stopped_never_started() throws Exception {
        Net n = network(true);
        n.ptero().failFrom("rename", MOON, 1); // the move in fails, and so does putting the old jar back
        applyNow(n);
        after(n, 60_000);
        after(n, 1_000);
        assertEquals("left_stopped", phase(n, "Moongrove"));
        assertEquals(List.of("stop"), power(n, MOON), "never started with /mods half changed");
        assertTrue(n.resumed().contains("Moongrove"), "its alerts back on, so it is noticed");
        assertTrue(log(n, "Moongrove").stream().anyMatch(l -> l.contains("it is not started")), log(n, "Moongrove").toString());
        assertEquals(List.of("stop", "start"), power(n, SPAWN), "the others are still started");
    }

    @Test
    void a_stop_that_could_not_be_sent_is_sent_again_while_it_waits() throws Exception {
        Net n = network(true);
        applyNow(n);
        n.clock().addAndGet(59_000);
        n.m().tick();
        n.ptero().failNext("power", SPAWN, 502, "Bad Gateway");
        after(n, 1_000);
        assertEquals("stopping", phase(n, "Spawn"), "no KILL offered at once");
        after(n, 3_000);
        List<String> sent = power(n, SPAWN);
        assertTrue(sent.size() >= 3 && sent.subList(0, 3).equals(List.of("stop", "stop", "start")), "sent again at the next poll, then it stops and starts: " + sent);
    }

    @Test
    void cancel_also_cancels_a_server_s_own_countdown_when_its_answer_was_lost() throws Exception {
        Net n = network(true);
        n.refuse().put("Moongrove", "no answer");
        applyNow(n);
        after(n, 10_000);
        assertTrue(ok(n.m().cancel(ModApplyTest.owner())));
        assertTrue(n.asked().contains("maintenance_cancel Moongrove"), "its own countdown may be running: told to stop it too");
        assertTrue(n.ptero().calls().contains("command " + MOON + " " + ModMaintenance.CONSOLE_CANCEL));
    }

    @Test
    void a_server_that_was_off_and_was_started_during_the_countdown_keeps_its_files() throws Exception {
        Net n = network(false);
        applyNow(n);
        n.m().tick();
        n.ptero().server(MOON).state = Ptero.State.RUNNING; // someone started it meanwhile
        after(n, 60_000);
        after(n, 1_000);
        assertEquals("off_kept", phase(n, "Moongrove"));
        assertTrue(n.ptero().server(MOON).files.containsKey("/mods/" + OLD_JAR), "its /mods not changed while running");
        assertTrue(power(n, MOON).isEmpty(), "neither stopped nor started by the panel");
        assertTrue(n.resumed().contains("Moongrove"));
        n.m().heard("Spawn", n.clock().get() + 1, new JsonObject());
        after(n, 1_000);
        assertEquals("partly done", n.store().modsBatches(1).get(0).state(), "a server got nothing: not done");
        assertEquals(1, n.stage().list().size(), "so the staged jars are kept for it");
    }

    @Test
    void cancel_still_works_while_pterodactyl_has_taken_no_stop() throws Exception {
        Net n = network(true);
        n.ptero().failFrom("power", SPAWN, 0);
        n.ptero().failFrom("power", MOON, 0);
        applyNow(n);
        after(n, 60_000);
        after(n, 3_000);
        assertEquals("stopping", phase(n, "Spawn"));
        JsonObject c = n.m().cancel(ModApplyTest.owner());
        assertTrue(ok(c), "no stop was taken, so nothing is going down: " + c);
        assertTrue(n.ptero().calls().contains("command " + SPAWN + " " + ModMaintenance.CONSOLE_CANCEL), "the players who heard going down hear it stays up");
        n.ptero().failFrom("power", SPAWN, -1);
        n.ptero().failFrom("power", MOON, -1);
        after(n, 10_000);
        assertTrue(n.ptero().server(SPAWN).state != Ptero.State.OFFLINE, "and no stop goes out later");
    }

    @Test
    void maintenance_on_its_own_holds_the_servers_until_end() throws Exception {
        Net n = network(true);
        ModApply.CodeCheck codes = ModApplyTest.codes();
        assertFalse(ok(n.m().alone(ModApplyTest.owner(), List.of("Nowhere"), false, "", codes)));
        assertTrue(n.m().alone(ModApplyTest.owner(), List.of("Spawn", "Frostwarf"), false, "", codes).get("sure").getAsBoolean());
        n.clock().addAndGet(1_000);
        assertFalse(ok(n.m().alone(ModApplyTest.owner(), List.of("Spawn", "Frostwarf"), true, "000000", codes)), "a wrong code");
        assertTrue(ok(n.m().alone(ModApplyTest.owner(), List.of("Spawn", "Frostwarf"), false, "", codes)));
        JsonObject started = n.m().alone(ModApplyTest.owner(), List.of("Spawn", "Frostwarf"), true, "123456", codes);
        assertTrue(ok(started), started.toString());
        assertEquals(List.of("Spawn", "Frostwarf"), n.paused());
        assertFalse(ok(n.m().endHeld(ModApplyTest.owner())), "nothing held yet");
        after(n, 60_000);
        assertEquals("held", phase(n, "Spawn"));
        assertEquals("held", phase(n, "Frostwarf"));
        assertEquals(List.of("stop"), power(n, SPAWN));
        assertTrue(n.ptero().calls().stream().noneMatch(x -> x.startsWith("rename") || x.startsWith("upload")), "no files on its own");
        assertTrue(n.resumed().isEmpty());
        assertTrue(ok(n.m().endHeld(ModApplyTest.owner())));
        after(n, 1_000);
        assertEquals(List.of("stop", "start"), power(n, SPAWN));
        n.m().heard("Spawn", n.clock().get() + 1, new JsonObject());
        n.m().heard("Frostwarf", n.clock().get() + 1, new JsonObject());
        after(n, 1_000);
        assertEquals("done", n.store().modsBatches(1).get(0).state());
        assertEquals("maintenance", n.store().modsBatches(1).get(0).kind());
        assertEquals(1, n.stage().list().size(), "the staged jars are not its business");
    }

    @Test
    void maintenance_now_without_maintenance_set_up_is_refused() throws Exception {
        Net n = network(false);
        ModApply bare = new ModApply(n.planner(), n.ptero(), n.stage(), n.store(), new ModsLog(n.store(), () -> null, n.clock()::get), n.clock()::get, Runnable::run);
        assertEquals("MAINTENANCE NOW is not set up on this panel: choose NEXT RESTART.",
                bare.apply(ModApplyTest.owner(), n.planner().plan(Set.of()).id(), Set.of(), "now", false, "", ModApplyTest.codes()).get("message").getAsString());
        assertTrue(n.asked().isEmpty(), "no warning sent");
    }

    @Test
    void a_start_that_could_not_be_sent_is_sent_again() throws Exception {
        Net n = network(false);
        applyNow(n);
        n.ptero().failAfter("power", SPAWN, 1, 502, "Bad Gateway"); // the stop goes, the first start does not
        after(n, 60_000);
        assertEquals("ready", phase(n, "Spawn"), "waiting to send the start again (audit: never left offline after one failed call)");
        after(n, ModMaintenance.POLL_MS);
        assertEquals("starting", phase(n, "Spawn"));
        assertEquals(List.of("stop", "start", "start"), power(n, SPAWN));
    }

    @Test
    void offline_must_hold_past_pterodactyl_s_state_cache_before_the_files() throws Exception {
        Net n = network(false);
        n.m().stateCache(ModMaintenance.STATE_CACHE_MS);
        applyNow(n);
        after(n, 60_000); // the stop; Spawn reads offline at once
        assertEquals("stopping", phase(n, "Spawn"), "one offline reading may be Pterodactyl's 20 s cache (audit)");
        assertFalse(n.ptero().server(SPAWN).files.containsKey("/mods/" + NEW_JAR));
        after(n, ModMaintenance.STATE_CACHE_MS);
        assertEquals("starting", phase(n, "Spawn"), "offline past the cache: the files, then the start");
        assertTrue(n.ptero().server(SPAWN).files.containsKey("/mods/" + NEW_JAR));
    }
}
