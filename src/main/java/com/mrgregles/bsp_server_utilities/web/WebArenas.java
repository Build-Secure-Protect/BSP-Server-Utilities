package com.mrgregles.bsp_server_utilities.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import com.mrgregles.bsp_server_utilities.compat.RegionGuard;
import com.mrgregles.bsp_server_utilities.log.ActionLog;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The staff web panel's ARENAS tab, the game server's part (SU-186; owner decisions D895 to D919), through BSP Region
 * Guard's arenas (api 12 to read, 13 for schedules and controls) and BSP-Core's raid kits ({@code BspRaidKits}):
 * <ul>
 * <li>Reads, for every rank (D895): {@code arenas_list} (every arena here whole, the terrain profiles and loot tiers),
 * {@code arena_get} (one arena), {@code arena_live} (its live part, which an open page asks for every 2 seconds, D901),
 * {@code arena_choices} (what a pin can grow and the guards it can have) and {@code arenas_upcoming} (the network's
 * events of the next 7 days as this server knows them).</li>
 * <li>The snapshot: {@code arenas} (this server reads its arenas), {@code arenasApi} and {@code rkV} (Region Guard's api,
 * {@code BspRaidKits.VERSION}), {@code arenasCtl} (both new enough for the controls, D905), {@code arenaList} (each arena
 * in a few numbers), {@code arenasNext} (this server's starts in the next 24 hours), {@code arenasAt} (moves on every
 * arena change here, with a snapshot sent at once) and {@code rkAt} (a raid kit, pack or the base slots changed).</li>
 * <li>The live feed (D902): every arena event here and every raid kit purchase, cancel and change made here goes to the
 * panel signed, on Redis's web channel as kind {@value #KIND_FEED}. Not kept in a table: the panel keeps the last 500.</li>
 * <li>The controls, for Admins and Owners (SU-187; D895), on a server with both mods new enough (D905):
 * {@code arena_set} (changes to one arena's settings, in order, each carrying the version the page read; it stops at the
 * first refusal and says what was and was not saved, and always answers with the arena as it is now, so a page that was
 * out of date shows it), {@code arena_make} (+ ARENA, D906), {@code arena_start}, {@code arena_stop},
 * {@code arena_regrow}, {@code arena_crashed}, {@code arena_signup} and {@code arena_signup_cancel} (D907). Region Guard
 * applies its own rules and its sentence is the answer. Every change is an Action Log entry by "&lt;name&gt; (panel)"
 * (D903).</li>
 * <li>SCHEDULE's start times, warnings, reach and minimum are changes of {@code arena_set} (SU-188; D908). Terrain
 * profiles and loot tiers belong to the server, not to an arena (D904): {@code arena_profile} and {@code arena_loot_tier},
 * with no version, answer with both lists as they are now. A player's raid stash and record on this server:
 * {@code arena_stash} for every rank (D898); {@code arena_stash_add} (GIVE BACK and UNDO, D912), {@code arena_stash_remove}
 * (only while the stack is still the one the page showed) and {@code arena_stash_clear} for Admins and Owners (D896).</li>
 * </ul>
 * Actions arrive on the server thread, as both mods require. Every answer and line is documented in docs/API.md.
 */
public final class WebArenas {
    public static final String KIND_FEED = "arena";
    static final String NOT_HERE = "BSP Region Guard 0.10.0 or newer is not on this server, so its arenas cannot be read from the panel.";
    static final String TOO_OLD = "This needs BSP Region Guard 0.11.0 and BSP-Core 1.31.0 on this server.";
    private static final List<String> ACTIONS = List.of("arenas_list", "arena_get", "arena_live", "arena_choices", "arenas_upcoming", "arena_stash");
    /** The controls (SU-187): Admins and Owners, Region Guard api 13 and {@code BspRaidKits} VERSION 2. */
    static final List<String> CONTROLS = List.of("arena_set", "arena_make", "arena_start", "arena_stop", "arena_regrow", "arena_crashed", "arena_signup", "arena_signup_cancel",
            "arena_profile", "arena_loot_tier", "arena_stash_add", "arena_stash_remove", "arena_stash_clear");
    /** The controls that belong to the server, not to a world: {@code dim} may be left out (the overworld then). */
    private static final List<String> SERVER_WIDE = List.of("arena_profile", "arena_loot_tier", "arena_stash_add", "arena_stash_remove", "arena_stash_clear");

