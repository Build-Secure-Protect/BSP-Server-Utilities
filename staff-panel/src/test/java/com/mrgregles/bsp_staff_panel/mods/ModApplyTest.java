package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.store.Account;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.store.PanelStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * APPLY and UNDO (SU-250a): two presses within 3 seconds with a fresh code, refused when the plan changed, the mode not
 * yet built, or a batch is running; the steps in order with every one in the journal and the Action Log (the shared
 * table, the servers' notice, the panel's log); a step that fails puts its server back and stops the batch; an upload
 * that does not arrive whole is caught; the staged batch cleared once applied; UNDO of the last batch, refused on a server
 * whose files changed, the others going back; a batch the panel's stop cut short marked interrupted. No server is ever
 * started, stopped or sent a command, and nothing is deleted.
 */
class ModApplyTest {
    static final byte[] KEY = ModsCheckTest.KEY;
    static final String SPAWN = ModPlannerTest.SPAWN.uuid(), MOON = ModPlannerTest.MOON, FROST = ModPlannerTest.FROST;
    static final byte[] OLD = "old create".getBytes(StandardCharsets.UTF_8);
    static final String OLD_JAR = "create-0.5.1.f.jar", NEW_JAR = "create-1.20.1-0.5.1.j.jar";
    @TempDir
    Path tmp;

    private record Net(FakePtero ptero, MemoryStore store, ModStage stage, ModPlanner planner, ModApply apply, AtomicLong clock, List<String> notices,
                       List<Runnable> deferred) {
    }

    private static PanelStore.WebModsRow row(String server, long at, String ptero, boolean create) {
        String json = create ? ModsCheckTest.list(server, at, ptero, OLD_JAR + "|create|0.5.1.f") : ModsCheckTest.list(server, at, ptero);
        return new PanelStore.WebModsRow(server, at, Signed.seal(KEY, json.replace("\"size\":100", "\"size\":" + OLD.length)));
    }

