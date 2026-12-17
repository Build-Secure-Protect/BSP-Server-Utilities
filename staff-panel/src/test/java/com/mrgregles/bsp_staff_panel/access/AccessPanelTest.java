package com.mrgregles.bsp_staff_panel.access;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.alerts.Letters;
import com.mrgregles.bsp_staff_panel.alerts.QuietTimes;
import com.mrgregles.bsp_staff_panel.auth.AccessJwt;
import com.mrgregles.bsp_staff_panel.auth.Auth;
import com.mrgregles.bsp_staff_panel.crypto.Base32;
import com.mrgregles.bsp_staff_panel.crypto.SecretBox;
import com.mrgregles.bsp_staff_panel.crypto.Totp;
import com.mrgregles.bsp_staff_panel.feed.Feed;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.web.PanelServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ACCESS over HTTP (VA-SU1, SU-254): everyone logged in reads it, the ranks of D1067 change it, and open pages are told. */
class AccessPanelTest {
    private static final String URL = "https://staff.test", PW = "frost-wolf-lantern-9";
    private MemoryStore store;
    private Auth auth;
    private PanelServer server;
    private AtomicLong clock;
    private FakeProxy proxy;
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
        proxy = new FakeProxy(clock::get, false);
        ProxyLink link = new ProxyLink(proxy, proxy, null, clock::get, 2000);
        proxy.publishTo(link::onStateMessage);
        link.refresh();
        QuietTimes quiet = new QuietTimes(clock::get, store, Letters.UK);
        server = new PanelServer("127.0.0.1", 0, URL, gate, auth, store, new Feed(clock::get), clock::get)
                .withAccess(new AccessDesk(link, () -> quiet, store, clock::get)).start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private HttpResponse<String> post(String path, String who, String cookie, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path)).POST(HttpRequest.BodyPublishers.ofString(json))
                .header("Content-Type", "application/json").header("X-BSP", "1").header("Origin", URL).header("Cf-Access-Jwt-Assertion", "good:" + who);
        if (cookie != null) {
            b.header("Cookie", PanelServer.SECURE_COOKIE + "=" + cookie);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonObject json(HttpResponse<String> r) {
        return JsonParser.parseString(r.body()).getAsJsonObject();
    }

    private String setUp(String email, String token) throws Exception {
        JsonObject info = json(post("/api/setup/info", email, null, "{\"token\":\"" + token + "\"}"));
        String secret = info.get("secret").getAsString();
        String code = Totp.format(Totp.code(Base32.decode(secret), Totp.step(clock.get())));
        HttpResponse<String> done = post("/api/setup", email, null, "{\"token\":\"" + token + "\",\"secret\":\"" + secret + "\",\"code\":\"" + code + "\",\"password\":\"" + PW + "\"}");
        assertTrue(json(done).get("ok").getAsBoolean(), done.body());
        clock.addAndGet(31_000);
        String c = done.headers().firstValue("Set-Cookie").orElse("");
        return c.substring(c.indexOf('=') + 1, c.indexOf(';'));
    }

    @Test
    void every_rank_reads_access_and_only_the_named_ranks_change_it() throws Exception {
        String owner = setUp("owner@bsp.test", auth.createOwner("owner@bsp.test", "Mrgregles").token());
        JsonObject added = json(post("/api/staff/add", "owner@bsp.test", owner, "{\"email\":\"ana@bsp.test\",\"mcName\":\"Ana_Mod\",\"rank\":\"MODERATOR\"}"));
        String mod = setUp("ana@bsp.test", added.get("link").getAsString().substring((URL + "/setup#").length()));
        clock.set(System.currentTimeMillis());
        proxy.tick();

        assertEquals(401, post("/api/access", "ana@bsp.test", null, "{}").statusCode(), "logged in only");
        JsonObject seen = json(post("/api/access", "ana@bsp.test", mod, "{}"));
        assertTrue(seen.get("ok").getAsBoolean(), seen.toString());
        assertTrue(seen.get("reporting").getAsBoolean());
        assertEquals(4, seen.getAsJsonObject("state").getAsJsonArray("allowed").size());
        assertFalse(seen.getAsJsonObject("can").get("maintenance").getAsBoolean());

        HttpResponse<String> refused = post("/api/access/maintenance", "ana@bsp.test", mod, "{\"what\":\"on\",\"minutes\":60}");
        assertEquals(403, refused.statusCode(), "a Moderator changes nothing");
        assertEquals(403, post("/api/access/allow", "ana@bsp.test", mod, "{\"add\":true,\"name\":\"kestrelwing\"}").statusCode());
        assertEquals(403, post("/api/access/whitelist", "ana@bsp.test", mod, "{\"on\":true}").statusCode());

        JsonObject armed = json(post("/api/access/maintenance", "owner@bsp.test", owner, "{\"what\":\"on\",\"minutes\":90,\"pauseAlerts\":true}"));
        assertTrue(armed.get("armed").getAsBoolean(), armed.toString());
        JsonObject on = json(post("/api/access/maintenance", "owner@bsp.test", owner, "{\"what\":\"on\",\"minutes\":90,\"pauseAlerts\":true,\"second\":true}"));
        assertTrue(on.get("ok").getAsBoolean(), on.toString());
        assertTrue(on.getAsJsonObject("state").getAsJsonObject("maintenance").get("on").getAsBoolean());
        assertTrue(on.get("alertsLinked").getAsBoolean());
        assertTrue(json(post("/api/access", "ana@bsp.test", mod, "{}")).getAsJsonObject("state").getAsJsonObject("maintenance").get("on").getAsBoolean(),
                "a Moderator sees it on (the gold line, D1075)");
        assertTrue(json(post("/api/access/maintenance", "owner@bsp.test", owner, "{\"what\":\"off\"}")).get("ok").getAsBoolean());
        JsonObject noMinutes = json(post("/api/access/maintenance", "owner@bsp.test", owner, "{\"what\":\"on\"}"));
        assertFalse(noMinutes.get("ok").getAsBoolean());
        assertEquals("The end must be from 1 minute to 7 days, or no end.", noMinutes.get("message").getAsString(), "no minutes: refused while off, for that reason");
        assertTrue(store.log(0, 50).stream().anyMatch(l -> l.who().equals("owner@bsp.test") && l.what().startsWith("ACCESS: turned network maintenance on for 1 h 30 min")));
    }

    @Test
    void the_page_s_script_is_served_loaded_and_sets_no_markup_from_the_network() throws Exception {
        String owner = setUp("owner@bsp.test", auth.createOwner("owner@bsp.test", "Mrgregles").token());
        HttpResponse<String> js = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/static/access.js"))
                .header("Cf-Access-Jwt-Assertion", "good:owner@bsp.test").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, js.statusCode());
        assertTrue(js.body().contains("const AccessView") && !js.body().contains("innerHTML") && !js.body().contains("insertAdjacentHTML"),
                "served, and text from the network is set as text only");
        HttpResponse<String> page = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/"))
                .header("Cf-Access-Jwt-Assertion", "good:owner@bsp.test").header("Cookie", PanelServer.SECURE_COOKIE + "=" + owner).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertTrue(page.body().contains("/static/access.js"), "the page loads it");
        HttpResponse<String> alerts = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/static/alerts.js"))
                .header("Cf-Access-Jwt-Assertion", "good:owner@bsp.test").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(alerts.body().contains("AccessView.bannerLines(bar)"), "the gold line goes in the alert bar above every tab (D1075)");
    }

    @Test
    void every_open_page_is_told_when_access_changes() throws Exception {
        String owner = setUp("owner@bsp.test", auth.createOwner("owner@bsp.test", "Mrgregles").token());
        clock.set(System.currentTimeMillis());
        proxy.tick();
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/api/live")).header("Cf-Access-Jwt-Assertion", "good:owner@bsp.test")
                .header("Cookie", PanelServer.SECURE_COOKIE + "=" + owner).GET().build();
        HttpResponse<InputStream> r = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        BufferedReader in = new BufferedReader(new InputStreamReader(r.body(), StandardCharsets.UTF_8));
        assertTrue(json(post("/api/access/allow", "owner@bsp.test", owner, "{\"add\":true,\"name\":\"kestrelwing\"}")).get("ok").getAsBoolean());
        String line;
        boolean heard = false;
        long until = System.currentTimeMillis() + 5000;
        while (!heard && System.currentTimeMillis() < until && (line = in.readLine()) != null) {
            heard = line.equals("event: access");
        }
        assertTrue(heard, "the page reads /api/access again");
        r.body().close();
    }
}
