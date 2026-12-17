package com.mrgregles.bsp_staff_panel.access;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * A stand-in for BSP-Velocity Additions' access feature, for {@code --demo} and tests (SU-254): it takes the commands
 * the panel publishes and answers on the state channel as the proxy's docs/API.md says, with the 60 s warning and the
 * time limit. Nothing reaches a real proxy.
 */
public final class FakeProxy implements ProxyLink.Publisher, ProxyLink.KeyReader {
    private final LongSupplier clock;
    private final ScheduledExecutorService timer;
    private volatile Consumer<String> channel = s -> { };
    private boolean maintenance, whitelist;
    private long mSince, mUntil, warningEnds, wSince;
    private String mBy = "", wBy = "";
    private final List<String[]> allowed = new ArrayList<>();
    private volatile boolean silent;
    private final java.util.Set<String> unheard = java.util.concurrent.ConcurrentHashMap.newKeySet(), lost = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** What the key holds: the last state published, its answer too (as the proxy writes it). */
    private String key;

    /** @param timer null: no timer (tests move the clock and call {@link #tick}) */
    public FakeProxy(LongSupplier clock, boolean timer) {
        this.clock = clock;
        allowed.add(new String[]{"bspadmin", "ca49a807-ba03-4ea8-b454-b380460cc095"});
        allowed.add(new String[]{"Kestrel_", UUID.nameUUIDFromBytes("Kestrel_".getBytes()).toString()});
        allowed.add(new String[]{"Mossfoot", UUID.nameUUIDFromBytes("Mossfoot".getBytes()).toString()});
        allowed.add(new String[]{"newbuilder22", ""});
        if (timer) {
            this.timer = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "panel-demo-proxy");
                t.setDaemon(true);
                return t;
            });
            this.timer.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
        } else {
            this.timer = null;
        }
    }

    /** Where the state is published (the panel's {@link ProxyLink#onStateMessage}). */
    public FakeProxy publishTo(Consumer<String> c) {
        channel = c;
        return this;
    }

    /** No answers and no state: as a proxy that stopped (its key then expires). */
    public void silent(boolean s) {
        silent = s;
    }

    /** A name put straight on the list (tests: the removal safeguard for any name already listed; the real proxy's console uses the panel's rule). */
    public synchronized void consoleAdd(String name) {
        allowed.add(new String[]{name, ""});
    }

    /** The next command of this kind is done, but neither its publish nor its key write reaches anyone (tests). */
    public void lost(String kind) {
        lost.add(kind);
    }

    /** The next command of this kind is done and written to the key, but its publish never reaches the panel. */
    public void unheard(String kind) {
        unheard.add(kind);
    }

    private long lastPublish;

    /** The warning's end, the time limit, and the once-a-minute state. */
    public void tick() {
        long now = clock.getAsLong();
        String out = null;
        synchronized (this) {
            boolean changed = false;
            if (warningEnds != 0L && now >= warningEnds) {
                warningEnds = 0L;
                changed = true;
            }
            if (maintenance && mUntil != 0L && now >= mUntil) {
                maintenance = false;
                mSince = mUntil = warningEnds = 0L;
                mBy = "";
                changed = true;
            }
            if (changed || now - lastPublish >= 60_000L) {
                out = state(null);
            }
        }
        if (out != null) {
            send(out);
        }
    }

    @Override
    public long publish(String ch, String message) {
        if (!ProxyLink.COMMANDS.equals(ch)) {
            return 0L;
        }
        if (silent) {
            return 1L; // taken, never answered: a proxy that hangs
        }
        JsonObject c = JsonParser.parseString(message).getAsJsonObject();
        String kind = c.get("kind").getAsString(), id = c.has("id") ? c.get("id").getAsString() : "";
        if (!ProxyLink.KINDS.contains(kind)) {
            return 1L; // the proxy ignores a kind it does not know, with no answer
        }
        String by = (c.has("by") ? c.get("by").getAsString() : "") + " (Staff Panel)";
        String name = c.has("name") ? c.get("name").getAsString() : "";
        long minutes = c.has("minutes") ? c.get("minutes").getAsLong() : 0L;
        String out;
        String keyBefore;
        synchronized (this) {
            keyBefore = key;
            long now = clock.getAsLong();
            boolean ok = true;
            String msg;
            switch (kind) {
                case "maintenance_on" -> {
                    if (maintenance) {
                        ok = false;
                        msg = "Maintenance is already on.";
                    } else {
                        maintenance = true;
                        mSince = now;
                        mUntil = minutes == 0L ? 0L : now + minutes * 60_000L;
                        mBy = by;
                        warningEnds = now + 60_000L;
                        msg = "Maintenance is on" + (minutes == 0L ? "" : " for " + AccessDesk.forHow(minutes).substring(4))
                                + ". Players without bypass are disconnected in 60 seconds.";
                    }
                }
                case "maintenance_off" -> {
                    if (!maintenance) {
                        ok = false;
                        msg = "Maintenance is already off.";
                    } else {
                        maintenance = false;
                        mSince = mUntil = warningEnds = 0L;
                        mBy = "";
                        msg = "Maintenance is off.";
                    }
                }
                case "whitelist_on", "whitelist_off" -> {
                    boolean on = kind.equals("whitelist_on");
                    if (whitelist == on) {
                        ok = false;
                        msg = "The whitelist is already " + (on ? "on." : "off.");
                    } else {
                        whitelist = on;
                        wSince = on ? now : 0L;
                        wBy = on ? by : "";
                        msg = "The whitelist is " + (on ? "on." : "off.");
                    }
                }
                case "allow_add" -> {
                    if (!name.matches("[A-Za-z0-9_]{1,16}")) {
                        ok = false;
                        msg = name + " is not a Minecraft name.";
                    } else if (allowed.stream().anyMatch(a -> a[0].equalsIgnoreCase(name))) {
                        ok = false;
                        msg = name + " is already on the allow list.";
                    } else {
                        allowed.add(new String[]{name, ""});
                        msg = name + " is on the allow list.";
                    }
                }
                case "allow_remove" -> {
                    boolean gone = allowed.removeIf(a -> a[0].equalsIgnoreCase(name) || a[1].equalsIgnoreCase(name));
                    ok = gone;
                    msg = gone ? name + " is off the allow list." : name + " is not on the allow list.";
                }
                default -> msg = null; // state: published again, with no answer
            }
            if (msg != null) {
                JsonObject r = new JsonObject();
                r.addProperty("id", id);
                r.addProperty("ok", ok);
                r.addProperty("message", "[Access] " + msg);
                out = state(r);
            } else {
                out = state(null);
            }
        }
        String text = out;
        if (unheard.remove(kind)) {
            return 1L; // done, and in the key, but lost on the way
        }
        if (lost.remove(kind)) {
            synchronized (this) {
                key = keyBefore; // done, and nowhere to be read
            }
            return 1L;
        }
        Thread t = new Thread(() -> send(text), "panel-demo-proxy-answer");
        t.setDaemon(true);
        t.start();
        return 1L;
    }

    @Override
    public synchronized String get(String k) {
        return silent || !ProxyLink.STATE_KEY.equals(k) ? null : key != null ? key : state(null);
    }

    private void send(String text) {
        if (!silent) {
            channel.accept(text);
        }
    }

    private synchronized String state(JsonObject result) {
        long now = clock.getAsLong();
        lastPublish = now;
        JsonObject o = new JsonObject();
        o.addProperty("v", 1);
        o.addProperty("at", now);
        JsonObject m = new JsonObject();
        m.addProperty("on", maintenance);
        m.addProperty("since", mSince);
        m.addProperty("until", mUntil);
        m.addProperty("by", mBy);
        m.addProperty("warningEndsAt", warningEnds);
        o.add("maintenance", m);
        JsonObject w = new JsonObject();
        w.addProperty("on", whitelist);
        w.addProperty("since", wSince);
        w.addProperty("by", wBy);
        o.add("whitelist", w);
        JsonArray a = new JsonArray();
        for (String[] p : allowed) {
            JsonObject x = new JsonObject();
            x.addProperty("name", p[0]);
            x.addProperty("uuid", p[1]);
            a.add(x);
        }
        o.add("allowed", a);
        o.addProperty("online", maintenance && warningEnds == 0L ? 2 : 12);
        o.addProperty("lockedOut", 0);
        if (result != null) {
            o.add("result", result);
        }
        key = o.toString();
        return key;
    }
}
