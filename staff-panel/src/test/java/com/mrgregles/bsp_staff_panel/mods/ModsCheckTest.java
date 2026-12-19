package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.store.PanelStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CHECK and the mod lists (SU-248): servers matched to BSP servers by the signed Pterodactyl UUID, forged rows left out,
 * the key's permissions judged (missing, too many, an owner's or administrator's key), Wings per node, BSP servers the key
 * cannot see, Pterodactyl down or refusing the key, the variables missing; one answer kept 10 seconds. And the fake
 * acting as Wings does, so the later tasks' tests mean something.
 */
class ModsCheckTest {
    static final byte[] KEY = new byte[32];

    static {
        for (int i = 0; i < KEY.length; i++) {
            KEY[i] = (byte) (i + 41);
        }
    }

    static final String SPAWN = "aaaa0001-0000-4000-8000-000000000001", FROST = "bbbb0002-0000-4000-8000-000000000002", MOON = "cccc0003-0000-4000-8000-000000000003";
    @TempDir
    Path tmp;

    static String list(String server, long at, String ptero, String... jars) {
        JsonObject o = new JsonObject();
        o.addProperty("v", 1);
        o.addProperty("server", server);
        o.addProperty("at", at);
        o.addProperty("ptero", ptero);
        JsonArray js = new JsonArray();
        for (String j : jars) {
            String[] p = j.split("\\|");
            JsonObject x = new JsonObject();
            x.addProperty("file", p[0]);
            x.addProperty("size", 100);
            x.addProperty("modified", at - 1000);
            JsonArray mods = new JsonArray();
            JsonObject m = new JsonObject();
            m.addProperty("id", p[1]);
            m.addProperty("version", p[2]);
            mods.add(m);
            x.add("mods", mods);
            js.add(x);
        }
        o.add("jars", js);
        return o.toString();
    }

    private record Setup(FakePtero ptero, MemoryStore store, AtomicLong clock, ModsCheck check) {
    }

