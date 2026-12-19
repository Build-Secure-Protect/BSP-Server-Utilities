package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.store.Account;
import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * APPLY and UNDO (SU-250a; D1050, D1052, D1054, D1055, D1058). Nothing changes until the Owner presses twice, the second
 * time within 3 seconds of SURE? with a fresh authenticator code, and the plan is planned again and is still the one on
 * the screen (its fingerprint). Then a batch runs in the background, one server after another, every step kept in the
 * panel's journal ({@code panel_mods_batches}) as it is done and written to the Action Log.
 *
 * <p>A step that fails puts that server back as it was (its moves undone in reverse; an upload stays in
 * {@code /mods-new}, as nothing is deleted) and stops the batch; servers already done stay done, and UNDO reverses them.
 * The staged batch is cleared once every server is done. This task has only "leave for the next restart" (D1058): no
 * server is stopped or started.
 *
 * <p>UNDO is for the last batch only: the jars it put in go to {@code <its /mods-old folder>/undone/}, the old jars come
 * back. A server whose files changed since is refused, and the others go ahead (set CG R8).
 */
public final class ModApply {
    public static final long SURE_MS = 3_000L, SURE_GRACE_MS = 2_000L;
    public static final String NEXT = "next", NOW = "now";

    /** The fresh-code check ({@code Auth.freshCode}): null when the code holds. */
    public interface CodeCheck {
        String check(long accountId, String code) throws Exception;
    }

    private record Pending(String what, String planId, long at) {
    }

    private final ModPlanner planner;
    private final Ptero ptero;
    private final ModStage stage;
    private final PanelStore store;
    private final ModsLog log;
    private final LongSupplier clock;
    private final Executor runner;
    private volatile Runnable onChange = () -> {
    };
    private final Map<Long, Pending> pending = new ConcurrentHashMap<>();
    private final AtomicLong running = new AtomicLong();
    private volatile ModMaintenance maintenance;

    /** MAINTENANCE NOW (SU-250b): without it, only "leave for the next restart". */
    public ModApply withMaintenance(ModMaintenance m) {
        this.maintenance = m;
        return this;
    }

    public ModMaintenance maintenance() {
        return maintenance;
    }

    /** Claims the one batch slot (-1 while its row is written); false when a batch holds it. */
    boolean claim() {
        return running.compareAndSet(0, -1);
    }

    void claimed(long id) {
        running.set(id);
    }

    void release() {
        running.set(0);
    }

    Ptero ptero() {
        return ptero;
    }

    PanelStore store() {
        return store;
    }

    LongSupplier clock() {
        return clock;
    }

    Executor runner() {
        return runner;
    }

    public ModApply(ModPlanner planner, Ptero ptero, ModStage stage, PanelStore store, ModsLog log, LongSupplier clock, Executor runner) {
        this.planner = planner;
        this.ptero = ptero;
        this.stage = stage;
        this.store = store;
        this.log = log;
        this.clock = clock;
        this.runner = runner;
        stage.pinWhile(() -> running.get() != 0); // the 24-hour clean-up never takes a jar a running batch needs (SU-252)
    }

    /** Called after each step, so the Owners' pages read the batch again. */
    public void onChange(Runnable r) {
        this.onChange = r;
    }

    void changed() {
        try {
            onChange.run();
        } catch (RuntimeException ignored) {
            // a page that cannot be told reads it on its next look
        }
    }

    /** The batch running now, or 0. */
    public long running() {
        return Math.max(0, running.get());
    }

    /** At the panel's start: a batch its stop cut short is marked interrupted; its journal shows the last step done. */
    public void recover() throws Exception {
        for (PanelStore.ModsBatchRow r : store.modsBatches(20)) {
            if ("running".equals(r.state())) {
                JsonObject j = JsonParser.parseString(r.journal()).getAsJsonObject();
                j.addProperty("message", "The panel stopped while this batch ran: the journal shows the last step done on each server. Check those servers' /mods by SFTP.");
                store.updateModsBatch(r.id(), "interrupted", j.toString());
            }
        }
    }

    private static JsonObject refused(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("message", message);
        return o;
    }

    private static JsonObject ok(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("message", message);
        return o;
    }

