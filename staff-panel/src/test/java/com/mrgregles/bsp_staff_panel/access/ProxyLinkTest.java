package com.mrgregles.bsp_staff_panel.access;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.act.RedisSender;
import com.mrgregles.bsp_staff_panel.crypto.PanelSigner;
import com.mrgregles.bsp_staff_panel.feed.RedisListener;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The panel's link to BSP-Velocity Additions' maintenance and whitelist (VA-SU1, SU-253). */
class ProxyLinkTest {
    private static String state(long at, boolean maint, boolean white, String result) {
        return "{\"v\":1,\"at\":" + at + ",\"maintenance\":{\"on\":" + maint + ",\"since\":" + (maint ? 1000 : 0) + ",\"until\":0,\"by\":\""
                + (maint ? "Greg (Staff Panel)" : "") + "\",\"warningEndsAt\":0},\"whitelist\":{\"on\":" + white + ",\"since\":0,\"by\":\"\"},"
                + "\"allowed\":[{\"name\":\"bspadmin\",\"uuid\":\"ca49a807-ba03-4ea8-b454-b380460cc095\"},{\"name\":\"newbuilder22\",\"uuid\":\"\"}],"
                + "\"online\":12,\"lockedOut\":1" + (result == null ? "" : ",\"result\":" + result) + "}";
    }

    /** A stand-in for the proxy: what was published, and an answer made from each command on another thread. */
    private static final class FakeProxy implements ProxyLink.Publisher {
        final List<String> sent = new CopyOnWriteArrayList<>();
        volatile ProxyLink link;
        volatile Function<JsonObject, String> answer = c -> null;
        volatile IOException fail;
        volatile long receivers = 1L;

        @Override
        public long publish(String channel, String message) throws IOException {
            if (fail != null) {
                throw fail;
            }
            assertEquals(ProxyLink.COMMANDS, channel);
            sent.add(message);
            String reply = answer.apply(JsonParser.parseString(message).getAsJsonObject());
            if (reply != null) {
                Thread t = new Thread(() -> link.onStateMessage(reply));
                t.start();
            }
            return receivers;
        }
    }

    private static ProxyLink link(FakeProxy p, AtomicLong clock, PanelSigner signer, ProxyLink.KeyReader keys, long answerMs) {
        ProxyLink l = new ProxyLink(p, keys, signer, clock::get, answerMs);
        p.link = l;
        return l;
    }

    @Test
    void a_state_is_read_as_the_contract_shows_and_anything_else_is_ignored() {
        AccessState s = AccessState.parse(state(1797518433218L, true, false,
                "{\"id\":\"c-1734\",\"ok\":true,\"message\":\"[Access] Maintenance is on.\"}")).orElseThrow();
        assertEquals(1797518433218L, s.at());
        assertTrue(s.maintenance().on());
        assertEquals("Greg (Staff Panel)", s.maintenance().by());
        assertFalse(s.whitelist().on());
        assertEquals(2, s.allowed().size());
        assertEquals("", s.allowed().get(1).uuid(), "no UUID before the first join");
        assertEquals(12, s.online());
        assertEquals(1, s.lockedOut());
        assertEquals("c-1734", s.result().id());
        assertNull(s.withoutResult().result());
        assertNull(AccessState.parse(state(1, false, false, null)).orElseThrow().result(), "no answer in a plain publish");
        assertTrue(AccessState.parse(state(1, false, false, null).replace("\"v\":1", "\"v\":2")).isEmpty(), "another version");
        assertTrue(AccessState.parse("not json").isEmpty());
        assertTrue(AccessState.parse("[1,2]").isEmpty());
        assertTrue(AccessState.parse(null).isEmpty());
        AccessState odd = AccessState.parse("{\"v\":1,\"maintenance\":{\"on\":\"yes\",\"by\":\"a\\u0007b" + "x".repeat(100) + "\"},"
                + "\"allowed\":[{\"uuid\":\"x\"},7,{\"name\":\" Kes\\ntrel_ \"}],\"online\":-5}").orElseThrow();
        assertFalse(odd.maintenance().on(), "only a real true counts");
        assertEquals(64, odd.maintenance().by().length(), "cut to 64");
        assertFalse(odd.maintenance().by().contains("\u0007"), "no control characters");
        assertEquals(List.of(new AccessState.Allowed("Kestrel_", "")), odd.allowed(), "nameless and odd entries left out");
        assertEquals(0, odd.online());
    }