    private Setup network() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        FakePtero p = new FakePtero(clock::get);
        p.add(SPAWN, "BSP-Spawn", "Node .26");
        p.add(FROST, "BSP-Frostwarf", "Node .27");
        p.add(MOON, "BSP-Moongrove", "Node .28").state = Ptero.State.OFFLINE;
        MemoryStore store = new MemoryStore();
        store.putWebMods(new PanelStore.WebModsRow("Spawn", 999_000_000L, Signed.seal(KEY, list("Spawn", 999_000_000L, SPAWN, "create-1.20.1-0.5.1.f.jar|create|0.5.1.f"))));
        store.putWebMods(new PanelStore.WebModsRow("Frostwarf", 998_000_000L, Signed.seal(KEY, list("Frostwarf", 998_000_000L, FROST.toUpperCase()))));
        store.putWebMods(new PanelStore.WebModsRow("Moongrove", 800_000_000L, Signed.seal(KEY, list("Moongrove", 800_000_000L, MOON))));
        return new Setup(p, store, clock, new ModsCheck(p, null, store, KEY, clock::get));
    }

    private static JsonObject row(JsonObject check, String bsp) {
        for (var e : check.getAsJsonArray("servers")) {
            if (e.getAsJsonObject().get("bsp").getAsString().equals(bsp)) {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError("no row for " + bsp + " in " + check);
    }

    @Test
    void the_servers_are_matched_by_pterodactyl_s_uuid_and_the_key_is_ready() {
        Setup s = network();
        JsonObject c = s.check().run(false);
        assertTrue(c.get("ok").getAsBoolean() && c.get("ready").getAsBoolean(), c.toString());
        assertEquals("The key works: bsp-deployer sees 3 servers, 3 matched to a BSP server's mod list; Wings 3 of 3.", c.get("message").getAsString());
        JsonObject spawn = row(c, "Spawn");
        assertEquals("aaaa0001", spawn.get("identifier").getAsString());
        assertEquals("BSP-Spawn", spawn.get("name").getAsString());
        assertEquals("running", spawn.get("state").getAsString());
        assertEquals(1, spawn.get("jars").getAsInt());
        assertEquals(999_000_000L, spawn.get("modListAt").getAsLong());
        assertEquals("offline", row(c, "Moongrove").get("state").getAsString());
        assertTrue(row(c, "Frostwarf").get("ready").getAsBoolean(), "a UUID in capitals matches");
        JsonObject may = c.getAsJsonObject("may");
        assertTrue(may.get("files").getAsBoolean() && may.get("power").getAsBoolean() && may.get("restart").getAsBoolean() && may.get("console").getAsBoolean());
        assertFalse(may.get("delete").getAsBoolean(), "bsp-deployer cannot delete, as it should be");
        assertEquals(3, c.getAsJsonArray("nodes").size());
        assertEquals(0, c.getAsJsonArray("unseen").size());

        int calls = s.ptero().calls().size();
        s.clock().addAndGet(9_999);
        assertEquals(c, s.check().run(false), "one answer for 10 seconds");
        assertEquals(calls, s.ptero().calls().size(), "Pterodactyl was not asked again");
        s.check().run(true);
        assertTrue(s.ptero().calls().size() > calls, "fresh asks again");
    }

    @Test
    void permissions_too_few_too_many_or_an_owner_s_key_are_problems() {
        Setup s = network();
        FakePtero p = s.ptero();
        p.add("dddd0004-0000-4000-8000-000000000004", "BSP-Sanctuary", "Node .26", false, List.of("file.read", "control.start", "control.stop", "websocket.connect"));
        p.add("eeee0005-0000-4000-8000-000000000005", "BSP-Boulderbrook", "Node .27", false,
                List.of("file.read", "file.read-content", "file.create", "file.update", "file.delete", "control.start", "control.stop", "control.console", "backup.create"));
        p.add("ffff0006-0000-4000-8000-000000000006", "BSP-SafeRoom", "Node .25", true, FakePtero.DEPLOYER);
        for (String[] x : new String[][]{{"Sanctuary", "dddd0004-0000-4000-8000-000000000004"}, {"Boulderbrook", "eeee0005-0000-4000-8000-000000000005"},
                {"SafeRoom", "ffff0006-0000-4000-8000-000000000006"}}) {
            s.store().putWebMods(new PanelStore.WebModsRow(x[0], 1L, Signed.seal(KEY, list(x[0], 1L, x[1]))));
        }
        JsonObject c = s.check().run(false);
        assertFalse(c.get("ready").getAsBoolean());
        assertEquals("bsp-deployer lacks file.read-content, file.create, file.update, control.console here: tick them on this server's Users page.",
                row(c, "Sanctuary").getAsJsonArray("problems").get(0).getAsString());
        JsonObject boulder = row(c, "Boulderbrook");
        assertTrue(boulder.getAsJsonArray("problems").get(0).getAsString().startsWith("bsp-deployer has file.delete here, more than the MODS tab allows"), boulder.toString());
        assertEquals("bsp-deployer also has backup.create here, which the MODS tab does not use.", boulder.getAsJsonArray("warnings").get(0).getAsString());
        assertTrue(row(c, "SafeRoom").getAsJsonArray("problems").get(0).getAsString().startsWith("The key is this server's owner's"));
        assertTrue(c.getAsJsonObject("may").get("delete").getAsBoolean());
        assertFalse(c.getAsJsonObject("may").get("console").getAsBoolean(), "not on every server");
        assertTrue(row(c, "Spawn").get("ready").getAsBoolean(), "the others are still ready on their own");
    }

    @Test
    void a_node_that_does_not_answer_a_server_with_no_list_and_a_list_the_key_cannot_see() {
        Setup s = network();
        s.ptero().unreachable("Node .27", true);
        s.ptero().add("abab0007-0000-4000-8000-000000000007", "BSP-Stormfall", "Node .28");
        s.store().putWebMods(new PanelStore.WebModsRow("SafeRoom", 5L, Signed.seal(KEY, list("SafeRoom", 5L, "12341234-0000-4000-8000-000000000009"))));
        s.store().putWebMods(new PanelStore.WebModsRow("Testbed", 6L, Signed.seal(KEY, list("Testbed", 6L, ""))));
        JsonObject c = s.check().run(false);
        assertFalse(c.get("ready").getAsBoolean(), "a Wings that does not answer");
        JsonObject frostNode = c.getAsJsonArray("nodes").asList().stream().map(e -> e.getAsJsonObject()).filter(n -> n.get("node").getAsString().equals("Node .27")).findFirst().orElseThrow();
        assertFalse(frostNode.get("reached").getAsBoolean());
        assertTrue(c.get("message").getAsString().endsWith("Wings 2 of 3."), c.get("message").getAsString());
        JsonObject storm = c.getAsJsonArray("servers").asList().stream().map(e -> e.getAsJsonObject()).filter(n -> n.get("name").getAsString().equals("BSP-Stormfall")).findFirst().orElseThrow();
        assertEquals("", storm.get("bsp").getAsString());
        assertTrue(storm.getAsJsonArray("warnings").get(0).getAsString().startsWith("No mod list names this server"));
        assertTrue(storm.get("ready").getAsBoolean(), "a server with no list is no problem in itself");
        JsonArray unseen = c.getAsJsonArray("unseen");
        assertEquals(2, unseen.size());
        assertEquals("bsp-deployer cannot see SafeRoom's Pterodactyl server: add it as a subuser there.", unseen.get(0).getAsJsonObject().get("message").getAsString());
        assertTrue(unseen.get(1).getAsJsonObject().get("message").getAsString().startsWith("Testbed is not run by Pterodactyl"));
    }

    @Test
    void forged_or_mismatched_mod_lists_are_left_out() throws Exception {
        MemoryStore store = new MemoryStore();
        byte[] other = new byte[32];
        store.putWebMods(new PanelStore.WebModsRow("Spawn", 1L, Signed.seal(other, list("Spawn", 1L, SPAWN))));
        store.putWebMods(new PanelStore.WebModsRow("Frostwarf", 1L, list("Frostwarf", 1L, FROST)));
        store.putWebMods(new PanelStore.WebModsRow("Moongrove", 1L, Signed.seal(KEY, list("Spawn", 1L, MOON))));
        store.putWebMods(new PanelStore.WebModsRow("Odd", 1L, Signed.seal(KEY, "{\"v\":2}")));
        store.putWebMods(new PanelStore.WebModsRow("Good", 7L, Signed.seal(KEY, list("Good", 7L, SPAWN, "spark-1.jar|spark|1.10.53"))));
        ModLists.Read r = ModLists.read(store, KEY);
        assertEquals(List.of("Frostwarf", "Moongrove", "Odd", "Spawn"), r.dropped(), "another key, unsigned, another server's signed text, an unknown version");
        assertEquals(1, r.lists().size());
        ModLists.ModList good = r.lists().get(0);
        assertEquals(new ModLists.Jar("spark-1.jar", 100, 7 - 1000, List.of(new JarReader.Mod("spark", "1.10.53"))), good.jars().get(0));
        assertEquals(good, r.byPtero(SPAWN.toUpperCase()));
        assertEquals(null, r.byPtero(""));
    }

    @Test
    void pterodactyl_down_a_refused_key_or_no_variables_are_said_plainly() {
        Setup s = network();
        s.ptero().down(new Ptero.Failed(0, "Pterodactyl could not be reached at 192.168.1.20."));
        JsonObject down = s.check().run(true);
        assertFalse(down.get("ok").getAsBoolean());
        assertEquals("Pterodactyl could not be asked: Pterodactyl could not be reached at 192.168.1.20.", down.get("message").getAsString());
        s.ptero().down(new Ptero.Failed(401, "Pterodactyl answered 401"));
        assertTrue(s.check().run(true).get("message").getAsString().startsWith("Pterodactyl refused bsp-deployer's key (401)"));
        JsonObject none = new ModsCheck(null, "PTERO_URL is empty", s.store(), KEY, s.clock()::get).run(true);
        assertEquals("The MODS tab cannot reach Pterodactyl: PTERO_URL is empty. Set them on BSP-Staff-Panel's Startup page, then restart the panel.", none.get("message").getAsString());
        FakePtero empty = new FakePtero(s.clock()::get);
        JsonObject nothing = new ModsCheck(empty, null, s.store(), KEY, s.clock()::get).run(true);
        assertFalse(nothing.get("ready").getAsBoolean());
        assertTrue(nothing.get("message").getAsString().contains("sees no servers"));
    }

    @Test
    void the_fake_acts_as_wings_does() throws Exception {
        AtomicLong clock = new AtomicLong(5);
        FakePtero p = new FakePtero(clock::get);
        String id = p.add(SPAWN, "BSP-Spawn", "Node .26").server.identifier();
        p.put(id, "/mods/a.jar", new byte[]{1});
        p.put(id, "/mods-old/2026-12-17/a.jar", new byte[]{2});
        assertEquals(400, assertThrows(Ptero.Failed.class, () -> p.rename(id, "/mods/a.jar", "/mods-old/2026-12-17/a.jar")).status(), "a move onto a file is refused");
        p.rename(id, "/mods/b.jar", "/mods-old/x/b.jar"); // as Wings: a missing source answers 204 and does nothing (audit)
        assertFalse(p.server(id).files.containsKey("/mods-old/x/b.jar"), "nothing was moved");
        p.rename(id, "/mods/a.jar", "/mods-old/2026-12-17-2/a.jar");
        assertTrue(p.list(id, "/mods-old").stream().anyMatch(e -> e.name().equals("2026-12-17-2") && !e.file()), "the move made its folder");
        assertTrue(p.list(id, "/mods").isEmpty());
        Path jar = tmp.resolve("n.jar");
        Files.write(jar, new byte[]{9, 9});
        p.upload(id, "/mods-new/b1", "n.jar", jar);
        assertEquals(List.of(new Ptero.Entry("n.jar", true, 2, 5)), p.list(id, "/mods-new/b1"));
        assertThrows(Ptero.Failed.class, () -> p.upload(id, "/mods", "n.jar", jar), "uploads only into /mods-new");
        assertEquals(2, p.download(id, "/mods-new/b1/n.jar", tmp.resolve("back.jar"), 10));

        p.server(id).stuck = true;
        p.power(id, "stop");
        assertEquals(Ptero.State.STOPPING, p.state(id), "a stop that hangs");
        assertEquals(502, assertThrows(Ptero.Failed.class, () -> p.command(id, "say hi")).status(), "the console needs a running server");
        p.power(id, "kill");
        assertEquals(Ptero.State.OFFLINE, p.state(id));
        p.power(id, "start");
        assertEquals(Ptero.State.STARTING, p.state(id));
        p.started(id);
        p.command(id, "say hi");
        p.failNext("rename", id, 500, "Wings is restarting");
        assertEquals("Wings is restarting", assertThrows(Ptero.Failed.class, () -> p.rename(id, "/mods-new/b1/n.jar", "/mods/n.jar")).getMessage());
        p.rename(id, "/mods-new/b1/n.jar", "/mods/n.jar");
        assertTrue(p.calls().contains("rename " + id + " /mods-new/b1/n.jar -> /mods/n.jar"));

        String limited = p.add("99990000-0000-4000-8000-000000000000", "x", "Node .26", false, List.of("file.read")).server.identifier();
        assertEquals(403, assertThrows(Ptero.Failed.class, () -> p.createFolder(limited, "/mods-old/x")).status());
    }
}
