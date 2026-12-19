package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.store.Account;
import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maintenance mode (SU-250b; D1048, D1049, D1057 to D1063): the servers in a batch get their alerts paused, one
 * countdown (the game server's own titles through {@code maintenance_warning}, or the console's where that fails, D1047),
 * then Pterodactyl's stop; once every server has stopped (or is stuck), the files of each stopped server, then
 * Pterodactyl's start (never restart). A server is live again when its Server Utilities snapshot is heard after its start,
 * and its alerts come back on; not heard within 15 minutes, they come back on anyway and the normal NOT BACK alert follows.
 *
 * <p>A server already off gets its files and stays off (D1061). A server that has not stopped 5 minutes after the stop
 * waits with its alerts paused for the Owner's KILL (two presses) or WAIT 5 MORE; the panel never kills on its own, and
 * the others go on (D1059). CANCEL during the countdown stops it with nothing shut down (D1062). MAINTENANCE on its own
 * stops the servers chosen and holds them until END MAINTENANCE starts them.
 *
 * <p>Driven by {@link #tick}, once a second; every step is in the batch's journal and the Action Log.
 */
public final class ModMaintenance {
    public static final long COUNTDOWN_MS = 60_000L, STOP_WAIT_MS = 5 * 60_000L, KILL_WAIT_MS = 60_000L, LIVE_WAIT_MS = 15 * 60_000L, POLL_MS = 3_000L;
    /** Pterodactyl keeps a server's state this long (its resources answer is cached 20 s): OFFLINE must hold past it (audit). */
    public static final long STATE_CACHE_MS = 21_000L;
    /** How many times a start is sent before the server is left for a person to start. */
    public static final int START_TRIES = 5;
    private volatile long stateCacheMs = STATE_CACHE_MS;

    /** Tests that are not about the state cache run without it (one dedicated test keeps it). */
    ModMaintenance stateCache(long ms) {
        stateCacheMs = ms;
        return this;
    }
    public static final int[] MARKS = {60, 30, 5, 4, 3, 2, 1};

    /** Sends an action to game servers: per server, null when it answered yes, else why not (no answer included). */
    public interface Game {
        Map<String, String> ask(List<String> servers, Account by, String action);
    }

    /** The per-server alert pause (D1057). */
    public interface Alerts {
        void pause(String server);

        void resume(String server);
    }

    /** One server in the run. */
    private static final class Srv {
        final JsonObject j, lock;
        final String sid, bsp;
        boolean wasOff, filesQueued;
        volatile boolean console, stopUnsent;
        int nextMark;
        volatile String phase; // read by json() without the clock's lock (SU-252)
        volatile long deadline;
        long startAt, lastPoll;
        /** When OFFLINE was first read in an unbroken run (0: not since the last other reading). */
        long firstOffline;
        /** An "off" server read as not off during the countdown: someone started it. */
        boolean seenOn;
        int startTries;
        long nextStart;

        Srv(JsonObject j, JsonObject journal) {
            this.j = j;
            this.lock = journal; // the batch's journal: the runner's file steps change it too (SU-252)
            this.sid = ModApply.str(j, "identifier");
            this.bsp = ModApply.str(j, "bsp");
        }
    }

    private static final class Run {
        long id, undoOf, countdownEnds;
        Account me;
        JsonObject journal;
        String kind;
        volatile boolean stopsSent;
        boolean filesGate, filesFailed;
        int refused;
        final List<Srv> servers = new ArrayList<>();
    }

    private final ModApply apply;
    private final Game game;
    private final Alerts alerts;
    private final Map<String, Long> heard = new ConcurrentHashMap<>();
    private final Map<Long, String[]> pending = new ConcurrentHashMap<>();
    private volatile Run run;

    public ModMaintenance(ModApply apply, Game game, Alerts alerts) {
        this.apply = apply;
        this.game = game;
        this.alerts = alerts;
    }

    private long now() {
        return apply.clock().getAsLong();
    }

    /** Every snapshot the feed takes: the newest time each server was heard (a planned stop's last word is not "live"). */
    public void heard(String server, long heardAt, JsonObject snapshot) {
        if (snapshot.has("stopping") && snapshot.get("stopping").getAsBoolean()) {
            return;
        }
        heard.merge(server.toLowerCase(Locale.ROOT), heardAt, Math::max);
    }

    private void phase(Srv s, String phase) {
        s.phase = phase;
        synchronized (s.lock) {
            s.j.addProperty("phase", phase);
            s.j.addProperty("phaseAt", now());
        }
    }

    private static void put(Srv s, String k, String v) {
        synchronized (s.lock) {
            s.j.addProperty(k, v);
        }
    }

    private void line(Run r, Srv s, String text) {
        apply.line(r.journal, s.bsp, r.me, "maintenance: " + text);
    }

    private void save(Run r) {
        apply.save(r.id, "running", r.journal);
        apply.changed();
    }

    // ------------------------------------------------------------------ the start

    /** Starts a run for a batch whose row is written and whose slot is claimed (from APPLY, UNDO or MAINTENANCE alone). */
    synchronized void begin(long id, Account me, JsonObject journal, String kind, long undoOf) {
        Run r = new Run();
        r.id = id;
        r.me = me;
        r.journal = journal;
        r.kind = kind;
        r.undoOf = undoOf;
        r.countdownEnds = now() + COUNTDOWN_MS;
        journal.addProperty("countdownEnds", r.countdownEnds);
        for (JsonElement e : journal.getAsJsonArray("servers")) {
            JsonObject j = e.getAsJsonObject();
            if ("refused".equals(ModApply.str(j, "status"))) {
                r.refused++;
                continue;
            }
            Srv s = new Srv(j, journal);
            String before = ModApply.str(j, "stateBefore");
            if (before == null || before.isEmpty() || "unknown".equals(before)) {
                try {
                    before = apply.ptero().state(s.sid).name().toLowerCase(Locale.ROOT);
                } catch (Ptero.Failed f) {
                    before = "unknown";
                }
                j.addProperty("stateBefore", before);
            }
            s.wasOff = "offline".equals(before);
            r.servers.add(s);
        }
        run = r;
        List<String> warn = new ArrayList<>();
        for (Srv s : r.servers) {
            alerts.pause(s.bsp);
            if (s.wasOff) {
                phase(s, "off");
                line(r, s, "alerts paused; it is off already, so no warning and no stop (D1061)");
            } else {
                phase(s, "warning");
                warn.add(s.bsp);
            }
        }
        save(r);
        if (!warn.isEmpty()) {
            Run started = r;
            apply.runner().execute(() -> warn(started, warn));
        }
    }

    /** The warning on each running server, by its own action, else by its console (D1047). */
    private void warn(Run r, List<String> servers) {
        Map<String, String> why;
        try {
            why = game.ask(servers, r.me, "maintenance_warning");
        } catch (RuntimeException e) {
            why = new java.util.LinkedHashMap<>();
            for (String s : servers) {
                why.put(s, e.getMessage());
            }
        }
        synchronized (this) {
            if (run != r) {
                return;
            }
            for (Srv s : r.servers) {
                if (!servers.contains(s.bsp)) {
                    continue;
                }
                String w = why.get(s.bsp);
                if (w == null && why.containsKey(s.bsp)) {
                    line(r, s, "alerts paused; players warned by the server's titles: it stops in " + COUNTDOWN_MS / 1000 + " s");
                } else {
                    s.console = true;
                    line(r, s, "alerts paused; the warning goes by console, as the server's own did not answer (" + (w == null ? "no answer" : w) + ")");
                }
            }
            save(r);
        }
    }

    // ------------------------------------------------------------------ the clock

    /** Once a second: the console's warning marks, the stop, waiting for it, the files, the start, live again. */
    public synchronized void tick() {
        Run r = run;
        if (r == null) {
            return;
        }
        long now = now();
        if (!r.stopsSent) {
            long remaining = r.countdownEnds - now;
            for (Srv s : r.servers) {
                if (s.console && "warning".equals(s.phase)) {
                    consoleMarks(s, remaining);
                }
            }
            if (remaining > 0 && r.servers.stream().anyMatch(s -> "warning".equals(s.phase))) {
                return;
            }
            r.stopsSent = true;
            for (Srv s : r.servers) {
                if ("warning".equals(s.phase)) {
                    stop(r, s, now);
                }
            }
            save(r);
        }
        boolean changed = false;
        for (Srv s : r.servers) { // a server that was off is watched through the countdown: started by someone, its files wait (audit)
            if ("off".equals(s.phase) && !r.filesGate && now - s.lastPoll >= POLL_MS) {
                s.lastPoll = now;
                try {
                    Ptero.State st = apply.ptero().state(s.sid);
                    if (st == Ptero.State.OFFLINE) {
                        if (s.firstOffline == 0) {
                            s.firstOffline = now;
                        }
                    } else if (st != Ptero.State.UNKNOWN) {
                        s.firstOffline = 0;
                        s.seenOn = true;
                    }
                } catch (Ptero.Failed f) {
                    // the next poll
                }
            }
        }
        for (Srv s : r.servers) {
            if ("stopping".equals(s.phase) && now - s.lastPoll >= POLL_MS) {
                s.lastPoll = now;
                if (s.stopUnsent) {
                    try {
                        apply.ptero().power(s.sid, "stop");
                        s.stopUnsent = false;
                        line(r, s, "stop sent (Pterodactyl's stop), at the next try");
                        changed = true;
                    } catch (Ptero.Failed again) {
                        // tried again at the next poll
                    }
                }
                Ptero.State st;
                try {
                    st = apply.ptero().state(s.sid);
                } catch (Ptero.Failed f) {
                    st = Ptero.State.UNKNOWN;
                }
                if (st == Ptero.State.OFFLINE && s.firstOffline == 0) {
                    s.firstOffline = now; // Pterodactyl keeps a server's state 20 s: a stale "offline" must not open its files (audit)
                }
                if (st != Ptero.State.OFFLINE) {
                    s.firstOffline = 0;
                }
                if (st == Ptero.State.OFFLINE && now - s.firstOffline >= stateCacheMs) {
                    phase(s, "stopped");
                    line(r, s, "stopped");
                    changed = true;
                } else if (now >= s.deadline) {
                    phase(s, "stuck");
                    line(r, s, "not stopped " + (s.j.has("killedAt") ? "after KILL" : "within " + STOP_WAIT_MS / 60_000 + " minutes")
                            + ": waiting for KILL or WAIT 5 MORE on the MODS tab; its alerts stay paused");
                    changed = true;
                }
            }
        }
        if (!r.filesGate && r.servers.stream().noneMatch(s -> "warning".equals(s.phase) || "stopping".equals(s.phase))) {
            r.filesGate = true; // D1049: all stopped (or stuck), then the files
            changed = true;
        }
        if (r.filesGate) {
            for (Srv s : r.servers) {
                if (("stopped".equals(s.phase) || "off".equals(s.phase)) && !s.filesQueued) {
                    s.filesQueued = true;
                    if ("off".equals(s.phase) && !"maintenance".equals(r.kind)
                            && (s.seenOn || s.firstOffline == 0 || now - s.firstOffline < stateCacheMs || !offNow(s))) { // started by someone during the countdown (SU-252, audit)
                        put(s, "status", "not_started");
                        phase(s, "off_kept");
                        alerts.resume(s.bsp);
                        line(r, s, "it was off, but it is running now (started during the countdown): its files are not changed; alerts back on");
                        changed = true;
                        continue;
                    }
                    if ("maintenance".equals(r.kind)) {
                        phase(s, s.wasOff ? "off_done" : "held");
                        if (!s.wasOff) {
                            line(r, s, "held stopped until END MAINTENANCE");
                        }
                    } else {
                        phase(s, "files");
                        Run rr = r;
                        apply.runner().execute(() -> files(rr, s));
                    }
                    changed = true;
                }
            }
        }
        for (Srv s : r.servers) {
            switch (s.phase) {
                case "ready" -> {
                    if (now >= s.nextStart) {
                        start(r, s, now);
                        changed = true;
                    }
                }
                case "starting" -> {
                    Long h = heard.get(s.bsp.toLowerCase(Locale.ROOT));
                    if (h != null && h > s.startAt) {
                        phase(s, "live");
                        alerts.resume(s.bsp);
                        line(r, s, "live again: its snapshot is heard; alerts back on");
                        changed = true;
                    } else if (now >= s.deadline) {
                        phase(s, "not_heard");
                        alerts.resume(s.bsp);
                        line(r, s, "not heard within " + LIVE_WAIT_MS / 60_000 + " minutes of its start: alerts back on (a NOT BACK alert follows if it is down)");
                        changed = true;
                    }
                }
                case "off_done" -> {
                    phase(s, "off_kept");
                    alerts.resume(s.bsp);
                    line(r, s, "it stays off, as it was before; alerts back on");
                    changed = true;
                }
                default -> {
                }
            }
        }
        if (changed) {
            save(r);
        }
        if (run == r && r.servers.stream().allMatch(s -> Set.of("live", "not_heard", "off_kept", "start_failed", "left_stopped").contains(s.phase))) {
            boolean skipped = !"maintenance".equals(r.kind) && r.servers.stream().anyMatch(s -> {
                synchronized (s.lock) {
                    return "not_started".equals(ModApply.str(s.j, "status"));
                }
            });
            finish(r, r.filesFailed ? "failed" : skipped ? "partly done" : "done"); // "partly done" keeps the staged jars (SU-252)
        }
    }

    private boolean offNow(Srv s) {
        try {
            return apply.ptero().state(s.sid) == Ptero.State.OFFLINE;
        } catch (Ptero.Failed f) {
            return false; // not known: its files wait for none of the guesses
        }
    }

    private void stop(Run r, Srv s, long now) {
        try {
            apply.ptero().power(s.sid, "stop");
            phase(s, "stopping");
            s.deadline = now + STOP_WAIT_MS;
            s.lastPoll = Long.MIN_VALUE / 2;
            line(r, s, "stop sent (Pterodactyl's stop)");
        } catch (Ptero.Failed f) {
            phase(s, "stopping"); // tried again every 3 s while it waits (SU-252)
            s.stopUnsent = true;
            s.deadline = now + STOP_WAIT_MS;
            s.lastPoll = now;
            line(r, s, "the stop could not be sent (" + f.getMessage() + "): trying again while it waits");
        }
    }

    private void start(Run r, Srv s, long now) {
        try {
            apply.ptero().power(s.sid, "start");
            phase(s, "starting");
            s.startAt = now;
            s.deadline = now + LIVE_WAIT_MS;
            line(r, s, "start sent (Pterodactyl's start)");
        } catch (Ptero.Failed f) { // a start is safe to send again (Wings ignores it for a running server): tried again before giving up (audit)
            s.startTries++;
            if (s.startTries < START_TRIES) {
                s.nextStart = now + POLL_MS * s.startTries;
                line(r, s, "the start could not be sent (" + f.getMessage() + "): trying again");
                return;
            }
            phase(s, "start_failed");
            alerts.resume(s.bsp);
            line(r, s, "the start could not be sent after " + START_TRIES + " tries (" + f.getMessage() + "): alerts back on; start it on Pterodactyl");
        }
    }

    /** One server's files (in the background), then ready to start, or staying off. After a failure, the rest are not changed, only started. */
    private void files(Run r, Srv s) {
        boolean skip;
        synchronized (this) {
            skip = r.filesFailed;
        }
        boolean ok = true;
        if (skip) {
            put(s, "status", "not_started");
            apply.line(r.journal, s.bsp, r.me, "maintenance: files not changed, as an earlier server's failed");
        } else {
            try {
                ok = apply.filesOn(r.id, r.me, r.journal, s.j, r.kind);
            } catch (RuntimeException e) { // never left in "files" for ever: counted as failed, and started as the others
                ok = false;
                put(s, "message", "The files stopped on an error: " + e);
            }
        }
        synchronized (this) {
            if (run != r) {
                return;
            }
            if (!ok) {
                r.filesFailed = true;
            }
            String status;
            synchronized (s.lock) {
                status = ModApply.str(s.j, "status");
            }
            if ("stuck".equals(status)) { // its /mods could not all be put back: never started like that (SU-252)
                phase(s, "left_stopped");
                alerts.resume(s.bsp);
                line(r, s, "left " + (s.wasOff ? "off" : "stopped") + ": its /mods could not all be put back, so it is not started. Check /mods by SFTP, then start it on Pterodactyl. Alerts back on");
            } else {
                phase(s, s.wasOff ? "off_done" : "ready");
            }
            save(r);
        }
    }

    /** The console's countdown: the marks now due, the last of them shown (a late tick shows only the newest). */
    private void consoleMarks(Srv s, long remainingMs) {
        int due = -1;
        for (int i = s.nextMark; i < MARKS.length; i++) {
            if (remainingMs <= MARKS[i] * 1000L) {
                due = i;
            }
        }
        if (due < 0) {
            return;
        }
        s.nextMark = due + 1;
        int sec = MARKS[due];
        Run r = run;
        apply.runner().execute(() -> { // never under the clock's lock: CANCEL must not wait for Pterodactyl (SU-252)
            for (String c : consoleWarning(sec)) {
                if (run != r || !"warning".equals(s.phase)) {
                    return; // cancelled meanwhile: no more lines
                }
                try {
                    apply.ptero().command(s.sid, c);
                } catch (Ptero.Failed f) {
                    put(s, "consoleError", f.getMessage());
                }
            }
        });
    }

    /** The warning as console commands: the same words as the game server's own (D1063). */
    static List<String> consoleWarning(int seconds) {
        boolean big = seconds >= 30;
        return List.of("title @a times " + (big ? "10 70 20" : "2 22 2"),
                "title @a subtitle {\"text\":\"Maintenance in " + seconds + " s: please leave now\"}",
                "title @a title {\"text\":\"Server going down\",\"color\":\"gold\"}",
                "tellraw @a {\"text\":\"[Maintenance] This server is going down in " + seconds + " s. Please leave now.\",\"color\":\"gold\"}");
    }

    static final String CONSOLE_CANCEL = "tellraw @a {\"text\":\"[Maintenance] Cancelled: this server is staying up.\",\"color\":\"gold\"}";

    private void finish(Run r, String state) {
        if (run != r) {
            return;
        }
        run = null;
        apply.end(r.id, r.journal, r.kind, r.undoOf, state, r.refused);
    }

    // ------------------------------------------------------------------ the Owner's keys

    private static JsonObject answer(boolean ok, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", ok);
        o.addProperty("message", message);
        return o;
    }

    /** CANCEL during the countdown (D1062): the countdown stopped on every server, nothing shut down, alerts back on. */
    public JsonObject cancel(Account me) {
        Run r;
        List<String> warned = new ArrayList<>();
        synchronized (this) {
            r = run;
            if (r == null) {
                return answer(false, "No maintenance is running.");
            }
            if (r.stopsSent && r.servers.stream().anyMatch(s -> !"warning".equals(s.phase) && !s.phase.startsWith("off") && !("stopping".equals(s.phase) && s.stopUnsent))) {
                return answer(false, "Too late to cancel: the stop has been sent."); // until Pterodactyl takes a stop, CANCEL still works (SU-252)
            }
            for (Srv s : r.servers) {
                alerts.resume(s.bsp);
                if ("stopping".equals(s.phase)) { // its stop never taken: its players heard "going down", so they hear it stays up
                    try {
                        apply.ptero().command(s.sid, CONSOLE_CANCEL);
                    } catch (Ptero.Failed f) {
                        put(s, "consoleError", f.getMessage());
                    }
                }
                if ("warning".equals(s.phase)) {
                    warned.add(s.bsp); // its own countdown may run even when its answer was lost (SU-252)
                    if (s.console) {
                        try {
                            apply.ptero().command(s.sid, CONSOLE_CANCEL);
                        } catch (Ptero.Failed f) {
                            put(s, "consoleError", f.getMessage());
                        }
                    }
                }
                phase(s, "cancelled");
                apply.line(r.journal, s.bsp, me, "maintenance cancelled by " + me.mcName + " during the countdown: nothing was stopped; alerts back on");
            }
            run = null;
        }
        if (!warned.isEmpty()) {
            try {
                game.ask(warned, me, "maintenance_cancel");
            } catch (RuntimeException ignored) {
                // their countdown ends on its own; nothing stops them
            }
        }
        apply.end(r.id, r.journal, r.kind, r.undoOf, "cancelled", r.refused);
        return answer(true, "Cancelled: nothing was stopped, and the servers' alerts are back on.");
    }

    /** KILL for a server that has not stopped (D1059): two presses, sent only when the Owner says so. */
    public synchronized JsonObject kill(Account me, String bsp, boolean second) {
        Srv s = find(bsp);
        if (s == null || !"stuck".equals(s.phase)) {
            return answer(false, "KILL is only for a server that has not stopped.");
        }
        if (!second) {
            pending.put(me.id, new String[]{"kill", bsp, String.valueOf(now())});
            JsonObject o = answer(true, "SURE? KILL " + bsp + ": press again within 3 seconds.");
            o.addProperty("sure", true);
            return o;
        }
        String[] p = pending.remove(me.id);
        if (p == null || !p[0].equals("kill") || !p[1].equals(bsp) || now() - Long.parseLong(p[2]) > ModApply.SURE_MS + ModApply.SURE_GRACE_MS) {
            return answer(false, "Press KILL first, then SURE? KILL within 3 seconds.");
        }
        try {
            apply.ptero().power(s.sid, "kill");
        } catch (Ptero.Failed f) {
            return answer(false, "Pterodactyl did not take the KILL: " + f.getMessage());
        }
        put(s, "killedAt", String.valueOf(now()));
        phase(s, "stopping");
        s.deadline = now() + KILL_WAIT_MS;
        s.lastPoll = Long.MIN_VALUE / 2;
        apply.line(run.journal, s.bsp, me, "maintenance: KILL sent by " + me.mcName);
        save(run);
        return answer(true, "KILL sent to " + bsp + ".");
    }

    /** WAIT 5 MORE for a server that has not stopped. */
    public synchronized JsonObject waitMore(Account me, String bsp) {
        Srv s = find(bsp);
        if (s == null || !"stuck".equals(s.phase)) {
            return answer(false, "WAIT 5 MORE is only for a server that has not stopped.");
        }
        phase(s, "stopping");
        s.deadline = now() + STOP_WAIT_MS;
        s.stopUnsent = true; // the stop is sent again: one never taken, or lost, gets another chance (SU-252)
        s.lastPoll = Long.MIN_VALUE / 2;
        apply.line(run.journal, s.bsp, me, "maintenance: " + me.mcName + " waits 5 more minutes for the stop, and the stop is sent again");
        save(run);
        return answer(true, "Waiting 5 more minutes for " + bsp + " to stop.");
    }

    /** END MAINTENANCE (MAINTENANCE on its own): the held servers started. */
    public synchronized JsonObject endHeld(Account me) {
        Run r = run;
        if (r == null || !"maintenance".equals(r.kind)) {
            return answer(false, "No MAINTENANCE on its own is running.");
        }
        int n = 0;
        for (Srv s : r.servers) {
            if ("held".equals(s.phase)) {
                phase(s, "ready");
                n++;
            }
        }
        if (n == 0) {
            return answer(false, "No server is held yet: they are still stopping.");
        }
        apply.line(r.journal, "", me, "maintenance: END MAINTENANCE by " + me.mcName + ": " + n + " server" + (n == 1 ? "" : "s") + " start");
        save(r);
        return answer(true, "Starting " + n + " server" + (n == 1 ? "" : "s") + ".");
    }

    private Srv find(String bsp) {
        Run r = run;
        if (r == null || bsp == null) {
            return null;
        }
        return r.servers.stream().filter(s -> s.bsp.equalsIgnoreCase(bsp)).findFirst().orElse(null);
    }

    /** The run for the page: its batch, the countdown's end, each server's phase. */
    /** The run as the page shows it: read without the clock's lock, so a slow Pterodactyl never holds up the page (SU-252). */
    public JsonObject json() {
        JsonObject o = new JsonObject();
        Run r = run;
        o.addProperty("running", r != null);
        if (r != null) {
            o.addProperty("batch", r.id);
            o.addProperty("kind", r.kind);
            o.addProperty("countdownEnds", r.countdownEnds);
            o.addProperty("canCancel", !r.stopsSent);
            JsonArray a = new JsonArray();
            for (Srv s : r.servers) {
                JsonObject x = new JsonObject();
                x.addProperty("bsp", s.bsp);
                x.addProperty("phase", s.phase);
                x.addProperty("console", s.console);
                if ("stopping".equals(s.phase) || "starting".equals(s.phase)) {
                    x.addProperty("deadline", s.deadline);
                }
                a.add(x);
            }
            o.add("servers", a);
        }
        return o;
    }

    // ------------------------------------------------------------------ MAINTENANCE on its own (D1062)

    /** MAINTENANCE on its own: the servers picked (by BSP name), two presses and a fresh code, then countdown, stop, held. */
    public JsonObject alone(Account me, List<String> picked, boolean second, String code, ModApply.CodeCheck codes) throws Exception {
        long pressedAt = now(); // timed when it arrives, before Pterodactyl is asked (SU-252)
        if (apply.running() != 0) {
            return answer(false, "A batch is running: wait for it to finish.");
        }
        if (picked.isEmpty()) {
            return answer(false, "Pick the servers to stop.");
        }
        ModLists.Read lists = ModLists.read(apply.store(), keyOf());
        List<Ptero.Server> seen = apply.ptero().servers();
        JsonArray servers = new JsonArray();
        List<String> names = new ArrayList<>();
        for (String bsp : picked) {
            ModLists.ModList l = lists.lists().stream().filter(x -> x.server().equalsIgnoreCase(bsp)).findFirst().orElse(null);
            Ptero.Server s = l == null ? null : seen.stream().filter(x -> x.uuid().equalsIgnoreCase(l.ptero())).findFirst().orElse(null);
            if (s == null) {
                return answer(false, bsp + " cannot be stopped from the MODS tab: no mod list names it, or bsp-deployer cannot see its Pterodactyl server.");
            }
            if (!s.permissions().contains("control.stop") || !s.permissions().contains("control.start")) {
                return answer(false, "bsp-deployer may not stop and start " + l.server() + ".");
            }
            JsonObject j = new JsonObject();
            j.addProperty("bsp", l.server());
            j.addProperty("identifier", s.identifier());
            j.addProperty("name", s.name());
            j.addProperty("stateBefore", "");
            j.addProperty("status", "pending");
            j.add("steps", new JsonArray());
            j.add("old", new JsonArray());
            j.add("new", new JsonArray());
            servers.add(j);
            names.add(l.server());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        String planId = String.join(",", names);
        long now = pressedAt;
        if (!second) {
            pending.put(me.id, new String[]{"alone", planId, String.valueOf(now())}); // stamped after Pterodactyl was asked
            JsonObject o = answer(true, "SURE? START MAINTENANCE on " + String.join(", ", names) + ": press again within 3 seconds, with a fresh authenticator code.");
            o.addProperty("sure", true);
            return o;
        }
        String[] p = pending.remove(me.id);
        if (p == null || !p[0].equals("alone") || !p[1].equals(planId) || now - Long.parseLong(p[2]) > ModApply.SURE_MS + ModApply.SURE_GRACE_MS) {
            return answer(false, "Press START MAINTENANCE first, then SURE? within 3 seconds.");
        }
        String why = codes.check(me.id, code);
        if (why != null) {
            return answer(false, why);
        }
        if (!apply.claim()) {
            return answer(false, "A batch is running: wait for it to finish.");
        }
        JsonObject journal = new JsonObject();
        journal.addProperty("kind", "maintenance");
        journal.addProperty("mode", ModApply.NOW);
        journal.add("servers", servers);
        long id;
        try {
            id = apply.store().insertModsBatch(new PanelStore.ModsBatchRow(0, now, me.mcName, "maintenance", "running", journal.toString(), 0));
            apply.claimed(id);
        } catch (Exception e) {
            apply.release();
            throw e;
        }
        begin(id, me, journal, "maintenance", 0);
        JsonObject o = answer(true, "Maintenance on " + String.join(", ", names) + ": " + COUNTDOWN_MS / 1000 + " s to the stop.");
        o.addProperty("batch", id);
        return o;
    }

    private volatile byte[] key;

    /** The action key the mod lists are signed with. */
    public ModMaintenance withKey(byte[] k) {
        this.key = k;
        return this;
    }

    private byte[] keyOf() {
        return key;
    }
}
