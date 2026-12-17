package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.auth.AccessJwt;
import com.mrgregles.bsp_staff_panel.auth.Auth;
import com.mrgregles.bsp_staff_panel.crypto.Base32;
import com.mrgregles.bsp_staff_panel.crypto.SecretBox;
import com.mrgregles.bsp_staff_panel.crypto.Totp;
import com.mrgregles.bsp_staff_panel.feed.Feed;
import com.mrgregles.bsp_staff_panel.mods.ModStage;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.store.PanelStore;
import com.mrgregles.bsp_staff_panel.web.PanelServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The MODS tab's upload over HTTP (SU-247): Owners only, checked before the body is read; only from the panel's own
 * page (X-BSP, its Origin, a jar's content type); the file name from {@code X-BSP-File}; a stated size over 95 MB
 * refused unread with the SFTP message; the batch listed and a jar taken out; every step in the panel's log.
 */
class ModsUploadTest {
    private static final String URL = "https://staff.test", PW = "frost-wolf-lantern-9";
    @TempDir
    Path tmp;
    private MemoryStore store;
    private Auth auth;
    private PanelServer server;
    private AtomicLong clock;
    private ModStage stage;
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @BeforeEach
    void start() throws Exception {
        store = new MemoryStore();
        clock = new AtomicLong(System.currentTimeMillis());
        auth = new Auth(store, new SecretBox(SecretBox.newKey()), clock::get, 1000);
        PanelServer.Gate gate = header -> {
            if (header == null || !header.startsWith("good:")) {
                throw new AccessJwt.Invalid("no");
            }
            return new AccessJwt.Identity(header.substring(5), Long.MAX_VALUE);
        };
        stage = new ModStage(tmp.resolve("mods-staging"), clock::get);
        server = new PanelServer("127.0.0.1", 0, URL, gate, auth, store, new Feed(clock::get), clock::get).withMods(stage).start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.port() + path);
    }

    private HttpResponse<String> post(String path, String who, String cookie, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.ofString(json))
                .header("Content-Type", "application/json").header("X-BSP", "1").header("Origin", URL);
        if (who != null) b.header("Cf-Access-Jwt-Assertion", "good:" + who);
        if (cookie != null) b.header("Cookie", PanelServer.SECURE_COOKIE + "=" + cookie);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> upload(String who, String cookie, String name, byte[] jar, String type, String origin, boolean xbsp) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri("/api/mods/upload")).POST(HttpRequest.BodyPublishers.ofByteArray(jar))
                .header("Content-Type", type).header("Origin", origin).header("X-BSP-File", URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20"))
                .header("Cf-Access-Jwt-Assertion", "good:" + who).header("Cookie", PanelServer.SECURE_COOKIE + "=" + cookie);
        if (xbsp) b.header("X-BSP", "1");
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> upload(String who, String cookie, String name, byte[] jar) throws Exception {
        return upload(who, cookie, name, jar, "application/java-archive", URL, true);
    }

    private static JsonObject json(HttpResponse<String> r) {
        return JsonParser.parseString(r.body()).getAsJsonObject();
    }

    private static String cookieOf(HttpResponse<String> r) {
        String c = r.headers().firstValue("Set-Cookie").orElse("");
        return c.substring(c.indexOf('=') + 1, c.indexOf(';'));
    }

    private String code(String secret) {
        return Totp.format(Totp.code(Base32.decode(secret), Totp.step(clock.get())));
    }

    private String lastSecret;

    private String setUp(String email, String token) throws Exception {
        String secret = json(post("/api/setup/info", email, null, "{\"token\":\"" + token + "\"}")).get("secret").getAsString();
        lastSecret = secret;
        HttpResponse<String> done = post("/api/setup", email, null,
                "{\"token\":\"" + token + "\",\"secret\":\"" + secret + "\",\"code\":\"" + code(secret) + "\",\"password\":\"" + PW + "\"}");
        assertTrue(json(done).get("ok").getAsBoolean(), done.body());
        clock.addAndGet(31_000);
        return cookieOf(done);
    }

    private String owner() throws Exception {
        return setUp("owner@bsp.test", auth.createOwner("owner@bsp.test", "Mrgregles").token());
    }

    private String staff(String owner, String email, String name, String rank) throws Exception {
        JsonObject added = json(post("/api/staff/add", "owner@bsp.test", owner, "{\"email\":\"" + email + "\",\"mcName\":\"" + name + "\",\"rank\":\"" + rank + "\"}"));
        return setUp(email, added.get("link").getAsString().substring((URL + "/setup#").length()));
    }

    static byte[] jar(String... ids) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            z.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            z.write("Manifest-Version: 1.0\r\nImplementation-Version: 2.4.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            z.putNextEntry(new ZipEntry("META-INF/mods.toml"));
            StringBuilder t = new StringBuilder("modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\nlicense=\"MIT\"\n");
            for (String id : ids) {
                t.append("[[mods]]\nmodId=\"").append(id).append("\"\nversion=\"${file.jarVersion}\"\n");
            }
            z.write(t.toString().getBytes(StandardCharsets.UTF_8));
        }
        return b.toByteArray();
    }

    @Test
    void an_owner_uploads_a_jar_sees_the_batch_and_takes_it_out_and_each_step_is_logged() throws Exception {
        String o = owner();
        byte[] b = jar("sophisticatedbackpacks");
        HttpResponse<String> r = upload("owner@bsp.test", o, "sophisticated backpacks (1).jar", b);
        JsonObject up = json(r);
        assertEquals(200, r.statusCode());
        assertTrue(up.get("ok").getAsBoolean(), r.body());
        JsonObject jar = up.getAsJsonObject("jar");
        assertEquals("sophisticated backpacks (1).jar", jar.get("file").getAsString(), "the name comes from X-BSP-File, percent-decoded");
        assertEquals("sophisticatedbackpacks", jar.getAsJsonArray("mods").get(0).getAsJsonObject().get("id").getAsString());
        assertEquals("2.4.0", jar.getAsJsonArray("mods").get(0).getAsJsonObject().get("version").getAsString());
        assertEquals("Mrgregles", jar.get("by").getAsString());
        assertEquals(b.length, jar.get("size").getAsLong());

        JsonObject list = json(post("/api/mods/staged", "owner@bsp.test", o, "{}"));
        JsonArray jars = list.getAsJsonArray("jars");
        assertEquals(1, jars.size());
        assertEquals(ModStage.MAX_JAR, list.get("maxJar").getAsLong());

        JsonObject second = json(upload("owner@bsp.test", o, "backpacks-copy.jar", jar("sophisticatedbackpacks", "extra_mod")));
        assertFalse(second.get("ok").getAsBoolean());
        assertTrue(second.get("message").getAsString().contains("has the mod id sophisticatedbackpacks"), second.toString());

        JsonObject out = json(post("/api/mods/unstage", "owner@bsp.test", o, "{\"id\":\"" + jar.get("id").getAsString() + "\"}"));
        assertTrue(out.get("ok").getAsBoolean());
        assertEquals(0, out.getAsJsonArray("jars").size());
        assertFalse(json(post("/api/mods/unstage", "owner@bsp.test", o, "{\"id\":\"" + jar.get("id").getAsString() + "\"}")).get("ok").getAsBoolean());

        List<String> log = store.logStarting(0, "MODS:", 10).stream().map(PanelStore.LogLine::what).toList();
        assertTrue(log.stream().anyMatch(l -> l.startsWith("MODS: staged sophisticated backpacks (1).jar (sophisticatedbackpacks 2.4.0; SHA-1 ")), log.toString());
        assertTrue(log.stream().anyMatch(l -> l.startsWith("MODS: a jar upload was refused: backpacks-copy.jar has the mod id")), log.toString());
        assertTrue(log.contains("MODS: took sophisticated backpacks (1).jar out of the batch"), log.toString());
    }

    @Test
    void only_an_owner_and_only_from_the_panel_s_own_page() throws Exception {
        String o = owner();
        String admin = staff(o, "ada@bsp.test", "Ada_Admin", "ADMIN");
        byte[] b = jar("alpha_mod");
        assertEquals(403, upload("ada@bsp.test", admin, "alpha.jar", b).statusCode(), "an Admin is refused");
        assertEquals(403, post("/api/mods/staged", "ada@bsp.test", admin, "{}").statusCode());
        assertEquals(403, upload("owner@bsp.test", o, "alpha.jar", b, "application/java-archive", URL, false).statusCode(), "no X-BSP");
        assertEquals(403, upload("owner@bsp.test", o, "alpha.jar", b, "application/java-archive", "https://evil.test", true).statusCode(), "another Origin");
        assertEquals(403, upload("owner@bsp.test", o, "alpha.jar", b, "text/plain", URL, true).statusCode(), "a form's content type");
        assertTrue(stage.list().isEmpty(), "nothing was staged");
        assertTrue(json(upload("owner@bsp.test", o, "alpha.jar", b, "application/octet-stream", URL, true)).get("ok").getAsBoolean(), "octet-stream is a jar too");
        JsonObject bad = json(upload("owner@bsp.test", o, "../alpha.jar", jar("beta_mod")));
        assertFalse(bad.get("ok").getAsBoolean());
        assertTrue(bad.get("message").getAsString().contains("is not a jar's file name"), bad.toString());
    }

    @Test
    void a_stated_size_over_95_mb_is_refused_before_the_body_is_read() throws Exception {
        String o = owner();
        try (Socket s = new Socket("127.0.0.1", server.port())) {
            s.setSoTimeout(5_000);
            OutputStream out = s.getOutputStream();
            out.write(("POST /api/mods/upload HTTP/1.1\r\nHost: 127.0.0.1\r\nCf-Access-Jwt-Assertion: good:owner@bsp.test\r\nCookie: " + PanelServer.SECURE_COOKIE + "=" + o
                    + "\r\nX-BSP: 1\r\nOrigin: " + URL + "\r\nContent-Type: application/java-archive\r\nX-BSP-File: huge.jar\r\nContent-Length: 96000000\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush(); // and not one byte of the 96 MB
            InputStream in = s.getInputStream();
            StringBuilder got = new StringBuilder();
            byte[] buf = new byte[2048];
            int n;
            while (!got.toString().contains("instead.") && (n = in.read(buf)) > 0) { // the answer comes whole, then the line may stay open
                got.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            }
            String answer = got.toString();
            assertTrue(answer.startsWith("HTTP/1.1 413"), answer);
            assertTrue(answer.contains("huge.jar is over 95 MB, Cloudflare's limit for one upload. Put it on the servers by SFTP instead."), answer);
        } catch (java.net.SocketTimeoutException waited) {
            throw new AssertionError("the panel waited for the body instead of refusing", waited);
        }
        assertTrue(stage.list().isEmpty());
        try (var files = Files.list(stage.dir())) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void check_is_for_owners_and_logged() throws Exception {
        com.mrgregles.bsp_staff_panel.mods.FakePtero p = new com.mrgregles.bsp_staff_panel.mods.FakePtero(clock::get);
        p.add("aaaa0001-0000-4000-8000-000000000001", "BSP-Spawn", "Node .26");
        byte[] key = new byte[32];
        store.putWebMods(new PanelStore.WebModsRow("Spawn", 1L, com.mrgregles.bsp_staff_panel.crypto.Signed.seal(key,
                "{\"v\":1,\"server\":\"Spawn\",\"at\":1,\"ptero\":\"aaaa0001-0000-4000-8000-000000000001\",\"jars\":[]}")));
        server.withModsCheck(new com.mrgregles.bsp_staff_panel.mods.ModsCheck(p, null, store, key, clock::get));
        String o = owner();
        String admin = staff(o, "ada@bsp.test", "Ada_Admin", "ADMIN");
        assertEquals(403, post("/api/mods/check", "ada@bsp.test", admin, "{}").statusCode());
        assertTrue(p.calls().isEmpty(), "an Admin's press asks Pterodactyl nothing");
        JsonObject c = json(post("/api/mods/check", "owner@bsp.test", o, "{\"fresh\":true}"));
        assertTrue(c.get("ready").getAsBoolean(), c.toString());
        assertEquals("Spawn", c.getAsJsonArray("servers").get(0).getAsJsonObject().get("bsp").getAsString());
        assertTrue(store.logStarting(0, "MODS: CHECK: The key works", 5).size() == 1);
    }

    @Test
    void the_plan_is_for_owners_and_takes_the_adds() throws Exception {
        com.mrgregles.bsp_staff_panel.mods.FakePtero p = new com.mrgregles.bsp_staff_panel.mods.FakePtero(clock::get);
        p.add("aaaa0001-0000-4000-8000-000000000001", "BSP-Spawn", "Node .26");
        byte[] key = new byte[32];
        store.putWebMods(new PanelStore.WebModsRow("Spawn", 1L, com.mrgregles.bsp_staff_panel.crypto.Signed.seal(key,
                "{\"v\":1,\"server\":\"Spawn\",\"at\":1,\"ptero\":\"aaaa0001-0000-4000-8000-000000000001\",\"jars\":[]}")));
        server.withModsCheck(new com.mrgregles.bsp_staff_panel.mods.ModsCheck(p, null, store, key, clock::get))
                .withModsPlanner(new com.mrgregles.bsp_staff_panel.mods.ModPlanner(p, store, key, stage, clock::get, java.time.ZoneOffset.UTC, tmp.resolve("reads")));
        String o = owner();
        String admin = staff(o, "ada@bsp.test", "Ada_Admin", "ADMIN");
        String jarId = json(upload("owner@bsp.test", o, "spark.jar", jar("spark"))).getAsJsonObject("jar").get("id").getAsString();
        assertEquals(403, post("/api/mods/plan", "ada@bsp.test", admin, "{}").statusCode());
        JsonObject skip = json(post("/api/mods/plan", "owner@bsp.test", o, "{}"));
        assertFalse(skip.get("ok").getAsBoolean());
        assertEquals("NOTHING", skip.getAsJsonArray("servers").get(0).getAsJsonObject().get("status").getAsString());
        assertEquals(jarId, skip.getAsJsonArray("servers").get(0).getAsJsonObject().getAsJsonArray("offers").get(0).getAsJsonObject().get("staged").getAsString());
        JsonObject add = json(post("/api/mods/plan", "owner@bsp.test", o, "{\"adds\":[\"Spawn|" + jarId + "\"]}"));
        assertTrue(add.get("ok").getAsBoolean(), add.toString());
        assertEquals(3, add.getAsJsonArray("servers").get(0).getAsJsonObject().getAsJsonArray("steps").size());
        assertTrue(p.calls().stream().noneMatch(c -> c.startsWith("rename") || c.startsWith("upload") || c.startsWith("createFolder")), "a plan changes nothing");
    }

    @Test
    void apply_over_http_takes_two_presses_and_a_real_fresh_code() throws Exception {
        com.mrgregles.bsp_staff_panel.mods.FakePtero p = new com.mrgregles.bsp_staff_panel.mods.FakePtero(clock::get);
        p.add("aaaa0001-0000-4000-8000-000000000001", "BSP-Spawn", "Node .26");
        byte[] old = "old".getBytes(StandardCharsets.UTF_8);
        p.put("aaaa0001", "/mods/alpha-1.jar", old);
        byte[] key = new byte[32];
        store.putWebMods(new PanelStore.WebModsRow("Spawn", 1L, com.mrgregles.bsp_staff_panel.crypto.Signed.seal(key,
                "{\"v\":1,\"server\":\"Spawn\",\"at\":1,\"ptero\":\"aaaa0001-0000-4000-8000-000000000001\",\"jars\":[{\"file\":\"alpha-1.jar\",\"size\":3,\"modified\":0,"
                        + "\"mods\":[{\"id\":\"alpha_mod\",\"version\":\"1\"}]}]}")));
        com.mrgregles.bsp_staff_panel.mods.ModPlanner planner = new com.mrgregles.bsp_staff_panel.mods.ModPlanner(p, store, key, stage, clock::get, java.time.ZoneOffset.UTC, tmp.resolve("reads"));
        server.withModsCheck(new com.mrgregles.bsp_staff_panel.mods.ModsCheck(p, null, store, key, clock::get)).withModsPlanner(planner)
                .withModsApply(new com.mrgregles.bsp_staff_panel.mods.ModApply(planner, p, stage, store,
                        new com.mrgregles.bsp_staff_panel.mods.ModsLog(store, () -> null, clock::get), clock::get, Runnable::run));
        String o = owner();
        String secret = lastSecret;
        String admin = staff(o, "ada@bsp.test", "Ada_Admin", "ADMIN");
        assertTrue(json(upload("owner@bsp.test", o, "alpha-2.jar", jar("alpha_mod"))).get("ok").getAsBoolean());
        String plan = json(post("/api/mods/plan", "owner@bsp.test", o, "{}")).get("id").getAsString();
        assertEquals(403, post("/api/mods/apply", "ada@bsp.test", admin, "{\"plan\":\"" + plan + "\",\"mode\":\"next\"}").statusCode());
        JsonObject first = json(post("/api/mods/apply", "owner@bsp.test", o, "{\"plan\":\"" + plan + "\",\"mode\":\"next\"}"));
        assertTrue(first.get("sure").getAsBoolean(), first.toString());
        clock.addAndGet(1_000);
        String code = code(secret);
        JsonObject second = json(post("/api/mods/apply", "owner@bsp.test", o, "{\"plan\":\"" + plan + "\",\"mode\":\"next\",\"second\":true,\"code\":\"" + code + "\"}"));
        assertTrue(second.get("ok").getAsBoolean(), second.toString());
        assertTrue(p.server("aaaa0001").files.containsKey("/mods/alpha-2.jar") && !p.server("aaaa0001").files.containsKey("/mods/alpha-1.jar"));
        assertTrue(store.actionLog().stream().anyMatch(r -> r[4].startsWith("mods updated: alpha-1.jar → alpha-2.jar")));
        JsonObject batches = json(post("/api/mods/batches", "owner@bsp.test", o, "{}"));
        assertEquals("done", batches.getAsJsonArray("batches").get(0).getAsJsonObject().get("state").getAsString());

        String undo = json(post("/api/mods/undo/plan", "owner@bsp.test", o, "{}")).get("id").getAsString();
        assertTrue(json(post("/api/mods/undo", "owner@bsp.test", o, "{\"plan\":\"" + undo + "\",\"mode\":\"next\"}")).get("sure").getAsBoolean());
        JsonObject reused = json(post("/api/mods/undo", "owner@bsp.test", o, "{\"plan\":\"" + undo + "\",\"mode\":\"next\",\"second\":true,\"code\":\"" + code + "\"}"));
        assertFalse(reused.get("ok").getAsBoolean());
        assertTrue(reused.get("message").getAsString().startsWith("That code is wrong or already used"), reused.toString());
        assertTrue(p.server("aaaa0001").files.containsKey("/mods/alpha-2.jar"), "nothing undone with a used code");
        assertTrue(store.logStarting(0, "gave a wrong or used code confirming a MODS change", 5).size() == 1);
    }

    @Test
    void the_tab_s_script_is_served_and_shown_to_owners_only() throws Exception {
        String o = owner();
        HttpResponse<String> js = http.send(HttpRequest.newBuilder(uri("/static/mods.js")).header("Cf-Access-Jwt-Assertion", "good:owner@bsp.test").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, js.statusCode());
        assertTrue(js.body().contains("const ModsTab") && !js.body().contains("innerHTML"), "the tab's script is served, and sets no markup from the network");
        HttpResponse<String> page = http.send(HttpRequest.newBuilder(uri("/")).header("Cf-Access-Jwt-Assertion", "good:owner@bsp.test")
                .header("Cookie", PanelServer.SECURE_COOKIE + "=" + o).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(page.body().contains("/static/mods.js"), "the page loads it");
        HttpResponse<String> app = http.send(HttpRequest.newBuilder(uri("/static/app.js")).header("Cf-Access-Jwt-Assertion", "good:owner@bsp.test").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertTrue(app.body().contains("if (t === \"Mods\" && !(me && me.rank === \"OWNER\")) continue;"), "the tab is drawn for Owners only (the routes refuse others too)");
    }

    @Test
    void a_panel_without_the_batch_says_so() throws Exception {
        server.stop();
        server = new PanelServer("127.0.0.1", 0, URL, header -> new AccessJwt.Identity(header.substring(5), Long.MAX_VALUE), auth, store, new Feed(clock::get), clock::get).start();
        String o = owner();
        JsonObject r = json(upload("owner@bsp.test", o, "alpha.jar", jar("alpha_mod")));
        assertEquals("The MODS tab is not set up on this panel.", r.get("message").getAsString());
    }
}
