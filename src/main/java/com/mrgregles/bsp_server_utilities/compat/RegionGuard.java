package com.mrgregles.bsp_server_utilities.compat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_region_guard.api.Border;
import com.mrgregles.bsp_region_guard.api.Cuboid;
import com.mrgregles.bsp_region_guard.api.FlagInfo;
import com.mrgregles.bsp_region_guard.api.RegionAdmin;
import com.mrgregles.bsp_region_guard.api.RegionGuardApi;
import com.mrgregles.bsp_region_guard.api.RegionView;
import com.mrgregles.bsp_region_guard.api.WorldView;
import com.mrgregles.bsp_region_guard.api.event.RegionChangedEvent;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;

/**
 * The only class that touches BSP-Region Guard, which is optional.
 * <ul>
 * <li>The owner of the claim a chunk is in (owner decision D87), through {@code claims().claimsNear} by reflection, so it
 * works with any Region Guard that has it. Null when Region Guard is absent or the chunk is in nobody's claim.</li>
 * <li>The staff web panel's regions (SU-158; owner decisions D762 to D787): every region of this server with its flags
 * and settings as the panel's JSON ({@link #list}), and admin edits, removal, mine resets and creating from two corners
 * through Region Guard's own rules ({@code RegionGuardApi.get().admin()}). Only with Region Guard's api 10 or newer
 * ({@link #regionsReady}); its types are touched only inside {@link Live}, which is loaded only then (D782).</li>
 * <li>The staff web panel's arenas (SU-186; owner decisions D895 to D919): every arena with its settings and live state,
 * the upcoming events and the arena events, through {@code RegionGuardApi.get().arenas()}: read with api 12
 * ({@link #arenasReadable}), schedules and controls with api 13 ({@link #arenasReady}); its types only inside
 * {@link ArenaLive}, loaded only then.</li>
 * </ul>
 * Every regions call runs on the server thread: Region Guard refuses its api from any other.
 */
public final class RegionGuard {
    public static final String MODID = "bsp_region_guard";
    /** Region Guard's api version that reads, edits and creates regions for other mods (its requests SU-RG3 to SU-RG5). */
    public static final int REGIONS_API = 10;
    /** The panel's region kinds with member and owner lists for some flags. */
    public static final List<String> LISTED_KINDS = List.of("plot_for_sale", "open_for_buying", "claim");
    private static boolean failed;
    @Nullable
    private static Boolean regionsReady;
    /** Forced on or off by tests (null: the real check). */
    @Nullable
    private static Boolean readyForTests;
    private static volatile long changedAt;
    private static LongSupplier clock = System::currentTimeMillis;

    private RegionGuard() {
    }

    public static boolean isLoaded() {
        return ModList.get() != null && ModList.get().isLoaded(MODID);
    }

