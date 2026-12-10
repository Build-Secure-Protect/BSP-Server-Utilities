package com.mrgregles.bsp_staff_panel.arenas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.act.Actions;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.feed.Feed;
import com.mrgregles.bsp_staff_panel.store.Account;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * RAID KITS and a player's RAIDS section (SU-193; D896 to D898, D912, D913), through the game servers'
 * {@code raidkit_*}, {@code raidpack_*} and {@code arena_stash*} actions (the mod's side is SU-188 and SU-189,
 * {@code docs/API.md} "Arenas").
 * <ul>
 * <li>Raid kits, extraction packs and the base slots are one record for the network: read from, and changed through, one
 * live server whose BSP-Core has the staff tools ({@code rkV} 2), the busiest first; the list is kept {@link #FRESH_MS}
 * and dropped when any server's {@code rkAt} moves or the panel changes something.</li>
 * <li>A player's waiting gear follows them across the network (asked of the server they are on when it can answer, else
 * the answering one); their stash and raid record are each server's own, so every server that reads its arenas is asked.</li>
 * <li>Every rank reads; every change is for Admins and Owners (D896), checked here before anything is signed, with the
 * stamp the page read, and is a line for the panel's log.</li>
 * </ul>
 */
public final class RaidKitDesk {
    public static final long FRESH_MS = 60_000L;
    public static final String NO_SERVER = "No game server with BSP-Core 1.31.0 is sending to the panel right now: raid kits cannot be read.";
    public static final String ADMINS = "Raid kits, packs and players' raid gear are changed by Admins and Owners.";
    static final Pattern ID = Pattern.compile("[a-z0-9_]{2,24}");
    static final Pattern ITEM = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");
    static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    static final Pattern PLAYER = Pattern.compile("[A-Za-z0-9_.*]{1,17}");
    public static final int MAX_ITEMS = 64, SNBT_MAX = 32_768, UNDO_SNBT_MAX = 1_048_576, COUNT_MAX = 6_400;
    static final Set<String> KIT_OPS = Set.of("create", "set", "items", "icon", "enable", "delete"), PACK_OPS = Set.of("create", "set", "enable", "delete");
    static final Set<String> KIT_FIELDS = Set.of("name", "description", "price", "currency"), PACK_FIELDS = Set.of("name", "slots", "price");

    private record Read(long at, String server, JsonObject data) {
    }

    private final Feed feed;
    private final Supplier<Actions> actions;
    private final LongSupplier clock;
    private volatile Read list;
    private final Map<String, Long> seen = new ConcurrentHashMap<>();

    public RaidKitDesk(Feed feed, Supplier<Actions> actions, LongSupplier clock) {
        this.feed = feed;
        this.actions = actions;
        this.clock = clock;
        feed.onChange(() -> {
            for (String s : feed.live()) {
                long at = feed.rkAt(s);
                Long was = at < 0 ? null : seen.put(s, at);
                if (was != null && was != at) {
                    list = null; // a kit, a pack or the base slots changed somewhere
                }
            }
        });
    }

    /** The server that answers for the network's raid kits: one with the staff tools, the busiest first; null when none. */
    private String answering() {
        List<String> able = feed.liveWithRaidKits();
        return able.isEmpty() ? null : able.get(0);
    }

    // ------------------------------------------------------------------ reads (every rank)

    /** Every raid kit and pack whole, and the settings: {@code server} (which answered), {@code kits}, {@code packs}, {@code settings}, {@code version}. */
    public JsonObject list(Account me, boolean refresh) {
        long now = clock.getAsLong();
        Read r = list;
        if (refresh || r == null || now - r.at > FRESH_MS) {
            String to = answering();
            Actions act = actions.get();
            if (to == null || act == null) {
                return refused(NO_SERVER);
            }
            Actions.Answer a = act.read(to, me.mcName, me.rank.name(), action("raidkit_list"));
            if (!a.ok() || a.data() == null || !a.data().isJsonObject()) {
                return refused(a.ok() ? "That server's answer could not be read." : a.message());
            }
            r = new Read(now, to, a.data().getAsJsonObject());
            list = r;
        }
        JsonObject out = r.data.deepCopy();
        out.addProperty("ok", true);
        out.addProperty("server", r.server);
        out.addProperty("now", now);
        return out;
    }

