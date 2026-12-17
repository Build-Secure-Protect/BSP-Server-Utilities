package com.mrgregles.bsp_server_utilities.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.InventorySync;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.web.WebActions;
import com.mrgregles.bsp_server_utilities.web.WebAgent;
import com.mrgregles.bsp_server_utilities.web.WebSnapshot;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The map's grave pins, the game server's side (SU-242; D1031 to D1034, BSP-InventorySync's SU-IS4): the action
 * {@code graves_all} answers every rank with the graves standing in the world, newest first, cut to the pin's fields, from
 * the newest {@link WebActions#MAP_GRAVES}; refused plainly without BSP-InventorySync 0.10.0; the snapshot says which
 * servers can answer; and its {@code NetworkGrave} records become JSON.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class WebGravePinsGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final byte[] KEY = new byte[32];

    static {
        for (int i = 0; i < 32; i++) {
            KEY[i] = (byte) (i + 7);
        }
    }

    /** Who asks in these tests: a name of their own, so the Action Log can be searched for them alone. */
    private static final String BY = "Pin_Ana";

    private static String action(String rank, String id, long at, String action) {
        return WebActions.sign(KEY, "{\"v\":1,\"id\":\"" + id + "\",\"at\":" + at + ",\"by\":\"" + BY + "\",\"rank\":\"" + rank + "\",\"server\":\"" + Storage.currentServerId()
                + "\",\"action\":\"" + action + "\"}");
    }

    private static String marker() {
        return Integer.toHexString(new java.util.Random().nextInt());
    }

    /** A grave as BSP-InventorySync's {@code NetworkGrave} turns into JSON (every field of its GraveInfo, owner and name). */
    private static JsonObject grave(String shortId, boolean placed, boolean archived, long diedAt) {
        JsonObject g = new JsonObject();
        g.addProperty("id", UUID.randomUUID().toString());
        g.addProperty("shortId", shortId);
        g.addProperty("serverId", "BSP-Moongrove");
        g.addProperty("dimension", "minecraft:overworld");
        g.addProperty("x", -2244);
        g.addProperty("y", 64);
        g.addProperty("z", 936);
        g.addProperty("placed", placed);
        g.addProperty("archived", archived);
        g.addProperty("diedAt", diedAt);
        g.addProperty("touchedAt", diedAt + 5);
        g.addProperty("stacks", 14);
        g.addProperty("xp", 23);
        g.addProperty("recoverable", true);
        g.addProperty("returnable", archived);
        g.addProperty("owner", "00000000-0000-0000-0000-00000000000a");
        g.addProperty("ownerName", "Vexa");
        return g;
    }

    /** A BSP-InventorySync with API 2 only: graves per player, no list of every grave. */
    private static InventorySync.Graves api2() {
        return new InventorySync.Graves() {
            @Override
            public CompletableFuture<JsonArray> graves(UUID player) {
                return CompletableFuture.completedFuture(new JsonArray());
            }

            @Override
            public CompletableFuture<JsonObject> returnGrave(UUID player, String id, String by) {
                return CompletableFuture.failedFuture(new IllegalStateException("not here"));
            }
        };
    }

    /** A BSP-InventorySync 0.10.0 answering {@code allGraves} with {@code answer}, remembering the limits asked. */
    private static InventorySync.Graves api3(CompletableFuture<JsonArray> answer, List<Integer> asked) {
        return new InventorySync.Graves() {
            @Override
            public CompletableFuture<JsonArray> graves(UUID player) {
                return CompletableFuture.completedFuture(new JsonArray());
            }

            @Override
            public CompletableFuture<JsonObject> returnGrave(UUID player, String id, String by) {
                return CompletableFuture.failedFuture(new IllegalStateException("not here"));
            }

            @Override
            public boolean listsAll() {
                return true;
            }

            @Override
            public CompletableFuture<JsonArray> allGraves(int limit) {
                asked.add(limit);
                return answer;
            }
        };
    }

    private static void start(long now) {
        WebActions.useForTests(KEY, () -> now, null);
        WebAgent.useForTests(true, null, null);
    }

    private static void end() {
        InventorySync.useForTests(null);
        WebActions.useReal();
        WebAgent.useReal();
    }

    @GameTest(template = EMPTY)
    public void without_inventory_sync_0_10_the_map_s_graves_are_refused_plainly(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        long now = System.currentTimeMillis();
        start(now);
        try {
            InventorySync.useForTests(null); // the test server has no BSP-InventorySync
            WebActions.Answer none = WebActions.handle(server, action("MODERATOR", "gp0-" + marker(), now, "graves_all"));
            h.assertTrue(none != null && !none.ok() && none.later() == null && none.message().contains("BSP-InventorySync 0.10.0"), "not installed: said plainly: " + none);
            JsonObject snap = WebSnapshot.build(server, Storage.currentServerId(), List.of(), now);
            h.assertTrue(!snap.get("allGraves").getAsBoolean(), "the snapshot says this server cannot answer: " + snap.get("allGraves"));

            InventorySync.useForTests(api2());
            WebActions.Answer old = WebActions.handle(server, action("MODERATOR", "gp1-" + marker(), now, "graves_all"));
            h.assertTrue(old != null && !old.ok() && old.later() == null && old.message().contains("0.10.0"), "an older BSP-InventorySync (API 2): refused, never asked: " + old);
            snap = WebSnapshot.build(server, Storage.currentServerId(), List.of(), now);
            h.assertTrue(snap.get("graves").getAsBoolean() && !snap.get("allGraves").getAsBoolean(), "a player's graves yes, the map's no: " + snap.get("graves") + " " + snap.get("allGraves"));

            InventorySync.useForTests(api3(CompletableFuture.completedFuture(new JsonArray()), new ArrayList<>()));
            snap = WebSnapshot.build(server, Storage.currentServerId(), List.of(), now);
            h.assertTrue(snap.get("allGraves").getAsBoolean(), "with 0.10.0 the snapshot says so");
        } finally {
            end();
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void every_rank_gets_the_standing_graves_newest_first_cut_to_the_pin(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        long now = System.currentTimeMillis();
        List<Integer> asked = new ArrayList<>();
        JsonArray all = new JsonArray();
        all.add(grave("aaaa0001", true, false, now - 1_000)); // standing, newest
        all.add(grave("aaaa0002", true, true, now - 2_000)); // put away (D1031): left out
        all.add(grave("aaaa0003", false, false, now - 3_000)); // never placed (D1031): left out
        all.add(new com.google.gson.JsonPrimitive("odd")); // not a grave: skipped, never the whole list lost
        JsonObject noFlags = grave("aaaa0004", true, false, now - 4_000);
        noFlags.remove("placed"); // a grave that does not say it stands: left out
        all.add(noFlags);
        all.add(grave("aaaa0005", true, false, now - 5_000)); // standing, older
        start(now);
        try {
            InventorySync.useForTests(api3(CompletableFuture.completedFuture(all), asked));
            for (String rank : List.of("MODERATOR", "ADMIN", "OWNER")) { // every rank (D1034)
                WebActions.Answer a = WebActions.handle(server, action(rank, "gp2-" + rank + "-" + marker(), now, "graves_all"));
                h.assertTrue(a != null && a.ok() && a.later() != null, rank + ": asked of BSP-InventorySync: " + a);
                WebActions.Answer done = a.later().get();
                JsonArray pins = done.data().getAsJsonArray();
                h.assertTrue(done.ok() && pins.size() == 2 && done.message().equals("2 graves"), rank + ": the two standing graves: " + done);
                JsonObject first = pins.get(0).getAsJsonObject();
                h.assertTrue(first.get("shortId").getAsString().equals("aaaa0001") && pins.get(1).getAsJsonObject().get("shortId").getAsString().equals("aaaa0005"),
                        "newest death first, as BSP-InventorySync gives them: " + pins);
                h.assertTrue(first.get("owner").getAsString().endsWith("0a") && first.get("ownerName").getAsString().equals("Vexa") && first.get("serverId").getAsString().equals("BSP-Moongrove")
                                && first.get("dimension").getAsString().equals("minecraft:overworld") && first.get("x").getAsInt() == -2244 && first.get("y").getAsInt() == 64
                                && first.get("z").getAsInt() == 936 && first.get("stacks").getAsInt() == 14 && first.get("xp").getAsInt() == 23 && first.get("diedAt").getAsLong() == now - 1_000,
                        "what the pin and its box need (D395 R1): " + first);
                h.assertTrue(!first.has("id") && !first.has("touchedAt") && !first.has("returnable") && !first.has("placed") && !first.has("archived") && first.size() == 11,
                        "nothing else: " + first.keySet());
            }
            h.assertTrue(asked.size() == 3 && asked.stream().allMatch(n -> n == WebActions.MAP_GRAVES && n == 2_000), "the newest 2,000 asked each time (D1032): " + asked);
            boolean logged = com.mrgregles.bsp_server_utilities.log.ActionLog.recent(server, 200, false, List.of()).stream().anyMatch(e -> e.actor().startsWith(BY));
            h.assertTrue(!logged, "a read: nothing in the Action Log (D1034, audit)");
        } finally {
            end();
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void never_more_than_2000_pins_and_a_failure_is_said(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        long now = System.currentTimeMillis();
        JsonArray many = new JsonArray();
        for (int i = 0; i < WebActions.MAP_GRAVES + 5; i++) { // a BSP-InventorySync answering more than asked
            many.add(grave(String.format("%08x", i), true, false, now - i));
        }
        start(now);
        try {
            InventorySync.useForTests(api3(CompletableFuture.completedFuture(many), new ArrayList<>()));
            WebActions.Answer a = WebActions.handle(server, action("MODERATOR", "gp3-" + marker(), now, "graves_all")).later().get();
            h.assertTrue(a.ok() && a.data().getAsJsonArray().size() == 2_000 && a.data().getAsJsonArray().get(1_999).getAsJsonObject().get("shortId").getAsString().equals(String.format("%08x", 1_999)),
                    "at most 2,000, the newest kept: " + a.message());
            h.assertTrue(WebActions.standing(null).isEmpty(), "nothing read: no pins, no error");

            InventorySync.useForTests(api3(CompletableFuture.failedFuture(new IllegalStateException("graves are off on this server")), new ArrayList<>()));
            WebActions.Answer failed = WebActions.handle(server, action("MODERATOR", "gp4-" + marker(), now, "graves_all")).later().get();
            h.assertTrue(!failed.ok() && failed.message().startsWith("The graves could not be read") && failed.message().contains("graves are off"),
                    "BSP-InventorySync's failure said to staff: " + failed);
        } finally {
            end();
        }
        h.succeed();
    }

    /** Shaped as BSP-InventorySync's GraveInfo (API 3). */
    public record FakeGraveInfo(UUID id, String shortId, String serverId, String dimension, int x, int y, int z, boolean placed, boolean archived,
                                long diedAt, long touchedAt, int stacks, int xp, boolean recoverable, boolean returnable) {
    }

    /** Shaped as BSP-InventorySync's NetworkGrave. */
    public record FakeNetworkGrave(UUID owner, String ownerName, FakeGraveInfo grave) {
    }

    @GameTest(template = EMPTY)
    public void a_network_grave_record_becomes_the_json_the_action_reads(GameTestHelper h) {
        UUID owner = UUID.randomUUID();
        FakeGraveInfo info = new FakeGraveInfo(UUID.randomUUID(), "3f9a2c1b", "BSP-Moongrove", "minecraft:the_nether", 10, 70, -30, true, false, 1_000L, 2_000L, 9, 5, true, false);
        JsonObject o = InventorySync.networkGrave(new FakeNetworkGrave(owner, "Vexa", info));
        h.assertTrue(o.get("owner").getAsString().equals(owner.toString()) && o.get("ownerName").getAsString().equals("Vexa") && o.get("shortId").getAsString().equals("3f9a2c1b")
                && o.get("dimension").getAsString().equals("minecraft:the_nether") && o.get("z").getAsInt() == -30 && o.get("placed").getAsBoolean() && !o.get("archived").getAsBoolean()
                && o.get("diedAt").getAsLong() == 1_000L && o.get("stacks").getAsInt() == 9, "every field, the owner and the name: " + o);
        JsonObject noName = InventorySync.networkGrave(new FakeNetworkGrave(owner, null, info));
        h.assertTrue(noName.get("ownerName").getAsString().isEmpty(), "no name known: empty, never \"null\"");
        JsonArray one = new JsonArray();
        one.add(o);
        h.assertTrue(WebActions.standing(one).size() == 1, "and the action keeps it as a standing grave");
        h.succeed();
    }
}