    @Nullable
    public static UUID claimOwner(ServerLevel level, ChunkPos chunk) {
        if (failed || !isLoaded()) {
            return null;
        }
        try {
            Class<?> apiType = Class.forName("com.mrgregles.bsp_region_guard.api.RegionGuardApi");
            Class<?> claimsType = Class.forName("com.mrgregles.bsp_region_guard.api.ClaimService");
            Class<?> cuboidType = Class.forName("com.mrgregles.bsp_region_guard.api.Cuboid");
            Object api = apiType.getMethod("get").invoke(null);
            Object claims = apiType.getMethod("claims").invoke(api);
            Object area = cuboidType.getConstructor(int.class, int.class, int.class, int.class, int.class, int.class)
                    .newInstance(chunk.getMinBlockX(), level.getMinBuildHeight(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), level.getMaxBuildHeight(), chunk.getMaxBlockZ());
            Method near = claimsType.getMethod("claimsNear", ServerLevel.class, cuboidType);
            for (Object nearby : (List<?>) near.invoke(claims, level, area)) {
                Object owner = nearby.getClass().getMethod("owner").invoke(nearby);
                if (owner instanceof UUID id) {
                    return id;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed = true;
            BSPServerUtilities.LOGGER.warn("BSP-Region Guard's claims could not be read for chunk owners: {}", e.toString());
        }
        return null;
    }

    // ------------------------------------------------------------------ the staff panel's regions (SU-158)

    /**
     * Whether Region Guard is here with api {@value #REGIONS_API} or newer. Its {@code API_VERSION} is read by reflection:
     * as an interface constant it would otherwise be the number this mod was compiled against, whatever is installed.
     */
    public static boolean regionsReady() {
        if (readyForTests != null) {
            return readyForTests;
        }
        if (regionsReady == null) {
            boolean ok = false;
            if (isLoaded()) {
                try {
                    boolean ten = Class.forName("com.mrgregles.bsp_region_guard.api.RegionGuardApi").getField("API_VERSION").getInt(null) >= REGIONS_API;
                    // and the last parts api 10 gained (a build part way to 0.8.0 said 10 without them; audit: checked before ok)
                    Class.forName("com.mrgregles.bsp_region_guard.api.RegionService").getMethod("world", ServerLevel.class);
                    Class.forName("com.mrgregles.bsp_region_guard.api.event.RegionChangedEvent");
                    ok = ten;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    BSPServerUtilities.LOGGER.warn("BSP-Region Guard's api version could not be read: {}", e.toString());
                }
                if (!ok) {
                    BSPServerUtilities.LOGGER.info("BSP-Region Guard is older than api {}: the staff web panel cannot read or edit its regions here", REGIONS_API);
                }
            }
            regionsReady = ok;
        }
        return regionsReady;
    }

    /** Once, at mod start: every region change here (a mine's timer aside) moves {@link #changedAt} (D781). */
    public static void listenForChanges() {
        if (regionsReady()) {
            try {
                Live.listen();
            } catch (RuntimeException | LinkageError e) {
                regionsReady = false; // never stops the mod loading
                BSPServerUtilities.LOGGER.warn("BSP-Region Guard's region changes could not be heard: {}", e.toString());
            }
        }
    }

    /** When a region of this server last changed (ms; a mine's timer aside), 0 when none has since start. */
    public static long changedAt() {
        return changedAt;
    }

    static void changed() {
        long now = clock.getAsLong();
        changedAt = Math.max(now, changedAt + 1); // always moves, so two changes in one millisecond are both seen
    }

    /**
     * What came of an edit. {@code region} is the id afterwards ({@code null} when it is gone), {@code version} the
     * version afterwards; {@code saved} and {@code notSaved} name what a save did and did not do, in order (D783).
     */
    public record Done(boolean ok, boolean stale, String message, @Nullable String region, int version, List<String> saved, List<String> notSaved) {
        static Done of(boolean ok, boolean stale, String message, @Nullable String region, int version) {
            return new Done(ok, stale, message, region, version, List.of(), List.of());
        }
    }

    /** {@code regions_list}'s data: this server's worlds, every region of each, and every flag Region Guard knows. */
    public static JsonObject list(MinecraftServer server) {
        return Live.list(server);
    }

    /** A region's kind ({@code protected}, {@code claim}, ...), or null when there is none by that id here. */
    @Nullable
    public static String typeOf(ServerLevel level, String id) {
        return Live.typeOf(level, id);
    }

    /** A region's version, or -1 when there is none by that id here (0 for the world default not made yet). */
    public static int versionOf(ServerLevel level, String id) {
        return Live.versionOf(level, id);
    }

    /** The name a region shows, or its id. */
    public static String nameOf(ServerLevel level, String id) {
        return Live.nameOf(level, id);
    }

    /**
     * {@code region_save}: the panel's {@code set}, applied in the order of D783 with each call's version passed to the
     * next, stopping at the first refusal (nothing is rolled back). {@code people} maps each name to add, lower case, to
     * its UUID; every name must be in it.
     */
    public static Done save(ServerLevel level, String id, int version, String actor, JsonObject set, Map<String, UUID> people) {
        return Live.save(level, id, version, actor, set, people);
    }

    /** {@code region_remove}, by Region Guard's rules (a claim is given up with the admin refund, a mine takes its shell). */
    public static Done remove(ServerLevel level, String id, int version, String actor) {
        return Live.remove(level, id, version, actor);
    }

    /** {@code region_mine_reset}. */
    public static Done resetMine(ServerLevel level, String id, String actor) {
        return Live.resetMine(level, id, actor);
    }

    /** {@code region_check}: Region Guard's dry run of {@link #create}; nothing is made. */
    public static Done check(ServerLevel level, JsonObject act) {
        return Live.make(level, act, null);
    }

    /** {@code region_create}: a new region from the panel's action. */
    public static Done create(ServerLevel level, JsonObject act, String actor) {
        return Live.make(level, act, actor);
    }

    /** Tests: Region Guard treated as here (true), absent (false) or as it is (null). */
    public static void regionsForTests(@Nullable Boolean ready) {
        readyForTests = ready;
    }

    /** Tests: the clock {@link #changedAt} is read from (null: the real one). */
    public static void clockForTests(@Nullable LongSupplier c) {
        clock = c == null ? System::currentTimeMillis : c;
    }

    // ------------------------------------------------------------------ Region Guard's own types, loaded only with api 10

    private static final class Live {
        private Live() {
        }

        static void listen() {
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, RegionChangedEvent.class, e -> {
                if (!e.timerOnly()) {
                    changed();
                    arenaChanged(); // an arena's settings are a region's (SU-186): the panel reads its arenas again too
                }
            });
        }

        private static RegionGuardApi api() {
            return RegionGuardApi.get();
        }

        @Nullable
        static String typeOf(ServerLevel level, String id) {
            RegionView r = api().regions().view(level, id);
            return r == null ? null : r.type();
        }

        static int versionOf(ServerLevel level, String id) {
            RegionView r = api().regions().view(level, id);
            return r != null ? r.version() : id.equals(GLOBAL) ? 0 : -1;
        }

        static String nameOf(ServerLevel level, String id) {
            RegionView r = api().regions().view(level, id);
            return r == null || r.name() == null || r.name().isBlank() ? id : r.name();
        }

        // -------------------------------------------------------------- reading

        static JsonObject list(MinecraftServer server) {
            RegionGuardApi a = api();
            Map<String, String> kinds = new HashMap<>();
            JsonArray flags = new JsonArray();
            for (FlagInfo f : a.regions().flags()) {
                kinds.put(f.name(), f.kind());
                JsonObject o = new JsonObject();
                o.addProperty("name", f.name());
                o.addProperty("kind", f.kind());
                o.addProperty("group", f.group());
                o.addProperty("def", f.def());
                o.addProperty("about", f.about());
                o.addProperty("lists", f.lists());
                flags.add(o);
            }
            JsonArray dims = new JsonArray(), regions = new JsonArray();
            for (ServerLevel level : server.getAllLevels()) {
                WorldView w = a.regions().world(level);
                JsonObject d = new JsonObject();
                d.addProperty("id", level.dimension().location().toString());
                d.addProperty("minY", w.minY());
                d.addProperty("maxY", w.maxY());
                d.addProperty("pvp", w.pvpWorld()); // D778
                d.addProperty("plotsAllowed", w.plotsAllowed());
                d.addProperty("plotRule", w.plotRule());
                dims.add(d);
                for (RegionView r : a.regions().all(level)) {
                    regions.add(region(level, r, kinds));
                }
            }
            JsonObject out = new JsonObject();
            out.addProperty("v", 1);
            out.addProperty("rg", a.modVersion());
            out.add("dims", dims);
            out.add("regions", regions);
            out.add("flags", flags);
            JsonArray tiers = new JsonArray();
            BspCore.coinTiers().forEach(tiers::add);
            out.add("coinTiers", tiers); // D779
            Boolean noTotem = BspCore.noTotemServer();
            if (noTotem != null) {
                out.addProperty("noTotem", noTotem); // BSP-Core's rule for the whole server: the WORLDS tab's SERVER RULE card (SU-196, D925)
            }
            return out;
        }

        static JsonObject region(ServerLevel level, RegionView r, Map<String, String> kinds) {
            JsonObject o = new JsonObject();
            o.addProperty("id", r.id());
            o.addProperty("dim", level.dimension().location().toString());
            o.addProperty("name", r.name() == null || r.name().isBlank() ? r.id() : r.name());
            o.addProperty("type", r.type());
            if (r.bounds() != null) {
                Cuboid b = r.bounds();
                JsonArray box = new JsonArray();
                for (int v : new int[]{b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()}) {
                    box.add(v);
                }
                o.add("box", box);
            }
            o.addProperty("priority", r.priority());
            o.addProperty("parent", r.parentId() == null ? "" : r.parentId());
            o.add("owners", people(r.owners()));
            o.add("members", people(r.members()));
            JsonObject flags = new JsonObject();
            r.flags().forEach((name, text) -> flags.add(name, flagJson(kinds.getOrDefault(name, "other"), text)));
            o.add("flags", flags);
            if (LISTED_KINDS.contains(r.type())) {
                JsonObject lists = new JsonObject();
                for (String who : List.of("members", "owners")) { // a claim owner's own choices (memberSet) are not sent (D785)
                    JsonObject one = new JsonObject();
                    Map<String, String> m = r.lists().get(who);
                    if (m != null) {
                        m.forEach(one::addProperty);
                    }
                    lists.add(who, one);
                }
                o.add("lists", lists);
            }
            if (r.shellOf() != null) {
                o.addProperty("shellOf", r.shellOf());
            }
            o.addProperty("plotLimit", r.plotLimit());
            if (r.claim() != null) {
                RegionView.Claim c = r.claim();
                JsonObject cl = new JsonObject();
                cl.addProperty("price", c.price());
                cl.addProperty("costPerBlock", c.costPerBlock());
                cl.addProperty("minSize", c.minSize());
                cl.addProperty("maxSize", c.maxSize());
                cl.addProperty("coinTier", c.coinTier() == null ? "" : c.coinTier()); // a tier's name, empty for the config's (D779)
                cl.addProperty("plotLimit", r.plotLimit());
                if (r.type().equals("claim")) {
                    cl.addProperty("boughtFor", c.boughtFor());
                    cl.addProperty("boughtCoins", c.boughtCoins());
                    cl.addProperty("boughtAt", c.boughtAt());
                    cl.addProperty("origin", c.origin());
                }
                o.add("claim", cl);
            }
            if (r.mine() != null) {
                RegionView.Mine m = r.mine();
                JsonObject mo = new JsonObject();
                JsonArray fill = new JsonArray();
                for (RegionView.Fill f : m.fill()) {
                    JsonObject one = new JsonObject();
                    one.addProperty("block", f.block());
                    one.addProperty("weight", f.weight());
                    fill.add(one);
                }
                mo.add("fill", fill);
                mo.addProperty("intervalSeconds", m.intervalSeconds());
                mo.addProperty("nextResetAt", m.nextResetAt());
                if (m.spawn() == null) {
                    mo.add("spawn", com.google.gson.JsonNull.INSTANCE);
                } else {
                    JsonObject s = new JsonObject();
                    s.addProperty("x", (int) Math.floor(m.spawn().x()));
                    s.addProperty("y", (int) Math.floor(m.spawn().y()));
                    s.addProperty("z", (int) Math.floor(m.spawn().z()));
                    mo.add("spawn", s);
                }
                if (m.shellId() != null) {
                    mo.addProperty("shell", m.shellId());
                }
                o.add("mine", mo);
            }
            if (r.world() != null) {
                Border b = r.world().border();
                JsonObject bd = new JsonObject();
                bd.addProperty("size", b == null ? 0 : b.size());
                bd.addProperty("x", b == null ? 0 : (long) Math.floor(b.centerX()));
                bd.addProperty("z", b == null ? 0 : (long) Math.floor(b.centerZ()));
                bd.addProperty("plotsInPvp", r.world().plotsInPvp()); // allow, deny or default (D780)
                o.add("border", bd);
            }
            o.addProperty("version", r.version());
            o.addProperty("updatedAt", r.updatedAt());
            if (arenasReadable()) { // api 12 (SU-195, D926): the outline inside the box, and an arena's battle summary
                o.addProperty("shape", r.shape() == null || r.shape().isBlank() ? "box" : r.shape());
                if (r.arena() != null) {
                    o.add("arena", ARENA_GSON.toJsonTree(r.arena()));
                }
            }
            return o;
        }

        private static JsonArray people(List<RegionView.Person> list) {
            JsonArray out = new JsonArray();
            for (RegionView.Person p : list) {
                JsonObject o = new JsonObject();
                o.addProperty("id", p.id().toString());
                o.addProperty("name", p.name() == null ? "" : p.name());
                out.add(o);
            }
            return out;
        }

        /** A flag's text as {@code /rg flag} prints it, as the panel reads it: booleans as JSON, string sets as a list. */
        static JsonElement flagJson(String kind, String text) {
            if (kind.equals("boolean") && (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false"))) {
                return new com.google.gson.JsonPrimitive(Boolean.parseBoolean(text));
            }
            if (kind.equals("string-set")) {
                JsonArray a = new JsonArray();
                for (String s : text.split(",")) {
                    if (!s.isBlank()) {
                        a.add(s.strip());
                    }
                }
                return a;
            }
            return new com.google.gson.JsonPrimitive(text);
        }

        // -------------------------------------------------------------- saving (D783)

        /** One save: the calls in order, each version passed to the next, stopping at the first refusal. */
        private static final class Run {
            final List<String> saved = new ArrayList<>(), notSaved = new ArrayList<>();
            String id;
            int version;
            @Nullable
            RegionAdmin.Result stop;

            Run(String id, int version) {
                this.id = id;
                this.version = version;
            }

            void step(String what, BiFunction<String, Integer, RegionAdmin.Result> call) {
                if (stop != null) {
                    notSaved.add(what);
                    return;
                }
                RegionAdmin.Result r;
                try {
                    r = call.apply(id, version);
                } catch (RuntimeException | LinkageError e) {
                    BSPServerUtilities.LOGGER.warn("BSP-Region Guard failed on the staff panel's edit of {}: {}", id, e.toString());
                    r = new RegionAdmin.Result(false, false, "Region Guard failed: " + e.getMessage(), id, version);
                }
                if (r.ok()) {
                    version = r.version();
                    if (r.regionId() != null) {
                        id = r.regionId();
                    }
                    saved.add(what);
                } else {
                    stop = r;
                    notSaved.add(what);
                }
            }

            /** A part of the save that could not be read: it stops there, saying what was saved before (audit). */
            void unreadable(RuntimeException e) {
                if (stop == null) {
                    stop = new RegionAdmin.Result(false, false, "A setting in this save could not be read (" + e.getClass().getSimpleName() + "); the rest was not tried.", id, version);
                }
            }

            /** A refusal of this mod's own, as if Region Guard had answered it. */
            void refuse(String what, String why) {
                step(what, (i, v) -> new RegionAdmin.Result(false, false, why, i, v));
            }

            Done done() {
                if (stop == null) {
                    return new Done(true, false, "", id, version, saved, notSaved);
                }
                return new Done(false, stop.stale(), stop.message(), id, stop.stale() && stop.version() >= 0 ? stop.version() : version, saved, notSaved);
            }
        }

        static Done save(ServerLevel level, String id, int version, String actor, JsonObject set, Map<String, UUID> people) {
            RegionAdmin ad = api().admin();
            RegionView r = api().regions().view(level, id);
            if (r == null && !(id.equals(GLOBAL) && version == 0)) {
                return Done.of(false, false, "There is no region " + id + " in " + level.dimension().location() + " any more.", null, -1);
            }
            Run run = new Run(id, version);
            try {
                steps(level, actor, set, people, ad, r, run);
            } catch (RuntimeException e) {
                run.unreadable(e);
            }
            return run.done();
        }

        private static void steps(ServerLevel level, String actor, JsonObject set, Map<String, UUID> people, RegionAdmin ad, @Nullable RegionView r, Run run) {
            String now = r == null ? "global" : r.type();
            JsonObject c = set.has("claim") && set.get("claim").isJsonObject() ? set.getAsJsonObject("claim") : new JsonObject();
            RegionView.Claim cur = r == null ? null : r.claim();
            // 1. the kind and its price (a plot's price and an open area's cost make the kind with it)
            String type = str(set, "type");
            if (!type.isEmpty() && !type.equals(now) && (type.equals("arena") || now.equals("arena"))) {
                // Region Guard's setType refuses arenas: they are made and changed through its arenas (SU-195, D922)
                run.refuse("kind", "An arena is made, and its kind changed, on the ARENAS tab.");
                return;
            }
            Long price = num(c, "price"), cost = num(c, "costPerBlock"), min = num(c, "minSize"), max = num(c, "maxSize");
            long p = price != null ? price : cur == null ? 0 : cur.price();
            long k = cost != null ? cost : cur == null ? 0 : cur.costPerBlock();
            int mn = (int) (min != null ? min : cur == null ? 0 : cur.minSize()), mx = (int) (max != null ? max : cur == null ? 0 : cur.maxSize());
            if (!type.isEmpty() && !type.equals(now)) {
                switch (type) {
                    case "plot_for_sale" -> run.step(p > 0 ? "kind plot for sale at " + p : "kind plot for sale",
                            (i, v) -> p > 0 ? ad.sale(level, i, v, actor, p) : ad.setType(level, i, v, actor, type));
                    case "open_for_buying" -> run.step(k > 0 ? "kind open area at " + k + " a block" : "kind open area",
                            (i, v) -> k > 0 ? ad.open(level, i, v, actor, k, mn, mx) : ad.setType(level, i, v, actor, type));
                    default -> run.step("kind " + type, (i, v) -> ad.setType(level, i, v, actor, type));
                }
            } else {
                String kind = type.isEmpty() ? now : type;
                if (price != null) {
                    if (!kind.equals("plot_for_sale")) {
                        run.refuse("price", "Only a plot for sale has a price.");
                    } else if (price <= 0) {
                        run.refuse("price", "A plot for sale needs a price above 0; make it a region to take it off sale.");
                    } else {
                        run.step("price " + price, (i, v) -> ad.sale(level, i, v, actor, price));
                    }
                }
                if (cost != null || min != null || max != null) {
                    if (!kind.equals("open_for_buying")) {
                        run.refuse("cost and sizes", "Only an open area has a cost per block and sizes.");
                    } else if (k <= 0) {
                        run.refuse("cost and sizes", "An open area needs a cost above 0; make it a region to close it.");
                    } else {
                        run.step("cost and sizes", (i, v) -> ad.open(level, i, v, actor, k, mn, mx));
                    }
                }
            }
            // 2. the bounds, 3. the priority, 4. the parent
            if (set.has("box") && set.get("box").isJsonArray() && set.getAsJsonArray("box").size() == 6) {
                JsonArray b = set.getAsJsonArray("box");
                Cuboid box = new Cuboid(b.get(0).getAsInt(), b.get(1).getAsInt(), b.get(2).getAsInt(), b.get(3).getAsInt(), b.get(4).getAsInt(), b.get(5).getAsInt());
                run.step("bounds", (i, v) -> ad.redefine(level, i, v, actor, box));
            }
            if (num(set, "priority") != null) {
                int pr = (int) (long) num(set, "priority");
                run.step("priority " + pr, (i, v) -> ad.setPriority(level, i, v, actor, pr));
            }
            if (set.has("parent")) {
                String parent = str(set, "parent");
                run.step(parent.isEmpty() ? "no parent" : "parent " + parent, (i, v) -> ad.setParent(level, i, v, actor, parent.isEmpty() ? null : parent));
            }
            // 5. flags, 6. the member and owner values
            if (set.has("flags") && set.get("flags").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : set.getAsJsonObject("flags").entrySet()) {
                    String value = flagText(level, e.getValue());
                    run.step("flag " + e.getKey(), (i, v) -> ad.setFlag(level, i, v, actor, e.getKey(), value, null));
                }
            }
            if (set.has("lists") && set.get("lists").isJsonObject()) {
                for (String who : List.of("members", "owners")) {
                    JsonObject l = set.getAsJsonObject("lists").has(who) && set.getAsJsonObject("lists").get(who).isJsonObject() ? set.getAsJsonObject("lists").getAsJsonObject(who) : null;
                    if (l == null) {
                        continue;
                    }
                    for (Map.Entry<String, JsonElement> e : l.entrySet()) {
                        String value = e.getValue().isJsonNull() ? null : e.getValue().getAsString();
                        run.step(who + "' flag " + e.getKey(), (i, v) -> ad.setFlag(level, i, v, actor, e.getKey(), value, who));
                    }
                }
            }
            // 7. people
            for (String who : List.of("owners", "members")) {
                JsonObject pl = set.has(who) && set.get(who).isJsonObject() ? set.getAsJsonObject(who) : null;
                if (pl == null) {
                    continue;
                }
                boolean owner = who.equals("owners");
                for (JsonElement e : arr(pl, "add")) {
                    String name = e.getAsString();
                    UUID u = people.get(name.toLowerCase(Locale.ROOT));
                    if (u == null) {
                        run.refuse((owner ? "owner " : "member ") + name, name + " has never joined the network.");
                        continue;
                    }
                    run.step((owner ? "owner " : "member ") + name, (i, v) -> owner ? ad.addOwner(level, i, v, actor, u) : ad.addMember(level, i, v, actor, u));
                }
                for (JsonElement e : arr(pl, "remove")) {
                    UUID u;
                    try {
                        u = UUID.fromString(e.getAsString());
                    } catch (IllegalArgumentException bad) {
                        run.refuse("a player off the list", "That is not a player.");
                        continue;
                    }
                    String name = nameIn(r, u, owner);
                    run.step((owner ? "owner " : "member ") + name + " off", (i, v) -> owner ? ad.removeOwner(level, i, v, actor, u) : ad.removeMember(level, i, v, actor, u));
                }
            }
            // 8. plot settings
            if (c.has("coinTier")) {
                String tier = coinTier(c.get("coinTier"));
                if (tier == null) {
                    run.refuse("coin tier", "Not a coin tier: " + String.join(", ", BspCore.coinTiers()) + ", or default.");
                } else {
                    run.step("coin tier " + tier, (i, v) -> ad.coinTier(level, i, v, actor, tier.equals("default") ? null : tier));
                }
            }
            if (num(c, "plotLimit") != null) {
                int lim = (int) (long) num(c, "plotLimit");
                run.step("plot limit " + lim, (i, v) -> ad.plotLimit(level, i, v, actor, lim));
            }
            // 9. the mine
            JsonObject m = set.has("mine") && set.get("mine").isJsonObject() ? set.getAsJsonObject("mine") : null;
            if (m != null) {
                if (m.has("fill") && m.get("fill").isJsonArray()) {
                    List<RegionView.Fill> fill = fill(m.getAsJsonArray("fill"));
                    String filler = r != null && r.mine() != null && r.mine().filler() != null && fill.stream().anyMatch(f -> f.block().equals(r.mine().filler())) ? r.mine().filler() : null;
                    run.step("mine blocks", (i, v) -> ad.mineFill(level, i, v, actor, fill, filler));
                }
                if (num(m, "intervalSeconds") != null) {
                    int s = (int) (long) num(m, "intervalSeconds");
                    run.step("reset every " + s + " s", (i, v) -> ad.mineInterval(level, i, v, actor, s));
                }
                if (m.has("spawn")) {
                    RegionView.Location was = r != null && r.mine() != null ? r.mine().spawn() : null;
                    RegionView.Location at = null;
                    if (m.get("spawn").isJsonObject()) {
                        JsonObject sp = m.getAsJsonObject("spawn");
                        // the middle of the block, facing as before, else north (D786)
                        at = new RegionView.Location(level.dimension().location().toString(), sp.get("x").getAsInt() + 0.5, sp.get("y").getAsInt(), sp.get("z").getAsInt() + 0.5,
                                was != null ? was.yaw() : 180f, was != null ? was.pitch() : 0f);
                    }
                    RegionView.Location spawn = at;
                    run.step(spawn == null ? "players' place above the mine" : "players' place", (i, v) -> ad.mineSpawn(level, i, v, actor, spawn));
                }
            }
            // 10. the world default's border and plots in PvP worlds
            JsonObject bd = set.has("border") && set.get("border").isJsonObject() ? set.getAsJsonObject("border") : null;
            if (bd != null && !now.equals("global")) {
                run.refuse("border", "Only the world default has the world border.");
            } else if (bd != null) {
                Border was = r != null && r.world() != null ? r.world().border() : null;
                if (bd.has("size") || bd.has("x") || bd.has("z")) {
                    long size = num(bd, "size") != null ? num(bd, "size") : was == null ? 0 : was.size();
                    double x = num(bd, "x") != null ? num(bd, "x") : was == null ? 0 : was.centerX();
                    double z = num(bd, "z") != null ? num(bd, "z") : was == null ? 0 : was.centerZ();
                    Border border = size <= 0 ? null : new Border(x, z, (int) size);
                    run.step(border == null ? "no border" : "border " + size, (i, v) -> ad.border(level, v, actor, border));
                }
                if (bd.has("plotsInPvp")) {
                    String pip = plotsInPvp(bd.get("plotsInPvp"));
                    if (pip == null) {
                        run.refuse("plots in PvP worlds", "Plots in PvP worlds is allow, deny or default.");
                    } else {
                        run.step("plots in PvP worlds " + pip, (i, v) -> ad.plotsInPvp(level, v, actor, pip));
                    }
                }
            }
            // 11. the name, 12. the id last
            if (set.has("name")) {
                String name = str(set, "name");
                run.step("name", (i, v) -> ad.setName(level, i, v, actor, name));
            }
            if (set.has("newId")) {
                String newId = str(set, "newId");
                run.step("id to " + newId, (i, v) -> ad.rename(level, i, v, actor, newId));
            }
        }

        private static String nameIn(@Nullable RegionView r, UUID u, boolean owner) {
            if (r != null) {
                for (RegionView.Person p : owner ? r.owners() : r.members()) {
                    if (p.id().equals(u) && p.name() != null && !p.name().isBlank()) {
                        return p.name();
                    }
                }
            }
            return u.toString();
        }

        /** The panel's value of a flag as {@code /rg flag} takes it (null clears it). */
        @Nullable
        static String flagText(ServerLevel level, JsonElement v) {
            if (v == null || v.isJsonNull()) {
                return null;
            }
            if (v.isJsonArray()) {
                List<String> parts = new ArrayList<>();
                v.getAsJsonArray().forEach(e -> parts.add(e.getAsString()));
                return String.join(",", parts);
            }
            String s = v.getAsString().strip();
            return s.isEmpty() ? null : s; // a place as "x y z" is in this world (Region Guard's own reading)
        }

        /** A coin tier from the panel: a tier's name, {@code default}, or (panel 0.8.0) an index into BSP Core's tiers with -1 for default; null when none of these. */
        @Nullable
        static String coinTier(JsonElement e) {
            List<String> tiers = BspCore.coinTiers();
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
                int i = e.getAsInt();
                return i < 0 ? "default" : i < tiers.size() ? tiers.get(i) : null;
            }
            String s = e.isJsonPrimitive() ? e.getAsString().strip().toLowerCase(Locale.ROOT) : "";
            return s.isEmpty() || s.equals("default") ? "default" : tiers.contains(s) ? s : null;
        }

        /** Plots in PvP worlds from the panel: {@code allow}, {@code deny}, {@code default}, or (panel 0.8.0) on and off. */
        @Nullable
        static String plotsInPvp(JsonElement e) {
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean()) {
                return e.getAsBoolean() ? "allow" : "deny";
            }
            String s = e.isJsonPrimitive() ? e.getAsString().strip().toLowerCase(Locale.ROOT) : "";
            return List.of("allow", "deny", "default").contains(s) ? s : null;
        }

