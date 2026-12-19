package com.mrgregles.bsp_staff_panel.mods;

import com.mrgregles.bsp_staff_panel.crypto.Signed;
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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The MODS tab's planner (SU-249): replacing, + ADD, a jar already there, the refusals (two jars with one mod id left, a
 * name taken, a jar it cannot read on a server that changes, an old jar it cannot move, a step outside the plan's jars),
 * jars newer than the mod list read once (D1045), libraries and other files left alone, servers left out with their
 * reasons, the folder names (D1051), the fingerprint, and the mods also in players' games.
 */
class ModPlannerTest {
    static final String OLD = "/mods-old/2026-12-17", NEW = "/mods-new/2026-12-17-143200";
    static final Ptero.Server SPAWN = new Ptero.Server("aaaa0001", "aaaa0001-0000-4000-8000-000000000001", "BSP-Spawn", "Node .26", false, FakePtero.DEPLOYER);
    @TempDir
    Path tmp;

    // ------------------------------------------------------------------ one server (pure)

    static ModStage.Staged staged(String id, String file, long size, String... mods) {
        List<JarReader.Mod> ms = new ArrayList<>();
        for (String m : mods) {
            ms.add(new JarReader.Mod(m, "2"));
        }
        return new ModStage.Staged(id, file, size, "ab".repeat(20), ms, "Mrgregles", 1L);
    }

    static ModLists.Jar jar(String file, long size, String... ids) {
        List<JarReader.Mod> ms = new ArrayList<>();
        for (String m : ids) {
            ms.add(new JarReader.Mod(m, "1"));
        }
        return new ModLists.Jar(file, size, 0, ms);
    }

    static Ptero.Entry file(String name, long size) {
        return new Ptero.Entry(name, true, size, 0);
    }

    static ModLists.ModList list(ModLists.Jar... jars) {
        return new ModLists.ModList("Spawn", 77L, SPAWN.uuid(), List.of(jars));
    }

    static ModPlan.Server plan(ModLists.ModList l, List<Ptero.Entry> listing, Map<String, ModPlanner.Known> reads, List<ModStage.Staged> batch, Set<String> adds) {
        return ModPlanner.planServer("Spawn", SPAWN, "running", l, listing, reads, batch, adds, OLD, NEW);
    }

    @Test
    void a_new_jar_replaces_the_old_one_in_three_steps_and_nothing_else_is_named() {
        ModPlan.Server s = plan(list(jar("create-0.5.1.f.jar", 100, "create"), jar("spark.jar", 50, "spark")),
                List.of(file("create-0.5.1.f.jar", 100), file("spark.jar", 50), file("readme.txt", 5), new Ptero.Entry("libs", false, 0, 0)),
                Map.of(), List.of(staged("s1", "create-0.5.1.j.jar", 120, "create")), Set.of());
        assertEquals(ModPlan.Status.CHANGES, s.status());
        assertEquals("1 jar out to /mods-old/2026-12-17/, 1 in.", s.message());
        assertEquals(List.of(new ModPlan.Step("folder", null, NEW, null), new ModPlan.Step("folder", null, OLD, null),
                new ModPlan.Step("upload", null, NEW + "/create-0.5.1.j.jar", "s1"),
                new ModPlan.Step("move", "/mods/create-0.5.1.f.jar", OLD + "/create-0.5.1.f.jar", null),
                new ModPlan.Step("move", NEW + "/create-0.5.1.j.jar", "/mods/create-0.5.1.j.jar", "s1")), s.steps(), "upload, old out, new in (D1050)");
        assertEquals(List.of(new ModPlan.Old("create-0.5.1.f.jar", 100, List.of("create"), false, "1")), s.changes().get(0).replaces(), "with its version from the list");
        assertEquals(77L, s.modListAt());
    }

