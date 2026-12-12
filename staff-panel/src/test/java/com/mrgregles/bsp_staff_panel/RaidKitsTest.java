package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.act.Actions;
import com.mrgregles.bsp_staff_panel.arenas.ArenaDesk;
import com.mrgregles.bsp_staff_panel.arenas.RaidKitDesk;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.feed.Feed;
import com.mrgregles.bsp_staff_panel.store.Account;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The panel's raid kit desk (SU-193; D896 to D898, D905, D912, D913): every rank reads the network's raid kits, packs and
 * settings from one server, kept a minute, and a player's waiting gear with their stash on each server; Admins and Owners
 * change kits, packs, the base slots, a player's gear and a stash, each checked before anything is signed and each a line
 * for the panel's log; a stamp that moved brings the thing back as it is. The made-up game servers are
 * {@link DemoRaidKits} and {@link DemoArenas}, as {@code --demo} answers.
 */
class RaidKitsTest {
    static final byte[] KEY = new byte[32];

    private static final class Rig {
        final Feed feed = new Feed(System::currentTimeMillis);
        final List<JsonObject> sent = new CopyOnWriteArrayList<>();
        final RaidKitDesk desk;

        Rig() {
            DemoRaidKits.reset();
            Actions[] a = new Actions[1];
            a[0] = new Actions(KEY, (uid, at, kind, payload) -> {
                JsonObject act = JsonParser.parseString(new String(Base64.getUrlDecoder().decode(payload.substring(0, payload.indexOf('.'))), StandardCharsets.UTF_8)).getAsJsonObject();
                sent.add(act);
                JsonObject rg = DemoRaidKits.answer(act.get("action").getAsString(), act, act.get("server").getAsString());
                JsonObject ans = new JsonObject();
                ans.addProperty("id", uid);
                ans.add("ok", rg.get("ok"));
                ans.add("message", rg.get("message"));
                if (!rg.get("data").isJsonNull()) {
                    ans.add("data", rg.get("data"));
                }
                new Thread(() -> a[0].acceptMessage(Actions.line("x", at, "answer", Signed.seal(KEY, ans.toString())))).start();
            }, System::currentTimeMillis, 3);
            Actions actions = a[0];
            desk = new RaidKitDesk(feed, () -> actions, System::currentTimeMillis);
            long now = System.currentTimeMillis();
            String[][] servers = {{"Stormfall", "Pixl"}, {"Frostwarf", "Kestrel_88", "Mossy_Fen"}, {"BSP-Spawn", "RuneSmith"}};
            for (String[] s : servers) {
                JsonObject o = new JsonObject();
                o.addProperty("v", 1);
                o.addProperty("server", s[0]);
                o.addProperty("at", now);
                o.addProperty("answers", true);
                JsonArray ps = new JsonArray();
                for (int i = 1; i < s.length; i++) {
                    JsonObject p = new JsonObject();
                    p.addProperty("id", uid(s[i]));
                    p.addProperty("name", s[i]);
                    ps.add(p);
                }
                o.add("players", ps);
                DemoArenas.snapshot(s[0], o, now); // arenas, and rkV 2 (BSP-Spawn: older versions, rkV 1)
                feed.accept(s[0], now, o.toString());
            }
        }

        long count(String action) {
            return sent.stream().filter(s -> s.get("action").getAsString().equals(action)).count();
        }

        JsonObject last() {
            return sent.get(sent.size() - 1);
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

    private static String uid(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes()).toString();
    }

