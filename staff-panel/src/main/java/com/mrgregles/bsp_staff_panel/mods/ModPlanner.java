package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Works out the MODS tab's plan (SU-249): from the staged batch, each server's signed mod list, a live listing of its
 * {@code /mods} and the Owner's + ADD choices, which old jars move out and which new ones go in, server by server.
 *
 * <p>A jar in {@code /mods} the list does not know (added or changed since the server started) is downloaded and read
 * (D1045), and kept in memory by name, size and time so it is read once. Only top-level {@code .jar} files count; every
 * other file and folder is left alone and never appears in a step.
 *
 * <p>Refused for a server, and so for the whole plan until fixed: two jars with one mod id left after it (the brief), a
 * new jar's name taken by a file the plan does not move, a jar it cannot read (it might be a second copy of a mod), an old
 * jar whose name the MODS tab cannot move. Left out, with the reason, while the rest goes ahead: a server with no mod list,
 * one the key may not change, one whose {@code /mods} cannot be listed, a mod list naming a server the key cannot see.
 */
public final class ModPlanner {
    /** The biggest jar in {@code /mods} read to learn its mod ids, and the most read for one plan. */
    public static final long READ_MAX = 200_000_000L;
    public static final int MAX_READS = 30;

    /** What a jar in {@code /mods} holds: its mod ids, whether it was read now, or why it cannot be known. */
    record Known(List<String> ids, boolean readNow, String unreadable) {
    }