    /** The first press (SURE? shown) or the second (with the code); null when the press goes on to start, else the answer. */
    private JsonObject press(Account me, String what, String planId, boolean second, String code, CodeCheck codes, long now) throws Exception {
        if (!second) {
            now = clock.getAsLong(); // after the plan was read: the 3 s start when the Owner sees SURE? (the second press keeps its arrival time)
            pending.put(me.id, new Pending(what, planId, now));
            JsonObject o = ok("SURE? " + what.toUpperCase() + ": press again within 3 seconds, with a fresh authenticator code.");
            o.addProperty("sure", true);
            o.addProperty("until", now + SURE_MS);
            return o;
        }
        Pending p = pending.remove(me.id);
        if (p == null || !p.what().equals(what) || !p.planId().equals(planId)) {
            return refused("Press " + what.toUpperCase() + " first, then SURE? " + what.toUpperCase() + ".");
        }
        if (now - p.at() > SURE_MS + SURE_GRACE_MS) {
            return refused("SURE? " + what.toUpperCase() + " came more than 3 seconds after " + what.toUpperCase() + ": press it again.");
        }
        String why = codes.check(me.id, code);
        return why == null ? null : refused(why);
    }

    private String mode(String mode) {
        if (NEXT.equals(mode) || NOW.equals(mode) && maintenance != null) {
            return null;
        }
        return NOW.equals(mode) ? "MAINTENANCE NOW is not set up on this panel: choose NEXT RESTART." : "Choose MAINTENANCE NOW or NEXT RESTART.";
    }

    /** Starts the batch: in the background for the next restart, or as a maintenance run (countdown, stop, files, start). */
    private void begin(long id, Account me, JsonObject journal, String kind, long undoOf, String mode) {
        if (NOW.equals(mode)) {
            maintenance.begin(id, me, journal, kind, undoOf);
        } else {
            runner.execute(() -> run(id, me, journal, kind, undoOf));
        }
    }

    // ------------------------------------------------------------------ APPLY

    /** One press of APPLY ({@code second} false: SURE?; true: with the code, it starts). */
    public JsonObject apply(Account me, String planId, Set<String> adds, String mode, boolean second, String code, CodeCheck codes) throws Exception {
        long pressedAt = clock.getAsLong(); // the press is timed when it arrives, never after the plan is read again (SU-252)
        if (running.get() != 0) {
            return refused("A batch is running: wait for it to finish.");
        }
        String m = mode(mode);
        if (m != null) {
            return refused(m);
        }
        if (stage.uploadingNow()) {
            return refused("A jar is still uploading: wait for it, then APPLY."); // it would be cleared with the batch unapplied (SU-252)
        }
        if (second) { // the code is checked before planning again: a plan through Cloudflare takes seconds, and a code read late expires (audit)
            JsonObject answer = press(me, "apply", planId + "|" + mode, true, code, codes, pressedAt); // the mode is part of what was approved
            if (answer != null) {
                return answer;
            }
        }
        ModPlan plan = planner.plan(adds);
        if (!plan.ok()) {
            return refused(plan.message());
        }
        if (!plan.id().equals(planId)) {
            return refused("The plan changed since you saw it: look at it again before applying.");
        }
        if (!second) {
            return press(me, "apply", planId + "|" + mode, false, code, codes, pressedAt);
        }
        if (!running.compareAndSet(0, -1)) {
            return refused("A batch is running: wait for it to finish.");
        }
        long id;
        JsonObject journal;
        try {
            journal = journalOf(plan, mode);
            id = store.insertModsBatch(new PanelStore.ModsBatchRow(0, clock.getAsLong(), me.mcName, "apply", "running", journal.toString(), 0));
            running.set(id);
        } catch (Exception e) {
            running.set(0);
            throw e;
        }
        begin(id, me, journal, "apply", 0, mode);
        JsonObject o = ok("Applying: " + plan.message());
        o.addProperty("batch", id);
        return o;
    }

