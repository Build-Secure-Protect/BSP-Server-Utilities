package com.mrgregles.bsp_server_utilities.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The staff web panel's RAID KITS page and a player's waiting raid gear, the game server's part (SU-189; owner decisions
 * D896 to D898, D903, D905, D913), through BSP-Core's {@code BspRaidKits} staff tools ({@code VERSION} 2, BSP-Core
 * 1.31.0). Raid kits, extraction packs and the base slots are the network's, so any server with BSP-Core 1.31.0 answers
 * for all of them, as the KITS tab's kits (D863).
 * <ul>
 * <li>Reads, for every rank: {@code raidkit_list} (every kit and pack whole, and the settings) and
 * {@code raidkit_waiting} (a player's waiting kit and pack, online or not, on any server).</li>
 * <li>Changes, for Admins and Owners: {@code raidkit_create}, {@code raidkit_set}, {@code raidkit_items},
 * {@code raidkit_icon}, {@code raidkit_enable}, {@code raidkit_delete}; {@code raidpack_create}, {@code raidpack_set},
 * {@code raidpack_enable}, {@code raidpack_delete}; {@code raidkit_base_slots}; and on a player's gear
 * {@code raidkit_cancel} (with or without a refund, D913) and {@code raidkit_give}. Every change names the stamp the page
 * read; BSP-Core refuses a stale one, which goes back with {@code stale} and the kit, pack, settings or gear as it is
 * now. A kit's items are the KITS tab's rows ({@code item}, {@code count}, {@code nbt}), and a refused item is named by
 * its row.</li>
 * </ul>
 * BSP-Core's refusal keys become sentences here. Every change is an Action Log entry of kind {@code raid_kit} by
 * "&lt;name&gt; (panel)" (D903). Actions arrive on the server thread, as BSP-Core requires. Documented in docs/API.md.
 */
public final class WebRaidKits {
    static final String NOT_HERE = "Raid kits on the panel need BSP-Core 1.31.0 or newer on this server.";
    private static final List<String> READS = List.of("raidkit_list", "raidkit_waiting");
    private static final List<String> CHANGES = List.of("raidkit_create", "raidkit_set", "raidkit_items", "raidkit_icon", "raidkit_enable", "raidkit_delete",
            "raidpack_create", "raidpack_set", "raidpack_enable", "raidpack_delete", "raidkit_base_slots", "raidkit_cancel", "raidkit_give");
    /** What a refused raid kit item broke. */
    static final String ITEM_RULES = "an item this server does not know, more than a stack, data too long or too deep, Shatter Coins, store credit, a totem, gear from a raid kit, or an InventorySync placeholder.";

    private WebRaidKits() {
    }

    /** The answer to a raid kit action, or null when {@code action} is not one. */
    @Nullable
    static WebActions.Answer handle(MinecraftServer server, String action, JsonObject a, String id, String by) {
        boolean read = READS.contains(action);
        if (!read && !CHANGES.contains(action)) {
            return null;
        }
        if (BspCore.raidKitsVersion() < 2) {
            return WebKits.no(id, NOT_HERE);
        }
        String rank = WebKits.str(a, "rank");
        if (!read && !rank.equals("ADMIN") && !rank.equals("OWNER")) {
            return WebKits.no(id, WebActions.ADMINS_ONLY); // D895, D896, checked here too
        }
        try {
            return Live.handle(server, action, a, id, by);
        } catch (RuntimeException | LinkageError e) { // a LinkageError: a BSP-Core whose api changed under this build
            BSPServerUtilities.LOGGER.warn("A raid kit action from the staff panel failed: {}", e.toString());
            return WebKits.no(id, "It could not be done here (" + e.getClass().getSimpleName() + "). It may or may not have been made: read the raid kits again before trying again.");
        }
    }

    /** BSP-Core's refusal keys as sentences for staff. {@code pack}: about a pack; {@code max}: the limit a key names. */
    static String said(String key, boolean pack, int max, int minSlots, int maxSlots) {
        String thing = pack ? "pack" : "raid kit";
        return switch (key) {
            case "stale" -> "It was changed in game since you read it: here it is as it is now.";
            case "no_kit" -> "There is no such raid kit now: it may have been deleted.";
            case "no_pack" -> "There is no such pack now: it may have been deleted.";
            case "bad_id" -> "An id is 2 to 24 lower-case letters, digits and _.";
            case "taken" -> "There is already a raid kit or pack with that id: choose another.";
            case "bad_field" -> "That cannot be changed on a " + thing + ".";
            case "bad_value" -> pack ? "That value does not fit: a name is 1 to 24 characters, slots are " + minSlots + " to " + maxSlots + ", and a price is a whole number from 0."
                    : "That value does not fit: a name is 1 to 24 characters, a description up to 80, a price a whole number from 0 (in coins at most 2,147,483,647), and the currency pieces or coins.";
            case "bad_item" -> "An item was refused: " + ITEM_RULES;
            case "too_many_items" -> "A raid kit holds at most " + max + " stacks.";
            case "no_items" -> "A raid kit needs items before it is switched on or given.";
            case "missing_items" -> "This raid kit holds items from a mod this server does not have: change or give it on a server that has the mod (it can still be deleted here).";
            case "too_large" -> "The raid kit is too large to save: take out an item with a lot of data.";
            case "too_many_kits" -> "There are " + max + " raid kits already, the most there can be.";
            case "too_many_packs" -> "There are " + max + " packs already, the most there can be.";
            case "nothing" -> "Nothing of that kind is waiting for them now.";
            case "busy" -> "They are buying or cancelling right now: try again in a moment.";
            case "loading" -> "They have just joined this server and their gear is not read yet: try again in a moment.";
            case "network" -> "The network's database could not be read: try again in a moment.";
            default -> "BSP-Core refused it (" + key + ").";
        };
    }

    private static String money(long amount, String currency) {
        return amount + (currency.equals("coins") ? " in coins (copper units)" : amount == 1 ? " piece" : " pieces");
    }

    // ------------------------------------------------------------------ BSP-Core's own types, loaded only with BspRaidKits VERSION 2

    private static final class Live {
        private Live() {
        }

        static WebActions.Answer handle(MinecraftServer server, String action, JsonObject a, String id, String by) {
            return switch (action) {
                case "raidkit_list" -> WebKits.yes(id, "raid kits", list(server));
                case "raidkit_waiting" -> waiting(server, a, id);
                case "raidkit_base_slots" -> baseSlots(server, a, id, by);
                case "raidkit_cancel", "raidkit_give" -> gear(server, action, a, id, by);
                default -> action.startsWith("raidpack_") ? pack(server, action, a, id, by) : kit(server, action, a, id, by);
            };
        }

        private static com.mrgregles.bsp_core.api.BspRaidKits.Settings settings(MinecraftServer server) {
            return com.mrgregles.bsp_core.api.BspRaidKits.settings(server);
        }

        static JsonObject list(MinecraftServer server) {
            JsonArray kits = new JsonArray(), packs = new JsonArray();
            com.mrgregles.bsp_core.api.BspRaidKits.kitDetails(server).forEach(k -> kits.add(WebKits.GSON.toJsonTree(k)));
            com.mrgregles.bsp_core.api.BspRaidKits.packDetails(server).forEach(p -> packs.add(WebKits.GSON.toJsonTree(p)));
            JsonObject out = new JsonObject();
            out.addProperty("version", BspCore.raidKitsVersion());
            out.add("kits", kits);
            out.add("packs", packs);
            out.add("settings", WebKits.GSON.toJsonTree(settings(server)));
            return out;
        }

        // -------------------------------------------------------------- kits

        private static WebActions.Answer kit(MinecraftServer server, String action, JsonObject a, String id, String by) {
            String kit = WebKits.str(a, "kit");
            long edited = WebKits.whole(a, "edited");
            if (!action.equals("raidkit_create") && edited < 0) {
                return WebKits.no(id, "Read the raid kit again first.");
            }
            com.mrgregles.bsp_core.api.BspRaidKits.Answer r;
            String what;
            List<com.mrgregles.bsp_core.api.BspKits.ItemRow> sent = null;
            switch (action) {
                case "raidkit_create" -> {
                    r = com.mrgregles.bsp_core.api.BspRaidKits.createKit(server, kit, WebKits.str(a, "name"), by);
                    what = "made raid kit " + WebKits.shortly(a.get("kit")) + ", off";
                }
                case "raidkit_set" -> {
                    String field = WebKits.str(a, "field");
                    String text = WebKits.valueText(field, a.get("value"));
                    if (text == null) {
                        return WebKits.no(id, said("bad_value", false, 0, 0, 0));
                    }
                    r = com.mrgregles.bsp_core.api.BspRaidKits.setKit(server, kit, field, text, edited, by);
                    what = "changed " + WebKits.shortly(a.get("field")) + " of raid kit " + WebKits.shortly(a.get("kit")) + " to " + WebKits.shortly(a.get("value"));
                }
                case "raidkit_items" -> {
                    JsonElement items = a.get("items");
                    int bad = badRow(items);
                    List<com.mrgregles.bsp_core.api.BspKits.ItemRow> rows = bad >= 0 ? null : itemRows(items);
                    if (rows == null) {
                        if (bad >= 0) { // the mod's own check names the row as BSP-Core does
                            JsonObject d = new JsonObject();
                            d.addProperty("kit", kit);
                            d.addProperty("row", bad);
                            JsonElement e = items.getAsJsonArray().get(bad);
                            return WebKits.no(id, "Slot " + (bad + 1) + " (" + WebKits.itemName(e.isJsonObject() ? WebKits.str(e.getAsJsonObject(), "item") : "")
                                    + ") was refused: each stack needs an item id, a count of at least 1 and its data as text.", d);
                        }
                        return WebKits.no(id, "The items, please: a list of stacks, each an item id, a count and its data as text.");
                    }
                    sent = rows;
                    r = com.mrgregles.bsp_core.api.BspRaidKits.setKitItems(server, kit, rows, edited, by);
                    what = "set the items of raid kit " + WebKits.shortly(a.get("kit")) + " (" + rows.size() + (rows.size() == 1 ? " stack)" : " stacks)");
                }
                case "raidkit_icon" -> {
                    if (!a.has("icon")) {
                        return WebKits.no(id, "The icon, please (null for the first item)."); // never cleared by a missing field
                    }
                    JsonElement icon = a.get("icon");
                    if (!icon.isJsonNull() && !icon.isJsonObject() || icon.isJsonObject() && icon.getAsJsonObject().has("nbt") && !WebKits.isText(icon.getAsJsonObject().get("nbt"))) {
                        JsonObject d = new JsonObject();
                        d.addProperty("kit", kit);
                        d.addProperty("row", -1);
                        return WebKits.no(id, "The icon was refused: an icon is an item id and its data as text.", d);
                    }
                    if (icon.isJsonObject() && WebKits.str(icon.getAsJsonObject(), "item").isEmpty()) { // only null clears it (audit)
                        JsonObject d = new JsonObject();
                        d.addProperty("kit", kit);
                        d.addProperty("row", -1);
                        return WebKits.no(id, "The icon was refused: an icon is an item id and its data as text.", d);
                    }
                    com.mrgregles.bsp_core.api.BspKits.ItemRow row = null;
                    if (icon.isJsonObject() && !WebKits.str(icon.getAsJsonObject(), "item").isEmpty()) {
                        row = new com.mrgregles.bsp_core.api.BspKits.ItemRow(WebKits.str(icon.getAsJsonObject(), "item"), 1, WebKits.str(icon.getAsJsonObject(), "nbt"));
                    }
                    r = com.mrgregles.bsp_core.api.BspRaidKits.setKitIcon(server, kit, row, edited, by);
                    what = "set the icon of raid kit " + WebKits.shortly(a.get("kit")) + " to " + (row == null ? "its first item" : WebKits.shortly(icon.getAsJsonObject().get("item")));
                }
                case "raidkit_enable" -> {
                    Boolean on = bool(a, "on");
                    if (on == null) {
                        return WebKits.no(id, "On or off, please.");
                    }
                    r = com.mrgregles.bsp_core.api.BspRaidKits.setKitEnabled(server, kit, on, edited, by);
                    what = "turned raid kit " + WebKits.shortly(a.get("kit")) + (on ? " on" : " off");
                }
                case "raidkit_delete" -> {
                    r = com.mrgregles.bsp_core.api.BspRaidKits.deleteKit(server, kit, edited, by);
                    what = "deleted raid kit " + WebKits.shortly(a.get("kit"));
                }
                default -> {
                    return WebKits.no(id, "This server does not know that raid kit action; is it on the same version as the panel?");
                }
            }
            String now = r.id() == null || r.id().isEmpty() ? kit.toLowerCase(Locale.ROOT) : r.id();
            JsonObject d = new JsonObject();
            d.addProperty("kit", now);
            d.addProperty("edited", r.edited());
            var detail = com.mrgregles.bsp_core.api.BspRaidKits.kitDetail(server, now); // as it is now: a stale page shows this
            d.add("now", detail.isPresent() ? WebKits.GSON.toJsonTree(detail.get()) : com.google.gson.JsonNull.INSTANCE);
            if (!r.ok()) {
                if (r.key().equals("stale")) {
                    d.addProperty("stale", true);
                }
                if (r.key().equals("bad_item")) {
                    int row = r.row(); // from 0 in slot order, -1 the icon
                    d.addProperty("row", row);
                    String item = row < 0 ? "" : sent != null ? (row < sent.size() ? sent.get(row).item() : "")
                            : detail.isPresent() && row < detail.get().items().size() ? detail.get().items().get(row).item() : "";
                    return WebKits.no(id, row < 0 ? "The icon was refused: " + ITEM_RULES : "Slot " + (row + 1) + " (" + WebKits.itemName(item) + ") was refused: " + ITEM_RULES, d);
                }
                var s = settings(server);
                return WebKits.no(id, said(r.key(), false, r.key().equals("too_many_kits") ? s.maxKits() : s.maxItems(), 0, 0), d);
            }
            WebKits.log(server, by, LogEntry.RAID_KIT, what);
            return WebKits.yes(id, switch (r.key()) {
                case "created" -> "Made, off and empty.";
                case "deleted" -> "Deleted. Gear already bought with it still waits.";
                default -> "Saved.";
            }, d);
        }

        // -------------------------------------------------------------- packs

        private static WebActions.Answer pack(MinecraftServer server, String action, JsonObject a, String id, String by) {
            String pack = WebKits.str(a, "pack");
            long edited = WebKits.whole(a, "edited");
            if (!action.equals("raidpack_create") && edited < 0) {
                return WebKits.no(id, "Read the pack again first.");
            }
            var s = settings(server);
            com.mrgregles.bsp_core.api.BspRaidKits.Answer r;
            String what;
            switch (action) {
                case "raidpack_create" -> {
                    r = com.mrgregles.bsp_core.api.BspRaidKits.createPack(server, pack, WebKits.str(a, "name"), by);
                    what = "made pack " + WebKits.shortly(a.get("pack")) + ", off";
                }
                case "raidpack_set" -> {
                    String field = WebKits.str(a, "field");
                    String text = WebKits.valueText(field, a.get("value"));
                    if (text == null) {
                        return WebKits.no(id, said("bad_value", true, 0, s.minPackSlots(), s.maxPackSlots()));
                    }
                    r = com.mrgregles.bsp_core.api.BspRaidKits.setPack(server, pack, field, text, edited, by);
                    what = "changed " + WebKits.shortly(a.get("field")) + " of pack " + WebKits.shortly(a.get("pack")) + " to " + WebKits.shortly(a.get("value"));
                }
                case "raidpack_enable" -> {
                    Boolean on = bool(a, "on");
                    if (on == null) {
                        return WebKits.no(id, "On or off, please.");
                    }
                    r = com.mrgregles.bsp_core.api.BspRaidKits.setPackEnabled(server, pack, on, edited, by);
                    what = "turned pack " + WebKits.shortly(a.get("pack")) + (on ? " on" : " off");
                }
                case "raidpack_delete" -> {
                    r = com.mrgregles.bsp_core.api.BspRaidKits.deletePack(server, pack, edited, by);
                    what = "deleted pack " + WebKits.shortly(a.get("pack"));
                }
                default -> {
                    return WebKits.no(id, "This server does not know that pack action; is it on the same version as the panel?");
                }
            }
            String now = r.id() == null || r.id().isEmpty() ? pack.toLowerCase(Locale.ROOT) : r.id();
            JsonObject d = new JsonObject();
            d.addProperty("pack", now);
            d.addProperty("edited", r.edited());
            var detail = com.mrgregles.bsp_core.api.BspRaidKits.packDetail(server, now);
            d.add("now", detail.isPresent() ? WebKits.GSON.toJsonTree(detail.get()) : com.google.gson.JsonNull.INSTANCE);
            if (!r.ok()) {
                if (r.key().equals("stale")) {
                    d.addProperty("stale", true);
                }
                return WebKits.no(id, said(r.key(), true, s.maxPacks(), s.minPackSlots(), s.maxPackSlots()), d);
            }
            WebKits.log(server, by, LogEntry.RAID_KIT, what);
            return WebKits.yes(id, switch (r.key()) {
                case "created" -> "Made, off, with 27 slots.";
                case "deleted" -> "Deleted. Packs already bought still wait.";
                default -> "Saved.";
            }, d);
        }

        // -------------------------------------------------------------- the base slots

        private static WebActions.Answer baseSlots(MinecraftServer server, JsonObject a, String id, String by) {
            long slots = WebKits.whole(a, "slots"), edited = WebKits.whole(a, "edited");
            if (edited < 0) {
                return WebKits.no(id, "Read the raid kits again first.");
            }
            if (slots < -1 || slots > 64) {
                return WebKits.no(id, "Base slots are 0 to 64, or -1 for each server's own config.");
            }
            var r = com.mrgregles.bsp_core.api.BspRaidKits.setBaseSlots(server, (int) slots, edited, by);
            JsonObject d = new JsonObject();
            d.addProperty("edited", r.edited());
            d.add("settings", WebKits.GSON.toJsonTree(settings(server)));
            if (!r.ok()) {
                if (r.key().equals("stale")) {
                    d.addProperty("stale", true);
                }
                return WebKits.no(id, r.key().equals("bad_value") ? "Base slots are 0 to 64, or -1 for each server's own config." : said(r.key(), false, 0, 0, 0), d);
            }
            WebKits.log(server, by, LogEntry.RAID_KIT, slots < 0 ? "put the raid base slots back on each server's config" : "set the raid base slots to " + slots);
            return WebKits.yes(id, slots < 0 ? "Saved: each server uses its own config." : "Saved: " + slots + " for the whole network.", d);
        }

        // -------------------------------------------------------------- a player's gear

        private static JsonObject waitingData(UUID player, com.mrgregles.bsp_core.api.BspRaidKits.Waiting w, Boolean fresh) {
            JsonObject data = new JsonObject();
            data.addProperty("player", player.toString());
            data.add("waiting", WebKits.GSON.toJsonTree(w == null ? com.mrgregles.bsp_core.api.BspRaidKits.Waiting.NONE : w));
            data.addProperty("fresh", fresh != null && fresh);
            return data;
        }

        private static WebActions.Answer waiting(MinecraftServer server, JsonObject a, String id) {
            UUID player = WebKits.uuid(a, "player");
            if (player == null) {
                return WebKits.no(id, "There is no such player.");
            }
            CompletableFuture<WebActions.Answer> later = new CompletableFuture<>();
            com.mrgregles.bsp_core.api.BspRaidKits.waitingOf(server, player, (w, fresh) -> {
                try { // called back on the server thread; a failure here must still answer the panel
                    later.complete(WebKits.yes(id, "gear", waitingData(player, w, fresh)));
                } catch (RuntimeException | LinkageError e) {
                    BSPServerUtilities.LOGGER.warn("A player's raid gear could not be put for the staff panel: {}", e.toString());
                    later.complete(WebKits.no(id, "The player's raid gear could not be read here: try again in a moment."));
                }
            });
            return new WebActions.Answer(id, true, "", null, later);
        }

        private static WebActions.Answer gear(MinecraftServer server, String action, JsonObject a, String id, String by) {
            UUID player = WebKits.uuid(a, "player");
            if (player == null) {
                return WebKits.no(id, "There is no such player.");
            }
            String p = WebKits.str(a, "part");
            if (!p.equals("kit") && !p.equals("pack")) {
                return WebKits.no(id, "A kit or a pack, please.");
            }
            boolean isPack = p.equals("pack");
            var part = isPack ? com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.PACK : com.mrgregles.bsp_core.api.event.RaidKitEvent.Part.KIT;
            long boughtMs = WebKits.whole(a, "boughtMs");
            if (boughtMs < 0) {
                return WebKits.no(id, "Read the player's raid gear again first.");
            }
            String name = WebKits.str(a, "name").isEmpty() ? player.toString() : WebKits.shortly(a.get("name"));
            boolean give = action.equals("raidkit_give");
            String gift = WebKits.str(a, "gift"); // not "id": that is the action's own
            Boolean refund = give ? Boolean.FALSE : bool(a, "refund");
            if (give && gift.isEmpty()) {
                return WebKits.no(id, "Name the " + (isPack ? "pack" : "raid kit") + " to give.");
            }
            if (refund == null) {
                return WebKits.no(id, "With a refund or without, please."); // D913: never guessed
            }
            CompletableFuture<WebActions.Answer> later = new CompletableFuture<>();
            java.util.function.Consumer<com.mrgregles.bsp_core.api.BspRaidKits.Answer> then = r -> {
                try {
                    String message;
                    if (r.ok()) {
                        String paid = r.refunded() > 0 ? money(r.refunded(), r.refundCurrency()) : "";
                        if (give) {
                            message = "Given: it waits for their next raid." + (paid.isEmpty() ? "" : " The one that was waiting was paid back: " + paid + ".");
                            WebKits.log(server, by, LogEntry.RAID_KIT, "gave " + (isPack ? "pack " : "raid kit ") + WebKits.shortly(a.get("gift")) + " to " + name
                                    + (paid.isEmpty() ? "" : " (the one waiting paid back: " + paid + ")"));
                        } else {
                            message = paid.isEmpty() ? "Cancelled. Nothing was paid back." : "Cancelled and paid back: " + paid + ".";
                            WebKits.log(server, by, LogEntry.RAID_KIT, "cancelled the waiting " + (isPack ? "pack " : "raid kit ") + r.id() + " of " + name
                                    + (paid.isEmpty() ? ", no refund" : ", paid back " + paid));
                        }
                    } else {
                        var s = settings(server);
                        message = r.key().equals("stale") ? "Their gear changed since you read it: here it is as it is now." : said(r.key(), isPack, s.maxItems(), s.minPackSlots(), s.maxPackSlots());
                    }
                    // the gear as it is after it, whatever came of it
                    com.mrgregles.bsp_core.api.BspRaidKits.waitingOf(server, player, (w, fresh) -> {
                        try { // called back later on a network: a failure here must still answer the panel (audit)
                            JsonObject d = waitingData(player, w, fresh);
                            d.addProperty("part", p);
                            d.addProperty("id", r.id() == null ? "" : r.id());
                            d.addProperty("refunded", r.refunded());
                            d.addProperty("refundCurrency", r.refundCurrency() == null ? "" : r.refundCurrency());
                            if (!r.ok() && r.key().equals("stale")) {
                                d.addProperty("stale", true);
                            }
                            later.complete(new WebActions.Answer(id, r.ok(), message, d, null));
                        } catch (RuntimeException | LinkageError e) {
                            BSPServerUtilities.LOGGER.warn("A raid gear answer could not be put for the staff panel: {}", e.toString());
                            later.complete(new WebActions.Answer(id, r.ok(), message + " Their gear could not be read again: refresh.", null, null));
                        }
                    });
                } catch (RuntimeException | LinkageError e) {
                    BSPServerUtilities.LOGGER.warn("A raid gear answer could not be put for the staff panel: {}", e.toString());
                    later.complete(WebKits.no(id, "It may or may not have been done: read the player's raid gear again before trying again."));
                }
            };
            if (give) {
                com.mrgregles.bsp_core.api.BspRaidKits.give(server, player, part, gift, boughtMs, by, then);
            } else {
                com.mrgregles.bsp_core.api.BspRaidKits.cancel(server, player, part, boughtMs, refund, by, then);
            }
            return new WebActions.Answer(id, true, "", null, later);
        }

        // -------------------------------------------------------------- reading the panel's fields

        @Nullable
        private static Boolean bool(JsonObject a, String k) {
            return a.has(k) && a.get(k).isJsonPrimitive() && a.get(k).getAsJsonPrimitive().isBoolean() ? a.get(k).getAsBoolean() : null;
        }

        /** The first entry that is not an item, a count and data as text, or -1 (also when the list itself is not one). */
        private static int badRow(@Nullable JsonElement items) {
            if (items == null || !items.isJsonArray()) {
                return -1;
            }
            JsonArray list = items.getAsJsonArray();
            for (int i = 0; i < list.size(); i++) {
                JsonArray one = new JsonArray();
                one.add(list.get(i));
                if (itemRows(one) == null) {
                    return i;
                }
            }
            return -1;
        }

        /** The panel's item rows as BSP-Core's (the KITS tab's), or null when one is not an item, a count and data. */
        @Nullable
        private static List<com.mrgregles.bsp_core.api.BspKits.ItemRow> itemRows(@Nullable JsonElement items) {
            if (items == null || !items.isJsonArray()) {
                return null;
            }
            List<com.mrgregles.bsp_core.api.BspKits.ItemRow> out = new ArrayList<>();
            for (JsonElement e : items.getAsJsonArray()) {
                if (!e.isJsonObject()) {
                    return null;
                }
                JsonObject o = e.getAsJsonObject();
                long count = WebKits.whole(o, "count");
                if (WebKits.str(o, "item").isEmpty() || count < 1 || count > Integer.MAX_VALUE // a stack's own limit is BSP-Core's to check
                        || o.has("nbt") && !WebKits.isText(o.get("nbt"))) { // data that is not text is refused, never dropped
                    return null;
                }
                out.add(new com.mrgregles.bsp_core.api.BspKits.ItemRow(WebKits.str(o, "item"), (int) count, WebKits.str(o, "nbt")));
            }
            return out;
        }
    }
}
