package com.mrgregles.bsp_staff_panel.mods;

import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The MODS tab's steps in the Action Log (SU-250a; D1055): each written into the game servers' shared
 * {@code <prefix>log} as {@code "<Owner> (panel)"}, kind {@code mods}, against the server the step changed; sent to every
 * server as the same {@code log} notice the servers send each other, so it shows at once; and in the panel's own log. A
 * write that fails is said in the result and never stops a batch half-way (that would leave a server worse off).
 */
public final class ModsLog {
    /** The separator in a {@code log} notice (BSP-Server Utilities' {@code LogEntry.encode}). */
    static final String SEP = "\u001f";
    /** BSP-Server Utilities' console colour, as its entries for the panel carry. */
    static final int CONSOLE_COLOUR = 0x9AA3B5;

    /** Sends a notice to every game server. */
    public interface Notices {
        void send(String kind, String payload) throws Exception;
    }

    private final PanelStore store;
    private final Supplier<Notices> notices;
    private final LongSupplier clock;

    public ModsLog(PanelStore store, Supplier<Notices> notices, LongSupplier clock) {
        this.store = store;
        this.notices = notices;
        this.clock = clock;
    }

    /** The actor as the Action Log shows it, within its 32 characters. */
    static String actor(String mcName) {
        String a = mcName + " (panel)";
        return a.length() > 32 ? a.substring(0, 32) : a;
    }

    private static String clean(String s) {
        return s.replaceAll("\\p{Cntrl}", " ");
    }

    /** Writes one step; null when every part was written, else what failed. */
    public String entry(String server, String byName, String byEmail, String text) {
        long now = clock.getAsLong();
        String uid = UUID.randomUUID().toString(), actor = actor(clean(byName)), t = clean(text), sv = clean(server);
        StringBuilder failed = new StringBuilder();
        try {
            store.insertActionLog(uid, now, sv, actor, t);
        } catch (Exception e) {
            failed.append("the Action Log table: ").append(e.getMessage()).append("; ");
        }
        try {
            Notices n = notices.get();
            if (n != null) {
                n.send("log", String.join(SEP, uid, Long.toString(now), sv, "", actor, "console", actor, Integer.toString(CONSOLE_COLOUR), "mods", t));
            }
        } catch (Exception e) {
            failed.append("the servers' notice: ").append(e.getMessage()).append("; ");
        }
        try {
            store.log(new PanelStore.LogLine(now, byEmail, "MODS: " + sv + ": " + t));
        } catch (Exception e) {
            failed.append("the panel's log: ").append(e.getMessage()).append("; ");
        }
        return failed.isEmpty() ? null : failed.substring(0, failed.length() - 2);
    }
}
