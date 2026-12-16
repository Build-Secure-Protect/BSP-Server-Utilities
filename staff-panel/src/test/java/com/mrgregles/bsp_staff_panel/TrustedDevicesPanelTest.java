package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.auth.AccessJwt;
import com.mrgregles.bsp_staff_panel.auth.Auth;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.crypto.Base32;
import com.mrgregles.bsp_staff_panel.crypto.SecretBox;
import com.mrgregles.bsp_staff_panel.crypto.Totp;
import com.mrgregles.bsp_staff_panel.feed.Feed;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.web.PanelServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Trusted devices over HTTP (SU-233; D996 to D999, set CA): the login's tick box and the cookie's length, More's list
 * with this device marked and the untrusted device's end, FORGET and FORGET ALL (logging out here when this device goes),
 * and Owners' count, list and forgetting in Staff accounts, refused to everyone else.
 */
class TrustedDevicesPanelTest {
    private static final String URL = "https://staff.test", PW = "frost-wolf-lantern-9";
    private static final String IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    private static final String WINDOWS = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final long DAY = 86_400_000L;
    private MemoryStore store;
    private Auth auth;
    private PanelServer server;
    private AtomicLong clock;
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private String ownerSecret;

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
        server = new PanelServer("127.0.0.1", 0, URL, gate, auth, store, new Feed(clock::get), clock::get).start();
        ownerSecret = setUp(auth.createOwner("owner@bsp.test", "Mrgregles").token(), "owner@bsp.test");
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private HttpResponse<String> get(String path, String who, String cookie) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path)).GET();
        if (who != null) b.header("Cf-Access-Jwt-Assertion", "good:" + who);
        if (cookie != null) b.header("Cookie", PanelServer.SECURE_COOKIE + "=" + cookie);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String who, String cookie, String json, String agent) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path)).POST(HttpRequest.BodyPublishers.ofString(json))
                .header("Content-Type", "application/json").header("X-BSP", "1").header("Origin", URL).header("User-Agent", agent);
        if (who != null) b.header("Cf-Access-Jwt-Assertion", "good:" + who);
        if (cookie != null) b.header("Cookie", PanelServer.SECURE_COOKIE + "=" + cookie);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String who, String cookie, String json) throws Exception {
        return post(path, who, cookie, json, WINDOWS);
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

    private String setUp(String token, String email) throws Exception {
        JsonObject info = json(post("/api/setup/info", email, null, "{\"token\":\"" + token + "\"}"));
        String secret = info.get("secret").getAsString();
        assertTrue(json(post("/api/setup", email, null, "{\"token\":\"" + token + "\",\"secret\":\"" + secret + "\",\"code\":\"" + code(secret) + "\",\"password\":\"" + PW + "\"}")).get("ok").getAsBoolean());
        return secret;
    }

    /** A login with the next code, trusted or not, from a browser; the whole answer, for its cookie. */
    private HttpResponse<String> login(String email, String secret, boolean trust, String agent) throws Exception {
        clock.addAndGet(31_000);
        HttpResponse<String> r = post("/api/login", email, null, "{\"password\":\"" + PW + "\",\"code\":\"" + code(secret) + "\",\"trust\":" + trust + "}", agent);
        assertTrue(json(r).get("ok").getAsBoolean(), r.body());
        return r;
    }

    private long ownerId() throws Exception {
        return store.accountByEmail("owner@bsp.test").orElseThrow().id;
    }

    @Test
    void the_login_page_has_the_tick_box_and_a_ticked_login_s_cookie_lasts_30_days() throws Exception {
        String page = get("/login", "owner@bsp.test", null).body();
        assertTrue(page.contains("id=\"trust\"") && page.contains("Trust this device for 30 days"), "the tick box (set CA)");
        assertFalse(page.contains("checked"), "unticked each time");
        HttpResponse<String> trusted = login("owner@bsp.test", ownerSecret, true, IPHONE);
        assertTrue(json(trusted).get("trusted").getAsBoolean());
        assertTrue(trusted.headers().firstValue("Set-Cookie").orElse("").contains("Max-Age=" + 30 * DAY / 1000), "30 days (D996)");
        HttpResponse<String> plain = login("owner@bsp.test", ownerSecret, false, WINDOWS);
        assertFalse(json(plain).get("trusted").getAsBoolean());
        assertTrue(plain.headers().firstValue("Set-Cookie").orElse("").contains("Max-Age=" + Rank.OWNER.session().toSeconds()), "48 hours untrusted (D281)");
        clock.addAndGet(31_000);
        HttpResponse<String> unsent = post("/api/login", "owner@bsp.test", null, "{\"password\":\"" + PW + "\",\"code\":\"" + code(ownerSecret) + "\"}");
        assertFalse(json(unsent).get("trusted").getAsBoolean(), "no tick sent: untrusted, as from an older page");
    }

    @Test
    void more_lists_your_devices_with_this_one_marked_and_an_untrusted_one_says_when_it_ends() throws Exception {
        assertEquals(401, get("/api/devices", "owner@bsp.test", null).statusCode(), "only with a login");
        String phone = cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        String pc = cookieOf(login("owner@bsp.test", ownerSecret, false, WINDOWS));
        JsonObject onPhone = json(get("/api/devices", "owner@bsp.test", phone));
        assertTrue(onPhone.get("trusted").getAsBoolean());
        assertEquals(Auth.MAX_TRUSTED, onPhone.get("max").getAsInt());
        JsonArray list = onPhone.getAsJsonArray("devices");
        assertEquals(1, list.size(), "only trusted logins are devices");
        JsonObject d = list.get(0).getAsJsonObject();
        assertEquals("Safari on iPhone", d.get("label").getAsString());
        assertTrue(d.get("current").getAsBoolean());
        assertEquals(d.get("trustedAt").getAsLong() + 30 * DAY, d.get("until").getAsLong());
        JsonObject onPc = json(get("/api/devices", "owner@bsp.test", pc));
        assertFalse(onPc.get("trusted").getAsBoolean());
        assertFalse(onPc.getAsJsonArray("devices").get(0).getAsJsonObject().get("current").getAsBoolean());
        assertEquals(clock.get() + Rank.OWNER.session().toMillis(), onPc.get("endsAt").getAsLong(), "this untrusted login's end");
        assertEquals(401, get("/api/devices", "thief@bsp.test", phone).statusCode(), "under another Cloudflare identity: no");
    }

    @Test
    void forgetting_another_device_keeps_you_here_and_forgetting_this_one_logs_you_out() throws Exception {
        String phone = cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        String pc = cookieOf(login("owner@bsp.test", ownerSecret, true, WINDOWS));
        String pcId = json(get("/api/devices", "owner@bsp.test", phone)).getAsJsonArray("devices").asList().stream()
                .map(e -> e.getAsJsonObject()).filter(x -> !x.get("current").getAsBoolean()).findFirst().orElseThrow().get("id").getAsString();
        HttpResponse<String> other = post("/api/devices/forget", "owner@bsp.test", phone, "{\"device\":\"" + pcId + "\"}");
        assertTrue(json(other).get("ok").getAsBoolean() && !json(other).has("loggedOut"));
        assertTrue(other.headers().firstValue("Set-Cookie").isEmpty(), "this device's cookie is left alone");
        assertEquals(401, get("/api/me", "owner@bsp.test", pc).statusCode(), "the forgotten device must log in again");
        assertEquals(200, get("/api/me", "owner@bsp.test", phone).statusCode());
        assertFalse(json(post("/api/devices/forget", "owner@bsp.test", phone, "{\"device\":\"" + pcId + "\"}")).get("ok").getAsBoolean(), "forgotten once");

        String phoneId = json(get("/api/devices", "owner@bsp.test", phone)).getAsJsonArray("devices").get(0).getAsJsonObject().get("id").getAsString();
        HttpResponse<String> self = post("/api/devices/forget", "owner@bsp.test", phone, "{\"device\":\"" + phoneId + "\"}");
        assertTrue(json(self).get("loggedOut").getAsBoolean());
        assertTrue(self.headers().firstValue("Set-Cookie").orElse("").contains("Max-Age=0"), "the cookie is cleared here");
        assertEquals(401, get("/api/me", "owner@bsp.test", phone).statusCode());

        String a = cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        String b = cookieOf(login("owner@bsp.test", ownerSecret, false, WINDOWS));
        cookieOf(login("owner@bsp.test", ownerSecret, true, WINDOWS));
        HttpResponse<String> all = post("/api/devices/forget-all", "owner@bsp.test", b, "{}");
        assertTrue(json(all).get("ok").getAsBoolean() && !json(all).has("loggedOut"), "from an untrusted login, FORGET ALL leaves it logged in");
        assertEquals(401, get("/api/me", "owner@bsp.test", a).statusCode());
        assertEquals(0, json(get("/api/devices", "owner@bsp.test", b)).getAsJsonArray("devices").size());
    }

    @Test
    void owners_see_counts_lists_and_new_devices_and_forget_them_and_nobody_else_can() throws Exception {
        String o = cookieOf(login("owner@bsp.test", ownerSecret, false, WINDOWS));
        JsonObject added = json(post("/api/staff/add", "owner@bsp.test", o, "{\"email\":\"ana@bsp.test\",\"mcName\":\"Ana_Mod\",\"rank\":\"MODERATOR\"}"));
        String anaSecret = setUp(added.get("link").getAsString().substring((URL + "/setup#").length()), "ana@bsp.test");
        String anaPhone = cookieOf(login("ana@bsp.test", anaSecret, true, IPHONE));
        String anaPc = cookieOf(login("ana@bsp.test", anaSecret, true, WINDOWS));
        long ana = store.accountByEmail("ana@bsp.test").orElseThrow().id;

        JsonObject staff = json(get("/api/staff", "owner@bsp.test", o));
        JsonObject anaRow = staff.getAsJsonArray("staff").asList().stream().map(e -> e.getAsJsonObject()).filter(x -> x.get("id").getAsLong() == ana).findFirst().orElseThrow();
        assertEquals(2, anaRow.get("trusted").getAsInt(), "Status: 2 trusted devices");
        cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        JsonObject ownRow = json(get("/api/staff", "owner@bsp.test", o)).getAsJsonArray("staff").asList().stream().map(e -> e.getAsJsonObject())
                .filter(x -> x.get("you").getAsBoolean()).findFirst().orElseThrow();
        assertEquals(0, ownRow.get("trusted").getAsInt(), "an Owner's own are on their More tab, not counted in Staff accounts (audit)");

        JsonArray listed = json(post("/api/staff/devices", "owner@bsp.test", o, "{\"id\":" + ana + "}")).getAsJsonArray("devices");
        assertEquals(2, listed.size());
        assertTrue(listed.asList().stream().noneMatch(e -> e.getAsJsonObject().get("current").getAsBoolean()));
        assertEquals(403, post("/api/staff/devices", "ana@bsp.test", anaPhone, "{\"id\":" + ownerId() + "}").statusCode(), "a Moderator: no");
        assertFalse(json(post("/api/staff/devices", "owner@bsp.test", o, "{\"id\":" + ownerId() + "}")).get("ok").getAsBoolean(), "an Owner's own: on their More tab");
        assertFalse(json(post("/api/staff/devices", "owner@bsp.test", o, "{}")).get("ok").getAsBoolean());
        assertEquals(403, post("/api/staff/action", "ana@bsp.test", anaPhone, "{\"id\":" + ana + ",\"action\":\"forget-devices\"}").statusCode());

        JsonArray news = json(get("/api/staff/news", "owner@bsp.test", o)).getAsJsonArray("trustedNew");
        assertEquals(2, news.size(), "trusted since the Owner's previous visit (D999)");
        assertTrue(news.asList().stream().map(e -> e.getAsJsonObject()).anyMatch(x -> x.get("who").getAsString().equals("Ana_Mod") && x.get("device").getAsString().equals("Safari on iPhone")));
        assertEquals(403, get("/api/staff/news", "ana@bsp.test", anaPhone).statusCode(), "for Owners only");
        assertFalse(json(get("/api/me", "owner@bsp.test", o)).has("trustedNew"), "not on /api/me, which the page also asks on a reconnect (audit)");
        String ownPhone = cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        clock.addAndGet(2 * 3_600_000L); // a new visit: nothing from before is news, and the Owner's own login never is
        assertTrue(json(get("/api/staff/news", "owner@bsp.test", ownPhone)).getAsJsonArray("trustedNew").asList().stream()
                .noneMatch(e -> e.getAsJsonObject().get("who").getAsString().equals("Mrgregles")), "an Owner's own trusted login is not news to them (audit)");

        String phoneId = listed.asList().stream().map(e -> e.getAsJsonObject()).filter(x -> x.get("label").getAsString().equals("Safari on iPhone")).findFirst().orElseThrow().get("id").getAsString();
        assertTrue(json(post("/api/staff/action", "owner@bsp.test", o, "{\"id\":" + ana + ",\"action\":\"forget-device\",\"device\":\"" + phoneId + "\"}")).get("ok").getAsBoolean());
        assertEquals(401, get("/api/me", "ana@bsp.test", anaPhone).statusCode());
        assertEquals(200, get("/api/me", "ana@bsp.test", anaPc).statusCode());
        assertFalse(json(post("/api/staff/action", "owner@bsp.test", o, "{\"id\":" + ana + ",\"action\":\"forget-device\",\"device\":\"nope\"}")).get("ok").getAsBoolean());
        assertTrue(json(post("/api/staff/action", "owner@bsp.test", o, "{\"id\":" + ana + ",\"action\":\"forget-devices\"}")).get("ok").getAsBoolean());
        assertEquals(401, get("/api/me", "ana@bsp.test", anaPc).statusCode());
        assertEquals(0, json(post("/api/staff/devices", "owner@bsp.test", o, "{\"id\":" + ana + "}")).getAsJsonArray("devices").size());
    }

    @Test
    void an_owner_s_gold_lines_come_from_staff_accounts_visits_and_a_reconnect_never_uses_them_up() throws Exception {
        String o = cookieOf(login("owner@bsp.test", ownerSecret, true, WINDOWS));
        JsonObject added = json(post("/api/staff/add", "owner@bsp.test", o, "{\"email\":\"ana@bsp.test\",\"mcName\":\"Ana_Mod\",\"rank\":\"MODERATOR\"}"));
        String anaSecret = setUp(added.get("link").getAsString().substring((URL + "/setup#").length()), "ana@bsp.test");
        assertEquals(0, json(get("/api/staff/news", "owner@bsp.test", o)).getAsJsonArray("lockouts").size(), "the Owner looks at Staff accounts: nothing yet");
        clock.addAndGet(60_000L);
        login("ana@bsp.test", anaSecret, true, IPHONE);
        for (int i = 0; i < Auth.MAX_FAILS; i++) {
            post("/api/login", "ana@bsp.test", null, "{\"password\":\"wrong wrong wrong\",\"code\":\"000000\"}");
        }
        clock.addAndGet(2 * 3_600_000L);
        assertEquals(200, get("/api/me", "owner@bsp.test", o).statusCode(), "the page's reconnect check, hours later (audit: it must not count as a visit)");
        JsonObject first = json(get("/api/staff/news", "owner@bsp.test", o));
        assertEquals(1, first.getAsJsonArray("lockouts").size(), "the lock-out shows on the next look at Staff accounts");
        assertEquals(1, first.getAsJsonArray("trustedNew").size());
        clock.addAndGet(10 * 60_000L);
        assertEquals(1, json(get("/api/staff/news", "owner@bsp.test", o)).getAsJsonArray("trustedNew").size(), "the same visit shows them again");
        clock.addAndGet(2 * 3_600_000L);
        JsonObject next = json(get("/api/staff/news", "owner@bsp.test", o));
        assertEquals(0, next.getAsJsonArray("lockouts").size(), "a new visit, with no new login: the old lock-out is not news (D1021)");
        assertEquals(0, next.getAsJsonArray("trustedNew").size());
    }

    @Test
    void a_second_tab_s_login_never_pushes_out_a_real_device() throws Exception {
        String a = cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        String b = cookieOf(login("owner@bsp.test", ownerSecret, true, WINDOWS));
        String c = cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        clock.addAndGet(31_000);
        HttpResponse<String> again = post("/api/login", "owner@bsp.test", c, "{\"password\":\"" + PW + "\",\"code\":\"" + code(ownerSecret) + "\",\"trust\":true}", IPHONE);
        assertTrue(json(again).get("ok").getAsBoolean());
        assertEquals(200, get("/api/me", "owner@bsp.test", a).statusCode(), "the first two devices stay (audit: the old login is ended before the limit counts)");
        assertEquals(200, get("/api/me", "owner@bsp.test", b).statusCode());
        assertEquals(401, get("/api/me", "owner@bsp.test", c).statusCode());
        assertEquals(3, json(get("/api/devices", "owner@bsp.test", cookieOf(again))).getAsJsonArray("devices").size());
        assertTrue(store.log(0, 100).stream().noneMatch(l -> l.what().contains("used longest ago")), "and no device was forgotten");
    }

    @Test
    void a_trusted_cookie_keeps_every_flag_of_the_ordinary_one() throws Exception {
        String c = login("owner@bsp.test", ownerSecret, true, IPHONE).headers().firstValue("Set-Cookie").orElse("");
        assertTrue(c.startsWith(PanelServer.SECURE_COOKIE + "=") && c.contains("Path=/;") && c.contains("HttpOnly") && c.contains("SameSite=Strict")
                && c.contains("Secure") && !c.contains("Domain"), "the same __Host- cookie, only longer (audit): " + c);
    }

    @Test
    void a_second_login_from_the_same_browser_ends_its_first_and_leaves_no_phantom_device() throws Exception {
        String first = cookieOf(login("owner@bsp.test", ownerSecret, true, IPHONE));
        clock.addAndGet(31_000);
        HttpResponse<String> second = post("/api/login", "owner@bsp.test", first, "{\"password\":\"" + PW + "\",\"code\":\"" + code(ownerSecret) + "\",\"trust\":true}", IPHONE);
        assertTrue(json(second).get("ok").getAsBoolean());
        String now = cookieOf(second);
        assertEquals(401, get("/api/me", "owner@bsp.test", first).statusCode(), "the login this browser had is ended (audit: two tabs on /login)");
        assertEquals(1, json(get("/api/devices", "owner@bsp.test", now)).getAsJsonArray("devices").size(), "one device, not two");
    }

    @Test
    void the_panel_s_other_sure_keys_keep_their_look() throws Exception {
        String css = get("/static/panel.css", "owner@bsp.test", null).body();
        assertEquals(1, css.split("\\.btn\\.sure \\{", -1).length - 1, "the gold .btn.sure of Bans and Items is the only one (audit)");
        assertTrue(css.contains(".btn.forget.sure {"), "FORGET's own second-press look");
    }

    @Test
    void the_more_tab_and_staff_accounts_scripts_carry_the_lists() throws Exception {
        String o = cookieOf(login("owner@bsp.test", ownerSecret, false, WINDOWS));
        String app = get("/static/app.js", "owner@bsp.test", o).body();
        assertTrue(app.contains("/api/devices") && app.contains("/api/staff/devices") && app.contains("Trusted devices (") && app.contains("TRUSTED DEVICES"), "set CA's pieces");
        String login = get("/static/login.js", "owner@bsp.test", null).body();
        assertTrue(login.contains("trust: $(\"trust\").checked"), "the tick is sent with the login");
    }
}
