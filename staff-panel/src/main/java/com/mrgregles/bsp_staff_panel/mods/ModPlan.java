package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/**
 * One plan for the whole batch (SU-249; the brief, D1045, D1050, D1051, D1053; set CG R1): per server, which old jars
 * move out of {@code /mods} to {@code /mods-old/<date>/} and which staged jars go in, the mods it lacks (skipped unless
 * added), and the exact steps. Its {@link #id} is a fingerprint of every step and choice: APPLY (SU-250) plans again and
 * goes ahead only when the fingerprint is the one the Owner approved, so nothing runs that was not on the screen.
 */
public record ModPlan(String id, long at, String oldDir, String newDir, List<Server> servers, List<ClientSide> clientSide, boolean ok, String message,
                      String clientUnknown) {

    /** What a server's part is. */
    public enum Status {
        /** Jars change here. */
        CHANGES,
        /** Nothing in the batch touches it (or what it needs was not added). */
        NOTHING,
        /** Left out, with the reason (no mod list, a key problem, not listed): the batch may go ahead without it. */
        LEFT_OUT,
        /** The plan would break this server (two jars with one mod id, a name taken, a jar that cannot be read): nothing may be applied until it is fixed. */
        REFUSED
    }

    /** A jar in {@code /mods} the plan names: its file, size and mod ids, and whether it was read now because the server's list did not know it (D1045). */
    public record Old(String file, long size, List<String> ids, boolean readNow, String version) {
        /** Without a version (a jar read now, whose version the page does not show). */
        public Old(String file, long size, List<String> ids, boolean readNow) {
            this(file, size, ids, readNow, "");
        }
    }

    /** A staged jar going onto a server: what it replaces, or {@code added} where the mod was not installed. */
    public record Change(String staged, String file, List<String> ids, List<Old> replaces, boolean added) {
    }

    /** A staged jar whose mods this server lacks: + ADD puts it on (skipped by default). */
    public record Offer(String staged, String file, List<String> ids) {
    }

    /** One step: {@code folder} (to), {@code upload} (staged jar to {@code to}), {@code move} ({@code from} to {@code to}). */
    public record Step(String kind, String from, String to, String staged) {
    }

    public record Server(String bsp, String identifier, String name, String node, String state, long modListAt, Status status, String message,
                         List<Change> changes, List<Offer> offers, List<String> notes, List<Step> steps) {
    }

    /** A staged mod that players have in their games too (TRUST MY SETUP): the setup's version and whether its file is this one. */
    public record ClientSide(String staged, String file, String id, String trustedVersion, String trustedSha1, boolean sameFile) {
    }

    /** The fingerprint of the steps and choices, so APPLY can tell the plan is still the one approved. */
    static String fingerprint(String oldDir, String newDir, List<Server> servers) {
        StringBuilder b = new StringBuilder(oldDir).append('\n').append(newDir).append('\n');
        for (Server s : servers) {
            b.append(s.bsp()).append('|').append(s.identifier()).append('|').append(s.status()).append('\n');
            for (Step st : s.steps()) {
                b.append(st.kind()).append('|').append(st.from()).append('|').append(st.to()).append('|').append(st.staged()).append('\n');
            }
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b.toString().getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonArray strings(List<String> xs) {
        JsonArray a = new JsonArray();
        xs.forEach(a::add);
        return a;
    }

    public JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", ok);
        o.addProperty("id", id);
        o.addProperty("at", at);
        o.addProperty("oldDir", oldDir);
        o.addProperty("newDir", newDir);
        o.addProperty("message", message);
        JsonArray ss = new JsonArray();
        for (Server s : servers) {
            JsonObject x = new JsonObject();
            x.addProperty("bsp", s.bsp());
            x.addProperty("identifier", s.identifier());
            x.addProperty("name", s.name());
            x.addProperty("node", s.node());
            x.addProperty("state", s.state());
            x.addProperty("modListAt", s.modListAt());
            x.addProperty("status", s.status().name());
            x.addProperty("message", s.message());
            JsonArray cs = new JsonArray();
            for (Change c : s.changes()) {
                JsonObject y = new JsonObject();
                y.addProperty("staged", c.staged());
                y.addProperty("file", c.file());
                y.add("ids", strings(c.ids()));
                y.addProperty("added", c.added());
                JsonArray rs = new JsonArray();
                for (Old r : c.replaces()) {
                    JsonObject z = new JsonObject();
                    z.addProperty("file", r.file());
                    z.addProperty("size", r.size());
                    z.add("ids", strings(r.ids()));
                    z.addProperty("readNow", r.readNow());
                    z.addProperty("version", r.version());
                    rs.add(z);
                }
                y.add("replaces", rs);
                cs.add(y);
            }
            x.add("changes", cs);
            JsonArray os = new JsonArray();
            for (Offer f : s.offers()) {
                JsonObject y = new JsonObject();
                y.addProperty("staged", f.staged());
                y.addProperty("file", f.file());
                y.add("ids", strings(f.ids()));
                os.add(y);
            }
            x.add("offers", os);
            x.add("notes", strings(s.notes()));
            JsonArray st = new JsonArray();
            for (Step p : s.steps()) {
                JsonObject y = new JsonObject();
                y.addProperty("kind", p.kind());
                if (p.from() != null) {
                    y.addProperty("from", p.from());
                }
                y.addProperty("to", p.to());
                if (p.staged() != null) {
                    y.addProperty("staged", p.staged());
                }
                st.add(y);
            }
            x.add("steps", st);
            ss.add(x);
        }
        o.add("servers", ss);
        JsonArray cl = new JsonArray();
        for (ClientSide c : clientSide) {
            JsonObject y = new JsonObject();
            y.addProperty("staged", c.staged());
            y.addProperty("file", c.file());
            y.addProperty("id", c.id());
            y.addProperty("trustedVersion", c.trustedVersion());
            y.addProperty("trustedSha1", c.trustedSha1());
            y.addProperty("sameFile", c.sameFile());
            cl.add(y);
        }
        o.add("clientSide", cl);
        o.addProperty("clientUnknown", clientUnknown == null ? "" : clientUnknown); // why "?" and not "server" (audit)
        return o;
    }
}
