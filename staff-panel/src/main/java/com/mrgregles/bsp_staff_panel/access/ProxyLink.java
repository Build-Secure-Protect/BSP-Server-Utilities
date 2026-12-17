package com.mrgregles.bsp_staff_panel.access;

import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.crypto.PanelSigner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/**
 * The panel's link to BSP-Velocity Additions' network maintenance and whitelist (VA-SU1, SU-253).
 * <ul>
 *   <li>The state comes from the state channel ({@link #onStateMessage}) and the state key ({@link #refresh}); the
 *       proxy writes it after every change and once a minute, and the key expires 180 s after its last write.</li>
 *   <li>The proxy counts as reporting while the newest state was heard less than {@link #STALE_MS} ago (D1074).</li>
 *   <li>Each command gets its own id, and {@link #send} waits for the state that carries the answer with that id.</li>
 *   <li>Each command is signed with the panel's signing key (D1071) in two fields the proxy ignores today,
 *       {@code at} and {@code sig}: see {@link #signedText}.</li>
 * </ul>
 */
public final class ProxyLink {
    public static final String COMMANDS = "bsp_velocity_additions:access", STATE = "bsp_velocity_additions:access_state",
            STATE_KEY = "bsp_velocity_additions:access_state";
    public static final long STALE_MS = 180_000L, ANSWER_MS = 5_000L;
    /** The proxy's own limits: {@code by} at most 32 characters, a name at most 36, minutes at most 7 days. */
    public static final int MAX_BY = 32, MAX_NAME = 36;
    public static final long MAX_MINUTES = 7L * 24L * 60L;
    public static final Set<String> KINDS = Set.of("maintenance_on", "maintenance_off", "whitelist_on", "whitelist_off",
            "allow_add", "allow_remove", "state");

    /** PUBLISH one message; returns how many subscribers took it (-1: not known). */
    public interface Publisher {
        long publish(String channel, String message) throws IOException;
    }

    /** A channel state older than the one held by less than this is a late publish (the proxy may send two at once): dropped. */
    public static final long LATE_MS = 60_000L;

    /** GET one key; null when it does not exist. */
    public interface KeyReader {
        String get(String key) throws IOException;
    }

    /** @param answered false when no answer came (or nothing was sent); @param state the state after it, or the last known */
    public record Outcome(boolean answered, boolean ok, String message, AccessState state) {
    }

    private record Heard(AccessState state, long atMs) {
    }

    private final Publisher publisher;
    private final KeyReader keys;
    private final PanelSigner signer;
    private final LongSupplier clock;
    private final long answerMs;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, CompletableFuture<AccessState>> waiting = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>(), every = new CopyOnWriteArrayList<>();
    private volatile Heard heard;
    private volatile String lastError = "";

    /** @param signer null: commands go unsigned (only in tests and the demo) */
    public ProxyLink(Publisher publisher, KeyReader keys, PanelSigner signer, LongSupplier clock, long answerMs) {
        this.publisher = publisher;
        this.keys = keys;
        this.signer = signer;
        this.clock = clock;
        this.answerMs = answerMs;
    }

    /** Called after each change of the state the panel holds (on the thread that heard it). */
    public void onChange(Runnable r) {
        listeners.add(r);
    }

    /** Called after every state the panel takes, a change or not (once a minute at least while the proxy reports). */
    public void onState(Runnable r) {
        every.add(r);
    }

    /** The newest state heard, without any answer; empty before the first. */
    public Optional<AccessState> state() {
        Heard h = heard;
        return h == null ? Optional.empty() : Optional.of(h.state());
    }

    /** When the newest state was heard (the panel's clock), 0 before the first. */
    public long heardAtMs() {
        Heard h = heard;
        return h == null ? 0L : h.atMs();
    }

    /** True while the newest state is less than {@link #STALE_MS} old. */
    public boolean reporting() {
        Heard h = heard;
        return h != null && clock.getAsLong() - h.atMs() < STALE_MS;
    }

    /** Why the state key could not be read last time (empty when it could). */
    public String lastError() {
        return lastError;
    }

    /** One message from the state channel. @return true when it was a state */
    public boolean onStateMessage(String text) {
        Optional<AccessState> parsed = AccessState.parse(text);
        if (parsed.isEmpty()) {
            return false;
        }
        AccessState s = parsed.get();
        keep(s, clock.getAsLong(), true);
        answered(s);
        return true;
    }

    /** A state that answers a command someone here is waiting for completes it (from the channel, or the key). */
    private void answered(AccessState s) {
        AccessState.Result r = s.result();
        if (r != null && !r.id().isEmpty()) {
            CompletableFuture<AccessState> f = waiting.remove(r.id());
            if (f != null) {
                f.complete(s);
            }
        }
    }

    /**
     * Reads the state key (at start, after the state channel reconnects, and once a minute). A key that exists is at most
     * 180 s old, so it counts as heard at its own time, held within the last 180 s (the proxy's clock may differ).
     */
    public void refresh() {
        String text;
        try {
            text = keys.get(STATE_KEY);
            lastError = "";
        } catch (IOException | RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
            return;
        }
        if (text == null) {
            return; // no key: the proxy has not written for 180 s; the state the panel holds goes stale by itself
        }
        AccessState.parse(text).ifPresent(s -> {
            long now = clock.getAsLong();
            keep(s, Math.max(now - STALE_MS + 1L, Math.min(now, s.at())), false);
            answered(s); // the key holds the last publish, its answer too: one missed while the channel reconnected
        });
    }