    /**
     * A player's RAIDS section (D898): {@code waiting} (their kit and pack, with {@code fresh}), and {@code stashes}: each
     * live server that reads its arenas with their {@code stacks} and {@code record} there, or its {@code error};
     * {@code ctl} says whether that server's stash may be changed (D905).
     */
    public JsonObject player(Account me, String player) {
        if (player == null || !UUID.matcher(player).matches()) {
            return refused("That is not a player.");
        }
        Actions act = actions.get();
        String to = answering();
        if (act == null || (to == null && feed.liveWithArenas().isEmpty())) {
            return refused(NO_SERVER);
        }
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("player", player);
        out.addProperty("now", clock.getAsLong());
        JsonObject on = feed.player(player);
        if (to != null) {
            String ask = on != null && feed.liveWithRaidKits().contains(str(on, "server")) ? str(on, "server") : to; // the server they are on holds their gear
            JsonObject f = action("raidkit_waiting");
            f.addProperty("player", player);
            Actions.Answer a = act.read(ask, me.mcName, me.rank.name(), f, Actions.LONG_WAIT_SECONDS);
            if (a.ok() && a.data() != null && a.data().isJsonObject()) {
                out.add("waiting", a.data().getAsJsonObject().get("waiting"));
                out.add("fresh", a.data().getAsJsonObject().get("fresh"));
                out.addProperty("gearFrom", ask);
            } else {
                out.addProperty("gearError", a.ok() ? "That server's answer could not be read." : a.message());
            }
        } else {
            out.addProperty("gearError", NO_SERVER);
        }
        JsonArray stashes = new JsonArray();
        List<String> servers = feed.liveWithArenas();
        if (!servers.isEmpty()) {
            JsonObject f = action("arena_stash");
            f.addProperty("player", player);
            act.readAll(servers, me.mcName, me.rank.name(), f).forEach((s, a) -> {
                JsonObject o = new JsonObject();
                o.addProperty("server", s);
                JsonObject sum = feed.arenas(s);
                o.addProperty("ctl", sum != null && sum.get("ctl").getAsBoolean());
                if (a.ok() && a.data() != null && a.data().isJsonObject()) {
                    o.add("stacks", a.data().getAsJsonObject().get("stacks"));
                    o.add("record", a.data().getAsJsonObject().get("record"));
                } else {
                    o.addProperty("error", a.ok() ? "That server's answer could not be read." : a.message());
                }
                stashes.add(o);
            });
        }
        out.add("stashes", stashes);
        return out;
    }

    // ------------------------------------------------------------------ changes (Admins and Owners, D896)

    private JsonObject cannot(Account me) {
        return me.rank.atLeast(Rank.ADMIN) ? (answering() == null ? refused(NO_SERVER) : null) : refused(ADMINS);
    }

    /** A raid kit ({@code op}: create, set, items, icon, enable, delete; {@code id}; and that change's fields with {@code edited}). */
    public JsonObject kit(Account me, JsonObject b) {
        return thing(me, b, false);
    }

    /** An extraction pack ({@code op}: create, set, enable, delete). */
    public JsonObject pack(Account me, JsonObject b) {
        return thing(me, b, true);
    }