    private static JsonObject kit(JsonObject list, String id) {
        for (JsonElement e : list.getAsJsonArray("kits")) {
            if (e.getAsJsonObject().get("id").getAsString().equals(id)) {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError(id);
    }

    @Test
    void every_rank_reads_the_raid_kits_from_one_server_and_admins_change_a_kit() {
        Rig r = new Rig();
        Account mod = account(Rank.MODERATOR), admin = account(Rank.ADMIN);
        JsonObject list = r.desk.list(mod, false);
        assertTrue(list.get("ok").getAsBoolean(), "a Moderator reads the raid kits: " + list);
        assertEquals("Frostwarf", list.get("server").getAsString(), "from a server with the staff tools, the busiest first; never the older BSP-Spawn");
        assertEquals(2, list.getAsJsonArray("kits").size());
        assertEquals(2, list.getAsJsonArray("packs").size());
        assertEquals(48, list.getAsJsonObject("settings").get("maxKits").getAsInt());
        r.desk.list(admin, false);
        assertEquals(1, r.count("raidkit_list"), "kept a minute and shared");

        JsonObject make = obj("{\"op\":\"create\",\"id\":\"miner\",\"name\":\"Miner kit\"}");
        JsonObject no = r.desk.kit(mod, make);
        assertEquals(RaidKitDesk.ADMINS, no.get("message").getAsString(), "a Moderator changes nothing (D896)");
        assertEquals("tried to change raid kit miner", no.get("panelLog").getAsString());
        assertEquals("An id is 2 to 24 lower-case letters, digits and _.", r.desk.kit(admin, obj("{\"op\":\"create\",\"id\":\"No!\",\"name\":\"x\"}")).get("message").getAsString());
        assertEquals("Not a change the panel understands.", r.desk.kit(admin, obj("{\"op\":\"copy\",\"id\":\"miner\"}")).get("message").getAsString());
        assertEquals("Read the raid kits again first.", r.desk.kit(admin, obj("{\"op\":\"delete\",\"id\":\"scout\"}")).get("message").getAsString(), "a change without its stamp");
        assertEquals(1, r.sent.size(), "none of those is sent");

        JsonObject made = r.desk.kit(admin, make);
        assertTrue(made.get("ok").getAsBoolean(), "an Admin makes a raid kit: " + made.get("message"));
        assertEquals("made raid kit miner, off", made.get("panelLog").getAsString());
        assertEquals("raidkit_create", r.last().get("action").getAsString());
        assertEquals("miner", r.last().get("kit").getAsString(), "the kit is named by kit: id is the action's own");
        assertEquals(3, r.desk.list(mod, false).getAsJsonArray("kits").size(), "the list is read again after a change");

        long edited = made.get("edited").getAsLong();
        String rows = "[{\"item\":\"minecraft:iron_pickaxe\",\"count\":1,\"nbt\":\"\"},{\"item\":\"minecraft:bread\",\"count\":8,\"nbt\":\"\"}]";
        for (String bad : List.of("[{\"item\":\"minecraft:bread\",\"count\":0,\"nbt\":\"\"}]", "[{\"item\":\"not an item\",\"count\":1,\"nbt\":\"\"}]", "[{\"item\":\"minecraft:bread\",\"count\":1,\"nbt\":{}}]", "7")) {
            assertTrue(r.desk.kit(admin, obj("{\"op\":\"items\",\"id\":\"miner\",\"edited\":" + edited + ",\"items\":" + bad + "}")).get("message").getAsString().startsWith("Each stack needs an item id"), bad);
        }
        long before = r.sent.size();
        JsonObject items = r.desk.kit(admin, obj("{\"op\":\"items\",\"id\":\"miner\",\"edited\":" + edited + ",\"items\":" + rows + "}"));
        assertTrue(items.get("ok").getAsBoolean() && items.getAsJsonObject("now").getAsJsonArray("items").size() == 2, "its items, as the KITS tab's rows: " + items.get("message"));
        assertEquals(before + 1, r.sent.size(), "rows that are not rows were never sent");
        assertEquals("set the items of raid kit miner (2 stacks)", items.get("panelLog").getAsString());
        JsonObject stale = r.desk.kit(admin, obj("{\"op\":\"set\",\"id\":\"miner\",\"field\":\"price\",\"value\":300,\"edited\":" + edited + "}"));
        assertFalse(stale.get("ok").getAsBoolean());
        assertTrue(stale.get("stale").getAsBoolean() && stale.getAsJsonObject("now").getAsJsonArray("items").size() == 2, "an old stamp changes nothing and brings the kit back as it is");
        long now = items.get("edited").getAsLong();
        JsonObject refused = r.desk.kit(admin, obj("{\"op\":\"items\",\"id\":\"miner\",\"edited\":" + now + ",\"items\":[{\"item\":\"minecraft:bread\",\"count\":1,\"nbt\":\"\"},{\"item\":\"su_test:gone\",\"count\":1,\"nbt\":\"\"}]}"));
        assertEquals(1, refused.get("row").getAsInt(), "an item the game server refuses is named by its row");
        assertEquals("That is not a setting of a raid kit.", r.desk.kit(admin, obj("{\"op\":\"set\",\"id\":\"miner\",\"field\":\"colour\",\"value\":\"red\",\"edited\":" + now + "}")).get("message").getAsString());
        JsonObject price = r.desk.kit(admin, obj("{\"op\":\"set\",\"id\":\"miner\",\"field\":\"price\",\"value\":300,\"edited\":" + now + "}"));
        assertTrue(price.get("ok").getAsBoolean() && price.getAsJsonObject("now").get("price").getAsLong() == 300);
        assertEquals("changed the price of raid kit miner", price.get("panelLog").getAsString());
        JsonObject on = r.desk.kit(account(Rank.OWNER), obj("{\"op\":\"enable\",\"id\":\"miner\",\"on\":true,\"edited\":" + price.get("edited").getAsLong() + "}"));
        assertTrue(on.get("ok").getAsBoolean() && on.getAsJsonObject("now").get("enabled").getAsBoolean(), "an Owner switches it on");
        assertEquals("On or off, please.", r.desk.kit(admin, obj("{\"op\":\"enable\",\"id\":\"miner\",\"edited\":1}")).get("message").getAsString());
        assertEquals("The icon, please: an item, or none for the first item.", r.desk.kit(admin, obj("{\"op\":\"icon\",\"id\":\"miner\",\"edited\":1}")).get("message").getAsString(), "an icon is never cleared by a missing field");
        JsonObject gone = r.desk.kit(admin, obj("{\"op\":\"delete\",\"id\":\"miner\",\"edited\":" + on.get("edited").getAsLong() + "}"));
        assertTrue(gone.get("ok").getAsBoolean() && gone.get("now").isJsonNull());
        assertEquals("deleted raid kit miner", gone.get("panelLog").getAsString());
    }

    @Test
    void packs_and_the_base_slots() {
        Rig r = new Rig();
        Account admin = account(Rank.ADMIN);
        JsonObject made = r.desk.pack(admin, obj("{\"op\":\"create\",\"id\":\"sack\",\"name\":\"Sack\"}"));
        assertTrue(made.get("ok").getAsBoolean() && made.getAsJsonObject("now").get("slots").getAsInt() == 27, "a pack made, 27 slots: " + made.get("message"));
        assertEquals("made pack sack, off", made.get("panelLog").getAsString());
        assertEquals("sack", r.last().get("pack").getAsString());
        JsonObject slots = r.desk.pack(admin, obj("{\"op\":\"set\",\"id\":\"sack\",\"field\":\"slots\",\"value\":40,\"edited\":" + made.get("edited").getAsLong() + "}"));
        assertTrue(slots.get("ok").getAsBoolean() && slots.getAsJsonObject("now").get("slots").getAsInt() == 40);
        assertEquals("That is not a setting of a pack.", r.desk.pack(admin, obj("{\"op\":\"set\",\"id\":\"sack\",\"field\":\"description\",\"value\":\"x\",\"edited\":1}")).get("message").getAsString());
        assertEquals("Not a change the panel understands.", r.desk.pack(admin, obj("{\"op\":\"items\",\"id\":\"sack\",\"edited\":1}")).get("message").getAsString(), "a pack has no items");
        JsonObject low = r.desk.pack(admin, obj("{\"op\":\"set\",\"id\":\"sack\",\"field\":\"slots\",\"value\":5,\"edited\":" + slots.get("edited").getAsLong() + "}"));
        assertTrue(low.get("message").getAsString().contains("slots are 14 to 64"), "the game server's own refusal: " + low.get("message"));

        long stamp = r.desk.list(admin, true).getAsJsonObject("settings").get("edited").getAsLong();
        assertEquals(RaidKitDesk.ADMINS, r.desk.baseSlots(account(Rank.MODERATOR), obj("{\"slots\":12,\"edited\":" + stamp + "}")).get("message").getAsString());
        assertEquals("Base slots are 0 to 64, or each server's own config.", r.desk.baseSlots(admin, obj("{\"slots\":65,\"edited\":" + stamp + "}")).get("message").getAsString());
        JsonObject set = r.desk.baseSlots(admin, obj("{\"slots\":12,\"edited\":" + stamp + "}"));
        assertTrue(set.get("ok").getAsBoolean() && set.getAsJsonObject("settings").get("baseSlots").getAsInt() == 12 && !set.getAsJsonObject("settings").get("fromConfig").getAsBoolean());
        assertEquals("set the raid base slots to 12", set.get("panelLog").getAsString());
        JsonObject old = r.desk.baseSlots(admin, obj("{\"slots\":20,\"edited\":" + stamp + "}"));
        assertTrue(old.get("stale").getAsBoolean() && old.getAsJsonObject("settings").get("baseSlots").getAsInt() == 12, "an old stamp: the settings as they are");
        JsonObject back = r.desk.baseSlots(admin, obj("{\"slots\":-1,\"edited\":" + set.get("edited").getAsLong() + "}"));
        assertTrue(back.get("ok").getAsBoolean() && back.getAsJsonObject("settings").get("fromConfig").getAsBoolean());
        assertEquals("put the raid base slots back on each server's config", back.get("panelLog").getAsString());
    }

    @Test
    void a_players_gear_and_their_stash_on_each_server() {
        Rig r = new Rig();
        Account mod = account(Rank.MODERATOR), admin = account(Rank.ADMIN);
        String kip = uid("Mossy_Fen"); // on Frostwarf
        JsonObject p = r.desk.player(mod, kip);
        assertTrue(p.get("ok").getAsBoolean(), "a Moderator reads a player's RAIDS section (D898): " + p);
        assertEquals("", p.getAsJsonObject("waiting").get("kitId").getAsString());
        assertEquals("Frostwarf", p.get("gearFrom").getAsString(), "their gear is asked of the server they are on");
        assertEquals(3, p.getAsJsonArray("stashes").size(), "their stash on each server that reads its arenas");
        for (JsonElement e : p.getAsJsonArray("stashes")) {
            JsonObject s = e.getAsJsonObject();
            assertTrue(s.has("stacks") && s.has("record"), s.toString());
            assertEquals(!s.get("server").getAsString().equals("BSP-Spawn"), s.get("ctl").getAsBoolean(), "an older server's stash is read only (D905)");
        }
        assertEquals("That is not a player.", r.desk.player(mod, "Mossy_Fen").get("message").getAsString());

        String who = "\"player\":\"" + kip + "\",\"name\":\"Mossy_Fen\"";
        assertEquals(RaidKitDesk.ADMINS, r.desk.gear(mod, obj("{\"op\":\"give\",\"part\":\"kit\",\"gift\":\"scout\",\"boughtMs\":0," + who + "}")).get("message").getAsString());
        assertEquals("Choose the raid kit to give.", r.desk.gear(admin, obj("{\"op\":\"give\",\"part\":\"kit\",\"boughtMs\":0," + who + "}")).get("message").getAsString());
        JsonObject given = r.desk.gear(admin, obj("{\"op\":\"give\",\"part\":\"pack\",\"gift\":\"deep\",\"boughtMs\":0," + who + "}"));
        assertTrue(given.get("ok").getAsBoolean() && given.getAsJsonObject("waiting").get("packSlots").getAsInt() == 45, "a pack given free: " + given.get("message"));
        assertEquals("gave Mossy_Fen the pack deep", given.get("panelLog").getAsString());
        assertEquals("deep", r.last().get("gift").getAsString(), "the gift is named by gift: id is the action's own");
        assertEquals("Frostwarf", r.last().get("server").getAsString());

        DemoRaidKits.bought(kip, "scout", 1200); // bought in game
        long at = r.desk.player(mod, kip).getAsJsonObject("waiting").get("kitBoughtMs").getAsLong();
        assertEquals("With a refund or without, please.", r.desk.gear(admin, obj("{\"op\":\"cancel\",\"part\":\"kit\",\"boughtMs\":" + at + "," + who + "}")).get("message").getAsString(), "never guessed (D913)");
        JsonObject old = r.desk.gear(admin, obj("{\"op\":\"cancel\",\"part\":\"kit\",\"refund\":true,\"boughtMs\":" + (at - 1) + "," + who + "}"));
        assertTrue(old.get("stale").getAsBoolean() && old.getAsJsonObject("waiting").get("kitId").getAsString().equals("scout"), "an old stamp cancels nothing: their gear as it is");
        JsonObject cancelled = r.desk.gear(admin, obj("{\"op\":\"cancel\",\"part\":\"kit\",\"refund\":true,\"boughtMs\":" + at + "," + who + "}"));
        assertTrue(cancelled.get("ok").getAsBoolean(), "CANCEL AND REFUND: " + cancelled.get("message"));
        assertEquals(1200, cancelled.get("refunded").getAsLong());
        assertEquals("cancelled Mossy_Fen's waiting raid kit with a refund", cancelled.get("panelLog").getAsString());
        assertTrue(r.last().get("refund").getAsBoolean());
        JsonObject none = r.desk.gear(admin, obj("{\"op\":\"cancel\",\"part\":\"kit\",\"refund\":false,\"boughtMs\":0," + who + "}"));
        assertEquals("Nothing of that kind is waiting for them now.", none.get("message").getAsString());

        String on = "\"server\":\"frostwarf\"," + who;
        assertEquals(RaidKitDesk.ADMINS, r.desk.stash(mod, obj("{\"op\":\"clear\"," + on + "}")).get("message").getAsString());
        assertTrue(r.desk.stash(admin, obj("{\"op\":\"add\",\"item\":\"not an item\",\"count\":1," + on + "}")).get("message").getAsString().startsWith("An item, a count from 1 to"));
        JsonObject add = r.desk.stash(admin, obj("{\"op\":\"add\",\"item\":\"minecraft:diamond\",\"count\":100," + on + "}"));
        assertTrue(add.get("ok").getAsBoolean() && add.getAsJsonArray("stacks").size() == 2, "GIVE BACK 100 diamonds: two stacks (D912): " + add.get("message"));
        assertEquals("gave back 100 minecraft:diamond into Mossy_Fen's raid stash on Frostwarf", add.get("panelLog").getAsString());
        assertEquals("arena_stash_add", r.last().get("action").getAsString());
        String hash = add.getAsJsonArray("stacks").get(1).getAsJsonObject().get("h").getAsString();
        JsonObject wrong = r.desk.stash(admin, obj("{\"op\":\"remove\",\"index\":1,\"hash\":\"" + hash + "\",\"count\":64," + on + "}"));
        assertTrue(wrong.get("stale").getAsBoolean() && wrong.getAsJsonArray("stacks").size() == 2, "a stack that is not as shown stays; the stash comes back as it is");
        assertEquals("Read the stash again first.", r.desk.stash(admin, obj("{\"op\":\"remove\",\"index\":1,\"hash\":\"nope\",\"count\":36," + on + "}")).get("message").getAsString());
        JsonObject rm = r.desk.stash(admin, obj("{\"op\":\"remove\",\"index\":1,\"hash\":\"" + hash + "\",\"count\":36," + on + "}"));
        assertTrue(rm.get("ok").getAsBoolean() && rm.getAsJsonArray("stacks").size() == 1 && rm.getAsJsonObject("undo").get("count").getAsInt() == 36, "removed, with what UNDO sends back");
        assertEquals("removed stack 2 from Mossy_Fen's raid stash on Frostwarf", rm.get("panelLog").getAsString());
        JsonObject undo = rm.getAsJsonObject("undo");
        JsonObject put = r.desk.stash(admin, obj("{\"op\":\"add\",\"undo\":true,\"item\":\"" + undo.get("item").getAsString() + "\",\"count\":36,\"snbt\":\"\"," + on + "}"));
        assertTrue(put.get("ok").getAsBoolean() && put.getAsJsonArray("stacks").size() == 2, "UNDO puts it back");
        assertEquals("put back 36 minecraft:diamond into Mossy_Fen's raid stash on Frostwarf", put.get("panelLog").getAsString());
        JsonObject clear = r.desk.stash(admin, obj("{\"op\":\"clear\"," + on + "}"));
        assertTrue(clear.get("ok").getAsBoolean() && clear.getAsJsonArray("stacks").size() == 0);
        assertEquals("cleared Mossy_Fen's raid stash on Frostwarf", clear.get("panelLog").getAsString());

        long before = r.sent.size();
        assertEquals(ArenaDesk.OLD.formatted("BSP-Spawn"), r.desk.stash(admin, obj("{\"op\":\"clear\",\"server\":\"BSP-Spawn\"," + who + "}")).get("message").getAsString(), "an older server's stash is not changed (D905)");
        assertTrue(r.desk.stash(admin, obj("{\"op\":\"clear\",\"server\":\"Sanctuary\"," + who + "}")).get("message").getAsString().startsWith("Sanctuary is not sending"));
        assertEquals(before, r.sent.size());
    }
    @Test
    void the_raid_kit_editor_and_give_back_keep_an_items_data() { // SU-197 (D932 to D936): what the shared item editor sends
        Rig r = new Rig();
        Account admin = account(Rank.ADMIN);
        JsonObject list = r.desk.list(admin, false);
        long edited = kit(list, "scout").get("edited").getAsLong();
        String potion = "{Potion:\\\"minecraft:healing\\\"}";
        JsonObject items = r.desk.kit(admin, obj("{\"op\":\"items\",\"id\":\"scout\",\"edited\":" + edited
                + ",\"items\":[{\"item\":\"minecraft:iron_sword\",\"count\":1,\"nbt\":\"\"},{\"item\":\"minecraft:potion\",\"count\":2,\"nbt\":\"" + potion + "\"}]}"));
        assertTrue(items.get("ok").getAsBoolean(), "SAVE ITEMS with a stack that has data: " + items.get("message"));
        JsonObject row = r.last().getAsJsonArray("items").get(1).getAsJsonObject();
        assertEquals("{Potion:\"minecraft:healing\"}", row.get("nbt").getAsString(), "an item from the browser keeps its data on its way to the game");
        assertEquals(2, row.get("count").getAsInt());

        long now = items.get("edited").getAsLong();
        JsonObject icon = r.desk.kit(admin, obj("{\"op\":\"icon\",\"id\":\"scout\",\"edited\":" + now + ",\"icon\":{\"item\":\"minecraft:potion\",\"nbt\":\"" + potion + "\"}}"));
        assertTrue(icon.get("ok").getAsBoolean(), "MAKE IT THE ICON (D934): " + icon.get("message"));
        assertEquals("raidkit_icon", r.last().get("action").getAsString());
        assertEquals("minecraft:potion", r.last().getAsJsonObject("icon").get("item").getAsString());
        assertEquals("{Potion:\"minecraft:healing\"}", r.last().getAsJsonObject("icon").get("nbt").getAsString(), "the icon keeps its data");
        assertEquals("minecraft:potion", icon.getAsJsonObject("now").getAsJsonObject("icon").get("item").getAsString());
        assertEquals("set the icon of raid kit scout", icon.get("panelLog").getAsString());
        JsonObject first = r.desk.kit(admin, obj("{\"op\":\"icon\",\"id\":\"scout\",\"edited\":" + icon.get("edited").getAsLong() + ",\"icon\":null}"));
        assertTrue(first.get("ok").getAsBoolean() && r.last().get("icon").isJsonNull(), "FIRST ITEM sends no icon: " + first.get("message"));
        assertEquals("", first.getAsJsonObject("now").getAsJsonObject("icon").get("item").getAsString(), "the kit shows its first item again");
        long sent = r.sent.size();
        assertEquals("The icon, please: an item, or none for the first item.", r.desk.kit(admin, obj("{\"op\":\"icon\",\"id\":\"scout\",\"edited\":1,\"icon\":{\"item\":\"not an item\"}}")).get("message").getAsString());
        assertEquals(sent, r.sent.size(), "a refused icon is never sent");

        String on = "\"server\":\"frostwarf\",\"player\":\"" + uid("Mossy_Fen") + "\",\"name\":\"Mossy_Fen\"";
        JsonObject back = r.desk.stash(admin, obj("{\"op\":\"add\",\"item\":\"minecraft:potion\",\"count\":3,\"snbt\":\"" + potion + "\"," + on + "}"));
        assertTrue(back.get("ok").getAsBoolean(), "GIVE BACK an item with data (D935): " + back.get("message"));
        assertEquals("arena_stash_add", r.last().get("action").getAsString());
        assertEquals("{Potion:\"minecraft:healing\"}", r.last().get("snbt").getAsString(), "the item's data goes with it");
        assertFalse(r.last().get("undo").getAsBoolean(), "a give back is not an undo");
        assertEquals("gave back 3 minecraft:potion into Mossy_Fen's raid stash on Frostwarf", back.get("panelLog").getAsString());
        sent = r.sent.size();
        String big = "x".repeat(RaidKitDesk.SNBT_MAX + 1);
        assertTrue(r.desk.stash(admin, obj("{\"op\":\"add\",\"item\":\"minecraft:potion\",\"count\":1,\"snbt\":\"" + big + "\"," + on + "}")).get("message").getAsString().startsWith("An item, a count from 1 to"));
        assertTrue(r.desk.stash(admin, obj("{\"op\":\"add\",\"item\":\"minecraft:potion\",\"count\":" + (RaidKitDesk.COUNT_MAX + 1) + "," + on + "}")).get("message").getAsString().startsWith("An item, a count from 1 to " + RaidKitDesk.COUNT_MAX));
        assertEquals(sent, r.sent.size(), "too much data or too many items: never sent");
    }
}
