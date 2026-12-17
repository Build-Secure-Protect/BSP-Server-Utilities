package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * The MODS tab's CHECK (SU-248; D1043, D1046, D1047; set CG R6): what bsp-deployer's key sees, each server matched to a
 * BSP server by the Pterodactyl UUID in its mod list, its state, whether each node's Wings answers, and what the key may
 * do. A server is ready for the MODS tab only when the key has every permission the tab uses there and none that would
 * let it delete files, and is no administrator's or owner's key. One answer is kept for 10 seconds, so pressing CHECK
 * again does not spend Pterodactyl's allowance.
 */
public final class ModsCheck {
    /** What the MODS tab uses on a server (D1047): list, download, upload and make folders, move, start and stop, the console fallback. */
    public static final List<String> REQUIRED = List.of("file.read", "file.read-content", "file.create", "file.update", "control.start", "control.stop",
            "control.console");
    /** Given to bsp-deployer and harmless: restart (D1047) and the console's live view. */
    public static final Set<String> FINE = Set.of("control.restart", "websocket.connect");
    /** More than the design allows: a key that could delete or reach the files another way (D1047: no delete, no SFTP). */
    public static final Set<String> BLOCKING = Set.of("file.delete", "file.sftp", "file.archive");
    public static final long KEEP_MS = 10_000L;

    private final Ptero ptero;
    private final String whyNot;
    private final PanelStore store;
    private final byte[] key;
    private final LongSupplier clock;
    private JsonObject last;
    private long lastAt = Long.MIN_VALUE;

    /** {@code ptero} null when {@code whyNot} says why (the variables); {@code key} the action key the mod lists are signed with. */
    public ModsCheck(Ptero ptero, String whyNot, PanelStore store, byte[] key, LongSupplier clock) {
        this.ptero = ptero;
        this.whyNot = whyNot;
        this.store = store;
        this.key = key;
        this.clock = clock;
    }

    public Ptero ptero() {
        return ptero;
    }

    /** The action key the mod lists are signed with (the planner reads them too). */
    public byte[] key() {
        return key;
    }

    public String whyNot() {
        return ptero == null ? whyNot : null;
    }

    /** The check, from the last 10 seconds unless {@code fresh}. */
    public synchronized JsonObject run(boolean fresh) {
        long now = clock.getAsLong();
        if (!fresh && last != null && now - lastAt < KEEP_MS) {
            return last;
        }
        last = check(now);
        lastAt = now;
        return last;
    }

    private static JsonObject refused(long now, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("ready", false);
        o.addProperty("at", now);
        o.addProperty("message", message);
        return o;
    }

