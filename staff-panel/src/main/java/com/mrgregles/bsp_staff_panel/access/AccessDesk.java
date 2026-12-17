package com.mrgregles.bsp_staff_panel.access;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.alerts.QuietTimes;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.store.Account;
import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The ACCESS page's rules (VA-SU1, SU-254; D1066 to D1077), all checked here and not only on the page:
 * <ul>
 *   <li><b>Who (D1067):</b> Admins and Owners switch network maintenance and edit the allow list; only Owners switch the
 *       whitelist; everyone logged in sees it all.</li>
 *   <li><b>Presses (D1068):</b> turning maintenance or the whitelist on, changing the end, and removing a player take
 *       two presses by the same person, the second within {@link #SURE_MS}; turning off and adding take one.</li>
 *   <li><b>The alert pause (D1069):</b> turning network maintenance on with the tick turns the alerts' MAINTENANCE on
 *       (D885) when alerts are ON. That pause ends when the proxy reports network maintenance off (from the panel, its
 *       console or its time limit), if it is still the pause this page started. Alerts already in maintenance or paused
 *       are left as they are. The link is the alerts' own saved row ("by" ends with {@link QuietTimes#ACCESS_MARK}), so
 *       it outlives a panel restart.</li>
 *   <li><b>Logging (D1073):</b> each command goes in the panel's log with the proxy's answer; the proxy logs it as
 *       "&lt;name&gt; (Staff Panel)".</li>
 * </ul>
 */
public final class AccessDesk {
    public static final long SURE_MS = 3_000L;

    private final ProxyLink link;
    private final Supplier<QuietTimes> quiet;
    private final PanelStore store;
    private final LongSupplier clock;
    private final Map<String, Long> armed = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    /** How many CHANGE ENDs are turning maintenance off and on now: the off in between ends no alert pause. */
    private final java.util.concurrent.atomic.AtomicInteger changing = new java.util.concurrent.atomic.AtomicInteger();
    /** Who is turning maintenance off from this page right now: the alert pause ends in their name (its answer may come first). */
    private volatile Account offBy;

    /** @param quiet the alerts' restart windows, maintenance and pause; it may give null (alerts not set up) */
    public AccessDesk(ProxyLink link, Supplier<QuietTimes> quiet, PanelStore store, LongSupplier clock) {
        this.link = link;
        this.quiet = quiet;
        this.store = store;
        this.clock = clock;
        link.onChange(this::heard);
        link.onState(this::settle); // every state, a change or not: an alert pause outlives no network maintenance
    }

    public ProxyLink link() {
        return link;
    }

    /** Called after each change of the proxy's state (the open pages read ACCESS again). */
    public void onChange(Runnable r) {
        listeners.add(r);
    }

    /** True while an alert pause this page started is on. */
    public boolean alertsLinked() {
        QuietTimes q = quiet.get();
        return q != null && q.accessSince() != 0L; // kept in the alerts' saved row: it outlives a panel restart
    }

    private void settle() {
        Account by = offBy;
        settle(by == null ? "Network maintenance" : by.mcName, by == null ? "panel" : by.email);
    }

    /**
     * The alert pause this page started ends whenever the proxy's newest state says network maintenance is off, by
     * whatever means (the page, the console, the time limit, a change missed meanwhile), unless a CHANGE END is between
     * its off and its on (D1069).
     */
    private void settle(String who, String whoEmail) {
        if (changing.get() > 0 || !alertsLinked()) {
            return;
        }
        if (link.state().map(s -> !s.maintenance().on()).orElse(false)) {
            endAlertPause(who, whoEmail);
        }
    }

    private void heard() {
        for (Runnable r : listeners) {
            try {
                r.run();
            } catch (RuntimeException e) {
                // one listener's trouble is its own
            }
        }
    }

    // ------------------------------------------------------------------ what the page shows

    /** Everything the page shows, for anyone logged in (D1067: Moderators see it greyed). */
    public JsonObject json(Account me) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("reporting", link.reporting());
        o.addProperty("heardAt", link.heardAtMs());
        o.addProperty("now", clock.getAsLong());
        o.addProperty("keyError", me.rank.atLeast(Rank.ADMIN) ? link.lastError() : ""); // Redis' own words: for those who set it up
        link.state().ifPresent(s -> o.add("state", stateJson(s)));
        JsonObject can = new JsonObject();
        can.addProperty("maintenance", me.rank.atLeast(Rank.ADMIN));
        can.addProperty("allow", me.rank.atLeast(Rank.ADMIN));
        can.addProperty("whitelist", me.rank == Rank.OWNER);
        o.add("can", can);
        o.addProperty("alertsLinked", alertsLinked());
        QuietTimes q = quiet.get();
        o.addProperty("alerts", q == null ? "" : q.state().mode().name());
        o.addProperty("sureMs", SURE_MS);
        o.addProperty("maxMinutes", ProxyLink.MAX_MINUTES);
        return o;
    }

    static JsonObject stateJson(AccessState s) {
        JsonObject o = new JsonObject();
        o.addProperty("at", s.at());
        JsonObject m = new JsonObject();
        m.addProperty("on", s.maintenance().on());
        m.addProperty("since", s.maintenance().since());
        m.addProperty("until", s.maintenance().until());
        m.addProperty("by", s.maintenance().by());
        m.addProperty("warningEndsAt", s.maintenance().warningEndsAt());
        o.add("maintenance", m);
        JsonObject w = new JsonObject();
        w.addProperty("on", s.whitelist().on());
        w.addProperty("since", s.whitelist().since());
        w.addProperty("by", s.whitelist().by());
        o.add("whitelist", w);
        JsonArray a = new JsonArray();
        for (AccessState.Allowed p : s.allowed()) {
            JsonObject x = new JsonObject();
            x.addProperty("name", p.name());
            x.addProperty("uuid", p.uuid());
            a.add(x);
        }
        o.add("allowed", a);
        o.addProperty("online", s.online());
        o.addProperty("lockedOut", s.lockedOut());
        return o;
    }

    // ------------------------------------------------------------------ changes

    /**
     * Network maintenance on (two presses), off (one), or CHANGE END (two: off, then on with the new end, D1070).
     *
     * @param minutes 0: no end; @param pauseAlerts the tick (D1069), for on only; @param second the second press
     */
    public JsonObject maintenance(Account me, String what, long minutes, boolean pauseAlerts, boolean second) {
        if (!me.rank.atLeast(Rank.ADMIN)) {
            return refused("Only Admins and Owners switch network maintenance.");
        }
        if (!link.reporting()) {
            return refused("The proxy isn't reporting, so nothing was sent.");
        }
        boolean on = link.state().map(s -> s.maintenance().on()).orElse(false);
        switch (what) {
            case "off" -> {
                if (!on) {
                    return refused("Network maintenance is already off.");
                }
                ProxyLink.Outcome o;
                offBy = me;
                try {
                    o = link.send("maintenance_off", 0L, "", me.mcName);
                } finally {
                    offBy = null;
                }
                log(me, "turned network maintenance off", o);
                settle(me.mcName, me.email); // if its state was heard first, the pause has already ended: once only
                return answer(o);
            }
            case "on", "change" -> {
                if (minutes < 0L || minutes > ProxyLink.MAX_MINUTES) {
                    return refused("The end must be from 1 minute to 7 days, or no end.");
                }
                boolean change = what.equals("change");
                if (change != on) {
                    return refused(on ? "Network maintenance is already on: use CHANGE END." : "Network maintenance is off: turn it on instead.");
                }
                JsonObject wait = press(me, what + "|" + minutes + "|" + pauseAlerts, second, change ? "change the end" : "turn network maintenance on");
                if (wait != null) {
                    return wait;
                }
                if (change) {
                    return changeEnd(me, minutes);
                }
                ProxyLink.Outcome o = link.send("maintenance_on", minutes, "", me.mcName);
                log(me, "turned network maintenance on " + forHow(minutes), o);
                if (o.ok() && pauseAlerts) {
                    startAlertPause(me);
                    settle(me.mcName, me.email); // ended meanwhile by someone else: the pause ends at once
                }
                return answer(o);
            }
            default -> {
                return refused("Say on, off or change.");
            }
        }
    }

    /**
     * Off, then on with the new end. An off the proxy did not answer may still have been done, so the on goes anyway
     * (if it was not, the proxy refuses the on and nothing changed). An off it refused means maintenance had already
     * ended. An on it did not answer leaves the alert pause to the next state the proxy reports.
     */
    private JsonObject changeEnd(Account me, long minutes) {
        changing.incrementAndGet();
        boolean onUnanswered = false;
        try {
            ProxyLink.Outcome off = link.send("maintenance_off", 0L, "", me.mcName);
            log(me, "changed the end of network maintenance: off first", off);
            if (off.answered() && !off.ok()) {
                JsonObject r = answer(off);
                r.addProperty("message", "Network maintenance had already ended (" + off.message() + "). Nothing was turned on again.");
                return r;
            }
            ProxyLink.Outcome o = link.send("maintenance_on", minutes, "", me.mcName);
            log(me, "changed the end of network maintenance: on again " + forHow(minutes), o);
            if (!o.ok()) {
                onUnanswered = !o.answered();
                JsonObject r = answer(o);
                r.addProperty("message", o.answered()
                        ? "Network maintenance went off, but the proxy refused turning it on again: " + o.message() + " Turn it on again from the page."
                        : "Network maintenance went off, and the proxy didn't answer turning it on again. The page shows what it reports next: "
                        + "if that is off, turn it on again.");
                return r;
            }
            return answer(o);
        } finally {
            changing.decrementAndGet();
            if (!onUnanswered) {
                settle(me.mcName, me.email); // it stays off: the pause it started ends too (not on a stale state)
            }
        }
    }

    /** The whitelist on (two presses) or off (one); Owners only (D1067). */
    public JsonObject whitelist(Account me, boolean on, boolean second) {
        if (me.rank != Rank.OWNER) {
            return refused("Only Owners switch the network whitelist.");
        }
        if (!link.reporting()) {
            return refused("The proxy isn't reporting, so nothing was sent.");
        }
        boolean now = link.state().map(s -> s.whitelist().on()).orElse(false);
        if (now == on) {
            return refused(on ? "The whitelist is already on." : "The whitelist is already off.");
        }
        if (on) {
            JsonObject wait = press(me, "whitelist_on", second, "turn the whitelist on");
            if (wait != null) {
                return wait;
            }
        }
        ProxyLink.Outcome o = link.send(on ? "whitelist_on" : "whitelist_off", 0L, "", me.mcName);
        log(me, on ? "turned the network whitelist on" : "turned the network whitelist off", o);
        return answer(o);
    }

    /** A player onto the allow list (one press) or off it (two); Admins and Owners (D1067, D1068). */
    public JsonObject allow(Account me, boolean add, String name, boolean second) {
        if (!me.rank.atLeast(Rank.ADMIN)) {
            return refused("Only Admins and Owners change the allow list.");
        }
        String n = AccessState.clip(name, ProxyLink.MAX_NAME);
        if (add ? !n.matches("[A-Za-z0-9_]{1,16}") : !(n.matches("[A-Za-z0-9_]{1,16}") || dashedUuid(n) || listed(n))) {
            return refused("Not a Minecraft name: " + (n.isEmpty() ? "(empty)" : n) + ".");
        }
        if (!link.reporting()) {
            return refused("The proxy isn't reporting, so nothing was sent.");
        }
        if (!add) {
            JsonObject wait = press(me, "remove|" + n.toLowerCase(java.util.Locale.ROOT), second, "remove " + n);
            if (wait != null) {
                return wait;
            }
        }
        ProxyLink.Outcome o = link.send(add ? "allow_add" : "allow_remove", 0L, n, me.mcName);
        log(me, add ? "put " + n + " on the allow list" : "took " + n + " off the allow list", o);
        return answer(o);
    }

    private static boolean dashedUuid(String s) {
        if (s.length() != 36) {
            return false;
        }
        try {
            java.util.UUID.fromString(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** A name on the proxy's list as it stands (one the proxy took from its console, outside the panel's rule). */
    private boolean listed(String n) {
        return !n.isEmpty() && link.state().map(s -> s.allowed().stream().anyMatch(p -> p.name().equalsIgnoreCase(n))).orElse(false);
    }

    /**
     * The first press arms (answered "armed"); the second, by the same person for the same change within
     * {@link #SURE_MS}, goes ahead (null). A second press with nothing armed, or too late, is refused and arms nothing.
     */
    private JsonObject press(Account me, String key, boolean second, String doing) {
        long now = clock.getAsLong();
        String k = me.email + "|" + key;
        armed.entrySet().removeIf(e -> now - e.getValue() > SURE_MS);
        if (!second) {
            armed.put(k, now);
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            o.addProperty("armed", true);
            o.addProperty("message", "Press again within " + (SURE_MS / 1000L) + " s to " + doing + ".");
            return o;
        }
        Long at = armed.remove(k);
        if (at == null) {
            return refused("The first press was more than " + (SURE_MS / 1000L) + " s ago, or was for something else. Press again.");
        }
        return null;
    }

    // ------------------------------------------------------------------ the alert pause (D1069)

    private void startAlertPause(Account me) {
        QuietTimes q = quiet.get();
        if (q != null) {
            q.startForAccess(me.mcName, me.email); // only from ON, in one step: never turns a pause into maintenance
        }
    }

    private void endAlertPause(String who, String whoEmail) {
        QuietTimes q = quiet.get();
        if (q != null) {
            q.endForAccess(who, whoEmail); // only if it is still the one ACCESS started, in one step
        }
    }

    // ------------------------------------------------------------------ words

    static String forHow(long minutes) {
        if (minutes == 0L) {
            return "with no end";
        }
        long h = minutes / 60L, m = minutes % 60L;
        return "for " + (h == 0L ? m + " min" : m == 0L ? h + " h" : h + " h " + m + " min");
    }

    private void log(Account me, String what, ProxyLink.Outcome o) {
        String tail = o.answered() ? (o.ok() ? " (proxy: " + o.message() + ")" : " (proxy refused: " + o.message() + ")")
                : " (" + o.message() + ")";
        try {
            store.log(new PanelStore.LogLine(clock.getAsLong(), me.email, "ACCESS: " + what + tail));
        } catch (Exception e) {
            System.err.println("[panel] ACCESS: the panel's log did not take \"" + what + "\" (" + e.getMessage() + ")");
        }
    }

    private JsonObject answer(ProxyLink.Outcome o) {
        JsonObject r = new JsonObject();
        r.addProperty("ok", o.ok());
        r.addProperty("answered", o.answered());
        r.addProperty("message", o.message());
        r.addProperty("alertsLinked", alertsLinked());
        if (o.state() != null) {
            r.add("state", stateJson(o.state()));
        }
        return r;
    }

    private static JsonObject refused(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("message", message);
        return o;
    }
}