    private JsonObject journalOf(ModPlan plan, String mode) {
        Map<String, ModStage.Staged> staged = new LinkedHashMap<>();
        stage.list().forEach(s -> staged.put(s.id(), s));
        JsonObject j = new JsonObject();
        j.addProperty("kind", "apply");
        j.addProperty("planId", plan.id());
        j.addProperty("mode", mode);
        j.addProperty("oldDir", plan.oldDir());
        j.addProperty("newDir", plan.newDir());
        JsonArray servers = new JsonArray(), leftOut = new JsonArray();
        for (ModPlan.Server s : plan.servers()) {
            if (s.status() != ModPlan.Status.CHANGES) {
                if (s.status() == ModPlan.Status.LEFT_OUT) {
                    JsonObject l = new JsonObject();
                    l.addProperty("bsp", s.bsp().isEmpty() ? s.name() : s.bsp());
                    l.addProperty("message", s.message());
                    leftOut.add(l);
                }
                continue;
            }
            JsonObject x = server(s.bsp(), s.identifier(), s.name(), s.state());
            JsonArray olds = new JsonArray(), news = new JsonArray();
            Set<String> outFiles = new LinkedHashSet<>();
            for (ModPlan.Change c : s.changes()) {
                for (ModPlan.Old o : c.replaces()) {
                    if (outFiles.add(o.file())) {
                        olds.add(file(o.file(), o.size(), c.staged())); // the staged jar it makes way for: the page pairs them
                    }
                }
                ModStage.Staged st = staged.get(c.staged());
                news.add(file(c.file(), st == null ? -1 : st.size(), c.staged()));
            }
            x.add("old", olds);
            x.add("new", news);
            JsonArray steps = new JsonArray();
            s.steps().forEach(p -> steps.add(step(p.kind(), p.from(), p.to(), p.staged())));
            x.add("steps", steps);
            servers.add(x);
        }
        j.add("servers", servers);
        j.add("leftOut", leftOut);
        return j;
    }

    private static JsonObject server(String bsp, String identifier, String name, String state) {
        JsonObject x = new JsonObject();
        x.addProperty("bsp", bsp);
        x.addProperty("identifier", identifier);
        x.addProperty("name", name);
        x.addProperty("stateBefore", state);
        x.addProperty("status", "pending");
        return x;
    }

    private static JsonObject file(String f, long size, String staged) {
        JsonObject o = new JsonObject();
        o.addProperty("file", f);
        o.addProperty("size", size);
        if (staged != null) {
            o.addProperty("staged", staged);
        }
        return o;
    }

    private static JsonObject step(String kind, String from, String to, String staged) {
        JsonObject o = new JsonObject();
        o.addProperty("kind", kind);
        if (from != null) {
            o.addProperty("from", from);
        }
        o.addProperty("to", to);
        if (staged != null) {
            o.addProperty("staged", staged);
        }
        o.addProperty("done", false);
        return o;
    }

    static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    // ------------------------------------------------------------------ running a batch (APPLY or UNDO)

    void save(long id, String state, JsonObject journal) {
        String text;
        synchronized (journal) { // the runner and the maintenance clock both change it (SU-252)
            text = journal.toString();
        }
        try {
            store.updateModsBatch(id, state, text);
        } catch (Exception e) {
            journal.addProperty("journalError", "The journal could not be written: " + e.getMessage());
        }
    }

    void line(JsonObject journal, String server, Account me, String text) {
        String failed = log.entry(server, me.mcName, me.email, text);
        if (failed != null) {
            synchronized (journal) {
                JsonArray errs = journal.has("logErrors") ? journal.getAsJsonArray("logErrors") : new JsonArray();
                errs.add(server + ": " + text + " (not written to " + failed + ")");
                journal.add("logErrors", errs);
            }
        }
    }

    private void run(long id, Account me, JsonObject journal, String kind, long undoOf) {
        boolean stopped = false;
        int refusedHere = 0;
        try {
            for (JsonElement e : journal.getAsJsonArray("servers")) {
                JsonObject s = e.getAsJsonObject();
                if ("refused".equals(str(s, "status"))) {
                    refusedHere++;
                    continue;
                }
                if (stopped) {
                    s.addProperty("status", "not_started");
                    continue;
                }
                stopped = !filesOn(id, me, journal, s, kind);
            }
        } finally {
            end(id, journal, kind, undoOf, stopped ? "failed" : "done", refusedHere);
        }
    }

