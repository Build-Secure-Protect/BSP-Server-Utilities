package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real Pterodactyl client (SU-248) against a stand-in Pterodactyl and Wings on this computer: the requests' shapes
 * (paths, methods, bodies, the key and the API's Accept header), the key never sent to Wings, answers read, errors given
 * with Pterodactyl's own detail, every path outside the MODS tab's places refused before anything is sent, redirects not
 * followed, and Wings' reach told apart from a tunnel answering for a Wings that is down. Also the two variables.
 */
class PteroClientTest {
    static final String KEY = "ptlc_AbCdEfGhIjKlMnOpQrStUvWxYz0123456789abcd";
    @TempDir
    Path tmp;
    private HttpServer http;
    private String base;
    /** What the stand-in got: method, path with query, Authorization, Accept, Content-Type, body. */
    record Got(String method, String uri, String auth, String accept, String type, byte[] body) {
        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private final List<Got> got = new CopyOnWriteArrayList<>();
    private final Map<String, String[]> answers = new ConcurrentHashMap<>(); // "METHOD path" -> {status, body}
    private volatile int rootStatus = 404;
    private final java.util.Set<String> tooMany = ConcurrentHashMap.newKeySet(); // answered 429 once

    @BeforeEach
    void start() throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 16);
        http.createContext("/", this::handle);
        http.start();
        base = "http://127.0.0.1:" + http.getAddress().getPort();
        String wings = base;
        answer("GET /api/client?page=1", 200, """
                {"object":"list","data":[
                 {"object":"server","attributes":{"server_owner":false,"identifier":"1a2b3c4d","uuid":"1A2B3C4D-0000-4000-8000-000000000001","name":"BSP-Spawn","node":"Node .26"}},
                 {"object":"server","attributes":{"server_owner":false,"identifier":"../bad","uuid":"x","name":"odd","node":"Node .26"}}],
                 "meta":{"pagination":{"total":2,"count":2,"per_page":1,"current_page":1,"total_pages":2}}}""");
        answer("GET /api/client?page=2", 200, """
                {"object":"list","data":[
                 {"object":"server","attributes":{"server_owner":true,"identifier":"5e6f7a8b","uuid":"5e6f7a8b-0000-4000-8000-000000000002","name":"BSP-Frostwarf","node":"Node .27"}}],
                 "meta":{"pagination":{"total":2,"count":1,"per_page":1,"current_page":2,"total_pages":2}}}""");
        answer("GET /api/client/servers/1a2b3c4d", 200, "{\"object\":\"server\",\"attributes\":{},\"meta\":{\"is_server_owner\":false,\"user_permissions\":[\"file.read\",\"control.start\"]}}");
        answer("GET /api/client/servers/5e6f7a8b", 200, "{\"object\":\"server\",\"attributes\":{},\"meta\":{\"is_server_owner\":true,\"user_permissions\":[\"*\"]}}");
        answer("GET /api/client/servers/1a2b3c4d/files/list?directory=%2Fmods", 200, """
                {"object":"list","data":[
                 {"object":"file_object","attributes":{"name":"create-1.20.1-0.5.1.f.jar","mode":"-rw-r--r--","size":15123456,"is_file":true,"is_symlink":false,"mimetype":"application/jar","created_at":"2026-12-01T10:00:00+00:00","modified_at":"2026-12-02T10:30:00+00:00"}},
                 {"object":"file_object","attributes":{"name":"old","size":4096,"is_file":false,"modified_at":"2026-12-02T10:30:00+00:00"}}]}""");
        answer("GET /api/client/servers/1a2b3c4d/resources", 200, "{\"object\":\"stats\",\"attributes\":{\"current_state\":\"stopping\",\"is_suspended\":false}}");
        answer("GET /api/client/servers/1a2b3c4d/files/download?file=%2Fmods%2Fcreate%201.jar", 200,
                "{\"object\":\"signed_url\",\"attributes\":{\"url\":\"" + wings + "/download/file?token=wings-token-1\"}}");
        answer("GET /download/file?token=wings-token-1", 200, "THE-JAR-BYTES");
        answer("GET /api/client/servers/1a2b3c4d/files/upload", 200, "{\"object\":\"signed_url\",\"attributes\":{\"url\":\"" + wings + "/upload/file?token=wings-token-2\"}}");
        answer("POST /upload/file?token=wings-token-2&directory=%2Fmods-new%2F2026-12-17", 200, "");
        answer("PUT /api/client/servers/1a2b3c4d/files/rename", 204, "");
        answer("POST /api/client/servers/1a2b3c4d/files/create-folder", 204, "");
        answer("POST /api/client/servers/1a2b3c4d/power", 204, "");
        answer("POST /api/client/servers/1a2b3c4d/command", 204, "");
        answer("GET /api/client/servers/5e6f7a8b/resources", 403, "{\"errors\":[{\"code\":\"HttpForbiddenException\",\"status\":\"403\",\"detail\":\"This action is unauthorized.\"}]}");
    }

    @AfterEach
    void stop() {
        http.stop(0);
    }

    private void answer(String key, int status, String body) {
        answers.put(key, new String[]{String.valueOf(status), body});
    }

    private void handle(HttpExchange ex) throws IOException {
        byte[] body = ex.getRequestBody().readAllBytes();
        String uri = ex.getRequestURI().getRawPath() + (ex.getRequestURI().getRawQuery() == null ? "" : "?" + ex.getRequestURI().getRawQuery());
        got.add(new Got(ex.getRequestMethod(), uri, ex.getRequestHeaders().getFirst("Authorization"), ex.getRequestHeaders().getFirst("Accept"),
                ex.getRequestHeaders().getFirst("Content-Type"), body));
        if (uri.equals("/")) {
            ex.sendResponseHeaders(rootStatus, -1);
            ex.close();
            return;
        }
        String[] a = answers.get(ex.getRequestMethod() + " " + uri);
        if (tooMany.remove(ex.getRequestMethod() + " " + uri)) {
            ex.getResponseHeaders().set("Retry-After", "1");
            a = new String[]{"429", "{\"errors\":[{\"code\":\"TooManyRequestsHttpException\",\"status\":\"429\",\"detail\":\"Too Many Attempts.\"}]}"};
        }
        if (a == null) {
            a = new String[]{"404", "{\"errors\":[{\"code\":\"NotFoundHttpException\",\"status\":\"404\",\"detail\":\"The requested resource could not be found on the server.\"}]}"};
        }
        if (a[0].equals("302")) {
            ex.getResponseHeaders().set("Location", a[1]);
            ex.sendResponseHeaders(302, -1);
            ex.close();
            return;
        }
        byte[] b = a[1].getBytes(StandardCharsets.UTF_8);
        int status = Integer.parseInt(a[0]);
        ex.sendResponseHeaders(status, status == 204 || b.length == 0 ? -1 : b.length);
        if (b.length > 0 && status != 204) {
            ex.getResponseBody().write(b);
        }
        ex.close();
    }

    private PteroClient client() {
        return new PteroClient(base, KEY);
    }

    private Got last() {
        return got.get(got.size() - 1);
    }

    private static JsonObject json(Got g) {
        return JsonParser.parseString(g.text()).getAsJsonObject();
    }

    @Test
    void a_429_is_tried_once_more_after_the_wait_it_asks_for() throws Exception {
        tooMany.add("POST /api/client/servers/1a2b3c4d/power");
        long t = System.nanoTime();
        client().power("1a2b3c4d", "stop");
        long waited = (System.nanoTime() - t) / 1_000_000;
        assertEquals(2, got.stream().filter(g -> g.uri().equals("/api/client/servers/1a2b3c4d/power")).count(), "once refused, once taken");
        assertTrue(waited >= 900, "it waited the second Retry-After asked for: " + waited + " ms");
    }

    @Test
    void the_servers_come_from_every_page_with_the_key_s_permissions_on_each() throws Exception {
        List<Ptero.Server> s = client().servers();
        assertEquals(List.of(new Ptero.Server("1a2b3c4d", "1a2b3c4d-0000-4000-8000-000000000001", "BSP-Spawn", "Node .26", false, List.of("file.read", "control.start")),
                new Ptero.Server("5e6f7a8b", "5e6f7a8b-0000-4000-8000-000000000002", "BSP-Frostwarf", "Node .27", true, List.of("*"))), s, "an odd identifier is skipped, never asked about");
        for (Got g : got) {
            assertEquals("Bearer " + KEY, g.auth(), g.uri());
            assertEquals("Application/vnd.pterodactyl.v1+json", g.accept());
        }
        assertEquals(List.of("/api/client?page=1", "/api/client/servers/1a2b3c4d", "/api/client?page=2", "/api/client/servers/5e6f7a8b"), got.stream().map(Got::uri).toList());
    }

    @Test
    void a_listing_a_state_and_pterodactyl_s_own_refusal() throws Exception {
        List<Ptero.Entry> e = client().list("1a2b3c4d", "/mods");
        assertEquals(new Ptero.Entry("create-1.20.1-0.5.1.f.jar", true, 15123456, java.time.OffsetDateTime.parse("2026-12-02T10:30:00+00:00").toInstant().toEpochMilli()), e.get(0));
        assertFalse(e.get(1).file());
        assertEquals(Ptero.State.STOPPING, client().state("1a2b3c4d"));
        Ptero.Failed f = assertThrows(Ptero.Failed.class, () -> client().state("5e6f7a8b"));
        assertEquals(403, f.status());
        assertEquals("Pterodactyl answered 403 to GET /api/client/servers/5e6f7a8b/resources: This action is unauthorized.", f.getMessage());
        Ptero.Failed missing = assertThrows(Ptero.Failed.class, () -> client().list("1a2b3c4d", "/mods-old"));
        assertTrue(missing.getMessage().contains("404") && missing.getMessage().contains("could not be found"), missing.getMessage());
    }

    @Test
    void a_jar_downloads_and_uploads_through_wings_without_the_key() throws Exception {
        Path to = tmp.resolve("got.jar");
        assertEquals(13, client().download("1a2b3c4d", "/mods/create 1.jar", to, 1_000));
        assertEquals("THE-JAR-BYTES", Files.readString(to));
        Got wingsGet = last();
        assertEquals("/download/file?token=wings-token-1", wingsGet.uri());
        assertNull(wingsGet.auth(), "the key never goes to Wings");
        Ptero.Failed big = assertThrows(Ptero.Failed.class, () -> client().download("1a2b3c4d", "/mods/create 1.jar", tmp.resolve("x.jar"), 5));
        assertTrue(big.getMessage().contains("is over"), big.getMessage());

        Path jar = tmp.resolve("staged.jar");
        Files.write(jar, new byte[]{1, 2, 3, 0, (byte) 0xff});
        client().upload("1a2b3c4d", "/mods-new/2026-12-17", "create-1.20.1-0.5.1.j.jar", jar);
        Got up = last();
        assertEquals("POST", up.method());
        assertEquals("/upload/file?token=wings-token-2&directory=%2Fmods-new%2F2026-12-17", up.uri());
        assertNull(up.auth(), "the key never goes to Wings");
        String boundary = up.type().substring(up.type().indexOf("boundary=") + 9);
        assertTrue(up.type().startsWith("multipart/form-data; boundary="));
        String body = new String(up.body(), StandardCharsets.ISO_8859_1);
        assertTrue(body.startsWith("--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"create-1.20.1-0.5.1.j.jar\"\r\n"), body);
        assertTrue(body.endsWith("\r\n--" + boundary + "--\r\n"));
        int at = body.indexOf("\r\n\r\n") + 4;
        assertArrayEquals(new byte[]{1, 2, 3, 0, (byte) 0xff}, java.util.Arrays.copyOfRange(up.body(), at, at + 5), "the jar's bytes as they are");
    }

    @Test
    void moves_folders_power_and_the_console_are_sent_as_the_api_wants_them() throws Exception {
        client().rename("1a2b3c4d", "/mods/create-1.20.1-0.5.1.f.jar", "/mods-old/2026-12-17/create-1.20.1-0.5.1.f.jar");
        Got r = last();
        assertEquals("PUT", r.method());
        assertEquals("{\"root\":\"/\",\"files\":[{\"from\":\"mods/create-1.20.1-0.5.1.f.jar\",\"to\":\"mods-old/2026-12-17/create-1.20.1-0.5.1.f.jar\"}]}", r.text());
        assertEquals("application/json", r.type());
        client().createFolder("1a2b3c4d", "/mods-old/2026-12-17-2");
        assertEquals("{\"root\":\"/mods-old\",\"name\":\"2026-12-17-2\"}", last().text(), "one level, in its parent (SU-257)");
        client().power("1a2b3c4d", "stop");
        assertEquals("stop", json(last()).get("signal").getAsString());
        client().command("1a2b3c4d", "say Maintenance in 60 s");
        assertEquals("say Maintenance in 60 s", json(last()).get("command").getAsString());
    }

    @Test
    void every_path_outside_the_mods_tab_s_places_is_refused_before_sending() throws Exception {
        PteroClient c = client();
        Path jar = tmp.resolve("j.jar");
        Files.write(jar, new byte[]{1});
        List<org.junit.jupiter.api.function.Executable> refused = List.of(
                () -> c.list("1a2b3c4d", "/config"),
                () -> c.list("1a2b3c4d", "/mods/../config"),
                () -> c.list("1a2b3c4d", "/mods-old/../../etc"),
                () -> c.download("1a2b3c4d", "/server.properties", jar, 10),
                () -> c.download("1a2b3c4d", "/mods/../world/level.dat", jar, 10),
                () -> c.download("1a2b3c4d", "/mods/sub/x.jar", jar, 10),
                () -> c.rename("1a2b3c4d", "/mods/a.jar", "/config/a.jar"),
                () -> c.rename("1a2b3c4d", "/mods/a.toml", "/mods-old/x/a.toml"),
                () -> c.rename("1a2b3c4d", "/mods/.hidden.jar", "/mods-old/x/a.jar"),
                () -> c.rename("1a2b3c4d", "/world/a.jar", "/mods/a.jar"),
                () -> c.upload("1a2b3c4d", "/mods", "a.jar", jar),
                () -> c.upload("1a2b3c4d", "/mods-old/x", "a.jar", jar),
                () -> c.upload("1a2b3c4d", "/mods-new/x", "a\".jar", jar),
                () -> c.createFolder("1a2b3c4d", "/mods"),
                () -> c.createFolder("1a2b3c4d", "/"),
                () -> c.createFolder("1a2b3c4d", "/mods-new/a b"),
                () -> c.power("1a2b3c4d", "restart"),
                () -> c.command("1a2b3c4d", "say a\nstop"),
                () -> c.list("../../api/application", "/mods"));
        for (org.junit.jupiter.api.function.Executable e : refused) {
            Ptero.Failed f = assertThrows(Ptero.Failed.class, e);
            assertEquals(0, f.status());
            assertTrue(f.getMessage().startsWith("Refused before sending"), f.getMessage());
        }
        assertTrue(got.isEmpty(), "nothing reached Pterodactyl: " + got);
        assertTrue(Ptero.Paths.jar("/mods/Spark-Forge [1.20.1] (v1.10).JAR") && Ptero.Paths.jar("/mods-old/2026-12-17-2/undone/x.jar"));
    }

    @Test
    void redirects_are_not_followed_and_unreadable_answers_are_said_plainly() throws Exception {
        answer("GET /api/client/servers/1a2b3c4d/resources", 302, "http://elsewhere.invalid/steal");
        Ptero.Failed f = assertThrows(Ptero.Failed.class, () -> client().state("1a2b3c4d"));
        assertEquals(302, f.status());
        assertEquals(1, got.size(), "the redirect's address was never asked");
        answer("GET /api/client/servers/1a2b3c4d/resources", 200, "<html>Cloudflare Access</html>");
        assertTrue(assertThrows(Ptero.Failed.class, () -> client().state("1a2b3c4d")).getMessage().contains("is PTERO_URL the Pterodactyl panel's address?"));
    }

    @Test
    void wings_is_reached_or_not_and_a_tunnel_s_5xx_is_not_wings() throws Exception {
        Ptero.Reach r = client().wings("1a2b3c4d");
        assertTrue(r.reached(), r.message());
        assertEquals("/", last().uri());
        assertNull(last().auth(), "the key never goes to Wings");
        rootStatus = 530;
        Ptero.Reach tunnel = client().wings("1a2b3c4d");
        assertFalse(tunnel.reached());
        assertTrue(tunnel.message().contains("530"), tunnel.message());
        int closed;
        try (ServerSocket s = new ServerSocket(0)) {
            closed = s.getLocalPort();
        }
        answer("GET /api/client/servers/1a2b3c4d/files/upload", 200, "{\"object\":\"signed_url\",\"attributes\":{\"url\":\"http://127.0.0.1:" + closed + "/upload/file?token=t\"}}");
        Ptero.Reach none = client().wings("1a2b3c4d");
        assertFalse(none.reached());
        assertTrue(none.message().contains("could not be reached"), none.message());
    }

    @Test
    void the_key_is_never_in_a_message_or_printed() throws Exception {
        http.stop(0);
        Ptero.Failed down = assertThrows(Ptero.Failed.class, () -> client().servers());
        assertTrue(down.getMessage().contains("could not be reached"), down.getMessage());
        assertFalse(down.getMessage().contains(KEY));
        assertFalse(client().toString().contains(KEY));
        assertFalse(client().wings("1a2b3c4d").message().contains(KEY));
    }

    @Test
    void the_variables() {
        PteroSettings ok = PteroSettings.from(Map.of("PTERO_URL", "http://192.168.1.20/", "PTERO_DEPLOY_KEY", KEY));
        assertTrue(ok.ready());
        assertEquals("http://192.168.1.20", ok.url());
        assertEquals("Pterodactyl at http://192.168.1.20 with PTERO_DEPLOY_KEY set", ok.toString());
        assertTrue(PteroSettings.from(Map.of("PTERO_URL", "https://panel.example.com:8443", "PTERO_DEPLOY_KEY", "a".repeat(48))).ready(), "an older key without its prefix");
        String[][] bad = {
                {"", "", "PTERO_URL and PTERO_DEPLOY_KEY are empty"},
                {"http://192.168.1.20", "", "PTERO_DEPLOY_KEY is empty"},
                {"", KEY, "PTERO_URL is empty"},
                {"http://192.168.1.20/panel", KEY, "PTERO_URL is not an address"},
                {"ftp://192.168.1.20", KEY, "PTERO_URL is not an address"},
                {"http://user:pw@192.168.1.20", KEY, "PTERO_URL is not an address"},
                {"http://192.168.1.20?x=1", KEY, "PTERO_URL is not an address"},
                {"http://192.168.1.20", "ptla_" + "b".repeat(43), "Application API key"},
                {"http://192.168.1.20", "ptlc_bad key!", "does not look like a Client API key"},
                {"http://192.168.1.20", "short", "does not look like a Client API key"}};
        for (String[] b : bad) {
            PteroSettings s = PteroSettings.from(Map.of("PTERO_URL", b[0], "PTERO_DEPLOY_KEY", b[1]));
            assertFalse(s.ready(), b[2]);
            assertTrue(s.whyNot().contains(b[2]), s.whyNot());
            assertFalse(!b[1].isEmpty() && (s.whyNot().contains(b[1]) || s.toString().contains(b[1])), "never the key itself");
        }
    }
}