    @Test
    void a_mod_the_server_lacks_is_offered_and_goes_on_only_when_added() {
        ModLists.ModList l = list(jar("create.jar", 100, "create"));
        List<Ptero.Entry> ls = List.of(file("create.jar", 100));
        List<ModStage.Staged> batch = List.of(staged("s2", "spark-1.10.jar", 40, "spark"));
        ModPlan.Server skipped = plan(l, ls, Map.of(), batch, Set.of());
        assertEquals(ModPlan.Status.NOTHING, skipped.status());
        assertEquals(List.of(new ModPlan.Offer("s2", "spark-1.10.jar", List.of("spark"))), skipped.offers());
        assertTrue(skipped.steps().isEmpty());
        assertEquals(ModPlan.Status.NOTHING, plan(l, ls, Map.of(), batch, Set.of("Frostwarf|s2")).status(), "an add for another server");
        ModPlan.Server added = plan(l, ls, Map.of(), batch, Set.of("Spawn|s2"));
        assertEquals(ModPlan.Status.CHANGES, added.status());
        assertTrue(added.changes().get(0).added());
        assertEquals("1 in.", added.message());
        assertEquals(List.of(new ModPlan.Step("folder", null, NEW, null), new ModPlan.Step("upload", null, NEW + "/spark-1.10.jar", "s2"),
                new ModPlan.Step("move", NEW + "/spark-1.10.jar", "/mods/spark-1.10.jar", "s2")), added.steps(), "no /mods-old folder when nothing goes out");
    }

    @Test
    void the_same_jar_already_there_is_left_and_a_bundle_s_lost_mods_are_named() {
        ModPlan.Server same = plan(list(jar("spark-1.10.jar", 40, "spark")), List.of(file("spark-1.10.jar", 40)), Map.of(),
                List.of(staged("s2", "spark-1.10.jar", 40, "spark")), Set.of());
        assertEquals(ModPlan.Status.NOTHING, same.status());
        assertEquals("spark-1.10.jar is already in /mods (the same name and size): left as it is.", same.notes().get(0));
        ModPlan.Server bundle = plan(list(jar("bundle.jar", 300, "alpha", "beta")), List.of(file("bundle.jar", 300)), Map.of(),
                List.of(staged("s3", "alpha-2.jar", 200, "alpha")), Set.of());
        assertEquals(ModPlan.Status.CHANGES, bundle.status());
        assertEquals("bundle.jar also holds beta, which no new jar has: it will be gone from Spawn.", bundle.notes().get(0));
        ModPlan.Server two = plan(list(jar("a-1.jar", 1, "alpha"), jar("b-1.jar", 1, "beta")), List.of(file("a-1.jar", 1), file("b-1.jar", 1)), Map.of(),
                List.of(staged("s4", "ab-2.jar", 2, "alpha", "beta")), Set.of());
        assertEquals(2, two.changes().get(0).replaces().size(), "a jar with several mod ids replaces every jar sharing one (D1053)");
        assertEquals("2 jars out to /mods-old/2026-12-17/, 1 in.", two.message());
    }

    @Test
    void two_jars_with_one_mod_id_left_or_a_name_taken_are_refused() {
        ModPlan.Server dup = plan(list(jar("create.jar", 1, "create"), jar("jei-1.jar", 1, "jei"), jar("jei-2.jar", 2, "jei")),
                List.of(file("create.jar", 1), file("jei-1.jar", 1), file("jei-2.jar", 2)), Map.of(), List.of(staged("s1", "create-2.jar", 3, "create")), Set.of());
        assertEquals(ModPlan.Status.REFUSED, dup.status());
        assertEquals("This would leave two jars with the mod id jei on Spawn: jei-1.jar and jei-2.jar.", dup.message());
        assertTrue(dup.steps().isEmpty(), "a refused server has no steps");
        ModPlan.Server untouched = plan(list(jar("jei-1.jar", 1, "jei"), jar("jei-2.jar", 2, "jei")), List.of(file("jei-1.jar", 1), file("jei-2.jar", 2)), Map.of(),
                List.of(staged("s1", "create-2.jar", 3, "create")), Set.of());
        assertEquals(ModPlan.Status.NOTHING, untouched.status(), "a server the plan does not change is not refused for what it already has");

        ModPlan.Server taken = plan(list(jar("create.jar", 1, "create")), List.of(file("create.jar", 1), file("spark.jar", 9)),
                Map.of("spark.jar", new ModPlanner.Known(List.of(), true, null)), List.of(staged("s2", "spark.jar", 4, "spark")), Set.of("Spawn|s2"));
        assertEquals(ModPlan.Status.REFUSED, taken.status());
        assertEquals("A file named spark.jar is already in /mods and this plan does not move it: rename one of them.", taken.message());
        ModPlan.Server folder = plan(list(), List.of(new Ptero.Entry("x.jar", false, 0, 0)), Map.of(), List.of(staged("s2", "x.jar", 4, "xmod")), Set.of("Spawn|x", "Spawn|s2"));
        assertEquals(ModPlan.Status.REFUSED, folder.status(), "a folder of that name too");
    }