    /**
     * One server's file steps (D1050), each saved and written to the Action Log as it is done; true when all were done.
     * A step that fails puts the server back (its moves undone in reverse) and returns false. MAINTENANCE NOW calls it
     * between a server's stop and its start.
     */
    boolean filesOn(long id, Account me, JsonObject journal, JsonObject s, String kind) {
        synchronized (journal) {
            s.addProperty("status", "running");
        }
        save(id, "running", journal);
        changed();
        String sid = str(s, "identifier"), bsp = str(s, "bsp");
        List<JsonObject> doneSteps = new ArrayList<>();
        JsonObject at = null;
        boolean ok;
        try {
            for (JsonElement st : s.getAsJsonArray("steps")) {
                at = st.getAsJsonObject();
                step(sid, at);
                synchronized (journal) {
                    at.addProperty("done", true);
                    at.addProperty("at", clock.getAsLong());
                }
                doneSteps.add(at);
                String what = describe(at);
                if (what != null) {
                    line(journal, bsp, me, what);
                }
                save(id, "running", journal);
                changed();
            }
            verify(sid, doneSteps); // Wings answers a move whose jar is missing with success: what is where is checked (audit)
            if ("apply".equals(kind)) {
                remember(sid, doneSteps);
            }
            JsonArray after = null;
            if ("apply".equals(kind)) {
                try { // /mods as this batch left it: UNDO refuses a server where jars were added since (two copies of a mod)
                    after = new JsonArray();
                    for (Ptero.Entry x : ptero.list(sid, "/mods")) {
                        if (x.file() && x.name().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                            after.add(x.name());
                        }
                    }
                } catch (Ptero.Failed | RuntimeException unlisted) {
                    after = null;
                }
            }
            synchronized (journal) {
                s.addProperty("status", "done");
                if (after != null) {
                    s.add("after", after);
                }
            }
            line(journal, bsp, me, summary(kind, s, journal));
            ok = true;
        } catch (Ptero.Failed | RuntimeException f) {
            String why = f.getMessage() == null ? f.getClass().getSimpleName() : f.getMessage();
            String back = putBack(sid, doneSteps, journal);
            String stepText = at == null ? "its first step" : at.get("kind").getAsString() + " " + (at.has("from") ? at.get("from").getAsString() + " → " : "") + at.get("to").getAsString();
            String msg = (kind.equals("undo") ? "UNDO" : "The update") + " failed at " + stepText + ": " + why
                    + (back == null ? ". Put back as it was." : ". It could not all be put back (" + back + "): check /mods by SFTP.");
            synchronized (journal) {
                s.addProperty("status", back == null ? "put_back" : "stuck");
                s.addProperty("message", msg);
            }
            line(journal, bsp, me, msg);
            ok = false;
        }
        save(id, "running", journal);
        changed();
        return ok;
    }

    /** The batch's end: its state saved, the staged jars cleared after a whole APPLY, an UNDO's APPLY marked, the next batch free to start. */
    void end(long id, JsonObject journal, String kind, long undoOf, String state, int refusedHere) {
        int done = 0;
        for (JsonElement e : journal.getAsJsonArray("servers")) {
            if ("done".equals(str(e.getAsJsonObject(), "status"))) {
                done++;
            }
        }
        journal.addProperty("endedAt", clock.getAsLong());
        journal.addProperty("serversDone", done);
        save(id, state, journal);
        if ("done".equals(state) && kind.equals("apply")) {
            stage.clear(); // applied: the batch leaves the panel's disk
        }
        if (kind.equals("undo") && undoOf > 0 && !"cancelled".equals(state)) {
            markUndone(undoOf, !"done".equals(state) || refusedHere > 0 ? "partly undone" : "undone");
        }
        running.set(0);
        changed();
    }

    private void markUndone(long batch, String state) {
        try {
            for (PanelStore.ModsBatchRow r : store.modsBatches(20)) {
                if (r.id() == batch) {
                    store.updateModsBatch(batch, state, r.journal());
                }
            }
        } catch (Exception ignored) {
            // the UNDO's own row says what it did
        }
    }