    /**
     * Keeps {@code s}. The channel's states are taken in the order they come (the proxy publishes one at a time, and a
     * proxy clock set back must not silence it); a key read is taken only if it is not older than what the panel holds.
     */
    private void keep(AccessState s, long heardAt, boolean fromChannel) {
        boolean changed;
        synchronized (this) {
            Heard h = heard;
            // a key read never replaces a newer state; on the channel, a state a little older than the one held is a
            // publish that crossed a newer one (the proxy may publish from two threads at once) and is dropped, while one
            // much older means the proxy's clock was set back, and is taken so it is never silenced
            if (h != null && s.at() < h.state().at() && (!fromChannel || h.state().at() - s.at() < LATE_MS)) {
                return;
            }
            AccessState plain = s.withoutResult();
            changed = h == null || !h.state().sameAs(plain); // not for a new "at" alone: the proxy writes once a minute
            heard = new Heard(plain, h == null ? heardAt : Math.max(h.atMs(), heardAt));
        }
        for (Runnable r : every) {
            try {
                r.run();
            } catch (RuntimeException e) {
                // one listener's trouble is its own
            }
        }
        if (changed) {
            for (Runnable r : listeners) {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    // one listener's trouble is its own
                }
            }
        }
    }

    /**
     * Sends one command and waits up to the answer time for the proxy's answer. Refused before sending while the proxy
     * is not reporting (other than {@code state}), and for anything the proxy would ignore.
     *
     * @param minutes for maintenance_on (0: no end); @param name for allow_add and allow_remove; @param by the staff name
     */
    public Outcome send(String kind, long minutes, String name, String by) {
        AccessState last = state().orElse(null);
        if (!KINDS.contains(kind)) {
            return new Outcome(false, false, "Not a command the proxy knows: " + kind + ". Nothing was sent.", last);
        }
        if (minutes < 0L || minutes > MAX_MINUTES) {
            return new Outcome(false, false, "The end must be from 1 minute to 7 days, or no end. Nothing was sent.", last);
        }
        String n = AccessState.clip(name, MAX_NAME);
        if ((kind.equals("allow_add") || kind.equals("allow_remove")) && n.isEmpty()) {
            return new Outcome(false, false, "No player name. Nothing was sent.", last);
        }
        if (!kind.equals("state") && !reporting()) {
            return new Outcome(false, false, "The proxy isn't reporting, so nothing was sent.", last);
        }
        String id = "p-" + HexFormat.of().formatHex(randomBytes());
        String message = command(id, kind, kind.equals("maintenance_on") ? minutes : 0L,
                kind.startsWith("allow_") ? n : "", AccessState.clip(by, MAX_BY), clock.getAsLong());
        if (kind.equals("state")) {
            try {
                publisher.publish(COMMANDS, message); // the proxy publishes its state again, with no answer
                return new Outcome(false, true, "Asked the proxy for its state.", last);
            } catch (IOException | RuntimeException e) {
                return new Outcome(false, false, "Redis did not take the command (" + e.getMessage() + ").", last);
            }
        }
        CompletableFuture<AccessState> answer = new CompletableFuture<>();
        waiting.put(id, answer); // before the publish: the answer may come back before publish returns
        try {
            if (publisher.publish(COMMANDS, message) == 0L) {
                waiting.remove(id);
                return new Outcome(false, false, "The proxy isn't listening on Redis (nobody took the command), so nothing was done.", last);
            }
        } catch (IOException | RuntimeException e) {
            waiting.remove(id);
            return new Outcome(false, false, "Redis did not take the command (" + e.getMessage() + "), so nothing was sent.", last);
        }
        try {
            AccessState s;
            try {
                s = answer.get(answerMs * 4 / 5, TimeUnit.MILLISECONDS);
            } catch (TimeoutException late) {
                refresh(); // the proxy writes its answer to the key too: one lost on the channel is found there
                s = answer.get(answerMs - answerMs * 4 / 5, TimeUnit.MILLISECONDS);
            }
            return new Outcome(true, s.result().ok(), s.result().message(), s.withoutResult());
        } catch (TimeoutException e) {
            return new Outcome(false, false, "The proxy didn't answer within " + (answerMs / 1000L)
                    + " s. It may still have done it: the page shows what it reports next.", state().orElse(last));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(false, false, "Stopped while waiting for the proxy.", state().orElse(last));
        } catch (ExecutionException e) {
            return new Outcome(false, false, "No answer from the proxy (" + e.getCause() + ").", state().orElse(last));
        } finally {
            waiting.remove(id);
        }
    }

    private byte[] randomBytes() {
        byte[] b = new byte[8];
        random.nextBytes(b);
        return b;
    }

    /** The command as JSON: v, id, kind, minutes (maintenance_on), name (allow_*), by, at, and sig when signed. */
    String command(String id, String kind, long minutes, String name, String by, long at) {
        JsonObject o = new JsonObject();
        o.addProperty("v", 1);
        o.addProperty("id", id);
        o.addProperty("kind", kind);
        if (kind.equals("maintenance_on")) {
            o.addProperty("minutes", minutes);
        }
        if (!name.isEmpty()) {
            o.addProperty("name", name);
        }
        o.addProperty("by", by);
        o.addProperty("at", at);
        if (signer != null) {
            o.addProperty("sig", signer.signBytes(signedText(id, kind, minutes, name, by, at).getBytes(StandardCharsets.UTF_8)));
        }
        return o.toString();
    }

    /**
     * The text the signature covers, one field a line (no field can hold a line break: control characters are
     * removed, as the proxy removes them): the command channel's name, {@code v1}, id, kind, minutes (0 unless
     * maintenance_on), name (empty unless allow_*), by, at. The proxy checks it with {@code panelKey}: the
     * Ed25519 public key in Base64, as the game servers have it.
     */
    public static String signedText(String id, String kind, long minutes, String name, String by, long at) {
        return COMMANDS + "\nv1\n" + id + "\n" + kind + "\n" + minutes + "\n" + name + "\n" + by + "\n" + at;
    }
}