    @Test
    void the_proxy_counts_as_reporting_for_180_s_after_its_newest_state() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        FakeProxy p = new FakeProxy();
        ProxyLink l = link(p, clock, null, k -> null, 200);
        assertFalse(l.reporting(), "nothing heard yet");
        assertTrue(l.state().isEmpty());
        assertTrue(l.onStateMessage(state(5, false, false, null)));
        assertTrue(l.reporting());
        clock.addAndGet(ProxyLink.STALE_MS - 1);
        assertTrue(l.reporting());
        clock.addAndGet(1);
        assertFalse(l.reporting(), "180 s without a state: the key has expired");
        assertTrue(l.state().isPresent(), "the last state is still shown, faded (R8)");
        assertFalse(l.onStateMessage("{\"v\":1"), "not a state");
    }

    @Test
    void the_key_is_read_at_its_own_time_and_never_replaces_a_newer_state() {
        AtomicLong clock = new AtomicLong(10_000_000L);
        FakeProxy p = new FakeProxy();
        String[] key = {state(clock.get() - 60_000L, false, true, null)};
        ProxyLink l = link(p, clock, null, k -> {
            assertEquals(ProxyLink.STATE_KEY, k);
            return key[0];
        }, 200);
        l.refresh();
        assertTrue(l.state().orElseThrow().whitelist().on());
        assertEquals(clock.get() - 60_000L, l.heardAtMs(), "heard at the time it was written");
        clock.addAndGet(120_001L);
        assertFalse(l.reporting(), "written 180 s ago: as old as the key can be");
        key[0] = state(1L, false, true, null); // a proxy clock far behind
        l.refresh();
        assertTrue(l.state().orElseThrow().at() > 1L, "an older state never replaces a newer one");
        AtomicLong far = new AtomicLong(50_000_000L);
        ProxyLink l2 = link(new FakeProxy(), far, null, k -> state(1L, false, false, null), 200);
        l2.refresh();
        assertTrue(l2.reporting(), "a key that exists is younger than 180 s, whatever the proxy's clock says");
        assertEquals(far.get() - ProxyLink.STALE_MS + 1, l2.heardAtMs());
        ProxyLink l3 = link(new FakeProxy(), far, null, k -> state(far.get() + 999_999L, false, false, null), 200);
        l3.refresh();
        assertEquals(far.get(), l3.heardAtMs(), "a proxy clock ahead counts as now");
        ProxyLink broken = link(new FakeProxy(), far, null, k -> {
            throw new IOException("NOPERM");
        }, 200);
        broken.refresh();
        assertEquals("NOPERM", broken.lastError());
        assertFalse(broken.reporting());
        ProxyLink none = link(new FakeProxy(), far, null, k -> null, 200);
        none.refresh();
        assertTrue(none.state().isEmpty(), "no key: nothing to show");
        assertEquals("", none.lastError());
    }

    @Test
    void a_command_waits_for_the_answer_with_its_own_id() {
        AtomicLong clock = new AtomicLong(20_000_000L);
        FakeProxy p = new FakeProxy();
        ProxyLink l = link(p, clock, null, k -> null, 2000);
        l.onStateMessage(state(clock.get(), false, false, null));
        AtomicInteger changes = new AtomicInteger();
        l.onChange(changes::incrementAndGet);
        p.answer = c -> state(clock.get() + 1, true, false, "{\"id\":\"" + c.get("id").getAsString()
                + "\",\"ok\":true,\"message\":\"[Access] Maintenance is on for 2 h.\"}");
        ProxyLink.Outcome o = l.send("maintenance_on", 120, "", "Mrgregles");
        assertTrue(o.answered());
        assertTrue(o.ok());
        assertEquals("[Access] Maintenance is on for 2 h.", o.message());
        assertTrue(o.state().maintenance().on());
        assertNull(o.state().result());
        assertTrue(l.state().orElseThrow().maintenance().on(), "the answer's state is kept");
        assertEquals(1, changes.get());
        JsonObject sent = JsonParser.parseString(p.sent.get(0)).getAsJsonObject();
        assertEquals(1, sent.get("v").getAsInt());
        assertEquals("maintenance_on", sent.get("kind").getAsString());
        assertEquals(120, sent.get("minutes").getAsLong());
        assertEquals("Mrgregles", sent.get("by").getAsString());
        assertTrue(sent.get("id").getAsString().matches("p-[0-9a-f]{16}"));
        assertFalse(sent.has("name"));
        assertFalse(sent.has("sig"), "unsigned without a key");
        p.answer = c -> state(clock.get() + 2, true, false, "{\"id\":\"" + c.get("id").getAsString()
                + "\",\"ok\":false,\"message\":\"[Access] Maintenance is already on.\"}");
        ProxyLink.Outcome again = l.send("maintenance_on", 0, "", "Mrgregles");
        assertTrue(again.answered());
        assertFalse(again.ok(), "nothing changed: the proxy says so");
        assertEquals(0, JsonParser.parseString(p.sent.get(1)).getAsJsonObject().get("minutes").getAsLong(), "0: no end");
        assertEquals(1, changes.get(), "the same state: no change heard");
    }

    @Test
    void another_command_s_answer_or_none_ends_in_the_answer_time() {
        AtomicLong clock = new AtomicLong(30_000_000L);
        FakeProxy p = new FakeProxy();
        ProxyLink l = link(p, clock, null, k -> null, 300);
        l.onStateMessage(state(clock.get(), false, false, null));
        p.answer = c -> state(clock.get() + 1, false, true, "{\"id\":\"p-someone-else\",\"ok\":true,\"message\":\"x\"}");
        long t0 = System.nanoTime();
        ProxyLink.Outcome o = l.send("whitelist_on", 0, "", "Mrgregles");
        long took = (System.nanoTime() - t0) / 1_000_000L;
        assertFalse(o.answered());
        assertFalse(o.ok());
        assertTrue(o.message().startsWith("The proxy didn't answer within"), o.message());
        assertTrue(took >= 250 && took < 3000, "waited the answer time: " + took + " ms");
        assertTrue(o.state().whitelist().on(), "the newest state heard meanwhile is shown");
        p.answer = c -> null;
        assertFalse(l.send("whitelist_off", 0, "", "Mrgregles").answered());
    }

    @Test
    void nothing_is_sent_the_proxy_would_ignore_or_while_it_is_not_reporting() {
        AtomicLong clock = new AtomicLong(40_000_000L);
        FakeProxy p = new FakeProxy();
        ProxyLink l = link(p, clock, null, k -> null, 200);
        ProxyLink.Outcome quiet = l.send("maintenance_on", 60, "", "Mrgregles");
        assertFalse(quiet.ok());
        assertEquals("The proxy isn't reporting, so nothing was sent.", quiet.message());
        assertTrue(p.sent.isEmpty());
        ProxyLink.Outcome asked = l.send("state", 0, "", "Mrgregles");
        assertTrue(asked.ok(), "asking for the state is allowed while it is quiet");
        assertEquals(1, p.sent.size());
        l.onStateMessage(state(clock.get(), false, false, null));
        assertFalse(l.send("reboot", 0, "", "Mrgregles").ok());
        assertFalse(l.send("maintenance_on", -1, "", "Mrgregles").ok());
        assertFalse(l.send("maintenance_on", ProxyLink.MAX_MINUTES + 1, "", "Mrgregles").ok());
        assertFalse(l.send("allow_add", 0, " \u0007 ", "Mrgregles").ok(), "no name");
        assertEquals(1, p.sent.size(), "none of those went out");
        p.fail = new IOException("NOPERM this user has no permissions to access the channel");
        ProxyLink.Outcome failed = l.send("whitelist_on", 0, "", "Mrgregles");
        assertFalse(failed.ok());
        assertTrue(failed.message().startsWith("Redis did not take the command (NOPERM"), failed.message());
    }

    @Test
    void a_signed_command_checks_with_the_panel_key_and_names_and_by_are_cut_as_the_proxy_cuts_them() throws Exception {
        String[] pair = PanelSigner.newPair();
        PanelSigner signer = new PanelSigner(Base64.getDecoder().decode(pair[0]));
        AtomicLong clock = new AtomicLong(1_797_518_433_218L);
        FakeProxy p = new FakeProxy();
        ProxyLink l = link(p, clock, signer, k -> null, 200);
        l.onStateMessage(state(clock.get(), false, false, null));
        String longBy = "Someone-with-a-very-long-staff-name\u0007x";
        l.send("allow_add", 0, "  kestrel\twing ", longBy);
        JsonObject c = JsonParser.parseString(p.sent.get(0)).getAsJsonObject();
        assertEquals("kestrelwing", c.get("name").getAsString(), "control characters removed, trimmed");
        assertEquals(AccessState.clip(longBy, 32), c.get("by").getAsString());
        assertEquals(32, c.get("by").getAsString().length());
        assertFalse(c.has("minutes"), "minutes only for maintenance_on");
        assertEquals(clock.get(), c.get("at").getAsLong());
        String text = ProxyLink.signedText(c.get("id").getAsString(), "allow_add", 0, "kestrelwing", c.get("by").getAsString(), clock.get());
        // the panelKey as the game servers hold it: 32 raw bytes in Base64, wrapped as X.509 to check here
        byte[] raw = Base64.getDecoder().decode(pair[1]);
        byte[] spki = new byte[44];
        System.arraycopy(new byte[]{0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00}, 0, spki, 0, 12);
        System.arraycopy(raw, 0, spki, 12, 32);
        PublicKey pub = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(spki));
        Signature v = Signature.getInstance("Ed25519");
        v.initVerify(pub);
        v.update(text.getBytes(StandardCharsets.UTF_8));
        assertTrue(v.verify(Base64.getUrlDecoder().decode(c.get("sig").getAsString())), "the proxy can check it with panelKey");
        Signature w = Signature.getInstance("Ed25519");
        w.initVerify(pub);
        w.update(text.replace("allow_add", "allow_remove").getBytes(StandardCharsets.UTF_8));
        assertFalse(w.verify(Base64.getUrlDecoder().decode(c.get("sig").getAsString())), "another kind does not check");
        l.send("maintenance_on", 90, "ignored", "Mrgregles");
        JsonObject m = JsonParser.parseString(p.sent.get(1)).getAsJsonObject();
        assertFalse(m.has("name"), "a name only for allow_add and allow_remove");
        assertTrue(ProxyLink.signedText(m.get("id").getAsString(), "maintenance_on", 90, "", "Mrgregles", clock.get()).contains("\n90\n\nMrgregles\n"));
    }

    /** A one-connection Redis that answers AUTH with OK and GET with {@code reply}; it records the commands. */
    private static Thread fakeRedis(ServerSocket fake, String reply, List<String> saw) {
        Thread t = new Thread(() -> {
            try (Socket s = fake.accept()) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = s.getOutputStream();
                while (true) {
                    String head = in.readLine();
                    if (head == null) {
                        return;
                    }
                    int n = Integer.parseInt(head.substring(1));
                    List<String> args = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        in.readLine();
                        args.add(in.readLine());
                    }
                    saw.add(String.join(" ", args));
                    out.write((args.get(0).equals("AUTH") ? "+OK\r\n" : reply).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            } catch (Exception ignored) {
                // the test checks what arrived
            }
        });
        t.start();
        return t;
    }

    @Test
    void the_sender_reads_the_state_key_and_says_what_redis_refused() throws Exception {
        String json = state(7, false, true, null);
        int len = json.getBytes(StandardCharsets.UTF_8).length;
        for (String[] c : new String[][]{{"$" + len + "\r\n" + json + "\r\n", json}, {"$-1\r\n", null}}) {
            List<String> saw = new CopyOnWriteArrayList<>();
            try (ServerSocket fake = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
                Thread t = fakeRedis(fake, c[0], saw);
                assertEquals(c[1], new RedisSender("127.0.0.1", fake.getLocalPort(), "panel", "secret").get(ProxyLink.STATE_KEY));
                t.join(2000);
            }
            assertEquals(List.of("AUTH panel secret", "GET " + ProxyLink.STATE_KEY), saw);
        }
        try (ServerSocket fake = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread t = fakeRedis(fake, "-NOPERM this user has no permissions to access one of the keys used as arguments\r\n", new CopyOnWriteArrayList<>());
            IOException e = assertThrows(IOException.class, () -> new RedisSender("127.0.0.1", fake.getLocalPort(), "", "").get(ProxyLink.STATE_KEY));
            assertTrue(e.getMessage().contains("needs to read the key " + ProxyLink.STATE_KEY), e.getMessage());
            t.join(2000);
        }
    }

    @Test
    void the_state_channel_s_listener_reads_the_key_each_time_it_subscribes() throws Exception {
        List<String> got = new CopyOnWriteArrayList<>();
        AtomicInteger subscribed = new AtomicInteger();
        try (ServerSocket fake = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                try (Socket s = fake.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    OutputStream out = s.getOutputStream();
                    int n = Integer.parseInt(in.readLine().substring(1));
                    List<String> args = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        in.readLine();
                        args.add(in.readLine());
                    }
                    String ch = args.get(1);
                    out.write(("*3\r\n$9\r\nsubscribe\r\n$" + ch.length() + "\r\n" + ch + "\r\n:1\r\n").getBytes(StandardCharsets.UTF_8));
                    String msg = state(9, true, false, null);
                    out.write(("*3\r\n$7\r\nmessage\r\n$" + ch.length() + "\r\n" + ch + "\r\n$" + msg.getBytes(StandardCharsets.UTF_8).length + "\r\n" + msg + "\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(500);
                } catch (Exception ignored) {
                    // the test checks what arrived
                }
            });
            t.start();
            RedisListener l = new RedisListener("127.0.0.1", fake.getLocalPort(), "", "", ProxyLink.STATE, got::add, line -> { })
                    .onSubscribed(subscribed::incrementAndGet).start();
            long until = System.currentTimeMillis() + 5000;
            while (got.isEmpty() && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
            l.close();
            t.join(2000);
        }
        assertEquals(1, subscribed.get(), "the key is read once the subscription is made");
        assertEquals(1, got.size());
        assertTrue(AccessState.parse(got.get(0)).orElseThrow().maintenance().on());
    }

    @Test
    void a_late_publish_is_dropped_a_clock_set_back_is_taken_and_the_key_s_answer_counts() throws Exception {
        AtomicLong clock = new AtomicLong(60_000_000L);
        FakeProxy p = new FakeProxy();
        ProxyLink l = link(p, clock, null, k -> null, 200);
        l.onStateMessage(state(clock.get(), true, false, null));
        l.onStateMessage(state(clock.get() - 40L, false, false, null)); // a minute's publish built just before, sent just after
        assertTrue(l.state().orElseThrow().maintenance().on(), "a publish that crossed a newer one is dropped (the proxy publishes from two threads)");
        assertTrue(l.onStateMessage(state(clock.get() - 2 * ProxyLink.LATE_MS, false, false, null)), "a proxy clock set back 2 minutes");
        assertFalse(l.state().orElseThrow().maintenance().on(), "is taken: the proxy is never silenced");
        clock.addAndGet(ProxyLink.STALE_MS - 1);
        l.onStateMessage(state(clock.get() - 2 * ProxyLink.LATE_MS - 31_000L, true, false, null));
        clock.addAndGet(10);
        assertTrue(l.reporting(), "and it keeps counting as reporting");

        // an answer lost on the channel but in the key (the listener reconnected meanwhile): the command is answered
        String[] key = {null};
        FakeProxy q = new FakeProxy();
        ProxyLink k = link(q, clock, null, x -> key[0], 3000);
        k.onStateMessage(state(clock.get(), false, false, null));
        q.answer = c -> {
            key[0] = state(clock.get() + 5, true, false, "{\"id\":\"" + c.get("id").getAsString() + "\",\"ok\":true,\"message\":\"on\"}");
            return null; // nothing on the channel: the panel reads the key itself before it gives up
        };
        ProxyLink.Outcome o = k.send("maintenance_on", 10, "", "Mrgregles");
        assertTrue(o.answered(), o.message());
        assertTrue(o.ok());
        assertEquals("on", o.message());

        q.receivers = 0L; // Redis restarted, the proxy not subscribed yet
        ProxyLink.Outcome nobody = k.send("maintenance_off", 0, "", "Mrgregles");
        assertFalse(nobody.ok());
        assertEquals("The proxy isn't listening on Redis (nobody took the command), so nothing was done.", nobody.message(), "said at once, not after 5 s");
    }

    @Test
    void every_state_is_told_and_only_changes_count_as_changes() {
        AtomicLong clock = new AtomicLong(70_000_000L);
        FakeProxy p = new FakeProxy();
        ProxyLink l = link(p, clock, null, k -> null, 200);
        AtomicInteger every = new AtomicInteger(), changes = new AtomicInteger();
        l.onState(every::incrementAndGet);
        l.onChange(changes::incrementAndGet);
        l.onStateMessage(state(clock.get(), false, false, null));
        l.onStateMessage(state(clock.get() + 60_000L, false, false, null));
        l.onStateMessage(state(clock.get() + 90_000L, false, false, null).replace("\"online\":12", "\"online\":13"));
        l.onStateMessage(state(clock.get() + 120_000L, true, false, null));
        assertEquals(4, every.get());
        assertEquals(2, changes.get(), "the first, and maintenance on; not the minute's same state, nor a player joining");
        assertEquals("abc", AccessState.clip("  abc\u0007  ", 36));
        assertEquals("ab", AccessState.clip("ab cd", 3), "trimmed again after the cut, as the proxy reads it");
    }

    @Test
    void the_state_channel_s_listener_reads_the_key_again_after_a_reconnect() throws Exception {
        AtomicInteger subscribed = new AtomicInteger();
        try (ServerSocket fake = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                for (int conn = 0; conn < 2; conn++) {
                    try (Socket s = fake.accept()) {
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        OutputStream out = s.getOutputStream();
                        int n = Integer.parseInt(in.readLine().substring(1));
                        List<String> args = new ArrayList<>();
                        for (int i = 0; i < n; i++) {
                            in.readLine();
                            args.add(in.readLine());
                        }
                        String ch = args.get(1);
                        out.write(("*3\r\n$9\r\nsubscribe\r\n$" + ch.length() + "\r\n" + ch + "\r\n:1\r\n").getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        if (conn == 1) {
                            Thread.sleep(500);
                        }
                    } catch (Exception ignored) {
                        // the first connection is dropped on purpose: Redis restarting
                    }
                }
            });
            t.start();
            RedisListener l = new RedisListener("127.0.0.1", fake.getLocalPort(), "", "", ProxyLink.STATE, x -> { }, line -> { })
                    .onSubscribed(subscribed::incrementAndGet).start();
            long until = System.currentTimeMillis() + 8000;
            while (subscribed.get() < 2 && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
            l.close();
            t.join(2000);
        }
        assertEquals(2, subscribed.get(), "subscribed again after the drop, and the key read again (Main reads it on each subscribe)");
    }
}