    private void exec(String sid, JsonObject step) throws Ptero.Failed {
        String to = step.get("to").getAsString();
        switch (step.get("kind").getAsString()) {
            case "folder" -> ptero.ensureFolder(sid, to); // parents first, one level at a time (SU-257)
            case "upload" -> {
                Path f = stage.file(step.get("staged").getAsString());
                if (f == null) {
                    throw new Ptero.Failed(0, "The staged jar is gone from the panel's disk.");
                }
                String dir = to.substring(0, to.lastIndexOf('/')), name = to.substring(to.lastIndexOf('/') + 1);
                long size;
                try {
                    size = Files.size(f);
                } catch (java.io.IOException e) {
                    throw new Ptero.Failed(0, "The staged jar could not be read: " + e.getMessage());
                }
                ptero.upload(sid, dir, name, f);
                long got = ptero.list(sid, dir).stream().filter(x -> x.file() && x.name().equals(name)).mapToLong(Ptero.Entry::size).findFirst().orElse(-1);
                if (got != size) { // D1050: the upload checked by its size
                    throw new Ptero.Failed(0, "the copy on the server is " + (got < 0 ? "missing" : got + " bytes") + ", not " + size + ": the upload did not arrive whole");
                }
            }
            case "move" -> ptero.rename(sid, step.get("from").getAsString(), to);
            default -> throw new Ptero.Failed(0, "Refused: an unknown step " + step.get("kind").getAsString() + ".");
        }
    }