    private JsonObject check(long now) {
        if (ptero == null) {
            return refused(now, "The MODS tab cannot reach Pterodactyl: " + whyNot + ". Set them on BSP-Staff-Panel's Startup page, then restart the panel.");
        }
        ModLists.Read lists;
        try {
            lists = ModLists.read(store, key);
        } catch (Exception e) {
            return refused(now, "The game servers' mod lists could not be read (" + e.getMessage() + "): is the grant on web_mods there (the setup guide, part 5)?");
        }
        List<Ptero.Server> servers;
        try {
            servers = ptero.servers();
        } catch (Ptero.Failed f) {
            return refused(now, f.status() == 401 || f.status() == 403
                    ? "Pterodactyl refused bsp-deployer's key (" + f.status() + "): check PTERO_DEPLOY_KEY, and that the key's allowed IPs include the panel's."
                    : "Pterodactyl could not be asked: " + f.getMessage());
        }
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("at", now);
        boolean allReady = !servers.isEmpty();
        JsonArray rows = new JsonArray();
        Map<String, String> nodeServer = new LinkedHashMap<>();
        List<String> seenUuids = new ArrayList<>();
        int matched = 0;
        for (Ptero.Server s : servers) {
            JsonObject r = new JsonObject();
            r.addProperty("identifier", s.identifier());
            r.addProperty("uuid", s.uuid());
            r.addProperty("name", s.name());
            r.addProperty("node", s.node());
            ModLists.ModList list = lists.byPtero(s.uuid());
            seenUuids.add(s.uuid());
            r.addProperty("bsp", list == null ? "" : list.server());
            if (list != null) {
                r.addProperty("modListAt", list.atMs());
                r.addProperty("jars", list.jars().size());
                matched++;
            }
            String state;
            try {
                state = ptero.state(s.identifier()).name().toLowerCase();
            } catch (Ptero.Failed f) {
                state = "unknown";
                r.addProperty("stateError", f.getMessage());
            }
            r.addProperty("state", state);
            JsonArray problems = new JsonArray(), warnings = new JsonArray();
            problems(s).forEach(problems::add);
            extras(s).forEach(warnings::add);
            if (list == null) {
                warnings.add("No mod list names this server: it is not a BSP game server, or its Server Utilities is older than 0.34.0 or has not started since.");
            }
            r.add("problems", problems);
            r.add("warnings", warnings);
            boolean ready = problems.isEmpty();
            r.addProperty("ready", ready);
            if (list != null && !ready) {
                allReady = false;
            }
            rows.add(r);
            nodeServer.putIfAbsent(s.node(), s.identifier());
        }
        o.add("servers", rows);

        JsonArray nodes = new JsonArray();
        int reached = 0;
        for (Map.Entry<String, String> n : nodeServer.entrySet()) {
            Ptero.Reach x = ptero.wings(n.getValue());
            JsonObject j = new JsonObject();
            j.addProperty("node", n.getKey());
            j.addProperty("reached", x.reached());
            j.addProperty("ms", x.ms());
            j.addProperty("message", x.message());
            nodes.add(j);
            if (x.reached()) {
                reached++;
            } else {
                allReady = false;
            }
        }
        o.add("nodes", nodes);

        JsonArray unseen = new JsonArray(); // BSP servers whose Pterodactyl server the key cannot see
        for (ModLists.ModList l : lists.lists()) {
            if (l.ptero().isEmpty() || !seenUuids.contains(l.ptero())) {
                JsonObject u = new JsonObject();
                u.addProperty("bsp", l.server());
                u.addProperty("modListAt", l.atMs());
                u.addProperty("message", l.ptero().isEmpty() ? l.server() + " is not run by Pterodactyl (its mod list has no P_SERVER_UUID): the MODS tab cannot update it."
                        : "bsp-deployer cannot see " + l.server() + "'s Pterodactyl server: add it as a subuser there.");
                unseen.add(u);
            }
        }
        o.add("unseen", unseen);
        JsonArray dropped = new JsonArray();
        lists.dropped().forEach(dropped::add);
        o.add("dropped", dropped);

        JsonObject may = new JsonObject(); // set CG R6's line: on every server the key sees, or (delete) on any
        may.addProperty("files", allHave(servers, "file.read", "file.read-content", "file.create", "file.update"));
        may.addProperty("power", allHave(servers, "control.start", "control.stop"));
        may.addProperty("restart", allHave(servers, "control.restart"));
        may.addProperty("console", allHave(servers, "control.console"));
        may.addProperty("delete", servers.stream().anyMatch(s -> s.owner() || s.permissions().contains("*") || s.permissions().contains("file.delete")));
        o.add("may", may);

        o.addProperty("ready", allReady && matched > 0);
        o.addProperty("message", servers.isEmpty() ? "The key works, but bsp-deployer sees no servers: add it as a subuser on each game server."
                : "The key works: bsp-deployer sees " + servers.size() + " server" + (servers.size() == 1 ? "" : "s") + ", " + matched + " matched to a BSP server's mod list"
                + "; Wings " + reached + " of " + nodeServer.size() + ".");
        return o;
    }

    /** What stops the MODS tab on this server (D1047): permissions missing, too many, an owner's or administrator's key. Empty when ready. */
    public static List<String> problems(Ptero.Server s) {
        List<String> out = new ArrayList<>();
        List<String> perms = s.permissions();
        if (s.owner() || perms.contains("*")) {
            out.add("The key is " + (s.owner() ? "this server's owner's" : "an administrator's") + ": the MODS tab takes only bsp-deployer's, a subuser with the permissions it needs.");
            return out;
        }
        List<String> missing = REQUIRED.stream().filter(p -> !perms.contains(p)).toList();
        if (!missing.isEmpty()) {
            out.add("bsp-deployer lacks " + String.join(", ", missing) + " here: tick them on this server's Users page.");
        }
        List<String> blocking = perms.stream().filter(BLOCKING::contains).sorted().toList();
        if (!blocking.isEmpty()) {
            out.add("bsp-deployer has " + String.join(", ", blocking) + " here, more than the MODS tab allows (it never deletes): untick them on this server's Users page.");
        }
        return out;
    }

    /** Permissions the key has here that the MODS tab does not use (a warning, not a problem). */
    public static List<String> extras(Ptero.Server s) {
        if (s.owner() || s.permissions().contains("*")) {
            return List.of();
        }
        List<String> extra = s.permissions().stream().filter(p -> !REQUIRED.contains(p) && !FINE.contains(p) && !BLOCKING.contains(p)).sorted().toList();
        return extra.isEmpty() ? List.of() : List.of("bsp-deployer also has " + String.join(", ", extra) + " here, which the MODS tab does not use.");
    }

    private static boolean allHave(List<Ptero.Server> servers, String... perms) {
        return !servers.isEmpty() && servers.stream().allMatch(s -> s.owner() || s.permissions().contains("*") || List.of(perms).stream().allMatch(s.permissions()::contains));
    }
}