    @Test
    void a_jar_newer_than_the_list_is_read_and_one_that_cannot_be_read_blocks_only_a_changing_server() {
        ModLists.ModList l = list(jar("create-0.5.1.f.jar", 100, "create"));
        List<Ptero.Entry> ls = List.of(file("create-0.5.1.f.jar", 100), file("create-copy.jar", 101), file("kotlin.jar", 5));
        Map<String, ModPlanner.Known> reads = Map.of("create-copy.jar", new ModPlanner.Known(List.of("create"), true, null),
                "kotlin.jar", new ModPlanner.Known(List.of(), true, null));
        ModPlan.Server s = plan(l, ls, reads, List.of(staged("s1", "create-0.5.1.j.jar", 120, "create")), Set.of());
        assertEquals(ModPlan.Status.CHANGES, s.status());
        assertEquals(List.of("create-0.5.1.f.jar", "create-copy.jar"), s.changes().get(0).replaces().stream().map(ModPlan.Old::file).toList(), "the copy is found and moved out too");
        assertTrue(s.changes().get(0).replaces().get(1).readNow());
        assertEquals("2 jars are newer than Spawn's mod list: read now.", s.notes().get(0));
        assertTrue(s.steps().stream().noneMatch(st -> String.valueOf(st.from()).contains("kotlin")), "a library is left alone");

        ModPlan.Server changedSize = plan(l, List.of(file("create-0.5.1.f.jar", 999)), Map.of("create-0.5.1.f.jar", new ModPlanner.Known(List.of("create"), true, null)),
                List.of(staged("s1", "create-0.5.1.j.jar", 120, "create")), Set.of());
        assertTrue(changedSize.changes().get(0).replaces().get(0).readNow(), "a jar whose size changed since the list is read, not trusted");

        Map<String, ModPlanner.Known> broken = Map.of("odd.jar", new ModPlanner.Known(List.of(), true, "odd.jar is not a jar (it does not open as a zip file)."));
        ModPlan.Server blocked = plan(l, List.of(file("create-0.5.1.f.jar", 100), file("odd.jar", 3)), broken, List.of(staged("s1", "create-0.5.1.j.jar", 120, "create")), Set.of());
        assertEquals(ModPlan.Status.REFUSED, blocked.status());
        assertTrue(blocked.message().startsWith("odd.jar in /mods cannot be read") && blocked.message().contains("cannot rule out a second copy"), blocked.message());
        ModPlan.Server calm = plan(l, List.of(file("create-0.5.1.f.jar", 100), file("odd.jar", 3)), broken, List.of(staged("s2", "spark.jar", 4, "spark")), Set.of());
        assertEquals(ModPlan.Status.NOTHING, calm.status());
        assertTrue(calm.notes().stream().anyMatch(x -> x.endsWith("if it is one of the batch's mods, this plan does not know it.")), calm.notes().toString());
    }

