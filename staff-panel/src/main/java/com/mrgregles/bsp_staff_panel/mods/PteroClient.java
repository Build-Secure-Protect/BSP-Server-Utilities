package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * The real Pterodactyl Client API (SU-248), with {@code java.net.http} and no new library. The key goes only to
 * {@code PTERO_URL}, as {@code Authorization: Bearer}; Wings' signed addresses carry their own token, so the key is
 * never sent to a node. Redirects are not followed (a redirect could carry the key elsewhere). Answers are read to at
 * most 8 MB; a jar's download stops past its cap.
 */
public final class PteroClient implements Ptero {
    public static final Duration API_TIMEOUT = Duration.ofSeconds(15), FILE_TIMEOUT = Duration.ofMinutes(10), REACH_TIMEOUT = Duration.ofSeconds(5);
    static final int MAX_ANSWER = 8 * 1024 * 1024, MAX_PAGES = 20;
    /**
     * Pterodactyl's client API allows 256 requests a minute per user by default (its {@code throttle:api.client}): the
     * panel keeps under it with a bucket of {@value #BURST} that refills at {@value #PER_MINUTE} a minute, so a plan runs
     * at once and a long APPLY slows down instead of meeting 429s halfway (audit).
     */
    static final int BURST = 60, PER_MINUTE = 200;
    /** The list of servers is kept this long (a plan, CHECK and the page each ask for it; one call per server inside). */
    static final long SERVERS_KEPT_MS = 10_000L;
    /** A download that brings no byte for this long is cut (Wings sets no deadline on downloads, audit). */
    static final long DOWNLOAD_STALL_MS = 60_000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final String base, key;
    private final HttpClient http;

    public PteroClient(PteroSettings s) {
        this(s.url(), s.key());
        if (!s.ready()) {
            throw new IllegalArgumentException(s.whyNot());
        }
    }

    private final Object bucket = new Object();
    private double tokens = BURST;
    private long refilledAt = System.nanoTime();
    private volatile List<Server> serversKept;
    private volatile long serversAt;