    /** The waits between tries of a step after a passing error (a timeout, 429, a 5xx): then it fails. */
    static final long[] RETRY_MS = {1_000L, 3_000L};
    private java.util.function.LongConsumer pause = ms -> {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

    /** Tests wait no time between tries. */
    void pauseWith(java.util.function.LongConsumer p) {
        pause = p;
    }

    private static boolean passing(Ptero.Failed f) {
        return f.status() == 0 || f.status() == 429 || f.status() >= 500;
    }

    /**
     * One step, done: a move whose answer was lost but which was made counts as done (SU-252); after a passing error a
     * step is tried again (a folder, an upload into the batch's own folder, and a move whose jar is still where it was
     * are safe to repeat), at most {@link #RETRY_MS} more times (audit: one passing 5xx no longer stops the batch).
     */
    private void step(String sid, JsonObject at) throws Ptero.Failed {
        for (int i = 0; ; i++) {
            try {
                exec(sid, at);
                return;
            } catch (Ptero.Failed f) {
                if (happened(sid, at)) {
                    return;
                }
                if (!passing(f) || i >= RETRY_MS.length || ("move".equals(str(at, "kind")) && !presentQuietly(sid, str(at, "from")))) {
                    throw f;
                }
                pause.accept(RETRY_MS[i]);
            } catch (RuntimeException r) {
                if (happened(sid, at)) {
                    return;
                }
                throw r;
            }
        }
    }

    private boolean presentQuietly(String sid, String path) {
        try {
            return present(sid, path);
        } catch (Ptero.Failed | RuntimeException unknown) {
            return false;
        }
    }

    /** After a server's steps: every jar moved is at its {@code to} and gone from its {@code from}, else the server is put back. */
    private void verify(String sid, List<JsonObject> doneSteps) throws Ptero.Failed {
        Map<String, Set<String>> listed = new LinkedHashMap<>();
        for (JsonObject st : doneSteps) {
            if (!"move".equals(str(st, "kind"))) {
                continue;
            }
            String from = str(st, "from"), to = str(st, "to");
            if (!in(sid, to, listed)) {
                throw new Ptero.Failed(0, name(to) + " is not in " + to.substring(0, to.lastIndexOf('/')) + " after it was moved there (Wings answered as if it was)");
            }
            if (in(sid, from, listed) && !from.equals(to)) {
                throw new Ptero.Failed(0, name(from) + " is still in " + from.substring(0, from.lastIndexOf('/')) + " after it was moved out");
            }
        }
    }

    private boolean in(String sid, String path, Map<String, Set<String>> listed) throws Ptero.Failed {
        String dir = path.substring(0, path.lastIndexOf('/'));
        Set<String> names = listed.get(dir);
        if (names == null) {
            names = new java.util.HashSet<>();
            for (Ptero.Entry e : ptero.listIfThere(sid, dir.isEmpty() ? "/" : dir)) {
                names.add(e.name());
            }
            listed.put(dir, names);
        }
        return names.contains(name(path));
    }

    /** The jars APPLY put in {@code /mods}: the next plan knows them without downloading them (audit: until the server restarts, its list does not). */
    private void remember(String sid, List<JsonObject> doneSteps) {
        Map<String, ModStage.Staged> staged = new LinkedHashMap<>();
        stage.list().forEach(x -> staged.put(x.id(), x));
        for (JsonObject st : doneSteps) {
            ModStage.Staged j = staged.get(str(st, "staged"));
            if ("move".equals(str(st, "kind")) && str(st, "to").startsWith("/mods/") && j != null) {
                planner.placed(sid, name(str(st, "to")), j.size(), j.mods().stream().map(JarReader.Mod::id).toList());
            }
        }
    }

    /** Undoes a server's moves in reverse; null when all went back, else what did not. */
    /** Whether a move whose answer was an error was made all the same: its jar is at {@code to} and gone from {@code from}. */
    private boolean happened(String sid, JsonObject step) {
        if (!"move".equals(str(step, "kind"))) {
            return false; // an upload is checked by its size; a folder made twice is harmless
        }
        try {
            String from = str(step, "from"), to = str(step, "to");
            return present(sid, to) && !present(sid, from);
        } catch (Ptero.Failed | RuntimeException unknown) {
            return false;
        }
    }

    private boolean present(String sid, String path) throws Ptero.Failed {
        String dir = path.substring(0, path.lastIndexOf('/')), name = path.substring(path.lastIndexOf('/') + 1);
        return ptero.list(sid, dir.isEmpty() ? "/" : dir).stream().anyMatch(e -> e.file() && e.name().equals(name));
    }

    private String putBack(String sid, List<JsonObject> doneSteps, JsonObject journal) {
        List<String> failed = new ArrayList<>();
        for (int i = doneSteps.size() - 1; i >= 0; i--) {
            JsonObject st = doneSteps.get(i);
            if (!"move".equals(st.get("kind").getAsString())) {
                continue; // folders and uploads stay: nothing is ever deleted
            }
            try {
                JsonObject back = new JsonObject();
                back.addProperty("kind", "move");
                back.addProperty("from", st.get("to").getAsString());
                back.addProperty("to", st.get("from").getAsString());
                step(sid, back); // tried again after a passing error, as every step (audit)
                synchronized (journal) {
                    st.addProperty("putBack", true);
                }
            } catch (Ptero.Failed | RuntimeException f) {
                failed.add(st.get("to").getAsString() + " → " + st.get("from").getAsString() + ": " + f.getMessage());
            }
        }
        return failed.isEmpty() ? null : String.join("; ", failed);
    }

    private static String name(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static String dir(String path) {
        return path.substring(0, path.lastIndexOf('/') + 1);
    }

    /** The Action Log's words for a step (folders are not logged). */
    static String describe(JsonObject st) {
        String to = st.get("to").getAsString();
        return switch (st.get("kind").getAsString()) {
            case "upload" -> "uploaded " + name(to) + " to " + dir(to);
            case "move" -> {
                String from = st.get("from").getAsString();
                yield from.startsWith("/mods/") ? "moved " + name(from) + " out of /mods to " + dir(to)
                        : to.startsWith("/mods/") ? "moved " + name(to) + " into /mods" : "moved " + from + " to " + to;
            }
            default -> null;
        };
    }

    static String summary(String kind, JsonObject s, JsonObject journal) {
        List<String> outs = new ArrayList<>(), ins = new ArrayList<>();
        s.getAsJsonArray("old").forEach(o -> outs.add(o.getAsJsonObject().get("file").getAsString()));
        s.getAsJsonArray("new").forEach(o -> ins.add(o.getAsJsonObject().get("file").getAsString()));
        String change = (outs.isEmpty() ? "" : String.join(", ", outs) + " → ") + String.join(", ", ins);
        return (kind.equals("undo") ? "UNDO done: " + String.join(", ", outs) + " back in /mods, " + String.join(", ", ins) + " out"
                : "mods updated: " + change) + (NOW.equals(str(journal, "mode")) ? "; the server starts with them" : "; takes effect at the next restart");
    }

    // ------------------------------------------------------------------ UNDO

    /** The last APPLY that UNDO would reverse, with each server's steps or why it is refused there (set CG R8). */
    public JsonObject undoPlan() throws Exception {
        PanelStore.ModsBatchRow last = lastApply();
        if (last == null) {
            return refused("Nothing to undo: the last batch was an UNDO, or no batch changed a server.");
        }
        JsonObject j = JsonParser.parseString(last.journal()).getAsJsonObject();
        String oldDir = j.get("oldDir").getAsString(), undone = oldDir + "/undone";
        JsonArray servers = new JsonArray();
        int ok = 0;
        StringBuilder print = new StringBuilder(last.id() + "\n");
        for (JsonElement e : j.getAsJsonArray("servers")) {
            JsonObject s = e.getAsJsonObject();
            if (!"done".equals(str(s, "status"))) {
                continue; // put back, not started or stuck: nothing of this batch is there to undo
            }
            String sid = str(s, "identifier");
            JsonObject x = server(str(s, "bsp"), sid, str(s, "name"), "");
            JsonArray news = s.getAsJsonArray("new"), olds = s.getAsJsonArray("old");
            x.add("new", news);
            x.add("old", olds);
            String why = null;
            try {
                Map<String, Long> mods = sizes(sid, "/mods"), inOld = sizes(sid, oldDir), inUndone = sizes(sid, undone);
                Set<String> newNames = new LinkedHashSet<>();
                for (JsonElement n : news) {
                    String f = n.getAsJsonObject().get("file").getAsString();
                    long size = n.getAsJsonObject().get("size").getAsLong();
                    newNames.add(f);
                    if (!Long.valueOf(size).equals(mods.get(f))) {
                        why = f + (mods.containsKey(f) ? " changed" : " is gone from /mods") + " since the batch";
                    } else if (inUndone.containsKey(f)) {
                        why = undone + "/ already has a " + f;
                    }
                }
                if (s.has("after") && why == null) { // a jar added to /mods since: UNDO could leave two copies of one mod (SU-252)
                    Set<String> then = new java.util.HashSet<>();
                    s.getAsJsonArray("after").forEach(a -> then.add(a.getAsString()));
                    List<String> added = mods.keySet().stream().filter(f -> f.toLowerCase(java.util.Locale.ROOT).endsWith(".jar") && !then.contains(f)).sorted().toList();
                    if (!added.isEmpty()) {
                        why = "jars were added to /mods since the batch (" + String.join(", ", added) + "), so UNDO could leave two copies of a mod: put it back by SFTP";
                    }
                }
                for (JsonElement o : olds) {
                    String f = o.getAsJsonObject().get("file").getAsString();
                    long size = o.getAsJsonObject().get("size").getAsLong();
                    if (!Long.valueOf(size).equals(inOld.get(f))) {
                        why = f + (inOld.containsKey(f) ? " changed" : " is gone") + " in " + oldDir + "/ since the batch";
                    } else if (mods.containsKey(f) && !newNames.contains(f)) {
                        why = "a " + f + " is in /mods again";
                    }
                }
            } catch (Ptero.Failed f) {
                why = "its files could not be listed: " + f.getMessage();
            }
            JsonArray steps = new JsonArray();
            if (why == null) {
                steps.add(step("folder", null, undone, null));
                news.forEach(n -> {
                    String f = n.getAsJsonObject().get("file").getAsString();
                    steps.add(step("move", "/mods/" + f, undone + "/" + f, null));
                });
                olds.forEach(o -> {
                    String f = o.getAsJsonObject().get("file").getAsString();
                    steps.add(step("move", oldDir + "/" + f, "/mods/" + f, null));
                });
                x.addProperty("message", olds.size() + " back, " + news.size() + " out to " + undone + "/.");
                ok++;
            } else {
                x.addProperty("status", "refused");
                x.addProperty("message", "Refused: " + why + ".");
            }
            x.add("steps", steps);
            servers.add(x);
            print.append(x.get("bsp").getAsString()).append('|').append(x.get("status").getAsString()).append('|').append(steps).append('\n');
        }
        JsonObject o = new JsonObject();
        o.addProperty("ok", ok > 0);
        o.addProperty("id", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(print.toString().getBytes(StandardCharsets.UTF_8))).substring(0, 16));
        o.addProperty("batch", last.id());
        o.addProperty("batchAt", last.atMs());
        o.addProperty("oldDir", oldDir);
        o.addProperty("kind", "undo");
        o.add("servers", servers);
        o.addProperty("message", ok == 0 ? "Nothing can be undone: " + (servers.isEmpty() ? "no server was changed by the last batch." : "every server's files changed since.")
                : ok + " server" + (ok == 1 ? "" : "s") + " go back" + (servers.size() > ok ? "; " + (servers.size() - ok) + " refused, as their files changed since." : "."));
        return o;
    }

    private Map<String, Long> sizes(String sid, String dir) throws Ptero.Failed {
        Map<String, Long> out = new LinkedHashMap<>();
        ptero.listIfThere(sid, dir).stream().filter(Ptero.Entry::file).forEach(e -> out.put(e.name(), e.size())); // none when missing (SU-257)
        return out;
    }

    private PanelStore.ModsBatchRow lastApply() throws Exception {
        List<PanelStore.ModsBatchRow> rows = store.modsBatches(20);
        for (PanelStore.ModsBatchRow r : rows) {
            if ("cancelled".equals(r.state()) || "maintenance".equals(r.kind())) {
                continue; // changed no file: the APPLY before it can still be undone (SU-252)
            }
            return "apply".equals(r.kind()) && Set.of("done", "failed", "interrupted", "partly done").contains(r.state()) ? r : null;
        }
        return null;
    }

    /** One press of UNDO, as {@link #apply}. */
    public JsonObject undo(Account me, String planId, String mode, boolean second, String code, CodeCheck codes) throws Exception {
        long pressedAt = clock.getAsLong();
        if (running.get() != 0) {
            return refused("A batch is running: wait for it to finish.");
        }
        String m = mode(mode);
        if (m != null) {
            return refused(m);
        }
        if (second) { // the code first, then UNDO's plan again (audit: as APPLY)
            JsonObject answer = press(me, "undo", planId + "|" + mode, true, code, codes, pressedAt);
            if (answer != null) {
                return answer;
            }
        }
        JsonObject plan = undoPlan();
        if (!plan.get("ok").getAsBoolean()) {
            return refused(plan.get("message").getAsString());
        }
        if (!plan.get("id").getAsString().equals(planId)) {
            return refused("What UNDO would do changed since you saw it: look at it again.");
        }
        if (!second) {
            return press(me, "undo", planId + "|" + mode, false, code, codes, pressedAt);
        }
        if (!running.compareAndSet(0, -1)) {
            return refused("A batch is running: wait for it to finish.");
        }
        long undoOf = plan.get("batch").getAsLong();
        JsonObject journal = new JsonObject();
        journal.addProperty("kind", "undo");
        journal.addProperty("planId", planId);
        journal.addProperty("mode", mode);
        journal.addProperty("oldDir", plan.get("oldDir").getAsString());
        journal.add("servers", plan.getAsJsonArray("servers"));
        long id;
        try {
            id = store.insertModsBatch(new PanelStore.ModsBatchRow(0, clock.getAsLong(), me.mcName, "undo", "running", journal.toString(), undoOf));
            running.set(id);
        } catch (Exception e) {
            running.set(0);
            throw e;
        }
        begin(id, me, journal, "undo", undoOf, mode);
        JsonObject o = ok("Undoing the batch of " + undoOf + ": " + plan.get("message").getAsString());
        o.addProperty("batch", id);
        return o;
    }

    // ------------------------------------------------------------------ what the page reads

    /** The newest batches with their journals, and the one running. */
    public JsonObject batches(int limit) throws Exception {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("running", running());
        if (maintenance != null) {
            o.add("maintenance", maintenance.json());
        }
        JsonArray a = new JsonArray();
        for (PanelStore.ModsBatchRow r : store.modsBatches(Math.max(1, Math.min(limit, 20)))) {
            JsonObject x = new JsonObject();
            x.addProperty("id", r.id());
            x.addProperty("at", r.atMs());
            x.addProperty("by", r.byName());
            x.addProperty("kind", r.kind());
            x.addProperty("state", r.state());
            x.addProperty("undoOf", r.undoOf());
            x.add("journal", JsonParser.parseString(r.journal()));
            a.add(x);
        }
        o.add("batches", a);
        return o;
    }
}