    @Test
    void an_old_jar_with_a_name_the_tab_cannot_move_and_a_step_outside_the_plan_are_refused() {
        ModPlan.Server hidden = plan(list(jar(".create.jar", 1, "create")), List.of(file(".create.jar", 1)), Map.of(), List.of(staged("s1", "create-2.jar", 2, "create")), Set.of());
        assertEquals(ModPlan.Status.REFUSED, hidden.status());
        assertTrue(hidden.message().startsWith(".create.jar cannot be moved by the MODS tab"), hidden.message());
        List<ModPlan.Change> changes = List.of(new ModPlan.Change("s1", "create-2.jar", List.of("create"), List.of(new ModPlan.Old("create.jar", 1, List.of("create"), false)), false));
        assertNull(ModPlanner.checkSteps(List.of(new ModPlan.Step("move", "/mods/create.jar", OLD + "/create.jar", null)), Set.of("create.jar"), changes, OLD, NEW));
        for (ModPlan.Step bad : List.of(new ModPlan.Step("move", "/mods/spark.jar", OLD + "/spark.jar", null),
                new ModPlan.Step("move", "/mods/create.jar", "/mods-old/elsewhere/create.jar", null),
                new ModPlan.Step("move", NEW + "/create-2.jar", "/mods/other.jar", "s1"),
                new ModPlan.Step("upload", null, "/mods-new/other/create-2.jar", "s1"),
                new ModPlan.Step("folder", null, "/mods-old/x", null),
                new ModPlan.Step("delete", null, "/mods/create.jar", null))) {
            assertTrue(ModPlanner.checkSteps(List.of(bad), Set.of("create.jar"), changes, OLD, NEW).startsWith("Refused: the step"), bad.toString());
        }
    }

    @Test
    void the_folders_are_the_day_then_dash_two_on_no_server_taken() {
        assertEquals("/mods-old/2026-12-17", ModPlanner.free("/mods-old/", "2026-12-17", List.of(Set.of(), Set.of("2026-12-16"))));
        assertEquals("/mods-old/2026-12-17-2", ModPlanner.free("/mods-old/", "2026-12-17", List.of(Set.of(), Set.of("2026-12-17"))));
        assertEquals("/mods-old/2026-12-17-3", ModPlanner.free("/mods-old/", "2026-12-17", List.of(Set.of("2026-12-17-2"), Set.of("2026-12-17"))));
    }

    // ------------------------------------------------------------------ the whole batch

    static final byte[] KEY = ModsCheckTest.KEY;
    static final String FROST = "bbbb0002-0000-4000-8000-000000000002", MOON = "cccc0003-0000-4000-8000-000000000003", STORM = "dddd0004-0000-4000-8000-000000000004",
            SANCT = "eeee0005-0000-4000-8000-000000000005";

    private record Net(FakePtero ptero, MemoryStore store, ModStage stage, ModPlanner planner, AtomicLong clock, ModStage.Staged create, ModStage.Staged spark) {
    }

    private static byte[] modJar(String... ids) throws Exception {
        return ModsJarTest.jar(ModsJarTest.toml(ids), "2");
    }

