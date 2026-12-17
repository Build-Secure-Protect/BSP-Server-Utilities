package com.mrgregles.bsp_staff_panel.access;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What BSP-Velocity Additions says about network maintenance and the whitelist (VA-SU1; its docs/API.md, "Redis:
 * maintenance and the whitelist"), as the panel reads it from the state key or the state channel. Version 1 only.
 * Text from Redis is bounded and has no control characters, since it goes to the page and the panel's log.
 *
 * @param at     when the proxy wrote it (its clock, epoch ms)
 * @param result the answer to one command, only in the publish that answers it (null otherwise)
 */
public record AccessState(long at, Maintenance maintenance, Whitelist whitelist, List<Allowed> allowed, int online,
                          int lockedOut, Result result) {
    /** More names than this on the allow list are not read: the rest is left out (the proxy keeps them all). */
    public static final int MAX_ALLOWED = 10_000;

    /** @param until 0: no end. @param warningEndsAt 0: no warning running. */
    public record Maintenance(boolean on, long since, long until, String by, long warningEndsAt) {
    }

    public record Whitelist(boolean on, long since, String by) {
    }

    /** @param uuid empty until the player's first join */
    public record Allowed(String name, String uuid) {
    }

    /** @param ok false when nothing changed (already on, a bad name) */
    public record Result(String id, boolean ok, String message) {
    }

    /** The same state without its answer (kept as the panel's current state). */
    public AccessState withoutResult() {
        return result == null ? this : new AccessState(at, maintenance, whitelist, allowed, online, lockedOut, null);
    }

    /**
     * The same switches and list, whenever each was written ({@code at}, the counts and any answer left out): a player
     * joining is not a change every open page must read again (the ACCESS page reads the counts itself once a minute).
     */
    public boolean sameAs(AccessState o) {
        return o != null && maintenance.equals(o.maintenance) && whitelist.equals(o.whitelist) && allowed.equals(o.allowed);
    }

    /** Empty for anything that is not a version-1 state object. */
    public static Optional<AccessState> parse(String text) {
        if (text == null || text.length() > 4 * 1024 * 1024) {
            return Optional.empty();
        }
        try {
            JsonElement root = JsonParser.parseString(text);
            if (!root.isJsonObject()) {
                return Optional.empty();
            }
            JsonObject o = root.getAsJsonObject();
            if (number(o, "v") != 1L) {
                return Optional.empty();
            }
            JsonObject m = object(o, "maintenance"), w = object(o, "whitelist");
            Maintenance maintenance = new Maintenance(bool(m, "on"), number(m, "since"), number(m, "until"), text(m, "by", 64),
                    number(m, "warningEndsAt"));
            Whitelist whitelist = new Whitelist(bool(w, "on"), number(w, "since"), text(w, "by", 64));
            List<Allowed> allowed = new ArrayList<>();
            JsonElement a = o.get("allowed");
            if (a != null && a.isJsonArray()) {
                JsonArray arr = a.getAsJsonArray();
                for (int i = 0; i < arr.size() && allowed.size() < MAX_ALLOWED; i++) {
                    if (arr.get(i).isJsonObject()) {
                        JsonObject p = arr.get(i).getAsJsonObject();
                        String name = text(p, "name", 36);
                        if (!name.isEmpty()) {
                            allowed.add(new Allowed(name, text(p, "uuid", 36)));
                        }
                    }
                }
            }
            Result result = null;
            JsonObject r = object(o, "result");
            if (r.has("id") || r.has("ok")) {
                result = new Result(text(r, "id", 64), bool(r, "ok"), text(r, "message", 300));
            }
            return Optional.of(new AccessState(number(o, "at"), maintenance, whitelist, List.copyOf(allowed),
                    (int) Math.max(0L, Math.min(Integer.MAX_VALUE, number(o, "online"))),
                    (int) Math.max(0L, Math.min(Integer.MAX_VALUE, number(o, "lockedOut"))), result));
        } catch (RuntimeException malformed) {
            return Optional.empty();
        }
    }

    private static JsonObject object(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    private static long number(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            return 0L;
        }
        return e.getAsLong();
    }

    private static boolean bool(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() && e.getAsBoolean();
    }

    /** A string field with no control characters, trimmed and cut to {@code max} characters; empty when missing. */
    static String text(JsonObject o, String key, int max) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            return "";
        }
        return clip(e.getAsString(), max);
    }

    /** As BSP-Velocity Additions cleans text from Redis: no control characters, trimmed, at most {@code max} characters. */
    public static String clip(String s, int max) {
        String flat = s == null ? "" : s.replaceAll("\\p{Cntrl}", "").trim();
        // trimmed again after the cut, so what the panel sends (and signs) is exactly what the proxy's own clip reads
        return flat.length() > max ? flat.substring(0, max).trim() : flat;
    }
}