    /** Waits for a request's turn under Pterodactyl's limit (never long: at most one request's share of a minute). */
    private void pace() throws Failed {
        long waitMs;
        synchronized (bucket) {
            long now = System.nanoTime();
            tokens = Math.min(BURST, tokens + (now - refilledAt) / 60e9 * PER_MINUTE);
            refilledAt = now;
            tokens -= 1;
            waitMs = tokens >= 0 ? 0 : (long) Math.ceil(-tokens * 60_000.0 / PER_MINUTE);
        }
        if (waitMs > 0) {
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Failed(0, "Stopped while waiting for Pterodactyl's request limit.");
            }
        }
    }

    PteroClient(String base, String key) {
        this.base = base;
        this.key = key;
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override
    public String toString() {
        return "PteroClient(" + base + ")"; // never the key
    }

    // ------------------------------------------------------------------ the API

    private JsonObject api(String method, String path, JsonObject body) throws Failed {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(API_TIMEOUT)
                .header("Authorization", "Bearer " + key).header("Accept", "Application/vnd.pterodactyl.v1+json");
        if (body != null) {
            b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<InputStream> r = send(b.build(), "Pterodactyl");
        String text = read(r, "Pterodactyl");
        if (r.statusCode() / 100 != 2) {
            throw new Failed(r.statusCode(), "Pterodactyl answered " + r.statusCode() + " to " + method + " " + pathOnly(path) + ": " + detail(text));
        }
        if (text.isBlank()) {
            return null; // 204
        }
        try {
            JsonElement e = JsonParser.parseString(text);
            if (!e.isJsonObject()) {
                throw new Failed(r.statusCode(), "Pterodactyl's answer to " + pathOnly(path) + " is not what its API sends.");
            }
            return e.getAsJsonObject();
        } catch (RuntimeException bad) {
            throw new Failed(r.statusCode(), "Pterodactyl's answer to " + pathOnly(path) + " is not JSON: is PTERO_URL the Pterodactyl panel's address?");
        }
    }

    private HttpResponse<InputStream> send(HttpRequest req, String who) throws Failed {
        HttpResponse<InputStream> r = send1(req, who);
        if (r.statusCode() == 429) { // too many requests: nothing was done, so once more after the wait it asks for (at most 10 s)
            long wait = r.headers().firstValue("Retry-After").map(v -> {
                try {
                    return Long.parseLong(v.trim());
                } catch (NumberFormatException e) {
                    return 2L;
                }
            }).orElse(2L);
            try (InputStream ignored = r.body()) {
                Thread.sleep(Math.max(1, Math.min(10, wait)) * 1000L);
            } catch (IOException e) {
                // the answer's body is not needed
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Failed(429, "Stopped while waiting for " + who + ".");
            }
            r = send1(req, who);
        }
        return r;
    }

    private HttpResponse<InputStream> send1(HttpRequest req, String who) throws Failed {
        if ("Pterodactyl".equals(who)) {
            pace(); // Wings' signed addresses are not counted by the panel's limit
        }
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.http.HttpTimeoutException t) {
            throw new Failed(0, who + " did not answer in time (" + req.uri().getHost() + ").");
        } catch (java.net.ConnectException c) {
            throw new Failed(0, who + " could not be reached at " + req.uri().getHost() + (req.uri().getPort() > 0 ? ":" + req.uri().getPort() : "") + ".");
        } catch (IOException e) {
            throw new Failed(0, who + ": " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failed(0, "Stopped while waiting for " + who + ".");
        }
    }

    /** Closes an answer's body that stalls after its headers (the client's timeout ends at the headers). */
    private static final java.util.concurrent.ScheduledExecutorService STALL = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "panel-ptero-stall");
        t.setDaemon(true);
        return t;
    });

    private static String read(HttpResponse<InputStream> r, String who) throws Failed {
        try (InputStream in = r.body()) {
            java.util.concurrent.ScheduledFuture<?> cut = STALL.schedule(() -> {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // closing is all
                }
            }, 60, java.util.concurrent.TimeUnit.SECONDS);
            byte[] b;
            try {
                b = in.readNBytes(MAX_ANSWER + 1);
            } finally {
                cut.cancel(false);
            }
            if (b.length > MAX_ANSWER) {
                throw new Failed(r.statusCode(), who + "'s answer is over 8 MB, more than it ever sends.");
            }
            return new String(b, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new Failed(r.statusCode(), who + "'s answer broke off: " + e.getMessage());
        }
    }

    /** Pterodactyl's error detail ({@code errors[0].detail}), or the start of the text. */
    static String detail(String text) {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            JsonArray errors = o.getAsJsonArray("errors");
            if (errors != null && !errors.isEmpty()) {
                JsonObject e = errors.get(0).getAsJsonObject();
                return e.has("detail") ? e.get("detail").getAsString() : e.toString();
            }
        } catch (RuntimeException notJson) {
            // fall through
        }
        String t = text.replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? "(no detail)" : t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }

    private static String pathOnly(String path) {
        int q = path.indexOf('?');
        return q < 0 ? path : path.substring(0, q);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String sid(String server) throws Failed {
        if (!Paths.server(server)) {
            throw new Failed(0, "Refused before sending: \"" + Paths.shown(server) + "\" is not a Pterodactyl server id.");
        }
        return server;
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o == null ? null : o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static JsonObject attributes(JsonObject o) {
        return o != null && o.has("attributes") && o.get("attributes").isJsonObject() ? o.getAsJsonObject("attributes") : new JsonObject();
    }

    @Override
    public List<Server> servers() throws Failed {
        List<Server> kept = serversKept;
        if (kept != null && System.currentTimeMillis() - serversAt < SERVERS_KEPT_MS) {
            return kept;
        }
        try {
            List<Server> got = servers0();
            serversKept = got;
            serversAt = System.currentTimeMillis();
            return got;
        } catch (RuntimeException bad) {
            throw new Failed(0, "Pterodactyl's list of servers is not what its API sends (" + bad.getClass().getSimpleName() + ").");
        }
    }

    private List<Server> servers0() throws Failed {
        List<Server> out = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonObject o = api("GET", "/api/client?page=" + page, null);
            JsonArray data = o == null || !o.has("data") ? new JsonArray() : o.getAsJsonArray("data");
            for (JsonElement e : data) {
                JsonObject a = attributes(e.getAsJsonObject());
                String id = str(a, "identifier");
                if (!Paths.server(id)) {
                    continue;
                }
                JsonObject one = api("GET", "/api/client/servers/" + id, null); // the key's permissions are only in a server's own answer
                List<String> perms = new ArrayList<>();
                JsonObject meta = one != null && one.has("meta") ? one.getAsJsonObject("meta") : new JsonObject();
                if (meta.has("user_permissions") && meta.get("user_permissions").isJsonArray()) {
                    meta.getAsJsonArray("user_permissions").forEach(p -> perms.add(p.getAsString()));
                }
                boolean owner = a.has("server_owner") && a.get("server_owner").getAsBoolean() || meta.has("is_server_owner") && meta.get("is_server_owner").getAsBoolean();
                out.add(new Server(id, str(a, "uuid").toLowerCase(Locale.ROOT), str(a, "name"), str(a, "node"), owner, List.copyOf(perms)));
            }
            JsonObject pages = o == null || !o.has("meta") ? null : o.getAsJsonObject("meta").getAsJsonObject("pagination");
            if (pages == null || !pages.has("total_pages") || page >= pages.get("total_pages").getAsInt()) {
                break;
            }
        }
        return out;
    }

    @Override
    public List<Entry> list(String server, String dir) throws Failed {
        try {
            return list0(server, dir);
        } catch (RuntimeException bad) {
            throw new Failed(0, "Pterodactyl's listing of " + dir + " is not what its API sends (" + bad.getClass().getSimpleName() + ").");
        }
    }

    private List<Entry> list0(String server, String dir) throws Failed {
        Paths.need(Paths.listable(dir), "the folder", dir);
        JsonObject o = api("GET", "/api/client/servers/" + sid(server) + "/files/list?directory=" + enc(dir), null);
        List<Entry> out = new ArrayList<>();
        if (o != null && o.has("data")) {
            for (JsonElement e : o.getAsJsonArray("data")) {
                JsonObject a = attributes(e.getAsJsonObject());
                long modified = 0;
                try {
                    modified = OffsetDateTime.parse(str(a, "modified_at")).toInstant().toEpochMilli();
                } catch (RuntimeException unreadable) {
                    // left 0
                }
                out.add(new Entry(str(a, "name"), a.has("is_file") && a.get("is_file").getAsBoolean(), a.has("size") ? a.get("size").getAsLong() : 0, modified));
            }
        }
        return out;
    }

    @Override
    public State state(String server) throws Failed {
        return State.of(str(attributes(api("GET", "/api/client/servers/" + sid(server) + "/resources", null)), "current_state"));
    }

    private URI signed(JsonObject o, String what) throws Failed {
        String url = str(attributes(o), "url");
        try {
            URI u = URI.create(url);
            if (u.getHost() == null || !("https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme()))) {
                throw new IllegalArgumentException();
            }
            return u;
        } catch (IllegalArgumentException bad) {
            throw new Failed(0, "Pterodactyl gave no usable address for the " + what + ".");
        }
    }

    @Override
    public long download(String server, String file, Path to, long max) throws Failed {
        Paths.need(Paths.jar(file), "the jar", file);
        URI u = signed(api("GET", "/api/client/servers/" + sid(server) + "/files/download?file=" + enc(file), null), "download");
        HttpResponse<InputStream> r = send(HttpRequest.newBuilder(u).timeout(FILE_TIMEOUT).GET().build(), "Wings");
        if (r.statusCode() != 200) {
            throw new Failed(r.statusCode(), "Wings answered " + r.statusCode() + " to the download of " + file + ": " + detail(read(r, "Wings")));
        }
        long got = 0;
        java.util.concurrent.atomic.AtomicLong moved = new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
        try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(to)) {
            java.util.concurrent.ScheduledFuture<?> watch = STALL.scheduleAtFixedRate(() -> { // no byte for a minute: cut (audit)
                if (System.currentTimeMillis() - moved.get() > DOWNLOAD_STALL_MS) {
                    try {
                        in.close();
                    } catch (IOException ignored) {
                        // closing is all
                    }
                }
            }, 10, 10, java.util.concurrent.TimeUnit.SECONDS);
            byte[] buf = new byte[64 * 1024];
            int n;
            try {
                while ((n = in.read(buf)) > 0) {
                    moved.set(System.currentTimeMillis());
                    got += n;
                    if (got > max) {
                        throw new Failed(0, file + " is over " + max / 1_000_000 + " MB: the MODS tab does not read it.");
                    }
                    out.write(buf, 0, n);
                }
            } finally {
                watch.cancel(false);
            }
        } catch (IOException e) {
            throw new Failed(0, "The download of " + file + " broke off: " + e.getMessage());
        }
        return got;
    }

    @Override
    public void upload(String server, String dir, String name, Path from) throws Failed {
        Paths.need(dir != null && dir.startsWith("/mods-new/") && Paths.folder(dir) && Paths.jarName(name), "the upload", dir + "/" + name);
        URI u = signed(api("GET", "/api/client/servers/" + sid(server) + "/files/upload", null), "upload");
        URI to = URI.create(u + (u.getRawQuery() == null ? "?" : "&") + "directory=" + enc(dir));
        byte[] rb = new byte[12];
        RANDOM.nextBytes(rb);
        String boundary = "bsp" + HexFormat.of().formatHex(rb);
        String head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"" + name + "\"\r\nContent-Type: application/java-archive\r\n\r\n",
                tail = "\r\n--" + boundary + "--\r\n";
        HttpRequest.BodyPublisher body;
        try {
            body = HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(head, StandardCharsets.UTF_8), HttpRequest.BodyPublishers.ofFile(from),
                    HttpRequest.BodyPublishers.ofString(tail, StandardCharsets.UTF_8));
        } catch (java.io.FileNotFoundException e) {
            throw new Failed(0, "The staged jar " + name + " is gone from the panel's disk.");
        }
        HttpResponse<InputStream> r = send(HttpRequest.newBuilder(to).timeout(FILE_TIMEOUT).header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(body).build(), "Wings");
        String text = read(r, "Wings");
        if (r.statusCode() / 100 != 2) {
            throw new Failed(r.statusCode(), "Wings answered " + r.statusCode() + " to the upload of " + name + ": " + detail(text));
        }
    }

    @Override
    public void rename(String server, String from, String to) throws Failed {
        Paths.need(Paths.jar(from), "the move from", from);
        Paths.need(Paths.jar(to), "the move to", to);
        JsonObject f = new JsonObject();
        f.addProperty("from", from.substring(1));
        f.addProperty("to", to.substring(1));
        JsonArray files = new JsonArray();
        files.add(f);
        JsonObject b = new JsonObject();
        b.addProperty("root", "/");
        b.add("files", files);
        api("PUT", "/api/client/servers/" + sid(server) + "/files/rename", b);
    }

    @Override
    public void createFolder(String server, String dir) throws Failed {
        Paths.need(Paths.folder(dir), "the folder", dir);
        JsonObject b = new JsonObject();
        int slash = dir.lastIndexOf('/'); // in its parent, one level: never left to whether Wings makes parents
        b.addProperty("root", slash <= 0 ? "/" : dir.substring(0, slash));
        b.addProperty("name", dir.substring(slash + 1));
        api("POST", "/api/client/servers/" + sid(server) + "/files/create-folder", b);
    }

    @Override
    public void power(String server, String signal) throws Failed {
        if (!Paths.SIGNALS.contains(signal)) {
            throw new Failed(0, "Refused before sending: the power signal \"" + Paths.shown(signal) + "\" (only start, stop and kill).");
        }
        JsonObject b = new JsonObject();
        b.addProperty("signal", signal);
        api("POST", "/api/client/servers/" + sid(server) + "/power", b);
    }

    @Override
    public void command(String server, String command) throws Failed {
        if (command == null || command.isBlank() || command.length() > 256 || command.chars().anyMatch(c -> c < 0x20)) {
            throw new Failed(0, "Refused before sending: a console command must be one line of at most 256 characters.");
        }
        JsonObject b = new JsonObject();
        b.addProperty("command", command);
        api("POST", "/api/client/servers/" + sid(server) + "/command", b);
    }

    @Override
    public Reach wings(String server) {
        long t0 = System.nanoTime();
        try {
            URI u = signed(api("GET", "/api/client/servers/" + sid(server) + "/files/upload", null), "upload");
            URI origin = URI.create(u.getScheme() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "") + "/");
            t0 = System.nanoTime();
            HttpResponse<InputStream> r = send(HttpRequest.newBuilder(origin).timeout(REACH_TIMEOUT).GET().build(), "Wings");
            r.body().close();
            long ms = (System.nanoTime() - t0) / 1_000_000;
            if (r.statusCode() >= 500) { // a tunnel or proxy in front of a Wings that is down answers 502 or 530
                return new Reach(false, ms, origin.getHost() + " answered " + r.statusCode() + ": Wings is not behind it");
            }
            return new Reach(true, ms, origin.getHost());
        } catch (Failed f) {
            return new Reach(false, (System.nanoTime() - t0) / 1_000_000, f.getMessage());
        } catch (IOException e) {
            return new Reach(false, (System.nanoTime() - t0) / 1_000_000, e.getMessage());
        }
    }
}