    private JsonObject thing(Account me, JsonObject b, boolean pack) {
        String op = str(b, "op"), id = str(b, "id"), word = pack ? "pack" : "raid kit";
        String tried = "tried to change " + word + " " + (ID.matcher(id).matches() ? id : "?");
        JsonObject no = cannot(me);
        if (no == null && (!(pack ? PACK_OPS : KIT_OPS).contains(op) || !ID.matcher(id).matches())) {
            no = refused(ID.matcher(id).matches() ? "Not a change the panel understands." : "An id is 2 to 24 lower-case letters, digits and _.");
        }
        long edited = whole(b.get("edited"));
        if (no == null && !op.equals("create") && edited < 0) {
            no = refused("Read the raid kits again first.");
        }
        JsonObject f = action((pack ? "raidpack_" : "raidkit_") + op);
        f.addProperty(pack ? "pack" : "kit", id);
        if (!op.equals("create")) {
            f.addProperty("edited", edited);
        }
        String did = "changed " + word + " " + id;
        if (no == null) {
            switch (op) {
                case "create" -> {
                    String name = ArenaDesk.clean(str(b, "name"), 24);
                    if (name.isEmpty()) {
                        no = refused("A name of 1 to 24 characters, please.");
                    }
                    f.addProperty("name", name);
                    did = "made " + word + " " + id + ", off";
                }
                case "set" -> {
                    String field = str(b, "field");
                    JsonElement v = b.get("value");
                    if (!(pack ? PACK_FIELDS : KIT_FIELDS).contains(field) || v == null || !v.isJsonPrimitive()) {
                        no = refused("That is not a setting of a " + word + ".");
                    } else {
                        f.addProperty("field", field);
                        if (v.getAsJsonPrimitive().isNumber()) {
                            if (whole(v) < 0 || whole(v) > 1_000_000_000_000L) {
                                return logged(refused("A whole number from 0, please."), tried);
                            }
                            f.addProperty("value", whole(v));
                        } else {
                            f.addProperty("value", ArenaDesk.clean(v.getAsString(), 80));
                        }
                        did = "changed the " + field + " of " + word + " " + id;
                    }
                }
                case "items" -> {
                    JsonArray rows = rows(b.get("items"));
                    if (rows == null) {
                        no = refused("Each stack needs an item id, a count of at least 1 and its data as text; at most " + MAX_ITEMS + " stacks.");
                    } else {
                        f.add("items", rows);
                        did = "set the items of raid kit " + id + " (" + rows.size() + (rows.size() == 1 ? " stack)" : " stacks)");
                    }
                }
                case "icon" -> {
                    if (!b.has("icon") || !(b.get("icon").isJsonNull() || row(b.get("icon"), true) != null)) {
                        no = refused("The icon, please: an item, or none for the first item.");
                    } else {
                        f.add("icon", b.get("icon").isJsonNull() ? b.get("icon") : row(b.get("icon"), true));
                        did = "set the icon of raid kit " + id;
                    }
                }
                case "enable" -> {
                    if (!b.has("on") || !b.get("on").isJsonPrimitive() || !b.get("on").getAsJsonPrimitive().isBoolean()) {
                        no = refused("On or off, please.");
                    } else {
                        f.add("on", b.get("on"));
                        did = "turned " + word + " " + id + (b.get("on").getAsBoolean() ? " on" : " off");
                    }
                }
                default -> did = "deleted " + word + " " + id;
            }
        }
        return no != null ? logged(no, tried) : logged(send(me, answering(), f), did);
    }

    /** The base slots for the whole network ({@code slots} 0 to 64, or -1 for each server's own config; {@code edited}, the settings' stamp). */
    public JsonObject baseSlots(Account me, JsonObject b) {
        JsonObject no = cannot(me);
        long slots = whole(b.get("slots")), edited = whole(b.get("edited"));
        if (no == null && (slots < -1 || slots > 64 || edited < 0)) {
            no = refused(edited < 0 ? "Read the raid kits again first." : "Base slots are 0 to 64, or each server's own config.");
        }
        if (no != null) {
            return logged(no, "tried to set the raid base slots");
        }
        JsonObject f = action("raidkit_base_slots");
        f.addProperty("slots", slots);
        f.addProperty("edited", edited);
        return logged(send(me, answering(), f), slots < 0 ? "put the raid base slots back on each server's config" : "set the raid base slots to " + slots);
    }