    /** The most changes one {@code arena_set} carries (a schedule holds 200 start times, D908), and the longest battle START takes (Region Guard's own limit is lower or the same). */
    static final int MAX_CHANGES = 200, MAX_SECONDS = 86_400;
    private static final String GLOBAL = "__global__";
    /** The most of one item GIVE BACK puts into a stash at once (as the ITEMS page's add). */
    static final int MAX_GIVE = WebItemEdits.MAX_COUNT;
    /** The most stacks one GIVE BACK makes. */
    static final int MAX_STACKS = 100;
    private static long toldArenas = -1, toldKits = -1;
    private static volatile long rkAt;
    private static LongSupplier clock = System::currentTimeMillis;
    @Nullable
    private static Consumer<String> sink;

    private WebArenas() {
    }

    /** Once, at mod start: arena and raid kit events, for the feed and {@code arenasAt} / {@code rkAt}. */
    public static void register() {
        RegionGuard.listenForArenas(WebArenas::arenaNews);
        BspCore.onRaidKits(WebArenas::raidKitNews);
    }

    /** Region Guard and BSP-Core are new enough here for the arena controls (D905). */
    static boolean controls() {
        return RegionGuard.arenasReady() && BspCore.raidKitsVersion() >= 2;
    }

    // ------------------------------------------------------------------ the snapshot

    /** The snapshot's arena fields (see the class). */
    public static void addTo(MinecraftServer server, JsonObject snapshot) {
        int api = RegionGuard.apiVersion(), rk = BspCore.raidKitsVersion();
        snapshot.addProperty("arenasApi", api);
        snapshot.addProperty("rkV", rk);
        boolean read = RegionGuard.arenasReadable();
        if (read) {
            try {
                JsonArray list = RegionGuard.arenaSummaries(server);
                JsonArray next = RegionGuard.arenasReady() ? RegionGuard.arenasNext(server, clock.getAsLong()) : new JsonArray();
                snapshot.add("arenaList", list);
                snapshot.add("arenasNext", next);
            } catch (RuntimeException | LinkageError e) { // a Region Guard whose api changed under this build: no arenas from here
                read = false;
                BSPServerUtilities.LOGGER.warn("BSP Region Guard's arenas could not be read for the staff web panel's snapshot: {}", e.toString());
            }
        }
        snapshot.addProperty("arenas", read);
        snapshot.addProperty("arenasCtl", read && controls());
        if (read) {
            snapshot.addProperty("arenasAt", RegionGuard.arenasAt());
        }
        if (rk >= 2) {
            snapshot.addProperty("rkAt", rkAt);
        }
    }

    /** About once a second: true when an arena or a raid kit changed since the last call (send a snapshot now, D901). Public for the GameTests. */
    public static boolean watch() {
        long a = RegionGuard.arenasAt(), k = rkAt;
        boolean first = toldArenas < 0;
        boolean moved = a != toldArenas || k != toldKits;
        toldArenas = a;
        toldKits = k;
        return moved && !first;
    }

    // ------------------------------------------------------------------ the actions

    private static WebActions.Answer no(String id, String why) {
        return new WebActions.Answer(id, false, why);
    }

