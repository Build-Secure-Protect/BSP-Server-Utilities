package com.mrgregles.bsp_server_utilities.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import com.mrgregles.bsp_server_utilities.log.ActionLog;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.web.WebActions;
import com.mrgregles.bsp_server_utilities.web.WebAgent;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;

/**
 * The staff web panel's RAID KITS page and a player's waiting raid gear, the game server's part (SU-189; owner decisions
 * D896 to D898, D903, D905, D913), against the real BSP-Core 1.31.0 ({@code BspRaidKits} VERSION 2) loaded in the test
 * server: every rank reads the kits, packs and settings and a player's waiting gear; Admins and Owners make, change, fill,
 * switch and delete a raid kit and a pack, set the base slots, and give and cancel a player's gear; a change that names an
 * old stamp is refused as stale with the thing as it is now; a refused item is named by its row; BSP-Core's refusals are
 * sentences; every change is one Action Log entry of kind raid_kit by "&lt;name&gt; (panel)". Every kit and pack made is
 * deleted again and the base slots put back (the test world persists).
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class WebRaidKitsGameTests {
    /** BSP-Core's raid kit staff tools are here to test against; otherwise these pass at once. */
    private static boolean here(GameTestHelper h) {
        if (BspCore.raidKitsVersion() >= 2) {
            return true;
        }
        BSPServerUtilities.LOGGER.info("Raid kit test passed without running: no BSP-Core 1.31.0 here");
        h.succeed();
        return false;
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-raidkits-1")
    public void every_rank_reads_raid_kits_and_an_admin_makes_fills_and_deletes_one(GameTestHelper h) {
        if (here(h)) {
            Live.every_rank_reads_raid_kits_and_an_admin_makes_fills_and_deletes_one(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-raidkits-2")
    public void packs_and_the_base_slots_are_changed_with_their_stamps(GameTestHelper h) {
        if (here(h)) {
            Live.packs_and_the_base_slots_are_changed_with_their_stamps(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-raidkits-3")
    public void a_players_waiting_gear_is_read_given_and_cancelled(GameTestHelper h) {
        if (here(h)) {
            Live.a_players_waiting_gear_is_read_given_and_cancelled(h);
        }
    }

    @GameTest(template = SetupGameTests.EMPTY, batch = "su-raidkits-4")
    public void only_admins_change_raid_kits_and_an_older_bsp_core_says_so(GameTestHelper h) {
        if (here(h)) {
            Live.only_admins_change_raid_kits_and_an_older_bsp_core_says_so(h);
        }
    }

    /** BSP-Core's types, loaded only when the tests run. */
    private static final class Live {
        private static final byte[] KEY = new byte[32];
        private static int seq;

        static {
            for (int i = 0; i < 32; i++) {
                KEY[i] = (byte) (i * 7 + 1);
            }
        }

        private static String tag() {
            return Integer.toHexString(0x100000 + new java.util.Random().nextInt(0xE00000));
        }

        /** The action's answer; one answered later (a player's gear) is waited for: without network storage BSP-Core answers at once. */
        private static WebActions.Answer act(MinecraftServer server, String rank, String action, JsonObject fields) {
            JsonObject o = fields.deepCopy();
            o.addProperty("v", 1);
            o.addProperty("id", "rk-" + tag() + "-" + (++seq));
            o.addProperty("at", System.currentTimeMillis());
            o.addProperty("by", "Ana_Mod");
            o.addProperty("rank", rank);
            o.addProperty("server", Storage.currentServerId());
            o.addProperty("action", action);
            WebActions.Answer a = WebActions.handle(server, WebActions.sign(KEY, o.toString()));
            return a != null && a.later() != null ? a.later().getNow(new WebActions.Answer(a.id(), false, "(not answered yet)")) : a;
        }

        private static JsonObject f(Object... kv) {
            JsonObject o = new JsonObject();
            for (int i = 0; i < kv.length; i += 2) {
                Object v = kv[i + 1];
                if (v instanceof Boolean b) {
                    o.addProperty((String) kv[i], b);
                } else if (v instanceof Number n) {
                    o.addProperty((String) kv[i], n);
                } else if (v instanceof com.google.gson.JsonElement e) {
                    o.add((String) kv[i], e);
                } else {
                    o.addProperty((String) kv[i], String.valueOf(v));
                }
            }
            return o;
        }

        private static JsonArray rows(JsonObject... rows) {
            JsonArray a = new JsonArray();
            for (JsonObject r : rows) {
                a.add(r);
            }
            return a;
        }

        private static long logged(MinecraftServer server, String text) {
            return ActionLog.recent(server, 200, false, List.of(LogEntry.RAID_KIT)).stream().filter(e -> e.text().contains(text) && e.actor().contains("Ana_Mod (panel)")).count();
        }

        private static long kitStamp(MinecraftServer server, String id) {
            return com.mrgregles.bsp_core.api.BspRaidKits.kitDetail(server, id).map(com.mrgregles.bsp_core.api.BspRaidKits.KitDetail::edited).orElse(-1L);
        }

        private static long packStamp(MinecraftServer server, String id) {
            return com.mrgregles.bsp_core.api.BspRaidKits.packDetail(server, id).map(com.mrgregles.bsp_core.api.BspRaidKits.PackDetail::edited).orElse(-1L);
        }

        private static void setUp() {
            WebActions.useForTests(KEY, null, null);
            WebAgent.useForTests(true, null, null);
            BspCore.raidKitsVersionForTests(null);
        }

        private static void tearDown(MinecraftServer server, String... ids) {
            for (String id : ids) {
                if (kitStamp(server, id) >= 0) {
                    com.mrgregles.bsp_core.api.BspRaidKits.deleteKit(server, id, kitStamp(server, id), "test");
                }
                if (packStamp(server, id) >= 0) {
                    com.mrgregles.bsp_core.api.BspRaidKits.deletePack(server, id, packStamp(server, id), "test");
                }
            }
            WebActions.useReal();
            WebAgent.useReal();
            BspCore.raidKitsVersionForTests(null);
        }

        static void every_rank_reads_raid_kits_and_an_admin_makes_fills_and_deletes_one(GameTestHelper h) {
            MinecraftServer server = h.getLevel().getServer();
            String id = "su_rk_" + tag();
            setUp();
            try {
                for (String rank : List.of("MODERATOR", "ADMIN", "OWNER")) {
                    WebActions.Answer a = act(server, rank, "raidkit_list", new JsonObject());
                    h.assertTrue(a != null && a.ok() && a.data().getAsJsonObject().has("kits") && a.data().getAsJsonObject().has("packs"), rank + " reads the raid kits and packs (D895): " + (a == null ? null : a.message()));
                }
                JsonObject st = act(server, "MODERATOR", "raidkit_list", new JsonObject()).data().getAsJsonObject().getAsJsonObject("settings");
                h.assertTrue(st.get("maxKits").getAsInt() == 48 && st.get("maxPacks").getAsInt() == 24 && st.get("minPackSlots").getAsInt() == 14 && st.get("maxPackSlots").getAsInt() == 64
                        && st.has("baseSlots") && st.has("fromConfig") && st.has("edited") && st.get("maxItems").getAsInt() > 0, "with the settings and BSP-Core's limits: " + st);

                WebActions.Answer a = act(server, "ADMIN", "raidkit_create", f("kit", id, "name", "Scout kit"));
                JsonObject d = a.data().getAsJsonObject();
                h.assertTrue(a.ok() && a.message().equals("Made, off and empty.") && d.get("kit").getAsString().equals(id) && d.get("edited").getAsLong() == kitStamp(server, id)
                        && !d.getAsJsonObject("now").get("enabled").getAsBoolean() && d.getAsJsonObject("now").get("name").getAsString().equals("Scout kit"), "an Admin makes a raid kit, off and empty: " + a.message());
                h.assertTrue(logged(server, "made raid kit " + id + ", off") == 1, "logged once as raid_kit by \"Ana_Mod (panel)\" (D903)");
                a = act(server, "ADMIN", "raidkit_create", f("kit", id, "name", "Again"));
                h.assertTrue(!a.ok() && a.message().equals("There is already a raid kit or pack with that id: choose another.") && logged(server, "made raid kit " + id) == 1, "an id in use, not logged: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidkit_create", f("kit", "No!", "name", "x")).message().equals("An id is 2 to 24 lower-case letters, digits and _."), "an id that is not one");

                long read = kitStamp(server, id);
                a = act(server, "ADMIN", "raidkit_set", f("kit", id, "field", "price", "value", 250, "edited", read));
                h.assertTrue(a.ok() && a.message().equals("Saved.") && a.data().getAsJsonObject().getAsJsonObject("now").get("price").getAsLong() == 250, "its price: " + a.message());
                h.assertTrue(logged(server, "changed price of raid kit " + id + " to 250") == 1, "logged");
                a = act(server, "ADMIN", "raidkit_set", f("kit", id, "field", "currency", "value", "coins", "edited", read)); // the stamp from before the price
                d = a.data().getAsJsonObject();
                h.assertTrue(!a.ok() && d.get("stale").getAsBoolean() && a.message().equals("It was changed in game since you read it: here it is as it is now.")
                        && d.get("edited").getAsLong() == kitStamp(server, id) && d.getAsJsonObject("now").get("price").getAsLong() == 250
                        && d.getAsJsonObject("now").get("currency").getAsString().equals("pieces"), "a change naming an old stamp is refused, with the kit as it is now: " + a.message());
                a = act(server, "ADMIN", "raidkit_set", f("kit", id, "field", "currency", "value", "gems", "edited", kitStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().startsWith("That value does not fit: a name is 1 to 24 characters"), "a currency that is not one: " + a.message());
                a = act(server, "ADMIN", "raidkit_set", f("kit", id, "field", "colour", "value", "red", "edited", kitStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().equals("That cannot be changed on a raid kit."), "a field that is not one: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidkit_set", f("kit", id, "field", "name", "value", "x")).message().equals("Read the raid kit again first."), "a change without a stamp");

                // switched on only with items; the items as the KITS tab's rows; a refused one named by its slot
                a = act(server, "ADMIN", "raidkit_enable", f("kit", id, "on", true, "edited", kitStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().equals("A raid kit needs items before it is switched on or given."), "an empty kit is not switched on: " + a.message());
                JsonArray items = rows(f("item", "minecraft:iron_sword", "count", 1, "nbt", "{Damage:3}"), f("item", "minecraft:bread", "count", 16, "nbt", ""));
                a = act(server, "ADMIN", "raidkit_items", f("kit", id, "items", items, "edited", kitStamp(server, id)));
                JsonArray now = a.data().getAsJsonObject().getAsJsonObject("now").getAsJsonArray("items");
                h.assertTrue(a.ok() && now.size() == 2 && now.get(0).getAsJsonObject().get("item").getAsString().equals("minecraft:iron_sword") && now.get(1).getAsJsonObject().get("count").getAsInt() == 16,
                        "two stacks in slot order: " + a.message());
                h.assertTrue(logged(server, "set the items of raid kit " + id + " (2 stacks)") == 1, "logged");
                a = act(server, "ADMIN", "raidkit_items", f("kit", id, "items", rows(f("item", "minecraft:bread", "count", 1, "nbt", ""), f("item", "minecraft:bread", "count", 0, "nbt", "")), "edited", kitStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().startsWith("Slot 2 (Bread) was refused: each stack needs an item id") && a.data().getAsJsonObject().get("row").getAsInt() == 1, "a stack of none, named by its slot: " + a.message());
                a = act(server, "ADMIN", "raidkit_items", f("kit", id, "items", rows(f("item", "minecraft:bread", "count", 1, "nbt", ""), f("item", "minecraft:bread", "count", 2, "nbt", ""),
                        f("item", "su_test:not_an_item", "count", 1, "nbt", "")), "edited", kitStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().startsWith("Slot 3 (su_test:not_an_item) was refused: an item this server does not know") && a.data().getAsJsonObject().get("row").getAsInt() == 2
                        && com.mrgregles.bsp_core.api.BspRaidKits.kitDetail(server, id).get().items().size() == 2, "an item BSP-Core refuses, named by its slot; the kit keeps its items: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidkit_items", f("kit", id, "edited", kitStamp(server, id))).message().startsWith("The items, please"), "items missing altogether");

                a = act(server, "ADMIN", "raidkit_icon", f("kit", id, "icon", f("item", "minecraft:compass", "nbt", ""), "edited", kitStamp(server, id)));
                h.assertTrue(a.ok() && a.data().getAsJsonObject().getAsJsonObject("now").getAsJsonObject("icon").get("item").getAsString().equals("minecraft:compass"), "its icon: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidkit_icon", f("kit", id, "edited", kitStamp(server, id))).message().equals("The icon, please (null for the first item)."), "an icon is never cleared by a missing field");
                a = act(server, "ADMIN", "raidkit_icon", f("kit", id, "icon", new JsonObject(), "edited", kitStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().startsWith("The icon was refused") && com.mrgregles.bsp_core.api.BspRaidKits.kitDetail(server, id).get().icon().item().equals("minecraft:compass"),
                        "an icon with no item is refused: only null clears it (audit): " + a.message());
                a = act(server, "ADMIN", "raidkit_icon", f("kit", id, "icon", com.google.gson.JsonNull.INSTANCE, "edited", kitStamp(server, id)));
                h.assertTrue(a.ok() && a.data().getAsJsonObject().getAsJsonObject("now").getAsJsonObject("icon").get("item").getAsString().isEmpty(), "cleared with null: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidkit_enable", f("kit", id, "edited", kitStamp(server, id))).message().equals("On or off, please."), "on or off must be said");
                a = act(server, "OWNER", "raidkit_enable", f("kit", id, "on", true, "edited", kitStamp(server, id)));
                h.assertTrue(a.ok() && a.data().getAsJsonObject().getAsJsonObject("now").get("enabled").getAsBoolean() && logged(server, "turned raid kit " + id + " on") == 1, "an Owner switches it on: " + a.message());

                a = act(server, "ADMIN", "raidkit_delete", f("kit", id, "edited", read));
                h.assertTrue(!a.ok() && a.data().getAsJsonObject().get("stale").getAsBoolean() && kitStamp(server, id) >= 0, "a delete naming an old stamp deletes nothing: " + a.message());
                a = act(server, "ADMIN", "raidkit_delete", f("kit", id, "edited", kitStamp(server, id)));
                h.assertTrue(a.ok() && a.message().startsWith("Deleted.") && kitStamp(server, id) < 0 && a.data().getAsJsonObject().get("now").isJsonNull() && logged(server, "deleted raid kit " + id) == 1,
                        "deleted, logged: " + a.message());
                a = act(server, "ADMIN", "raidkit_set", f("kit", id, "field", "name", "value", "x", "edited", 1));
                h.assertTrue(!a.ok() && a.message().equals("There is no such raid kit now: it may have been deleted."), "a kit that is gone: " + a.message());
                h.succeed();
            } finally {
                tearDown(server, id);
            }
        }

        static void packs_and_the_base_slots_are_changed_with_their_stamps(GameTestHelper h) {
            MinecraftServer server = h.getLevel().getServer();
            String id = "su_rp_" + tag();
            setUp();
            com.mrgregles.bsp_core.api.BspRaidKits.Settings before = com.mrgregles.bsp_core.api.BspRaidKits.settings(server);
            try {
                WebActions.Answer a = act(server, "ADMIN", "raidpack_create", f("pack", id, "name", "Deep pack"));
                JsonObject now = a.data().getAsJsonObject().getAsJsonObject("now");
                h.assertTrue(a.ok() && a.message().equals("Made, off, with 27 slots.") && now.get("slots").getAsInt() == 27 && !now.get("enabled").getAsBoolean() && logged(server, "made pack " + id + ", off") == 1,
                        "a pack made, off, 27 slots, logged: " + a.message());
                long read = packStamp(server, id);
                a = act(server, "ADMIN", "raidpack_set", f("pack", id, "field", "slots", "value", 40, "edited", read));
                h.assertTrue(a.ok() && a.data().getAsJsonObject().getAsJsonObject("now").get("slots").getAsInt() == 40 && logged(server, "changed slots of pack " + id + " to 40") == 1, "its slots: " + a.message());
                a = act(server, "ADMIN", "raidpack_set", f("pack", id, "field", "price", "value", 90, "edited", read));
                h.assertTrue(!a.ok() && a.data().getAsJsonObject().get("stale").getAsBoolean() && a.data().getAsJsonObject().getAsJsonObject("now").get("slots").getAsInt() == 40
                        && a.data().getAsJsonObject().get("edited").getAsLong() == packStamp(server, id), "an old stamp is refused, with the pack as it is now: " + a.message());
                a = act(server, "ADMIN", "raidpack_set", f("pack", id, "field", "slots", "value", 5, "edited", packStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().equals("That value does not fit: a name is 1 to 24 characters, slots are 14 to 64, and a price is a whole number from 0."), "slots below the fewest: " + a.message());
                a = act(server, "ADMIN", "raidpack_set", f("pack", id, "field", "description", "value", "x", "edited", packStamp(server, id)));
                h.assertTrue(!a.ok() && a.message().equals("That cannot be changed on a pack."), "a pack has no description: " + a.message());
                a = act(server, "ADMIN", "raidpack_enable", f("pack", id, "on", true, "edited", packStamp(server, id)));
                h.assertTrue(a.ok() && a.data().getAsJsonObject().getAsJsonObject("now").get("enabled").getAsBoolean() && logged(server, "turned pack " + id + " on") == 1, "switched on: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidkit_create", f("kit", id, "name", "Clash")).message().contains("already a raid kit or pack with that id"), "kits and packs share ids");
                a = act(server, "ADMIN", "raidpack_delete", f("pack", id, "edited", packStamp(server, id)));
                h.assertTrue(a.ok() && packStamp(server, id) < 0 && logged(server, "deleted pack " + id) == 1, "deleted: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidpack_delete", f("pack", id, "edited", 1)).message().equals("There is no such pack now: it may have been deleted."), "a pack that is gone");

                // the base slots, for the whole network, with the settings' stamp
                long stamp = before.edited();
                int want = before.baseSlots() == 20 ? 21 : 20;
                // the log outlives a test run and this line repeats each run, so the newest line is compared, not a count
                // (a count within the newest 200 stops rising once the world's log holds 200 such lines)
                List<LogEntry> newest = ActionLog.recent(server, 1, false, List.of(LogEntry.RAID_KIT));
                String was = newest.isEmpty() ? "" : newest.get(0).uid();
                a = act(server, "ADMIN", "raidkit_base_slots", f("slots", want, "edited", stamp));
                JsonObject st = a.data().getAsJsonObject().getAsJsonObject("settings");
                h.assertTrue(a.ok() && a.message().equals("Saved: " + want + " for the whole network.") && st.get("baseSlots").getAsInt() == want && !st.get("fromConfig").getAsBoolean()
                        && com.mrgregles.bsp_core.api.BspRaidKits.baseSlots() == want, "the base slots set: " + a.message());
                LogEntry set = ActionLog.recent(server, 1, false, List.of(LogEntry.RAID_KIT)).get(0);
                h.assertTrue(!set.uid().equals(was) && set.text().contains("set the raid base slots to " + want) && set.actor().contains("Ana_Mod (panel)"), "logged: " + set);
                a = act(server, "ADMIN", "raidkit_base_slots", f("slots", 30, "edited", stamp));
                h.assertTrue(!a.ok() && a.data().getAsJsonObject().get("stale").getAsBoolean() && a.data().getAsJsonObject().getAsJsonObject("settings").get("baseSlots").getAsInt() == want,
                        "an old stamp is refused, with the settings as they are: " + a.message());
                h.assertTrue(act(server, "ADMIN", "raidkit_base_slots", f("slots", 65, "edited", st.get("edited").getAsLong())).message().equals("Base slots are 0 to 64, or -1 for each server's own config.")
                        && com.mrgregles.bsp_core.api.BspRaidKits.baseSlots() == want, "more than 64");
                a = act(server, "OWNER", "raidkit_base_slots", f("slots", -1, "edited", st.get("edited").getAsLong()));
                h.assertTrue(a.ok() && a.message().equals("Saved: each server uses its own config.") && a.data().getAsJsonObject().getAsJsonObject("settings").get("fromConfig").getAsBoolean(), "-1 puts each server back on its config: " + a.message());
                h.succeed();
            } finally {
                com.mrgregles.bsp_core.api.BspRaidKits.Settings s = com.mrgregles.bsp_core.api.BspRaidKits.settings(server);
                if (s.fromConfig() != before.fromConfig() || s.baseSlots() != before.baseSlots()) {
                    com.mrgregles.bsp_core.api.BspRaidKits.setBaseSlots(server, before.fromConfig() ? -1 : before.baseSlots(), s.edited(), "test");
                }
                tearDown(server, id);
            }
        }

        static void a_players_waiting_gear_is_read_given_and_cancelled(GameTestHelper h) {
            MinecraftServer server = h.getLevel().getServer();
            String kit = "su_gk_" + tag(), pack = "su_gp_" + tag(), name = "Kip_" + tag();
            java.util.UUID kip = java.util.UUID.randomUUID();
            setUp();
            try {
                for (String rank : List.of("MODERATOR", "ADMIN")) {
                    WebActions.Answer w = act(server, rank, "raidkit_waiting", f("player", kip));
                    h.assertTrue(w.ok() && w.data().getAsJsonObject().getAsJsonObject("waiting").get("kitId").getAsString().isEmpty() && w.data().getAsJsonObject().has("fresh"),
                            rank + " reads a player's waiting gear, none here (D898): " + w.message());
                }
                h.assertTrue(com.mrgregles.bsp_core.api.BspRaidKits.createKit(server, kit, "Gift kit", "test").ok() && com.mrgregles.bsp_core.api.BspRaidKits.createPack(server, pack, "Gift pack", "test").ok(), "a kit and a pack");
                WebActions.Answer a = act(server, "ADMIN", "raidkit_give", f("player", kip, "name", name, "part", "kit", "gift", kit, "boughtMs", 0));
                h.assertTrue(!a.ok() && a.message().equals("A raid kit needs items before it is switched on or given."), "an empty kit is not given: " + a.message());
                h.assertTrue(com.mrgregles.bsp_core.api.BspRaidKits.setKitItems(server, kit, List.of(new com.mrgregles.bsp_core.api.BspKits.ItemRow("minecraft:bread", 8, "")), kitStamp(server, kit), "test").ok(), "items");

                a = act(server, "ADMIN", "raidkit_give", f("player", kip, "name", name, "part", "kit", "gift", kit, "boughtMs", 0));
                JsonObject w = a.data().getAsJsonObject().getAsJsonObject("waiting");
                h.assertTrue(a.ok() && a.message().equals("Given: it waits for their next raid.") && w.get("kitId").getAsString().equals(kit) && w.get("kitPrice").getAsLong() == 0
                        && w.get("kitBoughtMs").getAsLong() > 0 && w.getAsJsonArray("kitItems").size() == 1, "a switched-off kit given free to a player who is not online; the answer carries their gear: " + a.message());
                h.assertTrue(logged(server, "gave raid kit " + kit + " to " + name) == 1, "logged once");
                long kitBought = w.get("kitBoughtMs").getAsLong();
                a = act(server, "ADMIN", "raidkit_give", f("player", kip, "name", name, "part", "kit", "gift", kit, "boughtMs", 0)); // read before the gift
                h.assertTrue(!a.ok() && a.data().getAsJsonObject().get("stale").getAsBoolean() && a.message().equals("Their gear changed since you read it: here it is as it is now.")
                        && a.data().getAsJsonObject().getAsJsonObject("waiting").get("kitBoughtMs").getAsLong() == kitBought && logged(server, "gave raid kit " + kit) == 1,
                        "a gift naming an old stamp is refused, with their gear as it is: " + a.message());
                a = act(server, "OWNER", "raidkit_give", f("player", kip, "name", name, "part", "pack", "gift", pack, "boughtMs", 0));
                w = a.data().getAsJsonObject().getAsJsonObject("waiting");
                h.assertTrue(a.ok() && w.get("packId").getAsString().equals(pack) && w.get("packSlots").getAsInt() == 27 && w.get("kitId").getAsString().equals(kit) && logged(server, "gave pack " + pack + " to " + name) == 1,
                        "a pack given beside the kit: " + a.message());
                long packBought = w.get("packBoughtMs").getAsLong();

                // cancelling: with or without a refund must be said (D913); a gift pays nothing back
                a = act(server, "ADMIN", "raidkit_cancel", f("player", kip, "name", name, "part", "kit", "boughtMs", kitBought));
                h.assertTrue(!a.ok() && a.message().equals("With a refund or without, please."), "a cancel that does not say: " + a.message());
                a = act(server, "ADMIN", "raidkit_cancel", f("player", kip, "name", name, "part", "kit", "boughtMs", kitBought + 1, "refund", true));
                h.assertTrue(!a.ok() && a.data().getAsJsonObject().get("stale").getAsBoolean() && a.data().getAsJsonObject().getAsJsonObject("waiting").get("kitId").getAsString().equals(kit), "an old stamp cancels nothing: " + a.message());
                a = act(server, "ADMIN", "raidkit_cancel", f("player", kip, "name", name, "part", "kit", "boughtMs", kitBought, "refund", true));
                w = a.data().getAsJsonObject().getAsJsonObject("waiting");
                h.assertTrue(a.ok() && a.message().equals("Cancelled. Nothing was paid back.") && w.get("kitId").getAsString().isEmpty() && w.get("packId").getAsString().equals(pack)
                        && a.data().getAsJsonObject().get("refunded").getAsLong() == 0 && a.data().getAsJsonObject().get("id").getAsString().equals(kit), "CANCEL AND REFUND of a gift: gone, nothing to pay back: " + a.message());
                h.assertTrue(logged(server, "cancelled the waiting raid kit " + kit + " of " + name + ", no refund") == 1, "logged");
                a = act(server, "ADMIN", "raidkit_cancel", f("player", kip, "name", name, "part", "kit", "boughtMs", 0, "refund", false));
                h.assertTrue(!a.ok() && a.message().equals("Nothing of that kind is waiting for them now."), "no kit waiting: " + a.message());
                a = act(server, "ADMIN", "raidkit_cancel", f("player", kip, "name", name, "part", "pack", "boughtMs", packBought, "refund", false));
                h.assertTrue(a.ok() && a.data().getAsJsonObject().getAsJsonObject("waiting").get("packId").getAsString().isEmpty() && logged(server, "cancelled the waiting pack " + pack + " of " + name) == 1,
                        "CANCEL, NO REFUND of the pack: " + a.message());

                h.assertTrue(act(server, "ADMIN", "raidkit_give", f("player", "Kip", "part", "kit", "gift", kit, "boughtMs", 0)).message().equals("There is no such player.")
                        && act(server, "MODERATOR", "raidkit_waiting", f("player", "Kip")).message().equals("There is no such player."), "a player is named by id");
                h.assertTrue(act(server, "ADMIN", "raidkit_give", f("player", kip, "part", "gear", "gift", kit, "boughtMs", 0)).message().equals("A kit or a pack, please."), "a part that is neither");
                h.assertTrue(act(server, "ADMIN", "raidkit_give", f("player", kip, "part", "kit", "boughtMs", 0)).message().equals("Name the raid kit to give."), "a gift of nothing");
                h.assertTrue(act(server, "ADMIN", "raidkit_give", f("player", kip, "part", "kit", "gift", "su_no_such", "boughtMs", 0)).message().equals("There is no such raid kit now: it may have been deleted."), "a kit that is not there");
                h.assertTrue(act(server, "ADMIN", "raidkit_cancel", f("player", kip, "part", "kit", "refund", true)).message().equals("Read the player's raid gear again first."), "a cancel without a stamp");
                h.succeed();
            } finally {
                for (var part : com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.values()) {
                    com.mrgregles.bsp_core.api.BspRaidKits.waitingOf(server, kip, (w, fresh) -> {
                        long stamp = part == com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.KIT ? w.kitBoughtMs() : w.packBoughtMs();
                        if (stamp > 0) {
                            com.mrgregles.bsp_core.api.BspRaidKits.cancel(server, kip, part, stamp, false, "test", r -> {
                            });
                        }
                    });
                }
                tearDown(server, kit, pack);
            }
        }

        static void only_admins_change_raid_kits_and_an_older_bsp_core_says_so(GameTestHelper h) {
            MinecraftServer server = h.getLevel().getServer();
            String id = "su_rn_" + tag();
            List<String> changes = List.of("raidkit_create", "raidkit_set", "raidkit_items", "raidkit_icon", "raidkit_enable", "raidkit_delete", "raidpack_create", "raidpack_set",
                    "raidpack_enable", "raidpack_delete", "raidkit_base_slots", "raidkit_cancel", "raidkit_give");
            setUp();
            try {
                int kits = com.mrgregles.bsp_core.api.BspRaidKits.kitDetails(server).size(), packs = com.mrgregles.bsp_core.api.BspRaidKits.packDetails(server).size();
                com.mrgregles.bsp_core.api.BspRaidKits.Settings before = com.mrgregles.bsp_core.api.BspRaidKits.settings(server);
                JsonObject all = f("kit", id, "pack", id, "name", "Nope", "field", "name", "value", "x", "edited", 0, "on", true, "items", new JsonArray(), "icon", com.google.gson.JsonNull.INSTANCE,
                        "slots", 3, "player", java.util.UUID.randomUUID(), "part", "kit", "gift", id, "boughtMs", 0, "refund", true);
                for (String action : changes) {
                    WebActions.Answer a = act(server, "MODERATOR", action, all);
                    h.assertTrue(a != null && !a.ok() && a.message().equals("Refused: only Admins and Owners may do that."), "a Moderator's " + action + " is refused (D895, D896): " + (a == null ? null : a.message()));
                }
                com.mrgregles.bsp_core.api.BspRaidKits.Settings after = com.mrgregles.bsp_core.api.BspRaidKits.settings(server);
                h.assertTrue(com.mrgregles.bsp_core.api.BspRaidKits.kitDetails(server).size() == kits && com.mrgregles.bsp_core.api.BspRaidKits.packDetails(server).size() == packs
                        && after.edited() == before.edited() && logged(server, id) == 0, "and nothing changed or was logged");

                BspCore.raidKitsVersionForTests(1); // BSP-Core 1.30.0: raid kits without the staff tools
                for (String action : List.of("raidkit_list", "raidkit_waiting", "raidkit_create", "raidpack_set", "raidkit_base_slots", "raidkit_give")) {
                    WebActions.Answer a = act(server, "OWNER", action, all);
                    h.assertTrue(a != null && !a.ok() && a.message().equals("Raid kits on the panel need BSP-Core 1.31.0 or newer on this server."), "BSP-Core 1.30.0: " + action + " says what is needed (D905): " + (a == null ? null : a.message()));
                }
                BspCore.raidKitsVersionForTests(0); // no BSP-Core
                h.assertTrue(act(server, "OWNER", "raidkit_list", all).message().contains("need BSP-Core 1.31.0"), "without BSP-Core too");
                h.succeed();
            } finally {
                tearDown(server, id);
            }
        }
    }
}
