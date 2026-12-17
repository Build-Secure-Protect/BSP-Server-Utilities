package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.mods.FakePtero;
import com.mrgregles.bsp_staff_panel.mods.ModsCheck;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.function.LongSupplier;

/**
 * The MODS tab in {@code --demo} (SU-248): a made-up Pterodactyl with the network's seven servers on four machines (D431),
 * each with a few jars in {@code /mods}, and the signed mod lists their Server Utilities would have written at start.
 * Stormfall has no mod list (an older Server Utilities), and Sanctuary's list is two days old (it is off). The names
 * are the demo feed's, so the tiles show its player counts. Nothing
 * reaches a real Pterodactyl.
 */
final class DemoMods {
    private DemoMods() {
    }

    private record S(String name, String uuid, String node, boolean list, long ageMs, String... jars) {
    }

    private static final String[] COMMON = {"create-1.20.1-0.5.1.f.jar|create|0.5.1.f", "flywheel-forge-1.20.1-0.6.10-7.jar|flywheel|0.6.10-7",
            "bsp-server-utilities-0.34.0.jar|bsp_server_utilities|0.34.0", "bsp-core-1.31.0.jar|bsp_core|1.31.0"};

    static ModsCheck check(MemoryStore store, LongSupplier clock) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        FakePtero p = new FakePtero(clock);
        long now = clock.getAsLong();
        S[] servers = {
                new S("SafeRoom", "5a1e0025-0000-4000-8000-000000000025", "Node .25", true, 3_600_000L, "spark-1.10.53-forge.jar|spark|1.10.53"),
                new S("BSP-Spawn", "5a1e0126-0000-4000-8000-000000000126", "Node .26", true, 7_200_000L, "sophisticatedbackpacks-1.20.1-3.20.2.jar|sophisticatedbackpacks|3.20.2"),
                new S("Sanctuary", "5a1e0226-0000-4000-8000-000000000226", "Node .26", true, 2 * 86_400_000L),
                new S("Frostwarf", "5a1e0127-0000-4000-8000-000000000127", "Node .27", true, 9_000_000L),
                new S("Boulderbrook", "5a1e0227-0000-4000-8000-000000000227", "Node .27", true, 1_800_000L),
                new S("Moongrove", "5a1e0128-0000-4000-8000-000000000128", "Node .28", true, 5_400_000L),
                new S("Stormfall", "5a1e0228-0000-4000-8000-000000000228", "Node .28", false, 0)};
        for (S s : servers) {
            FakePtero.FakeServer f = p.add(s.uuid, (s.name.startsWith("BSP-") ? s.name : "BSP-" + s.name), s.node);
            if (s.name.equals("Sanctuary")) {
                f.state = com.mrgregles.bsp_staff_panel.mods.Ptero.State.OFFLINE;
            }
            JsonArray jars = new JsonArray();
            for (String[] parts : jars(s)) {
                byte[] bytes = ("demo jar " + parts[0]).getBytes(StandardCharsets.UTF_8);
                p.put(f.server.identifier(), "/mods/" + parts[0], bytes);
                JsonObject j = new JsonObject();
                j.addProperty("file", parts[0]);
                j.addProperty("size", bytes.length);
                j.addProperty("modified", now - s.ageMs - 86_400_000L);
                JsonArray mods = new JsonArray();
                JsonObject m = new JsonObject();
                m.addProperty("id", parts[1]);
                m.addProperty("version", parts[2]);
                mods.add(m);
                j.add("mods", mods);
                jars.add(j);
            }
            if (s.list) {
                JsonObject o = new JsonObject();
                o.addProperty("v", 1);
                o.addProperty("server", s.name);
                o.addProperty("at", now - s.ageMs);
                o.addProperty("ptero", s.uuid);
                o.add("jars", jars);
                store.putWebMods(new PanelStore.WebModsRow(s.name, now - s.ageMs, Signed.seal(key, o.toString())));
            }
        }
        store.putTrustedSetup("{\"takenAtMs\":" + (now - 86_400_000L) + ",\"takenBy\":\"Mrgregles\",\"mods\":[{\"id\":\"create\",\"name\":\"Create\",\"version\":\"0.5.1.f\","
                + "\"sha1\":\"0000000000000000000000000000000000000000\"},{\"id\":\"bsp_core\",\"name\":\"BSP-Core\",\"version\":\"1.31.0\",\"sha1\":\"\"}],\"packs\":[],\"shader\":\"\",\"revision\":3}");
        return new ModsCheck(p, null, store, key, clock);
    }

    private static java.util.List<String[]> jars(S s) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (String c : COMMON) {
            out.add(c.split("\\|"));
        }
        for (String c : s.jars) {
            out.add(c.split("\\|"));
        }
        return out;
    }
}