        private static List<RegionView.Fill> fill(JsonArray a) {
            List<RegionView.Fill> out = new ArrayList<>();
            for (JsonElement e : a) {
                JsonObject o = e.getAsJsonObject();
                out.add(new RegionView.Fill(o.get("block").getAsString(), o.get("weight").getAsInt()));
            }
            return out;
        }

        // -------------------------------------------------------------- removing, resetting, creating

        static Done remove(ServerLevel level, String id, int version, String actor) {
            return done(api().admin().remove(level, id, version, actor));
        }

        static Done resetMine(ServerLevel level, String id, String actor) {
            return done(api().admin().resetMine(level, id, actor));
        }

        /** {@code region_check} (actor null) or {@code region_create}. */
        static Done make(ServerLevel level, JsonObject act, @Nullable String actor) {
            JsonArray b = act.has("box") && act.get("box").isJsonArray() ? act.getAsJsonArray("box") : null;
            if (b == null || b.size() != 6) {
                return Done.of(false, false, "Set both corners on the map.", null, -1);
            }
            JsonObject c = act.has("claim") && act.get("claim").isJsonObject() ? act.getAsJsonObject("claim") : new JsonObject();
            JsonObject m = act.has("mine") && act.get("mine").isJsonObject() ? act.getAsJsonObject("mine") : new JsonObject();
            String parent = str(act, "parent"), name = str(act, "name");
            Long pr = num(act, "priority");
            RegionAdmin.NewRegion n = new RegionAdmin.NewRegion(str(act, "region"),
                    new Cuboid(b.get(0).getAsInt(), b.get(1).getAsInt(), b.get(2).getAsInt(), b.get(3).getAsInt(), b.get(4).getAsInt(), b.get(5).getAsInt()),
                    str(act, "type"), pr == null ? 0 : (int) (long) pr, parent.isEmpty() ? null : parent, name.isBlank() ? null : name,
                    orZero(num(c, "price")), orZero(num(c, "costPerBlock")), (int) orZero(num(c, "minSize")), (int) orZero(num(c, "maxSize")),
                    m.has("fill") && m.get("fill").isJsonArray() ? fill(m.getAsJsonArray("fill")) : List.of(), (int) orZero(num(m, "intervalSeconds")));
            return done(actor == null ? api().admin().preview(level, n) : api().admin().create(level, n, actor));
        }