    private final Ptero ptero;
    private final PanelStore store;
    private final byte[] key;
    private final ModStage stage;
    private final LongSupplier clock;
    private final ZoneId zone;
    private final Path readDir;
    private final Map<String, Known> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Known> e) {
            return size() > 2000;
        }
    };

    public ModPlanner(Ptero ptero, PanelStore store, byte[] key, ModStage stage, LongSupplier clock, ZoneId zone, Path readDir) {
        this.ptero = ptero;
        this.store = store;
        this.key = key;
        this.stage = stage;
        this.clock = clock;
        this.zone = zone;
        this.readDir = readDir;
    }

    // ------------------------------------------------------------------ one server (pure)

    /**
     * One server's part. {@code reads} holds what was learnt of jars the list does not know, by file name. {@code adds}
     * holds {@code "<bsp>|<staged id>"} for each + ADD.
     */
    static ModPlan.Server planServer(String bsp, Ptero.Server s, String state, ModLists.ModList list, List<Ptero.Entry> listing, Map<String, Known> reads,
                                     List<ModStage.Staged> batch, Set<String> adds, String oldDir, String newDir) {
        List<String> notes = new ArrayList<>(), refusals = new ArrayList<>();
        Map<String, Known> present = new TreeMap<>();
        Map<String, Long> sizes = new TreeMap<>();
        Map<String, String> versions = new TreeMap<>(); // the old version, as the server's mod list has it (set CG's tiles)
        Set<String> names = new LinkedHashSet<>();
        int readNow = 0;
        for (Ptero.Entry e : listing) {
            names.add(e.name());
            if (!e.file() || !e.name().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                continue; // folders and other files are never touched
            }
            ModLists.Jar lj = list.jars().stream().filter(j -> j.file().equals(e.name()) && j.size() == e.size()).findFirst().orElse(null);
            if (lj != null) {
                versions.put(e.name(), String.join("/", lj.mods().stream().map(JarReader.Mod::version).filter(v -> !v.isEmpty()).toList()));
            }
            Known k = lj != null ? new Known(lj.mods().stream().map(JarReader.Mod::id).toList(), false, null)
                    : reads.getOrDefault(e.name(), new Known(List.of(), true, "it was not read"));
            if (k.readNow()) {
                readNow++;
            }
            present.put(e.name(), k);
            sizes.put(e.name(), e.size());
        }
        if (readNow > 0) {
            notes.add(readNow + " jar" + (readNow == 1 ? " is" : "s are") + " newer than " + bsp + "'s mod list: read now.");
        }
        List<ModPlan.Change> changes = new ArrayList<>();
        List<ModPlan.Offer> offers = new ArrayList<>();
        for (ModStage.Staged j : batch) {
            List<String> ids = j.mods().stream().map(JarReader.Mod::id).toList();
            List<String> replaced = present.entrySet().stream().filter(e -> e.getValue().ids().stream().anyMatch(ids::contains)).map(Map.Entry::getKey).toList();
            if (!replaced.isEmpty()) {
                if (replaced.size() == 1 && replaced.get(0).equals(j.file()) && sizes.get(j.file()) == j.size()) {
                    notes.add(j.file() + " is already in /mods (the same name and size): left as it is.");
                    continue;
                }
                List<ModPlan.Old> olds = replaced.stream().map(f -> new ModPlan.Old(f, sizes.get(f), present.get(f).ids(), present.get(f).readNow(), versions.getOrDefault(f, ""))).toList();
                changes.add(new ModPlan.Change(j.id(), j.file(), ids, olds, false));
            } else if (adds.contains(bsp + "|" + j.id())) {
                changes.add(new ModPlan.Change(j.id(), j.file(), ids, List.of(), true));
            } else {
                offers.add(new ModPlan.Offer(j.id(), j.file(), ids));
            }
        }

        Set<String> moved = new LinkedHashSet<>();
        changes.forEach(c -> c.replaces().forEach(o -> moved.add(o.file())));
        for (ModPlan.Change c : changes) {
            if (names.contains(c.file()) && !moved.contains(c.file())) {
                refusals.add("A file named " + c.file() + " is already in /mods and this plan does not move it: rename one of them.");
            }
        }
        for (String f : moved) {
            if (!Ptero.Paths.jarName(f)) {
                refusals.add(f + " cannot be moved by the MODS tab (a quote, a control character or a leading dot in its name): move it by SFTP.");
            }
        }
        Set<String> after = new LinkedHashSet<>(); // a bundle replaced by a jar holding fewer mods: say what goes (D1053)
        changes.forEach(c -> after.addAll(c.ids()));
        present.forEach((f, k) -> {
            if (!moved.contains(f)) {
                after.addAll(k.ids());
            }
        });
        for (String f : moved) {
            List<String> lost = present.get(f).ids().stream().filter(id -> !after.contains(id)).toList();
            if (!lost.isEmpty()) {
                notes.add(f + " also holds " + String.join(", ", lost) + ", which no new jar has: " + (lost.size() == 1 ? "it" : "they") + " will be gone from " + bsp + ".");
            }
        }
        present.forEach((f, k) -> { // a jar that cannot be read might be a second copy of a mod going on: refused where jars change
            if (k.unreadable() != null) {
                (changes.isEmpty() ? notes : refusals).add(f + " in /mods cannot be read (" + k.unreadable() + ")" + (changes.isEmpty()
                        ? ": if it is one of the batch's mods, this plan does not know it."
                        : ", so the plan cannot rule out a second copy of a mod. Move it out by SFTP or replace it, then plan again."));
            }
        });
        if (!changes.isEmpty()) { // the brief: never two jars with one mod id after the plan
            Map<String, List<String>> byId = new TreeMap<>();
            present.forEach((f, k) -> {
                if (!moved.contains(f)) {
                    k.ids().forEach(id -> byId.computeIfAbsent(id, x -> new ArrayList<>()).add(f));
                }
            });
            changes.forEach(c -> c.ids().forEach(id -> byId.computeIfAbsent(id, x -> new ArrayList<>()).add(c.file() + " (new)")));
            byId.forEach((id, files) -> {
                if (files.size() > 1) {
                    refusals.add("This would leave two jars with the mod id " + id + " on " + bsp + ": " + String.join(" and ", files) + ".");
                }
            });
        }

        String identifier = s.identifier();
        if (!refusals.isEmpty()) {
            return new ModPlan.Server(bsp, identifier, s.name(), s.node(), state, list.atMs(), ModPlan.Status.REFUSED, String.join(" ", refusals), changes, offers, notes, List.of());
        }
        if (changes.isEmpty()) {
            return new ModPlan.Server(bsp, identifier, s.name(), s.node(), state, list.atMs(), ModPlan.Status.NOTHING,
                    offers.isEmpty() ? "Nothing in the batch is on " + bsp + "." : "Nothing changes unless you add a mod it lacks.", changes, offers, notes, List.of());
        }
        List<ModPlan.Step> steps = new ArrayList<>();
        steps.add(new ModPlan.Step("folder", null, newDir, null));
        if (!moved.isEmpty()) {
            steps.add(new ModPlan.Step("folder", null, oldDir, null));
        }
        changes.forEach(c -> steps.add(new ModPlan.Step("upload", null, newDir + "/" + c.file(), c.staged())));
        moved.forEach(f -> steps.add(new ModPlan.Step("move", "/mods/" + f, oldDir + "/" + f, null)));
        changes.forEach(c -> steps.add(new ModPlan.Step("move", newDir + "/" + c.file(), "/mods/" + c.file(), c.staged())));
        String wrong = checkSteps(steps, moved, changes, oldDir, newDir);
        if (wrong != null) {
            return new ModPlan.Server(bsp, identifier, s.name(), s.node(), state, list.atMs(), ModPlan.Status.REFUSED, wrong, changes, offers, notes, List.of());
        }
        int in = changes.size(), out = moved.size();
        String msg = (out == 0 ? "" : out + " jar" + (out == 1 ? "" : "s") + " out to " + oldDir + "/, ") + in + " in.";
        return new ModPlan.Server(bsp, identifier, s.name(), s.node(), state, list.atMs(), ModPlan.Status.CHANGES, Character.toUpperCase(msg.charAt(0)) + msg.substring(1),
                changes, offers, notes, List.copyOf(steps));
    }

    /**
     * The last look before a plan is shown (D1050): every step inside the MODS tab's places, every jar moved out of
     * {@code /mods} one the plan names as replaced, every jar moved in one it uploads. Null when all hold.
     */
    static String checkSteps(List<ModPlan.Step> steps, Set<String> moved, List<ModPlan.Change> changes, String oldDir, String newDir) {
        Set<String> uploaded = new LinkedHashSet<>();
        changes.forEach(c -> uploaded.add(c.file()));
        for (ModPlan.Step st : steps) {
            boolean ok = switch (st.kind()) {
                case "folder" -> Ptero.Paths.folder(st.to()) && (st.to().equals(oldDir) || st.to().equals(newDir));
                case "upload" -> st.to().startsWith(newDir + "/") && uploaded.contains(st.to().substring(newDir.length() + 1)) && Ptero.Paths.jar(st.to());
                case "move" -> Ptero.Paths.jar(st.from()) && Ptero.Paths.jar(st.to()) && (
                        st.from().startsWith("/mods/") && moved.contains(st.from().substring(6)) && st.to().equals(oldDir + "/" + st.from().substring(6))
                                || st.from().startsWith(newDir + "/") && st.to().startsWith("/mods/") && uploaded.contains(st.to().substring(6))
                                && st.from().equals(newDir + "/" + st.to().substring(6)));
                default -> false;
            };
            if (!ok) {
                return "Refused: the step " + st.kind() + " " + (st.from() == null ? "" : st.from() + " → ") + st.to() + " is outside the jars this plan names.";
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ the whole batch

    private record Seen(Ptero.Server server, ModLists.ModList list, String state, List<Ptero.Entry> mods, Set<String> oldNames, Set<String> newNames,
                        Map<String, Known> reads) {
    }

    /** The plan for the batch as it stands, with the Owner's + ADD choices ({@code "<bsp>|<staged id>"}). */
    public ModPlan plan(Set<String> adds) {
        long now = clock.getAsLong();
        List<ModStage.Staged> batch = stage.list();
        if (batch.isEmpty()) {
            return failed(now, "The batch is empty: upload the jars first.");
        }
        ModLists.Read lists;
        List<Ptero.Server> servers;
        try {
            lists = ModLists.read(store, key);
        } catch (Exception e) {
            return failed(now, "The game servers' mod lists could not be read (" + e.getMessage() + ").");
        }
        try {
            servers = ptero.servers();
        } catch (Ptero.Failed f) {
            return failed(now, "Pterodactyl could not be asked: " + f.getMessage());
        }

        List<ModPlan.Server> out = new ArrayList<>();
        List<Seen> seen = new ArrayList<>();
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        // each server is asked on its own thread: one after another through Cloudflare a plan took 10 to 20 s, past the
        // page's limit (audit); the Pterodactyl client keeps the requests under its limit
        List<java.util.concurrent.Future<Object>> each = new ArrayList<>();
        for (Ptero.Server s : servers) {
            each.add(POOL.submit(() -> examine(s, lists, reads)));
        }
        for (int i = 0; i < each.size(); i++) {
            Object r;
            try {
                r = each.get(i).get(PLAN_WAIT_S, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException late) {
                each.get(i).cancel(true);
                Ptero.Server s = servers.get(i);
                ModLists.ModList list = lists.byPtero(s.uuid());
                r = leftOut(list == null ? "" : list.server(), s, "unknown", list == null ? 0 : list.atMs(),
                        "Pterodactyl or its Wings did not answer within " + PLAN_WAIT_S + " s for this server: plan again in a moment.");
            } catch (java.util.concurrent.ExecutionException | InterruptedException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                Ptero.Server s = servers.get(i);
                r = leftOut("", s, "unknown", 0, "It could not be planned: " + (e.getCause() == null ? e : e.getCause()));
            }
            if (r instanceof Seen x) {
                seen.add(x);
            } else {
                out.add((ModPlan.Server) r);
            }
        }

        ZonedDateTime t = Instant.ofEpochMilli(now).atZone(zone);
        String day = t.format(DateTimeFormatter.ISO_LOCAL_DATE), stamp = day + "-" + batchTag(batch); // the same for the same batch, so planning again at APPLY matches
        String oldDir = free("/mods-old/", day, seen.stream().map(Seen::oldNames).toList()); // D1051: 2026-12-17, then 2026-12-17-2
        String newDir = free("/mods-new/", stamp, seen.stream().map(Seen::newNames).toList());
        for (Seen x : seen) {
            out.add(planServer(x.list().server(), x.server(), x.state(), x.list(), x.mods(), x.reads(), batch, adds, oldDir, newDir));
        }
        List<String> seenUuids = servers.stream().map(Ptero.Server::uuid).toList();
        for (ModLists.ModList l : lists.lists()) {
            if (l.ptero().isEmpty() || !seenUuids.contains(l.ptero())) {
                out.add(new ModPlan.Server(l.server(), "", "", "", "unknown", l.atMs(), ModPlan.Status.LEFT_OUT,
                        l.ptero().isEmpty() ? l.server() + " is not run by Pterodactyl: the MODS tab cannot update it." : "bsp-deployer cannot see its Pterodactyl server: add it as a subuser there.",
                        List.of(), List.of(), List.of(), List.of()));
            }
        }
        out.sort(Comparator.comparing((ModPlan.Server s) -> s.bsp().isEmpty()).thenComparing(s -> s.bsp().isEmpty() ? s.name() : s.bsp(), String.CASE_INSENSITIVE_ORDER));

        ClientRead client = clientSide(batch);
        long refused = out.stream().filter(s -> s.status() == ModPlan.Status.REFUSED).count();
        List<ModPlan.Server> changing = out.stream().filter(s -> s.status() == ModPlan.Status.CHANGES).toList();
        int in = changing.stream().mapToInt(s -> s.changes().size()).sum();
        long outJars = changing.stream().flatMap(s -> s.steps().stream()).filter(st -> "move".equals(st.kind()) && st.from().startsWith("/mods/")).count();
        long left = out.stream().filter(s -> s.status() == ModPlan.Status.LEFT_OUT && !s.bsp().isEmpty()).count();
        boolean offered = out.stream().anyMatch(s -> !s.offers().isEmpty());
        String leftWords = left == 0 ? "" : " " + left + " BSP server" + (left == 1 ? " is" : "s are") + " left out and will not change: see " + (left == 1 ? "its tile" : "their tiles") + ".";
        String message = refused > 0 ? "Refused on " + refused + " server" + (refused == 1 ? "" : "s") + ": nothing can be applied until that is fixed."
                : changing.isEmpty() && !out.isEmpty() && out.stream().allMatch(s -> s.status() == ModPlan.Status.LEFT_OUT)
                ? "No server could be planned: each one's tile says why."
                : changing.isEmpty() && offered ? "Nothing to change yet: the batch's mods are on no server here (+ ADD puts one on)." + leftWords
                : changing.isEmpty() ? "Nothing to change: the batch's jars are already in place." + leftWords
                : changing.size() + " server" + (changing.size() == 1 ? "" : "s") + " · " + outJars + " jar" + (outJars == 1 ? "" : "s") + " out to " + oldDir + "/ · " + in
                + " in. Nothing else in /mods is touched." + leftWords;
        return new ModPlan(ModPlan.fingerprint(oldDir, newDir, out), now, oldDir, newDir, List.copyOf(out), client.list(), refused == 0 && !changing.isEmpty(), message, client.unknown());
    }

    /** At most this many servers are asked at once, and one server's part is waited for this long. */
    static final int PARALLEL = 4;
    static final long PLAN_WAIT_S = 45;
    private static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(PARALLEL, r -> {
        Thread t = new Thread(r, "panel-mods-plan");
        t.setDaemon(true);
        return t;
    });

    /** One server: a left-out part (with why), or what was seen of it to plan with. */
    private Object examine(Ptero.Server s, ModLists.Read lists, java.util.concurrent.atomic.AtomicInteger reads) {
        ModLists.ModList list = lists.byPtero(s.uuid());
        if (list == null) {
            return leftOut("", s, "unknown", 0, "No mod list names it: it is not a BSP game server, or its Server Utilities is older than 0.34.0 or has not started since.");
        }
        List<String> problems = ModsCheck.problems(s);
        String state;
        Ptero.State st = null;
        try {
            st = ptero.state(s.identifier());
            state = st.name().toLowerCase(Locale.ROOT);
        } catch (Ptero.Failed f) {
            state = "unknown";
        }
        if (!problems.isEmpty()) {
            return leftOut(list.server(), s, state, list.atMs(), "bsp-deployer cannot change files here: " + String.join(" ", problems));
        }
        if (st == Ptero.State.STARTING || st == Ptero.State.STOPPING) { // Forge may be reading /mods right now (audit)
            return leftOut(list.server(), s, state, list.atMs(), "It is " + state + " right now: plan again once it is running or off.");
        }
        List<Ptero.Entry> mods, root;
        Set<String> oldNames = new LinkedHashSet<>(), newNames = new LinkedHashSet<>();
        try {
            mods = ptero.list(s.identifier(), "/mods");
        } catch (Ptero.Failed f) {
            return leftOut(list.server(), s, state, list.atMs(), "Its /mods could not be listed: " + f.getMessage());
        }
        try {
            root = ptero.list(s.identifier(), "/"); // once: whether /mods-old and /mods-new exist (a fresh server has neither, SU-257)
        } catch (Ptero.Failed f) {
            return leftOut(list.server(), s, state, list.atMs(), "Its main folder could not be listed: " + f.getMessage());
        }
        try {
            ptero.listIfThere(s.identifier(), "/mods-old", root).forEach(e -> oldNames.add(e.name()));
            ptero.listIfThere(s.identifier(), "/mods-new", root).forEach(e -> newNames.add(e.name()));
        } catch (Ptero.Failed f) {
            return leftOut(list.server(), s, state, list.atMs(), "Its /mods-old or /mods-new could not be listed: " + f.getMessage());
        }
        Map<String, Known> learnt = new TreeMap<>();
        for (Ptero.Entry e : mods) {
            if (!e.file() || !e.name().toLowerCase(Locale.ROOT).endsWith(".jar")
                    || list.jars().stream().anyMatch(j -> j.file().equals(e.name()) && j.size() == e.size())) {
                continue;
            }
            String k = s.identifier() + "|" + e.name() + "|" + e.size() + "|" + e.modifiedMs();
            Known known;
            synchronized (cache) {
                known = cache.get(k);
                if (known == null) { // a jar this panel put there (an APPLY since the server last started): known without reading it
                    List<String> ids = placed.get(s.identifier() + "|" + e.name() + "|" + e.size());
                    if (ids != null) {
                        known = new Known(ids, false, null);
                    }
                }
            }
            if (known == null) {
                if (reads.get() >= MAX_READS) {
                    known = new Known(List.of(), true, "more than " + MAX_READS + " jars across the servers are newer than their mod lists: restart those servers so they write fresh lists");
                } else {
                    reads.incrementAndGet();
                    known = read(s, e);
                    if (known.unreadable() == null || !known.unreadable().startsWith("it could not be downloaded")) {
                        synchronized (cache) {
                            cache.put(k, known);
                        }
                    }
                }
            }
            learnt.put(e.name(), known);
        }
        return new Seen(s, list, state, mods, oldNames, newNames, learnt);
    }

    /** Jars this panel put in a server's {@code /mods} ({@code "<identifier>|<file>|<size>"} to their mod ids): never downloaded to be read. */
    private final Map<String, List<String>> placed = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<String>> e) {
            return size() > 2000;
        }
    };

    /** Called by APPLY and UNDO for each jar they moved into {@code /mods}, with the mod ids it holds. */
    public void placed(String identifier, String file, long size, List<String> ids) {
        synchronized (cache) {
            placed.put(identifier + "|" + file + "|" + size, List.copyOf(ids));
        }
    }

    /** Six hex digits naming the batch by its jars, for its {@code /mods-new} folder. */
    static String batchTag(List<ModStage.Staged> batch) {
        StringBuilder b = new StringBuilder();
        batch.stream().map(ModStage.Staged::sha1).sorted().forEach(x -> b.append(x).append('\n'));
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))).substring(0, 6);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ModPlan failed(long now, String message) {
        return new ModPlan("", now, "", "", List.of(), List.of(), false, message, "");
    }

    private static ModPlan.Server leftOut(String bsp, Ptero.Server s, String state, long at, String why) {
        return new ModPlan.Server(bsp, s.identifier(), s.name(), s.node(), state, at, ModPlan.Status.LEFT_OUT, why, List.of(), List.of(), List.of(), List.of());
    }

    /** {@code top + base}, or {@code -2}, {@code -3} … after it: the first name no server has (D1051). */
    static String free(String top, String base, List<Set<String>> taken) {
        for (int n = 1; ; n++) {
            String name = n == 1 ? base : base + "-" + n;
            if (taken.stream().noneMatch(t -> t.contains(name))) {
                return top + name;
            }
        }
    }

    /** Downloads a jar the server's list does not know and reads its mod ids (D1045); the copy is deleted at once. */
    private Known read(Ptero.Server s, Ptero.Entry e) {
        Path tmp = null;
        try {
            Files.createDirectories(readDir);
            tmp = Files.createTempFile(readDir, "read-", ".jar");
            ptero.download(s.identifier(), "/mods/" + e.name(), tmp, READ_MAX);
            return new Known(JarReader.read(tmp, e.name()).ids(), true, null);
        } catch (JarReader.Refused r) {
            return r.notAMod() ? new Known(List.of(), true, null) : new Known(List.of(), true, r.getMessage());
        } catch (Ptero.Failed f) {
            return new Known(List.of(), true, "it could not be downloaded: " + f.getMessage());
        } catch (IOException io) {
            return new Known(List.of(), true, "it could not be read: " + io.getMessage());
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // the folder is the panel's own
                }
            }
        }
    }

    /** What TRUST MY SETUP says of the batch, or why it could not be told ({@code unknown} not empty: the page shows "?", not "server"). */
    record ClientRead(List<ModPlan.ClientSide> list, String unknown) {
    }

    private volatile String lastClientTrouble = "";

    /** Staged mods that are in TRUST MY SETUP too: players have them, so the modpack needs the same file (the brief). */
    ClientRead clientSide(List<ModStage.Staged> batch) {
        String json;
        try {
            json = store.trustedSetup();
        } catch (Exception e) {
            return unknown("The trusted setup could not be read (" + e.getMessage() + "): the panel's database user may lack SELECT on check_setup.");
        }
        if (json == null) {
            return unknown("No network-wide TRUST MY SETUP has been taken yet: which mods players have is not known.");
        }
        List<ModPlan.ClientSide> out = new ArrayList<>();
        JsonObject o;
        try {
            o = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException unreadable) {
            return unknown("The trusted setup is not readable.");
        }
        com.google.gson.JsonArray mods = o.has("mods") && o.get("mods").isJsonArray() ? o.getAsJsonArray("mods") : new com.google.gson.JsonArray();
        for (ModStage.Staged j : batch) {
            for (JarReader.Mod m : j.mods()) {
                for (JsonElement e : mods) {
                    try { // one odd entry no longer empties the list (audit)
                        JsonObject t = e.getAsJsonObject();
                        if (m.id().equals(t.get("id").getAsString())) {
                            String sha = t.has("sha1") ? t.get("sha1").getAsString() : "";
                            out.add(new ModPlan.ClientSide(j.id(), j.file(), m.id(), t.has("version") ? t.get("version").getAsString() : "", sha, sha.equalsIgnoreCase(j.sha1())));
                        }
                    } catch (RuntimeException odd) {
                        // skipped
                    }
                }
            }
        }
        return new ClientRead(out, "");
    }

    private ClientRead unknown(String why) {
        if (!why.equals(lastClientTrouble)) {
            lastClientTrouble = why;
            System.out.println("[panel] MODS tab: " + why); // once a change, so the Owner can see why every jar shows "?"
        }
        return new ClientRead(List.of(), why);
    }
}