    private Net network(boolean defer) throws Exception {
        AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 17, 14, 32, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli());
        FakePtero p = new FakePtero(clock::get);
        for (String[] s : new String[][]{{SPAWN, "BSP-Spawn", "Node .26"}, {MOON, "BSP-Moongrove", "Node .28"}, {FROST, "BSP-Frostwarf", "Node .27"}}) {
            p.add(s[0], s[1], s[2]);
        }
        p.put("aaaa0001", "/mods/" + OLD_JAR, OLD);
        p.put("cccc0003", "/mods/" + OLD_JAR, OLD);
        p.put("aaaa0001", "/mods/config-notes.txt", new byte[3]);
        p.server("cccc0003").state = Ptero.State.OFFLINE;
        MemoryStore store = new MemoryStore();
        store.putWebMods(row("Spawn", clock.get() - 1000, SPAWN, true));
        store.putWebMods(row("Moongrove", clock.get() - 1000, MOON, true));
        store.putWebMods(row("Frostwarf", clock.get() - 1000, FROST, false));
        ModStage stage = new ModStage(tmp.resolve("staging"), clock::get);
        byte[] c = ModsJarTest.jar(ModsJarTest.toml("create"), "0.5.1.j");
        stage.upload("Mrgregles", NEW_JAR, c.length, new ByteArrayInputStream(c));
        ModPlanner planner = new ModPlanner(p, store, KEY, stage, clock::get, ZoneOffset.UTC, tmp.resolve("reads"));
        List<String> notices = new CopyOnWriteArrayList<>();
        List<Runnable> deferred = new ArrayList<>();
        ModsLog log = new ModsLog(store, () -> (kind, payload) -> notices.add(kind + "|" + payload), clock::get);
        ModApply apply = new ModApply(planner, p, stage, store, log, clock::get, defer ? deferred::add : Runnable::run);
        apply.pauseWith(ms -> { }); // no real waits between tries
        return new Net(p, store, stage, planner, apply, clock, notices, deferred);
    }

    static Account owner() {
        Account a = new Account();
        a.id = 1;
        a.mcName = "Mrgregles";
        a.email = "owner@bsp.test";
        return a;
    }

    /** "123456" and "654321" hold once each; anything else is wrong. */
    static ModApply.CodeCheck codes() {
        Set<String> used = new java.util.HashSet<>();
        return (id, code) -> Set.of("123456", "654321").contains(code) && used.add(code) ? null : "That code is wrong or already used: wait for the next one.";
    }

    private static boolean ok(JsonObject o) {
        return o.get("ok").getAsBoolean();
    }

    private static String msg(JsonObject o) {
        return o.get("message").getAsString();
    }

    private JsonObject applyBoth(Net n, String planId, ModApply.CodeCheck codes) throws Exception {
        JsonObject first = n.apply().apply(owner(), planId, Set.of(), "next", false, "", codes);
        assertTrue(ok(first) && first.get("sure").getAsBoolean(), first.toString());
        n.clock().addAndGet(1_500);
        return n.apply().apply(owner(), planId, Set.of(), "next", true, "123456", codes);
    }

    private static List<String> names(FakePtero p, String id, String dir) throws Exception {
        return p.list(id, dir).stream().map(Ptero.Entry::name).sorted().toList();
    }

    private void nothingChanged(Net n) {
        assertTrue(n.ptero().calls().stream().noneMatch(c -> c.startsWith("rename") || c.startsWith("upload") || c.startsWith("createFolder")), n.ptero().calls().toString());
    }

    @Test
    void two_presses_within_3_seconds_and_a_fresh_code_or_nothing_changes() throws Exception {
        Net n = network(false);
        ModApply.CodeCheck codes = codes();
        String id = n.planner().plan(Set.of()).id();
        assertEquals("Press APPLY first, then SURE? APPLY.", msg(n.apply().apply(owner(), id, Set.of(), "next", true, "123456", codes)));
        assertEquals("MAINTENANCE NOW is not set up on this panel: choose NEXT RESTART.", msg(n.apply().apply(owner(), id, Set.of(), "now", false, "", codes)));
        assertEquals("The plan changed since you saw it: look at it again before applying.", msg(n.apply().apply(owner(), "0000", Set.of(), "next", false, "", codes)));
        n.apply().apply(owner(), id, Set.of(), "next", false, "", codes);
        n.clock().addAndGet(ModApply.SURE_MS + ModApply.SURE_GRACE_MS + 1);
        assertTrue(msg(n.apply().apply(owner(), id, Set.of(), "next", true, "123456", codes)).startsWith("SURE? APPLY came more than 3 seconds after APPLY"));
        n.apply().apply(owner(), id, Set.of(), "next", false, "", codes);
        assertEquals("That code is wrong or already used: wait for the next one.", msg(n.apply().apply(owner(), id, Set.of(), "next", true, "999999", codes)));
        assertEquals("Press APPLY first, then SURE? APPLY.", msg(n.apply().apply(owner(), id, Set.of(), "next", true, "123456", codes)), "a refused second press needs a new first one");
        nothingChanged(n);
        assertTrue(n.store().modsBatches(5).isEmpty());
        assertTrue(n.store().actionLog().isEmpty());
    }

    @Test
    void apply_swaps_the_jars_server_by_server_and_writes_every_step() throws Exception {
        Net n = network(false);
        ModPlan plan = n.planner().plan(Set.of());
        String newDir = plan.newDir();
        JsonObject started = applyBoth(n, plan.id(), codes());
        assertTrue(ok(started), started.toString());
        String oldDir = "/mods-old/2026-12-17";
        for (String sid : List.of("aaaa0001", "cccc0003")) {
            assertTrue(names(n.ptero(), sid, "/mods").contains(NEW_JAR) && !names(n.ptero(), sid, "/mods").contains(OLD_JAR), sid);
            assertEquals(List.of(OLD_JAR), names(n.ptero(), sid, oldDir), "the old jar kept, never deleted");
            assertArrayEquals(OLD, n.ptero().server(sid).files.get(oldDir + "/" + OLD_JAR));
        }
        assertTrue(names(n.ptero(), "aaaa0001", "/mods").contains("config-notes.txt"), "nothing else in /mods touched");
        assertTrue(n.ptero().calls().stream().noneMatch(c -> c.startsWith("power") || c.startsWith("command")), "next restart: no power, no console");
        assertTrue(n.ptero().calls().stream().noneMatch(c -> c.contains("frostwarf") || c.startsWith("upload bbbb0002") || c.startsWith("rename bbbb0002")), "a server with nothing to change is not touched");

        PanelStore.ModsBatchRow row = n.store().modsBatches(1).get(0);
        assertEquals("done", row.state());
        assertEquals("apply", row.kind());
        assertEquals("Mrgregles", row.byName());
        JsonObject j = JsonParser.parseString(row.journal()).getAsJsonObject();
        for (var e : j.getAsJsonArray("servers")) {
            JsonObject s = e.getAsJsonObject();
            assertEquals("done", s.get("status").getAsString());
            s.getAsJsonArray("steps").forEach(st -> assertTrue(st.getAsJsonObject().get("done").getAsBoolean()));
        }
        assertEquals(List.of("Moongrove", "Spawn"), j.getAsJsonArray("servers").asList().stream().map(e -> e.getAsJsonObject().get("bsp").getAsString()).toList());

        List<String> log = n.store().actionLog().stream().map(r -> r[2] + ": " + r[4]).toList();
        assertEquals(List.of(
                "Moongrove: uploaded " + NEW_JAR + " to " + newDir + "/",
                "Moongrove: moved " + OLD_JAR + " out of /mods to " + oldDir + "/",
                "Moongrove: moved " + NEW_JAR + " into /mods",
                "Moongrove: mods updated: " + OLD_JAR + " → " + NEW_JAR + "; takes effect at the next restart",
                "Spawn: uploaded " + NEW_JAR + " to " + newDir + "/",
                "Spawn: moved " + OLD_JAR + " out of /mods to " + oldDir + "/",
                "Spawn: moved " + NEW_JAR + " into /mods",
                "Spawn: mods updated: " + OLD_JAR + " → " + NEW_JAR + "; takes effect at the next restart"), log, "every step, against the server it changed (D1055)");
        assertTrue(n.store().actionLog().stream().allMatch(r -> r[3].equals("Mrgregles (panel)")));
        assertEquals(8, n.notices().size());
        String[] notice = n.notices().get(0).split("\\|", 2)[1].split(ModsLog.SEP, -1);
        assertEquals("log", n.notices().get(0).split("\\|")[0]);
        assertEquals(10, notice.length, "the game servers' LogEntry.decode takes ten fields");
        assertEquals(List.of("Moongrove", "", "Mrgregles (panel)", "console", "Mrgregles (panel)", String.valueOf(0x9AA3B5), "mods"), List.of(notice).subList(2, 9));
        assertEquals(8, n.store().logStarting(0, "MODS: ", 20).size(), "and the panel's own log");
        assertTrue(n.stage().list().isEmpty(), "the batch leaves the panel's disk once applied");
        assertEquals(0, n.apply().running());
    }

    @Test
    void a_failed_step_puts_its_server_back_and_stops_the_batch() throws Exception {
        Net n = network(false);
        n.ptero().failAfter("rename", "cccc0003", 1, 403, "Wings is restarting"); // a 403: not a passing error, so no second try
        ModPlan plan = n.planner().plan(Set.of());
        String newDir = plan.newDir();
        JsonObject started = applyBoth(n, plan.id(), codes());
        assertTrue(ok(started));
        assertEquals(List.of(OLD_JAR), names(n.ptero(), "cccc0003", "/mods"), "Moongrove's old jar is back in /mods");
        assertEquals(List.of(NEW_JAR), names(n.ptero(), "cccc0003", newDir), "the upload stays where it was: nothing is deleted");
        assertEquals(List.of("config-notes.txt", OLD_JAR), names(n.ptero(), "aaaa0001", "/mods"), "Spawn was not started");
        PanelStore.ModsBatchRow row = n.store().modsBatches(1).get(0);
        assertEquals("failed", row.state());
        JsonArray servers = JsonParser.parseString(row.journal()).getAsJsonObject().getAsJsonArray("servers");
        assertEquals("put_back", servers.get(0).getAsJsonObject().get("status").getAsString());
        assertEquals("not_started", servers.get(1).getAsJsonObject().get("status").getAsString());
        String last = n.store().actionLog().get(n.store().actionLog().size() - 1)[4];
        assertEquals("The update failed at move " + newDir + "/" + NEW_JAR + " → /mods/" + NEW_JAR + ": Wings is restarting. Put back as it was.", last);
        assertEquals(1, n.stage().list().size(), "a failed batch keeps its jars, to try again");
        assertTrue(n.planner().plan(Set.of()).ok(), "and the plan can be made again");
    }

    @Test
    void a_move_whose_answer_was_lost_but_was_made_counts_as_done() throws Exception {
        Net n = network(false);
        n.ptero().loseAnswer("rename", "aaaa0001");
        JsonObject started = applyBoth(n, n.planner().plan(Set.of()).id(), codes());
        assertTrue(ok(started), started.toString());
        assertTrue(names(n.ptero(), "aaaa0001", "/mods").contains(NEW_JAR) && !names(n.ptero(), "aaaa0001", "/mods").contains(OLD_JAR),
                "the lost answer's move was made, so the batch went on rather than putting back half of it: " + names(n.ptero(), "aaaa0001", "/mods"));
        assertEquals("done", n.store().modsBatches(1).get(0).state());
    }

    @Test
    void an_upload_that_does_not_arrive_whole_is_caught_before_anything_moves() throws Exception {
        Net n = network(false);
        n.ptero().shortUploads = true;
        applyBoth(n, n.planner().plan(Set.of()).id(), codes());
        assertEquals(List.of(OLD_JAR), names(n.ptero(), "cccc0003", "/mods"));
        assertTrue(n.ptero().calls().stream().noneMatch(c -> c.startsWith("rename")), "nothing moved");
        String last = n.store().actionLog().get(n.store().actionLog().size() - 1)[4];
        assertTrue(last.contains("did not arrive whole") && last.endsWith("Put back as it was."), last);
    }

    @Test
    void one_batch_at_a_time() throws Exception {
        Net n = network(true);
        String id = n.planner().plan(Set.of()).id();
        JsonObject started = applyBoth(n, id, codes());
        assertTrue(ok(started));
        assertEquals(started.get("batch").getAsLong(), n.apply().running());
        assertEquals("A batch is running: wait for it to finish.", msg(n.apply().apply(owner(), id, Set.of(), "next", false, "", codes())));
        assertEquals("A batch is running: wait for it to finish.", msg(n.apply().undo(owner(), "x", "next", false, "", codes())));
        n.deferred().forEach(Runnable::run);
        assertEquals(0, n.apply().running());
        assertEquals("done", n.store().modsBatches(1).get(0).state());
    }

    @Test
    void undo_looks_past_a_cancelled_batch_and_refuses_a_server_with_a_jar_added_since() throws Exception {
        Net n = network(false);
        JsonObject started = applyBoth(n, n.planner().plan(Set.of()).id(), codes());
        long applied = started.get("batch").getAsLong();
        n.store().insertModsBatch(new PanelStore.ModsBatchRow(0, n.clock().get(), "Mrgregles", "apply", "cancelled", "{}", 0));
        n.store().insertModsBatch(new PanelStore.ModsBatchRow(0, n.clock().get(), "Mrgregles", "maintenance", "done", "{}", 0));
        JsonObject u = n.apply().undoPlan();
        assertTrue(ok(u), u.toString());
        assertEquals(applied, u.get("batch").getAsLong(), "a cancelled batch and MAINTENANCE on its own changed no file: the APPLY before them is undone");

        n.ptero().put("aaaa0001", "/mods/bundle-b.jar", "added by SFTP".getBytes(StandardCharsets.UTF_8));
        u = n.apply().undoPlan();
        JsonObject spawn = null;
        for (var e : u.getAsJsonArray("servers")) {
            if (e.getAsJsonObject().get("identifier").getAsString().equals("aaaa0001")) {
                spawn = e.getAsJsonObject();
            }
        }
        assertTrue(spawn != null && "refused".equals(spawn.get("status").getAsString()) && spawn.get("message").getAsString().contains("bundle-b.jar"),
                "a jar added to /mods since could make two copies of a mod: " + spawn);
    }

    @Test
    void the_24_hour_clean_up_waits_while_a_batch_runs() throws Exception {
        Net n = network(true);
        JsonObject started = applyBoth(n, n.planner().plan(Set.of()).id(), codes());
        assertTrue(ok(started));
        n.clock().addAndGet(ModStage.KEEP_MS + 1);
        assertEquals(0, n.stage().sweep(), "the running batch still needs its jars");
        assertEquals(1, n.stage().list().size());
        n.deferred().forEach(Runnable::run);
        assertEquals(0, n.apply().running());
    }

    @Test
    void undo_puts_the_last_batch_back_and_is_refused_where_files_changed() throws Exception {
        Net n = network(false);
        ModApply.CodeCheck codes = codes();
        assertFalse(ok(n.apply().undoPlan()), "nothing to undo yet");
        applyBoth(n, n.planner().plan(Set.of()).id(), codes);
        n.ptero().put("aaaa0001", "/mods/" + NEW_JAR, "changed by SFTP".getBytes(StandardCharsets.UTF_8)); // Spawn's new jar changed since
        JsonObject plan = n.apply().undoPlan();
        assertTrue(ok(plan), plan.toString());
        JsonArray servers = plan.getAsJsonArray("servers");
        JsonObject moon = servers.get(0).getAsJsonObject(), spawn = servers.get(1).getAsJsonObject();
        assertEquals("1 back, 1 out to /mods-old/2026-12-17/undone/.", moon.get("message").getAsString());
        assertEquals("Refused: " + NEW_JAR + " changed since the batch.", spawn.get("message").getAsString());
        assertEquals("1 server go back; 1 refused, as their files changed since.", msg(plan));

        String id = plan.get("id").getAsString();
        assertTrue(ok(n.apply().undo(owner(), id, "next", false, "", codes)));
        n.clock().addAndGet(1_000);
        JsonObject codeRefused = n.apply().undo(owner(), id, "next", true, "111111", codes);
        assertFalse(ok(codeRefused));
        assertTrue(ok(n.apply().undo(owner(), id, "next", false, "", codes)));
        assertFalse(ok(n.apply().undo(owner(), id, "next", true, "123456", codes)), "the code APPLY used is refused");
        assertTrue(ok(n.apply().undo(owner(), id, "next", false, "", codes)));
        JsonObject done = n.apply().undo(owner(), id, "next", true, "654321", codes);
        assertTrue(ok(done), done.toString());
        assertEquals(List.of(OLD_JAR), names(n.ptero(), "cccc0003", "/mods"), "Moongrove's old jar is back");
        assertEquals(List.of(NEW_JAR), names(n.ptero(), "cccc0003", "/mods-old/2026-12-17/undone"));
        assertTrue(names(n.ptero(), "aaaa0001", "/mods").contains(NEW_JAR), "Spawn refused: left as it is");
        List<PanelStore.ModsBatchRow> rows = n.store().modsBatches(5);
        assertEquals("undo", rows.get(0).kind());
        assertEquals("done", rows.get(0).state());
        assertEquals(rows.get(1).id(), rows.get(0).undoOf());
        assertEquals("partly undone", rows.get(1).state());
        String undoLine = n.store().actionLog().get(n.store().actionLog().size() - 1)[4];
        assertEquals("UNDO done: " + OLD_JAR + " back in /mods, " + NEW_JAR + " out; takes effect at the next restart", undoLine);
        assertEquals("Nothing to undo: the last batch was an UNDO, or no batch changed a server.", msg(n.apply().undoPlan()));
    }

    @Test
    void a_batch_cut_short_by_the_panel_s_stop_is_marked_interrupted() throws Exception {
        Net n = network(false);
        long id = n.store().insertModsBatch(new PanelStore.ModsBatchRow(0, 1L, "Mrgregles", "apply", "running", "{\"kind\":\"apply\",\"servers\":[]}", 0));
        n.apply().recover();
        PanelStore.ModsBatchRow r = n.store().modsBatches(1).get(0);
        assertEquals(id, r.id());
        assertEquals("interrupted", r.state());
        assertTrue(JsonParser.parseString(r.journal()).getAsJsonObject().get("message").getAsString().startsWith("The panel stopped while this batch ran"));
        JsonObject b = n.apply().batches(5);
        assertEquals(0, b.get("running").getAsLong());
        assertEquals("interrupted", b.getAsJsonArray("batches").get(0).getAsJsonObject().get("state").getAsString());
    }

    @Test
    void the_action_log_s_words_for_each_step() {
        JsonObject up = JsonParser.parseString("{\"kind\":\"upload\",\"to\":\"/mods-new/b/x.jar\"}").getAsJsonObject();
        assertEquals("uploaded x.jar to /mods-new/b/", ModApply.describe(up));
        assertNull(ModApply.describe(JsonParser.parseString("{\"kind\":\"folder\",\"to\":\"/mods-old/d\"}").getAsJsonObject()), "folders are not logged");
        assertEquals("moved x.jar out of /mods to /mods-old/d/undone/",
                ModApply.describe(JsonParser.parseString("{\"kind\":\"move\",\"from\":\"/mods/x.jar\",\"to\":\"/mods-old/d/undone/x.jar\"}").getAsJsonObject()));
        assertEquals("Mrgregles (panel)", ModsLog.actor("Mrgregles"));
        assertEquals(32, ModsLog.actor("A_Very_Long_Name_16" + "x".repeat(20)).length());
    }

    @Test
    void a_fresh_server_with_no_mods_old_or_mods_new_is_planned_and_its_folders_made_one_level_at_a_time() throws Exception {
        Net n = network(false);
        assertFalse(n.ptero().server("aaaa0001").dirs.contains("/mods-old"), "a server that never had an update");
        assertFalse(n.ptero().server("aaaa0001").dirs.contains("/mods-new"));
        ModPlan plan = n.planner().plan(Set.of());
        assertTrue(plan.servers().stream().noneMatch(s -> s.message() != null && s.message().contains("could not be listed")), plan.servers().toString());
        assertTrue(plan.ok(), plan.message());
        // the network's Wings answers 500 for a missing folder (SU-257): it is never asked for
        assertTrue(n.ptero().calls().stream().noneMatch(c -> c.startsWith("list ") && (c.endsWith(" /mods-old") || c.endsWith(" /mods-new"))),
                n.ptero().calls().toString());
        assertTrue(ok(applyBoth(n, plan.id(), codes())));
        List<String> made = n.ptero().calls().stream().filter(c -> c.startsWith("createFolder aaaa0001")).map(c -> c.substring(c.lastIndexOf(' ') + 1)).toList();
        assertEquals(List.of("/mods-new", plan.newDir(), "/mods-old", plan.oldDir()), made, "parents first, one level each, each once");
        assertEquals(List.of(OLD_JAR), names(n.ptero(), "aaaa0001", plan.oldDir()), "the old jar went to today's folder");
        assertTrue(names(n.ptero(), "aaaa0001", "/mods").contains(NEW_JAR));

        ModPlan again = n.planner().plan(Set.of()); // now the folders exist: they are listed, and today's name is taken
        assertTrue(again.servers().stream().noneMatch(s -> s.message() != null && s.message().contains("could not be listed")));
    }

    @Test
    void a_plan_where_no_server_can_be_listed_says_so() throws Exception {
        Net n = network(false);
        for (String id : List.of("aaaa0001", "bbbb0002", "cccc0003")) {
            n.ptero().failFrom("list", id, 0);
        }
        ModPlan plan = n.planner().plan(Set.of());
        assertEquals("No server could be planned: each one's tile says why.", plan.message());
        assertFalse(plan.ok());
    }

    @Test
    void a_passing_error_on_a_step_is_tried_again_and_the_batch_goes_on() throws Exception {
        Net n = network(false);
        n.ptero().failAfter("rename", "cccc0003", 1, 500, "Wings is restarting"); // once: the second try goes through
        ModPlan plan = n.planner().plan(Set.of());
        assertTrue(ok(applyBoth(n, plan.id(), codes())));
        assertEquals("done", n.store().modsBatches(1).get(0).state());
        assertTrue(names(n.ptero(), "cccc0003", "/mods").contains(NEW_JAR));
    }

    @Test
    void a_move_wings_answers_but_does_not_make_puts_the_server_back() throws Exception {
        Net n = network(true);
        ModPlan plan = n.planner().plan(Set.of());
        assertTrue(ok(applyBoth(n, plan.id(), codes())));
        n.ptero().server("aaaa0001").files.remove("/mods/" + OLD_JAR); // gone before its move: Wings answers 204 and does nothing
        n.deferred().forEach(Runnable::run);
        PanelStore.ModsBatchRow row = n.store().modsBatches(1).get(0);
        assertEquals("failed", row.state(), "what is where is checked after the moves (audit)");
        assertTrue(row.journal().contains("is not in /mods-old"), row.journal());
        assertFalse(names(n.ptero(), "aaaa0001", "/mods").contains(NEW_JAR), "put back: the new jar went out again");
    }

    @Test
    void the_second_press_checks_the_code_before_planning_again() throws Exception {
        Net n = network(false);
        ModApply.CodeCheck codes = codes();
        String id = n.planner().plan(Set.of()).id();
        assertTrue(ok(n.apply().apply(owner(), id, Set.of(), "next", false, "", codes)));
        int before = n.ptero().calls().size();
        n.clock().addAndGet(1_000);
        assertEquals("That code is wrong or already used: wait for the next one.", msg(n.apply().apply(owner(), id, Set.of(), "next", true, "999999", codes)));
        assertEquals(before, n.ptero().calls().size(), "a wrong code is refused before Pterodactyl is asked anything (audit: a code read late no longer expires while a plan runs)");
    }

    @Test
    void jars_this_panel_put_in_mods_are_not_downloaded_again_before_the_server_restarts() throws Exception {
        Net n = network(false);
        ModPlan plan = n.planner().plan(Set.of());
        assertTrue(ok(applyBoth(n, plan.id(), codes())));
        byte[] spark = ModsJarTest.jar(ModsJarTest.toml("spark"), "1.10.73");
        n.stage().upload("Mrgregles", "spark-1.10.73.jar", spark.length, new ByteArrayInputStream(spark));
        int before = n.ptero().calls().size();
        n.planner().plan(Set.of());
        assertTrue(n.ptero().calls().subList(before, n.ptero().calls().size()).stream().noneMatch(c -> c.startsWith("download") && c.contains(NEW_JAR)),
                "the mod list still names the old jar, but the panel knows what it put there (audit)");
    }

    @Test
    void a_starting_server_is_left_out_and_an_unknown_setup_is_said_not_guessed() throws Exception {
        Net n = network(false);
        n.ptero().server("aaaa0001").state = Ptero.State.STARTING;
        ModPlan plan = n.planner().plan(Set.of());
        ModPlan.Server spawn = plan.servers().stream().filter(x -> x.identifier().equals("aaaa0001")).findFirst().orElseThrow();
        assertEquals(ModPlan.Status.LEFT_OUT, spawn.status());
        assertTrue(spawn.message().startsWith("It is starting right now"), spawn.message());
        assertTrue(plan.clientUnknown().startsWith("No network-wide TRUST MY SETUP"), "no setup taken: \"?\" on the page, not \"server\" (audit): " + plan.clientUnknown());
    }
}