        private static Done done(RegionAdmin.Result r) {
            return Done.of(r.ok(), r.stale(), r.message(), r.regionId(), r.version());
        }
    }

    // ------------------------------------------------------------------ the staff panel's arenas (SU-186)

    /** Region Guard's api that reads arenas ({@code arenas()}, its 0.10.0). Below {@link #ARENAS_API} they are read only (D905). */
    public static final int ARENAS_READ_API = 12;
    /** Region Guard's api with arena schedules and announcements (its 0.11.0): the panel's arena controls need it (D905). */
    public static final int ARENAS_API = 13;
    /** The most upcoming starts a snapshot carries, and how far ahead (D910: the board's timeline shows 12 hours). */
    public static final int NEXT_MAX = 48;
    public static final long NEXT_WITHIN_MS = 24 * 3_600_000L;
    private static int apiVersion = Integer.MIN_VALUE;
    @Nullable
    private static Integer apiForTests;
    private static volatile long arenasAt;
    private static boolean arenasHeard;
    /** Region Guard's records as JSON, by their own field names (the panel's contract, docs/API.md); nulls kept. */
    private static final com.google.gson.Gson ARENA_GSON = new com.google.gson.GsonBuilder().serializeNulls().disableHtmlEscaping().create();

    /**
     * Region Guard's {@code API_VERSION} as installed, 0 without it. Read by reflection: as an interface constant it would be
     * the number this mod was compiled against.
     */
    public static int apiVersion() {
        if (apiForTests != null) {
            return apiForTests;
        }
        if (apiVersion != Integer.MIN_VALUE) {
            return apiVersion;
        }
        if (!isLoaded()) {
            return 0; // not kept: asked again once mods are loaded
        }
        int v = 0;
        try {
            v = Class.forName("com.mrgregles.bsp_region_guard.api.RegionGuardApi").getField("API_VERSION").getInt(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            BSPServerUtilities.LOGGER.warn("BSP-Region Guard's api version could not be read: {}", e.toString());
        }
        apiVersion = v;
        return v;
    }

    /** This server can read its arenas for the panel (api {@value #ARENAS_READ_API}, Region Guard 0.10.0). */
    public static boolean arenasReadable() {
        return apiVersion() >= ARENAS_READ_API;
    }

    /** This server has schedules, announcements and every arena control (api {@value #ARENAS_API}, Region Guard 0.11.0). */
    public static boolean arenasReady() {
        return apiVersion() >= ARENAS_API;
    }

    /** Tests: as if Region Guard's api were this (0: absent; null: as installed). */
    public static void apiForTests(@Nullable Integer v) {
        apiForTests = v;
    }

    /** When an arena here last changed (a setting, a start, an end, a sign-up; ms), 0 when none has since start. */
    public static long arenasAt() {
        return arenasAt;
    }

    static void arenaChanged() {
        long now = clock.getAsLong();
        arenasAt = Math.max(now, arenasAt + 1); // always moves, so two changes in one millisecond are both seen
    }

    /**
     * One arena event as plain values, for the panel's live feed (D902): {@code event} is {@code started}, {@code ended},
     * {@code death}, {@code signup}, {@code extracted}, {@code exit} or {@code announced}; {@code detail} holds that
     * event's own fields (docs/API.md).
     */
    public record ArenaNews(String event, String dim, String arena, String arenaName, boolean raid, JsonObject detail) {
    }

    /**
     * Once, at mod start: every arena event here goes to {@code then}, and a start, an end or a sign-up moves
     * {@link #arenasAt}. Only with api {@value #ARENAS_API} (the announcements are its); false when not listening.
     */
    public static boolean listenForArenas(java.util.function.Consumer<ArenaNews> then) {
        if (arenasHeard) {
            return true;
        }
        if (!arenasReady()) {
            return false;
        }
        try {
            ArenaLive.listen(then);
            arenasHeard = true;
        } catch (RuntimeException | LinkageError e) {
            BSPServerUtilities.LOGGER.warn("BSP-Region Guard's arena events could not be heard: {}", e.toString()); // never stops the mod loading
        }
        return arenasHeard;
    }

    /** {@code arenas_list}'s data: every arena of this server whole, the terrain profiles and the loot tiers. */
    public static JsonObject arenaList(MinecraftServer server) {
        return ArenaLive.list(server);
    }

    /** One arena whole, or null when there is none by that id in that world. */
    @Nullable
    public static JsonObject arena(ServerLevel level, String id) {
        return ArenaLive.one(level, id);
    }

    /** An arena's live part, cheap enough for an open page to ask every 2 seconds (D901); null when there is no such arena. */
    @Nullable
    public static JsonObject arenaLive(ServerLevel level, String id) {
        return ArenaLive.live(level, id);
    }

    /** What a pin can grow in this world and the guards it can have (the planner's pickers). */
    public static JsonObject arenaChoices(ServerLevel level) {
        return ArenaLive.choices(level);
    }

    /** The network's arena events of the next 7 days as this server knows them, earliest first (api {@value #ARENAS_API}). */
    public static JsonArray upcoming(MinecraftServer server) {
        return ArenaLive.upcoming(server);
    }

    /** The snapshot's {@code arenaList}: each arena here in a few numbers (D901). */
    public static JsonArray arenaSummaries(MinecraftServer server) {
        return ArenaLive.summaries(server);
    }

    /** The snapshot's {@code arenasNext}: this server's own starts within {@link #NEXT_WITHIN_MS}, at most {@link #NEXT_MAX}. */
    public static JsonArray arenasNext(MinecraftServer server, long now) {
        return ArenaLive.next(server, now);
    }

    // ------------------------------------------------------------------ the arena controls (SU-187; api 13)

    /**
     * {@code arena_set}: the panel's changes to one arena's settings, applied in the order given with each call's version
     * passed to the next, stopping at the first refusal (nothing is rolled back), as a region's save does (D783). Each
     * change is an object with {@code what} and that control's own fields (docs/API.md). A spot is in the arena's world
     * (D899).
     */
    public static Done arenaSet(ServerLevel level, String id, int version, String actor, JsonArray changes) {
        return ArenaLive.set(level, id, version, actor, changes);
    }

    /** {@code arena_make}: a region made an arena (it keeps its corners). */
    public static Done arenaMake(ServerLevel level, String region, int version, String actor) {
        return ArenaLive.done(ArenaLive.arenas().make(level, region, version, actor));
    }

    /** START: a battle (or a raid's warning) of {@code seconds}, or null for the arena's last time. */
    public static Done arenaStart(ServerLevel level, String id, String actor, @Nullable Integer seconds) {
        return ArenaLive.done(ArenaLive.arenas().start(level, id, actor, seconds));
    }

    /** STOP: ends the battle or raid, or cancels a raid that is starting. */
    public static Done arenaStop(ServerLevel level, String id, String actor) {
        return ArenaLive.done(ArenaLive.arenas().stop(level, id, actor));
    }

    /** REGENERATE: regrows the terrain from {@code profile}, or null for the next. */
    public static Done arenaRegrow(ServerLevel level, String id, String actor, @Nullable String profile) {
        return ArenaLive.done(ArenaLive.arenas().regrow(level, id, actor, profile));
    }

    /** CRASHED: a fighter or raider who logged out, by name, is not penalised or keeps their found loot. */
    public static Done arenaCrashed(ServerLevel level, String actor, String playerName) {
        return ArenaLive.done(ArenaLive.arenas().markCrashed(level, actor, playerName));
    }

    /** SIGN UP: a player online on this server, for the arena's next raid. */
    public static Done arenaSignUp(ServerLevel level, String id, String actor, UUID player) {
        return ArenaLive.done(ArenaLive.arenas().signUp(level, id, actor, player));
    }

    /** CANCEL: a player taken off whatever raid sign-up they are on. */
    public static Done arenaSignUpCancel(ServerLevel level, String actor, UUID player) {
        return ArenaLive.done(ArenaLive.arenas().cancelSignUp(level, actor, player));
    }

    // ------------------------------------------------------------------ profiles, loot tiers and raid stashes (SU-188)

    /** This server's terrain profiles and loot tiers, as {@code arenas_list} sends them (D904: each server has its own). */
    public static JsonObject arenaShared() {
        return ArenaLive.shared();
    }

    /**
     * {@code arena_profile}: {@code op} is {@code create} ({@code name}), {@code copy} ({@code from}, {@code name}),
     * {@code delete} ({@code profile}), {@code set} ({@code profile}, {@code setting} as {@code /rg arena profile set}
     * takes it) or {@code structures} ({@code profile}, {@code edit}, {@code index}, {@code value}). No version: a profile
     * is shared by every arena of the server.
     */
    public static Done arenaProfile(ServerLevel level, String actor, String op, JsonObject a) {
        return ArenaLive.profile(level, actor, op, a);
    }

    /** {@code arena_loot_tier}: a loot tier's {@code name}, {@code chest}, {@code add}, {@code remove} or {@code scale}. */
    public static Done arenaLootTier(ServerLevel level, String actor, String tier, String edit, String value) {
        return ArenaLive.done(ArenaLive.arenas().editLootTier(level, actor, tier, edit, value));
    }

    /** Copies of a player's raid stash on this server, oldest first. */
    public static List<net.minecraft.world.item.ItemStack> stash(MinecraftServer server, UUID player) {
        return ArenaLive.arenas().stash(server, player);
    }

    /** A player's raid record on this server, by Region Guard's own field names. */
    public static JsonObject raidRecord(MinecraftServer server, UUID player) {
        return ArenaLive.tree(ArenaLive.arenas().record(server, player));
    }

    public static Done stashAdd(MinecraftServer server, String actor, UUID player, List<net.minecraft.world.item.ItemStack> stacks) {
        return ArenaLive.done(ArenaLive.arenas().addToStash(server, actor, player, stacks));
    }

    /** Removes stack {@code index} (from 0) if it is still {@code expected} (item, tags and count). */
    public static Done stashRemove(MinecraftServer server, String actor, UUID player, int index, net.minecraft.world.item.ItemStack expected) {
        return ArenaLive.done(ArenaLive.arenas().removeFromStash(server, actor, player, index, expected));
    }

    public static Done stashClear(MinecraftServer server, String actor, UUID player) {
        return ArenaLive.done(ArenaLive.arenas().clearStash(server, actor, player));
    }

    /** An arena's summary from its JSON (works for any api from {@value #ARENAS_READ_API}: missing parts read as none). */
    static JsonObject summary(JsonObject a) {
        JsonObject s = new JsonObject();
        for (String k : List.of("id", "name", "dimension", "mode", "shape")) {
            s.addProperty(k, text(a, k));
        }
        s.addProperty("version", whole(a, "version"));
        JsonObject live = obj(a, "live");
        s.addProperty("running", live != null && live.has("running") && live.get("running").getAsBoolean());
        for (String k : List.of("secondsLeft", "startsIn", "autoStartIn")) {
            s.addProperty(k, live == null ? -1 : whole(live, k));
        }
        int fighting = 0, fighters = 0;
        for (JsonElement e : items(live, "fighters")) {
            fighters++;
            if ("in".equals(text(e.getAsJsonObject(), "state"))) {
                fighting++;
            }
        }
        int raiders = 0, out = 0;
        for (JsonElement e : items(live, "raiders")) {
            raiders++;
            if ("out".equals(text(e.getAsJsonObject(), "how"))) {
                out++;
            }
        }
        s.addProperty("fighters", fighters);
        s.addProperty("fighting", fighting);
        s.addProperty("raiders", raiders);
        s.addProperty("raidersOut", out);
        s.addProperty("signedUp", items(live, "signedUp").size());
        s.addProperty("extracting", items(live, "extracting").size());
        JsonObject terrain = obj(a, "terrain");
        s.addProperty("regrowing", terrain == null ? -1 : whole(terrain, "regrowing"));
        JsonObject schedule = obj(a, "schedule");
        s.addProperty("nextStart", schedule == null ? -1 : whole(schedule, "nextStart"));
        s.addProperty("minPlayers", schedule == null ? 0 : whole(schedule, "minPlayers"));
        JsonObject raid = obj(a, "raid");
        if (raid != null) {
            s.addProperty("raidMin", whole(raid, "min"));
        }
        return s;
    }

    /** A player's name: online here, else this server's own cache of profiles (never asked of Mojang); the id when unknown. */
    public static String nameOf(MinecraftServer server, @Nullable UUID id) {
        if (id == null) {
            return "";
        }
        net.minecraft.server.level.ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != null) {
            return p.getGameProfile().getName();
        }
        try {
            net.minecraft.server.players.GameProfileCache cache = server.getProfileCache();
            if (cache != null) {
                java.util.Optional<com.mojang.authlib.GameProfile> g = cache.get(id);
                if (g.isPresent() && g.get().getName() != null) {
                    return g.get().getName();
                }
            }
        } catch (RuntimeException ignored) {
            // no name: the id
        }
        return id.toString();
    }

    // ------------------------------------------------------------------ Region Guard's arena types, loaded only with api 12

    private static final class ArenaLive {
        private ArenaLive() {
        }

        private static com.mrgregles.bsp_region_guard.api.ArenaService arenas() {
            return RegionGuardApi.get().arenas();
        }

        static JsonObject tree(Object record) {
            return ARENA_GSON.toJsonTree(record).getAsJsonObject();
        }

        static void listen(java.util.function.Consumer<ArenaNews> then) {
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, com.mrgregles.bsp_region_guard.api.event.ArenaEvent.class, e -> {
                try {
                    ArenaNews n = news(e);
                    if (n == null) {
                        return;
                    }
                    if (n.event().equals("started") || n.event().equals("ended") || n.event().equals("signup")) {
                        arenaChanged();
                    }
                    then.accept(n);
                } catch (RuntimeException | LinkageError x) {
                    // nothing thrown here may reach Region Guard's battle or raid
                    BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: an arena event did not reach the staff panel: {}", x.toString());
                }
            });
        }

        @Nullable
        static ArenaNews news(com.mrgregles.bsp_region_guard.api.event.ArenaEvent e) {
            MinecraftServer server = e.level().getServer();
            JsonObject d = new JsonObject();
            String ev;
            if (e instanceof com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Started s) {
                ev = "started";
                d.addProperty("seconds", s.seconds());
                d.add("fighters", names(server, s.fighters()));
            } else if (e instanceof com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Ended en) {
                ev = "ended";
                d.addProperty("reason", en.reason().name());
                d.add("places", names(server, en.places()));
            } else if (e instanceof com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Death de) {
                ev = "death";
                player(d, de.player(), de.playerName());
                d.addProperty("killer", de.killer() == null ? "" : de.killer().toString());
                d.addProperty("killerName", de.killer() == null ? "" : nameOf(server, de.killer()));
            } else if (e instanceof com.mrgregles.bsp_region_guard.api.event.ArenaEvent.SignUp su) {
                ev = "signup";
                player(d, su.player(), su.playerName());
                d.addProperty("change", su.change().name());
                d.addProperty("signedUp", su.signedUp());
            } else if (e instanceof com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Extracted ex) {
                ev = "extracted";
                player(d, ex.player(), ex.playerName());
                d.addProperty("stacks", ex.stacks());
                d.addProperty("used", ex.used());
                d.addProperty("slots", ex.slots());
                d.addProperty("point", ex.point());
            } else if (e instanceof com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Exit x) {
                ev = "exit";
                player(d, x.player(), x.playerName());
                d.addProperty("how", x.how().name());
                d.addProperty("kept", x.kept());
                d.addProperty("lost", x.lost());
            } else if (e instanceof com.mrgregles.bsp_region_guard.api.event.ArenaEvent.Announced an) {
                ev = "announced";
                d.addProperty("stage", an.stage());
                d.addProperty("startMillis", an.startMillis());
                d.addProperty("reach", an.reach());
                d.addProperty("text", an.text());
            } else {
                return null; // a kind this build does not know: not sent
            }
            return new ArenaNews(ev, e.level().dimension().location().toString(), e.arenaId(), e.arenaName(), e.raid(), d);
        }

        private static void player(JsonObject d, UUID id, String name) {
            d.addProperty("player", id == null ? "" : id.toString());
            d.addProperty("playerName", name == null ? "" : name);
        }

        /** At most 64 names, in the order given. */
        private static JsonArray names(MinecraftServer server, java.util.Collection<UUID> ids) {
            JsonArray out = new JsonArray();
            for (UUID id : ids) {
                if (out.size() >= 64) {
                    break;
                }
                out.add(nameOf(server, id));
            }
            return out;
        }

        static JsonObject list(MinecraftServer server) {
            JsonArray all = new JsonArray();
            String zone = "";
            for (ServerLevel level : server.getAllLevels()) {
                for (Object a : arenas().all(level)) {
                    JsonObject t = tree(a);
                    all.add(t);
                    JsonObject sc = obj(t, "schedule");
                    if (zone.isEmpty() && sc != null) {
                        zone = text(sc, "zone");
                    }
                }
            }
            JsonArray profiles = new JsonArray(), tiers = new JsonArray();
            arenas().profiles().forEach(p -> profiles.add(tree(p)));
            arenas().lootTiers().forEach(t -> tiers.add(tree(t)));
            JsonObject out = new JsonObject();
            out.addProperty("v", 1);
            out.addProperty("api", apiVersion());
            out.addProperty("rg", RegionGuardApi.get().modVersion());
            out.addProperty("zone", zone);
            out.add("arenas", all);
            out.add("profiles", profiles);
            out.add("lootTiers", tiers);
            return out;
        }

        @Nullable
        static JsonObject one(ServerLevel level, String id) {
            Object a = arenas().get(level, id);
            return a == null ? null : tree(a);
        }

        @Nullable
        static JsonObject live(ServerLevel level, String id) {
            JsonObject a = one(level, id);
            if (a == null) {
                return null;
            }
            JsonObject out = new JsonObject();
            out.addProperty("version", whole(a, "version"));
            out.add("live", a.has("live") ? a.get("live") : com.google.gson.JsonNull.INSTANCE);
            JsonObject terrain = obj(a, "terrain");
            out.addProperty("regrowing", terrain == null ? -1 : whole(terrain, "regrowing"));
            JsonArray points = new JsonArray();
            JsonObject raid = obj(a, "raid");
            for (JsonElement p : items(raid, "points")) {
                JsonObject one = new JsonObject();
                one.addProperty("kind", text(p.getAsJsonObject(), "kind"));
                one.addProperty("state", text(p.getAsJsonObject(), "state"));
                points.add(one);
            }
            out.add("points", points);
            JsonObject schedule = obj(a, "schedule");
            out.addProperty("nextStart", schedule == null ? -1 : whole(schedule, "nextStart"));
            return out;
        }

        static JsonObject choices(ServerLevel level) {
            JsonObject out = new JsonObject();
            JsonArray s = new JsonArray(), bosses = new JsonArray(), mobs = new JsonArray();
            arenas().structures(level).forEach(s::add);
            arenas().guardChoices(true).forEach(bosses::add);
            arenas().guardChoices(false).forEach(mobs::add);
            out.add("structures", s);
            out.add("bosses", bosses);
            out.add("mobs", mobs);
            return out;
        }

        static JsonArray upcoming(MinecraftServer server) {
            JsonArray out = new JsonArray();
            arenas().upcoming(server).forEach(u -> out.add(tree(u)));
            return out;
        }

        static JsonArray summaries(MinecraftServer server) {
            JsonArray out = new JsonArray();
            for (ServerLevel level : server.getAllLevels()) {
                for (Object a : arenas().all(level)) {
                    out.add(summary(tree(a)));
                }
            }
            return out;
        }

        // -------------------------------------------------------------- the controls (SU-187)

        static Done done(RegionAdmin.Result r) {
            return Done.of(r.ok(), r.stale(), r.message(), r.regionId(), r.version());
        }

        static Done set(ServerLevel level, String id, int version, String actor, JsonArray changes) {
            com.mrgregles.bsp_region_guard.api.ArenaService s = arenas();
            if (s.get(level, id) == null) {
                return Done.of(false, false, "There is no arena " + id + " in " + level.dimension().location() + " any more.", null, -1);
            }
            Live.Run run = new Live.Run(id, version);
            for (JsonElement e : changes) {
                String what = cut(e.isJsonObject() ? str(e.getAsJsonObject(), "what") : "", 40); // into the answer and the Action Log: never a panel's long text
                try {
                    change(level, actor, s, e.getAsJsonObject(), what, run);
                } catch (RuntimeException x) { // a field missing or of the wrong kind: it stops there, as a refusal would
                    run.refuse(what.isEmpty() ? "a change" : what, "The panel's " + (what.isEmpty() ? "change" : what) + " could not be read ("
                            + (x.getMessage() == null || x.getMessage().isBlank() ? x.getClass().getSimpleName() : cut(x.getMessage(), 80)) + ").");
                }
            }
            return run.done();
        }

        /** One change: its fields read first (a bad one throws before Region Guard is asked), then the call as a step. */
        private static void change(ServerLevel level, String actor, com.mrgregles.bsp_region_guard.api.ArenaService s, JsonObject c, String what, Live.Run run) {
            switch (what) {
                // BATTLE
                case "mode" -> {
                    boolean extraction = flag(c, "extraction");
                    run.step(extraction ? "mode extraction" : "mode PvP", (i, v) -> s.setMode(level, i, v, actor, extraction));
                }
                case "pvp" -> {
                    boolean on = flag(c, "on");
                    run.step("PvP between battles " + onOff(on), (i, v) -> s.setPvp(level, i, v, actor, on));
                }
                case "shape" -> {
                    String shape = str(c, "shape");
                    run.step("shape " + shape, (i, v) -> s.setShape(level, i, v, actor, shape));
                }
                case "height" -> {
                    int bottom = need(c, "bottom"), top = need(c, "top");
                    run.step("height " + bottom + " to " + top, (i, v) -> s.setHeight(level, i, v, actor, bottom, top));
                }
                case "exit" -> {
                    RegionView.Location spot = spot(level, c, null); // read first; its facing, when none was sent, is the exit's as it is by then
                    run.step(spot == null ? "no exit spot" : "exit spot " + at(spot), (i, v) -> {
                        com.mrgregles.bsp_region_guard.api.ArenaInfo now = s.get(level, i);
                        return s.setExit(level, i, v, actor, spot == null ? null : spot(level, c, now == null || now.battle() == null ? null : now.battle().exit()));
                    });
                }
                case "combat_log" -> {
                    boolean on = flag(c, "on");
                    run.step("combat log " + onOff(on), (i, v) -> s.setCombatLog(level, i, v, actor, on));
                }
                case "login_time" -> {
                    int seconds = need(c, "seconds");
                    run.step("login time " + seconds + " s", (i, v) -> s.setLoginTime(level, i, v, actor, seconds));
                }
                // PODIUM & SKY
                case "podium" -> {
                    int place = need(c, "place");
                    RegionView.Location spot = spot(level, c, null);
                    run.step(spot == null ? "no podium spot " + place : "podium spot " + place + " " + at(spot), (i, v) -> {
                        com.mrgregles.bsp_region_guard.api.ArenaInfo now = s.get(level, i);
                        com.mrgregles.bsp_region_guard.api.ArenaInfo.Podium p = now == null ? null : now.podium();
                        return s.setPodium(level, i, v, actor, place, spot == null ? null : spot(level, c, p == null ? null : place == 1 ? p.first() : place == 2 ? p.second() : place == 3 ? p.third() : null));
                    });
                }
                case "announce" -> {
                    String announce = str(c, "announce");
                    run.step("winners' line " + announce, (i, v) -> s.setAnnounce(level, i, v, actor, announce));
                }
                case "sky" -> {
                    String setting = str(c, "setting").strip();
                    run.step("sky timer " + setting, (i, v) -> s.sky(level, i, v, actor, setting));
                }
                // CAMERAS
                case "camera_add" -> {
                    RegionView.Location spot = spot(level, c, null);
                    if (spot == null) {
                        throw new IllegalArgumentException("a camera needs a spot");
                    }
                    String name = str(c, "name").strip();
                    run.step("camera " + (name.isEmpty() ? "" : name + " ") + at(spot), (i, v) -> s.addCamera(level, i, v, actor, spot, name.isEmpty() ? null : name));
                }
                case "camera_delete" -> {
                    int number = need(c, "number");
                    run.step("camera " + number + " deleted", (i, v) -> s.deleteCamera(level, i, v, actor, number));
                }
                case "camera_rename" -> {
                    int number = need(c, "number");
                    String name = str(c, "name").strip();
                    run.step("camera " + number + " named " + name, (i, v) -> s.renameCamera(level, i, v, actor, number, name));
                }
                // INSURANCE
                case "tier_add" -> run.step("an insurance tier", (i, v) -> s.addInsuranceTier(level, i, v, actor));
                case "tier_set" -> {
                    int number = need(c, "number");
                    String field = str(c, "field"), value = value(c, "value");
                    run.step("insurance tier " + number + " " + field + " " + value, (i, v) -> s.setInsuranceTier(level, i, v, actor, number, field, value));
                }
                case "tier_delete" -> {
                    int number = need(c, "number");
                    run.step("insurance tier " + number + " deleted", (i, v) -> s.deleteInsuranceTier(level, i, v, actor, number));
                }
                // TERRAIN
                case "profile_use" -> {
                    String profile = str(c, "profile");
                    boolean on = flag(c, "on");
                    run.step("terrain profile " + profile + " " + onOff(on), (i, v) -> s.useProfile(level, i, v, actor, profile, on));
                }
                case "profiles_random" -> {
                    boolean random = flag(c, "random");
                    run.step(random ? "terrain profiles at random" : "terrain profiles in turn", (i, v) -> s.setRandomProfiles(level, i, v, actor, random));
                }
                case "reroll" -> run.step("a new seed", (i, v) -> s.reroll(level, i, v, actor));
                // the planner
                case "pin_add" -> {
                    String structure = str(c, "structure");
                    int x = need(c, "x"), z = need(c, "z");
                    run.step("pin " + structure + " at " + x + " " + z, (i, v) -> s.pin(level, i, v, actor, structure, x, z));
                }
                case "pin_edit" -> {
                    int index = need(c, "index");
                    String edit = cut(str(c, "edit"), 16), value = cut(given(c, "value"), 80);
                    run.step(("pin " + index + " " + edit + " " + value).strip(), (i, v) -> s.editPin(level, i, v, actor, index, edit, value));
                }
                case "guards" -> {
                    int pin = need(c, "pin");
                    String edit = cut(str(c, "edit"), 16), value = cut(given(c, "value"), 80);
                    run.step(("pin " + pin + " guards " + edit + " " + value).strip(), (i, v) -> s.editGuards(level, i, v, actor, pin, edit, value));
                }
                // EXTRACTION
                case "raid" -> {
                    String setting = str(c, "setting"), value = value(c, "value");
                    run.step("raid " + setting + " " + value, (i, v) -> s.raidSetting(level, i, v, actor, setting, value));
                }
                case "point_add" -> {
                    String kind = str(c, "kind"), place = str(c, "place");
                    int x = need(c, "x"), z = need(c, "z");
                    run.step("raid point " + kind + " at " + x + " " + z, (i, v) -> s.addRaidPoint(level, i, v, actor, kind, x, z, place.isBlank() ? null : place));
                }
                case "point_move" -> {
                    int number = need(c, "number"), x = need(c, "x"), z = need(c, "z");
                    run.step("raid point " + number + " to " + x + " " + z, (i, v) -> s.moveRaidPoint(level, i, v, actor, number, x, z));
                }
                case "point_place" -> {
                    int number = need(c, "number");
                    String place = str(c, "place");
                    run.step("raid point " + number + " place " + place, (i, v) -> s.setRaidPointPlace(level, i, v, actor, number, place));
                }
                case "point_delete" -> {
                    int number = need(c, "number");
                    run.step("raid point " + number + " deleted", (i, v) -> s.deleteRaidPoint(level, i, v, actor, number));
                }
                // SCHEDULE (D908): times in the network's zone, numbers from 1
                case "time_add" -> {
                    String time = str(c, "time").strip();
                    List<String> days = strings(c, "days");
                    int length = c.has("length") ? need(c, "length") : 0;
                    run.step("start time " + time + daysText(days), (i, v) -> s.addScheduleTime(level, i, v, actor, time, days, length));
                }
                case "time_edit" -> {
                    int number = need(c, "number");
                    String time = str(c, "time").strip();
                    List<String> days = strings(c, "days");
                    int length = c.has("length") ? need(c, "length") : 0;
                    run.step("start time " + number + " to " + time + daysText(days), (i, v) -> s.editScheduleTime(level, i, v, actor, number, time, days, length));
                }
                case "time_delete" -> {
                    int number = need(c, "number");
                    run.step("start time " + number + " deleted", (i, v) -> s.deleteScheduleTime(level, i, v, actor, number));
                }
                case "warnings" -> {
                    if (!c.has("minutes") || !c.get("minutes").isJsonArray()) {
                        throw new IllegalArgumentException("no minutes");
                    }
                    if (c.getAsJsonArray("minutes").size() > 4) {
                        throw new IllegalArgumentException("at most four warnings");
                    }
                    List<Integer> minutes = new ArrayList<>();
                    for (JsonElement m : c.getAsJsonArray("minutes")) {
                        minutes.add(m.getAsInt());
                    }
                    boolean atStart = flag(c, "atStart");
                    List<String> said = new ArrayList<>();
                    minutes.forEach(m -> said.add(m + " min"));
                    if (atStart) {
                        said.add("at the start");
                    }
                    run.step(said.isEmpty() ? "no warnings" : "warnings " + String.join(", ", said), (i, v) -> s.setWarnings(level, i, v, actor, minutes, atStart));
                }
                case "reach" -> {
                    String reach = str(c, "reach");
                    run.step("announcements " + reach, (i, v) -> s.setReach(level, i, v, actor, reach));
                }
                case "min_players" -> {
                    int players = need(c, "players");
                    run.step("at least " + players + (players == 1 ? " player" : " players"), (i, v) -> s.setMinPlayers(level, i, v, actor, players));
                }
                default -> run.refuse(what.isEmpty() ? "a change" : what, "This server does not know the change \"" + what + "\"; is it on the same version as the panel?");
            }
        }

        /**
         * A change's {@code spot} in the arena's world (D899): null for JSON null (clear it). x, y and z as sent; a facing
         * not sent stays as it was, else north and level (D786).
         */
        @Nullable
        private static RegionView.Location spot(ServerLevel level, JsonObject c, @Nullable RegionView.Location was) {
            if (!c.has("spot")) {
                throw new IllegalArgumentException("no spot");
            }
            if (c.get("spot").isJsonNull()) {
                return null;
            }
            JsonObject o = c.getAsJsonObject("spot");
            double x = o.get("x").getAsDouble(), y = o.get("y").getAsDouble(), z = o.get("z").getAsDouble();
            float yaw = o.has("yaw") && !o.get("yaw").isJsonNull() ? o.get("yaw").getAsFloat() : was != null ? was.yaw() : 180f;
            float pitch = o.has("pitch") && !o.get("pitch").isJsonNull() ? o.get("pitch").getAsFloat() : was != null ? was.pitch() : 0f;
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw) || !Float.isFinite(pitch) || pitch < -90f || pitch > 90f) {
                throw new IllegalArgumentException("not a spot");
            }
            return new RegionView.Location(level.dimension().location().toString(), x, y, z, yaw, pitch);
        }

        private static String daysText(List<String> days) {
            return days.isEmpty() ? " every day" : " on " + String.join(", ", days);
        }

        static JsonObject shared() {
            JsonArray profiles = new JsonArray(), tiers = new JsonArray();
            arenas().profiles().forEach(p -> profiles.add(tree(p)));
            arenas().lootTiers().forEach(t -> tiers.add(tree(t)));
            JsonObject out = new JsonObject();
            out.add("profiles", profiles);
            out.add("lootTiers", tiers);
            return out;
        }

        static Done profile(ServerLevel level, String actor, String op, JsonObject a) {
            com.mrgregles.bsp_region_guard.api.ArenaService s = arenas();
            return switch (op) {
                case "create" -> done(s.createProfile(level, actor, str(a, "name").strip()));
                case "copy" -> done(s.copyProfile(level, actor, str(a, "from"), str(a, "name").strip()));
                case "delete" -> done(s.deleteProfile(level, actor, str(a, "profile")));
                case "set" -> done(s.setProfile(level, actor, str(a, "profile"), str(a, "setting").strip()));
                case "structures" -> {
                    Long index = num(a, "index");
                    boolean adds = str(a, "edit").equals("add");
                    if (!adds && (index == null || index < 0 || index > Integer.MAX_VALUE)) {
                        yield Done.of(false, false, "Which of the profile's structures was not said.", null, -1); // never the first one by default (audit)
                    }
                    yield done(s.editRandomStructures(level, actor, str(a, "profile"), str(a, "edit"), index == null ? 0 : (int) (long) index, value(a, "value")));
                }
                default -> Done.of(false, false, "This server does not know the profile change \"" + op + "\"; is it on the same version as the panel?", null, -1);
            };
        }

        private static String at(RegionView.Location l) {
            return "at " + (int) Math.floor(l.x()) + " " + (int) Math.floor(l.y()) + " " + (int) Math.floor(l.z());
        }

        static JsonArray next(MinecraftServer server, long now) {
            java.util.Set<String> mine = new java.util.HashSet<>();
            for (ServerLevel level : server.getAllLevels()) {
                for (com.mrgregles.bsp_region_guard.api.ArenaInfo a : arenas().all(level)) {
                    mine.add(level.dimension().location() + "|" + a.id());
                }
            }
            JsonArray out = new JsonArray();
            for (com.mrgregles.bsp_region_guard.api.ArenaInfo.Upcoming u : arenas().upcoming(server)) {
                if (out.size() >= NEXT_MAX) {
                    break;
                }
                if (mine.contains(u.dimension() + "|" + u.arenaId()) && u.startMillis() >= now - 60_000L && u.startMillis() <= now + NEXT_WITHIN_MS) {
                    out.add(tree(u));
                }
            }
            return out;
        }
    }

    // ------------------------------------------------------------------ JSON helpers (no Region Guard types)

    static final String GLOBAL = "__global__";

    @Nullable
    private static JsonObject obj(@Nullable JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonObject() ? o.getAsJsonObject(k) : null;
    }

    private static JsonArray items(@Nullable JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonArray() ? o.getAsJsonArray(k) : new JsonArray();
    }

    private static String text(@Nullable JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static long whole(@Nullable JsonObject o, String k) {
        try {
            return o != null && o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsJsonPrimitive().isNumber() ? o.get(k).getAsLong() : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    @Nullable
    private static Long num(JsonObject o, String k) {
        try {
            return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsJsonPrimitive().isNumber() ? o.get(k).getAsLong() : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** A list of text ({@code days}); none when absent. */
    private static List<String> strings(JsonObject o, String k) {
        List<String> out = new ArrayList<>();
        if (o.has(k) && !o.get(k).isJsonNull()) {
            if (o.getAsJsonArray(k).size() > 7) {
                throw new IllegalArgumentException("too many " + k);
            }
            for (JsonElement e : o.getAsJsonArray(k)) {
                out.add(cut(e.getAsString().strip().toLowerCase(Locale.ROOT), 8));
            }
        }
        return out;
    }

    /** A whole number that must be there. */
    private static int need(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonPrimitive() || !o.get(k).getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("no " + k);
        }
        double d = o.get(k).getAsDouble();
        if (d != Math.rint(d) || Math.abs(d) > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(k + " is not a whole number");
        }
        return (int) d;
    }

    /** True or false that must be there. */
    private static boolean flag(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonPrimitive() || !o.get(k).getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("no " + k);
        }
        return o.get(k).getAsBoolean();
    }

    /** A value as Region Guard's commands take it: text or a number as written, true and false as on and off; "" when absent. */
    private static String value(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonPrimitive()) {
            return "";
        }
        return o.get(k).getAsJsonPrimitive().isBoolean() ? onOff(o.get(k).getAsBoolean()) : o.get(k).getAsString().strip();
    }

    /** As {@link #value}, but it must be there (an empty text is a value; a missing field never is: audit). */
    private static String given(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonPrimitive()) {
            throw new IllegalArgumentException("no " + k);
        }
        return value(o, k);
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    private static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    private static long orZero(@Nullable Long v) {
        return v == null ? 0 : v;
    }

    private static JsonArray arr(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonArray() ? o.getAsJsonArray(k) : new JsonArray();
    }
}
