package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Made-up raid kits, extraction packs, waiting gear and raid stashes for {@code --demo} (SU-193): answers to the
 * {@code raidkit_*}, {@code raidpack_*} and {@code arena_stash*} actions shaped as BSP-Server Utilities sends them (its
 * {@code docs/API.md}, "Arenas"), each change checked against the stamp it names as BSP-Core does.
 */
final class DemoRaidKits {
    private static final List<JsonObject> KITS = new ArrayList<>(), PACKS = new ArrayList<>();
    private static final Map<String, JsonObject> GEAR = new HashMap<>();
    private static final Map<String, List<JsonObject>> STASH = new HashMap<>();
    private static JsonObject settings;
    private static long stamp = System.currentTimeMillis() - 86_400_000L;

    static {
        reset();
    }

    private DemoRaidKits() {
    }

    private static JsonObject obj(Object... kv) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            if (v == null) {
                o.add((String) kv[i], JsonNull.INSTANCE);
            } else if (v instanceof Boolean b) {
                o.addProperty((String) kv[i], b);
            } else if (v instanceof Number n) {
                o.addProperty((String) kv[i], n);
            } else if (v instanceof JsonElement e) {
                o.add((String) kv[i], e);
            } else {
                o.addProperty((String) kv[i], String.valueOf(v));
            }
        }
        return o;
    }

    private static JsonArray arr(JsonElement... es) {
        JsonArray a = new JsonArray();
        for (JsonElement e : es) {
            a.add(e);
        }
        return a;
    }

    private static JsonObject row(String item, int count) {
        return obj("item", item, "count", count, "nbt", "");
    }

    /** The demo as it starts (and for each test). */
    static synchronized void reset() {
        KITS.clear();
        PACKS.clear();
        GEAR.clear();
        STASH.clear();
        long t = ++stamp;
        KITS.add(obj("id", "scout", "name", "Scout kit", "description", "Light gear for a quick run", "icon", obj("item", "", "count", 1, "nbt", ""),
                "items", arr(row("minecraft:iron_sword", 1), row("minecraft:bread", 16), row("minecraft:torch", 32)), "price", 1200, "currency", "pieces", "enabled", true, "created", t, "edited", t, "missing", 0));
        KITS.add(obj("id", "delver", "name", "Delver kit", "description", "", "icon", obj("item", "minecraft:diamond_pickaxe", "count", 1, "nbt", ""),
                "items", arr(row("minecraft:diamond_pickaxe", 1), row("minecraft:golden_carrot", 24)), "price", 90, "currency", "coins", "enabled", false, "created", t, "edited", t, "missing", 0));
        PACKS.add(obj("id", "satchel", "name", "Satchel", "slots", 18, "price", 400, "enabled", true, "created", t, "edited", t));
        PACKS.add(obj("id", "deep", "name", "Deep pack", "slots", 45, "price", 900, "enabled", true, "created", t, "edited", t));
        settings = obj("baseSlots", 9, "fromConfig", true, "configBaseSlots", 9, "edited", 0, "maxKits", 48, "maxPacks", 24, "maxItems", 36, "minPackSlots", 14, "maxPackSlots", 64);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static JsonObject answer(boolean ok, String message, JsonElement data) {
        return obj("ok", ok, "message", message, "data", data == null ? JsonNull.INSTANCE : data);
    }

    private static JsonObject find(List<JsonObject> in, String id) {
        return in.stream().filter(x -> str(x, "id").equals(id)).findFirst().orElse(null);
    }

    private static JsonObject waiting(String player) {
        JsonObject g = GEAR.get(player);
        return g != null ? g : obj("kitId", "", "kitName", "", "kitItems", new JsonArray(), "kitPrice", 0, "kitCurrency", "", "kitBoughtMs", 0, "packId", "", "packName", "", "packSlots", 0,
                "packPrice", 0, "packBoughtMs", 0, "owedCoins", 0, "owedPieces", 0);
    }

    private static JsonObject stashData(String server, String player) {
        JsonArray stacks = new JsonArray();
        STASH.getOrDefault(server + "|" + player, List.of()).forEach(stacks::add);
        return obj("server", server, "player", player, "name", Demo.nameOf(player) == null ? player : Demo.nameOf(player), "stacks", stacks,
                "record", obj("raids", stacks.size() * 3, "gotOut", stacks.size() * 2, "extracted", stacks.size() * 11, "lost", stacks.size(), "kills", stacks.size(), "lastRaid", stacks.isEmpty() ? 0 : stamp));
    }

    /** A demo server's answer to a raid kit, pack or stash action, or null when {@code what} is not one. */
    static synchronized JsonObject answer(String what, JsonObject act, String server) {
        boolean stash = what.startsWith("arena_stash");
        if (!stash && !what.startsWith("raidkit_") && !what.startsWith("raidpack_")) {
            return null;
        }
        boolean read = what.equals("raidkit_list") || what.equals("raidkit_waiting") || what.equals("arena_stash");
        String rank = str(act, "rank"), player = str(act, "player");
        if (!read && !rank.equals("ADMIN") && !rank.equals("OWNER")) {
            return answer(false, "Refused: only Admins and Owners may do that.", null);
        }
        if (stash) {
            List<JsonObject> mine = STASH.computeIfAbsent(server + "|" + player, k -> new ArrayList<>());
            switch (what) {
                case "arena_stash" -> {
                    return answer(true, "", stashData(server, player));
                }
                case "arena_stash_add" -> {
                    int left = act.get("count").getAsInt();
                    while (left > 0) {
                        int n = Math.min(64, left);
                        mine.add(obj("id", str(act, "item"), "n", n, "key", "item." + str(act, "item").replace(':', '.'), "h", String.format("%012x", (str(act, "item") + str(act, "snbt")).hashCode() & 0xffffffffL)));
                        left -= n;
                    }
                    return answer(true, "Given back into the stash.", stashData(server, player));
                }
                case "arena_stash_remove" -> {
                    int i = act.get("index").getAsInt();
                    if (i >= mine.size() || !str(mine.get(i), "h").equals(str(act, "hash")) || mine.get(i).get("n").getAsInt() != act.get("count").getAsInt()) {
                        JsonObject d = stashData(server, player);
                        d.addProperty("stale", true);
                        return answer(false, "The stash changed since this page read it. Nothing was removed: the page shows it as it is now.", d);
                    }
                    JsonObject gone = mine.remove(i), d = stashData(server, player);
                    d.add("undo", obj("action", "arena_stash_add", "player", player, "name", str(act, "name"), "item", str(gone, "id"), "snbt", "", "count", gone.get("n"), "undo", true));
                    return answer(true, "Removed " + gone.get("n") + " " + str(gone, "id") + " from the stash.", d);
                }
                default -> {
                    int n = mine.size();
                    mine.clear();
                    return answer(true, "Cleared the stash (" + n + (n == 1 ? " stack)." : " stacks)."), stashData(server, player));
                }
            }
        }
        if (what.equals("raidkit_list")) {
            JsonArray kits = new JsonArray(), packs = new JsonArray();
            KITS.forEach(k -> kits.add(k.deepCopy()));
            PACKS.forEach(p -> packs.add(p.deepCopy()));
            return answer(true, "raid kits", obj("version", 2, "kits", kits, "packs", packs, "settings", settings.deepCopy()));
        }
        if (what.equals("raidkit_waiting")) {
            return answer(true, "gear", obj("player", player, "waiting", waiting(player).deepCopy(), "fresh", true));
        }
        if (what.equals("raidkit_base_slots")) {
            if (act.get("edited").getAsLong() != settings.get("edited").getAsLong()) {
                return answer(false, "It was changed in game since you read it: here it is as it is now.", obj("edited", settings.get("edited"), "settings", settings.deepCopy(), "stale", true));
            }
            int slots = act.get("slots").getAsInt();
            settings.addProperty("baseSlots", slots < 0 ? 9 : slots);
            settings.addProperty("fromConfig", slots < 0);
            settings.addProperty("edited", ++stamp);
            return answer(true, slots < 0 ? "Saved: each server uses its own config." : "Saved: " + slots + " for the whole network.", obj("edited", stamp, "settings", settings.deepCopy()));
        }
        if (what.equals("raidkit_give") || what.equals("raidkit_cancel")) {
            boolean kit = str(act, "part").equals("kit"), give = what.equals("raidkit_give");
            JsonObject g = waiting(player).deepCopy();
            long at = g.get(kit ? "kitBoughtMs" : "packBoughtMs").getAsLong();
            JsonObject d = obj("player", player, "fresh", true, "part", str(act, "part"), "id", give ? str(act, "gift") : str(g, kit ? "kitId" : "packId"), "refunded", 0, "refundCurrency", "");
            String message;
            boolean ok = true;
            JsonObject of = give ? find(kit ? KITS : PACKS, str(act, "gift")) : null;
            if (give && of == null) {
                ok = false;
                message = kit ? "There is no such raid kit now: it may have been deleted." : "There is no such pack now: it may have been deleted.";
            } else if (at != act.get("boughtMs").getAsLong()) {
                ok = false;
                d.addProperty("stale", true);
                message = "Their gear changed since you read it: here it is as it is now.";
            } else if (!give && at == 0) {
                ok = false;
                message = "Nothing of that kind is waiting for them now.";
            } else {
                long paid = g.get(kit ? "kitPrice" : "packPrice").getAsLong();
                boolean back = at != 0 && paid > 0 && (give || act.get("refund").getAsBoolean());
                if (back) {
                    d.addProperty("refunded", paid);
                    d.addProperty("refundCurrency", kit && str(g, "kitCurrency").equals("coins") ? "coins" : "pieces");
                }
                if (kit) {
                    g.addProperty("kitId", give ? str(of, "id") : "");
                    g.addProperty("kitName", give ? str(of, "name") : "");
                    g.add("kitItems", give ? of.get("items").deepCopy() : new JsonArray());
                    g.addProperty("kitPrice", 0);
                    g.addProperty("kitCurrency", give ? "pieces" : "");
                    g.addProperty("kitBoughtMs", give ? ++stamp : 0);
                } else {
                    g.addProperty("packId", give ? str(of, "id") : "");
                    g.addProperty("packName", give ? str(of, "name") : "");
                    g.addProperty("packSlots", give ? of.get("slots").getAsInt() : 0);
                    g.addProperty("packPrice", 0);
                    g.addProperty("packBoughtMs", give ? ++stamp : 0);
                }
                GEAR.put(player, g);
                message = give ? "Given: it waits for their next raid." + (back ? " The one that was waiting was paid back: " + paid + " pieces." : "")
                        : back ? "Cancelled and paid back: " + paid + " pieces." : "Cancelled. Nothing was paid back.";
            }
            d.add("waiting", waiting(player).deepCopy());
            return answer(ok, message, d);
        }
        boolean pack = what.startsWith("raidpack_");
        String op = what.substring(what.indexOf('_') + 1), id = str(act, pack ? "pack" : "kit");
        List<JsonObject> in = pack ? PACKS : KITS;
        JsonObject it = find(in, id);
        JsonObject d = obj(pack ? "pack" : "kit", id, "edited", it == null ? 0 : it.get("edited").getAsLong(), "now", it == null ? null : it.deepCopy());
        if (op.equals("create")) {
            if (find(KITS, id) != null || find(PACKS, id) != null) {
                return answer(false, "There is already a raid kit or pack with that id: choose another.", d);
            }
            long t = ++stamp;
            it = pack ? obj("id", id, "name", str(act, "name"), "slots", 27, "price", 0, "enabled", false, "created", t, "edited", t)
                    : obj("id", id, "name", str(act, "name"), "description", "", "icon", obj("item", "", "count", 1, "nbt", ""), "items", new JsonArray(), "price", 0, "currency", "pieces",
                    "enabled", false, "created", t, "edited", t, "missing", 0);
            in.add(it);
            return answer(true, pack ? "Made, off, with 27 slots." : "Made, off and empty.", obj(pack ? "pack" : "kit", id, "edited", t, "now", it.deepCopy()));
        }
        if (it == null) {
            return answer(false, pack ? "There is no such pack now: it may have been deleted." : "There is no such raid kit now: it may have been deleted.", d);
        }
        if (act.get("edited").getAsLong() != it.get("edited").getAsLong()) {
            d.addProperty("stale", true);
            return answer(false, "It was changed in game since you read it: here it is as it is now.", d);
        }
        String message = "Saved.";
        switch (op) {
            case "set" -> {
                String field = str(act, "field"), v = act.get("value").getAsString();
                if (field.equals("price") || field.equals("slots")) {
                    long n;
                    try {
                        n = Long.parseLong(v);
                    } catch (NumberFormatException e) {
                        n = -1;
                    }
                    if (n < 0 || field.equals("slots") && (n < 14 || n > 64)) {
                        return answer(false, pack ? "That value does not fit: a name is 1 to 24 characters, slots are 14 to 64, and a price is a whole number from 0."
                                : "That value does not fit: a name is 1 to 24 characters, a description up to 80, a price a whole number from 0 (in coins at most 2,147,483,647), and the currency pieces or coins.", d);
                    }
                    it.addProperty(field, n);
                } else {
                    it.addProperty(field, v);
                }
            }
            case "items" -> {
                JsonArray rows = act.getAsJsonArray("items");
                for (int i = 0; i < rows.size(); i++) {
                    if (str(rows.get(i).getAsJsonObject(), "item").startsWith("su_test:")) {
                        d.addProperty("row", i);
                        return answer(false, "Slot " + (i + 1) + " (" + str(rows.get(i).getAsJsonObject(), "item") + ") was refused: an item this server does not know.", d);
                    }
                }
                it.add("items", rows.deepCopy());
            }
            case "icon" -> it.add("icon", act.get("icon").isJsonNull() ? obj("item", "", "count", 1, "nbt", "") : obj("item", str(act.getAsJsonObject("icon"), "item"), "count", 1, "nbt", ""));
            case "enable" -> {
                if (!pack && act.get("on").getAsBoolean() && it.getAsJsonArray("items").isEmpty()) {
                    return answer(false, "A raid kit needs items before it is switched on or given.", d);
                }
                it.add("enabled", act.get("on"));
            }
            default -> {
                in.remove(it);
                return answer(true, pack ? "Deleted. Packs already bought still wait." : "Deleted. Gear already bought with it still waits.", obj(pack ? "pack" : "kit", id, "edited", 0, "now", null));
            }
        }
        it.addProperty("edited", ++stamp);
        return answer(true, message, obj(pack ? "pack" : "kit", id, "edited", stamp, "now", it.deepCopy()));
    }

    /** As if a player had bought a kit in game: it waits, at a price (the demo's and the tests' refund). */
    static synchronized void bought(String player, String kit, long price) {
        JsonObject k = find(KITS, kit), g = waiting(player).deepCopy();
        g.addProperty("kitId", kit);
        g.addProperty("kitName", str(k, "name"));
        g.add("kitItems", k.get("items").deepCopy());
        g.addProperty("kitPrice", price);
        g.addProperty("kitCurrency", "pieces");
        g.addProperty("kitBoughtMs", ++stamp);
        GEAR.put(player, g);
    }
}