    /**
     * A player's waiting gear: {@code op} cancel ({@code part} kit or pack, {@code boughtMs}, {@code refund} true or
     * false, which must be said, D913) or give ({@code part}, {@code gift}, {@code boughtMs}); {@code player}, {@code name}.
     */
    public JsonObject gear(Account me, JsonObject b) {
        String op = str(b, "op"), player = str(b, "player"), part = str(b, "part"), gift = str(b, "gift");
        String name = PLAYER.matcher(str(b, "name")).matches() ? str(b, "name") : "a player";
        boolean give = op.equals("give");
        String tried = "tried to " + (give ? "give " + name + " a " : "cancel " + name + "'s waiting ") + (part.equals("pack") ? "pack" : "raid kit");
        JsonObject no = cannot(me);
        if (no == null && (!UUID.matcher(player).matches() || !Set.of("kit", "pack").contains(part) || !Set.of("give", "cancel").contains(op) || whole(b.get("boughtMs")) < 0)) {
            no = refused(whole(b.get("boughtMs")) < 0 ? "Read the player's raid gear again first." : "Not a change the panel understands.");
        }
        boolean said = b.has("refund") && b.get("refund").isJsonPrimitive() && b.get("refund").getAsJsonPrimitive().isBoolean();
        if (no == null && (give ? !ID.matcher(gift).matches() : !said)) {
            no = refused(give ? "Choose the " + (part.equals("pack") ? "pack" : "raid kit") + " to give." : "With a refund or without, please.");
        }
        if (no != null) {
            return logged(no, tried);
        }
        JsonObject on = feed.player(player);
        String to = on != null && feed.liveWithRaidKits().contains(str(on, "server")) ? str(on, "server") : answering();
        JsonObject f = action(give ? "raidkit_give" : "raidkit_cancel");
        f.addProperty("player", player);
        f.addProperty("name", name);
        f.addProperty("part", part);
        f.addProperty("boughtMs", whole(b.get("boughtMs")));
        if (give) {
            f.addProperty("gift", gift);
        } else {
            f.add("refund", b.get("refund"));
        }
        return logged(send(me, to, f), give ? "gave " + name + " the " + (part.equals("pack") ? "pack " : "raid kit ") + gift
                : "cancelled " + name + "'s waiting " + (part.equals("pack") ? "pack" : "raid kit") + (b.get("refund").getAsBoolean() ? " with a refund" : " with no refund"));
    }

    /**
     * A player's stash on one server ({@code server}, {@code player}, {@code name}): {@code op} add ({@code item},
     * {@code count}, {@code snbt}, {@code undo}), remove ({@code index}, {@code hash}, {@code count}: the stack as shown) or clear.
     */
    public JsonObject stash(Account me, JsonObject b) {
        String op = str(b, "op"), player = str(b, "player"), server = str(b, "server");
        String name = PLAYER.matcher(str(b, "name")).matches() ? str(b, "name") : "a player";
        String to = feed.liveWithArenas().stream().filter(s -> s.equalsIgnoreCase(server)).findFirst().orElse(null);
        String tried = "tried to change " + name + "'s raid stash on " + ArenaDesk.safe(server);
        JsonObject no = me.rank.atLeast(Rank.ADMIN) ? null : refused(ADMINS);
        if (no == null && (!UUID.matcher(player).matches() || !Set.of("add", "remove", "clear").contains(op))) {
            no = refused("Not a change the panel understands.");
        }
        JsonObject sum = to == null ? null : feed.arenas(to);
        if (no == null && (sum == null || !sum.get("ctl").getAsBoolean())) {
            no = refused(to == null ? ArenaDesk.safe(server) + " is not sending to the panel now, or does not read its arenas." : ArenaDesk.OLD.formatted(to));
        }
        JsonObject f = action("arena_stash_" + op);
        f.addProperty("player", player);
        f.addProperty("name", name);
        String did = "cleared " + name + "'s raid stash on " + to;
        if (no == null && op.equals("add")) {
            boolean undo = b.has("undo") && b.get("undo").isJsonPrimitive() && b.get("undo").getAsJsonPrimitive().isBoolean() && b.get("undo").getAsBoolean();
            long count = whole(b.get("count"));
            String snbt = b.has("snbt") && b.get("snbt").isJsonPrimitive() ? b.get("snbt").getAsString() : "";
            if (!ITEM.matcher(str(b, "item")).matches() || count < 1 || count > COUNT_MAX || snbt.length() > (undo ? UNDO_SNBT_MAX : SNBT_MAX)) {
                no = refused("An item, a count from 1 to " + COUNT_MAX + " and its data, please.");
            }
            f.addProperty("item", str(b, "item"));
            f.addProperty("count", count);
            f.addProperty("snbt", snbt);
            f.addProperty("undo", undo);
            did = (undo ? "put back " : "gave back ") + count + " " + str(b, "item") + " into " + name + "'s raid stash on " + to;
        } else if (no == null && op.equals("remove")) {
            if (whole(b.get("index")) < 0 || whole(b.get("index")) > 100_000 || whole(b.get("count")) < 1 || whole(b.get("count")) > 100_000 || !str(b, "hash").matches("[0-9a-f]{12}")) {
                no = refused("Read the stash again first.");
            }
            f.addProperty("index", whole(b.get("index")));
            f.addProperty("count", whole(b.get("count")));
            f.addProperty("hash", str(b, "hash"));
            did = "removed stack " + (whole(b.get("index")) + 1) + " from " + name + "'s raid stash on " + to;
        }
        return no != null ? logged(no, tried) : logged(send(me, to, f), did);
    }