    @Nullable
    private static ServerLevel level(MinecraftServer server, JsonObject a) {
        ResourceLocation rl = ResourceLocation.tryParse(str(a, "dim"));
        return rl == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, rl));
    }

    /** Every arena read and control, or null when {@code action} is not one. */
    @Nullable
    static WebActions.Answer handle(MinecraftServer server, String action, JsonObject a, String id, String by) {
        if (CONTROLS.contains(action)) {
            return control(server, action, a, id, by);
        }
        if (!ACTIONS.contains(action)) {
            return null;
        }
        if (!RegionGuard.arenasReadable()) {
            return no(id, NOT_HERE);
        }
        try {
            switch (action) {
                case "arenas_list" -> {
                    JsonObject data = RegionGuard.arenaList(server);
                    int n = data.getAsJsonArray("arenas").size();
                    data.addProperty("controls", controls());
                    return new WebActions.Answer(id, true, n + (n == 1 ? " arena" : " arenas"), data, null);
                }
                case "arenas_upcoming" -> {
                    if (!RegionGuard.arenasReady()) {
                        return no(id, TOO_OLD);
                    }
                    JsonArray list = RegionGuard.upcoming(server);
                    JsonObject data = new JsonObject();
                    data.add("upcoming", list);
                    return new WebActions.Answer(id, true, list.size() + (list.size() == 1 ? " event" : " events"), data, null);
                }
                case "arena_stash" -> {
                    UUID player = uuid(str(a, "player"));
                    return player == null ? no(id, "That is not a player.") : new WebActions.Answer(id, true, "", stash(server, player), null);
                }
                default -> {
                }
            }
            ServerLevel level = level(server, a);
            if (level == null) {
                return no(id, "This server has no world " + str(a, "dim") + " loaded.");
            }
            if (action.equals("arena_choices")) {
                return new WebActions.Answer(id, true, "", RegionGuard.arenaChoices(level), null);
            }
            String arena = str(a, "arena");
            JsonObject data = action.equals("arena_get") ? RegionGuard.arena(level, arena) : RegionGuard.arenaLive(level, arena);
            if (data == null) {
                return no(id, "There is no arena " + arena + " in " + level.dimension().location() + " any more.");
            }
            return new WebActions.Answer(id, true, "", data, null);
        } catch (RuntimeException | LinkageError e) { // LinkageError: a Region Guard that lacks part of its api
            BSPServerUtilities.LOGGER.warn("The staff web panel's {} failed: {}", action, e.toString());
            return no(id, "Region Guard could not answer: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ the controls (SU-187)

    /** The action as Region Guard and the log name who did it. */
    private static String actor(String by) {
        return by + " (panel)";
    }

    private static WebActions.Answer control(MinecraftServer server, String action, JsonObject a, String id, String by) {
        if (!RegionGuard.arenasReadable()) {
            return no(id, NOT_HERE);
        }
        String rank = str(a, "rank");
        if (!rank.equals("ADMIN") && !rank.equals("OWNER")) {
            return no(id, WebActions.ADMINS_ONLY); // D895, checked here too
        }
        if (!controls()) {
            return no(id, TOO_OLD); // D905
        }
        ServerLevel level = SERVER_WIDE.contains(action) && str(a, "dim").isEmpty() ? server.overworld() : level(server, a);
        if (level == null) {
            return no(id, "This server has no world " + str(a, "dim") + " loaded.");
        }
        try {
            return switch (action) {
                case "arena_profile", "arena_loot_tier" -> shared(server, level, action, a, id, by);
                case "arena_stash_add" -> stashAdd(server, a, id, by);
                case "arena_stash_remove" -> stashRemove(server, a, id, by);
                case "arena_stash_clear" -> stashClear(server, a, id, by);
                case "arena_set" -> set(server, level, a, id, by);
                case "arena_make" -> make(server, level, a, id, by);
                case "arena_crashed" -> crashed(server, level, a, id, by);
                case "arena_signup", "arena_signup_cancel" -> signUp(server, level, a, id, by, action.equals("arena_signup"));
                default -> run(server, level, action, a, id, by);
            };
        } catch (RuntimeException | LinkageError e) { // LinkageError: a Region Guard that lacks part of its api
            BSPServerUtilities.LOGGER.warn("The staff web panel's {} failed: {}", action, e.toString());
            return no(id, "Region Guard failed: " + e.getMessage());
        }
    }

    /** "colosseum (Colosseum)", or the id alone when that is its name. */
    private static String named(ServerLevel level, String arena) {
        String name = RegionGuard.nameOf(level, arena);
        return name.equals(arena) ? arena : arena + " (" + name + ")";
    }

    private static JsonObject data(RegionGuard.Done d, String arena) {
        JsonObject data = new JsonObject();
        data.addProperty("arena", d.region() == null ? arena : d.region());
        data.addProperty("version", d.version());
        if (d.stale()) {
            data.addProperty("stale", true);
        }
        return data;
    }

    private static WebActions.Answer set(MinecraftServer server, ServerLevel level, JsonObject a, String id, String by) {
        String arena = str(a, "arena");
        JsonArray changes = a.has("changes") && a.get("changes").isJsonArray() ? a.getAsJsonArray("changes") : new JsonArray();
        if (arena.isEmpty()) {
            return no(id, "No arena was named.");
        }
        if (changes.isEmpty()) {
            return no(id, "Nothing has changed.");
        }
        if (changes.size() > MAX_CHANGES) {
            return no(id, "Nothing was saved: at most " + MAX_CHANGES + " changes go in one save.");
        }
        int version = a.has("version") && a.get("version").isJsonPrimitive() && a.get("version").getAsJsonPrimitive().isNumber() ? a.get("version").getAsInt() : -1;
        String named = named(level, arena), where = " in " + level.dimension().location();
        RegionGuard.Done d = RegionGuard.arenaSet(level, arena, version, actor(by), changes);
        String message;
        if (d.ok()) {
            message = "Saved " + arena + ": " + String.join(", ", d.saved()) + ".";
        } else if (d.stale() && d.saved().isEmpty()) {
            message = arena + " was changed in game since this page read it. Nothing was saved: the page shows it as it is now.";
        } else if (d.saved().isEmpty() && d.notSaved().isEmpty()) {
            message = d.message(); // no such arena
        } else {
            message = d.message() + (d.saved().isEmpty() ? " Nothing was saved." : " Saved before that: " + String.join(", ", d.saved()) + ".")
                    + (d.notSaved().size() > 1 ? " Not saved: " + String.join(", ", d.notSaved()) + "." : "");
        }
        if (!d.saved().isEmpty()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.ARENA_EDIT,
                    "changed arena " + named + where + ": " + String.join(", ", d.saved()) + (d.ok() ? "" : " (stopped: " + d.message() + ")")));
        }
        JsonObject data = data(d, arena);
        JsonArray s = new JsonArray(), n = new JsonArray();
        d.saved().forEach(s::add);
        d.notSaved().forEach(n::add);
        data.add("saved", s);
        data.add("notSaved", n);
        JsonObject now = RegionGuard.arena(level, arena); // the arena as it is now, whatever came of it: a stale page shows this
        data.add("now", now == null ? com.google.gson.JsonNull.INSTANCE : now);
        if (now != null) {
            data.addProperty("version", now.get("version").getAsInt());
        }
        return new WebActions.Answer(id, d.ok(), message, data, null);
    }

    private static WebActions.Answer make(MinecraftServer server, ServerLevel level, JsonObject a, String id, String by) {
        String region = str(a, "region");
        if (region.isEmpty()) {
            return no(id, "No region was named.");
        }
        if (RegionGuard.versionOf(level, region) < 0 || region.equals(GLOBAL)) {
            return no(id, "There is no region " + region + " in " + level.dimension().location() + " to make an arena of.");
        }
        int version = a.has("version") && a.get("version").isJsonPrimitive() && a.get("version").getAsJsonPrimitive().isNumber() ? a.get("version").getAsInt() : -1;
        String named = named(level, region);
        RegionGuard.Done d = RegionGuard.arenaMake(level, region, version, actor(by));
        if (d.ok()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.ARENA_CREATE, "made region " + named + " an arena in " + level.dimension().location()));
        }
        JsonObject data = data(d, region);
        JsonObject now = d.ok() ? RegionGuard.arena(level, region) : null;
        data.add("now", now == null ? com.google.gson.JsonNull.INSTANCE : now);
        return new WebActions.Answer(id, d.ok(), d.stale() ? region + " was changed in game since this page read it. Nothing was made: read the regions again." : d.message(), data, null);
    }

    /** START, STOP and REGENERATE: no version (they change no setting); the answer carries the arena's live part. */
    private static WebActions.Answer run(MinecraftServer server, ServerLevel level, String action, JsonObject a, String id, String by) {
        String arena = str(a, "arena");
        if (arena.isEmpty()) {
            return no(id, "No arena was named.");
        }
        String named = named(level, arena), where = " in " + level.dimension().location();
        RegionGuard.Done d;
        String did;
        switch (action) {
            case "arena_start" -> {
                Integer seconds = null;
                if (a.has("seconds") && !a.get("seconds").isJsonNull()) {
                    if (!a.get("seconds").isJsonPrimitive() || !a.get("seconds").getAsJsonPrimitive().isNumber() || a.get("seconds").getAsDouble() < 1
                            || a.get("seconds").getAsDouble() > MAX_SECONDS || a.get("seconds").getAsDouble() != Math.rint(a.get("seconds").getAsDouble())) {
                        return no(id, "A battle's time is a whole number of seconds, from 1 to " + MAX_SECONDS + ".");
                    }
                    seconds = a.get("seconds").getAsInt();
                }
                d = RegionGuard.arenaStart(level, arena, actor(by), seconds);
                did = "started arena " + named + where + (seconds == null ? "" : " for " + seconds + " s");
            }
            case "arena_stop" -> {
                d = RegionGuard.arenaStop(level, arena, actor(by));
                did = "stopped arena " + named + where;
            }
            default -> {
                String profile = str(a, "profile").strip();
                d = RegionGuard.arenaRegrow(level, arena, actor(by), profile.isEmpty() ? null : profile);
                did = "regenerated arena " + named + where + (profile.isEmpty() ? "" : " from profile " + profile);
            }
        }
        if (d.ok()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.ARENA_RUN, did));
        }
        return ran(level, id, arena, d);
    }

    private static WebActions.Answer ran(ServerLevel level, String id, String arena, RegionGuard.Done d) {
        JsonObject data = new JsonObject();
        data.addProperty("arena", arena);
        if (!arena.isEmpty()) {
            JsonObject live = RegionGuard.arenaLive(level, arena);
            data.add("live", live == null ? com.google.gson.JsonNull.INSTANCE : live);
        }
        return new WebActions.Answer(id, d.ok(), d.message(), data, null);
    }

    private static WebActions.Answer crashed(MinecraftServer server, ServerLevel level, JsonObject a, String id, String by) {
        String player = str(a, "player").strip(), arena = str(a, "arena");
        if (player.isEmpty() || player.length() > 40) {
            return no(id, "Name the player who crashed.");
        }
        RegionGuard.Done d = RegionGuard.arenaCrashed(level, actor(by), player);
        if (d.ok()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.ARENA_RUN, "marked " + player + " as crashed: " + d.message()));
        }
        return ran(level, id, arena, d);
    }

    private static WebActions.Answer signUp(MinecraftServer server, ServerLevel level, JsonObject a, String id, String by, boolean up) {
        String arena = str(a, "arena");
        UUID player;
        try {
            player = UUID.fromString(str(a, "player"));
        } catch (IllegalArgumentException e) {
            return no(id, "That is not a player.");
        }
        if (up && arena.isEmpty()) {
            return no(id, "No arena was named.");
        }
        String name = RegionGuard.nameOf(server, player);
        RegionGuard.Done d = up ? RegionGuard.arenaSignUp(level, arena, actor(by), player) : RegionGuard.arenaSignUpCancel(level, actor(by), player);
        if (d.ok()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.ARENA_RUN, up
                    ? "signed " + name + " up for the next raid in arena " + named(level, arena) + " in " + level.dimension().location()
                    : "took " + name + " off their raid sign-up" + (arena.isEmpty() ? "" : " in arena " + named(level, arena) + " in " + level.dimension().location())));
        }
        return ran(level, id, arena, d);
    }

    // ------------------------------------------------------------------ profiles and loot tiers (SU-188; D904)

    /** A terrain profile or a loot tier of this server changed; the answer carries both lists as they are now. */
    private static WebActions.Answer shared(MinecraftServer server, ServerLevel level, String action, JsonObject a, String id, String by) {
        RegionGuard.Done d;
        String what;
        if (action.equals("arena_profile")) {
            String op = str(a, "op"), profile = op.equals("create") ? str(a, "name").strip() : op.equals("copy") ? str(a, "from") : str(a, "profile");
            if (profile.isEmpty()) {
                return no(id, "No terrain profile was named.");
            }
            d = RegionGuard.arenaProfile(level, actor(by), op, a);
            what = switch (op) {
                case "create" -> "made terrain profile " + profile;
                case "copy" -> "copied terrain profile " + profile + " as " + str(a, "name").strip();
                case "delete" -> "deleted terrain profile " + profile;
                default -> "changed terrain profile " + profile;
            } + ": " + d.message();
        } else {
            String tier = str(a, "tier");
            if (tier.isEmpty()) {
                return no(id, "No loot tier was named.");
            }
            if (!a.has("value") || !a.get("value").isJsonPrimitive()) {
                return no(id, "No value was given."); // never read as an empty one (audit)
            }
            d = RegionGuard.arenaLootTier(level, actor(by), tier, str(a, "edit"), value(a, "value"));
            what = "changed loot tier " + tier + ": " + d.message();
        }
        if (d.ok()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.ARENA_EDIT, what));
        }
        JsonObject data = RegionGuard.arenaShared();
        data.addProperty("server", Storage.currentServerId()); // D904: these belong to this server
        return new WebActions.Answer(id, d.ok(), d.message(), data, null);
    }

    /** A value as Region Guard's commands take it: text or a number as written, true and false as on and off. */
    private static String value(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonPrimitive()) {
            return "";
        }
        return o.get(k).getAsJsonPrimitive().isBoolean() ? (o.get(k).getAsBoolean() ? "on" : "off") : o.get(k).getAsString().strip();
    }

    // ------------------------------------------------------------------ raid stashes (SU-188; D896, D898, D912)

    /** {@code arena_stash}'s data: a player's stash on this server, oldest first, each stack with its hash, and their raid record. */
    private static JsonObject stash(MinecraftServer server, UUID player) {
        JsonObject data = new JsonObject();
        data.addProperty("server", Storage.currentServerId());
        data.addProperty("player", player.toString());
        data.addProperty("name", RegionGuard.nameOf(server, player));
        JsonArray stacks = new JsonArray();
        for (ItemStack st : RegionGuard.stash(server, player)) {
            stacks.add(WebItems.stack(st, true));
        }
        data.add("stacks", stacks);
        data.add("record", RegionGuard.raidRecord(server, player));
        return data;
    }

    private static String playerName(MinecraftServer server, JsonObject a, UUID who) {
        String n = str(a, "name");
        return n.matches("[A-Za-z0-9_.*]{1,17}") ? n : RegionGuard.nameOf(server, who);
    }

    /** GIVE BACK (D912): an item from the panel's browser, or a removed stack put back (UNDO), split into full stacks. */
    private static WebActions.Answer stashAdd(MinecraftServer server, JsonObject a, String id, String by) {
        UUID who = uuid(str(a, "player"));
        if (who == null) {
            return no(id, "That is not a player.");
        }
        int count = a.has("count") && a.get("count").isJsonPrimitive() && a.get("count").getAsJsonPrimitive().isNumber() ? a.get("count").getAsInt() : 0;
        if (count < 1 || count > MAX_GIVE) {
            return no(id, "Between 1 and " + MAX_GIVE + " at once.");
        }
        ResourceLocation rl = ResourceLocation.tryParse(str(a, "item"));
        Item item = rl == null ? null : ForgeRegistries.ITEMS.getValue(rl);
        if (item == null || item == Items.AIR) {
            return no(id, "No item called " + str(a, "item") + " on this server.");
        }
        boolean undo = a.has("undo") && a.get("undo").isJsonPrimitive() && a.get("undo").getAsJsonPrimitive().isBoolean() && a.get("undo").getAsBoolean();
        String snbt = str(a, "snbt");
        CompoundTag tag = null;
        if (snbt.length() > (undo ? WebItemEdits.MAX_UNDO_SNBT : WebItemEdits.MAX_SNBT)) {
            return no(id, "The item's data is too long.");
        } else if (WebItemEdits.depth(snbt) > WebItemEdits.MAX_DEPTH) {
            return no(id, "The item's data is nested too deeply.");
        } else if (!snbt.isEmpty()) {
            try {
                tag = TagParser.parseTag(snbt);
            } catch (CommandSyntaxException | RuntimeException e) {
                return no(id, "The item's data could not be read.");
            }
        }
        List<ItemStack> stacks = new java.util.ArrayList<>();
        int most = Math.max(1, new ItemStack(item).getMaxStackSize());
        if ((count + most - 1) / most > MAX_STACKS || undo && count > most) { // never thousands of copies of one item's data (audit)
            return no(id, undo ? "An undo puts back one stack." : "At most " + MAX_STACKS + " stacks at once: " + (most * MAX_STACKS) + " of this item.");
        }
        for (int left = count; left > 0; left -= most) {
            ItemStack st = new ItemStack(item, Math.min(most, left));
            st.setTag(tag == null || tag.isEmpty() ? null : tag.copy());
            stacks.add(st);
        }
        String name = playerName(server, a, who);
        RegionGuard.Done d = RegionGuard.stashAdd(server, actor(by), who, stacks);
        if (d.ok()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.CMD, (undo ? "raid stash undo: " : "raid stash ") + "add " + name + " " + count + " " + rl));
        }
        return new WebActions.Answer(id, d.ok(), d.message(), stash(server, who), null);
    }

    /** REMOVE: stack {@code index} (from 0), only while it is still the stack the page showed ({@code hash} and {@code count}). */
    private static WebActions.Answer stashRemove(MinecraftServer server, JsonObject a, String id, String by) {
        UUID who = uuid(str(a, "player"));
        if (who == null) {
            return no(id, "That is not a player.");
        }
        int index = a.has("index") && a.get("index").isJsonPrimitive() && a.get("index").getAsJsonPrimitive().isNumber() ? a.get("index").getAsInt() : -1;
        int count = a.has("count") && a.get("count").isJsonPrimitive() && a.get("count").getAsJsonPrimitive().isNumber() ? a.get("count").getAsInt() : -1;
        List<ItemStack> now = RegionGuard.stash(server, who);
        ItemStack there = index >= 0 && index < now.size() ? now.get(index) : ItemStack.EMPTY;
        if (there.isEmpty() || !WebItems.hash(there).equals(str(a, "hash")) || there.getCount() != count) {
            JsonObject data = stash(server, who);
            data.addProperty("stale", true);
            return new WebActions.Answer(id, false, "The stash changed since this page read it. Nothing was removed: the page shows it as it is now.", data, null);
        }
        String name = playerName(server, a, who);
        RegionGuard.Done d = RegionGuard.stashRemove(server, actor(by), who, index, there);
        JsonObject data = stash(server, who);
        if (d.ok()) {
            ResourceLocation key = ForgeRegistries.ITEMS.getKey(there.getItem());
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.CMD, "raid stash remove " + name + " " + there.getCount() + " " + key));
            JsonObject u = new JsonObject(); // UNDO for a minute (D912): the panel sends this back as it is
            u.addProperty("action", "arena_stash_add");
            u.addProperty("player", who.toString());
            u.addProperty("name", name);
            u.addProperty("item", String.valueOf(key));
            u.addProperty("snbt", there.getTag() == null ? "" : there.getTag().toString());
            u.addProperty("count", there.getCount());
            u.addProperty("undo", true);
            data.add("undo", u);
        }
        return new WebActions.Answer(id, d.ok(), d.message(), data, null);
    }

    private static WebActions.Answer stashClear(MinecraftServer server, JsonObject a, String id, String by) {
        UUID who = uuid(str(a, "player"));
        if (who == null) {
            return no(id, "That is not a player.");
        }
        String name = playerName(server, a, who);
        int had = RegionGuard.stash(server, who).size();
        RegionGuard.Done d = RegionGuard.stashClear(server, actor(by), who);
        if (d.ok()) {
            ActionLog.record(server, ActionLog.entryForServer(actor(by), LogEntry.CMD, "raid stash clear " + name + " (" + had + (had == 1 ? " stack" : " stacks") + ")"));
        }
        return new WebActions.Answer(id, d.ok(), d.message(), stash(server, who), null);
    }

    @Nullable
    private static UUID uuid(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ the live feed (D902)

    static void arenaNews(RegionGuard.ArenaNews n) {
        JsonObject o = line("arena", n.event());
        o.addProperty("dim", n.dim());
        o.addProperty("arena", n.arena());
        o.addProperty("arenaName", n.arenaName());
        o.addProperty("raid", n.raid());
        n.detail().entrySet().forEach(e -> o.add(e.getKey(), e.getValue()));
        publish(o);
    }

    /** A raid kit event: one heard from another server moves {@code rkAt} but is not sent (that server sent it). */
    static void raidKitNews(String event, JsonObject detail) {
        if (event.equals("list") || event.equals("settings")) {
            rkAt = Math.max(clock.getAsLong(), rkAt + 1);
            if (detail.has("heard") && detail.get("heard").getAsBoolean()) {
                return;
            }
        }
        JsonObject o = line("raidkit", event);
        detail.entrySet().forEach(e -> {
            if (!e.getKey().equals("heard")) {
                o.add(e.getKey(), e.getValue());
            }
        });
        publish(o);
    }

    private static JsonObject line(String type, String event) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type); // never read as a snapshot, an answer or a chat line (they carry other fields)
        o.addProperty("v", 1);
        o.addProperty("uid", UUID.randomUUID().toString());
        o.addProperty("at", clock.getAsLong());
        o.addProperty("server", Storage.currentServerId());
        o.addProperty("event", event);
        return o;
    }

    /** Signed with the action key and sent live; nothing while the panel is off here, without a key or shared storage. */
    private static void publish(JsonObject o) {
        if (!WebAgent.enabled()) {
            return;
        }
        byte[] key = WebActions.currentKey();
        Storage s = Storage.active();
        if (key == null || (s == null && sink == null)) {
            return;
        }
        String signed = WebActions.signText(key, o.toString());
        if (sink != null) {
            sink.accept(signed);
        } else {
            s.publishWeb(KIND_FEED, signed, false);
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    // ------------------------------------------------------------------ tests

    /** Tests: the clock, and where feed lines go instead of Redis (null: Redis). */
    public static void useForTests(@Nullable LongSupplier testClock, @Nullable Consumer<String> lines) {
        if (testClock != null) {
            clock = testClock;
        }
        sink = lines;
    }

    public static void useReal() {
        clock = System::currentTimeMillis;
        sink = null;
        toldArenas = -1;
        toldKits = -1;
    }

    /** When a raid kit, pack or the base slots last changed here or was heard of (0: not since start). */
    public static long rkAt() {
        return rkAt;
    }
}
