package com.mrgregles.bsp_staff_panel.alerts;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.store.PanelStore;
import com.mrgregles.bsp_staff_panel.store.PanelStore.AlertModeRow;
import com.mrgregles.bsp_staff_panel.store.PanelStore.AlertWindowRow;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Times without alerts (SU-179, D880 to D891): restart windows per server, and whether alerts are on, in maintenance for
 * 6 hours, or paused until resumed. Kept in the panel's database and read back on a restart, so a pause survives one.
 * Windows are in UK time ({@link Letters#UK}), to the minute; a window whose end is before its start runs past midnight.
 */
public final class QuietTimes {
    public enum Mode { ON, MAINTENANCE, PAUSED }

    public static final long MAINTENANCE_MS = 6 * 3_600_000L;
    public static final int MAX_WINDOWS = 50;
    private static final String[] DAYS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    /** A change refused, in words for the page. */
    public static final class Refused extends Exception {
        public Refused(String message) {
            super(message);
        }
    }

    public record State(Mode mode, long since, long until, String by) {
    }

    private final LongSupplier clock;
    private final PanelStore store;
    private final ZoneId zone;
    private final Map<Long, AlertWindowRow> windows = new LinkedHashMap<>();
    private State state;
    private long seq;
    /** Servers in the MODS tab's maintenance (D1057), by lower-case name, with when it began; kept in memory only, so a panel restart turns their alerts back on. */
    private final Map<String, Long> mods = new LinkedHashMap<>();
    /** How far ahead a MODS pause reaches, as a window's end: until the MODS tab ends it. */
    public static final long MODS_OPEN = Long.MAX_VALUE / 4;

    public QuietTimes(LongSupplier clock, PanelStore store, ZoneId zone) {
        this.clock = clock;
        this.store = store;
        this.zone = zone;
        State s = new State(Mode.ON, 0, 0, "");
        try {
            for (AlertWindowRow r : store.alertWindows()) {
                windows.put(r.id(), r);
            }
            AlertModeRow m = store.alertMode().orElse(null);
            if (m != null) {
                s = new State(Mode.valueOf(m.mode()), m.sinceMs(), m.untilMs(), m.byName());
            }
        } catch (Exception e) {
            System.err.println("[panel] server alerts: restart windows and the alert mode could not be read (" + e.getMessage() + "); alerts are on.");
        }
        state = s;
    }

    // ------------------------------------------------------------------ what the watch asks

    /** Alerts are off now (maintenance not yet run out, or paused). */
    public synchronized boolean off(long now) {
        return state.mode == Mode.PAUSED || state.mode == Mode.MAINTENANCE && now < state.until;
    }

    /** When maintenance has run out (6 hours, D885): alerts on again, and the state that ended; else null. */
    public synchronized State expire(long now) {
        if (state.mode != Mode.MAINTENANCE || now < state.until) {
            return null;
        }
        State ended = state;
        state = new State(Mode.ON, now, 0, "");
        save();
        log(now, "panel", "maintenance mode ended by itself after 6 hours (turned on by " + ended.by + "); server alerts are on");
        endedUntaken = ended;
        return ended;
    }

    /** Maintenance that ran out and whose email is not sent yet: kept until the watch takes it, whoever noticed it ran out (audit). */
    private State endedUntaken;

    /** The maintenance that ran out since the last call, once (D885: the watch emails it); null when none. */
    public synchronized State takeEnded(long now) {
        expire(now);
        State e = endedUntaken;
        endedUntaken = null;
        return e;
    }

    /** Pauses this one server's alerts for the MODS tab's maintenance (D1057); the rest of the network still alerts. */
    public synchronized void pauseForMods(String server, long now) {
        mods.putIfAbsent(server.toLowerCase(Locale.ROOT), now);
    }

    /** Its alerts back on: if it is still down, the checks start now and the normal NOT BACK alert follows (D1060, D881). */
    public synchronized void resumeForMods(String server) {
        mods.remove(server.toLowerCase(Locale.ROOT));
    }

    /** When this server's MODS pause began, or 0 when it has none. */
    public synchronized long modsSince(String server) {
        return mods.getOrDefault(server.toLowerCase(Locale.ROOT), 0L);
    }

    /** The end of the restart window this server is in now, or 0 when it is in none (D881); a MODS pause counts as an open window. */
    public synchronized long windowEnd(String server, long now) {
        if (mods.containsKey(server.toLowerCase(Locale.ROOT))) {
            return MODS_OPEN;
        }
        long end = 0;
        for (AlertWindowRow w : windows.values()) {
            if (covers(w, server)) {
                end = Math.max(end, activeEnd(w, now));
            }
        }
        return end;
    }

    public synchronized State state() {
        return state;
    }

    private static boolean covers(AlertWindowRow w, String server) {
        if (w.servers().isBlank()) {
            return true;
        }
        for (String s : w.servers().split(",")) {
            if (s.trim().equalsIgnoreCase(server)) {
                return true;
            }
        }
        return false;
    }

    /** The end of this window's run that holds {@code now} (one that began today, or yesterday past midnight), or 0. */
    long activeEnd(AlertWindowRow w, long now) {
        ZonedDateTime t = Instant.ofEpochMilli(now).atZone(zone);
        LocalDate today = t.toLocalDate();
        for (LocalDate d : List.of(today, today.minusDays(1))) {
            if (!appliesOn(w, d)) {
                continue;
            }
            ZonedDateTime start = d.atTime(w.fromMin() / 60, w.fromMin() % 60).atZone(zone);
            ZonedDateTime end = (w.toMin() <= w.fromMin() ? d.plusDays(1) : d).atTime(w.toMin() / 60, w.toMin() % 60).atZone(zone);
            if (!t.isBefore(start) && t.isBefore(end)) {
                return end.toInstant().toEpochMilli();
            }
        }
        return 0;
    }

    private static boolean appliesOn(AlertWindowRow w, LocalDate d) {
        if (!w.onDate().isBlank()) {
            return w.onDate().equals(d.toString());
        }
        return (w.days() >> (d.getDayOfWeek().getValue() - 1) & 1) == 1;
    }

    // ------------------------------------------------------------------ changes (Admins and Owners, D880)

    /**
     * ON, MAINTENANCE or PAUSED. MAINTENANCE while on gives 6 more hours (D886); PAUSED needs {@code sure} (the confirm).
     * Returns the state before.
     */
    public synchronized State setMode(String who, String whoEmail, String modeText, boolean sure) throws Refused {
        long now = clock.getAsLong();
        expire(now);
        Mode m;
        try {
            m = Mode.valueOf(modeText == null ? "" : modeText.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Refused("Say ON, MAINTENANCE or PAUSED.");
        }
        State before = state;
        if (m == Mode.PAUSED && !sure) {
            throw new Refused("Pausing alerts needs the confirm.");
        }
        if (m == Mode.ON && before.mode == Mode.ON) {
            throw new Refused("Alerts are already on.");
        }
        if (m == Mode.PAUSED && before.mode == Mode.PAUSED) {
            throw new Refused("Alerts are already paused.");
        }
        if (m == Mode.MAINTENANCE) {
            state = new State(Mode.MAINTENANCE, before.mode == Mode.MAINTENANCE ? before.since : now, now + MAINTENANCE_MS,
                    before.mode == Mode.MAINTENANCE ? before.by : who);
            log(now, whoEmail, before.mode == Mode.MAINTENANCE ? "gave maintenance mode 6 more hours (alerts off until " + Letters.time(state.until) + ")"
                    : "turned maintenance mode on (server alerts off until " + Letters.time(state.until) + ")");
        } else if (m == Mode.PAUSED) {
            state = new State(Mode.PAUSED, now, 0, who);
            log(now, whoEmail, "paused server alerts");
        } else {
            state = new State(Mode.ON, now, 0, who);
            log(now, whoEmail, before.mode == Mode.PAUSED ? "resumed server alerts" : "turned maintenance mode off (server alerts on)");
        }
        save();
        return before;
    }

    /** Marks a MAINTENANCE that network maintenance started (ACCESS, D1069), in the saved "by": it outlives a panel restart. */
    public static final String ACCESS_MARK = " · ACCESS";

    /**
     * Alerts ON to MAINTENANCE for network maintenance, in one step (nobody can pause in between). Returns its
     * {@code since}, or 0 when alerts were not ON (left as they are, and not ACCESS's to end).
     */
    public synchronized long startForAccess(String who, String whoEmail) {
        expire(clock.getAsLong());
        if (state.mode != Mode.ON) {
            return 0L;
        }
        String by = (who.length() > 32 - ACCESS_MARK.length() ? who.substring(0, 32 - ACCESS_MARK.length()) : who) + ACCESS_MARK;
        try {
            setMode(by, whoEmail, "MAINTENANCE", false);
        } catch (Refused r) {
            return 0L;
        }
        return state.since;
    }

    /** The {@code since} of the MAINTENANCE network maintenance started (kept across restarts, and through 6 more hours by hand), or 0. */
    public synchronized long accessSince() {
        expire(clock.getAsLong());
        return state.mode == Mode.MAINTENANCE && state.by.endsWith(ACCESS_MARK) ? state.since : 0L;
    }

    /** Ends that MAINTENANCE, in one step, only if it is still the one network maintenance started; true when it did. */
    public synchronized boolean endForAccess(String who, String whoEmail) {
        if (accessSince() == 0L) {
            return false;
        }
        try {
            setMode(who, whoEmail, "ON", false);
            return true;
        } catch (Refused r) {
            return false;
        }
    }

    /** Adds a window ({@code id} absent or 0) or changes one, from the page's form (R2). Returns the window's id. */
    public synchronized long saveWindow(String who, String whoEmail, JsonObject b) throws Refused {
        long now = clock.getAsLong();
        long id = 0;
        if (b.has("id") && b.get("id").isJsonPrimitive()) {
            try {
                id = Long.parseLong(b.get("id").getAsString());
            } catch (NumberFormatException e) {
                throw new Refused("That window is not known.");
            }
        }
        if (id != 0 && !windows.containsKey(id)) {
            throw new Refused("That window was removed meanwhile.");
        }
        forgetPastDates(clock.getAsLong());
        if (id == 0 && windows.size() >= MAX_WINDOWS) {
            throw new Refused("At most " + MAX_WINDOWS + " restart windows: remove one first.");
        }
        List<String> servers = new ArrayList<>();
        boolean all = b.has("all") && b.get("all").isJsonPrimitive() && b.get("all").getAsBoolean();
        if (!all) {
            JsonElement sv = b.get("servers");
            if (sv != null && sv.isJsonArray()) {
                for (JsonElement e : sv.getAsJsonArray()) {
                    String n = e.isJsonPrimitive() ? e.getAsString().trim() : "";
                    if (!n.matches("[A-Za-z0-9_.\\-]{1,64}")) {
                        throw new Refused("A server's name is not one the panel knows.");
                    }
                    if (servers.stream().noneMatch(n::equalsIgnoreCase)) {
                        servers.add(n);
                    }
                }
            }
            if (servers.isEmpty()) {
                throw new Refused("Choose All servers or at least one server.");
            }
            if (String.join(",", servers).length() > 1000) {
                throw new Refused("Too many servers in one window: choose All servers.");
            }
        }
        String date = b.has("date") && b.get("date").isJsonPrimitive() ? b.get("date").getAsString().trim() : "";
        int days = 0;
        if (!date.isEmpty()) {
            try {
                LocalDate d = LocalDate.parse(date);
                if (d.isBefore(Instant.ofEpochMilli(now).atZone(zone).toLocalDate())) {
                    throw new Refused("That date has passed.");
                }
            } catch (DateTimeParseException e) {
                throw new Refused("The date is not a date.");
            }
        } else {
            JsonElement dv = b.get("days");
            if (dv != null && dv.isJsonArray()) {
                for (JsonElement e : dv.getAsJsonArray()) {
                    int i = e.isJsonPrimitive() ? Arrays.asList(DAYS).indexOf(e.getAsString()) : -1;
                    if (i < 0) {
                        throw new Refused("A day is not one of Mon to Sun.");
                    }
                    days |= 1 << i;
                }
            }
            if (days == 0) {
                throw new Refused("Choose Every day, some days, or One date.");
            }
        }
        int from = minutes(b, "from"), to = minutes(b, "to");
        if (from == to) {
            throw new Refused("From and to are the same time.");
        }
        String note = b.has("note") && b.get("note").isJsonPrimitive() ? b.get("note").getAsString().replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim() : "";
        if (note.length() > 80) {
            note = note.substring(0, 80);
        }
        if (id == 0) {
            id = now * 1000 + (seq++ % 1000);
        }
        AlertWindowRow row = new AlertWindowRow(id, String.join(",", servers), days, date, from, to, note, who, now);
        try {
            store.saveAlertWindow(row);
        } catch (Exception e) {
            throw new Refused("The panel's database did not take it: " + e.getMessage());
        }
        boolean changed = windows.containsKey(id);
        windows.put(id, row);
        log(now, whoEmail, (changed ? "changed" : "added") + " restart window " + describe(row));
        return id;
    }

    /** One-date windows whose date (and the night after it) has passed are removed, so they never fill the limit (audit). */
    private void forgetPastDates(long now) {
        LocalDate yesterday = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(1);
        for (AlertWindowRow w : List.copyOf(windows.values())) {
            LocalDate d;
            try {
                d = w.onDate().isBlank() ? null : LocalDate.parse(w.onDate());
            } catch (RuntimeException e) {
                d = null;
            }
            if (d != null && d.isBefore(yesterday)) {
                try {
                    store.removeAlertWindow(w.id());
                    windows.remove(w.id());
                    log(now, "panel", "removed restart window " + describe(w) + ": its date has passed");
                } catch (Exception e) {
                    System.err.println("[panel] server alerts: a past restart window could not be removed (" + e.getMessage() + ")");
                }
            }
        }
    }

    public synchronized void removeWindow(String whoEmail, String idText) throws Refused {
        long id;
        try {
            id = Long.parseLong(idText == null ? "" : idText.trim());
        } catch (NumberFormatException e) {
            throw new Refused("That window is not known.");
        }
        AlertWindowRow row = windows.get(id);
        if (row == null) {
            throw new Refused("That window was removed meanwhile.");
        }
        try {
            store.removeAlertWindow(id);
        } catch (Exception e) {
            throw new Refused("The panel's database did not take it: " + e.getMessage());
        }
        windows.remove(id);
        log(clock.getAsLong(), whoEmail, "removed restart window " + describe(row));
    }

    private static int minutes(JsonObject b, String key) throws Refused {
        String t = b.has(key) && b.get(key).isJsonPrimitive() ? b.get(key).getAsString().trim() : "";
        if (!t.matches("\\d{1,2}:\\d{2}")) {
            throw new Refused("From and to are times, like 06:00.");
        }
        int h = Integer.parseInt(t.substring(0, t.indexOf(':'))), m = Integer.parseInt(t.substring(t.indexOf(':') + 1));
        if (h > 23 || m > 59) {
            throw new Refused("From and to are times, like 06:00.");
        }
        return h * 60 + m;
    }

    /** "BSP-Spawn, BSP-Sanctuary, every day 06:00 to 06:10". */
    static String describe(AlertWindowRow w) {
        return (w.servers().isBlank() ? "all servers" : w.servers().replace(",", ", ")) + ", " + daysText(w) + " " + hhmm(w.fromMin()) + " to " + hhmm(w.toMin());
    }

    static String daysText(AlertWindowRow w) {
        if (!w.onDate().isBlank()) {
            return "on " + w.onDate();
        }
        if (w.days() == 127) {
            return "every day";
        }
        List<String> d = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            if ((w.days() >> i & 1) == 1) {
                d.add(DAYS[i]);
            }
        }
        return String.join(" ", d);
    }

    static String hhmm(int min) {
        return String.format(Locale.UK, "%02d:%02d", min / 60, min % 60);
    }

    private void save() {
        try {
            store.saveAlertMode(new AlertModeRow(state.mode.name(), state.since, state.until, state.by));
        } catch (Exception e) {
            System.err.println("[panel] server alerts: the alert mode could not be kept (" + e.getMessage() + "); it holds until the panel restarts.");
        }
    }

    private void log(long at, String who, String what) {
        try {
            store.log(new PanelStore.LogLine(at, who, what));
        } catch (Exception e) {
            System.err.println("[panel] server alerts: the panel's log did not take \"" + what + "\" (" + e.getMessage() + ")");
        }
    }

    // ------------------------------------------------------------------ for the pages

    /** The mode and the windows, for {@code /api/alerts} (R1). */
    public synchronized JsonObject json(long now) {
        expire(now);
        JsonObject o = new JsonObject();
        JsonObject m = new JsonObject();
        m.addProperty("mode", state.mode == Mode.MAINTENANCE && now >= state.until ? "ON" : state.mode.name());
        m.addProperty("since", state.since);
        m.addProperty("until", state.until);
        m.addProperty("by", state.by);
        o.add("mode", m);
        JsonArray ws = new JsonArray();
        windows.values().stream().sorted(Comparator.comparingInt(AlertWindowRow::fromMin)).forEach(w -> {
            JsonObject j = new JsonObject();
            j.addProperty("id", String.valueOf(w.id()));
            JsonArray sv = new JsonArray();
            if (!w.servers().isBlank()) {
                Arrays.stream(w.servers().split(",")).forEach(sv::add);
            }
            j.add("servers", sv);
            JsonArray dv = new JsonArray();
            for (int i = 0; i < 7; i++) {
                if ((w.days() >> i & 1) == 1) {
                    dv.add(DAYS[i]);
                }
            }
            j.add("days", dv);
            j.addProperty("date", w.onDate());
            j.addProperty("from", hhmm(w.fromMin()));
            j.addProperty("to", hhmm(w.toMin()));
            j.addProperty("note", w.note());
            j.addProperty("by", w.byName());
            j.addProperty("at", w.atMs());
            long end = activeEnd(w, now);
            if (end > 0) {
                j.addProperty("openUntil", end);
            }
            ws.add(j);
        });
        o.add("windows", ws);
        return o;
    }

    /** What the pages show of this, in short (the pages read again when it changes). */
    public synchronized String signature(long now) {
        StringBuilder b = new StringBuilder(state.mode.name()).append(state.until).append(off(now)).append(mods.keySet());
        windows.values().forEach(w -> b.append('|').append(w.id()).append(w.atMs()).append(activeEnd(w, now) > 0));
        return b.toString();
    }

    /** Today's weekday in UK time, for the page. */
    public String today(long now) {
        DayOfWeek d = Instant.ofEpochMilli(now).atZone(zone).getDayOfWeek();
        return DAYS[d.getValue() - 1];
    }
}