    // ------------------------------------------------------------------ small things

    /** A kit's rows as they may be sent, or null: at most {@link #MAX_ITEMS}, each an item id, a count and its data as text. */
    static JsonArray rows(JsonElement items) {
        if (items == null || !items.isJsonArray() || items.getAsJsonArray().size() > MAX_ITEMS) {
            return null;
        }
        JsonArray out = new JsonArray();
        for (JsonElement e : items.getAsJsonArray()) {
            JsonObject r = row(e, false);
            if (r == null) {
                return null;
            }
            out.add(r);
        }
        return out;
    }

    private static JsonObject row(JsonElement e, boolean icon) {
        if (e == null || !e.isJsonObject()) {
            return null;
        }
        JsonObject o = e.getAsJsonObject(), out = new JsonObject();
        String item = str(o, "item"), nbt = o.has("nbt") ? (o.get("nbt").isJsonPrimitive() && o.get("nbt").getAsJsonPrimitive().isString() ? o.get("nbt").getAsString() : null) : "";
        long count = icon ? 1 : whole(o.get("count"));
        if (!ITEM.matcher(item).matches() || nbt == null || nbt.length() > SNBT_MAX || count < 1 || count > 9_999) {
            return null;
        }
        out.addProperty("item", item);
        if (!icon) {
            out.addProperty("count", count);
        }
        out.addProperty("nbt", nbt);
        return out;
    }

    private JsonObject send(Account me, String server, JsonObject f) {
        Actions act = actions.get();
        if (act == null || server == null) {
            return refused(NO_SERVER);
        }
        Actions.Answer ans = act.ask(server, me.mcName, me.rank.name(), f, Actions.LONG_WAIT_SECONDS);
        list = null; // read again at the next look
        JsonObject out = new JsonObject();
        if (ans.data() != null && ans.data().isJsonObject()) {
            ans.data().getAsJsonObject().entrySet().forEach(e -> out.add(e.getKey(), e.getValue()));
        }
        out.addProperty("ok", ans.ok());
        out.addProperty("message", ans.message());
        out.addProperty("server", server);
        return out;
    }

    private static JsonObject action(String name) {
        JsonObject f = new JsonObject();
        f.addProperty("action", name);
        return f;
    }

    private static JsonObject logged(JsonObject out, String line) {
        out.addProperty("panelLog", line);
        return out;
    }

    static JsonObject refused(String why) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("message", why);
        return o;
    }

    private static long whole(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            return Long.MIN_VALUE;
        }
        double v = e.getAsDouble();
        return v == Math.rint(v) && Math.abs(v) < 9.0e15 ? (long) v : Long.MIN_VALUE;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