    private Net network() throws Exception {
        AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 17, 14, 32, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli());
        FakePtero p = new FakePtero(clock::get);
        String spawn = p.add(SPAWN.uuid(), "BSP-Spawn", "Node .26").server.identifier();
        String frost = p.add(FROST, "BSP-Frostwarf", "Node .27").server.identifier();
        String moon = p.add(MOON, "BSP-Moongrove", "Node .28").server.identifier();
        p.server(moon).state = Ptero.State.OFFLINE;
        p.add(STORM, "BSP-Stormfall", "Node .28");
        p.add(SANCT, "BSP-Sanctuary", "Node .26", false, List.of("file.read"));
        byte[] old = "old create".getBytes(StandardCharsets.UTF_8);
        for (String id : List.of(spawn, moon)) {
            p.put(id, "/mods/create-0.5.1.f.jar", old);
        }
        p.put(spawn, "/mods/config-notes.txt", new byte[3]);
        p.put(spawn, "/mods-old/2026-12-17/earlier.jar", new byte[1]); // an update earlier today on Spawn
        MemoryStore store = new MemoryStore();
        String createList = "create-0.5.1.f.jar|create|0.5.1.f";
        store.putWebMods(row("Spawn", clock.get() - 3_600_000L, SPAWN.uuid(), createList, old.length));
        store.putWebMods(row("Frostwarf", clock.get() - 7_200_000L, FROST, null, 0));
        store.putWebMods(row("Moongrove", clock.get() - 2 * 86_400_000L, MOON, createList, old.length));
        store.putWebMods(row("Sanctuary", clock.get(), SANCT, null, 0));
        store.putWebMods(row("SafeRoom", clock.get(), "ffff0006-0000-4000-8000-000000000006", null, 0));
        ModStage stage = new ModStage(tmp.resolve("staging"), clock::get);
        byte[] c = modJar("create"), s = modJar("spark");
        ModStage.Staged cs = stage.upload("Mrgregles", "create-1.20.1-0.5.1.j.jar", c.length, new ByteArrayInputStream(c));
        ModStage.Staged ss = stage.upload("Mrgregles", "spark-1.10.53.jar", s.length, new ByteArrayInputStream(s));
        ModPlanner planner = new ModPlanner(p, store, KEY, stage, clock::get, ZoneOffset.UTC, tmp.resolve("reads"));
        return new Net(p, store, stage, planner, clock, cs, ss);
    }

    private static PanelStore.WebModsRow row(String server, long at, String ptero, String jar, long size) {
        String json = jar == null ? ModsCheckTest.list(server, at, ptero) : ModsCheckTest.list(server, at, ptero, jar);
        if (jar != null) {
            json = json.replace("\"size\":100", "\"size\":" + size);
        }
        return new PanelStore.WebModsRow(server, at, Signed.seal(KEY, json));
    }

    private static ModPlan.Server server(ModPlan p, String bsp) {
        return p.servers().stream().filter(s -> s.bsp().equals(bsp)).findFirst().orElseThrow(() -> new AssertionError(bsp + " in " + p.json()));
    }

    @Test
    void one_plan_for_the_batch_across_the_network() throws Exception {
        Net n = network();
        ModPlan p = n.planner().plan(Set.of());
        assertTrue(p.ok(), p.json().toString());
        assertEquals("/mods-old/2026-12-17-2", p.oldDir(), "Spawn already has today's folder: the second that day (D1051)");
        assertEquals("/mods-new/2026-12-17-" + ModPlanner.batchTag(n.stage().list()), p.newDir(), "named by the day and the batch's jars");
        assertEquals("2 servers · 2 jars out to /mods-old/2026-12-17-2/ · 2 in. Nothing else in /mods is touched. 2 BSP servers are left out and will not change: see their tiles.",
                p.message(), "left-out servers are said, not silently skipped (audit)");
        ModPlan.Server spawn = server(p, "Spawn");
        assertEquals(ModPlan.Status.CHANGES, spawn.status());
        assertEquals(List.of(new ModPlan.Offer(n.spark().id(), "spark-1.10.53.jar", List.of("spark"))), spawn.offers());
        assertTrue(spawn.steps().stream().noneMatch(s -> String.valueOf(s.from()).contains("config-notes") || s.to().contains("config-notes")));
        ModPlan.Server moon = server(p, "Moongrove");
        assertEquals("offline", moon.state());
        assertEquals(n.clock().get() - 2 * 86_400_000L, moon.modListAt(), "an offline server's list and its age");
        assertEquals(ModPlan.Status.CHANGES, moon.status(), "files change on a server that is off (D1061)");
        assertEquals(ModPlan.Status.NOTHING, server(p, "Frostwarf").status());
        assertEquals(ModPlan.Status.LEFT_OUT, server(p, "Sanctuary").status());
        assertTrue(server(p, "Sanctuary").message().startsWith("bsp-deployer cannot change files here: bsp-deployer lacks"));
        assertEquals("bsp-deployer cannot see its Pterodactyl server: add it as a subuser there.", server(p, "SafeRoom").message());
        ModPlan.Server storm = p.servers().get(p.servers().size() - 1);
        assertEquals("BSP-Stormfall", storm.name());
        assertEquals(ModPlan.Status.LEFT_OUT, storm.status());
        assertTrue(storm.message().startsWith("No mod list names it"));
        assertTrue(n.ptero().calls().stream().noneMatch(c -> c.startsWith("rename") || c.startsWith("upload") || c.startsWith("createFolder") || c.startsWith("power")),
                "planning changes nothing: " + n.ptero().calls());

        n.clock().addAndGet(5_000);
        ModPlan again = n.planner().plan(Set.of());
        assertEquals(p.id(), again.id(), "the same plan a few seconds later has the same fingerprint");
        ModPlan added = n.planner().plan(Set.of("Frostwarf|" + n.spark().id()));
        assertNotEquals(p.id(), added.id(), "an add changes it");
        assertEquals(ModPlan.Status.CHANGES, server(added, "Frostwarf").status());
        assertEquals("1 in.", server(added, "Frostwarf").message());
    }

    @Test
    void a_jar_the_list_does_not_know_is_downloaded_once_and_read() throws Exception {
        Net n = network();
        String spawn = "aaaa0001";
        n.ptero().put(spawn, "/mods/create-hand-copied.jar", modJar("create"));
        n.ptero().put(spawn, "/mods/kotlinforforge.jar", ModsJarTest.jar(null, "4"));
        ModPlan p = n.planner().plan(Set.of());
        ModPlan.Server s = server(p, "Spawn");
        assertEquals(List.of("create-0.5.1.f.jar", "create-hand-copied.jar"), s.changes().get(0).replaces().stream().map(ModPlan.Old::file).toList(), "D1045");
        assertEquals(2, n.ptero().calls().stream().filter(c -> c.startsWith("download")).count());
        n.planner().plan(Set.of());
        assertEquals(2, n.ptero().calls().stream().filter(c -> c.startsWith("download")).count(), "read once, then remembered");
        try (var left = java.nio.file.Files.list(tmp.resolve("reads"))) {
            assertEquals(0, left.count(), "the downloaded copies are deleted");
        }
        n.ptero().put(spawn, "/mods/broken.jar", "not a zip".getBytes(StandardCharsets.UTF_8));
        ModPlan refused = n.planner().plan(Set.of());
        assertFalse(refused.ok());
        assertEquals("Refused on 1 server: nothing can be applied until that is fixed.", refused.message());
        assertEquals(ModPlan.Status.REFUSED, server(refused, "Spawn").status());
    }

    @Test
    void a_server_that_cannot_be_listed_is_left_out_and_pterodactyl_down_stops_the_plan() throws Exception {
        Net n = network();
        n.ptero().unreachable("Node .28", true);
        n.ptero().failNext("list", "cccc0003", 500, "Wings is restarting");
        ModPlan p = n.planner().plan(Set.of());
        assertEquals(ModPlan.Status.LEFT_OUT, server(p, "Moongrove").status());
        assertEquals("Its /mods could not be listed: Wings is restarting", server(p, "Moongrove").message());
        assertTrue(p.ok(), "the rest goes ahead without it");
        n.ptero().down(new Ptero.Failed(0, "Pterodactyl could not be reached at 192.168.1.20."));
        ModPlan down = n.planner().plan(Set.of());
        assertFalse(down.ok());
        assertEquals("Pterodactyl could not be asked: Pterodactyl could not be reached at 192.168.1.20.", down.message());
        n.stage().clear();
        assertEquals("The batch is empty: upload the jars first.", n.planner().plan(Set.of()).message());
    }

    @Test
    void mods_players_have_too_are_flagged_against_trust_my_setup() throws Exception {
        Net n = network();
        n.store().putTrustedSetup("{\"takenAtMs\":1,\"takenBy\":\"Mrgregles\",\"mods\":[{\"id\":\"create\",\"name\":\"Create\",\"version\":\"0.5.1.f\",\"sha1\":\"0123\"},"
                + "{\"id\":\"spark\",\"name\":\"spark\",\"version\":\"1.10.53\",\"sha1\":\"" + n.spark().sha1().toUpperCase() + "\"}],\"packs\":[],\"shader\":\"\",\"revision\":2}");
        List<ModPlan.ClientSide> c = n.planner().plan(Set.of()).clientSide();
        assertEquals(List.of(new ModPlan.ClientSide(n.create().id(), "create-1.20.1-0.5.1.j.jar", "create", "0.5.1.f", "0123", false),
                new ModPlan.ClientSide(n.spark().id(), "spark-1.10.53.jar", "spark", "1.10.53", n.spark().sha1().toUpperCase(), true)), c);
        n.store().putTrustedSetup(null);
        assertTrue(n.planner().plan(Set.of()).clientSide().isEmpty(), "no setup taken: nothing flagged");
    }
}
